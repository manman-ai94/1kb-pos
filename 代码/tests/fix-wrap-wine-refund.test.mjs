// 收尾后（用户定的"照推荐堵上"）：存了酒以后"退钱"的口子。
// 原来只堵了退单：已结清的单不反结账、直接按杯退款，能把存着那瓶的钱退掉，酒照样存着、客人照样取得走；
// 先按杯退掉这瓶的钱，再从单上存，也存得进。
// 现在已结清的单上，按杯退把一杯的钱退满了、退套餐券那一份套餐下面的杯，算从单上"拿掉"了：
// - 退完单上这款酒（这个规格）还剩的份数 = 点的 − 退单的 − 以前按杯退满了钱的杯 − 以前退了券的套餐杯 − 这一次的，
//   不能比从这张单（和并进来的单）存起来的瓶数少（作废的不算，取完的算）。
//   还存着的：店主看到"先在存酒里作废再退款"，别人（作废不了）看到"请店主在存酒里作废后再退款"；退券是"…再退券"。
//   取走了的（作废不了）：按杯退报"存的酒已经取走了，退不了这么多"（少退一点照常能退），退券报"…退不了券"。
// - 2026-12-02 用户照推荐定的：按杯只退一部分（补偿）不算拿掉：存着的照常能补偿、酒照样存着，补偿过的照样能从单上存；
//   同一杯分几笔退（客人各付各的），几笔加起来退满了才算一杯：退满的那一笔被拦，前面几笔照常退。
//   （原来一杯只要按杯退过钱就算拿掉了，报错后半句叫人"只退一部分选按比例"，现在去掉了）
// - 在单上存酒、"可存几瓶"也扣掉拿掉的杯：先按杯退满钱再存，存不进；扣到 0 的照样列着（商家端写"已退款"），带着拿掉了几份。
//   存酒页"新增存酒"（不带单号）不管退没退过款都能存：只堵了从单上存这一个入口（用户 12-02 定的，靠交班单和存酒记录事后查）。
// - 按比例退款、代金券退券不拦（不对应哪一瓶）；没结清的单（反结账中）退款不拦（收错改回，客人还得付）。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules, addGroupon, payGroupon, rid } from './lib.mjs'

const WINE_ORDER_EXCEEDED = 1100011010
const WINE_REFUND_STORED = 1100011025
const WINE_COUPON_STORED = 1100011026
const WINE_REFUND_TAKEN = 1100011027
const WINE_COUPON_TAKEN = 1100011028
const OWNER_ONLY = 1100017000
const CASH = 3
// 存酒的状态：0 在存 2 已作废
const STORED = 0
const VOIDED = 2

let ctx, A, cashier, jie
const p = {}
const tables = []
let setId = 0
let voucherId = 0

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const failWith = (r, code, what) => assert.equal(r.code, code, `${what}：应该报 ${code}，实际是 ${r.code} ${r.msg}`)
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const table = () => { const id = tables.shift(); assert.ok(id, '桌台不够用了'); return id }
const WANG = { customerName: '王先生', customerPhone: '13800006621' }
const cups = (...pairs) => pairs.map(([itemId, quantity]) => ({ itemId, quantity }))

// 店主开一张桌、点几样，回单号
const openWith = async (lines) => {
  const id = ok(await post(A, '/bar/order/open', { tableId: table(), guests: 2 }), '开台')
  ok(await post(A, '/bar/order/place', { orderId: id, items: lines }), '点单')
  return id
}
const items = async (orderId) => ok(await get(A, '/bar/order/get', { id: orderId }), '取订单').batches.flatMap((b) => b.items)
const lineOf = async (orderId, productId) => (await items(orderId)).find((x) => x.productId === productId && x.kind !== 2)
const info = async (orderId) => ok(await get(A, '/bar/pay/info', { orderId }), '取账')
// 收一笔现金，回这一笔收款的编号
const payCash = async (orderId, amount) => ok(await post(A, '/bar/pay/pay', { orderId, method: CASH, amount, requestId: rid() }), '收现金')
// 收银（岗位只开了退款）退一笔钱；extra 里带 lines（按杯退）、prorate（按比例）、requestId（测原样再点）
const refund = (paymentId, amount, extra = {}) => refundBy(cashier, paymentId, amount, extra)
const refundBy = (who, paymentId, amount, extra = {}) =>
  post(who, '/bar/pay/refund', { paymentId, amount, reason: '客人不满意', requestId: rid(), ...extra })
