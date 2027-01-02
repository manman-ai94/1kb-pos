// 【v62 真数据层 · 点单和收钱】点单、结账（收款、分开收、按品分账、定金）、团购券、订单页、签单挂账。
import { reactive, watch, nextTick } from 'vue'
import * as Api from '@/api/bar'
import { me, sessionGen, markStale } from '@/utils/session'
import { ridKeeper } from '@/utils/rid'
import { state, tmp, ui, fmt, showToast, closeOverlay, openOverlay } from '../core'
import { K, LABEL, METHOD, fail, fen, hhmm, live, onLeaveLive, ord, quickCheckoutHooks, yuan } from './shared'
import { refreshMenu, refreshTables, itemsOf, markedPaid, loadQrDue, applyQrPayInfo } from './tables'
import { refreshBoard, refreshBossBooks, refreshCredit } from './board'
import { refreshMore } from './more'
import { submitOverGiftOrder } from './approval'

// ---------- 点单 ----------
// 原型的规格是一串可选的字（"老冰球""少冰""加重基酒 +¥20"），只选一个；后端的规格分组、每组选一个。
// 选了哪一个字就在它那一组里用它，别的组用第一个（默认）。
export function specsFor(m: any, chosen?: string) {
  return (m._specs || []).map((g: any) => {
    const hit = g.options.find((op: any) => chosen && (chosen === op.name || chosen.startsWith(op.name + ' +¥')))
    return { group: g.name, option: (hit || g.options[0]).name, _delta: (hit || g.options[0]).priceDelta || 0 }
  })
}
export function quickAddDraft(
  menuId: string,
  spec?: string,
  hold?: boolean,
  qty = 1,
  skuId?: number,
  recipeOptionIds?: number[],
  comboPicks?: { groupId: number; items: { skuId: number; qty: number }[] }[],
  comboSpecText?: string,
  promoterId?: number,
  promoterName?: string,
) {
  const m: any = state.menu.find((x: any) => x.id === menuId)
  if (!m || m.soldOut) {
    if (m && m.isCombo && m.comboUnavailableReason) showToast(m.comboUnavailableReason, true)
    return
  }
  const addQty = Math.max(1, Number(qty) || 1)
  if (m.isGroupPkg) {
    const setPicks: any[] = []
    ;(m._contents || []).forEach((g: any, line: number) => { if ((g.productIds || []).length > 1) setPicks.push({ line, productId: g.productIds[0], quantity: g.qty }) })
    const exist = (state.orderDraft as any[]).find((d: any) => d.menuId === m.id && d.isGroupPkg)
    if (exist) {
      exist.qty += addQty
    } else {
      ;(state.orderDraft as any[]).push({ uid: 'd' + Date.now() + Math.random().toString(36).slice(2, 6), menuId: m.id, name: m.name, spec: m.specs[0], qty: addQty, price: m.price, state: 'served', gifted: false, paidOnline: false, isBottle: false, isGroupPkg: true, rushed: false, _gid: m._gid, _picks: setPicks })
    }
    return
  }
  // 1.0.5 Batch 4B：店内商品套餐——默认全有货支持暗场一指直下，默认项估清则自动弹抽屉让服务员换选
  if (m.isCombo) {
    if (comboPicks == null && m.comboDefaultSoldOut) {
      const tAny = tmp as any
      tAny.specQty = addQty
      tAny.specHold = !!hold
      openOverlay('OrderSpecModal', { menuId: m.id })
      return
    }
    const skusC: any[] = Array.isArray(m._skus) ? m._skus : []
    const defSku = skusC.find((s: any) => s.isDefault && !s.soldOut) || skusC.find((s: any) => !s.soldOut) || skusC[0]
    const resolvedSkuId = defSku && defSku.id ? Number(defSku.id) : undefined
    const basePrice = defSku && defSku.price != null ? defSku.price : m.price
    const st = hold ? 'held' : 'served'
    const defSwapKey = (m._comboGroups || [])
      .filter((g: any) => Number(g.groupType) === 2 || Number(g.groupType) === 3)
      .slice()
      .sort((a: any, b: any) => Number(a.id) - Number(b.id))
      .map((g: any) => {
        const isPick = Number(g.groupType) === 3
        const defIts = (g.items || []).filter((x: any) => (isPick ? (x.isDefault && Number(x.qty || 0) > 0) : Number(x.qty || 0) > 0))
        return Number(g.id) + '=' + defIts.sort((a: any, b: any) => Number(a.skuId) - Number(b.skuId)).map((x: any) => `${Number(x.skuId)}:${Number(x.qty)}`).join(',')
      })
      .join(';')
    const pickedKey = comboPicks && comboPicks.length
      ? comboPicks
          .slice()
          .sort((a, b) => a.groupId - b.groupId)
          .map((g) => g.groupId + '=' + (g.items || []).filter((x) => x.qty > 0).sort((a, b) => a.skuId - b.skuId).map((x) => `${x.skuId}:${x.qty}`).join(','))
          .join(';')
      : ''
    const cKey = (!pickedKey || (defSwapKey && pickedKey === defSwapKey)) ? 'default' : pickedKey
    let labelText = comboSpecText || ''
    if (!labelText) {
      const parts: string[] = []
      ;(m._comboGroups || []).forEach((g: any) => {
        const isPick = Number(g.groupType) === 3
        ;(g.items || []).forEach((it: any) => {
          if (isPick ? (it.isDefault && Number(it.qty || 0) > 0) : Number(it.qty || 0) > 0) {
            const sk = it.skuName && it.skuName !== '份' ? `(${it.skuName})` : ''
            parts.push(`${it.productName}${sk}×${it.qty}`)
          }
        })
      })
      labelText = parts.length > 4 ? parts.slice(0, 4).join(' + ') + ' 等' : (parts.join(' + ') || '店内套餐')
    }
    const promoIdNum = promoterId && Number(promoterId) > 0 ? Number(promoterId) : undefined
    const promoTag = promoIdNum && promoterName ? `促销·${promoterName}` : ''
    const finalComboSpec = promoTag ? (labelText ? `${labelText} · ${promoTag}` : promoTag) : labelText
    const exist = (state.orderDraft as any[]).find((d: any) =>
      d.menuId === m.id && d.state === st && String(d._cKey || '') === cKey && Number(d._promoterId || 0) === Number(promoIdNum || 0) && !d.isGroupPkg,
    )
    if (exist) {
      exist.qty += addQty
      return
    }
    ;(state.orderDraft as any[]).push({
      uid: 'd' + Date.now() + Math.random().toString(36).slice(2, 6),
      menuId: m.id, name: m.name, spec: finalComboSpec, qty: addQty, price: basePrice,
      state: st, gifted: false, paidOnline: false, isBottle: false, isGroupPkg: false, isCombo: true, rushed: false,
      _pid: m._id, _skuId: resolvedSkuId, _specs: [], _comboPicks: comboPicks && comboPicks.length ? comboPicks : undefined, _cKey: cKey,
      _promoterId: promoIdNum, _promoterName: promoIdNum ? (promoterName || '') : '',
    })
    return
  }
  const skus: any[] = Array.isArray(m._skus) ? m._skus : []
  const allowHiddenSku = state.orderingMode === 'gift' || state.orderingMode === 'store'
  const availSkus = allowHiddenSku ? skus : skus.filter((s: any) => s.sellable !== false)
  const pickedSku = skuId
    ? availSkus.find((s: any) => Number(s.id) === Number(skuId))
    : (availSkus.find((s: any) => s.isDefault && !s.soldOut) || availSkus.find((s: any) => !s.soldOut) || availSkus[0])
  if (!allowHiddenSku && skus.length > 0 && !pickedSku) { showToast(`${m.name} 仅作存酒/赠送，不可直接点单售卖`, true); return }
  if (pickedSku && pickedSku.soldOut) { showToast(`${m.name}（${pickedSku.name}）已沽清`, true); return }
  const picks = specsFor(m, spec)
  // 1.0.5 Batch 3 & 1.0.9 #10：做法解析（存酒选酒 mode='store' 严禁弹做法框也不带默认做法；点单/赠送按用户所选或自动带入默认做法）
  const isStoreMode = state.orderingMode === 'store'
  const rGroups: any[] = isStoreMode ? [] : (Array.isArray(m._recipes) ? m._recipes : [])
  const chosenRecipes: any[] = []
  let resolvedRecipeIds: number[] | undefined = undefined
  if (rGroups.length > 0) {
    if (recipeOptionIds == null) {
      const missingReq = rGroups.some((g: any) => g.required && !(g.options || []).some((o: any) => o.isDefault))
      if (missingReq) {
        const tAny = tmp as any
        tAny.specChosen = (m.specs && m.specs[0]) || '标准'
        tAny.specQty = addQty
        tAny.specHold = !!hold
        openOverlay('OrderSpecModal', { menuId: m.id })
        return
      }
      rGroups.forEach((g: any) => {
        const defs = (g.options || []).filter((o: any) => o.isDefault)
        if (defs.length) {
          if (g.multiSelect) defs.forEach((o: any) => chosenRecipes.push(o))
          else chosenRecipes.push(defs[0])
        }
      })
      resolvedRecipeIds = chosenRecipes.map((o: any) => Number(o.id))
    } else {
      const wantSet = new Set(recipeOptionIds.map((x) => Number(x)))
      rGroups.forEach((g: any) => {
        ;(g.options || []).forEach((o: any) => {
          if (wantSet.has(Number(o.id))) chosenRecipes.push(o)
        })
      })
      resolvedRecipeIds = chosenRecipes.map((o: any) => Number(o.id))
    }
  }
  const textParts: string[] = []
  const showSku = pickedSku && pickedSku.name && (skus.length > 1 || pickedSku.name !== '份')
  if (showSku) textParts.push(pickedSku.name)
  const specJoin = picks.map((x: any) => x.option).join(' · ')
  if (specJoin) textParts.push(specJoin)
  const skuSpecText = textParts.join(' · ')
  const recipeJoin = chosenRecipes.map((o: any) => {
    const ex = Number(o.extraFen || 0)
    return ex > 0 ? `${o.name} +¥${yuan(ex)}` : String(o.name || '')
  }).filter(Boolean).join(' · ')
  if (recipeJoin) textParts.push(recipeJoin)
  const promoIdNum = promoterId && Number(promoterId) > 0 ? Number(promoterId) : undefined
  if (promoIdNum && promoterName) textParts.push(`促销·${promoterName}`)
  const text = textParts.join(' · ')
  const basePrice = pickedSku && pickedSku.price != null ? pickedSku.price : m.price
  const recipeExtraYuan = yuan(chosenRecipes.reduce((s: number, o: any) => s + Number(o.extraFen || 0), 0))
  const resolvedSkuId = pickedSku && pickedSku.id ? Number(pickedSku.id) : undefined
  const st = hold ? 'held' : 'served'
  const rKey = (resolvedRecipeIds || []).slice().sort((a, b) => a - b).join(',')
  const exist = (state.orderDraft as any[]).find((d: any) =>
    d.menuId === m.id && d.spec === text && d.state === st
    && Number(d._skuId || 0) === Number(resolvedSkuId || 0)
    && String(d._rKey || '') === rKey
    && Number(d._promoterId || 0) === Number(promoIdNum || 0)
    && !d.isGroupPkg,
  )
  if (exist) {
    exist.qty += addQty
    return
  }
  ;(state.orderDraft as any[]).push({
    uid: 'd' + Date.now() + Math.random().toString(36).slice(2, 6), menuId: m.id, name: m.name, spec: text, skuSpecText, recipeText: recipeJoin, qty: addQty,
    price: Math.round((basePrice + yuan(picks.reduce((s: number, x: any) => s + x._delta, 0)) + recipeExtraYuan) * 100) / 100,
    state: st, gifted: false, paidOnline: false, isBottle: Number(m.storagePolicy) !== 0 && !!(pickedSku ? (pickedSku.isWholeBottle || Number(pickedSku.unitRatio) > 1) : m.isBottle), isGroupPkg: false, rushed: false,
    _pid: m._id, _skuId: resolvedSkuId, _unitRatio: pickedSku && Number(pickedSku.unitRatio) > 1 ? Number(pickedSku.unitRatio) : 1, _specs: picks.map((x: any) => ({ group: x.group, option: x.option })),
    _recipeIds: resolvedRecipeIds, _rKey: rKey,
    _promoterId: promoIdNum, _promoterName: promoIdNum ? (promoterName || '') : '',
  })
}

function buildPlaceItemsFromDraft() {
  const merged: Record<string, any> = {}
  state.orderDraft.forEach((d: any) => {
    if (d._gid) { const k = 'g' + d._gid; if (merged[k]) merged[k].quantity += d.qty; else merged[k] = { grouponId: d._gid, quantity: d.qty, picks: d._picks && d._picks.length ? d._picks : undefined }; return }
    const hold = d.state === 'held'
    const key = d._pid + '|' + (d._skuId || '') + '|' + (d._rKey || '') + '|' + (d._cKey || '') + '|' + (d._promoterId || '') + '|' + (d._specs || []).map((s: any) => s.option).join('|') + (hold ? '|hold' : '')
    if (merged[key]) merged[key].quantity += d.qty
    else merged[key] = { productId: d._pid, skuId: d._skuId || undefined, quantity: d.qty, specs: d._specs, recipeOptionIds: d._recipeIds, comboPicks: d._comboPicks, promoterId: d._promoterId || undefined, hold: hold || undefined }
  })
  return Object.values(merged)
}

