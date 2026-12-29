// 收尾（总核对查出来的）：在单上存了酒以后，同一张单上再退这款酒。
// 原来退单只查"收了券的套餐不能退"，不看存酒："不能多存"只在存的那一下查。先存后退：单上合计变 0、那瓶照样"在存"，
// 报对手机号就取得走，客人一分没付；还绕开了每班赠送额度。已结清的单反结账、退单、退现金，钱退了酒还替客人存着。
// 现在退完单上这款酒（这个规格）剩的份数，不能比从这张单（和并进来的单）存起来的瓶数少（作废的不算，取完的算）：
// 还存着的报"先在存酒里作废再退单"，带客人称呼和尾号（作废只有店主能做：别人看到的是"请店主在存酒里作废后再退单"，核对后补）；
// 取走了的报"存的酒已经取走了，退不了这么多"。退单预览写同样的原因。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules, addGroupon, rid } from './lib.mjs'

const WINE_NOT_STORED = 1100011001
const WINE_VOID_STORED = 1100011023
const WINE_VOID_TAKEN = 1100011024
const OWNER_ONLY = 1100017000
const CASH = 3
// 存酒的状态：0 在存
const STORED = 0

let ctx, A, lead, jie
const p = {}
const tables = []
let setId = 0

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const failWith = (r, code, what) => assert.equal(r.code, code, `${what}：应该报 ${code}，实际是 ${r.code} ${r.msg}`)
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const table = () => { const id = tables.shift(); assert.ok(id, '桌台不够用了'); return id }
const WANG = { customerName: '王先生', customerPhone: '13800006621' }
// 从单上存酒（阿杰：什么权限都没开）
const storeOn = async (orderId, productId, extra = {}) =>
  ok(await post(jie, '/bar/wine/store', { ...WANG, orderId, productId, remain: 100, count: 1, days: 30, ...extra }), '从单上存酒')
const voidItem = (who, itemId, quantity) => post(who, '/bar/order/void-item', { itemId, quantity, reason: '客人不要了', requestId: rid() })
const preview = (who, itemId, quantity) => post(who, '/bar/order/adjust-preview', { itemId, type: 1, quantity })
const wineStatus = async (id) => ok(await get(A, '/bar/wine/get', { id }), '店主看这瓶').status
const items = async (orderId) => ok(await get(A, '/bar/order/get', { id: orderId }), '取订单').batches.flatMap((b) => b.items)
// 店主开一张桌、点几样，回单号
const openWith = async (lines) => {
  const id = ok(await post(A, '/bar/order/open', { tableId: table(), guests: 2 }), '开台')
  ok(await post(A, '/bar/order/place', { orderId: id, items: lines }), '点单')
  return id
}

before(async () => {
  ctx = await createShops(['A'], '存了再退测试')
  ;({ A } = ctx.shops)
  await setModules(ctx.root, A, ['wine'])
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  tables.push(...ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'W', start: 1, count: 12, seats: 4 }), '建桌台'))
  const cat = ok(await post(A, '/bar/category/create', { name: '威士忌' }), '建分类')
  p.macallan = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '麦卡伦 12 年', price: 128000 }), '建商品')
  p.gt = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建商品')
  p.spec = ok(await post(A, '/bar/product/create', {
    categoryId: cat, name: '麦卡伦 18 年', price: 9800,
    specs: [{ name: '规格', options: [{ name: '单杯', priceDelta: 0 }, { name: '整瓶', priceDelta: 90000 }] }]
  }), '建一款分单杯、整瓶卖的酒')
  setId = await addGroupon(A, { platform: 1, type: 1, name: '威士忌套餐', price: 99900, contents: [{ qty: 1, productIds: [p.macallan] }, { qty: 1, productIds: [p.gt] }] })
  // 店长：能退单、能赠送（每班 100 元）
  lead = await addStaff(A, '店长', { canVoid: true, canGift: true, giftCap: 10000 })
  jie = await addStaff(A, '阿杰', {})
})
after(async () => { await ctx.cleanup() })

test('① 进行中的单：存了一瓶，店长退这瓶被拦（预览也写原因）；店主在存酒里作废以后能退、能撤台', async () => {
  const o = await openWith([{ productId: p.macallan, quantity: 1 }])
  const [line] = await items(o)
  const [w] = await storeOn(o, p.macallan)
  const r = await voidItem(lead, line.id, 1)
  failWith(r, WINE_VOID_STORED, '退存起来的那一瓶')
  // 店长能退单，但作废存酒只有店主能做：叫他请店主来作废，不叫他自己去存酒里找
  assert.equal(r.msg, '麦卡伦 12 年 存着酒（王先生 · 尾号 6621），请店主在存酒里作废后再退单')
  failWith(await post(lead, '/bar/wine/void', { id: w, reason: '客人不要了' }), OWNER_ONLY, '店长自己作废')
  const pv = ok(await preview(lead, line.id, 1), '退单预览')
  assert.deepEqual([pv.ok, pv.message], [false, r.msg], '预览也写这个原因')
  const own = await voidItem(A, line.id, 1)
  failWith(own, WINE_VOID_STORED, '店主退这一瓶')
  assert.equal(own.msg, '麦卡伦 12 年 存着酒（王先生 · 尾号 6621），先在存酒里作废再退单', '店主看到的是"先在存酒里作废"')
  assert.equal((await items(o))[0].voidQuantity || 0, 0, '单上没退')
  assert.notEqual((await post(A, '/bar/order/cancel', { id: o })).code, 0, '酒还在单上，撤不了台')
  assert.equal(await wineStatus(w), STORED, '那瓶还存着')
  // 店主作废那一瓶以后能退
  ok(await post(A, '/bar/wine/void', { id: w, reason: '客人不要了' }), '店主作废')
  ok(await voidItem(lead, line.id, 1), '作废以后能退')
  ok(await post(A, '/bar/shop-setting/params', { postpayAllowCancel: true }), '允许全退后结单撤台')
  ok(await post(A, '/bar/order/cancel', { id: o }), '退光了能撤台')
})

