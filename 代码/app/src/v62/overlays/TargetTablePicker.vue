<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 转台 / 并台 / 联台选目标桌：照 Gemini 原型 openTargetTablePicker(mode) 里那一段 HTML 原样搬的。
// 打开：openOverlay('TargetTablePicker', { mode })，mode 是 'transfer' | 'merge' | 'link'。点外面、点叉回到台面调度菜单（原型也是）。
import { computed } from 'vue'
import { state as coreState } from '../core'
import { openTableActionsMenu, executeTableRelation } from '../logic/tables'

const props = defineProps<{ mode: string }>()
const state = coreState as any

const curr = computed(() => state.tables.find((x: any) => x.id === state.activeTableId))
const list = computed(() =>
  props.mode === 'transfer'
    ? state.tables.filter((t: any) => t.status === 'empty')
    : state.tables.filter((t: any) => (t.status === 'occupied' || t.status === 'precheck') && t.id !== (curr.value && curr.value.id))
)
const title = computed(() => (props.mode === 'transfer' ? '选择转入空台' : props.mode === 'merge' ? '选择并入目标桌' : '选择联台目标桌'))
</script>

<template>
  <view v-if="curr" class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="openTableActionsMenu()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-3">
      <view class="flex items-center justify-between">
        <text class="text-sm font-semibold">{{ curr.id }} · {{ title }}</text>
        <view class="w-8 h-8 rounded-full btn-dark text-xs flex items-center justify-center" @click="openTableActionsMenu()">✕</view>
      </view>
      <view class="grid grid-cols-3 gap-2">
        <template v-if="list.length">
          <view v-for="t in list" :key="t.id" class="as-btn p-3 rounded-xl btn-dark text-center" @click="executeTableRelation(mode, t.id)">
            <view class="font-display text-sm text-[#F3F4F8]">{{ t.id }}</view>
            <view class="text-[10px] text-[#8E93A4]">{{ t.area }}</view>
          </view>
        </template>
        <view v-else class="col-span-3 py-6 text-center text-xs text-[#8E93A4]">暂无可选桌台</view>
      </view>
    </view>
  </view>
</template>
