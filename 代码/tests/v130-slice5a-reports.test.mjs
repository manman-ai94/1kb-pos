// v1.3.0 Slice 5A · 新建 sub-report 分包：营业报表(#6) + 商品售卖状况(#5) + 桌台状况(#9) L3 财务统计专项 E2E 测试
// 覆盖：
//   1) 权限门禁（无 canSeeSales / boardShowBizData=false / boardVisible=false 全拦）+ 日期/参数校验 + 双店严格隔离
//   2) #6 营业报表：微信/支付宝/现金/美团券/抖音券/自定义实收/非实收/会员充扣(本金+赠金)/折扣让利/赠退/在桌未结/累计签单未回 + 三大恒等式与 /bar/work/pulse 0分尾差
//   3) #5 商品售卖状况：单品与套餐区分（店内套餐+团购套餐）、整单折扣折前/折后精算、手动赠酒 vs 系统商品券/团购券验券隔离、退品与先付未付过滤、出品态纯单品拆包还原无套餐
//   4) #5 员工分类数据范围权限隔离（viewCategoryIds）：仅返授权分类与商品，顶部折前/折后/赠送汇总不泄露他类，同步防 dashboard-cards 旁路泄露
//   5) #9 桌台状况（K5）：9 项指标精确核算、物理桌总桌数排除 temp_reopen=1、同桌多轮主单计翻台、同客留桌续点(takeOver)不虚增翻台、搭台子单不计翻台、无消费撤台不计、纯先付待付 vs 后结未付、吧台直点不污染物理桌、区域筛选与订单下钻
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, barLogin, enableCreditSign, setModules, addGroupon, payGroupon, rid, bizToday, addDays } from './lib.mjs'

const PERM_DENIED = 1100007000
const WX = 1
const ALI = 2
const CASH = 3
const CUSTOM = 90
const OUTPUT_DATE_INVALID = 1100013040

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, code, what) => {
  if (code != null) assert.equal(r.code, code, `${what}期望错误码 ${code}，实得 ${r.code} ${r.msg}`)
  else assert.notEqual(r.code, 0, `${what}应当失败但返回了成功`)
}
const post = (who, path, body) => call('POST', path, { ...who, body })
const put = (who, path, body) => call('PUT', path, { ...who, body })
const del = (who, path, query) => call('DELETE', path, { ...who, query })
const get = (who, path, query) => call('GET', path, { ...who, query })

let ctx, A, B, C
let cashierA, waiterNoPermA, salesHiddenA, catRestrictedA, goodsOnlyStaffA
let creditTabIdA8
let areaHallA, areaVipA
let tablesHallA = []
let tablesVipA = []
let catBeerA, catSnackA, catComboA
let pBeerA, pWhiskyA, pSnackA, pComboA
let gMeituanSetA, gDouyinSetA
let customRevPmIdA, customNonRevPmIdA

// 独立店 C 专门测 #9 桌台状况（干净的 5 张物理桌，精确断言 K5 所有 9 项数字）
let cashierC, areaHallC, areaVipC
let tC1, tC2, tC3, vC1, vC2
let catC, pC100, pC80, pC60, pC50, pC90

const payRemaining = async (who, orderId, method, { clearTable = true, payMethodId = undefined } = {}) => {
  const info = ok(await get(who, '/bar/pay/info', { orderId }), '取账单')
  const due = info.normalDue != null ? info.normalDue : (info.payable - info.paid)
  assert.ok(due > 0, `应收应大于 0，实得 ${JSON.stringify({ payable: info.payable, paid: info.paid, normalDue: info.normalDue })}`)
  const body = { orderId, method, amount: due, clearTable, requestId: rid() }
  if (payMethodId != null) body.payMethodId = payMethodId
  const payId = ok(await post(who, '/bar/pay/pay', body), '收款')
  if (method === WX || method === ALI) {
    ok(await post(who, '/bar/pay/fake-confirm', { id: payId, method }), '模拟到账确认')
  }
  return payId
}