// 阿杰（什么权限都没开）从单上存一瓶：store 原样回接口的结果，storeOn 存不进直接报错
const store = (orderId, productId, extra = {}) =>
  post(jie, '/bar/wine/store', { ...WANG, orderId, productId, remain: 100, count: 1, days: 30, requestId: rid(), ...extra })
const storeOn = async (orderId, productId, extra = {}) => ok(await store(orderId, productId, extra), '从单上存酒')
// 在单上存酒的面板上，这款酒"可存几瓶"（单上没列出来的当 0）
const room = async (orderId, productId) => {
  const x = await row(orderId, productId)
  return x ? x.quantity - x.stored : 0
}
// 在单上存酒的面板上，这款酒那一行（没列出来是 undefined）
const row = async (orderId, productId) =>
  ok(await get(jie, '/bar/wine/order-items', { orderId }), '取单上能存的酒').products.find((y) => y.productId === productId)
const wineStatus = async (id) => ok(await get(A, '/bar/wine/get', { id }), '店主看这瓶').status
const voidWine = async (id) => ok(await post(A, '/bar/wine/void', { id, reason: '客人不要了' }), '店主作废')

before(async () => {
  ctx = await createShops(['A'], '存了再退款测试')
  ;({ A } = ctx.shops)
  await setModules(ctx.root, A, ['wine'])
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  tables.push(...ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'R', start: 1, count: 40, seats: 4 }), '建桌台'))
  const cat = ok(await post(A, '/bar/category/create', { name: '威士忌' }), '建分类')
  p.mac = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '麦卡伦 12 年', price: 128000 }), '建商品')
  p.gt = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建商品')
  setId = await addGroupon(A, { platform: 1, type: 1, name: '威士忌套餐', price: 99900, contents: [{ qty: 1, productIds: [p.mac] }, { qty: 1, productIds: [p.gt] }] })
  voucherId = await addGroupon(A, { platform: 1, type: 2, name: '500 代 600', price: 50000, face: 60000 })
  // 收银：岗位只开了退款
  cashier = await addStaff(A, '收银', { canRefund: true })
  jie = await addStaff(A, '阿杰', { extPerms: { tableWineStoreOther: true } })
})
after(async () => { await ctx.cleanup() })

test('① 结清后存了 1 瓶：按杯退这瓶被拦，钱一分没动；店主在存酒里作废以后，原样再点（同一个操作编号）能退，再点一次不多退', async () => {
  const o = await openWith([{ productId: p.mac, quantity: 1 }])
  const pay = await payCash(o, 128000)
  assert.equal((await info(o)).status, 1, '收齐结清')
  const mac = await lineOf(o, p.mac)
  const [w] = await storeOn(o, p.mac)
  const requestId = rid()
  const send = () => refund(pay, 128000, { lines: cups([mac.id, 1]), requestId })
  const r = await send()
  failWith(r, WINE_REFUND_STORED, '按杯退存着的那瓶')
  // 收银作废不了存酒（只有店主能）：叫他请店主来作废，不叫他自己去存酒里找
  assert.equal(r.msg, '麦卡伦 12 年 存着酒（王先生 · 尾号 6621），请店主在存酒里作废后再退款')
  failWith(await post(cashier, '/bar/wine/void', { id: w, reason: '客人不要了' }), OWNER_ONLY, '收银自己作废')
  // 店主自己退，看到的是"先在存酒里作废"
  const own = await refundBy(A, pay, 128000, { lines: cups([mac.id, 1]) })
  failWith(own, WINE_REFUND_STORED, '店主按杯退存着的那瓶')
  assert.equal(own.msg, '麦卡伦 12 年 存着酒（王先生 · 尾号 6621），先在存酒里作废再退款')
  const i = await info(o)
  assert.deepEqual([i.refunded, i.refunds.length, i.status], [0, 0, 1], '钱一分没动、没记退款，单子还是结清的')
  assert.equal(await wineStatus(w), STORED, '那瓶还存着')
  await voidWine(w)
  const id1 = ok(await send(), '作废以后原样再点')
  assert.equal(ok(await send(), '回包丢了再点一次'), id1, '同一个编号只退一次')
  assert.equal((await info(o)).refunded, 128000)
  assert.equal(await wineStatus(w), VOIDED)
  assert.equal(await room(o, p.mac), 0, '退了钱的那瓶不能再存')
})

