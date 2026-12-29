// 反结账的测试：谁能反结账、反结账期间能做什么、桌子怎么办，以及最要紧的冲红：
// 原来那天那班的数一分不动，差额落在改的那天那班；业绩、提成、单数、份数、优惠用量一起冲，一张单一生加起来对得上。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules, sql, bizToday, addDays, currentShiftId, setShiftBizDate, setSettleBizDate } from './lib.mjs'

let ctx, A, D, P, M, L
const s = {}
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const failWith = (r, code, what) => assert.equal(r.code, code, `${what}：应该报 ${code}，实际是 ${r.code} ${r.msg}`)
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const sleep = (ms) => new Promise((r) => setTimeout(r, ms))
const CASH = 3
const ORDER_NOT_OPEN = 1100004002
const ORDER_NOT_SETTLED = 1100004011
const ORDER_IN_REOPEN = 1100004012
const REOPEN_OWNER_ONLY = 1100004015
const REOPEN_DENIED = 1100004016
const REOPEN_HAS_REFUND = 1100004017
const BACKFILL_NOT_IN_REOPEN = 1100004018
const PAY_OVERPAID = 1100005010
const PERM_DENIED = 1100007000

const open = async (who, tableId, guests = 2) => ok(await post(who, '/bar/order/open', { tableId, guests, staffId: who.userId }), '开台')
const place = (who, orderId, items, extra = {}) => post(who, '/bar/order/place', { orderId, items, ...extra })
const pay = (who, orderId, amount) => post(who, '/bar/pay/pay', { orderId, method: CASH, amount })
const reopen = (who, orderId) => post(who, '/bar/order/reopen', { orderId })
const settle = (who, orderId) => post(who, '/bar/pay/settle', { orderId })
const discount = (who, orderId, discountRate, reduceAmount = 0) => post(who, '/bar/pay/discount', { orderId, discountRate, reduceAmount, wipeZero: false })
const refund = (who, paymentId, amount, reason = '改单退差价') => post(who, '/bar/pay/refund', { paymentId, amount, reason })
const info = async (who, orderId) => ok(await get(who, '/bar/pay/info', { orderId }), '取账')
const detail = async (who, id) => ok(await get(who, '/bar/order/get', { id }), '取订单')
const tableOrders = async (who) => ok(await get(who, '/bar/order/open-list'), '取桌台上的单')
const row = async (who, id) => (await tableOrders(who)).find((o) => o.id === id)
const closedList = async (who, date) => ok(await get(who, '/bar/order/closed-list', date ? { date } : {}), '取订单')
const settleIdOf = async (who, orderId) => (await closedList(who)).find((r) => r.id === orderId && r.kind === 'settle').settleId
// 开一张桌并点好酒、现金收齐，返回 [订单编号, 那一笔现金收款的编号]
const settledOrder = async (who, tableId, items, cashier = who) => {
  const id = await open(who, tableId)
  ok(await place(who, id, items), '点单')
  const amount = (await info(who, id)).remaining
  const paymentId = ok(await pay(cashier, id, amount), '收齐')
  assert.equal((await info(who, id)).status, 1, '收齐应该结清')
  return [id, paymentId]
}
// 交掉进行中的这一班，返回它的编号
const closeShift = async (owner, cashCounted = 0) => {
  const shiftId = await currentShiftId(owner)
  assert.ok(shiftId, '应该有进行中的班')
  ok(await post(owner, '/bar/shift/close', { shiftId, cashCounted }), '交班')
  return shiftId
}
const saveRule = async (shop, rateBp, products = []) => {
  ok(await post(shop, '/bar/perf/rule-save', { rateBp, products }), '保存提成规则')
  // 新规则保存之后过一两秒才生效
  await sleep(2100)
}
const perfMonth = async (shop, month) => ok(await get(shop, '/bar/perf/month', month ? { month } : {}), '取提成表')
const lineOf = (sheet, name) => sheet.list.find((l) => l.name === name)
// 一张店建桌台和酒
const setup = async (shop, count) => {
  const areaId = ok(await post(shop, '/bar/area/create', { name: '大厅' }), '建区域')
  const tables = ok(await post(shop, '/bar/table/batch-create', { areaId, prefix: 'A', start: 1, count, seats: 4 }), '建桌台')
  const cat = ok(await post(shop, '/bar/category/create', { name: '酒水' }), '建分类')
  const mk = async (name, price) => ok(await post(shop, '/bar/product/create', { categoryId: cat, name, price }), '建商品')
  return { tables, gt: await mk('金汤力', 6800), old: await mk('古典', 7800), macallan: await mk('麦卡伦 12 年', 128000) }
}
// 把一张单上的收款挪到某个营业日（营业日的测试用；只改测试自己建的店）
const setPaymentBizDate = (shop, orderId, date) =>
  sql(`update bar_payment set biz_date = '${date}' where tenant_id = ${Number(shop.tenantId)} and order_id = ${Number(orderId)}`)

