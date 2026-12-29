// 整改 D 的测试：结清后的退款先选"按杯退"还是"按比例"（WP-D1，业绩、提成的数要等 D2）。
// 规矩：结清后的退款，按杯退的勾了哪几杯（只能勾单点的酒，每样最多"收钱的份数 − 钱已经按杯退满的杯"），只扣点这几杯的人；
// 勾的这几杯值多少按那次结清里分到的算，退的钱不能比它多；按比例的只摊单点的酒，按每个人、每样酒还没被扣掉的摊；两样都不带的当按比例。
// 一杯的钱分在几笔收款里（各付各的）：第一笔只退得了一部分时，这一杯在下一笔里还能接着勾，值是它还没退的那部分（核对 D 第 2 轮）。
// 退款上记 share_mode（1 按杯、2 按比例），按杯的每样酒一条 bar_refund_item。结清前的退款不分杯。出品数不变。
// 套餐那一行和套餐里的杯不能勾（套餐要退：反结账、退券、退单）。按杯退过的单（结清后退过款的单）不能反结账。
// 标了"D2"的几处（业绩、提成、各处的业绩相等）要等 D2：BarStatsService、BarPerfService 都按 BarShareService 摊。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules, rid, sql, addGroupon, payGroupon } from './lib.mjs'

let ctx, A, zhou, jie
let tables = []
const p = {}
const t = {}
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const failWith = (r, code, what) => assert.equal(r.code, code, `${what}：应该报 ${code}，实际是 ${r.code} ${r.msg}`)
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const sleep = (ms) => new Promise((r) => setTimeout(r, ms))
const CASH = 3
const REOPEN_HAS_REFUND = 1100004017
const REFUND_ITEMS_INVALID = 1100006041
const REFUND_ITEMS_TOO_MUCH = 1100006042
const REFUND_ITEMS_NOT_SETTLED = 1100006043
const REQUEST_ID_REUSED = 1100017001

const info = async (orderId) => ok(await get(A, '/bar/pay/info', { orderId }), '取账')
const rows = async (orderId) => ok(await get(A, '/bar/order/get', { id: orderId }), '取订单').batches.flatMap((b) => b.items)
const orderOwner = new Map()
let tmpTableId
const open = async (who) => {
  const id = ok(await post(who, '/bar/order/open', { tableId: tables.shift(), guests: 2, staffId: who.userId }), '开台')
  orderOwner.set(id, who.userId)
  return id
}
const place = async (who, orderId, lines) => {
  const items = lines.map(([productId, quantity]) => ({ productId, quantity }))
  if (orderOwner.get(orderId) === who.userId || !tmpTableId) {
    return ok(await post(who, '/bar/order/place', { orderId, items }), '点单')
  }
  const tmpId = ok(await post(who, '/bar/order/open', { tableId: tmpTableId, guests: 2, staffId: who.userId }), '开辅助桌')
  ok(await post(who, '/bar/order/place', { orderId: tmpId, items }), '点单')
  return ok(await post(A, '/bar/order/merge', { fromId: tmpId, toId: orderId }), '并入主桌')
}
const itemOf = async (orderId, productId, who) => (await rows(orderId)).find((r) => r.productId === productId && (!who || r.orderedBy === who.userId)).id
// 收现金收齐（自动结清），回这一笔收款的编号
const payAll = async (orderId) => ok(await post(A, '/bar/pay/pay', { orderId, method: CASH, amount: (await info(orderId)).remaining, requestId: rid() }), '收齐')
const refund = (paymentId, amount, extra = {}) => post(A, '/bar/pay/refund', { paymentId, amount, reason: '客人不满意', requestId: rid(), ...extra })
const lines = (...pairs) => pairs.map(([itemId, quantity]) => ({ itemId, quantity }))
// 这一笔退款怎么摊的（直接查库）：share_mode 和勾的每一杯
const refundRow = (refundId) => {
  const [mode] = sql(`select ifnull(share_mode, 0) from bar_refund where id = ${Number(refundId)} and tenant_id = ${Number(A.tenantId)}`)
  const items = sql(`select item_id, quantity, amount, ifnull(ordered_by, 0) from bar_refund_item
    where refund_id = ${Number(refundId)} and tenant_id = ${Number(A.tenantId)} order by id`).map((l) => l.split('\t').map(Number))
  return { mode: +mode, items }
}
const settleItem = async (orderId, itemId) => (await info(orderId)).settleItems.find((x) => x.itemId === itemId)
// D2：今天每个人的业绩（提成表的排行）
const perf = async () => ok(await get(A, '/bar/perf/board', { range: 'today' }), '业绩排行')
const perfOf = (b, who) => b.list.find((l) => l.userId === who.userId) || { amount: 0, commission: 0 }
// D2：同一个人的业绩，在老板工作台、员工页、交班单、业绩排行上都是同一个数
const sameEverywhere = async (what) => {
  const board = ok(await get(A, '/bar/work/boss'), '老板工作台')
  const staff = ok(await get(A, '/bar/staff/list'), '员工页')
  const rep = ok(await get(A, '/bar/shift/current'), '交班单').report
  const pb = await perf()
  for (const who of [zhou, jie]) {
    const amounts = [
      (board.staff.find((s) => s.userId === who.userId) || { amount: 0 }).amount,
      (staff.find((s) => s.userId === who.userId) || { monthAmount: 0 }).monthAmount,
      (rep.staff.find((s) => s.userId === who.userId) || { amount: 0 }).amount,
      perfOf(pb, who).amount
    ]
    assert.ok(amounts.every((x) => x === amounts[0]), `${what}：${who.username} 的业绩各处不一样：${amounts.join(' / ')}`)
  }
}

