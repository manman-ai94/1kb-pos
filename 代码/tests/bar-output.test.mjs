// 出品数量统计的测试。重点：退的不算、送的算但单独数、存酒取酒不算；按班只数这一班的；别家店看不到。
// 整改 A 以后按每一轮下单记下的营业日、班次数（营业日跟着班走的测试在 bar-bizday）。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules, currentShiftId, bizToday } from './lib.mjs'

let ctx, A, B, zhou, jie, lead
const t = {}
const p = {}
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what) => assert.notEqual(r.code, 0, what)
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const board = async (who, range = 'today') => ok(await get(who, '/bar/output/board', { range }), '取出品统计')
const rows = (list) => list.map((r) => [r.name, r.quantity, r.giftQuantity])
const place = async (who, orderId, productId, quantity) => {
  ok(await post(who, '/bar/order/place', { orderId, items: [{ productId, quantity }] }), '点单')
  const d = ok(await get(who, '/bar/order/get', { id: orderId }), '取订单')
  return d.batches.flatMap((b) => b.items).filter((i) => i.productId === productId).pop().id
}

before(async () => {
  ctx = await createShops(['A', 'B'], '出品测试')
  ;({ A, B } = ctx.shops)
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'A', start: 1, count: 5, seats: 4 }), '建桌台')
  ids.forEach((id, i) => (t['a' + (i + 1)] = id))
  const cat = ok(await post(A, '/bar/category/create', { name: '酒水' }), '建分类')
  p.gt = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800, picUrl: '/demo/gt.jpg' }), '建商品')
  p.mojito = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '莫吉托', price: 6200 }), '建商品')
  p.negroni = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '尼格罗尼', price: 7800 }), '建商品')
  zhou = await addStaff(A, '小周', { canVoid: true, canGift: true, discountFloor: 10, canShift: true })
  jie = await addStaff(A, '阿杰', { extPerms: { tableWineStoreOther: true } })
  lead = await addStaff(A, '店长', { canSeeSales: true })
})
after(async () => { await ctx.cleanup() })

test('模块默认没开；开了也要能看营业数才看得到', async () => {
  fail(await get(A, '/bar/output/board'), '还没开通，看不了')
  await setModules(ctx.root, A, ['output'])
  fail(await get(jie, '/bar/output/board'), '没有"看营业数"的人看不了')
  fail(await get(A, '/bar/output/board', { range: 'year' }), '只有今天、本班、本周、本月')
  const b = await board(lead)
  assert.deepEqual([b.quantity, b.giftQuantity, b.products.length, b.staff.length], [0, 0, 0, 0])
  assert.deepEqual([b.fromDate, b.toDate], [bizToday(), bizToday()], '今天就是今天的营业日这一天')
})

test('点了、没退的都算，不管结没结账；退的不算；送的算出品，另外单独数；从多到少排；按人看', async () => {
  // A1：阿杰点 4 杯金汤力、2 杯莫吉托；小周加 1 杯金汤力。A2：小周点 1 杯莫吉托
  const o1 = ok(await post(jie, '/bar/order/open', { tableId: t.a1, guests: 4 }), '开台')
  const gt = await place(jie, o1, p.gt, 4)
  const mojito = await place(jie, o1, p.mojito, 2)
  await place(zhou, o1, p.gt, 1)
  const o2 = ok(await post(zhou, '/bar/order/open', { tableId: t.a2, guests: 2 }), '开台')
  await place(zhou, o2, p.mojito, 1)
  let b = await board(lead)
  assert.deepEqual([b.quantity, b.giftQuantity], [8, 0], '还没结账也算')
  assert.deepEqual(rows(b.products), [['金汤力', 5, 0], ['莫吉托', 3, 0]])
  assert.equal(b.products[0].picUrl, '/demo/gt.jpg')
  // 退 1 杯金汤力（点错了、还没做：退单面板点成"未出品"，2026-12-09 起不点就默认出品后退、照算出品），送 1 杯莫吉托
  ok(await post(zhou, '/bar/order/void-item', { itemId: gt, quantity: 1, reason: '点错了', notMade: true }), '退一杯')
  ok(await post(zhou, '/bar/order/gift-item', { itemId: mojito, quantity: 1, reason: '熟客' }), '送一杯')
  b = await board(lead)
  assert.deepEqual([b.quantity, b.giftQuantity], [7, 1], '退的不算；送的算出品，另外数出 1 份')
  assert.deepEqual(rows(b.products), [['金汤力', 4, 0], ['莫吉托', 3, 1]])
  assert.deepEqual(rows(b.staff), [['阿杰', 5, 0], ['小周', 2, 1]], '份数记在点单的人头上；"赠"记在动手送的人头上（整改 D）：送的那杯是阿杰点的、小周送的')
  assert.deepEqual(b.staff.map((s) => s.selfOrder), [false, false])
  // 本周、本月、本班现在跟今天是一样的
  for (const range of ['week', 'month', 'shift']) {
    const x = await board(A, range)
    assert.deepEqual([x.quantity, x.giftQuantity, rows(x.products)], [7, 1, [['金汤力', 4, 0], ['莫吉托', 3, 1]]], range)
  }
  // 结了账，数不变
  ok(await post(zhou, '/bar/pay/pay', { orderId: o2, method: 3, amount: 6200 }), '收现金')
  assert.equal((await board(lead)).quantity, 7)
})

