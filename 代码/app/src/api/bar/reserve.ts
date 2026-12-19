// 【接口 · 预订和熟客】预订锁台、定金、熟客小抄。
import { request } from '@/utils/request'

// ---------- 6.2 预订锁台和定金 ----------

/** 一条还锁着的预订。金额单位：分 */
export interface Reservation {
  id: number
  tableId: number
  tableNo: string
  name: string
  /** 0.7.3 #9 预订手机号 */
  phone?: string | null
  guests: number
  /** 预计几点到，形如 23:30 */
  arriveTime: string
  /** 预订的是哪个营业日，2026-12-12 这样 */
  reserveDate?: string | null
  /** 是今晚的（桌台上锁着） */
  today?: boolean
  /** 过了那一天还没处理 */
  overdue?: boolean
  deposit: number
  /** 定金怎么收的：1 微信 2 支付宝 */
  method?: number | null
  staffId?: number | null
  staffName?: string | null
  minSpend: number
  remark?: string | null
}
/** 还没处理的预订：今晚的（today）、以后的、过了期没处理的（overdue）都在。桌台上只锁今晚的 */
export const getReservations = () => request<Reservation[]>('GET', '/bar/reserve/list')
/** 接预订。reserveDate 不带就是今晚：今晚的要桌子空着、当场锁上；以后的到那一天才锁。定金只收微信（1）、支付宝（2），可以是 0；收定金时不算实收 */
/** 0.9.5 #5 称呼、手机号都可以不填；手机号填 11 位或 4 位尾号 */
export const createReservation = (b: { tableId: number; name?: string; phone?: string; guests: number; arriveTime: string; reserveDate?: string; deposit: number; method?: number; staffId?: number; minSpend?: number; remark?: string; requestId?: string }) =>
  request<number>('POST', '/bar/reserve/create', b)
/** 0.7.0 / 1.0.2 #4 编辑锁桌预订（称呼/手机号/人数/到店时间/营销/备注/换桌，严禁改定金；仅 updatePhone=true 改手机号） */
export const updateReservation = (b: {
  id: number
  name?: string
  updatePhone?: boolean
  phone?: string
  guests?: number
  arriveTime?: string
  updateStaff?: boolean
  staffId?: number | null
  remark?: string
  targetTableId?: number
}) =>
  request<boolean>('POST', '/bar/reserve/update', b)
/** 0.7.0 转预订：换到另一张空台 */
export const moveReservation = (id: number, targetTableId: number) =>
  request<boolean>('POST', '/bar/reserve/move', { id, targetTableId })
/** 客人到店：开台，定金记成这张单的一笔收款（结账时自动抵）。回开的那张单的编号 */
export const arriveReservation = (id: number) => request<number>('POST', '/bar/reserve/arrive', { id })
/** 取消预订、释台。forfeit 假：退定金（不动钱）；真：爽约没收，定金算进今天的实收 */
export const cancelReservation = (id: number, forfeit: boolean) => request<boolean>('POST', '/bar/reserve/cancel', { id, forfeit })
/** 带着定金的单结清：定金比消费多的，把多的那一截退回去再结清。回退了多少分 */
export const settleDeposit = (orderId: number, clearTable?: boolean) => request<number>('POST', '/bar/pay/settle-deposit', { orderId, clearTable: clearTable || undefined })

/** 已经付掉的一行酒（客人扫码自付、按品分账付掉的）原路退：钱从付它的那一笔里退回去，这一行退掉。回退了多少分。要退款权限和退单权限 */
export const refundPaidItem = (itemId: number, reason?: string) => request<number>('POST', '/bar/pay/refund-item', { itemId, reason: reason || undefined })

// ---------- 6.2 熟客小抄 ----------
/** 一位熟客的小抄：手机尾号、称呼、口味（快捷标签加手写的一句，用 · 连着） */
export interface CustomerNote { tail: string; name: string; pref: string }
/** 全部熟客小抄。店里人人能看 */
export const getCustomerNotes = () => request<CustomerNote[]>('GET', '/bar/customer/notes')
/** 记一条（同一个尾号有了就改；称呼不填就不动原来的）。带 orderId：这张单还没填熟客的，顺手把尾号和称呼填到单上 */
export const saveCustomerNote = (b: { tail: string; name?: string; pref: string; orderId?: number }) => request<boolean>('POST', '/bar/customer/note-save', b)
