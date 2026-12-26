// v1.1.2 切片 4（#3）：按订单结算加入活动折扣 + 所有结账支持多活动叠加（团购不享折扣红线）
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, setModules, rid, addStaff } from './lib.mjs'

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what) => { assert.notEqual(r.code, 0, `${what}应当失败但返回了成功`) }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

const CASH = 3
const PROMO_REMOVE_DENIED = 1100015041

let ctx, A, B, cashier, restrictedStaff
let catBeer, catWhisky, pBeer, pWhisky, gSetId, tables = []
let pBeer90Stack, pAll80Stack, pFull200Off30Stack, pExclusive70, pAutoBeer85Stack

before(async () => {
  ctx = await createShops(['A', 'B'], 'v112多活动叠加')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['member', 'promo', 'wine'])
  await setModules(ctx.root, B, ['promo'])

  cashier = await addStaff(A, '吧台小陈', { canSeeSales: true })
  restrictedStaff = await addStaff(A, '限制员', {})

  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  tables = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'M', start: 1, count: 14, seats: 4 }), '建桌台')

  catBeer = ok(await post(A, '/bar/category/create', { name: '精酿', sort: 1 }), '建分类-精酿')
  catWhisky = ok(await post(A, '/bar/category/create', { name: '洋酒', sort: 2 }), '建分类-洋酒')

  pBeer = ok(await post(A, '/bar/product/create', { categoryId: catBeer, name: 'IPA精酿', price: 10000 }), '建商品 IPA精酿')
  pWhisky = ok(await post(A, '/bar/product/create', { categoryId: catWhisky, name: '麦卡伦', price: 20000 }), '建商品 麦卡伦')

  // 团购套餐（2杯精酿，团购价 15000 分，红线：永不参与折扣）
  gSetId = ok(await post(A, '/bar/groupon/create', {
    platform: 1,
    type: 1,
    name: '微醺双人套餐',
    price: 15000,
    contents: [{ qty: 2, productIds: [pBeer] }],
  }), '建团购套餐')

  const positions = ok(await get(A, '/bar/promo/position-options'), '查岗位')
  const allPosIds = positions.map((p) => p.id)

  pBeer90Stack = ok(await post(A, '/bar/promo/create', {
    name: '精酿九折叠', type: 1, rate: 90, categoryIds: [catBeer],
    stackWithPromo: true, positionIds: allPosIds,
  }), '建精酿9折可叠')
  pAll80Stack = ok(await post(A, '/bar/promo/create', {
    name: '全场八折叠', type: 1, rate: 80,
    stackWithPromo: true, positionIds: allPosIds,
  }), '建全场8折可叠')
  pFull200Off30Stack = ok(await post(A, '/bar/promo/create', {
    name: '满两百减三十', type: 2, threshold: 20000, reduce: 3000,
    stackWithPromo: true, positionIds: allPosIds,
  }), '建满200减30可叠')
  pExclusive70 = ok(await post(A, '/bar/promo/create', {
    name: '互斥七折', type: 1, rate: 70,
    stackWithPromo: false, positionIds: allPosIds,
  }), '建互斥7折')
  pAutoBeer85Stack = ok(await post(A, '/bar/promo/create', {
    name: '自动精酿85', type: 1, rate: 85, categoryIds: [catBeer],
    stackWithPromo: true, autoApplyCashier: true, positionIds: allPosIds, enabled: false,
  }), '建自动精酿85（先停用）')
})

after(async () => {
  await ctx?.cleanup()
})

const openAndOrder = async (tableIdx, items) => {
  const oid = ok(await post(A, '/bar/order/open', { tableId: tables[tableIdx], guests: 2 }), '开台')
  ok(await post(A, '/bar/order/place', { orderId: oid, items }), '点单')
  return oid
}
const getOrderItems = async (oid) => ok(await get(A, '/bar/order/get', { id: oid }), '查订单明细').batches.flatMap((b) => b.items)

