<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 签单未回款账本弹层：照 Gemini 原型 openCreditTabsModal() 里拼的那一段原样搬的。
import { computed, onMounted, ref } from 'vue'
import { me } from '@/utils/session'
import { state as coreState, fmt, closeOverlay } from '../core'
import { settleCreditTab } from '../logic/boss'
import { live, fetchPayMethods } from '../live'
import type { PayMethodItem } from '@/api/bar'

const state = coreState as any
const hideOrderAmt = computed<boolean>(() => !!(live.on && !me.perms.owner && me.perms.extPerms && me.perms.extPerms.hideOrderAmount))
const defaultWays = [
  { v: 'wx', id: undefined as number | undefined, legacyMethod: 1, l: '微信' },
  { v: 'ali', id: undefined as number | undefined, legacyMethod: 2, l: '支付宝' },
  { v: 'cash', id: undefined as number | undefined, legacyMethod: 3, l: '现金' },
]
const repayWays = ref(defaultWays.slice())
const repayLoadedEmpty = ref(false)
const hasUnsettledCredit = computed(() => !!(state.creditTabs && state.creditTabs.some((c: any) => !c.settled)))

function pickRepayWay(w: { v: string; id?: number; legacyMethod: number; l: string }) {
  state.creditRepayCh = w.v
  state.creditRepayOpt = { id: w.id, legacyMethod: w.legacyMethod, name: w.l }
}

onMounted(async () => {
  // Helium P1-8：每次打开先清脏状态，防跨店或删除自定义方式后提交旧 payMethodId
  state.creditRepayOpt = null
  state.creditRepayCh = 'wx'
  repayLoadedEmpty.value = false
  if (!live.on) return
  const pms: PayMethodItem[] | null = await fetchPayMethods('pos_order')
  if (Array.isArray(pms)) {
    const avail = pms.filter((x) => x.legacyMethod !== 4 && x.legacyMethod !== 5)
    repayWays.value = avail.map((pm) => ({
      v: pm.builtin ? pm.code : ('pm_' + pm.id),
      id: pm.id,
      legacyMethod: pm.legacyMethod,
      l: pm.name,
    }))
    if (repayWays.value.length) {
      pickRepayWay(repayWays.value[0])
    } else {
      repayLoadedEmpty.value = true
      state.creditRepayOpt = null
      state.creditRepayCh = ''
    }
  }
})
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-3 k64-safe-b">
      <view class="flex items-center justify-between">
        <text class="text-sm font-semibold">签单未回款账本</text>
        <view class="w-8 h-8 rounded-full btn-dark text-xs flex items-center justify-center" @click="closeOverlay()">✕</view>
      </view>
      <!-- 回款用什么收的：原型没有这一排（它一律记微信）。真数据下要选，钱才记得对（Gemini 验收第 3 项） -->
      <view v-if="live.on && hasUnsettledCredit" class="space-y-1.5">
        <text class="text-[11px] text-[#8E93A4]">回款收的是</text>
        <view v-if="repayLoadedEmpty" class="text-[10.5px] text-[#E06478] py-1">当前未开启任何可用回款支付方式，请先在门店→支付方式开启</view>
        <view v-else class="flex flex-wrap gap-1.5">
          <view v-for="m in repayWays" :key="m.v" class="as-btn px-3 py-1 rounded-full text-[10px] text-center" :class="(state.creditRepayCh || 'wx') === m.v ? 'btn-silver' : 'btn-dark'" @click="pickRepayWay(m)">{{ m.l }}</view>
        </view>
      </view>
      <view v-if="live.on && !state.creditTabs.length" class="text-xs text-[#6A6E80] text-center py-3">没有签单</view>
      <view v-for="c in state.creditTabs" :key="c.id" class="p-3.5 rounded-2xl card-metal flex items-center justify-between text-xs">
        <view><view class="font-medium text-[#F3F4F8]">{{ c.signer }} · {{ c.table }}</view><view class="text-[10px] text-[#8E93A4] mt-0.5">{{ c.time }} · {{ c.note }}</view></view>
        <text v-if="c.settled" class="text-[11px] text-[#8E93A4]">已回款</text>
        <view v-else class="as-btn px-3 py-1.5 rounded-full text-[11px] text-center" :class="repayLoadedEmpty ? 'btn-dark opacity-50' : 'btn-silver'" @click="!repayLoadedEmpty && settleCreditTab(c.id)">核销 {{ hideOrderAmt ? '--' : fmt(c.amt) }}</view>
      </view>
    </view>
  </view>
</template>
