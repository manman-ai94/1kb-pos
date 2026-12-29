<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 1.4.0 #21（K3）：签单人仅限本店在职且已开「挂账签单」的员工（含店主免限），删除「+ 新增签单人」与「常用签单人」，卡片做高至 75vh
import { computed, onMounted, ref } from 'vue'
import * as Api from '@/api/bar'
import { fmt, closeOverlay, showToast } from '../core'
import { commitCreditTab } from '../logic/checkout'
import { live } from '../live'

const props = defineProps<{ due: number; staffList?: Api.EligibleCreditStaff[] }>()
const list = ref<Api.EligibleCreditStaff[]>(Array.isArray(props.staffList) ? props.staffList : [])
const loading = ref(false)
const dueFen = computed(() => Math.round((Number(props.due) || 0) * 100))

onMounted(async () => {
  if (!live.on || list.value.length > 0) return
  loading.value = true
  try {
    list.value = (await Api.getCreditEligibleStaff()) || []
  } catch (e: any) {
    showToast((e && e.message) || '加载可签单员工失败', true)
  } finally {
    loading.value = false
  }
})

function isOverCap(s: Api.EligibleCreditStaff): boolean {
  if (s.unlimited || s.owner) return false
  const left = Number(s.creditLeft || 0)
  return dueFen.value > left
}

function quotaText(s: Api.EligibleCreditStaff): string {
  if (s.unlimited || s.owner) return '店主 · 不限额度'
  const leftYuan = Math.max(0, Number(s.creditLeft || 0)) / 100
  const capYuan = Math.max(0, Number(s.creditSignCap || 0)) / 100
  return `可用 ${fmt(leftYuan)} / 总额 ${fmt(capYuan)}`
}

function onPick(s: Api.EligibleCreditStaff) {
  if (isOverCap(s)) {
    const leftYuan = Math.max(0, Number(s.creditLeft || 0)) / 100
    showToast(`${s.name} 可用挂账额度不足（剩余 ${fmt(leftYuan)}）`, true)
    return
  }
  commitCreditTab(s.userId, s.name, props.due)
}
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 k63-credit-sheet k64-safe-b" data-qa="credit-signer-modal">
      <view class="flex items-center justify-between pb-3 border-b border-white/[0.07] shrink-0">
        <view class="min-w-0">
          <view class="text-sm font-semibold text-[#F4F6FA]">选择挂账签单员工 · <text class="font-mono-num">{{ fmt(due) }}</text></view>
          <view class="text-[10.5px] text-[#8E93A4] mt-0.5">仅限本店在职且开通挂账签单的员工（含店主免限），不计今日实收</view>
        </view>
        <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center shrink-0" @click="closeOverlay()">✕</view>
      </view>

      <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar pt-3" style="height:0;min-height:0;">
        <view v-if="loading" class="py-12 text-center text-xs text-[#8E93A4]">正在加载可挂账员工…</view>
        <view v-else-if="!list.length" class="py-12 text-center space-y-1.5">
          <view class="text-xs text-[#CFD6E6]">暂无可用的挂账签单员工</view>
          <view class="text-[10.5px] text-[#7D8498]">请店主在「工作台 → 员工管理」为员工开启挂账签单并设置额度</view>
        </view>
        <view v-else class="space-y-2 pb-4">
          <view
            v-for="s in list"
            :key="s.userId"
            class="w-full py-3.5 px-4 rounded-2xl border flex items-center justify-between gap-2.5"
            :class="isOverCap(s) ? 'bg-white/[0.03] border-white/[0.05] opacity-50' : 'btn-dark border-white/[0.09]'"
            :data-qa="'credit-staff-' + s.userId"
            @click="onPick(s)"
          >
            <view class="min-w-0 flex-1">
              <view class="flex items-center gap-1.5 min-w-0">
                <text class="text-sm font-semibold text-[#F4F6FA] truncate">{{ s.name }}</text>
                <text v-if="s.staffNo" class="text-[10px] font-mono-num text-[#7D8498] shrink-0">#{{ s.staffNo }}</text>
                <text v-if="s.owner" class="text-[9.5px] px-1.5 py-0.5 rounded bg-[#C4253D]/25 text-[#E5687D] shrink-0">店主</text>
              </view>
              <view class="text-[11px] font-mono-num mt-1" :class="isOverCap(s) ? 'text-[#E06478]' : 'text-[#9DA4B8]'">
                {{ quotaText(s) }}
              </view>
            </view>
            <view
              class="px-3 py-1.5 rounded-full text-[11px] font-medium shrink-0"
              :class="isOverCap(s) ? 'bg-white/[0.05] text-[#7D8498]' : 'btn-silver'"
            >{{ isOverCap(s) ? '额度不足' : '确认挂账' }}</view>
          </view>
        </view>
      </scroll-view>
    </view>
  </view>
</template>