export const placeRid = ridKeeper()
export async function submitOrderDraft(goCheckout = false, prepay = false): Promise<boolean> {
  if (live.busy) return false
  const tid = state.activeTableId as any
  const o = ord(tid)
  if (!o) return false
  if (!state.orderDraft.length) {
    showToast('请先选择商品', true)
    return false
  }
  const isPrepay = !!(prepay || goCheckout)
  const rows = buildPlaceItemsFromDraft()
  const cnt = state.orderDraft.reduce((s: number, d: any) => s + (Number(d.qty) || 1), 0)
  live.busy = true
  try {
    const newBatchId = await Api.placeOrder(o.id, rows, undefined, placeRid.get(), false, isPrepay)
    placeRid.done()
    state.orderDraft = []
    // 0.9.5 #12 落单成功后清掉本桌暂存购物车，防再次进点单重复下单
    try {
      const cacheKey = `u${me.userId || 0}|${tid}|o${o.id}`
      const cache = (state as any)._orderDraftCache
      if (cache && cache[cacheKey]) {
        delete cache[cacheKey]
        uni.setStorageSync('bar_v62_order_carts_v1', JSON.stringify(cache))
      }
    } catch (e) {}
    await refreshTables()
    if (goCheckout) {
      live.busy = false
      showToast(`已生成未结订单 ${cnt} 份 · 付清后自动出票`)
      const tbl: any = state.tables.find((x: any) => x.id === tid)
      const sb = tbl && tbl.subBills && tbl.subBills[state.activeSubBillIdx]
      const bid = Number(newBatchId || 0)
      if (bid > 0 && sb && Array.isArray(sb.items)) {
        const batchUids = sb.items
          .filter((i: any) => Number(i._batchId || 0) === bid && !i.paidOnline && !i.gifted && !i._wine && !i.voided && !i.isGroupPkg)
          .map((i: any) => i.uid)
        const hasOtherUnpaid = sb.items.some((i: any) => Number(i._batchId || 0) !== bid && !i.paidOnline && !i.gifted && !i._wine && !i.voided && !i._batchSettled)
        if (batchUids.length && hasOtherUnpaid) {
          await startCheckout(batchUids, { batchId: bid, isPrepayPending: isPrepay })
          return true
        }
        // L3 Carbon P2-4：若同桌已有其他未结批次且本次仅点纯团购套餐（batchUids 为空），走整桌态避免 splitMode=false 携带 targetBatchId 误显取消按钮
        if (hasOtherUnpaid && !batchUids.length) {
          await startCheckout()
          return true
        }
        await startCheckout(undefined, { batchId: bid, isPrepayPending: isPrepay })
        return true
      }
      await startCheckout()
      return true
    }
    if (isPrepay) {
      showToast(`已生成未结订单 ${cnt} 份 · 请扫码付清后出票`)
      return true
    }
    state.subScreen = null
    ;(state as any).activeTableId = tid; state.selectedItemUid = null
    openOverlay('TableDetailSheet')
    showToast(`已落单 ${cnt} 份`)
    return true
  } catch (e: any) {
    if (e && e.code === Api.REQUEST_ID_REUSED) placeRid.done()
    fail(e)
    refreshMenu().catch(() => {})
    return false
  } finally { live.busy = false }
}

export const appendBatchRid = ridKeeper()
/** v1.7.0 #1.2：结账页顶栏「继续点单」——切入点单页（单笔未结批次追加至同 batchId，多批次整桌合结新增一轮） */
export function continueOrderingFromCheckout(singleBatch?: { batchId?: number | null; orderNo5?: string; isPrepayPending?: boolean } | null) {
  if (live.busy) return
  if (checkoutLost()) { leaveLostCheckout(); return }
  const tid = String(state.activeTableId || '')
  if (!tid || !P.orderId) return
  const targetBid = singleBatch && Number(singleBatch.batchId) > 0 ? Number(singleBatch.batchId) : null
  ;(state as any).orderingAppendBatch = {
    tid,
    orderId: Number(P.orderId),
    batchId: targetBid,
    orderNo5: singleBatch && singleBatch.orderNo5 ? String(singleBatch.orderNo5) : '',
    isPrepay: !!(singleBatch && singleBatch.isPrepayPending),
    wasSplitMode: !!state.checkout.splitMode,
    hadTargetBatch: Number((state.checkout as any).targetBatchId || 0) > 0,
  }
  state.orderingMode = 'order'
  state.orderDraft = []
  ;(state as any).subScreen = 'ordering'
}

/** v1.7.0 #1.2：确认继续点单——单笔追加走 /bar/order/append-batch（同单号、后结仅出新增票），整桌多批走常规 placeOrder，完后自动返回结账页 */
export async function submitAppendBatchDraft(): Promise<boolean> {
  if (live.busy) return false
  const ctx: any = (state as any).orderingAppendBatch
  if (!ctx || !ctx.orderId) return false
  if (!state.orderDraft.length) {
    showToast('请先选择商品', true)
    return false
  }
  const rows = buildPlaceItemsFromDraft()
  const cnt = state.orderDraft.reduce((s: number, d: any) => s + (Number(d.qty) || 1), 0)
  const sig = JSON.stringify({ bid: ctx.batchId || 0, oid: ctx.orderId, rows })
  live.busy = true
  try {
    if (ctx.batchId && Number(ctx.batchId) > 0) {
      await Api.appendBatchItems(Number(ctx.batchId), rows, undefined, appendBatchRid.get(sig))
    } else {
      await Api.placeOrder(Number(ctx.orderId), rows, undefined, appendBatchRid.get(sig), false, false)
    }
    appendBatchRid.done()
    state.orderDraft = []
    ;(state as any).orderingAppendBatch = null
    await refreshTables()
    // L3 Helium P2-6：仅在原为分账态时恢复勾选分账，避免从整单/待收入口进来被强行切进 splitMode=true
    if (ctx.batchId && Number(ctx.batchId) > 0 && ctx.hadTargetBatch) {
      if (ctx.wasSplitMode) {
        const tbl: any = state.tables.find((x: any) => x.id === ctx.tid)
        const sb = tbl && tbl.subBills && tbl.subBills[state.activeSubBillIdx]
        if (sb && Array.isArray(sb.items)) {
          const nextUids = sb.items
            .filter((i: any) => Number(i._batchId || 0) === Number(ctx.batchId) && !i.paidOnline && !i.gifted && !i._wine && !i.voided && !i.isGroupPkg && !i._batchSettled)
            .map((i: any) => i.uid)
          state.checkout.splitMode = true
          state.checkout.splitSelected = nextUids as any
          ;(state.checkout as any).targetBatchId = Number(ctx.batchId)
        }
      } else {
        state.checkout.splitMode = false
        state.checkout.splitSelected = []
        ;(state.checkout as any).targetBatchId = Number(ctx.batchId)
      }
    } else if (ctx.wasSplitMode && !ctx.hadTargetBatch) {
      state.checkout.splitMode = false
      state.checkout.splitSelected = []
      ;(state.checkout as any).targetBatchId = null
    }
    await loadPay()
    ;(state as any).subScreen = 'checkout'
    showToast(ctx.batchId ? `已追加 ${cnt} 份至单号 ${ctx.orderNo5 || ''} · 应收已刷新` : `已加单 ${cnt} 份 · 应收已刷新`)
    return true
  } catch (e: any) {
    if (e && (e.code === Api.REQUEST_ID_REUSED || (typeof e.code === 'number' && e.code >= 1000))) {
      appendBatchRid.done()
    }
    fail(e)
    refreshMenu().catch(() => {})
    return false
  } finally {
    live.busy = false
  }
}

export const cancelBatchRid = ridKeeper()
/** v1.7.0 #1.3：结账页未付明细右上角「取消订单」（先付直消 0 损耗 / 后结整批退品或提交审批） */
export async function cancelCheckoutBatchNow(batchId: number, reason = '结账页取消订单'): Promise<boolean> {
  if (!batchId || live.busy) return false
  if (checkoutLost()) { leaveLostCheckout(); return false }
  const tid = String(state.activeTableId || '')
  live.busy = true
  try {
    const res = await Api.cancelUnpaidBatch(batchId, reason, cancelBatchRid.get(`cancel:${P.orderId}:${batchId}`))
    cancelBatchRid.done()
    await refreshTables()
    const retOrd = !!(tmp as any).returnToOrders
    ;(tmp as any).returnToOrders = null
    closeOverlay()
    ;(state as any).subScreen = null
    if (retOrd) {
      ;(state as any).subScreen = 'orders'
      refreshOrders().catch(() => {})
      refreshOrderReportTabs((state as any).orderReportTabsBizDate || undefined).catch(() => {})
    } else {
      state.tab = 'tables'
      ;(state as any).activeTableId = tid
      state.selectedItemUid = null
      openOverlay('TableDetailSheet', {})
    }
    if (res && res.mode === 'canceled') {
      showToast('已取消未结订单（未出票，0 损耗）')
    } else if (res && res.mode === 'pending') {
      showToast(`已提交整批退品审批（${res.count || 0} 项），等待管理员审核`)
    } else {
      showToast(`已整单退品取消（${(res && res.count) || 0} 项）`)
    }
    return true
  } catch (e: any) {
    if (e && (e.code === Api.REQUEST_ID_REUSED || (typeof e.code === 'number' && e.code >= 1000))) {
      cancelBatchRid.done()
    }
    fail(e)
    syncCheckoutAfterFail()
    return false
  } finally {
    live.busy = false
  }
}

export const checkoutGiftRid = ridKeeper()
/** v1.7.0 #1.4：结账页单品最右侧「赠送」——代选有赠额员工，扣归属员工赠额并记 proxy_by，成功后跳桌台赠送页签 */
export async function giftCheckoutItemForStaff(
  itemId: number,
  qty: number,
  giftStaffUserId: number,
  giftStaffName: string,
  itemName: string,
  targetTid?: string,
): Promise<boolean> {
  if (!itemId || !giftStaffUserId || live.busy) return false
  if (checkoutLost()) { leaveLostCheckout(); return false }
  const tid = String(targetTid || state.activeTableId || '')
  const q = Math.max(1, Math.floor(Number(qty) || 1))
  live.busy = true
  try {
    await Api.giftItem(itemId, q, '结账页转赠', checkoutGiftRid.get(`cg:${itemId}:${q}:${giftStaffUserId}`), giftStaffUserId)
    checkoutGiftRid.done()
    markStale()
    await refreshTables()
    refreshGiftQuota().catch(() => {})
    const prevTid = String(state.activeTableId || '')
    ;(tmp as any).returnToOrders = null
    closeOverlay()
    ;(state as any).subScreen = null
    state.tab = 'tables'
    ;(state as any).activeTableId = tid
    // L3 Helium P2-6：若跳转到联台副桌（跨桌），重置 activeSubBillIdx=0 避免子单索引越界失配
    if (tid !== prevTid) {
      state.activeSubBillIdx = 0
    } else {
      const targetTbl: any = state.tables.find((x: any) => x.id === tid)
      if (targetTbl && Array.isArray(targetTbl.subBills) && state.activeSubBillIdx >= targetTbl.subBills.length) {
        state.activeSubBillIdx = 0
      }
    }
    state.selectedItemUid = null
    ;(state as any).tdTargetTab = 2
    openOverlay('TableDetailSheet', {})
    showToast(`已由「${giftStaffName}」赠送 ${itemName} ×${q}`)
    return true
  } catch (e: any) {
    if (e && (e.code === Api.REQUEST_ID_REUSED || (typeof e.code === 'number' && e.code >= 1000))) {
      checkoutGiftRid.done()
    }
    fail(e)
    syncCheckoutAfterFail()
    return false
  } finally {
    live.busy = false
  }
}

export const onTableMethodRid = ridKeeper()
/** v1.7.0 #4：在座已开台桌台已结账订单右下角「现金 / 自定义」原位更改线下收款方式 */
export async function changeOnTablePaymentMethodNow(
  orderId: number,
  paymentId: number,
  method: number,
  payMethodId: number | undefined,
  newLabel: string,
): Promise<boolean> {
  if (!orderId || !paymentId || live.busy) return false
  live.busy = true
  try {
    await Api.changePayMethod(
      paymentId,
      method,
      onTableMethodRid.get(`tm:${orderId}:${paymentId}:${method}:${payMethodId || 0}`),
      payMethodId,
    )
    onTableMethodRid.done()
    await Promise.all([
      refreshTables(),
      refreshOrders().catch(() => {}),
      refreshOrderReportTabs(String((state as any).orderReportTabsBizDate || '').trim() || undefined).catch(() => {}),
    ])
    showToast(`已改为 ${newLabel} · 渠道与现金账同步修正`)
    return true
  } catch (e: any) {
    if (e && (e.code === Api.REQUEST_ID_REUSED || (typeof e.code === 'number' && e.code >= 1000))) {
      onTableMethodRid.done()
    }
    fail(e)
    return false
  } finally {
    live.busy = false
  }
}

export async function refreshGiftQuota() {
  if (!live.on) return
  try {
    const q: any = await Api.getGiftQuota()
    ;(state as any).giftQuota = q
      ? { unlimited: q.cap == null, cap: q.cap != null ? yuan(q.cap) : null, used: yuan(q.used || 0), left: q.left != null ? yuan(q.left) : null }
      : null
  } catch (e) {}
}

export const giftPlaceRid = ridKeeper()
/** 0.9.0 #5 赠送点单页提交：单事务落单并转赠 */
export async function submitGiftDraft() {
  if (live.busy) return
  const tid = state.activeTableId as any
  const o = ord(tid)
  if (!o || !state.orderDraft.length) return showToast('请先选择要赠送的酒水', true)
  const merged: Record<string, any> = {}
  state.orderDraft.forEach((d: any) => {
    if (d._gid) return
    const key = d._pid + '|' + (d._skuId || '') + '|' + (d._rKey || '') + '|' + (d._cKey || '') + '|' + (d._specs || []).map((s: any) => s.option).join('|')
    if (merged[key]) merged[key].quantity += d.qty
    else merged[key] = { productId: d._pid, skuId: d._skuId || undefined, quantity: d.qty, specs: d._specs || [], recipeOptionIds: d._recipeIds, comboPicks: d._comboPicks }
  })
  const rows = Object.values(merged)
  if (!rows.length) return showToast('团购套餐不可赠送，请选择酒水', true)
  const cnt = state.orderDraft.reduce((s: number, d: any) => s + (Number(d.qty) || 1), 0)
  live.busy = true
  try {
    await Api.placeGiftOrder(o.id, rows, '赠酒', giftPlaceRid.get())
    giftPlaceRid.done()
    state.orderDraft = []
    await refreshTables()
    refreshGiftQuota().catch(() => {})
    state.subScreen = null
    ;(state as any).orderingMode = 'order'
    ;(state as any).activeTableId = tid; state.selectedItemUid = null
    ;(state as any).tdTargetTab = 2
    openOverlay('TableDetailSheet')
    const q = await Api.getGiftQuota().catch(() => null)
    showToast(q && q.left != null ? `已赠送 ${cnt} 份 · 余赠额 ${fmt(yuan(q.left))}` : `已赠送 ${cnt} 份`)
  } catch (e: any) {
    if (e && e.code === Api.REQUEST_ID_REUSED) giftPlaceRid.done()
    if (e && e.code === Api.GIFT_CAP_EXCEEDED) {
      uni.showModal({
        title: '本班赠送额度不足',
        content: `${e.msg || '超出本班赠送额度'}\n\n是否提交「超额赠送审批」，由店长/老板审核后自动落单赠送？`,
        confirmText: '提交审批',
        cancelText: '取消',
        success: async (res) => {
          if (res.confirm) {
            const ok = await submitOverGiftOrder({ orderId: o.id, items: rows, reason: '超额赠送申请' })
            if (ok) {
              state.orderDraft = []
              state.subScreen = null
              ;(state as any).orderingMode = 'order'
              ;(state as any).activeTableId = tid; state.selectedItemUid = null
              openOverlay('TableDetailSheet')
            }
          }
        },
      })
      return
    }
    fail(e)
    refreshGiftQuota().catch(() => {})
  } finally { live.busy = false }
}

export async function toggleSoldOut(menuId: string) {
  const m: any = state.menu.find((x: any) => x.id === menuId)
  if (!m) return
  if (m.isGroupPkg) return showToast('团购套餐如需停用，请到店铺后台停用该项目', true)
  const to = !m.soldOut
  try {
    await Api.soldOut(m._id, to)
    await refreshMenu()
    showToast(to ? `${m.name} 已沽清` : `${m.name} 已恢复在售`)
  } catch (e) { fail(e) }
}

