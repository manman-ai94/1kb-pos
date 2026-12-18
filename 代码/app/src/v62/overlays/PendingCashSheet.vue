<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.3 & 0.9.11 #9 吧台待收现金清单：
// - 单桌进入（props.only != null）：直接展示该桌确认入箱卡；
// - 点击「全部」（props.only == null）：以 2 列图形桌台卡网格直观展示所有待收现金桌台，点击选中后在底部确认入箱（绝不误触一点直入箱，且严守 isCashier 权限隔离）。
import { computed, ref, watch } from 'vue'
import { fmt, closeOverlay } from '../core'
import { cashCallRows, canCash, confirmCashDrawerIn, openCashBill } from '../logic/tables63'

const props = defineProps<{ only?: number | string }>()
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
    pickedKey.value = rows[0].key
    return
  }
  // 已选桌台从列表消失时绝不静默切到其他桌，防轮询刷新瞬间误确认别桌现金入箱
  if (pickedKey.value != null && !rows.some((r: any) => r.key === pickedKey.value)) {
    pickedKey.value = null
  }
}, { immediate: true })
const picked = computed<any>(() => (pickedKey.value == null ? null : list.value.find((r: any) => r.key === pickedKey.value) || null))
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-8 space-y-3.5" style="max-height:82%;display:flex;flex-direction:column;">
      <view class="flex items-center justify-between shrink-0">
        <view>
          <view class="text-sm font-semibold text-[#F4F6FA]">吧台待收现金 · {{ list.length }} 桌</view>
          <view class="text-[11px] text-[#9298AA] mt-0.5">{{ isCashier ? (isAllMode ? '点选桌台卡片核对后确认入箱，盲盘严密对账' : '收到钞票后由吧台确认入箱，盲盘交班严密对账') : '外场服务员无现金入箱权限，请交由吧台收银确认' }}</view>
        </view>
        <view class="w-8 h-8 rounded-full btn-dark text-xs flex items-center justify-center shrink-0" data-qa="cash-sheet-close" @click="closeOverlay()">✕</view>
      </view>

      <view v-if="list.length === 0" class="py-8 text-center text-xs text-[#6B7184]">当前无待收现金桌台</view>

      <!-- 0.9.11 #9 点击「全部」以图形桌台卡网格直观展示 -->
      <template v-else-if="isAllMode">
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="max-height:46vh;">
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
              <view class="font-mono-num text-lg font-medium text-[#FF8DA3] truncate">{{ fmt(t.amount) }}</view>
              <view class="flex items-center justify-between text-[10px] text-[#9DA4B8] font-mono-num">
                <text class="truncate">{{ t.staff || '值班' }}</text>
                <text class="shrink-0">{{ t.calledAt || t.openedAt || '' }}</text>
              </view>
            </view>
          </view>
        </scroll-view>

        <view v-if="picked" class="pt-2.5 border-t border-white/[0.08] space-y-2.5 shrink-0" data-qa="cash-grid-action">
          <view class="flex items-center justify-between text-xs">
            <text class="text-[#CFD6E6] truncate">已选 <text class="text-[#F4F6FA] font-semibold">{{ picked.name }}</text> · {{ picked.staff || '值班' }}呼叫</text>
            <text class="font-mono-num text-sm font-semibold text-[#FF8DA3] shrink-0">{{ fmt(picked.amount) }}</text>
          </view>
          <view v-if="isCashier" class="grid grid-cols-3 gap-2">
            <view class="as-btn py-2.5 rounded-full btn-dark text-[11px] text-center" :data-qa="'cash-bill-' + picked.key" @click="openCashBill(picked)">看账单</view>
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
          <view class="flex items-center justify-between">
            <view>
              <view class="text-sm font-semibold text-[#F4F6FA]">{{ t.name }} · {{ t.staff || '值班' }}呼叫现金买单</view>
              <view class="text-[10.5px] text-[#9DA4B8] mt-0.5 font-mono-num">{{ t.guests }}人 · 开台 {{ t.openedAt }}</view>
            </view>
            <view class="font-mono-num text-lg font-medium text-[#FF8DA3]">{{ fmt(t.amount) }}</view>
          </view>
          <view v-if="isCashier" class="grid grid-cols-3 gap-2">
            <view class="as-btn py-2.5 rounded-full btn-dark text-[11px] text-center" :data-qa="'cash-bill-' + t.key" @click="openCashBill(t)">看账单</view>
            <view class="as-btn col-span-2 py-2.5 rounded-full btn-vapor text-[11px] text-center" :data-qa="'cash-confirm-' + t.key" @click="confirmCashDrawerIn(t.key)">收到钞票 · 确认现金入箱</view>
          </view>
          <view v-else class="py-2 px-3 rounded-xl bg-white/[0.04] text-[11px] text-[#9DA4B8] text-center">等待吧台收银员 / 老板确认收现入箱…</view>
        </view>
      </template>
    </view>
  </view>
</template>
