// 整改 D 的测试：出品后退、有送有收钱时选退哪种、送了又退只算一次、退之前先预览（WP-D1，报表那几样要等 D2）。
// 规矩：退单那一刻这一轮已出品、不是补单，就算出品后退：照样能退、不收钱，出品统计照算、单独标，交班单、工作台单列，记在动手退的人头上。
// 2026-12-09 取消"待出品"以后，下单就算出品：退单默认算出品后退，退单面板上点成"未出品"就不算、记下是谁点的（原来只在反结账中能点，
// 现在哪张单都能点）；补单那一轮退掉自动不算；12-09 以前下的、没点过"出品"的老轮次退掉也不算（测试里用 setBatchUnmade 造）。
// 一样酒有送有收钱时，退单能选退哪种（part：charged 先退收钱的、gift 只退送的），不选照旧先退收钱的。
// 送了又退的那杯算退单、不再算赠送；冲掉的赠送记回原来送的人；送在上一班、退在这一班，这一班赠送记负数。
// 预览在一个最后回滚的事务里照真的走一遍：回退后应收和说明，账一分不动，没班时不开班。
// 出品先锁单：出品和退单同时点，出品后退的份数跟实际一致；出品时这一轮刚被并走报"刚并了台"（老轮次，老版本的商家端还会点出品）。
// 交班单、老板工作台、出品页上的那几个数（①②④⑤⑩ 里标了"D2"的）要等 D2。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules, rid, sql, currentShiftId, addGroupon, setBatchUnmade } from './lib.mjs'

let ctx, A, zhou, jie
let tables = []
const p = {}
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const failWith = (r, code, what) => assert.equal(r.code, code, `${what}：应该报 ${code}，实际是 ${r.code} ${r.msg}`)
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const CASH = 3
const ADJUST_OVERPAID = 1100006002
const ADJUST_GIFT_PART_INVALID = 1100006040
const BATCH_MOVED = 1100004043
const REQUEST_ID_REUSED = 1100017001

const info = async (orderId) => ok(await get(A, '/bar/pay/info', { orderId }), '取账')
const rows = async (orderId) => ok(await get(A, '/bar/order/get', { id: orderId }), '取订单').batches.flatMap((b) => b.items)
const rowOf = async (orderId, itemId) => (await rows(orderId)).find((r) => r.id === itemId)
// 开一张桌点一轮，回 { id, batchId, item（第一样的明细编号） }
const order = async (who, lines) => {
  const id = ok(await post(who, '/bar/order/open', { tableId: tables.shift(), guests: 2 }), '开台')
  const batchId = ok(await post(who, '/bar/order/place', { orderId: id, items: lines.map(([productId, quantity]) => ({ productId, quantity })) }), '点单')
  const all = await rows(id)
  return { id, batchId, item: all[0].id, rows: all }
}
const made = (who, batchId) => post(who, '/bar/order/batch-made', { id: batchId })
const voidItem = (who, itemId, quantity, extra = {}) => post(who, '/bar/order/void-item', { itemId, quantity, reason: '客人不要了', ...extra })
const gift = (who, itemId, quantity = 1) => post(who, '/bar/order/gift-item', { itemId, quantity, reason: '熟客' })
const preview = (who, itemId, type, quantity, extra = {}) => post(who, '/bar/order/adjust-preview', { itemId, type, quantity, ...extra })
const dayLines = async (orderId) => ok(await get(A, '/bar/order/day-log'), '今日明细').adjusts
  .filter((x) => x.orderId === orderId).sort((a, b) => a.id - b.id)
