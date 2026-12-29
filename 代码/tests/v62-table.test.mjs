// 6.2 终极重画（2026-12-09）：桌上的事。
// - 开台带负责员工：这张桌之后点的酒都记在他名下（不管谁帮忙点的），老板工作台的业绩算给他；没带的照旧谁点的归谁。
//   负责员工必须是这家店的人。认领本桌（/bar/order/claim）把负责员工改成我，之后点的归我、之前点的不动。
// - 开台带熟客尾号和称呼：桌台列表回"第几次来"（这个尾号以前结清并清台过几张加一）。尾号必须是 4 位数字。
// - 待买单（/bar/order/precheck）：桌台列表上标出来，可以取消。
// - 挂起、叫起、催单：下单时一样酒带 hold 就是挂起；/bar/order/item-fire 叫起（没挂起的不能叫起）；/bar/order/item-rush 记下催的时间。
// - 已结清没清台的桌上再点接出来的新单，负责员工和熟客跟着过去。两家店互相碰不到。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules, rid } from './lib.mjs'

const CASH = 3
let ctx, A, B, jie, xi
const p = {}
const tables = []
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const table = () => { const t = tables.shift(); assert.ok(t, '桌台不够用了'); return t }
const row = async (who, id) => ok(await get(who, '/bar/order/open-list'), '桌台上的单').find((o) => o.id === id)
const items = async (who, id) => ok(await get(who, '/bar/order/get', { id }), '取单').batches.flatMap((b) => b.items)
const place = async (who, orderId, quantity = 1, extra = {}) =>
  ok(await post(who, '/bar/order/place', { orderId, items: [{ productId: p.gt, quantity, ...extra }], requestId: rid() }), '点单')
const perfOf = async (name) => (ok(await get(A, '/bar/work/boss'), '老板工作台').staff.find((s) => s.name === name) || { amount: 0 }).amount

before(async () => {
  ctx = await createShops(['A', 'B'], '桌上的事测试')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['perf'])
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'P', start: 1, count: 16, seats: 4 }), '建桌台')
  ids.forEach((id, i) => tables.push({ id, no: 'P' + (i + 1) }))
  const cat = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  p.gt = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建商品')
  jie = await addStaff(A, '阿杰', {})
  xi = await addStaff(A, '林夕', {})
})
after(async () => { await ctx.cleanup() })

test('能选的负责员工是这家店的人；别家店的人、乱填的不行', async () => {
  const opts = ok(await get(jie, '/bar/order/staff-options'), '负责员工')
  assert.ok(['阿杰', '林夕'].every((n) => opts.some((o) => o.name === n)), JSON.stringify(opts))
  const bOpts = ok(await get(B, '/bar/order/staff-options'), 'B 店的')
  assert.ok(!bOpts.some((o) => ['阿杰', '林夕'].includes(o.name)), 'B 店看不到 A 店的人')
  assert.equal((await post(jie, '/bar/order/open', { tableId: table().id, guests: 2, staffId: bOpts[0].id })).code, 1100032001)
})

test('开台指定负责员工：别人帮忙点的也算他的业绩；没指定的归自来客不归下单人（v1.4.0 K2）', async () => {
  const xiId = ok(await get(jie, '/bar/order/staff-options'), '负责员工').find((o) => o.name === '林夕').id
  const [jie0, xi0] = [await perfOf('阿杰'), await perfOf('林夕')]
  const id = ok(await post(jie, '/bar/order/open', { tableId: table().id, guests: 2, staffId: xiId }), '阿杰开台、负责员工填林夕')
  assert.deepEqual([(await row(jie, id)).staffId, (await row(jie, id)).staffName], [xiId, '林夕'])
  await place(jie, id, 2)                               // 阿杰帮忙点
  ok(await post(jie, '/bar/pay/pay', { orderId: id, method: CASH, amount: 13600, requestId: rid() }), '收齐')
  assert.deepEqual([await perfOf('阿杰') - jie0, await perfOf('林夕') - xi0], [0, 13600], '136 块全算林夕的')
  const id2 = ok(await post(jie, '/bar/order/open', { tableId: table().id, guests: 2 }), '没指定负责员工')
  assert.equal((await row(jie, id2)).staffId ?? null, null)
  await place(jie, id2, 1)
  ok(await post(jie, '/bar/pay/pay', { orderId: id2, method: CASH, amount: 6800, requestId: rid() }), '收齐')
  assert.equal(await perfOf('阿杰') - jie0, 0, 'v1.4.0 K2：无营销散客单归自来客，不归下单人阿杰')
  const tr = ok(await get(A, '/bar/work/team-rank', { range: 'today' }), '营销排行')
  assert.equal(tr.staff.find((s) => s.userId === 0)?.amount, 6800, '无营销散客单归自来客独立行')
})

