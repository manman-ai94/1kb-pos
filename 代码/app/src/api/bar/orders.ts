// 【接口 · 今日订单】订单列表和明细。
import { request } from '@/utils/request'
import type { AdjustLog, RefundLog } from './pay'
import type { PayDetailLine } from './base'

// ---------- 今日订单 ----------
/**
 * 今日订单的一行：一次结清，或者一次反结账。金额单位：分。
 * 顶上的单数 = 结清行 − 反结账行，金额 = 各行的 amount 相加
 */
export interface ClosedOrder {
  /** 订单编号，点进去看这张单用 */
  id: number
  /** 这条结清（反结账）记录的编号 */
  settleId: number
  /** settle 结清、reopen 反结账 */
  kind: 'settle' | 'reopen'
  tableNo: string
  guests: number
  openedByName: string
  /** 谁结清的、谁反结账的。老数据是空 */
  operatorName: string | null
  /** 这条记录的时间（结清或反结账的时间），毫秒 */
  closedAt: number
  /** 应收 */
  payAmount: number
  /** 结清行：这次结清之后退掉的；反结账行：0 */
  refundAmount: number
  /** 结清行 = 应收 − 之后退掉的；反结账行 = −应收 */
  amount: number
  /** 这次结清后来被反结账了 */
  reopened: boolean
  /** 6.2：这张单收到的钱是哪几种方式（1 微信 2 支付宝 3 现金 4 团购券 5 会员卡 90 自定义），钱多的在前 */
  methods?: number[]
  /** 1.3.0 Slice 3：对应各笔冻结后的真实方式名（去重，钱多的在前） */
  methodNames?: string[]
  /** 6.2：这张单签单还没回款的（不在实收里）。没有是 0 */
  credit?: number
  /** 0.6.9：原位全退冲回时作废掉的签单金额（分）。没有是 0 */
  voidedCredit?: number
  /** 6.2：签单的那一行，钱后来真回了款（作废的不算） */
  creditRepaid?: boolean
  /** 6.2：1 预订到店开的单 2 爽约没收定金记成的单（只有钱、没有酒） */
  reserveKind?: number
  /** 6.2：结清那一刻单上收钱的几行 */
  lines?: { name: string; quantity: number; amount: number }[]
  /** 0.9.3 #13 本单（或该桌当次）关联的会员充值，分。老后端没有 */
  topups?: OrderTopupRow[] | null
  /** 0.9.3 #13 本单送的酒（含开台例送、券核销赠饮；退掉的 voided 为真），amount 是原价，分。老后端没有 */
  gifts?: OrderGiftRow[] | null
  /** 1.0.2 #6 物理桌台编号、营销姓名、下单时间、可复台判定、在柜存酒提醒、精确分通道可退明细 */
  tableId?: number | null
  staffName?: string | null
  openedAt?: number | null
  canReopenTable?: boolean | null
  reopenBlockReason?: string | null
  hasActiveWine?: boolean | null
  methodBreakdown?: {
    method: number
    payMethodId?: number | null
    label: string
    paidAmount: number
    refundedAmount: number
    refundableAmount: number
    online?: boolean
    groupon?: boolean
    credit?: boolean
    countInRev?: boolean
  }[] | null
  /** 1.5.0 #1：门店代金券抵扣总额（分，纯优惠不计实收）、结构化支付明细与脱敏/全退标记 */
  voucherOff?: number
  payDetails?: PayDetailLine[] | null
  fullReversed?: boolean
  amountMasked?: boolean
  /** 1.6.0 #16/#17：订单所属营业日、是否当前营业日、营销/下单人ID、整单退款权与修改归属权 */
  bizDate?: string | null
  isCurrentBizDay?: boolean | null
  staffId?: number | null
  openedBy?: number | null
  canRefundAll?: boolean | null
  refundBlockReason?: string | null
  canEditAttribution?: boolean | null
  /** v1.7.0 #2：是否已清台离桌（open_key == null） */
  cleared?: boolean | null
}
/** v1.7.0 #2：订单待收 / 订单已收 单笔订单（批次）明细，金额单位为整数分 */
export interface ReportOrderItem {
  rowKey: string
  tab: 'pending' | 'paid'
  orderId: number
  batchId?: number | null
  batchNo?: number | null
  settleId?: number | null
  tableId?: number | null
  tableNo: string
  quickOrder?: boolean
  cleared?: boolean
  onTable?: boolean
  orderStatus?: number
  orderNo5?: string
  bizDate?: string
  isCurrentBizDay?: boolean
  openedAt?: number | null
  paidAt?: number | null
  staffId?: number | null
  staffName?: string | null
  orderedBy?: number | null
  orderedByName?: string | null
  selfOrder?: boolean
  itemCount?: number
  amount: number
  paidAmount?: number
  revenueAmount?: number
  unpaidAmount?: number
  refundAmount?: number
  creditAmount?: number
  voidedCredit?: number
  creditUnpaid?: boolean
  creditRepaid?: boolean
  countedInRevenue?: boolean
  voucherOff?: number
  reversed?: boolean
  prepayPending?: boolean
  cashCall?: boolean
  pendingVoidCount?: number
  reserveKind?: number
  tag?: string
  methods?: number[]
  methodNames?: string[]
  paySummary?: string
  payDetails?: PayDetailLine[]
  wholeOrderPay?: boolean
  canEditAttribution?: boolean
  amountMasked?: boolean
  orderBatchCount?: number
  lines?: { name: string; quantity: number; amount: number; recipeText?: string; unitName?: string; skuName?: string; isCombo?: boolean; isGroupPkg?: boolean }[]
}
export interface OrderReportTabs {
  bizDate: string
  currentBizDate: string
  isCurrentBizDay: boolean
  pendingItems: ReportOrderItem[]
  paidItems: ReportOrderItem[]
  clearedOrders: ClosedOrder[]
}
/** 0.9.3 #13 订单详情「充值」栏的一行 */
export interface OrderTopupRow { id?: number; cardName?: string | null; phoneTail?: string | null; principal?: number | null; gift?: number | null; amount?: number | null; payMethod?: number | null; staffName?: string | null; at?: number | null; undone?: boolean | null }
/** 0.9.3 #13 订单详情「赠送」栏的一行 */
export interface OrderGiftRow { name: string; quantity: number; amount?: number | null; voided?: boolean | null; openGift?: boolean | null; reason?: string | null }
/** 某一天的退单、赠送、退款明细，晚的在前。退单赠送列的时候先 mergeAdjusts() 合成一次一行，小标签用 adjustTags() */
export interface DayLog {
  adjusts: AdjustLog[]
  refunds: RefundLog[]
  /**
   * 这一天的手动赠送：几份、多少钱，扣掉送了又退的（那杯算退单），跟老板工作台"赠送"那一格同一个数（后端算好的：
   * 退掉的是不是手动送的要看那条赠送，它可能在前一天，界面上自己加不准）。送在前一天、退在这一天的是负的。按优惠送的不在里面
   */
  giftCount?: number
  giftAmount?: number
  /** 这一天按预设优惠送了几次（送了又退不减） */
  promoGiftTimes?: number
}
/**
 * 某个营业日的订单（结清、反结账），晚的在前。date 形如 2026-11-29，不填是今天；最多往前 7 天。
 * 人人能看每一行（收银、退款、反结账要用）；顶上的合计界面上只在 view.sales 时显示
 */
