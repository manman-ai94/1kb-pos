// v1.4.0 Slice 2 · #15 员工注册短信非必填与防刷 + #17 员工审批批量操作 + #18/#19 工作台权限白名单与员工编辑闭环（L3）
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, barLogin, activateSession, setModules, sql, rid, visit } from './lib.mjs'

const PERM_DENIED = 1100007000
const STAFF_IS_OWNER = 1100007009
const STAFF_IS_SELF = 1100007010
const POSITION_ABOVE_ME = 1100007015
const STAFF_ABOVE_ME = 1100007016
const STAFF_SELF_EDIT = 1100007017
const STAFF_QUOTA_FULL = 1100007018
const STAFF_APPLY_NOT_EXISTS = 1100059066
const STAFF_APPLY_POOL_FULL = 1100059073
const STAFF_APPLY_RATE_LIMITED = 1100059074
const STAFF_APPLY_UNVERIFIED_SUBMIT_FAILED = 1100059075
const WB_MODULE_OWNER_ONLY = 1100059076
const FORBIDDEN = 403

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, code, what) => {
  if (code != null) assert.equal(r.code, code, `${what}期望错误码 ${code}，实得 ${r.code} ${r.msg}`)
  else assert.notEqual(r.code, 0, `${what}应当失败但返回了成功`)
}
const failPerm = (r, what) => {
  assert.ok(r.code === PERM_DENIED || r.code === FORBIDDEN, `${what}期望 403 或 PERM_DENIED，实得 ${r.code} ${r.msg}`)
}
const post = (who, path, body, headers) => call('POST', path, { ...who, body, headers })
const put = (who, path, body, headers) => call('PUT', path, { ...who, body, headers })
const get = (who, path, query, headers) => call('GET', path, { ...who, query, headers })
const pubPost = (path, body, ip) => call('POST', path, { body, headers: ip ? { 'X-Real-IP': ip } : undefined })

const rand7 = () => String(Math.floor(1000000 + Math.random() * 8999999))
const randPhone = (prefix = '139') => prefix + rand7() + String(Math.floor(Math.random() * 10))
const randIp = (net = '198.51.100') => `${net}.${Math.floor(10 + Math.random() * 230)}`

async function loginCreated(shop, res, initPwd) {
  const pwd = initPwd || res.initPassword
  const lg = await barLogin(res.username, pwd, shop.tenantId)
  return await activateSession({ ...lg, tenantId: shop.tenantId }, pwd, 'NewPass1234')
}

let ctx, A, B
let shopCodeA, shopCodeB
let deptA1, deptA2, deptB1
let posWaiterA, posMgrA, posWaiterB
let ownerAUserId

before(async () => {
  ctx = await createShops(['A', 'B'], 'v140Slice2鉴权测试')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['member', 'perf', 'promo'], true)
  await setModules(ctx.root, B, ['member', 'perf'], true)

  // 扩大 A 店账号名额供多角色测试
  ok(await put(ctx.root, '/system/tenant/update', {
    id: A.tenantId, name: A.name, contactName: '自动测试', status: 0,
    packageId: A.packageId, expireTime: Date.now() + 7 * 24 * 3600 * 1000, accountCount: 30,
  }), '调A店账号上限')

  const fullA = ok(await get(A, '/bar/shop-setting/full'), 'A门店设置')
  const fullB = ok(await get(B, '/bar/shop-setting/full'), 'B门店设置')
  shopCodeA = fullA.profile.shopCode
  shopCodeB = fullB.profile.shopCode

  const listA0 = ok(await get(A, '/bar/staff/list'), 'A员工列表')
  ownerAUserId = listA0.find((u) => u.owner).userId

  const deptsA = ok(await get(A, '/bar/dept/list'), 'A部门列表')
  deptA1 = deptsA[0].id
  deptA2 = ok(await post(A, '/bar/dept/create', { name: '外场部', parentId: 0 }), '建A外场部')
  const posListA = ok(await get(A, '/bar/staff/position-list'), 'A职位列表')
  posWaiterA = posListA.find((p) => p.name === '服务员').id
  posMgrA = posListA.find((p) => p.name === '店长').id

  const deptsB = ok(await get(B, '/bar/dept/list'), 'B部门列表')
  deptB1 = deptsB[0].id
  const posListB = ok(await get(B, '/bar/staff/position-list'), 'B职位列表')
  posWaiterB = posListB.find((p) => p.name === '服务员').id
})

after(async () => {
  await ctx?.cleanup()
})

