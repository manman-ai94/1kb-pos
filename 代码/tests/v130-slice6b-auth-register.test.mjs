// v1.3.0 Slice 6B · 登录页改版 + 员工自主注册 + 员工审批（#16/#17/#18）E2E 测试
// 覆盖：
//   1) 门店企业号随机生成 + 公开 shop-lookup 脱敏校验 + 高频错码 IP 防枚举限流
//   2) 员工自主注册完整闭环：发码 → 提交 → 待审防重 → 修改 4 项 → 拒绝 → 已拒绝恢复 → 审批通过
//      → 8位随机初始密码登录 mustChangePassword=true → 改密后清除强制改密 + 同店在职/停用手机号防重
//   3) 跨店兼职方案 A（全局 username 唯一、B 店自动 shopCode_mobile）+ 多店登录三路闭环：
//      - 账号密码：错误密码绝不泄露多店列表（防枚举），同密码命中多店返回脱敏 shops，带 shopCode 精准进店
//      - 手机验证码 sms-login：多店返回一次性 pickToken，消费即毁防重放
//      - 微信一键手机号 wx-phone-login：未配置真密钥返回明确提示码；local 沙盒 mock_phone 走通多店 pickToken 闭环
//   4) unlockBySms 跨租户防解锁加固：多店未指定 shopCode/tenantId 拦截 + A 店店主不能解锁 B 店账号
//   5) 店长防提权审批（职位越权 / 部门越权）+ 员工名额上限拦截回滚 + 双店租户硬隔离
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, barLogin, activateSession } from './lib.mjs'

const ACCOUNT_IN_MULTIPLE_SHOPS = 1100010000
const POSITION_ABOVE_ME = 1100007015
const STAFF_QUOTA_FULL = 1100007018
const SMS_CODE_INVALID = 1100048002
const AUTH_LOGIN_LOCKED = 1100051010
const SHOP_CODE_INVALID = 1100059060
const AUTH_SHOP_LOOKUP_LOCKED = 1100059061
const AUTH_MOBILE_NOT_FOUND = 1100059062
const WX_PHONE_LOGIN_NOT_CONFIGURED = 1100059063
const AUTH_PICK_TOKEN_INVALID = 1100059065
const STAFF_APPLY_NOT_EXISTS = 1100059066
const STAFF_APPLY_MOBILE_EXISTS = 1100059068
const STAFF_APPLY_ALREADY_PENDING = 1100059069
const PERM_DENIED = 1100007000

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, code, what) => {
  if (code != null) assert.equal(r.code, code, `${what}期望错误码 ${code}，实得 ${r.code} ${r.msg}`)
  else assert.notEqual(r.code, 0, `${what}应当失败但返回了成功`)
}
const post = (who, path, body, headers) => call('POST', path, { ...who, body, headers })
const get = (who, path, query, headers) => call('GET', path, { ...who, query, headers })
const pubPost = (path, body, ip) => call('POST', path, { body, headers: ip ? { 'X-Real-IP': ip } : undefined })
const pubGet = (path, query, ip) => call('GET', path, { query, headers: ip ? { 'X-Real-IP': ip } : undefined })

const randSuffix = String(Math.floor(1000000 + Math.random() * 8999999))
const PHONE_STAFF_1 = '139' + randSuffix + '1'
const PHONE_STAFF_2 = '139' + randSuffix + '2'
const PHONE_STAFF_3 = '139' + randSuffix + '3'
const PHONE_OWNER_A = '138' + randSuffix + '4'
const PHONE_OWNER_B = '138' + randSuffix + '5'
const PHONE_MGR_A = '137' + randSuffix + '6'

let ctx, A, B
let shopCodeA, shopCodeB
let deptA1, deptA2, posWaiterA, posMgrA, posHighA
let deptB1, posWaiterB
let mgrA