test('② 存的酒客人已经取走了：按杯退满这瓶的钱报"退不了这么多"（取完的作废不了）；少退一点（补偿）照常，按比例照常', async () => {
  const o = await openWith([{ productId: p.mac, quantity: 1 }])
  const pay = await payCash(o, 128000)
  const mac = await lineOf(o, p.mac)
  const [w] = await storeOn(o, p.mac)
  ok(await post(jie, '/bar/wine/take', { id: w, remainAfter: 0, customerPhone: WANG.customerPhone }), '客人取完')
  const TAKEN = '麦卡伦 12 年 存的酒已经取走了，退不了这么多'
  const r = await refund(pay, 128000, { lines: cups([mac.id, 1]) })
  failWith(r, WINE_REFUND_TAKEN, '按杯退满取走了的那瓶')
  assert.equal(r.msg, TAKEN)
  const own = await refundBy(A, pay, 128000, { lines: cups([mac.id, 1]) })
  failWith(own, WINE_REFUND_TAKEN, '店主按杯退满')
  assert.equal(own.msg, TAKEN, '店主看到的也一样（取完的谁都作废不了）')
  assert.equal((await info(o)).refunded, 0, '钱一分没动')
  // 少退一点就是补偿：按杯补偿 100 照常（钱没退满，不算拿掉这瓶）
  ok(await refundBy(A, pay, 10000, { lines: cups([mac.id, 1]) }), '店主按杯补偿 100')
  // 接着按杯退剩下的 1180，加起来就把这瓶的钱退满了：照样拦
  const rest = await refund(pay, 118000, { lines: cups([mac.id, 1]) })
  failWith(rest, WINE_REFUND_TAKEN, '按杯接着退满')
  assert.equal(rest.msg, TAKEN)
  ok(await refund(pay, 10000, { prorate: true }), '按比例再补偿 100 照常')
  assert.equal((await info(o)).refunded, 20000, '两次补偿都退了，退满的那一下没动钱')
  // 单上 2 瓶、存了 1 瓶取走了：勾 2 瓶退满被拦，只勾 1 瓶（没存的那瓶）照常；再退满剩下那瓶被拦，补偿照常
  const o2 = await openWith([{ productId: p.mac, quantity: 2 }])
  const pay2 = await payCash(o2, 256000)
  const mac2 = await lineOf(o2, p.mac)
  const [w2] = await storeOn(o2, p.mac)
  ok(await post(jie, '/bar/wine/take', { id: w2, remainAfter: 0, customerPhone: WANG.customerPhone }), '客人取完')
  const both = await refund(pay2, 256000, { lines: cups([mac2.id, 2]) })
  failWith(both, WINE_REFUND_TAKEN, '勾 2 瓶退满')
  assert.equal(both.msg, TAKEN)
  ok(await refund(pay2, 128000, { lines: cups([mac2.id, 1]) }), '只勾 1 瓶（没存的那瓶）照常')
  failWith(await refund(pay2, 128000, { lines: cups([mac2.id, 1]) }), WINE_REFUND_TAKEN, '再退满剩下那瓶（取走的那瓶）')
  ok(await refund(pay2, 100, { lines: cups([mac2.id, 1]) }), '取走的那瓶按杯补偿 1 元照常')
  assert.equal((await info(o2)).refunded, 128100)
})

test('③ 单上 2 瓶存 1 瓶：按杯退 1 瓶能退（还剩 1 瓶对得上存的），再退满 1 瓶被拦；存着那瓶补偿照常', async () => {
  const o = await openWith([{ productId: p.mac, quantity: 2 }])
  const pay = await payCash(o, 256000)
  const mac = await lineOf(o, p.mac)
  const [w] = await storeOn(o, p.mac)
  ok(await refund(pay, 128000, { lines: cups([mac.id, 1]) }), '按杯退没存的那一瓶')
  failWith(await refund(pay, 128000, { lines: cups([mac.id, 1]) }), WINE_REFUND_STORED, '再退满存着的那一瓶')
  assert.equal((await info(o)).refunded, 128000, '只退了第一瓶')
  ok(await refund(pay, 10000, { lines: cups([mac.id, 1]) }), '存着那瓶按杯补偿 100 照常')
  assert.equal((await info(o)).refunded, 138000)
  assert.equal(await wineStatus(w), STORED, '酒还存着')
})

