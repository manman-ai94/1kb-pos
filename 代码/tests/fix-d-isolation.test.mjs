// 整改 D 的防串店测试：单上的优惠记录、按杯退款、退单预览、出品和提成表，两家店互相看不到、碰不到。
// 两张新表（bar_order_discount_log 优惠记录、bar_refund_item 按杯退款）带店铺编号，schema.test 也会自动查。
// D0 写好、联调时接上了 D1 的接口（2026-12-01）：原来"接口没接上就跳过"的判断已去掉，每一条都真跑。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules, currentShiftId, rid, sql } from './lib.mjs'

let ctx, A, B, zhou
const a = {}
const b = {}
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what) => assert.notEqual(r.code, 0, `${what}：应该失败，实际成功了`)
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const CASH = 3

// 一家店建桌台和酒
const setup = async (shop, tag, products) => {
  const areaId = ok(await post(shop, '/bar/area/create', { name: '大厅' }), '建区域')
  const tables = ok(await post(shop, '/bar/table/batch-create', { areaId, prefix: 'A', start: 1, count: 6, seats: 4 }), '建桌台')
  const cat = ok(await post(shop, '/bar/category/create', { name: tag + '酒水' }), '建分类')
  const ids = {}
  for (const [key, name, price] of products) ids[key] = ok(await post(shop, '/bar/product/create', { categoryId: cat, name, price }), '建商品')
  return { tables, ...ids }
}
// 开台、点单，回单号和每样酒的明细编号（按酒款编号找）
const order = async (who, tableId, items) => {
  const id = ok(await post(who, '/bar/order/open', { tableId, guests: 2 }), '开台')
  ok(await post(who, '/bar/order/place', { orderId: id, items }), '点单')
  const rows = ok(await get(who, '/bar/order/get', { id }), '取订单').batches.flatMap((x) => x.items)
  const itemOf = (productId) => rows.find((r) => r.productId === productId).id
  return { id, itemOf }
}
// 现金收齐（收齐就自动结清），回这一笔收款的编号
const payAll = async (who, orderId) => {
  const info = ok(await get(who, '/bar/pay/info', { orderId }), '取账')
  return ok(await post(who, '/bar/pay/pay', { orderId, method: CASH, amount: info.remaining, requestId: rid() }), '收现金')
}

before(async () => {
  ctx = await createShops(['A', 'B'], '整改D防串店')
  ;({ A, B } = ctx.shops)
  Object.assign(a, await setup(A, '甲店', [['gt', '甲店金汤力', 6800], ['fries', '甲店薯条', 3800]]))
  Object.assign(b, await setup(B, '乙店', [['mojito', '乙店莫吉托', 5800]]))
  zhou = await addStaff(A, '甲店小周', { canVoid: true, canGift: true, discountFloor: 10, canRefund: true, canShift: true })
  await setModules(ctx.root, A, ['output', 'perf'])
  await setModules(ctx.root, B, ['output', 'perf'])
})
after(async () => { await ctx.cleanup() })

test('两张新表都带店铺编号', () => {
  for (const table of ['bar_order_discount_log', 'bar_refund_item']) {
    const rows = sql(`select count(*) from information_schema.columns where table_schema = database() and table_name = '${table}' and column_name = 'tenant_id'`)
    assert.equal(rows[0], '1', `${table} 要带 tenant_id`)
  }
})

