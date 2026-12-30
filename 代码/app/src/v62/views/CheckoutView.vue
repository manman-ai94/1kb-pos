<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 0.7.1 #14 结账页升级：
// - 去掉「先收一部分」那一行，突出展示折扣选择
// - 现金按钮右侧配现金金额填写框；点现金弹确认结账框；输入部分现金后微信/支付宝实时扣减显示剩余金额
// - 点会员卡进入手机号查余额 + 短信验证码核验扣款
import { computed, ref, watch } from 'vue'
import { me } from '@/utils/session'
import { state as coreState, tmp as coreTmp, fmt, showToast } from '../core'
import { calcCheckoutMetrics, toggleSplitPick, openWhiteQrPaymentModal, openCreditSignerModal, confirmCashCheckout, payCashPlusChannel, applyWipeAmount, requestCashierFromCheckout, payScanThenCallCash } from '../logic/checkout'
import { canCash } from '../logic/tables63'
import { openTableDetail, openGrouponScanModal, canRefundDirect, scanVerifyGrouponNow } from '../logic/tables'
import { openMemberPaySheet } from '../logic/member63'
import { live, whoNow, checkoutOrderId, checkoutLost, isQuickCheckout, cancelQuickCheckoutAndReturn, loadCheckoutPromos, applyCheckoutPromo, removeCheckoutPromo, pendingScanPayments, fetchPayMethods, payCustomMethod, paidCheckoutPayments, undoCheckoutPayment, reopenPendingScan, cancelPendingScanById, refreshOrders, refreshTables, redeemVoucherBatchNow, unredeemVoucherNow, memberCouponsByPhone, loadPay } from '../live'
import * as Api from '@/api/bar'
import type { PayMethodItem } from '@/api/bar'
import { yuan } from '../live/shared'
import {
  type MergedCouponGroup,
  filterCashierCoupons,
  mergeCoupons,
  comboDetailOfOrderItem,
  voucherOverflowAmount,
} from '../logic/couponCombo'
import CouponRedeemConfirmModal from '../overlays/CouponRedeemConfirmModal.vue'

const state = coreState as any
const tmp = coreTmp as any
function onCheckoutBack() {
  if (live.on && live.busy) return
  if (tmp.returnToOrders) {
    tmp.returnToOrders = null
    state.subScreen = 'orders'
    if (live.on) {
      refreshOrders().catch(() => {})
      refreshTables().catch(() => {})
    }
    return
  }
  if (live.on && isQuickCheckout()) {
    const hasNonPrepayItem = !!(m.value && m.value.sb && (m.value.sb.items || []).some((i: any) => !i.voided && !i._prepayPending))
    const canCancel = !hasNonPrepayItem && !(m.value && m.value.persistedPaid > 0) && !pendingScans.value.length && !paidRecords.value.length
    if (canCancel && tmp.fromQuickOrdering) {
      cancelQuickCheckoutAndReturn()
      return
    }
    state.subScreen = null
    state.tab = 'tables'
    refreshTables().catch(() => {})
    showToast('未结直点单已保留在「待收/订单」中')
    return
  }
  state.subScreen = null
  if (m.value && m.value.t) {
    openTableDetail(m.value.t.id, { keepCashReturn: true, keepClearBoardReturn: true })
  }
}
// 1.3.0 Slice 3：动态拉取收银端点单支付方式（控制微信/支付宝/现金/会员卡显隐 + 自定义线下收款方式）
const posPayMethods = ref<PayMethodItem[] | null>(null)
let posPmSeq = 0
async function loadPosPayMethods() {
  if (!live.on) { posPayMethods.value = null; return }
  const seq = ++posPmSeq
  const list = await fetchPayMethods('pos_order')
  if (seq !== posPmSeq) return
  // Helium P1-7：弱网失败（list === null）绝不覆盖为 [] 吞掉收款按钮；仅成功拿到数组时收敛显隐
  if (Array.isArray(list)) {
    posPayMethods.value = list
  }
}
watch(() => [live.on, state.subScreen === 'checkout', state.activeTableId], ([isLive, isCk]) => {
  if (isLive && isCk) loadPosPayMethods()
}, { immediate: true })
const pmLoaded = computed(() => live.on && posPayMethods.value !== null)
const pmHasCode = (code: string) => !pmLoaded.value || (posPayMethods.value || []).some((x) => x.code === code)
const cashPmOn = computed(() => pmHasCode('cash'))
const wxPmOn = computed(() => pmHasCode('wx'))
const aliPmOn = computed(() => pmHasCode('ali'))
const memberPmOn = computed(() => pmHasCode('member'))
const customPosMethods = computed<PayMethodItem[]>(() =>
  live.on && Array.isArray(posPayMethods.value) ? posPayMethods.value.filter((x) => !x.builtin) : [],
)
const customPayModal = ref<PayMethodItem | null>(null)
const customPayInput = ref<string>('')
function openCustomPayModal(pm: PayMethodItem) {
  if (!m.value) return
  if (m.value.groupDue > 0) return showToast('请先核销团购套餐券', true)
  if (state.checkout.splitMode && !state.checkout.splitSelected.length) return showToast('请先勾选要分账结算的酒水', true)
  customPayModal.value = pm
  customPayInput.value = dueNum.value > 0 ? String(dueNum.value) : '0'
}
function onCustomPayInput(e: any) {
  customPayInput.value = String((e && e.detail && e.detail.value) || '')
}
async function doConfirmCustomPay() {
  const pm = customPayModal.value
  if (!pm) return
  const amt = (c.value && c.value.splitMode) || disableCashSplit.value
    ? dueNum.value
    : Math.min(dueNum.value, Math.max(0, Number(customPayInput.value) || 0))
  if (dueNum.value > 0 && amt <= 0) return showToast('请填写大于 0 的收款金额', true)
  customPayModal.value = null
  await payCustomMethod(pm, amt, dueNum.value)
}

const memberBtn = computed(() => (!live.on || (state.memberOn && state.canCash !== false && memberPmOn.value)))
// 0.9.3 #8 这个人能不能经手现金：不能的，点现金是推给吧台收（不算实收、不进钱箱），组合付先扫码、到账后再推剩下的现金；签单也要经手现金
const cashier = computed(() => canCash())

const m = computed<any>(() => {
  if (live.on && isQuickCheckout()) return calcCheckoutMetrics()
  const t = state.tables.find((x: any) => x.id === state.activeTableId)
  if (!t || !t.subBills[state.activeSubBillIdx]) return null
  return calcCheckoutMetrics()
})
const c = computed<any>(() => state.checkout)

// 0.8.0 #7 抹零自定义金额弹窗（默认自动填入当前付款金额个位数）
const wipeModal = ref<boolean>(false)
const wipeInput = ref<string>('')

// 1.0.14 #2 & v1.1.2 #3 结账页多活动叠加选择 / 单条撤销（全结账模式：整单 / 按单分账 / 联台主副桌）
const promoModal = ref<boolean>(false)
const promoLoading = ref<boolean>(false)
const promoList = ref<any[]>([])
const promoBusy = ref<boolean>(false)
const promoTarget = ref<'main' | 'link'>('main')
let promoSeq = 0

function targetPromoOrderId(): number {
  if (!m.value) return 0
  if (promoTarget.value === 'link') {
    if (!m.value.linkedT || !m.value.linkedOrderId) return 0
    return Number(m.value.linkedOrderId)
  }
  return Number(m.value.orderId || checkoutOrderId() || 0)
}

watch(() => m.value && m.value.linkedOrderId, (lid) => {
  if (promoTarget.value === 'link' && !lid) {
    promoTarget.value = 'main'
    if (promoModal.value) {
      promoModal.value = false
      showToast('联桌已变动，请核对', true)
    }
  }
})

async function refreshPromoPickerList() {
  const oid = targetPromoOrderId()
  if (!oid) {
    promoModal.value = false
    showToast('联桌已变动，请核对', true)
    return
  }
  const seq = ++promoSeq
  const list = await loadCheckoutPromos(oid)
  if (seq !== promoSeq) return
  promoList.value = Array.isArray(list) ? list : []
}

async function openPromoPicker(target: 'main' | 'link' = 'main') {
  if (!live.on || !m.value) return
  promoTarget.value = target === 'link' && m.value.linkedT && m.value.linkedOrderId ? 'link' : 'main'
  promoModal.value = true
  promoLoading.value = true
  const seq = ++promoSeq
  try {
    const list = await loadCheckoutPromos(targetPromoOrderId())
    if (seq !== promoSeq) return
    promoList.value = Array.isArray(list) ? list : []
  } finally {
    if (seq === promoSeq) promoLoading.value = false
  }
}

async function switchPromoTarget(target: 'main' | 'link') {
  if (promoTarget.value === target) return
  promoTarget.value = target
  promoLoading.value = true
  try {
    await refreshPromoPickerList()
  } finally {
    promoLoading.value = false
  }
}

async function onPickPromo(p: any) {
  if (!p || promoBusy.value || live.busy) return
  if (p.state !== 'ok') {
    if (p.hint) showToast(p.hint, true)
    return
  }
  const oid = targetPromoOrderId()
  if (!oid) {
    promoModal.value = false
    showToast('联桌已变动，请核对', true)
    return
  }
  promoBusy.value = true
  try {
    const ok = await applyCheckoutPromo(Number(p.id), false, oid)
    if (ok) {
      if (p.stackAction === 'stack' && promoModal.value) {
        if (targetPromoOrderId()) {
          await refreshPromoPickerList()
        } else {
          promoModal.value = false
        }
      } else {
        promoModal.value = false
      }
    }
  } finally {
    promoBusy.value = false
  }
}