test('② 点 2 瓶存 1 瓶：先退 1 瓶能退（还剩 1 瓶对得上存的），再退那 1 瓶被拦', async () => {
  const o = await openWith([{ productId: p.macallan, quantity: 2 }])
  const [line] = await items(o)
  await storeOn(o, p.macallan)
  ok(await voidItem(lead, line.id, 1), '退没存的那一瓶')
  failWith(await voidItem(lead, line.id, 1), WINE_VOID_STORED, '再退存起来的那一瓶')
})

test('③ 存的酒客人已经取完：退单报"已经取走了"（取完的作废不了）', async () => {
  const o = await openWith([{ productId: p.macallan, quantity: 1 }])
  const [line] = await items(o)
  const [w] = await storeOn(o, p.macallan)
  ok(await post(jie, '/bar/wine/take', { id: w, remainAfter: 0, customerPhone: WANG.customerPhone }), '客人取完')
  const r = await voidItem(lead, line.id, 1)
  failWith(r, WINE_VOID_TAKEN, '退取走了的那一瓶')
  assert.equal(r.msg, '麦卡伦 12 年 存的酒已经取走了，退不了这么多')
  failWith(await post(A, '/bar/wine/void', { id: w, reason: '想作废' }), WINE_NOT_STORED, '取完的作废不了')
})

test('④ 已结清的单：存了酒以后反结账，再退这瓶照样被拦（不会钱退了酒还替客人存着）', async () => {
  const o = await openWith([{ productId: p.macallan, quantity: 1 }])
  const [line] = await items(o)
  ok(await post(A, '/bar/pay/pay', { orderId: o, method: CASH, amount: 128000, requestId: rid() }), '现金结清')
  await storeOn(o, p.macallan, { customerName: '李先生', customerPhone: '13700002222' })
  ok(await post(A, '/bar/order/reopen', { orderId: o }), '反结账')
  const r = await voidItem(A, line.id, 1)
  failWith(r, WINE_VOID_STORED, '店主反结账后退这瓶')
  assert.equal(r.msg, '麦卡伦 12 年 存着酒（李先生 · 尾号 2222），先在存酒里作废再退单')
})

test('⑤ 团购套餐里的那一杯存了：退整份套餐被拦；作废以后能退', async () => {
  const o = await openWith([{ grouponId: setId, quantity: 1 }])
  const set = (await items(o)).find((x) => x.kind === 1)
  assert.ok(set, '单上有套餐那一行')
  const [w] = await storeOn(o, p.macallan)
  failWith(await voidItem(lead, set.id, 1), WINE_VOID_STORED, '退套餐（里面的麦卡伦存起来了）')
  ok(await post(A, '/bar/wine/void', { id: w, reason: '存错了' }), '店主作废')
  ok(await voidItem(lead, set.id, 1), '作废以后能退套餐')
})

test('⑥ 并台：从并走的单上存的也算；按规格分开数，退单杯不受整瓶存酒的影响', async () => {
  const o1 = await openWith([{ productId: p.macallan, quantity: 1 }])
  await storeOn(o1, p.macallan)
  const o2 = await openWith([{ productId: p.gt, quantity: 1 }])
  ok(await post(A, '/bar/order/merge', { fromId: o1, toId: o2 }), '并台')
  const mac = (await items(o2)).find((x) => x.productId === p.macallan)
  failWith(await voidItem(lead, mac.id, 1), WINE_VOID_STORED, '在并进去的单上退那瓶')
  // 单杯、整瓶各点一份，存整瓶：退单杯照常，退整瓶被拦
  const o3 = await openWith([
    { productId: p.spec, quantity: 1, specs: [{ group: '规格', option: '单杯' }] },
    { productId: p.spec, quantity: 1, specs: [{ group: '规格', option: '整瓶' }] }
  ])
  const lines = await items(o3)
  const cup = lines.find((x) => x.specText === '单杯')
  const bottle = lines.find((x) => x.specText === '整瓶')
  await storeOn(o3, p.spec, { specText: '整瓶' })
  ok(await voidItem(lead, cup.id, 1), '退单杯')
  const r = await voidItem(lead, bottle.id, 1)
  failWith(r, WINE_VOID_STORED, '退整瓶')
  assert.ok(r.msg.startsWith('麦卡伦 18 年 · 整瓶 存着酒'), r.msg)
})

test('⑦ 存酒模块关掉以后照样拦（关了以后存着的酒照样能取）', async () => {
  const o = await openWith([{ productId: p.macallan, quantity: 1 }])
  const [line] = await items(o)
  await storeOn(o, p.macallan)
  await setModules(ctx.root, A, ['wine'], false)
  try {
    failWith(await voidItem(lead, line.id, 1), WINE_VOID_STORED, '关了存酒以后退')
  } finally {
    await setModules(ctx.root, A, ['wine'])
  }
})
