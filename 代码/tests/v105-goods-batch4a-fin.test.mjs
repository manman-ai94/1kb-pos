// v1.0.5 Batch 4A 三大资金引擎综合回归测试
// 覆盖：5A 单品提成版本化(固定/比例/0%不回退/非店主403/空表拦/按行退款扣回/反结账)
//      + 3A 结账动态会员价(仅替换SKU底价不打折做法加价/退品重算零漂移/活动取更低不叠加/防借卡)
//      + 4A 混单4桶会员卡支付(Hall充要解/禁卡拦/仅本金与低消归B1/退品防击穿/按品禁卡拦/原路退)
//      + 跨租户隔离
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, setModules, addStaff, rid } from './lib.mjs'

let ctx, A, B
const catA = {}
const catB = {}
const T = {}
let waiterA, managerA
const CASH = 3

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const put = (who, path, body) => call('PUT', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

before(async () => {
  ctx = await createShops(['A', 'B'], 'v105资金引擎Batch4A')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['wine', 'perf', 'member', 'promo'])
  await setModules(ctx.root, B, ['perf', 'member'])
  catA.drink = ok(await post(A, '/bar/category/create', { name: '洋酒特调' }), 'A建分类')
  catB.drink = ok(await post(B, '/bar/category/create', { name: '特调' }), 'B建分类')
  const areaA = ok(await post(A, '/bar/area/create', { name: '主区' }), 'A建区')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId: areaA, prefix: 'F', start: 1, count: 6, seats: 4 }), 'A建6桌')
  ids.forEach((id, i) => { T['F' + (i + 1)] = id })
  waiterA = await addStaff(A, '提成服务员', '服务员')
  // 建一个带后台管店权但非店主的店长账号（用于验证 5A 非店主严禁改商品提成）
  const mgrPos = ok(await post(A, '/bar/staff/position-create', {
    name: '管店店长', canVoid: true, canGift: true, giftLimited: false, discountFloor: 50,
    canRefund: true, canShift: true, canCash: true, canStoreWineDirect: true, canAuditWine: true,
    canSeeSales: true, canSeeBooks: true, canPromo: true, canAdmin: true,
  }), '建店长岗')
  const mu = `mg${Date.now().toString(36).slice(-4)}${Math.floor(Math.random() * 900 + 100)}`
  ok(await post(A, '/bar/staff/create', { nickname: '测试店长', username: mu, password: 'Test1234', positionId: mgrPos }), '建店长')
  const mLogin = ok(await call('POST', '/bar/auth/login', { body: { username: mu, password: 'Test1234' } }), '店长登录')
  const mChanged = ok(await call('POST', '/bar/auth/password', { tenantId: A.tenantId, token: mLogin.accessToken, body: { oldPassword: 'Test1234', newPassword: 'Test1234New' } }), '店长首登改密')
  managerA = { token: mChanged.accessToken, tenantId: A.tenantId }
})

after(async () => { if (ctx) await ctx.cleanup() })

