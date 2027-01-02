// 营业日的测试。重点：一班的营业日开班时定下，这一班里收的钱、结的单、点的酒都算那一天；"今天"跟着进行中的班走；
// 本周从周一、本月从 1 号；过了第二天早上 6 点还没交班要提醒；优惠的星期几、存酒到期、小结看哪一天都跟着营业日走。
// 营业日不能真等到第二天：用 setShiftBizDate 把进行中那一班的营业日改到前几天（只改测试自己建的店）。
// 每个场景用一家自己的店，几个场景的日子互不干扰。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules, bizToday, addDays, setShiftBizDate, currentShiftId } from './lib.mjs'

let ctx
// 每个场景一家店：A 今天算哪天、M 跨月、O 未交班、P 优惠、W 存酒、G 小结、C 本周本月、B 别家店
const S = {}
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what) => assert.notEqual(r.code, 0, what)
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const CASH = 3
const GT = 6800
const NEGRONI = 7800
const sum = (list) => list.reduce((a, b) => a + b, 0)

// 星期几：1 周一 …… 7 周日（跟后端一样）
const weekday = (date) => { const [y, m, d] = date.split('-').map(Number); return ((new Date(y, m - 1, d).getDay() + 6) % 7) + 1 }
const monday = (date) => addDays(date, 1 - weekday(date))
const firstOfMonth = (date) => date.slice(0, 8) + '01'
const dayOf = (date) => Number(date.slice(8))

// 给一家店建好桌台、两款酒、一个什么权限都没有的店员阿杰，开通要用的模块
async function setup(owner, modules = []) {
  const s = { owner, tables: [], p: {} }
  const areaId = ok(await post(owner, '/bar/area/create', { name: '大厅' }), '建区域')
  s.tables = ok(await post(owner, '/bar/table/batch-create', { areaId, prefix: 'A', start: 1, count: 6, seats: 4 }), '建桌台')
  const cat = ok(await post(owner, '/bar/category/create', { name: '酒水' }), '建分类')
  s.p.gt = ok(await post(owner, '/bar/product/create', { categoryId: cat, name: '金汤力', price: GT }), '建商品')
  s.p.negroni = ok(await post(owner, '/bar/product/create', { categoryId: cat, name: '尼格罗尼', price: NEGRONI }), '建商品')
  s.jie = await addStaff(owner, '阿杰', { extPerms: { tableWineStoreOther: true } })
  if (modules.length) await setModules(ctx.root, owner, modules)
  return s
}

// 开一班；给了日期就把它的营业日改成那一天。返回这一班的编号
async function openShiftOn(s, date) {
  ok(await post(s.owner, '/bar/shift/open', { floatAmount: 0 }), '开班')
  const id = await currentShiftId(s.owner)
  if (date) setShiftBizDate(s.owner, id, date)
  return id
}
const closeShift = async (s) => ok(await post(s.owner, '/bar/shift/close', { shiftId: await currentShiftId(s.owner), cashCounted: 0 }), '交班')

// 阿杰在一张空桌上点几份酒，店主收现金收齐（每次用一张新桌，结清了不用清台）。返回订单编号
async function sale(s, productId, quantity, price) {
  const tableId = s.tables.shift()
  const id = ok(await post(s.jie, '/bar/order/open', { tableId, guests: 2, staffId: s.jie.userId }), '开台')
  ok(await post(s.jie, '/bar/order/place', { orderId: id, items: [{ productId, quantity }] }), '点单')
  ok(await post(s.owner, '/bar/pay/pay', { orderId: id, method: CASH, amount: price * quantity }), '收现金')
  return id
}

before(async () => {
  ctx = await createShops(['A', 'M', 'O', 'P', 'W', 'G', 'C', 'B'], '营业日测试')
  const shops = ctx.shops
  S.A = await setup(shops.A, ['perf', 'output', 'ledger'])
  S.M = await setup(shops.M, ['perf', 'ledger'])
  S.O = await setup(shops.O)
  S.P = await setup(shops.P, ['promo'])
  S.W = await setup(shops.W, ['wine'])
  S.G = await setup(shops.G, ['digest'])
  S.C = await setup(shops.C, ['perf', 'output'])
  S.B = { owner: shops.B }
})
after(async () => { await ctx.cleanup() })