// ---------- 结账 ----------
// 原型的结账页自己拿明细算应收；真数据下应收只认后端的 /bar/pay/info（P.info），界面要的那几个数从它转。
// 页面上"无 / 9折 / 85折 / 抹零"是直接改 state.checkout 的：这里盯着它（watch），一变就告诉后端、再取一遍账；
// 后端不答应（没权限、超了"最多优惠到"）就改回去。
// link：联着的那张单的账（联台、而且选了"已合并"一起结时用）；linkId 是它的单号
export const P = reactive({ info: null as any, orderId: 0, syncing: false, link: null as any, linkId: 0, isQuick: false, quickOrder: null as any })
let paySeq = 0
export function resetPayState() {
  paySeq++
  P.info = null
  P.orderId = 0
  P.syncing = false
  P.link = null
  P.linkId = 0
  P.isQuick = false
  P.quickOrder = null
}
onLeaveLive(resetPayState)
quickCheckoutHooks.getOrderId = () => (P.isQuick && P.orderId > 0 ? P.orderId : 0)
quickCheckoutHooks.reset = resetPayState

export const isQuickCheckout = () => !!P.isQuick

function buildQuickOrderObj(detail: any, info: any, orderId: number) {
  const items = detail ? itemsOf(detail) : []
  const tno = (detail && detail.tableNo) || (info && info.tableNo) || ('直点#' + String(orderId % 1000).padStart(3, '0'))
  const pPaid = info ? yuan(Math.max(0, (info.paid || 0) - markedPaid(detail) - (info.deposit || 0))) : 0
  return {
    id: tno,
    _orderId: orderId,
    linkedTo: null,
    subBills: [{ label: '直点单', items, partialPaid: pPaid, _orderId: orderId }],
  }
}

/** 1.1.0 P3 + Helium P1：判断当前登录人是否处于「金额遮罩 / 禁桌台结账」仅亮码受限模式（严守 me.perms 前置判空） */
function isQrOnlyStaff(): boolean {
  const ext: any = live.on && me.perms && !me.perms.owner ? (me.perms as any).extPerms : null
  return !!(ext && (ext.hideOrderAmount || ext.tableCheckout === false))
}

export const quickPlaceRid = ridKeeper()
/** 1.0.14 仅点单模式（吧台直点）：选完酒水直接原子建直点单并进结账页 */
export async function submitQuickOrderAndCheckout(): Promise<boolean> {
  if (live.busy) return false
  if (isQrOnlyStaff()) {
    showToast('当前账号仅支持亮码收款，请交吧台处理直点单', true)
    return false
  }
  if (!state.orderDraft.length) {
    showToast('请先选择商品', true)
    return false
  }
  const merged: Record<string, any> = {}
  state.orderDraft.forEach((d: any) => {
    if (d._gid) { const k = 'g' + d._gid; if (merged[k]) merged[k].quantity += d.qty; else merged[k] = { grouponId: d._gid, quantity: d.qty, picks: d._picks && d._picks.length ? d._picks : undefined }; return }
    const hold = d.state === 'held'
    const key = d._pid + '|' + (d._skuId || '') + '|' + (d._rKey || '') + '|' + (d._cKey || '') + '|' + (d._promoterId || '') + '|' + (d._specs || []).map((s: any) => s.option).join('|') + (hold ? '|hold' : '')
    if (merged[key]) merged[key].quantity += d.qty
    else merged[key] = { productId: d._pid, skuId: d._skuId || undefined, quantity: d.qty, specs: d._specs, recipeOptionIds: d._recipeIds, comboPicks: d._comboPicks, promoterId: d._promoterId || undefined, hold: hold || undefined }
  })
  const rows = Object.values(merged)
  const sig = JSON.stringify(rows)
  const draftBackup = state.orderDraft.map((d: any) => ({ ...d }))
  live.busy = true
  try {
    const res = await Api.quickPlaceOrder(rows, undefined, quickPlaceRid.get(sig))
    quickPlaceRid.done()
    ;(tmp as any).lastQuickDraft = draftBackup
    state.orderDraft = []
    live.busy = false
    ;(tmp as any)._quickMaskedBlocked = false
    const entered = await startQuickCheckout(res.orderId, true)
    refreshTables().catch(() => {})
    if (!entered) {
      if ((tmp as any)._quickMaskedBlocked) {
        ;(tmp as any)._quickMaskedBlocked = false
        ;(tmp as any).lastQuickDraft = null
        showToast('直点单已生成，当前账号仅支持亮码收款，请交吧台处理', true)
      } else {
        showToast('直点单已生成，请点右上角「待收/订单」继续收款', true)
      }
    }
    return true
  } catch (e: any) {
    if (e && e.code === Api.REQUEST_ID_REUSED) quickPlaceRid.done()
    fail(e)
    refreshMenu().catch(() => {})
    return false
  } finally { live.busy = false }
}

/** 1.0.14 进入吧台直点单的结账页（支持从仅点单页直进或从「今日订单 → 待收款」续结） */
export async function startQuickCheckout(orderId: number, fromQuickOrdering = false): Promise<boolean> {
  if (!orderId || live.busy) return false
  if (isQrOnlyStaff()) {
    ;(tmp as any).returnToOrders = null
    ;(tmp as any).lastQuickDraft = null
    ;(tmp as any)._quickMaskedBlocked = true
    if (!fromQuickOrdering) showToast('当前账号仅支持亮码收款，请交吧台处理直点单', true)
    return false
  }
  live.busy = true
  try {
    const [detail, info] = await Promise.all([Api.getOrder(orderId), Api.getPayInfo(orderId)])
    if (!info || info.status !== 0) {
      ;(tmp as any).returnToOrders = null
      showToast('该直点单已结清或已取消', true)
      refreshTables().catch(() => {})
      refreshOrders().catch(() => {})
      return false
    }
    if (live.on && (info as any).amountMasked) {
      ;(tmp as any).returnToOrders = null
      ;(tmp as any).lastQuickDraft = null
      ;(tmp as any)._quickMaskedBlocked = true
      if (!fromQuickOrdering) showToast('当前账号仅支持亮码收款，请交吧台处理直点单', true)
      return false
    }
    P.orderId = orderId
    P.info = info
    P.isQuick = true
    P.quickOrder = buildQuickOrderObj(detail, info, orderId)
    P.link = null
    P.linkId = 0
    ;(state as any).activeTableId = P.quickOrder.id
    state.activeSubBillIdx = 0
    ;(tmp as any).fromQuickOrdering = fromQuickOrdering
    state.checkout = { discountRate: 1, roundZero: false, wipeAmount: 0, splitMode: false, splitSelected: [], includeLinked: false, waiveMinSpend: false } as any
    P.syncing = true
    state.checkout.discountRate = (info.discountRate || 100) / 100
    state.checkout.roundZero = !!info.wipeZero
    ;(state.checkout as any).wipeAmount = yuan(info.reduceAmount || 0)
    state.checkout.waiveMinSpend = !!info.minWaived
    await nextTick()
    P.syncing = false
    closeOverlay()
    ;(state as any).subScreen = 'checkout'
    return true
  } catch (e) {
    ;(tmp as any).returnToOrders = null
    fail(e)
    return false
  } finally { live.busy = false }
}

export function quickCheckoutSubBill() {
  return P.isQuick && P.quickOrder && P.quickOrder.subBills ? P.quickOrder.subBills[0] : null
}

export function quickCheckoutUnpaidYuan(): number {
  if (!P.isQuick || !P.info) return 0
  return Math.max(0, yuan(P.info.normalDue || 0))
}

export function quickCheckoutSettled(): boolean {
  return !!(P.isQuick && P.info && P.info.status === 1)
}

/** 1.0.14 吧台直点单结清/挂账后的统一收尾（清理直点草稿、returnToOrders 与结账态，防跨路径残留） */
export function finishQuickCheckout(msg: string) {
  const retOrd = !!(tmp as any).returnToOrders
  ;(tmp as any).lastQuickDraft = null
  ;(tmp as any).fromQuickOrdering = false
  ;(tmp as any).returnToWorkClearBoard = null
  ;(tmp as any).returnToOrders = null
  resetPayState()
  closeOverlay()
  refreshOrders().catch(() => {})
  refreshOrderReportTabs((state as any).orderReportTabsBizDate || undefined).catch(() => {})
  refreshTables().catch(() => {})
  if (retOrd) {
    ;(state as any).subScreen = 'orders'
  } else {
    ;(state as any).subScreen = null
    state.tab = 'tables'
  }
  showToast(msg)
}

/** 1.0.14 仅点单模式「返回改单」：撤掉未收款直点单并带回原购物车 */
export async function cancelQuickCheckoutAndReturn() {
  if (live.busy) return
  const oid = P.orderId
  if (!P.isQuick || !oid) {
    ;(state as any).subScreen = null
    return
  }
  live.busy = true
  try {
    await Api.cancelQuickOrder(oid)
    const backup = (tmp as any).lastQuickDraft
    if (Array.isArray(backup) && backup.length && !state.orderDraft.length) {
      ;(state as any).orderDraft = backup
    }
    ;(tmp as any).lastQuickDraft = null
    ;(tmp as any).fromQuickOrdering = false
    resetPayState()
    closeOverlay()
    ;(state as any).subScreen = null
    state.tab = 'tables'
    refreshTables().catch(() => {})
    showToast('已退回点单，可继续修改')
  } catch (e) {
    fail(e)
    syncCheckoutAfterFail()
  } finally { live.busy = false }
}

export async function loadPay() {
  const seq = ++paySeq, oid = P.orderId
  const [info, quickDetail] = P.isQuick
    ? await Promise.all([Api.getPayInfo(oid), Api.getOrder(oid).catch(() => null)])
    : [await Api.getPayInfo(oid), null]
  if (seq !== paySeq || oid !== P.orderId) return
  if (P.isQuick && quickDetail) {
    P.quickOrder = buildQuickOrderObj(quickDetail, info, oid)
  }
  // 联着的那一桌：它的账也取来（它可能刚被结掉、清掉，取不到就当没联）
  const t = P.isQuick ? null : state.tables.find((x: any) => x.id === state.activeTableId)
  const lo = t && t.linkedTo && t.subBills.length === 1 ? ord(t.linkedTo) : null
  let linkId = lo && !lo.settled ? lo.id : 0
  let link = linkId ? await Api.getPayInfo(linkId).catch(() => null) : null
  if (seq !== paySeq || oid !== P.orderId) return
  if (!link || link.status !== 0 || link.onTable === false) { link = null; linkId = 0 }
  P.info = info
  P.linkId = linkId
  P.link = link
  P.syncing = true
  state.checkout.discountRate = (P.info.discountRate || 100) / 100
  state.checkout.roundZero = !!P.info.wipeZero
  ;(state.checkout as any).wipeAmount = yuan(P.info.reduceAmount || 0)
  state.checkout.waiveMinSpend = !!P.info.minWaived
  await nextTick()
  P.syncing = false
}

/** 1.0.14 / v1.1.2 #3 结账页拉取指定订单（默认主单；联台可传副单 orderId）可用活动折扣列表 */
export async function loadCheckoutPromos(targetOrderId?: number): Promise<Api.Promo[]> {
  const oid = targetOrderId && targetOrderId > 0 ? targetOrderId : P.orderId
  if (!live.on || !oid) return []
  try {
    return (await Api.getUsablePromos(oid)) || []
  } catch (e: any) {
    if (e && e.code === Api.MODULE_OFF) return []
    fail(e)
    return []
  }
}

/** 1.0.14 / v1.1.2 #3 结账页手动应用或叠加活动折扣（支持 splitMode 与 linkedT 主/副桌） */
export async function applyCheckoutPromo(promoId: number, confirmReplace = false, targetOrderId?: number): Promise<boolean> {
  const oid = targetOrderId && targetOrderId > 0 ? targetOrderId : P.orderId
  if (live.busy || !oid || !promoId) return false
  if (checkoutLost()) { leaveLostCheckout(); return false }
  const prevLinkId = Number(P.linkId || 0)
  const isLinkTarget = prevLinkId > 0 && oid === prevLinkId
  live.busy = true
  try {
    await Api.applyPromo(oid, promoId, confirmReplace || undefined)
    await loadPay()
    await refreshTables()
    if (P.info && P.info.status === 1 && !P.link) {
      live.busy = false
      await afterMoney(String((P.quickOrder && P.quickOrder.id) || state.activeTableId || ''), '活动优惠', 0)
      return true
    }
    if (P.info && P.info.status === 1 && P.link) {
      live.busy = false
      await afterMoney(String(state.activeTableId || ''), '主桌活动结清', 0)
      return true
    }
    if (isLinkTarget && !P.linkId) {
      showToast('联桌已自动结清')
      return true
    }
    showToast('已应用活动折扣')
    return true
  } catch (e: any) {
    if (e && e.code === Api.PROMO_REPLACES_MANUAL && !confirmReplace) {
      live.busy = false
      return await new Promise<boolean>((resolve) => {
        uni.showModal({
          title: '替换手动折扣',
          content: String((e && (e.msg || e.message)) || '应用该活动将替换当前手动折扣，确认替换吗？'),
          confirmText: '确认替换',
          cancelText: '取消',
          success: async (res) => {
            if (res.confirm) {
              resolve(await applyCheckoutPromo(promoId, true, oid))
            } else {
              resolve(false)
            }
          },
          fail: () => resolve(false),
        })
      })
    }
    fail(e)
    syncCheckoutAfterFail()
    return false
  } finally { live.busy = false }
}

/** 1.0.14 / v1.1.2 #3 结账页撤销活动折扣（传 promoId 仅单条撤销；不传全撤；支持联台主/副桌） */
export async function removeCheckoutPromo(promoId?: number, targetOrderId?: number): Promise<boolean> {
  const oid = targetOrderId && targetOrderId > 0 ? targetOrderId : P.orderId
  if (live.busy || !oid) return false
  if (checkoutLost()) { leaveLostCheckout(); return false }
  live.busy = true
  try {
    await Api.removePromo(oid, promoId)
    await loadPay()
    await refreshTables()
    showToast(promoId ? '已撤销该活动折扣' : '已撤销活动折扣，可在活动折扣重选')
    return true
  } catch (e) {
    fail(e)
    syncCheckoutAfterFail()
    return false
  } finally { live.busy = false }
}

export async function applyWipeAmount(amountYuan: number) {
  if (live.busy || !P.orderId) return
  if (checkoutLost()) return leaveLostCheckout()
  const v = Math.max(0, Math.round((Number(amountYuan) || 0) * 100) / 100)
  live.busy = true
  try {
    await Api.setWipeAmount(P.orderId, fen(v))
    await loadPay()
    await refreshTables()
    showToast(v > 0 ? `已抹零 ${fmt(v)}` : '已取消抹零')
  } catch (e) { fail(e); syncCheckoutAfterFail() } finally { live.busy = false }
}

