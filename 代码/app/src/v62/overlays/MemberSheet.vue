<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 0.7.1 #7 #14 #15 会员储值与扣卡面板：
// - #7 充值模式直接展示完整查卡后界面；关联桌号默认本桌（可改选），业绩归属默认本桌营销（可搜索/改选）
// - #14 扣卡模式：输入手机号查余额 -> 获取 6 位短信验证码 -> 验证并扣除余额
// - #15 充值成功后即时同步当台充值订单并显示在桌台「充值」里
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { state as coreState, tmp, fmt, showToast, closeOverlay, openOverlay } from '../core'
import { live, checkoutOrderId, checkoutLost, calcCheckoutMetrics, shopCan, fetchPayMethods, memberSearch, memberPreviewPayNow, memberApplyPriceNow, tableCustomerPhone, findTableMemberCard, memberTopupNow, memberSendSms, memberPayNow, memberTxns, memberPlans, refreshTables, memberCouponsByPhone, redeemVoucherBatchNow, loadPay } from '../live'
import * as Api from '@/api/bar'
import { yuan } from '../live/shared'
import { payNormal, recordPartialTender } from '../logic/checkout'
import { scanVerifyGrouponNow } from '../logic/tables'
import { buildStaffChoices, filterStaffChoices, type StaffChoice } from '../logic/staffSearch'
import {
  type MergedCouponGroup,
  describeCouponCombo,
  filterCashierCoupons,
  mergeCoupons,
  voucherOverflowAmount,
} from '../logic/couponCombo'
import CouponRedeemConfirmModal from './CouponRedeemConfirmModal.vue'

const props = defineProps<{ mode: string; due: number; table?: string; staff?: string }>()
const mode = ref(props.mode)
const paying = computed(() => mode.value === 'pay')
const state = coreState as any

const initTable = props.table || ''
const initStaff = props.staff || state.currentStaff || '自来客'
// 1.5.0 Helium P2-4：打开弹窗即快照当前桌台的 _orderId，防止打开期间翻台误绑新订单
const initTableOrderId: number | undefined = (() => {
  if (!initTable) return undefined
  const hit = (state.tables || []).find((x: any) => x.id === initTable)
  return hit && hit._orderId ? Number(hit._orderId) : undefined
})()

const staff = ref<string>(initStaff === '未认领' ? (state.currentStaff || '自来客') : initStaff)
const staffQuery = ref<string>('')
const showStaffDrop = ref<boolean>(false)
const staffChoices = computed<StaffChoice[]>(() => buildStaffChoices(state.staffOptions || [], state.staffList || []))
const filteredStaff = computed<StaffChoice[]>(() => filterStaffChoices(staffChoices.value, staffQuery.value))
const selectedStaffChoice = computed<StaffChoice | null>(() => staffChoices.value.find((c) => c.name === staff.value) || null)
const staffDisplayText = computed(() => {
  if (showStaffDrop.value) return staffQuery.value
  const hit = selectedStaffChoice.value
  if (!hit || hit.isWalkIn) return '自来客'
  return `${hit.code} · ${hit.name}`
})

const tableSel = ref<string>(initTable)
const showCustomAmt = ref<boolean>(false)
const pickedPresetIdx = ref<number>(-1)

// 演示模式内置会员卡（便于评审台直接体验 #7 / #14 / #15 全流程）
function ensureDemoCards(): any[] {
  if (!Array.isArray(state._demoMembers)) {
    state._demoMembers = [
      { id: 101, phone: '13800138842', name: '林先生', principal: 2000, gift: 300, balance: 2300, totalTopup: 2000 },
      { id: 102, phone: '13900139001', name: '陈小姐', principal: 1000, gift: 100, balance: 1100, totalTopup: 1000 },
    ]
  }
  return state._demoMembers
}

const showTx = ref(false)
const txns = ref<any[]>([])
const confirmId = ref(0)
async function loadTx() { txns.value = live.on && picked.value ? await memberTxns(picked.value.id) : [] }
async function toggleTx() { showTx.value = !showTx.value; confirmId.value = 0; if (showTx.value) await loadTx() }

const q = ref('')
const cards = ref<any[]>([])
const picked = ref<any>(null)
const searched = ref(false)
const name = ref('')
const amount = ref('')
const gift = ref('')
const method = ref('wx')
const topupMethods = ref<{ key: string; id?: number; legacyMethod: number; label: string }[]>([
  { key: 'wx', legacyMethod: 1, label: '微信' },
  { key: 'ali', legacyMethod: 2, label: '支付宝' },
  { key: 'cash', legacyMethod: 3, label: '现金' },
])
const selectedTopupOpt = computed(() =>
  topupMethods.value.find((m) => m.key === method.value) || topupMethods.value[0] || { key: 'wx', legacyMethod: 1, label: '微信' },
)
// 1.0.10 昨日-24：后台仅办卡模式（不充值，默认 V0，支持填写实体卡号；仅管理员/店主可选高阶等级）
const cardOnlyMode = ref(false)
const openCardNo = ref('')
const openLevelCode = ref('V0')
const levelOpts = ref<{ levelCode: string; name: string }[]>([{ levelCode: 'V0', name: 'V0 会员' }])
const canPickHighLevel = computed(() => !live.on || shopCan())
const openLevelChoices = computed(() =>
  canPickHighLevel.value ? levelOpts.value : [{ levelCode: 'V0', name: 'V0 会员' }],
)
// 1.0.10 昨日-29（5AA）+ rc2 P0-4 + 1.0.13 #5 #6 #9 #10：会员卡扣款模式内置礼券（合并 ×N、多张数量确认、可选套餐换品、防切卡串号与连点）
const payCoupons = ref<any[]>([])
const payCouponPhone = ref<string>('')
const payCouponsLoading = ref(false)
const redeemingBusy = ref(false)
const payCouponConfirmOpen = ref(false)
const payCouponConfirmGroup = ref<MergedCouponGroup | null>(null)
const payCouponConfirmSnapOid = ref<number>(0)
const payCouponConfirmCardId = ref<number>(0)
let couponSeq = 0
let userInteractedSearch = false
const payProductCoupons = computed<MergedCouponGroup[]>(() =>
  mergeCoupons(payCoupons.value.filter((x: any) => Number(x.couponType || 1) !== 2), state.menu || []),
)
const payVoucherCoupons = computed<MergedCouponGroup[]>(() =>
  mergeCoupons(payCoupons.value.filter((x: any) => Number(x.couponType || 1) === 2), state.menu || []),
)
async function loadPayCoupons(overridePhone?: string) {
  if (!live.on || !paying.value) { couponSeq++; payCoupons.value = []; payCouponPhone.value = ''; payCouponsLoading.value = false; return }
  const targetCardId = picked.value && picked.value.id ? Number(picked.value.id) : 0
  const pickedPhone = picked.value && /^1\d{10}$/.test(String(picked.value.phone || '')) ? String(picked.value.phone) : ''
  const raw = String(overridePhone != null ? overridePhone : (pickedPhone || payCouponPhone.value)).replace(/\D/g, '').trim()
  const hasFull = /^1\d{10}$/.test(raw)
  if (!hasFull && !targetCardId) { couponSeq++; payCoupons.value = []; payCouponPhone.value = ''; payCouponsLoading.value = false; return }
  const seq = ++couponSeq
  payCouponPhone.value = hasFull ? raw : ''
  payCouponsLoading.value = true
  try {
    const list = await memberCouponsByPhone(hasFull ? raw : '', targetCardId || undefined)
    if (seq !== couponSeq) return
    if (targetCardId > 0 && (!picked.value || Number(picked.value.id) !== targetCardId)) return
    payCoupons.value = filterCashierCoupons(list || [])
  } finally {
    if (seq === couponSeq) payCouponsLoading.value = false
  }
}
async function applyPayVoucherCodes(codes: string[], confirmOverflow: boolean, snapOid: number, snapCardId: number) {
  if (!codes.length || live.busy || redeemingBusy.value) return
  if (live.on && (checkoutLost() || checkoutOrderId() !== snapOid)) {
    showToast('当前结账单已变更，请重新确认后再核销', true)
    return
  }
  if (snapCardId > 0 && (!picked.value || Number(picked.value.id) !== snapCardId)) {
    showToast('当前会员卡已切换，请重新核对后再抵扣', true)
    return
  }
  redeemingBusy.value = true
  try {
    const res = await redeemVoucherBatchNow(codes, confirmOverflow)
    if (res) {
      payCouponConfirmOpen.value = false
      payCouponConfirmGroup.value = null
      if ((res as any).autoSettled || (res as any).keptOpenSettled) return
      await refreshPayPreview()
      await loadPayCoupons()
    }
  } finally {
    redeemingBusy.value = false
  }
}
async function applyPayProductCodes(
  codes: string[],
  itemPicks: any[] | undefined,
  groupPicks: { groupIndex: number; productIds: number[] }[] | undefined,
  snapOid: number,
  snapCardId: number,
) {
  if (!codes.length || live.busy || redeemingBusy.value) return
  if (live.on && (checkoutLost() || checkoutOrderId() !== snapOid)) {
    showToast('当前结账单已变更，请重新确认后再核销', true)
    return
  }
  if (snapCardId > 0 && (!picked.value || Number(picked.value.id) !== snapCardId)) {
    showToast('当前会员卡已切换，请重新核对后再核销', true)
    return
  }
  redeemingBusy.value = true
  try {
    const tid = String(state.activeTableId || initTable || '')
    if (!tid) return
    const ok = await scanVerifyGrouponNow(tid, String(codes[0]), undefined, undefined, true, true, {
      codes: codes.length > 1 ? codes : undefined,
      itemPicks: itemPicks && itemPicks.length ? itemPicks : undefined,
      groupPicks: groupPicks && groupPicks.length ? groupPicks : undefined,
      orderId: live.on && snapOid > 0 ? snapOid : undefined,
    })
    if (ok) {
      payCouponConfirmOpen.value = false
      payCouponConfirmGroup.value = null
      await loadPay().catch(() => {})
      await refreshPayPreview()
      await loadPayCoupons()
    }
  } finally {
    redeemingBusy.value = false
  }
}
async function redeemPayCouponGroup(g: MergedCouponGroup) {
  if (!g || !g.first || !g.codes.length || live.busy || redeemingBusy.value) return
  const snapOid = live.on ? checkoutOrderId() : 0
  const snapCardId = picked.value && picked.value.id ? Number(picked.value.id) : 0
  if (g.couponType === 2) {
    if (payVoucherCapYuan.value <= 0) {
      return showToast('本单可抵扣非低消应付为 ¥0，无需再抵扣代金券', true)
    }
    const over = voucherOverflowAmount(Number(g.first.faceValue || 0), 1, payVoucherCapYuan.value)
    const willAutoSettle = payMinDiffYuan.value <= 0 && payGroupDueYuan.value <= 0 && payVoucherCapYuan.value > 0 && yuan(Number(g.first.faceValue || 0)) >= payVoucherCapYuan.value
    if (g.count > 1 || over > 0 || willAutoSettle) {
      payCouponConfirmSnapOid.value = snapOid
      payCouponConfirmCardId.value = snapCardId
      payCouponConfirmGroup.value = g
      payCouponConfirmOpen.value = true
      return
    }
    await applyPayVoucherCodes([g.codes[0]], false, snapOid, snapCardId)
    return
  }
  if (g.count > 1 || g.hasOptionalCombo) {
    payCouponConfirmSnapOid.value = snapOid
    payCouponConfirmCardId.value = snapCardId
    payCouponConfirmGroup.value = g
    payCouponConfirmOpen.value = true
    return
  }
  await applyPayProductCodes([g.codes[0]], undefined, undefined, snapOid, snapCardId)
}
async function onPayCouponConfirmSubmit(payload: { qty: number; codes: string[]; confirmOverflow: boolean; itemPicks?: any[]; groupPicks?: { groupIndex: number; productIds: number[] }[] }) {
  const g = payCouponConfirmGroup.value
  if (!g) return
  if (g.couponType === 2) {
    await applyPayVoucherCodes(payload.codes, payload.confirmOverflow, payCouponConfirmSnapOid.value, payCouponConfirmCardId.value)
  } else {
    await applyPayProductCodes(payload.codes, payload.itemPicks, payload.groupPicks, payCouponConfirmSnapOid.value, payCouponConfirmCardId.value)
  }
}

