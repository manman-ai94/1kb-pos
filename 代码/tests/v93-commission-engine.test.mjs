// 0.9.3 #11 #12 商品 + 支付方式双维度计提、有效业绩引擎（交接单 0.9.3 第 ④ 节第 1、2 条，第 ⑦ 项 4、5、6）：
// 1. 五种情况各一组精确断言，并用统一恒等式交叉校验：扣减 = max(0, P计 − M计)，有效 = min(P计, M计)，有效 = 计提 − 扣减。
// 2. 默认开关（会员本金、会员赠送不计提，别的计提）+ 全部商品计提：跟 0.6.4 一样（扣卡那一截不算，非扣卡的全算）。
// 3. 店主打开"会员本金"计提：扣卡的本金也算有效业绩，充值业绩照算（两头都算）；赠送那截仍不算。
// 4. 改开关、改商品"是否计提"只影响之后结清的单，以前结清的按结清那一刻冻结的算。
// 5. 会员卡本金 + 赠送混扣再退：先退赠送再退本金，有效业绩按退款后净值重算，全退归 0。
// 6. 老数据（结清记录上没冻结开关、没拆本金赠送）不报错、不漂移；两店隔离；非店主改支付方式开关被拒；写接口带 requestId。
// 7. #11 服务员点单业绩：计提 / 不计提金额、单品固定提成（送的、退的份数不计）。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, enableCreditSign, setModules, rid, sql } from './lib.mjs'

