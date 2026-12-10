<script setup lang="ts">
import { computed } from 'vue'
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 打烊战报弹层：照 Gemini 原型 openClosingPosterModal() 里拼的那一段原样搬的。
// totalCups、top 是打开那一刻由 logic/boss.ts 的 openClosingPosterModal 算好传进来的（跟原型一样，开着的时候不再变）。
import { closeOverlay, showToast } from '../core'

defineProps<{ totalCups: number; top?: any }>()
import { state as posterState } from '../core'
const shopName = computed(() => (posterState as any).shopName)
// "超越同城百分之几"原型是写死的一句。真数据下没有全城的数可比，不能编：改写今夜结了几单；保存成图片还没做，照实提示
import { live, notYet } from '../live'
// 真数据下换成照实写的一句（Gemini 拍板）：第 N 个营业夜（N 是这家店有过班的天数）；
// 今晚结过单的写最晚一桌几点落幕；没结过单但柜里有存酒的写为几位熟客留着酒；都没有的写一句保底的
const rankLine = computed(() => {
  if (!live.on) return '超越同城 84% 独立清吧'
  const t = (posterState as any).dashboardData.today
  const n = Math.max(1, t.nights || 1)
  const guests = new Set(((posterState as any).lockers || []).filter((l: any) => l.occupied).map((l: any) => l.guest + '|' + l.tail)).size
  if (t.lastSettleAt) return `第 ${n} 个营业夜 · 最晚一桌 ${t.lastSettleAt} 落幕`
  if (guests > 0) return `第 ${n} 个营业夜 · 为 ${guests} 位熟客留住好酒`
  return `第 ${n} 个营业夜 · 今夜顺利打烊，明晚见`
})
const savePoster = () => { if (live.on) return notYet('保存成图片'); closeOverlay(); showToast('已保存脱敏战报海报至相册') }
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex items-center justify-center p-5">
    <view class="absolute inset-0 bg-black/85 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative w-full max-w-[310px] rounded-[28px] card-crimson p-6 space-y-5 fade-in text-center">
      <view class="text-[10px] tracking-[0.22em] text-[#8E93A4]" :style="live.on ? `white-space: nowrap; overflow: hidden; text-overflow: ellipsis; letter-spacing: ${shopName.length > 6 ? '0.06em' : '0.22em'}` : ''">{{ shopName }} · 今夜打烊战报</view>
      <view class="laser-line"></view>
      <view>
        <view class="font-mono-num text-4xl font-medium silver-text">{{ totalCups }} 份</view>
        <view class="text-xs text-[#CFD2DC] mt-1">今夜送出微醺 · 金额已自动脱敏</view>
      </view>
      <view class="p-3 rounded-xl bg-black/30 text-[11px] text-[#CFD6E6] space-y-1">
        <view>今晚最受欢迎 · {{ live.on ? (top && top.sales > 0 ? top.name : '还没开张') : ((top && top.name) || '迷迭香金汤力') }}</view>
        <view class="text-[#8E93A4]">{{ rankLine }}</view>
      </view>
      <view class="text-[9px] text-[#525668] tracking-widest">POWERED BY 1KB</view>
      <view v-if="!live.on" class="as-btn w-full py-2.5 rounded-full btn-silver text-xs text-center" @click="savePoster()">保存分享朋友圈</view>
    </view>
  </view>
</template>
