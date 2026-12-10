<!--
  记账（手机上从"更多"里"记账"那一行、看板上钱那张卡片的"记账"、待办里"固定开销未填写"点进来，2026-12-08 新导航）。
  里面就是原来首页"记账"那一格的那一块（components/LedgerPanel.vue，一个字没动），这一页只多了顶上的返回和标题、底下没有导航。
  平板横屏上记账还在首页的竖导航里，不进这一页。
  谁进得来：店里开通了记账，这台设备上又给看账和提成（view.books）；不是了（模块被关、权限被关）就退回去。
-->
<script setup lang="ts">
import { watch } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import LedgerPanel from '@/components/LedgerPanel.vue'
import { device } from '@/utils/device'
import { me, view } from '@/utils/session'
import { backHome as back, enterSub } from '@/utils/subpage'

onShow(() => {
  enterSub()
})
watch(
  () => me.loaded && !(me.modules.includes('ledger') && view.books),
  (gone) => gone && back(),
  { immediate: true }
)
</script>

<template>
  <view class="bp sub">
    <!-- 小程序右上角有微信的胶囊按钮：这一行右边让出它的宽度（utils/device.ts 的 capRight；网页版、App 是 0） -->
    <view class="sub-head" :style="`padding-top: ${device.top}px; padding-right: ${Math.max(16, device.capRight)}px`">
      <view class="sub-back tap" @click="back"><image class="sub-back-icon" src="/static/icons/back.svg" /></view>
      <text class="sub-title serif">记账</text>
    </view>
    <view class="sub-panel">
      <LedgerPanel :wide="false" />
    </view>
  </view>
</template>
