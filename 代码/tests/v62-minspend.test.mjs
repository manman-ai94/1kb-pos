// 6.2 终极重画（2026-12-09）：低消。
// - 开台带低消：合计不到低消的，结账时差的那一截补进应收（低消补差）；到了低消就没有补差。
// - 合计按单上没退的酒的原价算：打折不影响达没达标；送掉的不算；退掉的不算。
// - 桌台列表的应收、还差含补差，另外回 minDiff（界面上"未结"要拿掉它）。
// - 免低消（/bar/pay/min-waive，要退款权限）：补差没了；取消免又回来。
// - 结清记录记下补差；补差算这桌的业绩（照单点的比例摊）；结清后今日订单的应收含补差。
// - 没定低消的单一切照旧。两家店互相碰不到。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules, rid, sql } from './lib.mjs'

const CASH = 3
let ctx, A, B, jie, boss
const p = {}
const tables = []
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const table = () => { const t = tables.shift(); assert.ok(t, '桌台不够用了'); return t }
const info = async (who, orderId) => ok(await get(who, '/bar/pay/info', { orderId }), '取账')
const row = async (id) => ok(await get(jie, '/bar/order/open-list'), '桌台上的单').find((o) => o.id === id)
const open = async (minSpend, quantity = 1) => {
  const id = ok(await post(jie, '/bar/order/open', { tableId: table().id, guests: 2, minSpend, staffId: jie.userId }), '开台')
  if (quantity) ok(await post(jie, '/bar/order/place', { orderId: id, items: [{ productId: p.gt, quantity }], requestId: rid() }), '点单')
  return id
}
const perfOf = async (name) => (ok(await get(A, '/bar/work/boss'), '老板工作台').staff.find((s) => s.name === name) || { amount: 0 }).amount

before(async () => {
  ctx = await createShops(['A', 'B'], '低消测试')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['perf'])
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'P', start: 1, count: 16, seats: 4 }), '建桌台')
  ids.forEach((id, i) => tables.push({ id, no: 'P' + (i + 1) }))
  const cat = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  p.gt = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建商品')
  jie = await addStaff(A, '阿杰', { canGift: true, canVoid: true })
  boss = await addStaff(A, '老王', { canRefund: true })
})
after(async () => { await ctx.cleanup() })

test('不到低消：应收多出补差；点够了补差就没了；桌台列表另外回补差', async () => {
  const id = await open(20000, 1)                        // 低消 200，点了 68
  let i = await info(jie, id)
  assert.deepEqual([i.total, i.minSpend, i.minDiff, i.payable, i.remaining, i.discount], [6800, 20000, 13200, 20000, 20000, 0])
  const r = await row(id)
  assert.deepEqual([r.minSpend, r.minDiff, r.payable, r.unpaid], [20000, 13200, 20000, 20000])
  ok(await post(jie, '/bar/order/place', { orderId: id, items: [{ productId: p.gt, quantity: 2 }], requestId: rid() }), '再点 2 杯')
  i = await info(jie, id)
  assert.deepEqual([i.total, i.minDiff, i.payable], [20400, 0, 20400], '204 ≥ 200，没有补差')
})

test('合计按原价算：打折不影响；送掉的、退掉的不算', async () => {
  const id = await open(10000, 2)                        // 低消 100，点 136
  ok(await post(A, '/bar/pay/discount', { orderId: id, discountRate: 50, reduceAmount: 0 }), '5 折')
  let i = await info(jie, id)
  assert.deepEqual([i.minDiff, i.payable, i.discount], [0, 6800, 6800], '原价 136 够低消，打完折应收 68，没有补差')
  const item = ok(await get(jie, '/bar/order/get', { id }), '取单').batches[0].items[0]
  ok(await post(jie, '/bar/order/gift-item', { itemId: item.id, quantity: 1, reason: '赠酒', requestId: rid() }), '送掉 1 杯')
  i = await info(jie, id)
  assert.deepEqual([i.total, i.minDiff, i.payable], [6800, 3200, 6600], '剩 68 不够 100：应收 = 68 的 5 折 34 + 补差 32')
})

test('免低消要退款权限；免了补差没了，取消免又回来', async () => {
  const id = await open(20000, 1)
  assert.notEqual((await post(jie, '/bar/pay/min-waive', { orderId: id, waived: true })).code, 0, '阿杰没有退款权限')
  ok(await post(boss, '/bar/pay/min-waive', { orderId: id, waived: true }), '老王免')
  let i = await info(jie, id)
  assert.deepEqual([i.minWaived, i.minDiff, i.payable], [true, 0, 6800])
  ok(await post(boss, '/bar/pay/min-waive', { orderId: id, waived: false }), '取消免')
  i = await info(jie, id)
  assert.deepEqual([i.minWaived, i.minDiff, i.payable], [false, 13200, 20000])
})

test('带着补差结清：结清记录记下补差，业绩含补差，今日订单应收含补差', async () => {
  const before = await perfOf('阿杰')
  const id = await open(20000, 1)
  ok(await post(jie, '/bar/pay/pay', { orderId: id, method: CASH, amount: 20000, requestId: rid() }), '收 200')
  const i = await info(jie, id)
  assert.deepEqual([i.status, i.payable, i.paid, i.discount], [1, 20000, 20000, 0])
  assert.deepEqual(sql(`SELECT pay_amount, min_diff, rate_off, reduce_off FROM bar_order_settle WHERE tenant_id = ${A.tenantId} AND order_id = ${id}`), ['20000\t13200\t0\t0'])
  assert.equal(await perfOf('阿杰') - before, 20000, '补差算这桌的业绩')
  assert.equal(ok(await get(A, '/bar/order/closed-list'), '今日订单').find((r) => r.id === id).payAmount, 20000)
})

test('没定低消的照旧；乱填的不行；两家店互相碰不到', async () => {
  const id = await open(undefined, 1)
  const i = await info(jie, id)
  assert.deepEqual([i.minSpend, i.minDiff, i.payable], [0, 0, 6800])
  assert.equal((await post(jie, '/bar/order/open', { tableId: tables[0].id, guests: 2, minSpend: -1 })).code, 1100036001)
  const m = await open(20000, 1)
  assert.notEqual((await post(B, '/bar/pay/min-waive', { orderId: m, waived: true })).code, 0)
  assert.equal((await info(jie, m)).minDiff, 13200)
})
