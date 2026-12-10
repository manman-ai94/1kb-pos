// 整改简报以后（用户 2026-12-01 定的小事 8）：给店主另建一套只放店里用得着的权限（底座叫"租户套餐"），名字叫"店铺"，建店都用它。
// 原来建店用的是底座演示数据带的"普通套餐"，里面有店铺、套餐、菜单、文件存储配置这些只该平台有的权限（接口上已经由 BarPlatformApiGuard 拦了），
// 还有底座的用户、角色、部门、岗位、通知公告这些管理接口：店主能绕开员工页直接建账号、改账号、删账号、建角色分给人。
// 店铺后台、商家端只调酒吧自己的接口（/bar/**），那些接口按店主角色（tenant_admin）和岗位查权限，不看底座的菜单权限，
// 所以"店铺"里一个底座菜单都不放。这里守着：
// ① "店铺"在、启用着，一个底座菜单都没有；测试建的店挂在它上面
// ② 店主登录后，底座给的菜单、权限串都是空的，角色还是店主
// ③ 店主、店长调底座的用户、角色、分角色、部门、岗位、通知公告、日志这些管理接口，一律"没有该操作权限"，什么都没建出来
// ④ 不靠底座的菜单权限，店里的事照常：只给店主的（门店设置）、店长能做的（酒单、员工页）、人人能做的（开台点单）
// ⑤ 换套餐走底座的"修改租户"：建在"普通套餐"上的店换成"店铺"以后，店主的底座菜单清空、管理接口用不了，店里的事照常，
//    店的别的资料不变（本机两家演示店就是这样换的，正式环境照这个换）
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { randomBytes } from 'node:crypto'
import { call, createShops, addStaff, sql, SHOP_PACKAGE, BASE_DEMO_PACKAGE } from './lib.mjs'

const FORBIDDEN = 403

let ctx, A, manager, shopPackage

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const forbidden = (r, what) => assert.equal(r.code, FORBIDDEN, `${what}：应该报"没有该操作权限"，实际 ${r.code} ${r.msg}`)
const get = (who, path, query) => call('GET', path, { ...who, query })
const post = (who, path, body) => call('POST', path, { ...who, body })
const put = (who, path, body) => call('PUT', path, { ...who, body })
const del = (who, path, query) => call('DELETE', path, { ...who, query })
const permInfo = async (who) => ok(await get(who, '/system/auth/get-permission-info'), '取底座给的权限')
// 这家店在底座几张管理表里各有几行（看有没有被建出东西来）
const counts = (shop) => sql(['system_users', 'system_role', 'system_dept', 'system_post', 'system_notice']
  .map((t) => `select count(*) from ${t} where tenant_id = ${Number(shop.tenantId)} and deleted = 0;`).join(' '))

// 底座的管理接口：店主用原来的"普通套餐"时都调得通，"店铺"套餐里一个都没有
const baseCalls = (selfId) => [
  ['建账号', (w) => post(w, '/system/user/create', { username: 'u' + randomBytes(5).toString('hex'), nickname: '底座建的', password: randomBytes(9).toString('base64url'), postIds: [], remark: '' })],
  ['看账号列表', (w) => get(w, '/system/user/page', { pageNo: 1, pageSize: 10 })],
  ['改账号', (w) => put(w, '/system/user/update', { id: selfId, username: 'u' + randomBytes(5).toString('hex'), nickname: '改了', postIds: [], remark: '' })],
  ['停用账号', (w) => put(w, '/system/user/update-status', { id: selfId, status: 1 })],
  ['重设别人的密码', (w) => put(w, '/system/user/update-password', { id: selfId, password: randomBytes(9).toString('base64url') })],
  ['删账号', (w) => del(w, '/system/user/delete', { id: selfId })],
  ['建角色', (w) => post(w, '/system/role/create', { name: '角色' + randomBytes(3).toString('hex'), code: 'r' + randomBytes(3).toString('hex'), sort: 9, status: 0, remark: '' })],
  ['看角色列表', (w) => get(w, '/system/role/page', { pageNo: 1, pageSize: 10 })],
  ['给人分角色', (w) => post(w, '/system/permission/assign-user-role', { userId: selfId, roleIds: [] })],
  ['给角色分菜单', (w) => post(w, '/system/permission/assign-role-menu', { roleId: 1, menuIds: [] })],
  ['建部门', (w) => post(w, '/system/dept/create', { name: '部门' + randomBytes(3).toString('hex'), parentId: 0, sort: 1, status: 0 })],
  ['看部门', (w) => get(w, '/system/dept/list')],
  ['建岗位（底座的）', (w) => post(w, '/system/post/create', { name: '岗' + randomBytes(3).toString('hex'), code: 'p' + randomBytes(3).toString('hex'), sort: 1, status: 0 })],
  ['看通知公告', (w) => get(w, '/system/notice/page', { pageNo: 1, pageSize: 10 })],
  ['看操作日志', (w) => get(w, '/system/operate-log/page', { pageNo: 1, pageSize: 10 })],
  ['看登录日志', (w) => get(w, '/system/login-log/page', { pageNo: 1, pageSize: 10 })]
]

