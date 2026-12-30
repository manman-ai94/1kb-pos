<script setup lang="ts">
defineOptions({ options: { virtualHost: true } })
// 1.0.13 #5 #6 #10 统一礼券多张确认 + 可选套餐换品 / 第三方团购可选行确认弹层
import { computed, ref, watch } from 'vue'
import { state as coreState, fmt, showToast } from '../core'
import { isQuickCheckout } from '../live'
import { yuan } from '../live/shared'
import {
  type MergedCouponGroup,
  type CouponComboEntry,
  type CouponSingleGroup,
  type CouponSingleGroupOption,
  type GrouponOptionalLine,
  describeCouponCombo,
  describeGrouponSet,
  initSwapPickState,
  initGroupPickState,
  validateAndBuildItemPicks,
  validateAndBuildGroupPicks,
  voucherOverflowAmount,
} from '../logic/couponCombo'

const props = defineProps<{
  open: boolean
  group: MergedCouponGroup | null
  grouponSet?: any | null
  tableUnpaid?: number
  minDiff?: number
  groupDue?: number
  autoWipeOff?: number
  busy?: boolean
}>()

const emit = defineEmits<{
  (e: 'close'): void
  (e: 'confirm', payload: {
    qty: number
    codes: string[]
    confirmOverflow: boolean
    itemPicks?: any[]
    groupPicks?: { groupIndex: number; productIds: number[] }[]
    grouponPicks?: { line: number; productId: number; quantity: number }[]
  }): void
}>()

const state = coreState as any

const qty = ref<number>(1)
const swapPicked = ref<Record<string, Record<number, number>>>({})
const groupPicked = ref<Record<number, number[]>>({})
const grouponLinePicked = ref<Record<number, number>>({})

const isVoucher = computed<boolean>(() => !!(props.group && props.group.couponType === 2))
const maxQty = computed<number>(() => {
  if (!props.group) return 1
  const raw = Math.max(1, Number(props.group.count) || 1)
  const perTbl = Number(props.group.maxPerTable || 0)
  const cap = perTbl > 0 ? Math.min(raw, perTbl, 20) : Math.min(raw, 20)
  return Math.max(1, cap)
})

const couponComboInfo = computed<{ summary: string; hasOptionalCombo: boolean; comboEntries: CouponComboEntry[]; couponGroups: CouponSingleGroup[] }>(() => {
  if (!props.group || isVoucher.value) return { summary: '', hasOptionalCombo: false, comboEntries: [], couponGroups: [] }
  return describeCouponCombo(props.group.first, state.menu || [])
})

const grouponInfo = computed<{ summary: string; hasOptionalLine: boolean; optionalLines: GrouponOptionalLine[] }>(() => {
  if (!props.grouponSet) return { summary: '', hasOptionalLine: false, optionalLines: [] }
  return describeGrouponSet(props.grouponSet, state.menu || [])
})

const faceYuanEach = computed<number>(() => (props.group ? yuan(props.group.first.faceValue || 0) : 0))
const totalFaceYuan = computed<number>(() => Math.round(faceYuanEach.value * qty.value * 100) / 100)
const voucherCapYuan = computed<number>(() => {
  const unpaid = Math.max(0, Number(props.tableUnpaid || 0))
  const autoWipe = Math.max(0, Number(props.autoWipeOff || 0))
  const minD = Math.max(0, Number(props.minDiff || 0))
  return Math.max(0, Math.round((unpaid + autoWipe - minD) * 100) / 100)
})
const overflowYuan = computed<number>(() => {
  if (!isVoucher.value || !props.group) return 0
  return voucherOverflowAmount(Number(props.group.first.faceValue || 0), qty.value, voucherCapYuan.value)
})
// 1.4.0 #4（K1）→ 1.5.0 #8（Hydrogen P2-2）：代金券仅可抵扣非低消/非团购金额；
// 关「付款后自动清台」且在物理桌时保持 STATUS_OPEN 留桌（keptOpenSettled），仅开自动清台或吧台直点才自动结账
const willClearDueByVoucher = computed<boolean>(() => {
  if (!isVoucher.value || !props.group) return false
  const minD = Math.max(0, Number(props.minDiff || 0))
  const grpD = Math.max(0, Number(props.groupDue || 0))
  return minD <= 0 && grpD <= 0 && voucherCapYuan.value > 0 && totalFaceYuan.value >= voucherCapYuan.value
})
const willKeepOpenSettled = computed<boolean>(() => willClearDueByVoucher.value && !state.autoClearAfterPay && !isQuickCheckout())
const willAutoSettle = computed<boolean>(() => willClearDueByVoucher.value && !willKeepOpenSettled.value)

