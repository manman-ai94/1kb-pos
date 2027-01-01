// 【v62 真数据层 · 会员储值】查卡、建卡充值、扣卡结账、充值流水和撤回。
import { watch } from 'vue'
import * as Api from '@/api/bar'
import { me } from '@/utils/session'
import { ridKeeper, buildMemberPayRidSig } from '@/utils/rid'
import { state, tmp, fmt, showToast, closeOverlay, openOverlay, activeSubBill } from '../core'
import { K, LABEL, METHOD, fail, fen, hhmmOn, live, onLeaveLive, yuan } from './shared'
import { refreshTables } from './tables'
import { P, afterMoney, checkoutLost, collect, collectFor, finishQuickCheckout, isFakePayEnabled, leaveLostCheckout, linkRid, loadPay, overDeposit, payRid, syncCheckoutAfterFail } from './orders'
import { loadTeamRank, refreshBoard } from './board'

// ---------- 0.6.1 会员储值（界面在 overlays/MemberSheet.vue、logic/member63.ts）----------
export const cardOf = (c: any) => ({
  id: c.id,
  phone: c.phone || '',
  phoneTail: c.phoneTail || (c.phone && c.phone.length >= 4 ? c.phone.slice(-4) : ''),
  cardNo: c.cardNo || '',
  name: c.name || '',
  principal: yuan(c.principalBalance),
  gift: yuan(c.giftBalance),
  balance: yuan(c.balance),
  totalTopup: yuan(c.totalTopup),
  totalSpend: yuan(c.totalSpend || 0),
  points: Number(c.points || 0),
  levelCode: c.levelCode || 'V0',
  priceType: c.priceType != null ? Number(c.priceType) : null,
  discountRate: c.discountRate != null ? Number(c.discountRate) : 100,
  status: c.status != null ? Number(c.status) : 0,
})
export function memberReady() {
  if (!me.modules.includes('member')) { showToast('这家店还没开通会员储值', true); return false }
  if ((me.perms as any).canCash === false) { showToast('会员储值要能经手现金，请交给吧台', true); return false }
  return true
}
// 0.8.0 #13 放开按单/分账结算支持会员卡扣款（并支持自填金额）
export function memberPayAllowed() {
  if (P.info && P.info.setDue > 0) { showToast('请先验团购套餐券', true); return false }
  if (P.link && state.checkout.includeLinked) { showToast('联台一起结的，先用别的方式收；要扣卡请改成"仅结本桌"', true); return false }
  if (!P.info || yuan(P.info.normalDue) <= 0) { showToast('这张单现在没有要收的钱', true); return false }
  return true
}
export async function memberSearch(q: string) {
  try { return (await Api.getMemberCards(q)).filter((c) => c.status === 0 || c.status == null).map(cardOf) } catch (e) { fail(e); return [] }
}

/** 1.0.5 Batch 4A / 1.5.0 #3/#4：拉取当前结账单的会员卡 4 桶上限、等级扣款顺序、允许本金区间与推荐拆分预览（支持传入部分金额 amountFen 实时联动） */
export async function memberPreviewPayNow(cardId?: number | null, amountFen?: number | null): Promise<Api.MemberPayPreview | null> {
  if (!P.orderId) return null
  try {
    const tid = state.activeTableId as any
    const itemIds = state.checkout.splitMode ? unpaidNormalItemIds(tid, true) : undefined
    return await Api.memberPayPreview(P.orderId, cardId != null ? cardId : null, itemIds, amountFen != null ? amountFen : undefined)
  } catch (e) {
    return null
  }
}

/** 1.0.5 Batch 4A（3A）& 1.6.0 #14：结账页启用或取消动态会员价/方案折扣（cardId=null 取消），同步刷新账单与桌台 */
export async function memberApplyPriceNow(
  cardId: number | null,
  opts?: { silent?: boolean; force?: boolean; onError?: (msg: string) => void },
): Promise<boolean> {
  if (!P.orderId) return false
  // Carbon P0-4 + Helium P1-6/P2-A：force=true 用于弹窗关闭/切卡/卸载的强制回滚与手动取消，不被 live.busy 静默吞掉；非 silent 时正常反馈结果与报错
  if (opts && opts.force) {
    try {
      const q = await Api.memberApplyPrice(P.orderId, cardId)
      await loadPay().catch(() => {})
      refreshTables().catch(() => {})
      if (!opts.silent) {
        const offYuan = yuan((q && q.memberPriceOff) || 0)
        if (cardId != null) {
          showToast(offYuan > 0 ? `已启用会员折扣，立省 ${fmt(offYuan)}` : '已勾选会员折扣（本单暂无可享差额）')
        } else {
          showToast('已取消会员折扣')
        }
      }
      return true
    } catch (e: any) {
      if (!opts.silent) {
        fail(e)
      } else if (opts.onError) {
        opts.onError((e && e.message) || '操作失败，请稍后重试')
      }
      return false
    }
  }
  if (live.busy) {
    if (opts && opts.silent && opts.onError) {
      opts.onError('系统正在处理其他操作，请稍候手动勾选')
    }
    return false
  }
  live.busy = true
  try {
    const q = await Api.memberApplyPrice(P.orderId, cardId)
    await loadPay()
    await refreshTables().catch(() => {})
    if (!opts || !opts.silent) {
      const offYuan = yuan((q && q.memberPriceOff) || 0)
      if (cardId != null) {
        showToast(offYuan > 0 ? `已启用会员折扣，立省 ${fmt(offYuan)}` : '已勾选会员折扣（本单暂无可享差额）')
      } else {
        showToast('已取消会员折扣')
      }
    }
    return true
  } catch (e: any) {
    if (opts && opts.silent) {
      if (opts.onError) opts.onError((e && e.message) || '暂不可启用会员折扣')
    } else {
      fail(e)
    }
    return false
  } finally {
    live.busy = false
  }
}

function handleVoucherAutoSettled(offYuan: number, count: number) {
  const autoClear = !!(state as any).autoClearAfterPay
  const tid = state.activeTableId as any
  const still = P.isQuick ? null : state.tables.find((x: any) => x.id === tid)
  const label = count > 1 ? `已核销 ${count} 张代金券抵扣 ${fmt(offYuan)}` : `已核销代金券抵扣 ${fmt(offYuan)}`
  if (P.isQuick) {
    finishQuickCheckout(`${label} · 本单已自动结账`)
    return
  }
  closeOverlay()
  state.subScreen = null
  state.tab = 'tables'
  if (!autoClear && still && still.status === 'pending_clear') {
    ;(state as any).activeTableId = tid
    state.activeSubBillIdx = 0
    state.selectedItemUid = null
    openOverlay('TableDetailSheet', {})
    showToast(`${label} · 本单已自动结账（未清台，客人离开后请手动清台）`)
  } else {
    showToast(`${label} · 本单已自动结账`)
  }
}

