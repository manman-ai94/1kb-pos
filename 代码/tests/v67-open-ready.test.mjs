// 0.6.7 "真店开业四块"用到的后端，一条一条守住：
// 1. 单品固定提成（/bar/perf/rule、/bar/perf/rule-save 的 products）：新增、改金额、删掉（不带它就是删）都对；
//    团购套餐那一栏（groupons）原样带回不丢；只有店主能改（店长也不行）；按份给的提成真的算出来。
// 2. 酒品"是否可存酒"（canStore）：新增不传是 false；page、get 都回；修改不传就不改。
//    充卡档位的短标（tag）：读出来没有是空串，默认四档也是；存、读对得上；超过 6 个字报"短标最多 6 个字"。
// 3. 常用签单人白名单（/bar/credit-signer/list、create、delete）：增删查、去首尾空格、重名、1 到 16 个字、最多 50 个；
//    外场服务员能读不能改；两家店互相看不到、删不了；名单不管签单本身（不在名单里的名字照样能签，删了名单里的人签单记录还在）。
// 4. 开台例送（/bar/open-gift/get、save 和开台时的钩子）：
//    - 规则读写、校验、越权、两家店各是各的；
//    - 命中才送：在售、规则开着、区域符合；沽清、下架、删了、规则关着、区域不符都不送，开台照常成功；
//    - 落在单上：单价 0、整行算送的、金额 0、带 openGift；照常进出品统计；
//    - 不计：应收、实收、营业额（看板的赠送也不含）、低消的已消费额、任何人的业绩和单数、按份给的固定提成、
//      员工的赠送额度、看板和交班单上的赠送；
//    - 搭台子单、已结清的桌上接出来的新单、客人扫码自己开的待认领单（认领也不补）不送；预订到店照送；
//    - 换桌、并台不重复送也不丢；只剩例送的单能撤台、随单清掉、不算整单作废；客人不要可以照普通退单退。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, enableCreditSign, addGroupon, setModules, quota, rid, sql } from './lib.mjs'

const WX = 1, CASH = 3
const FORBIDDEN = 403
const PRESET_TAG = 1100041015
const SIGNER_NAME = 1100044001, SIGNER_DUP = 1100044002, SIGNER_MANY = 1100044003, SIGNER_GONE = 1100044004
const ONLY_OPEN_GIFT = 1100005060
const GIFT_NO_PRODUCT = 1100045001, GIFT_BAD_PRODUCT = 1100045002, GIFT_BAD_QTY = 1100045003, GIFT_BAD_AREA = 1100045004
const NO_RULE = { enabled: false, productId: null, productName: null, productStatus: null, quantity: 1, areaIds: [] }

let ctx, A, B, boss, jie, wai, hall, box, bArea, cat, set
const p = {}
const halls = [], boxes = [], bTables = []
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const put = (who, path, body) => call('PUT', path, { ...who, body })
const del = (who, path, query) => call('DELETE', path, { ...who, query })
const get = (who, path, query) => call('GET', path, { ...who, query })
const guestPost = (path, body) => call('POST', path, { body })
const sleep = (ms) => new Promise((r) => setTimeout(r, ms))
const hallT = () => { const t = halls.shift(); assert.ok(t, '大厅的桌不够用了'); return t }
const boxT = () => { const t = boxes.shift(); assert.ok(t, '包厢的桌不够用了'); return t }
const open = async (t, who = jie, extra = {}) => ok(await post(who, '/bar/order/open', { tableId: t.id, guests: 2, staffId: who.userId, ...extra }), '开台 ' + t.no)
const place = async (id, productId = p.gt, quantity = 1, who = jie) => ok(await post(who, '/bar/order/place', { orderId: id, items: [{ productId, quantity }], requestId: rid() }), '点单')
const cash = (id, amount, who = jie) => post(who, '/bar/pay/pay', { orderId: id, method: CASH, amount, clearTable: true, requestId: rid() })
const order = async (id) => ok(await get(jie, '/bar/order/get', { id }), '取单')
const items = async (id) => (await order(id)).batches.flatMap((b) => b.items)
const gifts = async (id) => (await items(id)).filter((i) => i.openGift)
const info = async (id) => ok(await get(jie, '/bar/pay/info', { orderId: id }), '取账')
const row = async (id) => ok(await get(jie, '/bar/order/open-list'), '桌台上的单').find((o) => o.id === id)
const pulse = async () => ok(await get(A, '/bar/work/pulse', { range: 'today' }), '看板')
const bossBoard = async () => ok(await get(A, '/bar/work/boss'), '老板工作台')
const perfLine = async (name) => ok(await get(A, '/bar/perf/board', { range: 'today' }), '提成排行').list.find((l) => l.name === name) || { amount: 0, commission: 0, orderCount: 0 }
const rankOf = async (name) => ok(await get(A, '/bar/work/team-rank', { range: 'today' }), '销售业绩排行').staff.find((s) => s.name === name) || { amount: 0, salesAmount: 0, orderCount: 0 }
const report = async () => ok(await get(A, '/bar/shift/current'), '当前班').report
const outputOf = async (productId) => (ok(await get(A, '/bar/output/board', { range: 'day' }), '出品统计').products.find((x) => x.id === productId) || { quantity: 0 }).quantity
const rule = async (who = A) => ok(await get(who, '/bar/perf/rule'), '提成规则')
const giftRule = async (who = A) => ok(await get(who, '/bar/open-gift/get'), '开台例送规则')
const saveGift = (who, body) => post(who, '/bar/open-gift/save', body)
const signers = async (who = A) => ok(await get(who, '/bar/credit-signer/list'), '常用签单人')
const presets = async (who = A) => ok(await get(who, '/bar/member/presets'), '充卡档位')
const product = async (id) => ok(await get(A, '/bar/product/get', { id }), '一款酒')
const inPage = async (id) => ok(await get(A, '/bar/product/page', { pageNo: 1, pageSize: 100 }), '酒单').list.find((x) => x.id === id)
// 一组"不能被例送带动"的数：看板的实收和赠送、老板工作台的赠送和退单金额、阿杰的赠送额度、业绩、交班单
const snapshot = async () => {
  const pl = await pulse(), bb = await bossBoard(), r = await report(), line = await perfLine('阿杰'), rk = await rankOf('阿杰')
  return {
    rev: pl.rev, orders: pl.orders, pulseGift: pl.giftAmount, pulseGiftCount: pl.giftCount, discount: pl.discountAmount,
    bossGift: bb.giftAmount, bossGiftCount: bb.giftCount, bossVoid: bb.voidAmount, today: bb.today,
    quotaUsed: (await quota(jie)).used,
    perf: line.amount, perfOrders: line.orderCount, commission: line.commission, sales: rk.salesAmount, rankAmount: rk.amount,
    received: r ? r.received : 0, shiftGift: r ? r.giftAmount : 0, shiftGiftCount: r ? r.giftCount : 0, shiftOrders: r ? r.orderCount : 0,
    cancel: r ? r.cancelCount : 0, cashExpected: r ? r.cashExpected - r.floatAmount : 0
  }
}