before(async () => {
  ctx = await createShops(['A', 'D', 'P', 'M', 'L'], '反结账测试')
  ;({ A, D, P, M, L } = ctx.shops)
  // A 店：谁能反结账、反结账期间能做什么。小周能退款、能退单赠送、能打折；阿杰什么都没开
  s.a = await setup(A, 16)
  s.a.zhou = await addStaff(A, '小周', { canVoid: true, canGift: true, discountFloor: 10, canRefund: true })
  s.a.jie = await addStaff(A, '阿杰', {})
  await setModules(ctx.root, A, ['promo'])
  s.a.promo = ok(await post(A, '/bar/promo/create', { name: '熟客 9 折', type: 1, rate: 90 }), '建优惠')
  // D 店：方案里那个例子，一个数一个数对。全店 5%
  s.d = await setup(D, 4)
  s.d.jie = await addStaff(D, '阿杰', {})
  await setModules(ctx.root, D, ['perf'])
  await saveRule(D, 500)
  // P 店：提成表各列、改规则、优惠用量。全店 5%，麦卡伦每瓶 30 元
  s.p = await setup(P, 6)
  s.p.jie = await addStaff(P, '阿杰', {})
  s.p.zhou = await addStaff(P, '小周', {})
  s.p.lead = await addStaff(P, '店长', {})
  await setModules(ctx.root, P, ['perf', 'promo'])
  s.p.promo = ok(await post(P, '/bar/promo/create', { name: '熟客 9 折', type: 1, rate: 90 }), '建优惠')
  await saveRule(P, 500, [{ productId: s.p.macallan, amount: 3000 }])
  // M 店：跨月。全店 5%
  s.m = await setup(M, 2)
  s.m.jie = await addStaff(M, '阿杰', {})
  await setModules(ctx.root, M, ['perf'])
  await saveRule(M, 500)
  // L 店：今日订单
  s.l = await setup(L, 2)
  s.l.jie = await addStaff(L, '阿杰', {})
})
after(async () => { await ctx.cleanup() })