watch(
  () => [props.open, props.group && props.group.key, props.grouponSet && props.grouponSet.id],
  () => {
    if (!props.open) return
    qty.value = 1
    if (props.group && !isVoucher.value) {
      const info = describeCouponCombo(props.group.first, state.menu || [])
      swapPicked.value = initSwapPickState(info.comboEntries)
      groupPicked.value = initGroupPickState(info.couponGroups)
    } else {
      swapPicked.value = {}
      groupPicked.value = {}
    }
    if (props.grouponSet) {
      const gi = describeGrouponSet(props.grouponSet, state.menu || [])
      const next: Record<number, number> = {}
      gi.optionalLines.forEach((ln) => {
        const firstOk = ln.options.find((o) => !o.soldOut)
        if (firstOk) next[ln.lineIndex] = firstOk.productId
      })
      grouponLinePicked.value = next
    } else {
      grouponLinePicked.value = {}
    }
  },
  { immediate: true },
)

function stepQty(d: number) {
  const nv = Math.max(1, Math.min(maxQty.value, qty.value + d))
  if (nv > qty.value && !isVoucher.value && couponComboInfo.value.hasOptionalCombo) {
    if (couponComboInfo.value.comboEntries.length) {
      const chk = validateAndBuildItemPicks(couponComboInfo.value.comboEntries, swapPicked.value, nv)
      if (chk.error) {
        showToast(chk.error, true)
        return
      }
    }
    if (couponComboInfo.value.couponGroups.length) {
      const gChk = validateAndBuildGroupPicks(couponComboInfo.value.couponGroups, groupPicked.value, nv)
      if (gChk.error) {
        showToast(gChk.error, true)
        return
      }
    }
  }
  qty.value = nv
}

function isGroupItemPicked(gIdx: number, pid: number): boolean {
  const arr = groupPicked.value[gIdx]
  return Array.isArray(arr) && arr.includes(pid)
}

function groupPickedCount(gIdx: number): number {
  const arr = groupPicked.value[gIdx]
  return Array.isArray(arr) ? arr.length : 0
}

function toggleGroupItem(g: CouponSingleGroup, it: CouponSingleGroupOption) {
  if (it.soldOut) return
  const cur = Array.isArray(groupPicked.value[g.groupIndex]) ? groupPicked.value[g.groupIndex].slice() : []
  const idx = cur.indexOf(it.productId)
  if (idx < 0 && it.remainQty != null && it.quantity * Math.max(1, qty.value) > it.remainQty) {
    showToast(`「${it.productName}」余量不足（余 ${it.remainQty} 份）`, true)
    return
  }
  if (g.pickQty === 1) {
    groupPicked.value = { ...groupPicked.value, [g.groupIndex]: [it.productId] }
    return
  }
  if (idx >= 0) {
    cur.splice(idx, 1)
  } else {
    if (cur.length >= g.pickQty) {
      showToast(`「${g.name}」最多选 ${g.pickQty} 种`, true)
      return
    }
    cur.push(it.productId)
  }
  groupPicked.value = { ...groupPicked.value, [g.groupIndex]: cur }
}

function swapKey(entryIdx: number, gid: number): string {
  return `${entryIdx}_${gid}`
}

function swapItemQty(entryIdx: number, gid: number, skuId: number): number {
  const gm = swapPicked.value[swapKey(entryIdx, gid)]
  return gm ? Number(gm[skuId] || 0) : 0
}

function swapGroupSum(entryIdx: number, gid: number): number {
  const gm = swapPicked.value[swapKey(entryIdx, gid)]
  if (!gm) return 0
  return Object.values(gm).reduce((s, n) => s + (Number(n) || 0), 0)
}

