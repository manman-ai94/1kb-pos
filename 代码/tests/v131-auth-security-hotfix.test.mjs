// v1.3.1 安全热修回归测试（Opus 5.5 评估 P0-3 + P1-1）：
//   1) P1-1a 员工入职审批不再使用可猜测的「手机号前 6 位」，改为 8 位 SecureRandom 强随机初密并一次性回传 initPassword
//   2) P1-1b 后端全局守卫 BarMustChangePwdGuard 硬拦截 must_change_pwd=1 会话访问一切业务读写接口（含 create / create-v2 / apply-approve / reset-password / sms-login 首登），
//      仅放行改密(/bar/auth/password)、查身份(/bar/shop/me)、刷新与登出，并防路径穿越；改密完成后立刻恢复全部业务访问
//   3) 平台管理员与店主不受 bar_staff.must_change_pwd 误拦
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { randomBytes } from 'node:crypto'
import { call, createShops, barLogin, pwd, addStaff, setModules } from './lib.mjs'

const PASSWORD_MUST_CHANGE = 1100007036
const PERM_DENIED = 1100007000
const SMS_SCENE_INVALID = 1100051011

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, code, what) => {
  if (code != null) assert.equal(r.code, code, `${what}期望错误码 ${code}，实得 ${r.code} ${r.msg}`)
  else assert.notEqual(r.code, 0, `${what}应当失败但返回了成功`)
}
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const pubPost = (path, body, ip) => call('POST', path, { body, headers: ip ? { 'X-Real-IP': ip } : undefined })

const rand7 = String(Math.floor(1000000 + Math.random() * 8999999))
const PHONE_APPLY = '139' + rand7 + '1'
const PHONE_SMS_FIRST = '139' + rand7 + '2'
const PHONE_V2 = '139' + rand7 + '3'

let ctx, A, shopCodeA, deptA, posWaiterA, posMgrA, areaA, tableA

before(async () => {
  ctx = await createShops(['A'], 'v131安全热修')
  ;({ A } = ctx.shops)
  const fullA = ok(await get(A, '/bar/shop-setting/full'), '读门店设置')
  shopCodeA = fullA.profile.shopCode
  const depts = ok(await get(A, '/bar/dept/list'), '读部门')
  deptA = depts[0].id
  const positions = ok(await get(A, '/bar/staff/position-list'), '读职位')
  posWaiterA = positions.find((p) => p.name === '服务员').id
  posMgrA = positions.find((p) => p.name === '店长').id
  areaA = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区')
  const tIds = ok(await post(A, '/bar/table/batch-create', { areaId: areaA, prefix: 'S', start: 1, count: 2, seats: 4 }), '建桌')
  tableA = tIds[0]
})

after(async () => {
  await ctx?.cleanup()
})

async function assertBlockedUntilPwdChanged(sess, label) {
  // 白名单必须放行：/bar/shop/me 返回 mustChangePassword=true
  const meInfo = ok(await get(sess, '/bar/shop/me'), `${label} /bar/shop/me 白名单放行`)
  assert.equal(meInfo.mustChangePassword, true, `${label} mustChangePassword 必须为 true`)

  // 业务读写接口与二次验密接口全部硬拦截 PASSWORD_MUST_CHANGE
  fail(await get(sess, '/bar/order/open-list'), PASSWORD_MUST_CHANGE, `${label} 拦截开台列表`)
  fail(await get(sess, '/bar/table/list'), PASSWORD_MUST_CHANGE, `${label} 拦截桌台列表`)
  fail(await post(sess, '/bar/order/open', { tableId: tableA, guests: 2 }), PASSWORD_MUST_CHANGE, `${label} 拦截开台写操作`)
  fail(await get(sess, '/bar/staff/list'), PASSWORD_MUST_CHANGE, `${label} 拦截员工列表`)
  fail(await post(sess, '/bar/auth/verify-password', { password: 'AnyPassword1' }), PASSWORD_MUST_CHANGE, `${label} 拦截二次验密`)
  // L3 P1-1 回归：/bar/onboarding/ 下仅放行 sms-send 与 register，AI 导酒单/导桌台必须被硬拦截
  fail(await post(sess, '/bar/onboarding/tables-preview', { text: 'A1 A2' }), PASSWORD_MUST_CHANGE, `${label} 拦截 onboarding 导桌台`)
  fail(await post(sess, '/bar/onboarding/menu-confirm', { items: [] }), PASSWORD_MUST_CHANGE, `${label} 拦截 onboarding 导酒单`)
}

