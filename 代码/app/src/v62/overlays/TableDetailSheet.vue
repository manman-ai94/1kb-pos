<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.3 已开台桌台详情：
// - 顶排：桌台号 + 转台 / 拼台 / 并台 + 关闭
// - 翻台/拼台多账单切换条（同桌今晚翻台旧单 + 当前拼台子单清晰隔离，旧单只读防误改）
// - 6 分类带金额/数量：消费 / 充值 / 赠送 / 后结 / 存酒 / 取酒（去掉「订单」二字）
// - 底部主栏：点单 / 清台 + 3 排按钮（退品/换品、团购核销/赠送/充值、存酒/取酒）
import { computed, ref, watch } from 'vue'
import { state as coreState, tmp as coreTmp, fmt, showToast, closeOverlay, openOverlay, tableTotalSpend, subBillUnpaid } from '../core'
import { itemUnitQty } from '../fmt'
import {
  claimTableResponsibility, finishAlreadyPaidSubBill, removeEmptySubBill, cancelActiveTable,
  giftItems, promptVoidOrRefund, declineCrossTableGift,
  openTargetTablePicker, openBatchTransferPicker, openTopupTransferPicker, addSubBill, openEditTableSheet, updateBatchOrderedBy, updateTopupStaffNow,
  canVoidDirect, canRefundDirect, reviewVoidItem, openManualRefundModal, undoTableTopups,
  openGrouponScanModal, openReopenTableModal, cancelPrepayBatchNow,
} from '../logic/tables'
import { buildStaffChoices, filterStaffChoices, type StaffChoice } from '../logic/staffSearch'
import { quickBottleCheckInFromTable, openLockerCardModal } from '../logic/lockers'
import { openMemberSheet } from '../logic/member63'
import { openOrderDetailModal } from '../logic/orders'
import { startOrdering } from '../logic/ordering'
import { startCheckout } from '../logic/checkout'
import { live as liveOn, live, memberCanUndo, openCustomerNote, loadQrDue, cancelSwapDiffItem, reviewApprovalCenter, loadOrderDetailExtra, refreshTables, refreshOrders, revokeOnTableCreditNow, changeOnTablePaymentMethodNow, fetchPayMethods } from '../live'
import { checkPrepayCancel, getPayInfo, getWineOrderItems, waiveMinSpend } from '@/api/bar'
import { me } from '@/utils/session'
import { openStaffQrPaySheet, openPendingCashSheet, canCash } from '../logic/tables63'
import { parseDateMs } from '../logic/couponCombo'

const state = coreState as any
const tmp = coreTmp as any
const hideOrderAmt = computed(() => !!(liveOn.on && !me.perms.owner && me.perms.extPerms && me.perms.extPerms.hideOrderAmount))
const hideTopupAmt = computed(() => !!(liveOn.on && !me.perms.owner && me.perms.extPerms && me.perms.extPerms.hideTopupAmount))
const hideGiftAmt = computed(() => !!(liveOn.on && !me.perms.owner && me.perms.extPerms && me.perms.extPerms.hideGiftAmount))
const canStoreWine = computed(() => !liveOn.on || !!(me.owner || !me.perms || !me.perms.extPerms || me.perms.extPerms.tableWineStore !== false))
const canStoreOtherWine = computed(() => (liveOn.on
  ? !!(me.owner || (me.perms && me.perms.extPerms && me.perms.extPerms.tableWineStore !== false && me.perms.extPerms.tableWineStoreOther === true))
  : state.role === 'boss'))
const storeOtherConfirmOpen = ref(false)
const storeLoading = ref(false)

watch(() => [state.activeTableId, state.activeSubBillIdx], () => {
  storeOtherConfirmOpen.value = false
})

function confirmEnterOtherStore() {
  storeOtherConfirmOpen.value = false
  startOrdering('store', { storeScope: 'other' })
}

// 1.0.1 PM-Bug#2 + 1.0.4 #1：优先按待收现金返回栈回跳，其次若从「待清台总览」跳转进来则返回待清台总览并自动刷新
function closeTableDetail() {
  state.highlightedItemUid = null
  tmp._tdReturnState = null
  const ret = tmp.returnToPendingCash
  if (ret && ret.tid && ret.tid === state.activeTableId) {
    tmp.returnToPendingCash = null
    tmp.returnToWorkClearBoard = null
    openPendingCashSheet(ret.only != null ? ret.only : undefined, ret.initKey != null ? ret.initKey : undefined)
    return
  }
  tmp.returnToPendingCash = null
  const wcb = tmp.returnToWorkClearBoard
  if (wcb && wcb.mode === 'table' && wcb.tid === state.activeTableId) {
    tmp.returnToWorkClearBoard = null
    closeOverlay()
    state.subScreen = null
    state.tab = 'workbench'
    openOverlay('WorkClearBoardModal', {})
    return
  }
  tmp.returnToWorkClearBoard = null
  closeOverlay()
}

const t = computed(() => state.tables.find((x: any) => x.id === state.activeTableId))
const sb = computed(() => (t.value ? t.value.subBills[state.activeSubBillIdx] || t.value.subBills[0] : null))
const spend = computed(() => (t.value ? tableTotalSpend(t.value) : 0))
const unpaid = computed(() => (sb.value ? subBillUnpaid(sb.value) : 0))
// 0.8.0 #5 退品审核后产生的待退金额（>0 时禁止清台，必须先手动按原支付方式退清）
const overpaidAmt = computed(() => Math.max(0, Number((sb.value && sb.value._overpaid) || 0)))
const hasOverpaidFlag = computed(() => overpaidAmt.value > 0 || !!(sb.value && sb.value._hasOverpaid))
// P1-1：真数据下低消差额严格以服务端 BarMinSpendService（整桌搭台口径）为准
const minGap = computed(() => {
  if (!t.value) return 0
  if (liveOn.on && sb.value && sb.value._minDiff != null) return Math.max(0, Number(sb.value._minDiff) || 0)
  return Math.max(0, t.value.minSpend - spend.value)
})
const hasMinDiffFlag = computed(() => minGap.value > 0 || !!(sb.value && sb.value._hasMinDiff))
const hasUnpaidFlag = computed(() => unpaid.value > 0 || !!(sb.value && sb.value._hasUnpaid))
const hasPaidMoney = computed(() => !!(sb.value && (sb.value._hasPaid || (Number(sb.value._paidNet) || 0) > 0 || (sb.value.partialPaid || 0) > 0)) || !!(t.value && t.value.deposit > 0))

const hasOpenGift = computed(() => !!sb.value && sb.value.items.some((i: any) => i.openGift && !i.voided))
// P1-6：排除已退品（voided）与取存酒（_wine）行；1.5.0 Slice 1（Carbon P1-1）：点单全退光且 0 欠款 0 低消差走 /bar/order/clear（不走 /bar/order/cancel 防被 postpayAllowCancel=false 误拦）
const hasAnyItems = computed(() => !!sb.value && (hasOpenGift.value ? sb.value.items.some((i: any) => !i.openGift && !i._wine && !i.voided) : sb.value.items.some((i: any) => !i._wine && !i.voided)))
const hasVoidedNormalItems = computed(() => !!sb.value && sb.value.items.some((i: any) => !i.openGift && !i._wine && i.voided))
const isAllVoidedClearable = computed(() => !(sb.value && sb.value._settled) && !hasAnyItems.value && hasVoidedNormalItems.value && !hasUnpaidFlag.value && !hasMinDiffFlag.value && !hasPaidMoney.value && !hasOverpaidFlag.value && !(t.value && t.value.linkedTo))
const giftOnly = computed(() => hasOpenGift.value && !hasAnyItems.value && !hasUnpaidFlag.value && !hasPaidMoney.value)
const canQuickFinish = computed(() => !!(sb.value && sb.value._settled) || ((hasAnyItems.value || isAllVoidedClearable.value) && !hasUnpaidFlag.value && !hasMinDiffFlag.value && !hasOverpaidFlag.value && !(t.value && t.value.linkedTo)))

const qrOnly = computed(() => !canCash())
// 1.1.0 L3 rc3 P1-1：金额遮罩或无结账权限员工禁入 ¥0 CheckoutView，统一走 StaffQrPaySheet 亮码/呼吧台收现
const forceQrPay = computed(() => qrOnly.value || hideOrderAmt.value || !!(liveOn.on && !me.owner && me.perms && (me.perms as any).extPerms && (me.perms as any).extPerms.tableCheckout === false))
const setLeft = computed(() => (sb.value
  ? sb.value.items
    .filter((i: any) => i.isGroupPkg && !i.paidOnline && !i.gifted && !i.voided)
    .reduce((s: number, i: any) => s + (Number(i.price) || 0) * Math.max(0, (Number(i.qty) || 1) - (Number(i._couponCount) || 0)), 0)
  : 0))
const qrSetDue = computed(() => (live.on && state.qrDue != null ? state.qrSetDue || 0 : setLeft.value))
const qrAmt = computed(() => (live.on && state.qrDue != null ? state.qrDue : Math.max(0, unpaid.value - setLeft.value)))
watch(() => [qrOnly.value, t.value && t.value.id, state.activeSubBillIdx, unpaid.value], () => { if (live.on && qrOnly.value && t.value) loadQrDue(t.value.id) }, { immediate: true })

// 0.9.11 #7 同桌今晚已翻台结清的全部历史账单（默认展示最近 4 条，多于 4 条点「更多」展开选择查看）
const turnedBills = computed<any[]>(() => {
  if (!t.value) return []
  if (Array.isArray(t.value.turnedBills) && t.value.turnedBills.length) return t.value.turnedBills
  return (state.orders || [])
    .filter((o: any) => o && o.table === t.value.id && !o.reversed && o.status !== 'credit_pending')
    .map((o: any, idx: number) => ({
      id: 'turn_' + (o.id || idx),
      rawOrderId: o.id || '',
      orderNo5: String(o.orderNo || o.id || (4700 + idx)).replace(/\D/g, '').slice(-5).padStart(5, '0'),
      time: o.time || '本场早些时候',
      total: Number(o.total) || 0,
      pay: o.pay || '已结清',
      channel: o.channel || 'wx',
      staff: o.staff || '',
      lines: Array.isArray(o.lines) ? o.lines : [],
      topups: Array.isArray(o._topups) ? o._topups : null,
      gifts: Array.isArray(o._gifts) ? o._gifts : null,
    }))
})
const turnMoreOpen = ref(false)
const visibleTurnedBills = computed<any[]>(() => turnedBills.value.slice(0, 4))
const extraTurnedBills = computed<any[]>(() => turnedBills.value.slice(4))
const activeExtraTurnIdx = computed(() => {
  if (!viewingTurnId.value) return -1
  return extraTurnedBills.value.findIndex((x: any) => x.id === viewingTurnId.value)
})
watch(() => t.value && t.value.id, () => { turnMoreOpen.value = false })

// 1.1.2 #6：从订单详情左上角返回时恢复来源页签与翻台历史账单状态
const _initTdRet = tmp._tdReturnState && tmp._tdReturnState.tid === state.activeTableId ? tmp._tdReturnState : null
if (_initTdRet) tmp._tdReturnState = null
// viewingTurnId === '' 表示看当前在座账单（可按 subBills 切换拼台）；非空表示查看同桌某轮已翻台历史单（只读）
const viewingTurnId = ref<string>(_initTdRet ? String(_initTdRet.viewingTurnId || '') : '')
const activeTurnBill = computed<any>(() => turnedBills.value.find((x: any) => x.id === viewingTurnId.value) || null)
const hasMultiBills = computed(() => !!t.value && (t.value.subBills.length > 1 || turnedBills.value.length > 0))
// 0.9.4 #2 翻台历史账单同样拉取并展示充值/赠送两栏（只读，复用到 OrderDetailModal 同款 loadOrderDetailExtra）
watch(() => activeTurnBill.value && activeTurnBill.value.rawOrderId, (oid) => {
  if (liveOn.on && oid) loadOrderDetailExtra(String(oid))
}, { immediate: true })
const turnExtra = computed<any>(() => {
  const tb = activeTurnBill.value
  if (!tb) return { loading: false, topups: [], gifts: [], staff: '', batches: [] }
  const e = state.orderExtra
  if (e && tb.rawOrderId && e.oid === tb.rawOrderId) return e
  return { loading: liveOn.on && !!tb.rawOrderId && !tb.topups && !tb.gifts, topups: tb.topups || [], gifts: tb.gifts || [], staff: tb.staff || '', batches: [] }
})
const turnStaff = computed(() => {
  if (liveOn.on) return turnExtra.value && turnExtra.value.loading ? '加载中…' : String((turnExtra.value && turnExtra.value.staff) || '自来客')
  return String((turnExtra.value && turnExtra.value.staff) || (activeTurnBill.value && activeTurnBill.value.staff) || '自来客')
})
const turnBatches = computed<any[]>(() => (Array.isArray(turnExtra.value && turnExtra.value.batches) ? turnExtra.value.batches : []))
const turnTopups = computed<any[]>(() => turnExtra.value.topups || [])
const turnGifts = computed<any[]>(() => {
  const raw: any[] = turnExtra.value.gifts || []
  const out: any[] = []
  const cMap: Record<string, any> = {}
  for (const g of raw) {
    if (!g) continue
    if (g.memberCoupon) {
      const key = `${g.batchId || 0}|${g.name || ''}|${g.unitName || ''}|${g.skuName || ''}|${g.recipeText || ''}|${comboDetailText(g)}|${g.voided ? 1 : 0}`
      const code = String(g.memberCouponCode || '').trim()
      if (cMap[key]) {
        cMap[key].qty = (Number(cMap[key].qty) || 0) + (Number(g.qty) || 1)
        if (code) {
          if (!cMap[key]._couponCodes.includes(code)) cMap[key]._couponCodes.push(code)
        } else {
          cMap[key]._couponFallbackCount += 1
        }
        cMap[key]._couponMergedCount = cMap[key]._couponCodes.length + cMap[key]._couponFallbackCount
        if (cMap[key].amount != null && g.amount != null) {
          cMap[key].amount = Math.round((Number(cMap[key].amount) + Number(g.amount)) * 100) / 100
        }
        continue
      }
      const m = {
        ...g,
        qty: Number(g.qty) || 1,
        _couponCodes: code ? [code] : [],
        _couponFallbackCount: code ? 0 : 1,
        _couponMergedCount: 1,
      }
      cMap[key] = m
      out.push(m)
      continue
    }
    out.push(g)
  }
  return out
})
const turnTopupTotal = computed(() => turnTopups.value.filter((x: any) => !x.undone).reduce((s: number, x: any) => s + (Number(x.amount) || 0), 0))
const turnGiftTotal = computed(() => turnGifts.value.filter((x: any) => !x.voided).reduce((s: number, x: any) => s + (Number(x.amount) || 0), 0))
const turnGiftOrderedBy = computed(() => {
  const names: string[] = []
  for (const g of turnGifts.value) {
    const nm = String((g && g.orderedBy) || '').trim()
    if (nm && !names.includes(nm)) names.push(nm)
  }
  if (names.length) return names.join(' / ')
  return (activeTurnBill.value && activeTurnBill.value.orderedBy) || turnStaff.value || '—'
})

// 顶部 3 分类：0 = 消费（红） / 1 = 充值（金黄） / 2 = 赠送（霓虹流光）
const activeTab = ref<number>(_initTdRet && _initTdRet.tab != null ? Number(_initTdRet.tab) : 0)
const tabCls = (k: number) => {
  if (k === 0) return activeTab.value === 0 ? 'k63-td-seg-red-on' : 'k63-td-seg-red'
  if (k === 1) return activeTab.value === 1 ? 'k63-td-seg-gold-on' : 'k63-td-seg-gold'
  return activeTab.value === 2 ? 'k63-td-seg-glow-on' : 'k63-td-seg-glow'
}
const checkedUids = ref<string[]>([])
const editingOrderedByBatch = ref<BatchCard | null>(null)
const confirmOrderedBy = ref<{ batch: BatchCard; staff: StaffChoice } | null>(null)
const confirmOrderedByBusy = ref<boolean>(false)
const staffFilterQuery = ref<string>('')

const orderedByChoices = computed<StaffChoice[]>(() => {
  const codeById: Record<number, string> = {}
  const baseStaff: any[] = Array.isArray(state.staffOptions) ? state.staffOptions : []
  baseStaff.forEach((s: any) => {
    if (s && s.id && s.code) codeById[Number(s.id)] = String(s.code)
  })
  const rawPromoters: any[] = Array.isArray(state.promoterOptions) && state.promoterOptions.length
    ? state.promoterOptions
    : baseStaff
  const merged = rawPromoters.map((s: any, idx: number) => ({
    id: Number(s.id) || 0,
    name: String(s.name || '').trim(),
    code: s.code ? String(s.code) : (codeById[Number(s.id)] || String(idx + 1).padStart(3, '0')),
  }))
  return buildStaffChoices(merged, state.staffList || []).filter((sc) => !sc.isWalkIn)
})
const filteredOrderedByChoices = computed<StaffChoice[]>(() => filterStaffChoices(orderedByChoices.value, staffFilterQuery.value))

/** 1.5.0 L3+ P1-E：判断本轮批次是否已结清/已付（含 STATUS_PAID、clearReady、batch.settledMark、按品 paidMark 或团购已核券），非管理员一律拦截 */
function isBatchPaidOrSettled(c: BatchCard): boolean {
  if (!c) return false
  if (sb.value && (sb.value._settled || sb.value._clearReady)) return true
  const allItems: any[] = (sb.value && sb.value.items) || []
  const sameBatch = c.batchId != null ? allItems.filter((it: any) => it && it._batchId === c.batchId) : (c.items || [])
  return sameBatch.some((it: any) =>
    !!it._batchSettled || !!it.paidOnline || (!!it.isGroupPkg && Number(it._couponCount || 0) > 0),
  )
}

/** 1.5.0 L3+ P1-E / P2-B：纯整数分汇总本 batchId 全量受影响点单业绩（跨消费+赠送页签，对齐 BarOrderService / BarWaiterPerfService，严禁因 isGiftBatch 显示 ¥0.00） */
function batchOrderPerfFen(c: BatchCard | null | undefined): number {
  if (!c) return 0
  const allItems: any[] = (sb.value && sb.value.items) || []
  const sameBatch = c.batchId != null ? allItems.filter((it: any) => it && it._batchId === c.batchId) : (c.items || [])
  if (sameBatch.some((it: any) => it && !it.voided && it._prepayPending)) return 0
  let sumFen = 0
  for (const it of sameBatch) {
    if (!it || it.gifted || it.voided || it._wine) continue
    if (it._countOrderPerf === false) continue
    const qty = Math.max(0, Math.round(Number(it.qty) || 0))
    if (qty <= 0) continue
    const unitFen = it._unitPriceFen != null ? Math.max(0, Math.round(Number(it._unitPriceFen) || 0)) : Math.max(0, Math.round((Number(it.price) || 0) * 100))
    const rawFen = unitFen * qty
    if (it.isGroupPkg) {
      sumFen += rawFen
    } else {
      const promoOff = Math.max(0, Math.min(Math.round(Number(it._promoOff) || 0), rawFen))
      const memberOff = Math.max(0, Math.min(Math.round(Number(it._memberPriceOff) || 0), Math.max(0, rawFen - promoOff)))
      sumFen += Math.max(0, rawFen - promoOff - memberOff)
    }
  }
  return sumFen
}

function fmtFenYuan2(fenVal: number): string {
  const n = Math.round(Number(fenVal) || 0)
  const sign = n < 0 ? '-' : ''
  const abs = Math.abs(n)
  const y = Math.floor(abs / 100)
  const f = String(abs % 100).padStart(2, '0')
  return `${sign}¥${y}.${f}`
}

const confirmOrderedByPerfFen = computed<number>(() =>
  confirmOrderedBy.value ? batchOrderPerfFen(confirmOrderedBy.value.batch) : 0,
)

function canEditOrderedBy(c: BatchCard): boolean {
  if (!c || c.selfOrder) return false
  if (liveOn.on && !c.batchId) return false
  if (!liveOn.on) return true
  const perms: any = me.perms || {}
  if ((me as any).readOnly || perms.readOnly) return false
  if (me.owner || perms.owner || perms.canAdmin) return true
  // P1-2 / P1-E / UX-5：普通员工不可改已结单或已付批次（含默认留桌下按品已付/代金券抵清/团购已核批次），仅可改本人未付 STATUS_OPEN 未日结批次
  if (isBatchPaidOrSettled(c)) return false
  return !!(c.orderedById && Number(c.orderedById) === Number((me as any).userId))
}

function openOrderedByFilter(c: BatchCard) {
  if (!c) return
  if (c.selfOrder) {
    showToast('客人扫码自助下单不可修改下单人', true)
    return
  }
  if (!canEditOrderedBy(c)) {
    const isPaid = isBatchPaidOrSettled(c)
    showToast(isPaid ? '已结/已付批次仅店主或管理员可修改下单人' : '仅本人或管理员可修改该轮下单人', true)
    return
  }
  editingOrderedByBatch.value = c
  staffFilterQuery.value = ''
}

function closeOrderedByFilter() {
  editingOrderedByBatch.value = null
  staffFilterQuery.value = ''
}

function isPickedOrderedBy(sc: StaffChoice): boolean {
  const cur = editingOrderedByBatch.value
  if (!cur || !sc) return false
  if (cur.orderedById && sc.id) return Number(cur.orderedById) === Number(sc.id)
  return String(cur.orderedBy || '') === String(sc.name || '')
}

// 0.9.4 #3 赠送商品成功后自动切换到「赠送」模块（activeTab = 2）展示数据
watch(() => state.tdTargetTab, (v) => {
  if (v != null) {
    viewingTurnId.value = ''
    activeTab.value = Number(v)
    state.tdTargetTab = null
  }
}, { immediate: true })

watch(() => [t.value && t.value.id, state.activeSubBillIdx], () => {
  if (state.tdTargetTab != null) {
    activeTab.value = Number(state.tdTargetTab)
    state.tdTargetTab = null
  } else {
    activeTab.value = 0
  }
  viewingTurnId.value = ''
  checkedUids.value = []
  checkedTopupIds.value = []
  undoTopupConfirm.value = false
  inlineRefundConfirm.value = null
  revokeCreditTarget.value = null
  payMethodDrawerBatch.value = null
  printModalOpen.value = false
  paidBatchDetail.value = null
  topupDetailCard.value = null
  editingOrderedByBatch.value = null
  confirmOrderedBy.value = null
  editingTopupStaff.value = null
  undoTopupTarget.value = null
  expandedCouponGroups.value = {}
})
watch(activeTab, () => {
  checkedUids.value = []
})

function switchToSubBill(idx: number) {
  viewingTurnId.value = ''
  state.activeSubBillIdx = idx
  state.selectedItemUid = null
}

function switchToTurnBill(id: string) {
  viewingTurnId.value = id
  activeTab.value = 0
  checkedUids.value = []
  editingOrderedByBatch.value = null
  confirmOrderedBy.value = null
}

// 5 位短订单号基准
const baseOrderNum = computed(() => {
  if (sb.value && sb.value._orderNo5) return Number(sb.value._orderNo5) || 4821
  if (sb.value && sb.value._orderId) return (Number(sb.value._orderId) || 0) % 100000
  const tid = String((t.value && t.value.id) || 'A1')
  let h = 1042
  for (let i = 0; i < tid.length; i++) h = (h * 31 + tid.charCodeAt(i)) % 90000
  return (h + 10000 + state.activeSubBillIdx) % 100000
})

function pad5(n: number): string {
  return String(Math.abs(Math.floor(n)) % 100000).padStart(5, '0')
}

