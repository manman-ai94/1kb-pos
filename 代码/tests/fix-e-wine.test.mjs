// 整改 E1：存酒。余量按几成、默认存放天数、从酒单选酒、在单上存、取酒报手机号、过期要店主延期、店员只拿尾号和搜索、
// 店主编辑和撤销上次取酒、历史只给店主、照片、模块关了还能查能取、防重复、交班单里的存取酒。
// 重点：取酒那里的 5 次锁要管用（店员搜不到完整号码、过期的不能拿来试）；在单上存不能超过单上的份数（两个人同时存也不行）；
// 编辑、撤销不凭空开班；关掉模块只停新存。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import {
  call, createShops, addStaff, setModules, addGroupon, sql, rid, addDays, currentShiftId, visit,
  TINY_JPG, bigJpg, uploadPhoto, viewPhoto
} from './lib.mjs'

// 错误码（后端 ErrorCodeConstants）
const PRODUCT_NOT_EXISTS = 1100001000
const PLATFORM_VIEW_ONLY = 1100007026
const MODULE_OFF = 1100009000
const WINE_NOT_EXISTS = 1100011000
const WINE_NOT_STORED = 1100011001
const WINE_REMAIN_INVALID = 1100011002
const WINE_TAKE_INVALID = 1100011003
const WINE_EXPIRED = 1100011005
const WINE_PHONE_WRONG = 1100011006
const WINE_PHONE_LOCKED = 1100011007
const WINE_ORDER_INVALID = 1100011008
const WINE_ORDER_PRODUCT_INVALID = 1100011009
const WINE_ORDER_EXCEEDED = 1100011010
const WINE_CUSTOMER_INVALID = 1100011011
const WINE_UNDO_INVALID = 1100011012
const WINE_HISTORY_PHONE_INVALID = 1100011013
const WINE_DAYS_INVALID = 1100011014
const WINE_PHOTO_ONE_BOTTLE = 1100011015
const PHOTO_TYPE_INVALID = 1100011016
const PHOTO_TOO_BIG = 1100011017
const PHOTO_NOT_EXISTS = 1100011018
const WINE_UNDO_STALE = 1100011019
const WINE_EDIT_STALE = 1100011020
const PHOTO_TOO_MANY = 1100011021
const WINE_EXTEND_STALE = 1100011022
const BAD_PARAM = 400
const OWNER_ONLY = 1100017000
const REQUEST_ID_REUSED = 1100017001
// 存取记录的种类
const STORE = 1, TAKE = 2, EDIT = 5, UNDO = 6

let ctx, A, B, zhou, jie, owner
const p = {}
const tables = []

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what) => assert.notEqual(r.code, 0, what)
const failWith = (r, code, what) => assert.equal(r.code, code, `${what}：应该报 ${code}，实际是 ${r.code} ${r.msg}`)
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
// 王先生：多数测试用的客人
const WANG = { customerName: '王先生', customerPhone: '13800006621' }
// 不沿用、也不带客人（沿用同一张单上的客人时用）
const NO_CUSTOMER = { customerName: undefined, customerPhone: undefined }
const store = (who, body) => post(who, '/bar/wine/store', { ...WANG, remain: 100, count: 1, days: 30, ...body })
const storeOk = async (who, body, what = '存酒') => ok(await store(who, body), what)
const take = (who, id, remainAfter, customerPhone = WANG.customerPhone, extra = {}) =>
  post(who, '/bar/wine/take', { id, remainAfter, customerPhone, ...extra })
// 编辑：改余量要带上"打开时看到的余量"（remainSeen）。测试没写的，照库里现在的余量带上（就是"刚打开、没人动过"）
const edit = (who, body) =>
  post(who, '/bar/wine/edit', body.remain != null && body.remainSeen === undefined ? { ...body, remainSeen: Number(wineCol(body.id, 'remain')) } : body)
// 撤销：要带上看着的是哪一条取酒（logId）。测试没写的，照库里这一瓶最新的那一条带上（就是"刚打开详情、没人动过"）
const undo = (who, id, logId) => post(who, '/bar/wine/undo-take', { id, logId: logId === undefined ? latestLog(id) : logId })
const latestLog = (id) => Number(sql(`select max(id) from bar_wine_log where wine_id = ${Number(id)} and tenant_id = ${Number(A.tenantId)}`)[0]) || 0
const one = async (who, id) => ok(await get(who, '/bar/wine/get', { id }), '取一瓶存酒')
const list = async (who, keyword) => ok(await get(who, '/bar/wine/list', keyword ? { keyword } : {}), '取存酒')
const orderItems = async (who, orderId) => ok(await get(who, '/bar/wine/order-items', { orderId }), '单上能存什么')
const today = async () => ok(await get(A, '/bar/shop/me'), '我是谁').bizDate
const table = () => { const id = tables.shift(); assert.ok(id, '桌台不够用了'); return id }
// 店主开一张桌、点几样，回单号
const openWith = async (items) => {
  const id = ok(await post(A, '/bar/order/open', { tableId: table(), guests: 2 }), '开台')
  ok(await post(A, '/bar/order/place', { orderId: id, items }), '点单')
  return id
}
// 直接查改本机库里这家测试店的一瓶酒
const wineSql = (id, set) => sql(`update bar_wine set ${set} where id = ${Number(id)} and tenant_id = ${Number(A.tenantId)}`)
const wineCol = (id, col) => sql(`select ${col} from bar_wine where id = ${Number(id)} and tenant_id = ${Number(A.tenantId)}`)[0]
// 交掉进行中的那一班（没有就算了）
const closeShift = async () => {
  const id = await currentShiftId(A)
  if (id) ok(await post(A, '/bar/shift/close', { shiftId: id, cashCounted: 0 }), '交班')
}
// 进行中这一班交班单里的存取酒那一块（没有是 undefined）
const winePart = async () => {
  const s = ok(await get(A, '/bar/shift/current'), '取本班')
  return s ? s.report.parts.find((x) => x.module === 'wine') : undefined
}

before(async () => {
  ctx = await createShops(['A', 'B'], '存酒整改测试')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['wine'])
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  tables.push(...ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'E', start: 1, count: 16, seats: 4 }), '建桌台'))
  const cat = ok(await post(A, '/bar/category/create', { name: '威士忌' }), '建分类')
  p.macallan = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '麦卡伦 12 年', price: 128000, picUrl: '/demo/x.jpg' }), '建商品')
  p.yamazaki = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '山崎 12 年', price: 98000 }), '建商品')
  p.gt = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建商品')
  p.hibiki = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '响 17 年', price: 168000 }), '建商品')
  // 存、取不用特别的权限：两个什么都没开的店员
  zhou = await addStaff(A, '小周', { extPerms: { tableWineStoreOther: true } })
  jie = await addStaff(A, '阿杰', { extPerms: { tableWineStoreOther: true } })
  owner = ok(await get(A, '/bar/shop/me'), '店主是谁').nickname
})
after(async () => { await ctx.cleanup() })

test('① 余量：开过的只收 10–90 的整十；老数据剩 3/4 的照样能取，只能选比它少的整十', async () => {
  for (const remain of [55, 75, 0, 5, 95, 110]) {
    failWith(await store(jie, { productName: '野格', remain }), WINE_REMAIN_INVALID, `余量 ${remain}`)
  }
  const [id] = await storeOk(jie, { productName: '野格', remain: 70 }, '存一瓶剩 7 成的')
  assert.equal((await one(jie, id)).remain, 70)
  // 整改 E 之前的老数据：剩 3/4（75）
  wineSql(id, 'remain = 75')
  failWith(await take(jie, id, 75), WINE_REMAIN_INVALID, '取完还剩 3/4：不是整十')
  failWith(await take(jie, id, 80), WINE_TAKE_INVALID, '取完剩 8 成：比 3/4 还多')
  ok(await take(jie, id, 70), '取完剩 7 成')
  const w = await one(jie, id)
  assert.deepEqual([w.remain, w.logs[0].type, w.logs[0].remainAfter], [70, TAKE, 70])
})

test('② 默认存放天数：店员改不了、只收 30/60/90/180；店主设 60 以后，不传天数存进去，到期 = 营业日 + 60', async () => {
  assert.equal(ok(await get(jie, '/bar/wine/setting'), '店员看设置').defaultDays, 90, '没设过是 90')
  failWith(await post(jie, '/bar/wine/setting-save', { defaultDays: 60 }), OWNER_ONLY, '店员改默认天数')
  for (const d of [0, 45, 365]) {
    failWith(await post(A, '/bar/wine/setting-save', { defaultDays: d }), WINE_DAYS_INVALID, `默认 ${d} 天`)
  }
  ok(await post(A, '/bar/wine/setting-save', { defaultDays: 60 }), '店主设 60 天')
  assert.equal(ok(await get(jie, '/bar/wine/setting'), '店员看设置').defaultDays, 60)
  const [id] = await storeOk(jie, { productName: '野格', days: undefined }, '不传天数')
  const w = await one(jie, id)
  assert.deepEqual([w.expireAt, w.daysLeft], [addDays(await today(), 60), 60])
  ok(await post(A, '/bar/wine/setting-save', { defaultDays: 90 }), '店主改回 90 天')
  const [id2] = await storeOk(jie, { productName: '野格', days: 7 }, '传了天数就按传的')
  assert.equal((await one(jie, id2)).daysLeft, 7)
})