// 1.0.10 今日-14（4A）：充值赠商品券后的独立双幂等验券出单确认弹窗
const topupRedeemOpen = ref(false)
const topupRedeemCoupons = ref<any[]>([])
const topupRedeemTxnId = ref<number>(0)
const topupRedeemTable = ref<string>('')
const topupRedeemBusy = ref(false)
const seatedTables = computed<{ tid: string; orderId: number }[]>(() => {
  const out: { tid: string; orderId: number }[] = []
  ;(state.tables || []).forEach((t: any) => {
    if (!t || t.status === 'empty' || !Array.isArray(t.subBills)) return
    const openSb = t.subBills.find((sb: any) => sb && sb._orderId && !sb._settled)
    if (openSb) out.push({ tid: String(t.id), orderId: Number(openSb._orderId) })
  })
  return out
})
function skipTopupRedeem() {
  topupRedeemOpen.value = false
  topupRedeemCoupons.value = []
  showToast('赠送商品券已存至会员券包，可随时核销')
  if (tableSel.value) {
    state.activeTableId = tableSel.value
    state.tdTargetTab = 1
    openOverlay('TableDetailSheet')
  }
}
async function confirmTopupRedeem() {
  if (topupRedeemBusy.value || !topupRedeemCoupons.value.length) return
  const target = seatedTables.value.find((x) => x.tid === topupRedeemTable.value)
  if (!target || !target.orderId) {
    return showToast('请先选择已开台的桌台，或点击「暂不核销」留存券包', true)
  }
  topupRedeemBusy.value = true
  let okCnt = 0
  let failMsg = ''
  try {
    for (const cp of topupRedeemCoupons.value) {
      try {
        await Api.scanVerifyGroupon({
          orderId: target.orderId,
          code: String(cp.code),
          requestId: `tpr-${topupRedeemTxnId.value}-${cp.id}`,
        })
        okCnt++
      } catch (e: any) {
        if (!failMsg) failMsg = (e && e.message) || '部分商品券核销失败'
      }
    }
    await refreshTables().catch(() => {})
    topupRedeemOpen.value = false
    topupRedeemCoupons.value = []
    if (okCnt > 0 && !failMsg) {
      showToast(`已验掉 ${okCnt} 张充值赠券并出单至 ${target.tid} 桌`)
    } else if (okCnt > 0) {
      showToast(`已出单 ${okCnt} 张，其余留存券包（${failMsg}）`, true)
    } else {
      showToast(`验券未成功，券保留在会员券包中（${failMsg}）`, true)
    }
    state.activeTableId = target.tid
    state.tdTargetTab = 0
    openOverlay('TableDetailSheet')
  } finally {
    topupRedeemBusy.value = false
  }
}

// #14 短信验证码状态（体验期返回 6 位测试码）
const smsCode = ref('')
const smsHint = ref('')
const smsSec = ref(0)
let smsTimer: ReturnType<typeof setInterval> | null = null
onUnmounted(() => { if (smsTimer) clearInterval(smsTimer); smsTimer = null })

function startSmsCountdown() {
  smsSec.value = 60
  if (smsTimer) clearInterval(smsTimer)
  smsTimer = setInterval(() => {
    smsSec.value -= 1
    if (smsSec.value <= 0 && smsTimer) {
      clearInterval(smsTimer)
      smsTimer = null
    }
  }, 1000)
}

async function requestSmsCode() {
  if (!picked.value || (!picked.value.id && !picked.value.phone)) return showToast('请先输入手机号查卡', true)
  if (smsSec.value > 0) return
  if (live.on) {
    const rawPh = String(picked.value.phone || '')
    const fullPh = /^1\d{10}$/.test(rawPh) ? rawPh : ''
    const res = await memberSendSms(fullPh, 'member_pay', picked.value.id || undefined)
    if (!res) return
    smsHint.value = res.mockCode || ''
    startSmsCountdown()
    showToast(res.mockCode ? `验证码已发送（体验测试码 ${res.mockCode}）` : '验证码已发送')
    return
  }
  const code = String(Math.floor(100000 + Math.random() * 900000))
  smsHint.value = code
  startSmsCountdown()
  showToast(`验证码已发送（体验测试码 ${code}）`)
}

const presets = ref<any[]>([
  { principal: 200, gift: 0, giftCoupons: [] },
  { principal: 500, gift: 50, giftCoupons: [] },
  { principal: 1000, gift: 150, giftCoupons: [{ productId: 1, productName: '招牌精酿', quantity: 2, validDays: 30 }] },
  { principal: 2000, gift: 400, giftCoupons: [{ productId: 2, productName: '威士忌单杯', quantity: 3, validDays: 90 }] },
])
const ratioPlans = ref<any[]>([])
const matchedRatioPlan = computed<any>(() => {
  if (!showCustomAmt.value || pri.value <= 0 || !ratioPlans.value.length) return null
  return ratioPlans.value.find((p: any) => pri.value >= (Number(p.minAmount) || 0) && (p.maxAmount == null || pri.value <= Number(p.maxAmount))) || null
})
const selectedPresetCoupons = computed<any[]>(() => {
  if (showCustomAmt.value || pickedPresetIdx.value < 0) return []
  const p = presets.value[pickedPresetIdx.value]
  return p && Array.isArray(p.giftCoupons) ? p.giftCoupons : []
})
const selectedPresetTemplates = computed<any[]>(() => {
  if (showCustomAmt.value || pickedPresetIdx.value < 0) return []
  const p = presets.value[pickedPresetIdx.value]
  return p && Array.isArray(p.giftTemplates) ? p.giftTemplates : []
})
const selectedPresetPoints = computed<number>(() => {
  if (showCustomAmt.value || pickedPresetIdx.value < 0) return 0
  const p = presets.value[pickedPresetIdx.value]
  return p ? Number(p.giftPoints || 0) : 0
})
const autoPhoneHint = ref<string>('')
onMounted(async () => {
  const targetTid = initTable || (paying.value ? String(state.activeTableId || '') : '')
  if (live.on) {
    try { const p: any = refreshTables(); if (p && p.catch) p.catch(() => {}) } catch (e) {}
    fetchPayMethods('pos_topup').then((pms) => {
      // Carbon P1-5：合法空数组 [] 必须覆盖，避免全关充卡方式时误退回硬编码按钮
      if (Array.isArray(pms)) {
        topupMethods.value = pms.map((pm) => ({
          key: pm.builtin ? pm.code : ('pm_' + pm.id),
          id: pm.id,
          legacyMethod: pm.legacyMethod,
          label: pm.name,
        }))
        if (!topupMethods.value.some((x) => x.key === method.value)) {
          method.value = topupMethods.value[0] ? topupMethods.value[0].key : ''
        }
      }
    }).catch(() => {})
    const allPlans = await memberPlans()
    const allowed = allPlans.filter((p: any) => p.allowCashier !== false || p.allowWaiter !== false)
    presets.value = allowed.filter((p: any) => p.presetType !== 2 && p.principal > 0)
    ratioPlans.value = allowed.filter((p: any) => p.presetType === 2)
    Api.getMemberLevels().then((lvs) => {
      if (Array.isArray(lvs) && lvs.length) {
        levelOpts.value = lvs.map((x: any) => ({ levelCode: x.levelCode || 'V0', name: x.name || x.levelCode || 'V0' }))
      }
    }).catch(() => {})
    // 0.9.5 #8 开台/预订留了完整 11 位手机号：店主自动带号、店员按单号查卡（号码不下发，严守 P0-4）；仅 4 位尾号只做提示不猜卡
    if (targetTid) {
      const tc = tableCustomerPhone(targetTid, state.activeSubBillIdx || 0)
      if (tc.phone) q.value = tc.phone
      if (tc.hasPhone) {
        const card = await findTableMemberCard(targetTid, state.activeSubBillIdx || 0)
        // Helium F17：若异步查卡期间用户已手动输入/查卡/选卡，禁止旧初始化回包覆盖用户输入
        if (userInteractedSearch) return
        if (card) {
          picked.value = card
          cards.value = [card]
          searched.value = true
          name.value = card.name || ''
          if (card.phone && /^1\d{10}$/.test(String(card.phone))) q.value = String(card.phone)
          autoPhoneHint.value = paying.value ? '已自动带出本桌会员卡，可直接验证码扣款' : '已自动带出本桌会员信息'
          syncPayAmtDefault()
          await refreshPayPreview()
          if (paying.value) loadPayCoupons(card.phone && /^1\d{10}$/.test(String(card.phone)) ? String(card.phone) : q.value)
        } else if (tc.phone) {
          searched.value = true
          autoPhoneHint.value = '已自动填入本桌客人手机号'
        } else if (tc.tail) {
          autoPhoneHint.value = `本桌已登记手机号（尾号 ${tc.tail}），尚未开通会员卡`
        }
      } else if (tc.tail) {
        autoPhoneHint.value = `本桌仅登记尾号 ${tc.tail}，请核对并输入完整 11 位手机号查卡`
      }
    }
    if (paying.value && !picked.value) {
      await refreshPayPreview()
    }
  } else if (targetTid) {
    const tbl = (state.tables || []).find((x: any) => x.id === targetTid)
    const rp = String((tbl && tbl.reservePhone) || '').replace(/\D/g, '')
    if (/^1\d{10}$/.test(rp)) {
      q.value = rp
      await search()
      autoPhoneHint.value = picked.value ? '已自动带出本桌会员卡' : '已自动填入本桌客人手机号'
    } else if (tbl && tbl._tail) {
      autoPhoneHint.value = `本桌仅登记尾号 ${tbl._tail}，请输完整手机号查卡`
    }
  }
})

const presetGridCls = computed(() => 'grid-cols-2')
function pickPreset(p: any, idx: number) {
  pickedPresetIdx.value = idx
  showCustomAmt.value = false
  amount.value = String(p.principal)
  gift.value = p.gift > 0 ? String(p.gift) : ''
}
function toggleCustomAmt() {
  showCustomAmt.value = !showCustomAmt.value
  if (showCustomAmt.value) {
    pickedPresetIdx.value = -1
  }
}
const val = (e: any) => String((e && e.detail && e.detail.value) || '')
const fullPhone = computed(() => /^1\d{10}$/.test(q.value.trim()))
const pri = computed(() => Number(amount.value) || 0)
const gif = computed(() => Number(gift.value) || 0)
// 0.8.0 #13 & 1.0.5 Batch 4A & 1.5.0 #3/#4（会员价 + 四桶限卡 + 等级扣款顺序 + 手填扣本金/扣赠金实时联动）
const payAmtInput = ref<string>('')
const payPreview = ref<any>(null)
const fromPrincipalInput = ref<string>('')
const fromGiftInput = ref<string>('')
const manualSplitEdited = ref<boolean>(false)
const previewPending = ref<boolean>(false)
const previewError = ref<boolean>(false)
const previewTargetFen = ref<number | null>(null)
let previewSeq = 0
let splitEditGen = 0
let amtPreviewTimer: ReturnType<typeof setTimeout> | null = null
function cancelAmtPreviewTimer() {
  if (amtPreviewTimer) {
    clearTimeout(amtPreviewTimer)
    amtPreviewTimer = null
  }
  // 1.5.0 Carbon P1-5 R2：递增 previewSeq 同步作废已在途旧 refreshPayPreview 回包，杜绝切卡或防抖期旧包覆写用户输入
  previewSeq++
  previewPending.value = false
}
onUnmounted(() => {
  sheetUnmounted = true
  cancelAmtPreviewTimer()
  rollbackAutoDiscountIfUnpaid()
})