before(async () => {
  ctx = await createShops(['A', 'B'], 'Slice6B鉴权注册测试')
  ;({ A, B } = ctx.shops)

  // 更新两家店主的手机号用于 unlockBySms 跨租户测试
  const listA0 = ok(await get(A, '/bar/staff/list'), 'A员工列表')
  const ownerA = listA0.find((u) => u.owner)
  ok(await post(A, '/bar/staff/update', { userId: ownerA.userId, nickname: 'A店老板', mobile: PHONE_OWNER_A }), '设A店主手机')
  const listB0 = ok(await get(B, '/bar/staff/list'), 'B员工列表')
  const ownerB = listB0.find((u) => u.owner)
  ok(await post(B, '/bar/staff/update', { userId: ownerB.userId, nickname: 'B店老板', mobile: PHONE_OWNER_B }), '设B店主手机')

  // 读取门店设置以自动生成唯一企业号
  const fullA = ok(await get(A, '/bar/shop-setting/full'), 'A门店设置')
  const fullB = ok(await get(B, '/bar/shop-setting/full'), 'B门店设置')
  shopCodeA = fullA.profile.shopCode
  shopCodeB = fullB.profile.shopCode

  // 初始化两店部门与职位
  const deptsA = ok(await get(A, '/bar/dept/list'), 'A部门列表')
  deptA1 = deptsA[0].id
  deptA2 = ok(await post(A, '/bar/dept/create', { name: '外场部', parentId: 0 }), '建A外场部')
  const posListA = ok(await get(A, '/bar/staff/position-list'), 'A职位列表')
  posWaiterA = posListA.find((p) => p.name === '服务员').id
  posMgrA = posListA.find((p) => p.name === '店长').id
  posHighA = ok(await post(A, '/bar/staff/position-create', {
    name: '财务总监', canVoid: true, canGift: true, giftLimited: false, discountFloor: 50,
    canRefund: true, canShift: true, canCash: true, canSeeSales: true, canSeeBooks: true,
    canPromo: true, canAdmin: true,
  }), '建A高权职位')

  // 建一个受限店长（无 canSeeBooks 且只可见 deptA2），用于验证防提权审批
  const mgrRes = ok(await post(A, '/bar/staff/create-v2', {
    nickname: 'A店受限店长', mobile: PHONE_MGR_A, password: 'MgrPassword1',
    positionId: posMgrA, deptId: deptA2, viewDeptIds: [deptA2],
  }), '建A受限店长')
  mgrA = await activateSession(await barLogin(mgrRes.username, 'MgrPassword1'), 'MgrPassword1', 'MgrPassword2')

  const deptsB = ok(await get(B, '/bar/dept/list'), 'B部门列表')
  deptB1 = deptsB[0].id
  const posListB = ok(await get(B, '/bar/staff/position-list'), 'B职位列表')
  posWaiterB = posListB.find((p) => p.name === '服务员').id
})

after(async () => {
  await ctx?.cleanup()
})

test('1) 企业号随机生成 + 公开 shop-lookup 脱敏 + 高频错码 IP 防枚举限流', async () => {
  assert.match(shopCodeA, /^[A-Z0-9]{6,16}$/, 'A企业号格式应为6-16位大写字母数字')
  assert.match(shopCodeB, /^[A-Z0-9]{6,16}$/, 'B企业号格式应为6-16位大写字母数字')
  assert.notEqual(shopCodeA, shopCodeB, '不同门店企业号不可重复')

  const ipGood = `198.51.100.${Math.floor(10 + Math.random() * 80)}`
  const res = ok(await pubGet('/bar/auth/shop-lookup', { shopCode: shopCodeA.toLowerCase() }, ipGood), '公开查A店')
  assert.equal(res.shopCode, shopCodeA)
  assert.ok(res.shopName && res.shopName.length > 0)
  assert.ok(res.depts.length >= 2)
  assert.ok(res.positions.length >= 3)
  // 严格脱敏：绝不泄露权限开关、额度或人数
  const p0 = res.positions[0]
  assert.deepEqual(Object.keys(p0).sort(), ['id', 'name'], '公开职位只能返回 id 和 name')
  const d0 = res.depts[0]
  assert.deepEqual(Object.keys(d0).sort(), ['id', 'name'], '公开部门只能返回 id 和 name')

  // 独立测试 IP 连续刷 10 次错码触发防枚举锁，第 11 次连合法码也被锁
  const ipAttacker = `203.0.113.${Math.floor(10 + Math.random() * 200)}`
  for (let i = 0; i < 10; i++) {
    fail(await pubGet('/bar/auth/shop-lookup', { shopCode: `BAD99${i}` }, ipAttacker), SHOP_CODE_INVALID, `第${i + 1}次错码`)
  }
  fail(await pubGet('/bar/auth/shop-lookup', { shopCode: shopCodeA }, ipAttacker), AUTH_SHOP_LOOKUP_LOCKED, '第11次触发IP防枚举锁')

  // 另一正常 IP 不受影响
  const resOther = ok(await pubGet('/bar/auth/shop-lookup', { shopCode: shopCodeA }, ipGood), '其他正常IP查店不受影响')
  assert.equal(resOther.shopCode, shopCodeA)
})

