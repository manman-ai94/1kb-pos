// 整改 C3：收团购券、退券、交班单。
// 重点是钱：一张单分两部分收（套餐部分只收它自己的套餐券；现金、收款码、代金券、手填只收单点部分）；一张券记一笔；
// 代金券抵多少跟着单子走；同一家店同一个券码没退之前记不了第二次；只能整张退，结清的照结清后退款；交班单按平台列净数。
// 每一步都核对（check）：应收 = 合计 − 优惠 − 团购优惠；还差 = 套餐待收 + 单点还差；套餐券、代金券两个数跟收款对得上。
// 要等建团购项目（C1）、点套餐和退套餐（C2）做好才跑得通。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, addGroupon, payGroupon, setModules, sql, rid, currentShiftId, bizToday, addDays, setShiftBizDate, setSettleBizDate, wipe } from './lib.mjs'

// 错误码（后端 ErrorCodeConstants）
const REOPEN_HAS_REFUND = 1100004017
const PAY_DISCOUNT_LOCKED = 1100005000
const PAY_AMOUNT_TOO_MUCH = 1100005003
const PAY_OVERPAID = 1100005010
const ADJUST_ITEM_NOT_EXISTS = 1100006000
const ADJUST_OVERPAID = 1100006002
const REFUND_AMOUNT_INVALID = 1100006005
const PERM_DENIED = 1100007000
const REQUEST_ID_REUSED = 1100017001
const GROUPON_NOT_EXISTS = 1100030000
const GROUPON_INVALID = 1100030001
const GROUPON_DISABLED = 1100030004
const GROUPON_VOID_RECORDED = 1100030012
const GROUPON_NO_DISCOUNT = 1100030013
const GROUPON_USE_PANEL = 1100030020
const GROUPON_SET_FULL = 1100030021
const GROUPON_SET_OVER = 1100030022
const GROUPON_SET_PENDING = 1100030023
const GROUPON_PAY_OVER_NORMAL = 1100030024
const GROUPON_VOUCHER_SHORT = 1100030025
const GROUPON_VOUCHER_UNCOVERED = 1100030026
const GROUPON_NORMAL_OVERPAID = 1100030027
const GROUPON_CODE_USED = 1100030028
const GROUPON_CODE_DUP = 1100030029
const GROUPON_REFUND_WHOLE = 1100030030
const GROUPON_VOUCHER_FEW = 1100030031
// 收款方式、平台、团购券的记法
const WECHAT = 1, CASH = 3, GROUPON = 4
const MEITUAN = 1, DOUYIN = 2
const SET = 1, VOUCHER = 2, MANUAL = 3

let ctx, A, B, S, L, R, zhou, jie, sx
let a, b, s, l, r // 每家店的桌台、酒、团购项目

