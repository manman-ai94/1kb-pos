// 0.6.6 小程序"更多 → 门店管理"四个页面（员工与岗位、酒单与沽清、桌台与低消、提成与充卡档）用到的后端，一条一条守住：
// 1. 没有"后台管理"的人（外场服务员）调员工、岗位、酒单、分类、区域、桌台的写接口一律被拒，什么都没改；
//    改提成规则、存充卡档位只有店主（店长也不行）。沽清是老规矩"店里人人能点"（BarProductController），服务员能点。
// 2. 停用员工：他手里的登录凭证、续期凭证马上作废，密码也登不上；启用后能再登。店主的账号谁都停用不了。
// 3. 沽清：商家端的酒单（/bar/product/page）、客人扫码端的酒单（/bar/guest/menu）马上是沽清，店员、客人都下不了单；恢复后能下。
// 4. 改售价只管之后新下的单：已经下了的（没结的、结了的）单价和金额不变。
// 5. 桌台的默认低消（minSpend，分）存得住、读得回；不带就不变。
// 6. 充值提成：改了规则里的充值提成比例，之后的充值按新比例、只按本金；以前的不动；撤回按当初给的冲。
// 7. 新接口 POST /bar/staff/reset-password：回一个 8 位临时密码；他下次登录要先改密码、旧的登录马上掉线；
//    店主的一律不能重置；店长不能重置自己的、岗位比自己大的；别家店的人碰不到。
// 8. 新接口 GET /bar/member/presets、POST /bar/member/presets-save：充卡快捷档位。从没存过回默认四档；
//    整表替换、1 到 6 档、本金不重复；只有店主能存、能经手现金的人能看；没开通会员用不了；两家店各是各的；不改充值怎么算钱。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, addPosition, setModules, pwd, rid, sql } from './lib.mjs'

const WX = 1, CASH = 3
const FORBIDDEN = 403, DENIED = 1100007000
const STAFF_NOT_EXISTS = 1100007006, STAFF_IS_OWNER = 1100007009, STAFF_ABOVE_ME = 1100007016, STAFF_SELF_EDIT = 1100007017, STAFF_RESET_OWNER = 1100007035
const PRODUCT_NOT_ON_SALE = 1100004005, TABLE_NOT_EXISTS = 1100003000
const PRESET_COUNT = 1100041012, PRESET_AMOUNT = 1100041013, PRESET_DUPLICATE = 1100041014
const DEFAULT_PRESETS = [20000, 50000, 100000, 200000].map((principal) => ({ principal, gift: 0 }))

let ctx, A, B, C, boss, wai, jie, noCash, bStaff, areaId, cat, ownerId
const p = {}
const tables = []
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const put = (who, path, body) => call('PUT', path, { ...who, body })
const del = (who, path, query) => call('DELETE', path, { ...who, query })
const get = (who, path, query) => call('GET', path, { ...who, query })
const guestGet = (path, query) => call('GET', path, { query })
const guestPost = (path, body) => call('POST', path, { body })
const sleep = (ms) => new Promise((r) => setTimeout(r, ms))
const table = () => { const t = tables.shift(); assert.ok(t, '桌台不够用了'); return t }
// 我们自己的登录接口（只填账号密码），原样回结果；device 是"一台设备上的登录"
const login = (username, password) => call('POST', '/bar/auth/login', { body: { username, password } })
const device = (r) => ({ tenantId: r.data.tenantId, token: r.data.accessToken, refreshToken: r.data.refreshToken })
const me = (who) => call('GET', '/bar/shop/me', { token: who.token, tenantId: who.tenantId })
const renew = (who) => call('POST', '/system/auth/refresh-token', { tenantId: who.tenantId, query: { refreshToken: who.refreshToken } })
const staffList = async (who = A) => ok(await get(who, '/bar/staff/list'), '员工列表')
const products = async (who = A) => ok(await get(who, '/bar/product/page', { pageNo: 1, pageSize: 100 }), '酒单').list
const tableRow = async (id, who = A) => ok(await get(who, '/bar/table/list'), '桌台').find((t) => t.id === id)
// 0.6.7 起每档多回一个短标 tag（没有是空串，tests/v67-open-ready.test.mjs 守着）；这里只比本金和赠送
const bare = (list) => list.map(({ principal, gift }) => ({ principal, gift }))
const presets = async (who = A) => bare(ok(await get(who, '/bar/member/presets'), '充卡档位'))
const savePresets = (who, list) => post(who, '/bar/member/presets-save', { presets: list })
const items = async (orderId) => ok(await get(jie, '/bar/order/get', { id: orderId }), '取单').batches.flatMap((b) => b.items)
const line = async (name) => ok(await get(A, '/bar/perf/board', { range: 'today' }), '提成排行').list.find((l) => l.name === name) || { topupAmount: 0, topupCommission: 0, commission: 0 }