test('③ 从酒单选酒带出名字和图片；手填的自带酒照样能存', async () => {
  const [a] = await storeOk(jie, { productId: p.macallan, productName: '随便写的' }, '从酒单选')
  let w = await one(jie, a)
  assert.deepEqual([w.productName, w.picUrl, w.tableNo], ['麦卡伦 12 年', '/demo/x.jpg', null], '名字和图片照酒单')
  const [b] = await storeOk(jie, { productName: ' 客人自带的山崎 ' }, '手填自带的酒')
  w = await one(jie, b)
  assert.deepEqual([w.productName, w.picUrl], ['客人自带的山崎', null])
  failWith(await store(jie, { productId: 99999999 }), PRODUCT_NOT_EXISTS, '酒单上没有这款')
})

test('④ 在单上存：酒和桌号从单上来，不超过单上的份数；客人只能沿用同一张单上的；撤台、并走的单存不了', async () => {
  const o1 = await openWith([{ productId: p.macallan, quantity: 2 }, { productId: p.yamazaki, quantity: 1 }, { productId: p.gt, quantity: 1 }])
  let items = await orderItems(jie, o1)
  const tableNo = items.tableNo
  assert.ok(tableNo && tableNo.startsWith('E'), '带着桌号')
  assert.deepEqual(items.products.map((x) => [x.productId, x.productName, x.quantity, x.stored]),
    [[p.macallan, '麦卡伦 12 年', 2, 0], [p.yamazaki, '山崎 12 年', 1, 0], [p.gt, '金汤力', 1, 0]], '单上能存 2 瓶麦卡伦')
  assert.equal(items.customer, null, '还没存过，没有能沿用的客人')

  const two = await storeOk(jie, { orderId: o1, productId: p.macallan, count: 2 }, '从单上一次存 2 瓶')
  assert.equal(two.length, 2)
  let w = await one(jie, two[0])
  assert.deepEqual([w.productName, w.picUrl, w.tableNo], ['麦卡伦 12 年', '/demo/x.jpg', tableNo], '酒名、图片、桌号从单上来')
  const over = await store(jie, { orderId: o1, productId: p.macallan })
  failWith(over, WINE_ORDER_EXCEEDED, '再存 1 瓶')
  assert.equal(over.msg, '这款酒最多还能存 0 瓶')
  failWith(await store(jie, { orderId: o1, productId: p.hibiki }), WINE_ORDER_PRODUCT_INVALID, '单上没有的酒')
  failWith(await store(jie, { orderId: o1, productName: '手填的' }), WINE_ORDER_PRODUCT_INVALID, '从单上存只能选单上的酒')

  items = await orderItems(jie, o1)
  assert.equal(items.products.find((x) => x.productId === p.macallan).stored, 2)
  assert.deepEqual(items.customer, { wineId: two[1], customerName: '王先生', phoneTail: '6621' }, '能沿用的客人只有尾号')
  // 第二次存（开过的一瓶山崎）沿用客人：店员手里只有尾号，取的时候报原来的手机号能取
  const [y] = await storeOk(jie, { orderId: o1, productId: p.yamazaki, remain: 50, copyCustomerFrom: two[1], ...NO_CUSTOMER }, '沿用客人')
  w = await one(jie, y)
  assert.deepEqual([w.customerName, w.customerPhone, w.phoneTail, w.remain], ['王先生', null, '6621', 50], '店员手里只有尾号')
  assert.equal((await one(A, y)).customerPhone, WANG.customerPhone, '店主看得到完整号码')
  ok(await take(jie, y, 0), '报原来的手机号能取')

  // 沿用别的单上的、不是从单上存的：拒
  const o2 = await openWith([{ productId: p.macallan, quantity: 1 }])
  failWith(await store(jie, { orderId: o2, productId: p.macallan, copyCustomerFrom: two[0], ...NO_CUSTOMER }), WINE_CUSTOMER_INVALID, '沿用别的单上的客人')
  failWith(await store(jie, { productName: '野格', copyCustomerFrom: two[0], ...NO_CUSTOMER }), WINE_CUSTOMER_INVALID, '不是从单上存的不能沿用')
  fail(await store(jie, { orderId: o2, productId: p.macallan, ...NO_CUSTOMER }), '没沿用就要填客人')

  // 结清了照样能存（不能多存）；作废一瓶以后又能存 1 瓶
  ok(await post(A, '/bar/pay/pay', { orderId: o1, method: 3, amount: 128000 * 2 + 98000 + 6800 }), '收齐，结清')
  failWith(await store(jie, { orderId: o1, productId: p.macallan }), WINE_ORDER_EXCEEDED, '结清了也不能多存')
  ok(await post(A, '/bar/wine/void', { id: two[0], reason: '存错了' }), '店主作废一瓶')
  assert.equal((await orderItems(jie, o1)).products.find((x) => x.productId === p.macallan).stored, 1, '作废的不算')
  ok(await store(jie, { orderId: o1, productId: p.macallan }), '已结清的单，作废一瓶以后又能存 1 瓶')

  // 撤台的单
  const o3 = ok(await post(A, '/bar/order/open', { tableId: table(), guests: 2 }), '开台')
  ok(await post(A, '/bar/order/cancel', { id: o3 }), '撤台')
  failWith(await store(jie, { orderId: o3, productId: p.macallan }), WINE_ORDER_INVALID, '撤台的单存酒')
  failWith(await get(jie, '/bar/wine/order-items', { orderId: o3 }), WINE_ORDER_INVALID, '撤台的单看能存什么')
  failWith(await get(jie, '/bar/wine/order-items', { orderId: 99999999 }), WINE_ORDER_INVALID, '没有这张单')

  // 并台：先从 o4 存一瓶，再把 o4 并进 o5。并走的单存不了；o5 上算上 o4 存过的，客人也能沿用
  const o4 = await openWith([{ productId: p.macallan, quantity: 1 }])
  const [fromO4] = await storeOk(jie, { orderId: o4, productId: p.macallan, customerName: '李先生', customerPhone: '13700002222' }, '从 o4 存一瓶')
  const o5 = await openWith([{ productId: p.gt, quantity: 1 }])
  ok(await post(A, '/bar/order/merge', { fromId: o4, toId: o5 }), '并台')
  failWith(await store(jie, { orderId: o4, productId: p.macallan }), WINE_ORDER_INVALID, '并走的单存酒')
  items = await orderItems(jie, o5)
  const mergedMac = items.products.find((x) => x.productId === p.macallan)
  assert.deepEqual(
    {
      productId: mergedMac.productId,
      productName: mergedMac.productName,
      specText: mergedMac.specText,
      picUrl: mergedMac.picUrl,
      quantity: mergedMac.quantity,
      stored: mergedMac.stored,
      refunded: mergedMac.refunded,
      left: mergedMac.left,
    },
    { productId: p.macallan, productName: '麦卡伦 12 年', specText: null, picUrl: '/demo/x.jpg', quantity: 1, stored: 1, refunded: 0, left: 0 },
    '并进来的麦卡伦已经存过了',
  )
  assert.deepEqual(items.customer, { wineId: fromO4, customerName: '李先生', phoneTail: '2222' }, '并进来的单上存过的客人也能沿用')
  failWith(await store(jie, { orderId: o5, productId: p.macallan }), WINE_ORDER_EXCEEDED, '并进来的单上已经存过，不能再多存')
  ok(await store(jie, { orderId: o5, productId: p.gt, copyCustomerFrom: fromO4, ...NO_CUSTOMER }), '沿用并进来的单上的客人')

  // 两个不同的操作编号同时从同一张单各存 2 瓶（单上 2 瓶）：只成功一个
  const o6 = await openWith([{ productId: p.macallan, quantity: 2 }])
  const both = await Promise.all([1, 2].map(() => store(jie, { orderId: o6, productId: p.macallan, count: 2, requestId: rid() })))
  assert.equal(both.filter((x) => x.code === 0).length, 1, `只成功一个：${both.map((x) => x.code + ' ' + x.msg).join('；')}`)
  const lost = both.find((x) => x.code !== 0)
  failWith(lost, WINE_ORDER_EXCEEDED, '另一个')
  assert.equal(lost.msg, '这款酒最多还能存 0 瓶')
  assert.equal((await orderItems(jie, o6)).products[0].stored, 2)

  // 单上有团购套餐：套餐那一行不算，套餐里的杯照列、能存
  const set = await addGroupon(A, { platform: 1, type: 1, name: '威士忌套餐', price: 99900, contents: [{ qty: 1, productIds: [p.macallan] }, { qty: 2, productIds: [p.gt] }] })
  const o7 = await openWith([{ grouponId: set, quantity: 1 }])
  items = await orderItems(jie, o7)
  assert.deepEqual(items.products.map((x) => [x.productId, x.quantity]).sort((a, b) => a[0] - b[0]),
    [[p.macallan, 1], [p.gt, 2]].sort((a, b) => a[0] - b[0]), '套餐那一行不算，套餐里的杯照列')
  assert.ok(!items.products.some((x) => !x.productId || x.productName === '威士忌套餐'), '没有套餐那一行')
  const [fromSet] = await storeOk(jie, { orderId: o7, productId: p.macallan }, '存套餐里的那瓶')
  assert.equal((await one(jie, fromSet)).productName, '麦卡伦 12 年')
  failWith(await store(jie, { orderId: o7, productId: p.macallan }), WINE_ORDER_EXCEEDED, '套餐里只有 1 瓶')
})

