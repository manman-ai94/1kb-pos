<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 台面调度菜单（桌台详情右上"•••"）：照 Gemini 原型 openTableActionsMenu() 里那一段 HTML 原样搬的。
// 打开：openOverlay('TableActionsMenu', {})，哪张桌看 state.activeTableId。点外面、点叉回到桌台详情（原型也是）。
import { computed } from 'vue'
import { state as coreState } from '../core'
import { renderTableDetailSheet, openTargetTablePicker, unlinkActiveTable, addSubBill, mergeSubBills, markPrecheck, cancelActiveTable } from '../logic/tables'

const state = coreState as any

const t = computed(() => state.tables.find((x: any) => x.id === state.activeTableId))
</script>

<template>
  <view v-if="t" class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="renderTableDetailSheet()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-3">
      <view class="flex items-center justify-between mb-1">
        <text class="text-sm font-semibold">{{ t.id }} 台面调度</text>
        <view class="w-8 h-8 rounded-full btn-dark text-xs flex items-center justify-center" @click="renderTableDetailSheet()">✕</view>
      </view>
      <view class="grid grid-cols-2 gap-2 text-xs">
        <view class="as-btn py-3 rounded-xl btn-dark text-center" @click="openTargetTablePicker('transfer')">转台（选空台）</view>
        <view class="as-btn py-3 rounded-xl btn-dark text-center" @click="openTargetTablePicker('merge')">并台（合入他桌）</view>
        <view class="as-btn py-3 rounded-xl btn-dark text-center" @click="t.linkedTo ? unlinkActiveTable() : openTargetTablePicker('link')">{{ t.linkedTo ? '解除联台 (' + t.linkedTo + ')' : '联台（选在座桌）' }}</view>
        <view class="as-btn py-3 rounded-xl btn-dark text-center" @click="addSubBill()">新增搭台子单</view>
        <view v-if="t.subBills.length > 1" class="py-3 rounded-xl btn-dark text-center" @click="mergeSubBills()">合并搭台子单</view>
        <view class="as-btn py-3 rounded-xl btn-dark text-center" @click="markPrecheck()">打预结单（待买单）</view>
        <view class="as-btn py-3 rounded-xl bg-[#C4253D]/15 text-[#E06478] border border-[#C4253D]/30 text-center" @click="cancelActiveTable()">撤台</view>
      </view>
    </view>
  </view>
</template>
