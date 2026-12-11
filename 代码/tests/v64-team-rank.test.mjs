// 0.6.4 销售业绩排行（/bar/work/team-rank）和它背后的新口径（2026-12-11 老板定稿）：
// 1. 会员充值算业绩：只算本金（赠送的不算），算到业绩归属员工头上（staffId，不传就是经手人）；一笔充值算一笔；
//    提成 = 本金 × 规则里的充值提成比例（默认 5%）。撤回充值：业绩、笔数、提成都冲回原归属员工头上。
// 2. 会员卡扣卡消费不算业绩、不算提成（充卡时已经算过了）：明细里单出一条 member_spend。
//    一张单一部分扣卡、一部分别的方式收：业绩和提成按"非扣卡收到的 ÷ 总共收到的"算。退回卡里的退款不扣业绩。
// 3. 桌台内充卡并到同一个人、同一桌的那张单上；无桌散充归"吧台"，排在最后。
// 4. 订台数按预订上的负责员工数，退了定金的不算。
// 5. 排行的每个人、合计跟看板 pulse 的 staff 对得上，跟提成表（/bar/perf/board）也对得上。
// 7. 混付的单结清后退款（Gemini 0.6.4 验收的 P0）：每一行扣的业绩不超过它算数的那一份，非卡的钱全退完时每个人的业绩、提成正好归零。
// 8. 跨天撤回的充值自己单出一条负数，不并进今天同一桌的单；月度提成表导出有"充值业绩""充值提成"两列，横着加减对得上。
// 6. 要"看营业数"；没开通业绩和提成每个人那一栏是空的；两家店互相看不到、归属员工不能填别家店的人。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { inflateRawSync } from 'node:zlib'
import { call, createShops, addStaff, setModules, rid, sql, BASE } from './lib.mjs'

const WX = 1, CASH = 3, MEMBER = 5, DENIED = 1100007000, STAFF_INVALID = 1100032001
let ctx, A, B, jie, xi, wai, bStaff
const p = {}
const tables = []
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
// 表格文件（xlsx 就是一个 zip）里所有 xml 的文字连在一起，用来查表头。只认最普通的 zip（不分卷、不加密）
function xlsxText(buf) {
  const eocd = buf.lastIndexOf(Buffer.from([0x50, 0x4b, 0x05, 0x06]))
  assert.ok(eocd >= 0, '不是 zip 文件')
  const count = buf.readUInt16LE(eocd + 10)
  let p = buf.readUInt32LE(eocd + 16)
  let text = ''
  for (let i = 0; i < count; i++) {
    const method = buf.readUInt16LE(p + 10)
    const size = buf.readUInt32LE(p + 20)
    const nameLen = buf.readUInt16LE(p + 28)
    const extraLen = buf.readUInt16LE(p + 30)
    const commentLen = buf.readUInt16LE(p + 32)
    const local = buf.readUInt32LE(p + 42)
    const name = buf.subarray(p + 46, p + 46 + nameLen).toString('utf8')
    const start = local + 30 + buf.readUInt16LE(local + 26) + buf.readUInt16LE(local + 28)
    const data = buf.subarray(start, start + size)
    if (name.endsWith('.xml')) text += (method === 8 ? inflateRawSync(data) : data).toString('utf8')
    p += 46 + nameLen + extraLen + commentLen
  }
  return text
}
const sleep = (ms) => new Promise((r) => setTimeout(r, ms))
const table = () => { const t = tables.shift(); assert.ok(t, '桌台不够用了'); return t }
const NOBODY = { amount: 0, salesAmount: 0, orderCount: 0, topupAmount: 0, bookedTables: 0, bills: [] }
const rank = async (who = A) => ok(await get(who, '/bar/work/team-rank', { range: 'today' }), '销售业绩排行')
const of = (r, name) => r.staff.find((s) => s.name === name) || NOBODY
const pulse = async () => ok(await get(A, '/bar/work/pulse', { range: 'today' }), '看板')
const board = async (name) => ok(await get(A, '/bar/perf/board', { range: 'today' }), '提成排行').list.find((l) => l.name === name) || { amount: 0, commission: 0, orderCount: 0 }
const card = async (phone) => ok(await get(jie, '/bar/member/find', { phone }), '找卡')
const topup = (who, body) => post(who, '/bar/member/topup', { requestId: rid(), payMethod: WX, ...body })
const seat = async (n = 1, who = jie) => {
  const t = table(); const id = ok(await post(who, '/bar/order/open', { tableId: t.id, guests: 2 }), '开台')
  ok(await post(who, '/bar/order/place', { orderId: id, items: [{ productId: p.gt, quantity: n }], requestId: rid() }), '点单')
  return { t, id }
}
const cash = (id, amount) => post(jie, '/bar/pay/pay', { orderId: id, method: CASH, amount, clearTable: true, requestId: rid() })
const byCard = (id, cardId, amount) => post(jie, '/bar/member/pay', { orderId: id, cardId, amount, clearTable: true, requestId: rid() })
// 排行跟看板、提成表是同一个数
const sameEverywhere = async () => {
  const r = await rank()
  const ps = (await pulse()).staff || []
  assert.deepEqual(r.staff.filter((s) => s.amount > 0).map((s) => [s.name, s.amount, s.orderCount]), ps.map((s) => [s.name, s.amount, s.orderCount]), '每个人跟看板上的排行一样')
  assert.equal(r.totalAmount, ps.reduce((s, x) => s + x.amount, 0), '合计跟看板对得上')
  assert.equal(r.totalAmount, r.staff.reduce((s, x) => s + x.amount, 0))
  assert.equal(r.totalSales, r.staff.reduce((s, x) => s + x.salesAmount, 0))
  for (const s of r.staff) {
    const b = await board(s.name)
    assert.deepEqual([b.amount, b.orderCount], [s.amount, s.orderCount], s.name + ' 跟提成表上是同一个数')
  }
  return r
}