before(async () => {
  ctx = await createShops(['A', 'B', 'C'], '门店管理测试')
  ;({ A, B, C } = ctx.shops)
  // C 店不开通会员，只用来测"没开通用不了"
  await setModules(ctx.root, A, ['member', 'perf'])
  await setModules(ctx.root, B, ['member', 'perf'])
  areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'M', start: 1, count: 12, seats: 4 }), '建桌台')
  tables.push(...ok(await get(A, '/bar/table/list'), '桌台'))
  cat = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  p.gt = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建商品')
  p.ng = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '尼格罗尼', price: 7800 }), '建商品')
  // 店长：除了"看账和提成"都开（跟新店自带的店长一样）；阿杰：收银；外场小陈：什么都没开；不碰钱：连现金都不经手
  boss = await addStaff(A, '店长老周', { canVoid: true, canGift: true, discountFloor: 70, canRefund: true, canShift: true, canSeeSales: true, canPromo: true, canAdmin: true })
  jie = await addStaff(A, '阿杰', { canShift: true, canRefund: true, canVoid: true })
  wai = await addStaff(A, '外场小陈', {})
  noCash = await addStaff(A, '不碰钱', { canCash: false })
  bStaff = await addStaff(B, '别家的店长', { canAdmin: true })
  ownerId = (await staffList()).find((s) => s.owner).userId
})
after(async () => { await ctx.cleanup() })

test('① 外场服务员调门店管理的写接口一律被拒、什么都没改；提成规则和充卡档位只有店主能改（店长也不行）', async () => {
  const t = tables[11]
  const positionId = ok(await get(A, '/bar/staff/position-list'), '岗位').find((x) => x.name !== '店长').id
  const position = { name: '新岗位', canVoid: false, canGift: false, giftLimited: false, discountFloor: 100, canRefund: false, canShift: false, canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false }
  const before = JSON.stringify([await staffList(), await products(), ok(await get(A, '/bar/table/list'), '桌台'), ok(await get(A, '/bar/area/list'), '区域'), ok(await get(A, '/bar/category/list'), '分类'), ok(await get(A, '/bar/staff/position-list'), '岗位')])
  const tries = [
    ['看员工', get(wai, '/bar/staff/list')],
    ['看岗位', get(wai, '/bar/staff/position-list')],
    ['加员工', post(wai, '/bar/staff/create', { nickname: '混进来的', username: 'x' + rid().slice(0, 12).replace(/-/g, ''), password: 'abc12345', mobile: '', positionId })],
    ['改员工', post(wai, '/bar/staff/update', { userId: jie.id, nickname: '被改了', mobile: '', positionId })],
    ['停用员工', post(wai, '/bar/staff/status', { userId: jie.id, status: 1 })],
    ['重置密码', post(wai, '/bar/staff/reset-password', { userId: jie.id })],
    ['加岗位', post(wai, '/bar/staff/position-create', position)],
    ['改岗位', post(wai, '/bar/staff/position-update', { ...position, id: wai.positionId, canAdmin: true })],
    ['删岗位', post(wai, '/bar/staff/position-delete', { id: positionId })],
    ['加分类', post(wai, '/bar/category/create', { name: '混进来的分类' })],
    ['改分类', put(wai, '/bar/category/update', { id: cat, name: '被改了' })],
    ['删分类', del(wai, '/bar/category/delete', { id: cat })],
    ['加酒', post(wai, '/bar/product/create', { categoryId: cat, name: '混进来的酒', price: 100 })],
    ['改酒', put(wai, '/bar/product/update', { id: p.gt, categoryId: cat, name: '金汤力', price: 1 })],
    ['下架', put(wai, '/bar/product/update-status', { id: p.gt, status: 2 })],
    ['删酒', del(wai, '/bar/product/delete', { id: p.gt })],
    ['加区域', post(wai, '/bar/area/create', { name: '混进来的区域' })],
    ['改区域', put(wai, '/bar/area/update', { id: areaId, name: '被改了' })],
    ['删区域', del(wai, '/bar/area/delete', { id: areaId })],
    ['加桌台', post(wai, '/bar/table/create', { areaId, no: 'X1', seats: 4 })],
    ['批量加桌台', post(wai, '/bar/table/batch-create', { areaId, prefix: 'X', start: 1, count: 2, seats: 4 })],
    ['改桌台低消', put(wai, '/bar/table/update', { id: t.id, areaId, no: t.no, seats: 4, minSpend: 1 })],
    ['停用桌台', put(wai, '/bar/table/update-status', { id: t.id, status: 1 })],
    ['删桌台', del(wai, '/bar/table/delete', { id: t.id })],
    ['改提成规则', post(wai, '/bar/perf/rule-save', { rateBp: 5000, topupRateBp: 5000, products: [] })],
    ['存充卡档位', savePresets(wai, [{ principal: 100, gift: 10000000 }])]
  ]
  for (const [what, r] of tries) assert.equal((await r).code, FORBIDDEN, '外场服务员' + what)
  const after = JSON.stringify([await staffList(), await products(), ok(await get(A, '/bar/table/list'), '桌台'), ok(await get(A, '/bar/area/list'), '区域'), ok(await get(A, '/bar/category/list'), '分类'), ok(await get(A, '/bar/staff/position-list'), '岗位')])
  assert.equal(after, before, '员工、岗位、酒单、分类、区域、桌台一样都没变')
  assert.equal(ok(await get(A, '/bar/perf/rule'), '看规则').effectiveFrom, null, '提成规则没被存进去')
  assert.deepEqual(await presets(), DEFAULT_PRESETS, '充卡档位没被存进去')
  // 店长（开了后台管理）：酒单、桌台能改；提成规则、充卡档位不行，只有店主
  ok(await put(boss, '/bar/table/update', { id: t.id, areaId, no: t.no, seats: 6 }), '店长改桌台')
  assert.equal((await post(boss, '/bar/perf/rule-save', { rateBp: 5000, products: [] })).code, FORBIDDEN, '店长改不了提成规则')
  assert.equal((await savePresets(boss, [{ principal: 10000, gift: 0 }])).code, FORBIDDEN, '店长存不了充卡档位')
  assert.equal(ok(await get(A, '/bar/perf/rule'), '看规则').effectiveFrom, null)
  assert.deepEqual(await presets(), DEFAULT_PRESETS)
  // 没登录的
  assert.equal((await post({}, '/bar/staff/reset-password', { userId: jie.id })).code, 401)
  assert.equal((await savePresets({ tenantId: A.tenantId }, DEFAULT_PRESETS)).code, 401)
})