function redirectToQrPay(tid: string, isSplit: boolean, prefetchedInfo?: any) {
  ;(tmp as any).returnToOrders = null
  if (isSplit) {
    showToast('当前账号不支持按品分账收款，请整单亮码或交吧台', true)
    return
  }
  if (tid && state.tables.some((x: any) => x && x.id === tid)) {
    if (prefetchedInfo) {
      applyQrPayInfo(prefetchedInfo)
    } else {
      const ov: any = ui.overlay
      const sameLoading = !!(ov && ov.name === 'StaffQrPaySheet'
        && ov.props && ov.props.tid === tid
        && (state as any).qrDue == null && !(state as any).qrLoadErr && !(state as any).qrNoOrder)
      if (!sameLoading) loadQrDue(tid)
    }
    if ((state as any).subScreen === 'ordering' || (state as any).subScreen === 'orders' || (state as any).subScreen === 'checkout') {
      ;(state as any).subScreen = null
      ;(state as any).tab = 'tables'
    }
    openOverlay('StaffQrPaySheet', { tid })
    return
  }
  showToast('当前账号仅支持亮码收款，请从桌台发起', true)
}

export async function startCheckout(
  splitUids?: string[],
  batchMeta?: { batchId?: number | null; batchNo?: number | null; orderNo5?: string; isPrepayPending?: boolean } | null,
) {
  const o = ord(state.activeTableId as any)
  if (!o || live.busy) {
    ;(tmp as any).returnToOrders = null
    return
  }
  const tid = String(state.activeTableId || '')
  const curT: any = state.tables.find((x: any) => x && x.id === tid)
  const isSplit = Array.isArray(splitUids) && splitUids.length > 0
  // 1.1.0 P3 + Helium P2：金额遮罩（含实时 _amountMasked）或禁结账员从任意次级入口发起结账时拦分账并统一转亮码收款
  if (isQrOnlyStaff() || !!(curT && curT._amountMasked)) {
    redirectToQrPay(tid, isSplit)
    return
  }
  live.busy = true
  try {
    P.isQuick = false
    P.quickOrder = null
    P.orderId = o.id
    const pick = isSplit ? [...splitUids!] : []
    const targetBatchId = batchMeta && Number(batchMeta.batchId) > 0 ? Number(batchMeta.batchId) : null
    const targetBatchNo5 = batchMeta && batchMeta.orderNo5 ? String(batchMeta.orderNo5) : ''
    const targetBatchPrepay = !!(batchMeta && batchMeta.isPrepayPending)
    state.checkout = {
      discountRate: 1,
      roundZero: false,
      wipeAmount: 0,
      splitMode: pick.length > 0,
      splitSelected: pick as any,
      includeLinked: pick.length === 0,
      waiveMinSpend: false,
      targetBatchId,
      targetBatchNo5,
      targetBatchPrepay,
    } as any
    await loadPay()
    // 班中实时开启遮罩时（本地 me.perms 尚未刷新），复用已拉取 P.info 无缝转亮码并退出 checkout 态防 checkoutLost 误关
    if (live.on && P.info && (P.info as any).amountMasked) {
      const maskedInfo = P.info
      resetPayState()
      live.busy = false
      redirectToQrPay(tid, isSplit, maskedInfo)
      return
    }
    closeOverlay()
    ;(state as any).subScreen = 'checkout'
  } catch (e) {
    ;(tmp as any).returnToOrders = null
    fail(e)
  } finally { live.busy = false }
}

// 0.6.9 结账页上正在结的那张单，还在不在这张桌的这个位置上。
// 不在了回 true：别处结清清台了、撤台了、转台并台走了、搭台的子单换了位置——桌台一重取，桌上这个位置就不是它了
export const checkoutLost = () => {
  if (P.isQuick) {
    if (!P.orderId || !P.quickOrder) return true
    return !!(P.info && P.info.orderId === P.orderId && P.info.status !== 0)
  }
  const t: any = state.tables.find((x: any) => x.id === state.activeTableId)
  const o = t && (K.ordersByNo[t.id] || [])[state.activeSubBillIdx]
  if (!t || !t.subBills[state.activeSubBillIdx] || !o || o.id !== P.orderId) return true
  const physTableNo = t.parentTableNo || state.activeTableId
  return !!(P.info && P.info.orderId === P.orderId && (P.info.status !== 0 || P.info.onTable === false || (physTableNo && P.info.tableNo && P.info.tableNo !== physTableNo)))
}
/** 0.9.3 #8 结账页正在结的那张单的编号（搭了台的不一定是主单），呼吧台收现金时用 */
export const checkoutOrderId = () => P.orderId
export const syncCheckoutAfterFail = () => { Promise.all([loadPay(), refreshTables()]).catch(() => {}) }
// 正在结的单不在了：收起结账页和它上面的面板，回桌台页（跟结清以后退出是同一套动作），提示一句。
// 话里不说死"已结清"：也可能是转台、并台走了，钱还没收，让人回桌台看一眼
export function leaveLostCheckout() {
  const wasQuick = !!P.isQuick
  const retOrd = !!(tmp as any).returnToOrders
  ;(tmp as any).returnToWorkClearBoard = null
  ;(tmp as any).returnToOrders = null
  ;(tmp as any).fromQuickOrdering = false
  if (wasQuick) resetPayState()
  closeOverlay()
  if (retOrd) {
    ;(state as any).subScreen = 'orders'
    refreshOrders().catch(() => {})
    refreshOrderReportTabs((state as any).orderReportTabsBizDate || undefined).catch(() => {})
    refreshTables().catch(() => {})
    showToast('这张单已在别处结清或变动，已刷新订单列表', true)
    return
  }
  state.subScreen = null
  state.tab = 'tables'
  showToast(wasQuick ? '该直点单已结清或已取消' : '这张单已在别处结清或变动，请到桌台核对', true)
}
// 结账页开着的时候桌台被重取了一遍（切回小程序、打开会员面板、改折扣都会重取），正在结的单已经不在了：
// 自己收起来，不留一个什么都点不了的空白页。自己正在收钱的那一会儿（live.busy）不管——
// 结清那一下桌上的单先没、紧接着才退出结账页，那是正常的
watch(() => live.on && !live.busy && state.subScreen === 'checkout' && checkoutLost(), (lost) => { if (lost) leaveLostCheckout() })

export function calcCheckoutMetrics() {
  const t: any = P.isQuick ? P.quickOrder : state.tables.find((x: any) => x.id === state.activeTableId)
  const sb = t && t.subBills[P.isQuick ? 0 : state.activeSubBillIdx]
  // 0.6.9 这张桌、或者正在结的那张子单刚被刷没了：回一份空账（数都是 0），不让界面读到 undefined。结账页随后会被上面那个 watch 收起来
  if (!sb) return { t: t || { id: state.activeTableId || '', subBills: [], linkedTo: null }, sb: { label: '', partialPaid: 0, items: [] }, isSingleSubBill: true, isQuick: !!P.isQuick, linkedT: null, activeItems: [], groupItems: [], groupDue: 0, normalRaw: 0, normalDue: 0, minDiff: 0, depositDeduct: 0, persistedPaid: 0, depositRefund: 0, wipeAmount: 0, orderId: 0, promoId: 0, promoName: '', promoOff: 0, promoType: 0, promoRate: null, promoRuleText: '', promoAuto: false, autoPromoRevoked: false, canTouchPromo: false, promoOrderLocked: false, promoLockedReason: '', appliedPromos: [], linkedOrderId: 0, linkedAppliedPromos: [], linkedPromoOff: 0, linkedCanTouchPromo: false, linkedPromoOrderLocked: false, linkedPromoLockedReason: '' }
  const info = P.info || {}
  const mapApplied = (raw: any) => Array.isArray(raw) ? raw.map((ap: any) => ({
    promoId: Number(ap.promoId || 0),
    name: String(ap.name || ''),
    type: ap.type != null ? Number(ap.type) : null,
    rate: ap.rate != null ? Number(ap.rate) : null,
    ruleText: String(ap.ruleText || ''),
    off: yuan(ap.off || 0),
    auto: !!ap.auto,
    stackWithPromo: !!ap.stackWithPromo,
    stackWithMember: !!ap.stackWithMember,
    canTouch: ap.canTouch !== false,
    byName: String(ap.byName || ''),
  })) : []
  const promoMeta = {
    isQuick: !!P.isQuick,
    orderId: Number(P.orderId || 0),
    promoId: Number(info.promoId || 0),
    promoName: String(info.promoName || ''),
    promoOff: yuan(info.promoOff || 0),
    promoType: Number(info.promoType || 0),
    promoRate: info.promoRate != null ? Number(info.promoRate) : null,
    promoRuleText: String(info.promoRuleText || ''),
    promoAuto: !!info.promoAuto,
    autoPromoRevoked: !!info.autoPromoRevoked,
    canTouchPromo: info.canTouchPromo !== false,
    promoOrderLocked: !!info.promoOrderLocked,
    promoLockedReason: String(info.promoLockedReason || ''),
    appliedPromos: mapApplied(info.appliedPromos),
    linkedOrderId: P.link ? Number(P.linkId || P.link.orderId || 0) : 0,
    linkedAppliedPromos: P.link ? mapApplied(P.link.appliedPromos) : [],
    linkedPromoOff: P.link ? yuan(P.link.promoOff || 0) : 0,
    linkedCanTouchPromo: P.link ? P.link.canTouchPromo !== false : false,
    linkedPromoOrderLocked: P.link ? !!P.link.promoOrderLocked : false,
    linkedPromoLockedReason: P.link ? String(P.link.promoLockedReason || '') : '',
    autoWipeOff: yuan(info.autoWipeOff || 0),
    orderAutoWipeOff: yuan(info.autoWipeOff || 0),
  }
  const rawActiveItems = sb.items.filter((i: any) => !i.gifted && !i.paidOnline && !i.voided && !i._batchSettled)
  // v1.7.0 #1.1：从桌台某笔未结订单进入结账页时，未付明细严格聚焦该批次，不混入同桌其他批次商品
  const targetBid = !P.isQuick ? Number((state.checkout as any).targetBatchId || 0) : 0
  const activeItems = (targetBid > 0 && state.checkout.splitMode)
    ? rawActiveItems.filter((i: any) => Number(i._batchId || 0) === targetBid)
    : rawActiveItems
  const groupItems = activeItems.filter((i: any) => i.isGroupPkg)
  // 联台一起结：两桌的酒放在一起看，应收是两张单各自还差的加起来（钱还是各记各的单）；副桌若全部子单已在别处结清则剔除避免残留旧应收
  const withLink = !P.isQuick && !!P.link && state.checkout.includeLinked && !state.checkout.splitMode && t.subBills.length === 1
  const rawLinkedT: any = withLink ? state.tables.find((x: any) => x.id === t.linkedTo) : null
  const allSubSettled = Array.isArray(rawLinkedT && rawLinkedT.subBills)
    && rawLinkedT.subBills.length > 0
    && rawLinkedT.subBills.every((x: any) => x._settled)
  const linkedT: any = rawLinkedT && rawLinkedT.status !== 'pending_clear' && !allSubSettled ? rawLinkedT : null
  if (linkedT) {
    const more = linkedT.subBills.flatMap((x: any) => x.items)
      .filter((i: any) => !i.gifted && !i.paidOnline && !i.voided && !i._batchSettled)
      .map((i: any) => ({ ...i, _ownerTableId: linkedT.id }))
    return {
      ...promoMeta,
      t, sb, isSingleSubBill: true, linkedT, activeItems: [...activeItems, ...more], groupItems: [...groupItems, ...more.filter((i: any) => i.isGroupPkg)],
      groupDue: yuan(info.setDue + P.link.setDue), orderGroupDue: yuan(info.setDue || 0), normalRaw: yuan((info.total || 0) - (info.grouponAmount || 0) + (P.link.total || 0) - (P.link.grouponAmount || 0)),
      normalDue: Math.max(0, yuan(info.normalDue)) + Math.max(0, yuan(P.link.normalDue)), orderNormalDue: Math.max(0, yuan(info.normalDue)), minDiff: yuan((info.minDiff || 0) + (P.link.minDiff || 0)), orderMinDiff: yuan(info.minDiff || 0),
      // 两桌的定金合起来抵；"已分开实收"只说先收一部分的钱（按品付掉的、扫码自付的、定金都不在里面），跟桌台上算的是同一个数
      depositDeduct: yuan((info.deposit || 0) + (P.link.deposit || 0)),
      persistedPaid: (sb.partialPaid || 0) + linkedT.subBills.reduce((s: number, x: any) => s + (x.partialPaid || 0), 0),
      depositRefund: yuan(overDeposit(info) + overDeposit(P.link)),
      wipeAmount: yuan((info.reduceAmount || 0) + (P.link.reduceAmount || 0)),
      autoWipeOff: yuan((info.autoWipeOff || 0) + (P.link.autoWipeOff || 0)),
      voucherOff: yuan((info.voucherOff || 0) + (P.link.voucherOff || 0)),
      redeemedVouchers: (info.redeemedVouchers || []).map((v: any) => ({
        couponId: v.couponId, code: v.code || '', name: v.name || '', discount: yuan(v.actualDiscount || 0),
      })),
    }
  }
  if (state.checkout.splitMode) {
    // 按品分账：只算勾了的那几样（0.9.6 #7 多品换品待补差只按 swapDiffAmount 累加，0 的副行不回落原价）；
    // 0.9.6 #16 若选中的批次含待核销团购套餐，保留 groupItems/groupDue 让结账页展示团购下方「验券」按钮
    const picked = activeItems.filter((i: any) => !i.isGroupPkg && (state.checkout.splitSelected as any[]).includes(i.uid))
    const pickedGroups = activeItems.filter((i: any) => i.isGroupPkg && (state.checkout.splitSelected as any[]).includes(i.uid))
    const splitGroupDue = pickedGroups.length
      ? Math.min(yuan(info.setDue || 0), pickedGroups.reduce((s: number, i: any) => s + (Number(i.price) || 0) * Math.max(1, (Number(i.qty) || 1) - (Number(i._couponCount) || 0)), 0))
      : 0
    const rawFen = picked.reduce((s: number, i: any) => s + (i.swapDiffPending
      ? fen(Number(i.swapDiffAmount) || 0)
      : Math.max(0, fen(i.price) * i.qty - (Number(i._promoOff) || 0) - (Number(i._memberPriceOff) || 0))), 0)
    const raw = yuan(rawFen)
    const ids = picked.map((i: any) => Number(i._id)).filter((n: number) => n > 0).sort((a: number, b: number) => a - b)
    const mark = ids.join(',')
    const batchPaidFen = mark && Array.isArray(info.payments)
      ? info.payments
          .filter((p: any) => p && p.status === 1 && p.markItems === mark)
          .reduce((s: number, p: any) => s + Math.max(0, (Number(p.amount) || 0) - (Number(p.refundedAmount) || 0)), 0)
      : 0
    const batchPaid = yuan(batchPaidFen)
    const batchRem = Math.max(0, Math.round((raw - batchPaid) * 100) / 100)
    return { ...promoMeta, t, sb, isSingleSubBill: t.subBills.length === 1, linkedT: null, activeItems, groupItems: pickedGroups, groupDue: splitGroupDue, orderGroupDue: yuan(info.setDue || 0), normalRaw: raw, normalDue: Math.max(0, Math.min(batchRem, yuan(info.normalDue))), orderNormalDue: Math.max(0, yuan(info.normalDue)), minDiff: 0, orderMinDiff: yuan(info.minDiff || 0), depositDeduct: 0, persistedPaid: batchPaid, depositRefund: 0, wipeAmount: yuan(info.reduceAmount || 0), voucherOff: yuan(info.voucherOff || 0), redeemedVouchers: (info.redeemedVouchers || []).map((v: any) => ({ couponId: v.couponId, code: v.code || '', name: v.name || '', discount: yuan(v.actualDiscount || 0) })) }
  }
  return {
    ...promoMeta,
    t, sb, isSingleSubBill: t.subBills.length === 1, linkedT: null, activeItems, groupItems,
    groupDue: yuan(info.setDue), orderGroupDue: yuan(info.setDue || 0), normalRaw: yuan((info.total || 0) - (info.grouponAmount || 0)), normalDue: Math.max(0, yuan(info.normalDue)), orderNormalDue: Math.max(0, yuan(info.normalDue)),
    // 预订定金：到店时已经记成这张单的一笔收款，这里单列成"定金抵消"；比消费多的那一截结清时退回去
    // "本单已分开实收"只说先收一部分的钱：按品付掉的、客人扫码自付的那几行已经不在未付明细里了，不能在这里再减一遍
    // （Gemini 验收第 1 项：A1 未付 ¥1,328、中间又扣一行 −¥88、底下还是 ¥1,328）。跟桌台上算的是同一个数
    minDiff: yuan(info.minDiff), orderMinDiff: yuan(info.minDiff || 0), depositDeduct: yuan(info.deposit), persistedPaid: sb.partialPaid || 0, depositRefund: yuan(overDeposit(info)), wipeAmount: yuan(info.reduceAmount || 0), voucherOff: yuan(info.voucherOff || 0),
    redeemedVouchers: (info.redeemedVouchers || []).map((v: any) => ({ couponId: v.couponId, code: v.code || '', name: v.name || '', discount: yuan(v.actualDiscount || 0) })),
  }
}

