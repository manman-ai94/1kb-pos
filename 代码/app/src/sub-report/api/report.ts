// 1.3.0 Slice 5A · sub-report 独立分包 API（0 占主包体积，所有金额字段单位均为后端整数「分」）
import { request } from '@/utils/request'
import { loadMe } from '@/api/bar/auth'
import { getSession, me, view } from '@/utils/session'
import { enforceColdStartPublicLock } from '@/utils/devicePrefs'

export type ReportReadyState = 'ok' | 'denied' | 'redirect' | 'error'

/** 校验当前登录账号是否具备指定报表模块查看权限（严格协同 view.boardData 与 workbenchModules 白名单） */
export function hasReportPerm(moduleIds: string[]): boolean {
  if (!me.loaded) return true
  if (!view.boardData) return false
  if (me.owner || me.readOnly) return true
  const wb = me.perms && me.perms.extPerms && Array.isArray(me.perms.extPerms.workbenchModules)
    ? me.perms.extPerms.workbenchModules
    : null
  return !wb || moduleIds.some((id) => wb.includes(id))
}

/**
 * 报表页入口异步守卫：
 * - 未登录直接跳回登录页；
 * - H5 刷新 / 冷启动直链（!me.loaded）自动懒补齐一次 loadMe() 再鉴权，防止店主刷新被误锁；
 * - 正常从工作台/看板进入时 me.loaded 已为 true，0 额外请求；公用平板锁屏态 (!view.boardData) 0 报表请求直拦。
 */
export async function ensureReportReady(moduleIds: string[]): Promise<ReportReadyState> {
  if (!getSession()) {
    uni.reLaunch({ url: '/pages/login/index' })
    return 'redirect'
  }
  if (!me.loaded) {
    try {
      await loadMe()
    } catch (_) {
      return 'error'
    }
    if (!me.loaded) return 'error'
    // 公用平板冷启自动回锁：防 H5 刷新/直链绕过回锁泄露账本，并同步执行首次登录强制改密锁
    enforceColdStartPublicLock(me.shopId, me.userId)
    if (me.mustChangePassword) {
      uni.reLaunch({ url: '/pages/password/index?first=1' })
      return 'redirect'
    }
  }
  return hasReportPerm(moduleIds) ? 'ok' : 'denied'
}

export interface BizMethodRow {
  payMethodId: number | null
  name: string
  legacyMethod: number
  grouponPlatform: number | null
  countInRev: boolean
  amount: number
  payCount: number
  refundAmount: number
}

export interface BizTopupChannelRow {
  method: number
  payMethodId: number | null
  label: string
  amount: number
  count: number
}

export interface BizReportResp {
  today: string
  fromDate: string
  toDate: string
  bizPeriodLabel: string
  turnover: number
  actualRev: number
  totalReceived: number
  cardTopup: number
  memberSpend: number
  memberPrincipalSpend: number
  memberGiftSpend: number
  wxRev: number
  aliRev: number
  cashRev: number
  meituanRev: number
  douyinRev: number
  grouponOtherRev: number
  groupRev: number
  otherRev: number
  nonRevAmount: number
  orderCount: number
  avgOrderAmount: number
  discountAmount: number
  rateOff: number
  reduceOff: number
  promoOff: number
  wipeOff: number
  memberPriceOff: number
  grouponOff: number
  giftCount: number
  giftAmount: number
  voidCount: number
  voidAmount: number
  refundCount: number
  refundAmount: number
  activeUnpaidCount: number
  activeUnpaidAmount: number
  unpaidCreditCount: number
  unpaidCreditAmount: number
  memberModuleOn: boolean
  revChannels: BizMethodRow[]
  customRevItems: BizMethodRow[]
  nonRevItems: BizMethodRow[]
  methodItems: BizMethodRow[]
  topupMethods: BizTopupChannelRow[]
}

export interface GoodsCategoryRow {
  id: number
  name: string
  itemCount: number
  totalQty: number
  grossAmount: number
  netAmount: number
  giftAmount: number
}

export interface GoodsItemRow {
  productId: number
  name: string
  categoryId: number
  categoryName: string
  combo: boolean
  comboSource: string | null
  soldQty: number
  giftQty: number
  couponQty: number
  totalQty: number
  grossAmount: number
  netAmount: number
  giftAmount: number
}