test('2) 员工自主注册 → 待审防重 → 修改 → 拒绝 → 恢复 → 审批通过 → 初始密码强改密 → 同店在职/停用防重', async () => {
  const ip = `198.51.100.${Math.floor(100 + Math.random() * 50)}`
  const sms1 = ok(await pubPost('/bar/auth/staff-register-sms', { phone: PHONE_STAFF_1 }, ip), '发注册短信')
  assert.match(sms1.mockCode, /^\d{6}$/, '体验/本机应返回6位模拟码')

  // 错码提交被拒
  fail(await pubPost('/bar/auth/staff-register', {
    shopCode: shopCodeA, nickname: '小王', mobile: PHONE_STAFF_1, smsCode: '000000',
    deptId: deptA1, positionId: posWaiterA,
  }, ip), SMS_CODE_INVALID, '错验证码拦截')

  // 正确验证码提交成功（带 local 模拟 wxCode 绑定 wx_openid）
  const applyId = ok(await pubPost('/bar/auth/staff-register', {
    shopCode: shopCodeA, nickname: '小王', mobile: PHONE_STAFF_1, smsCode: sms1.mockCode,
    deptId: deptA1, positionId: posWaiterA, wxCode: 'mock_openid:wx_u_' + randSuffix,
  }, ip), '提交员工注册')
  assert.ok(applyId > 0)

  // 待审期间同手机号重复注册被拒
  const smsDup = ok(await pubPost('/bar/auth/staff-register-sms', { phone: PHONE_STAFF_1 }, ip), '复发注册短信')
  fail(await pubPost('/bar/auth/staff-register', {
    shopCode: shopCodeA, nickname: '小王重复', mobile: PHONE_STAFF_1, smsCode: smsDup.mockCode,
    deptId: deptA1, positionId: posWaiterA,
  }, ip), STAFF_APPLY_ALREADY_PENDING, '待审手机号防重')

  // 老板看待审列表 + 红点角标
  const list1 = ok(await get(A, '/bar/staff/apply/list', { status: 0 }), '查A待审列表')
  assert.equal(list1.pendingCount, 1)
  const item1 = list1.list.find((x) => x.id === applyId)
  assert.ok(item1 && item1.hasWxBound === true)

  // 修改 4 项（姓名与部门）
  ok(await post(A, '/bar/staff/apply/update', {
    id: applyId, nickname: '王一鸣', mobile: PHONE_STAFF_1, deptId: deptA2, positionId: posWaiterA,
  }), '修改入职申请')

  // 拒绝 → 进已拒绝列表 → 恢复回待审批
  ok(await post(A, '/bar/staff/apply/reject', { id: applyId, rejectReason: '信息核对中' }), '拒绝申请')
  const listRej = ok(await get(A, '/bar/staff/apply/list', { status: 2 }), '查已拒绝列表')
  assert.equal(listRej.pendingCount, 0)
  assert.equal(listRej.rejectedCount, 1)
  assert.equal(listRej.list[0].rejectReason, '信息核对中')

  ok(await post(A, '/bar/staff/apply/restore', { id: applyId }), '恢复待审批')
  const listBack = ok(await get(A, '/bar/staff/apply/list', { status: 0 }), '恢复后查待审')
  assert.equal(listBack.pendingCount, 1)
  assert.equal(listBack.list[0].nickname, '王一鸣')

  // 老板审批通过（1.3.1 P1-1：返回 8 位强随机初始密码，严禁手机号前 6 位）
  const approved = ok(await post(A, '/bar/staff/apply/approve', { id: applyId }), '审批通过')
  assert.equal(approved.username, PHONE_STAFF_1, '首店 username 应直接使用手机号')
  assert.equal(approved.mobile, PHONE_STAFF_1)
  assert.ok(approved.userId > 0 && approved.staffNo)
  assert.match(approved.initPassword, /^[a-km-zA-HJ-NP-Z2-9]{8}$/, '审批应返回 8 位强随机初始密码')
  assert.notEqual(approved.initPassword, PHONE_STAFF_1.slice(0, 6))

  // 用随机初始密码登录成功且强制 mustChangePassword=true
  const initPwd = approved.initPassword
  const lg1 = ok(await pubPost('/bar/auth/login', { username: PHONE_STAFF_1, password: initPwd }, ip), '初始密码登录')
  assert.equal(lg1.tenantId, A.tenantId)
  assert.equal(lg1.mustChangePassword, true, '审批新员工首次登录必须强制改密')

  // 改密后 mustChangePassword 变 false
  const newPwd = 'BarNew1234'
  ok(await call('POST', '/bar/auth/password', {
    tenantId: lg1.tenantId, token: lg1.accessToken, body: { oldPassword: initPwd, newPassword: newPwd },
  }), '首次登录改密')
  const lg2 = ok(await pubPost('/bar/auth/login', { username: PHONE_STAFF_1, password: newPwd }, ip), '新密码再登')
  assert.equal(lg2.mustChangePassword, false)

  // 同门店在职手机号再次提交注册 → 被拒
  const smsInShop = ok(await pubPost('/bar/auth/staff-register-sms', { phone: PHONE_STAFF_1 }, ip), '在职号发码')
  fail(await pubPost('/bar/auth/staff-register', {
    shopCode: shopCodeA, nickname: '冒充在职', mobile: PHONE_STAFF_1, smsCode: smsInShop.mockCode,
    deptId: deptA1, positionId: posWaiterA,
  }, ip), STAFF_APPLY_MOBILE_EXISTS, '同店在职手机号防重')

  // 停用后再尝试用同手机号注册本店 → 依然被拒（同门店含停用唯一）
  ok(await post(A, '/bar/staff/status', { userId: approved.userId, status: 1 }), '停用员工')
  const smsDisabled = ok(await pubPost('/bar/auth/staff-register-sms', { phone: PHONE_STAFF_1 }, ip), '停用号发码')
  fail(await pubPost('/bar/auth/staff-register', {
    shopCode: shopCodeA, nickname: '冒充停用', mobile: PHONE_STAFF_1, smsCode: smsDisabled.mockCode,
    deptId: deptA1, positionId: posWaiterA,
  }, ip), STAFF_APPLY_MOBILE_EXISTS, '同店停用手机号防重')
  // 恢复启用供后续跨店兼职测试使用
  ok(await post(A, '/bar/staff/status', { userId: approved.userId, status: 0 }), '恢复启用员工')
})