test('④ 先按杯退满了钱再从单上存：退了钱的那瓶存不进，"可存几瓶"跟着扣；存酒页新增（不带单号）照常', async () => {
  // 1 瓶：退掉这瓶的钱以后可存 0，存不进
  const o = await openWith([{ productId: p.mac, quantity: 1 }])
  const pay = await payCash(o, 128000)
  const mac = await lineOf(o, p.mac)
  assert.equal(await room(o, p.mac), 1, '退之前可存 1 瓶')
  assert.equal((await row(o, p.mac)).refunded, 0, '还没退过款')
  ok(await refund(pay, 128000, { lines: cups([mac.id, 1]) }), '按杯退这瓶')
  assert.equal(await room(o, p.mac), 0, '退了钱的那瓶可存 0')
  const x = await row(o, p.mac)
  assert.deepEqual([x.quantity, x.stored, x.refunded], [0, 0, 1], '退了钱的那瓶照样列着（商家端写"已退款"，不从列表里消失）')
  failWith(await store(o, p.mac), WINE_ORDER_EXCEEDED, '先退钱再存')
  // 存酒页"新增存酒"不带单号（从酒单选、自带酒手填）：不管退没退过款都能存。只堵了从单上存这一个入口，
  // 靠交班单和存酒记录事后查（用户 12-02 照推荐定的，不改代码；这里守着别被顺手堵上）
  const fresh = (extra) => post(jie, '/bar/wine/store', { ...WANG, remain: 100, count: 1, days: 30, requestId: rid(), ...extra })
  ok(await fresh({ productId: p.mac }), '存酒页新增（从酒单选）')
  ok(await fresh({ productName: '山崎 12 年' }), '存酒页新增（自带酒手填）')
  // 2 瓶：退掉 1 瓶的钱，还能存 1 瓶；存满以后再存不进
  const o2 = await openWith([{ productId: p.mac, quantity: 2 }])
  const pay2 = await payCash(o2, 256000)
  const mac2 = await lineOf(o2, p.mac)
  ok(await refund(pay2, 128000, { lines: cups([mac2.id, 1]) }), '按杯退 1 瓶')
  assert.equal(await room(o2, p.mac), 1, '还能存没退钱的那 1 瓶')
  await storeOn(o2, p.mac)
  assert.equal(await room(o2, p.mac), 0, '存满了')
  const y = await row(o2, p.mac)
  assert.deepEqual([y.quantity, y.stored, y.refunded], [1, 1, 1], '一瓶存了、一瓶退了钱')
  failWith(await store(o2, p.mac), WINE_ORDER_EXCEEDED, '退了钱的那瓶存不进')
})

