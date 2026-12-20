// 6.2 终极重画（2026-12-09）：客人端（不登录，只认桌码）和店员的顶部实时任务。
// - 桌码对：拿得到这家店的店名、桌号、酒单（下架的不在、沽清的标出来、酒感甜度清爽）、刚才喝过哪一款、这桌的负责员工。
//   桌码不对、乱写的：一律"桌码不对"。拿 A 店的桌码看不到 B 店的任何东西。
// - 本桌已点：每一样付没付、送没送，还差多少。
// - 呼叫服务：店员的顶部任务里多一条；同一张桌同时最多挂 5 条；店员认领以后就没了，两个人同时认领只有一个成。
// - 存酒：开台时填了熟客尾号、尾号对得上的存酒才给看；申请取酒在顶部任务里加一条，同一瓶不重复加；别的桌的酒申请不了。
// - 客人自己点单（本机开着模拟到账才能点）：空台上点的，系统替他开台、标待认领、酒不记在任何人名下、当场标已付、不自动结清，
//   店员顶部任务多一条；店员认领以后这张桌和这些酒的业绩归他。有负责员工的桌上点的直接归负责员工。团购套餐、乱填的不让点。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules, rid, sql } from './lib.mjs'

let ctx, A, B, jie, xi
const p = {}
const T = {}
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
// 客人：不带登录凭证、不带店铺编号
const guestGet = (path, query) => call('GET', path, { query })
const guestPost = (path, body) => call('POST', path, { body })
const live = async (who) => ok(await get(who, '/bar/live/list'), '顶部任务')

before(async () => {
  ctx = await createShops(['A', 'B'], '客人端测试')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['wine', 'perf'])
  for (const S of [A, B]) {
    const areaId = ok(await post(S, '/bar/area/create', { name: '大厅' }), '建区域')
    ok(await post(S, '/bar/table/batch-create', { areaId, prefix: 'P', start: 1, count: 6, seats: 4 }), '建桌台')
    const list = ok(await get(S, '/bar/table/list'), '桌台')
    T[S === A ? 'a' : 'b'] = list
  }
  const cat = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  p.gt = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', enName: 'G&T', price: 6800, strength: 2, sweetness: 2, freshness: 5 }), '建商品')
  p.old = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '古典', price: 7800 }), '建商品')
  p.off = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '下架的酒', price: 100 }), '建商品')
  ok(await call('PUT', '/bar/product/update-status', { ...A, body: { id: p.off, status: 2 } }), '下架')
  ok(await post(A, '/bar/product/sold-out', { id: p.old, soldOut: true }), '古典沽清')
  jie = await addStaff(A, '阿杰', {})
  xi = await addStaff(A, '林夕', {})
})
after(async () => { await ctx.cleanup() })

test('桌码对拿得到酒单；桌码不对一律"桌码不对"；看不到别家店', async () => {
  const t1 = T.a[0]
  assert.match(t1.qrToken, /^[0-9a-f]{32}$/)
  const m = ok(await guestGet('/bar/guest/menu', { t: t1.qrToken }), '客人看酒单')
  assert.equal(m.tableNo, 'P1')
  assert.ok(m.shopName.startsWith('客人端测试'), m.shopName)
  assert.deepEqual(m.products.map((x) => [x.name, x.soldOut]), [['金汤力', false], ['古典', true]], '下架的不在，沽清的标出来')
  assert.deepEqual([m.products[0].enName, m.products[0].price, m.products[0].strength, m.products[0].sweetness, m.products[0].freshness], ['G&T', 6800, 2, 2, 5])
  assert.equal(m.canOrder, true, '本机开着模拟到账，客人可以自己点')
  for (const bad of ['', 'abc', '0'.repeat(32), "' OR 1=1 --", t1.qrToken + 'x']) {
    assert.equal((await guestGet('/bar/guest/menu', { t: bad })).code, 1100038001, '桌码 ' + bad)
  }
  const mb = ok(await guestGet('/bar/guest/menu', { t: T.b[0].qrToken }), 'B 店的桌码')
  assert.deepEqual(mb.products, [], 'B 店没有酒，看不到 A 店的')
})