before(async () => {
  ctx = await createShops(['A', 'B', 'C'], 'Slice5A报表测试')
  ;({ A, B, C } = ctx.shops)
  A.userId = (await barLogin(A.username, A.password)).userId
  C.userId = (await barLogin(C.username, C.password)).userId

  await setModules(ctx.root, A, ['member', 'perf'], true)
  await setModules(ctx.root, B, ['member'], true)
  await setModules(ctx.root, C, ['member'], true)

  // 提高 A 店账号上限
  ok(await put(ctx.root, '/system/tenant/update', {
    id: A.tenantId, name: A.name, contactName: '自动测试', status: 0,
    packageId: A.packageId, expireTime: Date.now() + 7 * 24 * 3600 * 1000, accountCount: 20,
  }), '调A店账号上限')

  // A 店区域与桌台
  areaHallA = ok(await post(A, '/bar/area/create', { name: 'A大厅' }), 'A建大厅')
  areaVipA = ok(await post(A, '/bar/area/create', { name: 'A卡座' }), 'A建卡座')
  const hallIds = ok(await post(A, '/bar/table/batch-create', { areaId: areaHallA, prefix: 'A', start: 1, count: 12, seats: 4 }), 'A建大厅桌')
  const vipIds = ok(await post(A, '/bar/table/batch-create', { areaId: areaVipA, prefix: 'V', start: 1, count: 4, seats: 8 }), 'A建卡座')
  tablesHallA = hallIds.map((id, i) => ({ id, no: 'A' + (i + 1) }))
  tablesVipA = vipIds.map((id, i) => ({ id, no: 'V' + (i + 1) }))

  // A 店分类与商品（单品 + 店内套餐 + 团购套餐）
  catBeerA = ok(await post(A, '/bar/category/create', { name: '精酿啤酒' }), 'A建精酿分类')
  catSnackA = ok(await post(A, '/bar/category/create', { name: '下酒小食' }), 'A建小食分类')
  catComboA = ok(await post(A, '/bar/category/create', { name: '店内套餐类' }), 'A建套餐分类')

  pBeerA = ok(await post(A, '/bar/product/create', { categoryId: catBeerA, name: '百威精酿', price: 5000 }), 'A建百威精酿')
  pWhiskyA = ok(await post(A, '/bar/product/create', { categoryId: catBeerA, name: '麦卡伦单杯', price: 10000 }), 'A建麦卡伦')
  pSnackA = ok(await post(A, '/bar/product/create', { categoryId: catSnackA, name: '黑松露薯条', price: 4000 }), 'A建薯条')
  pComboA = ok(await post(A, '/bar/product/create', {
    categoryId: catComboA,
    name: '微醺双人套餐',
    productType: 1,
    price: 15000,
    comboGroups: [
      {
        name: '固定组合',
        groupType: 1,
        pickQty: 0,
        items: [
          { productId: pBeerA, qty: 2 },
          { productId: pSnackA, qty: 1 },
        ],
      },
    ],
  }), 'A建店内套餐')

  gMeituanSetA = await addGroupon(A, {
    platform: 1, type: 1, name: '美团畅饮套餐', price: 12000,
    contents: [{ qty: 3, productIds: [pSnackA] }],
  })
  gDouyinSetA = await addGroupon(A, {
    platform: 2, type: 1, name: '抖音微醺套餐', price: 8000,
    contents: [{ qty: 2, productIds: [pBeerA] }],
  })

  // A 店自定义支付方式：1个计入实收 + 1个不计入实收
  customRevPmIdA = ok(await post(A, '/bar/pay-method/create', {
    name: 'POS刷卡', perfRatio: 100, countInRev: true, allowRefund: true, posOrderOn: true, posTopupOn: true,
  }), 'A建自定义实收POS')
  customNonRevPmIdA = ok(await post(A, '/bar/pay-method/create', {
    name: '老板免单券', perfRatio: 0, countInRev: false, allowRefund: true, posOrderOn: true, posTopupOn: false,
  }), 'A建自定义非实收')

  // A 店员工
  cashierA = await addStaff(A, 'A吧台', {
    canShift: true, canRefund: true, canVoid: true, canGift: true, canCash: true, canSeeSales: true, canSeeBooks: true, discountFloor: 10,
  })
  await enableCreditSign(A, cashierA, 500000)

  waiterNoPermA = await addStaff(A, 'A普通服务员', { canSeeSales: false })

  salesHiddenA = await addStaff(A, 'A关经营数主管', { canSeeSales: true })
  ok(await post(A, '/bar/staff/position-update', {
    id: salesHiddenA.positionId,
    name: '关经营数',
    canVoid: false, canGift: false, discountFloor: 100, canRefund: false, canShift: false,
    canSeeSales: true, canSeeBooks: false, canPromo: false, canAdmin: false,
    giftLimited: false, giftCap: null,
    extPerms: { boardVisible: true, boardShowBizData: false },
  }), '关闭 salesHiddenA 的 boardShowBizData')

  catRestrictedA = await addStaff(A, 'A精酿主管', { canSeeSales: true })
  ok(await post(A, '/bar/staff/update-v2', {
    userId: catRestrictedA.id,
    nickname: 'A精酿主管',
    positionId: catRestrictedA.positionId,
    viewCategoryIdsProvided: true,
    viewCategoryIds: [catBeerA],
  }), '限制 catRestrictedA 仅可看精酿啤酒分类')

  goodsOnlyStaffA = await addStaff(A, 'A仅商品报表主管', { canSeeSales: true })
  ok(await post(A, '/bar/staff/position-update', {
    id: goodsOnlyStaffA.positionId,
    name: '仅商品报表',
    canVoid: false, canGift: false, discountFloor: 100, canRefund: false, canShift: false,
    canSeeSales: true, canSeeBooks: false, canPromo: false, canAdmin: false,
    giftLimited: false, giftCap: null,
    extPerms: { boardVisible: true, boardShowBizData: true, workbenchModules: ['rpt_goods'] },
  }), '配置 goodsOnlyStaffA 仅可访问 rpt_goods')

  // B 店隔离数据：建一单大额消费，确保绝不串入 A 店
  const areaB = ok(await post(B, '/bar/area/create', { name: 'B大厅' }), 'B建区域')
  const [tB1] = ok(await post(B, '/bar/table/batch-create', { areaId: areaB, prefix: 'B', start: 1, count: 2, seats: 4 }), 'B建桌')
  const catB = ok(await post(B, '/bar/category/create', { name: 'B酒类' }), 'B建分类')
  const pB = ok(await post(B, '/bar/product/create', { categoryId: catB, name: 'B天价威士忌', price: 99900 }), 'B建商品')
  const oB = ok(await post(B, '/bar/order/open', { tableId: tB1, guests: 2 }), 'B开台')
  ok(await post(B, '/bar/order/place', { orderId: oB, items: [{ productId: pB, quantity: 1 }], requestId: rid() }), 'B点单')
  await payRemaining(B, oB, CASH, { clearTable: true })

  // C 店初始化（5 张物理桌：大厅 3 桌 + 卡座 2 桌）
  areaHallC = ok(await post(C, '/bar/area/create', { name: 'C大厅' }), 'C建大厅')
  areaVipC = ok(await post(C, '/bar/area/create', { name: 'C卡座' }), 'C建卡座')
  const cHallIds = ok(await post(C, '/bar/table/batch-create', { areaId: areaHallC, prefix: 'T', start: 1, count: 3, seats: 4 }), 'C建大厅3桌')
  const cVipIds = ok(await post(C, '/bar/table/batch-create', { areaId: areaVipC, prefix: 'V', start: 1, count: 2, seats: 6 }), 'C建卡座2桌')
  tC1 = { id: cHallIds[0], no: 'T1' }
  tC2 = { id: cHallIds[1], no: 'T2' }
  tC3 = { id: cHallIds[2], no: 'T3' }
  vC1 = { id: cVipIds[0], no: 'V1' }
  vC2 = { id: cVipIds[1], no: 'V2' }

  catC = ok(await post(C, '/bar/category/create', { name: 'C酒水' }), 'C建分类')
  pC100 = ok(await post(C, '/bar/product/create', { categoryId: catC, name: 'C酒100', price: 10000 }), 'C建100')
  pC80 = ok(await post(C, '/bar/product/create', { categoryId: catC, name: 'C酒80', price: 8000 }), 'C建80')
  pC60 = ok(await post(C, '/bar/product/create', { categoryId: catC, name: 'C酒60', price: 6000 }), 'C建60')
  pC50 = ok(await post(C, '/bar/product/create', { categoryId: catC, name: 'C酒50', price: 5000 }), 'C建50')
  pC90 = ok(await post(C, '/bar/product/create', { categoryId: catC, name: 'C酒90', price: 9000 }), 'C建90')

  cashierC = await addStaff(C, 'C吧台', {
    canShift: true, canRefund: true, canVoid: true, canGift: true, canCash: true, canSeeSales: true, canSeeBooks: true,
  })
})

after(async () => { await ctx.cleanup() })

test('1. 权限门禁（canSeeSales + boardShowBizData）与日期/参数校验', async () => {
  for (const path of ['/bar/report/biz', '/bar/report/goods-sales', '/bar/report/table-status']) {
    fail(await get(waiterNoPermA, path), PERM_DENIED, `无看营业数权调 ${path} 应被拦`)
    fail(await get(salesHiddenA, path), PERM_DENIED, `boardShowBizData=false 调 ${path} 应被拦`)
  }
  const today = bizToday()
  const tomorrow = addDays(today, 1)
  const longAgo = addDays(today, -400)
  fail(await get(A, '/bar/report/biz', { fromDate: 'bad-date' }), OUTPUT_DATE_INVALID, '非法日期格式')
  fail(await get(A, '/bar/report/biz', { fromDate: tomorrow, toDate: tomorrow }), OUTPUT_DATE_INVALID, '未来营业日应拦')
  fail(await get(A, '/bar/report/biz', { fromDate: today, toDate: addDays(today, -1) }), OUTPUT_DATE_INVALID, '起止倒挂应拦')
  fail(await get(A, '/bar/report/biz', { fromDate: longAgo, toDate: today }), OUTPUT_DATE_INVALID, '超 366 天区间应拦')
  fail(await get(A, '/bar/report/table-status', { date: tomorrow }), OUTPUT_DATE_INVALID, '桌台状况未来日应拦')
  fail(await get(A, '/bar/report/goods-sales', { mode: 'hack' }), 400, '非法 mode 应拦')
  fail(await get(A, '/bar/report/goods-sales', { mode: 'sales', itemType: 'hack' }), 400, '非法 itemType 应拦')
})

