// v1.6.0 Slice 2 全量端到端 + 安全红线 + 前端静态契约回归测试（#19 职位注册码防篡改锁岗 + #14 会员等级方案折扣与扣款联动）
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { BASE, call, createShops, addStaff, setModules, rid, barLogin, activateSession } from './lib.mjs'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const APP_SRC = path.resolve(__dirname, '../app/src')

const CASH = 3
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, p, body) => call('POST', p, { ...who, body })
const put = (who, p, body) => call('PUT', p, { ...who, body })
const get = (who, p, query) => call('GET', p, { ...who, query })

const TEST_IP_BASE = `10.${Math.floor(20 + Math.random() * 200)}.${Math.floor(1 + Math.random() * 240)}`
const TEST_IP_OK = `${TEST_IP_BASE}.10`
const TEST_IP_ATTACK = `${TEST_IP_BASE}.99`

async function pubGet(p, ip = TEST_IP_OK) {
  const res = await fetch(BASE + p, { headers: { 'X-Real-IP': ip } })
  return res.json()
}
async function pubPost(p, body, ip = TEST_IP_OK) {
  const res = await fetch(BASE + p, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', 'X-Real-IP': ip },
    body: JSON.stringify(body),
  })
  return res.json()
}

let ctx, A, B
const tablesA = []
let catWhisky, catBeer, p10000, p5000, p15000
let grouponSetId

const nextTable = () => {
  const t = tablesA.shift()
  assert.ok(t, 'A 店测试桌台不够用')
  return t
}

async function openTable(who, tbl) {
  return ok(await post(who, '/bar/order/open', { tableId: tbl.id, guests: 2, requestId: rid('op') }), `开台 ${tbl.no}`)
}

async function sendMemberSms(who, cardId) {
  const res = ok(await post(who, '/bar/member/sms-send', { cardId, scene: 'member_pay' }), '发会员扣款验证码')
  assert.ok(res.mockCode && /^\d{6}$/.test(res.mockCode), '本机应返回 6 位测试验证码')
  return res.mockCode
}

before(async () => {
  ctx = await createShops(['A', 'B'], 'v160Slice2')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['member', 'perf', 'promo'], true)
  await setModules(ctx.root, B, ['member', 'promo'], true)
  ok(await put(ctx.root, '/system/tenant/update', {
    id: A.tenantId, name: A.name, contactName: 'v160s2测试', status: 0,
    packageId: A.packageId, expireTime: Date.now() + 7 * 24 * 3600 * 1000, accountCount: 30,
  }), '调A店账号上限')

  const areaA = ok(await post(A, '/bar/area/create', { name: '大厅' }), 'A建区域')
  const idsA = ok(await post(A, '/bar/table/batch-create', { areaId: areaA, prefix: 'Q', start: 1, count: 24, seats: 4 }), 'A建桌台')
  const rowsA = ok(await get(A, '/bar/table/list'), 'A查桌台')
  for (const id of idsA) {
    const r = rowsA.find((x) => x.id === id)
    tablesA.push({ id, no: r.no || r.tableNo })
  }

  catWhisky = ok(await post(A, '/bar/category/create', { name: '单一麦芽威士忌', sort: 10 }), '建威士忌分类')
  catBeer = ok(await post(A, '/bar/category/create', { name: '精酿生啤', sort: 20 }), '建啤酒分类')
  p10000 = ok(await post(A, '/bar/product/create', { categoryId: catWhisky, name: '麦卡伦12年', price: 10000, unitName: '支' }), '建100洋酒')
  p15000 = ok(await post(A, '/bar/product/create', { categoryId: catWhisky, name: '山崎12年', price: 15000, unitName: '支' }), '建150洋酒')
  p5000 = ok(await post(A, '/bar/product/create', { categoryId: catBeer, name: '福佳白精酿', price: 5000, unitName: '杯' }), '建50啤酒')

  grouponSetId = ok(await post(A, '/bar/groupon/create', {
    platform: 1,
    type: 1,
    name: '双人威士忌团购套餐',
    price: 8800,
    contents: [{ qty: 2, productIds: [p5000] }],
  }), '建团购套餐')

  ok(await post(A, '/bar/shop/auto-clear-save', { autoClearAfterPay: false }), '默认关闭自动清台')
})

after(async () => {
  await ctx?.cleanup()
})

test('1) 前端静态契约回归：#19 职位码海报/扫码锁岗 + #14 会员等级方案折扣/扣款验证码下方联动', () => {
  const staffVue = fs.readFileSync(path.join(APP_SRC, 'sub-manage/staff/index.vue'), 'utf8')
  assert.ok(staffVue.includes('getPositionRegisterQr'), 'staff/index.vue 应调用 getPositionRegisterQr')
  assert.ok(staffVue.includes('role-qr-'), 'staff/index.vue 职位卡片应展示注册码按钮')
  assert.ok(staffVue.includes('saveImageToPhotosAlbum'), 'staff/index.vue 应支持小程序保存到相册')
  assert.ok(staffVue.includes('toDataURL'), 'staff/index.vue 应支持 H5 海报 PNG 下载')
  assert.ok(!/<svg[\s>]/i.test(staffVue), 'staff/index.vue 禁止内联 <svg>')
  assert.ok(!/<Transition[\s>]/i.test(staffVue), 'staff/index.vue 禁止 <Transition>')

  const regVue = fs.readFileSync(path.join(APP_SRC, 'sub-extra/staff-register/index.vue'), 'utf8')
  assert.ok(regVue.includes('normalizeRawScene'), 'staff-register 应规范解析微信 scene 与 URL 参数')
  assert.ok(regVue.includes('positionLocked') && regVue.includes('deptLocked'), 'staff-register 应具备扫码锁岗与受限主管锁部门态')
  assert.ok(regVue.includes('posSig'), 'staff-register 提交应携带 posSig 防篡改签名')
  assert.ok(regVue.includes('reg-pos-locked-banner'), 'staff-register 应显示扫码锁定提示横幅')
  assert.ok(!/<svg[\s>]/i.test(regVue), 'staff-register 禁止内联 <svg>')

  const membersVue = fs.readFileSync(path.join(APP_SRC, 'sub-shop/views/ShopMembersView.vue'), 'utf8')
  assert.ok(membersVue.includes('level-discount-row-'), 'ShopMembersView 折扣设置须独立成行')
  assert.ok(membersVue.includes('level-dmode-rate-') && membersVue.includes('level-dmode-promo-'), 'ShopMembersView 须支持会员折扣率与方案折扣切换')
  assert.ok(membersVue.includes('goAddPromoForLevel') && membersVue.includes("openSubShopScreen('shop_promos'"), 'ShopMembersView 新增方案须直达活动折扣界面')
  assert.ok(membersVue.includes('暂无活动折扣'), 'ShopMembersView 无活动折扣时须提示去添加')
  assert.ok(membersVue.includes('hasRestoredDraft'), 'ShopMembersView 应防止异步加载覆盖新建活动折扣返回后的草稿')

  const promosVue = fs.readFileSync(path.join(APP_SRC, 'sub-shop/views/ShopPromosView.vue'), 'utf8')
  assert.ok(promosVue.includes('_promoAutoOpenCreate') && promosVue.includes('_promoReturnAfterCreate'), 'ShopPromosView 须支持从会员等级跳转自动打开新建并在保存后返回')

  const sheetVue = fs.readFileSync(path.join(APP_SRC, 'v62/overlays/MemberSheet.vue'), 'utf8')
  const smsIdx = sheetVue.indexOf('data-qa="member-sms-input"')
  const discIdx = sheetVue.indexOf('data-qa="member-pay-discount-row"')
  assert.ok(smsIdx > 0 && discIdx > smsIdx, 'MemberSheet 折扣勾选行必须位于 6 位短信验证码输入框下方')
  assert.ok(sheetVue.includes('autoAppliedCardId') && sheetVue.includes('rollbackAutoDiscountIfUnpaid') && sheetVue.includes('wouldDropVoucher') && sheetVue.includes('onTogglePayDiscount') && sheetVue.includes('closeMemberSheet'),
    'MemberSheet 应具备默认自动勾选、防满减券误摘、点击取消勾选及全出口未支付回滚能力')
})

