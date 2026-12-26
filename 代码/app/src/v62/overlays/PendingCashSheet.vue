<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.3 & 0.9.11 #9 & 1.0.1 PM-Bug#2 吧台待收现金清单：
// - 左上角统一放置返回键 ‹ 避让微信胶囊；
// - 点击「全部」（props.only == null）：以 2 列图形桌台卡网格直观展示所有待收现金桌台，点击选中后在底部确认入箱；
// - 点击「看账单」进入桌台账单后，按返回键回到本待收现金界面并保持原选中项。
import { computed, ref, watch } from 'vue'
import { state as coreState, fmt, showToast, closeOverlay } from '../core'
import { cashCallRows, canCash, confirmCashDrawerIn, cancelCashCall, openCashBill, isCashConfirmBlocked } from '../logic/tables63'
import { startCheckout } from '../logic/checkout'
import { live, startQuickCheckout } from '../live'
import { me } from '@/utils/session'

const state = coreState as any
const qrOnlyStaff = computed(() => !!(live.on && me.perms && !me.perms.owner && me.perms.extPerms && (me.perms.extPerms.hideOrderAmount || me.perms.extPerms.tableCheckout === false)))

function resolveTargetTid(row: any): string {
  let targetTid = row && row.tid ? String(row.tid) : ''
  if (row && row.sub > 0) {
    const subCardId = `${row.tid}-拼${row.sub}`
    if ((state.tables || []).some((x: any) => x && x.id === subCardId)) targetTid = subCardId
  }
  return targetTid
}
function isQuickRow(row: any): boolean {
  if (!live.on || !row || !row.orderId) return false
  const targetTid = resolveTargetTid(row)
  return !(state.tables || []).some((x: any) => x && x.id === targetTid)
}
function rowNeedsQrOnly(row: any): boolean {
  return qrOnlyStaff.value || isCashConfirmBlocked(row)
}

const props = defineProps<{ only?: number | string; initKey?: number | string }>()
const list = computed<any[]>(() => {
  const all = cashCallRows()
  if (props.only == null) return all
  return all.filter((x: any) => x.key === props.only)
})
const isCashier = computed(() => canCash())
const isAllMode = computed(() => props.only == null)
const pickedKey = ref<number | string | null>(null)
let pickedInited = false
watch(list, (rows) => {
  if (!rows.length) { pickedKey.value = null; return }
  if (!pickedInited) {
    pickedInited = true
    if (props.initKey != null) {
      // 1.0.1 Helium P1-#4：从看账单返回时，若原桌已不在待收列表中，严禁静默切到 rows[0] 防误确认别桌现金入箱
      pickedKey.value = rows.some((r: any) => r.key === props.initKey) ? props.initKey : null
    } else {
      pickedKey.value = rows[0].key
    }
    return
  }
  // 已选桌台从列表消失时绝不静默切到其他桌，防轮询刷新瞬间误确认别桌现金入箱
  if (pickedKey.value != null && !rows.some((r: any) => r.key === pickedKey.value)) {
    pickedKey.value = null
  }
}, { immediate: true })
const picked = computed<any>(() => (pickedKey.value == null ? null : list.value.find((r: any) => r.key === pickedKey.value) || null))

function onOpenBill(row: any) {
  if (!row) return
  openCashBill(row, { only: props.only != null ? props.only : null })
}

function onGoCheckout(row: any) {
  if (!row) return
  if (isQuickRow(row)) {
    if (rowNeedsQrOnly(row)) {
      showToast('当前账号仅支持亮码收款，请交吧台处理直点单', true)
      return
    }
    startQuickCheckout(Number(row.orderId), false)
    return
  }
  const targetTid = resolveTargetTid(row)
  state.activeTableId = targetTid
  state.activeSubBillIdx = 0
  closeOverlay()
  startCheckout()
}

