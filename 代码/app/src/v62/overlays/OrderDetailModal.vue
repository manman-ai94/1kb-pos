<script setup lang="ts">
defineOptions({ options: { virtualHost: true } })
// 1.0.2 #6 订单详情弹层升级：
// - 放大桌台号字号，清晰展示营销、下单人、支付方式与下单/结清时间
// - 新增「复台」按钮（附确认弹窗，调用既有 /bar/order/reopen-table）
// - 「原位全退冲回」增加两层差异化确认弹窗（第 1 层列明各支付方式精确可退金额与渠道属性 + 存酒提醒；第 2 层高危终极确认），按退款权限显隐
import { computed, ref, watch } from 'vue'
import * as Api from '@/api/bar'
import { me } from '@/utils/session'
import { state as coreState, fmt, showToast, openOverlay, closeOverlay } from '../core'
import { itemUnitQty } from '../fmt'
import { live, fetchPayMethods, loadOrderDetailExtra, reopenClosedOrderFromDetail, updateOrderAttributionNow, refreshStaff } from '../live'
import { changeOrderChannel, openOrderDetailModal, reverseOrderInPlace } from '../logic/orders'
import { buildStaffChoices, filterStaffChoices, type StaffChoice } from '../logic/staffSearch'

const props = defineProps<{
  oid: string
  prevOverlay?: { name: string; props?: any } | null
  batchId?: number | null
  wholeOrderOid?: string | null
}>()
const state = coreState as any
const hideGiftAmt = computed(() => !!(live.on && !me.perms.owner && me.perms.extPerms && me.perms.extPerms.hideGiftAmount))
const hideOrderAmt = computed(() => !!(live.on && !me.perms.owner && me.perms.extPerms && me.perms.extPerms.hideOrderAmount))
const hideTopupAmt = computed(() => !!(live.on && !me.perms.owner && me.perms.extPerms && me.perms.extPerms.hideTopupAmount))

function goBackPrev() {
  if (props.prevOverlay && props.prevOverlay.name) {
    openOverlay(props.prevOverlay.name, props.prevOverlay.props || {})
    return
  }
  closeOverlay()
}

function findOrderAny(id: string | null | undefined) {
  if (!id) return null
  const tabs: any = state.orderReportTabs || {}
  return (state.orders || []).find((x: any) => x.id === id)
    || (state.histOrders || []).find((x: any) => x.id === id)
    || (tabs.clearedOrders || []).find((x: any) => x.id === id)
    || (tabs.paidItems || []).find((x: any) => x.id === id)
    || null
}

const o = computed<any>(() => findOrderAny(props.oid))
const linkedWholeOrder = computed<any>(() => (props.wholeOrderOid && props.wholeOrderOid !== props.oid ? findOrderAny(props.wholeOrderOid) : null))
const isSingleBatchView = computed<boolean>(() => !!(o.value && (o.value.tab === 'paid' || o.value._batchId || o.value.onTable)))
const isOnTableOpen = computed<boolean>(() => !!(o.value && o.value.onTable && o.value.orderStatus === 0))
const isHistoricalOrder = computed<boolean>(() => !!(live.on && o.value && o.value.isCurrentBizDay === false))
const canEditAttr = computed<boolean>(() => {
  if (!o.value || o.value.reversed || o.value.tag === '没收定金' || isOnTableOpen.value) return false
  if (!live.on) return true
  if (o.value.canEditAttribution != null) return !!o.value.canEditAttribution
  if (linkedWholeOrder.value && linkedWholeOrder.value.canEditAttribution != null) return !!linkedWholeOrder.value.canEditAttribution
  return false
})
const canSwitchChannel = computed(() => {
  if (isSingleBatchView.value) return false
  if (!o.value || o.value.reversed || (o.value._refunded > 0) || isHistoricalOrder.value) return false
  if (o.value.tag === '签单' || o.value.tag === '签单已回' || o.value.tag === '签单已作废' || o.value.tag === '没收定金') return false
  if (live.on && !me.owner && !((me.perms as any) && (me.perms as any).canRefund)) return false
  // 1.6.0 #13：允许纯现金单、自定义线下单及多笔全线下单原位改渠道为现金或其他自定义方式（含扫码/会员卡/团购的仍严禁原位改）
  if (o.value.channel === 'cash' || o.value.channel === 'custom') return true
  const ms: number[] = Array.isArray(o.value.methods) ? o.value.methods : []
  return ms.length > 0 && ms.every((m) => m === 3 || m === 90)
})
const canRefundAll = computed(() =>
  !isSingleBatchView.value
  && !isHistoricalOrder.value
  && (!live.on || (o.value && o.value.canRefundAll !== false))
  && (!live.on || !!me.owner || !!((me.perms as any) && (me.perms as any).canRefund))
  && (!live.on || totalRefundableYuan.value > 0 || hasCreditVoidLine.value || hasVoucherReleaseLine.value),
)

function goWholeOrderDetail() {
  if (!props.wholeOrderOid) return
  openOrderDetailModal(props.wholeOrderOid)
}

function goOnTableDetail() {
  if (!o.value) return
  const oid = Number(o.value._orderId || 0)
  const tables: any[] = Array.isArray(state.tables) ? state.tables : []
  let hitTable: any = null
  let hitSubIdx = 0
  if (oid > 0) {
    for (const tb of tables) {
      if (!tb) continue
      const subs: any[] = Array.isArray(tb.subBills) ? tb.subBills : []
      const idx = subs.findIndex((sb: any) => Number(sb && sb._orderId) === oid)
      if (idx >= 0) { hitTable = tb; hitSubIdx = idx; break }
      if (Number(tb._orderId || 0) === oid) { hitTable = tb; hitSubIdx = 0; break }
    }
  }
  if (!hitTable) hitTable = tables.find((tb: any) => tb && tb.id === o.value.table)
  if (!hitTable || (hitTable.status !== 'occupied' && hitTable.status !== 'precheck' && hitTable.status !== 'claim' && hitTable.status !== 'pending_clear')) {
    showToast('该桌台当前状态已变更', true)
    return
  }
  closeOverlay()
  state.subScreen = null
  state.tab = 'tables'
  state.activeTableId = hitTable.id
  state.activeSubBillIdx = hitSubIdx
  state.selectedItemUid = null
  openOverlay('TableDetailSheet', {})
}
const channels = ref<{ k: string; l: string; id?: number }[]>([
  { k: 'cash', l: '现金' },
])
interface OfflinePayRow {
  id: number
  method: number
  payMethodId?: number | null
  label: string
  amountFen: number
}
const offlinePayments = ref<OfflinePayRow[]>([])
const pickedPayId = ref<number>(0)
const switchPanelOpen = ref(false)
let switchLoadSeq = 0

async function loadSwitchChannels() {
  if (!live.on) return
  const pms = await fetchPayMethods('pos_order')
  if (Array.isArray(pms)) {
    // 1.6.0 #13：目标方式严格收敛为「现金(3) + 全部已启用自定义线下方式(90)」，排除微信/支付宝/团购/会员卡
    const avail = pms.filter((x) => x.legacyMethod === 3 || x.legacyMethod === 90 || !x.legacyMethod)
    channels.value = avail.map((pm) => ({
      k: pm.legacyMethod === 3 ? 'cash' : 'custom',
      l: pm.name,
      id: pm.id,
    }))
  }
}

