<!--
  今日订单页：平板上从工作台的"今日订单"、赠送退单退款几格点进来的那一页（手机上"订单"是首页底下的一格，不进这一页）。
  这一页只管顶上：返回、标题（看的是今天叫"今日订单"，别的日子叫"订单"）、标题旁边的合计；下面的东西都在 components/OrdersPanel.vue 里
  （2026-12-08 新导航时把里面搬成了组件，手机首页的"订单"那一格用的是同一份；这一页看着跟原来一样）。
  从工作台的退单、赠送、退款几格点进来时带 ?kind=void|gift|refund，直接停在那一段（没有那三段的人照旧只看订单）。
-->
<script setup lang="ts">
import { computed, ref } from 'vue'
import { onLoad, onShow } from '@dcloudio/uni-app'
import OrdersPanel from '@/components/OrdersPanel.vue'
import { device, measure } from '@/utils/device'
import { getSession } from '@/utils/session'

const startKind = ref('')
const isToday = ref(true)
const summary = ref('')
const top = computed(() => device.top) // 给手机顶上的状态栏留的高度
// 每回到这一页加一，里面重新取一次（第一次进来里面自己取，不用加）
const tick = ref(0)
let shownOnce = false

// 从工作台点"退单""赠送""退款"进来：停在那一段
onLoad((query) => {
  startKind.value = String(query?.kind || '')
})
onShow(() => {
  if (!getSession()) return uni.reLaunch({ url: '/pages/login/index' })
  measure()
  if (shownOnce) tick.value++
  shownOnce = true
})
const onHead = (v: { today: boolean; summary: string }) => {
  isToday.value = v.today
  summary.value = v.summary
}
const back = () => uni.navigateBack({ fail: () => uni.reLaunch({ url: '/pages/home/index' }) })
</script>

<template>
  <view class="bp od">
    <!-- 小程序右上角有微信的胶囊按钮：这一行右边让出它的宽度（utils/device.ts 的 capRight；网页版、App 是 0），放不下的小字自己折到下一行 -->
    <view class="od-head" :style="`padding-top: ${top}px; padding-right: ${Math.max(0, device.capRight - 16)}px`">
      <view class="od-back tap" @click="back"><image class="od-back-icon" src="/static/icons/back.svg" /></view>
      <text class="od-title serif">{{ isToday ? '今日订单' : '订单' }}</text>
      <text v-if="summary" class="od-sub">{{ summary }}</text>
    </view>

    <OrdersPanel :start-kind="startKind" :tick="tick" @head="onHead" />
  </view>
</template>

<style>
.od {
  padding: 0 16px 40px;
}
.od-head {
  padding-top: 14px;
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
}
.od-back {
  width: 40px;
  height: 40px;
  flex: none;
  border-radius: 20px;
  background: rgba(255, 255, 255, 0.07);
  border: 0.5px solid var(--hair);
  display: flex;
  align-items: center;
  justify-content: center;
}
.od-back-icon {
  width: 20px;
  height: 20px;
}
.od-title {
  font-size: 30px;
  line-height: 38px;
  font-weight: 600;
  letter-spacing: 0.04em;
  color: #fff;
}
.od-sub {
  font-size: 13px;
  color: var(--mute);
}
</style>