before(async () => {
  ctx = await createShops(['A', 'B'], '业绩排行测试')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['member', 'perf'])
  await setModules(ctx.root, B, ['member', 'perf'])
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'V', start: 1, count: 30, seats: 4 }), '建桌台')
  ids.forEach((id, i) => tables.push({ id, no: 'V' + (i + 1) }))
  const cat = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  p.gt = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建商品')
  p.ng = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '尼格罗尼', price: 6800 }), '建商品')
  jie = await addStaff(A, '阿杰', { canShift: true, canRefund: true, canVoid: true, canGift: true })
  xi = await addStaff(A, '林夕', {})
  wai = await addStaff(A, '外场小陈', {})
  bStaff = await addStaff(B, '别家的人', {})
  // 全店 10%；充值的提成比例不传，就是默认的 5%
  ok(await post(A, '/bar/perf/rule-save', { rateBp: 1000, products: [] }), '存提成规则')
  assert.equal(ok(await get(A, '/bar/perf/rule'), '看规则').topupRateBp, 500, '充值提成比例默认 5%')
  await sleep(2000)
})
after(async () => { await ctx.cleanup() })

test('充值本金算归属员工的业绩（指定的、默认经手人两种），赠送不算；提成按规则里的比例；无桌散充归"吧台"', async () => {
  const req = rid()
  const body = { phone: '13800138842', name: '陈总', principal: 120000, gift: 10000, staffId: xi.userId, requestId: req }
  const t1 = ok(await topup(jie, body), '阿杰经手、算林夕的：充 1200 送 100')
  assert.equal(ok(await topup(jie, body), '同一个编号再发'), t1, '只充一次')
  assert.notEqual((await topup(jie, { ...body, staffId: jie.userId })).code, 0, '同一个编号换了归属员工：编号用过了')
  assert.notEqual((await topup(jie, { ...body, tableNo: 'V1' })).code, 0, '同一个编号换了桌号：编号用过了')
  ok(await topup(jie, { phone: '13911225910', name: '周女士', principal: 80000 }), '不传归属员工：算经手人阿杰的')
  assert.equal((await topup(jie, { phone: '13911225910', principal: 10000, staffId: bStaff.userId })).code, STAFF_INVALID, '别家店的人不能当归属员工')
  assert.equal((await topup(jie, { phone: '13911225910', principal: 10000, staffId: 987654321 })).code, STAFF_INVALID, '不存在的人不行')
  const r = await sameEverywhere()
  const x = of(r, '林夕'), j = of(r, '阿杰')
  assert.deepEqual([x.amount, x.salesAmount, x.orderCount, x.topupAmount], [120000, 120000, 1, 120000], '林夕：只算本金 1200，赠送的 100 不算')
  assert.deepEqual([j.amount, j.salesAmount, j.orderCount, j.topupAmount], [80000, 80000, 1, 80000], '阿杰：默认算经手人')
  assert.deepEqual(r.staff.map((s) => s.name), ['林夕', '阿杰'], '业绩高的在前')
  assert.equal(x.bills.length, 1)
  const b = x.bills[0]
  assert.deepEqual([b.kind, b.orderId, b.tableNo, b.payText, b.amount, b.salesAmount, b.topupAmount, b.cardPaid, b.commission, b.selfOrder],
    ['topup', null, '吧台', '微信', 120000, 120000, 120000, 0, 6000, false])
  assert.deepEqual(b.items.map((i) => [i.name, i.quantity, i.amount, i.commission, i.topup, i.tag]), [['会员充卡（陈总 8842）', 1, 120000, 6000, true, '充卡']])
  const bx = await board('林夕')
  assert.deepEqual([bx.topupAmount, bx.topupCommission, bx.commission], [120000, 6000, 6000], '提成表上：充 1200 提 60')
  assert.equal((await board('阿杰')).commission, 4000, '充 800 提 40')
  // 流水上记着归谁
  const c = await card('13800138842')
  const txn = ok(await get(jie, '/bar/member/txns', { cardId: c.id }), '流水')[0]
  assert.deepEqual([txn.staffId, txn.staffName, txn.tableNo, txn.who], [xi.userId, '林夕', null, '阿杰'])
  // 归到林夕头上的，林夕自己的提成明细里有一行
  const mine = ok(await get(xi, '/bar/perf/mine-lines'), '林夕的提成明细')
  assert.deepEqual(mine.map((l) => [l.kind, l.name, l.amount, l.commission]), [['topup', '会员充卡（陈总 8842）', 120000, 6000]])
})

