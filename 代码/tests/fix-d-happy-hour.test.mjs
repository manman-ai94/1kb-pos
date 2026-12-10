// 整改 D 的测试：欢乐时光按每一轮的下单时间算（WP-D3）。
// 规矩：限了时段的优惠，看的是每一轮的下单时间和营业日，只给时段里下单的那几轮打折（开始那一刻算、结束那一刻不算，可以跨过半夜）；
// 星期几看那一轮的营业日；结账时什么时候点"用"都行、过了时段也能用。让掉的按每样酒的金额摊开，记在每样酒上（promoOff）。
// 限了时段的满减只看时段里点的；限了时段的送酒只送时段里的那杯，几杯里送最便宜的、一样便宜的送最后点的。
// 并进来的轮次带着自己的下单时间。一样"能用的酒"都没有时用不了，写原因。
// 下单时间不能真等到那个钟点，用 setBatchTime 直接改那一轮的下单时间、营业日（只改测试自己建的店）；
// 改完要等单子再变一次（加单、退单）才会重算。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, setModules, setBatchTime, bizToday, addDays } from './lib.mjs'

let ctx, A
let tables = []
const p = {}
const c = {}
const promo = {}
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const failWith = (r, code, what) => assert.equal(r.code, code, `${what}：应该报 ${code}，实际是 ${r.code} ${r.msg}`)
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const PROMO_NOT_QUALIFIED = 1100015006
const DAY = bizToday()
const at = (hhmm) => `${DAY} ${hhmm}`

const create = async (body) => ok(await post(A, '/bar/promo/create', body), '建优惠 ' + body.name)
const apply = (orderId, promoId) => post(A, '/bar/promo/apply', { orderId, promoId })
const open = async () => ok(await post(A, '/bar/order/open', { tableId: tables.shift(), guests: 2 }), '开台')
// 点一轮，回这一轮的编号。lines 是 [[酒, 几份], ...]
const place = async (orderId, lines) =>
  ok(await post(A, '/bar/order/place', { orderId, items: lines.map(([productId, quantity]) => ({ productId, quantity })) }), '点单')
// 点一轮，把这一轮的下单时间改成 when（营业日按下单时间往前推 6 小时）
const placeAt = async (orderId, when, lines) => { const b = await place(orderId, lines); setBatchTime(A, b, when); return b }
const info = async (orderId) => ok(await get(A, '/bar/pay/info', { orderId }), '取账')
const money = async (orderId) => { const i = await info(orderId); return [i.total, i.promoOff, i.payable] }
// 单上每一样，带上是哪一轮的
const rows = async (orderId) => ok(await get(A, '/bar/order/get', { id: orderId }), '取订单')
  .batches.flatMap((b) => b.items.map((i) => ({ ...i, batchId: b.id })))
const offOf = async (orderId, batchId, productId) => (await rows(orderId)).find((i) => i.batchId === batchId && i.productId === productId).promoOff
const voidOne = async (itemId) => ok(await post(A, '/bar/order/void-item', { itemId, quantity: 1, reason: '点错了' }), '退一杯')

before(async () => {
  ctx = await createShops(['A'], '欢乐时光测试')
  ;({ A } = ctx.shops)
  await setModules(ctx.root, A, ['promo'])
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  tables = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'A', start: 1, count: 12, seats: 4 }), '建桌台')
  c.sign = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  c.snack = ok(await post(A, '/bar/category/create', { name: '小食' }), '建分类')
  p.gt = ok(await post(A, '/bar/product/create', { categoryId: c.sign, name: '金汤力', price: 6800 }), '建商品')
  p.negroni = ok(await post(A, '/bar/product/create', { categoryId: c.sign, name: '尼格罗尼', price: 7800 }), '建商品')
  p.fries = ok(await post(A, '/bar/product/create', { categoryId: c.snack, name: '薯条', price: 3800 }), '建商品')
  promo.happy = await create({ name: '欢乐时光', type: 1, rate: 80, categoryIds: [c.sign], startTime: '19:00', endTime: '21:00' })
})
after(async () => { await ctx.cleanup() })

