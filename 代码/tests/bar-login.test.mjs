// 登录的测试：只填账号和密码就能登录到自己的店，而且不比原来的登录多漏任何东西。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { randomBytes } from 'node:crypto'
import { loadEnv, call, createShops, addPosition, sql } from './lib.mjs'

const env = loadEnv()
let ctx, A, B, C
const simpleLogin = (body) => call('POST', '/bar/auth/login', { body })

before(async () => {
  ctx = await createShops(['A', 'B', 'C'], '登录测试')
  ;({ A, B, C } = ctx.shops)
})
after(async () => { await ctx.cleanup() })

test('店主只填账号和密码就能登录，登到的是自己的店', async () => {
  const r = await simpleLogin({ username: A.username, password: A.password })
  assert.equal(r.code, 0, `登录失败：${r.code} ${r.msg}`)
  assert.equal(r.data.tenantId, A.tenantId)
  assert.equal(r.data.platform, false)
  assert.equal(r.data.mustChangePassword, false, '店主登录不用先改密码')
  const me = await call('GET', '/bar/shop/me', { token: r.data.accessToken, tenantId: r.data.tenantId })
  assert.equal(me.code, 0)
  assert.equal(me.data.shopName, A.name)
  assert.equal(me.data.owner, true)
  assert.equal(me.data.platform, false)
  assert.equal(me.data.readOnly, false)
  assert.equal(me.data.mustChangePassword, false)
})

test('密码不对登不上；账号不存在和密码不对，报的是同一个错', async () => {
  const wrong = await simpleLogin({ username: A.username, password: 'x' + A.password })
  const nobody = await simpleLogin({ username: 'nobody' + randomBytes(4).toString('hex'), password: A.password })
  assert.notEqual(wrong.code, 0)
  assert.notEqual(nobody.code, 0)
  assert.equal(nobody.code, wrong.code, '不应该让人试得出某个账号存不存在')
  assert.equal(nobody.msg, wrong.msg)
  assert.notEqual((await simpleLogin({ username: A.username, password: '' })).code, 0)
  assert.notEqual((await simpleLogin({ username: '', password: A.password })).code, 0)
})

test('拿 A 店的密码登不上 B 店的账号', async () => {
  assert.notEqual((await simpleLogin({ username: B.username, password: A.password })).code, 0)
})

test('平台管理员登录后被认出是平台', async () => {
  const r = await simpleLogin({ username: env.BARPOS_ADMIN_USER, password: env.BARPOS_ADMIN_PASSWORD })
  assert.equal(r.code, 0, `平台登录失败：${r.code} ${r.msg}`)
  assert.equal(r.data.platform, true)
})

test('这样登录拿到的凭证，照样碰不到别家店', async () => {
  const r = await simpleLogin({ username: A.username, password: A.password })
  const steal = await call('GET', '/bar/category/list', { token: r.data.accessToken, tenantId: B.tenantId })
  assert.notEqual(steal.code, 0, '拿 A 店的凭证、冒充 B 店的店铺编号，应该被拒绝')
})

test('同一个账号名在两家店都有（以前留下来的）：不填店铺名登不上，填了登到对的那家', async () => {
  const username = 'same' + randomBytes(3).toString('hex')
  const passA = randomBytes(9).toString('base64url')
  const passB = randomBytes(9).toString('base64url')
  // 员工页建账号（"店铺"套餐里没有底座的建账号权限，小事 8 起不走底座的接口）
  const user = async (shop, name, password) => {
    const positionId = await addPosition(shop, '同名' + randomBytes(3).toString('hex'))
    return call('POST', '/bar/staff/create', { ...shop, body: { nickname: '同名店员', username: name, password, mobile: '', positionId } })
  }
  const a0 = await user(A, username, passA)
  assert.equal(a0.code, 0, `A 店建账号失败：${a0.msg}`)
  // 现在账号名在所有店里都不能重名，建不出同名账号了
  assert.equal((await user(B, username, passB)).code, 1100007007, 'B 店再建同名账号应该报"账号名已经有人用了"')
  // 模拟以前留下来的同名账号：B 店先建一个别的名字，再直接在库里把账号名改成跟 A 店的一样
  const b0 = await user(B, 'other' + randomBytes(3).toString('hex'), passB)
  assert.equal(b0.code, 0, `B 店建账号失败：${b0.msg}`)
  const changed = sql(`update system_users set username = '${username}' where id = ${Number(b0.data)} and tenant_id = ${Number(B.tenantId)}; select row_count();`)
  assert.equal(changed[0], '1', '库里改账号名应该正好改到一行')
  const plain = await simpleLogin({ username, password: passA })
  assert.notEqual(plain.code, 0, '同名账号不填店铺名应该登不上')
  const a = await simpleLogin({ username, password: passA, shopName: A.name })
  assert.equal(a.code, 0, `填了店铺名应该能登上：${a.msg}`)
  assert.equal(a.data.tenantId, A.tenantId)
  const cross = await simpleLogin({ username, password: passA, shopName: B.name })
  assert.notEqual(cross.code, 0, 'A 店的密码不应该登上 B 店的同名账号')
  const b = await simpleLogin({ username, password: passB, shopName: B.name })
  assert.equal(b.data.tenantId, B.tenantId)
})

test('被停用的店登不上', async () => {
  const off = await call('PUT', '/system/tenant/update', {
    ...ctx.root,
    body: { id: C.tenantId, name: C.name, contactName: '自动测试', status: 1, packageId: C.packageId, expireTime: Date.now() + 7 * 24 * 3600 * 1000, accountCount: 10 }
  })
  assert.equal(off.code, 0, `停用店铺失败：${off.msg}`)
  const r = await simpleLogin({ username: C.username, password: C.password })
  assert.notEqual(r.code, 0, '被停用的店不应该还能登录')
})
