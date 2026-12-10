<!--
  业绩（手机上从"更多"里"业绩"那一行点进来，2026-12-08 新导航）：全店的业绩排行和提成。
  里面就是原来首页"业绩"那一格的那一块（components/PerfPanel.vue，一个字没动），这一页只多了顶上的返回和标题、底下没有导航。
  平板横屏上业绩还在首页的竖导航里，不进这一页。
  谁进得来：店里开通了业绩和提成，这台设备上又给看营业数（view.sales）；不是了（模块被关、权限被关）就退回去。
  只看得到自己业绩的人进的是另一页"我的业绩"（pages/myperf）。
-->
<script setup lang="ts">
import { watch } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import PerfPanel from '@/components/PerfPanel.vue'
import { device } from '@/utils/device'
import { me, view } from '@/utils/session'
import { backHome as back, enterSub } from '@/utils/subpage'

onShow(() => {
  enterSub()
})
watch(
  () => me.loaded && !(me.modules.includes('perf') && view.sales),
  (gone) => gone && back(),
  { immediate: true }
)
</script>

<template>
  <view class="bp sub">
    <!-- 小程序右上角有微信的胶囊按钮：这一行右边让出它的宽度（utils/device.ts 的 capRight；网页版、App 是 0） -->
    <view class="sub-head" :style="`padding-top: ${device.top}px; padding-right: ${Math.max(16, device.capRight)}px`">
      <view class="sub-back tap" @click="back"><image class="sub-back-icon" src="/static/icons/back.svg" /></view>
      <text class="sub-title serif">业绩</text>
    </view>
    <view class="sub-panel">
      <PerfPanel :wide="false" />
    </view>
  </view>
</template>