test('⑤ 客人各付各的：同一瓶分几笔按杯退，退满了才算拿掉（第一笔照常退，退满的第二笔被拦）；分几笔退满的只算一瓶', async () => {
  // 一瓶 1280，两位客人各付 640。存了这瓶：第一笔按杯退这瓶（这一笔只退得了 640，没退满）照常，酒还存着；
  // 第二笔接着按杯退，就把这瓶的钱退满了：被拦，钱一分没动；第二笔改按比例照常
  const o = await openWith([{ productId: p.mac, quantity: 1 }])
  const pays = [await payCash(o, 64000), await payCash(o, 64000)]
  assert.equal((await info(o)).status, 1, '收齐结清')
  const mac = await lineOf(o, p.mac)
  const [w] = await storeOn(o, p.mac)
  ok(await refund(pays[0], 64000, { lines: cups([mac.id, 1]) }), '第一笔：退这瓶的一半')
  assert.equal(await wineStatus(w), STORED, '没退满，酒还存着')
  const second = await refund(pays[1], 64000, { lines: cups([mac.id, 1]) })
  failWith(second, WINE_REFUND_STORED, '第二笔：接着退就退满了')
  assert.equal(second.msg, '麦卡伦 12 年 存着酒（王先生 · 尾号 6621），请店主在存酒里作废后再退款')
  assert.equal((await info(o)).refunded, 64000, '第二笔一分没动')
  // 1.0.8 必改 14（P0）：第二笔改按比例退满同样退光整瓶，必须拦截防白嫖；部分补偿（如 100 元）照常放行
  failWith(await refund(pays[1], 64000, { prorate: true }), WINE_REFUND_STORED, '第二笔按比例退满存酒同样被拦')
  ok(await refund(pays[1], 10000, { prorate: true }), '第二笔按比例部分补偿照常')
  assert.equal(await wineStatus(w), STORED, '酒还存着')
  // 没存的：退了第一笔里的这瓶（只退了一半）照样能存；第二笔接着退满了，就存不进了
  const o2 = await openWith([{ productId: p.mac, quantity: 1 }])
  const pays2 = [await payCash(o2, 64000), await payCash(o2, 64000)]
  const mac2 = await lineOf(o2, p.mac)
  ok(await refund(pays2[0], 64000, { lines: cups([mac2.id, 1]) }), '第一笔：退这瓶的一半')
  const half = await row(o2, p.mac)
  assert.deepEqual([half.quantity, half.stored, half.refunded], [1, 0, 0], '没退满不算退掉，照样可存 1 瓶')
  ok(await refund(pays2[1], 64000, { lines: cups([mac2.id, 1]) }), '第二笔：接着退满')
  const full = await row(o2, p.mac)
  assert.deepEqual([full.quantity, full.stored, full.refunded], [0, 0, 1], '两笔加起来退满了，算退掉 1 瓶')
  failWith(await store(o2, p.mac), WINE_ORDER_EXCEEDED, '退满了钱的那瓶')
  // 两瓶 2560，四位客人各付 640：第一笔、第二笔接着退同一瓶（只算一瓶），还能存另一瓶；
  // 存了以后，第三笔按杯退的是存着那瓶的一半（没退满）照常，第四笔接着退满被拦、按比例照常
  const o3 = await openWith([{ productId: p.mac, quantity: 2 }])
  const pays3 = []
  for (let k = 0; k < 4; k++) pays3.push(await payCash(o3, 64000))
  assert.equal((await info(o3)).status, 1, '收齐结清')
  const mac3 = await lineOf(o3, p.mac)
  ok(await refund(pays3[0], 64000, { lines: cups([mac3.id, 1]) }), '第一笔：退第一瓶的一半')
  assert.equal(await room(o3, p.mac), 2, '第一瓶还没退满，两瓶都能存')
  ok(await refund(pays3[1], 64000, { lines: cups([mac3.id, 1]) }), '第二笔：接着退第一瓶剩下的一半')
  assert.equal(await room(o3, p.mac), 1, '同一瓶分两笔退满只算一瓶')
  const [w3] = await storeOn(o3, p.mac)
  ok(await refund(pays3[2], 64000, { lines: cups([mac3.id, 1]) }), '第三笔：存着那瓶退一半（没退满）照常')
  failWith(await refund(pays3[3], 64000, { lines: cups([mac3.id, 1]) }), WINE_REFUND_STORED, '第四笔：接着退满存着的那瓶')
  // 1.0.8 必改 14（P0）：第四笔改按比例退光同样被存酒钩子拦下；部分补偿放行
  failWith(await refund(pays3[3], 64000, { prorate: true }), WINE_REFUND_STORED, '第四笔按比例退满存酒被拦')
  ok(await refund(pays3[3], 10000, { prorate: true }), '第四笔按比例部分补偿照常')
  assert.equal(await wineStatus(w3), STORED, '酒还存着')
  assert.equal((await info(o3)).refunded, 202000)
})

