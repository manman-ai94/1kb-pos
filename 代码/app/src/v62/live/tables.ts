// 【v62 真数据层 · 桌台】取桌台、酒单、员工和在桌的单、开台清台、呼吧台收现和亮码、搭台、叫起催单、对一样酒做的事、预订锁台、熟客小抄、顶部实时任务。
import * as Api from '@/api/bar'
import { me, sessionGen } from '@/utils/session'
import { playNewOrderChime } from '@/utils/devicePrefs'
import { ridKeeper } from '@/utils/rid'
import { state, ui, tmp, fmt, showToast, closeOverlay, openOverlay, activeSubBill } from '../core'
import { K, METHOD, fail, fen, hhmm, live, md, notYet, ord, quickCheckoutHooks, yuan } from './shared'
import { refreshBoard, loadTeamRank } from './board'
import { refreshLockers } from './wake'

const REMARK_KEY = 'bar:orderRemarks:v1'
function loadOrderRemarks(): Record<string, string> {
  try {
    const raw = typeof uni !== 'undefined' && typeof uni.getStorageSync === 'function' ? uni.getStorageSync(REMARK_KEY) : (typeof localStorage !== 'undefined' ? localStorage.getItem(REMARK_KEY) : '')
    const obj = typeof raw === 'string' && raw ? JSON.parse(raw) : (raw && typeof raw === 'object' ? raw : {})
    return obj && typeof obj === 'object' ? obj : {}
  } catch (e) { return {} }
}
function saveOrderRemark(orderId: number, text: string) {
  if (!orderId) return
  try {
    const map = loadOrderRemarks()
    // P1-11：清空备注时同步删除本地缓存，避免刷新后旧备注复活
    if (!text) {
      delete map[String(orderId)]
    } else {
      map[String(orderId)] = text
    }
    const keys = Object.keys(map)
    if (keys.length > 120) keys.slice(0, keys.length - 120).forEach((k) => { delete map[k] })
    const s = JSON.stringify(map)
    if (typeof uni !== 'undefined' && typeof uni.setStorageSync === 'function') uni.setStorageSync(REMARK_KEY, s)
    else if (typeof localStorage !== 'undefined') localStorage.setItem(REMARK_KEY, s)
  } catch (e) {}
}

// ---------- 取数 ----------
export const PLATFORM: Record<number, string> = { 1: '美团', 2: '抖音' }
export async function refreshStaff() {
  const gen = sessionGen()
  const [list, promoters] = await Promise.all([
    Api.getStaffOptions(),
    Api.getPromoterOptions().catch(() => null),
  ])
  if (gen !== sessionGen() || !live.on) return
  K.staffByName = {}
  list.forEach((x) => { K.staffByName[x.name] = x.id })
  state.staffList = list.map((x) => x.name)
  ;(state as any).staffOptions = list.map((x: any, idx: number) => ({
    id: x.id,
    name: x.name,
    code: x.code ? String(x.code) : String(idx + 1).padStart(3, '0'),
  }))
  ;(state as any).promoterOptions = Array.isArray(promoters)
    ? promoters.map((x: any) => ({ id: Number(x.id), name: String(x.name || '') }))
    : (state as any).staffOptions
}
function mdhms(ms?: number | null): string {
  if (!ms) return ''
  const d = new Date(ms)
  const p = (n: number) => String(n).padStart(2, '0')
  return `${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}:${p(d.getSeconds())}`
}

export function itemsOf(detail: any) {
  const out: any[] = []
  for (const b of detail.batches || []) {
    if ((b as any).prepayCanceled) continue // 0.9.6 #4 已手动/超时取消的未结批次不占桌台账单
    const bTime = b.orderedAt ? mdhms(b.orderedAt) : ''
    const bSrc = b.selfOrder ? '扫码 · 点单' : (b.orderedByName ? b.orderedByName + ' / APP · 点单' : 'APP · 点单')
    // #11 预先收集每个团购套餐（KIND_SET）与店内商品套餐（isCombo）内含的酒水子项（KIND_IN_SET），供勾选套餐存酒时拆出具体酒水
    const setChildMap: Record<number, { productId: number; skuId?: number; name: string; specText: string; qty: number; unitRatio: number }[]> = {}
    for (const rawIt of b.items || []) {
      if (rawIt.kind !== Api.KIND_IN_SET) continue
      const pid = Number((rawIt as any).parentId || (rawIt as any).parentItemId || 0)
      const q = Math.max(0, (rawIt.quantity || 0) - (rawIt.voidQuantity || 0))
      if (pid <= 0 || q <= 0 || !rawIt.productId) continue
      if (!setChildMap[pid]) setChildMap[pid] = []
      setChildMap[pid].push({
        productId: Number(rawIt.productId),
        skuId: (rawIt as any).skuId ? Number((rawIt as any).skuId) : undefined,
        name: rawIt.productName || '',
        specText: rawIt.specText || '',
        qty: q,
        unitRatio: Math.max(1, Number((rawIt as any).unitRatio) || 1),
      })
    }
    for (const it of b.items || []) {
      if (it.kind === Api.KIND_IN_SET) continue // 套餐里的一杯：金额 0、只管出品，账单上跟着套餐那一行走
      const left = it.quantity - it.voidQuantity
      const gift = Math.min(it.giftQuantity || 0, left)
      const charged = left - gift
      const isSet = it.kind === Api.KIND_SET
      const setPaid = isSet && (it.couponCount || 0) >= left && left > 0
      const pendingReq = it.pendingVoidRequestId
        ? {
            pendingVoid: true,
            pendingVoidQty: it.pendingVoidQty || 1,
            pendingVoidRequestId: it.pendingVoidRequestId,
            pendingVoidReason: it.pendingVoidReason || '',
            pendingVoidPart: it.pendingVoidPart || 'charged',
            pendingVoidByName: it.pendingVoidByName || '',
            pendingReqType: (it as any).pendingReqType || 1,
            pendingSwapProductName: (it as any).pendingSwapProductName || '',
            pendingSwapQty: (it as any).pendingSwapQty || 1,
            pendingSwapDiffAmount: (it as any).pendingSwapDiffAmount != null ? yuan((it as any).pendingSwapDiffAmount) : 0,
          }
        : {}
      const pendingIsGift = !!(it.pendingVoidRequestId && it.pendingVoidPart === 'gift')
      const swapDiffPending = !!(it as any).swapDiffPending
      const swapDiffAmount = (it as any).swapDiffAmount != null ? yuan((it as any).swapDiffAmount) : 0
      const prepayPending = !!(b as any).prepayPending
      const couponCodes: string[] = isSet && Array.isArray((it as any).couponCodes) ? (it as any).couponCodes : []
      const recipeSnapsArr: any[] = Array.isArray((it as any).recipeSnaps) ? (it as any).recipeSnaps : []
      const recipeText = String((it as any).recipeText || '').trim()
        || recipeSnapsArr.map((rs: any) => {
          const nm = String(rs && rs.optionName || '').trim()
          if (!nm) return ''
          const ex = Number(rs && rs.extraPrice || 0)
          return ex > 0 ? `${nm} +¥${yuan(ex)}` : nm
        }).filter(Boolean).join(' · ')
      const base = {
        name: it.productName,
        recipeText,
        spec: isSet
          ? (PLATFORM[it.grouponPlatform] || '团购') + '券核销' + (setPaid ? ' · 券已核' : '')
          : [
              it.specText || '',
              (it as any).promoterName ? `促销·${(it as any).promoterName}` : '',
              b.selfOrder ? '客人扫码' : '',
              swapDiffPending ? (swapDiffAmount > 0 ? `待补差 ${fmt(swapDiffAmount)}` : '换品·待补差') : (prepayPending ? '未结·未出票' : (it.held ? '待喊出品' : '')),
            ].filter(Boolean).join(' · '),
        _specText: it.specText || '',
        state: it.held ? 'held' : 'served',
        paidOnline: !!it.paidMark || setPaid,
        swapDiffPending,
        swapDiffAmount,
        swapRequestId: (it as any).swapRequestId || null,
        _unpaidOrder: prepayPending,
        _prepayPending: prepayPending,
        _prepayExpireAt: (b as any).prepayExpireAt || null,
        _couponCodes: couponCodes,
        _couponCount: isSet ? (it.couponCount || 0) : 0,
        _gid: isSet ? (it.grouponId || null) : null,
        _gPlatform: isSet ? (it.grouponPlatform || 0) : 0,
        _payMethod: (it as any).paidMethod || '',
        _batchPaidAmt: (b as any).paidAmount != null ? yuan((b as any).paidAmount) : null,
        _batchUnpaidAmt: (b as any).unpaidAmount != null ? yuan((b as any).unpaidAmount) : null,
        _batchPaidMethod: (b as any).paidMethodSummary || '',
        _batchPayDetails: Array.isArray((b as any).payDetails) ? (b as any).payDetails : [],
        _batchWholeOrderPay: !!(b as any).wholeOrderPay,
        _batchSettled: !!(b as any).settledMark,
        _batchHasChangeableOffline: !!(b as any).hasChangeableOffline,
        _batchChangeablePaymentIds: Array.isArray((b as any).changeablePaymentIds) ? (b as any).changeablePaymentIds : [],
        _batchCreditTabId: (b as any).creditTabId != null ? Number((b as any).creditTabId) : null,
        _batchCreditTabStatus: (b as any).creditTabStatus != null ? Number((b as any).creditTabStatus) : null,
        _batchCreditStaffName: (b as any).creditStaffName || '',
        _batchCreditTabAmount: (b as any).creditTabAmount != null ? yuan((b as any).creditTabAmount) : null,
        _batchCreditRepaid: !!(b as any).creditRepaid,
        memberCoupon: !!(it as any).memberCoupon,
        memberCouponCode: (it as any).memberCouponCode || '',
        _mergedFrom: (b as any).mergedFromTable || '',
        isBottle: isBottleProduct(it.productId, (it as any).skuId),
        isGroupPkg: it.kind === Api.KIND_SET,
        _setChildren: (isSet || !!(it as any).isCombo) ? (setChildMap[it.id] || []) : undefined,
        rushed: !!it.rushedAt,
        _id: it.id,
        _pid: it.productId,
        _promoterId: (it as any).promoterId ? Number((it as any).promoterId) : undefined,
        _skuId: (it as any).skuId || undefined,
        _skuName: (it as any).skuName || '',
        _unitName: (it as any).unitName || '',
        _unitRatio: Math.max(1, Number((it as any).unitRatio) || 1),
        isCombo: !!(it as any).isCombo,
        _comboSnapshot: (it as any).comboSnapshot || '',
        _memberPayPolicy: Number((it as any).memberPayPolicy || 0),
        _unitPriceFen: Math.max(0, Math.round(Number(it.unitPrice) || 0)),
        _countOrderPerf: (it as any).countOrderPerf !== false,
        _promoOff: Number((it as any).promoOff || 0),
        _memberPriceOff: Number((it as any).memberPriceOff || 0),
        _recipeOptionIds: Array.isArray((it as any).recipeSnaps)
          ? (it as any).recipeSnaps.map((rs: any) => Number(rs.optionId)).filter((n: number) => n > 0)
          : [],
        _batchId: b.id,
        _batch: b.batchNo,
        _batchTime: bTime,
        _batchSrc: bSrc,
        _batchOrderedBy: b.selfOrder ? '客人扫码' : (b.orderedByName || ''),
        _batchOrderedById: b.selfOrder ? null : (b.orderedBy || null),
        _selfOrder: !!b.selfOrder,
      }
      if (it.crossFrom) {
        if (left > 0) out.push({ ...base, uid: 'i' + it.id, qty: left, price: 0, gifted: true, paidOnline: false, isCrossGift: true, giftPaidAmt: yuan(it.unitPrice * left), spec: `来自 ${it.crossFrom}：“${it.crossNote || ''}”` })
        continue
      }
      // P0-2：按 pendingVoidPart 精准将「审」挂在申请的那一行（正价行 or 赠送行），绝不两行同时挂审
      if (charged > 0) out.push({ ...base, ...(pendingIsGift ? {} : pendingReq), uid: 'i' + it.id, qty: charged, price: yuan(it.unitPrice), gifted: false })
      // 开台例送那一行（0.6.7）：带上记号，界面上写"例送"，并且不把它当成"这桌点过东西"
      if (gift > 0) out.push({ ...base, ...(pendingIsGift || charged <= 0 ? pendingReq : {}), uid: 'g' + it.id, qty: gift, price: 0, gifted: true, openGift: !!it.openGift, _giftVal: it.openGift ? 0 : yuan(it.unitPrice * gift) })
      // 0.7.2 #5 & 0.9.0 #2 退品后商品保留原位并标「退」；赠品退品留在「赠送」页签灰杠，正价退品留在「消费」页签灰杠
      const totalVoid = it.voidQuantity || 0
      const voidGift = Math.min(totalVoid, Number((it as any).voidGiftQuantity) || 0)
      const voidCharged = Math.max(0, totalVoid - voidGift)
      if (voidGift > 0) {
        out.push({ ...base, uid: 'vg' + it.id, qty: voidGift, price: 0, gifted: true, openGift: !!it.openGift, _giftVal: 0, _origGiftVal: yuan(it.unitPrice * voidGift), paidOnline: false, voided: true, pendingVoid: false, pendingVoidRequestId: null })
      }
      if (voidCharged > 0) {
        // 1.0.10 昨日-26（3-2A）：未结单换品后原商品标记「已换品隐藏」，前端不显示旧灰行直接更换（后端审计留痕完整保留）
        const hiddenBySwap = charged <= 0 && String((it as any).specText || '') === '已换品隐藏'
        if (!hiddenBySwap) {
          const isUnprintedVoid = !b.made && !b.backfill
          out.push({ ...base, uid: 'v' + it.id, qty: voidCharged, price: yuan(it.unitPrice), gifted: false, paidOnline: false, voided: true, _isUnprintedVoid: isUnprintedVoid, pendingVoid: false, pendingVoidRequestId: null })
        }
      }
    }
  }
  return out.reverse() // 原型里新点的排在上面
}
// 按品分账、客人扫码自付、邻桌送的酒，钱是跟着那几行酒收的（那几行标着"已付"）：不算"分开收"收的那部分。
// 原型里"本单已分开收款 ¥X"只说先收一部分的钱，所以从已收里把这些行的钱拿掉
export const markedPaid = (detail: any) => {
  let sum = 0
  for (const b of (detail && detail.batches) || []) for (const it of b.items || []) {
    if (it.paidMark) sum += Math.max(0, it.unitPrice * Math.max(0, it.quantity - it.voidQuantity - (it.giftQuantity || 0)) - (it.promoOff || 0) - (it.memberPriceOff || 0))
    // 团购套餐收了券的那几份也一样：钱是跟着套餐那一行收的（一张券抵一份），不算分开收（Gemini 第二轮复验查出来的：不扣的话收完券结账页会多出一行"本单已分开实收"）
    else if (it.kind === Api.KIND_SET && (it.couponCount || 0) > 0) sum += it.unitPrice * it.couponCount
  }
  return sum
}
// 开台顺手取的存酒：在这张单的桌上饮用中的，桌台详情里多一行 ¥0 的"取存酒"（0.9.11 #5 支持勾选存酒，不可退品/换品/赠送）
export const winesAt = (orderId: number) => state.lockers.filter((l: any) => l.occupied && l._inUseOrderId === orderId).map((l: any) => ({
  uid: 'w' + l._id, name: `取存酒 · ${l.wine}`, spec: `${/^未编号/.test(l.slot) ? '' : l.slot + ' '}已出库 · ${Number(l.remain) >= 10 ? '整瓶 1 支' : '余瓶 0.' + Math.max(1, Math.min(9, Math.round(Number(l.remain) || 1))) + ' 支'}`, qty: 1, price: 0, state: 'served', gifted: true, paidOnline: false, isBottle: true, isGroupPkg: false, rushed: false, _wine: true, _lockerId: l._id, _pid: l._pid || l.productId || 0, _remain: l._remain || 100, _lockerSlot: l.slot || '', _maxStoreQty: 1,
}))
// 1.0.5 Batch 1 + Carbon P1-7：按商品存酒类型 storagePolicy 与下单 SKU.isWholeBottle 判断，storagePolicy=0 强制为 false
export const isBottleProduct = (pid: number, skuId?: number) => {
  const p = K.productById[pid]
  if (!p) return false
  if (p.storagePolicy === 0) return false
  if (p.storagePolicy === 2) return true
  if (p.storagePolicy === 1) {
    if (skuId && Array.isArray(p._skus) && p._skus.length) {
      const sk = p._skus.find((x: any) => Number(x.id) === Number(skuId))
      if (sk) return !!sk.isWholeBottle || Number(sk.unitRatio) > 1
    }
    return true
  }
  return !!(p.canStore || /瓶/.test(p._cat || ''))
}

