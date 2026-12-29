// 清台的测试：收齐结清了不等于桌子空了，要点"清台"才空；没清台时再点接一张新单；结清并清台一步到位。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules, rid, setBatchUnmade } from './lib.mjs'

let ctx, A, C, jie, zhou, cj
const t = {}
const p = {}
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const failWith = (r, code, what) => assert.equal(r.code, code, `${what}：应该报 ${code}，实际是 ${r.code} ${r.msg}`)
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const CASH = 3, WECHAT = 1, ALIPAY = 2
const TABLE_ALREADY_OPEN = 1100004001
const ORDER_NOT_OPEN = 1100004002
const ORDER_TABLE_SETTLED = 1100004010
const ORDER_NOT_SETTLED = 1100004011
const ORDER_TABLE_CHANGED = 1100004013

const open = async (who, tableId, guests = 2) => ok(await post(who, '/bar/order/open', { tableId, guests, staffId: who.userId }), '开台')
const place = (who, orderId, items, extra = {}) => post(who, '/bar/order/place', { orderId, items, ...extra })
const pay = (who, orderId, method, amount, extra = {}) => post(who, '/bar/pay/pay', { orderId, method, amount, ...extra })
const clear = (who, orderId) => post(who, '/bar/order/clear', { orderId })
const detail = async (who, id) => ok(await get(who, '/bar/order/get', { id }), '取订单')
const info = async (who, orderId) => ok(await get(who, '/bar/pay/info', { orderId }), '取账')
const tableOrders = async (who) => ok(await get(who, '/bar/order/open-list'), '取桌台上的单')
const onTable = async (who, tableId) => (await tableOrders(who)).filter((o) => o.tableId === tableId && o.onTable)
// 开一张桌并点好酒，返回 [订单编号, 这一轮的编号]
const orderWith = async (who, tableId, items) => {
  const id = await open(who, tableId)
  const batchId = ok(await place(who, id, items), '点单')
  return [id, batchId]
}

before(async () => {
  ctx = await createShops(['A', 'C'], '清台测试')
  ;({ A, C } = ctx.shops)
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'A', start: 1, count: 16, seats: 4 }), '建桌台')
  ids.forEach((id, i) => (t['a' + (i + 1)] = id))
  const cat = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  p.gt = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建商品')
  p.old = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '古典', price: 7800 }), '建商品')
  // 阿杰是服务员，什么权限都没开（开台、点单、收款、清台是每天的活，人人能做）；小周能打折
  jie = await addStaff(A, '阿杰', {})
  zhou = await addStaff(A, '小周', { discountFloor: 10 })
  // C 店只用来对工作台和交班单上的数
  const areaC = ok(await post(C, '/bar/area/create', { name: '大厅' }), 'C 店建区域')
  t.c1 = ok(await post(C, '/bar/table/create', { areaId: areaC, no: 'A1', seats: 4 }), 'C 店建桌台')
  const catC = ok(await post(C, '/bar/category/create', { name: '招牌' }), 'C 店建分类')
  p.cgt = ok(await post(C, '/bar/product/create', { categoryId: catC, name: '金汤力', price: 6800 }), 'C 店建商品')
  cj = await addStaff(C, '阿杰', {})
  // 店员工作台上的"本班业绩"（/bar/work/mine）要开通业绩和提成才有（整改 B），C 店开通上，数不变
  await setModules(ctx.root, C, ['perf'])
})
after(async () => { await ctx.cleanup() })

test('收齐之后单子结清了，桌子还占着；点清台才空出来；清两次、两台手机同时清都不报错；没结清的清不了', async () => {
  const [id] = await orderWith(jie, t.a1, [{ productId: p.gt, quantity: 1 }])
  failWith(await clear(jie, id), ORDER_NOT_SETTLED, '没结清的单清不了台')
  ok(await pay(jie, id, CASH, 6800), '收齐')
  const row = (await tableOrders(jie)).find((o) => o.id === id)
  assert.ok(row, '结清了还在桌台上')
  assert.deepEqual([row.status, row.onTable, row.settled, row.reopened, row.unpaid, row.payAmount, row.paid], [1, true, true, false, 0, 6800, 6800])
  assert.ok(row.closedAt > 0, '要有结清的时间')
  assert.equal((await info(jie, id)).onTable, true)
  ok(await clear(jie, id), '服务员清台')
  assert.ok(!(await tableOrders(jie)).some((o) => o.id === id), '清了台就不在桌台上了')
  ok(await clear(A, id), '清过的再清一次也不报错')
  const d = await detail(jie, id)
  assert.deepEqual([d.status, d.onTable, d.settled, d.amount], [1, false, false, 6800], '单子本身不动')
  // 桌子空出来了，能开新台
  ok(await post(jie, '/bar/order/cancel', { id: await open(jie, t.a1) }), '清台后同一张桌能再开台')
  // 两台手机同时点清台
  const [id2] = await orderWith(jie, t.a2, [{ productId: p.gt, quantity: 1 }])
  ok(await pay(jie, id2, CASH, 6800), '收齐')
  const results = await Promise.all(Array.from({ length: 5 }, (_, k) => clear(k % 2 ? jie : A, id2)))
  results.forEach((r) => ok(r, '同时清台'))
  assert.equal((await onTable(jie, t.a2)).length, 0)
})