test('进行中那一班的营业日在前几天：这时收的钱、结的单、点的酒，"今天"的数都算在那一天', async () => {
  const s = S.A
  const D = addDays(bizToday(), -3)
  const shiftId = await openShiftOn(s, D)
  assert.equal(ok(await get(s.owner, '/bar/shop/me'), '取我是谁').bizDate, D, '顶上的日期是这一班的营业日')
  const id = await sale(s, s.p.gt, 2, GT)

  // 老板工作台：今天、本周、本月、单数、每个人的业绩都算在那一天
  const boss = ok(await get(s.owner, '/bar/work/boss'), '老板工作台')
  assert.deepEqual([boss.bizDate, boss.weekday, boss.today, boss.orderCount, boss.week, boss.month], [D, weekday(D), 13600, 1, 13600, 13600])
  assert.deepEqual(boss.staff.map((x) => [x.name, x.amount, x.orderCount]), [['阿杰', 13600, 1]])
  assert.ok(boss.dayStart, '今天开过班，有走势')
  assert.equal(sum(boss.hourly), boss.today, '走势每个钟头加起来等于今天的实收')
  // 今日订单（不带日期）
  const closed = ok(await get(s.owner, '/bar/order/closed-list'), '今日订单')
  assert.deepEqual(closed.map((r) => [r.id, r.kind, r.amount]), [[id, 'settle', 13600]])
  // 店员工作台：本班的业绩
  const mine = ok(await get(s.jie, '/bar/work/mine'), '阿杰的本班')
  assert.deepEqual([mine.amount, mine.orderCount, mine.shiftId], [13600, 1, shiftId])
  // 出品：今天、本班
  let out = ok(await get(s.owner, '/bar/output/board', { range: 'today' }), '出品的今天')
  assert.deepEqual([out.quantity, out.fromDate, out.toDate], [2, D, D])
  out = ok(await get(s.owner, '/bar/output/board', { range: 'shift' }), '出品的本班')
  assert.deepEqual([out.quantity, out.fromDate], [2, null])
  // 记账：收入算在那一天；这时记的开销也记在那一天，算"今天记的"
  ok(await post(s.jie, '/bar/ledger/expense-add', { amount: 5000, category: 2 }), '阿杰记一笔冰块')
  const ledger = ok(await get(s.owner, '/bar/ledger/summary'), '记账')
  // 整改 E：固定开销第一个月从第一笔收款那天的营业日摊起。这家测试店的第一笔收款就是这一单（营业日是那一天），
  // 所以这个月只摊了那一天（daysCounted 是实际摊了几天）
  assert.deepEqual([ledger.month, ledger.current, ledger.daysCounted, ledger.today.income, ledger.today.expense],
    [D.slice(0, 7), true, 1, 13600, 5000])
  assert.equal(ok(await get(s.jie, '/bar/ledger/expense-mine'), '阿杰今天记的').length, 1)
  // 业绩排行的今天；我的业绩提成：今天、本班、本月
  assert.equal(ok(await get(s.owner, '/bar/perf/board', { range: 'today' }), '业绩排行').total.amount, 13600)
  const perf = ok(await get(s.jie, '/bar/perf/mine'), '我的业绩提成')
  assert.deepEqual([perf.today.amount, perf.shift.amount, perf.month.amount], [13600, 13600, 13600])

  // 交了班："今天"回到现在往前推 6 小时的那一天，前几天的数不在今天里
  await closeShift(s)
  const T = bizToday()
  const after = ok(await get(s.owner, '/bar/work/boss'), '交班后的老板工作台')
  assert.deepEqual([after.bizDate, after.today, after.orderCount, after.staff.length], [T, 0, 0, 0])
  assert.equal(after.week, monday(T) <= D ? 13600 : 0, '前几天要是还在这一周，本周里有它')
  assert.equal(after.month, firstOfMonth(T) <= D ? 13600 : 0, '前几天要是还在这个月，本月里有它')
  assert.deepEqual(ok(await get(s.owner, '/bar/order/closed-list'), '今日订单'), [])
  const idle = ok(await get(s.jie, '/bar/work/mine'), '阿杰的本班')
  assert.deepEqual([idle.amount, idle.orderCount, idle.shiftId], [0, 0, null], '没有进行中的班，本班是 0')
  assert.equal(ok(await get(s.jie, '/bar/perf/mine'), '我的业绩提成').shift, null)
  assert.equal(ok(await get(s.owner, '/bar/output/board', { range: 'today' }), '出品的今天').quantity, 0)
  assert.equal(ok(await get(s.jie, '/bar/ledger/expense-mine'), '阿杰今天记的').length, 0, '那一笔记在前几天，不是今天记的')
  s.day = D
  s.order = id
})