interface BatchCard {
  id: string
  batchId: number | null
  batchNo: number | null
  canTransfer: boolean
  orderNo5: string
  time: string
  isTake: boolean
  isPostpay: boolean
  payState: 'paid' | 'postpay' | 'unpaid'
  cardCls: string
  barCls: string
  payTapCls: string
  payTxtCls: string
  payDotCls: string
  payLabel: string
  couponCodes?: string[]
  isPrepayPending?: boolean
  prepayRemainText?: string
  swapDiffTotal?: number
  paidAmt?: number
  unpaidAmt?: number
  paidMethodSummary?: string
  payDetails?: any[]
  wholeOrderPay?: boolean
  hasChangeableOffline?: boolean
  changeablePaymentIds?: number[]
  creditTabId?: number | null
  creditTabStatus?: number | null
  creditStaffName?: string
  creditTabAmount?: number | null
  creditRepaid?: boolean
  isOrangeUnpaid?: boolean
  isGiftBatch?: boolean
  couponVerifyCount?: number
  total: number
  commStaff: string
  orderedBy: string
  orderedById?: number | null
  selfOrder?: boolean
  mergedFrom: string
  items: any[]
}

// 1.0.13 #5：套餐/团购内含子项明细摘要（兼容 _setChildren / setChildren / _comboSnapshot）
function comboDetailText(it: any): string {
  if (!it) return ''
  const children = Array.isArray(it._setChildren) ? it._setChildren : (Array.isArray(it.setChildren) ? it.setChildren : [])
  if (children.length) {
    return children
      .filter((c: any) => c && c.name)
      .map((c: any) => {
        const sk = c.specText && c.specText !== '份' ? `(${c.specText})` : ''
        return `${c.name}${sk}×${c.qty || 1}`
      })
      .join(' · ')
  }
  const snap = String(it._comboSnapshot || '').trim()
  if (snap && snap.startsWith('[')) {
    try {
      const arr = JSON.parse(snap)
      if (Array.isArray(arr) && arr.length) {
        return arr
          .map((x: any) => {
            const nm = String(x.productName || x.name || '').trim()
            if (!nm) return ''
            const sk = x.skuName && x.skuName !== '份' ? `(${x.skuName})` : ''
            return `${nm}${sk}×${x.qty || x.quantity || 1}`
          })
          .filter(Boolean)
          .join(' · ')
      }
    } catch (e) {}
  }
  return ''
}

function itemPaidBadge(it: any): string {
  if (!it || it.voided || it.gifted) return ''
  if (it.isGroupPkg) {
    const cnt = Number(it._couponCount) || 0
    if (it.paidOnline) return '团购已核'
    if (cnt > 0) return `已核${cnt}/${it.qty || 1}`
    return ''
  }
  if (!it.paidOnline) return ''
  const raw = String(it._payMethod || '').trim()
  if (raw === 'wx' || raw === '微信') return '微信已付'
  if (raw === 'ali' || raw === '支付宝') return '支付宝已付'
  if (raw === 'cash' || raw === '现金') return '现金已付'
  if (raw === 'card' || raw === 'member' || raw === '会员卡') return '会员卡已付'
  if (raw === 'cash+wx') return '现+微已付'
  if (raw === 'cash+ali') return '现+支已付'
  if (raw === 'mix') return '组合已付'
  if (raw === 'credit' || raw === '签单' || raw === '挂账') return '挂账'
  if (raw) return raw.endsWith('已付') ? raw : `${raw}已付`
  return '已付'
}

function fmtMoney2(v: number): string {
  const n = Number(v) || 0
  return '¥' + n.toFixed(2).replace(/\B(?=(\d{3})+(?!\d))/g, ',')
}

function subBillTotalAmt(s: any): number {
  if (!s || !Array.isArray(s.items)) return 0
  return s.items.reduce((sum: number, i: any) => sum + ((i.gifted || i.voided) ? 0 : (Number(i.price) || 0) * (Number(i.qty) || 1)), 0)
}

function fmtTabYuan(v: number): string {
  const n = Math.round(Number(v) || 0)
  if (n >= 10000) {
    const w = n / 10000
    return '¥' + (Number.isInteger(w) ? String(w) : w.toFixed(1).replace(/\.0$/, '')) + 'w'
  }
  return '¥' + String(n).replace(/\B(?=(\d{3})+(?!\d))/g, ',')
}

function unitQtyText(it: any): string {
  return itemUnitQty(it)
}

function cleanTakeName(raw: string): string {
  return String(raw || '').replace(/^取存酒\s*·\s*/, '')
}

function formatRemainBottle(remain: any): string {
  const n = Number(remain)
  if (!Number.isFinite(n) || n <= 0) return '0.1支'
  if (n >= 10) return '1支'
  return (n / 10).toFixed(1) + '支'
}

function resolvePaidLabel(items: any[]): { label: string; cls: string; couponCodes?: string[] } {
  const hasGroup = items.some((i: any) => i.isGroupPkg && !i.voided)
  const codes: string[] = []
  const methods = new Set<string>()
  items.forEach((i: any) => {
    if (i.voided || i.gifted) return
    if (i.isGroupPkg) {
      if (Array.isArray(i._couponCodes)) {
        i._couponCodes.forEach((code: string) => {
          const clean = String(code || '').trim()
          if (clean && !codes.includes(clean)) codes.push(clean)
        })
      }
      return
    }
    const raw = String((i && i._payMethod) || '').trim()
    if (raw) methods.add(raw)
  })
  if (hasGroup && methods.size === 0) {
    return { label: '团购已核', cls: 'k63-td-ch-grp', couponCodes: codes }
  }
  const m = methods.size === 1 ? [...methods][0] : methods.size > 1 ? 'mix' : ''
  const base =
    m === 'cash+wx' ? { label: '现金+微信已付', cls: 'k63-td-ch-cash' } :
    m === 'cash+ali' ? { label: '现金+支付宝已付', cls: 'k63-td-ch-cash' } :
    m === 'mix' ? { label: '组合已付', cls: 'k63-td-ch-cash' } :
    (m === 'ali' || m === '支付宝') ? { label: '支付宝已付', cls: 'k63-td-ch-ali' } :
    (m === 'cash' || m === '现金') ? { label: '现金已付', cls: 'k63-td-ch-cash' } :
    (m === 'card' || m === 'member' || m === '会员卡') ? { label: '会员卡已付', cls: 'k63-td-ch-card' } :
    (m === 'credit' || m === '签单' || m === '挂账') ? { label: '挂账', cls: 'k63-td-ch-cash' } :
    (m === 'wx' || m === '微信') ? { label: '微信已付', cls: 'k63-td-ch-wx' } :
    m ? { label: m.endsWith('已付') ? m : `${m}已付`, cls: 'k63-td-ch-cash' } :
    { label: '已结清', cls: 'k63-td-ch-wx' }
  if (hasGroup) {
    return { label: '团购+' + base.label, cls: 'k63-td-ch-grp', couponCodes: codes }
  }
  return base
}

function openedMdPrefix(): string {
  const ms = Number((t.value && t.value._openedAtMs) || 0)
  const d = ms > 0 ? new Date(ms) : new Date()
  const p = (n: number) => String(n).padStart(2, '0')
  return `${p(d.getMonth() + 1)}-${p(d.getDate())}`
}

// 1) 消费批次卡（不含纯赠品与取存酒，它们各有独立分类页签）
const consumeBatches = computed<BatchCard[]>(() => {
  const list = (sb.value && sb.value.items) || []
  if (!list.length) return []
  const staffDef = (t.value && t.value.staff) || '自来客'
  const openedTime = (t.value && t.value.openedAt) ? `${openedMdPrefix()} ${t.value.openedAt}:00` : '本场'
  const orderMap: Record<string, BatchCard> = {}
  const orderCards: BatchCard[] = []

  list.forEach((it: any) => {
    if (it._wine || (it.name && String(it.name).startsWith('取存酒'))) return
    if (it.gifted && !it.isCrossGift) return
    const bKey = it._batch != null ? 'b_' + it._batch : (it.paidOnline ? 'demo_paid' : 'demo_unpaid')
    if (!orderMap[bKey]) {
      const idx = orderCards.length
      const no5 = it._orderNo5 ? String(it._orderNo5) : pad5(baseOrderNum.value + idx)
      const card: BatchCard = {
        id: bKey,
        batchId: it._batchId || null,
        batchNo: it._batch != null ? Number(it._batch) : null,
        canTransfer: false,
        orderNo5: no5,
        time: it._batchTime || openedTime,
        isTake: false,
        isPostpay: false,
        payState: 'postpay',
        cardCls: '',
        barCls: 'k63-td-bar-post',
        payTapCls: 'k63-td-pay-tap',
        payTxtCls: 'k63-td-post-txt',
        payDotCls: 'k63-td-ch-post',
        payLabel: '后结',
        total: 0,
        commStaff: staffDef,
        orderedBy: String(it._batchOrderedBy || '').trim() || (it._selfOrder ? '客人扫码' : (liveOn.on ? '—' : (state.currentStaff || staffDef))),
        orderedById: it._batchOrderedById || null,
        selfOrder: !!it._selfOrder,
        mergedFrom: String(it._mergedFrom || ''),
        items: [],
      }
      orderMap[bKey] = card
      orderCards.push(card)
    }
    const card = orderMap[bKey]
    card.items.push(it)
    if (!it.gifted && !it.voided) card.total += (Number(it.price) || 0) * (Number(it.qty) || 1)
  })

  orderCards.forEach((c) => {
    const allVoided = c.items.length > 0 && c.items.every((i: any) => i.voided)
    // 1.4.0 #4（P0-1）：按批次 settled_mark 识别整单已结清的后结批次，不污染 item.paid_mark
    const batchSettled = !allVoided && c.items.some((i: any) => i._batchSettled)
    const allPaid = !allVoided && (batchSettled || c.items.every((i: any) => i.paidOnline || i.gifted || i.voided))
    const hasGroup = c.items.some((i: any) => i.isGroupPkg && !i.voided)
    const hasSwapDiff = c.items.some((i: any) => !i.voided && i.swapDiffPending)
    const isPrepay = !allVoided && !allPaid && c.items.some((i: any) => !i.voided && i._prepayPending)
    // 0.9.11 Bug#3 & Bug#4：团购点「先落单出票」（prepay=false）归「后结」；仅先付后出票未付清的归橙色「未结·未出票」
    const isUnpaidPending = isPrepay || c.items.some((i: any) => !i.voided && i._unpaidOrder)
    // 0.9.11 Bug#5 优先用后端整数分汇总的批次已付/未付金额与已付渠道摘要
    const firstWithBatch = c.items.find((i: any) => i._batchPaidAmt != null || i._batchUnpaidAmt != null)
    if (firstWithBatch) {
      c.paidAmt = Number(firstWithBatch._batchPaidAmt) || 0
      c.unpaidAmt = Number(firstWithBatch._batchUnpaidAmt) || 0
      c.paidMethodSummary = String(firstWithBatch._batchPaidMethod || '')
      c.payDetails = Array.isArray(firstWithBatch._batchPayDetails) ? firstWithBatch._batchPayDetails : []
      c.wholeOrderPay = !!firstWithBatch._batchWholeOrderPay
      c.hasChangeableOffline = !!firstWithBatch._batchHasChangeableOffline
      c.changeablePaymentIds = Array.isArray(firstWithBatch._batchChangeablePaymentIds) ? firstWithBatch._batchChangeablePaymentIds : []
      c.creditTabId = firstWithBatch._batchCreditTabId || null
      c.creditTabStatus = firstWithBatch._batchCreditTabStatus || null
      c.creditStaffName = String(firstWithBatch._batchCreditStaffName || '')
      c.creditTabAmount = firstWithBatch._batchCreditTabAmount != null ? Number(firstWithBatch._batchCreditTabAmount) : null
      c.creditRepaid = !!firstWithBatch._batchCreditRepaid
    } else {
      let pSum = 0, uSum = 0
      const pItems: any[] = []
      c.items.forEach((i: any) => {
        if (i.voided || i.gifted) return
        const qty = Number(i.qty) || 1
        const price = Number(i.price) || 0
        if (i.isGroupPkg) {
          const used = Math.min(qty, Number(i._couponCount) || 0)
          pSum += price * used
          uSum += price * Math.max(0, qty - used)
          if (used > 0) pItems.push(i)
        } else if (i.paidOnline) {
          pSum += price * qty
          pItems.push(i)
        } else {
          uSum += price * qty
        }
      })
      c.paidAmt = pSum
      c.unpaidAmt = uSum
      c.paidMethodSummary = pItems.length ? resolvePaidLabel(pItems).label : ''
    }
    c.isPrepayPending = isPrepay
    c.isOrangeUnpaid = false
    c.prepayRemainText = ''
    if (isPrepay) {
      const expHit = c.items.find((i: any) => i._prepayExpireAt)
      const expRaw = expHit ? expHit._prepayExpireAt : null
      if (expRaw) {
        const expMs = parseDateMs(expRaw)
        if (!Number.isNaN(expMs)) {
          const leftMin = Math.max(1, Math.ceil((expMs - Date.now()) / 60000))
          c.prepayRemainText = `${leftMin}分后自动取消`
        }
      }
    }
    if (allVoided) {
      c.isPostpay = false
      c.payState = 'paid'
      c.cardCls = ''
      c.barCls = 'k63-td-bar-silver'
      c.payLabel = '已退品'
      c.payDotCls = 'k63-td-ch-cash'
    } else if (hasSwapDiff) {
      c.isPostpay = true
      c.payState = 'unpaid'
      c.cardCls = 'k63-td-bcard-unpaid'
      c.barCls = 'k63-td-bar-red'
      c.payTapCls = 'k63-td-pay-tap-red'
      c.payTxtCls = 'k63-td-unpaid-txt'
      c.payLabel = '待补差'
      c.payDotCls = 'k63-td-ch-wx'
      c.swapDiffTotal = c.items.reduce((s: number, i: any) => s + (!i.voided && i.swapDiffPending ? (Number(i.swapDiffAmount) || 0) : 0), 0)
      c.total = c.items.reduce((s: number, i: any) => s + (i.voided || i.gifted ? 0 : (i.swapDiffPending ? (Number(i.swapDiffAmount) || 0) : (Number(i.price) || 0) * (Number(i.qty) || 1))), 0)
    } else if (allPaid) {
      const pm = resolvePaidLabel(c.items)
      const isWholeSettledBatch = batchSettled && !c.items.some((i: any) => i._payMethod || i.isGroupPkg)
      const hasMixedGroupAndSettled = batchSettled && hasGroup && c.items.some((i: any) => !i.isGroupPkg && !i.voided && !i.gifted)
      c.isPostpay = false
      c.payState = 'paid'
      c.cardCls = ''
      c.barCls = hasGroup ? 'k63-td-bar-grp' : 'k63-td-bar-red'
      // 1.5.3 #1b & v1.7.0 #6：按批次自身 creditTabId 与 paidMethodSummary 精准识别挂账并统一术语「挂账」
      const batchHasCredit = !!c.creditTabId
        || (c.paidMethodSummary
          ? (String(c.paidMethodSummary).includes('挂账') || String(c.paidMethodSummary).includes('签单'))
          : !!(sb.value && sb.value._hasCredit))
      const normalizedSummary = String(c.paidMethodSummary || '').replace(/签单挂账/g, '挂账').replace(/签单/g, '挂账')
      c.payLabel = isWholeSettledBatch
        ? (batchHasCredit
          ? (normalizedSummary || (c.creditRepaid ? '挂账(已回)' : '挂账'))
          : (normalizedSummary || '已结清'))
        : (batchHasCredit && normalizedSummary
          ? normalizedSummary
          : (hasMixedGroupAndSettled && pm.label === '团购已核' ? '团购+已结清' : pm.label))
      c.payDotCls = batchHasCredit ? 'k63-td-ch-cash' : pm.cls
      c.couponCodes = pm.couponCodes || []
    } else if (isUnpaidPending) {
      c.isPostpay = true
      c.payState = 'unpaid'
      c.isOrangeUnpaid = true
      c.cardCls = 'k63-td-bcard-unpaid'
      c.barCls = 'k63-td-bar-post'
      c.payTapCls = 'k63-td-pay-tap'
      c.payTxtCls = 'k63-td-post-txt'
      c.payLabel = '未结·未出票'
      c.payDotCls = 'k63-td-ch-post'
    } else {
      c.isPostpay = true
      c.payState = 'postpay'
      c.cardCls = 'k63-td-bcard-post'
      c.barCls = 'k63-td-bar-post'
      c.payTapCls = 'k63-td-pay-tap'
      c.payTxtCls = 'k63-td-post-txt'
      c.payLabel = '后结'
      c.payDotCls = 'k63-td-ch-post'
    }
    c.commStaff = staffDef
    // 0.9.2 #5 + L3 Helium P0-3 / Carbon P0-1：付款后的消费订单支持单笔「转单」，但严格排除已挂账批次、全退品、待补差、开台例送与邻桌赠酒
    c.canTransfer = !allVoided && !hasSwapDiff && !c.creditTabId && c.items.some((i: any) => !i.voided && !i.openGift && !i.isCrossGift)
  })
  return orderCards
})

const expandedCouponGroups = ref<Record<string, boolean>>({})
function toggleExpandCouponGroup(key: string) {
  expandedCouponGroups.value = { ...expandedCouponGroups.value, [key]: !expandedCouponGroups.value[key] }
}
function isCouponGroupExpanded(key: string): boolean {
  return !!expandedCouponGroups.value[key]
}

// 3) 赠送批次卡
const giftBatches = computed<BatchCard[]>(() => {
  const list = ((sb.value && sb.value.items) || []).filter((it: any) => it.gifted && !it._wine && !(it.name && String(it.name).startsWith('取存酒')))
  if (!list.length) return []
  const staffDef = (t.value && t.value.staff) || '自来客'
  const openedTime = (t.value && t.value.openedAt) ? `${openedMdPrefix()} ${t.value.openedAt}:00` : '本场'
  const map: Record<string, BatchCard> = {}
  const cards: BatchCard[] = []
  list.forEach((it: any) => {
    const bKey = 'g_' + (it._batch != null ? it._batch : '1')
    if (!map[bKey]) {
      const c: BatchCard = {
        id: bKey,
        batchId: it._batchId || null,
        batchNo: it._batch != null ? Number(it._batch) : null,
        canTransfer: false,
        orderNo5: it._orderNo5 ? String(it._orderNo5) : pad5(baseOrderNum.value + 30 + cards.length),
        time: it._batchTime || openedTime,
        isTake: false,
        isPostpay: false,
        payState: 'paid',
        cardCls: '',
        barCls: 'k63-td-bar-gift',
        payTapCls: '',
        payTxtCls: '',
        payDotCls: 'k63-td-ch-cash',
        payLabel: it.openGift ? '开台例送' : '赠送免单',
        isGiftBatch: true,
        total: 0,
        commStaff: staffDef,
        orderedBy: String(it._batchOrderedBy || '').trim() || (it._selfOrder ? '客人扫码' : (liveOn.on ? '—' : (state.currentStaff || staffDef))),
        orderedById: it._batchOrderedById || null,
        selfOrder: !!it._selfOrder,
        mergedFrom: String(it._mergedFrom || ''),
        items: [],
      }
      map[bKey] = c
      cards.push(c)
    }
    map[bKey].items.push(it)
    if (!it.voided) {
      const orig = it._giftVal != null ? Number(it._giftVal) : (Number(it.price) || 0) * (Number(it.qty) || 1)
      map[bKey].total += orig
    }
  })
  cards.forEach((c) => {
    const allVoided = c.items.length > 0 && c.items.every((i: any) => i.voided)
    if (allVoided) {
      c.barCls = 'k63-td-bar-silver'
      c.payLabel = '已退品'
    }
    // 1.1.2 #7 + P1-4 + P2-5：同一验券批次内，同品/同规格/同做法/同子项/同状态的系统商品券行合并展示数量与验券数（券×N）；
    // 按 memberCouponCode 去重统计实际有效验券张数，并保留 _mergedChildren 供展开单张勾选退券
    const mergedItems: any[] = []
    const couponKeyMap: Record<string, any> = {}
    const activeCouponCodes = new Set<string>()
    let fallbackActiveCnt = 0
    for (const it of c.items) {
      if (it && it.memberCoupon) {
        if (!it.voided) {
          const mc = String(it.memberCouponCode || '').trim()
          if (mc) activeCouponCodes.add(mc)
          else fallbackActiveCnt++
        }
        const key = [
          c.id,
          it._pid || 0,
          it._skuId || 0,
          it.name || '',
          it._unitName || '',
          it._specText || '',
          it.recipeText || '',
          comboDetailText(it),
          it.voided ? 1 : 0,
          it.pendingVoid ? 1 : 0,
          it.pendingVoidRequestId || 0,
        ].join('|')
        if (couponKeyMap[key]) {
          const acc = couponKeyMap[key]
          acc.qty = (Number(acc.qty) || 0) + (Number(it.qty) || 1)
          acc._couponMergedCount = (Number(acc._couponMergedCount) || 1) + 1
          acc._mergedUids.push(it.uid)
          acc._mergedChildren.push(it)
          if (acc._giftVal != null && it._giftVal != null) {
            acc._giftVal = Math.round((Number(acc._giftVal) + Number(it._giftVal)) * 100) / 100
          }
          continue
        }
        const row = {
          ...it,
          qty: Number(it.qty) || 1,
          _mergeKey: key,
          _couponMergedCount: 1,
          _mergedUids: [it.uid],
          _mergedChildren: [it],
        }
        couponKeyMap[key] = row
        mergedItems.push(row)
      } else {
        mergedItems.push(it)
      }
    }
    c.items = mergedItems
    c.couponVerifyCount = activeCouponCodes.size + fallbackActiveCnt
    // Opus 5.5 P1-4：赠送页签不提供「转单」入口，防止同轮混合单从赠送卡误把正价商品一并转走
    c.canTransfer = false
  })
  return cards
})

function onTransferBatch(c: BatchCard) {
  if (!t.value) return
  if (c.items.some((i: any) => !i.voided && i.isCrossGift)) {
    showToast('邻桌赠酒订单暂不支持单笔转单', true)
    return
  }
  if (c.items.some((i: any) => !i.voided && (i.pendingVoid || i.swapDiffPending))) {
    showToast('该订单存在待审核或待补差商品，请先处理后再转单', true)
    return
  }
  openBatchTransferPicker(t.value.id, c.batchId, c.batchNo, c.orderNo5, c.id)
}