test('1) #15 免短信注册不绑微信 + 收敛防枚举 + 双重频控 + 未验池 50 上限不饿死真员工与覆盖占坑', async () => {
  const existingPhone = randPhone('138')
  ok(await post(A, '/bar/staff/create-v2', {
    nickname: '在职老员工', mobile: existingPhone, password: 'InitPassword1', positionId: posWaiterA, deptId: deptA1,
  }), '建在职员工')

  // 1a) 不传 smsCode 且故意带 wxCode：可提交成功，但必须 smsVerified=false、hasWxBound=false、DB wx_openid IS NULL
  const noSmsPhone = randPhone('139')
  const ip1 = randIp('198.51.100')
  const applyNoSmsId = ok(await pubPost('/bar/auth/staff-register', {
    shopCode: shopCodeA, nickname: '免短信新人', mobile: noSmsPhone,
    deptId: deptA1, positionId: posWaiterA, wxCode: 'mock_wx_must_be_ignored',
  }, ip1), '免短信提交注册')
  assert.ok(applyNoSmsId > 0)

  const list0 = ok(await get(A, '/bar/staff/apply/list', { status: 0 }), '查待审列表')
  const rec = list0.list.find((x) => x.id === applyNoSmsId)
  assert.ok(rec, '待审列表应含免短信申请')
  assert.equal(rec.smsVerified, false, '免短信申请应标 smsVerified=false')
  assert.equal(rec.hasWxBound, false, '免短信申请绝不可绑定微信')
  const dbOpenid = sql(`SELECT IFNULL(wx_openid, 'NONE') FROM bar_staff_apply WHERE id = ${applyNoSmsId}`)[0]
  assert.equal(dbOpenid, 'NONE', 'DB 中免短信申请 wx_openid 必须为空')

  // 1b) 无短信查重防枚举：已有员工手机号 vs 已有待审手机号，返回完全一致的收敛错误码与文案
  const dupExistingRes = await pubPost('/bar/auth/staff-register', {
    shopCode: shopCodeA, nickname: '探测老号', mobile: existingPhone, deptId: deptA1, positionId: posWaiterA,
  }, randIp('198.51.100'))
  const dupPendingRes = await pubPost('/bar/auth/staff-register', {
    shopCode: shopCodeA, nickname: '探测待审号', mobile: noSmsPhone, deptId: deptA1, positionId: posWaiterA,
  }, randIp('198.51.100'))
  fail(dupExistingRes, STAFF_APPLY_UNVERIFIED_SUBMIT_FAILED, '免短信撞已有账号应收敛错误')
  fail(dupPendingRes, STAFF_APPLY_UNVERIFIED_SUBMIT_FAILED, '免短信撞待审申请应收敛错误')
  assert.equal(dupExistingRes.msg, dupPendingRes.msg, '免短信重复员工与重复待审错误文案必须完全一致防扫号')

  // 1c) (mobile + tenantId) 24h 免短信同号频控 ≤ 3 次
  const repeatMobile = randPhone('136')
  for (let i = 1; i <= 3; i++) {
    const aid = ok(await pubPost('/bar/auth/staff-register', {
      shopCode: shopCodeA, nickname: `同号第${i}次`, mobile: repeatMobile, deptId: deptA1, positionId: posWaiterA,
    }, randIp('198.51.100')), `同号第${i}次免短信提交`)
    ok(await post(A, '/bar/staff/apply/reject', { id: aid, rejectReason: '测试拒' }), `拒掉第${i}次`)
  }
  fail(await pubPost('/bar/auth/staff-register', {
    shopCode: shopCodeA, nickname: '同号第4次', mobile: repeatMobile, deptId: deptA1, positionId: posWaiterA,
  }, randIp('198.51.100')), STAFF_APPLY_RATE_LIMITED, '同一手机号 24h 内第 4 次免短信提交必须被限流')

  // 1d) (ip + tenantId) 1 分钟频控 ≤ 5 次（第 6 次拦截；换店 B 不受 A 桶影响）
  const burstIp = randIp('203.0.113')
  const burstIds = []
  for (let i = 1; i <= 5; i++) {
    const aid = ok(await pubPost('/bar/auth/staff-register', {
      shopCode: shopCodeA, nickname: `频控${i}`, mobile: randPhone('135'), deptId: deptA1, positionId: posWaiterA,
    }, burstIp), `同IP同店第${i}次提交`)
    burstIds.push(aid)
  }
  fail(await pubPost('/bar/auth/staff-register', {
    shopCode: shopCodeA, nickname: '频控第6次', mobile: randPhone('135'), deptId: deptA1, positionId: posWaiterA,
  }, burstIp), STAFF_APPLY_RATE_LIMITED, '同IP同店1分钟内第6次提交必须限流')
  // 同 IP 提 B 店仍放行（按 ip + tenantId 隔离）
  const bIdFromSameIp = ok(await pubPost('/bar/auth/staff-register', {
    shopCode: shopCodeB, nickname: 'B店正常人', mobile: randPhone('135'), deptId: deptB1, positionId: posWaiterB,
  }, burstIp), '同IP提交B店不受A店桶影响')
  assert.ok(bIdFromSameIp > 0)

  // 1e) 防池饿死：将 A 店未验短信待审池填满至 50 条（用 try/finally 确保水军清理绝不污染后续用例）
  const squatPhone = randPhone('137')
  const squatId = ok(await pubPost('/bar/auth/staff-register', {
    shopCode: shopCodeA, nickname: '垃圾占坑人', mobile: squatPhone, deptId: deptA1, positionId: posWaiterA,
  }, randIp('198.51.100')), '垃圾占坑提交')
  const cleanupIds = [applyNoSmsId, ...burstIds, squatId]
  try {
    const curUnverified = Number(sql(`SELECT COUNT(*) FROM bar_staff_apply WHERE tenant_id = ${A.tenantId} AND status = 0 AND sms_verified = 0 AND deleted = 0`)[0])
    const need = Math.max(0, 50 - curUnverified)
    if (need > 0) {
      const vals = []
      for (let i = 0; i < need; i++) {
        const m = '131' + String(10000000 + i + Math.floor(Math.random() * 80000000)).slice(0, 8)
        vals.push(`(${A.tenantId}, '${shopCodeA}', '水军${i}', '${m}', NULL, 0, ${deptA1}, ${posWaiterA}, 0)`)
      }
      sql(`INSERT INTO bar_staff_apply (tenant_id, shop_code, nickname, mobile, wx_openid, sms_verified, dept_id, position_id, status) VALUES ${vals.join(',')}`)
    }

    // 第 51 条免短信申请（新号 vs 已在职/已待审号）必须统一返回 STAFF_APPLY_POOL_FULL（Helium P1-1 零存在性枚举）
    fail(await pubPost('/bar/auth/staff-register', {
      shopCode: shopCodeA, nickname: '第51条免短信', mobile: randPhone('134'), deptId: deptA1, positionId: posWaiterA,
    }, randIp('198.51.100')), STAFF_APPLY_POOL_FULL, '未验池满50条后第51条免短信申请必须拦截')
    fail(await pubPost('/bar/auth/staff-register', {
      shopCode: shopCodeA, nickname: '池满探在职', mobile: existingPhone, deptId: deptA1, positionId: posWaiterA,
    }, randIp('198.51.100')), STAFF_APPLY_POOL_FULL, '未验池满50条时已存在手机号也必须统一返回 POOL_FULL 防枚举')

    // Helium P2-1：未验池满 50 条时，恢复已拒绝的未验短信申请也必须被 STAFF_APPLY_POOL_FULL 拦截
    const rejTempId = sql(`INSERT INTO bar_staff_apply (tenant_id, shop_code, nickname, mobile, wx_openid, sms_verified, dept_id, position_id, status) VALUES (${A.tenantId}, '${shopCodeA}', '待恢复水军', '${randPhone('132')}', NULL, 0, ${deptA1}, ${posWaiterA}, 2); SELECT LAST_INSERT_ID()`).pop()
    cleanupIds.push(Number(rejTempId))
    fail(await post(A, '/bar/staff/apply/restore', { id: Number(rejTempId) }), STAFF_APPLY_POOL_FULL, '未验池满时禁恢复未验已拒绝申请')

    // Carbon P1-6：先验企业号再消耗一次性短信码——填错企业号不会白烧真员工验证码
    const keepSmsPhone = randPhone('139')
    const keepSms = ok(await pubPost('/bar/auth/staff-register-sms', { phone: keepSmsPhone }, randIp('198.51.100')), '发保活短信')
    fail(await pubPost('/bar/auth/staff-register', {
      shopCode: '99999999', nickname: '错企业号员工', mobile: keepSmsPhone, smsCode: keepSms.mockCode,
      deptId: deptA2, positionId: posWaiterA,
    }, randIp('198.51.100')), 1100059060, '错企业号应拦截')
    const keepOkId = ok(await pubPost('/bar/auth/staff-register', {
      shopCode: shopCodeA, nickname: '改对企业号员工', mobile: keepSmsPhone, smsCode: keepSms.mockCode,
      deptId: deptA2, positionId: posWaiterA,
    }, randIp('198.51.100')), '错企业号不应销毁一次性短信码，改对企业号后仍可用同码提交成功')
    cleanupIds.push(keepOkId)

    // 真员工 A（全新手机号 + 有效短信验证码）：绕过 50 未验池限制成功入列且 smsVerified=true！
    const realPhone = randPhone('139')
    const smsReal = ok(await pubPost('/bar/auth/staff-register-sms', { phone: realPhone }, randIp('198.51.100')), '真员工发短信')
    assert.ok(smsReal.mockCode, '本地测试环境应返回 mockCode')
    const realApplyId = ok(await pubPost('/bar/auth/staff-register', {
      shopCode: shopCodeA, nickname: '真员工小红', mobile: realPhone, smsCode: smsReal.mockCode,
      deptId: deptA2, positionId: posWaiterA,
    }, randIp('198.51.100')), '未验池满时已验短信真员工必须不受阻塞')
    assert.ok(realApplyId > 0)
    cleanupIds.push(realApplyId)
    const listAfterReal = ok(await get(A, '/bar/staff/apply/list', { status: 0 }), '查真员工申请')
    const realRec = listAfterReal.list.find((x) => x.id === realApplyId)
    assert.equal(realRec.smsVerified, true, '真员工申请应标 smsVerified=true')

    // 真员工 B（手机号被水军 squatId 免短信占坑 + 有效短信验证码）：必须覆盖替换掉垃圾单！
    const smsSquat = ok(await pubPost('/bar/auth/staff-register-sms', { phone: squatPhone }, randIp('198.51.100')), '被占坑真员工发短信')
    const replacedId = ok(await pubPost('/bar/auth/staff-register', {
      shopCode: shopCodeA, nickname: '真员工小陈', mobile: squatPhone, smsCode: smsSquat.mockCode,
      deptId: deptA2, positionId: posWaiterA,
    }, randIp('198.51.100')), '已验短信真员工应覆盖同号未验垃圾单')
    cleanupIds.push(replacedId)
    const listAfterReplace = ok(await get(A, '/bar/staff/apply/list', { status: 0 }), '查覆盖后列表')
    const matchesForSquat = listAfterReplace.list.filter((x) => x.mobile === squatPhone)
    assert.equal(matchesForSquat.length, 1, '覆盖后同手机号仅保留 1 条待审单')
    assert.equal(matchesForSquat[0].id, replacedId)
    assert.equal(matchesForSquat[0].nickname, '真员工小陈', '应替换为真员工姓名')
    assert.equal(matchesForSquat[0].smsVerified, true, '覆盖后应标 smsVerified=true')
  } finally {
    sql(`DELETE FROM bar_staff_apply WHERE tenant_id = ${A.tenantId} AND nickname LIKE '水军%'`)
    sql(`DELETE FROM bar_staff_apply WHERE tenant_id = ${A.tenantId} AND id IN (${cleanupIds.join(',')})`)
  }
})