test('2) #19 职位注册码：防越权签发、防篡改验签锁岗、跨租户隔离、删岗失效全链路', async () => {
  // 创建低权岗位与高权岗位
  const posWaiterId = ok(await post(A, '/bar/staff/position-create', {
    name: '吧台服务生',
    canVoid: false, canGift: false, giftLimited: false, discountFloor: 100,
    canRefund: false, canShift: false, canCash: true, canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
  }), '建低权服务生岗位')

  const posSupervisorId = ok(await post(A, '/bar/staff/position-create', {
    name: '值班主管',
    canVoid: false, canGift: false, giftLimited: false, discountFloor: 90,
    canRefund: false, canShift: true, canCash: true, canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: true,
    extPerms: { workbenchModules: ['role_mgr', 'staff_mgr', 'staff_apply'] },
  }), '建值班主管岗位')

  const posHighMgrId = ok(await post(A, '/bar/staff/position-create', {
    name: '高权运营店长',
    canVoid: true, canGift: true, giftLimited: false, discountFloor: 50,
    canRefund: true, canShift: true, canCash: true, canSeeSales: true, canSeeBooks: true, canPromo: true, canAdmin: true,
  }), '建高权店长岗位')

  const posTempId = ok(await post(A, '/bar/staff/position-create', {
    name: '临时兼职岗',
    canVoid: false, canGift: false, giftLimited: false, discountFloor: 100,
    canRefund: false, canShift: false, canCash: false, canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
  }), '建临时岗位')

  const posStaffOnlyId = ok(await post(A, '/bar/staff/position-create', {
    name: '纯员工管理专员',
    canVoid: false, canGift: false, giftLimited: false, discountFloor: 95,
    canRefund: false, canShift: false, canCash: true, canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: true,
    extPerms: { workbenchModules: ['staff_mgr'] },
  }), '建仅有staff_mgr无role_mgr岗位')

  const deptBarId = ok(await post(A, '/bar/dept/create', { name: '吧台部', parentId: 0 }), '建吧台部')
  const posDeptSupId = ok(await post(A, '/bar/staff/position-create', {
    name: '吧台部门主管',
    canVoid: false, canGift: false, giftLimited: false, discountFloor: 90,
    canRefund: false, canShift: true, canCash: true, canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: true,
    extPerms: { workbenchModules: ['role_mgr', 'staff_mgr', 'staff_apply'] },
  }), '建受限部门主管岗位')

  const sup = await addStaff(A, '值班小王', {}, posSupervisorId)
  const staffOnlyMgr = await addStaff(A, '仅管员工无职位权', {}, posStaffOnlyId)
  const deptSupPhone = `139${Date.now().toString().slice(-7)}8`
  const deptSupInitPwd = 'DeptSupPass1'
  const deptSupRes = ok(await post(A, '/bar/staff/create-v2', {
    nickname: '吧台受限主管',
    mobile: deptSupPhone,
    password: deptSupInitPwd,
    positionId: posDeptSupId,
    deptId: deptBarId,
    viewDeptIds: [deptBarId],
  }), '建受限部门主管账号')
  const deptSup = await activateSession(await barLogin(deptSupRes.username, deptSupInitPwd), deptSupInitPwd, 'DeptSupPass2')

  // 1) 店主为低权岗位生成注册码（紧凑 base36 scene：p.<tid36>.<pid36>.<sig12> 恒 <= 32 字符）
  const qr = ok(await get(A, '/bar/staff/position-register-qr', { positionId: posWaiterId }), '店主获取服务生注册码')
  assert.ok(/^[A-Z0-9]{6,}$/.test(qr.shopCode), '应返回规范企业号')
  assert.equal(qr.positionId, posWaiterId)
  assert.equal(qr.positionName, '吧台服务生')
  assert.equal(qr.deptId, null)
  assert.ok(qr.posSig && qr.posSig.length === 12, 'posSig 应为 12 位 HMAC 签名')
  const expectedCompactScene = `p.${Number(A.tenantId).toString(36)}.${Number(posWaiterId).toString(36)}.${qr.posSig}`
  assert.equal(qr.scene, expectedCompactScene, '紧凑 base36 scene 格式应精确匹配 p.<tid36>.<pid36>.<sig12>')
  assert.ok(qr.scene.length <= 32, `微信 scene 长度 ${qr.scene.length} 不得超过 32`)
  assert.ok(qr.wxacode && ['wxacode', 'none'].includes(qr.wxacode.mode), 'wxacode 应返回合法模式')

  // 2) 权限对齐 role_mgr：仅有 staff_mgr 无 role_mgr 必须拦截；值班主管可为下级岗生成但严禁为高权店长越权生成
  const staffOnlyDenied = await get(staffOnlyMgr, '/bar/staff/position-register-qr', { positionId: posWaiterId })
  assert.notEqual(staffOnlyDenied.code, 0, '无 role_mgr 权限的员工不得签发职位注册码')

  const supQrOk = ok(await get(sup, '/bar/staff/position-register-qr', { positionId: posWaiterId }), '主管获取下级岗位注册码')
  assert.equal(supQrOk.posSig, qr.posSig, '同租户同岗位签名应确定一致')
  const supEsc = await get(sup, '/bar/staff/position-register-qr', { positionId: posHighMgrId })
  assert.notEqual(supEsc.code, 0, '低权主管不得越权生成高于自身权限的职位注册码')

  // 2b) 受限部门主管签发职位码：自动锁管辖部门 d.<tid36>.<pid36>.<did36>.<sig12>，防止新员工落入总经办脱管
  const deptQr = ok(await get(deptSup, '/bar/staff/position-register-qr', { positionId: posWaiterId }), '受限部门主管签发锁部门+锁职位注册码')
  assert.equal(deptQr.deptId, deptBarId, '受限主管签发的注册码应锁定其可管辖部门')
  assert.equal(deptQr.deptName, '吧台部')
  assert.ok(deptQr.scene.startsWith('d.') && deptQr.scene.length <= 32, '锁部门 scene 应为 d.* 紧凑格式且 <= 32 字符')
  const lkDept = ok(await pubGet(`/bar/auth/shop-lookup?scene=${encodeURIComponent(deptQr.scene)}`), '按受限主管 scene 查店')
  assert.equal(lkDept.positionLocked, true)
  assert.equal(lkDept.deptLocked, true)
  assert.equal(lkDept.lockedDeptId, deptBarId)
  assert.equal(lkDept.depts.length, 1, '锁部门态仅返回目标锁定部门，不泄露其他部门')
  assert.equal(lkDept.positions.length, 1, '锁岗态仅返回目标锁定职位，不泄露其他高权岗位')

  // 3) 跨租户隔离：B 店老板不得获取 A 店职位注册码
  const crossQr = await get(B, '/bar/staff/position-register-qr', { positionId: posWaiterId })
  assert.notEqual(crossQr.code, 0, '跨租户查询职位注册码必须拦截')

  // 4) 平台只读巡检可正常查看注册码（不触发写库）
  const visitQr = ok(await call('GET', '/bar/staff/position-register-qr', {
    ...ctx.root,
    headers: { 'visit-tenant-id': String(A.tenantId) },
    query: { positionId: posWaiterId },
  }), '平台只读进店查看职位注册码')
  assert.equal(visitQr.posSig, qr.posSig)

  // 4b) 冻结门店硬拦截：门店冻结后既不能新签发职位注册码，扫码查店也不放行
  ok(await post(ctx.root, '/bar/platform/shop-freeze', { tenantId: A.tenantId, frozen: true, reason: '测试冻结拦截注册码' }), '软冻结A店')
  try {
    const frozenQr = await get(A, '/bar/staff/position-register-qr', { positionId: posWaiterId })
    assert.notEqual(frozenQr.code, 0, '冻结门店不得签发职位注册码')
    const frozenLk = await pubGet(`/bar/auth/shop-lookup?scene=${encodeURIComponent(qr.scene)}`, TEST_IP_ATTACK)
    assert.notEqual(frozenLk.code, 0, '冻结门店的职位注册码查店必须拒绝')
  } finally {
    ok(await post(ctx.root, '/bar/platform/shop-freeze', { tenantId: A.tenantId, frozen: false, reason: '解冻A店' }), '解冻A店')
  }

  // 5) 公开 shop-lookup：按 scene 查店返回 positionLocked=true 且仅暴露目标锁定职位（不泄露高权岗位目录）；兼容旧参数查询
  const lkScene = ok(await pubGet(`/bar/auth/shop-lookup?scene=${encodeURIComponent(qr.scene)}`), '紧凑 scene 查店')
  assert.equal(lkScene.positionLocked, true)
  assert.equal(lkScene.lockedPositionId, posWaiterId)
  assert.equal(lkScene.lockedPositionName, '吧台服务生')
  assert.equal(lkScene.positions.length, 1, '锁岗态仅回传目标锁定职位，杜绝暴露其他高权岗位 ID')
  assert.equal(lkScene.positions[0].id, posWaiterId)

  const lk = ok(await pubGet(`/bar/auth/shop-lookup?shopCode=${qr.shopCode}&positionId=${posWaiterId}&posSig=${encodeURIComponent(qr.posSig)}`), '兼容参数合法职位码查店')
  assert.equal(lk.positionLocked, true)
  assert.equal(lk.lockedPositionId, posWaiterId)
  assert.equal(lk.lockedPositionName, '吧台服务生')
  assert.equal(lk.positions.length, 1)

  // 6) 防篡改校验：改 positionId 为高权店长 / 改 1 位签名 / 缺签名 / 跨店重放 一律拒（走独立攻击 IP 桶，不污染正常用例）
  const lkTamperPos = await pubGet(`/bar/auth/shop-lookup?shopCode=${qr.shopCode}&positionId=${posHighMgrId}&posSig=${encodeURIComponent(qr.posSig)}`, TEST_IP_ATTACK)
  assert.notEqual(lkTamperPos.code, 0, '篡改 positionId 为高权店长必须被拒')

  const badSig = (qr.posSig[0] === 'A' ? 'B' : 'A') + qr.posSig.slice(1)
  const lkTamperSig = await pubGet(`/bar/auth/shop-lookup?shopCode=${qr.shopCode}&positionId=${posWaiterId}&posSig=${encodeURIComponent(badSig)}`, TEST_IP_ATTACK)
  assert.notEqual(lkTamperSig.code, 0, '伪造 posSig 必须被拒')

  const lkTamperScene = await pubGet(`/bar/auth/shop-lookup?scene=${encodeURIComponent(`p.${Number(A.tenantId).toString(36)}.${Number(posHighMgrId).toString(36)}.${qr.posSig}`)}`, TEST_IP_ATTACK)
  assert.notEqual(lkTamperScene.code, 0, '篡改 scene 内职位 ID 必须被拒')

  const lkNoSig = await pubGet(`/bar/auth/shop-lookup?shopCode=${qr.shopCode}&positionId=${posWaiterId}`, TEST_IP_ATTACK)
  assert.notEqual(lkNoSig.code, 0, '仅带 positionId 不带 posSig 必须被拒')

  const meB = ok(await get(B, '/bar/shop/me'), '取B店企业号')
  const lkCrossShop = await pubGet(`/bar/auth/shop-lookup?shopCode=${meB.shopCode}&positionId=${posWaiterId}&posSig=${encodeURIComponent(qr.posSig)}`, TEST_IP_ATTACK)
  assert.notEqual(lkCrossShop.code, 0, '拿 A 店 posSig 跨店重放到 B 店必须被拒')

  // 7) 公开 staff-register：篡改 positionId/deptId 必须硬拦截；合法 scene 提交精准落目标职位与部门
  const mobBase = `136${Date.now().toString().slice(-7)}`
  const regTamper = await pubPost('/bar/auth/staff-register', {
    shopCode: qr.shopCode,
    nickname: '篡改提权者',
    mobile: mobBase + '1',
    positionId: posHighMgrId,
    posSig: qr.posSig,
  }, TEST_IP_ATTACK)
  assert.notEqual(regTamper.code, 0, '提交注册时篡改 positionId 为店长必须硬拦截')

  const regTamperDept = await pubPost('/bar/auth/staff-register', {
    scene: deptQr.scene,
    nickname: '篡改部门者',
    mobile: mobBase + '4',
    deptId: deptBarId + 99999,
  }, TEST_IP_ATTACK)
  assert.notEqual(regTamperDept.code, 0, '提交注册时篡改锁部门 scene 的 deptId 必须硬拦截')

  const applyId = ok(await pubPost('/bar/auth/staff-register', {
    scene: deptQr.scene,
    nickname: '扫码锁定新员工',
    mobile: mobBase + '2',
  }), '合法锁部门+锁职位 scene 提交注册')
  assert.ok(applyId > 0)
  const applies = ok(await get(A, '/bar/staff/apply/list', { status: 0 }), '查待审批列表')
  const hitApply = applies.list.find((x) => x.id === applyId)
  assert.ok(hitApply, '新提交申请应在审批列表中')
  assert.equal(hitApply.positionId, posWaiterId, '入职申请职位必须精确锁定为扫码职位')
  assert.equal(hitApply.deptId, deptBarId, '受限部门主管签发的扫码入职申请必须精确锁定其管辖部门')

  // 8) 删岗失效：先生成临时岗注册码，再删除临时岗，扫码查店与提交均必须拦截返回 STAFF_QR_INVALID（1100059077）
  const tempQr = ok(await get(A, '/bar/staff/position-register-qr', { positionId: posTempId }), '生成临时岗注册码')
  ok(await post(A, '/bar/staff/position-delete', { id: posTempId }), '删除临时岗')
  const lkDeleted = await pubGet(`/bar/auth/shop-lookup?scene=${encodeURIComponent(tempQr.scene)}`)
  assert.equal(lkDeleted.code, 1100059077, '已删除职位的注册码查店必须返回 STAFF_QR_INVALID(1100059077)')
  const regDeleted = await pubPost('/bar/auth/staff-register', {
    scene: tempQr.scene,
    nickname: '已删岗扫码',
    mobile: mobBase + '3',
  })
  assert.equal(regDeleted.code, 1100059077, '已删除职位的注册码提交必须返回 STAFF_QR_INVALID(1100059077)')
})