test('进行中那一班的营业日是上个月最后一天：进上个月的提成表、记账', async () => {
  const s = S.M
  const L = addDays(firstOfMonth(bizToday()), -1)
  const month = L.slice(0, 7)
  await openShiftOn(s, L)
  await sale(s, s.p.negroni, 1, NEGRONI)
  // 班还开着："本月"就是上个月
  let perf = ok(await get(s.owner, '/bar/perf/month'), '本月提成表')
  assert.deepEqual([perf.month, perf.current, perf.fromDate, perf.toDate, perf.total.amount, perf.total.orderCount],
    [month, true, firstOfMonth(L), L, NEGRONI, 1])
  let ledger = ok(await get(s.owner, '/bar/ledger/summary'), '本月的账')
  // 整改 E：这家测试店的第一笔收款就在上个月最后一天，固定开销从那天摊起，只摊了 1 天
  assert.deepEqual([ledger.month, ledger.current, ledger.days, ledger.daysCounted, ledger.income], [month, true, dayOf(L), 1, NEGRONI])
  // 交了班：上个月就是上个月，这个月没有这一单
  await closeShift(s)
  perf = ok(await get(s.owner, '/bar/perf/month', { month }), '上个月提成表')
  assert.deepEqual([perf.current, perf.fromDate, perf.toDate, perf.total.amount], [false, firstOfMonth(L), L, NEGRONI])
  assert.equal(ok(await get(s.owner, '/bar/perf/month'), '这个月提成表').total.amount, 0)
  ledger = ok(await get(s.owner, '/bar/ledger/summary', { month }), '上个月的账')
  assert.deepEqual([ledger.current, ledger.income], [false, NEGRONI])
  assert.equal(ok(await get(s.owner, '/bar/ledger/summary'), '这个月的账').income, 0)
})

test('过了第二天早上 6 点还没交班就标"未交班"；交了班再开台，新的一班营业日是今天', async () => {
  const s = S.O
  const id = await openShiftOn(s)
  let cur = ok(await get(s.owner, '/bar/shift/current'), '取进行中的班')
  assert.deepEqual([cur.id, cur.bizDate, cur.overdue], [id, bizToday(), false], '今天开的班没有过期')
  setShiftBizDate(s.owner, id, addDays(bizToday(), -1))
  cur = ok(await get(s.owner, '/bar/shift/current'), '取进行中的班')
  assert.deepEqual([cur.bizDate, cur.overdue], [addDays(bizToday(), -1), true], '营业日早于现在往前推 6 小时的日期')
  await closeShift(s)
  ok(await post(s.jie, '/bar/order/open', { tableId: s.tables.shift(), guests: 2 }), '开台，自动开班')
  cur = ok(await get(s.owner, '/bar/shift/current'), '取进行中的班')
  assert.deepEqual([cur.bizDate, cur.overdue, cur.autoOpened], [bizToday(), false, true])
})

