<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 订单详情弹层：照 Gemini 原型 openOrderDetailModal() 里拼的那一段原样搬的。
import { computed } from 'vue'
import { state as coreState, fmt, closeOverlay } from '../core'
import { live } from '../live'
import { changeOrderChannel, reverseOrderInPlace } from '../logic/orders'

const props = defineProps<{ oid: string }>()
const state = coreState as any

const o = computed<any>(() => state.orders.find((x: any) => x.id === props.oid))
const canSwitchChannel = computed(() => !o.value.reversed && o.value.tag !== '签单' && o.value.tag !== '签单已作废' && o.value.channel !== 'group' && o.value.channel !== 'mix' && o.value.channel !== 'member' && o.value.channel !== 'credit' && !!o.value.channel) // mix、member、credit、空：不能整单改收款方式
const channels = [{ k: 'wx', l: '微信支付' }, { k: 'ali', l: '支付宝' }, { k: 'cash', l: '现金' }]
</script>

<template>
  <view v-if="o" class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-4">
      <view class="flex items-center justify-between">
        <view><view class="font-display text-base font-semibold">{{ o.table }} 订单详情</view><view class="text-[11px] text-[#8E93A4]">{{ o.time }} · {{ o.pay }} · {{ o.staff }}</view></view>
        <view class="w-8 h-8 rounded-full btn-dark text-xs flex items-center justify-center" @click="closeOverlay()">✕</view>
      </view>
      <view class="p-3.5 rounded-2xl card-metal space-y-2 text-xs">
        <view v-for="(l, i) in o.lines" :key="i" class="flex justify-between"><text>{{ l.name }} ×{{ l.qty }}</text><text class="font-mono-num">{{ fmt(l.price * l.qty) }}</text></view>
        <!-- 明细加起来跟实结对不上的那一截（原型的演示数据没有这种单）：优惠、抹零让掉的，或者低消补上的 -->
        <view v-if="o._gap > 0" class="flex justify-between text-[#CFD6E6]"><text>优惠 / 抹零</text><text class="font-mono-num">−{{ fmt(o._gap) }}</text></view>
        <view v-if="o._gap < 0" class="flex justify-between text-[#CFD6E6]"><text>低消补差</text><text class="font-mono-num">+{{ fmt(-o._gap) }}</text></view>
        <view v-if="live.on && o._refunded > 0" class="flex justify-between text-[#E06478]"><text>已原路退回</text><text class="font-mono-num">−{{ fmt(o._refunded) }}</text></view>
        <view class="pt-2 border-t border-white/[0.06] flex justify-between font-semibold"><text>实结金额</text><text class="font-mono-num">{{ fmt(o.total) }}</text></view>
      </view>
      <view v-if="canSwitchChannel" class="space-y-1.5">
        <view class="text-[10px] text-[#8E93A4]">原位改收款方式（手滑点错现金/微信时直改，不占桌台）</view>
        <view class="grid grid-cols-3 gap-2 text-xs">
          <view v-for="ch in channels" :key="ch.k" class="as-btn py-2 rounded-full text-center" :class="o.channel === ch.k ? 'btn-silver' : 'btn-dark'" @click="changeOrderChannel(o.id, ch.k, ch.l)">{{ ch.l }}</view>
        </view>
      </view>
      <view v-if="!o.reversed" class="as-btn w-full py-3 rounded-full bg-[#C4253D]/15 text-[#E06478] border border-[#C4253D]/35 text-xs font-medium text-center" @click="reverseOrderInPlace(o.id)">原位全退冲回（按原渠道扣实收 · 不回桌台）</view>
      <view v-else class="text-center text-xs text-[#E06478]">该单已冲回并写入风控审计</view>
    </view>
  </view>
</template>
