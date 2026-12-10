<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.3 吧台待收现金清单：照母本 openPendingCashSheet() 里 renderOverlay 的那一段原样搬的。
// 打开：openOverlay('PendingCashSheet', {})（logic/tables63.ts 的 openPendingCashSheet）。
// 现金隔离：只有能经手现金的人（母本里是老板 / 吧台收银）看得到"确认现金入箱"；外场服务员只读。
import { computed } from 'vue'
import { fmt, closeOverlay, tableUnpaidSpend } from '../core'
import { openTableDetail } from '../logic/tables'
import { cashCallTables, canCash, confirmCashDrawerIn } from '../logic/tables63'

// openPendingCashSheet() 里拼 HTML 之前先算好的那两个
const list = computed<any[]>(() => cashCallTables())
const isCashier = computed(() => canCash())
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-3.5">
      <view class="flex items-center justify-between">
        <view>
          <view class="text-sm font-semibold text-[#F4F6FA]">吧台待收现金 · {{ list.length }} 桌</view>
          <view class="text-[11px] text-[#9298AA] mt-0.5">{{ isCashier ? '收到钞票后由吧台确认入箱，盲盘交班严密对账' : '外场服务员无现金入箱权限，请交由吧台收银确认' }}</view>
        </view>
        <view class="w-8 h-8 rounded-full btn-dark text-xs flex items-center justify-center" data-qa="cash-sheet-close" @click="closeOverlay()">✕</view>
      </view>

      <view v-if="list.length === 0" class="py-8 text-center text-xs text-[#6B7184]">当前无待收现金桌台</view>
      <view v-for="t in list" :key="t.id" class="p-3.5 rounded-2xl card-crimson space-y-3" :data-qa="'cash-row-' + t.id">
        <view class="flex items-center justify-between">
          <view>
            <view class="text-sm font-semibold text-[#F4F6FA]">{{ t.id }} 桌 · {{ t.staff || '值班' }}呼叫现金买单</view>
            <view class="text-[10.5px] text-[#9DA4B8] mt-0.5 font-mono-num">{{ t.guests }}人 · 开台 {{ t.openedAt }}</view>
          </view>
          <view class="font-mono-num text-lg font-medium text-[#FF8DA3]">{{ fmt(tableUnpaidSpend(t)) }}</view>
        </view>
        <view v-if="isCashier" class="grid grid-cols-3 gap-2">
          <view class="as-btn py-2.5 rounded-full btn-dark text-[11px] text-center" :data-qa="'cash-bill-' + t.id" @click="openTableDetail(t.id)">看账单</view>
          <view class="as-btn col-span-2 py-2.5 rounded-full btn-vapor text-[11px] text-center" :data-qa="'cash-confirm-' + t.id" @click="confirmCashDrawerIn(t.id)">收到钞票 · 确认现金入箱</view>
        </view>
        <view v-else class="py-2 px-3 rounded-xl bg-white/[0.04] text-[11px] text-[#9DA4B8] text-center">等待吧台收银员 / 老板确认收现入箱…</view>
      </view>
    </view>
  </view>
</template>
