<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.3 存酒到期唤醒的列表：照母本 openLockerExpiringModal() 里拼的那一段原样搬的。
// 四个分段（3天内 / 7天内 / 已过期 / 已唤醒）、同一位客人的几瓶合成一行、每人下面的手机号点了直拨、
// 过期的那一行右边是"续期"、过期分段底下有"一键全续 30 天"。母本里没有"派给营销"，这里也没有。
// 原型里能滚的那一层（flex-1 overflow-y-auto）换成了 scroll-view，space-y-2 和 pb-3 挪到了里面包的一层 view 上。
import { computed } from 'vue'
import { state as coreState, closeOverlay } from '../core'
import {
  wakeLists, fmtPhone, callGuestPhone, openLockerExpiringModal, openRenewLockerModal,
  batchRenewExpired, batchSmsLockerTab, toggleSmsAutoFallback,
  wakeExpired, wakeDaysText,
} from '../logic/board63'

const state = coreState as any
const lists = computed<any>(() => wakeLists())
const tab = computed<string>(() => state.lockerWakeTab || 'urgent')
const list = computed<any[]>(() => (tab.value === 'urgent' ? lists.value.urgent : tab.value === 'week' ? lists.value.week : tab.value === 'expired' ? lists.value.expired : lists.value.done))
// 哪个分段亮着（模板的 :class 里不写带引号的分段名：样式门禁会把引号里的词当成类名）
const on = computed<any>(() => ({ urgent: tab.value === 'urgent', week: tab.value === 'week', expired: tab.value === 'expired', done: tab.value === 'done' }))
const wineShort = (b: any) => String(b.wine || '').split(' ')[0]
const bottleSummary = (g: any) => (g.bottles.length > 1
  ? `${g.bottles.length}瓶 · ${g.bottles.map((b: any) => wineShort(b)).join(' / ')}`
  : `${g.bottles[0].slot} · ${wineShort(g.bottles[0])} · ${Number(g.bottles[0].remain) >= 10 ? '整瓶 1 支' : '余瓶 0.' + Math.max(1, Math.min(9, Math.round(Number(g.bottles[0].remain) || 1))) + ' 支'}`)