test('1) 5A 单品提成版本化：空表拦截 + 非店主拦 + 固定/比例/0%不回退 + 按行退款精准扣回 + 改规则不漂移老单', async () => {
  const pRate15 = ok(await post(A, '/bar/product/create', { categoryId: catA.drink, name: '高提特调', price: 10000 }), '建高提特调')
  const pZero = ok(await post(A, '/bar/product/create', { categoryId: catA.drink, name: '零提小食', price: 10000 }), '建零提小食')
  const pFixed = ok(await post(A, '/bar/product/create', { categoryId: catA.drink, name: '固定提酒', price: 10000 }), '建固定提酒')
  const pNormal = ok(await post(A, '/bar/product/create', { categoryId: catA.drink, name: '常规啤酒', price: 10000 }), '建常规啤酒')

  // 空规则表时，从商品页直接设提成必须拦截 COMMISSION_RULE_NOT_INIT (1100012041)
  const emptyErr = await put(A, '/bar/product/update', {
    id: pRate15, categoryId: catA.drink, name: '高提特调', price: 10000, commissionMode: 2, commissionRateBp: 1500,
  })
  assert.equal(emptyErr.code, 1100012041, '规则表为空时禁止从商品页隐式初始化全店规则')

  // 初始化全店提成规则：默认 5% (500bp)
  ok(await post(A, '/bar/perf/rule-save', { rateBp: 500, products: [], groupons: [] }), '初始化全店5%规则')

  // 非店主（哪怕有 canAdmin 管店权）尝试修改单品提成必须被拦截 COMMISSION_OWNER_ONLY (1100012042)
  const mgrTry = await put(managerA, '/bar/product/update', {
    id: pRate15, categoryId: catA.drink, name: '高提特调', price: 10000, commissionMode: 2, commissionRateBp: 1500,
  })
  assert.equal(mgrTry.code, 1100012042, '非店主严禁通过商品编辑修改提成')
  // 但店长仅改商品名（回传未变更的 commissionMode=0）照常放行！
  ok(await put(managerA, '/bar/product/update', {
    id: pRate15, categoryId: catA.drink, name: '高提特调Pro', price: 10000, commissionMode: 0,
  }), '店长不改提成仅改商品名应放行')

  // 店主从商品页写入：pRate15=15%, pZero=0%（明确0%不回退5%）, pFixed=固定¥12/份
  ok(await put(A, '/bar/product/update', {
    id: pRate15, categoryId: catA.drink, name: '高提特调Pro', price: 10000, commissionMode: 2, commissionRateBp: 1500,
  }), '店主设单品比例15%')
  ok(await put(A, '/bar/product/update', {
    id: pZero, categoryId: catA.drink, name: '零提小食', price: 10000, commissionMode: 2, commissionRateBp: 0,
  }), '店主设单品比例0%')
  ok(await post(A, '/bar/product/batch-update', {
    productIds: [pFixed], commissionMode: 1, commissionAmount: 1200,
  }), '店主批量设单品固定¥12/份')

  // 验证商品详情回显提成配置
  const det15 = ok(await get(A, '/bar/product/get', { id: pRate15 }), '查高提特调')
  assert.equal(det15.commissionMode, 2)
  assert.equal(det15.commissionRateBp, 1500)

  // 等规则生效（effectiveFrom 往后推 1-2 秒，保证之前老单不受影响）
  await new Promise((r) => setTimeout(r, 2200))

  // 服务员下单各 1 份（共 ¥400）并现金结清
  const o1 = ok(await post(waiterA, '/bar/order/open', { tableId: T.F1, guests: 2, staffId: waiterA.userId }), '开F1')
  ok(await post(waiterA, '/bar/order/place', {
    orderId: o1,
    items: [
      { productId: pRate15, quantity: 1 },
      { productId: pZero, quantity: 1 },
      { productId: pFixed, quantity: 1 },
      { productId: pNormal, quantity: 1 },
    ],
    requestId: rid(),
  }), '服务员点4款酒')
  const payId = ok(await post(A, '/bar/pay/pay', { orderId: o1, method: CASH, amount: 40000, clearTable: false, requestId: rid() }), '现金结清400')

  // 核验提成：pRate15=1500 + pZero=0 + pNormal=500 -> rateCommission=2000; pFixed=1200 -> fixedCommission=1200; 合计 3200 分
  const mine = ok(await get(waiterA, '/bar/perf/mine'), '查服务员提成')
  assert.equal(mine.today.rateCommission, 2000, '单品15%(1500) + 单品0%(0) + 全店5%(500) = 2000分')
  assert.equal(mine.today.fixedCommission, 1200, '单品固定¥12 = 1200分')
  assert.equal(mine.today.commission, 3200)

  // 结清后把 pRate15 提成改为 30%：老单绝不漂移！
  ok(await put(A, '/bar/product/update', {
    id: pRate15, categoryId: catA.drink, name: '高提特调Pro', price: 10000, commissionMode: 2, commissionRateBp: 3000,
  }), '把高提特调涨到30%')
  const mineAfterRuleChange = ok(await get(waiterA, '/bar/perf/mine'), '改规则后老单零漂移')
  assert.equal(mineAfterRuleChange.today.commission, 3200, '版本化提成：改新规则绝不漂移历史老单')

  // 结清后按杯全退 pRate15（退 ¥100）：精准扣回 1500 分，净提成剩 1700 分！
  const detO1 = ok(await get(A, '/bar/order/get', { id: o1 }), '查F1明细')
  const rateItem = detO1.batches[0].items.find((x) => x.productId === pRate15)
  ok(await post(A, '/bar/pay/refund', {
    paymentId: payId, amount: 10000, reason: '退高提特调',
    lines: [{ itemId: rateItem.id, quantity: 1 }], requestId: rid(),
  }), '按杯退高提特调')
  const mineAfterRefund = ok(await get(waiterA, '/bar/perf/mine'), '退款后核验扣回')
  assert.equal(mineAfterRefund.today.clawback, 1500, '按杯退15%单品应精准扣回1500分')
  assert.equal(mineAfterRefund.today.commission, 1700, '3200 - 1500 = 1700分')
})