export interface GoodsSalesReportResp {
  today: string
  fromDate: string
  toDate: string
  bizPeriodLabel: string
  mode: 'sales' | 'output'
  itemType: 'all' | 'single' | 'combo'
  categoryRestricted: boolean
  totalGrossAmount: number
  totalNetAmount: number
  totalGiftAmount: number
  filteredGrossAmount: number
  filteredNetAmount: number
  filteredGiftAmount: number
  totalSoldQty: number
  totalGiftQty: number
  totalCouponQty: number
  totalQty: number
  categories: GoodsCategoryRow[]
  items: GoodsItemRow[]
}

export interface TableStatusSummary {
  totalConsumeAmount: number
  paidAmount: number
  pendingPayAmount: number
  postpayAmount: number
  prepayPendingAmount: number
  creditAmount: number
  refundedAmount: number
  totalTables: number
  openedTables: number
  openRateBp: number
  openRateText: string
  turnoverCount: number
  turnoverRateBp: number
  turnoverRateText: string
}

export interface TableStatusAreaRow {
  id: number
  name: string
  summary: TableStatusSummary
}

export interface TableStatusOrderItemRow {
  name: string
  quantity: number
  amount: number
  gifted: boolean
  voided: boolean
  prepayPending: boolean
  combo: boolean
}

export interface TableStatusOrderRow {
  orderId: number
  orderNo: string
  tableNo: string
  subNo: number
  openedAt: number | string | null
  closedAt: number | string | null
  status: number
  statusText: string
  staffName: string
  consumeAmount: number
  paidAmount: number
  pendingPayAmount: number
  postpayAmount: number
  prepayPendingAmount: number
  creditAmount: number
  refundedAmount: number
  payText: string
  items: TableStatusOrderItemRow[]
}

export interface TableStatusRow {
  tableId: number
  tableNo: string
  areaId: number
  areaName: string
  totalConsumeAmount: number
  paidAmount: number
  pendingPayAmount: number
  postpayAmount: number
  prepayPendingAmount: number
  creditAmount: number
  refundedAmount: number
  orderCount: number
  mainSittingCount: number
  turnoverCount: number
  subOrderCount: number
  guests: number
  orders: TableStatusOrderRow[]
}

export interface TableStatusReportResp {
  today: string
  date: string
  bizPeriodLabel: string
  summary: TableStatusSummary
  areas: TableStatusAreaRow[]
  tables: TableStatusRow[]
}

// ---------- #7 服务员业绩表 ----------

export interface WaiterTierRule {
  minAmount: number
  maxAmount: number | null
  rateBp: number
}

export interface WaiterPerfRow {
  staffId: number
  staffName: string
  owner: boolean
  staffNo: string
  deptId: number
  deptName: string
  deptPath: string
  orderCount: number
  itemCount: number
  amount: number
  commissionableAmount: number
  nonCommissionableAmount: number
  matchedTierRateBp: number | null
  tierCommission: number | null
  fixedCommission: number | null
  totalCommission: number | null
}

export interface WaiterZeroRow {
  staffId: number
  staffName: string
  staffNo: string
  deptId: number
  deptName: string
  deptPath: string
}

export interface WaiterTeamRow {
  deptId: number
  deptName: string
  fullPath: string
  parentId: number
  depth: number
  activeCount: number
  zeroCount: number
  memberCount: number
  orderCount: number
  itemCount: number
  amount: number
  commissionableAmount: number
  nonCommissionableAmount: number
  tierCommission: number | null
  fixedCommission: number | null
  totalCommission: number | null
  members: WaiterPerfRow[]
  zeroMembers: WaiterZeroRow[]
}

export interface WaiterPerfReportResp {
  today: string
  fromDate: string
  toDate: string
  bizPeriodLabel: string
  deptRestricted: boolean
  perfModuleOn: boolean
  showCommission: boolean
  tiers: WaiterTierRule[]
  total: WaiterPerfRow
  list: WaiterPerfRow[]
  teams: WaiterTeamRow[]
  zeroList: WaiterZeroRow[]
}