test('1) P1-1a+b：入职审批改为 8 位强随机初密（拒手机号前 6 位），首登改密前后端硬拦截业务接口，改密后立即恢复', async () => {
  const ip = `198.51.100.${Math.floor(20 + Math.random() * 60)}`
  const sms = ok(await pubPost('/bar/auth/staff-register-sms', { phone: PHONE_APPLY }, ip), '发注册码')
  const applyId = ok(await pubPost('/bar/auth/staff-register', {
    shopCode: shopCodeA, nickname: '审批新人甲', mobile: PHONE_APPLY, smsCode: sms.mockCode,
    deptId: deptA, positionId: posMgrA,
  }, ip), '提交入职申请')

  const approved = ok(await post(A, '/bar/staff/apply/approve', { id: applyId }), '老板审批通过')
  assert.match(approved.initPassword, /^[a-km-zA-HJ-NP-Z2-9]{8}$/, '审批初始密码必须为 8 位安全随机字符')
  assert.notEqual(approved.initPassword, PHONE_APPLY.slice(0, 6), '严禁再用手机号前 6 位作为初始密码')

  // 用手机号前 6 位登录必须失败
  const guessRes = await pubPost('/bar/auth/login', { username: PHONE_APPLY, password: PHONE_APPLY.slice(0, 6) }, ip)
  assert.notEqual(guessRes.code, 0, '手机号前 6 位严禁可登录')

  // 用随机初密登录成功但必须先改密，期间所有业务接口后端硬拦截
  const lg = ok(await pubPost('/bar/auth/login', { username: PHONE_APPLY, password: approved.initPassword }, ip), '随机初密登录')
  assert.equal(lg.mustChangePassword, true)
  const pendingSess = { tenantId: lg.tenantId, token: lg.accessToken }
  await assertBlockedUntilPwdChanged(pendingSess, '入职审批初密')

  // 刷新凭证允许放行，但刷新出的新凭证在改密前仍被硬拦截
  const ref = ok(await call('POST', '/system/auth/refresh-token', {
    tenantId: lg.tenantId, query: { refreshToken: lg.refreshToken },
  }), '强制改密期允许刷新令牌')
  fail(await get({ tenantId: lg.tenantId, token: ref.accessToken }, '/bar/order/open-list'), PASSWORD_MUST_CHANGE, '刷新后的令牌改密前依然硬拦截')

  // 完成首次改密后，换发的新令牌立刻恢复业务访问
  const newPwd = 'SafePwd_' + randomBytes(3).toString('hex')
  const changed = ok(await pwd({ tenantId: lg.tenantId, token: ref.accessToken }, approved.initPassword, newPwd), '完成首次改密')
  const activeSess = { tenantId: lg.tenantId, token: changed.accessToken }
  assert.equal(ok(await get(activeSess, '/bar/shop/me'), '改密后me').mustChangePassword, false)
  ok(await get(activeSess, '/bar/order/open-list'), '改密后恢复读取开台列表')
  ok(await get(activeSess, '/bar/table/list'), '改密后恢复读取桌台列表')
  ok(await get(activeSess, '/bar/staff/list'), '改密后恢复店长员工管理')
})

