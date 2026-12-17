<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 订单页：照 Gemini 原型 renderOrdersView() 原样搬的（结构、类名、文字都不改）。
import { computed } from 'vue'
import { state as coreState, fmt } from '../core'
import { openOrderDetailModal } from '../logic/orders'
import { live as liveMode } from '../live'

const state = coreState as any

const validOrders = computed(() => state.orders.filter((o: any) => !o.reversed))
// 真数据：每张单真收到的钱（_got，签单没回款的不算）；演示数据照原型
const sum = computed(() => validOrders.value.reduce((s: number, o: any) => s + (o._got != null ? o._got : o.tag === '签单' ? 0 : o.total), 0))
</script>

<template>
  <view class="flex-1 flex flex-col overflow-hidden fade-in">
    <view class="px-5 pt-1 pb-3  border-b border-white/[0.06]" style="padding-right:var(--cap-right, 112px)">
      <view class="flex items-center gap-2.5">
        <view v-if="state.subScreen === 'orders'" class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs shrink-0 text-center" hover-class="k63-press" :hover-stay-time="70" data-qa="orders-back" @click="state.subScreen = null">‹</view>
        <view class="min-w-0">
          <view class="flex items-baseline gap-2">
            <text class="font-mono-num text-[24px] font-medium silver-text">{{ fmt(sum) }}</text>
            <text class="text-[11px] text-[#8E93A4]">最近 {{ validOrders.length }} 笔明细</text>
          </view>
          <view class="text-[10px] text-[#6A6E80] mt-0.5">{{ state.shift.name }} · {{ liveMode.on ? '已结实收，不含签单与未结桌扫码' : '支持原位改收款方式或全退冲回' }}</view>
        </view>
      </view>
    </view>

    <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar">
      <view class="px-5 py-3 space-y-2.5 pb-6">
        <view v-if="liveMode.on && liveMode.ready && !state.orders.length" class="text-xs text-[#6A6E80] text-center py-3">这一班还没有结过账的单</view>
        <view v-for="o in state.orders" :key="o.id" class="p-3.5 rounded-2xl card-metal flex items-center justify-between cursor-pointer active:scale-[0.99] transition-transform" :data-qa="'order-row-' + o.id" @click="openOrderDetailModal(o.id)">
          <view>
            <view class="flex items-center gap-2">
              <text class="font-display text-sm font-semibold">{{ o.table }}</text>
              <text class="text-[10px] text-[#8E93A4]">{{ o.pay }}</text>
              <text v-if="o.reversed" class="text-[9px] px-1.5 py-0.5 rounded bg-[#C4253D]/25 text-[#E06478]">已冲回</text>
              <text v-if="o.tag" class="text-[9px] px-1.5 py-0.5 rounded bg-white/[0.08] text-[#CFD6E6]">{{ o.tag }}</text>
            </view>
            <view class="text-[10px] text-[#525668] mt-1">{{ o.time }} · {{ o.staff }} · {{ o.lines.length }} 项</view>
          </view>
          <view class="font-mono-num text-base" :class="o.reversed ? 'line-through text-[#6A6E80]' : 'text-[#F3F4F8]'">{{ fmt(o.total) }}</view>
        </view>
      </view>
    </scroll-view>
  </view>
</template>