async function loadSwitchPayments() {
  if (!live.on || !o.value || !o.value._orderId || !canSwitchChannel.value) {
    offlinePayments.value = []
    pickedPayId.value = 0
    return
  }
  const seq = ++switchLoadSeq
  try {
    const info: any = await Api.getPayInfo(o.value._orderId)
    if (seq !== switchLoadSeq) return
    const list: OfflinePayRow[] = ((info && info.payments) || [])
      .filter((p: any) => p && p.status === 1 && (p.method === 3 || p.method === 90)
        && (p.netPositive != null ? !!p.netPositive : ((Number(p.amount) || 0) - (Number(p.refundedAmount) || 0)) > 0))
      .map((p: any) => ({
        id: Number(p.id),
        method: Number(p.method),
        payMethodId: p.payMethodId ? Number(p.payMethodId) : null,
        label: String(p.payMethodName || (p.method === 3 ? '现金' : '自定义收款')),
        amountFen: Math.max(0, (Number(p.amount) || 0) - (Number(p.refundedAmount) || 0)),
      }))
    offlinePayments.value = list
    if (list.length === 1) {
      pickedPayId.value = list[0].id
    } else if (list.length > 1 && !list.some((x) => x.id === pickedPayId.value)) {
      pickedPayId.value = list[0].id
    } else if (!list.length) {
      pickedPayId.value = 0
    }
  } catch (_) {}
}

const activeOfflinePay = computed<OfflinePayRow | null>(() => {
  if (!offlinePayments.value.length) return null
  return offlinePayments.value.find((p) => p.id === pickedPayId.value) || offlinePayments.value[0] || null
})

function canClickPayDetailLine(pd: any): boolean {
  if (!canSwitchChannel.value || !pd || pd.voucher || pd.credit) return false
  return pd.method === 3 || pd.method === 90
}

function onTapPayDetailLine(pd: any) {
  if (!canClickPayDetailLine(pd)) return
  switchPanelOpen.value = true
  if (offlinePayments.value.length > 1) {
    const match = offlinePayments.value.find((p) =>
      (pd.payMethodId && p.payMethodId && Number(p.payMethodId) === Number(pd.payMethodId))
      || (p.method === pd.method && p.label === pd.label),
    )
    if (match) pickedPayId.value = match.id
  } else if (offlinePayments.value.length === 1) {
    pickedPayId.value = offlinePayments.value[0].id
  }
}

function isChannelSelected(ch: { k: string; l: string; id?: number }): boolean {
  const cur = activeOfflinePay.value
  if (cur) {
    if (ch.id && cur.payMethodId) return Number(cur.payMethodId) === Number(ch.id)
    return cur.label === ch.l
  }
  return !!(o.value && (o.value.realPayLabel || o.value.pay) === ch.l)
}

async function onPickSwitchChannel(ch: { k: string; l: string; id?: number }) {
  if (!o.value) return
  const targetPayId = activeOfflinePay.value ? activeOfflinePay.value.id : undefined
  const changed = await changeOrderChannel(o.value.id, ch.k, ch.l, ch.id, targetPayId)
  if (changed && live.on) {
    await loadSwitchPayments()
  }
}

const tab = ref(0)
const refundStep = ref<0 | 1 | 2>(0)
const reopenAsk = ref(false)
const submitting = ref(false)

// 1.6.0 #17：点击订单修改营销归属与下单人（同步重算对应员工业绩与提成）
const attrMode = ref<'' | 'staff' | 'orderedBy'>('')
const attrQuery = ref('')
const attrPickedId = ref<number | null>(null)
const attrPickedName = ref('')
const attrBatchId = ref<number | null>(null)
const attrSaving = ref(false)

const editableBatches = computed<any[]>(() =>
  ((extra.value && extra.value.batches) || []).filter((b: any) => b && b.id > 0 && !b.selfOrder),
)
const canEditOrderedBy = computed<boolean>(() =>
  canEditAttr.value && (!live.on || !!extra.value.loading || editableBatches.value.length > 0),
)
// 1.6.0 L3（Carbon P1-4 / Helium P2-6）：
// 1) 改营销仅使用 state.staffOptions（含营销提成部门在职员工 + 自来客）；
// 2) 改下单人对齐 TableDetailSheet 使用 state.promoterOptions（全店在职员工，含关闭营销提成部门的服务员/吧员）；
// 3) 真机/live 模式下严禁回退字符串 state.staffList 伪造 idx+1 员工 ID！
const attrStaffReady = computed<boolean>(() => {
  if (!live.on) return true
  if (attrMode.value === 'orderedBy') {
    return (Array.isArray(state.promoterOptions) && state.promoterOptions.length > 0)
      || (Array.isArray(state.staffOptions) && state.staffOptions.length > 0)
  }
  return Array.isArray(state.staffOptions) && state.staffOptions.length > 0
})
const attrChoices = computed<StaffChoice[]>(() => {
  if (attrMode.value === 'orderedBy') {
    const codeById: Record<number, string> = {}
    const baseStaff: any[] = Array.isArray(state.staffOptions) ? state.staffOptions : []
    baseStaff.forEach((s: any) => {
      if (s && s.id && s.code) codeById[Number(s.id)] = String(s.code)
    })
    const rawPromoters: any[] = Array.isArray(state.promoterOptions) && state.promoterOptions.length
      ? state.promoterOptions
      : baseStaff
    const merged = rawPromoters
      .filter((s: any) => s && Number(s.id) > 0 && String(s.name || '').trim())
      .map((s: any, idx: number) => ({
        id: Number(s.id),
        name: String(s.name || '').trim(),
        code: s.code ? String(s.code) : (codeById[Number(s.id)] || String(idx + 1).padStart(3, '0')),
      }))
    const fallbackNames = live.on ? [] : (state.staffList || [])
    const base = buildStaffChoices(merged, fallbackNames).filter((c) => !c.isWalkIn && (!live.on || c.id > 0))
    return filterStaffChoices(base, attrQuery.value)
  }
  const staffRaw: any[] = (Array.isArray(state.staffOptions) ? state.staffOptions : [])
    .filter((s: any) => s && Number(s.id) > 0 && String(s.name || '').trim())
  const fallbackNames = live.on ? [] : (state.staffList || [])
  const base = buildStaffChoices(staffRaw, fallbackNames).filter((c) => c.isWalkIn || !live.on || c.id > 0)
  return filterStaffChoices(base, attrQuery.value)
})