const WX = 1, CASH = 3
let ctx, A, B, jie, admin
const p = {}
const tables = []
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const put = (who, path, body) => call('PUT', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const sleep = (ms) => new Promise((r) => setTimeout(r, ms))
const table = () => { const t = tables.shift(); assert.ok(t, '桌台不够用了'); return t }
const rank = async () => ok(await get(A, '/bar/work/team-rank', { range: 'today' }), '销售业绩排行')
const rowOf = async (name) => (await rank()).staff.find((s) => s.name === name)
const DEFAULT = { wx: true, ali: true, cash: true, groupon: true, memberPrincipal: false, memberGift: false }
const rules = async (who = A) => {
  const r = ok(await get(who, '/bar/shop/pay-commission'), '看支付方式计提')
  return { wx: r.wx, ali: r.ali, cash: r.cash, groupon: r.groupon, memberPrincipal: r.memberPrincipal, memberGift: r.memberGift }
}
const saveRules = async (body) => ok(await post(A, '/bar/shop/pay-commission', { ...body, requestId: rid() }), '存支付方式计提')
let n = 0
const card = async (phone) => ok(await get(jie, '/bar/member/find', { phone }), '找卡')

/**
 * 一个新员工开一桌、点 items（[[商品, 份数]]），吧台先扣卡 cardAmt、再收现金 cashAmt 结清。回 { name, id, cardPay, cashPay, T }
 * 每一组用一个新员工，排行里他那一行就只有这一张单
 */
async function settleCase(items, { cardAmt = 0, cashAmt = 0, cardId } = {}) {
  const name = '员工' + (++n)
  const who = await addStaff(A, name, {})
  const t = table()
  const id = ok(await post(who, '/bar/order/open', { tableId: t.id, guests: 2, staffId: who.userId }), '开台')
  ok(await post(who, '/bar/order/place', { orderId: id, items: items.map(([productId, quantity]) => ({ productId, quantity })), requestId: rid() }), '点单')
  let cardPay = null, cashPay = null
  if (cardAmt > 0) {
    cardPay = ok(await post(jie, '/bar/member/pay', { orderId: id, cardId, amount: cardAmt, clearTable: cashAmt === 0, requestId: rid() }), '扣卡')
  }
  if (cashAmt > 0) {
    cashPay = ok(await post(jie, '/bar/pay/pay', { orderId: id, method: CASH, amount: cashAmt, clearTable: true, requestId: rid() }), '收现金')
  }
  const info = ok(await get(jie, '/bar/pay/info', { orderId: id }), '取账')
  assert.equal(info.status, 1, name + ' 这张单结清了')
  return { name, who, id, cardPay, cashPay, T: cardAmt + cashAmt }
}

/** 统一恒等式交叉校验：P计、P不、M不（不计提的方式收的） → 扣减、有效 */
function expectOf(P, Pn, Mn) {
  const T = P + Pn, Mc = T - Mn
  return { commissionableAmount: P, nonCommissionableAmount: Pn, deductAmount: Math.max(0, P - Mc), effectiveAmount: Math.min(P, Mc) }
}
function check(row, P, Pn, Mn, what) {
  const e = expectOf(P, Pn, Mn)
  assert.ok(row, what + '：排行里有这个人')
  assert.deepEqual({ commissionableAmount: row.commissionableAmount, nonCommissionableAmount: row.nonCommissionableAmount, deductAmount: row.deductAmount, effectiveAmount: row.effectiveAmount }, e, what)
  // 恒等式：有效 = 计提 − 扣减；扣减 = max(0, M不 − P不)
  assert.equal(row.effectiveAmount, row.commissionableAmount - row.deductAmount, what + '：有效 = 计提 − 扣减')
  assert.equal(row.deductAmount, Math.max(0, Mn - Pn), what + '：扣减 = max(0, M不 − P不)')
  // 业绩（看板、提成表上的那个数）就是有效业绩；比例提成 10%（这几样都没设固定金额）
  assert.equal(row.amount, row.effectiveAmount, what + '：实收业绩 = 有效业绩（没有充值）')
  assert.equal(row.effectiveCommission, Math.round(row.effectiveAmount / 10), what + '：提成 = 有效业绩 × 10%')
  assert.equal(row.topupAmount, 0)
}

before(async () => {
  ctx = await createShops(['A', 'B'], '计提引擎测试')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['member', 'perf'])
  await setModules(ctx.root, B, ['member', 'perf'])
  // 每一组用一个新员工：把 A 店的在职账号上限调到 40（平台的接口，跟 fix-b-account 一样）
  ok(await put(ctx.root, '/system/tenant/update', { id: A.tenantId, name: A.name, contactName: '自动测试', status: 0, packageId: A.packageId, expireTime: Date.now() + 7 * 24 * 3600 * 1000, accountCount: 40 }), '调账号上限')
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'K', start: 1, count: 40, seats: 4 }), '建桌台')
  ids.forEach((id, i) => tables.push({ id, no: 'K' + (i + 1) }))
  const cat = ok(await post(A, '/bar/category/create', { name: '酒水' }), '建分类')
  p.beer = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '精酿', price: 6000, requestId: rid() }), '建计提商品')
  p.cig = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '香烟', price: 4000, commissionable: false, requestId: rid() }), '建不计提商品')
  p.craft = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '特调', price: 3000 }), '建固定提成商品')
  jie = await addStaff(A, '吧台阿杰', { canShift: true, canRefund: true, canVoid: true, canGift: true })
  await enableCreditSign(A, jie)
  admin = await addStaff(A, '店长老王', { canAdmin: true, canSeeSales: true, canSeeBooks: true })
  ok(await post(A, '/bar/perf/rule-save', { rateBp: 1000, products: [{ productId: p.craft, amount: 500 }] }), '存提成规则：全店 10%，特调每份 5 元')
  // 大本金的卡（默认情况用），和"本金少、赠送多"的卡（本金赠送混扣用）
  ok(await post(jie, '/bar/member/topup', { phone: '13800009301', name: '大卡', principal: 1000000, gift: 0, payMethod: WX, requestId: rid() }), '充大卡')
  ok(await post(A, '/bar/member/topup', { phone: '13800009302', name: '赠卡', principal: 1000, gift: 10000, payMethod: WX, requestId: rid() }), '充赠卡')
  await sleep(2000)
})
after(async () => { await ctx.cleanup() })