/** 6.2 免低消、取消免低消。要岗位能退款 */
export const waiveMinSpend = (orderId: number, waived: boolean) => request<boolean>('POST', '/bar/pay/min-waive', { orderId, waived })
/** 6.2 按品分账：勾几样酒先付掉（method：1 微信 2 支付宝 3 现金），金额后端算。回这一笔收款的编号；扫码的是等待支付，要再 fakeConfirm */
export const payItems = (orderId: number, method: number, itemIds: number[], requestId?: string, payMethodId?: number) =>
  request<number>('POST', '/bar/pay/pay-items', { orderId, method, payMethodId: payMethodId || undefined, itemIds, requestId: requestId || undefined })
/** 0.8.0 #6 按单/按品现金+微信/支付宝组合付款 */
export const payItemsMixed = (orderId: number, itemIds: number[], cashAmount: number, otherMethod: number, requestId?: string) =>
  request<{ cashPaymentId: number; scanPaymentId: number; scanAmount: number }>('POST', '/bar/pay/pay-items-mixed', {
    orderId, itemIds, cashAmount, otherMethod, requestId: requestId || undefined,
  })
/** 6.2 签单账本的一条。金额单位：分 */
export interface CreditTab {
  id: number
  orderId: number
  batchId?: number | null
  markItems?: string | null
  tableNo: string
  signer: string
  creditStaffId?: number | null
  creditStaffName?: string | null
  amount: number
  note?: string | null
  /** 回款了 */
  settled: boolean
  auditStatus?: number
  signedByName: string
  signedAt: number
  repaidAmount?: number | null
  repaidMethod?: number | null
  repaidPayMethodId?: number | null
  repaidPayMethodName?: string | null
  repaidAt?: number | null
  repaidBizDate?: string | null
  auditedByName?: string | null
  auditedAt?: number | null
  channelRepay?: boolean
}
/** 1.4.0 #21 本店可选挂账签单员工 */
export interface EligibleCreditStaff {
  userId: number
  name: string
  staffNo?: string
  owner: boolean
  unlimited: boolean
  creditSignCap?: number | null
  creditInFlight: number
  creditLeft?: number | null
}
export const getCreditEligibleStaff = () => request<EligibleCreditStaff[]>('GET', '/bar/pay/credit-eligible-staff')
/** 6.2 → 1.4.0 #21 → v1.7.0 #6 挂账：必传本店在职已开通挂账员工 creditStaffUserId；支持按批次(batchId)/按品(itemIds)挂账且永不自动清台 */
export const signCredit = (
  orderId: number,
  creditStaffUserId: number,
  signer?: string,
  note?: string,
  requestId?: string,
  clearTable?: boolean,
  batchId?: number,
  itemIds?: number[],
) =>
  request<number>('POST', '/bar/pay/credit-sign', {
    orderId,
    creditStaffUserId,
    signer: signer || undefined,
    note: note || undefined,
    requestId: requestId || undefined,
    clearTable: typeof clearTable === 'boolean' ? clearTable : undefined,
    batchId: batchId && batchId > 0 ? batchId : undefined,
    itemIds: itemIds && itemIds.length ? itemIds : undefined,
  })