test('⑥ 并台：从并走的单上存的也算；先按杯退满了钱再从并进去的单上存，存不进', async () => {
  const o1 = await openWith([{ productId: p.mac, quantity: 1 }])
  await storeOn(o1, p.mac)
  const o2 = await openWith([{ productId: p.gt, quantity: 1 }])
  ok(await post(A, '/bar/order/merge', { fromId: o1, toId: o2 }), '并台')
  const pay = await payCash(o2, 134800)
  assert.equal((await info(o2)).status, 1, '收齐结清')
  const mac = await lineOf(o2, p.mac)
  const gt = await lineOf(o2, p.gt)
  failWith(await refund(pay, 128000, { lines: cups([mac.id, 1]) }), WINE_REFUND_STORED, '在并进去的单上按杯退那瓶')
  ok(await refund(pay, 6800, { lines: cups([gt.id, 1]) }), '按杯退没存的金汤力照常')
  // 反过来：并台、结清、按杯退了麦卡伦，再从这张单存，存不进
  const o3 = await openWith([{ productId: p.mac, quantity: 1 }])
  const o4 = await openWith([{ productId: p.gt, quantity: 1 }])
  ok(await post(A, '/bar/order/merge', { fromId: o3, toId: o4 }), '并台')
  const pay4 = await payCash(o4, 134800)
  const mac4 = await lineOf(o4, p.mac)
  ok(await refund(pay4, 128000, { lines: cups([mac4.id, 1]) }), '按杯退并进来的麦卡伦')
  assert.equal(await room(o4, p.mac), 0, '退了钱的那瓶可存 0')
  failWith(await store(o4, p.mac), WINE_ORDER_EXCEEDED, '先退钱再存')
})

test('⑦ 团购套餐里的那瓶存了：结清后退这张套餐券被拦（写清是哪个套餐里的哪一杯）；作废以后原样再点能退；退了券的那份不能再存', async () => {
  const o = await openWith([{ grouponId: setId, quantity: 1 }])
  const setRow = (await items(o)).find((x) => x.kind === 1)
  assert.ok(setRow, '单上有套餐那一行')
  const coupon = ok(await payGroupon(A, { orderId: o, type: 1, itemId: setRow.id, count: 1 }), '收套餐券')
  assert.equal((await info(o)).status, 1, '收了券就结清')
  const [w] = await storeOn(o, p.mac)
  const requestId = rid()
  const send = () => post(cashier, '/bar/pay/refund', { paymentId: coupon, amount: 99900, reason: '收错了', requestId })
  const r = await send()
  failWith(r, WINE_COUPON_STORED, '退套餐券（里面的麦卡伦存起来了）')
  assert.equal(r.msg, '威士忌套餐里的麦卡伦 12 年 存着酒（王先生 · 尾号 6621），请店主在存酒里作废后再退券')
  const own = await post(A, '/bar/pay/refund', { paymentId: coupon, amount: 99900, reason: '收错了', requestId: rid() })
  failWith(own, WINE_COUPON_STORED, '店主退这张券')
  assert.equal(own.msg, '威士忌套餐里的麦卡伦 12 年 存着酒（王先生 · 尾号 6621），先在存酒里作废再退券')
  assert.equal((await info(o)).refunded, 0, '券没退')
  await voidWine(w)
  ok(await send(), '作废以后原样再点能退券')
  assert.equal((await info(o)).refunded, 99900)
  assert.equal(await room(o, p.mac), 0, '退了券的那份套餐里的酒不能再存')
  const refundedMac = await row(o, p.mac)
  assert.deepEqual(
    {
      productId: refundedMac.productId,
      productName: refundedMac.productName,
      specText: refundedMac.specText,
      picUrl: refundedMac.picUrl,
      quantity: refundedMac.quantity,
      stored: refundedMac.stored,
      refunded: refundedMac.refunded,
      left: refundedMac.left,
    },
    { productId: p.mac, productName: '麦卡伦 12 年', specText: null, picUrl: null, quantity: 0, stored: 0, refunded: 1, left: 0 },
    '退了券的那杯照样列着，带着退款拿掉了 1 份（商家端写"已退款"）',
  )
  failWith(await store(o, p.mac), WINE_ORDER_EXCEEDED, '退了券再存')
  // 套餐里那瓶存了、客人又取走了：退券报"退不了券"（取完的作废不了；券只能整张退，改不了金额）
  const o2 = await openWith([{ grouponId: setId, quantity: 1 }])
  const setRow2 = (await items(o2)).find((x) => x.kind === 1)
  const coupon2 = ok(await payGroupon(A, { orderId: o2, type: 1, itemId: setRow2.id, count: 1 }), '收套餐券')
  const [w2] = await storeOn(o2, p.mac)
  ok(await post(jie, '/bar/wine/take', { id: w2, remainAfter: 0, customerPhone: WANG.customerPhone }), '客人取完')
  const taken = await post(A, '/bar/pay/refund', { paymentId: coupon2, amount: 99900, reason: '收错了', requestId: rid() })
  failWith(taken, WINE_COUPON_TAKEN, '退券（套餐里那瓶取走了）')
  assert.equal(taken.msg, '威士忌套餐里的麦卡伦 12 年 存的酒已经取走了，退不了券')
  assert.equal((await info(o2)).refunded, 0, '券没退')
})