test('优惠记录：B 店看不到 A 店单上的，B 店自己的单上也混不进 A 店的', async () => {
  const o = await order(A, a.tables[0], [{ productId: a.gt, quantity: 2 }])
  ok(await post(A, '/bar/pay/discount', { orderId: o.id, discountRate: 90, reduceAmount: 0 }), 'A 店打 9 折')
  ok(await post(A, '/bar/pay/wipe', { orderId: o.id, wipeZero: true }), 'A 店抹零')
  const mine = ok(await get(A, '/bar/pay/info', { orderId: o.id }), 'A 店的账')
  assert.ok(Array.isArray(mine.logs) && mine.logs.length >= 2, 'A 店自己看得到优惠记录')
  const r = await get(B, '/bar/pay/info', { orderId: o.id })
  fail(r, 'B 店拿 A 店的单号取账')
  assert.ok(!(r.data && r.data.logs), 'B 店拿不到 A 店的优惠记录')
  fail(await post(B, '/bar/pay/wipe', { orderId: o.id, wipeZero: false }), 'B 店取消不了 A 店的抹零')
  fail(await post(B, '/bar/pay/discount', { orderId: o.id, discountRate: 100, reduceAmount: 0 }), 'B 店撤不了 A 店的折扣')
  const later = ok(await get(A, '/bar/pay/info', { orderId: o.id }), 'A 店的账')
  assert.deepEqual([later.discountRate, later.wipeZero, later.logs.length], [90, true, mine.logs.length], 'A 店的优惠和记录原样')
  const own = await order(B, b.tables[0], [{ productId: b.mojito, quantity: 1 }])
  ok(await post(B, '/bar/pay/discount', { orderId: own.id, discountRate: 95, reduceAmount: 0 }), 'B 店给自己的单打折')
  const bInfo = ok(await get(B, '/bar/pay/info', { orderId: own.id }), 'B 店的账')
  const [bCount, bMine] = sql(`select count(*), coalesce(sum(tenant_id = ${Number(B.tenantId)}), 0) from bar_order_discount_log where order_id = ${Number(own.id)}`)[0].split('\t')
  assert.ok(bInfo.logs.length >= 1 && bInfo.logs.length === Number(bCount) && bCount === bMine, 'B 店自己的单上只有自己记的')
  const [count, mineCount] = sql(`select count(*), coalesce(sum(tenant_id = ${Number(A.tenantId)}), 0) from bar_order_discount_log where order_id = ${Number(o.id)}`)[0].split('\t')
  assert.ok(Number(count) >= 2 && count === mineCount, 'A 店单上的优惠记录都记在 A 店名下')
})

test('按杯退款：B 店拿 A 店的明细选杯退不了，A 店的钱和选杯记录一点没动', async () => {
  const o = await order(zhou, a.tables[1], [{ productId: a.gt, quantity: 2 }, { productId: a.fries, quantity: 1 }])
  const payA = await payAll(A, o.id)
  const gtItem = o.itemOf(a.gt)
  const own = await order(B, b.tables[1], [{ productId: b.mojito, quantity: 1 }])
  const payB = await payAll(B, own.id)
  fail(await post(B, '/bar/pay/refund', { paymentId: payB, amount: 100, reason: '测试', requestId: rid(), lines: [{ itemId: gtItem, quantity: 1 }] }),
    'B 店退自己的钱，勾 A 店的酒')
  fail(await post(B, '/bar/pay/refund', { paymentId: payA, amount: 100, reason: '测试', requestId: rid(), lines: [{ itemId: gtItem, quantity: 1 }] }),
    'B 店退 A 店的钱')
  assert.equal(ok(await get(A, '/bar/pay/info', { orderId: o.id }), 'A 店的账').refunded, 0, 'A 店一分没退')
  assert.equal(sql(`select count(*) from bar_refund_item where order_id = ${Number(o.id)}`)[0], '0', 'A 店的单上没有选杯记录')
  // A 店自己按杯退是通的（不是因为别的原因都失败）
  ok(await post(A, '/bar/pay/refund', { paymentId: payA, amount: 6800, reason: '不好喝', requestId: rid(), lines: [{ itemId: gtItem, quantity: 1 }] }),
    'A 店按杯退一杯金汤力')
  const rows = sql(`select count(*), coalesce(sum(tenant_id = ${Number(A.tenantId)}), 0), coalesce(sum(amount), 0) from bar_refund_item where order_id = ${Number(o.id)}`)
  assert.deepEqual(rows[0].split('\t'), ['1', '1', '6800'], '选杯记录记在 A 店名下，一条 68 元')
  assert.equal(ok(await get(B, '/bar/pay/info', { orderId: own.id }), 'B 店的账').refunded, 0, 'B 店的单也没动')
})

