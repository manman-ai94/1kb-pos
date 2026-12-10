// 开台和撤台的测试。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff } from './lib.mjs'

let ctx, A, B, staff
const t = {}
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }

before(async () => {
  ctx = await createShops(['A', 'B'], '开台测试')
  ;({ A, B } = ctx.shops)
  const areaId = ok(await call('POST', '/bar/area/create', { ...A, body: { name: '大厅' } }), '建区域')
  const ids = ok(await call('POST', '/bar/table/batch-create', { ...A, body: { areaId, prefix: 'A', start: 1, count: 4, seats: 4 } }), '建桌台')
  ;[t.a1, t.a2, t.a3, t.a4] = ids
  ok(await call('PUT', '/bar/table/update-status', { ...A, body: { id: t.a4, status: 1 } }), '停用 A4')
  const areaB = ok(await call('POST', '/bar/area/create', { ...B, body: { name: '大厅' } }), 'B 店建区域')
  t.b1 = ok(await call('POST', '/bar/table/create', { ...B, body: { areaId: areaB, no: 'A1', seats: 2 } }), 'B 店建桌台')
  // 一个普通店员：开台、撤台是店员每天的活。员工页加的，岗位什么都没开（"店铺"套餐里没有底座的建账号权限，小事 8 起不走底座的接口）
  staff = await addStaff(A, '小周')
})
after(async () => { await ctx.cleanup() })

test('店员能开台，开了之后在"进行中"里看得到', async () => {
  t.order = ok(await call('POST', '/bar/order/open', { ...staff, body: { tableId: t.a1, guests: 2 } }), '开台')
  const list = ok(await call('GET', '/bar/order/open-list', staff), '取进行中的单')
  const o = list.find((x) => x.id === t.order)
  assert.ok(o, '刚开的台应该在进行中的单里')
  assert.equal(o.tableId, t.a1)
  assert.equal(o.tableNo, 'A1')
  assert.equal(o.guests, 2)
  assert.equal(o.openedByName, '小周')
  assert.equal(o.amount, 0)
})

test('已经开台的桌不能再开一次', async () => {
  const again = await call('POST', '/bar/order/open', { ...A, body: { tableId: t.a1, guests: 3 } })
  assert.notEqual(again.code, 0)
})

test('两个人同时给同一张空桌开台，只有一个成功', async () => {
  const results = await Promise.all(Array.from({ length: 6 }, () => call('POST', '/bar/order/open', { ...staff, body: { tableId: t.a2, guests: 2 } })))
  assert.equal(results.filter((r) => r.code === 0).length, 1, '同时开台应该恰好成功一个')
  const open = ok(await call('GET', '/bar/order/open-list', A), '取进行中的单')
  assert.equal(open.filter((o) => o.tableId === t.a2).length, 1, '这张桌应该只有一张进行中的单')
})

test('停用的桌、不存在的桌、别家店的桌都开不了台；人数要在 1 到 99', async () => {
  for (const body of [{ tableId: t.a4, guests: 2 }, { tableId: 99999999, guests: 2 }, { tableId: t.b1, guests: 2 }, { tableId: t.a3, guests: 0 }, { tableId: t.a3, guests: 100 }, { tableId: t.a3, guests: 2.5 }, { tableId: t.a3 }]) {
    const r = await call('POST', '/bar/order/open', { ...A, body })
    assert.notEqual(r.code, 0, `这样不应该能开台：${JSON.stringify(body)}`)
  }
})

test('B 店看不到、也撤不了 A 店的单', async () => {
  const list = ok(await call('GET', '/bar/order/open-list', B), 'B 店取进行中的单')
  assert.equal(list.length, 0)
  const r = await call('POST', '/bar/order/cancel', { ...B, body: { id: t.order } })
  assert.notEqual(r.code, 0, 'B 店不应该能撤 A 店的台')
  const still = ok(await call('GET', '/bar/order/open-list', A), 'A 店取进行中的单')
  assert.ok(still.some((o) => o.id === t.order), 'A 店的单应该还在')
})

test('撤台之后桌子空出来，可以再开；撤过的单不能再撤', async () => {
  ok(await call('POST', '/bar/order/cancel', { ...staff, body: { id: t.order } }), '撤台')
  const list = ok(await call('GET', '/bar/order/open-list', A), '取进行中的单')
  assert.ok(!list.some((o) => o.id === t.order))
  assert.notEqual((await call('POST', '/bar/order/cancel', { ...staff, body: { id: t.order } })).code, 0, '撤过的单不应该能再撤')
  ok(await call('POST', '/bar/order/open', { ...staff, body: { tableId: t.a1, guests: 5 } }), '同一张桌再开台')
})