function handleVoucherKeptOpenSettled() {
  const tid = state.activeTableId as any
  if (P.isQuick) {
    finishQuickCheckout('已核销代金券抵清，保持在桌未清')
    return
  }
  closeOverlay()
  state.subScreen = null
  state.tab = 'tables'
  ;(state as any).activeTableId = tid
  state.activeSubBillIdx = 0
  state.selectedItemUid = null
  openOverlay('TableDetailSheet', {})
  showToast('已核销代金券抵清，保持在桌未清')
}

/** 1.0.6 → 1.5.0 #8 结账页核销门店代金券（纯优惠抵扣，严禁计入实收；关自动清台留桌保持 STATUS_OPEN） */
export async function redeemVoucherNow(code: string): Promise<{ couponId: number; discount: number; autoSettled: boolean; keptOpenSettled: boolean } | null> {
  if (!P.orderId || live.busy) return null
  const c = (code || '').trim().toUpperCase()
  if (!c) { showToast('请输入代金券券码', true); return null }
  live.busy = true
  try {
    const res = await Api.redeemMemberVoucher(P.orderId, c)
    await loadPay()
    await refreshTables().catch(() => {})
    const offYuan = yuan((res && res.actualDiscount) || 0)
    const autoSettled = !!(res && res.autoSettled) || !!(P.info && P.info.status === 1)
    const keptOpenSettled = !autoSettled && !!(res && res.keptOpenSettled)
    if (autoSettled) {
      handleVoucherAutoSettled(offYuan, 1)
    } else if (keptOpenSettled) {
      handleVoucherKeptOpenSettled()
    } else {
      showToast(`已核销代金券，优惠抵扣 ${fmt(offYuan)}（不计入实收）`)
    }
    return { couponId: res.couponId, discount: offYuan, autoSettled, keptOpenSettled }
  } catch (e) {
    fail(e)
    return null
  } finally {
    live.busy = false
  }
}

/** 1.0.13 #10 → 1.5.0 #8：单事务批量核销多张门店代金券（关自动清台留桌保持 STATUS_OPEN，严禁计入实收） */
export async function redeemVoucherBatchNow(codes: string[], confirmOverflow = false): Promise<{ count: number; discount: number; autoSettled: boolean; keptOpenSettled: boolean } | null> {
  if (!P.orderId || live.busy) return null
  const clean = (codes || []).map((x) => String(x || '').trim().toUpperCase()).filter(Boolean)
  if (!clean.length) { showToast('请选择要抵扣的代金券', true); return null }
  live.busy = true
  try {
    const res = await Api.redeemMemberVoucherBatch(P.orderId, clean, confirmOverflow)
    await loadPay()
    await refreshTables().catch(() => {})
    const offYuan = yuan((res && res.totalActualDiscount) || 0)
    const cnt = Number((res && res.count) || clean.length)
    const autoSettled = !!(res && res.autoSettled) || !!(P.info && P.info.status === 1)
    const keptOpenSettled = !autoSettled && !!(res && res.keptOpenSettled)
    if (autoSettled) {
      handleVoucherAutoSettled(offYuan, cnt)
    } else if (keptOpenSettled) {
      handleVoucherKeptOpenSettled()
    } else {
      showToast(`已核销 ${cnt} 张代金券，优惠抵扣 ${fmt(offYuan)}（不计入实收）`)
    }
    return { count: cnt, discount: offYuan, autoSettled, keptOpenSettled }
  } catch (e) {
    fail(e)
    return null
  } finally {
    live.busy = false
  }
}

/** 1.0.6 结账页撤销已核销的门店代金券 */
export async function unredeemVoucherNow(couponId: number): Promise<boolean> {
  if (!P.orderId || !couponId || live.busy) return false
  live.busy = true
  try {
    await Api.unredeemMemberVoucher(P.orderId, couponId)
    await loadPay()
    await refreshTables().catch(() => {})
    showToast('已撤销代金券核销')
    return true
  } catch (e) {
    fail(e)
    return false
  } finally {
    live.busy = false
  }
}
export const topupRid = ridKeeper()
export async function memberTopupNow(f: { cardId?: number; phone?: string; name: string; principal: number; gift: number; method: string; payMethodId?: number; payMethodNum?: number; staff?: string; table?: string; tableOrderId?: number; presetId?: number }) {
  if (live.busy) return null
  const validPhone = f.phone && /^1\d{10}$/.test(f.phone) ? f.phone : ''
  if (!validPhone && !f.cardId) { showToast('请填完整的 11 位手机号', true); return null }
  if (!(f.principal >= 1)) { showToast('充值金额至少 1 元', true); return null }
  const resolvedOrd = f.tableOrderId || (f.table && K.ordersByNo[f.table] && K.ordersByNo[f.table][0] ? K.ordersByNo[f.table][0].id : undefined)
  live.busy = true
  try {
    const txnId = await Api.memberTopup({
      cardId: f.cardId || undefined,
      phone: validPhone || undefined,
      name: f.name || undefined,
      principal: fen(f.principal),
      gift: f.gift > 0 ? fen(f.gift) : undefined,
      payMethod: f.payMethodNum || METHOD[f.method] || 1,
      payMethodId: f.payMethodId || undefined,
      // 0.6.4 / 1.5.0 #6b：业绩归属员工、关联桌号与强绑定在桌订单 ID
      staffId: (f.staff && K.staffByName[f.staff]) || undefined,
      tableNo: f.table || undefined,
      tableOrderId: resolvedOrd || undefined,
      presetId: f.presetId && f.presetId > 0 ? Number(f.presetId) : undefined,
      requestId: topupRid.get(),
    })
    topupRid.done()
    let c: any = null
    if (validPhone) {
      c = await Api.findMemberCard(validPhone)
    } else if (f.cardId) {
      const list = await Api.getMemberCards().catch(() => [])
      c = (list || []).find((x: any) => Number(x.id) === Number(f.cardId)) || null
    }
    await refreshTables().catch(() => {})
    if (state.role === 'boss') refreshBoard().catch(() => {})
    showToast(`充值成功 ${fmt(f.principal)}${f.gift > 0 ? ' · 送 ' + fmt(f.gift) : ''}${c ? ' · 余额 ' + fmt(yuan(c.balance)) : ''}`)
    return c ? { ...cardOf(c), _topupTxnId: txnId } : { id: f.cardId || 0, _topupTxnId: txnId }
  } catch (e: any) { if (e && e.code === Api.REQUEST_ID_REUSED) topupRid.done(); fail(e); return null } finally { live.busy = false }
}
// 充值流水（只列充值和撤回这两种，会员面板"充值流水"用）
export async function memberTxns(cardId: number) {
  try {
    return (await Api.getMemberTxns(cardId)).filter((t) => t.type === 1 || t.type === 4).map((t) => ({
      id: t.id, undo: t.type === 4, undone: !!t.undone, principal: yuan(t.principalDelta), gift: yuan(t.giftDelta), method: t.payMethodName || LABEL[t.payMethod as number] || '',
      at: t.operatedAt ? hhmmOn(t.operatedAt) : '', staff: t.staffName || t.who || '', table: t.tableNo || '',
    }))
  } catch (e) { fail(e); return [] }
}
// 1.5.0 #6a（K4 + P1-6）：恢复安全受控的桌台撤销充值权限判定（owner || (canRefund && canCash) 且非只读）
export const memberCanUndo = () => {
  if (!live.on) return true
  const p: any = me.perms || {}
  if ((me as any).readOnly || p.readOnly) return false
  return !!(me.owner || p.owner || (p.canRefund && p.canCash))
}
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
    showToast('这笔充值已撤回，业绩和提成已同步撤回')
    return c ? cardOf(c) : null
  } catch (e: any) { if (e && e.code === Api.REQUEST_ID_REUSED) undoRid.done(); fail(e); return null } finally { live.busy = false }
}
// 现在在座的桌号（会员充值"关联桌号"的选项）
export const seatedTableNos = () => state.tables.filter((t: any) => t.subBills && t.subBills.length && t.status !== 'empty' && t.status !== 'reserved' && t.status !== 'pending_clear').map((t: any) => t.id)
// 这张单是这张桌上的第几张（待收现金"看账单"要切到对应的搭台子单）
export const subIdxOfOrder = (tid: string, orderId: number) => Math.max(0, (K.ordersByNo[tid] || []).findIndex((o: any) => o.id === orderId))

