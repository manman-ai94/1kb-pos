// 6.2 终极重画（2026-12-09）：订单里原位处理，不回桌台、不反结账。
// - 原位全退冲回（/bar/pay/refund-all）：已结清的单收到的钱按原来的方式全部退回，单子仍是已结清；今日订单那一行退掉的 = 应收。
//   一个事务做完；同一个操作编号再来一次不多退；没结清的单不让用；要岗位有退款的权限。
// - 原位改收款方式（/bar/pay/change-method）：已结清的单某一笔在现金、微信、支付宝之间改；交班单、今日订单跟着变；
//   改一次记一行；退过款的、团购券、别的班的不让改；要岗位有退款的权限。
// - 今日订单列表多回 methods（收到的钱是哪几种方式）和 lines（结清那一刻收钱的几行）。
// - 两家店互相碰不到。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, rid, sql } from './lib.mjs'

const WX = 1, ALI = 2, CASH = 3
let ctx, A, B, jie, boss
const p = {}
const tables = []
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const table = () => { const t = tables.shift(); assert.ok(t, '桌台不够用了'); return t }
const info = async (who, orderId) => ok(await get(who, '/bar/pay/info', { orderId }), '取账')
const closedRow = async (who, orderId) => ok(await get(who, '/bar/order/closed-list'), '今日订单').find((r) => r.id === orderId && r.kind === 'settle')
// 开台、点 2 杯金汤力（¥136）、收钱结清、清台。pays：[[方式, 分], ...]
const settled = async (who, pays) => {
  const t = table()
  const id = ok(await post(who, '/bar/order/open', { tableId: t.id, guests: 2 }), '开台')
  ok(await post(who, '/bar/order/place', { orderId: id, items: [{ productId: p.gt, quantity: 2 }], requestId: rid() }), '点单')
  for (const [method, amount] of pays) {
    const payId = ok(await post(who, '/bar/pay/pay', { orderId: id, method, amount, requestId: rid() }), '收款')
    if (method !== CASH) ok(await post(who, '/bar/pay/fake-confirm', { id: payId, method }), '模拟到账')
  }
  assert.equal((await info(who, id)).status, 1, '收齐自动结清')
  ok(await post(who, '/bar/order/clear', { orderId: id }), '清台')
  return id
}

before(async () => {
  ctx = await createShops(['A', 'B'], '原位处理测试')
  ;({ A, B } = ctx.shops)
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'P', start: 1, count: 20, seats: 4 }), '建桌台')
  ids.forEach((id, i) => tables.push({ id, no: 'P' + (i + 1) }))
  const cat = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  p.gt = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建商品')
  jie = await addStaff(A, '阿杰', {})                       // 什么权限都没开
  boss = await addStaff(A, '老王', { canRefund: true })      // 能退款
})
after(async () => { await ctx.cleanup() })

test('今日订单列表多回收款方式和明细', async () => {
  const id = await settled(jie, [[CASH, 3600], [WX, 10000]])
  const r = await closedRow(jie, id)
  assert.deepEqual(r.methods, [WX, CASH], '钱多的方式在前')
  assert.deepEqual(r.lines, [{ name: '金汤力', quantity: 2, amount: 13600 }])
})

test('原位全退：按原方式全部退回，单子仍是已结清；再来一次不多退', async () => {
  const id = await settled(jie, [[CASH, 3600], [WX, 10000]])
  const requestId = rid()
  assert.equal(ok(await post(boss, '/bar/pay/refund-all', { orderId: id, reason: '原位全退冲回', requestId }), '全退'), 13600)
  const i = await info(boss, id)
  assert.deepEqual([i.status, i.paid, i.refunded], [1, 0, 13600], '仍是已结清，收到的都退了')
  assert.deepEqual(i.payments.filter((x) => x.status === 1).map((x) => [x.method, x.refundedAmount]).sort(), [[WX, 10000], [CASH, 3600]].sort(), '每一笔按原方式退满')
  const r = await closedRow(boss, id)
  assert.deepEqual([r.payAmount, r.refundAmount, r.amount], [13600, 13600, 0], '今日订单那一行：应收不动，退掉的等于应收')
  assert.equal(ok(await post(boss, '/bar/pay/refund-all', { orderId: id, reason: '原位全退冲回', requestId }), '同一个编号再来'), 0, '不多退')
  assert.equal((await info(boss, id)).refunded, 13600)
})

test('原位全退：没结清的单不让用；没有退款权限的不让用', async () => {
  const t = table()
  const open = ok(await post(jie, '/bar/order/open', { tableId: t.id, guests: 2 }), '开台')
  ok(await post(jie, '/bar/order/place', { orderId: open, items: [{ productId: p.gt, quantity: 1 }], requestId: rid() }), '点单')
  ok(await post(jie, '/bar/pay/pay', { orderId: open, method: CASH, amount: 1000, requestId: rid() }), '先收一部分')
  assert.equal((await post(boss, '/bar/pay/refund-all', { orderId: open, requestId: rid() })).code, 1100031001, '没结清的在结账页处理')
  const id = await settled(jie, [[CASH, 13600]])
  assert.notEqual((await post(jie, '/bar/pay/refund-all', { orderId: id, requestId: rid() })).code, 0, '阿杰没有退款权限')
  assert.equal((await info(boss, id)).refunded, 0)
})

