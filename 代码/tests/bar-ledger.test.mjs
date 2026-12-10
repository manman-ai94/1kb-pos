// 记账的测试。重点：收入、支出、结余三个数对得上；固定开销按天摊得分毫不差；谁能看、谁能记；别家店碰不到。
// 整改 A 以后"一天""一个月"按营业日算（营业日跟着班走的测试在 bar-bizday）；交班页的现金支出要选类别，删了不真删、不算进账。
// 整改 E 以后：固定开销从第一笔收款那天摊起（这里开店时先收一笔、挪到上个月 1 号，"从 1 号摊""上个月算全月"照旧成立，
// 第一个月、沿用、提前填下个月的测试在 fix-e-ledger）；零散开销删了不真删，别人记的只有店主能删；
// 现金支出不再单列一类，按它的类别并进进货、冰块水果这些，每一笔标 source=cash。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules, currentShiftId, setFirstPayDate } from './lib.mjs'

let ctx, A, B, zhou, jie, lead
const t = {}
const p = {}
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what) => assert.notEqual(r.code, 0, what)
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const summary = async (who, month) => ok(await get(who, '/bar/ledger/summary', month ? { month } : {}), '取这个月的账')
const cats = (part) => Object.fromEntries(part.categories.map((c) => [c.key, [c.amount, c.count]]))
const sorted = (part) => part.categories.every((c, i, list) => i === 0 || list[i - 1].amount >= c.amount)
const add = (who, body) => post(who, '/bar/ledger/expense-add', { amount: 10000, category: 1, ...body })

