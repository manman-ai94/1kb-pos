// 【v62 真数据层 · 会员储值】查卡、建卡充值、扣卡结账、充值流水和撤回。
import * as Api from '@/api/bar'
import { me } from '@/utils/session'
import { ridKeeper } from '@/utils/rid'
import { state, tmp, fmt, showToast, closeOverlay, openOverlay } from '../core'
import { K, LABEL, METHOD, fail, fen, hhmmOn, live, yuan } from './shared'
import { refreshTables } from './tables'
import { P, afterMoney, checkoutLost, collect, collectFor, leaveLostCheckout, linkRid, loadPay, overDeposit, payRid, syncCheckoutAfterFail } from './orders'
import { loadTeamRank, refreshBoard } from './board'

// ---------- 0.6.1 会员储值（界面在 overlays/MemberSheet.vue、logic/member63.ts）----------
export const cardOf = (c: any) => ({ id: c.id, phone: c.phone, name: c.name || '', principal: yuan(c.principalBalance), gift: yuan(c.giftBalance), balance: yuan(c.balance), totalTopup: yuan(c.totalTopup) })
export function memberReady() {
  if (!me.modules.includes('member')) { showToast('这家店还没开通会员储值', true); return false }
  if ((me.perms as any).canCash === false) { showToast('会员储值要能经手现金，请交给吧台', true); return false }
  return true
}
// 结账页能不能直接扣卡：有没核销的团购套餐、联台一起结、定金比消费多这三种先照原来的路办
export function memberPayAllowed() {
  if (P.info && P.info.setDue > 0) { showToast('请先核销团购套餐券', true); return false }
  if (P.link && state.checkout.includeLinked) { showToast('联台一起结的，先用别的方式收；要扣卡请改成"仅结本桌"', true); return false }
  if (state.checkout.splitMode) { showToast('按品分账先用别的方式收', true); return false }
  if (!P.info || yuan(P.info.normalDue) <= 0) { showToast('这张单现在没有要收的钱', true); return false }
  return true
}
export async function memberSearch(q: string) {
  try { return (await Api.getMemberCards(q)).filter((c) => c.status === 0 || c.status == null).map(cardOf) } catch (e) { fail(e); return [] }
}
export const topupRid = ridKeeper()
export async function memberTopupNow(f: { phone: string; name: string; principal: number; gift: number; method: string; staff?: string; table?: string }) {
  if (live.busy) return null
  if (!/^1\d{10}$/.test(f.phone)) { showToast('请填完整的 11 位手机号', true); return null }
  if (!(f.principal >= 1)) { showToast('充值金额至少 1 元', true); return null }
  live.busy = true
  try {
    await Api.memberTopup({ phone: f.phone, name: f.name || undefined, principal: fen(f.principal), gift: f.gift > 0 ? fen(f.gift) : undefined, payMethod: METHOD[f.method],
      // 0.6.4：充值算业绩。算给谁（选的那位员工，没选是操作的人）、在哪一桌充的（没有就是无桌散充）
      staffId: (f.staff && K.staffByName[f.staff]) || undefined, tableNo: f.table || undefined, requestId: topupRid.get() })
    topupRid.done()
    const c = await Api.findMemberCard(f.phone)
    await refreshTables().catch(() => {})
    if (state.role === 'boss') refreshBoard().catch(() => {})
    showToast(`充值成功 ${fmt(f.principal)}${f.gift > 0 ? ' · 送 ' + fmt(f.gift) : ''}${c ? ' · 余额 ' + fmt(yuan(c.balance)) : ''}`)
    return c ? cardOf(c) : null
  } catch (e: any) { if (e && e.code === Api.REQUEST_ID_REUSED) topupRid.done(); fail(e); return null } finally { live.busy = false }
}
// 充值流水（只列充值和撤回这两种，会员面板"充值流水"用）
export async function memberTxns(cardId: number) {
  try {
    return (await Api.getMemberTxns(cardId)).filter((t) => t.type === 1 || t.type === 4).map((t) => ({
      id: t.id, undo: t.type === 4, undone: !!t.undone, principal: yuan(t.principalDelta), gift: yuan(t.giftDelta), method: LABEL[t.payMethod as number] || '',
      at: t.operatedAt ? hhmmOn(t.operatedAt) : '', staff: t.staffName || t.who || '', table: t.tableNo || '',
    }))
  } catch (e) { fail(e); return [] }
}
// 能不能撤回充值：跟后端一个口径——能经手现金，并且有退款权限
export const memberCanUndo = () => (me.perms as any).canCash !== false && !!me.perms.canRefund
export const undoRid = ridKeeper()
// 撤回一笔充值。成了回这张卡最新的样子（余额变了）；看板上的今日充值、业绩排行跟着重取
export async function memberUndoNow(txnId: number, phone: string) {
  if (live.busy) return null
  live.busy = true
  try {
    await Api.memberTopupUndo(txnId, '前台撤回', undoRid.get()); undoRid.done()
    const c = await Api.findMemberCard(phone)
    await refreshTables().catch(() => {})
    if (state.role === 'boss') { refreshBoard().catch(() => {}); if ((state as any).teamRank) loadTeamRank().catch(() => {}) }
    showToast('这笔充值已撤回，业绩和提成已冲回')
    return c ? cardOf(c) : null
  } catch (e: any) { if (e && e.code === Api.REQUEST_ID_REUSED) undoRid.done(); fail(e); return null } finally { live.busy = false }
}
// 现在在座的桌号（会员充值"关联桌号"的选项）
export const seatedTableNos = () => state.tables.filter((t: any) => t.subBills && t.subBills.length && t.status !== 'empty' && t.status !== 'reserved' && t.status !== 'pending_clear').map((t: any) => t.id)
// 这张单是这张桌上的第几张（待收现金"看账单"要切到对应的搭台子单）
export const subIdxOfOrder = (tid: string, orderId: number) => Math.max(0, (K.ordersByNo[tid] || []).findIndex((o: any) => o.id === orderId))