test('撤回充值：业绩、笔数、提成都冲回原归属员工头上，明细里不留', async () => {
  const before = of(await rank(), '林夕')
  const tx = ok(await topup(jie, { phone: '13688993301', name: '陆先生', principal: 30000, gift: 3000, staffId: xi.userId, tableNo: 'V9' }), '充 300 算林夕的')
  let x = of(await rank(), '林夕')
  assert.deepEqual([x.amount, x.orderCount, x.topupAmount], [before.amount + 30000, before.orderCount + 1, before.topupAmount + 30000])
  assert.equal(x.bills.find((b) => b.tableNo === 'V9').kind, 'topup', '桌台内充卡、这一桌没有他的消费单：自己一条，带桌号')
  assert.equal((await board('林夕')).commission, 6000 + 1500)
  ok(await post(jie, '/bar/member/topup-undo', { txnId: tx, reason: '充错了', requestId: rid() }), '撤回')
  const r = await sameEverywhere()
  x = of(r, '林夕')
  assert.deepEqual([x.amount, x.salesAmount, x.orderCount, x.topupAmount], [before.amount, before.salesAmount, before.orderCount, before.topupAmount], '冲回去了')
  assert.equal(x.bills.find((b) => b.tableNo === 'V9'), undefined, '充了又撤的不列')
  assert.equal((await board('林夕')).commission, 6000, '提成也冲回去了')
  assert.equal(of(r, '阿杰').amount, 80000, '冲的是原归属员工，不是动手撤的人')
  const c = await card('13688993301')
  const undo = ok(await get(jie, '/bar/member/txns', { cardId: c.id }), '流水').find((t) => t.type === 4)
  assert.deepEqual([undo.staffId, undo.tableNo], [xi.userId, 'V9'], '撤回那一条带着原来的归属员工和桌号')
})

