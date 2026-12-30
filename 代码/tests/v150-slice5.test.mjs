// v1.5.0 Slice 5 · #13 桌台商品售卖满额起算营业计提业绩（SQL 143，L3 核心业绩提成片）
// 覆盖：
//   1) 桌台管理 perfThresholdFen（[0, 100_000_000] 校验）/ perfThresholdMkt / perfThresholdWaiter CRUD & 批量新增 & 默认全勾 & 改桌台不倒算老单 & 双店隔离
//   2) 未满额归零（4方营销[pulse/perf-board/team-rank/shift] 0分恒等 + Split.counts=0 + 固定提成归0 + waiter-summary 有效业绩0 + team-rank 不出假会员卡账单）
//      & 双轨促销员提成不受门槛误伤（BarPerfService + /bar/report/promo 一致，退款按原比例精准扣回）
//   3) 超额精确计提（4方营销 + waiter-summary 0分恒等 + 固定提成按最终有效业绩/分到金额打折）+ 低消补差 minDiff 不计入商品净额判定 + 营销/点单单维度独立开关
//   4) 搭台不算（subNo > 0 置 0，不并入主单凑门槛且自身不受门槛约束；搭台子单 takeOver 续点仍为 0；开高门槛包厢→搭台→撤空主单留守子单继承防逃门槛）
//   5) 续点 takeOver 扣减剩余门槛（扣前单净消费 = payAmount - minDiff - afterSettleAllRefunds；事后前单再退不倒算已结第 2 单；第 3 轮满额后归 0）
//   6) 换桌 moveOrder / 并台 mergeOrder 取 Math.max 防逃门槛 + 换桌主单走后留守子单晋升继承原主单门槛
//   7) 多点单员等比摊扣 0 分尾差（Set B 在桌未结实时套用 + Set A 已结清 + waiter-perf/detail 0 分闭合）
//   8) 与商品不计提 / 会员卡不计提叠加 + 多次部分退款跌破门槛单调回落归零 + 反结账冲平归 0
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, enableCreditSign, barLogin, setModules, rid, sql } from './lib.mjs'

const WX = 1
const CASH = 3

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what) => { assert.notEqual(r.code, 0, `${what}应当失败但返回了成功`) }
const post = (who, path, body) => call('POST', path, { ...who, body })
const put = (who, path, body) => call('PUT', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const sleep = (ms) => new Promise((r) => setTimeout(r, ms))

let ctx, A, B
let areaA, areaB
let catA, catB
let p100, pFixed, pPromo, pNoComm, pB, setGroupon
let cashier
let mkt1, mkt2, mkt3, mkt4, mkt5, mkt6, mkt7, mkt8, mkt9, mkt10, mkt11, mkt12
let mkt13, mkt14, mkt15, mkt16, mkt17, mkt18, mkt19, mkt20, mkt21, mkt22, mkt23, mkt24
let w1, w2, w3, w4, w5, w6, w7, w8, w9, w10, w11, w12, w13, w14
let w15, w16, w17, w18, w19, w20, w21, w22, w23
let promoter1

const roundDiv = (a, b) => Math.floor((2 * a + b) / (2 * b))

async function createTable(shop, areaId, no, extra = {}) {
  const id = ok(await post(shop, '/bar/table/create', {
    areaId, no, seats: 4, minSpend: 0, ...extra,
  }), `建桌 ${no}`)
  return { id, no }
}

async function openAndPlace(who, tableId, items, { staffId = null, minSpend = null } = {}) {
  const body = { tableId, guests: 2, requestId: rid('op') }
  if (staffId != null) body.staffId = staffId
  if (minSpend != null) body.minSpend = minSpend
  const oid = ok(await post(who, '/bar/order/open', body), '开台')
  if (items && items.length) {
    ok(await post(who, '/bar/order/place', { orderId: oid, items, requestId: rid('pl') }), '点单')
  }
  return oid
}

async function payAll(oid, { method = WX, clearTable = true } = {}) {
  const info = ok(await get(cashier, '/bar/pay/info', { orderId: oid }), '查账单')
  const due = info.normalDue != null ? info.normalDue : (info.payable - info.paid)
  assert.ok(due > 0, `应收须 > 0，实得 ${due}`)
  const payId = ok(await post(cashier, '/bar/pay/pay', {
    orderId: oid, method, amount: due, clearTable, requestId: rid('py'),
  }), '出码/收款')
  if (method === WX) {
    ok(await post(cashier, '/bar/pay/fake-confirm', { id: payId }), '微信模拟到账')
  }
  return { payId, payable: info.payable, minDiff: info.minDiff || 0 }
}

// 4 方营销口径一致性查询（BarStatsService pulse / BarPerfService board / BarTeamRankService team-rank / BarShiftService shift report）
async function queryMarketing4Way(staff) {
  const staffId = typeof staff === 'object' ? staff.id : staff
  const staffName = typeof staff === 'object' ? staff.nickname : null
  const pulse = ok(await get(A, '/bar/work/pulse', { range: 'today' }), '查看板pulse')
  const board = ok(await get(A, '/bar/perf/board', { range: 'today' }), '查提成board')
  const rank = ok(await get(A, '/bar/work/team-rank', { range: 'today' }), '查team-rank')
  const shiftCur = ok(await get(A, '/bar/shift/current'), '查当班交班单')

  const pulseRow = (pulse.staff || []).find((x) => staffName && x.name === staffName) || { amount: 0, orders: 0, orderCount: 0 }
  const pulseOrders = pulseRow.orders != null ? pulseRow.orders : (pulseRow.orderCount || 0)
  const boardRow = (board.list || []).find((x) => x.userId === staffId) || {
    amount: 0, orderCount: 0, commission: 0, rateCommission: 0, fixedCommission: 0, promoCommission: 0,
  }
  const rankRow = (rank.staff || []).find((x) => x.userId === staffId) || {
    amount: 0, effectiveAmount: 0, orderCount: 0, commissionableAmount: 0, deductAmount: 0, effectiveCommission: 0, bills: [],
  }
  const shiftRow = ((shiftCur && shiftCur.report && shiftCur.report.staff) || []).find((x) => x.userId === staffId) || {
    amount: 0, orderCount: 0,
  }

  // 核心 4 方 0 分恒等断言（pulse 仅列 amount > 0 的员工）
  assert.equal(pulseRow.amount, boardRow.amount, `pulse(${pulseRow.amount}) 与 perf/board(${boardRow.amount}) 必须 0 分恒等`)
  assert.equal(boardRow.amount, rankRow.amount, `perf/board(${boardRow.amount}) 与 team-rank(${rankRow.amount}) 必须 0 分恒等`)
  assert.equal(boardRow.amount, shiftRow.amount, `perf/board(${boardRow.amount}) 与 shift/report(${shiftRow.amount}) 必须 0 分恒等`)
  if (boardRow.amount > 0) {
    assert.equal(pulseOrders, boardRow.orderCount, `pulse(${pulseOrders}) 与 board(${boardRow.orderCount}) 单数必须一致`)
  }
  assert.equal(boardRow.orderCount, rankRow.orderCount, `board 与 team-rank 单数必须一致`)
  assert.equal(boardRow.orderCount, shiftRow.orderCount, `board 与 shift/report 单数必须一致`)

  return { pulseRow, boardRow, rankRow, shiftRow }
}

async function queryWaiter(staffId) {
  const sum = ok(await get(A, '/bar/perf/waiter-summary'), '查服务员汇总')
  return (sum.list || []).find((x) => x.staffId === staffId) || {
    amount: 0, commissionableAmount: 0, nonCommissionableAmount: 0,
    tierCommission: 0, fixedCommission: 0, totalCommission: 0, matchedTierRateBp: 0,
  }
}

before(async () => {
  ctx = await createShops(['A', 'B'], 'v150S5门槛')
  ;({ A, B } = ctx.shops)
  A.userId = (await barLogin(A.username, A.password)).userId
  B.userId = (await barLogin(B.username, B.password)).userId

  await setModules(ctx.root, A, ['perf', 'member', 'wine', 'promo'], true)
  await setModules(ctx.root, B, ['perf', 'member'], true)

  ok(await put(ctx.root, '/system/tenant/update', {
    id: A.tenantId, name: A.name, contactName: '自动测试', status: 0,
    packageId: A.packageId, expireTime: Date.now() + 7 * 24 * 3600 * 1000, accountCount: 80,
  }), '扩大A店账号上限')

  // 关闭付款后自动清台，便于 takeOver / 留桌测试
  ok(await post(A, '/bar/shop/setting-save', { floatAmount: 0, autoClearAfterPay: false }), '关自动清台')

  areaA = ok(await post(A, '/bar/area/create', { name: '包厢与卡座' }), 'A建区域')
  areaB = ok(await post(B, '/bar/area/create', { name: 'B大厅' }), 'B建区域')

  catA = ok(await post(A, '/bar/category/create', { name: '洋酒与特调' }), 'A建分类')
  catB = ok(await post(B, '/bar/category/create', { name: 'B酒水' }), 'B建分类')

  p100 = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '百元特调', price: 10000 }), '建p100')
  pFixed = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '固定提威士忌', price: 20000 }), '建pFixed(200元)')
  pPromo = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '促销黑桃A', price: 20000 }), '建pPromo(200元)')
  pNoComm = ok(await post(A, '/bar/product/create', {
    categoryId: catA, name: '不计提香烟', price: 10000, commissionable: false, countOrderPerf: false,
  }), '建pNoComm(100元)')
  pB = ok(await post(B, '/bar/product/create', { categoryId: catB, name: 'B店啤酒', price: 10000 }), '建pB')
  setGroupon = ok(await post(A, '/bar/groupon/create', {
    platform: 1, type: 1, name: '门槛测试套餐600', price: 60000,
    contents: [{ qty: 2, productIds: [p100] }],
  }), '建团购套餐setGroupon')

  cashier = await addStaff(A, '吧台收银', {
    canShift: true, canRefund: true, canVoid: true, canGift: true, canCash: true, canAdmin: true, canSeeSales: true, canSeeBooks: true,
  })
  await enableCreditSign(A, cashier, 1000000)
  promoter1 = await addStaff(A, '促销小姐姐', {})

  mkt1 = await addStaff(A, '营销M1未满额', {})
  mkt2 = await addStaff(A, '营销M2超额', {})
  mkt3 = await addStaff(A, '营销M3低消', {})
  mkt4 = await addStaff(A, '营销M4仅营销', {})
  mkt5 = await addStaff(A, '营销M5仅点单', {})
  mkt6 = await addStaff(A, '营销M6搭台主', {})
  mkt7 = await addStaff(A, '营销M7搭台子', {})
  mkt8 = await addStaff(A, '营销M8续点', {})
  mkt9 = await addStaff(A, '营销M9换桌', {})
  mkt10 = await addStaff(A, '营销M10并台', {})
  mkt11 = await addStaff(A, '营销M11叠加退', {})
  mkt12 = await addStaff(A, '营销M12反结', {})
  mkt13 = await addStaff(A, '营销M13双关', {})
  mkt14 = await addStaff(A, '营销M14低消超额', {})
  mkt15 = await addStaff(A, '营销M15套餐未满', {})
  mkt16 = await addStaff(A, '营销M16套餐超额', {})
  mkt17 = await addStaff(A, '营销M17清台晋升', {})
  mkt18 = await addStaff(A, '营销M18已结晋升', {})
  mkt19 = await addStaff(A, '营销M19未回签单', {})
  mkt20 = await addStaff(A, '营销M20换桌撤回', {})
  mkt21 = await addStaff(A, '营销M21转单防逃', {})
  mkt22 = await addStaff(A, '营销M22并台晋升', {})
  mkt23 = await addStaff(A, '营销M23按杯退', {})
  mkt24 = await addStaff(A, '营销M24退卡门槛', {})

  w1 = await addStaff(A, '点单W1未满额', {})
  w2 = await addStaff(A, '点单W2超额', {})
  w3 = await addStaff(A, '点单W3低消', {})
  w4 = await addStaff(A, '点单W4仅营销', {})
  w5 = await addStaff(A, '点单W5仅点单', {})
  w6 = await addStaff(A, '点单W6搭台主', {})
  w7 = await addStaff(A, '点单W7搭台子', {})
  w8 = await addStaff(A, '点单W8续点', {})
  w9 = await addStaff(A, '点单W9多员A', {})
  w10 = await addStaff(A, '点单W10多员B', {})
  w11 = await addStaff(A, '点单W11多员C', {})
  w12 = await addStaff(A, '点单W12叠加退', {})
  w13 = await addStaff(A, '点单W13改桌不倒算', {})
  w14 = await addStaff(A, '点单W14留守晋升', {})
  w15 = await addStaff(A, '点单W15双关', {})
  w16 = await addStaff(A, '点单W16低消超额', {})
  w17 = await addStaff(A, '点单W17套餐未满', {})
  w18 = await addStaff(A, '点单W18套餐超额', {})
  w19 = await addStaff(A, '点单W19清台晋升', {})
  w20 = await addStaff(A, '点单W20已结晋升', {})
  w21 = await addStaff(A, '点单W21未回签单', {})
  w22 = await addStaff(A, '点单W22按杯退', {})
  w23 = await addStaff(A, '点单W23退卡门槛', {})

  // 配置促销品：pPromo 指定 promoter1，固定 5000 分/支 + 比例 10% (1000bp)
  ok(await post(A, '/bar/product/batch-promo', {
    productIds: [pPromo],
    isPromoItem: true,
    promoStaffIds: [promoter1.id],
    promoCommMode: 3,
    promoCommAmount: 5000,
    promoCommRateBp: 1000,
  }), '配置促销品')

  // 初始化 A 店提成规则：全店 10%(1000bp)，pFixed 固定 3000 分/支，服务员阶梯 0~50000->5%(500bp), 50000+->10%(1000bp)
  ok(await post(A, '/bar/perf/rule-save', {
    rateBp: 1000,
    topupRateBp: 500,
    waiterTiers: [
      { minAmount: 0, maxAmount: 50000, rateBp: 500 },
      { minAmount: 50000, maxAmount: null, rateBp: 1000 },
    ],
    products: [{ productId: pFixed, mode: 1, amount: 3000 }],
    groupons: [{ grouponId: setGroupon, amount: 5000 }],
    fromMonthStart: false,
  }), '初始化A店提成规则')

  ok(await post(B, '/bar/perf/rule-save', {
    rateBp: 1000, topupRateBp: 500, products: [], groupons: [], fromMonthStart: false,
  }), '初始化B店提成规则')

  // 等 2.2 秒让提成规则 effectiveFrom 生效
  await sleep(2200)
})

