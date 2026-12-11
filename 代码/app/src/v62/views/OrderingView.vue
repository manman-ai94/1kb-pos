<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 店员点单页：照 Gemini 原型 renderOrderingView() 原样搬的（结构、类名、文字都不改）。
import { live } from '../live'
import { computed } from 'vue'
import { state as coreState, fmt } from '../core'
import { toggleSoldOut, quickAddDraft, openOrderSpecModal, submitOrderDraft } from '../logic/ordering'
import { openTableDetail } from '../logic/tables'

const state = coreState as any

const t = computed<any>(() => state.tables.find((x: any) => x.id === state.activeTableId))
// 原型里分类是写死的四个；真数据用店里酒单自己的分类
const cats = computed(() => (live.on ? state.menuCats : ['特调', '整瓶', '小食', '团购']))
const items = computed<any[]>(() => state.menu.filter((m: any) => m.cat === state.orderMenuCat))
const draftTotal = computed<number>(() => state.orderDraft.reduce((s: number, d: any) => s + d.price * d.qty, 0))
const draftCount = computed<number>(() => state.orderDraft.reduce((s: number, d: any) => s + d.qty, 0))
</script>

<template>
  <view v-if="t" class="flex-1 flex flex-col overflow-hidden fade-in">
    <view class="px-5 pt-1 pb-2.5  flex items-center gap-2 border-b border-white/[0.07]" style="padding-right:var(--cap-right, 112px)">
      <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center" @click="state.subScreen = null; openTableDetail(t.id)">‹</view>
      <view>
        <view class="text-sm font-semibold">{{ t.id }} 点单</view>
        <view class="text-[10px] text-[#8E93A4]">{{ t.subBills[state.activeSubBillIdx]?.label || '主单' }} · 点酒名选规格或挂起</view>
      </view>
    </view>

    <view class="flex-1 flex overflow-hidden">
      <view class="w-20 bg-[#0A0A0E] border-r border-white/[0.06] py-2 flex flex-col gap-1">
        <view
          v-for="c in cats"
          :key="c"
          class="as-btn py-3 text-xs transition-colors text-center"
          :class="state.orderMenuCat === c ? 'text-[#F3F4F8] font-semibold bg-white/[0.06] border-r-2 border-[#C4253D]' : 'text-[#6A6E80]'"
          @click="state.orderMenuCat = c"
        >{{ c }}</view>
      </view>
      <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar">
        <view class="p-3.5 space-y-2.5 pb-24">
          <view v-for="m in items" :key="m.id" class="p-3 rounded-2xl card-metal flex items-center justify-between gap-2" :class="m.soldOut ? 'opacity-45' : ''">
            <view class="min-w-0 flex-1 cursor-pointer" @click="m.soldOut ? null : openOrderSpecModal(m.id)">
              <view class="flex items-center gap-1.5">
                <text class="font-serif-bar text-sm text-[#F3F4F8] truncate">{{ m.name }}</text>
                <text v-if="m.isGroupPkg" class="text-[9px] px-1.5 py-0.5 rounded bg-white/[0.08] text-[#CFD6E6]">美团</text>
              </view>
              <view class="text-[10px] text-[#8E93A4] mt-0.5 font-mono-num">{{ fmt(m.price) }}{{ m.comm ? ' · 提成 ' + m.comm : '' }}</view>
            </view>
            <view class="flex items-center gap-1.5 shrink-0">
              <view class="as-btn px-2 py-1 rounded-full text-[10px] text-center" :class="m.soldOut ? 'bg-[#C4253D]/25 text-[#E06478]' : 'btn-dark text-[#6A6E80]'" @click="toggleSoldOut(m.id)">{{ m.soldOut ? '恢复' : '沽清' }}</view>
              <view v-if="!m.soldOut" class="as-btn-c w-8 h-8 rounded-full btn-silver text-base leading-none text-center" @click="quickAddDraft(m.id)">+</view>
            </view>
          </view>
        </view>
      </scroll-view>
    </view>

    <view class="p-4 border-t border-white/[0.08] bg-[#0B0B10] flex items-center justify-between gap-3 k64-safe-b">
      <view>
        <view class="text-[10px] text-[#8E93A4]">已选 {{ draftCount }} 份</view>
        <view class="font-mono-num text-lg font-medium silver-text">{{ fmt(draftTotal) }}</view>
      </view>
      <view class="as-btn px-6 py-3 rounded-full text-xs text-center" :class="draftCount ? 'btn-vapor' : 'btn-dark opacity-50'" @click="submitOrderDraft()">落单并出吧台票</view>
    </view>
  </view>
</template>
