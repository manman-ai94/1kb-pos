// 6.2 终极重画（2026-12-09）：预订锁台和定金。
// - 空台可以锁给预订的客人（称呼、几位、几点到、定金）；有人的桌、已经锁了的桌不能再锁；锁着的桌不能直接开台。
// - 收定金时不算实收。到店开台：定金这时才记成这张单的一笔收款（实收算在到店那天），带上预订时定的人数、负责员工、低消，结账时自动抵。
//   定金比消费多：结清时把多的退回去。
// - 退定金释台：不动钱，实收不变，桌子空出来。爽约没收：定金算进今天的实收，今日订单里有一行，桌子空出来，不算任何人的业绩。
// - 处理过的预订不能再处理；换桌也换不到锁着的桌上；锁台和开台同时来只成一个。定金只收微信、支付宝。两家店互相碰不到。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules, rid, sql, bizToday, addDays } from './lib.mjs'

const WX = 1, ALI = 2, CASH = 3
let ctx, A, B, jie, xi
const p = {}
const tables = []
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const table = () => { const t = tables.shift(); assert.ok(t, '桌台不够用了'); return t }
const received = async () => ok(await get(A, '/bar/work/pulse', { range: 'today' }), '看板').rev
const onTable = async (tableId) => ok(await get(jie, '/bar/order/open-list'), '桌台上的单').filter((o) => o.tableId === tableId && o.onTable)
const locked = async () => ok(await get(jie, '/bar/reserve/list'), '锁着的预订')
const info = async (orderId) => ok(await get(jie, '/bar/pay/info', { orderId }), '取账')
const reserve = (t, extra = {}) => post(jie, '/bar/reserve/create', { tableId: t.id, name: '陈小姐', guests: 4, arriveTime: '23:30', deposit: 20000, method: WX, requestId: rid(), ...extra })

before(async () => {
  ctx = await createShops(['A', 'B'], '预订锁台测试')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['perf'])
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'P', start: 1, count: 30, seats: 4 }), '建桌台')
  ids.forEach((id, i) => tables.push({ id, no: 'P' + (i + 1) }))
  const cat = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  p.gt = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建商品')
  jie = await addStaff(A, '阿杰', {})
  xi = await addStaff(A, '林夕', {})
})
after(async () => { await ctx.cleanup() })

test('锁台：收定金不算实收；锁着的桌不能开台、不能再锁；有人的桌不能锁；乱填的不行', async () => {
  const t = table()
  const rev0 = await received()
  const requestId = rid()
  const id = ok(await reserve(t, { requestId }), '锁台')
  assert.equal(ok(await reserve(t, { requestId }), '同一个编号再来'), id, '不锁两次')
  assert.equal(await received(), rev0, '收定金不算实收')
  const r = (await locked()).find((x) => x.id === id)
  assert.deepEqual([r.tableNo, r.name, r.guests, r.arriveTime, r.deposit, r.method], [t.no, '陈小姐', 4, '23:30', 20000, WX])
  assert.equal((await post(jie, '/bar/order/open', { tableId: t.id, guests: 2 })).code, 1100039007, '锁着的桌不能直接开台')
  assert.equal((await reserve(t)).code, 1100039005, '已经锁了不能再锁')
  const other = table()
  const moving = ok(await post(jie, '/bar/order/open', { tableId: other.id, guests: 2 }), '别的桌开台')
  assert.equal((await post(jie, '/bar/order/move', { orderId: moving, tableId: t.id })).code, 1100039007, '也不能换桌换到锁着的桌上')
  const busy = table()
  ok(await post(jie, '/bar/order/open', { tableId: busy.id, guests: 2 }), '开台')
  assert.equal((await reserve(busy)).code, 1100039005, '有人的桌不能锁')
  const free = table()
  // 0.9.5 #5 起称呼可以不填（原来是 1100039001 报错，见 v95-batch1）；手机号乱填照样不行
  assert.equal((await reserve(free, { phone: '123' })).code, 1100039010)
  assert.equal((await reserve(free, { arriveTime: '25:00' })).code, 1100039002)
  assert.equal((await reserve(free, { method: CASH })).code, 1100039004, '定金不收现金')
  assert.equal((await reserve(free, { deposit: -1 })).code, 1100039003)
  ok(await reserve(free, { deposit: 0, method: undefined }), '不收定金也能锁')
})