test('本桌已点、刚才喝过、负责员工', async () => {
  const t = T.a[0]
  const xiId = ok(await get(jie, '/bar/order/staff-options'), '负责员工').find((o) => o.name === '林夕').id
  const id = ok(await post(jie, '/bar/order/open', { tableId: t.id, guests: 2, staffId: xiId }), '开台')
  ok(await post(jie, '/bar/order/place', { orderId: id, items: [{ productId: p.gt, quantity: 2 }], requestId: rid() }), '点单')
  const b = ok(await guestGet('/bar/guest/bill', { t: t.qrToken }), '本桌已点')
  assert.deepEqual([b.tableNo, b.unpaid, b.lines.map((l) => [l.name, l.quantity, l.amount, l.paid, l.gift])], ['P1', 13600, [['金汤力', 2, 13600, false, false]]])
  const m = ok(await guestGet('/bar/guest/menu', { t: t.qrToken }), '酒单')
  assert.deepEqual([m.lastProductId, m.staffName], [p.gt, '林夕'])
  assert.deepEqual(ok(await guestGet('/bar/guest/bill', { t: T.a[1].qrToken }), '隔壁空桌').lines, [], '隔壁桌看不到这桌的单')
})

test('呼叫服务：进店员的顶部任务；最多挂 5 条；认领只能一个人成', async () => {
  const t = T.a[0]
  assert.equal((await guestPost('/bar/guest/call', { t: t.qrToken, text: '  ' })).code, 1100038003)
  ok(await guestPost('/bar/guest/call', { t: t.qrToken, text: '加冰' }), '呼叫')
  let list = await live(jie)
  const ev = list.find((e) => e.kind === 'call' && e.tableNo === 'P1')
  assert.equal(ev.title, 'P1 呼叫服务 · 加冰')
  assert.deepEqual(await live(B), [], 'B 店看不到')
  const [r1, r2] = await Promise.all([post(jie, '/bar/live/handle', { id: ev.id }), post(xi, '/bar/live/handle', { id: ev.id })])
  assert.deepEqual([r1.data, r2.data].sort(), [false, true], '两个人同时认领只有一个成')
  assert.ok(!(await live(jie)).some((e) => e.id === ev.id), '认领了就不在列表里了')
  assert.equal(ok(await post(B, '/bar/live/handle', { id: ev.id }), 'B 店认领 A 店的'), false)
  for (let i = 0; i < 5; i++) ok(await guestPost('/bar/guest/call', { t: t.qrToken, text: '纸巾' + i }), '呼叫')
  assert.equal((await guestPost('/bar/guest/call', { t: t.qrToken, text: '再来' })).code, 1100038002, '挂满 5 条')
})

