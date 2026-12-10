// 整改 E 记账的测试。重点：
// ① 第一个月从第一笔收款那天的营业日摊起，只摊剩下那些天的份；还没收过钱的店不摊、不提醒；开始用之前的月份不能填。
// ② 没填的月份沿用最近一次填的；③ 能提前填下个月；④ 今日结余带上今天摊的固定开销（跟 ① 一起测）。
// ⑤ "今天记的"按动手那天；删了不真删、划线留痕；记的人只能删自己今天动手记的，别人记的只有店主能删。
// ⑥ 现金支出只记在交班那边一份，记账按类别并进来；能不能删照交班的规矩；关掉记账交班照常。
// ⑦ 手续费按本月累计取差额，每天加起来正好等于整月。⑧ 同一个操作编号只记一笔。⑨ 别家店碰不到。
// 营业日、第一笔收款不能真等：用 setFirstPayDate、sql() 改测试自己建的店。今天是 1 号、2 号时，要用上个月的日子的地方改用上个月。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules, rid, sql, bizToday, addDays, setFirstPayDate, currentShiftId, setShiftBizDate } from './lib.mjs'

let ctx, A, V, E, F, B, jie, zhou, lead
const t = {}
const p = {}
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what) => assert.notEqual(r.code, 0, what)
const failWith = (r, code, what) => assert.equal(r.code, code, `${what}：应该报 ${code}，实际是 ${r.code} ${r.msg}`)
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const summary = async (who, month) => ok(await get(who, '/bar/ledger/summary', month ? { month } : {}), '取这个月的账')
const entries = async (who, month) => ok(await get(who, '/bar/ledger/entries', month ? { month } : {}), '取每一笔')
const mine = async (who) => ok(await get(who, '/bar/ledger/expense-mine'), '取今天记的')
const fixedOf = async (who, month) => ok(await get(who, '/bar/ledger/fixed', { month }), '取固定开销')
const saveFixed = (who, month, rent, salary = 0, utility = 0, other = 0) => post(who, '/bar/ledger/fixed-save', { month, rent, salary, utility, other })
const add = (who, body) => post(who, '/bar/ledger/expense-add', { amount: 10000, category: 1, ...body })
const del = (who, id) => post(who, '/bar/ledger/expense-delete', { id })
const cats = (part) => Object.fromEntries(part.categories.map((c) => [c.key, [c.amount, c.count]]))

const LEDGER_MONTH_INVALID = 1100014000, LEDGER_EXPENSE_NOT_EXISTS = 1100014004, LEDGER_EXPENSE_NOT_YOURS = 1100014005
const LEDGER_MONTH_BEFORE_START = 1100014007, LEDGER_EXPENSE_REMOVED = 1100014008
const REQUEST_ID_REUSED = 1100017001, SHIFT_NOT_OPEN = 1100008001, MODULE_OFF = 1100009000
const WECHAT = 1, ALIPAY = 2, CASH = 3

// 日子：今天的营业日 T（没开班时是现在往前推 6 小时的日期；测试里自动开的班也是这一天）
const pad = (n) => String(n).padStart(2, '0')
const T = bizToday()
const D = Number(T.slice(8))
const monthOf = (offset) => { const [y, m] = T.split('-').map(Number); const d = new Date(y, m - 1 + offset, 1); return `${d.getFullYear()}-${pad(d.getMonth() + 1)}` }
const daysIn = (month) => { const [y, m] = month.split('-').map(Number); return new Date(y, m, 0).getDate() }
const M0 = monthOf(0), LM = monthOf(-1), M2 = monthOf(-2)
const DAYS = daysIn(M0), LDAYS = daysIn(LM)
// 固定开销摊到这个月第 d 天为止一共多少；第 d 天这一天摊多少（跟后端同一个算法：舍掉零头，两头一减）
const upTo = (total, d, days = DAYS) => Math.floor((total * d) / days)
const share = (total, d, days = DAYS) => upTo(total, d, days) - upTo(total, d - 1, days)
const RENT = 3000000, SALARY = 3600000 // 房租 3 万、工资 3.6 万
const sumOf = (list) => list.reduce((a, b) => a + b, 0)