// 营业日从早上 6 点算起：现在往前推 6 个钟头，落在哪天就是哪天
const biz = new Date(Date.now() - 6 * 3600 * 1000)
const Y = biz.getFullYear(), M = biz.getMonth(), D = biz.getDate()
const DAYS = new Date(Y, M + 1, 0).getDate()
const pad = (n) => String(n).padStart(2, '0')
const monthOf = (offset) => { const d = new Date(Y, M + offset, 1); return `${d.getFullYear()}-${pad(d.getMonth() + 1)}` }
const dateOf = (offset) => { const d = new Date(Y, M, D + offset); return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}` }
// 固定开销摊到这个月第 d 天为止一共多少
const upTo = (total, d) => Math.floor((total * d) / DAYS)
const RENT = 3000000, SALARY = 3600000, UTILITY = 380000 // 房租 3 万、工资 3.6 万、水电 3800
const fixedToDate = (d) => upTo(RENT, d) + upTo(SALARY, d) + upTo(UTILITY, d)

before(async () => {
  ctx = await createShops(['A', 'B'], '记账测试')
  ;({ A, B } = ctx.shops)
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'A', start: 1, count: 3, seats: 4 }), '建桌台')
  ids.forEach((id, i) => (t['a' + (i + 1)] = id))
  const cat = ok(await post(A, '/bar/category/create', { name: '酒水' }), '建分类')
  p.gt = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建商品')
  zhou = await addStaff(A, '小周', { canRefund: true, canShift: true })
  jie = await addStaff(A, '阿杰', {})
  lead = await addStaff(A, '店长', { canSeeSales: true, canSeeBooks: true })
  t.boss = ok(await get(A, '/bar/shop/me'), '店主是谁').nickname
  // 整改 E：固定开销从第一笔收款那天摊起。先收一笔钱（会自动开一班），收完马上交班（后面"开班"那一句才不会报"已经开班了"），
  // 再把这一笔挪到上个月 1 号：本月"从 1 号摊"、上个月"算全月"照旧，这一笔的收入也不算在本月里
  const first = ok(await post(A, '/bar/order/open', { tableId: t.a3, guests: 2 }), '开台')
  ok(await post(A, '/bar/order/place', { orderId: first, items: [{ productId: p.gt, quantity: 1 }] }), '点单')
  ok(await post(A, '/bar/pay/pay', { orderId: first, method: 3, amount: 6800 }), '收第一笔现金')
  ok(await post(A, '/bar/shift/close', { shiftId: await currentShiftId(A), cashCounted: 6800 }), '收完马上交班')
  setFirstPayDate(A, `${monthOf(-1)}-01`)
})
after(async () => { await ctx.cleanup() })

test('模块默认没开；记一笔人人能，看账要能看账和提成，填房租工资只有店主', async () => {
  fail(await get(A, '/bar/ledger/summary'), '还没开通，看不了')
  fail(await add(jie, {}), '还没开通，记不了')
  await setModules(ctx.root, A, ['ledger'])
  fail(await get(jie, '/bar/ledger/summary'), '没有"看账和提成"的人看不了账')
  fail(await get(jie, '/bar/ledger/entries'), '也看不了每一笔')
  fail(await get(lead, '/bar/ledger/fixed'), '房租工资只有店主能看')
  fail(await post(lead, '/bar/ledger/fixed-save', { month: monthOf(0), rent: 1, salary: 1, utility: 1, other: 1 }), '也只有店主能填')
  const s = await summary(lead)
  assert.deepEqual([s.month, s.current, s.days, s.daysCounted, s.fixedFilled, s.feeRateBp], [monthOf(0), true, DAYS, D, false, 0])
  assert.deepEqual([s.startDate, s.firstMonth, s.beforeStart, s.fixedFrom, s.needFixed], [`${monthOf(-1)}-01`, false, false, null, true], '上个月就开始用了，本月没填要提醒')
  assert.deepEqual([s.income, s.expense, s.balance, s.fixed, s.categories.length], [0, 0, 0, 0, 0])
  assert.deepEqual([s.today.income, s.today.expense, s.today.balance, s.today.fixed], [0, 0, 0, 0])
})

test('固定开销：每月填一次，按天数平摊，本月只算到今天；每天摊的加起来分毫不差', async () => {
  const body = { month: monthOf(0), rent: RENT, salary: SALARY, utility: UTILITY, other: 0 }
  fail(await post(A, '/bar/ledger/fixed-save', { ...body, rent: -1 }), '不能是负数')
  fail(await post(A, '/bar/ledger/fixed-save', { ...body, rent: 100.5 }), '不能带小数')
  fail(await post(A, '/bar/ledger/fixed-save', { ...body, salary: undefined }), '四样都要给，没有就填 0')
  fail(await post(A, '/bar/ledger/fixed-save', { ...body, month: '2026-13' }), '月份填错')
  fail(await post(A, '/bar/ledger/fixed-save', { ...body, month: monthOf(2) }), '最多提前填下个月的')
  let f = ok(await get(A, '/bar/ledger/fixed'), '取固定开销')
  assert.deepEqual([f.filled, f.fromMonth, f.rent, f.salary, f.utility, f.other], [false, null, 0, 0, 0, 0])
  ok(await post(A, '/bar/ledger/fixed-save', body), '填本月的')
  ok(await post(A, '/bar/ledger/fixed-save', body), '再存一遍也没事')
  f = ok(await get(A, '/bar/ledger/fixed'), '取固定开销')
  assert.deepEqual([f.filled, f.fromMonth, f.rent, f.salary, f.utility, f.other], [true, null, RENT, SALARY, UTILITY, 0])
  // 下个月还没填：带出最近一次填的（这个月）的数，方便照着填
  f = ok(await get(A, '/bar/ledger/fixed', { month: monthOf(1) }), '取下个月的')
  assert.deepEqual([f.filled, f.fromMonth, f.rent, f.salary, f.utility], [false, monthOf(0), RENT, SALARY, UTILITY])
  const s = await summary(lead)
  assert.deepEqual([s.fixedFilled, s.needFixed], [true, false])
  assert.deepEqual(cats(s), { rent: [upTo(RENT, D), 0], salary: [upTo(SALARY, D), 0], utility: [upTo(UTILITY, D), 0] }, '摊到今天为止')
  assert.ok(sorted(s), '花得多的在前')
  assert.deepEqual([s.income, s.expense, s.balance, s.fixed], [0, fixedToDate(D), -fixedToDate(D), fixedToDate(D)])
  // 今天这一天摊到的 = 摊到今天的 − 摊到昨天的
  assert.equal(s.today.expense, fixedToDate(D) - fixedToDate(D - 1))
  assert.equal(s.today.fixed, fixedToDate(D) - fixedToDate(D - 1))
  // 过完的月份算全月：上个月填 31000.01 元，一分不差
  const last = { month: monthOf(-1), rent: 3100001, salary: 0, utility: 0, other: 0 }
  ok(await post(A, '/bar/ledger/fixed-save', last), '补填上个月的')
  const ls = await summary(A, monthOf(-1))
  assert.deepEqual([ls.current, ls.daysCounted === ls.days, ls.expense, ls.today], [false, true, 3100001, null])
  fail(await get(A, '/bar/ledger/summary', { month: monthOf(1) }), '还没到的月份没有账')
})

test('零散开销：随手记一笔，可以补记以前的；记错了能删（自己只能删今天记的，别人记的只有店主能删）', async () => {
  fail(await add(jie, { amount: 0 }), '金额要大于 0')
  fail(await add(jie, { amount: 15.5 }), '金额不能带小数')
  fail(await add(jie, { category: 9 }), '没有这个类别')
  fail(await add(jie, { note: '字'.repeat(51) }), '说明最多 50 个字')
  fail(await add(jie, { date: dateOf(1) }), '不能记明天的')
  fail(await add(jie, { date: dateOf(-90) }), '太久以前的不让补')
  const stock = ok(await add(jie, { amount: 152000, category: 1, note: '酒水进货' }), '阿杰记进货 1520')
  const ice = ok(await add(zhou, { amount: 8000, category: 2 }), '小周记冰块水果 80')
  ok(await add(A, { amount: 30000, category: 3, note: '修制冰机', date: dateOf(0) }), '店主记维修 300，日期填今天')
  let s = await summary(lead)
  assert.deepEqual([cats(s).stock, cats(s).fresh, cats(s).repair], [[152000, 1], [8000, 1], [30000, 1]])
  assert.equal(s.expense, fixedToDate(D) + 190000)
  assert.equal(s.today.expense, fixedToDate(D) - fixedToDate(D - 1) + 190000)
  assert.ok(sorted(s) && sorted(s.today))
  // 补记昨天的：算在那一天。昨天要是还在这个月里，本月的支出跟着多，今天的不变
  ok(await add(A, { amount: 5000, category: 4, note: '补记', date: dateOf(-1) }), '补记昨天的 50')
  s = await summary(lead)
  assert.equal(s.expense, fixedToDate(D) + 190000 + (D > 1 ? 5000 : 0))
  assert.equal(s.today.expense, fixedToDate(D) - fixedToDate(D - 1) + 190000)
  // 每一笔都列得出来，晚的在前
  const entries = ok(await get(lead, '/bar/ledger/entries'), '取每一笔')
  assert.deepEqual(entries.filter((e) => e.key !== 'other').map((e) => [e.key, e.amount, e.note]), [
    ['repair', 30000, '修制冰机'],
    ['fresh', 8000, null],
    ['stock', 152000, '酒水进货']
  ])
  assert.deepEqual(entries.filter((e) => e.key === 'fresh' || e.key === 'stock').map((e) => e.spentByName), ['小周', '阿杰'])
  // 没有"看账和提成"的人：看得到自己今天记的，只能删自己今天记的
  const mine = ok(await get(jie, '/bar/ledger/expense-mine'), '阿杰看自己今天记的')
  assert.deepEqual(mine.map((e) => [e.id, e.source, e.key, e.amount, e.note, e.canDelete]), [[stock, 'ledger', 'stock', 152000, '酒水进货', true]])
  fail(await post(jie, '/bar/ledger/expense-delete', { id: ice }), '阿杰不能删小周记的')
  ok(await post(jie, '/bar/ledger/expense-delete', { id: stock }), '阿杰删自己今天记的')
  fail(await post(jie, '/bar/ledger/expense-delete', { id: stock }), '删过的不能再删')
  fail(await post(lead, '/bar/ledger/expense-delete', { id: ice }), '能看账和提成的店长也删不了别人记的')
  ok(await post(A, '/bar/ledger/expense-delete', { id: ice }), '别人记的只有店主能删')
  s = await summary(lead)
  assert.deepEqual([cats(s).stock, cats(s).fresh, cats(s).repair], [undefined, undefined, [30000, 1]], '删掉的不算')
  // 删了不真删：每一笔里还在，划线写着谁删的
  const gone = ok(await get(lead, '/bar/ledger/entries'), '取每一笔').filter((e) => e.removed).map((e) => [e.id, e.key, e.removedByName])
  assert.deepEqual(gone.sort((a, b) => a[0] - b[0]), [[stock, 'stock', '阿杰'], [ice, 'fresh', t.boss]].sort((a, b) => a[0] - b[0]))
})

test('交班时记的现金支出自动进账，不用再记一遍；按它的类别并进来（冰块算"冰块水果"），每一笔标 source=cash', async () => {
  ok(await post(zhou, '/bar/shift/open', { floatAmount: 50000 }), '开班')
  const id = ok(await post(zhou, '/bar/shift/expense-add', { amount: 8000, category: 2, note: '买冰块' }), '交班页里记现金支出 80')
  let s = await summary(lead)
  assert.deepEqual([cats(s).fresh, cats(s).cash], [[8000, 1], undefined], '并进"冰块水果"，没有单独的现金支出一类')
  assert.deepEqual(cats(s.today).fresh, [8000, 1])
  const cash = ok(await get(lead, '/bar/ledger/entries'), '取每一笔').find((e) => e.source === 'cash')
  assert.deepEqual([cash.id, cash.key, cash.amount, cash.note, cash.spentByName, cash.removed], [id, 'fresh', 8000, '买冰块', '小周', false],
    '编号是现金支出的编号')
  ok(await post(zhou, '/bar/shift/expense-delete', { id }), '在交班页里删掉')
  s = await summary(lead)
  assert.equal(cats(s).fresh, undefined, '删掉的（划线留着的）不算')
  const gone = ok(await get(lead, '/bar/ledger/entries'), '取每一笔').find((e) => e.source === 'cash')
  assert.deepEqual([gone.id, gone.removed, gone.removedByName, gone.canDelete], [id, true, '小周', false], '删掉的还在列表里，划线写着谁删的')
})

test('收入跟工作台上的实收是同一个数；手续费按扫码收到的钱自动算，费率只有平台能填', async () => {
  const before = await summary(lead)
  // 一桌 3 杯 204 元：现金 68，微信 136；再退 20 元微信
  const id = ok(await post(jie, '/bar/order/open', { tableId: t.a1, guests: 2 }), '开台')
  ok(await post(jie, '/bar/order/place', { orderId: id, items: [{ productId: p.gt, quantity: 3 }] }), '点单')
  ok(await post(zhou, '/bar/pay/pay', { orderId: id, method: 3, amount: 6800 }), '收现金 68')
  const scan = ok(await post(zhou, '/bar/pay/pay', { orderId: id, method: 1, amount: 13600 }), '出码 136')
  ok(await post(zhou, '/bar/pay/fake-confirm', { id: scan, method: 1 }), '客人付了')
  ok(await post(zhou, '/bar/pay/refund', { paymentId: scan, amount: 2000, reason: '客人不满意' }), '退 20')
  let s = await summary(lead)
  assert.equal(s.income, 18400)
  assert.equal(s.today.income, 18400)
  assert.equal(ok(await get(lead, '/bar/work/boss'), '老板的工作台').today, 18400, '跟工作台上的实收一样')
  assert.equal(s.balance, 18400 - before.expense, '结余 = 收入 − 支出')
  assert.equal(cats(s).fee, undefined, '费率没填，不算手续费')
  // 费率：只有平台能填
  fail(await post(A, '/bar/ledger/fee-set', { tenantId: A.tenantId, feeRateBp: 38 }), '店主不能自己填费率')
  fail(await post(ctx.root, '/bar/ledger/fee-set', { tenantId: A.tenantId, feeRateBp: 1001 }), '费率太高')
  fail(await post(ctx.root, '/bar/ledger/fee-set', { tenantId: A.tenantId, feeRateBp: -1 }), '费率不能是负数')
  fail(await post(ctx.root, '/bar/ledger/fee-set', { tenantId: 99999999, feeRateBp: 38 }), '没有这家店')
  ok(await post(ctx.root, '/bar/ledger/fee-set', { tenantId: A.tenantId, feeRateBp: 38 }), '平台填 0.38%')
  s = await summary(lead)
  // 扫码实收 136 − 20 = 116 元，0.38% 是 0.4408 元，四舍五入 0.44；现金不算
  assert.deepEqual([s.feeRateBp, cats(s).fee, cats(s.today).fee], [38, [44, 0], [44, 0]])
  assert.equal(s.expense, before.expense + 44)
  assert.equal(s.balance, 18400 - before.expense - 44)
})

test('别家店碰不到；关掉模块用不了，再开回来账还在', async () => {
  await setModules(ctx.root, B, ['ledger'])
  const b = await summary(B)
  assert.deepEqual([b.income, b.expense, b.fixedFilled, b.feeRateBp], [0, 0, false, 0], 'B 店看不到 A 店的账，费率也是各管各的')
  assert.equal(ok(await get(B, '/bar/ledger/entries'), 'B 店取每一笔').length, 0)
  const mine = ok(await add(A, { amount: 100, category: 4 }), 'A 店记一笔')
  fail(await post(B, '/bar/ledger/expense-delete', { id: mine }), 'B 店删不了 A 店的开销')
  const before = await summary(lead)
  await setModules(ctx.root, A, ['ledger'], false)
  fail(await get(lead, '/bar/ledger/summary'), '关了就看不了')
  fail(await add(jie, {}), '关了就记不了')
  ok(await post(zhou, '/bar/shift/expense-add', { amount: 100, category: 2, note: '买柠檬' }), '交班页的现金支出照常能记')
  await setModules(ctx.root, A, ['ledger'])
  const after = await summary(lead)
  assert.equal(after.expense, before.expense + 100, '再开回来账还在；关着的时候交班页记的现金支出也算进来了')
})