test('扣卡消费不算业绩、不算提成、不算笔数：明细里单出一条 member_spend', async () => {
  const c = await card('13800138842')
  const before = await rank()
  const j0 = of(before, '阿杰'), b0 = await board('阿杰')
  const { t, id } = await seat(1)
  ok(await byCard(id, c.id, 6800), '扣卡 68')
  assert.equal((await pulse()).methods[String(MEMBER)] >= 6800, true, '钱照常记成会员卡那一路')
  const r = await sameEverywhere()
  const j = of(r, '阿杰')
  assert.deepEqual([j.amount, j.salesAmount, j.orderCount], [j0.amount, j0.salesAmount, j0.orderCount], '业绩、销售、笔数都没动')
  const b1 = await board('阿杰')
  assert.deepEqual([b1.amount, b1.commission], [b0.amount, b0.commission], '提成表上也没动')
  const spend = j.bills.filter((b) => b.orderId === id)
  assert.equal(spend.length, 1, '整张都是扣卡付的：只有扣卡那一条')
  assert.deepEqual([spend[0].kind, spend[0].tableNo, spend[0].payText, spend[0].amount, spend[0].salesAmount, spend[0].cardPaid, spend[0].commission, spend[0].note],
    ['member_spend', t.no, '会员卡扣款', 0, 0, 6800, 0, '会员卡消费不计业绩（充卡时已计）'])
  assert.deepEqual(spend[0].items.map((i) => [i.name, i.quantity, i.amount, i.cardPaid, i.commission]), [['金汤力', 1, 0, 6800, 0]])
  assert.equal(j.bills[j.bills.length - 1].tableNo, '吧台', '"吧台"那一条排在最后')
  // 我的提成明细：这杯酒在，业绩和提成是 0
  const mine = ok(await get(jie, '/bar/perf/mine-lines'), '阿杰的提成明细').filter((l) => l.kind === 'sale')
  assert.deepEqual(mine.map((l) => [l.name, l.amount, l.commission]), [['金汤力', 0, 0]])
})

test('一张单扣卡加现金：业绩和提成只算非扣卡的那部分；退回卡里的不扣业绩，退现金的照扣', async () => {
  const c = await card('13800138842')
  const j0 = of(await rank(), '阿杰'), b0 = await board('阿杰')
  // 3 杯 204：扣卡 50，现金 154
  const { t, id } = await seat(3)
  const cardPay = ok(await post(jie, '/bar/member/pay', { orderId: id, cardId: c.id, amount: 5000, requestId: rid() }), '扣卡 50')
  const cashPay = ok(await cash(id, 15400), '现金收 154')
  let r = await sameEverywhere()
  let j = of(r, '阿杰')
  assert.deepEqual([j.amount, j.salesAmount, j.orderCount], [j0.amount + 15400, j0.salesAmount + 15400, j0.orderCount + 1], '只算现金的 154')
  const b1 = await board('阿杰')
  assert.deepEqual([b1.amount - b0.amount, b1.commission - b0.commission], [15400, 1540], '提成只按 154 算 10%')
  const mine = j.bills.filter((b) => b.orderId === id)
  assert.deepEqual(mine.map((b) => [b.kind, b.tableNo, b.payText, b.amount, b.salesAmount, b.cardPaid, b.commission]).sort(),
    [['member_spend', t.no, '会员卡扣款', 0, 0, 5000, 0], ['order', t.no, '现金', 15400, 15400, 0, 1540]].sort())
  const order = mine.find((b) => b.kind === 'order')
  assert.deepEqual(order.items.map((i) => [i.name, i.quantity, i.amount, i.commission]), [['金汤力', 3, 15400, 1540]])
  assert.equal(order.note, '另有会员卡扣款 ¥50 不计业绩')
  // 结清之后把扣卡的那 50 退回卡里：业绩不动
  ok(await post(jie, '/bar/pay/refund', { paymentId: cardPay, amount: 5000, reason: '退回卡里', prorate: true, requestId: rid() }), '退回卡里 50')
  r = await sameEverywhere()
  assert.equal(of(r, '阿杰').amount, j0.amount + 15400, '退回卡里的不扣业绩')
  assert.equal((await board('阿杰')).commission, b1.commission, '也不扣提成')
  // 再退现金 54：业绩、提成照扣
  ok(await post(jie, '/bar/pay/refund', { paymentId: cashPay, amount: 5400, reason: '补偿', prorate: true, requestId: rid() }), '退现金 54')
  r = await sameEverywhere()
  j = of(r, '阿杰')
  assert.equal(j.amount, j0.amount + 10000, '退现金的照扣')
  assert.equal((await board('阿杰')).commission, b0.commission + 1000, '提成跟着扣回 5.4')
  const after = j.bills.find((b) => b.orderId === id && b.kind === 'order')
  assert.deepEqual([after.amount, after.commission], [10000, 1000], '明细那一条也减了')
  assert.ok(after.note.includes('退款 −¥54'), after.note)
})