test('② 停用员工：登录凭证、续期凭证马上作废，密码也登不上；启用后能再登；店主的账号停用不了', async () => {
  const s = await addStaff(A, '要走的小吴', {})
  const phone = device(await login(s.username, s.password))
  const pad = device(await login(s.username, s.password))
  for (const d of [phone, pad, s]) assert.equal(ok(await me(d), '停用前').userId, s.id)
  ok(await post(A, '/bar/staff/status', { userId: s.id, status: 1 }), '店主停用他')
  for (const d of [phone, pad, s]) assert.equal((await me(d)).code, 401, '登录凭证马上作废')
  assert.equal((await get(phone, '/bar/order/open-list')).code, 401, '别的接口也一样被踢')
  for (const d of [phone, pad]) assert.notEqual((await renew(d)).code, 0, '续期凭证也续不了')
  assert.notEqual((await login(s.username, s.password)).code, 0, '停用的账号登不上')
  assert.equal((await staffList()).find((x) => x.userId === s.id).status, 1, '列表上是已停用')
  ok(await post(A, '/bar/staff/status', { userId: s.id, status: 0 }), '再启用')
  assert.equal((await me(phone)).code, 401, '启用以后老凭证也不会活过来')
  assert.equal((await login(s.username, s.password)).code, 0, '启用后能再登')
  // 店主的账号：店主自己、店长都停用不了；别家店的人碰不到
  assert.equal((await post(A, '/bar/staff/status', { userId: ownerId, status: 1 })).code, STAFF_IS_OWNER, '店主不能停用自己')
  assert.equal((await post(boss, '/bar/staff/status', { userId: ownerId, status: 1 })).code, STAFF_IS_OWNER, '店长不能停用店主')
  assert.equal((await post(bStaff, '/bar/staff/status', { userId: ownerId, status: 1 })).code, STAFF_NOT_EXISTS, '别家店的店长碰不到')
  assert.equal((await post(B, '/bar/staff/status', { userId: s.id, status: 1 })).code, STAFF_NOT_EXISTS, '别家店的店主也碰不到')
  assert.equal(ok(await me(A), '店主还在').owner, true)
  assert.equal((await staffList()).find((x) => x.userId === s.id).status, 0, '没被别家店停用')
})