function fenToStr(f: number): string {
  const safe = Math.max(0, Math.round(Number(f) || 0))
  return safe % 100 === 0 ? String(safe / 100) : (safe / 100).toFixed(2).replace(/0$/, '')
}
function yuanToFen(s: string): number {
  const n = Number(s)
  if (!Number.isFinite(n)) return -1
  return Math.round(n * 100)
}
function computeLocalOptimisticSplit(tFen: number): [number, number] {
  if (!picked.value || tFen <= 0) return [0, 0]
  const pAvail = Math.max(0, Math.round((Number(picked.value.principal) || 0) * 100))
  const gAvail = Math.max(0, Math.round((Number(picked.value.gift) || 0) * 100))
  const dm = Number((payPreview.value && payPreview.value.deductMode) || 1)
  if (dm === 2) {
    const g = Math.min(gAvail, tFen)
    return [Math.min(pAvail, tFen - g), g]
  }
  if (dm === 3 && pAvail + gAvail > 0) {
    const pMin = Math.max(0, tFen - gAvail)
    const pMax = Math.min(tFen, pAvail)
    // 1.5.3 #3（Carbon P2-3）：会员按比例扣余额默认直接向上进位到整元（精确整数向上除法与后端严格一致），再钳位至 [pMin, pMax]
    const totalBal = pAvail + gAvail
    const den = totalBal * 100
    const num = tFen * pAvail
    let ceilYuan = 0
    if (num > 0) {
      ceilYuan = num <= Number.MAX_SAFE_INTEGER - den
        ? Math.floor((num + den - 1) / den) * 100
        : Math.ceil((tFen / totalBal) * (pAvail / 100)) * 100
    }
    const p = Math.max(pMin, Math.min(pMax, ceilYuan))
    return [p, tFen - p]
  }
  const p = Math.min(pAvail, tFen)
  return [p, Math.min(gAvail, tFen - p)]
}
function syncSplitFromPreview(res: any, targetYuan?: number) {
  manualSplitEdited.value = false
  if (live.on && res && res.maxPayable > 0 && !res.rejectReason) {
    fromPrincipalInput.value = fenToStr(Number(res.defaultFromPrincipal || 0))
    fromGiftInput.value = fenToStr(Number(res.defaultFromGift || 0))
    return
  }
  if (!live.on && picked.value) {
    const tFen = Math.max(0, Math.round((targetYuan != null ? targetYuan : maxTake.value) * 100))
    const [pFen, gFen] = computeLocalOptimisticSplit(tFen)
    fromPrincipalInput.value = fenToStr(pFen)
    fromGiftInput.value = fenToStr(gFen)
    return
  }
  fromPrincipalInput.value = ''
  fromGiftInput.value = ''
}
async function refreshPayPreview(overrideAmountFen?: number | null, reqSplitGen?: number) {
  if (!live.on || !paying.value) {
    cancelAmtPreviewTimer()
    payPreview.value = null
    previewError.value = false
    previewTargetFen.value = null
    return
  }
  const seq = ++previewSeq
  const baseSplitGen = reqSplitGen != null ? reqSplitGen : splitEditGen
  previewPending.value = true
  // Helium P2-B：若存在在途回滚（如 onPhoneInput/pick 刚触发解绑），先等回滚落库再拉预览，杜绝旧绑卡快照竞态
  if (inflightRollback) {
    await inflightRollback
    if (seq !== previewSeq || sheetUnmounted) return
  }
  const res = await memberPreviewPayNow(picked.value ? picked.value.id : null, overrideAmountFen != null ? overrideAmountFen : null)
  if (seq !== previewSeq) return
  previewPending.value = false
  // 1.5.0 Helium P1-4：预览请求失败时严禁清空 payPreview 回退无四桶约束模式，置 previewError 禁止盲提交
  if (!res) {
    previewError.value = true
    return
  }
  previewError.value = false
  payPreview.value = res
  const resolvedFen = overrideAmountFen != null ? overrideAmountFen : Math.max(0, Number(res.maxPayable || 0))
  previewTargetFen.value = resolvedFen
  if (!picked.value || (autoAppliedCardId.value > 0 && Number(picked.value.id) !== autoAppliedCardId.value)) {
    const needRefetch = autoAppliedCardId.value > 0
    await rollbackAutoDiscountIfUnpaid()
    // Helium R2 P1：切卡回滚解绑后必须重拉最新预览，防止界面残留旧卡折扣与阻断新卡自动勾选
    if (needRefetch && !sheetUnmounted && seq === previewSeq) {
      await refreshPayPreview(overrideAmountFen, reqSplitGen)
      return
    }
  }
  if (picked.value) {
    const curCardId = Number(picked.value.id)
    if (overrideAmountFen == null) {
      syncPayAmtDefault()
      syncSplitFromPreview(res)
      // 1.6.0 #14（L3 双审全量加固）：默认自动勾选须同时满足：可切换 + 可扣额度 > 0 + 不误摘已核销满减代金券 + 实际可省 > 0（不空写库）
      const eligibleForAuto = res.canToggleMemberDiscount !== false
        && Number(res.maxPayable || 0) > 0
        && !res.wouldDropVoucher
        && Number(res.potentialMemberPriceOff || 0) > 0
      const boundId = Number(res.memberPriceCardId || 0)
      const canReplaceBound = !boundId || (autoAppliedCardId.value > 0 && boundId === autoAppliedCardId.value)
      if (eligibleForAuto && boundId !== curCardId && canReplaceBound && userUncheckedCardId.value !== curCardId && !discountToggling.value) {
        const myOp = ++discountOpSeq
        discountToggling.value = true
        discountAutoBlockedMsg.value = ''
        const ok = await memberApplyPriceNow(curCardId, {
          silent: true,
          onError: (m) => { if (myOp === discountOpSeq && !sheetUnmounted) discountAutoBlockedMsg.value = m },
        })
        discountToggling.value = false
        if (ok) {
          // Helium P1-6 + Carbon P0-4：若请求在途期间弹窗已关闭或已切到其他卡，立即入队强制回滚杜绝鬼影绑卡；若已切新卡则回滚后自动重刷
          if (sheetUnmounted || !picked.value || Number(picked.value.id) !== curCardId || myOp !== discountOpSeq) {
            if (!paidInSession.value) {
              autoAppliedCardId.value = 0
              enqueueForcedUnbind().then(() => {
                if (!sheetUnmounted && picked.value) refreshPayPreview()
              })
            }
            return
          }
          autoAppliedCardId.value = curCardId
          if (seq === previewSeq) {
            await refreshPayPreview()
          }
        }
        return
      }
      // 若此前为卡 A 自动套了折扣，现切换到无折扣/不可自动套用的卡 B，立即强制撤回卡 A 的临时折扣，防串卡享受他人折扣
      if (!eligibleForAuto && autoAppliedCardId.value > 0 && boundId === autoAppliedCardId.value && boundId !== curCardId && !discountToggling.value) {
        const myOp = ++discountOpSeq
        discountToggling.value = true
        const ok = await memberApplyPriceNow(null, { silent: true, force: true })
        discountToggling.value = false
        if (ok) {
          autoAppliedCardId.value = 0
          if (!sheetUnmounted && picked.value && Number(picked.value.id) === curCardId && myOp === discountOpSeq && seq === previewSeq) {
            await refreshPayPreview()
          }
        }
        return
      }
      return
    }
    // 1.5.0 Helium P1-4 + Carbon P1-5：若在途期间用户已手填合法拆扣且仍在最新 [minPrincipal, maxPrincipal] 内，保留用户手填不覆盖
    if (manualSplitEdited.value && splitEditGen > baseSplitGen && !res.rejectReason) {
      const pFen = fromPrincipalInput.value.trim() === '' ? 0 : yuanToFen(fromPrincipalInput.value)
      const gFen = fromGiftInput.value.trim() === '' ? 0 : yuanToFen(fromGiftInput.value)
      const minP = res.minPrincipal != null ? Number(res.minPrincipal) : 0
      const maxP = res.maxPrincipal != null ? Number(res.maxPrincipal) : resolvedFen
      if (pFen >= 0 && gFen >= 0 && pFen + gFen === resolvedFen && pFen >= minP && pFen <= maxP) {
        return
      }
    }
    syncSplitFromPreview(res, overrideAmountFen / 100)
  }
}
const deductModeLabel = computed(() => {
  const m = Number((payPreview.value && payPreview.value.deductMode) || 1)
  if (m === 2) return '优先赠送'
  if (m === 3) return '按余额比例'
  return '优先本金'
})
function onPayAmtChange(rawStr: string) {
  payAmtInput.value = rawStr
  manualSplitEdited.value = false
  cancelAmtPreviewTimer()
  const raw = Number(rawStr)
  if (!picked.value || !Number.isFinite(raw) || raw <= 0) {
    fromPrincipalInput.value = ''
    fromGiftInput.value = ''
    if (live.on && picked.value && !payPreview.value) {
      refreshPayPreview(0)
    }
    return
  }
  const reqFen = Math.round(raw * 100)
  if (!live.on) {
    syncSplitFromPreview(null, Math.min(maxTake.value, reqFen / 100))
    return
  }
  if (reqFen > Math.round(maxTake.value * 100)) {
    if (!payPreview.value) {
      refreshPayPreview(0)
    }
    return
  }
  // 1.5.0 Carbon P1-5：按键瞬间先做本地预拆算消除 150ms+RTT 红字闪烁，随后以服务端四桶预览为准
  const [optP, optG] = computeLocalOptimisticSplit(reqFen)
  fromPrincipalInput.value = fenToStr(optP)
  fromGiftInput.value = fenToStr(optG)
  previewPending.value = true
  const snapGen = splitEditGen
  amtPreviewTimer = setTimeout(() => {
    amtPreviewTimer = null
    refreshPayPreview(reqFen, snapGen)
  }, 150)
}
function pickFullPayAmt() {
  cancelAmtPreviewTimer()
  payAmtInput.value = String(maxTake.value)
  manualSplitEdited.value = false
  if (live.on) {
    const tFen = Math.round(maxTake.value * 100)
    const [optP, optG] = computeLocalOptimisticSplit(tFen)
    fromPrincipalInput.value = fenToStr(optP)
    fromGiftInput.value = fenToStr(optG)
    refreshPayPreview(tFen, splitEditGen)
  } else {
    syncSplitFromPreview(null, maxTake.value)
  }
}
function onFromPrincipalInput(rawStr: string) {
  fromPrincipalInput.value = rawStr
  manualSplitEdited.value = true
  splitEditGen++
  const tFen = Math.round(take.value * 100)
  const pFen = yuanToFen(rawStr)
  if (pFen >= 0 && pFen <= tFen) {
    fromGiftInput.value = fenToStr(tFen - pFen)
  }
}
function onFromGiftInput(rawStr: string) {
  fromGiftInput.value = rawStr
  manualSplitEdited.value = true
  splitEditGen++
  const tFen = Math.round(take.value * 100)
  const gFen = yuanToFen(rawStr)
  if (gFen >= 0 && gFen <= tFen) {
    fromPrincipalInput.value = fenToStr(tFen - gFen)
  }
}
const splitMinP = computed(() => (live.on && payPreview.value && payPreview.value.minPrincipal != null ? Number(payPreview.value.minPrincipal) : 0))
const splitMaxP = computed(() => {
  if (live.on && payPreview.value && payPreview.value.maxPrincipal != null) return Number(payPreview.value.maxPrincipal)
  const tFen = Math.round(take.value * 100)
  const pAvail = picked.value ? Math.round((Number(picked.value.principal) || 0) * 100) : 0
  return Math.min(tFen, pAvail)
})
const splitValidationError = computed(() => {
  if (!picked.value || maxTake.value <= 0 || take.value <= 0 || payAmtOver.value) return ''
  if (live.on && previewError.value) return '扣款限额预览失败，请重选会员卡或稍后重试'
  const tFen = Math.round(take.value * 100)
  const pFen = fromPrincipalInput.value.trim() === '' ? 0 : yuanToFen(fromPrincipalInput.value)
  const gFen = fromGiftInput.value.trim() === '' ? 0 : yuanToFen(fromGiftInput.value)
  if (pFen < 0 || gFen < 0) return '扣本金与扣赠送金额不能为负数'
  if (pFen + gFen !== tFen) return `扣本金与扣赠送之和须等于本次扣款 ${fmt(take.value)}`
  const pAvail = Math.round((Number(picked.value.principal) || 0) * 100)
  const gAvail = Math.round((Number(picked.value.gift) || 0) * 100)
  if (pFen > pAvail) return `扣本金超出卡内本金余额（可用 ${fmt(picked.value.principal)}）`
  if (gFen > gAvail) return `扣赠送超出卡内赠送余额（可用 ${fmt(picked.value.gift)}）`
  if (live.on && !previewPending.value && payPreview.value && !payPreview.value.rejectReason
      && (previewTargetFen.value == null || previewTargetFen.value === tFen)) {
    if (pFen < splitMinP.value || pFen > splitMaxP.value) {
      return `按本单限卡规则，扣本金须在 ${fmt(splitMinP.value / 100)} ~ ${fmt(splitMaxP.value / 100)} 之间`
    }
  }
  return ''
})
const effDue = computed(() => {
  if (live.on && payPreview.value && payPreview.value.due != null) {
    return Math.round(Number(payPreview.value.due)) / 100
  }
  return Number(props.due) || 0
})
const ckMetrics = computed<any>(() => (paying.value && live.on ? calcCheckoutMetrics() : null))
const payMinDiffYuan = computed<number>(() => Math.max(0, Number((ckMetrics.value && (ckMetrics.value.orderMinDiff != null ? ckMetrics.value.orderMinDiff : ckMetrics.value.minDiff)) || 0)))
const payGroupDueYuan = computed<number>(() => Math.max(0, Number((ckMetrics.value && (ckMetrics.value.orderGroupDue != null ? ckMetrics.value.orderGroupDue : ckMetrics.value.groupDue)) || 0)))
const payWholeDueYuan = computed<number>(() => (ckMetrics.value && ckMetrics.value.orderNormalDue != null ? Math.max(0, Number(ckMetrics.value.orderNormalDue)) : Math.max(0, Number(effDue.value || 0))))
const payAutoWipeYuan = computed<number>(() => Math.max(0, Number((ckMetrics.value && (ckMetrics.value.orderAutoWipeOff != null ? ckMetrics.value.orderAutoWipeOff : ckMetrics.value.autoWipeOff)) || 0)))
const payVoucherCapYuan = computed<number>(() => Math.max(0, Math.round((payWholeDueYuan.value + payAutoWipeYuan.value - payMinDiffYuan.value) * 100) / 100))
const maxTake = computed(() => {
  if (!picked.value) return 0
  if (live.on && payPreview.value) {
    return Math.max(0, Math.round(Number(payPreview.value.maxPayable || 0)) / 100)
  }
  return Math.max(0, Math.round(Math.min(Number(picked.value.balance) || 0, effDue.value) * 100) / 100)
})
const memPriceBoundHere = computed(() => !!(picked.value && payPreview.value && Number(payPreview.value.memberPriceCardId) === Number(picked.value.id)))
const memPriceBoundOther = computed(() => !!(picked.value && payPreview.value && payPreview.value.memberPriceCardId && Number(payPreview.value.memberPriceCardId) !== Number(picked.value.id)))
const memPriceBoundAny = computed(() => !!(payPreview.value && payPreview.value.memberPriceCardId))
const memPriceOffYuan = computed(() => (payPreview.value ? Math.round(Number(payPreview.value.currentMemberPriceOff || 0)) / 100 : 0))
const memPotentialOffYuan = computed(() => (payPreview.value ? Math.round(Number(payPreview.value.potentialMemberPriceOff || 0)) / 100 : 0))