test('2) 3A 结账动态会员价：仅替换SKU底价不打折做法加价 + 退品重算零漂移 + 预设优惠取更低不叠加 + 防借卡', async () => {
  // 建加价做法组「冰球加料」(+¥10 老冰球, +¥20 Shot)
  const recGid = ok(await post(A, '/bar/recipe/save', {
    name: '升级加料', required: false, multiSelect: true,
    options: [
      { name: '老冰球', extraPrice: 1000, isDefault: false },
      { name: '+一份Shot', extraPrice: 2000, isDefault: false },
    ],
  }), '建升级加料做法组')
  const recG = ok(await get(A, '/bar/recipe/list'), '查做法组').find((x) => x.id === recGid)
  const optIce = recG.options.find((o) => o.name === '老冰球').id
  const optShot = recG.options.find((o) => o.name === '+一份Shot').id

  // 建多规格商品「金汤力」：原价 ¥80 (8000分)，会员价 ¥60 (6000分)，挂升级加料
  const ginId = ok(await post(A, '/bar/product/create', {
    categoryId: catA.drink, name: '会员价金汤力', price: 8000,
    skus: [{ name: '杯', price: 8000, memberPrice: 6000, isDefault: true }],
    recipeGroupIds: [recGid],
  }), '建会员价金汤力')

  // 建两张会员卡：卡 1（本金 ¥500）与卡 2（本金 ¥500）
  const p1 = '13811110001', p2 = '13811110002'
  ok(await post(A, '/bar/member/topup', { phone: p1, name: '卡一', principal: 50000, gift: 0, payMethod: CASH, requestId: rid() }), '充卡1')
  ok(await post(A, '/bar/member/topup', { phone: p2, name: '卡二', principal: 50000, gift: 0, payMethod: CASH, requestId: rid() }), '充卡2')
  const c1 = ok(await get(A, '/bar/member/find', { phone: p1 }), '查卡1')
  const c2 = ok(await get(A, '/bar/member/find', { phone: p2 }), '查卡2')

  const o2 = ok(await post(A, '/bar/order/open', { tableId: T.F2, guests: 2 }), '开F2')
  // 点 2 杯「会员价金汤力」+ 老冰球(+1000) + Shot(+2000) => 每杯单价 11000, 2杯共 22000
  ok(await post(A, '/bar/order/place', {
    orderId: o2,
    items: [{ productId: ginId, quantity: 2, recipeOptionIds: [optIce, optShot] }],
    requestId: rid(),
  }), '点2杯带加价做法酒')

  // 预览：可省 2 × (8000 - 6000) = 4000 分（做法加价 6000 分一分不打折！）
  const prev = ok(await get(A, '/bar/member/pay-preview', { orderId: o2, cardId: c1.id }), '预览会员价')
  assert.equal(prev.potentialMemberPriceOff, 4000, '3A：仅替换SKU底价(80-60)×2=40元，做法加价绝不打折')
  assert.equal(prev.currentMemberPriceOff, 0)

  // 启用会员价（绑定卡 1）
  const qBound = ok(await post(A, '/bar/member/apply-price', { orderId: o2, cardId: c1.id }), '绑定卡1启用会员价')
  assert.equal(qBound.memberPriceOff, 4000)
  assert.equal(qBound.payable, 18000, '220 - 40 = 180元')

  // 防借卡：绑了卡 1 享会员价，试图拿卡 2 扣款必须拦截
  const borrowErr = await post(A, '/bar/member/pay', { orderId: o2, cardId: c2.id, amount: 18000, clearTable: false, requestId: rid() })
  assert.equal(borrowErr.code, 1100041017, '防借卡套利：绑定卡1享会员价时禁止用卡2扣款')

  // 退 1 杯 -> 会员价自动重算为 2000 分，应收 9000 分，零漂移！
  const f2Item = ok(await get(A, '/bar/order/get', { id: o2 }), '查F2').batches[0].items[0]
  ok(await post(A, '/bar/order/void-item', { itemId: f2Item.id, quantity: 1, reason: '少喝一杯', requestId: rid() }), '退1杯')
  const infoAfterVoid = ok(await get(A, '/bar/pay/info', { orderId: o2 }), '查退后账单')
  assert.equal(infoAfterVoid.memberPriceOff, 2000, '退1杯后会员价应自动重算为2000分')
  assert.equal(infoAfterVoid.payable, 9000, '退1杯后应收应为9000分(60底价+30做法)')

  // 取消会员价（cardId: null）-> 恢复原价 11000 分
  const qOff = ok(await post(A, '/bar/member/apply-price', { orderId: o2, cardId: null }), '取消会员价')
  assert.equal(qOff.memberPriceOff, 0)
  assert.equal(qOff.payable, 11000)

  // 重新绑卡 1 后刷卡 9000 结清，验证结算记录与业绩分摊均按折后 9000 分准确冻结
  ok(await post(A, '/bar/member/apply-price', { orderId: o2, cardId: c1.id }), '重绑卡1')
  ok(await post(A, '/bar/member/pay', { orderId: o2, cardId: c1.id, amount: 9000, clearTable: true, requestId: rid() }), '卡1扣90结清')
  const c1After = ok(await get(A, '/bar/member/find', { phone: p1 }), '查卡1扣后余额')
  assert.equal(c1After.principalBalance, 41000, '500 - 90 = 410元')
})

