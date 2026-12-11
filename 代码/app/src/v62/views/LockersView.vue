<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 数字酒柜：照 Gemini 原型 renderLockersView() 原样搬的（结构、类名、文字都不改）。
import { state as coreState } from '../core'
import { openLockerCardModal, openNewLockerModal } from '../logic/lockers'

const state = coreState as any
</script>

<template>
  <view class="flex-1 flex flex-col overflow-hidden fade-in">
    <view class="px-5 pt-1 pb-3  flex items-center gap-2 border-b border-white/[0.07]" style="padding-right:var(--cap-right, 112px)">
      <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center" @click="state.subScreen = null">‹</view>
      <view><view class="text-sm font-semibold">数字酒柜</view><view class="text-[10px] text-[#8E93A4]">点空柜新存 · 点在存酒柜核验取酒</view></view>
    </view>
    <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar">
      <view class="p-5 grid grid-cols-2 gap-3 content-start">
        <template v-for="l in state.lockers" :key="l.slot">
          <view v-if="l.occupied" class="as-btn p-3.5 rounded-2xl text-left space-y-2" :class="l.expireDays <= 7 ? 'card-crimson' : 'card-metal'" @click="openLockerCardModal(l.slot)">
            <view class="flex justify-between items-center">
              <text class="font-display text-sm font-semibold">{{ l.slot }}</text>
              <text class="text-[10px]" :class="l.inUseTable ? 'text-[#CFD6E6]' : l.expireDays <= 7 ? 'text-[#E06478]' : 'text-[#8E93A4]'">{{ l.inUseTable ? `在${l.inUseTable}饮用` : l.expireDays + '天到期' }}</text>
            </view>
            <view class="font-serif-bar text-xs text-[#F3F4F8] truncate">{{ l.wine }}</view>
            <view class="text-[10px] text-[#8E93A4]">{{ l.guest }} · 尾号 {{ l.tail }} · 余 {{ l.remain }} 成</view>
          </view>
          <view v-else class="p-3.5 rounded-2xl bg-[#0B0B0F] border border-dashed border-white/[0.12] text-left flex flex-col justify-between h-[106px]" @click="openNewLockerModal(l.slot)">
            <text class="font-display text-sm text-[#6A6E80]">{{ l.slot }}</text>
            <text class="text-[11px] text-[#8E93A4]">+ 登记存酒</text>
          </view>
        </template>
      </view>
    </scroll-view>
  </view>
</template>