test('⑤ 取酒要报对完整手机号：错了提示还能试几次；店员连错 5 次取不了，店主报对了能取，之后清零', async () => {
  const [id] = await storeOk(jie, { productName: '麦卡伦 18 年', remain: 100 }, '存一瓶')
  const miss = () => Number(wineCol(id, 'phone_miss'))
  fail(await take(jie, id, 0, '1380000'), '手机号要 11 位')
  fail(await post(jie, '/bar/wine/take', { id, remainAfter: 0 }), '不报手机号')
  assert.equal(miss(), 0, '格式不对不算一次错')
  for (let left = 4; left >= 1; left--) {
    const r = await take(jie, id, 0, '13800000000')
    failWith(r, WINE_PHONE_WRONG, '报错手机号')
    assert.equal(r.msg, `手机号不对，还能试 ${left} 次`)
  }
  assert.equal(miss(), 4)
  failWith(await take(jie, id, 0, '13800000001'), WINE_PHONE_LOCKED, '第 5 次错')
  assert.equal(miss(), 5)
  failWith(await take(jie, id, 0), WINE_PHONE_LOCKED, '锁住以后，店员报对了也取不了')
  failWith(await take(zhou, id, 0), WINE_PHONE_LOCKED, '换个店员也不行')
  assert.equal(miss(), 5, '锁住以后不再往上加')
  let w = await one(jie, id)
  assert.deepEqual([w.phoneLocked, w.canTake], [true, false])
  w = await one(A, id)
  assert.deepEqual([w.phoneLocked, w.canTake], [true, true], '店主照样能取')
  // 店主报错：只说手机号不对，不算次数
  const r = await take(A, id, 50, '13800000000')
  failWith(r, WINE_PHONE_WRONG, '店主报错')
  assert.equal(r.msg, '手机号不对')
  assert.equal(miss(), 5)
  ok(await take(A, id, 50), '店主报对了能取')
  assert.equal(miss(), 0, '报对了就清零')
  w = await one(jie, id)
  assert.deepEqual([w.phoneLocked, w.canTake, w.remain], [false, true, 50])
  failWith(await take(jie, id, 40, '13800000000'), WINE_PHONE_WRONG, '清零以后店员又能试')
  ok(await take(jie, id, 30), '店员报对了能取')
  assert.equal(miss(), 0)
})

test('⑥ 过期的谁都取不了，错误次数也不加；店主延期以后店员能取；到期当天照旧能取', async () => {
  const [id] = await storeOk(jie, { productName: '山崎 18 年', remain: 100 }, '存一瓶')
  const day = await today()
  wineSql(id, `expire_at = '${addDays(day, -3)}'`)
  let w = await one(jie, id)
  assert.deepEqual([w.daysLeft, w.expired, w.canTake], [-3, true, false])
  assert.ok((await list(jie)).expiredCount >= 1, '名单上数得到过期的')
  const r = await take(jie, id, 0)
  failWith(r, WINE_EXPIRED, '店员取过期的')
  assert.equal(r.msg, '已过期 3 天，请店主先延期')
  failWith(await take(A, id, 0), WINE_EXPIRED, '店主也取不了')
  failWith(await take(jie, id, 0, '13800000000'), WINE_EXPIRED, '过期的拿来试号码也试不了')
  assert.equal(Number(wineCol(id, 'phone_miss')), 0, '错误次数没加')
  ok(await post(A, '/bar/wine/extend', { id, days: 30 }), '店主延 30 天')
  w = await one(jie, id)
  assert.deepEqual([w.expireAt, w.daysLeft, w.expired, w.canTake], [addDays(day, 30), 30, false, true], '从今天往后延')
  ok(await take(jie, id, 0), '延期以后店员能取')
  // 到期当天
  const [last] = await storeOk(jie, { productName: '山崎 18 年', remain: 100 }, '再存一瓶')
  wineSql(last, `expire_at = '${day}'`)
  w = await one(jie, last)
  assert.deepEqual([w.daysLeft, w.expired, w.canTake], [0, false, true])
  ok(await take(jie, last, 0), '到期当天照旧能取')
})

test('⑦ 店员只拿尾号；店员按称呼、4 位尾号找，输完整号码只按最后 4 位找；店主按完整号码只找到号码完全一样的', async () => {
  const [qian] = await storeOk(jie, { customerName: '钱女士', customerPhone: '13912345678', productName: '响 17 年' }, '钱女士存一瓶')
  const [sun] = await storeOk(jie, { customerName: '孙先生', customerPhone: '13955555678', productName: '响 21 年' }, '孙先生存一瓶（尾号一样、中间不一样）')
  const both = [qian, sun]
  const found = (l) => l.list.map((x) => x.id).filter((x) => both.includes(x)).sort((a, b) => a - b)
  const q = (await list(jie)).list.find((x) => x.id === qian)
  assert.deepEqual([q.customerPhone, q.phoneTail], [null, '5678'], '店员的名单里只有尾号')
  assert.equal((await list(A)).list.find((x) => x.id === qian).customerPhone, '13912345678', '店主的名单里有完整号码')
  const d = await one(jie, qian)
  assert.deepEqual([d.customerPhone, d.phoneTail], [null, '5678'], '店员看详情也只有尾号')
  assert.deepEqual(found(await list(jie, '5678')), both, '按 4 位尾号')
  assert.deepEqual(found(await list(jie, '钱')), [qian], '按称呼')
  assert.deepEqual(found(await list(jie, '13912345678')), both, '店员照客人报的整个号码输：只按最后 4 位找')
  assert.deepEqual(found(await list(jie, '13900005678')), both, '中间几位不对也搜得到：说明没比中间几位')
  assert.deepEqual(found(await list(jie, '1234')), [], '按中间几位搜不到')
  assert.deepEqual(found(await list(jie, '12345')), [], '别的长度的数字只按称呼找')
  assert.deepEqual(found(await list(A, '13912345678')), [qian], '店主按完整号码：只有号码完全一样的')
  assert.deepEqual(found(await list(A, '13900005678')), [], '店主按完整号码：中间不一样的不算')
  assert.deepEqual(found(await list(A, '5678')), both, '店主也能按尾号')
})

test('⑧ 编辑：只有店主；改手机号、余量（可以改多）、酒柜，记一条"编辑"（手机号只写尾号）；取完、作废的不能改', async () => {
  const [id] = await storeOk(jie, { productId: p.macallan, remain: 50, locker: 'A-3' }, '存一瓶剩 5 成的')
  failWith(await edit(jie, { id, remain: 70 }), OWNER_ONLY, '店员编辑')
  ok(await edit(A, { id, customerPhone: '13800008888', remain: 70, locker: 'B-1' }), '店主改手机号、余量、酒柜')
  let w = await one(jie, id)
  assert.deepEqual([w.phoneTail, w.remain, w.locker], ['8888', 70, 'B-1'])
  const log = w.logs[0]
  assert.deepEqual([log.type, log.remainAfter, log.operatedByName], [EDIT, 70, owner])
  assert.equal(log.note, '手机号 尾号6621→尾号8888；余量 0.5支→0.7支；酒柜 A-3→B-1')
  failWith(await take(jie, id, 0), WINE_PHONE_WRONG, '改完以后旧号码取不了')
  ok(await take(jie, id, 60, '13800008888'), '新号码能取')
  // 改了手机号，错误次数清零
  wineSql(id, 'phone_miss = 5')
  ok(await edit(A, { id, customerPhone: '13800009999' }), '再改一次手机号')
  assert.equal(Number(wineCol(id, 'phone_miss')), 0, '错误次数清零')
  // 什么都没改就不记
  const n = (await one(A, id)).logs.length
  ok(await edit(A, { id, customerPhone: '13800009999', remain: 60, locker: 'B-1', productId: p.macallan }), '照原样再存一次')
  assert.equal((await one(A, id)).logs.length, n, '什么都没改，不多一条记录')
  // 酒柜传空串就清空
  ok(await edit(A, { id, locker: '' }), '清空酒柜')
  w = await one(A, id)
  assert.deepEqual([w.locker, w.logs[0].note], [null, '酒柜 B-1→无'])
  // 换酒、改成手填的
  ok(await edit(A, { id, productId: p.yamazaki }), '换成酒单上的山崎')
  w = await one(A, id)
  assert.deepEqual([w.productName, w.logs[0].note], ['山崎 12 年', '酒 麦卡伦 12 年→山崎 12 年'])
  ok(await edit(A, { id, productName: '客人自带的威士忌', customerName: '王总' }), '改成手填的酒名、改称呼')
  w = await one(A, id)
  assert.deepEqual([w.productName, w.picUrl, w.customerName, w.logs[0].note], ['客人自带的威士忌', null, '王总', '称呼 王先生→王总；酒 山崎 12 年→客人自带的威士忌'])
  // 余量不能改成 0、不能填 35；能改多（改正记错的）
  failWith(await edit(A, { id, remain: 0 }), WINE_REMAIN_INVALID, '改成 0（取完要走取酒）')
  failWith(await edit(A, { id, remain: 35 }), WINE_REMAIN_INVALID, '改成 35')
  ok(await edit(A, { id, remain: 100 }), '改成未开封')
  assert.equal((await one(A, id)).logs[0].note, '余量 0.6支→整瓶 1支')
  // 取完、作废的不能改
  ok(await take(A, id, 0, '13800009999'), '取完')
  failWith(await edit(A, { id, customerName: '李先生' }), WINE_NOT_STORED, '取完的不能改')
  const [v] = await storeOk(jie, { productName: '野格' }, '再存一瓶')
  ok(await post(A, '/bar/wine/void', { id: v, reason: '客人不要了' }), '作废')
  failWith(await edit(A, { id: v, customerName: '李先生' }), WINE_NOT_STORED, '作废的不能改')
  failWith(await edit(A, { id: 99999999, customerName: '李先生' }), WINE_NOT_EXISTS, '没有这一瓶')
})

