<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.3 营业额与实收对账弹层：照母本 openV63ReconModal() 里拼的那一段原样搬的。
import { computed } from 'vue'
import { state as coreState, fmt, closeOverlay, totalActiveUnpaid } from '../core'
import { v63Data, v63Label } from '../logic/board63'
import { live } from '../live'

const state = coreState as any
const d = computed<any>(() => v63Data())
const label = computed(() => v63Label(d.value))
const gross = computed(() => (d.value.rev || 0) + (d.value.gift || 0) + (d.value.disc || 0) + (d.value.cardSpend || 0))
const giftPct = computed(() => (gross.value ? (((d.value.gift || 0) / gross.value) * 100).toFixed(1) : '0.0'))
// 母本写的是 d.giftCnt || 2（演示数据）；真数据下没填就是 0 笔，不能凭空写成 2 笔
const giftCnt = computed(() => (live.on ? d.value.giftCnt || 0 : d.value.giftCnt || 2))
const unpaidCredit = computed(() => (state.creditTabs || []).filter((c: any) => !c.settled).reduce((s: number, c: any) => s + c.amt, 0))
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 flex flex-col justify-between" style="min-height:66%;">
      <view class="space-y-4">
        <view class="flex items-center justify-between">
          <view>
            <view class="text-sm font-semibold text-[#F4F6FA]">{{ label }}营业额与实收对账</view>
            <view class="text-[11px] text-[#9298AA] mt-0.5">折前出品总价减赠送、优惠与扣卡，等于四渠道落袋实收</view>
          </view>
          <view class="w-8 h-8 rounded-full btn-dark text-xs flex items-center justify-center" data-qa="recon-close" @click="closeOverlay()">✕</view>
        </view>
        <view class="rounded-2xl bg-white/[0.025] border border-white/[0.08] divide-y divide-white/[0.07] text-xs">
          <view class="p-3.5 flex justify-between items-center">
            <view><view class="text-[#D2D8E8]">营业额（折前出品总价）</view><view class="text-[10px] text-[#63697B] mt-0.5">已结账单全部出品原价（含赠送原价）</view></view>
            <text class="font-mono-num text-sm font-medium text-[#F4F6FA]">{{ fmt(gross) }}</text>
          </view>
          <view class="p-3.5 flex justify-between items-center">
            <view><view class="text-[#D2D8E8]">− 赠酒（例送与客情招待）</view><view class="text-[10px] text-[#63697B] mt-0.5">共赠 {{ giftCnt }} 笔 · 占营业额 {{ giftPct }}%</view></view>
            <text class="font-mono-num text-sm font-medium text-[#E5687D]">−{{ fmt(d.gift || 0) }}</text>
          </view>
          <view class="p-3.5 flex justify-between items-center">
            <view><view class="text-[#D2D8E8]">− 优惠让利</view><view class="text-[10px] text-[#63697B] mt-0.5">整单折扣、减免、抹零及团购差价</view></view>
            <text class="font-mono-num text-sm font-medium text-[#E5687D]">−{{ fmt(d.disc || 0) }}</text>
          </view>
          <view class="p-3.5 flex justify-between items-center">
            <view><view class="text-[#D2D8E8]">− 会员扣卡消费</view><view class="text-[10px] text-[#63697B] mt-0.5">消耗既有卡余额，非今夜新收渠道款</view></view>
            <text class="font-mono-num text-sm font-medium text-[#E5687D]">−{{ fmt(d.cardSpend || 0) }}</text>
          </view>
          <view class="p-3.5 flex justify-between items-center bg-white/[0.03]">
            <view><view class="text-[#F4F6FA] font-medium">= 实收（四渠道落袋）</view><view class="text-[10px] text-[#9298AA] font-mono-num mt-0.5">微信 {{ fmt(d.wxRev || 0) }} · 支付宝 {{ fmt(d.aliRev || 0) }} · 现金 {{ fmt(d.cashRev || 0) }} · 团购 {{ fmt(d.groupRev || 0) }}</view></view>
            <text class="font-mono-num text-base font-semibold text-[#F4F6FA]">{{ fmt(d.rev || 0) }}</text>
          </view>
        </view>
        <view class="p-3 rounded-xl bg-white/[0.025] border border-white/[0.06] text-[10.5px] text-[#9298AA] leading-relaxed font-mono-num">
          另计现金流与挂账（不掺入酒水实收）：{{ label }}会员充卡 <text class="text-[#F4F6FA]">+{{ fmt(d.cardTopup || 0) }}</text> · 签单未回 <text class="text-[#E5687D]">{{ fmt(unpaidCredit) }}</text> · 在桌未结 {{ fmt(totalActiveUnpaid()) }}
        </view>
      </view>
    </view>
  </view>
</template>