test('3) 跨店兼职方案 A + 多店选店三路（密码防枚举 / sms-login pickToken 防重放 / wx-phone-login）', async () => {
  const ip = `198.51.100.${Math.floor(151 + Math.random() * 40)}`
  // 同一手机号 PHONE_STAFF_1 在 B 店注册并由 B 店老板审批通过
  const smsB = ok(await pubPost('/bar/auth/staff-register-sms', { phone: PHONE_STAFF_1 }, ip), 'B店发码')
  const applyB = ok(await pubPost('/bar/auth/staff-register', {
    shopCode: shopCodeB, nickname: '王一鸣兼职', mobile: PHONE_STAFF_1, smsCode: smsB.mockCode,
    deptId: deptB1, positionId: posWaiterB,
  }, ip), 'B店提交跨店兼职注册')
  const appB = ok(await post(B, '/bar/staff/apply/approve', { id: applyB }), 'B店审批通过')
  assert.equal(appB.username, `${shopCodeB.toLowerCase()}${PHONE_STAFF_1}`, '跨店兼职应按方案A生成纯字母数字 shopCode+mobile（无下划线）')
  assert.match(appB.username, /^[a-zA-Z0-9]{4,30}$/, '跨店username必须满足底座纯字母数字正则')

  // 3a) 防枚举：输入错误密码时绝不返回 ACCOUNT_IN_MULTIPLE_SHOPS 或泄露门店清单
  const badPwdRes = await pubPost('/bar/auth/login', { username: PHONE_STAFF_1, password: 'WrongPassword999' }, ip)
  assert.notEqual(badPwdRes.code, 0)
  assert.notEqual(badPwdRes.code, ACCOUNT_IN_MULTIPLE_SHOPS, '密码错误时严禁暴露多店列表')
  assert.equal(badPwdRes.data ?? null, null)

  // 当两店密码不同：不带门店输入 B 店随机初始密码应返回 ACCOUNT_IN_MULTIPLE_SHOPS 且只列密码匹配的 B 店（不泄露 A 店）
  assert.match(appB.initPassword, /^[a-km-zA-HJ-NP-Z2-9]{8}$/, 'B店审批应返回 8 位强随机初始密码')
  const initPwd = appB.initPassword
  const diffMulti = await pubPost('/bar/auth/login', { username: PHONE_STAFF_1, password: initPwd }, ip)
  fail(diffMulti, ACCOUNT_IN_MULTIPLE_SHOPS, '多店同号不同密码不选店应提示选店')
  assert.deepEqual(diffMulti.data.shops.map((s) => s.shopCode), [shopCodeB], '仅展示密码匹配的门店，不泄露未匹配店')

  // 带 shopCodeB 登录 B 店成功且 mustChangePassword=true
  const lgBOnly = ok(await pubPost('/bar/auth/login', { username: PHONE_STAFF_1, password: initPwd, shopCode: shopCodeB }, ip), '带B企业号登录B店')
  assert.equal(lgBOnly.tenantId, B.tenantId)
  assert.equal(lgBOnly.mustChangePassword, true)

  // 把 B 店密码改成与 A 店相同（BarNew1234）
  const samePwd = 'BarNew1234'
  ok(await call('POST', '/bar/auth/password', {
    tenantId: lgBOnly.tenantId, token: lgBOnly.accessToken, body: { oldPassword: initPwd, newPassword: samePwd },
  }), 'B店改同密码')

  // 此时两店密码相同：输 PHONE_STAFF_1 + samePwd 不带门店 → 返回 ACCOUNT_IN_MULTIPLE_SHOPS + 脱敏 shops
  const multiPwd = await pubPost('/bar/auth/login', { username: PHONE_STAFF_1, password: samePwd }, ip)
  fail(multiPwd, ACCOUNT_IN_MULTIPLE_SHOPS, '多店同密码需选店')
  assert.equal(multiPwd.data.shops.length, 2, '应返回两家匹配门店')
  const codes = multiPwd.data.shops.map((s) => s.shopCode).sort()
  assert.deepEqual(codes, [shopCodeA, shopCodeB].sort())

  // 带 shopCode 精准进入 A / B
  const lgPickA = ok(await pubPost('/bar/auth/login', { username: PHONE_STAFF_1, password: samePwd, shopCode: shopCodeA }, ip), '选A店登录')
  assert.equal(lgPickA.tenantId, A.tenantId)
  const lgPickB = ok(await pubPost('/bar/auth/login', { username: PHONE_STAFF_1, password: samePwd, shopCode: shopCodeB }, ip), '选B店登录')
  assert.equal(lgPickB.tenantId, B.tenantId)

  // 3b) 手机验证码登录 sms-login + 一次性 pickToken 选店 + 防重放
  const smsLg = ok(await pubPost('/bar/auth/sms-login-send', { phone: PHONE_STAFF_1 }, ip), '发登录验证码')
  const multiSms = await pubPost('/bar/auth/sms-login', { phone: PHONE_STAFF_1, code: smsLg.mockCode }, ip)
  fail(multiSms, ACCOUNT_IN_MULTIPLE_SHOPS, '验证码登录多店需选店')
  assert.ok(multiSms.data.pickToken && multiSms.data.shops.length === 2)

  // 用 pickToken 选 B 店一步登录
  const smsPickB = ok(await pubPost('/bar/auth/sms-login', { pickToken: multiSms.data.pickToken, shopCode: shopCodeB }, ip), '凭pickToken进B店')
  assert.equal(smsPickB.tenantId, B.tenantId)
  // 同一 pickToken 重放 → 必须被拒绝
  fail(await pubPost('/bar/auth/sms-login', { pickToken: multiSms.data.pickToken, shopCode: shopCodeA }, ip), AUTH_PICK_TOKEN_INVALID, 'pickToken重放必拦')

  // 未注册手机号走 sms-login → 报 AUTH_MOBILE_NOT_FOUND
  const smsGhost = ok(await pubPost('/bar/auth/sms-login-send', { phone: '13600009999' }, ip), '未注册号发码')
  fail(await pubPost('/bar/auth/sms-login', { phone: '13600009999', code: smsGhost.mockCode }, ip), AUTH_MOBILE_NOT_FOUND, '未注册号拦截')

  // 3c) 微信一键手机号登录：真实未配置时返明确业务码，local 沙盒 mock_phone 走通完整协议
  fail(await pubPost('/bar/auth/wx-phone-login', { phoneCode: 'real_wx_code_without_secret' }, ip), WX_PHONE_LOGIN_NOT_CONFIGURED, '未配微信密钥明确提示')
  const multiWx = await pubPost('/bar/auth/wx-phone-login', { phoneCode: 'mock_phone:' + PHONE_STAFF_1 }, ip)
  fail(multiWx, ACCOUNT_IN_MULTIPLE_SHOPS, '微信登录多店需选店')
  assert.ok(multiWx.data.pickToken && multiWx.data.shops.length === 2)
  const wxPickA = ok(await pubPost('/bar/auth/wx-phone-login', { pickToken: multiWx.data.pickToken, shopCode: shopCodeA }, ip), '微信pickToken进A店')
  assert.equal(wxPickA.tenantId, A.tenantId)
})