// 定金比这张单的消费还多出来的那一截（分）：结清时退回去
export function overDeposit(info: any) { return info && info.deposit > 0 && info.normalDue < 0 ? -info.normalDue : 0 }

/** 0.8.0 P0-1 获取当前结账单上挂起的待付扫码流水（status === 0） */
export function pendingScanPayments() {
  const list = P.info && Array.isArray(P.info.payments) ? P.info.payments : []
  return list.filter((p: any) => p && p.status === 0)
}

/** 1.3.0 Slice 3：按场景拉取门店独立支付方式（网络异常返回 null，与合法空列表 [] 严格区分） */
export async function fetchPayMethods(scene?: 'pos_order' | 'pos_topup' | 'scan_order' | 'scan_topup'): Promise<Api.PayMethodItem[] | null> {
  if (!live.on) return null
  try {
    const res = await Api.getPayMethods(scene)
    return Array.isArray(res) ? res : []
  } catch (e) {
    return null
  }
}

function parseMarkIds(raw: any): number[] {
  if (!raw) return []
  return String(raw)
    .split(',')
    .map((s) => Number(s.trim()))
    .filter((n) => Number.isFinite(n) && n > 0)
}

function buildOrderCheckoutScope(sbItems: any[], targetBid: number) {
  const unpaidBatchIds = new Set<number>()
  const allBatchIds = new Set<number>()
  const scopeItemIds = new Set<number>()
  ;(sbItems || []).forEach((i: any) => {
    const bid = Number((i && i._batchId) || 0)
    if (bid > 0) allBatchIds.add(bid)
    if (i && !i.gifted && !i.paidOnline && !i.voided && !i._batchSettled && bid > 0) {
      unpaidBatchIds.add(bid)
    }
  })
  const settledBatchIds = new Set<number>()
  allBatchIds.forEach((bid) => {
    if (!unpaidBatchIds.has(bid)) settledBatchIds.add(bid)
  })
  const settledPayIds = new Set<number>()
  ;(sbItems || []).forEach((i: any) => {
    if (!i) return
    const bid = Number(i._batchId || 0)
    const id = Number(i._id || 0)
    if (targetBid > 0) {
      if (bid === targetBid && id > 0) scopeItemIds.add(id)
    } else if (bid > 0 && unpaidBatchIds.has(bid) && id > 0) {
      scopeItemIds.add(id)
    }
    if (bid > 0 && settledBatchIds.has(bid) && Array.isArray(i._batchPayDetails)) {
      i._batchPayDetails.forEach((pd: any) => {
        if (pd && Array.isArray(pd.paymentIds)) {
          pd.paymentIds.forEach((pid: any) => {
            const n = Number(pid || 0)
            if (n > 0) settledPayIds.add(n)
          })
        }
      })
    }
  })
  return { targetBid, unpaidBatchIds, settledBatchIds, scopeItemIds, settledPayIds }
}

/** 0.9.11 #14 & Bug#1 & v1.7.0 #1.1 获取当前正在结账范围的已入账收款/核券/挂账记录，严格排除同桌其他已结清订单支付方式 */
export function paidCheckoutPayments() {
  const out: any[] = []
  const curT: any = P.isQuick ? P.quickOrder : state.tables.find((x: any) => x.id === state.activeTableId)
  const curSb = curT && curT.subBills ? curT.subBills[P.isQuick ? 0 : state.activeSubBillIdx] : null
  const mainTargetBid = !P.isQuick ? Number((state.checkout as any).targetBatchId || 0) : 0
  const pushFrom = (info: any, sbItems: any[], targetBid: number) => {
    if (!info) return
    const tblNo = info.tableNo || ''
    const scope = buildOrderCheckoutScope(sbItems, targetBid)
    if (Array.isArray(info.payments)) {
      info.payments.forEach((p: any) => {
        if (!p || p.status !== 1) return
        const netFen = Math.max(0, (Number(p.amount) || 0) - (Number(p.refundedAmount) || 0))
        if (netFen <= 0) return
        const isGroupon = Number(p.method) === 4
        const isDeposit = String(p.remark || '').trim() === '预订定金'
        // v1.7.0 #1.1：按当前结账批次 / 未结批次隔离，严禁混入同桌其他已结订单支付方式
        const mIds = parseMarkIds(p.markItems)
        const gItemId = Number(p.grouponItemId || 0)
        if (mIds.length > 0) {
          if (!mIds.some((id) => scope.scopeItemIds.has(id))) return
        } else if (gItemId > 0) {
          if (!scope.scopeItemIds.has(gItemId)) return
        } else {
          // L3 Helium P1-8 / Carbon P1-2：先排除已归属他单已结清批次的收款，再在非分账单未结批态保留预订定金、本单团购代金券与部分收款
          if (!isDeposit && scope.settledPayIds.has(Number(p.id))) return
          if (targetBid > 0) {
            const singleUnpaidOrder = scope.unpaidBatchIds.size <= 1 && !state.checkout.splitMode
            if (!isDeposit && !singleUnpaidOrder) return
          }
        }
        out.push({
          id: Number(p.id),
          orderId: Number(info.orderId || 0),
          tableNo: tblNo,
          method: Number(p.method || 0),
          payMethodId: p.payMethodId != null ? Number(p.payMethodId) : null,
          countInRev: p.countInRev !== false,
          label: isDeposit ? '预订定金' : (p.payMethodName || LABEL[p.method] || '收款'),
          netFen,
          netYuan: yuan(netFen),
          paidAt: p.paidAt ? hhmm(p.paidAt) : '',
          isGroupon,
          isCredit: false,
          grouponType: p.grouponType || null,
          grouponName: p.grouponName || '',
          grouponItemId: p.grouponItemId || null,
          couponCode: p.couponCode || '',
          isDeposit,
          remark: p.remark || '',
          receivedByName: p.receivedByName || '',
        })
      })
    }
    // 1.4.0 #20 & v1.7.0 #1.1/#6：仅展示属于当前未结账范围的挂账记录，绝不混入同桌其他已挂账批次
    if (Array.isArray(info.creditTabs)) {
      info.creditTabs.forEach((c: any) => {
        if (!c || c.settled || !(Number(c.amount) > 0)) return
        const cBid = Number(c.batchId || 0)
        const cIds = parseMarkIds(c.markItems)
        if (targetBid > 0) {
          const hitBatch = cBid > 0 && cBid === targetBid
          const hitItems = cIds.length > 0 && cIds.some((id) => scope.scopeItemIds.has(id))
          if (!hitBatch && !hitItems) return
        } else {
          if (cBid > 0 && scope.settledBatchIds.has(cBid)) return
          if (cIds.length > 0 && !cIds.some((id) => scope.scopeItemIds.has(id))) return
        }
        out.push({
          id: Number(c.id),
          orderId: Number(c.orderId || info.orderId || 0),
          tableNo: c.tableNo || tblNo,
          method: 6,
          payMethodId: null,
          countInRev: false,
          label: '挂账',
          netFen: Number(c.amount),
          netYuan: yuan(c.amount),
          paidAt: c.signedAt ? hhmm(c.signedAt) : '',
          isGroupon: false,
          isCredit: true,
          signer: c.signer || '',
          creditStaffName: c.creditStaffName || c.signer || '',
          isDeposit: false,
          remark: c.note || '',
          receivedByName: c.signedByName || '',
        })
      })
    }
  }
  pushFrom(P.info, (curSb && curSb.items) || [], mainTargetBid)
  if (P.link && state.checkout.includeLinked && !state.checkout.splitMode) {
    const linkedT: any = curT && curT.linkedTo ? state.tables.find((x: any) => x.id === curT.linkedTo) : null
    const linkItems = linkedT && Array.isArray(linkedT.subBills) ? linkedT.subBills.flatMap((x: any) => x.items || []) : []
    pushFrom(P.link, linkItems, 0)
  }
  return out
}

export const checkoutUndoRid = ridKeeper()
/** 0.9.11 #14 & 1.4.0 #20 & v1.7.0 #6 结账页撤销已结账记录（挂账走 revoke-credit，团购券走 undo-groupon，其余走标准红冲 refund） */
export async function undoCheckoutPayment(p: any) {
  if (!p || !p.id || live.busy) return false
  if (checkoutLost()) { leaveLostCheckout(); return false }
  if (p.isDeposit) {
    showToast('预订定金请到订台管理办理退订', true)
    return false
  }
  live.busy = true
  try {
    if (p.isCredit) {
      await Api.revokeCredit(p.orderId || P.orderId, p.id, '结账页撤销挂账')
      markStale()
      await loadPay()
      await refreshTables()
      showToast(`已撤销挂账 ${fmt(p.netYuan)} · 挂账额度已恢复`)
      return true
    }
    if (p.isGroupon) {
      const res = await Api.undoGrouponVerify(p.id, '结账页撤销团购验券', checkoutUndoRid.get())
      checkoutUndoRid.done()
      await loadPay()
      await refreshTables()
      showToast(res && res.autoVoidedItem ? `已撤销验券 · 新挂团购已自动作废` : `已撤销验券 · 团购商品已恢复待验券`)
      return true
    }
    await Api.refund(p.id, p.netFen, '结账页撤销收款', checkoutUndoRid.get())
    checkoutUndoRid.done()
    await loadPay()
    await refreshTables()
    showToast(`已撤销 ${p.label} ${fmt(p.netYuan)}`)
    return true
  } catch (e: any) {
    if (e && e.code === Api.REQUEST_ID_REUSED) checkoutUndoRid.done()
    fail(e)
    syncCheckoutAfterFail()
    return false
  } finally { live.busy = false }
}

/** 1.4.0 #20 & v1.7.0 #6：在桌桌台详情按笔撤销未回款挂账，释放挂账人额度并恢复该笔待支付 */
export async function revokeOnTableCreditNow(orderId: number, tabId?: number, reason = '桌台详情撤销挂账') {
  if (!orderId || live.busy) return false
  live.busy = true
  try {
    await Api.revokeCredit(orderId, tabId, reason)
    markStale()
    await Promise.all([
      refreshTables(),
      refreshOrders().catch(() => {}),
      refreshOrderReportTabs(String((state as any).orderReportTabsBizDate || '').trim() || undefined).catch(() => {}),
    ])
    showToast('已撤销挂账，该笔恢复待支付并释放挂账额度')
    return true
  } catch (e: any) {
    fail(e)
    refreshTables().catch(() => {})
    return false
  } finally { live.busy = false }
}

watch(() => [state.checkout.discountRate, state.checkout.roundZero, state.checkout.waiveMinSpend], async ([rate, wipe, waive]) => {
  if (!live.on || P.syncing || live.busy || state.subScreen !== 'checkout' || !P.info) return
  const want = Math.round((rate as number) * 100)
  const both = P.link && state.checkout.includeLinked ? [P.orderId, P.linkId] : [P.orderId]
  const needDiscount = want !== P.info.discountRate
  const needWipe = !needDiscount && !!wipe !== !!P.info.wipeZero
  const needWaive = !needDiscount && !needWipe && !!waive !== !!P.info.minWaived
  if (!needDiscount && !needWipe && !needWaive) return
  live.busy = true
  let curId = 0
  try {
    if (needDiscount) {
      for (const id of both) {
        curId = id
        const curReduce = id === P.linkId ? (P.link ? P.link.reduceAmount || 0 : 0) : (P.info.reduceAmount || 0)
        await Api.setDiscount(id, want, curReduce, true)
      }
    } else if (needWipe) {
      for (const id of both) { curId = id; await Api.setWipe(id, !!wipe) }
    } else if (needWaive) {
      for (const id of both) { curId = id; await Api.waiveMinSpend(id, !!waive) }
    }
    await loadPay().catch(fail)
  } catch (e: any) {
    if (both.length > 1 && curId === P.linkId && P.link) {
      showToast(`联台桌 ${P.link.tableNo || ''} 优惠设置失败：${(e && e.message) || '请检查权限'}，已同步最新账单`, true)
    } else {
      fail(e)
    }
    await loadPay().catch(fail)
  } finally {
    live.busy = false
  }
  await refreshTables().catch(fail)
})

export function isFakePayEnabled(): boolean {
  return !live.on || !!(P.info && P.info.fakePay === true)
}

