// 整改 B：账号的规矩。账号名在所有店里不重名（平台建店、底座的建账号改账号也管住）；停用的账号不占名额（启用时也查）；
// 首次登录要先改密码、自己能改密码（2026-12-01 起自己想改的也让别的设备掉线，见 fix-brief-password）；底座的"导入账号"关掉。
// B、C 两家用底座演示数据的"普通套餐"建（2026-12-01 小事 8 起）：②③⑥ 要调底座的建账号、改账号、启用接口，
// 看我们挂在这些接口上的规矩照样管得住。店现在用的"店铺"套餐里没有这几项权限，店主调了一律"没有该操作权限"（见 fix-brief-package）。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { randomBytes } from 'node:crypto'
import { call, login, createShops, addStaff, pwd, BASE, BASE_DEMO_PACKAGE } from './lib.mjs'

// 错误码（后端 ErrorCodeConstants）
const STAFF_USERNAME_TAKEN = 1100007007
const STAFF_QUOTA_FULL = 1100007018
const PASSWORD_OLD_WRONG = 1100007028
const PASSWORD_SAME = 1100007029
const ACCOUNT_IMPORT_OFF = 1100007030

let ctx, base, A, B, C
const waiter = {} // 每家店的服务员岗位编号

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, code, what) => {
  if (code == null) assert.notEqual(r.code, 0, what)
  else assert.equal(r.code, code, `${what}：应该报 ${code}，实际 ${r.code} ${r.msg}`)
}
const post = (who, path, body) => call('POST', path, { ...who, body })
const put = (who, path, body) => call('PUT', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const staffList = async (who) => ok(await get(who, '/bar/staff/list'), '取员工')
const row = async (who, userId) => (await staffList(who)).find((x) => x.userId === userId)
const me = async (who) => ok(await get(who, '/bar/shop/me'), '取我是谁')
const newUsername = (p = 'a') => p + randomBytes(4).toString('hex')
const newPassword = () => randomBytes(9).toString('base64url')
// 我们自己的登录接口（只填账号密码），原样回结果
const barLogin = (username, password) => call('POST', '/bar/auth/login', { body: { username, password } })
const session = (r) => ({ tenantId: r.data.tenantId, token: r.data.accessToken })
// 员工页加一个服务员，回他的账号编号
const hire = async (shop, nickname) => ok(await post(shop, '/bar/staff/create', { nickname, username: newUsername('s'), password: newPassword(), mobile: '', positionId: waiter[shop.tenantId] }), `加员工 ${nickname}`)
const tenantBody = (shop, accountCount) => ({ id: shop.tenantId, name: shop.name, contactName: '自动测试', status: 0, packageId: shop.packageId, expireTime: Date.now() + 7 * 24 * 3600 * 1000, accountCount })

before(async () => {
  ctx = await createShops(['A'], '账号测试')
  base = await createShops(['B', 'C'], '账号测试', { packageName: BASE_DEMO_PACKAGE })
  ;({ A } = ctx.shops)
  ;({ B, C } = base.shops)
  for (const shop of [A, B, C]) {
    const list = ok(await get(shop, '/bar/staff/position-list'), '取岗位')
    waiter[shop.tenantId] = list.find((x) => x.name === '服务员').id
  }
})
after(async () => {
  if (ctx) await ctx.cleanup()
  if (base) await base.cleanup()
})

test('① 平台建店：店主的账号名跟别家店已有的账号（店主或员工）重名，报账号名已有人用，店也没建出来', async () => {
  const staff = await addStaff(A, '小周', {}, waiter[A.tenantId])
  // 数据库不分大小写：XiaoZhou 和 xiaozhou 算重名，跟底座登录时的查法一致
  for (const username of [A.username, staff.username, staff.username.toUpperCase()]) {
    const name = '重名测试店' + randomBytes(3).toString('hex')
    const r = await post(ctx.root, '/system/tenant/create', {
      name, contactName: '自动测试', status: 0, packageId: A.packageId, expireTime: Date.now() + 7 * 24 * 3600 * 1000, accountCount: 10, username, password: newPassword()
    })
    const id = (await call('GET', '/system/tenant/get-id-by-name', { query: { name } })).data
    if (id) await call('DELETE', '/system/tenant/delete', { ...ctx.root, query: { id } })
    fail(r, STAFF_USERNAME_TAKEN, `建店时店主账号用 ${username === A.username ? '别家店主' : '别家员工'}的名字`)
    assert.ok(!id, '店没建出来（按店名查不到）')
  }
})

test('② 底座的建账号、改账号也管住：B 店用不了 A 店已有的账号名', async () => {
  fail(await post(B, '/system/user/create', { username: A.username, nickname: '冒名', password: newPassword(), postIds: [], remark: '' }), STAFF_USERNAME_TAKEN, '底座的接口在 B 店建 A 店店主的名字')
  const mine = newUsername('b')
  const id = ok(await post(B, '/system/user/create', { username: mine, nickname: '自己人', password: newPassword(), postIds: [], remark: '' }), '底座的接口建一个新名字')
  fail(await put(B, '/system/user/update', { id, username: A.username, nickname: '改名', postIds: [], remark: '' }), STAFF_USERNAME_TAKEN, '把 B 店的人改成 A 店已有的名字')
  ok(await put(B, '/system/user/update', { id, username: mine, nickname: '只改昵称', postIds: [], remark: '' }), '账号名不变（就是他自己的），照常能改')
  const r = await row(B, id)
  assert.deepEqual([r.username, r.nickname], [mine, '只改昵称'])
  fail(await post(B, '/bar/staff/create', { nickname: '冒名', username: A.username, password: newPassword(), mobile: '', positionId: waiter[B.tenantId] }), STAFF_USERNAME_TAKEN, '员工页也一样')
})

test('③ 名额：在职的满了不能加，停用的不占名额；启用时也查名额；底座的接口建账号时停用的也不算', async () => {
  ok(await put(ctx.root, '/system/tenant/update', tenantBody(C, 3)), '平台把 C 店的账号上限改成 3 个（店主 + 2）')
  const s1 = await hire(C, '一号')
  const s2 = await hire(C, '二号')
  fail(await post(C, '/bar/staff/create', { nickname: '三号', username: newUsername('s'), password: newPassword(), mobile: '', positionId: waiter[C.tenantId] }), STAFF_QUOTA_FULL, '在职的满了')
  ok(await post(C, '/bar/staff/status', { userId: s1, status: 1 }), '停用一号')
  const s3 = await hire(C, '三号') // 停用的不占名额
  fail(await post(C, '/bar/staff/status', { userId: s1, status: 0 }), STAFF_QUOTA_FULL, '在职的又满了，启用不了一号')
  assert.equal((await row(C, s1)).status, 1, '一号还是停用')
  // 底座的建账号接口：在职的满了建不了；再停一个就能建（这时账号一共 5 个，比上限多，但停用的不算）
  fail(await post(C, '/system/user/create', { username: newUsername('c'), nickname: '底座建的', password: newPassword(), postIds: [], remark: '' }), null, '底座的接口：在职的满了')
  ok(await post(C, '/bar/staff/status', { userId: s3, status: 1 }), '停用三号')
  ok(await post(C, '/system/user/create', { username: newUsername('c'), nickname: '底座建的', password: newPassword(), postIds: [], remark: '' }), '底座的接口：停用的不占名额')
  const list = await staffList(C)
  assert.deepEqual([list.length, list.filter((x) => x.status === 0).length], [5, 3], '一共 5 个账号，在职 3 个')
  assert.equal((await row(C, s2)).status, 0)
})

test('④ 首次登录要先改密码；原密码不对、新旧一样、太短都不行；改好以后能用新密码登；重设以后又要改；店主改自己的不用', async () => {
  const s = await addStaff(A, '小雨', {}, waiter[A.tenantId], { keepMustChange: true })
  const first = await barLogin(s.username, s.password)
  assert.equal(first.code, 0, first.msg)
  assert.equal(first.data.mustChangePassword, true, '员工页建的账号，登录回要先改密码')
  assert.equal((await me(s)).mustChangePassword, true, '"我是谁"也是')
  fail(await pwd(s, 'x' + s.password, newPassword()), PASSWORD_OLD_WRONG, '原密码不对')
  fail(await pwd(s, s.password, s.password), PASSWORD_SAME, '新旧一样')
  fail(await pwd(s, s.password, '12345'), null, '新密码太短')
  fail(await pwd(s, s.password, 'a'.repeat(17)), null, '新密码太长')
  fail(await pwd(s, '', newPassword()), null, '原密码空着')
  fail(await pwd(s, 'a'.repeat(65), newPassword()), null, '原密码太长（不拿去核对）')
  const p2 = newPassword()
  const fresh = ok(await pwd(s, s.password, p2), '改密码')
  assert.ok(fresh.accessToken && fresh.refreshToken, '被要求先改密码的：改好以后回一份新凭证给这台接着用')
  // 临时密码别人也知道：赶在他改之前用临时密码登的（first），连同他自己改密码时用的那一份（s），都作废了
  assert.equal((await get(s, '/bar/shop/me')).code, 401, '改密码时用的旧凭证作废了')
  assert.equal((await get(session(first), '/bar/shop/me')).code, 401, '先用临时密码登的那一份也作废了')
  const renew = await call('POST', '/system/auth/refresh-token', { tenantId: first.data.tenantId, query: { refreshToken: first.data.refreshToken } })
  assert.notEqual(renew.code, 0, '它的续期凭证也续不了')
  const s2 = { tenantId: s.tenantId, token: fresh.accessToken }
  const after = await me(s2)
  assert.equal(after.mustChangePassword, false, '改好以后不用再改')
  assert.equal(after.perms.positionName, '服务员', '改完密码岗位还在（没被清空）')
  assert.equal((await row(A, s.id)).positionName, '服务员')
  const second = await barLogin(s.username, p2)
  assert.equal(second.code, 0, `新密码能登：${second.msg}`)
  assert.equal(second.data.mustChangePassword, false)
  fail(await barLogin(s.username, s.password), null, '旧密码不能登')
  // 自己想改的（没被要求）：2026-12-01 起跟被要求的一样，别的设备掉线，这一台换新凭证接着用（细节见 fix-brief-password）
  const p2b = newPassword()
  const self = ok(await pwd(s2, p2, p2b), '自己想改')
  assert.ok(self.accessToken && self.refreshToken, '回一份新凭证给这台接着用')
  assert.equal((await me({ tenantId: s.tenantId, token: self.accessToken })).userId, s.id, '这一台换上新凭证还登着')
  assert.equal((await get(session(second), '/bar/shop/me')).code, 401, '别的设备掉线了')
  // 店主给他重设密码：又要先改
  const p3 = newPassword()
  ok(await post(A, '/bar/staff/update', { userId: s.id, nickname: '小雨', mobile: '', positionId: waiter[A.tenantId], password: p3 }), '店主重设密码')
  const third = await barLogin(s.username, p3)
  assert.equal(third.data.mustChangePassword, true, '重设以后又要先改')
  assert.equal((await row(A, s.id)).positionName, '服务员', '重设密码以后岗位还在')
  const s3 = session(third)
  const fresh3 = ok(await pwd(s3, p3, newPassword()), '他自己改掉')
  assert.equal((await me({ tenantId: third.data.tenantId, token: fresh3.accessToken })).mustChangePassword, false, '自己改过就好了，换上新凭证接着用')
  // 店主在员工页改自己的密码：不算重设（店主自己会掉线，所以用 B 店，改完重新登录）
  const ownerB = (await staffList(B)).find((x) => x.owner)
  const pb = newPassword()
  ok(await post(B, '/bar/staff/update', { userId: ownerB.userId, nickname: ownerB.nickname, mobile: '', password: pb }), '店主在员工页改自己的密码')
  const lb = await barLogin(B.username, pb)
  assert.equal(lb.code, 0, lb.msg)
  assert.equal(lb.data.mustChangePassword, false, '店主改自己的不用再改')
  // 店主也能用"我的"里的改密码；2026-12-01 起没被要求改的也回新凭证：这台换上接着用，原来那份作废
  const pb2 = newPassword()
  const ownerResp = ok(await pwd(session(lb), pb, pb2), '店主自己改密码')
  assert.ok(ownerResp.accessToken, '回一份新凭证')
  assert.equal((await get(session(lb), '/bar/shop/me')).code, 401, '原来那份作废了')
  assert.equal((await me({ tenantId: lb.data.tenantId, token: ownerResp.accessToken })).owner, true, '店主换上新凭证接着用')
  const lb2 = await barLogin(B.username, pb2)
  assert.equal(lb2.code, 0, lb2.msg)
  Object.assign(B, { password: pb2, token: lb2.data.accessToken })
  assert.equal((await me(B)).owner, true)
})

test('⑤ 底座的"导入账号"关掉了：店主、平台调都报不支持，账号数没变', async () => {
  const before = (await staffList(A)).length
  fail(await post(A, '/system/user/import', {}), ACCOUNT_IMPORT_OFF, '店主调导入')
  // 真传一个表格上去也一样：在解析表格之前就拦下
  const form = new FormData()
  form.append('file', new Blob(['username,nickname\nimported1,导入的'], { type: 'application/vnd.ms-excel' }), 'users.xls')
  form.append('updateSupport', 'true')
  const res = await fetch(BASE + '/system/user/import', { method: 'POST', headers: { Authorization: 'Bearer ' + A.token, 'tenant-id': String(A.tenantId) }, body: form })
  assert.equal((await res.json()).code, ACCOUNT_IMPORT_OFF, '传表格的导入')
  fail(await post(ctx.root, '/system/user/import', {}), ACCOUNT_IMPORT_OFF, '平台调导入')
  assert.equal((await staffList(A)).length, before, '账号数没变')
})

test('⑥ 名额满的时候，底座的启用接口也启用不了停用的人；停掉另一个之后能启用', async () => {
  // C 店接着 ③：上限 3 个，在职 3 个（店主、二号、底座建的），一号、三号停用
  const list = await staffList(C)
  const one = list.find((x) => x.nickname === '一号')
  const two = list.find((x) => x.nickname === '二号')
  assert.deepEqual([one.status, two.status], [1, 0])
  fail(await put(C, '/system/user/update-status', { id: one.userId, status: 0 }), STAFF_QUOTA_FULL, '底座的接口启用一号')
  assert.equal((await row(C, one.userId)).status, 1, '一号还是停用')
  ok(await put(C, '/system/user/update-status', { id: two.userId, status: 1 }), '底座的接口停用二号')
  ok(await put(C, '/system/user/update-status', { id: one.userId, status: 0 }), '这时能启用一号')
  assert.equal((await row(C, one.userId)).status, 0)
  const tokenOk = await login(C.tenantId, C.username, C.password).then(() => true, () => false)
  assert.ok(tokenOk, '店主照常能登')
})