// 0.9.6 #4 & 0.9.11 Bug#2 手动取消先付后出票「未结订单」（已有收款/核券则弹窗明示需退款方式与金额并引导去结账页撤销）
const cancelChecking = ref(false)
async function onCancelPrepayBatch(c: BatchCard) {
  if (!t.value || !c.isPrepayPending || cancelChecking.value || live.busy) return
  if (live.on && c.batchId) {
    cancelChecking.value = true
    let modalShown = false
    const release = () => { cancelChecking.value = false }
    try {
      const chk = await checkPrepayCancel(c.batchId)
      if (chk && chk.hasPendingScan) {
        modalShown = true
        uni.showModal({
          title: '存在扫码支付中',
          content: '客人正在扫码支付中，请先到结账页取消待付扫码或等待到账后再操作。',
          confirmText: '去结账页',
          cancelText: '知道了',
          success: (res) => { if (res.confirm) startCheckout() },
          complete: release,
        })
        return
      }
      if (chk && chk.hasPendingApproval) {
        modalShown = true
        uni.showModal({
          title: '无法取消订单',
          content: '该未结订单存在待审核事项，请先处理审批后再取消。',
          showCancel: false,
          confirmText: '知道了',
          complete: release,
        })
        return
      }
      if (chk && chk.hasPaid) {
        const rawLines = Array.isArray(chk.refundLines) ? chk.refundLines : []
        const onlyDeposit = rawLines.length > 0 && rawLines.every((x: any) => x.label === '预订定金')
        const hasDeposit = rawLines.some((x: any) => x.label === '预订定金')
        const lines = rawLines.length
          ? rawLines.map((x: any) => {
            const codes = Array.isArray(x.couponCodes) && x.couponCodes.length ? `（券码 ${x.couponCodes.join('、')}）` : ''
            return `• ${x.label}${codes}：${fmtMoney2((Number(x.amount) || 0) / 100)}`
          }).join('\n')
          : '• 本单已有已结账或已验券款项'
        const sumLine = chk.totalRefundAmount > 0 ? `\n合计涉及金额：${fmtMoney2(chk.totalRefundAmount / 100)}` : ''
        modalShown = true
        if (onlyDeposit) {
          uni.showModal({
            title: '预订定金超出余款',
            content: `取消后本桌消费将低于已收定金：\n${lines}${sumLine}\n\n请先补点其他商品或在结账时办理定金退余款。`,
            showCancel: false,
            confirmText: '知道了',
            complete: release,
          })
          return
        }
        const tailHint = hasDeposit
          ? '\n\n定金请留足消费或结账时退余款，其余已入账方式请前往结账页撤销。'
          : '\n\n请先前往结账页撤销上述已结账记录。'
        uni.showModal({
          title: '需先退款再取消',
          content: `以下支付方式已入账，不能直接取消：\n${lines}${sumLine}${tailHint}`,
          confirmText: '去结账页',
          cancelText: '知道了',
          success: (res) => { if (res.confirm) startCheckout() },
          complete: release,
        })
        return
      }
      const cashNote = chk && chk.hasCashCall ? '\n（将同步撤回已呼叫的待收现金）' : ''
      modalShown = true
      uni.showModal({
        title: '取消未结订单',
        content: `确认取消单号 ${c.orderNo5} 的未结订单（未出吧台票，共 ${fmtMoney2(c.total)}）？取消后不会计入退品损耗。${cashNote}`,
        confirmText: '确认取消',
        cancelText: '再想想',
        success: (res) => {
          if (res.confirm && t.value) {
            cancelPrepayBatchNow(c.batchId, t.value.id, c.batchNo)
          }
        },
        complete: release,
      })
      return
    } catch (e: any) {
      showToast((e && e.msg) || '检查订单状态失败，请刷新重试', true)
      return
    } finally {
      if (!modalShown) release()
    }
  }
  uni.showModal({
    title: '取消未结订单',
    content: `确认取消单号 ${c.orderNo5} 的未结订单（未出吧台票，共 ${fmtMoney2(c.total)}）？取消后不会计入退品损耗。`,
    confirmText: '确认取消',
    cancelText: '再想想',
    success: (res) => {
      if (res.confirm && t.value) {
        cancelPrepayBatchNow(c.batchId, t.value.id, c.batchNo)
      }
    },
  })
}

// 4) 充值记录
const topupOrders = computed<any[]>(() => {
  if (!t.value) return []
  if (Array.isArray(t.value.topupOrders) && t.value.topupOrders.length) return t.value.topupOrders
  if (Number(t.value.topupAmount) > 0) {
    return [{
      id: 'tp1',
      orderNo5: pad5(baseOrderNum.value + 50),
      time: t.value.openedAt ? `${openedMdPrefix()} ${t.value.openedAt}:00` : '本场',
      title: '会员储值充值',
      amount: Number(t.value.topupAmount),
      payLabel: '微信已付',
      payDotCls: 'k63-td-ch-wx',
      staff: t.value.staff || '自来客',
    }]
  }
  return []
})

// 5) 存酒列表（本桌客人柜内可用存酒）
const storedWines = computed<any[]>(() => {
  if (!t.value) return []
  const tail = String(t.value._tail || '').trim()
  const cname = String(t.value._cname || '').trim()
  return (state.lockers || []).filter((l: any) => {
    if (!l || !l.occupied || l.inUseTable) return false
    if (tail && l.tail && String(l.tail) !== tail) return false
    if (tail && String(l.tail || '') === tail) return true
    if (cname && String(l.guest || '') === cname) return true
    return false
  })
})

// 6) 取酒列表（本桌已取出的存酒）
const takenWines = computed<any[]>(() =>
  ((sb.value && sb.value.items) || []).filter((it: any) => it._wine || (it.name && String(it.name).startsWith('取存酒')))
)

// 顶部 3 分类金额汇总 & 还需支付总额（未付 + 低消差额）；已撤销充值单只留痕不计入汇总
const consumeTotal = computed(() => consumeBatches.value.reduce((s, c) => s + c.total, 0))
const topupTotal = computed(() => topupOrders.value.filter((x: any) => !x.undone).reduce((s, x) => s + (Number(x.amount) || 0), 0))
const giftTotal = computed(() => giftBatches.value.reduce((s, c) => s + c.total, 0))
const dueTotal = computed(() => Math.max(0, unpaid.value + minGap.value))
const isEmptyOpened = computed(() => !(sb.value && sb.value._settled) && !isAllVoidedClearable.value && !(hasVoidedNormalItems.value && hasMinDiffFlag.value) && (!hasAnyItems.value || giftOnly.value) && !hasPaidMoney.value && !hasOverpaidFlag.value)
const minBlocksRefund = computed(() => !(sb.value && sb.value._settled) && !hasAnyItems.value && hasPaidMoney.value && !hasOverpaidFlag.value && hasMinDiffFlag.value)
const allOrdersPaid = computed(() => !!(sb.value && sb.value._settled) || (!isEmptyOpened.value && !minBlocksRefund.value && dueTotal.value === 0 && !hasUnpaidFlag.value && !hasMinDiffFlag.value && !hasOverpaidFlag.value && !(t.value && t.value.linkedTo)))
const payBtnAmt = computed(() => (qrOnly.value ? (qrAmt.value > 0 ? qrAmt.value : (qrSetDue.value > 0 ? 0 : dueTotal.value)) : dueTotal.value))
const isLinkedZero = computed(() => !isEmptyOpened.value && !!(t.value && t.value.linkedTo) && payBtnAmt.value === 0 && !hasUnpaidFlag.value && !hasMinDiffFlag.value && !hasOverpaidFlag.value && !(qrOnly.value && qrSetDue.value > 0))
const hasPendingAudit = computed(() => !!(t.value && (t.value.pendingVoidCount > 0 || (t.value.subBills || []).some((s: any) => (s.items || []).some((i: any) => i.pendingVoid)))))
const canApproveVoid = computed(() => canVoidDirect())
const canApproveOverGift = computed(() => !liveOn.on || !!me.owner || !!((me.perms as any) && (me.perms as any).canAdmin))
function canApproveItemReq(it: any): boolean {
  if (!it) return false
  if (it.pendingReqType === 3) return canApproveOverGift.value
  return canApproveVoid.value
}
const inlineRefundConfirm = ref<any>(null)
async function onInlineReview(it: any, approve: boolean) {
  if (!it) return
  if (liveOn.on && (it.pendingReqType === 2 || it.pendingReqType === 3)) {
    await reviewApprovalCenter(
      { id: it.pendingVoidRequestId, reqType: it.pendingReqType, swapDiffAmount: Math.round((Number(it.pendingSwapDiffAmount) || 0) * 100), isGroupPkg: !!it.isGroupPkg },
      approve,
    )
    return
  }
  // 0.9.5 #15 对接复核 P1-1：桌台详情行内同意已付商品退品，与管理审批页一致先弹二次确认
  if (approve && it.paidOnline && !it.isGroupPkg) {
    inlineRefundConfirm.value = it
    return
  }
  reviewVoidItem(it, approve)
}
function confirmInlineVoidApprove() {
  const it = inlineRefundConfirm.value
  inlineRefundConfirm.value = null
  if (!it) return
  reviewVoidItem(it, true)
}
function onPaySwapDiff(it: any) {
  if (!t.value || !it) return
  if (forceQrPay.value) return openStaffQrPaySheet(t.value.id)
  const reqId = it.swapRequestId
  const uids = reqId && sb.value
    ? sb.value.items.filter((x: any) => !x.voided && x.swapDiffPending && x.swapRequestId === reqId).map((x: any) => x.uid)
    : [it.uid]
  startCheckout(uids.length ? uids : [it.uid])
}
function isPrimarySwapDiffItem(c: BatchCard, it: any): boolean {
  if (!it || !it.swapDiffPending) return false
  const first = (c.items || []).find((x: any) => !x.voided && x.swapDiffPending && x.swapRequestId === it.swapRequestId && Number(x.swapDiffAmount) > 0)
    || (c.items || []).find((x: any) => !x.voided && x.swapDiffPending && x.swapRequestId === it.swapRequestId)
  return !first || first.uid === it.uid
}
function openApprovalsFromTable() {
  tmp.returnToPendingCash = null
  tmp.returnToWorkClearBoard = null
  closeOverlay()
  state.subScreen = 'approvals'
}

const checkedSet = computed(() => new Set(checkedUids.value))
const checkedItems = computed<any[]>(() => ((sb.value && sb.value.items) || []).filter((i: any) => checkedSet.value.has(i.uid) && !i.voided))
const hasChecked = computed(() => checkedItems.value.length > 0)
// 0.9.11 #5 勾选取酒行时仅允许存酒，禁用/灰化退品、换品与赠送按钮
const hasWineChecked = computed(() => checkedItems.value.some((i: any) => !!i._wine))

function isChecked(uidOrItem: any): boolean {
  if (uidOrItem && typeof uidOrItem === 'object') {
    const uids: string[] = Array.isArray(uidOrItem._mergedUids) && uidOrItem._mergedUids.length ? uidOrItem._mergedUids : [uidOrItem.uid]
    return uids.length > 0 && uids.every((u) => checkedSet.value.has(u))
  }
  return checkedSet.value.has(String(uidOrItem))
}

function isPartialChecked(it: any): boolean {
  if (!it || typeof it !== 'object' || !Array.isArray(it._mergedUids) || it._mergedUids.length <= 1) return false
  const hit = it._mergedUids.filter((u: string) => checkedSet.value.has(u)).length
  return hit > 0 && hit < it._mergedUids.length
}

function toggleCheck(it: any) {
  if (!it || it.voided) return
  const uids: string[] = Array.isArray(it._mergedUids) && it._mergedUids.length ? it._mergedUids : [it.uid]
  const cur = [...checkedUids.value]
  const allIn = uids.every((u) => cur.includes(u))
  if (allIn) {
    checkedUids.value = cur.filter((u) => !uids.includes(u))
  } else {
    for (const u of uids) {
      if (!cur.includes(u)) cur.push(u)
    }
    checkedUids.value = cur
  }
}

function pickBatchOrderedBy(sc: StaffChoice) {
  const target = editingOrderedByBatch.value
  const same = isPickedOrderedBy(sc)
  editingOrderedByBatch.value = null
  staffFilterQuery.value = ''
  if (!t.value || !target || !sc || !sc.id || same) return
  // UX-5：选中员工后弹自绘二次确认卡，不直接提交
  confirmOrderedBy.value = { batch: target, staff: sc }
}

async function commitOrderedByConfirm() {
  const pending = confirmOrderedBy.value
  if (!t.value || !pending || confirmOrderedByBusy.value) return
  confirmOrderedByBusy.value = true
  try {
    const ok = await updateBatchOrderedBy(t.value.id, pending.batch.batchId, pending.staff.id, pending.staff.name)
    if (ok) confirmOrderedBy.value = null
  } finally {
    confirmOrderedByBusy.value = false
  }
}

// 点击总待支付按钮：整桌结账（#5 挂审期间严格拦结账；金额遮罩或禁结账角色统一走亮码/呼吧台）
function onPayPostpay() {
  if (!t.value) return
  if (hasPendingAudit.value) return showToast('本桌有待审批退品（审），请先审核后再结账', true)
  if (forceQrPay.value) openStaffQrPaySheet(t.value.id)
  else startCheckout()
}

// 0.7.0 #18 & v1.7.0 #1：点击某张未结订单进入结账页，携带批次元数据以隔离他单支付方式并支持追加/取消/挂账
function onPayBatch(batch: BatchCard) {
  if (!t.value) return
  if (hasPendingAudit.value) return showToast('本桌有待审批退品（审），请先审核后再结账', true)
  if (forceQrPay.value) return openStaffQrPaySheet(t.value.id)
  const batchMeta = {
    batchId: batch.batchId,
    batchNo: batch.batchNo,
    orderNo5: batch.orderNo5,
    isPrepayPending: !!batch.isPrepayPending,
  }
  const uids = (batch.items || [])
    .filter((i: any) => !i.paidOnline && !i.gifted && !i._wine && !i.voided && !i.isGroupPkg)
    .map((i: any) => i.uid)
  // L3 Carbon R2 P2-1(a) & R3 P2-1：与 OrdersView / submitOrderDraft 同构，有未付普通商品即进结账页（仅他批未结才传 uids 进 splitMode），纯团购批才直弹核券
  const hasOtherUnpaid = ((sb.value && sb.value.items) || []).some((i: any) =>
    i && Number(i._batchId || 0) !== Number(batch.batchId || 0)
    && !i.paidOnline && !i.gifted && !i._wine && !i.voided && !i._batchSettled)
  if (uids.length) {
    startCheckout(hasOtherUnpaid ? uids : undefined, batchMeta)
    return
  }
  const pendingGrps = (batch.items || []).filter((i: any) => i.isGroupPkg && !i.paidOnline && !i.voided)
  if (pendingGrps.length) {
    openGrouponScanModal(t.value.id, { targetItem: pendingGrps[0], pendingGrouponItems: pendingGrps })
    return
  }
  startCheckout(undefined, batchMeta)
}

// v1.7.0 #6：已挂账订单右下角「撤销」按钮——按单独立撤销该笔挂账，不影响同桌其他已付或已挂账订单
const revokeCreditTarget = ref<BatchCard | null>(null)
const revokeCreditBusy = ref(false)
function openBatchRevokeCredit(c: BatchCard) {
  if (!c || !c.creditTabId || !canRefundDirect() || revokeCreditBusy.value) return
  if (c.creditRepaid) {
    showToast('该笔挂账已回款，请先在挂账状况撤销回款', true)
    return
  }
  revokeCreditTarget.value = c
}
async function doRevokeOnTableCredit() {
  const target = revokeCreditTarget.value
  if (revokeCreditBusy.value || !target || !sb.value || !sb.value._orderId) return
  revokeCreditBusy.value = true
  try {
    const ok = await revokeOnTableCreditNow(Number(sb.value._orderId), target.creditTabId || undefined, '桌台详情撤销挂账')
    if (ok) revokeCreditTarget.value = null
  } finally {
    revokeCreditBusy.value = false
  }
}

// v1.7.0 #4：在座已开台桌台已结账订单右下角「现金 / 自定义」可点击更改支付方式抽屉
interface OfflinePayChoice { k: 'cash' | 'custom'; l: string; id?: number }
interface OfflinePayRecord { id: number; method: number; payMethodId: number | null; label: string; amountFen: number }
const payMethodDrawerBatch = ref<BatchCard | null>(null)
const payMethodDrawerLoading = ref(false)
const payMethodDrawerSaving = ref(false)
const payMethodChannels = ref<OfflinePayChoice[]>([])
const payMethodRecords = ref<OfflinePayRecord[]>([])
const pickedPayRecordId = ref<number>(0)
let payMethodLoadSeq = 0

const activePayRecord = computed<OfflinePayRecord | null>(() => {
  if (!payMethodRecords.value.length) return null
  return payMethodRecords.value.find((p) => p.id === pickedPayRecordId.value) || payMethodRecords.value[0] || null
})

function isBatchPayChannelCurrent(ch: OfflinePayChoice): boolean {
  const cur = activePayRecord.value
  if (!cur) return false
  if (ch.id && cur.payMethodId) return Number(cur.payMethodId) === Number(ch.id)
  if (ch.k === 'cash' && cur.method === 3 && !cur.payMethodId) return true
  return cur.label === ch.l
}

async function openBatchPayMethodDrawer(c: BatchCard) {
  if (!c || !canRefundDirect() || !c.hasChangeableOffline || !sb.value || !sb.value._orderId) return
  if (payMethodDrawerSaving.value || live.busy) return
  payMethodDrawerBatch.value = c
  payMethodChannels.value = []
  payMethodRecords.value = []
  pickedPayRecordId.value = 0
  if (!liveOn.on) {
    payMethodChannels.value = [
      { k: 'cash', l: '现金' },
      { k: 'custom', l: '刷卡', id: 901 },
    ]
    payMethodRecords.value = [{ id: 1, method: 3, payMethodId: null, label: '现金', amountFen: Math.round((c.paidAmt || c.total || 0) * 100) }]
    pickedPayRecordId.value = 1
    return
  }
  const seq = ++payMethodLoadSeq
  payMethodDrawerLoading.value = true
  try {
    const orderId = Number(sb.value._orderId)
    const [pms, info] = await Promise.all([
      fetchPayMethods('pos_order'),
      getPayInfo(orderId),
    ])
    if (seq !== payMethodLoadSeq || !payMethodDrawerBatch.value) return
    if (Array.isArray(pms)) {
      const avail = pms.filter((x) => x.legacyMethod === 3 || x.legacyMethod === 90 || !x.legacyMethod)
      payMethodChannels.value = avail.map((pm) => ({
        k: pm.legacyMethod === 3 ? 'cash' : 'custom',
        l: pm.name,
        id: pm.id,
      }))
    }
    const allowIds = new Set<number>((c.changeablePaymentIds || []).map((x) => Number(x)).filter((n) => n > 0))
    const list: OfflinePayRecord[] = ((info && info.payments) || [])
      .filter((p: any) => p && p.status === 1 && (p.method === 3 || p.method === 90)
        && String(p.remark || '').trim() !== '预订定金'
        && (p.netPositive != null ? !!p.netPositive : ((Number(p.amount) || 0) - (Number(p.refundedAmount) || 0)) > 0)
        && allowIds.size > 0 && allowIds.has(Number(p.id)))
      .map((p: any) => ({
        id: Number(p.id),
        method: Number(p.method),
        payMethodId: p.payMethodId ? Number(p.payMethodId) : null,
        label: String(p.payMethodName || (p.method === 3 ? '现金' : '自定义收款')),
        amountFen: Math.max(0, (Number(p.amount) || 0) - (Number(p.refundedAmount) || 0)),
      }))
    payMethodRecords.value = list
    pickedPayRecordId.value = list.length ? list[0].id : 0
  } catch (e: any) {
    if (seq !== payMethodLoadSeq) return
    showToast((e && (e.msg || e.message)) || '加载可更改支付方式失败', true)
  } finally {
    if (seq === payMethodLoadSeq) payMethodDrawerLoading.value = false
  }
}

async function onPickBatchPayMethod(ch: OfflinePayChoice) {
  const cur = activePayRecord.value
  if (!cur || !sb.value || !sb.value._orderId || payMethodDrawerSaving.value || live.busy) return
  if (isBatchPayChannelCurrent(ch)) return
  if (!liveOn.on) {
    payMethodDrawerBatch.value = null
    showToast(`演示模式：已改为 ${ch.l}`)
    return
  }
  payMethodDrawerSaving.value = true
  try {
    const targetMethod = ch.k === 'cash' ? 3 : 90
    const ok = await changeOnTablePaymentMethodNow(Number(sb.value._orderId), cur.id, targetMethod, ch.id, ch.l)
    if (ok) payMethodDrawerBatch.value = null
  } finally {
    payMethodDrawerSaving.value = false
  }
}

function openPayMethodFromBatchDetail() {
  const b = paidBatchDetail.value
  if (!b) return
  paidBatchDetail.value = null
  openBatchPayMethodDrawer(b)
}

// 0.8.0 #4 / 1.5.0 #6a-d 桌台充值订单：安全受控撤销（暗黑自绘二次确认）、转单、改下单人、改业绩归属
const checkedTopupIds = ref<number[]>([])
const undoTopupConfirm = ref<boolean>(false)
const undoTopupTarget = ref<any>(null)
const undoTopupBusy = ref<boolean>(false)
const editingTopupStaff = ref<{ tp: any; field: 'operator' | 'staff' } | null>(null)

const canUndoTopup = computed(() => memberCanUndo())
const canTransferTopup = computed(() => {
  if (!liveOn.on) return true
  const p: any = me.perms || {}
  if ((me as any).readOnly || p.readOnly) return false
  return !!(me.owner || p.owner || p.canCash)
})
const canEditTopupOperator = computed(() => {
  if (!liveOn.on) return true
  const p: any = me.perms || {}
  if ((me as any).readOnly || p.readOnly) return false
  return !!(me.owner || p.owner || p.canAdmin || p.canCash)
})
const canEditTopupStaff = computed(() => {
  if (!liveOn.on) return true
  const p: any = me.perms || {}
  if ((me as any).readOnly || p.readOnly) return false
  return !!(me.owner || p.owner || p.canAdmin)
})

function isTopupMutable(tp: any): boolean {
  return !!(tp && tp.mutable !== false)
}

function topupImmutableReason(tp: any): string {
  return String((tp && tp.immutableReason) || '非当前营业日或已日结，不可操作')
}

function onTransferTopup(tp: any) {
  if (!t.value || !tp || tp.undone || tp.undoStatus === 1) return
  if (!isTopupMutable(tp)) return showToast(topupImmutableReason(tp), true)
  if (!canTransferTopup.value) return showToast('需要经手现金权限才能操作充值转单', true)
  const id = Number(tp._id || tp.id)
  if (!id) return
  openTopupTransferPicker(t.value.id, id, tp.orderNo5 || '')
}

function onPromptUndoTopup(tp: any) {
  if (!tp || tp.undone) return
  // undoStatus === 1（通道原路退款中）允许跨营业日续退以解阻日结；新发起撤销受 mutable 约束
  if (tp.undoStatus !== 1 && !isTopupMutable(tp)) return showToast(topupImmutableReason(tp), true)
  if (!canUndoTopup.value) return showToast('需同时具备收银与退款权限（或店主）才可撤销充值', true)
  undoTopupTarget.value = tp
}

async function confirmSingleUndoTopup() {
  const tp = undoTopupTarget.value
  if (!tp || undoTopupBusy.value) return
  const id = Number(tp._id || tp.id)
  if (!id) return
  undoTopupBusy.value = true
  try {
    const ok = await undoTableTopups([id], '桌台充值撤销')
    if (ok) undoTopupTarget.value = null
  } finally {
    undoTopupBusy.value = false
  }
}

function openTopupStaffPicker(tp: any, field: 'operator' | 'staff') {
  if (!tp || tp.undone || tp.undoStatus === 1) return
  if (!isTopupMutable(tp)) return showToast(topupImmutableReason(tp), true)
  if (field === 'operator' && !canEditTopupOperator.value) {
    return showToast('无权修改充值下单人', true)
  }
  if (field === 'staff' && !canEditTopupStaff.value) {
    return showToast('仅店主或管理员可修改充值业绩归属', true)
  }
  editingTopupStaff.value = { tp, field }
  staffFilterQuery.value = ''
}

function closeTopupStaffPicker() {
  editingTopupStaff.value = null
  staffFilterQuery.value = ''
}

function isPickedTopupStaff(sc: StaffChoice): boolean {
  const cur = editingTopupStaff.value
  if (!cur || !sc) return false
  if (cur.field === 'operator') {
    if (cur.tp.operatorId && sc.id) return Number(cur.tp.operatorId) === Number(sc.id)
    return String(cur.tp.operatorName || '') === String(sc.name || '')
  }
  if (cur.tp.staffId && sc.id) return Number(cur.tp.staffId) === Number(sc.id)
  return String(cur.tp.staff || '') === String(sc.name || '')
}

async function pickTopupStaff(sc: StaffChoice) {
  const cur = editingTopupStaff.value
  editingTopupStaff.value = null
  staffFilterQuery.value = ''
  if (!t.value || !cur || !sc || !sc.id) return
  const id = Number(cur.tp._id || cur.tp.id)
  if (!id) return
  if (cur.field === 'operator') {
    await updateTopupStaffNow(t.value.id, id, { operatorId: sc.id, operatorName: sc.name })
  } else {
    await updateTopupStaffNow(t.value.id, id, { staffId: sc.id, staffName: sc.name })
  }
}

