// 【接口 · 登录】登录、我是谁（loadMe）、改密码。
import { request } from '@/utils/request'
import { canSkipOldPwd, me, noPerms, noteBizDate, pendingPassword, sessionGen, setSession, setStaleLoader, setTokens } from '@/utils/session'
import type { Perms } from '@/utils/session'

// ---------- 登录、我是谁、改密码 ----------
export interface ShopChoice {
  shopCode: string
  shopName: string
}

export interface LoginResult {
  userId: number
  accessToken: string
  refreshToken: string
  /** 登录到了哪家店 */
  tenantId: number
  /** 平台管理员 */
  platform: boolean
  /** 要先改密码：店主或管后台的人建的账号、给他重设过密码的。为真时先进改密码页，改好才往下走 */
  mustChangePassword: boolean
  /** 通过短信/微信手机号登录且需首设密码时为真，改密页可免填未知原密码 */
  canSetPwdWithoutOld?: boolean
  /** 多店选店时回传的一次性凭证（sms-login / wx-phone-login） */
  pickToken?: string | null
  /** 多店匹配时下发的脱敏门店列表 */
  shops?: ShopChoice[] | null
}

export interface AuthSmsSendResult {
  expiresIn: number
  mockCode?: string | null
}

export interface ShopLookupOption {
  id: number
  name: string
}

export interface ShopLookupResult {
  shopCode: string
  shopName: string
  depts: ShopLookupOption[]
  positions: ShopLookupOption[]
  /** 1.6.0 #19：通过职位注册码扫码进入且验签通过时为 true，前端锁定企业号与职位不可修改 */
  positionLocked?: boolean
  lockedPositionId?: number | null
  lockedPositionName?: string | null
  /** 1.6.0 #19 Carbon P1-3：受限部门主管签发职位码时同步锁定归属部门 */
  deptLocked?: boolean
  lockedDeptId?: number | null
  lockedDeptName?: string | null
}
/** 我是谁（/bar/shop/me） */
export interface MeInfo {
  shopId: number
  shopName: string
  /** 1.6.0 #9：6 位门店企业号 */
  shopCode?: string
  userId: number
  nickname: string
  owner: boolean
  platform: boolean
  /** 平台进店：只能看 */
  readOnly: boolean
  /** 要先改密码 */
  mustChangePassword: boolean
  perms: Perms
  /** 这家店开了哪些增值模块 */
  modules: string[]
  /** 开过、现在关着的增值模块（从没开过的不在里面）。存酒关了还能查能取，导航照样有"存酒"（只读） */
  modulesOff: string[]
  /** 今天的营业日，形如 2026-11-29 */
  bizDate: string
  /** 0.8.0 #14 付款后是否默认自动清台（false=不默认清台，true=自动清台） */
  autoClearAfterPay?: boolean
  /** 0.9.6 #4 未结订单超时自动取消分钟数（0=关闭，默认 10） */
  unpaidCancelMinutes?: number
  /** 1.0.0 Batch 1（2A）：本店待处理孤儿单数量 */
  orphanCount?: number
  /** 1.0.0 Batch 2（3A）：订阅到期但仍有正余额老会员卡的只读/消费/退卡保护期 */
  memberBalanceGrace?: boolean
  /** 1.1.0 Batch 1：点单桌台显示金额总开关、桌台 6 态色卡、自动抹零档位、门店长按默认 */
  showTableAmount?: boolean
  tableColors?: Record<string, string>
  wipeMode?: number
  longPressEnterTable?: boolean
}

function applyLoginSession(data: LoginResult, rawPassword = ''): LoginResult {
  setSession({ accessToken: data.accessToken, refreshToken: data.refreshToken, tenantId: data.tenantId })
  const mustChangePassword = !!data.mustChangePassword
  me.mustChangePassword = mustChangePassword
  pendingPassword.value = mustChangePassword && rawPassword ? rawPassword : ''
  canSkipOldPwd.value = !!(mustChangePassword && data.canSetPwdWithoutOld)
  return { ...data, mustChangePassword }
}

/**
 * 登录。要先改密码的（mustChangePassword），刚填的密码顺手放进 pendingPassword（只在内存里），
 * 改密码页拿它当"原密码"，不用再填一遍。支持传 shopName 或 { shopCode, shopName }
 */
export async function login(
  username: string,
  password: string,
  shop?: string | { shopCode?: string; shopName?: string },
): Promise<LoginResult> {
  const shopName = typeof shop === 'string' ? shop : shop?.shopName
  const shopCode = typeof shop === 'string' ? undefined : shop?.shopCode
  const data = await request<LoginResult>(
    'POST',
    '/bar/auth/login',
    { username, password, shopCode: shopCode || undefined, shopName: shopName || undefined },
    { auth: false },
  )
  return applyLoginSession(data, password)
}

/** 1.3.0 Slice 6B：发送登录短信验证码 */
export async function sendSmsLoginCode(phone: string): Promise<AuthSmsSendResult> {
  return request<AuthSmsSendResult>('POST', '/bar/auth/sms-login-send', { phone }, { auth: false })
}

/** 1.3.0 Slice 6B：手机验证码登录（含多店一次性 pickToken 选店闭环） */
export async function smsLogin(body: {
  phone?: string
  code?: string
  shopCode?: string
  shopName?: string
  pickToken?: string
}): Promise<LoginResult> {
  const data = await request<LoginResult>('POST', '/bar/auth/sms-login', body, { auth: false })
  return applyLoginSession(data, '')
}