test('2) #17 员工审批批量操作（batch-approve/reject/restore）+ apply/options + staff_apply 严格隔离 + 并发配额 + 双店隔离', async () => {
  // 创建仅含 staff_apply 的审批专员（canAdmin=false, canSeeSales=false）
  const posApprover = ok(await post(A, '/bar/staff/position-create', {
    name: '入职审批员', canVoid: false, canGift: false, giftLimited: false, giftCap: null,
    discountFloor: 100, canRefund: false, canShift: false, canCash: true,
    canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
    extPerms: { workbenchModules: ['staff_apply'] },
  }), '建仅含 staff_apply 职位')
  const approverCreate = ok(await post(A, '/bar/staff/create-v2', {
    nickname: '审批专员', mobile: randPhone('138'), positionId: posApprover, deptId: deptA2, viewDeptIds: [deptA2],
  }), '建审批专员')
  const approver = await loginCreated(A, approverCreate)

  // 2a) staff_apply-only 严禁调员工列表/职位列表/编辑/重设密码/日志等非 /apply/* 接口
  failPerm(await get(approver, '/bar/staff/list'), 'staff_apply 禁查员工列表')
  failPerm(await get(approver, '/bar/staff/position-list'), 'staff_apply 禁查职位列表')
  failPerm(await post(approver, '/bar/staff/create-v2', { nickname: '越权', mobile: randPhone('138'), positionId: posWaiterA }), 'staff_apply 禁建员工')
  failPerm(await post(approver, '/bar/staff/update-v2', { userId: approver.userId, nickname: '越权' }), 'staff_apply 禁改员工')
  failPerm(await post(approver, '/bar/staff/status', { userId: approver.userId, status: 1 }), 'staff_apply 禁改状态')
  failPerm(await post(approver, '/bar/staff/reset-password', { userId: approver.userId }), 'staff_apply 禁重设密码')
  failPerm(await post(approver, '/bar/staff/batch-gift-cap', { userIds: [approver.userId], monthlyGiftCap: 100 }), 'staff_apply 禁批量设赠额')
  failPerm(await get(approver, '/bar/staff/op-log'), 'staff_apply 禁查操作日志')
  failPerm(await post(approver, '/bar/staff/position-create', {
    name: '越权岗', canVoid: false, canGift: false, giftLimited: false, discountFloor: 100,
    canRefund: false, canShift: false, canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
  }), 'staff_apply 禁建职位')

  // 2b) staff_apply-only 可以调用 /bar/staff/apply/options 且受部门与职位范围收窄
  const opts = ok(await get(approver, '/bar/staff/apply/options'), '审批专员取选项')
  assert.ok(opts.depts.some((d) => d.id === deptA2), '应包含可见部门 deptA2')
  assert.ok(!opts.depts.some((d) => d.id === deptA1), '不应包含可见范围外的 deptA1')
  assert.ok(opts.positions.some((p) => p.id === posWaiterA), '应包含下级职位服务员')
  assert.ok(!opts.positions.some((p) => p.id === posMgrA), '不应包含上级职位店长')

  // 2c) 准备 3 条 A 店待审（2 条在 deptA2 服务员 + 1 条高权店长）+ 1 条 B 店待审
  const a1 = ok(await pubPost('/bar/auth/staff-register', {
    shopCode: shopCodeA, nickname: '批审甲', mobile: randPhone('139'), deptId: deptA2, positionId: posWaiterA,
  }, randIp('198.51.100')), '提交批审甲')
  const a2 = ok(await pubPost('/bar/auth/staff-register', {
    shopCode: shopCodeA, nickname: '批审乙', mobile: randPhone('139'), deptId: deptA2, positionId: posWaiterA,
  }, randIp('198.51.100')), '提交批审乙')
  const aHigh = ok(await pubPost('/bar/auth/staff-register', {
    shopCode: shopCodeA, nickname: '批审高权', mobile: randPhone('139'), deptId: deptA2, positionId: posMgrA,
  }, randIp('198.51.100')), '提交批审高权')
  const b1 = ok(await pubPost('/bar/auth/staff-register', {
    shopCode: shopCodeB, nickname: 'B店待审', mobile: randPhone('139'), deptId: deptB1, positionId: posWaiterB,
  }, randIp('198.51.100')), '提交B店待审')

  // 批量审批（乱序传入 + 含越权高职 + 含 B 店跨店 ID）：合法 2 条成功回 8 位随机初密，非法 2 条局部失败不回滚合法项
  const batchRes = ok(await post(approver, '/bar/staff/apply/batch-approve', {
    ids: [a2, aHigh, b1, a1],
  }), '审批专员批量通过')
  assert.equal(batchRes.succeeded.length, 2, `应成功 2 条，实得 ${JSON.stringify(batchRes)}`)
  assert.equal(batchRes.failed.length, 2, `应失败 2 条，实得 ${JSON.stringify(batchRes)}`)
  for (const item of batchRes.succeeded) {
    assert.ok(item.userId > 0 && item.username && item.staffNo)
    assert.equal(item.initPassword.length, 8, '批量审批必须下发 8 位随机初始密码')
    const lgRaw = ok(await call('POST', '/bar/auth/login', { body: { username: item.username, password: item.initPassword } }), '批量审批初密登录')
    assert.equal(lgRaw.mustChangePassword, true, '批量审批新账号首次登录必须强制改密')
  }
  const highFail = batchRes.failed.find((f) => f.applyId === aHigh)
  assert.ok(highFail, '高权申请应失败')
  assert.equal(highFail.nickname, '', 'Helium P1-2 / Carbon P1-2：越权申请失败项严禁泄露申请人真实姓名')
  const crossFail = batchRes.failed.find((f) => f.applyId === b1)
  assert.ok(crossFail, '跨店申请应失败')
  assert.equal(crossFail.nickname, '', '跨店申请失败项严禁泄露姓名')
  // B 店待审记录 100% 未被改动
  const bList = ok(await get(B, '/bar/staff/apply/list', { status: 0 }), '查B待审')
  assert.ok(bList.list.some((x) => x.id === b1 && x.status === 0), 'B店待审记录不可被A店改动')

  // 2d) 批量拒绝 + 批量恢复（含跨店隔离）
  const r1 = ok(await pubPost('/bar/auth/staff-register', {
    shopCode: shopCodeA, nickname: '批拒1', mobile: randPhone('139'), deptId: deptA2, positionId: posWaiterA,
  }, randIp('198.51.100')), '提交批拒1')
  const r2 = ok(await pubPost('/bar/auth/staff-register', {
    shopCode: shopCodeA, nickname: '批拒2', mobile: randPhone('139'), deptId: deptA2, positionId: posWaiterA,
  }, randIp('198.51.100')), '提交批拒2')
  const rejRes = ok(await post(approver, '/bar/staff/apply/batch-reject', {
    ids: [r1, r2, b1], rejectReason: '批量暂不录用',
  }), '批量拒绝')
  assert.equal(rejRes.succeeded.length, 2)
  assert.equal(rejRes.failed.length, 1)

  const restRes = ok(await post(approver, '/bar/staff/apply/batch-restore', {
    ids: [r1, r2, b1],
  }), '批量恢复')
  assert.equal(restRes.succeeded.length, 2)
  assert.equal(restRes.failed.length, 1)

  // 2e) 配额中途耗尽局部成功：把 A 店名额卡到只剩 1 个空位，批量审 2 人 -> 1 成功 + 1 报满额仍待审
  const curActive = ok(await get(A, '/bar/staff/list'), '查当前在职').filter((u) => u.status === 0).length
  ok(await put(ctx.root, '/system/tenant/update', {
    id: A.tenantId, name: A.name, contactName: '自动测试', status: 0,
    packageId: A.packageId, expireTime: Date.now() + 7 * 24 * 3600 * 1000, accountCount: curActive + 1,
  }), '将A店名额卡到仅剩1个空位')
  try {
    const qRes = ok(await post(A, '/bar/staff/apply/batch-approve', { ids: [r1, r2] }), '满额临界批量审批')
    assert.equal(qRes.succeeded.length, 1, '仅应通过 1 人')
    assert.equal(qRes.failed.length, 1, '第 2 人应因名额满失败')
    const remainPending = ok(await get(A, '/bar/staff/apply/list', { status: 0 }), '查剩余待审')
    assert.ok(remainPending.list.some((x) => x.id === qRes.failed[0].applyId), '满额失败那条应保持待审')
  } finally {
    ok(await put(ctx.root, '/system/tenant/update', {
      id: A.tenantId, name: A.name, contactName: '自动测试', status: 0,
      packageId: A.packageId, expireTime: Date.now() + 7 * 24 * 3600 * 1000, accountCount: 30,
    }), '恢复A店名额')
  }
})