test('2. #6 营业报表全渠道恒等式、美团/抖音拆分、自定义实收/非实收、会员充扣、在桌未结与累计签单未回', async () => {
  // 会员充卡：实充 ¥100（微信）+ 赠送 ¥100（店主操作）-> 消费扣卡 ¥150（先扣 ¥100 本金 + 再扣 ¥50 赠金，真测双桶拆分！）
  const memPhone = '13811112222'
  ok(await post(A, '/bar/member/topup', {
    phone: memPhone, name: '报表VIP', principal: 10000, gift: 10000, payMethod: WX, requestId: rid(),
  }), '会员充卡100送100')
  const memCard = ok(await get(cashierA, '/bar/member/find', { phone: memPhone }), '查会员卡')

  // 单1（A1）：微信支付 ¥100（1×麦卡伦）
  const o1 = ok(await post(cashierA, '/bar/order/open', { tableId: tablesHallA[0].id, guests: 2 }), '开A1')
  ok(await post(cashierA, '/bar/order/place', { orderId: o1, items: [{ productId: pWhiskyA, quantity: 1 }], requestId: rid() }), 'A1点单')
  await payRemaining(cashierA, o1, WX, { clearTable: true })

  // 单2（A2）：支付宝 ¥80（2×百威，手动8折=¥80，让利¥20）
  const o2 = ok(await post(cashierA, '/bar/order/open', { tableId: tablesHallA[1].id, guests: 2 }), '开A2')
  ok(await post(cashierA, '/bar/order/place', { orderId: o2, items: [{ productId: pBeerA, quantity: 2 }], requestId: rid() }), 'A2点单')
  ok(await post(cashierA, '/bar/pay/discount', { orderId: o2, discountRate: 80, reduceAmount: 0 }), 'A2打8折')
  await payRemaining(cashierA, o2, ALI, { clearTable: true })

  // 单3（A3）：现金 ¥100，随后结清后退款 ¥20（净现金实收 ¥80）
  const o3 = ok(await post(cashierA, '/bar/order/open', { tableId: tablesHallA[2].id, guests: 2 }), '开A3')
  ok(await post(cashierA, '/bar/order/place', { orderId: o3, items: [{ productId: pWhiskyA, quantity: 1 }], requestId: rid() }), 'A3点单')
  const pay3 = await payRemaining(cashierA, o3, CASH, { clearTable: true })
  ok(await post(cashierA, '/bar/pay/refund', {
    orderId: o3, paymentId: pay3, amount: 2000, reason: '少冰补偿', shareMode: 2, requestId: rid(),
  }), 'A3退现金20')

  // 单4（A4）：美团套餐券 ¥120 + 抖音套餐券 ¥80（各验 1 张，均落账）
  const o4 = ok(await post(cashierA, '/bar/order/open', { tableId: tablesHallA[3].id, guests: 3 }), '开A4')
  ok(await post(cashierA, '/bar/order/place', {
    orderId: o4,
    items: [
      { grouponId: gMeituanSetA, quantity: 1 },
      { grouponId: gDouyinSetA, quantity: 1 },
    ],
    requestId: rid(),
  }), 'A4点美团+抖音套餐')
  const det4 = ok(await get(cashierA, '/bar/order/get', { id: o4 }), '查A4明细')
  const allItems4 = (det4.batches || []).flatMap((b) => b.items || [])
  const mtItem4 = allItems4.find((i) => i.grouponId === gMeituanSetA)
  const dyItem4 = allItems4.find((i) => i.grouponId === gDouyinSetA)
  assert.ok(mtItem4 && dyItem4, '应找到美团和抖音套餐行')
  ok(await payGroupon(cashierA, { orderId: o4, type: 1, itemId: mtItem4.id, count: 1, codes: ['MT-5A-001'] }), '验美团券')
  ok(await payGroupon(cashierA, { orderId: o4, type: 1, itemId: dyItem4.id, count: 1, codes: ['DY-5A-001'], clearTable: true }), '验抖音券并清台')

  // 单5（A5）：自定义实收 POS刷卡 ¥150（店内套餐 1 份）
  const o5 = ok(await post(cashierA, '/bar/order/open', { tableId: tablesHallA[4].id, guests: 2 }), '开A5')
  ok(await post(cashierA, '/bar/order/place', { orderId: o5, items: [{ productId: pComboA, quantity: 1 }], requestId: rid() }), 'A5点店内套餐')
  await payRemaining(cashierA, o5, CUSTOM, { clearTable: true, payMethodId: customRevPmIdA })

  // 单6（A6）：自定义非实收 老板免单券 ¥50（不计入营业实收，单列 nonRevAmount）
  const o6 = ok(await post(cashierA, '/bar/order/open', { tableId: tablesHallA[5].id, guests: 1 }), '开A6')
  ok(await post(cashierA, '/bar/order/place', { orderId: o6, items: [{ productId: pBeerA, quantity: 1 }], requestId: rid() }), 'A6点单')
  await payRemaining(cashierA, o6, CUSTOM, { clearTable: true, payMethodId: customNonRevPmIdA })

  // 单7（A7）：会员卡扣卡消费 ¥150（店内套餐 1 份，按本金/赠金扣卡）
  const o7 = ok(await post(cashierA, '/bar/order/open', { tableId: tablesHallA[6].id, guests: 2 }), '开A7')
  ok(await post(cashierA, '/bar/order/place', { orderId: o7, items: [{ productId: pComboA, quantity: 1 }], requestId: rid() }), 'A7点店内套餐')
  ok(await post(cashierA, '/bar/member/pay', {
    orderId: o7, cardId: memCard.id, amount: 15000, clearTable: true, requestId: rid(),
  }), 'A7会员卡结清')

  // 单8（A8）：签单未回 ¥100（绝不计入当日实收与订单数，计入 unpaidCreditAmount）
  const o8 = ok(await post(cashierA, '/bar/order/open', { tableId: tablesHallA[7].id, guests: 2 }), '开A8')
  ok(await post(cashierA, '/bar/order/place', { orderId: o8, items: [{ productId: pWhiskyA, quantity: 1 }], requestId: rid() }), 'A8点单')
  creditTabIdA8 = ok(await post(cashierA, '/bar/pay/credit-sign', { orderId: o8, creditStaffUserId: cashierA.userId, requestId: rid() }), 'A8签单挂账')

  // 单9（A9）：当前在桌未结 ¥140（1×麦卡伦 ¥100 + 1×薯条 ¥40 后结未付）
  const o9 = ok(await post(cashierA, '/bar/order/open', { tableId: tablesHallA[8].id, guests: 2 }), '开A9')
  ok(await post(cashierA, '/bar/order/place', {
    orderId: o9,
    items: [{ productId: pWhiskyA, quantity: 1 }, { productId: pSnackA, quantity: 1 }],
    requestId: rid(),
  }), 'A9后结点单')

  // 查询营业报表（默认今日）与 /bar/work/pulse 对账
  const biz = ok(await get(A, '/bar/report/biz'), '查A营业报表')
  const pulse = ok(await get(A, '/bar/work/pulse', { range: 'today' }), '查A看板pulse')

  assert.equal(biz.wxRev, 10000, '微信实收 100')
  assert.equal(biz.aliRev, 8000, '支付宝实收 80')
  assert.equal(biz.cashRev, 8000, '现金实收 100-20=80')
  assert.equal(biz.meituanRev, 12000, '美团券实收 120')
  assert.equal(biz.douyinRev, 8000, '抖音券实收 80')
  assert.equal(biz.groupRev, 20000, '团购实收 = 美团+抖音 = 200')
  assert.equal(biz.otherRev, 15000, '其他自定义实收 POS刷卡 150')
  assert.equal(biz.nonRevAmount, 5000, '非实收免单券 50 单列')
  assert.equal(biz.actualRev, 61000, '营业实收 = 100+80+80+120+80+150 = 610')
  assert.equal(biz.memberSpend, 15000, '会员扣卡消费 150')
  assert.equal(biz.memberPrincipalSpend + biz.memberGiftSpend, biz.memberSpend, '本金+赠金=会员消费')
  assert.equal(biz.memberPrincipalSpend, 10000, '会员本金扣卡 100')
  assert.equal(biz.memberGiftSpend, 5000, '会员赠送扣卡 50')
  assert.equal(biz.cardTopup, 10000, '会员充值净本金 100')
  assert.equal(biz.turnover, 76000, '折后营业额 = 610 + 150 = 760')
  assert.equal(biz.totalReceived, 71000, '收款总额 = 610 + 100 = 710')

  // 四大铁律恒等式
  assert.equal(
    biz.actualRev,
    biz.wxRev + biz.aliRev + biz.cashRev + biz.meituanRev + biz.douyinRev + biz.grouponOtherRev + biz.otherRev,
    '营业实收恒等于各计入实收渠道之和',
  )
  assert.equal(biz.otherRev, biz.customRevItems.reduce((s, x) => s + x.amount, 0), 'otherRev = sum(customRevItems)')
  assert.equal(biz.nonRevAmount, biz.nonRevItems.reduce((s, x) => s + x.amount, 0), 'nonRevAmount = sum(nonRevItems)')
  assert.equal(biz.totalReceived, biz.turnover + biz.cardTopup - biz.memberSpend, '收款总额 = 营业额 + 充值 - 扣卡')

  // 与看板 /bar/work/pulse 0 分尾差
  assert.equal(biz.actualRev, pulse.rev, '营业报表实收与看板 pulse.rev 0 分尾差')
  assert.equal(biz.turnover, pulse.turnover, '营业报表营业额与看板 pulse.turnover 0 分尾差')
  assert.equal(biz.totalReceived, pulse.totalReceived, '营业报表收款总额与看板 pulse.totalReceived 0 分尾差')

  // 优惠让利 / 在桌未结 / 累计签单未回
  assert.equal(biz.discountAmount, 2000, 'A2 8折让利 20 元')
  assert.equal(biz.activeUnpaidAmount, 14000, 'A9 在桌未结 140 元')
  assert.equal(biz.unpaidCreditAmount, 10000, 'A8 累计签单未回 100 元')
  assert.equal(biz.orderCount, 7, '结清 7 单（不含 A8 签单未回与 A9 未结，且绝不含 B 店）')

  // 昨日空区间查询应全为 0，仅实时快照保留
  const yest = addDays(biz.today, -1)
  const bizYest = ok(await get(A, '/bar/report/biz', { fromDate: yest, toDate: yest }), '查昨日营业报表')
  assert.equal(bizYest.actualRev, 0)
  assert.equal(bizYest.turnover, 0)
  assert.equal(bizYest.unpaidCreditAmount, 10000, '累计签单未回为实时全店快照')
})

