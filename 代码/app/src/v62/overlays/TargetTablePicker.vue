<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 / 0.7.0 / 0.9.1 转台 / 并台 / 联台 / 转预订 / 单笔转单 选目标桌
import { computed } from 'vue'
import { state as coreState } from '../core'
import { openTableActionsMenu, openReservedTableSheet, renderTableDetailSheet, executeTableRelation, moveReservationToTable, transferOrderBatch, transferTopupToTable } from '../logic/tables'

const props = defineProps<{ mode: string; tid?: string; batchId?: number | null; batchNo?: number | null; orderNo5?: string; batchKey?: string; txnId?: number | null }>()
const state = coreState as any

const curr = computed(() => state.tables.find((x: any) => x.id === (props.tid || state.activeTableId)))
const isEmptyTarget = computed(() => props.mode === 'transfer' || props.mode === 'move' || props.mode === 'reserve_move')
const isBatchTransfer = computed(() => props.mode === 'batch_transfer')
const isTopupTransfer = computed(() => props.mode === 'topup_transfer')
const list = computed(() => {
  const curId = curr.value && curr.value.id
  if (isTopupTransfer.value) {
    // 1.5.0 #6b 充值转单仅支持转入本店其他在桌订单（含已付未清 pending_clear，不含空台与拼台占位卡）
    return state.tables.filter((t: any) => (t.status === 'occupied' || t.status === 'precheck' || t.status === 'claim' || t.status === 'pending_clear') && t.id !== curId)
  }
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
  if (props.mode === 'topup_transfer') return `充值单 ${props.orderNo5 || ''} · 选择转单目标桌`
  if (props.mode === 'batch_transfer') return `单号 ${props.orderNo5 || ''} · 选择转单目标桌`
  if (props.mode === 'reserve_move') return '选择转预订目标空台'
  if (props.mode === 'transfer' || props.mode === 'move') return '选择转入空台'
  if (props.mode === 'merge') return '选择并入目标桌'
  return '选择联台目标桌'
})

function onCancel() {
  if (props.mode === 'reserve_move' && curr.value) {
    openReservedTableSheet(curr.value.id)
    return
  }
  if (props.mode === 'topup_transfer') {
    state.tdTargetTab = 1
  }
  // 1.0.11 #3：转台/并台/联台/转单点击左上角返回键后直接回桌台详情，不再弹出台面调度
  renderTableDetailSheet()
}

function onPick(targetId: string) {
  if (props.mode === 'topup_transfer' && curr.value && props.txnId) {
    transferTopupToTable(curr.value.id, props.txnId, targetId, props.orderNo5 || '')
    return
  }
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
    <view class="relative z-10 w-full sheet-up k63-td-sheet k63-td-tall p-5 pb-7 space-y-3 flex flex-col overflow-hidden k64-safe-b">
      <view class="k63-op-head shrink-0">
        <view class="k63-op-head-l">
          <view class="k63-op-back" data-qa="target-table-back" @click="onCancel()">‹</view>
          <text class="text-sm font-semibold truncate">{{ curr.id }} · {{ title }}</text>
        </view>
      </view>
      <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="height:0;min-height:0;">
        <view class="grid grid-cols-3 gap-2">
          <template v-if="list.length">
            <view v-for="t in list" :key="t.id" class="as-btn p-3 rounded-xl btn-dark text-center" :data-qa="'pick-target-' + t.id" @click="onPick(t.id)">
              <view class="font-display text-sm text-[#F3F4F8]">{{ t.id }}</view>
              <view class="text-[10px] text-[#8E93A4]">{{ isTopupTransfer ? (t.area + ' · 在座') : isBatchTransfer ? (t.status === 'empty' ? (t.area + ' · 空台') : (t.area + ' · 在座')) : t.area }}</view>
            </view>
          </template>
          <view v-else class="col-span-3 py-6 text-center text-xs text-[#8E93A4]">暂无可选桌台</view>
        </view>
      </scroll-view>
    </view>
  </view>
</template>