async function onRevokePromo(promoId?: number, target: 'main' | 'link' = promoTarget.value) {
  if (promoBusy.value || live.busy) return
  let oid = 0
  if (target === 'link') {
    if (!m.value || !m.value.linkedT || !m.value.linkedOrderId) {
      showToast('联桌已变动，请核对', true)
      if (promoModal.value) promoModal.value = false
      return
    }
    oid = Number(m.value.linkedOrderId)
  } else {
    oid = Number((m.value && m.value.orderId) || checkoutOrderId() || 0)
  }
  if (!oid) return
  promoBusy.value = true
  try {
    const ok = await removeCheckoutPromo(promoId, oid)
    if (ok && promoModal.value) {
      if (targetPromoOrderId()) {
        await refreshPromoPickerList()
      } else {
        promoModal.value = false
      }
    }
  } finally {
    promoBusy.value = false
  }
}

const promoTabMainCls = computed(() => promoTarget.value === 'main' ? 'btn-silver font-medium' : 'btn-dark text-[#9DA4B8]')
const promoTabLinkCls = computed(() => promoTarget.value === 'link' ? 'btn-silver font-medium' : 'btn-dark text-[#9DA4B8]')

function promoActionLabel(p: any): string {
  if (!p) return '使用'
  if (p.stackAction === 'stack') return '叠加'
  if (p.stackAction === 'replace') return '更换'
  return '使用'
}

function promoRowCls(p: any): string {
  if (!p) return 'card-metal opacity-50'
  if (p.state === 'on') return 'card-crimson'
  if (p.state === 'ok') return 'card-metal'
  return 'card-metal opacity-50'
}

// 现金输入框与联动余款
const cashInput = ref<string>('')
const cashModal = ref<boolean>(false)
const mixModal = ref<{ label: string; key: 'wx' | 'ali'; cash: number; rem: number } | null>(null)
const undoPaidConfirm = ref<{ p: any; title: string; content: string } | null>(null)

watch(() => [m.value && m.value.t && m.value.t.id, m.value && m.value.normalDue], () => {
  cashInput.value = ''
  cashModal.value = false
  mixModal.value = null
  wipeModal.value = false
  customPayModal.value = null
  undoPaidConfirm.value = null
})

const dueNum = computed<number>(() => (m.value ? Math.max(0, Number(m.value.normalDue) || 0) : 0))
const wipeCur = computed<number>(() => (m.value ? Math.max(0, Number(m.value.wipeAmount) || 0) : 0))
const pendingScans = computed<any[]>(() => (live.on ? pendingScanPayments() : []))
const hasRefundPerm = computed<boolean>(() => canRefundDirect())
const paidRecords = computed<any[]>(() => (live.on ? paidCheckoutPayments() : []))
// 0.9.11 Bug#1：验券完成后团购商品保留在结账页（含全核与部分已核）
const verifiedGroupons = computed<any[]>(() => {
  if (!m.value || !m.value.sb) return []
  const list: any[] = []
  const pushFrom = (items: any[], ownerTid?: string) => {
    ;(items || []).forEach((i: any) => {
      if (i && i.isGroupPkg && !i.voided && (i.paidOnline || Number(i._couponCount) > 0)) {
        list.push(ownerTid ? { ...i, _ownerTableId: ownerTid } : i)
      }
    })
  }
  pushFrom(m.value.sb.items, m.value.t ? m.value.t.id : '')
  if (m.value.linkedT && Array.isArray(m.value.linkedT.subBills)) {
    m.value.linkedT.subBills.forEach((x: any) => pushFrom(x.items, m.value.linkedT.id))
  }
  return list
})
// 0.9.6 #16 & 0.9.11 Bug#1：结账页待验券团购商品列表与勾选状态（两个验券入口统一先找已点团购商品并询问抵扣/另生成）
const unverifiedGroupons = computed<any[]>(() =>
  m.value ? (m.value.activeItems || []).filter((i: any) => i.isGroupPkg && !i.paidOnline && !i.voided) : []
)
const checkedGrouponUid = ref<string>('')
const checkedGroupon = computed<any>(() =>
  unverifiedGroupons.value.find((i: any) => i.uid === checkedGrouponUid.value) || null
)
function toggleGrouponPick(it: any) {
  if (!it || !it.isGroupPkg) return
  checkedGrouponUid.value = checkedGrouponUid.value === it.uid ? '' : it.uid
}
function onTapCheckoutItem(it: any) {
  if (!it) return
  if (it.isGroupPkg) {
    toggleGrouponPick(it)
    return
  }
  if (c.value && c.value.splitMode) toggleSplitPick(it.uid)
}
function openCheckoutGrouponVerify() {
  if (!m.value || !m.value.t) return
  const mainTid = m.value.t.id
  const baseItem = checkedGroupon.value || unverifiedGroupons.value[0] || null
  const targetTid = (baseItem && baseItem._ownerTableId) || mainTid
  const pendingForTid = unverifiedGroupons.value.filter((i: any) => (i._ownerTableId || mainTid) === targetTid)
  openGrouponScanModal(targetTid, {
    fromCheckout: true,
    targetItem: null,
    preselectedItem: checkedGroupon.value || null,
    pendingGrouponItems: pendingForTid,
    orderId: live.on && isQuickCheckout() ? checkoutOrderId() : undefined,
  })
}
function onTapUndoPaid(p: any) {
  if (!p || !hasRefundPerm.value || p.isDeposit) return
  const title = p.isCredit ? '撤销签单挂账' : p.isGroupon ? '撤销团购验券' : `撤销${p.label}收款`
  const amtTxt = fmt(p.netYuan)
  const content = p.isCredit
    ? `确认撤销签单挂账 ${amtTxt}（挂账人：${p.creditStaffName || p.signer || '未知'}）？撤销后将释放挂账员工额度、冲红签单流水、回补库存占用，订单恢复待付 ${amtTxt}。`
    : p.isGroupon
      ? `请务必先前往美团 / 抖音商家后台同步撤销券码${p.couponCode ? '「' + p.couponCode + '」' : ''}！确认撤销本笔 ${amtTxt} 团购核销？（抵扣已点团购将恢复待核销；扫码新挂团购将自动作废）`
      : p.method === 3
        ? `确认撤销现金收款 ${amtTxt}？撤销后将从本班应有现金扣回，订单恢复待付 ${amtTxt}。`
        : p.method === 5
          ? `确认撤销会员卡扣款 ${amtTxt}？撤销后金额将原路退回会员卡余额，订单恢复待付 ${amtTxt}。`
          : `确认撤销${p.label}收款 ${amtTxt}？撤销后订单恢复待付 ${amtTxt}（若非系统通道自动退款，请确认已手动原路退回客人）。`
  undoPaidConfirm.value = { p, title, content }
}
async function doConfirmUndoPaid() {
  const cur = undoPaidConfirm.value
  if (!cur || live.busy) return
  undoPaidConfirm.value = null
  await undoCheckoutPayment(cur.p)
}
// 0.8.0 #6 仅联台合并结账时禁用拆笔输入；点击单笔订单（splitMode）允许输入现金组合结账
const disableCashSplit = computed<boolean>(() => !!(m.value && m.value.linkedT))

function openWipeModal() {
  if (!m.value) return
  if (c.value && c.value.splitMode) return showToast('按单分账暂不支持抹零，请从桌台总「待支付」整单抹零', true)
  if (m.value.linkedT) return showToast('联台合并结账请取消合并后逐桌抹零', true)
  const autoWipe = Number(m.value.autoWipeOff || 0)
  const baseDue = Math.max(0, Math.round((dueNum.value + wipeCur.value + autoWipe) * 100) / 100)
  if (wipeCur.value > 0) {
    wipeInput.value = String(wipeCur.value)
  } else {
    // 默认取当前待付金额（含已自动抹零部分）的个位数（含角分零头，例如 268 -> 8，268.5 -> 8.5）
    const def = Math.round((baseDue % 10) * 100) / 100
    wipeInput.value = def > 0 ? String(def) : ''
  }
  wipeModal.value = true
}

function onWipeInput(e: any) {
  wipeInput.value = String((e && e.detail && e.detail.value) || '')
}

function confirmWipe() {
  if (!wipeModal.value) return
  const raw = Number(wipeInput.value)
  if (wipeInput.value.trim() === '' || !Number.isFinite(raw) || raw < 0) {
    return showToast('请输入有效的抹零金额', true)
  }
  const autoWipe = Number((m.value && m.value.autoWipeOff) || 0)
  const maxAllowed = Math.max(0, Math.round((dueNum.value + wipeCur.value + autoWipe) * 100) / 100)
  if (raw > maxAllowed) {
    return showToast(`抹零金额不能超过待付金额 ${fmt(maxAllowed)}`, true)
  }
  wipeModal.value = false
  applyWipeAmount(raw)
}

function clearWipe() {
  wipeModal.value = false
  applyWipeAmount(0)
}
const cashNum = computed<number>(() => {
  if (disableCashSplit.value) return 0
  const raw = Number(cashInput.value)
  if (!Number.isFinite(raw) || raw <= 0) return 0
  return Math.min(dueNum.value, Math.round(raw * 100) / 100)
})
const remNum = computed<number>(() => Math.max(0, Math.round((dueNum.value - cashNum.value) * 100) / 100))
const cashToConfirm = computed<number>(() => (cashNum.value > 0 ? cashNum.value : dueNum.value))

function onTapMemberPay() {
  if (!m.value) return
  if (m.value.groupDue > 0) return showToast('请先核销团购套餐券', true)
  if (state.checkout.splitMode && !state.checkout.splitSelected.length) return showToast('请先勾选要分账结算的酒水', true)
  openMemberPaySheet(dueNum.value)
}

function onCashInput(e: any) {
  cashInput.value = String((e && e.detail && e.detail.value) || '')
}