before(async () => {
  ctx = await createShops(['A', 'B'], '开业四块测试')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['member', 'perf', 'output'])
  await setModules(ctx.root, B, ['member', 'perf'])
  hall = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  box = ok(await post(A, '/bar/area/create', { name: '包厢' }), '建区域')
  ok(await post(A, '/bar/table/batch-create', { areaId: hall, prefix: 'H', start: 1, count: 20, seats: 4 }), '建大厅的桌')
  ok(await post(A, '/bar/table/batch-create', { areaId: box, prefix: 'K', start: 1, count: 30, seats: 8 }), '建包厢的桌')
  for (const t of ok(await get(A, '/bar/table/list'), '桌台')) (t.areaId === box ? boxes : halls).push(t)
  bArea = ok(await post(B, '/bar/area/create', { name: '大厅' }), 'B 店建区域')
  ok(await post(B, '/bar/table/batch-create', { areaId: bArea, prefix: 'B', start: 1, count: 3, seats: 4 }), 'B 店建桌')
  bTables.push(...ok(await get(B, '/bar/table/list'), 'B 店桌台'))
  cat = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  p.gt = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建商品')
  p.ng = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '尼格罗尼', price: 7800 }), '建商品')
  p.fp = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '果盘', price: 8800, specs: [{ name: '大小', options: [{ name: '小份', priceDelta: 0 }, { name: '大份', priceDelta: 3000 }] }] }), '建商品')
  const bCat = ok(await post(B, '/bar/category/create', { name: '招牌' }), 'B 店建分类')
  p.b = ok(await post(B, '/bar/product/create', { categoryId: bCat, name: 'B 店的酒', price: 100 }), 'B 店建商品')
  set = await addGroupon(A, { platform: 1, type: 1, name: '双人特调', price: 9900, contents: [{ qty: 2, productIds: [p.gt] }] })
  // 店长：除了"看账和提成"都开；阿杰：收银，能送、每班最多送 500；外场小陈：什么都没开
  boss = await addStaff(A, '店长老周', { canVoid: true, canGift: true, discountFloor: 70, canRefund: true, canShift: true, canSeeSales: true, canPromo: true, canAdmin: true })
  jie = await addStaff(A, '阿杰', { canShift: true, canRefund: true, canVoid: true, canGift: true, giftCap: 50000 })
  await enableCreditSign(A, jie)
  wai = await addStaff(A, '外场小陈', {})
})
after(async () => { await ctx.cleanup() })

// ========== 一、单品固定提成 ==========

test('① 单品固定提成：新增、改金额、删掉都对，团购套餐那一栏原样带回不丢；店长改不了；按份给的提成真算出来', async () => {
  const fixed = async () => (await rule()).products.map((x) => [x.productId, x.amount])
  const sets = async () => (await rule()).groupons.map((x) => [x.grouponId, x.amount])
  const back = async () => (await rule()).groupons.map((g) => ({ grouponId: g.grouponId, amount: g.amount }))
  // 新增：金汤力每杯提 5 元；团购套餐每份提 3 元
  ok(await post(A, '/bar/perf/rule-save', { rateBp: 1000, products: [{ productId: p.gt, amount: 500 }], groupons: [{ grouponId: set, amount: 300 }] }), '存规则')
  assert.deepEqual(await fixed(), [[p.gt, 500]])
  assert.deepEqual(await sets(), [[set, 300]])
  let r = await rule()
  assert.deepEqual([r.rateBp, r.products[0].name, r.products[0].price, r.products[0].removed], [1000, '金汤力', 6800, false])
  // 改金额、再加一款：界面把读到的团购套餐原样带回来
  ok(await post(A, '/bar/perf/rule-save', { rateBp: 1000, products: [{ productId: p.gt, amount: 800 }, { productId: p.ng, amount: 1200 }], groupons: await back() }), '改金额、加一款')
  assert.deepEqual(await fixed(), [[p.gt, 800], [p.ng, 1200]])
  assert.deepEqual(await sets(), [[set, 300]], '团购套餐那一栏没丢')
  // 店长（非店主）改不了，什么都没变
  assert.equal((await post(boss, '/bar/perf/rule-save', { rateBp: 5000, products: [] })).code, FORBIDDEN, '店长改不了提成规则')
  assert.equal((await post(wai, '/bar/perf/rule-save', { rateBp: 5000, products: [] })).code, FORBIDDEN)
  assert.deepEqual([(await rule()).rateBp, await fixed()], [1000, [[p.gt, 800], [p.ng, 1200]]])
  // 乱填的：同一款填两次、金额是负数、别家店的酒
  assert.notEqual((await post(A, '/bar/perf/rule-save', { rateBp: 1000, products: [{ productId: p.gt, amount: 1 }, { productId: p.gt, amount: 2 }] })).code, 0)
  assert.notEqual((await post(A, '/bar/perf/rule-save', { rateBp: 1000, products: [{ productId: p.gt, amount: -1 }] })).code, 0)
  assert.notEqual((await post(A, '/bar/perf/rule-save', { rateBp: 1000, products: [{ productId: p.b, amount: 100 }] })).code, 0, '别家店的酒设不了')
  // 删掉金汤力（不带它就是删）；果盘也设上（后面例送的测试要用：例送的果盘不给这份提成）
  ok(await post(A, '/bar/perf/rule-save', { rateBp: 1000, products: [{ productId: p.ng, amount: 1200 }, { productId: p.fp, amount: 1000 }], groupons: await back() }), '删掉金汤力')
  assert.deepEqual(await fixed(), [[p.ng, 1200], [p.fp, 1000]])
  assert.deepEqual(await sets(), [[set, 300]])
  assert.deepEqual(await fixed().then((x) => x.map((y) => y[0]).includes(p.gt)), false)
  // 规则存完过两秒才生效。尼格罗尼 2 杯按份给 12 × 2；金汤力没单设了，按 10% 给
  await sleep(2200)
  const before = await perfLine('阿杰')
  const id = await open(hallT())
  await place(id, p.ng, 2)
  await place(id, p.gt, 1)
  ok(await cash(id, 7800 * 2 + 6800), '结清')
  const after = await perfLine('阿杰')
  assert.equal(after.amount - before.amount, 22400)
  assert.equal(after.commission - before.commission, 1200 * 2 + 680, '尼格罗尼按份 24 元，金汤力按比例 6.8 元')
})