// 这张单的退单赠送记录（直接查库：出品后退、记为未出品的人、退的是哪条赠送、串到哪一条）
const logsOf = (orderId) => sql(`select id, type, quantity, amount, from_gift + 0, ifnull(ref_id, 0), ifnull(split_of, 0), ifnull(request_id, '-'),
    after_made + 0, ifnull(made_set_by, 0), operated_by, unix_timestamp(operated_at), ifnull(void_part, 0) from bar_order_adjust
    where tenant_id = ${Number(A.tenantId)} and order_id = ${Number(orderId)} and deleted = 0 order by id`)
  .map((line) => {
    const [id, type, quantity, amount, fromGift, refId, splitOf, requestId, afterMade, madeSetBy, by, at, voidPart] = line.split('\t')
    return { id: +id, type: +type, quantity: +quantity, amount: +amount, fromGift: +fromGift, refId: +refId, splitOf: +splitOf,
      requestId: requestId === '-' ? null : requestId, afterMade: +afterMade, madeSetBy: +madeSetBy, by: +by, at: +at, voidPart: +voidPart }
  })
// 报表（D2）
const boss = async () => ok(await get(A, '/bar/work/boss'), '老板工作台')
const report = async () => ok(await get(A, '/bar/shift/current'), '本班').report
const output = async () => ok(await get(A, '/bar/output/board', { range: 'today' }), '出品')
const productOf = (board, productId) => board.products.find((x) => x.id === productId) || { quantity: 0, giftQuantity: 0, voidMadeQuantity: 0 }
const staffOf = (board, who) => board.staff.find((x) => x.id === who.userId) || { quantity: 0, giftQuantity: 0, voidMadeQuantity: 0 }
const opOf = (rep, who) => rep.operators.find((x) => x.userId === who.userId) || { giftAmount: 0, voidAmount: 0, voidMadeAmount: 0 }

before(async () => {
  ctx = await createShops(['A'], '出品后退测试')
  ;({ A } = ctx.shops)
  await setModules(ctx.root, A, ['output', 'perf'])
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  tables = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'A', start: 1, count: 40, seats: 4 }), '建桌台')
  const cat = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  p.gt = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建商品')
  p.old = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '古典', price: 7800 }), '建商品')
  zhou = await addStaff(A, '小周', { canVoid: true, canGift: true, canShift: true, canSeeSales: true, discountFloor: 90 })
  jie = await addStaff(A, '阿杰', { canVoid: true, canGift: true })
})
after(async () => { await ctx.cleanup() })

test('① 还没做就退（退单面板点成"未出品"）：不算出品，也不算出品后退，记下是谁点的', async () => {
  const o = await order(zhou, [[p.gt, 2]])
  const out0 = await output()
  ok(await voidItem(jie, o.item, 1, { notMade: true }), '还没做就退一杯')
  const row = await rowOf(o.id, o.item)
  assert.deepEqual([row.voidQuantity, row.voidMadeQuantity], [1, 0])
  assert.deepEqual((await dayLines(o.id)).map((x) => [x.type, x.afterMade, x.madeSetByName]), [[1, false, '阿杰']])
  // D2：出品页少一份，没有出品后退
  const out1 = await output()
  assert.deepEqual([productOf(out1, p.gt).quantity - productOf(out0, p.gt).quantity, out1.voidMadeQuantity - out0.voidMadeQuantity], [-1, 0])
})

