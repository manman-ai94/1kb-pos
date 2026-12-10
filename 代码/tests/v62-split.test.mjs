// 6.2 终极重画（2026-12-09）：按品分账（/bar/pay/pay-items）。
// - 勾几样酒先付掉：收的钱等于这几行现在收钱的部分，这几行标成"已付"，单子还开着；都付完了也不自动结清，等店员点"已付清 · 结束"。
// - 扫码的：先是等待支付，到账了才标已付。
// - 打过折、收过一部分的单：勾的酒比还差的多，只收还差的。
// - 不能勾的：付过的、退光的、送掉的、团购套餐、别的单上的；什么都不勾也不行。同一个操作编号不收两次。
// - 两家店互相碰不到。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, rid } from './lib.mjs'

const WX = 1, CASH = 3
let ctx, A, B, jie
const p = {}
const tables = []
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const table = () => { const t = tables.shift(); assert.ok(t, '桌台不够用了'); return t }
const info = async (who, orderId) => ok(await get(who, '/bar/pay/info', { orderId }), '取账')
const items = async (who, id) => ok(await get(who, '/bar/order/get', { id }), '取单').batches.flatMap((b) => b.items)
// 开台，点 1 杯金汤力（68）、2 杯古典（156）
const openWith = async () => {
  const id = ok(await post(jie, '/bar/order/open', { tableId: table().id, guests: 3 }), '开台')
  ok(await post(jie, '/bar/order/place', { orderId: id, items: [{ productId: p.gt, quantity: 1 }, { productId: p.old, quantity: 2 }], requestId: rid() }), '点单')
  const [gt, old] = await items(jie, id)
  return { id, gt, old }
}

before(async () => {
  ctx = await createShops(['A', 'B'], '按品分账测试')
  ;({ A, B } = ctx.shops)
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'P', start: 1, count: 16, seats: 4 }), '建桌台')
  ids.forEach((id, i) => tables.push({ id, no: 'P' + (i + 1) }))
  const cat = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  p.gt = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建商品')
  p.old = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '古典', price: 7800 }), '建商品')
  jie = await addStaff(A, '阿杰', { canGift: true, canVoid: true })
})
after(async () => { await ctx.cleanup() })

test('勾一样先付：收的钱等于这一行，标成已付，单子还开着；剩下的再付就结清', async () => {
  const { id, gt, old } = await openWith()
  const requestId = rid()
  const payId = ok(await post(jie, '/bar/pay/pay-items', { orderId: id, method: CASH, itemIds: [gt.id], requestId }), '付金汤力')
  assert.equal(ok(await post(jie, '/bar/pay/pay-items', { orderId: id, method: CASH, itemIds: [gt.id], requestId }), '同一个编号再来'), payId, '不收两次')
  let i = await info(jie, id)
  assert.deepEqual([i.status, i.paid, i.remaining], [0, 6800, 15600])
  assert.deepEqual((await items(jie, id)).map((x) => !!x.paidMark), [true, false])
  assert.equal((await post(jie, '/bar/pay/pay-items', { orderId: id, method: CASH, itemIds: [gt.id], requestId: rid() })).code, 1100034002, '付过的不能再勾')
  ok(await post(jie, '/bar/pay/pay-items', { orderId: id, method: CASH, itemIds: [old.id], requestId: rid() }), '付古典')
  i = await info(jie, id)
  assert.deepEqual([i.status, i.paid, i.remaining], [0, 22400, 0], '都付了也不自动结清（客人还坐着），等店员点"已付清 · 结束"')
  ok(await post(jie, '/bar/pay/settle', { orderId: id }), '已付清 · 结束')
  assert.equal((await info(jie, id)).status, 1)
})

test('扫码的到账了才标已付', async () => {
  const { id, gt } = await openWith()
  const payId = ok(await post(jie, '/bar/pay/pay-items', { orderId: id, method: WX, itemIds: [gt.id], requestId: rid() }), '出码')
  assert.equal((await items(jie, id))[0].paidMark ?? false, false, '还没到账，不标')
  ok(await post(jie, '/bar/pay/fake-confirm', { id: payId, method: WX }), '到账')
  assert.equal((await items(jie, id))[0].paidMark, true)
  assert.equal((await info(jie, id)).paid, 6800)
})

