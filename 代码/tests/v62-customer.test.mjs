// 6.2（2026-12-10，Gemini 拍板）：熟客小抄。按手机尾号记称呼和口味，同一个尾号只有一条；
// 从桌台详情里记的带上单号，这张单还没填熟客的顺手填上；店里人人能看能记；两家店互相看不到。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff } from './lib.mjs'

let ctx, A, B, jie
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const notes = async (who) => ok(await get(who, '/bar/customer/notes'), '取小抄')

before(async () => {
  ctx = await createShops(['A', 'B'], '熟客小抄测试')
  ;({ A, B } = ctx.shops)
  jie = await addStaff(A, '阿杰', {})
})
after(async () => { await ctx.cleanup() })

test('记小抄：同一个尾号只有一条，再记就是改；什么权限都没有的店员也能记；乱填的不行', async () => {
  ok(await post(jie, '/bar/customer/note-save', { tail: '8842', name: '林先生', pref: '少糖 · 老冰球' }), '阿杰记一条')
  assert.deepEqual(await notes(A), [{ tail: '8842', name: '林先生', pref: '少糖 · 老冰球', orderId: null }])
  ok(await post(A, '/bar/customer/note-save', { tail: '8842', name: '', pref: '泥煤党 · 不要柠檬' }), '改口味，称呼不填就不动')
  assert.deepEqual((await notes(jie)).map((n) => [n.tail, n.name, n.pref]), [['8842', '林先生', '泥煤党 · 不要柠檬']])
  assert.equal((await post(jie, '/bar/customer/note-save', { tail: '884', pref: 'x' })).code, 1100040001)
  assert.equal((await post(jie, '/bar/customer/note-save', { tail: 'abcd', pref: 'x' })).code, 1100040001)
  assert.equal((await post(jie, '/bar/customer/note-save', { tail: '1234', pref: '长'.repeat(61) })).code, 1100040002)
})

test('从桌台详情里记：这张单还没填熟客的顺手填上；已经填了别人的不改', async () => {
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const [t1, t2] = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'N', start: 1, count: 2, seats: 4 }), '建桌台')
  const plain = ok(await post(jie, '/bar/order/open', { tableId: t1, guests: 2 }), '开台没填熟客')
  ok(await post(jie, '/bar/customer/note-save', { tail: '5910', name: '周女士', pref: '加苏打水', orderId: plain }), '记在这张单上')
  let row = ok(await get(jie, '/bar/order/open-list'), '桌台').find((o) => o.id === plain)
  assert.deepEqual([row.customerTail, row.customerName], ['5910', '周女士'], '单上填上了')
  const known = ok(await post(jie, '/bar/order/open', { tableId: t2, guests: 2, customerTail: '8842', customerName: '林先生' }), '开台时填了熟客')
  ok(await post(jie, '/bar/customer/note-save', { tail: '3301', name: '陆先生', pref: '纯饮', orderId: known }), '给别的尾号记小抄')
  row = ok(await get(jie, '/bar/order/open-list'), '桌台').find((o) => o.id === known)
  assert.deepEqual([row.customerTail, row.customerName], ['8842', '林先生'], '单上已经有熟客的不改')
  assert.ok((await notes(jie)).some((n) => n.tail === '3301' && n.pref === '纯饮'), '小抄照记')
})

test('两家店互相看不到', async () => {
  assert.deepEqual(await notes(B), [])
  ok(await post(B, '/bar/customer/note-save', { tail: '8842', name: '别家的林先生', pref: '多冰' }), 'B 店同一个尾号各记各的')
  assert.deepEqual((await notes(B)).map((n) => n.name), ['别家的林先生'])
  assert.equal((await notes(A)).find((n) => n.tail === '8842').name, '林先生', 'A 店的没被改')
})