test('桌台内充卡并到那一桌的单上；送的酒算进销售业绩', async () => {
  const j0 = of(await rank(), '阿杰'), b0 = await board('阿杰')
  const { t, id } = await seat(2)
  ok(await topup(jie, { phone: '13911225910', principal: 50000, tableNo: t.no }), '在这一桌充 500')
  // 结账以前：这一桌还没有结清的单，充卡自己一条、带桌号
  let j = of(await rank(), '阿杰')
  assert.deepEqual(j.bills.filter((b) => b.tableNo === t.no).map((b) => [b.kind, b.amount]), [['topup', 50000]])
  // 送 1 杯，剩 1 杯收现金 68
  const itemId = ok(await get(jie, '/bar/order/get', { id }), '取订单').batches[0].items[0].id
  ok(await post(jie, '/bar/order/gift-item', { itemId, quantity: 1, reason: '熟客' }), '送 1 杯')
  ok(await cash(id, 6800), '现金收 68')
  const r = await sameEverywhere()
  j = of(r, '阿杰')
  assert.deepEqual([j.amount - j0.amount, j.salesAmount - j0.salesAmount, j.orderCount - j0.orderCount, j.topupAmount - j0.topupAmount],
    [56800, 63600, 2, 50000], '实收 500 + 68；销售 500 + 68 + 送的 68；充值一笔、结清一单')
  const mine = j.bills.filter((b) => b.tableNo === t.no)
  assert.equal(mine.length, 1, '充卡并到这一桌的单上了')
  const b = mine[0]
  assert.deepEqual([b.kind, b.orderId, b.payText, b.amount, b.salesAmount, b.topupAmount, b.commission], ['order', id, '现金', 56800, 63600, 50000, 2500 + 680])
  assert.equal(b.note, '含本桌充卡 ¥500 · 赠酒 −¥68')
  assert.deepEqual(b.items.map((i) => [i.name, i.quantity, i.amount, i.salesAmount, i.commission, i.topup, i.tag]), [
    ['会员充卡（周女士 5910）', 1, 50000, 50000, 2500, true, '充卡'],
    ['金汤力', 1, 6800, 6800, 680, false, ''],
    ['金汤力', 1, 0, 6800, 0, false, '赠']
  ], '充卡那一行排最前')
  assert.equal((await board('阿杰')).commission - b0.commission, 3180)
})

test('订台数：按预订上的负责员工数，退了定金的不算', async () => {
  const t1 = table(), t2 = table(), t3 = table()
  const reserve = (t, extra) => post(jie, '/bar/reserve/create', { tableId: t.id, name: '陈小姐', guests: 4, arriveTime: '23:30', deposit: 0, requestId: rid(), ...extra })
  ok(await reserve(t1, { staffId: xi.userId }), '林夕订一桌')
  const gone = ok(await reserve(t2, { staffId: xi.userId }), '林夕再订一桌')
  ok(await reserve(t3, { staffId: wai.userId }), '外场小陈订一桌')
  let r = await rank()
  assert.deepEqual([r.bookedTables, of(r, '林夕').bookedTables, of(r, '外场小陈').bookedTables, of(r, '阿杰').bookedTables], [3, 2, 1, 0])
  assert.deepEqual([of(r, '外场小陈').amount, of(r, '外场小陈').bills.length], [0, 0], '只订了台、没业绩的人也列出来')
  ok(await post(jie, '/bar/reserve/cancel', { id: gone, forfeit: false }), '退定金释台')
  r = await sameEverywhere()
  assert.deepEqual([r.bookedTables, of(r, '林夕').bookedTables], [2, 1], '退了的不算')
})

