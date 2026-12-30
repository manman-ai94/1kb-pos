// 0.9.3 #8 #9 待收现金（/bar/cash-call/*）、#13 订单详情三栏数据、#15 营业时段文案、#17 会员本金 / 赠送拆开、#18 收款总额：
// 第 ⑦ 项边界：
// 1. 组合付中途取消：扫码没到账时推不了剩下的现金；扫码真到账后才推、金额是剩下的现金。
// 2. 推了以后客人又加酒、退品：确认时按那一刻最新的应收核验（带的金额对不上拒收）；重复推更新同一条，不生成第二张卡。
// 3. 换桌：卡片桌号跟着走；并台：卡片自动清掉，不留孤儿卡。
// 4. 会员卡本金 + 赠送混扣再退：看板会员本金、会员赠送按退款后净值，加起来 = 会员消费。
// 6. 两店隔离；写接口带 requestId 防连点。
// 推单不算实收、不进钱箱：确认入箱前看板现金不动。
// 收款总额 = 微信 + 支付宝 + 现金 + 团购 + 会员充值净额 = 营业额 + 会员充值 − (会员本金 + 会员赠送)，0 分尾差。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules, rid, sql } from './lib.mjs'

const WX = 1, CASH = 3, MEMBER = 5
let ctx, A, B, bar, wai
const p = {}
const tables = []
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const table = () => { const t = tables.shift(); assert.ok(t, '桌台不够用了'); return t }
const seat = async (items, who = wai) => {
  const t = table()
  const id = ok(await post(who, '/bar/order/open', { tableId: t.id, guests: 2 }), '开台')
  ok(await post(who, '/bar/order/place', { orderId: id, items: items.map(([productId, quantity]) => ({ productId, quantity })), requestId: rid() }), '点单')
  return { t, id }
}
const list = async (who = wai) => ok(await get(who, '/bar/cash-call/list'), '待收现金清单')
const pulse = async (range = 'today') => ok(await get(A, '/bar/work/pulse', { range }), '看板')
const itemsOf = async (id) => ok(await get(bar, '/bar/order/get', { id }), '取单').batches.flatMap((b) => b.items)
const scan = async (id, amount) => {
  const pay = ok(await post(bar, '/bar/pay/pay', { orderId: id, method: WX, amount, requestId: rid() }), '出码')
  return pay
}

before(async () => {
  ctx = await createShops(['A', 'B'], '待收现金看板测试')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['member', 'perf'])
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'Q', start: 1, count: 20, seats: 4 }), '建桌台')
  ids.forEach((id, i) => tables.push({ id, no: 'Q' + (i + 1) }))
  const cat = ok(await post(A, '/bar/category/create', { name: '酒水' }), '建分类')
  p.beer = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '精酿', price: 10000 }), '建商品')
  p.shot = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '小酒', price: 3000 }), '建商品')
  bar = await addStaff(A, '吧台阿杰', { canShift: true, canRefund: true, canGift: true, canVoid: true })
  wai = await addStaff(A, '外场小陈', { canCash: false })
})
after(async () => { await ctx.cleanup() })

test('第 ⑦ 项 1：组合付扫码没到账推不了；扫码取消了绝不生成；到账后推剩下的现金；推单不算实收，确认入箱才算', async () => {
  const { t, id } = await seat([[p.beer, 5]])
  const cash0 = (await pulse()).methods?.[CASH] || 0
  const pay1 = await scan(id, 30000)
  assert.equal((await post(wai, '/bar/cash-call/call', { orderId: id, amount: 20000, requestId: rid() })).code, 1100050002, '扫码还没到账：推不了')
  ok(await post(bar, '/bar/pay/cancel-pending', { id: pay1 }), '客人取消扫码')
  assert.deepEqual((await list()).filter((l) => l.orderId === id), [], '取消了也没有生成待收现金')
  const pay2 = await scan(id, 30000)
  ok(await post(bar, '/bar/pay/fake-confirm', { id: pay2, method: WX }), '扫码到账')
  assert.equal((await post(wai, '/bar/cash-call/call', { orderId: id, amount: 20001, requestId: rid() })).code, 1100050003, '比还差的多：不行')
  const ev = ok(await post(wai, '/bar/cash-call/call', { orderId: id, amount: 20000, requestId: rid() }), '推剩下的现金 200')
  const row = (await list()).find((l) => l.id === ev)
  assert.deepEqual([row.orderId, row.tableNo, row.amount, row.calledBy, row.guests, row.subNo || 0, row.itemIds], [id, t.no, 20000, '外场小陈', 2, 0, []])
  assert.ok(row.openedAt, '带开台时间')
  // 推单不算实收、不进钱箱
  assert.equal((await pulse()).methods?.[CASH] || 0, cash0, '推了还没收：现金实收不动')
  // 外场自己确认不了
  assert.notEqual((await post(wai, '/bar/cash-call/confirm', { id: ev, expectedAmount: 20000, requestId: rid() })).code, 0)
  // 吧台确认：同一个 requestId 连点三下，只收一次
  const req = rid()
  const rs = await Promise.all([1, 2, 3].map(() => post(bar, '/bar/cash-call/confirm', { id: ev, expectedAmount: 20000, requestId: req })))
  assert.equal(rs.filter((r) => r.code === 0).length >= 1, true)
  const info = ok(await get(bar, '/bar/pay/info', { orderId: id }), '取账')
  assert.deepEqual([info.status, info.payments.filter((x) => x.method === CASH).map((x) => x.amount)], [1, [20000]], '只收了一笔现金 200，单结清了')
  assert.equal(((await pulse()).methods?.[CASH] || 0) - cash0, 20000, '确认入箱后才进现金实收')
})

