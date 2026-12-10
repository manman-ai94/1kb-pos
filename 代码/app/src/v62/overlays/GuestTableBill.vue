<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 客人端：本桌已点。照 Gemini 原型 openGuestTableBillModal() 原样搬的（原型在函数里先算好的 t、all、paidSum、unpaidSum 放在 computed 里）。
import { computed } from 'vue'
import { state as _state, fmt, closeOverlay, tableUnpaidSpend } from '../core'

const state = _state as any

const t = computed(() => state.tables.find((x: any) => x.id === state.guestTableId))
const all = computed<any[]>(() => (t.value ? t.value.subBills.flatMap((sb: any) => sb.items) : []))
const paidSum = computed(() => all.value.filter((i) => i.paidOnline && !i.gifted).reduce((s, i) => s + i.price * i.qty, 0))
const unpaidSum = computed(() => (t.value ? tableUnpaidSpend(t.value) : 0))
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view @click="closeOverlay()" class="absolute inset-0 bg-black/80 backdrop-blur-sm"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-3">
      <view class="flex justify-between items-center">
        <view>
          <text class="text-sm font-semibold">{{ state.guestTableId }} 座 · 本桌酒水</text>
          <view class="text-[10px] text-[#8E93A4] mt-0.5 font-mono-num">已付 {{ fmt(paidSum) }} · 待结 {{ fmt(unpaidSum) }}</view>
        </view>
        <view @click="closeOverlay()" class="w-8 h-8 rounded-full btn-dark text-xs flex items-center justify-center">✕</view>
      </view>
      <!-- 外面多包的这一层 view 原型里没有：tw62.css 的 space-y-* 只认 view / text / button 挨着，认不到 scroll-view，不包的话上面 12 的间距就没了 -->
      <view>
      <scroll-view scroll-y enhanced :show-scrollbar="false" class="max-h-60 overflow-y-auto no-scrollbar">
        <view class="space-y-2 text-xs">
          <view v-for="i in all" :key="i.uid" class="flex justify-between py-2 border-b border-white/[0.06]">
            <view>
              <text>{{ i.name }} ×{{ i.qty }}</text>
              <view class="text-[10px] text-[#6A6E80] mt-0.5">{{ i.state === 'held' ? '待喊后上' : '制作/已上桌' }}{{ i.paidOnline ? ' · 已付款' : '' }}</view>
            </view>
            <text class="font-mono-num">{{ i.gifted ? '¥0' : fmt(i.price * i.qty) }}</text>
          </view>
          <view v-if="!all.length" class="py-8 text-center text-[#6A6E80]">本桌暂未下单</view>
        </view>
      </scroll-view>
      </view>
    </view>
  </view>
</template>
