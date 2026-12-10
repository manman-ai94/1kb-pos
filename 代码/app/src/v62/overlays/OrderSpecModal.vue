<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 点单页的规格面板：照 Gemini 原型 openOrderSpecModal() 里 renderOverlay 的那一段原样搬的。
// 原型靠 window._redrawSpec 自己重画自己；这里选中的规格、挂不挂起放在 tmp.specChosen / tmp.specHold，改了页面自己变。
import { computed } from 'vue'
import { state as coreState, tmp as coreTmp, closeOverlay } from '../core'
import { quickAddDraft } from '../logic/ordering'

const props = defineProps<{ menuId: string }>()
const state = coreState as any
const tmp = coreTmp as any

const m = computed<any>(() => state.menu.find((x: any) => x.id === props.menuId))
</script>

<template>
  <view v-if="m" class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-4">
      <view class="flex items-center justify-between">
        <view><view class="font-serif-bar text-base">{{ m.name }}</view><view class="text-[11px] text-[#8E93A4] mt-0.5">{{ m.desc }}</view></view>
        <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center" @click="closeOverlay()">✕</view>
      </view>
      <view class="flex gap-2 flex-wrap">
        <view v-for="s in m.specs" :key="s" class="as-btn px-3.5 py-2 rounded-full text-xs text-center" :class="tmp.specChosen === s ? 'btn-silver' : 'btn-dark'" @click="tmp.specChosen = s">{{ s }}</view>
      </view>
      <view class="flex items-center justify-between py-2 border-t border-white/[0.06]">
        <text class="text-xs text-[#8E93A4]">下单先挂起（待客人喊再出）</text>
        <view class="as-btn px-3 py-1 rounded-full text-[11px] text-center" :class="tmp.specHold ? 'btn-vapor' : 'btn-dark'" @click="tmp.specHold = !tmp.specHold">{{ tmp.specHold ? '已挂起' : '立即出' }}</view>
      </view>
      <view class="as-btn w-full py-3 rounded-full btn-vapor text-xs text-center" @click="quickAddDraft(m.id, tmp.specChosen, tmp.specHold); closeOverlay()">加入本轮</view>
    </view>
  </view>
</template>
