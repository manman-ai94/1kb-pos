// 自动开班的测试。重点：开台、点单、收款这些真做成了而当时没有班，才在同一个事务里自动开一班（用固定备用金，
// 记下当时在做什么、谁在做）；没做成的不开班；记现金支出要先开班；撤台、存酒不开班；开班人人能点；
// 没有班时几个人同时操作，只开出一班、没人报错。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules, currentShiftId, bizToday, sql } from './lib.mjs'

let ctx, A, B, cashier, waiter
const t = {}
const p = {}
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what) => assert.notEqual(r.code, 0, what)
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const current = async (who = A) => ok(await get(who, '/bar/shift/current'), '取当前的班')
const CASH = 3, WECHAT = 1, ALIPAY = 2
const SHIFT_ALREADY_OPEN = 1100008000, SHIFT_NOT_OPEN = 1100008001
// 交掉进行中的那一班（没有就算了），好让下一步在"没有班"的时候做
const closeShift = async () => {
  const id = await currentShiftId(A)
  if (id) ok(await post(A, '/bar/shift/close', { shiftId: id, cashCounted: 0 }), '交班')
  assert.equal(await current(), null, '现在没有班')
}
const noShift = async (what) => assert.equal(await current(), null, `${what}，不应该开出一班`)
// 开一张桌点几杯 68 的金汤力，返回 { id, itemId }
const orderOn = async (who, tableId, quantity = 1) => {
  const id = ok(await post(who, '/bar/order/open', { tableId, guests: 2 }), '开台')
  ok(await post(who, '/bar/order/place', { orderId: id, items: [{ productId: p.gt, quantity }] }), '点单')
  const d = ok(await get(who, '/bar/order/get', { id }), '取订单')
  return { id, itemId: d.batches[0].items[0].id }
}
const shiftCount = () => Number(sql(`select count(*) from bar_shift where tenant_id = ${Number(A.tenantId)}`)[0])

before(async () => {
  ctx = await createShops(['A', 'B'], '自动开班测试')
  ;({ A, B } = ctx.shops)
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  t.tables = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'A', start: 1, count: 16, seats: 4 }), '建桌台')
  const cat = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  p.gt = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建商品')
  cashier = await addStaff(A, '小周', { canVoid: true, canGift: true, discountFloor: 10, canRefund: true, canShift: true })
  waiter = await addStaff(A, '阿杰', { extPerms: { tableWineStoreOther: true } })
})
after(async () => { await ctx.cleanup() })

test('店主设了固定备用金 500：服务员开台时没有班，自动开一班，备用金 500，记下是开台时开的、谁开的、算哪一天', async () => {
  fail(await post(A, '/bar/shop/setting-save', { floatAmount: -1 }), '不能是负数')
  fail(await post(A, '/bar/shop/setting-save', { floatAmount: 100_000_01 }), '最多 10 万')
  fail(await post(waiter, '/bar/shop/setting-save', { floatAmount: 0 }), '服务员改不了门店设置')
  ok(await post(A, '/bar/shop/setting-save', { floatAmount: 50000 }), '店主设固定备用金 500')
  assert.equal(ok(await get(waiter, '/bar/shop/setting'), '服务员看门店设置').floatAmount, 50000, '登录了就能看')
  await noShift('还没开始营业')
  ok(await post(waiter, '/bar/order/open', { tableId: t.tables[0], guests: 2 }), '阿杰开台')
  const s = await current()
  assert.deepEqual([s.status, s.autoOpened, s.autoAction, s.openedByName, s.bizDate, s.overdue, s.report.floatAmount],
    [0, true, '开台', '阿杰', bizToday(), false, 50000])
  assert.deepEqual(s.changes, [], '自动开的班用的就是固定备用金，不记改动')
  assert.equal(ok(await get(waiter, '/bar/shop/me'), '我是谁').bizDate, bizToday(), '顶上的日期是今天的营业日')
})