test('认领本桌：普通员工开无营销桌禁抢归；仅客人自助扫码开台允许认领（v1.4.0 K2）', async () => {
  const id = ok(await post(xi, '/bar/order/open', { tableId: table().id, guests: 2 }), '林夕开无营销桌')
  assert.equal((await post(jie, '/bar/order/claim', { id })).code, 1100032005, '普通无营销开台不可被 claim 抢归')
  const qrT = table()
  const qrTable = ok(await get(A, '/bar/table/list'), '查桌台').find((x) => x.id === qrT.id)
  ok(await call('POST', '/bar/guest/order', { body: { t: qrTable.qrToken, items: [{ productId: p.gt, quantity: 1 }], requestId: rid() } }), '客人扫码自开台')
  const qrOrd = ok(await get(A, '/bar/order/open-list'), '查扫码单').find((o) => o.tableId === qrTable.id)
  ok(await post(jie, '/bar/order/claim', { id: qrOrd.id }), '阿杰认领客人扫码自开台')
  assert.equal((await row(jie, qrOrd.id)).staffName, '阿杰')
})

test('熟客尾号：第几次来按结清并清台过的单数；尾号要 4 位数字', async () => {
  assert.equal((await post(jie, '/bar/order/open', { tableId: tables[0].id, guests: 2, customerTail: '88a2' })).code, 1100032002)
  const first = ok(await post(jie, '/bar/order/open', { tableId: table().id, guests: 2, customerTail: '8842', customerName: '林先生' }), '第一次来')
  assert.deepEqual([(await row(jie, first)).customerTail, (await row(jie, first)).customerName, (await row(jie, first)).visitNo], ['8842', '林先生', 1])
  await place(jie, first, 1)
  ok(await post(jie, '/bar/pay/pay', { orderId: first, method: CASH, amount: 6800, requestId: rid() }), '收齐')
  ok(await post(jie, '/bar/order/clear', { orderId: first }), '清台')
  const second = ok(await post(jie, '/bar/order/open', { tableId: table().id, guests: 2, customerTail: '8842', customerName: '林先生' }), '第二次来')
  assert.equal((await row(jie, second)).visitNo, 2)
  const other = ok(await post(jie, '/bar/order/open', { tableId: table().id, guests: 2 }), '没填尾号')
  assert.equal((await row(jie, other)).visitNo ?? null, null)
})

test('待买单：标上、取消', async () => {
  const id = ok(await post(jie, '/bar/order/open', { tableId: table().id, guests: 2 }), '开台')
  assert.equal((await row(jie, id)).precheck, false)
  ok(await post(jie, '/bar/order/precheck', { id, on: true }), '标待买单')
  assert.equal((await row(jie, id)).precheck, true)
  ok(await post(jie, '/bar/order/precheck', { id, on: false }), '取消')
  assert.equal((await row(jie, id)).precheck, false)
})

test('挂起、叫起、催单', async () => {
  const id = ok(await post(jie, '/bar/order/open', { tableId: table().id, guests: 2 }), '开台')
  await place(jie, id, 1, { hold: true })
  await place(jie, id, 1)
  const [held, normal] = await items(jie, id)
  assert.deepEqual([held.held, normal.held], [true, false])
  assert.equal((await post(jie, '/bar/order/item-fire', { id: normal.id })).code, 1100032003, '没挂起的不能叫起')
  ok(await post(jie, '/bar/order/item-fire', { id: held.id }), '叫起')
  assert.equal((await items(jie, id))[0].held, false)
  assert.equal((await items(jie, id))[1].rushedAt ?? null, null)
  ok(await post(jie, '/bar/order/item-rush', { id: normal.id }), '催单')
  assert.ok((await items(jie, id))[1].rushedAt, '记下了催的时间')
  assert.equal((await row(jie, id)).amount, 13600, '挂起的照样算钱')
})

test('已结清没清台的桌上再点：接出来的新单带着负责员工和熟客', async () => {
  const xiId = ok(await get(jie, '/bar/order/staff-options'), '负责员工').find((o) => o.name === '林夕').id
  const t = table()
  const id = ok(await post(jie, '/bar/order/open', { tableId: t.id, guests: 2, staffId: xiId, customerTail: '5910', customerName: '周女士' }), '开台')
  await place(jie, id, 1)
  ok(await post(jie, '/bar/pay/pay', { orderId: id, method: CASH, amount: 6800, requestId: rid() }), '收齐')
  await place(jie, id, 1) // 没清台又点：接一张新单
  const next = ok(await get(jie, '/bar/order/open-list'), '桌台上的单').find((o) => o.tableId === t.id && o.onTable)
  assert.notEqual(next.id, id)
  assert.deepEqual([next.staffName, next.customerTail, next.customerName], ['林夕', '5910', '周女士'])
})

test('两家店互相碰不到', async () => {
  const id = ok(await post(jie, '/bar/order/open', { tableId: table().id, guests: 2 }), '开台')
  await place(jie, id, 1, { hold: true })
  const [it] = await items(jie, id)
  for (const [path, body] of [['/bar/order/claim', { id }], ['/bar/order/precheck', { id, on: true }], ['/bar/order/item-fire', { id: it.id }], ['/bar/order/item-rush', { id: it.id }]]) {
    assert.notEqual((await post(B, path, body)).code, 0, 'B 店调 ' + path)
  }
  const r = await row(jie, id)
  assert.deepEqual([r.staffId ?? null, r.precheck, (await items(jie, id))[0].held, (await items(jie, id))[0].rushedAt ?? null], [null, false, true, null], '这张单没被动过')
})