test('3. #5 商品售卖状况：单品/套餐区分、折前/折后精算、手动赠酒 vs 商品券/团购券验券隔离、纯单品拆包出品', async () => {
  // 给会员发 1 张系统商品券（送 1 瓶百威精酿）并在 A10 核销 + 手动赠送 1 瓶百威精酿 + 退 1 份薯条 + 先付未付 1 份麦卡伦
  const memPhone = '13811112222'
  const memCard = ok(await get(cashierA, '/bar/member/find', { phone: memPhone }), '查会员卡')
  const tplId = ok(await post(A, '/bar/member/coupon-template-save', {
    name: '赠百威精酿券',
    couponType: 1,
    productId: pBeerA,
    validMode: 2,
    validDays: 30,
    totalStock: 10,
    maxPerTable: 5,
  }), '建百威商品券模板')
  ok(await post(A, '/bar/member/coupon-issue', {
    cardId: memCard.id,
    items: [{ templateId: tplId, quantity: 1 }],
    requestId: rid(),
  }), '发1张百威商品券')
  const coupons = ok(await get(cashierA, '/bar/member/coupons', { phone: memPhone, onlyUnused: true }), '查未用商品券')
  assert.ok(coupons.length >= 1, '应至少有1张未用商品券')
  const couponCode = coupons[0].code

  const o10 = ok(await post(cashierA, '/bar/order/open', { tableId: tablesHallA[9].id, guests: 2 }), '开A10')
  // 点 1 瓶百威并手动赠送 + 点 1 份薯条并退掉 + 点 1 份先付未付麦卡伦
  ok(await post(cashierA, '/bar/order/place', {
    orderId: o10,
    items: [{ productId: pBeerA, quantity: 1 }, { productId: pSnackA, quantity: 1 }],
    requestId: rid(),
  }), 'A10点单')
  const det10 = ok(await get(cashierA, '/bar/order/get', { id: o10 }), '查A10明细')
  const items10 = (det10.batches || []).flatMap((b) => b.items || [])
  const beerItem10 = items10.find((i) => i.productId === pBeerA)
  const snackItem10 = items10.find((i) => i.productId === pSnackA)
  ok(await post(cashierA, '/bar/order/gift-item', { itemId: beerItem10.id, quantity: 1, reason: '熟客招待', requestId: rid() }), '手动赠1瓶百威')
  ok(await post(cashierA, '/bar/order/void-item', { itemId: snackItem10.id, quantity: 1, reason: '点错退掉', requestId: rid() }), '退1份薯条')

  // 核销 1 张系统商品券（百威精酿）
  ok(await post(cashierA, '/bar/order/groupon-scan-verify', {
    orderId: o10, code: couponCode, requestId: rid(),
  }), 'A10核销系统商品券')

  // 下 1 份先付未付批次（麦卡伦），应被彻底排除出商品售卖与出品
  ok(await post(cashierA, '/bar/order/place', {
    orderId: o10,
    items: [{ productId: pWhiskyA, quantity: 2 }],
    prepay: true,
    requestId: rid(),
  }), 'A10先付未付2杯麦卡伦')

  // 3a) sales 模式 · itemType=all
  const salesAll = ok(await get(A, '/bar/report/goods-sales', { mode: 'sales', itemType: 'all' }), '查商品售卖全量')
  assert.equal(salesAll.categoryRestricted, false)

  // 验证按折后销售金额降序
  for (let i = 1; i < salesAll.items.length; i++) {
    assert.ok(salesAll.items[i - 1].netAmount >= salesAll.items[i].netAmount, 'sales 态须按折后金额降序')
  }

  // 顶部汇总严格等于各行加总
  assert.equal(salesAll.totalGrossAmount, salesAll.items.reduce((s, x) => s + x.grossAmount, 0), 'totalGrossAmount 恒等')
  assert.equal(salesAll.totalNetAmount, salesAll.items.reduce((s, x) => s + x.netAmount, 0), 'totalNetAmount 恒等')
  assert.equal(salesAll.totalGiftAmount, salesAll.items.reduce((s, x) => s + x.giftAmount, 0), 'totalGiftAmount 恒等')

  // 精确核对每款商品：
  // 麦卡伦：A1(1, 10000) + A3(1, 结后退2000 -> 净8000) + A9(1, 在桌10000) = 3 份
  // （A8 签单未回 creditPending 与 A10 prepayPending 2份均严格排除!） -> 折前 30000, 折后 28000
  const rowWhisky = salesAll.items.find((x) => x.name === '麦卡伦单杯')
  assert.ok(rowWhisky, '应有麦卡伦单杯')
  assert.equal(rowWhisky.combo, false)
  assert.equal(rowWhisky.soldQty, 3, '麦卡伦应售 3 份（排除 A8 签单未回与 A10 prepayPending 2份）')
  assert.equal(rowWhisky.grossAmount, 30000)
  assert.equal(rowWhisky.netAmount, 28000, '麦卡伦折后应扣除 A3 结清后退款 ¥20（30000 - 2000 = 28000）')

  // 微醺双人套餐（店内套餐）：A5(1) + A7(1) = 2 份 -> combo=true, comboSource='shop', 折前/折后 30000
  const rowCombo = salesAll.items.find((x) => x.name === '微醺双人套餐')
  assert.ok(rowCombo, '应有店内套餐')
  assert.equal(rowCombo.combo, true)
  assert.equal(rowCombo.comboSource, 'shop')
  assert.equal(rowCombo.soldQty, 2)
  assert.equal(rowCombo.netAmount, 30000)

  // 百威精酿：A2(2份8折: 折前10000,折后8000) + A6(1份: 5000) + A10(手动赠1份 + 系统商品券核销1份)
  // => soldQty=3, giftQty=1, couponQty=1, totalQty=5, grossAmount=15000, netAmount=13000, giftAmount=5000
  const rowBeer = salesAll.items.find((x) => x.name === '百威精酿')
  assert.ok(rowBeer, '应有百威精酿')
  assert.equal(rowBeer.combo, false)
  assert.equal(rowBeer.soldQty, 3, '百威售 3 份')
  assert.equal(rowBeer.giftQty, 1, '百威手动赠 1 份（不含系统商品券！）')
  assert.equal(rowBeer.couponQty, 1, '百威系统商品券验券 1 份')
  assert.equal(rowBeer.totalQty, 5, '百威总数量 = 3+1+1 = 5')
  assert.equal(rowBeer.grossAmount, 15000, '百威折前 15000')
  assert.equal(rowBeer.netAmount, 13000, '百威折后 = A2(8000) + A6(5000) = 13000')
  assert.equal(rowBeer.giftAmount, 5000, '百威赠送原价 5000（商品券不混入赠送金额）')

  // 核对 #6 营业报表赠酒损耗与 #5 严格一致（系统商品券不混入 #6 赠酒金额/份数）
  const bizAfterGift = ok(await get(A, '/bar/report/biz'), '查赠酒与核券后的营业报表')
  assert.equal(bizAfterGift.giftCount, 1, '#6 营业报表赠酒份数仅计手动赠 1 份，不含系统商品券')
  assert.equal(bizAfterGift.giftAmount, salesAll.totalGiftAmount, '#6 营业报表 giftAmount === #5 totalGiftAmount')

  // 团购套餐：美团畅饮套餐(couponQty=1, soldQty=0, netAmount=12000) + 抖音微醺套餐(couponQty=1, soldQty=0, netAmount=8000)
  const rowMt = salesAll.items.find((x) => x.name === '美团畅饮套餐')
  const rowDy = salesAll.items.find((x) => x.name === '抖音微醺套餐')
  assert.ok(rowMt && rowDy, '应含美团与抖音团购套餐')
  assert.equal(rowMt.combo, true)
  assert.equal(rowMt.comboSource, 'groupon')
  assert.equal(rowMt.couponQty, 1)
  assert.equal(rowMt.soldQty, 0)
  assert.equal(rowMt.netAmount, 12000)
  assert.equal(rowDy.couponQty, 1)
  assert.equal(rowDy.netAmount, 8000)

  // 黑松露薯条（单点）：A9(1份, 4000)，A10 退掉 1 份不计！
  const rowSnack = salesAll.items.find((x) => x.name === '黑松露薯条')
  assert.ok(rowSnack, '应有黑松露薯条')
  assert.equal(rowSnack.soldQty, 1)
  assert.equal(rowSnack.netAmount, 4000)

  // 3b) itemType=single / combo 精准过滤（顶部总汇总跨筛选恒定，filtered* 精准反映当前子视角）
  const salesSingle = ok(await get(A, '/bar/report/goods-sales', { mode: 'sales', itemType: 'single' }), '仅看单品')
  assert.ok(salesSingle.items.every((x) => !x.combo), 'single 态不得含套餐')
  assert.equal(salesSingle.items.length, 3)
  assert.equal(salesSingle.totalNetAmount, salesAll.totalNetAmount, '切换单品时顶部全授权折后总汇总恒定')
  assert.equal(salesSingle.filteredNetAmount, salesSingle.items.reduce((s, x) => s + x.netAmount, 0), 'filteredNetAmount 等于单品行之和')

  const salesCombo = ok(await get(A, '/bar/report/goods-sales', { mode: 'sales', itemType: 'combo' }), '仅看套餐')
  assert.ok(salesCombo.items.every((x) => x.combo), 'combo 态仅含套餐')
  assert.equal(salesCombo.items.length, 3, '微醺双人套餐 + 美团畅饮套餐 + 抖音微醺套餐')
  assert.equal(salesCombo.totalNetAmount, salesAll.totalNetAmount, '切换套餐时顶部全授权折后总汇总恒定')
  assert.equal(salesCombo.filteredNetAmount, salesCombo.items.reduce((s, x) => s + x.netAmount, 0), 'filteredNetAmount 等于套餐行之和')

  // 3c) mode=output 纯单品拆包出品排行（零套餐父行，子杯完整拆包还原）
  const outputRes = ok(await get(A, '/bar/report/goods-sales', { mode: 'output' }), '查出品排行')
  assert.ok(outputRes.items.every((x) => !x.combo), 'output 态严禁残留任何套餐父行')
  for (let i = 1; i < outputRes.items.length; i++) {
    assert.ok(outputRes.items[i - 1].totalQty >= outputRes.items[i].totalQty, 'output 态须按出品总数量降序')
  }
  // 百威出品 = 单点 5 (售3+赠1+商品券1) + 微醺套餐2份×2杯(4售) + 抖音套餐1份×2杯(2券) = 11 份（售7, 赠1, 券3）
  const outBeer = outputRes.items.find((x) => x.name === '百威精酿')
  assert.ok(outBeer, '出品应有百威精酿')
  assert.equal(outBeer.totalQty, 11, '百威出品拆包总数 = 5 + 4 + 2 = 11')
  assert.equal(outBeer.soldQty, 7)
  assert.equal(outBeer.giftQty, 1)
  assert.equal(outBeer.couponQty, 3, '百威验券出品 = 系统券1 + 抖音套餐子杯2 = 3')

  // 薯条出品 = 单点 1 + 微醺套餐2份×1(2售) + 美团套餐1份×3(3券) = 6 份（售3, 赠0, 券3）
  const outSnack = outputRes.items.find((x) => x.name === '黑松露薯条')
  assert.ok(outSnack, '出品应有薯条')
  assert.equal(outSnack.totalQty, 6, '薯条出品拆包总数 = 1 + 2 + 3 = 6')
  assert.equal(outSnack.soldQty, 3)
  assert.equal(outSnack.couponQty, 3)

  // 麦卡伦出品 = 3 份（A1 + A3 + A9，排除 A8 签单未回与 A10 prepay）
  const outWhisky = outputRes.items.find((x) => x.name === '麦卡伦单杯')
  assert.equal(outWhisky.totalQty, 3)
  assert.equal(outputRes.totalQty, 20, '总出品 = 11 + 6 + 3 = 20')
  // 出品态顶部金额汇总仍保留全授权范围销售汇总
  assert.equal(outputRes.totalNetAmount, salesAll.totalNetAmount, '出品态顶部折后汇总与全范围一致')
})