test('③ 沽清：商家端酒单、客人扫码端酒单马上是沽清，店员和客人都下不了单；恢复后能下', async () => {
  const t = table(), g = table()
  const id = ok(await post(jie, '/bar/order/open', { tableId: t.id, guests: 2 }), '开台')
  const place = (productId) => post(jie, '/bar/order/place', { orderId: id, items: [{ productId, quantity: 1 }], requestId: rid() })
  const guestOrder = (productId) => guestPost('/bar/guest/order', { t: g.qrToken, items: [{ productId, quantity: 1 }], requestId: rid() })
  const guestMenu = async () => ok(await guestGet('/bar/guest/menu', { t: g.qrToken }), '客人酒单').products.map((x) => [x.name, x.soldOut])
  ok(await place(p.ng), '沽清前能点')
  // 沽清是"店里人人能点"的老规矩：外场服务员也能点
  ok(await post(wai, '/bar/product/sold-out', { id: p.ng, soldOut: true }), '外场服务员沽清尼格罗尼')
  assert.deepEqual((await products()).map((x) => [x.name, x.status]), [['金汤力', 0], ['尼格罗尼', 1]], '商家端酒单：状态 1 是沽清')
  assert.deepEqual(await guestMenu(), [['金汤力', false], ['尼格罗尼', true]], '客人端酒单标沽清')
  assert.equal((await place(p.ng)).code, PRODUCT_NOT_ON_SALE, '店员下单被拒')
  assert.notEqual((await guestOrder(p.ng)).code, 0, '客人下单被拒')
  assert.equal((await items(id)).length, 1, '单上没多出东西')
  // 0.6.6 修的：以前空台上扫码点了沽清的酒，单没下成，桌子却被开成了一张"待认领"的空单
  assert.equal(ok(await get(jie, '/bar/order/open-list'), '桌台上的单').some((o) => o.tableId === g.id), false, '客人那桌没被白白开台')
  ok(await place(p.gt), '别的酒照常能点')
  ok(await post(wai, '/bar/product/sold-out', { id: p.ng, soldOut: false }), '恢复在售')
  assert.deepEqual((await products()).map((x) => [x.name, x.status]), [['金汤力', 0], ['尼格罗尼', 0]])
  assert.deepEqual(await guestMenu(), [['金汤力', false], ['尼格罗尼', false]])
  ok(await place(p.ng), '恢复后店员能点')
  ok(await guestOrder(p.ng), '恢复后客人能点')
})

test('④ 改售价只管之后新下的单：没结的、结了的单上单价和金额都不变', async () => {
  const price = 6800, newPrice = 8800
  const seat = async () => {
    const t = table()
    const id = ok(await post(jie, '/bar/order/open', { tableId: t.id, guests: 2 }), '开台')
    ok(await post(jie, '/bar/order/place', { orderId: id, items: [{ productId: p.gt, quantity: 2 }], requestId: rid() }), '点 2 杯金汤力')
    return id
  }
  const openId = await seat()
  const paidId = await seat()
  ok(await post(jie, '/bar/pay/pay', { orderId: paidId, method: CASH, amount: price * 2, clearTable: true, requestId: rid() }), '收现金结账')
  const closedRow = async () => ok(await get(A, '/bar/order/closed-list'), '今日订单').find((o) => o.id === paidId)
  const paidBefore = await closedRow()
  assert.deepEqual([paidBefore.payAmount, paidBefore.amount], [price * 2, price * 2])
  ok(await put(A, '/bar/product/update', { id: p.gt, categoryId: cat, name: '金汤力', price: newPrice }), '店主把金汤力改成 88')
  assert.equal((await products()).find((x) => x.id === p.gt).price, newPrice, '酒单上是新价')
  // 没结的那张
  assert.deepEqual((await items(openId)).map((i) => [i.unitPrice, i.quantity, i.amount]), [[price, 2, price * 2]], '已经下的还是老价')
  const open = ok(await get(jie, '/bar/order/open-list'), '桌台上的单').find((o) => o.id === openId)
  assert.deepEqual([open.amount, open.unpaid], [price * 2, price * 2], '应收没跟着涨')
  // 结了的那张
  assert.deepEqual((await items(paidId)).map((i) => [i.unitPrice, i.quantity, i.amount]), [[price, 2, price * 2]], '结了的单上还是老价')
  const paidAfter = await closedRow()
  assert.deepEqual([paidAfter.payAmount, paidAfter.amount, paidAfter.refundAmount], [paidBefore.payAmount, paidBefore.amount, paidBefore.refundAmount], '结了的单金额不变')
  // 之后新下的按新价
  ok(await post(jie, '/bar/order/place', { orderId: openId, items: [{ productId: p.gt, quantity: 1 }], requestId: rid() }), '再点 1 杯')
  assert.deepEqual((await items(openId)).map((i) => [i.unitPrice, i.quantity, i.amount]), [[price, 2, price * 2], [newPrice, 1, newPrice]], '新下的按新价，老的不动')
  assert.equal(ok(await get(jie, '/bar/order/open-list'), '桌台上的单').find((o) => o.id === openId).amount, price * 2 + newPrice)
})

