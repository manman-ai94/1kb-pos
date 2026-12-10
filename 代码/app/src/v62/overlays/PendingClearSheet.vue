<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 已结清待清台面板：照 Gemini 原型 openPendingClearSheet(tid) 里那一段 HTML 原样搬的。
// 打开：openOverlay('PendingClearSheet', { tid })。
import { computed } from 'vue'
import { state as coreState, closeOverlay } from '../core'
import { clearTableNow } from '../logic/tables'
import { quickBottleCheckInFromTable } from '../logic/lockers'

const props = defineProps<{ tid: string }>()
const state = coreState as any

const t = computed(() => state.tables.find((x: any) => x.id === props.tid))
</script>

<template>
  <view v-if="t" class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-3.5">
      <view class="flex items-center justify-between">
        <view>
          <view class="font-display text-lg font-semibold">{{ t.id }} 已结清 · 待清台</view>
          <view class="text-xs text-[#8E93A4] mt-0.5">{{ t.vipHint || '账单已结清' }}</view>
        </view>
        <view class="w-8 h-8 rounded-full btn-dark text-xs flex items-center justify-center" @click="closeOverlay()">✕</view>
      </view>
      <view class="as-btn w-full py-3 rounded-full btn-dark text-xs text-center" @click="quickBottleCheckInFromTable(tid)">客人有余酒？顺手存柜</view>
      <view class="grid grid-cols-2 gap-2">
        <view class="as-btn py-3 rounded-full btn-silver text-xs text-center" @click="clearTableNow(tid, false)">确认清台</view>
        <view class="as-btn py-3 rounded-full btn-vapor text-xs text-center" @click="clearTableNow(tid, true)">清台并接新单</view>
      </view>
    </view>
  </view>
</template>