after(async () => {
  if (ctx) await ctx.cleanup()
})

test('1) 桌台门槛配置读写/边界校验[0, 100_000_000]/改桌台不倒算老单与已开单/双店隔离', async () => {
  // 越界拦截
  fail(await post(A, '/bar/table/create', { areaId: areaA, no: 'BAD1', seats: 4, perfThresholdFen: -1 }), '负数门槛应拦截')
  fail(await post(A, '/bar/table/create', { areaId: areaA, no: 'BAD2', seats: 4, perfThresholdFen: 100_000_001 }), '超 100_000_000 门槛应拦截')

  // 默认值：未传 perfThresholdMkt / perfThresholdWaiter 默认均为 true，perfThresholdFen 为 0
  const tDef = await createTable(A, areaA, 'DEF1')
  const defDetail = ok(await get(A, '/bar/table/get', { id: tDef.id }), '查默认桌台')
  assert.equal(defDetail.perfThresholdFen, 0, '默认门槛应为 0')
  assert.equal(defDetail.perfThresholdMkt, true, '默认营销开关应为 true')
  assert.equal(defDetail.perfThresholdWaiter, true, '默认点单开关应为 true')

  // 上限 100_000_000 合法
  const tMax = await createTable(A, areaA, 'MAX1', {
    perfThresholdFen: 100_000_000, perfThresholdMkt: true, perfThresholdWaiter: false,
  })
  const maxDetail = ok(await get(A, '/bar/table/get', { id: tMax.id }), '查上限桌台')
  assert.equal(maxDetail.perfThresholdFen, 100_000_000)
  assert.equal(maxDetail.perfThresholdMkt, true)
  assert.equal(maxDetail.perfThresholdWaiter, false)

  // 批量建桌传门槛与单维度开关（Helium P1-5）
  fail(await post(A, '/bar/table/batch-create', {
    areaId: areaA, prefix: 'BTBAD', start: 1, count: 2, seats: 4, perfThresholdFen: 100_000_001,
  }), '批量建桌越界门槛应拦截')
  const batchIds = ok(await post(A, '/bar/table/batch-create', {
    areaId: areaA, prefix: 'BT', start: 1, count: 2, seats: 6,
    perfThresholdFen: 88000, perfThresholdMkt: false, perfThresholdWaiter: true,
  }), '批量建桌携带门槛')
  assert.equal(batchIds.length, 2)
  for (const tid of batchIds) {
    const td = ok(await get(A, '/bar/table/get', { id: tid }), '查批量建桌详情')
    assert.equal(td.perfThresholdFen, 88000)
    assert.equal(td.perfThresholdMkt, false)
    assert.equal(td.perfThresholdWaiter, true)
  }

  // 修改桌台不传门槛字段不应重置已有门槛；显式传 0 清空门槛生效
  ok(await put(A, '/bar/table/update', {
    id: tMax.id, areaId: areaA, no: 'MAX1', seats: 6, status: 0, minSpend: 0,
  }), '不传门槛更新桌台')
  const maxAfter = ok(await get(A, '/bar/table/get', { id: tMax.id }), '复查上限桌台')
  assert.equal(maxAfter.perfThresholdFen, 100_000_000, '不传门槛更新不应重置 perfThresholdFen')
  assert.equal(maxAfter.perfThresholdWaiter, false, '不传门槛更新不应重置 perfThresholdWaiter')
  ok(await put(A, '/bar/table/update', {
    id: tMax.id, areaId: areaA, no: 'MAX1', seats: 6, status: 0, minSpend: 0,
    perfThresholdFen: 0, perfThresholdMkt: true, perfThresholdWaiter: true,
  }), '显式清空门槛归 0')
  const maxZero = ok(await get(A, '/bar/table/get', { id: tMax.id }), '复查清空后桌台')
  assert.equal(maxZero.perfThresholdFen, 0, '显式传 0 应清空门槛')

  // 双开关均关 (mkt=false, waiter=false) 即使填了金额，营销与点单均全额计提
  const tBothOff = await createTable(A, areaA, 'BOFF1', {
    perfThresholdFen: 100000, perfThresholdMkt: false, perfThresholdWaiter: false,
  })
  const oidOff = await openAndPlace(w15, tBothOff.id, [{ productId: p100, quantity: 4 }], { staffId: mkt13.id })
  await payAll(oidOff, { clearTable: true })
  assert.equal((await queryMarketing4Way(mkt13)).boardRow.amount, 40000, '双开关均关时营销全额 40000 计提')
  assert.equal((await queryWaiter(w15.id)).commissionableAmount, 40000, '双开关均关时点单全额 40000 计提')

  // 改桌台门槛绝不倒算已结历史单或已开台订单
  const tHist = await createTable(A, areaA, 'HIST1', { perfThresholdFen: 0 })
  const oidSettled = await openAndPlace(w13, tHist.id, [{ productId: p100, quantity: 6 }], { staffId: w13.id })
  await payAll(oidSettled, { clearTable: true })
  // 再开一桌已开台订单（门槛冻结为 0）
  const oidOpen = await openAndPlace(w13, tHist.id, [{ productId: p100, quantity: 4 }], { staffId: w13.id })
  // 现在把桌台门槛改为 ¥2000（200000 分）
  ok(await put(A, '/bar/table/update', {
    id: tHist.id, areaId: areaA, no: 'HIST1', seats: 4, status: 0, minSpend: 0,
    perfThresholdFen: 200000, perfThresholdMkt: true, perfThresholdWaiter: true,
  }), '调高桌台门槛至2000元')
  // 已开台订单结清（按开台冻结 0 算，不被新门槛 200000 吞掉）
  await payAll(oidOpen, { clearTable: true })
  const rHist = await queryMarketing4Way(w13)
  assert.equal(rHist.boardRow.amount, 100000, '老单(600)与改前已开单(400)均不受新门槛倒算影响，合计 100000')
  const wHist = await queryWaiter(w13.id)
  assert.equal(wHist.commissionableAmount, 100000, '点单业绩同样不受改桌台新门槛倒算')

  // 双店隔离：A 店高门槛绝不影响 B 店桌台与业绩
  const tB = await createTable(B, areaB, 'B01', { perfThresholdFen: 0 })
  const bStaff = await addStaff(B, 'B服务员', { canCash: true })
  const oidB = ok(await post(bStaff, '/bar/order/open', { tableId: tB.id, guests: 2, staffId: bStaff.id, requestId: rid('bop') }), 'B开台')
  ok(await post(bStaff, '/bar/order/place', { orderId: oidB, items: [{ productId: pB, quantity: 3 }], requestId: rid('bpl') }), 'B点单')
  const bPayId = ok(await post(bStaff, '/bar/pay/pay', { orderId: oidB, method: WX, amount: 30000, clearTable: true, requestId: rid('bpy') }), 'B出码')
  ok(await post(bStaff, '/bar/pay/fake-confirm', { id: bPayId }), 'B模拟到账')
  const bBoard = ok(await get(B, '/bar/perf/board', { range: 'today' }), 'B查提成')
  assert.equal((bBoard.list || []).find((x) => x.userId === bStaff.id)?.amount, 30000, 'B店独立计提 30000 不受A店影响')
})