// 主栏右侧「清台」按钮：存在待退金额先进手动原路退款；已付清直接清台；未付先进结账/扫码买单；未点酒直接撤台清台
function onClearTableBtn() {
  if (!t.value) return
  if (hasPendingAudit.value) return showToast('本桌有待审批退品（审），请先审核后再结账', true)
  if (hasOverpaidFlag.value) return openManualRefundModal(t.value.id)
  if (minBlocksRefund.value) return forceQrPay.value ? openStaffQrPaySheet(t.value.id) : startCheckout()
  if (canQuickFinish.value) return finishAlreadyPaidSubBill()
  if (isEmptyOpened.value) return cancelActiveTable()
  onPayPostpay()
}

// ---------- 底部 3 排按钮动作 ----------
// 0.7.0 #13 & 1.0.10 昨日-26：支持多选批量退品（含未结未出票单品直接取消划掉；待补差商品仍严禁直接退品）
function doVoidChecked() {
  if (!checkedItems.value.length) return showToast('请先勾选要退的商品', true)
  if (hasWineChecked.value) return showToast('取酒记录仅支持存酒，不支持退品', true)
  const list = checkedItems.value.filter((i: any) => !i.swapDiffPending)
  if (!list.length) return showToast('待补差商品请直接点击「取消换品」或先补清差价', true)
  if (list.length === 1) {
    const first = list[0]
    if (first.isCrossGift) return declineCrossTableGift(first.uid)
    promptVoidOrRefund(first.uid, !!(first.paidOnline || first._batchSettled))
    return
  }
  const normalList = list.filter((i: any) => !i.isCrossGift && !i._wine)
  if (!normalList.length) return showToast('所选商品需逐条处理', true)
  promptVoidOrRefund('', false, normalList.map((i: any) => i.uid))
}

function doSwapChecked() {
  if (!checkedItems.value.length) return showToast('请先勾选要换的商品', true)
  if (hasWineChecked.value) return showToast('取酒记录仅支持存酒，不支持换品', true)
  // 1.0.10 昨日-26（3A）：放开套餐(isCombo)与未结单(_prepayPending / 后结未付)换品；仅拦团购/赠品/已退/挂审/待补差/取酒
  const invalid = checkedItems.value.find((i: any) => i.isGroupPkg || i.gifted || i.voided || i.pendingVoid || i.swapDiffPending || i._wine)
  if (invalid) {
    return showToast('团购券、赠品、挂审或待补差商品不支持换品', true)
  }
  const onTablePaid = !!(sb.value && sb.value._settled)
  const paidList = checkedItems.value.filter((i: any) => i.paidOnline || i._batchSettled || onTablePaid)
  const unpaidList = checkedItems.value.filter((i: any) => !i.paidOnline && !i._batchSettled && !onTablePaid)
  if (paidList.length > 0 && unpaidList.length > 0) {
    return showToast('已付款与未付款商品不能混选换品，请分开勾选', true)
  }
  const isUnpaid = unpaidList.length === checkedItems.value.length
  const anyPrepay = unpaidList.some((i: any) => !!i._prepayPending)
  const anyNonPrepay = unpaidList.some((i: any) => !i._prepayPending)
  if (isUnpaid && anyPrepay && anyNonPrepay) {
    return showToast('未结未出票与已出票后结商品不能混选换品，请分开勾选', true)
  }
  const oldItems = checkedItems.value.map((i: any) => ({
    uid: i.uid,
    itemId: i._id,
    name: i.name,
    qty: Math.max(1, Number(i.qty) || 1),
    amount: (Number(i.price) || 0) * Math.max(1, Number(i.qty) || 1),
  }))
  const totalAmount = oldItems.reduce((s: number, x: any) => s + x.amount, 0)
  const first = oldItems[0]
  checkedUids.value = []
  openOverlay('SwapItemModal', {
    itemUid: first.uid,
    itemId: first.itemId,
    itemName: first.name,
    itemQty: first.qty,
    itemAmount: totalAmount,
    oldItems,
    isUnpaid,
    isPrepayPending: isUnpaid && anyPrepay,
  })
}

// 0.8.0 #2 支持勾选多个已点商品批量改赠；0.9.0 #5 未勾选时直接进入「赠送点单」界面
function doGiftChecked() {
  if (!checkedItems.value.length) {
    startOrdering('gift')
    return
  }
  if (hasWineChecked.value) return showToast('取酒记录仅支持存酒，不支持改赠', true)
  // 1.5.3 #2：允许勾选未结订单（含先付未出票 _prepayPending）的商品执行赠送
  const targets = checkedItems.value.filter((i: any) => !i.gifted && !i.paidOnline && !i._batchSettled && !i.isGroupPkg && !i.voided && !i.pendingVoid && !i.swapDiffPending && !i._wine)
  if (!targets.length) return showToast('所选商品不可改赠（已付/已赠/已退/待补差/团购不可赠）', true)
  const uids = targets.map((i: any) => i.uid)
  giftItems(uids)
  const uidSet = new Set(uids)
  checkedUids.value = checkedUids.value.filter((u) => !uidSet.has(u))
}

function doGroupVerify() {
  if (!t.value) return
  if (hasPendingAudit.value) return showToast('本桌有待审批退品/换品，请先审核后再验券', true)
  openGrouponScanModal(t.value.id)
}

function doTopup() {
  if (!t.value) return
  openMemberSheet(t.value.id, t.value.staff || state.currentStaff || '')
}

function buildDemoTableStoreItems() {
  const items: any[] = (sb.value && Array.isArray(sb.value.items)) ? sb.value.items : []
  const menuList: any[] = Array.isArray(state.menu) ? state.menu : []
  const hasConfiguredStorable = menuList.some((m: any) => m && !m.isGroupPkg && !m.isCombo && (Number(m.storagePolicy) > 0 || m.canStore || m.isBottle))
  const inUseWines: any[] = []
  const prodMap = new Map<string, any>()
  items.filter((i: any) => i && !i.voided && !i._prepayPending && !i.swapDiffPending).forEach((i: any, idx: number) => {
    if (i._wine) {
      inUseWines.push({
        wineId: Number(i._lockerId || (9000 + idx)),
        productId: Number(i._pid || 0),
        productName: cleanTakeName(i.name),
        specText: i._specText || '',
        remain: i._remain != null ? Number(i._remain) : 100,
        locker: i._lockerSlot || '',
        storagePolicy: 2,
      })
      return
    }
    if (i.isGroupPkg || i.isCombo) return
    const matched = menuList.find((m: any) => m && !m.isGroupPkg && !m.isCombo && (m.name === i.name || (i._pid && Number(m._id) === Number(i._pid))))
    const storable = hasConfiguredStorable ? !!(i.isBottle || (matched && (Number(matched.storagePolicy) > 0 || matched.canStore || matched.isBottle))) : true
    if (!storable) return
    const pid = Number((matched && matched._id) || i._pid || (1000 + idx))
    const specTxt = String(i._specText || '').trim()
    const k = `${pid}|${specTxt}`
    const qty = Math.max(1, Number(i.qty) || 1)
    const exist = prodMap.get(k)
    if (exist) {
      exist.quantity += qty
      exist.left += qty
    } else {
      prodMap.set(k, {
        productId: pid,
        productName: i.name,
        specText: specTxt || null,
        quantity: qty,
        stored: 0,
        left: qty,
        storagePolicy: matched && matched.storagePolicy != null ? Number(matched.storagePolicy) : 2,
        categoryName: (matched && matched.cat) || '本桌可存酒水',
        price: Math.round((Number(i.price) || 0) * 100),
      })
    }
  })
  const products = Array.from(prodMap.values())
  return {
    orderId: Number((sb.value && sb.value._orderId) || 0),
    tableNo: t.value ? t.value.id : '',
    products,
    inUseWines,
    customer: null,
    canStoreOther: canStoreOtherWine.value,
    hasStorable: products.length > 0 || inUseWines.length > 0,
  }
}

async function doStoreWine() {
  if (!t.value || storeLoading.value) return
  if (liveOn.on && !me.modules.includes('wine')) {
    return showToast('本店未开通存酒模块，无法登记存酒', true)
  }
  if (!canStoreWine.value) {
    return showToast('当前职位没有桌台存酒权限', true)
  }
  const orderId = Number((sb.value && sb.value._orderId) || (t.value && t.value._orderId) || 0)
  // v1.7.0 #5：未勾选商品时，拉取本桌实际可存酒水（含已付/后结可存单品、套餐拆解、赠酒、本桌取酒回存，排除未出票先付/不可存/已存满）
  if (!checkedItems.value.length) {
    if (liveOn.on) {
      if (!orderId) {
        if (canStoreOtherWine.value) storeOtherConfirmOpen.value = true
        else showToast('当前桌台没有可存酒水', true)
        return
      }
      storeLoading.value = true
      try {
        const data: any = await getWineOrderItems(orderId)
        state.tableStoreItems = data
        const hasStorable = data && data.hasStorable != null
          ? !!data.hasStorable
          : (((data && data.products) || []).some((p: any) => (p.left != null ? Number(p.left) : (Number(p.quantity || 0) - Number(p.stored || 0))) > 0)
            || ((data && data.inUseWines) || []).length > 0)
        const allowOther = data && data.canStoreOther != null ? !!data.canStoreOther : canStoreOtherWine.value
        if (!hasStorable) {
          if (allowOther) {
            storeOtherConfirmOpen.value = true
          } else {
            showToast('当前桌台没有可存酒水', true)
          }
          return
        }
        startOrdering('store', { storeScope: 'table' })
      } catch (e: any) {
        showToast((e && (e.msg || e.message)) || '加载本桌可存酒水失败', true)
      } finally {
        storeLoading.value = false
      }
      return
    }
    const demoBox = buildDemoTableStoreItems()
    state.tableStoreItems = demoBox
    if (!demoBox.hasStorable) {
      if (canStoreOtherWine.value) storeOtherConfirmOpen.value = true
      else showToast('当前桌台没有可存酒水', true)
      return
    }
    startOrdering('store', { storeScope: 'table' })
    return
  }
  // #11 存酒多选 + 套餐拆解 + 0.9.11 #5 取酒回存 + v1.7.0 #5 严格排除未出票先付/不可存并按后端剩余可存量封顶
  const menuList: any[] = Array.isArray(state.menu) ? state.menu : []
  const menuById = new Map<number, any>()
  let hasConfiguredStorable = false
  menuList.forEach((m: any) => {
    if (m && !m.isGroupPkg && m._id) menuById.set(Number(m._id), m)
    if (m && !m.isGroupPkg && !m.isCombo && (Number(m.storagePolicy) > 0 || m.canStore)) hasConfiguredStorable = true
  })
  const isMenuStorable = (m: any, skuId?: any, unitRatio?: any) => {
    if (!hasConfiguredStorable) return true
    if (!m || !(Number(m.storagePolicy) > 0 || m.canStore)) return false
    // L3 Carbon P0-1：仅整支可存(storagePolicy=1)商品须核验下单 SKU.isWholeBottle，散杯不可兑存整支
    if (Number(m.storagePolicy) === 1 && skuId && Array.isArray(m._skus) && m._skus.length) {
      const sk = m._skus.find((x: any) => Number(x.id) === Number(skuId))
      if (sk) return !!sk.isWholeBottle || Number(sk.unitRatio) > 1 || Number(unitRatio) > 1
    }
    return true
  }

  let serverOrderItems: any = null
  if (liveOn.on && orderId > 0) {
    storeLoading.value = true
    try {
      serverOrderItems = await getWineOrderItems(orderId)
      state.tableStoreItems = serverOrderItems
    } catch (e: any) {
      showToast((e && (e.msg || e.message)) || '加载本桌可存酒水失败', true)
      return
    } finally {
      storeLoading.value = false
    }
  }
  const serverLeftMap = new Map<string, number>()
  const serverProdPolicy = new Map<number, number>()
  if (serverOrderItems && Array.isArray(serverOrderItems.products)) {
    serverOrderItems.products.forEach((p: any) => {
      const pid = Number(p.productId || 0)
      const spec = String(p.specText || '').trim()
      const left = p.left != null ? Number(p.left) : Math.max(0, Number(p.quantity || 0) - Number(p.stored || 0))
      if (pid > 0) {
        serverLeftMap.set(`${pid}|${spec}`, (serverLeftMap.get(`${pid}|${spec}`) || 0) + Math.max(0, left))
        if (p.storagePolicy != null) serverProdPolicy.set(pid, Number(p.storagePolicy))
      }
    })
  }
  const pickedList: any[] = []
  let skippedUnstorable = false
  checkedItems.value
    .filter((i: any) => !i.voided && !i._prepayPending && !i.swapDiffPending)
    .forEach((i: any) => {
      if (i._wine) {
        const cleanName = cleanTakeName(i.name)
        const matchedMenu = i._pid ? menuById.get(Number(i._pid)) : menuList.find((x: any) => !x.isGroupPkg && x.name === cleanName)
        // 1.0.1 PM-Bug#1 + Helium P1-#1：取存酒回存保留原瓶 lockerId 与余量，提交走原瓶归柜接口绝不新建重复存酒
        pickedList.push({
          productId: (matchedMenu && matchedMenu._id) || i._pid || undefined,
          name: cleanName,
          qty: 1,
          maxQty: 1,
          fromOrder: false,
          fromTake: true,
          lockerId: Number(i._lockerId) || 0,
          remain: i._remain != null ? Number(i._remain) : undefined,
          origSlot: i._lockerSlot || '',
        })
        return
      }
      if (i.isGroupPkg || i.isCombo) {
        let children: any[] = Array.isArray(i._setChildren) ? i._setChildren : []
        if (!children.length && i.isGroupPkg) {
          const pkgDef = menuList.find((m: any) => m && m.isGroupPkg && m.name === i.name)
          const contents: any[] = Array.isArray(pkgDef && pkgDef._contents) ? pkgDef._contents : []
          children = contents.map((c: any) => ({
            productId: c.productId || undefined,
            name: c.productName || c.name || '',
            specText: c.specText || '',
            qty: Math.max(1, Number(c.quantity || c.qty || 1)) * Math.max(1, Number(i.qty) || 1),
          })).filter((c: any) => c.name)
        }
        if (children.length) {
          const storable = children.filter((c: any) => {
            const m = c.productId ? menuById.get(Number(c.productId)) : menuList.find((x: any) => !x.isGroupPkg && !x.isCombo && x.name === c.name)
            return isMenuStorable(m, c.skuId, c.unitRatio)
          })
          if (!storable.length) {
            skippedUnstorable = true
            return
          }
          storable.forEach((c: any) => {
            const cRatio = Math.max(1, Number(c.unitRatio) || 1)
            const pid = c.productId ? Number(c.productId) : 0
            const spec = String(c.specText || '').trim()
            let want = Math.min(99, Math.max(1, Number(c.qty) || 1) * cRatio)
            let maxQty = want
            if (serverOrderItems && pid > 0) {
              const rem = serverLeftMap.get(`${pid}|${spec}`) ?? 0
              if (rem <= 0) { skippedUnstorable = true; return }
              maxQty = rem
              want = Math.min(want, rem)
              serverLeftMap.set(`${pid}|${spec}`, Math.max(0, rem - want))
            }
            const m = pid ? menuById.get(pid) : null
            pickedList.push({
              productId: pid || undefined,
              name: c.name,
              qty: want,
              maxQty,
              specText: spec || undefined,
              fromOrder: true,
              storagePolicy: serverProdPolicy.get(pid) ?? (m && m.storagePolicy != null ? Number(m.storagePolicy) : undefined),
            })
          })
          return
        }
        skippedUnstorable = true
        return
      }
      const matched = i._pid ? menuById.get(Number(i._pid)) : menuList.find((x: any) => !x.isGroupPkg && !x.isCombo && x.name === i.name)
      if (!isMenuStorable(matched, i._skuId, i._unitRatio)) {
        skippedUnstorable = true
        return
      }
      const itemRatio = Math.max(1, Number(i._unitRatio) || 1)
      const pid = Number(i._pid || (matched && matched._id) || 0)
      const spec = String(i._specText || '').trim()
      let want = Math.min(99, Math.max(1, Number(i.qty) || 1) * itemRatio)
      let maxQty = want
      if (serverOrderItems && pid > 0) {
        const rem = serverLeftMap.get(`${pid}|${spec}`) ?? 0
        if (rem <= 0) { skippedUnstorable = true; return }
        maxQty = rem
        want = Math.min(want, rem)
        serverLeftMap.set(`${pid}|${spec}`, Math.max(0, rem - want))
      }
      pickedList.push({
        productId: pid || undefined,
        name: i.name,
        qty: want,
        maxQty,
        specText: spec || undefined,
        fromOrder: true,
        storagePolicy: serverProdPolicy.get(pid) ?? (matched && matched.storagePolicy != null ? Number(matched.storagePolicy) : undefined),
      })
    })
  if (!pickedList.length) {
    showToast(skippedUnstorable ? '所选商品不可存酒或已存满' : '所选商品暂不可存酒（未出票先付或不可存）', true)
    return
  }
  quickBottleCheckInFromTable(t.value.id, pickedList)
}

function doTakeWine() {
  if (!t.value) return
  openOverlay('SmartTakeWineModal', { tid: t.value.id })
}

// 1.0.11 #4：点击桌台详情右上角低消状态可一键取消/恢复低消（真数据走 waiveMinSpend，权限由后端兜底）
function onTapMinSpend() {
  if (!t.value || !sb.value) return
  if (!(Number(t.value.minSpend) > 0)) {
    return showToast('本桌当前无低消限制')
  }
  const alreadyWaived = !!sb.value._minWaived
  if (!liveOn.on) {
    sb.value._minWaived = !alreadyWaived
    showToast(alreadyWaived ? '演示模式：已恢复本桌低消' : '演示模式：已取消本桌低消')
    return
  }
  const oid = Number(sb.value._orderId || 0)
  if (!oid) return
  uni.showModal({
    title: alreadyWaived ? '恢复本桌低消' : '取消本桌低消',
    content: alreadyWaived
      ? `确认恢复 ${t.value.id} 的低消要求（${fmt(t.value.minSpend)}）？`
      : `确认取消 ${t.value.id} 的低消要求（${fmt(t.value.minSpend)}），不再收取低消补差？`,
    confirmText: alreadyWaived ? '确认恢复' : '取消低消',
    confirmColor: '#C4253D',
    success: async (res) => {
      if (!res.confirm || live.busy) return
      live.busy = true
      try {
        await waiveMinSpend(oid, !alreadyWaived)
        await refreshTables().catch(() => {})
        showToast(alreadyWaived ? '已恢复本桌低消' : '已取消本桌低消')
      } catch (e: any) {
        showToast((e && (e.msg || e.message)) || '操作低消失败', true)
      } finally {
        live.busy = false
      }
    },
  })
}

// 1.0.11 #5（4A）& 1.0.13 #8：在低消左边加入「打印票据」按钮，支持总单 / 勾选订单、打印出品单、收款方式与下单服务员/营销分开展示
const printModalOpen = ref(false)
const printAllMode = ref(true)
const printTicketMode = ref<0 | 1>(0) // 0=消费小票 1=出品单
const printPickedBatchIds = ref<string[]>([])

const printableBatches = computed<BatchCard[]>(() => {
  return [...consumeBatches.value, ...giftBatches.value].filter((b) =>
    Array.isArray(b.items) && b.items.some((i: any) => !i.voided),
  )
})

function openPrintReceiptModal(onlyBatchId?: string) {
  if (!t.value || !sb.value) return
  printTicketMode.value = 0
  if (onlyBatchId) {
    printAllMode.value = false
    printPickedBatchIds.value = [onlyBatchId]
  } else {
    printAllMode.value = true
    printPickedBatchIds.value = printableBatches.value.map((b) => b.id)
  }
  printModalOpen.value = true
}

function printPaidBatchNow() {
  if (!paidBatchDetail.value) return
  const bid = paidBatchDetail.value.id
  paidBatchDetail.value = null
  openPrintReceiptModal(bid)
}

function togglePrintBatch(bid: string) {
  printAllMode.value = false
  const idx = printPickedBatchIds.value.indexOf(bid)
  if (idx >= 0) printPickedBatchIds.value.splice(idx, 1)
  else printPickedBatchIds.value.push(bid)
}

function batchPayMethodText(b: BatchCard): string {
  if (b.payState === 'paid') return b.paidMethodSummary || b.payLabel || '已付'
  if ((b.paidAmt || 0) > 0 && b.paidMethodSummary) return `部分已付(${b.paidMethodSummary}) / 未结`
  return b.payLabel || '未结'
}

function paidDetailLinesOf(b: BatchCard | null): any[] {
  if (!b || b.isGiftBatch) return []
  if (Array.isArray(b.payDetails) && b.payDetails.length) return b.payDetails
  if (!liveOn.on && sb.value && Array.isArray(sb.value._payDetails) && sb.value._payDetails.length && b.payState === 'paid') {
    return sb.value._payDetails
  }
  if (b.wholeOrderPay && (b.paidAmt || 0) > 0 && sb.value && Array.isArray(sb.value._payDetails) && sb.value._payDetails.length) {
    return sb.value._payDetails
  }
  return []
}

function fmtFen2(fen: number | null | undefined): string {
  return fmtMoney2((Number(fen) || 0) / 100)
}

const selectedPrintBatches = computed<BatchCard[]>(() => {
  return printAllMode.value
    ? printableBatches.value
    : printableBatches.value.filter((b) => printPickedBatchIds.value.includes(b.id))
})

const receiptPreviewText = computed<string>(() => {
  if (!t.value || !sb.value) return ''
  const batches = selectedPrintBatches.value
  const now = new Date()
  const p = (n: number) => String(n).padStart(2, '0')
  const timeStr = `${now.getFullYear()}-${p(now.getMonth() + 1)}-${p(now.getDate())} ${p(now.getHours())}:${p(now.getMinutes())}`
  const shopTitle = (liveOn.on && me.shopName) ? me.shopName : '1Kb 酒吧收银'
  const mktName = String(t.value._marketingName || t.value.staff || '自来客')
  const lines: string[] = [
    `====== ${shopTitle} ======`,
    printAllMode.value ? '【桌台消费总单】' : `【分单票据 · 共 ${batches.length} 单】`,
    `桌台：${t.value.id}${t.value.subBills && t.value.subBills.length > 1 ? ' (' + sb.value.label + ')' : ''}`,
    `营销：${mktName}`,
    `打印时间：${timeStr}`,
    '------------------------------',
  ]
  let totalYuan = 0
  let itemCnt = 0
  batches.forEach((b) => {
    lines.push(`#订单 ${b.orderNo5} (${b.time || '本场'})`)
    lines.push(`  收款方式：${batchPayMethodText(b)}`)
    lines.push(`  下单人：${b.orderedBy || '—'}  |  营销：${b.commStaff || mktName}`)
    b.items.forEach((it: any) => {
      if (it.voided) return
      const qty = Math.max(1, Number(it.qty) || 1)
      const amt = it.gifted ? 0 : (Number(it.price) || 0) * qty
      totalYuan += amt
      itemCnt += qty
      const tag = it.gifted ? '[赠]' : (it.isGroupPkg ? '[团]' : '')
      lines.push(`  ${tag}${it.name} ${unitQtyText(it)}  ${hideOrderAmt.value ? '--' : fmt(amt)}`)
      const cd = comboDetailText(it)
      if (cd) lines.push(`    含：${cd}`)
    })
  })
  if (itemCnt === 0) {
    lines.push('  （所选范围暂无有效商品明细）')
  }
  lines.push('------------------------------')
  lines.push(`商品件数：${itemCnt} 件`)
  lines.push(`小票合计：${hideOrderAmt.value ? '--' : fmt(totalYuan)}`)
  if (printAllMode.value) {
    lines.push(`本桌待付：${hideOrderAmt.value ? '--' : fmt(unpaid.value)}`)
    if (Number(t.value.minSpend) > 0) {
      lines.push(`低消要求：${sb.value._minWaived ? '已免低消' : fmt(t.value.minSpend)}`)
    }
  }
  lines.push('==============================')
  return lines.join('\n')
})