// 开一张台、点几份、店主收齐。返回订单编号
async function sale(shop, tableId, productId, quantity, payments) {
  const id = ok(await post(shop, '/bar/order/open', { tableId, guests: 2 }), '开台')
  ok(await post(shop, '/bar/order/place', { orderId: id, items: [{ productId, quantity }] }), '点单')
  const ids = []
  for (const [method, amount] of payments) {
    const pid = ok(await post(shop, '/bar/pay/pay', { orderId: id, method, amount }), '收款')
    if (method !== CASH) ok(await post(shop, '/bar/pay/fake-confirm', { id: pid, method }), '客人扫码付了')
    ids.push(pid)
  }
  return { id, payments: ids }
}

// 给一家店建好区域、桌台、一款酒
async function setup(shop, price = 6800) {
  const areaId = ok(await post(shop, '/bar/area/create', { name: '大厅' }), '建区域')
  const tables = ok(await post(shop, '/bar/table/batch-create', { areaId, prefix: 'A', start: 1, count: 4, seats: 4 }), '建桌台')
  const cat = ok(await post(shop, '/bar/category/create', { name: '酒水' }), '建分类')
  const product = ok(await post(shop, '/bar/product/create', { categoryId: cat, name: '金汤力', price }), '建商品')
  return { tables, product }
}

before(async () => {
  ctx = await createShops(['A', 'V', 'E', 'F', 'B'], '记账整改测试')
  ;({ A, V, E, F, B } = ctx.shops)
  t.A = await setup(A)
  t.V = await setup(V)
  t.F = await setup(F, 15000)
  for (const shop of [A, V, E, B]) await setModules(ctx.root, shop, ['ledger'])
  await setModules(ctx.root, F, ['ledger', 'digest'])
  jie = await addStaff(E, '阿杰', {})
  zhou = await addStaff(E, '小周', {})
  lead = await addStaff(E, '店长', { canSeeSales: true, canSeeBooks: true })
  p.boss = ok(await get(E, '/bar/shop/me'), '店主是谁').nickname
})
after(async () => { await ctx.cleanup() })

