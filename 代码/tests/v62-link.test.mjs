// 6.2 终极重画（2026-12-09）：联台。
// - 两张在座的桌互相指上，桌台列表两边都回对方的桌号；各记各的单、各结各的账。
// - 联第三张桌：原来那一对自动解掉，不留孤儿。解除联台两边都没了。
// - 一边清了台、撤了台、并走了，另一边的联台自动不算数。转台以后联着的还是这张单（跟着到新桌）。
// - 不能跟自己联；空桌（没有进行中的单）联不了。两家店互相碰不到。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, rid } from './lib.mjs'

const CASH = 3
let ctx, A, B, jie
const p = {}
const tables = []
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const table = () => { const t = tables.shift(); assert.ok(t, '桌台不够用了'); return t }
const row = async (id) => ok(await get(jie, '/bar/order/open-list'), '桌台上的单').find((o) => o.id === id)
const linkOf = async (id) => ((await row(id)) || {}).linkedTableNo ?? null
const seat = async (withItem = true) => {
  const t = table()
  const id = ok(await post(jie, '/bar/order/open', { tableId: t.id, guests: 2 }), '开台')
  if (withItem) ok(await post(jie, '/bar/order/place', { orderId: id, items: [{ productId: p.gt, quantity: 1 }], requestId: rid() }), '点单')
  return { id, no: t.no, tableId: t.id }
}

before(async () => {
  ctx = await createShops(['A', 'B'], '联台测试')
  ;({ A, B } = ctx.shops)
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'P', start: 1, count: 24, seats: 4 }), '建桌台')
  ids.forEach((id, i) => tables.push({ id, no: 'P' + (i + 1) }))
  const cat = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  p.gt = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建商品')
  jie = await addStaff(A, '阿杰', {})
})
after(async () => { await ctx.cleanup() })

test('联台两边都看得到对方；联第三张桌原来那一对自动解掉；解除两边都没了', async () => {
  const [a, b, c] = [await seat(), await seat(), await seat()]
  ok(await post(jie, '/bar/order/link', { orderId: a.id, targetId: b.id }), '联台')
  assert.deepEqual([await linkOf(a.id), await linkOf(b.id), await linkOf(c.id)], [b.no, a.no, null])
  ok(await post(jie, '/bar/order/link', { orderId: a.id, targetId: c.id }), 'a 改联 c')
  assert.deepEqual([await linkOf(a.id), await linkOf(b.id), await linkOf(c.id)], [c.no, null, a.no], 'b 不留孤儿')
  ok(await post(jie, '/bar/order/unlink', { id: c.id }), '从 c 这边解除')
  assert.deepEqual([await linkOf(a.id), await linkOf(c.id)], [null, null])
  assert.equal((await post(jie, '/bar/order/link', { orderId: a.id, targetId: a.id })).code, 1100035001)
})

test('联着的两桌各结各的账：一边结清清台，另一边的联台自动不算数', async () => {
  const [a, b] = [await seat(), await seat()]
  ok(await post(jie, '/bar/order/link', { orderId: a.id, targetId: b.id }), '联台')
  ok(await post(jie, '/bar/pay/pay', { orderId: a.id, method: CASH, amount: 6800, requestId: rid() }), 'a 收齐')
  assert.equal((await row(b.id)).unpaid, 6800, 'b 的账没动')
  assert.equal(await linkOf(b.id), a.no, 'a 结清了还没清台，还联着')
  ok(await post(jie, '/bar/order/clear', { orderId: a.id }), 'a 清台')
  assert.equal(await linkOf(b.id), null, 'a 清了台，b 的联台不算数了')
  const c = await seat()
  ok(await post(jie, '/bar/order/link', { orderId: b.id, targetId: c.id }), 'b 再跟 c 联')
  assert.deepEqual([await linkOf(b.id), await linkOf(c.id)], [c.no, b.no])
})

test('撤台、并台以后另一边的联台不算数；转台以后还联着', async () => {
  const [a, b] = [await seat(), await seat(false)]
  ok(await post(jie, '/bar/order/link', { orderId: a.id, targetId: b.id }), '联台')
  ok(await post(jie, '/bar/order/cancel', { id: b.id }), 'b 撤台')
  assert.equal(await linkOf(a.id), null)
  const [c, d] = [await seat(), await seat()]
  ok(await post(jie, '/bar/order/link', { orderId: a.id, targetId: c.id }), 'a 联 c')
  ok(await post(jie, '/bar/order/merge', { fromId: c.id, toId: d.id }), 'c 并进 d')
  assert.deepEqual([await linkOf(a.id), await linkOf(d.id)], [null, null])
  ok(await post(jie, '/bar/order/link', { orderId: a.id, targetId: d.id }), 'a 联 d')
  const free = table()
  ok(await post(jie, '/bar/order/move', { orderId: d.id, tableId: free.id }), 'd 转台')
  assert.deepEqual([await linkOf(a.id), await linkOf(d.id)], [free.no, a.no], '联着的是单，桌号跟着变')
})

test('两家店互相碰不到', async () => {
  const [a, b] = [await seat(), await seat()]
  assert.notEqual((await post(B, '/bar/order/link', { orderId: a.id, targetId: b.id })).code, 0)
  ok(await post(jie, '/bar/order/link', { orderId: a.id, targetId: b.id }), '自己店联')
  assert.notEqual((await post(B, '/bar/order/unlink', { id: a.id })).code, 0)
  assert.equal(await linkOf(a.id), b.no, 'B 店解不掉')
})