// 防乱序：同一时间可能有好几次刷新在路上（轮询的、刚点完按钮的），慢的那一次回来得晚，不能盖掉新的。
// 每次刷新领一个号，等数回来时发现后面又有人领了号，这一次的就不要了
export let tablesSeq = 0
export const tablesSeqNow = () => tablesSeq
export const autoCleared = new Set<number>()
export async function refreshTables(): Promise<void> {
  const seq = ++tablesSeq
  const gen = sessionGen()
  // 在桌订单的详情一次取齐（/bar/order/open-details）。以前一张单调一次 getOrder，十几桌一刷新就是二十来个请求一起发，
  // 超过小程序同时 10 个请求的上限（Gemini 6.3 体检的第 4 颗雷）。老后端没有这个接口时退回一张张取
  const callsP = Api.getCashCalls().catch(() => [] as Api.CashCall[]) // 待收现金的清单（金额是后端算的该收多少）
  const topupsP = Api.getTodayTopups().catch(() => [] as Api.TableTopup[]) // 0.7.1 #15 当日有效充值单（按桌号回显）
  const [areas, tables, orders, reserves, notes, allDetails] = await Promise.all([Api.getAreas(), Api.getTables(), Api.getOpenOrders(), Api.getReservations().catch(() => [] as any[]), Api.getCustomerNotes().catch(() => [] as any[]), Api.getOpenDetails().catch(() => null)])
  const [calls, todayTopups] = await Promise.all([callsP, topupsP])
  if (seq !== tablesSeq || gen !== sessionGen() || !live.on) return
  // 1.5.0 #6b（P1-7 硬锁）：有 tableOrderId 的充值单严格只按订单 ID 归桌（绝不回退 tableNo 防翻台/拼台串单与跨开台时间转单丢失）；仅老数据(null)回退桌号+时间戳
  const topupsByOrderId: Record<number, any[]> = {}
  const topupsByTableLegacy: Record<string, any[]> = {}
  ;(todayTopups || []).forEach((tp: any) => {
    const tno = String(tp.tableNo || '').trim()
    const boundOid = tp.tableOrderId != null ? Number(tp.tableOrderId) : 0
    if (!boundOid && !tno) return
    const m = tp.payMethod
    const rawPayName = String(tp.payMethodName || '').trim()
    const payLabel = rawPayName
      ? (rawPayName.endsWith('已付') ? rawPayName : rawPayName + '已付')
      : (m === 2 ? '支付宝已付' : m === 3 ? '现金已付' : m === 90 ? '自定义已付' : '微信已付')
    const payDotCls = m === 2 ? 'k63-td-ch-ali' : (m === 3 || m === 90) ? 'k63-td-ch-cash' : 'k63-td-ch-wx'
    const pri = yuan(tp.principalDelta || 0)
    const gif = yuan(tp.giftDelta || 0)
    const masked = !!(tp as any).amountMasked
    const item = {
      id: 'tp_' + tp.id,
      _id: tp.id,
      tableOrderId: boundOid || null,
      orderNo5: String((Number(tp.id) || 0) % 100000).padStart(5, '0'),
      time: tp.operatedAt ? mdhms(tp.operatedAt) : '本场',
      title: masked ? '会员储值充值' : (gif > 0 ? `会员充值（送 ${fmt(gif)}）` : '会员储值充值'),
      amount: pri,
      gift: gif,
      amountMasked: masked,
      payLabel,
      payDotCls,
      operatorId: tp.operatorId != null ? Number(tp.operatorId) : null,
      operatorName: tp.operatorName || tp.staffName || '吧台',
      staffId: tp.staffId != null ? Number(tp.staffId) : null,
      staff: tp.staffName || '吧台',
      phone: tp.phone || '',
      phoneTail: tp.phoneTail || '',
      cardName: tp.cardName || '',
      undone: !!tp.undone,
      undoStatus: tp.undoStatus != null ? Number(tp.undoStatus) : (tp.undone ? 2 : 0),
      bizDate: tp.bizDate || '',
      mutable: tp.mutable !== false,
      immutableReason: tp.immutableReason || '',
      _operatedAt: Number(tp.operatedAt || 0),
    }
    if (boundOid > 0) {
      ;(topupsByOrderId[boundOid] = topupsByOrderId[boundOid] || []).push(item)
    } else if (tno) {
      ;(topupsByTableLegacy[tno] = topupsByTableLegacy[tno] || []).push(item)
    }
  })
  ;(state as any).cashCalls = calls.map((c: any) => ({ key: c.id, orderId: c.orderId, tid: c.tableNo, sub: c.subNo || 0, amount: yuan(c.amount), amountFen: c.amount, _amountMasked: !!(c as any).amountMasked, by: c.calledBy || '', guests: c.guests || 0, openedAt: c.openedAt ? hhmm(c.openedAt) : '', calledAt: c.calledAt ? hhmm(c.calledAt) : '' }))
  // 熟客小抄：按尾号记的称呼和口味，桌台详情顶上、存酒黑卡上带出来
  K.prefByTail = {}
  notes.forEach((n: any) => { K.prefByTail[n.tail] = { name: n.name, pref: n.pref } })
  setReservations(reserves)
  const areaName: Record<number, string> = {}
  areas.forEach((a) => { areaName[a.id] = a.name })
  const onTable = orders.filter((o) => o.onTable)
  // 1.0.14 / 1.4.0 Slice 6：收集全部离桌进行中订单（吧台直点 tableId=0 + 离桌反结账 tableId>0），供「今日订单 → 待收款」展示并点进结账
  ;(state as any).quickOpenOrders = orders
    .filter((o) => !o.onTable && Number(o.status) === 0)
    .map((o: any) => ({
      id: o.id,
      tableNo: o.tableNo || ('直点#' + String(o.id % 1000).padStart(3, '0')),
      tag: Number((o as any).tableId || 0) === 0 ? '吧台直点' : '反结账中',
      openedAtMs: o.openedAt || 0,
      openedTime: o.openedAt ? hhmm(o.openedAt) : '',
      staff: o.openedByName || '',
      marketing: o.staffName || '',
      _amountMasked: !!(o as any).amountMasked,
      total: yuan(o.amount || 0),
      payable: yuan(o.payable != null ? o.payable : (o.amount || 0)),
      paid: yuan(Math.max(0, o.paid || 0)),
      unpaid: yuan(Math.max(0, o.unpaid != null ? o.unpaid : ((o.payable != null ? o.payable : (o.amount || 0)) - Math.max(0, o.paid || 0)))),
      itemCount: Number(o.itemCount || 0),
    }))
  let details: any[]
  if (allDetails) {
    const byId: Record<number, any> = {}
    allDetails.forEach((d: any) => { byId[d.id] = d })
    details = onTable.map((o) => byId[o.id] || null)
  } else {
    details = await Promise.all(onTable.map((o) => Api.getOrder(o.id).catch(() => null)))
    if (seq !== tablesSeq || gen !== sessionGen() || !live.on) return
  }
  // 一张桌上可能不止一张单（搭台）：按桌号归到一起，主单在前、子单按第几张排
  const byNo: Record<string, any[]> = {}
  onTable.forEach((o, i) => { (byNo[o.tableNo] = byNo[o.tableNo] || []).push({ o, d: details[i] }) })
  Object.values(byNo).forEach((l) => l.sort((a, b) => (a.o.subNo || 0) - (b.o.subNo || 0) || a.o.id - b.o.id))
  K.tableByNo = {}; K.ordersByNo = {}
  const builtTables: any[] = []
  tables.filter((t) => t.status === 0).forEach((t) => {
    K.tableByNo[t.no] = t
    const hits = byNo[t.no] || []
    const base = { id: t.no, _id: t.id, area: areaName[t.areaId] || '', seats: t.seats, minSpend: 0, deposit: 0, linkedTo: null, vipHint: '', _live: true }
    const who = (o: any) => o.staffName || o.openedByName
    const vip = (o: any) => {
      const note = o.customerTail ? K.prefByTail[o.customerTail] : null
      return o.customerTail ? `${o.customerName || (note && note.name) || '尾号 ' + o.customerTail} · 第 ${o.visitNo || 1} 次来${note && note.pref ? ' · ' + note.pref : ''}` : o.customerName || ''
    }
    if (!hits.length) {
      // 空台上有预订：锁台
      const r = K.reserveByNo[t.no]
      if (r) {
        builtTables.push({ ...base, status: 'reserved', guests: r.guests, staff: r.staffName || '', openedAt: '', minSpend: yuan(r.minSpend), deposit: yuan(r.deposit), reserveName: r.name, reservePhone: r.phone || '', reserveTime: r.arriveTime, remark: r.remark || '', _reserveId: r.id, subBills: [] })
        return
      }
      // 空台：这张桌的默认低消（包厢这类）写在格子上，开台时默认带上
      builtTables.push({ ...base, minSpend: yuan((t as any).minSpend), status: 'empty', guests: 0, staff: '', openedAt: '', subBills: [] })
      return
    }
    const remarkMap = loadOrderRemarks()
    // 0.8.0 #8 & 0.9.1 #4 渲染同桌全部在座订单（含已付未清台 pending_clear 与拼台子单）；
    // 主单已清台/撤台但仍有拼台子单（subNo > 0）在座时，主桌展示「拼台中」占用占位卡，拼台子单仍保持独立「桌号-拼N」
    const mainHit = hits.find((h) => (h.o.subNo || 0) === 0)
    const subHits = hits.filter((h) => (h.o.subNo || 0) > 0)
    if (!mainHit && subHits.length > 0) {
      const shareStaff = subHits
        .map((h) => (h.o.staffId ? who(h.o) : '自来客'))
        .filter((v: string, i: number, a: string[]) => v && a.indexOf(v) === i)
        .join(' / ')
      builtTables.push({
        ...base,
        id: t.no,
        status: 'sharing',
        shareCount: subHits.length,
        shareSubIds: subHits.map((h) => `${t.no}-拼${h.o.subNo}`),
        guests: subHits.reduce((s, h) => s + (h.o.guests || 0), 0),
        staff: shareStaff || '拼台中',
        openedAt: hhmm(subHits[0].o.openedAt),
        _openedAtMs: subHits[0].o.openedAt || 0,
        minSpend: yuan((t as any).minSpend),
        subBills: [],
      })
    }
    hits.forEach((h, idx) => {
      const o = h.o
      const isSub = (o.subNo || 0) > 0
      const cardId = isSub ? `${t.no}-拼${o.subNo || (idx + 1)}` : t.no
      K.ordersByNo[cardId] = [o]
      if (isSub) K.tableByNo[cardId] = t
      const orderRemark = (o as any).remark != null ? String((o as any).remark) : (remarkMap[String(o.id)] || '')
      const openedMs = Number(o.openedAt || 0)
      const boundTopups = topupsByOrderId[o.id] || []
      const legacyTopups = !isSub
        ? (topupsByTableLegacy[cardId] || []).filter((tp: any) => !openedMs || !tp._operatedAt || tp._operatedAt >= openedMs)
        : []
      const tblTopups = [...boundTopups, ...legacyTopups].sort((a: any, b: any) => (b._id || 0) - (a._id || 0))
      const tblTopupSum = tblTopups.filter((x: any) => !x.undone).reduce((s: number, x: any) => s + (Number(x.amount) || 0), 0)
      const rawItems = [...(h.d ? itemsOf(h.d) : []), ...winesAt(o.id)]
      const finalItems = o.settled
        ? rawItems.map((it: any) => (!it.gifted && !it._wine && !it.voided ? { ...it, paidOnline: true } : it))
        : rawItems
      const sbObj = {
        label: isSub ? `拼台 #${o.subNo || idx}` : '主单',
        _orderId: o.id,
        _settled: !!o.settled,
        _reopened: !!o.reopened,
        _orderNo5: String((Number(o.id) || 0) % 100000).padStart(5, '0'),
        _guests: o.guests || 2,
        _staff: o.selfOpened && !o.staffId ? '' : !o.staffId ? '自来客' : who(o),
        _cname: o.customerName || '',
        _tail: o.customerTail || '',
        _minSpend: yuan(o.minSpend),
        _minDiff: Math.max(0, yuan(o.minDiff || 0)),
        _minWaived: !!(o as any).minWaived,
        _paidNet: Math.max(0, yuan(o.paid || 0)),
        _creditAmount: Math.max(0, yuan((o as any).creditAmount || 0)),
        _hasCredit: !!(o as any).hasCredit || Number((o as any).creditAmount || 0) > 0,
        _remark: orderRemark,
        partialPaid: Math.max(0, yuan(o.paid - markedPaid(h.d) - (o.depositAmount || 0))),
        partialLogs: [],
        items: finalItems,
        _live: true,
        _clearReady: !!(o as any).clearReady,
        _unpaid: o.settled ? 0 : Math.max(0, yuan(o.unpaid - (o.minDiff || 0) + (o.depositAmount || 0))),
        _overpaid: Math.max(0, yuan((o as any).overpaid || 0)),
        _hasUnpaid: !!(o as any).hasUnpaid,
        _hasOverpaid: !!(o as any).hasOverpaid,
        _hasMinDiff: !!(o as any).hasMinDiff,
        _hasPaid: !!(o as any).hasPaid,
        _amountMasked: !!(o as any).amountMasked,
        _voucherOff: yuan((h.d && (h.d as any).voucherOff) || 0),
        _paySummary: (h.d && (h.d as any).paySummary) || '',
        _payDetails: Array.isArray(h.d && (h.d as any).payDetails) ? (h.d as any).payDetails : [],
      }
      builtTables.push({
        ...base,
        id: cardId,
        isSubCard: isSub,
        parentTableNo: t.no,
        subNo: o.subNo || 0,
        cashCall: !!(o as any).cashCall,
        pendingVoidCount: (o as any).pendingVoidCount || 0,
        minSpend: yuan(o.minSpend),
        deposit: yuan(o.depositAmount),
        topupAmount: tblTopups.length > 0 ? tblTopupSum : (!isSub ? yuan((o as any).topupAmount || 0) : 0),
        topupOrders: tblTopups,
        linkedTo: o.linkedTableNo || null,
        status: (o.settled || !!(o as any).clearReady) ? 'pending_clear' : (o.selfOpened && !o.staffId ? 'claim' : (o.precheck || !!(o as any).cashCall) ? 'precheck' : 'occupied'),
        guests: o.guests,
        staff: o.selfOpened && !o.staffId ? '' : !o.staffId ? '自来客' : who(o),
        openedAt: hhmm(o.openedAt),
        _openedAtMs: o.openedAt || 0,
        vipHint: vip(o),
        remark: orderRemark,
        reservePhone: (o as any).reservePhone || '',
        _tail: o.customerTail || '',
        _cname: o.customerName || '',
        _total: yuan(o.amount),
        _orderId: o.id,
        _openedByName: o.openedByName || '',
        _marketingName: o.staffId ? (o.staffName || '') : '',
        _payable: yuan(o.payable || 0),
        _paid: Math.max(0, yuan(o.paid || 0)),
        _unpaid: o.settled ? 0 : Math.max(0, yuan(o.unpaid || 0)),
        _hasUnpaid: !o.settled && !!(o as any).hasUnpaid,
        _hasOverpaid: !!(o as any).hasOverpaid,
        _hasMinDiff: !!(o as any).hasMinDiff,
        _amountMasked: !!(o as any).amountMasked,
        _itemCount: Number(o.itemCount || 0),
        subBills: [sbObj],
      })
    })
  })
  state.tables = builtTables
  refreshLive().catch(() => {}) // 顶部任务跟着桌台一起取
  // 0.8.0 #14 + 1.5.3 Carbon P1-2：仅当门店开启「付款后自动清台」时，才自动清理已结清未清台的桌；
  // 排除未回款签单（含复台已结签单）、复台单与 -复N 临时桌，防止复台后被自动清台闪退
  if ((state as any).autoClearAfterPay) {
    const stale = state.tables
      .filter((t: any) => t.status === 'pending_clear' && !String(t.id || '').includes('-复'))
      .map((t: any) => (K.ordersByNo[t.id] || [])[0])
      .filter((o: any) => o && o.settled && !o.reopened && !(o as any).hasCredit && !(Number((o as any).creditAmount || 0) > 0) && !autoCleared.has(o.id))
    if (stale.length) {
      stale.forEach((o: any) => autoCleared.add(o.id))
      await Promise.all(stale.map((o: any) => Api.clearOrder(o.id).catch(() => {})))
      return refreshTables()
    }
  }
  // 选着的子单没了（合并了、结清了）：回到第一张
  const cur = state.tables.find((x: any) => x.id === state.activeTableId)
  if (cur && state.activeSubBillIdx >= Math.max(1, cur.subBills.length)) state.activeSubBillIdx = 0
}