function pickGroupCount(entryIdx: number, gid: number): number {
  const gm = swapPicked.value[swapKey(entryIdx, gid)]
  if (!gm) return 0
  return Object.values(gm).filter((n) => Number(n) > 0).length
}

function togglePickKindItem(entryIdx: number, g: any, it: any) {
  if (it.soldOut) return
  const gid = Number(g.id)
  const sid = Number(it.skuId)
  const gk = swapKey(entryIdx, gid)
  const itemQty = Math.max(1, Number(it.qty || 1))
  const pickKinds = Math.max(1, Number(g.pickQty) || 1)
  const curGm = swapPicked.value[gk] || {}
  if (!(Number(curGm[sid] || 0) > 0) && it.remainQty != null) {
    const entry = couponComboInfo.value.comboEntries.find((e) => e.itemIndex === entryIdx)
    const entryMult = Math.max(1, Number(qty.value) || 1) * Math.max(1, Number((entry && entry.quantity) || 1))
    const extraFixed = Math.max(0, entryMult - 1) * Number((entry && entry.fixedUsedBySku && entry.fixedUsedBySku[sid]) || 0)
    if (itemQty * entryMult + extraFixed > Number(it.remainQty)) {
      showToast(`「${it.productName || '该商品'}」余量不足（可选余量 ${it.remainQty} 份）`, true)
      return
    }
  }
  if (pickKinds === 1) {
    swapPicked.value = { ...swapPicked.value, [gk]: { [sid]: itemQty } }
    return
  }
  const gm = { ...(swapPicked.value[gk] || {}) }
  if (Number(gm[sid] || 0) > 0) {
    delete gm[sid]
  } else {
    if (pickGroupCount(entryIdx, gid) >= pickKinds) {
      showToast(`「${g.name || '单选组'}」最多选 ${pickKinds} 种`, true)
      return
    }
    gm[sid] = itemQty
  }
  swapPicked.value = { ...swapPicked.value, [gk]: gm }
}

function pickSwapSingle(entryIdx: number, g: any, it: any) {
  if (it.soldOut) return
  const gk = swapKey(entryIdx, Number(g.id))
  swapPicked.value = { ...swapPicked.value, [gk]: { [Number(it.skuId)]: 1 } }
}

function stepSwapItem(entry: CouponComboEntry, g: any, it: any, d: number) {
  if (d > 0 && it.soldOut) return
  const entryIdx = entry.itemIndex
  const gid = Number(g.id)
  const sid = Number(it.skuId)
  const gk = swapKey(entryIdx, gid)
  const pickQty = Math.max(1, Number(g.pickQty) || 1)
  const gm = { ...(swapPicked.value[gk] || {}) }
  const cur = Number(gm[sid] || 0)
  const mult = Math.max(1, qty.value) * Math.max(1, Number(entry.quantity) || 1)
  if (d > 0) {
    if (it.remainQty != null && (cur + 1) * mult > Number(it.remainQty)) {
      showToast('「' + (it.productName || '该商品') + '」今日仅剩 ' + it.remainQty + ' 份（' + qty.value + ' 张券共需 ' + ((cur + 1) * mult) + ' 份）', true)
      return
    }
    if (swapGroupSum(entryIdx, gid) >= pickQty) {
      showToast(`「${g.name || '换品组'}」最多选 ${pickQty} 份`, true)
      return
    }
    gm[sid] = cur + 1
  } else {
    const nv = Math.max(0, cur - 1)
    if (nv === 0) delete gm[sid]
    else gm[sid] = nv
  }
  swapPicked.value = { ...swapPicked.value, [gk]: gm }
}

function pickGrouponOption(lineIdx: number, pid: number, soldOut: boolean) {
  if (soldOut) return
  grouponLinePicked.value = { ...grouponLinePicked.value, [lineIdx]: pid }
}

