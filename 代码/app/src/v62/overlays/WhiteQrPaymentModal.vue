<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 结账页的白底收款码：照 Gemini 原型 openWhiteQrPaymentModal() 里 renderOverlay 的那一段原样搬的。
// 原型靠 window._redrawQr 自己重画自己；这里选的是微信还是支付宝放在 tmp.qrChannel / tmp.qrKey，改了页面自己变。
import { computed } from 'vue'
import { tmp as coreTmp, fmt, closeOverlay } from '../core'
import { confirmQrPayment } from '../logic/checkout'
import { live, cancelPendingMixedScan, cancelPendingScanById, isFakePayEnabled, refreshQrStatus } from '../live'

const props = defineProps<{ due: number; tableId: string }>()
const tmp = coreTmp as any
const fakePayOn = computed(() => !live.on || isFakePayEnabled())

function onCloseQr() {
  if (live.busy) return
  const splitPid = live.on && tmp.pendingSplitQr && tmp.pendingSplitQr.paymentId ? Number(tmp.pendingSplitQr.paymentId) : 0
  const cashPid = live.on && tmp.pendingCashCall && tmp.pendingCashCall.paymentId ? Number(tmp.pendingCashCall.paymentId) : 0
  // 0.9.3 #8 没有现金权限的组合付：客人没扫就关了码，什么都不推、什么都不记
  tmp.pendingCashCall = null
  tmp.pendingSplitQr = null
  if (live.on && tmp.pendingMixedScan) {
    cancelPendingMixedScan()
    return
  }
  closeOverlay()
  if (splitPid > 0) cancelPendingScanById(splitPid)
  else if (cashPid > 0) cancelPendingScanById(cashPid)
}

async function onConfirmQr() {
  await confirmQrPayment(tmp.qrChannel, tmp.qrKey, props.due)
}

function pickChannel(label: string, key: 'wx' | 'ali') {
  if (live.on && (tmp.pendingMixedScan || (tmp.pendingSplitQr && tmp.pendingSplitQr.paymentId) || (tmp.pendingCashCall && tmp.pendingCashCall.paymentId))) return
  tmp.qrChannel = label
  tmp.qrKey = key
  if (tmp.pendingCashCall) { tmp.pendingCashCall.chKey = key; tmp.pendingCashCall.chLabel = key === 'ali' ? '支付宝' : '微信' }
}

// 原型：Array.from({length:49}, (_,i) => [...].includes(i) ? 黑 : 透明)
const QR_ON = [0, 1, 2, 4, 5, 6, 7, 13, 14, 16, 18, 20, 22, 24, 25, 28, 30, 32, 34, 36, 38, 40, 42, 43, 44, 47, 48]
const qrCells = Array.from({ length: 49 }, (_, i) => QR_ON.includes(i))
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex items-center justify-center p-5">
    <view class="absolute inset-0 bg-black/85 backdrop-blur-sm" @click="onCloseQr()"></view>
    <view class="relative w-full max-w-[320px] rounded-[28px] bg-white text-[#111115] p-6 space-y-4 fade-in shadow-2xl">
      <view class="flex items-center justify-between">
        <text class="text-xs font-semibold text-[#525668]">1Kb 门店收款码 · {{ tableId }}</text>
        <view class="as-btn-c w-7 h-7 rounded-full bg-black/10 text-xs text-center" @click="onCloseQr()">✕</view>
      </view>
      <view class="text-center">
        <view class="font-mono-num text-3xl font-bold text-[#09090D]">{{ fmt(due) }}</view>
        <view class="flex justify-center gap-2 mt-2">
          <view class="as-btn px-3 py-1 rounded-full text-[11px] text-center" :class="tmp.qrKey === 'wx' ? 'bg-[#111115] text-white' : 'bg-black/5 text-[#525668] opacity-50'" @click="pickChannel('微信支付', 'wx')">微信</view>
          <view class="as-btn px-3 py-1 rounded-full text-[11px] text-center" :class="tmp.qrKey === 'ali' ? 'bg-[#111115] text-white' : 'bg-black/5 text-[#525668] opacity-50'" @click="pickChannel('支付宝', 'ali')">支付宝</view>
        </view>
        <view v-if="live.on && tmp.pendingMixedScan" class="text-[10px] text-[#8E93A4] mt-1.5">待付扫码中 · 如需换方式请点右上角 ✕ 取消待付</view>
        <view v-if="tmp.pendingCashCall" class="text-[10px] text-[#8E93A4] mt-1.5 font-mono-num" data-qa="qr-cash-call-note">到账后剩余现金 {{ fmt(tmp.pendingCashCall.cashYuan) }} 推给吧台收</view>
      </view>
      <view class="w-44 h-44 mx-auto p-3 rounded-2xl border-2 border-[#111115] bg-white grid grid-cols-7 gap-1">
        <view v-for="(on, i) in qrCells" :key="i" class="rounded-[1px]" :class="on ? 'bg-[#111115]' : 'bg-transparent'"></view>
      </view>
      <view v-if="fakePayOn" class="as-btn w-full py-3 rounded-full bg-[#C4253D] text-white text-xs font-semibold text-center" @click="onConfirmQr()">模拟客人已扫码到账</view>
      <view v-else class="space-y-2">
        <view class="text-center text-[10.5px] text-[#525668]">等待客人扫码支付 · 到账后自动回写</view>
        <view class="as-btn w-full py-3 rounded-full bg-[#111115] text-white text-xs font-semibold text-center" @click="refreshQrStatus()">刷新查看到账状态</view>
      </view>
    </view>
  </view>
</template>