test('原位改收款方式：现金改成微信，交班单和今日订单跟着变，记一行', async () => {
  const id = await settled(jie, [[CASH, 13600]])
  const before = ok(await get(A, '/bar/shift/current'), '当前班')
  const payId = (await info(boss, id)).payments[0].id
  const requestId = rid()
  ok(await post(boss, '/bar/pay/change-method', { paymentId: payId, method: WX, requestId }), '改成微信')
  ok(await post(boss, '/bar/pay/change-method', { paymentId: payId, method: WX, requestId }), '同一个编号再来一次算做成了')
  assert.equal((await info(boss, id)).payments[0].method, WX)
  assert.deepEqual((await closedRow(boss, id)).methods, [WX])
  const after = ok(await get(A, '/bar/shift/current'), '当前班')
  assert.equal(after.report.cash, before.report.cash - 13600, '现金少了这一笔')
  assert.equal(after.report.wechat, before.report.wechat + 13600, '微信多了这一笔')
  assert.equal(after.report.received, before.report.received, '实收不变')
  const logs = sql(`SELECT from_method, to_method, amount FROM bar_pay_method_log WHERE tenant_id = ${A.tenantId} AND payment_id = ${payId}`)
  assert.deepEqual(logs, ['3\t1\t13600'], '记了一行：现金 → 微信 ¥136')
})

test('原位改收款方式：不让改的几种', async () => {
  const id = await settled(jie, [[CASH, 13600]])
  const payId = (await info(boss, id)).payments[0].id
  assert.equal((await post(boss, '/bar/pay/change-method', { paymentId: payId, method: CASH, requestId: rid() })).code, 1100031003, '已经是现金')
  assert.equal((await post(boss, '/bar/pay/change-method', { paymentId: payId, method: 4, requestId: rid() })).code, 1100031002, '不能改成团购券')
  assert.notEqual((await post(jie, '/bar/pay/change-method', { paymentId: payId, method: WX, requestId: rid() })).code, 0, '阿杰没有退款权限')
  ok(await post(boss, '/bar/pay/refund', { paymentId: payId, amount: 100, reason: '补偿', requestId: rid(), prorate: true }), '退一块钱')
  assert.equal((await post(boss, '/bar/pay/change-method', { paymentId: payId, method: WX, requestId: rid() })).code, 1100031004, '退过款的不改')
  // 没结清的单
  const t = table()
  const open = ok(await post(jie, '/bar/order/open', { tableId: t.id, guests: 2 }), '开台')
  ok(await post(jie, '/bar/order/place', { orderId: open, items: [{ productId: p.gt, quantity: 1 }], requestId: rid() }), '点单')
  const part = ok(await post(jie, '/bar/pay/pay', { orderId: open, method: CASH, amount: 1000, requestId: rid() }), '先收一部分')
  assert.equal((await post(boss, '/bar/pay/change-method', { paymentId: part, method: WX, requestId: rid() })).code, 1100031001, '没结清的在结账页处理')
})

test('原位改收款方式：交了班的那一笔不能改', async () => {
  const id = await settled(jie, [[CASH, 13600]])
  const payId = (await info(boss, id)).payments[0].id
  // 把这一笔挪到一个不是现在这一班的班上（当成上一班收的）
  sql(`UPDATE bar_payment SET shift_id = shift_id + 100000 WHERE tenant_id = ${A.tenantId} AND id = ${payId}`)
  assert.equal((await post(boss, '/bar/pay/change-method', { paymentId: payId, method: WX, requestId: rid() })).code, 1100031006)
  sql(`UPDATE bar_payment SET shift_id = shift_id - 100000 WHERE tenant_id = ${A.tenantId} AND id = ${payId}`)
})

test('两家店互相碰不到', async () => {
  const id = await settled(jie, [[CASH, 13600]])
  const payId = (await info(boss, id)).payments[0].id
  assert.notEqual((await post(B, '/bar/pay/refund-all', { orderId: id, requestId: rid() })).code, 0, '别家店全退不了')
  assert.notEqual((await post(B, '/bar/pay/change-method', { paymentId: payId, method: WX, requestId: rid() })).code, 0, '别家店改不了')
  const i = await info(boss, id)
  assert.deepEqual([i.refunded, i.payments[0].method], [0, CASH], '这张单没被动过')
  ok(await post(boss, '/bar/pay/change-method', { paymentId: payId, method: ALI, requestId: rid() }), '自己店改成支付宝')
  assert.deepEqual(sql(`SELECT COUNT(*) FROM bar_pay_method_log WHERE tenant_id = ${B.tenantId}`), ['0'], 'B 店没有记录')
})