function onConfirm() {
  if (props.busy) return
  if (props.grouponSet) {
    const picks: { line: number; productId: number; quantity: number }[] = []
    for (const ln of grouponInfo.value.optionalLines) {
      const pid = Number(grouponLinePicked.value[ln.lineIndex] || 0)
      const opt = ln.options.find((o) => o.productId === pid)
      if (!pid || !opt || opt.soldOut) {
        showToast(ln.options.every((o) => o.soldOut) ? '该可选组商品已全部估清，暂无法核销' : '请为每个可选项目选择一款在售商品', true)
        return
      }
      picks.push({ line: ln.lineIndex, productId: pid, quantity: ln.qty })
    }
    emit('confirm', { qty: 1, codes: [], confirmOverflow: false, grouponPicks: picks })
    return
  }
  if (!props.group) return
  const n = Math.max(1, Math.min(maxQty.value, qty.value))
  const codes = props.group.codes.slice(0, n)
  if (!codes.length) return
  let itemPicks: any[] | undefined = undefined
  let groupPicks: { groupIndex: number; productIds: number[] }[] | undefined = undefined
  if (!isVoucher.value && couponComboInfo.value.hasOptionalCombo) {
    if (couponComboInfo.value.comboEntries.length) {
      const chk = validateAndBuildItemPicks(couponComboInfo.value.comboEntries, swapPicked.value, n)
      if (chk.error) {
        showToast(chk.error, true)
        return
      }
      itemPicks = chk.itemPicks
    }
    if (couponComboInfo.value.couponGroups.length) {
      const gChk = validateAndBuildGroupPicks(couponComboInfo.value.couponGroups, groupPicked.value, n)
      if (gChk.error) {
        showToast(gChk.error, true)
        return
      }
      groupPicks = gChk.groupPicks
    }
  }
  emit('confirm', {
    qty: n,
    codes,
    confirmOverflow: overflowYuan.value > 0,
    itemPicks,
    groupPicks,
  })
}
</script>