test('要看营业数；看不了账的人看不到提成；没开通业绩和提成每个人那一栏是空的；日期范围跟看板一样', async () => {
  assert.equal((await get(wai, '/bar/work/team-rank', { range: 'today' })).code, DENIED, '外场没有"看营业数"')
  const seer = await addStaff(A, '店长', { canSeeSales: true })
  const seen = await rank(seer)
  assert.equal(seen.totalAmount, (await rank()).totalAmount, '能看营业数就看得到业绩')
  assert.ok(seen.staff.every((s) => s.bills.every((b) => b.commission === null && b.items.every((i) => i.commission === null))), '没有"看账和提成"：提成是空')
  const r = await rank()
  const pl = await pulse()
  assert.deepEqual([r.from, r.to], [pl.from, pl.to])
  const week = ok(await get(A, '/bar/work/team-rank', { range: 'week' }), '本周')
  const pw = ok(await get(A, '/bar/work/pulse', { range: 'week' }), '看板本周')
  assert.deepEqual([week.from, week.to, week.totalAmount], [pw.from, pw.to, pw.staff.reduce((s, x) => s + x.amount, 0)])
  const yesterday = ok(await get(A, '/bar/work/team-rank', { range: 'yesterday' }), '昨日')
  assert.deepEqual([yesterday.totalAmount, yesterday.staff.length], [0, 0], '昨天还没有这家店')
  assert.notEqual((await get(A, '/bar/work/team-rank', { range: 'today', date: 'x' })).code, 0, '日期写错')
  await setModules(ctx.root, A, ['perf'], false)
  const off = await rank()
  assert.deepEqual([off.staff, off.totalAmount, off.totalSales, off.bookedTables], [[], 0, 0, r.bookedTables], '没开通：每个人那一栏是空的，订台数照给')
  await setModules(ctx.root, A, ['perf'])
})

test('两家店互相看不到', async () => {
  const b = await rank(B)
  assert.deepEqual([b.staff, b.totalAmount, b.totalSales, b.bookedTables], [[], 0, 0, 0], 'B 店什么都没有')
  // B 店自己充一笔，A 店的数不动
  const a0 = await rank()
  ok(await post(bStaff, '/bar/member/topup', { phone: '13800138842', name: '陈总', principal: 20000, payMethod: WX, requestId: rid() }), 'B 店充 200')
  assert.deepEqual((await rank(B)).staff.map((s) => [s.name, s.amount]), [['别家的人', 20000]])
  const a1 = await rank()
  assert.deepEqual([a1.totalAmount, a1.totalSales, a1.staff.length], [a0.totalAmount, a0.totalSales, a0.staff.length], 'A 店的数没动')
  assert.equal((await post(bStaff, '/bar/member/topup', { phone: '13800138842', principal: 10000, payMethod: WX, staffId: jie.userId, requestId: rid() })).code, STAFF_INVALID, 'B 店不能把业绩归到 A 店的人头上')
})

// ========== Gemini 0.6.4 验收提的几条 ==========

// 一张两样酒的单（各 68），会员卡扣 68、现金收 68。first、second 是各点一样的两个人（可以是同一个人）
const mixed = async (first, second) => {
  const c = await card('13800138842')
  const t = table()
  const id = ok(await post(first, '/bar/order/open', { tableId: t.id, guests: 2 }), '开台')
  ok(await post(first, '/bar/order/place', { orderId: id, items: [{ productId: p.gt, quantity: 1 }], requestId: rid() }), '点金汤力')
  ok(await post(second, '/bar/order/place', { orderId: id, items: [{ productId: p.ng, quantity: 1 }], requestId: rid() }), '点尼格罗尼')
  const cardPay = ok(await post(jie, '/bar/member/pay', { orderId: id, cardId: c.id, amount: 6800, requestId: rid() }), '扣卡 68')
  const cashPay = ok(await cash(id, 6800), '现金收 68')
  const gtItem = ok(await get(jie, '/bar/order/get', { id }), '取订单').batches.flatMap((b) => b.items).find((i) => i.productName === '金汤力').id
  return { t, id, cardPay, cashPay, gtItem }
}

