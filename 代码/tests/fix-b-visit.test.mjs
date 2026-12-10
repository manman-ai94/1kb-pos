// 整改 B：平台进店（平台账号带 visit-tenant-id 进一家店）只能看店铺后台，不能改。
// 重点：店铺后台的什么都看得到（连只给店主看的也看得到）；改的一律拦下、店里的数一条没多；看的时候不顺手写库；
// 底座的查看接口也拦下（底座进店时不查权限，不拦就能取到店里账号的登录凭证），只放底座外壳要用的几条；
// 不带进店头时平台自己的事照常；店铺账号拿别家店的编号进不去。
// 实测记录见 scripts/probe-visit.mjs（改之前和改之后各跑一遍）。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { randomBytes } from 'node:crypto'
import { call, createShops, setModules, visit, sql, clearRoleCache } from './lib.mjs'

const PLATFORM_VIEW_ONLY = 1100007026
const PLATFORM_VISIT_SHOP_ONLY = 1100007031
const MODULES = ['wine', 'perf', 'output', 'ledger', 'digest', 'promo']

let ctx, root, A, B
let platformUserId
const t = {}

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const blocked = (r, what) => assert.equal(r.code, PLATFORM_VIEW_ONLY, `${what}：应该报"平台进店只能看"，实际 ${r.code} ${r.msg}`)
const get = (who, path, query) => call('GET', path, { ...who, query })
const send = (method, who, path, body, query) => call(method, path, { ...who, body, query })
const count = (table, shop) => Number(sql(`select count(*) from ${table} where tenant_id = ${Number(shop.tenantId)} and deleted = 0`)[0])

before(async () => {
  ctx = await createShops(['A', 'B'], '进店测试')
  ;({ root } = ctx)
  ;({ A, B } = ctx.shops)
  await setModules(root, A, MODULES)
  // A 店店主备好东西：酒单、桌台、岗位（打开员工页补上三个）、一张点了酒的单
  const areaId = ok(await send('POST', A, '/bar/area/create', { name: '大厅' }), '建区域')
  const tables = ok(await send('POST', A, '/bar/table/batch-create', { areaId, prefix: 'A', start: 1, count: 2, seats: 4 }), '建桌台')
  t.cat = ok(await send('POST', A, '/bar/category/create', { name: '招牌' }), '建分类')
  t.pid = ok(await send('POST', A, '/bar/product/create', { categoryId: t.cat, name: '金汤力', price: 6800 }), '建商品')
  t.positions = ok(await get(A, '/bar/staff/position-list'), '取岗位')
  t.orderId = ok(await send('POST', A, '/bar/order/open', { tableId: tables[0], guests: 2 }), '开台')
  ok(await send('POST', A, '/bar/order/place', { orderId: t.orderId, items: [{ productId: t.pid, quantity: 3 }] }), '点单')
  t.itemId = ok(await get(A, '/bar/order/get', { id: t.orderId }), '取单').batches[0].items[0].id
  t.areaId = areaId
  t.table2 = tables[1]
  t.ownerId = ok(await get(A, '/bar/shop/me'), '店主取我是谁').userId
  platformUserId = ok(await get(root, '/bar/shop/me'), '平台取我是谁').userId
})
after(async () => { await ctx.cleanup() })

test('① 进店能看：我是谁回只读的平台；酒单、员工名单、老板工作台、记账、今日订单都能看', async () => {
  const v = visit(root, A)
  const me = ok(await get(v, '/bar/shop/me'), '进店取我是谁')
  assert.deepEqual([me.readOnly, me.platform, me.owner, me.mustChangePassword, me.shopId], [true, true, false, false, A.tenantId])
  assert.deepEqual([me.perms.readOnly, me.perms.positionName, me.perms.canSeeBooks, me.perms.canAdmin], [true, '平台', true, true], '平台只读：什么都看得到')
  assert.ok(me.nickname, '名字取得到（以前这里会空指针）')
  assert.deepEqual([...me.modules].sort(), [...MODULES].sort(), '这家店开了哪些模块')
  assert.equal(ok(await get(v, '/bar/category/list'), '看分类').length, 1)
  assert.equal(ok(await get(v, '/bar/product/page', { pageNo: 1, pageSize: 10 }), '看酒单').total, 1)
  const staff = ok(await get(v, '/bar/staff/list'), '看员工名单')
  assert.ok(staff.length >= 1 && staff.every((x) => x.editable === false), '员工名单能看，但每一行都改不了')
  const positions = ok(await get(v, '/bar/staff/position-list'), '看岗位表')
  assert.equal(positions.length, 3)
  assert.ok(positions.every((x) => x.editable === false && x.assignable === false), '岗位表能看，但都改不了')
  ok(await get(v, '/bar/work/boss'), '看老板工作台')
  ok(await get(v, '/bar/ledger/summary'), '看记账')
  ok(await get(v, '/bar/order/closed-list'), '看今日订单')
  ok(await get(v, '/bar/order/open-list'), '看桌台上的单')
})

