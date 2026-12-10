<!--
  我的（手机上从"更多"最上面的名片点进来，2026-12-08 新导航）：我是谁、修改密码、退出登录。
  里面的东西就是原来首页"我的"那一块（平板横屏上它还在首页的竖导航里，没动），样式在 App.vue。
  "这台是我自己的"那一行：平板上、能看营业数或者看账和提成的人才有（平板竖着拿时排成手机的样子，从这里开关）；
    记在这台设备上、按账号分开记。打开就照权限给老板版（底下多一格"看板"），关掉回到店员版。
-->
<script setup lang="ts">
import { onShow } from '@dcloudio/uni-app'
import { BRAND } from '@/utils/brand'
import { device } from '@/utils/device'
import { clearSession, me, view } from '@/utils/session'
import { backHome as back, enterSub } from '@/utils/subpage'

onShow(() => {
  enterSub()
})
const toggleOwn = () => {
  me.ownDevice = !me.ownDevice
}
const goPassword = () => uni.navigateTo({ url: '/pages/password/index' })
const logout = () => {
  clearSession()
  uni.reLaunch({ url: '/pages/login/index' })
}
</script>

<template>
  <view class="bp sub k62">
    <!-- 小程序右上角有微信的胶囊按钮：这一行右边让出它的宽度（utils/device.ts 的 capRight；网页版、App 是 0） -->
    <view class="sub-head" :style="`padding-top: ${device.top}px; padding-right: ${Math.max(16, device.capRight)}px`">
      <view class="sub-back tap" @click="back"><image class="sub-back-icon" src="/static/icons/back.svg" /></view>
      <text class="sub-title serif">我的</text>
    </view>
    <view class="sub-body">
      <view class="card profile">
        <view class="profile-avatar serif">{{ me.nickname.slice(0, 1) }}</view>
        <view>
          <text class="profile-name serif">{{ me.nickname }}</text>
          <text class="profile-sub">{{ me.shopName }} · {{ me.perms.positionName || '还没分岗位' }}</text>
        </view>
      </view>
      <view class="card mine-list">
        <!-- 平板上、能看营业数或者看账和提成的人才有这一行 -->
        <view v-if="view.ownSwitch" class="mine-row tap" @click="toggleOwn">
          <text class="mine-row-name">这台是我自己的</text>
          <view class="mine-sw" :class="{ 'is-on': me.ownDevice }"><view class="mine-sw-knob"></view></view>
        </view>
        <view class="mine-row tap" @click="goPassword">
          <text class="mine-row-name">修改密码</text>
          <image class="mine-row-arrow" src="/static/icons/chevron.svg" />
        </view>
      </view>
      <view class="btn btn-ghost tap logout" @click="logout">退出登录</view>
      <view class="brand-foot">
        <image class="brand-foot-logo" src="/static/brand/logo-small.svg" />
        <text class="brand-foot-slogan">{{ BRAND.sloganParts.join(' ') }}</text>
      </view>
    </view>
  </view>
</template>
