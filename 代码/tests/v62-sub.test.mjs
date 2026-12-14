// 6.2 终极重画（2026-12-09）：搭台（同一张桌上几张单各记各的）。
// - 新增搭台子单：同一张桌上多出一张单（第 1 张子单、第 2 张……），各点各的、各收各的钱。
// - 结清其中一张、别的还没结：结清的那张自己离桌，桌子不进待清台；最后一张结清才是待清台（一张已结清的单占着桌）。
//   先结清主单的：主单的位置让给还没结的那张，这张桌照样不能被别人再"开台"。
// - 合并搭台子单：都并进主单。空的子单可以撤。
// - 有子单的时候：不能转台、不能并到别的桌、不能撤主单。两家店互相碰不到。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, rid } from './lib.mjs'

const CASH = 3, BLOCKS = 1100037001
let ctx, A, B, jie
const p = {}
const tables = []
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const table = () => { const t = tables.shift(); assert.ok(t, '桌台不够用了'); return t }
const onTable = async (tableId) => ok(await get(jie, '/bar/order/open-list'), '桌台上的单').filter((o) => o.tableId === tableId && o.onTable)
const place = async (orderId, quantity = 1) => ok(await post(jie, '/bar/order/place', { orderId, items: [{ productId: p.gt, quantity }], requestId: rid() }), '点单')
const payAll = async (orderId, amount) => ok(await post(jie, '/bar/pay/pay', { orderId, method: CASH, amount, requestId: rid() }), '收现金')
const seat = async () => { const t = table(); const id = ok(await post(jie, '/bar/order/open', { tableId: t.id, guests: 2 }), '开台'); return { t, id } }

before(async () => {
  ctx = await createShops(['A', 'B'], '搭台测试')
  ;({ A, B } = ctx.shops)
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'P', start: 1, count: 16, seats: 4 }), '建桌台')
  ids.forEach((id, i) => tables.push({ id, no: 'P' + (i + 1) }))
  const cat = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  p.gt = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建商品')
  jie = await addStaff(A, '阿杰', {})
})
after(async () => { await ctx.cleanup() })

test('搭台：各点各的、各收各的；先结清子单，桌子不进待清台；最后一张结清才待清台', async () => {
  const { t, id: main } = await seat()
  await place(main, 1)
  const sub = ok(await post(jie, '/bar/order/sub-open', { id: main }), '新增搭台子单')
  await place(sub, 2)
  let list = await onTable(t.id)
  assert.deepEqual(list.map((o) => [o.id, o.subNo, o.amount]), [[main, 0, 6800], [sub, 1, 13600]])
  await payAll(sub, 13600)
  list = await onTable(t.id)
  assert.deepEqual(list.map((o) => [o.id, o.settled]), [[main, false]], '子单结清就离桌了，主单还在座')
  await payAll(main, 6800)
  list = await onTable(t.id)
  assert.deepEqual(list.map((o) => [o.id, o.settled]), [[main, true]], '最后一张结清：待清台')
  ok(await post(jie, '/bar/order/clear', { orderId: main }), '清台')
  assert.deepEqual(await onTable(t.id), [])
})

test('先结清主单：位置让给还没结的子单，这张桌别人开不了台', async () => {
  const { t, id: main } = await seat()
  await place(main, 1)
  const sub = ok(await post(jie, '/bar/order/sub-open', { id: main }), '新增搭台子单')
  await place(sub, 1)
  await payAll(main, 6800)
  assert.deepEqual((await onTable(t.id)).map((o) => [o.id, o.settled]), [[sub, false]], '主单离桌，子单还在')
  assert.notEqual((await post(jie, '/bar/order/open', { tableId: t.id, guests: 2 })).code, 0, '这张桌还有人，不能再开台')
  await payAll(sub, 6800)
  assert.deepEqual((await onTable(t.id)).map((o) => [o.id, o.settled]), [[sub, true]])
  ok(await post(jie, '/bar/order/clear', { orderId: sub }), '清台')
  ok(await post(jie, '/bar/order/open', { tableId: t.id, guests: 2 }), '清了台就能再开')
})

test('合并搭台子单；空的子单可以撤', async () => {
  const { t, id: main } = await seat()
  await place(main, 1)
  const s1 = ok(await post(jie, '/bar/order/sub-open', { id: main }), '子单 1')
  const s2 = ok(await post(jie, '/bar/order/sub-open', { id: main }), '子单 2')
  await place(s1, 2)
  assert.deepEqual((await onTable(t.id)).map((o) => o.subNo), [0, 1, 2])
  ok(await post(jie, '/bar/order/cancel', { id: s2 }), '撤掉空的子单 2')
  ok(await post(jie, '/bar/order/sub-merge', { id: s1 }), '合并')
  const list = await onTable(t.id)
  assert.deepEqual(list.map((o) => [o.id, o.amount]), [[main, 20400]], '都并进了主单')
})

