<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 / 0.7.0 / 0.9.1 转台 / 并台 / 联台 / 转预订 / 单笔转单 选目标桌
import { computed } from 'vue'
import { state as coreState } from '../core'
import { openTableActionsMenu, openReservedTableSheet, renderTableDetailSheet, executeTableRelation, moveReservationToTable, transferOrderBatch } from '../logic/tables'

const props = defineProps<{ mode: string; tid?: string; batchId?: number | null; batchNo?: number | null; orderNo5?: string; batchKey?: string }>()
const state = coreState as any

const curr = computed(() => state.tables.find((x: any) => x.id === (props.tid || state.activeTableId)))
const isEmptyTarget = computed(() => props.mode === 'transfer' || props.mode === 'move' || props.mode === 'reserve_move')
const isBatchTransfer = computed(() => props.mode === 'batch_transfer')
const list = computed(() => {
  const curId = curr.value && curr.value.id
  if (isBatchTransfer.value) {
    // 0.9.2 #5 单笔转单支持转入其他在座桌台（含已结清留桌 pending_clear）或空台（排除拼台中占位卡与预订桌）
    const active = state.tables.filter((t: any) => (t.status === 'occupied' || t.status === 'precheck' || t.status === 'claim' || t.status === 'pending_clear') && t.id !== curId)
    const empty = state.tables.filter((t: any) => t.status === 'empty' && t.id !== curId)
    return [...active, ...empty]
  }
  return isEmptyTarget.value
    ? state.tables.filter((t: any) => t.status === 'empty' && (!curr.value || t.id !== curId))
    : state.tables.filter((t: any) => (t.status === 'occupied' || t.status === 'precheck' || t.status === 'claim') && t.id !== curId)
})
const title = computed(() => {
  if (props.mode === 'batch_transfer') return `单号 ${props.orderNo5 || ''} · 选择转单目标桌`
  if (props.mode === 'reserve_move') return '选择转预订目标空台'
  if (props.mode === 'transfer' || props.mode === 'move') return '选择转入空台'
  if (props.mode === 'merge') return '选择并入目标桌'
  return '选择联台目标桌'
})

function onCancel() {
  if (props.mode === 'batch_transfer') {
    renderTableDetailSheet()
    return
  }
  if (props.mode === 'reserve_move' && curr.value) {
    openReservedTableSheet(curr.value.id)
    return
  }
  openTableActionsMenu()
}

function onPick(targetId: string) {
  if (props.mode === 'batch_transfer' && curr.value) {
    transferOrderBatch(curr.value.id, props.batchId ?? null, props.batchNo ?? null, props.orderNo5 || '', targetId, props.batchKey || '')
    return
  }
  if (props.mode === 'reserve_move' && curr.value) {
    moveReservationToTable(curr.value.id, targetId)
    return
  }
  const normalized = props.mode === 'move' ? 'transfer' : props.mode
  executeTableRelation(normalized, targetId)
}
</script>

<template>
  <view v-if="curr" class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="onCancel()"></view>
    <view class="relative z-10 w-full sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-3 flex flex-col overflow-hidden" style="max-height:72%;">
      <view class="flex items-center justify-between shrink-0">
        <text class="text-sm font-semibold">{{ curr.id }} · {{ title }}</text>
        <view class="w-8 h-8 rounded-full btn-dark text-xs flex items-center justify-center" @click="onCancel()">✕</view>
      </view>
      <scroll-view scroll-y class="flex-1 overflow-y-auto no-scrollbar" style="min-height:0;">
        <view class="grid grid-cols-3 gap-2">
          <template v-if="list.length">
            <view v-for="t in list" :key="t.id" class="as-btn p-3 rounded-xl btn-dark text-center" :data-qa="'pick-target-' + t.id" @click="onPick(t.id)">
              <view class="font-display text-sm text-[#F3F4F8]">{{ t.id }}</view>
              <view class="text-[10px] text-[#8E93A4]">{{ isBatchTransfer ? (t.status === 'empty' ? (t.area + ' · 空台') : (t.area + ' · 在座')) : t.area }}</view>
            </view>
          </template>
          <view v-else class="col-span-3 py-6 text-center text-xs text-[#8E93A4]">暂无可选桌台</view>
        </view>
      </scroll-view>
    </view>
  </view>
</template>
