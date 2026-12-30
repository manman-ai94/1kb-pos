<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 0.9.2 #4 & 0.9.6 #16 统一验券弹窗：
// - 支持抖音券 / 美团券 / 系统赠送商品券（1K...），扫码、输码或手机号查券一键核销
// - 结账页打钩团购点验券：锁定 targetItem 直接抵扣，不重复挂单
// - 结账页未打钩点验券：扫码或确认时若本桌有已点待验券团购商品，弹窗询问是否抵扣该已点团购商品
import { computed, onMounted, ref, watch } from 'vue'
import { state as coreState, tmp, fmt, showToast, closeOverlay, activeSubBill } from '../core'
import { renderTableDetailSheet, scanVerifyGrouponNow } from '../logic/tables'
import { live, whoNow, fetchPayMethods, memberCouponsByPhone, loadPay, redeemVoucherBatchNow, refreshTables, isQuickCheckout, checkoutOrderId, quickCheckoutSubBill, quickCheckoutUnpaidYuan, quickCheckoutSettled, finishQuickCheckout } from '../live'
import * as Api from '@/api/bar'
import { yuan } from '../live/shared'
import {
  type MergedCouponGroup,
  filterCashierCoupons,
  mergeCoupons,
  describeGrouponSet,
  voucherOverflowAmount,
} from '../logic/couponCombo'
import CouponRedeemConfirmModal from './CouponRedeemConfirmModal.vue'

const props = defineProps<{
  tid: string
  fromCheckout?: boolean
  targetItem?: any
  preselectedItem?: any
  pendingGrouponItems?: any[]
  orderId?: number
}>()
const state = coreState as any

// 1.3.0 Slice 3：美团券与抖音券独立开关（从支付方式配置读取）
const meituanOn = ref(true)
const douyinOn = ref(true)
const grouponSets = computed<any[]>(() =>
  (state.menu || []).filter((m: any) => {
    if (!m.isGroupPkg) return false
    const pf = Number(m._platform || (m.specs && String(m.specs[0]).includes('抖音') ? 2 : 1))
    if (pf === 1 && !meituanOn.value) return false
    if (pf === 2 && !douyinOn.value) return false
    return true
  }),
)
const pendingList = computed<any[]>(() => Array.isArray(props.pendingGrouponItems) ? props.pendingGrouponItems.filter((x: any) => x && x.isGroupPkg && !x.paidOnline) : [])
const lockedTarget = computed<any>(() => (props.targetItem && props.targetItem.isGroupPkg ? props.targetItem : null))
const preferredPending = computed<any>(() =>
  (props.preselectedItem && props.preselectedItem.isGroupPkg && !props.preselectedItem.paidOnline ? props.preselectedItem : null)
  || pendingList.value[0]
  || null
)

// P1-15 & 0.9.11 Bug#1：门店仅 1 个团购套餐或结账页已有预选/待核团购商品时默认对准该套餐；其余多套餐场景强制手选防核错
const selectedId = ref<string>(
  lockedTarget.value
    ? String(lockedTarget.value._gid || lockedTarget.value.menuId || '')
    : preferredPending.value
      ? String(preferredPending.value._gid || preferredPending.value.menuId || '')
      : grouponSets.value.length === 1
        ? String(grouponSets.value[0]._gid || grouponSets.value[0].id)
        : ''
)
const code = ref<string>('')
const phone = ref<string>('')
const coupons = ref<any[]>([])
const loadingCoupons = ref(false)
const queriedPhone = ref(false)