test('⑤ 桌台的默认低消存得住、读得回（单位分）；不带就不变；别家店改不了', async () => {
  const t = table()
  const body = { id: t.id, areaId, no: t.no, seats: 4 }
  assert.equal((await tableRow(t.id)).minSpend, 0, '新桌没有低消')
  ok(await put(A, '/bar/table/update', { ...body, minSpend: 88800 }), '店主设低消 888')
  assert.equal((await tableRow(t.id)).minSpend, 88800)
  assert.equal(ok(await get(A, '/bar/table/get', { id: t.id }), '取一张桌').minSpend, 88800)
  ok(await put(boss, '/bar/table/update', { ...body, seats: 8 }), '店长只改座位数、不带低消')
  assert.deepEqual([(await tableRow(t.id)).seats, (await tableRow(t.id)).minSpend], [8, 88800], '低消没被清掉')
  ok(await put(boss, '/bar/table/update', { ...body, minSpend: 128000 }), '店长改低消')
  assert.equal((await tableRow(t.id)).minSpend, 128000)
  for (const bad of [-1, 10000001]) assert.notEqual((await put(A, '/bar/table/update', { ...body, minSpend: bad })).code, 0, '低消 ' + bad)
  assert.equal((await put(B, '/bar/table/update', { ...body, minSpend: 1 })).code, TABLE_NOT_EXISTS, '别家店改不了')
  assert.equal(ok(await get(B, '/bar/table/list'), 'B 店的桌台').length, 0, '别家店看不到')
  assert.equal((await tableRow(t.id)).minSpend, 128000)
  ok(await put(A, '/bar/table/update', { ...body, minSpend: 0 }), '改回没有低消')
  assert.equal((await tableRow(t.id)).minSpend, 0)
})

test('⑥ 充值提成：改了充值提成比例，之后的充值按新比例、只按本金；以前的不动；撤回按当初给的冲', async () => {
  const topup = (body) => post(jie, '/bar/member/topup', { requestId: rid(), payMethod: WX, phone: '13800006601', name: '陈总', ...body })
  ok(await post(A, '/bar/perf/rule-save', { rateBp: 1000, products: [] }), '第一次存规则：充值提成不传')
  assert.equal(ok(await get(A, '/bar/perf/rule'), '看规则').topupRateBp, 500, '默认 5%')
  await sleep(2000)
  ok(await topup({ principal: 100000, gift: 20000 }), '充 1000 送 200')
  let l = await line('阿杰')
  assert.deepEqual([l.topupAmount, l.topupCommission], [100000, 5000], '按 5%：只按本金 1000 算，提 50')
  ok(await post(A, '/bar/perf/rule-save', { rateBp: 1000, topupRateBp: 1000, products: [] }), '店主把充值提成改成 10%')
  assert.equal(ok(await get(A, '/bar/perf/rule'), '看规则').topupRateBp, 1000)
  await sleep(2000)
  l = await line('阿杰')
  assert.deepEqual([l.topupAmount, l.topupCommission], [100000, 5000], '以前充的还是按 5%')
  const tx = ok(await topup({ principal: 200000, gift: 50000 }), '充 2000 送 500')
  l = await line('阿杰')
  assert.deepEqual([l.topupAmount, l.topupCommission], [300000, 5000 + 20000], '新充的按 10%：只按本金 2000 算，提 200（赠送的 500 不算）')
  ok(await post(A, '/bar/perf/rule-save', { rateBp: 1000, products: [] }), '再存一次、不传充值提成：照上一版')
  assert.equal(ok(await get(A, '/bar/perf/rule'), '看规则').topupRateBp, 1000)
  await sleep(2000)
  assert.notEqual((await post(jie, '/bar/member/topup-undo', { txnId: tx, reason: '充错了', requestId: rid() })).code, 0, 'v1.1.3 2A：充值后禁止撤回')
  l = await line('阿杰')
  assert.deepEqual([l.topupAmount, l.topupCommission], [300000, 5000 + 20000], '业绩和提成保持不变')
  for (const bad of [-50, 5050, 125]) assert.notEqual((await post(A, '/bar/perf/rule-save', { rateBp: 1000, topupRateBp: bad, products: [] })).code, 0, '充值提成比例 ' + bad)
})