test('整桌都退了再撤台的，一份都不算', async () => {
  const id = ok(await post(jie, '/bar/order/open', { tableId: t.a3, guests: 2 }), '开台')
  const item = await place(jie, id, p.negroni, 2)
  assert.equal((await board(lead)).quantity, 9)
  ok(await post(zhou, '/bar/order/void-item', { itemId: item, quantity: 2, reason: '客人走了', notMade: true }), '全退（还没做，点成"未出品"）')
  ok(await post(A, '/bar/shop-setting/params', { postpayAllowCancel: true }), '允许全退后结单撤台')
  ok(await post(jie, '/bar/order/cancel', { id }), '撤台')
  const b = await board(lead)
  assert.equal(b.quantity, 7)
  assert.ok(!b.products.some((x) => x.name === '尼格罗尼'), '退光了的酒不在排行里')
})

test('存酒的客人来取酒，不算出品', async () => {
  await setModules(ctx.root, A, ['wine'])
  const [wine] = ok(await post(jie, '/bar/wine/store', { customerName: '王先生', customerPhone: '13800006621', productId: p.gt, remain: 100, count: 1, locker: 'A-1', days: 30 }), '存酒')
  ok(await post(jie, '/bar/wine/take', { id: wine, remainAfter: 0, customerPhone: '13800006621' }), '取酒（整改 E：要报对客人的手机号）')
  assert.equal((await board(lead)).quantity, 7)
})

test('按班看：交了班，新的一班从零数起；今天的数不受影响', async () => {
  ok(await post(zhou, '/bar/shift/close', { shiftId: await currentShiftId(zhou), cashCounted: 6200 }), '交班')
  let b = await board(lead, 'shift')
  assert.deepEqual([b.from, b.quantity, b.products.length], [null, 0, 0], '现在没有进行中的班')
  // 本班按每一轮下单记下的班次数，紧接着开下一班也不会串
  const id = ok(await post(jie, '/bar/order/open', { tableId: t.a4, guests: 2 }), '开台，自动开下一班')
  await place(jie, id, p.negroni, 3)
  b = await board(lead, 'shift')
  assert.deepEqual([b.quantity, rows(b.products), rows(b.staff)], [3, [['尼格罗尼', 3, 0]], [['阿杰', 3, 0]]], '这一班只有刚点的 3 杯')
  b = await board(lead)
  assert.deepEqual([b.quantity, rows(b.products)], [10, [['金汤力', 4, 0], ['莫吉托', 3, 1], ['尼格罗尼', 3, 0]]], '今天的数是两班加起来；一样多的，先加进酒单的在前')
})

test('别家店看不到；关掉模块用不了，再开回来数还在', async () => {
  await setModules(ctx.root, B, ['output'])
  const b = await board(B, 'month')
  assert.deepEqual([b.quantity, b.products.length, b.staff.length], [0, 0, 0], 'B 店看不到 A 店出了多少')
  await setModules(ctx.root, A, ['output'], false)
  fail(await get(lead, '/bar/output/board'), '关了就看不了')
  ok(await get(jie, '/bar/order/open-list'), '点单这些核心照常用')
  await setModules(ctx.root, A, ['output'])
  assert.equal((await board(lead)).quantity, 10)
})
