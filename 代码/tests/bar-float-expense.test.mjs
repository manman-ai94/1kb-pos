// 备用金和现金支出的测试。重点：开班以后备用金只有店主能改、每改一次留痕；现金支出人人能记、只能删自己记的（店主都能删），
// 删了不真删、划线写谁几点删的、不算进应有现金；没有交班权限的人只看得到自己记的；同一个操作编号只记一笔。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules, rid, sql, bizToday, addDays } from './lib.mjs'

let ctx, A, B, cashier, waiter, waiter2
const t = {}
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what) => assert.notEqual(r.code, 0, what)
const failWith = (r, code, what) => assert.equal(r.code, code, `${what}：应该报 ${code}，实际是 ${r.code} ${r.msg}`)
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const current = async (who) => ok(await get(who, '/bar/shift/current'), '取当前的班')
const expense = (who, body) => post(who, '/bar/shift/expense-add', { amount: 8000, category: 2, ...body })
const SHIFT_NOT_OPEN = 1100008001, SHIFT_EXPENSE_NOT_YOURS = 1100008004, SHIFT_EXPENSE_REMOVED = 1100008005
const SHIFT_FLOAT_OWNER_ONLY = 1100008006, SHIFT_CHANGED = 1100008007, REQUEST_ID_REUSED = 1100017001

before(async () => {
  ctx = await createShops(['A', 'B'], '备用金测试')
  ;({ A, B } = ctx.shops)
  // 收银能交班、能退款；两个服务员什么权限都没有
  cashier = await addStaff(A, '小周', { canShift: true, canRefund: true })
  waiter = await addStaff(A, '阿杰', {})
  waiter2 = await addStaff(A, '小雨', {})
  t.boss = ok(await get(A, '/bar/shop/me'), '店主是谁').nickname
})
after(async () => { await ctx.cleanup() })

test('备用金：开班以后只有店主能改，每改一次留一条（从多少到多少、谁、几点），交班单上有；带旧班的编号改不了', async () => {
  fail(await post(A, '/bar/shop/setting-save', { floatAmount: -1 }), '固定备用金不能是负数')
  fail(await post(A, '/bar/shop/setting-save', { floatAmount: 100_000_01 }), '固定备用金最多 10 万')
  fail(await post(A, '/bar/shop/setting-save', { floatAmount: 500.5 }), '固定备用金不能带小数')
  fail(await post(cashier, '/bar/shop/setting-save', { floatAmount: 50000 }), '门店设置只有店主能改')
  ok(await post(A, '/bar/shop/setting-save', { floatAmount: 50000 }), '店主设固定备用金 500')
  t.s1 = ok(await post(cashier, '/bar/shift/open', {}), '收银开班，备用金不填')
  let s = await current(cashier)
  assert.deepEqual([s.id, s.report.floatAmount, s.changes.length, s.canEditFloat], [t.s1, 50000, 0, false], '不填就用固定备用金；跟固定的一样，不记改动')
  failWith(await post(cashier, '/bar/shift/float', { shiftId: t.s1, floatAmount: 30000 }), SHIFT_FLOAT_OWNER_ONLY, '有交班权限的收银改不了备用金')
  failWith(await post(waiter, '/bar/shift/float', { shiftId: t.s1, floatAmount: 30000 }), SHIFT_FLOAT_OWNER_ONLY, '服务员也改不了')
  fail(await post(A, '/bar/shift/float', { shiftId: t.s1, floatAmount: -1 }), '不能是负数')
  fail(await post(A, '/bar/shift/float', { floatAmount: 30000 }), '要带上是哪一班')
  ok(await post(A, '/bar/shift/float', { shiftId: t.s1, floatAmount: 30000 }), '店主改成 300')
  ok(await post(A, '/bar/shift/float', { shiftId: t.s1, floatAmount: 30000 }), '再改成一样的数')
  ok(await post(A, '/bar/shift/float', { shiftId: t.s1, floatAmount: 45000 }), '店主再改成 450')
  s = await current(cashier)
  assert.equal(s.report.floatAmount, 45000)
  assert.deepEqual(s.changes.map((c) => [c.field, c.stage, c.fromAmount, c.toAmount, c.changedByName]),
    [[1, 2, 50000, 30000, t.boss], [1, 2, 30000, 45000, t.boss]], '每改一次一条；改成一样的数不记')
  assert.ok(s.changes.every((c) => c.changedAt > 0), '记着几点改的')
  assert.deepEqual(s.report.changes, s.changes, '交班单上也有')
  assert.equal((await current(A)).canEditFloat, true, '店主那里有"改"')
  // 交了这一班、又开了下一班：拿旧班的编号来改，报"这一班已经交了"，新的班不受影响
  ok(await post(cashier, '/bar/shift/close', { shiftId: t.s1, cashCounted: 45000 }), '交班')
  const closed = ok(await get(A, '/bar/shift/get', { id: t.s1 }), '取交班单')
  assert.deepEqual(closed.report.changes.map((c) => c.toAmount), [30000, 45000], '存下来的交班单里有改动记录')
  assert.equal(closed.cashDiff, 0)
  t.s2 = ok(await post(waiter, '/bar/shift/open', {}), '服务员开下一班')
  failWith(await post(A, '/bar/shift/float', { shiftId: t.s1, floatAmount: 0 }), SHIFT_CHANGED, '带旧班的编号改备用金')
  assert.equal((await current(A)).report.floatAmount, 50000, '新开的班没被改动')
})