test('谁能反结账：这一班还开着，店主和能退款的能做，别人不行；交了班只有店主能做；没结清的不行；五个人同时点只成功一次', async () => {
  const { zhou, jie } = s.a
  const t = s.a.tables
  const [o1] = await settledOrder(jie, t[0], [{ productId: s.a.gt, quantity: 1 }])
  const live = await open(jie, t[1])
  // 给界面藏按钮的估计
  assert.deepEqual([(await row(jie, o1)).canReopen, (await row(zhou, o1)).canReopen, (await row(A, o1)).canReopen], [false, true, true])
  assert.equal((await info(zhou, o1)).canReopen, true)
  failWith(await reopen(jie, o1), REOPEN_DENIED, '服务员没有退款权限')
  failWith(await reopen(zhou, live), ORDER_NOT_SETTLED, '没结清的单')
  ok(await reopen(zhou, o1), '这一班还开着，能退款的小周能反结账')
  const r = await row(zhou, o1)
  assert.deepEqual([r.status, r.reopened, r.onTable, r.settled, r.unpaid, r.canReopen], [0, true, true, false, 0, false])
  failWith(await reopen(A, o1), ORDER_NOT_SETTLED, '已经在反结账中了')
  ok(await settle(zhou, o1), '什么都不改，点结清')
  ok(await post(jie, '/bar/order/cancel', { id: live }), '撤掉')

  // 交了班之后：只有店主能做
  const [o2] = await settledOrder(jie, t[2], [{ productId: s.a.gt, quantity: 1 }])
  await closeShift(A, 13600)
  assert.deepEqual([(await row(zhou, o2)).canReopen, (await row(A, o2)).canReopen], [false, true])
  failWith(await reopen(zhou, o2), REOPEN_OWNER_ONLY, '交了班，能退款的也不行')
  assert.equal(await currentShiftId(A), null, '被拦下的反结账不应该留下自动开的班')
  ok(await reopen(A, o2), '店主能反结账交了班的单')
  const shift = ok(await get(A, '/bar/shift/current'), '取本班')
  assert.deepEqual([shift.autoOpened, shift.autoAction], [true, '反结账'], '没有班时反结账自动开一班')
  ok(await settle(A, o2), '结清')

  // 五个人同时点，只成功一次
  const [o3] = await settledOrder(jie, t[3], [{ productId: s.a.gt, quantity: 1 }])
  const results = await Promise.all(Array.from({ length: 5 }, (_, k) => reopen(k % 2 ? zhou : A, o3)))
  assert.equal(results.filter((x) => x.code === 0).length, 1, '同时反结账只成功一次')
  results.filter((x) => x.code !== 0).forEach((x) => failWith(x, ORDER_NOT_SETTLED, '其余的'))
  const records = (await closedList(A)).filter((x) => x.id === o3)
  assert.deepEqual(records.map((x) => x.kind).sort(), ['reopen', 'settle'], '只记了一条反结账')
  ok(await settle(A, o3), '结清')
})

