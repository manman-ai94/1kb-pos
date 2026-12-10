// 6.2 终极重画（2026-12-09）：盲盘交班；老板验收是事后签字，不卡开班（2026-12-10 照 Gemini 验收第 2 项改的，原来是验收后才能开下一班）。
// - 盲盘交班（/bar/shift/blind-close）人人能交：只填实点现金，交之前拿不到应有现金（/bar/shift/blind-info 只给备用金、现金退款、现金支出），
//   交完回现金差额。公式：应有现金 = 备用金 + 现金收款 − 现金退款 − 本班现金支出。
// - 交了这一班就结束了：没验收也照样能开台、收钱（收第一笔钱时自动开下一班）、手动开班；没结的桌留着。
//   以前是"验收之前不能开下一班"，老板半夜睡着没验，第二天全店收不了钱。
// - 验收（/bar/shift/accept，要交班权限）只是签字留痕、消掉待验收，不开班；验收过的不能再验收。攒了几张的按先后一张张验。
// - 老的交班（/bar/shift/close）照旧，交完不用验收。两家店互不相干。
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
const sell = async (who, cash) => {
  const t = table()
  const id = ok(await post(who, '/bar/order/open', { tableId: t.id, guests: 2 }), '开台')
  ok(await post(who, '/bar/order/place', { orderId: id, items: [{ productId: p.gt, quantity: 1 }], requestId: rid() }), '点单')
  if (cash) ok(await post(who, '/bar/pay/pay', { orderId: id, method: CASH, amount: cash, requestId: rid() }), '收现金')
  return id
}