export const payRid = ridKeeper()
// 收一笔。0.8.0 #14 clearTable 受门店开关 autoClearAfterPay 控制（默认 false 不自动清台）
export async function collect(ch: string, amountYuan: number, payMethodId?: number) {
  const method = METHOD[ch]
  if (!method) throw new Error('这种收款方式后端还在做')
  const autoClear = !!(state as any).autoClearAfterPay
  const amtFen = fen(amountYuan)
  const id = await Api.pay(P.orderId, method, amtFen, autoClear, payRid.get(`pay:${P.orderId}:${method}:${payMethodId || 0}:${amtFen}:${autoClear ? 1 : 0}`), undefined, payMethodId)
  payRid.done()
  if (method !== METHOD.cash && method !== METHOD.custom && isFakePayEnabled()) await Api.fakeConfirm(id, method)
  return id
}
export const linkRid = ridKeeper()
export async function collectFor(orderId: number, ch: string, amountYuan: number, payMethodId?: number) {
  const method = METHOD[ch]
  const autoClear = !!(state as any).autoClearAfterPay
  const amtFen = fen(amountYuan)
  const id = await Api.pay(orderId, method, amtFen, autoClear, linkRid.get(`link:${orderId}:${method}:${payMethodId || 0}:${amtFen}:${autoClear ? 1 : 0}`), undefined, payMethodId)
  linkRid.done()
  if (method !== METHOD.cash && method !== METHOD.custom && isFakePayEnabled()) await Api.fakeConfirm(id, method)
  return id
}
export async function afterMoney(tid: string, label: string, amount: number) {
  const autoClear = !!(state as any).autoClearAfterPay
  const wasQuick = !!P.isQuick
  await loadPay()
  if (P.info.status !== 1 && P.info.remaining === 0 && (autoClear || wasQuick || amount <= 0)) { await Api.settle(P.orderId, autoClear); await loadPay() }
  await refreshTables()
  const still = wasQuick ? null : state.tables.find((x: any) => x.id === tid)
  const wcb = (tmp as any).returnToWorkClearBoard
  const retOrd = !!(tmp as any).returnToOrders
  if (P.info.status === 1 && wasQuick) {
    finishQuickCheckout(`${tid || '直点单'} 结清成功 · ${label} ${fmt(amount)}`)
    return
  }
  if (P.info.status === 1 && retOrd) {
    ;(tmp as any).returnToOrders = null
    ;(tmp as any).returnToWorkClearBoard = null
    closeOverlay()
    ;(state as any).subScreen = 'orders'
    refreshOrders().catch(() => {})
    refreshOrderReportTabs((state as any).orderReportTabsBizDate || undefined).catch(() => {})
    showToast(!autoClear && still && still.status === 'pending_clear'
      ? `${tid} 已付清 ${fmt(amount)} · 客人离开后请手动清台`
      : `${tid} 结清成功 · ${label} ${fmt(amount)}`)
  } else if (P.info.status === 1 && wcb && wcb.mode === 'table' && wcb.tid === tid) {
    ;(tmp as any).returnToWorkClearBoard = null
    closeOverlay()
    state.subScreen = null
    state.tab = 'workbench'
    openOverlay('WorkClearBoardModal', {})
    showToast(`${tid} 已结清 ${fmt(amount)}`)
  } else if (P.info.status === 1 && !autoClear && still && still.status === 'pending_clear') {
    // 1.4.0 #3：关闭自动清台时，验券/结清后维持在桌已付未清红卡态并回到桌台详情，绝不弹 PendingClearSheet
    ;(tmp as any).returnToWorkClearBoard = null
    closeOverlay()
    state.subScreen = null
    state.tab = 'tables'
    ;(state as any).activeTableId = tid
    state.activeSubBillIdx = 0
    state.selectedItemUid = null
    openOverlay('TableDetailSheet', {})
    showToast(amount > 0 ? `${tid} 已付清 ${fmt(amount)} · 未自动清台，客人离开后请手动清台` : `${tid} 已结清 · 未自动清台，客人离开后请手动清台`)
  } else if (P.info.status === 1 && still && still.status !== 'pending_clear' && still.status !== 'empty' && still.subBills.length) {
    // 搭台：结清的是其中一张子单，别的还在座，回桌台详情接着看（不清整桌）
    ;(tmp as any).returnToWorkClearBoard = null
    closeOverlay()
    state.subScreen = null
    ;(state as any).activeTableId = tid; state.activeSubBillIdx = 0; state.selectedItemUid = null
    openOverlay('TableDetailSheet', {})
    showToast(`${tid} 拼台账单已结清 · ${label} ${fmt(amount)}（其余拼台继续在座）`)
  } else if (P.info.status === 1) {
    ;(tmp as any).returnToWorkClearBoard = null
    closeOverlay()
    state.subScreen = null
    state.tab = 'tables'
    showToast(`${tid} 结清成功 · ${label} ${fmt(amount)}`)
  } else {
    closeOverlay()
    showToast(`已落库实收 ${label} ${fmt(amount)}`)
  }
}
// ---------- 订单页 ----------
export const CH: Record<number, string> = { 1: 'wx', 2: 'ali', 3: 'cash', 4: 'group', 5: 'member', 6: 'credit', 90: 'custom' }

function mapClosedOrders(list: any[], fallbackBizDate = '') {
  return (list || []).filter((r) => r.kind === 'settle' && !r.reopened).map((r) => {
    const ms = [...(r.methods || [])]
    const voided = r.voidedCredit || 0
    const reversed = Boolean((r as any).fullReversed) || (r.payAmount > 0 && (r.refundAmount + voided) >= r.payAmount)
    const credit = r.credit || 0
    if (credit || voided) ms.push(6)
    const forfeit = r.reserveKind === 2
    const mNames = Array.isArray(r.methodNames) ? r.methodNames.filter(Boolean) : []
    const hasVoucher = (r.voucherOff || 0) > 0 || mNames.includes('代金券')
    const realMethodNames = mNames.filter((n: any) => n !== '代金券')
    const payLabel = (() => {
      if (hasVoucher && mNames.length > 0) return mNames.join('+')
      if (hasVoucher) return '代金券'
      if (realMethodNames.length > 1 || ms.length > 1) return '混合支付'
      if (ms[0] === 6) return '签单'
      return realMethodNames[0] || LABEL[ms[0]] || '未收款'
    })()
    const channel = (realMethodNames.length > 1 || ms.length > 1)
      ? 'mix'
      : (ms.length === 0 && hasVoucher)
        ? 'voucher'
        : (CH[ms[0]] || '')
    const realPayLabel = realMethodNames[0] || LABEL[ms[0]] || ''
    return {
      id: 's' + r.settleId,
      _orderId: r.id,
      _tableId: r.tableId || 0,
      orderNo: (r as any).orderNo || '',
      orderNo5: String((r as any).orderNo || r.id || '').replace(/\D/g, '').slice(-5).padStart(5, '0'),
      table: r.tableNo,
      parentTable: String(r.tableNo || '').replace(/-(拼|复)\d+$/, ''),
      cleared: r.cleared !== false,
      time: hhmm(r.closedAt),
      openedAt: r.openedAt || r.closedAt || 0,
      openedTime: hhmm(r.openedAt || r.closedAt),
      staff: r.openedByName || '',
      marketing: r.staffName || '',
      tag: credit ? (r.creditRepaid ? '签单已回' : '签单') : voided ? '签单已作废' : forfeit ? '没收定金' : '',
      reversed,
      _got: reversed ? 0 : yuan(r.amount - credit),
      total: yuan(reversed ? r.payAmount : r.amount),
      pay: payLabel,
      realPayLabel,
      channel,
      methods: ms,
      amountMasked: !!(r as any).amountMasked,
      voucherOff: yuan(r.voucherOff || 0),
      payDetails: Array.isArray(r.payDetails) ? r.payDetails : [],
      canReopenTable: !!r.canReopenTable,
      reopenBlockReason: r.reopenBlockReason || '',
      canRefundAll: r.canRefundAll !== false,
      refundBlockReason: r.refundBlockReason || '',
      canEditAttribution: !!r.canEditAttribution,
      bizDate: r.bizDate || fallbackBizDate || '',
      isCurrentBizDay: r.isCurrentBizDay !== false,
      staffId: r.staffId != null ? Number(r.staffId) : null,
      openedBy: r.openedBy != null ? Number(r.openedBy) : null,
      hasActiveWine: !!r.hasActiveWine,
      methodBreakdown: Array.isArray(r.methodBreakdown)
        ? r.methodBreakdown.map((b: any) => ({
            ...b,
            paidYuan: yuan(b.paidAmount || 0),
            refundedYuan: yuan(b.refundedAmount || 0),
            refundableYuan: yuan(b.refundableAmount || 0),
          }))
        : [],
      lines: forfeit
        ? [{ name: '预订爽约 · 没收定金', qty: 1, price: yuan(r.payAmount), recipeText: '', unitName: '笔', skuName: '', isCombo: false, isGroupPkg: false }]
        : (r.lines || []).filter((l: any) => l.quantity > 0).map((l: any) => ({
            name: l.name,
            qty: l.quantity,
            price: yuan(l.amount) / l.quantity,
            recipeText: l.recipeText || '',
            unitName: l.unitName || '',
            skuName: l.skuName || '',
            isCombo: !!l.isCombo,
            isGroupPkg: !!l.isGroupPkg,
          })),
      // 明细加起来跟实结金额差多少：多出来的是优惠和抹零，少的是低消补差（订单详情里各补一行，让明细之和等于实结）
      _gap: forfeit ? 0 : yuan((r.lines || []).filter((l: any) => l.quantity > 0).reduce((s: number, l: any) => s + l.amount, 0) - r.payAmount),
      _refunded: reversed ? 0 : yuan(r.refundAmount || 0),
      // 0.9.3 #13 订单列表直接带回来的充值、赠送（老后端没有就是空，点开详情时再按单取一遍）
      _topups: Array.isArray((r as any).topups) ? (r as any).topups.map(topupRowOf) : null,
      _gifts: Array.isArray((r as any).gifts) ? (r as any).gifts.map(giftRowOf) : null,
    }
  })
}

function mapReportItem(r: Api.ReportOrderItem, fallbackBizDate = '') {
  const isPending = r.tab === 'pending'
  const ms = Array.isArray(r.methods) ? [...r.methods] : []
  if ((r.creditUnpaid || r.creditRepaid || (r.creditAmount || 0) > 0 || (r.voidedCredit || 0) > 0) && !ms.includes(6)) {
    ms.push(6)
  }
  const mNames = Array.isArray(r.methodNames) ? r.methodNames.filter(Boolean) : []
  const hasVoucher = (r.voucherOff || 0) > 0 || mNames.includes('代金券')
  const realNames = mNames.filter((n: any) => n !== '代金券')
  const payLabel = (() => {
    if (isPending) return '待收款'
    if (r.creditUnpaid) return r.paySummary || '挂账'
    if (r.paySummary) return r.paySummary
    if (hasVoucher && mNames.length > 0) return mNames.join('+')
    if (hasVoucher) return '代金券'
    if (realNames.length > 1 || ms.length > 1) return '混合支付'
    if (ms[0] === 6) return '挂账'
    return realNames[0] || LABEL[ms[0]] || '已收'
  })()
  const channel = isPending
    ? 'unpaid'
    : (realNames.length > 1 || ms.length > 1)
      ? 'mix'
      : (ms.length === 0 && hasVoucher)
        ? 'voucher'
        : (CH[ms[0]] || '')
  const lines = Array.isArray(r.lines)
    ? r.lines.filter((l) => (l.quantity || 0) > 0).map((l) => ({
        name: l.name,
        qty: l.quantity,
        price: l.quantity > 0 ? yuan(l.amount) / l.quantity : yuan(l.amount),
        recipeText: l.recipeText || '',
        unitName: l.unitName || '',
        skuName: l.skuName || '',
        isCombo: !!l.isCombo,
        isGroupPkg: !!l.isGroupPkg,
      }))
    : []
  const rawLineSumFen = (r.lines || []).filter((l) => (l.quantity || 0) > 0).reduce((s, l) => s + (l.amount || 0), 0)
  const isForfeit = r.reserveKind === 2
  const amountMasked = !!r.amountMasked
  return {
    id: r.rowKey,
    tab: r.tab,
    isUnpaid: isPending,
    _orderId: r.orderId,
    _batchId: r.batchId || null,
    _batchNo: r.batchNo || null,
    _settleId: r.settleId || null,
    _tableId: r.tableId || 0,
    _isQuick: !!r.quickOrder,
    _amountMasked: amountMasked,
    amountMasked,
    cleared: !!r.cleared,
    onTable: !!r.onTable,
    orderStatus: r.orderStatus != null ? Number(r.orderStatus) : 0,
    orderNo5: r.orderNo5 || String(r.orderId || '').replace(/\D/g, '').slice(-5).padStart(5, '0'),
    table: r.tableNo,
    parentTable: String(r.tableNo || '').replace(/-(拼|复)\d+$/, ''),
    bizDate: r.bizDate || fallbackBizDate || '',
    isCurrentBizDay: r.isCurrentBizDay !== false,
    openedAt: r.openedAt || r.paidAt || 0,
    openedTime: hhmm(r.openedAt || r.paidAt || 0),
    time: hhmm(r.paidAt || r.openedAt || 0),
    staffId: r.staffId != null ? Number(r.staffId) : null,
    marketing: r.staffName || '',
    openedBy: r.orderedBy != null ? Number(r.orderedBy) : null,
    staff: r.selfOrder ? '客人扫码' : (r.orderedByName || ''),
    selfOrder: !!r.selfOrder,
    itemCount: Number(r.itemCount || lines.length || 0),
    total: yuan(r.amount || 0),
    paidAmount: yuan(r.paidAmount || 0),
    revenueAmount: yuan(r.revenueAmount != null ? r.revenueAmount : (r.paidAmount || 0)),
    unpaidAmount: yuan(r.unpaidAmount || 0),
    _refunded: r.reversed ? 0 : yuan(r.refundAmount || 0),
    creditAmount: yuan(r.creditAmount || 0),
    creditUnpaid: !!r.creditUnpaid,
    creditRepaid: !!r.creditRepaid,
    countedInRevenue: r.countedInRevenue !== false,
    voucherOff: yuan(r.voucherOff || 0),
    reversed: !!r.reversed,
    prepayPending: !!r.prepayPending,
    cashCall: !!r.cashCall,
    pendingVoidCount: Number(r.pendingVoidCount || 0),
    tag: r.tag || (r.creditUnpaid ? '挂账' : (r.creditRepaid ? '挂账已回' : '')),
    pay: payLabel,
    realPayLabel: realNames[0] || LABEL[ms[0]] || '',
    channel,
    methods: ms,
    methodNames: mNames,
    payDetails: Array.isArray(r.payDetails) ? r.payDetails : [],
    wholeOrderPay: !!r.wholeOrderPay,
    canEditAttribution: r.canEditAttribution != null ? !!r.canEditAttribution : undefined,
    orderBatchCount: Number(r.orderBatchCount || 1),
    lines,
    // L3 Helium P1-3 / Carbon P0-2：_gap 基于退前实结额（amount + refundAmount），严禁将部分退款重复计为优惠/抹零
    _gap: (isForfeit || amountMasked || isPending) ? 0 : yuan(rawLineSumFen - ((r.amount || 0) + (r.reversed ? 0 : (r.refundAmount || 0)))),
    // L3 Helium P0-2：_got 严格取扣除挂账与代金券后的实收净额 revenueAmount/paidAmount
    _got: (r.reversed || isPending || r.creditUnpaid) ? 0 : yuan(r.revenueAmount != null ? r.revenueAmount : (r.paidAmount != null ? r.paidAmount : Math.max(0, (r.amount || 0) - (r.creditAmount || 0)))),
  }
}