export async function memberSendSms(phone: string, scene = 'member_pay', cardId?: number) {
  try {
    return await Api.sendSmsCode(phone, scene, cardId)
  } catch (e) {
    fail(e)
    return null
  }
}

export async function memberCouponsByPhone(phone: string, cardId?: number) {
  try {
    const opts = cardId ? { phone: /^1\d{10}$/.test(phone) ? phone : undefined, cardId } : phone
    return (await Api.getMemberCoupons(opts)) || []
  } catch (e) {
    fail(e)
    return []
  }
}

/** 0.8.0 #14 判断是否按“不默认清台留桌（按品标已付，变消费红卡可续单）”路径付款 */
function unpaidNormalItemIds(tid: string, splitOnly: boolean): number[] {
  const t: any = P.isQuick ? P.quickOrder : state.tables.find((x: any) => x.id === tid)
  const sb = P.isQuick ? (t && t.subBills ? t.subBills[0] : null) : activeSubBill(t)
  if (!sb) return []
  return (sb.items || [])
    .filter((i: any) => {
      if (!i._id || i.gifted || i.paidOnline || i.isGroupPkg || i.voided || i._batchSettled) return false
      if (splitOnly) return (state.checkout.splitSelected as any[]).includes(i.uid)
      return true
    })
    .map((i: any) => i._id)
}

function shouldKeepOpenMarkPaid(tid: string): boolean {
  // 离桌单（吧台直点 / 离桌反结账单）不在任何物理桌上，严禁按桌号走留桌按品标已付路径，防止同名物理桌新客跨单污染
  if (P.isQuick) return false
  if ((state as any).autoClearAfterPay) return false
  if (P.link && state.checkout.includeLinked) return false
  if (!P.info) return false
  if ((P.info.minDiff || 0) > 0 || (P.info.deposit || 0) > 0 || (P.info.setDue || 0) > 0) return false
  // 1.4.0 #3 & 1.5.3 #4：有团购代金券/整单折扣/抹零时走整单结清；
  // 若仅存在门店代金券抵扣（如订单 1 已由代金券全额抵清，现仅结订单 2），且未付单品净额正好等于当前 normalDue，允许走按品标已付，使各批次独立显示各自结算方式
  if ((P.info.grouponOff || 0) > 0 || (P.info.discount || 0) > 0 || ((P.info as any).autoWipeOff || 0) > 0) return false
  const t: any = state.tables.find((x: any) => x.id === tid)
  const sb = activeSubBill(t)
  if (sb && (sb.partialPaid || 0) > 0) return false
  const ids = unpaidNormalItemIds(tid, false)
  if (!ids.length) return false
  if ((P.info.voucherOff || 0) > 0) {
    const idSet = new Set(ids)
    let unpaidSumFen = 0
    for (const it of ((sb && sb.items) || [])) {
      if (it && idSet.has(it._id)) {
        const unitFen = it._unitPriceFen != null ? Math.max(0, Math.round(Number(it._unitPriceFen) || 0)) : fen(it.price)
        const qty = Number(it.qty) || 1
        unpaidSumFen += Math.max(0, unitFen * qty - (Number(it._promoOff) || 0) - (Number(it._memberPriceOff) || 0))
      }
    }
    if (unpaidSumFen !== Number(P.info.normalDue || 0)) return false
  }
  return true
}

function hasForbiddenUnpaidItem(tid: string): boolean {
  const t: any = P.isQuick ? P.quickOrder : state.tables.find((x: any) => x.id === tid)
  const sb = P.isQuick ? (t && t.subBills ? t.subBills[0] : null) : activeSubBill(t)
  if (!sb) return false
  return (sb.items || []).some((i: any) => !i.gifted && !i.paidOnline && !i.isGroupPkg && !i.voided && !i._batchSettled && Number(i._memberPayPolicy || 0) === 3)
}

export const memberRid = ridKeeper()
export { buildMemberPayRidSig }
onLeaveLive(() => memberRid.done())
watch(() => P.orderId, () => memberRid.done())