function openAttrEditor(mode: 'staff' | 'orderedBy') {
  if (!canEditAttr.value || !o.value) return
  if (mode === 'orderedBy' && !canEditOrderedBy.value) return
  if (live.on && (!(state.staffOptions && state.staffOptions.length) || !(state.promoterOptions && state.promoterOptions.length))) {
    refreshStaff().catch(() => {})
  }
  attrMode.value = mode
  attrQuery.value = ''
  attrBatchId.value = (mode === 'orderedBy' && props.batchId && editableBatches.value.some((b: any) => Number(b.id) === Number(props.batchId)))
    ? Number(props.batchId)
    : null
  if (mode === 'staff') {
    attrPickedId.value = o.value.staffId != null ? Number(o.value.staffId) : null
    attrPickedName.value = marketingName.value || '自来客'
  } else {
    if (attrBatchId.value != null) {
      const hit = editableBatches.value.find((b: any) => Number(b.id) === Number(attrBatchId.value))
      attrPickedId.value = hit && hit.orderedById ? Number(hit.orderedById) : null
      attrPickedName.value = (hit && hit.orderedBy) || o.value.staff || ''
    } else if (o.value.openedBy != null) {
      attrPickedId.value = Number(o.value.openedBy)
      attrPickedName.value = o.value.staff || ''
    } else if (editableBatches.value.length === 1 && editableBatches.value[0].orderedById) {
      attrPickedId.value = Number(editableBatches.value[0].orderedById)
      attrPickedName.value = editableBatches.value[0].orderedBy || ''
    } else {
      attrPickedId.value = null
      attrPickedName.value = o.value.staff || ''
    }
  }
}

function selectAttrBatch(bid: number | null) {
  attrBatchId.value = bid
  if (bid != null) {
    const hit = editableBatches.value.find((b: any) => Number(b.id) === Number(bid))
    if (hit && hit.orderedById) {
      attrPickedId.value = Number(hit.orderedById)
      attrPickedName.value = hit.orderedBy || ''
    }
  } else if (o.value) {
    attrPickedId.value = o.value.openedBy != null ? Number(o.value.openedBy) : null
    attrPickedName.value = o.value.staff || ''
  }
}

function onAttrSearchInput(e: any) {
  attrQuery.value = String((e && e.detail && e.detail.value) || '')
}

function pickAttrChoice(c: StaffChoice) {
  if (c.isWalkIn) {
    attrPickedId.value = null
    attrPickedName.value = '自来客'
  } else {
    attrPickedId.value = c.id > 0 ? c.id : null
    attrPickedName.value = c.name
  }
}

function isAttrChoiceSelected(c: StaffChoice): boolean {
  if (c.isWalkIn) return attrPickedId.value == null
  if (attrPickedId.value != null && c.id > 0) return Number(c.id) === Number(attrPickedId.value)
  return !!attrPickedName.value && c.name === attrPickedName.value
}

async function saveAttrEdit() {
  if (!o.value || !attrMode.value || attrSaving.value || !attrStaffReady.value) return
  if (attrMode.value === 'orderedBy') {
    if (live.on && !(attrPickedId.value && attrPickedId.value > 0)) {
      return showToast('请选择新的下单人', true)
    }
    if (!live.on && !attrPickedName.value) {
      return showToast('请选择新的下单人', true)
    }
  }
  attrSaving.value = true
  try {
    if (live.on) {
      const ok = await updateOrderAttributionNow(o.value.id, attrMode.value === 'staff'
        ? { updateStaff: true, staffId: attrPickedId.value }
        : { updateOrderedBy: true, orderedBy: attrPickedId.value, batchId: attrBatchId.value })
      if (ok) attrMode.value = ''
    } else {
      if (attrMode.value === 'staff') {
        o.value.marketing = attrPickedName.value === '自来客' ? '' : attrPickedName.value
      } else {
        o.value.staff = attrPickedName.value
      }
      showToast('演示模式：已更新归属并同步业绩')
      attrMode.value = ''
    }
  } finally {
    attrSaving.value = false
  }
}

watch(() => props.oid, (v) => {
  tab.value = 0
  refundStep.value = 0
  reopenAsk.value = false
  attrMode.value = ''
  switchPanelOpen.value = false
  pickedPayId.value = 0
  offlinePayments.value = []
  if (live.on && v) {
    loadOrderDetailExtra(v)
    loadSwitchChannels()
    loadSwitchPayments()
  }
}, { immediate: true })

const extra = computed<any>(() => {
  const e = state.orderExtra
  return e && e.oid === props.oid ? e : { loading: live.on, topups: [], gifts: [], staff: '' }
})
const topups = computed<any[]>(() => extra.value.topups || [])
const gifts = computed<any[]>(() => {
  const rawAll: any[] = extra.value.gifts || []
  // L3 Helium P1-2 & Carbon P1-2：单批次视角仅列该批次赠品，避免同桌其他轮次串单
  const batchFilterId = isSingleBatchView.value && o.value && o.value._batchId ? Number(o.value._batchId) : 0
  const raw: any[] = batchFilterId > 0 ? rawAll.filter((g: any) => g && Number(g.batchId || 0) === batchFilterId) : rawAll
  const out: any[] = []
  const couponMap: Record<string, any> = {}
  for (const g of raw) {
    if (!g) continue
    if (g.memberCoupon) {
      const childSig = comboChildSummary(g.setChildren)
      const key = `${g.batchId || 0}|${g.name || ''}|${g.unitName || ''}|${g.skuName || ''}|${g.recipeText || ''}|${childSig}|${g.voided ? 1 : 0}`
      const code = String(g.memberCouponCode || '').trim()
      if (couponMap[key]) {
        couponMap[key].qty = (Number(couponMap[key].qty) || 0) + (Number(g.qty) || 1)
        if (code) {
          if (!couponMap[key]._couponCodes.includes(code)) couponMap[key]._couponCodes.push(code)
        } else {
          couponMap[key]._couponFallbackCount += 1
        }
        couponMap[key]._couponCount = couponMap[key]._couponCodes.length + couponMap[key]._couponFallbackCount
        if (couponMap[key].amount != null && g.amount != null) {
          couponMap[key].amount = Math.round((Number(couponMap[key].amount) + Number(g.amount)) * 100) / 100
        }
        continue
      }
      const merged = {
        ...g,
        qty: Number(g.qty) || 1,
        _couponCodes: code ? [code] : [],
        _couponFallbackCount: code ? 0 : 1,
        _couponCount: 1,
      }
      couponMap[key] = merged
      out.push(merged)
      continue
    }
    out.push(g)
  }
  return out
})
const marketingName = computed<string>(() => {
  if (o.value && o.value.marketing) return o.value.marketing
  if (extra.value && extra.value.staff) return extra.value.staff
  return '自来客'
})
const isOrdMasked = computed<boolean>(() =>
  hideOrderAmt.value || !!(o.value && o.value.amountMasked) || !!(extra.value && extra.value.amountMasked),
)
const isTopupMasked = computed<boolean>(() =>
  hideTopupAmt.value || !!(extra.value && extra.value.topupMasked),
)
const voucherReleaseYuan = computed<number>(() => {
  if (!o.value || o.value.reversed) return 0
  return Math.max(0, Number(o.value.voucherOff) || 0)
})
const hasVoucherReleaseLine = computed<boolean>(() => voucherReleaseYuan.value > 0)
const breakdownRows = computed<any[]>(() => {
  if (!o.value) return []
  const rows: any[] = []
  if (Array.isArray(o.value.methodBreakdown) && o.value.methodBreakdown.length) {
    o.value.methodBreakdown.forEach((b: any) => {
      if ((Number(b.refundableAmount) || 0) > 0 || (Number(b.refundableYuan) || 0) > 0) {
        rows.push(b)
      }
    })
  } else if (!live.on && Number(o.value.total) > 0) {
    rows.push({
      method: 0,
      label: o.value.pay || '原支付方式',
      refundableAmount: Math.round((Number(o.value.total) || 0) * 100),
      refundableYuan: o.value.total || 0,
      online: false,
      groupon: o.value.channel === 'group',
      credit: o.value.channel === 'credit',
      voucher: false,
    })
  }
  if (voucherReleaseYuan.value > 0) {
    rows.push({
      method: 91,
      label: '门店代金券（退回会员券包 · 不涉实收）',
      refundableAmount: 0,
      refundableYuan: voucherReleaseYuan.value,
      online: false,
      groupon: false,
      credit: false,
      voucher: true,
    })
  }
  return rows
})
const totalRefundableYuan = computed<number>(() => {
  if (!o.value) return 0
  if (Array.isArray(o.value.methodBreakdown) && o.value.methodBreakdown.length) {
    const sumFen = o.value.methodBreakdown.reduce(
      (s: number, b: any) => s + (b.credit || b.voucher ? 0 : Math.max(0, Number(b.refundableAmount) || 0)),
      0,
    )
    return Math.round(sumFen) / 100
  }
  return (o.value.tag === '签单' || o.value.channel === 'voucher') ? 0 : (Number(o.value.total) || 0)
})
const hasCreditVoidLine = computed<boolean>(() =>
  breakdownRows.value.some((b: any) => !!b.credit && Number(b.refundableYuan) > 0),
)