/** 1.3.0 Slice 6B：微信小程序一键手机号登录（未配置企业微信时返回明确提示码） */
export async function wxPhoneLogin(body: {
  code?: string
  phoneCode?: string
  shopCode?: string
  shopName?: string
  pickToken?: string
}): Promise<LoginResult> {
  const data = await request<LoginResult>('POST', '/bar/auth/wx-phone-login', body, { auth: false })
  return applyLoginSession(data, '')
}

/** 1.3.0 Slice 6B & 1.6.0 #19：凭企业号或紧凑 scene 查询脱敏门店、部门与职位（带职位码签名/scene 时后端验签并锁定职位/部门） */
export async function lookupShopByCode(
  shopCode?: string | null,
  positionId?: number | null,
  posSig?: string | null,
  scene?: string | null,
): Promise<ShopLookupResult> {
  const params: Record<string, any> = {}
  if (shopCode && shopCode.trim()) params.shopCode = shopCode.trim()
  if (positionId != null && positionId > 0) params.positionId = positionId
  if (posSig && posSig.trim()) params.posSig = posSig.trim()
  if (scene && scene.trim()) params.scene = scene.trim()
  return request<ShopLookupResult>('GET', '/bar/auth/shop-lookup', params, { auth: false })
}

/** 1.3.0 Slice 6B：员工自主注册发送短信验证码 */
export async function sendStaffRegisterSms(phone: string): Promise<AuthSmsSendResult> {
  return request<AuthSmsSendResult>('POST', '/bar/auth/staff-register-sms', { phone }, { auth: false })
}

/** 1.3.0 Slice 6B & 1.4.0 #15 & 1.6.0 #19：提交员工自主注册入职申请（smsCode 非必填，留空不绑微信；扫码注册带 scene/posSig 防篡改） */
export async function submitStaffRegister(body: {
  shopCode?: string
  nickname: string
  mobile: string
  smsCode?: string
  deptId?: number | null
  positionId?: number | null
  wxCode?: string
  posSig?: string
  scene?: string
}): Promise<number> {
  return request<number>('POST', '/bar/auth/staff-register', body, { auth: false })
}

// 发出去的第几次、已经用上的是第几次："我是谁"先发后到的旧结果不盖掉新的
export let meSent = 0
export let meApplied = 0

/**
 * 我是谁、在哪家店、能做什么、开了哪些模块、要不要先改密码、今天的营业日。
 * "这台是我自己的"（me.ownDevice）不在这里取：它是这台设备上记的，跟着账号现读。
 * 碰壁以后的重取（markStale）也走这里
 */
export async function loadMe() {
  const sent = ++meSent
  const gen = sessionGen()
  const data = await request<MeInfo>('GET', '/bar/shop/me')
  // 取的这一会儿换了人（退出、重新登录），或者后发的已经先回来了：这一份不要
  if (gen !== sessionGen() || sent < meApplied) return me
  meApplied = sent
  Object.assign(me, data, {
    shopName: data?.shopName || '',
    shopCode: data?.shopCode || '',
    nickname: data?.nickname || '',
    owner: !!data?.owner,
    platform: !!data?.platform,
    readOnly: !!data?.readOnly,
    mustChangePassword: !!data?.mustChangePassword,
    // 后端没回的那几样按"不能"算，不留上一个人、上一次的
    perms: { ...noPerms(), ...(data?.perms || {}) },
    modules: data?.modules || [],
    modulesOff: data?.modulesOff || [],
    loaded: true
  })
  noteBizDate(data?.bizDate)
  return me
}
setStaleLoader(loadMe)

/**
 * 改密码回的：改好以后这个账号以前的登录都作废了（别的手机、电脑上的掉线），这台换用这一份新凭证。
 * 原来只有被要求先改密码的人才作废、才回；2026-12-01（小事 2）起自己想改的也一样。老后端回的是空，就接着用原来的
 */
export interface PasswordResult {
  accessToken: string | null
  refreshToken: string | null
  expiresTime: number | null
}

/**
 * 自己改密码，人人能用（店主也能）。原密码由后端核对，不对报"原密码不对"；新密码 6 到 16 位，不能跟原来一样（报"新密码不能跟原来的一样"）。
 * 改好以后不用再"先改密码"，pendingPassword 也清掉。
 * 改好以后，后端把这个账号以前的登录都作废（别的手机、电脑上的都掉线），回一份新凭证，这里换上接着用，正在改的这台不掉。
 * 被要求先改密码的（别人给他建的账号、重设的密码，临时密码别人也知道）一直是这样；自己想改的 2026-12-01（小事 2）起也这样
 */
export async function changePassword(oldPassword: string, newPassword: string) {
  const r = await request<PasswordResult | null>('POST', '/bar/auth/password', { oldPassword: oldPassword || undefined, newPassword })
  if (r?.accessToken && r.refreshToken) setTokens(r.accessToken, r.refreshToken)
  me.mustChangePassword = false
  pendingPassword.value = ''
  canSkipOldPwd.value = false
  return r
}

/** 公用机切回店主视图前二次验密（错 5 次锁 15 分钟，不锁店主正常登录） */
export async function verifyOwnPassword(password: string): Promise<boolean> {
  return request<boolean>('POST', '/bar/auth/verify-password', { password })
}