test('2) 未满额归零 + Split.counts=0 + 固定提成归0 + 不出假会员卡单 + 双轨促销员提成不受误伤及退款精准扣回', async () => {
  const t1 = await createTable(A, areaA, 'V01', {
    perfThresholdFen: 100000, perfThresholdMkt: true, perfThresholdWaiter: true,
  })
  // 点 2 支 pFixed (¥400) + 2 支 pPromo (¥400，指定 promoter1) = ¥800 <= ¥1000 门槛
  const oid = await openAndPlace(w1, t1.id, [
    { productId: pFixed, quantity: 2 },
    { productId: pPromo, quantity: 2, promoterId: promoter1.id },
  ], { staffId: mkt1.id })
  const { payId } = await payAll(oid, { method: WX, clearTable: true })

  // 营销 4 方均归 0，且单数 orderCount=0，且 team-rank 无假 member_spend 账单
  const m1 = await queryMarketing4Way(mkt1)
  assert.equal(m1.boardRow.amount, 0, '未满额营销有效业绩应为 0')
  assert.equal(m1.boardRow.orderCount, 0, 'G_net <= T 时 Split.counts 必须记 0 单')
  assert.equal(m1.boardRow.commission, 0, '未满额比例提成与固定提成均归 0')
  assert.equal(m1.boardRow.fixedCommission, 0, '未满额固定提成必须归 0')
  assert.equal(m1.rankRow.effectiveAmount, 0)
  assert.equal(m1.rankRow.commissionableAmount, 80000, 'P计仍记录原售卖计提额 80000')
  assert.equal(m1.rankRow.deductAmount, 80000, '扣减额 = P计 - 有效业绩 = 80000')
  assert.equal((m1.rankRow.bills || []).some((b) => b.kind === 'member_spend'), false, '纯微信未满额单严禁伪造 member_spend 账单')

  // 服务员点单业绩：amount=80000, commissionableAmount=0, nonCommissionableAmount=80000, 提成全 0
  const ww1 = await queryWaiter(w1.id)
  assert.equal(ww1.amount, 80000)
  assert.equal(ww1.commissionableAmount, 0, '未满额点单计提业绩应为 0')
  assert.equal(ww1.nonCommissionableAmount, 80000)
  assert.equal(ww1.tierCommission, 0)
  assert.equal(ww1.fixedCommission, 0)
  assert.equal(ww1.totalCommission, 0)

  // 双轨促销员提成：2 支 pPromo(40000分)，固定 5000*2=10000 + 比例 10%*40000=4000 => 共 14000 分，不受门槛误伤！
  const boardP = ok(await get(A, '/bar/perf/board', { range: 'today' }), '查促销员提成')
  const pLine = (boardP.list || []).find((x) => x.userId === promoter1.id)
  assert.ok(pLine, '促销员行应存在')
  assert.equal(pLine.promoCommission, 14000, '双轨促销员提成不得被桌台门槛误伤（应为 14000）')
  assert.equal(pLine.commission, 14000)

  // 促销报表 /bar/report/promo 同样不受门槛误伤
  const promoRep = ok(await get(A, '/bar/report/promo', { staffId: promoter1.id }), '查促销报表')
  assert.equal(promoRep.totalCommission, 14000, '促销报表提成必须与提成表一致为 14000')

  // 对该未满额单按比例退款 ¥400（占整单 50%）：营销保持 0，促销员提成精准扣回 50%（剩 7000）
  ok(await post(cashier, '/bar/pay/refund', {
    orderId: oid, paymentId: payId, amount: 40000, prorate: true, reason: '未满额单退半', requestId: rid('rf'),
  }), '退一半')
  const m1After = await queryMarketing4Way(mkt1)
  assert.equal(m1After.boardRow.amount, 0)
  const boardPAfter = ok(await get(A, '/bar/perf/board', { range: 'today' }), '退半后查促销员提成')
  const pLineAfter = (boardPAfter.list || []).find((x) => x.userId === promoter1.id)
  assert.equal(pLineAfter.commission, 7000, '未满额单退半后促销员提成应精准扣回至 7000')
  const promoRepAfter = ok(await get(A, '/bar/report/promo', { staffId: promoter1.id }), '退半后查促销报表')
  assert.equal(promoRepAfter.totalCommission, 7000, '退半后促销报表提成应同步扣回至 7000')
})