test('4. #5 员工分类权限隔离（viewCategoryIds）+ 防 dashboard-cards 旁路泄露', async () => {
  const resSales = ok(await get(catRestrictedA, '/bar/report/goods-sales', { mode: 'sales', itemType: 'all' }), '受限主管查销售')
  assert.equal(resSales.categoryRestricted, true)
  assert.deepEqual(resSales.categories.map((c) => c.id), [catBeerA], '左侧仅可见授权的精酿啤酒分类')
  assert.ok(resSales.items.length > 0 && resSales.items.every((x) => x.categoryId === catBeerA), '商品列表仅含授权分类')
  // 顶部汇总严格只算 catBeerA（麦卡伦 折前30000/折后28000 + 百威 折前15000/折后13000/赠5000）
  assert.equal(resSales.totalGrossAmount, 45000, '顶部折前仅统计授权分类')
  assert.equal(resSales.totalNetAmount, 41000, '顶部折后仅统计授权分类')
  assert.equal(resSales.totalGiftAmount, 5000, '顶部赠送仅统计授权分类')

  const resOut = ok(await get(catRestrictedA, '/bar/report/goods-sales', { mode: 'output' }), '受限主管查出品')
  assert.ok(resOut.items.every((x) => x.categoryId === catBeerA), '出品态同样仅见授权分类（含套餐拆出的授权子杯，不含未授权薯条）')
  assert.ok(!resOut.items.some((x) => x.name === '黑松露薯条'), '绝不可见未授权小食分类')
  assert.equal(resOut.items.find((x) => x.name === '百威精酿').totalQty, 11, '套餐拆出的授权分类子杯仍完整统计')

  // 同步核对 dashboard-cards 也不旁路泄露未授权分类
  const cards = ok(await get(catRestrictedA, '/bar/work/dashboard-cards', { range: 'today' }), '受限主管查看板卡片')
  assert.deepEqual(cards.categories.map((c) => c.id), [catBeerA], 'dashboard-cards 分类同步受限')
  assert.ok(cards.productSalesRank.every((x) => x.categoryId === catBeerA), 'dashboard-cards 销售榜同步受限')
  assert.ok(cards.outputStatus.every((x) => x.categoryId === catBeerA), 'dashboard-cards 出品榜同步受限')
})