test('1. 顺序折上折（指定分类折 → 整单折 → 满减）精确算账 + 团购永不打折 + 边际优惠提示', async () => {
  // 单点：精酿 100 元 + 麦卡伦 200 元 = 300 元（30000 分）
  // 团购套餐：150 元（15000 分，红线零折扣）
  const oid = await openAndOrder(0, [
    { productId: pBeer, quantity: 1 },
    { productId: pWhisky, quantity: 1 },
    { grouponId: gSetId, quantity: 1 },
  ])

  // 第 1 条：精酿 9 折 → 精酿让 1000 分，剩余 9000 + 20000 = 29000
  ok(await post(A, '/bar/promo/apply', { orderId: oid, promoId: pBeer90Stack }), '套精酿9折')
  let usable = ok(await get(A, '/bar/promo/usable', { orderId: oid }), '查可用活动1')
  const uAll80 = usable.find((x) => x.id === pAll80Stack)
  assert.equal(uAll80.stackAction, 'stack')
  // 全场 8 折按折后剩余 29000 算 → 边际再让 5800 分（而不是按原价 30000 算 6000！）
  assert.equal(uAll80.off, 5800, '全场8折应显示折后边际减免 5800 分')

  // 第 2 条：叠加全场 8 折 → 剩余 29000 * 0.8 = 23200，合计 promoOff = 1000 + 5800 = 6800
  ok(await post(A, '/bar/promo/apply', { orderId: oid, promoId: pAll80Stack }), '叠全场8折')
  let info = ok(await get(A, '/bar/pay/info', { orderId: oid }), '查账2')
  assert.equal(info.promoOff, 6800)
  assert.equal(info.appliedPromos.length, 2)
  assert.equal(info.appliedPromos.reduce((s, x) => s + x.off, 0), info.promoOff, '明细之和必须等于 promoOff')
  assert.equal(info.setDue, 15000, '团购待收红线零折扣')
  assert.equal(info.normalDue, 30000 - 6800, '单点应收应为 23200')

  // 第 3 条：叠加满 200 减 30（此时单点折后剩余 23200 >= 20000）→ 再让 3000，合计 9800
  ok(await post(A, '/bar/promo/apply', { orderId: oid, promoId: pFull200Off30Stack }), '叠满200减30')
  info = ok(await get(A, '/bar/pay/info', { orderId: oid }), '查账3')
  assert.equal(info.promoOff, 9800)
  assert.equal(info.appliedPromos.length, 3)
  assert.equal(info.appliedPromos.reduce((s, x) => s + x.off, 0), 9800)
  assert.equal(info.setDue, 15000, '团购套餐依然零折扣')
  assert.equal(info.normalDue, 20200)

  // 校验明细 promoOff 之和 === order.promoOff，且团购行 promoOff === 0
  const items = await getOrderItems(oid)
  const sumItemOff = items.reduce((s, i) => s + (i.promoOff || 0), 0)
  assert.equal(sumItemOff, 9800, '明细 promoOff 合计必须等于整单 promoOff')
  for (const it of items.filter((x) => (x.kind || 0) !== 0)) {
    assert.equal(it.promoOff || 0, 0, '团购行/子杯 promoOff 必须恒为 0')
  }

  // 互斥活动替换：套互斥 7 折会把 3 条全替换成 1 条
  usable = ok(await get(A, '/bar/promo/usable', { orderId: oid }), '查互斥替换提示')
  assert.equal(usable.find((x) => x.id === pExclusive70).stackAction, 'replace')
  ok(await post(A, '/bar/promo/apply', { orderId: oid, promoId: pExclusive70 }), '套互斥7折替换')
  info = ok(await get(A, '/bar/pay/info', { orderId: oid }), '查替换后账')
  assert.equal(info.appliedPromos.length, 1)
  assert.equal(info.promoOff, 9000)
})

