// 1.3.0 Slice 5A · sub-report 独立分包 API（0 占主包体积，所有金额字段单位均为后端整数「分」）
import { request } from '@/utils/request'
import { loadMe } from '@/api/bar/auth'
import { getSession, me, view } from '@/utils/session'
import { enforceColdStartPublicLock } from '@/utils/devicePrefs'

export type ReportReadyState = 'ok' | 'denied' | 'redirect' | 'error'

/** 校验当前登录账号是否具备指定报表模块查看权限（1.4.0 #18：严守公用平板 view.ownOrPhone 锁屏红线，显式白名单直接按命中放行） */
export function hasReportPerm(moduleIds: string[]): boolean {
  if (!me.loaded) return true
  if (!view.ownOrPhone) return false
  if (me.owner || me.readOnly) return true
  const wb = me.perms && me.perms.extPerms && Array.isArray(me.perms.extPerms.workbenchModules)
    ? me.perms.extPerms.workbenchModules
    : null
  if (wb !== null) {
    return moduleIds.some((id) => wb.includes(id))
  }
  return !!view.boardData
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

export interface BizExpenseRow {
  id: number
  source: 'cash' | 'ledger' | string
  category: number
  categoryKey: string
  categoryName: string
  amount: number
  note: string
  bizDate: string
  spentAt: number | string | null
  spentByName: string
}

export interface BizLedgerFixedResp {
  month: string
  filled: boolean
  fromMonth: string | null
  rent: number
  salary: number
  utility: number
  other: number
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
  voucherOff?: number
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
  ledgerModuleOn?: boolean
  canSeeBooks?: boolean
  canEditFixed?: boolean
  cashExpense?: number
  ledgerExpense?: number | null
  manualExpense?: number
  fixedExpense?: number | null
  fixedDailyFen?: number | null
  feeExpense?: number | null
  totalExpense?: number | null
  netBalance?: number | null
  expenseItemCount?: number
  expenseItems?: BizExpenseRow[]
}

export interface GoodsCategoryRow {
  id: number
  name: string
  itemCount: number
  soldQty: number
  giftQty: number
  couponQty: number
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
  unitName?: string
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

export interface PaidBreakdownRow {
  label: string
  method: number
  payMethodId: number | null
  groupon: boolean
  amount: number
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
  waiterNames: string[]
  paidBreakdown: PaidBreakdownRow[]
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

export interface TableStatusBatchRow {
  batchId: number
  orderId: number
  orderNo: string
  batchNo: number
  orderedAt: number | string | null
  orderedByName: string
  selfOrder: boolean
  prepayPending: boolean
  amount: number
  payMode: 'item_paid' | 'whole_order' | 'unpaid' | 'gift_only' | 'voided' | string
  payText: string
  payChannels: PaidBreakdownRow[]
  items: TableStatusOrderItemRow[]
}

export interface TableStatusBillRow {
  billKey: string
  primaryOrderId: number
  orderIds: number[]
  orderNo: string
  turnNo: number
  tableNo: string
  subNo: number
  subBill: boolean
  openedAt: number | string | null
  clearedAt: number | string | null
  onTable: boolean
  settled: boolean
  statusText: string
  staffNames: string[]
  waiterNames: string[]
  guests: number
  consumeAmount: number
  paidAmount: number
  pendingPayAmount: number
  postpayAmount: number
  prepayPendingAmount: number
  creditAmount: number
  refundedAmount: number
  wechatAmount: number
  alipayAmount: number
  cashAmount: number
  couponAmount: number
  grouponAmount: number
  voucherOffAmount: number
  memberPrincipalAmount: number
  memberGiftAmount: number
  otherAmount: number
  otherChannels: PaidBreakdownRow[]
  batches: TableStatusBatchRow[]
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
  staffNames: string[]
  waiterNames: string[]
  paidBreakdown: PaidBreakdownRow[]
  hasOpenOrder?: boolean
  settled: boolean
  hasCurrentOpen?: boolean
  currentOpenConsumeAmount?: number
  bills?: TableStatusBillRow[]
  orders: TableStatusOrderRow[]
}

export interface TableStatusReportResp {
  today: string
  date: string
  bizPeriodLabel: string
  amountMasked?: boolean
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

// ---------- 1.4.0 #12 每日营业汇总表 ----------

export interface DailySummaryRow {
  bizDate: string
  orderCount: number
  turnover: number
  actualRev: number
  cardTopup: number
  memberSpend: number
  memberPrincipalSpend: number
  memberGiftSpend: number
  totalReceived: number
  wxRev: number
  aliRev: number
  cashRev: number
  meituanRev: number
  douyinRev: number
  otherRev: number
  nonRevAmount: number
  hasData: boolean
}

export interface DailySummaryReportResp {
  today: string
  fromDate: string
  toDate: string
  bizPeriodLabel: string
  totalDays: number
  activeDays: number
  memberModuleOn: boolean
  summary: DailySummaryRow
  days: DailySummaryRow[]
}

// ---------- 1.4.0 #13 促销报表 ----------

export interface ReportFilterOption {
  id: number
  label: string
}

export interface PromoLineRow {
  orderId: number
  orderNo: string
  tableNo: string
  subNo: number
  settled: boolean
  bizDate: string
  orderedAt: number | string | null
  itemId: number | null
  productId: number
  productName: string
  specText: string
  promoterId: number
  promoterName: string
  quantity: number
  promoAmount: number
  promoCommMode: number
  fixedCommission: number | null
  rateCommission: number | null
  totalCommission: number | null
}

export interface PromoTableRow {
  tableNo: string
  orderCount: number
  itemCount: number
  promoAmount: number
  fixedCommission: number | null
  rateCommission: number | null
  totalCommission: number | null
  items: PromoLineRow[]
  orders: TableStatusOrderRow[]
}

export interface PromoStaffRow {
  staffId: number
  staffName: string
  owner: boolean
  staffNo: string
  deptId: number
  deptName: string
  deptPath: string
  orderCount: number
  tableCount: number
  itemCount: number
  promoAmount: number
  fixedCommission: number | null
  rateCommission: number | null
  totalCommission: number | null
  items: PromoLineRow[]
}

export interface PromoTeamRow {
  deptId: number
  deptName: string
  fullPath: string
  parentId: number
  depth: number
  ancestorIds: number[]
  hasChildren: boolean
  memberCount: number
  directMemberCount: number
  orderCount: number
  itemCount: number
  promoAmount: number
  fixedCommission: number | null
  rateCommission: number | null
  totalCommission: number | null
  directMembers: PromoStaffRow[]
}

export interface PromoReportResp {
  today: string
  fromDate: string
  toDate: string
  bizPeriodLabel: string
  maxRangeDays?: number
  deptRestricted: boolean
  perfModuleOn: boolean
  showCommission: boolean
  orderAmountMasked?: boolean
  totalPromoAmount: number
  totalPromoQty: number
  totalCommission: number | null
  totalFixedCommission: number | null
  totalRateCommission: number | null
  tableCount: number
  staffCount: number
  orderCount: number
  tableOptions: string[]
  staffOptions: ReportFilterOption[]
  productOptions: ReportFilterOption[]
  tables: PromoTableRow[]
  staffList: PromoStaffRow[]
  teamTree: PromoTeamRow[]
}

// ---------- 1.4.0 #14 优惠汇总表 ----------

export interface DiscountItemRow {
  orderId: number | null
  orderNo: string
  tableNo: string
  bizDate: string
  operatedAt: number | string | null
  sourceTag: string
  schemeName: string
  amount: number
  reversed: boolean
}

export interface DiscountCouponItemRow {
  couponId: number
  code: string
  couponType: number
  couponTypeText: string
  couponName: string
  faceValue: number
  usedDiscountAmount: number
  issueSource: number
  issueSourceText: string
  issueReason: string
  memberName: string
  phone: string
  issuedAt: number | string | null
  expireDate: string
  usedAt: number | string | null
  usedOrderId: number | null
  usedOrderNo: string
  usedByName: string
  status: number
  statusText: string
}

export interface DiscountCouponMemberRow {
  cardId: number | null
  memberName: string
  phone: string
  issuedCount: number
  topupIssuedCount: number
  manualIssuedCount: number
  usedCount: number
  unusedCount: number
  otherCount: number
  latestIssuedAt: number | string | null
  usedCoupons: DiscountCouponItemRow[]
  unusedCoupons: DiscountCouponItemRow[]
}

export interface DiscountCouponRedeemOrderRow {
  orderId: number | null
  orderNo: string
  tableNo: string
  bizDate: string
  orderConsumeAmount: number
  couponCount: number
  productCouponCount: number
  voucherCouponCount: number
  voucherDiscountAmount: number
  usedAt: number | string | null
  memberName: string
  phone: string
  coupons: DiscountCouponItemRow[]
}

export interface DiscountReportResp {
  today: string
  fromDate: string
  toDate: string
  bizPeriodLabel: string
  maxRangeDays?: number
  phoneMasked: boolean
  orderAmountMasked?: boolean
  totalDiscountAmount: number
  voucherTotal: number
  discountTotal: number
  wipeTotal: number
  couponRedeemCount: number
  couponDrivenConsumeAmount: number
  couponIssuedCount: number
  couponIssuedTopupCount: number
  couponIssuedManualCount: number
  couponRedeemVoucherAmount: number
  voucherItems: DiscountItemRow[]
  discountItems: DiscountItemRow[]
  wipeItems: DiscountItemRow[]
  issuedMembers: DiscountCouponMemberRow[]
  redeemedOrders: DiscountCouponRedeemOrderRow[]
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

export const getDailySummaryReport = (params?: { fromDate?: string; toDate?: string }) => {
  const q: Record<string, string> = {}
  if (params && params.fromDate) q.fromDate = params.fromDate
  if (params && params.toDate) q.toDate = params.toDate
  return request<DailySummaryReportResp>('GET', '/bar/report/daily-summary', q)
}

export const getPromoReport = (params?: {
  fromDate?: string
  toDate?: string
  tableNo?: string
  staffId?: number | null
  productId?: number | null
}) => {
  const q: Record<string, string | number> = {}
  if (params && params.fromDate) q.fromDate = params.fromDate
  if (params && params.toDate) q.toDate = params.toDate
  if (params && params.tableNo) q.tableNo = params.tableNo
  if (params && params.staffId !== undefined && params.staffId !== null) q.staffId = params.staffId
  if (params && params.productId !== undefined && params.productId !== null) q.productId = params.productId
  return request<PromoReportResp>('GET', '/bar/report/promo', q)
}

export const getDiscountReport = (params?: {
  fromDate?: string
  toDate?: string
  keyword?: string
}) => {
  const q: Record<string, string> = {}
  if (params && params.fromDate) q.fromDate = params.fromDate
  if (params && params.toDate) q.toDate = params.toDate
  if (params && params.keyword) q.keyword = params.keyword
  return request<DiscountReportResp>('GET', '/bar/report/discount', q)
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

/** 营业日工具：优先信任后端 me.bizDate，仅首次未加载前按本地 06:00 兜底，最终上限一律以服务端 today 为准 */
export function bizTodayYmd(): string {
  const backendDay = me && typeof me.bizDate === 'string' ? me.bizDate.trim() : ''
  if (/^\d{4}-\d{2}-\d{2}$/.test(backendDay)) return backendDay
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

/** 报表穿透订单详情（对齐后端 BarOrderController.OrderDetailRespVO） */
export interface ReportOrderDetailItem {
  id?: number
  productName: string
  kind?: number | null
  quantity: number
  voidQuantity?: number | null
  giftQuantity?: number | null
  amount: number
}

export interface ReportOrderDetailBatch {
  id?: number
  orderedByName?: string | null
  selfOrder?: boolean | null
  orderedAt?: number | string | null
  prepayPending?: boolean | null
  prepayCanceled?: boolean | null
  items?: ReportOrderDetailItem[]
}

export interface ReportOrderDetailResp {
  id: number
  tableNo: string
  status: number
  staffName?: string | null
  amount: number
  payable?: number | null
  unpaid?: number | null
  overpaid?: number | null
  amountMasked?: boolean | null
  batches?: ReportOrderDetailBatch[]
}

export function orderStatusText(status: number | null | undefined): string {
  if (status === 1) return '已结清'
  if (status === 2) return '已撤台'
  if (status === 3) return '已并台'
  return '进行中'
}

export function visibleOrderBatches(detail: ReportOrderDetailResp | null | undefined): ReportOrderDetailBatch[] {
  if (!detail || !Array.isArray(detail.batches)) return []
  return detail.batches.filter((b) => !b.prepayCanceled)
}

export function visibleBatchItems(batch: ReportOrderDetailBatch | null | undefined): ReportOrderDetailItem[] {
  if (!batch || !Array.isArray(batch.items)) return []
  return batch.items.filter((it) => Number(it.kind || 0) !== 2)
}

export function fmtOrderItemQty(it: ReportOrderDetailItem): string {
  const qty = Number(it.quantity || 0)
  const voidQty = Number(it.voidQuantity || 0)
  const giftQty = Number(it.giftQuantity || 0)
  const netQty = Math.max(0, qty - voidQty)
  const tags: string[] = []
  if (voidQty > 0) tags.push(`退${voidQty}`)
  if (giftQty > 0) tags.push(`赠${giftQty}`)
  return `×${netQty}${tags.length ? ` (${tags.join(' · ')})` : ''}`
}

// ---------- 1.4.0 Slice 6（#22/#23）收银日结体检与执行 ----------

export const EOD_BLOCKED_CODE = 1100008030
export const EOD_CASH_REQUIRED_CODE = 1100008031
export const EOD_ALREADY_ADVANCED_CODE = 1100008032
export const EOD_SHIFT_CHANGED_CODE = 1100008007
export const EOD_REQUEST_ID_REUSED_CODE = 1100017001

export interface EodPendingApproval {
  id: number
  orderId: number | null
  tableNo: string
  reqType: number
  reqTypeLabel: string
  reason: string
  applicantName: string
  appliedAt?: number | string | null
}

export interface EodPendingStockCheck {
  id: number
  docNo: string
  bizDate: string
  createdByName: string
  createTime?: number | string | null
  remark: string
}

export interface EodUnsettledTable {
  source?: 'order' | 'channel_gift' | 'channel_orphan' | 'channel_refund' | string
  txnId?: number | null
  tableId: number | null
  tableNo: string
  areaName: string
  orderId: number
  focusCardId: string
  onTable?: boolean
  quickOrder: boolean
  reopened: boolean
  unpaidAmountFen: number
  amountMasked?: boolean
  canClose?: boolean
  reason: string
}

export interface EodPendingClearTable {
  tableId: number
  tableNo: string
  areaName: string
  orderCount: number
  totalAmountFen: number
  amountMasked?: boolean
  emptyOnly: boolean
  reason: string
}

export interface EodPendingTopup {
  source: 'channel_topup' | 'channel_orphan' | 'channel_refund' | 'member_undo' | string
  id: number
  cardId?: number | null
  txnNo?: string
  customerName?: string
  customerPhone?: string
  amountFen: number
  amountMasked?: boolean
  canClose?: boolean
  statusText: string
  createdAt?: number | string | null
}

export interface EodCheckResp {
  hasOpenShift: boolean
  openShiftId: number | null
  openShiftFloatFen: number | null
  bizDate: string
  closeBizDate?: string
  catchupFromBizDate?: string
  naturalBizDate?: string
  bizLagDays?: number
  preAdvanced?: boolean
  maxCatchupTargetDate?: string
  nextBizDateIfClosed?: string
  canDailyClose: boolean
  dailyCloseBlockReason?: string
  totalBlockerCount: number
  lastClosedAt?: number | string | null
  pendingApprovals: EodPendingApproval[]
  pendingStockChecks: EodPendingStockCheck[]
  unsettledTables: EodUnsettledTable[]
  pendingClearTables: EodPendingClearTable[]
  pendingTopups: EodPendingTopup[]
}

export interface EodCloseReq {
  cashCountedFen?: number
  expectedShiftId?: number
  requestId?: string
}

export interface EodCloseResp {
  id: number
  bizDate: string
  nextBizDate?: string
  closeSource?: number
  shiftId: number | null
  shiftClosed: boolean
  cashCountedFen: number | null
  cashExpectedFen: number | null
  cashDiffFen: number | null
  turnoverFen?: number | null
  actualRevFen?: number | null
  totalReceivedFen?: number | null
  closedAt?: number | string | null
  alreadyDone: boolean
}

export const getEodCheck = () => request<EodCheckResp>('GET', '/bar/shift/eod-check')

export const commitEodClose = (body: EodCloseReq) => request<EodCloseResp>('POST', '/bar/shift/eod-close', body)

export const closePendingChannelTopup = (txnId: number) =>
  request<any>('POST', '/bar/pay/topup-channel-close', { txnId })

// v1.7.0 #7：营业报表支出模块专用接口（0 占主包体积）
export const EXPENSE_REQUEST_ID_REUSED_CODE = 1100017001

export const getBizLedgerFixed = (month: string) =>
  request<BizLedgerFixedResp>('GET', '/bar/ledger/fixed', { month })

export const saveBizLedgerFixed = (body: { month: string; rent: number; salary: number; utility: number; other: number }) =>
  request<boolean>('POST', '/bar/ledger/fixed-save', body)

export const addBizShiftExpense = (body: { amount: number; category: number; note?: string; requestId?: string }) =>
  request<number>('POST', '/bar/shift/expense-add', body)

export const addBizLedgerExpense = (body: { amount: number; category: number; note?: string; date?: string; requestId?: string }) =>
  request<number>('POST', '/bar/ledger/expense-add', body)
