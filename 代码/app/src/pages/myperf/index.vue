<!--
  我的业绩（手机上从"更多"名片下面那一行"本班业绩"点进来，2026-12-08 新导航）：本班、本月业绩、本月提成、提成规则。
  就是原来店员工作台上"我的业绩"那一块（平板横屏的店员工作台上它还在，components/WorkStaff.vue），算法一样：
    大数字看本班（进行中这一班里我的业绩）；没开班就是 ¥0，下面写"未开班"。后面跟本班的提成，下面是本月的业绩、提成。
    店主只算业绩不算提成：提成写"不计提成"。这一班反结账冲掉了我以前结的单，业绩、单数、提成会是负的：−¥122.40、−1 单。
  谁进得来：店里开通了业绩和提成（没开通、刚被平台关掉的退回去）。入口只给这台设备上不看营业数的人，能看营业数的在"更多"里看全店的"业绩"。
-->
<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import * as Api from '@/api/bar'
import type { PerfMine, Shift, WorkMine } from '@/api/bar'
import RuleSheet from '@/components/RuleSheet.vue'
import type { ApiError } from '@/utils/request'
import { device } from '@/utils/device'
import { dropModule, me } from '@/utils/session'
import { minusSign, money, yuan } from '@/utils/format'
import { backHome as back, enterSub } from '@/utils/subpage'

const shift = ref<Shift | null>(null)
const mine = ref<WorkMine | null>(null) // 我本班的业绩
const perf = ref<PerfMine | null>(null) // 我本班和本月的提成
const ruleOpen = ref(false) // 提成规则：点开从底部滑出

// 平台刚关掉了这个模块：从开通名单里拿掉（下面的 watch 跟着退回去）
const off = (e: unknown) => {
  if ((e as ApiError).code === Api.MODULE_OFF) dropModule('perf')
}
// 三样各取各的：一样出错不影响别的，出错的那一样留着上一次的
const load = () =>
  Promise.all([
    Api.getShiftCurrent()
      .then((v) => (shift.value = v))
      .catch(() => {}),
    Api.getWorkMine()
      .then((v) => (mine.value = v))
      .catch(off),
    Api.getPerfMine()
      .then((v) => (perf.value = v))
      .catch(off)
  ])
onShow(() => {
  if (enterSub()) load()
})
// 店里没开通业绩和提成（刚被关掉）：这一页没有东西可看，退回去
watch(
  () => me.loaded && !me.modules.includes('perf'),
  (gone) => gone && back(),
  { immediate: true }
)

// 有没有进行中的班：本班的数回来带着班次编号，或者问"本班"回来不是空
const onShift = computed(() => !!shift.value || !!mine.value?.shiftId)
// 店主只算业绩不算提成：提成写"不计提成"（后端回的店主那一行提成都是 0）
const noCommission = computed(() => me.owner || !!perf.value?.month?.owner)
// 大数字下面一行：本班 · 3 单 · 提成 ¥12
const mineSub = computed(() => {
  if (!onShift.value) return '未开班'
  const n = mine.value ? mine.value.orderCount : 0
  const c = !perf.value?.shift ? '' : noCommission.value ? ' · 不计提成' : ` · 提成 ${money(perf.value.shift.commission)}`
  return `本班 · ${minusSign(n)}${Math.abs(n)} 单${c}`
})
const mineAmount = computed(() => (onShift.value && mine.value ? mine.value.amount : 0))
</script>

<template>
  <view class="bp sub">
    <!-- 小程序右上角有微信的胶囊按钮：这一行右边让出它的宽度（utils/device.ts 的 capRight；网页版、App 是 0） -->
    <view class="sub-head" :style="`padding-top: ${device.top}px; padding-right: ${Math.max(16, device.capRight)}px`">
      <view class="sub-back tap" @click="back"><image class="sub-back-icon" src="/static/icons/back.svg" /></view>
      <text class="sub-title serif">我的业绩</text>
    </view>
    <view class="sub-body">
      <view class="card wk-mine">
        <view class="serif wk-big"><text v-if="mineAmount < 0" class="silver-text wk-big-num">−</text><text class="wk-big-yen">¥</text><text class="silver-text wk-big-num">{{ yuan(Math.abs(mineAmount)) }}</text></view>
        <text class="wk-mine-sub">{{ mineSub }}</text>
        <view v-if="perf" class="wk-month">
          <view class="wk-month-cell">
            <text class="lab">本月业绩</text>
            <text class="wk-month-num serif">{{ minusSign(perf.month.amount) }}<text class="money-sign">¥</text>{{ yuan(Math.abs(perf.month.amount)) }}</text>
          </view>
          <view class="wk-month-cell">
            <text class="lab">本月提成</text>
            <text v-if="noCommission" class="wk-month-num ws-no-comm">不计提成</text>
            <text v-else class="wk-month-num serif">{{ minusSign(perf.month.commission) }}<text class="money-sign">¥</text>{{ yuan(Math.abs(perf.month.commission)) }}</text>
          </view>
        </view>
      </view>
      <view class="card mine-list">
        <view class="mine-row tap" @click="ruleOpen = true">
          <text class="mine-row-name">提成规则</text>
          <image class="mine-row-arrow" src="/static/icons/chevron.svg" />
        </view>
      </view>
    </view>
    <RuleSheet :show="ruleOpen" :wide="false" @close="ruleOpen = false" />
  </view>
</template>