test('反结账以后：收过钱也能改优惠（权限照查）、能用预设优惠；退单赠送不自动结清；多收了先退款才能结清；补单直接算出品；不能换桌、并台、撤台', async () => {
  const { zhou, jie } = s.a
  const t = s.a.tables
  // 阿杰点 2 杯金汤力、1 杯古典，合计 214 元，现金收齐
  const [id, cashId] = await settledOrder(jie, t[4], [{ productId: s.a.gt, quantity: 2 }, { productId: s.a.old, quantity: 1 }])
  ok(await reopen(A, id), '店主反结账')
  let i = await info(jie, id)
  assert.deepEqual([i.status, i.reopened, i.reopenCount, i.onTable, i.paid, i.payable, i.remaining], [0, true, 1, true, 21400, 21400, 0])
  assert.deepEqual(i.reopens.map((x) => [x.beforeAmount, x.afterAmount ?? null]), [[21400, null]], '这张单的反结账记录：改前应收，还没结')

  // 优惠：收过钱也能改；岗位的"最多优惠到几折"照查
  failWith(await discount(jie, id, 90), PERM_DENIED, '阿杰的岗位不能打折')
  ok(await post(A, '/bar/promo/apply', { orderId: id, promoId: s.a.promo }), '反结账中收过钱也能用预设优惠')
  i = await info(jie, id)
  assert.deepEqual([i.promoName, i.payable, i.remaining], ['熟客 9 折', 19260, -2140])
  ok(await post(A, '/bar/promo/remove', { orderId: id }), '也能取消')
  ok(await discount(zhou, id, 90), '收过钱也能改手动折扣')
  i = await info(jie, id)
  assert.deepEqual([i.status, i.payable, i.paid, i.remaining], [0, 19260, 21400, -2140], '多收了 21.40 元，先停着')
  const overpaid = await settle(jie, id)
  failWith(overpaid, PAY_OVERPAID, '多收着不能结清')
  assert.match(overpaid.msg, /多收了 21\.40 元，先退款/)

  // 退单、赠送：多收着也不拦，改到哪都不自动结清
  const items = (await detail(jie, id)).batches[0].items
  const gt = items.find((x) => x.productId === s.a.gt)
  const old = items.find((x) => x.productId === s.a.old)
  ok(await post(zhou, '/bar/order/void-item', { itemId: old.id, quantity: 1, reason: '客人不要了' }), '退掉古典')
  ok(await post(zhou, '/bar/order/gift-item', { itemId: gt.id, quantity: 1, reason: '熟客' }), '送一杯金汤力')
  i = await info(jie, id)
  assert.deepEqual([i.status, i.total, i.payable, i.remaining], [0, 6800, 6120, -15280])
  assert.deepEqual(i.adjusts.map((x) => [x.type, x.productName, x.reason]), [[1, '古典', '客人不要了'], [2, '金汤力', '熟客']])

  // 补单：从结账页补的那一轮直接算出品、记成补单；桌台详情上加单的也是一下单就算出品（2026-12-09 取消"待出品"），只是不算补单
  const fill = ok(await place(jie, id, [{ productId: s.a.gt, quantity: 1 }], { backfill: true }), '补单')
  const more = ok(await place(jie, id, [{ productId: s.a.gt, quantity: 1 }]), '加单')
  const pending = ok(await get(jie, '/bar/order/pending-batches'), '取待出品').map((b) => b.id)
  assert.ok(!pending.includes(fill), '补单不进待出品')
  assert.ok(!pending.includes(more), '加单也不进待出品（下单就算出品）')
  const batches = (await detail(jie, id)).batches
  assert.deepEqual([fill, more].map((b) => { const x = batches.find((y) => y.id === b); return [x.made, x.backfill] }), [[true, true], [true, false]])
  i = await info(jie, id)
  assert.deepEqual([i.total, i.payable, i.remaining], [20400, 18360, -3040])

  // 反结账的单不能换桌、并台、撤台
  const other = await open(jie, t[5])
  ok(await place(jie, other, [{ productId: s.a.gt, quantity: 1 }]), '另一桌点单')
  const moved = await post(jie, '/bar/order/move', { orderId: id, tableId: t[6] })
  failWith(moved, ORDER_IN_REOPEN, '换桌')
  assert.match(moved.msg, /反结账的单不能换桌/)
  failWith(await post(jie, '/bar/order/merge', { fromId: other, toId: id }), ORDER_IN_REOPEN, '并进来')
  failWith(await post(jie, '/bar/order/merge', { fromId: id, toId: other }), ORDER_IN_REOPEN, '并出去')
  failWith(await post(jie, '/bar/order/cancel', { id }), ORDER_IN_REOPEN, '撤台')
  failWith(await place(jie, other, [{ productId: s.a.gt, quantity: 1 }], { backfill: true }), BACKFILL_NOT_IN_REOPEN, '不是反结账的单不能补单')

  // 多收的先退掉，退到正好（退款不会自动结清），再点结清
  ok(await refund(A, cashId, 3040), '退多收的')
  i = await info(jie, id)
  assert.deepEqual([i.status, i.remaining, i.paid], [0, 0, 18360])
  assert.equal(i.refunds[0].afterSettle, false, '反结账中退的算结清前退的')
  ok(await settle(jie, id), '结清')
  i = await info(jie, id)
  assert.deepEqual([i.status, i.reopened, i.payable, i.paid, i.remaining], [1, false, 18360, 18360, 0])
  assert.deepEqual(i.reopens.map((x) => [x.beforeAmount, x.afterAmount]), [[21400, 18360]], '改后的应收也记上了')
  failWith(await place(jie, id, [{ productId: s.a.gt, quantity: 1 }], { backfill: true }), BACKFILL_NOT_IN_REOPEN, '结清了的单不能补单')

  // 反结账中加了酒、还差钱：收款收齐照样自动结清
  const [id2] = await settledOrder(jie, t[7], [{ productId: s.a.gt, quantity: 1 }])
  ok(await reopen(zhou, id2), '反结账')
  ok(await place(jie, id2, [{ productId: s.a.old, quantity: 1 }]), '加一杯')
  assert.equal((await info(jie, id2)).remaining, 7800)
  ok(await pay(jie, id2, 7800), '收齐')
  i = await info(jie, id2)
  assert.deepEqual([i.status, i.payable, i.paid, i.remaining], [1, 14600, 14600, 0], '收齐自动结清')
})