test('⑧ 代金券不对应哪样酒：存了酒以后，结清后整张退代金券照常退', async () => {
  const o = await openWith([{ productId: p.mac, quantity: 1 }])
  const voucher = ok(await payGroupon(A, { orderId: o, type: 2, grouponId: voucherId, count: 1 }), '记一张代金券')
  await payCash(o, (await info(o)).remaining)
  assert.equal((await info(o)).status, 1, '收齐结清')
  const [w] = await storeOn(o, p.mac)
  ok(await refund(voucher, 50000), '整张退代金券')
  assert.equal(await wineStatus(w), STORED, '酒还存着')
})

test('⑨ 按比例部分补偿不拦，按比例退光存酒必拦（1.0.8 P0 防白嫖）；反结账中退款不拦（收错改回，客人还得付）', async () => {
  const o = await openWith([{ productId: p.mac, quantity: 1 }])
  const pay = await payCash(o, 128000)
  const [w] = await storeOn(o, p.mac)
  ok(await refund(pay, 20000, { prorate: true }), '按比例部分补偿 200 元照常')
  failWith(await refund(pay, 108000, { prorate: true }), WINE_REFUND_STORED, '按比例把存酒退光必须拦截')
  assert.equal(await wineStatus(w), STORED, '酒还存着')
  // 反结账中（没结清）的退款是收错改回：不拦，单子还差这么多，客人还得付
  const o2 = await openWith([{ productId: p.mac, quantity: 1 }])
  const pay2 = await payCash(o2, 128000)
  await storeOn(o2, p.mac)
  ok(await post(A, '/bar/order/reopen', { orderId: o2 }), '反结账')
  ok(await refund(pay2, 128000), '反结账中退款')
  const i = await info(o2)
  assert.deepEqual([i.status, i.remaining], [0, 128000], '没结清，还差 1280')
})

test('⑩ 存酒模块关掉以后（开过）照样拦：关了以后存着的酒照样能取', async () => {
  const o = await openWith([{ productId: p.mac, quantity: 1 }])
  const pay = await payCash(o, 128000)
  const mac = await lineOf(o, p.mac)
  await storeOn(o, p.mac)
  await setModules(ctx.root, A, ['wine'], false)
  try {
    failWith(await refund(pay, 128000, { lines: cups([mac.id, 1]) }), WINE_REFUND_STORED, '关了存酒以后按杯退')
  } finally {
    await setModules(ctx.root, A, ['wine'])
  }
})

