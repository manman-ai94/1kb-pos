<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 0.7.2 #4/#5 退品 / 批量退品原因弹窗（按权限分流：无权提审标「审」且拦结账，有权直接退标「退」）
import { computed, ref } from 'vue'
import { showToast } from '../core'
import { renderTableDetailSheet, confirmVoidOrRefund, confirmBatchVoidOrRefund, canVoidDirect } from '../logic/tables'

const props = defineProps<{ itemUid: string; isRefund: boolean; itemUids?: string[] }>()

const isBatch = computed(() => Array.isArray(props.itemUids) && props.itemUids.length > 1)
const hasPerm = computed(() => canVoidDirect())
const reasons = computed(() => (props.isRefund ? ['酒水售罄', '客人点错', '口感不合', '出酒过慢'] : ['点错了', '客人换酒', '出酒过慢', '口感不合']))
const customReason = ref<string>('')

function pickReason(r: string) {
  customReason.value = r
}

function submit() {
  const r = customReason.value.trim()
  if (!r) return showToast('请先输入或选择退品原因', true)
  if (isBatch.value && props.itemUids) {
    confirmBatchVoidOrRefund(props.itemUids, r)
    return
  }
  confirmVoidOrRefund(props.itemUid, r, props.isRefund)
}
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex items-center justify-center p-5">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="renderTableDetailSheet()"></view>
    <view class="relative w-full max-w-[330px] rounded-[24px] bg-[#13131A] border border-white/[0.12] p-5 space-y-3.5 fade-in" data-qa="void-prompt">
      <view class="flex items-center justify-between">
        <text class="text-sm font-semibold text-[#F3F4F8]">
          {{ hasPerm ? (isBatch ? '批量退品（共 ' + (itemUids ? itemUids.length : 0) + ' 项）' : '确认退品（记风控）') : (isBatch ? '提交批量退品审批（' + (itemUids ? itemUids.length : 0) + ' 项）' : '提交退品审批') }}
        </text>
        <view class="k63-op-close" @click="renderTableDetailSheet()">✕</view>
      </view>

      <view v-if="!hasPerm" class="k63-void-tip">
        当前账号无直接退品权限：提交后将标「审」并需管理员审批，审批前本桌无法结账。
      </view>

      <!-- 可自行输入原因 -->
      <input
        :value="customReason"
        :maxlength="50"
        placeholder="可自行输入退品原因，或点下方选择"
        placeholder-style="color:#6A6E80"
        class="w-full px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.12] text-xs text-[#F3F4F8]"
        data-qa="void-reason-input"
        @input="customReason = ($event as any).detail.value"
      />

      <!-- 下方快捷原因选择 -->
      <view class="grid grid-cols-2 gap-2">
        <view
          v-for="r in reasons"
          :key="r"
          class="as-btn py-2 px-3 rounded-xl text-xs text-center"
          :class="customReason === r ? 'btn-silver' : 'btn-dark'"
          :data-qa="'void-reason-' + r"
          @click="pickReason(r)"
        >{{ r }}</view>
      </view>

      <view class="grid grid-cols-2 gap-2 pt-1">
        <view class="as-btn py-2.5 rounded-full btn-dark text-xs text-center" @click="renderTableDetailSheet()">取消</view>
        <view
          class="as-btn py-2.5 rounded-full text-xs text-center font-medium"
          :class="customReason.trim() ? 'btn-vapor' : 'btn-dark opacity-50'"
          data-qa="void-submit-btn"
          @click="submit()"
        >{{ hasPerm ? '确认退品' : '确认提交审批' }}</view>
      </view>
    </view>
  </view>
</template>