test('桌子：还占着桌的单反结账后还在这张桌上；已经清了台、桌上换了新客人的，反结账后不占桌，重新结清也不回桌', async () => {
  const { jie } = s.a
  const t = s.a.tables
  const [stay] = await settledOrder(jie, t[8], [{ productId: s.a.gt, quantity: 1 }])
  ok(await reopen(A, stay), '反结账')
  const r = await row(jie, stay)
  assert.deepEqual([r.tableId, r.onTable, r.reopened, r.status], [t[8], true, true, 0], '还在这张桌上，标反结账')
  ok(await settle(A, stay), '结清')
  assert.deepEqual([(await row(jie, stay)).settled, (await row(jie, stay)).onTable], [true, true], '结清了，还占着桌')

  const [gone] = await settledOrder(jie, t[9], [{ productId: s.a.gt, quantity: 1 }])
  ok(await post(jie, '/bar/order/clear', { orderId: gone }), '清台')
  const fresh = await open(jie, t[9], 4)
  ok(await place(jie, fresh, [{ productId: s.a.old, quantity: 1 }]), '新客人点单')
  ok(await reopen(A, gone), '反结账已经清了台的单')
  const g = await row(jie, gone)
  assert.deepEqual([g.onTable, g.reopened, g.status], [false, true, 0], '不占桌，只在未结里出现')
  const f = await row(jie, fresh)
  assert.deepEqual([f.tableId, f.onTable, f.status, f.amount, f.reopened], [t[9], true, 0, 7800, false], '新客人的单不受影响')
  ok(await settle(A, gone), '重新结清')
  assert.ok(!(await row(jie, gone)), '重新结清也不回桌')
  assert.deepEqual((await tableOrders(jie)).filter((o) => o.tableId === t[9] && o.onTable).map((o) => o.id), [fresh])
  assert.equal((await detail(jie, gone)).onTable, false)
})

test('结清后退过款的单不能反结账', async () => {
  const { jie, zhou } = s.a
  const [id, cashId] = await settledOrder(jie, s.a.tables[10], [{ productId: s.a.gt, quantity: 1 }])
  ok(await refund(zhou, cashId, 1000, '客人不满意'), '结清后退 10 元')
  assert.equal((await row(A, id)).canReopen, false)
  const r = await reopen(A, id)
  failWith(r, REOPEN_HAS_REFUND, '结清后退过款')
  assert.match(r.msg, /结清后退过款的单不能反结账/)
  assert.equal((await info(jie, id)).status, 1)
})

