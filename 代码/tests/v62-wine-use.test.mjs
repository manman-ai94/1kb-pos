// 6.2 终极重画（2026-12-09）：开台顺手取酒（/bar/wine/use-at）。
// - 把存着的一瓶酒标成在某张单的桌上饮用中：存酒列表回那张桌的桌号；那张单清了台就自动不算了。
// - 取消：orderId 不带。不在桌上的单、别家店的酒和单都不行。没开过存酒的店用不了。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules, rid } from './lib.mjs'

const CASH = 3
let ctx, A, B, jie
const p = {}
const tables = []
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const wineOf = async (id) => ok(await get(jie, '/bar/wine/list'), '存酒').list.find((w) => w.id === id)

before(async () => {
  ctx = await createShops(['A', 'B'], '顺手取酒测试')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['wine'])
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'P', start: 1, count: 4, seats: 4 }), '建桌台')
  ids.forEach((id, i) => tables.push({ id, no: 'P' + (i + 1) }))
  const cat = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  p.gt = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建商品')
  jie = await addStaff(A, '阿杰', {})
})
after(async () => { await ctx.cleanup() })

test('标成在桌饮用中；那张单清了台自动不算；取消；乱来的都不行', async () => {
  const [w] = ok(await post(A, '/bar/wine/store', { productName: '麦卡伦 12 年', customerName: '林先生', customerPhone: '13800138842', remain: 60, count: 1, locker: 'A01', requestId: rid() }), '存酒')
  const id = ok(await post(jie, '/bar/order/open', { tableId: tables[0].id, guests: 2, customerTail: '8842' }), '开台')
  assert.equal((await wineOf(w)).inUseTableNo ?? null, null)
  ok(await post(jie, '/bar/wine/use-at', { id: w, orderId: id }), '顺手取酒')
  assert.deepEqual([(await wineOf(w)).inUseTableNo, (await wineOf(w)).inUseOrderId], ['P1', id])
  ok(await post(jie, '/bar/wine/use-at', { id: w }), '取消')
  assert.equal((await wineOf(w)).inUseTableNo ?? null, null)
  ok(await post(jie, '/bar/wine/use-at', { id: w, orderId: id }), '再标上')
  // 这张单结清清台以后，自动不算在饮用了
  ok(await post(jie, '/bar/order/place', { orderId: id, items: [{ productId: p.gt, quantity: 1 }], requestId: rid() }), '点单')
  ok(await post(jie, '/bar/pay/pay', { orderId: id, method: CASH, amount: 6800, requestId: rid() }), '收齐')
  assert.equal((await wineOf(w)).inUseTableNo, 'P1', '结清了没清台，还在桌上')
  ok(await post(jie, '/bar/order/clear', { orderId: id }), '清台')
  assert.equal((await wineOf(w)).inUseTableNo ?? null, null, '清了台就不算了')
  assert.notEqual((await post(jie, '/bar/wine/use-at', { id: w, orderId: id })).code, 0, '不在桌上的单不行')
  assert.notEqual((await post(jie, '/bar/wine/use-at', { id: 999999999, orderId: id })).code, 0, '没有的酒不行')
  assert.notEqual((await post(B, '/bar/wine/use-at', { id: w })).code, 0, 'B 店没开过存酒，也碰不到 A 店的酒')
})