// 1.0.10 昨日-25 & 1.0.13 #5 #6 #9 #10：按券类合并显示 ×N（代金券在前），支持多张确认数量与可选套餐换品选择
const mergedVoucherGroups = computed<MergedCouponGroup[]>(() =>
  mergeCoupons(coupons.value.filter((c: any) => Number(c.couponType || 1) === 2), state.menu || []),
)
const mergedProductGroups = computed<MergedCouponGroup[]>(() =>
  mergeCoupons(coupons.value.filter((c: any) => Number(c.couponType || 1) !== 2), state.menu || []),
)
const redeemingBusy = ref(false)
const confirmOpen = ref(false)
const confirmGroup = ref<MergedCouponGroup | null>(null)
const confirmSnapOid = ref<number>(0)
const confirmGrouponSet = ref<any | null>(null)
const pendingGrouponClean = ref<string>('')
const pendingGrouponGid = ref<any>(undefined)
const lastQueriedPhone = ref<string>('')
let couponSeq = 0
const currentTableObj = computed<any>(() => (state.tables || []).find((x: any) => x.id === props.tid) || null)
const currentSubBill = computed<any>(() => (props.fromCheckout && isQuickCheckout() ? quickCheckoutSubBill() : activeSubBill(currentTableObj.value)))
const currentOrderId = computed<number>(() => {
  if (props.orderId && Number(props.orderId) > 0) return Number(props.orderId)
  if (props.fromCheckout && isQuickCheckout()) return checkoutOrderId()
  return Number((currentSubBill.value && currentSubBill.value._orderId) || 0)
})
const livePayInfo = ref<any>(null)
async function refreshLivePayInfo() {
  if (!live.on || !currentOrderId.value) { livePayInfo.value = null; return }
  try {
    livePayInfo.value = await Api.getPayInfo(currentOrderId.value)
  } catch (e) {}
}
const tableUnpaidYuan = computed<number>(() => {
  if (live.on && livePayInfo.value && livePayInfo.value.normalDue != null) {
    return Math.max(0, yuan(livePayInfo.value.normalDue))
  }
  if (props.fromCheckout && isQuickCheckout()) return quickCheckoutUnpaidYuan()
  const sb = currentSubBill.value
  if (!sb) return 0
  if (sb._unpaid != null) return Math.max(0, Number(sb._unpaid) || 0)
  // Helium F10：兜底求和剔除团购套餐与已结批次（团购不可用门店代金券抵扣）并扣除单品折扣
  return (sb.items || []).reduce((s: number, it: any) => {
    if (!it || it.gifted || it.voided || it.paidOnline || it.isGroupPkg || it._batchSettled) return s
    return s + Math.max(0, Number(it.price || 0) * Number(it.qty || 1) - Number(it._promoOff || 0) / 100 - Number(it._memberPriceOff || 0) / 100)
  }, 0)
})
const tableMinDiffYuan = computed<number>(() => {
  if (live.on && livePayInfo.value && livePayInfo.value.minDiff != null) {
    return Math.max(0, yuan(livePayInfo.value.minDiff))
  }
  const sb = currentSubBill.value
  return sb && sb._minDiff != null ? Math.max(0, Number(sb._minDiff) || 0) : 0
})
const tableGroupDueYuan = computed<number>(() => {
  if (live.on && livePayInfo.value && livePayInfo.value.setDue != null) {
    return Math.max(0, yuan(livePayInfo.value.setDue))
  }
  return pendingList.value.reduce((s: number, it: any) => s + Number(it.price || 0) * Math.max(1, (Number(it.qty) || 1) - (Number(it._couponCount) || 0)), 0)
})
const tableAutoWipeYuan = computed<number>(() => {
  if (live.on && livePayInfo.value && livePayInfo.value.autoWipeOff != null) {
    return Math.max(0, yuan(livePayInfo.value.autoWipeOff))
  }
  return 0
})
const voucherCapYuan = computed<number>(() =>
  Math.max(0, Math.round((tableUnpaidYuan.value + tableAutoWipeYuan.value - tableMinDiffYuan.value) * 100) / 100),
)

function grouponSummaryOf(m: any): string {
  return describeGrouponSet(m, state.menu || []).summary
}

// 1.3.0 Slice 3 (Carbon P1-4)：当美团/抖音独立开关异步更新 grouponSets 时，联动清理被停用的选中项并在仅剩 1 套餐时自动补选
watch(grouponSets, (list) => {
  if (lockedTarget.value) return
  const validIds = list.map((m: any) => String(m._gid || m.id))
  if (selectedId.value && !validIds.includes(selectedId.value)) {
    selectedId.value = ''
  }
  if (!selectedId.value && validIds.length === 1) {
    selectedId.value = validIds[0]
  }
})

const isMemberCouponCode = computed(() => /^1K/i.test(code.value.trim()))
const canSubmit = computed(() => {
  const clean = code.value.trim()
  if (clean.length < 4) return false
  if (lockedTarget.value) return !isMemberCouponCode.value
  if (isMemberCouponCode.value) return true
  if (pendingList.value.length > 0) return true
  return grouponSets.value.length <= 1 || !!selectedId.value
})

function onClose() {
  if (props.fromCheckout) closeOverlay()
  else renderTableDetailSheet()
}

function pickSet(m: any) {
  selectedId.value = String(m._gid || m.id)
}

function fmtExpire(raw: any) {
  if (!raw) return '长期有效'
  const p2 = (n: number) => String(n).padStart(2, '0')
  if (Array.isArray(raw) && raw.length >= 3) {
    return `有效期至 ${raw[0]}-${p2(Number(raw[1]))}-${p2(Number(raw[2]))}`
  }
  if (typeof raw === 'string' && /^\d{4}-\d{2}-\d{2}/.test(raw.trim())) {
    return `有效期至 ${raw.trim().slice(0, 10)}`
  }
  const d = new Date(Number(raw))
  if (Number.isNaN(d.getTime())) return String(raw).slice(0, 10)
  return `有效期至 ${d.getFullYear()}-${p2(d.getMonth() + 1)}-${p2(d.getDate())}`
}

