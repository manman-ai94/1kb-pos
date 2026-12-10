<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 客人端：跨桌赠酒付完以后的"已出单"。照 Gemini 原型 commitCrossTableGift() 最后拼的那一段原样搬的。
import { fmt, closeOverlay } from '../core'

defineProps<{ targetId: string; drinkName: string; drinkPrice: number; fromLabel: string; message?: string }>()
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex items-center justify-center p-5">
    <view @click="closeOverlay()" class="absolute inset-0 bg-black/85 backdrop-blur-sm"></view>
    <view class="relative w-full max-w-[320px] rounded-[26px] card-crimson p-6 space-y-4 fade-in shadow-2xl">
      <view class="flex items-center justify-between text-[10px] text-[#8E93A4]"><text>跨桌赠酒已出单</text><text class="text-[#CFD6E6]">微信已付 {{ fmt(drinkPrice) }}</text></view>
      <view class="laser-line"></view>
      <view>
        <view class="font-serif-bar text-lg text-[#F3F4F8]">已送往 {{ targetId }} 桌</view>
        <view class="text-xs text-[#CFD2DC] mt-1">{{ drinkName }} ×1 · 署名：{{ fromLabel }}</view>
        <view class="text-[11px] text-[#8E93A4] mt-1">“{{ message || '今晚开心' }}”</view>
      </view>
      <view class="text-[10px] text-[#8E93A4]">吧台已出单，服务员正为您呈送。若邻桌婉拒，费用将自动原路退回。</view>
      <view @click="closeOverlay()" class="as-btn w-full py-2.5 rounded-full btn-silver text-xs text-center">返回酒单</view>
    </view>
  </view>
</template>