test('2. 折后不达满减门槛时 strict 拒绝', async () => {
  // 单点：麦卡伦 200 元（20000 分），套全场 8 折后剩 16000 < 20000
  const oid = await openAndOrder(1, [{ productId: pWhisky, quantity: 1 }])
  ok(await post(A, '/bar/promo/apply', { orderId: oid, promoId: pAll80Stack }), '套全场8折')
  const r = await post(A, '/bar/promo/apply', { orderId: oid, promoId: pFull200Off30Stack })
  fail(r, '折后 160 元未满 200 应拒绝叠加')
})

test('3. 按单分账 pay-items 自动扣除多活动行级 promoOff，不超收不差一分', async () => {
  const oid = await openAndOrder(2, [
    { productId: pBeer, quantity: 1 },
    { productId: pWhisky, quantity: 1 },
  ])
  ok(await post(A, '/bar/promo/apply', { orderId: oid, promoId: pBeer90Stack }), '套精酿9折')
  ok(await post(A, '/bar/promo/apply', { orderId: oid, promoId: pAll80Stack }), '叠全场8折')
  const items = await getOrderItems(oid)
  const beerItem = items.find((x) => x.productId === pBeer)
  const whiskyItem = items.find((x) => x.productId === pWhisky)
  const beerNet = beerItem.amount - (beerItem.promoOff || 0)
  const whiskyNet = whiskyItem.amount - (whiskyItem.promoOff || 0)
  assert.equal(beerNet, 7200, '精酿 100 -> 9折 90 -> 8折 72 元')
  assert.equal(whiskyNet, 16000, '麦卡伦 200 -> 8折 160 元')

  // 按品先结精酿
  ok(await post(A, '/bar/pay/pay-items', { orderId: oid, method: CASH, itemIds: [beerItem.id], requestId: rid() }), '分账付精酿')
  let info = ok(await get(A, '/bar/pay/info', { orderId: oid }), '查剩余')
  assert.equal(info.paid, 7200, '分账只应实收折后 7200 分')
  assert.equal(info.normalDue, 16000)

  // 再付剩余全额结清
  ok(await post(A, '/bar/pay/pay', { orderId: oid, method: CASH, amount: 16000, requestId: rid() }), '结清麦卡伦')
  info = ok(await get(A, '/bar/pay/info', { orderId: oid }), '查结清')
  assert.equal(info.status, 1)

  // 统计核验：两条活动各自独立计 1 次，精确让利 1000 与 5800
  const usage = ok(await get(A, '/bar/promo/usage', { range: 'today' }), '查今日活动统计')
  const u1 = usage.list.find((x) => x.promoId === pBeer90Stack)
  const u2 = usage.list.find((x) => x.promoId === pAll80Stack)
  assert.ok(u1 && u1.count === 1 && u1.amount === 1000, `精酿9折统计应为 1次/1000分，实得 ${JSON.stringify(u1)}`)
  assert.ok(u2 && u2.count === 1 && u2.amount === 5800, `全场8折统计应为 1次/5800分，实得 ${JSON.stringify(u2)}`)

  // 反结账冲回：两条活动统计同步归零
  ok(await post(A, '/bar/order/reopen', { orderId: oid }), '反结账')
  const usageAfter = ok(await get(A, '/bar/promo/usage', { range: 'today' }), '查反结账后统计')
  assert.equal(usageAfter.list.find((x) => x.promoId === pBeer90Stack), undefined, '反结账后精酿9折应冲回')
  assert.equal(usageAfter.list.find((x) => x.promoId === pAll80Stack), undefined, '反结账后全场8折应冲回')
})

