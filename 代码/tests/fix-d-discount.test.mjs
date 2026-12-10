// 整改 D 的测试：单上的优惠分三个位置、各记是谁给的（WP-D1）。
// 规矩：手动（打折、减免）、预设优惠（打折、满减）、抹零三个位置；手动和预设二选一，换的时候先确认；抹零谁都能点、不看权限。
// 别人给的手动折扣只有本人、店主、"最多优惠到几折"不高于他的人能改（店主给的只有店主能改）；把折扣改浅不查"最多几折"。
// 退单后手动减免超出给的人的权限，自动降到正好够，记一条（系统做的）；店主给的不降。每改一次留一条（结账页的 logs）。
// 结清记录记下四个人（rate_by、reduce_by、wipe_by、promo_by），反结账记录整条照抄。有套餐的单只打单点部分（整改 C）。
// ① 里交班单每个人那一行要等 D2（交班单按四个人记）；②③ 里用预设优惠要等 D3（按每样酒记 promoOff、存样子、替换要确认）。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules, wipe, sql, addGroupon } from './lib.mjs'

let ctx, A, lead, zhou, jie, free
let tables = []
const p = {}
const t = {}
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const failWith = (r, code, what) => assert.equal(r.code, code, `${what}：应该报 ${code}，实际是 ${r.code} ${r.msg}`)
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const CASH = 3
const PAY_DISCOUNT_LOCKED = 1100005000
const PAY_REPLACES_PROMO = 1100005040
const PAY_DISCOUNT_NOT_YOURS = 1100005041
const PERM_DISCOUNT_FLOOR = 1100007001
const PROMO_REPLACES_MANUAL = 1100015040
const PROMO_REMOVE_DENIED = 1100015041

// 手动折扣：只传折扣和减免（抹零走 wipe）；confirm 是"确认换掉预设优惠"
const discount = (who, orderId, discountRate, reduceAmount = 0, confirm) =>
  post(who, '/bar/pay/discount', { orderId, discountRate, reduceAmount, ...(confirm ? { confirmReplace: true } : {}) })
const info = async (orderId) => ok(await get(A, '/bar/pay/info', { orderId }), '取账')
const pay = (who, orderId, method, amount) => post(who, '/bar/pay/pay', { orderId, method, amount })
// 开一张桌点一轮，回 { id, rows }。lines 是 [[酒, 几份], ...]
const order = async (who, lines) => {
  const id = ok(await post(who, '/bar/order/open', { tableId: tables.shift(), guests: 2 }), '开台')
  ok(await place(who, id, lines), '点单')
  return { id, rows: await rows(id) }
}
const place = (who, orderId, lines) =>
  post(who, '/bar/order/place', { orderId, items: lines.map(([productId, quantity]) => ({ productId, quantity })) })
const rows = async (orderId) => ok(await get(A, '/bar/order/get', { id: orderId }), '取订单').batches.flatMap((b) => b.items)
const itemOf = (o, productId) => o.rows.find((r) => r.productId === productId).id
// 这张单的结清记录（结清、反结账），按先后。直接查库：四个人那几栏接口上不回
const settles = (orderId) => sql(`select id, type, ifnull(ref_id, 0), ifnull(rate_by, 0), ifnull(reduce_by, 0), ifnull(wipe_by, 0), ifnull(promo_by, 0),
    rate_off, reduce_off, promo_off, wipe_off, pay_amount, items from bar_order_settle
    where tenant_id = ${Number(A.tenantId)} and order_id = ${Number(orderId)} and deleted = 0 order by id`)
  .map((line) => {
    const [id, type, refId, rateBy, reduceBy, wipeBy, promoBy, rateOff, reduceOff, promoOff, wipeOff, pay, items] = line.split('\t')
    return { id: +id, type: +type, refId: +refId, rateBy: +rateBy, reduceBy: +reduceBy, wipeBy: +wipeBy, promoBy: +promoBy,
      rateOff: +rateOff, reduceOff: +reduceOff, promoOff: +promoOff, wipeOff: +wipeOff, pay: +pay, items }
  })