test('商品"是否计提"：新增默认开、可关；读得回；只有管商品的人能改；不传不改', async () => {
  const list = ok(await get(A, '/bar/product/page', { pageNo: 1, pageSize: 50 }), '酒单').list
  assert.equal(list.find((x) => x.id === p.beer).commissionable, true, '不传默认计提')
  assert.equal(list.find((x) => x.id === p.cig).commissionable, false)
  const cig = ok(await get(A, '/bar/product/get', { id: p.cig }), '取香烟')
  // 普通店员改不了（商品管理权限）
  const denied = await put(jie, '/bar/product/update', { ...cig, commissionable: true })
  assert.notEqual(denied.code, 0, '没有后台管理的人改不了')
  // 店长（后台管理）改别的栏、不传是否计提：不变
  const { commissionable, ...rest } = cig
  ok(await put(admin, '/bar/product/update', { ...rest, name: '香烟' }), '店长改商品不传计提')
  assert.equal(ok(await get(A, '/bar/product/get', { id: p.cig }), '再取').commissionable, false, '不传不改')
})

test('支付方式计提开关：默认会员本金、会员赠送不计提；只有店主能改；两店隔离；六项都要给', async () => {
  assert.deepEqual(await rules(), DEFAULT, '没存过是默认')
  assert.deepEqual(await rules(jie), DEFAULT, '店员也看得到')
  const r1 = await post(admin, '/bar/shop/pay-commission', { ...DEFAULT, memberPrincipal: true, requestId: rid() })
  assert.notEqual(r1.code, 0, '店长（非店主）改不了')
  assert.notEqual((await post(jie, '/bar/shop/pay-commission', { ...DEFAULT, wx: false, requestId: rid() })).code, 0, '店员改不了')
  assert.deepEqual(await rules(), DEFAULT, '没被改掉')
  assert.equal((await post(A, '/bar/shop/pay-commission', { wx: true, requestId: rid() })).code, 1100050001, '少给几项报错')
  // 同一个 requestId 连点两次：结果一样（保存本身幂等）
  const req = rid()
  const s1 = ok(await post(A, '/bar/shop/pay-commission', { ...DEFAULT, groupon: false, requestId: req }), '店主存')
  const s2 = ok(await post(A, '/bar/shop/pay-commission', { ...DEFAULT, groupon: false, requestId: req }), '连点')
  assert.deepEqual(s1, s2)
  assert.equal((await rules()).groupon, false)
  assert.deepEqual(await rules(B), DEFAULT, 'B 店不受 A 店影响')
  await saveRules(DEFAULT)
  assert.deepEqual(await rules(), DEFAULT)
})

const cases = {}