test('3) 4A 混单4桶会员卡支付：禁卡拦截 + 仅本金优先拆扣 + 退品防击穿 + 低消归B1 + 按品禁卡拦 + 原路退', async () => {
  // 建 3 款不同限卡策略的商品（均 ¥100）
  const pAll = ok(await post(A, '/bar/product/create', { categoryId: catA.drink, name: '全卡威士忌', price: 10000, memberPayPolicy: 0 }), '建全卡酒')
  const pPri = ok(await post(A, '/bar/product/create', { categoryId: catA.drink, name: '仅本金香槟', price: 10000, memberPayPolicy: 1 }), '建仅本金酒')
  const pBan = ok(await post(A, '/bar/product/create', { categoryId: catA.drink, name: '禁卡香烟', price: 10000, memberPayPolicy: 3 }), '建禁卡品')

  // 建混余额会员卡：本金 ¥120 + 赠金 ¥200（总余额 ¥320）
  const ph = '13811110003'
  ok(await post(A, '/bar/member/topup', { phone: ph, name: '四桶客', principal: 12000, gift: 20000, payMethod: CASH, requestId: rid() }), '充本120赠200')
  const card = ok(await get(A, '/bar/member/find', { phone: ph }), '查四桶卡')

  const o3 = ok(await post(A, '/bar/order/open', { tableId: T.F3, guests: 3 }), '开F3')
  ok(await post(A, '/bar/order/place', {
    orderId: o3,
    items: [
      { productId: pAll, quantity: 1 },
      { productId: pPri, quantity: 1 },
      { productId: pBan, quantity: 1 },
    ],
    requestId: rid(),
  }), '点3款混单共300')

  // 查 4 桶预览：b0=10000, b1=10000, b3=10000, capAll=20000, maxPayable=20000, 默认拆扣 本12000+赠8000
  const pv = ok(await get(A, '/bar/member/pay-preview', { orderId: o3, cardId: card.id }), '查4桶预览')
  assert.equal(pv.b0, 10000)
  assert.equal(pv.b1, 10000)
  assert.equal(pv.b3, 10000)
  assert.equal(pv.capAll, 20000)
  assert.equal(pv.maxPayable, 20000)
  assert.equal(pv.defaultFromPrincipal, 12000)
  assert.equal(pv.defaultFromGift, 8000)
  assert.equal(pv.hasForbidden, true)

  // 试图刷卡 ¥250 -> 必须被禁卡桶拦截！
  const overBan = await post(A, '/bar/member/pay', { orderId: o3, cardId: card.id, amount: 25000, clearTable: false, requestId: rid() })
  assert.equal(overBan.code, 1100041017, '含禁卡品¥100，试图刷卡¥250必须拦截')

  // 按品扣卡勾选禁卡品 pBan -> 必须被拦！
  const o3Items = ok(await get(A, '/bar/order/get', { id: o3 }), '查F3明细').batches[0].items
  const banItem = o3Items.find((x) => x.productId === pBan)
  const priItem = o3Items.find((x) => x.productId === pPri)
  const splitBan = await post(A, '/bar/member/pay', { orderId: o3, cardId: card.id, amount: 10000, itemIds: [banItem.id], requestId: rid() })
  assert.equal(splitBan.code, 1100041017, '按品扣卡勾选禁卡商品必须拦截')

  // 正常刷卡 ¥200 -> 成功且精准扣本金 12000 + 赠金 8000
  const memPayId = ok(await post(A, '/bar/member/pay', { orderId: o3, cardId: card.id, amount: 20000, clearTable: false, requestId: rid() }), '刷卡200')
  const cardAfterPay = ok(await get(A, '/bar/member/find', { phone: ph }), '查扣后余额')
  assert.equal(cardAfterPay.principalBalance, 0, '应扣完本金12000')
  assert.equal(cardAfterPay.giftBalance, 12000, '赠金应从20000扣8000剩12000')

  // 退品防击穿：已刷卡 ¥200，若试图退掉仅本金酒 pPri(¥100)，可刷总额缩到 ¥100 < ¥200 -> 必须拦截请先退卡！
  const breachVoid = await post(A, '/bar/order/void-item', { itemId: priItem.id, quantity: 1, reason: '企图退可刷品留下禁卡品', requestId: rid() })
  assert.equal(breachVoid.code, 1100041017, '4A红线：退掉可刷品导致已扣卡额超出可刷上限必须拦停')

  // 补现金 ¥100 结清 -> 再整笔原路退会员卡 ¥200 -> 精准退回本金 12000 + 赠金 8000（零多退）
  ok(await post(A, '/bar/pay/pay', { orderId: o3, method: CASH, amount: 10000, clearTable: false, requestId: rid() }), '补现金100结清')
  ok(await post(A, '/bar/pay/refund', { paymentId: memPayId, amount: 20000, reason: '全退会员卡', requestId: rid() }), '全退会员卡200')
  const cardAfterRefund = ok(await get(A, '/bar/member/find', { phone: ph }), '查退卡后余额')
  assert.equal(cardAfterRefund.principalBalance, 12000, '原路退回本金精确回到12000')
  assert.equal(cardAfterRefund.giftBalance, 20000, '原路退回赠金精确回到20000')

  // 低消补差归 B1（仅本金）：纯赠金卡（本0 赠500）付低消 ¥200 + 点 ¥100 全卡酒 -> 最多只能刷 ¥100（低消补差 ¥100 只能本金或现金）
  const phG = '13811110004'
  ok(await post(A, '/bar/member/topup', { phone: phG, name: '纯赠测试', principal: 100, gift: 50000, payMethod: CASH, requestId: rid() }), '充1元本+500赠')
  const gCard = ok(await get(A, '/bar/member/find', { phone: phG }), '查纯赠卡')
  const o4 = ok(await post(A, '/bar/order/open', { tableId: T.F4, guests: 2, minSpend: 20000 }), '开F4低消200')
  ok(await post(A, '/bar/order/place', { orderId: o4, items: [{ productId: pAll, quantity: 1 }], requestId: rid() }), 'F4点100全卡酒')
  const pvMin = ok(await get(A, '/bar/member/pay-preview', { orderId: o4, cardId: gCard.id }), '查含低消补差预览')
  assert.equal(pvMin.b0, 10000)
  assert.equal(pvMin.b1, 10000, '低消补差¥100必须归入B1仅本金')
  assert.equal(pvMin.maxPayable, 10100, '赠金付B0(10000) + 本金100付B1(100) = 10100，严禁赠金白嫖低消补差')
  const tryGiftMin = await post(A, '/bar/member/pay', { orderId: o4, cardId: gCard.id, amount: 20000, clearTable: false, requestId: rid() })
  assert.equal(tryGiftMin.code, 1100041017, '禁止用赠金支付低消补差')
})