before(async () => {
  ctx = await createShops(['A'], '优惠位置测试')
  ;({ A } = ctx.shops)
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  tables = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'A', start: 1, count: 24, seats: 4 }), '建桌台')
  const sign = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  const mk = async (name, price) => ok(await post(A, '/bar/product/create', { categoryId: sign, name, price }), '建商品')
  p.gt = await mk('金汤力', 6800)
  p.old = await mk('古典', 7800)
  p.odd = await mk('零头酒', 6850)
  // 店长最多 7 折；小周最多 9 折；阿杰什么都没开（不能优惠）；"不限"是能优惠到底的员工（不是店主）
  lead = await addStaff(A, '店长老王', { canVoid: true, canGift: true, canRefund: true, canShift: true, canSeeSales: true, discountFloor: 70 })
  zhou = await addStaff(A, '小周', { canVoid: true, canGift: true, canRefund: true, canShift: true, discountFloor: 90 })
  jie = await addStaff(A, '阿杰', {})
  free = await addStaff(A, '不限', { discountFloor: 10 })
})
after(async () => { await ctx.cleanup() })

test('① 三个位置各记是谁：店长打 8 折、小周抹零，结清记录里各记各的；反结账整条照抄；交班单上打折记店长、抹零记小周，反结账再结清后冲平', async () => {
  const o = await order(lead, [[p.odd, 1]]) // 68.50
  ok(await discount(lead, o.id, 80), '店长打 8 折') // 54.80
  ok(await wipe(zhou, o.id, true), '小周抹零') // 54.00
  let i = await info(o.id)
  assert.deepEqual([i.discountRate, i.wipeZero, i.payable, i.discount, i.rateByName, i.wipeByName, i.reduceByName, i.promoByName],
    [80, true, 5400, 1450, '店长老王', '小周', null, null], '抹零不顶掉打折的人')
  assert.deepEqual([i.rateBy, i.wipeBy], [lead.userId, zhou.userId])
  ok(await pay(zhou, o.id, CASH, 5400), '收齐，自动结清')
  let [s] = settles(o.id)
  assert.deepEqual([s.type, s.rateBy, s.reduceBy, s.wipeBy, s.promoBy, s.rateOff, s.reduceOff, s.promoOff, s.wipeOff, s.pay],
    [1, lead.userId, 0, zhou.userId, 0, 1370, 0, 0, 80, 5400], '打折记店长、抹零记小周；五样加起来 = 合计 − 应收')
  // 反结账：冲掉的那条整条照抄（四个人、五样、每样酒）
  ok(await post(A, '/bar/order/reopen', { orderId: o.id }), '店主反结账')
  let v
  ;[s, v] = settles(o.id)
  assert.deepEqual([v.type, v.refId, v.rateBy, v.reduceBy, v.wipeBy, v.promoBy, v.rateOff, v.reduceOff, v.promoOff, v.wipeOff, v.pay],
    [2, s.id, s.rateBy, s.reduceBy, s.wipeBy, s.promoBy, s.rateOff, s.reduceOff, s.promoOff, s.wipeOff, s.pay])
  assert.deepEqual(JSON.parse(v.items), JSON.parse(s.items), '每样酒原样抄')
  assert.ok(JSON.parse(s.items).every((x) => 'promoOff' in x && 'unitPrice' in x), '每样酒带上预设优惠让的、单价')
  ok(await post(A, '/bar/pay/settle', { orderId: o.id }), '什么都不改，再结清')
  assert.equal(settles(o.id).length, 3)
  // 交班单（D2）：每个人那一行按结清记录的四个人记；结清 +、反结账 −、再结清 +，加起来只算一次
  const rep = ok(await get(A, '/bar/shift/current'), '本班的交班单').report
  const op = (who) => rep.operators.find((x) => x.userId === who.userId) || {}
  assert.deepEqual([op(lead).rateOff, op(lead).wipeOff, op(zhou).rateOff, op(zhou).wipeOff], [1370, 0, 0, 80], '打折记店长，抹零记小周')
})