test('⑨ 撤销最近一次取酒：余量回到取之前、那条取酒划掉、多一条撤销；取完的回到存着；不是最近一条、撤过的、店员都撤不了', async () => {
  const [id] = await storeOk(jie, { productName: '格兰菲迪 18 年', remain: 100 }, '存一瓶')
  ok(await take(zhou, id, 50), '小周取到 5 成')
  failWith(await undo(jie, id), OWNER_ONLY, '店员撤销')
  assert.equal((await one(A, id)).canUndo, true)
  assert.equal((await one(jie, id)).canUndo, false, '店员看到的是不能撤')
  assert.equal((await list(A)).list.find((x) => x.id === id).canUndo, true, '店主的名单上也标着能撤')
  ok(await undo(A, id), '店主撤销')
  let w = await one(A, id)
  assert.deepEqual([w.remain, w.status, w.canUndo], [100, 0, false])
  assert.deepEqual(w.logs.map((l) => [l.type, l.remainAfter, l.undone]), [[UNDO, 100, false], [TAKE, 50, true], [STORE, 100, false]])
  assert.equal(w.logs[1].undoneByName, owner)
  assert.ok(w.logs[1].undoneAt > 0, '写着几点撤销的')
  assert.match(w.logs[0].note, /^撤销 \d{2}-\d{2} \d{2}:\d{2} 小周的取酒$/)
  failWith(await undo(A, id), WINE_UNDO_INVALID, '撤过的不能再撤（最近一条是"撤销取酒"）')
  // 取完以后撤销：回到存着
  ok(await take(jie, id, 0), '取完')
  failWith(await get(jie, '/bar/wine/get', { id }), WINE_NOT_EXISTS, '店员看不到取完的')
  ok(await undo(A, id), '撤销取完')
  w = await one(jie, id)
  assert.deepEqual([w.remain, w.status], [100, 0], '取完的回到存着，店员又看得到了')
  // 不是最近一条撤不了
  ok(await take(jie, id, 50), '取到 5 成')
  ok(await post(A, '/bar/wine/extend', { id, days: 30 }), '再延个期')
  failWith(await undo(A, id), WINE_UNDO_INVALID, '最近一条是延期')
  failWith(await undo(A, 99999999), WINE_NOT_EXISTS, '没有这一瓶')
})

test('⑨ 撤销老数据：剩 3/4 的老酒换成 8 成，取到 5 成再撤销，回到 8 成；老取酒记录没有"取之前还剩多少"，照前一条推', async () => {
  const [id] = await storeOk(jie, { productName: '老酒', remain: 70 }, '存一瓶')
  // 装成整改 E 之前存的：余量和存入记录都是 3/4
  wineSql(id, 'remain = 75')
  sql(`update bar_wine_log set remain_after = 75 where wine_id = ${Number(id)} and tenant_id = ${Number(A.tenantId)}`)
  // 补老数据（照 053）：还存着的酒余量换成最近的几成，记录不改
  wineSql(id, 'remain = LEAST(90, GREATEST(10, ROUND(remain / 10) * 10))')
  assert.equal((await one(A, id)).remain, 80)
  ok(await take(jie, id, 50), '取到 5 成')
  ok(await undo(A, id), '撤销')
  assert.equal((await one(A, id)).remain, 80, '照取酒记录上的"取之前还剩多少"回，不是记录里的 3/4')
  // 老取酒记录（整改 E 之前）没有 remain_before：照前一条记录的"做完还剩多少"
  const [old] = await storeOk(jie, { productName: '老酒', remain: 70 }, '再存一瓶')
  ok(await take(jie, old, 40), '取到 4 成')
  sql(`update bar_wine_log set remain_before = null where wine_id = ${Number(old)} and tenant_id = ${Number(A.tenantId)} and type = 2`)
  ok(await undo(A, old), '撤销老取酒')
  assert.equal((await one(A, old)).remain, 70)
})

test('⑨ 两个请求同时撤销同一次取酒：只撤一次（后一个等前一个做完，认出那一次已经撤了，回成功），不会撤两次', async () => {
  const [id] = await storeOk(jie, { productName: '并发撤销', remain: 100 }, '存一瓶')
  ok(await take(jie, id, 30), '取到 3 成')
  ok(await take(jie, id, 10), '再取到 1 成')
  const rs = await Promise.all([undo(A, id), undo(A, id)])
  assert.ok(rs.every((r) => r.code === 0), `都回成功：${rs.map((r) => r.code + ' ' + r.msg).join('；')}`)
  const w = await one(A, id)
  assert.equal(w.logs.filter((l) => l.type === UNDO).length, 1, '只有一条撤销')
  assert.deepEqual([w.remain, w.logs[1].undone, w.logs[2].undone], [30, true, false], '只撤了后一次取酒，前一次没被撤掉')
})

test('⑩ 历史只给店主按完整手机号查：在存、取完、作废的都有；店员按编号取不到取完的', async () => {
  const PHONE = '13600001111'
  const ZHOU = { customerName: '周女士', customerPhone: PHONE }
  const [a] = await storeOk(jie, { ...ZHOU, productName: '酒一' }, '存一瓶')
  const [b] = await storeOk(jie, { ...ZHOU, productName: '酒二' }, '存一瓶')
  const [c] = await storeOk(jie, { ...ZHOU, productName: '酒三' }, '存一瓶')
  ok(await take(jie, b, 0, PHONE), '取完一瓶')
  ok(await post(A, '/bar/wine/void', { id: c, reason: '不要了' }), '作废一瓶')
  const h = ok(await get(A, '/bar/wine/history', { phone: PHONE }), '店主查历史')
  assert.deepEqual(h.map((x) => [x.id, x.status]), [[c, 2], [b, 1], [a, 0]], '晚存的在前，各种状态都有')
  assert.equal(h[0].customerPhone, PHONE, '店主看得到完整号码')
  failWith(await get(jie, '/bar/wine/history', { phone: PHONE }), OWNER_ONLY, '店员查历史')
  failWith(await get(A, '/bar/wine/history', { phone: '1111' }), WINE_HISTORY_PHONE_INVALID, '不是 11 位')
  failWith(await get(A, '/bar/wine/history', {}), WINE_HISTORY_PHONE_INVALID, '没填')
  failWith(await get(jie, '/bar/wine/get', { id: b }), WINE_NOT_EXISTS, '店员按编号取不到取完的')
  failWith(await get(jie, '/bar/wine/get', { id: c }), WINE_NOT_EXISTS, '店员按编号取不到作废的')
  assert.equal((await one(A, b)).status, 1, '店主取得到')
})

