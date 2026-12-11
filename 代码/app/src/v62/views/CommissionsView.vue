<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 本班提成明细：照 Gemini 原型 renderCommissionsView() 原样搬的（结构、类名、文字都不改）。
import { computed } from 'vue'
import { state as coreState, fmt } from '../core'

const state = coreState as any

const total = computed(() => state.commissions.reduce((s: number, c: any) => s + c.earn, 0))
import { live as liveMode } from '../live'
</script>

<template>
  <view class="flex-1 flex flex-col overflow-hidden fade-in">
    <view class="px-5 pt-1 pb-3  flex items-center gap-2 border-b border-white/[0.07]" style="padding-right:var(--cap-right, 112px)">
      <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center" @click="state.subScreen = null">‹</view>
      <view><view class="text-sm font-semibold">本班提成明细 · {{ fmt(total) }}</view><view class="text-[10px] text-[#8E93A4]">含结账入账、扫码归属与退款扣回</view></view>
    </view>
    <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar">
      <view class="p-5 space-y-2.5">
        <view v-if="liveMode.on && !state.commissions.length" class="text-xs text-[#6A6E80] text-center py-3">这一班还没有记到你名下的提成</view>
        <view v-for="(c, i) in state.commissions" :key="i" class="p-3.5 rounded-2xl card-metal flex items-center justify-between text-xs">
          <view>
            <view class="text-[#F3F4F8] font-medium">{{ c.item }}</view>
            <view class="text-[10px] text-[#8E93A4] mt-0.5">{{ c.table }} · {{ c.staff || state.currentStaff }} · {{ c.rule }} · {{ c.time }}</view>
          </view>
          <view class="font-mono-num text-sm" :class="c.earn < 0 ? 'text-[#E06478]' : 'text-[#CFD6E6]'">{{ c.earn >= 0 ? '+' : '' }}{{ fmt(c.earn) }}</view>
        </view>
      </view>
    </scroll-view>
  </view>
</template>