// 1.5.0 #1 & L3 Helium/Carbon P1-2：单笔/单轮视角优先使用本轮 o.payDetails，防被整桌 /get payDetails 覆盖串染
const payDetailLines = computed<any[]>(() => {
  if (isOrdMasked.value) return []
  if (isSingleBatchView.value) {
    if (o.value && Array.isArray(o.value.payDetails) && o.value.payDetails.length) {
      return o.value.payDetails
    }
    return []
  }
  if (extra.value && Array.isArray(extra.value.payDetails) && extra.value.payDetails.length) {
    return extra.value.payDetails
  }
  if (o.value && Array.isArray(o.value.payDetails) && o.value.payDetails.length) {
    return o.value.payDetails
  }
  return []
})

function fmtFen(fen: number | null | undefined): string {
  return fmt((Number(fen) || 0) / 100)
}

function channelModeHint(b: any): string {
  if (b.voucher) return '释放已验门店代金券并退回会员卡券包 · 不涉渠道实收'
  if (b.credit) return '作废挂账应收 · 不扣今日实收'
  if (b.groupon) return '系统退券 · 请同步去美团/抖音后台退券'
  if (b.method === 5) return '原比例退回客人会员卡余额'
  if (b.method === 3) return '扣当班现金账 · 请从钱箱人工退现金'
  if (b.online) return '走支付通道自动原路退回客人账户'
  return '原渠道退回（线下记账款请人工核对退还）'
}

// 0.9.6 #17 & L3 Helium/Carbon P1-2：历史订单已核销团购券码汇总（单笔视角仅取本轮批次券码）
const verifiedCouponCodes = computed<string[]>(() => {
  const out: string[] = []
  const batchFilterId = isSingleBatchView.value && o.value && o.value._batchId ? Number(o.value._batchId) : 0
  ;((extra.value && extra.value.batches) || []).forEach((b: any) => {
    if (batchFilterId > 0 && Number(b && b.id) !== batchFilterId) return
    ;(b.items || []).forEach((it: any) => {
      if (Array.isArray(it.couponCodes)) {
        it.couponCodes.forEach((c: string) => {
          const clean = String(c || '').trim()
          if (clean && !out.includes(clean)) out.push(clean)
        })
      }
    })
  })
  return out
})

function comboChildSummary(list: any): string {
  if (!Array.isArray(list) || !list.length) return ''
  return list
    .filter((c: any) => c && c.name)
    .map((c: any) => {
      const sk = c.specText && c.specText !== '份' ? `(${c.specText})` : ''
      return `${c.name}${sk}×${c.qty || 1}`
    })
    .join(' · ')
}
const orderNo5Text = computed<string>(() => {
  if (!o.value) return ''
  return String(o.value.orderNo5 || o.value.orderNo || o.value._orderId || o.value.id || '').replace(/\D/g, '').slice(-5).padStart(5, '0')
})
const consumeChildLists = computed<Record<string, string[]>>(() => {
  const map: Record<string, string[]> = {}
  ;((extra.value && extra.value.batches) || []).forEach((b: any) => {
    ;(b.items || []).forEach((it: any) => {
      if (it && !it.gifted && !it.voided && Array.isArray(it.setChildren) && it.setChildren.length) {
        const txt = comboChildSummary(it.setChildren)
        if (txt) {
          if (!map[it.name]) map[it.name] = []
          map[it.name].push(txt)
        }
      }
    })
  })
  return map
})
function consumeLineComboText(l: any, lineIdx: number): string {
  if (!l) return ''
  if (Array.isArray(l.setChildren) && l.setChildren.length) return comboChildSummary(l.setChildren)
  const arr = consumeChildLists.value[l.name]
  if (!arr || !arr.length) return ''
  // 按同类同名行出现顺序精准配对，防两份同名不同换品的可选套餐串显
  let occ = 0
  const lines = (o.value && Array.isArray(o.value.lines)) ? o.value.lines : []
  for (let i = 0; i < lineIdx && i < lines.length; i++) {
    if (lines[i] && lines[i].name === l.name) occ++
  }
  return arr[occ] || arr[0] || ''
}

const segCls = (k: number) => (k === 0 ? (tab.value === 0 ? 'k63-td-seg-red-on' : 'k63-td-seg-red') : k === 1 ? (tab.value === 1 ? 'k63-td-seg-gold-on' : 'k63-td-seg-gold') : (tab.value === 2 ? 'k63-td-seg-glow-on' : 'k63-td-seg-glow'))

async function confirmReopenNow() {
  if (submitting.value || !o.value) return
  submitting.value = true
  try {
    const ok = await reopenClosedOrderFromDetail(o.value.id)
    if (ok) reopenAsk.value = false
  } finally {
    submitting.value = false
  }
}