test('没清台时客人再点：这张桌接一张新单，旧单还是结清的；两个人同时再点只多出一张新单', async () => {
  const [old] = await orderWith(jie, t.a3, [{ productId: p.gt, quantity: 1 }])
  ok(await pay(jie, old, CASH, 6800), '收齐')
  const batchId = ok(await place(zhou, old, [{ productId: p.old, quantity: 2 }]), '在已结清的桌上加单')
  const rows = await onTable(jie, t.a3)
  assert.equal(rows.length, 1, '这张桌只挂一张单')
  const fresh = rows[0]
  assert.notEqual(fresh.id, old, '接了一张新单')
  assert.deepEqual([fresh.status, fresh.settled, fresh.guests, fresh.amount, fresh.unpaid, fresh.openedByName], [0, false, 2, 15600, 15600, '小周'],
    '新单人数照旧单，开台人是下单的人')
  const d = await detail(zhou, fresh.id)
  assert.deepEqual(d.batches.map((b) => [b.id, b.batchNo, b.made]), [[batchId, 1, true]], '这一轮落在新单上（下单就算出品）')
  const o = await detail(jie, old)
  assert.deepEqual([o.status, o.onTable, o.amount, o.batches.length], [1, false, 6800, 1], '旧单还是结清的、已经清了台，钱和酒都没动')
  failWith(await place(jie, old, [{ productId: p.gt, quantity: 1 }]), ORDER_TABLE_CHANGED, '旧单已经不占桌了，再拿它点要刷新')

  // 两个人同时在一张已结清的桌上再点
  const [old2] = await orderWith(jie, t.a4, [{ productId: p.gt, quantity: 1 }])
  ok(await pay(jie, old2, CASH, 6800), '收齐')
  const results = await Promise.all([place(jie, old2, [{ productId: p.gt, quantity: 1 }]), place(zhou, old2, [{ productId: p.gt, quantity: 1 }])])
  assert.equal(results.filter((r) => r.code === 0).length, 1, '只有一个人能接新单')
  failWith(results.find((r) => r.code !== 0), ORDER_TABLE_CHANGED, '另一个人')
  assert.match(results.find((r) => r.code !== 0).msg, /A4 刚有变动/)
  const rows2 = await onTable(jie, t.a4)
  assert.equal(rows2.length, 1)
  assert.equal((await detail(jie, rows2[0].id)).batches.length, 1, '只多出一张新单、一轮')
  assert.equal((await detail(jie, old2)).status, 1)
})

test('已结清没清台的桌直接开台被拦；清台后才能开', async () => {
  const [id] = await orderWith(jie, t.a5, [{ productId: p.gt, quantity: 1 }])
  ok(await pay(jie, id, CASH, 6800), '收齐')
  const r = await post(jie, '/bar/order/open', { tableId: t.a5, guests: 3 })
  failWith(r, ORDER_TABLE_SETTLED, '桌上挂着已结清的单，开台要被拦')
  assert.match(r.msg, /A5 已结清，先清台/)
  const many = await Promise.all(Array.from({ length: 4 }, () => post(A, '/bar/order/open', { tableId: t.a5, guests: 2 })))
  many.forEach((x) => failWith(x, ORDER_TABLE_SETTLED, '同时开台也一样被拦'))
  assert.deepEqual((await onTable(jie, t.a5)).map((o) => o.id), [id], '桌上还是那张已结清的单')
  ok(await clear(jie, id), '清台')
  const again = await open(jie, t.a5, 3)
  failWith(await post(A, '/bar/order/open', { tableId: t.a5, guests: 2 }), TABLE_ALREADY_OPEN, '开了台再开报"已经开台了"')
  ok(await post(jie, '/bar/order/cancel', { id: again }), '撤掉')
})