test('⑪ 照片：回编号和地址，挂上以后不登录也能看、串改一位 404，没挂上的打不开；只收 JPG、PNG、WEBP，最多 4 MB；只挂单瓶、只挂一次；取酒、编辑能拍，撤销取酒连照片一起撤', async () => {
  const up = await uploadPhoto(jie, TINY_JPG)
  assert.equal(up.code, 0, `传照片：${up.code} ${up.msg}`)
  const { id: photoId, url } = up.data
  assert.match(url, /^\/bar\/photo\/view\?id=\d+&k=[0-9a-f]{32}$/)
  assert.equal(url.match(/id=(\d+)/)[1], String(photoId))
  assert.equal((await viewPhoto(url)).status, 404, '还没挂到记录上的，随机串对也打不开（不让拿来当图床）')
  failWith(await uploadPhoto(jie, '<svg xmlns="http://www.w3.org/2000/svg"><script>alert(1)</script></svg>', 'x.svg', 'image/svg+xml'), PHOTO_TYPE_INVALID, 'SVG')
  failWith(await uploadPhoto(jie, '<html><body><script>alert(1)</script></body></html>', 'x.jpg', 'image/jpeg'), PHOTO_TYPE_INVALID, 'HTML 装成 JPG')
  failWith(await uploadPhoto(jie, bigJpg(4 * 1024 * 1024)), PHOTO_TOO_BIG, '超过 4 MB')

  // 存一瓶时挂上：详情和记录里都有地址；挂上以后不登录就能打开
  const [id] = await storeOk(jie, { productName: '带照片的', photoId }, '存一瓶带照片')
  let w = await one(jie, id)
  assert.deepEqual([w.photoUrl, w.logs[0].photoUrl], [url, url])
  const view = await viewPhoto(url)
  assert.deepEqual([view.status, view.type], [200, 'image/jpeg'], '挂上以后不登录直接打开')
  assert.ok(view.bytes.equals(TINY_JPG), '看到的就是传上去的那张')
  const bad = url.slice(0, -1) + (url.endsWith('0') ? '1' : '0')
  assert.equal((await viewPhoto(bad)).status, 404, '随机串改一位')
  assert.equal((await viewPhoto(`/bar/photo/view?id=${photoId}`)).status, 404, '不带随机串')
  // 同一张照片不能挂两次（整个没存进去）
  const before = (await list(jie)).storedCount
  failWith(await store(jie, { productName: '再挂一次', photoId }), PHOTO_NOT_EXISTS, '同一张照片挂第二次')
  assert.equal((await list(jie)).storedCount, before, '挂不上就整个没存')
  // 一次存 3 瓶不能挂
  const p2 = (await uploadPhoto(jie, TINY_JPG)).data
  failWith(await store(jie, { productName: '三瓶', count: 3, photoId: p2.id }), WINE_PHOTO_ONE_BOTTLE, '一次存 3 瓶挂照片')
  // 取一部分时拍一张：这一瓶换成新照片；撤销这次取酒，照片也回到存的时候那张
  ok(await take(jie, id, 50, WANG.customerPhone, { photoId: p2.id }), '取一部分，拍一张')
  w = await one(A, id)
  assert.deepEqual([w.photoUrl, w.logs[0].type, w.logs[0].photoUrl], [p2.url, TAKE, p2.url])
  ok(await undo(A, id), '撤销这次取酒')
  assert.equal((await one(A, id)).photoUrl, url, '取酒时拍的那张跟着撤掉')
  // 编辑时换一张
  const p3 = (await uploadPhoto(A, TINY_JPG)).data
  ok(await edit(A, { id, photoId: p3.id }), '编辑时换一张')
  w = await one(A, id)
  assert.deepEqual([w.photoUrl, w.logs[0].type, w.logs[0].note, w.logs[0].photoUrl], [p3.url, EDIT, '新照片', p3.url])
  // 取完不挂照片
  const p4 = (await uploadPhoto(jie, TINY_JPG)).data
  ok(await take(jie, id, 0, WANG.customerPhone, { photoId: p4.id }), '取完（带了照片也不挂）')
  assert.equal((await one(A, id)).photoUrl, p3.url)
  // 没开通存酒的店传不了
  failWith(await uploadPhoto(B, TINY_JPG), MODULE_OFF, 'B 店没开通存酒')
  // 看图不用登录，传图要登录；平台进店只能看：传不了、存不了，能看名单和历史
  assert.equal((await uploadPhoto(null, TINY_JPG)).code, 401, '不登录传不了')
  const seen = ok(await get(visit(ctx.root, A), '/bar/wine/history', { phone: WANG.customerPhone }), '平台进店看历史')
  assert.ok(seen.some((x) => x.id === id), '平台进店看得到')
  const n = (await list(A)).storedCount
  failWith(await uploadPhoto(visit(ctx.root, A), TINY_JPG), PLATFORM_VIEW_ONLY, '平台进店传照片')
  failWith(await post(visit(ctx.root, A), '/bar/wine/store', { ...WANG, productName: '平台存的', remain: 100, count: 1 }), PLATFORM_VIEW_ONLY, '平台进店存酒')
  failWith(await post(visit(ctx.root, A), '/bar/wine/setting-save', { defaultDays: 30 }), PLATFORM_VIEW_ONLY, '平台进店改默认天数')
  assert.equal((await list(A)).storedCount, n, '平台进店什么都没存进去')
})

test('⑫ 模块关了：查、取、延期、作废、编辑、撤销、历史照常；新存、拍照、在单上存、设默认天数不行；从没开过的店查也不行', async () => {
  const [w1] = await storeOk(jie, { productName: '关前存的一', remain: 100 }, '关之前存一瓶')
  const [w2] = await storeOk(jie, { productName: '关前存的二', remain: 100 }, '关之前存一瓶')
  const o = await openWith([{ productId: p.macallan, quantity: 1 }])
  await setModules(ctx.root, A, ['wine'], false)
  try {
    const me = ok(await get(jie, '/bar/shop/me'), '我是谁')
    assert.ok(me.modulesOff.includes('wine') && !me.modules.includes('wine'), 'me.modulesOff 里有存酒')
    const l = await list(jie)
    assert.equal(l.readonly, true, '名单标着只读')
    assert.ok(l.list.some((x) => x.id === w1), '关了照样查得到')
    ok(await get(jie, '/bar/wine/get', { id: w1 }), '看详情')
    ok(await take(jie, w1, 50), '取酒（照样要报对号码）')
    failWith(await take(jie, w1, 30, '13800000000'), WINE_PHONE_WRONG, '报错照样拦')
    ok(await post(A, '/bar/wine/extend', { id: w1, days: 30 }), '延期')
    ok(await edit(A, { id: w1, locker: 'C-9' }), '编辑')
    ok(await take(jie, w1, 30), '再取一些')
    ok(await undo(A, w1), '撤销上次取酒')
    ok(await post(A, '/bar/wine/void', { id: w2, reason: '不续费了' }), '作废')
    assert.ok(ok(await get(A, '/bar/wine/history', { phone: WANG.customerPhone }), '历史').some((x) => x.id === w2), '历史照常')
    failWith(await store(jie, { productName: '新存的' }), MODULE_OFF, '新存')
    failWith(await store(jie, { orderId: o, productId: p.macallan }), MODULE_OFF, '在单上存')
    failWith(await get(jie, '/bar/wine/order-items', { orderId: o }), MODULE_OFF, '看单上能存什么')
    failWith(await uploadPhoto(jie, TINY_JPG), MODULE_OFF, '拍照')
    failWith(await get(jie, '/bar/wine/setting'), MODULE_OFF, '读默认天数')
    failWith(await post(A, '/bar/wine/setting-save', { defaultDays: 30 }), MODULE_OFF, '设默认天数')
  } finally {
    await setModules(ctx.root, A, ['wine'])
  }
  assert.equal((await list(jie)).readonly, false, '再开回来就不是只读了')
  assert.ok(!ok(await get(jie, '/bar/shop/me'), '我是谁').modulesOff.includes('wine'))
  // 从没开过的 B 店：查也不行
  failWith(await get(B, '/bar/wine/list'), MODULE_OFF, 'B 店从没开过，查不了')
  // 平台对一家从没开过存酒的店点"关"：不算开过，modulesOff 里没有，查也不行
  await setModules(ctx.root, B, ['wine'], false)
  assert.ok(!ok(await get(B, '/bar/shop/me'), 'B 店我是谁').modulesOff.includes('wine'), '从没开过的点"关"，不算开过')
  failWith(await get(B, '/bar/wine/list'), MODULE_OFF, 'B 店点了"关"以后查也不行')
})

test('⑬ 防重复：同一个操作编号存两次还是那几瓶；五个请求同时发也只有那几瓶；编号用过、填的不一样报"操作编号重复了"', async () => {
  const countOf = (r) => Number(sql(`select count(*) from bar_wine where tenant_id = ${Number(A.tenantId)} and request_id = '${r}'`)[0])
  const requestId = rid()
  const body = { productName: '防重复', count: 3, requestId }
  const first = await storeOk(jie, body, '存 3 瓶')
  assert.equal(first.length, 3)
  assert.deepEqual(await storeOk(jie, body, '同一个编号再来一次'), first, '原样回那 3 瓶')
  failWith(await store(jie, { ...body, count: 2 }), REQUEST_ID_REUSED, '编号用过、瓶数不一样')
  failWith(await store(jie, { ...body, customerPhone: '13800004444' }), REQUEST_ID_REUSED, '编号用过、客人不一样')
  failWith(await store(zhou, body), REQUEST_ID_REUSED, '编号用过、换了个人')
  assert.equal(countOf(requestId), 3)
  // 同一个编号五个请求同时发
  const r2 = rid()
  const rs = await Promise.all(Array.from({ length: 5 }, () => store(jie, { productName: '同时来', count: 3, requestId: r2 })))
  assert.ok(rs.every((r) => r.code === 0), `都回成功：${rs.map((r) => r.code + ' ' + r.msg).join('；')}`)
  assert.ok(rs.every((r) => JSON.stringify(r.data) === JSON.stringify(rs[0].data)), '回的都是同一批')
  assert.equal(countOf(r2), 3, '库里只有 3 瓶')
  // 从单上存也一样
  const o = await openWith([{ productId: p.macallan, quantity: 2 }])
  const r3 = rid()
  const a = await storeOk(jie, { orderId: o, productId: p.macallan, requestId: r3 }, '从单上存 1 瓶')
  assert.deepEqual(await storeOk(jie, { orderId: o, productId: p.macallan, requestId: r3 }, '同一个编号再来'), a)
  assert.equal((await orderItems(jie, o)).products[0].stored, 1, '还是只存了 1 瓶')
})