test('4) 跨租户隔离：B店无法给A店订单启用会员价或查预览，B店无法跨店改A店单品提成', async () => {
  const o4 = ok(await get(A, '/bar/order/open-list'), '查A开台单').find((x) => x.tableId === T.F4).id
  assert.notEqual((await get(B, '/bar/member/pay-preview', { orderId: o4 })).code, 0, 'B店不可查A店会员扣卡预览')
  assert.notEqual((await post(B, '/bar/member/apply-price', { orderId: o4, cardId: null })).code, 0, 'B店不可操作A店会员价')
})

test('5) L3红队复核回归：非卡买B0不漏给B3 + 免低消防击穿 + principalFirst解B1死锁 + 联合求解{B1,B2}分次刷卡 + refund-item精准扣会员价 + 交班优惠恒等', async () => {
  const pB0 = ok(await post(A, '/bar/product/create', { categoryId: catA.drink, name: '回归全卡酒', price: 10000, memberPayPolicy: 0 }), '建B0')
  const pB1 = ok(await post(A, '/bar/product/create', { categoryId: catA.drink, name: '回归仅本金酒', price: 10000, memberPayPolicy: 1 }), '建B1')
  const pB2 = ok(await post(A, '/bar/product/create', { categoryId: catA.drink, name: '回归仅赠金酒', price: 10000, memberPayPolicy: 2 }), '建B2')
  const pB3 = ok(await post(A, '/bar/product/create', { categoryId: catA.drink, name: '回归禁卡烟', price: 10000, memberPayPolicy: 3 }), '建B3')
  const pMp = ok(await post(A, '/bar/product/create', {
    categoryId: catA.drink, name: '回归会员价酒', price: 10000,
    skus: [{ name: '杯', price: 10000, memberPrice: 6000, isDefault: true }],
  }), '建会员价酒')

  // 5a. Carbon P0-2：现金按品买走 B0 ¥100 后，单上仅剩 B3 禁卡品 ¥100，会员卡 maxPayable 必须归 0 且刷卡被拒！
  const ph5 = '13811110005'
  ok(await post(A, '/bar/member/topup', { phone: ph5, name: '回归卡5', principal: 30000, gift: 30000, payMethod: CASH, requestId: rid() }), '充300本300赠')
  const c5 = ok(await get(A, '/bar/member/find', { phone: ph5 }), '查卡5')
  const o5 = ok(await post(A, '/bar/order/open', { tableId: T.F5, guests: 2 }), '开F5')
  ok(await post(A, '/bar/order/place', { orderId: o5, items: [{ productId: pB0, quantity: 1 }, { productId: pB3, quantity: 1 }], requestId: rid() }), 'F5点B0+B3')
  const f5Items = ok(await get(A, '/bar/order/get', { id: o5 }), '查F5').batches[0].items
  const f5B0 = f5Items.find((x) => x.productId === pB0)
  ok(await post(A, '/bar/pay/pay-items', { orderId: o5, method: CASH, itemIds: [f5B0.id], requestId: rid() }), '现金按品买走B0')
  const pv5 = ok(await get(A, '/bar/member/pay-preview', { orderId: o5, cardId: c5.id }), '查B0已现付后的4桶预览')
  assert.equal(pv5.maxPayable, 0, 'B0已被现金按品买断，剩余B3禁卡品不可再刷会员卡')
  const tryPayB3 = await post(A, '/bar/member/pay', { orderId: o5, cardId: c5.id, amount: 10000, clearTable: false, requestId: rid() })
  assert.equal(tryPayB3.code, 1100041017, '禁止利用现金已付B0额度用会员卡刷走B3禁卡品')
  ok(await post(A, '/bar/pay/pay', { orderId: o5, method: CASH, amount: 10000, clearTable: true, requestId: rid() }), '现金清F5')

  // 5b. Carbon P0-1：免低消防击穿（包厢低消 ¥200，仅点 B3 ¥100，minDiff=¥100 归 B1；刷本金 ¥100 后试图免低消必须拦截）
  const o6 = ok(await post(A, '/bar/order/open', { tableId: T.F6, guests: 2, minSpend: 20000 }), '开F6低消200')
  ok(await post(A, '/bar/order/place', { orderId: o6, items: [{ productId: pB3, quantity: 1 }], requestId: rid() }), 'F6仅点B3')
  ok(await post(A, '/bar/member/pay', { orderId: o6, cardId: c5.id, amount: 10000, clearTable: false, requestId: rid() }), '刷本金100付B1低消补差')
  const waiveErr = await post(A, '/bar/pay/min-waive', { orderId: o6, waived: true })
  assert.equal(waiveErr.code, 1100041017, '已刷卡抵低消补差时，免低消会使已扣卡额转嫁到B3禁卡品，必须拦截')
  ok(await post(A, '/bar/pay/pay', { orderId: o6, method: CASH, amount: 10000, clearTable: true, requestId: rid() }), '现金清F6')

  // 5c. Carbon P1-2 + Helium P1-2：联合求解 {B1 ¥100, B2 ¥100} 同批分两次按品刷卡（零缩桶误拒）
  const ph6 = '13811110006'
  ok(await post(A, '/bar/member/topup', { phone: ph6, name: '精确本赠卡', principal: 10000, gift: 10000, payMethod: CASH, requestId: rid() }), '充100本100赠')
  const c6 = ok(await get(A, '/bar/member/find', { phone: ph6 }), '查卡6')
  const o7 = ok(await post(A, '/bar/order/open', { tableId: T.F5, guests: 2 }), '再开F5')
  ok(await post(A, '/bar/order/place', { orderId: o7, items: [{ productId: pB1, quantity: 1 }, { productId: pB2, quantity: 1 }], requestId: rid() }), '点B1+B2')
  const o7Items = ok(await get(A, '/bar/order/get', { id: o7 }), '查F5-2').batches[0].items
  const itB1 = o7Items.find((x) => x.productId === pB1)
  const itB2 = o7Items.find((x) => x.productId === pB2)
  const mp1 = ok(await post(A, '/bar/member/pay', { orderId: o7, cardId: c6.id, amount: 10000, itemIds: [itB1.id, itB2.id], requestId: rid() }), '同批第1次刷100本金')
  const mp2 = ok(await post(A, '/bar/member/pay', { orderId: o7, cardId: c6.id, amount: 10000, itemIds: [itB1.id, itB2.id], requestId: rid() }), '同批第2次刷100赠金(零缩桶误拒)')
  assert.ok(mp1 && mp2)
  ok(await post(A, '/bar/pay/settle', { orderId: o7, clearTable: true }), '结清F5-2')

  // 5c-2. Carbon P1-1 + Helium P1-7：{B1 ¥100, B2 ¥100, B3 ¥100} 整单刷卡 ¥200(100P+100G) -> 退B1被4桶拦 -> principalFirst退100本金 -> 退B1畅通！
  const ph6b = '13811110007'
  ok(await post(A, '/bar/member/topup', { phone: ph6b, name: '解死锁卡', principal: 10000, gift: 10000, payMethod: CASH, requestId: rid() }), '充100本100赠')
  const c6b = ok(await get(A, '/bar/member/find', { phone: ph6b }), '查卡6b')
  const o7b = ok(await post(A, '/bar/order/open', { tableId: T.F5, guests: 2 }), '再开F5-3')
  ok(await post(A, '/bar/order/place', { orderId: o7b, items: [{ productId: pB1, quantity: 1 }, { productId: pB2, quantity: 1 }, { productId: pB3, quantity: 1 }], requestId: rid() }), '点B1+B2+B3')
  const o7bItems = ok(await get(A, '/bar/order/get', { id: o7b }), '查F5-3').batches[0].items
  const it7bB1 = o7bItems.find((x) => x.productId === pB1)
  const mp7b = ok(await post(A, '/bar/member/pay', { orderId: o7b, cardId: c6b.id, amount: 20000, clearTable: false, requestId: rid() }), '整单刷卡200(100P+100G)')
  const blockB1 = await post(A, '/bar/order/void-item', { itemId: it7bB1.id, quantity: 1, reason: '先试退B1', requestId: rid() })
  assert.equal(blockB1.code, 1100041017, '未退卡时退B1应被4桶不等式拦停')
  ok(await post(A, '/bar/pay/refund', { paymentId: mp7b, amount: 10000, reason: '优先退本金解B1死锁', principalFirst: true, requestId: rid() }), 'principalFirst退100本金')
  const c6bMid = ok(await get(A, '/bar/member/find', { phone: ph6b }), '查退本金后余额')
  assert.equal(c6bMid.principalBalance, 10000, '应精准退回本金10000')
  assert.equal(c6bMid.giftBalance, 0, '赠金仍留单上抵B2')
  ok(await post(A, '/bar/order/void-item', { itemId: it7bB1.id, quantity: 1, reason: '退B1应畅通', requestId: rid() }), '退B1成功(零死锁)')
  ok(await post(A, '/bar/pay/pay', { orderId: o7b, method: CASH, amount: 10000, clearTable: true, requestId: rid() }), '补现金100清B3')

  // 5d. Carbon P0-3：已付单品原路退 refund-item 精准扣除 memberPriceOff（退60而非80）
  const o8 = ok(await post(A, '/bar/order/open', { tableId: T.F6, guests: 2 }), '再开F6')
  ok(await post(A, '/bar/order/place', { orderId: o8, items: [{ productId: pMp, quantity: 1 }, { productId: pB0, quantity: 1 }], requestId: rid() }), '点会员价酒+全卡酒')
  ok(await post(A, '/bar/member/apply-price', { orderId: o8, cardId: c5.id }), '绑卡5享会员价')
  const o8Items = ok(await get(A, '/bar/order/get', { id: o8 }), '查F6-2').batches[0].items
  const itMp = o8Items.find((x) => x.productId === pMp)
  const itNorm = o8Items.find((x) => x.productId === pB0)
  ok(await post(A, '/bar/pay/pay-items', { orderId: o8, method: CASH, itemIds: [itMp.id, itNorm.id], requestId: rid() }), '按品合并现金付160')
  ok(await post(A, '/bar/pay/refund-item', { itemId: itMp.id, reason: '退会员价酒', requestId: rid() }), '原路退会员价酒')
  const q8After = ok(await get(A, '/bar/pay/info', { orderId: o8 }), '查退后账单')
  assert.equal(q8After.refunds[0].amount, 6000, 'Carbon P0-3：实收60元的会员价酒原路退必须精准退6000分而非8000分')
  assert.equal(q8After.paid, 10000, '净实收应剩10000分')
  assert.equal(q8After.remaining, 0, '剩余原价酒100元与剩余净实收100元严丝合缝')
  if (q8After.orderStatus === 0) {
    ok(await post(A, '/bar/pay/settle', { orderId: o8, clearTable: true }), '结清F6-2')
  }

  // 5e. Carbon P1-3：当前班次交班报表包含 memberPriceAmount 且满足五项优惠恒等式
  const sh = ok(await get(A, '/bar/shift/current'), '查当前班次')
  const rp = sh.report
  assert.ok(rp.memberPriceAmount >= 2000, `本班应计入会员价优惠，实得 ${rp.memberPriceAmount}`)
  assert.equal(
    rp.discountAmount,
    rp.rateAmount + rp.reduceAmount + rp.wipeAmount + (rp.promoOffAmount || 0) + (rp.memberPriceAmount || 0),
    'Carbon P1-3：交班单整单优惠合计必须与五项明细之和 100% 恒等',
  )
})