test('2) P1-1b：短信首登(免旧密首设) / create-v2 / reset-password 均受后端强制改密守卫硬拦截', async () => {
  const ip = `198.51.100.${Math.floor(90 + Math.random() * 60)}`
  // 2a) 入职审批后直接走 sms-login 首登（mustChangePassword=true, canSetPwdWithoutOld=true）
  const sms = ok(await pubPost('/bar/auth/staff-register-sms', { phone: PHONE_SMS_FIRST }, ip), '发注册码2')
  const applyId = ok(await pubPost('/bar/auth/staff-register', {
    shopCode: shopCodeA, nickname: '短信首登新人', mobile: PHONE_SMS_FIRST, smsCode: sms.mockCode,
    deptId: deptA, positionId: posWaiterA,
  }, ip), '提交申请2')
  ok(await post(A, '/bar/staff/apply/approve', { id: applyId }), '审批通过2')

  const lgSms = ok(await pubPost('/bar/auth/sms-login-send', { phone: PHONE_SMS_FIRST }, ip), '发短信登录码')
  const lg = ok(await pubPost('/bar/auth/sms-login', { phone: PHONE_SMS_FIRST, code: lgSms.mockCode }, ip), '短信首登')
  assert.equal(lg.mustChangePassword, true)
  assert.equal(lg.canSetPwdWithoutOld, true)
  const smsSess = { tenantId: lg.tenantId, token: lg.accessToken }
  await assertBlockedUntilPwdChanged(smsSess, '短信首登未改密')

  // 免旧密首次设密（白名单 /bar/auth/password 放行）
  const setRes = ok(await call('POST', '/bar/auth/password', {
    tenantId: lg.tenantId, token: lg.accessToken, body: { newPassword: 'SmsFirstPwd9' },
  }), '短信首登免旧密设密')
  ok(await get({ tenantId: lg.tenantId, token: setRes.accessToken }, '/bar/order/open-list'), '免旧密设密后恢复业务访问')

  // 2b) create-v2 建员工 + reset-password 重置密码后同样触发后端硬拦截
  const v2 = ok(await post(A, '/bar/staff/create-v2', {
    nickname: 'V2新建员工', mobile: PHONE_V2, positionId: posWaiterA, deptId: deptA,
  }), 'create-v2 建员工')
  assert.match(v2.initPassword, /^[a-km-zA-HJ-NP-Z2-9]{8}$/)
  const v2Lg = await barLogin(v2.username, v2.initPassword)
  await assertBlockedUntilPwdChanged(v2Lg, 'create-v2 未改密')

  const v2Changed = ok(await pwd(v2Lg, v2.initPassword, 'V2ChangedPwd9'), 'V2 改密')
  const v2Active = { tenantId: v2Lg.tenantId, token: v2Changed.accessToken }
  ok(await get(v2Active, '/bar/order/open-list'), 'V2 改密后恢复')

  // 老板重置密码 → 下次登录再次受后端硬拦截
  const resetTemp = ok(await post(A, '/bar/staff/reset-password', { userId: v2.userId }), '老板重置密码')
  const resetLg = await barLogin(v2.username, resetTemp)
  await assertBlockedUntilPwdChanged(resetLg, 'reset-password 后未改密')
  const resetChanged = ok(await pwd(resetLg, resetTemp, 'V2ResetDone9'), '重置后改密')
  ok(await get({ tenantId: resetLg.tenantId, token: resetChanged.accessToken }, '/bar/order/open-list'), '重置改密后恢复')

  // 2c) 店主与平台管理员永远不受误拦
  ok(await get(A, '/bar/order/open-list'), '店主正常访问')
  ok(await get(ctx.root, '/bar/pay/platform/security-check'), '平台管理员正常访问')
})

test('3) L3 P1-4 回归：/bar/member/sms-send 与 sms-verify 严格锁死 member_pay/wine_take 场景且无条件校验权限', async () => {
  await setModules(ctx.root, A, ['member', 'wine'])
  const noCash = await addStaff(A, '无收银权员工', { canCash: false })

  // 严禁借 /bar/member/sms-send 触发公开认证场景（sms_login / login_unlock / staff_register / agent_login / shop_register）
  for (const badScene of ['sms_login', 'login_unlock', 'staff_register', 'agent_login', 'shop_register']) {
    fail(await post(A, '/bar/member/sms-send', { phone: '13800138999', scene: badScene }), SMS_SCENE_INVALID, `sms-send 拦截非法场景 ${badScene}`)
    fail(await post(A, '/bar/member/sms-verify', { phone: '13800138999', scene: badScene, code: '123456' }), SMS_SCENE_INVALID, `sms-verify 拦截非法场景 ${badScene}`)
  }

  // 无收银权员工直传 phone 也不得调 member_pay 发码
  fail(await post(noCash, '/bar/member/sms-send', { phone: '13800138999', scene: 'member_pay' }), PERM_DENIED, '无收银权员工禁止直传phone发会员验证码')
  fail(await post(noCash, '/bar/member/sms-verify', { phone: '13800138999', scene: 'member_pay', code: '123456' }), PERM_DENIED, '无收银权员工禁止验会员验证码')

  // 店主合法发 member_pay 与 wine_take 照常通过
  const mOk = ok(await post(A, '/bar/member/sms-send', { phone: '13800138999', scene: 'member_pay' }), '店主合法发member_pay码')
  assert.match(mOk.mockCode, /^\d{6}$/)
  const wOk = ok(await post(A, '/bar/member/sms-send', { phone: '13800138999', scene: 'wine_take' }), '店主合法发wine_take码')
  assert.match(wOk.mockCode, /^\d{6}$/)
})
