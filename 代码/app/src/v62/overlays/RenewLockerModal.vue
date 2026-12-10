<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.3 存酒续期小弹层（唤醒列表里过期那一行点"续期"出来的）：照母本 openRenewLockerModal() 里拼的那一段原样搬的。
import { computed } from 'vue'
import { groupExpiringLockerGuests, openLockerExpiringModal, extendGuestLockers } from '../logic/board63'

const props = defineProps<{ tail: string }>()
const g = computed<any>(() => (groupExpiringLockerGuests() as any[]).find((x) => x.tail === props.tail) || null)
const names = computed(() => (g.value ? g.value.bottles.map((b: any) => `${b.slot} ${b.wine}`).join(' / ') : ''))
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex items-center justify-center p-5">
    <view class="absolute inset-0 bg-black/82 backdrop-blur-sm" @click="openLockerExpiringModal(null)"></view>
    <view class="relative w-full max-w-[330px] rounded-[24px] bg-[#13131A] border border-white/[0.12] p-5 space-y-4 fade-in">
      <view class="flex items-center justify-between">
        <view>
          <view class="text-sm font-semibold text-[#F4F6FA]">存酒续期 · {{ g ? g.guest : '' }}</view>
          <view class="text-[10.5px] text-[#9298AA] mt-0.5">{{ names }}</view>
        </view>
        <view class="w-7 h-7 rounded-full btn-dark text-xs flex items-center justify-center" data-qa="renew-close" @click="openLockerExpiringModal(null)">✕</view>
      </view>
      <view class="text-[11px] text-[#9298AA]">选择要延长的存放周期（从今日起重新计算到期日）：</view>
      <view class="grid grid-cols-2 gap-2">
        <view class="as-btn py-2.5 rounded-xl btn-dark text-xs font-mono-num text-center" data-qa="wake-renew-7" @click="extendGuestLockers(tail, 7)">续 7 天</view>
        <view class="as-btn py-2.5 rounded-xl btn-dark text-xs font-mono-num text-center" data-qa="wake-renew-15" @click="extendGuestLockers(tail, 15)">续 15 天</view>
        <view class="as-btn py-2.5 rounded-xl btn-vapor text-xs font-mono-num text-center" data-qa="wake-renew-30" @click="extendGuestLockers(tail, 30)">续 30 天（推荐）</view>
        <view class="as-btn py-2.5 rounded-xl btn-dark text-xs font-mono-num text-center" data-qa="wake-renew-60" @click="extendGuestLockers(tail, 60)">续 60 天</view>
      </view>
    </view>
  </view>
</template>