test('3) #14 会员等级方案折扣规则校验 + 跨店/非打折活动拦截 + 方案折扣精准算价与扣款核对', async () => {
  // 0) 初始等级默认 100% 不打折、discountMode=0
  const initLevels = ok(await get(A, '/bar/member/levels'), '查默认会员等级')
  assert.ok(initLevels.length >= 2)
  for (const lv of initLevels) {
    assert.equal(lv.discountMode, 0, `${lv.levelCode} 默认应为固定折扣率模式`)
    assert.equal(lv.discountRate, 100, `${lv.levelCode} 默认应为 100% 不打折`)
    assert.equal(lv.discountPromoId, null)
  }

  // 1) 在 A 店建三条活动：商品级 8 折、分类级 9 折、满减活动（非打折）、以及在 B 店建一条打折活动用于跨店隔离测试
  const promoProd80 = ok(await post(A, '/bar/promo/create', {
    name: '麦卡伦专属8折方案',
    type: 1,
    rate: 80,
    productIds: [p10000],
    allowScan: true,
    allowCashier: true,
    stackWithMember: false,
  }), '建商品级8折方案')

  const promoCat90 = ok(await post(A, '/bar/promo/create', {
    name: '威士忌分类9折方案',
    type: 1,
    rate: 90,
    categoryIds: [catWhisky],
    allowScan: true,
    allowCashier: true,
    stackWithMember: false,
  }), '建分类级9折方案')

  const promoFullReduce = ok(await post(A, '/bar/promo/create', {
    name: '满300减30',
    type: 2,
    threshold: 30000,
    reduce: 3000,
  }), '建满减活动')

  const promoOtherShop = ok(await post(B, '/bar/promo/create', {
    name: 'B店7折活动',
    type: 1,
    rate: 70,
  }), 'B店建打折活动')

  // 2) 非法保存拦截：勾选方案折扣但未选活动 / 关联满减活动 / 关联跨店活动
  const baseV0 = { levelCode: 'V0', name: '普通会员', upgradeMode: 1, upgradeThreshold: 0, priceType: 0, discountRate: 100, discountMode: 0, deductMode: 1, enabled: true }
  const badEmpty = await post(A, '/bar/member/levels-save', {
    levels: [baseV0, { ...baseV0, levelCode: 'V1', name: '银卡', upgradeThreshold: 100000, discountMode: 1, discountPromoId: null }],
  })
  assert.notEqual(badEmpty.code, 0, '方案折扣未选活动必须拒绝')

  const badType = await post(A, '/bar/member/levels-save', {
    levels: [baseV0, { ...baseV0, levelCode: 'V1', name: '银卡', upgradeThreshold: 100000, discountMode: 1, discountPromoId: promoFullReduce }],
  })
  assert.notEqual(badType.code, 0, '方案折扣关联满减类活动必须拒绝')

  const badCross = await post(A, '/bar/member/levels-save', {
    levels: [baseV0, { ...baseV0, levelCode: 'V1', name: '银卡', upgradeThreshold: 100000, discountMode: 1, discountPromoId: promoOtherShop }],
  })
  assert.notEqual(badCross.code, 0, '方案折扣关联跨租户活动必须拒绝')

  // 3) 合法保存：V0 默认100%不打折，V1 挂商品8折方案，V2 挂分类9折方案，V3 固定85折
  ok(await post(A, '/bar/member/levels-save', {
    levels: [
      baseV0,
      { levelCode: 'V1', name: '银卡会员', upgradeMode: 1, upgradeThreshold: 100000, priceType: 0, discountRate: 100, discountMode: 1, discountPromoId: promoProd80, deductMode: 1, enabled: true },
      { levelCode: 'V2', name: '金卡会员', upgradeMode: 1, upgradeThreshold: 300000, priceType: 0, discountRate: 100, discountMode: 1, discountPromoId: promoCat90, deductMode: 1, enabled: true },
      { levelCode: 'V3', name: '黑金会员', upgradeMode: 1, upgradeThreshold: 600000, priceType: 0, discountRate: 85, discountMode: 0, discountPromoId: null, deductMode: 1, enabled: true },
    ],
  }), '保存含方案折扣的会员等级')

  const savedLevels = ok(await get(A, '/bar/member/levels'), '复查保存后的会员等级')
  const lv1 = savedLevels.find((x) => x.levelCode === 'V1')
  assert.equal(lv1.discountMode, 1)
  assert.equal(lv1.discountPromoId, promoProd80)
  assert.equal(lv1.discountPromoName, '麦卡伦专属8折方案')
  assert.equal(lv1.discountPromoRate, 80)
  assert.equal(lv1.discountPromoEnabled, true)

  // 4) 开一张 V1 卡（商品级 8 折方案：仅 p10000 参与，p5000 不参与）并充值 ¥500
  const phV1 = `139${Date.now().toString().slice(-8)}`
  const cardV1 = ok(await post(A, '/bar/member/create', { phone: phV1, name: 'V1方案卡', levelCode: 'V1' }), '建V1会员卡')
  ok(await post(A, '/bar/member/topup', { cardId: cardV1, principal: 50000, gift: 0, payMethod: CASH, requestId: rid('tp1') }), 'V1卡充500')

  // 开台点单：p10000 × 2（¥200，在方案内 → 省 ¥40）+ p5000 × 1（¥50，不在方案内 → 省 ¥0），合计 ¥250
  const tbl1 = nextTable()
  const order1 = await openTable(A, tbl1)
  ok(await post(A, '/bar/order/place', {
    orderId: order1,
    items: [
      { productId: p10000, quantity: 2 },
      { productId: p5000, quantity: 1 },
    ],
    requestId: rid('add1'),
  }), '下单两款商品')

  // 预览：未勾选前 due=25000，potentialMemberPriceOff 必须精确为 4000（绝不对未选中的 p5000 打折）
  const prevBefore = ok(await get(A, '/bar/member/pay-preview', { orderId: order1, cardId: cardV1 }), '扣款前预览V1方案折扣')
  assert.equal(prevBefore.due, 25000)
  assert.equal(prevBefore.levelDiscountMode, 1)
  assert.equal(prevBefore.levelPromoId, promoProd80)
  assert.equal(prevBefore.levelPromoName, '麦卡伦专属8折方案')
  assert.equal(prevBefore.levelDiscountRate, 80)
  assert.equal(prevBefore.levelPromoAvailable, true)
  assert.equal(prevBefore.levelPromoMatchedCount, 1, '本单仅 1 行商品命中方案范围')
  assert.equal(prevBefore.potentialMemberPriceOff, 4000, '仅选中商品麦卡伦(¥200)打8折省4000分，未选精酿(¥50)不参与')
  assert.equal(prevBefore.currentMemberPriceOff, 0)
  assert.equal(prevBefore.canToggleMemberDiscount, true)

  // 默认自动勾选 apply-price(cardV1) → 应收立降为 21000 分
  const qApplied = ok(await post(A, '/bar/member/apply-price', { orderId: order1, cardId: cardV1 }), '勾选启用V1方案折扣')
  assert.equal(qApplied.memberPriceOff, 4000)
  assert.equal(qApplied.normalDue, 21000)
  const prevApplied = ok(await get(A, '/bar/member/pay-preview', { orderId: order1, cardId: cardV1 }), '勾选后复查预览')
  assert.equal(prevApplied.due, 21000)
  assert.equal(prevApplied.maxPayable, 21000)
  assert.equal(prevApplied.memberPriceCardId, cardV1)
  assert.equal(prevApplied.currentMemberPriceOff, 4000)

  // 点击取消勾选 apply-price(null) → 应收完整还原为 25000 分
  const qUnchecked = ok(await post(A, '/bar/member/apply-price', { orderId: order1, cardId: null }), '取消勾选恢复原价')
  assert.equal(qUnchecked.memberPriceOff, 0)
  assert.equal(qUnchecked.normalDue, 25000)
  const prevUnchecked = ok(await get(A, '/bar/member/pay-preview', { orderId: order1, cardId: cardV1 }), '取消后复查预览')
  assert.equal(prevUnchecked.due, 25000)
  assert.equal(prevUnchecked.currentMemberPriceOff, 0)
  assert.equal(prevUnchecked.potentialMemberPriceOff, 4000)

  // 再次勾选并用会员卡实付 21000 分结清，核对卡余额精确扣减 21000 分
  ok(await post(A, '/bar/member/apply-price', { orderId: order1, cardId: cardV1 }), '再次勾选启用方案折扣')
  const sms1 = await sendMemberSms(A, cardV1)
  ok(await post(A, '/bar/member/pay', {
    orderId: order1, cardId: cardV1, amount: 21000, smsCode: sms1, requireSms: true, requestId: rid('mp1'),
  }), '会员卡按方案折扣后210元结清')

  const cardAfter = ok(await get(A, '/bar/member/find', { phone: phV1 }), '复查V1卡余额')
  assert.equal(cardAfter.principalBalance, 29000, '原500元 - 210元 = 290元，精确到分')
})

