// 6.2 终极重画（2026-12-09）：签单挂账。
// - 签单（/bar/pay/credit-sign）把单点部分还差的钱全部签掉，这张单结清；签单不记收款：今天的实收、各渠道、交班单的现金都不变。
// - 先收一部分再签：收到的算实收，签的不算。团购套餐没收券的不能签。签谁必须填。同一个操作编号不签两次。
// - 回款（/bar/pay/credit-repay，要交班权限）按回款方式（微信、支付宝、现金）补一笔真收款：回款那一刻起实收、这一班的账才多出这笔钱。回过款的不能再回。
// - 单数、业绩、提成（2026-12-10 照 Gemini 验收第 3 项改的）：签单那天都不算，回款那天才算。以前签单那天就算，老板看板上实收和业绩对不上。
// - 有签单没回款的单不能反结账；原位全退冲回时签单一起作废。
// - 签单账本（/bar/pay/credit-list）没回款的在前；今日订单那一行带 credit。两家店互相碰不到。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, enableCreditSign, addGroupon, setModules, rid } from './lib.mjs'

const WX = 1, CASH = 3
let ctx, A, B, jie, wang
const p = {}
const tables = []
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const table = () => { const t = tables.shift(); assert.ok(t, '桌台不够用了'); return t }
const info = async (who, orderId) => ok(await get(who, '/bar/pay/info', { orderId }), '取账')
const received = async () => ok(await get(A, '/bar/work/pulse', { range: 'today' }), '看板').rev
const counted = async () => ok(await get(A, '/bar/work/pulse', { range: 'today' }), '看板').orders
const perf = async () => ok(await get(A, '/bar/work/boss'), '老板工作台').staff.reduce((s, x) => s + x.amount, 0)
const shiftRep = async () => ok(await get(A, '/bar/shift/current'), '当前班').report
const openWith = async (who, quantity = 2) => {
  const id = ok(await post(who, '/bar/order/open', { tableId: table().id, guests: 2, staffId: who.userId }), '开台')
  ok(await post(who, '/bar/order/place', { orderId: id, items: [{ productId: p.gt, quantity }], requestId: rid() }), '点单')
  return id
}
const tabs = async () => ok(await get(A, '/bar/pay/credit-list'), '签单账本')

before(async () => {
  ctx = await createShops(['A', 'B'], '签单挂账测试')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['perf']) // 老板工作台上每个人的业绩，要开通了业绩和提成才有
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'P', start: 1, count: 16, seats: 4 }), '建桌台')
  ids.forEach((id, i) => tables.push({ id, no: 'P' + (i + 1) }))
  const cat = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  p.gt = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建商品')
  jie = await addStaff(A, '阿杰', {})
  await enableCreditSign(A, jie)
  wang = await addStaff(A, '王总', {})
  await enableCreditSign(A, wang)
})
after(async () => { await ctx.cleanup() })

test('签单：这张单结清，实收、渠道、现金、单数、业绩都不变；回款那一刻才算进实收、单数和业绩', async () => {
  const id = await openWith(jie, 2)                      // ¥136
  ok(await post(jie, '/bar/pay/pay', { orderId: id, method: CASH, amount: 3600, requestId: rid() }), '先收 36 现金')
  const [rev0, rep0, n0, perf0] = [await received(), await shiftRep(), await counted(), await perf()]
  assert.equal((await post(jie, '/bar/pay/credit-sign', { orderId: id, signer: ' ', requestId: rid() })).code, 1100033001, '挂账员工必须选')
  const requestId = rid()
  const tabId = ok(await post(jie, '/bar/pay/credit-sign', { orderId: id, creditStaffUserId: wang.userId, note: '接待朋友', requestId }), '签单')
  assert.equal(ok(await post(jie, '/bar/pay/credit-sign', { orderId: id, creditStaffUserId: wang.userId, requestId }), '同一个编号再来'), tabId, '不签两次')
  const i = await info(jie, id)
  assert.deepEqual([i.status, i.payable, i.paid, i.credit, i.remaining], [1, 13600, 3600, 10000, 0], '结清了：收到 36，签了 100')
  assert.equal(await received(), rev0, '签单不算实收')
  assert.deepEqual([await counted(), await perf()], [n0, perf0], '签单没回款：不算单数、不算业绩')
  assert.deepEqual([(await shiftRep()).cash, (await shiftRep()).received], [rep0.cash, rep0.received], '交班单的现金、实收不变')
  const t = (await tabs()).find((x) => x.id === tabId)
  assert.deepEqual([t.signer, t.amount, t.note, t.settled, t.signedByName, t.creditStaffId], ['王总', 10000, '接待朋友', false, '阿杰', wang.userId])
  const row = ok(await get(A, '/bar/order/closed-list'), '今日订单').find((r) => r.id === id)
  assert.deepEqual([row.payAmount, row.credit, row.methods], [13600, 10000, [CASH]])
  assert.deepEqual(ok(await get(jie, '/bar/pay/credit-signers'), '签过单的人'), ['王总'])
  // 回款：店员不行，店主行
  assert.notEqual((await post(jie, '/bar/pay/credit-repay', { id: tabId, method: WX, requestId: rid() })).code, 0, '阿杰没有交班权限')
  ok(await post(A, '/bar/pay/credit-repay', { id: tabId, method: WX, requestId: rid() }), '微信回款')
  assert.equal(await received(), rev0 + 10000, '回款并入今天的实收')
  assert.deepEqual([await counted(), await perf()], [n0 + 1, perf0 + 13600], '回款这一刻：单数加一，整张单的业绩算进来')
  const rows = ok(await get(A, '/bar/order/closed-list'), '今日订单').filter((r) => r.id === id && r.kind === 'settle')
  assert.deepEqual(rows.map((r) => [r.credit, r.creditRepaid]), [[0, false]], '同一天签了又回了款：今日订单里只留回款那一行，不重复')
  assert.equal((await shiftRep()).wechat, rep0.wechat + 10000, '交班单微信多了 100')
  const j = await info(A, id)
  assert.deepEqual([j.status, j.paid, j.credit], [1, 13600, 0])
  assert.equal((await tabs()).find((x) => x.id === tabId).settled, true)
  assert.equal((await post(A, '/bar/pay/credit-repay', { id: tabId, method: WX, requestId: rid() })).code, 1100033005, '回过款的不能再回')
})