test('① 只给时段里下单的那几轮打折：每样酒摊的钱对；什么时候点"用"都行；之后加单按每一轮自己的时间算', async () => {
  // 18:30 金汤力 1 杯；19:30 金汤力、尼格罗尼各 1 杯；19:45 薯条（小食）；21:30 金汤力 1 杯。合计 320
  const o = await open()
  const b1 = await placeAt(o, at('18:30'), [[p.gt, 1]])
  const b2 = await placeAt(o, at('19:30'), [[p.gt, 1], [p.negroni, 1]])
  const b3 = await placeAt(o, at('19:45'), [[p.fries, 1]])
  const b4 = await placeAt(o, at('21:30'), [[p.gt, 1]])
  // 现在几点点"用"都行（不看现在在不在时段）：只算 19:30 那一轮的两杯招牌，146 打 8 折少收 29.20
  ok(await apply(o, promo.happy), '用欢乐时光')
  assert.deepEqual(await money(o), [32000, 2920, 29080], '应收 290.80')
  assert.deepEqual([await offOf(o, b2, p.gt), await offOf(o, b2, p.negroni)], [1360, 1560], '金汤力摊 13.60、尼格罗尼摊 15.60')
  assert.deepEqual([await offOf(o, b1, p.gt), await offOf(o, b3, p.fries), await offOf(o, b4, p.gt)], [0, 0, 0], '时段外的、小食不打折')
  assert.equal((await info(o)).promoName, '欢乐时光')

  // 退掉 19:30 那杯金汤力：时段里的招牌只剩尼格罗尼，少收 15.60
  await voidOne((await rows(o)).find((i) => i.batchId === b2 && i.productId === p.gt).id)
  assert.deepEqual(await money(o), [25200, 1560, 23640], '应收 236.40')

  // 再点两轮：20:30 的金汤力在时段里，22:00 的尼格罗尼不在。改完时间再加一份薯条，单子一变就按每一轮的时间重算
  const b5 = await placeAt(o, at('20:30'), [[p.gt, 1]])
  const b6 = await placeAt(o, at('22:00'), [[p.negroni, 1]])
  await place(o, [[p.fries, 1]])
  assert.equal(await offOf(o, b5, p.gt), 1360, '20:30 的金汤力打折')
  assert.equal(await offOf(o, b6, p.negroni), 0, '22:00 的尼格罗尼不打')
  // 时段里的招牌：尼格罗尼 78 + 金汤力 68 = 146，少收 29.20
  assert.deepEqual(await money(o), [25200 + 6800 + 7800 + 3800, 2920, 43600 - 2920])
})

test('② 星期几按那一轮的营业日：周五 22:00–02:00 的优惠，营业日周五、凌晨 1 点下的一轮算，营业日周六的不算', async () => {
  const FRI = '2026-11-27'
  const weekday = (date) => { const [y, m, d] = date.split('-').map(Number); return ((new Date(y, m - 1, d).getDay() + 6) % 7) + 1 }
  assert.equal(weekday(FRI), 5, '2026-11-27 是周五')
  promo.friday = await create({ name: '周五深夜', type: 1, rate: 90, days: [5], startTime: '22:00', endTime: '02:00' })
  const o = await open()
  // 周六凌晨 1 点下的单，营业日是周五（往前推 6 小时）；周日凌晨 1 点下的，营业日是周六
  const fri = await placeAt(o, `${addDays(FRI, 1)} 01:00`, [[p.gt, 1]])
  const sat = await placeAt(o, `${addDays(FRI, 2)} 01:00`, [[p.negroni, 1]])
  ok(await apply(o, promo.friday), '用周五深夜')
  assert.deepEqual([await offOf(o, fri, p.gt), await offOf(o, sat, p.negroni)], [680, 0], '只有营业日周五那一轮打 9 折')
  assert.deepEqual(await money(o), [14600, 680, 13920])
  // 营业日周五、晚上 22:00 整（开始那一刻算）也算；营业日周五、凌晨 2:00 整（结束那一刻不算）不算
  const start = await placeAt(o, `${FRI} 22:00`, [[p.fries, 1]])
  const end = await placeAt(o, `${addDays(FRI, 1)} 02:00`, [[p.fries, 1]])
  await place(o, [[p.fries, 1]])
  assert.deepEqual([await offOf(o, start, p.fries), await offOf(o, end, p.fries)], [380, 0], '开始那一刻算、结束那一刻不算')
})