before(async () => {
  ctx = await createShops(['A'], '店铺套餐测试')
  ;({ A } = ctx.shops)
  const list = ok(await get(A, '/bar/staff/position-list'), '取岗位')
  manager = await addStaff(A, '老王', {}, list.find((x) => x.name === '店长').id)
  const simple = ok(await get(ctx.root, '/system/tenant-package/simple-list'), '平台取套餐')
  shopPackage = ok(await get(ctx.root, '/system/tenant-package/get', { id: simple.find((p) => p.name === SHOP_PACKAGE).id }), '平台看"店铺"套餐')
})
after(async () => { if (ctx) await ctx.cleanup() })

test('① "店铺"套餐在、启用着，一个底座菜单都没有；测试建的店挂在它上面', async () => {
  assert.equal(shopPackage.name, SHOP_PACKAGE)
  assert.equal(shopPackage.status, 0, '启用着')
  assert.deepEqual(shopPackage.menuIds, [], '一个底座菜单都没有')
  assert.equal(A.packageId, shopPackage.id, '测试建的店用的是"店铺"')
  assert.deepEqual(sql(`select package_id from system_tenant where id = ${Number(A.tenantId)}`), [String(shopPackage.id)], '库里记的也是"店铺"')
})

test('② 店主登录后，底座给的菜单、权限串都是空的，角色还是店主；店长什么底座角色都没有', async () => {
  const info = await permInfo(A)
  assert.deepEqual([info.menus, info.permissions], [[], []], '没有底座的菜单和权限串')
  assert.deepEqual(info.roles, ['tenant_admin'], '角色还是店主（只给店主的接口按这个认）')
  const m = await permInfo(manager)
  assert.deepEqual([m.roles, m.menus, m.permissions], [[], [], []], '店长没有底座角色，跟以前一样')
  const me = ok(await get(A, '/bar/shop/me'), '店主看我是谁')
  assert.equal(me.owner, true, '照样认得出是店主')
})

test('③ 店主、店长调底座的用户、角色、分角色、部门、岗位、通知公告、日志这些管理接口，一律"没有该操作权限"，什么都没建出来', async () => {
  const before = counts(A)
  const ownerId = ok(await get(A, '/bar/shop/me'), '店主看我是谁').userId
  for (const [what, run] of baseCalls(manager.id)) {
    forbidden(await run(A), `店主${what}`)
    forbidden(await run(manager), `店长${what}`)
  }
  assert.deepEqual(counts(A), before, '账号、角色、部门、岗位、通知公告一行没多、一行没少')
  // 店主、店长自己都还好好的
  assert.equal(ok(await get(A, '/bar/shop/me'), '店主看我是谁').userId, ownerId)
  assert.equal(ok(await get(manager, '/bar/shop/me'), '店长看我是谁').perms.positionName, '店长')
})