test('第 ⑦ 项 2：推了以后加酒、退品，确认按那一刻最新的核验；重复推更新同一条；带金额的按 min(金额, 还差的)', async () => {
  const { id } = await seat([[p.beer, 1]])
  const ev = ok(await post(wai, '/bar/cash-call/call', { orderId: id, requestId: rid() }), '整单推')
  assert.equal(ok(await post(wai, '/bar/cash-call/call', { orderId: id, requestId: rid() }), '再推一次'), ev, '还是那一条')
  ok(await post(wai, '/bar/order/place', { orderId: id, items: [{ productId: p.shot, quantity: 1 }], requestId: rid() }), '加一杯小酒')
  assert.equal((await list()).find((l) => l.id === ev).amount, 13000, '整单的跟着最新的应收')
  assert.equal((await post(bar, '/bar/cash-call/confirm', { id: ev, expectedAmount: 10000, requestId: rid() })).code, 1100043005, '拿旧金额确认：拒收、让刷新')
  // 退掉小酒
  const shot = (await itemsOf(id)).find((i) => i.productId === p.shot).id
  ok(await post(bar, '/bar/order/void-item', { itemId: shot, quantity: 1, reason: '点错了' }), '退小酒')
  assert.equal((await list()).find((l) => l.id === ev).amount, 10000)
  // 改成只推一部分（客人说先付 60 现金）：同一条更新
  assert.equal(ok(await post(wai, '/bar/cash-call/call', { orderId: id, amount: 6000, requestId: rid() }), '改推 60'), ev, '同一条')
  assert.equal((await list()).filter((l) => l.orderId === id).length, 1, '不生成第二张卡')
  assert.equal((await list()).find((l) => l.id === ev).amount, 6000)
  ok(await post(wai, '/bar/order/place', { orderId: id, items: [{ productId: p.shot, quantity: 1 }], requestId: rid() }), '又加一杯')
  assert.equal((await list()).find((l) => l.id === ev).amount, 6000, '带金额的：加了酒也只收说好的 60')
  assert.equal(ok(await post(bar, '/bar/cash-call/confirm', { id: ev, expectedAmount: 6000, requestId: rid() }), '确认 60'), 6000)
  const info = ok(await get(bar, '/bar/pay/info', { orderId: id }), '取账')
  assert.deepEqual([info.status, info.paid], [0, 6000], '还差 70 没收，单还开着')
  assert.deepEqual((await list()).filter((l) => l.orderId === id), [], '这一条处理掉了')
})

test('老路径 /bar/pay/call-cashier 也认 amount（前端在用老路径）；送了又退的赠送在详情里是 voided 一行', async () => {
  const { id } = await seat([[p.beer, 2]])
  const ev = ok(await post(wai, '/bar/pay/call-cashier', { orderId: id, amount: 5000 }), '老路径带金额')
  assert.equal((await list()).find((l) => l.id === ev).amount, 5000)
  ok(await post(wai, '/bar/cash-call/cancel', { id: ev }), '撤掉')
  const beer = (await itemsOf(id)).find((i) => i.productId === p.beer).id
  ok(await post(bar, '/bar/order/gift-item', { itemId: beer, quantity: 2, reason: '熟客' }), '送两杯')
  ok(await post(bar, '/bar/order/void-item', { itemId: beer, quantity: 1, reason: '不要了' }), '退掉一杯送的')
  const od = ok(await get(bar, '/bar/order/get', { id }), '订单详情')
  assert.deepEqual(od.gifts.map((g) => [g.name, g.quantity, g.voided, g.amount]).sort(), [['精酿', 1, false, 10000], ['精酿', 1, true, 10000]].sort())
  assert.equal(od.giftAmount, 10000, '退掉的那杯不算')
})