test('4) #14 高级红线：分类方案折扣 + 团购不参与 + 同活动防自我折上折 + 停用方案安全降级 + V0默认不打折', async () => {
  const levels = ok(await get(A, '/bar/member/levels'), '取当前等级')
  const v1PromoId = levels.find((x) => x.levelCode === 'V1').discountPromoId
  const v2PromoId = levels.find((x) => x.levelCode === 'V2').discountPromoId

  // 1) 分类级方案折扣（V2：威士忌分类 9 折）+ 团购套餐不参与 + 非威士忌分类不参与
  const phV2 = `138${Date.now().toString().slice(-8)}`
  const cardV2 = ok(await post(A, '/bar/member/create', { phone: phV2, name: 'V2分类卡', levelCode: 'V2' }), '建V2卡')
  ok(await post(A, '/bar/member/topup', { cardId: cardV2, principal: 50000, gift: 0, payMethod: CASH, requestId: rid('tp2') }), 'V2充500')

  const tbl2 = nextTable()
  const order2 = await openTable(A, tbl2)
  ok(await post(A, '/bar/order/place', {
    orderId: order2,
    items: [
      { productId: p10000, quantity: 1 }, // 威士忌 ¥100 → 9折省 ¥10
      { productId: p15000, quantity: 1 }, // 威士忌 ¥150 → 9折省 ¥15
      { productId: p5000, quantity: 1 },  // 啤酒 ¥50 → 不参与 省 ¥0
      { grouponId: grouponSetId, quantity: 1 }, // 团购套餐 → 不参与 省 ¥0
    ],
    requestId: rid('add2'),
  }), '下单两威士忌一啤酒一团购套餐')

  const prevV2 = ok(await get(A, '/bar/member/pay-preview', { orderId: order2, cardId: cardV2 }), 'V2分类方案预览')
  assert.equal(prevV2.levelPromoId, v2PromoId)
  assert.equal(prevV2.levelPromoMatchedCount, 2, '仅 2 行威士忌命中分类范围，啤酒与团购均不计入')
  assert.equal(prevV2.potentialMemberPriceOff, 2500, '威士忌 ¥100+¥150=¥250 九折精确省 2500 分')

  // 2) 防同活动自我折上折：创建 stackWithMember=true 的 8 折活动，同时绑为 V4 方案折扣并手工挂在订单上
  const promoSelf = ok(await post(A, '/bar/promo/create', {
    name: '同享自叠测试8折',
    type: 1,
    rate: 80,
    productIds: [p10000],
    stackWithMember: true,
    allowCashier: true,
  }), '建stackWithMember=true的8折活动')
  const updatedLevels = [
    ...levels.filter((x) => x.levelCode !== 'V4'),
    { levelCode: 'V4', name: '黑钻测试', upgradeMode: 0, upgradeThreshold: 0, priceType: 0, discountRate: 100, discountMode: 1, discountPromoId: promoSelf, deductMode: 1, enabled: true },
  ]
  ok(await post(A, '/bar/member/levels-save', { levels: updatedLevels }), '增加V4挂同一活动')

  const phV4 = `135${Date.now().toString().slice(-8)}`
  const cardV4 = ok(await post(A, '/bar/member/create', { phone: phV4, name: 'V4自叠测试卡', levelCode: 'V4' }), '建V4卡')
  ok(await post(A, '/bar/member/topup', { cardId: cardV4, principal: 50000, gift: 0, payMethod: CASH, requestId: rid('tp4') }), 'V4充500')

  const tbl3 = nextTable()
  const order3 = await openTable(A, tbl3)
  ok(await post(A, '/bar/order/place', { orderId: order3, items: [{ productId: p10000, quantity: 1 }], requestId: rid('add3') }), '下单麦卡伦100元')
  // 先手工应用 promoSelf（活动已折 ¥20）
  ok(await post(A, '/bar/promo/apply', { orderId: order3, promoId: promoSelf }), '订单挂同一活动8折')
  // 再勾选 V4 方案折扣（同一 promoSelf）：严禁与自身折上折！
  const qSelf = ok(await post(A, '/bar/member/apply-price', { orderId: order3, cardId: cardV4 }), '再绑V4同一方案')
  assert.equal(qSelf.promoOff, 2000, '原活动优惠 2000 分保持不变')
  assert.equal(qSelf.memberPriceOff, 0, '同一活动严禁与自身折上折（必须为 0 分，绝不可再折 1600 分）')
  assert.equal(qSelf.normalDue, 8000, '最终应收严守 8000 分而非 6400 分')

  // 3) 停用方案折扣后安全降级（不崩溃、返回 unavailable、优惠为 0）
  ok(await post(A, '/bar/promo/enable', { id: v1PromoId, enabled: false }), '停用V1关联活动折扣')
  const phV1b = `134${Date.now().toString().slice(-8)}`
  const cardV1b = ok(await post(A, '/bar/member/create', { phone: phV1b, name: 'V1停用测试', levelCode: 'V1' }), '建V1测试卡')
  ok(await post(A, '/bar/member/topup', { cardId: cardV1b, principal: 50000, gift: 0, payMethod: CASH, requestId: rid('tp1b') }), '充500')
  const tbl4 = nextTable()
  const order4 = await openTable(A, tbl4)
  ok(await post(A, '/bar/order/place', { orderId: order4, items: [{ productId: p10000, quantity: 1 }], requestId: rid('add4') }), '下单麦卡伦')
  const prevDisabled = ok(await get(A, '/bar/member/pay-preview', { orderId: order4, cardId: cardV1b }), '停用方案后预览')
  assert.equal(prevDisabled.levelDiscountMode, 1)
  assert.equal(prevDisabled.levelPromoAvailable, false)
  assert.equal(prevDisabled.potentialMemberPriceOff, 0, '停用的方案折扣不得继续打折')

  // 4) V0 默认 100% 不打折
  const phV0 = `133${Date.now().toString().slice(-8)}`
  const cardV0 = ok(await post(A, '/bar/member/create', { phone: phV0, name: 'V0普通卡', levelCode: 'V0' }), '建V0卡')
  ok(await post(A, '/bar/member/topup', { cardId: cardV0, principal: 50000, gift: 0, payMethod: CASH, requestId: rid('tp0') }), 'V0充500')
  const prevV0 = ok(await get(A, '/bar/member/pay-preview', { orderId: order4, cardId: cardV0 }), 'V0预览')
  assert.equal(prevV0.levelDiscountMode, 0)
  assert.equal(prevV0.levelDiscountRate, 100)
  assert.equal(prevV0.potentialMemberPriceOff, 0, 'V0 默认 100% 不打折')
})