test('3) 超额精确计提 + 固定提成比例打折 + 低消补差 minDiff 排除 + 营销/点单单维度开关', async () => {
  // 3a. 超额精确计提：门槛 100000，点 10 支 p100(100000) + 1 支 pFixed(20000) => G_net=120000, 超额=20000
  const t2 = await createTable(A, areaA, 'V02', {
    perfThresholdFen: 100000, perfThresholdMkt: true, perfThresholdWaiter: true,
  })
  const oid2 = await openAndPlace(w2, t2.id, [
    { productId: p100, quantity: 10 },
    { productId: pFixed, quantity: 1 },
  ], { staffId: mkt2.id })
  await payAll(oid2, { clearTable: true })

  // 20000 按权重 {p100: 100000, pFixed: 20000} 分摊：p100=16667, pFixed=3333
  // 营销提成：p100 按 10% = roundDiv(16667*1000, 10000) = 1667；pFixed 固定 3000 按 3333/20000 打折 = roundDiv(3000*3333, 20000) = 500
  const m2 = await queryMarketing4Way(mkt2)
  assert.equal(m2.boardRow.amount, 20000, '超额有效业绩应为 20000')
  assert.equal(m2.boardRow.orderCount, 1, '达标超额单数应为 1')
  assert.equal(m2.boardRow.rateCommission, 1667)
  assert.equal(m2.boardRow.fixedCommission, 500, '固定单品提成按 最终有效业绩/分到金额 比例打折为 500')
  assert.equal(m2.boardRow.commission, 2167)

  const ww2 = await queryWaiter(w2.id)
  assert.equal(ww2.amount, 120000)
  assert.equal(ww2.commissionableAmount, 20000, '服务员超额计提业绩同样为 20000')
  assert.equal(ww2.nonCommissionableAmount, 100000)
  assert.equal(ww2.tierCommission, 1000, '20000 命中 5% 阶梯 = 1000')
  assert.equal(ww2.fixedCommission, 500, '服务员固定提成同步打折为 500')

  // 3b. 低消补差 minDiff 排除：桌台低消 100000、门槛 50000，仅点 40000 酒水 + 补 60000 低消（实付 100000）
  // G_net = 100000 - 60000 = 40000 <= 50000 => 营销与点单均归 0！
  const t3 = await createTable(A, areaA, 'V03', {
    minSpend: 100000, perfThresholdFen: 50000, perfThresholdMkt: true, perfThresholdWaiter: true,
  })
  const oid3 = await openAndPlace(w3, t3.id, [{ productId: p100, quantity: 4 }], { staffId: mkt3.id })
  const p3 = await payAll(oid3, { clearTable: true })
  assert.equal(p3.minDiff, 60000, '确认实收了 60000 低消补差')
  const m3 = await queryMarketing4Way(mkt3)
  assert.equal(m3.boardRow.amount, 0, '排除低消补差后商品净额 40000 <= 50000，营销归 0')
  assert.equal(m3.boardRow.orderCount, 0)
  const ww3 = await queryWaiter(w3.id)
  assert.equal(ww3.commissionableAmount, 0, '排除低消补差后商品净额 40000 <= 50000，点单归 0')

  // 3c. 单维度开关：仅营销受限 (mkt=true, waiter=false)
  const t4 = await createTable(A, areaA, 'V04', {
    perfThresholdFen: 50000, perfThresholdMkt: true, perfThresholdWaiter: false,
  })
  const oid4 = await openAndPlace(w4, t4.id, [{ productId: p100, quantity: 7 }], { staffId: mkt4.id })
  await payAll(oid4, { clearTable: true })
  const m4 = await queryMarketing4Way(mkt4)
  assert.equal(m4.boardRow.amount, 20000, '仅营销受限时营销算超额 20000')
  const ww4 = await queryWaiter(w4.id)
  assert.equal(ww4.commissionableAmount, 70000, '点单未勾选门槛时全额 70000 计提')

  // 3d. 单维度开关：仅点单受限 (mkt=false, waiter=true)
  const t5 = await createTable(A, areaA, 'V05', {
    perfThresholdFen: 50000, perfThresholdMkt: false, perfThresholdWaiter: true,
  })
  const oid5 = await openAndPlace(w5, t5.id, [{ productId: p100, quantity: 7 }], { staffId: mkt5.id })
  await payAll(oid5, { clearTable: true })
  const m5 = await queryMarketing4Way(mkt5)
  assert.equal(m5.boardRow.amount, 70000, '营销未勾选门槛时全额 70000 计提')
  const ww5 = await queryWaiter(w5.id)
  assert.equal(ww5.commissionableAmount, 20000, '仅点单受限时点单算超额 20000')

  // 3e. minDiff > 0 && G_net > T（冻结 K7 闭式校验）：低消 100000、门槛 50000，点 80000 + 补 20000 低消 -> pay=100000, G_net=80000 > 50000
  // E_target = roundDiv(100000 * (80000 - 50000), 80000) = 37500（营销与点单 0 分一致）
  const t3e = await createTable(A, areaA, 'V03E', {
    minSpend: 100000, perfThresholdFen: 50000, perfThresholdMkt: true, perfThresholdWaiter: true,
  })
  const oid3e = await openAndPlace(w16, t3e.id, [{ productId: p100, quantity: 8 }], { staffId: mkt14.id })
  const p3e = await payAll(oid3e, { clearTable: true })
  assert.equal(p3e.minDiff, 20000)
  assert.equal((await queryMarketing4Way(mkt14)).boardRow.amount, 37500, 'minDiff>0且G_net>T 按冻结K7闭式计算为 37500')
  assert.equal((await queryWaiter(w16.id)).commissionableAmount, 37500, '点单侧 minDiff>0且G_net>T 与营销 0 分一致为 37500')

  // 3f. 团购套餐 KIND_SET 固定提成：未满额归 0，超额按有效业绩/分到金额等比打折（营销与点单双侧验证）
  const tSetLow = await createTable(A, areaA, 'VSET1', {
    perfThresholdFen: 100000, perfThresholdMkt: true, perfThresholdWaiter: true,
  })
  const oidSetLow = await openAndPlace(w17, tSetLow.id, [{ grouponId: setGroupon, quantity: 1 }], { staffId: mkt15.id })
  const infoSetLow = ok(await get(cashier, '/bar/pay/info', { orderId: oidSetLow }), '查套餐未满额账单')
  ok(await post(cashier, '/bar/pay/groupon', {
    orderId: oidSetLow, type: 1, itemId: infoSetLow.sets[0].itemId, count: 1, clearTable: true, requestId: rid('gs1'),
  }), '核销未满额团购套餐')
  const m15 = await queryMarketing4Way(mkt15)
  assert.equal(m15.boardRow.amount, 0, '团购套餐未满额营销业绩归 0')
  assert.equal(m15.boardRow.commission, 0, '团购套餐未满额固定提成归 0')
  const ww17 = await queryWaiter(w17.id)
  assert.equal(ww17.commissionableAmount, 0)
  assert.equal(ww17.fixedCommission, 0, '团购套餐未满额服务员固定提成归 0')

  const tSetHigh = await createTable(A, areaA, 'VSET2', {
    perfThresholdFen: 50000, perfThresholdMkt: true, perfThresholdWaiter: true,
  })
  const oidSetHigh = await openAndPlace(w18, tSetHigh.id, [
    { grouponId: setGroupon, quantity: 1 },
    { productId: p100, quantity: 4 },
  ], { staffId: mkt16.id })
  const infoSetHigh = ok(await get(cashier, '/bar/pay/info', { orderId: oidSetHigh }), '查套餐超额账单')
  ok(await post(cashier, '/bar/pay/groupon', {
    orderId: oidSetHigh, type: 1, itemId: infoSetHigh.sets[0].itemId, count: 1, clearTable: false, requestId: rid('gs2'),
  }), '核销超额单团购套餐')
  await payAll(oidSetHigh, { clearTable: true })
  // G_net=100000, T=50000 -> 超额 50000 -> 套餐(60000)占 30000, p100(40000)占 20000
  // 套餐固定提 5000 * 30000/60000 = 2500；p100 比例 10% * 20000 = 2000 => 营销总提成 4500
  const m16 = await queryMarketing4Way(mkt16)
  assert.equal(m16.boardRow.amount, 50000, '套餐+单点超额业绩精准 50000')
  assert.equal(m16.boardRow.commission, 4500, '套餐固定提按有效业绩比例打折为 2500 + 单点比例 2000 = 4500')
  const ww18 = await queryWaiter(w18.id)
  assert.equal(ww18.commissionableAmount, 50000)
  assert.equal(ww18.fixedCommission, 2500, '服务员套餐固定提成同步打折为 2500')

  // 3g. /bar/perf/mine-lines 员工个人单品明细加总与提成表 0 分闭合
  const m2Lines = ok(await get(mkt2, '/bar/perf/mine-lines', { range: 'today' }), '查mkt2个人提成明细')
  const m2LineAmt = (m2Lines || []).reduce((s, r) => s + Number(r.amount || 0), 0)
  const m2LineComm = (m2Lines || []).reduce((s, r) => s + Number(r.commission || 0), 0)
  assert.equal(m2LineAmt, 20000, 'mine-lines 业绩加总必须与 board 0 分闭合')
  assert.equal(m2LineComm, 2167, 'mine-lines 提成加总必须与 board 0 分闭合')
})