async function queryMemberCoupons(overridePhone?: string) {
  const clean = String(overridePhone != null ? overridePhone : phone.value).replace(/\D/g, '').trim()
  if (!/^1\d{10}$/.test(clean)) return showToast('请输入 11 位会员手机号查询系统赠券', true)
  phone.value = clean
  lastQueriedPhone.value = clean
  queriedPhone.value = true
  // 1.0.10 昨日-25 & Helium P0-1：同店同人同桌同单 5 分钟内内存记忆上次查券手机号（翻台/换桌/切店立即失效，防串单误核销）
  ;(tmp as any)._lastVerifyPhone = { phone: clean, tid: props.tid, orderId: currentOrderId.value, who: whoNow(), ts: Date.now() }
  if (live.on) {
    const seq = ++couponSeq
    loadingCoupons.value = true
    try {
      const list = await memberCouponsByPhone(clean)
      if (seq !== couponSeq) return
      coupons.value = filterCashierCoupons(list || [])
    } finally {
      if (seq === couponSeq) loadingCoupons.value = false
    }
    return
  }
  const all = Array.isArray(state._demoCoupons) ? state._demoCoupons : []
  coupons.value = all.filter((c: any) => c.phone === clean && Number(c.status) === 0)
}

onMounted(async () => {
  if (live.on) {
    refreshLivePayInfo()
    fetchPayMethods('pos_order').then((pms) => {
      // Carbon P1-5：合法空数组 [] 也必须覆盖，不能用 pms.length 守卫退回全开
      if (Array.isArray(pms)) {
        meituanOn.value = pms.some((x) => x.code === 'meituan')
        douyinOn.value = pms.some((x) => x.code === 'douyin')
      }
    }).catch(() => {})
  }
  const tbl = (state.tables || []).find((x: any) => x.id === props.tid)
  const mem = (tmp as any)._lastVerifyPhone
  const curWho = whoNow()
  const curOid = currentOrderId.value
  const memValid = !!(
    mem
    && mem.who === curWho
    && mem.tid === props.tid
    && (live.on ? (curOid > 0 && Number(mem.orderId) === curOid) : true)
    && (Date.now() - Number(mem.ts || 0) < 300000)
    && /^1\d{10}$/.test(String(mem.phone || ''))
  )
  if (mem && !memValid) {
    ;(tmp as any)._lastVerifyPhone = null
  }
  const candPhone = (memValid ? String(mem.phone) : '')
    || (tbl && tbl.reservePhone)
    || (tbl && tbl.topupOrders && tbl.topupOrders[0] && tbl.topupOrders[0].phone)
    || ''
  if (/^1\d{10}$/.test(String(candPhone))) {
    phone.value = String(candPhone)
    queryMemberCoupons()
  }
})

async function finishVerify(
  clean: string,
  gid?: any,
  targetItemId?: any,
  opts?: { codes?: string[]; itemPicks?: any[]; groupPicks?: { groupIndex: number; productIds: number[] }[]; picks?: { line: number; productId: number; quantity: number }[] },
) {
  const mergedOpts = { ...(opts || {}), orderId: currentOrderId.value || undefined }
  const ok = await scanVerifyGrouponNow(props.tid, clean, gid, targetItemId, !!props.fromCheckout, false, mergedOpts)
  if (ok && props.fromCheckout && live.on) {
    await loadPay().catch(() => {})
    if (quickCheckoutSettled()) {
      finishQuickCheckout(`${props.tid || '直点单'} 验券并结清成功`)
      return ok
    }
    // 0.9.6 P1-4：若从「未结·待核券」按单分账入口进入且抵扣完已无待付单品，自动退出 splitMode 以便直接 ¥0 结清退回
    if (state.checkout.splitMode) {
      const sb = isQuickCheckout() ? quickCheckoutSubBill() : activeSubBill(state.tables.find((x: any) => x.id === props.tid))
      const sel = state.checkout.splitSelected || []
      const hasNormalLeft = !!(sb && sb.items.some((i: any) => sel.includes(i.uid) && !i.isGroupPkg && !i.gifted && !i.paidOnline && !i.voided))
      if (!hasNormalLeft) {
        state.checkout.splitMode = false
        state.checkout.splitSelected = []
      }
    }
  }
  return ok
}

function openGrouponPickIfNeeded(clean: string, gid?: any): boolean {
  if (!gid || /^1K/i.test(clean)) return false
  const hit = grouponSets.value.find((m: any) => String(m._gid || m.id) === String(gid))
  if (!hit) return false
  const info = describeGrouponSet(hit, state.menu || [])
  if (!info.hasOptionalLine) return false
  confirmSnapOid.value = currentOrderId.value
  pendingGrouponClean.value = clean
  pendingGrouponGid.value = gid
  confirmGroup.value = null
  confirmGrouponSet.value = hit
  confirmOpen.value = true
  return true
}

// 1.1.0 L3 P1-8：自定义 3 按钮选择层（抵扣此项 / 另挂新项 / 取消），彻底消除 uni.showModal res.cancel 误触发核销写操作
const offsetPrompt = ref<{ clean: string; cand: any; snapOid: number } | null>(null)