test('5. #9 桌台状况（K5 翻台公式、搭台不计翻台、takeOver 不虚增、无消费撤台、先付 vs 后结、复台 temp_reopen 排除、区域筛选）', async () => {
  // === C 店 T1：第 1 轮主单 ¥100 结清清台 -> 第 2 轮主单 ¥200 结清留桌 -> 同客续点(takeOver) ¥50 结清清台 -> 空台撤台 ===
  const oT1_1 = ok(await post(cashierC, '/bar/order/open', { tableId: tC1.id, guests: 2 }), 'T1第1轮开台')
  ok(await post(cashierC, '/bar/order/place', { orderId: oT1_1, items: [{ productId: pC100, quantity: 1 }], requestId: rid() }), 'T1第1轮点100')
  await payRemaining(cashierC, oT1_1, CASH, { clearTable: true })

  const oT1_2 = ok(await post(cashierC, '/bar/order/open', { tableId: tC1.id, guests: 3 }), 'T1第2轮开台')
  ok(await post(cashierC, '/bar/order/place', { orderId: oT1_2, items: [{ productId: pC100, quantity: 2 }], requestId: rid() }), 'T1第2轮点200')
  await payRemaining(cashierC, oT1_2, WX, { clearTable: false }) // 结清留桌不退台！
  // 同桌客人续点 -> 触发 takeOver() 生成关联新单，与 oT1_2 属同一轮坐席（不应算翻台！）
  ok(await post(cashierC, '/bar/order/place', { orderId: oT1_2, items: [{ productId: pC50, quantity: 1 }], requestId: rid() }), 'T1留桌续点50')
  const openAfterTakeOver = ok(await get(cashierC, '/bar/order/open-list'), '查T1接续单')
  const oT1_2b = openAfterTakeOver.find((x) => x.tableId === tC1.id && x.id !== oT1_2)
  assert.ok(oT1_2b, 'takeOver 应生成同桌接续单')
  await payRemaining(cashierC, oT1_2b.id, WX, { clearTable: true })

  // T1 复台测试：先新开 T1 占住桌（不点酒，随后撤台），同时把 oT1_1 复台生成 temp_reopen=1 临时桌 T1-复1，再重新结清并清台
  const oT1_empty = ok(await post(cashierC, '/bar/order/open', { tableId: tC1.id, guests: 1 }), 'T1空开台')
  const reopened = ok(await post(C, '/bar/order/reopen-table', { orderId: oT1_1 }), 'T1占桌时复台oT1_1生成临时桌')
  assert.equal(reopened.spawnedTemp, true, '应生成 temp_reopen=1 临时桌')
  // oT1_1 已收现金 ¥100，复台后重新点收 0 无法直接结清？重新结清并清台：
  ok(await post(C, '/bar/pay/settle', { orderId: oT1_1, clearTable: true }), '临时桌复台单重新结清并清台')
  // 撤掉空台 oT1_empty（无消费撤台，绝不计入开台与翻台！）
  ok(await post(cashierC, '/bar/order/cancel', { id: oT1_empty }), '撤掉T1无消费空台')

  // === C 店 T2：主单 ¥150（后结未付）+ 搭台子单 #1 ¥80（已付）+ 搭台子单 #2 ¥60（后结未付） ===
  const oT2_main = ok(await post(cashierC, '/bar/order/open', { tableId: tC2.id, guests: 2 }), 'T2主单开台')
  ok(await post(cashierC, '/bar/order/place', { orderId: oT2_main, items: [{ productId: pC100, quantity: 1 }, { productId: pC50, quantity: 1 }], requestId: rid() }), 'T2主单150后结')
  const oT2_sub1 = ok(await post(cashierC, '/bar/order/sub-open', { id: oT2_main, guests: 2 }), 'T2搭台子单1')
  ok(await post(cashierC, '/bar/order/place', { orderId: oT2_sub1, items: [{ productId: pC80, quantity: 1 }], requestId: rid() }), 'T2子单1点80')
  await payRemaining(cashierC, oT2_sub1, ALI, { clearTable: true })
  const oT2_sub2 = ok(await post(cashierC, '/bar/order/sub-open', { id: oT2_main, guests: 1 }), 'T2搭台子单2')
  ok(await post(cashierC, '/bar/order/place', { orderId: oT2_sub2, items: [{ productId: pC60, quantity: 1 }], requestId: rid() }), 'T2子单2点60后结')

  // === C 店 T3：纯先付待付（prepay=true）¥90，未付款未出票 ===
  const oT3 = ok(await post(cashierC, '/bar/order/open', { tableId: tC3.id, guests: 2 }), 'T3开台')
  ok(await post(cashierC, '/bar/order/place', { orderId: oT3, items: [{ productId: pC90, quantity: 1 }], prepay: true, requestId: rid() }), 'T3先付待付90')

  // === C 店 V1（卡座）：单轮消费 ¥300 已结清清台；V2 空闲 ===
  const oV1 = ok(await post(cashierC, '/bar/order/open', { tableId: vC1.id, guests: 4 }), 'V1开台')
  ok(await post(cashierC, '/bar/order/place', { orderId: oV1, items: [{ productId: pC100, quantity: 3 }], requestId: rid() }), 'V1点300')
  await payRemaining(cashierC, oV1, WX, { clearTable: true })

  // === C 店吧台直点（tableId=0）：消费 ¥100 已付，绝不污染物理桌数/开台数/翻台数 ===
  const quick = ok(await post(cashierC, '/bar/order/quick-place', { items: [{ productId: pC100, quantity: 1 }], requestId: rid() }), 'C吧台直点')
  await payRemaining(cashierC, quick.orderId, CASH, { clearTable: true })

  // 查询全店桌台状况
  const r = ok(await get(C, '/bar/report/table-status'), '查C桌台状况')
  const s = r.summary

  // 1) K5 桌数与翻台公式精准验证
  assert.equal(s.totalTables, 5, '总桌数 = 5（排除 temp_reopen=1 临时桌 T1-复1）')
  assert.equal(s.openedTables, 3, '开台数 = 3（T1, T2, V1；T3纯先付未出票与V2空台不计，吧台直点不计）')
  assert.equal(s.openRateBp, 6000, '开台率 = 3/5 = 60%')
  assert.equal(s.openRateText, '60%')
  assert.equal(s.turnoverCount, 1, '翻台数 = 1（仅 T1 翻台1次；T1续点takeOver不虚增、T2两张搭台子单不计翻台、空台撤台不计）')
  assert.equal(s.turnoverRateBp, 2000, '翻台率 = 1/5 = 20%')
  assert.equal(s.turnoverRateText, '20%')

  // 2) 金额 4 项精准验证：
  // T1: 100+200+50=350 (已付350)
  // T2: 150(后结)+80(已付)+60(后结)=290 (已付80, 待付210, 后结210)
  // T3: 90(先付待付) (已付0, 待付90, 先付待付90, 后结0)
  // V1: 300 (已付300)
  // 合计：消费=1030(103000), 已付=730(73000), 待付=300(30000), 后结=210(21000), 先付待付=90(9000)
  assert.equal(s.totalConsumeAmount, 103000, '桌台消费总金额 1030')
  assert.equal(s.paidAmount, 73000, '已付款金额 730')
  assert.equal(s.pendingPayAmount, 30000, '待付款金额 300（后结210 + 先付90）')
  assert.equal(s.postpayAmount, 21000, '后结未付金额 210')
  assert.equal(s.prepayPendingAmount, 9000, '先付待付金额 90')
  assert.equal(s.paidAmount + s.pendingPayAmount, s.totalConsumeAmount, '消费 = 已付 + 待付')

  // 3) 排行排序与明细下钻验证（T1 350 > V1 300 > T2 290 > T3 90）
  assert.deepEqual(r.tables.map((t) => t.tableNo), ['T1', 'V1', 'T2', 'T3'], '按消费总金额降序排列')
  const rowT1 = r.tables.find((t) => t.tableNo === 'T1')
  assert.equal(rowT1.mainSittingCount, 2, 'T1 主单轮数 = 2（含临时复台合并回物理桌 T1，takeOver 续点合并）')
  assert.equal(rowT1.turnoverCount, 1)
  assert.equal(rowT1.orders.length, 3, 'T1 明细含3张真实消费单，不含无消费撤台')

  const rowT2 = r.tables.find((t) => t.tableNo === 'T2')
  assert.equal(rowT2.mainSittingCount, 1)
  assert.equal(rowT2.turnoverCount, 0, 'T2 搭台子单不计翻台')
  assert.equal(rowT2.subOrderCount, 2)
  assert.equal(rowT2.postpayAmount, 21000)
  assert.equal(rowT2.orders.filter((o) => o.subNo > 0).length, 2, 'T2 下钻明细明确标注 2 张搭台子单 subNo>0')

  // 4) 区域维度汇总与 areaId 传参筛选一致
  const vipArea = r.areas.find((a) => a.id === areaVipC)
  assert.ok(vipArea, '应包含卡座区域汇总')
  assert.equal(vipArea.summary.totalTables, 2)
  assert.equal(vipArea.summary.openedTables, 1)
  assert.equal(vipArea.summary.openRateBp, 5000)
  assert.equal(vipArea.summary.turnoverCount, 0)
  assert.equal(vipArea.summary.totalConsumeAmount, 30000)

  const vipOnly = ok(await get(C, '/bar/report/table-status', { areaId: areaVipC }), '按卡座区筛选')
  assert.deepEqual(vipOnly.summary, vipArea.summary, 'areaId 传参汇总与 areas 内摘要完全一致')
  assert.deepEqual(vipOnly.tables.map((t) => t.tableNo), ['V1'], '按卡座区仅返回 V1')
})