export function findClosedOrderById(oid: string): any {
  const cur = (state.orders || []).find((x: any) => x.id === oid)
  if (cur) return cur
  const hist = (((state as any).histOrders || []) as any[]).find((x: any) => x.id === oid)
  if (hist) return hist
  const tabs: any = (state as any).orderReportTabs
  if (tabs) {
    const cl = (tabs.clearedOrders || []).find((x: any) => x.id === oid)
    if (cl) return cl
    const pd = (tabs.paidItems || []).find((x: any) => x.id === oid)
    if (pd) return pd
  }
  return null
}

let ordersSeq = 0
/** 1.6.0 L3 Carbon P1-3：当前营业日实时已结单恒定写入 state.orders，严禁被订单页历史查询污染工作台与桌台翻台详情 */
export async function refreshOrders() {
  const seq = ++ordersSeq
  const gen = sessionGen()
  const list = await Api.getClosedOrders(undefined)
  if (seq !== ordersSeq || gen !== sessionGen() || !live.on) return
  state.orders = mapClosedOrders(list, '')
}

let reportTabsSeq = 0
/** v1.7.0 #2：订单报表三栏独立拉取（订单待收 / 订单已收 / 已清台），不污染 state.orders */
export async function refreshOrderReportTabs(date?: string) {
  const clean = String(date || '').trim()
  const seq = ++reportTabsSeq
  const gen = sessionGen()
  ;(state as any).orderReportTabsBizDate = clean
  ;(state as any).orderReportTabsLoading = true
  try {
    const res = await Api.getOrderReportTabs(clean || undefined)
    if (seq !== reportTabsSeq || gen !== sessionGen() || !live.on) return
    const biz = (res && res.bizDate) || clean || ''
    ;(state as any).orderReportTabs = {
      bizDate: biz,
      currentBizDate: (res && res.currentBizDate) || '',
      isCurrentBizDay: !!(res && res.isCurrentBizDay),
      pendingItems: ((res && res.pendingItems) || []).map((r) => mapReportItem(r, biz)),
      paidItems: ((res && res.paidItems) || []).map((r) => mapReportItem(r, biz)),
      clearedOrders: mapClosedOrders((res && res.clearedOrders) || [], biz),
    }
  } finally {
    if (seq === reportTabsSeq) {
      ;(state as any).orderReportTabsLoading = false
    }
  }
}

let histOrdersSeq = 0
/** 1.6.0 L3 Carbon P1-3 / Helium P2-5：历史营业日查询独立写入 state.histOrders，带异步乱序序号保护与 loading 态 */
export async function refreshOrdersForDate(date: string) {
  const clean = String(date || '').trim()
  if (!clean) {
    ;(state as any).histOrdersBizDate = ''
    ;(state as any).histOrders = []
    ;(state as any).histOrdersLoading = false
    return refreshOrders()
  }
  const seq = ++histOrdersSeq
  const gen = sessionGen()
  ;(state as any).histOrdersBizDate = clean
  ;(state as any).histOrdersLoading = true
  try {
    const list = await Api.getClosedOrders(clean)
    if (seq !== histOrdersSeq || gen !== sessionGen() || !live.on) return
    ;(state as any).histOrders = mapClosedOrders(list, clean)
  } finally {
    if (seq === histOrdersSeq) {
      ;(state as any).histOrdersLoading = false
    }
  }
}

// ---------- 0.9.3 #13 订单详情的「消费 / 充值 / 赠送」三栏 ----------
const topupRowOf = (t: any) => ({
  id: t.id || 0, who: [t.cardName || '会员', t.phoneTail || ''].filter(Boolean).join(' · '),
  // 金额只用后端给的：有 amount 用 amount，没有用本金（principal / principalDelta）
  amount: yuan(t.amount != null ? t.amount : t.principal != null ? t.principal : t.principalDelta || 0),
  gift: yuan(t.gift != null ? t.gift : t.giftDelta || 0),
  pay: t.payMethodName || LABEL[t.payMethod] || '', staff: t.staffName || '', time: t.at ? hhmm(t.at) : t.operatedAt ? hhmm(t.operatedAt) : '', undone: !!t.undone,
})
const giftRowOf = (g: any) => ({
  name: g.name || '',
  unitName: g.unitName || '',
  skuName: g.skuName || '',
  isCombo: !!g.isCombo,
  recipeText: g.recipeText || '',
  qty: g.quantity || 1,
  amount: g.amount == null ? null : yuan(g.amount),
  voided: !!g.voided,
  openGift: !!g.openGift,
  memberCoupon: !!g.memberCoupon,
  memberCouponCode: g.memberCouponCode || '',
  reason: g.reason || '',
})
// 单上的赠送（订单列表没带时，从这张单的明细里找：送了几份、退掉的赠品几份）
function giftsOfDetail(d: any) {
  const out: any[] = []
  ;((d && d.batches) || []).forEach((b: any) => {
    const childMap: Record<number, { name: string; specText: string; qty: number }[]> = {}
    ;(b.items || []).forEach((rawIt: any) => {
      if (rawIt.kind !== Api.KIND_IN_SET) return
      const pid = Number(rawIt.parentId || rawIt.parentItemId || 0)
      const q = Math.max(0, (rawIt.quantity || 0) - (rawIt.voidQuantity || 0))
      if (pid <= 0 || q <= 0) return
      if (!childMap[pid]) childMap[pid] = []
      childMap[pid].push({ name: rawIt.productName || '', specText: rawIt.specText || '', qty: q })
    })
    ;(b.items || []).forEach((it: any) => {
      if (it.kind === Api.KIND_IN_SET) return
      const left = (it.quantity || 0) - (it.voidQuantity || 0)
      const gift = Math.min(it.giftQuantity || 0, left)
      const voidGift = Math.min(it.voidQuantity || 0, Number(it.voidGiftQuantity) || 0)
      const rt = String(it.recipeText || '').trim()
      const sc = childMap[it.id] || []
      const baseMeta = {
        batchId: b.id || 0,
        name: it.productName || '',
        unitName: it.unitName || '',
        skuName: it.skuName || '',
        isCombo: !!it.isCombo,
        recipeText: rt,
        setChildren: sc,
        openGift: !!it.openGift,
        memberCoupon: !!it.memberCoupon,
        memberCouponCode: it.memberCouponCode || '',
        orderedBy: b.selfOrder ? '客人扫码' : (b.orderedByName || ''),
      }
      // 每行的原价 = 单价 × 份数（只是这一行写多少，不加总成别的数）；开台例送照桌台详情写 ¥0；后端 giftMasked 时绝不回算明文原价
      const masked = !!(d && d.giftMasked)
      const unitP = Number(it.unitPrice) || 0
      if (gift > 0) out.push({ ...baseMeta, qty: gift, amount: masked ? null : (it.openGift ? 0 : yuan(unitP * gift)), voided: false, reason: it.crossFrom ? '来自 ' + it.crossFrom : '' })
      if (voidGift > 0) out.push({ ...baseMeta, qty: voidGift, amount: masked ? null : (it.openGift ? 0 : yuan(unitP * voidGift)), voided: true, reason: '' })
    })
  })
  return out
}
/**
 * 0.9.5 #1 这张单开台到清台的每一轮下单（翻台历史单"消费"栏按轮列）。每一样拆成要收钱的、送的、退掉的几行；
 * 套餐里的一杯不单列（跟着套餐那一行）。金额是元：要收钱的那行用后端的 amount（单价 × 要收钱的份数），送的写 0，退掉的写原价（界面上灰杠）
 */
export function batchesOfDetail(d: any, orderNo5: string) {
  return ((d && d.batches) || [])
    .filter((b: any) => !b.prepayCanceled)
    .slice()
    .sort((a: any, b: any) => (a.batchNo || 0) - (b.batchNo || 0))
    .map((b: any) => {
      const childMap: Record<number, { name: string; specText: string; qty: number }[]> = {}
      ;(b.items || []).forEach((rawIt: any) => {
        if (rawIt.kind !== Api.KIND_IN_SET) return
        const pid = Number(rawIt.parentId || rawIt.parentItemId || 0)
        const q = Math.max(0, (rawIt.quantity || 0) - (rawIt.voidQuantity || 0))
        if (pid <= 0 || q <= 0) return
        if (!childMap[pid]) childMap[pid] = []
        childMap[pid].push({ name: rawIt.productName || '', specText: rawIt.specText || '', qty: q })
      })
      const items: any[] = []
      ;(b.items || []).forEach((it: any) => {
        if (it.kind === Api.KIND_IN_SET) return
        const left = Math.max(0, (it.quantity || 0) - (it.voidQuantity || 0))
        const gift = Math.min(it.giftQuantity || 0, left)
        const charged = left - gift
        const voidQty = it.voidQuantity || 0
        const couponCodes = it.kind === Api.KIND_SET && Array.isArray(it.couponCodes) ? it.couponCodes : []
        const couponCount = it.kind === Api.KIND_SET ? (it.couponCount || 0) : 0
        const row = {
          name: it.productName || '',
          unitName: it.unitName || '',
          skuName: it.skuName || '',
          isCombo: !!it.isCombo,
          price: yuan(it.unitPrice || 0),
          openGift: !!it.openGift,
          memberCoupon: !!it.memberCoupon,
          isGroupPkg: it.kind === Api.KIND_SET,
          couponCodes,
          couponCount,
          setChildren: childMap[it.id] || [],
        }
        if (charged > 0) items.push({ ...row, qty: charged, amount: yuan(it.amount != null ? it.amount : (it.unitPrice || 0) * charged), gifted: false, voided: false })
        if (gift > 0) items.push({ ...row, qty: gift, price: 0, amount: 0, gifted: true, voided: false })
        if (voidQty > 0) items.push({ ...row, qty: voidQty, amount: yuan((it.unitPrice || 0) * voidQty), gifted: false, voided: true })
      })
      return {
        id: Number(b.id || 0),
        batchNo: b.batchNo || 0,
        time: b.orderedAt ? hhmm(b.orderedAt) : '',
        orderNo5,
        orderedById: b.orderedBy != null ? Number(b.orderedBy) : null,
        orderedBy: b.selfOrder ? '客人扫码' : (b.orderedByName || ''),
        staff: b.selfOrder ? '客人扫码' : (b.orderedByName || ''),
        selfOrder: !!b.selfOrder,
        items,
      }
    })
}
let extraSeq = 0
/**
 * 打开订单详情时取它的充值、赠送两栏。列表里带了就直接用；没带就按单取一遍明细（取不到两栏写"暂无"，消费栏照旧）。
 * 0.9.5 #1 同时带出这张单的营销（staff）和开台到清台的每一轮下单（batches）；没取到时 batches 是空数组，界面退回原来的 lines
 */
export async function loadOrderDetailExtra(oid: string) {
  const o: any = findClosedOrderById(oid)
  if (!o) return
  const seq = ++extraSeq
  const orderNo5 = String(o.orderNo || o._orderId || '').replace(/\D/g, '').slice(-5).padStart(5, '0')
  // 营销名等明细回来再填：订单列表里的 staff 是开台人，不是营销，不能拿来顶
  const box: any = { oid, loading: true, topups: o._topups || [], gifts: o._gifts || [], staff: '', batches: [] }
  ;(state as any).orderExtra = box
  try {
    const d: any = await Api.getOrder(o._orderId)
    if (seq !== extraSeq) return
    ;(state as any).orderExtra = {
      oid, loading: false,
      giftMasked: !!(d && d.giftMasked),
      amountMasked: !!(d && d.amountMasked),
      topupMasked: !!(d && d.topupMasked),
      voucherOff: yuan((d && d.voucherOff) || 0),
      paySummary: (d && d.paySummary) || '',
      payDetails: Array.isArray(d && d.payDetails) ? d.payDetails : [],
      topups: o._topups || (Array.isArray(d && d.topups) ? d.topups.map(topupRowOf) : []),
      // 1.1.2 P2-5：优先从 d.batches 构造完整 gifts（保留 batchId 与 setChildren，杜绝跨批/异选套餐券误合并；已遵守 giftMasked 脱敏）
      gifts: (Array.isArray(d && d.batches) && d.batches.length)
        ? giftsOfDetail(d)
        : (o._gifts || (Array.isArray(d && d.gifts) ? d.gifts.map(giftRowOf) : [])),
      // 没指定营销的单写「自来客」（后端回空），界面不再拿开台人顶
      staff: (d && d.staffName) || '自来客',
      batches: batchesOfDetail(d, orderNo5),
    }
  } catch (e) {
    if (seq !== extraSeq) return
    ;(state as any).orderExtra = { ...box, loading: false }
  }
}

export async function updateOrderAttributionNow(
  oid: string,
  payload: { updateStaff?: boolean; staffId?: number | null; updateOrderedBy?: boolean; orderedBy?: number | null; batchId?: number | null },
): Promise<boolean> {
  const o: any = findClosedOrderById(oid)
  if (!o || !o._orderId || live.busy) return false
  live.busy = true
  try {
    await Api.updateOrderAttribution({ orderId: Number(o._orderId), ...payload })
    const histDate = String((state as any).histOrdersBizDate || '').trim()
    const tabDate = String((state as any).orderReportTabsBizDate || '').trim()
    await Promise.all([
      refreshOrders(),
      histDate ? refreshOrdersForDate(histDate) : Promise.resolve(),
      refreshOrderReportTabs(tabDate || undefined).catch(() => {}),
    ])
    await loadOrderDetailExtra(oid)
    refreshBoard().catch(() => {})
    refreshMore().catch(() => {})
    if (state.role === 'boss') refreshBossBooks().catch(() => {})
    markStale()
    showToast('已更新订单归属，相关业绩已同步重算')
    return true
  } catch (e: any) {
    fail(e)
    return false
  } finally {
    live.busy = false
  }
}