test('结清并清台：现金一步到位、扫码带开关到账时、0 元单结清，桌子都马上空；没收齐的那一笔不清', async () => {
  // 现金：确认面板里正好收齐时点"结清并清台"
  const [cash] = await orderWith(jie, t.a6, [{ productId: p.gt, quantity: 1 }])
  ok(await pay(jie, cash, CASH, 6800, { clearTable: true }), '现金收齐并清台')
  assert.equal((await onTable(jie, t.a6)).length, 0, '桌子马上空了')
  assert.deepEqual([(await detail(jie, cash)).status, (await info(jie, cash)).paid], [1, 6800])

  // 现金带了开关但没收齐：单子没结，也不清
  const [part] = await orderWith(jie, t.a7, [{ productId: p.gt, quantity: 2 }])
  ok(await pay(jie, part, CASH, 6800, { clearTable: true }), '先收一半')
  assert.deepEqual((await onTable(jie, t.a7)).map((o) => [o.id, o.status]), [[part, 0]], '没收齐，桌上还是这张单')

  // 扫码：开关记在这一笔上，到账、正好收齐时才清
  const [scan] = await orderWith(jie, t.a8, [{ productId: p.gt, quantity: 2 }])
  const half = ok(await pay(jie, scan, WECHAT, 6800, { clearTable: true }), '出码收一半，带开关')
  ok(await post(jie, '/bar/pay/fake-confirm', { id: half, method: WECHAT }), '到账')
  assert.deepEqual((await onTable(jie, t.a8)).map((o) => [o.id, o.status]), [[scan, 0]], '这一笔没收齐，不清')
  const rest = ok(await pay(jie, scan, WECHAT, 6800, { clearTable: true }), '再出码收齐，带开关')
  ok(await post(jie, '/bar/pay/fake-confirm', { id: rest, method: ALIPAY }), '客人用支付宝付了')
  assert.equal((await onTable(jie, t.a8)).length, 0, '到账收齐，桌子空了')
  assert.equal((await detail(jie, scan)).status, 1)

  // 扫码没带开关：到账收齐，桌子还占着
  const [plain] = await orderWith(jie, t.a9, [{ productId: p.gt, quantity: 1 }])
  const pid = ok(await pay(jie, plain, WECHAT, 6800), '出码，不带开关')
  ok(await post(jie, '/bar/pay/fake-confirm', { id: pid, method: WECHAT }), '到账')
  assert.deepEqual((await onTable(jie, t.a9)).map((o) => [o.id, o.settled]), [[plain, true]])

  // 0 元单：点"结清并清台"
  const [free] = await orderWith(jie, t.a10, [{ productId: p.gt, quantity: 1 }])
  ok(await post(zhou, '/bar/pay/discount', { orderId: free, discountRate: 100, reduceAmount: 6800, wipeZero: false }), '全免')
  ok(await post(jie, '/bar/pay/settle', { orderId: free, clearTable: true }), '结清并清台')
  assert.equal((await onTable(jie, t.a10)).length, 0)
  assert.equal((await detail(jie, free)).status, 1)
  // 0 元单只点"结清"：桌子还占着
  const [free2] = await orderWith(jie, t.a11, [{ productId: p.gt, quantity: 1 }])
  ok(await post(zhou, '/bar/pay/discount', { orderId: free2, discountRate: 100, reduceAmount: 6800, wipeZero: false }), '全免')
  ok(await post(jie, '/bar/pay/settle', { orderId: free2 }), '结清')
  assert.deepEqual((await onTable(jie, t.a11)).map((o) => [o.id, o.settled]), [[free2, true]])
})

test('收款码那一屏点开"结清并清台"（出码以后才点）：到账收齐时清台；点开又关掉的不清；到账了就改不了；别家店改不了', async () => {
  const areaId = ok(await post(A, '/bar/area/create', { name: '露台' }), '建区域')
  const [b1, b2] = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'B', start: 1, count: 2, seats: 4 }), '建桌台')
  const [one] = await orderWith(jie, b1, [{ productId: p.gt, quantity: 1 }])
  const pid = ok(await pay(jie, one, WECHAT, 6800), '出码，不带开关')
  ok(await post(jie, '/bar/pay/pending-clear', { id: pid, clearTable: true }), '等客人付的时候点开"结清并清台"')
  assert.equal((await info(jie, one)).payments.find((x) => x.id === pid).clearTable, true, '记在这一笔上')
  assert.notEqual((await post(C, '/bar/pay/pending-clear', { id: pid, clearTable: false })).code, 0, '别家店改不了')
  assert.equal((await info(jie, one)).payments.find((x) => x.id === pid).clearTable, true, '别家店没改动')
  assert.notEqual((await post(jie, '/bar/pay/pending-clear', { id: pid })).code, 0, '要说清点开还是关掉')
  ok(await post(jie, '/bar/pay/fake-confirm', { id: pid, method: WECHAT }), '到账')
  assert.equal((await onTable(jie, b1)).length, 0, '到账收齐，桌子空了')
  assert.equal((await detail(jie, one)).status, 1)
  assert.notEqual((await post(jie, '/bar/pay/pending-clear', { id: pid, clearTable: false })).code, 0, '到账了就改不了')

  const [two] = await orderWith(jie, b2, [{ productId: p.gt, quantity: 1 }])
  const pid2 = ok(await pay(jie, two, WECHAT, 6800, { clearTable: true }), '出码时就带了开关')
  ok(await post(jie, '/bar/pay/pending-clear', { id: pid2, clearTable: false }), '又关掉')
  assert.equal((await info(jie, two)).payments.find((x) => x.id === pid2).clearTable, false)
  ok(await post(jie, '/bar/pay/fake-confirm', { id: pid2, method: WECHAT }), '到账')
  assert.deepEqual((await onTable(jie, b2)).map((o) => [o.id, o.settled]), [[two, true]], '关掉了：结清了，桌子还占着')
})