test('6. 红队回归：workbenchModules 白名单拦截 + #5 全额退(refundAll)/退团购券防倒置/签单回款切换', async () => {
  // 6a) workbenchModules=['rpt_goods'] 仅放行 /goods-sales，严拦 /biz 与 /table-status
  ok(await get(goodsOnlyStaffA, '/bar/report/goods-sales'), '仅勾 rpt_goods 应允许商品售卖状况')
  fail(await get(goodsOnlyStaffA, '/bar/report/biz'), PERM_DENIED, '未勾 rpt_biz 应被严拦')
  fail(await get(goodsOnlyStaffA, '/bar/report/table-status'), PERM_DENIED, '未勾 rpt_table 应被严拦')

  // 6b) A11 结清后整单全额退（refundAll）：#5 sales 与 output 必须完全清零不残留
  const o11 = ok(await post(cashierA, '/bar/order/open', { tableId: tablesHallA[10].id, guests: 2 }), '开A11')
  ok(await post(cashierA, '/bar/order/place', { orderId: o11, items: [{ productId: pWhiskyA, quantity: 1 }], requestId: rid() }), 'A11点麦卡伦')
  await payRemaining(cashierA, o11, CASH, { clearTable: true })
  const beforeRefundAll = ok(await get(A, '/bar/report/goods-sales', { mode: 'sales', itemType: 'all' }), 'A11全退前查#5')
  assert.equal(beforeRefundAll.items.find((x) => x.name === '麦卡伦单杯').soldQty, 4)
  assert.equal(beforeRefundAll.items.find((x) => x.name === '麦卡伦单杯').netAmount, 38000)

  ok(await post(cashierA, '/bar/pay/refund-all', { orderId: o11, reason: '整单撤退测试', requestId: rid() }), 'A11结后整单全额退')
  const afterRefundAll = ok(await get(A, '/bar/report/goods-sales', { mode: 'sales', itemType: 'all' }), 'A11全退后查#5')
  assert.equal(afterRefundAll.items.find((x) => x.name === '麦卡伦单杯').soldQty, 3, 'refundAll 后售卖份数归回 3')
  assert.equal(afterRefundAll.items.find((x) => x.name === '麦卡伦单杯').netAmount, 28000, 'refundAll 后折后金额归回 28000')
  const outAfterRefundAll = ok(await get(A, '/bar/report/goods-sales', { mode: 'output' }), 'A11全退后查出品')
  assert.equal(outAfterRefundAll.items.find((x) => x.name === '麦卡伦单杯').totalQty, 3, 'refundAll 后出品份数同步清零')

  // 6c) A12 团购套餐结清后退团购券：绝不可将已退团购券倒置成正价 soldQty=1（sales 与 output 双验证）
  const o12 = ok(await post(cashierA, '/bar/order/open', { tableId: tablesHallA[11].id, guests: 2 }), '开A12')
  ok(await post(cashierA, '/bar/order/place', { orderId: o12, items: [{ grouponId: gDouyinSetA, quantity: 1 }], requestId: rid() }), 'A12点抖音套餐')
  const det12 = ok(await get(cashierA, '/bar/order/get', { id: o12 }), '查A12明细')
  const dyItem12 = (det12.batches || []).flatMap((b) => b.items || []).find((i) => i.grouponId === gDouyinSetA)
  ok(await payGroupon(cashierA, { orderId: o12, type: 1, itemId: dyItem12.id, count: 1, codes: ['DY-5A-REFUND'], clearTable: true }), 'A12验抖音券结清')
  const info12 = ok(await get(cashierA, '/bar/pay/info', { orderId: o12 }), '查A12收款记录')
  const pay12 = (info12.payments || []).find((p) => p.grouponItemId === dyItem12.id || p.method === 4)
  assert.ok(pay12, '应找到A12团购收款记录')
  ok(await post(cashierA, '/bar/pay/refund', {
    orderId: o12, paymentId: pay12.id, amount: pay12.amount, reason: '团购退券测试', requestId: rid(),
  }), 'A12退抖音套餐券')

  const afterGrouponRef = ok(await get(A, '/bar/report/goods-sales', { mode: 'sales', itemType: 'all' }), '退团购券后查#5')
  const dyAfter = afterGrouponRef.items.find((x) => x.name === '抖音微醺套餐')
  assert.equal(dyAfter.couponQty, 1, '退团购券后抖音套餐验券份数归回 1')
  assert.equal(dyAfter.soldQty, 0, '退团购券绝不可倒置成正价 soldQty')
  assert.equal(dyAfter.netAmount, 8000, '退团购券后折后金额归回 8000')
  const outAfterGrouponRef = ok(await get(A, '/bar/report/goods-sales', { mode: 'output' }), '退团购券后查出品')
  const outBeerAfter = outAfterGrouponRef.items.find((x) => x.name === '百威精酿')
  assert.equal(outBeerAfter.couponQty, 3, '退团购券后出品子杯验券数归回 3')
  assert.equal(outBeerAfter.soldQty, 7, '退团购券后出品子杯绝不可倒置成正价 soldQty')

  // 6d) A8 签单未回在回款前排除，回款后立即进入 #5 统计
  assert.ok(creditTabIdA8, 'A8 应有签单编号')
  ok(await post(cashierA, '/bar/pay/credit-repay', { id: creditTabIdA8, method: CASH, requestId: rid() }), 'A8签单现金回款')
  const afterRepay = ok(await get(A, '/bar/report/goods-sales', { mode: 'sales', itemType: 'all' }), '签单回款后查#5')
  const whiskyRepaid = afterRepay.items.find((x) => x.name === '麦卡伦单杯')
  assert.equal(whiskyRepaid.soldQty, 4, '签单回款后 A8 麦卡伦计入 #5（soldQty = 4）')
  assert.equal(whiskyRepaid.netAmount, 38000, '签单回款后 A8 麦卡伦净额计入 #5（net = 38000）')
})

