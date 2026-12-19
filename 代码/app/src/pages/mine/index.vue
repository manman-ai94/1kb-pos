<!--
  我的（平板横屏保留页；手机端已收编进 v62 Tab 4）：
  1.0.1 安全加固（1A）：同步封死平板免密切回店主视图后门（降权锁回公用态 1 秒盲按并清敏感缓存，提权回店主必调后端 verifyOwnPassword 验密并防竞态）；
  退出登录补齐 leaveLive() 防止切号残留状态。
-->
<script setup lang="ts">
import { ref } from 'vue'
import { onHide, onShow, onUnload } from '@dcloudio/uni-app'
import { verifyOwnPassword } from '@/api/bar'
import { BRAND } from '@/utils/brand'
import { device } from '@/utils/device'
import { clearSession, me, sessionGen, view } from '@/utils/session'
import { backHome as back, enterSub } from '@/utils/subpage'
import { leaveLive, live, purgeBossSensitiveCache } from '@/v62/live'
import { state as v62State } from '@/v62/core'

const unlockOpen = ref(false)
const unlockPwd = ref('')
const unlockBusy = ref(false)
const unlockErr = ref('')
let unlockSeq = 0

function closeUnlock() {
  unlockSeq++
  unlockOpen.value = false
  unlockPwd.value = ''
  unlockErr.value = ''
  unlockBusy.value = false
}

onShow(() => {
  enterSub()
})
onHide(closeUnlock)
onUnload(closeUnlock)

const toggleOwn = () => {
  // 降权锁回公用店员视图：零密码 1 秒盲按 + 同步清空老板敏感缓存与角色状态
  if (me.ownDevice) {
    me.ownDevice = false
    if (live.on) purgeBossSensitiveCache()
    uni.showToast({ title: '已锁回公用店员视图', icon: 'none' })
    return
  }
  // 提权切回店主/本人权限视图：必须二次验证登录密码
  unlockSeq++
  unlockPwd.value = ''
  unlockErr.value = ''
  unlockBusy.value = false
  unlockOpen.value = true
}

async function confirmUnlock() {
  if (unlockBusy.value) return
  const pwd = unlockPwd.value
  if (!pwd) {
    unlockErr.value = '请输入当前账号的登录密码'
    return
  }
  const seq = ++unlockSeq
  const gen = sessionGen()
  const shopAtCall = me.shopId
  const userAtCall = me.userId
  unlockBusy.value = true
  unlockErr.value = ''
  try {
    const ok = await verifyOwnPassword(pwd)
    if (seq !== unlockSeq || !unlockOpen.value || gen !== sessionGen() || me.shopId !== shopAtCall || me.userId !== userAtCall) return
    if (ok !== true) {
      unlockErr.value = '验证未通过，请重试'
      return
    }
    me.ownDevice = true
    if (live.on) {
      ;(v62State as any).role = view.sales ? 'boss' : 'staff'
    }
    closeUnlock()
    uni.showToast({ title: '验证通过，已切为本人权限视图', icon: 'none' })
  } catch (e: any) {
    if (seq !== unlockSeq || !unlockOpen.value || gen !== sessionGen()) return
    unlockErr.value = (e && e.msg) || '密码不对或暂被锁定，请重试'
  } finally {
    if (seq === unlockSeq) unlockBusy.value = false
  }
}

const goPassword = () => uni.navigateTo({ url: '/pages/password/index' })
const logout = () => {
  closeUnlock()
  leaveLive()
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
          <text class="profile-sub">{{ me.shopName }} · {{ view.ownSwitch && !me.ownDevice ? '公用店员视图' : (me.perms.positionName || '还没分岗位') }}</text>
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

    <!-- 平板公用机切回店主视图二次验密弹窗 -->
    <view v-if="unlockOpen" class="mine-pad-mask">
      <view class="mine-pad-bg" @click="closeUnlock()"></view>
      <view class="mine-pad-dialog">
        <view class="mine-pad-title">验证登录密码</view>
        <view class="mine-pad-desc">公用机切回本人管理视图需输入当前账号密码，连错 5 次锁定 15 分钟。</view>
        <input
          v-model="unlockPwd"
          class="mine-pad-input"
          type="text"
          password
          placeholder="请输入登录密码"
          confirm-type="done"
          @confirm="confirmUnlock()"
        />
        <view v-if="unlockErr" class="mine-pad-err">{{ unlockErr }}</view>
        <view class="mine-pad-acts">
          <view class="mine-pad-btn" @click="closeUnlock()">取消</view>
          <view class="mine-pad-btn mine-pad-btn-ok" @click="confirmUnlock()">{{ unlockBusy ? '验证中…' : '确认解锁' }}</view>
        </view>
      </view>
    </view>
  </view>
</template>

<style scoped>
.mine-pad-mask {
  position: fixed;
  top: 0;
  right: 0;
  bottom: 0;
  left: 0;
  z-index: 999;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 20px;
}
.mine-pad-bg {
  position: absolute;
  top: 0;
  right: 0;
  bottom: 0;
  left: 0;
  background: rgba(0, 0, 0, 0.78);
}
.mine-pad-dialog {
  position: relative;
  z-index: 2;
  width: 100%;
  max-width: 340px;
  border-radius: 20px;
  background: #101016;
  border: 0.5px solid rgba(255, 255, 255, 0.12);
  padding: 18px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.mine-pad-title {
  font-size: 15px;
  font-weight: 600;
  color: #F4F6FA;
}
.mine-pad-desc {
  font-size: 11px;
  color: #8E93A4;
  line-height: 1.5;
}
.mine-pad-input {
  height: 40px;
  padding: 0 12px;
  border-radius: 12px;
  background: rgba(255, 255, 255, 0.05);
  border: 0.5px solid rgba(255, 255, 255, 0.12);
  color: #F4F6FA;
  font-size: 13px;
}
.mine-pad-err {
  font-size: 11px;
  color: #E06478;
}
.mine-pad-acts {
  display: flex;
  gap: 10px;
  padding-top: 4px;
}
.mine-pad-btn {
  flex: 1;
  height: 38px;
  line-height: 38px;
  text-align: center;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.08);
  color: #CFD6E6;
  font-size: 12px;
}
.mine-pad-btn-ok {
  background: linear-gradient(135deg, #C4253D, #8C1327);
  color: #FFFFFF;
  font-weight: 500;
}
</style>