before(async () => {
  ctx = await createShops(['A'], '按杯退款测试')
  ;({ A } = ctx.shops)
  await setModules(ctx.root, A, ['perf', 'output'])
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  tables = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'A', start: 1, count: 21, seats: 4 }), '建桌台')
  tmpTableId = tables.pop()
  const cat = ok(await post(A, '/bar/category/create', { name: '酒水' }), '建分类')
  p.mac = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '麦卡伦 12 年', price: 128000 }), '建商品')
  p.gt = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建商品')
  p.nuts = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '坚果', price: 3000 }), '建商品')
  zhou = await addStaff(A, '小周', {})
  jie = await addStaff(A, '阿杰', {})
  // 全店 5%，麦卡伦每瓶提 30 元。新规则过一两秒才生效，等它生效再结单
  ok(await post(A, '/bar/perf/rule-save', { rateBp: 500, products: [{ productId: p.mac, amount: 3000 }] }), '保存提成规则')
  await sleep(2100)
})
after(async () => { await ctx.cleanup() })

// 阿杰点一瓶麦卡伦、小周点一杯金汤力，现金收齐 1348。回 { id, mac, gt, paymentId }
const exampleOrder = async () => {
  const id = await open(jie)
  await place(jie, id, [[p.mac, 1]])
  await place(zhou, id, [[p.gt, 1]])
  const paymentId = await payAll(id)
  return { id, mac: await itemOf(id, p.mac), gt: await itemOf(id, p.gt), paymentId }
}

test('① 方案里的例子：退 68 选"金汤力 × 1"，只扣小周的 68，阿杰一分不扣；记成按杯，每杯一条；出品数不变', async () => {
  const o = await exampleOrder()
  const i = await info(o.id)
  assert.deepEqual(i.settleItems.map((x) => [x.productName, x.orderedByName, x.chargeQty, x.share, x.refundableQty, x.refundable]),
    [['麦卡伦 12 年', '阿杰', 1, 128000, 1, 128000], ['金汤力', '小周', 1, 6800, 1, 6800]], '能勾的杯：谁点的、每样分到多少')
  const out0 = ok(await get(A, '/bar/output/board', { range: 'today' }), '出品')
  const p0 = await perf()
  const refundId = ok(await refund(o.paymentId, 6800, { lines: lines([o.gt, 1]) }), '按杯退金汤力 × 1')
  assert.deepEqual(refundRow(refundId), { mode: 1, items: [[o.gt, 1, 6800, zhou.userId]] }, '按杯，记下勾的这一杯和点它的人')
  const gt = await settleItem(o.id, o.gt)
  assert.deepEqual([gt.refundableQty, gt.refundable], [0, 0], '退完的杯不能再勾')
  const out1 = ok(await get(A, '/bar/output/board', { range: 'today' }), '出品')
  assert.equal(out1.quantity, out0.quantity, '退款只退钱，出品数不变')
  t.example = o
  // D2：业绩、提成只从小周头上扣
  const p1 = await perf()
  assert.deepEqual([perfOf(p1, zhou).amount - perfOf(p0, zhou).amount, perfOf(p1, jie).amount - perfOf(p0, jie).amount], [-6800, 0], '只扣小周的业绩')
  assert.deepEqual([perfOf(p1, zhou).commission - perfOf(p0, zhou).commission, perfOf(p1, jie).commission - perfOf(p0, jie).commission], [-340, 0], '只扣小周的提成 3.40')
  await sameEverywhere('按杯退之后')
})