function onCancelCall(row: any) {
  if (!row || !isCashier.value) return
  const amtHint = isCashConfirmBlocked(row) ? '' : `（${fmt(row.amount)}）`
  uni.showModal({
    title: '撤回待收现金呼叫',
    content: `确认撤回 ${row.name} 的待收现金提醒${amtHint}？撤回后桌台消费不受影响，可改用其他方式结账。`,
    confirmText: '确认撤回',
    confirmColor: '#C4253D',
    cancelText: '再等等',
    success: (res) => {
      if (res.confirm) {
        cancelCashCall(row.key)
      }
    },
  })
}
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-8 space-y-3.5 k63-td-tall k64-safe-b flex flex-col overflow-hidden">
      <view class="k63-op-head shrink-0">
        <view class="k63-op-head-l">
          <view class="k63-op-back" data-qa="cash-sheet-close" @click="closeOverlay()">‹</view>
          <view class="min-w-0">
            <view class="text-sm font-semibold text-[#F4F6FA]">待收款 · {{ list.length }} 单</view>
            <view class="text-[11px] text-[#9298AA] mt-0.5">{{ isCashier ? (isAllMode ? '点选桌台卡片核对后去收款或确认现金入箱' : '核对金额后去收款或确认现金入箱，盲盘严密对账') : '外场无收现权限，现金请交吧台收银确认' }}</view>
          </view>
        </view>
      </view>

      <view v-if="list.length === 0" class="py-8 text-center text-xs text-[#6B7184]">当前无待收款订单</view>

      <!-- 0.9.11 #9 点击「全部」以图形桌台卡网格直观展示 -->
      <template v-else-if="isAllMode">
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="height:0;min-height:0;">
          <view class="grid grid-cols-2 gap-2.5 pb-2" data-qa="cash-grid">
            <view
              v-for="t in list"
              :key="t.key"
              class="as-btn p-3 rounded-2xl card-crimson space-y-1.5"
              :style="picked && picked.key === t.key ? 'border:1px solid rgba(255,141,163,0.85);box-shadow:0 0 0 1px rgba(255,141,163,0.28);' : 'opacity:0.78;'"
              :data-qa="'cash-row-' + t.key"
              @click="pickedKey = t.key"
            >
              <view class="flex items-center justify-between gap-1">
                <text class="font-display text-base font-semibold text-[#F4F6FA] truncate">{{ t.tid }}{{ t.sub ? '·搭#' + t.sub : '' }}</text>
                <text class="text-[10px] font-mono-num text-[#9DA4B8] shrink-0">{{ t.guests }}人</text>
              </view>
              <view class="font-mono-num text-lg font-medium text-[#FF8DA3] truncate">{{ isCashConfirmBlocked(t) ? '--' : fmt(t.amount) }}</view>
              <view class="flex items-center justify-between text-[10px] text-[#9DA4B8] font-mono-num">
                <text class="truncate">{{ t.staff || '值班' }}</text>
                <text class="shrink-0">{{ t.calledAt || t.openedAt || '' }}</text>
              </view>
            </view>
          </view>
        </scroll-view>

        <view v-if="picked" class="pt-2.5 border-t border-white/[0.08] space-y-2.5 shrink-0" data-qa="cash-grid-action">
          <view class="flex items-center justify-between gap-2 text-xs">
            <text class="text-[#CFD6E6] truncate flex-1">已选 <text class="text-[#F4F6FA] font-semibold">{{ picked.name }}</text> · {{ picked.isPrepay ? '先结待收款' : ((picked.staff || '值班') + '呼叫') }}</text>
            <view class="flex items-center gap-2.5 shrink-0">
              <text class="font-mono-num text-sm font-semibold text-[#FF8DA3]">{{ isCashConfirmBlocked(picked) ? '--' : fmt(picked.amount) }}</text>
              <text v-if="isCashier && !picked.isPrepay" class="text-[11px] text-[#8E93A4]" :data-qa="'cash-cancel-' + picked.key" @click="onCancelCall(picked)">撤回</text>
            </view>
          </view>
          <view v-if="picked.isPrepay && isQuickRow(picked) && rowNeedsQrOnly(picked)" class="py-2 px-3 rounded-xl bg-white/[0.04] text-[11px] text-[#9DA4B8] text-center">直点单请交吧台收银员处理</view>
          <view v-else-if="picked.isPrepay" class="grid grid-cols-3 gap-2">
            <view class="as-btn py-2.5 rounded-full btn-dark text-[11px] text-center" :data-qa="'cash-bill-' + picked.key" @click="onOpenBill(picked)">看账单</view>
            <view class="as-btn col-span-2 py-2.5 rounded-full btn-vapor text-[11px] text-center" :data-qa="'cash-pay-' + picked.key" @click="onGoCheckout(picked)">{{ rowNeedsQrOnly(picked) ? '去亮码' : '去收款' }}</view>
          </view>
          <view v-else-if="isCashier && isCashConfirmBlocked(picked)" class="py-2 px-3 rounded-xl bg-white/[0.04] text-[11px] text-[#9DA4B8] text-center">金额脱敏模式不可盲确认入箱，请交未遮罩吧台/老板处理</view>
          <view v-else-if="isCashier" class="grid grid-cols-3 gap-2">
            <view class="as-btn py-2.5 rounded-full btn-dark text-[11px] text-center" :data-qa="'cash-bill-' + picked.key" @click="onOpenBill(picked)">看账单</view>
            <view class="as-btn col-span-2 py-2.5 rounded-full btn-vapor text-[11px] text-center" :data-qa="'cash-confirm-' + picked.key" @click="confirmCashDrawerIn(picked.key)">收到钞票 · 确认现金入箱</view>
          </view>
          <view v-else class="py-2 px-3 rounded-xl bg-white/[0.04] text-[11px] text-[#9DA4B8] text-center">等待吧台收银员 / 老板确认收现入箱…</view>
        </view>
        <view v-else class="pt-2.5 border-t border-white/[0.08] text-center text-[11px] text-[#9DA4B8] shrink-0">
          原选中桌台已变更，请在上方重新点选核对
        </view>
      </template>

      <!-- 单桌直进确认卡 -->
      <template v-else>
        <view v-for="t in list" :key="t.key" class="p-3.5 rounded-2xl card-crimson space-y-3" :data-qa="'cash-row-' + t.key">
          <view class="flex items-center justify-between gap-2">
            <view class="min-w-0 flex-1">
              <view class="text-sm font-semibold text-[#F4F6FA] truncate">{{ t.name }} · {{ t.isPrepay ? '先结待收款订单' : ((t.staff || '值班') + '呼叫现金买单') }}</view>
              <view class="text-[10.5px] text-[#9DA4B8] mt-0.5 font-mono-num">{{ t.guests }}人 · 开台 {{ t.openedAt }}</view>
            </view>
            <view class="flex flex-col shrink-0" style="align-items:flex-end;gap:2px;">
              <view class="font-mono-num text-lg font-medium text-[#FF8DA3]">{{ isCashConfirmBlocked(t) ? '--' : fmt(t.amount) }}</view>
              <text v-if="isCashier && !t.isPrepay" class="text-[10.5px] text-[#8E93A4]" :data-qa="'cash-cancel-' + t.key" @click="onCancelCall(t)">撤回呼叫</text>
            </view>
          </view>
          <view v-if="t.isPrepay && isQuickRow(t) && rowNeedsQrOnly(t)" class="py-2 px-3 rounded-xl bg-white/[0.04] text-[11px] text-[#9DA4B8] text-center">直点单请交吧台收银员处理</view>
          <view v-else-if="t.isPrepay" class="grid grid-cols-3 gap-2">
            <view class="as-btn py-2.5 rounded-full btn-dark text-[11px] text-center" :data-qa="'cash-bill-' + t.key" @click="onOpenBill(t)">看账单</view>
            <view class="as-btn col-span-2 py-2.5 rounded-full btn-vapor text-[11px] text-center" :data-qa="'cash-pay-' + t.key" @click="onGoCheckout(t)">{{ rowNeedsQrOnly(t) ? '去亮码' : '去收款' }}</view>
          </view>
          <view v-else-if="isCashier && isCashConfirmBlocked(t)" class="py-2 px-3 rounded-xl bg-white/[0.04] text-[11px] text-[#9DA4B8] text-center">金额脱敏模式不可盲确认入箱，请交未遮罩吧台/老板处理</view>
          <view v-else-if="isCashier" class="grid grid-cols-3 gap-2">
            <view class="as-btn py-2.5 rounded-full btn-dark text-[11px] text-center" :data-qa="'cash-bill-' + t.key" @click="onOpenBill(t)">看账单</view>
            <view class="as-btn col-span-2 py-2.5 rounded-full btn-vapor text-[11px] text-center" :data-qa="'cash-confirm-' + t.key" @click="confirmCashDrawerIn(t.key)">收到钞票 · 确认现金入箱</view>
          </view>
          <view v-else class="py-2 px-3 rounded-xl bg-white/[0.04] text-[11px] text-[#9DA4B8] text-center">等待吧台收银员 / 老板确认收现入箱…</view>
        </view>
      </template>
    </view>
  </view>
</template>