test('⑭ 交班单：取酒、编辑、撤销都记在这一班；被撤销的取酒照列、写"已撤销"，不算进取几次；交了的班不变', async () => {
  await closeShift()
  const shiftId = ok(await post(A, '/bar/shift/open', {}), '开班')
  const [id] = await storeOk(jie, { productName: '交班单', remain: 100 }, '存一瓶')
  ok(await take(jie, id, 50), '取到 5 成')
  ok(await edit(A, { id, locker: 'D-1' }), '编辑')
  ok(await take(jie, id, 30), '再取到 3 成')
  ok(await undo(A, id), '撤销后一次取酒')
  let part = await winePart()
  assert.deepEqual(part.cells.map((c) => [c.label, c.value]), [['存', '1 瓶'], ['取', '1 次']], '撤销掉的那次不算')
  const texts = part.rows.map((r) => r.text)
  assert.match(texts[0], /^撤销取酒 · 王先生 · 交班单 · 撤销 \d{2}-\d{2} \d{2}:\d{2} 阿杰的取酒$/)
  assert.deepEqual(texts.slice(1), [
    '取 · 王先生 · 交班单 · 余瓶 0.3 支（已撤销）',
    '编辑 · 王先生 · 交班单 · 酒柜 无→D-1',
    '取 · 王先生 · 交班单 · 余瓶 0.5 支',
    '存 · 王先生 · 交班单 · 整瓶 1 支'
  ])
  assert.deepEqual(part.rows.map((r) => r.who), [owner, '阿杰', owner, '阿杰', '阿杰'])

  // 交了的班里的取酒被撤销：那一班的交班单不变，撤销记在现在这一班
  const [id2] = await storeOk(jie, { productName: '跨班', remain: 100 }, '存一瓶')
  ok(await take(jie, id2, 60), '取到 6 成')
  ok(await post(A, '/bar/shift/close', { shiftId, cashCounted: 0 }), '交班')
  const closed = ok(await get(A, '/bar/shift/get', { id: shiftId }), '交了的班').report.parts.find((x) => x.module === 'wine')
  assert.equal(closed.cells.find((c) => c.label === '取').value, '2 次')
  ok(await post(A, '/bar/shift/open', {}), '开下一班')
  ok(await undo(A, id2), '撤销上一班的取酒')
  const again = ok(await get(A, '/bar/shift/get', { id: shiftId }), '再看交了的班').report.parts.find((x) => x.module === 'wine')
  assert.deepEqual(again, closed, '交了的班交班单不变')
  part = await winePart()
  assert.ok(part.rows.some((r) => r.text.startsWith('撤销取酒 · 王先生 · 跨班 · ')), '撤销记在现在这一班')
  assert.deepEqual(part.cells.map((c) => [c.label, c.value]), [['存', '0 瓶'], ['取', '0 次']])
})

test('⑭ 没有班时：店主编辑、撤销不开班，记录上没有班次、营业日对；关着存酒时取的酒也进交班单', async () => {
  await closeShift()
  const [id] = await storeOk(jie, { productName: '没班时', remain: 100 }, '存一瓶（没班不开班）')
  ok(await take(jie, id, 50), '取一部分（没班不开班）')
  ok(await undo(A, id), '店主撤销')
  ok(await edit(A, { id, locker: 'E-1' }), '店主编辑')
  assert.equal(await currentShiftId(A), null, '没有凭空开出一班')
  const day = await today()
  assert.deepEqual(sql(`select type, ifnull(shift_id, 'null'), biz_date from bar_wine_log where wine_id = ${Number(id)} and tenant_id = ${Number(A.tenantId)} order by id`),
    [`${STORE}\tnull\t${day}`, `${TAKE}\tnull\t${day}`, `${UNDO}\tnull\t${day}`, `${EDIT}\tnull\t${day}`], '记录上没有班次，营业日是今天')
  assert.equal((await one(jie, id)).storedDate, day, '没班时存的："存入"是那一刻往前推 6 小时的日期（就是今天的营业日）')
  failWith(await undo(A, id), WINE_UNDO_INVALID, '最近一条是编辑，不能再撤')
  // 关着存酒时取的酒也进交班单
  ok(await post(A, '/bar/shift/open', {}), '开班')
  await setModules(ctx.root, A, ['wine'], false)
  try {
    ok(await take(jie, id, 20), '关着时取酒')
    const part = await winePart()
    assert.ok(part, '关着存酒，交班单里照样有这一块')
    assert.deepEqual([part.cells.find((c) => c.label === '取').value, part.rows[0].text], ['1 次', '取 · 王先生 · 没班时 · 余瓶 0.2 支'])
  } finally {
    await setModules(ctx.root, A, ['wine'])
  }
})

// ========== 整改 E 核对以后补的：防重复只比存进去那一刻填的、取酒带操作编号、撤销和编辑不盖掉别人刚做的、照片防乱传 ==========

test('⑬ 存酒防重复只比存进去那一刻填的：存进去以后被取过、改过，原样重发照样认得出；改了酒柜、存多久、照片也算不一样；沿用客人存的，换着手机号重发回的都一样（试不出号码）', async () => {
  const countOf = (r) => Number(sql(`select count(*) from bar_wine where tenant_id = ${Number(A.tenantId)} and request_id = '${r}'`)[0])
  // 存进去以后被取过一部分、店主改过称呼：原样重发照样认出是同一次，不多存
  const r1 = rid()
  const body = { productName: '存后变过', remain: 100, count: 1, requestId: r1 }
  const [a] = await storeOk(jie, body, '存一瓶')
  ok(await take(jie, a, 50), '取到 5 成')
  ok(await edit(A, { id: a, customerName: '王总' }), '店主改称呼')
  assert.deepEqual(await storeOk(jie, body, '回包丢了，原样重发'), [a], '认出是同一次')
  // 改了酒柜、存多久、照片：也算不一样，报"操作编号重复了"（商家端灰字写"已按改之前填的存入"，不换编号再存一遍）
  failWith(await store(jie, { ...body, locker: 'Z-9' }), REQUEST_ID_REUSED, '改了酒柜')
  failWith(await store(jie, { ...body, days: 60 }), REQUEST_ID_REUSED, '改了存多久')
  const ph = ok(await uploadPhoto(jie, TINY_JPG), '传一张')
  failWith(await store(jie, { ...body, photoId: ph.id }), REQUEST_ID_REUSED, '加了照片')
  assert.equal(countOf(r1), 1, '一瓶都没多存')

  // 沿用客人存的那一瓶：同一个编号换成手填的手机号重发，猜对猜错回的都是"重复了"，试不出完整号码；只有照原样沿用的重发才认得出
  const o = await openWith([{ productId: p.macallan, quantity: 2 }])
  const [src] = await storeOk(A, { orderId: o, productId: p.macallan, customerName: '王先生', customerPhone: '13812345678' }, '店主从单上存第一瓶')
  const r2 = rid()
  const copy = { orderId: o, productId: p.macallan, copyCustomerFrom: src, ...NO_CUSTOMER, requestId: r2 }
  const [c] = await storeOk(jie, copy, '阿杰沿用客人存第二瓶（手里只有尾号）')
  for (const phone of ['13812345678', '13800005678', '13811115678']) {
    failWith(await store(jie, { orderId: o, productId: p.macallan, customerName: '王先生', customerPhone: phone, requestId: r2 }), REQUEST_ID_REUSED,
      `同一个编号换成手填的 ${phone} 重发`)
  }
  assert.deepEqual(await storeOk(jie, copy, '照原样沿用重发（单上已经存满了）'), [c], '认得出是同一次')
  assert.equal(countOf(r2), 1)
  assert.deepEqual([Number(wineCol(src, 'phone_miss')), Number(wineCol(c, 'phone_miss'))], [0, 0], '没碰错误次数')
  // 手填客人存的：同一个编号改成沿用重发，也报"重复了"
  const o2 = await openWith([{ productId: p.macallan, quantity: 2 }])
  const r3 = rid()
  const [t1] = await storeOk(jie, { orderId: o2, productId: p.macallan, requestId: r3 }, '手填客人存一瓶')
  failWith(await store(jie, { orderId: o2, productId: p.macallan, copyCustomerFrom: t1, ...NO_CUSTOMER, requestId: r3 }), REQUEST_ID_REUSED, '同一个编号改成沿用重发')
  assert.equal(countOf(r3), 1)
})