test('② 进店改什么都被拦下（POST、PUT、DELETE，酒吧的和底座的），店里的数一条没多', async () => {
  const v = visit(root, A)
  const before = {
    category: count('bar_category', A), product: count('bar_product', A), table: count('bar_table', A), position: count('bar_position', A),
    users: count('system_users', A), orders: count('bar_order', A), batches: count('bar_order_batch', A), payments: count('bar_payment', A),
    adjusts: count('bar_order_adjust', A), promos: count('bar_promo', A), rules: count('bar_commission_rule', A), fixed: count('bar_ledger_fixed', A),
    shifts: count('bar_shift', A), wines: count('bar_wine', A)
  }
  const tag = randomBytes(3).toString('hex')
  const writes = [
    ['POST', '/bar/category/create', { name: '平台建的' }],
    ['POST', '/bar/product/create', { categoryId: t.cat, name: '平台建的酒', price: 100 }],
    ['POST', '/bar/table/create', { areaId: t.areaId, no: 'P1', seats: 4 }],
    ['POST', '/bar/staff/position-create', { name: '平台岗', canVoid: true, canGift: true, giftLimited: false, giftCap: null, discountFloor: 10, canRefund: true, canShift: true, canSeeSales: true, canSeeBooks: true, canPromo: true, canAdmin: true }],
    ['POST', '/bar/staff/create', { nickname: '平台加的', username: 'pv' + tag, password: 'abc12345', mobile: '', positionId: t.positions[0].id }],
    ['POST', '/system/user/create', { username: 'pvb' + tag, nickname: '平台用底座建的', password: 'abc12345', postIds: [], remark: '' }],
    ['POST', '/bar/order/open', { tableId: t.table2, guests: 2 }],
    ['POST', '/bar/order/place', { orderId: t.orderId, items: [{ productId: t.pid, quantity: 1 }] }],
    ['POST', '/bar/pay/pay', { orderId: t.orderId, method: 3, amount: 100 }],
    ['POST', '/bar/pay/discount', { orderId: t.orderId, discountRate: 50, reduceAmount: 0, wipeZero: false }],
    ['POST', '/bar/order/gift-item', { itemId: t.itemId, quantity: 1, reason: '熟客' }],
    ['POST', '/bar/promo/create', { name: '平台优惠', type: 1, rate: 90 }],
    ['POST', '/bar/perf/rule-save', { rateBp: 500, products: [] }],
    ['POST', '/bar/ledger/fixed-save', { month: new Date().toISOString().slice(0, 7), rent: 100, salary: 0, utility: 0, other: 0 }],
    ['POST', '/bar/shift/open', { floatAmount: 0 }],
    ['POST', '/bar/wine/store', { customerName: '王先生', customerPhone: '13800006621', productName: '麦卡伦 12 年', remain: 100, count: 1, days: 30 }],
    ['POST', '/bar/auth/password', { oldPassword: 'whatever', newPassword: 'whatever2' }],
    ['PUT', '/bar/product/update', { id: t.pid, categoryId: t.cat, name: '金汤力', price: 1 }],
    ['PUT', '/bar/table/update-status', { id: t.table2, status: 1 }],
    ['DELETE', '/bar/category/delete', null, { id: t.cat }],
    ['PUT', '/system/user/update-status', { id: t.ownerId, status: 1 }]
  ]
  for (const [method, path, body, query] of writes) blocked(await send(method, v, path, body, query), `进店 ${method} ${path}`)
  const after = {
    category: count('bar_category', A), product: count('bar_product', A), table: count('bar_table', A), position: count('bar_position', A),
    users: count('system_users', A), orders: count('bar_order', A), batches: count('bar_order_batch', A), payments: count('bar_payment', A),
    adjusts: count('bar_order_adjust', A), promos: count('bar_promo', A), rules: count('bar_commission_rule', A), fixed: count('bar_ledger_fixed', A),
    shifts: count('bar_shift', A), wines: count('bar_wine', A)
  }
  assert.deepEqual(after, before, '店里的数一条没多')
  const product = ok(await get(A, '/bar/product/get', { id: t.pid }), '店主看商品')
  assert.equal(product.price, 6800, '价钱没被改')
  const info = ok(await get(A, '/bar/pay/info', { orderId: t.orderId }), '店主看账')
  assert.deepEqual([info.total, info.discountRate, info.paid], [20400, 100, 0], '那张单没被打折、没被赠送、没收钱')
  assert.equal(ok(await get(A, '/bar/shop/me'), '店主取我是谁').owner, true, '店主没被停用')
})

