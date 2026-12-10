<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 客人端：付完以后的"今夜微醺纪念票"。照 Gemini 原型 guestPayCart() 最后拼的那一段原样搬的。
import { live } from '../live'
import { fmt, closeOverlay } from '../core'

defineProps<{ tableId: string; names: string[]; sum: number }>()
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex items-center justify-center p-5">
    <view @click="closeOverlay()" class="absolute inset-0 bg-black/85 backdrop-blur-sm"></view>
    <view class="relative w-full max-w-[310px] rounded-[28px] card-crimson p-6 space-y-4 fade-in text-center">
      <view class="text-[10px] tracking-[0.2em] text-[#8E93A4]">今夜微醺纪念票 · {{ tableId }}座</view>
      <view class="laser-line"></view>
      <view class="font-serif-bar text-base text-[#F3F4F8]">{{ names.join(' / ') }}</view>
      <view class="font-mono-num text-sm text-[#CFD6E6]">微信已付 {{ fmt(sum) }} · 吧台正在调制</view>
      <view class="text-[11px] text-[#8E93A4]">{{ live.on ? '酒已交给吧台 · 请稍候' : '你是今晚第 38 位夜航客' }}</view>
      <view @click="closeOverlay()" class="as-btn w-full py-2.5 rounded-full btn-silver text-xs text-center">收好票根</view>
    </view>
  </view>
</template>
