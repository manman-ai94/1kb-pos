import request from '@/api/http'

export interface PageResult<T> {
  list: T[]
  total: number
}

// ========== 1. 平台门店总控 & 软冻结 & 模块开关 & 费率 ==========

export interface PlatformShopVO {
  tenantId: number
  shopName: string
  tenantStatus: number
  ownerUsername: string | null
  ownerNickname: string | null
  contactMobileMask: string | null
  enabledModuleCount: number
  enabledModules: string[]
  feeRateBp: number
  subInitialized: boolean
  subPlanType: string | null
  subStatus: number | null
  subInTrial: boolean | null
  aiActive: boolean | null
  subLabel: string
  trialEndAt: string | null
  baseExpireAt: string | null
  aiExpireAt: string | null
  subExpireAt: string | null
  last7dChannelNetFen: number
  last7dSettledTotalFen: number
  channelRatioPct: number
  channelRatioWarn: boolean
  channelRatioWarnReason: string | null
  pendingOrphanCount: number
  frozen: boolean
  frozenReason: string | null
  frozenAt: string | null
  createTime: string | null
}

export const BAR_MODULE_LIST = [
  { key: 'wine', name: '存酒取酒' },
  { key: 'perf', name: '业绩和提成' },
  { key: 'output', name: '出品数量统计' },
  { key: 'ledger', name: '经营记账' },
  { key: 'digest', name: '每日经营小结' },
  { key: 'promo', name: '预设优惠' },
  { key: 'member', name: '会员储值' },
  { key: 'ai', name: 'AI 经营管家' }
] as const

export const getPlatformShops = (params: {
  pageNo?: number
  pageSize?: number
  keyword?: string
  frozen?: boolean
  includeMock?: boolean
}) => request.get<PageResult<PlatformShopVO>>('/bar/platform/shops', params, { skipVisitTenant: true })

export const setPlatformShopFreeze = (data: { tenantId: number; frozen: boolean; reason?: string }) =>
  request.post<{ tenantId: number; shopName: string; frozen: boolean; frozenReason: string | null }>(
    '/bar/platform/shop-freeze',
    data,
    { skipVisitTenant: true }
  )

export const getShopModules = (tenantId: number) =>
  request.get<string[]>('/bar/module/shop-list', { tenantId }, { skipVisitTenant: true })

export const setShopModule = (data: { tenantId: number; module: string; enabled: boolean }) =>
  request.post<boolean>('/bar/module/set', data, { skipVisitTenant: true })

export const setShopFeeRate = (data: { tenantId: number; feeRateBp: number }) =>
  request.post<boolean>('/bar/ledger/fee-set', data, { skipVisitTenant: true })

// ========== 2. 特约商户 KYC 进件审批 ==========

export interface PlatformKycSummaryVO {
  id: number
  tenantId: number
  shopName: string | null
  applyNo: string
  channelCode: string
  configKey: string
  merchantName: string | null
  creditCodeMask: string | null
  legalNameMask: string | null
  legalIdMask: string | null
  bankNoMask: string | null
  bankName: string | null
  precheckStatus: number
  channelApplyNo: string | null
  status: number
  signUrl: string | null
  rejectReason: string | null
  subMchId: string | null
  updateTime: string | null
}

export interface PlatformKycDetailVO extends PlatformKycSummaryVO {
  licenseFileId: number | null
  idFrontFileId: number | null
  idBackFileId: number | null
  bankCardFileId: number | null
  storeFrontFileId: number | null
  licenseViewUrl: string | null
  idFrontViewUrl: string | null
  idBackViewUrl: string | null
  bankCardViewUrl: string | null
  storeFrontViewUrl: string | null
  precheckJson: string | null
  channelAppId: string | null
}

export const getPlatformKycList = (params: {
  pageNo?: number
  pageSize?: number
  status?: number
  keyword?: string
}) => request.get<PageResult<PlatformKycSummaryVO>>('/bar/kyc/platform/list', params, { skipVisitTenant: true })

export const getPlatformKycDetail = (applyId: number) =>
  request.get<PlatformKycDetailVO>('/bar/kyc/platform/detail', { applyId }, { skipVisitTenant: true })

export const approvePlatformKyc = (data: { applyId: number; subMchId: string; channelAppId?: string }) =>
  request.post<PlatformKycDetailVO>('/bar/kyc/platform/approve', data, { skipVisitTenant: true })

// ========== 3. 支付路由、跳码占比与孤儿单风控 ==========