test('按品分账推现金：只收勾的那几样，收完标成已付', async () => {
  const { id } = await seat([[p.beer, 1], [p.shot, 1]])
  const items = await itemsOf(id)
  const beer = items.find((i) => i.productId === p.beer).id
  const ev = ok(await post(wai, '/bar/cash-call/call', { orderId: id, itemIds: [beer], requestId: rid() }), '只推精酿')
  const row = (await list()).find((l) => l.id === ev)
  assert.deepEqual([row.amount, row.itemIds], [10000, [beer]])
  assert.equal(ok(await post(bar, '/bar/cash-call/confirm', { id: ev, expectedAmount: 10000, requestId: rid() }), '确认'), 10000)
  const after = await itemsOf(id)
  assert.equal(after.find((i) => i.id === beer).paidMark, true, '精酿标成已付')
  assert.equal(ok(await get(bar, '/bar/pay/info', { orderId: id }), '取账').paid, 10000)
})

test('第 ⑦ 项 3：换桌后卡片桌号跟着走；并台后卡片自动清掉', async () => {
  const a = await seat([[p.beer, 1]])
  const ev = ok(await post(wai, '/bar/cash-call/call', { orderId: a.id, requestId: rid() }), '推')
  const to = table()
  ok(await post(bar, '/bar/order/move', { orderId: a.id, tableId: to.id }), '换桌')
  assert.equal((await list()).find((l) => l.id === ev).tableNo, to.no, '桌号跟着走')
  const b = await seat([[p.shot, 1]])
  ok(await post(bar, '/bar/order/merge', { fromId: a.id, toId: b.id }), '并台：a 并进 b')
  assert.deepEqual((await list()).filter((l) => l.id === ev), [], '并走的那张单的卡片没了')
  assert.equal(sql(`select status from bar_live_event where id = ${ev}`)[0], '1', '那一条划掉了，不是孤儿')
})

test('两店隔离：B 店推不了、看不到、确认不了 A 店的', async () => {
  const { id } = await seat([[p.beer, 1]])
  const ev = ok(await post(wai, '/bar/cash-call/call', { orderId: id, requestId: rid() }), '推')
  assert.notEqual((await post(B, '/bar/cash-call/call', { orderId: id, requestId: rid() })).code, 0)
  assert.deepEqual(ok(await get(B, '/bar/cash-call/list'), 'B 的清单'), [])
  assert.notEqual((await post(B, '/bar/cash-call/confirm', { id: ev, requestId: rid() })).code, 0)
  ok(await post(wai, '/bar/cash-call/cancel', { id: ev }), '自己撤')
})