test('4. 单条撤销自动活动写入 revokedPromoIds 不重挂，且保留手工叠加活动', async () => {
  ok(await post(A, '/bar/promo/enable', { id: pAutoBeer85Stack, enabled: true }), '启用自动精酿85')
  try {
    const oid = await openAndOrder(3, [{ productId: pBeer, quantity: 1 }])
    let info = ok(await get(A, '/bar/pay/info', { orderId: oid }), '自动挂载校验')
    assert.equal(info.appliedPromos.length, 1)
    assert.equal(info.appliedPromos[0].promoId, pAutoBeer85Stack)
    assert.equal(info.appliedPromos[0].auto, true)

    // 手工叠加全场 8 折
    ok(await post(A, '/bar/promo/apply', { orderId: oid, promoId: pAll80Stack }), '叠全场8折')
    info = ok(await get(A, '/bar/pay/info', { orderId: oid }), '查双活动')
    assert.equal(info.appliedPromos.length, 2)

    // 单条撤销自动精酿 85
    ok(await post(A, '/bar/promo/remove', { orderId: oid, promoId: pAutoBeer85Stack }), '单条撤销自动活动')
    info = ok(await get(A, '/bar/pay/info', { orderId: oid }), '查撤销后')
    assert.equal(info.appliedPromos.length, 1)
    assert.equal(info.appliedPromos[0].promoId, pAll80Stack)
    assert.equal(info.promoOff, 2000)

    // 再加一杯精酿：被撤销的自动活动不重挂，手工活动自动按新金额重算
    ok(await post(A, '/bar/order/place', {
      orderId: oid, items: [{ productId: pBeer, quantity: 1 }],
    }), '加单')
    info = ok(await get(A, '/bar/pay/info', { orderId: oid }), '查加单后')
    assert.equal(info.appliedPromos.length, 1, '已撤销自动活动绝不能重挂')
    assert.equal(info.appliedPromos[0].promoId, pAll80Stack)
    assert.equal(info.promoOff, 4000, '200 元全场 8 折应重算为 4000 分')
  } finally {
    ok(await post(A, '/bar/promo/enable', { id: pAutoBeer85Stack, enabled: false }), '恢复停用自动精酿85')
  }
})

test('5. 自动活动停用仅撤自动槽保留手工叠加 + 双店隔离 + 越权单条撤销拦截', async () => {
  ok(await post(A, '/bar/promo/enable', { id: pAutoBeer85Stack, enabled: true }), '启用自动精酿85')
  const oid = await openAndOrder(4, [{ productId: pBeer, quantity: 1 }])
  ok(await post(A, '/bar/promo/apply', { orderId: oid, promoId: pAll80Stack }), '叠全场8折')
  // 停用自动精酿 85 → 仅自动槽被撤，手工全场 8 折保留
  ok(await post(A, '/bar/promo/enable', { id: pAutoBeer85Stack, enabled: false }), '停用自动精酿85')
  const info = ok(await get(A, '/bar/pay/info', { orderId: oid }), '查停用后')
  assert.equal(info.appliedPromos.length, 1)
  assert.equal(info.appliedPromos[0].promoId, pAll80Stack)

  // 店 B 碰不到店 A 活动
  fail(await post(B, '/bar/promo/apply', { orderId: oid, promoId: pAll80Stack }), '跨店应用活动应失败')

  // 无权限员工无法撤销仅店主可用活动
  const pOwnerOnly = ok(await post(A, '/bar/promo/create', {
    name: '店主专享九折', type: 1, rate: 90, stackWithPromo: true, positionIds: [],
  }), '建仅店主活动')
  const oid2 = await openAndOrder(5, [{ productId: pBeer, quantity: 1 }])
  ok(await post(A, '/bar/promo/apply', { orderId: oid2, promoId: pOwnerOnly }), '店主挂活动')
  const deny = await post(restrictedStaff, '/bar/promo/remove', { orderId: oid2, promoId: pOwnerOnly })
  assert.equal(deny.code, PROMO_REMOVE_DENIED, `越权单条撤销应报 PROMO_REMOVE_DENIED，实得 ${deny.code} ${deny.msg}`)
})

