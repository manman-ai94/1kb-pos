// v1.4.0 Slice 4 · 老报表精修与会员交易记录独立页（#1、#7、#9；SQL 139 + Helium P1-3/P1-4/P2-5 硬锁）
// 覆盖：
//   1) #1 商品状况：output 态按 unitRatio 换算单支数量与库存 XS 出库逐项 0 误差对账；
//      金额绝不乘 unitRatio；先扣退杯/退套再乘 ratio；老单 unit_ratio=NULL 回退 bar_product_sku.unit_ratio；
//      GoodsCategoryRow 完整返回 soldQty/giftQty/couponQty/totalQty/grossAmount/netAmount/giftAmount；双店隔离
//   2) #7 桌台状况：分渠道净已付 paidBreakdown 恒等式（含「验券已付」与同渠道退款冲减、自定义支付方式）、
//      waiterNames（点单人，覆盖多轮不同点单人）、staffNames（营销与自来客）、settled（已结/未结/签单未回）
//   3) #9 会员交易记录余额快照全路径：充值（含赠金+积分）、订单扣卡、结后退回卡、手工消费、手工调分、
//      期初迁入 TYPE_MIGRATION_INIT(6) + undo_status=1 撤回退款中正向回填不污染历史行与不二次扣减
//   4) #9 txn-query 新增筛选（txnType: all/topup/spend/revoke；minAmountFen/maxAmountFen 按 |principalDelta+giftDelta|）、
//      参数边界校验、非店主 workbenchModules 白名单拦截与手机号脱敏、双店隔离
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { execFileSync } from 'node:child_process'
import { dirname, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { call, createShops, addStaff, enableCreditSign, addGroupon, payGroupon, setModules, sql, rid, bizToday } from './lib.mjs'

const HERE = dirname(fileURLToPath(import.meta.url))
const ROOT = resolve(HERE, '../..')

const WX = 1
const ALI = 2
const CASH = 3
const CUSTOM = 90
const PERM_DENIED = 1100007000

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what, code) => {
  if (code != null) assert.equal(r.code, code, `${what}期望错误码 ${code}，实得 ${r.code} ${r.msg}`)
  else assert.notEqual(r.code, 0, `${what}应当失败但返回了成功`)
}
const post = (who, path, body) => call('POST', path, { ...who, body })
const put = (who, path, body) => call('PUT', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

const payRemaining = async (who, orderId, method, { clearTable = true, payMethodId = undefined } = {}) => {
  const info = ok(await get(who, '/bar/pay/info', { orderId }), '取账单')
  const due = info.normalDue != null ? info.normalDue : (info.payable - info.paid)
  assert.ok(due > 0, `应收应大于 0，实得 ${JSON.stringify(info)}`)
  const body = { orderId, method, amount: due, clearTable, requestId: rid() }
  if (payMethodId != null) body.payMethodId = payMethodId
  const payId = ok(await post(who, '/bar/pay/pay', body), '收款')
  if (method === WX || method === ALI) {
    ok(await post(who, '/bar/pay/fake-confirm', { id: payId, method }), '模拟到账')
  }
  return payId
}

let ctx, A, B
let cashierA, mktA, waiterA, waiterB, noMemTxnStaffA, onlyMemTxnStaffA
let areaA, tablesA = []
let catBeerA, catSnackA, catComboA
let pBeerA, skuSingleId, skuDozenId, pWingsA, pComboDozenA, gMeituanA
let customPmIdA
let tableB1, pBeerB
let card1Id, maskTopupStaffA, maskBothStaffA

before(async () => {
  ctx = await createShops(['A', 'B'], 'v140Slice4报表会员')
  ;({ A, B } = ctx.shops)

  await setModules(ctx.root, A, ['member', 'perf', 'promo', 'wine'], true)
  await setModules(ctx.root, B, ['member', 'perf'], true)

  ok(await put(ctx.root, '/system/tenant/update', {
    id: A.tenantId, name: A.name, contactName: '自动测试', status: 0,
    packageId: A.packageId, expireTime: Date.now() + 7 * 24 * 3600 * 1000, accountCount: 25,
  }), '扩大A店账号上限')

  areaA = ok(await post(A, '/bar/area/create', { name: 'A大厅' }), 'A建大厅')
  const tIdsA = ok(await post(A, '/bar/table/batch-create', { areaId: areaA, prefix: 'R', start: 1, count: 14, seats: 4 }), 'A建桌台')
  tablesA = tIdsA.map((id, i) => ({ id, no: 'R' + (i + 1) }))

  const areaB = ok(await post(B, '/bar/area/create', { name: 'B大厅' }), 'B建大厅')
  const [tIdB] = ok(await post(B, '/bar/table/batch-create', { areaId: areaB, prefix: 'B', start: 1, count: 2, seats: 4 }), 'B建桌台')
  tableB1 = { id: tIdB, no: 'B1' }

  // A 店分类与多规格库存商品（1支=1, 1打=12）+ 含 1打 SKU 的套餐 + 团购套餐
  catBeerA = ok(await post(A, '/bar/category/create', { name: '啤酒打装' }), 'A建啤酒分类')
  catSnackA = ok(await post(A, '/bar/category/create', { name: '热炸小食' }), 'A建小食分类')
  catComboA = ok(await post(A, '/bar/category/create', { name: '欢聚套餐' }), 'A建套餐分类')

  pBeerA = ok(await post(A, '/bar/product/create', {
    categoryId: catBeerA,
    name: '科罗娜精酿',
    price: 2000,
    manageStock: true,
    skus: [
      { name: '单支', unitName: '支', price: 2000, unitRatio: 1, isDefault: true, sellable: true, status: 0, sort: 0 },
      { name: '一打(12支)', unitName: '打', price: 20000, unitRatio: 12, isDefault: false, sellable: true, status: 0, sort: 1 },
    ],
  }), 'A建多规格库存啤酒')
  const beerDetail = ok(await get(A, '/bar/product/get', { id: pBeerA }), '查啤酒SKU')
  skuSingleId = beerDetail.skus.find((s) => s.unitRatio === 1).id
  skuDozenId = beerDetail.skus.find((s) => s.unitRatio === 12).id
  assert.ok(skuSingleId && skuDozenId, '应成功建出单支与一打两个 SKU')

  pWingsA = ok(await post(A, '/bar/product/create', {
    categoryId: catSnackA,
    name: '秘制鸡翅',
    price: 3000,
    manageStock: true,
  }), 'A建库存鸡翅')

  pComboDozenA = ok(await post(A, '/bar/product/create', {
    categoryId: catComboA,
    name: '打酒欢聚套餐',
    productType: 1,
    price: 26000,
    comboGroups: [
      {
        name: '必含组合',
        groupType: 1,
        pickQty: 0,
        items: [
          { productId: pBeerA, skuId: skuDozenId, qty: 1 },
          { productId: pWingsA, qty: 2 },
        ],
      },
    ],
  }), 'A建含1打SKU的店内套餐')

  gMeituanA = await addGroupon(A, {
    platform: 1, type: 1, name: '美团双人微醺套', price: 8800,
    contents: [{ qty: 2, productIds: [pWingsA] }],
  })

  // 期初采购入库（百威200支 + 鸡翅100份）
  ok(await post(A, '/bar/stock/doc/create', {
    docType: 'CG', remark: 'Slice4初始化库存', requestId: rid('cg'), approveImmediately: true,
    items: [
      { productId: pBeerA, qty: 200, unitPriceFen: 800 },
      { productId: pWingsA, qty: 100, unitPriceFen: 1000 },
    ],
  }), 'A采购入库')

  customPmIdA = ok(await post(A, '/bar/pay-method/create', {
    name: 'POS刷卡', perfRatio: 100, countInRev: true, allowRefund: true, posOrderOn: true, posTopupOn: true,
  }), 'A建POS刷卡')

  // B 店隔离商品与订单
  const catB = ok(await post(B, '/bar/category/create', { name: 'B酒类' }), 'B建分类')
  pBeerB = ok(await post(B, '/bar/product/create', { categoryId: catB, name: 'B隔离啤酒', price: 9900 }), 'B建啤酒')
  const oB = ok(await post(B, '/bar/order/open', { tableId: tableB1.id, guests: 2 }), 'B开台')
  ok(await post(B, '/bar/order/place', { orderId: oB, items: [{ productId: pBeerB, quantity: 5 }], requestId: rid() }), 'B点单')
  await payRemaining(B, oB, CASH, { clearTable: true })
  ok(await post(B, '/bar/member/topup', {
    phone: '13988887777', name: 'B店VIP', principal: 50000, gift: 10000, payMethod: CASH, requestId: rid(),
  }), 'B店会员充值')

  // A 店员工
  cashierA = await addStaff(A, 'A收银', {
    canShift: true, canRefund: true, canVoid: true, canGift: true, canCash: true, canSeeSales: true, canSeeBooks: true, discountFloor: 10,
  })
  await enableCreditSign(A, cashierA, 500000)
  mktA = await addStaff(A, '营销小琳', { canSeeSales: true, canCash: true })
  waiterA = await addStaff(A, '点单小周', { canCash: true })
  waiterB = await addStaff(A, '点单阿凯', { canCash: true })

  noMemTxnStaffA = await addStaff(A, '无会员记录权收银', { canCash: true, canSeeSales: true })
  ok(await post(A, '/bar/staff/position-update', {
    id: noMemTxnStaffA.positionId,
    name: '无会员交易权岗位',
    canVoid: false, canGift: false, discountFloor: 100, canRefund: false, canShift: false,
    canSeeSales: true, canSeeBooks: false, canPromo: false, canAdmin: false, canCash: true,
    giftLimited: false, giftCap: null,
    extPerms: { boardVisible: true, boardShowBizData: true, workbenchModules: ['rpt_biz'] },
  }), '限制 noMemTxnStaffA 白名单不含 member_txn')

  onlyMemTxnStaffA = await addStaff(A, '仅会员记录权收银', { canCash: true, canSeeSales: false })
  ok(await post(A, '/bar/staff/position-update', {
    id: onlyMemTxnStaffA.positionId,
    name: '仅会员交易权岗位',
    canVoid: false, canGift: false, discountFloor: 100, canRefund: false, canShift: false,
    canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false, canCash: true,
    giftLimited: false, giftCap: null,
    extPerms: { boardVisible: false, boardShowBizData: false, workbenchModules: ['member_txn'] },
  }), '配置 onlyMemTxnStaffA 白名单含 member_txn')
})

after(async () => { await ctx.cleanup() })

const getStockBalance = (productId) => {
  const rows = sql(`select qty from bar_stock_balance where tenant_id = ${Number(A.tenantId)} and product_id = ${Number(productId)} and deleted = 0`)
  return rows.length ? Number(rows[0]) : 0
}

test('1. #1 商品状况：output 态按 unitRatio 单支换算 vs 库存 XS 逐项 0 误差对账 + 金额不乘倍率 + 老单回退 SKU + 分类全字段合计', async () => {
  const stockBeerBefore = getStockBalance(pBeerA)
  const stockWingsBefore = getStockBalance(pWingsA)

  // R1：点 2打科罗娜(退1打剩1打=12支, ¥200) + 1打科罗娜(手动赠1打=12支, 原价¥200) + 1份打酒欢聚套餐(含1打科罗娜12支 + 2份鸡翅, ¥260)
  const o1 = ok(await post(cashierA, '/bar/order/open', { tableId: tablesA[0].id, guests: 4 }), '开R1')
  ok(await post(cashierA, '/bar/order/place', {
    orderId: o1,
    items: [
      { productId: pBeerA, skuId: skuDozenId, quantity: 2 },
      { productId: pComboDozenA, quantity: 1 },
    ],
    requestId: rid(),
  }), 'R1首轮点2打+1套餐')
  // 第二轮单独点 1打用于赠送
  ok(await post(cashierA, '/bar/order/place', {
    orderId: o1,
    items: [{ productId: pBeerA, skuId: skuDozenId, quantity: 1 }],
    requestId: rid(),
  }), 'R1二轮点1打待赠')

  const det1 = ok(await get(cashierA, '/bar/order/get', { id: o1 }), '查R1明细')
  const items1 = (det1.batches || []).flatMap((b) => b.items || [])
  const beerItemSold = items1.find((i) => i.productId === pBeerA && i.quantity === 2 && !i.parentId)
  const beerItemGift = items1.find((i) => i.productId === pBeerA && i.quantity === 1 && !i.parentId)
  assert.ok(beerItemSold && beerItemGift, '应找到两行单点一打科罗娜')
  ok(await post(cashierA, '/bar/order/void-item', { itemId: beerItemSold.id, quantity: 1, reason: '少点一打', requestId: rid() }), '退1打')
  ok(await post(cashierA, '/bar/order/gift-item', { itemId: beerItemGift.id, quantity: 1, reason: '熟客赠一打', requestId: rid() }), '赠1打')
  await payRemaining(cashierA, o1, WX, { clearTable: true })

  // 校验库存 XS 实时出库扣减：科罗娜应扣 12(售) + 12(赠) + 12(套餐子杯) = 36 支；鸡翅应扣 2 份
  const xsBeer1 = stockBeerBefore - getStockBalance(pBeerA)
  const xsWings1 = stockWingsBefore - getStockBalance(pWingsA)
  assert.equal(xsBeer1, 36, '库存 XS 应实扣科罗娜 36 支')
  assert.equal(xsWings1, 2, '库存 XS 应实扣鸡翅 2 份')

  // 对账 output 态：必须与库存 XS 逐项 0 误差！
  const out1 = ok(await get(A, '/bar/report/goods-sales', { mode: 'output' }), '查出品态1')
  const outBeer1 = out1.items.find((x) => x.productId === pBeerA)
  const outWings1 = out1.items.find((x) => x.productId === pWingsA)
  assert.ok(outBeer1 && outWings1, 'output 态应含科罗娜与鸡翅')
  assert.equal(outBeer1.totalQty, xsBeer1, 'output 态科罗娜总单支数 === 库存 XS 出库数 36')
  assert.equal(outBeer1.soldQty, 24, '科罗娜售出单支 = 12(单点) + 12(套餐子杯) = 24')
  assert.equal(outBeer1.giftQty, 12, '科罗娜赠送单支 = 12')
  assert.equal(outBeer1.couponQty, 0)
  assert.equal(outWings1.totalQty, xsWings1, 'output 态鸡翅总出品 === 库存 XS 出库数 2')
  // 金额绝不可乘 unitRatio(12)！
  assert.equal(outBeer1.grossAmount, 20000, 'output 态折前金额绝不乘 unitRatio，保持 200 元')
  assert.equal(outBeer1.netAmount, 20000, 'output 态折后金额绝不乘 unitRatio，保持 200 元')
  assert.equal(outBeer1.giftAmount, 20000, 'output 态赠送金额绝不乘 unitRatio，保持 200 元')

  // 校验 GoodsCategoryRow 补全字段（sales 与 output 双态）
  const catBeerOut1 = out1.categories.find((c) => c.id === catBeerA)
  assert.ok(catBeerOut1, 'output 态 categories 应含啤酒分类')
  assert.equal(catBeerOut1.soldQty, 24)
  assert.equal(catBeerOut1.giftQty, 12)
  assert.equal(catBeerOut1.couponQty, 0)
  assert.equal(catBeerOut1.totalQty, 36)
  assert.equal(catBeerOut1.grossAmount, 20000)
  assert.equal(catBeerOut1.netAmount, 20000)
  assert.equal(catBeerOut1.giftAmount, 20000)

  const sales1 = ok(await get(A, '/bar/report/goods-sales', { mode: 'sales', itemType: 'all' }), '查销售态1')
  const catBeerSales1 = sales1.categories.find((c) => c.id === catBeerA)
  assert.equal(catBeerSales1.soldQty, 1, 'sales 态分类售出份数 = 1 打')
  assert.equal(catBeerSales1.giftQty, 1, 'sales 态分类赠送份数 = 1 打')
  assert.equal(catBeerSales1.couponQty, 0)
  assert.equal(catBeerSales1.totalQty, 2)
  assert.equal(catBeerSales1.grossAmount, 20000)
  assert.equal(catBeerSales1.netAmount, 20000)
  assert.equal(catBeerSales1.giftAmount, 20000)
  assert.equal(sales1.categories.reduce((s, c) => s + c.netAmount, 0), sales1.totalNetAmount, '各分类折后之和 === 顶部总折后')
  assert.equal(sales1.categories.reduce((s, c) => s + c.totalQty, 0), sales1.totalQty, '各分类总数量之和 === 顶部总数量')

  // R2：先扣结清后按杯退（2打退1打）再乘 unitRatio(12) -> 仅增 12 支，金额仅增 200 元
  const o2 = ok(await post(cashierA, '/bar/order/open', { tableId: tablesA[1].id, guests: 2 }), '开R2')
  ok(await post(cashierA, '/bar/order/place', {
    orderId: o2,
    items: [{ productId: pBeerA, skuId: skuDozenId, quantity: 2 }],
    requestId: rid(),
  }), 'R2点2打')
  const det2 = ok(await get(cashierA, '/bar/order/get', { id: o2 }), '查R2明细')
  const item2 = (det2.batches || []).flatMap((b) => b.items || []).find((i) => i.productId === pBeerA)
  const pay2 = await payRemaining(cashierA, o2, CASH, { clearTable: true })
  ok(await post(cashierA, '/bar/pay/refund', {
    paymentId: pay2, amount: 20000, reason: '按杯退1打',
    lines: [{ itemId: item2.id, quantity: 1 }], requestId: rid(),
  }), 'R2结后按杯退1打')

  const out2 = ok(await get(A, '/bar/report/goods-sales', { mode: 'output' }), '查出品态2')
  const outBeer2 = out2.items.find((x) => x.productId === pBeerA)
  assert.equal(outBeer2.soldQty, 36, '结后退1打后，科罗娜售出单支 = 24 + (2-1)*12 = 36')
  assert.equal(outBeer2.totalQty, 48, '结后退1打后，科罗娜总单支 = 36 + 12 = 48')
  assert.equal(outBeer2.netAmount, 40000, '结后退1打后，净额 = 200 + 200 = 400 元（绝不乘12）')

  // R3：模拟老单 unit_ratio = 0（<1 无效快照）回退 bar_product_sku.unit_ratio(=12)
  const o3 = ok(await post(cashierA, '/bar/order/open', { tableId: tablesA[2].id, guests: 2 }), '开R3')
  ok(await post(cashierA, '/bar/order/place', {
    orderId: o3,
    items: [{ productId: pBeerA, skuId: skuDozenId, quantity: 1 }],
    requestId: rid(),
  }), 'R3点1打')
  const det3 = ok(await get(cashierA, '/bar/order/get', { id: o3 }), '查R3明细')
  const item3 = (det3.batches || []).flatMap((b) => b.items || []).find((i) => i.productId === pBeerA)
  await payRemaining(cashierA, o3, ALI, { clearTable: true })
  sql(`update bar_order_item set unit_ratio = 0 where id = ${Number(item3.id)} and tenant_id = ${Number(A.tenantId)}`)

  const out3 = ok(await get(A, '/bar/report/goods-sales', { mode: 'output' }), '查老单回退SKU出品态')
  const outBeer3 = out3.items.find((x) => x.productId === pBeerA)
  assert.equal(outBeer3.soldQty, 48, '老单 unit_ratio<1 必须回退 sku.unitRatio=12 -> 36 + 12 = 48')
  assert.equal(outBeer3.totalQty, 60)
  // 严防 B 店商品串入 A 店
  assert.ok(!out3.items.some((x) => x.name === 'B隔离啤酒'), '双店严格隔离：B店商品不可渗入A店')
})

test('2. #7 桌台状况：分渠道净已付 paidBreakdown 恒等式（含验券已付与同渠道退款冲减）、waiterNames、staffNames 与 settled 状态', async () => {
  // R4：营销 = mktA，第1轮 waiterA 点美团套餐(¥88) + 1打啤酒(¥200)，第2轮 waiterB 加点 2份鸡翅(¥60)；
  //     美团验券 ¥88 + 现金 ¥100 + 微信 ¥160（结清后退微信 ¥40 -> 微信净 ¥120，总净已付 ¥308）
  const o4 = ok(await post(cashierA, '/bar/order/open', { tableId: tablesA[3].id, guests: 4, staffId: mktA.id }), '开R4选营销')
  ok(await post(waiterA, '/bar/order/place', {
    orderId: o4,
    items: [{ grouponId: gMeituanA, quantity: 1 }, { productId: pBeerA, skuId: skuDozenId, quantity: 1 }],
    requestId: rid(),
  }), 'waiterA点首轮')
  ok(await post(waiterB, '/bar/order/place', {
    orderId: o4,
    items: [{ productId: pWingsA, quantity: 2 }],
    requestId: rid(),
  }), 'waiterB点二轮')

  const det4 = ok(await get(cashierA, '/bar/order/get', { id: o4 }), '查R4明细')
  const gItem4 = (det4.batches || []).flatMap((b) => b.items || []).find((i) => i.grouponId === gMeituanA)
  ok(await payGroupon(cashierA, { orderId: o4, type: 1, itemId: gItem4.id, count: 1, codes: ['MT-S4-001'] }), 'R4验美团券')
  ok(await post(cashierA, '/bar/pay/pay', { orderId: o4, method: CASH, amount: 10000, clearTable: false, requestId: rid() }), 'R4收现金100')
  const wxPay4 = ok(await post(cashierA, '/bar/pay/pay', { orderId: o4, method: WX, amount: 16000, clearTable: true, requestId: rid() }), 'R4收微信160结清')
  ok(await post(cashierA, '/bar/pay/fake-confirm', { id: wxPay4, method: WX }), '确认微信到账')
  ok(await post(cashierA, '/bar/pay/refund', {
    orderId: o4, paymentId: wxPay4, amount: 4000, reason: '少上补偿', shareMode: 2, requestId: rid(),
  }), 'R4结后退微信40')

  // R5：自来客（无营销）+ 自定义 POS刷卡 ¥60 已结清
  const o5 = ok(await post(waiterA, '/bar/order/open', { tableId: tablesA[4].id, guests: 2 }), '开R5自来客')
  ok(await post(waiterA, '/bar/order/place', { orderId: o5, items: [{ productId: pWingsA, quantity: 2 }], requestId: rid() }), 'R5点2鸡翅')
  await payRemaining(cashierA, o5, CUSTOM, { clearTable: true, payMethodId: customPmIdA })

  // R6：后结未付（在桌未结）
  const o6 = ok(await post(waiterB, '/bar/order/open', { tableId: tablesA[5].id, guests: 2, staffId: mktA.id }), '开R6未结')
  ok(await post(waiterB, '/bar/order/place', { orderId: o6, items: [{ productId: pWingsA, quantity: 1 }], requestId: rid() }), 'R6点1鸡翅')

  // R7：签单未回（STATUS_PAID 但 creditAmount > 0，应判为未结 settled=false）
  const o7 = ok(await post(cashierA, '/bar/order/open', { tableId: tablesA[6].id, guests: 2, staffId: mktA.id }), '开R7签单')
  ok(await post(waiterA, '/bar/order/place', { orderId: o7, items: [{ productId: pWingsA, quantity: 2 }], requestId: rid() }), 'R7点2鸡翅')
  ok(await post(cashierA, '/bar/pay/credit-sign', { orderId: o7, creditStaffUserId: cashierA.userId, requestId: rid() }), 'R7签单挂账')

  const rep = ok(await get(A, '/bar/report/table-status'), '查桌台状况')

  // R4 断言
  const rowR4 = rep.tables.find((t) => t.tableNo === 'R4')
  assert.ok(rowR4, '应含 R4')
  assert.equal(rowR4.settled, true, 'R4 实结无欠款无未回签单 -> settled=true')
  assert.deepEqual(rowR4.staffNames, ['营销小琳'], 'R4 桌台营销为 mktA')
  const ordR4 = rowR4.orders.find((o) => o.orderId === o4)
  assert.ok(ordR4, 'R4 下钻应含 o4')
  assert.equal(ordR4.staffName, '营销小琳')
  assert.deepEqual(ordR4.waiterNames, ['点单小周', '点单阿凯'], 'R4 订单点单人应精确记录两轮点单人')
  const pbGroupon = ordR4.paidBreakdown.find((x) => x.label === '验券已付')
  const pbCash = ordR4.paidBreakdown.find((x) => x.label === '现金已付')
  const pbWx = ordR4.paidBreakdown.find((x) => x.label === '微信已付')
  assert.ok(pbGroupon && pbGroupon.groupon === true && pbGroupon.amount === 8800, '验券须标「验券已付」且金额 8800')
  assert.ok(pbCash && pbCash.amount === 10000, '现金净已付 10000')
  assert.ok(pbWx && pbWx.amount === 12000, '微信净已付 = 16000 - 4000 = 12000')
  assert.equal(ordR4.paidBreakdown.reduce((s, x) => s + x.amount, 0), ordR4.paidAmount, 'R4 订单分渠道净已付之和 === ord.paidAmount')
  assert.equal(rowR4.paidBreakdown.reduce((s, x) => s + x.amount, 0), rowR4.paidAmount, 'R4 桌台分渠道净已付之和 === table.paidAmount')

  // R5 断言（自来客 + 自定义支付方式）
  const rowR5 = rep.tables.find((t) => t.tableNo === 'R5')
  assert.ok(rowR5)
  assert.equal(rowR5.settled, true)
  assert.deepEqual(rowR5.staffNames, ['自来客'], '无营销桌台 staffNames 为 [自来客]')
  const pbPos = rowR5.orders[0].paidBreakdown.find((x) => x.label === 'POS刷卡已付')
  assert.ok(pbPos && pbPos.amount === 6000, '自定义支付方式应标「POS刷卡已付」且金额 6000')

  // R6（在桌未结）& R7（签单未回）均为 settled=false；通过 hasOpenOrder 精确区分在桌未结与纯签单未回
  const rowR6 = rep.tables.find((t) => t.tableNo === 'R6')
  const rowR7 = rep.tables.find((t) => t.tableNo === 'R7')
  assert.equal(rowR4.hasOpenOrder, false, 'R4 无在桌未结单')
  assert.equal(rowR6.settled, false, '在桌未结桌台 settled=false')
  assert.equal(rowR6.hasOpenOrder, true, '在桌未结桌台 hasOpenOrder=true')
  assert.equal(rowR7.settled, false, '签单未回桌台 settled=false')
  assert.equal(rowR7.hasOpenOrder, false, '纯签单未回桌台 hasOpenOrder=false')
  assert.equal(rowR7.creditAmount, 6000)

  // 全店所有桌台分渠道净已付恒等式（0 分尾差）
  for (const tb of rep.tables) {
    assert.equal(tb.paidBreakdown.reduce((s, x) => s + x.amount, 0), tb.paidAmount, `${tb.tableNo} 分渠道之和 === table.paidAmount`)
    for (const o of tb.orders) {
      assert.equal(o.paidBreakdown.reduce((s, x) => s + x.amount, 0), o.paidAmount, `${tb.tableNo}#${o.orderId} 分渠道之和 === ord.paidAmount`)
    }
  }
  const allBreakdownSum = rep.tables.reduce((s, tb) => s + tb.paidBreakdown.reduce((ss, x) => ss + x.amount, 0), 0)
  assert.equal(allBreakdownSum, rep.summary.paidAmount, '全店桌台分渠道净已付总和 === summary.paidAmount')
  assert.ok(!rep.tables.some((t) => t.tableNo === 'B1'), '双店隔离：B1 不得出现在 A 店桌台状况')
})

test('3. #9 会员余额快照全路径（充值含赠金积分 / 扣卡消费 / 退款退卡 / 手工消费 / 手工调分 / 期初迁入与 undoStatus=1 正向回填）', async () => {
  // 配置含赠金与赠积分的充值方案（充 100 送 20 赠 50 积分）
  ok(await post(A, '/bar/member/plans-save', {
    plans: [{
      name: '充100送20赠50分', presetType: 1, principal: 10000, gift: 2000,
      giftPoints: 50, allowCashier: true, allowWaiter: true, allowMember: false,
    }],
  }), '保存充值方案')

  const phone1 = '138' + String(Date.now()).slice(-8)
  // 3a) 充值 ¥100 + 赠 ¥20 + 50 积分
  const topupId = ok(await post(cashierA, '/bar/member/topup', {
    phone: phone1, name: '快照会员甲', principal: 10000, gift: 2000, payMethod: WX, staffId: mktA.id, tableNo: 'R8', requestId: rid(),
  }), '会员充值100送20')
  const card1 = ok(await get(A, '/bar/member/find', { phone: phone1 }), '查会员卡1')
  card1Id = card1.id
  assert.equal(card1.principalBalance, 10000)
  assert.equal(card1.giftBalance, 2000)
  assert.equal(card1.points, 50)

  // 3b) R8 下单 ¥110 会员卡扣卡（先扣本金 ¥100 + 赠金 ¥10 -> 剩本金 0, 赠金 ¥10, 积分 50）
  const o8 = ok(await post(cashierA, '/bar/order/open', { tableId: tablesA[7].id, guests: 2, staffId: mktA.id }), '开R8')
  ok(await post(waiterA, '/bar/order/place', {
    orderId: o8,
    items: [{ productId: pBeerA, skuId: skuSingleId, quantity: 4 }, { productId: pWingsA, quantity: 1 }], // 4*20 + 30 = 110
    requestId: rid(),
  }), 'R8点110元')
  const pay8 = ok(await post(cashierA, '/bar/member/pay', {
    orderId: o8, cardId: card1.id, amount: 11000, clearTable: true, requestId: rid(),
  }), 'R8会员卡结清110')

  // 3c) 结清后退回卡 ¥30（1.5.0 #4 按原扣本赠比例 10000:1000 退回 -> 退本金 2727 + 赠金 273 -> 剩本金 2727, 赠金 1273, 积分 50）
  ok(await post(cashierA, '/bar/pay/refund', {
    orderId: o8, paymentId: pay8, amount: 3000, reason: '退回卡测试', shareMode: 2, requestId: rid(),
  }), 'R8退款30回卡')

  // 3d) 后台手工消费扣减 ¥15（先本后赠 -> 剩本金 1227, 赠金 1273, 积分 50）
  ok(await post(A, '/bar/member/manual-consume', {
    cardId: card1.id, amount: 1500, reason: '手工扣费测试', requestId: rid(),
  }), '后台手工扣减15')

  // 3e) 手工积分调整 +30（剩 80 分）与 -10（剩 70 分），本金/赠金快照不变
  ok(await post(A, '/bar/member/points-adjust', { cardId: card1.id, delta: 30, reason: '活动奖励' }), '加30积分')
  ok(await post(A, '/bar/member/points-adjust', { cardId: card1.id, delta: -10, reason: '积分兑换' }), '扣10积分')

  // 按单卡查 /bar/member/txns 与多维查 /bar/member/txn-query 逐条校验交易后快照
  const cardTxns = ok(await get(A, '/bar/member/txns', { cardId: card1.id }), '查单卡流水')
  assert.equal(cardTxns.length, 6, '应有 6 条流水')
  const byAsc = [...cardTxns].reverse()
  assert.deepEqual(
    byAsc.map((x) => [x.type, x.afterPrincipal, x.afterGift, x.afterBalance, x.afterPoints]),
    [
      [1, 10000, 2000, 12000, 50], // 充值 +100/+20/+50分
      [2, 0, 1000, 1000, 50],      // 消费 -100/-10
      [3, 2727, 1273, 4000, 50],   // 退回卡按比例 +27.27/+2.73
      [2, 1227, 1273, 2500, 50],   // 手工消费 -15
      [5, 1227, 1273, 2500, 80],   // 调分 +30
      [5, 1227, 1273, 2500, 70],   // 调分 -10
    ],
    '全部 6 步交易后余额快照必须分毫不差',
  )

  const qRows = ok(await get(A, '/bar/member/txn-query', { phone: phone1 }), '多维查快照会员甲')
  const qTopup = qRows.find((r) => r.id === topupId)
  assert.ok(qTopup, '应找到充值记录')
  assert.equal(qTopup.afterPrincipal, 10000)
  assert.equal(qTopup.afterGift, 2000)
  assert.equal(qTopup.afterBalance, 12000)
  assert.equal(qTopup.afterPoints, 50)
  assert.equal(qTopup.undoStatus, 0)

  // 3f) Helium P1-4 & P2-5 专项回归：
  //     构造一张含 TYPE_MIGRATION_INIT(6) + TYPE_POINTS_ADJUST(5) + TYPE_TOPUP(1, undo_status=1 预扣退款中) 的历史卡，
  //     其 bar_member_card 当前余额已被 undo_status=1 预扣（低于累计和），清空其 after_* 后重跑 SQL 139：
  //     必须按 ORDER BY id ASC 正向累计，绝不可被 undo_status=1 预扣余额污染历史行！
  const phoneMig = '137' + String(Date.now()).slice(-8)
  const migCardId = ok(await post(A, '/bar/member/create', { phone: phoneMig, name: '迁入预扣卡' }), '建迁入测试卡')
  const today = bizToday()
  // 卡当前余额模拟已被 undo_status=1 预扣掉第 3 笔充值(5000/1000/20)：剩本金 10000、赠金 2000、积分 65
  sql(`update bar_member_card set principal_balance = 10000, gift_balance = 2000, points = 65 where id = ${Number(migCardId)} and tenant_id = ${Number(A.tenantId)}`)
  sql(`insert into bar_member_txn (card_id, type, principal_delta, gift_delta, points_delta, after_principal, after_gift, after_points, undone, undo_status, biz_date, operated_at, note, tenant_id, deleted) values
    (${Number(migCardId)}, 6, 10000, 2000, 50, NULL, NULL, NULL, b'0', 0, '${today}', NOW(), 'MIGRATION_INIT · 历史迁入', ${Number(A.tenantId)}, b'0'),
    (${Number(migCardId)}, 5, 0, 0, 15, NULL, NULL, NULL, b'0', 0, '${today}', NOW(), '老客补积分', ${Number(A.tenantId)}, b'0'),
    (${Number(migCardId)}, 1, 5000, 1000, 20, NULL, NULL, NULL, b'0', 1, '${today}', NOW(), '扫码充值撤回中', ${Number(A.tenantId)}, b'0')`)

  // 重入执行 SQL 139 回填（仅补 NULL 行，验证幂等与正向累计）
  execFileSync('bash', ['-lc', `. "${ROOT}/代码/scripts/env.sh" && MYSQL_PWD="$BARPOS_DB_PASSWORD" mysql -u"$BARPOS_DB_USER" "$BARPOS_DB_NAME" < "${ROOT}/代码/backend/sql/bar/139_bar_v140_member_txn_balance_snapshot.sql"`])

  const migTxns = ok(await get(A, '/bar/member/txns', { cardId: migCardId }), '查迁入预扣卡回填流水')
  const migAsc = [...migTxns].reverse()
  assert.deepEqual(
    migAsc.map((x) => [x.type, x.undoStatus, x.afterPrincipal, x.afterGift, x.afterBalance, x.afterPoints]),
    [
      [6, 0, 10000, 2000, 12000, 50], // MIGRATION_INIT(6) 正向起算
      [5, 0, 10000, 2000, 12000, 65], // POINTS_ADJUST(5) 正向累计
      [1, 1, 15000, 3000, 18000, 85], // undo_status=1 历史充值瞬间余额为 15000/3000/85，绝不被卡表预扣后的 10000/2000/65 倒推污染！
    ],
    'SQL 139 正向累计必须完整纳入 MIGRATION_INIT(6) 与 POINTS_ADJUST(5) 且免疫 undo_status=1 倒推污染',
  )

  // 验证 txn-query 正确返回 undoStatus=1 且在 txnType=revoke 下可见
  const revokeRows = ok(await get(A, '/bar/member/txn-query', { phone: phoneMig, txnType: 'revoke' }), '按 revoke 查撤回退款中')
  assert.equal(revokeRows.length, 1, 'undoStatus=1 应在 revoke 筛选中展示')
  assert.equal(revokeRows[0].undoStatus, 1)
  assert.equal(revokeRows[0].afterBalance, 18000)
})

test('4. #9 txn-query 类型/金额区间筛选、非法参数校验、非店主白名单鉴权与手机号脱敏、双店隔离', async () => {
  // 4a) txnType 筛选（all / topup / spend / revoke）
  const rTopup = ok(await get(A, '/bar/member/txn-query', { txnType: 'topup' }), '筛选充值')
  assert.ok(rTopup.length >= 1 && rTopup.every((x) => x.type === 1), 'topup 仅返回充值记录')

  const rSpend = ok(await get(A, '/bar/member/txn-query', { txnType: 'spend' }), '筛选消费')
  assert.ok(rSpend.length >= 2 && rSpend.every((x) => x.type === 2), 'spend 仅返回消费记录')

  const rRevoke = ok(await get(A, '/bar/member/txn-query', { txnType: 'revoke' }), '筛选退撤')
  assert.ok(rRevoke.length >= 2, 'revoke 应同时覆盖 TYPE_BACK(3) 与 undoStatus=1')
  assert.ok(rRevoke.every((x) => x.type === 3 || x.type === 4 || (x.type === 1 && x.undoStatus === 1)), 'revoke 类型精准')

  // 4b) 金额区间筛选（按 |principalDelta + giftDelta|）
  // 充值 10000+2000=12000，消费 |-11000|=11000，退回卡 3000，手工消费 |-1500|=1500，调分 0
  const rRangeHigh = ok(await get(A, '/bar/member/txn-query', { minAmountFen: 11500, maxAmountFen: 12500 }), '金额区间115~125元')
  assert.ok(rRangeHigh.length >= 1, '应命中 120 元（本100+赠20）充值与迁入')
  assert.ok(rRangeHigh.every((x) => {
    const abs = Math.abs((x.principalDelta || 0) + (x.giftDelta || 0))
    return abs >= 11500 && abs <= 12500
  }), '每条返回记录均严格满足 |principalDelta + giftDelta| ∈ [11500, 12500]')

  const rRangeSpend = ok(await get(A, '/bar/member/txn-query', { txnType: 'spend', minAmountFen: 10000, maxAmountFen: 11500 }), '消费100~115元')
  assert.equal(rRangeSpend.length, 1, '消费 100~115 元仅命中 ¥110 扣卡，排除 ¥15 手工消费')
  assert.equal(Math.abs(rRangeSpend[0].principalDelta + rRangeSpend[0].giftDelta), 11000)

  const rNoZeroPts = ok(await get(A, '/bar/member/txn-query', { minAmountFen: 1 }), 'minAmountFen=1 应排除 0 元纯积分调整')
  assert.ok(rNoZeroPts.every((x) => x.type !== 5), '纯积分调整 |0+0|=0 不应命中 minAmountFen=1')

  // 4c) 参数边界校验（含超 32 位整分上限，防误粘贴手机号触发 Spring 400）
  fail(await get(A, '/bar/member/txn-query', { txnType: 'invalid' }), '非法 txnType 应 400', 400)
  fail(await get(A, '/bar/member/txn-query', { minAmountFen: -1 }), '负数 minAmountFen 应 400', 400)
  fail(await get(A, '/bar/member/txn-query', { minAmountFen: 5000, maxAmountFen: 1000 }), 'min > max 应 400', 400)
  fail(await get(A, '/bar/member/txn-query', { minAmountFen: 1380013800000 }), '超大金额应友好业务参数报错而非 400 崩溃', 400)

  // 4c-2) SQL 下推多维筛选（tableNo / staffId / productName）
  const rByTable = ok(await get(A, '/bar/member/txn-query', { tableNo: 'R8' }), '按桌台 R8 筛选')
  assert.ok(rByTable.length >= 2 && rByTable.every((x) => x.tableNo === 'R8'), 'tableNo 下推结果精确')
  const rByStaff = ok(await get(A, '/bar/member/txn-query', { staffId: mktA.id }), '按营销筛选')
  assert.ok(rByStaff.length >= 2 && rByStaff.every((x) => Number(x.marketingStaffId) === Number(mktA.id)), 'staffId 下推结果精确')
  const rByProd = ok(await get(A, '/bar/member/txn-query', { productName: '精酿' }), '按酒水商品名筛选')
  assert.ok(rByProd.length >= 1 && rByProd.every((x) => x.orderId != null), 'productName 下推结果精确')

  // 4d) 权限门禁与脱敏 + 双店隔离（含 Helium L3 P1-3：/bar/member/txns 对齐显式白名单防绕过）
  fail(await get(noMemTxnStaffA, '/bar/member/txn-query'), '显式白名单缺少 member_txn 必须拦', PERM_DENIED)
  fail(await get(noMemTxnStaffA, '/bar/member/txns', { cardId: card1Id }), '显式白名单无任何会员模块时 /txns 同样必须拦', PERM_DENIED)
  const staffRows = ok(await get(onlyMemTxnStaffA, '/bar/member/txn-query', { txnType: 'topup' }), '白名单含 member_txn 且 canCash 放行')
  assert.ok(staffRows.length >= 1, '放行后应查到本店充值记录')
  assert.ok(staffRows.every((x) => String(x.phoneDisplay || '').startsWith('****')), '非店主手机号必须严格脱敏 ****尾号')
  assert.ok(!staffRows.some((x) => x.customerName === 'B店VIP'), '双店隔离：B店会员记录不可泄漏到A店')
})

test('5. L3 红队回归：职位金额隐私遮罩（hideTopupAmount / hideOrderAmount）防明文泄漏、防快照差值反推与防金额区间二分侧信道', async () => {
  maskTopupStaffA = await addStaff(A, '隐充值收银', {
    canCash: true,
    extPerms: { hideTopupAmount: true, hideOrderAmount: false, workbenchModules: ['member_txn'] },
  })
  maskBothStaffA = await addStaff(A, '全隐金额收银', {
    canCash: true,
    extPerms: { hideTopupAmount: true, hideOrderAmount: true, workbenchModules: ['member_txn'] },
  })

  // 5a) 仅开 hideTopupAmount：充值/撤充/迁入变动金额归零并标 amountMasked=true，消费/退回卡保留真实金额，全部行余额快照置空并标 balanceMasked=true
  const qTopupMasked = ok(await get(maskTopupStaffA, '/bar/member/txn-query', { txnType: 'all' }), '隐充值查全部流水')
  const maskedTopups = qTopupMasked.filter((x) => x.type === 1 || x.type === 4 || x.type === 6)
  const visibleSpends = qTopupMasked.filter((x) => x.type === 2 || x.type === 3)
  assert.ok(maskedTopups.length >= 1, '应查到充值类记录')
  assert.ok(visibleSpends.length >= 1, '应查到消费/退卡类记录')
  for (const r of maskedTopups) {
    assert.equal(r.amountMasked, true, '充值类应标 amountMasked=true')
    assert.equal(r.principalDelta, 0, '充值类本金必须归零脱敏')
    assert.equal(r.giftDelta, 0, '充值类赠金必须归零脱敏')
  }
  for (const r of visibleSpends) {
    assert.equal(r.amountMasked, false, '未开 hideOrderAmount 时消费类保留可见')
    assert.ok(Math.abs((r.principalDelta || 0) + (r.giftDelta || 0)) > 0)
  }
  for (const r of qTopupMasked) {
    assert.equal(r.balanceMasked, true, '任一金额遮罩开启时全部行必须标 balanceMasked=true')
    assert.equal(r.afterPrincipal, null, '禁止下发 afterPrincipal 防差值反推')
    assert.equal(r.afterGift, null, '禁止下发 afterGift 防差值反推')
    assert.equal(r.afterBalance, null, '禁止下发 afterBalance 防差值反推')
  }

  // 5b) 防金额区间二分侧信道探测
  fail(await get(maskTopupStaffA, '/bar/member/txn-query', { txnType: 'topup', minAmountFen: 1 }),
    'hideTopupAmount 员工按金额筛选 topup 必须拒', PERM_DENIED)
  const probeAll = ok(await get(maskTopupStaffA, '/bar/member/txn-query', { txnType: 'all', minAmountFen: 1 }),
    'hideTopupAmount 员工按金额筛选 all 仅能命中共可见消费类')
  assert.ok(probeAll.every((x) => x.type !== 1 && x.type !== 4 && x.type !== 6),
    '金额区间筛选绝不可命中被遮罩的充值/撤充/迁入类防二分反推')

  // 5c) 同时开 hideTopupAmount + hideOrderAmount：全量变动与快照遮罩 + /bar/member/txns 同步遮罩 + 禁金额筛选
  fail(await get(maskBothStaffA, '/bar/member/txn-query', { minAmountFen: 1 }),
    '全隐金额员工传 minAmountFen 必须拒', PERM_DENIED)
  const qBoth = ok(await get(maskBothStaffA, '/bar/member/txn-query', { txnType: 'all' }), '全隐金额查全量')
  for (const r of qBoth) {
    assert.equal(r.balanceMasked, true)
    assert.equal(r.afterBalance, null)
    if (r.type !== 5) {
      assert.equal(r.amountMasked, true)
      assert.equal(r.principalDelta, 0)
      assert.equal(r.giftDelta, 0)
    }
  }
  const cardTxnsMasked = ok(await get(maskBothStaffA, '/bar/member/txns', { cardId: card1Id }), '全隐金额查单卡 /txns')
  assert.ok(cardTxnsMasked.length >= 4)
  for (const t of cardTxnsMasked) {
    assert.equal(t.balanceMasked, true)
    assert.equal(t.afterPrincipal, null)
    assert.equal(t.afterGift, null)
    assert.equal(t.afterBalance, null)
    if (t.type !== 5) {
      assert.equal(t.amountMasked, true)
      assert.equal(t.principalDelta, 0)
      assert.equal(t.giftDelta, 0)
    }
  }
})