test('没有班时，这些没做成的操作都不开班', async () => {
  // 先在一班里留下几张桌：A2 点了 3 杯、收了 50 现金；A3 结清了还没清台；A4 开着
  t.a2 = await orderOn(waiter, t.tables[1], 3)
  t.cash2 = ok(await post(cashier, '/bar/pay/pay', { orderId: t.a2.id, method: CASH, amount: 5000 }), '收 50')
  t.a3 = await orderOn(waiter, t.tables[2], 1)
  ok(await post(cashier, '/bar/pay/pay', { orderId: t.a3.id, method: CASH, amount: 6800 }), '收齐，结清了还没清台')
  t.a4 = await orderOn(waiter, t.tables[3], 1)
  await closeShift()
  fail(await post(waiter, '/bar/order/open', { tableId: t.tables[1], guests: 2 }), '给已开台的桌开台')
  await noShift('给已开台的桌开台')
  fail(await post(waiter, '/bar/order/open', { tableId: t.tables[2], guests: 2 }), '给已结清的桌开台')
  await noShift('给已结清、没清台的桌开台')
  const scan = ok(await post(cashier, '/bar/pay/pay', { orderId: t.a2.id, method: WECHAT, amount: 1000 }), '出码')
  await noShift('出码（客人还没付）')
  ok(await post(cashier, '/bar/pay/cancel-pending', { id: scan }), '客人没付，取消')
  await noShift('出码再取消')
  fail(await post(cashier, '/bar/pay/pay', { orderId: t.a2.id, method: CASH, amount: 999900 }), '收多了')
  await noShift('收款填多了')
  fail(await post(cashier, '/bar/pay/refund', { paymentId: t.cash2, amount: 9900, reason: '退多了' }), '退多了')
  await noShift('退款退多了')
  fail(await post(waiter, '/bar/order/move', { orderId: t.a4.id, tableId: t.tables[1] }), '换到有人的桌')
  await noShift('换到有人的桌')
})

