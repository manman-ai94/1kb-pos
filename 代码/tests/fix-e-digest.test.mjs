// 整改 E 每日小结的测试（方案 3.0.11 的六处）。重点：每句话里的数，跟记账页、交班单、出品、老板工作台是同一个数。
// ① 支出那句后面接本月累计（等于记账页本月的结余），写明"单看一天不准，以月累计为准"；以前的日子写"当月累计"。
//    累计跟这一天一模一样（1 号、这个月前面什么都没有）时不接那半句（同一个数不说两遍），monthBalance 照填。
// ② 比上周：看今天只比到这个钟点（"比上周同一天这个时候"，跟工作台"较上周"同一个数）；看以前的日子整天比整天。
// ③ "平时一天"按记账天数平均：记了 10 天按 10 天，记满 30 天以上按 30 天。
// ④ 让利：打折、减免、抹零、优惠里有数的几样合成一个数，等于交班单那四格之和；团购优惠单独一个分句。
//    反结账冲回前些天的（这一天是负的那几样）另起一个分句"反结账冲回……"，不列进前面那一串，也不跟它相抵。
// ⑤ 没结的单（收尾时从"桌"改成"单"）：跟交班单"未结"同一个口径（刚开台、没点酒的不算），开着班现算；关店以后取交班时存下的，之后结了也不变；
//    有这一句也算有营业记录。
// ⑥ 出品那句写"全店送了 K 份"，含按优惠送的。⑦ 只能看营业数的人没有账的那两句；"谁卖得最多"不算客人自助。
// 上周、以前的日子不能真等：用 sql() 改测试自己建的店的收款、结清记录、班次的营业日。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules, sql, rid, wipe, addGroupon, payGroupon, setShiftBizDate, setOrderedByNull, currentShiftId, bizToday, addDays } from './lib.mjs'

let ctx, A, L, W, C, P, R, M
const s = {}
const CASH = 3
const MEITUAN = 1, VOUCHER = 2
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const digest = async (who, date) => ok(await get(who, '/bar/digest/get', date ? { date } : {}), '取小结')
const summary = async (who, month) => ok(await get(who, '/bar/ledger/summary', month ? { month } : {}), '取记账页')
const report = async (who) => ok(await get(who, '/bar/shift/current'), '取进行中的班').report
const rows = async (who, orderId) => ok(await get(who, '/bar/order/get', { id: orderId }), '取订单').batches.flatMap((b) => b.items)
const pay = (who, orderId, amount) => post(who, '/bar/pay/pay', { orderId, method: CASH, amount, requestId: rid() })

