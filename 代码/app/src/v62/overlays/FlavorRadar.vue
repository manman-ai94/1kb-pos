<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 客人端：3 秒风味选酒雷达。照 Gemini 原型 openFlavorRadarModal() 原样搬的。
// 原型里点一个选项就改 state 再把自己重画一遍；这里改 state 页面自己变，匹配哪一杯（pick）在 computed 里算。
import { computed } from 'vue'
import { state as _state, fmt, closeOverlay, showToast } from '../core'
import { guestAddCart } from '../logic/guest'

const state = _state as any

const moods = [{ id: 'fresh', l: '干爽草本' }, { id: 'sweet', l: '酸甜果香' }, { id: 'smoky', l: '烟熏微苦' }]
const abvs = [{ id: 'low', l: '轻微醺' }, { id: 'mid', l: '恰到好处' }, { id: 'high', l: '重酒感' }]
const pick = computed(() => (state.radarAbv === 'high' ? state.menu[2] : state.radarMood === 'sweet' ? state.menu[3] : state.menu[0]))
function pickDrink() {
  if (!pick.value) return
  if (guestAddCart(pick.value.id)) {
    closeOverlay()
    showToast('已加入酒单：' + pick.value.name)
  }
}
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view @click="closeOverlay()" class="absolute inset-0 bg-black/80 backdrop-blur-sm"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-4">
      <view class="flex justify-between items-center"><text class="font-serif-bar text-base">3 秒风味选酒雷达</text><view @click="closeOverlay()" class="w-8 h-8 rounded-full btn-dark text-xs flex items-center justify-center">✕</view></view>
      <view class="space-y-2 text-xs">
        <view class="text-[#8E93A4]">偏好口感</view>
        <view class="flex gap-2">
          <view v-for="o in moods" :key="o.id" @click="state.radarMood = o.id" class="as-btn flex-1 py-2 rounded-full text-center" :class="state.radarMood === o.id ? 'btn-silver' : 'btn-dark'">{{ o.l }}</view>
        </view>
        <view class="text-[#8E93A4] pt-1">酒感强度</view>
        <view class="flex gap-2">
          <view v-for="o in abvs" :key="o.id" @click="state.radarAbv = o.id" class="as-btn flex-1 py-2 rounded-full text-center" :class="state.radarAbv === o.id ? 'btn-silver' : 'btn-dark'">{{ o.l }}</view>
        </view>
      </view>
      <view class="p-4 rounded-2xl card-crimson flex items-center justify-between gap-2">
        <view>
          <view class="text-[10px] text-[#E06478]">为你匹配</view>
          <view class="font-serif-bar text-base text-[#F3F4F8] mt-0.5">{{ pick.name }}</view>
          <view class="text-[11px] text-[#8E93A4] mt-0.5">{{ pick.desc }}</view>
        </view>
        <view @click="pickDrink()" class="as-btn px-3.5 py-2 rounded-full btn-silver text-xs shrink-0 text-center">点这杯 {{ fmt(pick.price) }}</view>
      </view>
    </view>
  </view>
</template>
