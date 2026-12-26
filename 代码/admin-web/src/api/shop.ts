import request from '@/api/http'

// ================= 1. 财务看板 / 交班 / 记账 / 门店孤儿单 =================

export interface PulseResp {
  bizDate?: string
  from?: string
  to?: string
  bizPeriodLabel?: string
  rev: number
  orders: number
  methods: Record<string, number>
  memberTopup?: number
  memberSpend?: number
  totalReceived?: number
  turnover?: number
  giftCount?: number
  giftAmount?: number
  discountAmount?: number
  points?: Array<{ label: string; rev: number; orders: number }>
}

export interface BossBoardResp {
  today?: number
  week?: number
  month?: number
  refundCount: number
  refundAmount: number
  voidCount: number
  voidAmount: number
  voidMadeCount?: number
  voidMadeAmount?: number
}

export interface ShiftItem {
  id: number
  bizDate?: string
  status: number
  openedAt?: string
  closedAt?: string
  floatAmount?: number
  cashCounted?: number | null
  receivedAmount?: number | null
  cashDiff?: number | null
  blind?: boolean
  acceptPending?: boolean
  openedByName?: string
  closedByName?: string
  report?: {
    received?: number
    wechat?: number
    alipay?: number
    cash?: number
    groupon?: number
    member?: number
    cashIn?: number
    cashTopup?: number
    cashRefund?: number
    cashExpense?: number
    cashExpected?: number
    orderCount?: number
    refundCount?: number
    refundAmount?: number
  }
}

export interface ShopOrphanRow {
  id: number
  orderId?: number | null
  channel: string
  txnNo: string
  channelTxnNo?: string | null
  amount: number
  note?: string | null
  orphanRefundStatus?: number
  orphanRefundTxnNo?: string | null
  orphanRefundedAt?: string | null
  createTime?: string | null
  paidAt?: string | null
}

export interface LedgerCategoryItem {
  key: string
  kind?: string
  amount: number
  count?: number
}

export interface LedgerSummaryResp {
  month?: string
  income?: number
  expense?: number
  balance?: number
  fixed?: number
  feeRateBp?: number
  categories?: LedgerCategoryItem[]
}

export interface LedgerEntryRow {
  id: number
  source: string
  key?: string
  date?: string
  amount: number
  note?: string
  spentByName?: string
  spentAt?: string
  removed?: boolean
  removedAt?: string | null
}

export const getPulseApi = (params?: { range?: string; date?: string; back?: number }) =>
  request.get<PulseResp>('/bar/work/pulse', params, { silent: true })

export const getBossBoardApi = () =>
  request.get<BossBoardResp>('/bar/work/boss', undefined, { silent: true })

export const getCurrentShiftApi = () =>
  request.get<ShiftItem | null>('/bar/shift/current', undefined, { silent: true })

export const listShiftsApi = (beforeId?: number) =>
  request.get<ShiftItem[]>('/bar/shift/list', beforeId ? { beforeId } : undefined, { silent: true })

export const getLedgerSummaryApi = (month?: string) =>
  request.get<LedgerSummaryResp>('/bar/ledger/summary', month ? { month } : undefined, { silent: true })

export const getLedgerEntriesApi = (month?: string) =>
  request.get<LedgerEntryRow[]>('/bar/ledger/entries', month ? { month } : undefined, { silent: true })

export const listShopOrphansApi = (onlyPending = true) =>
  request.get<ShopOrphanRow[]>('/bar/pay/orphans', { onlyPending }, { silent: true })

export const refundShopOrphanApi = (data: { payTxnId: number; reason: string; requestId: string }) =>
  request.post<{ payTxnId: number; refundTxnNo?: string; channelRefundNo?: string; amount?: number }>('/bar/pay/orphan-refund', data)

// ================= 2. Apache Fesod Excel 迁店导表与四大财务导出 =================

export type ExcelBizType = 'menu' | 'member' | 'wine'

export interface ExcelPreviewRow {
  rowNo: number
  status: 'ERROR' | 'WARN' | 'SKIP' | 'VALID'
  messages: string[]
  data: Record<string, unknown>
}

export interface ExcelPreviewResp {
  bizType: ExcelBizType
  totalRows: number
  validCount: number
  warnCount: number
  skipCount: number
  errorCount: number
  rows: ExcelPreviewRow[]
}