test('5) #14 L3 金融与权限全量红线：卡级同步/停用不复活/时段与渠道门禁/关联活动禁篡改/防预览虚假折上折/零余额禁白嫖/满减券防误摘', async () => {
  const levelsNow = ok(await get(A, '/bar/member/levels'), '取当前会员等级')
  const v2PromoId = levelsNow.find((x) => x.levelCode === 'V2').discountPromoId
  const v4PromoId = levelsNow.find((x) => x.levelCode === 'V4').discountPromoId

  // 1) 等级切换同步卡折扣率 + 保留单卡定制折扣 + 停用等级不复活旧固定折
  const phFollow = `132${Date.now().toString().slice(-8)}`
  const phCustom = `131${Date.now().toString().slice(-8)}`
  const cardFollow = ok(await post(A, '/bar/member/create', { phone: phFollow, name: '跟随等级卡', levelCode: 'V1' }), '建V1跟随卡')
  const cardCustom = ok(await post(A, '/bar/member/create', { phone: phCustom, name: '单卡定制75折', levelCode: 'V1', discountRate: 75 }), '建V1单卡75折')
  ok(await post(A, '/bar/member/topup', { cardId: cardFollow, principal: 50000, gift: 0, payMethod: CASH, requestId: rid('tpF') }), '跟随卡充500')
  ok(await post(A, '/bar/member/topup', { cardId: cardCustom, principal: 50000, gift: 0, payMethod: CASH, requestId: rid('tpC') }), '定制卡充500')

  // 将 V1 从方案折扣切为固定 85 折，并将 V3（原固定 85 折）设为停用 enabled=false
  const sw1 = levelsNow.map((x) => {
    if (x.levelCode === 'V1') return { ...x, discountMode: 0, discountPromoId: null, discountRate: 85 }
    if (x.levelCode === 'V3') return { ...x, enabled: false }
    return x
  })
  ok(await post(A, '/bar/member/levels-save', { levels: sw1 }), 'V1切固定85折且停用V3')

  const fAfter1 = ok(await get(A, '/bar/member/find', { phone: phFollow }), '查跟随卡')
  const cAfter1 = ok(await get(A, '/bar/member/find', { phone: phCustom }), '查定制卡')
  assert.equal(fAfter1.discountRate, 85, '跟随等级的旧卡须自动同步到最新固定折扣 85%')
  assert.equal(cAfter1.discountRate, 75, '单卡显式定制 75% 须保留不被等级切换冲掉')

  // 再将 V1 改回 100% 不打折，跟随卡须回到 100%，定制卡仍保留 75%
  const sw2 = sw1.map((x) => (x.levelCode === 'V1' ? { ...x, discountRate: 100 } : x))
  ok(await post(A, '/bar/member/levels-save', { levels: sw2 }), 'V1切回100%不打折')
  const fAfter2 = ok(await get(A, '/bar/member/find', { phone: phFollow }), '复查跟随卡')
  const cAfter2 = ok(await get(A, '/bar/member/find', { phone: phCustom }), '复查定制卡')
  assert.equal(fAfter2.discountRate, 100, 'V1 切回 100% 后跟随卡须回到 100%')
  assert.equal(cAfter2.discountRate, 75, '单卡定制 75% 仍须保留')

  // 停用等级 V3 的卡不得复活旧固定 85 折
  const phV3 = `137${Date.now().toString().slice(-8)}`
  const cardV3 = ok(await post(A, '/bar/member/create', { phone: phV3, name: 'V3停用验证卡', levelCode: 'V3' }), '建V3卡')
  ok(await post(A, '/bar/member/topup', { cardId: cardV3, principal: 50000, gift: 0, payMethod: CASH, requestId: rid('tp3d') }), 'V3充500')
  const tbl5 = nextTable()
  const order5 = await openTable(A, tbl5)
  ok(await post(A, '/bar/order/place', { orderId: order5, items: [{ productId: p10000, quantity: 1 }], requestId: rid('add5') }), '下单麦卡伦')
  const prevV3Disabled = ok(await get(A, '/bar/member/pay-preview', { orderId: order5, cardId: cardV3 }), '停用等级V3预览')
  assert.equal(prevV3Disabled.levelDiscountRate, 100, '已停用等级严禁复活历史固定折扣')
  assert.equal(prevV3Disabled.potentialMemberPriceOff, 0, '已停用等级潜在折扣必须为 0')

  // 2) 方案折扣渠道与日期门禁：allowCashier=false 与 过期 validEndDate 均须返回 unavailable 且折让为 0
  const promoNoCashier = ok(await post(A, '/bar/promo/create', {
    name: '仅扫码不可收银7折',
    type: 1,
    rate: 70,
    productIds: [p10000],
    allowScan: true,
    allowCashier: false,
  }), '建禁收银端7折方案')
  const promoExpired = ok(await post(A, '/bar/promo/create', {
    name: '已过期历史6折',
    type: 1,
    rate: 60,
    productIds: [p10000],
    allowCashier: true,
    validStartDate: '2020-01-01',
    validEndDate: '2020-01-02',
  }), '建过期6折方案')

  const sw3 = [
    ...sw2.filter((x) => x.levelCode !== 'V5' && x.levelCode !== 'V6'),
    { levelCode: 'V5', name: '禁收银方案等级', upgradeMode: 0, upgradeThreshold: 0, priceType: 0, discountRate: 100, discountMode: 1, discountPromoId: promoNoCashier, deductMode: 1, enabled: true },
    { levelCode: 'V6', name: '过期方案等级', upgradeMode: 0, upgradeThreshold: 0, priceType: 0, discountRate: 100, discountMode: 1, discountPromoId: promoExpired, deductMode: 1, enabled: true },
  ]
  ok(await post(A, '/bar/member/levels-save', { levels: sw3 }), '增加V5和V6验证门禁')

  const phV5 = `151${Date.now().toString().slice(-8)}`
  const phV6 = `152${Date.now().toString().slice(-8)}`
  const cardV5 = ok(await post(A, '/bar/member/create', { phone: phV5, name: 'V5卡', levelCode: 'V5' }), '建V5卡')
  const cardV6 = ok(await post(A, '/bar/member/create', { phone: phV6, name: 'V6卡', levelCode: 'V6' }), '建V6卡')
  ok(await post(A, '/bar/member/topup', { cardId: cardV5, principal: 50000, gift: 0, payMethod: CASH, requestId: rid('tp5') }), 'V5充500')
  ok(await post(A, '/bar/member/topup', { cardId: cardV6, principal: 50000, gift: 0, payMethod: CASH, requestId: rid('tp6') }), 'V6充500')

  const prevV5 = ok(await get(A, '/bar/member/pay-preview', { orderId: order5, cardId: cardV5 }), 'V5禁收银方案预览')
  assert.equal(prevV5.levelPromoAvailable, false, 'allowCashier=false 的方案折扣在收银端必须不可用')
  assert.equal(prevV5.potentialMemberPriceOff, 0)

  const prevV6 = ok(await get(A, '/bar/member/pay-preview', { orderId: order5, cardId: cardV6 }), 'V6过期方案预览')
  assert.equal(prevV6.levelPromoAvailable, false, '已过期的方案折扣必须不可用')
  assert.equal(prevV6.potentialMemberPriceOff, 0)

  // 3) 会员等级关联活动治理：非店主 promo_mgr 严禁篡改/启停/删除已绑会员等级的活动；店主删除前也须先解绑
  const posPromoMgrId = ok(await post(A, '/bar/staff/position-create', {
    name: '活动运营主管',
    canVoid: false, canGift: false, giftLimited: false, discountFloor: 80,
    canRefund: false, canShift: false, canCash: true, canSeeSales: false, canSeeBooks: false, canPromo: true, canAdmin: true,
    extPerms: { workbenchModules: ['promo_mgr'] },
  }), '建活动运营主管岗位')
  const promoMgr = await addStaff(A, '活动小李', {}, posPromoMgrId)

  const nonOwnerEdit = await post(promoMgr, '/bar/promo/update', {
    id: v2PromoId, name: '私改低折', type: 1, rate: 10, categoryIds: [catWhisky], allowCashier: true,
  })
  assert.notEqual(nonOwnerEdit.code, 0, '非店主活动管理员严禁修改已被会员等级绑定的方案折扣')

  const nonOwnerToggle = await post(promoMgr, '/bar/promo/enable', { id: v2PromoId, enabled: false })
  assert.notEqual(nonOwnerToggle.code, 0, '非店主活动管理员严禁停用已被会员等级绑定的方案折扣')

  const ownerDelLinked = await post(A, '/bar/promo/delete', { id: v2PromoId })
  assert.notEqual(ownerDelLinked.code, 0, '已被会员等级绑定的活动折扣解绑前严禁删除')

  // 4) usableFor 候选活动预览防自我折上折虚假报价（不把同一方案算两次给出 ¥64 幻觉价）
  const phV4b = `153${Date.now().toString().slice(-8)}`
  const cardV4b = ok(await post(A, '/bar/member/create', { phone: phV4b, name: 'V4预览卡', levelCode: 'V4' }), '建V4预览卡')
  ok(await post(A, '/bar/member/topup', { cardId: cardV4b, principal: 50000, gift: 0, payMethod: CASH, requestId: rid('tp4b') }), 'V4充500')
  const tbl6 = nextTable()
  const order6 = await openTable(A, tbl6)
  ok(await post(A, '/bar/order/place', { orderId: order6, items: [{ productId: p10000, quantity: 1 }], requestId: rid('add6') }), '下单麦卡伦100元')
  // 先绑 V4 会员方案折扣（¥100 → 省 ¥20，实付 ¥80）
  const q6 = ok(await post(A, '/bar/member/apply-price', { orderId: order6, cardId: cardV4b }), '先绑V4方案折扣')
  assert.equal(q6.memberPriceOff, 2000)
  assert.equal(q6.normalDue, 8000)
  // 再查可用活动列表：同一条 promoSelf 的预测折让绝不得宣称再多省（不应再出现 ¥64 幻觉报价）
  const usable6 = ok(await get(A, '/bar/promo/usable', { orderId: order6 }), '查已绑V4方案后的可用活动列表')
  const selfOffer = usable6.find((x) => x.id === v4PromoId)
  assert.ok(selfOffer, '应在可用列表中查到 promoSelf')
  assert.ok(!String(selfOffer.hint || '').includes('¥64'), `同活动预览提示不得出现自我折上折 ¥64 幻觉价：${selfOffer.hint}`)
  assert.ok((selfOffer.off || 0) <= 2000, '同活动自身预览折让不得超过 2000 分')

  // 5) 零余额防白嫖：0 元卡 pay-preview 必须返回 maxPayable=0 且 canToggleMemberDiscount=false
  const phZero = `155${Date.now().toString().slice(-8)}`
  const cardZero = ok(await post(A, '/bar/member/create', { phone: phZero, name: '零余额V2卡', levelCode: 'V2' }), '建零余额V2卡')
  const prevZero = ok(await get(A, '/bar/member/pay-preview', { orderId: order5, cardId: cardZero }), '零余额V2卡预览')
  assert.equal(prevZero.maxPayable, 0, '零余额卡可扣上限应为 0')
  assert.equal(prevZero.canToggleMemberDiscount, false, '零余额卡不得触发自动勾选/白嫖会员折扣')

  // 6) wouldDropVoucher 满减代金券保护：本单已核销满 ¥200 减 ¥50 代金券，V2 方案折扣会将消费降到 ¥180 触发脱门槛 → 预览必须返回 wouldDropVoucher=true
  const phV2v = `156${Date.now().toString().slice(-8)}`
  const cardV2v = ok(await post(A, '/bar/member/create', { phone: phV2v, name: 'V2代金券保护卡', levelCode: 'V2' }), '建V2券保护卡')
  ok(await post(A, '/bar/member/topup', { cardId: cardV2v, principal: 50000, gift: 0, payMethod: CASH, requestId: rid('tpV2v') }), '充500')
  const tplThresh = ok(await post(A, '/bar/member/coupon-template-save', {
    name: '满200减50门槛券', couponType: 2, totalStock: 50, faceValue: 5000,
    validMode: 2, delayValue: 0, delayUnit: 1, validDays: 30,
    thresholdMode: 1, thresholdAmount: 20000, maxPerTable: 1,
    allowScan: true, allowWaiter: true, allowCashier: true, enabled: true,
  }), '建满200减50代金券模板')
  ok(await post(A, '/bar/member/coupon-issue', {
    cardIds: [cardV2v], items: [{ templateId: tplThresh, quantity: 1 }], requestId: rid('issV2v'),
  }), '发满减券')
  const csV2v = ok(await get(A, '/bar/member/coupons', { phone: phV2v }), '查满减券')
  const threshCode = csV2v.find((c) => c.templateId === tplThresh && c.status === 0)?.code
  assert.ok(threshCode, '应找到刚派发的满减券码')

  const tbl7 = nextTable()
  const order7 = await openTable(A, tbl7)
  ok(await post(A, '/bar/order/place', { orderId: order7, items: [{ productId: p10000, quantity: 2 }], requestId: rid('add7') }), '下单麦卡伦×2共200元')
  ok(await post(A, '/bar/member/coupon-redeem-voucher', { orderId: order7, code: threshCode }), '先核销满200减50券')
  const prevVoucherDrop = ok(await get(A, '/bar/member/pay-preview', { orderId: order7, cardId: cardV2v }), '核销满减券后预览V2折扣')
  assert.equal(prevVoucherDrop.wouldDropVoucher, true, '启用方案折扣将导致满减券脱门槛失效时，preview 必须返回 wouldDropVoucher=true')

  // 7) applyMemberPrice + autoLower 联动：设人工减免后再启会员折扣，应收不越界且准确联动
  const tbl8 = nextTable()
  const order8 = await openTable(A, tbl8)
  ok(await post(A, '/bar/order/place', { orderId: order8, items: [{ productId: p10000, quantity: 1 }], requestId: rid('add8') }), '下单麦卡伦100元')
  ok(await post(A, '/bar/pay/discount', { orderId: order8, discountRate: 100, reduceAmount: 500 }), '先手工减免5元')
  const q8 = ok(await post(A, '/bar/member/apply-price', { orderId: order8, cardId: cardV2v }), '再启用V2九折方案')
  assert.equal(q8.memberPriceOff, 1000, 'V2威士忌分类9折应省1000分')
  assert.equal(q8.normalDue, 8500, '10000 - 1000(方案折扣) - 500(手工减免) = 8500分')
})