async function confirmRefundAllFinal() {
  if (submitting.value || !o.value) return
  submitting.value = true
  try {
    await reverseOrderInPlace(o.value.id)
    refundStep.value = 0
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <view v-if="o" class="absolute inset-0 pointer-events-auto flex flex-col justify-end" data-qa="order-detail-modal">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @touchmove.stop.prevent @click="goBackPrev()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-3.5 k63-td-tall k64-safe-b flex flex-col overflow-hidden">
      <!-- 顶部：1.1.2 #6 返回按钮放左上角，返回前一状态页面 -->
      <view class="flex items-start gap-2.5 shrink-0">
        <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-sm flex items-center justify-center shrink-0 mt-0.5" data-qa="od-back-btn" @click="goBackPrev()">‹</view>
        <view class="min-w-0 flex-1 space-y-1.5">
          <view class="flex items-baseline gap-2.5 flex-wrap">
            <text class="font-display text-[24px] font-bold text-[#F4F6FA] leading-none">{{ o.table }}</text>
            <text class="text-xs font-medium text-[#CFD6E6]">{{ isSingleBatchView ? (o._batchNo ? '第' + o._batchNo + '轮单笔详情' : '单笔订单详情') : '订单详情' }}</text>
            <text v-if="orderNo5Text" class="text-[10.5px] font-mono-num text-[#9DA4B8]">单号 {{ orderNo5Text }}</text>
            <text v-if="o.onTable" class="od-pill-silver">在桌已收</text>
            <text v-if="o.reversed" class="od-pill-red">已全退</text>
            <text v-else-if="o.creditUnpaid" class="od-pill-red">挂账</text>
            <text v-else-if="o.tag && o.tag !== '在桌已收' && o.tag !== '在桌已结'" class="od-pill-silver">{{ o.tag }}</text>
          </view>
          <!-- v1.7.0 #2：放大营销与下单人字号与点击热区，「改」统一升级为「更改 ›」与下方支付方式详情对齐 -->
          <view class="flex flex-wrap items-center gap-2 mt-0.5">
            <view
              class="od-meta-pill od-meta-pill-lg"
              :class="canEditAttr ? 'od-meta-editable' : ''"
              data-qa="od-edit-staff-btn"
              @click="canEditAttr && openAttrEditor('staff')"
            >
              <text class="od-meta-txt">营销：{{ marketingName }}</text>
              <text v-if="canEditAttr" class="od-pd-edit-pill od-meta-edit-pill">更改 ›</text>
            </view>
            <view
              class="od-meta-pill od-meta-pill-lg"
              :class="canEditOrderedBy ? 'od-meta-editable' : ''"
              data-qa="od-edit-orderedby-btn"
              @click="canEditOrderedBy && openAttrEditor('orderedBy')"
            >
              <text class="od-meta-txt">下单：{{ o.staff || '—' }}</text>
              <text v-if="canEditOrderedBy" class="od-pd-edit-pill od-meta-edit-pill">更改 ›</text>
            </view>
          </view>
          <view class="flex flex-wrap items-center gap-2 text-[11px] text-[#8E95A8] font-mono-num">
            <text class="od-meta-pay">支付：{{ o.pay }}</text>
            <text>{{ o.bizDate ? ('营业日 ' + o.bizDate + ' · ') : '' }}下单 {{ o.openedTime || o.time }} · {{ isSingleBatchView ? '收款 ' : '结清 ' }}{{ o.time }}</text>
          </view>
        </view>
      </view>

      <view class="k63-td-seg shrink-0" style="margin-top:0;">
        <view class="k63-td-seg-i" :class="segCls(0)" data-qa="od-tab-consume" @click="tab = 0">
          <view class="k63-td-wire k63-td-wire-red"></view>
          <view class="k63-td-seg-krow"><view class="k63-td-sdot k63-td-sdot-r"></view><text>消费</text></view>
          <text class="k63-td-seg-v font-mono-num">{{ isOrdMasked ? '--' : fmt(o.total) }}</text>
        </view>
        <view class="k63-td-seg-i" :class="segCls(1)" data-qa="od-tab-topup" @click="tab = 1">
          <view class="k63-td-wire k63-td-wire-gold"></view>
          <view class="k63-td-seg-krow"><view class="k63-td-sdot k63-td-sdot-g"></view><text>充值</text></view>
          <text class="k63-td-seg-v font-mono-num">{{ extra.loading ? '…' : topups.length + ' 笔' }}</text>
        </view>
        <view class="k63-td-seg-i" :class="segCls(2)" data-qa="od-tab-gift" @click="tab = 2">
          <view class="k63-td-wire k63-td-wire-glow"></view>
          <view class="k63-td-seg-krow"><view class="k63-td-sdot k63-td-sdot-p"></view><text>赠送</text></view>
          <text class="k63-td-seg-v font-mono-num">{{ extra.loading ? '…' : gifts.length + ' 项' }}</text>
        </view>
      </view>

      <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 no-scrollbar" style="height:0;min-height:0;">
        <view class="space-y-3.5 pb-2">
          <!-- 充值：本单（或这一桌当次）的会员充值，撤销了的灰杠 -->
          <view v-if="tab === 1" class="p-3.5 rounded-2xl card-metal space-y-2 text-xs" data-qa="od-topup-list">
            <view v-if="extra.loading" class="py-4 text-center text-[#6A6E80]">正在取…</view>
            <view v-else-if="!topups.length" class="py-4 text-center text-[#6A6E80]">本单暂无充值记录</view>
            <view v-for="(t, i) in topups" :key="'tp' + i" class="flex justify-between gap-2" :class="t.undone ? 'opacity-50' : ''">
              <view class="min-w-0">
                <view class="truncate" :class="t.undone ? 'line-through' : ''">{{ t.who }}</view>
                <view class="text-[10px] text-[#7D8498] font-mono-num">{{ [t.pay, t.staff, t.time].filter(Boolean).join(' · ') }}{{ t.gift ? (isTopupMasked ? ' · 送 --' : ' · 送 ' + fmt(t.gift)) : '' }}{{ t.undone ? ' · 已撤销' : '' }}</view>
              </view>
              <text class="font-mono-num shrink-0" :class="t.undone ? 'line-through' : ''">{{ isTopupMasked ? '--' : fmt(t.amount) }}</text>
            </view>
          </view>

          <!-- 赠送：本单送的酒（含开台例送、券核销赠饮），退掉的灰杠 -->
          <view v-else-if="tab === 2" class="p-3.5 rounded-2xl card-metal space-y-2 text-xs" data-qa="od-gift-list">
            <view v-if="extra.loading" class="py-4 text-center text-[#6A6E80]">正在取…</view>
            <view v-else-if="!gifts.length" class="py-4 text-center text-[#6A6E80]">本单暂无赠送</view>
            <view v-for="(g, i) in gifts" :key="'gf' + i" :class="g.voided ? 'opacity-50' : ''">
              <view class="flex justify-between gap-2">
                <view class="min-w-0 flex items-center gap-1.5">
                  <text class="truncate" :class="g.voided ? 'line-through' : ''">{{ g.name }} {{ itemUnitQty(g) }}</text>
                  <text class="k63-td-mini-tag shrink-0" :style="g.memberCoupon && !g.voided ? 'color:#D7C2FF;border-color:rgba(215,194,255,0.36);background:rgba(215,194,255,0.12);' : ''">{{ g.voided ? (g._couponCount > 1 ? '退×' + g._couponCount : '退') : g.openGift ? '例送' : g.memberCoupon ? (g._couponCount > 1 ? '券×' + g._couponCount : '券') : '赠' }}</text>
                </view>
                <text class="font-mono-num shrink-0 text-[#8E93A4]" :class="g.voided ? 'line-through' : ''">{{ (hideGiftAmt || extra.giftMasked) ? '原价 --' : (g.amount == null ? '' : '原价 ' + fmt(g.amount)) }}</text>
              </view>
              <view v-if="g.recipeText" class="text-[10.5px] text-[#8E95A8]" style="white-space:normal;word-break:break-all;">做法：{{ g.recipeText }}</view>
              <view v-if="comboChildSummary(g.setChildren)" class="text-[10.5px] text-[#9DA4B8] mt-0.5" style="white-space:normal;word-break:break-all;">含：{{ comboChildSummary(g.setChildren) }}</view>
            </view>
          </view>

          <!-- 消费明细 -->
          <template v-if="tab === 0">
            <view class="p-3.5 rounded-2xl card-metal space-y-2 text-xs">
              <view v-for="(l, i) in o.lines" :key="i">
                <view class="flex justify-between gap-2"><text class="truncate">{{ l.name }} {{ itemUnitQty(l) }}</text><text class="font-mono-num shrink-0">{{ isOrdMasked ? '--' : fmt(l.price * l.qty) }}</text></view>
                <view v-if="l.recipeText" class="text-[10.5px] text-[#8E95A8]" style="white-space:normal;word-break:break-all;">做法：{{ l.recipeText }}</view>
                <view v-if="consumeLineComboText(l, i)" class="text-[10.5px] text-[#9DA4B8] mt-0.5" style="white-space:normal;word-break:break-all;">含：{{ consumeLineComboText(l, i) }}</view>
              </view>
              <view v-if="verifiedCouponCodes.length" class="flex justify-between gap-2 text-[#CFD6E6]" data-qa="od-groupon-codes">
                <text class="shrink-0">团购已核券码</text>
                <text class="font-mono-num truncate">{{ verifiedCouponCodes.join(' / ') }}</text>
              </view>
              <view v-if="!isOrdMasked && o._gap > 0" class="flex justify-between text-[#CFD6E6]"><text>优惠 / 抹零</text><text class="font-mono-num">−{{ fmt(o._gap) }}</text></view>
              <view v-if="!isOrdMasked && o._gap < 0" class="flex justify-between text-[#CFD6E6]"><text>低消补差</text><text class="font-mono-num">+{{ fmt(-o._gap) }}</text></view>
              <view v-if="!isOrdMasked && live.on && o._refunded > 0" class="flex justify-between text-[#E06478]"><text>已原路退回</text><text class="font-mono-num">−{{ fmt(o._refunded) }}</text></view>
              <view class="pt-2 border-t border-white/[0.06] flex justify-between font-semibold"><text>实结金额</text><text class="font-mono-num">{{ isOrdMasked ? '--' : fmt(o.total) }}</text></view>
            </view>

            <!-- 1.5.0 #1 & 1.6.0 #13：支付方式详情块（自定义/现金方式可点击直接更改为现金或其他自定义方式；代金券严守不计实收） -->
            <view v-if="payDetailLines.length" class="p-3.5 rounded-2xl card-metal space-y-2 text-xs" data-qa="od-pay-details">
              <view class="flex items-center justify-between gap-2">
                <text class="text-[11px] text-[#8E95A8] font-medium">{{ isSingleBatchView && o.wholeOrderPay ? ('整桌合付渠道汇总（本轮分摊 ' + (isOrdMasked ? '--' : fmt(o.total)) + '）') : '支付方式详情' }}</text>
                <text v-if="canSwitchChannel" class="text-[10px] text-[#CFD6E6]">点击自定义 / 现金方式可更改</text>
              </view>
              <view
                v-for="(pd, idx) in payDetailLines"
                :key="'od-pd-' + idx"
                class="py-1 border-b border-white/[0.05] last:border-0 space-y-1"
                :class="canClickPayDetailLine(pd) ? 'od-pd-clickable' : ''"
                @click="onTapPayDetailLine(pd)"
              >
                <view class="flex items-center justify-between gap-2">
                  <view class="flex items-center gap-1.5 min-w-0">
                    <text class="text-[#F4F6FA] font-medium truncate">{{ pd.label }}</text>
                    <text v-if="pd.voucher" class="od-pill-silver shrink-0">优惠抵扣 · 不计实收</text>
                    <text v-else-if="pd.credit" class="od-pill-red shrink-0">挂账</text>
                    <text v-else-if="canClickPayDetailLine(pd)" class="od-pd-edit-pill shrink-0" data-qa="od-pd-switch">更改 ›</text>
                  </view>
                  <text class="font-mono-num font-semibold shrink-0" :class="pd.voucher ? 'text-[#CFD6E6]' : 'text-[#F4F6FA]'">
                    {{ (pd.voucher ? '−' : '') + fmtFen(pd.amount) }}
                  </text>
                </view>
                <view v-if="pd.memberCard" class="text-[10.5px] text-[#9DA4B8] font-mono-num">
                  本金 {{ fmtFen(pd.memberPrincipal) }} · 赠金 {{ fmtFen(pd.memberGift) }}
                </view>
                <view v-if="pd.voucher && pd.voucherNames" class="text-[10px] text-[#8E95A8]">券名：{{ pd.voucherNames }}</view>
                <view v-if="pd.codes && pd.codes.length" class="text-[10px] text-[#9DA4B8] font-mono-num" style="white-space:normal;word-break:break-all;">
                  券码：{{ pd.codes.join(' / ') }}
                </view>
                <view v-if="!pd.voucher && !pd.credit && (pd.refundedAmount || 0) > 0" class="text-[10px] text-[#E06478] font-mono-num">
                  原付 {{ fmtFen(pd.paidAmount) }} · 已退 {{ fmtFen(pd.refundedAmount) }}
                </view>
              </view>
            </view>

            <view v-if="canSwitchChannel" class="space-y-2 p-3 rounded-2xl card-metal" :class="switchPanelOpen ? 'od-switch-focus' : ''" data-qa="od-switch-panel">
              <view class="text-[10.5px] text-[#9DA4B8]">更改收款方式（支持改为现金或其他自定义方式，其余渠道请反结账或整单退款）</view>
              <view v-if="offlinePayments.length > 1" class="flex flex-wrap gap-1.5">
                <view
                  v-for="(op, opi) in offlinePayments"
                  :key="op.id"
                  class="px-2.5 py-1 rounded-full text-[10.5px] font-mono-num"
                  :class="pickedPayId === op.id ? 'od-pill-red' : 'od-pill-silver'"
                  :data-qa="'od-switch-pay-' + opi"
                  @click="pickedPayId = op.id"
                >第{{ opi + 1 }}笔 · {{ op.label }} {{ isOrdMasked ? '--' : fmtFen(op.amountFen) }}</view>
              </view>
              <view v-if="!channels.length" class="text-[10.5px] text-[#6A6E80] py-1">暂无可用目标支付方式</view>
              <view v-else class="flex flex-wrap gap-2 text-xs">
                <view
                  v-for="ch in channels"
                  :key="(ch.id || ch.k) + '-' + ch.l"
                  class="as-btn px-3.5 py-2 rounded-full text-center"
                  style="min-width:74px;flex:1 0 28%;"
                  :class="isChannelSelected(ch) ? 'btn-silver' : 'btn-dark'"
                  :data-qa="'od-switch-ch-' + (ch.id || ch.k)"
                  @click="onPickSwitchChannel(ch)"
                >{{ ch.l }}</view>
              </view>
            </view>

            <!-- v1.7.0 #2：单笔/在桌已收视角快捷跳转整桌汇总或桌台详情；已清台整单支持反结账与整单退款 -->
            <view v-if="isSingleBatchView" class="space-y-2" style="padding-top:2px;">
              <view v-if="o.onTable" class="as-btn w-full py-2.5 rounded-full od-btn-reopen text-xs font-semibold text-center" data-qa="od-goto-table-btn" @click="goOnTableDetail()">前往桌台 ›</view>
              <view v-if="linkedWholeOrder" class="as-btn w-full py-2.5 rounded-full btn-dark text-xs font-medium text-center text-[#F4F6FA]" data-qa="od-goto-whole-btn" @click="goWholeOrderDetail()">查看整桌汇总（改方式 / 反结账 / 整单退款）›</view>
            </view>
            <view v-else-if="!o.reversed" class="space-y-2" style="padding-top:2px;">
              <view v-if="live.on && o.canReopenTable && !isHistoricalOrder" class="as-btn w-full py-2.5 rounded-full od-btn-reopen text-xs font-semibold text-center" data-qa="od-reopen-btn" @click="reopenAsk = true">反结账</view>
              <view v-else-if="live.on && (o.reopenBlockReason || isHistoricalOrder)" class="text-center text-[10.5px]" style="color:#6E7588;" data-qa="od-reopen-blocked">不可反结账：{{ o.reopenBlockReason || '历史营业日订单不可反结账' }}</view>

              <view v-if="canRefundAll" class="as-btn w-full py-3 rounded-full bg-[#C4253D]/15 text-[#E06478] border border-[#C4253D]/35 text-xs font-medium text-center" data-qa="od-refund-all-btn" @click="refundStep = 1">
                整单退款
              </view>
              <view v-else-if="live.on && (o.refundBlockReason || isHistoricalOrder)" class="text-center text-[10.5px]" style="color:#6E7588;" data-qa="od-refund-blocked">不可整单退款：{{ o.refundBlockReason || '历史营业日订单不可整单退款' }}</view>
            </view>
            <view v-else class="text-center text-xs text-[#E06478]">该单已全退，已记入风控日志</view>
          </template>
        </view>
      </scroll-view>
    </view>

    <!-- 1.6.0 #17：修改营销归属 / 下单人弹层（保存后联动重算员工业绩与提成） -->
    <view v-if="attrMode" class="od-pop-mask" data-qa="od-attr-modal">
      <view class="od-pop-bg" @touchmove.stop.prevent @click="attrMode = ''"></view>
      <view class="od-pop-box">
        <view class="text-sm font-semibold text-[#F4F6FA]">{{ attrMode === 'staff' ? '修改订单营销归属' : '修改订单下单人' }}</view>
        <view class="text-[11px] text-[#9DA4B8]">
          {{ attrMode === 'staff' ? '修改后将同步重算对应员工该营业日及月度的营销业绩与提成，不影响实收金额。' : '修改后将同步重算对应员工的点单业绩与单品提成，不影响整单营销归属与实收。' }}
        </view>
        <view v-if="attrMode === 'orderedBy' && editableBatches.length > 1" class="space-y-1">
          <view class="text-[10.5px] text-[#7D8498]">适用轮次</view>
          <view class="flex flex-wrap gap-1.5">
            <view
              class="px-2.5 py-1 rounded-full text-[10.5px]"
              :class="attrBatchId == null ? 'od-pill-red' : 'od-pill-silver'"
              @click="selectAttrBatch(null)"
            >整单全部批次</view>
            <view
              v-for="b in editableBatches"
              :key="'ab-' + b.id"
              class="px-2.5 py-1 rounded-full text-[10.5px] font-mono-num"
              :class="attrBatchId === b.id ? 'od-pill-red' : 'od-pill-silver'"
              @click="selectAttrBatch(b.id)"
            >第{{ b.batchNo }}轮 · {{ b.orderedBy || '—' }}</view>
          </view>
        </view>
        <input
          :value="attrQuery"
          placeholder="输入工号 / 姓名 / 首拼筛选员工"
          placeholder-style="color:#6E7588;"
          class="w-full px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.1] text-xs text-[#F4F6FA] font-mono-num"
          data-qa="od-attr-search"
          @input="onAttrSearchInput"
        />
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="no-scrollbar" style="max-height:210px;">
          <view class="space-y-1">
            <view v-if="!attrStaffReady" class="py-4 text-center text-[11px] text-[#8E95A8]">员工列表加载中，请稍候…</view>
            <view v-else-if="attrChoices.length === 0" class="py-4 text-center text-[11px] text-[#6A6E80]">未匹配到在职员工</view>
            <view
              v-for="c in attrChoices"
              :key="'ac-' + c.code + '-' + c.id + '-' + c.name"
              class="od-attr-item"
              :class="isAttrChoiceSelected(c) ? 'od-attr-item-on' : ''"
              :data-qa="'od-attr-opt-' + (c.isWalkIn ? 'walkin' : c.id)"
              @click="pickAttrChoice(c)"
            >
              <view class="flex items-center gap-2 min-w-0">
                <text class="font-mono-num text-[10.5px] text-[#8E95A8] shrink-0">{{ c.code }}</text>
                <text class="text-xs text-[#F4F6FA] truncate">{{ c.isWalkIn ? '自来客（无营销）' : c.name }}</text>
              </view>
              <text class="text-[10px] font-mono-num shrink-0" :style="isAttrChoiceSelected(c) ? 'color:#FF8DA3;font-weight:600;' : 'color:#6E7588;'">
                {{ isAttrChoiceSelected(c) ? '已选' : c.py.toUpperCase() }}
              </text>
            </view>
          </view>
        </scroll-view>
        <view class="grid grid-cols-2 gap-2.5 pt-1">
          <view class="as-btn py-2.5 rounded-full btn-dark text-xs text-center" @click="attrMode = ''">取消</view>
          <view
            class="as-btn py-2.5 rounded-full btn-vapor text-xs font-semibold text-center"
            :class="(attrSaving || !attrStaffReady) ? 'opacity-50' : ''"
            data-qa="od-attr-save"
            @click="saveAttrEdit()"
          >{{ attrSaving ? '保存中…' : '保存并重算业绩' }}</view>
        </view>
      </view>
    </view>

    <!-- 复台确认弹窗 -->
    <view v-if="reopenAsk" class="od-pop-mask" data-qa="od-reopen-confirm">
      <view class="od-pop-bg" @touchmove.stop.prevent @click="reopenAsk = false"></view>
      <view class="od-pop-box">
        <view class="text-sm font-semibold text-[#F4F6FA]">确认对 {{ o.table }} 反结账？</view>
        <view v-if="o.tag === '签单'" class="od-wine-warn" data-qa="od-reopen-credit-warn">
          该单含未回款签单，反结账将同步撤销签单并恢复挂账人额度，落桌后恢复未结状态。
        </view>
        <view class="text-xs text-[#9DA4B8] leading-relaxed">
          反结账将撤销上次结清记录并将本单恢复为进行中。若原桌空闲，直接放回原桌；若原桌已有客人或今晚已预订，将自动生成临时桌「{{ o.table }}-复1、复2…」。
        </view>
        <view class="grid grid-cols-2 gap-2.5 pt-1">
          <view class="as-btn py-2.5 rounded-full btn-dark text-xs text-center" @click="reopenAsk = false">取消</view>
          <view class="as-btn py-2.5 rounded-full btn-vapor text-xs font-semibold text-center" :class="submitting ? 'opacity-50' : ''" data-qa="od-reopen-confirm-ok" @click="confirmReopenNow()">{{ submitting ? '处理中…' : '确认反结账' }}</view>
        </view>
      </view>
    </view>

    <!-- 原位全退冲回 · 第 1 次确认弹窗（核对整单与每路支付原路退回明细） -->
    <view v-if="refundStep === 1" class="od-pop-mask" data-qa="od-refund-confirm-1">
      <view class="od-pop-bg" @touchmove.stop.prevent @click="refundStep = 0"></view>
      <view class="od-pop-box">
        <view class="text-sm font-semibold text-[#F4F6FA]">第 1 次确认 · 核对整单退款</view>
        <view class="text-[11px] text-[#9DA4B8]">整单 {{ (o.lines || []).length }} 项商品将全部退掉，以下款项按原渠道退回：</view>
        <view class="p-3 rounded-xl bg-white/[0.04] border border-white/[0.08] space-y-2 text-xs">
          <view v-for="(b, idx) in breakdownRows" :key="idx" style="display:flex;flex-direction:column;gap:2px;">
            <view class="flex items-center justify-between gap-2">
              <text class="text-[#F4F6FA] font-medium">{{ b.label }}</text>
              <text class="font-mono-num font-semibold" style="color:#F08093;">{{ isOrdMasked ? '--' : fmt(b.refundableYuan) }}</text>
            </view>
            <view class="text-[10px] text-[#8E95A8]">{{ channelModeHint(b) }}</view>
          </view>
        </view>
        <view v-if="o.hasActiveWine" class="od-wine-warn">
          本单关联在柜或待审存酒，全退将被后端拦截——请先在存酒管理作废（或在管理审批驳回待审存酒）后再全退。
        </view>
        <view class="grid grid-cols-2 gap-2.5 pt-1">
          <view class="as-btn py-2.5 rounded-full btn-dark text-xs text-center" @click="refundStep = 0">取消</view>
          <view class="as-btn py-2.5 rounded-full od-btn-step1 text-xs font-semibold text-center" data-qa="od-refund-confirm-1-next" @click="refundStep = 2">下一步确认 ›</view>
        </view>
      </view>
    </view>

    <!-- 原位全退冲回 · 第 2 次高危终极确认弹窗 -->
    <view v-if="refundStep === 2" class="od-pop-mask" data-qa="od-refund-confirm-2">
      <view class="od-pop-bg" @touchmove.stop.prevent @click="refundStep = 0"></view>
      <view class="od-pop-box od-pop-danger">
        <view class="text-sm font-semibold" style="color:#FFE4E9;">第 2 次最终确认 · 不可撤销</view>
        <view class="text-xs leading-relaxed" style="color:#DCE1EC;">
          确认立即对 <text class="font-display font-bold" style="color:#FFF5F7;">{{ o.table }}</text> 执行整单退款？
          <text v-if="totalRefundableYuan > 0"> 本次共退回 <text class="font-mono-num font-bold" style="color:#F08093;">{{ isOrdMasked ? '--' : fmt(totalRefundableYuan) }}</text></text>
          <text v-if="hasVoucherReleaseLine">（退回门店代金券 <text class="font-mono-num font-bold" style="color:#CFD6E6;">{{ isOrdMasked ? '--' : fmt(voucherReleaseYuan) }}</text> 至会员券包）</text>
          <text v-if="hasCreditVoidLine">（同时作废未回款签单应收）</text>，退款后将扣减今日渠道实收并记入风控日志。
        </view>
        <view class="grid grid-cols-2 gap-2.5 pt-1">
          <view class="as-btn py-2.5 rounded-full btn-dark text-xs text-center" @click="refundStep = 0">再想想</view>
          <view class="as-btn py-2.5 rounded-full btn-vapor text-xs font-semibold text-center" :class="submitting ? 'opacity-50' : ''" data-qa="od-refund-confirm-2-ok" @click="confirmRefundAllFinal()">
            {{ submitting ? '退款中…' : '确认退款' }}
          </view>
        </view>
      </view>
    </view>
  </view>
</template>

<style scoped>
.od-meta-pill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 2px 8px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.06);
  border: 0.5px solid rgba(255, 255, 255, 0.09);
  color: #CFD6E6;
}
.od-meta-pill-lg {
  padding: 5px 11px;
  border-radius: 10px;
}
.od-meta-txt {
  font-size: 13px;
  font-weight: 500;
  color: #F4F6FA;
  line-height: 1.25;
}
.od-meta-pay {
  padding: 1.5px 7px;
  border-radius: 6px;
  background: rgba(255, 255, 255, 0.06);
  color: #CFD6E6;
  font-size: 10.5px;
}
.od-meta-editable {
  border-color: rgba(224, 100, 120, 0.42);
  background: rgba(196, 37, 61, 0.12);
}
.od-meta-edit-pill {
  font-size: 11px;
  padding: 1.5px 7px;
}
.od-attr-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 8px 10px;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.03);
  border: 0.5px solid rgba(255, 255, 255, 0.06);
}
.od-attr-item-on {
  background: rgba(196, 37, 61, 0.18);
  border-color: rgba(224, 100, 120, 0.45);
}
.od-pill-red {
  padding: 2px 6px;
  border-radius: 6px;
  background: rgba(196, 37, 61, 0.24);
  color: #F08093;
  font-size: 10px;
}
.od-pill-silver {
  padding: 2px 6px;
  border-radius: 6px;
  background: rgba(255, 255, 255, 0.10);
  color: #CFD6E6;
  font-size: 10px;
}
.od-pd-clickable {
  border-radius: 10px;
  padding-left: 6px;
  padding-right: 6px;
  margin-left: -6px;
  margin-right: -6px;
  background: rgba(255, 255, 255, 0.025);
}
.od-pd-edit-pill {
  padding: 1px 6px;
  border-radius: 999px;
  background: rgba(196, 37, 61, 0.18);
  border: 0.5px solid rgba(224, 100, 120, 0.42);
  color: #FF8DA3;
  font-size: 9.5px;
  font-weight: 600;
}
.od-switch-focus {
  border-color: rgba(224, 100, 120, 0.42);
}
.od-btn-reopen {
  background: rgba(207, 214, 230, 0.12);
  border: 0.5px solid rgba(207, 214, 230, 0.34);
  color: #F4F6FA;
}
.od-btn-step1 {
  background: rgba(196, 37, 61, 0.28);
  border: 0.5px solid rgba(224, 100, 120, 0.52);
  color: #FFF5F7;
}
.od-pop-mask {
  position: fixed;
  inset: 0;
  z-index: 90;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 20px;
}
.od-pop-bg {
  position: absolute;
  inset: 0;
  background: rgba(0, 0, 0, 0.82);
}
.od-pop-box {
  position: relative;
  z-index: 1;
  width: 100%;
  max-width: 325px;
  border-radius: 22px;
  background: #13131B;
  border: 0.5px solid rgba(255, 255, 255, 0.14);
  padding: 20px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.od-pop-danger {
  background: linear-gradient(180deg, #1E1117 0%, #110C10 100%);
  border-color: rgba(224, 100, 120, 0.45);
}
.od-wine-warn {
  padding: 10px 12px;
  border-radius: 12px;
  background: rgba(196, 37, 61, 0.18);
  border: 0.5px solid rgba(224, 100, 120, 0.45);
  font-size: 11px;
  color: #FFD4DC;
  line-height: 1.45;
}
</style>