const kitchenPreviewText = computed<string>(() => {
  if (!t.value || !sb.value) return ''
  const batches = selectedPrintBatches.value
  const now = new Date()
  const p = (n: number) => String(n).padStart(2, '0')
  const timeStr = `${p(now.getMonth() + 1)}-${p(now.getDate())} ${p(now.getHours())}:${p(now.getMinutes())}`
  const mktName = String(t.value._marketingName || t.value.staff || '自来客')
  const lines: string[] = [
    '====== 【吧台/厨房出品单】 ======',
    `桌台：${t.value.id}${t.value.subBills && t.value.subBills.length > 1 ? ' (' + sb.value.label + ')' : ''}`,
    `营销：${mktName}`,
    `出品时间：${timeStr}`,
    '------------------------------',
  ]
  let itemCnt = 0
  batches.forEach((b) => {
    lines.push(`#订单 ${b.orderNo5} (${b.time || '本场'}) · 下单：${b.orderedBy || '—'}`)
    b.items.forEach((it: any) => {
      if (it.voided) return
      const qty = Math.max(1, Number(it.qty) || 1)
      itemCnt += qty
      const tag = it.gifted ? '[赠]' : (it.isGroupPkg ? '[团]' : '')
      const spec = it._specText ? ` (${it._specText})` : ''
      lines.push(`  ${tag}${it.name}${spec}  ${unitQtyText(it)}`)
      if (it.recipeText) lines.push(`    做法：${it.recipeText}`)
      const cd = comboDetailText(it)
      if (cd) lines.push(`    套餐明细：${cd}`)
    })
  })
  if (itemCnt === 0) {
    lines.push('  （请先勾选需要打印出品单的订单）')
  }
  lines.push('------------------------------')
  lines.push(`合计出品：${itemCnt} 件`)
  lines.push('==============================')
  return lines.join('\n')
})

const activePrintPreview = computed<string>(() =>
  printTicketMode.value === 1 ? kitchenPreviewText.value : receiptPreviewText.value,
)

function copyReceiptPreview() {
  const txt = activePrintPreview.value
  if (!txt) return
  uni.setClipboardData({
    data: txt,
    success: () => showToast(printTicketMode.value === 1 ? '出品单内容已复制' : '小票内容已复制'),
  })
}

function triggerCloudPrint(ticketMode?: 0 | 1) {
  if (ticketMode != null) printTicketMode.value = ticketMode
  if (!selectedPrintBatches.value.length) {
    showToast('请先勾选需要打印的订单', true)
    return
  }
  const label = printTicketMode.value === 1 ? '出品单' : '小票'
  showToast(`已切换${label}预览 · 云打印机直连待绑定设备，可直接复制内容`, true)
}

// 1.0.13 #11（3A）：点击已结清订单号进结账详情；在座已付批次弹只读本批结账详情（绝不放再付/反结账/整单退款）
const paidBatchDetail = ref<BatchCard | null>(null)
const topupDetailCard = ref<any>(null)
const openingOrderDetail = ref(false)

async function openSettledOrderDetailById(rawOrderId?: any) {
  if (openingOrderDetail.value) return true
  const rawStr = String(rawOrderId || '').trim()
  const targetOidNum = Number(String(rawStr).replace(/\D/g, '')) || 0
  let hit = (state.orders || []).find((x: any) =>
    (rawStr && x.id === rawStr) || (targetOidNum > 0 && Number(x._orderId) === targetOidNum),
  )
  if (!hit && liveOn.on && targetOidNum > 0) {
    openingOrderDetail.value = true
    try {
      await refreshOrders().catch(() => {})
    } finally {
      openingOrderDetail.value = false
    }
    if (!t.value || !sb.value) return true
    hit = (state.orders || []).find((x: any) => Number(x._orderId) === targetOidNum)
  }
  if (hit) {
    if (t.value) {
      tmp._tdReturnState = { tid: t.value.id, tab: activeTab.value, viewingTurnId: viewingTurnId.value }
    }
    openOrderDetailModal(hit.id)
    return true
  }
  return false
}

async function onTapTurnOrderNo() {
  if (!activeTurnBill.value) return
  const ok = await openSettledOrderDetailById(activeTurnBill.value.rawOrderId)
  if (!ok) showToast('历史订单详情请前往「今日订单」页查看', true)
}

async function onTapBatchOrderNo(c: BatchCard) {
  if (!c) return
  const allVoided = c.items.length > 0 && c.items.every((i: any) => i.voided)
  if (allVoided) return
  if (sb.value && sb.value._settled && sb.value._orderId) {
    const ok = await openSettledOrderDetailById(sb.value._orderId)
    if (ok) return
  }
  if (c.payState === 'paid') {
    paidBatchDetail.value = c
  }
}

function onTapTopupOrderNo(tp: any) {
  if (!tp) return
  topupDetailCard.value = tp
}

const staffCandidates = computed<string[]>(() => ['自来客', ...(state.staffList || [])])
</script>

