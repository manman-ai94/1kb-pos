<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 客人端：我的存酒（黑卡）。照 Gemini 原型 openGuestLockerModal() 原样搬的。
import { live, notYet } from '../live'
import { computed, ref } from 'vue'
import { state as _state, closeOverlay, showToast } from '../core'
import { guestRequestBottlePickup } from '../logic/guest'

const state = _state as any
// 转赠好友：真数据下还没做（要生成取酒码、换人核验），照实提示
const giveFriend = () => { if (live.on) return notYet('转赠好友'); closeOverlay(); showToast('已生成好友转赠取酒码：' + l.value.code) }

// 原型写死看 A01 这一格；真数据下这位熟客名下可能不止一瓶：都列出来，点上面的小条切着看（以前只看得到第一瓶）
const mine = computed<any[]>(() => state.lockers.filter((x: any) => (live.on || x.slot === 'A01') && x.occupied))
const idx = ref(0)
const l = computed(() => mine.value[Math.min(idx.value, Math.max(0, mine.value.length - 1))])
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex items-center justify-center p-5">
    <view @click="closeOverlay()" class="absolute inset-0 bg-black/85 backdrop-blur-sm"></view>
    <view class="relative w-full max-w-[320px] rounded-[28px] card-crimson p-5 space-y-4 fade-in">
      <view class="flex justify-between items-center"><text class="text-xs text-[#CFD6E6]">我的 1Kb 存酒黑卡</text><view @click="closeOverlay()" class="w-7 h-7 rounded-full btn-dark text-xs flex items-center justify-center">✕</view></view>
      <template v-if="l">
        <view v-if="live.on && mine.length > 1" class="flex gap-1 bg-white/[0.04] p-0.5 rounded-full">
          <view v-for="(w, i) in mine" :key="w.slot + i" class="as-btn flex-1 py-1 rounded-full text-[10px] text-center truncate" :class="i === idx ? 'bg-[#E5E8F0] text-[#060609] font-semibold' : 'text-[#8E93A4]'" @click="idx = i">第 {{ i + 1 }} 瓶</view>
        </view>
        <view class="font-serif-bar text-lg">{{ l.wine }}</view>
        <view class="text-xs text-[#8E93A4]">{{ l.slot }} 柜 · {{ l.remain >= 10 ? '整瓶 1 支' : ('余瓶 0.' + Math.max(1, Math.min(9, Math.round(Number(l.remain) || 1))) + ' 支') }} · {{ l.expireDays }} 天到期</view>
        <view v-if="live.on ? l._requested : state.guestPickupRequested" class="w-full py-3 rounded-full btn-dark text-center text-xs text-[#CFD6E6]">已通知服务员前往取酒…</view>
        <view v-else @click="guestRequestBottlePickup(live.on ? l._id : l.slot)" class="as-btn w-full py-3 rounded-full btn-vapor text-xs text-center">今晚开这瓶（呼叫服务员取酒）</view>
        <view v-if="!live.on" @click="giveFriend()" class="as-btn w-full py-2.5 rounded-full btn-dark text-xs text-center">转赠好友喝一杯</view>
      </template>
      <view v-else class="py-6 text-center text-xs text-[#8E93A4]">暂无在存酒水</view>
    </view>
  </view>
</template>