test('换不到已结清的桌，并不进已结清的单', async () => {
  const [settled] = await orderWith(jie, t.a12, [{ productId: p.gt, quantity: 1 }])
  ok(await pay(jie, settled, CASH, 6800), '收齐')
  const [live] = await orderWith(jie, t.a13, [{ productId: p.gt, quantity: 1 }])
  const r = await post(jie, '/bar/order/move', { orderId: live, tableId: t.a12 })
  failWith(r, ORDER_TABLE_SETTLED, '换到已结清的桌')
  assert.match(r.msg, /A12 已结清，先清台/)
  failWith(await post(jie, '/bar/order/merge', { fromId: live, toId: settled }), ORDER_NOT_OPEN, '并进已结清的单')
  failWith(await post(jie, '/bar/order/merge', { fromId: settled, toId: live }), ORDER_NOT_OPEN, '已结清的单并走')
  failWith(await post(jie, '/bar/order/move', { orderId: settled, tableId: t.a14 }), ORDER_NOT_OPEN, '已结清的单换桌')
  assert.equal((await detail(jie, live)).tableId, t.a13, '失败的换桌不应该动到单子')
  ok(await clear(jie, settled), '清台')
  ok(await post(jie, '/bar/order/move', { orderId: live, tableId: t.a12 }), '清台后能换过去')
})

test('结清了还没清台：工作台的业绩、交班单已经算上了，清台不改这些数', async () => {
  const id = ok(await post(cj, '/bar/order/open', { tableId: t.c1, guests: 2, staffId: cj.userId }), '开台')
  ok(await place(cj, id, [{ productId: p.cgt, quantity: 1 }]), '点单')
  ok(await pay(cj, id, CASH, 6800), '收齐')
  const check = async (what) => {
    const mine = ok(await get(cj, '/bar/work/mine'), '取本班业绩')
    assert.deepEqual([mine.amount, mine.orderCount], [6800, 1], `${what}：本班业绩`)
    const shift = ok(await get(C, '/bar/shift/current'), '取本班')
    assert.ok(shift && shift.report, `${what}：有进行中的班，店主看得到交班单`)
    assert.deepEqual([shift.report.received, shift.report.cash, shift.report.orderCount, shift.report.unpaidCount], [6800, 6800, 1, 0], `${what}：交班单`)
    const boss = ok(await get(C, '/bar/work/boss'), '取老板工作台')
    assert.deepEqual([boss.today, boss.orderCount], [6800, 1], `${what}：老板工作台`)
  }
  await check('没清台')
  ok(await clear(cj, id), '清台')
  await check('清台后')
})

test('下单就算出品；12-09 以前没出品的老轮次，已结清没清台的单上照样能点出品', async () => {
  const [id, batchId] = await orderWith(jie, t.a15, [{ productId: p.gt, quantity: 1 }])
  ok(await pay(jie, id, CASH, 6800, { requestId: rid() }), '先付后喝：收齐')
  const pending = async () => ok(await get(jie, '/bar/order/pending-batches'), '取待出品').map((b) => b.id)
  assert.ok(!(await pending()).includes(batchId), '下单就算出品，不在待出品里')
  assert.equal((await tableOrders(jie)).find((o) => o.id === id).pendingBatchCount, 0)
  // 老轮次（12-09 以前下的、没点过"出品"）：老版本的商家端还会点"出品"
  setBatchUnmade(A, batchId)
  assert.ok((await pending()).includes(batchId), '结清了还在待出品里')
  const row = (await tableOrders(jie)).find((o) => o.id === id)
  assert.deepEqual([row.settled, row.pendingBatchCount], [true, 1])
  ok(await post(jie, '/bar/order/batch-made', { id: batchId }), '出品')
  assert.ok(!(await pending()).includes(batchId))
  assert.equal((await detail(jie, id)).batches[0].made, true)
})