test('五种情况（默认开关）：各一组精确断言，统一恒等式交叉校验；跟 0.6.4 口径一致', async () => {
  const big = await card('13800009301')
  // 情况 1：全商品不计提（P计 = 0）→ 有效 0
  cases.c1 = await settleCase([[p.cig, 2]], { cashAmt: 8000 })
  check(await rowOf(cases.c1.name), 0, 8000, 0, '情况 1 全商品不计提')
  // 情况 2：全商品计提，全是不计提的方式（会员卡）付 → 有效 0、扣减 = 全部
  cases.c2 = await settleCase([[p.beer, 1]], { cardAmt: 6000, cardId: big.id })
  check(await rowOf(cases.c2.name), 6000, 0, 6000, '情况 2 全方式不计提')
  // 情况 3：全商品计提，混合支付 → 有效 = M计（就是 0.6.4 的"只算非扣卡的那部分"）
  cases.c3 = await settleCase([[p.beer, 2]], { cardAmt: 5000, cashAmt: 7000, cardId: big.id })
  const r3 = await rowOf(cases.c3.name)
  check(r3, 12000, 0, 5000, '情况 3 全商品计提、混合支付')
  assert.equal(r3.amount, 7000, '跟 0.6.4 一样：只算现金那 70')
  // 情况 4：商品有计提有不计提，全是计提的方式付 → 有效 = P计
  cases.c4 = await settleCase([[p.beer, 1], [p.cig, 1]], { cashAmt: 10000 })
  check(await rowOf(cases.c4.name), 6000, 4000, 0, '情况 4 全方式计提')
  // 情况 5a：P不 > M不 → 有效 = P计，扣减 0
  cases.c5a = await settleCase([[p.beer, 1], [p.cig, 1]], { cardAmt: 3000, cashAmt: 7000, cardId: big.id })
  check(await rowOf(cases.c5a.name), 6000, 4000, 3000, '情况 5a')
  // 情况 5b：P不 < M不 → 有效 = M计，扣减 = M不 − P不
  cases.c5b = await settleCase([[p.beer, 1], [p.cig, 1]], { cardAmt: 7000, cashAmt: 3000, cardId: big.id })
  const r5b = await rowOf(cases.c5b.name)
  check(r5b, 6000, 4000, 7000, '情况 5b')
  assert.deepEqual([r5b.effectiveAmount, r5b.deductAmount], [3000, 3000])
  // 情况 5c：P不 = M不 → 有效 = P计，扣减 0
  cases.c5c = await settleCase([[p.beer, 1], [p.cig, 1]], { cardAmt: 4000, cashAmt: 6000, cardId: big.id })
  check(await rowOf(cases.c5c.name), 6000, 4000, 4000, '情况 5c')
  // 结清记录上冻结了当时的开关、不计提的方式收的钱、本金赠送
  const row = sql(`select pay_commission_json, pay_nocomm_amount, member_principal_paid, member_gift_paid, member_paid from bar_order_settle where order_id = ${cases.c5b.id} and type = 1`)[0].split('\t')
  assert.deepEqual(JSON.parse(row[0]), DEFAULT)
  assert.deepEqual(row.slice(1).map(Number), [7000, 7000, 0, 7000])
  // 看板 pulse 的每人业绩、提成表跟排行是同一个数
  const ps = ok(await get(A, '/bar/work/pulse', { range: 'today' }), '看板').staff
  const rk = await rank()
  for (const s of rk.staff.filter((x) => x.amount > 0)) {
    assert.equal(ps.find((x) => x.name === s.name).amount, s.amount, s.name + ' 跟看板一样')
  }
})

test('店主打开"会员本金"计提：之后结清的单扣卡本金也算（两头都算），以前的单不动；赠送那截仍不算；老数据不漂移', async () => {
  const before3 = await rowOf(cases.c3.name), before2 = await rowOf(cases.c2.name)
  await saveRules({ ...DEFAULT, memberPrincipal: true })
  // 改开关只影响之后结清的：以前的两张一分不动
  assert.deepEqual(await rowOf(cases.c3.name), before3, '情况 3 那张不动')
  assert.deepEqual(await rowOf(cases.c2.name), before2, '情况 2 那张不动')
  // 同样的付法，新结的一张：本金扣卡也算
  const big = await card('13800009301')
  const c = await settleCase([[p.beer, 2]], { cardAmt: 5000, cashAmt: 7000, cardId: big.id })
  check(await rowOf(c.name), 12000, 0, 0, '本金计提后：扣卡本金也算有效业绩')
  // 充值业绩照算（两头都算）：给这个人充一笔
  const who = c.who
  ok(await post(jie, '/bar/member/topup', { phone: '13800009309', name: '新卡', principal: 20000, gift: 0, payMethod: WX, staffId: who.userId, requestId: rid() }), '这个人名下充 200')
  const r = await rowOf(c.name)
  assert.deepEqual([r.amount, r.effectiveAmount, r.topupAmount], [32000, 12000, 20000], '有效 120 + 充值 200')
  assert.equal(r.topupCommission, 1000, '充值提成默认 5%')
  // 赠送那截仍不算：赠卡本金 10 元、赠送 100 元，扣 50 = 本金 10 + 赠送 40
  const gc = await card('13800009302')
  cases.gift = await settleCase([[p.beer, 2]], { cardAmt: 5000, cashAmt: 7000, cardId: gc.id })
  check(await rowOf(cases.gift.name), 12000, 0, 4000, '本金计提、赠送不计提')
  const fr = sql(`select member_principal_paid, member_gift_paid, pay_nocomm_amount from bar_order_settle where order_id = ${cases.gift.id} and type = 1`)[0].split('\t').map(Number)
  assert.deepEqual(fr, [1000, 4000, 4000], '结清记录拆好了本金、赠送')
  // 老数据兼容：把情况 3 那条结清记录改回 0.9.3 之前的样子（没冻结开关、没拆本金赠送）：按 0.6.4 口径算，跟原来一样
  sql(`update bar_order_settle set pay_commission_json = NULL, pay_nocomm_amount = NULL, member_principal_paid = 0, member_gift_paid = 0 where order_id = ${cases.c3.id}`)
  assert.deepEqual(await rowOf(cases.c3.name), before3, '老记录：不报错、不漂移（现在开关是本金计提，老记录仍按扣卡不计）')
})

