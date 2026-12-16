<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 订台管理（2026-12-10 加的，Gemini 验收第 5 项）：原型里没有这一页。
// 预订按日期隔离以后，桌台上只看得到今晚锁着的；订了明后天的、过了期没处理的都在这里看和处理。
// 从"更多 → 客人与酒柜 → 订台管理"进来。样子照提成明细那一页（顶上返回加标题，下面一张张卡片），用的都是原型自己的样式。
import { state as coreState, fmt } from '../core'
import { arriveReservation, cancelReservationById } from '../live'

const state = coreState as any
</script>

<template>
  <view class="flex-1 flex flex-col overflow-hidden fade-in">
    <view class="px-5 pt-1 pb-3  flex items-center gap-2 border-b border-white/[0.07]" data-qa="reserve-head" style="padding-right:var(--cap-right, 112px)">
      <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center" data-qa="reserve-back" @click="state.subScreen = null">‹</view>
      <view><view class="text-sm font-semibold">订台管理 · {{ (state.reservations || []).length }} 个预订</view><view class="text-[10px] text-[#8E93A4]">桌台上只锁今晚的；以后的到那一天才锁</view></view>
    </view>
    <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar">
      <view class="p-5 space-y-2.5">
        <view v-if="!(state.reservations || []).length" class="text-xs text-[#6A6E80] text-center py-3">现在没有预订。点一张空台，在"预订锁台"里接预订</view>
        <view v-for="r in state.reservations || []" :key="r.id" class="p-3.5 rounded-2xl card-metal text-xs space-y-2.5">
          <view class="flex items-center justify-between">
            <view>
              <view class="text-[#F3F4F8] font-medium">{{ r.table }} · {{ r.name || '预订客人' }} · {{ r.guests }}人</view>
              <view class="text-[10px] mt-0.5" :class="r.overdue ? 'text-[#E06478]' : 'text-[#8E93A4]'">{{ r.dateLabel }} {{ r.time }} 到店{{ r.staff ? ' · ' + r.staff : '' }}</view>
            </view>
            <view class="font-mono-num text-sm text-[#CFD6E6]">{{ r.deposit > 0 ? '定金 ' + fmt(r.deposit) : '无定金' }}</view>
          </view>
          <view class="grid grid-cols-3 gap-2">
            <view class="as-btn py-2 rounded-full btn-silver text-[11px] text-center" @click="arriveReservation(r.id)">到店开台</view>
            <view class="as-btn py-2 rounded-full btn-dark text-[11px] text-center" @click="cancelReservationById(r.id, 'refund')">退定金</view>
            <view class="as-btn py-2 rounded-full bg-[#C4253D]/15 text-[#E06478] border border-[#C4253D]/35 text-[11px] text-center" @click="cancelReservationById(r.id, 'forfeit')">没收定金</view>
          </view>
        </view>
      </view>
    </scroll-view>
  </view>
</template>