export async function memberPayNow(cardId: number, amountYuan: number, smsCode?: string, fromPrincipalYuan?: number, fromGiftYuan?: number) {
  if (live.busy) return
  if (checkoutLost()) return leaveLostCheckout()
  const tid = state.activeTableId as any
  const autoClear = !!(state as any).autoClearAfterPay
  const isSplit = !!state.checkout.splitMode
  const amountFen = fen(amountYuan)
  const fromPFen = fromPrincipalYuan != null ? fen(fromPrincipalYuan) : undefined
  const fromGFen = fromGiftYuan != null ? fen(fromGiftYuan) : undefined
  // Carbon P0-7：非按品分账时，仅当“本次扣款足以结清全部剩余待付 且 全部未付明细不含 B3 禁卡品”才走 keepOpenItems 标已付留桌；
  // 混单部分扣卡走整单 memberPay（不传 itemIds），天然保持 STATUS_OPEN 在座并执行整单 4 桶求解
  const canKeepOpenFull = !isSplit
    && shouldKeepOpenMarkPaid(tid)
    && amountFen >= ((P.info && P.info.normalDue) || 0)
    && !hasForbiddenUnpaidItem(tid)
  const keepOpenItems = isSplit ? unpaidNormalItemIds(tid, true) : (canKeepOpenFull ? unpaidNormalItemIds(tid, false) : [])
  const ridSig = buildMemberPayRidSig(P.orderId, cardId, amountFen, fromPFen, fromGFen, autoClear, keepOpenItems)
  live.busy = true
  try {
    if (keepOpenItems.length > 0) {
      await Api.memberPay(P.orderId, cardId, amountFen, false, memberRid.get(ridSig), smsCode, true, keepOpenItems, fromPFen, fromGFen)
      memberRid.done()
      await loadPay()
      await refreshTables()
      const paidAllPicked = isSplit
        ? unpaidNormalItemIds(tid, true).length === 0
        : (P.info && P.info.normalDue <= 0)
      closeOverlay()
      if (paidAllPicked) {
        state.checkout.splitMode = false
        state.checkout.splitSelected = []
        state.subScreen = null
        ;(state as any).activeTableId = tid
        state.selectedItemUid = null
        openOverlay('TableDetailSheet', {})
        showToast(`会员卡已扣 ${fmt(amountYuan)} · 保留在座（可续单或手动清台）`)
      } else {
        showToast(`会员卡已扣 ${fmt(amountYuan)} · 请继续支付余款`)
      }
      return true
    }
    await Api.memberPay(P.orderId, cardId, amountFen, autoClear, memberRid.get(ridSig), smsCode, true, undefined, fromPFen, fromGFen)
    memberRid.done()
    await afterMoney(tid, '会员卡', amountYuan)
    return true
  } catch (e: any) {
    if (e && e.code === Api.REQUEST_ID_REUSED) {
      memberRid.done()
      await loadPay().catch(() => {})
      await refreshTables().catch(() => {})
      showToast('上一笔可能已扣款，请核对已付明细', true)
      return true
    }
    fail(e)
    syncCheckoutAfterFail()
    return false
  } finally { live.busy = false }
}