export async function refreshMenu() {
  const gen = sessionGen()
  // 4 个无依赖接口改为 1 轮并行（原 3 轮串行瀑布会多拖慢 2 个 RTT）
  const [cats, products, rawGroupons, rule, tableRules] = await Promise.all([
    Api.getCategories(),
    Api.getProducts(),
    Api.getGroupons().catch(() => [] as any[]),
    me.modules.includes('perf') ? Api.getPerfRule().catch(() => null) : Promise.resolve(null),
    Api.getTableRules().catch(() => [] as Api.TableRuleVO[]),
  ])
  if (gen !== sessionGen() || !live.on) return
  const trMap: Record<number, Api.TableRuleVO> = {}
  ;(tableRules || []).forEach((r: Api.TableRuleVO) => {
    if (r && r.tableId) trMap[Number(r.tableId)] = r
  })
  ;(state as any).tableRulesById = trMap
  const catName: Record<number, string> = {}
  const catAllowSale: Record<number, boolean> = {}
  const catMeta: Record<string, { id: number; name: string; iconUrl: string; displayMode: number }> = {}
  cats.forEach((c) => {
    catName[c.id] = c.name
    catAllowSale[c.id] = (c as any).allowSale !== false
    const dm = Number((c as any).displayMode || 1)
    catMeta[c.name] = {
      id: c.id,
      name: c.name,
      iconUrl: (c as any).iconUrl || '',
      displayMode: dm >= 1 && dm <= 4 ? dm : 1,
    }
  })
  K.productById = {}
  const list = products.filter((p) => p.status !== 2 && (p as any).allowSale !== false && catAllowSale[p.categoryId] !== false).map((p) => {
    const specs: string[] = []
    ;(p.specs || []).forEach((g) => g.options.forEach((op) => specs.push(op.name + (op.priceDelta ? ` +¥${yuan(op.priceDelta)}` : ''))))
    const rawSkus: any[] = Array.isArray((p as any).skus) ? (p as any).skus : []
    const skus = rawSkus
      .filter((s: any) => s && s.status !== 2)
      .map((s: any) => ({
        id: s.id,
        name: s.name || '份',
        price: yuan(s.price),
        memberPrice: s.memberPrice == null ? null : yuan(s.memberPrice),
        isWholeBottle: !!s.isWholeBottle,
        isDefault: !!s.isDefault,
        sellable: s.sellable !== false,
        unitRatio: Math.max(1, Number(s.unitRatio) || 1),
        soldOut: s.effectiveSoldOut != null ? !!s.effectiveSoldOut : s.status === 1,
        soldOutMode: s.soldOutMode != null ? Number(s.soldOutMode) : 0,
        remainQty: s.remainQty != null ? Number(s.remainQty) : null,
        initQty: s.initQty != null ? Number(s.initQty) : null,
        soldOutReason: s.soldOutReason || null,
        windowText: s.windowText || null,
      }))
    const sellableSkus = skus.filter((s: any) => s.sellable !== false)
    const activeSkuPrices = (sellableSkus.length ? sellableSkus : skus).filter((s: any) => !s.soldOut).map((s: any) => s.price)
    const minPrice = activeSkuPrices.length
      ? Math.min(...activeSkuPrices)
      : (sellableSkus.length ? Math.min(...sellableSkus.map((s: any) => s.price)) : (skus.length ? Math.min(...skus.map((s: any) => s.price)) : yuan(p.price)))
    const storagePolicy = (p as any).storagePolicy != null ? Number((p as any).storagePolicy) : ((p as any).canStore ? 1 : 0)
    const isCombo = Number((p as any).productType || 0) === 1
    const hasSellableSku = isCombo ? true : (skus.length === 0 || sellableSkus.length > 0)
    const comboAvailable = isCombo ? (p as any).comboAvailable !== false : true
    const m = {
      id: 'p' + p.id, _id: p.id, productType: isCombo ? 1 : 0, isCombo, hasSellableSku, _cat: catName[p.categoryId] || '', cat: catName[p.categoryId] || '',
      name: p.name, en: p.enName || '', picUrl: p.picUrl || '',
      minQty: (p as any).minQty != null && Number((p as any).minQty) > 1 ? Number((p as any).minQty) : null,
      picUrls: Array.isArray((p as any).picUrls) && (p as any).picUrls.length ? (p as any).picUrls : (p.picUrl ? [p.picUrl] : []),
      tone: p.tone || 0, price: yuan(p.price), minPrice,
      soldOut: p.status === 1 || (isCombo && !comboAvailable), featured: !!(p as any).featured,
      comboAvailable,
      comboDefaultSoldOut: isCombo && !!(p as any).comboDefaultSoldOut,
      comboUnavailableReason: (p as any).comboUnavailableReason || '',
      _comboGroups: isCombo && Array.isArray((p as any).comboGroups) ? (p as any).comboGroups : [],
      soldOutMode: (p as any).soldOutMode != null ? Number((p as any).soldOutMode) : 0,
      remainQty: (p as any).remainQty != null ? Number((p as any).remainQty) : null,
      soldOutReason: (p as any).soldOutReason || null,
      windowText: (p as any).windowText || null,
      canStore: storagePolicy > 0, storagePolicy,
      stationId: (p as any).stationId != null ? Number((p as any).stationId) : 1,
      sales: K.soldByPid[p.id] || 0, abv: (p as any).strength || 0, sweet: (p as any).sweetness || 0, fresh: (p as any).freshness || 0,
      desc: (p as any).intro || p.flavor || '', comm: '', specs,
      isBottle: storagePolicy > 0 && (storagePolicy === 1 || /瓶/.test(catName[p.categoryId] || '')), isGroupPkg: false,
      isPromoItem: !!(p as any).isPromoItem,
      promoStaffIds: Array.isArray((p as any).promoStaffIds) ? (p as any).promoStaffIds.map((x: any) => Number(x)).filter((n: number) => n > 0) : [],
      promoCommMode: (p as any).promoCommMode != null ? Number((p as any).promoCommMode) : 0,
      promoCommAmount: (p as any).promoCommAmount != null ? Number((p as any).promoCommAmount) : 0,
      promoCommRateBp: (p as any).promoCommRateBp != null ? Number((p as any).promoCommRateBp) : 0,
      _specs: p.specs || [], _skus: skus,
      _recipes: Array.isArray((p as any).recipeGroups)
        ? (p as any).recipeGroups.map((g: any) => ({
            id: Number(g.id),
            name: g.name || '',
            required: !!g.required,
            multiSelect: !!g.multiSelect,
            options: Array.isArray(g.options)
              ? g.options.map((o: any) => ({
                  id: Number(o.id),
                  groupId: Number(g.id),
                  name: o.name || '',
                  extraPrice: yuan(o.extraPrice || 0),
                  extraFen: Number(o.extraPrice || 0),
                  isDefault: !!o.isDefault,
                }))
              : [],
          }))
        : [],
    }
    K.productById[p.id] = m
    return m
  })
  // 团购套餐：原型里是酒单上"团购"那一类（只有套餐；代金券是结账时记的，原型里没有）
  const sets = (rawGroupons || []).filter((g: any) => g.type === 1 && g.enabled)
  sets.forEach((g: any) => list.push({ id: 'g' + g.id, _gid: g.id, _platform: g.platform, _cat: '团购', cat: '团购', name: g.name, en: '', price: yuan(g.price), soldOut: false, featured: false, sales: 0, abv: 0, sweet: 0, fresh: 0, desc: g.text || '', comm: '', specs: [PLATFORM[g.platform] + '券核销'], isBottle: false, isGroupPkg: true, _specs: [], _contents: g.contents || [] } as any))
  // 点单页酒名下面的"提成 8%""提成 固定 ¥80"（照原型）：开通了业绩提成才有，照现在的规则写
  if (rule) {
    const pct = rule.rateBp ? (rule.rateBp % 100 ? (rule.rateBp / 100).toFixed(1) : String(rule.rateBp / 100)) + '%' : ''
    const fixedP: Record<number, number> = {}, fixedG: Record<number, number> = {}
    ;(rule.products || []).forEach((f: any) => { fixedP[f.productId] = f.amount })
    ;(rule.groupons || []).forEach((f: any) => { fixedG[f.grouponId] = f.amount })
    list.forEach((m: any) => {
      const fx = m._gid ? fixedG[m._gid] : fixedP[m._id]
      m.comm = fx != null ? '固定 ' + fmt(yuan(fx)) : m._gid ? '' : pct
    })
  }
  state.menu = list as any
  ;(state as any).menuCatMeta = catMeta
  ;(state as any).menuCats = [...cats.filter((c) => (c as any).allowSale !== false).map((c) => c.name).filter((n) => list.some((m) => m.cat === n)), ...(sets.length ? ['团购'] : [])]
  if (!(state as any).menuCats.includes(state.orderMenuCat)) state.orderMenuCat = (state as any).menuCats[0] || ''
}