test('② 出品后退（退单不点"未出品"就是）：照样能退、单独记，出品照算；交班单、老板工作台、今日订单都有，记在动手退的人头上', async () => {
  const o = await order(zhou, [[p.old, 2]])
  const [b0, r0, out0] = [await boss(), await report(), await output()]
  ok(await voidItem(jie, o.item, 1), '退一杯（默认算做了）')
  const row = await rowOf(o.id, o.item)
  assert.deepEqual([row.voidQuantity, row.voidMadeQuantity, row.amount], [1, 1, 7800], '照样退、不收钱，记一份出品后退')
  assert.deepEqual((await dayLines(o.id)).map((x) => [x.afterMade, x.operatorName]), [[true, '阿杰']], '今日订单的退单里标出品后退')
  const [log] = logsOf(o.id)
  assert.deepEqual([log.afterMade, log.madeSetBy], [1, 0])
  // D2：老板工作台、交班单单列，记在阿杰头上；出品页照算这一份
  const [b1, r1, out1] = [await boss(), await report(), await output()]
  assert.deepEqual([b1.voidMadeCount - b0.voidMadeCount, b1.voidMadeAmount - b0.voidMadeAmount, b1.voidCount - b0.voidCount], [1, 7800, 1])
  const mine = (b) => (b.voidMadeBy || []).find((x) => x.userId === jie.userId) || { count: 0, amount: 0 }
  assert.deepEqual([mine(b1).count - mine(b0).count, mine(b1).amount - mine(b0).amount, mine(b1).name], [1, 7800, '阿杰'])
  assert.deepEqual([r1.voidMadeCount - r0.voidMadeCount, r1.voidMadeAmount - r0.voidMadeAmount, r1.voidCount - r0.voidCount], [1, 7800, 1])
  assert.equal(opOf(r1, jie).voidMadeAmount - opOf(r0, jie).voidMadeAmount, 7800)
  assert.equal(r1.adjusts.find((x) => x.id === log.id).afterMade, true, '交班单的退单明细里标出来')
  assert.deepEqual([productOf(out1, p.old).quantity - productOf(out0, p.old).quantity, productOf(out1, p.old).voidMadeQuantity - productOf(out0, p.old).voidMadeQuantity],
    [0, 1], '出品照算，单独标一份出品后退')
  assert.equal(staffOf(out1, jie).voidMadeQuantity - staffOf(out0, jie).voidMadeQuantity, 1, '出品后退挂在动手退的人那一行')
})

test('③ 一样酒有送有收钱：能选只退送的那杯；不选照旧先退收钱的；送的份数不够报"赠送的只有 N 份"', async () => {
  const o = await order(zhou, [[p.old, 3]])
  ok(await gift(zhou, o.item), '小周送一杯')
  const r = await voidItem(jie, o.item, 2, { part: 'gift' })
  failWith(r, ADJUST_GIFT_PART_INVALID, '只送了 1 杯，退不了 2 杯送的')
  assert.equal(r.msg, '赠送的只有 1 份')
  ok(await voidItem(jie, o.item, 1, { part: 'gift' }), '只退送的那杯')
  let row = await rowOf(o.id, o.item)
  assert.deepEqual([row.voidQuantity, row.giftQuantity, row.amount], [1, 0, 15600], '收钱的两杯没动')
  const [g, v] = logsOf(o.id)
  assert.deepEqual([v.type, v.fromGift, v.refId, v.quantity], [1, 1, g.id, 1], '记着退的是哪一条赠送')
  ok(await gift(zhou, o.item), '再送一杯')
  ok(await voidItem(jie, o.item, 1), '不选：先退收钱的')
  row = await rowOf(o.id, o.item)
  assert.deepEqual([row.voidQuantity, row.giftQuantity, row.amount], [2, 1, 0])
  assert.equal(logsOf(o.id).at(-1).fromGift, 0)
  failWith(await voidItem(jie, o.item, 1, { part: 'x' }), 400, '没有这种退法')
})