<template>
  <view v-if="open && (group || grouponSet)" class="k63-coupon-cfm-mask" data-qa="coupon-redeem-confirm-modal">
    <view class="absolute inset-0 bg-black/80" @click="emit('close')"></view>
    <view class="relative z-10 w-full sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 k63-td-tall flex flex-col overflow-hidden">
      <view class="flex items-start justify-between gap-2 pb-3 border-b border-white/[0.07] shrink-0">
        <view class="min-w-0">
          <view class="text-sm font-semibold text-[#F4F6FA]">
            {{ grouponSet ? '选择团购套餐明细' : (isVoucher ? '确认抵扣代金券' : '确认核销商品券') }}
          </view>
          <view class="text-[10.5px] text-[#8E95A8] mt-0.5 truncate">
            {{ grouponSet ? grouponSet.name : (group ? (group.first.productName || (isVoucher ? '代金券' : '商品券')) : '') }}
          </view>
        </view>
        <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center shrink-0" @click="emit('close')">✕</view>
      </view>

      <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="height:0;min-height:0;">
        <view class="py-3 space-y-3">
          <!-- 会员券数量确认与汇总 -->
          <template v-if="group && !grouponSet">
            <view class="p-3.5 rounded-2xl bg-[#08080C] border border-white/[0.08] space-y-2.5">
              <view class="flex items-center justify-between gap-2">
                <view class="min-w-0">
                  <view class="text-xs font-medium text-[#F4F6FA] truncate">
                    {{ group.first.productName || (isVoucher ? '代金券' : '商品券') }}
                    <text v-if="isVoucher" class="text-[#E5687D] font-mono-num"> · 单张抵 {{ fmt(faceYuanEach) }}</text>
                  </view>
                  <view class="text-[10px] text-[#8E95A8] font-mono-num mt-0.5">
                    可用 {{ group.count }} 张{{ group.maxPerTable > 0 && group.maxPerTable < group.count ? (' · 本桌限 ' + group.maxPerTable + ' 张') : '' }}
                  </view>
                </view>
                <view v-if="group.count > 1" class="flex items-center gap-2 shrink-0" data-qa="coupon-qty-stepper">
                  <view class="as-btn-c w-7 h-7 rounded-full btn-dark text-sm text-[#F4F6FA]" :class="qty <= 1 ? 'opacity-50' : ''" data-qa="coupon-qty-minus" @click="stepQty(-1)">−</view>
                  <text class="font-mono-num text-sm font-semibold text-[#F4F6FA]" style="min-width:24px;text-align:center;" data-qa="coupon-qty-val">{{ qty }}</text>
                  <view class="as-btn-c w-7 h-7 rounded-full btn-silver text-sm font-semibold" :class="qty >= maxQty ? 'opacity-50' : ''" data-qa="coupon-qty-plus" @click="stepQty(1)">+</view>
                </view>
                <text v-else class="font-mono-num text-xs text-[#CFD6E6] shrink-0">×1 张</text>
              </view>

              <view v-if="couponComboInfo.summary" class="text-[10.5px] text-[#9DA4B8] pt-2 border-t border-white/[0.06]" style="white-space:normal;word-break:break-all;line-height:1.45;">
                含：{{ couponComboInfo.summary }}
              </view>

              <view v-if="isVoucher" class="pt-2 border-t border-white/[0.06] flex items-center justify-between text-xs font-mono-num">
                <text class="text-[#8E95A8]">本次抵扣面值（{{ qty }} 张）</text>
                <text class="text-[#F4F6FA] font-semibold">{{ fmt(totalFaceYuan) }}</text>
              </view>
            </view>

            <!-- 代金券面值超额预警 -->
            <view v-if="isVoucher && overflowYuan > 0" class="p-3 rounded-2xl card-crimson space-y-1 text-xs" data-qa="coupon-overflow-warn">
              <view class="font-medium text-[#F4F6FA]">所选代金券面值大于本单应付</view>
              <view class="text-[11px] text-[#CFD6E6]">
                本单可抵应付 {{ fmt(voucherCapYuan) }}，{{ qty }} 张券面值合计 {{ fmt(totalFaceYuan) }}，超出 {{ fmt(overflowYuan) }} 不找零、不退回。
              </view>
            </view>

            <!-- 1.4.0 #4（K1）→ 1.5.0 #8（Hydrogen P2-2）：开启自动清台或吧台直点时提示自动结账；关自动清台物理桌提示保持在桌未清 -->
            <view v-if="willAutoSettle" class="p-3 rounded-2xl card-crimson space-y-1 text-xs" data-qa="coupon-autosettle-warn">
              <view class="font-medium text-[#F4F6FA]">验券后将自动结账</view>
              <view class="text-[11px] text-[#CFD6E6] leading-relaxed">
                此订单验券后将自动结账，后结状态将变为已结（复台不恢复后结；若误核需先反结账再撤券）。
              </view>
            </view>
            <view v-else-if="willKeepOpenSettled" class="p-3 rounded-2xl bg-white/[0.04] border border-white/[0.1] space-y-1 text-xs" data-qa="coupon-keepopen-tip">
              <view class="font-medium text-[#F4F6FA]">验券抵清后保持在桌</view>
              <view class="text-[11px] text-[#CFD6E6] leading-relaxed">
                已关闭「付款后自动清台」，本单抵清后保持在桌（支持继续加单、修改桌台信息或直接撤券，无需反结账），离桌时再点「清台」统一结清。
              </view>
            </view>

            <!-- #12（3A）商品券单品自选组 -->
            <view v-if="!isVoucher && couponComboInfo.couponGroups.length" class="space-y-2.5" data-qa="coupon-group-picker">
              <view class="text-[11px] text-[#CFD6E6] font-medium">
                请选择单品组内商品{{ qty > 1 ? ('（将统一应用于本次 ' + qty + ' 张券）') : '' }}
              </view>
              <view
                v-for="cg in couponComboInfo.couponGroups"
                :key="'cg-' + cg.groupIndex"
                class="p-3 rounded-2xl bg-[#08080C] border border-white/[0.08] space-y-2"
              >
                <view class="flex items-center justify-between text-[11px]">
                  <text class="text-[#F4F6FA] font-medium">{{ cg.name }}（任选 {{ cg.pickQty }} 种）</text>
                  <text
                    class="font-mono-num"
                    :class="groupPickedCount(cg.groupIndex) === cg.pickQty ? 'text-[#CFD6E6]' : 'text-[#E5687D]'"
                  >
                    已选 {{ groupPickedCount(cg.groupIndex) }} / {{ cg.pickQty }} 种
                  </text>
                </view>
                <view class="space-y-1.5">
                  <view
                    v-for="it in cg.items"
                    :key="'cgi-' + cg.groupIndex + '-' + it.productId"
                    class="px-3 py-2 rounded-xl bg-[#101016] border flex items-center justify-between gap-2"
                    :class="it.soldOut ? 'border-white/[0.05] opacity-50' : isGroupItemPicked(cg.groupIndex, it.productId) ? 'border-white/30' : 'border-white/[0.08]'"
                    @click="toggleGroupItem(cg, it)"
                  >
                    <view class="min-w-0">
                      <view class="text-xs text-[#F4F6FA] truncate">{{ it.productName }} ×{{ it.quantity }}</view>
                      <view v-if="it.soldOut" class="text-[10px] text-[#E5687D]">已估清</view>
                      <view v-else-if="it.remainQty != null" class="text-[10px] text-[#8E95A8] font-mono-num">余 {{ it.remainQty }} 份</view>
                    </view>
                    <view class="text-xs shrink-0" :class="isGroupItemPicked(cg.groupIndex, it.productId) ? 'text-[#F4F6FA] font-semibold' : 'text-[#6A6E80]'">
                      {{ isGroupItemPicked(cg.groupIndex, it.productId) ? '已选 ✓' : '选择' }}
                    </view>
                  </view>
                </view>
              </view>
            </view>

            <!-- #6 可选套餐换品组选择 -->
            <view v-if="!isVoucher && couponComboInfo.comboEntries.length" class="space-y-2.5" data-qa="coupon-combo-picker">
              <view class="text-[11px] text-[#CFD6E6] font-medium">
                请选择套餐内可选商品{{ qty > 1 ? ('（将统一应用于本次 ' + qty + ' 张券）') : '' }}
              </view>
              <view
                v-for="entry in couponComboInfo.comboEntries"
                :key="'ce-' + entry.itemIndex + '-' + entry.productId"
                class="p-3 rounded-2xl bg-[#08080C] border border-white/[0.08] space-y-2.5"
              >
                <view class="text-xs font-medium text-[#F4F6FA]">{{ entry.productName }}</view>
                <view v-if="entry.fixedSummary" class="text-[10.5px] text-[#8E95A8]">固定包含：{{ entry.fixedSummary }}</view>

                <view v-for="g in entry.swapGroups" :key="'sg-' + entry.itemIndex + '-' + g.id" class="space-y-1.5 pt-2 border-t border-white/[0.06]">
                  <view class="flex items-center justify-between text-[11px]">
                    <text class="text-[#CFD6E6]">{{ g.name || '可选组' }}（任选 {{ g.pickQty || 1 }} {{ Number(g.groupType) === 3 ? '种' : '份' }}）</text>
                    <text
                      v-if="Number(g.groupType) === 3"
                      class="font-mono-num"
                      :class="pickGroupCount(entry.itemIndex, Number(g.id)) === Number(g.pickQty || 1) ? 'text-[#CFD6E6]' : 'text-[#E5687D]'"
                    >
                      已选 {{ pickGroupCount(entry.itemIndex, Number(g.id)) }} / {{ g.pickQty || 1 }} 种
                    </text>
                    <text
                      v-else
                      class="font-mono-num"
                      :class="swapGroupSum(entry.itemIndex, Number(g.id)) === Number(g.pickQty || 1) ? 'text-[#CFD6E6]' : 'text-[#E5687D]'"
                    >
                      已选 {{ swapGroupSum(entry.itemIndex, Number(g.id)) }} / {{ g.pickQty || 1 }}
                    </text>
                  </view>
                  <view class="space-y-1.5">
                    <view
                      v-for="it in (g.items || [])"
                      :key="'si-' + it.skuId"
                      class="px-3 py-2 rounded-xl bg-[#101016] border flex items-center justify-between gap-2"
                      :class="it.soldOut ? 'border-white/[0.05] opacity-50' : swapItemQty(entry.itemIndex, Number(g.id), Number(it.skuId)) > 0 ? 'border-white/30' : 'border-white/[0.08]'"
                      @click="Number(g.groupType) === 3 ? togglePickKindItem(entry.itemIndex, g, it) : (Number(g.pickQty || 1) === 1 ? pickSwapSingle(entry.itemIndex, g, it) : undefined)"
                    >
                      <view class="min-w-0">
                        <view class="text-xs text-[#F4F6FA] truncate">{{ it.productName }}{{ it.skuName && it.skuName !== '份' ? ' (' + it.skuName + ')' : '' }}{{ Number(g.groupType) === 3 ? (' ×' + (it.qty || 1)) : '' }}</view>
                        <view v-if="it.soldOut" class="text-[10px] text-[#E5687D]">已估清</view>
                        <view v-else-if="it.remainQty != null" class="text-[10px] text-[#8E95A8] font-mono-num">余 {{ it.remainQty }} 份</view>
                      </view>
                      <view v-if="Number(g.groupType) === 3 || Number(g.pickQty || 1) === 1" class="text-xs shrink-0" :class="swapItemQty(entry.itemIndex, Number(g.id), Number(it.skuId)) > 0 ? 'text-[#F4F6FA] font-semibold' : 'text-[#6A6E80]'">
                        {{ swapItemQty(entry.itemIndex, Number(g.id), Number(it.skuId)) > 0 ? '已选 ✓' : '选择' }}
                      </view>
                      <view v-else class="flex items-center gap-2 shrink-0" @click.stop>
                        <view class="as-btn-c w-7 h-7 rounded-full btn-dark text-xs" :class="swapItemQty(entry.itemIndex, Number(g.id), Number(it.skuId)) <= 0 ? 'opacity-50' : ''" @click="stepSwapItem(entry, g, it, -1)">−</view>
                        <text class="font-mono-num text-xs text-[#F4F6FA]" style="min-width:18px;text-align:center;">{{ swapItemQty(entry.itemIndex, Number(g.id), Number(it.skuId)) }}</text>
                        <view class="as-btn-c w-7 h-7 rounded-full btn-silver text-xs font-semibold" :class="it.soldOut ? 'opacity-50' : ''" @click="stepSwapItem(entry, g, it, 1)">+</view>
                      </view>
                    </view>
                  </view>
                </view>
              </view>
            </view>
          </template>

          <!-- #6 第三方团购套餐多选行 -->
          <template v-else-if="grouponSet">
            <view v-if="grouponInfo.summary" class="p-3 rounded-2xl bg-[#08080C] border border-white/[0.08] text-[11px] text-[#9DA4B8]">
              套餐内容：{{ grouponInfo.summary }}
            </view>
            <view
              v-for="ln in grouponInfo.optionalLines"
              :key="'gl-' + ln.lineIndex"
              class="p-3 rounded-2xl bg-[#08080C] border border-white/[0.08] space-y-2"
              data-qa="groupon-opt-line"
            >
              <view class="text-xs font-medium text-[#CFD6E6]">第 {{ ln.lineIndex + 1 }} 组 · 任选 1 款（×{{ ln.qty }} 份）</view>
              <view class="flex flex-wrap gap-2">
                <view
                  v-for="op in ln.options"
                  :key="'go-' + op.productId"
                  class="as-btn px-3 py-1.5 rounded-full text-xs"
                  :class="op.soldOut ? 'btn-dark opacity-50' : grouponLinePicked[ln.lineIndex] === op.productId ? 'btn-silver font-semibold' : 'btn-dark text-[#CFD6E6]'"
                  @click="pickGrouponOption(ln.lineIndex, op.productId, op.soldOut)"
                >{{ op.name }}{{ op.soldOut ? '(售罄)' : '' }}</view>
              </view>
            </view>
          </template>
        </view>
      </scroll-view>

      <view class="grid grid-cols-2 gap-2 pt-3 border-t border-white/[0.06] shrink-0 k64-safe-b">
        <view class="as-btn py-2.5 rounded-full btn-dark text-xs text-center text-[#CFD6E6]" @click="emit('close')">取消</view>
        <view
          class="as-btn py-2.5 rounded-full btn-vapor text-xs text-center font-medium"
          :class="busy ? 'opacity-50' : ''"
          data-qa="coupon-redeem-confirm-ok"
          @click="onConfirm()"
        >{{ busy ? '处理中…' : grouponSet ? '确认核销' : (isVoucher ? (overflowYuan > 0 ? '确认抵扣(不找零)' : '确认抵扣 ' + qty + ' 张') : '确认核销 ' + qty + ' 张') }}</view>
      </view>
    </view>
  </view>
</template>