test('方案里那个例子：周五结的单周六改，周五原样，差额落在周六那一班；工作台、交班单、提成表对得上', async () => {
  const { jie } = s.d
  const t = s.d.tables
  // 1. 周五（班 1）：阿杰点两杯金汤力 136 元，打 9 折，应收 122.40，现金收齐
  const id = await open(jie, t[0])
  ok(await place(jie, id, [{ productId: s.d.gt, quantity: 2 }]), '点单')
  ok(await discount(D, id, 90), '9 折')
  const cashId = ok(await pay(D, id, 12240), '现金收齐')
  const s1 = await settleIdOf(D, id)
  const shift1 = await closeShift(D, 12240)
  const report1 = ok(await get(D, '/bar/shift/get', { id: shift1 }), '取周五的交班单').report
  assert.deepEqual([report1.received, report1.orderCount, report1.rateAmount, report1.discountAmount], [12240, 1, 1360, 1360])
  assert.deepEqual(report1.staff.map((x) => [x.name, x.amount, x.orderCount]), [['阿杰', 12240, 1]])
  // 周五是昨天：把那一班、那次结清、那笔收款都挪到昨天
  const today = bizToday()
  const friday = addDays(today, -1)
  setShiftBizDate(D, shift1, friday)
  setSettleBizDate(D, s1, friday)
  setPaymentBizDate(D, id, friday)

  // 2. 周六（班 2）店主发现 9 折打错了，应该 8 折：反结账（没班，自动开一班）
  ok(await reopen(D, id), '反结账')
  const shift2 = await currentShiftId(D)
  assert.notEqual(shift2, shift1)
  // 3. 改成 8 折，应收 108.80，已收 122.40，多收 13.60：退现金 13.60，点结清
  ok(await discount(D, id, 80), '8 折')
  assert.equal((await info(D, id)).remaining, -1360)
  ok(await refund(D, cashId, 1360), '退多收的 13.60')
  ok(await settle(D, id), '结清')

  // 4. 周五的交班单原样；后来被反结账的看得到
  const again1 = ok(await get(D, '/bar/shift/get', { id: shift1 }), '再取周五的交班单')
  assert.deepEqual(again1.report, report1, '交了的交班单一个数都不变')
  assert.deepEqual(again1.laterReopens.map((x) => [x.orderId, x.beforeAmount]), [[id, 12240]], '周五那一班结的单后来被反结账了')
  // 周六那一班：业绩 −13.60、单数 0、打折 +13.60、实收 −13.60；有一条反结账 122.40 → 108.80
  const now2 = ok(await get(D, '/bar/shift/current'), '取周六这一班')
  assert.equal(now2.id, shift2)
  const r2 = now2.report
  assert.deepEqual([r2.received, r2.cash, r2.refundAmount, r2.orderCount, r2.rateAmount, r2.reopenCount], [-1360, -1360, 1360, 0, 1360, 1])
  assert.deepEqual(r2.staff.map((x) => [x.name, x.amount, x.orderCount]), [['阿杰', -1360, 0]])
  assert.deepEqual(r2.reopens.map((x) => [x.orderId, x.tableNo, x.beforeAmount, x.afterAmount]), [[id, 'A1', 12240, 10880]])
  // 工作台：今天（周六）−13.60，单数 0；阿杰本班 −13.60
  const boss = ok(await get(D, '/bar/work/boss'), '老板工作台')
  assert.deepEqual([boss.today, boss.orderCount], [-1360, 0])
  assert.deepEqual(boss.staff.map((x) => [x.name, x.amount, x.orderCount]), [['阿杰', -1360, 0]])
  const mine = ok(await get(jie, '/bar/work/mine'), '阿杰本班的业绩')
  assert.deepEqual([mine.amount, mine.orderCount], [-1360, 0])
  // 提成：本班 −13.60 的 5% 是 −0.68；今天一样；两天合起来 108.80、5.44
  const perf = ok(await get(jie, '/bar/perf/mine'), '阿杰的提成')
  assert.deepEqual([perf.shift.amount, perf.shift.orderCount, perf.shift.commission], [-1360, 0, -68])
  assert.deepEqual([perf.today.amount, perf.today.orderCount, perf.today.commission], [-1360, 0, -68])
  const board = ok(await get(D, '/bar/perf/board', { range: 'today' }), '今天的业绩排行')
  assert.deepEqual(board.list.map((x) => [x.name, x.amount, x.commission]), [['阿杰', -1360, -68]])
  if (friday.slice(0, 7) === today.slice(0, 7)) {
    const l = lineOf(await perfMonth(D), '阿杰')
    assert.deepEqual([l.amount, l.orderCount, l.commission], [10880, 1, 544], '这个月合起来就是改对之后的数')
    assert.deepEqual([l.reopenCount, l.reopenAmount, l.reopenCommission], [1, 12240, 612])
  } else {
    // 今天是 1 号：周五在上个月，上个月那张表不变
    const last = lineOf(await perfMonth(D, friday.slice(0, 7)), '阿杰')
    assert.deepEqual([last.amount, last.orderCount, last.commission], [12240, 1, 612])
    const cur = lineOf(await perfMonth(D), '阿杰')
    assert.deepEqual([cur.amount, cur.orderCount, cur.commission], [-1360, 0, -68])
  }
})