test('④ 不靠底座的菜单权限，店里的事照常：只给店主的、店长能做的、人人能做的', async () => {
  // 只给店主的（BarRoles.OWNER，看的是店主角色，不是菜单）
  ok(await post(A, '/bar/shop/setting-save', { floatAmount: 30000 }), '店主改门店设置')
  forbidden(await post(manager, '/bar/shop/setting-save', { floatAmount: 1 }), '店长改门店设置')
  assert.equal(ok(await get(A, '/bar/shop/setting'), '看门店设置').floatAmount, 30000)
  // 店主、开了后台管理的店长（BarRoles.ADMIN，看的是岗位）
  const area = ok(await post(manager, '/bar/area/create', { name: '大厅' }), '店长建区域')
  const tableId = ok(await post(manager, '/bar/table/create', { areaId: area, no: 'A1', seats: 4 }), '店长建桌台')
  const cat = ok(await post(A, '/bar/category/create', { name: '招牌' }), '店主建分类')
  const productId = ok(await post(manager, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '店长建酒')
  const waiterId = ok(await get(manager, '/bar/staff/position-list'), '店长看岗位').find((x) => x.name === '服务员').id
  const s = await addStaff(manager, '小周', {}, waiterId)
  // 人人能做的（登录了就能做）：开台、点单、出品
  const orderId = ok(await post(s, '/bar/order/open', { tableId, guests: 2 }), '店员开台')
  ok(await post(s, '/bar/order/place', { orderId, items: [{ productId, quantity: 1 }] }), '店员点单')
  const order = ok(await get(s, '/bar/order/get', { id: orderId }), '店员看单')
  ok(await post(s, '/bar/order/batch-made', { id: order.batches[0].id }), '店员出品')
  const a2 = ok(await post(A, '/bar/table/create', { areaId: area, no: 'A2', seats: 2 }), '店主建桌台')
  const o2 = ok(await post(A, '/bar/order/open', { tableId: a2, guests: 1 }), '店主开台')
  ok(await post(A, '/bar/order/cancel', { id: o2 }), '店主撤台')
})

test('⑤ 换套餐走底座的"修改租户"：建在"普通套餐"上的店换成"店铺"，店主的底座菜单清空、管理接口用不了，店里的事照常，店的别的资料不变', async () => {
  const old = await createShops(['E'], '换套餐测试', { packageName: BASE_DEMO_PACKAGE })
  try {
    const { E } = old.shops
    // 换之前：店主有底座的那一大堆菜单，底座的账号列表看得到
    const was = await permInfo(E)
    assert.ok(was.menus.length > 0 && was.permissions.includes('system:user:create'), '"普通套餐"的店主有底座的菜单和建账号权限')
    ok(await get(E, '/system/user/page', { pageNo: 1, pageSize: 10 }), '换之前店主能看底座的账号列表')
    // 平台原样取回这家店的资料，只改套餐，交给底座的"修改租户"（底座会把店主角色的菜单改成新套餐里的）
    const t = ok(await get(old.root, '/system/tenant/get', { id: E.tenantId }), '平台取店的资料')
    const body = { id: t.id, name: t.name, contactName: t.contactName, status: t.status, packageId: shopPackage.id, expireTime: t.expireTime, accountCount: t.accountCount }
    if (t.contactMobile != null) body.contactMobile = t.contactMobile
    if (t.websites != null) body.websites = t.websites
    ok(await put(old.root, '/system/tenant/update', body), '平台把这家店换成"店铺"')
    // 换之后：同一份登录凭证，底座的菜单、权限串清空，管理接口用不了
    const now = await permInfo(E)
    assert.deepEqual([now.roles, now.menus, now.permissions], [['tenant_admin'], [], []], '店主的底座菜单清空了，角色还是店主')
    forbidden(await get(E, '/system/user/page', { pageNo: 1, pageSize: 10 }), '换之后看底座的账号列表')
    forbidden(await post(E, '/system/role/create', { name: '角色' + randomBytes(3).toString('hex'), code: 'r' + randomBytes(3).toString('hex'), sort: 9, status: 0, remark: '' }), '换之后建角色')
    // 店里的事照常
    ok(await post(E, '/bar/shop/setting-save', { floatAmount: 20000 }), '店主改门店设置')
    ok(await post(E, '/bar/category/create', { name: '招牌' }), '店主建分类')
    assert.equal(ok(await get(E, '/bar/shop/me'), '我是谁').owner, true)
    // 店的别的资料不变，只换了套餐
    const after = ok(await get(old.root, '/system/tenant/get', { id: E.tenantId }), '平台再取店的资料')
    assert.deepEqual(
      [after.packageId, after.name, after.contactName, after.contactMobile, after.status, after.expireTime, after.accountCount, after.websites],
      [shopPackage.id, t.name, t.contactName, t.contactMobile, t.status, t.expireTime, t.accountCount, t.websites]
    )
  } finally {
    await old.cleanup()
  }
})