// 1.6.0 #14（L3 双审全量加固）：会员卡扣款页验证码下方折扣状态机与全出口强制回滚控制
let sheetUnmounted = false
let discountOpSeq = 0
let inflightRollback: Promise<void> | null = null
const autoAppliedCardId = ref<number>(0)
const userUncheckedCardId = ref<number>(0)
const discountAutoBlockedMsg = ref<string>('')
const discountToggling = ref<boolean>(false)
const paidInSession = ref<boolean>(false)

function enqueueForcedUnbind(): Promise<void> {
  const prev = inflightRollback || Promise.resolve()
  const p = prev.then(() => memberApplyPriceNow(null, { silent: true, force: true })).then(() => {}).finally(() => {
    if (inflightRollback === p) inflightRollback = null
  })
  inflightRollback = p
  return p
}

function rollbackAutoDiscountIfUnpaid(): Promise<void> {
  if (!live.on || paidInSession.value || autoAppliedCardId.value <= 0) {
    return inflightRollback || Promise.resolve()
  }
  autoAppliedCardId.value = 0
  discountOpSeq++
  return enqueueForcedUnbind()
}

async function switchToTopupMode() {
  cancelAmtPreviewTimer()
  await rollbackAutoDiscountIfUnpaid()
  mode.value = 'manage'
}

function fmtRateShort(r?: number | null): string {
  const v = Number(r || 100)
  if (!Number.isFinite(v) || v >= 100) return '不打折'
  return (v % 10 === 0 ? String(v / 10) : (v / 10).toFixed(1)) + '折'
}
const isSchemeDiscountMode = computed(() => Number((payPreview.value && payPreview.value.levelDiscountMode) || 0) === 1)
const showPayDiscountRow = computed(() => {
  if (!live.on || !picked.value || !payPreview.value) return false
  if (isSchemeDiscountMode.value) return true
  if (memPriceBoundHere.value) return true
  if (memPotentialOffYuan.value > 0) return true
  return Number(payPreview.value.levelDiscountRate || 100) < 100
})
const payDiscountChecked = computed(() => memPriceBoundHere.value)
const payDiscountTitle = computed(() => {
  const pv = payPreview.value
  if (!pv) return '会员折扣'
  if (isSchemeDiscountMode.value) {
    const nm = pv.levelPromoName || '方案折扣'
    const rt = pv.levelDiscountRate && pv.levelDiscountRate < 100 ? `（${fmtRateShort(pv.levelDiscountRate)}）` : ''
    return `方案折扣 · ${nm}${rt}`
  }
  if (Number(pv.levelDiscountRate || 100) < 100) {
    return `会员等级折扣 · ${fmtRateShort(pv.levelDiscountRate)}`
  }
  return '会员价优惠'
})
const payDiscountSubText = computed(() => {
  const pv = payPreview.value
  if (!pv) return ''
  if (discountAutoBlockedMsg.value) return discountAutoBlockedMsg.value
  if (pv.memberDiscountLockedReason) return pv.memberDiscountLockedReason
  if (isSchemeDiscountMode.value && !pv.levelPromoAvailable) {
    return pv.levelPromoReason || '关联的活动折扣暂不可用'
  }
  if (payDiscountChecked.value) {
    if (memPriceOffYuan.value > 0) {
      return `已按${isSchemeDiscountMode.value ? '方案折扣' : '会员折扣'}结算 · 本单立省 ${fmt(memPriceOffYuan.value)}（可点击取消勾选）`
    }
    if (isSchemeDiscountMode.value && Number(pv.levelPromoMatchedCount || 0) === 0) {
      return '已勾选 · 本单暂无该方案选中商品（未选商品不参与打折）'
    }
    return '已勾选 · 本单暂无额外折扣差额'
  }
  if (memPotentialOffYuan.value > 0) {
    if (pv.wouldDropVoucher) {
      return `已核销满减代金券，启用折扣可省 ${fmt(memPotentialOffYuan.value)} 但会使代金券失效，如需切换请手动勾选`
    }
    return `已取消勾选（按原价结算）· 勾选可省 ${fmt(memPotentialOffYuan.value)}`
  }
  if (isSchemeDiscountMode.value && Number(pv.levelPromoMatchedCount || 0) === 0) {
    return '本单暂无该方案选中商品（未选商品不参与打折）'
  }
  return '点击勾选启用会员折扣'
})
async function onTogglePayDiscount() {
  if (!picked.value || !payPreview.value || discountToggling.value) return
  cancelAmtPreviewTimer()
  const curId = Number(picked.value.id)
  if (!payDiscountChecked.value) {
    if (payPreview.value.canToggleMemberDiscount === false || Number(payPreview.value.maxPayable || 0) <= 0) {
      return showToast(payPreview.value.memberDiscountLockedReason || '当前会员卡无可扣额度，暂不可启用会员折扣', true)
    }
    if (isSchemeDiscountMode.value && !payPreview.value.levelPromoAvailable && memPotentialOffYuan.value <= 0) {
      return showToast(payPreview.value.levelPromoReason || '关联的活动折扣暂不可用', true)
    }
    userUncheckedCardId.value = 0
    discountAutoBlockedMsg.value = ''
    const myOp = ++discountOpSeq
    discountToggling.value = true
    const ok = await memberApplyPriceNow(curId)
    discountToggling.value = false
    if (ok) {
      // Carbon P0-4 + Helium P1-6：手工勾选在途期间若弹窗已关闭或已切卡，立即入队强制回滚杜绝鬼影绑卡
      if (sheetUnmounted || !picked.value || Number(picked.value.id) !== curId || myOp !== discountOpSeq) {
        if (!paidInSession.value) {
          autoAppliedCardId.value = 0
          enqueueForcedUnbind().then(() => {
            if (!sheetUnmounted && picked.value) refreshPayPreview()
          })
        }
        return
      }
      autoAppliedCardId.value = curId
      await refreshPayPreview()
    }
    return
  }
  userUncheckedCardId.value = curId
  discountAutoBlockedMsg.value = ''
  const myOp = ++discountOpSeq
  discountToggling.value = true
  const ok = await memberApplyPriceNow(null, { force: true })
  discountToggling.value = false
  if (ok) {
    if (autoAppliedCardId.value === curId) autoAppliedCardId.value = 0
    if (!sheetUnmounted && myOp === discountOpSeq) {
      await refreshPayPreview()
    }
  }
}
async function closeMemberSheet() {
  cancelAmtPreviewTimer()
  await rollbackAutoDiscountIfUnpaid()
  closeOverlay()
}

async function toggleMemberPrice(enable: boolean) {
  if (enable && !picked.value) return
  cancelAmtPreviewTimer()
  if (!enable && picked.value) {
    userUncheckedCardId.value = Number(picked.value.id)
  } else if (enable) {
    userUncheckedCardId.value = 0
  }
  const ok = await memberApplyPriceNow(enable ? picked.value.id : null)
  if (ok) {
    if (!enable) autoAppliedCardId.value = 0
    await refreshPayPreview()
  }
}
const payAmtOver = computed(() => {
  const raw = Number(payAmtInput.value)
  return Number.isFinite(raw) && raw > maxTake.value + 0.001
})
const take = computed(() => {
  if (!picked.value || maxTake.value <= 0) return 0
  const raw = Number(payAmtInput.value)
  if (!Number.isFinite(raw) || raw <= 0) return 0
  return Math.min(maxTake.value, Math.round(raw * 100) / 100)
})
function syncPayAmtDefault() {
  payAmtInput.value = maxTake.value > 0 ? String(maxTake.value) : ''
  if (!live.on) syncSplitFromPreview(null, maxTake.value)
}

async function search() {
  userInteractedSearch = true
  cancelAmtPreviewTimer()
  payCouponConfirmOpen.value = false
  payCouponConfirmGroup.value = null
  const k = q.value.trim()
  if (k.length < 4) return showToast('请输入完整手机号或后 4 位', true)
  if (live.on) {
    cards.value = await memberSearch(k)
  } else {
    cards.value = ensureDemoCards().filter((c: any) => c.phone.includes(k) || (c.name && c.name.includes(k)))
  }
  searched.value = true
  picked.value = cards.value.length === 1 ? cards.value[0] : null
  showTx.value = false; txns.value = []; confirmId.value = 0
  smsCode.value = ''; smsHint.value = ''
  discountAutoBlockedMsg.value = ''
  payPreview.value = null
  fromPrincipalInput.value = ''; fromGiftInput.value = ''; manualSplitEdited.value = false; previewError.value = false; previewTargetFen.value = null
  if (!picked.value || (autoAppliedCardId.value > 0 && Number(picked.value.id) !== autoAppliedCardId.value)) {
    await rollbackAutoDiscountIfUnpaid()
  }
  if (picked.value) {
    name.value = picked.value.name || ''
    syncPayAmtDefault()
    refreshPayPreview()
    couponSeq++
    payCoupons.value = []
    payCouponPhone.value = ''
    if (paying.value) loadPayCoupons(picked.value.phone && /^1\d{10}$/.test(String(picked.value.phone)) ? String(picked.value.phone) : q.value)
  } else {
    previewSeq++
    couponSeq++
    payAmtInput.value = ''
    payPreview.value = null
    payCoupons.value = []
    payCouponPhone.value = ''
    payCouponsLoading.value = false
    if (paying.value && live.on) refreshPayPreview()
  }
}

