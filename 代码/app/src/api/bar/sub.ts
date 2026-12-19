// 【接口 · 商业订阅与流水免单】1.0.0 Batch 2（3A + 4C + 5A）
import { request } from '@/utils/request'

export interface SubBill {
  id: number
  billNo: string
  billingMonth: string
  kind: number
  amountFen: number
  channelOrderNetFen: number
  memberTopupNetFen: number
  carryInFen: number
  effectiveNetFen: number
  thresholdFen: number
  payStatus: number
  payMethod: number
  platformPayTxnNo?: string | null
  periodStartAt?: number | string | null
  periodEndAt?: number | string | null
  paidAt?: number | string | null
  remark?: string | null
}

export interface SubStatus {
  tenantId: number
  initialized: boolean
  planType: string
  baseAnnualFeeFen: number
  baseExpireAt?: number | string | null
  trialStartAt?: number | string | null
  trialEndAt?: number | string | null
  aiExpireAt?: number | string | null
  aiMonthlyFeeFen: number
  globalThresholdFen: number
  shopThresholdOverrideFen?: number | null
  effectiveThresholdFen: number
  graceUntilMonth?: string | null
  currentMonth: string
  currentOrderNetFen: number
  currentMemberTopupNetFen: number
  currentCarryInFen: number
  currentEffectiveNetFen: number
  lastWaiverMonth?: string | null
  inTrial: boolean
  baseExpired: boolean
  aiActive: boolean
  waiverReached: boolean
  status?: number
  recentBills: SubBill[]
}

export interface SubCheckoutResult {
  billId: number
  billNo: string
  payNo: string
  amountFen: number
  channel?: string
  payKind?: string
  codeContent?: string
  payParams?: Record<string, string>
  paid: boolean
}

export interface SubBillStatus {
  billId: number
  billNo: string
  payNo?: string | null
  payStatus: number
  paid: boolean
  periodEndAt?: number | string | null
}

export const getSubStatus = () => request<SubStatus>('GET', '/bar/sub/status')
export const createSubCheckout = (kind: number, periods: number, requestId?: string) =>
  request<SubCheckoutResult>('POST', '/bar/sub/checkout', { kind, periods, requestId: requestId || undefined })
export const getSubBillStatus = (billId: number, sync = false) =>
  request<SubBillStatus>('GET', '/bar/sub/bill-status', { billId, sync })