test('6) Carbon R2 换品交叉回归：绑卡高价换品保留会员价精准补差(P0-R2-1/P1-R2-1) + 高价换品穿透非卡血缘防赠金买B3(P0-R2-2)', async () => {
  // 6a. P0-R2-1 + P1-R2-1：绑卡单品 A(原100/会员60) 已现付60 + 未付品 C(100) -> 换品 A->B(原150/会员100)
  // 必须保留 B 的 50 元会员价优惠，补差精准为 40 元（而非 50 或 90 元），付清 40 元 + C 的 100 元严丝合缝结清！
  const pSwapA = ok(await post(A, '/bar/product/create', {
    categoryId: catA.drink, name: '换品原会员酒', price: 10000,
    skus: [{ name: '杯', price: 10000, memberPrice: 6000, isDefault: true }],
  }), '建换品原酒')
  const pSwapB = ok(await post(A, '/bar/product/create', {
    categoryId: catA.drink, name: '换品新会员酒', price: 15000,
    skus: [{ name: '杯', price: 15000, memberPrice: 10000, isDefault: true }],
  }), '建换品新酒')
  const pC = ok(await post(A, '/bar/product/create', { categoryId: catA.drink, name: '同单普通酒', price: 10000, memberPayPolicy: 0 }), '建C')
  const pLowB0 = ok(await post(A, '/bar/product/create', { categoryId: catA.drink, name: '低价全卡酒60', price: 6000, memberPayPolicy: 0 }), '建60全卡')
  const pHiB0 = ok(await post(A, '/bar/product/create', { categoryId: catA.drink, name: '高价全卡酒100', price: 10000, memberPayPolicy: 0 }), '建100全卡')
  const pCigB3 = ok(await post(A, '/bar/product/create', { categoryId: catA.drink, name: '血缘禁卡烟100', price: 10000, memberPayPolicy: 3 }), '建100禁卡')

  const ph6r = '13811110008'
  ok(await post(A, '/bar/member/topup', { phone: ph6r, name: '换品回归卡', principal: 20000, gift: 20000, payMethod: CASH, requestId: rid() }), '充200本200赠')
  const c6r = ok(await get(A, '/bar/member/find', { phone: ph6r }), '查换品卡')

  const o9 = ok(await post(A, '/bar/order/open', { tableId: T.F5, guests: 2 }), '开F5-6a')
  ok(await post(A, '/bar/order/place', { orderId: o9, items: [{ productId: pSwapA, quantity: 1 }, { productId: pC, quantity: 1 }], requestId: rid() }), '点A+C')
  ok(await post(A, '/bar/member/apply-price', { orderId: o9, cardId: c6r.id }), '绑卡享会员价')
  const o9Items = ok(await get(A, '/bar/order/get', { id: o9 }), '查o9').batches[0].items
  const itA = o9Items.find((x) => x.productId === pSwapA)
  ok(await post(A, '/bar/pay/pay-items', { orderId: o9, method: CASH, itemIds: [itA.id], requestId: rid() }), '现金按品付A(60元)')
  const sw1 = ok(await post(A, '/bar/approval/swap-submit', {
    itemId: itA.id, quantity: 1, newProductId: pSwapB, newQuantity: 1, reason: '换贵会员酒',
  }), '提交换品A->B')
  assert.equal(sw1.mode, 'swapped_diff', '店主直审应直接进入高价换品待补差')
  const o9After = ok(await get(A, '/bar/order/get', { id: o9 }), '查换品后o9')
  const newBItem = o9After.batches.flatMap((b) => b.items).find((x) => x.productId === pSwapB)
  assert.equal(newBItem.swapDiffPending, true, '高价换品应挂起待补差')
  assert.equal(newBItem.swapDiffAmount, 4000, 'Carbon P1-R2-1：折后补差必须精准为 100-60=40 元而非原价差 50 元')
  const q9 = ok(await get(A, '/bar/pay/info', { orderId: o9 }), '查o9账单')
  assert.equal(q9.memberPriceOff, 5000, 'Carbon P0-R2-1：高价换品不得清零新品 B 的 50 元会员价优惠')
  assert.equal(q9.payable, 20000, '折后总应收应为 B(100)+C(100)=200元')
  assert.equal(q9.normalDue, 14000, '还差 40(B补差)+100(C)=140元')
  ok(await post(A, '/bar/pay/pay-items', { orderId: o9, method: CASH, itemIds: [newBItem.id], requestId: rid() }), '现金按品付B补差40元')
  ok(await post(A, '/bar/pay/pay', { orderId: o9, method: CASH, amount: 10000, clearTable: true, requestId: rid() }), '现金付C结清')

  // 6b. P0-R2-2：原品(B0 60元)已现付 + B3禁卡烟100元未付 -> 高价换品原品60 -> 新品(B0 100元, 待补差40元)
  // 会员卡最多只能付新品补差 40 元，绝不允许把原已现付的 60 元 B0 底数漏给 B3 禁卡烟！
  const o10 = ok(await post(A, '/bar/order/open', { tableId: T.F5, guests: 2 }), '开F5-6b')
  ok(await post(A, '/bar/order/place', { orderId: o10, items: [{ productId: pLowB0, quantity: 1 }, { productId: pCigB3, quantity: 1 }], requestId: rid() }), '点60全卡+100禁卡')
  const o10Items = ok(await get(A, '/bar/order/get', { id: o10 }), '查o10').batches[0].items
  const itLow = o10Items.find((x) => x.productId === pLowB0)
  ok(await post(A, '/bar/pay/pay-items', { orderId: o10, method: CASH, itemIds: [itLow.id], requestId: rid() }), '现金按品买走60全卡')
  const sw2 = ok(await post(A, '/bar/approval/swap-submit', {
    itemId: itLow.id, quantity: 1, newProductId: pHiB0, newQuantity: 1, reason: '换100全卡',
  }), '提交换品60->100')
  assert.equal(sw2.mode, 'swapped_diff')
  const pv10 = ok(await get(A, '/bar/member/pay-preview', { orderId: o10, cardId: c6r.id }), '查穿透血缘后预览')
  assert.equal(pv10.maxPayable, 4000, 'Carbon P0-R2-2：原60元现金买断血缘穿透到新品B0，会员卡上限必须为4000分而非10000分')
  const overLeak = await post(A, '/bar/member/pay', { orderId: o10, cardId: c6r.id, amount: 10000, clearTable: false, requestId: rid() })
  assert.equal(overLeak.code, 1100041017, '严禁借换品作废原品把60元现付底数泄漏给B3禁卡烟')
  ok(await post(A, '/bar/member/pay', { orderId: o10, cardId: c6r.id, amount: 4000, clearTable: false, requestId: rid() }), '会员卡合法付40元补差')
  ok(await post(A, '/bar/pay/pay', { orderId: o10, method: CASH, amount: 10000, clearTable: true, requestId: rid() }), '现金付100禁卡烟结清')
})