test('② 没有折扣权限的服务员能在用着预设优惠的单上抹零：优惠还在，加单照样重算', async () => {
  await setModules(ctx.root, A, ['promo'])
  t.vip = ok(await post(A, '/bar/promo/create', { name: '熟客 9 折', type: 1, rate: 90 }), '建熟客 9 折（只有店主能用）')
  const o = await order(jie, [[p.odd, 1]]) // 68.50
  ok(await post(A, '/bar/promo/apply', { orderId: o.id, promoId: t.vip }), '店主用熟客 9 折') // 让 6.85，应收 61.65
  ok(await wipe(jie, o.id, true), '阿杰不能优惠，照样能抹零') // 61.00
  let i = await info(o.id)
  assert.deepEqual([i.promoName, i.promoOff, i.discountRate, i.reduceAmount, i.wipeZero, i.payable, i.wipeByName],
    ['熟客 9 折', 685, 100, 0, true, 6100, '阿杰'], '优惠还在，抹零记阿杰')
  ok(await place(jie, o.id, [[p.odd, 1]]), '阿杰再点一杯') // 137.00，让 13.70，123.30 抹成 123
  i = await info(o.id)
  assert.deepEqual([i.promoName, i.promoOff, i.payable], ['熟客 9 折', 1370, 12300], '加单照样按优惠重算')
  ok(await wipe(jie, o.id, false), '阿杰取消抹零')
  assert.equal((await info(o.id)).payable, 12330)
})

test('③ 用着预设优惠时改手动折扣先确认，确认后只剩手动的；预设优惠换掉手动折扣也先确认；动不了、给不出的先说原因，不先问要不要换', async () => {
  const o = await order(lead, [[p.gt, 2]]) // 136
  ok(await post(A, '/bar/promo/apply', { orderId: o.id, promoId: t.vip }), '用熟客 9 折') // 122.40
  // 动不了这条优惠的人：直接说是谁用的，不先出"确认换"（核对 D 第 2 轮：原来先问要不要换，点了确认才被拦）
  t.own = ok(await post(A, '/bar/promo/create', { name: '店主九折', type: 1, rate: 90, positionIds: [] }), '建只有店主能用的优惠')
  const oh = await order(lead, [[p.gt, 2]])
  ok(await post(A, '/bar/promo/apply', { orderId: oh.id, promoId: t.own }), '店主用店主九折')
  const held = await discount(zhou, oh.id, 95)
  failWith(held, PROMO_REMOVE_DENIED, '小周动不了店主用的优惠')
  assert.equal(held.msg, '自动测试用的优惠 · 需相应权限')
  failWith(await discount(zhou, oh.id, 95, 0, true), PROMO_REMOVE_DENIED, '带了确认也一样')
  assert.equal((await info(oh.id)).promoName, '店主九折', '没换成')
  const r = await discount(A, o.id, 95)
  failWith(r, PAY_REPLACES_PROMO, '先报要替换')
  assert.equal(r.msg, '替换「熟客 9 折」 · 应收 ¥129.20', '写清换掉哪一条、换完应收多少')
  let i = await info(o.id)
  assert.deepEqual([i.promoName, i.discountRate, i.payable], ['熟客 9 折', 100, 12240], '没确认什么都没变')
  ok(await discount(A, o.id, 95, 0, true), '确认换')
  i = await info(o.id)
  assert.deepEqual([i.promoId, i.promoName, i.promoOff, i.discountRate, i.reduceAmount, i.payable, i.rateByName],
    [null, null, 0, 95, 0, 12920, '自动测试'], '只剩手动的 9.5 折，没有残留的减免')
  assert.ok((await rows(o.id)).every((x) => x.promoOff === 0), '每样酒的预设优惠清零')
  assert.equal(i.logs[0].text, '熟客 9 折 → 9.5 折', '记一条"互相换掉"')

  // 反过来：店长打了 8 折，小周用他岗位能用的优惠去换：撤不了店长的折扣，直接说是谁给的，不先问要不要换（核对 D 第 2 轮）；
  // 店主能，先报要替换，确认了才换
  t.bar = ok(await post(A, '/bar/promo/create', { name: '调酒师九折', type: 1, rate: 90, positionIds: [zhou.positionId] }), '建小周能用的优惠')
  const o2 = await order(lead, [[p.gt, 2]])
  ok(await discount(lead, o2.id, 80), '店长打 8 折')
  failWith(await post(zhou, '/bar/promo/apply', { orderId: o2.id, promoId: t.bar }), PAY_DISCOUNT_NOT_YOURS, '小周撤不了店长给的 8 折：不先问要不要换')
  failWith(await post(zhou, '/bar/promo/apply', { orderId: o2.id, promoId: t.bar, confirmReplace: true }), PAY_DISCOUNT_NOT_YOURS,
    '带了确认也一样')
  assert.deepEqual([(await info(o2.id)).discountRate, (await info(o2.id)).promoId], [80, null], '没换成')
  failWith(await post(A, '/bar/promo/apply', { orderId: o2.id, promoId: t.bar }), PROMO_REPLACES_MANUAL, '店主：先报要替换店长的 8 折')
  ok(await post(A, '/bar/promo/apply', { orderId: o2.id, promoId: t.bar, confirmReplace: true }), '店主确认换')
  i = await info(o2.id)
  assert.deepEqual([i.promoName, i.discountRate, i.reduceAmount, i.rateByName, i.payable], ['调酒师九折', 100, 0, null, 12240])
  // 能动这条优惠、可这次的折扣自己给不出：先说"最多几折"，不先问要不要换；给得出的才问
  const o3 = await order(zhou, [[p.gt, 2]])
  ok(await post(zhou, '/bar/promo/apply', { orderId: o3.id, promoId: t.bar }), '小周用调酒师九折')
  failWith(await discount(zhou, o3.id, 80), PERM_DISCOUNT_FLOOR, '小周换成 8 折：给不出')
  failWith(await discount(zhou, o3.id, 95), PAY_REPLACES_PROMO, '换成 9.5 折：给得出，先问要不要换')
  assert.equal((await info(o3.id)).promoName, '调酒师九折', '都没换')
})

