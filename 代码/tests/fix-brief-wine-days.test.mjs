// 整改简报以后（用户 2026-12-01 定的小事 5）：在单上存酒只能存 7 天内的单。
// - 这张单的营业日在今天往前 7 天以内（含今天，跟今日订单能往回翻的天数一样）：已结清的看结清那天，进行中的（含反结账中）都算。
// - 超过的：在单上存、"这张单上能存什么"（/bar/wine/order-items）都拦下，报"超过 7 天的单，请从存酒页新增"；
//   桌台列表、单的详情、结账页的 recent 是假（商家端照它藏"存酒"入口）。存酒页的新增（不带单号）照样能存。
// - 存成了以后再过了 7 天，原样重发（同一个操作编号）照样回上次那几瓶（查操作编号在前）。
// 以前的日子不能真等：用 setSettleBizDate 把测试自己建的店的结清记录挪到以前的营业日。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules, rid, addDays, setSettleBizDate } from './lib.mjs'

const CASH = 3
const WINE_ORDER_TOO_OLD = 1100011029

let ctx, A, jie
const p = {}
const tables = []
let today = ''

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const failWith = (r, code, what) => assert.equal(r.code, code, `${what}：应该报 ${code}，实际是 ${r.code} ${r.msg}`)
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const table = () => { const id = tables.shift(); assert.ok(id, '桌台不够用了'); return id }
const WANG = { customerName: '王先生', customerPhone: '13800006621' }
const store = (orderId, extra = {}) =>
  post(jie, '/bar/wine/store', { ...WANG, orderId, productId: p.mac, remain: 100, count: 1, days: 30, requestId: rid(), ...extra })
const orderItems = (orderId) => get(jie, '/bar/wine/order-items', { orderId })
const row = async (id) => ok(await get(jie, '/bar/order/open-list'), '取桌台上的单').find((o) => o.id === id)
const detail = async (id) => ok(await get(jie, '/bar/order/get', { id }), '取订单')
const info = async (id) => ok(await get(jie, '/bar/pay/info', { orderId: id }), '取账')
// 三处的 recent：桌台列表（还占着桌时才有那一行）、单的详情、结账页
const recent = async (id) => {
  const r = await row(id)
  return [r ? r.recent : null, (await detail(id)).recent, (await info(id)).recent]
}
// 开一张桌点 n 瓶麦卡伦、现金收齐（结清了、还占着桌），回 [单号, 这次结清记录的编号]
const settled = async (n = 2) => {
  const id = ok(await post(jie, '/bar/order/open', { tableId: table(), guests: 2 }), '开台')
  ok(await post(jie, '/bar/order/place', { orderId: id, items: [{ productId: p.mac, quantity: n }], requestId: rid() }), '点单')
  ok(await post(jie, '/bar/pay/pay', { orderId: id, method: CASH, amount: 128000 * n, requestId: rid() }), '收齐')
  const rec = ok(await get(A, '/bar/order/closed-list'), '今日订单').find((x) => x.id === id && x.kind === 'settle')
  assert.ok(rec, '今日订单里有这一次结清')
  return [id, rec.settleId]
}

before(async () => {
  ctx = await createShops(['A'], '存酒七天测试')
  ;({ A } = ctx.shops)
  await setModules(ctx.root, A, ['wine'])
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  tables.push(...ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'W', start: 1, count: 10, seats: 4 }), '建桌台'))
  const cat = ok(await post(A, '/bar/category/create', { name: '威士忌' }), '建分类')
  p.mac = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '麦卡伦 12 年', price: 128000 }), '建商品')
  jie = await addStaff(A, '阿杰', { extPerms: { tableWineStoreOther: true } })
  // 这家店的"今天"：结清时自动开的那一班的营业日（在第一张单结清以后取）
})
after(async () => { await ctx.cleanup() })

test('① 今天结的单能存；结清那天挪到 7 天前照样能存；挪到 8 天前：存、看能存什么都拦下，三处的 recent 是假；存酒页新增照样能存', async () => {
  const [id, settleId] = await settled(3)
  today = ok(await get(A, '/bar/shift/current'), '取本班').bizDate
  assert.ok(/^\d{4}-\d{2}-\d{2}$/.test(String(today)), '本班有营业日')
  assert.deepEqual(await recent(id), [true, true, true], '今天结的')
  ok(await orderItems(id), '看这张单上能存什么')
  ok(await store(id), '存一瓶')
  setSettleBizDate(A, settleId, addDays(today, -7))
  assert.deepEqual(await recent(id), [true, true, true], '7 天前（含今天往前 7 天）的照样能存')
  ok(await store(id), '再存一瓶')
  setSettleBizDate(A, settleId, addDays(today, -8))
  assert.deepEqual(await recent(id), [false, false, false], '8 天前的：三处都是假')
  let r = await orderItems(id)
  failWith(r, WINE_ORDER_TOO_OLD, '看这张单上能存什么')
  assert.equal(r.msg, '超过 7 天的单，请从存酒页新增')
  r = await store(id)
  failWith(r, WINE_ORDER_TOO_OLD, '在单上存')
  assert.equal(r.msg, '超过 7 天的单，请从存酒页新增')
  // 存酒页的新增（不带单号，从酒单选）不管这些
  ok(await post(jie, '/bar/wine/store', { ...WANG, productId: p.mac, remain: 100, count: 1, days: 30, requestId: rid() }), '存酒页新增')
})

test('② 存成了以后过了 7 天，原样重发（同一个操作编号）照样回上次那几瓶；换个编号就拦下', async () => {
  const [id, settleId] = await settled(2)
  const requestId = rid()
  const ids = ok(await store(id, { requestId }), '存一瓶')
  setSettleBizDate(A, settleId, addDays(today, -9))
  assert.deepEqual(ok(await store(id, { requestId }), '回包丢了原样再点'), ids, '回上次那一瓶')
  failWith(await store(id), WINE_ORDER_TOO_OLD, '换个编号再存')
})

test('③ 进行中的单（含反结账中的）不看天数：清了台很久的老单反结账以后，又能在单上存', async () => {
  const [id, settleId] = await settled(1)
  ok(await post(jie, '/bar/order/clear', { orderId: id }), '清台')
  setSettleBizDate(A, settleId, addDays(today, -30))
  failWith(await orderItems(id), WINE_ORDER_TOO_OLD, '30 天前结的单')
  assert.deepEqual((await recent(id)).slice(1), [false, false])
  ok(await post(A, '/bar/order/reopen', { orderId: id }), '店主反结账')
  assert.deepEqual((await recent(id)), [true, true, true], '反结账中的单是正在做的单（不占桌，也在桌台列表的未结里）')
  ok(await orderItems(id), '反结账中能看')
  ok(await store(id), '反结账中能存')
})
