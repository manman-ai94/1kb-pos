<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 0.6.6 手机管店 · 桌台与包厢低消：照 6.3 母本 renderShopTablesView() 搬的。只有真数据下才有。
// 区域是这家店自己的区域（母本写死四个）；只列启用着的桌台（跟桌台页一样）。低消是桌台上的默认低消，金额以后端为准。
import { computed } from 'vue'
import { state as coreState, fmt } from '../core'
import { live } from '../live'
import { openEditTableMinModal, openAddTableModal } from '../logic/shop63'

const state = coreState as any
const shop = computed<any>(() => state.shop || {})
const tables = computed<any[]>(() => (shop.value.tables || []).filter((t: any) => !t.off))
// 按区域分组，没有桌的区域不出
const groups = computed<any[]>(() => (shop.value.areas || []).map((a: any) => ({ id: a.id, name: a.name, ts: tables.value.filter((t: any) => t.areaId === a.id) })).filter((g: any) => g.ts.length))
</script>

<template>
  <view v-if="live.on" class="flex-1 flex flex-col overflow-hidden fade-in" data-qa="shop-tables-view">
    <view class="k63-sub-head">
      <view class="flex items-center gap-2 min-w-0">
        <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs shrink-0 text-center" data-qa="shop-back" @click="state.subScreen = null">‹</view>
        <view class="min-w-0">
          <view class="text-sm font-semibold text-[#F4F6FA] truncate">桌台与低消</view>
          <view class="text-[10px] text-[#8E95A8]">共 {{ tables.length }} 桌 · 点任意桌随时改包厢/卡座低消</view>
        </view>
      </view>
    </view>

    <view class="k63-sm-action-bar">
      <text class="text-[11px] text-[#8E95A8]">点击任意桌台可随时调整低消金额</text>
      <view class="k63-sm-add-btn" data-qa="shop-table-add" @click="openAddTableModal()">+ 新增桌台</view>
    </view>

    <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar">
      <view class="px-[18px] pb-6 space-y-4">
        <view v-for="g in groups" :key="g.id" class="space-y-2">
          <view class="flex items-center justify-between px-1">
            <text class="text-[11px] font-medium text-[#CFD6E6]">{{ g.name }}</text>
            <text class="text-[10px] text-[#63697B] font-mono-num">{{ g.ts.length }} 桌</text>
          </view>
          <view class="grid grid-cols-2 gap-2">
            <view v-for="t in g.ts" :key="t.id" class="k63-sm-card text-left flex items-center justify-between gap-2" :data-qa="'shop-table-' + t.no" @click="openEditTableMinModal(t.id)">
              <view>
                <view class="font-mono-num text-[15px] font-semibold text-[#F4F6FA]">{{ t.no }}</view>
                <view class="text-[10.5px] mt-0.5 font-mono-num" :class="t.minSpend > 0 ? 'k63-c-amber' : 'k63-c-muted'">{{ t.minSpend > 0 ? '低消 ' + fmt(t.minSpend) : '无低消' }}</view>
              </view>
              <text class="text-[10.5px] text-[#8E95A8]">改 ›</text>
            </view>
          </view>
        </view>
      </view>
    </scroll-view>
  </view>
</template>