test('③ 限时段的满减只看时段里点的："还差 ¥20 才满 300"；够了才能用', async () => {
  promo.full = await create({ name: '晚场满减', type: 2, threshold: 30000, reduce: 3000, startTime: '19:00', endTime: '21:00' })
  const o = await open()
  // 时段里点了 280（金汤力 3 杯、薯条 2 份），时段外点了 156：合计 436，可时段里只有 280
  const inside = await placeAt(o, at('19:30'), [[p.gt, 3], [p.fries, 2]])
  const outside = await placeAt(o, at('22:00'), [[p.negroni, 2]])
  const r = await apply(o, promo.full)
  failWith(r, PROMO_NOT_QUALIFIED, '时段里的不满 300')
  assert.equal(r.msg, '还差 ¥20 才满 300')
  // 时段里再点一杯金汤力：348，够了
  const more = await placeAt(o, at('20:00'), [[p.gt, 1]])
  ok(await apply(o, promo.full), '时段里够 300 了')
  assert.deepEqual(await money(o), [50400, 3000, 47400])
  const list = await rows(o)
  const offs = list.filter((i) => i.batchId === inside || i.batchId === more).map((i) => i.promoOff)
  assert.equal(offs.reduce((s, x) => s + x, 0), 3000, '减的 30 只摊在时段里点的那几样上')
  assert.ok(offs.every((x) => x > 0))
  assert.equal(list.find((i) => i.batchId === outside).promoOff, 0, '时段外的尼格罗尼不分摊')
})

test('④ 限时段的送酒只送时段里的那杯；几杯里送最便宜的，一样便宜的送最后点的', async () => {
  promo.gift = await create({ name: '晚场赠饮', type: 3, giftProductId: p.gt, startTime: '19:00', endTime: '21:00' })
  const price = async (cents) => ok(await call('PUT', '/bar/product/update', { ...A, body: { id: p.gt, categoryId: c.sign, name: '金汤力', price: cents } }), '改价')
  // 时段外的那杯最便宜（48），时段里的有 68、58、58
  const o = await open()
  await price(4800)
  const cheapOut = await placeAt(o, at('18:00'), [[p.gt, 1]])
  await price(6800)
  const dear = await placeAt(o, at('19:30'), [[p.gt, 1]])
  await price(5800)
  const first58 = await placeAt(o, at('20:00'), [[p.gt, 1]])
  const last58 = await placeAt(o, at('20:30'), [[p.gt, 1]])
  await price(6800)
  ok(await apply(o, promo.gift), '用晚场赠饮')
  const gifted = (await rows(o)).filter((i) => i.giftQuantity > 0).map((i) => i.batchId)
  assert.deepEqual(gifted, [last58], '送的是时段里最便宜的、最后点的那杯')
  assert.ok(![cheapOut, dear, first58].some((b) => gifted.includes(b)))
  assert.deepEqual(await money(o), [4800 + 6800 + 5800, 0, 17400], '送的那杯不收钱，不占单上的优惠位置')

  // 只有时段外点的金汤力：送不了，写原因
  const o2 = await open()
  await placeAt(o2, at('22:30'), [[p.gt, 1]])
  const r = await apply(o2, promo.gift)
  failWith(r, PROMO_NOT_QUALIFIED, '时段外点的不送')
  assert.equal(r.msg, '没有 19:00–21:00 点的金汤力')
})

test('⑤ 并台：并进来的轮次按自己的下单时间算', async () => {
  const to = await open()
  const mine = await placeAt(to, at('19:30'), [[p.gt, 1]])
  ok(await apply(to, promo.happy), '这桌用欢乐时光')
  assert.deepEqual(await money(to), [6800, 1360, 5440])
  const from = await open()
  const early = await placeAt(from, at('20:00'), [[p.negroni, 1]])
  const late = await placeAt(from, at('22:00'), [[p.gt, 1]])
  ok(await post(A, '/bar/order/merge', { fromId: from, toId: to }), '并台')
  assert.deepEqual([await offOf(to, mine, p.gt), await offOf(to, early, p.negroni), await offOf(to, late, p.gt)], [1360, 1560, 0],
    '并进来的 20:00 那一轮打折，22:00 那一轮不打')
  assert.deepEqual(await money(to), [21400, 2920, 18480])
})

test('⑥ 一样"能用的酒"都没有时用不了，写原因；结账页上也写同一句', async () => {
  const o = await open()
  await placeAt(o, at('22:30'), [[p.gt, 1]])
  await placeAt(o, at('19:30'), [[p.fries, 1]])
  const r = await apply(o, promo.happy)
  failWith(r, PROMO_NOT_QUALIFIED, '时段外的招牌、时段里的小食')
  assert.equal(r.msg, '没有 19:00–21:00 点的招牌')
  const usable = ok(await get(A, '/bar/promo/usable', { orderId: o }), '取能用的优惠')
  const happy = usable.find((x) => x.id === promo.happy)
  assert.deepEqual([happy.state, happy.hint, happy.timeText, happy.scopeText], ['no', '没有 19:00–21:00 点的招牌', '每天 19:00–21:00', '招牌'])
  assert.deepEqual(await money(o), [10600, 0, 10600], '没用上，单上一分没动')
})