// ---------- 开台、清台 ----------
export async function confirmOpenTable(tid: string, goOrder: boolean) {
  if (live.busy) return
  const f: any = state.openForm
  const t = K.tableByNo[tid]
  if (!t) return
  const skipped: string[] = []
  if (f.includeGift) skipped.push('开台例送')
  const digits = String(f.phone || f.tail || '').replace(/\D/g, '')
  const tail = digits.length >= 4 ? digits.slice(-4) : undefined
  const isWalkIn = !f.staff || f.staff === '自来客'
  const firstHit = (f.matchedLockers && f.matchedLockers[0]) || f.matchedLocker
  const cname = String(f.customerName || '').trim() || (tail && firstHit ? String(firstHit.guest || '').trim() : '')
  const remark = String(f.remark || '').trim()
  const extra = { staffId: isWalkIn ? undefined : (K.staffByName[f.staff] || undefined), customerTail: tail, customerName: cname || undefined, reservePhone: digits.length === 11 ? digits : undefined, minSpend: f.minSpend ? fen(f.minSpend) : undefined, remark: remark || undefined }
  live.busy = true
  try {
    const newId = await Api.openTable(t.id, f.guests, extra)
    if (remark) saveOrderRemark(newId, remark)
    // 开台顺手取酒：支持单瓶分别取出或一键取出多瓶
    const slotSet = new Set<string>(Array.isArray(f.takeOutSlots) ? f.takeOutSlots : [])
    const toTake = (Array.isArray(f.matchedLockers) && f.matchedLockers.length
      ? f.matchedLockers.filter((l: any) => l && !l.inUseTable && l._id && slotSet.has(String(l._id || l.slot)))
      : (f.matchedLocker && f.takeOutLocker && f.matchedLocker._id ? [f.matchedLocker] : []))
    if (toTake.length) {
      for (const l of toTake) {
        await Api.useWineAt(l._id, newId).catch(fail)
      }
      await refreshLockers().catch(() => {})
    }
    await refreshTables()
    closeOverlay()
    if (goOrder) { (state as any).activeTableId = tid; state.activeSubBillIdx = 0; state.orderDraft = []; (state as any).subScreen = 'ordering' }
    if (skipped.length) notYet(skipped.join('、'))
    else if (!goOrder) showToast(isWalkIn ? `${tid} 已开台 · 自来客` : `${tid} 已开台 · 归属 ${f.staff || me.nickname}`)
  } catch (e) { fail(e); refreshTables().catch(() => {}) } finally { live.busy = false }
}

export async function saveOpenTableEdit(tid: string) {
  if (live.busy) return
  const o = ord(tid)
  if (!o) return
  const f: any = state.openForm
  const digits = String(f.phone || f.tail || '').replace(/\D/g, '')
  const tail = digits.length >= 4 ? digits.slice(-4) : (digits === '' ? '' : undefined)
  const staffChanged = String(f.staff || '自来客') !== String(f._origStaff || '自来客')
  const isWalkIn = !f.staff || f.staff === '自来客'
  const staffId = isWalkIn ? null : (K.staffByName[f.staff] || null)
  const cname = String(f.customerName || '').trim()
  const remark = String(f.remark || '').trim()
  const guests = Math.max(1, Math.min(99, Number(f.guests) || o.guests || 2))
  const minVal = Math.max(0, Number(f.minSpend) || 0)
  const minChanged = minVal !== Number(f._origMinSpend != null ? f._origMinSpend : yuan(o.minSpend))
  live.busy = true
  try {
    const body: any = {
      orderId: o.id,
      guests,
      customerName: cname,
      customerTail: tail,
      remark,
    }
    // 0.9.5 #8 手机号一起维护：填了 11 位就改成它（尾号同步）；清空了就清掉；只填 4 位尾号、又跟原来登记的号对不上时，
    // 把原来的 11 位号清掉（不然取酒、查卡还按旧号走）。店员这边拿不到完整号码，用后端回的尾号 reservePhoneTail 比
    if (digits.length === 11) body.reservePhone = digits
    else if (digits === '') body.reservePhone = ''
    else if (digits.length === 4 && (o as any).hasReservePhone && (o as any).reservePhoneTail !== digits && digits !== (o.customerTail || '')) body.reservePhone = ''
    // P1-11：仅当营销或低消实际改动时才传，防止停用员工被清空或无退款权限改不了备注
    if (staffChanged) {
      if (!isWalkIn && staffId == null) {
        showToast('未匹配到该员工，营销归属保持不变', true)
      } else {
        body.updateStaff = true
        body.staffId = staffId
      }
    }
    if (minChanged) {
      body.minSpend = fen(minVal)
    }
    await Api.updateOpenInfo(body)
    saveOrderRemark(o.id, remark)
    await refreshTables()
    ;(state as any).activeTableId = tid
    openOverlay('TableDetailSheet', {})
    showToast(`${tid} 开台信息已更新`)
  } catch (e) { fail(e); refreshTables().catch(() => {}) } finally { live.busy = false }
}

// 0.7.4 P1-10：桌台详情改服务员真实落库，更新该单负责员工与业绩归属
export async function updateTableStaff(tid: string, staffName: string): Promise<boolean> {
  if (live.busy) return false
  const o = ord(tid)
  if (!o) return false
  const isWalkIn = !staffName || staffName === '自来客'
  const staffId = isWalkIn ? null : (K.staffByName[staffName] || null)
  if (!isWalkIn && staffId == null) {
    showToast('未找到该服务员账号', true)
    return false
  }
  live.busy = true
  try {
    await Api.updateOpenInfo({ orderId: o.id, updateStaff: true, staffId })
    await refreshTables()
    showToast(`${tid} 负责服务员已改为「${isWalkIn ? '自来客' : staffName}」`)
    return true
  } catch (e) {
    fail(e)
    return false
  } finally { live.busy = false }
}

// 1.5.0 #7（K4 + P1-8）+ L3+ P1-2：修改单轮消费/赠送批次下单人（会改点单业绩与单品固定提成归属，不改整桌营销归属）
export async function updateBatchOrderedBy(tid: string, batchId: number | null, staffId: number, staffName: string): Promise<boolean> {
  if (live.busy || !batchId || !staffId) return false
  live.busy = true
  try {
    await Api.updateBatchOrderedBy(batchId, staffId)
    await refreshTables()
    showToast(`下单人已改为「${staffName}」`)
    return true
  } catch (e) {
    fail(e)
    return false
  } finally { live.busy = false }
}

export async function confirmBatchVoidOrRefund(
  itemUids: string[],
  reason: string,
  opts?: { autoRefund?: boolean; refundSplits?: { paymentId: number; amount: number }[] },
) {
  if (live.busy || !itemUids || !itemUids.length) return
  const t: any = state.tables.find((x: any) => x.id === state.activeTableId)
  const sb = activeSubBill(t)
  if (!sb) return
  const targets = itemUids
    .map((u) => sb.items.find((i: any) => i.uid === u))
    .filter((it: any) => it && !it._wine && !it.voided)
  if (!targets.length) return showToast('所选条目不支持退品', true)
  live.busy = true
  let voidedCnt = 0
  let pendingCnt = 0
  let refundedFenSum = 0
  let failMsg = ''
  const hasPaidNormal = targets.some((it: any) => it.paidOnline && !it.gifted && !it.isGroupPkg)
  try {
    for (let idx = 0; idx < targets.length; idx++) {
      const it = targets[idx]
      try {
        const r = ridKeeper()
        // P0-1/P0-2：批量退品逐件由后端按实付折后金额精准算退并封顶，严禁把整批分渠道金额压在最后一件上
        const res = await Api.submitVoidRequest({
          itemId: it._id,
          quantity: it.qty,
          reason,
          part: it.gifted ? 'gift' : 'charged',
          requestId: r.get(),
          autoRefund: !!(opts && opts.autoRefund),
          refundSplits: targets.length === 1 && opts && opts.autoRefund ? opts.refundSplits : undefined,
        })
        r.done()
        if (res && res.mode === 'pending') pendingCnt++
        else {
          voidedCnt++
          refundedFenSum += Number((res && res.refundedAmount) || 0)
        }
      } catch (e: any) {
        if (!failMsg) failMsg = (e && (e.msg || e.message)) || '部分退品失败'
      }
    }
    await refreshTables()
    reshow()
    if (pendingCnt > 0 && voidedCnt === 0) showToast(`已提交 ${pendingCnt} 项退品审批（挂「审」，待审核后生效）`, true)
    else if (refundedFenSum > 0) showToast(`已直接退品 ${voidedCnt} 项并原路退款 ${fmt(yuan(refundedFenSum))}`)
    else if (voidedCnt === targets.length) {
      showToast(hasPaidNormal && !(opts && opts.autoRefund)
        ? `已直接退品 ${voidedCnt} 项 · 已付款项请在桌台「退款」由吧台处理`
        : `已直接退品 ${voidedCnt} 项（已标「退」）`)
    }
    else if (voidedCnt + pendingCnt > 0) showToast(`已处理 ${voidedCnt + pendingCnt}/${targets.length} 项${failMsg ? '（' + failMsg + '）' : '（含待审批项）'}`, true)
    else showToast(failMsg || '退品失败', true)
  } finally { live.busy = false }
}

export async function reviewVoidItem(requestId: number, approve: boolean, isGrouponPaid = false) {
  if (live.busy || !requestId) return
  live.busy = true
  try {
    await Api.approveVoidRequest(requestId, approve)
    await refreshTables()
    reshow()
    if (approve && isGrouponPaid) {
      uni.showModal({
        title: '团购退品已自动冲券',
        content: '本系统已自动退回该团购套餐与团购券记录。请务必前往美团 / 抖音商家后台同步撤销该团购验券！',
        showCancel: false,
        confirmText: '我知道了',
      })
    } else {
      showToast(approve ? '审批已通过 · 商品已退（标「退」）' : '已驳回该退品申请 · 恢复可结账')
    }
  } catch (e) { fail(e); refreshTables().catch(() => {}) } finally { live.busy = false }
}

export const scanGrouponRid = ridKeeper()
export async function scanVerifyGrouponNow(
  tid: string,
  code: string,
  grouponId?: number,
  targetItemId?: number,
  fromCheckout = false,
  keepOverlay = false,
  opts?: { codes?: string[]; itemPicks?: any[]; groupPicks?: { groupIndex: number; productIds: number[] }[]; picks?: any[]; orderId?: number },
) {
  if (live.busy) return false
  const quickOid = quickCheckoutHooks.getOrderId ? quickCheckoutHooks.getOrderId() : 0
  const o = (opts && opts.orderId)
    ? { id: Number(opts.orderId) }
    : (ord(tid) || (quickOid > 0 ? { id: quickOid } : null))
  if (!o || !o.id) return false
  live.busy = true
  try {
    const sig = JSON.stringify([
      o.id,
      code,
      (opts && opts.codes) || [],
      grouponId || 0,
      targetItemId || 0,
      (opts && opts.itemPicks) || [],
      (opts && opts.groupPicks) || [],
      (opts && opts.picks) || [],
    ])
    const res = await Api.scanVerifyGroupon({
      orderId: o.id,
      code,
      codes: opts && opts.codes && opts.codes.length ? opts.codes : undefined,
      grouponId,
      targetItemId,
      itemPicks: opts && opts.itemPicks && opts.itemPicks.length ? opts.itemPicks : undefined,
      groupPicks: opts && opts.groupPicks && opts.groupPicks.length ? opts.groupPicks : undefined,
      picks: opts && opts.picks && opts.picks.length ? opts.picks : undefined,
      requestId: scanGrouponRid.get(sig),
    })
    scanGrouponRid.done()
    await refreshTables()
    if (!keepOverlay) {
      if (fromCheckout) {
        closeOverlay()
      } else {
        ;(state as any).activeTableId = tid
        openOverlay('TableDetailSheet', {})
      }
    }
    if (res && res.kind === 'member_coupon') {
      showToast(`系统商品券核销成功：${res.grouponName} 已自动挂入本桌`)
    } else if (res && res.kind === 'groupon_offset') {
      showToast(`团购抵扣成功：${res.grouponName}（券码 ${code}）已核销，请同步在平台核销`)
    } else {
      showToast(`团购验券成功：${res.grouponName} 已加入消费（请同步在平台核销）`)
    }
    return true
  } catch (e: any) {
    if (e && e.code === Api.REQUEST_ID_REUSED) scanGrouponRid.done()
    fail(e)
    return false
  } finally { live.busy = false }
}

/** 0.9.6 #4 手动取消先付后出票「未结订单」批次 */
export async function cancelPrepayBatchNow(batchId: number, tid?: string) {
  if (live.busy || !batchId) return false
  live.busy = true
  try {
    await Api.cancelPrepayBatch(batchId)
    await refreshTables()
    if (tid) (state as any).activeTableId = tid
    showToast('已取消该未结订单')
    return true
  } catch (e) {
    fail(e)
    refreshTables().catch(() => {})
    return false
  } finally { live.busy = false }
}

export async function loadReopenCandidates(tid: string) {
  // 0.9.11 #12：拼台生成的子卡不挂复台列表，统一归口在原物理桌台下查看与复台
  const card: any = (state.tables || []).find((x: any) => x.id === tid)
  if (card && card.isSubCard) return []
  const t = K.tableByNo[tid]
  if (!t) return []
  try {
    const list = await Api.getReopenCandidates(t.id)
    return (list || []).map((c: any) => ({
      orderId: c.orderId,
      orderNo5: c.orderNo5 || String((c.orderId || 0) % 100000).padStart(5, '0'),
      tableNo: c.tableNo || tid,
      subNo: Number(c.subNo) || 0,
      sameSitGroup: !!c.sameSitGroup,
      previewTableNo: c.previewTableNo || c.tableNo || tid,
      previewSubNo: c.previewSubNo != null ? Number(c.previewSubNo) : 0,
      openedAt: c.openedAt ? hhmm(c.openedAt) : '',
      closedAt: c.closedAt ? hhmm(c.closedAt) : '',
      staffName: c.staffName || '自来客',
      customerName: c.customerName || (c.customerTail ? '尾号 ' + c.customerTail : '散客'),
      guests: c.guests || 2,
      amount: yuan(c.payAmount != null ? c.payAmount : c.amount || 0),
      creditAmount: yuan(c.creditAmount || 0),
      hasUnpaidCredit: !!c.hasUnpaidCredit || Number(c.creditAmount || 0) > 0,
      creditSigner: c.creditSigner || '',
      remark: c.remark || '',
      itemsSummary: c.itemsSummary || [],
    }))
  } catch (e) {
    fail(e)
    return []
  }
}

