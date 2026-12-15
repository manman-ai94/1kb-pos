<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 数字酒柜 + 0.9.0 #3：将「存酒到期唤醒」收归至数字酒柜顶栏，避免老板看板拥挤
import { computed } from 'vue'
import { state as coreState } from '../core'
import { live } from '../live'
import { openLockerCardModal, openNewLockerModal } from '../logic/lockers'
import { groupExpiringLockerGuests, openLockerExpiringModal, wakeExpired } from '../logic/board63'

const state = coreState as any

const wake = computed<any>(() => {
  const groups: any[] = groupExpiringLockerGuests()
  const pending = groups.filter((g) => !(state.lockerRemindedGuests || {})[g.tail] && g.minDays <= 7)
  if (!pending.length) return { none: true, count: 0, sub: '本周临期存酒已全部跟进' }
  const urgent = pending.filter((g) => !wakeExpired(g.minDays)).sort((a, b) => a.minDays - b.minDays)
  const first = urgent[0] || pending[0]
  const shortWine = String((first.bottles && first.bottles[0] && first.bottles[0].wine) || '').split(' ')[0]
  const dayStr = wakeExpired(first.minDays) ? '已过期' : live.on && first.minDays === 0 ? '今日到期' : `剩${first.minDays}天`
  return { none: false, count: pending.length, sub: `${first.guest}《${shortWine}》${dayStr}` }
})
</script>

<template>
  <view class="flex-1 flex flex-col overflow-hidden fade-in">
    <view class="px-5 pt-1 pb-3 flex items-center gap-2 border-b border-white/[0.07]" style="padding-right:var(--cap-right, 112px)">
      <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center" @click="state.subScreen = null">‹</view>
      <view><view class="text-sm font-semibold">数字酒柜</view><view class="text-[10px] text-[#8E93A4]">点空柜新存 · 点在存酒柜核验取酒</view></view>
    </view>

    <!-- 0.9.0 #3 存酒到期唤醒条（由老板看板迁移至此，一屏管齐存酒与到期续期） -->
    <view class="px-5 pt-3">
      <view
        class="p-3 rounded-2xl flex items-center justify-between gap-2 border"
        :class="wake.none ? 'bg-white/[0.03] border-white/[0.07]' : 'bg-[#C4253D]/15 border-[#C4253D]/40'"
        data-qa="lockers-wake-banner"
        @click="openLockerExpiringModal()"
      >
        <view class="min-w-0 flex-1">
          <view class="flex items-center gap-1.5">
            <view v-if="!wake.none" class="w-1.5 h-1.5 rounded-full bg-[#C4253D] shrink-0"></view>
            <text class="text-xs font-semibold text-[#F4F6FA]">存酒到期唤醒</text>
            <text class="text-[11px] font-mono-num" :class="wake.none ? 'text-[#8E93A4]' : 'text-[#E06478]'">{{ wake.count }} 位待唤醒</text>
          </view>
          <view class="text-[10.5px] text-[#8E93A4] truncate mt-0.5">{{ wake.sub }}</view>
        </view>
        <text class="text-xs shrink-0" :class="wake.none ? 'text-[#9298AA]' : 'text-[#F07D92]'">{{ wake.none ? '查看 ›' : '去唤醒 ›' }}</text>
      </view>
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
