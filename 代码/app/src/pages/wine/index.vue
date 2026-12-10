<!--
  存酒（手机上从"更多"里"存酒"那一行、看板待办里"存酒即将到期"点进来，2026-12-08 新导航）。
  里面就是原来首页"存酒"那一格的那一块（components/WinePanel.vue，一个字没动），这一页只多了顶上的返回和标题、底下没有导航。
  平板横屏上存酒还在首页的竖导航里，不进这一页。
  存酒关着（以前开过）：照样进得来，页面只读（不能新存、拍照），能查能取。从没开过的店没有入口；模块在别处被认出已经不在了就退回去。
-->
<script setup lang="ts">
import { computed, watch } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import WinePanel from '@/components/WinePanel.vue'
import { device } from '@/utils/device'
import { me } from '@/utils/session'
import { backHome as back, enterSub } from '@/utils/subpage'

/** 店里开通着存酒 */
const on = computed(() => me.modules.includes('wine'))
onShow(() => {
  enterSub()
})
// 开通着，或者开过、现在关着，才有这一页；都不是了就退回去
watch(
  () => me.loaded && !on.value && !me.modulesOff.includes('wine'),
  (gone) => gone && back(),
  { immediate: true }
)
</script>

<template>
  <view class="bp sub">
    <!-- 小程序右上角有微信的胶囊按钮：这一行右边让出它的宽度（utils/device.ts 的 capRight；网页版、App 是 0） -->
    <view class="sub-head" :style="`padding-top: ${device.top}px; padding-right: ${Math.max(16, device.capRight)}px`">
      <view class="sub-back tap" @click="back"><image class="sub-back-icon" src="/static/icons/back.svg" /></view>
      <text class="sub-title serif">存酒</text>
    </view>
    <view class="sub-panel">
      <!-- 存酒关着（以前开过）：只读 -->
      <WinePanel :wide="false" :readonly="!on" />
    </view>
  </view>
</template>
