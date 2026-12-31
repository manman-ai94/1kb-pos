// 【接口 · 客人端和实时任务】店员顶部实时任务；客人扫桌码（不登录）用的接口。
import { request } from '@/utils/request'
import type { PlaceItem, SpecGroup } from './base'
import type { RecipeGroupVO } from './shop'

// ---------- 6.2 顶部实时任务（店员）、客人端（不登录，只认桌码） ----------

/** 顶部实时任务的一条：call 呼叫服务、wine 申请取存酒、qr_known 熟桌扫码加单、qr_empty 空台扫码开的桌、gift 跨桌赠酒要送 */
export interface LiveEvent {
  id: number
  kind: 'call' | 'wine' | 'qr_known' | 'qr_empty' | 'gift'
  tableNo: string
  orderId?: number | null
  /** wine：哪一瓶存酒 */
  refId?: number | null
  title: string
  sub?: string | null
  createdAt: number
}
export const getLiveList = () => request<LiveEvent[]>('GET', '/bar/live/list')
/** 认领（我来送、我来取）或者看过（查看）。回做没做成：同事先点了是假 */
export const handleLive = (id: number) => request<boolean>('POST', '/bar/live/handle', { id })

export interface GuestShopInfo {
  shopName?: string
  shortName?: string | null
  contactPhone?: string | null
  complaintPhone?: string | null
  address?: string | null
  latitude?: number | null
  longitude?: number | null
  openWeekdays?: number[]
  openTimeSlots?: { start: string; end: string }[]
  notice?: string | null
  media?: {
    bannerUrls?: string[]
    doorUrl?: string | null
    logoUrl?: string | null
    bizLicenseUrl?: string | null
    foodLicenseUrl?: string | null
  } | null
  openNow?: boolean
  openHoursText?: string
}

export interface GuestMenu {
  shopName: string
  tableNo: string
  staffName?: string | null
  categories: { id: number; name: string; iconUrl?: string | null; displayMode?: number }[]
  products: { id: number; categoryId: number; name: string; enName?: string | null; picUrl?: string | null; price: number; flavor?: string | null; intro?: string | null; strength?: number | null; sweetness?: number | null; freshness?: number | null; specs?: SpecGroup[] | null; recipes?: RecipeGroupVO[] | null; skus?: { id: number; name: string; price: number; isDefault?: boolean; soldOut: boolean; remainQty?: number | null; soldOutReason?: string | null; windowText?: string | null }[]; defaultAvailSkuId?: number | null; soldOut: boolean; remainQty?: number | null; soldOutReason?: string | null; windowText?: string | null; featured?: boolean }[]
  lastProductId?: number | null
  /** 客人能不能自己下单付款（接上支付通道以前是假） */
  canOrder: boolean
  /** 1.1.0 Batch 1：门店公示信息与营业时段实时状态 */
  shopInfo?: GuestShopInfo | null
  openNow?: boolean
}
export interface GuestBill {
  tableNo: string
  lines: { name: string; spec?: string | null; quantity: number; amount: number; gift: boolean; paid: boolean }[]
  unpaid: number
}
export interface GuestWine {
  id: number
  productName: string
  customerName: string
  remain: number
  locker?: string | null
  daysLeft?: number | null
  requested: boolean
}
export const guest = { auth: false as const }
export const guestMenu = (t: string) => request<GuestMenu>('GET', '/bar/guest/menu', { t }, guest)
export const guestBill = (t: string) => request<GuestBill>('GET', '/bar/guest/bill', { t }, guest)
export interface GuestOrderResp {
  tableNo: string
  names: string[]
  amount: number
  paid?: boolean
  paymentId?: number
  payNo?: string
  channel?: string
  payKind?: string
  codeContent?: string
  payParams?: Record<string, string>
}
export interface GuestGiftResp {
  targetNo: string
  drinkName: string
  price: number
  fromLabel: string
  message: string
  paid?: boolean
  paymentId?: number
  payNo?: string
  channel?: string
  payKind?: string
  codeContent?: string
  payParams?: Record<string, string>
}
export interface GuestPayStatus {
  paymentId?: number | null
  payNo?: string
  paid: boolean
  canceled: boolean
  orphan: boolean
  statusText: string
}
export const guestOrder = (t: string, items: PlaceItem[], requestId?: string, wxCode?: string, payMode?: string) =>
  request<GuestOrderResp>('POST', '/bar/guest/order', { t, items, requestId: requestId || undefined, wxCode: wxCode || undefined, payMode: payMode || undefined }, guest)
/** 请邻桌喝一杯：能送的邻桌（别的在座的桌，只有桌号和人数） */
export const guestNeighbors = (t: string) => request<{ tableNo: string; guests: number }[]>('GET', '/bar/guest/neighbors', { t }, guest)
/** 请邻桌喝一杯（先付后出，1.0.0 支持真通道异步支付）。price 单位：分 */
export const guestGift = (t: string, toTableNo: string, productId: number, anonymous: boolean, message: string, requestId?: string, wxCode?: string, payMode?: string) =>
  request<GuestGiftResp>('POST', '/bar/guest/gift', { t, toTableNo, productId, anonymous, message, requestId: requestId || undefined, wxCode: wxCode || undefined, payMode: payMode || undefined }, guest)
/** 1.0.0 Batch 1：客人支付结果轮询（支持 paymentId 或 payNo） */
export const guestPayStatus = (t: string, target: number | { paymentId?: number | null; payNo?: string | null }, sync = false) => {
  const q: Record<string, any> = { t, sync }
  if (typeof target === 'number') {
    q.paymentId = target
  } else {
    if (target.paymentId != null) q.paymentId = target.paymentId
    if (target.payNo) q.payNo = target.payNo
  }
  return request<GuestPayStatus>('GET', '/bar/guest/pay-status', q, guest)
}
/** 邻桌婉拒赠酒（店员在桌台详情里点）：钱原路退回送酒的人，这一行退掉。回退了多少分 */
export const declineGift = (itemId: number) => request<number>('POST', '/bar/live/gift-decline', { id: itemId })
export const guestCall = (t: string, text: string) => request<boolean>('POST', '/bar/guest/call', { t, text }, guest)
export const guestWines = (t: string) => request<GuestWine[]>('GET', '/bar/guest/wines', { t }, guest)
export const guestWinePickup = (t: string, wineId: number) => request<boolean>('POST', '/bar/guest/wine-pickup', { t, wineId }, guest)
