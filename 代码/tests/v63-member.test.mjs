// 0.6.0-Batch1 会员储值（模块 member）。五条红线：
// 1. 充卡不算酒水实收、单数；看板上单列"今日充值"。（0.6.4 起充值的本金算业绩归属员工的业绩，见 v64-team-rank.test.mjs）
// 2. 现金充卡算进这一班的应有现金（盲盘差额能看出来），撤回的减掉。
// 3. 扣卡消费记成一笔方式 5 的收款：看板上单列"会员消费"，不算进落袋的实收（大数字、走势、基线、近几期一个口径）；0.6.4 起不算业绩（充卡时已经算过了）；余额不够整笔不成；同时扣不会透支。
// 4. 退款原路退回卡里（先退回赠送、再退回本金）。
// 5. 建卡、充值、撤回、扣卡都要"经手现金和挂账"；撤回充值还要退款权限、记进风控日志；没开通用不了；别家店碰不到。
// 6. 两个人同时给一个新手机号充值：只建一张卡、两笔都成，不会互相卡死。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules, addGroupon, payGroupon, rid } from './lib.mjs'

const WX = 1, CASH = 3, MEMBER = 5, DENIED = 1100007000, LOW = 1100041006
let ctx, A, B, jie, wai, shou
const p = {}
const tables = []
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const table = () => { const t = tables.shift(); assert.ok(t, '桌台不够用了'); return t }
const pulse = async () => ok(await get(A, '/bar/work/pulse', { range: 'today' }), '看板')
const card = async (phone) => ok(await get(jie, '/bar/member/find', { phone }), '找卡')
const seat = async (n = 1) => {
  const t = table(); const id = ok(await post(jie, '/bar/order/open', { tableId: t.id, guests: 2 }), '开台')
  ok(await post(jie, '/bar/order/place', { orderId: id, items: [{ productId: p.gt, quantity: n }], requestId: rid() }), '点单')
  return { t, id }
}
const topup = (who, body) => post(who, '/bar/member/topup', { requestId: rid(), ...body })

before(async () => {
  ctx = await createShops(['A', 'B'], '会员测试')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['member', 'perf'])
  await setModules(ctx.root, B, ['member'])
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'M', start: 1, count: 18, seats: 4 }), '建桌台')
  ids.forEach((id, i) => tables.push({ id, no: 'M' + (i + 1) }))
  const cat = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  p.gt = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建商品')
  jie = await addStaff(A, '阿杰', { canShift: true, canRefund: true, canVoid: true })
  wai = await addStaff(A, '外场小陈', { canCash: false })
  shou = await addStaff(A, '收银小吴', {}) // 能经手现金，没有退款权限
})
after(async () => { await ctx.cleanup() })

test('充值：建卡、本金和赠送分开记；不算实收和单数，看板单列今日充值；同一个编号只充一次', async () => {
  const before = await pulse()
  const req = rid()
  const t1 = ok(await topup(jie, { phone: '13800138842', name: '林先生', principal: 50000, gift: 5000, payMethod: WX, requestId: req }), '充 500 送 50')
  assert.equal(ok(await topup(jie, { phone: '13800138842', name: '林先生', principal: 50000, gift: 5000, payMethod: WX, requestId: req }), '同一个编号再发'), t1)
  assert.notEqual((await topup(jie, { phone: '13800138842', principal: 60000, payMethod: WX, requestId: req })).code, 0, '同一个编号换了金额')
  const c = await card('13800138842')
  assert.deepEqual([c.name, c.phoneTail, c.principalBalance, c.giftBalance, c.balance, c.totalTopup], ['林先生', '8842', 50000, 5000, 55000, 50000])
  const after = await pulse()
  assert.deepEqual([after.rev, after.orders], [before.rev, before.orders], '充值不算实收、不算单数')
  assert.equal(after.memberTopup, (before.memberTopup || 0) + 50000, '今日充值只算本金')
  assert.equal((await topup(jie, { phone: '1380013', principal: 10000, payMethod: WX })).code, 1100041001)
  assert.equal((await topup(jie, { phone: '13800138842', principal: 50, payMethod: WX })).code, 1100041002)
  assert.equal((await topup(jie, { phone: '13800138842', principal: 10000, payMethod: 4 })).code, 1100041003)
})

