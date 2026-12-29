// v1.4.0 Slice 1 · 快赢 UI/交互修整、工作台目录重组、命名统一与大数量点单+long 溢出守卫回归测试
// 覆盖：
//   #2  代金券确认弹窗层级（.k63-coupon-cfm-mask z-index:80 > .k63-cfm-mask z-index:60）
//   #8  点单数量放开至 99999（普通点单/仅点单/店内套餐/换品/超额赠）+ Helium P2-1 long 溢出守卫（单行+累计整单+换品+超额赠）+ 估清余量约束 + 开台人数维持 @Max(99) + 双店隔离
//   #10 工作台报表/门店重组（cash_expense/audit_log/closing_poster -> shop；credit_tabs -> report 末尾）
//   #11 全仓命名统一（服务员业绩 -> 点单业绩；商品售卖状况 -> 商品状况）
//   #16 多门店登录选店卡片做高（.k63-lg-sheet-scroll 62vh + .k63-lg-shop-opt min-height:76px）
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { call, createShops, addStaff, setModules, addGroupon, rid, here } from './lib.mjs'

let ctx, A, B, waiterA
let areaA, tA1, tA2, tA3, tA4, catA, pBeer, pHigh, pLimited, pLimitedSkuId, pCombo, pMultiRatio, pMultiRatioSkuId, gSetLow, gSetHigh
let areaB, tB1, catB, pBeerB

const ORDER_AMOUNT_OVERFLOW = 1100004047
const PRODUCT_SOLDOUT_INSUFFICIENT = 1100001004