test('提成表各列：反结账、什么都不改、再结清，单数、指定酒款份数、本月份数、提成都跟原来一样；冲回的在新的两栏里，明细里有一行', async () => {
  const { jie } = s.p
  // 阿杰点 1 瓶麦卡伦、1 杯金汤力，1348 元：金汤力 5% 是 3.40，麦卡伦 30 元，提成 33.40
  const [id] = await settledOrder(jie, s.p.tables[0], [{ productId: s.p.macallan, quantity: 1 }, { productId: s.p.gt, quantity: 1 }])
  const before = lineOf(await perfMonth(P), '阿杰')
  assert.deepEqual([before.amount, before.orderCount, before.fixedQuantity, before.commission], [134800, 1, 1, 3340])
  const ruleBefore = ok(await get(P, '/bar/perf/rule'), '取规则').products.find((x) => x.productId === s.p.macallan)
  assert.deepEqual([ruleBefore.monthQuantity, ruleBefore.monthCommission], [1, 3000])
  ok(await reopen(P, id), '反结账')
  ok(await settle(P, id), '什么都不改，再结清')
  const sheet = await perfMonth(P)
  const l = lineOf(sheet, '阿杰')
  assert.deepEqual([l.amount, l.orderCount, l.fixedQuantity, l.commission], [134800, 1, 1, 3340], '单数、份数、提成都不翻倍')
  assert.deepEqual([l.reopenCount, l.reopenAmount, l.reopenCommission], [1, 134800, 3340], '冲回的在新的两栏里')
  assert.equal(l.grossAmount - l.refundAmount - l.reopenAmount, l.amount, '业绩 = 结清的 − 退款扣回的 − 反结账冲回的')
  assert.equal(l.rateCommission + l.fixedCommission - l.clawback - l.reopenCommission, l.commission, '提成也一样')
  const back = sheet.deductions.filter((d) => d.kind === 'reopen')
  assert.deepEqual(back.map((d) => [d.name, d.tableNo, d.amount, d.commission, d.reason]), [['阿杰', 'A1', 134800, 3340, '反结账']])
  const ruleAfter = ok(await get(P, '/bar/perf/rule'), '取规则').products.find((x) => x.productId === s.p.macallan)
  assert.deepEqual([ruleAfter.monthQuantity, ruleAfter.monthCommission], [1, 3000], '规则页本月卖了几份也不翻倍')
  // 工作台、排行的业绩跟提成表是同一个数
  assert.equal(ok(await get(jie, '/bar/work/mine'), '阿杰本班的业绩').amount, 134800)
  const board = ok(await get(P, '/bar/perf/board', { range: 'month' }), '本月排行')
  assert.deepEqual(board.list.filter((x) => x.name === '阿杰').map((x) => [x.amount, x.orderCount, x.commission]), [[134800, 1, 3340]])
})

test('结清和重新结清之间改了提成规则：重新结清仍按第一次结清那一刻的规则算', async () => {
  const { zhou } = s.p
  // 小周点 1 杯金汤力 68 元，按 5% 提 3.40
  const [id] = await settledOrder(zhou, s.p.tables[1], [{ productId: s.p.gt, quantity: 1 }])
  assert.equal(lineOf(await perfMonth(P), '小周').commission, 340)
  await saveRule(P, 1000, [{ productId: s.p.macallan, amount: 3000 }])
  ok(await reopen(P, id), '反结账')
  ok(await settle(P, id), '再结清')
  const l = lineOf(await perfMonth(P), '小周')
  assert.deepEqual([l.amount, l.orderCount, l.commission], [6800, 1, 340], '还是按 5% 算，没有借反结账换成新规则的 10%')
  // 改规则之后新结的单才按 10%
  const [id2] = await settledOrder(zhou, s.p.tables[2], [{ productId: s.p.gt, quantity: 1 }])
  assert.ok(id2)
  assert.equal(lineOf(await perfMonth(P), '小周').commission, 340 + 680)
})

test('优惠用量：用了预设优惠的单反结账再结清，用量只算一次', async () => {
  const { lead } = s.p
  const id = await open(lead, s.p.tables[3])
  ok(await place(lead, id, [{ productId: s.p.gt, quantity: 1 }]), '点单')
  ok(await post(P, '/bar/promo/apply', { orderId: id, promoId: s.p.promo }), '用熟客 9 折')
  ok(await pay(lead, id, 6120), '收齐')
  const usage = async () => { const x = ok(await get(P, '/bar/promo/list'), '取优惠').find((y) => y.id === s.p.promo); return [x.monthCount, x.monthAmount] }
  assert.deepEqual(await usage(), [1, 680])
  ok(await reopen(P, id), '反结账')
  assert.deepEqual(await usage(), [0, 0], '反结账中：那次用量冲掉了')
  ok(await settle(P, id), '再结清')
  assert.deepEqual(await usage(), [1, 680], '只算一次')
})