test('会员卡本金 + 赠送混扣再退：按原扣本赠比例退回，有效业绩按退款后净值重算，全退归 0', async () => {
  // 上一条留下的开关：本金计提、赠送不计提。那张单：精酿 2 杯 120，扣卡 50（本金 10 + 赠送 40，1:4）+ 现金 70；有效 80
  const c = cases.gift
  // 1.5.0 #4 退回卡里 30：按 1:4 比例退回本金 6 + 赠送 24 → 不计提的钱剩 16，计提商品剩 90：有效 74
  ok(await post(jie, '/bar/pay/refund', { paymentId: c.cardPay, amount: 3000, reason: '退回卡里', prorate: true, requestId: rid() }), '退回卡里 30')
  let r = await rowOf(c.name)
  assert.deepEqual([r.commissionableAmount, r.deductAmount, r.effectiveAmount], [9000, 1600, 7400], '按比例退本金6+赠送24：不计提剩16，有效74')
  // 再退回卡里 20：累计目标差额补齐本金 4 + 赠送 16 → 不计提的钱归 0，计提商品剩 70：有效 70
  ok(await post(jie, '/bar/pay/refund', { paymentId: c.cardPay, amount: 2000, reason: '退回卡里', prorate: true, requestId: rid() }), '退回卡里 20')
  r = await rowOf(c.name)
  assert.deepEqual([r.commissionableAmount, r.deductAmount, r.effectiveAmount], [7000, 0, 7000], '卡款全退后不计提归 0，有效 70')
  assert.equal(r.effectiveCommission, 700)
  // 卡上的流水：1.5.0 #4 按比例两次退回 [600, 2400] 与 [400, 1600]，全退 0 尾差
  const txns = ok(await get(jie, '/bar/member/txns', { cardId: (await card('13800009302')).id }), '流水')
  const backs = txns.filter((t) => t.type === 3).map((t) => [t.principalDelta, t.giftDelta]).sort()
  assert.deepEqual(backs, [[400, 1600], [600, 2400]].sort())
  // 现金全退：有效归 0、提成归 0
  ok(await post(jie, '/bar/pay/refund', { paymentId: c.cashPay, amount: 7000, reason: '全退', prorate: true, requestId: rid() }), '退现金 70')
  r = await rowOf(c.name)
  assert.deepEqual([r.commissionableAmount, r.deductAmount, r.effectiveAmount, r.amount, r.effectiveCommission], [0, 0, 0, 0, 0], '全退归 0')
})

test('默认开关下：按杯退不计提的商品，有效业绩不动；按比例全退归 0', async () => {
  await saveRules(DEFAULT)
  const c = await settleCase([[p.beer, 1], [p.cig, 1]], { cashAmt: 10000 })
  const items = ok(await get(jie, '/bar/order/get', { id: c.id }), '取单').batches.flatMap((b) => b.items)
  const cigItem = items.find((i) => i.productId === p.cig).id
  ok(await post(jie, '/bar/pay/refund', { paymentId: c.cashPay, amount: 4000, reason: '退烟', requestId: rid(), lines: [{ itemId: cigItem, quantity: 1 }] }), '按杯退香烟')
  let r = await rowOf(c.name)
  assert.deepEqual([r.commissionableAmount, r.nonCommissionableAmount, r.effectiveAmount], [6000, 0, 6000], '退的是不计提的：有效不动')
  ok(await post(jie, '/bar/pay/refund', { paymentId: c.cashPay, amount: 6000, reason: '全退', prorate: true, requestId: rid() }), '再全退')
  r = await rowOf(c.name)
  assert.deepEqual([r.commissionableAmount, r.effectiveAmount, r.effectiveCommission], [0, 0, 0])
})

