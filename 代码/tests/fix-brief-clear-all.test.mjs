// 整改简报以后（用户 2026-12-01 定的小事 1）：交班页的"一键清台"（/bar/order/clear-all），打烊时把已结清没清台的桌一次清掉。
// - 人人能点（跟清台一样）；回清了几桌。带 orderIds（点第二下"确认清台 N 桌"时看到的那几张）只清这几张里还已结清、还占着桌的，
//   这几秒里刚结清的桌不跟着清；不带是所有已结清没清台的。进行中的、反结账中的不动。
// - 清台不开班：没有班的时候点，不会开出一班。
// - 没出品的轮次照第 5 件从待办里拿掉（2026-12-09 起下单就算出品，只剩 12-09 以前的老轮次会这样；测试里用 setBatchUnmade 造）。
// - 别家店的单号清不了；平台进店只能看，点不了。两个人同时点不报错，加起来正好清了那几桌。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, rid, visit, currentShiftId, setBatchUnmade } from './lib.mjs'

const CASH = 3
const PLATFORM_VIEW_ONLY = 1100007026

let ctx, A, B, jie
const p = {}
const tables = []

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const failWith = (r, code, what) => assert.equal(r.code, code, `${what}：应该报 ${code}，实际是 ${r.code} ${r.msg}`)
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const table = () => { const id = tables.shift(); assert.ok(id, '桌台不够用了'); return id }
const tableOrders = async (who) => ok(await get(who, '/bar/order/open-list'), '取桌台上的单')
const pendingIds = async (who) => ok(await get(who, '/bar/order/pending-batches'), '取待办').map((b) => b.id)
const clearAll = (who, orderIds) => post(who, '/bar/order/clear-all', orderIds === undefined ? {} : { orderIds })
// 开一张桌、点一杯金汤力，回 [单号, 这一轮的编号]；settle 是真就现金收齐（结清了、还占着桌）
const orderWith = async (who, settle = true) => {
  const id = ok(await post(who, '/bar/order/open', { tableId: table(), guests: 2 }), '开台')
  const batchId = ok(await post(who, '/bar/order/place', { orderId: id, items: [{ productId: p.gt, quantity: 1 }], requestId: rid() }), '点单')
  if (settle) ok(await post(who, '/bar/pay/pay', { orderId: id, method: CASH, amount: 6800, requestId: rid() }), '收齐')
  return [id, batchId]
}
const settledIds = async (who) => (await tableOrders(who)).filter((o) => o.settled).map((o) => o.id)

before(async () => {
  ctx = await createShops(['A', 'B'], '一键清台测试')
  ;({ A, B } = ctx.shops)
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  tables.push(...ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'Q', start: 1, count: 30, seats: 4 }), '建桌台'))
  const cat = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  p.gt = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建商品')
  jie = await addStaff(A, '阿杰', {})
})
after(async () => { await ctx.cleanup() })

