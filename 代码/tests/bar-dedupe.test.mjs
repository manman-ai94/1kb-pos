// 防重复的测试：同一个人连点两下、网络重试，不能当成两次（"确认退款 30"点了两下就退了 60）。
// 收款、退款、退单、赠送、点单带一个操作编号（requestId），同一个编号只做一次，第二次原样回上一次的结果。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, rid } from './lib.mjs'

let ctx, A, zhou
const t = {}
const p = {}
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const failWith = (r, code, what) => assert.equal(r.code, code, `${what}：应该报 ${code}，实际是 ${r.code} ${r.msg}`)
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const CASH = 3, WECHAT = 1
const REQUEST_ID_REUSED = 1100017001
const open = async (tableId) => ok(await post(zhou, '/bar/order/open', { tableId, guests: 2 }), '开台')
const place = (orderId, items, requestId) => post(zhou, '/bar/order/place', { orderId, items, requestId })
const pay = (orderId, method, amount, requestId) => post(zhou, '/bar/pay/pay', { orderId, method, amount, requestId })
const refund = (paymentId, amount, requestId) => post(zhou, '/bar/pay/refund', { paymentId, amount, reason: '客人不满意', requestId })
const voidItem = (itemId, quantity, requestId) => post(zhou, '/bar/order/void-item', { itemId, quantity, reason: '点错了', requestId })
const giftItem = (itemId, quantity, requestId) => post(zhou, '/bar/order/gift-item', { itemId, quantity, reason: '熟客', requestId })
const info = async (orderId) => ok(await get(zhou, '/bar/pay/info', { orderId }), '取账')
const detail = async (id) => ok(await get(zhou, '/bar/order/get', { id }), '取订单')
const GT = () => [{ productId: p.gt, quantity: 1 }]

before(async () => {
  ctx = await createShops(['A'], '防重复测试')
  ;({ A } = ctx.shops)
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'A', start: 1, count: 16, seats: 4 }), '建桌台')
  ids.forEach((id, i) => (t['a' + (i + 1)] = id))
  const cat = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  p.gt = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建商品')
  p.old = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '古典', price: 7800 }), '建商品')
  zhou = await addStaff(A, '小周', { canVoid: true, canGift: true, canRefund: true })
})
after(async () => { await ctx.cleanup() })

test('点单：同一个编号发两次只下一轮，第二次回同一轮；五个同时发也只下一轮；换了酒报错；不同编号各下各的', async () => {
  const id = await open(t.a1)
  const r1 = rid()
  const b1 = ok(await place(id, GT(), r1), '下单')
  assert.equal(ok(await place(id, GT(), r1), '同一个编号再发一次'), b1, '回的是同一轮')
  const r2 = rid()
  const many = await Promise.all(Array.from({ length: 5 }, () => place(id, [{ productId: p.old, quantity: 2 }], r2)))
  many.forEach((r) => ok(r, '同时发'))
  assert.equal(new Set(many.map((r) => r.data)).size, 1, '五个都回同一轮')
  failWith(await place(id, [{ productId: p.old, quantity: 1 }], r1), REQUEST_ID_REUSED, '同一个编号换了酒')
  const b3 = ok(await place(id, GT(), rid()), '新编号再下一轮')
  assert.notEqual(b3, b1)
  const d = await detail(id)
  assert.equal(d.batches.length, 3, '一共只下了三轮')
  assert.equal(d.amount, 6800 + 7800 * 2 + 6800)
  // 同一个编号拿到另一张单上用
  const other = await open(t.a2)
  failWith(await place(other, GT(), r1), REQUEST_ID_REUSED, '同一个编号用在别的单上')
  assert.equal((await detail(other)).batches.length, 0)
})

test('在已结清的桌上再点（接新单），重试同一个编号回同一轮，不会再接一张', async () => {
  const old = await open(t.a3)
  ok(await place(old, GT(), rid()), '点单')
  ok(await pay(old, CASH, 6800, rid()), '收齐')
  const r = rid()
  const b = ok(await place(old, GT(), r), '在已结清的桌上加单')
  assert.equal(ok(await place(old, GT(), r), '重试'), b, '旧单已经不占桌了，重试照样回同一轮')
  const rows = ok(await get(zhou, '/bar/order/open-list'), '取桌台').filter((o) => o.tableId === t.a3 && o.onTable)
  assert.equal(rows.length, 1)
  assert.equal((await detail(rows[0].id)).batches.length, 1, '只接了一张新单、一轮')
})

test('收现金：同一个编号点两下只收一次；五个同时发也只收一次；换了金额报错；收齐结清了重试也回原来那笔', async () => {
  const id = await open(t.a4)
  ok(await place(id, [{ productId: p.gt, quantity: 2 }], rid()), '点单')
  const r1 = rid()
  const pid = ok(await pay(id, CASH, 1000, r1), '收 10 元')
  assert.equal(ok(await pay(id, CASH, 1000, r1), '同一个编号再点一下'), pid, '回的是同一笔')
  assert.equal((await info(id)).paid, 1000, '只收了一次')
  const r2 = rid()
  const many = await Promise.all(Array.from({ length: 5 }, () => pay(id, CASH, 2000, r2)))
  many.forEach((r) => ok(r, '同时发'))
  assert.equal(new Set(many.map((r) => r.data)).size, 1)
  assert.equal((await info(id)).paid, 3000, '五个同时发也只收了一次')
  failWith(await pay(id, CASH, 1500, r1), REQUEST_ID_REUSED, '同一个编号换了金额')
  const r3 = rid()
  const last = ok(await pay(id, CASH, 10600, r3), '收齐')
  const i = await info(id)
  assert.deepEqual([i.status, i.paid, i.payments.length], [1, 13600, 3])
  assert.equal(ok(await pay(id, CASH, 10600, r3), '结清以后重试'), last, '单子已经结清了，重试照样回原来那笔，不报"这张单已经结束了"')
})