test('①④ 第一个月：还没收过钱不摊、不提醒、不能填以前的；今天收第一笔只摊今天（今日结余含今天摊的）；开始那天挪到上个月 15 号，上个月从 15 号摊、本月全摊；再往前不能填', async () => {
  // 还一笔钱都没收过：哪个月都不摊、不提醒；本月能先填，上个月不让填（查也不行）
  let s = await summary(A)
  assert.deepEqual([s.startDate, s.firstMonth, s.beforeStart, s.needFixed, s.daysCounted, s.fixed], [null, false, true, false, 0, 0])
  ok(await saveFixed(A, M0, RENT, SALARY), '开业前先把本月的房租工资填好')
  s = await summary(A)
  assert.deepEqual([s.fixedFilled, s.fixedFrom, s.needFixed, s.beforeStart, s.daysCounted], [true, null, false, true, 0])
  assert.deepEqual([s.expense, s.fixed, s.today.expense, s.today.fixed, s.categories.length], [0, 0, 0, 0, 0], '填了也不摊')
  let r = await saveFixed(A, LM, RENT)
  failWith(r, LEDGER_MONTH_BEFORE_START, '还没收过钱，上个月不让填')
  assert.equal(r.msg, '本月之前还没开始用，不用填')
  failWith(await get(A, '/bar/ledger/fixed', { month: LM }), LEDGER_MONTH_BEFORE_START, '能查的月份同能填的')
  ok(await saveFixed(A, monthOf(1), RENT, SALARY), '下个月也能先填')
  ok(await saveFixed(A, M0, RENT, SALARY), '本月再存一遍也没事')

  // ④ 今天收第一笔：从今天摊起，本月只摊今天一天；今日结余带上今天摊的
  await sale(A, t.A.tables[0], t.A.product, 1, [[CASH, 6800]])
  s = await summary(A)
  const today = share(RENT, D) + share(SALARY, D)
  assert.deepEqual([s.startDate, s.firstMonth, s.beforeStart, s.needFixed, s.daysCounted], [T, true, false, false, 1])
  assert.deepEqual([s.fixed, s.expense, s.income, s.balance], [today, today, 6800, 6800 - today])
  assert.deepEqual([cats(s).rent, cats(s).salary], [[share(RENT, D), 0], [share(SALARY, D), 0]], '开始那天摊的跟别的日子一样多')
  assert.deepEqual([s.today.fixed, s.today.expense, s.today.income, s.today.balance], [today, today, 6800, 6800 - today], '今日结余里含今天摊的固定开销')

  // 第一笔收款挪到本月 1 号：跟原来"从 1 号摊"的算法一样
  setFirstPayDate(A, `${M0}-01`)
  s = await summary(A)
  assert.deepEqual([s.startDate, s.firstMonth, s.daysCounted], [`${M0}-01`, true, D])
  assert.equal(s.fixed, upTo(RENT, D) + upTo(SALARY, D))
  assert.equal(s.today.fixed, today, '今天摊的不变')

  // 挪到上个月 15 号：上个月只摊 15 号起的那些天（不是把整月挤进去），本月全摊
  setFirstPayDate(A, `${LM}-15`)
  const RENT_L = 3100001, SALARY_L = 1000000
  ok(await saveFixed(A, LM, RENT_L, SALARY_L), '现在能补填上个月的了')
  const ls = await summary(A, LM)
  const lastFixed = RENT_L - upTo(RENT_L, 14, LDAYS) + SALARY_L - upTo(SALARY_L, 14, LDAYS)
  assert.deepEqual([ls.startDate, ls.firstMonth, ls.beforeStart, ls.needFixed, ls.current, ls.today], [`${LM}-15`, true, false, false, false, null])
  assert.deepEqual([ls.days, ls.daysCounted], [LDAYS, LDAYS - 14], '上个月从 15 号摊到月底')
  assert.deepEqual([ls.fixed, ls.expense, ls.income], [lastFixed, lastFixed, 6800])
  // 每天加起来正好是这几天的：15 号那天摊的跟别的日子一样多
  assert.equal(cats(ls).rent[0], sumOf(Array.from({ length: LDAYS - 14 }, (_, i) => share(RENT_L, 15 + i, LDAYS))))
  s = await summary(A)
  assert.deepEqual([s.firstMonth, s.beforeStart, s.daysCounted, s.fixed], [false, false, D, upTo(RENT, D) + upTo(SALARY, D)], '本月全摊')

  // 再往前一个月：开始用之前，不摊、不提醒、不能填
  const os = await summary(A, M2)
  assert.deepEqual([os.beforeStart, os.firstMonth, os.needFixed, os.daysCounted, os.fixed, os.fixedFilled], [true, false, false, 0, 0, false])
  r = await saveFixed(A, M2, RENT)
  failWith(r, LEDGER_MONTH_BEFORE_START, '开始用之前的月份不能填')
  assert.equal(r.msg, `${Number(LM.slice(5))}月15日之前还没开始用，不用填`)
  failWith(await get(A, '/bar/ledger/fixed', { month: M2 }), LEDGER_MONTH_BEFORE_START, '也查不了')
})

test('② 没填的月份沿用最近一次填的（往前找）；沿用着的照样提醒；填过哪怕全是 0 也用自己的', async () => {
  await sale(V, t.V.tables[0], t.V.product, 1, [[CASH, 6800]])
  setFirstPayDate(V, `${M2}-01`)
  const X = { rent: 2000000, salary: 1500000 }, Y = { rent: 2400000, salary: 1800000 }
  ok(await saveFixed(V, M2, X.rent, X.salary), '填两个月前的')
  // 上个月没填：沿用两个月前的，整月都摊
  let ls = await summary(V, LM)
  assert.deepEqual([ls.fixedFilled, ls.fixedFrom, ls.needFixed, ls.beforeStart, ls.daysCounted], [false, M2, true, false, LDAYS])
  assert.equal(ls.fixed, X.rent + X.salary)
  let s = await summary(V)
  assert.deepEqual([s.fixedFilled, s.fixedFrom, s.needFixed, s.firstMonth], [false, M2, true, false], '本月没填，也沿用两个月前的')
  assert.equal(s.fixed, upTo(X.rent, D) + upTo(X.salary, D))
  let f = await fixedOf(V, M0)
  assert.deepEqual([f.filled, f.fromMonth, f.rent, f.salary, f.utility, f.other], [false, M2, X.rent, X.salary, 0, 0], '填写面板带出的也是最近一次填的')
  // 上个月填了：本月改成沿用上个月的
  ok(await saveFixed(V, LM, Y.rent, Y.salary), '补填上个月的')
  ls = await summary(V, LM)
  assert.deepEqual([ls.fixedFilled, ls.fixedFrom, ls.needFixed, ls.fixed], [true, null, false, Y.rent + Y.salary])
  s = await summary(V)
  assert.deepEqual([s.fixedFilled, s.fixedFrom, s.needFixed, s.fixed], [false, LM, true, upTo(Y.rent, D) + upTo(Y.salary, D)])
  f = await fixedOf(V, M0)
  assert.deepEqual([f.filled, f.fromMonth, f.rent], [false, LM, Y.rent])
  // 本月填了全 0：用自己的，不再沿用，也不提醒
  ok(await saveFixed(V, M0, 0, 0), '本月填全 0')
  s = await summary(V)
  assert.deepEqual([s.fixedFilled, s.fixedFrom, s.needFixed, s.fixed, cats(s).rent], [true, null, false, 0, undefined])
  f = await fixedOf(V, M0)
  assert.deepEqual([f.filled, f.fromMonth, f.rent, f.salary], [true, null, 0, 0])
  failWith(await get(V, '/bar/ledger/fixed', { month: monthOf(-3) }), LEDGER_MONTH_BEFORE_START, '开始用之前的月份查不了')
})