test('到店开台：定金记成这张单的一笔收款、实收算在这时候，带上人数、负责员工、低消；结账自动抵', async () => {
  const t = table()
  const xiId = ok(await get(jie, '/bar/order/staff-options'), '负责员工').find((o) => o.name === '林夕').id
  const id = ok(await reserve(t, { deposit: 20000, method: ALI, staffId: xiId, minSpend: 30000 }), '锁台')
  const rev0 = await received()
  const orderId = ok(await post(jie, '/bar/reserve/arrive', { id }), '到店开台')
  assert.equal(await received(), rev0 + 20000, '到店这一刻定金算进实收')
  const [row] = await onTable(t.id)
  assert.deepEqual([row.id, row.guests, row.staffName, row.minSpend, row.depositAmount, row.reserveKind, row.paid, row.customerName], [orderId, 4, '林夕', 30000, 20000, 1, 20000, '陈小姐'])
  assert.ok(!(await locked()).some((x) => x.id === id), '不再锁着')
  assert.equal((await post(jie, '/bar/reserve/arrive', { id })).code, 1100039006, '处理过的不能再处理')
  ok(await post(jie, '/bar/order/place', { orderId, items: [{ productId: p.gt, quantity: 5 }], requestId: rid() }), '点 5 杯（340）')
  let i = await info(orderId)
  assert.deepEqual([i.payable, i.paid, i.deposit, i.remaining, i.payments[0].method], [34000, 20000, 20000, 14000, ALI], '应收 340，定金抵 200，还差 140')
  ok(await post(jie, '/bar/pay/pay', { orderId, method: CASH, amount: 14000, requestId: rid() }), '收剩下的')
  assert.equal((await info(orderId)).status, 1)
})

test('定金比消费多：结清时把多的退回去', async () => {
  const t = table()
  const id = ok(await reserve(t, { deposit: 20000 }), '锁台')
  const orderId = ok(await post(jie, '/bar/reserve/arrive', { id }), '到店开台')
  ok(await post(jie, '/bar/order/place', { orderId, items: [{ productId: p.gt, quantity: 1 }], requestId: rid() }), '只点了 1 杯（68）')
  assert.equal((await info(orderId)).remaining, -13200)
  assert.equal((await onTable(t.id))[0].unpaid, -13200, '桌台列表上还差的也是 −132（商家端加回定金，桌上写未结 68）')
  assert.notEqual((await post(jie, '/bar/pay/settle', { orderId })).code, 0, '普通的结清不让（多收着）')
  const rev0 = await received()
  assert.equal(ok(await post(jie, '/bar/pay/settle-deposit', { orderId }), '结清并退余款'), 13200)
  const i = await info(orderId)
  assert.deepEqual([i.status, i.payable, i.paid, i.refunded, i.deposit], [1, 6800, 6800, 13200, 6800], '定金留在这张单里的是抵掉的那 68')
  assert.equal(await received(), rev0 - 13200, '退回去的从实收里减掉')
  const plain = ok(await post(jie, '/bar/order/open', { tableId: table().id, guests: 2 }), '没有定金的单')
  ok(await post(jie, '/bar/order/place', { orderId: plain, items: [{ productId: p.gt, quantity: 1 }], requestId: rid() }), '点单')
  assert.notEqual((await post(jie, '/bar/pay/settle-deposit', { orderId: plain })).code, 0, '没付清的照旧结不了')
})