test('扣卡结账：先扣本金再扣赠送；看板上单列会员消费、不算进落袋的实收；不算业绩（0.6.4 的新口径）；余额不够整笔不成', async () => {
  const c0 = await card('13800138842')
  const before = await pulse()
  const { t, id } = await seat(1)
  ok(await post(jie, '/bar/member/pay', { orderId: id, cardId: c0.id, amount: 6800, clearTable: true, requestId: rid() }), '扣卡 68 并清台')
  const c1 = await card('13800138842')
  assert.deepEqual([c1.principalBalance, c1.giftBalance, c1.totalSpend], [50000 - 6800, 5000, 6800])
  const after = await pulse()
  assert.equal(after.rev, before.rev, '扣卡消费不算进落袋的实收（单列）')
  const lastOf = (x) => (x.points.length ? x.points[x.points.length - 1].rev : 0)
  assert.equal(lastOf(after), lastOf(before), '走势的最后一个点跟大数字一个口径')
  assert.equal(after.recent[after.recent.length - 1], after.rev, '近几期的最后一期就是这一期的实收')
  assert.equal(after.memberSpend, (before.memberSpend || 0) + 6800)
  assert.equal(after.methods[String(MEMBER)], (before.methods[String(MEMBER)] || 0) + 6800)
  assert.equal(after.orders, before.orders + 1)
  assert.equal(after.memberTopup, before.memberTopup, '消费不动今日充值')
  // 0.6.4 的新口径：扣卡消费不算业绩（充卡时本金已经算给了经手人阿杰），每个人的业绩、笔数跟扣卡之前一样
  assert.deepEqual(after.staff, before.staff, '扣卡消费不算业绩：' + JSON.stringify(after.staff))
  assert.deepEqual(before.staff.map((s) => [s.name, s.amount, s.orderCount]), [['阿杰', 50000, 1]], '充的 500 本金算经手人的业绩，赠送的 50 不算')
  const open = ok(await get(jie, '/bar/order/open-list'), '桌台').filter((o) => o.tableId === t.id && o.onTable)
  assert.deepEqual(open, [], '结清并清台')
  // 余额不够：卡里还有 432 + 50，点 10 杯 680
  const big = await seat(10)
  const r = await post(jie, '/bar/member/pay', { orderId: big.id, cardId: c0.id, amount: 68000, requestId: rid() })
  assert.equal(r.code, LOW, '余额不够')
  assert.equal(ok(await get(jie, '/bar/pay/info', { orderId: big.id }), '取账').paid, 0, '整笔没成，单上没多出收款')
  assert.deepEqual([(await card('13800138842')).balance], [c1.balance], '卡里一分没动')
  // 把本金扣光再扣到赠送
  ok(await post(jie, '/bar/member/pay', { orderId: big.id, cardId: c0.id, amount: 45000, requestId: rid() }), '扣 450：本金 432 加赠送 18')
  const c2 = await card('13800138842')
  assert.deepEqual([c2.principalBalance, c2.giftBalance], [0, 5000 - 1800])
})

test('退款原路退回卡里：先退回赠送、再退回本金；原位全退也一样', async () => {
  const c0 = await card('13800138842')
  const big = ok(await get(jie, '/bar/order/open-list'), '桌台').find((o) => o.paid === 45000)
  const info = ok(await get(jie, '/bar/pay/info', { orderId: big.id }), '取账')
  const pay = info.payments.find((x) => x.method === MEMBER)
  ok(await post(jie, '/bar/pay/refund', { paymentId: pay.id, amount: 2000, reason: '点多了', requestId: rid() }), '退 20')
  let c = await card('13800138842')
  assert.deepEqual([c.principalBalance, c.giftBalance], [c0.principalBalance + 200, c0.giftBalance + 1800], '先把赠送的 18 退回，再退本金 2')
  ok(await post(jie, '/bar/pay/refund', { paymentId: pay.id, amount: 43000, reason: '全退', requestId: rid() }), '剩下的全退')
  c = await card('13800138842')
  assert.deepEqual([c.principalBalance, c.giftBalance], [43200, 5000], '回到扣这一笔之前')
  // 流水：充值、扣卡两笔、退回两笔
  const txns = ok(await get(jie, '/bar/member/txns', { cardId: c.id }), '流水')
  assert.deepEqual(txns.map((x) => x.type).sort(), [1, 2, 2, 3, 3])
})