test('③ 能提前填下个月：存了以后下个月是填过的，本月的账不变；再往后不让填', async () => {
  const before = await summary(V)
  let f = await fixedOf(V, monthOf(1))
  assert.deepEqual([f.filled, f.fromMonth, f.rent], [false, M0, 0], '下个月还没填，带出本月的（全 0）')
  ok(await saveFixed(V, monthOf(1), 2600000, 1900000, 50000, 0), '提前填下个月')
  f = await fixedOf(V, monthOf(1))
  assert.deepEqual([f.filled, f.fromMonth, f.rent, f.salary, f.utility, f.other], [true, null, 2600000, 1900000, 50000, 0])
  const now = await summary(V)
  assert.deepEqual([now.expense, now.fixed, now.fixedFilled], [before.expense, before.fixed, true], '本月的账不变')
  failWith(await saveFixed(V, monthOf(2), 1), LEDGER_MONTH_INVALID, '最多提前填下个月')
  failWith(await get(V, '/bar/ledger/fixed', { month: monthOf(2) }), LEDGER_MONTH_INVALID, '也查不了')
  failWith(await get(V, '/bar/ledger/summary', { month: monthOf(1) }), LEDGER_MONTH_INVALID, '下个月还没有账可看')
})

test('⑤ "今天记的"按动手那天；删了不真删、划线写谁几点删、不算钱；记的人只删自己今天动手记的，别人记的只有店主能删', async () => {
  const Y1 = addDays(T, -1)
  // 阿杰今天补记一笔"昨天"的：算在昨天，但它是今天动手记的
  const y = ok(await add(jie, { amount: 3000, category: 2, note: '补记昨天的冰块', date: Y1 }), '阿杰补记昨天的')
  const x = ok(await add(jie, { amount: 1000, category: 1, note: '买柠檬' }), '阿杰记今天的')
  const z = ok(await add(zhou, { amount: 2000, category: 4, note: '小周记的' }), '小周记一笔')
  assert.deepEqual(sql(`select record_date, biz_date from bar_ledger_expense where id = ${Number(y)} and tenant_id = ${Number(E.tenantId)}`), [`${T}\t${Y1}`],
    '补记的那笔：记在昨天，动手那天是今天')
  let list = await mine(jie)
  assert.deepEqual(list.map((e) => [e.source, e.id, e.key, e.amount, e.date, e.removed, e.canDelete]),
    [['ledger', x, 'stock', 1000, T, false, true], ['ledger', y, 'fresh', 3000, Y1, false, true]], '晚记的在前；补记成昨天的那笔也在，自己能删')
  assert.ok(list.every((e) => e.spentByName === '阿杰' && e.removedByName == null && e.removedAt == null))
  assert.ok(!(await mine(zhou)).some((e) => e.id === x || e.id === y), '小周看不到阿杰记的')
  // 删：阿杰删不了小周的；能看账和提成的店长也删不了别人的
  failWith(await del(jie, z), LEDGER_EXPENSE_NOT_YOURS, '阿杰删小周记的')
  failWith(await del(lead, z), LEDGER_EXPENSE_NOT_YOURS, '能看账和提成的店长删别人记的')
  ok(await del(jie, y), '阿杰删自己今天补记的那笔')
  failWith(await del(jie, y), LEDGER_EXPENSE_REMOVED, '删过的再删')
  failWith(await del(E, y), LEDGER_EXPENSE_REMOVED, '店主也删不了删过的')
  list = await mine(jie)
  const gone = list.find((e) => e.id === y)
  assert.deepEqual([gone.removed, gone.removedByName, gone.canDelete], [true, '阿杰', false], '删掉的还在"今天记的"里，划线写着谁删的')
  assert.ok(gone.removedAt > 0, '写着几点删的')
  // 记账页：删掉的照列、划线，不算钱
  const yRow = (await entries(E, Y1.slice(0, 7))).find((e) => e.source === 'ledger' && e.id === y)
  assert.deepEqual([yRow.removed, yRow.removedByName, yRow.canDelete, yRow.amount, yRow.date], [true, '阿杰', false, 3000, Y1])
  assert.equal(cats(await summary(E, Y1.slice(0, 7))).fresh, undefined, '删掉的不算钱')
  // 以前动手记的：阿杰删不了，也不在"今天记的"里
  const old = ok(await add(jie, { amount: 500, category: 4, note: '前几天记的' }), '阿杰再记一笔')
  sql(`update bar_ledger_expense set record_date = '${Y1}' where id = ${Number(old)} and tenant_id = ${Number(E.tenantId)}`)
  failWith(await del(jie, old), LEDGER_EXPENSE_NOT_YOURS, '阿杰删以前动手记的')
  assert.ok(!(await mine(jie)).some((e) => e.id === old), '以前动手记的不在"今天记的"里')
  // 记账页上能不能删：店主都能删，店长不能删别人的
  const byLead = Object.fromEntries((await entries(lead)).filter((e) => e.source === 'ledger').map((e) => [e.id, e.canDelete]))
  assert.deepEqual([byLead[x], byLead[z], byLead[old]], [false, false, false])
  const byBoss = Object.fromEntries((await entries(E)).filter((e) => e.source === 'ledger').map((e) => [e.id, e.canDelete]))
  assert.deepEqual([byBoss[x], byBoss[z], byBoss[old]], [true, true, true])
  ok(await del(E, z), '店主删小周记的')
  ok(await del(E, old), '店主删阿杰以前记的')
  const zRow = (await entries(E)).find((e) => e.source === 'ledger' && e.id === z)
  assert.deepEqual([zRow.removed, zRow.removedByName], [true, p.boss])
  const s = await summary(E)
  assert.deepEqual([cats(s).stock, cats(s).other], [[1000, 1], undefined], '只算没删的')
  // 两个请求同时删同一笔：只成功一个，另一个报"这笔已经删过了"，删除人是先删成的那一个
  const w = ok(await add(jie, { amount: 800, category: 3, note: '修水龙头' }), '阿杰再记一笔')
  const both = await Promise.all([del(jie, w), del(E, w)])
  assert.equal(both.filter((r) => r.code === 0).length, 1, '同时删，只成功一个')
  assert.ok(both.some((r) => r.code === LEDGER_EXPENSE_REMOVED), '另一个报"这笔已经删过了"')
  const wRow = (await entries(E)).find((e) => e.source === 'ledger' && e.id === w)
  assert.equal(wRow.removedByName, both[0].code === 0 ? '阿杰' : p.boss, '没被后一个盖掉')
  // 新记的每一笔都写上了"哪天动手记的"
  assert.deepEqual(sql(`select count(*), sum(record_date is null) from bar_ledger_expense where tenant_id = ${Number(E.tenantId)}`), ['5\t0'])
})

