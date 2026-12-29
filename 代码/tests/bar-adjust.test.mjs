// 退单、赠送、退款和工作台的测试。重点还是钱：退完、送完、退款之后每一个数都要对得上，而且别家店碰不到。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules } from './lib.mjs'

let ctx, A, B, C, staff, c1, c2
const t = {}
const p = {}
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what) => assert.notEqual(r.code, 0, what)
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const info = async (who, orderId) => ok(await get(who, '/bar/pay/info', { orderId }), '取账')
const detail = async (who, id) => ok(await get(who, '/bar/order/get', { id }), '取订单')
const open = async (who, tableId) => ok(await post(who, '/bar/order/open', { tableId, guests: 2, staffId: who.userId }), '开台')
const place = async (who, orderId, items) => ok(await post(who, '/bar/order/place', { orderId, items }), '点单')
// 开一张桌并点好酒，返回 [订单编号, 这一轮里每样酒的编号]
const orderWith = async (who, tableId, items) => {
  const id = await open(who, tableId)
  const batchId = await place(who, id, items)
  const d = await detail(who, id)
  return [id, d.batches.find((b) => b.id === batchId).items.map((i) => i.id), batchId]
}
const voidItem = (who, itemId, quantity, reason = '点错了') => post(who, '/bar/order/void-item', { itemId, quantity, reason })
const giftItem = (who, itemId, quantity, reason = '熟客') => post(who, '/bar/order/gift-item', { itemId, quantity, reason })
const pay = (who, orderId, method, amount) => post(who, '/bar/pay/pay', { orderId, method, amount })
const refund = (who, paymentId, amount, reason = '客人不满意') => post(who, '/bar/pay/refund', { paymentId, amount, reason })
const CASH = 3, WECHAT = 1
// 每一本账都要对得上
const checkBooks = (i) => {
  const received = i.payments.filter((x) => x.status === 1)
  const refunded = i.refunds.reduce((s, x) => s + x.amount, 0)
  assert.equal(i.refunded, refunded, '退回去的钱应该等于每一笔退款之和')
  assert.equal(received.reduce((s, x) => s + x.refundedAmount, 0), refunded, '每笔收款上记的"已退"加起来，应该等于退款之和')
  assert.equal(i.paid, received.reduce((s, x) => s + x.amount, 0) - refunded, '已收应该等于收到的减去退掉的')
  for (const x of received) assert.ok(x.refundedAmount <= x.amount, '一笔钱不能退得比收的还多')
  assert.ok(i.paid >= 0)
}
// 这个文件里的店员能退单、能赠送、能打折，不能退款、不能看营业数和账。谁能做什么的测试在 bar-staff.test.mjs
const newStaff = (shop, nickname) => addStaff(shop, nickname, { canVoid: true, canGift: true, discountFloor: 10 })
const setup = async (shop, count) => {
  const areaId = ok(await post(shop, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(shop, '/bar/table/batch-create', { areaId, prefix: 'A', start: 1, count, seats: 4 }), '建桌台')
  const cat = ok(await post(shop, '/bar/category/create', { name: '招牌' }), '建分类')
  const mk = async (name, price) => ok(await post(shop, '/bar/product/create', { categoryId: cat, name, price }), '建商品')
  return { tables: ids, gt: await mk('金汤力', 6800), old: await mk('古典', 7800), odd: await mk('零头酒', 6850) }
}

before(async () => {
  ctx = await createShops(['A', 'B', 'C'], '退单测试')
  ;({ A, B, C } = ctx.shops)
  const a = await setup(A, 12)
  a.tables.forEach((id, i) => (t['a' + (i + 1)] = id))
  Object.assign(p, { gt: a.gt, old: a.old, odd: a.odd })
  const b = await setup(B, 1)
  t.b1 = b.tables[0]
  const c = await setup(C, 4)
  c.tables.forEach((id, i) => (t['c' + (i + 1)] = id))
  Object.assign(p, { cgt: c.gt, cold: c.old, codd: c.odd })
  // 工作台上"我的业绩"、老板工作台上每个人的业绩收进了业绩和提成模块（整改 B），C 店对这些数，先开通
  await setModules(ctx.root, C, ['perf'])
  staff = await newStaff(A, '小周')
  c1 = await newStaff(C, '小周')
  c2 = await newStaff(C, '阿杰')
})
after(async () => { await ctx.cleanup() })

test('退单：退掉一份，合计变少；不能退得比点的多；要写原因', async () => {
  const [id, [gt]] = await orderWith(staff, t.a1, [{ productId: p.gt, quantity: 3 }, { productId: p.old, quantity: 1 }])
  assert.equal((await info(staff, id)).total, 28200)
  ok(await voidItem(staff, gt, 1), '店员退一份')
  const d = await detail(staff, id)
  const item = d.batches[0].items.find((i) => i.id === gt)
  assert.equal(item.quantity, 3, '点了几份不改')
  assert.equal(item.voidQuantity, 1)
  assert.equal(item.amount, 13600)
  assert.equal(d.batches[0].itemCount, 3, '这一轮要出品的少一份')
  assert.equal(d.batches[0].amount, 21400)
  assert.equal(d.amount, 21400)
  assert.equal((await info(staff, id)).total, 21400)
  fail(await voidItem(staff, gt, 3), '只剩 2 份，不能退 3 份')
  fail(await voidItem(staff, gt, 0), '不能退 0 份')
  fail(await post(staff, '/bar/order/void-item', { itemId: gt, quantity: 1.5, reason: '点错了' }), '不能退半份')
  fail(await voidItem(staff, gt, 1, '   '), '原因不能空着')
  fail(await voidItem(staff, 99999999, 1), '不存在的酒')
  assert.equal((await info(staff, id)).total, 21400, '失败的操作不应该动到账')
})

test('赠送：送的那份不收钱，但还是要出品；送出去的也能再退掉', async () => {
  const [id, [old]] = await orderWith(staff, t.a2, [{ productId: p.old, quantity: 2 }])
  ok(await giftItem(staff, old, 1), '店员送一份')
  let d = await detail(staff, id)
  assert.equal(d.batches[0].items[0].giftQuantity, 1)
  assert.equal(d.batches[0].items[0].amount, 7800)
  assert.equal(d.batches[0].itemCount, 2, '送的酒照样要出品')
  assert.equal(d.amount, 7800)
  fail(await giftItem(staff, old, 2), '只剩 1 份在收钱，不能送 2 份')
  fail(await giftItem(staff, old, 1, ''), '赠送要写原因')
  ok(await voidItem(staff, old, 2), '两份都退掉，其中一份是送的')
  d = await detail(staff, id)
  assert.deepEqual([d.batches[0].items[0].voidQuantity, d.batches[0].items[0].giftQuantity, d.batches[0].items[0].amount], [2, 0, 0])
  assert.equal(d.batches[0].itemCount, 0)
  assert.equal(d.amount, 0)
})

test('整轮都退掉之后这张桌可以撤台；送过酒的不能撤（2026-12-09 起下单就算出品，不进待出品）', async () => {
  const [id, [gt], batchId] = await orderWith(staff, t.a3, [{ productId: p.gt, quantity: 1 }])
  const pending = async () => ok(await get(staff, '/bar/order/pending-batches'), '取待出品').map((b) => b.id)
  assert.ok(!(await pending()).includes(batchId), '下单就算出品，不在待出品里')
  fail(await post(staff, '/bar/order/cancel', { id }), '单上还有酒，不能撤台')
  ok(await voidItem(staff, gt, 1), '退掉')
  assert.ok(!(await pending()).includes(batchId))
  const mine = ok(await get(staff, '/bar/order/open-list'), '取进行中的单').find((o) => o.id === id)
  assert.equal(mine.pendingBatchCount, 0)
  assert.equal(mine.itemCount, 0)
  ok(await post(A, '/bar/shop-setting/params', { postpayAllowCancel: true }), '允许全退后结单撤台')
  ok(await post(staff, '/bar/order/cancel', { id }), '全退掉了可以撤台')
  assert.equal((await detail(staff, id)).status, 2)

  const [id2, [old]] = await orderWith(staff, t.a3, [{ productId: p.old, quantity: 1 }])
  ok(await giftItem(staff, old, 1), '送掉')
  assert.equal((await info(staff, id2)).total, 0)
  fail(await post(staff, '/bar/order/cancel', { id: id2 }), '酒已经送出去了，不能靠撤台抹掉')
  ok(await post(staff, '/bar/pay/settle', { orderId: id2 }), '应收是 0，直接结清')
  assert.equal((await info(staff, id2)).status, 1)
})

test('收过钱之后：退单不能退成多收了客人的钱；正好收齐就自动结清', async () => {
  const [id, [gt]] = await orderWith(staff, t.a4, [{ productId: p.gt, quantity: 2 }])
  ok(await pay(staff, id, CASH, 6800), '先收一份的钱')
  fail(await voidItem(staff, gt, 2), '已经收了 68，全退掉就成了多收')
  assert.equal((await info(staff, id)).total, 13600, '失败的退单不应该动到账')
  ok(await voidItem(staff, gt, 1), '退一份，正好等于已收')
  const i = await info(staff, id)
  assert.equal(i.status, 1, '正好收齐，应该自动结清')
  assert.deepEqual([i.total, i.payable, i.paid, i.remaining], [6800, 6800, 6800, 0])
  checkBooks(i)
  fail(await voidItem(staff, gt, 1), '结清的单不能再退单')
  fail(await giftItem(staff, gt, 1), '结清的单不能再赠送')
})

test('有扫码在等客人付的时候，不能退单也不能赠送', async () => {
  const [id, [gt]] = await orderWith(staff, t.a5, [{ productId: p.gt, quantity: 2 }])
  const paymentId = ok(await pay(staff, id, WECHAT, 13600), '出码')
  fail(await voidItem(staff, gt, 1), '扫码在等，不能退单')
  fail(await giftItem(staff, gt, 1), '扫码在等，不能赠送')
  ok(await post(staff, '/bar/pay/cancel-pending', { id: paymentId }), '取消这笔扫码')
  ok(await voidItem(staff, gt, 1), '取消之后可以退')
  assert.equal((await info(staff, id)).total, 6800)
})

test('退款：只有店主能退；可以只退一部分；不能退多；要写原因', async () => {
  const [id] = await orderWith(staff, t.a6, [{ productId: p.gt, quantity: 1 }])
  const paymentId = ok(await pay(staff, id, CASH, 6800), '收现金')
  assert.equal((await info(staff, id)).status, 1)
  fail(await refund(staff, paymentId, 1000), '店员不能退款')
  fail(await refund(A, paymentId, 1000, ' '), '退款要写原因')
  fail(await refund(A, paymentId, 0), '不能退 0 元')
  fail(await refund(A, paymentId, 6801), '不能退得比收的多')
  ok(await refund(A, paymentId, 3000), '店主退 30')
  let i = await info(staff, id)
  assert.deepEqual([i.status, i.payable, i.paid, i.refunded, i.remaining], [1, 6800, 3800, 3000, 0], '结清的单退了款还是结清的')
  assert.equal(i.payments[0].refundedAmount, 3000)
  assert.equal(i.refunds.length, 1)
  assert.equal(i.refunds[0].reason, '客人不满意')
  checkBooks(i)
  fail(await refund(A, paymentId, 3801), '只剩 38 能退')
  ok(await refund(A, paymentId, 3800), '把剩下的退完')
  fail(await refund(A, paymentId, 1), '已经退完了')
  i = await info(staff, id)
  assert.deepEqual([i.paid, i.refunded], [0, 6800])
  checkBooks(i)
  t.refunded = { id, paymentId }
})

test('没结清的单退了款，还差的钱变多，可以改优惠、接着收', async () => {
  const [id] = await orderWith(staff, t.a7, [{ productId: p.gt, quantity: 2 }])
  const paymentId = ok(await pay(staff, id, CASH, 5000), '先收 50')
  fail(await post(staff, '/bar/pay/discount', { orderId: id, discountRate: 90, reduceAmount: 0, wipeZero: false }), '收过钱，优惠不能改')
  ok(await refund(A, paymentId, 5000, '收错了'), '店主把这笔退掉')
  let i = await info(staff, id)
  assert.deepEqual([i.status, i.paid, i.refunded, i.remaining], [0, 0, 5000, 13600])
  checkBooks(i)
  ok(await post(staff, '/bar/pay/discount', { orderId: id, discountRate: 90, reduceAmount: 0, wipeZero: false }), '钱都退了，优惠又能改了')
  fail(await pay(staff, id, CASH, 12241), '不能收多')
  ok(await pay(staff, id, CASH, 12240), '收齐')
  i = await info(staff, id)
  assert.deepEqual([i.status, i.payable, i.paid, i.remaining], [1, 12240, 12240, 0])
  checkBooks(i)
})

test('六个请求同时退同一笔钱，只成功一个', async () => {
  const [id] = await orderWith(staff, t.a8, [{ productId: p.old, quantity: 1 }])
  const paymentId = ok(await pay(staff, id, CASH, 7800), '收现金')
  const results = await Promise.all(Array.from({ length: 6 }, () => refund(A, paymentId, 7800)))
  assert.equal(results.filter((r) => r.code === 0).length, 1, '同一笔钱只能全额退一次')
  const i = await info(staff, id)
  assert.equal(i.refunded, 7800)
  checkBooks(i)
})

test('六个请求同时点"客人已付"，这笔钱只算一次', async () => {
  const [id] = await orderWith(staff, t.a11, [{ productId: p.gt, quantity: 2 }])
  const paymentId = ok(await pay(staff, id, WECHAT, 6800), '出码收一半')
  const results = await Promise.all(Array.from({ length: 6 }, () => post(staff, '/bar/pay/fake-confirm', { id: paymentId, method: WECHAT })))
  assert.equal(results.filter((r) => r.code === 0).length, 1, '同一笔扫码只能到账一次')
  const i = await info(staff, id)
  assert.deepEqual([i.paid, i.remaining, i.status], [6800, 6800, 0])
  checkBooks(i)
})

test('八个请求同时退同一样酒，退不出比点的还多的份数', async () => {
  const [id, [gt]] = await orderWith(staff, t.a9, [{ productId: p.gt, quantity: 3 }])
  const results = await Promise.all(Array.from({ length: 8 }, () => voidItem(staff, gt, 1)))
  assert.equal(results.filter((r) => r.code === 0).length, 3, '点了 3 份，最多成功 3 次')
  const d = await detail(staff, id)
  assert.deepEqual([d.batches[0].items[0].voidQuantity, d.batches[0].items[0].amount, d.amount], [3, 0, 0])
})

test('别家店碰不到：退不了别家的酒、送不了、退不了别家的钱，也看不到别家结清的单', async () => {
  const [id, [gt]] = await orderWith(staff, t.a10, [{ productId: p.gt, quantity: 2 }])
  fail(await voidItem(B, gt, 1), 'B 店不能退 A 店的酒')
  fail(await giftItem(B, gt, 1), 'B 店不能送 A 店的酒')
  fail(await refund(B, t.refunded.paymentId, 1), 'B 店不能退 A 店的钱')
  assert.equal((await info(staff, id)).total, 13600, 'A 店的账不应该被动到')
  const closedA = ok(await get(staff, '/bar/order/closed-list'), 'A 店取今日结清的单')
  assert.ok(closedA.some((o) => o.id === t.refunded.id))
  assert.equal(ok(await get(B, '/bar/order/closed-list'), 'B 店取今日结清的单').length, 0)
  const boss = ok(await get(B, '/bar/work/boss'), 'B 店老板看工作台')
  assert.deepEqual([boss.today, boss.week, boss.month, boss.orderCount, boss.giftCount, boss.voidCount, boss.refundCount], [0, 0, 0, 0, 0, 0, 0])
  assert.equal(boss.staff.length, 0)
})

// ---------- 工作台的数。单独用一家店（C 店，开通了业绩和提成），数才能一分一分对 ----------

// 工作台上"我的业绩"是本班的（还多回一个 shiftId），这里只对业绩和单数
const mine = async (who) => { const m = ok(await get(who, '/bar/work/mine'), '取我的业绩'); return { amount: m.amount, orderCount: m.orderCount } }
const board = async () => ok(await get(C, '/bar/work/boss'), '取老板工作台')
const sum = (list) => list.reduce((s, x) => s + x, 0)
const method = (b, m) => (b.methods.find((x) => x.method === m) || { amount: 0 }).amount
const perf = (b, who) => (b.staff.find((x) => x.userId === who.id) || { amount: 0, orderCount: 0 })

test('业绩：结清才算，按各人点的酒把应收摊开，一分不差', async () => {
  // 小周点一杯 68，阿杰点一杯 68.5，打 8.5 折：应收 116.03（v1.4.0 K2：通过并台构造单桌双营销归属）
  const id = await open(c1, t.c1)
  await place(c1, id, [{ productId: p.cgt, quantity: 1 }])
  const idOther = await open(c2, t.c2)
  await place(c2, idOther, [{ productId: p.codd, quantity: 1 }])
  ok(await post(c1, '/bar/order/merge', { fromId: idOther, toId: id }), '并台合并两人酒水')
  ok(await post(c1, '/bar/pay/discount', { orderId: id, discountRate: 85, reduceAmount: 0, wipeZero: false }), '8.5 折')
  assert.equal((await info(c1, id)).payable, 11603)
  t.c1cash = ok(await pay(c1, id, CASH, 5000), '收 50 现金')
  assert.equal((await mine(c1)).amount, 0, '还没结清，不算业绩')
  let b = await board()
  assert.equal(b.today, 5000, '钱已经收到了，实收要算')
  assert.equal(b.staff.length, 0)
  const scan = ok(await pay(c1, id, WECHAT, 6603), '剩下的出码')
  ok(await post(c1, '/bar/pay/fake-confirm', { id: scan, method: WECHAT }), '客人付了')
  assert.equal((await info(c1, id)).status, 1)
  // 116.03 按 6800 : 6850 摊：5780.25 和 5822.75，各自舍掉零头后还差 1 分，补给零头大的阿杰
  assert.deepEqual(await mine(c1), { amount: 5780, orderCount: 1 })
  assert.deepEqual(await mine(c2), { amount: 5823, orderCount: 1 })
  b = await board()
  assert.equal(b.today, 11603)
  assert.equal(b.week, 11603)
  assert.equal(b.month, 11603)
  assert.equal(b.orderCount, 1)
  assert.equal(sum(b.hourly), 11603, '每个钟头加起来应该等于今天的实收')
  assert.equal(method(b, CASH), 5000)
  assert.equal(method(b, WECHAT), 6603)
  assert.equal(sum(b.staff.map((s) => s.amount)), 11603, '每个人的业绩加起来应该等于结清的单的应收')
  assert.equal(b.staff[0].name, '阿杰', '业绩高的排前面')
  t.c1order = id
})

test('送的酒不算业绩，老板看得到今天送了多少', async () => {
  const [id, [old]] = await orderWith(c1, t.c2, [{ productId: p.cold, quantity: 2 }])
  ok(await giftItem(c1, old, 1), '送一杯')
  ok(await pay(c1, id, CASH, 7800), '收另一杯的钱')
  assert.deepEqual(await mine(c1), { amount: 13580, orderCount: 2 })
  const b = await board()
  assert.deepEqual([b.giftCount, b.giftAmount], [1, 7800])
  assert.equal(b.today, 19403)
})

test('挂着没结的单：收到的钱算实收，不算业绩；这时候退掉也不扣业绩', async () => {
  const [id] = await orderWith(c2, t.c3, [{ productId: p.cgt, quantity: 1 }])
  const paymentId = ok(await pay(c2, id, CASH, 3000), '先收 30')
  assert.equal((await mine(c2)).amount, 5823)
  assert.equal((await board()).today, 22403)
  ok(await refund(C, paymentId, 3000, '收错了'), '退掉')
  const b = await board()
  assert.equal(b.today, 19403)
  assert.deepEqual([b.refundCount, b.refundAmount], [1, 3000])
  assert.equal(sum(b.staff.map((s) => s.amount)), 19403, '没结清时退的钱不应该扣业绩')
  t.c3order = id
})

test('结清之后退的钱，从原来那几个人的业绩里按比例扣回去', async () => {
  ok(await refund(C, t.c1cash, 2000), '第一张单退 20')
  // 20 元按 6800 : 6850 摊：996.34 和 1003.66，舍掉零头后还差 1 分，补给零头大的阿杰
  assert.equal((await mine(c1)).amount, 13580 - 996)
  assert.equal((await mine(c2)).amount, 5823 - 1004)
  const b = await board()
  assert.equal(b.today, 17403)
  assert.equal(method(b, CASH), 5000 + 7800 + 3000 - 3000 - 2000)
  assert.equal(method(b, WECHAT), 6603)
  assert.equal(sum(b.methods.map((m) => m.amount)), b.today, '各种收款方式加起来应该等于今天的实收')
  assert.equal(sum(b.hourly), b.today)
  assert.equal(sum(b.staff.map((s) => s.amount)), 17403)
  assert.deepEqual([b.refundCount, b.refundAmount], [2, 5000])
  const closed = ok(await get(c1, '/bar/order/closed-list'), '店员看今日结清的单')
  assert.equal(closed.length, 2)
  assert.deepEqual([closed.find((o) => o.id === t.c1order).payAmount, closed.find((o) => o.id === t.c1order).refundAmount], [11603, 2000])
})

test('退单记在老板的工作台上；店员看不了营业数', async () => {
  const d = await detail(c2, t.c3order)
  ok(await voidItem(c2, d.batches[0].items[0].id, 1, '客人不要了'), '退单')
  const b = await board()
  assert.deepEqual([b.voidCount, b.voidAmount], [1, 6800])
  fail(await get(c1, '/bar/work/boss'), '店员不能看老板的工作台')
  const open = ok(await get(c1, '/bar/order/open-list'), '取进行中的单').find((o) => o.id === t.c3order)
  assert.equal(open.unpaid, 0)
})