test('跨月：上个月最后一天结的单这个月反结账，上个月那张提成表不变，这个月的表里有冲回和新结清', async () => {
  const { jie } = s.m
  const [id] = await settledOrder(jie, s.m.tables[0], [{ productId: s.m.gt, quantity: 1 }], M)
  const s1 = await settleIdOf(M, id)
  const shift1 = await closeShift(M, 6800)
  const today = bizToday()
  const lastDay = addDays(today.slice(0, 8) + '01', -1)
  setShiftBizDate(M, shift1, lastDay)
  setSettleBizDate(M, s1, lastDay)
  setPaymentBizDate(M, id, lastDay)
  const lastMonth = lastDay.slice(0, 7)
  const before = lineOf(await perfMonth(M, lastMonth), '阿杰')
  assert.deepEqual([before.amount, before.orderCount, before.commission], [6800, 1, 340])
  ok(await reopen(M, id), '这个月反结账')
  ok(await settle(M, id), '再结清')
  const after = lineOf(await perfMonth(M, lastMonth), '阿杰')
  assert.deepEqual([after.amount, after.orderCount, after.commission, after.reopenCount], [6800, 1, 340, 0], '上个月那张表不变')
  const cur = lineOf(await perfMonth(M), '阿杰')
  assert.deepEqual([cur.amount, cur.orderCount, cur.commission], [0, 0, 0], '这个月一冲一结，净数是 0')
  assert.deepEqual([cur.grossAmount, cur.reopenCount, cur.reopenAmount, cur.reopenCommission], [6800, 1, 6800, 340])
})

test('今日订单：原来那天一行（标已反结账）；反结账那天两行，一负一正，顶上单数、金额对得上', async () => {
  const { jie } = s.l
  const [id, cashId] = await settledOrder(jie, s.l.tables[0], [{ productId: s.l.gt, quantity: 1 }], L)
  const s1 = await settleIdOf(L, id)
  const shift1 = await closeShift(L, 6800)
  const yesterday = addDays(bizToday(), -1)
  setShiftBizDate(L, shift1, yesterday)
  setSettleBizDate(L, s1, yesterday)
  setPaymentBizDate(L, id, yesterday)
  ok(await reopen(L, id), '今天反结账')
  ok(await discount(L, id, 90), '9 折')
  ok(await refund(L, cashId, 680), '退多收的 6.80')
  ok(await settle(L, id), '结清')
  const old = await closedList(jie, yesterday)
  assert.deepEqual(old.map((x) => [x.id, x.kind, x.payAmount, x.refundAmount, x.amount, x.reopened]), [[id, 'settle', 6800, 0, 6800, true]], '昨天一行，标已反结账')
  const now = await closedList(jie)
  assert.deepEqual(now.map((x) => [x.id, x.kind, x.payAmount, x.amount, x.reopened]), [[id, 'settle', 6120, 6120, false], [id, 'reopen', 6800, -6800, false]], '今天两行，晚的在前')
  assert.ok(now.every((x) => x.operatorName === '自动测试'), '记着是谁结清、谁反结账的')
  const count = now.filter((x) => x.kind === 'settle').length - now.filter((x) => x.kind === 'reopen').length
  assert.deepEqual([count, now.reduce((sum, x) => sum + x.amount, 0)], [0, -680], '顶上：单数 0，金额 −6.80')
  // 反结账中退的那 6.80 是结清前退的，在今天的退款明细里。
  // 退送、退款明细要有交班权限或者能看营业数（整改 B），阿杰两样都没有，改由店主取
  const log = ok(await get(L, '/bar/order/day-log'), '取今天的明细')
  assert.deepEqual(log.refunds.map((x) => [x.orderId, x.amount, x.afterSettle, x.reason]), [[id, 680, false, '改单退差价']])
})