test('存酒：尾号对得上才给看；申请取酒不重复；别的桌申请不了', async () => {
  const [w1] = ok(await post(A, '/bar/wine/store', { productName: '麦卡伦 12 年', customerName: '林先生', customerPhone: '13800138842', remain: 60, count: 1, locker: 'A01', requestId: rid() }), '存酒')
  ok(await post(A, '/bar/wine/store', { productName: '响', customerName: '周女士', customerPhone: '13911225910', remain: 100, count: 1, requestId: rid() }), '别人的酒')
  const t2 = T.a[1], t3 = T.a[2]
  ok(await post(jie, '/bar/order/open', { tableId: t2.id, guests: 2, customerTail: '8842', customerName: '林先生' }), '开台填了尾号')
  ok(await post(jie, '/bar/order/open', { tableId: t3.id, guests: 2 }), '没填尾号的桌')
  const mine = ok(await guestGet('/bar/guest/wines', { t: t2.qrToken }), '我的存酒')
  assert.deepEqual(mine.map((w) => [w.id, w.productName, w.remain, w.locker, w.requested]), [[w1, '麦卡伦 12 年', 60, 'A01', false]])
  assert.deepEqual(ok(await guestGet('/bar/guest/wines', { t: t3.qrToken }), '没填尾号'), [])
  assert.equal((await guestPost('/bar/guest/wine-pickup', { t: t3.qrToken, wineId: w1 })).code, 1100038004, '别的桌申请不了')
  ok(await guestPost('/bar/guest/wine-pickup', { t: t2.qrToken, wineId: w1 }), '申请取酒')
  ok(await guestPost('/bar/guest/wine-pickup', { t: t2.qrToken, wineId: w1 }), '再点一次')
  const evs = (await live(jie)).filter((e) => e.kind === 'wine')
  assert.deepEqual(evs.map((e) => [e.tableNo, e.refId, e.title, e.sub]), [['P2', w1, 'P2 申请取存酒 · A01 麦卡伦 12 年', '林先生（尾号 8842 · 余 6 成）']], '只挂一条')
  assert.equal(ok(await guestGet('/bar/guest/wines', { t: t2.qrToken }), '再看')[0].requested, true)
})

test('客人自己点单：空台扫码开的桌待认领、当场标已付、不自动结清；认领以后业绩归认领的人', async () => {
  const t = T.a[3]
  const requestId = rid()
  const r = ok(await guestPost('/bar/guest/order', { t: t.qrToken, items: [{ productId: p.gt, quantity: 2 }], requestId }), '客人点 2 杯金汤力')
  assert.deepEqual([r.tableNo, r.amount, r.names], ['P4', 13600, ['金汤力×2']])
  ok(await guestPost('/bar/guest/order', { t: t.qrToken, items: [{ productId: p.gt, quantity: 2 }], requestId }), '同一个编号再来')
  const row = ok(await get(jie, '/bar/order/open-list'), '桌台上的单').find((o) => o.tableId === t.id)
  assert.deepEqual([row.selfOpened, row.staffId ?? null, row.status, row.amount, row.unpaid, row.paid], [true, null, 0, 13600, 0, 13600], '待认领：钱付了，单子还开着，只点了一次')
  const items = ok(await get(jie, '/bar/order/get', { id: row.id }), '取单').batches.flatMap((b) => b.items)
  assert.deepEqual(items.map((i) => [i.productName, i.quantity, i.paidMark]), [['金汤力', 2, true]])
  const ev = (await live(jie)).find((e) => e.kind === 'qr_empty' && e.tableNo === 'P4')
  assert.equal(ev.title, 'P4 空台扫码新单 ¥136')
  const before = (ok(await get(A, '/bar/work/boss'), '老板工作台').staff.find((s) => s.name === '阿杰') || { amount: 0 }).amount
  ok(await post(jie, '/bar/order/claim', { id: row.id }), '阿杰认领')
  ok(await post(jie, '/bar/pay/settle', { orderId: row.id }), '已付清 · 结束')
  const after = (ok(await get(A, '/bar/work/boss'), '老板工作台').staff.find((s) => s.name === '阿杰') || { amount: 0 }).amount
  assert.equal(after - before, 13600, '认领以后这桌的业绩归阿杰')
  assert.equal(ok(await guestGet('/bar/guest/bill', { t: t.qrToken }), '本桌已点').lines[0].paid, true)
})

