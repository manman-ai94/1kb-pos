// 【接口 · 会员储值】查卡、充值、扣卡、流水、撤回充值。
import { request } from '@/utils/request'
import type { ClosedOrder, DayLog } from './orders'

// ---------- 0.6.0 会员储值（模块 member） ----------
export interface MemberCard { id: number; phone: string; phoneTail: string; name: string; principalBalance: number; giftBalance: number; balance: number; totalTopup: number; totalSpend: number; status: number }
export const findMemberCard = (phone: string) => request<MemberCard | null>('GET', '/bar/member/find', { phone })
/** 0.9.5 #8 用这张单开台 / 预订登记的 11 位手机号找卡（店员拿不到完整号码时用）。只留了 4 位尾号的单回空，不按尾号猜 */
export const findMemberCardByOrder = (orderId: number) => request<MemberCard | null>('GET', '/bar/member/find', { orderId })
export const getMemberCards = (q?: string) => request<MemberCard[]>('GET', '/bar/member/list', q ? { q } : {})
/** 充值（没有卡就建卡）。金额单位：分；payMethod 1 微信 2 支付宝 3 现金 */
/** 0.6.4：staffId 是这笔充值的业绩算给谁（不传是操作的人）；tableNo 是在哪一桌充的（不传是无桌散充，排行里归到"吧台"） */
export const memberTopup = (body: { phone: string; name?: string; principal: number; gift?: number; payMethod: number; staffId?: number; tableNo?: string; requestId?: string }) => request<number>('POST', '/bar/member/topup', body)
/** 一张卡的一条流水。type：1 充值 2 扣卡消费 3 退款退回卡里 4 撤回充值；金额单位分，扣的是负数 */
export interface MemberTxn { id: number; type: number; principalDelta: number; giftDelta: number; payMethod: number | null; orderId: number | null; undone: boolean; operatedAt: number; note: string | null; who: string | null; staffId: number | null; staffName: string | null; tableNo: string | null }
/** 一张卡的流水，新的在前，最多 200 条。要能经手现金 */
export const getMemberTxns = (cardId: number) => request<MemberTxn[]>('GET', '/bar/member/txns', { cardId })
/** 撤回一笔充值：卡里的本金、赠送都还够这一笔才撤得了；业绩和提成冲回原归属员工。要能经手现金，还要有退款权限 */
export const memberTopupUndo = (txnId: number, reason?: string, requestId?: string) => request<number>('POST', '/bar/member/topup-undo', { txnId, reason: reason || undefined, requestId: requestId || undefined })
export interface TableTopup {
  id: number
  cardId: number
  phone: string | null
  phoneTail: string | null
  cardName: string | null
  principalDelta: number
  giftDelta: number
  payMethod: number | null
  staffId: number | null
  staffName: string | null
  tableNo: string | null
  operatedAt: number
  /** 0.9.0 #1 是否已撤销（充值页签灰化划杠留痕） */
  undone?: boolean
}
export const getTodayTopups = (tableNo?: string) =>
  request<TableTopup[]>('GET', '/bar/member/today-topups', tableNo ? { tableNo } : {})
export const sendSmsCode = (phone: string, scene?: string) =>
  request<{ expiresIn: number; mockCode: string }>('POST', '/bar/member/sms-send', { phone, scene: scene || 'member_pay' })
export const verifySmsCode = (phone: string, code: string, scene?: string) =>
  request<boolean>('POST', '/bar/member/sms-verify', { phone, code, scene: scene || 'member_pay' })
export const memberPay = (orderId: number, cardId: number, amount: number, clearTable?: boolean, requestId?: string, smsCode?: string, requireSms?: boolean, itemIds?: number[]) =>
  request<number>('POST', '/bar/member/pay', {
    orderId, cardId, amount,
    clearTable: clearTable || undefined,
    requestId: requestId || undefined,
    smsCode: smsCode || undefined,
    requireSms: requireSms ? true : undefined,
    itemIds: itemIds && itemIds.length ? itemIds : undefined,
  })

/** 1.0.5 Batch 4A（3A 结账动态会员价）：绑定/取消绑定会员卡启用动态会员价（cardId 传 null 取消） */
export const memberApplyPrice = (orderId: number, cardId: number | null) =>
  request<any>('POST', '/bar/member/apply-price', { orderId, cardId })

/** 1.0.5 Batch 4A（3A + 4A 会员卡结账只读预览） */
export interface MemberPayPreview {
  orderId: number
  due: number
  maxPayable: number
  capAll: number
  capPrincipal: number
  capGift: number
  b0: number
  b1: number
  b2: number
  b3: number
  pUsed: number
  gUsed: number
  defaultFromPrincipal: number
  defaultFromGift: number
  hasForbidden: boolean
  hasRestricted: boolean
  memberPriceCardId: number | null
  currentMemberPriceOff: number
  potentialMemberPriceOff: number
  rejectReason: string | null
}
export const memberPayPreview = (orderId: number, cardId?: number | null, itemIds?: number[]) =>
  request<MemberPayPreview>('GET', '/bar/member/pay-preview', {
    orderId,
    cardId: cardId != null ? cardId : undefined,
    itemIds: itemIds && itemIds.length ? itemIds.join(',') : undefined,
  })

/** 桌台页一次取齐：所有还占着桌、没结清的单的详情（每一张跟 getOrder 回的一样）。0.6.0-Prep 加的，省得一张单调一次 */
export const getOpenDetails = () => request<any[]>('GET', '/bar/order/open-details')
export const getClosedOrders = (date?: string) => request<ClosedOrder[]>('GET', '/bar/order/closed-list', date ? { date } : {})
/** 某个营业日的退单、赠送、退款明细。date 不填是今天；最多往前 7 天。要有交班权限或者能看营业数 */
export const getDayLog = (date?: string) => request<DayLog>('GET', '/bar/order/day-log', date ? { date } : {})
