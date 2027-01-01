// 1.1.0 Batch 1：门店设置、经营参数升级、22 项短信开关与短信记录接口（独立放在 sub-manage 分包，0 占主包体积）
import { request } from '@/utils/request'
import { uploadPhoto } from '@/utils/upload'
import type { PhotoSaved } from '@/utils/upload'

export interface TimeSlot {
  start: string
  end: string
}

export interface ShopMediaDTO {
  bannerUrls: string[]
  doorUrl?: string | null
  logoUrl?: string | null
  bizLicenseUrl?: string | null
  foodLicenseUrl?: string | null
}

export interface ShopProfileDTO {
  shopCode?: string | null
  shopName: string
  shortName?: string | null
  contactPhone?: string | null
  complaintPhone?: string | null
  address?: string | null
  latitude?: number | null
  longitude?: number | null
  openWeekdays: number[]
  openTimeSlots: TimeSlot[]
  notice?: string | null
  media: ShopMediaDTO
  openNow?: boolean
  openHoursText?: string
}

export interface ShopParamsDTO {
  floatAmount: number
  autoClearAfterPay: boolean
  unpaidCancelMinutes: number
  wipeMode: number
  wipeScanEnabled: boolean
  wipePosEnabled: boolean
  allowDeleteProduct: boolean
  allowChannelRefund: boolean
  voidApprovalEnabled: boolean
  swapApprovalEnabled: boolean
  showTableAmount: boolean
  postpayAllowCancel: boolean
  tableColors: Record<string, string>
  longPressEnterTable: boolean
  autoClearEnabled: boolean
  autoClearTime?: string | null
  autoDailyCloseEnabled: boolean
  autoDailyCloseTime?: string | null
  wineAutoStockIn: boolean
  autoStockDocOnDailyClose: boolean
}

export interface SmsConfigDTO {
  memberSpendVerify: boolean
  memberCouponVerify: boolean
  reserveOkGuest: boolean
  reserveOkStaff: boolean
  reserveArriveGuest: boolean
  reserveArriveStaff: boolean
  memberTopup: boolean
  memberAdminAdjust: boolean
  memberSpend: boolean
  memberTopupCoupon: boolean
  memberManualCoupon: boolean
  creditSignGuest: boolean
  creditRepayGuest: boolean
  voucherRedeemGuest: boolean
  wineTakeVerify: boolean
  wineStoreNotify: boolean
  wineStoreShowDetail: boolean
  wineTakeNotify: boolean
  wineTakeShowDetail: boolean
  wineExtendNotify: boolean
  wineExpireRemind: boolean
  remindDays: string
  remindHour: number
}

export interface FullShopSettingDTO {
  profile: ShopProfileDTO
  params: ShopParamsDTO
  smsConfig: SmsConfigDTO
}

export interface SmsLogRow {
  id: number
  bizType: string
  bizLabel?: string
  phoneMask: string
  phoneTail: string
  content: string
  status: number
  channel?: string
  errorMsg?: string
  sentAt?: any
  createTime?: any
}

export interface SmsLogPageResp {
  list: SmsLogRow[]
  total: number
}

export const getFullShopSetting = () => request<FullShopSettingDTO>('GET', '/bar/shop-setting/full')
export const saveShopProfile = (body: ShopProfileDTO) => request<boolean>('POST', '/bar/shop-setting/profile', body)
export const saveShopParams = (body: ShopParamsDTO) => request<boolean>('POST', '/bar/shop-setting/params', body)
export const saveShopSmsConfig = (body: SmsConfigDTO) => request<boolean>('POST', '/bar/shop-setting/sms-config', body)
export const uploadShopMedia = (filePath: string): Promise<PhotoSaved> => uploadPhoto('/bar/shop-setting/media-upload', filePath)

export const getSmsLogTypes = () => request<{ code: string; label: string }[]>('GET', '/bar/shop-setting/sms-log/types')
export const getSmsLogPage = (params: { bizType?: string; phoneTail?: string; status?: number | null; pageNo?: number; pageSize?: number }) =>
  request<SmsLogPageResp>('GET', '/bar/shop-setting/sms-log/page', {
    bizType: params.bizType || undefined,
    phoneTail: params.phoneTail || undefined,
    status: params.status != null ? params.status : undefined,
    pageNo: params.pageNo || 1,
    pageSize: params.pageSize || 20,
  })

// ---------- 1.5.0 Slice 4（#12）一键补日结接口（独立放在 sub-manage，0 占主包） ----------

export const EOD_BLOCKED_CODE = 1100008030
export const EOD_CASH_REQUIRED_CODE = 1100008031
export const EOD_CATCHUP_DATE_INVALID_CODE = 1100008033
export const EOD_SHIFT_CHANGED_CODE = 1100008007
export const EOD_REQUEST_ID_REUSED_CODE = 1100017001

export interface CatchupCheckResp {
  hasOpenShift: boolean
  openShiftId: number | null
  openShiftFloatFen: number | null
  bizDate: string
  /** 1.5.0 L3+ P0-1：待补结起始营业日（最早未日结日，与 bizDate 解耦） */
  catchupFromBizDate?: string
  naturalBizDate?: string
  bizLagDays?: number
  preAdvanced?: boolean
  maxCatchupTargetDate?: string
  nextBizDateIfClosed?: string
  canDailyClose: boolean
  totalBlockerCount: number
  pendingApprovals: { id: number; tableNo: string; reqTypeLabel: string; reason: string }[]
  pendingStockChecks: { id: number; docNo: string; bizDate: string }[]
  unsettledTables: { source?: string; txnId?: number | null; tableNo: string; orderId: number; onTable?: boolean; quickOrder: boolean; reopened: boolean; canClose?: boolean; reason: string }[]
  pendingClearTables: { tableId: number; tableNo: string; reason: string }[]
  pendingTopups: { source: string; id: number; txnNo?: string; customerName?: string; canClose?: boolean; statusText: string }[]
}

export interface EodCatchupReq {
  targetDate?: string
  cashCountedFen?: number
  expectedShiftId?: number
  requestId?: string
}

export interface EodCatchupResp {
  anchorId: number | null
  fromBizDate: string
  toBizDate: string
  targetBizDate: string
  closedDays: number
  skippedDays: number
  activeDays: number
  emptyDays: number
  shiftId: number | null
  shiftClosed: boolean
  cashCountedFen: number | null
  cashExpectedFen: number | null
  cashDiffFen: number | null
  closedAt?: number | string | null
  alreadyDone: boolean
}

export const getEodCheckForCatchup = () => request<CatchupCheckResp>('GET', '/bar/shift/eod-check')

export const commitEodCatchup = (body: EodCatchupReq) => request<EodCatchupResp>('POST', '/bar/shift/eod-catchup', body)

export const closePendingChannelTopupForCatchup = (txnId: number) =>
  request<any>('POST', '/bar/pay/topup-channel-close', { txnId })