test('⑮ 取酒带操作编号：回包丢了原样再点不会多取（取完的那瓶也认得出）；换了剩几成、换了瓶、换了人报"重复了"；同时发五次只取一次', async () => {
  const takes = (id) => Number(sql(`select count(*) from bar_wine_log where wine_id = ${Number(id)} and tenant_id = ${Number(A.tenantId)} and type = ${TAKE}`)[0])
  const [a] = await storeOk(jie, { productName: '取酒防重复', remain: 100 }, '存一瓶')
  const [b] = await storeOk(jie, { productName: '取酒防重复二', remain: 100 }, '再存一瓶')
  const r1 = rid()
  ok(await take(jie, a, 50, WANG.customerPhone, { requestId: r1 }), '取到 5 成')
  ok(await take(jie, a, 50, WANG.customerPhone, { requestId: r1 }), '回包丢了原样再点：回成功')
  assert.deepEqual([(await one(jie, a)).remain, takes(a)], [50, 1], '只取了一次')
  failWith(await take(jie, a, 40, WANG.customerPhone, { requestId: r1 }), REQUEST_ID_REUSED, '同一个编号换了剩几成')
  failWith(await take(jie, b, 50, WANG.customerPhone, { requestId: r1 }), REQUEST_ID_REUSED, '同一个编号拿去取另一瓶')
  failWith(await take(zhou, a, 50, WANG.customerPhone, { requestId: r1 }), REQUEST_ID_REUSED, '别人拿同一个编号')
  assert.deepEqual([(await one(jie, a)).remain, takes(a), (await one(jie, b)).remain], [50, 1, 100], '都没多取')
  // 取完：这一瓶已经不在存了，原样再点照样认得出（不报"已经取完或作废了"）
  const r2 = rid()
  ok(await take(jie, a, 0, WANG.customerPhone, { requestId: r2 }), '取完')
  ok(await take(jie, a, 0, WANG.customerPhone, { requestId: r2 }), '取完的回包丢了再点：回成功')
  assert.equal(takes(a), 2)
  // 同一个编号五个请求同时发：只取一次
  const r3 = rid()
  const rs = await Promise.all(Array.from({ length: 5 }, () => take(jie, b, 30, WANG.customerPhone, { requestId: r3 })))
  assert.ok(rs.every((r) => r.code === 0), `都回成功：${rs.map((r) => r.code + ' ' + r.msg).join('；')}`)
  assert.deepEqual([(await one(jie, b)).remain, takes(b)], [30, 1], '只取了一次')
  // 报错了手机号的那一次没取成：同一个编号报对了照样能取
  const [c] = await storeOk(jie, { productName: '取酒防重复三', remain: 100 }, '存一瓶')
  const r4 = rid()
  failWith(await take(jie, c, 60, '13800000000', { requestId: r4 }), WINE_PHONE_WRONG, '报错手机号')
  ok(await take(jie, c, 60, WANG.customerPhone, { requestId: r4 }), '同一个编号报对了')
  assert.deepEqual([(await one(jie, c)).remain, takes(c)], [60, 1])
})

test('⑨ 撤销要带上看着的那一条取酒：看过以后又有人取过，报"这瓶刚有人取过"，不撤成别人那一次；回包丢了再点认出撤过了，回成功、不撤第二次', async () => {
  const [id] = await storeOk(jie, { productName: '撤销看着的', remain: 100 }, '存一瓶')
  ok(await take(jie, id, 50), '阿杰取到 5 成')
  const seen = (await one(A, id)).logs[0].id
  ok(await take(zhou, id, 20), '店主看过详情以后，小周又取到 2 成')
  failWith(await undo(A, id, seen), WINE_UNDO_STALE, '照刚才看到的那一次撤')
  let w = await one(A, id)
  assert.deepEqual([w.remain, w.logs[0].type, w.logs[0].undone, w.logs[1].undone], [20, TAKE, false, false], '什么都没撤')
  const latest = w.logs[0].id
  ok(await undo(A, id, latest), '刷新以后撤小周那一次')
  const n = (await one(A, id)).logs.length
  ok(await undo(A, id, latest), '回包丢了再点：认出那一次已经撤了，回成功（界面上不显示"没撤成"）')
  w = await one(A, id)
  assert.deepEqual([w.remain, w.logs.filter((l) => l.type === UNDO).length, w.logs.length], [50, 1, n], '没撤第二次，也没多一条记录')
  assert.equal(w.logs[2].undone, false, '阿杰那一次没被撤掉')
  // 撤过以后又有人取过：照撤过的那一条再点，不算"撤过了"（最近一条不是撤它的），报"这瓶刚有人取过"
  ok(await take(jie, id, 30), '阿杰又取到 3 成')
  failWith(await undo(A, id, latest), WINE_UNDO_STALE, '照撤过的那一条再点')
  assert.equal((await one(A, id)).remain, 30, '阿杰这一次没被撤掉')
  failWith(await post(A, '/bar/wine/undo-take', { id }), BAD_PARAM, '不说撤哪一次')
})

test('⑧ 编辑改余量要带上打开时看到的余量：打开以后有人取过，报"余量刚变过"，不把那一下盖掉；余量没改的照改别的', async () => {
  const [id] = await storeOk(jie, { productName: '编辑看着的', remain: 80 }, '存一瓶剩 8 成的')
  const seen = (await one(A, id)).remain
  ok(await take(jie, id, 50), '店主打开编辑以后，阿杰取到 5 成')
  failWith(await edit(A, { id, remain: 70, remainSeen: seen }), WINE_EDIT_STALE, '照刚才看到的 8 成改成 7 成')
  assert.equal((await one(A, id)).remain, 50, '阿杰取的那一下没被盖掉')
  ok(await edit(A, { id, locker: 'K-1', remain: 50, remainSeen: seen }), '余量跟现在一样（不算改）、只改酒柜')
  let w = await one(A, id)
  assert.deepEqual([w.remain, w.locker, w.logs[0].note], [50, 'K-1', '酒柜 无→K-1'])
  ok(await edit(A, { id, remain: 70, remainSeen: 50 }), '刷新以后再改')
  w = await one(A, id)
  assert.deepEqual([w.remain, w.logs[0].note], [70, '余量 0.5支→0.7支'])
  const n = w.logs.length
  ok(await edit(A, { id, remain: 70, remainSeen: 50 }), '回包丢了再点同一个')
  assert.deepEqual([(await one(A, id)).remain, (await one(A, id)).logs.length], [70, n], '已经是 7 成，什么都没改，不多记一条')
  failWith(await post(A, '/bar/wine/edit', { id, remain: 60 }), BAD_PARAM, '改余量不带打开时看到的')
})

test('⑪ 照片防乱传：一个人一天里传了没存的最多 30 张，挂上了的不算；一天以前没挂上的，再传时真删掉，挂上的留着', async () => {
  const li = await addStaff(A, '小李', { extPerms: { tableWineStoreOther: true } })
  const ups = []
  for (let i = 0; i < 30; i++) ups.push(ok(await uploadPhoto(li, TINY_JPG), `传第 ${i + 1} 张`))
  failWith(await uploadPhoto(li, TINY_JPG), PHOTO_TOO_MANY, '第 31 张')
  ok(await uploadPhoto(jie, TINY_JPG), '别人照样能传')
  const [id] = await storeOk(li, { productName: '防乱传', photoId: ups[0].id }, '挂上一张')
  ok(await uploadPhoto(li, TINY_JPG), '挂上一张就不算没存的，又能传一张')
  failWith(await uploadPhoto(li, TINY_JPG), PHOTO_TOO_MANY, '又满了')
  // 都挪到两天以前：再传时没挂上的那 30 张真删掉，挂上的那张留着、照样能看
  const tid = Number(A.tenantId), uid = Number(li.userId)
  sql(`update bar_photo set create_time = now() - interval 2 day where tenant_id = ${tid} and uploaded_by = ${uid}`)
  ok(await uploadPhoto(li, TINY_JPG), '一天以前的不算了，能传')
  assert.deepEqual(sql(`select count(*), sum(ref_id is null) from bar_photo where tenant_id = ${tid} and uploaded_by = ${uid}`), ['2\t1'],
    '只剩挂上的那张和刚传的这张')
  assert.equal((await viewPhoto((await one(A, id)).photoUrl)).status, 200, '挂上的那张照样能看')
})

// ========== 整改 E 第 2 轮核对以后补的 ==========