test('客人自己点单：有负责员工的桌直接归他；团购套餐、沽清的、乱填的不让点', async () => {
  const t = T.a[0] // 这张桌的负责员工是林夕
  const before = ok(await get(jie, '/bar/order/open-list'), '桌台上的单').find((o) => o.tableId === t.id)
  ok(await guestPost('/bar/guest/order', { t: t.qrToken, items: [{ productId: p.gt, quantity: 1 }], requestId: rid() }), '客人加一杯')
  const row = ok(await get(jie, '/bar/order/open-list'), '桌台上的单').find((o) => o.tableId === t.id)
  assert.deepEqual([row.id, row.amount - before.amount, row.paid - before.paid, row.selfOpened ?? false], [before.id, 6800, 6800, false], '加在原来那张单上，这一杯当场付了')
  assert.ok((await live(jie)).some((e) => e.kind === 'qr_known' && e.tableNo === 'P1' && e.sub.endsWith('归 林夕')))
  assert.notEqual((await guestPost('/bar/guest/order', { t: t.qrToken, items: [{ productId: p.old, quantity: 1 }], requestId: rid() })).code, 0, '沽清的点不了')
  assert.notEqual((await guestPost('/bar/guest/order', { t: t.qrToken, items: [{ grouponId: 1, quantity: 1 }], requestId: rid() })).code, 0, '团购套餐不让点')
  assert.notEqual((await guestPost('/bar/guest/order', { t: t.qrToken, items: [], requestId: rid() })).code, 0)
  assert.equal((await guestPost('/bar/guest/order', { t: 'x'.repeat(32), items: [{ productId: p.gt, quantity: 1 }], requestId: rid() })).code, 1100038001)
  const again = ok(await get(jie, '/bar/order/open-list'), '桌台上的单').find((o) => o.tableId === t.id)
  assert.equal(again.amount, row.amount, '不让点的都没点上')
})

test('请邻桌喝一杯：酒和钱都记在受赠那一桌、那一桌不用出钱；店员来送；邻桌婉拒原路退', async () => {
  const from = T.a[4], to = T.a[0]                       // P5 送给 P1
  const ns = ok(await guestGet('/bar/guest/neighbors', { t: from.qrToken }), '能送的邻桌')
  assert.ok(ns.some((n) => n.tableNo === 'P1') && !ns.some((n) => n.tableNo === 'P5'), JSON.stringify(ns))
  assert.deepEqual(Object.keys(ns[0]).sort(), ['guests', 'tableNo'], '只给桌号和人数')
  const before = ok(await get(jie, '/bar/order/open-list'), '桌台上的单').find((o) => o.tableId === to.id)
  const requestId = rid()
  const r = ok(await guestPost('/bar/guest/gift', { t: from.qrToken, toTableNo: 'P1', productId: p.gt, anonymous: false, message: '今晚开心', requestId }), '送一杯')
  assert.deepEqual([r.targetNo, r.drinkName, r.price, r.fromLabel, r.message], ['P1', '金汤力', 6800, 'P5 桌', '今晚开心'])
  ok(await guestPost('/bar/guest/gift', { t: from.qrToken, toTableNo: 'P1', productId: p.gt, anonymous: false, message: '今晚开心', requestId }), '同一个编号再来')
  let row = ok(await get(jie, '/bar/order/open-list'), '桌台上的单').find((o) => o.tableId === to.id)
  assert.deepEqual([row.amount - before.amount, row.paid - before.paid, row.unpaid - before.unpaid], [6800, 6800, 0], '受赠桌多了一杯、钱是送的人付的、自己还差的没变；只送了一次')
  const item = ok(await get(jie, '/bar/order/get', { id: row.id }), '取单').batches.flatMap((b) => b.items).find((i) => i.crossFrom)
  assert.deepEqual([item.productName, item.crossFrom, item.crossNote, item.paidMark], ['金汤力', 'P5 桌', '今晚开心', true])
  // 受赠那一桌的客人看"本桌已点"：这杯是 ¥0、写着谁送的（2026-12-10 Gemini 验收第 8 项：以前按原价列，客人会以为被多收钱）
  const bill = ok(await guestGet('/bar/guest/bill', { t: to.qrToken }), '受赠桌看本桌已点')
  const got = bill.lines.find((l) => l.crossFrom)
  assert.deepEqual([got.name, got.amount, got.gift, got.crossFrom], ['金汤力', 0, true, 'P5 桌'])
  assert.equal(bill.lines.filter((l) => !l.crossFrom).every((l) => !l.crossFrom && l.amount >= 0), true)
  const ev = (await live(jie)).find((e) => e.kind === 'gift')
  assert.deepEqual([ev.tableNo, ev.refId, ev.title], ['P1', item.id, '跨桌赠酒 · P5 桌 → P1'])
  assert.deepEqual(sql(`SELECT ordered_by IS NULL FROM bar_order_item WHERE tenant_id = ${A.tenantId} AND id = ${item.id}`), ['1'], '送酒那一桌没有负责员工，先不记在谁名下')
  ok(await post(jie, '/bar/live/handle', { id: ev.id }), '阿杰：我来送')
  assert.deepEqual(sql(`SELECT ordered_by IS NULL FROM bar_order_item WHERE tenant_id = ${A.tenantId} AND id = ${item.id}`), ['0'], '归送的人')
  // 1.0.8 必改 12：已送达的跨桌赠酒婉拒退真钱需退款+退单双权限（无权限员工林夕被拦截，店主可婉拒原路退）
  assert.notEqual((await post(B, '/bar/live/gift-decline', { id: item.id })).code, 0, 'B 店碰不到')
  assert.notEqual((await post(xi, '/bar/live/gift-decline', { id: item.id })).code, 0, '已送达后无退款/退单权限不可直接退真钱')
  assert.equal(ok(await post(A, '/bar/live/gift-decline', { id: item.id }), '店主婉拒已送达赠酒'), 6800)
  row = ok(await get(jie, '/bar/order/open-list'), '桌台上的单').find((o) => o.tableId === to.id)
  assert.deepEqual([row.amount - before.amount, row.paid - before.paid, row.unpaid - before.unpaid], [0, 0, 0], '回到送之前的样子')
  assert.equal((await post(xi, '/bar/live/gift-decline', { id: item.id })).code, 1100038007, '处理过的不能再点')
  const normal = ok(await get(jie, '/bar/order/get', { id: row.id }), '取单').batches.flatMap((b) => b.items).find((i) => !i.crossFrom)
  assert.equal((await post(xi, '/bar/live/gift-decline', { id: normal.id })).code, 1100038007, '不是赠酒的那一行不能这么退')
  assert.equal((await guestPost('/bar/guest/gift', { t: from.qrToken, toTableNo: 'P5', productId: p.gt, requestId: rid() })).code, 1100038006, '不能送给自己')
  assert.equal((await guestPost('/bar/guest/gift', { t: from.qrToken, toTableNo: 'P6', productId: p.gt, requestId: rid() })).code, 1100038006, '不在座的桌送不了')
})