// ========== 二、两个字段 ==========

test('② 酒品是否可存酒：新增不传是 false，page 和 get 都回，修改不传就不改', async () => {
  const a = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '山崎 12', price: 268000 }), '新增不传')
  const b = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '白州 12', price: 238000, canStore: true }), '新增传 true')
  const c = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '柠檬水', price: 1800, canStore: false }), '新增传 false')
  assert.deepEqual([(await product(a)).canStore, (await product(b)).canStore, (await product(c)).canStore], [false, true, false])
  assert.deepEqual([(await inPage(a)).canStore, (await inPage(b)).canStore, (await inPage(c)).canStore], [false, true, false])
  assert.equal((await inPage(p.gt)).canStore, false, '以前建的酒是 false')
  // 修改不传：不改（名字、价钱照改）
  ok(await put(A, '/bar/product/update', { id: b, categoryId: cat, name: '白州 12 年', price: 248000 }), '改名改价、不传 canStore')
  let pb = await product(b)
  assert.deepEqual([pb.name, pb.price, pb.canStore], ['白州 12 年', 248000, true], '可存酒没被改掉')
  ok(await put(A, '/bar/product/update', { id: a, categoryId: cat, name: '山崎 12', price: 268000 }), '不传')
  assert.equal((await product(a)).canStore, false)
  // 修改传了就改
  ok(await put(A, '/bar/product/update', { id: b, categoryId: cat, name: '白州 12 年', price: 248000, canStore: false }), '改成不可存')
  ok(await put(A, '/bar/product/update', { id: a, categoryId: cat, name: '山崎 12', price: 268000, canStore: true }), '改成可存')
  assert.deepEqual([(await product(a)).canStore, (await product(b)).canStore], [true, false])
  assert.deepEqual([(await inPage(a)).canStore, (await inPage(b)).canStore], [true, false])
  // 外场改不了
  assert.equal((await put(wai, '/bar/product/update', { id: a, categoryId: cat, name: '山崎 12', price: 268000, canStore: false })).code, FORBIDDEN)
  assert.equal((await product(a)).canStore, true)
  // 只是标记：标了"不可存"的酒，这一轮照旧能下单（存酒流程的校验一样没改）
  const id = await open(hallT())
  await place(id, b, 1)
  ok(await cash(id, 248000), '结清')
})

test('② 充卡档位的短标：没有是空串（默认四档也是）；存、读对得上；超过 6 个字报"短标最多 6 个字"', async () => {
  assert.deepEqual(await presets(), [20000, 50000, 100000, 200000].map((principal) => ({ principal, gift: 0, tag: '', giftCoupons: [] })), '默认四档，短标都是空串')
  ok(await post(A, '/bar/member/presets-save', { presets: [{ principal: 100000, gift: 10000, tag: ' 最划算 ' }, { principal: 30000, gift: 0 }, { principal: 500000, gift: 80000, tag: '老板推荐款' }, { principal: 50000, gift: 2000, tag: '' }] }), '存四档')
  assert.deepEqual(await presets(), [
    { principal: 30000, gift: 0, tag: '', giftCoupons: [] },
    { principal: 50000, gift: 2000, tag: '', giftCoupons: [] },
    { principal: 100000, gift: 10000, tag: '最划算', giftCoupons: [] },
    { principal: 500000, gift: 80000, tag: '老板推荐款', giftCoupons: [] }
  ], '按本金从小到大；不传、传空的是空串；首尾空格去掉；正好 6 个字能存')
  const r = await post(A, '/bar/member/presets-save', { presets: [{ principal: 30000, gift: 0, tag: '一二三四五六七' }] })
  assert.deepEqual([r.code, r.msg], [PRESET_TAG, '短标最多 6 个字'])
  assert.equal((await presets()).length, 4, '报错的那一次什么都没改')
  assert.equal((await presets(jie))[2].tag, '最划算', '收银看得到')
  assert.deepEqual((await presets(B)).map((x) => x.tag), ['', '', '', ''], '别家店的不受影响')
  assert.equal((await post(boss, '/bar/member/presets-save', { presets: [{ principal: 30000, gift: 0, tag: '混' }] })).code, FORBIDDEN, '店长存不了')
  // 充值本身照旧不看档位、不看短标
  ok(await post(jie, '/bar/member/topup', { phone: '13800006701', name: '陈总', principal: 12300, gift: 0, payMethod: WX, requestId: rid() }), '手填一个不在档位里的数照样能充')
})

// ========== 三、常用签单人白名单 ==========

