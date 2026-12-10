// 交班后店主改账的测试。重点：交了的班只有店主能改实点现金、备用金，补记和删现金支出；每改一次留痕；
// 只重算现金那一块（应有现金、差额），收款、单数、业绩不动；进行中的班走不了这条路；别家店改不了。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules, rid } from './lib.mjs'

let ctx, A, B, cashier, waiter
const t = {}
const p = {}
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what) => assert.notEqual(r.code, 0, what)
const failWith = (r, code, what) => assert.equal(r.code, code, `${what}：应该报 ${code}，实际是 ${r.code} ${r.msg}`)
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const current = async (who) => ok(await get(who, '/bar/shift/current'), '取当前的班')
const shiftOf = async (who, id) => ok(await get(who, '/bar/shift/get', { id }), '取交班单')
const amend = (who, field, amount) => post(who, '/bar/shift/amend', { shiftId: t.shift, field, amount })
const FLOAT = 1, CASH_COUNTED = 2
const SHIFT_NOT_CLOSED = 1100008008, OWNER_ONLY = 1100017000

before(async () => {
  ctx = await createShops(['A', 'B'], '改账测试')
  ;({ A, B } = ctx.shops)
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  t.tables = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'A', start: 1, count: 2, seats: 4 }), '建桌台')
  const cat = ok(await post(A, '/bar/category/create', { name: '威士忌' }), '建分类')
  p.bottle = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '黑方整瓶', price: 318000 }), '建商品')
  cashier = await addStaff(A, '小周', { canShift: true, canRefund: true })
  waiter = await addStaff(A, '阿杰', {})
  t.boss = ok(await get(A, '/bar/shop/me'), '店主是谁').nickname
  ok(await post(A, '/bar/shop/setting-save', { floatAmount: 50000 }), '固定备用金 500')
  await setModules(ctx.root, A, ['ledger'])
})
after(async () => { await ctx.cleanup() })

test('一晚：备用金 500，现金卖一瓶 3180，买冰 20、买水果 10，应有 3650；交班时实点现金错填成 365', async () => {
  t.shift = ok(await post(cashier, '/bar/shift/open', {}), '开班')
  const id = ok(await post(waiter, '/bar/order/open', { tableId: t.tables[0], guests: 2 }), '开台')
  ok(await post(waiter, '/bar/order/place', { orderId: id, items: [{ productId: p.bottle, quantity: 1 }] }), '点单')
  ok(await post(cashier, '/bar/pay/pay', { orderId: id, method: 3, amount: 318000 }), '收现金 3180')
  t.ice = ok(await post(waiter, '/bar/shift/expense-add', { amount: 2000, category: 2, note: '买冰块' }), '阿杰买冰 20')
  t.fruit = ok(await post(cashier, '/bar/shift/expense-add', { amount: 1000, category: 2, note: '买水果' }), '小周买水果 10')
  assert.equal((await current(cashier)).report.cashExpected, 365000)
  ok(await post(cashier, '/bar/shift/close', { shiftId: t.shift, cashCounted: 36500 }), '交班，实点现金错填成 365')
  t.closed = await shiftOf(A, t.shift)
  assert.deepEqual([t.closed.cashCounted, t.closed.cashDiff, t.closed.canAmend, t.closed.changes], [36500, 36500 - 365000, true, []])
  assert.equal((await shiftOf(cashier, t.shift)).canAmend, false, '收银那里没有"改"')
})