test('没有班时：点单、退单、赠送、有收款单结清、反结账会自动开班，记下在做什么；记现金支出报"先开班"；0元零资金流结清、撤台、存酒不开班', async () => {
  const opens = async (what, fn) => {
    await closeShift()
    ok(await fn(), what)
    const s = await current()
    assert.ok(s, `${what}之后应该开了一班`)
    assert.deepEqual([s.autoOpened, s.autoAction, s.bizDate, s.report.floatAmount], [true, what, bizToday(), 50000], what)
  }
  await opens('点单', () => post(waiter, '/bar/order/place', { orderId: t.a2.id, items: [{ productId: p.gt, quantity: 1 }] }))
  await opens('退单', () => post(cashier, '/bar/order/void-item', { itemId: t.a2.itemId, quantity: 1, reason: '点错了' }))
  await opens('赠送', () => post(cashier, '/bar/order/gift-item', { itemId: t.a2.itemId, quantity: 1, reason: '熟客' }))
  // 1.5.0 P0-6：0 元零资金流单（paid==0 && refund==0 && credit==0）交班后结清不自动开新空班，记 bizDate=today, closed_shift_id=null
  const zero = await orderOn(waiter, t.tables[4], 1)
  ok(await post(cashier, '/bar/order/gift-item', { itemId: zero.itemId, quantity: 1, reason: '生日' }), '送掉')
  await closeShift()
  ok(await post(cashier, '/bar/pay/settle', { orderId: zero.id }), '0元纯赠单结清')
  await noShift('0元零资金流单结清')
  assert.deepEqual(sql(`select ifnull(closed_shift_id, 'null') from bar_order where id = ${Number(zero.id)} and tenant_id = ${Number(A.tenantId)}`), ['null'], '0元单无班结清不记班次')
  assert.deepEqual(sql(`select biz_date from bar_order_settle where order_id = ${Number(zero.id)} and tenant_id = ${Number(A.tenantId)} order by id desc limit 1`), [bizToday()], '0元单无班结清营业日记今天')
  // 有收款资金流的已按品付清留桌单，交班后结清仍自动开班
  const paidKeep = await orderOn(waiter, t.tables[15], 1)
  ok(await post(cashier, '/bar/pay/pay-items', { orderId: paidKeep.id, itemIds: [paidKeep.itemId], method: CASH }), '按品现金付清留桌')
  await opens('结清', () => post(cashier, '/bar/pay/settle', { orderId: paidKeep.id }))
  // A3 是之前那一班结清的，那一班交了，只有店主能反结账
  await opens('反结账', () => post(A, '/bar/order/reopen', { orderId: t.a3.id }))

  // 记现金支出：没班报"现在没有进行中的班"，也不替人开班
  await closeShift()
  const r = await post(waiter, '/bar/shift/expense-add', { amount: 1000, category: 2, note: '买冰块' })
  assert.equal(r.code, SHIFT_NOT_OPEN, `没班记不了现金支出：${r.code} ${r.msg}`)
  await noShift('记现金支出')

  // 撤台：点过酒、酒都退掉的单（在班里做），交班以后再撤台：不开班，也不记班次
  ok(await post(waiter, '/bar/shift/open', {}), '开班')
  const gone = await orderOn(waiter, t.tables[5], 1)
  ok(await post(cashier, '/bar/order/void-item', { itemId: gone.itemId, quantity: 1, reason: '点错了' }), '退掉')
  await closeShift()
  ok(await post(A, '/bar/shop-setting/params', { postpayAllowCancel: true }), '允许全退后结单撤台')
  ok(await post(waiter, '/bar/order/cancel', { id: gone.id }), '撤台')
  await noShift('撤台')
  assert.deepEqual(sql(`select ifnull(closed_shift_id, 'null') from bar_order where id = ${Number(gone.id)} and tenant_id = ${Number(A.tenantId)}`), ['null'], '没有班，撤台不记班次')

  // 存酒、取酒（开通了存酒）：不开班；记录上没有班次，营业日是今天
  await setModules(ctx.root, A, ['wine'])
  const [wine] = ok(await post(waiter, '/bar/wine/store', { customerName: '王先生', customerPhone: '13800006621', productName: '麦卡伦 12 年', remain: 100, count: 1, days: 30 }), '存酒')
  await noShift('存酒')
  ok(await post(waiter, '/bar/wine/take', { id: wine, remainAfter: 50, customerPhone: '13800006621' }), '取一些（整改 E：要报对客人的手机号）')
  await noShift('取酒')
  assert.deepEqual(sql(`select ifnull(shift_id, 'null'), biz_date from bar_wine_log where wine_id = ${Number(wine)} and tenant_id = ${Number(A.tenantId)} order by id`),
    [`null\t${bizToday()}`, `null\t${bizToday()}`], '存、取的记录上没有班次，营业日是今天')
  assert.equal(ok(await get(waiter, '/bar/wine/get', { id: wine }), '取存酒').daysLeft, 30, '到期日 = 今天的营业日 + 30 天')
})

test('开班人人能点：服务员能开；不填备用金用固定的；填的跟固定的不一样记一行"开班"；已经开了再开报错；五个人同时点只开一班', async () => {
  await closeShift()
  const id = ok(await post(waiter, '/bar/shift/open', {}), '没有任何权限的服务员开班，备用金不填')
  let s = await current()
  assert.deepEqual([s.id, s.autoOpened, s.autoAction, s.openedByName, s.bizDate, s.report.floatAmount, s.changes.length], [id, false, null, '阿杰', bizToday(), 50000, 0])
  const again = await post(cashier, '/bar/shift/open', {})
  assert.equal(again.code, SHIFT_ALREADY_OPEN, '已经开班了')
  await closeShift()
  ok(await post(waiter, '/bar/shift/open', { floatAmount: 0 }), '开班时备用金填 0')
  s = await current()
  assert.equal(s.report.floatAmount, 0)
  assert.deepEqual(s.changes.map((c) => [c.field, c.stage, c.fromAmount, c.toAmount, c.changedByName]), [[1, 1, 50000, 0, '阿杰']], '记一行"开班 ¥500 → ¥0"')
  assert.deepEqual(s.report.changes, s.changes, '交班单上也有')
  await closeShift()
  const five = await Promise.all([waiter, cashier, A, waiter, cashier].map((who) => post(who, '/bar/shift/open', { floatAmount: 50000 })))
  assert.equal(five.filter((r) => r.code === 0).length, 1, '五个人同时点，只开一班')
  assert.ok(five.filter((r) => r.code !== 0).every((r) => r.code === SHIFT_ALREADY_OPEN), '其余的报"已经开班了"')
})

