<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 今日支出构成弹层：照 Gemini 原型 openExpenseDetailModal() 里拼的那一段原样搬的。
// 原型的 window._fixedDailyEdit 在这里是 tmp.fixedDailyEdit（打开时由 logic/boss.ts 的 openExpenseDetailModal 填好）。
import { computed } from 'vue'
import { state as coreState, tmp as coreTmp, fmt, closeOverlay } from '../core'
import { saveFixedDaily } from '../logic/boss'
import { openAddExpenseModal } from '../logic/more'

const state = coreState as any
const tmp = coreTmp as any

const d = computed<any>(() => state.dashboardData.today)
// 看板翻到别的时间段时（真数据下才有）：列那一段的支出，只看不改
const x = computed<any>(() => (state.bossRange !== 'today' && state.boardExtra && state.boardExtra.key === state.bossRange ? state.boardExtra : null))
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-4">
      <view class="flex items-center justify-between">
        <text class="text-sm font-semibold">{{ x ? x.label + ' 支出构成' : '今日支出构成（仅店主可见）' }}</text>
        <view class="w-8 h-8 rounded-full btn-dark text-xs flex items-center justify-center" @click="closeOverlay()">✕</view>
      </view>
      <view v-if="x" class="p-3.5 rounded-2xl card-metal space-y-2.5 text-xs">
        <view class="flex items-center justify-between gap-2 pb-2 border-b border-white/[0.06]">
          <text class="text-[#8E93A4]">固定开销摊到这一段（房租/工资）</text>
          <text class="font-mono-num">{{ fmt(x.fixed) }}</text>
        </view>
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="max-h-60 overflow-y-auto no-scrollbar">
          <view class="space-y-2.5">
            <view v-for="(e, i) in x.expenses" :key="e.id || i" class="flex justify-between"><text>{{ e.day ? e.day + ' ' : '' }}{{ e.cat }} · {{ e.note }} ({{ e.staff }})</text><text class="font-mono-num">{{ fmt(e.amt) }}</text></view>
            <view v-if="!x.expenses.length" class="text-[#6A6E80]">这一段没有记零散开销</view>
          </view>
        </scroll-view>
      </view>
      <view v-else class="p-3.5 rounded-2xl card-metal space-y-2.5 text-xs">
        <view class="flex items-center justify-between gap-2 pb-2 border-b border-white/[0.06]">
          <text class="text-[#8E93A4]">固定开销日摊（房租/工资）</text>
          <view class="flex items-center gap-1.5">
            <input type="number" :value="d.fixedDaily" class="w-20 px-2 py-1 rounded-lg bg-[#08080C] border border-white/[0.1] font-mono-num text-right text-xs" @input="tmp.fixedDailyEdit = Number(($event as any).detail.value)" />
            <view class="as-btn px-2 py-1 rounded-lg btn-dark text-[10px] text-center" @click="saveFixedDaily()">更新</view>
          </view>
        </view>
        <view v-for="(e, i) in state.expenses" :key="e.id || i" class="flex justify-between"><text>{{ e.cat }} · {{ e.note }} ({{ e.staff }})</text><text class="font-mono-num">{{ fmt(e.amt) }}</text></view>
      </view>
      <view v-if="!x" class="as-btn w-full py-3 rounded-full btn-silver text-xs text-center" @click="openAddExpenseModal()">+ 记一笔零散开销</view>
    </view>
  </view>
</template>