export interface ExcelCommitResp {
  logId: number
  bizType: ExcelBizType
  requestId: string
  importedCount: number
  skippedCount: number
  idempotentReplay: boolean
  detail?: string
}

export const downloadExcelTemplateApi = (type: ExcelBizType) =>
  request.download(`/bar/excel/${type}/template`, undefined, `1Kb-${type}-模板.xlsx`)

export const downloadExcelBizExportApi = (type: ExcelBizType) =>
  request.download(`/bar/excel/${type}/export`, undefined, `1Kb-${type}-台账.xlsx`)

export const previewExcelImportApi = (type: ExcelBizType, file: File) => {
  const fd = new FormData()
  fd.append('file', file)
  return request.upload<ExcelPreviewResp>(`/bar/excel/${type}/preview`, fd, { timeout: 60000 })
}

export const commitExcelImportApi = (
  type: ExcelBizType,
  data: { requestId: string; allowWarnings: boolean; rows: Array<Record<string, unknown>> }
) => request.post<ExcelCommitResp>(`/bar/excel/${type}/commit`, data, { timeout: 60000 })

export const exportMonthlyRevenueApi = (month: string) =>
  request.download('/bar/excel/export/monthly-revenue', { month }, `1Kb-月度营业与收款退款对账-${month}.xlsx`)

export const exportShiftBlindApi = (month: string) =>
  request.download('/bar/excel/export/shift-blind', { month }, `1Kb-交班盲盘与现金收支明细-${month}.xlsx`)

export const exportInventoryApi = (params?: { fromDate?: string; toDate?: string }) =>
  request.download('/bar/excel/export/inventory', params, '1Kb-进销存台账单据与盘点差异.xlsx')

export const exportCommissionApi = (month: string) =>
  request.download('/bar/excel/export/commission', { month }, `1Kb-员工月度业绩与提成核算-${month}.xlsx`)

// ================= 3. 商品与套餐 =================

export interface CategoryRow {
  id: number
  name: string
  sort: number
  allowSale?: boolean
  allowQrOrder?: boolean
}

export interface ProductSkuItem {
  id: number
  name: string
  unitName?: string
  price: number
  memberPrice?: number | null
  unitRatio?: number
  isDefault?: boolean
  status?: number
}

export interface ProductRow {
  id: number
  categoryId: number
  name: string
  productType?: number
  unitName?: string
  price: number
  costPrice?: number | null
  storagePolicy?: number
  storageDays?: number | null
  manageStock?: boolean
  status: number
  skus?: ProductSkuItem[]
}

export interface GrouponRow {
  id: number
  platform: number
  type: number
  name: string
  price: number
  face?: number | null
  enabled: boolean
}

export const listCategoriesApi = () => request.get<CategoryRow[]>('/bar/category/list', undefined, { silent: true })

export const pageProductsApi = (params?: { pageNo?: number; pageSize?: number; categoryId?: number; name?: string; status?: number }) =>
  request.get<{ list: ProductRow[]; total: number }>('/bar/product/page', params, { silent: true })

export const listGrouponsApi = () => request.get<GrouponRow[]>('/bar/groupon/list', undefined, { silent: true })

// ================= 4. 进销存与盘点 =================

export interface StockOverviewResp {
  warehouseId?: number
  totalSkuCount: number
  negativeCount: number
  warningCount: number
  totalValueFen: number
  pendingCheckCount: number
  pendingDocCount: number
  canApproveStock: boolean
  canSeeCost: boolean
  items: Array<{
    productId: number
    productName: string
    categoryName?: string
    unitName?: string
    qty: number
    stockWarnQty?: number | null
    avgCostFen?: number | null
    supplierName?: string
    negative?: boolean
    warning?: boolean
  }>
}

export interface StockDocRow {
  id: number
  docNo: string
  docType: string
  docTypeLabel?: string
  direction: number
  bizDate?: string
  status: number
  systemAuto?: boolean
  totalAmountFen?: number | null
  supplierName?: string
  createdByName?: string
  auditedByName?: string
  remark?: string
  createTime?: string
}

export interface CheckVarianceResp {
  totalGainQty: number
  totalLossQty: number
  netCostDiffFen: number
  rows: Array<{
    docId: number
    docNo: string
    bizDate?: string
    productName: string
    categoryName?: string
    unitName?: string
    bookQty: number
    actualQty: number
    diffQty: number
    unitCostFen?: number | null
    costDiffFen?: number | null
  }>
}