export async function commitReopenTable(orderId: number, tid: string) {
  if (live.busy) return
  const card: any = (state.tables || []).find((x: any) => x.id === tid)
  const baseNo = (card && card.parentTableNo) || String(tid).replace(/-拼\d+$/, '')
  const t = K.tableByNo[baseNo] || K.tableByNo[tid]
  if (!t) return
  live.busy = true
  try {
    const res = await Api.reopenOrderToTable(orderId, t.id)
    await refreshTables()
    const landed = (state.tables || []).find((x: any) => (x.subBills || []).some((sb: any) => sb._orderId === orderId))
    ;(state as any).activeTableId = landed ? landed.id : res.tableNo
    state.activeSubBillIdx = 0
    openOverlay('TableDetailSheet', {})
    const showName = landed ? landed.id : res.tableNo
    const isCreditLanded = !!(landed && landed.subBills && landed.subBills[0] && (landed.subBills[0] as any)._hasCredit)
    showToast(isCreditLanded
      ? (res.spawnedTemp ? `原桌已占 · 已复台至临时桌「${showName}」（已结签单）` : `${showName} 复台成功（已结签单）`)
      : (res.spawnedTemp ? `原桌已占 · 已复台至临时桌「${showName}」` : `${showName} 复台成功`))
  } catch (e) {
    fail(e)
    refreshTables().catch(() => {})
  } finally { live.busy = false }
}

// ---------- 6.3 现金隔离：外场呼吧台收现、吧台确认入箱、亮码模拟到账（界面在 logic/tables63.ts、overlays/StaffQrPaySheet、PendingCashSheet）----------
// 都只管现在选中的那一张单（搭了台的桌子，主单和各张子单各结各的，不能替别的客人结）；金额一律用后端算的"该收多少"
// （含低消补差），面板上写多少、实际就收多少。Gemini 0.6.0 验收定的
// qrDue：扫码该收多少；qrSetDue：这张单上没核销的团购套餐值多少（要交吧台核券，扫码不收）。
// 桌台详情底下的按钮和亮码面板用的是同一份，两处的数一定一样。带序号：切得快时，慢回来的旧结果不盖新的
export let qrSeq = 0
/** 1.1.0 Helium P2-4：直接用已拉取的 PayInfo 写入亮码状态并递增 qrSeq，避免二次请求与竞态覆盖 */
export function applyQrPayInfo(info: any) {
  ++qrSeq
  ;(state as any).qrDue = yuan(info.normalDue)
  ;(state as any).qrSetDue = yuan(info.setDue || 0)
  ;(state as any).qrMasked = !!info.amountMasked
  ;(state as any).qrHasNormalDue = info.hasNormalDue != null ? !!info.hasNormalDue : (Number(info.normalDue) || 0) > 0
  ;(state as any).qrHasSetDue = info.hasSetDue != null ? !!info.hasSetDue : (Number(info.setDue) || 0) > 0
  ;(state as any).qrHasOverDeposit = info.hasOverDeposit != null ? !!info.hasOverDeposit : (Number(info.normalDue) || 0) < 0
  ;(state as any).qrLoadErr = false
  ;(state as any).qrNoOrder = false
}
export async function loadQrDue(tid: string) {
  const o = ord(tid)
  const seq = ++qrSeq
  ;(state as any).qrDue = null
  ;(state as any).qrSetDue = 0
  ;(state as any).qrMasked = false
  ;(state as any).qrHasNormalDue = false
  ;(state as any).qrHasSetDue = false
  ;(state as any).qrHasOverDeposit = false
  ;(state as any).qrLoadErr = false
  ;(state as any).qrNoOrder = false
  if (!o) {
    ;(state as any).qrNoOrder = true
    return
  }
  try {
    const info: any = await Api.getPayInfo(o.id)
    if (seq !== qrSeq) return
    ;(state as any).qrDue = yuan(info.normalDue)
    ;(state as any).qrSetDue = yuan(info.setDue || 0)
    ;(state as any).qrMasked = !!info.amountMasked
    ;(state as any).qrHasNormalDue = info.hasNormalDue != null ? !!info.hasNormalDue : (Number(info.normalDue) || 0) > 0
    ;(state as any).qrHasSetDue = info.hasSetDue != null ? !!info.hasSetDue : (Number(info.setDue) || 0) > 0
    ;(state as any).qrHasOverDeposit = info.hasOverDeposit != null ? !!info.hasOverDeposit : (Number(info.normalDue) || 0) < 0
  } catch (e) {
    if (seq !== qrSeq) return
    ;(state as any).qrLoadErr = true
    fail(e)
  }
}
// 0.9.3 #8：结账页上没有"经手现金"权限的人点现金，也走这里（cashYuan 是这次要收的现金，orderId 是结账页正在结的那张单，
// 搭了台的不一定是主单）。推的只是一条"待收现金"，不算实收、不进钱箱；吧台确认入箱才算。重复呼是更新同一条（后端管）
export async function requestCashierForCash(tid: string, cashYuan?: number, orderId?: number) {
  if (live.busy) return
  const o = ord(tid)
  const oid = orderId || (o ? o.id : 0)
  if (!oid || (!orderId && o && o.settled)) return showToast(`${tid} 现在没有要收的钱`, true)
  live.busy = true
  try {
    await Api.callCashier(oid, cashYuan != null && cashYuan > 0 ? fen(cashYuan) : undefined)
    await refreshTables()
    closeOverlay()
    // 从结账页呼的：若由今日订单进入则返回今日订单，否则回桌台页查看待收现金条
    const retOrd = !!(tmp as any).returnToOrders
    ;(tmp as any).returnToOrders = null
    ;(tmp as any).returnToWorkClearBoard = null
    if ((state as any).subScreen === 'checkout') {
      ;(tmp as any).lastQuickDraft = null
      ;(tmp as any).fromQuickOrdering = false
      if (quickCheckoutHooks.reset) quickCheckoutHooks.reset()
      if (retOrd) {
        ;(state as any).subScreen = 'orders'
      } else {
        ;(state as any).subScreen = null
        state.tab = 'tables'
      }
    }
    showToast(`已推给吧台收现金 ${tid}${cashYuan != null && cashYuan > 0 ? ' ' + fmt(cashYuan) : ''}（不算实收，吧台确认入箱才算）`, true)
  } catch (e) { fail(e) } finally { live.busy = false }
}
export const cashRid = ridKeeper()
// key 是待收现金那一条的编号（state.cashCalls 里每行的 key）：一条对一张单，逐条确认
export async function confirmCashDrawerIn(key: number) {
  if (live.busy) return
  const row = ((state as any).cashCalls || []).find((c: any) => c.key === key)
  const ext: any = me.perms && !me.perms.owner ? (me.perms as any).extPerms : null
  const rowCardId = row ? (row.sub ? `${row.tid}-拼${row.sub}` : String(row.tid || '')) : ''
  const tblMasked = !!(row && (state.tables || []).some((t: any) => t && t._amountMasked && ((row.orderId && Number(t._orderId || 0) === Number(row.orderId)) || (rowCardId && String(t.id) === rowCardId))))
  // 1.1.0 Helium P1：严禁在金额脱敏模式下盲确认现金入箱或把脱敏 0 分传给 cashConfirm
  if ((row && row._amountMasked) || tblMasked || (ext && ext.hideOrderAmount)) {
    showToast('当前隐藏金额，请交吧台或老板确认收现', true)
    return
  }
  const tid = row ? row.tid : ''
  live.busy = true
  try {
    const got = await Api.cashConfirm(key, cashRid.get(), row && !row._amountMasked ? row.amountFen : undefined); cashRid.done()
    await refreshTables()
    refreshBoard().catch(() => {})
    closeOverlay()
    const t = state.tables.find((x: any) => x.id === tid)
    showToast(`${tid} 现金 ${fmt(yuan(got))} 已确认入本班钱箱${t && t.status === 'empty' ? '，桌台恢复空台' : ''}`)
  } catch (e: any) { if (e && e.code === Api.REQUEST_ID_REUSED) cashRid.done(); fail(e); // 后端说这个操作编号用过了（比如上一次其实做成了、回应丢了）：换一个新的，不然之后每一桌都报重复
    refreshTables().catch(() => {}) } finally { live.busy = false }
}
export async function cancelCashCall(key: number) {
  if (live.busy || !key) return
  live.busy = true
  try {
    await Api.cashCallCancel(key)
    await refreshTables()
    showToast('已撤回该条待收现金呼叫')
  } catch (e) { fail(e); refreshTables().catch(() => {}) } finally { live.busy = false }
}
// 亮码面板上的"模拟客人已扫码付款"：现在没有真的支付通道，只有开着"模拟到账"的本机和体验环境能做成（后端拦着）；
// 接上通道以后这个按钮拿掉，换成等通道的到账通知
export const qrRid = ridKeeper()
export async function simulateGuestQrSettle(tid: string) {
  if (live.busy) return
  const o = ord(tid)
  if (!o || o.settled) return showToast(`${tid} 现在没有要收的钱`, true)
  const preHasNormal = !!(state as any).qrHasNormalDue || ((state as any).qrDue != null && Number((state as any).qrDue) > 0)
  const preHasSet = !!(state as any).qrHasSetDue || Number((state as any).qrSetDue || 0) > 0
  const preOverDep = !!(state as any).qrHasOverDeposit || ((state as any).qrDue != null && Number((state as any).qrDue) < 0)
  if ((state as any).qrDue != null && !preHasNormal) {
    return showToast(preOverDep ? '定金多出，请交吧台结清退余款' : preHasSet ? '这张单只剩团购套餐未验券，请交吧台验券' : `${tid} 现在没有要扫码付的钱`, true)
  }
  live.busy = true
  try {
    // 该收多少由后端说了算：金额遮罩模式下用 hasNormalDue 判定并传 payFull=true 由后端在锁内按真实 normalDue 收款
    const info: any = await Api.getPayInfo(o.id)
    const masked = !!info.amountMasked
    const got = info.normalDue || 0
    const canPayNow = masked ? !!info.hasNormalDue : got > 0
    if (!canPayNow) {
      const hasSet = masked ? !!info.hasSetDue : (info.setDue || 0) > 0
      showToast(hasSet ? '这张单只剩团购套餐未验券，请交吧台验券' : `${tid} 现在没有要扫码付的钱`, true)
      return
    }
    const autoClear = !!(state as any).autoClearAfterPay
    const id = await Api.pay(o.id, METHOD.wx, masked ? 0 : got, autoClear, qrRid.get(), masked)
    qrRid.done()
    await Api.fakeConfirm(id, METHOD.wx)
    const after: any = await Api.getPayInfo(o.id)
    const afterDone = after.amountMasked
      ? (!after.hasNormalDue && !after.hasSetDue && !after.hasOverDeposit)
      : (after.remaining === 0)
    if (after.status !== 1 && afterDone) await Api.settle(o.id, autoClear)
    await refreshTables()
    closeOverlay()
    const t = state.tables.find((x: any) => x.id === tid)
    const amtTxt = masked ? '' : ` ${fmt(yuan(got))}`
    showToast(`${tid} 客人已扫码付清${amtTxt}，业绩已归属${t && t.status === 'empty' ? '，桌台恢复空台' : ''}`)
  } catch (e: any) { if (e && e.code === Api.REQUEST_ID_REUSED) qrRid.done(); fail(e); refreshTables().catch(() => {}) } finally { live.busy = false }
}

export async function clearTableNow(tid: string, reopen: boolean) {
  if (live.busy) return
  ;(tmp as any).returnToPendingCash = null
  ;(tmp as any).returnToWorkClearBoard = null
  const o = ord(tid)
  if (!o) return
  live.busy = true
  try {
    await Api.clearOrder(o.id)
    await refreshTables()
    closeOverlay()
    const tblAfter = state.tables.find((x: any) => x.id === tid)
    if (tblAfter && tblAfter.status === 'sharing') {
      showToast(`${tid} 主单已清台 · 当前拼台中（桌台仍占用）`)
    } else if (reopen) {
      const tbl = tblAfter
      ;(state as any).openForm = {
        guests: 2,
        openType: 'walkin',
        staff: '自来客',
        staffQuery: '',
        showStaffDrop: false,
        showTypeCfg: false,
        customerName: '',
        remark: '',
        minSpend: (tbl && tbl.minSpend) || 0,
        includeGift: false,
        showMore: false,
        tail: '',
        matchedLocker: null,
        matchedLockers: [],
        takeOutLocker: false,
        takeOutSlots: [],
        showReserve: false,
        reserveDate: todayStr(),
        reserveTime: '21:00',
        deposit: 0,
      }
      openOverlay('EmptyTableSheet', { tid })
    }
    else showToast(`${tid} 已清台为空`)
  } catch (e) { fail(e); refreshTables().catch(() => {}) } finally { live.busy = false }
}

// 没点过单的桌撤台（原型的 cancelActiveTable）
export async function cancelActiveTable() {
  if (live.busy) return
  ;(tmp as any).returnToPendingCash = null
  ;(tmp as any).returnToWorkClearBoard = null
  const tid = state.activeTableId as any
  const o = ord(tid)
  if (!o) return
  live.busy = true
  try {
    await Api.cancelOrder(o.id)
    await refreshTables()
    closeOverlay()
    const afterTbl = state.tables.find((x: any) => x.id === tid)
    showToast(afterTbl && afterTbl.status === 'sharing' ? `${tid} 主单已撤台 · 当前拼台中（桌台仍占用）` : `${tid} 已撤台`)
  } catch (e) { fail(e) } finally { live.busy = false }
}

// ---------- 桌台详情里对一样酒做的事 ----------
export const activeItem = (itemUid: string) => {
  const t: any = state.tables.find((x: any) => x.id === state.activeTableId)
  const sb = activeSubBill(t)
  const it = sb && sb.items.find((i: any) => i.uid === itemUid)
  // "取存酒"那一行不是单上的酒：对它做不了再来一杯、退品这些事，喝完到酒柜黑卡上登记
  if (it && it._wine) { showToast('这是存酒：喝完剩多少，到「工作台 → 存酒管理」里登记', true); return { t, it: null } }
  return { t, it }
}
export const reshow = () => { state.selectedItemUid = null; if (!ui.overlay || (ui.overlay as any).name !== 'TableDetailSheet') openOverlay('TableDetailSheet', {}) }

