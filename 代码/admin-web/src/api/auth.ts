import request from '@/api/http'

export interface Perms {
  owner: boolean
  positionName: string
  positionId: number | null
  canVoid: boolean
  canGift: boolean
  giftCap: number | null
  discountFloor: number
  canRefund: boolean
  canShift: boolean
  canCash?: boolean
  canSeeSales: boolean
  canSeeBooks: boolean
  canPromo: boolean
  canAdmin: boolean
  readOnly: boolean
}

export interface MeResp {
  shopId: number
  shopName: string
  userId: number
  nickname: string
  owner: boolean
  platform: boolean
  readOnly: boolean
  mustChangePassword: boolean
  perms?: Perms
  modules?: string[]
  modulesOff?: string[]
  bizDate?: string
  orphanCount?: number
  memberBalanceGrace?: boolean
  frozen?: boolean
  frozenReason?: string | null
}

export interface LoginResp {
  userId: number
  accessToken: string
  refreshToken: string
  expiresTime: string
  tenantId: number
  platform: boolean
  mustChangePassword: boolean
}

export interface UnlockSmsResp {
  expiresIn: number
  mockCode?: string | null
}

export interface PasswordResp {
  accessToken: string | null
  refreshToken: string | null
  expiresTime: string | null
}

/** 业务错误码常量 */
export const AUTH_CODES = {
  ACCOUNT_IN_MULTIPLE_SHOPS: 1100010000,
  LOGIN_LOCKED: 1100051010,
  WRONG_CREDENTIAL: 1002000000,
  PLATFORM_VIEW_ONLY: 1100007026,
  PLATFORM_VISIT_SHOP_ONLY: 1100007031
} as const

export const loginApi = (data: { username: string; password: string; shopName?: string }) =>
  request.post<LoginResp>('/bar/auth/login', data, { silent: true, skipAuth: true, skipVisitTenant: true })

export const unlockSmsSendApi = (phone: string) =>
  request.post<UnlockSmsResp>('/bar/auth/unlock-sms-send', { phone }, { silent: true, skipAuth: true, skipVisitTenant: true })

export const unlockBySmsApi = (data: { username: string; phone: string; code: string }) =>
  request.post<boolean>('/bar/auth/unlock-by-sms', data, { silent: true, skipAuth: true, skipVisitTenant: true })

export const changePasswordApi = (oldPassword: string, newPassword: string) =>
  request.post<PasswordResp>('/bar/auth/password', { oldPassword, newPassword }, { silent: true })

export const getMeApi = (skipVisitTenant = false) =>
  request.get<MeResp>('/bar/shop/me', undefined, { silent: true, skipVisitTenant })

export const logoutApi = () =>
  request.post<boolean>('/system/auth/logout', undefined, { silent: true, skipVisitTenant: true })