test('只在某个星期几能用的优惠，按营业日的星期几算', async () => {
  const s = S.P
  const T = bizToday()
  const Y = addDays(T, -1)
  const yes = ok(await post(s.owner, '/bar/promo/create', { name: '前一天的', type: 1, rate: 90, days: [weekday(Y)] }), '建优惠')
  const no = ok(await post(s.owner, '/bar/promo/create', { name: '今天的', type: 1, rate: 80, days: [weekday(T)] }), '建优惠')
  await openShiftOn(s, Y)
  const id = ok(await post(s.jie, '/bar/order/open', { tableId: s.tables.shift(), guests: 2, staffId: s.jie.userId }), '开台')
  ok(await post(s.jie, '/bar/order/place', { orderId: id, items: [{ productId: s.p.gt, quantity: 1 }] }), '点单')
  // 整改 D：星期几看这张单每一轮的营业日（这一班的营业日是前一天），usable 带上单号才有状态
  let usable = ok(await get(s.jie, '/bar/promo/usable', { orderId: id }), '能用的优惠')
  assert.deepEqual(usable.map((x) => [x.name, x.state]), [['前一天的', 'ok'], ['今天的', 'no']], '这一轮的营业日是前一天')
  fail(await post(s.jie, '/bar/promo/apply', { orderId: id, promoId: no }), '营业日不是这个星期几，用不了')
  ok(await post(s.jie, '/bar/promo/apply', { orderId: id, promoId: yes }), '营业日是这个星期几，能用')
  await closeShift(s)
  // 交了班再开台点单：新的一班营业日是今天，这一轮按今天的星期几算
  const id2 = ok(await post(s.jie, '/bar/order/open', { tableId: s.tables.shift(), guests: 2, staffId: s.jie.userId }), '开台')
  ok(await post(s.jie, '/bar/order/place', { orderId: id2, items: [{ productId: s.p.gt, quantity: 1 }] }), '点单')
  usable = ok(await get(s.jie, '/bar/promo/usable', { orderId: id2 }), '能用的优惠')
  assert.deepEqual(usable.map((x) => [x.name, x.state]), [['前一天的', 'no'], ['今天的', 'ok']], '交了班，新的一轮按今天的营业日')
})

test('存酒到期跟营业日走：到期日 = 存的那一班的营业日 + 天数；还剩几天按今天的营业日算；"存入"写那一班的营业日', async () => {
  const s = S.W
  const D = addDays(bizToday(), -3)
  await openShiftOn(s, D)
  const [wine] = ok(await post(s.jie, '/bar/wine/store', {
    customerName: '王先生', customerPhone: '13800006621', productId: s.p.gt, remain: 100, count: 1, locker: 'A-1', days: 30
  }), '存酒')
  let w = ok(await get(s.jie, '/bar/wine/get', { id: wine }), '取这瓶酒')
  assert.deepEqual([w.expireAt, w.daysLeft], [addDays(D, 30), 30], '整改 E：到期日回字符串 2026-12-29 这样')
  // "存入"写存的那一班的营业日（不是日历上的今天）：存入 + 30 天 = 到期，界面上看着对得上
  assert.equal(w.storedDate, D, '详情：存入是那一班的营业日')
  await closeShift(s)
  w = ok(await get(s.jie, '/bar/wine/get', { id: wine }), '交班后再看')
  assert.deepEqual([w.expireAt, w.daysLeft, w.storedDate], [addDays(D, 30), 27, D], '今天的营业日比存的那天晚 3 天')
  const listed = ok(await get(s.jie, '/bar/wine/list'), '名单').list.find((x) => x.id === wine)
  assert.equal(listed.storedDate, D, '名单：存入一样是那一班的营业日')
  const hist = ok(await get(s.owner, '/bar/wine/history', { phone: '13800006621' }), '店主查历史').find((x) => x.id === wine)
  assert.equal(hist.storedDate, D, '历史：存入一样是那一班的营业日')
})