function promptOffsetIfNeeded(clean: string) {
  // 0.9.6 #16 & 0.9.11 Bug#1：结账页点击两个验券统一先找本桌已点关联团购商品，提示是否直接抵扣（抵扣此项 / 另挂新项 / 取消）
  const bySel = selectedId.value
    ? pendingList.value.find((x: any) => String(x._gid || x.menuId) === selectedId.value)
    : null
  const byPre = props.preselectedItem
    ? pendingList.value.find((x: any) => x.uid === props.preselectedItem.uid)
    : null
  // 当已选定具体团购套餐（如店员主动切选套餐 B）时仅匹配同套餐待核销项，严禁回退误抵不同 SKU
  const samePre = byPre && selectedId.value && String(byPre._gid || byPre.menuId) === selectedId.value ? byPre : null
  const cand = selectedId.value ? (samePre || bySel) : (byPre || pendingList.value[0])
  if (!cand) return false
  offsetPrompt.value = { clean, cand, snapOid: currentOrderId.value }
  return true
}

async function onOffsetPromptChoice(mode: 'offset' | 'new') {
  const p = offsetPrompt.value
  offsetPrompt.value = null
  if (!p || redeemingBusy.value || live.busy) return
  if (live.on && p.snapOid > 0 && currentOrderId.value !== p.snapOid) {
    showToast('当前桌台订单已变更，请重新核对后再验券', true)
    return
  }
  if (mode === 'offset') {
    const tidVal = live.on ? Number(p.cand._id) : (p.cand._id || p.cand.uid)
    redeemingBusy.value = true
    try {
      await finishVerify(p.clean, p.cand._gid || undefined, tidVal)
    } finally {
      redeemingBusy.value = false
    }
  } else {
    const rawId = selectedId.value || String(p.cand._gid || p.cand.menuId || '')
    if (grouponSets.value.length > 1 && !rawId) {
      showToast('另生成新商品请先点选下方对应团购套餐', true)
      return
    }
    const gid = live.on && /^\d+$/.test(rawId) ? Number(rawId) : (rawId || undefined)
    if (openGrouponPickIfNeeded(p.clean, gid)) return
    redeemingBusy.value = true
    try {
      await finishVerify(p.clean, gid, undefined)
    } finally {
      redeemingBusy.value = false
    }
  }
}

function triggerScan() {
  // P0-7：真店模式下扫码取消或失败严禁自动填入模拟券码，杜绝误点记入假团购实收
  if (typeof uni !== 'undefined' && typeof uni.scanCode === 'function') {
    try {
      uni.scanCode({
        onlyFromCamera: false,
        success: (res: any) => {
          const raw = String((res && res.result) || '').trim()
          if (raw) {
            const clean = raw.slice(0, 32)
            code.value = clean
            // 0.9.6 #16 结账页未打钩团购商品时，扫码完成立即弹出提示询问是否抵扣已点团购商品
            if (!lockedTarget.value && !/^1K/i.test(clean) && pendingList.value.length > 0) {
              promptOffsetIfNeeded(clean)
            } else {
              showToast('已识别券码，点击确认即可核销')
            }
          }
        },
        fail: () => {
          if (!live.on) {
            const clean = 'MT' + String(Date.now()).slice(-10)
            code.value = clean
            if (!lockedTarget.value && pendingList.value.length > 0) promptOffsetIfNeeded(clean)
            else showToast('演示模式：已填入测试券码')
          } else {
            showToast('未识别到券码，请重新扫码或手动输入', true)
          }
        },
      })
      return
    } catch (e) {}
  }
  if (!live.on) {
    const clean = 'MT' + String(Date.now()).slice(-10)
    code.value = clean
    if (!lockedTarget.value && pendingList.value.length > 0) promptOffsetIfNeeded(clean)
    else showToast('演示模式：已模拟填入测试券码')
  } else {
    showToast('当前环境不支持摄像头扫码，请手动输入券码', true)
  }
}

async function executeVoucherCodes(codes: string[], confirmOverflow: boolean, snapOid: number) {
  if (!codes.length || live.busy || redeemingBusy.value) return
  if (live.on && snapOid > 0 && currentOrderId.value !== snapOid) {
    showToast('当前桌台订单已变更，请重新核对后再抵扣', true)
    return
  }
  if (!live.on) return showToast('演示模式暂不支持核销代金券')
  redeemingBusy.value = true
  try {
    if (props.fromCheckout) {
      const res = await redeemVoucherBatchNow(codes, confirmOverflow)
      if (res) {
        confirmOpen.value = false
        confirmGroup.value = null
        if ((res as any).autoSettled || (res as any).keptOpenSettled) return
        await refreshLivePayInfo()
        if (/^1\d{10}$/.test(lastQueriedPhone.value)) await queryMemberCoupons(lastQueriedPhone.value)
      }
      return
    }
    if (!currentOrderId.value) return showToast('未找到本桌订单号', true)
    live.busy = true
    try {
      const res = await Api.redeemMemberVoucherBatch(currentOrderId.value, codes, confirmOverflow)
      await refreshTables().catch(() => {})
      const cnt = Number((res && res.count) || codes.length)
      confirmOpen.value = false
      confirmGroup.value = null
      if (res && res.autoSettled) {
        closeOverlay()
        if (!state.autoClearAfterPay && props.tid) {
          state.activeTableId = props.tid
          renderTableDetailSheet()
        }
        showToast(state.autoClearAfterPay ? '代金券已抵清并自动清台' : '代金券已抵清，本单已自动结账（暂不清台）')
        return
      }
      if (res && res.keptOpenSettled) {
        closeOverlay()
        if (props.tid) {
          state.activeTableId = props.tid
          renderTableDetailSheet()
        }
        showToast('已核销代金券抵清，保持在桌未清')
        return
      }
      showToast(`已核销 ${cnt} 张代金券，抵扣 ${fmt(yuan((res && res.totalActualDiscount) || 0))}（不计入实收）`)
      await refreshLivePayInfo()
      if (/^1\d{10}$/.test(lastQueriedPhone.value)) await queryMemberCoupons(lastQueriedPhone.value)
    } catch (e: any) {
      showToast((e && e.message) || '代金券核销失败', true)
    } finally {
      live.busy = false
    }
  } finally {
    redeemingBusy.value = false
  }
}

