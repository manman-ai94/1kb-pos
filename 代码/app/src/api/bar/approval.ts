// 【接口 · 0.9.0 #4/#9 统一管理审批中心（退品 / 换品 / 超额赠送 / 审核记录）】
import { request } from '@/utils/request'
import type { PlaceItem } from './base'

export const REQ_TYPE_VOID = 1
export const REQ_TYPE_SWAP = 2
export const REQ_TYPE_OVER_GIFT = 3
export const REQ_TYPE_WINE_IN = 4

export interface ApprovalSummary {
  total: number
  voidCount: number
  swapCount: number
  overGiftCount: number
  wineCount?: number
  wineAuditRequired?: boolean
  canAuditWine?: boolean
  canToggleWineAudit?: boolean
}

export interface ApprovalItem {
  id: number
  orderId: number
  tableNo: string
  orderNo: string
  reqType: number
  itemId?: number | null
  itemName?: string | null
  itemUnitPrice?: number | null
  itemAmount?: number | null
  quantity?: number | null
  part?: string | null
  paidMark?: boolean | null
  isGroupPkg?: boolean | null
  reason: string
  /** 0 待审 1 通过 2 驳回 */
  status: number
  applicantId: number
  applicantName: string
  appliedAt: number | string
  reviewerId?: number | null
  reviewerName?: string | null
  reviewedAt?: number | string | null
  reviewNote?: string | null
  swapProductId?: number | null
  swapProductName?: string | null
  swapUnitPrice?: number | null
  swapQuantity?: number | null
  swapDiffAmount?: number | null
  swapNewItemId?: number | null
  swapOldItems?: { itemId: number; productName: string; unitPrice: number; quantity: number; amount: number }[] | null
  swapNewItems?: { productId: number; productName: string; unitPrice: number; quantity: number; amount: number; newItemId?: number | null }[] | null
  overGiftAmount?: number | null
  overGiftSummary?: string | null
  wineCustomerName?: string | null
  winePhoneTail?: string | null
  wineRemain?: number | null
  wineRemainText?: string | null
  wineLocker?: string | null
  wineExpireAt?: string | null
  winePhotoUrl?: string | null
}

export const getApprovalSummary = () =>
  request<ApprovalSummary>('GET', '/bar/approval/summary')

export const getApprovalList = (tab: 'pending' | 'history' = 'pending', reqType?: number) => {
  const q: Record<string, any> = { tab }
  if (reqType != null) q.reqType = reqType
  return request<ApprovalItem[]>('GET', '/bar/approval/list', q)
}

export const submitSwapRequest = (body: {
  itemId?: number
  itemIds?: number[]
  newProductId?: number
  newQuantity?: number
  newItems?: { productId: number; quantity: number }[]
  reason: string
}) =>
  request<{ mode: string; requestId: number }>('POST', '/bar/approval/swap-submit', body)

export const submitOverGiftRequest = (body: { orderId: number; itemIds?: number[]; items?: PlaceItem[]; reason: string }) =>
  request<{ mode: string; requestId: number }>('POST', '/bar/approval/over-gift-submit', body)

export const reviewApproval = (requestId: number, approve: boolean, note?: string, reqType?: number, restoreSoldout?: boolean) =>
  request<boolean>('POST', '/bar/approval/review', { requestId, approve, note, reqType, restoreSoldout })

export const cancelSwapDiff = (itemId: number) =>
  request<boolean>('POST', '/bar/approval/cancel-swap-diff', { itemId })