test('4) unlockBySms 跨租户防解锁加固（多店未选店拦截 + A 店店主不能替 B 店解锁）', async () => {
  const ip = `198.51.100.${Math.floor(195 + Math.random() * 50)}`
  // 故意连错 5 次触发 PHONE_STAFF_1 登录锁
  for (let i = 0; i < 5; i++) {
    await pubPost('/bar/auth/login', { username: PHONE_STAFF_1, password: 'BadLockPassword' }, ip)
  }
  fail(await pubPost('/bar/auth/login', { username: PHONE_STAFF_1, password: 'BarNew1234', shopCode: shopCodeA }, ip), AUTH_LOGIN_LOCKED, '第6次确认已触发登录锁')

  // A 店店主不带 shopCode/tenantId 尝试解锁多店账号 → 必须拦截 ACCOUNT_IN_MULTIPLE_SHOPS
  const u1 = ok(await pubPost('/bar/auth/unlock-sms-send', { phone: PHONE_OWNER_A }, ip), 'A店主发解锁码1')
  fail(await pubPost('/bar/auth/unlock-by-sms', { username: PHONE_STAFF_1, phone: PHONE_OWNER_A, code: u1.mockCode }, ip), ACCOUNT_IN_MULTIPLE_SHOPS, '多店未指定shopCode禁止解锁')

  // A 店店主指定 B 店 shopCode 企图越权解锁 → 必须拦截 SMS_CODE_INVALID
  const u2 = ok(await pubPost('/bar/auth/unlock-sms-send', { phone: PHONE_OWNER_A }, ip), 'A店主发解锁码2')
  fail(await pubPost('/bar/auth/unlock-by-sms', { username: PHONE_STAFF_1, phone: PHONE_OWNER_A, code: u2.mockCode, shopCode: shopCodeB }, ip), SMS_CODE_INVALID, 'A店主不得解锁B店账号')

  // A 店店主指定 A 店 shopCode → 合法解锁 A 店，但绝不能同步解锁 B 店（租户级锁隔离）
  const u3 = ok(await pubPost('/bar/auth/unlock-sms-send', { phone: PHONE_OWNER_A }, ip), 'A店主发解锁码3')
  ok(await pubPost('/bar/auth/unlock-by-sms', { username: PHONE_STAFF_1, phone: PHONE_OWNER_A, code: u3.mockCode, shopCode: shopCodeA }, ip), 'A店主指定A店合法解锁')

  // 非法 shopCode 必须直拒 SHOP_CODE_INVALID，不可静默退化
  const uBad = ok(await pubPost('/bar/auth/unlock-sms-send', { phone: PHONE_OWNER_A }, ip), 'A店主发解锁码4')
  fail(await pubPost('/bar/auth/unlock-by-sms', { username: PHONE_STAFF_1, phone: PHONE_OWNER_A, code: uBad.mockCode, shopCode: 'ZZZ999' }, ip), SHOP_CODE_INVALID, '非法shopCode不可退化全表')

  // 无关手机号不得通过 unlock-by-sms 探测多店状态（必须报 SMS_CODE_INVALID 而非 ACCOUNT_IN_MULTIPLE_SHOPS）
  const strangerPhone = '136' + randSuffix + '9'
  const uStr = ok(await pubPost('/bar/auth/unlock-sms-send', { phone: strangerPhone }, ip), '无关号发解锁码')
  fail(await pubPost('/bar/auth/unlock-by-sms', { username: PHONE_STAFF_1, phone: strangerPhone, code: uStr.mockCode }, ip), SMS_CODE_INVALID, '无关手机号不得探测多店')

  // 解锁 A 店后 A 店立即可登录，而 B 店仍保持锁定（验证跨租户锁隔离）
  const relogin = ok(await pubPost('/bar/auth/login', { username: PHONE_STAFF_1, password: 'BarNew1234', shopCode: shopCodeA }, ip), '解锁A后重新登录A店')
  assert.equal(relogin.tenantId, A.tenantId)
  fail(await pubPost('/bar/auth/login', { username: PHONE_STAFF_1, password: 'BarNew1234', shopCode: shopCodeB }, ip), AUTH_LOGIN_LOCKED, 'A店解锁绝不得同步解除B店锁')
  // B 店店主自己解锁 B 店
  const uB = ok(await pubPost('/bar/auth/unlock-sms-send', { phone: PHONE_OWNER_B }, ip), 'B店主发解锁码')
  ok(await pubPost('/bar/auth/unlock-by-sms', { username: PHONE_STAFF_1, phone: PHONE_OWNER_B, code: uB.mockCode, shopCode: shopCodeB }, ip), 'B店主解锁B店')
})