test('改商品"是否计提"只影响之后结清的单', async () => {
  const c = await settleCase([[p.cig, 1]], { cashAmt: 4000 })
  check(await rowOf(c.name), 0, 4000, 0, '结清时香烟不计提')
  const cig = ok(await get(A, '/bar/product/get', { id: p.cig }), '取香烟')
  ok(await put(A, '/bar/product/update', { ...cig, commissionable: true }), '店主把香烟改成计提')
  check(await rowOf(c.name), 0, 4000, 0, '已结清的那张按结清那一刻的算，不变')
  const c2 = await settleCase([[p.cig, 1]], { cashAmt: 4000 })
  check(await rowOf(c2.name), 4000, 0, 0, '之后结的按新的')
  ok(await put(A, '/bar/product/update', { ...cig, commissionable: false }), '改回去')
})

test('#11 服务员点单业绩：计提 / 不计提金额、单品固定提成（送的、退的份数不计；结清后改开关不动）', async () => {
  const who = await addStaff(A, '点单小李', {})
  const t = table()
  const id = ok(await post(who, '/bar/order/open', { tableId: t.id, guests: 2, staffId: who.userId }), '开台')
  ok(await post(who, '/bar/order/place', { orderId: id, items: [{ productId: p.craft, quantity: 3 }, { productId: p.beer, quantity: 1 }, { productId: p.cig, quantity: 1 }], requestId: rid() }), '点单')
  const items = ok(await get(jie, '/bar/order/get', { id }), '取单').batches.flatMap((b) => b.items)
  const craft = items.find((i) => i.productId === p.craft).id
  ok(await post(jie, '/bar/order/gift-item', { itemId: craft, quantity: 1, reason: '熟客' }), '送一杯特调')
  ok(await post(jie, '/bar/order/void-item', { itemId: craft, quantity: 1, reason: '点错了' }), '退一杯特调')
  const waiter = async () => ok(await get(A, '/bar/work/dashboard-cards', { range: 'today' }), '看板卡片').waiterOrderRank.find((w) => w.staffId === who.userId)
  let w = await waiter()
  assert.deepEqual([w.amount, w.commissionableAmount, w.nonCommissionableAmount, w.fixedCommission], [13000, 9000, 4000, 500],
    '特调收钱 1 份 30 + 精酿 60（计提）、香烟 40（不计提）；固定提成只算收钱的 1 份 × 5 元')
  assert.equal(w.amount, w.commissionableAmount + w.nonCommissionableAmount, '点单总额 = 计提 + 不计提')
  ok(await post(jie, '/bar/pay/pay', { orderId: id, method: CASH, amount: 13000, clearTable: true, requestId: rid() }), '结清')
  const cig = ok(await get(A, '/bar/product/get', { id: p.cig }), '取香烟')
  ok(await put(A, '/bar/product/update', { ...cig, commissionable: true }), '结清后把香烟改成计提')
  w = await waiter()
  assert.deepEqual([w.commissionableAmount, w.nonCommissionableAmount], [9000, 4000], '已结清的按结清那一刻抄下的')
  ok(await put(A, '/bar/product/update', { ...cig, commissionable: false }), '改回去')
  // 全退：份数全退掉，固定提成归 0
  const t2 = table()
  const id2 = ok(await post(who, '/bar/order/open', { tableId: t2.id, guests: 1, staffId: who.userId }), '再开一台')
  ok(await post(who, '/bar/order/place', { orderId: id2, items: [{ productId: p.craft, quantity: 1 }], requestId: rid() }), '点一杯特调')
  const it2 = ok(await get(jie, '/bar/order/get', { id: id2 }), '取单').batches.flatMap((b) => b.items)[0].id
  w = await waiter()
  assert.equal(w.fixedCommission, 1000)
  ok(await post(jie, '/bar/order/void-item', { itemId: it2, quantity: 1, reason: '不要了' }), '全退')
  w = await waiter()
  assert.equal(w.fixedCommission, 500, '全退的那杯不算')
})