// +1 再来一杯：同一款、沿用原来的规格，下成新的一轮
export const againRid = ridKeeper()
export async function reorderOneMore(itemUid: string) {
  if (live.busy) return
  const { t, it } = activeItem(itemUid)
  const o = t && ord(t.id)
  if (!it || !o) return
  const m = K.productById[it._pid]
  if (!m) return showToast('这款酒已经不在酒单上了', true)
  // Carbon P2-2：店内商品套餐「再来一杯」从原 comboSnapshot 还原换品组选品，避免换品丢失
  let reqComboPicks: { groupId: number; items: { skuId: number; qty: number }[] }[] | undefined = undefined
  if ((it as any).isCombo && (it as any)._comboSnapshot) {
    try {
      const snap = JSON.parse(String((it as any)._comboSnapshot))
      if (Array.isArray(snap)) {
        const parsed: { groupId: number; items: { skuId: number; qty: number }[] }[] = []
        snap.forEach((g: any) => {
          if (g && (Number(g.groupType) === 2 || Number(g.groupType) === 3) && Number(g.groupId) > 0 && Array.isArray(g.items)) {
            const gIts = g.items
              .filter((x: any) => Number(x.skuId) > 0 && Number(x.qty) > 0)
              .map((x: any) => ({ skuId: Number(x.skuId), qty: Number(x.qty) }))
            if (gIts.length) parsed.push({ groupId: Number(g.groupId), items: gIts })
          }
        })
        if (parsed.length) reqComboPicks = parsed
      }
    } catch (_) {}
  }
  // Helium P1-1 + Carbon P1-2：多规格商品「再来一杯」透传原 skuId，若原规格已售罄/删掉则拦截提醒重选，绝不静默按默认规格错计价
  const reqSkuId = it._skuId ? Number(it._skuId) : undefined
  if (reqSkuId && Array.isArray(m._skus) && m._skus.length) {
    const matchedSku = m._skus.find((sk: any) => Number(sk.id) === reqSkuId)
    if (!matchedSku || matchedSku.soldOut) {
      return showToast('原规格已沽清或变更，请进点单页重新选规格', true)
    }
  }
  const had = String(it.spec || '').split(' · ')
  const specs = (m._specs || []).map((g: any) => ({ group: g.name, option: (g.options.find((op: any) => had.includes(op.name)) || g.options[0]).name }))
  // Carbon P1-2：续杯（+1 再来一杯）严格透传原明细做法快照，防止加价做法漏收钱或必选无默认做法商品报错
  const origRecipeIds: number[] = Array.isArray((it as any)._recipeOptionIds) ? (it as any)._recipeOptionIds : []
  const curRecipes: any[] = Array.isArray(m._recipes) ? m._recipes : []
  let reqRecipeIds: number[] | undefined = undefined
  if (origRecipeIds.length > 0) {
    const validOptIds = new Set<number>()
    curRecipes.forEach((g: any) => { (g.options || []).forEach((o: any) => validOptIds.add(Number(o.id))) })
    if (!origRecipeIds.every((id) => validOptIds.has(id))) {
      return showToast('原做法已变更，请进点单页重新选择', true)
    }
    // 同时校验是否新增了未包含在原快照中的必选做法组
    const pickedSet = new Set(origRecipeIds)
    const missingReq = curRecipes.some((g: any) => g.required && !(g.options || []).some((o: any) => pickedSet.has(Number(o.id))))
    if (missingReq) {
      return showToast('原做法已变更，请进点单页重新选择', true)
    }
    reqRecipeIds = origRecipeIds
  } else if (curRecipes.length > 0) {
    if (curRecipes.some((g: any) => g.required)) {
      return showToast('该商品需先选必选做法，请进点单页选择', true)
    }
    reqRecipeIds = []
  }
  const reqPromoterId = it._promoterId && K.productById[it._pid] && K.productById[it._pid].isPromoItem ? Number(it._promoterId) : undefined
  live.busy = true
  try {
    await Api.placeOrder(o.id, [{ productId: it._pid, skuId: reqSkuId, quantity: 1, specs, recipeOptionIds: reqRecipeIds, comboPicks: reqComboPicks, promoterId: reqPromoterId }], undefined, againRid.get())
    againRid.done()
    await refreshTables()
    reshow()
    showToast(`已续单：${it.name} ×1`)
  } catch (e: any) { if (e && e.code === Api.REQUEST_ID_REUSED) againRid.done(); fail(e) } finally { live.busy = false }
}

// 赠酒：整行送掉。超了本班额度、没有赠送权限，后端会拦，照后端的话提示
export const giftRid = ridKeeper()
export async function giftItem(itemUid: string) {
  if (live.busy) return
  const { it } = activeItem(itemUid)
  if (!it || it.gifted) return
  live.busy = true
  try {
    await Api.giftItem(it._id, it.qty, '赠酒', giftRid.get())
    giftRid.done()
    await refreshTables()
    ;(state as any).tdTargetTab = 2
    reshow()
    const q = await Api.getGiftQuota().catch(() => null)
    showToast(q && q.left != null ? `已赠送 ${it.name} · 余赠额 ${fmt(yuan(q.left))}` : `已赠送 ${it.name}`)
  } catch (e: any) {
    if (e && e.code === Api.REQUEST_ID_REUSED) giftRid.done()
    if (e && e.code === Api.GIFT_CAP_EXCEEDED) {
      const o = ord(state.activeTableId as any)
      const ids = [it._id]
      uni.showModal({
        title: '本班赠送额度不足',
        content: `${e.msg || '超出本班赠送额度'}\n\n是否直接提交「超额赠送审批」，由店长/老板审核后生效？`,
        confirmText: '提交审批',
        cancelText: '取消',
        success: async (res) => {
          if (res.confirm && o && !live.busy) {
            live.busy = true
            try {
              await Api.submitOverGiftRequest({ orderId: o.id, itemIds: ids, reason: '超额赠送申请' })
              await refreshTables()
              Api.getApprovalSummary().then((s) => { (state as any).approvalSummary = s }).catch(() => {})
              reshow()
              showToast('已提交超额赠送审批，请等待审核')
            } catch (err) { fail(err) } finally { live.busy = false }
          }
        },
      })
      return
    }
    fail(e)
  } finally { live.busy = false }
}

// 0.8.0 #2 批量赠送多个商品（原子校验本班赠额）
export async function giftItems(itemUids: string[]) {
  if (live.busy || !Array.isArray(itemUids) || !itemUids.length) return
  const targets = itemUids.map((u) => activeItem(u).it).filter((it: any) => it && !it.gifted && !it.paidOnline && !it.isGroupPkg && !it.voided && !it.pendingVoid && it._id)
  if (!targets.length) return showToast('所选商品无法赠送', true)
  live.busy = true
  try {
    await Api.giftItems(targets.map((it: any) => it._id), '赠酒', giftRid.get())
    giftRid.done()
    await refreshTables()
    ;(state as any).tdTargetTab = 2
    reshow()
    const q = await Api.getGiftQuota().catch(() => null)
    const tip = targets.length === 1 ? `已赠送 ${targets[0].name}` : `已批量赠送 ${targets.length} 项商品`
    showToast(q && q.left != null ? `${tip} · 余赠额 ${fmt(yuan(q.left))}` : tip)
  } catch (e: any) {
    if (e && e.code === Api.REQUEST_ID_REUSED) giftRid.done()
    if (e && e.code === Api.GIFT_CAP_EXCEEDED) {
      const o = ord(state.activeTableId as any)
      const ids = targets.map((it: any) => it._id)
      uni.showModal({
        title: '本班赠送额度不足',
        content: `${e.msg || '超出本班赠送额度'}\n\n是否直接提交「超额赠送审批」，由店长/老板审核后生效？`,
        confirmText: '提交审批',
        cancelText: '取消',
        success: async (res) => {
          if (res.confirm && o && !live.busy) {
            live.busy = true
            try {
              await Api.submitOverGiftRequest({ orderId: o.id, itemIds: ids, reason: '超额赠送申请' })
              await refreshTables()
              Api.getApprovalSummary().then((s) => { (state as any).approvalSummary = s }).catch(() => {})
              reshow()
              showToast('已提交超额赠送审批，请等待审核')
            } catch (err) { fail(err) } finally { live.busy = false }
          }
        },
      })
      return
    }
    fail(e)
  } finally { live.busy = false }
}

// 退品：0.9.2 #6 走统一权限分流接口（无权挂审标「审」；有退品权直接退标「退」；有退款权确认后一步原路退款）
export const voidRid = ridKeeper()
export async function confirmVoidOrRefund(
  itemUid: string,
  reason: string,
  _isRefund: boolean,
  opts?: { autoRefund?: boolean; refundSplits?: { paymentId: number; amount: number }[] },
) {
  if (live.busy) return
  const { it } = activeItem(itemUid)
  if (!it || it.voided) return
  live.busy = true
  try {
    const res = await Api.submitVoidRequest({
      itemId: it._id,
      quantity: it.qty,
      reason,
      part: it.gifted ? 'gift' : 'charged',
      requestId: voidRid.get(),
      autoRefund: !!(opts && opts.autoRefund),
      refundSplits: opts && opts.refundSplits && opts.refundSplits.length ? opts.refundSplits : undefined,
    })
    voidRid.done()
    await refreshTables()
    reshow()
    if (res && res.mode === 'voided_refunded') {
      showToast(`已退品「${it.name}」并原路退款 ${fmt(yuan(Number(res.refundedAmount || 0)))}`)
    } else if (res && res.mode === 'voided') {
      if (it.isGroupPkg && it.paidOnline) {
        uni.showModal({
          title: '团购退品已自动冲券',
          content: '本系统已自动退回该团购套餐与团购券记录。请务必前往美团 / 抖音商家后台同步撤销该团购验券！',
          showCancel: false,
          confirmText: '我知道了',
        })
      } else {
        showToast(`已直接退品：${it.name}（已标「退」）`)
      }
    } else {
      showToast(`已提交退品审批：${it.name}（标「审」，审核同意后生效）`, true)
    }
  } catch (e: any) { if (e && e.code === Api.REQUEST_ID_REUSED) voidRid.done(); fail(e) } finally { live.busy = false }
}

// 0.8.0 #5 查询本桌可原路退款的收款流水（支持组合结账分渠道手动退款）
export async function loadOrderPaymentsForRefund(orderId: number) {
  const info = await Api.getPayInfo(orderId)
  const overpaidYuan = Math.max(0, yuan(-(info.normalDue || 0)))
  const METHOD_LABEL: Record<number, string> = { 1: '微信支付', 2: '支付宝', 3: '现金', 4: '团购券', 5: '会员卡' }
  const payments = (info.payments || [])
    .filter((p: any) => p.status === 1 && p.method !== 4 && (p.amount - (p.refundedAmount || 0)) > 0)
    .map((p: any) => ({
      id: p.id,
      method: p.method,
      label: p.payMethodName || METHOD_LABEL[p.method] || '其他支付',
      amount: yuan(p.amount),
      refunded: yuan(p.refundedAmount || 0),
      refundable: yuan(p.amount - (p.refundedAmount || 0)),
    }))
  return { orderId, tableNo: info.tableNo || '', overpaidYuan, payments }
}

// 0.8.0 #5 手动分渠道原路退款（组合结账逐笔退回原支付方式）
export const manualRefundRid = ridKeeper()
export async function commitManualRefunds(orderId: number, picks: { paymentId: number; amountYuan: number; label: string }[], reason: string) {
  if (live.busy || !orderId) return false
  const valid = (picks || []).filter((x) => Number(x.amountYuan) > 0)
  if (!valid.length) { showToast('请填写要退回的金额', true); return false }
  live.busy = true
  let doneSum = 0
  try {
    const rsn = String(reason || '').trim() || '退品手动原路退款'
    for (const p of valid) {
      await Api.refund(p.paymentId, fen(p.amountYuan), rsn, manualRefundRid.get())
      manualRefundRid.done()
      doneSum = Math.round((doneSum + Number(p.amountYuan)) * 100) / 100
    }
    await refreshTables()
    reshow()
    showToast(`已手动原路退款 ${fmt(doneSum)} · 可正常清台`)
    return true
  } catch (e: any) {
    if (e && e.code === Api.REQUEST_ID_REUSED) manualRefundRid.done()
    if (doneSum > 0) showToast(`已退 ${fmt(doneSum)}，余下部分请重试`, true)
    else fail(e)
    await refreshTables().catch(() => {})
    return false
  } finally { live.busy = false }
}

// 0.8.0 #4 / 1.5.0 #6a 桌台充值页签撤销充值订单（余额足够即可撤，当营业日未日结）
export const tableUndoTopupRid = ridKeeper()
export async function undoTableTopups(txnIds: number[], reason?: string) {
  if (live.busy || !Array.isArray(txnIds) || !txnIds.length) return false
  live.busy = true
  let cnt = 0
  try {
    for (const id of txnIds) {
      await Api.memberTopupUndo(id, reason || '台面撤销充值', tableUndoTopupRid.get())
      tableUndoTopupRid.done()
      cnt++
    }
    await refreshTables()
    if (state.role === 'boss') {
      refreshBoard().catch(() => {})
      if ((state as any).teamRank) loadTeamRank().catch(() => {})
    }
    reshow()
    showToast(`已撤销 ${cnt} 笔充值订单 · 余额与提成已同步冲回`)
    return true
  } catch (e: any) {
    if (e && e.code === Api.REQUEST_ID_REUSED) tableUndoTopupRid.done()
    if (cnt > 0) showToast(`已撤销 ${cnt} 笔，其余因余额不足或状态变更未撤销`, true)
    else fail(e)
    await refreshTables().catch(() => {})
    return false
  } finally { live.busy = false }
}