test('③ 常用签单人：增删查、去空格、重名、字数；外场能读不能改；删了以后同一个名字能再加', async () => {
  assert.deepEqual(await signers(), [])
  const wang = ok(await post(A, '/bar/credit-signer/create', { name: '王总' }), '加王总')
  const li = ok(await post(boss, '/bar/credit-signer/create', { name: '  李姐  ' }), '店长加李姐（带空格）')
  assert.deepEqual(await signers(), [{ id: wang, name: '王总' }, { id: li, name: '李姐' }], '按添加的先后；首尾空格去掉了')
  assert.deepEqual(await signers(wai), await signers(), '外场服务员能读（签单面板上点选）')
  assert.deepEqual(await signers(jie), await signers())
  // 重名、字数
  let r = await post(A, '/bar/credit-signer/create', { name: ' 王总' })
  assert.deepEqual([r.code, r.msg], [SIGNER_DUP, '名单里已经有「王总」了'])
  for (const bad of ['', '   ', undefined, 'x'.repeat(17), '一'.repeat(17)]) {
    assert.equal((await post(A, '/bar/credit-signer/create', { name: bad })).code, SIGNER_NAME, '名字 ' + bad)
  }
  const long = ok(await post(A, '/bar/credit-signer/create', { name: '一'.repeat(16) }), '正好 16 个字')
  // 外场改不了；没登录的不行
  assert.equal((await post(wai, '/bar/credit-signer/create', { name: '混进来的' })).code, FORBIDDEN)
  assert.equal((await post(jie, '/bar/credit-signer/create', { name: '混进来的' })).code, FORBIDDEN, '收银（没开后台管理）也不行')
  assert.equal((await post(wai, '/bar/credit-signer/delete', { id: wang })).code, FORBIDDEN)
  assert.equal((await post({ tenantId: A.tenantId }, '/bar/credit-signer/create', { name: '没登录' })).code, 401)
  assert.equal((await get({ tenantId: A.tenantId }, '/bar/credit-signer/list')).code, 401)
  assert.equal((await signers()).length, 3)
  // 删；删过的、不存在的当不存在；删了以后同一个名字还能再加
  assert.equal(ok(await post(boss, '/bar/credit-signer/delete', { id: long }), '店长删'), true)
  assert.equal((await post(A, '/bar/credit-signer/delete', { id: long })).code, SIGNER_GONE, '删过的')
  assert.equal((await post(A, '/bar/credit-signer/delete', { id: 987654321 })).code, SIGNER_GONE)
  assert.equal((await post(A, '/bar/credit-signer/delete', {})).code, SIGNER_GONE)
  ok(await post(A, '/bar/credit-signer/delete', { id: wang }), '删王总')
  const wang2 = ok(await post(A, '/bar/credit-signer/create', { name: '王总' }), '再加王总')
  assert.notEqual(wang2, wang)
  assert.deepEqual(await signers(), [{ id: li, name: '李姐' }, { id: wang2, name: '王总' }])
})

test('③ 常用签单人：两家店互相看不到、删不了；名单不管签单本身；一家店最多 50 个', async () => {
  const mine = await signers()
  // B 店：看不到 A 店的，同名各加各的，删不了 A 店的
  assert.deepEqual(await signers(B), [])
  const bWang = ok(await post(B, '/bar/credit-signer/create', { name: '王总' }), 'B 店也加一个王总')
  assert.deepEqual(await signers(B), [{ id: bWang, name: '王总' }])
  assert.equal((await post(B, '/bar/credit-signer/delete', { id: mine[0].id })).code, SIGNER_GONE, 'B 店删 A 店的：当不存在')
  assert.equal((await post(A, '/bar/credit-signer/delete', { id: bWang })).code, SIGNER_GONE)
  assert.deepEqual(await signers(), mine, 'A 店的名单没动')
  assert.deepEqual(await signers(B), [{ id: bWang, name: '王总' }])
  // 签单改按员工额度模型（v1.4.0 K3）：签单与老常用签单人名单独立；删名单不影响签单记录
  const tabs = async () => ok(await get(A, '/bar/pay/credit-list'), '签单账本')
  const o1 = await open(hallT()); await place(o1)
  const t1 = ok(await post(jie, '/bar/pay/credit-sign', { orderId: o1, creditStaffUserId: jie.userId, requestId: rid() }), '选员工签单')
  const o2 = await open(hallT()); await place(o2)
  const t2 = ok(await post(jie, '/bar/pay/credit-sign', { orderId: o2, creditStaffUserId: A.userId, requestId: rid() }), '选店主签单')
  ok(await post(A, '/bar/credit-signer/delete', { id: mine.find((s) => s.name === '李姐').id }), '把李姐从名单里删掉')
  const list = await tabs()
  assert.deepEqual([list.find((t) => t.id === t1).signer, list.find((t) => t.id === t2).amount, list.find((t) => t.id === t2).settled], ['阿杰', 6800, false], '签单记录一条没少、没变')
  assert.ok(ok(await get(jie, '/bar/pay/credit-signers'), '以前签过单的人').includes('阿杰'), '老接口照旧')
  assert.equal((await signers()).some((s) => s.name === '李姐'), false)
  // 最多 50 个
  const have = (await signers()).length
  for (let i = have; i < 50; i++) ok(await post(A, '/bar/credit-signer/create', { name: '客户' + i }), '加到 50 个')
  assert.equal((await signers()).length, 50)
  const r = await post(A, '/bar/credit-signer/create', { name: '第 51 个' })
  assert.deepEqual([r.code, r.msg], [SIGNER_MANY, '常用签单人最多 50 个，先删掉不用的'])
  assert.equal((await signers()).length, 50)
  assert.equal((await signers(B)).length, 1, '别家店不受这 50 个的影响')
  // 库里每一行都带着自己店的编号
  assert.deepEqual(sql(`select count(*) from bar_credit_signer where tenant_id = ${A.tenantId} and deleted = 0`), ['50'])
  assert.deepEqual(sql(`select count(*) from bar_credit_signer where tenant_id = ${B.tenantId} and deleted = 0`), ['1'])
})

// ========== 四、开台例送 ==========