test('P0 混付的单按杯退现金：一个人点的两样，现金全退完，业绩和提成正好归零（不留另一行的提成）', async () => {
  const j0 = of(await rank(), '阿杰'), b0 = await board('阿杰')
  const o = await mixed(jie, jie)
  let r = await sameEverywhere()
  assert.equal(of(r, '阿杰').amount, j0.amount + 6800, '两样各算一半：34 + 34')
  assert.equal((await board('阿杰')).commission, b0.commission + 680)
  // 按杯退金汤力：从现金那一笔退 68（这一杯分到 68，其中算数的只有 34）
  ok(await post(jie, '/bar/pay/refund', { paymentId: o.cashPay, amount: 6800, reason: '不好喝', requestId: rid(), lines: [{ itemId: o.gtItem, quantity: 1 }] }), '按杯退现金 68')
  r = await sameEverywhere()
  const j = of(r, '阿杰'), b1 = await board('阿杰')
  assert.equal(j.amount, j0.amount, '现金全退完：这张单的业绩归零')
  assert.deepEqual([b1.amount, b1.commission], [b0.amount, b0.commission], '提成也正好全扣回，另一行的 3.4 不留')
  const bill = j.bills.find((x) => x.orderId === o.id && x.kind === 'order')
  assert.deepEqual([bill.amount, bill.commission], [0, 0])
  assert.deepEqual(bill.items.map((i) => [i.name, i.amount, i.commission]).sort(), [['尼格罗尼', 0, 0], ['金汤力', 0, 0]], '每一行都扣到 0，没有哪一行是负的')
  const mine = ok(await get(jie, '/bar/perf/mine'), '阿杰的业绩').today
  assert.deepEqual([mine.amount, mine.commission], [b1.amount, b1.commission])
})

test('P0 两个人点的混付单：先按杯把卡退回去、再按比例退现金，两个人的业绩和提成都归零（没有一个负一个正）', async () => {
  const before = await rank()
  const j0 = of(before, '阿杰'), x0 = of(before, '林夕')
  const bj0 = await board('阿杰'), bx0 = await board('林夕')
  const o = await mixed(jie, xi)
  let r = await sameEverywhere()
  assert.deepEqual([of(r, '阿杰').amount - j0.amount, of(r, '林夕').amount - x0.amount], [3400, 3400], '各算一半')
  assert.deepEqual([(await board('阿杰')).commission - bj0.commission, (await board('林夕')).commission - bx0.commission], [340, 340])
  // 先按杯退阿杰那杯金汤力，退的是扣卡的那一笔：退回卡里，不动业绩
  ok(await post(jie, '/bar/pay/refund', { paymentId: o.cardPay, amount: 6800, reason: '不好喝', requestId: rid(), lines: [{ itemId: o.gtItem, quantity: 1 }] }), '按杯退回卡里 68')
  r = await sameEverywhere()
  assert.deepEqual([of(r, '阿杰').amount - j0.amount, of(r, '林夕').amount - x0.amount], [3400, 3400], '退回卡里的不动业绩')
  // 再按比例退现金 68：按两个人各自还剩的业绩摊，不是全压在林夕头上
  ok(await post(jie, '/bar/pay/refund', { paymentId: o.cashPay, amount: 6800, reason: '全退', requestId: rid(), prorate: true }), '按比例退现金 68')
  r = await sameEverywhere()
  assert.deepEqual([of(r, '阿杰').amount, of(r, '林夕').amount], [j0.amount, x0.amount], '两个人的业绩都归零')
  const bj = await board('阿杰'), bx = await board('林夕')
  assert.deepEqual([bj.amount, bj.commission, bx.amount, bx.commission], [bj0.amount, bj0.commission, bx0.amount, bx0.commission], '提成也都归零')
  for (const name of ['阿杰', '林夕']) {
    const bill = of(r, name).bills.find((x) => x.orderId === o.id && x.kind === 'order')
    assert.deepEqual([bill.amount, bill.commission, bill.items.map((i) => i.amount)], [0, 0, [0]], name + ' 那一条是 0，不是负的')
  }
})