test('打过折的单：勾的酒比还差的多，只收还差的', async () => {
  const { id, gt, old } = await openWith()               // 合计 224
  ok(await post(A, '/bar/pay/discount', { orderId: id, discountRate: 50, reduceAmount: 0 }), '店主打 5 折')   // 应收 112
  ok(await post(jie, '/bar/pay/pay', { orderId: id, method: CASH, amount: 10000, requestId: rid() }), '先收 100')  // 还差 12
  ok(await post(jie, '/bar/pay/pay-items', { orderId: id, method: CASH, itemIds: [gt.id, old.id], requestId: rid() }), '勾两样（标价 224）')
  const i = await info(jie, id)
  assert.deepEqual([i.status, i.paid, i.remaining], [0, 11200, 0], '只收了还差的 12')
})

test('不能勾的几种', async () => {
  const { id, gt, old } = await openWith()
  assert.equal((await post(jie, '/bar/pay/pay-items', { orderId: id, method: CASH, itemIds: [], requestId: rid() })).code, 1100034001)
  ok(await post(jie, '/bar/order/gift-item', { itemId: gt.id, quantity: 1, reason: '赠酒', requestId: rid() }), '金汤力送掉')
  assert.equal((await post(jie, '/bar/pay/pay-items', { orderId: id, method: CASH, itemIds: [gt.id], requestId: rid() })).code, 1100034002, '送掉的不能勾')
  ok(await post(jie, '/bar/order/void-item', { itemId: old.id, quantity: 2, reason: '点错了', requestId: rid() }), '古典退光')
  assert.equal((await post(jie, '/bar/pay/pay-items', { orderId: id, method: CASH, itemIds: [old.id], requestId: rid() })).code, 1100034002, '退光的不能勾')
  const other = await openWith()
  assert.equal((await post(jie, '/bar/pay/pay-items', { orderId: id, method: CASH, itemIds: [other.gt.id], requestId: rid() })).code, 1100034002, '别的单上的不能勾')
})

test('两家店互相碰不到', async () => {
  const { id, gt } = await openWith()
  assert.notEqual((await post(B, '/bar/pay/pay-items', { orderId: id, method: CASH, itemIds: [gt.id], requestId: rid() })).code, 0)
  assert.deepEqual([(await info(jie, id)).paid, (await items(jie, id))[0].paidMark ?? false], [0, false])
})

// 2026-12-10 加的（Gemini 验收第 4 项）：桌台详情里对已经付掉的那一行点"原路退款"
test('已经付掉的一行原路退：钱从付它的那一笔里退回去，这一行退掉；要退款权限；没付的那一行不能这么退', async () => {
  const { id, gt, old } = await openWith()
  ok(await post(jie, '/bar/pay/pay-items', { orderId: id, method: CASH, itemIds: [gt.id], requestId: rid() }), '先付掉金汤力')
  assert.equal((await info(jie, id)).paid, 6800)
  assert.notEqual((await post(jie, '/bar/pay/refund-item', { itemId: gt.id, reason: '客人不要了' })).code, 0, '阿杰没有退款权限')
  assert.equal((await post(A, '/bar/pay/refund-item', { itemId: old.id })).code, 1100034004, '没付的那一行走普通退品')
  assert.notEqual((await post(B, '/bar/pay/refund-item', { itemId: gt.id })).code, 0, 'B 店碰不到')
  assert.equal(ok(await post(A, '/bar/pay/refund-item', { itemId: gt.id, reason: '客人不要了' }), '原路退'), 6800)
  const i = await info(A, id)
  assert.deepEqual([i.total, i.paid, i.refunded, i.remaining], [15600, 0, 6800, 15600], '钱退回去了、这一行不在合计里了，剩下两杯古典照收')
  const row = (await items(A, id)).find((x) => x.id === gt.id)
  assert.equal(row.voidQuantity, 1, '这一行退掉了')
  assert.equal((await post(A, '/bar/pay/refund-item', { itemId: gt.id })).code, 1100034004, '退过的不能再退')
  const log = ok(await get(A, '/bar/order/day-log'), '今天的记录')
  assert.ok(log.refunds.some((r) => r.amount === 6800 && r.reason === '客人不要了'), '风控里有这笔退款')
  assert.ok(log.adjusts.some((a) => a.reason === '客人不要了'), '风控里有这条退品')
})