test('有子单的时候：不能撤主单；0.8.0 #8 支持子单独立转台/并台，主单转走后子单自动顶上原桌', async () => {
  const { id: main } = await seat()
  const sub = ok(await post(jie, '/bar/order/sub-open', { id: main }), '子单')
  await place(sub, 1)
  const other = await seat(); await place(other.id, 1)
  const free = table()
  assert.equal((await post(jie, '/bar/order/cancel', { id: main })).code, BLOCKS, '有子单时不能撤主单')
  ok(await post(jie, '/bar/order/merge', { fromId: other.id, toId: main }), '别的桌并进这张桌的主单可以')
  // 子单独立转台到空台 free
  ok(await post(jie, '/bar/order/move', { orderId: sub, tableId: free.id }), '拼台子单可独立转台')
  // 转台后还能再并入别的桌
  const other2 = await seat(); await place(other2.id, 1)
  ok(await post(jie, '/bar/order/merge', { fromId: sub, toId: other2.id }), '转台后可并入他桌')
})

// 2026-12-10 加的（Gemini 验收第 7 项）：以前只看主单自己，整桌明明超了低消、主单结账还要补差
test('搭台的低消按整桌算：整桌够了谁都不补；不够的补在最后结的那一张上，先结的不补', async () => {
  const info = async (orderId) => ok(await get(jie, '/bar/pay/info', { orderId }), '取账')
  // 一、主单低消 300、自己只点了 68，子单点了 4 杯（272）：整桌 340 够了，两张都不补
  let t = table()
  let main = ok(await post(jie, '/bar/order/open', { tableId: t.id, guests: 4, minSpend: 30000 }), '开台带低消')
  await place(main, 1)
  assert.equal((await info(main)).minDiff, 23200, '没搭台时照旧：自己差 232')
  let sub = ok(await post(jie, '/bar/order/sub-open', { id: main }), '搭台')
  await place(sub, 4)
  assert.deepEqual([(await info(main)).minDiff, (await info(sub)).minDiff], [0, 0], '整桌 340 超过低消 300，主单不用补差')
  let rows = await onTable(t.id)
  assert.deepEqual(rows.map((o) => [o.sitMinSpend, o.sitSpend]), [[30000, 34000], [30000, 34000]], '桌台列表回整桌的低消和已消费')
  await payAll(main, 6800)
  await payAll(sub, 27200)
  // 二、整桌不够（主单 68、子单 68，低消 300）：子单先结，不补；主单最后结，补 300 − 136 = 164
  t = table()
  main = ok(await post(jie, '/bar/order/open', { tableId: t.id, guests: 4, minSpend: 30000 }), '开台带低消')
  await place(main, 1)
  sub = ok(await post(jie, '/bar/order/sub-open', { id: main }), '搭台')
  await place(sub, 1)
  assert.deepEqual([(await info(main)).minDiff, (await info(sub)).minDiff], [0, 0], '两张都还没结：先都不补')
  await payAll(sub, 6800)
  assert.deepEqual([(await info(sub)).status, (await info(sub)).payable], [1, 6800], '子单先结：只收它自己的 68')
  let i = await info(main)
  assert.deepEqual([i.minDiff, i.payable], [16400, 23200], '主单是最后一张：补 164，应收 68 + 164')
  rows = await onTable(t.id)
  assert.deepEqual([rows.length, rows[0].sitMinSpend, rows[0].sitSpend], [1, 30000, 13600], '离桌的子单的消费也算在整桌里')
  await payAll(main, 23200)
  assert.equal((await info(main)).status, 1)
  assert.equal((await info(sub)).minDiff, 0, '先结的那张结清以后不会被回头改成要补')
  // 三、反过来：主单先结（不补），最后剩下的子单补
  t = table()
  main = ok(await post(jie, '/bar/order/open', { tableId: t.id, guests: 4, minSpend: 30000 }), '开台带低消')
  await place(main, 1)
  sub = ok(await post(jie, '/bar/order/sub-open', { id: main }), '搭台')
  await place(sub, 1)
  await payAll(main, 6800)
  assert.deepEqual([(await info(main)).status, (await info(main)).minDiff], [1, 0], '主单先结：不补')
  i = await info(sub)
  assert.deepEqual([i.minDiff, i.payable], [16400, 23200], '剩下的子单是最后一张：补 164')
  await payAll(sub, 23200)
})

test('两家店互相碰不到', async () => {
  const { t, id: main } = await seat()
  assert.notEqual((await post(B, '/bar/order/sub-open', { id: main })).code, 0)
  assert.notEqual((await post(B, '/bar/order/sub-merge', { id: main })).code, 0)
  assert.equal((await onTable(t.id)).length, 1)
})