/** 1.4.0 #20 撤销未回款签单：释放挂账人额度并恢复 STATUS_OPEN */
export const revokeCredit = (orderId: number, tabId?: number, reason?: string) =>
  request<boolean>('POST', '/bar/pay/revoke-credit', { orderId, tabId: tabId || undefined, reason: reason || undefined })
/** 6.2 签单回款：按回款的方式（1 微信 2 支付宝 3 现金）补一笔真的收款，并入今天的实收。要交班权限 */
export const repayCredit = (id: number, method: number, requestId?: string, payMethodId?: number) =>
  request<boolean>('POST', '/bar/pay/credit-repay', { id, method, payMethodId: payMethodId || undefined, requestId: requestId || undefined })
export const getCreditList = () => request<CreditTab[]>('GET', '/bar/pay/credit-list')
export const getCreditSigners = () => request<string[]>('GET', '/bar/pay/credit-signers')
/** 6.2 订单里原位全退冲回：已结清的单收到的钱按原来的方式全部退回，单子仍是已结清。回这次退了多少分。要岗位能退款 */
export const refundAll = (orderId: number, reason: string, requestId?: string) =>
  request<number>('POST', '/bar/pay/refund-all', { orderId, reason, requestId: requestId || undefined })
/** 6.2 订单里原位改收款方式：已结清的单某一笔在现金、微信、支付宝之间改（method：1 微信 2 支付宝 3 现金）。要岗位能退款 */
export const changePayMethod = (paymentId: number, method: number, requestId?: string, payMethodId?: number) =>
  request<boolean>('POST', '/bar/pay/change-method', { paymentId, method, payMethodId: payMethodId || undefined, requestId: requestId || undefined })
/** v1.7.0 #2：订单报表三栏接口（订单待收 / 订单已收 / 已清台） */
export const getOrderReportTabs = (date?: string) =>
  request<OrderReportTabs>('GET', '/bar/order/report-tabs', date ? { date } : {})