test('⑦ 重置员工密码：回临时密码，下次登录要先改密码，旧的登录马上掉线', async () => {
  const s = await addStaff(A, '忘了密码的小吴', {})
  // 先让他自己把建账号时的密码改掉：这以后他就不是"要先改密码"的了
  const own = 'Own' + rid().slice(0, 8)
  const first = ok(await pwd(s, s.password, own), '自己改掉建账号时的密码')
  const phone = { tenantId: s.tenantId, token: first.accessToken, refreshToken: first.refreshToken }
  const pad = device(await login(s.username, own))
  assert.equal(ok(await me(phone), '我是谁').mustChangePassword, false)
  const temp = ok(await post(A, '/bar/staff/reset-password', { userId: s.id }), '店主重置他的密码')
  assert.match(temp, /^[a-km-zA-HJ-NP-Z2-9]{8}$/, '8 位字母加数字，没有容易看错的 0 O o 1 l I')
  for (const d of [phone, pad]) {
    assert.equal((await me(d)).code, 401, '旧的登录马上掉线')
    assert.notEqual((await renew(d)).code, 0, '续期凭证也续不了')
  }
  assert.notEqual((await login(s.username, own)).code, 0, '原来的密码登不上了')
  const r = await login(s.username, temp)
  assert.equal(r.code, 0, '临时密码能登')
  assert.equal(r.data.mustChangePassword, true, '登录就告诉界面要先改密码')
  const now = device(r)
  assert.equal(ok(await me(now), '我是谁').mustChangePassword, true)
  ok(await pwd(now, temp, 'New' + rid().slice(0, 8)), '他自己改掉临时密码')
  assert.equal((await login(s.username, temp)).code === 0, false, '临时密码用完就废了')
  // 每次都是新的
  const t2 = ok(await post(A, '/bar/staff/reset-password', { userId: s.id }), '再重置一次')
  const t3 = ok(await post(A, '/bar/staff/reset-password', { userId: s.id }), '又重置一次')
  assert.ok(t2 !== temp && t3 !== t2, '每次生成的都不一样')
  assert.notEqual((await login(s.username, t2)).code, 0, '上一次的临时密码作废')
  assert.equal((await login(s.username, t3)).code, 0)
  assert.equal(sql(`select count(*) from bar_staff where tenant_id = ${A.tenantId} and user_id = ${s.id} and must_change_pwd = b'1' and position_id = ${s.positionId} and deleted = 0`)[0], '1', '标记置上了，岗位没被清掉')
})

test('⑧ 重置员工密码：店主的一律不能重置；店长不能重置自己的、岗位比自己大的；别家店碰不到', async () => {
  const s = await addStaff(A, '小郑', {})
  const big = await addStaff(A, '管账的', { canSeeBooks: true })
  const reset = (who, userId) => post(who, '/bar/staff/reset-password', { userId })
  // 店主的
  assert.equal((await reset(A, ownerId)).code, STAFF_RESET_OWNER, '店主自己点也不行')
  assert.equal((await reset(boss, ownerId)).code, STAFF_RESET_OWNER, '店长不能重置店主的')
  assert.equal(ok(await me(A), '店主的登录还在').owner, true)
  assert.equal((await login(A.username, A.password)).code, 0, '店主的密码没变')
  // 店长
  assert.equal((await reset(boss, boss.id)).code, STAFF_SELF_EDIT, '店长不能重置自己的')
  assert.equal(ok(await me(boss), '店长的登录还在').userId, boss.id)
  assert.equal((await reset(boss, big.id)).code, STAFF_ABOVE_ME, '店长不能重置岗位比自己大的')
  assert.equal(ok(await me(big), '管账的没掉线').userId, big.id)
  const temp = ok(await reset(boss, s.id), '店长能重置服务员的')
  assert.equal((await me(s)).code, 401)
  assert.equal((await login(s.username, temp)).data.mustChangePassword, true)
  // 没有这个人、没填
  assert.equal((await reset(A, 987654321)).code, STAFF_NOT_EXISTS)
  assert.notEqual((await post(A, '/bar/staff/reset-password', {})).code, 0, '要说重置谁')
  // 别家店：店主、店长都碰不到 A 店的人，A 店的人没掉线、密码没变
  const now = device(await login(s.username, temp))
  for (const other of [B, bStaff]) assert.equal((await reset(other, s.id)).code, STAFF_NOT_EXISTS, '别家店重置不了')
  assert.equal((await reset(B, ownerId)).code, STAFF_NOT_EXISTS)
  assert.equal(ok(await me(now), '没被别家店踢下线').userId, s.id)
  assert.equal((await login(s.username, temp)).code, 0, '密码没被别家店改掉')
  // 平台进店只能看
  const visitor = { token: ctx.root.token, tenantId: ctx.root.tenantId, headers: { 'visit-tenant-id': String(A.tenantId) } }
  assert.notEqual((await post(visitor, '/bar/staff/reset-password', { userId: s.id })).code, 0, '平台进店不能重置')
  assert.equal((await login(s.username, temp)).code, 0)
})

