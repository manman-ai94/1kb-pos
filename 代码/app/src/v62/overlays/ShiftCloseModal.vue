<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 弹层"交班盲盘对账"：照 Gemini 原型 openShiftCloseModal() 里 renderOverlay 的那一段原样搬的。
// 打开：logic/more.ts 的 openShiftCloseModal()（openOverlay('ShiftCloseModal', { activeCnt, clearCnt, cashExp, expectedCash })）。
// 四个数是打开那一刻算好的（跟原型一样）。
import { computed, onMounted } from 'vue'
import { me, view } from '@/utils/session'
import { live } from '../live'
import { state as coreState, tmp as coreTmp, fmt, closeOverlay, showToast, totalActiveUnpaid } from '../core'
import { commitBlindShift } from '../logic/more'

defineProps<{ activeCnt: number; clearCnt: number; cashExp: number; expectedCash: number }>()

const state = coreState as any
const tmp = coreTmp as any
// 输入框里现在的字（模板里不写类型断言，小程序的模板编译不一定认）
const val = (e: any) => e.detail.value
const canGoEod = computed(() => {
  if (!live.on) return state.role === 'boss'
  if (me.readOnly) return false
  if (me.owner && !view.ownOrPhone) return false
  return me.owner || !!(me.perms && me.perms.canShift && me.perms.canCash !== false)
})
onMounted(() => { tmp.blindCashInput = '' })
function closeBlindModal() { tmp.blindCashInput = ''; closeOverlay() }
function goDailyClose() {
  if (!live.on) {
    showToast('收银日结需登录真门店账号使用', true)
    return
  }
  closeBlindModal()
  uni.navigateTo({ url: '/sub-report/biz/index?eod=1' })
}
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="closeBlindModal()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-4">
      <view class="flex items-center justify-between">
        <view>
          <view class="text-sm font-semibold">交班盲盘对账</view>
          <view class="text-[10px] text-[#8E93A4] mt-0.5">录入实点前隐藏应有现金 · 防止凑数</view>
        </view>
        <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center" @click="closeBlindModal()">✕</view>
      </view>
      <view class="p-3 rounded-xl card-metal text-xs space-y-1.5">
        <view class="flex justify-between"><text class="text-[#8E93A4]">未结桌台（自动结转下一班）</text><text class="font-mono-num">{{ activeCnt }} 桌 · {{ fmt(totalActiveUnpaid()) }}</text></view>
        <view class="flex justify-between"><text class="text-[#8E93A4]">待清台</text><text class="font-mono-num">{{ clearCnt }} 桌</text></view>
        <view class="flex justify-between"><text class="text-[#8E93A4]">备用金 / 现金退款 / 现金支出</text><text class="font-mono-num">{{ fmt(state.shift.pettyCash) }} / −{{ fmt(state.shift.cashRefunds) }} / −{{ fmt(cashExp) }}</text></view>
      </view>
      <view>
        <view class="text-[11px] text-[#8E93A4] mb-1.5">请清点钱箱输入实点现金{{ live.on ? '' : `（演示参考值：${expectedCash}）` }}</view>
        <input type="digit" :value="tmp.blindCashInput" placeholder="输入钱箱实点现金金额" class="w-full px-3.5 py-3 rounded-xl bg-[#08080C] border border-white/[0.12] font-mono-num text-base text-[#F3F4F8] outline-none" @input="tmp.blindCashInput = val($event)" />
      </view>
      <view class="flex items-center gap-2.5">
        <view v-if="canGoEod" class="as-btn shrink-0 px-5 py-3.5 rounded-full btn-silver text-xs text-center" data-qa="shift-go-eod" @click="goDailyClose()">日结</view>
        <view class="as-btn flex-1 py-3.5 rounded-full btn-vapor text-xs text-center" @click="commitBlindShift(expectedCash)">确认交班并推送老板验收</view>
      </view>
    </view>
  </view>
</template>