function pick(c: any) {
  userInteractedSearch = true
  cancelAmtPreviewTimer()
  payCouponConfirmOpen.value = false
  payCouponConfirmGroup.value = null
  couponSeq++
  payCoupons.value = []
  payCouponPhone.value = ''
  payCouponsLoading.value = false
  picked.value = c
  if (autoAppliedCardId.value > 0 && Number(c && c.id) !== autoAppliedCardId.value) {
    rollbackAutoDiscountIfUnpaid()
  }
  if (c && /^1\d{10}$/.test(String(c.phone || ''))) q.value = String(c.phone)
  name.value = c.name || ''
  showTx.value = false; txns.value = []; confirmId.value = 0
  smsCode.value = ''; smsHint.value = ''
  discountAutoBlockedMsg.value = ''
  payPreview.value = null
  fromPrincipalInput.value = ''; fromGiftInput.value = ''; manualSplitEdited.value = false; previewError.value = false; previewTargetFen.value = null
  syncPayAmtDefault()
  refreshPayPreview()
  if (paying.value) loadPayCoupons(c.phone && /^1\d{10}$/.test(String(c.phone)) ? String(c.phone) : q.value)
}

function onPhoneInput(e: any) {
  userInteractedSearch = true
  cancelAmtPreviewTimer()
  rollbackAutoDiscountIfUnpaid()
  payCouponConfirmOpen.value = false
  payCouponConfirmGroup.value = null
  previewSeq++
  couponSeq++
  q.value = val(e)
  picked.value = null
  searched.value = false
  smsCode.value = ''
  smsHint.value = ''
  payAmtInput.value = ''
  payPreview.value = null
  fromPrincipalInput.value = ''
  fromGiftInput.value = ''
  manualSplitEdited.value = false
  previewError.value = false
  previewTargetFen.value = null
  payCoupons.value = []
  payCouponPhone.value = ''
  payCouponsLoading.value = false
}

async function openCardOnly() {
  const ph = q.value.replace(/\D/g, '').trim()
  if (!/^1\d{10}$/.test(ph)) return showToast('请输入完整 11 位手机号', true)
  const lv = canPickHighLevel.value ? (openLevelCode.value || 'V0') : 'V0'
  if (live.on) {
    if (live.busy) return
    live.busy = true
    try {
      await Api.createMemberCard({
        phone: ph,
        name: name.value.trim() || undefined,
        cardNo: openCardNo.value.trim() || undefined,
        levelCode: lv,
      })
      showToast(`办卡成功（${lv}）`)
      cardOnlyMode.value = false
      openCardNo.value = ''
      q.value = ph
      await search()
    } catch (e: any) {
      showToast((e && e.message) || '办卡失败', true)
    } finally {
      live.busy = false
    }
    return
  }
  const list = ensureDemoCards()
  if (list.some((x: any) => x.phone === ph)) return showToast('该手机号已开卡', true)
  const card = { id: Date.now(), phone: ph, cardNo: openCardNo.value.trim(), levelCode: lv, name: name.value.trim() || ('尾号' + ph.slice(-4)), principal: 0, gift: 0, balance: 0, totalTopup: 0 }
  list.unshift(card)
  picked.value = card
  cards.value = [card]
  cardOnlyMode.value = false
  openCardNo.value = ''
  showToast(`演示模式：办卡成功（${lv}）`)
}

async function topup() {
  const pickedId = picked.value && picked.value.id ? Number(picked.value.id) : 0
  const rawPhone = picked.value ? String(picked.value.phone || '') : q.value.trim()
  const phone = /^1\d{10}$/.test(rawPhone) ? rawPhone : ''
  if (!phone && !(live.on && pickedId > 0)) return showToast('请先输入 11 位手机号', true)
  if (!(pri.value >= 1)) return showToast('请填写充值金额（至少 1 元）', true)
  const useStaff = staff.value === '自来客' ? '' : staff.value
  if (live.on) {
    if (!topupMethods.value.length) return showToast('当前未开启收银端会员充值收款方式，请先在支付方式中开启', true)
    const pickedPreset = !showCustomAmt.value && pickedPresetIdx.value >= 0 ? presets.value[pickedPresetIdx.value] : null
    const pickedPresetId = pickedPreset && pickedPreset.id ? Number(pickedPreset.id) : undefined
    const expectedCoupons = (selectedPresetCoupons.value || []).reduce((s: number, gc: any) => s + Math.max(1, Number(gc.quantity) || 1), 0)
    const selPm = selectedTopupOpt.value
    const selTblObj = tableSel.value ? (state.tables || []).find((x: any) => x.id === tableSel.value) : null
    const snapOrderId = tableSel.value === initTable && initTableOrderId
      ? initTableOrderId
      : (selTblObj && selTblObj._orderId ? Number(selTblObj._orderId) : undefined)
    const c = await memberTopupNow({ cardId: pickedId || undefined, phone: phone || undefined, name: name.value.trim(), principal: pri.value, gift: gif.value, method: selPm.key, payMethodId: selPm.id, payMethodNum: selPm.legacyMethod, staff: useStaff, table: tableSel.value, tableOrderId: snapOrderId, presetId: pickedPresetId })
    if (c) {
      if ((c as any).balance != null) { picked.value = c; cards.value = [c] }
      amount.value = ''; gift.value = ''; pickedPresetIdx.value = -1
      if (showTx.value) await loadTx()
      // 1.0.10 今日-14（4A 双幂等解耦）+ rc2 P1-8 + 1.1.3 #12：按 topupTxnId 精确查本次获赠商品券；含单品自选组的券需到验券页选品核销，不盲目直核
      const txnId = Number((c as any)._topupTxnId || 0)
      if (txnId > 0 && props.mode !== 'pay') {
        const allCs = await Api.getMemberCoupons({ topupTxnId: txnId }).catch(() => [])
        const giftedAll = filterCashierCoupons(allCs || []).filter((x: any) =>
          Number(x.topupTxnId) === txnId && Number(x.couponType || 1) === 1,
        )
        const giftedDirect = giftedAll.filter((x: any) => !describeCouponCombo(x, state.menu || []).hasOptionalCombo)
        if (giftedDirect.length > 0) {
          if (giftedAll.length > giftedDirect.length) {
            showToast(`另发放 ${giftedAll.length - giftedDirect.length} 张自选单品组礼券，请到「验券」页选品核销`)
          }
          topupRedeemTxnId.value = txnId
          topupRedeemCoupons.value = giftedDirect
          const matchedSeated = tableSel.value && seatedTables.value.some((s) => s.tid === tableSel.value)
            ? tableSel.value
            : (seatedTables.value[0] ? seatedTables.value[0].tid : '')
          topupRedeemTable.value = matchedSeated
          topupRedeemOpen.value = true
          return
        }
        if (giftedAll.length > 0) {
          showToast(`充值成功 · 已发放 ${giftedAll.length} 张自选单品组礼券，请到「验券」页选品核销`)
        }
      }
      if (expectedCoupons > 0) showToast(`充值成功 · 已自动发放 ${expectedCoupons} 张系统商品券`)
      if (props.mode === 'pay') {
        mode.value = 'pay'
        await refreshPayPreview()
        await loadPayCoupons(phone || undefined)
      } else if (tableSel.value) {
        // 0.9.5 #2 桌台内充值完成后自动跳回该桌「充值（黄色）」模块展示刚充的订单
        state.activeTableId = tableSel.value
        state.tdTargetTab = 1
        openOverlay('TableDetailSheet')
      }
    }
    return
  }
  // 演示模式：落入 demo 会员卡 + 当台 topupOrders（#15 立即可见）
  const list = ensureDemoCards()
  let card = list.find((x: any) => x.phone === phone)
  if (!card) {
    card = { id: Date.now(), phone, name: name.value.trim() || ('尾号' + phone.slice(-4)), principal: 0, gift: 0, balance: 0, totalTopup: 0 }
    list.unshift(card)
  } else if (name.value.trim()) {
    card.name = name.value.trim()
  }
  card.principal += pri.value
  card.gift += gif.value
  card.balance = card.principal + card.gift
  card.totalTopup += pri.value
  if (tableSel.value) {
    const tbl = (state.tables || []).find((x: any) => x.id === tableSel.value)
    if (tbl) {
      if (!Array.isArray(tbl.topupOrders)) tbl.topupOrders = []
      const now = new Date()
      const p2 = (n: number) => String(n).padStart(2, '0')
      const ts = `${p2(now.getMonth() + 1)}-${p2(now.getDate())} ${p2(now.getHours())}:${p2(now.getMinutes())}:${p2(now.getSeconds())}`
      const payLabel = method.value === 'ali' ? '支付宝已付' : method.value === 'cash' ? '现金已付' : '微信已付'
      const payDotCls = method.value === 'ali' ? 'k63-td-ch-ali' : method.value === 'cash' ? 'k63-td-ch-cash' : 'k63-td-ch-wx'
      tbl.topupOrders.unshift({
        id: 'tp_' + Date.now(),
        orderNo5: String(Date.now() % 100000).padStart(5, '0'),
        time: ts,
        title: gif.value > 0 ? `会员充值（送 ${fmt(gif.value)}）` : '会员储值充值',
        amount: pri.value,
        gift: gif.value,
        payLabel,
        payDotCls,
        staff: useStaff || state.currentStaff || '后台',
        phone,
      })
      tbl.topupAmount = (Number(tbl.topupAmount) || 0) + pri.value
    }
  }
  picked.value = { ...card }
  cards.value = [picked.value]
  const donePri = pri.value
  const doneGif = gif.value
  const giftCs = selectedPresetCoupons.value || []
  let issuedCnt = 0
  if (giftCs.length) {
    if (!Array.isArray(state._demoCoupons)) state._demoCoupons = []
    giftCs.forEach((gc: any) => {
      const cnt = Math.max(1, Number(gc.quantity) || 1)
      for (let i = 0; i < cnt; i++) {
        issuedCnt++
        const suffix = String(Date.now() + issuedCnt).slice(-6) + String(Math.floor(10 + Math.random() * 89))
        state._demoCoupons.unshift({
          id: Date.now() + issuedCnt,
          phone,
          code: '1K' + suffix,
          productId: gc.productId,
          productName: gc.productName,
          status: 0,
          expireAt: gc.validDays ? Date.now() + Number(gc.validDays) * 86400000 : null,
        })
      }
    })
  }
  amount.value = ''; gift.value = ''; pickedPresetIdx.value = -1
  showToast(`充值成功 ${fmt(donePri)}${doneGif > 0 ? ' · 送 ' + fmt(doneGif) : ''}${issuedCnt > 0 ? ' · 已发 ' + issuedCnt + ' 张商品券' : ''}${tableSel.value ? ' · 已关联 ' + tableSel.value : ''}`)
  if (props.mode === 'pay') {
    mode.value = 'pay'
    syncPayAmtDefault()
  } else if (tableSel.value) {
    state.activeTableId = tableSel.value
    state.tdTargetTab = 1
    openOverlay('TableDetailSheet')
  }
}