test('⑨ 充卡快捷档位：从没存过回默认四档；店主整表替换；1 到 6 档、本金不重复、金额要对；能经手现金的人能看', async () => {
  assert.deepEqual(await presets(), DEFAULT_PRESETS, '从没存过：200、500、1000、2000，都不送')
  assert.deepEqual(await presets(wai), DEFAULT_PRESETS, '外场服务员（能经手现金）能看')
  assert.equal((await get(noCash, '/bar/member/presets')).code, DENIED, '不经手现金的看不了（跟看会员卡一个口径）')
  assert.equal(sql(`select count(*) from bar_member_preset where tenant_id = ${A.tenantId}`)[0], '0', '读默认值不往库里插行')
  assert.equal(ok(await savePresets(A, [{ principal: 50000, gift: 5000 }, { principal: 10000, gift: 0 }, { principal: 100000, gift: 20000 }]), '店主存三档'), true)
  const three = [{ principal: 10000, gift: 0 }, { principal: 50000, gift: 5000 }, { principal: 100000, gift: 20000 }]
  assert.deepEqual(await presets(), three, '按本金从小到大')
  assert.deepEqual(await presets(jie), three)
  // 不对的都存不进去，原来的不动
  const six = [1, 2, 3, 4, 5, 6].map((n) => ({ principal: n * 10000, gift: n * 100 }))
  const bad = [
    [[], PRESET_COUNT, '一档都没有'],
    [[...six, { principal: 70000, gift: 0 }], PRESET_COUNT, '7 档'],
    [[{ principal: 10000, gift: 0 }, { principal: 10000, gift: 500 }], PRESET_DUPLICATE, '本金重复'],
    [[{ principal: 0, gift: 0 }], PRESET_AMOUNT, '本金 0'],
    [[{ principal: -10000, gift: 0 }], PRESET_AMOUNT, '本金是负的'],
    [[{ principal: 99, gift: 0 }], PRESET_AMOUNT, '本金不到 1 元'],
    [[{ principal: 10000001, gift: 0 }], PRESET_AMOUNT, '本金超过 10 万元'],
    [[{ principal: 10000, gift: -1 }], PRESET_AMOUNT, '赠送是负的'],
    [[{ principal: 10000, gift: 10000001 }], PRESET_AMOUNT, '赠送超过 10 万元'],
    [[{ gift: 100 }], PRESET_AMOUNT, '没填本金'],
    [[{ principal: 10000 }], PRESET_AMOUNT, '没填赠送'],
    [[null], PRESET_AMOUNT, '空的一档']
  ]
  for (const [list, code, what] of bad) assert.equal((await savePresets(A, list)).code, code, what)
  assert.notEqual((await post(A, '/bar/member/presets-save', {})).code, 0, '没带档位')
  assert.notEqual((await savePresets(A, [{ principal: 100.5, gift: 0 }])).code, 0, '不是整数分')
  assert.deepEqual(await presets(), three, '存不进去的都没动原来的')
  // 整表替换
  ok(await savePresets(A, six), '6 档')
  assert.deepEqual(await presets(), six)
  ok(await savePresets(A, [{ principal: 30000, gift: 3000 }]), '换成 1 档')
  assert.deepEqual(await presets(), [{ principal: 30000, gift: 3000 }], '老的 6 档都没了')
  // 同时存：最后是其中一个人存的那一整套，不会混在一起、不会超过 6 档
  const sets = [1, 2, 3, 4, 5, 6].map((k) => [1, 2, 3, 4, 5, 6].map((n) => ({ principal: n * 10000 + k * 100, gift: k })))
  const rs = await Promise.all(sets.map((s) => savePresets(A, s)))
  assert.ok(rs.some((r) => r.code === 0), '至少一个存成了：' + rs.map((r) => r.code).join(' '))
  const final = await presets()
  assert.ok(sets.some((s) => JSON.stringify(s) === JSON.stringify(final)), '同时存：留下的是其中完整的一套 ' + JSON.stringify(final))
  // 只是快捷按钮：不在档位里的数照样能充，赠送照界面传的记，不按档位改
  ok(await savePresets(A, three), '存回三档')
  ok(await post(jie, '/bar/member/topup', { phone: '13800006609', name: '周女士', principal: 12300, gift: 100, payMethod: WX, requestId: rid() }), '充一个不在档位里的数')
  ok(await post(jie, '/bar/member/topup', { phone: '13800006609', principal: 50000, gift: 0, payMethod: WX, requestId: rid() }), '充 500、不带档位上的赠送')
  const card = ok(await get(jie, '/bar/member/find', { phone: '13800006609' }), '找卡')
  assert.deepEqual([card.principalBalance, card.giftBalance], [62300, 100], '充值照传来的本金和赠送记，跟档位没关系')
})