export const methodRid = ridKeeper()
export async function changeOrderChannel(oid: string, newCh: string, newLabel: string, payMethodId?: number, paymentId?: number): Promise<boolean> {
  const o: any = findClosedOrderById(oid)
  if (!o || o.reversed || live.busy) return false
  if (!payMethodId && !paymentId && o.channel === newCh) return false
  live.busy = true
  try {
    const info = await Api.getPayInfo(o._orderId)
    const got = (info.payments || []).filter((p: any) => p && p.status === 1 && p.method !== 4
      && (p.netPositive != null ? !!p.netPositive : ((Number(p.amount) || 0) - (Number(p.refundedAmount) || 0)) > 0))
    let targetPay: any = null
    if (paymentId) {
      targetPay = got.find((p: any) => Number(p.id) === Number(paymentId)) || null
      if (!targetPay) {
        showToast('未找到可修改的那笔收款记录，请刷新重试', true)
        return false
      }
    } else {
      if (got.length !== 1) {
        showToast('该单分了多笔收款，请点选具体那笔支付方式进行更改', true)
        return false
      }
      targetPay = got[0]
    }
    const targetMethod = payMethodId ? (METHOD[newCh] || 90) : METHOD[newCh]
    const sameAlready = targetPay.payMethodId != null
      ? (payMethodId ? Number(targetPay.payMethodId) === Number(payMethodId) : Number(targetPay.method) === Number(targetMethod))
      : Number(targetPay.method) === Number(targetMethod)
    if (sameAlready) return false
    await Api.changePayMethod(targetPay.id, targetMethod, methodRid.get(), payMethodId)
    methodRid.done()
    await refreshOrders()
    await Promise.all([
      loadOrderDetailExtra(oid).catch(() => {}),
      refreshTables().catch(() => {}),
      refreshOrderReportTabs(String((state as any).orderReportTabsBizDate || '').trim() || undefined).catch(() => {}),
    ])
    showToast(`已改为 ${newLabel} · 渠道与现金账同步修正`)
    return true
  } catch (e: any) {
    // 确定性业务拒绝（带非 0 业务码）时清理 requestId，避免切换其他目标时撞 REQUEST_ID_REUSED；网络未知超时保留原 requestId 供重试幂等
    if (e && (e.code === Api.REQUEST_ID_REUSED || (typeof e.code === 'number' && e.code >= 1000))) {
      methodRid.done()
    }
    fail(e)
    return false
  } finally {
    live.busy = false
  }
}

export async function reopenClosedOrderFromDetail(oid: string): Promise<boolean> {
  const o: any = findClosedOrderById(oid)
  if (!o || !o._orderId || live.busy) return false
  if (!live.on) {
    showToast('演示模式暂不支持反结账')
    return false
  }
  live.busy = true
  try {
    const res = await Api.reopenOrderToTable(o._orderId, o._tableId || undefined)
    const tabDate = String((state as any).orderReportTabsBizDate || '').trim()
    await Promise.all([refreshOrders().catch(() => {}), refreshOrderReportTabs(tabDate || undefined).catch(() => {}), refreshTables()])
    ;(tmp as any)._tdReturnState = null
    closeOverlay()
    state.subScreen = null
    state.tab = 'tables'
    const landed = (state.tables || []).find((x: any) =>
      Array.isArray(x.subBills) && x.subBills.some((sb: any) => sb._orderId === o._orderId),
    )
    const landCard = landed ? landed.id : (res && res.tableNo ? res.tableNo : o.table)
    const subIdx = landed && Array.isArray(landed.subBills)
      ? landed.subBills.findIndex((sb: any) => sb._orderId === o._orderId)
      : 0
    ;(state as any).activeTableId = landCard
    state.activeSubBillIdx = subIdx >= 0 ? subIdx : 0
    state.selectedItemUid = null
    openOverlay('TableDetailSheet', {})
    showToast(res && res.spawnedTemp ? `已反结账至临时桌 ${landCard}` : `已反结账至 ${landCard}`)
    return true
  } catch (e) {
    fail(e)
    refreshOrders().catch(() => {})
    return false
  } finally { live.busy = false }
}

export const reverseRid = ridKeeper()
export async function reverseOrderInPlace(oid: string) {
  const o: any = findClosedOrderById(oid)
  if (!o || o.reversed || live.busy) return
  live.busy = true
  try {
    const back = await Api.refundAll(o._orderId, '整单退款', reverseRid.get())
    reverseRid.done()
    markStale()
    const tabDate = String((state as any).orderReportTabsBizDate || '').trim()
    await Promise.all([refreshOrders(), refreshOrderReportTabs(tabDate || undefined).catch(() => {})])
    ;(tmp as any)._tdReturnState = null
    closeOverlay()
    showToast(back > 0 ? `已原位冲回 ${fmt(yuan(back))} · 渠道实收已扣减` : '已原位冲回 · 代金券/签单已释放', true)
  } catch (e: any) {
    if (e && e.code === Api.REQUEST_ID_REUSED) reverseRid.done()
    fail(e)
    refreshOrders().catch(() => {})
    if (state.role === 'boss') refreshBoard().catch(() => {})
  } finally { live.busy = false }
}

// ---------- 挂账（1.4.0 #20/#21 → v1.7.0 #6：支持按单/按批挂账与整单挂账，无论是否开自动清台一律强制 clearTable=false 永不清台） ----------
export async function openCreditSignerModal(due: number) {
  if (checkoutLost()) return leaveLostCheckout()
  const m = calcCheckoutMetrics()
  if (state.checkout.splitMode && !state.checkout.splitSelected.length) {
    return showToast('请先勾选要挂账的酒水', true)
  }
  if (m.groupDue > 0 || (!state.checkout.splitMode && P.info && P.info.setDue > 0)) {
    return showToast('团购套餐不可挂账，请先验团购券', true)
  }
  if (P.link && state.checkout.includeLinked && !state.checkout.splitMode) {
    return showToast('联台合并结账时不能挂账：先点"已合并"取消合并，逐桌挂账', true)
  }
  if (due <= 0) return showToast('这张单没有要挂账的金额', true)
  try {
    const staffList = await Api.getCreditEligibleStaff()
    openOverlay('CreditSignerModal', { due, staffList: staffList || [] })
  } catch (e) {
    fail(e)
  }
}
export const creditRid = ridKeeper()
export async function commitCreditTab(creditStaffUserId: number, signerName: string) {
  if (live.busy) return
  if (checkoutLost()) return leaveLostCheckout()
  if (!creditStaffUserId) return showToast('请选择挂账员工', true)
  const tid = state.activeTableId
  const wasQuick = !!P.isQuick
  const isSplit = !!state.checkout.splitMode
  const targetBid = !wasQuick ? Number((state.checkout as any).targetBatchId || 0) : 0
  let batchIdParam: number | undefined = undefined
  let itemIdsParam: number[] | undefined = undefined
  if (isSplit) {
    const curT: any = wasQuick ? P.quickOrder : state.tables.find((x: any) => x.id === tid)
    const sb = curT && curT.subBills ? curT.subBills[wasQuick ? 0 : state.activeSubBillIdx] : null
    const pickedIds = sb && Array.isArray(sb.items)
      ? sb.items
          .filter((i: any) => (state.checkout.splitSelected as any[]).includes(i.uid) && !i.gifted && !i.paidOnline && !i.isGroupPkg && !i.voided && !i._batchSettled)
          .map((i: any) => Number(i._id))
          .filter((n: number) => n > 0)
      : []
    if (!pickedIds.length) return showToast('请先勾选要挂账的酒水', true)
    itemIdsParam = pickedIds
    if (targetBid > 0) batchIdParam = targetBid
  } else if (!wasQuick) {
    // L3 Carbon R2 P1-1：非分账单批入口（点单->结账付款 / 今日订单->待收单 / 桌台->去结账单批）自动绑定 batchId 走按单挂账，保持 STATUS_OPEN 留桌不触发续点 takeOver 清台
    const m = calcCheckoutMetrics()
    const hasLinked = !!(m && m.linkedT)
    const hasMinDiff = !!(m && Number(m.minDiff || 0) > 0)
    if (!hasLinked && !hasMinDiff) {
      const uniqBids = new Set<number>()
      ;((m && m.activeItems) || []).forEach((i: any) => {
        const bid = Number((i && i._batchId) || 0)
        if (bid > 0) uniqBids.add(bid)
      })
      if (targetBid > 0 && uniqBids.size <= 1) {
        batchIdParam = targetBid
      } else if (uniqBids.size === 1) {
        batchIdParam = [...uniqBids][0]
      }
    }
  }
  const sig = `cr:${P.orderId}:${creditStaffUserId}:${batchIdParam || 0}:${(itemIdsParam || []).join(',')}`
  live.busy = true
  try {
    // v1.7.0 #6：挂账永不自动清台（clearTable 恒定 false）
    await Api.signCredit(P.orderId, creditStaffUserId, signerName, '台面挂账', creditRid.get(sig), false, batchIdParam, itemIdsParam)
    creditRid.done()
    markStale()
    state.checkout.splitMode = false
    state.checkout.splitSelected = []
    ;(state.checkout as any).targetBatchId = null
    ;(state.checkout as any).targetBatchNo5 = ''
    ;(state.checkout as any).targetBatchPrepay = false
    await refreshTables()
    if (wasQuick) {
      finishQuickCheckout(`${tid || '直点单'} 已挂账至 ${signerName} · 不计入今日实收`)
      return
    }
    const retOrd = !!(tmp as any).returnToOrders
    ;(tmp as any).returnToWorkClearBoard = null
    ;(tmp as any).returnToOrders = null
    closeOverlay()
    if (retOrd) {
      ;(state as any).subScreen = 'orders'
      refreshOrders().catch(() => {})
      refreshOrderReportTabs((state as any).orderReportTabsBizDate || undefined).catch(() => {})
    } else {
      state.subScreen = null
      state.tab = 'tables'
      ;(state as any).activeTableId = tid
      state.selectedItemUid = null
      openOverlay('TableDetailSheet', {})
    }
    showToast(`${tid} 已挂账至 ${signerName}（留桌不清台）· 不计入今日实收`)
  } catch (e: any) {
    if (e && (e.code === Api.REQUEST_ID_REUSED || (typeof e.code === 'number' && e.code >= 1000))) {
      creditRid.done()
    }
    fail(e)
    syncCheckoutAfterFail()
  } finally { live.busy = false }
}
export const repayRid = ridKeeper()
export async function settleCreditTab(cid: string) {
  const c: any = state.creditTabs.find((x: any) => x.id === cid)
  if (!c || c.settled || live.busy) return
  live.busy = true
  try {
    // 回款用什么收的：优先使用独立支付方式选择（支持自定义方式），兜底旧 wx/ali/cash
    const opt: any = (state as any).creditRepayOpt
    const how = ['wx', 'ali', 'cash'].includes((state as any).creditRepayCh) ? (state as any).creditRepayCh : 'wx'
    const targetMethod = opt && opt.legacyMethod ? Number(opt.legacyMethod) : (METHOD as any)[how]
    const targetPmId = opt && opt.id ? Number(opt.id) : undefined
    const targetLabel = (opt && opt.name) || (how === 'cash' ? '现金' : how === 'ali' ? '支付宝' : '微信')
    await Api.repayCredit(c._id, targetMethod, repayRid.get(), targetPmId)
    repayRid.done()
    markStale()
    await Promise.all([refreshCredit(), refreshBoard()])
    showToast(`${c.signer} 签单 ${fmt(c.amt)} 已登记回款（${targetLabel}）· 待审核`)
  } catch (e: any) { if (e && e.code === Api.REQUEST_ID_REUSED) repayRid.done(); fail(e) } finally { live.busy = false }
}


// ---------- 团购券 ----------
// 系统只是把这张券记下来（记成这份套餐收到了券），不会去美团、抖音核销：提示里照实写"记得去平台后台核销"
export const couponRid = ridKeeper()
export async function verifyGroupVouchersNow() {
  if (live.busy || !P.info) return
  if (checkoutLost()) return leaveLostCheckout()
  const todo = (P.info.sets || []).filter((x: any) => x.couponCount < x.liveQty)
  if (!todo.length) return
  const tid = state.activeTableId
  const wasQuick = !!P.isQuick
  const sum = yuan(P.info.setDue)
  live.busy = true
  try {
    const autoClear = !!(state as any).autoClearAfterPay
    for (const x of todo) {
      await Api.payGroupon({ orderId: P.orderId, type: 1, itemId: x.itemId, count: x.liveQty - x.couponCount, clearTable: autoClear, requestId: couponRid.get() } as any)
      couponRid.done()
    }
    await loadPay()
    await refreshTables()
    if (P.info.status === 1 && wasQuick) {
      finishQuickCheckout(`${tid || '直点单'} 结清成功 · 团购券 ${fmt(sum)}`)
      return
    }
    const wcb = (tmp as any).returnToWorkClearBoard
    const retOrd = !!(tmp as any).returnToOrders
    if (P.info.status === 1 && retOrd) {
      ;(tmp as any).returnToOrders = null
      ;(tmp as any).returnToWorkClearBoard = null
      closeOverlay()
      ;(state as any).subScreen = 'orders'
      refreshOrders().catch(() => {})
      refreshOrderReportTabs((state as any).orderReportTabsBizDate || undefined).catch(() => {})
      showToast(`${tid} 结清成功 · 团购券 ${fmt(sum)}`)
    } else if (P.info.status === 1 && wcb && wcb.mode === 'table' && wcb.tid === tid) {
      ;(tmp as any).returnToWorkClearBoard = null
      closeOverlay()
      state.subScreen = null
      state.tab = 'workbench'
      openOverlay('WorkClearBoardModal', {})
      showToast(`${tid} 结清成功 · 团购券 ${fmt(sum)}`)
    } else if (P.info.status === 1 && !autoClear) {
      ;(tmp as any).returnToWorkClearBoard = null
      closeOverlay()
      state.subScreen = null
      state.tab = 'tables'
      const still = state.tables.find((x: any) => x.id === tid)
      if (still && still.status === 'pending_clear') {
        ;(state as any).activeTableId = tid
        state.activeSubBillIdx = 0
        state.selectedItemUid = null
        openOverlay('TableDetailSheet', {})
        showToast(`${tid} 团购券已核销 ${fmt(sum)} · 未自动清台，客人离开后请手动清台`)
      } else {
        showToast(`${tid} 结清成功 · 团购券 ${fmt(sum)}`)
      }
    } else if (P.info.status === 1) {
      ;(tmp as any).returnToWorkClearBoard = null
      closeOverlay()
      state.subScreen = null
      state.tab = 'tables'
      showToast(`${tid} 结清成功 · 团购券 ${fmt(sum)}`)
    }
    else showToast(`已记团购券 ${fmt(sum)} · 记得去平台后台核销`)
  } catch (e: any) { if (e && e.code === Api.REQUEST_ID_REUSED) couponRid.done(); fail(e); syncCheckoutAfterFail() } finally { live.busy = false }
}

onLeaveLive(() => {
  ;(state as any).ordersBizDate = ''
  ;(state as any).histOrdersBizDate = ''
  ;(state as any).histOrders = []
  ;(state as any).histOrdersLoading = false
  ;(state as any).orderReportTabsBizDate = ''
  ;(state as any).orderReportTabsLoading = false
  ;(state as any).orderReportTabs = { bizDate: '', currentBizDate: '', isCurrentBizDay: true, pendingItems: [], paidItems: [], clearedOrders: [] }
  ;(state as any).tableStoreItems = null
  ;(state as any).storeWineScope = 'table'
})