test('② 按比例：照比例摊（阿杰扣 64.57、小周扣 3.43），记成按比例；两样都不带的也当按比例', async () => {
  const o = await exampleOrder()
  const p0 = await perf()
  const r1 = ok(await refund(o.paymentId, 6800, { prorate: true }), '按比例退 68')
  assert.deepEqual(refundRow(r1), { mode: 2, items: [] })
  const r2 = ok(await refund(o.paymentId, 100), '两样都不带')
  assert.equal(refundRow(r2).mode, 2, '当按比例')
  const settleItems = (await info(o.id)).settleItems
  assert.equal(settleItems.reduce((s, x) => s + x.share - x.refundable, 0), 6900, '一共扣掉了退的 69 元')
  // D2：业绩按比例扣
  const p1 = await perf()
  assert.equal(perfOf(p1, jie).amount - perfOf(p0, jie).amount + perfOf(p1, zhou).amount - perfOf(p0, zhou).amount, -6900)
  const zhouOff = perfOf(p0, zhou).amount - perfOf(p1, zhou).amount
  assert.ok(zhouOff >= 343 && zhouOff <= 349, `小周按比例扣 3.43 再加第二笔的零头：${zhouOff}`)
  await sameEverywhere('按比例退之后')
})

test('③ 先按杯退、再按比例退：按还没被扣掉的摊，谁都不会被扣过头', async () => {
  const id = await open(jie)
  await place(jie, id, [[p.gt, 1]])
  await place(zhou, id, [[p.gt, 1]])
  const paymentId = await payAll(id)
  const jieGt = await itemOf(id, p.gt, jie)
  const zhouGt = await itemOf(id, p.gt, zhou)
  ok(await refund(paymentId, 6800, { lines: lines([jieGt, 1]) }), '按杯退阿杰的那杯')
  ok(await refund(paymentId, 3400, { prorate: true }), '再按比例退 34')
  const [a, b] = [await settleItem(id, jieGt), await settleItem(id, zhouGt)]
  assert.deepEqual([a.refundable, b.refundable], [0, 3400], '阿杰已经扣完了，第二笔全落在小周头上，没有把阿杰扣成负数')
  assert.ok((await info(id)).settleItems.every((x) => x.refundable >= 0), '谁都没被扣过头')
  await sameEverywhere('先按杯再按比例之后')
})

test('④ 勾的杯值多少：按那次结清里分到的算，退多了报"这几杯最多退 ¥X"；勾得不对报错；结清前的退款不能带杯', async () => {
  const id = await open(zhou)
  await place(zhou, id, [[p.gt, 2], [p.nuts, 1]]) // 166
  ok(await post(A, '/bar/pay/discount', { orderId: id, discountRate: 90, reduceAmount: 0 }), '店主打 9 折') // 149.40
  const paymentId = await payAll(id)
  const gt = await itemOf(id, p.gt)
  const nuts = await itemOf(id, p.nuts)
  assert.deepEqual((await settleItem(id, gt)).share, 12240, '金汤力两杯分到 122.40')
  const r = await refund(paymentId, 6200, { lines: lines([gt, 1]) })
  failWith(r, REFUND_ITEMS_TOO_MUCH, '一杯值 61.20')
  assert.equal(r.msg, '这几杯最多退 ¥61.20')
  ok(await refund(paymentId, 6120, { lines: lines([gt, 1]) }), '退一杯 61.20')
  failWith(await refund(paymentId, 100, { lines: lines([gt, 2]) }), REFUND_ITEMS_INVALID, '只剩一杯能勾')
  failWith(await refund(paymentId, 100, { lines: lines([gt, 1], [gt, 1]) }), REFUND_ITEMS_INVALID, '同一样勾两次')
  failWith(await refund(paymentId, 100, { lines: lines([t.example.gt, 1]) }), REFUND_ITEMS_INVALID, '别的单上的酒')
  failWith(await refund(paymentId, 100, { lines: lines([gt, 0]) }), 400, '杯数至少 1')
  // 勾最后一杯金汤力（值剩下的 61.20）和坚果（值 27），一共值 88.20，只退 61.20：按这两样的值摊开，42.47 和 18.73
  const last = ok(await refund(paymentId, 6120, { lines: lines([gt, 1], [nuts, 1]) }), '勾最后一杯金汤力和坚果，退 61.20')
  assert.deepEqual(refundRow(last), { mode: 1, items: [[gt, 1, 4247, zhou.userId], [nuts, 1, 1873, zhou.userId]] }, '两条加起来正好是退的钱')
  const after = await info(id)
  assert.deepEqual(after.settleItems.map((x) => [x.refundableQty, x.refundable, x.cupRefunded]), [[1, 1873, 10367], [1, 827, 1873]],
    '钱没退满的那一杯还能接着勾（核对 D 第 2 轮：原来勾过就算退完，剩下的钱只能按比例摊给全桌）')
  assert.equal(after.refunded, 12240)
  // 接着勾：值是那一杯还没退的钱；退满了才不能再勾
  failWith(await refund(paymentId, 1874, { lines: lines([gt, 1]) }), REFUND_ITEMS_TOO_MUCH, '金汤力剩下的只值 18.73')
  ok(await refund(paymentId, 1873, { lines: lines([gt, 1]) }), '退金汤力剩下的 18.73')
  failWith(await refund(paymentId, 100, { lines: lines([gt, 1]) }), REFUND_ITEMS_INVALID, '金汤力的钱退满了，不能再勾')
  ok(await refund(paymentId, 827, { lines: lines([nuts, 1]) }), '退坚果剩下的 8.27')
  assert.deepEqual((await info(id)).settleItems.map((x) => [x.refundableQty, x.refundable]), [[0, 0], [0, 0]], '钱都退满了')
  // 结清前（没结清、反结账中）的退款不分杯
  const id2 = await open(zhou)
  await place(zhou, id2, [[p.gt, 2]])
  const part = ok(await post(A, '/bar/pay/pay', { orderId: id2, method: CASH, amount: 1000, requestId: rid() }), '先收 10 元')
  const item2 = await itemOf(id2, p.gt)
  failWith(await refund(part, 500, { lines: lines([item2, 1]) }), REFUND_ITEMS_NOT_SETTLED, '没结清的单')
  ok(await refund(part, 500), '不带杯照常退')
  assert.equal(refundRow((await info(id2)).refunds[0].id).mode, 0, '结清前的退款不记怎么摊')
})