test('⑯ 在单上存按"酒款 + 规格"分开数："单杯""整瓶"各数各的，套餐里的整瓶跟单点的整瓶合在一起；存进去的那一瓶带着规格', async () => {
  const cat = ok(await post(A, '/bar/category/create', { name: '分规格的酒' }), '建分类')
  const m = ok(await post(A, '/bar/product/create', {
    categoryId: cat, name: '麦卡伦 18 年', price: 8800,
    specs: [{ name: '规格', options: [{ name: '单杯', priceDelta: 0 }, { name: '整瓶', priceDelta: 90000 }] }]
  }), '建一款分单杯、整瓶卖的酒')
  const set = await addGroupon(A, { platform: 1, type: 1, name: '整瓶套餐', price: 99900, contents: [{ qty: 1, productIds: [m], specs: [{ group: '规格', option: '整瓶' }] }] })
  const o = ok(await post(A, '/bar/order/open', { tableId: table(), guests: 2 }), '开台')
  ok(await post(A, '/bar/order/place', {
    orderId: o,
    items: [{ productId: m, quantity: 2, specs: [{ group: '规格', option: '单杯' }] }, { productId: m, quantity: 1, specs: [{ group: '规格', option: '整瓶' }] }]
  }), '点 2 单杯、1 整瓶')
  ok(await post(A, '/bar/order/place', { orderId: o, items: [{ grouponId: set, quantity: 1 }] }), '再点一份整瓶套餐')
  let items = await orderItems(jie, o)
  assert.deepEqual(items.products.map((x) => [x.productId, x.productName, x.specText, x.quantity, x.stored]),
    [[m, '麦卡伦 18 年', '单杯', 2, 0], [m, '麦卡伦 18 年', '整瓶', 2, 0]], '单杯、整瓶分两行；套餐里的整瓶跟单点的整瓶合在一起')
  // 存一瓶整瓶（带操作编号）：这一瓶记着规格；同一个编号换了规格报"重复了"
  const r1 = rid()
  const [a] = await storeOk(jie, { orderId: o, productId: m, specText: '整瓶', requestId: r1 }, '存一瓶整瓶')
  let w = await one(jie, a)
  assert.deepEqual([w.productName, w.specText], ['麦卡伦 18 年', '整瓶'])
  assert.deepEqual(await storeOk(jie, { orderId: o, productId: m, specText: '整瓶', requestId: r1 }, '原样重发'), [a], '认出是同一次')
  failWith(await store(jie, { orderId: o, productId: m, specText: '单杯', requestId: r1 }), REQUEST_ID_REUSED, '同一个编号换了规格')
  ok(await store(jie, { orderId: o, productId: m, specText: '整瓶' }), '再存一瓶整瓶')
  const over = await store(jie, { orderId: o, productId: m, specText: '整瓶' })
  failWith(over, WINE_ORDER_EXCEEDED, '整瓶一共 2 瓶')
  assert.equal(over.msg, '这款酒最多还能存 0 瓶')
  items = await orderItems(jie, o)
  assert.deepEqual(items.products.map((x) => [x.specText, x.stored]), [['单杯', 0], ['整瓶', 2]], '单杯那一行没被整瓶占掉')
  // 不带规格、带一个单上没有的规格：单上没有这一样
  failWith(await store(jie, { orderId: o, productId: m }), WINE_ORDER_PRODUCT_INVALID, '不带规格')
  failWith(await store(jie, { orderId: o, productId: m, specText: '一扎' }), WINE_ORDER_PRODUCT_INVALID, '单上没有的规格')
  // 按杯卖的规格算不算能存，用户还没定：现在照样能存，只是分开数，酒名后面写"单杯"，店员看得出客人是按杯点的
  const [g] = await storeOk(jie, { orderId: o, productId: m, specText: '单杯' }, '存单杯')
  assert.equal((await one(jie, g)).specText, '单杯')
  assert.deepEqual((await orderItems(jie, o)).products.map((x) => [x.specText, x.stored]), [['单杯', 1], ['整瓶', 2]])
  // 交班单上那一块：酒名后面跟着规格
  const part = await winePart()
  assert.ok(part && part.rows.some((r) => r.text === '存 · 王先生 · 麦卡伦 18 年 · 单杯 · 整瓶 1 支'), part ? part.rows.map((r) => r.text).join(' / ') : '没有存取酒那一块')
  // 从存酒页存（不是从单上存的）：带了规格也不看
  const [own] = await storeOk(jie, { productId: m, specText: '整瓶' }, '从存酒页存')
  assert.equal((await one(jie, own)).specText, null)
  // 店主换酒：原来的规格跟着清掉，记录里写带规格的原酒名
  ok(await edit(A, { id: a, productId: p.yamazaki }), '换成山崎')
  w = await one(A, a)
  assert.deepEqual([w.productName, w.specText, w.logs[0].note], ['山崎 12 年', null, '酒 麦卡伦 18 年 · 整瓶→山崎 12 年'])
})

test('④ 在单上存能沿用的客人只从还存着的那几瓶里挑：取完、作废的那一瓶不回它的客人，也不能拿来沿用', async () => {
  const o = await openWith([{ productId: p.macallan, quantity: 3 }])
  const [a] = await storeOk(jie, { orderId: o, productId: p.macallan }, '存一瓶（王先生）')
  const LI = { customerName: '李先生', customerPhone: '13700003333' }
  const [b] = await storeOk(jie, { orderId: o, productId: p.macallan, ...LI }, '再存一瓶（李先生）')
  assert.deepEqual((await orderItems(jie, o)).customer, { wineId: b, customerName: '李先生', phoneTail: '3333' }, '最近存的是李先生')
  ok(await take(jie, b, 0, LI.customerPhone), '李先生那一瓶取完了')
  assert.deepEqual((await orderItems(jie, o)).customer, { wineId: a, customerName: '王先生', phoneTail: '6621' },
    '取完的那一瓶更新，也只回还存着的那一瓶')
  failWith(await store(jie, { orderId: o, productId: p.macallan, copyCustomerFrom: b, ...NO_CUSTOMER }), WINE_CUSTOMER_INVALID, '拿取完的那一瓶沿用')
  ok(await post(A, '/bar/wine/void', { id: a, reason: '存错了' }), '店主作废王先生那一瓶')
  assert.equal((await orderItems(jie, o)).customer, null, '存过的都取完、作废了：没得沿用（店员拿不到那两位客人是谁）')
  failWith(await store(jie, { orderId: o, productId: p.macallan, copyCustomerFrom: a, ...NO_CUSTOMER }), WINE_CUSTOMER_INVALID, '拿作废的那一瓶沿用')
  ok(await store(jie, { orderId: o, productId: p.macallan }), '现填客人照样能存')
})

test('⑧ 编辑回包丢了再点保存：带的照片已经挂在这一瓶上，当照片没改（不报"照片没传上"、不多一条"新照片"）；挂在别的瓶上的照样挂不上', async () => {
  const [id] = await storeOk(jie, { productName: '编辑重发', remain: 100 }, '存一瓶')
  const ph = ok(await uploadPhoto(A, TINY_JPG), '传一张')
  const body = { id, customerPhone: '13800007777', photoId: ph.id }
  ok(await edit(A, body), '改手机号、换照片')
  let w = await one(A, id)
  const n = w.logs.length
  assert.deepEqual([w.photoUrl, w.logs[0].note, w.logs[0].photoUrl], [ph.url, '手机号 尾号6621→尾号7777；新照片', ph.url])
  ok(await edit(A, body), '回包丢了，原样再点保存')
  w = await one(A, id)
  assert.deepEqual([w.photoUrl, w.logs.length, w.customerPhone], [ph.url, n, '13800007777'], '照片还是那张，没多一条记录')
  ok(await edit(A, { id, photoId: ph.id }), '只带这张照片再点：也当没改')
  assert.equal((await one(A, id)).logs.length, n)
  // 挂在别的瓶上的照片：照样挂不上
  const [other] = await storeOk(jie, { productName: '另一瓶', remain: 100 }, '再存一瓶')
  failWith(await edit(A, { id: other, photoId: ph.id }), PHOTO_NOT_EXISTS, '拿这一瓶的照片去编辑另一瓶')
  assert.equal((await one(A, other)).photoUrl, null)
})

test('⑥ 延期带上看着的到期日：回包丢了再点（刚延过），报"到期日刚变过"，不会延两回；照新的到期日再点能接着延', async () => {
  const [id] = await storeOk(jie, { productName: '延期重发', remain: 100 }, '存一瓶')
  const seen = (await one(A, id)).expireAt
  ok(await post(A, '/bar/wine/extend', { id, days: 30, expireSeen: seen }), '延 30 天')
  const after = (await one(A, id)).expireAt
  assert.equal(after, addDays(seen, 30))
  failWith(await post(A, '/bar/wine/extend', { id, days: 30, expireSeen: seen }), WINE_EXTEND_STALE, '回包丢了，照原来的到期日再点')
  assert.equal((await one(A, id)).expireAt, after, '没延两回')
  ok(await post(A, '/bar/wine/extend', { id, days: 30, expireSeen: after }), '照新的到期日再延')
  const w = await one(A, id)
  assert.deepEqual([w.expireAt, w.logs.filter((l) => l.type === 3).length], [addDays(after, 30), 2])
})

test('⑥ 延期的说明给人看的只写月日（"延到 12-30"，跟"12-12 到期"一个写法）：存酒详情的记录、交班单上一个说法；库里记的照旧带年份', async () => {
  await closeShift()
  ok(await post(A, '/bar/shift/open', {}), '开班')
  const [id] = await storeOk(jie, { productName: '延期写法', remain: 100 }, '存一瓶')
  ok(await post(A, '/bar/wine/extend', { id, days: 30 }), '店主延 30 天')
  const w = await one(A, id)
  const md = w.expireAt.slice(5)
  assert.match(md, /^\d{2}-\d{2}$/)
  assert.equal(w.logs[0].note, `延到 ${md}`, '详情的记录只写月日')
  const part = await winePart()
  assert.equal(part.rows[0].text, `延期 · 王先生 · 延期写法 · 延到 ${md}`, '交班单上一个说法')
  assert.deepEqual(sql(`select note from bar_wine_log where wine_id = ${Number(id)} and tenant_id = ${Number(A.tenantId)} and type = 3`),
    [`延到 ${w.expireAt}`], '库里记的照旧是带年份的原文')
})

test('⑮ 取酒的操作编号，那一次后来被店主撤销了：原样再点报"操作编号重复了"，不当成取过了、也不再取一次', async () => {
  const [id] = await storeOk(jie, { productName: '取后撤销', remain: 100 }, '存一瓶')
  const r = rid()
  ok(await take(jie, id, 50, WANG.customerPhone, { requestId: r }), '取到 5 成（当作回包丢了）')
  ok(await undo(A, id), '店主撤销了这一次')
  failWith(await take(jie, id, 50, WANG.customerPhone, { requestId: r }), REQUEST_ID_REUSED, '原样再点')
  assert.equal((await one(jie, id)).remain, 100, '没再取一次')
  ok(await take(jie, id, 50, WANG.customerPhone, { requestId: rid() }), '换个编号照常取')
})