test('④ 送了又退只算一次：老板工作台、交班单上赠送 0、退单 2 份；出品页赠送也是 0；冲掉的记回原来送的人（D2）', async () => {
  const o = await order(zhou, [[p.old, 2]])
  const [b0, r0, out0] = [await boss(), await report(), await output()]
  ok(await gift(zhou, o.item), '小周送一杯古典')
  ok(await voidItem(jie, o.item, 2), '客人走时两杯都退')
  const [b1, r1, out1] = [await boss(), await report(), await output()]
  assert.deepEqual([b1.giftCount - b0.giftCount, b1.giftAmount - b0.giftAmount, b1.voidCount - b0.voidCount, b1.voidAmount - b0.voidAmount],
    [0, 0, 2, 15600], '老板工作台：赠送 0，退单 156')
  assert.deepEqual([r1.giftCount - r0.giftCount, r1.giftAmount - r0.giftAmount, r1.voidCount - r0.voidCount, r1.voidAmount - r0.voidAmount],
    [0, 0, 2, 15600], '交班单：赠送 0，退单 156')
  assert.equal(opOf(r1, zhou).giftAmount - opOf(r0, zhou).giftAmount, 0, '冲掉的赠送记回小周')
  assert.equal(opOf(r1, jie).voidAmount - opOf(r0, jie).voidAmount, 15600, '退单记在阿杰头上')
  assert.equal(productOf(out1, p.old).giftQuantity - productOf(out0, p.old).giftQuantity, 0, '出品页赠送也是 0')
  assert.equal(staffOf(out1, zhou).giftQuantity - staffOf(out0, zhou).giftQuantity, 0)
  // 今日订单"赠送"那一段标题上的合计，跟老板工作台"赠送"那一格同一个数（核对时补的：原来是把赠送记录直接加起来，送了又退的也算）
  const dl = ok(await get(A, '/bar/order/day-log'), '今日明细')
  assert.deepEqual([dl.giftCount, dl.giftAmount], [b1.giftCount, b1.giftAmount], '今日订单的赠送合计 = 老板工作台的赠送')
  assert.ok(dl.adjusts.some((x) => x.type === 2 && x.orderId === o.id), '逐条的明细照旧列着这一次赠送')
})

test('⑤ 跨班：送在上一班（交了）、退在这一班；上一班的交班单不变，这一班赠送 −1、退单 +1（D2）', async () => {
  const o = await order(zhou, [[p.old, 2]])
  ok(await gift(zhou, o.item), '这一班送一杯')
  const shift1 = await currentShiftId(A)
  ok(await post(A, '/bar/shift/close', { shiftId: shift1, cashCounted: 0 }), '交班')
  const saved = ok(await get(A, '/bar/shift/get', { id: shift1 }), '上一班的交班单').report
  ok(await voidItem(jie, o.item, 1, { part: 'gift' }), '下一班把送的那杯退掉')
  const now = await report()
  assert.deepEqual([now.giftCount, now.giftAmount, now.voidCount, now.voidAmount], [-1, -7800, 1, 7800], '这一班赠送记 −1 份')
  assert.deepEqual(ok(await get(A, '/bar/shift/get', { id: shift1 }), '再取上一班').report, saved, '上一班存下来的交班单不变')
})

test('⑥ 反结账中、不在反结账的单都一样：退单默认算出品后退；改成"未出品"就不算，记下是谁改的；补单那一轮、12-09 以前没出品的老轮次退掉自动不算', async () => {
  const o = await order(zhou, [[p.gt, 3]])
  ok(await post(A, '/bar/pay/pay', { orderId: o.id, method: CASH, amount: 20400 }), '收齐结清')
  ok(await post(A, '/bar/order/reopen', { orderId: o.id }), '店主反结账')
  ok(await voidItem(A, o.item, 1), '退一杯，默认算出品后退')
  ok(await voidItem(A, o.item, 1, { notMade: true }), '再退一杯，记为未出品')
  const backfill = ok(await post(A, '/bar/order/place', { orderId: o.id, items: [{ productId: p.old, quantity: 1 }], backfill: true }), '补单')
  const old = (await rows(o.id)).find((x) => x.productId === p.old).id
  ok(await voidItem(A, old, 1, { notMade: true }), '补单那一轮退掉')
  assert.ok(backfill)
  const row = await rowOf(o.id, o.item)
  assert.deepEqual([row.voidQuantity, row.voidMadeQuantity], [2, 1], '只有第一杯算出品后退')
  assert.equal((await rowOf(o.id, old)).voidMadeQuantity, 0, '补单的不算')
  const logs = logsOf(o.id)
  assert.deepEqual(logs.map((x) => [x.afterMade, x.madeSetBy]), [[1, 0], [0, logs[1].by], [0, 0]], '记为未出品的那一条记下是谁改的（店主）')
  assert.deepEqual((await dayLines(o.id)).map((x) => [x.afterMade, x.madeSetByName]), [[true, null], [false, '自动测试'], [false, null]],
    '今日订单的退单明细里带"记为未出品"和人名')
  // 不在反结账的单上点成"未出品"一样算数（2026-12-09 起；原来只在反结账中认）
  const o2 = await order(zhou, [[p.gt, 2]])
  ok(await voidItem(jie, o2.item, 1, { notMade: true }), '不是反结账，点成"未出品"')
  ok(await voidItem(jie, o2.item, 1), '不点：默认出品后退')
  assert.deepEqual(logsOf(o2.id).map((x) => [x.afterMade, x.madeSetBy]), [[0, jie.userId], [1, 0]])
  // 12-09 以前没出品的老轮次：退掉不算出品后退，传了"未出品"也不记人（本来就没做）
  const o3 = await order(zhou, [[p.gt, 1]])
  setBatchUnmade(A, o3.batchId)
  ok(await voidItem(jie, o3.item, 1, { notMade: true }), '老轮次退一杯')
  assert.deepEqual(logsOf(o3.id).map((x) => [x.afterMade, x.madeSetBy]), [[0, 0]])
  assert.equal((await rowOf(o3.id, o3.item)).voidMadeQuantity, 0)
})