test('小结：今天的营业日里有交过的班、现在又没有进行中的班，才给今天的', async () => {
  const s = S.G
  const T = bizToday()
  const D = addDays(T, -2)
  await openShiftOn(s, D)
  await sale(s, s.p.gt, 1, GT)
  let d = ok(await get(s.owner, '/bar/digest/get'), '取小结')
  assert.deepEqual([d.today, d.daysAgo], [false, 1], '班还开着，给的是这一班营业日的前一天')
  await closeShift(s)
  d = ok(await get(s.owner, '/bar/digest/get'), '取小结')
  assert.deepEqual([d.today, d.daysAgo], [false, 1], '交掉的是前天的班，今天的营业日还没交过班，给的是昨天的')
  d = ok(await get(s.owner, '/bar/digest/get', { date: D }), '取前天的小结')
  assert.deepEqual([d.daysAgo, d.hasData, d.income, d.orderCount], [2, true, GT, 1], '那一班的钱和单算在那一天')
  await openShiftOn(s)
  assert.equal(ok(await get(s.owner, '/bar/digest/get'), '取小结').daysAgo, 1, '又开了班，给昨天的')
  await closeShift(s)
  d = ok(await get(s.owner, '/bar/digest/get'), '取小结')
  assert.deepEqual([d.today, d.daysAgo], [true, 0], '今天的营业日交过班、现在没有进行中的班：给今天的')
})

test('今日订单带日期能往前翻 7 天，再往前报错；别家店看不到', async () => {
  const s = S.A
  const T = bizToday()
  const rows = ok(await get(s.owner, '/bar/order/closed-list', { date: s.day }), '翻到前几天')
  assert.deepEqual(rows.map((r) => [r.id, r.kind, r.amount]), [[s.order, 'settle', 13600]])
  ok(await get(s.owner, '/bar/order/closed-list', { date: addDays(T, -7) }), '7 天前的能看')
  fail(await get(s.owner, '/bar/order/closed-list', { date: addDays(T, -8) }), '再往前不给看')
  assert.deepEqual(ok(await get(S.B.owner, '/bar/order/closed-list', { date: s.day }), 'B 店翻到那一天'), [], 'B 店看不到 A 店的')
  assert.equal(ok(await get(S.B.owner, '/bar/work/boss'), 'B 店的工作台').week, 0)
})

test('本周从周一、本月从 1 号（按营业日）', async () => {
  const s = S.C
  const T = bizToday()
  // 一、上上周日一单、上周一一单：营业日是周一的那一班开着时，"本周"只有周一那一单
  const M = addDays(monday(T), -7)
  const sun = addDays(M, -1)
  await openShiftOn(s, sun)
  await sale(s, s.p.gt, 1, GT)
  await closeShift(s)
  await openShiftOn(s, M)
  await sale(s, s.p.negroni, 1, NEGRONI)
  let boss = ok(await get(s.owner, '/bar/work/boss'), '老板工作台')
  assert.deepEqual([boss.bizDate, boss.weekday, boss.today, boss.week], [M, 1, NEGRONI, NEGRONI], '周日那一单不在本周')
  assert.equal(boss.month, sun.slice(0, 7) === M.slice(0, 7) ? GT + NEGRONI : NEGRONI, '周日跟周一在同一个月，本月两单都算')
  assert.equal(ok(await get(s.owner, '/bar/perf/board', { range: 'week' }), '本周排行').total.amount, NEGRONI)
  const out = ok(await get(s.owner, '/bar/output/board', { range: 'week' }), '本周出品')
  assert.deepEqual([out.fromDate, out.toDate, out.quantity], [M, M, 1])
  await closeShift(s)

  // 二、上上个月最后一天一单、上个月 1 号一单：营业日是 1 号的那一班开着时，"本月"只有 1 号那一单
  const F = firstOfMonth(addDays(firstOfMonth(T), -1))
  const E = addDays(F, -1)
  await openShiftOn(s, E)
  await sale(s, s.p.gt, 1, GT)
  await closeShift(s)
  await openShiftOn(s, F)
  await sale(s, s.p.negroni, 1, NEGRONI)
  boss = ok(await get(s.owner, '/bar/work/boss'), '老板工作台')
  assert.deepEqual([boss.bizDate, boss.today, boss.month], [F, NEGRONI, NEGRONI], '上个月最后一天那一单不在本月')
  assert.equal(boss.week, weekday(F) === 1 ? NEGRONI : GT + NEGRONI, '1 号不是周一的话，前一天也在本周里')
  const pm = ok(await get(s.owner, '/bar/perf/month'), '本月提成表')
  assert.deepEqual([pm.month, pm.fromDate, pm.toDate, pm.total.amount], [F.slice(0, 7), F, F, NEGRONI])
  await closeShift(s)
})