test('④ 例送规则：从没存过的样子；读写、校验、越权；两家店各是各的', async () => {
  assert.deepEqual(await giftRule(), NO_RULE)
  assert.deepEqual(await giftRule(boss), NO_RULE, '店长（后台管理）能读')
  assert.equal((await get(wai, '/bar/open-gift/get')).code, FORBIDDEN, '外场读不了')
  assert.equal((await get(jie, '/bar/open-gift/get')).code, FORBIDDEN)
  assert.equal((await saveGift(wai, { enabled: true, productId: p.fp, quantity: 1, areaIds: [] })).code, FORBIDDEN)
  assert.equal((await saveGift(jie, { enabled: true, productId: p.fp, quantity: 1, areaIds: [] })).code, FORBIDDEN)
  assert.equal((await saveGift({ tenantId: A.tenantId }, { enabled: true, productId: p.fp, quantity: 1, areaIds: [] })).code, 401)
  // 校验
  assert.equal((await saveGift(A, { enabled: true, productId: null, quantity: 1, areaIds: [] })).code, GIFT_NO_PRODUCT, '开着必须选酒')
  assert.equal((await saveGift(A, { enabled: true, productId: p.b, quantity: 1, areaIds: [] })).code, GIFT_BAD_PRODUCT, '别家店的酒')
  assert.equal((await saveGift(A, { enabled: true, productId: 987654321, quantity: 1, areaIds: [] })).code, GIFT_BAD_PRODUCT)
  ok(await post(A, '/bar/product/sold-out', { id: p.ng, soldOut: true }), '尼格罗尼沽清')
  assert.equal((await saveGift(A, { enabled: true, productId: p.ng, quantity: 1, areaIds: [] })).code, GIFT_BAD_PRODUCT, '沽清的不在售')
  ok(await post(A, '/bar/product/sold-out', { id: p.ng, soldOut: false }), '恢复')
  for (const q of [0, 21, -1, null]) assert.equal((await saveGift(A, { enabled: true, productId: p.fp, quantity: q, areaIds: [] })).code, GIFT_BAD_QTY, '数量 ' + q)
  assert.notEqual((await saveGift(A, { enabled: true, productId: p.fp, quantity: 1.5, areaIds: [] })).code, 0, '不收小数')
  assert.equal((await saveGift(A, { enabled: true, productId: p.fp, quantity: 1, areaIds: [box, bArea] })).code, GIFT_BAD_AREA, '别家店的区域')
  assert.equal((await saveGift(A, { enabled: true, productId: p.fp, quantity: 1, areaIds: [987654321] })).code, GIFT_BAD_AREA)
  assert.deepEqual(await giftRule(), NO_RULE, '报错的都没存进去')
  // 店长存：只在包厢送 2 份果盘
  assert.equal(ok(await saveGift(boss, { enabled: true, productId: p.fp, quantity: 2, areaIds: [box] }), '店长存'), true)
  assert.deepEqual(await giftRule(), { enabled: true, productId: p.fp, productName: '果盘', productStatus: 0, quantity: 2, areaIds: [box] })
  // 再存是改同一条；20 份、两个区域
  ok(await saveGift(A, { enabled: true, productId: p.fp, quantity: 20, areaIds: [box, hall, box] }), '改')
  assert.deepEqual(await giftRule(), { enabled: true, productId: p.fp, productName: '果盘', productStatus: 0, quantity: 20, areaIds: [box, hall] }, '重复的区域只留一个')
  // 关掉：酒可以不选
  ok(await saveGift(A, { enabled: false, productId: null, quantity: 1, areaIds: [] }), '关掉、不选酒')
  assert.deepEqual(await giftRule(), NO_RULE)
  assert.deepEqual(sql(`select count(*) from bar_open_gift_rule where tenant_id = ${A.tenantId}`), ['1'], '一家店只有一条')
  // 两家店各是各的
  assert.deepEqual(await giftRule(B), NO_RULE)
  ok(await saveGift(B, { enabled: true, productId: p.b, quantity: 3, areaIds: [] }), 'B 店存自己的')
  assert.deepEqual(await giftRule(B), { enabled: true, productId: p.b, productName: 'B 店的酒', productStatus: 0, quantity: 3, areaIds: [] })
  assert.deepEqual(await giftRule(), NO_RULE, 'A 店的没被 B 店改掉')
  // 定下后面用的规则：只在包厢送 2 份果盘
  ok(await saveGift(A, { enabled: true, productId: p.fp, quantity: 2, areaIds: [box] }), '定规则')
})

test('④ 命中才送：包厢开台落一行果盘（单价 0、整行算送的、金额 0），大厅不送；照常进出品', async () => {
  const out0 = await outputOf(p.fp)
  const h = await open(hallT())
  assert.deepEqual((await order(h)).batches, [], '大厅不在规则的区域里：不送')
  const k = await open(boxT())
  const o = await order(k)
  assert.equal(o.batches.length, 1)
  const b = o.batches[0]
  assert.deepEqual([b.batchNo, b.remark, b.itemCount, b.amount, b.made, b.selfOrder, b.items.length], [1, '开台例送', 2, 0, true, false, 1])
  const g = b.items[0]
  assert.deepEqual([g.kind, g.productId, g.productName, g.specText, g.unitPrice, g.quantity, g.voidQuantity, g.giftQuantity, g.amount, g.promoOff, g.openGift, g.giftSource, g.held],
    [0, p.fp, '果盘', '小份', 0, 2, 0, 2, 0, 0, true, '开台例送', false])
  assert.equal(g.orderedBy, jie.userId, '挂在开台的人那桌名下（不带钱）')
  // 普通下单的明细不带这个标记
  await place(k, p.gt, 1)
  const normal = (await items(k)).find((i) => i.productId === p.gt)
  assert.deepEqual([normal.openGift, normal.giftSource ?? null, normal.unitPrice], [false, null, 6800])
  // 桌台列表：合计、应收只有那杯金汤力；出品统计里多了 2 份果盘（吧台照做）
  const r = await row(k)
  assert.deepEqual([r.amount, r.payable, r.unpaid, r.itemCount], [6800, 6800, 6800, 3])
  assert.equal(await outputOf(p.fp), out0 + 2, '例送照常进出品统计')
  // 带负责员工开台：例送那一行挂在负责员工那桌名下
  const k2 = await open(boxT(), jie, { staffId: wai.userId })
  assert.equal((await gifts(k2))[0].orderedBy, wai.userId)
  // B 店的规则是全店送 3 份自己的酒：各送各的
  const bo = ok(await post(B, '/bar/order/open', { tableId: bTables[0].id, guests: 2 }), 'B 店开台')
  const bi = ok(await get(B, '/bar/order/get', { id: bo }), 'B 店取单').batches.flatMap((x) => x.items)
  assert.deepEqual(bi.map((i) => [i.productId, i.quantity, i.unitPrice, i.openGift]), [[p.b, 3, 0, true]])
  assert.equal((await get(B, '/bar/order/get', { id: k })).data ?? null, null, 'B 店看不到 A 店的单')
})