test('3) #18 工作台白名单真值表全链路（canAdmin=false, canSeeSales=false 纯白名单生效 + OWNER-only 高危硬锁）', async () => {
  // 3a) 禁止将 OWNER-only 模块（pay_way / comm_rule / param_set，含大小写混写）授出到任何非店主职位白名单
  for (const forbiddenMod of ['pay_way', 'comm_rule', 'param_set', 'PAY_WAY', 'Param_Set']) {
    fail(await post(A, '/bar/staff/position-create', {
      name: `禁${forbiddenMod}`, canVoid: false, canGift: false, giftLimited: false, discountFloor: 100,
      canRefund: false, canShift: false, canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: true,
      extPerms: { workbenchModules: ['goods', forbiddenMod] },
    }), WB_MODULE_OWNER_ONLY, `严禁将 OWNER-only 模块 ${forbiddenMod} 写入职位白名单`)
  }

  // 3b) 纯报表白名单员工（canSeeSales=false, canAdmin=false）
  const posRptWb = ok(await post(A, '/bar/staff/position-create', {
    name: '白名单报表员', canVoid: false, canGift: false, giftLimited: false, discountFloor: 100,
    canRefund: false, canShift: false, canCash: true, canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
    extPerms: { workbenchModules: ['rpt_biz', 'rpt_goods', 'rpt_mkt', 'credit_tabs', 'audit_log'] },
  }), '建纯报表白名单职位')
  const rptStaff = await loginCreated(A, ok(await post(A, '/bar/staff/create-v2', {
    nickname: '白名单报表员', mobile: randPhone('139'), positionId: posRptWb, deptId: deptA1,
  }), '建报表员'))

  ok(await get(rptStaff, '/bar/report/biz'), '白名单含 rpt_biz 应放行营业报表')
  ok(await get(rptStaff, '/bar/report/goods-sales'), '白名单含 rpt_goods 应放行商品状况')
  ok(await get(rptStaff, '/bar/work/team-rank', { range: 'today' }), '白名单含 rpt_mkt 应放行营销业绩')
  ok(await get(rptStaff, '/bar/pay/credit-list'), '白名单含 credit_tabs 应放行签单未回')
  ok(await get(rptStaff, '/bar/work/audit'), '白名单含 audit_log 应放行风控日志')
  ok(await get(rptStaff, '/bar/order/day-log'), '白名单含 audit_log 应放行退送退款日志')

  fail(await get(rptStaff, '/bar/report/table-status'), PERM_DENIED, '白名单缺 rpt_table 必拦')
  fail(await get(rptStaff, '/bar/report/waiter-perf'), PERM_DENIED, '白名单缺 rpt_staff 必拦')
  fail(await get(rptStaff, '/bar/report/gifts'), PERM_DENIED, '白名单缺 rpt_gift 必拦')
  fail(await get(rptStaff, '/bar/work/boss'), PERM_DENIED, '无 canSeeSales 仍不可越权拉老板总看板')

  // 3c) 纯后台配置白名单员工（canAdmin=false, canSeeSales=false）
  const posCfgWb = ok(await post(A, '/bar/staff/position-create', {
    name: '白名单配置员', canVoid: false, canGift: false, giftLimited: false, discountFloor: 100,
    canRefund: false, canShift: false, canCash: true, canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
    extPerms: { workbenchModules: ['goods', 'category', 'printer', 'dept_mgr', 'shop_set', 'sms_log', 'table_mgr', 'out_dept'] },
  }), '建纯配置白名单职位')
  const cfgStaff = await loginCreated(A, ok(await post(A, '/bar/staff/create-v2', {
    nickname: '白名单配置员', mobile: randPhone('139'), positionId: posCfgWb, deptId: deptA1,
  }), '建配置员'))

  const catId = ok(await post(cfgStaff, '/bar/category/create', { name: '白名单分类' }), '含 category 可建分类')
  ok(await post(cfgStaff, '/bar/product/create', { categoryId: catId, name: '白名单酒', price: 3800 }), '含 goods 可建商品')
  ok(await get(cfgStaff, '/bar/printer/list'), '含 printer 可查打印机')
  ok(await get(cfgStaff, '/bar/dept/tree'), '含 dept_mgr 可查部门树')
  ok(await get(cfgStaff, '/bar/shop-setting/full'), '含 shop_set 可读门店设置')
  ok(await get(cfgStaff, '/bar/shop-setting/sms-log/page'), '含 sms_log 可查短信记录')
  ok(await post(cfgStaff, '/bar/area/create', { name: '白名单区' }), '含 table_mgr 可建区域')
  ok(await post(cfgStaff, '/bar/output-dept/create', { name: '白名单档口' }), '含 out_dept 可建出品部门')

  // 未授权模块一律拦截
  failPerm(await get(cfgStaff, '/bar/staff/list'), '缺 staff_mgr 不可查员工列表')
  failPerm(await get(cfgStaff, '/bar/staff/apply/list'), '缺 staff_apply 不可查入职申请')
  failPerm(await post(cfgStaff, '/bar/recipe/save', { name: '偷建做法', options: [{ name: '加冰', extraPrice: 0 }] }), '缺 recipe 不可建做法')
  failPerm(await post(cfgStaff, '/bar/credit-signer/create', { name: '偷建签单人' }), '缺 signer_mgr 不可建签单人')
  failPerm(await post(cfgStaff, '/bar/pay-method/create', { name: '偷建支付', perfRatio: 100, countInRev: true }), 'OWNER-only 支付方式必拦')
  failPerm(await post(cfgStaff, '/bar/perf/rule-save', { rateBp: 500, products: [] }), 'OWNER-only 提成规则必拦')
})