// 1.5.0 #6b 充值单转单至其他在桌订单
export async function transferTopupToTable(srcTid: string, txnId: number, targetTid: string, orderNo5?: string) {
  if (live.busy || !txnId) return false
  const targetOrd = (K.ordersByNo[targetTid] || [])[0]
  if (!targetOrd || !targetOrd.id) {
    showToast('目标桌台当前无在桌订单，无法转入充值单', true)
    return false
  }
  live.busy = true
  try {
    await Api.transferTopupTable(txnId, targetOrd.id)
    await refreshTables()
    ;(state as any).activeTableId = srcTid
    ;(state as any).tdTargetTab = 1
    reshow()
    showToast(`已将充值单 ${orderNo5 || ''} 转至 ${targetTid}`)
    return true
  } catch (e) {
    fail(e)
    return false
  } finally { live.busy = false }
}

// 1.5.0 #6c/#6d 修改充值单下单人或业绩归属
export async function updateTopupStaffNow(txnId: number, payload: { operatorId?: number; staffId?: number }) {
  if (live.busy || !txnId) return false
  live.busy = true
  try {
    await Api.updateTopupStaff({ txnId, ...payload })
    await refreshTables()
    if (payload.staffId != null && state.role === 'boss') {
      refreshBoard().catch(() => {})
      if ((state as any).teamRank) loadTeamRank().catch(() => {})
    }
    ;(state as any).tdTargetTab = 1
    reshow()
    showToast(payload.staffId != null ? '已更新充值单业绩归属' : '已更新充值单下单人')
    return true
  } catch (e) {
    fail(e)
    return false
  } finally { live.busy = false }
}

// 转台、并台、联台
export async function executeTableRelation(mode: string, targetId: string) {
  if (live.busy) return
  if (mode === 'transfer' || mode === 'merge') {
    ;(tmp as any).returnToPendingCash = null
    ;(tmp as any).returnToWorkClearBoard = null
  }
  const srcId = state.activeTableId as any
  const o = ord(srcId)
  if (!o) return
  live.busy = true
  try {
    let targetOrderId = o.id
    if (mode === 'transfer') {
      const dst = K.tableByNo[targetId]
      if (!dst) return
      await Api.moveOrder(o.id, dst.id)
      targetOrderId = o.id
    } else {
      const to = ord(targetId)
      if (!to) return
      targetOrderId = to.id
      if (mode === 'link') await Api.linkOrders(o.id, to.id)
      else await Api.mergeOrder(o.id, to.id)
    }
    await refreshTables()
    if (mode === 'transfer') {
      // 0.9.1 #24 转台后回到桌台界面
      ;(state as any).activeTableId = targetId
      state.activeSubBillIdx = 0
      closeOverlay()
      ;(state as any).subScreen = null
      ;(state as any).tab = 'tables'
      showToast(`已从 ${srcId} 转台至 ${targetId}`)
      return
    }
    if (mode !== 'link') {
      const landed = (state.tables || []).find((x: any) => x.subBills && x.subBills[0] && x.subBills[0]._orderId === targetOrderId)
      ;(state as any).activeTableId = landed ? landed.id : targetId
      state.activeSubBillIdx = 0
    }
    reshow()
    showToast(mode === 'link' ? `${srcId} 与 ${targetId} 已建立双向联台` : `${srcId} 已并入 ${targetId}`)
  } catch (e) { fail(e); refreshTables().catch(() => {}) } finally { live.busy = false }
}

// 0.9.1 #25 单笔转单：把本桌某一轮订单（batchId）转到另一张在座桌台或空台
export async function transferOrderBatch(srcTid: string, batchId: number | null, _batchNo: number | null, orderNo5: string, targetId: string) {
  if (live.busy) return
  if (!batchId) return showToast('未找到可转单的订单编号，请刷新重试', true)
  const targetOrd = ord(targetId)
  const targetTbl = K.tableByNo[targetId]
  if (!targetOrd && !targetTbl) return showToast('目标桌台不可用', true)
  live.busy = true
  try {
    await Api.transferOrderBatch({
      batchId,
      targetOrderId: targetOrd ? targetOrd.id : undefined,
      targetTableId: targetOrd ? undefined : targetTbl.id,
    })
    await refreshTables()
    ;(state as any).activeTableId = srcTid
    state.activeSubBillIdx = 0
    reshow()
    showToast(`已将单号 ${orderNo5 || ''} 转至 ${targetId}`)
  } catch (e) { fail(e); refreshTables().catch(() => {}) } finally { live.busy = false }
}

// ---------- 搭台 ----------
export async function tableOp(run: () => Promise<any>, done: string, after?: () => void) {
  if (live.busy) return
  live.busy = true
  try { await run(); await refreshTables(); if (after) after(); reshow(); showToast(done) } catch (e) { fail(e); refreshTables().catch(() => {}) } finally { live.busy = false }
}
export function addSubBill() {
  const tid = state.activeTableId as any, o = (K.ordersByNo[tid] || [])[0]
  if (!o) return
  return tableOp(() => Api.openSub(o.id), '已新增拼台子单', () => { state.activeSubBillIdx = 0 })
}

// 0.8.0 #12 拼台等同开台：带新选营销、人数、称呼、手机号、低消、备注、顺手取酒创建独立拼台子单并生成主界面独立卡片
export async function confirmSubOpenTable(tid: string, goOrder = false) {
  if (live.busy) return
  const o = (K.ordersByNo[tid] || [])[0]
  if (!o) return showToast('未找到原桌订单', true)
  const f: any = state.openForm
  const isWalkIn = !f.staff || f.staff === '自来客'
  const staffId = isWalkIn ? null : (K.staffByName[f.staff] || null)
  const digits = String(f.phone || f.tail || '').replace(/\D/g, '')
  const tail = digits.length >= 4 ? digits.slice(-4) : ''
  const rPhone = /^1\d{10}$/.test(digits) ? digits : undefined
  const cname = String(f.customerName || '').trim()
  const remark = String(f.remark || '').trim()
  live.busy = true
  try {
    const newOrderId = await Api.openSub(o.id, {
      guests: Math.max(1, Number(f.guests) || 2),
      updateStaff: true,
      staffId,
      customerName: cname || undefined,
      customerTail: tail || undefined,
      reservePhone: rPhone,
      minSpend: f.minSpend ? fen(f.minSpend) : 0,
      remark: remark || undefined,
    })
    if (remark) saveOrderRemark(newOrderId, remark)
    const takeKeys = new Set<string>(Array.isArray(f.takeOutSlots) ? f.takeOutSlots : [])
    const matched: any[] = Array.isArray(f.matchedLockers) ? f.matchedLockers : []
    const toTake = matched.filter((l: any) => l && l._id && !l.inUseTable && takeKeys.has(String(l._id || l.slot)))
    for (const l of toTake) {
      await Api.useWineAt(l._id, newOrderId).catch(() => {})
    }
    await refreshTables()
    if (toTake.length) await refreshLockers().catch(() => {})
    const createdCard = state.tables.find((x: any) => (x.subBills || []).some((sb: any) => sb._orderId === newOrderId))
    const newId = createdCard ? createdCard.id : tid
    closeOverlay()
    ;(state as any).activeTableId = newId
    state.activeSubBillIdx = 0
    if (goOrder) {
      state.orderDraft = []
      ;(state as any).subScreen = 'ordering'
    } else {
      ;(state as any).subScreen = null
      state.tab = 'tables'
    }
    const staffTxt = isWalkIn ? '自来客' : f.staff
    showToast(`已生成拼台 ${newId} · 营销 ${staffTxt}`)
  } catch (e) { fail(e); refreshTables().catch(() => {}) } finally { live.busy = false }
}
export function mergeSubBills() {
  const tid = state.activeTableId as any, l = K.ordersByNo[tid] || []
  if (l.length < 2) return showToast('这桌没有拼台账单', true)
  return tableOp(() => Api.mergeSubs(l[0].id), '已合并全部拼台账单', () => { state.activeSubBillIdx = 0 })
}
export function removeEmptySubBill(idx: number) {
  const o = (K.ordersByNo[state.activeTableId as any] || [])[idx]
  if (!o) return
  return tableOp(() => Api.cancelOrder(o.id), '已取消空拼台', () => { state.activeSubBillIdx = 0 })
}
// 单上的酒都付过了（按品分账、扫码已付、全送掉），应收是 0：直接结清，不用走一遍 ¥0 的结账
export async function finishAlreadyPaidSubBill() {
  const tid = state.activeTableId as any, o = ord(tid)
  if (!o || live.busy) return
  ;(tmp as any).returnToPendingCash = null
  ;(tmp as any).returnToWorkClearBoard = null
  live.busy = true
  try {
    // 1.5.0 Slice 1（Carbon P1-1 + P1-R1）：复台在桌单（reopened）与预订定金抵满桌（depositAmount>0）主动点「清台」走 Api.settle(o.id, true) 重结离桌
    // （clearOrder 刻意屏蔽反结账/定金防一键清台后台误清，且 settle(clearTable=true) 已补齐同源门禁）；其余全部统一走 Api.clearOrder(o.id)
    if (!o.settled && (o.reopened || (Number(o.depositAmount) || 0) > 0)) {
      await Api.settle(o.id, true)
    } else {
      await Api.clearOrder(o.id)
    }
    await refreshTables()
    const t = state.tables.find((x: any) => x.id === tid)
    if (t && t.status === 'sharing') { closeOverlay(); showToast(`${tid} 主单已清台 · 当前拼台中（桌台仍占用）`) }
    else if (t && t.status !== 'pending_clear' && t.status !== 'empty' && t.subBills.length) { state.activeSubBillIdx = 0; reshow(); showToast(`${tid} 这一张子单已付清结束（其余搭台继续在座）`) }
    else { closeOverlay(); showToast(`${tid} 已结束，桌台恢复空台`) }
  } catch (e) { fail(e) } finally { live.busy = false }
}

// ---------- 叫起、催单、待买单、认领 ----------
export async function itemOp(itemUid: string, run: (it: any) => Promise<any>, done: (it: any) => string, alert = false) {
  if (live.busy) return
  const { it } = activeItem(itemUid)
  if (!it) return
  live.busy = true
  try { await run(it); await refreshTables(); reshow(); showToast(done(it), alert) } catch (e) { fail(e) } finally { live.busy = false }
}
export const fireHeldItem = (itemUid: string) => itemOp(itemUid, (it) => Api.fireItem(it._id), (it) => `已叫起出品：${it.name}`)
export const rushItem = (itemUid: string) => itemOp(itemUid, (it) => Api.rushItem(it._id), (it) => `已催单：${it.name}`, true)
export async function markPrecheck() {
  const tid = state.activeTableId as any
  const o = ord(tid)
  if (!o || live.busy) return
  live.busy = true
  try { await Api.setPrecheck(o.id, true); await refreshTables(); closeOverlay(); showToast(`${tid} 已打预结单`) } catch (e) { fail(e) } finally { live.busy = false }
}
export async function claimTableResponsibility(tid: string) {
  const o = ord(tid)
  if (!o || live.busy) return
  live.busy = true
  try { await Api.claimOrder(o.id); await refreshTables(); showToast(`已认领 ${tid} · 本桌业绩归属 ${me.nickname}`) } catch (e) { fail(e) } finally { live.busy = false }
}

// ---------- 顶部实时任务（店员）----------
export const CTA: Record<string, string> = { call: '我来送', wine: '我来取', gift: '我来送', qr_known: '查看', qr_empty: '认领本桌' }
export const seenKnown = new Set<number>()
let chimeGen = -1
const seenChime = new Set<number>()
export async function refreshLive() {
  const gen = sessionGen()
  const list = await Api.getLiveList()
  if (gen !== sessionGen() || !live.on) return
  // 前台新单轻提醒音（4A：默认关、遵守静音键、首轮初始化不响旧单，仅对后续新到达的扫码/呼叫响轻音）
  if (chimeGen !== gen) {
    chimeGen = gen
    seenChime.clear()
    list.forEach((e) => seenChime.add(e.id))
  } else {
    let hasFresh = false
    list.forEach((e) => {
      if (!seenChime.has(e.id)) {
        seenChime.add(e.id)
        hasFresh = true
      }
    })
    if (hasFresh) playNewOrderChime()
  }
  // 原型里只分两种样子：qr_known（银色，只提示）和别的（绯红，要人去办）
  // 熟桌扫码加单只是个提示（酒已经出了、钱已经付了）：0.6.1 起不在桌台页顶上占地方，取到就替它划掉（每条只划一次），不进任务列表
  list.filter((e) => e.kind === 'qr_known' && !seenKnown.has(e.id)).forEach((e) => { seenKnown.add(e.id); Api.handleLive(e.id).catch(() => {}) })
  ;(state as any).liveEvents = list.filter((e) => e.kind !== 'qr_known').map((e) => ({ id: 'e' + e.id, _id: e.id, _kind: e.kind, _ref: e.refId, kind: e.kind === 'qr_known' ? 'qr_known' : e.kind === 'qr_empty' ? 'qr_empty' : 'runner', table: e.tableNo, title: e.title, sub: e.sub || '', cta: CTA[e.kind] || '查看' }))
}
export async function handleLiveEvent(evId: string) {
  const ev: any = state.liveEvents.find((e: any) => e.id === evId)
  if (!ev || live.busy) return
  live.busy = true
  try {
    const mine = await Api.handleLive(ev._id)
    await refreshLive()
    if (!mine) return showToast('同事已经接了这一条', true)
    if (ev._kind === 'wine') {
      // 申请取存酒：直达那一瓶的酒柜黑卡
      await refreshLockers()
      const l: any = state.lockers.find((x: any) => x._id === ev._ref)
      if (l) { (tmp as any).verifyPhone = ''; (tmp as any).keepRemain = Math.max(1, l.remain - 2); openOverlay('LockerCardModal', { slot: l.slot }); showToast(`已接单 · 正在核验 ${l.slot} 取酒`) }
      else showToast('这瓶酒已经取走或者作废了', true)
    } else if (state.tables.some((t: any) => t.id === ev.table && t.subBills.length)) {
      // 呼叫服务、扫码加单：直达那张桌
      (state as any).activeTableId = ev.table; state.activeSubBillIdx = 0; state.selectedItemUid = null
      ;(state as any).highlightedItemUid = ev._ref && ev._kind !== 'call' ? 'i' + ev._ref : null // 扫码加单、赠酒：把那一行标出来
      openOverlay('TableDetailSheet', {})
      if (ev._kind !== 'qr_known') showToast(`已接单 · ${ev.title}`)
    } else showToast(`已接单 · ${ev.title}`)
  } catch (e) { fail(e) } finally { live.busy = false }
}