test('④ 不计：应收、实收、营业额、低消、业绩和单数、固定提成、赠送额度、看板和交班单的赠送，一样都不动', async () => {
  const s0 = await snapshot()
  // 带低消 300 开包厢：例送 2 份果盘（原价 88 × 2）不算已消费
  const k = await open(boxT(), jie, { minSpend: 30000 })
  let i = await info(k)
  assert.deepEqual([i.total, i.minSpend, i.minDiff, i.payable, i.remaining], [0, 30000, 30000, 30000, 30000], '只有例送：合计 0，低消一分没消')
  let r = await row(k)
  assert.deepEqual([r.amount, r.minDiff, r.sitSpend ?? 0], [0, 30000, 0], '桌台上的低消进度也是 0')
  // 光开台、还没点东西：所有的数都没动
  assert.deepEqual(await snapshot(), s0, '开台例送不带动任何一个数')
  // 点 1 杯金汤力 68：低消进度只有 68
  await place(k, p.gt, 1)
  i = await info(k)
  assert.deepEqual([i.total, i.minDiff, i.payable], [6800, 23200, 30000])
  ok(await post(boss, '/bar/pay/min-waive', { orderId: k, waived: true }), '免低消')
  i = await info(k)
  assert.deepEqual([i.total, i.minDiff, i.payable], [6800, 0, 6800], '应收只有那杯金汤力')
  ok(await cash(k, 6800), '收 68 结清')
  const s1 = await snapshot()
  // 实收、业绩、销售业绩（折前）都只多 68；单数多 1；提成只有金汤力的 10%（果盘按份给的 10 元 × 2 一分没给）
  assert.deepEqual([s1.rev - s0.rev, s1.today - s0.today, s1.received - s0.received, s1.cashExpected - s0.cashExpected], [6800, 6800, 6800, 6800], '实收只多 68')
  assert.deepEqual([s1.orders - s0.orders, s1.shiftOrders - s0.shiftOrders], [1, 1])
  assert.deepEqual([s1.perf - s0.perf, s1.rankAmount - s0.rankAmount, s1.sales - s0.sales, s1.perfOrders - s0.perfOrders], [6800, 6800, 6800, 1], '业绩、折前的销售业绩都不含果盘')
  assert.equal(s1.commission - s0.commission, 680, '果盘设了每份提 10 元：例送的不给')
  // 销售业绩排行的明细里也没有果盘那一行（它不是谁送的）
  const bill = ok(await get(A, '/bar/work/team-rank', { range: 'today' }), '销售业绩排行').staff.find((x) => x.name === '阿杰').bills.find((x) => x.orderId === k)
  assert.deepEqual(bill.items.map((x) => [x.name, x.quantity, x.amount]), [['金汤力', 1, 6800]])
  // 赠送：看板、老板工作台、交班单、阿杰的额度都没动；营业额（实收 + 赠送 + 优惠）也就只多 68
  assert.deepEqual([s1.pulseGift, s1.pulseGiftCount, s1.bossGift, s1.bossGiftCount, s1.shiftGift, s1.shiftGiftCount, s1.quotaUsed, s1.discount],
    [s0.pulseGift, s0.pulseGiftCount, s0.bossGift, s0.bossGiftCount, s0.shiftGift, s0.shiftGiftCount, s0.quotaUsed, s0.discount])
  assert.equal(s1.quotaUsed, 0, '阿杰的赠送额度一分没占')
  // 对照：手动送一杯才会动这些数（证明上面不是"本来就不会变"）
  const h = await open(hallT())
  await place(h, p.gt, 2)
  const it = (await items(h))[0]
  ok(await post(jie, '/bar/order/gift-item', { itemId: it.id, quantity: 1, reason: '熟客', requestId: rid() }), '阿杰手动送一杯')
  const s2 = await snapshot()
  assert.deepEqual([s2.quotaUsed - s1.quotaUsed, s2.bossGift - s1.bossGift, s2.pulseGift - s1.pulseGift, s2.shiftGift - s1.shiftGift], [6800, 6800, 6800, 6800])
  // 结清记录里例送那一行：收钱的份数 0、金额 0
  const snap = sql(`select items from bar_order_settle where tenant_id = ${A.tenantId} and order_id = ${k} and deleted = 0`)
  const lines = JSON.parse(snap[0])
  assert.deepEqual(lines.map((l) => [l.productId, l.chargeQty, l.amount]).sort((a, b) => a[0] - b[0]), [[p.gt, 1, 6800], [p.fp, 0, 0]].sort((a, b) => a[0] - b[0]))
  // 库里没有给例送写赠送记录
  assert.deepEqual(sql(`select count(*) from bar_order_adjust where tenant_id = ${A.tenantId} and order_id = ${k}`), ['0'])
})

test('④ 例送那一行：手动赠送选不到它；客人不要照普通退单退，金额 0、不动赠送的数', async () => {
  const s0 = await snapshot()
  const k = await open(boxT())
  const g = (await gifts(k))[0]
  assert.notEqual((await post(jie, '/bar/order/gift-item', { itemId: g.id, quantity: 1, reason: '再送一次', requestId: rid() })).code, 0, '已经整行是送的，没有可送的份数')
  ok(await post(jie, '/bar/order/void-item', { itemId: g.id, quantity: 1, reason: '客人不要', requestId: rid() }), '退 1 份')
  const g1 = (await gifts(k))[0]
  assert.deepEqual([g1.quantity, g1.voidQuantity, g1.giftQuantity, g1.amount], [2, 1, 1, 0])
  const s1 = await snapshot()
  assert.deepEqual([s1.bossGift, s1.pulseGift, s1.shiftGift, s1.quotaUsed, s1.bossVoid, s1.rev], [s0.bossGift, s0.pulseGift, s0.shiftGift, s0.quotaUsed, s0.bossVoid, s0.rev], '退例送：赠送的数不变、退单金额是 0')
  assert.equal((await info(k)).total, 0)
  ok(await post(jie, '/bar/order/cancel', { id: k }), '剩 1 份例送，照样能撤台')
})

