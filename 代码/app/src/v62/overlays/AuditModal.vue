<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 风控与交班审计弹层：照 Gemini 原型 openAuditModal() 里拼的那一段原样搬的。
// 原型里能滚的那一层（max-h-[82%] overflow-y-auto）换成了 scroll-view，内边距和 space-y-3 挪到了里面包的一层 view 上。
import { computed, ref } from 'vue'
import { me } from '@/utils/session'
import { live } from '../live'
import { state as coreState, fmt, closeOverlay } from '../core'
import { acceptShiftAndOpenNew, openClosingPosterModal } from '../logic/boss'

const state = coreState as any
const canAcceptShift = computed(() => !live.on || !!me.owner || !!(me.perms && me.perms.canShift))
const justAccepted = ref(false)
const posterLoading = ref(false)
// 看板翻到别的时间段时（真数据下才有），列的是那一段的日志
const x = () => (state.bossRange !== 'today' && state.boardExtra && state.boardExtra.key === state.bossRange ? state.boardExtra : null)

async function onAcceptShift() {
  const ok = await acceptShiftAndOpenNew(true)
  if (ok && !(state.shift.closed || state.shift.pendingAccept)) {
    justAccepted.value = true
  }
}

async function goClosingPoster() {
  if (posterLoading.value) return
  posterLoading.value = true
  try {
    await openClosingPosterModal(true)
  } finally {
    posterLoading.value = false
  }
}
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="closeOverlay()"></view>
    <scroll-view scroll-y enhanced :show-scrollbar="false" class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] max-h-[82%] overflow-y-auto no-scrollbar">
      <view class="k64-sheet-pad p-5 pb-7 space-y-3">
        <view class="flex items-center justify-between">
          <text class="text-sm font-semibold">风控与交班审计</text>
          <view class="w-8 h-8 rounded-full btn-dark text-xs flex items-center justify-center" @click="closeOverlay()">✕</view>
        </view>
        <view v-if="state.shift.closed || state.shift.pendingAccept" class="p-4 rounded-2xl card-crimson text-xs space-y-2.5">
          <view>
            <view class="font-semibold text-[#F3F4F8]">待验收交班盲盘单 · {{ state.shift.closedAt }}</view>
            <view class="text-[11px] text-[#CFD2DC] mt-1 font-mono-num">实点现金 {{ fmt(state.shift.actualCash) }} · 差额 {{ fmt(state.shift.diff) }}</view>
          </view>
          <view v-if="canAcceptShift" class="as-btn w-full py-2.5 rounded-full btn-silver text-xs text-center" @click="onAcceptShift()">{{ state.shift.pendingAccept ? '老板确认验收（签字留痕）' : '老板确认验收 · 开启下一营业班' }}</view>
        </view>
        <view v-else-if="justAccepted" class="p-4 rounded-2xl card-metal text-xs space-y-2.5" data-qa="audit-accepted-poster-card">
          <view>
            <view class="font-semibold text-[#E5E8F0]">✓ 交班单已验收留痕</view>
            <view class="text-[11px] text-[#8E93A4] mt-1">今晚账目已清，顺手生成一张脱敏打烊战报发朋友圈？</view>
          </view>
          <view class="flex items-center gap-2">
            <view class="as-btn flex-1 py-2.5 rounded-full btn-dark text-xs text-center text-[#CFD6E6]" @click="closeOverlay()">稍后再说</view>
            <view class="as-btn flex-1 py-2.5 rounded-full btn-silver text-xs text-center font-medium" data-qa="audit-go-poster" @click="goClosingPoster()">{{ posterLoading ? '生成中…' : '生成打烊战报 ›' }}</view>
          </view>
        </view>
        <view v-if="x()" class="text-[10px] text-[#8E93A4]">{{ x().label }} · {{ x().logs.length }} 条</view>
        <view v-for="(a, i) in (x() ? x().logs : state.auditLogs)" :key="i" class="p-3.5 rounded-2xl card-metal text-xs">
          <view class="text-[#F3F4F8] font-medium">{{ a.title }}</view>
          <view class="text-[10px] text-[#8E93A4] mt-1">{{ a.sub }}</view>
        </view>
      </view>
    </scroll-view>
  </view>
</template>