<template>
  <view v-if="t && sb" class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="closeTableDetail()"></view>
    <view class="relative sheet-up k63-td-sheet k63-td-tall flex flex-col overflow-hidden">
      <view class="k63-op-grabber"></view>

      <!-- 顶栏第 1 排：左上返回键 ‹（#3 避让微信胶囊） + 桌台号 + 编辑（#16） + 转台 / 拼台 / 并台 -->
      <view class="k63-td-head">
        <view class="k63-td-top">
          <view class="k63-td-id-group">
            <view class="k63-op-back" data-qa="td-back" @click="closeTableDetail()">‹</view>
            <text class="k63-td-id font-display">{{ t.id }}</text>
            <view class="k63-td-edit-btn" data-qa="td-edit-open" @click="openEditTableSheet(t.id)">编辑</view>
          </view>
          <view class="k63-td-top-acts">
            <view class="k63-td-top-btn" data-qa="td-move" @click="openTargetTablePicker('transfer')">转台</view>
            <view class="k63-td-top-btn" data-qa="td-split" @click="addSubBill()">拼台</view>
            <view class="k63-td-top-btn" data-qa="td-merge" @click="openTargetTablePicker('merge')">并台</view>
            <view v-if="!t.isSubCard" class="k63-td-top-btn" data-qa="td-reopen" @click="openReopenTableModal(t.id)">复台</view>
          </view>
        </view>

        <!-- 顶部 3 分类（黑曜石极简光丝卡）：消费(红丝) / 充值(金丝) / 赠送(极光发光丝)；0.9.4 #2 翻台# 同样保留三栏 -->
        <view class="k63-td-seg" data-qa="td-turn-seg">
          <view class="k63-td-seg-i" :class="tabCls(0)" data-qa="td-tab-consume" @click="activeTab = 0">
            <view class="k63-td-wire k63-td-wire-red"></view>
            <view class="k63-td-seg-krow">
              <view class="k63-td-sdot k63-td-sdot-r"></view>
              <text>消费</text>
            </view>
            <text class="k63-td-seg-v font-mono-num">{{ hideOrderAmt ? '--' : fmtTabYuan(activeTurnBill ? activeTurnBill.total : consumeTotal) }}</text>
          </view>
          <view class="k63-td-seg-i" :class="tabCls(1)" data-qa="td-tab-topup" @click="activeTab = 1">
            <view class="k63-td-wire k63-td-wire-gold"></view>
            <view class="k63-td-seg-krow">
              <view class="k63-td-sdot k63-td-sdot-g"></view>
              <text>充值</text>
            </view>
            <text class="k63-td-seg-v font-mono-num">{{ hideTopupAmt ? '--' : (activeTurnBill ? (turnExtra.loading ? '…' : fmtTabYuan(turnTopupTotal)) : fmtTabYuan(topupTotal)) }}</text>
          </view>
          <view class="k63-td-seg-i" :class="tabCls(2)" data-qa="td-tab-gift" @click="activeTab = 2">
            <view class="k63-td-wire k63-td-wire-glow"></view>
            <view class="k63-td-seg-krow">
              <view class="k63-td-sdot k63-td-sdot-p"></view>
              <text>赠送</text>
            </view>
            <text class="k63-td-seg-v font-mono-num">{{ hideGiftAmt ? '--' : (activeTurnBill ? (turnExtra.loading ? '…' : fmtTabYuan(turnGiftTotal)) : fmtTabYuan(giftTotal)) }}</text>
          </view>
        </view>

        <!-- 0.9.0 P0-1 整单待审批提醒条（含赠送点单超额等无具体明细行的审批单，一键直达管理审批中心） -->
        <view v-if="hasPendingAudit" class="mt-2 px-3 py-2 rounded-xl bg-[#C4253D]/15 border border-[#C4253D]/40 flex items-center justify-between gap-2" data-qa="td-pending-banner">
          <text class="text-[11px] text-[#F4F6FA] truncate">本桌有待审批事项，处理完成后可结账</text>
          <text class="text-[11px] font-semibold text-[#F07D92] shrink-0" data-qa="td-go-approvals" @click="openApprovalsFromTable()">去审批 ›</text>
        </view>

        <!-- 翻台/拼台切换 + 低消/熟客合并成单行，干净零杂噪 -->
        <view v-if="hasMultiBills" class="k63-td-turn-row">
          <view class="k63-td-bills-bar no-scrollbar">
            <view
              v-for="(s, idx) in t.subBills"
              :key="'sb-' + idx"
              class="k63-td-bill-chip font-mono-num"
              :class="!viewingTurnId && state.activeSubBillIdx === idx ? 'k63-td-bill-on' : ''"
              :data-qa="'td-bill-live-' + idx"
              @click="switchToSubBill(idx)"
            >
              <text>{{ t.subBills.length > 1 ? s.label : '本轮' }}</text>
              <text class="k63-td-bill-amt">{{ hideOrderAmt ? '--' : fmtTabYuan(t.subBills.length > 1 ? subBillTotalAmt(s) : spend) }}</text>
            </view>
            <view
              v-for="(tb, tidx) in visibleTurnedBills"
              :key="tb.id"
              class="k63-td-bill-chip k63-td-bill-turn font-mono-num"
              :class="viewingTurnId === tb.id ? 'k63-td-bill-on' : ''"
              :data-qa="'td-bill-turn-' + tidx"
              @click="switchToTurnBill(tb.id); turnMoreOpen = false"
            >
              <text>翻台#{{ turnedBills.length - tidx }}</text>
              <text class="k63-td-bill-amt">{{ hideOrderAmt ? '--' : fmtTabYuan(tb.total) }}</text>
            </view>
            <view
              v-if="extraTurnedBills.length > 0"
              class="k63-td-bill-chip k63-td-bill-turn font-mono-num"
              :class="turnMoreOpen || activeExtraTurnIdx >= 0 ? 'k63-td-bill-on' : ''"
              data-qa="td-bill-turn-more"
              @click="turnMoreOpen = !turnMoreOpen"
            >
              <text>{{ activeExtraTurnIdx >= 0 ? '翻台#' + (turnedBills.length - 4 - activeExtraTurnIdx) : '更多(' + extraTurnedBills.length + ')' }} {{ turnMoreOpen ? '▴' : '▾' }}</text>
            </view>
          </view>
          <view v-if="!activeTurnBill" class="flex items-center gap-1.5 shrink-0">
            <text class="px-2 py-0.5 rounded-full btn-dark text-[10px] text-[#CFD6E6] shrink-0" data-qa="td-print-receipt" @click="openPrintReceiptModal()">打印票据</text>
            <text class="k63-td-meta font-mono-num truncate" data-qa="td-min-waive" @click="onTapMinSpend()">{{ t.vipHint ? t.vipHint.split(' · ')[0] + ' · ' : '' }}{{ t.minSpend > 0 ? (sb._minWaived ? '已免低消' : (minGap > 0 ? '低消差' + fmt(minGap) + ' · 免' : '取消低消')) : '无低消' }}</text>
          </view>
        </view>
        <view v-else-if="!activeTurnBill" class="k63-td-sub-row">
          <view class="flex items-center gap-1.5 min-w-0 flex-1">
            <text class="px-2 py-0.5 rounded-full btn-dark text-[10px] text-[#CFD6E6] shrink-0" data-qa="td-print-receipt" @click="openPrintReceiptModal()">打印票据</text>
            <text class="k63-td-meta font-mono-num truncate" data-qa="td-min-waive" @click="onTapMinSpend()">{{ t.staff || '未认领' }} · {{ t.minSpend > 0 ? (sb._minWaived ? '已免低消' : (minGap > 0 ? '低消差 ' + fmt(minGap) + ' · 免' : '取消低消')) : '无低消' }}{{ t.openedAt ? ' · ' + t.openedAt + '开' : '' }}</text>
          </view>
          <text v-if="t.vipHint" class="k63-td-vip-inline truncate" @click="liveOn.on && openCustomerNote(t.id)">{{ t.vipHint.split(' · ')[0] }}</text>
        </view>
        <!-- 0.9.11 #7 多于 4 条翻台历史时点开展开选择列表（置于 v-if/v-else-if 链外防打断配对） -->
        <view v-if="hasMultiBills && turnMoreOpen && extraTurnedBills.length > 0" class="mt-1.5 p-2 rounded-xl bg-white/[0.04] border border-white/[0.08] space-y-1.5" data-qa="td-turn-more-panel">
          <view class="flex items-center justify-between text-[10.5px] text-[#8E93A4]">
            <text>更早清台记录（共 {{ extraTurnedBills.length }} 条）</text>
            <text class="text-[#CFD6E6]" @click="turnMoreOpen = false">收起</text>
          </view>
          <view class="flex flex-wrap gap-1.5">
            <view
              v-for="(tb, eidx) in extraTurnedBills"
              :key="tb.id"
              class="k63-td-bill-chip k63-td-bill-turn font-mono-num"
              :class="viewingTurnId === tb.id ? 'k63-td-bill-on' : ''"
              :data-qa="'td-bill-turn-extra-' + eidx"
              @click="switchToTurnBill(tb.id); turnMoreOpen = false"
            >
              <text>翻台#{{ turnedBills.length - 4 - eidx }}</text>
              <text class="k63-td-bill-amt">{{ hideOrderAmt ? '--' : fmtTabYuan(tb.total) }}</text>
            </view>
          </view>
        </view>
        <view v-if="!activeTurnBill && t.remark" class="k63-td-remark truncate">备注：{{ t.remark }}</view>

        <view v-if="!activeTurnBill && hasOverpaidFlag" class="mt-2 p-2.5 rounded-xl card-crimson flex items-center justify-between text-xs" data-qa="td-overpaid-bar">
          <text class="text-[#F3F4F8] font-mono-num">退品待退款 {{ hideOrderAmt ? '--' : fmt(overpaidAmt) }} · 请手动原路退回</text>
          <view class="as-btn px-3 py-1 rounded-full btn-vapor text-[11px] text-center shrink-0" data-qa="td-goto-refund" @click="openManualRefundModal(t.id)">去退款</view>
        </view>

        <view v-if="!activeTurnBill && minBlocksRefund" class="mt-2 p-2.5 rounded-xl card-crimson flex items-center justify-between gap-2 text-xs" data-qa="td-min-blocks-refund">
          <text class="text-[#F3F4F8] text-[11px]">商品已全退，低消占用了已付实收 · 请先免低消再原路退款</text>
          <view class="as-btn px-3 py-1 rounded-full btn-vapor text-[11px] text-center shrink-0" @click="startCheckout()">去免低消</view>
        </view>

        <view v-if="!activeTurnBill && t.status === 'claim'" class="mt-2 p-2.5 rounded-xl card-crimson flex items-center justify-between text-xs">
          <text class="text-[#F3F4F8]">空台客人自助扫码下单 · 待绑定负责人</text>
          <view class="as-btn px-3 py-1 rounded-full btn-vapor text-[11px] text-center" @click="claimTableResponsibility(t.id)">认领本桌</view>
        </view>
      </view>

      <!-- 中段：拉长订单展示区 -->
      <scroll-view scroll-y enhanced :show-scrollbar="false" class="k63-td-scroll-tall no-scrollbar">
        <view class="k63-td-batches">
          <!-- 若正在查看今晚已翻台结清的历史账单（0.9.5 #1 保留消费/充值/赠送三栏 + 显示营销与开台到清台间全部订单批次） -->
          <template v-if="activeTurnBill">
            <view class="k63-td-turn-tip">本轮已结清（仅查看记录，改收款或整单退款请前往「订单」页处理）</view>
            <view class="px-3 py-2 rounded-xl bg-white/[0.04] border border-white/[0.08] flex items-center justify-between gap-2 text-[11px] font-mono-num" data-qa="td-turn-staff">
              <text class="text-[#9DA4B8] truncate">开台营销 <text class="text-[#F4F6FA] font-medium">{{ turnStaff || '自来客' }}</text></text>
              <text class="text-[#CFD6E6] shrink-0">{{ activeTurnBill.pay }} {{ hideOrderAmt ? '--' : fmtMoney2(activeTurnBill.total) }}</text>
            </view>
            <template v-if="activeTab === 0">
              <template v-if="turnBatches.length">
                <view v-for="(tb, bi) in turnBatches" :key="'tb-' + bi" class="k63-td-bcard" :data-qa="'td-turn-batch-' + bi">
                  <view class="k63-td-bar k63-td-bar-silver"></view>
                  <view class="k63-td-bhead">
                    <text class="k63-td-btime font-mono-num">{{ tb.time || activeTurnBill.time }}{{ tb.batchNo ? ' · 第' + tb.batchNo + '轮' : '' }}</text>
                    <text class="k63-td-bono font-mono-num underline text-[#CFD6E6]" data-qa="td-turn-ono-tap" @click.stop="onTapTurnOrderNo()">单号 {{ tb.orderNo5 || activeTurnBill.orderNo5 }} ›</text>
                  </view>
                  <view class="k63-td-bbody">
                    <view v-for="(ln, li) in tb.items" :key="li" class="k63-td-bitem" :class="ln.voided ? 'opacity-50' : ''">
                      <view class="k63-td-bitem-row k63-td-bitem-nochk">
                        <view class="k63-td-bname-wrap">
                          <text class="k63-td-bname" :class="ln.voided ? 'k63-bname-void' : ''">{{ ln.name }}</text>
                          <text v-if="ln.voided" class="k63-tag-void">退</text>
                          <text v-else-if="ln.gifted" class="k63-td-mini-tag" :style="ln.memberCoupon ? 'color:#D7C2FF;border-color:rgba(215,194,255,0.36);background:rgba(215,194,255,0.12);' : ''">{{ ln.openGift ? '例送' : ln.memberCoupon ? '券' : '赠' }}</text>
                        </view>
                        <text class="k63-td-bunit font-mono-num" :class="ln.voided ? 'k63-bname-void' : ''">{{ unitQtyText(ln) }}</text>
                        <text class="k63-td-bprice font-mono-num" :class="ln.gifted || ln.voided ? 'k63-td-bprice-zero' : ''">{{ hideOrderAmt ? '--' : (ln.gifted ? '¥0.00' : fmtMoney2(ln.amount != null ? ln.amount : (Number(ln.price) || 0) * (Number(ln.qty) || 1))) }}</text>
                      </view>
                      <view v-if="comboDetailText(ln)" class="text-[10px] text-[#9DA4B8] mt-0.5" style="padding-left:4px;white-space:normal;word-break:break-all;line-height:1.4;" data-qa="td-turn-item-combo">
                        含：{{ comboDetailText(ln) }}
                      </view>
                      <view v-if="ln.isGroupPkg && ln.couponCodes && ln.couponCodes.length" class="text-[10px] text-[#9DA4B8] font-mono-num mt-0.5" style="padding-left:4px;" data-qa="td-turn-item-coupons">
                        已验券{{ ln.couponCount ? ' ' + ln.couponCount + '/' + (ln.qty || 1) : '' }} · 券码 {{ ln.couponCodes.join(' / ') }}
                      </view>
                    </view>
                  </view>
                  <view class="k63-td-bfoot">
                    <text class="k63-td-staff-tap">下单人 <text class="k63-td-comm-who">{{ tb.orderedBy || tb.staff || '—' }}</text></text>
                    <view class="k63-td-bsum font-mono-num">
                      <text class="k63-td-chtag">本轮 {{ tb.items.length }} 项</text>
                    </view>
                  </view>
                </view>
              </template>
              <view v-else class="k63-td-bcard">
                <view class="k63-td-bar k63-td-bar-silver"></view>
                <view class="k63-td-bhead">
                  <text class="k63-td-btime font-mono-num">{{ activeTurnBill.time }}</text>
                  <text class="k63-td-bono font-mono-num underline text-[#CFD6E6]" data-qa="td-turn-ono-tap2" @click.stop="onTapTurnOrderNo()">单号 {{ activeTurnBill.orderNo5 }} ›</text>
                </view>
                <view class="k63-td-bbody">
                  <view v-for="(ln, li) in activeTurnBill.lines" :key="li" class="k63-td-bitem">
                    <view class="k63-td-bitem-row k63-td-bitem-nochk">
                      <view class="k63-td-bname-wrap">
                        <text class="k63-td-bname">{{ ln.name }}</text>
                      </view>
                      <text class="k63-td-bunit font-mono-num">{{ unitQtyText(ln) }}</text>
                      <text class="k63-td-bprice font-mono-num">{{ hideOrderAmt ? '--' : fmtMoney2((Number(ln.price) || 0) * (Number(ln.qty) || 1)) }}</text>
                    </view>
                  </view>
                </view>
                <view class="k63-td-bfoot">
                  <text class="k63-td-staff-tap">下单人 <text class="k63-td-comm-who">{{ activeTurnBill.orderedBy || turnStaff || '—' }}</text></text>
                  <view class="k63-td-bsum font-mono-num">
                    <view class="k63-td-chdot k63-td-ch-wx"></view>
                    <text class="k63-td-chtag">{{ activeTurnBill.pay }}</text>
                    <text class="k63-td-chamt">{{ hideOrderAmt ? '--' : fmtMoney2(activeTurnBill.total) }}</text>
                  </view>
                </view>
              </view>
            </template>

            <template v-else-if="activeTab === 1">
              <view v-if="turnExtra.loading" class="py-12 text-center text-xs text-[#525668]">正在加载充值记录…</view>
              <template v-else-if="turnTopups.length">
                <view v-for="(tp, ti) in turnTopups" :key="'ttp' + ti" class="k63-td-bcard" :class="tp.undone ? 'opacity-50' : ''">
                  <view class="k63-td-bar" :class="tp.undone ? 'k63-td-bar-silver' : 'k63-td-bar-gold'"></view>
                  <view class="k63-td-bhead">
                    <text class="k63-td-btime font-mono-num">{{ tp.time || activeTurnBill.time }}</text>
                    <text v-if="tp.undone" class="k63-tag-void">已撤销</text>
                  </view>
                  <view class="k63-td-bbody">
                    <view class="k63-td-bitem">
                      <view class="k63-td-bitem-row k63-td-bitem-nochk">
                        <view class="k63-td-bname-wrap">
                          <text class="k63-td-bname" :class="tp.undone ? 'k63-bname-void' : ''">{{ tp.who || '会员充值' }}</text>
                        </view>
                        <text class="k63-td-bunit font-mono-num" :class="tp.undone ? 'k63-bname-void' : ''">{{ tp.gift ? (hideTopupAmt ? '含赠' : ('送 ' + fmt(tp.gift))) : '1笔' }}</text>
                        <text class="k63-td-bprice font-mono-num" :class="tp.undone ? 'k63-bname-void' : ''">{{ hideTopupAmt ? '--' : fmtMoney2(tp.amount) }}</text>
                      </view>
                    </view>
                  </view>
                  <view class="k63-td-bfoot">
                    <text class="k63-td-staff-tap">经手 <text class="k63-td-comm-who">{{ tp.staff || activeTurnBill.staff || '自来客' }}</text></text>
                    <view class="k63-td-bsum font-mono-num">
                      <text class="k63-td-chtag">{{ tp.undone ? '已撤销' : (tp.pay || '已付') }}</text>
                      <text class="k63-td-chamt" :class="tp.undone ? 'k63-bname-void' : ''">{{ hideTopupAmt ? '--' : fmtMoney2(tp.amount) }}</text>
                    </view>
                  </view>
                </view>
              </template>
              <view v-else class="py-12 text-center text-xs text-[#525668]">本轮翻台暂无充值记录</view>
            </template>

            <template v-else>
              <view v-if="turnExtra.loading" class="py-12 text-center text-xs text-[#525668]">正在加载赠送记录…</view>
              <template v-else-if="turnGifts.length">
                <view class="k63-td-bcard">
                  <view class="k63-td-bar k63-td-bar-gift"></view>
                  <view class="k63-td-bhead">
                    <text class="k63-td-btime font-mono-num">{{ activeTurnBill.time }}</text>
                    <text class="k63-td-bono font-mono-num">单号 {{ activeTurnBill.orderNo5 }}</text>
                  </view>
                  <view class="k63-td-bbody">
                    <view v-for="(gf, gi) in turnGifts" :key="'tgf' + gi" class="k63-td-bitem" :class="gf.voided ? 'opacity-50' : ''">
                      <view class="k63-td-bitem-row k63-td-bitem-nochk">
                        <view class="k63-td-bname-wrap">
                          <text class="k63-td-bname" :class="gf.voided ? 'k63-bname-void' : 'k63-td-bname-dim'">{{ gf.name }}</text>
                          <text v-if="gf.voided" class="k63-tag-void">{{ gf._couponMergedCount > 1 ? '退×' + gf._couponMergedCount : '退' }}</text>
                          <text v-else class="k63-td-mini-tag" :style="gf.memberCoupon ? 'color:#D7C2FF;border-color:rgba(215,194,255,0.36);background:rgba(215,194,255,0.12);' : ''">{{ gf.openGift ? '例送' : gf.memberCoupon ? (gf._couponMergedCount > 1 ? '券×' + gf._couponMergedCount : '券') : '赠' }}</text>
                        </view>
                        <text class="k63-td-bunit font-mono-num" :class="gf.voided ? 'k63-bname-void' : ''">{{ unitQtyText(gf) }}</text>
                        <text class="k63-td-bprice k63-td-bprice-zero font-mono-num" :class="gf.voided ? 'k63-bname-void' : ''">{{ (hideGiftAmt || turnExtra.giftMasked) ? '原价 --' : (gf.amount != null ? '原价 ' + fmt(gf.amount) : '¥0.00') }}</text>
                      </view>
                      <view v-if="comboDetailText(gf)" class="text-[10px] text-[#9DA4B8] mt-0.5" style="padding-left:4px;white-space:normal;word-break:break-all;line-height:1.4;">
                        含：{{ comboDetailText(gf) }}
                      </view>
                    </view>
                  </view>
                  <view class="k63-td-bfoot">
                    <text class="k63-td-staff-tap">下单人 <text class="k63-td-comm-who">{{ turnGiftOrderedBy }}</text></text>
                    <view class="k63-td-bsum font-mono-num">
                      <text class="k63-td-chtag">原价合计 {{ (hideGiftAmt || turnExtra.giftMasked) ? '--' : fmtMoney2(turnGiftTotal) }}</text>
                    </view>
                  </view>
                </view>
              </template>
              <view v-else class="py-12 text-center text-xs text-[#525668]">本轮翻台暂无赠送记录</view>
            </template>
          </template>

          <!-- 分类 0：消费（清晰区分：已付订单 / 后结订单 / 未结订单 + 下方取酒与存酒） -->
          <template v-else-if="activeTab === 0">
            <template v-if="consumeBatches.length">
              <view v-for="c in consumeBatches" :key="c.id" class="k63-td-bcard" :class="c.cardCls" :style="c.isOrangeUnpaid ? 'border-color:rgba(245,168,85,0.34);' : ''">
                <view class="k63-td-bar" :class="c.barCls" :style="c.isOrangeUnpaid ? 'background:#F5A855;' : ''"></view>
                <view class="k63-td-bhead">
                  <view class="flex items-center gap-1.5 min-w-0">
                    <text class="k63-td-btime font-mono-num">{{ c.time }}</text>
                    <text v-if="c.prepayRemainText" class="text-[9.5px] font-mono-num truncate" style="color:#F5A855;" data-qa="td-prepay-remain">{{ c.prepayRemainText }}</text>
                  </view>
                  <view class="flex items-center gap-1.5 shrink-0">
                    <text v-if="c.isPrepayPending" class="px-2 py-0.5 rounded-full text-[10px] font-medium" style="background:rgba(245,168,85,0.14);color:#F5A855;border:0.5px solid rgba(245,168,85,0.4);" data-qa="td-batch-cancel" @click.stop="onCancelPrepayBatch(c)">取消订单</text>
                    <text v-if="c.canTransfer" class="px-2 py-0.5 rounded-full text-[10px] font-medium bg-white/[0.08] text-[#E5E8F0] border border-white/[0.14]" data-qa="td-batch-transfer" @click.stop="onTransferBatch(c)">转单</text>
                    <text v-if="c.mergedFrom" class="k63-d1-stamp" data-qa="td-merged-badge">并</text>
                    <text
                      v-if="c.payState === 'paid' && c.payLabel !== '已退品'"
                      class="k63-td-bono font-mono-num underline text-[#CFD6E6]"
                      data-qa="td-paid-ono-tap"
                      @click.stop="onTapBatchOrderNo(c)"
                    >单号 {{ c.orderNo5 }} ›</text>
                    <text v-else class="k63-td-bono font-mono-num">单号 {{ c.orderNo5 }}</text>
                  </view>
                </view>
                <view class="k63-td-bbody">
                  <view
                    v-for="it in c.items"
                    :key="it.uid"
                    class="k63-td-bitem"
                    :class="state.highlightedItemUid === it.uid ? 'k63-td-bitem-hi' : ''"
                    @click="toggleCheck(it)"
                  >
                    <view class="k63-td-bitem-row">
                      <view class="k63-td-chk" :class="it.voided ? 'opacity-50' : isChecked(it.uid) ? 'k63-td-chk-on' : ''">{{ it.voided ? '×' : isChecked(it.uid) ? '✓' : '' }}</view>
                      <view class="k63-td-bname-wrap">
                        <text class="k63-td-bname" :class="it.voided ? 'k63-bname-void' : ''">{{ it.name }}</text>
                        <text v-if="it.pendingVoid" class="k63-tag-audit" data-qa="td-item-audit-tag">{{ it.pendingReqType === 2 ? '换审' : it.pendingReqType === 3 ? '赠审' : '审' }}</text>
                        <text v-if="it.swapDiffPending" class="k63-tag-audit" data-qa="td-item-swap-diff-tag">待补差</text>
                        <text v-if="it.voided" class="k63-tag-void" data-qa="td-item-void-tag">{{ (c.isPrepayPending || it._isUnprintedVoid) ? '取消' : '退' }}</text>
                        <text v-if="it.isGroupPkg" class="k63-td-mini-tag k63-td-mini-grp">团购</text>
                        <text v-if="c.isPostpay && itemPaidBadge(it)" class="k63-td-mini-tag" style="color:#CFD6E6;border-color:rgba(207,214,230,0.3);background:rgba(207,214,230,0.08);" data-qa="td-item-paid-tag">{{ itemPaidBadge(it) }}</text>
                        <text v-if="it.isCrossGift" class="k63-td-mini-tag k63-td-mini-red">邻桌赠</text>
                      </view>
                      <text class="k63-td-bunit font-mono-num">{{ unitQtyText(it) }}</text>
                      <text class="k63-td-bprice font-mono-num" :class="it.gifted || it.voided ? 'k63-td-bprice-zero' : ''">{{ hideOrderAmt ? '--' : (it.gifted || it.voided ? '¥0.00' : fmtMoney2(it.price * it.qty)) }}</text>
                    </view>
                    <!-- 1.0.9 #11：点单做法完整换行展示在商品下方，绝不裁切 -->
                    <view v-if="it.recipeText" class="text-[10.5px] text-[#9DA4B8] mt-0.5" style="padding-left:24px;white-space:normal;word-break:break-all;line-height:1.4;" data-qa="td-item-recipe-text">
                      做法：{{ it.recipeText }}
                    </view>
                    <!-- 1.0.13 #5：套餐 / 团购内含子项明细完整展示 -->
                    <view v-if="comboDetailText(it)" class="text-[10.5px] text-[#9DA4B8] mt-0.5" style="padding-left:24px;white-space:normal;word-break:break-all;line-height:1.4;" data-qa="td-item-combo-detail">
                      含：{{ comboDetailText(it) }}
                    </view>
                    <!-- 0.9.11 Bug#6 团购已核销与券码直接展示在对应商品下方 -->
                    <view v-if="it.isGroupPkg && it._couponCodes && it._couponCodes.length" class="text-[10px] text-[#9DA4B8] font-mono-num mt-0.5" style="padding-left:24px;" data-qa="td-item-coupon-codes">
                      已验券{{ it._couponCount ? ' ' + it._couponCount + '/' + (it.qty || 1) : '' }} · 券码 {{ it._couponCodes.join(' / ') }}
                    </view>
                    <view v-if="it.pendingVoid" class="k63-audit-bar" @click.stop>
                      <text v-if="it.pendingReqType === 2" class="truncate">待审换品：换 {{ it.pendingSwapProductName }}{{ String(it.pendingSwapProductName || '').includes('×') ? '' : (' ×' + it.pendingSwapQty) }}{{ it.pendingSwapDiffAmount > 0 ? (hideOrderAmt ? '（补差 --）' : ('（补差 ' + fmt(it.pendingSwapDiffAmount) + '）')) : '（平价）' }}</text>
                      <text v-else-if="it.pendingReqType === 3" class="truncate">待审超额赠：{{ it.pendingVoidReason || '超额赠送申请' }}</text>
                      <text v-else class="truncate">待审退品：{{ it.pendingVoidReason || '申请退品' }}</text>
                      <view v-if="canApproveItemReq(it)" class="k63-audit-acts">
                        <view class="k63-audit-no" data-qa="td-audit-reject" @click="onInlineReview(it, false)">驳回</view>
                        <view class="k63-audit-ok" data-qa="td-audit-approve" @click="onInlineReview(it, true)">{{ it.pendingReqType === 2 ? '同意换品' : it.pendingReqType === 3 ? '同意赠送' : '通过退品' }}</view>
                      </view>
                      <text v-else class="shrink-0">待管理员审批</text>
                    </view>
                    <view v-if="isPrimarySwapDiffItem(c, it)" class="k63-audit-bar" data-qa="td-swap-diff-bar" @click.stop>
                      <text class="truncate">换品待补差 {{ hideOrderAmt ? '--' : fmt(c.swapDiffTotal != null ? c.swapDiffTotal : c.total) }} · 付清后出吧台票</text>
                      <view class="k63-audit-acts">
                        <view v-if="canApproveVoid" class="k63-audit-no" data-qa="td-swap-cancel-btn" @click="cancelSwapDiffItem(it._id)">取消换品</view>
                        <view class="k63-audit-ok" data-qa="td-swap-pay-btn" @click="onPaySwapDiff(it)">去补差</view>
                      </view>
                    </view>
                    <view v-if="it.isCrossGift" class="k63-td-cross-bar" @click.stop>
                      <view class="k63-td-mod-btn" @click="showToast('已确认送上桌：' + it.name)">确认送达</view>
                      <view class="k63-td-mod-btn k63-td-mod-red" @click="declineCrossTableGift(it.uid)">拒收原路退</view>
                    </view>
                  </view>
                </view>
                <!-- 0.9.11 Bug#5 后结单/未结单内若已有部分商品结账，明确列出已结支付方式与已结金额 -->
                <view v-if="c.isPostpay && (c.paidAmt || 0) > 0" class="px-3.5 py-1.5 border-t border-white/[0.05] flex items-center justify-between text-[10.5px] font-mono-num" data-qa="td-batch-partial-paid">
                  <text class="text-[#9DA4B8] truncate">已结（{{ c.paidMethodSummary || '已付' }}）</text>
                  <text class="text-[#CFD6E6] shrink-0">{{ hideOrderAmt ? '--' : fmtMoney2(c.paidAmt || 0) }}</text>
                </view>
                <view class="k63-td-bfoot">
                  <view
                    v-if="canEditOrderedBy(c)"
                    class="k63-td-staff-tap"
                    :data-qa="'td-staff-pick-' + c.id"
                    @click="openOrderedByFilter(c)"
                  >
                    <text>下单人</text>
                    <text class="k63-td-comm-who">{{ c.orderedBy || '—' }}</text>
                    <text class="k63-td-staff-arr">›</text>
                  </view>
                  <text v-else class="k63-td-staff-tap">下单人 <text class="k63-td-comm-who">{{ c.selfOrder ? '客人扫码' : (c.orderedBy || '—') }}</text></text>
                  <view v-if="c.isPostpay" class="flex items-center gap-1.5 shrink-0">
                    <!-- L3 Carbon P2-3：同一批次内部分商品已按品挂账、部分未付时仍展示挂账「撤销」按钮 -->
                    <view
                      v-if="c.creditTabId && canRefundDirect() && c.payLabel !== '已退品'"
                      class="as-btn px-2 py-0.5 rounded-full text-[10px] font-medium text-[#E5687D] border border-[#C4253D]/40 bg-[#C4253D]/15 shrink-0"
                      :class="c.creditRepaid ? 'opacity-50' : ''"
                      :data-qa="'td-batch-revoke-credit-' + c.creditTabId"
                      @click.stop="openBatchRevokeCredit(c)"
                    >撤挂账</view>
                    <view
                      class="font-mono-num"
                      :class="c.payTapCls"
                      :style="c.isOrangeUnpaid ? 'border-color:rgba(245,168,85,0.42);background:rgba(245,168,85,0.12);' : ''"
                      :data-qa="'td-batch-' + c.payState"
                      @click="onPayBatch(c)"
                    >
                      <view class="k63-td-chdot" :class="c.payDotCls" :style="c.isOrangeUnpaid ? 'background:#F5A855;' : ''"></view>
                      <text :class="c.payTxtCls" :style="c.isOrangeUnpaid ? 'color:#F5A855;' : ''">{{ c.payLabel }}{{ hideOrderAmt ? ' --' : (((c.paidAmt || 0) > 0 ? ' · 未结 ' : ' ') + fmtMoney2(c.swapDiffTotal != null ? c.swapDiffTotal : (c.unpaidAmt != null ? c.unpaidAmt : c.total))) }} ›</text>
                    </view>
                  </view>
                  <view v-else class="flex items-center gap-1.5 shrink-0">
                    <!-- v1.7.0 #6：已挂账订单右下角「挂账 ¥xxx」左边直接提供「撤销」按钮 -->
                    <view
                      v-if="c.creditTabId && canRefundDirect() && c.payLabel !== '已退品'"
                      class="as-btn px-2 py-0.5 rounded-full text-[10px] font-medium text-[#E5687D] border border-[#C4253D]/40 bg-[#C4253D]/15 shrink-0"
                      :class="c.creditRepaid ? 'opacity-50' : ''"
                      :data-qa="'td-batch-revoke-credit-' + c.creditTabId"
                      @click.stop="openBatchRevokeCredit(c)"
                    >撤销</view>
                    <!-- v1.7.0 #4：在座已结账订单右下角现金/自定义做成醒目可点更改入口 -->
                    <view
                      v-if="c.hasChangeableOffline && canRefundDirect() && c.payLabel !== '已退品'"
                      class="k63-td-bsum font-mono-num px-2 py-1 rounded-full bg-white/[0.06] border border-white/[0.14]"
                      :data-qa="'td-batch-change-pay-' + c.batchId"
                      @click.stop="openBatchPayMethodDrawer(c)"
                    >
                      <view class="k63-td-chdot" :class="c.payDotCls"></view>
                      <text class="k63-td-chtag" data-qa="td-batch-paid-label">{{ c.payLabel }}</text>
                      <text class="k63-td-chamt" data-qa="td-batch-paid-amt">{{ hideOrderAmt ? '--' : fmtMoney2(c.paidAmt != null ? c.paidAmt : c.total) }}</text>
                      <text class="text-[10px] text-[#E5687D]">更改 ›</text>
                    </view>
                    <view v-else class="k63-td-bsum font-mono-num">
                      <view class="k63-td-chdot" :class="c.payDotCls"></view>
                      <text class="k63-td-chtag" data-qa="td-batch-paid-label">{{ c.payLabel }}</text>
                      <text class="k63-td-chamt" data-qa="td-batch-paid-amt">{{ hideOrderAmt ? '--' : fmtMoney2(c.paidAmt != null ? c.paidAmt : c.total) }}</text>
                    </view>
                  </view>
                </view>
              </view>
            </template>
            <view v-if="!consumeBatches.length && !takenWines.length && !storedWines.length" class="py-12 text-center space-y-2.5">
              <view class="text-xs text-[#525668]">本桌暂无消费记录</view>
              <view v-if="t.subBills.length > 1" class="flex justify-center">
                <view class="as-btn px-3.5 py-1.5 rounded-full btn-dark text-[11px] text-[#E06478] text-center" @click="removeEmptySubBill(state.activeSubBillIdx)">取消拼台</view>
              </view>
            </view>

            <!-- 取酒记录：直接排在订单下方，带醒目琥珀金「取酒」标注 -->
            <view v-if="takenWines.length" class="k63-td-wcard k63-td-wcard-take" data-qa="td-inline-taken">
              <view class="k63-td-bar k63-td-bar-post"></view>
              <view class="k63-td-whead">
                <view class="k63-td-wbadge k63-td-wbadge-take">取酒</view>
                <text class="k63-td-wtime font-mono-num">{{ t.openedAt ? openedMdPrefix() + ' ' + t.openedAt + ':00' : '本场' }} · 共 {{ takenWines.length }} 支</text>
              </view>
              <view class="k63-td-bbody">
                <view v-for="it in takenWines" :key="it.uid" class="k63-td-bitem" :data-qa="'td-taken-wine-' + it.uid" @click="toggleCheck(it)">
                  <view class="k63-td-bitem-row">
                    <view class="k63-td-chk" :class="isChecked(it.uid) ? 'k63-td-chk-on' : ''">{{ isChecked(it.uid) ? '✓' : '' }}</view>
                    <view class="k63-td-bname-wrap">
                      <text class="k63-td-wtake-pill">取</text>
                      <text class="k63-td-bname">{{ cleanTakeName(it.name) }}</text>
                    </view>
                    <text class="k63-td-bunit font-mono-num">{{ unitQtyText(it) }}</text>
                    <text class="k63-td-bprice k63-td-bprice-zero font-mono-num">¥0.00</text>
                  </view>
                </view>
              </view>
            </view>

            <!-- 存酒记录：直接排在订单下方，带醒目铂金「存酒」标注 -->
            <view v-if="storedWines.length" class="k63-td-wcard k63-td-wcard-store" data-qa="td-inline-stored">
              <view class="k63-td-bar k63-td-bar-silver"></view>
              <view class="k63-td-whead">
                <view class="k63-td-wbadge k63-td-wbadge-store">存酒</view>
                <text class="k63-td-wtime font-mono-num">本桌客人柜内 · 共 {{ storedWines.length }} 支</text>
              </view>
              <view class="k63-td-bbody">
                <view v-for="(l, li) in storedWines" :key="l._id || l.slot || li" class="k63-td-bitem">
                  <view class="k63-td-bitem-row k63-td-bitem-nochk">
                    <view class="k63-td-bname-wrap">
                      <text class="k63-td-wstore-pill">存</text>
                      <text class="k63-td-bname">{{ l.wine }}</text>
                      <text class="k63-op-wine-qty font-mono-num">{{ formatRemainBottle(l.remain) }}</text>
                    </view>
                    <view class="k63-td-mod-btn" @click="openLockerCardModal(l.slot)">去取酒</view>
                  </view>
                </view>
              </view>
            </view>
          </template>

          <!-- 分类 1：充值（1.5.0 #6a-d：恢复安全受控撤销 + 转单 + 下单人/业绩归属可改） -->
          <template v-else-if="activeTab === 1">
            <template v-if="topupOrders.length">
              <view v-for="tp in topupOrders" :key="tp.id" class="k63-td-bcard" :class="tp.undone ? 'opacity-50' : ''" :data-qa="'td-topup-card-' + (tp._id || tp.id)">
                <view class="k63-td-bar" :class="tp.undone ? 'k63-td-bar-silver' : 'k63-td-bar-gold'"></view>
                <view class="k63-td-bhead">
                  <text class="k63-td-btime font-mono-num">{{ tp.time }}</text>
                  <view class="flex items-center gap-1.5 shrink-0">
                    <text v-if="tp.undone" class="k63-tag-void" data-qa="td-topup-undone-tag">已撤销</text>
                    <text v-else-if="tp.undoStatus === 1" class="k63-tag-audit" data-qa="td-topup-undoing-tag">退款中</text>
                    <text
                      v-if="!tp.undone && tp.undoStatus !== 1 && canTransferTopup"
                      class="px-2 py-0.5 rounded-full text-[10px] font-medium bg-white/[0.08] text-[#E5E8F0] border border-white/[0.14]"
                      :class="!isTopupMutable(tp) ? 'opacity-50' : ''"
                      data-qa="td-topup-transfer"
                      @click.stop="onTransferTopup(tp)"
                    >转单</text>
                    <text
                      v-if="!tp.undone && canUndoTopup"
                      class="px-2 py-0.5 rounded-full text-[10px] font-medium text-[#E5687D] border border-[#C4253D]/40 bg-[#C4253D]/15"
                      :class="(tp.undoStatus !== 1 && !isTopupMutable(tp)) ? 'opacity-50' : ''"
                      data-qa="td-topup-undo"
                      @click.stop="onPromptUndoTopup(tp)"
                    >{{ tp.undoStatus === 1 ? '续退' : '撤销' }}</text>
                    <text class="k63-td-bono font-mono-num underline text-[#CFD6E6]" data-qa="td-topup-ono-tap" @click.stop="onTapTopupOrderNo(tp)">单号 {{ tp.orderNo5 }} ›</text>
                  </view>
                </view>
                <view v-if="!tp.undone && !isTopupMutable(tp)" class="px-3.5 pt-1.5 text-[10px] text-[#8E95A8] font-mono-num" data-qa="td-topup-immutable-reason">
                  {{ topupImmutableReason(tp) }}
                </view>
                <view class="k63-td-bbody">
                  <view class="k63-td-bitem">
                    <view class="k63-td-bitem-row k63-td-bitem-nochk">
                      <view class="k63-td-bname-wrap">
                        <text class="k63-td-bname" :class="tp.undone ? 'k63-bname-void' : ''">{{ hideTopupAmt || tp.amountMasked ? '会员储值充值' : tp.title }}</text>
                      </view>
                      <text class="k63-td-bunit font-mono-num" :class="tp.undone ? 'k63-bname-void' : ''">1笔</text>
                      <text class="k63-td-bprice font-mono-num" :class="tp.undone ? 'k63-bname-void' : ''">{{ hideTopupAmt ? '--' : fmtMoney2(tp.amount) }}</text>
                    </view>
                  </view>
                </view>
                <!-- 1.5.0 #6c/#6d + UX-1：左下角「下单人 ›」+ 右侧「业绩归属 ›」，不可操作时置灰并点按提示原因 -->
                <view class="k63-td-bfoot" style="padding-bottom:4px;">
                  <text
                    v-if="!tp.undone && tp.undoStatus !== 1 && canEditTopupOperator"
                    class="k63-td-staff-tap"
                    :class="!isTopupMutable(tp) ? 'opacity-50' : ''"
                    data-qa="td-topup-operator-tap"
                    @click.stop="openTopupStaffPicker(tp, 'operator')"
                  >下单人 <text class="k63-td-comm-who" :class="isTopupMutable(tp) ? 'underline' : ''">{{ tp.operatorName || tp.staff || '—' }}</text>{{ isTopupMutable(tp) ? ' ›' : '' }}</text>
                  <text v-else class="k63-td-staff-tap">下单人 <text class="k63-td-comm-who">{{ tp.operatorName || tp.staff || '—' }}</text></text>
                  <text
                    v-if="!tp.undone && tp.undoStatus !== 1 && canEditTopupStaff"
                    class="k63-td-staff-tap"
                    :class="!isTopupMutable(tp) ? 'opacity-50' : ''"
                    data-qa="td-topup-staff-tap"
                    @click.stop="openTopupStaffPicker(tp, 'staff')"
                  >业绩归属 <text class="k63-td-comm-who" :class="isTopupMutable(tp) ? 'underline' : ''">{{ tp.staff || '—' }}</text>{{ isTopupMutable(tp) ? ' ›' : '' }}</text>
                  <text v-else class="k63-td-staff-tap">业绩归属 <text class="k63-td-comm-who">{{ tp.staff || '—' }}</text></text>
                </view>
                <view class="k63-td-bfoot" style="padding-top:2px;">
                  <text class="text-[10px] text-[#7D8498] font-mono-num truncate">{{ [tp.cardName, tp.phoneTail ? '尾号' + tp.phoneTail : ''].filter(Boolean).join(' · ') || '会员卡' }}</text>
                  <view class="k63-td-bsum font-mono-num">
                    <template v-if="tp.undone">
                      <text class="text-[11px] k63-bname-void">已撤销 {{ hideTopupAmt ? '--' : fmtMoney2(tp.amount) }}</text>
                    </template>
                    <template v-else>
                      <view class="k63-td-chdot" :class="tp.payDotCls || 'k63-td-ch-wx'"></view>
                      <text class="k63-td-chtag">{{ tp.payLabel || '微信已付' }}</text>
                      <text class="k63-td-chamt">{{ hideTopupAmt ? '--' : fmtMoney2(tp.amount) }}</text>
                    </template>
                  </view>
                </view>
              </view>
            </template>
            <view v-else class="py-12 text-center text-xs text-[#525668]">本桌暂无充值记录</view>
          </template>

          <!-- 分类 2：赠送（0.9.0 #2 支持退赠品走审批，退掉后留在赠送页签灰化划杠） -->
          <template v-else>
            <template v-if="giftBatches.length">
              <view v-for="c in giftBatches" :key="c.id" class="k63-td-bcard">
                <view class="k63-td-bar" :class="c.barCls || 'k63-td-bar-gift'"></view>
                <view class="k63-td-bhead">
                  <view class="flex items-center gap-1.5 min-w-0">
                    <text class="k63-td-btime font-mono-num">{{ c.time }}</text>
                    <text v-if="(c.couponVerifyCount || 0) > 1" class="px-1.5 py-0.5 rounded-full text-[9.5px] font-mono-num" style="color:#D7C2FF;border:0.5px solid rgba(215,194,255,0.36);background:rgba(215,194,255,0.12);" data-qa="td-gift-coupon-batch-cnt">验券 ×{{ c.couponVerifyCount }}</text>
                  </view>
                  <view class="flex items-center gap-1.5 shrink-0">
                    <text v-if="c.canTransfer" class="px-2 py-0.5 rounded-full text-[10px] font-medium bg-white/[0.08] text-[#E5E8F0] border border-white/[0.14]" data-qa="td-batch-transfer" @click.stop="onTransferBatch(c)">转单</text>
                    <text v-if="c.mergedFrom" class="k63-d1-stamp" data-qa="td-merged-badge">并</text>
                    <text
                      v-if="c.payState === 'paid' && c.payLabel !== '已退品'"
                      class="k63-td-bono font-mono-num underline text-[#CFD6E6]"
                      data-qa="td-paid-ono-tap"
                      @click.stop="onTapBatchOrderNo(c)"
                    >单号 {{ c.orderNo5 }} ›</text>
                    <text v-else class="k63-td-bono font-mono-num">单号 {{ c.orderNo5 }}</text>
                  </view>
                </view>
                <view class="k63-td-bbody">
                  <view v-for="it in c.items" :key="it.uid" class="k63-td-bitem" :class="it.voided ? 'opacity-50' : ''" @click="toggleCheck(it)">
                    <view class="k63-td-bitem-row" :class="it.voided ? 'k63-td-bitem-nochk' : ''">
                      <view v-if="!it.voided" class="k63-td-chk" :class="(isChecked(it) || isPartialChecked(it)) ? 'k63-td-chk-on' : ''">{{ isChecked(it) ? '✓' : isPartialChecked(it) ? '−' : '' }}</view>
                      <view class="k63-td-bname-wrap">
                        <text class="k63-td-bname" :class="it.voided ? 'k63-bname-void' : 'k63-td-bname-dim'">{{ it.name }}</text>
                        <text v-if="it.voided" class="k63-tag-void" data-qa="td-gift-voided-tag">{{ it._couponMergedCount > 1 ? '退×' + it._couponMergedCount : '退' }}</text>
                        <text v-else-if="it.pendingVoid" class="k63-tag-audit" data-qa="td-gift-audit-tag">{{ it._couponMergedCount > 1 ? '审×' + it._couponMergedCount : '审' }}</text>
                        <text v-else class="k63-td-mini-tag" :style="it.memberCoupon ? 'color:#D7C2FF;border-color:rgba(215,194,255,0.36);background:rgba(215,194,255,0.12);' : ''" data-qa="td-gift-coupon-tag">{{ it.openGift ? '例送' : it.memberCoupon ? (it._couponMergedCount > 1 ? '券×' + it._couponMergedCount : '券') : '赠' }}</text>
                        <text
                          v-if="!it.voided && it._couponMergedCount > 1"
                          class="px-1.5 py-0.5 rounded-full text-[9px] text-[#9DA4B8] bg-white/[0.06] shrink-0"
                          data-qa="td-gift-coupon-expand"
                          @click.stop="toggleExpandCouponGroup(it._mergeKey)"
                        >{{ isCouponGroupExpanded(it._mergeKey) ? '收起' : '单张退' }}</text>
                      </view>
                      <text class="k63-td-bunit font-mono-num" :class="it.voided ? 'k63-bname-void' : ''">{{ unitQtyText(it) }}</text>
                      <text class="k63-td-bprice k63-td-bprice-zero font-mono-num" :class="it.voided ? 'k63-bname-void' : ''">¥0.00</text>
                    </view>
                    <!-- 1.1.2 P1-4：展开同批次合并券明细，支持单张勾选退券 -->
                    <view v-if="!it.voided && it._couponMergedCount > 1 && isCouponGroupExpanded(it._mergeKey)" class="mt-1.5 space-y-1" style="padding-left:24px;" data-qa="td-gift-coupon-children" @click.stop>
                      <view
                        v-for="(sub, si) in it._mergedChildren"
                        :key="sub.uid"
                        class="flex items-center justify-between gap-2 px-2 py-1.5 rounded-lg bg-white/[0.04] border border-white/[0.06]"
                        @click.stop="toggleCheck(sub)"
                      >
                        <view class="flex items-center gap-1.5 min-w-0">
                          <view class="k63-td-chk" :class="isChecked(sub.uid) ? 'k63-td-chk-on' : ''">{{ isChecked(sub.uid) ? '✓' : '' }}</view>
                          <text class="text-[10.5px] font-mono-num text-[#CFD6E6] truncate">券 #{{ si + 1 }}{{ sub.memberCouponCode ? ' · ' + sub.memberCouponCode : '' }}</text>
                        </view>
                        <text class="text-[10px] font-mono-num text-[#8E95A8] shrink-0">{{ unitQtyText(sub) }}</text>
                      </view>
                    </view>
                    <view v-if="it.recipeText" class="text-[10.5px] text-[#9DA4B8] mt-0.5" style="padding-left:24px;white-space:normal;word-break:break-all;line-height:1.4;">
                      做法：{{ it.recipeText }}
                    </view>
                    <view v-if="comboDetailText(it)" class="text-[10.5px] text-[#9DA4B8] mt-0.5" style="padding-left:24px;white-space:normal;word-break:break-all;line-height:1.4;" data-qa="td-gift-combo-detail">
                      含：{{ comboDetailText(it) }}
                    </view>
                    <!-- 赠品退品审批操作条 -->
                    <view v-if="it.pendingVoid" class="k63-audit-bar" @click.stop>
                      <text class="truncate">待审退赠：{{ it.pendingVoidReason || '申请退赠品' }}</text>
                      <view v-if="canApproveVoid" class="k63-audit-acts">
                        <view class="k63-audit-no" data-qa="td-gift-audit-reject" @click="reviewVoidItem(it, false)">驳回</view>
                        <view class="k63-audit-ok" data-qa="td-gift-audit-approve" @click="reviewVoidItem(it, true)">通过退品</view>
                      </view>
                      <text v-else class="shrink-0">待管理员审批</text>
                    </view>
                  </view>
                </view>
                <view class="k63-td-bfoot">
                  <view
                    v-if="canEditOrderedBy(c)"
                    class="k63-td-staff-tap"
                    :data-qa="'td-gift-staff-pick-' + c.id"
                    @click="openOrderedByFilter(c)"
                  >
                    <text>下单人</text>
                    <text class="k63-td-comm-who">{{ c.orderedBy || '—' }}</text>
                    <text class="k63-td-staff-arr">›</text>
                  </view>
                  <text v-else class="k63-td-staff-tap">下单人 <text class="k63-td-comm-who">{{ c.selfOrder ? '客人扫码' : (c.orderedBy || '—') }}</text></text>
                  <view class="k63-td-bsum font-mono-num">
                    <text class="k63-td-chtag">原价 {{ hideGiftAmt ? '--' : fmtMoney2(c.total) }}</text>
                  </view>
                </view>
              </view>
            </template>
            <view v-else class="py-12 text-center text-xs text-[#525668]">本桌暂无赠送记录</view>
          </template>
        </view>
      </scroll-view>

      <!-- 底部固定控制坞：看历史翻台单时仅显示返回按钮；当前在座单显示「点单 / 清台」+ 3 排操作 -->
      <view v-if="activeTurnBill" class="k63-td-dock k64-safe-b">
        <view class="as-btn k63-td-btn-finish" @click="viewingTurnId = ''">返回当前在座账单</view>
      </view>
      <view v-else class="k63-td-dock k64-safe-b">
        <!-- 第 1 排（1:1 等大）：点单 | 去退款 / 撤台 / 清台 / 联台结账 / 待支付 ¥xxx -->
        <view class="k63-td-prim">
          <view class="as-btn k63-td-btn-add" data-qa="table-detail-add" @click="startOrdering()">点单</view>
          <view
            v-if="hasOverpaidFlag"
            class="as-btn k63-td-btn-pay font-mono-num"
            data-qa="table-detail-refund"
            @click="onClearTableBtn()"
          >去退款 {{ hideOrderAmt ? '--' : fmt(overpaidAmt) }}</view>
          <view
            v-else-if="isEmptyOpened"
            class="as-btn k63-td-btn-finish"
            data-qa="table-detail-cancel"
            @click="onClearTableBtn()"
          >撤台</view>
          <view
            v-else-if="allOrdersPaid"
            class="as-btn k63-td-btn-finish"
            data-qa="table-detail-clear"
            @click="onClearTableBtn()"
          >清台</view>
          <view
            v-else-if="isLinkedZero"
            class="as-btn k63-td-btn-pay"
            data-qa="table-detail-pay"
            @click="onClearTableBtn()"
          >联台结账</view>
          <view
            v-else
            class="as-btn k63-td-btn-pay font-mono-num"
            data-qa="table-detail-pay"
            @click="onClearTableBtn()"
          >去结账 {{ hideOrderAmt ? '--' : fmt(payBtnAmt) }}</view>
        </view>
        <view v-if="forceQrPay && !allOrdersPaid && (qrSetDue > 0 || (liveOn.on && state.qrHasSetDue))" class="k63-td-qr-note" data-qa="table-detail-qr-note">不含团购 {{ hideOrderAmt ? '--' : fmt(qrSetDue) }}（交吧台验券）</view>

        <!-- 第 2 排（3 等分）：赠送 | 退品 | 换品（0.9.2 #1 赠送前置；0.9.11 #5 勾选取酒行时灰化禁用防误触） -->
        <view class="k63-td-row3">
          <view class="as-btn k63-td-act-gift" :class="hasChecked && !hasWineChecked ? 'k63-td-act-gift-on' : ''" :style="hasWineChecked ? 'opacity:0.35;' : ''" data-qa="td-gift" @click="doGiftChecked()">赠送</view>
          <view class="as-btn k63-td-act-void" :class="hasChecked && !hasWineChecked ? 'k63-td-act-void-on' : ''" :style="hasWineChecked ? 'opacity:0.35;' : ''" data-qa="td-void" @click="doVoidChecked()">退品{{ hasChecked && !hasWineChecked ? ' (' + checkedItems.length + ')' : '' }}</view>
          <view class="as-btn k63-td-act-swap" :class="hasChecked && !hasWineChecked ? 'k63-td-act-swap-on' : ''" :style="hasWineChecked ? 'opacity:0.35;' : ''" data-qa="td-swap" @click="doSwapChecked()">换品{{ hasChecked && !hasWineChecked ? ' (' + checkedItems.length + ')' : '' }}</view>
        </view>

        <!-- 第 3 排（4 键精干一排）：验券 | 充值 | 存酒 | 取酒（0.9.2 #4 团购核销改为统一验券） -->
        <view class="k63-td-row4">
          <view class="as-btn k63-td-sub-btn" data-qa="td-verify" @click="doGroupVerify()">验券</view>
          <view class="as-btn k63-td-sub-btn" data-qa="td-topup" @click="doTopup()">充值</view>
          <!-- 0.9.3 #16 勾了商品时跟「退品 / 换品」一样亮起来，带件数；没勾时照旧点进去挑可存的酒 -->
          <view class="as-btn" :class="hasChecked ? 'k63-td-act-swap k63-td-act-swap-on' : 'k63-td-sub-btn'" data-qa="td-store-wine" @click="doStoreWine()">存酒{{ hasChecked ? ' (' + checkedItems.length + ')' : '' }}</view>
          <view class="as-btn k63-td-sub-btn" data-qa="td-take-wine" @click="doTakeWine()">取酒</view>
        </view>
      </view>

      <!-- 0.9.5 #15 对接复核 P1-1：桌台行内同意已付商品退品二次确认弹窗 -->
      <view v-if="inlineRefundConfirm" class="k63-cfm-mask">
        <view class="absolute inset-0 bg-black/80" @click="inlineRefundConfirm = null"></view>
        <view class="k63-cfm-card" data-qa="td-inline-refund-confirm2">
          <view class="text-sm font-semibold text-[#F3F4F8]">再次确认同意退品</view>
          <view class="p-3 rounded-xl bg-white/[0.04] border border-white/[0.08] space-y-1 text-xs">
            <view class="text-[#F4F6FA] font-medium">{{ inlineRefundConfirm.name }} {{ unitQtyText(inlineRefundConfirm) }}</view>
            <view class="text-[#E06478] font-mono-num">涉及已付金额 {{ hideOrderAmt ? '--' : fmt((Number(inlineRefundConfirm.price) || 0) * (Number(inlineRefundConfirm.qty) || 1)) }}（按原价估，实际按折后退）</view>
            <view class="text-[10.5px] text-[#8E95A8]">原因：{{ inlineRefundConfirm.pendingVoidReason || '申请退品' }}</view>
          </view>
          <view class="text-[11px] text-[#9DA4B8]">确认同意后该已付商品将正式退品生效，请核对金额后再操作。</view>
          <view class="k63-pay-grid2">
            <view class="as-btn k63-pay-sub" @click="inlineRefundConfirm = null">再想想</view>
            <view class="as-btn k63-pay-wx" data-qa="td-inline-refund-confirm2-ok" @click="confirmInlineVoidApprove()">确认同意</view>
          </view>
        </view>
      </view>

      <!-- 1.1.3 #11（2A）：已移除撤销充值确认弹窗 -->

      <!-- 1.0.11 #5（4A）打印票据预览抽屉：可勾选指定批次订单或打印总单 -->
      <view v-if="printModalOpen" class="k63-staff-mask" data-qa="td-print-modal">
        <view class="absolute inset-0 bg-black/80" @click="printModalOpen = false"></view>
        <view class="relative z-10 w-full sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 k63-td-tall flex flex-col overflow-hidden">
          <view class="flex items-center justify-between pb-3 shrink-0">
            <view>
              <view class="text-sm font-semibold text-[#F4F6FA]">打印票据 · {{ t.id }}</view>
              <view class="text-[10.5px] text-[#8E95A8] mt-0.5">可选择打印整桌总单，或勾选指定批次订单</view>
            </view>
            <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center" @click="printModalOpen = false">✕</view>
          </view>

          <view class="grid grid-cols-2 gap-2 pb-2.5 shrink-0">
            <view class="as-btn py-2 rounded-xl text-xs text-center" :class="printAllMode ? 'btn-silver font-semibold' : 'btn-dark text-[#9DA4B8]'" data-qa="td-print-mode-all" @click="printAllMode = true; printTicketMode = 0">打印总单</view>
            <view class="as-btn py-2 rounded-xl text-xs text-center" :class="!printAllMode ? 'btn-silver font-semibold' : 'btn-dark text-[#9DA4B8]'" data-qa="td-print-mode-pick" @click="printAllMode = false">勾选订单 ({{ printPickedBatchIds.length }})</view>
          </view>

          <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="height:0;min-height:0;">
            <view class="space-y-2.5 pb-4">
              <view v-if="!printAllMode" class="space-y-1.5">
                <view v-if="!printableBatches.length" class="py-3 text-center text-[11px] text-[#7D8498]">暂无可打印订单</view>
                <view
                  v-for="b in printableBatches"
                  :key="'pb-' + b.id"
                  class="px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.08] flex items-center justify-between gap-2"
                  :style="printPickedBatchIds.includes(b.id) ? 'border-color:rgba(207,214,230,0.45);' : ''"
                  @click="togglePrintBatch(b.id)"
                >
                  <view class="flex items-center gap-2 min-w-0">
                    <text class="text-xs font-mono-num" :class="printPickedBatchIds.includes(b.id) ? 'text-[#F4F6FA]' : 'text-[#6A6E80]'">{{ printPickedBatchIds.includes(b.id) ? '☑' : '☐' }}</text>
                    <view class="min-w-0">
                      <view class="text-xs text-[#F4F6FA] font-mono-num truncate">订单 #{{ b.orderNo5 }} · {{ batchPayMethodText(b) }}</view>
                      <view class="text-[10px] text-[#8E95A8] font-mono-num truncate">{{ b.time }} · 下单 {{ b.orderedBy || '—' }} · 营销 {{ b.commStaff || '自来客' }}</view>
                    </view>
                  </view>
                  <text class="font-mono-num text-xs text-[#CFD6E6] shrink-0">{{ hideOrderAmt ? '--' : fmt(b.total) }}</text>
                </view>
              </view>

              <view class="p-3 rounded-2xl bg-[#08080C] border border-white/[0.08]">
                <view class="flex items-center justify-between mb-1.5">
                  <text class="text-[10px] text-[#8E95A8]">{{ printTicketMode === 1 ? '吧台/厨房出品单预览' : '热敏消费小票预览' }}</text>
                  <view class="flex items-center gap-1.5">
                    <view class="px-2 py-0.5 rounded-full text-[10px]" :class="printTicketMode === 0 ? 'btn-silver' : 'btn-dark text-[#8E95A8]'" data-qa="td-print-tab-receipt" @click="printTicketMode = 0">消费单</view>
                    <view class="px-2 py-0.5 rounded-full text-[10px]" :class="printTicketMode === 1 ? 'btn-silver' : 'btn-dark text-[#8E95A8]'" data-qa="td-print-tab-kitchen" @click="printTicketMode = 1">出品单</view>
                  </view>
                </view>
                <text class="font-mono-num text-[11px] text-[#E5E8F0]" style="white-space:pre-wrap;line-height:1.55;">{{ activePrintPreview }}</text>
              </view>
            </view>
          </scroll-view>

          <view class="grid grid-cols-3 gap-2 pt-2.5 border-t border-white/[0.06] shrink-0 k64-safe-b">
            <view class="as-btn py-2.5 rounded-full btn-dark text-xs text-center text-[#CFD6E6]" data-qa="td-print-copy" @click="copyReceiptPreview()">复制内容</view>
            <view class="as-btn py-2.5 rounded-full btn-silver text-xs text-center font-medium" data-qa="td-print-kitchen" @click="triggerCloudPrint(1)">打印出品单</view>
            <view class="as-btn py-2.5 rounded-full btn-vapor text-xs text-center font-medium" data-qa="td-print-cloud" @click="triggerCloudPrint(0)">打印消费单</view>
          </view>
        </view>
      </view>

      <!-- 1.0.13 #11（3A）在座已付批次只读结账详情弹窗（严格不含再付/反结账/整单退款） -->
      <view v-if="paidBatchDetail" class="k63-staff-mask" data-qa="td-paid-batch-detail">
        <view class="absolute inset-0 bg-black/80" @click="paidBatchDetail = null"></view>
        <view class="relative z-10 w-full sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 k63-td-tall flex flex-col overflow-hidden">
          <view class="flex items-start gap-2.5 pb-3 border-b border-white/[0.07] shrink-0">
            <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-sm flex items-center justify-center shrink-0 mt-0.5" data-qa="td-paid-batch-back" @click="paidBatchDetail = null">‹</view>
            <view class="min-w-0 flex-1">
              <view class="flex items-center gap-2">
                <text class="font-display text-lg font-bold text-[#F4F6FA]">{{ t.id }}</text>
                <text class="text-xs font-mono-num text-[#CFD6E6]">单号 {{ paidBatchDetail.orderNo5 }}</text>
                <text class="px-1.5 py-0.5 rounded text-[9.5px] bg-white/[0.1] text-[#CFD6E6]">{{ paidBatchDetail.isGiftBatch ? '赠送免单' : '本批已付' }}</text>
              </view>
              <view class="text-[10.5px] text-[#8E95A8] mt-1 font-mono-num">
                {{ paidBatchDetail.isGiftBatch ? '仅展示本批次赠送明细（0 元免单）' : '整单未结清 · 仅展示本批次付款明细（如需全单结账或退款请在主单操作）' }}
              </view>
            </view>
          </view>
          <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="height:0;min-height:0;">
            <view class="py-3 space-y-3">
              <view class="p-3 rounded-2xl bg-[#08080C] border border-white/[0.08] space-y-1.5 text-xs">
                <view class="flex justify-between"><text class="text-[#8E95A8]">收款方式</text><text class="text-[#F4F6FA] font-medium">{{ batchPayMethodText(paidBatchDetail) }}</text></view>
                <view v-if="paidBatchDetail.isGiftBatch" class="flex justify-between"><text class="text-[#8E95A8]">本批实付</text><text class="font-mono-num text-[#F4F6FA] font-semibold">¥0.00（原价 {{ hideGiftAmt ? '--' : fmtMoney2(paidBatchDetail.total) }}）</text></view>
                <view v-else class="flex justify-between"><text class="text-[#8E95A8]">本批金额</text><text class="font-mono-num text-[#F4F6FA] font-semibold">{{ hideOrderAmt ? '--' : fmtMoney2(paidBatchDetail.paidAmt != null ? paidBatchDetail.paidAmt : paidBatchDetail.total) }}</text></view>
                <view class="flex justify-between"><text class="text-[#8E95A8]">下单时间</text><text class="font-mono-num text-[#CFD6E6]">{{ paidBatchDetail.time }}</text></view>
                <view class="flex justify-between"><text class="text-[#8E95A8]">下单人</text><text class="text-[#CFD6E6]">{{ paidBatchDetail.orderedBy || '—' }}</text></view>
                <view class="flex justify-between"><text class="text-[#8E95A8]">归属营销</text><text class="text-[#CFD6E6]">{{ paidBatchDetail.commStaff || '自来客' }}</text></view>
                <view v-if="paidBatchDetail.couponCodes && paidBatchDetail.couponCodes.length" class="flex justify-between gap-2"><text class="text-[#8E95A8] shrink-0">已核券码</text><text class="font-mono-num text-[#CFD6E6] truncate">{{ paidBatchDetail.couponCodes.join(' / ') }}</text></view>
              </view>
              <!-- 1.5.0 #1：支付方式详情块（含各渠道净已付、会员本赠拆分、门店代金券实抵与券码；代金券严守不计实收红线） -->
              <view v-if="!paidBatchDetail.isGiftBatch && paidDetailLinesOf(paidBatchDetail).length" class="p-3 rounded-2xl bg-[#08080C] border border-white/[0.08] space-y-2 text-xs" data-qa="td-paid-batch-pay-details">
                <view class="flex items-center justify-between gap-2">
                  <text class="text-[11px] text-[#8E95A8]">支付方式详情</text>
                  <text v-if="paidBatchDetail.wholeOrderPay" class="text-[10px] text-[#9DA4B8]">随整单合付</text>
                </view>
                <view v-for="(pd, pdi) in paidDetailLinesOf(paidBatchDetail)" :key="'pbd-pd-' + pdi" class="py-1 border-b border-white/[0.05] last:border-0 space-y-1">
                  <view class="flex items-center justify-between gap-2">
                    <view class="flex items-center gap-1.5 min-w-0">
                      <text class="text-[#F4F6FA] font-medium truncate">{{ pd.label }}</text>
                      <text v-if="pd.voucher" class="px-1.5 py-0.5 rounded text-[9.5px] bg-white/[0.08] text-[#CFD6E6] shrink-0">优惠抵扣 · 不计实收</text>
                      <text v-else-if="pd.credit" class="px-1.5 py-0.5 rounded text-[9.5px] bg-[#C4253D]/20 text-[#E06478] shrink-0">{{ pd.creditRepaid ? '挂账已回' : '挂账' }}</text>
                    </view>
                    <view class="flex items-center gap-1.5 shrink-0">
                      <text class="font-mono-num font-semibold" :class="pd.voucher ? 'text-[#CFD6E6]' : 'text-[#F4F6FA]'">
                        {{ hideOrderAmt ? '--' : ((pd.voucher ? '−' : '') + fmtFen2(pd.amount)) }}
                      </text>
                      <text
                        v-if="pd.changeableOffline && canRefundDirect() && paidBatchDetail"
                        class="text-[10.5px] text-[#E5687D]"
                        @click.stop="openPayMethodFromBatchDetail()"
                      >更改 ›</text>
                    </view>
                  </view>
                  <view v-if="pd.memberCard && !hideOrderAmt" class="text-[10.5px] text-[#9DA4B8] font-mono-num">
                    本金 {{ fmtFen2(pd.memberPrincipal) }} · 赠金 {{ fmtFen2(pd.memberGift) }}
                  </view>
                  <view v-if="pd.voucher && pd.voucherNames" class="text-[10px] text-[#8E95A8]">券名：{{ pd.voucherNames }}</view>
                  <view v-if="pd.codes && pd.codes.length" class="text-[10px] text-[#9DA4B8] font-mono-num" style="white-space:normal;word-break:break-all;">
                    券码：{{ pd.codes.join(' / ') }}
                  </view>
                  <view v-if="!pd.voucher && !pd.credit && (pd.refundedAmount || 0) > 0 && !hideOrderAmt" class="text-[10px] text-[#E06478] font-mono-num">
                    原付 {{ fmtFen2(pd.paidAmount) }} · 已退 {{ fmtFen2(pd.refundedAmount) }}
                  </view>
                </view>
              </view>
              <view class="p-3 rounded-2xl bg-[#08080C] border border-white/[0.08] space-y-2 text-xs">
                <view class="text-[11px] text-[#8E95A8]">本批商品明细</view>
                <view v-for="it in paidBatchDetail.items" :key="'pbd-' + it.uid" class="py-1 border-b border-white/[0.05] last:border-0" :class="it.voided ? 'opacity-50' : ''">
                  <view class="flex items-center justify-between gap-2">
                    <text class="text-[#F4F6FA] truncate" :class="it.voided ? 'line-through' : ''">{{ it.name }} {{ unitQtyText(it) }}</text>
                    <text class="font-mono-num text-[#CFD6E6] shrink-0">{{ hideOrderAmt ? '--' : (it.gifted || it.voided ? '¥0.00' : fmtMoney2((Number(it.price) || 0) * (Number(it.qty) || 1))) }}</text>
                  </view>
                  <view v-if="it.recipeText" class="text-[10px] text-[#8E95A8] mt-0.5">做法：{{ it.recipeText }}</view>
                  <view v-if="comboDetailText(it)" class="text-[10px] text-[#9DA4B8] mt-0.5">含：{{ comboDetailText(it) }}</view>
                </view>
              </view>
            </view>
          </scroll-view>
          <view class="grid grid-cols-2 gap-2 pt-2.5 border-t border-white/[0.06] shrink-0 k64-safe-b">
            <view class="as-btn py-2.5 rounded-full btn-dark text-xs text-center text-[#CFD6E6]" @click="paidBatchDetail = null">关闭</view>
            <view class="as-btn py-2.5 rounded-full btn-silver text-xs text-center font-medium" @click="printPaidBatchNow()">打印本批票据</view>
          </view>
        </view>
      </view>

      <!-- 1.0.13 #11 充值订单只读详情 -->
      <view v-if="topupDetailCard" class="k63-cfm-mask" data-qa="td-topup-detail-modal">
        <view class="absolute inset-0 bg-black/80" @click="topupDetailCard = null"></view>
        <view class="k63-cfm-card">
          <view class="flex items-center gap-2">
            <view class="as-btn-c w-7 h-7 rounded-full btn-dark text-sm flex items-center justify-center shrink-0" data-qa="td-topup-detail-back" @click="topupDetailCard = null">‹</view>
            <text class="text-sm font-semibold text-[#F4F6FA] truncate">充值单详情 · #{{ topupDetailCard.orderNo5 }}</text>
          </view>
          <view class="p-3 rounded-xl bg-white/[0.04] border border-white/[0.08] space-y-1.5 text-xs">
            <view class="flex justify-between"><text class="text-[#8E95A8]">充值内容</text><text class="text-[#F4F6FA]">{{ hideTopupAmt || topupDetailCard.amountMasked ? '会员储值充值' : topupDetailCard.title }}</text></view>
            <view class="flex justify-between"><text class="text-[#8E95A8]">实付金额</text><text class="font-mono-num text-[#F4F6FA]">{{ hideTopupAmt ? '--' : fmtMoney2(topupDetailCard.amount) }}</text></view>
            <view class="flex justify-between"><text class="text-[#8E95A8]">收款方式</text><text class="text-[#CFD6E6]">{{ topupDetailCard.undone ? '已撤销' : (topupDetailCard.payLabel || '已付') }}</text></view>
            <view class="flex justify-between"><text class="text-[#8E95A8]">下单人</text><text class="text-[#CFD6E6]">{{ topupDetailCard.operatorName || topupDetailCard.staff || '—' }}</text></view>
            <view class="flex justify-between"><text class="text-[#8E95A8]">业绩归属</text><text class="text-[#CFD6E6]">{{ topupDetailCard.staff || '—' }}</text></view>
            <view class="flex justify-between"><text class="text-[#8E95A8]">充值时间</text><text class="font-mono-num text-[#CFD6E6]">{{ topupDetailCard.time }}</text></view>
          </view>
          <view class="as-btn w-full py-2.5 rounded-full btn-dark text-xs text-center text-[#CFD6E6]" @click="topupDetailCard = null">关闭</view>
        </view>
      </view>

      <!-- 1.5.0 #7 / L3+ UX-5：选择该订单下单人弹窗（会改点单业绩与单品固定提成，选人后弹二次确认卡，不含自来客） -->
      <view v-if="editingOrderedByBatch" class="k63-staff-mask" data-qa="td-ordered-by-modal">
        <view class="absolute inset-0 bg-black/80" @click="closeOrderedByFilter()"></view>
        <view class="k63-staff-sheet k64-safe-b">
          <view class="flex items-center justify-between">
            <text class="text-sm font-semibold text-[#F3F4F8]">选择该订单下单人</text>
            <view class="k63-op-close" @click="closeOrderedByFilter()">✕</view>
          </view>
          <view class="k63-staff-search">
            <text class="k63-op-sico">⌕</text>
            <input
              :value="staffFilterQuery"
              placeholder="搜工号 / 姓名 / 首拼（如 001、aj）"
              placeholder-style="color:#5E667A"
              class="k63-staff-in font-mono-num"
              data-qa="td-staff-search-input"
              @input="staffFilterQuery = ($event as any).detail.value"
            />
          </view>
          <scroll-view scroll-y enhanced :show-scrollbar="false" class="k63-staff-list no-scrollbar">
            <view v-if="filteredOrderedByChoices.length === 0" class="k63-op-dd-empty">未匹配到对应员工</view>
            <view
              v-for="sc in filteredOrderedByChoices"
              :key="sc.code + '-' + sc.id + '-' + sc.name"
              class="k63-op-dd-item"
              :class="isPickedOrderedBy(sc) ? 'k63-op-dd-sel' : ''"
              @click="pickBatchOrderedBy(sc)"
            >
              <view class="k63-op-dd-left">
                <text class="k63-op-dd-code font-mono-num">{{ sc.code }}</text>
                <text>{{ sc.name }}</text>
              </view>
              <text class="k63-op-dd-py font-mono-num">{{ sc.py.toUpperCase() }}</text>
            </view>
          </scroll-view>
        </view>
      </view>

      <!-- 1.5.0 #6c/#6d 选择充值单下单人或业绩归属弹窗 -->
      <view v-if="editingTopupStaff" class="k63-staff-mask" data-qa="td-topup-staff-modal">
        <view class="absolute inset-0 bg-black/80" @click="closeTopupStaffPicker()"></view>
        <view class="k63-staff-sheet k64-safe-b">
          <view class="flex items-center justify-between">
            <text class="text-sm font-semibold text-[#F3F4F8]">{{ editingTopupStaff.field === 'operator' ? '选择充值下单人' : '选择充值业绩归属' }}</text>
            <view class="k63-op-close" @click="closeTopupStaffPicker()">✕</view>
          </view>
          <view class="k63-staff-search">
            <text class="k63-op-sico">⌕</text>
            <input
              :value="staffFilterQuery"
              placeholder="搜工号 / 姓名 / 首拼（如 001、aj）"
              placeholder-style="color:#5E667A"
              class="k63-staff-in font-mono-num"
              data-qa="td-topup-staff-search"
              @input="staffFilterQuery = ($event as any).detail.value"
            />
          </view>
          <scroll-view scroll-y enhanced :show-scrollbar="false" class="k63-staff-list no-scrollbar">
            <view v-if="filteredOrderedByChoices.length === 0" class="k63-op-dd-empty">未匹配到对应员工</view>
            <view
              v-for="sc in filteredOrderedByChoices"
              :key="'tpst-' + sc.code + '-' + sc.id + '-' + sc.name"
              class="k63-op-dd-item"
              :class="isPickedTopupStaff(sc) ? 'k63-op-dd-sel' : ''"
              @click="pickTopupStaff(sc)"
            >
              <view class="k63-op-dd-left">
                <text class="k63-op-dd-code font-mono-num">{{ sc.code }}</text>
                <text>{{ sc.name }}</text>
              </view>
              <text class="k63-op-dd-py font-mono-num">{{ sc.py.toUpperCase() }}</text>
            </view>
          </scroll-view>
        </view>
      </view>
    </view>

    <!-- 1.5.0 L3+ UX-5：改批次下单人自绘二次确认卡（置于 .sheet-up 外，禁 uni.showModal） -->
    <view v-if="confirmOrderedBy" class="k63-cfm-mask" data-qa="td-ordered-by-confirm-modal">
      <view class="absolute inset-0 bg-black/80" @click="!confirmOrderedByBusy && (confirmOrderedBy = null)"></view>
      <view class="k63-cfm-card">
        <view class="text-sm font-semibold text-[#F4F6FA]">确认修改本轮下单人？</view>
        <view class="p-3 rounded-xl bg-white/[0.04] border border-white/[0.08] space-y-1.5 text-xs">
          <view class="flex justify-between"><text class="text-[#8E95A8]">原下单人</text><text class="text-[#CFD6E6]">{{ confirmOrderedBy.batch.orderedBy || '—' }}</text></view>
          <view class="flex justify-between"><text class="text-[#8E95A8]">新下单人</text><text class="text-[#F4F6FA] font-medium">{{ confirmOrderedBy.staff.name }}</text></view>
        </view>
        <view class="text-xs text-[#E5687D] font-medium leading-relaxed font-mono-num" data-qa="td-ordered-by-confirm-msg">
          本轮点单业绩 {{ hideOrderAmt ? '--' : fmtFenYuan2(confirmOrderedByPerfFen) }} 将转给 {{ confirmOrderedBy.staff.name }}
        </view>
        <view class="text-[11px] text-[#9DA4B8] leading-relaxed">
          修改下单人将同步调整本轮点单业绩与单品固定提成归属（不改整桌营销归属），请核对后再确认。
        </view>
        <view class="grid grid-cols-2 gap-2 pt-1">
          <view class="as-btn py-2.5 rounded-full btn-dark text-xs text-center text-[#CFD6E6]" @click="!confirmOrderedByBusy && (confirmOrderedBy = null)">取消</view>
          <view class="as-btn py-2.5 rounded-full btn-vapor text-xs text-center font-medium" :class="confirmOrderedByBusy ? 'opacity-50' : ''" data-qa="td-ordered-by-confirm-ok" @click="commitOrderedByConfirm()">{{ confirmOrderedByBusy ? '提交中…' : '确认修改' }}</view>
        </view>
      </view>
    </view>

    <!-- 1.5.0 #6a（K4）：桌台撤销充值二次确认暗黑自绘弹窗（置于 .sheet-up 外，禁 uni.showModal） -->
    <view v-if="undoTopupTarget" class="k63-cfm-mask" data-qa="td-topup-undo-modal">
      <view class="absolute inset-0 bg-black/80" @click="!undoTopupBusy && (undoTopupTarget = null)"></view>
      <view class="k63-cfm-card">
        <view class="text-sm font-semibold text-[#F4F6FA]">{{ undoTopupTarget.undoStatus === 1 ? '确认继续通道退款？' : '确认撤销该笔充值？' }}</view>
        <view class="p-3 rounded-xl bg-white/[0.04] border border-white/[0.08] space-y-1 text-xs">
          <view class="flex justify-between"><text class="text-[#8E95A8]">单号</text><text class="font-mono-num text-[#F4F6FA]">#{{ undoTopupTarget.orderNo5 }}</text></view>
          <view class="flex justify-between"><text class="text-[#8E95A8]">充值金额</text><text class="font-mono-num text-[#E5687D]">{{ hideTopupAmt ? '--' : fmtMoney2(undoTopupTarget.amount) }}{{ undoTopupTarget.gift > 0 && !hideTopupAmt ? '（送 ' + fmtMoney2(undoTopupTarget.gift) + '）' : '' }}</text></view>
          <view class="flex justify-between"><text class="text-[#8E95A8]">业绩归属</text><text class="text-[#CFD6E6]">{{ undoTopupTarget.staff || '—' }}</text></view>
        </view>
        <view class="text-[11px] text-[#9DA4B8] leading-relaxed">
          {{ undoTopupTarget.undoStatus === 1 ? '该笔扫码充值处于通道退款中，确认将沿用原退款单号继续向支付通道发起原路退回。' : '仅限当营业日未日结、卡内余额/积分未消耗且持有足额未核销同款赠券时可撤；撤销后余额、赠券与业绩提成将同步冲回，跨班现金撤销将扣减当班现金并记审计日志。' }}
        </view>
        <view class="grid grid-cols-2 gap-2 pt-1">
          <view class="as-btn py-2.5 rounded-full btn-dark text-xs text-center text-[#CFD6E6]" @click="!undoTopupBusy && (undoTopupTarget = null)">取消</view>
          <view class="as-btn py-2.5 rounded-full btn-vapor text-xs text-center font-medium" :class="undoTopupBusy ? 'opacity-50' : ''" data-qa="td-topup-undo-confirm" @click="confirmSingleUndoTopup()">{{ undoTopupBusy ? '处理中…' : (undoTopupTarget.undoStatus === 1 ? '确认续退' : '确认撤销') }}</view>
        </view>
      </view>
    </view>

    <!-- v1.7.0 #6：单笔挂账撤销二次确认暗黑弹窗（置于 .sheet-up 外，仅撤销该笔挂账不影响同桌他单） -->
    <view v-if="revokeCreditTarget" class="k63-cfm-mask" data-qa="td-revoke-credit-modal">
      <view class="absolute inset-0 bg-black/80" @click="!revokeCreditBusy && (revokeCreditTarget = null)"></view>
      <view class="k63-cfm-card">
        <view class="text-sm font-semibold text-[#F4F6FA]">确认撤销该笔挂账？</view>
        <view class="p-3 rounded-xl bg-white/[0.04] border border-white/[0.08] space-y-1 text-xs">
          <view class="flex justify-between"><text class="text-[#8E95A8]">订单单号</text><text class="font-mono-num text-[#F4F6FA]">#{{ revokeCreditTarget.orderNo5 }}</text></view>
          <view v-if="revokeCreditTarget.creditStaffName" class="flex justify-between"><text class="text-[#8E95A8]">挂账员工</text><text class="text-[#F4F6FA]">{{ revokeCreditTarget.creditStaffName }}</text></view>
          <view class="flex justify-between"><text class="text-[#8E95A8]">挂账金额</text><text class="font-mono-num text-[#E5687D]">{{ hideOrderAmt ? '--' : fmtMoney2(revokeCreditTarget.creditTabAmount != null ? revokeCreditTarget.creditTabAmount : (revokeCreditTarget.paidAmt != null ? revokeCreditTarget.paidAmt : revokeCreditTarget.total)) }}</text></view>
        </view>
        <view class="text-xs text-[#CFD6E6] leading-relaxed">
          仅撤销本单挂账并释放该员工挂账额度，本单恢复待付，不影响同桌其他已付或已挂账订单（若该笔挂账已回款，请先在「挂账状况」撤销回款）。
        </view>
        <view class="grid grid-cols-2 gap-2 pt-1">
          <view class="as-btn py-2.5 rounded-full btn-dark text-xs text-center text-[#CFD6E6]" @click="!revokeCreditBusy && (revokeCreditTarget = null)">取消</view>
          <view class="as-btn py-2.5 rounded-full btn-vapor text-xs text-center font-medium" :class="revokeCreditBusy ? 'opacity-50' : ''" data-qa="td-revoke-credit-confirm" @click="doRevokeOnTableCredit()">{{ revokeCreditBusy ? '撤销中…' : '确认撤销' }}</view>
        </view>
      </view>
    </view>

    <!-- v1.7.0 #4：在座已结账订单右下角「现金 / 自定义」改线下支付方式抽屉（置于 .sheet-up 外） -->
    <view v-if="payMethodDrawerBatch" class="k63-staff-mask" data-qa="td-change-pay-modal">
      <view class="absolute inset-0 bg-black/80" @click="!payMethodDrawerSaving && (payMethodDrawerBatch = null)"></view>
      <view class="relative z-10 w-full sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 k64-safe-b space-y-3">
        <view class="flex items-center justify-between pb-2 border-b border-white/[0.07]">
          <view class="min-w-0">
            <view class="text-sm font-semibold text-[#F4F6FA]">更改支付方式 · 单号 {{ payMethodDrawerBatch.orderNo5 }}</view>
            <view class="text-[10.5px] text-[#8E93A4] mt-0.5">仅限当班未退款的现金或自定义线下方式互改，严禁改为微信/支付宝/会员卡/团购</view>
          </view>
          <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center shrink-0" @click="!payMethodDrawerSaving && (payMethodDrawerBatch = null)">✕</view>
        </view>

        <view v-if="payMethodDrawerLoading" class="py-8 text-center text-xs text-[#8E93A4]">正在加载可更改的线下收款记录…</view>
        <view v-else-if="!payMethodRecords.length" class="py-8 text-center text-xs text-[#7D8498]">当前无可更改的现金或自定义收款记录</view>
        <template v-else>
          <view v-if="payMethodRecords.length > 1" class="space-y-1.5">
            <view class="text-[10.5px] text-[#8E95A8]">选择要更改的那笔收款</view>
            <view class="flex flex-wrap gap-1.5">
              <view
                v-for="rec in payMethodRecords"
                :key="'prec-' + rec.id"
                class="as-btn px-3 py-1.5 rounded-full text-[11px] font-mono-num"
                :class="pickedPayRecordId === rec.id ? 'btn-silver font-medium' : 'btn-dark text-[#CFD6E6]'"
                @click="pickedPayRecordId = rec.id"
              >{{ rec.label }} {{ hideOrderAmt ? '--' : fmtFen2(rec.amountFen) }}</view>
            </view>
          </view>
          <view v-else-if="activePayRecord" class="px-3 py-2 rounded-xl bg-white/[0.04] border border-white/[0.08] flex items-center justify-between text-xs font-mono-num">
            <text class="text-[#9DA4B8]">当前方式：<text class="text-[#F4F6FA] font-medium">{{ activePayRecord.label }}</text></text>
            <text class="text-[#CFD6E6]">{{ hideOrderAmt ? '--' : fmtFen2(activePayRecord.amountFen) }}</text>
          </view>

          <view class="space-y-2 pt-1">
            <view class="text-[10.5px] text-[#8E95A8]">选择目标线下支付方式</view>
            <view v-if="!payMethodChannels.length" class="py-4 text-center text-xs text-[#7D8498]">暂无可用的现金或自定义支付方式</view>
            <view v-else class="grid grid-cols-2 gap-2">
              <view
                v-for="ch in payMethodChannels"
                :key="'ch-' + ch.k + '-' + (ch.id || 0)"
                class="as-btn py-3 px-3 rounded-2xl border text-xs text-center flex items-center justify-center gap-1.5"
                :class="isBatchPayChannelCurrent(ch) ? 'card-crimson text-[#F4F6FA] font-semibold' : 'btn-dark border-white/[0.1] text-[#E5E8F0]'"
                :data-qa="'td-change-pay-opt-' + (ch.id || ch.k)"
                @click="onPickBatchPayMethod(ch)"
              >
                <text class="truncate">{{ ch.l }}</text>
                <text v-if="isBatchPayChannelCurrent(ch)" class="text-[9.5px] text-[#E5687D] shrink-0">当前</text>
              </view>
            </view>
          </view>
        </template>
      </view>
    </view>

    <!-- v1.7.0 #5：本桌无可存酒水时，具备「其他存酒」权限弹出自绘暗黑确认框（禁 uni.showModal） -->
    <view v-if="storeOtherConfirmOpen" class="k63-cfm-mask" data-qa="td-store-other-confirm">
      <view class="absolute inset-0 bg-black/80" @click="storeOtherConfirmOpen = false"></view>
      <view class="k63-cfm-card">
        <view class="text-sm font-semibold text-[#F4F6FA]">当前桌台暂无可存酒水</view>
        <view class="text-xs text-[#CFD6E6] leading-relaxed">
          当前桌台暂无可存酒水，是否进入其他存酒？
        </view>
        <view class="grid grid-cols-2 gap-2 pt-1">
          <view class="as-btn py-2.5 rounded-full btn-dark text-xs text-center text-[#CFD6E6]" data-qa="td-store-other-cancel" @click="storeOtherConfirmOpen = false">取消</view>
          <view class="as-btn py-2.5 rounded-full btn-vapor text-xs text-center font-medium" data-qa="td-store-other-ok" @click="confirmEnterOtherStore()">其他存酒</view>
        </view>
      </view>
    </view>
  </view>
</template>