test('退定金释台不动钱；爽约没收算进今天的实收、今日订单里有一行、不算谁的业绩', async () => {
  const [t1, t2] = [table(), table()]
  const r1 = ok(await reserve(t1), '锁 1')
  const r2 = ok(await reserve(t2, { name: '王先生' }), '锁 2')
  const rev0 = await received()
  const perf0 = ok(await get(A, '/bar/work/boss'), '老板工作台').staff.reduce((s, x) => s + x.amount, 0)
  ok(await post(jie, '/bar/reserve/cancel', { id: r1, forfeit: false }), '退定金释台')
  assert.equal(await received(), rev0, '退定金不动钱')
  assert.deepEqual(await onTable(t1.id), [], '桌子空出来')
  ok(await post(jie, '/bar/order/open', { tableId: t1.id, guests: 2 }), '能开台了')
  ok(await post(jie, '/bar/reserve/cancel', { id: r2, forfeit: true }), '爽约没收')
  assert.equal(await received(), rev0 + 20000, '没收的定金算进今天的实收')
  assert.deepEqual(await onTable(t2.id), [], '桌子空出来')
  const row = ok(await get(A, '/bar/order/closed-list'), '今日订单').find((x) => x.tableNo === t2.no)
  assert.deepEqual([row.payAmount, row.reserveKind, row.lines, row.methods], [20000, 2, [], [WX]])
  assert.equal(ok(await get(A, '/bar/work/boss'), '老板工作台').staff.reduce((s, x) => s + x.amount, 0), perf0, '不算任何人的业绩')
  assert.equal((await post(jie, '/bar/reserve/cancel', { id: r2, forfeit: true })).code, 1100039006)
  const audit = ok(await get(A, '/bar/work/audit'), '风控').filter((a) => a.kind === 'reserve')
  assert.deepEqual(audit.map((a) => [a.tableNo, a.status, a.amount]).sort(), [[t1.no, 2, 20000], [t2.no, 3, 20000]].sort())
})

test('没收以后日子的预订：那张桌今晚正坐着人也能没收，在座的那张单不受影响', async () => {
  const t = table()
  const later = addDays(bizToday(), 2)
  const id = ok(await reserve(t, { reserveDate: later, name: '赵先生' }), '订后天')
  const seated = ok(await post(jie, '/bar/order/open', { tableId: t.id, guests: 2 }), '今晚照常开台')
  ok(await post(jie, '/bar/order/place', { orderId: seated, items: [{ productId: p.gt, quantity: 1 }], requestId: rid() }), '点单')
  const rev0 = await received()
  ok(await post(jie, '/bar/reserve/cancel', { id, forfeit: true }), '桌上坐着人，没收后天那个预订')
  assert.equal(await received(), rev0 + 20000, '定金算进今天的实收')
  assert.deepEqual((await onTable(t.id)).map((o) => o.id), [seated], '桌上还是在座的那一张单')
  assert.equal((await info(seated)).paid, 0, '在座的那张单一分钱没多')
  const row = ok(await get(A, '/bar/order/closed-list'), '今日订单').find((x) => x.tableNo === t.no && x.reserveKind === 2)
  assert.deepEqual([row.payAmount, row.lines], [20000, []])
  assert.equal((await locked()).some((r) => r.id === id), false, '预订处理掉了')
})

test('两家店互相碰不到', async () => {
  const t = table()
  const id = ok(await reserve(t), '锁台')
  assert.notEqual((await post(B, '/bar/reserve/arrive', { id })).code, 0)
  assert.notEqual((await post(B, '/bar/reserve/cancel', { id, forfeit: true })).code, 0)
  assert.notEqual((await post(B, '/bar/reserve/create', { tableId: t.id, name: '外人', guests: 2, arriveTime: '20:00', deposit: 0, requestId: rid() })).code, 0)
  assert.deepEqual(ok(await get(B, '/bar/reserve/list'), 'B 店的预订'), [])
  assert.ok((await locked()).some((x) => x.id === id), 'A 店的还锁着')
})