test('5) 店长防提权审批 + 员工名额上限原子回滚 + 双店租户硬隔离', async () => {
  const ip = `198.51.100.${Math.floor(245)}`
  // 员工 2 申请 A 店高权「财务总监」职位、部门 deptA1（受限店长既无 canSeeBooks，又无 deptA1 可见权）
  const sms2 = ok(await pubPost('/bar/auth/staff-register-sms', { phone: PHONE_STAFF_2 }, ip), '员工2发码')
  const apply2 = ok(await pubPost('/bar/auth/staff-register', {
    shopCode: shopCodeA, nickname: '高权申请者', mobile: PHONE_STAFF_2, smsCode: sms2.mockCode,
    deptId: deptA1, positionId: posHighA,
  }, ip), '员工2申请高权职位')

  // 受限店长尝试直接审批 / 修改 / 拒绝 → 全拦截 POSITION_ABOVE_ME
  fail(await post(mgrA, '/bar/staff/apply/approve', { id: apply2 }), POSITION_ABOVE_ME, '受限店长不得越权审批高权职位')
  fail(await post(mgrA, '/bar/staff/apply/update', {
    id: apply2, nickname: '改名', mobile: PHONE_STAFF_2, deptId: deptA2, positionId: posWaiterA,
  }), POSITION_ABOVE_ME, '受限店长不得修改原职位比自己高的申请')
  fail(await post(mgrA, '/bar/staff/apply/reject', { id: apply2, rejectReason: '越权拒' }), POSITION_ABOVE_ME, '受限店长不得越权拒绝高权申请')

  // 老板把申请降级到服务员+deptA1 后，受限店长（仅可见 deptA2）仍不得审批 deptA1 员工（部门防越权）
  ok(await post(A, '/bar/staff/apply/update', {
    id: apply2, nickname: '外部门申请者', mobile: PHONE_STAFF_2, deptId: deptA1, positionId: posWaiterA,
  }), '老板改职位为服务员但保留deptA1')
  fail(await post(mgrA, '/bar/staff/apply/approve', { id: apply2 }), PERM_DENIED, '受限店长不得审批可见部门外员工')

  // 双店租户硬隔离：B 店看不到 A 店申请，且改/批/拒/恢复全部报 STAFF_APPLY_NOT_EXISTS
  const bApplies = ok(await get(B, '/bar/staff/apply/list', { status: 0 }), 'B店待审列表')
  assert.equal(bApplies.list.some((x) => x.id === apply2), false, 'B店绝不可见A店申请')
  fail(await post(B, '/bar/staff/apply/approve', { id: apply2 }), STAFF_APPLY_NOT_EXISTS, 'B店跨店审批拦截')
  fail(await post(B, '/bar/staff/apply/reject', { id: apply2 }), STAFF_APPLY_NOT_EXISTS, 'B店跨店拒绝拦截')
  fail(await post(B, '/bar/staff/apply/update', {
    id: apply2, nickname: '跨店改', mobile: PHONE_STAFF_2, deptId: deptB1, positionId: posWaiterB,
  }), STAFF_APPLY_NOT_EXISTS, 'B店跨店修改拦截')

  // 名额上限测试：把 A 店在职名额收紧为当前在职人数，再审批 apply2 必须报 STAFF_QUOTA_FULL 且申请保持待审态
  const curStaffA = ok(await get(A, '/bar/staff/list'), 'A员工列表')
  const enabledCnt = curStaffA.filter((u) => u.status === 0).length
  const tenantA = ok(await call('GET', '/system/tenant/get', { ...ctx.root, query: { id: A.tenantId } }), '读A租户')
  ok(await call('PUT', '/system/tenant/update', {
    ...ctx.root,
    body: { ...tenantA, accountCount: enabledCnt },
  }), '收紧A店名额至满额')
  fail(await post(A, '/bar/staff/apply/approve', { id: apply2 }), STAFF_QUOTA_FULL, '满额时审批必须拦截')

  // 确认事务原子回滚：apply2 仍在待审列表中且未产生多余账号
  const afterQuota = ok(await get(A, '/bar/staff/apply/list', { status: 0 }), '满额后查待审')
  assert.ok(afterQuota.list.some((x) => x.id === apply2), '满额失败后申请应保持待审')

  // 放宽名额后，由老板切至 deptA2 后受限店长即可正常审批通过，且新员工自动继承受限店长的部门范围
  ok(await call('PUT', '/system/tenant/update', {
    ...ctx.root,
    body: { ...tenantA, accountCount: enabledCnt + 5 },
  }), '放宽A店名额')
  const sms3 = ok(await pubPost('/bar/auth/staff-register-sms', { phone: PHONE_STAFF_3 }, ip), '员工3发码')
  const apply3 = ok(await pubPost('/bar/auth/staff-register', {
    shopCode: shopCodeA, nickname: '外场新兵', mobile: PHONE_STAFF_3, smsCode: sms3.mockCode,
    deptId: deptA2, positionId: posWaiterA,
  }, ip), '员工3注册外场部')
  const app3 = ok(await post(mgrA, '/bar/staff/apply/approve', { id: apply3 }), '受限店长合法审批本部门下级员工')
  const listAfter3 = ok(await get(A, '/bar/staff/list'), '查员工3档案')
  const u3 = listAfter3.find((u) => u.userId === app3.userId)
  assert.ok(u3)
  assert.deepEqual(u3.viewDeptIds, [deptA2], '受限店长审批的新员工必须继承其部门数据范围防越权扩视')
})