test('⑥ 现金支出：记在交班那边一份，记账按类别并进来、标 source=cash；能不能删照交班的规矩；没开班记不了；关掉记账交班照常', async () => {
  ok(await post(zhou, '/bar/shift/open', {}), '小周开班')
  const c = ok(await post(jie, '/bar/shift/expense-add', { amount: 6000, category: 2, note: '钱箱买冰' }), '阿杰从钱箱拿钱买冰')
  let s = await summary(E)
  assert.deepEqual([cats(s).fresh, cats(s.today).fresh, cats(s).cash], [[6000, 1], [6000, 1], undefined], '并进"冰块水果"，没有单独的现金支出一类')
  let row = (await entries(E)).find((e) => e.source === 'cash' && e.id === c)
  assert.deepEqual([row.key, row.amount, row.note, row.spentByName, row.date, row.removed, row.canDelete], ['fresh', 6000, '钱箱买冰', '阿杰', T, false, true])
  assert.equal((await entries(lead)).find((e) => e.source === 'cash' && e.id === c).canDelete, false, '店长不能删别人记的现金支出')
  let jieRow = (await mine(jie)).find((e) => e.source === 'cash' && e.id === c)
  assert.deepEqual([jieRow.key, jieRow.amount, jieRow.canDelete], ['fresh', 6000, true], '记的人的"今天记的"里有这一笔，进行中这一班的自己能删')
  assert.ok(!(await mine(zhou)).some((e) => e.source === 'cash'), '小周没记现金支出')
  // 交了班：记的人删不了了，店主还能删；店主删掉以后记账里划线、不算钱
  ok(await post(E, '/bar/shift/close', { shiftId: await currentShiftId(E), cashCounted: 0 }), '交班')
  jieRow = (await mine(jie)).find((e) => e.source === 'cash' && e.id === c)
  assert.equal(jieRow.canDelete, false, '交了班，记的人删不了')
  fail(await post(jie, '/bar/shift/expense-delete', { id: c }), '交了的班，阿杰删不了')
  assert.equal((await entries(E)).find((e) => e.source === 'cash' && e.id === c).canDelete, true, '店主还能删')
  ok(await post(E, '/bar/shift/expense-delete', { id: c }), '店主删掉')
  row = (await entries(E)).find((e) => e.source === 'cash' && e.id === c)
  assert.deepEqual([row.removed, row.removedByName, row.canDelete], [true, p.boss, false], '删掉的还在列表里，划线写着谁删的')
  assert.ok(row.removedAt > 0)
  s = await summary(E)
  assert.equal(cats(s).fresh, undefined, '删掉的不算钱')
  // 没有进行中的班：现金支出记不了，也不替人开班
  failWith(await post(jie, '/bar/shift/expense-add', { amount: 1000, category: 2 }), SHIFT_NOT_OPEN, '没开班记现金支出')
  assert.equal(await currentShiftId(E), null, '没有开出一班')
  // 关掉记账：交班照常记、交班单照常扣；再开回来，关着时记的也算进来
  await setModules(ctx.root, E, ['ledger'], false)
  failWith(await get(E, '/bar/ledger/summary'), MODULE_OFF, '关了就看不了账')
  ok(await post(jie, '/bar/shift/open', {}), '阿杰开班')
  ok(await post(jie, '/bar/shift/expense-add', { amount: 2500, category: 4, note: '买纸巾' }), '记现金支出')
  assert.equal(ok(await get(E, '/bar/shift/current'), '取这一班').report.cashExpense, 2500, '交班单照常扣')
  await setModules(ctx.root, E, ['ledger'])
  s = await summary(E)
  assert.deepEqual(cats(s).other, [2500, 1], '再开回来，关着时记的现金支出按类别算进来')
})