export interface PayRouteVO {
  id?: number
  tenantId: number
  routeScene: number
  channelCode: string
  configKey: string
  subMchId: string
  channelAppId?: string
  status: number
  remark?: string
  updateTime?: string
}

export interface ShopChannelRatioVO {
  tenantId: number
  shopName: string
  days: number
  operatingDays: number
  settledTotalFen: number
  channelNetFen: number
  ratioPct: number
  consecutiveLowDays: number
  maxConsecutiveLowDays: number
  warn: boolean
  warnReason: string | null
}

export interface OrphanTxnVO {
  id: number
  tenantId: number
  shopName: string | null
  tableNo: string | null
  txnNo: string
  channel: string
  subMchId: string | null
  orderId: number | null
  paymentId: number | null
  amount: number
  channelTradeNo: string | null
  note: string | null
  orphanRefundStatus: number
  createTime: string | null
  lastNotifyAt: string | null
}

export const getPlatformRoutes = (tenantId: number) =>
  request.get<PayRouteVO[]>('/bar/pay/platform/routes', { tenantId }, { skipVisitTenant: true })

export const savePlatformRoute = (data: PayRouteVO) =>
  request.post<PayRouteVO>('/bar/pay/platform/route-save', data, { skipVisitTenant: true })

export const getPlatformChannelRatio = (params: {
  days?: number
  warnPct?: number
  minLowDays?: number
  tenantId?: number
  includeMock?: boolean
}) => request.get<ShopChannelRatioVO[]>('/bar/pay/platform/channel-ratio', params, { skipVisitTenant: true })

export const getPlatformOrphans = (params: { tenantId?: number; onlyPending?: boolean }) =>
  request.get<OrphanTxnVO[]>('/bar/pay/platform/orphans', params, { skipVisitTenant: true })

export const refundPlatformOrphan = (data: { payTxnId: number; reason?: string; requestId?: string }) =>
  request.post<{ payTxnId: number; refundTxnNo: string; channelRefundNo: string; amount: number }>(
    '/bar/pay/platform/orphan-refund',
    data,
    { skipVisitTenant: true }
  )

export const triggerPlatformSyncSweep = (forceAll = false) =>
  request.post<number>(`/bar/pay/platform/sync-sweep?forceAll=${forceAll}`, undefined, { skipVisitTenant: true })

// ========== 4. SaaS 订阅与 ¥60,000 免单运维 ==========

export interface ShopSubBillVO {
  id: number
  billNo: string
  kind: number
  periods: number
  amountFen: number
  payStatus: number
  payChannel: string | null
  billingMonth: string | null
  periodStartAt: string | null
  periodEndAt: string | null
  paidAt: string | null
  remark: string | null
}

export interface ShopSubStatusVO {
  tenantId: number
  initialized: boolean
  planType: string
  baseAnnualFeeFen: number
  baseExpireAt: string | null
  trialStartAt: string | null
  trialEndAt: string | null
  aiExpireAt: string | null
  aiMonthlyFeeFen: number
  globalThresholdFen: number
  shopThresholdOverrideFen: number | null
  effectiveThresholdFen: number
  graceUntilMonth: string | null
  currentMonth: string
  currentOrderNetFen: number
  currentMemberTopupNetFen: number
  currentCarryInFen: number
  currentEffectiveNetFen: number
  lastWaiverMonth: string | null
  inTrial: boolean
  baseExpired: boolean
  aiActive: boolean
  waiverReached: boolean
  status: number | null
  recentBills: ShopSubBillVO[]
}

export const getGlobalWaiverThreshold = () =>
  request.get<number>('/bar/sub/platform/global-threshold', undefined, { skipVisitTenant: true })

export const setGlobalWaiverThreshold = (thresholdFen: number) =>
  request.post<number>('/bar/sub/platform/global-threshold', { thresholdFen }, { skipVisitTenant: true })

export const getPlatformShopSubStatus = (tenantId: number) =>
  request.get<ShopSubStatusVO>('/bar/sub/platform/shop-status', { tenantId }, { skipVisitTenant: true })

export const initPlatformShopTrial = (data: {
  tenantId: number
  planType?: string
  baseAnnualFeeFen?: number
}) => request.post<unknown>('/bar/sub/platform/init-trial', data, { skipVisitTenant: true })

export const savePlatformShopSub = (data: {
  tenantId: number
  planType?: string
  baseAnnualFeeFen?: number
  aiMonthlyFeeFen?: number
  monthlyThresholdFen?: number | null
  clearThresholdOverride?: boolean
  graceUntilMonth?: string
  status?: number
  remark?: string
}) => request.post<unknown>('/bar/sub/platform/save', data, { skipVisitTenant: true })