test('团购套餐没收券的不能签；没有要签的钱不能签', async () => {
  const g = await addGroupon(A, { type: 1, platform: 1, name: '双人特调', price: 9900, contents: [{ qty: 2, productIds: [p.gt] }] })
  const id = ok(await post(jie, '/bar/order/open', { tableId: table().id, guests: 2 }), '开台')
  ok(await post(jie, '/bar/order/place', { orderId: id, items: [{ grouponId: typeof g === 'object' ? g.id : g, quantity: 1 }, { productId: p.gt, quantity: 1 }], requestId: rid() }), '点套餐和单点')
  assert.equal((await post(jie, '/bar/pay/credit-sign', { orderId: id, creditStaffUserId: wang.userId, requestId: rid() })).code, 1100033003)
  const empty = ok(await post(jie, '/bar/order/open', { tableId: table().id, guests: 2 }), '空单')
  assert.equal((await post(jie, '/bar/pay/credit-sign', { orderId: empty, creditStaffUserId: wang.userId, requestId: rid() })).code, 1100033002)
})

test('原位全退冲回时签单一起作废并禁止复台；未回款签单反结账自动撤销签单', async () => {
  const id = await openWith(jie, 1)                      // ¥68
  ok(await post(jie, '/bar/pay/pay', { orderId: id, method: CASH, amount: 2000, requestId: rid() }), '先收 20')
  const tabId = ok(await post(jie, '/bar/pay/credit-sign', { orderId: id, creditStaffUserId: wang.userId, requestId: rid() }), '签 48')
  assert.equal(ok(await post(A, '/bar/pay/refund-all', { orderId: id, reason: '原位全退冲回', requestId: rid() }), '原位全退'), 2000, '只退真收到的 20')
  assert.notEqual((await post(A, '/bar/order/reopen', { orderId: id })).code, 0, '原位全退作废(STATUS_VOID)禁止复台')
  const i = await info(A, id)
  assert.deepEqual([i.status, i.paid, i.credit], [1, 0, 0])
  assert.ok(!(await tabs()).some((x) => x.id === tabId), '作废的不在账本里')
  assert.equal((await post(A, '/bar/pay/credit-repay', { id: tabId, method: CASH, requestId: rid() })).code, 1100033005)
})

test('两家店互相碰不到', async () => {
  const id = await openWith(jie, 1)
  assert.notEqual((await post(B, '/bar/pay/credit-sign', { orderId: id, creditStaffUserId: B.userId, requestId: rid() })).code, 0)
  const tabId = ok(await post(jie, '/bar/pay/credit-sign', { orderId: id, creditStaffUserId: wang.userId, requestId: rid() }), '自己店签')
  assert.notEqual((await post(B, '/bar/pay/credit-repay', { id: tabId, method: CASH, requestId: rid() })).code, 0, '别家店回不了款')
  assert.deepEqual(ok(await get(B, '/bar/pay/credit-list'), 'B 店账本'), [])
  assert.deepEqual(ok(await get(B, '/bar/pay/credit-signers'), 'B 店签过单的人'), [])
  assert.equal((await tabs()).find((x) => x.id === tabId).settled, false)
})

test('回款能选现金、支付宝：钱记在选的那种方式上；签了还没回款的，今日订单那一行标着签了多少', async () => {
  const ALI = 2
  const a = await openWith(jie, 1), b = await openWith(jie, 1)
  const ta = ok(await post(jie, '/bar/pay/credit-sign', { orderId: a, creditStaffUserId: wang.userId, requestId: rid() }), '签 a')
  const tb = ok(await post(jie, '/bar/pay/credit-sign', { orderId: b, creditStaffUserId: jie.userId, requestId: rid() }), '签给另一名开通员工')
  assert.deepEqual(ok(await get(jie, '/bar/pay/credit-signers'), '签过单的人').slice(0, 2), ['阿杰', '王总'], '新签的员工进了名单')
  const row = ok(await get(A, '/bar/order/closed-list'), '今日订单').find((r) => r.id === a)
  assert.deepEqual([row.payAmount, row.credit, row.creditRepaid], [6800, 6800, false])
  const rep0 = await shiftRep()
  ok(await post(A, '/bar/pay/credit-repay', { id: ta, method: CASH, requestId: rid() }), '现金回款')
  ok(await post(A, '/bar/pay/credit-repay', { id: tb, method: ALI, requestId: rid() }), '支付宝回款')
  const rep1 = await shiftRep()
  assert.deepEqual([rep1.cash - rep0.cash, rep1.alipay - rep0.alipay, rep1.wechat - rep0.wechat], [6800, 6800, 0])
  assert.equal((await post(A, '/bar/pay/credit-repay', { id: ta, method: 4, requestId: rid() })).code !== 0, true, '团购券不是回款方式')
})

