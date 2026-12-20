// 1.0.9-rc3 外部 L3 红队终审全部 P0/P1/P2 修复回归测试：
// - P0-1: manualConsume 手工扣赠金绝不污染老板看板 memberGiftSpend / memberPrincipalSpend（0 订单扣卡时本金消费恒 >= 0）
// - P0-2 + P2-2: 客人扫码跨桌赠酒过滤 sellable=false 默认规格，命中可售规格按正确价格落单；全不可售则明确拦截
// - P0-3: 已付商品换品过滤 sellable=false 与已估清规格；仅剩不可售规格时抛 SWAP_PRODUCT_INVALID，禁止回退 prod.price
// - P1-1: takeBatch 单瓶与多瓶统一 :1..:N 派生 requestId，同 rid 含通配符 %/_ 绝不误命中
// - P1-2: extend-batch 带 requestId 幂等重放不双延，同 rid 改目标瓶抛 REQUEST_ID_REUSED
// - P1-4: 单瓶整支取完 take(0) 与作废 voidWine 显式清空 in_use_order_id，撤销取酒后不复活幽灵在饮桌
// - P1-5 + P2-1: listProducts 整品估清态与角标剔除 sellable=false 规格；多规格改商品名不带 SKU ID 自动同名继承防断套餐
// - P1-6: 团购套餐实时同步最新商品名；非店主库存存入明细含已取完瓶与 stockStats 汇总一致
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, setModules, addStaff, rid } from './lib.mjs'

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what) => { assert.notEqual(r.code, 0, `${what}应当失败但返回了成功`) }
const post = (who, path, body) => call('POST', path, { ...who, body })
const put = (who, path, body) => call('PUT', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

let ctx, A, staffViewAll, catId, t1, t2

before(async () => {
  ctx = await createShops(['A'], 'v109L3红队回归')
  ;({ A } = ctx.shops)
  await setModules(ctx.root, A, ['wine', 'member'])
  const areaId = ok(await post(A, '/bar/area/create', { name: '卡座', sort: 1 }), '建区')
  t1 = ok(await post(A, '/bar/table/create', { areaId, no: 'K1', seats: 4, sort: 1 }), '建桌K1')
  t2 = ok(await post(A, '/bar/table/create', { areaId, no: 'K2', seats: 4, sort: 2 }), '建桌K2')
  catId = ok(await post(A, '/bar/category/create', { name: '威士忌', sort: 1 }), '建分类')

  const posView = ok(await post(A, '/bar/staff/position-create', {
    name: '查酒岗',
    canVoid: false, canGift: false, giftLimited: false, giftCap: null, discountFloor: 100,
    canRefund: false, canShift: false, canCash: true,
    canStoreWineDirect: true, canAuditWine: false, canViewAllWine: true,
    canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
  }), '建查酒岗')
  staffViewAll = await addStaff(A, 'v109v_' + Date.now().toString().slice(-5), '查酒员工', posView)
})

after(async () => { if (ctx) await ctx.cleanup() })

test('P0-1：0 订单扣卡 + manualConsume 手工扣赠金，老板看板本赠拆分不为负', async () => {
  const ph = '13910990001'
  const cardId = ok(await post(A, '/bar/member/create', { phone: ph, name: '赠金测试卡' }), '建卡')
  // 充本金 100 元 + 赠金 50 元
  ok(await post(A, '/bar/member/topup', { cardId, principal: 10000, gift: 5000, payMethod: 3, requestId: rid() }), '充值100送50')
  // 手工扣减 130 元（扣光 100 元本金 + 30 元赠金）
  ok(await post(A, '/bar/member/manual-consume', { cardId, amount: 13000, reason: '手工核销测试', requestId: rid() }), '手工扣130元')

  const boss = ok(await get(A, '/bar/work/boss'), '查老板看板')
  assert.equal(boss.memberSpend || 0, 0, '未通过订单扣卡，看板会员消费应为 0')
  assert.equal(boss.memberGiftSpend || 0, 0, 'manualConsume 扣赠金绝不能计入看板 memberGiftSpend')
  assert.ok((boss.memberPrincipalSpend || 0) >= 0, '看板 memberPrincipalSpend 绝不能被算穿成负数')
})

test('P0-2 + P2-2 & P0-3 & P1-5：sellable=false 默认规格在跨桌赠酒、已付换品、整品估清角标中全面隔离', async () => {
  // 建双规格商品：默认规格“单支”(sellable=false, ¥100)，可售规格“一打”(sellable=true, ¥1200)
  const pDual = ok(await post(A, '/bar/product/create', {
    categoryId: catId, name: '双规隔离酒', price: 10000, status: 0, sort: 1,
    skus: [
      { name: '支', unitName: '支', price: 10000, isDefault: true, sellable: false, unitRatio: 1, status: 0, sort: 0 },
      { name: '打', unitName: '打', price: 120000, isDefault: false, sellable: true, unitRatio: 12, status: 0, sort: 1 },
    ],
  }), '建双规商品')
  // 建纯禁售默认规格商品：仅 1 个规格 sellable=false
  const pNoSell = ok(await post(A, '/bar/product/create', {
    categoryId: catId, name: '纯内部赠存酒', price: 5000, status: 0, sort: 2,
    skus: [
      { name: '支', unitName: '支', price: 5000, isDefault: true, sellable: false, unitRatio: 1, status: 0, sort: 0 },
    ],
  }), '建纯禁售商品')
  // 建普通低价基准酒（¥1000）用于已付换品
  const pBase = ok(await post(A, '/bar/product/create', {
    categoryId: catId, name: '基准酒', price: 100000, status: 0, sort: 3,
  }), '建基准酒')

  // P1-5：把 pDual 的可售“打”规格估清（而禁售“支”规格未估清），整品应立刻标为估清(status=1)
  const prods0 = ok(await get(A, '/bar/product/page', { pageNo: 1, pageSize: 100 }), '拉酒单').list
  const dual0 = prods0.find((x) => x.id === pDual)
  const dozenSku = dual0.skus.find((s) => s.name === '打')
  ok(await post(A, '/bar/soldout/set', { skuId: dozenSku.id, mode: 1 }), '估清打规格')
  const prods1 = ok(await get(A, '/bar/product/page', { pageNo: 1, pageSize: 100 }), '重拉酒单').list
  const dual1 = prods1.find((x) => x.id === pDual)
  assert.equal(dual1.status, 1, '唯一可售规格估清后，整品应为估清状态（不被 sellable=false 默认规格掩盖）')
  // 恢复估清
  ok(await post(A, '/bar/soldout/set', { skuId: dozenSku.id, mode: 0 }), '恢复打规格')

  // P0-3：开台 K1 点基准酒并付清，尝试换品到 pNoSell 必须被拒；换品到 pDual 应命中可售“打”(¥1200) 而非禁售“支”(¥100)
  const ord1 = ok(await post(A, '/bar/order/open', { tableId: t1, guests: 2, requestId: rid() }), '开台K1')
  ok(await post(A, '/bar/order/place', { orderId: ord1, items: [{ productId: pBase, quantity: 1 }], requestId: rid() }), '点基准酒')
  const d1 = ok(await get(A, '/bar/order/get', { id: ord1 }), '查单1')
  const baseItemId = d1.batches[0].items[0].id
  ok(await post(A, '/bar/pay/pay-items', { orderId: ord1, method: 3, itemIds: [baseItemId], requestId: rid() }), '现金结基准酒')

  fail(await post(A, '/bar/approval/swap-submit', {
    itemIds: [baseItemId], newItems: [{ productId: pNoSell, quantity: 1 }], reason: '换禁售品应拦',
  }), '换品到全不可售SKU商品必须拒绝')

  ok(await post(A, '/bar/approval/swap-submit', {
    itemIds: [baseItemId], newItems: [{ productId: pDual, quantity: 1 }], reason: '换双规可售打',
  }), '换品到双规商品应命中可售打(1200元)')
  const d1AfterSwap = ok(await get(A, '/bar/order/get', { id: ord1 }), '换品后查单1')
  const swappedItem = d1AfterSwap.batches.flatMap((b) => b.items).find((it) => it.productId === pDual)
  assert.ok(swappedItem, '应生成新换品明细')
  assert.equal(swappedItem.unitPrice, 120000, '换品单价应命中可售规格“打”(120000分)，绝非 sellable=false 默认规格')

  // P0-2 + P2-2：客人扫码跨桌赠酒（K1 -> K2）
  const ord2 = ok(await post(A, '/bar/order/open', { tableId: t2, guests: 2, requestId: rid() }), '开台K2')
  assert.ok(ord2 > 0)
  const tbls = ok(await get(A, '/bar/table/list'), '查桌台')
  const tk1 = tbls.find((x) => x.id === t1).qrToken
  assert.ok(tk1)
  // 赠纯禁售商品必须拦
  fail(await call('POST', '/bar/guest/gift', {
    body: { t: tk1, toTableNo: 'K2', productId: pNoSell, anonymous: false, message: '送禁售酒', requestId: rid() },
  }), '跨桌赠纯禁售商品必须拦截')
  // 赠双规商品应命中可售“打”(¥1200)，绝不按禁售“支”(¥100)
  const giftRes = ok(await call('POST', '/bar/guest/gift', {
    body: { t: tk1, toTableNo: 'K2', productId: pDual, anonymous: false, message: '请喝一打', requestId: rid() },
  }), '跨桌赠双规商品')
  assert.equal(giftRes.price, 120000, '跨桌赠酒必须命中可售规格“打”(120000分)，绝非 sellable=false 默认规格')
})

test('P1-1 + P1-2 + P1-4 + P1-6：批量取酒/延期幂等、单瓶取完与作废清 in_use_order_id、非店主存入明细对齐与团购同步改名', async () => {
  const pWine = ok(await post(A, '/bar/product/create', {
    categoryId: catId, name: '原名麦卡伦V109', price: 88000, status: 0, sort: 4,
    skus: [
      { name: '杯', unitName: '杯', price: 12000, isDefault: true, sellable: true, unitRatio: 1, status: 0, sort: 0 },
      { name: '瓶', unitName: '瓶', price: 88000, isDefault: false, sellable: true, unitRatio: 8, status: 0, sort: 1 },
    ],
  }), '建多规酒')
  // 创建团购引用该商品
  const gpId = ok(await post(A, '/bar/groupon/create', {
    platform: 1, type: 1, name: '双人威士忌套餐', price: 69900, enabled: true, sort: 1,
    contents: [{ qty: 1, productIds: [pWine], names: ['原名麦卡伦V109'], specs: [] }],
  }), '建团购')
  assert.ok(gpId > 0)

  // P2-1 + P1-6：多规格改商品名且不带 SKU ID，不报错且团购列表实时返回新商品名
  ok(await put(A, '/bar/product/update', {
    id: pWine, categoryId: catId, name: '新名麦卡伦V109', price: 88000, status: 0, sort: 4,
    skus: [
      { name: '杯', unitName: '杯', price: 12000, isDefault: true, sellable: true, unitRatio: 1, status: 0, sort: 0 },
      { name: '瓶', unitName: '瓶', price: 88000, isDefault: false, sellable: true, unitRatio: 8, status: 0, sort: 1 },
    ],
  }), '多规格改商品名(不带SKU id)')
  const gps = ok(await get(A, '/bar/groupon/list'), '查团购列表')
  const gp = gps.find((x) => x.id === gpId)
  assert.equal(gp.contents[0].names[0], '新名麦卡伦V109', '团购 contents.names 应实时反映最新商品名')
  assert.ok(gp.text.includes('新名麦卡伦V109'), '团购 text 应实时反映最新商品名')

  // 存 3 瓶酒
  const ph = '13910990002'
  const wIds = ok(await post(A, '/bar/wine/store', {
    productId: pWine, customerName: '周先生', customerPhone: ph, remain: 100, count: 3, locker: 'Z1', days: 30, requestId: rid(),
  }), '存3瓶')

  // P1-2：extend-batch 幂等保护（同 rid 重放不双延，改目标瓶抛错）
  const extRid = 'ext_' + rid()
  const beforeExt = ok(await get(A, '/bar/wine/get', { id: wIds[0] }), '延期前查瓶0')
  ok(await post(A, '/bar/wine/extend-batch', { ids: [wIds[0]], days: 15, requestId: extRid }), '首次延期15天')
  const afterExt1 = ok(await get(A, '/bar/wine/get', { id: wIds[0] }), '延期1次后查瓶0')
  ok(await post(A, '/bar/wine/extend-batch', { ids: [wIds[0]], days: 15, requestId: extRid }), '同rid重试延期')
  const afterExt2 = ok(await get(A, '/bar/wine/get', { id: wIds[0] }), '重试后查瓶0')
  assert.notEqual(afterExt1.expireAt, beforeExt.expireAt)
  assert.equal(afterExt2.expireAt, afterExt1.expireAt, '相同 requestId 重放绝不双延')
  fail(await post(A, '/bar/wine/extend-batch', { ids: [wIds[1]], days: 15, requestId: extRid }), '同rid改目标瓶必须拒')

  // P1-4：单瓶挂桌饮用后，单瓶整支 take(0) 必须显式清空 in_use_order_id，撤销取酒后不再幽灵复活在饮桌
  const ordDetail = ok(await get(A, '/bar/order/open-details'), '查开台单')
  const openOrdId = ordDetail[0].id
  ok(await post(A, '/bar/wine/use-at', { id: wIds[0], orderId: openOrdId }), '瓶0挂桌饮用')
  ok(await post(A, '/bar/wine/take', { id: wIds[0], customerPhone: ph, remainAfter: 0, requestId: rid() }), '单瓶整支取完')
  const takenDetail = ok(await get(A, '/bar/wine/get', { id: wIds[0] }), '查已取完瓶0')
  assert.equal(takenDetail.inUseOrderId, null, '单瓶整支取完必须显式清空 inUseOrderId')
  const takeLogId = takenDetail.logs.find((l) => l.type === 2).id
  ok(await post(A, '/bar/wine/undo-take', { id: wIds[0], logId: takeLogId }), '撤销取酒')
  const afterUndo = ok(await get(A, '/bar/wine/get', { id: wIds[0] }), '撤销后查瓶0')
  assert.equal(afterUndo.inUseOrderId, null, '撤销取酒后绝不复活幽灵在饮桌')

  // P1-4：voidWine 也必须显式清空 in_use_order_id
  ok(await post(A, '/bar/wine/use-at', { id: wIds[1], orderId: openOrdId }), '瓶1挂桌饮用')
  ok(await post(A, '/bar/wine/void', { id: wIds[1], reason: '测试作废' }), '作废瓶1')
  const voidedDetail = ok(await get(A, '/bar/wine/get', { id: wIds[1] }), '查作废瓶1')
  assert.equal(voidedDetail.inUseOrderId, null, '作废存酒必须显式清空 inUseOrderId')

  // P1-1：takeBatch 带通配符 % 的 rid 单瓶取酒 + 幂等重放不误撞
  const wildRid = 'tb_%_' + Date.now().toString().slice(-6)
  ok(await post(A, '/bar/wine/take-batch', { ids: [wIds[2]], customerPhone: ph, requestId: wildRid }), '带通配符rid单瓶批量取酒')
  ok(await post(A, '/bar/wine/take-batch', { ids: [wIds[2]], customerPhone: ph, requestId: wildRid }), '同rid幂等重放')
  fail(await post(A, '/bar/wine/take-batch', { ids: [wIds[0]], customerPhone: ph, requestId: wildRid }), '同rid换瓶必须拒')

  // P1-6：非店主查 stock-detail(kind=store) 应包含已取完的 wIds[2]，与 stock-stats 存酒数一致且手机号脱敏
  const stStats = ok(await get(staffViewAll, '/bar/wine/stock-stats', { range: 'today' }), '非店主查库存汇总')
  const rowStat = stStats.items.find((x) => x.productName === '新名麦卡伦V109')
  const stStoreDetail = ok(await get(staffViewAll, '/bar/wine/stock-detail', {
    kind: 'store', productName: '新名麦卡伦V109', range: 'today',
  }), '非店主查存入明细')
  assert.equal(stStoreDetail.length, rowStat.storedCount, '非店主存入明细条数应与 stockStats.storedCount 完全一致')
  assert.ok(stStoreDetail.every((r) => r.customerPhone === null), '非店主存入明细绝不返回 11 位完整手机号')
})