export const getStockOverviewApi = (params?: { keyword?: string; onlyNegative?: boolean; onlyWarn?: boolean }) =>
  request.get<StockOverviewResp>('/bar/stock/overview', params, { silent: true })

export const pageStockDocsApi = (params?: { docType?: string; status?: number; pageNo?: number; pageSize?: number }) =>
  request.get<{ list: StockDocRow[]; total: number }>('/bar/stock/doc/page', params, { silent: true })

export const getCheckVarianceApi = (params?: { fromDate?: string; toDate?: string; varianceType?: string }) =>
  request.get<CheckVarianceResp>('/bar/stock/check/variance', params, { silent: true })

// ================= 5. 会员储值台账 =================

export interface MemberCardRow {
  id: number
  phone?: string
  phoneTail?: string
  cardNo?: string
  name: string
  levelCode?: string
  principalBalance: number
  giftBalance: number
  totalTopup?: number
  totalSpend?: number
  points?: number
  discountRate?: number
  status: number
}

export interface MemberLevelItem {
  levelCode: string
  name: string
  upgradeThreshold: number
  priceType: number
  discountRate: number
  enabled: boolean
}

export const listMembersApi = (q?: string) =>
  request.get<MemberCardRow[]>('/bar/member/list', q ? { q } : undefined, { silent: true })

export const listMemberLevelsApi = () =>
  request.get<MemberLevelItem[]>('/bar/member/levels', undefined, { silent: true })

// ================= 6. 员工提成与操作审计日志 =================

export interface StaffRow {
  userId: number
  username: string
  nickname: string
  mobile?: string
  status: number
  owner?: boolean
  positionName?: string
  loginDate?: string
}

export interface PerfMonthResp {
  month: string
  fromDate: string
  toDate: string
  list: Array<{
    userId: number
    name: string
    owner?: boolean
    selfOrder?: boolean
    orderCount: number
    grossAmount: number
    refundAmount: number
    reopenAmount: number
    topupAmount: number
    amount: number
    rateCommission: number
    fixedQuantity: number
    fixedCommission: number
    setQuantity: number
    setCommission: number
    promoQuantity: number
    promoCommission: number
    clawback: number
    reopenCommission: number
    topupCommission: number
    commission: number
  }>
  total?: {
    orderCount: number
    grossAmount: number
    refundAmount: number
    reopenAmount: number
    topupAmount: number
    amount: number
    commission: number
  }
}

export interface StaffOpLogRow {
  id: number
  operatorId: number
  operatorName: string
  actionType: string
  targetId?: number | null
  summary: string
  operatedAt: string
}

export const listStaffApi = () => request.get<StaffRow[]>('/bar/staff/list', undefined, { silent: true })

export const getPerfMonthApi = (month?: string) =>
  request.get<PerfMonthResp>('/bar/perf/month', month ? { month } : undefined, { silent: true })

export const pageStaffOpLogsApi = (params?: { pageNo?: number; pageSize?: number; actionType?: string }) =>
  request.get<{ list: StaffOpLogRow[]; total: number }>('/bar/staff/op-log', params, { silent: true })

// ================= 7. 右侧 AI 经营副驾（严格只读） =================

export interface AiBriefResp {
  bizDate: string
  shiftOpen: boolean
  shiftId?: number | null
  leaks?: {
    voids?: { count: number; quantity: number; amount: number; canceledOrders: number }
    waivedMinSpend?: { count: number; amount: number }
    gifts?: { usedAmount: number; capAmount: number | null; ratio?: number | null }
    payMethodChanges?: { count: number }
    heldOver20m?: { count: number }
    idleTables?: { count: number }
  }
  todos?: {
    wineWake?: { count: number }
    creditUnpaid?: { count: number; amount?: number }
    unpaidTables?: { count: number; amount?: number }
    shiftsToVerify?: { count: number }
  }
  conclusions?: Array<{ title?: string; text?: string } | string>
}

export interface AiAskResp {
  intent?: string
  ok?: boolean
  answer?: string
  amount?: number | null
  count?: number | null
  unit?: 'fen' | 'qty' | string | null
  reason?: string | null
  rows?: Array<{ label: string; value: number }> | null
  range?: { from?: string; to?: string; label?: string } | null
}

export const getAiBriefApi = () => request.get<AiBriefResp>('/bar/ai/brief', undefined, { silent: true })

export const askAiLedgerApi = (q: string) => request.post<AiAskResp>('/bar/ai/ask', { q }, { silent: true })