test('③ 不带进店头时，平台自己的写操作照常（给这家店开关模块）', async () => {
  ok(await send('POST', root, '/bar/module/set', { tenantId: A.tenantId, module: 'digest', enabled: false }), '关掉小结')
  assert.ok(!ok(await get(visit(root, A), '/bar/shop/me'), '进店看').modules.includes('digest'))
  ok(await send('POST', root, '/bar/module/set', { tenantId: A.tenantId, module: 'digest', enabled: true }), '再开回来')
  assert.ok(ok(await get(visit(root, A), '/bar/shop/me'), '进店看').modules.includes('digest'))
})

test('④ 店铺账号带别家店的进店头：看和改都被拒绝', async () => {
  const sneak = { token: A.token, tenantId: A.tenantId, headers: { 'visit-tenant-id': String(B.tenantId) } }
  const before = count('bar_category', B)
  blocked(await get(sneak, '/bar/category/list'), 'A 店店主看 B 店')
  blocked(await get(sneak, '/bar/shop/me'), 'A 店店主看 B 店的我是谁')
  blocked(await send('POST', sneak, '/bar/category/create', { name: '串店' }), 'A 店店主改 B 店')
  assert.equal(count('bar_category', B), before)
  ok(await get(A, '/bar/category/list'), 'A 店店主不带进店头照常')
})

test('⑤ 进店能看只给店主看的；看一家还没补过岗位的新店，回空、不顺手补岗位', async () => {
  const v = visit(root, A)
  ok(await get(v, '/bar/ledger/fixed'), '看房租工资（只给店主）')
  ok(await get(v, '/bar/perf/month'), '看月度提成表（要看账和提成）')
  ok(await get(v, '/bar/shop/setting'), '看门店设置')
  // B 店的店主从没打开过员工页
  const vb = visit(root, B)
  assert.deepEqual(ok(await get(vb, '/bar/staff/position-list'), '进 B 店看岗位表'), [], '还没补过岗位的新店，平台看到的是空的')
  ok(await get(vb, '/bar/staff/list'), '进 B 店看员工名单')
  ok(await get(vb, '/bar/shop/me'), '进 B 店看我是谁')
  assert.equal(count('bar_position', B), 0, 'B 店的岗位还是 0 个：看的时候没顺手写库')
  assert.equal(count('bar_shop_setting', B), 0, '门店设置也没顺手插一行')
  // B 店店主自己打开员工页，照常补上三个
  assert.equal(ok(await get(B, '/bar/staff/position-list'), 'B 店店主看岗位表').length, 3)
})

test('⑥ 守门：清掉平台账号的角色缓存后，第一个请求就带进店头，平台回到自己的页面照样有权限', async () => {
  clearRoleCache(platformUserId)
  const me = ok(await get(visit(root, A), '/bar/shop/me'), '清缓存后第一个请求就进店')
  assert.deepEqual([me.readOnly, me.platform], [true, true])
  ok(await get(root, '/system/tenant-package/simple-list'), '不带进店头：取套餐列表')
  ok(await send('POST', root, '/bar/module/set', { tenantId: A.tenantId, module: 'wine', enabled: true }), '不带进店头：给这家店开模块')
  const self = ok(await get(root, '/bar/shop/me'), '不带进店头：我是谁')
  assert.deepEqual([self.owner, self.platform, self.readOnly], [true, true, false])
})

test('⑦ 进店看也只能看店铺后台：底座的查看接口拦下（拿不到这家店的登录凭证），底座外壳要用的几条照常', async () => {
  const v = visit(root, A)
  // 底座在平台进店时跳过所有权限检查：不拦的话，这一条会回这家店每个账号正在用的登录凭证，拿店主的凭证就能绕开"只能看"
  const tokens = await get(v, '/system/oauth2-token/page', { pageNo: 1, pageSize: 10 })
  assert.equal(tokens.code, PLATFORM_VISIT_SHOP_ONLY, `进店取登录凭证：应该报"平台进店只能看店铺后台"，实际 ${tokens.code}`)
  assert.ok(tokens.data == null, '拿不到任何凭证')
  for (const path of ['/system/user/page', '/system/role/page', '/system/tenant/page', '/system/operate-log/page']) {
    const r = await get(v, path, { pageNo: 1, pageSize: 10 })
    assert.equal(r.code, PLATFORM_VISIT_SHOP_ONLY, `进店看 ${path}：实际 ${r.code}`)
    assert.ok(r.data == null, `${path} 什么都没回`)
  }
  // 底座外壳（页面框架）要用的：字典、切店的下拉、站内信的未读数和未读列表
  ok(await get(v, '/system/dict-data/simple-list'), '字典')
  ok(await get(v, '/system/tenant/simple-list'), '切店的下拉')
  ok(await get(v, '/system/notify-message/get-unread-count'), '站内信未读数')
  ok(await get(v, '/system/notify-message/get-unread-list'), '站内信未读列表')
  // 不带进店头，平台自己的查看照常
  ok(await get(root, '/system/tenant/page', { pageNo: 1, pageSize: 10 }), '不带进店头：看店铺列表')
})