const ok = (res, what) => { assert.equal(res.code, 0, `${what}失败：${res.code} ${res.msg}`); return res.data }
const fail = (res, what) => assert.notEqual(res.code, 0, what)
const failWith = (res, code, what) => assert.equal(res.code, code, `${what}：应该报 ${code}，实际是 ${res.code} ${res.msg}`)
const post = (who, path, body) => call('POST', path, { ...who, body })
const put = (who, path, body) => call('PUT', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const sum = (list, f) => list.reduce((n, x) => n + f(x), 0)
const nil = (v) => v ?? null

const info = async (who, orderId) => ok(await get(who, '/bar/pay/info', { orderId }), '取账')
const detail = async (who, id) => ok(await get(who, '/bar/order/get', { id }), '取订单')
// 单上一样单点的酒（还有要收钱的份数的那一行）
const itemNamed = async (who, orderId, name) => (await detail(who, orderId)).batches.flatMap((x) => x.items)
  .find((x) => x.kind === 0 && x.productName === name && x.quantity - x.voidQuantity - x.giftQuantity > 0)
// 结账页上的一行团购套餐
const setLine = (i, name = '双人特调') => i.sets.find((x) => x.name === name)
const coupons = (i) => i.payments.filter((x) => x.method === GROUPON)

// 开一张桌、点好东西，返回订单编号。items 里一样是 [酒的编号, 份数]，或者 { set: 团购项目编号, quantity, picks }
const order = async (who, shop, items) => {
  const id = ok(await post(who, '/bar/order/open', { tableId: shop.tables[shop.next++], guests: 2, staffId: who.userId }), '开台')
  const list = items.map((x) => (Array.isArray(x) ? { productId: x[0], quantity: x[1] } : { grouponId: x.set, quantity: x.quantity || 1, picks: x.picks }))
  ok(await post(who, '/bar/order/place', { orderId: id, items: list }), '点单')
  return id
}
const setCoupon = (who, orderId, itemId, count = 1, extra = {}) => payGroupon(who, { orderId, type: SET, itemId, count, ...extra })
const voucher = (who, orderId, grouponId, count = 1, extra = {}) => payGroupon(who, { orderId, type: VOUCHER, grouponId, count, ...extra })
const manual = (who, orderId, platform, amount, count = 1, extra = {}) => payGroupon(who, { orderId, type: MANUAL, platform, amount, count, ...extra })
const pay = (who, orderId, method, amount) => post(who, '/bar/pay/pay', { orderId, method, amount, requestId: rid() })
const refund = (who, paymentId, amount, reason = '客人不要了') => post(who, '/bar/pay/refund', { paymentId, amount, reason, requestId: rid() })
const voidItem = (who, itemId, quantity, reason = '点错了') => post(who, '/bar/order/void-item', { itemId, quantity, reason })
// 整改 D：/discount 只管打折、减免，抹零单独走 /wipe（lib.mjs 的 wipe）
const discount = (who, orderId, discountRate = 100, reduceAmount = 0) => post(who, '/bar/pay/discount', { orderId, discountRate, reduceAmount })
const settle = (who, orderId) => post(who, '/bar/pay/settle', { orderId })
const reopen = (who, orderId) => post(who, '/bar/order/reopen', { orderId })

// 单点应收（跟后端 BarPayService.normalPayable 一样算：单点部分打折、减免、预设优惠让的、抹零）
const normalAfter = (i) => {
  const n = i.total - i.grouponAmount
  const after = Math.max(0, Math.floor((n * i.discountRate + 50) / 100) - i.reduceAmount - (i.promoOff || 0))
  return i.wipeZero ? after - (after % 100) : after
}

// ⑮ 每一步都核对
const check = (i, what = '') => {
  const received = i.payments.filter((x) => x.status === 1)
  const refunded = sum(i.refunds, (x) => x.amount)
  assert.equal(i.refunded, refunded, what + '退回去的 = 每一笔退款之和')
  assert.equal(i.paid, sum(received, (x) => x.amount) - refunded, what + '已收 = 收到的 − 退掉的')
  assert.equal(i.payable, i.total - i.discount - i.grouponOff, what + '应收 = 合计 − 优惠 − 团购优惠')
  for (const x of received) assert.ok(x.refundedAmount <= x.amount, what + '一笔不能退得比收的多')
  for (const x of coupons(i)) {
    assert.equal(x.couponActive === 1, x.refundedAmount === 0, what + '还有效的券一分没退过，退了的不再有效')
  }
  if (i.status !== 0) {
    assert.deepEqual([i.remaining, i.setDue, i.normalDue], [0, 0, 0], what + '结清的单不再有还差')
    return
  }
  const nw = normalAfter(i)
  assert.equal(i.discount, i.total - i.grouponAmount - nw, what + '优惠只算单点部分的打折、减免、抹零')
  assert.equal(i.payable, nw + i.grouponAmount - i.grouponOff, what + '应收 = 单点应收 + 套餐部分 − 团购优惠')
  assert.equal(i.remaining, i.payable - i.paid, what + '还差 = 应收 − 已收')
  assert.equal(i.remaining, i.setDue + i.normalDue, what + '还差 = 套餐待收 + 单点还差')
  assert.equal(i.grouponAmount, sum(i.sets, (x) => x.unitPrice * x.liveQty), what + '套餐部分 = 没退的套餐之和')
  const active = coupons(i).filter((x) => x.couponActive === 1)
  const sets = active.filter((x) => x.grouponType === SET)
  const vouchers = active.filter((x) => x.grouponType === VOUCHER)
  assert.equal(i.grouponPaid, sum(sets, (x) => x.amount), what + '套餐券收了多少 = 还有效的套餐券之和')
  assert.equal(i.setDue, i.grouponAmount - i.grouponPaid, what + '套餐待收 = 套餐部分 − 套餐券收的')
  assert.ok(i.setDue >= 0, what + '套餐待收不会是负数')
  assert.equal(i.grouponOff, sum(vouchers, (x) => x.couponOffset - x.amount), what + '团购优惠 = 还有效的代金券（抵 − 售价）之和')
  for (const v of vouchers) assert.ok(v.amount <= v.couponOffset && v.couponOffset <= v.couponFace, what + '代金券抵的在售价和券面之间')
  for (const line of i.sets) {
    assert.equal(line.couponCount, sets.filter((x) => x.grouponItemId === line.itemId).length, what + '每一行套餐收了几张对得上')
    assert.ok(line.couponCount <= line.liveQty, what + '收的券不比没退的份数多')
  }
}

// 一家店：一排桌、几样酒、一个美团套餐"双人特调"（金汤力 + 莫吉托 + 盐烤坚果，团购价 99）、一个美团代金券"58 代 100"
const setup = async (shop, count) => {
  const areaId = ok(await post(shop, '/bar/area/create', { name: '大厅' }), '建区域')
  const tables = ok(await post(shop, '/bar/table/batch-create', { areaId, prefix: 'A', start: 1, count, seats: 4 }), '建桌台')
  const cat = ok(await post(shop, '/bar/category/create', { name: '酒水' }), '建分类')
  const mk = async (name, price) => ok(await post(shop, '/bar/product/create', { categoryId: cat, name, price }), '建' + name)
  const p = {
    gt: await mk('金汤力', 6800), mojito: await mk('莫吉托', 6200), nuts: await mk('盐烤坚果', 3200), old: await mk('古典', 7800),
    beer: await mk('啤酒', 5000), spec: await mk('特调', 8000), craft: await mk('精酿', 10000)
  }
  const g = {
    set: await addGroupon(shop, { platform: MEITUAN, type: SET, name: '双人特调', price: 9900, contents: [{ qty: 1, productIds: [p.gt] }, { qty: 1, productIds: [p.mojito] }, { qty: 1, productIds: [p.nuts] }] }),
    voucher: await addGroupon(shop, { platform: MEITUAN, type: VOUCHER, name: '58 代 100', price: 5800, face: 10000 })
  }
  return { tables, p, g, next: 0 }
}

before(async () => {
  ctx = await createShops(['A', 'B', 'S', 'L', 'R'], '团购券测试')
  ;({ A, B, S, L, R } = ctx.shops)
  // A 店什么增值模块都没开（团购是免费核心）。小周能退单、赠送、打折，不能退款；阿杰什么权限都没有
  a = await setup(A, 60)
  a.g.pick = await addGroupon(A, { platform: DOUYIN, type: SET, name: '微醺两杯', price: 10800, contents: [{ qty: 2, productIds: [a.p.gt, a.p.mojito, a.p.old] }] })
  zhou = await addStaff(A, '小周', { canVoid: true, canGift: true, discountFloor: 10 })
  jie = await addStaff(A, '阿杰', {})
  b = await setup(B, 4)
  // S 店只用来看交班单
  s = await setup(S, 10)
  sx = await addStaff(S, '小周', { canVoid: true })
  // L 店开了记账，R 店开了业绩和提成
  l = await setup(L, 4)
  await setModules(ctx.root, L, ['ledger'])
  r = await setup(R, 4)
  await setModules(ctx.root, R, ['perf'])
})
after(async () => { await ctx.cleanup() })

test('① 套餐券：一张记一笔，金额是下单时的团购价，同一次的几张连在一起，记在点确认的人名下；张数不能超过没收券的份数；只有套餐的单收齐自动结清', async () => {
  const id = await order(zhou, a, [{ set: a.g.set, quantity: 3 }])
  let i = await info(jie, id)
  const line = setLine(i)
  assert.deepEqual([line.grouponId, line.platform, line.unitPrice, line.liveQty, line.couponCount, line.batchNo], [a.g.set, MEITUAN, 9900, 3, 0, 1])
  assert.deepEqual([i.total, i.grouponAmount, i.grouponPaid, i.remaining, i.setDue, i.normalDue], [29700, 29700, 0, 29700, 29700, 0])
  check(i)
  const requestId = rid()
  const first = ok(await setCoupon(jie, id, line.itemId, 2, { requestId }), '阿杰记 2 张套餐券（收券不用权限）')
  i = await info(jie, id)
  const two = coupons(i)
  assert.equal(two.length, 2, '一张券记一笔')
  assert.equal(two[0].id, first, '回的是第一张那一笔的编号')
  for (const x of two) {
    assert.deepEqual([x.amount, x.status, x.grouponType, x.grouponPlatform, x.grouponId, x.grouponItemId, x.grouponName, x.grouponBatchId, x.receivedByName, x.couponActive],
      [9900, 1, SET, MEITUAN, a.g.set, line.itemId, '双人特调', first, '阿杰', 1])
  }
  assert.deepEqual([setLine(i).couponCount, i.grouponPaid, i.setDue, i.remaining, i.status], [2, 19800, 9900, 9900, 0])
  check(i)
  // 同一个操作编号再来一次（网络重试）：原样返回、不多记；换了张数报重复
  assert.equal(ok(await setCoupon(jie, id, line.itemId, 2, { requestId }), '重试'), first)
  failWith(await setCoupon(jie, id, line.itemId, 1, { requestId }), REQUEST_ID_REUSED, '同一个操作编号换了张数')
  assert.equal(coupons(await info(jie, id)).length, 2, '重试没有多记')
  failWith(await setCoupon(jie, id, line.itemId, 2), GROUPON_SET_FULL, '只剩 1 份没收券，记不了 2 张')
  ok(await setCoupon(zhou, id, line.itemId, 1, { clearTable: true }), '小周记最后 1 张，结清并清台')
  i = await info(jie, id)
  assert.deepEqual([i.status, i.onTable, i.payable, i.paid, i.discount, i.grouponOff], [1, false, 29700, 29700, 0, 0], '单上只有套餐时收齐了自动结清，顺手清台')
  assert.equal(coupons(i)[2].receivedByName, '小周')
  check(i)
  // 结清以后同一个操作编号再来：照样原样返回
  assert.equal(ok(await setCoupon(jie, id, line.itemId, 2, { requestId }), '结清以后重试'), first)
  assert.equal(coupons(await info(jie, id)).length, 3)
})

test('① 同一个套餐点在两轮里分两行；五个请求同时收同一份套餐的券，只收上一张', async () => {
  const id = await order(zhou, a, [{ set: a.g.set }, [a.p.beer, 1]])
  ok(await post(zhou, '/bar/order/place', { orderId: id, items: [{ grouponId: a.g.set, quantity: 1 }] }), '第二轮又点一份')
  let i = await info(zhou, id)
  assert.deepEqual(i.sets.map((x) => [x.name, x.liveQty, x.batchNo]), [['双人特调', 1, 1], ['双人特调', 1, 2]])
  check(i)
  const itemId = i.sets[0].itemId
  const results = await Promise.all(Array.from({ length: 5 }, (_, k) => setCoupon(k % 2 ? zhou : jie, id, itemId, 1)))
  assert.equal(results.filter((x) => x.code === 0).length, 1, '同一份套餐只能收上一张')
  for (const x of results.filter((x) => x.code !== 0)) assert.equal(x.code, GROUPON_SET_FULL, x.msg)
  i = await info(zhou, id)
  assert.deepEqual([coupons(i).length, i.sets[0].couponCount, i.sets[1].couponCount, i.grouponPaid, i.setDue, i.normalDue, i.status], [1, 1, 0, 9900, 9900, 5000, 0])
  check(i)
})

test('② 两部分各收各的：套餐 99 没收券、单点 50，现金、收款码、代金券、手填都收不进超过 50 的；单点收齐以后只能记这份套餐券，记完自动结清', async () => {
  const id = await order(zhou, a, [{ set: a.g.set }, [a.p.beer, 1]])
  let i = await info(zhou, id)
  assert.deepEqual([i.total, i.grouponAmount, i.remaining, i.setDue, i.normalDue], [14900, 9900, 14900, 9900, 5000])
  check(i)
  let res = await pay(zhou, id, CASH, 5001)
  failWith(res, GROUPON_PAY_OVER_NORMAL, '现金多收一分')
  assert.equal(res.msg, '最多收 50 元，双人特调 还没收券')
  failWith(await pay(zhou, id, WECHAT, 5001), GROUPON_PAY_OVER_NORMAL, '收款码在出码那一下就查')
  failWith(await manual(zhou, id, MEITUAN, 5001), GROUPON_PAY_OVER_NORMAL, '手填也只收单点部分')
  res = await voucher(zhou, id, a.g.voucher)
  failWith(res, GROUPON_VOUCHER_SHORT, '代金券售价 58 比单点还差 50 多')
  assert.equal(res.msg, '单点还差 50 元，不够用 1 张（售价 58 元）；要记就用手填')
  failWith(await settle(zhou, id), GROUPON_SET_PENDING, '套餐还没收券不能结清')
  ok(await pay(zhou, id, CASH, 5000), '现金收单点的 50')
  i = await info(zhou, id)
  assert.deepEqual([i.status, i.remaining, i.setDue, i.normalDue], [0, 9900, 9900, 0])
  check(i)
  for (const [what, call1] of [
    ['现金', () => pay(zhou, id, CASH, 100)],
    ['收款码', () => pay(zhou, id, WECHAT, 100)],
    ['手填', () => manual(zhou, id, MEITUAN, 100)],
    ['代金券', () => voucher(zhou, id, a.g.voucher)],
    ['结清', () => settle(zhou, id)]
  ]) {
    res = await call1()
    failWith(res, GROUPON_SET_PENDING, `单点收齐了、套餐还没收券：${what}`)
    assert.equal(res.msg, '双人特调 还没收券')
  }
  ok(await setCoupon(zhou, id, setLine(i).itemId), '记这份套餐的券')
  i = await info(zhou, id)
  assert.deepEqual([i.status, i.payable, i.paid], [1, 14900, 14900], '收齐了：每一份套餐都收了自己的券')
  check(i)
})

test('③ 套餐券不能超过还差：反结账里先退券、再退单点（单点多收着），这时记套餐券、收现金都不行；退掉多收的现金以后能记、能结清', async () => {
  const id = await order(zhou, a, [{ set: a.g.set }, [a.p.beer, 1]])
  const setId = setLine(await info(zhou, id)).itemId
  const cash = ok(await pay(zhou, id, CASH, 5000), '现金 50')
  const coupon = ok(await setCoupon(zhou, id, setId), '套餐券 99')
  assert.equal((await info(zhou, id)).status, 1)
  ok(await reopen(A, id), '店主反结账')
  ok(await refund(A, coupon, 9900), '先退那张套餐券（没结清的单：收错改回）')
  ok(await voidItem(zhou, (await itemNamed(zhou, id, '啤酒')).id, 1), '再退掉单点那杯（反结账中允许单点多收着）')
  let i = await info(zhou, id)
  assert.deepEqual([i.status, i.reopened, i.remaining, i.setDue, i.normalDue], [0, true, 4900, 9900, -5000])
  check(i)
  const res = await setCoupon(zhou, id, setId)
  failWith(res, GROUPON_SET_OVER, '还差 49，记不下 1 张 99 的套餐券')
  assert.equal(res.msg, '还差 49 元，记不下 1 张套餐券；先把单点多收的钱退掉')
  failWith(await pay(zhou, id, CASH, 100), PAY_OVERPAID, '单点多收着，现金收不进')
  failWith(await settle(zhou, id), PAY_OVERPAID, '单点多收着，不能结清')
  ok(await refund(A, cash, 5000), '退掉多收的 50 现金')
  ok(await setCoupon(zhou, id, setId), '现在能记这份套餐券了')
  i = await info(zhou, id)
  assert.deepEqual([i.status, i.payable, i.paid], [1, 9900, 9900], '记完正好收齐，结清')
  check(i)
})

test('④ 代金券：收入按售价，抵掉的最多到券面、最多到单点应收，差的记团购优惠；售价比单点还差多的用不了；停用的用不了', async () => {
  // 单点 168，一张 58 代 100：抵 100，收入 58，团购优惠 42；应收 126，已收 58，还差 68
  let id = await order(zhou, a, [[a.p.craft, 1], [a.p.gt, 1]])
  ok(await voucher(jie, id, a.g.voucher), '阿杰记一张 58 代 100')
  let i = await info(zhou, id)
  const v = coupons(i)[0]
  assert.deepEqual([v.amount, v.couponFace, v.couponOffset, v.grouponType, v.grouponPlatform, v.grouponId, v.grouponName, v.receivedByName],
    [5800, 10000, 10000, VOUCHER, MEITUAN, a.g.voucher, '58 代 100', '阿杰'])
  assert.deepEqual([i.grouponOff, i.discount, i.payable, i.paid, i.remaining, i.normalDue], [4200, 0, 12600, 5800, 6800, 6800])
  check(i)
  // 单点 80：只抵 80，团购优惠 22；应收 58，正好收齐，自动结清
  id = await order(zhou, a, [[a.p.spec, 1]])
  ok(await voucher(zhou, id, a.g.voucher), '记一张')
  i = await info(zhou, id)
  assert.deepEqual([i.status, coupons(i)[0].couponOffset, i.grouponOff, i.payable, i.paid], [1, 8000, 2200, 5800, 5800])
  check(i)
  // 单点 50：比售价 58 还少，用不了
  id = await order(zhou, a, [[a.p.beer, 1]])
  const res = await voucher(zhou, id, a.g.voucher)
  failWith(res, GROUPON_VOUCHER_SHORT, '单点 50 用不了 58 买的券')
  assert.equal(res.msg, '还差 50 元，不够用 1 张（售价 58 元）；要记就用手填')
  assert.equal(coupons(await info(zhou, id)).length, 0)
  // 单点 130 用两张：每张先抵到售价，多出来的 14 补给先记的那张：72、58，团购优惠 14，正好收齐
  id = await order(zhou, a, [[a.p.spec, 1], [a.p.beer, 1]])
  ok(await voucher(zhou, id, a.g.voucher, 2), '一次记两张')
  i = await info(zhou, id)
  assert.deepEqual(coupons(i).map((x) => [x.amount, x.couponOffset]), [[5800, 7200], [5800, 5800]])
  assert.deepEqual([i.status, i.grouponOff, i.payable, i.paid], [1, 1400, 11600, 11600])
  check(i)
  // 单上有没收券的套餐：只抵单点部分。双人特调 99 加单点 136：抵 100，单点还差 36，套餐待收 99
  id = await order(zhou, a, [{ set: a.g.set }, [a.p.gt, 2]])
  ok(await voucher(zhou, id, a.g.voucher), '记一张')
  i = await info(zhou, id)
  assert.deepEqual([coupons(i)[0].couponOffset, i.grouponOff, i.normalDue, i.setDue, i.remaining], [10000, 4200, 3600, 9900, 13500])
  check(i)
  // 停用的代金券记不了；别家店的、不存在的也记不了
  const off = await addGroupon(A, { platform: DOUYIN, type: VOUCHER, name: '30 代 50', price: 3000, face: 5000 })
  ok(await put(A, '/bar/groupon/update-enabled', { id: off, enabled: false }), '停用')
  failWith(await voucher(zhou, id, off), GROUPON_DISABLED, '停用的代金券')
  failWith(await voucher(zhou, id, b.g.voucher), GROUPON_NOT_EXISTS, '别家店的代金券')
  failWith(await voucher(zhou, id, a.g.set), GROUPON_INVALID, '套餐不能当代金券记')
  check(await info(zhou, id))
})

test('④ 代金券一张一张记跟一次记几张一样：单点还差不够新记的售价时，先记的那张往回缩给它让地方；放不下的照样不让记', async () => {
  // 单点 130（特调 80 + 啤酒 50），两张 58 代 100 一张一张记（店员扫一张、确认一张）：先记一张抵 100、还差 30；
  // 再记一张，售价 58 比还差 30 多也能记，前一张缩到 72：72、58，团购优惠 14，正好收齐，跟一次记两张一样
  let id = await order(zhou, a, [[a.p.spec, 1], [a.p.beer, 1]])
  ok(await voucher(jie, id, a.g.voucher), '先记一张')
  let i = await info(zhou, id)
  assert.deepEqual([coupons(i)[0].couponOffset, i.grouponOff, i.normalDue, i.remaining, i.status], [10000, 4200, 3000, 3000, 0])
  check(i)
  let res = await voucher(jie, id, a.g.voucher, 2)
  failWith(res, GROUPON_VOUCHER_FEW, '还放得下 1 张，放不下 2 张')
  assert.equal(res.msg, '58 代 100 最多还能收 1 张')
  ok(await voucher(jie, id, a.g.voucher), '再记一张')
  i = await info(zhou, id)
  assert.deepEqual(coupons(i).map((x) => [x.amount, x.couponOffset]), [[5800, 7200], [5800, 5800]], '跟一次记两张一样：72、58')
  assert.deepEqual([i.status, i.grouponOff, i.payable, i.paid], [1, 1400, 11600, 11600], '团购优惠 14，正好收齐，自动结清')
  check(i)

  // 单上留一份没收券的套餐（单子不结清）、单点 230：一张一张记三张，跟一次记三张一样都是 100、72、58；
  // 单点收齐以后不再收代金券；记了套餐券收齐结清
  const items = [{ set: a.g.set }, [a.p.spec, 1], [a.p.beer, 1], [a.p.craft, 1]]
  const once = await order(zhou, a, items)
  ok(await voucher(zhou, once, a.g.voucher, 3), '一次记三张')
  const want = coupons(await info(zhou, once)).map((x) => x.couponOffset)
  assert.deepEqual(want, [10000, 7200, 5800])
  id = await order(zhou, a, items)
  ok(await voucher(zhou, id, a.g.voucher), '第一张')
  ok(await voucher(zhou, id, a.g.voucher), '第二张：单点还差 130，抵 100')
  i = await info(zhou, id)
  assert.deepEqual([coupons(i).map((x) => x.couponOffset), i.normalDue], [[10000, 10000], 3000])
  check(i)
  ok(await voucher(zhou, id, a.g.voucher), '第三张：单点还差 30，前一张缩到 72')
  i = await info(zhou, id)
  assert.deepEqual(coupons(i).map((x) => x.couponOffset), want, '跟一次记三张一样')
  assert.deepEqual([i.grouponOff, i.normalDue, i.setDue, i.status], [5600, 0, 9900, 0])
  check(i)
  res = await voucher(zhou, id, a.g.voucher)
  failWith(res, GROUPON_SET_PENDING, '单点收齐了，不再收代金券')
  assert.equal(res.msg, '双人特调 还没收券')
  ok(await setCoupon(zhou, id, setLine(i).itemId), '记套餐券')
  i = await info(zhou, id)
  assert.deepEqual([i.status, i.payable, i.paid], [1, 23000 + 9900 - 5600, 5800 * 3 + 9900], '收齐结清')
  check(i)

  // 放不下的照样不让记（不然客人付的券价比单点应收还多），一张一张记跟一次记一样只放得下 1 张：
  // 单点 112（坚果 32 + 特调 80），先记一张抵 100、还差 12；就算它缩回售价，单点也只剩 54，比售价 58 少
  id = await order(zhou, a, [[a.p.nuts, 1], [a.p.spec, 1]])
  ok(await voucher(zhou, id, a.g.voucher), '先记一张')
  res = await voucher(zhou, id, a.g.voucher)
  failWith(res, GROUPON_VOUCHER_SHORT, '再记一张：两张的售价 116 比单点 112 多')
  assert.equal(res.msg, '还差 12 元，不够用 1 张（售价 58 元）；要记就用手填')
  i = await info(zhou, id)
  assert.deepEqual([coupons(i).length, coupons(i)[0].couponOffset, i.normalDue], [1, 10000, 1200], '没记上，什么都没变')
  check(i)
  res = await voucher(zhou, await order(zhou, a, [[a.p.nuts, 1], [a.p.spec, 1]]), a.g.voucher, 2)
  failWith(res, GROUPON_VOUCHER_FEW, '一次记两张也只放得下 1 张')
  assert.equal(res.msg, '58 代 100 最多还能收 1 张')
})

test('⑤ 代金券跟着单子变：单点少了自动少抵（最少到售价），多了再抵回去（最多到券面）；现金收多了先退款，售价都抵不满先退券', async () => {
  // 只有代金券：单点 168 抵 100；退掉 100 的精酿，单点 68，改成抵 68、团购优惠 10，应收 58 = 已收，自动结清，不用退券
  let id = await order(zhou, a, [[a.p.craft, 1], [a.p.gt, 1]])
  ok(await voucher(zhou, id, a.g.voucher), '记一张')
  ok(await voidItem(zhou, (await itemNamed(zhou, id, '精酿')).id, 1), '退掉 100 的精酿（只有退单权限也行）')
  let i = await info(zhou, id)
  assert.deepEqual([i.status, coupons(i)[0].couponOffset, i.grouponOff, i.payable, i.paid], [1, 6800, 1000, 5800, 5800])
  check(i)

  // 售价都抵不满：单点 150（精酿 + 啤酒）抵 100；一下退掉精酿，单点只剩 50，比售价 58 还少：先退券
  id = await order(zhou, a, [[a.p.craft, 1], [a.p.beer, 1]])
  ok(await voucher(zhou, id, a.g.voucher), '记一张')
  let res = await voidItem(zhou, (await itemNamed(zhou, id, '精酿')).id, 1)
  failWith(res, GROUPON_VOUCHER_UNCOVERED, '代金券售价都抵不满')
  assert.equal(res.msg, '代金券收了 58 元，改完单点只有 50 元，先退券')
  i = await info(zhou, id)
  assert.deepEqual([i.total, coupons(i)[0].couponOffset, i.grouponOff, i.remaining], [15000, 10000, 4200, 5000], '没退成，什么都没变')
  check(i)

  // 现金收多了先退款，不拿代金券去顶：单点 168（啤酒 2 + 金汤力），代金券抵 100、现金 50，单点还差 18；退掉一杯 50 的啤酒被拦
  id = await order(zhou, a, [[a.p.beer, 2], [a.p.gt, 1]])
  ok(await voucher(zhou, id, a.g.voucher), '代金券')
  const cash = ok(await pay(zhou, id, CASH, 5000), '现金 50')
  const beer = await itemNamed(zhou, id, '啤酒')
  res = await voidItem(zhou, beer.id, 1)
  failWith(res, ADJUST_OVERPAID, '单上没有套餐：照原来的提示')
  assert.equal(res.msg, '已经收了 108 元，改完之后应收只有 76 元。先把多收的钱退掉')
  ok(await refund(A, cash, 3200), '先退 32 现金')
  i = await info(zhou, id)
  assert.deepEqual([coupons(i)[0].couponOffset, i.normalDue], [10000, 5000], '代金券照抵 100')
  check(i)
  ok(await voidItem(zhou, beer.id, 1), '再退那杯啤酒')
  i = await info(zhou, id)
  assert.deepEqual([i.status, coupons(i)[0].couponOffset, i.grouponOff, i.payable, i.paid], [1, 10000, 4200, 7600, 7600], '正好收齐：客人付了一张券加 18 现金')
  check(i)
  // 同样的单上要是还有一份没收券的套餐：提示说单点
  id = await order(zhou, a, [{ set: a.g.set }, [a.p.beer, 2], [a.p.gt, 1]])
  ok(await voucher(zhou, id, a.g.voucher), '代金券')
  ok(await pay(zhou, id, CASH, 5000), '现金 50')
  res = await voidItem(zhou, (await itemNamed(zhou, id, '啤酒')).id, 1)
  failWith(res, GROUPON_NORMAL_OVERPAID, '单上有套餐')
  assert.equal(res.msg, '单点已经收了 108 元，改完只有 76 元。先把多收的钱退掉')

  // 留一份没收券的套餐（单子不结清）、单点 80：代金券抵 80；加一杯 50 的啤酒，改成抵 100，单点还差 30
  id = await order(zhou, a, [{ set: a.g.set }, [a.p.spec, 1]])
  ok(await voucher(zhou, id, a.g.voucher), '代金券')
  i = await info(zhou, id)
  assert.deepEqual([coupons(i)[0].couponOffset, i.grouponOff, i.normalDue, i.setDue, i.status], [8000, 2200, 0, 9900, 0])
  check(i)
  ok(await post(zhou, '/bar/order/place', { orderId: id, items: [{ productId: a.p.beer, quantity: 1 }] }), '加一杯啤酒')
  i = await info(zhou, id)
  assert.deepEqual([coupons(i)[0].couponOffset, i.grouponOff, i.normalDue, i.setDue], [10000, 4200, 3000, 9900])
  check(i)

  // 同样留一份套餐、单点 130 用两张（抵 72、58）；退掉第一张，另一张抵回 100
  id = await order(zhou, a, [{ set: a.g.set }, [a.p.spec, 1], [a.p.beer, 1]])
  ok(await voucher(zhou, id, a.g.voucher, 2), '两张')
  i = await info(zhou, id)
  assert.deepEqual(coupons(i).map((x) => x.couponOffset), [7200, 5800])
  check(i)
  ok(await refund(A, coupons(i)[0].id, 5800), '退掉第一张')
  i = await info(zhou, id)
  assert.deepEqual(coupons(i).map((x) => [nil(x.couponActive), x.couponOffset]), [[null, 7200], [1, 10000]], '退了的那张留着最后那个数，另一张抵回 100')
  assert.deepEqual([i.grouponOff, i.normalDue, i.setDue], [4200, 3000, 9900])
  check(i)

  // 反结账中加大折扣：代金券跟着少抵；售价都抵不满时先停着、结清被拒；改回来以后能结清
  id = await order(zhou, a, [[a.p.spec, 1]])
  ok(await voucher(zhou, id, a.g.voucher), '代金券，单点 80 正好收齐')
  assert.equal((await info(zhou, id)).status, 1)
  ok(await reopen(A, id), '反结账')
  ok(await discount(A, id, 90), '9 折：单点应收 72')
  i = await info(zhou, id)
  assert.deepEqual([i.status, coupons(i)[0].couponOffset, i.grouponOff, i.payable, i.normalDue], [0, 7200, 1400, 5800, 0], '少抵到 72；反结账中不自动结清')
  check(i)
  ok(await discount(A, id, 70), '7 折：单点应收 56，比售价 58 还少')
  i = await info(zhou, id)
  assert.deepEqual([coupons(i)[0].couponOffset, i.grouponOff, i.normalDue, i.remaining], [5800, 0, -200, -200], '最少抵到售价，先停着')
  check(i)
  res = await settle(A, id)
  failWith(res, PAY_OVERPAID, '单点多收着不能结清')
  assert.equal(res.msg, '多收了 2 元，先退款')
  ok(await discount(A, id, 100), '改回不打折')
  i = await info(zhou, id)
  assert.deepEqual([coupons(i)[0].couponOffset, i.grouponOff, i.normalDue], [8000, 2200, 0], '又抵回 80')
  ok(await settle(A, id), '结清')
  i = await info(zhou, id)
  assert.deepEqual([i.status, i.payable, i.paid], [1, 5800, 5800])
  check(i)
})

test('⑥ 手填：要选平台；几张平分、零头放第一张；只收单点部分；没有团购优惠', async () => {
  const id = await order(zhou, a, [[a.p.craft, 1], [a.p.gt, 1]])
  failWith(await payGroupon(zhou, { orderId: id, type: MANUAL, amount: 10000, count: 3 }), GROUPON_INVALID, '没选平台')
  failWith(await manual(zhou, id, 3, 10000, 3), GROUPON_INVALID, '没有这个平台')
  failWith(await manual(zhou, id, DOUYIN, 3, 5), GROUPON_INVALID, '每张至少 1 分')
  failWith(await manual(zhou, id, DOUYIN, 0), GROUPON_INVALID, '金额要大于 0')
  ok(await manual(jie, id, DOUYIN, 10000, 3), '阿杰手填抖音 3 张一共 100')
  let i = await info(zhou, id)
  assert.deepEqual(coupons(i).map((x) => [x.amount, x.grouponType, x.grouponPlatform, nil(x.grouponId), nil(x.grouponName), nil(x.couponOffset), x.receivedByName]),
    [[3400, MANUAL, DOUYIN, null, null, null, '阿杰'], [3300, MANUAL, DOUYIN, null, null, null, '阿杰'], [3300, MANUAL, DOUYIN, null, null, null, '阿杰']])
  assert.deepEqual([...new Set(coupons(i).map((x) => x.grouponBatchId))], [coupons(i)[0].id], '同一次的三张连在第一张上')
  assert.deepEqual([i.grouponOff, i.payable, i.paid, i.remaining], [0, 16800, 10000, 6800], '手填没有团购优惠')
  check(i)
  failWith(await manual(zhou, id, MEITUAN, 6801), PAY_AMOUNT_TOO_MUCH, '不能超过单点还差')
  ok(await manual(zhou, id, MEITUAN, 6800), '剩下的 68 手填美团')
  i = await info(zhou, id)
  assert.equal(i.status, 1)
  check(i)
})

test('⑦ 旧路子关上：收款接口不收团购券，要点"团购券"（2026-12-01 起不叫"团购核销"）', async () => {
  const id = await order(zhou, a, [[a.p.gt, 1]])
  const res = await pay(zhou, id, GROUPON, 6800)
  failWith(res, GROUPON_USE_PANEL, '/bar/pay/pay 用 4')
  assert.equal(res.msg, '请点「团购券」来记')
  assert.equal((await info(zhou, id)).payments.length, 0)
})

test('⑧ 券码：选填，空白去掉再比；没退之前记不了第二次（说出在哪桌收过），退了能再记；% 和 _ 不误报；同一次里重复的、比张数多的不行；两张桌同时记同一个码只成功一个', async () => {
  const one = await order(zhou, a, [[a.p.craft, 2]])
  const two = await order(zhou, a, [[a.p.craft, 2]])
  const tableOne = (await info(zhou, one)).tableNo
  const first = ok(await manual(zhou, one, MEITUAN, 5000, 1, { codes: ['1234 5678 9012'] }), '带空格的券码')
  assert.equal(coupons(await info(zhou, one))[0].couponCode, '123456789012', '存的是去掉空白的')
  let res = await manual(zhou, two, MEITUAN, 5000, 1, { codes: ['123456789012'] })
  failWith(res, GROUPON_CODE_USED, '同一个码在别的桌记过')
  assert.match(res.msg, new RegExp(`^这张券 …789012 在 \\d\\d-\\d\\d ${tableOne} 收过$`))
  failWith(await manual(zhou, one, MEITUAN, 5000, 1, { codes: ['1234567 89012'] }), GROUPON_CODE_USED, '同一桌再记也不行')
  // 退了券以后同一个码能再记
  ok(await refund(A, first, 5000), '退券')
  ok(await manual(zhou, two, MEITUAN, 5000, 1, { codes: ['123456789012'] }), '退了以后同一个码能再记')
  // % 和 _ 原样比，不当通配符
  ok(await manual(zhou, one, MEITUAN, 1000, 1, { codes: ['ABCD12345678'] }), '记一张')
  ok(await manual(zhou, one, MEITUAN, 1000, 1, { codes: ['ABCD%'] }), '% 不会误报')
  ok(await manual(zhou, one, MEITUAN, 1000, 1, { codes: ['ABCD_2345678'] }), '_ 不会误报')
  // 同一次里重复的、比张数多的、太短的
  failWith(await manual(zhou, one, MEITUAN, 2000, 2, { codes: ['55556666', '5555 6666'] }), GROUPON_CODE_DUP, '同一次里填了两遍')
  failWith(await manual(zhou, one, MEITUAN, 1000, 1, { codes: ['77778888', '77779999'] }), GROUPON_INVALID, '码比张数多')
  failWith(await manual(zhou, one, MEITUAN, 1000, 1, { codes: ['123'] }), GROUPON_INVALID, '太短的码')
  // 选填：几张里只填了一部分码也行，没填码的不占
  ok(await manual(zhou, one, MEITUAN, 3000, 3, { codes: ['  ', '66667777'] }), '3 张只填了 1 个码')
  ok(await manual(zhou, one, MEITUAN, 2000, 2), '不填码')
  let i = await info(zhou, one)
  assert.deepEqual(coupons(i).filter((x) => x.couponActive === 1).map((x) => nil(x.couponCode)),
    ['ABCD12345678', 'ABCD%', 'ABCD_2345678', '66667777', null, null, null, null])
  check(i)
  check(await info(zhou, two))
  // 两张桌同时记同一个码：只成功一个
  const three = await order(zhou, a, [[a.p.craft, 1]])
  const four = await order(zhou, a, [[a.p.craft, 1]])
  const results = await Promise.all([three, four, three, four].map((orderId) => manual(zhou, orderId, DOUYIN, 1000, 1, { codes: ['88889999'] })))
  assert.equal(results.filter((x) => x.code === 0).length, 1, '同一个码只能记上一张')
  for (const x of results.filter((x) => x.code !== 0)) assert.equal(x.code, GROUPON_CODE_USED, x.msg)
  // 别家店同一个码各收各的
  const other = await order(B, b, [[b.p.craft, 1]])
  ok(await manual(B, other, MEITUAN, 1000, 1, { codes: ['88889999'] }), '别家店同一个码不受影响')
})

test('⑨ 退券：要退款权限、只能整张退；没结清的当收错改回：代金券退了团购优惠减回去，套餐券退了这份套餐能退单', async () => {
  // 没结清：代金券退了，团购优惠减回去，还差加回抵掉的钱
  let id = await order(zhou, a, [[a.p.craft, 1], [a.p.gt, 1]])
  const v = ok(await voucher(zhou, id, a.g.voucher), '代金券')
  failWith(await refund(zhou, v, 5800), PERM_DENIED, '没有退款权限的退不了券')
  let res = await refund(A, v, 5000)
  failWith(res, GROUPON_REFUND_WHOLE, '只退一部分')
  assert.equal(res.msg, '团购券只能整张退：58 元')
  failWith(await refund(A, v, 5900), REFUND_AMOUNT_INVALID, '比这一张还多')
  ok(await refund(A, v, 5800), '整张退')
  let i = await info(zhou, id)
  assert.deepEqual([nil(coupons(i)[0].couponActive), i.grouponOff, i.paid, i.remaining, i.normalDue, i.refunds[0].afterSettle],
    [null, 0, 0, 16800, 16800, false], '团购优惠减回去，还差加回抵掉的 100')
  failWith(await refund(A, v, 5800), REFUND_AMOUNT_INVALID, '退过的不能再退')
  check(i)
  // 没结清：套餐券退了以后这份套餐变回没收券，能退单
  id = await order(zhou, a, [{ set: a.g.set }, [a.p.beer, 1]])
  const setId = setLine(await info(zhou, id)).itemId
  const c = ok(await setCoupon(zhou, id, setId), '套餐券')
  failWith(await voidItem(zhou, setId, 1), GROUPON_VOID_RECORDED, '收了券的套餐要先退券')
  ok(await refund(A, c, 9900), '退券')
  i = await info(zhou, id)
  assert.deepEqual([setLine(i).couponCount, i.grouponPaid, i.setDue], [0, 0, 9900], '这份套餐变回没收券')
  check(i)
  ok(await voidItem(zhou, setId, 1), '退了券以后能退单')
  i = await info(zhou, id)
  assert.deepEqual([i.grouponAmount, i.sets.length, i.remaining, i.setDue, i.normalDue], [0, 0, 5000, 0, 5000])
  check(i)
})

test('⑨ 结清的单直接退券：单子仍是已结清、应收不变；当天实收和业绩跟着减；退过券的结清单不能反结账', async () => {
  const id = await order(R, r, [{ set: r.g.set }])
  const c = ok(await setCoupon(R, id, setLine(await info(R, id)).itemId), '套餐券，收齐结清')
  const board = async () => ok(await get(R, '/bar/work/boss'), '老板工作台')
  const method = (x) => (x.methods.find((m) => m.method === GROUPON) || { amount: 0 }).amount
  const perf = (x) => (x.staff.find((m) => m.name === '自动测试') || { amount: 0 }).amount
  let w = await board()
  assert.deepEqual([w.today, method(w), perf(w)], [9900, 9900, 9900])
  ok(await refund(R, c, 9900, '客人的券在平台上退了'), '结清以后直接退券')
  const i = await info(R, id)
  assert.deepEqual([i.status, i.payable, i.paid, i.refunds[0].afterSettle, nil(coupons(i)[0].couponActive)], [1, 9900, 0, true, null], '单子仍是已结清，应收不变')
  check(i)
  w = await board()
  assert.deepEqual([w.today, method(w), perf(w), w.refundAmount], [0, 0, 0, 9900], '当天实收和业绩跟着减')
  failWith(await reopen(R, id), REOPEN_HAS_REFUND, '结清后退过券的单不能反结账')
})

test('⑨ 结清后隔天退券：昨天的数一个不变，退的落在今天；套餐券只扣点套餐的人、代金券只扣单点；几天合起来一分不差', async () => {
  // 单独一家店：要把那一班、那次结清、那几笔收款挪到昨天，放在别的店会打乱它们的"今天"
  const own = await createShops(['D'], '团购券隔天退')
  const D = own.shops.D
  try {
    const d = await setup(D, 2)
    await setModules(ctx.root, D, ['perf'])
    const xz = await addStaff(D, '小周', {})
    // 1. "昨天"：店主点双人特调 99，小周点古典 78、特调 80；套餐券 99、代金券抵 100（团购优惠 42）、现金 58，应收 215，收齐结清
    const id = ok(await post(D, '/bar/order/open', { tableId: d.tables[0], guests: 2, staffId: D.userId }), '开台')
    ok(await post(D, '/bar/order/place', { orderId: id, items: [{ grouponId: d.g.set, quantity: 1 }] }), '店主点套餐')
    const idXz = ok(await post(xz, '/bar/order/open', { tableId: d.tables[1], guests: 2, staffId: xz.userId }), '小周开辅助桌')
    ok(await post(xz, '/bar/order/place', { orderId: idXz, items: [{ productId: d.p.old, quantity: 1 }, { productId: d.p.spec, quantity: 1 }] }), '小周点单点')
    ok(await post(D, '/bar/order/merge', { fromId: idXz, toId: id }), '并入主桌')
    const setPay = ok(await setCoupon(D, id, setLine(await info(D, id)).itemId), '套餐券')
    const voucherPay = ok(await voucher(D, id, d.g.voucher), '代金券')
    ok(await pay(D, id, CASH, 5800), '现金 58，收齐')
    let i = await info(D, id)
    assert.deepEqual([i.status, i.payable, i.grouponOff, i.paid], [1, 21500, 4200, 21500], '收齐结清')
    check(i)
    const shift1 = await currentShiftId(D)
    ok(await post(D, '/bar/shift/close', { shiftId: shift1, cashCounted: 5800 }), '交班')
    // 把那一班、那次结清、那几笔收款都挪到昨天
    const settleId = ok(await get(D, '/bar/order/closed-list'), '取今天的订单').find((x) => x.id === id && x.kind === 'settle').settleId
    const today = bizToday()
    const yesterday = addDays(today, -1)
    setShiftBizDate(D, shift1, yesterday)
    setSettleBizDate(D, settleId, yesterday)
    sql(`update bar_payment set biz_date = '${yesterday}' where tenant_id = ${Number(D.tenantId)} and order_id = ${Number(id)}`)
    const staffOf = (rep) => Object.fromEntries(rep.staff.map((x) => [x.name, x.amount]))
    const old = ok(await get(D, '/bar/shift/get', { id: shift1 }), '昨天的交班单').report
    assert.deepEqual([old.received, old.groupon, old.cash, old.grouponOffAmount], [21500, 15700, 5800, 4200])
    assert.deepEqual(staffOf(old), { 自动测试: 9900, 小周: 11600 }, '套餐整份给店主；单点 158 减团购优惠 42 给小周')

    // 2. 今天：客人在平台上退了两张券，店主在已结清的单上直接退（结清后退款，没班自动开一班）
    ok(await refund(D, voucherPay, 5800, '客人在平台上退了券'), '退代金券')
    ok(await refund(D, setPay, 9900, '客人在平台上退了券'), '退套餐券')
    i = await info(D, id)
    assert.deepEqual([i.status, i.payable, i.grouponOff, i.paid, i.refunds.map((x) => x.afterSettle)], [1, 21500, 4200, 5800, [true, true]],
      '单子仍是已结清，应收和团购优惠不动')
    check(i)
    const now = ok(await get(D, '/bar/shift/current'), '今天的班').report
    assert.deepEqual([now.received, now.groupon, now.cash], [-15700, -15700, 0], '退的钱落在今天这一班')
    assert.deepEqual(now.grouponRows.map((x) => [nil(x.platform), x.manual, x.count, x.amount]), [[MEITUAN, false, -2, -15700]], '平台那一行记负数')
    assert.deepEqual([now.grouponRefundCount, now.grouponRefundAmount, now.grouponOffAmount], [2, 15700, 0], '团购优惠跟着结清的那一班，今天不动')
    assert.deepEqual(staffOf(now), { 自动测试: -9900, 小周: -5800 }, '套餐券只扣点套餐的人，代金券只扣点单点的人')
    assert.equal(ok(await get(D, '/bar/work/boss'), '老板工作台').today, -15700, '今天的实收')

    // 3. 昨天的交班单一个数都不变；两天合起来：实收只剩现金 58，店主的业绩 0，小周 58
    assert.deepEqual(ok(await get(D, '/bar/shift/get', { id: shift1 }), '再取昨天的交班单').report, old, '昨天原样')
    assert.equal(old.received + now.received, 5800, '两天的实收合起来 = 留下的现金')
    const both = staffOf(old)
    for (const [name, amount] of Object.entries(staffOf(now))) both[name] = (both[name] || 0) + amount
    assert.deepEqual(both, { 自动测试: 0, 小周: 5800 }, '两天的业绩合起来')
    // 提成表按月：同一个月就是合起来的数；今天是 1 号（昨天在上个月）的，两个月分开记，加起来一样
    const monthOf = async (month) => {
      const list = ok(await get(D, '/bar/perf/month', month ? { month } : {}), '提成表').list
      return (name) => (list.find((x) => x.name === name) || { amount: 0 }).amount
    }
    if (yesterday.slice(0, 7) === today.slice(0, 7)) {
      const m = await monthOf()
      assert.deepEqual([m('自动测试'), m('小周')], [0, 5800], '这个月合起来')
    } else {
      const last = await monthOf(yesterday.slice(0, 7))
      const cur = await monthOf()
      assert.deepEqual([last('自动测试'), last('小周'), cur('自动测试'), cur('小周')], [9900, 11600, -9900, -5800], '上个月不变，退的落在这个月')
    }
  } finally {
    await own.cleanup()
  }
})

test('⑩ 单上的套餐停用以后照样能收券、能结清', async () => {
  const g = await addGroupon(A, { platform: MEITUAN, type: SET, name: '停用套餐', price: 6800, contents: [{ qty: 1, productIds: [a.p.gt] }] })
  const id = await order(zhou, a, [{ set: g }])
  ok(await put(A, '/bar/groupon/update-enabled', { id: g, enabled: false }), '停用')
  ok(await setCoupon(zhou, id, setLine(await info(zhou, id), '停用套餐').itemId), '照样能收券')
  const i = await info(zhou, id)
  assert.deepEqual([i.status, i.payable, coupons(i)[0].grouponName], [1, 6800, '停用套餐'])
  check(i)
})

test('⑪ 只收了套餐券的单照样能改单点的折扣；单点收过钱以后锁住；只有套餐的单打不了折', async () => {
  let id = await order(zhou, a, [{ set: a.g.set }, [a.p.spec, 1]])
  ok(await setCoupon(zhou, id, setLine(await info(zhou, id)).itemId), '先收套餐券')
  ok(await discount(zhou, id, 90), '单点打 9 折')
  let i = await info(zhou, id)
  assert.deepEqual([i.discount, i.payable, i.remaining, i.normalDue, i.setDue], [800, 17100, 7200, 7200, 0], '只打单点：80 打 9 折是 72，套餐 99 不打折')
  check(i)
  ok(await pay(zhou, id, CASH, 1000), '单点收了 10 现金')
  failWith(await discount(zhou, id, 80), PAY_DISCOUNT_LOCKED, '单点收过钱，优惠锁住')
  // 只有套餐的单：打折、减免没有可打的；抹零点了也不变
  id = await order(zhou, a, [{ set: a.g.set }])
  failWith(await discount(zhou, id, 90), GROUPON_NO_DISCOUNT, '只有套餐打不了折')
  failWith(await discount(zhou, id, 100, 100), GROUPON_NO_DISCOUNT, '也减免不了')
  ok(await wipe(zhou, id, true), '抹零点了也不变')
  i = await info(zhou, id)
  assert.deepEqual([i.discount, i.payable, i.remaining], [0, 9900, 9900])
  check(i)
})

test('⑫ 交班单：按平台列净数、手填单列、平台未记；退券；团购优惠按结清的班；每个人收了几张；明细；平台行加起来 = 团购券', async () => {
  const rows = (rep) => rep.grouponRows.map((x) => [nil(x.platform), x.manual, x.count, x.amount])
  // 第一班
  const o1 = await order(sx, s, [{ set: s.g.set, quantity: 2 }])
  const c1 = ok(await setCoupon(sx, o1, setLine(await info(S, o1)).itemId, 2, { codes: ['11110002', '1111 0001'] }), '小周记 2 张套餐券，带券码')
  const o2 = await order(sx, s, [[s.p.spec, 1]])
  ok(await voucher(S, o2, s.g.voucher), '店主记一张代金券：单点 80 抵 80，团购优惠 22')
  const o3 = await order(sx, s, [[s.p.craft, 1]])
  ok(await manual(sx, o3, DOUYIN, 5000), '小周手填抖音 50')
  ok(await pay(sx, o3, CASH, 5000), '现金 50')
  const o4 = await order(sx, s, [[s.p.craft, 1]])
  const legacy = ok(await manual(S, o4, MEITUAN, 10000), '店主手填 100')
  // 装成整改 C 之前记的团购券：补老数据以后是"手填"，平台没记
  sql(`update bar_payment set groupon_platform = null where id = ${Number(legacy)} and tenant_id = ${Number(S.tenantId)}`)
  const tno = {}
  for (const [k, id] of Object.entries({ o1, o2, o3, o4 })) tno[k] = (await info(S, id)).tableNo

  const shift1 = await currentShiftId(S)
  let rep = ok(await get(S, '/bar/shift/current'), '本班').report
  assert.deepEqual(rows(rep), [[MEITUAN, false, 3, 19800 + 5800], [DOUYIN, true, 1, 5000], [null, true, 1, 10000]], '美团的套餐券、代金券合一行；手填按平台单列；平台未记的在最后')
  assert.equal(rep.groupon, 40600)
  assert.equal(sum(rep.grouponRows, (x) => x.amount), rep.groupon, '平台行加起来 = 交班单上的团购券')
  assert.deepEqual([rep.grouponRefundCount, rep.grouponRefundAmount, rep.grouponOffCount, rep.grouponOffAmount], [0, 0, 1, 2200])
  const op = (name) => rep.operators.find((x) => x.name === name)
  assert.deepEqual([op('小周').couponCount, op('小周').couponManualCount], [3, 1], '小周收了 3 张，其中手填 1 张')
  assert.deepEqual([op('自动测试').couponCount, op('自动测试').couponManualCount], [2, 1], '店主收了 2 张，其中手填 1 张')
  assert.deepEqual(rep.groupons.map((x) => [x.tableNo, nil(x.platform), x.type, nil(x.name), x.count, x.amount, x.offset, x.codeTails, x.receivedByName, x.refundedCount]), [
    [tno.o1, MEITUAN, SET, '双人特调', 2, 19800, 0, ['…110001', '…110002'], '小周', 0],
    [tno.o2, MEITUAN, VOUCHER, '58 代 100', 1, 5800, 8000, [], '自动测试', 0],
    [tno.o3, DOUYIN, MANUAL, null, 1, 5000, 0, [], '小周', 0],
    [tno.o4, null, MANUAL, null, 1, 10000, 0, [], '自动测试', 0]
  ], '同一次记的几张合成一行，按记的先后')
  assert.equal(rep.groupons[0].batchId, c1)
  ok(await post(S, '/bar/shift/close', { shiftId: shift1, cashCounted: 5000 }), '交班')

  // 第二班：退掉上一班收的一张套餐券（结清后退）；反结账上一班结的那张代金券单，打 9 折再结清
  const firstCoupon = coupons(await info(S, o1))[0]
  ok(await refund(S, firstCoupon.id, 9900), '结清后退一张套餐券')
  ok(await reopen(S, o2), '店主反结账')
  ok(await discount(S, o2, 90), '9 折：代金券少抵到 72，团购优惠 14')
  ok(await settle(S, o2), '结清')
  rep = ok(await get(S, '/bar/shift/current'), '第二班').report
  assert.deepEqual(rows(rep), [[MEITUAN, false, -1, -9900]], '在本班退的以前收的券记负数')
  assert.equal(rep.groupon, -9900)
  assert.equal(sum(rep.grouponRows, (x) => x.amount), rep.groupon)
  assert.deepEqual([rep.grouponRefundCount, rep.grouponRefundAmount], [1, 9900], '其中退券 1 张')
  assert.deepEqual([rep.grouponOffCount, rep.grouponOffAmount], [0, -800], '团购优惠按结清的班：反结账冲掉 22，重新结清 14')
  assert.deepEqual(rep.groupons, [], '本班没收券')
  assert.equal(rep.operators.find((x) => x.name === '自动测试').couponCount, 0)
  // 上一班存下来的交班单不变
  const closed = ok(await get(S, '/bar/shift/get', { id: shift1 }), '上一班').report
  assert.deepEqual([closed.groupon, closed.grouponOffAmount, closed.grouponRows.length], [40600, 2200, 3])
})

test('⑬ 开通记账：收入里团购券按售价、团购价算，跟工作台实收一样；团购优惠不进支出', async () => {
  const o1 = await order(L, l, [[l.p.craft, 1], [l.p.gt, 1]])
  ok(await voucher(L, o1, l.g.voucher), '代金券：收入 58，团购优惠 42')
  ok(await pay(L, o1, CASH, 6800), '现金 68')
  const o2 = await order(L, l, [{ set: l.g.set }])
  ok(await setCoupon(L, o2, setLine(await info(L, o2)).itemId), '套餐券 99')
  const ledger = ok(await get(L, '/bar/ledger/summary'), '这个月的账')
  const board = ok(await get(L, '/bar/work/boss'), '老板工作台')
  assert.deepEqual([ledger.today.income, board.today], [5800 + 6800 + 9900, 5800 + 6800 + 9900], '收入 = 实收：代金券按售价、套餐券按团购价')
  assert.deepEqual([ledger.today.expense, ledger.expense], [0, 0], '团购优惠不算支出')
})

test('⑭ 没开通任何模块的店照样能点套餐、收券、看交班单（免费核心）', async () => {
  assert.deepEqual(ok(await get(A, '/bar/shop/me'), '本店').modules || [], [], 'A 店什么模块都没开')
  const id = await order(zhou, a, [{ set: a.g.pick, picks: [{ line: 0, productId: a.p.gt, quantity: 2 }] }])
  const line = setLine(await info(zhou, id), '微醺两杯')
  assert.deepEqual([line.platform, line.unitPrice], [DOUYIN, 10800])
  ok(await setCoupon(jie, id, line.itemId), '抖音套餐券')
  assert.equal((await info(zhou, id)).status, 1)
  const rep = ok(await get(A, '/bar/shift/current'), '交班单').report
  assert.ok(rep.grouponRows.some((x) => x.platform === DOUYIN && !x.manual && x.count >= 1), '交班单上有抖音那一行')
  assert.equal(sum(rep.grouponRows, (x) => x.amount), rep.groupon, '平台行加起来 = 团购券')
})

test('别家店碰不到：B 店在 A 店的单上收不了券、退不了 A 店的券；用不了 A 店的代金券和套餐', async () => {
  const id = await order(zhou, a, [{ set: a.g.set }, [a.p.craft, 1]])
  const setId = setLine(await info(zhou, id)).itemId
  fail(await setCoupon(B, id, setId), 'B 店在 A 店的单上记套餐券')
  fail(await voucher(B, id, a.g.voucher), 'B 店在 A 店的单上记代金券')
  fail(await manual(B, id, MEITUAN, 1000), 'B 店在 A 店的单上手填')
  const c = ok(await manual(zhou, id, MEITUAN, 1000), 'A 店自己手填一张')
  fail(await refund(B, c, 1000), 'B 店退 A 店的券')
  fail(await get(B, '/bar/pay/info', { orderId: id }), 'B 店看不到 A 店的账')
  const mine = await order(B, b, [[b.p.craft, 1]])
  failWith(await voucher(B, mine, a.g.voucher), GROUPON_NOT_EXISTS, 'B 店用 A 店的代金券')
  failWith(await setCoupon(B, mine, setId), ADJUST_ITEM_NOT_EXISTS, 'B 店拿 A 店单上的套餐那一行记券')
  const i = await info(zhou, id)
  assert.deepEqual(coupons(i).map((x) => [x.amount, x.couponActive]), [[1000, 1]], 'A 店的单上只有自己记的那一张')
  check(i)
  assert.equal(coupons(await info(B, mine)).length, 0)
})
