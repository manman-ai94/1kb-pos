<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 预订锁台面板：照 Gemini 原型 openReservedTableSheet(tid) 里那一段 HTML 原样搬的。
// 打开：openOverlay('ReservedTableSheet', { tid })。
import { computed } from 'vue'
import { state as coreState, fmt, closeOverlay } from '../core'
import { arriveReservedTable, cancelReservation } from '../logic/tables'

const props = defineProps<{ tid: string }>()
const state = coreState as any

const t = computed(() => state.tables.find((x: any) => x.id === props.tid))
</script>

<template>
  <view v-if="t" class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-4">
      <view class="flex items-center justify-between">
        <view>
          <view class="font-display text-lg font-semibold">{{ t.id }} 预订锁台</view>
          <view class="text-xs text-[#8E93A4] mt-0.5">{{ t.reserveName }} · {{ t.guests }}人 · 预计 {{ t.reserveTime }} 到店</view>
        </view>
        <view class="w-8 h-8 rounded-full btn-dark text-xs flex items-center justify-center" @click="closeOverlay()">✕</view>
      </view>
      <view class="p-3.5 rounded-2xl card-metal flex items-center justify-between text-xs">
        <text class="text-[#8E93A4]">预收定金（开台结账自动抵消）</text>
        <text class="font-mono-num text-base text-[#F3F4F8]">{{ fmt(t.deposit) }}</text>
      </view>
      <view class="as-btn w-full py-3.5 rounded-full btn-vapor text-sm text-center" @click="arriveReservedTable(tid)">客人到店 · 立即开台</view>
      <view class="grid grid-cols-2 gap-2">
        <view class="as-btn py-2.5 rounded-full btn-dark text-xs text-center" @click="cancelReservation(tid, 'refund')">退回定金并释台</view>
        <view class="as-btn py-2.5 rounded-full bg-[#C4253D]/15 text-[#E06478] border border-[#C4253D]/35 text-xs text-center" @click="cancelReservation(tid, 'forfeit')">爽约没收定金</view>
      </view>
    </view>
  </view>
</template>
