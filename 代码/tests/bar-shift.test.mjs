// 交班的测试。重点：一晚的账从开班到交班一分一分对得上；交了班的数不再变；别家店看不到。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, currentShiftId } from './lib.mjs'

let ctx, A, B, C, cashier, waiter
const t = {}
const p = {}
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what) => assert.notEqual(r.code, 0, what)
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const current = async (who) => ok(await get(who, '/bar/shift/current'), '取当前的班')
const CASH = 3, WECHAT = 1
const SHIFT_CHANGED = 1100008007
const setup = async (shop, count) => {
  const areaId = ok(await post(shop, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(shop, '/bar/table/batch-create', { areaId, prefix: 'A', start: 1, count, seats: 4 }), '建桌台')
  const cat = ok(await post(shop, '/bar/category/create', { name: '招牌' }), '建分类')
  const gt = ok(await post(shop, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建商品')
  return { tables: ids, gt }
}
// 开一张桌点几杯 68 的酒，返回 [订单编号, 明细编号]
const orderOn = async (who, tableId, productId, quantity) => {
  const id = ok(await post(who, '/bar/order/open', { tableId, guests: 2, staffId: who.userId }), '开台')
  ok(await post(who, '/bar/order/place', { orderId: id, items: [{ productId, quantity }] }), '点单')
  const d = ok(await get(who, '/bar/order/get', { id }), '取订单')
  return [id, d.batches[0].items[0].id]
}
const pay = (who, orderId, method, amount) => post(who, '/bar/pay/pay', { orderId, method, amount })

before(async () => {
  ctx = await createShops(['A', 'B', 'C'], '交班测试')
  ;({ A, B, C } = ctx.shops)
  const a = await setup(A, 6)
  a.tables.forEach((id, i) => (t['a' + (i + 1)] = id))
  p.gt = a.gt
  const c = await setup(C, 2)
  c.tables.forEach((id, i) => (t['c' + (i + 1)] = id))
  p.cgt = c.gt
  // 收银的能交班、能退单赠送打折退款；服务员什么权限都没有
  cashier = await addStaff(A, '小周', { canVoid: true, canGift: true, discountFloor: 10, canRefund: true, canShift: true })
  waiter = await addStaff(A, '阿杰', {})
  t.boss = ok(await get(A, '/bar/shop/me'), '店主是谁').nickname
})
after(async () => { await ctx.cleanup() })

test('没人点开班就开始营业：系统自动开一班，备用金用固定备用金（没设是 0），记下是开台时开的', async () => {
  assert.equal(await current(C), null, '新店没有进行中的班')
  const id = ok(await post(C, '/bar/order/open', { tableId: t.c1, guests: 2 }), '开台')
  const shift = await current(C)
  assert.deepEqual([shift.status, shift.autoOpened, shift.autoAction, shift.report.floatAmount, shift.report.received], [0, true, '开台', 0, 0])
  ok(await post(C, '/bar/order/cancel', { id }), '撤台')
  const again = ok(await post(C, '/bar/order/open', { tableId: t.c2, guests: 2 }), '再开一张')
  assert.equal((await current(C)).id, shift.id, '已经有班了，不再另开')
  ok(await post(C, '/bar/order/cancel', { id: again }), '撤台')
})

test('开班：人人能点；已经开了不能再开；同时点五次只开一班', async () => {
  fail(await post(waiter, '/bar/shift/open', { floatAmount: -1 }), '备用金不能是负数')
  fail(await post(waiter, '/bar/shift/open', { floatAmount: 500.5 }), '备用金不能带小数')
  const results = await Promise.all(Array.from({ length: 5 }, () => post(waiter, '/bar/shift/open', { floatAmount: 50000 })))
  assert.equal(results.filter((r) => r.code === 0).length, 1, '没有交班权限的服务员也能开班；同时点五次，只开一班')
  fail(await post(cashier, '/bar/shift/open', { floatAmount: 50000 }), '已经开班了')
  const shift = await current(cashier)
  assert.deepEqual([shift.autoOpened, shift.autoAction, shift.openedByName, shift.report.floatAmount], [false, null, '阿杰', 50000])
  // 没有交班权限的人看得到开没开班，看不到钱
  const seen = await current(waiter)
  assert.equal(seen.id, shift.id)
  assert.equal(seen.report, null)
  t.shiftId = shift.id
})

test('一晚的账：收款、打折、赠送、退单、退款、现金支出，交班单上每个数都对', async () => {
  // 第一桌：两杯，打 9 折，应收 122.4。现金 100，微信 22.4
  const [o1] = await orderOn(waiter, t.a1, p.gt, 2)
  ok(await post(cashier, '/bar/pay/discount', { orderId: o1, discountRate: 90, reduceAmount: 0, wipeZero: false }), '9 折')
  const cash1 = ok(await pay(cashier, o1, CASH, 10000), '收现金 100')
  const scan = ok(await pay(cashier, o1, WECHAT, 2240), '出码 22.4')
  ok(await post(cashier, '/bar/pay/fake-confirm', { id: scan, method: WECHAT }), '客人付了')
  // 第二桌：三杯，送一杯、退一杯，应收 68，现金
  const [o2, item2] = await orderOn(waiter, t.a2, p.gt, 3)
  ok(await post(cashier, '/bar/order/gift-item', { itemId: item2, quantity: 1, reason: '熟客' }), '送一杯')
  ok(await post(cashier, '/bar/order/void-item', { itemId: item2, quantity: 1, reason: '点错了' }), '退一杯')
  ok(await pay(cashier, o2, CASH, 6800), '收现金 68')
  // 第一桌退 20 现金
  ok(await post(cashier, '/bar/pay/refund', { paymentId: cash1, amount: 2000, reason: '客人不满意' }), '退 20')
  // 第三桌：一杯，没结
  await orderOn(waiter, t.a3, p.gt, 1)
  // 现金支出：服务员也能记，要选类别；记错一笔再删掉，删掉的还在，划掉了
  fail(await post(waiter, '/bar/shift/expense-add', { amount: 8000, note: '买冰块' }), '要选类别')
  fail(await post(waiter, '/bar/shift/expense-add', { amount: 0, category: 2, note: '买冰块' }), '金额要大于 0')
  ok(await post(waiter, '/bar/shift/expense-add', { amount: 8000, category: 2, note: '买冰块' }), '阿杰买冰 80')
  const wrong = ok(await post(cashier, '/bar/shift/expense-add', { amount: 99900, category: 4, note: '记错了' }), '小周记错一笔')
  fail(await post(waiter, '/bar/shift/expense-delete', { id: wrong }), '阿杰删不了小周记的')
  ok(await post(cashier, '/bar/shift/expense-delete', { id: wrong }), '小周删掉自己记的')
  fail(await post(cashier, '/bar/shift/expense-delete', { id: wrong }), '删过的不能再删')
  // 备用金：开班以后只有店主能改，要带上是哪一班
  fail(await post(cashier, '/bar/shift/float', { shiftId: t.shiftId, floatAmount: 30000 }), '有交班权限的收银也改不了备用金')
  ok(await post(A, '/bar/shift/float', { shiftId: t.shiftId, floatAmount: 30000 }), '店主把备用金改成 300')

  const s = await current(cashier)
  const r = s.report
  assert.deepEqual([r.wechat, r.alipay, r.cash, r.groupon], [2240, 0, 10000 + 6800 - 2000, 0])
  assert.equal(r.received, 2240 + 14800, '实收 = 各种收款方式之和')
  assert.equal(r.orderCount, 2)
  assert.deepEqual([r.refundCount, r.refundAmount], [1, 2000])
  assert.deepEqual([r.discountCount, r.discountAmount], [1, 1360], '第一桌 9 折，优惠了 13.6')
  assert.deepEqual([r.rateCount, r.rateAmount, r.reduceAmount, r.wipeAmount], [1, 1360, 0, 0], '都是打折让的')
  assert.deepEqual([r.giftCount, r.giftAmount, r.voidCount, r.voidAmount, r.cancelCount], [1, 6800, 1, 6800, 0])
  assert.deepEqual([r.unpaidCount, r.unpaidAmount], [1, 6800], '第三桌没结')
  assert.deepEqual(r.unpaid.map((u) => [u.tableNo, u.remaining, u.reopened]), [['A3', 6800, false]], '没结的桌逐张列')
  assert.deepEqual([r.floatAmount, r.cashIn, r.cashRefund, r.cashExpense], [30000, 16800, 2000, 8000], '删掉的那笔不算')
  assert.equal(r.cashExpected, 30000 + 16800 - 2000 - 8000, '应有现金 = 备用金 + 现金收入 − 现金退款 − 现金支出')
  assert.equal(s.expenses.length, 2, '删掉的那笔还在')
  const [ice, gone] = s.expenses
  assert.deepEqual([ice.note, ice.amount, ice.category, ice.spentByName, ice.removedAt], ['买冰块', 8000, 2, '阿杰', null])
  assert.deepEqual([gone.amount, gone.removedByName, gone.canDelete], [99900, '小周', false], '写着谁删的')
  assert.ok(gone.removedAt > 0, '写着几点删的')
  // 备用金的改动：开班时阿杰填的 500 跟固定备用金（没设是 0）不一样，记一行；店主改成 300，再记一行
  assert.deepEqual(r.changes.map((c) => [c.field, c.stage, c.fromAmount, c.toAmount, c.changedByName]),
    [[1, 1, 0, 50000, '阿杰'], [1, 2, 50000, 30000, t.boss]])
  assert.deepEqual(s.changes, r.changes)
  // 业绩记在点单的人头上：酒是阿杰点的，结清的两桌应收 122.4 + 68，退了 20
  assert.equal(r.staff.length, 1)
  assert.deepEqual([r.staff[0].name, r.staff[0].amount, r.staff[0].orderCount], ['阿杰', 12240 + 6800 - 2000, 2])
  // 优惠、赠送、退单、退款都是小周做的
  assert.equal(r.operators.length, 1)
  const op = r.operators[0]
  assert.deepEqual([op.name, op.discountAmount, op.rateOff, op.giftAmount, op.voidAmount, op.refundAmount], ['小周', 1360, 1360, 6800, 6800, 2000])
  assert.deepEqual([r.adjusts.length, r.refunds.length], [2, 1], '退单赠送、退款逐条列')
  t.expected = r
})

test('交班：带上是哪一班，填实点的现金，算出差多少；同时点五次只交一次；交完这一班的数不再变', async () => {
  fail(await post(waiter, '/bar/shift/close', { shiftId: t.shiftId, cashCounted: 36800 }), '服务员不能交班')
  fail(await post(cashier, '/bar/shift/close', { shiftId: t.shiftId, cashCounted: -1 }), '实点现金不能是负数')
  fail(await post(cashier, '/bar/shift/close', { cashCounted: 36500 }), '要带上是哪一班')
  const results = await Promise.all(Array.from({ length: 5 }, () => post(cashier, '/bar/shift/close', { shiftId: t.shiftId, cashCounted: 36500 })))
  assert.equal(results.filter((r) => r.code === 0).length, 1, '同时点五次，只交一次')
  assert.ok(results.filter((r) => r.code !== 0).every((r) => r.code === SHIFT_CHANGED), '后面几次报"这一班已经交了"')
  assert.equal(await current(cashier), null, '交完班，没有进行中的班了')
  let closed = ok(await get(cashier, '/bar/shift/get', { id: t.shiftId }), '取交班单')
  assert.deepEqual([closed.status, closed.closedByName, closed.cashCounted, closed.cashDiff, closed.receivedAmount], [1, '小周', 36500, 36500 - 36800, 17040], '实点 365，应有 368，少了 3 元')
  assert.deepEqual(closed.report, t.expected, '存下来的交班单跟交班前看到的一样')
  // 交班之后，营业中的那几条路改不了已经交了的班
  fail(await post(A, '/bar/shift/float', { shiftId: t.shiftId, floatAmount: 0 }), '交了的班，营业中改备用金那条路改不了')
  fail(await post(cashier, '/bar/shift/expense-add', { amount: 100, category: 2, note: '买水果' }), '没有进行中的班，记不了支出')
  fail(await post(cashier, '/bar/shift/close', { shiftId: t.shiftId, cashCounted: 0 }), '交了的班不能再交')
  // 接着营业：自动开下一班；没结的那桌带了过来
  const [o4] = await orderOn(waiter, t.a4, p.gt, 1)
  ok(await pay(cashier, o4, CASH, 6800), '下一班收现金 68')
  const next = await current(cashier)
  assert.notEqual(next.id, t.shiftId)
  assert.deepEqual([next.autoOpened, next.autoAction, next.report.received, next.report.cashIn, next.report.orderCount, next.report.unpaidCount], [true, '开台', 6800, 6800, 1, 1])
  closed = ok(await get(cashier, '/bar/shift/get', { id: t.shiftId }), '再取上一班的交班单')
  assert.deepEqual(closed.report, t.expected, '下一班的钱不应该算进上一班')
  const list = ok(await get(cashier, '/bar/shift/list'), '取交班记录')
  assert.deepEqual([list.length, list[0].id, list[0].receivedAmount, list[0].cashDiff], [1, t.shiftId, 17040, -300])
  assert.equal(ok(await get(cashier, '/bar/shift/list', { beforeId: t.shiftId }), '往前翻').length, 0, '翻到头了')
})

test('别家店碰不到：看不到别家的班，也交不了、改不了别家的班', async () => {
  assert.equal(await current(B), null, 'B 店没有进行中的班')
  fail(await get(B, '/bar/shift/get', { id: t.shiftId }), 'B 店看不到 A 店的交班单')
  assert.equal(ok(await get(B, '/bar/shift/list'), 'B 店取交班记录').length, 0)
  const open = await currentShiftId(A)
  fail(await post(B, '/bar/shift/close', { shiftId: open, cashCounted: 0 }), 'B 店交不了 A 店的班')
  fail(await post(B, '/bar/shift/float', { shiftId: open, floatAmount: 0 }), 'B 店改不了 A 店的备用金')
  assert.equal((await current(cashier)).id, open, 'A 店进行中的班没受影响')
  fail(await get(waiter, '/bar/shift/list'), '没有权限的人看不了交班记录')
  ok(await get(A, '/bar/shift/list'), '店主能看')
})