test('店主把实点现金改对：差额变 0，交班单里多一行改动；实收、单数、业绩这些数不变', async () => {
  ok(await amend(A, CASH_COUNTED, 365000), '店主改成 3650')
  const s = await shiftOf(A, t.shift)
  assert.deepEqual([s.status, s.cashCounted, s.cashDiff], [1, 365000, 0])
  assert.deepEqual(s.changes.map((c) => [c.field, c.stage, c.fromAmount, c.toAmount, c.changedByName]), [[CASH_COUNTED, 3, 36500, 365000, t.boss]], '写明谁从多少改成多少')
  assert.ok(s.changes[0].changedAt > 0, '写明几点')
  assert.deepEqual(s.report.changes, s.changes, '存下来的交班单里也记上了')
  // 只动现金那一块
  const pick = (x) => [x.received, x.cash, x.orderCount, x.cashIn, x.cashRefund, x.cashExpense, x.cashExpected, x.floatAmount, x.staff, x.operators, x.unpaid]
  assert.deepEqual(pick(s.report), pick(t.closed.report))
  assert.equal(s.receivedAmount, t.closed.receivedAmount)
  ok(await amend(A, CASH_COUNTED, 365000), '再改成一样的数')
  assert.equal((await shiftOf(A, t.shift)).changes.length, 1, '一样的数不记')
  const list = ok(await get(A, '/bar/shift/list'), '交班记录')
  assert.equal(list.find((x) => x.id === t.shift).cashDiff, 0, '交班记录里的多少也跟着变')
})

test('店主改交了的班的备用金：应有现金、差额跟着变', async () => {
  fail(await amend(A, FLOAT, 100_000_01), '备用金最多 10 万')
  fail(await amend(A, 3, 100), '只能改备用金和实点现金')
  fail(await amend(A, FLOAT, -1), '不能是负数')
  ok(await amend(A, FLOAT, 60000), '备用金改成 600')
  const s = await shiftOf(A, t.shift)
  assert.deepEqual([s.report.floatAmount, s.report.cashExpected, s.cashDiff], [60000, 375000, -10000])
  const last = s.changes.at(-1)
  assert.deepEqual([last.field, last.stage, last.fromAmount, last.toAmount, last.changedByName], [FLOAT, 3, 50000, 60000, t.boss])
})

test('店主给交了的班补记、删现金支出：应有现金、差额跟着变；开通记账的店那一天的支出也跟着变', async () => {
  const day = async () => ok(await get(A, '/bar/ledger/summary'), '取记账').today.expense
  const before = await day()
  const late = ok(await post(A, '/bar/shift/expense-add', { amount: 10000, category: 1, note: '补记进货', shiftId: t.shift }), '店主补记 100')
  let s = await shiftOf(A, t.shift)
  assert.deepEqual([s.report.cashExpense, s.report.cashExpected, s.cashDiff], [13000, 365000, 0])
  const row = s.expenses.find((e) => e.id === late)
  assert.deepEqual([row.amount, row.category, row.note, row.spentByName, row.canDelete], [10000, 1, '补记进货', t.boss, true], '补记的那一笔在这一班的现金支出里')
  assert.equal(await day(), before + 10000, '记账里那一天的支出多了 100')
  ok(await post(A, '/bar/shift/expense-delete', { id: t.ice }), '店主删掉阿杰记的买冰 20')
  s = await shiftOf(A, t.shift)
  assert.deepEqual([s.report.cashExpense, s.report.cashExpected, s.cashDiff], [11000, 367000, -2000])
  const ice = s.expenses.find((e) => e.id === t.ice)
  assert.deepEqual([ice.removedByName, ice.canDelete], [t.boss, false], '删掉的划线，写着谁删的')
  assert.ok(ice.removedAt > 0)
  assert.equal(await day(), before + 10000 - 2000, '删掉的不算')
  // 补记也防重复
  const r1 = rid()
  const one = ok(await post(A, '/bar/shift/expense-add', { amount: 500, category: 4, shiftId: t.shift, requestId: r1 }), '补记 5 元')
  assert.equal(ok(await post(A, '/bar/shift/expense-add', { amount: 500, category: 4, shiftId: t.shift, requestId: r1 }), '重试'), one, '同一个编号只记一笔')
  ok(await post(A, '/bar/shift/expense-delete', { id: one }), '删掉')
  s = await shiftOf(A, t.shift)
  assert.deepEqual([s.report.cashExpense, s.cashDiff], [11000, -2000])
})