test('⑪ 同一张单上同时存酒和按杯退这瓶：要么存成了退不了，要么退成了存不了，不会两样都成', async () => {
  // 两边都是先锁这张单，谁先锁到谁先做。同时发的时候存酒常常先锁到，所以单数回先发退款、双数回先发存酒，
  // 另一边隔 0 到 15 毫秒再发（试的时候隔几毫秒就两种先后都有）。哪一边先都行，只是不能两样都成
  const sleep = (ms) => new Promise((done) => setTimeout(done, ms))
  for (let k = 0; k < 8; k++) {
    const o = await openWith([{ productId: p.mac, quantity: 1 }])
    const pay = await payCash(o, 128000)
    const mac = await lineOf(o, p.mac)
    const refundFirst = k % 2 === 0
    const gap = [0, 5, 10, 15][Math.floor(k / 2)]
    const [s, r] = await Promise.all([
      (refundFirst ? sleep(gap) : Promise.resolve()).then(() => store(o, p.mac)),
      (refundFirst ? Promise.resolve() : sleep(gap)).then(() => refund(pay, 128000, { lines: cups([mac.id, 1]) }))
    ])
    const stored = s.code === 0
    const refunded = r.code === 0
    assert.notEqual(stored, refunded, `第 ${k + 1} 回只能成一样：存酒 ${s.code} ${s.msg}；退款 ${r.code} ${r.msg}`)
    if (stored) failWith(r, WINE_REFUND_STORED, `第 ${k + 1} 回存成了，退款被拦`)
    else failWith(s, WINE_ORDER_EXCEEDED, `第 ${k + 1} 回退成了，存不进`)
    assert.equal((await info(o)).refunded, refunded ? 128000 : 0, '钱跟结果对得上')
    const left = ok(await get(jie, '/bar/wine/order-items', { orderId: o }), '取单上能存的酒').products.find((x) => x.productId === p.mac)
    assert.equal(left ? left.stored : 0, stored ? 1 : 0, '存进去的瓶数跟结果对得上')
  }
})

test('⑫ 补偿（按杯只退一部分钱）不算退掉这瓶：存着的照常补偿、酒还存着；补偿过的照样能从单上存；要退满照样先作废', async () => {
  // 单上只有 1 瓶（商家端退款面板打开时默认按杯勾着这瓶），存了，店主按杯补偿 100：照常退，酒还存着
  const o = await openWith([{ productId: p.mac, quantity: 1 }])
  const pay = await payCash(o, 128000)
  const mac = await lineOf(o, p.mac)
  const [w] = await storeOn(o, p.mac)
  ok(await refundBy(A, pay, 10000, { lines: cups([mac.id, 1]) }), '存着的那瓶按杯补偿 100')
  assert.equal((await info(o)).refunded, 10000)
  assert.equal(await wineStatus(w), STORED, '酒还存着')
  const x0 = await row(o, p.mac)
  assert.deepEqual([x0.quantity, x0.stored, x0.refunded], [1, 1, 0], '补偿不算退掉：单上还是 1 瓶、存了 1 瓶，不写"已退款"')
  // 接着按杯退剩下的 1180，就把这瓶的钱退满了：照样先作废
  const r = await refundBy(A, pay, 118000, { lines: cups([mac.id, 1]) })
  failWith(r, WINE_REFUND_STORED, '接着按杯退满')
  assert.equal(r.msg, '麦卡伦 12 年 存着酒（王先生 · 尾号 6621），先在存酒里作废再退款')
  assert.equal((await info(o)).refunded, 10000, '退满的那一下钱没动')
  ok(await refundBy(A, pay, 10000, { prorate: true }), '按比例再补偿 100 照常')
  assert.equal(await wineStatus(w), STORED, '酒还存着')
  // 没存的单按杯补偿 100：这瓶照样能存（存酒面板照样"可存 1 瓶"，不写"已退款"）
  const o2 = await openWith([{ productId: p.mac, quantity: 1 }])
  const pay2 = await payCash(o2, 128000)
  const mac2 = await lineOf(o2, p.mac)
  ok(await refund(pay2, 10000, { lines: cups([mac2.id, 1]) }), '按杯补偿 100')
  const x = await row(o2, p.mac)
  assert.deepEqual([x.quantity, x.stored, x.refunded], [1, 0, 0], '补偿过的照样可存 1 瓶，不算退款拿掉')
  const [w2] = await storeOn(o2, p.mac)
  assert.equal(await room(o2, p.mac), 0, '存满了')
  // 存了以后再补偿一点照常；接着把钱退满被拦（收银看到"请店主在存酒里作废后再退款"）
  ok(await refund(pay2, 10000, { lines: cups([mac2.id, 1]) }), '存了以后再按杯补偿 100')
  const rest = await refund(pay2, 108000, { lines: cups([mac2.id, 1]) })
  failWith(rest, WINE_REFUND_STORED, '退满补偿过、又存起来的那瓶')
  assert.equal(rest.msg, '麦卡伦 12 年 存着酒（王先生 · 尾号 6621），请店主在存酒里作废后再退款')
  assert.equal(await wineStatus(w2), STORED)
  assert.equal((await info(o2)).refunded, 20000)
})