test('4) 搭台不算（subNo > 0 置 0 不凑主单）+ 搭台续点保持 0 + 撤空主单留守子单防逃门槛', async () => {
  const tSub = await createTable(A, areaA, 'V06', {
    perfThresholdFen: 100000, perfThresholdMkt: true, perfThresholdWaiter: true,
  })
  // 主单点 ¥600，搭台子单点 ¥600
  const mainOid = await openAndPlace(w6, tSub.id, [{ productId: p100, quantity: 6 }], { staffId: mkt6.id })
  const subOid = ok(await post(w7, '/bar/order/sub-open', {
    id: mainOid, guests: 2, updateStaff: true, staffId: mkt7.id,
  }), '开搭台子单')
  ok(await post(w7, '/bar/order/place', { orderId: subOid, items: [{ productId: p100, quantity: 6 }], requestId: rid('spl') }), '搭台点单')

  // 主单先结清离桌，再结清搭台子单（此时子单为桌台最后一单，clearTable:false 留桌以便测子单 takeOver 续点）
  await payAll(mainOid, { clearTable: true })
  await payAll(subOid, { clearTable: false })

  // 主单 ¥600 <= ¥1000 -> 0（搭台子单不并入主单凑门槛）；搭台子单全额 ¥600 计提！
  const m6 = await queryMarketing4Way(mkt6)
  assert.equal(m6.boardRow.amount, 0, '搭台子单不并入主单凑门槛，主单 60000 <= 100000 归 0')
  const ww6 = await queryWaiter(w6.id)
  assert.equal(ww6.commissionableAmount, 0)

  const m7 = await queryMarketing4Way(mkt7)
  assert.equal(m7.boardRow.amount, 60000, '搭台子单自身不受主桌门槛约束，全额 60000 计提')
  const ww7 = await queryWaiter(w7.id)
  assert.equal(ww7.commissionableAmount, 60000)

  // 搭台子单留桌续点（takeOver on subNo > 0）依然保持门槛 0
  ok(await post(w7, '/bar/order/place', { orderId: subOid, items: [{ productId: p100, quantity: 2 }], requestId: rid('stk') }), '搭台子单续点')
  const openList = ok(await get(A, '/bar/order/open-list'), '查在座单找续点子单')
  const subWave2 = openList.find((o) => o.tableId === tSub.id && o.status === 0)
  assert.ok(subWave2, '应生成搭台续点单')
  await payAll(subWave2.id, { clearTable: true })
  const m7After = await queryMarketing4Way(mkt7)
  assert.equal(m7After.boardRow.amount, 80000, '搭台子单续点仍不受主桌门槛约束，累计 80000')

  // 防逃单：开高门槛包厢 → 搭台 → 撤空主单（留守子单接手包厢主位继承门槛 100000）
  const tEsc = await createTable(A, areaA, 'V06E', {
    perfThresholdFen: 100000, perfThresholdMkt: true, perfThresholdWaiter: true,
  })
  const escMain = ok(await post(w14, '/bar/order/open', { tableId: tEsc.id, guests: 2, staffId: w14.id }), '开空包厢主单')
  const escSub = ok(await post(w14, '/bar/order/sub-open', { id: escMain, guests: 2, updateStaff: true, staffId: w14.id }), '开拼台子单')
  ok(await post(cashier, '/bar/order/cancel', { id: escMain }), '撤掉空主单')
  ok(await post(w14, '/bar/order/place', { orderId: escSub, items: [{ productId: p100, quantity: 7 }], requestId: rid('epl') }), '留守子单点700')
  await payAll(escSub, { clearTable: true })
  const escM = await queryMarketing4Way(w14)
  assert.equal(escM.boardRow.amount, 0, '撤空主单后留守子单必须继承原主单 100000 门槛，防开包厢→拼台→撤主单逃门槛')

  // 4b. Helium P0-2 / Carbon P1-1：/bar/order/clear（cancelEmptyOpenOrderInTx）撤空主单 -> 留守子单继承 100000，
  // 且该晋升子单(subNo=1)结清留桌后再 takeOver 续点时，必须继承剩余门槛 100000-60000=40000（严禁因 prevSubNo>0 归 0！）
  const tClr = await createTable(A, areaA, 'V06C', {
    perfThresholdFen: 100000, perfThresholdMkt: true, perfThresholdWaiter: true,
  })
  const clrMain = ok(await post(w19, '/bar/order/open', { tableId: tClr.id, guests: 2, staffId: mkt17.id }), '开空包厢主单(清台撤空)')
  const clrSub = ok(await post(w19, '/bar/order/sub-open', { id: clrMain, guests: 2, updateStaff: true, staffId: mkt17.id }), '开拼台子单')
  ok(await post(cashier, '/bar/order/clear', { orderId: clrMain }), '用clear清掉空主单触发cancelEmptyOpenOrderInTx')
  ok(await post(w19, '/bar/order/place', { orderId: clrSub, items: [{ productId: p100, quantity: 6 }], requestId: rid('cpl1') }), '晋升子单首轮点600')
  await payAll(clrSub, { clearTable: false })
  assert.equal((await queryMarketing4Way(mkt17)).boardRow.amount, 0, 'clear空主单后留守子单须继承100000门槛，60000归0')
  assert.equal((await queryWaiter(w19.id)).commissionableAmount, 0)
  // 对该 subNo=1 的晋升子单续点 ¥600：剩余门槛 100000-60000=40000 -> 超额计提 20000（绝非 60000！）
  ok(await post(w19, '/bar/order/place', { orderId: clrSub, items: [{ productId: p100, quantity: 6 }], requestId: rid('cpl2') }), '晋升子单续点600')
  const openClr2 = ok(await get(A, '/bar/order/open-list'), '查晋升子单续点新单')
  const clrWave2 = openClr2.find((o) => o.tableId === tClr.id && o.status === 0)
  assert.ok(clrWave2 && clrWave2.id !== clrSub, '晋升子单应生成续点第2单')
  await payAll(clrWave2.id, { clearTable: true })
  assert.equal((await queryMarketing4Way(mkt17)).boardRow.amount, 20000, '晋升子单续点须扣减前单60000后执行剩余40000门槛，仅计20000')
  assert.equal((await queryWaiter(w19.id)).commissionableAmount, 20000)

  // 4c. Helium P0-2：STATUS_PAID 已结豁免子单晋升后，其原结清快照不受倒算，且后续 takeOver 不得把原已豁免计提消费抵扣主桌门槛！
  const tPaidProm = await createTable(A, areaA, 'V06P', {
    perfThresholdFen: 100000, perfThresholdMkt: true, perfThresholdWaiter: true,
  })
  const ppMain = ok(await post(w20, '/bar/order/open', { tableId: tPaidProm.id, guests: 2, staffId: mkt18.id }), '开空主单')
  const ppSub = ok(await post(w20, '/bar/order/sub-open', { id: ppMain, guests: 2, updateStaff: true, staffId: mkt18.id }), '开子单')
  ok(await post(w20, '/bar/order/place', { orderId: ppSub, items: [{ productId: p100, quantity: 6 }], requestId: rid('ppl1') }), '子单点600')
  await payAll(ppSub, { clearTable: false })
  // 注意：ppMain 仍在座时，ppSub 结清会被 BarPayService.close 自动离桌（leave=true），除非先把 ppMain 留着测？
  // 校验：若 ppSub 已自动离桌，则直接在 ppSub 仍 STATUS_OPEN 时测另一种 STATUS_PAID 留桌：先主单留空？不对，单桌只剩1单才留桌！
  // 所以验证已结子单 60000 已落账后，用「原单主位 0 门槛留桌 -> 续点换高门槛包厢 -> 撤回 backOnTable」在 Test 5c 验证 STATUS_PAID 零门槛快照！
  assert.equal((await queryMarketing4Way(mkt18)).boardRow.amount, 60000, '原豁免子单结清 60000 已正常落账')
  ok(await post(cashier, '/bar/order/cancel', { id: ppMain }), '清理空主单')
})