test('P1-3 跨天撤回的充值：自己单出一条负数，不并进今天同一桌的消费单', async () => {
  const t = table()
  const tx = ok(await topup(jie, { phone: '13577778888', name: '郑总', principal: 100000, tableNo: t.no }), '在这一桌充 1000')
  // 把这一笔充值挪到昨天（只改测试自己建的店）
  sql(`update bar_member_txn set biz_date = date_sub(biz_date, interval 1 day) where id = ${Number(tx)} and tenant_id = ${Number(A.tenantId)}`)
  const j0 = of(await rank(), '阿杰'), b0 = await board('阿杰')
  // 今天同一桌来了别的客人，阿杰点单、收现金
  const id = ok(await post(jie, '/bar/order/open', { tableId: t.id, guests: 2 }), '开台')
  ok(await post(jie, '/bar/order/place', { orderId: id, items: [{ productId: p.gt, quantity: 1 }], requestId: rid() }), '点单')
  ok(await cash(id, 6800), '现金收 68')
  ok(await post(jie, '/bar/member/topup-undo', { txnId: tx, reason: '昨天充错了', requestId: rid() }), '今天撤回昨天的充值')
  const r = await sameEverywhere()
  const j = of(r, '阿杰')
  assert.deepEqual([j.amount - j0.amount, j.topupAmount - j0.topupAmount, j.orderCount - j0.orderCount], [6800 - 100000, -100000, 0], '撤回的冲减算在今天：结清一单、撤回减一笔')
  assert.equal((await board('阿杰')).commission - b0.commission, 680 - 5000)
  const mine = j.bills.filter((b) => b.tableNo === t.no)
  assert.deepEqual(mine.map((b) => [b.kind, b.orderId, b.amount, b.salesAmount, b.topupAmount, b.commission, b.note]).sort(),
    [['order', id, 6800, 6800, 0, 680, ''], ['topup', null, -100000, -100000, -100000, -5000, '']].sort(), '消费单上没有被塞进撤回的充卡')
  const undo = mine.find((b) => b.kind === 'topup')
  assert.deepEqual(undo.items.map((i) => [i.name, i.quantity, i.amount, i.commission, i.topup]), [['撤回充卡（郑总 8888）', 1, -100000, -5000, true]])
  const y = ok(await get(A, '/bar/work/team-rank', { range: 'yesterday' }), '昨日')
  assert.deepEqual(y.staff.map((s) => [s.name, s.amount, s.topupAmount]), [['阿杰', 100000, 100000]], '昨天那一笔充值还算在昨天')
})

test('P1-2 月度提成表：横着加减对得上，导出有"充值业绩""充值提成"两列；收款方式叫"团购券"', async () => {
  const m = ok(await get(A, '/bar/perf/month'), '月度提成表')
  assert.ok(m.total.topupAmount !== 0 && m.total.topupCommission !== 0, '这个月有充值')
  for (const l of [...m.list, m.total]) {
    assert.equal(l.grossAmount - l.refundAmount - l.reopenAmount + l.topupAmount, l.amount, (l.name || '合计') + '：业绩的算式')
    assert.equal(l.rateCommission + l.fixedCommission + l.setCommission - l.clawback - l.reopenCommission + l.topupCommission, l.commission, (l.name || '合计') + '：提成的算式')
  }
  const res = await fetch(BASE + '/bar/perf/month-export', { headers: { Authorization: 'Bearer ' + A.token, 'tenant-id': String(A.tenantId) } })
  assert.equal(res.status, 200)
  const text = xlsxText(Buffer.from(await res.arrayBuffer()))
  const at = (w) => { const i = text.indexOf(w); assert.ok(i >= 0, `表格里没有"${w}"`); return i }
  assert.ok(at('反结账冲回的业绩') < at('充值业绩') && at('充值业绩') < at('按比例的提成'), '充值业绩在几样业绩后面、"业绩"前面')
  assert.ok(at('反结账冲回的提成') < at('充值提成') && at('充值提成') < at('备注'), '充值提成在几样提成后面、"提成"前面')
  const yuan = (fen) => (fen / 100).toFixed(2).replace(/\.?0+$/, '')
  assert.ok(text.includes(yuan(m.total.topupAmount)), '合计行有充值业绩 ' + yuan(m.total.topupAmount))
  // 团购券付的单：收款方式写"团购券"，不写"团购核销"
  const voucher = ok(await post(A, '/bar/groupon/create', { platform: 1, type: 2, name: '68 代 68', price: 6800, face: 6800 }), '建代金券')
  const { id } = await seat(1)
  ok(await post(A, '/bar/pay/groupon', { orderId: id, type: 2, grouponId: voucher, count: 1, clearTable: true, requestId: rid() }), '记一张代金券')
  const bill = (await rank()).staff.flatMap((s) => s.bills).find((b) => b.orderId === id)
  assert.equal(bill.payText, '团购券')
})