test('同时扣同一张卡：加起来超过余额的只成一部分，卡不会透支', async () => {
  ok(await topup(jie, { phone: '13911225910', name: '周女士', principal: 10000, payMethod: WX }), '充 100')
  const c = await card('13911225910')
  const orders = await Promise.all([seat(1), seat(1), seat(1)].map((x) => x))
  const rs = await Promise.all(orders.map((o) => post(jie, '/bar/member/pay', { orderId: o.id, cardId: c.id, amount: 6800, requestId: rid() })))
  assert.equal(rs.filter((r) => r.code === 0).length, 1, '100 块只够付一杯 68：' + rs.map((r) => r.code).join(','))
  assert.ok(rs.filter((r) => r.code !== 0).every((r) => r.code === LOW))
  const after = await card('13911225910')
  assert.deepEqual([after.principalBalance, after.giftBalance], [3200, 0])
})

test('现金充值算进这一班的应有现金；撤回从应有现金里减；花掉一部分的撤不了', async () => {
  const tx = ok(await topup(jie, { phone: '13688993301', name: '陆先生', principal: 30000, gift: 3000, payMethod: CASH }), '现金充 300 送 30')
  const info = ok(await get(jie, '/bar/shift/blind-info'), '盲盘')
  const base = info.floatAmount - info.cashRefund - info.cashExpense
  // 这一班别的现金收款是 0（前面都是扣卡和微信充值），应有现金 = 备用金 + 现金充值 300
  const shift = ok(await get(A, '/bar/shift/current'), '店主看本班')
  assert.equal(shift.report.cashTopup, 30000)
  assert.equal(shift.report.cashExpected, base + shift.report.cashIn + 30000)
  assert.equal(shift.report.member > 0, true, '交班单上会员卡扣卡单列')
  // 撤回
  const c = await card('13688993301')
  assert.equal((await post(shou, '/bar/member/topup-undo', { txnId: tx, reason: '充错了', requestId: rid() })).code, DENIED, '没有退款权限的收银撤不了')
  const undoRid = rid()
  const undoId = ok(await post(jie, '/bar/member/topup-undo', { txnId: tx, reason: '充错了', requestId: undoRid }), '撤回')
  assert.equal(ok(await post(jie, '/bar/member/topup-undo', { txnId: tx, reason: '充错了', requestId: undoRid }), '同一个编号再点一次'), undoId, '回的是同一条')
  const audit = ok(await get(A, '/bar/work/audit'), '风控日志').filter((a) => a.kind === 'topupUndo')
  assert.deepEqual(audit.map((a) => [a.amount, a.fromMethod, a.signer, a.who]), [[30000, CASH, '陆先生', '阿杰']], '撤回充值进了风控日志')
  assert.equal((await post(jie, '/bar/member/topup-undo', { txnId: tx, requestId: rid() })).code, 1100041008, '撤过了')
  assert.deepEqual([(await card('13688993301')).balance], [0])
  assert.equal(ok(await get(A, '/bar/shift/current'), '店主看本班').report.cashTopup, 0, '撤回的从应有现金里减')
  // 花掉一部分的撤不了
  const tx2 = ok(await topup(jie, { phone: '13688993301', principal: 10000, payMethod: CASH }), '再充 100')
  const o = await seat(1)
  ok(await post(jie, '/bar/member/pay', { orderId: o.id, cardId: c.id, amount: 6800, requestId: rid() }), '花 68')
  assert.equal((await post(jie, '/bar/member/topup-undo', { txnId: tx2, requestId: rid() })).code, 1100041009)
})