test('现金支出：服务员也能记；类别要选，备注可以不填；填错的存不进；没开班记不了，也不替人开班', async () => {
  const id = ok(await expense(waiter, { amount: 8000, category: 2, note: '买冰块' }), '阿杰记一笔买冰块')
  ok(await expense(waiter, { amount: 1500, category: 4 }), '不写备注也行')
  fail(await post(waiter, '/bar/shift/expense-add', { amount: 1500 }), '类别必填')
  fail(await expense(waiter, { category: 0 }), '类别只有 1 到 4')
  fail(await expense(waiter, { category: 5 }), '类别只有 1 到 4')
  fail(await expense(waiter, { amount: 0 }), '金额要大于 0')
  fail(await expense(waiter, { amount: 15.5 }), '金额不能带小数')
  fail(await expense(waiter, { note: '买'.repeat(51) }), '备注最多 50 个字')
  const mine = (await current(waiter)).expenses
  assert.deepEqual(mine.map((e) => [e.id === id, e.amount, e.category, e.note, e.spentByName, e.canDelete]),
    [[true, 8000, 2, '买冰块', '阿杰', true], [false, 1500, 4, null, '阿杰', true]])
  // 没开班的时候记不了
  ok(await post(A, '/bar/shift/close', { shiftId: t.s2, cashCounted: 0 }), '店主交班')
  failWith(await expense(waiter, {}), SHIFT_NOT_OPEN, '没开班记不了')
  assert.equal(await current(A), null, '记不了，也没有开出一班')
  t.s3 = ok(await post(waiter, '/bar/shift/open', {}), '再开一班')
})

test('删现金支出：只能删自己记的，店主谁的都能删；删了不真删，划线写谁几点删的，不算进应有现金；同时删只成功一个', async () => {
  const ice = ok(await expense(waiter, { amount: 8000, category: 2, note: '买冰块' }), '阿杰记')
  const fruit = ok(await expense(cashier, { amount: 3000, category: 2, note: '买水果' }), '小周记')
  const repair = ok(await expense(waiter2, { amount: 2000, category: 3, note: '修水龙头' }), '小雨记')
  failWith(await post(waiter, '/bar/shift/expense-delete', { id: fruit }), SHIFT_EXPENSE_NOT_YOURS, '阿杰删不了小周记的')
  failWith(await post(cashier, '/bar/shift/expense-delete', { id: ice }), SHIFT_EXPENSE_NOT_YOURS, '有交班权限的小周也删不了阿杰记的')
  ok(await post(waiter, '/bar/shift/expense-delete', { id: ice }), '阿杰删自己记的')
  ok(await post(A, '/bar/shift/expense-delete', { id: fruit }), '店主删小周记的')
  failWith(await post(waiter, '/bar/shift/expense-delete', { id: ice }), SHIFT_EXPENSE_REMOVED, '删过的再删')
  // 两个请求同时删同一笔：只成功一个，另一个报"这笔已经删过了"
  const both = await Promise.all([post(waiter2, '/bar/shift/expense-delete', { id: repair }), post(A, '/bar/shift/expense-delete', { id: repair })])
  assert.equal(both.filter((r) => r.code === 0).length, 1, '同时删，只成功一个')
  assert.ok(both.some((r) => r.code === SHIFT_EXPENSE_REMOVED), '另一个报"这笔已经删过了"')
  const s = await current(cashier)
  const byId = Object.fromEntries(s.expenses.map((e) => [e.id, e]))
  assert.deepEqual([byId[ice].removedByName, byId[fruit].removedByName], ['阿杰', t.boss], '删掉的还在列表里，写着谁删的')
  assert.ok(byId[ice].removedAt > 0 && byId[fruit].removedAt > 0, '写着几点删的')
  const winner = both[0].code === 0 ? '小雨' : t.boss
  assert.equal(byId[repair].removedByName, winner, '同时删的那一笔，删除人是先删成的那一个，没被后一个盖掉')
  assert.ok([ice, fruit, repair].every((id) => byId[id].canDelete === false), '删掉的不能再删')
  assert.equal(s.report.cashExpense, 0, '删掉的不算进现金支出')
  assert.equal(s.report.cashExpected, s.report.floatAmount + s.report.cashIn - s.report.cashRefund, '也不算进应有现金')
})