const ok = (r, what) => {
  assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`)
  return r.data
}
const fail = (r, what) => {
  assert.notEqual(r.code, 0, `${what}本应失败，实际成功`)
  return r
}
const post = (who, path, body, query) => call('POST', path, { ...who, body, query })
const get = (who, path, query) => call('GET', path, { ...who, query })

before(async () => {
  ctx = await createShops(['A', 'B'], 'v140Slice1')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['perf', 'wine'], true)
  waiterA = await addStaff(A, '点单小哥', { canCash: true, canGift: true, giftLimited: true, giftCap: 50000 })

  areaA = ok(await post(A, '/bar/area/create', { name: '大厅' }), 'A建区')
  const tIdsA = ok(await post(A, '/bar/table/batch-create', { areaId: areaA, prefix: 'S', start: 1, count: 4, seats: 4 }), 'A建4桌')
  ;[tA1, tA2, tA3, tA4] = tIdsA
  catA = ok(await post(A, '/bar/category/create', { name: '精酿啤酒' }), 'A建分类')
  pBeer = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '团建精酿', price: 100 }), 'A建低价酒(1元)')
  pHigh = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '拉菲珍藏', price: 10000000 }), 'A建高价酒(10万元)')
  pMultiRatio = ok(await post(A, '/bar/product/create', {
    categoryId: catA,
    name: '特大箱精酿',
    price: 100,
    skus: [
      { name: '支', unitName: '支', price: 10, unitRatio: 1, isDefault: true, sellable: true, status: 0, sort: 0 },
      { name: '超级箱', unitName: '箱', price: 100, unitRatio: 9999, isDefault: false, sellable: true, status: 0, sort: 1 },
    ],
  }), 'A建9999倍换算酒')
  const mrRow = ok(await get(A, '/bar/product/get', { id: pMultiRatio }), '查9999倍换算SKU')
  pMultiRatioSkuId = mrRow.skus.find((s) => s.unitRatio === 9999).id
  gSetLow = await addGroupon(A, {
    platform: 1, type: 1, name: '团建平价套', price: 150,
    contents: [{ productIds: [pBeer], qty: 1 }],
  })
  gSetHigh = await addGroupon(A, {
    platform: 1, type: 1, name: '团建奢华套', price: 5000000,
    contents: [{ productIds: [pBeer], qty: 1 }],
  })
  pLimited = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '限量威士忌', price: 5000 }), 'A建限量酒')
  const limRow = ok(await get(A, '/bar/product/get', { id: pLimited }), '查限量酒SKU')
  assert.ok(limRow && limRow.skus && limRow.skus[0]?.id, '限量酒应有默认 SKU')
  pLimitedSkuId = limRow.skus[0].id
  ok(await post(A, '/bar/soldout/set', { skuId: pLimitedSkuId, mode: 2, qty: 10 }), '设置限量酒今日仅剩 10 份')

  const beerRow = ok(await get(A, '/bar/product/get', { id: pBeer }), '查啤酒SKU')
  const beerSkuId = beerRow.skus[0].id
  pCombo = ok(await post(A, '/bar/product/create', {
    categoryId: catA,
    productType: 1,
    name: '团建双支套',
    price: 180,
    comboGroups: [{
      name: '固定酒水',
      groupType: 1,
      pickQty: 0,
      items: [{ productId: pBeer, skuId: beerSkuId, qty: 2 }],
    }],
  }), 'A建店内套餐')

  areaB = ok(await post(B, '/bar/area/create', { name: 'B厅' }), 'B建区')
  tB1 = ok(await post(B, '/bar/table/batch-create', { areaId: areaB, prefix: 'B', start: 1, count: 1, seats: 4 }), 'B建桌')[0]
  catB = ok(await post(B, '/bar/category/create', { name: 'B酒' }), 'B建分类')
  pBeerB = ok(await post(B, '/bar/product/create', { categoryId: catB, name: 'B店精酿', price: 200 }), 'B建酒')
})

after(async () => {
  await ctx?.cleanup?.()
})

test('1. #8 大数量点单放开至 99999（普通点单/仅点单/店内套餐/换品/超额赠），同时保留正整数、99999 上限、开台人数 99 与估清余量约束', async () => {
  // 开台人数保持 @Max(99)
  fail(await post(A, '/bar/order/open', { tableId: tA1, guests: 100 }), '开台人数 100 仍应被拒')
  const o1 = ok(await post(A, '/bar/order/open', { tableId: tA1, guests: 4 }), 'A1开台')

  // 普通点单 150 份（突破旧 99 上限）
  ok(await post(A, '/bar/order/place', {
    orderId: o1,
    items: [{ productId: pBeer, quantity: 150 }],
    requestId: rid('v140-s1-150'),
  }), '点单 150 份应成功')

  // 边界最大值 99999 份低价酒（99999 * 100 = 9,999,900 分 = ¥99,999）
  ok(await post(A, '/bar/order/place', {
    orderId: o1,
    items: [{ productId: pBeer, quantity: 99999 }],
    requestId: rid('v140-s1-max'),
  }), '点单 99999 份应成功')

  // 超过 99999 应被拒
  fail(await post(A, '/bar/order/place', {
    orderId: o1,
    items: [{ productId: pBeer, quantity: 100000 }],
    requestId: rid('v140-s1-overmax'),
  }), '点单 100000 份应被拒')

  // 店内套餐点单 120 套（突破 BarComboService 旧 99 上限，子杯 = 240 份）
  ok(await post(A, '/bar/order/place', {
    orderId: o1,
    items: [{ productId: pCombo, quantity: 120 }],
    requestId: rid('v140-s1-combo120'),
  }), '店内套餐点 120 套应成功')

  const det = ok(await get(A, '/bar/order/get', { id: o1 }), '查A1详情')
  const expectedAmt = 150 * 100 + 99999 * 100 + 120 * 180
  assert.equal(det.amount, expectedAmt, '订单总额应严格等于大数量明细之和')
  const allItems = det.batches.flatMap((b) => b.items)
  const comboParent = allItems.find((i) => i.productId === pCombo && i.isCombo)
  assert.ok(comboParent && comboParent.quantity === 120, '套餐父行应为 120 份')
  const comboCup = allItems.find((i) => i.parentId === comboParent.id)
  assert.ok(comboCup && comboCup.quantity === 240, '套餐子杯应准确展开为 240 份')

  // 估清余量约束依然有效（今日限量 10 份，点 150 份应被精准拦截）
  const soldRes = await post(A, '/bar/order/place', {
    orderId: o1,
    items: [{ productId: pLimited, skuId: pLimitedSkuId, quantity: 150 }],
    requestId: rid('v140-s1-soldout'),
  })
  assert.equal(soldRes.code, PRODUCT_SOLDOUT_INSUFFICIENT, `超估清余量应返回 PRODUCT_SOLDOUT_INSUFFICIENT，实际：${soldRes.code} ${soldRes.msg}`)

  // 仅点单直点 200 份
  const qRes = ok(await post(A, '/bar/order/quick-place', {
    items: [{ productId: pBeer, quantity: 200 }],
    requestId: rid('v140-s1-quick200'),
  }), '仅点单 200 份应成功')
  assert.ok(qRes.orderId > 0, '仅点单应返回有效订单号')

  // 换品目标数量放开至 99999（150 份精酿换 160 份精酿）
  const firstBeerItem = allItems.find((i) => i.productId === pBeer && i.quantity === 150)
  assert.ok(firstBeerItem, '应找到 150 份精酿明细')
  ok(await post(A, '/bar/approval/swap-submit', {
    itemIds: [firstBeerItem.id],
    newItems: [{ productId: pBeer, quantity: 160 }],
    reason: '团建加量换购',
  }), '换品目标数量 160 份应成功')

  // 超额赠送提交数量放开至 99999（waiterA 赠额 500 元，点 600 份 1 元酒触发 600 元超额赠审批）
  const ogRes = ok(await post(waiterA, '/bar/approval/over-gift-submit', {
    orderId: o1,
    items: [{ productId: pBeer, quantity: 600 }],
    reason: '团建满赠申请',
  }), '超额赠酒提交 600 份应成功')
  assert.equal(ogRes.mode, 'pending', '超额赠应进入待审批态')

  // 双店隔离验证：B 店独立大数量点单互不干扰
  const oB = ok(await post(B, '/bar/order/open', { tableId: tB1, guests: 2 }), 'B1开台')
  ok(await post(B, '/bar/order/place', {
    orderId: oB,
    items: [{ productId: pBeerB, quantity: 300 }],
    requestId: rid('v140-s1-b300'),
  }), 'B店大数量 300 份点单应成功')
  const detB = ok(await get(B, '/bar/order/get', { id: oB }), '查B1详情')
  assert.equal(detB.amount, 300 * 200, 'B店金额应独立准确')
})

test('2. #8 Helium P2-1 long 溢出守卫：单行爆 int、多轮累计爆整单上限、换品/超额赠溢出均干净业务拦截（严禁 500）', async () => {
  const o2 = ok(await post(A, '/bar/order/open', { tableId: tA2, guests: 6 }), 'A2开台')

  // 2a) 单行直接爆 32 位 int：10_000_000 分 (¥100,000) * 500 = 5,000,000,000 > Integer.MAX_VALUE
  const ov1 = await post(A, '/bar/order/place', {
    orderId: o2,
    items: [{ productId: pHigh, quantity: 500 }],
    requestId: rid('v140-s1-ov-line'),
  })
  assert.equal(ov1.code, ORDER_AMOUNT_OVERFLOW, `单行爆 int 应返回 ORDER_AMOUNT_OVERFLOW，实际：${ov1.code} ${ov1.msg}`)

  // 2b) 边界内下单：10_000_000 分 * 60 = 600,000,000 分 (¥600万 <= ¥1000万上限) 应成功
  ok(await post(A, '/bar/order/place', {
    orderId: o2,
    items: [{ productId: pHigh, quantity: 60 }],
    requestId: rid('v140-s1-ok-600w'),
  }), '600 万元下单应成功')

  // 2c) 第二轮再下 50 份（+500 万元 -> 累计 1100 万元 > 1000 万元整单上限），应干净拦截且原单零脏写
  const ov2 = await post(A, '/bar/order/place', {
    orderId: o2,
    items: [{ productId: pHigh, quantity: 50 }],
    requestId: rid('v140-s1-ov-total'),
  })
  assert.equal(ov2.code, ORDER_AMOUNT_OVERFLOW, `累计整单超限应返回 ORDER_AMOUNT_OVERFLOW，实际：${ov2.code} ${ov2.msg}`)

  const det2 = ok(await get(A, '/bar/order/get', { id: o2 }), '查A2详情')
  assert.equal(det2.amount, 600000000, '溢出拦截后订单总额必须保持 600,000,000 分零脏写')
  assert.equal(det2.batches.length, 1, '溢出拦截后不得产生多余批次')

  // 2d) 换品溢出守卫：把高价商品换为 500 份高价商品（50 亿分爆 int）
  const highItem = det2.batches[0].items[0]
  const ovSwap = await post(A, '/bar/approval/swap-submit', {
    itemIds: [highItem.id],
    newItems: [{ productId: pHigh, quantity: 500 }],
    reason: '溢出守卫换品测试',
  })
  assert.equal(ovSwap.code, ORDER_AMOUNT_OVERFLOW, `换品爆 int 应返回 ORDER_AMOUNT_OVERFLOW，实际：${ovSwap.code} ${ovSwap.msg}`)

  // 2e) 超额赠酒溢出守卫：直接提交 500 份高价商品
  const ovGift = await post(waiterA, '/bar/approval/over-gift-submit', {
    orderId: o2,
    items: [{ productId: pHigh, quantity: 500 }],
    reason: '溢出守卫赠酒测试',
  })
  assert.equal(ovGift.code, ORDER_AMOUNT_OVERFLOW, `超额赠酒爆 int 应返回 ORDER_AMOUNT_OVERFLOW，实际：${ovGift.code} ${ovGift.msg}`)

  // 2f) 并台累计溢出守卫：A3 再下 600 万元后并入 A2（600万+600万=1200万 > 1000万）应干净拦截
  const o3 = ok(await post(A, '/bar/order/open', { tableId: tA3, guests: 2 }), 'A3开台')
  ok(await post(A, '/bar/order/place', {
    orderId: o3,
    items: [{ productId: pHigh, quantity: 60 }],
    requestId: rid('v140-s1-a3-600w'),
  }), 'A3下600万')
  const ovMerge = await post(A, '/bar/order/merge', { fromId: o3, toId: o2 })
  assert.equal(ovMerge.code, ORDER_AMOUNT_OVERFLOW, `并台累计超限应返回 ORDER_AMOUNT_OVERFLOW，实际：${ovMerge.code} ${ovMerge.msg}`)

  // 2g) 团购套餐大数量（150 套成功）+ 高价团购套餐溢出守卫（50000元 * 500 = 2500万元 -> 拦截非500）
  const oG = ok(await post(A, '/bar/order/open', { tableId: tA4, guests: 4 }), 'A4开台')
  ok(await post(A, '/bar/order/place', {
    orderId: oG,
    items: [{ grouponId: gSetLow, quantity: 150 }],
    requestId: rid('v140-s1-gset-150'),
  }), '团购套餐点 150 套应成功')
  const ovGset = await post(A, '/bar/order/place', {
    orderId: oG,
    items: [{ grouponId: gSetHigh, quantity: 500 }],
    requestId: rid('v140-s1-gset-ov'),
  })
  assert.equal(ovGset.code, ORDER_AMOUNT_OVERFLOW, `团购套餐爆 int 应返回 ORDER_AMOUNT_OVERFLOW，实际：${ovGset.code} ${ovGset.msg}`)

  // 2h) 换品同商品合并超 99999 拦截（60000 + 40000 = 100000 拒）
  const gDet = ok(await get(A, '/bar/order/get', { id: oG }), '查A4')
  ok(await post(A, '/bar/order/place', {
    orderId: oG,
    items: [{ productId: pBeer, quantity: 10 }],
    requestId: rid('v140-s1-swap-seed'),
  }), 'A4点10份酒供换品')
  const gDet2 = ok(await get(A, '/bar/order/get', { id: oG }), '再查A4')
  const seedItem = gDet2.batches.flatMap((b) => b.items).find((x) => x.productId === pBeer && x.quantity === 10)
  fail(await post(A, '/bar/approval/swap-submit', {
    itemIds: [seedItem.id],
    newItems: [{ productId: pBeer, quantity: 60000 }, { productId: pBeer, quantity: 40000 }],
    reason: '合并超限测试',
  }), '换品同品合并 100000 份应被拦截')
})

test('2b. #8 Helium P1-2 & P2-3：99999 份高额固定提成结账核算（BarPerfService）与多倍换算存酒查询（BarWineService）零 500 溢出', async () => {
  // 配置低价酒每份固定提成 30000 分（¥300），99999 * 30000 = 2,999,970,000 > Integer.MAX_VALUE
  ok(await post(A, '/bar/perf/rule-save', {
    rateBp: 0,
    products: [{ productId: pBeer, amount: 30000 }],
  }), '设置高额固定提成规则')
  await new Promise((r) => setTimeout(r, 2100))

  const oPerf = ok(await post(waiterA, '/bar/order/quick-place', {
    items: [
      { productId: pBeer, quantity: 99999 },
      { productId: pMultiRatio, skuId: pMultiRatioSkuId, quantity: 99999 },
    ],
    requestId: rid('v140-s1-perf-99999'),
  }), '员工直点 99999 份酒+9999倍箱')
  const oid = oPerf.orderId
  // 再加两轮 99999 * 9999（累计 3 * 99999 * 9999 = 2,999,670,003 > Integer.MAX_VALUE，实打实触发旧 BarWineService int 溢出）
  ok(await post(waiterA, '/bar/order/place', { orderId: oid, items: [{ productId: pMultiRatio, skuId: pMultiRatioSkuId, quantity: 99999 }], requestId: rid('v140-s1-mr-2') }), '第2轮9999倍箱')
  ok(await post(waiterA, '/bar/order/place', { orderId: oid, items: [{ productId: pMultiRatio, skuId: pMultiRatioSkuId, quantity: 99999 }], requestId: rid('v140-s1-mr-3') }), '第3轮9999倍箱')
  const totalFen = 99999 * 100 * 4
  // method: 3 = 现金；付清自动结清
  ok(await post(waiterA, '/bar/pay/pay', { orderId: oid, method: 3, amount: totalFen, clearTable: false, requestId: rid('v140-s1-cash') }), '现金收齐结清')

  // BarPerfService：以前 Math.multiplyExact(30000, 99999) 直接抛 500，修复后安全返回且有提成
  const myPerf = ok(await get(waiterA, '/bar/perf/mine'), '员工查我的业绩不抛500')
  assert.ok(myPerf && myPerf.today && myPerf.today.commission > 0, `应核算出正提成且零 500，实际：${JSON.stringify(myPerf && myPerf.today)}`)
  const boardPerf = ok(await get(A, '/bar/perf/board', { range: 'today' }), '老板查业绩排行不抛500')
  assert.ok(boardPerf != null, '应返回有效排行结果')

  // BarWineService：3 * 99999 * 9999 = 2,999,670,003 > Integer.MAX_VALUE，以前 Math.addExact 直接抛 500，修复后安全饱和返回
  const wineItems = ok(await get(A, '/bar/wine/order-items', { orderId: oid }), '查大数量多倍换算订单可存酒不抛500')
  const hitMulti = (wineItems.products || []).find((x) => x.productId === pMultiRatio)
  assert.ok(hitMulti && hitMulti.quantity === 2147483647, `超 int 可存支数应安全饱和为 Integer.MAX_VALUE，实际：${hitMulti && hitMulti.quantity}`)
})

test('3. #2 / #8 / #10 / #11 / #16 前端与样式静态契约回归锁', () => {
  const root = join(here, '..', '..')
  const readRel = (rel) => readFileSync(join(root, rel), 'utf8')

  // #2 代金券确认弹窗层级
  const cssPy = readRel('界面稿/6.3-全端升级方案/make_v63_css.py')
  const k63Css = readRel('代码/app/src/styles/k63.css')
  const couponModal = readRel('代码/app/src/v62/overlays/CouponRedeemConfirmModal.vue')
  assert.match(cssPy, /\.v62 \.k63-coupon-cfm-mask\{[^}]*position:\s*fixed;[^}]*z-index:\s*80;/, 'make_v63_css.py 必须定义 .k63-coupon-cfm-mask (fixed, z-index:80)')
  assert.match(k63Css, /\.v62 \.k63-coupon-cfm-mask\{[^}]*position:\s*fixed;[^}]*z-index:\s*80;/, 'k63.css 必须同步生成 .k63-coupon-cfm-mask')
  assert.ok(couponModal.includes('class="k63-coupon-cfm-mask"'), 'CouponRedeemConfirmModal 必须换用 k63-coupon-cfm-mask')
  assert.ok(!couponModal.includes('class="k63-staff-mask"'), 'CouponRedeemConfirmModal 不得残留 k63-staff-mask')
  // Helium P1-1：三大挂载点均不可把 CouponRedeemConfirmModal 嵌套在 .sheet-up / .fade-in 容器内
  const grouponModal = readRel('代码/app/src/v62/overlays/GrouponScanModal.vue')
  const memberSheet = readRel('代码/app/src/v62/overlays/MemberSheet.vue')
  const checkoutView = readRel('代码/app/src/v62/views/CheckoutView.vue')
  assert.ok(grouponModal.indexOf('</view>\n\n    <!-- v1.4.0 Slice 1 (#2 Helium P1-1)') > 0, 'GrouponScanModal 的 CouponRedeemConfirmModal 必须置于 .sheet-up 之外')
  assert.ok(memberSheet.indexOf('</view>\n\n    <!-- v1.4.0 Slice 1 (#2 Helium P1-1)') > 0, 'MemberSheet 的 CouponRedeemConfirmModal 必须置于 .sheet-up 之外')
  assert.ok(checkoutView.includes('<view v-if="m" class="flex-1 flex flex-col overflow-hidden relative">'), 'CheckoutView 外层容器不得带 fade-in transform 囚禁 fixed 弹层')

  // #8 前端点单清掉 99 截断
  const ordView = readRel('代码/app/src/v62/views/OrderingView.vue')
  const ordLogic = readRel('代码/app/src/v62/logic/ordering.ts')
  const specModal = readRel('代码/app/src/v62/overlays/OrderSpecModal.vue')
  assert.ok(!ordView.includes('1–99') && !ordView.includes('Math.min(99,'), 'OrderingView 不得残留 99 截断与 1-99 文案')
  assert.ok(ordView.includes('99999') && ordView.includes(':maxlength="5"') && ordView.includes("draftCount > 999 ? '999+'"), 'OrderingView 必须放开至 99999 并防徽章溢出遮挡')
  assert.ok(!ordLogic.includes('Math.min(99, next)') && !ordLogic.includes('Math.min(99, Math.floor('), 'ordering.ts 必须清除草稿数量 99 截断')
  assert.ok(ordLogic.includes('99999'), 'ordering.ts 必须使用 99999 上限')
  assert.ok(!specModal.includes('Math.min(99,') && specModal.includes(':maxlength="5"'), 'OrderSpecModal 必须清除 99 截断并放开 5 位输入')

  // #10 工作台报表/门店重组
  const registry = readRel('代码/app/src/v62/workbench/registry.ts')
  const staffPage = readRel('代码/app/src/sub-manage/staff/index.vue')
  for (const id of ['cash_expense', 'audit_log', 'closing_poster']) {
    assert.match(registry, new RegExp(`id:\\s*'${id}'\\s*,\\s*group:\\s*'shop'`), `registry.ts 中 ${id} 必须归属 shop`)
  }
  const rptMatches = [...registry.matchAll(/\{\s*id:\s*'([^']+)',\s*group:\s*'report'/g)].map((m) => m[1])
  assert.ok(rptMatches.length >= 8, 'registry.ts 应解析到 report 组功能')
  assert.equal(rptMatches[rptMatches.length - 1], 'credit_tabs', `credit_tabs 必须位于 report 组末尾，实际顺序：${rptMatches.join(',')}`)

  const wbReportBlock = staffPage.match(/id:\s*'report'[\s\S]*?items:\s*\[([\s\S]*?)\]/)
  const wbShopBlock = staffPage.match(/id:\s*'shop'[\s\S]*?items:\s*\[([\s\S]*?)\]/)
  assert.ok(wbReportBlock && wbShopBlock, 'staff/index.vue 必须包含 WB_MOD_GROUPS report 与 shop')
  const staffRptIds = [...wbReportBlock[1].matchAll(/id:\s*'([^']+)'/g)].map((m) => m[1])
  const staffShopIds = [...wbShopBlock[1].matchAll(/id:\s*'([^']+)'/g)].map((m) => m[1])
  for (const id of ['cash_expense', 'audit_log', 'closing_poster']) {
    assert.ok(!staffRptIds.includes(id) && staffShopIds.includes(id), `WB_MOD_GROUPS 中 ${id} 应从 report 移入 shop`)
  }
  assert.equal(staffRptIds[staffRptIds.length - 1], 'credit_tabs', 'WB_MOD_GROUPS 中 credit_tabs 应位于 report 末尾')

  // #11 命名统一（全仓零残留旧称呼）
  const renameFiles = [
    '代码/app/src/v62/workbench/registry.ts',
    '代码/app/src/sub-report/waiter/index.vue',
    '代码/app/src/sub-report/goods/index.vue',
    '代码/app/src/sub-manage/staff/index.vue',
    '代码/app/src/v62/views/BossDashboard.vue',
    '代码/app/src/sub-shop/views/ShopRulesView.vue',
    '代码/app/src/components/RuleSheet.vue',
  ]
  for (const f of renameFiles) {
    const txt = readRel(f)
    assert.ok(!txt.includes('服务员业绩'), `${f} 不得残留「服务员业绩」`)
    assert.ok(!txt.includes('商品售卖状况'), `${f} 不得残留「商品售卖状况」`)
  }
  assert.ok(registry.includes("name: '点单业绩'") && registry.includes("name: '商品状况'"), 'registry.ts 应改名为点单业绩与商品状况')
  assert.ok(readRel('代码/app/src/sub-report/waiter/index.vue').includes('点单业绩'), 'waiter 报表页应改名为点单业绩')
  assert.ok(readRel('代码/app/src/sub-report/goods/index.vue').includes('商品状况'), 'goods 报表页应改名为商品状况')

  // #16 多门店登录选店卡片做高
  const loginPage = readRel('代码/app/src/pages/login/index.vue')
  assert.match(cssPy, /\.v62 \.k63-lg-sheet-scroll\{[^}]*max-height:\s*62vh;/, 'make_v63_css.py 中 .k63-lg-sheet-scroll 应设为 max-height: 62vh')
  assert.match(cssPy, /\.v62 \.k63-lg-shop-opt\{[^}]*min-height:\s*76px;[^}]*padding:\s*18px 16px;/, 'make_v63_css.py 应新增 .k63-lg-shop-opt')
  assert.match(k63Css, /\.v62 \.k63-lg-shop-opt\{[^}]*min-height:\s*76px;[^}]*padding:\s*18px 16px;/, 'k63.css 应同步生成 .k63-lg-shop-opt')
  assert.ok(loginPage.includes('k63-lg-shop-opt'), 'pages/login/index.vue 多店选店项必须应用 k63-lg-shop-opt')
})