export const manualRenewPlatformShop = (data: {
  tenantId: number
  kind: number
  periods: number
  amountFen: number
  remark?: string
  requestId?: string
}) => request.post<ShopSubBillVO>('/bar/sub/platform/manual-renew', data, { skipVisitTenant: true })

export const runPlatformWaiver = (data: { tenantId?: number; billingMonth: string; includeMock?: boolean }) =>
  request.post<unknown>('/bar/sub/platform/run-waiver', data, { skipVisitTenant: true })

// ========== 5. 单级渠道代理与分润打款 ==========

export interface AgentSummaryVO {
  id: number
  name: string
  phone: string
  inviteCode: string
  rateBp: number
  settleFreezeDays: number
  carryBalanceFen: number
  status: number
  shopCount: number
  remark: string | null
  createTime: string | null
}

export interface AgentPayoutVO {
  id: number
  payoutNo: string
  agentId: number
  settleMonth: string
  freezeCutoffDate: string
  grossCommissionFen: number
  carryInFen: number
  payableFen: number
  carryOutFen: number
  status: number
  paidAt: string | null
  bankVoucher: string | null
  remark: string | null
}

export const getPlatformAgents = () =>
  request.get<AgentSummaryVO[]>('/bar/agent/platform/list', undefined, { skipVisitTenant: true })

export const createPlatformAgent = (data: {
  name: string
  phone: string
  password: string
  rateBp: number
  settleFreezeDays?: number
  remark?: string
}) => request.post<AgentSummaryVO>('/bar/agent/platform/create', data, { skipVisitTenant: true })

export const updatePlatformAgent = (data: {
  agentId: number
  name?: string
  rateBp?: number
  settleFreezeDays?: number
  newPassword?: string
  remark?: string
}) => request.post<AgentSummaryVO>('/bar/agent/platform/update', data, { skipVisitTenant: true })

export const setPlatformAgentStatus = (agentId: number, status: number) =>
  request.post<boolean>('/bar/agent/platform/status', { agentId, status }, { skipVisitTenant: true })

export const bindShopToAgent = (data: {
  tenantId: number
  inviteCode: string
  rateBpOverride?: number | null
  remark?: string
}) => request.post<unknown>('/bar/agent/platform/bind-shop', data, { skipVisitTenant: true })

export const settleAgentDay = (data: { bizDate: string; includeMock?: boolean }) =>
  request.post<{ bizDate: string; createdRows: number; updatedRows: number; skippedRows: number; totalCommissionFen: number }>(
    '/bar/agent/platform/settle-day',
    data,
    { skipVisitTenant: true }
  )

export const generateAgentPayout = (data: {
  agentId: number
  settleMonth: string
  cutoffDate?: string
  requestId?: string
}) => request.post<AgentPayoutVO>('/bar/agent/platform/payout-generate', data, { skipVisitTenant: true })

export const markAgentPayoutPaid = (data: { payoutId: number; bankVoucher: string; remark?: string }) =>
  request.post<AgentPayoutVO>('/bar/agent/platform/payout-paid', data, { skipVisitTenant: true })

export const getPlatformAgentPayouts = (params: { agentId?: number; pageNo?: number; pageSize?: number }) =>
  request.get<AgentPayoutVO[]>('/bar/agent/platform/payouts', params, { skipVisitTenant: true })

// ========== 6. 生产安全体检与封禁默认演示账号 ==========

export interface SecurityCheckReport {
  prodProfile: boolean
  passed: boolean
  fakePay: boolean
  smsMockEnabled: boolean
  payChannel: string
  activeDefaultAccounts: string[]
  adminUsingDefaultPassword: boolean
  baseRegisterEnabled: boolean
  smsProvider?: string
  smsLiveConfigured?: boolean
  livePrinterVendors?: string[]
  unconfiguredPrinterVendors?: string[]
  warnings?: string[]
  failures: string[]
}

export const getPlatformSecurityCheck = () =>
  request.get<SecurityCheckReport>('/bar/pay/platform/security-check', undefined, { skipVisitTenant: true })

export const disablePlatformDefaultAccounts = () =>
  request.post<{ disabledUsernames: string[]; evictedTokens: number }>(
    '/bar/pay/platform/disable-default-accounts',
    undefined,
    { skipVisitTenant: true }
  )
