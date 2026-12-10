<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 结账页的"分开收款"面板：照 Gemini 原型 openSplitTenderModal() 里 renderOverlay 的那一段原样搬的。
// 输入框里的数放在 tmp.splitTenderVal（原型是 window._splitTenderVal）。
import { tmp as coreTmp, closeOverlay } from '../core'
import { recordPartialTender } from '../logic/checkout'

defineProps<{ maxDue: number }>()
const tmp = coreTmp as any
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex items-center justify-center p-5">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative w-full max-w-[320px] rounded-[24px] bg-[#13131A] border border-white/[0.12] p-5 space-y-4 fade-in">
      <view>
        <view class="text-sm font-semibold">分开收款（持久落库不丢账）</view>
        <view class="text-[10px] text-[#8E93A4] mt-0.5">即使退出去加酒，已收金额仍保留在账单上</view>
      </view>
      <input type="number" :value="tmp.splitTenderVal" class="w-full px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-lg text-[#F3F4F8] outline-none" @input="tmp.splitTenderVal = Number(($event as any).detail.value)" />
      <view class="grid grid-cols-2 gap-2 text-xs">
        <view class="as-btn py-2.5 rounded-full btn-dark text-center" @click="recordPartialTender('现金', 'cash', maxDue)">先收现金</view>
        <view class="as-btn py-2.5 rounded-full btn-vapor text-center" @click="recordPartialTender('微信支付', 'wx', maxDue)">先收扫码</view>
      </view>
    </view>
  </view>
</template>