test('6. P0-1 非店主 canPromo 员工不能新建或修改可叠加活动（防击穿 discountFloor）', async () => {
  const mgr = await addStaff(A, '店长小李', { canPromo: true, discountFloor: 80, canSeeSales: true })
  const badCreate = await post(mgr, '/bar/promo/create', {
    name: '违规可叠8折', type: 1, rate: 80, stackWithPromo: true,
  })
  assert.equal(badCreate.code, 1100007023, `非店主新建可叠加活动应报 PROMO_ABOVE_ME，实得 ${badCreate.code} ${badCreate.msg}`)
  const badUpdate = await post(mgr, '/bar/promo/update', {
    id: pAll80Stack, name: '全场八折叠', type: 1, rate: 80, stackWithPromo: true,
  })
  assert.equal(badUpdate.code, 1100007023, `非店主修改可叠加活动应报 PROMO_ABOVE_ME，实得 ${badUpdate.code} ${badUpdate.msg}`)
  // 普通互斥 8 折仍允许店长创建
  const okMutex = await post(mgr, '/bar/promo/create', {
    name: '合规互斥8折', type: 1, rate: 80, stackWithPromo: false,
  })
  ok(okMutex, '非店主创建合规互斥8折应允许')
})

test('7. P0-2 会员价按行精确归因：异品类叠互斥活动不连坐清零无关商品会员价', async () => {
  const pVipWhisky = ok(await post(A, '/bar/product/create', {
    categoryId: catWhisky, name: '会员价麦卡伦', price: 10000,
    skus: [{ name: '杯', price: 10000, memberPrice: 6000, isDefault: true, sellable: true }],
  }), '建会员价麦卡伦')
  const cardId = ok(await post(A, '/bar/member/create', {
    phone: '13900008888', name: 'VIP老张', priceType: 1,
  }), '建会员卡')
  const pAll60StackMem = ok(await post(A, '/bar/promo/create', {
    name: '全场六折同享会员', type: 1, rate: 60,
    stackWithPromo: true, stackWithMember: true,
  }), '建全场6折同享会员')
  const pBeer90ExclMem = ok(await post(A, '/bar/promo/create', {
    name: '精酿九折互斥会员', type: 1, rate: 90, categoryIds: [catBeer],
    stackWithPromo: true, stackWithMember: false,
  }), '建精酿9折互斥会员')

  const oid = await openAndOrder(6, [
    { productId: pVipWhisky, quantity: 1 },
    { productId: pBeer, quantity: 1 },
  ])
  ok(await post(A, '/bar/member/apply-price', { orderId: oid, cardId }), '绑会员价')
  ok(await post(A, '/bar/promo/apply', { orderId: oid, promoId: pAll60StackMem }), '套全场6折同享')
  let info = ok(await get(A, '/bar/pay/info', { orderId: oid }), '查账A')
  assert.equal(info.promoOff, 8000)
  assert.equal(info.memberPriceOff, 2400)
  assert.equal(info.normalDue, 9600, '麦卡伦3600 + 精酿6000 = 9600')

  const usable = ok(await get(A, '/bar/promo/usable', { orderId: oid }), '查可用活动')
  const uBeer = usable.find((x) => x.id === pBeer90ExclMem)
  assert.equal(uBeer.state, 'ok')
  assert.equal(uBeer.off, 600, '精酿9折应只影响精酿600分，不连坐清零麦卡伦会员价')

  ok(await post(A, '/bar/promo/apply', { orderId: oid, promoId: pBeer90ExclMem }), '叠精酿9折互斥会员')
  info = ok(await get(A, '/bar/pay/info', { orderId: oid }), '查账B')
  assert.equal(info.memberPriceOff, 2400, '麦卡伦未命中精酿活动，会员价2400必须保留')
  assert.equal(info.promoOff, 8600, '8000 + 600 = 8600')
  assert.equal(info.normalDue, 9000, '应付从9600单调降为9000，绝不能倒涨')
})

