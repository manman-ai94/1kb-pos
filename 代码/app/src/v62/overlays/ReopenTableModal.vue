<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 0.7.2 #11/#12 复台选择弹窗：展示本桌当营业日已清台账单列表 + 选中账单开台信息（营销/客人/消费/备注）+ 确认复台
import { computed, ref } from 'vue'
import { me } from '@/utils/session'
import { state as coreState, fmt, closeOverlay } from '../core'
import { live } from '../live'
import { commitReopenTable, renderTableDetailSheet } from '../logic/tables'

const props = defineProps<{ tid: string; candidates: any[] }>()
const state = coreState as any
const hideOrderAmt = computed<boolean>(() => !!(live.on && !me.perms.owner && me.perms.extPerms && me.perms.extPerms.hideOrderAmount))

const selectedIdx = ref<number>(0)
const submitting = ref(false)
const creditConfirmOpen = ref(false)
const picked = computed<any>(() => (props.candidates && props.candidates[selectedIdx.value]) || null)
const pickedHasCredit = computed<boolean>(() => !!(picked.value && (picked.value.hasUnpaidCredit || Number(picked.value.creditAmount || 0) > 0)))
const srcTable = computed<any>(() => (state.tables || []).find((x: any) => x.id === props.tid))
const isOccupied = computed<boolean>(() => !!(srcTable.value && srcTable.value.status !== 'empty'))
const previewTargetNo = computed<string>(() => {
  if (picked.value && picked.value.previewTableNo) return String(picked.value.previewTableNo)
  return isOccupied.value ? `${props.tid}-复1` : props.tid
})

function onBack() {
  if (isOccupied.value) {
    renderTableDetailSheet()
    return
  }
  closeOverlay()
}

async function doReopenNow() {
  if (!picked.value || submitting.value) return
  creditConfirmOpen.value = false
  submitting.value = true
  try {
    await commitReopenTable(picked.value, props.tid)
  } finally {
    submitting.value = false
  }
}

async function onConfirm() {
  if (!picked.value || submitting.value) return
  if (pickedHasCredit.value) {
    creditConfirmOpen.value = true
    return
  }
  await doReopenNow()
}
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="onBack()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-3.5 k63-td-tall k64-safe-b flex flex-col" style="overflow-y:auto;" data-qa="reopen-table-modal">
      <view class="k63-op-head">
        <view class="k63-op-head-l">
          <view class="k63-op-back" @click="onBack()">‹</view>
          <view class="min-w-0">
            <view class="text-sm font-semibold text-[#F3F4F8]">{{ tid }} · {{ isOccupied ? '选择复台账单' : '选择反结账账单' }}</view>
            <view class="text-[10px] text-[#8E93A4] mt-0.5">本营业日共 {{ candidates ? candidates.length : 0 }} 张已清台账单{{ isOccupied ? '可复台' : '可反结账' }}</view>
          </view>
        </view>
      </view>

      <!-- 1.0.4 #5 (3B) 原桌空闲回原桌；原桌非空（含原拼台）一律按顺序生成「桌号-复1、复2…」 -->
      <view
        class="as-btn w-full py-3 rounded-full btn-vapor text-xs text-center font-medium"
        :style="!picked || submitting ? 'opacity:0.45;' : ''"
        data-qa="reopen-confirm-btn"
        @click="onConfirm()"
      >
        {{ submitting ? '处理中…' : (isOccupied ? '确认复台' : '确认反结账') }}
      </view>

      <view v-if="isOccupied" class="k63-void-tip">
        当前 {{ tid }} 桌已有客人在座，复台将自动生成临时桌 {{ previewTargetNo }}，不影响现有客人消费。
      </view>

      <view v-if="pickedHasCredit" class="p-3 rounded-2xl card-crimson text-xs space-y-1" data-qa="reopen-credit-warn">
        <view class="font-medium text-[#F4F6FA]">含未回款签单{{ picked.creditSigner ? '（' + picked.creditSigner + '）' : '' }} {{ hideOrderAmt ? '--' : fmt(picked.creditAmount || picked.amount) }}</view>
        <view class="text-[11px] text-[#CFD6E6]">该单含未回款签单，复台后保留已结签单状态（不会自动撤销签单）；如需撤签重结或恢复挂账额度，请在桌台内点击「撤销签单」。</view>
      </view>

      <!-- 0.9.11 #13 选中账单的开台与消费明细放上面 -->
      <view v-if="picked" class="k63-reopen-detail">
        <view class="text-[11px] text-[#8E93A4]">选中账单开台信息（单号 {{ picked.orderNo5 }}）</view>
        <view class="flex justify-between"><text class="text-[#8E93A4]">营销归属</text><text class="text-[#F3F4F8]">{{ picked.staffName }}</text></view>
        <view class="flex justify-between"><text class="text-[#8E93A4]">客人信息</text><text class="text-[#F3F4F8]">{{ picked.customerName }} · {{ picked.guests }}位</text></view>
        <view class="flex justify-between"><text class="text-[#8E93A4]">开台 / 清台</text><text class="font-mono-num text-[#F3F4F8]">{{ picked.openedAt || '--:--' }} → {{ picked.closedAt || '--:--' }}</text></view>
        <view class="flex justify-between"><text class="text-[#8E93A4]">消费金额</text><text class="font-mono-num text-[#F3F4F8] font-semibold">{{ hideOrderAmt ? '--' : fmt(picked.amount) }}</text></view>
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
            <view class="flex items-center gap-1.5 min-w-0">
              <text class="font-mono-num text-[#F3F4F8] font-medium truncate">单号 {{ c.orderNo5 }}{{ c.subNo > 0 ? ' · 原拼' + c.subNo : '' }} · {{ c.closedAt || '本场' }}清台</text>
              <text v-if="c.hasUnpaidCredit" class="text-[9.5px] px-1.5 py-0.5 rounded bg-[#C4253D]/25 text-[#E5687D] shrink-0">签单</text>
            </view>
            <text class="font-mono-num text-[#F3F4F8] font-semibold shrink-0">{{ hideOrderAmt ? '--' : fmt(c.amount) }}</text>
          </view>
          <view class="text-[10.5px] text-[#8E93A4] truncate">营销 {{ c.staffName }} · {{ c.customerName }} · {{ c.guests }}人</view>
        </view>
      </view>
    </view>

    <!-- 1.4.0 #20（K3）：未回款签单复台二次确认弹层 -->
    <view v-if="creditConfirmOpen && picked" class="k63-cfm-mask" data-qa="reopen-credit-confirm">
      <view class="absolute inset-0 bg-black/80" @click="creditConfirmOpen = false"></view>
      <view class="k63-cfm-card">
        <view class="text-sm font-semibold text-[#F4F6FA]">确认复台该签单账单？</view>
        <view class="text-xs text-[#CFD6E6] leading-relaxed">
          该单含未回款签单（{{ picked.creditSigner || '挂账员工' }} · {{ hideOrderAmt ? '--' : fmt(picked.creditAmount || picked.amount) }}），回到 {{ previewTargetNo }} 桌后保持已结签单状态，不会自动撤销签单；如需撤销签单恢复挂账额度或重结，请在桌内点击「撤销签单」。
        </view>
        <view class="grid grid-cols-2 gap-2.5 pt-1">
          <view class="as-btn py-2.5 rounded-full btn-dark text-xs text-center" @click="creditConfirmOpen = false">取消</view>
          <view class="as-btn py-2.5 rounded-full btn-vapor text-xs font-semibold text-center" data-qa="reopen-credit-confirm-ok" @click="doReopenNow()">确认复台</view>
        </view>
      </view>
    </view>
  </view>
</template>