test('5) 续点 takeOver 扣减剩余门槛（含前单退款扣减、事后前单再退不倒算单2、第3轮归0）', async () => {
  const tTk = await createTable(A, areaA, 'V08', {
    perfThresholdFen: 100000, perfThresholdMkt: true, perfThresholdWaiter: true,
  })
  // 第 1 单：点 ¥700 结清留桌（业绩 0）
  const o1 = await openAndPlace(w8, tTk.id, [{ productId: p100, quantity: 7 }], { staffId: mkt8.id })
  const { payId: pay1 } = await payAll(o1, { clearTable: false })
  assert.equal((await queryMarketing4Way(mkt8)).boardRow.amount, 0)

  // 续点前对第 1 单退 ¥100 -> oldNet = 70000 - 10000 = 60000 -> 第 2 单剩余门槛应为 100000 - 60000 = 40000
  ok(await post(cashier, '/bar/pay/refund', {
    orderId: o1, paymentId: pay1, amount: 10000, prorate: true, reason: '续点前退100', requestId: rid('tk1'),
  }), '续点前退100')

  // 原桌续点生成第 2 单（点 ¥600），结清留桌 -> 超额 = 60000 - 40000 = 20000！
  ok(await post(w8, '/bar/order/place', { orderId: o1, items: [{ productId: p100, quantity: 6 }], requestId: rid('tk2') }), '第2轮续点')
  const open2 = ok(await get(A, '/bar/order/open-list'), '查在座单找第2单')
  const o2 = open2.find((o) => o.tableId === tTk.id && o.status === 0)
  assert.ok(o2 && o2.id !== o1, '应通过 takeOver 生成第 2 单')
  await payAll(o2.id, { clearTable: false })

  const m8Wave2 = await queryMarketing4Way(mkt8)
  assert.equal(m8Wave2.boardRow.amount, 20000, '第 2 单继承剩余门槛 40000，点 60000 超额计提 20000')
  const ww8Wave2 = await queryWaiter(w8.id)
  assert.equal(ww8Wave2.commissionableAmount, 20000, '服务员第 2 单同步计提 20000')

  // 事后对第 1 单再退 ¥100：绝不倒算已结第 2 单！
  ok(await post(cashier, '/bar/pay/refund', {
    orderId: o1, paymentId: pay1, amount: 10000, prorate: true, reason: '事后前单再退', requestId: rid('tk3'),
  }), '事后前单再退100')
  assert.equal((await queryMarketing4Way(mkt8)).boardRow.amount, 20000, '事后前单退款绝不倒算已结第 2 单')

  // 第 3 单再续点 ¥300：剩余门槛 max(0, 40000 - 60000) = 0 -> 全额 30000 计提（累计 50000）
  ok(await post(w8, '/bar/order/place', { orderId: o2.id, items: [{ productId: p100, quantity: 3 }], requestId: rid('tk4') }), '第3轮续点')
  const open3 = ok(await get(A, '/bar/order/open-list'), '查在座单找第3单')
  const o3 = open3.find((o) => o.tableId === tTk.id && o.status === 0)
  assert.ok(o3 && o3.id !== o2.id)
  await payAll(o3.id, { clearTable: true })
  assert.equal((await queryMarketing4Way(mkt8)).boardRow.amount, 50000, '第 3 单门槛已归零，全额 30000 计提，总计 50000')
  assert.equal((await queryWaiter(w8.id)).commissionableAmount, 50000)

  // 5b. Helium P1-4：签单未回款（creditPending=true）留桌续点不得提前抵扣门槛！
  const tCred = await createTable(A, areaA, 'V08C', {
    perfThresholdFen: 100000, perfThresholdMkt: true, perfThresholdWaiter: true,
  })
  const oCred1 = await openAndPlace(w21, tCred.id, [{ productId: p100, quantity: 7 }], { staffId: mkt19.id })
  ok(await post(cashier, '/bar/pay/credit-sign', {
    orderId: oCred1, creditStaffUserId: cashier.id, clearTable: false, requestId: rid('cs5b'),
  }), '签单700留桌不回款')
  // 未回款直接续点 ¥600 并微信实付清台：因前单未实收(creditPending=true)，oldNet=0，第2单仍须完整承接 100000 门槛 -> 60000<=100000 归 0！
  ok(await post(w21, '/bar/order/place', { orderId: oCred1, items: [{ productId: p100, quantity: 6 }], requestId: rid('cs5b2') }), '未回款签单留桌续点600')
  const openCred2 = ok(await get(A, '/bar/order/open-list'), '查签单续点新单')
  const oCred2 = openCred2.find((o) => o.tableId === tCred.id && o.status === 0)
  assert.ok(oCred2 && oCred2.id !== oCred1)
  await payAll(oCred2.id, { clearTable: true })
  assert.equal((await queryMarketing4Way(mkt19)).boardRow.amount, 0, '签单未回款绝不得提前抵扣续点门槛，第2单 60000 归 0')
  assert.equal((await queryWaiter(w21.id)).commissionableAmount, 0)

  // 5c. Helium P1-3：低门槛留桌单续点 -> 换去高门槛包厢 -> 撤掉续点单 backOnTable 退回高门槛包厢 ->
  // 旧单已结快照不变，再续点须执行新包厢完整门槛（且不让原 0 门槛旧单消费白抵包厢门槛）！
  const tLowBack = await createTable(A, areaA, 'V08LB', { perfThresholdFen: 0 })
  const tVipBack = await createTable(A, areaA, 'V08VB', { perfThresholdFen: 100000, perfThresholdMkt: true, perfThresholdWaiter: true })
  const oB1 = await openAndPlace(cashier, tLowBack.id, [{ productId: p100, quantity: 2 }], { staffId: mkt20.id })
  await payAll(oB1, { clearTable: false })
  assert.equal((await queryMarketing4Way(mkt20)).boardRow.amount, 20000, '低门槛首单 20000 正常计提')
  // 续点生成 oB2 -> 换桌去 VIP(100000) -> 退掉唯一 1 杯酒并撤掉 oB2，触发 backOnTable 把 oB1 恢复到 VIP 并同步承接 100000 门槛
  ok(await post(cashier, '/bar/order/place', { orderId: oB1, items: [{ productId: p100, quantity: 1 }], requestId: rid('bk1') }), '续点1杯生成oB2')
  const openB2 = ok(await get(A, '/bar/order/open-list'), '查oB2')
  const oB2 = openB2.find((o) => o.tableId === tLowBack.id && o.status === 0)
  assert.ok(oB2 && oB2.id !== oB1)
  ok(await post(cashier, '/bar/order/move', { orderId: oB2.id, tableId: tVipBack.id }), 'oB2换去高门槛VIP')
  const detB2 = ok(await get(cashier, '/bar/order/get', { id: oB2.id }), '查oB2明细')
  const itemB2 = detB2.batches.flatMap((b) => b.items)[0]
  ok(await post(cashier, '/bar/order/void-item', { itemId: itemB2.id, quantity: 1, reason: '换桌后不要了', requestId: rid('bkv') }), '退掉oB2酒水')
  ok(await post(A, '/bar/shop-setting/params', { postpayAllowCancel: true }), '临时开启允许全退后结单撤台')
  ok(await post(cashier, '/bar/order/cancel', { id: oB2.id }), '撤掉oB2触发backOnTable回VIP')
  ok(await post(A, '/bar/shop-setting/params', { postpayAllowCancel: false }), '恢复默认关闭')
  assert.equal((await queryMarketing4Way(mkt20)).boardRow.amount, 20000, 'backOnTable不得倒算旧单oB1已结快照 20000')
  // 现在对回到 VIP 的 oB1 再次续点 ¥800 并结清：oB1.perfThresholdFen=100000 且 oB1 旧快照 threshold=0(不抵扣) -> oB3 承接完整 100000 -> 80000<=100000 归 0！
  ok(await post(cashier, '/bar/order/place', { orderId: oB1, items: [{ productId: p100, quantity: 8 }], requestId: rid('bk2') }), '在VIP上对oB1再次续点800')
  const openB3 = ok(await get(A, '/bar/order/open-list'), '查oB3')
  const oB3 = openB3.find((o) => o.tableId === tVipBack.id && o.status === 0)
  assert.ok(oB3 && oB3.id !== oB1)
  await payAll(oB3.id, { clearTable: true })
  assert.equal((await queryMarketing4Way(mkt20)).boardRow.amount, 20000, 'backOnTable承接VIP门槛100000且不让原0门槛旧单抵扣，oB3的80000归0')
})

test('6) 换桌 moveOrder & 并台 mergeOrder 取 Math.max 防逃门槛 + 换桌留守子单晋升继承', async () => {
  const tVipA = await createTable(A, areaA, 'VIP9A', { perfThresholdFen: 100000, perfThresholdMkt: true, perfThresholdWaiter: true })
  const tLowA = await createTable(A, areaA, 'LOW9A', { perfThresholdFen: 0 })
  const tVipB = await createTable(A, areaA, 'VIP9B', { perfThresholdFen: 100000, perfThresholdMkt: true, perfThresholdWaiter: true })

  // 6a. 高门槛包厢主单转无门槛散台 -> 保留 100000；原桌留守子单晋升主位继承 100000
  const oHigh = await openAndPlace(cashier, tVipA.id, [{ productId: p100, quantity: 8 }], { staffId: mkt9.id })
  const oStaySub = ok(await post(cashier, '/bar/order/sub-open', {
    id: oHigh, guests: 2, updateStaff: true, staffId: mkt9.id,
  }), '高门槛包厢开留守子单')
  ok(await post(cashier, '/bar/order/place', { orderId: oStaySub, items: [{ productId: p100, quantity: 7 }], requestId: rid('stay') }), '留守子单点700')
  // 主单转去无门槛散台 LOW9A
  ok(await post(cashier, '/bar/order/move', { orderId: oHigh, tableId: tLowA.id }), '高门槛单转无门槛桌')
  // 两单均结清：oHigh(800 <= 1000) 归 0，oStaySub(晋升留守继承1000, 700 <= 1000) 亦归 0！
  await payAll(oHigh, { clearTable: true })
  await payAll(oStaySub, { clearTable: true })
  assert.equal((await queryMarketing4Way(mkt9)).boardRow.amount, 0, '高门槛换低桌及留守晋升子单均须保留 100000 门槛')

  // 6b. 反向：无门槛散台转去高门槛包厢 VIP9B -> 自动取 max 升至 100000
  const oLowToHigh = await openAndPlace(cashier, tLowA.id, [{ productId: p100, quantity: 11 }], { staffId: mkt9.id })
  ok(await post(cashier, '/bar/order/move', { orderId: oLowToHigh, tableId: tVipB.id }), '低门槛单转高门槛包厢')
  await payAll(oLowToHigh, { clearTable: true })
  assert.equal((await queryMarketing4Way(mkt9)).boardRow.amount, 10000, '低桌转高门槛包厢取 max=100000，1100 超额计 10000')

  // 6c. 并台防逃：高门槛包厢(100000)主单并入无门槛散台(0) -> 目标单取 max=100000
  const oFromHigh = await openAndPlace(cashier, tVipA.id, [{ productId: p100, quantity: 6 }], { staffId: mkt10.id })
  const oToLow = await openAndPlace(cashier, tLowA.id, [{ productId: p100, quantity: 6 }], { staffId: mkt10.id })
  ok(await post(cashier, '/bar/order/merge', { fromId: oFromHigh, toId: oToLow }), '高门槛单并入无门槛单')
  await payAll(oToLow, { clearTable: true })
  assert.equal((await queryMarketing4Way(mkt10)).boardRow.amount, 20000, '高门槛并入散台取 max=100000，合计 120000 超额计 20000')

  // 6d. Helium P0-1 / Carbon P0-1：单笔转单 transferBatch 至空散台防逃门槛
  const tVipT = await createTable(A, areaA, 'VIP9T', { perfThresholdFen: 100000, perfThresholdMkt: true, perfThresholdWaiter: true })
  const tLowT = await createTable(A, areaA, 'LOW9T', { perfThresholdFen: 0 })
  const oTrSrc = ok(await post(cashier, '/bar/order/open', { tableId: tVipT.id, guests: 2, staffId: mkt21.id }), '开高门槛转单源桌')
  const batchTr1 = ok(await post(cashier, '/bar/order/place', {
    orderId: oTrSrc, items: [{ productId: p100, quantity: 8 }], requestId: rid('tr1'),
  }), '源桌点800')
  const landedEmpty = ok(await post(cashier, '/bar/order/transfer-batch', {
    batchId: batchTr1, targetTableId: tLowT.id,
  }), '高门槛批次转去空散台')
  await payAll(landedEmpty, { clearTable: true })
  assert.equal((await queryMarketing4Way(mkt21)).boardRow.amount, 0, 'transferBatch去空散台须取max继承100000门槛，80000归0')

  // 6e. Helium P0-1 / Carbon P0-1：单笔转单 transferBatch 至已有搭台子单(subNo=1, 门槛0) 防逃门槛
  const batchTr2 = ok(await post(cashier, '/bar/order/place', {
    orderId: oTrSrc, items: [{ productId: p100, quantity: 5 }], requestId: rid('tr2'),
  }), '源桌再点500')
  const subTrDst = ok(await post(cashier, '/bar/order/sub-open', {
    id: oTrSrc, guests: 2, updateStaff: true, staffId: mkt21.id,
  }), '开同桌搭台子单(初始门槛0)')
  ok(await post(cashier, '/bar/order/place', {
    orderId: subTrDst, items: [{ productId: p100, quantity: 3 }], requestId: rid('tr3'),
  }), '搭台子单点300')
  ok(await post(cashier, '/bar/order/transfer-batch', {
    batchId: batchTr2, targetOrderId: subTrDst,
  }), '高门槛主单批次转入搭台子单')
  await payAll(subTrDst, { clearTable: true })
  ok(await post(cashier, '/bar/order/cancel', { id: oTrSrc }), '撤掉已空主单')
  assert.equal((await queryMarketing4Way(mkt21)).boardRow.amount, 0, 'transferBatch转入搭台子单须取max继承100000门槛，合计80000归0')

  // 6f. 跨桌并台 mergeOrder 主单并走后，原桌留守子单晋升同步继承原主单门槛
  const oMgMain = await openAndPlace(cashier, tVipT.id, [{ productId: p100, quantity: 6 }], { staffId: mkt22.id })
  const oMgSub = ok(await post(cashier, '/bar/order/sub-open', {
    id: oMgMain, guests: 2, updateStaff: true, staffId: mkt22.id,
  }), '并台源高门槛桌开留守子单')
  ok(await post(cashier, '/bar/order/place', { orderId: oMgSub, items: [{ productId: p100, quantity: 7 }], requestId: rid('mgs') }), '留守子单点700')
  const oMgDst = await openAndPlace(cashier, tLowT.id, [{ productId: p100, quantity: 2 }], { staffId: mkt22.id })
  ok(await post(cashier, '/bar/order/merge', { fromId: oMgMain, toId: oMgDst }), '高门槛主单跨桌并入散台')
  await payAll(oMgDst, { clearTable: true })
  await payAll(oMgSub, { clearTable: true })
  assert.equal((await queryMarketing4Way(mkt22)).boardRow.amount, 0, '并台后目标单(800<=1000)与原桌留守晋升子单(700<=1000)均须承接100000门槛归0')
})

