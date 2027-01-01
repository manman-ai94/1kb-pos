// 收尾（总核对查出来的）：每日小结里三处说错的话。
// ① 按预设优惠送的酒送在前一天、退在这一天：这一天的"优惠"是负的，原来一律写成"反结账冲回优惠 68 元"（这张单从来没反结账），
//    同一天另有打折满减时还会正负相抵、把真让出去的一笔吞掉。现在"优惠"拆成结清记录里的打折满减（反结账记负）和按优惠送的酒：
//    送的酒是负的跟手动赠送一样不写（那杯已经算在退单里）；打折满减是负的才写"反结账冲回优惠"。offAmount 照旧等于交班单四格之和。
// ② 实收是负数（这一天退前些天的钱比收的还多）：第一句不写"平均一单"、不跟上周比；负号写"−"，不是短横。
// ③ "还有几桌没结"改成"还有几单没结"（这一句在 bar-digest、fix-e-digest 里测）。
// 以前的日子不能真等：用 sql() 改测试自己建的店的班次、收款、结清记录的营业日。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, setModules, sql, rid, setShiftBizDate, bizToday, addDays } from './lib.mjs'

let ctx, G, N, K
const CASH = 3
const GIFT_PROMO = 3, RATE_PROMO = 1
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const digest = async (who, date) => ok(await get(who, '/bar/digest/get', date ? { date } : {}), '取小结')
const report = async (who) => ok(await get(who, '/bar/shift/current'), '取进行中的班').report
const cells = (r) => r.rateAmount + r.reduceAmount + r.wipeAmount + r.promoAmount
const rows = async (who, orderId) => ok(await get(who, '/bar/order/get', { id: orderId }), '取订单').batches.flatMap((b) => b.items)
const pay = (who, orderId, amount) => post(who, '/bar/pay/pay', { orderId, method: CASH, amount, requestId: rid() })
const T = bizToday()
const Y = addDays(T, -1)
const pad = (n) => String(n).padStart(2, '0')
const HOUR = 3600 * 1000, DAY = 24 * HOUR
const stamp = (ms) => { const d = new Date(ms); return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}` }

// 建好区域、桌、几款酒，回 { tables, p }
async function setup(shop) {
  const areaId = ok(await post(shop, '/bar/area/create', { name: '大厅' }), '建区域')
  const tables = ok(await post(shop, '/bar/table/batch-create', { areaId, prefix: 'A', start: 1, count: 8, seats: 4 }), '建桌台')
  const cat = ok(await post(shop, '/bar/category/create', { name: '酒水' }), '建分类')
  const mk = async (name, price) => ok(await post(shop, '/bar/product/create', { categoryId: cat, name, price }), '建商品')
  return { tables, p: { gt: await mk('金汤力', 6800), big: await mk('整瓶', 150000), ten: await mk('十元小食', 1000) } }
}
async function order(who, st, lines) {
  const id = ok(await post(who, '/bar/order/open', { tableId: st.tables.shift(), guests: 2 }), '开台')
  ok(await post(who, '/bar/order/place', { orderId: id, items: lines.map(([productId, quantity]) => ({ productId, quantity })) }), '点单')
  return id
}
// 把一张单的收款、结清记录挪到别的营业日（照 fix-e-digest 的写法，只改测试自己建的店，先确认真有这几行）
function moveSale(shop, orderId, paymentId, bizDate, paidAt) {
  const tenant = Number(shop.tenantId)
  const [payments, settles] = sql(`select count(*) from bar_payment where id = ${Number(paymentId)} and order_id = ${Number(orderId)} and tenant_id = ${tenant};
    select count(*) from bar_order_settle where order_id = ${Number(orderId)} and tenant_id = ${tenant};`)
  assert.deepEqual([payments, settles], ['1', '1'], `这家店里没有这张单的收款或结清记录：${orderId}`)
  sql(`update bar_payment set biz_date = '${bizDate}', paid_at = '${paidAt}' where id = ${Number(paymentId)} and tenant_id = ${tenant};
    update bar_order_settle set biz_date = '${bizDate}' where order_id = ${Number(orderId)} and tenant_id = ${tenant};`)
}

const st = {}
before(async () => {
  ctx = await createShops(['G', 'N', 'K'], '小结说法测试')
  ;({ G, N, K } = ctx.shops)
  st.G = await setup(G)
  st.N = await setup(N)
  st.K = await setup(K)
})
after(async () => { await ctx.cleanup() })

test('① 按优惠送的酒昨天送、今天退：今天不说成"反结账冲回"；同一天别的单让的照写，不被相抵', async () => {
  await setModules(ctx.root, G, ['digest', 'promo'])
  const birthday = ok(await post(G, '/bar/promo/create', { name: '生日赠饮', type: GIFT_PROMO, giftProductId: st.G.p.gt }), '建送酒的优惠')
  const nine = ok(await post(G, '/bar/promo/create', { name: '招牌 9 折', type: RATE_PROMO, rate: 90 }), '建 9 折')
  // 昨晚的班：一桌点 2 杯金汤力，用生日赠饮送 1 杯，没结就交了班
  const s1 = ok(await post(G, '/bar/shift/open', {}), '开班')
  setShiftBizDate(G, s1, Y)
  const o = await order(G, st.G, [[st.G.p.gt, 2]])
  ok(await post(G, '/bar/promo/apply', { orderId: o, promoId: birthday }), '生日赠饮送一杯')
  ok(await post(G, '/bar/shift/close', { shiftId: s1, cashCounted: 0 }), '交班（那桌还挂着）')
  let d = await digest(G, Y)
  assert.ok(d.lines.includes('优惠 68 元。'), d.lines.join(' / '))
  // 今天：退掉送的那杯（没有反结账），收 68 结清
  const gt = (await rows(G, o)).find((x) => x.productId === st.G.p.gt)
  ok(await post(G, '/bar/order/void-item', { itemId: gt.id, quantity: 1, reason: '客人不要了', part: 'gift', requestId: rid() }), '退掉送的那杯')
  ok(await pay(G, o, 6800), '收 68 结清')
  d = await digest(G, T)
  let r = await report(G)
  assert.equal(r.reopenCount || 0, 0, '今天没有反结账')
  assert.deepEqual([d.offAmount, cells(r)], [-6800, -6800], 'offAmount 照旧等于交班单四格之和')
  assert.ok(!d.lines.some((l) => l.includes('反结账冲回')), `没有反结账就不写冲回：${d.lines.join(' / ')}`)
  assert.ok(d.lines.includes('退单 68 元。'), d.lines.join(' / '))
  // 同一天另一桌用招牌 9 折让了 13.60：照写"优惠 13.60 元"，不被昨天那杯的负数吞掉
  const o2 = await order(G, st.G, [[st.G.p.gt, 2]])
  ok(await post(G, '/bar/promo/apply', { orderId: o2, promoId: nine }), '用招牌 9 折')
  ok(await pay(G, o2, 12240), '收齐')
  d = await digest(G, T)
  r = await report(G)
  assert.deepEqual([d.offAmount, cells(r)], [1360 - 6800, 1360 - 6800])
  assert.ok(d.lines.includes('优惠 13.60 元，退单 68 元。'), d.lines.join(' / '))
})

test('① 真的反结账冲回昨天的预设优惠：历史存量反结账照旧写"反结账冲回优惠"（且 v1.6.0 #17 在线拦截新发起历史反结）', async () => {
  await setModules(ctx.root, K, ['digest', 'promo'])
  const nine = ok(await post(K, '/bar/promo/create', { name: '招牌 9 折', type: RATE_PROMO, rate: 90 }), '建 9 折')
  const s1 = ok(await post(K, '/bar/shift/open', {}), '开班')
  const o = await order(K, st.K, [[st.K.p.gt, 2]])
  ok(await post(K, '/bar/promo/apply', { orderId: o, promoId: nine }), '用招牌 9 折')
  ok(await pay(K, o, 12240), '收齐')
  ok(await post(K, '/bar/shift/close', { shiftId: s1, cashCounted: 12240 }), '交班')
  // 先完成反结账、取消 9 折、补收 13.60，再将原班次与首结行移至昨日（模拟升级前存量跨日反结账数据校验简报渲染）
  ok(await post(K, '/bar/order/reopen', { orderId: o }), '反结账')
  ok(await post(K, '/bar/promo/remove', { orderId: o }), '取消 9 折')
  ok(await pay(K, o, 1360), '补收')
  setShiftBizDate(K, s1, Y)
  sql(`update bar_order_settle set biz_date = '${Y}' where tenant_id = ${K.tenantId} and order_id = ${o} and shift_id = ${s1}`)
  const d = await digest(K, T)
  const r = await report(K)
  assert.deepEqual([d.offAmount, cells(r)], [-1360, -1360])
  assert.ok(d.lines.includes('反结账冲回优惠 13.60 元。'), d.lines.join(' / '))
})

test('② 实收是负数：不写平均一单、不跟上周比，负号是"−"', async () => {
  await setModules(ctx.root, N, ['digest'])
  // 上周同一天收过 10 元；今日先完成 1,500 退款后再将原收款与首结挪到昨日（模拟历史跨日退款存量数据校验负实收简报渲染）
  const big = await order(N, st.N, [[st.N.p.big, 1]])
  const bigPay = ok(await pay(N, big, 150000), '收 1,500')
  const lw = await order(N, st.N, [[st.N.p.ten, 1]])
  moveSale(N, lw, ok(await pay(N, lw, 1000), '收 10'), addDays(T, -7), stamp(Date.now() - 7 * DAY - 2 * HOUR))
  const small = await order(N, st.N, [[st.N.p.ten, 1]])
  ok(await pay(N, small, 1000), '今天收 10')
  ok(await post(N, '/bar/pay/refund', { paymentId: bigPay, amount: 150000, reason: '客人不满意', prorate: true, requestId: rid() }), '整瓶退款')
  moveSale(N, big, bigPay, Y, stamp(Date.now() - DAY))
  const d = await digest(N, T)
  assert.deepEqual([d.income, d.orderCount], [-149000, 1])
  assert.equal(d.lines[0], '收了 −1,490 元，结了 1 单。')
  assert.ok(d.lines.includes('退款 1,500 元。'), d.lines.join(' / '))
  assert.ok(!d.lines.join('').includes('-'), `没有短横的负号：${d.lines.join(' / ')}`)
})