async function executeProductCodes(
  codes: string[],
  itemPicks: any[] | undefined,
  groupPicks: { groupIndex: number; productIds: number[] }[] | undefined,
  snapOid: number,
) {
  if (!codes.length || live.busy || redeemingBusy.value) return
  if (live.on && snapOid > 0 && currentOrderId.value !== snapOid) {
    showToast('当前桌台订单已变更，请重新核对后再核销', true)
    return
  }
  redeemingBusy.value = true
  try {
    code.value = String(codes[0])
    const ok = await finishVerify(String(codes[0]), undefined, undefined, {
      codes: codes.length > 1 ? codes : undefined,
      itemPicks: itemPicks && itemPicks.length ? itemPicks : undefined,
      groupPicks: groupPicks && groupPicks.length ? groupPicks : undefined,
    })
    if (ok) {
      confirmOpen.value = false
      confirmGroup.value = null
      if (/^1\d{10}$/.test(lastQueriedPhone.value)) await queryMemberCoupons(lastQueriedPhone.value)
    }
  } finally {
    redeemingBusy.value = false
  }
}

async function onTapCouponGroup(g: MergedCouponGroup) {
  if (!g || !g.first || !g.codes.length || live.busy || redeemingBusy.value) return
  const snapOid = currentOrderId.value
  if (g.couponType === 2) {
    if (live.on && !livePayInfo.value && snapOid > 0) await refreshLivePayInfo()
    if (voucherCapYuan.value <= 0) {
      return showToast('本桌暂无可抵扣的非低消未结消费，需先点单后方可核销代金券', true)
    }
    const over = voucherOverflowAmount(Number(g.first.faceValue || 0), 1, voucherCapYuan.value)
    const willAutoSettle = tableMinDiffYuan.value <= 0 && tableGroupDueYuan.value <= 0 && voucherCapYuan.value > 0 && yuan(Number(g.first.faceValue || 0)) >= voucherCapYuan.value
    if (g.count > 1 || over > 0 || willAutoSettle) {
      confirmSnapOid.value = snapOid
      confirmGrouponSet.value = null
      confirmGroup.value = g
      confirmOpen.value = true
      return
    }
    await executeVoucherCodes([g.codes[0]], false, snapOid)
    return
  }
  if (g.count > 1 || g.hasOptionalCombo) {
    confirmSnapOid.value = snapOid
    confirmGrouponSet.value = null
    confirmGroup.value = g
    confirmOpen.value = true
    return
  }
  await executeProductCodes([g.codes[0]], undefined, undefined, snapOid)
}

async function onConfirmModalSubmit(payload: {
  qty: number
  codes: string[]
  confirmOverflow: boolean
  itemPicks?: any[]
  groupPicks?: { groupIndex: number; productIds: number[] }[]
  grouponPicks?: { line: number; productId: number; quantity: number }[]
}) {
  if (redeemingBusy.value || live.busy) return
  if (confirmGrouponSet.value) {
    if (live.on && confirmSnapOid.value > 0 && currentOrderId.value !== confirmSnapOid.value) {
      showToast('当前桌台订单已变更，请重新核对后再核销', true)
      return
    }
    const clean = pendingGrouponClean.value
    const gid = pendingGrouponGid.value
    redeemingBusy.value = true
    try {
      const ok = await finishVerify(clean, gid, undefined, { picks: payload.grouponPicks })
      if (ok) {
        confirmOpen.value = false
        confirmGrouponSet.value = null
      }
    } finally {
      redeemingBusy.value = false
    }
    return
  }
  const g = confirmGroup.value
  if (!g) return
  const snapOid = confirmSnapOid.value
  if (g.couponType === 2) {
    await executeVoucherCodes(payload.codes, payload.confirmOverflow, snapOid)
  } else {
    await executeProductCodes(payload.codes, payload.itemPicks, payload.groupPicks, snapOid)
  }
}