test('邻桌送的酒不算受赠桌的低消', async () => {
  const to = T.a[5]                                      // P6：低消 100，自己点了 68
  const id = ok(await post(jie, '/bar/order/open', { tableId: to.id, guests: 2, minSpend: 10000 }), '开台带低消')
  ok(await post(jie, '/bar/order/place', { orderId: id, items: [{ productId: p.gt, quantity: 1 }], requestId: rid() }), '点 1 杯')
  const info = async () => ok(await get(jie, '/bar/pay/info', { orderId: id }), '取账')
  assert.equal((await info()).minDiff, 3200)
  ok(await guestPost('/bar/guest/gift', { t: T.a[4].qrToken, toTableNo: 'P6', productId: p.gt, requestId: rid() }), 'P5 送 P6 一杯')
  let i = await info()
  assert.deepEqual([i.total, i.minDiff, i.remaining], [13600, 3200, 10000], '合计多了送的那杯，低消补差不变，自己还是差 68 加补差 32')
  const item = ok(await get(jie, '/bar/order/get', { id }), '取单').batches.flatMap((b) => b.items).find((x) => x.crossFrom)
  ok(await post(xi, '/bar/live/gift-decline', { id: item.id }), '婉拒')
  i = await info()
  assert.deepEqual([i.total, i.minDiff, i.remaining], [6800, 3200, 10000])
})