test('⑦ 预览：回出退后应收和说明，账一分不动；要先退款的回原因；赠送回送后应收；没班时预览不开班', async () => {
  const o = await order(zhou, [[p.gt, 2]])
  ok(await post(zhou, '/bar/pay/discount', { orderId: o.id, discountRate: 100, reduceAmount: 1360 }), '小周减 13.60（最多 9 折）')
  const before = await info(o.id)
  let pv = ok(await preview(zhou, o.item, 1, 1), '预览退一杯')
  assert.deepEqual([pv.ok, pv.payableBefore, pv.payableAfter, pv.afterMade, pv.notes], [true, 12240, 6120, true, ['出品后退', '减免降到 ¥6.80']],
    '下单就算出品：默认是出品后退')
  const after = await info(o.id)
  assert.deepEqual([after.total, after.reduceAmount, after.payable, after.logs.length], [before.total, before.reduceAmount, before.payable, before.logs.length],
    '预览之后账一分没变')
  assert.deepEqual((await rows(o.id)).map((x) => [x.quantity, x.voidQuantity]), [[2, 0]], '单也没变')
  assert.equal(logsOf(o.id).length, 0, '没有留下退单记录')
  pv = ok(await preview(zhou, o.item, 1, 1, { notMade: true }), '点成"未出品"再预览')
  assert.deepEqual([pv.afterMade, pv.notes], [false, ['减免降到 ¥6.80']])
  assert.equal(logsOf(o.id).length, 0, '预览照旧没留下记录')
  pv = ok(await preview(zhou, o.item, 2, 1), '预览送一杯')
  assert.deepEqual([pv.ok, pv.payableBefore, pv.payableAfter], [true, 12240, 6120], '送后应收')
  // 要先退款的：回原因，不报错
  const o2 = await order(zhou, [[p.gt, 2]])
  ok(await post(zhou, '/bar/pay/pay', { orderId: o2.id, method: CASH, amount: 10000 }), '先收 100')
  pv = ok(await preview(zhou, o2.item, 1, 1), '预览退一杯')
  assert.deepEqual([pv.ok, pv.message], [false, '已经收了 100 元，改完之后应收只有 68 元。先把多收的钱退掉'])
  failWith(await voidItem(zhou, o2.item, 1), ADJUST_OVERPAID, '真退也是这一句')
  // 没有权限的：退单要退单权限，赠送要赠送权限
  const waiter = await addStaff(A, '小林', {})
  failWith(await preview(waiter, o.item, 1, 1), 1100007000, '没有退单权限')
  failWith(await preview(waiter, o.item, 2, 1), 1100007000, '没有赠送权限')
  // 没班时预览不开班
  ok(await post(A, '/bar/shift/close', { shiftId: await currentShiftId(A), cashCounted: 10000 }), '交班')
  assert.equal(await currentShiftId(A), null)
  pv = ok(await preview(zhou, o.item, 1, 1), '没班时预览')
  assert.equal(pv.ok, true)
  assert.equal(await currentShiftId(A), null, '预览没有开出班来')
})