test('⑤ 有套餐的单：套餐那一行和杯不在能勾的里面，勾了报错；套餐券不分杯；按比例只摊单点', async () => {
  const set = await addGroupon(A, { platform: 1, type: 1, name: '双人特调', price: 9900, contents: [{ qty: 1, productIds: [p.gt] }] })
  const id = await open(zhou)
  ok(await post(zhou, '/bar/order/place', { orderId: id, items: [{ grouponId: set, quantity: 1 }, { productId: p.nuts, quantity: 1 }] }), '套餐加坚果')
  const all = await rows(id)
  const setRow = all.find((x) => x.kind === 1)
  const cup = all.find((x) => x.kind === 2)
  const nuts = all.find((x) => x.productId === p.nuts)
  const coupon = ok(await payGroupon(A, { orderId: id, type: 1, itemId: setRow.id, count: 1 }), '收套餐券')
  const cash = await payAll(id)
  assert.equal((await info(id)).status, 1, '收齐结清')
  assert.deepEqual((await info(id)).settleItems.map((x) => x.itemId), [nuts.id], '只有单点的坚果能勾')
  failWith(await refund(cash, 1000, { lines: lines([setRow.id, 1]) }), REFUND_ITEMS_INVALID, '套餐那一行不能勾')
  failWith(await refund(cash, 1000, { lines: lines([cup.id, 1]) }), REFUND_ITEMS_INVALID, '套餐里的杯不能勾')
  failWith(await refund(coupon, 9900, { lines: lines([nuts.id, 1]) }), REFUND_ITEMS_INVALID, '套餐券不分杯')
  const r = ok(await refund(cash, 1000, { prorate: true }), '现金按比例退 10 元')
  assert.equal(refundRow(r).mode, 2)
  const left = await settleItem(id, nuts.id)
  assert.equal(left.share - left.refundable, 1000, '按比例的只摊单点（坚果），套餐那一份不动')
})

test('⑥ 按杯退过的单不能反结账（结清后退过款的单都不能）', async () => {
  failWith(await post(A, '/bar/order/reopen', { orderId: t.example.id }), REOPEN_HAS_REFUND, '按杯退过')
})