export async function memberSendSms(phone: string, scene = 'member_pay') {
  try {
    return await Api.sendSmsCode(phone, scene)
  } catch (e) {
    fail(e)
    return null
  }
}

export const memberRid = ridKeeper()
export async function memberPayNow(cardId: number, amountYuan: number, smsCode?: string) {
  if (live.busy) return
  if (checkoutLost()) return leaveLostCheckout()
  const tid = state.activeTableId as any
  live.busy = true
  try {
    await Api.memberPay(P.orderId, cardId, fen(amountYuan), true, memberRid.get(), smsCode, true); memberRid.done()
    await afterMoney(tid, '会员卡', amountYuan)
  } catch (e: any) { if (e && e.code === Api.REQUEST_ID_REUSED) memberRid.done(); fail(e); syncCheckoutAfterFail() } finally { live.busy = false }
}

// 0.7.1 / 0.7.4 #14 混合收款（P1-2：先将现金部分入账，再为剩余微信/支付宝弹出白底收款码，兼容真支付通道且失败明确告知现金已入账）
export async function payCashPlusChannel(cashYuan: number, chLabel: string, chKey: string, remYuan: number) {
  if (live.busy) return
  if (checkoutLost()) return leaveLostCheckout()
  const tid = state.activeTableId as any
  if (P.info && P.info.setDue > 0) return showToast('请先核销团购套餐券', true)
  if (P.link && state.checkout.includeLinked && !state.checkout.splitMode) {
    return showToast('联台合并结账暂不支持混合拆笔，请直接整笔收或取消合并', true)
  }
  live.busy = true
  let cashDone = false
  try {
    if (cashYuan > 0) {
      await collect('cash', cashYuan)
      cashDone = true
    }
    await loadPay()
    await refreshTables()
    if (P.info && P.info.status === 1) {
      await afterMoney(tid, '现金', cashYuan)
      return
    }
    if (remYuan > 0) {
      const actualRem = P.info ? Math.max(0, yuan(P.info.normalDue)) : remYuan
      if (actualRem > 0) {
        ;(tmp as any).qrChannel = chKey === 'ali' ? '支付宝' : '微信支付'
        ;(tmp as any).qrKey = chKey === 'ali' ? 'ali' : 'wx'
        openOverlay('WhiteQrPaymentModal', { due: actualRem, tableId: tid })
        showToast(`现金 ${fmt(cashYuan)} 已入账，请客人扫码付余款 ${fmt(actualRem)}`)
      } else {
        await afterMoney(tid, '现金', cashYuan)
      }
    }
  } catch (e: any) {
    if (e && e.code === Api.REQUEST_ID_REUSED) payRid.done()
    if (cashDone) {
      showToast(`现金 ${fmt(cashYuan)} 已入账，余款请继续收款`, true)
    } else {
      fail(e)
    }
    syncCheckoutAfterFail()
  } finally { live.busy = false }
}