test('⑧ 出品和退单同时点：出品后退的份数跟实际一致；出品时这一轮刚被并走报"刚并了台"（12-09 以前没出品的老轮次，老版本的商家端还会点出品）', async () => {
  const o = await order(zhou, [[p.gt, 10]])
  setBatchUnmade(A, o.batchId)
  const calls = Array.from({ length: 10 }, (_, k) => (k % 2 ? made(zhou, o.batchId) : voidItem(zhou, o.item, 1)))
  const results = await Promise.all(calls)
  results.forEach((r) => ok(r, '同时点'))
  const logs = logsOf(o.id)
  const row = await rowOf(o.id, o.item)
  assert.equal(row.voidQuantity, 5)
  assert.equal(row.voidMadeQuantity, logs.filter((x) => x.afterMade).reduce((s, x) => s + x.quantity, 0), '出品后退的份数 = 标了出品后退的退单')
  const [madeAt] = sql(`select unix_timestamp(made_at) from bar_order_batch where id = ${Number(o.batchId)} and tenant_id = ${Number(A.tenantId)}`)
  for (const x of logs) {
    assert.ok(x.afterMade ? x.at >= +madeAt : x.at <= +madeAt, `退单 ${x.id} 的出品后退标得跟出品的先后对得上`)
  }
  // 出品和并台同时点：要么出品在前（并过去的这一轮已出品），要么报"刚并了台"（再点一次就好）
  for (let k = 0; k < 4; k++) {
    const from = await order(zhou, [[p.gt, 1]])
    setBatchUnmade(A, from.batchId)
    const to = await order(zhou, [[p.gt, 1]])
    const [m, d] = await Promise.all([post(zhou, '/bar/order/merge', { fromId: from.id, toId: to.id }), made(zhou, from.batchId)])
    ok(m, '并台')
    assert.ok(d.code === 0 || d.code === BATCH_MOVED, `出品要么成功要么报刚并了台：${d.code} ${d.msg}`)
    if (d.code === BATCH_MOVED) ok(await made(zhou, from.batchId), '再点一次出品')
    const [flag, owner] = sql(`select made + 0, order_id from bar_order_batch where id = ${Number(from.batchId)} and tenant_id = ${Number(A.tenantId)}`)[0].split('\t')
    assert.deepEqual([flag, +owner], ['1', to.id], '这一轮在并到的单上，出品了')
  }
})