test('① 服务员点一键清台：只清已结清没清台的，进行中的、反结账中的不动；回清了几桌；没出品的（老轮次）从待办里拿掉', async () => {
  const [s1, b1] = await orderWith(jie)
  setBatchUnmade(A, b1) // s1 那一轮是 12-09 以前下的、没点过出品的老轮次
  const [s2] = await orderWith(jie) // s2 下单就算出品
  const [live] = await orderWith(jie, false)
  const [back] = await orderWith(jie)
  ok(await post(A, '/bar/order/reopen', { orderId: back }), '店主反结账（还占着桌）')
  // 界面上第二下"确认清台 N 桌"：看的是桌台列表里已结清的那几张
  const rows = (await tableOrders(jie)).filter((o) => o.settled)
  assert.deepEqual(rows.map((o) => o.id).sort(), [s1, s2].sort(), '已结清没清台的是这两张')
  assert.equal(rows.reduce((n, o) => n + o.pendingBatchCount, 0), 1, '其中 1 轮待出品（只有 s1 那一轮老的）')
  assert.equal(ok(await clearAll(jie, rows.map((o) => o.id)), '一键清台'), 2, '清了 2 桌')
  const left = await tableOrders(jie)
  assert.ok(!left.some((o) => o.id === s1 || o.id === s2), '两张都清了')
  assert.deepEqual([live, back].map((id) => left.find((o) => o.id === id)?.onTable), [true, true], '进行中的、反结账中的还在桌上')
  assert.ok(!(await pendingIds(jie)).includes(b1), '没出品的那一轮从待办里拿掉')
  const d = ok(await get(jie, '/bar/order/get', { id: s1 }), '取订单')
  assert.deepEqual([d.status, d.onTable], [1, false], '单子还是已结清，只是不占桌了')
  // 收尾：反结账的结掉清掉，进行中的结掉清掉
  ok(await post(A, '/bar/pay/settle', { orderId: back }), '重新结清')
  ok(await post(jie, '/bar/pay/pay', { orderId: live, method: CASH, amount: 6800, requestId: rid() }), '收齐')
  assert.equal(ok(await clearAll(jie, [back, live]), '一键清台'), 2)
})

test('② 只清点第二下时看到的那几张：之后才结清的不跟着清；清过的再点回 0；不带单号就清所有已结清没清台的', async () => {
  const [s5] = await orderWith(jie)
  const [s6] = await orderWith(jie)
  assert.equal(ok(await clearAll(jie, [s5]), '只清看到的那一张'), 1)
  assert.deepEqual(await settledIds(jie), [s6], '刚结清的 s6 还占着桌')
  assert.equal(ok(await clearAll(jie, [s5]), '再点一次'), 0, '清过的不再算')
  assert.equal(ok(await clearAll(jie, []), '空的'), 0)
  assert.equal(ok(await clearAll(jie), '不带单号'), 1, '不带单号：所有已结清没清台的')
  assert.deepEqual(await settledIds(jie), [])
  // 什么都不带（没有请求体）也行
  assert.equal(ok(await call('POST', '/bar/order/clear-all', { ...jie }), '没有请求体'), 0)
})

test('③ 清台不开班：交了班以后点一键清台，不会开出一班', async () => {
  const [s7] = await orderWith(jie)
  const shiftId = await currentShiftId(A)
  assert.ok(shiftId, '结清时有班（没有会自动开）')
  ok(await post(A, '/bar/shift/close', { shiftId, cashCounted: 0 }), '交班（那桌没清台）')
  assert.equal(await currentShiftId(A), null)
  assert.equal(ok(await clearAll(jie, [s7]), '一键清台'), 1)
  assert.equal(await currentShiftId(A), null, '还是没有班')
})

test('④ 别家店的单号清不了；平台进店点不了', async () => {
  const [s8] = await orderWith(jie)
  assert.equal(ok(await clearAll(B, [s8]), 'B 店拿 A 店的单号点'), 0, 'B 店清了 0 桌')
  failWith(await clearAll(visit(ctx.root, A), [s8]), PLATFORM_VIEW_ONLY, '平台进店')
  failWith(await call('POST', '/bar/order/clear-all', { ...visit(ctx.root, A) }), PLATFORM_VIEW_ONLY, '平台进店（不带单号）')
  assert.deepEqual(await settledIds(jie), [s8], 'A 店那桌还占着')
  assert.equal(ok(await clearAll(A, [s8]), '店主自己清'), 1)
})

test('⑤ 两个人同时点一键清台：都不报错，加起来正好清了那几桌', async () => {
  const ids = []
  for (let i = 0; i < 3; i++) ids.push((await orderWith(jie))[0])
  const results = await Promise.all([clearAll(jie, ids), clearAll(A, ids), clearAll(jie), clearAll(A, ids)])
  results.forEach((r) => ok(r, '同时一键清台'))
  assert.equal(results.reduce((n, r) => n + r.data, 0), 3, '一共清了 3 桌，没有哪一桌算两次')
  assert.deepEqual(await settledIds(jie), [])
})