// 0.7.1 / 0.7.4 / 0.8.0 #6 #14 混合收款（支持整单混合 + 按单/分账混合 + 不自动清台留桌）
export async function payCashPlusChannel(cashYuan: number, chLabel: string, chKey: string, remYuan: number) {
  if (live.busy) return
  if (checkoutLost()) return leaveLostCheckout()
  const tid = state.activeTableId as any
  if (P.info && P.info.setDue > 0) return showToast('请先验团购套餐券', true)
  if (P.link && state.checkout.includeLinked && !state.checkout.splitMode) {
    return showToast('联台合并结账暂不支持混合拆笔，请直接整笔收或取消合并', true)
  }
  const keepOpenIds = state.checkout.splitMode
    ? unpaidNormalItemIds(tid, true)
    : (shouldKeepOpenMarkPaid(tid) ? unpaidNormalItemIds(tid, false) : [])
  // 0.8.0 #6 & #14 按单/分账混合支付，或关闭自动清台时的整单混合支付：单事务记现金+扫码待付，扫码确认后标已付留桌
  if (keepOpenIds.length > 0) {
    live.busy = true
    try {
      const otherMethod = METHOD[chKey]
      const cashFen = fen(cashYuan)
      const sig = `mix:${P.orderId}:${otherMethod}:${cashFen}:${keepOpenIds.join(',')}`
      const r = await Api.payItemsMixed(P.orderId, keepOpenIds, cashFen, otherMethod, mixedSplitRid.get(sig))
      mixedSplitRid.done()
      const scanYuan = yuan(r.scanAmount)
      ;(tmp as any).pendingMixedScan = { paymentId: r.scanPaymentId, method: otherMethod, tid, cashYuan, scanYuan, chLabel }
      ;(tmp as any).qrChannel = chKey === 'ali' ? '支付宝' : '微信支付'
      ;(tmp as any).qrKey = chKey === 'ali' ? 'ali' : 'wx'
      await loadPay()
      await refreshTables()
      openOverlay('WhiteQrPaymentModal', { due: scanYuan, tableId: tid })
      showToast(`现金 ${fmt(cashYuan)} 已入账，请客人扫码付余款 ${fmt(scanYuan)}`)
    } catch (e: any) {
      if (e && e.code === Api.REQUEST_ID_REUSED) mixedSplitRid.done()
      fail(e)
      syncCheckoutAfterFail()
    } finally { live.busy = false }
    return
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
        if (chKey !== 'cash' && !isFakePayEnabled()) {
          const scanId = await collect(chKey, actualRem)
          ;(tmp as any).pendingMixedScan = { paymentId: scanId, method: METHOD[chKey], tid, cashYuan, scanYuan: actualRem, chLabel }
          await loadPay().catch(() => {})
          await refreshTables().catch(() => {})
        } else {
          ;(tmp as any).pendingMixedScan = null
        }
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

// 0.8.0 #6 确认按单组合支付的扫码余款到账
export async function confirmPendingMixedScan() {
  const pm = (tmp as any).pendingMixedScan
  if (!pm || live.busy) return
  if (!isFakePayEnabled()) {
    return showToast('正式通道请等待客人扫码到账后刷新状态', true)
  }
  live.busy = true
  try {
    await Api.fakeConfirm(pm.paymentId, pm.method)
    ;(tmp as any).pendingMixedScan = null
    state.checkout.splitMode = false
    state.checkout.splitSelected = []
    const wasQuick = !!P.isQuick
    await loadPay()
    await refreshTables()
    closeOverlay()
    if (P.info && P.info.status === 1) {
      if (wasQuick) {
        finishQuickCheckout(`${pm.tid || '直点单'} 结清成功 · 现金 ${fmt(pm.cashYuan)} + ${pm.chLabel} ${fmt(pm.scanYuan)}`)
        return
      }
      state.subScreen = null
      state.tab = 'tables'
      showToast(`${pm.tid} 结清成功 · 现金 ${fmt(pm.cashYuan)} + ${pm.chLabel} ${fmt(pm.scanYuan)}`)
    } else if (wasQuick) {
      ;(state as any).subScreen = 'checkout'
      showToast(`按单组合收款成功 · 现金 ${fmt(pm.cashYuan)} + ${pm.chLabel} ${fmt(pm.scanYuan)}`)
    } else {
      state.subScreen = null
      ;(state as any).activeTableId = pm.tid
      state.selectedItemUid = null
      openOverlay('TableDetailSheet', {})
      showToast(`按单组合收款成功 · 现金 ${fmt(pm.cashYuan)} + ${pm.chLabel} ${fmt(pm.scanYuan)}`)
    }
  } catch (e: any) {
    fail(e)
    syncCheckoutAfterFail()
  } finally { live.busy = false }
}

// 0.8.0 P0-1 关闭组合扫码弹窗时取消待付扫码单，彻底避免永久锁死订单
export async function cancelPendingMixedScan() {
  const pm = (tmp as any).pendingMixedScan
  ;(tmp as any).pendingMixedScan = null
  closeOverlay()
  if (!pm || !pm.paymentId) return
  live.busy = true
  try {
    await Api.cancelPending(pm.paymentId)
    await loadPay()
    await refreshTables()
    showToast(`已取消待付扫码 · 现金 ${fmt(pm.cashYuan)} 已入账，可继续收余款`)
  } catch (e: any) {
    fail(e)
    syncCheckoutAfterFail()
  } finally { live.busy = false }
}

// ---------- 0.9.3 #8 没有"经手现金"权限的人：现金 + 微信/支付宝组合付 ----------
// 先只亮扫码那一部分的码；客人扫码到账了，再把剩下的现金推成一条"待收现金"挂到桌台页上方，等吧台确认入箱。
// 客人没扫（关了码）就什么都不推、什么都不记（交接单第 ⑦ 项第 1 条）。现金这一部分不在这里记账
export async function payScanThenCallCash(cashYuan: number, chLabel: string, chKey: string, scanYuan: number) {
  if (live.busy) return
  if (checkoutLost()) return leaveLostCheckout()
  const tid = state.activeTableId as any
  if (P.info && P.info.setDue > 0) return showToast('请先验团购套餐券', true)
  if (P.link && state.checkout.includeLinked && !state.checkout.splitMode) return showToast('联台合并结账请逐桌收：先取消合并', true)
  if (!(scanYuan > 0) || !(cashYuan > 0)) return showToast('请填现金金额，剩下的再扫码', true)
  let paymentId: number | undefined
  if (!isFakePayEnabled()) {
    live.busy = true
    try {
      const method = METHOD[chKey]
      const scanFen = fen(scanYuan)
      paymentId = await Api.pay(P.orderId, method, scanFen, false, cashCallRid.get(`cashcall:${P.orderId}:${method}:${scanFen}`))
      cashCallRid.done()
      await loadPay().catch(() => {})
      await refreshTables().catch(() => {})
    } catch (e: any) {
      if (e && e.code === Api.REQUEST_ID_REUSED) cashCallRid.done()
      fail(e)
      syncCheckoutAfterFail()
      return
    } finally { live.busy = false }
  }
  ;(tmp as any).pendingMixedScan = null
  ;(tmp as any).pendingCashCall = { tid, orderId: P.orderId, cashYuan, scanYuan, chKey, chLabel, paymentId }
  ;(tmp as any).qrChannel = chKey === 'ali' ? '支付宝' : '微信支付'
  ;(tmp as any).qrKey = chKey === 'ali' ? 'ali' : 'wx'
  openOverlay('WhiteQrPaymentModal', { due: scanYuan, tableId: tid })
  showToast(`请客人先扫码付 ${fmt(scanYuan)}，到账后自动呼吧台收现金 ${fmt(cashYuan)}`)
}
export const cashCallRid = ridKeeper()
// 码上点"客人已扫码到账"：先收扫码那一笔（模拟到账），到账了才推剩下的现金给吧台
export async function confirmScanThenCallCash() {
  const pc = (tmp as any).pendingCashCall
  if (!pc || live.busy) return
  if (!isFakePayEnabled()) {
    return showToast('正式通道请等待客人扫码到账后刷新状态', true)
  }
  live.busy = true
  let scanDone = false
  try {
    const method = METHOD[pc.chKey]
    const scanFen = fen(pc.scanYuan)
    const id = pc.paymentId || await Api.pay(pc.orderId, method, scanFen, false, cashCallRid.get(`cashcall:${pc.orderId}:${method}:${scanFen}`))
    pc.paymentId = id
    await Api.fakeConfirm(id, method)
    cashCallRid.done()
    scanDone = true
    // 推之前再看一眼：扫码到账后这张单还差多少（客人中途加酒、退品，以后端为准；吧台确认时还会按最新的数再核一遍）
    await loadPay()
    const left = P.info && P.info.orderId === pc.orderId ? Math.max(0, yuan(P.info.normalDue)) : pc.cashYuan
    if (left > 0) await Api.callCashier(pc.orderId, fen(left))
    ;(tmp as any).pendingCashCall = null
    await refreshTables()
    closeOverlay()
    ;(state as any).subScreen = null
    state.tab = 'tables'
    showToast(left > 0 ? `${pc.tid} ${pc.chLabel} ${fmt(pc.scanYuan)} 已到账 · 剩余现金 ${fmt(left)} 已推给吧台收` : `${pc.tid} ${pc.chLabel} ${fmt(pc.scanYuan)} 已到账，这张单已不差钱`)
  } catch (e: any) {
    if (e && e.code === Api.REQUEST_ID_REUSED) cashCallRid.done()
    if (scanDone) {
      ;(tmp as any).pendingCashCall = null
      showToast(`${pc.chLabel} 已到账，但呼吧台没成功：请在亮码页点「客人付现金 · 呼吧台」`, true)
    } else fail(e)
    syncCheckoutAfterFail()
  } finally { live.busy = false }
}

// 0.8.0 P0-1 结账页兜底：取消任意挂起的 STATUS_PENDING 扫码单
export async function cancelPendingScanById(paymentId: number) {
  if (!paymentId || live.busy) return
  live.busy = true
  try {
    await Api.cancelPending(paymentId)
    if ((tmp as any).pendingMixedScan && (tmp as any).pendingMixedScan.paymentId === paymentId) {
      ;(tmp as any).pendingMixedScan = null
    }
    await loadPay()
    await refreshTables()
    showToast('已取消挂起的待付扫码单，可继续结账')
  } catch (e: any) {
    fail(e)
    syncCheckoutAfterFail()
  } finally { live.busy = false }
}

// 0.8.0 P0-1 结账页兜底：重新打开挂起的 STATUS_PENDING 扫码弹窗继续确认
export function reopenPendingScan(p: any) {
  if (!p || !p.id) return
  const tid = state.activeTableId as any
  const scanYuan = yuan(p.amount)
  const isAli = p.method === 2
  const chLabel = isAli ? '支付宝' : '微信支付'
  ;(tmp as any).pendingMixedScan = { paymentId: p.id, method: p.method || 1, tid, cashYuan: 0, scanYuan, chLabel }
  ;(tmp as any).qrChannel = chLabel
  ;(tmp as any).qrKey = isAli ? 'ali' : 'wx'
  openOverlay('WhiteQrPaymentModal', { due: scanYuan, tableId: tid })
}

export const mixedSplitRid = ridKeeper()
export const keepOpenPayRid = ridKeeper()
export const splitQrRid = ridKeeper()
export const splitRid = ridKeeper()
// 按品分账：勾的那几样付掉，付完回桌台详情（还有没付的）或者结清
export async function paySplit(label: string, ch: string, payMethodId?: number) {
  if (live.busy) return
  // 0.6.9 正在结的单已经不在桌上了（别处结清、清台）：不往下读它的明细，收起结账页
  if (checkoutLost()) return leaveLostCheckout()
  const tid = state.activeTableId
  const t: any = P.isQuick ? P.quickOrder : state.tables.find((x: any) => x.id === tid)
  const sb = activeSubBill(t)
  // 1.0.11-rc2 P1-2：按单分账模式核销代金券把整单待付抵至 ¥0 时，退出分账直接调用整单结清，避免 Api.payItems 报 SPLIT_NOTHING_DUE 卡死
  if (P.info && Number(P.info.remaining || 0) <= 0 && Number(P.info.normalDue || 0) <= 0 && Number(P.info.setDue || 0) <= 0) {
    live.busy = true
    try {
      await Api.settle(P.orderId, !!(state as any).autoClearAfterPay)
      state.checkout.splitMode = false; state.checkout.splitSelected = []
      await refreshTables()
      closeOverlay()
      state.subScreen = null
      state.tab = 'tables'
      showToast(`${tid} 结清成功`)
    } catch (e) {
      fail(e)
      await syncCheckoutAfterFail()
    } finally {
      live.busy = false
    }
    return
  }
  const picked = sb ? sb.items.filter((i: any) => (state.checkout.splitSelected as any[]).includes(i.uid) && !i.gifted && !i.paidOnline && !i.isGroupPkg && !i.voided && !i._batchSettled) : []
  if (!picked.length) return showToast('请先勾选要分账结账的酒水', true)
  live.busy = true
  try {
    const method = METHOD[ch]
    const isOffline = method === METHOD.cash || method === METHOD.custom
    const ids = picked.map((i: any) => i._id)
    const beforePaidFen = P.info ? Number(P.info.paid || 0) : 0
    const id = await Api.payItems(P.orderId, method, ids, splitRid.get(`split:${P.orderId}:${method}:${payMethodId || 0}:${ids.join(',')}`), payMethodId)
    splitRid.done()
    if (!isOffline && !isFakePayEnabled()) {
      await loadPay()
      await refreshTables()
      const pRow = ((P.info && P.info.payments) || []).find((x: any) => x.id === id)
      const scanYuan = pRow ? yuan(pRow.amount) : 0
      ;(tmp as any).pendingMixedScan = { paymentId: id, method, tid, cashYuan: 0, scanYuan, chLabel: label }
      ;(tmp as any).qrChannel = label
      ;(tmp as any).qrKey = ch === 'ali' ? 'ali' : 'wx'
      openOverlay('WhiteQrPaymentModal', { due: scanYuan, tableId: tid })
      showToast(`已生成待付单 · 请客人扫码支付`)
      return
    }
    if (!isOffline) await Api.fakeConfirm(id, method)
    state.checkout.splitMode = false; state.checkout.splitSelected = []
    await loadPay()
    const deltaYuan = P.info ? Math.max(0, yuan(Number(P.info.paid || 0) - beforePaidFen)) : 0
    await refreshTables()
    closeOverlay()
    state.subScreen = null
    if (P.info.status === 1) { state.tab = 'tables'; showToast(`${tid} 结清成功 · ${label}`) }
    else { state.activeTableId = tid; state.selectedItemUid = null; openOverlay('TableDetailSheet', {}); showToast(`已分账收款 ${label} ${fmt(deltaYuan)}`) }
  } catch (e: any) {
    if (e && e.code === Api.REQUEST_ID_REUSED) splitRid.done()
    fail(e)
    syncCheckoutAfterFail()
  } finally { live.busy = false }
}
export async function payNormal(label: string, ch: string, due: number, payMethodId?: number) {
  if (live.busy) return
  if (checkoutLost()) return leaveLostCheckout()
  if (state.checkout.splitMode) return paySplit(label, ch, payMethodId)
  const tid = state.activeTableId as any
  if (P.info && P.info.setDue > 0) return showToast('请先验团购套餐券', true)
  const isOffline = ch === 'cash' || ch === 'custom'
  // 0.8.0 #14 门店关闭「付款后自动清台」时，纯单点全额付款走 payItems 标已付留桌（变消费红卡，不自动清台，可继续加单）
  if (due > 0 && shouldKeepOpenMarkPaid(tid)) {
    const ids = unpaidNormalItemIds(tid, false)
    if (ids.length) {
      live.busy = true
      try {
        const method = METHOD[ch]
        const id = await Api.payItems(P.orderId, method, ids, keepOpenPayRid.get(`keep:${P.orderId}:${method}:${payMethodId || 0}:${ids.join(',')}`), payMethodId)
        keepOpenPayRid.done()
        if (!isOffline && !isFakePayEnabled()) {
          await loadPay()
          await refreshTables()
          ;(tmp as any).pendingMixedScan = { paymentId: id, method, tid, cashYuan: 0, scanYuan: due, chLabel: label }
          ;(tmp as any).qrChannel = label
          ;(tmp as any).qrKey = ch === 'ali' ? 'ali' : 'wx'
          openOverlay('WhiteQrPaymentModal', { due, tableId: tid })
          showToast(`已生成待付单 · 请客人扫码支付 ${fmt(due)}`)
          return
        }
        if (!isOffline) await Api.fakeConfirm(id, method)
        await loadPay()
        await refreshTables()
        closeOverlay()
        state.subScreen = null
        ;(state as any).activeTableId = tid
        state.selectedItemUid = null
        openOverlay('TableDetailSheet', {})
        showToast(`${tid} 已收款 ${label} ${fmt(due)} · 保留在座（可续单或手动清台）`)
      } catch (e: any) {
        if (e && e.code === Api.REQUEST_ID_REUSED) keepOpenPayRid.done()
        fail(e)
        syncCheckoutAfterFail()
      } finally { live.busy = false }
      return
    }
  }
  const autoClear = !!(state as any).autoClearAfterPay
  // 0.6.9 现在收的是不是联着那一桌的那一笔：它用的是 linkRid，这一桌的用 payRid，报"操作编号重复"时要换对那一个
  let onLink = false
  live.busy = true
  try {
    if (P.link && state.checkout.includeLinked) {
      // 联台一起结：两张单各收各还差的（两笔，各记各的单）。先收联着的那一桌，再收这一桌
      const other = Math.max(0, yuan(P.link.normalDue)), mine = Math.max(0, yuan(P.info.normalDue))
      if (!isOffline && !isFakePayEnabled() && (other > 0 || mine > 0)) {
        showToast('正式通道扫码请取消联台合并后逐桌扫码', true)
        return
      }
      if (P.link.setDue > 0) { live.busy = false; return showToast('联着的那一桌有团购套餐未验券，先到那一桌处理', true) }
      let back = 0
      if (overDeposit(P.link) > 0) back += yuan(await Api.settleDeposit(P.linkId, autoClear))
      else if (other > 0) { onLink = true; await collectFor(P.linkId, ch, other, payMethodId); onLink = false }
      else if (P.link.remaining === 0) await Api.settle(P.linkId, autoClear).catch(() => {})
      if (overDeposit(P.info) > 0) back += yuan(await Api.settleDeposit(P.orderId, autoClear))
      else if (mine > 0) await collect(ch, mine, payMethodId)
      if (back > 0) showToast(`定金多出的 ${fmt(back)} 退还客人`)
    } else if (P.info.deposit > 0 && P.info.remaining < 0) {
      // 定金比消费多：结清，多的那一截退回去
      const back = yuan(await Api.settleDeposit(P.orderId, autoClear))
      if (P.isQuick) {
        live.busy = false
        finishQuickCheckout(`${tid || '离桌单'} 结清成功 · 定金多出的 ${fmt(back)} 退还客人`)
        return
      }
      await loadPay(); await refreshTables()
      closeOverlay(); state.subScreen = null; state.tab = 'tables'
      live.busy = false
      return showToast(`${tid} 结清成功 · 定金多出的 ${fmt(back)} 退还客人`)
    } else if (due > 0) {
      const id = await collect(ch, due, payMethodId)
      if (!isOffline && !isFakePayEnabled()) {
        ;(tmp as any).pendingMixedScan = { paymentId: id, method: METHOD[ch], tid, cashYuan: 0, scanYuan: due, chLabel: label }
        ;(tmp as any).qrChannel = label
        ;(tmp as any).qrKey = ch === 'ali' ? 'ali' : 'wx'
        openOverlay('WhiteQrPaymentModal', { due, tableId: tid })
        showToast(`已生成待付单 · 请客人扫码支付 ${fmt(due)}`)
        await loadPay().catch(() => {})
        await refreshTables().catch(() => {})
        return
      }
    }
    await afterMoney(tid, label, due)
  } catch (e: any) {
    if (e && e.code === Api.REQUEST_ID_REUSED) (onLink ? linkRid : payRid).done()
    fail(e)
    syncCheckoutAfterFail()
  } finally { live.busy = false }
}

/** 1.3.0 Slice 3：结账页使用自定义线下支付方式收款（支持全额 / 部分分笔 / 按品分账） */
export async function payCustomMethod(pm: Api.PayMethodItem, amountYuan: number, maxDue: number) {
  if (!pm || !pm.id) return
  if (maxDue <= 0) return payNormal(pm.name, 'custom', 0, pm.id)
  if (state.checkout.splitMode) {
    return paySplit(pm.name, 'custom', pm.id)
  }
  const v = Math.min(maxDue, Math.max(0, Number(amountYuan) || 0))
  if (v <= 0) return showToast('请填写大于 0 的收款金额', true)
  if (v >= maxDue - 0.001) {
    return payNormal(pm.name, 'custom', maxDue, pm.id)
  }
  ;(tmp as any).splitTenderVal = v
  return recordPartialTender(pm.name, 'custom', maxDue, pm.id)
}

// 0.8.0 #14 店主切换「付款后自动清台」开关
export async function toggleAutoClearAfterPay() {
  if (live.busy) return
  const next = !(state as any).autoClearAfterPay
  live.busy = true
  try {
    await Api.saveAutoClearSetting(next)
    ;(state as any).autoClearAfterPay = next
    ;(me as any).autoClearAfterPay = next
    showToast(next ? '已开启：整桌付清后自动清台' : '已关闭：付清后不默认清台（保留在座）')
  } catch (e) { fail(e) } finally { live.busy = false }
}

// 0.9.6 #4 保存「未结订单超时自动取消」分钟数（0=关闭，1-120=分钟）
export async function saveUnpaidCancelMinutesNow(minutes: number) {
  if (live.busy) return false
  const n = Math.max(0, Math.min(120, Math.floor(Number(minutes) || 0)))
  live.busy = true
  try {
    const saved = await Api.saveUnpaidCancelMinutes(n)
    const val = typeof saved === 'number' ? saved : n
    ;(state as any).unpaidCancelMinutes = val
    ;(me as any).unpaidCancelMinutes = val
    showToast(val > 0 ? `已设置：未结订单 ${val} 分钟未付自动取消` : '已关闭未结订单自动取消（仅手动取消）')
    return true
  } catch (e) {
    fail(e)
    return false
  } finally { live.busy = false }
}
// 分开收：先收一部分，落在后端这张单上（非现金改为弹出白底收款码，绝不绕过通道直调 fakeConfirm）
export async function recordPartialTender(label: string, ch: string, maxDue: number, payMethodId?: number) {
  if (live.busy) return
  const v = Math.min(maxDue, Math.max(0, Number((tmp as any).splitTenderVal) || 0))
  if (v <= 0) return showToast('请输入大于 0 的收款金额', true)
  if (state.checkout.splitMode) return showToast('按品分账模式下请先退出分账或直接按品组合收款', true)
  if (checkoutLost()) return leaveLostCheckout()
  const tid = state.activeTableId as any
  if (ch !== 'cash' && ch !== 'custom') {
    const beforePaidFen = P.info ? Number(P.info.paid || 0) : 0
    ;(tmp as any).pendingMixedScan = null
    ;(tmp as any).pendingCashCall = null
    ;(tmp as any).qrChannel = ch === 'ali' ? '支付宝' : '微信支付'
    ;(tmp as any).qrKey = ch === 'ali' ? 'ali' : 'wx'
    if (!isFakePayEnabled()) {
      live.busy = true
      try {
        const method = METHOD[ch === 'ali' ? 'ali' : 'wx']
        const amtFen = fen(v)
        const autoClear = !!(state as any).autoClearAfterPay
        const id = await Api.pay(P.orderId, method, amtFen, autoClear, splitQrRid.get(`splitqr:${P.orderId}:${method}:${amtFen}`))
        splitQrRid.done()
        ;(tmp as any).pendingSplitQr = { tid, amountYuan: v, paymentId: id, beforePaidFen }
        await loadPay()
        await refreshTables()
        openOverlay('WhiteQrPaymentModal', { due: v, tableId: tid })
        showToast(`已生成待付单 ${fmt(v)} · 请客人扫码支付`)
      } catch (e: any) {
        if (e && e.code === Api.REQUEST_ID_REUSED) splitQrRid.done()
        fail(e)
        syncCheckoutAfterFail()
      } finally { live.busy = false }
      return
    }
    ;(tmp as any).pendingSplitQr = { tid, amountYuan: v, beforePaidFen }
    openOverlay('WhiteQrPaymentModal', { due: v, tableId: tid })
    return
  }
  live.busy = true
  try {
    await collect(ch === 'custom' ? 'custom' : 'cash', v, payMethodId)
    await afterMoney(tid, label, v)
  } catch (e: any) {
    if (e && e.code === Api.REQUEST_ID_REUSED) payRid.done()
    fail(e)
    syncCheckoutAfterFail()
  } finally { live.busy = false }
}

export async function confirmSplitQr(chLabel: string, chKey: string, due: number) {
  const sq = (tmp as any).pendingSplitQr
  if (!sq || live.busy) return
  if (!isFakePayEnabled()) {
    return showToast('正式通道请等待客人扫码到账后刷新状态', true)
  }
  if (checkoutLost()) return leaveLostCheckout()
  const tid = sq.tid || (state.activeTableId as any)
  const v = Number(sq.amountYuan || due) || 0
  if (v <= 0) {
    ;(tmp as any).pendingSplitQr = null
    closeOverlay()
    return
  }
  live.busy = true
  try {
    const method = METHOD[chKey === 'ali' ? 'ali' : 'wx']
    const amtFen = fen(v)
    const autoClear = !!(state as any).autoClearAfterPay
    const id = sq.paymentId || await Api.pay(P.orderId, method, amtFen, autoClear, splitQrRid.get(`splitqr:${P.orderId}:${method}:${amtFen}`))
    sq.paymentId = id
    await Api.fakeConfirm(id, method)
    splitQrRid.done()
    ;(tmp as any).pendingSplitQr = null
    closeOverlay()
    await afterMoney(tid, chLabel, v)
  } catch (e: any) {
    if (e && e.code === Api.REQUEST_ID_REUSED) splitQrRid.done()
    fail(e)
    syncCheckoutAfterFail()
  } finally { live.busy = false }
}

export async function refreshQrStatus() {
  if (!live.on || live.busy) return
  live.busy = true
  try {
    await loadPay()
    await refreshTables()
    const payments: any[] = (P.info && P.info.payments) || []
    const pm = (tmp as any).pendingMixedScan
    const sq = (tmp as any).pendingSplitQr
    const pc = (tmp as any).pendingCashCall
    const targetPayId = (pm && pm.paymentId) || (sq && sq.paymentId) || (pc && pc.paymentId) || 0
    const targetRow = targetPayId ? payments.find((x: any) => x.id === targetPayId) : null
    const paidByRow = !!(targetRow && targetRow.status === 1)
    const paidByDelta = !targetPayId && !!(sq && sq.beforePaidFen != null && P.info && Number(P.info.paid || 0) > Number(sq.beforePaidFen))
    const settled = !!(P.info && (P.info.status === 1 || P.info.normalDue <= 0))
    if (paidByRow || paidByDelta || settled) {
      let pushedCash = false
      if (pc && P.info && P.info.orderId === pc.orderId) {
        const left = Math.max(0, yuan(P.info.normalDue))
        if (left > 0) await Api.callCashier(pc.orderId, fen(left))
        pushedCash = true
      }
      const wasQuick = !!P.isQuick
      ;(tmp as any).pendingMixedScan = null
      ;(tmp as any).pendingCashCall = null
      ;(tmp as any).pendingSplitQr = null
      if (wasQuick && (pushedCash || (P.info && P.info.status === 1))) {
        finishQuickCheckout(pushedCash ? '扫码已到账 · 余款已推送吧台收现' : '已确认到账')
        return
      }
      closeOverlay()
      if (pushedCash || (P.info && P.info.status === 1)) {
        ;(tmp as any).returnToOrders = null
        ;(state as any).subScreen = null
        state.tab = 'tables'
      }
      showToast('已确认到账')
    } else {
      showToast('暂未收到到账回调，请稍后再刷新', true)
    }
  } catch (e: any) {
    fail(e)
  } finally { live.busy = false }
}

/**
 * 0.9.5 #8 这张桌（第 subIdx 张单，主单是 0）开台 / 预订时留的客人电话，给充值、存酒、取酒、会员扣款自动带出用：
 * - phone：完整 11 位手机号（只有店主拿得到；店员是空串）
 * - tail：4 位尾号（熟客小抄、存酒取酒提示用；没有是空串）
 * - hasPhone：这张单登记过完整 11 位号（店员看不到号码也知道能按单查卡）
 * 只有 4 位尾号时不能拿来查卡扣卡（尾号会撞人），界面只做提示
 */
export function tableCustomerPhone(tid: string, subIdx = 0) {
  const o: any = (K.ordersByNo[tid] || [])[subIdx] || null
  if (!o) return { orderId: 0, phone: '', tail: '', hasPhone: false }
  const phone = /^1\d{10}$/.test(String(o.reservePhone || '')) ? String(o.reservePhone) : ''
  return { orderId: o.id as number, phone, tail: String(o.customerTail || (phone ? phone.slice(-4) : '') || ''), hasPhone: !!phone || !!o.hasReservePhone }
}
/**
 * 0.9.5 #8 按这张桌登记的 11 位手机号查会员卡：店主用完整号码查，店员按单号让后端查（号码不下发）。
 * 只留了 4 位尾号、没登记号码、没开会员模块、没有经手现金权限的，回空（不报错、不弹提示）
 */
export async function findTableMemberCard(tid: string, subIdx = 0) {
  const c = tableCustomerPhone(tid, subIdx)
  if (!c.hasPhone || (me.perms as any).canCash === false) return null
  try {
    const card = c.phone ? await Api.findMemberCard(c.phone) : await Api.findMemberCardByOrder(c.orderId)
    return card ? cardOf(card) : null
  } catch (e) { return null }
}