export const splitRid = ridKeeper()
// 按品分账：勾的那几样付掉，付完回桌台详情（还有没付的）或者结清
export async function paySplit(label: string, ch: string) {
  if (live.busy) return
  // 0.6.9 正在结的单已经不在桌上了（别处结清、清台）：不往下读它的明细，收起结账页
  if (checkoutLost()) return leaveLostCheckout()
  const tid = state.activeTableId
  const t: any = state.tables.find((x: any) => x.id === tid)
  const picked = t.subBills[state.activeSubBillIdx].items.filter((i: any) => (state.checkout.splitSelected as any[]).includes(i.uid) && !i.gifted && !i.paidOnline && !i.isGroupPkg)
  if (!picked.length) return showToast('请先勾选要分账结算的酒水', true)
  live.busy = true
  try {
    const method = METHOD[ch]
    const id = await Api.payItems(P.orderId, method, picked.map((i: any) => i._id), splitRid.get())
    splitRid.done()
    if (method !== METHOD.cash) await Api.fakeConfirm(id, method)
    const got = picked.reduce((s: number, i: any) => s + i.price * i.qty, 0)
    state.checkout.splitMode = false; state.checkout.splitSelected = []
    await loadPay()
    await refreshTables()
    closeOverlay()
    state.subScreen = null
    if (P.info.status === 1) { state.tab = 'tables'; showToast(`${tid} 结清成功 · ${label}`) }
    else { state.activeTableId = tid; state.selectedItemUid = null; openOverlay('TableDetailSheet', {}); showToast(`已分账收款 ${label} ${fmt(Math.min(got, yuan(P.info.paid)))}`) }
  } catch (e: any) {
    if (e && e.code === Api.REQUEST_ID_REUSED) splitRid.done()
    fail(e)
    syncCheckoutAfterFail()
  } finally { live.busy = false }
}
export async function payNormal(label: string, ch: string, due: number) {
  if (live.busy) return
  if (checkoutLost()) return leaveLostCheckout()
  if (state.checkout.splitMode) return paySplit(label, ch)
  const tid = state.activeTableId as any
  // 0.6.9 现在收的是不是联着那一桌的那一笔：它用的是 linkRid，这一桌的用 payRid，报"操作编号重复"时要换对那一个
  let onLink = false
  if (P.info && P.info.setDue > 0) return showToast('请先核销团购套餐券', true)
  live.busy = true
  try {
    if (P.link && state.checkout.includeLinked) {
      // 联台一起结：两张单各收各还差的（两笔，各记各的单）。先收联着的那一桌，再收这一桌
      const other = Math.max(0, yuan(P.link.normalDue)), mine = Math.max(0, yuan(P.info.normalDue))
      if (P.link.setDue > 0) { live.busy = false; return showToast('联着的那一桌有团购套餐没核销，先到那一桌处理', true) }
      let back = 0
      if (overDeposit(P.link) > 0) back += yuan(await Api.settleDeposit(P.linkId, true))
      else if (other > 0) { onLink = true; await collectFor(P.linkId, ch, other); onLink = false }
      else if (P.link.remaining === 0) await Api.settle(P.linkId, true).catch(() => {})
      if (overDeposit(P.info) > 0) back += yuan(await Api.settleDeposit(P.orderId, true))
      else if (mine > 0) await collect(ch, mine)
      if (back > 0) showToast(`定金多出的 ${fmt(back)} 退还客人`)
    } else if (P.info.deposit > 0 && P.info.remaining < 0) {
      // 定金比消费多：结清，多的那一截退回去
      const back = yuan(await Api.settleDeposit(P.orderId, true))
      await loadPay(); await refreshTables()
      closeOverlay(); state.subScreen = null; state.tab = 'tables'
      live.busy = false
      return showToast(`${tid} 结清成功 · 定金多出的 ${fmt(back)} 退还客人`)
    } else if (due > 0) await collect(ch, due)
    await afterMoney(tid, label, due)
  } catch (e: any) {
    if (e && e.code === Api.REQUEST_ID_REUSED) (onLink ? linkRid : payRid).done()
    fail(e)
    syncCheckoutAfterFail()
  } finally { live.busy = false }
}
// 分开收：先收一部分，落在后端这张单上
export async function recordPartialTender(label: string, ch: string, maxDue: number) {
  if (live.busy) return
  const v = Math.min(maxDue, Math.max(0, Number((tmp as any).splitTenderVal) || 0))
  if (v <= 0) return
  if (checkoutLost()) return leaveLostCheckout()
  const tid = state.activeTableId as any
  live.busy = true
  try {
    await collect(ch === 'cash' ? 'cash' : 'wx', v)
    await afterMoney(tid, label, v)
  } catch (e: any) {
    if (e && e.code === Api.REQUEST_ID_REUSED) payRid.done()
    fail(e)
    syncCheckoutAfterFail()
  } finally { live.busy = false }
}