export interface WaiterDetailItemRow {
  orderId: number
  orderNo: string
  subNo: number
  settled: boolean
  bizDate: string
  orderedAt: number | string | null
  itemId: number
  productId: number | null
  productName: string
  combo: boolean
  soldQty: number
  netAmount: number
  commissionableAmount: number
  nonCommissionableAmount: number
  commissionable: boolean
  itemCommissionable: boolean
  k1Deducted: boolean
  commTag: string
  unitFixedCommission: number | null
  fixedCommission: number | null
}

export interface WaiterDetailTableRow {
  tableNo: string
  orderCount: number
  itemCount: number
  amount: number
  commissionableAmount: number
  nonCommissionableAmount: number
  fixedCommission: number | null
  items: WaiterDetailItemRow[]
}

export interface WaiterPerfDetailResp {
  today: string
  fromDate: string
  toDate: string
  bizPeriodLabel: string
  perfModuleOn: boolean
  showCommission: boolean
  staff: WaiterPerfRow
  tables: WaiterDetailTableRow[]
}

// ---------- #8 赠送报表 ----------

export interface GiftDetailItemRow {
  adjustId: number
  orderId: number | null
  orderNo: string
  productName: string
  quantity: number
  amount: number
  reason: string
  overGiftApproved: boolean
  operatedAt: number | string | null
}

export interface GiftTableCardRow {
  tableNo: string
  giftQty: number
  giftAmount: number
  orderCount: number
  tableConsumeAmount: number
  fullGift: boolean
  giftRatioBp: number | null
  giftRatioText: string
  giftItems: GiftDetailItemRow[]
  orders: TableStatusOrderRow[]
}

export interface GiftStaffRow {
  staffId: number
  staffName: string
  owner: boolean
  staffNo: string
  deptId: number
  deptName: string
  monthlyGiftCap: number | null
  totalGiftQty: number
  totalGiftAmount: number
  tableCount: number
  tables: GiftTableCardRow[]
}

export interface GiftReportResp {
  today: string
  fromDate: string
  toDate: string
  bizPeriodLabel: string
  deptRestricted: boolean
  totalGiftAmount: number
  totalGiftQty: number
  staffCount: number
  tableCount: number
  list: GiftStaffRow[]
}

export const getBizReport = (params?: { fromDate?: string; toDate?: string }) => {
  const q: Record<string, string> = {}
  if (params && params.fromDate) q.fromDate = params.fromDate
  if (params && params.toDate) q.toDate = params.toDate
  return request<BizReportResp>('GET', '/bar/report/biz', q)
}

export const getGoodsSalesReport = (params?: {
  fromDate?: string
  toDate?: string
  mode?: 'sales' | 'output'
  itemType?: 'all' | 'single' | 'combo'
}) => {
  const q: Record<string, string> = {}
  if (params && params.fromDate) q.fromDate = params.fromDate
  if (params && params.toDate) q.toDate = params.toDate
  if (params && params.mode) q.mode = params.mode
  if (params && params.itemType) q.itemType = params.itemType
  return request<GoodsSalesReportResp>('GET', '/bar/report/goods-sales', q)
}

export const getTableStatusReport = (params?: { date?: string; areaId?: number | null }) => {
  const q: Record<string, string | number> = {}
  if (params && params.date) q.date = params.date
  if (params && params.areaId !== undefined && params.areaId !== null) q.areaId = params.areaId
  return request<TableStatusReportResp>('GET', '/bar/report/table-status', q)
}

export const getWaiterPerfReport = (params?: { fromDate?: string; toDate?: string }) => {
  const q: Record<string, string> = {}
  if (params && params.fromDate) q.fromDate = params.fromDate
  if (params && params.toDate) q.toDate = params.toDate
  return request<WaiterPerfReportResp>('GET', '/bar/report/waiter-perf', q)
}

export const getWaiterPerfDetail = (params: { staffId: number; fromDate?: string; toDate?: string }) => {
  const q: Record<string, string | number> = { staffId: params.staffId }
  if (params.fromDate) q.fromDate = params.fromDate
  if (params.toDate) q.toDate = params.toDate
  return request<WaiterPerfDetailResp>('GET', '/bar/report/waiter-perf/detail', q)
}