test('④ 别人给的折扣：服务员、调酒师撤不了店长的 8 折，店长本人、店主能；店主给的只有店主能改；把优惠改浅不看"最多几折"', async () => {
  // 店长的 8 折
  const o = await order(lead, [[p.gt, 2]]) // 136
  ok(await discount(lead, o.id, 80), '店长打 8 折')
  const r = await discount(jie, o.id, 100)
  failWith(r, PAY_DISCOUNT_NOT_YOURS, '服务员撤不了')
  assert.equal(r.msg, '店长老王给的折扣')
  failWith(await discount(zhou, o.id, 100), PAY_DISCOUNT_NOT_YOURS, '调酒师（最多 9 折）撤不了')
  failWith(await discount(zhou, o.id, 90), PAY_DISCOUNT_NOT_YOURS, '也改不了')
  ok(await discount(lead, o.id, 90), '店长本人改浅')
  ok(await discount(A, o.id, 100), '店主能撤')
  assert.deepEqual([(await info(o.id)).discountRate, (await info(o.id)).rateByName], [100, null])
  // 小周给的 9.5 折，店长（权限比他大）能改
  const o2 = await order(zhou, [[p.gt, 2]])
  ok(await discount(zhou, o2.id, 95), '小周打 9.5 折')
  ok(await discount(lead, o2.id, 100), '店长能撤小周的')
  // 店主给的只有店主能改：能优惠到底的员工也不行
  const o3 = await order(lead, [[p.gt, 2]])
  ok(await discount(A, o3.id, 50), '店主打 5 折')
  failWith(await discount(free, o3.id, 60), PAY_DISCOUNT_NOT_YOURS, '能优惠到底的员工也改不了店主的')
  failWith(await discount(lead, o3.id, 100), PAY_DISCOUNT_NOT_YOURS, '店长撤不了店主的')
  // 改浅不看"最多几折"：小周打了 9.5 折，店长在上面再减 20，小周把自己的 9.5 折撤掉（应收变多），不因为"低于 9 折"被拦
  const o4 = await order(zhou, [[p.gt, 2]]) // 136
  ok(await discount(zhou, o4.id, 95), '小周 9.5 折') // 129.20
  ok(await discount(lead, o4.id, 95, 2000), '店长再减 20') // 109.20，店长最多 7 折（95.20）够
  ok(await discount(zhou, o4.id, 100, 2000), '小周撤掉自己的 9.5 折：116 低于 9 折（122.40），但比原来多，照样能撤')
  let i = await info(o4.id)
  assert.deepEqual([i.discountRate, i.reduceAmount, i.payable, i.rateByName, i.reduceByName], [100, 2000, 11600, null, '店长老王'])
  failWith(await discount(zhou, o4.id, 100, 1000), PAY_DISCOUNT_NOT_YOURS, '店长减的 20，小周改不了')
  // 改深照旧按自己的岗位查
  failWith(await discount(lead, o4.id, 70, 2000), PERM_DISCOUNT_FLOOR, '店长自己也不能超过 7 折')
})

