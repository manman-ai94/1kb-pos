// 【v62 真数据层 · 0.9.0 #4/#9 统一管理审批中心】
import * as Api from '@/api/bar'
import { me } from '@/utils/session'
import { state, showToast, closeOverlay, openOverlay } from '../core'
import { fail, live, yuan } from './shared'
import { refreshTables } from './tables'
import { refreshLockers } from './wake'

export const canApproveAny = () =>
  !live.on || !!me.owner || !!(me.perms as any).canVoid || !!(me.perms as any).canAdmin

export async function refreshApprovalSummary() {
  if (!live.on) return
  try {
    const s = await Api.getApprovalSummary()
    ;(state as any).approvalSummary = s || { total: 0, voidCount: 0, swapCount: 0, overGiftCount: 0, wineCount: 0, wineAuditRequired: false, canAuditWine: false }
  } catch (e) {}
}

export async function toggleWineAuditSetting(next: boolean): Promise<boolean> {
  if (!live.on || live.busy) return false
  live.busy = true
  try {
    await Api.saveWineAuditSetting(next)
    await refreshApprovalSummary()
    showToast(next ? '已开启存酒入库审核（非管理员存酒需审核入柜）' : '已关闭存酒入库审核（新存酒直接入柜）')
    return true
  } catch (e) {
    fail(e)
    return false
  } finally { live.busy = false }
}

export async function loadApprovalList(tab: 'pending' | 'history' = 'pending', reqType?: number) {
  if (!live.on) return []
  try {
    const rows = await Api.getApprovalList(tab, reqType)
    return (rows || []).map((r: any) => ({
      ...r,
      itemUnitPriceYuan: r.itemUnitPrice != null ? yuan(r.itemUnitPrice) : 0,
      itemAmountYuan: r.itemAmount != null ? yuan(r.itemAmount) : 0,
      swapUnitPriceYuan: r.swapUnitPrice != null ? yuan(r.swapUnitPrice) : 0,
      swapDiffYuan: r.swapDiffAmount != null ? yuan(r.swapDiffAmount) : 0,
      swapOldItems: Array.isArray(r.swapOldItems) ? r.swapOldItems.map((x: any) => ({ ...x, unitPriceYuan: yuan(x.unitPrice || 0), amountYuan: yuan(x.amount || 0) })) : [],
      swapNewItems: Array.isArray(r.swapNewItems) ? r.swapNewItems.map((x: any) => ({ ...x, unitPriceYuan: yuan(x.unitPrice || 0), amountYuan: yuan(x.amount || 0) })) : [],
      overGiftYuan: r.overGiftAmount != null ? yuan(r.overGiftAmount) : 0,
    }))
  } catch (e) {
    fail(e)
    return []
  }
}

export async function submitSwapItem(
  itemIdOrBody: number | { itemIds: number[]; newItems: { productId: number; quantity: number }[]; reason: string },
  newProductId?: number,
  newQuantity?: number,
  reason?: string
) {
  if (live.busy) return false
  live.busy = true
  try {
    const body = typeof itemIdOrBody === 'object'
      ? itemIdOrBody
      : { itemId: itemIdOrBody, newProductId: newProductId!, newQuantity: newQuantity || 1, reason: reason || '客人换品' }
    const res: any = await Api.submitSwapRequest(body)
    await Promise.all([refreshTables(), refreshApprovalSummary()])
    closeOverlay()
    openOverlay('TableDetailSheet', {})
    if (res && res.mode === 'swapped') {
      showToast('换品已生效 · 平价换品已直接出吧台票')
    } else if (res && res.mode === 'swapped_diff') {
      showToast('换品已生效 · 高价新品已挂起待补差，补齐差价后自动出票')
    } else {
      showToast('换品申请已提交（标「换审」），请等待管理员审批')
    }
    return true
  } catch (e) {
    fail(e)
    return false
  } finally { live.busy = false }
}

export async function submitOverGiftOrder(body: { orderId: number; itemIds?: number[]; items?: any[]; reason: string }) {
  if (live.busy) return false
  live.busy = true
  try {
    await Api.submitOverGiftRequest(body)
    await Promise.all([refreshTables(), refreshApprovalSummary()])
    showToast('超额赠送审批已提交，请在「管理审批 → 超额赠送」审核')
    return true
  } catch (e) {
    fail(e)
    return false
  } finally { live.busy = false }
}

export async function reviewApprovalCenter(item: any, approve: boolean, note?: string) {
  if (live.busy || !item || !item.id) return false
  live.busy = true
  try {
    await Api.reviewApproval(item.id, approve, note, item.reqType)
    if (item.reqType === Api.REQ_TYPE_WINE_IN) {
      await Promise.all([refreshLockers().catch(() => {}), refreshApprovalSummary()])
      showToast(approve ? '存酒入库已审核通过，正式入柜' : '已驳回该条存酒入库申请')
      return true
    }
    await Promise.all([refreshTables(), refreshApprovalSummary()])
    if (approve && item.reqType === Api.REQ_TYPE_VOID && item.isGroupPkg) {
      uni.showModal({
        title: '团购退品已通过',
        content: '本系统已自动冲退该团购券并退掉套餐。\n\n请务必同步去美团/抖音商家后台撤回对应团购券，防止平台结算误差！',
        showCancel: false,
        confirmText: '我知道了',
      })
    } else if (approve && item.reqType === Api.REQ_TYPE_SWAP) {
      showToast(item.swapDiffAmount > 0 ? '换品审批通过 · 新品待补差，补清差价后自动出票' : '平价换品通过 · 新品已直接出吧台票')
    } else if (approve && item.reqType === Api.REQ_TYPE_OVER_GIFT) {
      showToast('超额赠送审批已通过并生效')
    } else {
      showToast(approve ? '审批已通过' : '审批已驳回')
    }
    return true
  } catch (e) {
    fail(e)
    return false
  } finally { live.busy = false }
}

export async function cancelSwapDiffItem(itemId: number) {
  if (live.busy || !itemId) return false
  live.busy = true
  try {
    await Api.cancelSwapDiff(itemId)
    await refreshTables()
    showToast('已取消待补差换品，原商品已恢复')
    return true
  } catch (e) {
    fail(e)
    return false
  } finally { live.busy = false }
}
