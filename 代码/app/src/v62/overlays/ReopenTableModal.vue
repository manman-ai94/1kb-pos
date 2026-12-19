<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 0.7.2 #11/#12 复台选择弹窗：展示本桌当营业日已清台账单列表 + 选中账单开台信息（营销/客人/消费/备注）+ 确认复台
import { computed, ref } from 'vue'
import { state as coreState, fmt, closeOverlay } from '../core'
import { commitReopenTable, renderTableDetailSheet } from '../logic/tables'

const props = defineProps<{ tid: string; candidates: any[] }>()
const state = coreState as any

const selectedIdx = ref<number>(0)
const submitting = ref(false)
const picked = computed<any>(() => (props.candidates && props.candidates[selectedIdx.value]) || null)
const srcTable = computed<any>(() => (state.tables || []).find((x: any) => x.id === props.tid))
const isOccupied = computed<boolean>(() => !!(srcTable.value && srcTable.value.status !== 'empty'))
const willJoinSplit = computed<boolean>(() => !!(isOccupied.value && picked.value && picked.value.sameSitGroup))
const previewTargetNo = computed<string>(() => {
  if (picked.value && picked.value.previewTableNo) return String(picked.value.previewTableNo)
  if (willJoinSplit.value) return `${props.tid}-拼${picked.value && Number(picked.value.subNo) > 0 ? Number(picked.value.subNo) : 1}`
  return isOccupied.value ? `${props.tid}-复1` : props.tid
})

function onBack() {
  if (isOccupied.value) {
    renderTableDetailSheet()
    return
  }
  closeOverlay()
}

async function onConfirm() {
  if (!picked.value || submitting.value) return
  submitting.value = true
  try {
    await commitReopenTable(picked.value, props.tid)
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="onBack()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-3.5" style="max-height:82%;overflow-y:auto;" data-qa="reopen-table-modal">
      <view class="k63-op-head">
        <view class="k63-op-head-l">
          <view class="k63-op-back" @click="onBack()">‹</view>
          <view class="min-w-0">
            <view class="text-sm font-semibold text-[#F3F4F8]">{{ tid }} · 选择复台账单</view>
            <view class="text-[10px] text-[#8E93A4] mt-0.5">本营业日共 {{ candidates ? candidates.length : 0 }} 张已清台账单可复台</view>
          </view>
        </view>
      </view>

      <!-- 0.9.11 #13 & 1.0.1 PM-Bug#3 确认复台按钮放最上面；同拼台组精准预告「归回拼台」不误写 -复1 -->
      <view
        class="as-btn w-full py-3 rounded-full btn-vapor text-xs text-center font-medium"
        :style="!picked || submitting ? 'opacity:0.45;' : ''"
        data-qa="reopen-confirm-btn"
        @click="onConfirm()"
      >
        {{ submitting ? '正在复台…' : willJoinSplit ? '确认复台（归回 ' + previewTargetNo + '）' : isOccupied ? '确认复台（生成独立复台桌）' : '确认复台至 ' + previewTargetNo }}
      </view>

      <view v-if="willJoinSplit" class="k63-void-tip">
        该账单属于当前 {{ tid }} 桌同一拼台组，复台后将归回为 {{ previewTargetNo }}，与在座主桌保持同组。
      </view>
      <view v-else-if="isOccupied" class="k63-void-tip">
        当前 {{ tid }} 桌已有其他客人在座，复台将自动生成独立复台桌（如 {{ tid }}-复1），不影响现有客人消费。
      </view>

      <!-- 0.9.11 #13 选中账单的开台与消费明细放上面 -->
      <view v-if="picked" class="k63-reopen-detail">
        <view class="text-[11px] text-[#8E93A4]">选中账单开台信息（单号 {{ picked.orderNo5 }}）</view>
        <view class="flex justify-between"><text class="text-[#8E93A4]">营销归属</text><text class="text-[#F3F4F8]">{{ picked.staffName }}</text></view>
        <view class="flex justify-between"><text class="text-[#8E93A4]">客人信息</text><text class="text-[#F3F4F8]">{{ picked.customerName }} · {{ picked.guests }}位</text></view>
        <view class="flex justify-between"><text class="text-[#8E93A4]">开台 / 清台</text><text class="font-mono-num text-[#F3F4F8]">{{ picked.openedAt || '--:--' }} → {{ picked.closedAt || '--:--' }}</text></view>
        <view class="flex justify-between"><text class="text-[#8E93A4]">消费金额</text><text class="font-mono-num text-[#F3F4F8] font-semibold">{{ fmt(picked.amount) }}</text></view>
        <view v-if="picked.remark" class="flex justify-between gap-2"><text class="text-[#8E93A4] shrink-0">备注</text><text class="text-[#F3F4F8] truncate">{{ picked.remark }}</text></view>
        <view v-if="picked.itemsSummary && picked.itemsSummary.length" class="pt-1 border-t border-white/[0.06] text-[10.5px] text-[#CFD6E6]">
          消费明细：{{ picked.itemsSummary.join('、') }}
        </view>
      </view>

      <!-- 下方：可复台账单选择列表 -->
      <view class="space-y-2">
        <view class="text-[11px] text-[#8E93A4]">切换已清台账单</view>
        <view
          v-for="(c, idx) in candidates"
          :key="c.orderId"
          class="k63-reopen-card"
          :class="selectedIdx === idx ? 'k63-reopen-on' : ''"
          :data-qa="'reopen-cand-' + idx"
          @click="selectedIdx = idx"
        >
          <view class="flex items-center justify-between text-xs">
            <text class="font-mono-num text-[#F3F4F8] font-medium">单号 {{ c.orderNo5 }}{{ c.subNo > 0 ? ' · 原拼' + c.subNo : '' }} · {{ c.closedAt || '本场' }}清台</text>
            <text class="font-mono-num text-[#F3F4F8] font-semibold">{{ fmt(c.amount) }}</text>
          </view>
          <view class="text-[10.5px] text-[#8E93A4] truncate">营销 {{ c.staffName }} · {{ c.customerName }} · {{ c.guests }}人</view>
        </view>
      </view>
    </view>
  </view>
</template>