test('⑤ 退单后手动减免自动降到给的人的权限里，记一条；店主给的减免不降', async () => {
  // 小周最多 9 折，136 的单减 13.60（正好 9 折）；退掉一杯 68：68 的 9 折是 61.20，减免自动降到 6.80
  const o = await order(zhou, [[p.gt, 2]])
  ok(await discount(zhou, o.id, 100, 1360), '小周减 13.60')
  ok(await post(zhou, '/bar/order/void-item', { itemId: itemOf(o, p.gt), quantity: 1, reason: '客人不要了' }), '退一杯')
  let i = await info(o.id)
  assert.deepEqual([i.total, i.reduceAmount, i.payable, i.reduceByName], [6800, 680, 6120, '小周'])
  const lowered = i.logs.find((x) => x.action === 7)
  assert.ok(lowered, '记了一条自动降')
  assert.deepEqual([lowered.text, lowered.operatorName], ['减 ¥13.60 → 减 ¥6.80', '系统'])
  // 店主给的减免不降，最多减到 0
  const o2 = await order(zhou, [[p.gt, 2]])
  ok(await discount(A, o2.id, 100, 6800), '店主减 68')
  ok(await post(zhou, '/bar/order/void-item', { itemId: itemOf(o2, p.gt), quantity: 1, reason: '客人不要了' }), '退一杯')
  i = await info(o2.id)
  assert.deepEqual([i.total, i.reduceAmount, i.payable], [6800, 6800, 0], '店主不受限，照原样减')
  assert.ok(!i.logs.some((x) => x.action === 7), '没有自动降')
  // 店主把小周的 9 折改浅成 9.5 折、顺手减 5 元（124.20，比 9 折的 122.40 多，算改浅）：之后退单，
  // 店主的减免不按小周的 9 折去降（核对 D 第 2 轮：原来改浅不换 manualFloor，68 的 9.5 折 64.60 减 5 是 59.60，低于 9 折的 61.20，减免被降到 3.40）
  const o3 = await order(zhou, [[p.gt, 2]])
  ok(await discount(zhou, o3.id, 90), '小周打 9 折')
  ok(await discount(A, o3.id, 95, 500), '店主改成 9.5 折、减 5 元')
  ok(await post(zhou, '/bar/order/void-item', { itemId: itemOf(o3, p.gt), quantity: 1, reason: '客人不要了' }), '退一杯')
  i = await info(o3.id)
  assert.deepEqual([i.total, i.discountRate, i.reduceAmount, i.payable, i.reduceByName], [6800, 95, 500, 5960, '自动测试'], '店主的减免不降')
  assert.ok(!i.logs.some((x) => x.action === 7), '没有自动降')
})

test('⑥ 每改一次都留一条：打折、减免、抹零、取消，晚的在前，写清谁改的', async () => {
  const o = await order(zhou, [[p.gt, 2]])
  ok(await discount(zhou, o.id, 95), '打 9.5 折')
  ok(await discount(zhou, o.id, 95, 500), '再减 5 元（还在 9 折以内）')
  ok(await wipe(zhou, o.id, true), '抹零')
  ok(await wipe(zhou, o.id, false), '取消抹零')
  ok(await discount(zhou, o.id, 100, 0), '都撤掉')
  ok(await wipe(zhou, o.id, false), '没变的不记')
  const i = await info(o.id)
  assert.deepEqual(i.logs.map((x) => [x.action, x.text, x.operatorName]), [
    [2, '减免 减 ¥5 → 无', '小周'],
    [1, '打折 9.5 折 → 无', '小周'],
    [3, '取消抹零', '小周'],
    [3, '抹零', '小周'],
    [2, '减免 无 → 减 ¥5', '小周'],
    [1, '打折 无 → 9.5 折', '小周']
  ])
  assert.ok(i.logs.every((x) => typeof x.operatedAt === 'number'))
})

