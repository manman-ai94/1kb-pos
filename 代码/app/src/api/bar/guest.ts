// 【接口 · 客人端和实时任务】店员顶部实时任务；客人扫桌码（不登录）用的接口。
import { request } from '@/utils/request'
import type { PlaceItem, SpecGroup } from './base'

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

export interface GuestMenu {
  shopName: string
  tableNo: string
  staffName?: string | null
  categories: { id: number; name: string }[]
  products: { id: number; categoryId: number; name: string; enName?: string | null; price: number; flavor?: string | null; strength?: number | null; sweetness?: number | null; freshness?: number | null; specs?: SpecGroup[] | null; soldOut: boolean; featured?: boolean }[]
  lastProductId?: number | null
  /** 客人能不能自己下单付款（接上支付通道以前是假） */
  canOrder: boolean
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
/** 客人自己点单（先付后出）。现在只有开着模拟到账的环境能点。回这一轮的酒名和付了多少（分） */
export const guestOrder = (t: string, items: PlaceItem[], requestId?: string) =>
  request<{ tableNo: string; names: string[]; amount: number }>('POST', '/bar/guest/order', { t, items, requestId: requestId || undefined }, guest)
/** 请邻桌喝一杯：能送的邻桌（别的在座的桌，只有桌号和人数） */
export const guestNeighbors = (t: string) => request<{ tableNo: string; guests: number }[]>('GET', '/bar/guest/neighbors', { t }, guest)
/** 请邻桌喝一杯（先付后出）。现在只有开着模拟到账的环境能点。price 单位：分 */
export const guestGift = (t: string, toTableNo: string, productId: number, anonymous: boolean, message: string, requestId?: string) =>
  request<{ targetNo: string; drinkName: string; price: number; fromLabel: string; message: string }>('POST', '/bar/guest/gift', { t, toTableNo, productId, anonymous, message, requestId: requestId || undefined }, guest)
/** 邻桌婉拒赠酒（店员在桌台详情里点）：钱原路退回送酒的人，这一行退掉。回退了多少分 */
export const declineGift = (itemId: number) => request<number>('POST', '/bar/live/gift-decline', { id: itemId })
export const guestCall = (t: string, text: string) => request<boolean>('POST', '/bar/guest/call', { t, text }, guest)
export const guestWines = (t: string) => request<GuestWine[]>('GET', '/bar/guest/wines', { t }, guest)
export const guestWinePickup = (t: string, wineId: number) => request<boolean>('POST', '/bar/guest/wine-pickup', { t, wineId }, guest)
