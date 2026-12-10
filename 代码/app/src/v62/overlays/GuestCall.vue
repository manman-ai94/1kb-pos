<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 客人端：呼叫服务。照 Gemini 原型 openGuestCallModal() 原样搬的。
import { state as _state, closeOverlay } from '../core'
import { guestSendCall } from '../logic/guest'

const state = _state as any
const items = ['需要加冰块', '更换烟灰缸', '呼叫服务员']
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view @click="closeOverlay()" class="absolute inset-0 bg-black/80 backdrop-blur-sm"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-2.5">
      <view class="flex justify-between items-center mb-1"><text class="text-sm font-semibold">呼叫服务 · {{ state.guestTableId }} 座</text><view @click="closeOverlay()" class="w-8 h-8 rounded-full btn-dark text-xs flex items-center justify-center">✕</view></view>
      <view v-for="txt in items" :key="txt" @click="guestSendCall(txt)" class="as-btn w-full py-3 rounded-xl btn-dark text-xs text-center">{{ txt }}</view>
    </view>
  </view>
</template>