test('④ 不送的几种：沽清、下架、酒删了、规则关着、区域不符，开台照常成功', async () => {
  const none = async (what, who = jie) => { const id = await open(boxT(), who); assert.deepEqual((await order(id)).batches, [], what + '：不送'); return id }
  const yes = async (what) => { const id = await open(boxT()); assert.equal((await gifts(id)).length, 1, what + '：送'); return id }
  await yes('在售')
  ok(await post(jie, '/bar/product/sold-out', { id: p.fp, soldOut: true }), '果盘沽清')
  await none('沽清')
  assert.equal((await giftRule()).productStatus, 1, '规则页看得到这款酒现在沽清')
  ok(await post(jie, '/bar/product/sold-out', { id: p.fp, soldOut: false }), '恢复')
  await yes('恢复在售')
  ok(await put(A, '/bar/product/update-status', { id: p.fp, status: 2 }), '下架')
  await none('下架')
  ok(await put(A, '/bar/product/update-status', { id: p.fp, status: 0 }), '重新上架')
  await yes('重新上架')
  ok(await saveGift(A, { enabled: false, productId: p.fp, quantity: 2, areaIds: [box] }), '关掉规则')
  await none('规则关着')
  ok(await saveGift(A, { enabled: true, productId: p.fp, quantity: 2, areaIds: [hall] }), '改成只在大厅送')
  await none('区域不符')
  const h = await open(hallT())
  assert.equal((await gifts(h)).length, 1, '大厅这回送')
  // 送的酒后来被删了：规则还指着它，开台不送、照常成功；规则页上名字是空
  const tmp = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '要删的小吃', price: 1000 }), '建一款')
  ok(await saveGift(A, { enabled: true, productId: tmp, quantity: 1, areaIds: [] }), '全店送它')
  await yes('全店')
  ok(await del(A, '/bar/product/delete', { id: tmp }), '把它删了')
  await none('酒删了')
  assert.deepEqual(await giftRule(), { enabled: true, productId: tmp, productName: null, productStatus: null, quantity: 1, areaIds: [] })
  ok(await saveGift(A, { enabled: true, productId: p.fp, quantity: 2, areaIds: [box] }), '规则改回来')
})

test('④ 搭台、接新单、客人扫码开的待认领单不送（认领也不补）；预订到店照送', async () => {
  // 搭台：主单有例送，子单没有
  const k = await open(boxT())
  assert.equal((await gifts(k)).length, 1)
  const sub = ok(await post(jie, '/bar/order/sub-open', { id: k }), '搭台')
  assert.deepEqual((await order(sub)).batches, [], '搭台子单不重复送')
  assert.equal((await gifts(k)).length, 1)
  // 已结清没清台的桌上再点，接出来的新单不送
  const t2 = boxT()
  const o2 = await open(t2)
  await place(o2, p.gt, 1)
  ok(await post(jie, '/bar/pay/pay', { orderId: o2, method: CASH, amount: 6800, clearTable: false, requestId: rid() }), '结清、不清台')
  await place(o2, p.gt, 1)
  const next = ok(await get(jie, '/bar/order/open-list'), '桌台上的单').find((x) => x.tableId === t2.id && x.status === 0)
  assert.notEqual(next.id, o2)
  assert.deepEqual((await items(next.id)).map((i) => [i.productId, i.openGift]), [[p.gt, false]], '接出来的新单只有那杯金汤力')
  // 客人扫码在空的包厢自己开：不送；店员认领也不补
  const t3 = boxT()
  const r = ok(await guestPost('/bar/guest/order', { t: t3.qrToken, items: [{ productId: p.gt, quantity: 1 }], requestId: rid() }), '客人扫码点 1 杯')
  assert.equal(r.amount, 6800)
  const self = ok(await get(jie, '/bar/order/open-list'), '桌台上的单').find((x) => x.tableId === t3.id)
  assert.equal(self.selfOpened, true)
  assert.deepEqual((await items(self.id)).map((i) => [i.productId, i.openGift]), [[p.gt, false]], '待认领的单不送')
  ok(await post(jie, '/bar/order/claim', { id: self.id }), '认领')
  assert.deepEqual((await items(self.id)).map((i) => [i.productId, i.openGift]), [[p.gt, false]], '认领也不补送')
  // 预订到店转开台：店员正式开的，照送；定金照旧记成这张单的收款
  const t4 = boxT()
  const rs = ok(await post(jie, '/bar/reserve/create', { tableId: t4.id, name: '陈小姐', guests: 4, arriveTime: '23:30', deposit: 20000, method: WX, requestId: rid() }), '锁台')
  const o4 = ok(await post(jie, '/bar/reserve/arrive', { id: rs }), '到店')
  assert.deepEqual((await gifts(o4)).map((i) => [i.productId, i.quantity, i.unitPrice]), [[p.fp, 2, 0]])
  assert.deepEqual([(await info(o4)).total, (await info(o4)).paid], [0, 20000])
})