async function confirmMemberPay() {
  if (redeemingBusy.value) return
  if (discountToggling.value) return showToast('正在计算会员折扣，请稍候', true)
  if (!picked.value || maxTake.value <= 0) return
  if (live.on && previewPending.value) return showToast('正在校验扣款限额，请稍候', true)
  if (live.on && previewError.value) return showToast('扣款限额校验失败，请重新选卡后再试', true)
  if (payAmtOver.value) return showToast(`扣款金额不能超过 ${fmt(maxTake.value)}`, true)
  if (take.value <= 0) return showToast('请输入大于 0 的扣款金额', true)
  if (splitValidationError.value) return showToast(splitValidationError.value, true)
  const code = smsCode.value.trim()
  if (!/^\d{6}$/.test(code)) return showToast('请先获取并输入 6 位短信验证码', true)
  const pVal = Math.max(0, Number(fromPrincipalInput.value) || 0)
  const gVal = Math.max(0, Number(fromGiftInput.value) || 0)
  if (live.on) {
    const ok = await memberPayNow(
      picked.value.id,
      take.value,
      code,
      manualSplitEdited.value ? pVal : undefined,
      manualSplitEdited.value ? gVal : undefined,
    )
    if (ok) {
      paidInSession.value = true
      autoAppliedCardId.value = 0
    }
    smsCode.value = ''
    return
  }
  if (smsHint.value && code !== smsHint.value) return showToast('验证码不正确，请核对后重试', true)
  const list = ensureDemoCards()
  const card = list.find((x: any) => x.id === picked.value.id)
  if (card) {
    const deductPri = manualSplitEdited.value ? Math.min(card.principal, pVal) : Math.min(card.principal, take.value)
    const deductGif = manualSplitEdited.value ? Math.min(card.gift, gVal) : Math.max(0, take.value - deductPri)
    card.principal -= deductPri
    card.gift = Math.max(0, card.gift - deductGif)
    card.balance = card.principal + card.gift
  }
  const amt = take.value
  closeOverlay()
  if (amt < props.due - 0.001) {
    ;(tmp as any).splitTenderVal = amt
    recordPartialTender('会员卡', 'card', props.due)
    return
  }
  payNormal('会员卡', 'card', amt)
}