test('没有交班权限的人在交班页只看得到自己记的；有交班权限的看全部；店主都能删', async () => {
  const a = ok(await expense(waiter, { amount: 1000, category: 1, note: '买柠檬' }), '阿杰记')
  const b = ok(await expense(waiter2, { amount: 2000, category: 1, note: '买橙子' }), '小雨记')
  const c = ok(await expense(cashier, { amount: 3000, category: 1, note: '买酸橙' }), '小周记')
  const seen = await current(waiter)
  assert.deepEqual([seen.report, seen.changes], [null, null], '看不到这一班的钱')
  assert.ok(seen.expenses.length > 0 && seen.expenses.every((e) => e.spentByName === '阿杰'), '阿杰只看得到自己记的')
  assert.ok(seen.expenses.some((e) => e.id === a))
  assert.ok(!seen.expenses.some((e) => e.id === b || e.id === c))
  const all = await current(cashier)
  assert.deepEqual(all.expenses.filter((e) => [a, b, c].includes(e.id)).map((e) => [e.id, e.canDelete]), [[a, false], [b, false], [c, true]], '有交班权限的小周看得到全部，只能删自己记的')
  const boss = await current(A)
  assert.ok(boss.expenses.filter((e) => [a, b, c].includes(e.id)).every((e) => e.canDelete), '店主都能删')
  assert.equal(all.report.cashExpense, 6000)
})

test('开通记账的店：记账里只算没删的现金支出（整改 E 起按它的类别并进来）；小结"比平时高"也不算删掉的', async () => {
  await setModules(ctx.root, A, ['ledger', 'digest'])
  const summary = async () => ok(await get(A, '/bar/ledger/summary'), '取这个月的账')
  const before = await summary()
  ok(await expense(waiter, { amount: 8000, category: 2, note: '买冰块' }), '记 80')
  const drop = ok(await expense(waiter, { amount: 5000, category: 2, note: '记错了' }), '记 50')
  let s = await summary()
  assert.deepEqual([s.expense - before.expense, s.today.expense - before.today.expense], [13000, 13000], '记账里跟着多了')
  ok(await post(waiter, '/bar/shift/expense-delete', { id: drop }), '删掉 50')
  s = await summary()
  assert.deepEqual([s.expense - before.expense, s.today.expense - before.today.expense], [8000, 8000], '删掉的不算')
  // 记账里按现金支出自己的类别算：今天的冰块（类别 2）都在"冰块水果"里，没有单独的"现金支出"一类
  const fresh = s.categories.find((c) => c.key === 'fresh')
  assert.ok(fresh && fresh.amount >= 8000, '买冰块的现金支出算进"冰块水果"')
  assert.equal(s.categories.some((c) => c.key === 'cash'), false)
  // 小结：记账满一个星期才跟"平时"比（10 天前补记一笔 1 元的其他开销）。
  // 再记一笔 5000 元的冰块现金支出挪到 10 天前、然后删掉：删掉的要是算进"平时"，今天这一百多块的冰块水果就不算高了
  const tenDaysAgo = addDays(bizToday(), -10)
  ok(await post(A, '/bar/ledger/expense-add', { amount: 100, category: 4, date: tenDaysAgo }), '补记 10 天前的一笔')
  const old = ok(await expense(waiter, { amount: 500000, category: 2, note: '记错了' }), '记一笔 5000')
  sql(`update bar_cash_expense set biz_date = '${tenDaysAgo}', spent_at = '${tenDaysAgo} 22:00:00' where id = ${Number(old)} and tenant_id = ${Number(A.tenantId)}`)
  ok(await post(waiter, '/bar/shift/expense-delete', { id: old }), '删掉')
  const d = ok(await get(A, '/bar/digest/get', { date: bizToday() }), '取今天的小结')
  const high = d.lines.find((l) => l.includes('比平时高'))
  assert.ok(high && high.startsWith('冰块水果'), `删掉的 5000 不算"平时"，今天钱箱买冰块的冰块水果就比平时高：${d.lines.join(' / ')}`)
})

test('同一个操作编号记两次只有一笔；换了金额或换了人报错；同时发五次也只有一笔；两家店各记各的', async () => {
  const count = async () => (await current(cashier)).expenses.length
  const before = await count()
  const r1 = rid()
  const first = ok(await expense(waiter, { amount: 2500, note: '买冰块', requestId: r1 }), '记一笔')
  assert.equal(ok(await expense(waiter, { amount: 2500, note: '买冰块', requestId: r1 }), '网络重试，同一个编号再来一次'), first, '回的是同一笔')
  failWith(await expense(waiter, { amount: 3500, note: '买冰块', requestId: r1 }), REQUEST_ID_REUSED, '同一个编号换了金额')
  failWith(await expense(cashier, { amount: 2500, note: '买冰块', requestId: r1 }), REQUEST_ID_REUSED, '别人拿同一个编号')
  const r2 = rid()
  const five = await Promise.all(Array.from({ length: 5 }, () => expense(waiter, { amount: 1200, note: '买柠檬', requestId: r2 })))
  five.forEach((r) => ok(r, '同时发'))
  assert.equal(new Set(five.map((r) => r.data)).size, 1, '五次回的都是同一笔')
  assert.equal(await count(), before + 2, '一共只多了两笔')
  // B 店用同一个编号各记各的
  ok(await post(B, '/bar/shift/open', {}), 'B 店开班')
  const inB = ok(await expense(B, { amount: 2500, note: '买冰块', requestId: r1 }), 'B 店用同一个编号')
  assert.notEqual(inB, first)
  assert.equal((await current(B)).expenses.length, 1)
})