test('退款：同一个编号点两下只退一次；五个同时发也只退一次；换了金额、换了收款都报错', async () => {
  const id = await open(t.a5)
  ok(await place(id, [{ productId: p.gt, quantity: 2 }], rid()), '点单')
  const a = ok(await pay(id, CASH, 6800, rid()), '收一半')
  const b = ok(await pay(id, CASH, 6800, rid()), '收齐')
  const r1 = rid()
  const f = ok(await refund(a, 3000, r1), '退 30')
  assert.equal(ok(await refund(a, 3000, r1), '同一个编号再点一下'), f, '回的是同一笔退款')
  assert.equal((await info(id)).refunded, 3000, '只退了 30，没退成 60')
  const r2 = rid()
  const many = await Promise.all(Array.from({ length: 5 }, () => refund(a, 1000, r2)))
  many.forEach((r) => ok(r, '同时发'))
  assert.equal((await info(id)).refunded, 4000)
  failWith(await refund(a, 2000, r1), REQUEST_ID_REUSED, '同一个编号换了金额')
  failWith(await refund(b, 3000, r1), REQUEST_ID_REUSED, '同一个编号退另一笔')
  const i = await info(id)
  assert.deepEqual([i.refunded, i.refunds.length, i.payments.find((x) => x.id === b).refundedAmount], [4000, 2, 0])
})

test('退单、赠送：同一个编号点两下只做一次；五个同时发也只做一次；换了份数报错', async () => {
  const id = await open(t.a6)
  const batchId = ok(await place(id, [{ productId: p.gt, quantity: 5 }], rid()), '点 5 杯')
  const item = (await detail(id)).batches.find((x) => x.id === batchId).items[0]
  const r1 = rid()
  ok(await voidItem(item.id, 1, r1), '退一杯')
  ok(await voidItem(item.id, 1, r1), '同一个编号再点一下')
  const r2 = rid()
  ;(await Promise.all(Array.from({ length: 5 }, () => giftItem(item.id, 1, r2)))).forEach((r) => ok(r, '同时送'))
  let d = (await detail(id)).batches[0].items[0]
  assert.deepEqual([d.voidQuantity, d.giftQuantity, d.amount], [1, 1, 6800 * 3], '只退了一杯、只送了一杯')
  failWith(await voidItem(item.id, 2, r1), REQUEST_ID_REUSED, '同一个编号换了份数')
  failWith(await giftItem(item.id, 1, r1), REQUEST_ID_REUSED, '同一个编号从退单换成赠送')
  ok(await voidItem(item.id, 1, rid()), '新编号再退一杯')
  d = (await detail(id)).batches[0].items[0]
  assert.deepEqual([d.voidQuantity, d.giftQuantity], [2, 1])
  // 退送明细要有交班权限或者能看营业数（整改 B），小周都没有，店主来看。这三次都没退到送出去的那一杯，不拆记录
  const log = ok(await get(A, '/bar/order/day-log'), '取今天的明细').adjusts.filter((x) => x.orderId === id)
  assert.equal(log.length, 3, '明细里只有三条')
})

test('出码再取消、再出码（新编号）是一笔新的等待支付；不带编号的照常各做各的', async () => {
  const id = await open(t.a7)
  ok(await place(id, GT(), rid()), '点单')
  const r1 = rid()
  const first = ok(await pay(id, WECHAT, 6800, r1), '出码')
  ok(await post(zhou, '/bar/pay/cancel-pending', { id: first }), '客人没付，取消')
  const second = ok(await pay(id, WECHAT, 6800, rid()), '再出码（新编号）')
  assert.notEqual(second, first)
  let i = await info(id)
  assert.deepEqual(i.payments.map((x) => [x.id, x.status]), [[first, 2], [second, 0]], '一笔已取消、一笔在等')
  ok(await post(zhou, '/bar/pay/cancel-pending', { id: second }), '取消')
  // 不带编号的：两次就是两次
  ok(await pay(id, CASH, 1000), '收 10')
  ok(await pay(id, CASH, 1000), '再收 10')
  i = await info(id)
  assert.equal(i.paid, 2000)
})

test('同一家店几张桌同时收款、各带新编号，都能成功（不会互相卡住）', async () => {
  const orders = []
  for (const tableId of [t.a8, t.a9, t.a10, t.a11, t.a12, t.a13]) {
    const id = await open(tableId)
    ok(await place(id, GT(), rid()), '点单')
    orders.push(id)
  }
  const results = await Promise.all(orders.map((id) => pay(id, CASH, 6800, rid())))
  results.forEach((r) => ok(r, '同时收款'))
  const refunds = await Promise.all(results.map((r) => refund(r.data, 100, rid())))
  refunds.forEach((r) => ok(r, '同时退款'))
  const places = await Promise.all(orders.map((id) => place(id, GT(), rid())))
  places.forEach((r) => ok(r, '同时在已结清的桌上加单'))
  for (const id of orders) assert.deepEqual([(await info(id)).status, (await info(id)).refunded], [1, 100])
})