function openStaffDrop() { showStaffDrop.value = true; staffQuery.value = '' }
function toggleStaffDrop() { showStaffDrop.value = !showStaffDrop.value; staffQuery.value = '' }
function pickStaffChoice(c: StaffChoice) { staff.value = c.name; staffQuery.value = ''; showStaffDrop.value = false }
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="closeMemberSheet()"></view>
    <view class="relative sheet-up k63-td-sheet k63-td-tall flex flex-col overflow-hidden" data-qa="member-sheet">
      <view class="k63-op-grabber"></view>
      <view class="px-5 pb-3 border-b border-white/[0.06] shrink-0">
        <view class="k63-op-head">
          <view class="k63-op-head-l">
            <view class="k63-op-back" data-qa="member-close" @click="closeMemberSheet()">‹</view>
            <view class="min-w-0">
              <view class="flex items-center gap-1.5">
                <text v-if="!paying" class="px-2 py-0.5 rounded-full text-[10px] font-mono-num bg-white/[0.08] text-[#CFD6E6] border border-white/[0.12] shrink-0" data-qa="member-table-badge">{{ tableSel ? tableSel + ' 桌' : '后台' }}</text>
                <text class="text-sm font-semibold text-[#F4F6FA] truncate">{{ paying ? '会员卡扣款 · ' + fmt(effDue) : (cardOnlyMode ? '会员办卡（不充值）' : '会员储值充值') }}</text>
              </view>
              <view class="text-[10px] text-[#8E93A4] mt-0.5 truncate">{{ paying ? '输入手机号查余额 · 短信验证码核验扣款' : (cardOnlyMode ? '仅开户建卡不收钱 · 默认 V0 等级' : '直接关联本桌与营销业绩 · 无卡自动建卡') }}</view>
            </view>
          </view>
          <view v-if="!paying" class="as-btn px-3 py-1 rounded-full text-[10.5px] shrink-0" :class="cardOnlyMode ? 'btn-silver font-semibold' : 'btn-dark text-[#CFD6E6]'" data-qa="member-card-only-btn" @click="cardOnlyMode = !cardOnlyMode">{{ cardOnlyMode ? '返回储值' : '仅办卡' }}</view>
        </view>
      </view>
      <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="height:0;min-height:0">
        <view class="p-5 space-y-3">

      <!-- 手机号查卡 -->
      <view class="flex items-center gap-2">
        <input type="number" :value="q" :maxlength="11" :placeholder="paying ? '输入会员手机号或后 4 位' : '输入会员手机号（11 位）'" placeholder-style="color:#6A6E80" class="flex-1 px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-sm text-[#F3F4F8]" data-qa="member-phone" @input="onPhoneInput" />
        <view class="as-btn px-4 py-2.5 rounded-full text-xs text-center" :class="q.trim().length >= 4 ? 'btn-silver' : 'btn-dark'" data-qa="member-search" @click="search()">查卡</view>
      </view>
      <view v-if="autoPhoneHint" class="text-[10.5px] text-[#CFD6E6] px-1" data-qa="member-auto-phone-hint">{{ autoPhoneHint }}</view>
      <view v-if="!live.on && !picked" class="flex items-center gap-2 text-[10px] text-[#8E93A4] px-1">
        <text>演示快填：</text>
        <text class="text-[#CFD6E6] underline" @click="q = '13800138842'; search()">13800138842 (林先生)</text>
      </view>

      <view v-if="searched && cards.length > 1 && !picked" class="space-y-2">
        <view v-for="c in cards" :key="c.id" class="w-full py-3 px-4 rounded-xl btn-dark text-left text-xs flex justify-between" @click="pick(c)">
          <text>{{ c.name || '会员' }} · <text class="font-mono-num">{{ c.phone }}</text></text>
          <text class="text-[#CFD6E6] font-mono-num">余 {{ fmt(c.balance) }}</text>
        </view>
      </view>

      <!-- 查到卡后的余额卡片 -->
      <view v-if="picked" class="p-3.5 rounded-2xl card-metal flex items-center justify-between" data-qa="member-card">
        <view>
          <view class="flex items-center gap-1.5">
            <text v-if="picked.levelCode" class="px-1.5 py-0.5 rounded-full text-[9.5px] font-mono-num font-semibold bg-white/[0.1] text-[#E5E8F0]">{{ picked.levelCode }}</text>
            <text class="text-xs text-[#F3F4F8] font-medium">{{ picked.name || '会员' }} · <text class="font-mono-num">{{ picked.phone }}</text></text>
          </view>
          <view class="text-[10px] text-[#8E93A4] mt-1 font-mono-num">本金 {{ fmt(picked.principal) }} · 赠送 {{ fmt(picked.gift) }} · 积分 {{ picked.points || 0 }}</view>
        </view>
        <view class="text-right">
          <view class="text-[10px] text-[#8E93A4]">余额</view>
          <view class="font-mono-num text-lg font-medium silver-text">{{ fmt(picked.balance) }}</view>
        </view>
      </view>
      <template v-else-if="searched && cards.length === 0">
        <view class="py-2 text-center text-xs text-[#8E93A4]">{{ paying ? (fullPhone ? '该手机号尚未开卡' : '未查到会员卡，请填完整 11 位手机号') : fullPhone ? '新会员手机号 · 填写下方金额充值即自动建卡' : '未查到卡 · 建新卡请填完整 11 位手机号' }}</view>
        <view v-if="paying && fullPhone" class="as-btn w-full py-2.5 rounded-full btn-silver text-xs text-center" data-qa="member-create" @click="switchToTopupMode()">建卡并充值 ›</view>
      </template>

      <!-- 充值流水（查到卡后可展开） -->
      <view v-if="picked && !paying && live.on" class="space-y-1.5" data-qa="member-tx-block">
        <view class="flex items-center justify-between px-1 text-[10px]" data-qa="member-tx-toggle" @click="toggleTx()">
          <text class="text-[#8E93A4]">历史充值流水</text>
          <text class="text-[#CFD6E6]">{{ showTx ? '收起' : '查看 ›' }}</text>
        </view>
        <view v-if="showTx" class="rounded-xl bg-[#08080C] border border-white/[0.08] px-3 py-1">
          <view v-if="!txns.length" class="py-3 text-center text-[10px] text-[#6A6E80]">还没有充值记录</view>
          <view v-for="t in txns" :key="t.id" class="py-2 border-b border-white/[0.05] flex items-center justify-between gap-2 text-[10.5px]" :data-qa="'member-tx-' + t.id">
            <view class="min-w-0">
              <view class="font-mono-num" :class="t.undo ? 'text-[#9DA4B8]' : t.undone ? 'text-[#6A6E80]' : 'text-[#F3F4F8]'">{{ t.undo ? '撤回 ' : '充值 ' }}{{ (t.principal >= 0 ? '+' : '') + fmt(t.principal) }}{{ t.gift ? (t.undo ? ' · 扣回赠送 ' : ' · 送 ') + fmt(Math.abs(t.gift)) : '' }}{{ t.undone ? '（已撤回）' : '' }}</view>
              <view class="text-[#6A6E80] truncate mt-0.5">{{ [t.at, t.method, t.staff ? '归 ' + t.staff : '', t.table ? t.table + ' 桌' : '后台'].filter(Boolean).join(' · ') }}</view>
            </view>
          </view>
        </view>
      </view>

      <!-- #13 #14 & 1.0.5 Batch 4A 扣卡模式：3A 动态会员价一键启停 + 4A 四桶限卡预览 + 验证码扣款 -->
      <template v-if="paying">
        <!-- 3A 结账动态会员价条：未选卡且本单已绑、或本单绑了其他会员卡时展示一键取消；选卡后由验证码下方折扣勾选行统一控制 -->
        <view v-if="live.on && ((!picked && memPriceBoundAny) || memPriceBoundOther)" class="p-3 rounded-2xl bg-white/[0.04] border border-white/[0.1] flex items-center justify-between gap-2" data-qa="member-price-bar">
          <view class="min-w-0">
            <view class="text-xs text-[#F3F4F8] font-medium">
              {{ memPriceBoundOther ? '本单已绑其他会员卡享会员折扣' : '本单已享会员折扣 · 省 ' + fmt(memPriceOffYuan) }}
            </view>
            <view class="text-[10px] text-[#8E93A4] mt-0.5">如需换卡扣款，请先取消当前会员折扣</view>
          </view>
          <view class="as-btn px-3 py-1.5 rounded-full btn-dark text-[11px] text-[#E06478] shrink-0" data-qa="member-price-cancel" @click="toggleMemberPrice(false)">取消折扣</view>
        </view>

        <!-- 1.0.10 昨日-29 + 1.0.11 #8：会员卡扣款内可选用礼券（代金券放前面，同券合并展示 ×N） -->
        <view v-if="live.on && picked && (payVoucherCoupons.length || payProductCoupons.length || payCouponsLoading)" class="p-3 rounded-2xl bg-white/[0.03] border border-white/[0.09] space-y-2" data-qa="member-pay-coupons-box">
          <view class="flex items-center justify-between text-[11px]">
            <text class="text-[#CFD6E6] font-medium">可用礼券（代金券优先展示 · 同券自动合并）</text>
            <text class="text-[10px] font-mono-num text-[#8E93A4]">{{ payCouponsLoading ? '查询中' : (payCoupons.length + ' 张') }}</text>
          </view>
          <view v-for="vg in payVoucherCoupons" :key="'mp-v-' + vg.key" class="px-2.5 py-1.5 rounded-xl bg-[#08080C] border border-white/[0.08] flex items-center justify-between gap-2">
            <view class="min-w-0">
              <view class="flex items-center gap-1.5">
                <text class="px-1.5 py-0.5 rounded text-[9px] bg-[#C4253D]/25 text-[#E5687D] shrink-0">代金券</text>
                <text class="text-xs text-[#F3F4F8] truncate">{{ vg.first.productName || '代金券' }} · 抵 {{ fmt(yuan(vg.first.faceValue || 0)) }}</text>
                <text v-if="vg.count > 1" class="px-1.5 py-0.5 rounded-full text-[9px] font-mono-num bg-white/[0.1] text-[#E5E8F0] shrink-0">×{{ vg.count }}</text>
              </view>
              <view class="text-[9.5px] text-[#8E93A4] font-mono-num">{{ vg.first.code }}{{ vg.count > 1 ? (' 等 ' + vg.count + ' 张') : '' }}</view>
            </view>
            <view class="as-btn px-2.5 py-1 rounded-full btn-vapor text-[10.5px] shrink-0" :class="redeemingBusy ? 'opacity-50' : ''" @click="redeemPayCouponGroup(vg)">{{ redeemingBusy ? '处理中' : '抵扣' }}</view>
          </view>
          <view v-for="pg in payProductCoupons" :key="'mp-p-' + pg.key" class="px-2.5 py-1.5 rounded-xl bg-[#08080C] border border-white/[0.08] flex items-center justify-between gap-2">
            <view class="min-w-0 flex-1">
              <view class="flex items-center gap-1.5">
                <text class="px-1.5 py-0.5 rounded text-[9px] bg-white/[0.1] text-[#E5E8F0] shrink-0">商品券</text>
                <text class="text-xs text-[#F3F4F8] truncate">{{ pg.first.productName }}</text>
                <text v-if="pg.count > 1" class="px-1.5 py-0.5 rounded-full text-[9px] font-mono-num bg-white/[0.1] text-[#E5E8F0] shrink-0">×{{ pg.count }}</text>
                <text v-if="pg.hasOptionalCombo" class="px-1.5 py-0.5 rounded text-[9px] bg-white/[0.08] text-[#CFD6E6] shrink-0">可选换品</text>
              </view>
              <view v-if="pg.comboSummary" class="text-[9.5px] text-[#9DA4B8] mt-0.5" style="white-space:normal;word-break:break-all;line-height:1.35;">含：{{ pg.comboSummary }}</view>
              <view class="text-[9.5px] text-[#8E93A4] font-mono-num">{{ pg.first.code }}{{ pg.count > 1 ? (' 等 ' + pg.count + ' 张') : '' }}</view>
            </view>
            <view class="as-btn px-2.5 py-1 rounded-full btn-silver text-[10.5px] shrink-0" :class="redeemingBusy ? 'opacity-50' : ''" @click="redeemPayCouponGroup(pg)">{{ redeemingBusy ? '验券中' : '验券' }}</view>
          </view>
        </view>

        <!-- 4A 四桶限卡提示（有禁卡/仅本金/仅赠金/低消补差时清晰告知，绝不让吧员自己心算） -->
        <view v-if="live.on && picked && payPreview && (payPreview.hasForbidden || payPreview.hasRestricted)" class="px-3 py-2 rounded-xl bg-white/[0.03] border border-white/[0.08] space-y-1 text-[10.5px]" data-qa="member-bucket-tip">
          <view v-if="payPreview.b3 > 0" class="text-[#E06478]">含禁会员卡品项 {{ fmt(payPreview.b3 / 100) }}，该部分须用微信 / 支付宝 / 现金支付</view>
          <view v-if="payPreview.b1 > 0" class="text-[#CFD6E6]">含仅限本金品项/低消 {{ fmt(payPreview.b1 / 100) }} · 本金可用上限 {{ fmt(payPreview.capPrincipal / 100) }}</view>
          <view v-if="payPreview.b2 > 0" class="text-[#CFD6E6]">含仅限赠金品项 {{ fmt(payPreview.b2 / 100) }} · 赠金可用上限 {{ fmt(payPreview.capGift / 100) }}</view>
          <view v-if="payPreview.maxPayable > 0" class="text-[#8E93A4] font-mono-num">推荐拆扣：本金 {{ fmt(payPreview.defaultFromPrincipal / 100) }} + 赠金 {{ fmt(payPreview.defaultFromGift / 100) }}</view>
        </view>

        <template v-if="picked && maxTake > 0">
          <view class="space-y-2">
            <view class="flex items-center justify-between px-1 text-[10.5px]">
              <view class="flex items-center gap-1.5 min-w-0">
                <text class="text-[#8E93A4]">本次扣款（上限 {{ fmt(maxTake) }}）</text>
                <text v-if="live.on && payPreview" class="px-1.5 py-0.5 rounded-full text-[9.5px] bg-white/[0.08] text-[#CFD6E6] shrink-0" data-qa="member-deduct-mode-tag">{{ deductModeLabel }}</text>
              </view>
              <text v-if="picked.balance < effDue" class="text-[#CFD6E6] underline shrink-0" data-qa="member-go-topup" @click="switchToTopupMode()">余额不足 · 先充值 ›</text>
            </view>
            <view class="flex items-center gap-2">
              <input type="digit" :value="payAmtInput" placeholder="输入扣款金额（元）" placeholder-style="color:#6A6E80" class="flex-1 px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.12] font-mono-num text-sm text-[#F3F4F8]" data-qa="member-pay-amt" @input="onPayAmtChange(val($event))" />
              <view class="as-btn px-3.5 py-2.5 rounded-full btn-dark text-xs text-[#CFD6E6] text-center shrink-0" data-qa="member-pay-max" @click="pickFullPayAmt()">全扣</view>
            </view>
            <!-- 1.5.0 #4 扣本金 / 扣赠送并排双输入框（默认按等级顺序拆算，支持手填并实时校验合法区间） -->
            <view class="grid grid-cols-2 gap-2" data-qa="member-pay-split-box">
              <view class="space-y-1">
                <view class="flex items-center justify-between px-1 text-[10px]">
                  <text class="text-[#8E93A4]">扣本金</text>
                  <text class="font-mono-num text-[#6A6E80]">余 {{ fmt(picked.principal) }}</text>
                </view>
                <input type="digit" :value="fromPrincipalInput" placeholder="本金（元）" placeholder-style="color:#6A6E80" class="w-full px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-xs text-[#F3F4F8]" data-qa="member-pay-principal" @input="onFromPrincipalInput(val($event))" />
              </view>
              <view class="space-y-1">
                <view class="flex items-center justify-between px-1 text-[10px]">
                  <text class="text-[#8E93A4]">扣赠送</text>
                  <text class="font-mono-num text-[#6A6E80]">余 {{ fmt(picked.gift) }}</text>
                </view>
                <input type="digit" :value="fromGiftInput" placeholder="赠送（元）" placeholder-style="color:#6A6E80" class="w-full px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-xs text-[#F3F4F8]" data-qa="member-pay-gift" @input="onFromGiftInput(val($event))" />
              </view>
            </view>
            <view v-if="payAmtOver" class="px-1 text-[10px] text-[#E06478]">输入金额已超出可扣上限 {{ fmt(maxTake) }}</view>
            <view v-else-if="splitValidationError" class="px-1 text-[10px] text-[#E06478]" data-qa="member-pay-split-err">{{ splitValidationError }}</view>
            <view v-else-if="take > 0 && take < effDue - 0.001" class="px-1 text-[10px] text-[#E06478]">本次先扣 {{ fmt(take) }}，余款 {{ fmt(Math.max(0, Math.round((effDue - take) * 100) / 100)) }} 可用现金 / 微信 / 支付宝另付</view>
          </view>

          <view class="k63-sms-row">
            <input type="number" :maxlength="6" :value="smsCode" placeholder="输入 6 位短信验证码" placeholder-style="color:#6A6E80" class="flex-1 px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.12] font-mono-num text-sm text-[#F3F4F8]" data-qa="member-sms-input" @input="smsCode = val($event)" />
            <view class="as-btn px-3.5 py-2.5 rounded-full text-xs text-center shrink-0" :class="smsSec > 0 ? 'btn-dark opacity-50' : 'btn-silver'" data-qa="member-sms-send" @click="requestSmsCode()">{{ smsSec > 0 ? smsSec + 's 重发' : '获取验证码' }}</view>
          </view>
          <view v-if="smsHint" class="k63-sms-tip font-mono-num" @click="smsCode = smsHint">
            <text>体验期测试验证码：{{ smsHint }}</text>
            <text class="underline shrink-0">自动填入</text>
          </view>

          <!-- 1.6.0 #14：验证码下方会员方案折扣/会员折扣显示（默认自动勾选，点击可取消勾选还原原价） -->
          <view
            v-if="showPayDiscountRow"
            class="p-3 rounded-2xl border flex items-start gap-2.5"
            :class="payDiscountChecked ? 'bg-white/[0.05] border-white/[0.12]' : 'bg-[#08080C] border-white/[0.1]'"
            :style="payDiscountChecked ? 'border-color:rgba(224,100,120,0.45);' : ''"
            data-qa="member-pay-discount-row"
            @click="onTogglePayDiscount()"
          >
            <view
              class="w-5 h-5 rounded-lg border flex items-center justify-center shrink-0 mt-0.5"
              :class="payDiscountChecked ? 'bg-[#C4253D] border-white/[0.12]' : 'bg-[#08080C] border-white/[0.12]'"
              :style="payDiscountChecked ? 'border-color:#C4253D;' : 'border-color:rgba(255,255,255,0.28);'"
              data-qa="member-pay-discount-chk"
            >
              <text v-if="payDiscountChecked" class="text-[11px] font-bold text-white">✓</text>
            </view>
            <view class="min-w-0 flex-1">
              <view class="flex items-center justify-between gap-2">
                <text class="text-xs font-medium text-[#F4F6FA] truncate">{{ payDiscountTitle }}</text>
                <text v-if="discountToggling" class="text-[10px] text-[#8E93A4] shrink-0">计算中…</text>
                <text v-else-if="payDiscountChecked && memPriceOffYuan > 0" class="text-xs font-mono-num font-semibold text-[#FF8DA3] shrink-0">-{{ fmt(memPriceOffYuan) }}</text>
                <text v-else-if="!payDiscountChecked && memPotentialOffYuan > 0" class="text-[11px] font-mono-num text-[#9DA4B8] shrink-0">可省 {{ fmt(memPotentialOffYuan) }}</text>
              </view>
              <view class="text-[10px] text-[#8E93A4] mt-0.5" style="line-height:1.4;">{{ payDiscountSubText }}</view>
            </view>
          </view>
        </template>
        <view v-else-if="picked" class="flex items-center justify-between px-1">
          <text class="text-[10px] text-[#E06478]">{{ (payPreview && payPreview.rejectReason) || '当前卡余额不足，无法扣款' }}</text>
          <text class="text-[10px] text-[#CFD6E6] underline shrink-0 ml-2" data-qa="member-go-topup" @click="switchToTopupMode()">先充值 ›</text>
        </view>
      </template>

      <!-- 1.0.10 昨日-24 仅办卡模式（0 余额建卡，选等级默认 V0，填卡号） -->
      <template v-else-if="cardOnlyMode">
        <view class="space-y-3" data-qa="member-card-only-form">
          <view class="space-y-1.5">
            <view class="text-[10.5px] text-[#8E95A8]">会员姓名（选填）</view>
            <input :value="name" :maxlength="16" placeholder="不填默认按手机尾号命名" placeholder-style="color:#6A6E80" class="w-full px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] text-xs text-[#F3F4F8]" @input="name = val($event)" />
          </view>
          <view class="space-y-1.5">
            <view class="text-[10.5px] text-[#8E95A8]">会员卡号（选填，留空自动忽略）</view>
            <input :value="openCardNo" :maxlength="32" placeholder="输入实体会员卡号或自定义卡号" placeholder-style="color:#6A6E80" class="w-full px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-xs text-[#F3F4F8]" data-qa="member-open-cardno" @input="openCardNo = val($event)" />
          </view>
          <view class="space-y-1.5">
            <view class="flex items-center justify-between">
              <text class="text-[10.5px] text-[#8E95A8]">会员等级（默认 V0）</text>
              <text v-if="!canPickHighLevel" class="text-[10px] text-[#6A6E80]">收银员仅可办理 V0 基础卡</text>
            </view>
            <view class="flex flex-wrap gap-1.5">
              <view
                v-for="lv in openLevelChoices"
                :key="'olv-' + lv.levelCode"
                class="as-btn px-3 py-1.5 rounded-full text-xs font-mono-num"
                :class="openLevelCode === lv.levelCode ? 'btn-silver font-semibold' : 'btn-dark text-[#9DA4B8]'"
                @click="openLevelCode = lv.levelCode"
              >{{ lv.levelCode }}</view>
            </view>
          </view>
        </view>
      </template>

      <!-- #7 充值模式：直接展示完整查卡后界面（默认关联本桌 + 默认本桌营销，均可修改） -->
      <template v-else>
        <input v-if="!picked" :value="name" :maxlength="16" placeholder="会员姓名（选填）" placeholder-style="color:#6A6E80" class="w-full px-3.5 py-2 rounded-xl bg-[#08080C] border border-white/[0.1] text-xs text-[#F3F4F8]" data-qa="member-name" @input="name = val($event)" />

        <!-- 0.9.2 #2 充值方案模块：默认隐藏金额手填，方案区右下角提供「自定义充值」点击展开 -->
        <view class="space-y-2">
          <view class="flex items-center justify-between px-1">
            <text class="text-[11px] text-[#8E93A4]">充值方案</text>
            <text v-if="!showCustomAmt && pri > 0" class="text-[11px] font-mono-num text-[#CFD6E6]">已选 {{ fmt(pri) }}{{ gif > 0 ? ' · 送 ' + fmt(gif) : '' }}</text>
          </view>
          <view class="grid gap-2" :class="presetGridCls">
            <view
              v-for="(p, idx) in presets"
              :key="(p.id || idx) + '_' + p.principal"
              class="as-btn py-2 px-3 rounded-2xl text-left"
              :class="!showCustomAmt && pickedPresetIdx === idx ? 'btn-silver' : 'btn-dark'"
              :data-qa="'member-amt-' + (p.id || idx)"
              @click="pickPreset(p, idx)"
            >
              <view class="flex items-center justify-between gap-1">
                <text class="text-[11px] font-semibold truncate">{{ p.name || ('充¥' + p.principal + '方案') }}</text>
                <text v-if="p.tag" class="text-[9.5px] shrink-0" :style="!showCustomAmt && pickedPresetIdx === idx ? 'opacity:0.75;' : 'color:#E5687D;'">{{ p.tag }}</text>
              </view>
              <view class="font-mono-num text-[10.5px] truncate mt-0.5" :style="!showCustomAmt && pickedPresetIdx === idx ? 'opacity:0.85;' : 'color:#9DA4B8;'">
                {{ (p.gift > 0 ? '¥' + p.principal + ' 送 ¥' + p.gift : '¥' + p.principal) + ((p.giftTemplates && p.giftTemplates.length) || (p.giftCoupons && p.giftCoupons.length) ? ' +券' : '') + (p.giftPoints > 0 ? ' +' + p.giftPoints + '分' : '') }}
              </view>
            </view>
          </view>
          <!-- 0.9.2 #3 & 1.0.6 选择送券/赠积分的充值方案后，清晰展示附赠明细 -->
          <view v-if="selectedPresetCoupons.length || selectedPresetTemplates.length || selectedPresetPoints > 0" class="p-3 rounded-2xl bg-white/[0.04] border border-white/[0.09] space-y-1.5" data-qa="member-preset-coupons">
            <view class="text-[10.5px] text-[#CFD6E6] font-medium">本方案附赠权益（充值后自动到账）</view>
            <view v-if="selectedPresetPoints > 0" class="flex items-center justify-between text-[11px]">
              <text class="text-[#F3F4F8]">赠送积分</text>
              <text class="font-mono-num text-[#CFD6E6] shrink-0">+{{ selectedPresetPoints }} 积分</text>
            </view>
            <view v-for="(gt, gi) in selectedPresetTemplates" :key="'gt-' + gt.templateId + '_' + gi" class="flex items-center justify-between text-[11px]">
              <text class="text-[#F3F4F8] truncate">{{ gt.templateName || '礼品券' }}</text>
              <text class="font-mono-num text-[#E06478] shrink-0">×{{ gt.quantity }} 张</text>
            </view>
            <view v-for="(cp, ci) in selectedPresetCoupons" :key="cp.productId + '_' + ci" class="flex items-center justify-between text-[11px]">
              <text class="text-[#F3F4F8] truncate">{{ cp.productName }}</text>
              <text class="font-mono-num text-[#E06478] shrink-0">×{{ cp.quantity }} 张 · {{ cp.validDays > 0 ? cp.validDays + '天有效' : '长期有效' }}</text>
            </view>
          </view>
          <view v-if="matchedRatioPlan" class="px-3 py-2 rounded-xl bg-white/[0.04] border border-white/[0.09] text-[10.5px] text-[#CFD6E6]">
            命中比例方案「{{ matchedRatioPlan.name }}」：赠金比例 {{ (matchedRatioPlan.giftRateBp || 0) / 100 }}%{{ matchedRatioPlan.pointsRateBp ? ' · 赠积分 ' + (matchedRatioPlan.pointsRateBp / 100) + '%' : '' }}（充值提交后后端按权威比例自动发放）
          </view>
          <view class="flex items-center justify-end">
            <view class="as-btn px-3 py-1 rounded-full text-[10.5px] border" :class="showCustomAmt ? 'btn-silver border-white/40' : 'btn-dark border-white/[0.1] text-[#CFD6E6]'" data-qa="member-custom-toggle" @click="toggleCustomAmt()">{{ showCustomAmt ? '收起自定义' : '自定义充值' }}</view>
          </view>
          <view v-if="showCustomAmt" class="grid grid-cols-2 gap-2 pt-1">
            <input type="digit" :value="amount" placeholder="充值本金（元）" placeholder-style="color:#6A6E80" class="px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-sm text-[#F3F4F8]" data-qa="member-amount" @input="amount = val($event)" />
            <input type="digit" :value="gift" placeholder="赠送金额（选填）" placeholder-style="color:#6A6E80" class="px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-sm text-[#F3F4F8]" data-qa="member-gift" @input="gift = val($event)" />
          </view>
        </view>

        <!-- 业绩归属：默认本桌营销，可搜工号/首拼切换营销 -->
        <view class="k63-op-row-col" data-qa="member-staff-row">
          <view class="k63-op-row-main">
            <text class="text-[11px] text-[#8E93A4] shrink-0">业绩归属</text>
            <view class="k63-op-select" @click="openStaffDrop()">
              <text class="k63-op-sico">⌕</text>
              <input :value="staffDisplayText" placeholder="搜工号 / 首拼选营销" placeholder-style="color:#5E667A" class="k63-op-sinput font-mono-num" @focus="openStaffDrop()" @input="showStaffDrop = true; staffQuery = val($event)" />
              <text class="k63-op-caret" @click.stop="toggleStaffDrop()">{{ showStaffDrop ? '▴' : '▾' }}</text>
            </view>
          </view>
          <view v-if="showStaffDrop" class="k63-op-dd">
            <view class="k63-op-dd-scroll no-scrollbar" style="max-height:none;overflow-y:visible;">
              <view v-if="filteredStaff.length === 0" class="k63-op-dd-empty">未匹配到营销人员</view>
              <view v-for="c in filteredStaff" :key="c.code + '-' + c.name" class="k63-op-dd-item" :class="staff === c.name ? 'k63-op-dd-sel' : ''" @click="pickStaffChoice(c)">
                <view class="k63-op-dd-left">
                  <text class="k63-op-dd-code font-mono-num">{{ c.code }}</text>
                  <text>{{ c.isWalkIn ? '自来客（无营销）' : c.name }}</text>
                </view>
                <text class="k63-op-dd-py font-mono-num">{{ c.py.toUpperCase() }}</text>
              </view>
            </view>
          </view>
        </view>

        <view v-if="!topupMethods.length" class="text-[11px] text-[#E06478] text-center py-2">当前未开启任何收银端会员充值收款方式</view>
        <view v-else class="flex flex-wrap gap-2">
          <view v-for="m in topupMethods" :key="m.key" class="as-btn px-3.5 py-2 rounded-full text-[11px] text-center" style="min-width:74px;flex:1 0 28%;" :class="method === m.key ? 'btn-silver' : 'btn-dark'" :data-qa="'member-method-' + m.key" @click="method = m.key">{{ m.label }}</view>
        </view>
      </template>
        </view>
      </scroll-view>

      <view class="px-5 pt-3 pb-6 border-t border-white/[0.06] shrink-0 k64-safe-b">
        <view v-if="paying" class="as-btn w-full py-3 rounded-full text-xs text-center font-medium" :class="picked && take > 0 && !payAmtOver && !splitValidationError && smsCode.trim().length === 6 ? 'btn-vapor' : 'btn-dark'" data-qa="member-pay" @click="confirmMemberPay()">{{ picked ? (maxTake > 0 ? (take > 0 ? '验证并扣除余额 ' + fmt(take) : '请输入扣款金额') : '卡里没有余额') : '请先输入手机号查卡' }}</view>
        <view v-else-if="cardOnlyMode" class="as-btn w-full py-3 rounded-full text-xs text-center font-medium" :class="fullPhone ? 'btn-vapor' : 'btn-dark opacity-50'" data-qa="member-open-card-confirm" @click="fullPhone && !live.busy && openCardOnly()">{{ fullPhone ? '确认办卡' : '请先输入 11 位手机号' }}</view>
        <view v-else class="as-btn w-full py-3 rounded-full text-xs text-center font-medium" :class="pri > 0 ? 'btn-vapor' : 'btn-dark'" data-qa="member-topup" @click="pri > 0 && !live.busy && topup()">{{ pri > 0 ? '确认充值 ' + fmt(pri) + (gif > 0 ? ' · 送 ' + fmt(gif) : '') : '请填写充值金额' }}</view>
      </view>

      <!-- 1.0.10 今日-14（4A）：充值赠商品券一键验券出单确认层（独立幂等，充值与验券彻底解耦） -->
      <view v-if="topupRedeemOpen" class="absolute inset-0 z-20 flex flex-col justify-end" data-qa="topup-redeem-modal">
        <view class="absolute inset-0 bg-black/80" @click="skipTopupRedeem()"></view>
        <view class="relative z-10 w-full sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.14] p-5 space-y-3 k64-safe-b">
          <view class="text-sm font-semibold text-[#F4F6FA]">充值已到账 · 是否立即验券出单？</view>
          <view class="text-[11px] text-[#8E95A8]">本次充值获赠 {{ topupRedeemCoupons.length }} 张商品券，确认将自动验券出单（暂不验券则留在会员券包）：</view>
          <view class="p-3 rounded-2xl bg-[#08080C] border border-white/[0.08] space-y-1.5" style="max-height:130px;overflow-y:auto;">
            <view v-for="cp in topupRedeemCoupons" :key="'tr-' + cp.id" class="flex items-center justify-between text-xs">
              <text class="text-[#F4F6FA] truncate">{{ cp.productName }}</text>
              <text class="font-mono-num text-[10px] text-[#8E95A8] shrink-0">{{ cp.code }}</text>
            </view>
          </view>
          <view class="space-y-1.5">
            <view class="text-[10.5px] text-[#8E95A8]">出单桌台{{ seatedTables.length ? '' : '（当前无在座桌台，请暂存券包）' }}</view>
            <view v-if="seatedTables.length" class="flex flex-wrap gap-1.5">
              <view
                v-for="st in seatedTables"
                :key="'st-' + st.tid"
                class="as-btn px-3 py-1.5 rounded-full text-xs font-mono-num"
                :class="topupRedeemTable === st.tid ? 'btn-silver font-semibold' : 'btn-dark text-[#9DA4B8]'"
                @click="topupRedeemTable = st.tid"
              >{{ st.tid }} 桌</view>
            </view>
          </view>
          <view class="grid grid-cols-2 gap-2 pt-1">
            <view class="as-btn py-2.5 rounded-full btn-dark text-xs text-center text-[#CFD6E6]" data-qa="topup-redeem-skip" @click="skipTopupRedeem()">留存券包</view>
            <view class="as-btn py-2.5 rounded-full text-xs text-center font-medium" :class="topupRedeemTable && !topupRedeemBusy ? 'btn-vapor' : 'btn-dark opacity-50'" data-qa="topup-redeem-confirm" @click="confirmTopupRedeem()">{{ topupRedeemBusy ? '出单中…' : '确认验券' }}</view>
          </view>
        </view>
      </view>
    </view>

    <!-- v1.4.0 Slice 1 (#2 Helium P1-1)：置于 .sheet-up 之外，避免 transform + overflow-hidden 囚禁 position:fixed 与 z-index:80 -->
    <CouponRedeemConfirmModal
      :open="payCouponConfirmOpen"
      :group="payCouponConfirmGroup"
      :table-unpaid="payWholeDueYuan"
      :min-diff="payMinDiffYuan"
      :group-due="payGroupDueYuan"
      :auto-wipe-off="payAutoWipeYuan"
      :busy="redeemingBusy || live.busy"
      @close="payCouponConfirmOpen = false; payCouponConfirmGroup = null"
      @confirm="onPayCouponConfirmSubmit"
    />
  </view>
</template>