test('④ 换桌、并台不重复送也不丢；只剩例送的单能撤台、随单清掉、不算整单作废', async () => {
  // 换桌：包厢换到大厅、再换到另一间包厢，例送那一行始终只有一行
  const k = await open(boxT())
  const g0 = (await gifts(k))[0]
  const h = hallT()
  ok(await post(jie, '/bar/order/move', { orderId: k, tableId: h.id }), '包厢换到大厅')
  assert.deepEqual((await gifts(k)).map((i) => [i.id, i.quantity, i.voidQuantity]), [[g0.id, 2, 0]], '换到不送的区域：不丢')
  ok(await post(jie, '/bar/order/move', { orderId: k, tableId: boxT().id }), '再换到另一间包厢')
  assert.deepEqual((await gifts(k)).map((i) => [i.id, i.quantity, i.voidQuantity]), [[g0.id, 2, 0]], '换到送的区域：不重复送')
  // 大厅开的（没送）换进包厢：不补送
  const h2 = await open(hallT())
  ok(await post(jie, '/bar/order/move', { orderId: h2, tableId: boxT().id }), '大厅换进包厢')
  assert.deepEqual(await gifts(h2), [], '换桌不是开台，不补送')
  // 并台：两间包厢各有一份例送，并到一起两行都在，合计还是 0
  const k2 = await open(boxT())
  const g2 = (await gifts(k2))[0]
  await place(k2, p.gt, 1)
  ok(await post(jie, '/bar/order/merge', { fromId: k2, toId: k }), '并台')
  const all = await items(k)
  assert.deepEqual(all.filter((i) => i.openGift).map((i) => i.id).sort(), [g0.id, g2.id].sort(), '两边的例送都在，没多没少')
  assert.deepEqual([(await info(k)).total, all.length], [6800, 3])
  assert.equal(ok(await get(jie, '/bar/order/get', { id: k2 }), '并走的那张').batches.length, 0, '并走的那张单上不留')
  // 撤台：单上还有收钱的酒，撤不了；退掉以后能撤，例送随单清掉
  const out0 = await outputOf(p.fp)
  const s0 = await snapshot()
  assert.notEqual((await post(jie, '/bar/order/cancel', { id: k })).code, 0, '还有 1 杯金汤力，不能撤')
  const gt = all.find((i) => i.productId === p.gt)
  ok(await post(jie, '/bar/order/void-item', { itemId: gt.id, quantity: 1, reason: '不要了', requestId: rid() }), '退掉金汤力')
  ok(await post(A, '/bar/shop-setting/params', { postpayAllowCancel: true }), '允许全退后结单撤台')
  ok(await post(jie, '/bar/order/cancel', { id: k }), '只剩例送：能撤')
  assert.deepEqual(sql(`select status, total_amount, open_key is null from bar_order where tenant_id = ${A.tenantId} and id = ${k}`), ['2\t0\t1'], '单子作废、桌子空出来')
  assert.deepEqual(sql(`select quantity, void_quantity, gift_quantity, amount from bar_order_item where tenant_id = ${A.tenantId} and order_id = ${k} and open_gift = 1 order by id`), ['2\t2\t0\t0', '2\t2\t0\t0'], '例送的两行都标成退掉了')
  assert.deepEqual(sql(`select sum(item_count) from bar_order_batch where tenant_id = ${A.tenantId} and order_id = ${k} and deleted = 0`), ['0'], '各轮的份数清零')
  assert.equal(await outputOf(p.fp), out0 - 4, '撤掉的例送不再算出品')
  const s1 = await snapshot()
  assert.equal(s1.cancel - s0.cancel, 1, '点过酒、全退掉又撤台：算一张整单作废')
  assert.deepEqual([s1.rev, s1.bossGift, s1.shiftGift, s1.quotaUsed], [s0.rev, s0.bossGift, s0.shiftGift, s0.quotaUsed])
  // 只有例送、什么都没点就撤：能撤，不算整单作废，桌子马上能再开（再开又送一次）
  const t = boxT()
  const k3 = await open(t)
  assert.equal((await gifts(k3)).length, 1)
  ok(await post(jie, '/bar/order/cancel', { id: k3 }), '只有例送：直接撤')
  assert.equal((await snapshot()).cancel, s1.cancel, '没点过酒的不算整单作废')
  assert.deepEqual(sql(`select void_quantity, gift_quantity from bar_order_item where tenant_id = ${A.tenantId} and order_id = ${k3}`), ['2\t0'])
  const k4 = await open(t)
  assert.equal((await gifts(k4)).length, 1, '撤了再开，是新的一次开台')
  assert.equal(await outputOf(p.fp), out0 - 4 + 2)
})

test('④ 只有开台例送、没点酒没收钱的单不能结清成 0 元的正式单：被拒、单数不变、照样能撤；别的 0 元结清照旧', async () => {
  const s0 = await snapshot()
  const k = await open(boxT())
  assert.equal((await gifts(k)).length, 1)
  for (const clearTable of [false, true]) {
    const r = await post(jie, '/bar/pay/settle', { orderId: k, clearTable })
    assert.deepEqual([r.code, r.msg], [ONLY_OPEN_GIFT, '这张单还没点酒，不用结账：直接撤台'])
  }
  assert.equal((await post(A, '/bar/pay/settle', { orderId: k })).code, ONLY_OPEN_GIFT, '店主也结不了')
  assert.equal((await row(k)).status, 0, '单子还开着')
  const s1 = await snapshot()
  assert.deepEqual([s1.orders, s1.shiftOrders, s1.rev, s1.perfOrders], [s0.orders, s0.shiftOrders, s0.rev, s0.perfOrders], '看板、交班单的单数和实收都没动')
  // 例送退掉一份（单上还是只有例送）：照样结不了；撤台照样行
  ok(await post(jie, '/bar/order/void-item', { itemId: (await gifts(k))[0].id, quantity: 2, reason: '客人不要', requestId: rid() }), '例送全退')
  assert.equal((await post(jie, '/bar/pay/settle', { orderId: k })).code, ONLY_OPEN_GIFT, '例送退光了也还是"只有例送"')
  ok(await post(jie, '/bar/order/cancel', { id: k }), '直接撤台')
  assert.equal((await snapshot()).orders, s0.orders)
  // 不误伤 1：包厢开台（有例送）、点一杯又退掉，原来就能结成 0 元单，照旧
  const k2 = await open(boxT())
  await place(k2, p.gt, 1)
  ok(await post(jie, '/bar/order/void-item', { itemId: (await items(k2)).find((i) => !i.openGift).id, quantity: 1, reason: '点错了', requestId: rid() }), '退掉')
  if ((await row(k2)).status === 0) ok(await post(jie, '/bar/pay/settle', { orderId: k2, clearTable: true }), '点了酒全退了的 0 元单照旧能结')
  // 不误伤 2：点一杯、手动全送掉的 0 元单照旧能结
  const k3 = await open(boxT())
  await place(k3, p.gt, 1)
  ok(await post(jie, '/bar/order/gift-item', { itemId: (await items(k3)).find((i) => !i.openGift).id, quantity: 1, reason: '熟客', requestId: rid() }), '全送')
  if ((await row(k3)).status === 0) ok(await post(jie, '/bar/pay/settle', { orderId: k3, clearTable: true }), '全送了的 0 元单照旧能结')
  // 不误伤 3：大厅（不送）开的空单，原来能不能结，现在还是一样（这条兜底不管它）
  const h = await open(hallT())
  assert.notEqual((await post(jie, '/bar/pay/settle', { orderId: h, clearTable: true })).code, ONLY_OPEN_GIFT, '没有例送的空单不归这条兜底管')
  // 不误伤 4：正常点单、收钱结清
  const k4 = await open(boxT())
  await place(k4, p.gt, 1)
  ok(await cash(k4, 6800), '正常结清')
  // 不误伤 5：预订到店（有例送、收了定金、没点酒）：收过钱，不拦
  const rs = ok(await post(jie, '/bar/reserve/create', { tableId: boxT().id, name: '陈小姐', guests: 4, arriveTime: '23:30', deposit: 20000, method: WX, requestId: rid() }), '锁台')
  const k5 = ok(await post(jie, '/bar/reserve/arrive', { id: rs }), '到店')
  assert.notEqual((await post(jie, '/bar/pay/settle', { orderId: k5 })).code, ONLY_OPEN_GIFT, '收过定金的不归这条兜底管')
})