test('⑦ 手续费按本月累计取差额：收在一天、退在第二天，两天各 +57、−38 分，加起来正好等于整月的 19 分', async () => {
  ok(await post(ctx.root, '/bar/ledger/fee-set', { tenantId: F.tenantId, feeRateBp: 38 }), '平台填 0.38%')
  // 一单 150 元：微信 100、支付宝 50，结清以后把微信那 100 全退了
  const { id, payments: [wx, ali] } = await sale(F, t.F.tables[0], t.F.product, 1, [[WECHAT, 10000], [ALIPAY, 5000]])
  const refund = ok(await post(F, '/bar/pay/refund', { paymentId: wx, amount: 10000, reason: '客人不要了' }), '退微信 100')
  assert.ok(id && refund)
  // 收在 day1、退在 day2（同一个月里；今天是 1 号、2 号时用上个月的最后两天）
  const day1 = D >= 3 ? addDays(T, -2) : `${LM}-${pad(LDAYS - 1)}`
  const day2 = addDays(day1, 1)
  const tid = Number(F.tenantId)
  sql(`update bar_payment set biz_date = '${day1}' where id in (${Number(wx)}, ${Number(ali)}) and tenant_id = ${tid}`)
  sql(`update bar_refund set biz_date = '${day2}' where id = ${Number(refund)} and tenant_id = ${tid}`)
  const fee = (fen) => Math.round((Math.max(fen, 0) * 38) / 10000)
  const dayFee = async (date) => ok(await get(F, '/bar/digest/get', { date }), '取那一天的小结').expense
  const d1 = await dayFee(day1)
  const d2 = await dayFee(day2)
  // day1：F(150) − F(0) = 57；day2：F(50) − F(150) = −38（那天退得多，冲回前一天算的）；整月 F(50) = 19
  assert.deepEqual([d1, d2], [fee(15000) - fee(0), fee(5000) - fee(15000)])
  assert.deepEqual([d1, d2], [57, -38])
  const month = await summary(F, day1.slice(0, 7))
  assert.deepEqual(cats(month).fee, [19, 0], '整月的手续费不会是负的')
  assert.equal(d1 + d2, cats(month).fee[0], '每天加起来正好等于整月')
  assert.equal(month.income, 5000)
})