test('6) L3 红队回归：旧号改绑防夺权 + 免旧密首设 + deptId=null越权封堵 + staff_mgr白名单 + shop-setting/full鉴权 + 停用店过滤', async () => {
  const ip = `198.51.100.${Math.floor(246)}`
  // 6a) 新员工自主注册（deptId=null 归默认总经办），验证仅管 deptA2 的受限店长既看不到也不得修改/审批/拒绝
  const phone4 = '135' + randSuffix + '7'
  const sms4 = ok(await pubPost('/bar/auth/staff-register-sms', { phone: phone4 }, ip), '员工4发码')
  const apply4 = ok(await pubPost('/bar/auth/staff-register', {
    shopCode: shopCodeA, nickname: '总经办新人', mobile: phone4, smsCode: sms4.mockCode,
    deptId: null, positionId: posWaiterA,
  }, ip), '提交deptId=null申请')

  const mgrList = ok(await get(mgrA, '/bar/staff/apply/list', { status: 0 }), '受限店长查列表')
  assert.equal(mgrList.list.some((x) => x.id === apply4), false, '受限店长不得看到跨部门(总经办)申请人明文手机号')
  fail(await post(mgrA, '/bar/staff/apply/update', {
    id: apply4, nickname: '劫持', mobile: phone4, deptId: deptA2, positionId: posWaiterA,
  }), PERM_DENIED, '受限店长不得把deptId=null申请篡改拉入自己部门')
  fail(await post(mgrA, '/bar/staff/apply/reject', { id: apply4, rejectReason: '越权拒' }), PERM_DENIED, '受限店长不得拒绝总经办申请')

  // 老板审批通过员工 4，验证 sms-login 首次登录返回 canSetPwdWithoutOld=true 并支持免旧密首设密码一次消费
  const app4 = ok(await post(A, '/bar/staff/apply/approve', { id: apply4 }), '老板审批员工4')
  const sms4Lg = ok(await pubPost('/bar/auth/sms-login-send', { phone: phone4 }, ip), '员工4发登录码')
  const lg4 = ok(await pubPost('/bar/auth/sms-login', { phone: phone4, code: sms4Lg.mockCode }, ip), '员工4短信首登')
  assert.equal(lg4.mustChangePassword, true)
  assert.equal(lg4.canSetPwdWithoutOld, true, '短信首登必须授予免旧密首设资格防死锁')
  const pwdRes = ok(await call('POST', '/bar/auth/password', {
    tenantId: lg4.tenantId, token: lg4.accessToken, body: { newPassword: 'Staff4NewPwd' },
  }), '免旧密首次设密成功')
  assert.ok(pwdRes.accessToken)
  // 普通无 admin 权限员工调 /bar/shop-setting/full 必须被拒
  fail(await call('GET', '/bar/shop-setting/full', { tenantId: lg4.tenantId, token: pwdRes.accessToken }), PERM_DENIED, '普通员工不得读门店全量设置')

  // 6b) 改绑手机号后旧手机号持有人严禁凭旧号免密登录夺权（原 username 仍为 phone4）
  const phone4New = '135' + randSuffix + '8'
  ok(await post(A, '/bar/staff/update', {
    userId: app4.userId, nickname: '总经办新人', mobile: phone4New, positionId: posWaiterA,
  }), '员工4改绑新手机号')
  const smsOld = ok(await pubPost('/bar/auth/sms-login-send', { phone: phone4 }, ip), '旧号发登录码')
  fail(await pubPost('/bar/auth/sms-login', { phone: phone4, code: smsOld.mockCode }, ip), AUTH_MOBILE_NOT_FOUND, '改绑后旧手机号严禁通过sms-login夺权')
  fail(await pubPost('/bar/auth/wx-phone-login', { phoneCode: 'mock_phone:' + phone4 }, ip), AUTH_MOBILE_NOT_FOUND, '改绑后旧手机号严禁通过wx-phone-login夺权')

  // 6c) canAdmin=true 但 extPerms.workbenchModules 不含 staff_mgr 的管理员，调 /bar/staff/apply/** 必须被拒
  const posNoStaffMgr = ok(await post(A, '/bar/staff/position-create', {
    name: '仓管主管', canVoid: false, canGift: false, giftLimited: false, discountFloor: 100,
    canRefund: false, canShift: false, canCash: true, canSeeSales: false, canSeeBooks: false,
    canPromo: false, canAdmin: true, extPerms: { workbenchModules: ['goods', 'stock'] },
  }), '建无staff_mgr白名单管理岗')
  const noStaffRes = ok(await post(A, '/bar/staff/create-v2', {
    nickname: '仓管员', mobile: '134' + randSuffix + '1', password: 'StockMgr123',
    positionId: posNoStaffMgr, deptId: deptA1,
  }), '建仓管员')
  const noStaffAuth = await activateSession(await barLogin(noStaffRes.username, 'StockMgr123'), 'StockMgr123', 'StockMgr456')
  fail(await get(noStaffAuth, '/bar/staff/apply/list', { status: 0 }), PERM_DENIED, '无staff_mgr模块白名单不得查入职审批')

  // 6d) 跨店员工在 B 店被停用后，登录应自动剔除已停用 B 店直接进在职 A 店（不被旧店弹窗骚扰）
  const staffBList = ok(await get(B, '/bar/staff/list'), 'B员工列表')
  const u1InB = staffBList.find((u) => u.mobile === PHONE_STAFF_1)
  ok(await post(B, '/bar/staff/status', { userId: u1InB.userId, status: 1 }), '停用B店兼职账号')
  const smsOnlyActive = ok(await pubPost('/bar/auth/sms-login-send', { phone: PHONE_STAFF_1 }, ip), '停用B后发登录码')
  const lgActiveA = ok(await pubPost('/bar/auth/sms-login', { phone: PHONE_STAFF_1, code: smsOnlyActive.mockCode }, ip), '应自动剔除已停用B店直进在职A店')
  assert.equal(lgActiveA.tenantId, A.tenantId)
})