test('⑩ 充卡快捷档位：两家店各是各的；第一次同时存也不会多出档位；没开通会员用不了', async () => {
  const mine = await presets()
  assert.deepEqual(await presets(B), DEFAULT_PRESETS, 'B 店看到的是默认的，看不到 A 店存的')
  assert.deepEqual(await presets(bStaff), DEFAULT_PRESETS)
  // B 店第一次存就是几个人同时点（一行都没有的时候最容易插重）
  const sets = [1, 2, 3, 4, 5, 6].map((k) => [1, 2, 3].map((n) => ({ principal: n * 20000 + k * 100, gift: 0 })))
  const rs = await Promise.all(sets.map((s) => savePresets(B, s)))
  assert.ok(rs.some((r) => r.code === 0), '至少一个存成了：' + rs.map((r) => r.code).join(' '))
  const final = await presets(B)
  assert.ok(sets.some((s) => JSON.stringify(s) === JSON.stringify(final)), 'B 店留下的是其中完整的一套 ' + JSON.stringify(final))
  assert.equal(sql(`select count(*) from bar_member_preset where tenant_id = ${B.tenantId} and deleted = 0`)[0], '3', '库里 B 店正好 3 行')
  assert.deepEqual(await presets(), mine, 'B 店怎么存，A 店的都不变')
  ok(await savePresets(A, [{ principal: 66600, gift: 600 }]), 'A 店再存')
  assert.deepEqual(await presets(B), final, 'A 店怎么存，B 店的都不变')
  assert.equal(sql(`select count(*) from bar_member_preset where tenant_id = ${A.tenantId} and deleted = 0`)[0], '1')
  // 平台进店：能看、不能改
  const visitor = { token: ctx.root.token, tenantId: ctx.root.tenantId, headers: { 'visit-tenant-id': String(A.tenantId) } }
  assert.deepEqual(bare(ok(await get(visitor, '/bar/member/presets'), '平台进店看')), [{ principal: 66600, gift: 600 }])
  assert.notEqual((await savePresets(visitor, DEFAULT_PRESETS)).code, 0, '平台进店不能改')
  assert.deepEqual(await presets(), [{ principal: 66600, gift: 600 }])
  // 没开通会员的店
  assert.notEqual((await get(C, '/bar/member/presets')).code, 0, '没开通看不了')
  assert.notEqual((await savePresets(C, DEFAULT_PRESETS)).code, 0, '没开通存不了')
  assert.equal(sql(`select count(*) from bar_member_preset where tenant_id = ${C.tenantId}`)[0], '0')
  // 关掉再开：档位还在
  await setModules(ctx.root, A, ['member'], false)
  assert.notEqual((await get(A, '/bar/member/presets')).code, 0)
  assert.notEqual((await savePresets(A, DEFAULT_PRESETS)).code, 0)
  await setModules(ctx.root, A, ['member'])
  assert.deepEqual(await presets(), [{ principal: 66600, gift: 600 }])
})