test('⑦ 收过钱以后打折、减免、抹零照旧改不了', async () => {
  const o = await order(zhou, [[p.gt, 2]])
  ok(await pay(zhou, o.id, CASH, 1000), '先收 10 元')
  failWith(await discount(zhou, o.id, 90), PAY_DISCOUNT_LOCKED, '打折')
  failWith(await discount(zhou, o.id, 100, 100), PAY_DISCOUNT_LOCKED, '减免')
  failWith(await wipe(zhou, o.id, true), PAY_DISCOUNT_LOCKED, '抹零')
  failWith(await wipe(jie, o.id, true), PAY_DISCOUNT_LOCKED, '服务员抹零也一样')
  const i = await info(o.id)
  assert.deepEqual([i.discountRate, i.reduceAmount, i.wipeZero, i.payable, i.logs.length], [100, 0, false, 13600, 0])
})

test('⑧ 有套餐的单：手动 8 折只打单点，抹零只抹单点的零头，"最多 9 折"按单点部分查', async () => {
  const set = await addGroupon(A, { platform: 1, type: 1, name: '零头套餐', price: 9950, contents: [{ qty: 1, productIds: [p.old] }] })
  const id = ok(await post(zhou, '/bar/order/open', { tableId: tables.shift(), guests: 2 }), '开台')
  ok(await post(zhou, '/bar/order/place', { orderId: id, items: [{ grouponId: set, quantity: 1 }, { productId: p.odd, quantity: 1 }] }), '套餐 99.50 加零头酒 68.50')
  ok(await discount(A, id, 80), '店主 8 折') // 单点 54.80
  let i = await info(id)
  assert.deepEqual([i.total, i.discount, i.payable], [16800, 1370, 5480 + 9950], '套餐照团购价')
  ok(await wipe(jie, id, true), '抹零') // 单点 54
  i = await info(id)
  assert.deepEqual([i.discount, i.payable], [1450, 5400 + 9950], '只抹单点的 0.80，套餐的 0.50 照收')
  // 小周最多 9 折：单点 136 减 20 是 8.5 折，不行（按整单算是 9.1 折）；9 折能过
  const id2 = ok(await post(zhou, '/bar/order/open', { tableId: tables.shift(), guests: 2 }), '开台')
  ok(await post(zhou, '/bar/order/place', { orderId: id2, items: [{ grouponId: set, quantity: 1 }, { productId: p.gt, quantity: 2 }] }), '套餐加两杯金汤力')
  failWith(await discount(zhou, id2, 100, 2000), PERM_DISCOUNT_FLOOR, '减 20 超了单点部分的 9 折')
  ok(await discount(zhou, id2, 90), '9 折能过')
  assert.equal((await info(id2)).payable, 12240 + 9950)
})

test('⑨ 空单上的折扣也按"最多几折"查：还没点酒的单上小周打不了 1 折、8.5 折，9 折能过，之后点的酒照 9 折算（核对时补的）', async () => {
  // 原来只比"打折减免以后不低于合计 × 9 成"，空单的合计是 0，两边都是 0，什么折扣都放过去，之后点的酒全按它打
  const id = ok(await post(zhou, '/bar/order/open', { tableId: tables.shift(), guests: 2 }), '开台，还没点酒')
  const r = await discount(zhou, id, 10)
  failWith(r, PERM_DISCOUNT_FLOOR, '空单上打 1 折')
  assert.equal(r.msg, '你的岗位最多只能优惠到 9 折')
  failWith(await discount(zhou, id, 85), PERM_DISCOUNT_FLOOR, '8.5 折也不行')
  assert.deepEqual([(await info(id)).discountRate, (await info(id)).logs.length], [100, 0], '没打上')
  ok(await discount(zhou, id, 90), '9 折能过')
  ok(await place(zhou, id, [[p.gt, 2]]), '再点两杯')
  assert.deepEqual([(await info(id)).discountRate, (await info(id)).payable], [90, 12240], '之后点的酒照 9 折算')
  // 酒全送掉、单点部分又是 0 时照样拦（店主、"不限"的人不受限）
  const o = await order(zhou, [[p.gt, 1]])
  ok(await post(zhou, '/bar/order/gift-item', { itemId: itemOf(o, p.gt), quantity: 1, reason: '熟客' }), '送掉')
  failWith(await discount(zhou, o.id, 50), PERM_DISCOUNT_FLOOR, '全送掉的单上打 5 折')
  ok(await discount(free, o.id, 50), '"不限"的员工能')
})
