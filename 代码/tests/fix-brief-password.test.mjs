// 整改简报以后（用户 2026-12-01 定的小事 2）：自己主动改密码（没被要求），这个账号在别的手机、电脑上的登录全部掉线（连同续期凭证），
// 正在改的这台不掉：后端回一份新凭证给这台接着用（跟"被要求先改密码"那种一样）。原规矩第 163 条"不踢自己别的设备"作废。
// 店员、店主一样。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { randomBytes } from 'node:crypto'
import { call, createShops, addStaff, pwd } from './lib.mjs'

let ctx, A, B

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const newPassword = () => randomBytes(9).toString('base64url')
// 我们自己的登录接口（只填账号密码），原样回结果
const login = (username, password) => call('POST', '/bar/auth/login', { body: { username, password } })
const device = (r) => ({ tenantId: r.data.tenantId, token: r.data.accessToken, refreshToken: r.data.refreshToken })
const me = (who) => call('GET', '/bar/shop/me', { token: who.token, tenantId: who.tenantId })
const renew = (who) => call('POST', '/system/auth/refresh-token', { tenantId: who.tenantId, query: { refreshToken: who.refreshToken } })

before(async () => {
  ctx = await createShops(['A', 'B'], '改密码掉线测试')
  ;({ A, B } = ctx.shops)
})
after(async () => { await ctx.cleanup() })

test('① 店员自己想改密码：别的手机上的登录掉线（续期也续不了），这台换上新凭证接着用；新密码能登、旧的不能', async () => {
  const s = await addStaff(A, '小雨', {})
  // 先把店主建账号时给的临时密码改掉（那一次本来就踢），之后他就是"没被要求改"的了
  const p2 = newPassword()
  const first = ok(await pwd(s, s.password, p2), '改掉临时密码')
  const phone = { tenantId: s.tenantId, token: first.accessToken, refreshToken: first.refreshToken }
  assert.equal(ok(await me(phone), '我是谁').mustChangePassword, false, '不用再改了')
  // 另外两台设备也登上
  const pad = device(await login(s.username, p2))
  const pc = device(await login(s.username, p2))
  for (const d of [pad, pc]) assert.equal(ok(await me(d), '另一台设备').userId, s.id)
  // 手机上自己想改
  const p3 = newPassword()
  const r = ok(await pwd(phone, p2, p3), '自己想改密码')
  assert.ok(r.accessToken && r.refreshToken, '回一份新凭证给这台接着用')
  assert.equal(ok(await me({ tenantId: s.tenantId, token: r.accessToken }), '换上新凭证').userId, s.id, '正在改的这台不掉')
  assert.equal((await me(phone)).code, 401, '这台原来那份凭证作废了（界面上已经换成新的）')
  for (const d of [pad, pc]) {
    assert.equal((await me(d)).code, 401, '别的设备掉线了')
    assert.notEqual((await renew(d)).code, 0, '别的设备的续期凭证也续不了')
  }
  assert.equal((await login(s.username, p3)).code, 0, '新密码能登')
  assert.notEqual((await login(s.username, p2)).code, 0, '旧密码不能登')
})

test('② 店主自己改密码：一样，别的设备掉线，这台换上新凭证接着用', async () => {
  const pc = device(await login(B.username, B.password))
  const phone = device(await login(B.username, B.password))
  const p2 = newPassword()
  const r = ok(await pwd(phone, B.password, p2), '店主自己改密码')
  assert.ok(r.accessToken && r.refreshToken, '回一份新凭证')
  const now = { tenantId: B.tenantId, token: r.accessToken }
  assert.equal(ok(await me(now), '换上新凭证').owner, true, '正在改的这台不掉')
  for (const d of [pc, phone]) assert.equal((await me(d)).code, 401, '原来的登录都作废了')
  assert.equal((await me(B)).code, 401, '建店时登的那一份也作废了')
  Object.assign(B, { password: p2, token: r.accessToken })
})