// ---------- 预订锁台和定金 ----------
// 今晚是哪个营业日：现在往前推 6 小时的日期（过了零点、早上 6 点以前还算前一天），跟后端同一个算法
export function todayStr() {
  const d = new Date(Date.now() - 6 * 3600 * 1000)
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
}
export const dayLabel = (date: string, today?: boolean, overdue?: boolean) => {
  if (today) return '今晚'
  const a = String(date || '').split('-')
  const md = a.length === 3 ? `${Number(a[1])}月${Number(a[2])}日` : ''
  return overdue ? `${md}（已过期未处理）` : md
}
// 取回来的预订分两处用：今晚的记在 K.reserveByNo 上（桌台那一格画成锁台），全部的放进 state.reservations（"订台管理"那一页）
export function setReservations(list: any[]) {
  K.reserveByNo = {}
  ;(list || []).forEach((r) => { if (r.today !== false) K.reserveByNo[r.tableNo] = r })
  state.reservations = (list || []).map((r) => ({
    id: r.id,
    tableId: r.tableId,
    table: r.tableNo,
    name: r.name || '',
    phone: r.phone || '',
    phoneTail: r.phoneTail || '',
    guests: r.guests,
    time: r.arriveTime,
    date: r.reserveDate || '',
    dateLabel: dayLabel(r.reserveDate, r.today !== false, !!r.overdue),
    today: r.today !== false,
    overdue: !!r.overdue,
    deposit: yuan(r.deposit),
    staffId: r.staffId || null,
    staff: r.staffName || '',
    remark: r.remark || '',
  }))
}
export async function refreshReservations() {
  setReservations(await Api.getReservations().catch(() => [] as any[]))
}
// 新建预订的入口在空台面板里（原型没有这个入口，用户 2026-12-09 定的放这）：人数、负责员工、低消用面板上面选的，另填称呼、到店时间、定金
export const reserveRid = ridKeeper()
export async function createReservation(tid: string) {
  if (live.busy) return
  const f: any = state.openForm, t = K.tableByNo[tid]
  if (!t) return
  // 0.9.5 #5 称呼、手机号都选填；手机号填了就得是 11 位或 4 位尾号（4 位尾号到店开台记成熟客尾号）
  const name = String(f.customerName || f.reserveName || '').trim()
  const digits = String(f.phone || f.tail || '').replace(/\D/g, '')
  if (!(digits === '' || /^\d{4}$/.test(digits) || /^1\d{10}$/.test(digits))) return showToast('手机号请填 11 位或 4 位尾号，也可不填', true)
  const arriveTime = f.reserveTime || '21:00'
  const deposit = Math.max(0, Number(f.reserveDeposit) || 0)
  const isWalkIn = !f.staff || f.staff === '自来客'
  live.busy = true
  try {
    const date = f.reserveDate && f.reserveDate >= todayStr() ? f.reserveDate : todayStr()
    const tonight = date === todayStr()
    const remark = String(f.remark || '').trim()
    await Api.createReservation({ tableId: t.id, name: name || undefined, phone: digits || undefined, guests: f.guests, arriveTime, reserveDate: date, deposit: fen(deposit), method: deposit > 0 ? (f.reserveMethod === 'ali' ? 2 : 1) : undefined, staffId: isWalkIn ? undefined : (K.staffByName[f.staff] || undefined), minSpend: f.minSpend ? fen(f.minSpend) : undefined, remark: remark || undefined, requestId: reserveRid.get() })
    reserveRid.done()
    await refreshTables()
    closeOverlay()
    if (tonight) showToast(deposit > 0 ? `${tid} 已锁台 · 预收定金 ${fmt(deposit)}` : `${tid} 已锁台`)
    else showToast(`已记下 ${tid} ${dayLabel(date)}的预订${deposit > 0 ? ' · 预收定金 ' + fmt(deposit) : ''} · 当天才锁台`)
  } catch (e: any) { if (e && e.code === Api.REQUEST_ID_REUSED) reserveRid.done(); fail(e); refreshTables().catch(() => {}) } finally { live.busy = false }
}
export async function updateReservationInfo(tid: string, staffName: string, remark: string) {
  const r = K.reserveByNo[tid]
  if (!r || live.busy) return
  const isWalkIn = !staffName || staffName === '自来客'
  const staffId = isWalkIn ? null : (K.staffByName[staffName] || null)
  live.busy = true
  try {
    await Api.updateReservation({ id: r.id, updateStaff: true, staffId, remark: String(remark || '').trim() })
    await refreshTables()
    showToast(`${tid} 预订信息已保存`)
  } catch (e) { fail(e); refreshTables().catch(() => {}) } finally { live.busy = false }
}
export async function moveReservationToTable(tid: string, targetTableNo: string) {
  const r = K.reserveByNo[tid]
  const dst = K.tableByNo[targetTableNo]
  if (!r || !dst || live.busy) return
  live.busy = true
  try {
    await Api.moveReservation(r.id, dst.id)
    await refreshTables()
    openOverlay('ReservedTableSheet', { tid: targetTableNo })
    showToast(`预订已从 ${tid} 转至 ${targetTableNo}`)
  } catch (e) { fail(e); refreshTables().catch(() => {}) } finally { live.busy = false }
}
export async function arriveReservedTable(tid: string) {
  const r = K.reserveByNo[tid]
  if (!r || live.busy) return
  live.busy = true
  try {
    await Api.arriveReservation(r.id)
    await refreshTables()
    closeOverlay()
    ;(state as any).activeTableId = tid; state.activeSubBillIdx = 0; state.selectedItemUid = null
    openOverlay('TableDetailSheet', {})
    showToast(`${tid} 已到店开台 · 含预收 ${fmt(yuan(r.deposit))}`)
  } catch (e) { fail(e); refreshTables().catch(() => {}) } finally { live.busy = false }
}
export async function cancelReservation(tid: string, mode: string) {
  const r = K.reserveByNo[tid]
  if (!r || live.busy) return
  const forfeit = mode === 'forfeit'
  live.busy = true
  try {
    await Api.cancelReservation(r.id, forfeit)
    await refreshTables()
    closeOverlay()
    if (forfeit && r.deposit > 0) showToast(`${tid} 已取消预订 · 没收定金 ${fmt(yuan(r.deposit))} 计入实收`, true)
    else showToast(r.deposit > 0 ? `${tid} 已取消预订 · 定金 ${fmt(yuan(r.deposit))} 请原路退回客人` : `${tid} 已取消预订`)
  } catch (e) { fail(e); refreshTables().catch(() => {}) } finally { live.busy = false }
}

// 订台管理那一页：按预订的编号处理（今晚的、以后的、过了期的都能点）
export async function arriveReservation(rid: number) {
  const r = (state.reservations || []).find((x: any) => x.id === rid)
  if (!r || live.busy) return
  live.busy = true
  try {
    await Api.arriveReservation(rid)
    await refreshTables()
    state.subScreen = null; state.tab = 'tables'
    ;(state as any).activeTableId = r.table; state.activeSubBillIdx = 0; state.selectedItemUid = null
    openOverlay('TableDetailSheet', {})
    showToast(`${r.table} 已到店开台${r.deposit > 0 ? ' · 含预收 ' + fmt(r.deposit) : ''}`)
  } catch (e) { fail(e); refreshTables().catch(() => {}) } finally { live.busy = false }
}
export async function editReservationById(body: {
  id: number
  name?: string
  updatePhone?: boolean
  phone?: string
  guests?: number
  arriveTime?: string
  updateStaff?: boolean
  staffName?: string
  remark?: string
  targetTableNo?: string
}): Promise<boolean> {
  if (!body || !body.id || live.busy) return false
  const wantStaff = !!body.updateStaff
  const isWalkIn = !body.staffName || body.staffName === '自来客'
  const staffId = isWalkIn ? null : (K.staffByName[body.staffName || ''] || null)
  if (wantStaff && !isWalkIn && staffId == null) {
    showToast('所选营销信息尚未同步，请稍后重试', true)
    return false
  }
  const targetTbl = body.targetTableNo ? K.tableByNo[body.targetTableNo] : null
  if (body.targetTableNo && !targetTbl) {
    showToast('目标桌台信息尚未同步，请稍后重试', true)
    return false
  }
  live.busy = true
  try {
    await Api.updateReservation({
      id: body.id,
      name: body.name,
      updatePhone: !!body.updatePhone,
      phone: body.updatePhone ? body.phone : undefined,
      guests: body.guests,
      arriveTime: body.arriveTime,
      updateStaff: wantStaff,
      staffId: wantStaff ? staffId : undefined,
      remark: body.remark != null ? String(body.remark).trim() : undefined,
      targetTableId: targetTbl ? targetTbl.id : undefined,
    })
    await refreshTables()
    showToast('预订信息已保存')
    return true
  } catch (e) {
    fail(e)
    refreshTables().catch(() => {})
    return false
  } finally { live.busy = false }
}

export async function loadClearBoard() {
  if (!live.on) {
    const clearable = (state.tables || [])
      .filter((t: any) => t.status === 'pending_clear')
      .map((t: any) => ({
        tableId: t._id || 0,
        tableNo: t.id,
        areaName: t.area || '',
        orderIds: [],
        orderCount: 1,
        splitCount: 0,
        totalAmount: 0,
        guestLabel: t.vipHint || '账单已结清',
        staffName: t.staff || '',
      }))
    const blocked = (state.tables || [])
      .filter((t: any) => ['occupied', 'precheck', 'claim'].includes(t.status))
      .map((t: any) => ({
        tableId: t._id || 0,
        tableNo: t.id,
        areaName: t.area || '',
        focusOrderId: 0,
        focusCardId: t.id,
        orderCount: (t.subBills || []).length || 1,
        paidOrderCount: 0,
        openOrderCount: (t.subBills || []).length || 1,
        unpaidAmount: 0,
        pendingApprovalCount: 0,
        blockType: 'order' as const,
        blockReason: '有订单未结算',
        guestLabel: t.vipHint || '在桌消费',
      }))
    return { clearable, blocked }
  }
  const res = await Api.getClearBoard()
  ;(state as any).clearBoardClearable = Array.isArray(res && res.clearable) ? res.clearable : []
  return res
}

export async function clearTablesBatchNow(tableIds?: number[]) {
  if (live.busy) return null
  if (!live.on) {
    ;(state.tables || []).forEach((t: any) => {
      if (t.status === 'pending_clear') { t.status = 'empty'; t.subBills = []; t.vipHint = '' }
    })
    showToast('已全部清台')
    return { clearedTables: 1, clearedOrders: 1, clearedTableNos: [], skipped: [] }
  }
  live.busy = true
  try {
    const res = await Api.clearTablesBatch(tableIds)
    await refreshTables()
    if (res.clearedTables > 0 && res.skipped && res.skipped.length > 0) {
      const skipTxt = res.skipped.slice(0, 2).map((s) => `${s.tableNo}(${s.reason})`).join('、')
      showToast(`已清 ${res.clearedTables} 桌 · 跳过 ${skipTxt}`, true)
    } else if (res.clearedTables > 0) {
      showToast(res.clearedTables === 1 && res.clearedTableNos.length ? `${res.clearedTableNos[0]} 已清台` : `已全部清台 ${res.clearedTables} 桌`)
    } else if (res.skipped && res.skipped.length > 0) {
      const s = res.skipped[0]
      showToast(`${s.tableNo} 暂不可清台：${s.reason}`, true)
    } else {
      showToast('当前没有可清的桌台')
    }
    return res
  } catch (e) {
    fail(e)
    refreshTables().catch(() => {})
    return null
  } finally { live.busy = false }
}

export async function cancelReservationById(rid: number, mode: string) {
  const r = (state.reservations || []).find((x: any) => x.id === rid)
  if (!r || live.busy) return
  const forfeit = mode === 'forfeit'
  live.busy = true
  try {
    await Api.cancelReservation(rid, forfeit)
    await refreshTables()
    if (forfeit && r.deposit > 0) showToast(`${r.table} 的预订已取消 · 没收定金 ${fmt(r.deposit)} 计入实收`, true)
    else showToast(r.deposit > 0 ? `${r.table} 的预订已取消 · 定金 ${fmt(r.deposit)} 请原路退回客人` : `${r.table} 的预订已取消`)
  } catch (e) { fail(e); refreshTables().catch(() => {}) } finally { live.busy = false }
}

// ---------- 熟客小抄 ----------
// 从桌台详情顶上的熟客那一行点进来：填过熟客的桌改口味；没填的先填尾号和称呼
export function openCustomerNote(tid: string) {
  const t: any = state.tables.find((x: any) => x.id === tid)
  if (!t) return
  const note = t._tail ? K.prefByTail[t._tail] : null
  const parts = String((note && note.pref) || '').split(' · ').map((x) => x.trim()).filter(Boolean)
  const TAGS = ['少糖', '老冰球', '少冰', '泥煤党', '零酒精']
  ;(tmp as any).cnTail = t._tail || ''
  ;(tmp as any).cnName = t._cname || (note && note.name) || ''
  ;(tmp as any).cnTags = parts.filter((x) => TAGS.includes(x))
  ;(tmp as any).cnNote = parts.filter((x) => !TAGS.includes(x)).join(' ').slice(0, 15)
  openOverlay('CustomerNoteModal', { tid, bound: !!t._tail })
}
export async function saveCustomerNote(tid: string) {
  if (live.busy) return
  const tail = String((tmp as any).cnTail || '').trim()
  if (!/^\d{4}$/.test(tail)) return showToast('请填手机尾号 4 位', true)
  const name = String((tmp as any).cnName || '').trim()
  const pref = [...((tmp as any).cnTags || []), String((tmp as any).cnNote || '').trim().slice(0, 15)].filter(Boolean).join(' · ')
  const o = ord(tid)
  live.busy = true
  try {
    await Api.saveCustomerNote({ tail, name: name || undefined, pref, orderId: o ? o.id : undefined })
    await refreshTables()
    ;(state as any).activeTableId = tid
    openOverlay('TableDetailSheet', {})
    showToast(pref ? `已记下：${name || '尾号 ' + tail} · ${pref}` : `已记下熟客 ${name || '尾号 ' + tail}`)
  } catch (e) { fail(e) } finally { live.busy = false }
}