test('收银、服务员都改不了交了的班（自己记的现金支出也删不了）', async () => {
  failWith(await amend(cashier, CASH_COUNTED, 1), OWNER_ONLY, '收银改不了实点现金')
  failWith(await amend(waiter, FLOAT, 1), OWNER_ONLY, '服务员改不了备用金')
  failWith(await post(cashier, '/bar/shift/expense-add', { amount: 100, category: 4, shiftId: t.shift }), OWNER_ONLY, '收银补记不了')
  failWith(await post(cashier, '/bar/shift/expense-delete', { id: t.fruit }), OWNER_ONLY, '交了的班，自己记的也只有店主能删')
  failWith(await post(waiter, '/bar/shift/expense-delete', { id: t.fruit }), OWNER_ONLY, '服务员也删不了')
  const s = await shiftOf(A, t.shift)
  assert.deepEqual([s.cashCounted, s.report.floatAmount, s.report.cashExpense, s.cashDiff], [365000, 60000, 11000, -2000], '都没改动')
})

test('进行中的班不能用"交班后改账"', async () => {
  const id = ok(await post(waiter, '/bar/shift/open', {}), '开下一班')
  failWith(await post(A, '/bar/shift/amend', { shiftId: id, field: CASH_COUNTED, amount: 100 }), SHIFT_NOT_CLOSED, '进行中的班改实点现金')
  failWith(await post(A, '/bar/shift/amend', { shiftId: id, field: FLOAT, amount: 100 }), SHIFT_NOT_CLOSED, '营业中改备用金走另一条路')
  assert.equal((await current(A)).report.floatAmount, 50000, '没改动')
})

test('别家店改不了', async () => {
  fail(await post(B, '/bar/shift/amend', { shiftId: t.shift, field: CASH_COUNTED, amount: 1 }), 'B 店改不了 A 店交了的班')
  fail(await post(B, '/bar/shift/expense-add', { amount: 100, category: 4, shiftId: t.shift }), 'B 店给 A 店交了的班补记不了')
  fail(await post(B, '/bar/shift/expense-delete', { id: t.fruit }), 'B 店删不了 A 店的现金支出')
  fail(await get(B, '/bar/shift/get', { id: t.shift }), 'B 店看不到 A 店的班')
  const s = await shiftOf(A, t.shift)
  assert.deepEqual([s.cashCounted, s.cashDiff, s.report.cashExpense, s.changes.length], [365000, -2000, 11000, 2])
  assert.ok(s.expenses.find((e) => e.id === t.fruit).removedAt == null, '小周那笔还在')
})

// 店主在两台设备上同时改同一个交了的班：一台补记一笔，一台删另一笔。删的那一边要是先读了别的再去锁那一班，
// 锁到手以后读到的还是等锁之前的旧数，看不到刚补记的那一笔，存下来的现金支出、差额就错了（核对时抓到的）
test('同一个交了的班，同时补记一笔、删另一笔：交班单里的现金支出等于明细里没删的加起来（连做 8 遍）', async () => {
  for (let i = 1; i <= 8; i++) {
    const victim = ok(await post(A, '/bar/shift/expense-add', { amount: 700 + i, category: 4, note: '记错了', shiftId: t.shift }), `第 ${i} 遍：先补记一笔待会儿删的`)
    const [added, removed] = await Promise.all([
      post(A, '/bar/shift/expense-add', { amount: 1100 + i, category: 1, note: '补记进货', shiftId: t.shift }),
      post(A, '/bar/shift/expense-delete', { id: victim })
    ])
    ok(added, `第 ${i} 遍：补记`)
    ok(removed, `第 ${i} 遍：删`)
    const s = await shiftOf(A, t.shift)
    const live = s.expenses.filter((e) => e.removedAt == null).reduce((sum, e) => sum + e.amount, 0)
    assert.equal(s.report.cashExpense, live, `第 ${i} 遍：交班单里的现金支出 = 明细里没删的加起来`)
    assert.equal(s.report.cashExpected, s.report.floatAmount + s.report.cashIn - s.report.cashRefund - live, `第 ${i} 遍：应有现金`)
    assert.equal(s.cashDiff, s.cashCounted - s.report.cashExpected, `第 ${i} 遍：差额`)
  }
})