test('8. P1-1/P1-2/P1-3/P2-1 混合权限单撤 + 金额隐私遮罩 + 单撤自动不连坐 + 手动替换全名', async () => {
  // P1-1 + P2-1
  const pOwnerStack = ok(await post(A, '/bar/promo/create', {
    name: '店主专享可叠', type: 1, rate: 95, stackWithPromo: true, positionIds: [],
  }), '建店主可叠')
  const oid = await openAndOrder(7, [{ productId: pBeer, quantity: 1 }])
  ok(await post(A, '/bar/promo/apply', { orderId: oid, promoId: pOwnerStack }), '店主挂活动')
  ok(await post(cashier, '/bar/promo/apply', { orderId: oid, promoId: pAll80Stack }), '收银员叠全场8折')

  const cInfo = ok(await get(cashier, '/bar/pay/info', { orderId: oid }), '收银员查账')
  assert.equal(cInfo.promoOrderLocked, false, '订单本身未锁定')
  assert.equal(cInfo.canTouchPromo, false, '含店主活动整单不可全撤')
  const eOwner = cInfo.appliedPromos.find((x) => x.promoId === pOwnerStack)
  const eCashier = cInfo.appliedPromos.find((x) => x.promoId === pAll80Stack)
  assert.equal(eOwner.canTouch, false)
  assert.equal(eCashier.canTouch, true, '收银员必须能单撤自己叠的活动')
  // P2-1：手动折扣替换确认文案须包含全部活动名
  const rep = await post(A, '/bar/pay/discount', { orderId: oid, discountRate: 85, reduceAmount: 0 })
  assert.equal(rep.code, 1100005040, `应报 PAY_REPLACES_PROMO，实得 ${rep.code} ${rep.msg}`)
  assert.ok(String(rep.msg).includes('店主专享可叠') && String(rep.msg).includes('全场八折叠'), `替换文案漏活动名：${rep.msg}`)

  // P1-2：金额隐私遮罩必须脱敏 appliedPromos[].off 和 /usable off
  const masked = await addStaff(A, '遮罩员', { extPerms: { hideOrderAmount: true } })
  const mInfo = ok(await get(masked, '/bar/pay/info', { orderId: oid }), '遮罩员查账')
  assert.ok(mInfo.appliedPromos.every((x) => x.off === 0), '遮罩员看到的 appliedPromos[].off 必须全为 0')
  const mUsable = ok(await get(masked, '/bar/promo/usable', { orderId: oid }), '遮罩员查可用活动')
  assert.ok(mUsable.every((x) => (x.off || 0) === 0), '遮罩员看到的 usable off 必须全为 0')

  // 收银员单撤自己的活动成功
  ok(await post(cashier, '/bar/promo/remove', { orderId: oid, promoId: pAll80Stack }), '收银员单撤自己叠的')
  const after = ok(await get(cashier, '/bar/pay/info', { orderId: oid }), '查单撤后')
  assert.equal(after.appliedPromos.length, 1)
  assert.equal(after.appliedPromos[0].promoId, pOwnerStack)

  // P1-3：单撤唯一自动活动不连坐封杀其他自动活动
  const pAutoWhisky = ok(await post(A, '/bar/promo/create', {
    name: '自动洋酒9折', type: 1, rate: 90, categoryIds: [catWhisky],
    stackWithPromo: true, autoApplyCashier: true, enabled: false,
  }), '建自动洋酒9折')
  ok(await post(A, '/bar/promo/enable', { id: pAutoBeer85Stack, enabled: true }), '启用自动精酿85')
  ok(await post(A, '/bar/promo/enable', { id: pAutoWhisky, enabled: true }), '启用自动洋酒9折')
  try {
    const oidA = await openAndOrder(8, [{ productId: pBeer, quantity: 1 }])
    let iA = ok(await get(A, '/bar/pay/info', { orderId: oidA }), '自动精酿挂载')
    assert.equal(iA.appliedPromos[0].promoId, pAutoBeer85Stack)
    // 单撤唯一自动活动
    ok(await post(A, '/bar/promo/remove', { orderId: oidA, promoId: pAutoBeer85Stack }), '单撤自动精酿85')
    iA = ok(await get(A, '/bar/pay/info', { orderId: oidA }), '查空活动')
    assert.equal(iA.appliedPromos.length, 0)
    assert.equal(iA.autoPromoRevoked, false, '单撤不应把全局 autoPromoRevoked 置 true')
    // 加点洋酒：另一条自动活动必须正常挂载
    ok(await post(A, '/bar/order/place', { orderId: oidA, items: [{ productId: pWhisky, quantity: 1 }] }), '加洋酒')
    iA = ok(await get(A, '/bar/pay/info', { orderId: oidA }), '查洋酒自动挂载')
    assert.equal(iA.appliedPromos.length, 1)
    assert.equal(iA.appliedPromos[0].promoId, pAutoWhisky, '未撤销的自动洋酒9折应正常挂载')
  } finally {
    ok(await post(A, '/bar/promo/enable', { id: pAutoBeer85Stack, enabled: false }), '停用自动精酿85')
    ok(await post(A, '/bar/promo/enable', { id: pAutoWhisky, enabled: false }), '停用自动洋酒9折')
  }
})