test('⑧ 同一个操作编号只记一笔；换了金额、换了人、换了日子报"操作编号重复了"；同时发五次也只有一笔；别家店用同一个编号各记各的', async () => {
  const r1 = rid()
  const first = ok(await add(jie, { amount: 2500, category: 1, note: '买柠檬', requestId: r1 }), '记一笔')
  assert.equal(ok(await add(jie, { amount: 2500, category: 1, note: '买柠檬', requestId: r1 }), '网络重试，同一个编号再来一次'), first, '回的是同一笔')
  failWith(await add(jie, { amount: 3500, category: 1, note: '买柠檬', requestId: r1 }), REQUEST_ID_REUSED, '同一个编号换了金额')
  failWith(await add(jie, { amount: 2500, category: 2, note: '买柠檬', requestId: r1 }), REQUEST_ID_REUSED, '换了类别')
  failWith(await add(jie, { amount: 2500, category: 1, note: '买柠檬', date: addDays(T, -1), requestId: r1 }), REQUEST_ID_REUSED, '换了日子')
  failWith(await add(zhou, { amount: 2500, category: 1, note: '买柠檬', requestId: r1 }), REQUEST_ID_REUSED, '别人拿同一个编号')
  const r2 = rid()
  const five = await Promise.all(Array.from({ length: 5 }, () => add(jie, { amount: 1200, category: 2, requestId: r2 })))
  five.forEach((r) => ok(r, '同时发'))
  assert.equal(new Set(five.map((r) => r.data)).size, 1, '五次回的都是同一笔')
  const tid = Number(E.tenantId)
  assert.deepEqual(sql(`select count(*) from bar_ledger_expense where tenant_id = ${tid} and request_id in ('${r1}', '${r2}')`), ['2'], '库里一共只多了两笔')
  const inB = ok(await add(B, { amount: 2500, category: 1, note: '买柠檬', requestId: r1 }), 'B 店用同一个编号')
  assert.notEqual(inB, first)
  t.first = first
})

test('⑨ 别家店：B 店删不了 A 店的开销，看不到 A 店"今天记的"和每一笔', async () => {
  failWith(await del(B, t.first), LEDGER_EXPENSE_NOT_EXISTS, 'B 店删 E 店的零散开销')
  const bMine = await mine(B)
  assert.deepEqual(bMine.map((e) => [e.source, e.amount, e.note]), [['ledger', 2500, '买柠檬']], 'B 店"今天记的"只有自己记的那一笔')
  assert.ok(!bMine.some((e) => e.id === t.first))
  const bAll = await entries(B)
  assert.deepEqual(bAll.map((e) => e.source + e.id), bMine.map((e) => e.source + e.id), 'B 店的每一笔里也只有自己的')
  const b = await summary(B)
  assert.deepEqual([b.startDate, b.fixedFilled, b.needFixed, b.beforeStart], [null, false, false, true], 'B 店没收过钱，开始那天各算各的')
})