test('⑦ 客人各付各的，分几笔退同一瓶酒：每一笔都能按杯勾这瓶，钱没退满之前一直能勾；只扣点它的人，别人一分不扣（核对 D 第 2 轮）', async () => {
  // 阿杰点一瓶麦卡伦 1280、小周点 4 杯金汤力 272，合计 1552；4 位客人 AA，各付现金 388
  const id = await open(jie)
  await place(jie, id, [[p.mac, 1]])
  await place(zhou, id, [[p.gt, 4]])
  const pays = []
  for (let k = 0; k < 4; k++) {
    pays.push(ok(await post(A, '/bar/pay/pay', { orderId: id, method: CASH, amount: 38800, requestId: rid() }), `第 ${k + 1} 位付 388`))
  }
  assert.equal((await info(id)).status, 1, '收齐结清')
  const mac = await itemOf(id, p.mac)
  const gt = await itemOf(id, p.gt)
  const p0 = await perf()
  // 客人退麦卡伦：一笔只有 388，分四笔退
  ok(await refund(pays[0], 38800, { lines: lines([mac, 1]) }), '第一笔：勾麦卡伦 × 1，退 388')
  let m = await settleItem(id, mac)
  assert.deepEqual([m.refundableQty, m.refundable, m.cupRefunded], [1, 89200, 38800], '钱没退满：下一笔还能勾，值是剩下的 892')
  ok(await refund(pays[1], 38800, { lines: lines([mac, 1]) }), '第二笔接着勾麦卡伦，退 388')
  ok(await refund(pays[2], 38800, { lines: lines([mac, 1]) }), '第三笔接着勾，退 388')
  const r = await refund(pays[3], 11700, { lines: lines([mac, 1]) })
  failWith(r, REFUND_ITEMS_TOO_MUCH, '麦卡伦只剩 116')
  assert.equal(r.msg, '这几杯最多退 ¥116')
  ok(await refund(pays[3], 11600, { lines: lines([mac, 1]) }), '第四笔退剩下的 116')
  m = await settleItem(id, mac)
  assert.deepEqual([m.refundableQty, m.refundable], [0, 0], '麦卡伦退满了')
  const g = await settleItem(id, gt)
  assert.deepEqual([g.refundableQty, g.refundable], [4, 27200], '金汤力一分没动')
  // 四笔都只记在麦卡伦上、记阿杰
  const refunds = (await info(id)).refunds
  assert.equal(refunds.length, 4)
  for (const x of refunds) assert.deepEqual(refundRow(x.id).items.map((l) => [l[0], l[3]]), [[mac, jie.userId]], '记在麦卡伦、阿杰名下')
  // 业绩、提成：只扣阿杰的 1280 和麦卡伦的 30，小周一分不扣（原来后三笔只能按比例，小周被扣约 208 元业绩）
  const p1 = await perf()
  assert.deepEqual([perfOf(p1, jie).amount - perfOf(p0, jie).amount, perfOf(p1, zhou).amount - perfOf(p0, zhou).amount], [-128000, 0], '只扣阿杰的业绩')
  assert.deepEqual([perfOf(p1, jie).commission - perfOf(p0, jie).commission, perfOf(p1, zhou).commission - perfOf(p0, zhou).commission],
    [-3000, 0], '只扣回麦卡伦的 30')
  await sameEverywhere('分几笔退同一瓶之后')
})

test('⑧ 按杯退做成了、回包丢了：同一个编号原样重发，回的还是那一笔；按刷新后的数重新算的金额再发，报"操作编号重复了"，都不多退', async () => {
  // 两杯金汤力减 1 分：分到 135.99（单数），第一杯值 68.00，剩下那杯值 67.99
  const id = await open(zhou)
  await place(zhou, id, [[p.gt, 2]])
  ok(await post(A, '/bar/pay/discount', { orderId: id, discountRate: 100, reduceAmount: 1 }), '店主减 1 分')
  const paymentId = await payAll(id)
  const gt = await itemOf(id, p.gt)
  assert.deepEqual([(await settleItem(id, gt)).share, (await settleItem(id, gt)).refundableQty], [13599, 2])
  const requestId = rid()
  const send = (amount) => post(A, '/bar/pay/refund', { paymentId, amount, reason: '客人不满意', requestId, lines: lines([gt, 1]) })
  const first = ok(await send(6800), '按杯退一杯 68.00')
  // 回包丢了，店员再点一次：原样重发（商家端记着上一次的勾杯和金额，不按刷新后的数重算）
  assert.equal(ok(await send(6800), '原样重发'), first, '回的还是那一笔')
  // 刷新以后剩下那杯值 67.99：拿它、同一个编号再发，后端认出编号做过了、金额不一样，报错，不退第二次
  const s1 = await settleItem(id, gt)
  assert.deepEqual([s1.refundableQty, s1.refundable, s1.cupRefunded], [1, 6799, 6800])
  failWith(await send(6799), REQUEST_ID_REUSED, '金额变了')
  const i = await info(id)
  assert.deepEqual([i.refunds.length, i.refunded], [1, 6800], '只退了一次')
})
