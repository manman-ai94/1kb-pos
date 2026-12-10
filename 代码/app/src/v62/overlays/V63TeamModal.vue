<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.3 营销业绩明细弹层：照母本 openV63TeamModal() 里拼的那一段原样搬的。
import { computed } from 'vue'
import { fmt, closeOverlay } from '../core'
import { live } from '../live'
import { v63Data, v63Label, v63Team } from '../logic/board63'

const d = computed<any>(() => v63Data())
const label = computed(() => v63Label(d.value))
const teamSorted = computed<any[]>(() => [...v63Team(d.value)].sort((a: any, b: any) => b.amt - a.amt))
const total = computed(() => Math.max(teamSorted.value.reduce((s: number, p: any) => s + p.amt, 0), 1))
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-3">
      <view class="flex items-center justify-between">
        <view>
          <view class="text-sm font-semibold text-[#F4F6FA]">{{ label }}营销业绩明细</view>
          <view class="text-[11px] text-[#9298AA] mt-0.5">客人扫码单 100% 归属负责桌台员工（空台认领即归属）</view>
        </view>
        <view class="w-8 h-8 rounded-full btn-dark text-xs flex items-center justify-center" data-qa="team-close" @click="closeOverlay()">✕</view>
      </view>
      <view class="space-y-2">
        <view v-for="(p, idx) in teamSorted" :key="idx" class="p-3 rounded-2xl card-metal space-y-2">
          <view class="flex items-center justify-between text-xs">
            <view class="flex items-center gap-2">
              <text class="font-mono-num text-[11px] text-[#63697B]">0{{ idx + 1 }}</text>
              <text class="text-[#F4F6FA] font-medium">{{ p.name }}</text>
              <view v-if="idx === 0" class="k63-lead-pill">领跑</view>
              <text class="font-mono-num text-[11px] text-[#9298AA]">{{ p.orders }}单</text>
            </view>
            <text class="font-mono-num text-sm font-medium text-[#F4F6FA]">{{ fmt(p.amt) }}</text>
          </view>
          <view class="h-[2.5px] rounded-full bg-white/[0.06] overflow-hidden">
            <view class="h-full rounded-full" :class="idx === 0 ? 'k63-ratio-s1' : 'k63-ratio-s2'" :style="`width:${Math.round((p.amt / total) * 100)}%`"></view>
          </view>
        </view>
        <view v-if="live.on && !teamSorted.length" class="py-6 text-center text-xs text-[#63697B]">这一段还没有业绩</view>
      </view>
    </view>
  </view>
</template>