test('退单预览：B 店调不了 A 店明细的预览，A 店的单一点没变', async () => {
  const o = await order(A, a.tables[2], [{ productId: a.gt, quantity: 2 }])
  const item = o.itemOf(a.gt)
  const start = ok(await get(A, '/bar/pay/info', { orderId: o.id }), 'A 店的账')
  // 预览做不了的可能回 { ok: false, message }（接口本身成功）：那也算拦住了，只是不能带出 A 店的应收
  const denied = (r, what) => {
    if (r.code !== 0) return
    assert.equal(r.data && r.data.ok, false, `${what}：应该做不了`)
    assert.ok(![r.data.payableBefore, r.data.payableAfter].includes(start.payable), `${what}：带出了 A 店的应收`)
  }
  denied(await post(B, '/bar/order/adjust-preview', { itemId: item, type: 1, quantity: 1 }), 'B 店预览退 A 店的酒')
  denied(await post(B, '/bar/order/adjust-preview', { itemId: item, type: 2, quantity: 1 }), 'B 店预览送 A 店的酒')
  const mine = ok(await post(A, '/bar/order/adjust-preview', { itemId: item, type: 1, quantity: 1 }), 'A 店自己预览')
  assert.notEqual(mine.ok, false, 'A 店自己预览得了')
  const rowsOf = async () => ok(await get(A, '/bar/order/get', { id: o.id }), '取订单').batches.flatMap((x) => x.items)
    .map((i) => [i.quantity, i.voidQuantity, i.giftQuantity])
  assert.deepEqual(await rowsOf(), [[2, 0, 0]], '预览不改单')
  const later = ok(await get(A, '/bar/pay/info', { orderId: o.id }), 'A 店的账')
  assert.deepEqual([later.total, later.payable], [start.total, start.payable], 'A 店的账没变')
})

test('出品、提成表：B 店里没有 A 店的人和班；拿 A 店的班号也看不到 A 店的数', async () => {
  // A 店：小周点两杯金汤力结清；B 店：店主点一杯莫吉托结清
  const o = await order(zhou, a.tables[3], [{ productId: a.gt, quantity: 2 }])
  await payAll(zhou, o.id)
  const shiftA = await currentShiftId(A)
  assert.ok(shiftA, 'A 店有进行中的班')
  const own = await order(B, b.tables[3], [{ productId: b.mojito, quantity: 1 }])
  await payAll(B, own.id)
  const aNames = ['甲店金汤力', '甲店薯条', '甲店小周']
  // people：这一栏是人（出品的店员那一栏编号叫 id，业绩、提成表叫 userId），要再比编号
  const noA = (list, what, people = false) => {
    for (const x of list || []) {
      assert.ok(!aNames.includes(x.name), `${what}里出现了 A 店的：${x.name}`)
      if (people) assert.notEqual(x.userId ?? x.id, zhou.userId, `${what}里出现了 A 店的人`)
    }
  }
  // A 店自己看得到（确认数据真的造出来了）
  const aBoard = ok(await get(A, '/bar/output/board', { range: 'today' }), 'A 店的出品')
  assert.ok(aBoard.products.some((x) => x.name === '甲店金汤力'), 'A 店自己的出品里有金汤力')
  // B 店：今天、本班、本月的出品
  for (const range of ['today', 'shift', 'month']) {
    const x = ok(await get(B, '/bar/output/board', { range }), `B 店的出品（${range}）`)
    noA(x.products, `B 店的出品单品（${range}）`)
    noA(x.staff, `B 店的出品店员（${range}）`, true)
  }
  // B 店拿 A 店的班号看出品：要么报错，要么看到的不是 A 店的数
  const byShift = await get(B, '/bar/output/board', { range: 'shift', shiftId: shiftA })
  if (byShift.code === 0) {
    noA(byShift.data.products, 'B 店拿 A 店班号看的出品')
    noA(byShift.data.staff, 'B 店拿 A 店班号看的出品店员', true)
    assert.notEqual(byShift.data.shiftId, shiftA, 'B 店拿 A 店的班号，看到的不是 A 店那一班')
  }
  // B 店的业绩排行、月度提成表里没有 A 店的人
  noA(ok(await get(B, '/bar/perf/board', { range: 'today' }), 'B 店的业绩排行').list, 'B 店的业绩排行', true)
  const month = ok(await get(B, '/bar/perf/month'), 'B 店的提成表')
  noA(month.list, 'B 店的提成表', true)
  assert.ok(!(month.deductions || []).some((d) => d.userId === zhou.userId), 'B 店的扣回明细里没有 A 店的人')
  // A 店的提成表里有小周
  assert.ok(ok(await get(A, '/bar/perf/month'), 'A 店的提成表').list.some((x) => x.userId === zhou.userId), 'A 店自己的提成表里有小周')
})