test('4) #19 员工/职位/审批三权分立 + 防改平级/上级手机号夺权硬锁 + 双店隔离', async () => {
  // 4a) 仅含 staff_mgr 的人事专员（canAdmin=false）+ 仅含 role_mgr 的职位专员（canAdmin=false）
  const posHr = ok(await post(A, '/bar/staff/position-create', {
    name: '人事专员', canVoid: false, canGift: false, giftLimited: false, discountFloor: 100,
    canRefund: false, canShift: false, canCash: true, canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
    extPerms: { workbenchModules: ['staff_mgr'] },
  }), '建仅含 staff_mgr 职位')
  const hrStaff = await loginCreated(A, ok(await post(A, '/bar/staff/create-v2', {
    nickname: '人事小李', mobile: randPhone('139'), positionId: posHr, deptId: deptA1,
  }), '建人事小李'))

  const posRoleOnly = ok(await post(A, '/bar/staff/position-create', {
    name: '职位专员', canVoid: false, canGift: false, giftLimited: false, discountFloor: 100,
    canRefund: false, canShift: false, canCash: true, canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
    extPerms: { workbenchModules: ['role_mgr'] },
  }), '建仅含 role_mgr 职位')
  const roleStaff = await loginCreated(A, ok(await post(A, '/bar/staff/create-v2', {
    nickname: '职位小周', mobile: randPhone('139'), positionId: posRoleOnly, deptId: deptA1,
  }), '建职位小周'))

  // staff_mgr 可查员工/职位(只读)/入职审批，但禁改职位
  ok(await get(hrStaff, '/bar/staff/list'), 'staff_mgr 可查员工列表')
  const hrPosList = ok(await get(hrStaff, '/bar/staff/position-list'), 'staff_mgr 可查职位列表')
  assert.ok(hrPosList.every((p) => p.editable === false), '无 role_mgr 时所有职位 editable 必须为 false')
  ok(await get(hrStaff, '/bar/staff/apply/list'), 'staff_mgr 向下兼容可查入职审批')
  failPerm(await post(hrStaff, '/bar/staff/position-create', {
    name: '偷建岗', canVoid: false, canGift: false, giftLimited: false, discountFloor: 100,
    canRefund: false, canShift: false, canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
  }), '无 role_mgr 禁建职位')

  // role_mgr 可建下级职位，但禁调 /apply/*
  const subPosByRole = ok(await post(roleStaff, '/bar/staff/position-create', {
    name: '见习生', canVoid: false, canGift: false, giftLimited: false, discountFloor: 100,
    canRefund: false, canShift: false, canCash: true, canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
    extPerms: { workbenchModules: [] },
  }), 'role_mgr 可建合规下级职位')
  assert.ok(subPosByRole > 0)
  failPerm(await get(roleStaff, '/bar/staff/apply/list'), '仅 role_mgr 禁查入职审批')

  // 4b) 准备目标账号：上级店长 mgrTarget（不在 hrStaff 权限内）、下属 subTarget（在 hrStaff 权限内）
  const mgrMobileOrig = randPhone('138')
  const mgrTargetCreate = ok(await post(A, '/bar/staff/create-v2', {
    nickname: 'A店大店长', mobile: mgrMobileOrig, positionId: posMgrA, deptId: deptA1,
  }), '建大店长目标')
  const subMobileOrig = randPhone('137')
  const subTargetCreate = ok(await post(A, '/bar/staff/create-v2', {
    nickname: '见习下属', mobile: subMobileOrig, positionId: subPosByRole, deptId: deptA1,
  }), '建见习下属目标')

  // 校验列表标记：店主/本人双 false；大店长 editable=false & basicProfileEditable=true；下属 editable=true & basicProfileEditable=false
  const hrView = ok(await get(hrStaff, '/bar/staff/list'), '人事查员工列表')
  const rowOwner = hrView.find((x) => x.userId === ownerAUserId)
  const rowSelf = hrView.find((x) => x.userId === hrStaff.userId)
  const rowMgr = hrView.find((x) => x.userId === mgrTargetCreate.userId)
  const rowSub = hrView.find((x) => x.userId === subTargetCreate.userId)
  assert.deepEqual([rowOwner.editable, rowOwner.basicProfileEditable], [false, false], '店主对非店主全锁')
  assert.deepEqual([rowSelf.editable, rowSelf.basicProfileEditable], [false, false], '本人对非店主全锁')
  assert.deepEqual([rowMgr.editable, rowMgr.basicProfileEditable], [false, true], '上级非店主员工仅允许基础档案编辑')
  assert.deepEqual([rowSub.editable, rowSub.basicProfileEditable], [true, false], '下属员工允许完整编辑')

  // 4c) 防改店长手机号夺权硬锁：
  // 纯基础档案（仅 nickname / staffNo / deptId）放行！
  ok(await post(hrStaff, '/bar/staff/update-v2', {
    userId: mgrTargetCreate.userId, nickname: 'A店大店长改', staffNo: 'M88', deptId: deptA2,
  }), '非店主 staff_mgr 改上级纯基础档案（姓名/工号/部门）应放行')
  const mgrAfterBasic = ok(await get(A, '/bar/staff/list'), '店主核对大店长').find((x) => x.userId === mgrTargetCreate.userId)
  assert.equal(mgrAfterBasic.nickname, 'A店大店长改')
  assert.equal(mgrAfterBasic.staffNo, 'M88')
  assert.equal(mgrAfterBasic.deptId, deptA2)
  assert.equal(mgrAfterBasic.mobile, mgrMobileOrig, '纯基础档案编辑绝不可改动手机号')
  assert.equal(mgrAfterBasic.positionId, posMgrA, '纯基础档案编辑绝不可改动职位')

  // 任何越权字段（mobile / password / positionId / 数据范围 / 赠额 / 挂账 / reset-password / status / batch-gift-cap）一律硬拦 STAFF_ABOVE_ME！
  fail(await post(hrStaff, '/bar/staff/update-v2', {
    userId: mgrTargetCreate.userId, nickname: 'A店大店长改', mobile: randPhone('136'),
  }), STAFF_ABOVE_ME, '硬禁改上级手机号防夺权')
  fail(await post(hrStaff, '/bar/staff/update-v2', {
    userId: mgrTargetCreate.userId, nickname: 'A店大店长改', password: 'HackPassword1',
  }), STAFF_ABOVE_ME, '硬禁改上级密码防夺权')
  fail(await post(hrStaff, '/bar/staff/update-v2', {
    userId: mgrTargetCreate.userId, nickname: 'A店大店长改', positionId: subPosByRole,
  }), STAFF_ABOVE_ME, '硬禁改上级职位')
  fail(await post(hrStaff, '/bar/staff/update-v2', {
    userId: mgrTargetCreate.userId, nickname: 'A店大店长改', viewDeptIdsProvided: true, viewDeptIds: [deptA2],
  }), STAFF_ABOVE_ME, '硬禁改上级部门数据范围')
  fail(await post(hrStaff, '/bar/staff/update-v2', {
    userId: mgrTargetCreate.userId, nickname: 'A店大店长改', viewCategoryIdsProvided: true, viewCategoryIds: [],
  }), STAFF_ABOVE_ME, '硬禁改上级分类数据范围')
  fail(await post(hrStaff, '/bar/staff/update-v2', {
    userId: mgrTargetCreate.userId, nickname: 'A店大店长改', monthlyCapProvided: true, customGiftCap: true, monthlyGiftCap: 100,
  }), STAFF_ABOVE_ME, '硬禁改上级月赠额')
  fail(await post(hrStaff, '/bar/staff/update-v2', {
    userId: mgrTargetCreate.userId, nickname: 'A店大店长改', creditSignProvided: true, creditSignEnabled: false,
  }), STAFF_ABOVE_ME, '硬禁改上级挂账开关')
  fail(await post(hrStaff, '/bar/staff/reset-password', { userId: mgrTargetCreate.userId }), STAFF_ABOVE_ME, '硬禁重设上级密码')
  fail(await post(hrStaff, '/bar/staff/status', { userId: mgrTargetCreate.userId, status: 1 }), STAFF_ABOVE_ME, '硬禁停用上级')
  fail(await post(hrStaff, '/bar/staff/batch-gift-cap', { userIds: [mgrTargetCreate.userId], monthlyGiftCap: 100 }), STAFF_ABOVE_ME, '硬禁批量改上级赠额')

  // 确认大店长手机号、状态、职位 100% 完好无损
  const mgrFinal = ok(await get(A, '/bar/staff/list'), '核对大店长完好').find((x) => x.userId === mgrTargetCreate.userId)
  assert.equal(mgrFinal.mobile, mgrMobileOrig)
  assert.equal(mgrFinal.status, 0)
  assert.equal(mgrFinal.positionId, posMgrA)

  // 店主 100% 不可碰（哪怕只传 nickname）
  fail(await post(hrStaff, '/bar/staff/update-v2', {
    userId: ownerAUserId, nickname: '篡改店主',
  }), STAFF_IS_OWNER, '非店主绝不可编辑店主哪怕基础档案')

  // 下属员工全放行（改姓名+手机号+工号+部门）
  const newSubMobile = randPhone('136')
  ok(await post(hrStaff, '/bar/staff/update-v2', {
    userId: subTargetCreate.userId, nickname: '见习下属改', mobile: newSubMobile, positionId: subPosByRole, deptId: deptA2, staffNo: 'S77',
  }), '编辑下属员工全放行')
  const subAfter = ok(await get(A, '/bar/staff/list'), '核对下属').find((x) => x.userId === subTargetCreate.userId)
  assert.equal(subAfter.nickname, '见习下属改')
  assert.equal(subAfter.mobile, newSubMobile)
  assert.equal(subAfter.staffNo, 'S77')

  // 4d) 受限部门范围的人事专员不可跨部门改上级基础档案
  ok(await post(A, '/bar/staff/update-v2', {
    userId: hrStaff.userId, nickname: '人事小李', mobile: hrView.find((x) => x.userId === hrStaff.userId).mobile,
    positionId: posHr, deptId: deptA1, viewDeptIdsProvided: true, viewDeptIds: [deptA1],
  }), '收窄人事小李仅看 deptA1')
  // 此时大店长在 deptA2（部门范围外）
  const hrScopedList = ok(await get(hrStaff, '/bar/staff/list'), '受限人事查列表')
  assert.equal(hrScopedList.find((x) => x.userId === mgrTargetCreate.userId).basicProfileEditable, false, '范围外部门上级不可编辑基础档案')
  fail(await post(hrStaff, '/bar/staff/update-v2', {
    userId: mgrTargetCreate.userId, nickname: '越部门偷改',
  }), STAFF_ABOVE_ME, '受限部门人事禁改范围外部门上级基础档案')

  // 4e) 双店隔离：B 店人事专员碰不到 A 店员工
  const posHrB = ok(await post(B, '/bar/staff/position-create', {
    name: 'B人事', canVoid: false, canGift: false, giftLimited: false, discountFloor: 100,
    canRefund: false, canShift: false, canCash: true, canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
    extPerms: { workbenchModules: ['staff_mgr'] },
  }), 'B建人事岗')
  const hrB = await loginCreated(B, ok(await post(B, '/bar/staff/create-v2', {
    nickname: 'B人事', mobile: randPhone('139'), positionId: posHrB, deptId: deptB1,
  }), 'B建人事'))
  fail(await post(hrB, '/bar/staff/update-v2', {
    userId: mgrTargetCreate.userId, nickname: '跨店篡改',
  }), 1100007006, 'B店人事禁碰A店员工')
})