test('7) 多点单员等比摊扣 0 分尾差 + Set B 在桌未结实时套用 + Set A/B 下钻详情 0 分闭合', async () => {
  const tMulti = await createTable(A, areaA, 'V11', {
    perfThresholdFen: 100000, perfThresholdMkt: true, perfThresholdWaiter: true,
  })
  // 不指定营销（各点单员各自归属营销+点单）：W9 点 ¥800，W10 点 ¥400，W11 点 ¥300 => G_net=150000, 超额=50000
  const oid = ok(await post(w9, '/bar/order/open', { tableId: tMulti.id, guests: 6 }), '开多员桌')
  ok(await post(w9, '/bar/order/place', { orderId: oid, items: [{ productId: p100, quantity: 8 }], requestId: rid('m9') }), 'W9点800')
  ok(await post(w10, '/bar/order/place', { orderId: oid, items: [{ productId: p100, quantity: 4 }], requestId: rid('m10') }), 'W10点400')
  ok(await post(w11, '/bar/order/place', { orderId: oid, items: [{ productId: p100, quantity: 3 }], requestId: rid('m11') }), 'W11点300')

  // 7a. Set B（在桌未结清）：实时套用闭式纯函数，三人之和精准 = 50000（0 分尾差）
  const b9 = await queryWaiter(w9.id)
  const b10 = await queryWaiter(w10.id)
  const b11 = await queryWaiter(w11.id)
  assert.equal(b9.commissionableAmount + b10.commissionableAmount + b11.commissionableAmount, 50000, 'Set B 多点单员超额合计必须精准 50000（0分尾差）')
  assert.equal(b9.commissionableAmount, 26667, 'W9 占比 8/15 摊得 26667')
  assert.equal(b10.commissionableAmount, 13333, 'W10 占比 4/15 摊得 13333')
  assert.equal(b11.commissionableAmount, 10000, 'W11 占比 3/15 摊得 10000')
  // 验证下钻详情与汇总 0 分闭合
  const d9Open = ok(await get(A, '/bar/report/waiter-perf/detail', { staffId: w9.id }), '查W9在桌详情')
  const d9OpenSum = (d9Open.tables || []).flatMap((tb) => tb.items || []).reduce((s, it) => s + Number(it.commissionableAmount || 0), 0)
  assert.equal(d9OpenSum, 26667, 'Set B 下钻详情明细加总须与列表 0 分闭合')

  // 7b. 结清后（Set A）：服务员点单业绩均与 Set B 100% 一致（0 分尾差），且无指定营销时归自来客(0L)营销业绩精准为 50000
  await payAll(oid, { clearTable: true })
  const a9 = await queryWaiter(w9.id)
  const a10 = await queryWaiter(w10.id)
  const a11 = await queryWaiter(w11.id)
  assert.equal(a9.commissionableAmount, 26667)
  assert.equal(a10.commissionableAmount, 13333)
  assert.equal(a11.commissionableAmount, 10000)
  // Set A 下钻详情 /bar/report/waiter-perf/detail 同样 0 分闭合
  for (const [st, exp] of [[w9, 26667], [w10, 13333], [w11, 10000]]) {
    const detA = ok(await get(A, '/bar/report/waiter-perf/detail', { staffId: st.id }), `查${st.nickname}结清详情`)
    const sumA = (detA.tables || []).flatMap((tb) => tb.items || []).reduce((s, it) => s + Number(it.commissionableAmount || 0), 0)
    assert.equal(sumA, exp, `Set A ${st.nickname} 下钻详情加总必须 0 分闭合等于 ${exp}`)
  }
  const walkInBoard = ok(await get(A, '/bar/perf/board', { range: 'today' }), '查自来客提成board')
  const walkInRank = ok(await get(A, '/bar/work/team-rank', { range: 'today' }), '查自来客team-rank')
  assert.equal((walkInBoard.list || []).find((x) => x.userId === 0)?.amount, 50000, '自来客(0L)在 board 上超额有效业绩精准为 50000')
  assert.equal((walkInRank.staff || []).find((x) => x.userId === 0)?.effectiveAmount, 50000, '自来客(0L)在 team-rank 上超额有效业绩精准为 50000')
})