test('#13 #15 #17 #18：会员本金、赠送拆开，收款总额两式恒等；营业时段文案；订单详情的充值、赠送', async () => {
  const before0 = await pulse()
  const { t, id } = await seat([[p.beer, 4]], bar)
  // 送一杯：应收 300
  const beer = (await itemsOf(id)).find((i) => i.productId === p.beer).id
  ok(await post(bar, '/bar/order/gift-item', { itemId: beer, quantity: 1, reason: '熟客' }), '送一杯')
  // 桌上充卡：本金 100 送 20（有效）+ 再充 50 后撤回（验证撤回扣掉充值净额且在订单详情留痕 undone=true）
  const topTxn = ok(await post(A, '/bar/member/topup', { phone: '13800009393', name: '桌上卡', principal: 10000, gift: 2000, payMethod: WX, tableNo: t.no, requestId: rid() }), '桌上充卡')
  const undoTxn = ok(await post(A, '/bar/member/topup', { phone: '13800009393', name: '桌上卡', principal: 5000, gift: 0, payMethod: WX, tableNo: t.no, requestId: rid() }), '桌上多充50准备撤')
  ok(await post(A, '/bar/member/topup-undo', { txnId: undoTxn, reason: '充错了', requestId: rid() }), '1.5.0 #6a：撤回多充的50')
  const c = ok(await get(bar, '/bar/member/find', { phone: '13800009393' }), '找卡')
  // 300 = 扣卡 120（本金 100 + 赠送 20）+ 微信 80 + 现金 100
  const cardPay = ok(await post(bar, '/bar/member/pay', { orderId: id, cardId: c.id, amount: 12000, requestId: rid() }), '扣卡 120')
  const wx = await scan(id, 8000)
  ok(await post(bar, '/bar/pay/fake-confirm', { id: wx, method: WX }), '微信到账')
  ok(await post(bar, '/bar/pay/pay', { orderId: id, method: CASH, amount: 10000, requestId: rid() }), '现金 100 结清')
  const d = (x, k) => (x[k] || 0) - (before0[k] || 0)
  const m = (x, k) => (x.methods?.[k] || 0) - (before0.methods?.[k] || 0)
  let ps = await pulse()
  assert.deepEqual([m(ps, WX), m(ps, CASH), m(ps, MEMBER)], [8000, 10000, 12000])
  assert.deepEqual([d(ps, 'memberPrincipalSpend'), d(ps, 'memberGiftSpend'), d(ps, 'cardTopup'), d(ps, 'turnover'), d(ps, 'totalReceived')],
    [10000, 2000, 10000, 30000, 28000], '本金 100、赠送 20；充值净额 100（撤回的扣掉、赠送不算）；营业额 300；收款总额 280')
  const identities = (x) => {
    const w = x.methods || {}
    assert.equal(x.memberPrincipalSpend + x.memberGiftSpend, w[MEMBER] || 0, '本金 + 赠送 = 会员消费')
    assert.equal(x.totalReceived, (w[WX] || 0) + (w[2] || 0) + (w[CASH] || 0) + (w[4] || 0) + x.cardTopup, '收款总额 = 四渠道 + 充值')
    assert.equal(x.totalReceived, x.turnover + x.cardTopup - (x.memberPrincipalSpend + x.memberGiftSpend), '收款总额 = 营业额 + 充值 − 会员消费')
    assert.equal(x.turnover, x.rev + (w[MEMBER] || 0))
  }
  identities(ps)
  // 1.5.0 #4 结清后退回卡里 30：按原笔实扣 100:20 (5:1) 等比退本金 25 + 赠送 5，剩本金 75 + 赠送 15
  ok(await post(bar, '/bar/pay/refund', { paymentId: cardPay, amount: 3000, reason: '退回卡里', prorate: true, requestId: rid() }), '退回卡里 30')
  ps = await pulse()
  assert.deepEqual([d(ps, 'memberPrincipalSpend'), d(ps, 'memberGiftSpend')], [7500, 1500], '按等比退款后净值：本金 75、赠送 15')
  identities(ps)
  // #15 营业时段文案：一天是"MM-DD 06:00–次日06:00"，按营业日；一周是"MM-DD–MM-DD"
  // from、to 回的是日期（可能是 "2026-12-16"、[2026, 12, 16] 或时间戳），统一成 MM-DD
  const md = (v) => {
    if (Array.isArray(v)) return String(v[1]).padStart(2, '0') + '-' + String(v[2]).padStart(2, '0')
    if (typeof v === 'number') { const x = new Date(v); return String(x.getMonth() + 1).padStart(2, '0') + '-' + String(x.getDate()).padStart(2, '0') }
    return String(v).slice(5, 10)
  }
  assert.equal(ps.bizPeriodLabel, `${md(ps.from)} 06:00–次日06:00`)
  const wk = await pulse('week')
  const expWkLabel = md(wk.from) === md(wk.to) ? `${md(wk.from)} 06:00–次日06:00` : `${md(wk.from)}–${md(wk.to)}`
  assert.equal(wk.bizPeriodLabel, expWkLabel)
  identities(wk)
  // #13 订单详情：充值、赠送
  const od = ok(await get(bar, '/bar/order/get', { id }), '订单详情')
  assert.deepEqual(od.topups.map((x) => [x.txnId, x.principal, x.gift, x.payMethod, x.undone, x.cardName]),
    [[topTxn, 10000, 2000, WX, false, '桌上卡'], [undoTxn, 5000, 0, WX, true, '桌上卡']])
  assert.equal(od.topupAmount, 10000)
  assert.deepEqual(od.gifts.map((g) => [g.itemId, g.name, g.quantity, g.amount, g.voided, g.openGift]), [[beer, '精酿', 1, 10000, false, false]])
  assert.equal(od.giftAmount, 10000)
  assert.deepEqual(od.topups.map((x) => x.id), [topTxn, undoTxn], 'id 同 txnId')
  // B 店看不到
  assert.notEqual((await get(B, '/bar/order/get', { id })).code, 0)
})
