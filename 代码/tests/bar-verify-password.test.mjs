// 公用机切回店主视图二次验密接口测试（POST /bar/auth/verify-password）
// 覆盖：未登录拒绝、正确密码通过、错误密码拒绝、连错 5 次独立触发 15 分钟锁且不连累店主正常登录、跨店隔离
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops } from './lib.mjs'

let ctx, A, B

before(async () => {
  ctx = await createShops(['A', 'B'], '验密测试')
  ;({ A, B } = ctx.shops)
})
after(async () => { await ctx.cleanup() })

test('未登录调用 verify-password 返回未授权', async () => {
  const r = await call('POST', '/bar/auth/verify-password', { body: { password: A.password } })
  assert.notEqual(r.code, 0)
})

test('登录本人输入正确密码校验通过，错误密码失败', async () => {
  const ok = await call('POST', '/bar/auth/verify-password', {
    token: A.token,
    tenantId: A.tenantId,
    body: { password: A.password },
  })
  assert.equal(ok.code, 0, `正确密码验密失败: ${ok.code} ${ok.msg}`)
  assert.equal(ok.data, true)

  const bad = await call('POST', '/bar/auth/verify-password', {
    token: A.token,
    tenantId: A.tenantId,
    body: { password: 'wrong-' + A.password },
  })
  assert.notEqual(bad.code, 0)

  // 正确密码通过后应清零失败计数
  const okAgain = await call('POST', '/bar/auth/verify-password', {
    token: A.token,
    tenantId: A.tenantId,
    body: { password: A.password },
  })
  assert.equal(okAgain.code, 0)
  assert.equal(okAgain.data, true)
})

test('拿 A 店令牌冒充 B 店 tenantId 验密被拒绝', async () => {
  const cross = await call('POST', '/bar/auth/verify-password', {
    token: A.token,
    tenantId: B.tenantId,
    body: { password: B.password },
  })
  assert.notEqual(cross.code, 0)
})

test('连续 5 次输错触发独立 15 分钟保护锁，但绝不连累店主正常登录', async () => {
  for (let i = 0; i < 5; i++) {
    const r = await call('POST', '/bar/auth/verify-password', {
      token: B.token,
      tenantId: B.tenantId,
      body: { password: 'bad-try-' + i },
    })
    assert.notEqual(r.code, 0)
  }
  // 第 6 次即使输入正确密码也应处于锁定态
  const locked = await call('POST', '/bar/auth/verify-password', {
    token: B.token,
    tenantId: B.tenantId,
    body: { password: B.password },
  })
  assert.notEqual(locked.code, 0, '连错 5 次后应触发锁定')

  // 但店主在其他手机上正常登录 B 店不受公用机解锁锁的影响
  const loginOk = await call('POST', '/bar/auth/login', {
    body: { username: B.username, password: B.password },
  })
  assert.equal(loginOk.code, 0, `公用机解锁锁不应阻断正常登录: ${loginOk.code} ${loginOk.msg}`)
})
