// 1.6.0 Slice 4（#18）：挂账状况接口封装（独立存放于 sub-report 分包，0 主包体积增量）
import { request } from '@/utils/request'

export interface CreditMethodStat {
  key: string
  label: string
  method?: number | null
  payMethodId?: number | null
  count: number
  amount: number
}

export interface CreditSummary {
  totalCount: number
  totalAmount: number
  unpaidCount: number
  unpaidAmount: number
  pendingAuditCount: number
  pendingAuditAmount: number
  auditedCount: number
  auditedAmount: number
  repaidCount: number
  repaidAmount: number
  byMethod: CreditMethodStat[]
}

export interface CreditSignerOpt {
  signer: string
  creditStaffId?: number | null
  count: number
}

export interface CreditMethodOpt {
  key: string
  label: string
  method?: number | null
  payMethodId?: number | null
}

export interface CreditCardItem {
  id: number
  orderId: number
  tableNo: string
  signer: string
  creditStaffId?: number | null
  creditStaffName?: string | null
  amount: number
  note?: string | null
  status: number
  settled: boolean
  auditStatus: number
  stageCode: 'unpaid' | 'pending_audit' | 'audited'
  stageLabel: string
  bizDate?: string | null
  signedByName: string
  signedAt?: number | string | null
  repaidAmount: number
  repaidMethod?: number | null
  repaidPayMethodId?: number | null
  repaidPayMethodName?: string | null
  repaidByName?: string | null
  repaidAt?: number | string | null
  repaidBizDate?: string | null
  channelRepay?: boolean
  legacyRepay?: boolean
  auditedByName?: string | null
  auditedAt?: number | string | null
  unauditedByName?: string | null
  unauditedAt?: number | string | null
  unauditReason?: string | null
  repayRevokedByName?: string | null
  repayRevokedAt?: number | string | null
  repayRevokeReason?: string | null
  repayRevokeProcessing?: boolean
}

export interface CreditStatusResp {
  summary: CreditSummary
  list: CreditCardItem[]
  truncated: boolean
  totalMatched: number
  amountMasked: boolean
  signers: CreditSignerOpt[]
  tables: string[]
  repayMethods: CreditMethodOpt[]
  canRepay: boolean
  canAudit: boolean
  canUnaudit: boolean
  canRevokeRepay: boolean
  fakePay: boolean
  today: string
}

export interface CreditOrderItemSnap {
  id: number
  productName: string
  specText?: string | null
  unitName?: string | null
  quantity: number
  voidQuantity: number
  giftQuantity: number
  unitPrice: number
  lineAmount: number
  orderedByName?: string | null
}

export interface CreditOrderPaySnap {
  method: number
  label: string
  amount: number
  paidAt?: number | string | null
}

export interface CreditOrderSnap {
  orderId: number
  tableNo: string
  guests?: number | null
  status: number
  openedAt?: number | string | null
  closedAt?: number | string | null
  openedByName?: string | null
  staffName?: string | null
  note?: string | null
  totalAmount: number
  discountAmount: number
  payAmount: number
  paidAmount: number
  creditAmount: number
  items: CreditOrderItemSnap[]
  payments: CreditOrderPaySnap[]
}

export interface CreditRepayLogItem {
  id: number
  action: number
  actionLabel: string
  amount: number
  method?: number | null
  payMethodName?: string | null
  channelTxnNo?: string | null
  refundChannelTxnNo?: string | null
  bizDate?: string | null
  operatorName: string
  operatedAt?: number | string | null
  reason?: string | null
}

export interface CreditDetailResp {
  tab: CreditCardItem
  order?: CreditOrderSnap | null
  logs: CreditRepayLogItem[]
  amountMasked: boolean
  canRepay: boolean
  canAudit: boolean
  canUnaudit: boolean
  canRevokeRepay: boolean
  fakePay: boolean
}

export interface CreditChannelOrderResp {
  channel: string
  subMchId?: string | null
  payNo: string
  amount: number
  kind: string
  codeContent?: string | null
  params?: Record<string, any>
}

export function getCreditStatus(params: {
  fromDate?: string
  toDate?: string
  signer?: string
  creditStaffId?: number
  tableNo?: string
  payMethodKey?: string
  statusFilter?: string
}) {
  const q: Record<string, any> = {}
  if (params.fromDate) q.fromDate = params.fromDate
  if (params.toDate) q.toDate = params.toDate
  if (params.signer) q.signer = params.signer
  if (params.creditStaffId) q.creditStaffId = params.creditStaffId
  if (params.tableNo) q.tableNo = params.tableNo
  if (params.payMethodKey) q.payMethodKey = params.payMethodKey
  if (params.statusFilter) q.statusFilter = params.statusFilter
  return request<CreditStatusResp>('GET', '/bar/pay/credit-status', q)
}

export const getCreditDetail = (id: number) =>
  request<CreditDetailResp>('GET', '/bar/pay/credit-detail', { id })

export const repayCreditOffline = (id: number, method: number, payMethodId?: number, requestId?: string) =>
  request<boolean>('POST', '/bar/pay/credit-repay', {
    id,
    method,
    payMethodId: payMethodId || undefined,
    requestId: requestId || undefined,
  })

export const createCreditRepayChannel = (id: number, method: number, payMethodId?: number, requestId?: string) =>
  request<CreditChannelOrderResp>('POST', '/bar/pay/credit-repay-channel', {
    id,
    method,
    payMethodId: payMethodId || undefined,
    requestId: requestId || undefined,
  })

export const auditCreditRepay = (id: number, requestId?: string) =>
  request<boolean>('POST', '/bar/pay/credit-audit', { id, requestId: requestId || undefined })

export const unauditCreditRepay = (id: number, reason: string, requestId?: string) =>
  request<boolean>('POST', '/bar/pay/credit-unaudit', { id, reason, requestId: requestId || undefined })

export const revokeCreditRepay = (id: number, reason: string, requestId?: string) =>
  request<boolean>('POST', '/bar/pay/credit-repay-revoke', { id, reason, requestId: requestId || undefined })