function onTapCash() {
  if (!m.value) return
  if (m.value.groupDue > 0) return showToast('请先核销团购套餐券', true)
  if (state.checkout.splitMode && !state.checkout.splitSelected.length) return showToast('请先勾选要分账结算的酒水', true)
  if (!cashier.value) {
    if (state.checkout.splitMode) return showToast('按品分账请扫码收；现金请整单呼吧台', true)
    if (dueNum.value <= 0) return showToast('这张单现在没有要收的现金', true)
    if (cashNum.value > 0 && cashNum.value < dueNum.value) return showToast('先点下面微信/支付宝收扫码那部分，到账后自动呼吧台收现金', true)
  }
  // 1.4.0 #3：待付已归零（如代金券/已付全抵扣后待闭单）收银员直结免弹现金确认框
  if (cashier.value && dueNum.value <= 0) {
    cashInput.value = ''
    confirmCashCheckout(0, 0)
    return
  }
  cashModal.value = true
}

function doConfirmCash() {
  if (!cashModal.value) return
  const amt = cashToConfirm.value
  cashModal.value = false
  cashInput.value = ''
  if (!cashier.value) return requestCashierFromCheckout(dueNum.value)
  confirmCashCheckout(amt, dueNum.value)
}

function onTapChannel(ch: 'wx' | 'ali') {
  if (!m.value) return
  if (m.value.groupDue > 0) return showToast('请先核销团购套餐券', true)
  if (state.checkout.splitMode && !state.checkout.splitSelected.length) return showToast('请先勾选要分账结算的酒水', true)
  const label = ch === 'ali' ? '支付宝' : '微信'
  if (cashNum.value > 0) {
    if (remNum.value <= 0) {
      cashModal.value = true
      return
    }
    if (!cashier.value && state.checkout.splitMode) return showToast('按品分账请整笔扫码；现金请整单呼吧台', true)
    mixModal.value = { label, key: ch, cash: cashNum.value, rem: remNum.value }
    return
  }
  openWhiteQrPaymentModal(dueNum.value, ch)
}

function onTapCredit() {
  if (!m.value) return
  if (m.value.groupDue > 0) return showToast('含未核销团购套餐，请先验券后再签单', true)
  if (m.value.linkedT) return showToast('联台合并结账不可直接签单，请先取消合并逐桌签单', true)
  if (state.checkout.splitMode && !state.checkout.splitSelected.length) return showToast('请先勾选要分账结算的酒水', true)
  if (live.on && !me.owner) {
    // 1.4.0 #21（K3）：操作员只需具备结账收银+签单挂账按钮权限，不再强制操作员本人开通挂账额度（额度校验改归选中挂账员工）
    if (me.perms && me.perms.extPerms && me.perms.extPerms.tableCreditSign === false) {
      return showToast('当前职位未开通签单挂账权限，请联系店主', true)
    }
  }
  openCreditSignerModal(dueNum.value)
}

function doConfirmMix() {
  const info = mixModal.value
  if (!info) return
  mixModal.value = null
  cashInput.value = ''
  if (!cashier.value) return payScanThenCallCash(info.cash, info.label, info.key, info.rem)
  payCashPlusChannel(info.cash, info.label, info.key, info.rem)
}

const voucherModal = ref(false)
const voucherCode = ref('')
const voucherPhone = ref('')
const voucherCouponsList = ref<any[]>([])
const voucherLoading = ref(false)
const voucherRedeeming = ref(false)
const voucherQueried = ref(false)
const voucherConfirmOpen = ref(false)
const voucherConfirmGroup = ref<MergedCouponGroup | null>(null)
const voucherConfirmSnapOid = ref<number>(0)
const lastVoucherQueriedPhone = ref<string>('')
let voucherQuerySeq = 0
// 1.0.11 #8 & 1.0.13 #5 #6 #9 #10：同类同门槛券合并 ×N，代金券在前，带套餐明细与多张数量确认/换品选择
const voucherProdList = computed<MergedCouponGroup[]>(() =>
  mergeCoupons(voucherCouponsList.value.filter((x: any) => Number(x.couponType || 1) !== 2), state.menu || []),
)
const voucherCashList = computed<MergedCouponGroup[]>(() =>
  mergeCoupons(voucherCouponsList.value.filter((x: any) => Number(x.couponType || 1) === 2), state.menu || []),
)
const orderWholeDueYuan = computed<number>(() =>
  (m.value && m.value.orderNormalDue != null ? Number(m.value.orderNormalDue) : Number(dueNum.value || 0)),
)
const orderMinDiffYuan = computed<number>(() =>
  Math.max(0, Number((m.value && (m.value.orderMinDiff != null ? m.value.orderMinDiff : m.value.minDiff)) || 0)),
)
const orderGroupDueYuan = computed<number>(() =>
  Math.max(0, Number((m.value && (m.value.orderGroupDue != null ? m.value.orderGroupDue : m.value.groupDue)) || 0)),
)
const orderAutoWipeYuan = computed<number>(() =>
  Math.max(0, Number((m.value && (m.value.orderAutoWipeOff != null ? m.value.orderAutoWipeOff : m.value.autoWipeOff)) || 0)),
)
const orderVoucherCapYuan = computed<number>(() =>
  Math.max(0, Math.round((orderWholeDueYuan.value + orderAutoWipeYuan.value - orderMinDiffYuan.value) * 100) / 100),
)
const canVoucherAutoSettle = computed<boolean>(() =>
  orderMinDiffYuan.value <= 0 && orderGroupDueYuan.value <= 0,
)
const redeemedVouchers = computed<{ couponId: number; code: string; name?: string; discount: number }[]>(() =>
  (m.value && Array.isArray(m.value.redeemedVouchers) ? m.value.redeemedVouchers : []),
)
watch(
  () => [state.activeTableId, state.activeSubBillIdx],
  () => {
    voucherQuerySeq++
    voucherLoading.value = false
    voucherModal.value = false
    voucherConfirmOpen.value = false
    voucherConfirmGroup.value = null
    voucherCode.value = ''
    voucherPhone.value = ''
    lastVoucherQueriedPhone.value = ''
    voucherCouponsList.value = []
    voucherQueried.value = false
  },
)
watch(voucherModal, (open) => {
  if (!open) {
    voucherQuerySeq++
    voucherLoading.value = false
  }
})
function onVoucherInput(e: any) {
  voucherCode.value = String((e && e.detail && e.detail.value) || '')
}
function onVoucherPhoneInput(e: any) {
  voucherPhone.value = String((e && e.detail && e.detail.value) || '')
}
async function queryVoucherByPhone(overridePhone?: string) {
  const clean = String(overridePhone != null ? overridePhone : voucherPhone.value).replace(/\D/g, '').trim()
  if (!/^1\d{10}$/.test(clean)) return showToast('请输入 11 位会员手机号查询券包', true)
  voucherPhone.value = clean
  lastVoucherQueriedPhone.value = clean
  voucherQueried.value = true
  const curTid = m.value && m.value.t ? m.value.t.id : ''
  const curOid = Number((m.value && m.value.sb && m.value.sb._orderId) || 0)
  tmp._lastVerifyPhone = { phone: clean, tid: curTid, orderId: curOid, who: whoNow(), ts: Date.now() }
  if (!live.on) { voucherCouponsList.value = []; return }
  const seq = ++voucherQuerySeq
  voucherLoading.value = true
  try {
    const list = await memberCouponsByPhone(clean)
    if (seq !== voucherQuerySeq || !voucherModal.value) return
    voucherCouponsList.value = filterCashierCoupons(list || [])
  } finally {
    if (seq === voucherQuerySeq) voucherLoading.value = false
  }
}
function openVoucherModal() {
  voucherCode.value = ''
  voucherCouponsList.value = []
  voucherQueried.value = false
  voucherConfirmOpen.value = false
  voucherConfirmGroup.value = null
  const curTid = m.value && m.value.t ? m.value.t.id : ''
  const curOid = Number((m.value && m.value.sb && m.value.sb._orderId) || 0)
  const mem = tmp._lastVerifyPhone
  const memOk = !!(mem && mem.who === whoNow() && mem.tid === curTid && curOid > 0 && Number(mem.orderId) === curOid && (Date.now() - Number(mem.ts || 0) < 300000) && /^1\d{10}$/.test(String(mem.phone || '')))
  const tblPhone = m.value && m.value.t && /^1\d{10}$/.test(String(m.value.t.reservePhone || '')) ? String(m.value.t.reservePhone) : ''
  voucherPhone.value = memOk ? String(mem.phone) : tblPhone
  voucherModal.value = true
  if (/^1\d{10}$/.test(voucherPhone.value)) queryVoucherByPhone()
}
async function applyCheckoutVoucherCodes(codes: string[], confirmOverflow: boolean, snapOid: number) {
  if (!codes.length || live.busy || voucherRedeeming.value) return
  if (live.on && (checkoutLost() || checkoutOrderId() !== snapOid)) {
    showToast('当前结账单已变更，请重新确认后再核销', true)
    return
  }
  voucherRedeeming.value = true
  try {
    const res = await redeemVoucherBatchNow(codes, confirmOverflow)
    if (res) {
      voucherConfirmOpen.value = false
      voucherConfirmGroup.value = null
      voucherCode.value = ''
      if ((res as any).autoSettled || (res as any).keptOpenSettled) {
        voucherModal.value = false
        return
      }
      if (/^1\d{10}$/.test(lastVoucherQueriedPhone.value)) await queryVoucherByPhone(lastVoucherQueriedPhone.value)
    }
  } finally {
    voucherRedeeming.value = false
  }
}
async function applyCheckoutProductCodes(
  codes: string[],
  itemPicks: any[] | undefined,
  groupPicks: { groupIndex: number; productIds: number[] }[] | undefined,
  snapOid: number,
) {
  if (!codes.length || live.busy || voucherRedeeming.value) return
  if (live.on && (checkoutLost() || checkoutOrderId() !== snapOid)) {
    showToast('当前结账单已变更，请重新确认后再核销', true)
    return
  }
  const curTid = m.value && m.value.t ? m.value.t.id : ''
  if (!curTid) return
  voucherRedeeming.value = true
  try {
    const ok = await scanVerifyGrouponNow(curTid, String(codes[0]), undefined, undefined, true, true, {
      codes: codes.length > 1 ? codes : undefined,
      itemPicks: itemPicks && itemPicks.length ? itemPicks : undefined,
      groupPicks: groupPicks && groupPicks.length ? groupPicks : undefined,
      orderId: live.on && snapOid > 0 ? snapOid : undefined,
    })
    if (ok) {
      voucherConfirmOpen.value = false
      voucherConfirmGroup.value = null
      if (live.on) await loadPay().catch(() => {})
      if (/^1\d{10}$/.test(lastVoucherQueriedPhone.value)) await queryVoucherByPhone(lastVoucherQueriedPhone.value)
    }
  } finally {
    voucherRedeeming.value = false
  }
}
async function redeemVoucherGroup(g: MergedCouponGroup) {
  if (!g || !g.first || !g.codes.length || live.busy || voucherRedeeming.value) return
  const snapOid = live.on ? checkoutOrderId() : 0
  if (g.couponType === 2) {
    if (orderVoucherCapYuan.value <= 0) {
      return showToast('本单可抵扣非低消应付为 ¥0，无需再抵扣代金券', true)
    }
    const over = voucherOverflowAmount(Number(g.first.faceValue || 0), 1, orderVoucherCapYuan.value)
    const willAutoSettle = canVoucherAutoSettle.value && orderVoucherCapYuan.value > 0 && yuan(Number(g.first.faceValue || 0)) >= orderVoucherCapYuan.value
    if (g.count > 1 || over > 0 || willAutoSettle) {
      voucherConfirmSnapOid.value = snapOid
      voucherConfirmGroup.value = g
      voucherConfirmOpen.value = true
      return
    }
    await applyCheckoutVoucherCodes([g.codes[0]], false, snapOid)
    return
  }
  if (g.count > 1 || g.hasOptionalCombo) {
    voucherConfirmSnapOid.value = snapOid
    voucherConfirmGroup.value = g
    voucherConfirmOpen.value = true
    return
  }
  await applyCheckoutProductCodes([g.codes[0]], undefined, undefined, snapOid)
}
async function onVoucherConfirmSubmit(payload: { qty: number; codes: string[]; confirmOverflow: boolean; itemPicks?: any[]; groupPicks?: { groupIndex: number; productIds: number[] }[] }) {
  const g = voucherConfirmGroup.value
  if (!g) return
  const snapOid = voucherConfirmSnapOid.value
  if (g.couponType === 2) {
    await applyCheckoutVoucherCodes(payload.codes, payload.confirmOverflow, snapOid)
  } else {
    await applyCheckoutProductCodes(payload.codes, payload.itemPicks, payload.groupPicks, snapOid)
  }
}
async function confirmRedeemVoucher() {
  if (live.busy || voucherRedeeming.value) return
  const code = voucherCode.value.trim().toUpperCase()
  if (!code) return showToast('请输入代金券券码', true)
  if (orderVoucherCapYuan.value <= 0) return showToast('本单可抵扣非低消应付为 ¥0，无需再抵扣代金券', true)
  const snapOid = live.on ? checkoutOrderId() : 0
  // 1.4.0 P1-3 / P2-3：手输券码未先查手机号时，实时拉取券元数据，确保溢额或自动结账必弹暗黑确认窗，严禁静默 confirmOverflow=true
  let hitCash = voucherCashList.value.find((g) => g.codes.some((cd) => cd.toUpperCase() === code))
  if (!hitCash && live.on) {
    const fetched = await Api.getMemberCoupons({ code }).catch(() => [])
    const okOne = (fetched || []).find((x: any) => x && Number(x.status) === 0 && Number(x.couponType || 1) === 2)
    if (okOne) {
      const merged = mergeCoupons([okOne], state.menu || [])
      if (merged.length) hitCash = merged[0]
    }
  }
  if (hitCash) {
    const over = voucherOverflowAmount(Number(hitCash.first.faceValue || 0), 1, orderVoucherCapYuan.value)
    const willAutoSettle = canVoucherAutoSettle.value && orderVoucherCapYuan.value > 0 && yuan(Number(hitCash.first.faceValue || 0)) >= orderVoucherCapYuan.value
    if (over > 0 || willAutoSettle) {
      voucherConfirmSnapOid.value = snapOid
      voucherConfirmGroup.value = { ...hitCash, codes: [code], count: 1 }
      voucherConfirmOpen.value = true
      return
    }
  }
  await applyCheckoutVoucherCodes([code], false, snapOid)
}
async function undoRedeemedVoucher(couponId: number) {
  if (live.busy || voucherRedeeming.value) return
  if (!hasRefundPerm.value) return showToast('需退款权限才可撤销已核销代金券', true)
  voucherRedeeming.value = true
  try {
    await unredeemVoucherNow(couponId)
  } finally {
    voucherRedeeming.value = false
  }
}
</script>