test('⑨ 同一个操作编号连发两次"跨正价和赠送"的退单只退一次；换了份数、换了退的种类报"操作编号重复了"', async () => {
  const o = await order(zhou, [[p.old, 2]])
  ok(await gift(zhou, o.item), '送一杯')
  const r1 = rid()
  const both = await Promise.all([voidItem(jie, o.item, 2, { requestId: r1 }), voidItem(jie, o.item, 2, { requestId: r1 })])
  both.forEach((r) => ok(r, '同一个编号连发两次'))
  const logs = logsOf(o.id)
  assert.deepEqual(logs.map((x) => [x.type, x.quantity, x.fromGift, x.requestId, x.splitOf ? 'split' : '-']),
    [[2, 1, 0, null, '-'], [1, 1, 0, r1, '-'], [1, 1, 1, null, 'split']], '一条赠送，退单拆成两条，编号只在第一条')
  const row = await rowOf(o.id, o.item)
  assert.deepEqual([row.voidQuantity, row.giftQuantity], [2, 0], '只退了一次')
  failWith(await voidItem(jie, o.item, 1, { requestId: r1 }), REQUEST_ID_REUSED, '同一个编号换了份数')
  // 第一次是先退收钱的，同一个编号拿来"只退送的"也算换了
  const o2 = await order(zhou, [[p.old, 3]])
  ok(await gift(zhou, o2.item), '送一杯')
  const r2 = rid()
  ok(await voidItem(jie, o2.item, 1, { requestId: r2 }), '退一杯收钱的')
  failWith(await voidItem(jie, o2.item, 1, { requestId: r2, part: 'gift' }), REQUEST_ID_REUSED, '同一个编号换成只退送的')
  ok(await voidItem(jie, o2.item, 1, { requestId: r2 }), '原样重发照旧只算一次')
  assert.deepEqual([(await rowOf(o2.id, o2.item)).voidQuantity, (await rowOf(o2.id, o2.item)).giftQuantity], [1, 1])
  // 反过来也算换了（核对时补的）：第一次"只退送的"，同一个编号拿来"先退收钱的"，原来会回成功、其实什么都没做。
  // 退单上记着那一次选的是哪种（void_part：1 先退收钱的、2 只退送的），两个方向都严格比
  const o3 = await order(zhou, [[p.old, 3]])
  ok(await gift(zhou, o3.item), '送一杯')
  const r3 = rid()
  ok(await voidItem(jie, o3.item, 1, { requestId: r3, part: 'gift' }), '只退送的那杯')
  failWith(await voidItem(jie, o3.item, 1, { requestId: r3 }), REQUEST_ID_REUSED, '同一个编号换成先退收钱的（不填）')
  failWith(await voidItem(jie, o3.item, 1, { requestId: r3, part: 'charged' }), REQUEST_ID_REUSED, '写明先退收钱的也一样')
  ok(await voidItem(jie, o3.item, 1, { requestId: r3, part: 'gift' }), '原样重发照旧只算一次')
  const row3 = await rowOf(o3.id, o3.item)
  assert.deepEqual([row3.voidQuantity, row3.giftQuantity, row3.amount], [1, 0, 15600], '只退了送的那一杯，收钱的两杯没动')
  assert.deepEqual(logsOf(o3.id).map((x) => [x.type, x.voidPart]), [[2, 0], [1, 2]], '赠送不记，退单记"只退送的"')
  assert.deepEqual(logsOf(o2.id).filter((x) => x.type === 1).map((x) => x.voidPart), [1], '不填的记"先退收钱的"')
})

test('⑩ 团购套餐出品后退：套餐那一行记一条出品后退，下面每一杯记出品后退的杯数；出品页按杯数、交班单按份数（D2）', async () => {
  const set = await addGroupon(A, { platform: 1, type: 1, name: '双人特调', price: 9900, contents: [{ qty: 1, productIds: [p.gt] }, { qty: 1, productIds: [p.old] }] })
  const id = ok(await post(zhou, '/bar/order/open', { tableId: tables.shift(), guests: 2 }), '开台')
  ok(await post(zhou, '/bar/order/place', { orderId: id, items: [{ grouponId: set, quantity: 2 }] }), '点两份套餐（下单就算出品）')
  const all = await rows(id)
  const setRow = all.find((x) => x.kind === 1)
  const [r0, out0] = [await report(), await output()]
  ok(await voidItem(zhou, setRow.id, 1), '退一份套餐')
  const after = await rows(id)
  assert.deepEqual(after.filter((x) => x.kind === 1).map((x) => [x.voidQuantity, x.voidMadeQuantity]), [[1, 0]], '套餐那一行自己不记')
  assert.deepEqual(after.filter((x) => x.kind === 2).map((x) => [x.voidQuantity, x.voidMadeQuantity]), [[1, 1], [1, 1]], '每一杯记出品后退')
  const [log] = logsOf(id)
  assert.deepEqual([log.quantity, log.afterMade, log.amount], [1, 1, 9900])
  const [r1, out1] = [await report(), await output()]
  assert.deepEqual([r1.voidMadeCount - r0.voidMadeCount, r1.voidMadeAmount - r0.voidMadeAmount], [1, 9900], '交班单按份数')
  assert.deepEqual([productOf(out1, p.gt).voidMadeQuantity - productOf(out0, p.gt).voidMadeQuantity, productOf(out1, p.old).voidMadeQuantity - productOf(out0, p.old).voidMadeQuantity],
    [1, 1], '出品页按杯数')
})