const doneType = (g: any) => (state.lockerRemindedGuests || {})[g.tail]
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-6 flex flex-col k63-td-tall k64-safe-b overflow-hidden">
      <!-- Clean Header -->
      <view class="flex items-center justify-between mb-3 shrink-0">
        <view>
          <view class="text-sm font-semibold text-[#F4F6FA]">存酒到期唤醒</view>
          <view class="text-[10.5px] text-[#9298AA] mt-0.5">同客多瓶自动合并 · 3 天防打扰冷却保护</view>
        </view>
        <view class="flex items-center gap-2">
          <view class="as-btn px-2.5 py-1 rounded-full text-[10px] border text-center" :class="state.smsAutoFallback ? 'bg-[#C4253D]/15 text-[#E5687D] border-[#C4253D]/35' : 'btn-dark text-[#8E93A4]'" data-qa="wake-sms-auto" @click="toggleSmsAutoFallback()">自动短信 {{ state.smsAutoFallback ? '开' : '关' }}</view>
          <view class="w-7 h-7 rounded-full btn-dark text-xs flex items-center justify-center" data-qa="wake-close" @click="closeOverlay()">✕</view>
        </view>
      </view>

      <!-- Segmented Priority Queue -->
      <view class="k63-wake-seg mb-3 shrink-0">
        <view class="k63-wake-tab" :class="on.urgent ? 'k63-wake-tab-on' : ''" data-qa="wake-seg-urgent" @click="state.lockerWakeTab = 'urgent'">3天内 ({{ lists.urgent.length }})</view>
        <view class="k63-wake-tab" :class="on.week ? 'k63-wake-tab-on' : ''" data-qa="wake-seg-week" @click="state.lockerWakeTab = 'week'">7天内 ({{ lists.week.length }})</view>
        <view class="k63-wake-tab" :class="on.expired ? 'k63-wake-tab-on' : ''" data-qa="wake-seg-expired" @click="state.lockerWakeTab = 'expired'">已过期 ({{ lists.expired.length }})</view>
        <view class="k63-wake-tab" :class="on.done ? 'k63-wake-tab-on' : ''" data-qa="wake-seg-done" @click="state.lockerWakeTab = 'done'">已唤醒 ({{ lists.done.length }})</view>
      </view>

      <!-- High-Density Guest Rows (Scales cleanly from 2 to 50 guests!) -->
      <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="height:0;min-height:0">
        <view class="space-y-2 pb-3">
          <view v-if="list.length === 0" class="py-10 text-center text-xs text-[#63697B]">当前分组暂无待处理熟客</view>
          <view v-for="g in list" :key="g.tail" class="k63-wake-row" :data-qa="'wake-row-' + g.tail" @click="openLockerExpiringModal(g.tail)">
            <view class="flex items-center gap-2.5 min-w-0 flex-1">
              <view class="k63-wake-av">{{ g.short }}</view>
              <view class="min-w-0 flex-1">
                <view class="flex items-center gap-1.5">
                  <text class="text-[12.5px] font-medium text-[#F4F6FA]">{{ g.guest }}</text>
                  <text class="text-[10.5px] text-[#9298AA] truncate">{{ bottleSummary(g) }}</text>
                </view>
                <view class="flex items-center gap-2 mt-1">
                  <view class="k63-phone-pill font-mono-num" :data-qa="'wake-call-' + g.tail" @click.stop="callGuestPhone(g.phone, g.guest)">
                    <text>☎</text><text>{{ fmtPhone(g.phone) }}</text>
                  </view>
                </view>
              </view>
            </view>
            <view class="flex items-center gap-1.5 shrink-0">
              <text v-if="wakeExpired(g.minDays)" class="font-mono-num text-[10.5px] text-[#9298AA]">{{ wakeDaysText(g.minDays, ' ') }}</text>
              <text v-else-if="g.minDays <= 3" class="font-mono-num text-[10.5px] text-[#E5687D]">{{ wakeDaysText(g.minDays, ' ') }}</text>
              <text v-else class="font-mono-num text-[10.5px] text-[#D2D8E8]">{{ wakeDaysText(g.minDays, ' ') }}</text>
              <view v-if="wakeExpired(g.minDays) && !doneType(g)" class="as-btn px-2.5 py-1 rounded-full text-[10.5px] btn-vapor text-center" :data-qa="'wake-renew-open-' + g.tail" @click.stop="openRenewLockerModal(g.tail)">续期</view>
              <view v-else class="px-2.5 py-1 rounded-full text-[10.5px]" :class="doneType(g) ? 'bg-white/[0.05] text-[#9298AA]' : 'btn-dark text-[#F4F6FA]'">{{ doneType(g) ? '已处理 ✓' : '唤醒 ›' }}</view>
            </view>
          </view>
        </view>
      </scroll-view>

      <!-- Sticky Batch Action Footer -->
      <view v-if="tab !== 'done' && list.length > 0" class="k63-wake-batch shrink-0">
        <text class="text-[10.5px] text-[#9298AA] font-mono-num">本组 {{ list.length }} 位待处理</text>
        <view class="flex items-center gap-2">
          <view v-if="tab === 'expired'" class="as-btn px-3.5 py-2 rounded-full btn-silver text-[11px] text-center" data-qa="wake-renew-all-30" @click="batchRenewExpired(30)">一键全续 30 天</view>
          <view class="as-btn px-4 py-2 rounded-full btn-vapor text-[11px] text-center" data-qa="wake-sms-batch" @click="batchSmsLockerTab(tab)">批量发短信 ({{ list.length }})</view>
        </view>
      </view>
    </view>
  </view>
</template>