test('5) L3 背对背双红队（Helium + Carbon）全量回归：P0/P1/P2 全部封堵验证', async () => {
  // 5a) Helium P0-1 & Carbon P1-1：仅含 shop_set 非店主禁调 /params、/unpaid-cancel、/sms-config、/sms-log/*
  const posShopSetOnly = ok(await post(A, '/bar/staff/position-create', {
    name: '仅门店资料', canVoid: false, canGift: false, giftLimited: false, discountFloor: 100,
    canRefund: false, canShift: false, canCash: true, canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
    extPerms: { workbenchModules: ['shop_set'] },
  }), '建仅shop_set岗')
  const shopSetStaff = await loginCreated(A, ok(await post(A, '/bar/staff/create-v2', {
    nickname: '门店资料员', mobile: randPhone('139'), positionId: posShopSetOnly, deptId: deptA1,
  }), '建门店资料员'))
  ok(await get(shopSetStaff, '/bar/shop-setting/full'), 'shop_set 可读门店设置')
  failPerm(await post(shopSetStaff, '/bar/shop-setting/params', { voidApprovalEnabled: false, swapApprovalEnabled: false }), 'shop_set 禁改经营参数（param_set OWNER-only）')
  failPerm(await post(shopSetStaff, '/bar/shop/unpaid-cancel', { minutes: 5 }), 'shop_set 禁改未结自动取消')
  failPerm(await post(shopSetStaff, '/bar/shop-setting/sms-config', { memberTopup: false }), '仅 shop_set 禁改短信开关')
  failPerm(await get(shopSetStaff, '/bar/shop-setting/sms-log/page'), '仅 shop_set 禁查短信记录')
  failPerm(await get(shopSetStaff, '/bar/shop-setting/sms-log/types'), '仅 shop_set 禁查短信类型')

  // 5b) Carbon P0-1：仅含 member_list 禁调 /card-update、/points-adjust、/manual-consume、/coupon-issue
  const cardId = ok(await post(A, '/bar/member/create', { phone: randPhone('138'), name: '红队会员' }), '建测试会员')
  const posMemListOnly = ok(await post(A, '/bar/staff/position-create', {
    name: '仅查会员', canVoid: false, canGift: false, giftLimited: false, discountFloor: 100,
    canRefund: false, canShift: false, canCash: true, canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
    extPerms: { workbenchModules: ['member_list'] },
  }), '建仅member_list岗')
  const memListStaff = await loginCreated(A, ok(await post(A, '/bar/staff/create-v2', {
    nickname: '仅查会员员', mobile: randPhone('139'), positionId: posMemListOnly, deptId: deptA1,
  }), '建仅查会员员'))
  failPerm(await post(memListStaff, '/bar/member/card-update', { cardId, levelCode: 'V5', discountRate: 10 }), 'member_list 禁改会员等级折扣')
  failPerm(await post(memListStaff, '/bar/member/points-adjust', { cardId, delta: 99999, reason: '刷分' }), 'member_list 禁刷积分')
  failPerm(await post(memListStaff, '/bar/member/manual-consume', { cardId, amount: 100, reason: '乱扣', requestId: rid() }), 'member_list 禁手工扣余额')
  failPerm(await post(memListStaff, '/bar/member/coupon-issue', { cardId, items: [], requestId: rid() }), 'member_list 禁手工发券')

  const posMemCard = ok(await post(A, '/bar/staff/position-create', {
    name: '会员管理', canVoid: false, canGift: false, giftLimited: false, discountFloor: 100,
    canRefund: false, canShift: false, canCash: true, canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
    extPerms: { workbenchModules: ['member_card'] },
  }), '建member_card岗')
  const memCardStaff = await loginCreated(A, ok(await post(A, '/bar/staff/create-v2', {
    nickname: '会员管理员', mobile: randPhone('139'), positionId: posMemCard, deptId: deptA1,
  }), '建会员管理员'))
  ok(await post(memCardStaff, '/bar/member/card-update', { cardId, name: '会员名已改', phone: randPhone('137') }), 'member_card 白名单可改会员资料与手机号')

  // 5c) Carbon P0-2：仅含 role_mgr 禁调所有员工接口（/list /create-v2 /update-v2 /reset-password /status /op-log）
  const posRoleStrict = ok(await post(A, '/bar/staff/position-create', {
    name: '纯职位员', canVoid: false, canGift: false, giftLimited: false, discountFloor: 100,
    canRefund: false, canShift: false, canCash: true, canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
    extPerms: { workbenchModules: ['role_mgr'] },
  }), '建纯role_mgr岗')
  const roleOnlyStaff = await loginCreated(A, ok(await post(A, '/bar/staff/create-v2', {
    nickname: '纯职位专员', mobile: randPhone('139'), positionId: posRoleStrict, deptId: deptA1,
  }), '建纯职位专员'))
  ok(await get(roleOnlyStaff, '/bar/staff/position-list'), 'role_mgr 可查职位列表')
  failPerm(await get(roleOnlyStaff, '/bar/staff/list'), '仅 role_mgr 禁查员工列表')
  failPerm(await post(roleOnlyStaff, '/bar/staff/create-v2', { nickname: '越权建人', mobile: randPhone('138'), positionId: posWaiterA }), '仅 role_mgr 禁建员工')
  failPerm(await post(roleOnlyStaff, '/bar/staff/update-v2', { userId: memListStaff.userId, nickname: '越权改人' }), '仅 role_mgr 禁改员工')
  failPerm(await post(roleOnlyStaff, '/bar/staff/reset-password', { userId: memListStaff.userId }), '仅 role_mgr 禁重置密码')
  failPerm(await post(roleOnlyStaff, '/bar/staff/status', { userId: memListStaff.userId, status: 1 }), '仅 role_mgr 禁停用员工')
  failPerm(await get(roleOnlyStaff, '/bar/staff/op-log'), '仅 role_mgr 禁查员工日志')

  // 5d) Helium P1-3 & Carbon P1-3：显式白名单阻断 canAdmin 绕过库存；单勾只读 stock 禁建入库/出库/盘点单
  const posAdminNoStock = ok(await post(A, '/bar/staff/position-create', {
    name: '无库存管', canVoid: false, canGift: false, giftLimited: false, discountFloor: 100,
    canRefund: false, canShift: false, canCash: true, canSeeSales: false, canSeeBooks: true, canPromo: false, canAdmin: true,
    extPerms: { workbenchModules: ['staff_apply'] },
  }), '建无库存白名单管理员')
  const noStockStaff = await loginCreated(A, ok(await post(A, '/bar/staff/create-v2', {
    nickname: '无库存管员', mobile: randPhone('139'), positionId: posAdminNoStock, deptId: deptA1,
  }), '建无库存管员'))
  fail(await get(noStockStaff, '/bar/stock/overview'), PERM_DENIED, '显式白名单不含库存时 canAdmin/canSeeBooks 不得绕过库存总览')

  const posStockRead = ok(await post(A, '/bar/staff/position-create', {
    name: '库存只读', canVoid: false, canGift: false, giftLimited: false, discountFloor: 100,
    canRefund: false, canShift: false, canCash: true, canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
    extPerms: { workbenchModules: ['stock'] },
  }), '建仅stock只读岗')
  const stockReadStaff = await loginCreated(A, ok(await post(A, '/bar/staff/create-v2', {
    nickname: '库存只读员', mobile: randPhone('139'), positionId: posStockRead, deptId: deptA1,
  }), '建库存只读员'))
  ok(await get(stockReadStaff, '/bar/stock/overview'), 'stock 白名单可读库存总览')
  fail(await post(stockReadStaff, '/bar/stock/doc/create', {
    docType: 'CG', items: [{ productId: 1, qty: 1 }], requestId: rid(),
  }), PERM_DENIED, '仅 stock 只读禁建采购入库单')
  fail(await post(stockReadStaff, '/bar/stock/doc/create', {
    docType: 'BS', items: [{ productId: 1, qty: 1 }], requestId: rid(),
  }), PERM_DENIED, '仅 stock 只读禁建报损出库单')

  // 5e) Carbon P1-4：仅 soldout 禁改时段品规则
  const posSoldoutOnly = ok(await post(A, '/bar/staff/position-create', {
    name: '仅估清员', canVoid: false, canGift: false, giftLimited: false, discountFloor: 100,
    canRefund: false, canShift: false, canCash: true, canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
    extPerms: { workbenchModules: ['soldout'] },
  }), '建仅soldout岗')
  const soldoutStaff = await loginCreated(A, ok(await post(A, '/bar/staff/create-v2', {
    nickname: '仅估清服务员', mobile: randPhone('139'), positionId: posSoldoutOnly, deptId: deptA1,
  }), '建仅估清服务员'))
  failPerm(await post(soldoutStaff, '/bar/soldout/window-rules/save', {
    name: '越权时段', windows: [{ start: '20:00', end: '02:00' }], enabled: true,
  }), '仅 soldout 禁建时段品规则')

  // 5f) Helium P1-5 & P2-7 & Carbon P2-1 & Carbon P2-2：同职平级互锁防夺号 + 空 staffNo 不覆盖 + 禁降级部门权限 + 老 /update 拦截 + P1-4 跨部门脱敏
  const peer1 = await loginCreated(A, ok(await post(A, '/bar/staff/create-v2', {
    nickname: '平级店长甲', mobile: randPhone('138'), positionId: posMgrA, deptId: deptA1, staffNo: 'P01',
  }), '建平级店长甲'))
  const peer2Mobile = randPhone('138')
  const peer2Create = ok(await post(A, '/bar/staff/create-v2', {
    nickname: '平级店长乙', mobile: peer2Mobile, positionId: posMgrA, deptId: deptA1, staffNo: 'P02',
  }), '建平级店长乙')
  const peerList = ok(await get(peer1, '/bar/staff/list'), '平级甲查员工列表')
  const peer2Row = peerList.find((x) => x.userId === peer2Create.userId)
  assert.deepEqual([peer2Row.editable, peer2Row.basicProfileEditable], [false, true], '同职位平级必须 editable=false 且 basicProfileEditable=true')
  fail(await post(peer1, '/bar/staff/update-v2', {
    userId: peer2Create.userId, nickname: '平级店长乙', mobile: randPhone('136'),
  }), STAFF_ABOVE_ME, '同职位平级严禁改对方手机号')
  fail(await post(peer1, '/bar/staff/reset-password', { userId: peer2Create.userId }), STAFF_ABOVE_ME, '同职位平级严禁重设对方密码')
  fail(await post(peer1, '/bar/staff/status', { userId: peer2Create.userId, status: 1 }), STAFF_ABOVE_ME, '同职位平级严禁停用对方')
  fail(await post(peer1, '/bar/staff/update', {
    userId: peer2Create.userId, nickname: '老接口偷改', mobile: randPhone('136'), positionId: posMgrA,
  }), STAFF_ABOVE_ME, '老接口 /bar/staff/update 严禁篡改平级')
  // 空串 staffNo 不覆盖原工号 P02
  ok(await post(peer1, '/bar/staff/update-v2', {
    userId: peer2Create.userId, nickname: '平级店长乙改', staffNo: '',
  }), '平级仅改姓名+空工号应放行且保留原工号')
  assert.equal(ok(await get(A, '/bar/staff/list'), '核对工号').find((x) => x.userId === peer2Create.userId).staffNo, 'P02', '空串 staffNo 不得静默覆写原工号')

  // Carbon P2-1：禁将平级调入 canBook=false / commissionEnabled=false 的低权部门
  const deptNoComm = ok(await post(A, '/bar/dept/create', { name: '无提成后勤', canBook: false, commissionEnabled: false }), '建无提成部门')
  fail(await post(peer1, '/bar/staff/update-v2', {
    userId: peer2Create.userId, nickname: '平级店长乙改', deptId: deptNoComm,
  }), STAFF_ABOVE_ME, '禁将平级/上级调入禁订台/禁提成部门变相削权')

  // Helium P1-4：受限部门员工查 /bar/staff/list 对范围外员工脱敏手机号并清空登录账号
  const scopedHr = await loginCreated(A, ok(await post(A, '/bar/staff/create-v2', {
    nickname: '受限人事', mobile: randPhone('139'), positionId: posMgrA, deptId: deptA2, viewDeptIds: [deptA2],
  }), '建受限人事'))
  const scopedList = ok(await get(scopedHr, '/bar/staff/list'), '受限人事查列表')
  const outRow = scopedList.find((x) => x.userId === peer2Create.userId)
  assert.ok(outRow.mobile.includes('****'), `范围外员工手机号应脱敏，实得 ${outRow.mobile}`)
  assert.equal(outRow.username, '', '范围外员工登录账号应清空')

  // 5g) Helium P2-5 & P2-6：canShift=false 仅配 shift_close 不可看签单/风控；closing_poster 可读 /work/closing-meta（零金额）
  const posFakeShift = ok(await post(A, '/bar/staff/position-create', {
    name: '假交班岗', canVoid: false, canGift: false, giftLimited: false, discountFloor: 100,
    canRefund: false, canShift: false, canCash: true, canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
    extPerms: { workbenchModules: ['shift_close', 'closing_poster'] },
  }), '建假交班+战报岗')
  const fakeShiftStaff = await loginCreated(A, ok(await post(A, '/bar/staff/create-v2', {
    nickname: '假交班员', mobile: randPhone('139'), positionId: posFakeShift, deptId: deptA1,
  }), '建假交班员'))
  fail(await get(fakeShiftStaff, '/bar/pay/credit-list'), PERM_DENIED, 'canShift=false 即使白名单含 shift_close 也不可查签单账本')
  fail(await get(fakeShiftStaff, '/bar/work/audit'), PERM_DENIED, 'canShift=false 即使白名单含 shift_close 也不可查风控日志')
  const cm = ok(await get(fakeShiftStaff, '/bar/work/closing-meta'), 'closing_poster 可查脱敏战报元信息')
  assert.equal(cm.received, undefined, 'closing-meta 严禁返回任何营业实收金额')

  // 5h) Carbon P2-2：平台巡检只读态允许 /apply/options 但硬拦 batch-approve/reject/restore（PLATFORM_VIEW_ONLY = 1100007026）
  const visitA = visit(ctx.root, A)
  ok(await call('GET', '/bar/staff/apply/options', visitA), '平台只读巡检允许查 apply/options')
  fail(await call('POST', '/bar/staff/apply/batch-approve', { ...visitA, body: { ids: [1] } }), 1100007026, '平台只读巡检严禁批量审批')
  fail(await call('POST', '/bar/staff/apply/batch-reject', { ...visitA, body: { ids: [1], rejectReason: 'x' } }), 1100007026, '平台只读巡检严禁批量拒绝')
  fail(await call('POST', '/bar/staff/apply/batch-restore', { ...visitA, body: { ids: [1] } }), 1100007026, '平台只读巡检严禁批量恢复')
})