test('没有班时几个人同时操作：开台、点单、收款、赠送一起来，全部成功、没人报错，只开出一班（连来三遍）', async () => {
  await closeShift()
  ok(await post(waiter, '/bar/shift/open', {}), '开班')
  // 留两张上一班没结的单
  const left = [await orderOn(waiter, t.tables[6], 5), await orderOn(waiter, t.tables[7], 5)]
  const empty = t.tables.slice(8, 13)
  for (let round = 1; round <= 3; round++) {
    await closeShift()
    const before = shiftCount()
    const results = await Promise.all([
      ...empty.map((tableId) => post(waiter, '/bar/order/open', { tableId, guests: 2 })),
      ...left.map((o) => post(waiter, '/bar/order/place', { orderId: o.id, items: [{ productId: p.gt, quantity: 1 }] })),
      ...left.map((o) => post(cashier, '/bar/pay/pay', { orderId: o.id, method: CASH, amount: 1000 })),
      post(cashier, '/bar/order/gift-item', { itemId: left[0].itemId, quantity: 1, reason: '熟客' })
    ])
    results.forEach((r, i) => assert.equal(r.code, 0, `第 ${round} 遍第 ${i + 1} 个操作失败：${r.code} ${r.msg}`))
    assert.equal(shiftCount() - before, 1, `第 ${round} 遍只开出一班`)
    const s = await current()
    assert.deepEqual([s.autoOpened, s.report.cashIn], [true, 2000], `第 ${round} 遍的两笔现金都记在这一班`)
    // 撤掉这一遍开的 5 张桌，下一遍接着用
    for (const r of results.slice(0, empty.length)) ok(await post(waiter, '/bar/order/cancel', { id: r.data }), '撤台')
  }
})

test('客人扫码付钱时没有班：自动开班，开班人记出码的人', async () => {
  await closeShift()
  ok(await post(waiter, '/bar/shift/open', {}), '开班')
  const o = await orderOn(waiter, t.tables[13], 1)
  const scan = ok(await post(cashier, '/bar/pay/pay', { orderId: o.id, method: WECHAT, amount: 6800 }), '小周出码')
  await closeShift()
  ok(await post(A, '/bar/pay/fake-confirm', { id: scan, method: ALIPAY }), '客人用支付宝付了')
  const s = await current()
  assert.deepEqual([s.autoOpened, s.autoAction, s.openedByName], [true, '到账', '小周'], '开班人是出码的小周，不是点"模拟顾客已付"的店主')
  assert.deepEqual([s.report.alipay, s.report.received], [6800, 6800])
})

test('B 店的固定备用金不影响 A 店', async () => {
  ok(await post(B, '/bar/shop/setting-save', { floatAmount: 80000 }), 'B 店设 800')
  assert.equal(ok(await get(A, '/bar/shop/setting'), 'A 店的设置').floatAmount, 50000)
  assert.equal(ok(await get(B, '/bar/shop/setting'), 'B 店的设置').floatAmount, 80000)
  await closeShift()
  ok(await post(waiter, '/bar/order/open', { tableId: t.tables[14], guests: 2 }), 'A 店开台')
  assert.equal((await current()).report.floatAmount, 50000, 'A 店自动开的班用 A 店的 500')
  ok(await post(B, '/bar/shift/open', {}), 'B 店开班，备用金不填')
  assert.equal((await current(B)).report.floatAmount, 80000, 'B 店用 B 店的 800')
})