test('要"经手现金和挂账"；没开通用不了；别家店碰不到', async () => {
  const c = await card('13800138842')
  assert.equal((await topup(wai, { phone: '13800000001', principal: 10000, payMethod: WX })).code, DENIED)
  assert.equal((await get(wai, '/bar/member/find', { phone: '13800138842' })).code, DENIED)
  const o = await seat(1)
  assert.equal((await post(wai, '/bar/member/pay', { orderId: o.id, cardId: c.id, amount: 6800, requestId: rid() })).code, DENIED)
  // 走普通收款接口塞方式 5 进不来
  assert.notEqual((await post(jie, '/bar/pay/pay', { orderId: o.id, method: MEMBER, amount: 6800, requestId: rid() })).code, 0)
  // 别家店
  assert.equal(ok(await get(B, '/bar/member/find', { phone: '13800138842' }), 'B 店找'), null, 'B 店没有这张卡')
  assert.notEqual((await post(B, '/bar/member/pay', { orderId: o.id, cardId: c.id, amount: 6800, requestId: rid() })).code, 0)
  assert.equal(ok(await get(B, '/bar/member/txns', { cardId: c.id }), 'B 店看流水').length, 0)
  // 关掉模块
  await setModules(ctx.root, A, ['member'], false)
  assert.notEqual((await get(jie, '/bar/member/find', { phone: '13800138842' })).code, 0)
  assert.equal((await pulse()).memberTopup ?? null, null, '没开通看板上不带充值')
  await setModules(ctx.root, A, ['member'])
})

test('两个人同时给一个新手机号充值：只建一张卡、每一笔都成', async () => {
  await setModules(ctx.root, A, ['member'])
  const phone = '13912345678'
  const rs = await Promise.all([1, 2, 3, 4, 5, 6].map(() => topup(jie, { phone, name: '新客', principal: 10000, payMethod: WX })))
  assert.deepEqual(rs.map((r) => r.code), [0, 0, 0, 0, 0, 0], JSON.stringify(rs.map((r) => r.msg)))
  const c = await card(phone)
  assert.deepEqual([c.principalBalance, c.totalTopup], [60000, 60000])
  assert.equal(ok(await get(jie, '/bar/member/list', { q: phone }), '列表').length, 1, '只有一张卡')
  // 同一个编号先后点两次：只充一次
  const one = rid()
  const a = ok(await post(jie, '/bar/member/topup', { phone, principal: 10000, payMethod: WX, requestId: one }), '充')
  assert.equal(ok(await post(jie, '/bar/member/topup', { phone, principal: 10000, payMethod: WX, requestId: one }), '再点一次'), a)
  assert.equal((await card(phone)).principalBalance, 70000)
})

test('看板的优惠让利里含团购券比原价少收的那一截（营业额才对得上）', async () => {
  const voucher = await addGroupon(A, { platform: 1, type: 2, name: '58 代 100', price: 5800, face: 10000 })
  const before = await pulse()
  const { id } = await seat(2) // 两杯 136
  ok(await payGroupon(A, { orderId: id, type: 2, grouponId: voucher, count: 1 }), '记一张代金券')
  const due = ok(await get(jie, '/bar/pay/info', { orderId: id }), '取账').remaining
  assert.equal(due, 3600, '136 − 团购优惠 42 − 券 58 = 36')
  ok(await post(jie, '/bar/pay/pay', { orderId: id, method: CASH, amount: due, clearTable: true, requestId: rid() }), '现金收齐')
  const after = await pulse()
  assert.equal(after.rev, before.rev + 9400, '落袋 58 + 36')
  assert.equal(after.discountAmount, before.discountAmount + 4200, '优惠里多了团购差价 42')
  assert.equal(after.rev + after.discountAmount + after.giftAmount + after.memberSpend - (before.rev + before.discountAmount + before.giftAmount + before.memberSpend), 13600, '营业额多了这两杯的原价 136')
})