test('9. P1-5 交班单按 promos_json 经手人精准归责 + P2-2 并台继承 revokedPromoIds', async () => {
  // 确认当前已有营业中班次，若无则由店主开班
  const existingShift = await get(A, '/bar/shift/current')
  if (existingShift.code !== 0 || !existingShift.data) {
    ok(await post(A, '/bar/shift/open', {}), '店主开班')
  }
  ok(await post(A, '/bar/promo/enable', { id: pAutoBeer85Stack, enabled: true }), '启用自动精酿85')
  try {
    // 桌 9：自动精酿85（by=null, 1500分）+ 收银员叠全场8折（by=cashier, 1700分）→ 结清
    const oidS = await openAndOrder(9, [{ productId: pBeer, quantity: 1 }])
    ok(await post(cashier, '/bar/promo/apply', { orderId: oidS, promoId: pAll80Stack }), '收银员叠全场8折')
    const iS = ok(await get(cashier, '/bar/pay/info', { orderId: oidS }), '查账')
    assert.equal(iS.promoOff, 3200, '10000->8500(1500)->6800(1700)')
    ok(await post(cashier, '/bar/pay/pay', { orderId: oidS, method: CASH, amount: iS.normalDue, requestId: rid() }), '结清')
    const curShift = ok(await get(A, '/bar/shift/current'), '查当前班次')
    const op = ((curShift.report && curShift.report.operators) || []).find((x) => x.userId === cashier.id)
    assert.ok(op, `交班单应包含收银员操作员行，实得 ${JSON.stringify(curShift.report && curShift.report.operators)}`)
    assert.equal(op.promoOff, 1700, `收银员仅应对自己叠加的1700分负责（不含自动1500），实得 ${op.promoOff}`)

    // P2-2：并台保留 revokedPromoIds，被单撤的自动活动并入空单后不复活
    const fromOid = await openAndOrder(10, [{ productId: pBeer, quantity: 1 }])
    ok(await post(A, '/bar/promo/apply', { orderId: fromOid, promoId: pAll80Stack }), '挂手工活动')
    ok(await post(A, '/bar/promo/remove', { orderId: fromOid, promoId: pAutoBeer85Stack }), '单撤自动精酿85')
    ok(await post(A, '/bar/promo/remove', { orderId: fromOid, promoId: pAll80Stack }), '再撤手工活动')
    const toOid = ok(await post(A, '/bar/order/open', { tableId: tables[11], guests: 2 }), '开空目标桌')
    ok(await post(A, '/bar/order/merge', { fromId: fromOid, toId: toOid }), '并台')
    const toInfo = ok(await get(A, '/bar/pay/info', { orderId: toOid }), '查并台后目标桌')
    assert.equal(toInfo.appliedPromos.length, 0, '被单撤的自动精酿85并台后绝不能复活')
  } finally {
    ok(await post(A, '/bar/promo/enable', { id: pAutoBeer85Stack, enabled: false }), '停用自动精酿85')
  }
})