async function confirmVerify() {
  if (redeemingBusy.value || live.busy) return
  const clean = code.value.trim()
  if (clean.length < 4) return showToast('请输入或扫描 4 位以上券码', true)
  // 分支 1：结账页已勾选团购商品 → 直接抵扣该已点团购商品
  if (lockedTarget.value) {
    if (isMemberCouponCode.value) return showToast('系统赠送商品券不可抵扣第三方团购套餐', true)
    const tidVal = live.on ? Number(lockedTarget.value._id) : (lockedTarget.value._id || lockedTarget.value.uid)
    redeemingBusy.value = true
    try {
      await finishVerify(clean, lockedTarget.value._gid || undefined, tidVal)
    } finally {
      redeemingBusy.value = false
    }
    return
  }
  // 分支 2：结账页未勾选团购商品，但本桌已有待验券团购商品 → 弹窗询问是否抵扣
  if (!isMemberCouponCode.value && pendingList.value.length > 0) {
    promptOffsetIfNeeded(clean)
    return
  }
  if (!isMemberCouponCode.value && grouponSets.value.length > 1 && !selectedId.value) {
    return showToast('验抖音/美团券请先点选对应团购套餐', true)
  }
  if (isMemberCouponCode.value) {
    let hitVoucher = mergedVoucherGroups.value.find((g) => g.codes.some((cd) => cd.toUpperCase() === clean.toUpperCase()))
    let hitGroup = mergedProductGroups.value.find((g) => g.codes.some((cd) => cd.toUpperCase() === clean.toUpperCase()))
    // Helium Red-Team P1-5 & v1.4.0 Carbon P1-3：手输/扫码 1K 券码未先查手机号时，实时按码拉取券元数据，分流代金券确认或商品券选品确认
    if (!hitVoucher && !hitGroup && live.on) {
      const fetched = await Api.getMemberCoupons({ code: clean }).catch(() => [])
      const okOne = (fetched || []).find((x: any) => x && Number(x.status) === 0)
      if (okOne) {
        const merged = mergeCoupons([okOne], state.menu || [])
        if (merged.length) {
          if (merged[0].couponType === 2) hitVoucher = merged[0]
          else hitGroup = merged[0]
        }
      }
    }
    if (hitVoucher) {
      await onTapCouponGroup({ ...hitVoucher, codes: [clean], count: 1 })
      return
    }
    if (hitGroup && hitGroup.hasOptionalCombo) {
      confirmSnapOid.value = currentOrderId.value
      confirmGrouponSet.value = null
      confirmGroup.value = { ...hitGroup, codes: [clean], count: 1 }
      confirmOpen.value = true
      return
    }
  }
  const rawId = isMemberCouponCode.value ? '' : selectedId.value
  const gid = live.on && /^\d+$/.test(rawId) ? Number(rawId) : (rawId || undefined)
  if (!isMemberCouponCode.value && openGrouponPickIfNeeded(clean, gid)) return
  redeemingBusy.value = true
  try {
    await finishVerify(clean, gid, undefined)
  } finally {
    redeemingBusy.value = false
  }
}
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="onClose()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-3.5 k63-td-tall k64-safe-b flex flex-col overflow-hidden" data-qa="groupon-scan-modal">
      <view class="k63-op-head shrink-0">
        <view class="k63-op-head-l">
          <view class="k63-op-back" @click="onClose()">‹</view>
          <view class="min-w-0">
            <view class="text-sm font-semibold text-[#F3F4F8]">{{ tid }} {{ lockedTarget ? '验券抵扣' : '验券' }}</view>
            <view class="text-[10px] text-[#8E93A4] mt-0.5">{{ lockedTarget ? '扫码或输码核销，直接抵扣已点团购商品' : '抖音券 / 美团券 / 系统赠送商品券统一核销，商品自动挂入本桌' }}</view>
          </view>
        </view>
      </view>

      <scroll-view scroll-y class="flex-1" style="height:0;min-height:0">
        <view class="space-y-3.5">
          <!-- 0.9.6 #16 锁定抵扣已点团购商品提示卡 -->
          <view v-if="lockedTarget" class="p-3 rounded-2xl card-crimson space-y-1" data-qa="groupon-offset-target">
            <view class="flex items-center justify-between text-xs">
              <text class="text-[#F4F6FA] font-semibold truncate">抵扣已点：{{ lockedTarget.name }} ×{{ lockedTarget.qty || 1 }}</text>
              <text class="font-mono-num text-[#CFD6E6] shrink-0">{{ fmt(lockedTarget.price) }}</text>
            </view>
            <view class="text-[10px] text-[#9DA4B8]">扫抖音 / 美团券码或手动输入，确认后直接抵扣此团购商品（不重复下单）</view>
          </view>

          <!-- 统一券码输入 + 扫码按钮 -->
          <view class="k63-scan-row">
            <input
              :value="code"
              :maxlength="32"
              :placeholder="lockedTarget ? '扫一扫或输入抖音/美团核销码' : '输入抖音/美团/系统赠券码（如 1K...）'"
              placeholder-style="color:#6A6E80"
              class="flex-1 px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.12] font-mono-num text-sm text-[#F3F4F8]"
              data-qa="groupon-code-input"
              @input="code = ($event as any).detail.value"
            />
            <view class="as-btn k63-scan-btn" data-qa="groupon-scan-btn" @click="triggerScan()">扫一扫</view>
          </view>

          <view v-if="isMemberCouponCode && !lockedTarget" class="px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.12] text-[11px] text-[#CFD6E6]">
            已识别为系统赠送商品券 · 点下方确认后直接将赠品挂入本桌，无需选择团购套餐
          </view>

          <!-- 按手机号速查系统赠送商品券（锁定抵扣团购商品时隐藏） -->
          <view v-if="!lockedTarget" class="rounded-2xl bg-[#08080C] border border-white/[0.08] p-3 space-y-2">
            <view class="flex items-center justify-between text-[11px]">
              <text class="text-[#CFD6E6] font-medium">系统赠送商品券（按会员手机号查券）</text>
              <text v-if="coupons.length" class="text-[10px] font-mono-num text-[#8E93A4]">可用 {{ coupons.length }} 张</text>
            </view>
            <view class="flex items-center gap-2">
              <input
                :value="phone"
                type="number"
                :maxlength="11"
                placeholder="输入会员 11 位手机号查可用赠券"
                placeholder-style="color:#6A6E80"
                class="flex-1 px-3 py-2 rounded-xl bg-[#101016] border border-white/[0.1] font-mono-num text-xs text-[#F3F4F8]"
                data-qa="coupon-phone-input"
                @input="phone = ($event as any).detail.value"
              />
              <view class="as-btn btn-dark px-3 py-2 rounded-xl text-[11px] shrink-0" data-qa="coupon-phone-search" @click="queryMemberCoupons()">{{ loadingCoupons ? '查询中' : '查赠券' }}</view>
            </view>
            <view v-if="coupons.length" class="space-y-2">
              <view v-if="mergedVoucherGroups.length" class="space-y-1.5">
                <view class="px-2.5 py-1.5 rounded-xl text-[10.5px]" :class="voucherCapYuan > 0 ? 'bg-[#C4253D]/15 text-[#E5687D]' : 'bg-white/[0.04] text-[#9DA4B8]'" data-qa="voucher-consume-hint">
                  {{ voucherCapYuan > 0 ? ('本桌可抵未结/后结消费 ' + fmt(voucherCapYuan) + '，可点击下方代金券直接抵扣') : '本桌暂无可抵扣的非低消未结消费，需先点单后方可核销代金券' }}
                </view>
                <view
                  v-for="vg in mergedVoucherGroups"
                  :key="'vc-' + vg.key"
                  class="px-3 py-2 rounded-xl bg-[#101016] border border-white/[0.08] flex items-center justify-between gap-2"
                  data-qa="member-voucher-row"
                >
                  <view class="min-w-0">
                    <view class="flex items-center gap-1.5">
                      <text class="px-1.5 py-0.5 rounded text-[9px] bg-[#C4253D]/25 text-[#E5687D] shrink-0">代金券</text>
                      <text class="text-xs font-medium text-[#F3F4F8] truncate">{{ vg.first.productName || '代金券' }} · 抵 {{ fmt(yuan(vg.first.faceValue || 0)) }}</text>
                      <text v-if="vg.count > 1" class="px-1.5 py-0.5 rounded-full text-[9.5px] font-mono-num bg-white/[0.1] text-[#E5E8F0] shrink-0">×{{ vg.count }}</text>
                    </view>
                    <view class="text-[10px] text-[#8E93A4] font-mono-num">{{ vg.first.code }}{{ vg.count > 1 ? (' 等 ' + vg.count + ' 张') : '' }} · {{ fmtExpire(vg.first.expireDate || vg.first.expireAt) }}</view>
                  </view>
                  <view class="as-btn px-3 py-1.5 rounded-full text-[11px] shrink-0" :class="voucherCapYuan > 0 ? 'btn-vapor' : 'btn-dark opacity-50'" data-qa="member-voucher-redeem" @click="onTapCouponGroup(vg)">{{ voucherCapYuan > 0 ? '抵扣' : '需点单' }}</view>
                </view>
              </view>
              <view v-if="mergedProductGroups.length" class="space-y-1.5">
                <view
                  v-for="pg in mergedProductGroups"
                  :key="'pc-' + pg.key"
                  class="px-3 py-2 rounded-xl bg-[#101016] border border-white/[0.08] flex items-center justify-between gap-2"
                  data-qa="member-coupon-row"
                >
                  <view class="min-w-0 flex-1">
                    <view class="flex items-center gap-1.5">
                      <text class="text-xs font-medium text-[#F3F4F8] truncate">{{ pg.first.productName }}</text>
                      <text v-if="pg.count > 1" class="px-1.5 py-0.5 rounded-full text-[9.5px] font-mono-num bg-white/[0.1] text-[#E5E8F0] shrink-0">×{{ pg.count }}</text>
                      <text v-if="pg.hasOptionalCombo" class="px-1.5 py-0.5 rounded text-[9px] bg-white/[0.08] text-[#CFD6E6] shrink-0">可选换品</text>
                    </view>
                    <view v-if="pg.comboSummary" class="text-[10px] text-[#9DA4B8] mt-0.5" style="white-space:normal;word-break:break-all;line-height:1.35;">含：{{ pg.comboSummary }}</view>
                    <view class="text-[10px] text-[#8E93A4] font-mono-num">{{ pg.first.code }}{{ pg.count > 1 ? (' 等 ' + pg.count + ' 张') : '' }} · {{ fmtExpire(pg.first.expireDate || pg.first.expireAt) }}</view>
                  </view>
                  <view class="as-btn btn-vapor px-3 py-1.5 rounded-full text-[11px] shrink-0" data-qa="member-coupon-redeem" @click="onTapCouponGroup(pg)">核销</view>
                </view>
              </view>
            </view>
            <view v-else-if="queriedPhone && !loadingCoupons" class="text-[10px] text-[#6A6E80] py-1">该手机号暂无可用系统商品券或代金券</view>
          </view>

          <!-- 抖音 / 美团团购套餐选择（锁定抵扣或系统券码时自动隐藏） -->
          <view v-if="grouponSets.length && !isMemberCouponCode && !lockedTarget" class="space-y-2">
            <view class="text-[11px] text-[#8E93A4]">抖音 / 美团团购套餐（验第三方团购券时点选）</view>
            <view class="space-y-1.5">
              <view
                v-for="m in grouponSets"
                :key="m.id"
                class="k63-reopen-card"
                :class="selectedId === String(m._gid || m.id) ? 'k63-reopen-on' : ''"
                @click="pickSet(m)"
              >
                <view class="flex items-center justify-between text-xs gap-2">
                  <view class="flex items-center gap-1.5 min-w-0">
                    <text v-if="m.specs && m.specs[0]" class="text-[9px] px-1.5 py-0.5 rounded bg-white/[0.08] text-[#CFD6E6] shrink-0">{{ String(m.specs[0]).replace('券核销', '') }}</text>
                    <text class="text-[#F3F4F8] font-medium truncate">{{ m.name }}</text>
                  </view>
                  <text class="font-mono-num text-[#F3F4F8] shrink-0">{{ fmt(m.price) }}</text>
                </view>
                <view v-if="grouponSummaryOf(m) || m.desc" class="text-[10px] text-[#8E93A4] mt-0.5" style="white-space:normal;word-break:break-all;line-height:1.35;">含：{{ grouponSummaryOf(m) || m.desc }}</view>
              </view>
            </view>
          </view>
        </view>
      </scroll-view>

      <view
        class="as-btn w-full py-3 rounded-full text-xs text-center font-medium shrink-0"
        :class="canSubmit ? 'btn-vapor' : 'btn-dark opacity-50'"
        data-qa="groupon-confirm-btn"
        @click="confirmVerify()"
      >{{ lockedTarget ? '确认验券抵扣该团购商品' : isMemberCouponCode ? '确认核销系统商品券' : '确认验券并挂入本桌' }}</view>

      <!-- 1.1.0 L3 P1-8：安全 3 按钮抵扣确认弹层（点蒙层或取消绝不触发核销写操作） -->
      <view v-if="offsetPrompt" class="fixed inset-0 z-50 flex items-center justify-center px-6" style="background:rgba(0,0,0,0.78);" @click="offsetPrompt = null">
        <view class="w-full rounded-2xl bg-[#101016] border border-white/[0.12] p-5 space-y-3" @click.stop>
          <view class="text-sm font-semibold text-[#F4F6FA]">是否抵扣已点团购？</view>
          <view class="text-xs text-[#9DA4B8] leading-relaxed">
            本桌已有已点待验券的团购商品「{{ offsetPrompt.cand.name }}」（{{ fmt(offsetPrompt.cand.price) }}），请确认用券码 {{ offsetPrompt.clean }} 抵扣此项，或另挂为新项：
          </view>
          <view class="space-y-2 pt-1">
            <view class="as-btn w-full py-2.5 rounded-full btn-vapor text-xs font-semibold text-center" @click="onOffsetPromptChoice('offset')">抵扣此项</view>
            <view class="as-btn w-full py-2.5 rounded-full btn-silver text-xs font-medium text-center" @click="onOffsetPromptChoice('new')">另挂新项</view>
            <view class="as-btn w-full py-2 rounded-full btn-dark text-xs text-[#9DA4B8] text-center" @click="offsetPrompt = null">取消</view>
          </view>
        </view>
      </view>
    </view>

    <!-- v1.4.0 Slice 1 (#2 Helium P1-1)：置于 .sheet-up 之外，避免 transform + overflow-hidden 囚禁 position:fixed 与 z-index:80 -->
    <CouponRedeemConfirmModal
      :open="confirmOpen"
      :group="confirmGroup"
      :groupon-set="confirmGrouponSet"
      :table-unpaid="tableUnpaidYuan"
      :min-diff="tableMinDiffYuan"
      :group-due="tableGroupDueYuan"
      :auto-wipe-off="tableAutoWipeYuan"
      :busy="redeemingBusy || live.busy"
      @close="confirmOpen = false; confirmGroup = null; confirmGrouponSet = null"
      @confirm="onConfirmModalSubmit"
    />
  </view>
</template>