before(async () => {
  ctx = await createShops(['A', 'B'], '盲盘交班测试')
  ;({ A, B } = ctx.shops)
  for (const S of [A, B]) {
    const areaId = ok(await post(S, '/bar/area/create', { name: '大厅' }), '建区域')
    const ids = ok(await post(S, '/bar/table/batch-create', { areaId, prefix: 'P', start: 1, count: 12, seats: 4 }), '建桌台')
    if (S === A) ids.forEach((id, i) => tables.push({ id, no: 'P' + (i + 1) }))
    const cat = ok(await post(S, '/bar/category/create', { name: '招牌' }), '建分类')
    const gt = ok(await post(S, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建商品')
    if (S === A) p.gt = gt
    else { p.bTable = ids[0]; p.bGt = gt }
  }
  jie = await addStaff(A, '阿杰', {}) // 什么权限都没开
})
after(async () => { await ctx.cleanup() })

test('盲盘交班：店员拿不到应有现金，交完才知道差多少；没验收也照常开台收钱，验收只是签字', async () => {
  await sell(jie, 6800)                 // 收齐一桌，现金 68
  const open = await sell(jie, 1000)     // 这一桌只收了 10 块，没结
  ok(await post(jie, '/bar/shift/expense-add', { amount: 2000, category: 2, note: '冰块', requestId: rid() }), '记现金支出 20')
  const info = ok(await get(jie, '/bar/shift/blind-info'), '盲盘面板的数')
  assert.ok(info.shiftId, '有进行中的班')
  assert.deepEqual([info.cashRefund, info.cashExpense, info.pendingId], [0, 2000, null])
  assert.deepEqual(Object.keys(info).filter((k) => /expected|cashIn|received/i.test(k)), [], '面板的数里没有现金收款、应有现金')
  assert.equal(ok(await get(jie, '/bar/shift/current'), '店员取当前班').report ?? null, null, '店员看不到交班单')
  // 应有 = 备用金 + 78 − 0 − 20；实点比应有少 5 块
  const expected = info.floatAmount + 7800 - 2000
  assert.equal(ok(await post(jie, '/bar/shift/blind-close', { shiftId: info.shiftId, cashCounted: expected - 500 }), '盲盘交班'), -500, '交完回差额')
  const after = ok(await get(jie, '/bar/shift/blind-info'), '交完再取')
  assert.deepEqual([after.shiftId, after.pendingId], [null, info.shiftId], '没有进行中的班，有一班等验收')
  // 没验收：照常营业。收钱时自动开了下一班，开台也行；没结的那桌还在
  ok(await post(jie, '/bar/pay/pay', { orderId: open, method: CASH, amount: 100, requestId: rid() }), '没验收也能收钱')
  const next = ok(await get(A, '/bar/shift/current'), '当前班').id
  assert.ok(next && next !== info.shiftId, '收钱时自动开了下一班')
  const free = table()
  ok(await post(jie, '/bar/order/open', { tableId: free.id, guests: 2 }), '没验收也能开台')
  assert.ok(ok(await get(jie, '/bar/order/open-list'), '桌台上的单').some((o) => o.id === open && o.onTable), '没结的桌留在桌上')
  const mid = ok(await get(jie, '/bar/shift/blind-info'), '开了新班以后的面板')
  assert.deepEqual([mid.shiftId, mid.pendingId, mid.pendingCount], [next, info.shiftId, 1], '新的一班开着，上一班的交班单还等着验收')
  // 验收：店员不行，店主行
  assert.notEqual((await post(jie, '/bar/shift/accept', { shiftId: info.shiftId })).code, 0, '阿杰没有交班权限')
  const pend = ok(await get(A, '/bar/shift/pending-accept'), '店主看等验收的班')
  assert.deepEqual([pend.id, pend.cashCounted, pend.report.cashExpected, pend.report.cashExpense], [info.shiftId, expected - 500, expected, 2000])
  assert.equal(ok(await post(A, '/bar/shift/accept', { shiftId: info.shiftId }), '验收'), info.shiftId, '回验收的这一班')
  assert.equal(ok(await get(A, '/bar/shift/current'), '当前班').id, next, '验收不开班、不换班')
  assert.equal(ok(await get(A, '/bar/shift/blind-info'), '验收以后的面板').pendingId, null, '待验收消掉了')
  assert.equal((await post(A, '/bar/shift/accept', { shiftId: info.shiftId })).code, 1100008021, '验收过的不能再验收')
  ok(await post(jie, '/bar/pay/pay', { orderId: open, method: CASH, amount: 5700, requestId: rid() }), '下一班接着收那桌的钱')
})

test('老的交班照旧：交完不用验收，直接能开下一班', async () => {
  const cur = ok(await get(A, '/bar/shift/current'), '当前班')
  ok(await post(A, '/bar/shift/close', { shiftId: cur.id, cashCounted: 0 }), '老办法交班')
  assert.equal(ok(await get(A, '/bar/shift/blind-info'), '面板').pendingId, null)
  await sell(jie, 6800)
  assert.ok(ok(await get(A, '/bar/shift/current'), '当前班').id !== cur.id, '收钱时自动开了新的一班')
})

test('两家店互不相干：B 店验收不了 A 店的班；老板好几天没验，攒下的交班单按先后一张张验', async () => {
  const info = ok(await get(jie, '/bar/shift/blind-info'), 'A 店面板')
  ok(await post(jie, '/bar/shift/blind-close', { shiftId: info.shiftId, cashCounted: 0 }), 'A 店盲盘交班')
  const b = ok(await post(B, '/bar/order/open', { tableId: p.bTable, guests: 2 }), 'B 店开台')
  ok(await post(B, '/bar/order/place', { orderId: b, items: [{ productId: p.bGt, quantity: 1 }], requestId: rid() }), 'B 店点单')
  ok(await post(B, '/bar/pay/pay', { orderId: b, method: CASH, amount: 6800, requestId: rid() }), 'B 店收钱不受影响')
  assert.equal(ok(await get(B, '/bar/shift/blind-info'), 'B 店面板').pendingId, null)
  assert.notEqual((await post(B, '/bar/shift/accept', { shiftId: info.shiftId })).code, 0, 'B 店验收不了 A 店的班')
  assert.notEqual((await post(B, '/bar/shift/blind-close', { shiftId: info.shiftId, cashCounted: 0 })).code, 0)
  assert.equal(ok(await get(A, '/bar/shift/blind-info'), 'A 店还等着').pendingId, info.shiftId)
  // A 店第二天接着干、又交了一班，老板还是没验：攒了两张，先给最早的那张
  await sell(jie, 6800)
  const second = ok(await get(jie, '/bar/shift/blind-info'), 'A 店第二班')
  assert.ok(second.shiftId && second.shiftId !== info.shiftId)
  ok(await post(jie, '/bar/shift/blind-close', { shiftId: second.shiftId, cashCounted: 0 }), 'A 店第二班也盲盘交了')
  const both = ok(await get(A, '/bar/shift/blind-info'), 'A 店攒了两张')
  assert.deepEqual([both.pendingId, both.pendingCount], [info.shiftId, 2])
  assert.equal(ok(await get(A, '/bar/shift/pending-accept'), '先验最早的').id, info.shiftId)
  ok(await post(A, '/bar/shift/accept', { shiftId: info.shiftId }), 'A 店验第一张')
  const left = ok(await get(A, '/bar/shift/blind-info'), '还剩一张')
  assert.deepEqual([left.pendingId, left.pendingCount], [second.shiftId, 1])
  ok(await post(A, '/bar/shift/accept', { shiftId: second.shiftId }), 'A 店验第二张')
  assert.equal(ok(await get(A, '/bar/shift/blind-info'), '都验完了').pendingId, null)
})