test('8) 与商品不计提 / 会员卡不计提叠加 + 多次部分退款跌破门槛归零 + 反结账冲平归零', async () => {
  // 建一张充足余额会员卡（本金 100000，默认本金不计提）
  ok(await post(A, '/bar/member/topup', {
    phone: '13815050001', name: '门槛叠加客', principal: 100000, gift: 0, payMethod: WX, requestId: rid('tp5'),
  }), '充会员卡')
  const card = ok(await get(A, '/bar/member/find', { phone: '13815050001' }), '查会员卡')

  const tMix = await createTable(A, areaA, 'V12', {
    perfThresholdFen: 50000, perfThresholdMkt: true, perfThresholdWaiter: true,
  })
  // 点 7 支计提酒 p100(70000) + 3 支不计提香烟 pNoComm(30000) => G_net=100000
  const oid = await openAndPlace(w12, tMix.id, [
    { productId: p100, quantity: 7 },
    { productId: pNoComm, quantity: 3 },
  ], { staffId: mkt11.id })
  // 支付：¥400 会员卡（M不=40000）+ ¥600 微信（M计=60000）
  ok(await post(cashier, '/bar/member/pay', {
    orderId: oid, cardId: card.id, amount: 40000, clearTable: false, requestId: rid('mp5'),
  }), '会员卡付400')
  const wxPayId = ok(await post(cashier, '/bar/pay/pay', {
    orderId: oid, method: WX, amount: 60000, clearTable: true, requestId: rid('wx5'),
  }), '微信出码余款600')
  ok(await post(cashier, '/bar/pay/fake-confirm', { id: wxPayId }), '微信模拟到账600')

  // 手算校验：P计=70000, P不=30000, M不=40000 => D=max(0, 40000-30000)=10000 => E_0=60000
  // E_target = roundDiv(60000 * (100000 - 50000), 100000) = 30000！
  const m11Init = await queryMarketing4Way(mkt11)
  assert.equal(m11Init.boardRow.amount, 30000, '商品不计提+会员卡+门槛叠加初算应精准 30000')
  assert.equal(m11Init.boardRow.rateCommission, 3000)
  const ww12Init = await queryWaiter(w12.id)
  assert.equal(ww12Init.commissionableAmount, 30000, '服务员叠加初算同步精准 30000')

  // 部分退款 1：微信按比例退 ¥300（30000）
  // 退后：G_net=70000, P计剩=49000, P不剩=21000, M不剩=40000 => D=19000 => E_0=30000
  // E_target = roundDiv(30000 * (70000 - 50000), 70000) = roundDiv(600000000, 70000) = 8571
  ok(await post(cashier, '/bar/pay/refund', {
    orderId: oid, paymentId: wxPayId, amount: 30000, prorate: true, reason: '退300', requestId: rid('rf5a'),
  }), '微信退300')
  const expectAfter1 = roundDiv(30000 * 20000, 70000) // 8571
  const m11Mid = await queryMarketing4Way(mkt11)
  assert.equal(m11Mid.boardRow.amount, expectAfter1, `退300后营销有效业绩应精准为 ${expectAfter1}`)
  const ww12Mid = await queryWaiter(w12.id)
  assert.equal(ww12Mid.commissionableAmount, expectAfter1, `退300后服务员有效业绩应精准为 ${expectAfter1}`)

  // 部分退款 2：微信再退 ¥200（20000）=> G_net = 50000 <= 50000 跌破/触达门槛 => 全部单调归 0！
  ok(await post(cashier, '/bar/pay/refund', {
    orderId: oid, paymentId: wxPayId, amount: 20000, prorate: true, reason: '跌破门槛', requestId: rid('rf5b'),
  }), '微信再退200跌破门槛')
  const m11Zero = await queryMarketing4Way(mkt11)
  assert.equal(m11Zero.boardRow.amount, 0, '退款跌破门槛后营销业绩必须单调归 0')
  assert.equal(m11Zero.boardRow.commission, 0, '退款跌破门槛后营销提成必须全额扣回归 0')
  const ww12Zero = await queryWaiter(w12.id)
  assert.equal(ww12Zero.commissionableAmount, 0, '退款跌破门槛后服务员业绩必须单调归 0')
  assert.equal(ww12Zero.totalCommission, 0, '退款跌破门槛后服务员提成必须归 0')

  // 8b. Carbon P1-2 / Helium P1-2：门槛桌多商品按杯部分退款 -> 闭式重算目标业绩，严禁 direct 提前打零未退商品有效业绩与固定提成！
  // T=100000，点 3 支 pFixed(60000, 固定提 3000/支) + 9 支 p100(90000, 比例 10%) => G_net=150000, 超额 50000
  // 初算：pFixed 20000(提 3000), p100 30000(提 3000) => 合计业绩 50000, 营销提成 6000, 服务员固定提成 3000
  // 按杯退 1 支 pFixed(20000)：G_net=130000, 超额 30000 -> pFixed 剩 40000 摊 9231(固定提 1385), p100 剩 90000 摊 20769(比例提 2077)
  // 营销与服务员双引擎业绩 30000、固定提成 1385 必须 0 分恒等！
  const tCup = await createTable(A, areaA, 'V12C', {
    perfThresholdFen: 100000, perfThresholdMkt: true, perfThresholdWaiter: true,
  })
  const oidCup = await openAndPlace(w22, tCup.id, [
    { productId: pFixed, quantity: 3 },
    { productId: p100, quantity: 9 },
  ], { staffId: mkt23.id })
  const detCup = ok(await get(cashier, '/bar/order/get', { id: oidCup }), '查按杯退订单明细')
  const fixedLine = detCup.batches.flatMap((b) => b.items).find((it) => it.productId === pFixed)
  assert.ok(fixedLine, '应找到固定提威士忌行')
  const { payId: cupPayId } = await payAll(oidCup, { method: WX, clearTable: true })
  const m23Init = await queryMarketing4Way(mkt23)
  assert.equal(m23Init.boardRow.amount, 50000)
  assert.equal(m23Init.boardRow.commission, 6000)
  assert.equal((await queryWaiter(w22.id)).fixedCommission, 3000)

  ok(await post(cashier, '/bar/pay/refund', {
    orderId: oidCup, paymentId: cupPayId, amount: 20000,
    lines: [{ itemId: fixedLine.id, quantity: 1 }],
    reason: '按杯退1支固定提威士忌', requestId: rid('rfCup'),
  }), '按杯退1支pFixed')
  const m23After = await queryMarketing4Way(mkt23)
  assert.equal(m23After.boardRow.amount, 30000, '按杯退后营销总有效业绩精准 30000')
  assert.equal(m23After.boardRow.commission, 3462, '按杯退后营销提成应为 1385(固定)+2077(比例)=3462，严禁固定提被direct提前打零')
  const ww22After = await queryWaiter(w22.id)
  assert.equal(ww22After.commissionableAmount, 30000, '按杯退后服务员总有效业绩精准 30000')
  assert.equal(ww22After.fixedCommission, 1385, '按杯退后服务员固定提成 1385 与营销 0 分恒等')
  const m23Lines = ok(await get(mkt23, '/bar/perf/mine-lines', { range: 'today' }), '查mkt23按杯退后mine-lines')
  assert.equal((m23Lines || []).reduce((s, r) => s + Number(r.amount || 0), 0), 30000)
  assert.equal((m23Lines || []).reduce((s, r) => s + Number(r.commission || 0), 0), 3462)

  // 8c. 门槛桌退会员卡(method=5) 部分退款：G_net 下降同步收缩有效业绩（营销 4 方与服务员 0 分恒等）
  // T=20000，点 10 支 p100(100000)，付 90000 会员卡(M不=90000) + 10000 微信(M计=10000) => E_0=10000, E_target=8000
  // 会员卡按比例退 50000 => G_net=50000, E_0=10000, E_target=roundDiv(10000*30000, 50000)=6000！
  ok(await post(A, '/bar/member/topup', {
    phone: '13815050002', name: '退卡门槛客', principal: 200000, gift: 0, payMethod: WX, requestId: rid('tp5c'),
  }), '充第二张会员卡')
  const card2 = ok(await get(A, '/bar/member/find', { phone: '13815050002' }), '查第二张会员卡')
  const tMemRef = await createTable(A, areaA, 'V12M', {
    perfThresholdFen: 20000, perfThresholdMkt: true, perfThresholdWaiter: true,
  })
  const oidMem = await openAndPlace(w23, tMemRef.id, [{ productId: p100, quantity: 10 }], { staffId: mkt24.id })
  ok(await post(cashier, '/bar/member/pay', {
    orderId: oidMem, cardId: card2.id, amount: 90000, clearTable: false, requestId: rid('mp5c'),
  }), '会员卡付900')
  const wxMemPayId = ok(await post(cashier, '/bar/pay/pay', {
    orderId: oidMem, method: WX, amount: 10000, clearTable: true, requestId: rid('wx5c'),
  }), '微信付余款100')
  ok(await post(cashier, '/bar/pay/fake-confirm', { id: wxMemPayId }), '微信到账100')
  assert.equal((await queryMarketing4Way(mkt24)).boardRow.amount, 8000, '退卡前营销有效业绩精准 8000')
  assert.equal((await queryWaiter(w23.id)).commissionableAmount, 8000, '退卡前服务员有效业绩精准 8000')
  const memInfo = ok(await get(cashier, '/bar/pay/info', { orderId: oidMem }), '查混合付账单取会员卡paymentId')
  const memPayRow = (memInfo.payments || []).find((p) => p.method === 5)
  assert.ok(memPayRow, '应找到会员卡收款流水')
  ok(await post(cashier, '/bar/pay/refund', {
    orderId: oidMem, paymentId: memPayRow.id, amount: 50000, prorate: true, reason: '退回会员卡500', requestId: rid('rfMem'),
  }), '退会员卡500')
  assert.equal((await queryMarketing4Way(mkt24)).boardRow.amount, 6000, '退会员卡使G_net降至50000后营销有效业绩精准缩至 6000')
  assert.equal((await queryWaiter(w23.id)).commissionableAmount, 6000, '退会员卡后服务员有效业绩同步缩至 6000（0分恒等）')

  // 8d. 反结账冲平归零 + 复台 reopen-table 保留冻结门槛（即使桌台门槛已被清空为 0，重结仍按原 50000 门槛算）
  const oidRe = await openAndPlace(cashier, tMix.id, [{ productId: p100, quantity: 8 }], { staffId: mkt12.id })
  await payAll(oidRe, { clearTable: true })
  assert.equal((await queryMarketing4Way(mkt12)).boardRow.amount, 30000, '反结前超额计 30000')
  // 把桌台门槛改为 0 后再复台重结，验证订单冻结门槛 50000 不被覆盖
  ok(await put(A, '/bar/table/update', {
    id: tMix.id, areaId: areaA, no: 'V12', seats: 4, status: 0, minSpend: 0,
    perfThresholdFen: 0, perfThresholdMkt: true, perfThresholdWaiter: true,
  }), '清空V12桌台门槛')
  ok(await post(cashier, '/bar/order/reopen-table', { orderId: oidRe, tableId: tMix.id }), '复台冲红')
  const m12After = await queryMarketing4Way(mkt12)
  assert.equal(m12After.boardRow.amount, 0, '反结账/复台后业绩应 100% 冲平归 0')
  assert.equal(m12After.boardRow.commission, 0, '反结账/复台后提成应 100% 冲平归 0')
  assert.equal(m12After.boardRow.orderCount, 0, '反结账/复台后单数应 100% 冲平归 0')
  ok(await post(cashier, '/bar/pay/settle', { orderId: oidRe, clearTable: true }), '复台单重新结清清台')
  assert.equal((await queryMarketing4Way(mkt12)).boardRow.amount, 30000, '复台重结必须保留原冻结 50000 门槛（仍计 30000，不被新桌台 0 覆盖）')
})