export const getGiftReport = (params?: { fromDate?: string; toDate?: string }) => {
  const q: Record<string, string> = {}
  if (params && params.fromDate) q.fromDate = params.fromDate
  if (params && params.toDate) q.toDate = params.toDate
  return request<GiftReportResp>('GET', '/bar/report/gifts', q)
}

/** 万分比 -> 百分比文案（如 300 -> "3%"，350 -> "3.5%"） */
export function fmtRateBp(bp: number | null | undefined): string {
  const n = Number(bp || 0)
  if (n <= 0) return '0%'
  const pct = n / 100
  return Number.isInteger(pct) ? `${pct}%` : `${pct.toFixed(2).replace(/0$/, '')}%`
}

/** 桌台标题格式化：避免「散客 桌」或「1号桌 桌」重复拼接 */
export function fmtTableLabel(tableNo: string | null | undefined): string {
  const s = String(tableNo || '').trim()
  if (!s) return '散客'
  if (s === '散客' || s.endsWith('桌')) return s
  return `${s} 桌`
}

/** 分 -> 格式化金额字符串（正负皆稳，千分位 + 精确两位小数，整数省小数） */
export function fmtFen(fen: number | null | undefined, signed = false): string {
  const raw = Number(fen || 0)
  const neg = raw < 0
  const absFen = Math.abs(Math.round(raw))
  const yuanInt = Math.floor(absFen / 100)
  const rem = absFen % 100
  const intStr = String(yuanInt).replace(/\B(?=(\d{3})+(?!\d))/g, ',')
  const decStr = rem === 0 ? '' : '.' + (rem < 10 ? '0' + rem : String(rem)).replace(/0$/, '')
  const prefix = neg ? '−' : signed && absFen > 0 ? '+' : ''
  return `${prefix}¥${intStr}${decStr}`
}

/** 营业日工具：按本地日期加减天 / 月初（仅用于快捷日期按钮，最终边界由后端 bizDay 校验） */
export function shiftYmd(ymd: string, deltaDays: number): string {
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(String(ymd || '').trim())
  if (!m) return ''
  const dt = new Date(Number(m[1]), Number(m[2]) - 1, Number(m[3]) + deltaDays)
  return `${dt.getFullYear()}-${String(dt.getMonth() + 1).padStart(2, '0')}-${String(dt.getDate()).padStart(2, '0')}`
}

export function monthStartYmd(ymd: string): string {
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(String(ymd || '').trim())
  if (!m) return ''
  return `${m[1]}-${m[2]}-01`
}

/** 本地营业日兜底（06:00 换日，仅在首次接口未返回 today 前给 picker/快捷按钮使用，最终以服务端 today 为准） */
export function bizTodayYmd(): string {
  const now = new Date()
  if (now.getHours() < 6) now.setDate(now.getDate() - 1)
  return `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}-${String(now.getDate()).padStart(2, '0')}`
}

/** 计算两个 YYYY-MM-DD 日期之间的天数差（to - from） */
export function diffDaysYmd(fromYmd: string, toYmd: string): number {
  const mf = /^(\d{4})-(\d{2})-(\d{2})$/.exec(String(fromYmd || '').trim())
  const mt = /^(\d{4})-(\d{2})-(\d{2})$/.exec(String(toYmd || '').trim())
  if (!mf || !mt) return 0
  const a = Date.UTC(Number(mf[1]), Number(mf[2]) - 1, Number(mf[3]))
  const b = Date.UTC(Number(mt[1]), Number(mt[2]) - 1, Number(mt[3]))
  return Math.round((b - a) / 86400000)
}

export function fmtTimeHm(raw: number | string | null | undefined): string {
  if (raw == null || raw === '') return ''
  if (typeof raw === 'string' && /^\d{2}:\d{2}/.test(raw)) return raw.slice(0, 5)
  const dt = typeof raw === 'number' ? new Date(raw) : new Date(String(raw).replace(/-/g, '/').replace('T', ' '))
  if (Number.isNaN(dt.getTime())) return ''
  return `${String(dt.getHours()).padStart(2, '0')}:${String(dt.getMinutes()).padStart(2, '0')}`
}