test('同一张空台，同时来锁台和开台：只成一个', async () => {
  for (let i = 0; i < 4; i++) {
    const t = table()
    const [r, o] = await Promise.all([reserve(t), post(xi, '/bar/order/open', { tableId: t.id, guests: 2 })])
    assert.equal([r, o].filter((x) => x.code === 0).length, 1, `第 ${i + 1} 张桌：锁台 ${r.code}，开台 ${o.code}`)
    const lockedNow = (await locked()).some((x) => x.tableId === t.id)
    const seated = (await onTable(t.id)).length
    assert.equal((lockedNow ? 1 : 0) + seated, 1, '桌上要么锁着、要么有单，不会两样都有')
  }
})

// 2026-12-10 加的（Gemini 验收第 5 项）：以前不记哪一天，给明天的客人锁了、今天这张桌就用不了
test('预订按日期隔离：订了明后天的不锁今晚的桌，到那一天才锁；一张桌同一天只有一个预订，不同的日子各一个', async () => {
  const pad = (n) => String(n).padStart(2, '0')
  const day = (plus) => { const d = new Date(Date.now() - 6 * 3600 * 1000 + plus * 86400000); return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}` }
  const t = table()
  const tomorrow = ok(await reserve(t, { reserveDate: day(1), name: '明天的' }), '订明天')
  let r = (await locked()).find((x) => x.id === tomorrow)
  assert.deepEqual([r.reserveDate, r.today, r.overdue], [day(1), false, false])
  // 今晚这张桌照常开台；有人坐着也能再接后天的预订
  const orderId = ok(await post(jie, '/bar/order/open', { tableId: t.id, guests: 2 }), '订了明天的桌，今晚照常开台')
  assert.equal((await reserve(t, { reserveDate: day(1), name: '撞了' })).code, 1100039009, '同一天不能有两个预订')
  const after = ok(await reserve(t, { reserveDate: day(2), name: '后天的' }), '同一张桌，后天再订一个')
  assert.equal((await reserve(t, { reserveDate: day(0), name: '今晚的' })).code, 1100039005, '今晚的要桌子空着：有人坐着锁不了')
  assert.equal((await reserve(table(), { reserveDate: day(-1) })).code, 1100039008, '不能订过去的日子')
  assert.equal((await reserve(table(), { reserveDate: '明天' })).code, 1100039008, '日期乱填不行')
  assert.ok((await reserve(table(), { reserveDate: day(91) })).code === 1100039008, '最远 90 天')
  // 到了那一天：把"明天的"挪成今晚的（等于日子到了），桌上有人，照样开着；清了台以后这张桌就锁着了
  ok(await post(jie, '/bar/order/cancel', { id: orderId }), '撤台')
  const key = `${t.id}${day(0).replace(/-/g, '')}`
  sql(`update bar_reservation set reserve_date = '${day(0)}', open_key = ${key} where tenant_id = ${Number(A.tenantId)} and id = ${Number(tomorrow)}`)
  r = (await locked()).find((x) => x.id === tomorrow)
  assert.deepEqual([r.today, r.overdue], [true, false], '日子到了：算今晚的')
  assert.equal((await post(jie, '/bar/order/open', { tableId: t.id, guests: 2 })).code, 1100039007, '日子到了，这张桌锁上了')
  // 过了期没处理的：不再锁桌，标成过期，还能点退定金
  const old = `${t.id}${day(-1).replace(/-/g, '')}`
  sql(`update bar_reservation set reserve_date = '${day(-1)}', open_key = ${old} where tenant_id = ${Number(A.tenantId)} and id = ${Number(tomorrow)}`)
  r = (await locked()).find((x) => x.id === tomorrow)
  assert.deepEqual([r.today, r.overdue], [false, true])
  ok(await post(jie, '/bar/order/cancel', { id: ok(await post(jie, '/bar/order/open', { tableId: t.id, guests: 2 }), '过了期的不锁桌') }), '撤台')
  ok(await post(jie, '/bar/reserve/cancel', { id: tomorrow, forfeit: false }), '过了期的退定金')
  // 后天的那个：客人提前今晚就来了，桌子空着，照样能到店开台
  const early = ok(await post(jie, '/bar/reserve/arrive', { id: after }), '后天的预订提前到店')
  assert.equal((await onTable(t.id))[0].id, early)
})