test('⑧ 记今天的那一笔：回包丢了、营业日换了天（交了班）再点，还是同一次，不多记一笔；带上那一天再点也认得出，换成别的日子报"重复了"', async () => {
  const tid = Number(E.tenantId)
  const Y1 = addDays(T, -1)
  const open = await currentShiftId(E)
  if (open) ok(await post(E, '/bar/shift/close', { shiftId: open, cashCounted: 0 }), '交掉开着的那一班')
  // 开一班，营业日挪到昨天（像昨晚开的班、过了半夜还没交）；记一笔不带日子的，记在这一班的营业日
  const shiftId = ok(await post(jie, '/bar/shift/open', {}), '阿杰开班')
  setShiftBizDate(E, shiftId, Y1)
  const r = rid()
  const body = { amount: 4200, category: 2, note: '凌晨买冰', requestId: r }
  const first = ok(await add(jie, body), '记一笔（不带日子）')
  assert.deepEqual(sql(`select biz_date, record_date from bar_ledger_expense where id = ${Number(first)} and tenant_id = ${tid}`), [`${Y1}\t${Y1}`],
    '记在这一班的营业日，动手那天也是它')
  ok(await post(E, '/bar/shift/close', { shiftId, cashCounted: 0 }), '交班（"今天"回到今天的营业日）')
  assert.equal(ok(await add(jie, body), '回包丢了，营业日换了天再点'), first, '认出是同一次')
  assert.equal(ok(await add(jie, { ...body, date: Y1 }), '带上那一天再点'), first, '也认得出')
  failWith(await add(jie, { ...body, date: addDays(T, -2) }), REQUEST_ID_REUSED, '同一个编号换成别的日子')
  assert.deepEqual(sql(`select count(*) from bar_ledger_expense where tenant_id = ${tid} and request_id = '${r}'`), ['1'], '库里只有一笔')
})

test('⑥ "记一笔"选现金支出，回包丢了、这期间交了班：同一个编号再点认出记过了（回同一笔），不报"没开班"；记账里只算一次', async () => {
  // 原来：先查"有没有进行中的班"，直接报"现在没有进行中的班"，走不到按编号查重；店员以为没记上，改成零散开销再记一遍，记账里算两遍
  const tid = Number(V.tenantId)
  const open = await currentShiftId(V)
  if (open) ok(await post(V, '/bar/shift/close', { shiftId: open, cashCounted: 0 }), '交掉开着的那一班')
  const waiter = await addStaff(V, '阿杰', {})
  const shiftId = ok(await post(V, '/bar/shift/open', {}), '开班')
  const before = cats((await summary(V)).today).fresh
  const r = rid()
  const body = { amount: 6000, category: 2, note: '钱箱买冰', requestId: r }
  const first = ok(await post(waiter, '/bar/shift/expense-add', body), '记一笔现金支出（当作回包丢了）')
  ok(await post(V, '/bar/shift/close', { shiftId, cashCounted: 0 }), '这期间交了班')
  assert.equal(ok(await post(waiter, '/bar/shift/expense-add', body), '同一个编号再点'), first, '认出是同一笔，回它的编号')
  failWith(await post(waiter, '/bar/shift/expense-add', { ...body, amount: 7000 }), REQUEST_ID_REUSED, '同一个编号换了金额')
  failWith(await post(V, '/bar/shift/expense-add', body), REQUEST_ID_REUSED, '别人拿同一个编号')
  failWith(await post(waiter, '/bar/shift/expense-add', { ...body, requestId: rid() }), SHIFT_NOT_OPEN, '新的编号照旧报没开班')
  failWith(await post(waiter, '/bar/shift/expense-add', { amount: 1000, category: 2 }), SHIFT_NOT_OPEN, '不带编号也照旧')
  assert.equal(await currentShiftId(V), null, '没有开出一班')
  assert.deepEqual(sql(`select count(*), sum(amount) from bar_cash_expense where tenant_id = ${tid} and request_id = '${r}'`), ['1\t6000'], '库里只有一笔')
  const s = await summary(V)
  const [amount, count] = before || [0, 0]
  assert.deepEqual(cats(s.today).fresh, [amount + 6000, count + 1], '记账里只多了这一笔')
  const closed = ok(await get(V, '/bar/shift/get', { id: shiftId }), '交了的那一班').report
  assert.equal(closed.cashExpense, 6000, '交班单那一班扣的就是这一笔')
})