// 日子：今天的营业日 T（测试里自动开的班也是这一天）
const T = bizToday()
const M0 = T.slice(0, 7)
const pad = (n) => String(n).padStart(2, '0')
const HOUR = 3600 * 1000, DAY = 24 * HOUR
// 某一刻的本机时间，写成 2026-11-29 21:30:00（后端用的是同一台电脑的钟点）
const stamp = (ms) => { const d = new Date(ms); return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}` }
// 跟后端一样的写法：整数不带小数，带千位的逗号
const yuan = (fen) => { const v = Math.abs(fen); const whole = Math.floor(v / 100).toLocaleString('en-US'); return (fen < 0 ? '−' : '') + (v % 100 === 0 ? whole : `${whole}.${pad(v % 100)}`) }
const left = (b) => (b >= 0 ? `净剩 ${yuan(b)} 元` : `亏 ${yuan(-b)} 元`)
const RENT = 3000000

// 给一家店建好区域、12 张桌、几款酒，回 { tables, next, p }：next 是下一张空桌，p 是几款酒的编号
async function setup(shop) {
  const areaId = ok(await post(shop, '/bar/area/create', { name: '大厅' }), '建区域')
  const tables = ok(await post(shop, '/bar/table/batch-create', { areaId, prefix: 'A', start: 1, count: 12, seats: 4 }), '建桌台')
  const cat = ok(await post(shop, '/bar/category/create', { name: '酒水' }), '建分类')
  const mk = async (name, price) => ok(await post(shop, '/bar/product/create', { categoryId: cat, name, price }), '建商品')
  return {
    tables,
    next: 0,
    p: { gt: await mk('金汤力', 6800), mojito: await mk('莫吉托', 6200), negroni: await mk('尼格罗尼', 7800), odd: await mk('零头酒', 6850), ten: await mk('十元小食', 1000) }
  }
}

// 开下一张空桌、点几样（lines 是 [[酒, 几份], ...]，空的就是只开台），回订单编号
async function order(who, st, lines) {
  const id = ok(await post(who, '/bar/order/open', { tableId: st.tables[st.next++], guests: 2, staffId: who.userId }), '开台')
  if (lines.length) {
    ok(await post(who, '/bar/order/place', { orderId: id, items: lines.map(([productId, quantity]) => ({ productId, quantity })) }), '点单')
  }
  return id
}

// 把一张单的收款、结清记录挪到别的营业日（收款的到账时间也改）。只改测试自己建的店，先确认真有这几行
function moveSale(shop, orderId, paymentId, bizDate, paidAt) {
  const tenant = Number(shop.tenantId)
  const [payments, settles] = sql(`select count(*) from bar_payment where id = ${Number(paymentId)} and order_id = ${Number(orderId)} and tenant_id = ${tenant};
    select count(*) from bar_order_settle where order_id = ${Number(orderId)} and tenant_id = ${tenant};`)
  assert.deepEqual([payments, settles], ['1', '1'], `这家店里没有这张单的收款或结清记录：${orderId}`)
  sql(`update bar_payment set biz_date = '${bizDate}', paid_at = '${paidAt}' where id = ${Number(paymentId)} and tenant_id = ${tenant};
    update bar_order_settle set biz_date = '${bizDate}' where order_id = ${Number(orderId)} and tenant_id = ${tenant};`)
}

before(async () => {
  ctx = await createShops(['A', 'L', 'W', 'C', 'P', 'R', 'M'], '小结整改测试')
  ;({ A, L, W, C, P, R, M } = ctx.shops)
  s.A = await setup(A)
  s.L = await setup(L)
  s.W = await setup(W)
  s.C = await setup(C)
  s.P = await setup(P)
  s.R = await setup(R)
})
after(async () => { await ctx.cleanup() })

test('① 支出那句后面接本月累计，等于记账页本月的结余；翻到以前的日子写"当月累计"', async () => {
  await setModules(ctx.root, L, ['digest', 'ledger'])
  ok(await post(L, '/bar/ledger/fixed-save', { month: M0, rent: RENT, salary: 0, utility: 0, other: 0 }), '填房租 3 万')
  const o = await order(L, s.L, [[s.L.p.gt, 2]])
  ok(await pay(L, o, 13600), '收 136：第一笔收款在今天，房租从今天摊起')
  ok(await post(L, '/bar/ledger/expense-add', { amount: 152000, category: 1, note: '酒水进货' }), '今天进货 1520')
  const Y = addDays(T, -1)
  ok(await post(L, '/bar/ledger/expense-add', { amount: 20000, category: 2, note: '冰块', date: Y }), '补记昨天的冰块 200')
  const sum = await summary(L)
  const day = sum.today
  assert.ok(day.fixed > 0 && day.expense === day.fixed + 152000, '今天摊了房租')
  let d = await digest(L, T)
  assert.deepEqual([d.income, d.expense, d.balance, d.monthBalance], [13600, day.expense, day.balance, sum.balance], '几个数跟记账页一样')
  // 昨天跟今天同一个月：本月累计里多了昨天那笔冰块，跟今天不一样，接上累计那半句。
  // 今天是 1 号：本月累计就是今天这一天，同一个数不说两遍，不接（monthBalance 照填）
  const firstDay = Y.slice(0, 7) !== M0
  assert.equal(sum.balance === day.balance, firstDay, '只有 1 号本月累计才跟今天一样')
  const tail = firstDay ? '' : `；本月累计${left(sum.balance)}，单看一天不准，以月累计为准`
  assert.equal(d.lines[1], `花了 ${yuan(day.expense)} 元（其中摊到这一天的房租工资水电 ${yuan(day.fixed)} 元），这一天${left(day.balance)}${tail}。`)
  assert.ok(!d.lines.some((l) => l.includes('比平时高')), `记账还不满一个星期，不跟平时比：${d.lines.join(' / ')}`)
  // 昨天：房租还没开始摊（第一笔收款在今天），只有补记的冰块。当月累计 = 昨天那个月 1 号到昨天，跟记账页对得上
  // （昨天跟今天同一个月：本月的结余减掉今天的；今天是 1 号：就是上个月整月的）
  const month = Y.slice(0, 7) === M0 ? sum.balance - day.balance : (await summary(L, Y.slice(0, 7))).balance
  assert.equal(month, -20000, '那个月到昨天只有这一笔冰块')
  d = await digest(L, Y)
  assert.deepEqual([d.today, d.hasData, d.expense, d.balance, d.monthBalance], [false, true, 20000, -20000, month])
  assert.deepEqual(d.lines, ['收了 0 元。', '花了 200 元，这一天亏 200 元。'], '那个月到昨天就这一笔，累计跟这一天一样：不说两遍')
})

test('① 以前的日子：那个月前面还有开销，写"当月累计"；累计跟这一天一样的那天不写（同一个数不说两遍）', async () => {
  await setModules(ctx.root, M, ['digest', 'ledger'])
  // 挑一个以前的日子 D，前一天 D−1 跟它同一个月：今天是 3 号以后用昨天；今天是 1 号、2 号用 3 天前（上个月月底那几天）
  const D = Number(T.slice(8)) >= 3 ? addDays(T, -1) : addDays(T, -3)
  const E = addDays(D, -1)
  assert.equal(E.slice(0, 7), D.slice(0, 7), '两天在同一个月')
  ok(await post(M, '/bar/ledger/expense-add', { amount: 10000, category: 4, note: '修门锁', date: E }), '补记那天前一天的 100')
  ok(await post(M, '/bar/ledger/expense-add', { amount: 5000, category: 2, note: '冰块', date: D }), '补记那天的 50')
  // 还没收过钱：不摊房租，那个月到 D 就是这两笔
  let d = await digest(M, D)
  assert.deepEqual([d.today, d.expense, d.balance, d.monthBalance], [false, 5000, -5000, -15000])
  assert.deepEqual(d.lines, ['收了 0 元。', '花了 50 元，这一天亏 50 元；当月累计亏 150 元，单看一天不准，以月累计为准。'])
  // 前一天：那个月到这一天只有它自己那一笔，累计跟这一天一样
  d = await digest(M, E)
  assert.deepEqual([d.expense, d.balance, d.monthBalance], [10000, -10000, -10000])
  assert.deepEqual(d.lines, ['收了 0 元。', '花了 100 元，这一天亏 100 元。'])
})

test('② 比上周：看今天只拿上周同一天、到这个钟点为止收的钱比，写"这个时候"；看以前的日子整天比整天', async () => {
  await setModules(ctx.root, W, ['digest'])
  // 四张单各收一笔现金：100 元留在今天；60 元挪到上周同一天、比这个钟点早 2 小时；40 元也挪到上周同一天、比这个钟点晚 2 小时；
  // 50 元挪到两周前那天、比这个钟点晚 2 小时
  const sold = []
  for (const n of [10, 6, 4, 5]) {
    const id = await order(W, s.W, [[s.W.p.ten, n]])
    sold.push({ id, payment: ok(await pay(W, id, n * 1000), '收现金') })
  }
  const lw = addDays(T, -7), lw2 = addDays(T, -14)
  const now = Date.now()
  moveSale(W, sold[1].id, sold[1].payment, lw, stamp(now - 7 * DAY - 2 * HOUR))
  moveSale(W, sold[2].id, sold[2].payment, lw, stamp(now - 7 * DAY + 2 * HOUR))
  moveSale(W, sold[3].id, sold[3].payment, lw2, stamp(now - 14 * DAY + 2 * HOUR))
  const boss = ok(await get(W, '/bar/work/boss'), '老板工作台')
  assert.deepEqual([boss.today, boss.lastWeekSameTime], [10000, 6000], '工作台"较上周"只算到这个钟点：60')
  // 今天 100 比上周这个时候的 60 多 67%（要是拿上周整天的 100 比，就一样多、不比了）
  let d = await digest(W, T)
  assert.equal(d.lines[0], '收了 100 元，结了 1 单，平均一单 100 元，比上周同一天这个时候多 67%。')
  // 上周那天（以前的日子）：整天 100 比两周前整天的 50
  d = await digest(W, lw)
  assert.equal(d.lines[0], '收了 100 元，结了 2 单，平均一单 50 元，比上周同一天多 100%。')
})

test('③ "平时一天"按记账天数平均：从开始记账那天算，不满 30 天按实际天数，记满了按 30 天', async () => {
  // 接着 ① 那家店：今天进货 1520，昨天冰块 200。再补记 10 天前、5 天前两笔进货，记账从 10 天前开始
  ok(await post(L, '/bar/ledger/expense-add', { amount: 30000, category: 1, date: addDays(T, -10) }), '补记 10 天前进货 300')
  ok(await post(L, '/bar/ledger/expense-add', { amount: 20000, category: 1, date: addDays(T, -5) }), '补记 5 天前进货 200')
  let d = await digest(L, T)
  assert.equal(d.lines[2], '进货花了 1,520 元，比平时高（近 10 天平均每天 50 元）。', '这 10 天进货 500，平均每天 50')
  // 再补记 40 天前的一笔：记账满 30 天了，按这一天之前 30 天平均（40 天前那笔不在里面）：500 ÷ 30 = 16.66
  ok(await post(L, '/bar/ledger/expense-add', { amount: 10000, category: 4, date: addDays(T, -40) }), '补记 40 天前的一笔其他开销')
  d = await digest(L, T)
  assert.equal(d.lines[2], '进货花了 1,520 元，比平时高（近 30 天平均每天 16.66 元）。')
})

test('④ 让利：打折、减免、抹零、优惠里有数的几样合成一个数，等于交班单四格之和；只有一样写那一样；团购优惠单独一个分句', async () => {
  await setModules(ctx.root, A, ['digest'])
  const cells = (r) => r.rateAmount + r.reduceAmount + r.wipeAmount + r.promoAmount
  // 没让利的单：不写
  let o = await order(A, s.A, [[s.A.p.gt, 1]])
  ok(await pay(A, o, 6800), '收齐')
  let d = await digest(A, T)
  assert.deepEqual([d.offAmount, d.grouponOff, d.lines], [0, 0, ['收了 68 元，结了 1 单，平均一单 68 元。']])
  // 只有抹零：68.50 抹成 68
  o = await order(A, s.A, [[s.A.p.odd, 1]])
  ok(await wipe(A, o, true), '抹零')
  ok(await pay(A, o, 6800), '收齐')
  d = await digest(A, T)
  assert.ok(d.lines.includes('抹零 0.50 元。'), d.lines.join(' / '))
  // 一单 9 折：136 让 13.60
  o = await order(A, s.A, [[s.A.p.gt, 2]])
  ok(await post(A, '/bar/pay/discount', { orderId: o, discountRate: 90, reduceAmount: 0 }), '打 9 折')
  ok(await pay(A, o, 12240), '收齐')
  d = await digest(A, T)
  let r = await report(A)
  assert.deepEqual([d.offAmount, cells(r)], [1410, 1410], '跟交班单打折、减免、抹零、优惠四格加起来一样')
  assert.ok(d.lines.includes('打折、抹零共 14.10 元。'), d.lines.join(' / '))
  // 开通预设优惠，用一条"熟客 8 折"：几样里多了"优惠"，跟交班单"优惠"那一格一个数
  await setModules(ctx.root, A, ['promo'])
  const promo = ok(await post(A, '/bar/promo/create', { name: '熟客 8 折', type: 1, rate: 80 }), '建优惠')
  o = await order(A, s.A, [[s.A.p.gt, 1]])
  ok(await post(A, '/bar/promo/apply', { orderId: o, promoId: promo }), '用熟客 8 折')
  ok(await pay(A, o, 5440), '收齐')
  d = await digest(A, T)
  r = await report(A)
  assert.deepEqual([d.offAmount, cells(r), r.promoAmount], [2770, 2770, 1360])
  assert.ok(d.lines.includes('打折、抹零、优惠共 27.70 元。'), d.lines.join(' / '))
  // 一张"58 代 100"：团购优惠 42 元单独一个分句，不并进上面的合计；跟交班单"团购优惠"那一格一个数
  const voucher = await addGroupon(A, { platform: MEITUAN, type: VOUCHER, name: '58 代 100', price: 5800, face: 10000 })
  o = await order(A, s.A, [[s.A.p.gt, 2]])
  ok(await payGroupon(A, { orderId: o, type: VOUCHER, grouponId: voucher, count: 1 }), '记一张代金券')
  ok(await pay(A, o, 3600), '单点还差的 36 收现金')
  d = await digest(A, T)
  r = await report(A)
  assert.deepEqual([d.offAmount, d.grouponOff, r.grouponOffAmount], [2770, 4200, 4200])
  assert.ok(d.lines.includes('打折、抹零、优惠共 27.70 元，团购优惠 42 元。'), d.lines.join(' / '))
})

test('④ 反结账冲回前一天给的：这一天是负的那几样另起一个分句"反结账冲回……"，不列进前面那一串、也不跟这一天给的相抵；四样正负相加还是等于交班单四格之和', async () => {
  await setModules(ctx.root, R, ['digest'])
  const Y = addDays(T, -1)
  const cells = (r) => r.rateAmount + r.reduceAmount + r.wipeAmount + r.promoAmount
  // 昨晚的班（营业日挪到昨天）：一单 9 折（136 让 13.60），一单抹零（68.50 抹成 68）
  const s1 = ok(await post(R, '/bar/shift/open', {}), '开班')
  setShiftBizDate(R, s1, Y)
  const a1 = await order(R, s.R, [[s.R.p.gt, 2]])
  ok(await post(R, '/bar/pay/discount', { orderId: a1, discountRate: 90, reduceAmount: 0 }), '打 9 折')
  ok(await pay(R, a1, 12240), '收齐')
  const a2 = await order(R, s.R, [[s.R.p.odd, 1]])
  ok(await wipe(R, a2, true), '抹零')
  ok(await pay(R, a2, 6800), '收齐')
  ok(await post(R, '/bar/shift/close', { shiftId: s1, cashCounted: 19040 }), '交班')
  let d = await digest(R, Y)
  const r1 = ok(await get(R, '/bar/shift/get', { id: s1 }), '昨晚那一班').report
  assert.deepEqual([d.offAmount, cells(r1)], [1410, 1410])
  assert.ok(d.lines.includes('打折、抹零共 14.10 元。'), d.lines.join(' / '))
  // 今天：反结账昨天那单 9 折、取消打折、补收 13.60（这一天打折是 −13.60）；另一单抹零 0.50
  ok(await post(R, '/bar/order/reopen', { orderId: a1 }), '反结账')
  ok(await post(R, '/bar/pay/discount', { orderId: a1, discountRate: 100, reduceAmount: 0 }), '取消打折')
  ok(await pay(R, a1, 1360), '补收')
  const a3 = await order(R, s.R, [[s.R.p.odd, 1]])
  ok(await wipe(R, a3, true), '抹零')
  ok(await pay(R, a3, 6800), '收齐')
  d = await digest(R, T)
  const r2 = await report(R)
  assert.deepEqual([r2.rateAmount, r2.wipeAmount], [-1360, 50], '交班单：打折 −13.60，抹零 0.50')
  assert.deepEqual([d.offAmount, cells(r2)], [-1310, -1310], '四样正负相加跟交班单四格之和一样（是负的）')
  // 原来的写法：合计不大于 0 整句不写，这一天抹的零一个字都不提；名单里还会把冲回的"打折"列进去
  assert.ok(d.lines.includes('抹零 0.50 元，反结账冲回打折 13.60 元。'), d.lines.join(' / '))
  assert.ok(!d.lines.some((l) => l.includes('打折、抹零')), '冲回的打折不列进给出去的那一串')
  assert.equal(d.hasData, true)
})

test('⑤ 没结的单：开着班现算，刚开台没点酒的不算；交班后那天写"关店时"，之后结了也不变；有这一句也算有营业记录', async () => {
  await setModules(ctx.root, C, ['digest'])
  const hang = await order(C, s.C, [[s.C.p.gt, 1]])
  await order(C, s.C, [])
  let d = await digest(C, T)
  assert.deepEqual([d.hasData, d.unpaidCount, d.unpaidAmount, d.unpaidAtClose], [true, 1, 6800, false])
  assert.deepEqual(d.lines, ['收了 0 元。', '还有 1 单没结，共 68 元。'], '一晚上只开了台、都挂着，也算有营业')
  const r = await report(C)
  assert.deepEqual([r.unpaidCount, r.unpaidAmount], [1, 6800], '跟交班单的"未结"一样')
  // 交班（那桌还挂着），把交了的那一班挪到昨天：看昨天的，是交班时存下的
  const shiftId = await currentShiftId(C)
  ok(await post(C, '/bar/shift/close', { shiftId, cashCounted: 0 }), '交班')
  const Y = addDays(T, -1)
  setShiftBizDate(C, shiftId, Y)
  d = await digest(C, Y)
  assert.deepEqual([d.hasData, d.unpaidCount, d.unpaidAmount, d.unpaidAtClose], [true, 1, 6800, true])
  assert.deepEqual(d.lines, ['收了 0 元。', '关店时还有 1 单没结，共 68 元。'])
  // 第二天把那桌结了（自动开一班，算今天）：昨天那句照旧
  ok(await pay(C, hang, 6800), '结了')
  d = await digest(C, Y)
  assert.equal(d.lines[1], '关店时还有 1 单没结，共 68 元。')
  d = await digest(C, T)
  assert.deepEqual([d.unpaidCount, d.lines], [0, ['收了 68 元，结了 1 单，平均一单 68 元。']], '只剩刚开台的那桌，不算没结')
  // 今天也交了班：关店了给今天的；交班时没有还差钱的单，不写这一句
  ok(await post(C, '/bar/shift/close', { shiftId: await currentShiftId(C), cashCounted: 6800 }), '交班')
  d = await digest(C)
  assert.deepEqual([d.today, d.unpaidCount, d.unpaidAtClose], [true, 0, true])
  assert.ok(!d.lines.some((l) => l.includes('没结')), d.lines.join(' / '))
})

test('⑥ 出品那句写"全店送了 K 份"，K 含按优惠送的，跟出品统计同一个数', async () => {
  // 接着 ④ 那家店（开着预设优惠）
  await setModules(ctx.root, A, ['output'])
  const birthday = ok(await post(A, '/bar/promo/create', { name: '生日赠饮', type: 3, giftProductId: s.A.p.mojito }), '建送酒的优惠')
  const o = await order(A, s.A, [[s.A.p.gt, 3], [s.A.p.mojito, 1]])
  const gt = (await rows(A, o)).find((x) => x.productId === s.A.p.gt)
  ok(await post(A, '/bar/order/gift-item', { itemId: gt.id, quantity: 1, reason: '熟客' }), '手动送一杯金汤力')
  ok(await post(A, '/bar/promo/apply', { orderId: o, promoId: birthday }), '生日赠饮送一杯莫吉托')
  const board = ok(await get(A, '/bar/output/board'), '出品统计')
  assert.deepEqual([board.giftQuantity, board.promoGiftQuantity], [2, 1], '手动送的 1 份加按优惠送的 1 份')
  const d = await digest(A, T)
  const top = board.products[0]
  assert.ok(d.lines.includes(`出了 ${board.quantity} 份，${top.name}最多（${top.quantity} 份），全店送了 2 份。`), d.lines.join(' / '))
})

test('⑦ 只能看营业数的人：没有账的那两句，支出、结余、本月累计是空；"谁卖得最多"不算客人自助', async () => {
  await setModules(ctx.root, P, ['digest', 'ledger', 'perf'])
  const zhou = await addStaff(P, '小周', {})
  const jie = await addStaff(P, '阿杰', {})
  const lead = await addStaff(P, '店长', { canSeeSales: true })
  ok(await post(P, '/bar/ledger/expense-add', { amount: 5000, category: 2, note: '冰块' }), '记一笔冰块')
  // 客人自己扫码点的两杯尼格罗尼（156）比谁都多；小周一杯金汤力（68）
  const self = await order(P, s.P, [[s.P.p.negroni, 2]])
  setOrderedByNull(P, (await rows(P, self))[0].id)
  ok(await pay(P, self, 15600), '收齐')
  const z = await order(zhou, s.P, [[s.P.p.gt, 1]])
  ok(await pay(P, z, 6800), '收齐')
  let d = await digest(lead, T)
  assert.ok(!d.lines.some((l) => l.includes('卖得最多')), `除了客人自助只有小周一个人，没得比：${d.lines.join(' / ')}`)
  const j = await order(jie, s.P, [[s.P.p.mojito, 1]])
  ok(await pay(P, j, 6200), '收齐')
  d = await digest(lead, T)
  assert.ok(d.lines.includes('小周卖得最多，68 元。'), d.lines.join(' / '))
  assert.ok(!d.lines.some((l) => l.includes('客人自助')))
  assert.ok(!d.lines.some((l) => l.includes('花了') || l.includes('累计')), `没有账的那两句：${d.lines.join(' / ')}`)
  assert.deepEqual([d.income, d.expense, d.balance, d.monthBalance], [28600, null, null, null])
  // 店主看得到账的那两句，本月累计跟记账页一样
  const boss = await digest(P, T)
  const sum = await summary(P)
  assert.deepEqual([boss.expense, boss.balance, boss.monthBalance], [sum.today.expense, sum.today.balance, sum.balance])
  assert.ok(boss.lines.includes('小周卖得最多，68 元。'), boss.lines.join(' / '))
  // 这家测试店今天才开始用：本月累计跟今天一样，不说两遍（monthBalance 照填）
  assert.ok(boss.lines.includes('花了 50 元，这一天净剩 236 元。'), boss.lines.join(' / '))
})