test('7. 红队回归：#9 桌台状况全额退款排除、主单撤台子单接管波次翻台、未分配区域「其他」与非法 areaId', async () => {
  // 7a) V2 消费 ¥100 结清后全额退款（refundAll）：绝不计入 V2 开台、翻台与消费额
  const oV2_ref = ok(await post(cashierC, '/bar/order/open', { tableId: vC2.id, guests: 2 }), 'V2开台待全退')
  ok(await post(cashierC, '/bar/order/place', { orderId: oV2_ref, items: [{ productId: pC100, quantity: 1 }], requestId: rid() }), 'V2点100')
  await payRemaining(cashierC, oV2_ref, CASH, { clearTable: true })
  ok(await post(cashierC, '/bar/pay/refund-all', { orderId: oV2_ref, reason: '全退测试', requestId: rid() }), 'V2整单全额退')

  const rAfterRef = ok(await get(C, '/bar/report/table-status'), 'V2全退后查桌台状况')
  assert.equal(rAfterRef.summary.openedTables, 3, '全额退款桌不计开台（仍为 3）')
  assert.equal(rAfterRef.summary.turnoverCount, 1, '全额退款桌不计翻台（仍为 1）')
  assert.equal(rAfterRef.summary.totalConsumeAmount, 103000, '全额退款不计入桌台消费总金额')
  assert.ok(!rAfterRef.tables.some((t) => t.tableNo === 'V2'), '全额退款空桌不出现在有效消费桌台列表')

  // 7b) V2 主单开台 -> 开搭台子单 #1 -> 撤掉无消费主单（子单接管桌台并消费结清，算第 1 轮）-> 第 2 轮新客开台消费结清（翻台 +1！）
  const oV2_m = ok(await post(cashierC, '/bar/order/open', { tableId: vC2.id, guests: 1 }), 'V2第1轮主单')
  const oV2_s = ok(await post(cashierC, '/bar/order/sub-open', { id: oV2_m, guests: 2 }), 'V2第1轮搭台子单')
  ok(await post(cashierC, '/bar/order/cancel', { id: oV2_m }), '撤掉V2空主单由子单接管')
  ok(await post(cashierC, '/bar/order/place', { orderId: oV2_s, items: [{ productId: pC100, quantity: 1 }], requestId: rid() }), 'V2子单消费100')
  await payRemaining(cashierC, oV2_s, CASH, { clearTable: true })

  const oV2_w2 = ok(await post(cashierC, '/bar/order/open', { tableId: vC2.id, guests: 2 }), 'V2第2轮新客开台')
  ok(await post(cashierC, '/bar/order/place', { orderId: oV2_w2, items: [{ productId: pC80, quantity: 1 }], requestId: rid() }), 'V2第2轮消费80')
  await payRemaining(cashierC, oV2_w2, WX, { clearTable: true })

  const rWave = ok(await get(C, '/bar/report/table-status'), 'V2主撤子接管+第2轮后查桌台状况')
  const rowV2 = rWave.tables.find((t) => t.tableNo === 'V2')
  assert.ok(rowV2, 'V2 应出现在桌台列表')
  assert.equal(rowV2.mainSittingCount, 2, '主单撤台由子单续坐计第 1 轮 + 第 2 轮新客 = 2 轮主单')
  assert.equal(rowV2.turnoverCount, 1, 'V2 应精确计翻台 1 次')
  assert.equal(rowV2.totalConsumeAmount, 18000, 'V2 消费 = 100 + 80 = 180')
  assert.equal(rWave.summary.openedTables, 4, '开台数 = 4（T1, T2, V1, V2）')
  assert.equal(rWave.summary.turnoverCount, 2, '全店翻台数 = 2（T1 1次 + V2 1次）')

  // 7c) 已删除桌台/区域归入「其他」(areaId=0) + 各区加总严格等于全店汇总 + 非法 areaId 返回空汇总
  const tmpAreaId = ok(await post(C, '/bar/area/create', { name: 'C临时区' }), 'C建临时区')
  const tmpTableId = ok(await post(C, '/bar/table/create', { areaId: tmpAreaId, no: 'X1', seats: 4 }), 'C建临时桌X1')
  const oX1 = ok(await post(cashierC, '/bar/order/open', { tableId: tmpTableId, guests: 2 }), 'X1开台')
  ok(await post(cashierC, '/bar/order/place', { orderId: oX1, items: [{ productId: pC100, quantity: 1 }], requestId: rid() }), 'X1点100')
  await payRemaining(cashierC, oX1, CASH, { clearTable: true })
  ok(await del(C, '/bar/table/delete', { id: tmpTableId }), '删除X1')
  ok(await del(C, '/bar/area/delete', { id: tmpAreaId }), '删除临时区')

  const rOther = ok(await get(C, '/bar/report/table-status'), '含其他区域时查全店桌台状况')
  const otherArea = rOther.areas.find((a) => a.id === 0)
  assert.ok(otherArea && otherArea.name === '其他', 'areas 必须包含 id=0 的「其他」区域')
  assert.equal(otherArea.summary.openedTables, 1)
  assert.equal(otherArea.summary.totalConsumeAmount, 10000)
  assert.equal(
    rOther.areas.reduce((s, a) => s + a.summary.totalConsumeAmount, 0),
    rOther.summary.totalConsumeAmount,
    '各区域消费加总严格等于全店消费总金额',
  )
  assert.equal(
    rOther.areas.reduce((s, a) => s + a.summary.openedTables, 0),
    rOther.summary.openedTables,
    '各区域开台数加总严格等于全店开台数',
  )
  assert.ok(rOther.summary.openRateBp <= 10000, '开台率绝不超过 100%')

  const onlyOther = ok(await get(C, '/bar/report/table-status', { areaId: 0 }), '按 areaId=0 筛选其他区域')
  assert.deepEqual(onlyOther.tables.map((t) => t.tableNo), ['X1'], 'areaId=0 仅返回 X1')
  assert.equal(onlyOther.summary.totalConsumeAmount, 10000)

  const badArea = ok(await get(C, '/bar/report/table-status', { areaId: 999999 }), '传不存在 areaId')
  assert.equal(badArea.tables.length, 0, '不存在 areaId 应返回空桌台列表')
  assert.equal(badArea.summary.totalTables, 0, '不存在 areaId 应返回零值 summary，绝不静默回退全店汇总')
  assert.equal(badArea.summary.totalConsumeAmount, 0)
})