<template>
  <view v-if="m" class="flex-1 flex flex-col overflow-hidden relative">
    <view class="flex-1 flex flex-col overflow-hidden fade-in">
    <view class="px-5 pt-1 pb-2.5 flex items-center justify-between gap-2 border-b border-white/[0.07]" style="padding-right:var(--cap-right, 112px)">
      <view class="flex items-center gap-2 min-w-0 flex-1">
        <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center shrink-0" @click="onCheckoutBack()">‹</view>
          <view class="min-w-0">
            <view class="text-sm font-semibold truncate">{{ m.t.id }} 结账 {{ !m.isSingleSubBill ? '· ' + m.sb.label : '' }}</view>
            <view class="text-[10px] text-[#8E93A4] truncate">{{ m.isQuick ? '吧台直点 · 收完款自动结清' : m.linkedT ? `含联台 ${m.linkedT.id}` : !m.isSingleSubBill ? '独立结算本搭台，其余搭台保留在座' : c.splitMode ? '按勾选订单金额结账' : '单桌结算' }}</view>
          </view>
        </view>
        <view v-if="!m.isQuick" class="as-btn px-2.5 py-1 rounded-full text-[10px] text-center shrink-0 whitespace-nowrap" :class="c.splitMode ? 'btn-silver' : 'btn-dark'" @click="state.checkout.splitMode = !state.checkout.splitMode; state.checkout.splitSelected = []">按品分账</view>
    </view>

    <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="height:0;min-height:0;">
      <view class="px-5 py-3 space-y-3 pb-6">
        <!-- 0.8.0 P0-1 挂起待付扫码兜底卡：异常退出/切后台回来可直接继续扫码或取消释放锁定 -->
        <view v-for="ps in pendingScans" :key="ps.id" class="p-3.5 rounded-2xl card-crimson flex items-center justify-between gap-2 text-xs" data-qa="checkout-pending-scan">
          <view class="min-w-0">
            <view class="font-medium text-[#F3F4F8]">有挂起的{{ ps.method === 2 ? '支付宝' : '微信' }}待付单 {{ fmt(Math.round((Number(ps.amount) || 0)) / 100) }}</view>
            <view class="text-[10px] text-[#8E93A4] mt-0.5">请先确认扫码到账或取消待付后再继续收款</view>
          </view>
          <view class="flex items-center gap-1.5 shrink-0">
            <view class="as-btn px-2.5 py-1.5 rounded-full btn-silver text-[10.5px] text-center" @click="reopenPendingScan(ps)">继续扫码</view>
            <view class="as-btn px-2.5 py-1.5 rounded-full btn-dark text-[10.5px] text-[#E06478] text-center" @click="cancelPendingScanById(ps.id)">取消待付</view>
          </view>
        </view>

        <view v-if="m.isSingleSubBill && m.t.linkedTo" class="p-3 rounded-xl card-metal flex items-center justify-between text-xs">
          <text class="text-[#CFD6E6]">合并联台 {{ m.t.linkedTo }} 一起结清</text>
          <view class="as-btn px-2.5 py-1 rounded-full text-[10px] text-center" :class="c.includeLinked ? 'btn-silver' : 'btn-dark'" @click="state.checkout.includeLinked = !state.checkout.includeLinked">{{ c.includeLinked ? '已合并' : '仅结本桌' }}</view>
        </view>

        <view class="p-3.5 rounded-2xl card-metal space-y-2">
          <view class="text-[11px] text-[#8E93A4] flex justify-between">
            <text>{{ c.splitMode ? '勾选本次先结酒水（结后标已付留原桌）' : '未付明细' }}</text>
            <text>{{ m.activeItems.length }} 项</text>
          </view>
          <template v-if="m.activeItems.length || verifiedGroupons.length">
            <view
              v-for="it in m.activeItems"
              :key="it.uid"
              class="py-1.5 border-b border-white/[0.05] last:border-0"
              :data-qa="it.isGroupPkg ? 'checkout-groupon-item-' + it._id : undefined"
              @click="onTapCheckoutItem(it)"
            >
              <view class="flex items-center justify-between text-xs">
                <view class="flex items-center gap-2 min-w-0">
                  <view
                    v-if="it.isGroupPkg || c.splitMode"
                    class="w-4 h-4 rounded-full border flex items-center justify-center text-[10px] shrink-0"
                    :class="(it.isGroupPkg ? checkedGrouponUid === it.uid : c.splitSelected.includes(it.uid)) ? 'bg-[#C4253D] border-[#C4253D] text-white' : 'border-white/30'"
                  >{{ (it.isGroupPkg ? checkedGrouponUid === it.uid : c.splitSelected.includes(it.uid)) ? '✓' : '' }}</view>
                  <text class="truncate">{{ it.name }} ×{{ it.isGroupPkg ? Math.max(0, (Number(it.qty) || 1) - (Number(it._couponCount) || 0)) : it.qty }}</text>
                  <text v-if="it.isGroupPkg" class="text-[9px] px-1 rounded bg-white/[0.09] text-[#CFD6E6] shrink-0">团购待核</text>
                </view>
                <text class="font-mono-num shrink-0">{{ fmt(it.price * (it.isGroupPkg ? Math.max(0, (Number(it.qty) || 1) - (Number(it._couponCount) || 0)) : it.qty)) }}</text>
              </view>
              <view v-if="it.recipeText" class="text-[10px] text-[#8E95A8] mt-0.5" style="white-space:normal;word-break:break-all;">做法：{{ it.recipeText }}</view>
              <view v-if="comboDetailOfOrderItem(it)" class="text-[10px] text-[#9DA4B8] mt-0.5" style="white-space:normal;word-break:break-all;" data-qa="checkout-item-combo">含：{{ comboDetailOfOrderItem(it) }}</view>
            </view>
            <!-- 0.9.11 Bug#1：验券完成的团购商品保留展示，清晰标示已核销份数与券码 -->
            <view
              v-for="vg in verifiedGroupons"
              :key="'vg-' + vg.uid"
              class="py-1.5 border-b border-white/[0.05] last:border-0"
              :data-qa="'checkout-verified-groupon-' + vg._id"
            >
              <view class="flex items-center justify-between text-xs gap-2">
                <view class="flex items-center gap-1.5 min-w-0">
                  <text v-if="m.linkedT && vg._ownerTableId" class="text-[10px] text-[#9DA4B8] shrink-0">{{ vg._ownerTableId }}</text>
                  <text class="truncate text-[#CFD6E6]">{{ vg.name }} ×{{ vg._couponCount || vg.qty }}</text>
                  <text class="text-[9px] px-1.5 py-0.5 rounded shrink-0" style="background:rgba(82,196,138,0.14);color:#7CE0AC;">已核销 {{ vg._couponCount || vg.qty }}/{{ vg.qty }}</text>
                </view>
                <text class="font-mono-num shrink-0 text-[#8E93A4]">{{ fmt(vg.price * (vg._couponCount || vg.qty)) }}</text>
              </view>
              <view v-if="comboDetailOfOrderItem(vg)" class="text-[10px] text-[#9DA4B8] mt-0.5" style="white-space:normal;word-break:break-all;">含：{{ comboDetailOfOrderItem(vg) }}</view>
              <view v-if="vg._couponCodes && vg._couponCodes.length" class="text-[10px] text-[#7D8498] font-mono-num mt-0.5 truncate">券码：{{ vg._couponCodes.join(' · ') }}</view>
            </view>
            <!-- 0.9.6 #16 & 0.9.11 Bug#1 团购商品下方直接提供抖音/美团扫码验券操作条（两个验券按钮行为完全一致） -->
            <view v-if="unverifiedGroupons.length || verifiedGroupons.length" class="pt-2 border-t border-white/[0.06] flex items-center justify-between gap-2" data-qa="checkout-groupon-bar">
              <text class="text-[10.5px] text-[#9DA4B8] flex-1 truncate">{{ checkedGroupon ? '已选：' + checkedGroupon.name + ' · 点验券确认抵扣或另挂' : unverifiedGroupons.length ? '抖音 / 美团扫码验券（自动匹配已点团购）' : '如需继续验团购券可点右侧验券' }}</text>
              <view class="as-btn px-3 py-1.5 rounded-full btn-silver text-[11px] font-medium shrink-0 text-center" data-qa="checkout-groupon-verify-btn" @click="openCheckoutGrouponVerify()">验券</view>
            </view>
          </template>
          <view v-else class="py-4 text-center text-xs text-[#6A6E80]">所有酒水均已付清</view>
        </view>

        <view v-if="m.groupDue > 0" class="p-3.5 rounded-2xl card-crimson flex items-center justify-between gap-2">
          <view>
            <view class="text-xs font-medium text-[#F3F4F8]">① 团购套餐专段（不参与折扣）</view>
            <view class="text-[10px] text-[#8E93A4] mt-0.5">核销后立即标已付，退出不丢账 · {{ fmt(m.groupDue) }}</view>
          </view>
          <view class="as-btn px-3 py-1.5 rounded-full btn-silver text-[11px] text-center" data-qa="checkout-groupon-card-btn" @click="openCheckoutGrouponVerify()">抖音/美团验券</view>
        </view>

        <!-- 0.9.11 #14 & Bug#1 已结账 / 已核销部分明细 + 有退款权限提供「撤销 / 撤销验券」按钮 -->
        <view v-if="paidRecords.length" class="p-3.5 rounded-2xl card-metal space-y-2" data-qa="checkout-paid-section">
          <view class="text-[11px] text-[#8E93A4] flex items-center justify-between">
            <text>已结账明细（已入账）</text>
            <text class="font-mono-num">{{ paidRecords.length }} 笔</text>
          </view>
          <view
            v-for="p in paidRecords"
            :key="'paid-' + p.id"
            class="py-1.5 flex items-center justify-between gap-2 text-xs border-b border-white/[0.05] last:border-0"
            :data-qa="'checkout-paid-row-' + p.id"
          >
            <view class="min-w-0 flex-1">
              <view class="flex items-center gap-1.5 min-w-0">
                <text v-if="m.linkedT && p.tableNo" class="text-[10px] text-[#9DA4B8] shrink-0">{{ p.tableNo }}</text>
                <text class="text-[10px] px-1.5 py-0.5 rounded bg-white/[0.08] text-[#CFD6E6] shrink-0">{{ p.label }}</text>
                <text class="text-[#F3F4F8] truncate">{{ p.isCredit ? ('挂账人 ' + (p.creditStaffName || p.signer || '未知')) : p.isGroupon && p.grouponName ? p.grouponName : p.isDeposit ? '预订预收定金' : (p.receivedByName ? p.receivedByName + '收' : '已收款') }}</text>
                <text v-if="p.paidAt" class="text-[10px] text-[#6A6E80] font-mono-num shrink-0">{{ p.paidAt }}</text>
              </view>
              <view v-if="p.isGroupon && p.couponCode" class="text-[10px] text-[#8E93A4] font-mono-num mt-0.5 truncate">券码 {{ p.couponCode }}</view>
            </view>
            <view class="flex items-center gap-2 shrink-0">
              <text class="font-mono-num text-[#CFD6E6]">{{ fmt(p.netYuan) }}</text>
              <view
                v-if="hasRefundPerm && !p.isDeposit"
                class="as-btn px-2.5 py-1 rounded-full btn-dark text-[10px] text-[#E06478] text-center"
                :data-qa="'checkout-undo-btn-' + p.id"
                @click="onTapUndoPaid(p)"
              >{{ p.isCredit ? '撤销签单' : p.isGroupon ? '撤销验券' : '撤销' }}</view>
              <text v-else-if="p.isDeposit" class="text-[10px] text-[#6A6E80]">定金</text>
            </view>
          </view>
        </view>

        <!-- 0.8.0 #7 & 1.0.14 #2 & v1.1.2 #3 所有结账模式支持多活动叠加（整单 / 按单分账 / 联台合并；团购恒不参与） -->
        <view class="p-3.5 rounded-2xl card-metal space-y-2.5 text-xs">
          <view v-if="live.on" class="space-y-2 pb-2 border-b border-white/[0.06]" data-qa="checkout-promo-row">
            <view class="flex items-center justify-between gap-2">
              <view class="min-w-0 flex-1">
                <view class="flex items-center gap-1.5 min-w-0">
                  <text class="text-[#F3F4F8] font-medium truncate">活动折扣{{ c.splitMode ? '（按单分摊）' : m.linkedT ? '（联台）' : '' }}</text>
                  <text v-if="(m.promoOff + (m.linkedT ? m.linkedPromoOff : 0)) > 0" class="text-[10.5px] font-mono-num text-[#CFD6E6] shrink-0">共 −{{ fmt(m.promoOff + (m.linkedT ? m.linkedPromoOff : 0)) }}</text>
                </view>
                <view v-if="!m.appliedPromos.length && !(m.linkedT && m.linkedAppliedPromos.length) && m.autoPromoRevoked" class="text-[10px] text-[#8E93A4] mt-0.5">已撤销自动折扣 · 可手动重选</view>
              </view>
              <view class="flex items-center gap-1.5 shrink-0">
                <view
                  v-if="m.linkedT && m.linkedOrderId"
                  class="as-btn px-2.5 py-1 rounded-full btn-dark text-[10px] text-[#CFD6E6] text-center"
                  data-qa="checkout-promo-pick-link"
                  @click="openPromoPicker('link')"
                >联桌</view>
                <view
                  class="as-btn px-2.5 py-1 rounded-full text-[10.5px] text-center"
                  :class="m.appliedPromos.length ? 'btn-dark text-[#CFD6E6]' : 'btn-silver'"
                  data-qa="checkout-promo-pick"
                  @click="openPromoPicker('main')"
                >{{ m.appliedPromos.length ? (m.linkedT ? '主桌 +' : '叠加/换 ›') : '选择活动 ›' }}</view>
              </view>
            </view>

            <!-- 主桌已叠加活动列表（支持单条撤销） -->
            <view v-if="m.appliedPromos && m.appliedPromos.length" class="space-y-1.5">
              <view v-for="ap in m.appliedPromos" :key="'mp-' + ap.promoId" class="flex items-center justify-between gap-2 px-2.5 py-1.5 rounded-xl bg-white/[0.04]" :data-qa="'checkout-applied-promo-' + ap.promoId">
                <view class="flex items-center gap-1.5 min-w-0 flex-1">
                  <text v-if="m.linkedT" class="text-[9.5px] px-1 py-0.5 rounded bg-white/[0.08] text-[#9DA4B8] shrink-0">{{ m.t.id }}</text>
                  <text class="text-[9.5px] px-1.5 py-0.5 rounded shrink-0" :class="ap.auto ? 'bg-[#C4253D]/20 text-[#E06478]' : 'bg-white/[0.08] text-[#CFD6E6]'">{{ ap.auto ? '自动' : '活动' }}</text>
                  <text class="text-[#F3F4F8] truncate text-[11px]">{{ ap.name }}</text>
                  <text v-if="ap.ruleText" class="text-[10px] font-mono-num text-[#8E93A4] shrink-0">{{ ap.ruleText }}</text>
                </view>
                <view class="flex items-center gap-1.5 shrink-0">
                  <text class="text-[10.5px] font-mono-num text-[#CFD6E6]">−{{ fmt(ap.off) }}</text>
                  <view v-if="ap.canTouch" class="as-btn px-2 py-0.5 rounded-full btn-dark text-[9.5px] text-[#E06478]" :data-qa="'checkout-promo-revoke-' + ap.promoId" @click="onRevokePromo(ap.promoId, 'main')">撤</view>
                </view>
              </view>
            </view>

            <!-- 联桌已叠加活动列表 -->
            <view v-if="m.linkedT && m.linkedAppliedPromos && m.linkedAppliedPromos.length" class="space-y-1.5">
              <view v-for="ap in m.linkedAppliedPromos" :key="'lp-' + ap.promoId" class="flex items-center justify-between gap-2 px-2.5 py-1.5 rounded-xl bg-white/[0.04]">
                <view class="flex items-center gap-1.5 min-w-0 flex-1">
                  <text class="text-[9.5px] px-1 py-0.5 rounded bg-white/[0.08] text-[#9DA4B8] shrink-0">{{ m.linkedT.id }}</text>
                  <text class="text-[9.5px] px-1.5 py-0.5 rounded shrink-0" :class="ap.auto ? 'bg-[#C4253D]/20 text-[#E06478]' : 'bg-white/[0.08] text-[#CFD6E6]'">{{ ap.auto ? '自动' : '活动' }}</text>
                  <text class="text-[#F3F4F8] truncate text-[11px]">{{ ap.name }}</text>
                  <text v-if="ap.ruleText" class="text-[10px] font-mono-num text-[#8E93A4] shrink-0">{{ ap.ruleText }}</text>
                </view>
                <view class="flex items-center gap-1.5 shrink-0">
                  <text class="text-[10.5px] font-mono-num text-[#CFD6E6]">−{{ fmt(ap.off) }}</text>
                  <view v-if="ap.canTouch" class="as-btn px-2 py-0.5 rounded-full btn-dark text-[9.5px] text-[#E06478]" @click="onRevokePromo(ap.promoId, 'link')">撤</view>
                </view>
              </view>
            </view>

            <view v-if="(m.appliedPromos.length > 1 && m.canTouchPromo && !m.promoLockedReason) || (m.linkedT && m.linkedAppliedPromos.length > 1 && m.linkedCanTouchPromo && !m.linkedPromoLockedReason)" class="flex justify-end gap-3">
              <text v-if="m.appliedPromos.length > 1 && m.canTouchPromo && !m.promoLockedReason" class="text-[10px] text-[#E06478]" data-qa="checkout-promo-revoke-all" @click="onRevokePromo(undefined, 'main')">清空主单活动</text>
              <text v-if="m.linkedT && m.linkedAppliedPromos.length > 1 && m.linkedCanTouchPromo && !m.linkedPromoLockedReason" class="text-[10px] text-[#E06478]" data-qa="checkout-promo-revoke-link-all" @click="onRevokePromo(undefined, 'link')">清空联桌活动</text>
            </view>
          </view>
          <view v-if="!c.splitMode" class="flex items-center justify-between">
            <text class="text-[#8E93A4]">{{ wipeCur > 0 ? '已抹零 −' + fmt(wipeCur) : '抹零减免' }}</text>
            <view class="flex items-center gap-1.5">
              <view v-if="live.on && state.memberOn && state.canCash !== false" class="as-btn px-2.5 py-1 rounded-full btn-dark text-[10px] text-[#CFD6E6] text-center" data-qa="checkout-voucher-btn" @click="openVoucherModal()">核销代金券</view>
              <view v-if="wipeCur > 0 || m.autoWipeOff > 0" class="as-btn px-2.5 py-1 rounded-full btn-dark text-[10px] text-center" data-qa="checkout-wipe-clear" @click="clearWipe()">取消抹零</view>
              <view class="as-btn px-3 py-1 rounded-full text-[10.5px] text-center" :class="wipeCur > 0 ? 'btn-silver' : 'btn-dark'" data-qa="checkout-wipe-btn" @click="openWipeModal()">{{ wipeCur > 0 ? '改抹零' : '抹零' }}</view>
            </view>
          </view>
          <!-- 1.0.11 #9：按订单分账结算模式同步支持验券与核销会员券 -->
          <view v-else class="flex items-center justify-between gap-2 text-[11px] text-[#7D8498]">
            <text class="truncate">按单分账模式</text>
            <view class="flex items-center gap-1.5 shrink-0">
              <view class="as-btn px-2.5 py-1 rounded-full btn-silver text-[10px] text-center" data-qa="checkout-split-verify-btn" @click="openCheckoutGrouponVerify()">验券</view>
              <view v-if="live.on && state.memberOn && state.canCash !== false" class="as-btn px-2.5 py-1 rounded-full btn-dark text-[10px] text-[#CFD6E6] text-center" data-qa="checkout-split-voucher-btn" @click="openVoucherModal()">核销代金券</view>
            </view>
          </view>
          <view v-if="m.autoWipeOff > 0 && !c.splitMode" class="flex items-center justify-between text-[#CFD6E6]" data-qa="checkout-auto-wipe">
            <text>系统自动抹零</text>
            <text class="font-mono-num">−{{ fmt(m.autoWipeOff) }}</text>
          </view>
          <view v-if="m.voucherOff > 0" class="flex items-center justify-between text-[#CFD6E6]" data-qa="checkout-voucher-off">
            <text>门店代金券抵扣（不计实收）</text>
            <text class="font-mono-num">−{{ fmt(m.voucherOff) }}</text>
          </view>
          <view v-for="rv in redeemedVouchers" :key="rv.couponId" class="flex items-center justify-between text-[10.5px] text-[#8E93A4]">
            <text class="font-mono-num truncate">已核券 {{ rv.code }}（−{{ fmt(rv.discount) }}）</text>
            <text v-if="hasRefundPerm" class="text-[#E06478] shrink-0" @click="undoRedeemedVoucher(rv.couponId)">撤销</text>
          </view>
          <view v-if="m.minDiff > 0" class="flex items-center justify-between text-[#E06478]">
            <text>未达低消补差</text>
            <view class="flex items-center gap-2">
              <text class="font-mono-num">+{{ fmt(m.minDiff) }}</text>
              <view class="as-btn px-2 py-0.5 rounded-full btn-dark text-[10px] text-center" @click="state.checkout.waiveMinSpend = true">免补</view>
            </view>
          </view>
          <view v-if="m.depositDeduct > 0" class="flex justify-between text-[#CFD6E6]"><text>预订预收定金抵消</text><text class="font-mono-num">−{{ fmt(m.depositDeduct) }}</text></view>
          <view v-if="m.depositRefund > 0" class="flex justify-between text-[#E06478]"><text>定金超出消费 · 需退还客人</text><text class="font-mono-num">{{ fmt(m.depositRefund) }}</text></view>
          <view v-if="m.persistedPaid > 0" class="flex justify-between text-[#CFD6E6]"><text>本单已实收（已入账）</text><text class="font-mono-num">−{{ fmt(m.persistedPaid) }}</text></view>
        </view>
      </view>
    </scroll-view>

    <!-- #14 全新结算控制坞：现金 + 右侧金额输入框 -> 微信/支付宝金额实时联动 + 会员卡验证码扣款 + 签单 -->
    <view class="p-4 border-t border-white/[0.08] bg-[#0B0B10] space-y-2.5 k64-safe-b">
      <view class="flex items-baseline justify-between">
        <text class="text-xs text-[#8E93A4]">{{ m.groupDue > 0 ? '请先核销团购券 · 单点应收' : m.depositRefund > 0 ? '定金足够 · 结清并退余款' : cashNum > 0 ? '总应收 ' + fmt(dueNum) + ' · 减现后余' : '本笔应收' }}</text>
        <text class="font-mono-num text-2xl font-medium silver-text">{{ fmt(cashNum > 0 ? remNum : dueNum) }}</text>
      </view>

      <!-- 现金行：左「现金」确认按钮 + 右金额填写框（联台合并或按单分账时隐藏拆笔输入框防卡死） -->
      <view v-if="cashPmOn" class="k63-pay-cash-row">
        <view class="as-btn k63-pay-cash-btn" data-qa="checkout-cash-btn" @click="onTapCash()">{{ !cashier ? '现金·呼吧台' : dueNum <= 0 ? '现金结清' : '现金' }}</view>
        <view v-if="!disableCashSplit" class="k63-pay-cash-box">
          <text class="k63-pay-cash-pre font-mono-num">¥</text>
          <input
            type="digit"
            :value="cashInput"
            placeholder="填现金金额（留空全额收现）"
            placeholder-style="color:#5E667A"
            class="k63-pay-cash-in font-mono-num"
            data-qa="checkout-cash-input"
            @input="onCashInput"
          />
          <text v-if="cashInput" class="k63-pay-cash-clr" @click="cashInput = ''">✕</text>
        </view>
        <view v-else class="flex-1 text-[11px] text-[#8E93A4] truncate">
          {{ m.linkedT ? '联台合并请直接整笔结算' : '按单/分账结算请选全额渠道' }}
        </view>
      </view>

      <!-- 微信 / 支付宝（填现金后自动显示减现后的剩余金额） -->
      <view v-if="wxPmOn || aliPmOn" :class="wxPmOn && aliPmOn ? 'k63-pay-grid2' : 'space-y-2'">
        <view v-if="wxPmOn" class="as-btn k63-pay-wx font-mono-num" data-qa="checkout-wx-btn" @click="onTapChannel('wx')">微信 {{ fmt(remNum) }}</view>
        <view v-if="aliPmOn" class="as-btn k63-pay-ali font-mono-num" data-qa="checkout-ali-btn" @click="onTapChannel('ali')">支付宝 {{ fmt(remNum) }}</view>
      </view>

      <!-- 1.3.0 Slice 3 (Carbon P1-5)：自定义线下支付方式仅对有经手现金权限员工展示 -->
      <view v-if="cashier && customPosMethods.length" class="flex flex-wrap gap-2" data-qa="checkout-custom-methods">
        <view
          v-for="pm in customPosMethods"
          :key="'cpm-' + pm.id"
          class="as-btn px-3 py-2 rounded-full btn-dark border border-white/[0.12] text-[11px] text-[#E5E8F0] flex items-center gap-1"
          :data-qa="'checkout-custom-pm-' + pm.id"
          @click="openCustomPayModal(pm)"
        >
          <text>{{ pm.name }}</text>
          <text v-if="!pm.countInRev" class="text-[9px] text-[#E06478]">非实收</text>
        </view>
      </view>

      <!-- 会员卡（查余额+验证码扣款） / 签单 -->
      <view v-if="memberBtn || cashier" :class="memberBtn && cashier ? 'k63-pay-grid2' : 'space-y-2'">
        <view v-if="memberBtn" class="as-btn k63-pay-sub k63-pay-mem" data-qa="checkout-member" @click="onTapMemberPay()">会员卡扣款</view>
        <view v-if="cashier" class="as-btn k63-pay-sub" @click="onTapCredit()">签单挂账</view>
      </view>
    </view>
    </view>

    <!-- 1.0.14 #2 & v1.1.2 #3 结账页多活动叠加选择抽屉（支持主/联桌切换 + 团购恒不参加） -->
    <view v-if="promoModal" class="absolute inset-0 z-30 flex flex-col justify-end" data-qa="checkout-promo-modal">
      <view class="absolute inset-0 bg-black/80" @click="promoModal = false"></view>
      <view class="relative z-10 w-full sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-4 k63-td-tall flex flex-col overflow-hidden k64-safe-b">
        <view class="flex items-center justify-between pb-2.5 shrink-0">
          <view>
            <view class="text-sm font-semibold text-[#F4F6FA]">选择/叠加活动折扣</view>
            <view class="text-[10px] text-[#8E95A8] mt-0.5">团购套餐不参与折扣 · 允许互叠的活动按顺序折上折</view>
          </view>
          <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center" @click="promoModal = false">✕</view>
        </view>
        <view v-if="m.linkedT && m.linkedOrderId" class="grid grid-cols-2 gap-1.5 pb-2.5 shrink-0">
          <view class="as-btn py-1.5 rounded-xl text-[11px] text-center" :class="promoTabMainCls" @click="switchPromoTarget('main')">主桌 {{ m.t.id }}</view>
          <view class="as-btn py-1.5 rounded-xl text-[11px] text-center" :class="promoTabLinkCls" @click="switchPromoTarget('link')">联桌 {{ m.linkedT.id }}</view>
        </view>
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="height:0;min-height:0;">
          <view class="space-y-2 pb-4">
            <view v-if="promoLoading" class="py-10 text-center text-xs text-[#8E95A8]">正在加载可用活动...</view>
            <view v-else-if="!promoList.length" class="py-10 text-center text-xs text-[#7D8498]">暂无启用中的活动折扣，可先在「工作台 → 营销 → 活动折扣」创建</view>
            <view
              v-for="p in promoList"
              :key="p.id"
              class="p-3 rounded-2xl flex items-center justify-between gap-2.5"
              :class="promoRowCls(p)"
              :data-qa="'checkout-promo-item-' + p.id"
              @click="onPickPromo(p)"
            >
              <view class="min-w-0 flex-1 space-y-1">
                <view class="flex items-center gap-1.5 flex-wrap">
                  <text class="text-xs font-semibold text-[#F4F6FA] truncate">{{ p.name }}</text>
                  <text v-if="p.ruleText" class="px-1.5 py-0.5 rounded bg-white/[0.08] text-[10px] font-mono-num text-[#CFD6E6]">{{ p.ruleText }}</text>
                  <text v-if="p.stackWithPromo" class="px-1.5 py-0.5 rounded bg-white/[0.06] text-[9.5px] text-[#CFD6E6]">可叠加</text>
                  <text v-if="p.state === 'on' && p.auto" class="px-1.5 py-0.5 rounded bg-[#C4253D]/20 text-[9.5px] text-[#E06478]">自动参与</text>
                  <text v-else-if="p.autoApplyCashier || p.autoApplyScan" class="px-1.5 py-0.5 rounded bg-white/[0.06] text-[9.5px] text-[#9DA4B8]">自动</text>
                </view>
                <view class="text-[10px] text-[#8E95A8] truncate">{{ [p.scopeText, p.timeText].filter(Boolean).join(' · ') || '全单适用' }}</view>
                <view v-if="p.hint" class="text-[10px] text-[#E06478]">{{ p.hint }}</view>
              </view>
              <view class="shrink-0 flex items-center gap-1.5">
                <template v-if="p.state === 'on'">
                  <text class="font-mono-num text-xs text-[#E06478]">−{{ fmt(yuan(p.off || 0)) }}</text>
                  <view v-if="p.canTouch && !(promoTarget === 'link' ? m.linkedPromoOrderLocked : m.promoOrderLocked)" class="as-btn px-2.5 py-1 rounded-full btn-dark text-[10px] text-[#E06478]" @click.stop="onRevokePromo(Number(p.id), promoTarget)">撤销</view>
                </template>
                <template v-else-if="p.state === 'ok'">
                  <text class="font-mono-num text-xs text-[#CFD6E6]">−{{ fmt(yuan(p.off || 0)) }}</text>
                  <view class="as-btn px-2.5 py-1 rounded-full text-[10px]" :class="p.stackAction === 'stack' ? 'btn-vapor' : 'btn-silver'">{{ promoActionLabel(p) }}</view>
                </template>
                <text v-else-if="p.state === 'gifted'" class="text-[10.5px] text-[#CFD6E6]">已送</text>
                <text v-else class="text-[10.5px] text-[#6A6E80]">不可用</text>
              </view>
            </view>
          </view>
        </scroll-view>
      </view>
    </view>

    <!-- 0.8.0 #7 自定义抹零金额弹窗 -->
    <view v-if="wipeModal" class="k63-cfm-mask">
      <view class="absolute inset-0 bg-black/80" @click="wipeModal = false"></view>
      <view class="k63-cfm-card" data-qa="checkout-wipe-modal">
        <view class="text-sm font-semibold text-[#F3F4F8]">输入抹零金额</view>
        <view class="text-xs text-[#8E93A4]">默认填充当前付款金额个位数，确认后直接从应收扣减</view>
        <view class="k63-pay-cash-box">
          <text class="k63-pay-cash-pre font-mono-num">¥</text>
          <input
            type="digit"
            :value="wipeInput"
            :focus="wipeModal"
            placeholder="请输入要抹零的金额"
            placeholder-style="color:#5E667A"
            class="k63-pay-cash-in font-mono-num"
            data-qa="checkout-wipe-input"
            @input="onWipeInput"
          />
          <text v-if="wipeInput" class="k63-pay-cash-clr" @click="wipeInput = ''">✕</text>
        </view>
        <view class="k63-pay-grid2">
          <view class="as-btn k63-pay-sub" @click="wipeModal = false">取消</view>
          <view class="as-btn k63-pay-wx" data-qa="checkout-wipe-confirm" @click="confirmWipe()">确认抹零</view>
        </view>
      </view>
    </view>

    <!-- 1.3.0 Slice 3：自定义线下支付方式确认弹窗 -->
    <view v-if="customPayModal" class="k63-cfm-mask">
      <view class="absolute inset-0 bg-black/80" @click="customPayModal = null"></view>
      <view class="k63-cfm-card" data-qa="checkout-custom-pay-modal">
        <view class="flex items-center justify-between gap-2">
          <view class="text-sm font-semibold text-[#F3F4F8]">{{ customPayModal.name }} · 收款确认</view>
          <text v-if="!customPayModal.countInRev" class="px-2 py-0.5 rounded-full text-[9.5px] bg-[#C4253D]/20 text-[#E06478]">不计营业实收</text>
        </view>
        <view class="text-xs text-[#8E93A4]">
          业绩占比 {{ customPayModal.perfRatio }}% · {{ customPayModal.allowRefund ? '允许后续退款' : '已配置禁止退款' }}
        </view>
        <view v-if="!c.splitMode && !disableCashSplit && dueNum > 0" class="k63-pay-cash-box">
          <text class="k63-pay-cash-pre font-mono-num">¥</text>
          <input
            type="digit"
            :value="customPayInput"
            placeholder="本次收款金额"
            placeholder-style="color:#5E667A"
            class="k63-pay-cash-in font-mono-num"
            data-qa="checkout-custom-pay-input"
            @input="onCustomPayInput"
          />
          <text v-if="customPayInput" class="k63-pay-cash-clr" @click="customPayInput = ''">✕</text>
        </view>
        <view v-else class="text-xs text-[#CFD6E6] font-mono-num">本次收款金额：{{ fmt(dueNum) }}</view>
        <view class="k63-pay-grid2">
          <view class="as-btn k63-pay-sub" @click="customPayModal = null">取消</view>
          <view class="as-btn k63-pay-wx" data-qa="checkout-custom-pay-confirm" @click="doConfirmCustomPay()">确认入账</view>
        </view>
      </view>
    </view>

    <!-- 现金收款确认结账弹窗 -->
    <view v-if="cashModal" class="k63-cfm-mask">
      <view class="absolute inset-0 bg-black/80" @click="cashModal = false"></view>
      <view class="k63-cfm-card">
        <view class="text-sm font-semibold text-[#F3F4F8]">{{ cashier ? '现金收款确认结账' : '呼吧台收现金' }}</view>
        <view v-if="!cashier" class="text-xs text-[#8E93A4] font-mono-num">{{ `推给吧台收 ${m.t.id} 现金 ${fmt(dueNum)}，吧台确认入箱后才算实收` }}</view>
        <view v-else class="text-xs text-[#8E93A4]">
          {{ cashToConfirm >= dueNum ? `确认已收到客人现金 ${fmt(cashToConfirm)} 并结清 ${m.t.id} 桌？` : `确认先收现金 ${fmt(cashToConfirm)}？收完后还剩 ${fmt(dueNum - cashToConfirm)} 待结。` }}
        </view>
        <view class="k63-pay-grid2">
          <view class="as-btn k63-pay-sub" @click="cashModal = false">取消</view>
          <view class="as-btn k63-pay-wx" data-qa="checkout-cash-confirm" @click="doConfirmCash()">{{ cashier ? '确认收现' : '推给吧台' }}</view>
        </view>
      </view>
    </view>

    <!-- 现金 + 微信/支付宝混合收款确认弹窗 -->
    <view v-if="mixModal" class="k63-cfm-mask">
      <view class="absolute inset-0 bg-black/80" @click="mixModal = null"></view>
      <view class="k63-cfm-card">
        <view class="text-sm font-semibold text-[#F3F4F8]">{{ cashier ? '确认混合收款结账' : '先扫码 · 再呼吧台收现' }}</view>
        <view v-if="!cashier" class="text-xs text-[#8E93A4] font-mono-num">客人先扫{{ mixModal.label }} {{ fmt(mixModal.rem) }}，到账后自动推现金 {{ fmt(mixModal.cash) }} 给吧台收</view>
        <view v-else class="text-xs text-[#8E93A4] font-mono-num">现金 {{ fmt(mixModal.cash) }} + {{ mixModal.label }} {{ fmt(mixModal.rem) }}，合计 {{ fmt(mixModal.cash + mixModal.rem) }}，确认结清 {{ m.t.id }} 桌？</view>
        <view class="k63-pay-grid2">
          <view class="as-btn k63-pay-sub" @click="mixModal = null">取消</view>
          <view class="as-btn k63-pay-wx" data-qa="checkout-mix-confirm" @click="doConfirmMix()">{{ cashier ? '确认收款' : '亮码收款' }}</view>
        </view>
      </view>
    </view>

    <!-- 1.0.6 & 1.0.10 昨日-29 核销门店代金券 / 手机号查会员券弹窗（先核商品券转¥0，再抵代金券不计实收） -->
    <view v-if="voucherModal" class="k63-cfm-mask">
      <view class="absolute inset-0 bg-black/80" @click="voucherModal = false"></view>
      <view class="k63-cfm-card" style="max-height:80vh;display:flex;flex-direction:column;" data-qa="checkout-voucher-modal">
        <view class="flex items-center justify-between">
          <view class="text-sm font-semibold text-[#F3F4F8]">核销会员代金券 / 商品券</view>
          <view class="as-btn-c w-7 h-7 rounded-full btn-dark text-xs text-center" @click="voucherModal = false">✕</view>
        </view>
        <view class="text-[11px] text-[#8E93A4]">可输券码或输入 11 位会员手机号查券（商品券先转 ¥0 赠饮，代金券纯优惠抵扣不计实收）</view>
        <view class="flex items-center gap-2">
          <input :value="voucherCode" placeholder="输入券码（如 1K...）" placeholder-style="color:#5E667A" class="flex-1 px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.12] font-mono-num text-xs text-[#F3F4F8]" @input="onVoucherInput" />
          <view class="as-btn px-3.5 py-2 rounded-xl btn-vapor text-xs shrink-0" @click="confirmRedeemVoucher()">核销券码</view>
        </view>
        <view class="pt-2 border-t border-white/[0.08] space-y-2">
          <view class="flex items-center gap-2">
            <input type="number" :maxlength="11" :value="voucherPhone" placeholder="输入 11 位会员手机号查券" placeholder-style="color:#5E667A" class="flex-1 px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.12] font-mono-num text-xs text-[#F3F4F8]" data-qa="checkout-voucher-phone" @input="onVoucherPhoneInput" />
            <view class="as-btn px-3.5 py-2 rounded-xl btn-silver text-xs shrink-0" data-qa="checkout-voucher-search" @click="queryVoucherByPhone()">{{ voucherLoading ? '查询中' : '查券' }}</view>
          </view>
          <!-- 1.0.11 #8：代金券放前面，同券合并显示 ×N -->
          <scroll-view v-if="voucherCashList.length || voucherProdList.length" scroll-y enhanced :show-scrollbar="false" style="max-height:220px;">
            <view class="space-y-1.5">
              <view v-for="vg in voucherCashList" :key="'vc-' + vg.key" class="px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.08] flex items-center justify-between gap-2">
                <view class="min-w-0">
                  <view class="flex items-center gap-1.5">
                    <text class="px-1.5 py-0.5 rounded text-[9px] bg-[#C4253D]/25 text-[#E5687D] shrink-0">代金券</text>
                    <text class="text-xs font-medium text-[#F3F4F8] truncate">{{ vg.first.productName || '代金券' }} · 抵 {{ fmt(yuan(vg.first.faceValue || 0)) }}</text>
                    <text v-if="vg.count > 1" class="px-1.5 py-0.5 rounded-full text-[9.5px] font-mono-num bg-white/[0.1] text-[#E5E8F0] shrink-0">×{{ vg.count }}</text>
                  </view>
                  <view class="text-[10px] text-[#8E93A4] font-mono-num">{{ vg.first.code }}{{ vg.count > 1 ? (' 等 ' + vg.count + ' 张') : '' }}</view>
                </view>
                <view class="as-btn px-3 py-1 rounded-full btn-vapor text-[10.5px] shrink-0" @click="redeemVoucherGroup(vg)">抵扣</view>
              </view>
              <view v-for="pg in voucherProdList" :key="'vp-' + pg.key" class="px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.08] flex items-center justify-between gap-2">
                <view class="min-w-0 flex-1">
                  <view class="flex items-center gap-1.5">
                    <text class="px-1.5 py-0.5 rounded text-[9px] bg-white/[0.1] text-[#E5E8F0] shrink-0">商品券</text>
                    <text class="text-xs font-medium text-[#F3F4F8] truncate">{{ pg.first.productName }}</text>
                    <text v-if="pg.count > 1" class="px-1.5 py-0.5 rounded-full text-[9.5px] font-mono-num bg-white/[0.1] text-[#E5E8F0] shrink-0">×{{ pg.count }}</text>
                    <text v-if="pg.hasOptionalCombo" class="px-1.5 py-0.5 rounded text-[9px] bg-white/[0.08] text-[#CFD6E6] shrink-0">可选换品</text>
                  </view>
                  <view v-if="pg.comboSummary" class="text-[10px] text-[#9DA4B8] mt-0.5" style="white-space:normal;word-break:break-all;line-height:1.35;">含：{{ pg.comboSummary }}</view>
                  <view class="text-[10px] text-[#8E93A4] font-mono-num">{{ pg.first.code }}{{ pg.count > 1 ? (' 等 ' + pg.count + ' 张') : '' }}</view>
                </view>
                <view class="as-btn px-3 py-1 rounded-full btn-silver text-[10.5px] shrink-0" @click="redeemVoucherGroup(pg)">核销</view>
              </view>
            </view>
          </scroll-view>
          <view v-else-if="voucherQueried && !voucherLoading" class="text-[10.5px] text-[#6A6E80] text-center py-2">该手机号暂无可用商品券或代金券</view>
        </view>
        <view class="as-btn w-full py-2.5 rounded-full btn-dark text-xs text-center text-[#CFD6E6]" @click="voucherModal = false">关闭</view>
      </view>
    </view>

    <!-- 1.4.0 结账页撤销已入账记录自定义暗黑确认窗（替换系统 uni.showModal） -->
    <view v-if="undoPaidConfirm" class="k63-cfm-mask" data-qa="checkout-undo-paid-modal">
      <view class="absolute inset-0 bg-black/80" @click="undoPaidConfirm = null"></view>
      <view class="k63-cfm-card">
        <view class="text-sm font-semibold text-[#F4F6FA]">{{ undoPaidConfirm.title }}</view>
        <view class="text-xs text-[#CFD6E6] leading-relaxed">{{ undoPaidConfirm.content }}</view>
        <view class="grid grid-cols-2 gap-2 pt-1">
          <view class="as-btn py-2.5 rounded-full btn-dark text-xs text-center text-[#CFD6E6]" @click="undoPaidConfirm = null">取消</view>
          <view class="as-btn py-2.5 rounded-full btn-vapor text-xs text-center font-medium" data-qa="checkout-undo-paid-confirm" @click="doConfirmUndoPaid()">确认撤销</view>
        </view>
      </view>
    </view>

    <CouponRedeemConfirmModal
      :open="voucherConfirmOpen"
      :group="voucherConfirmGroup"
      :table-unpaid="orderWholeDueYuan"
      :min-diff="orderMinDiffYuan"
      :group-due="orderGroupDueYuan"
      :auto-wipe-off="orderAutoWipeYuan"
      :busy="voucherRedeeming || live.busy"
      @close="voucherConfirmOpen = false; voucherConfirmGroup = null"
      @confirm="onVoucherConfirmSubmit"
    />
  </view>
</template>