test('两店隔离：A 店改的开关不影响 B 店结清；B 店看不到 A 店的单', async () => {
  await saveRules({ ...DEFAULT, cash: false })
  const bArea = ok(await post(B, '/bar/area/create', { name: '大厅' }), 'B 建区域')
  const [bt] = ok(await post(B, '/bar/table/batch-create', { areaId: bArea, prefix: 'B', start: 1, count: 1, seats: 4 }), 'B 建桌台')
  const bCat = ok(await post(B, '/bar/category/create', { name: '酒水' }), 'B 建分类')
  const bBeer = ok(await post(B, '/bar/product/create', { categoryId: bCat, name: '精酿', price: 6000 }), 'B 建商品')
  const bWho = await addStaff(B, 'B 店员', {})
  const id = ok(await post(bWho, '/bar/order/open', { tableId: bt, guests: 1, staffId: bWho.userId }), 'B 开台')
  ok(await post(bWho, '/bar/order/place', { orderId: id, items: [{ productId: bBeer, quantity: 1 }], requestId: rid() }), 'B 点单')
  ok(await post(B, '/bar/pay/pay', { orderId: id, method: CASH, amount: 6000, clearTable: true, requestId: rid() }), 'B 现金结清')
  const r = ok(await get(B, '/bar/work/team-rank', { range: 'today' }), 'B 排行').staff.find((s) => s.name === 'B 店员')
  assert.deepEqual([r.commissionableAmount, r.deductAmount, r.effectiveAmount], [6000, 0, 6000], 'B 店现金照常计提（A 店关了现金不影响 B）')
  assert.notEqual((await get(B, '/bar/order/get', { id: cases.c1.id })).code, 0, 'B 店取不到 A 店的单')
  // A 店：现金不计提后结的单，有效 0
  const c = await settleCase([[p.beer, 1]], { cashAmt: 6000 })
  check(await rowOf(c.name), 6000, 0, 6000, 'A 店现金不计提')
  await saveRules(DEFAULT)
})

test('签单没回款不计；回款那天按回款那一刻的开关、回款方式算（签单那天的开关不算数）', async () => {
  await saveRules(DEFAULT)
  const name = '员工签单'
  const who = await addStaff(A, name, {})
  const t = table()
  const id = ok(await post(who, '/bar/order/open', { tableId: t.id, guests: 2, staffId: who.userId }), '开台')
  ok(await post(who, '/bar/order/place', { orderId: id, items: [{ productId: p.beer, quantity: 1 }], requestId: rid() }), '点单')
  const tab = ok(await post(jie, '/bar/pay/credit-sign', { orderId: id, creditStaffUserId: jie.userId, requestId: rid() }), '签单')
  const beforeRepayRow = await rowOf(name)
  assert.deepEqual([beforeRepayRow?.amount || 0, beforeRepayRow?.salesAmount || 0, beforeRepayRow?.effectiveAmount || 0, beforeRepayRow?.orderCount || 0], [0, 0, 0, 0], '没回款：不计业绩与单数（仅可记订台数）')
  // 回款之前老板把现金改成不计提：回款按回款那一刻的开关冻结
  await saveRules({ ...DEFAULT, cash: false })
  const tabs = ok(await get(jie, '/bar/pay/credit-list'), '签单账本')
  const tabId = tabs.find((x) => x.orderId === id)?.id ?? tab
  ok(await post(jie, '/bar/pay/credit-repay', { id: tabId, method: CASH, requestId: rid() }), '现金回款')
  check(await rowOf(name), 6000, 0, 6000, '回款按现金（此刻不计提）算：有效 0')
  await saveRules(DEFAULT)
  check(await rowOf(name), 6000, 0, 6000, '回款结清以后再改开关：不动')
})
