<!--
  修改密码。两条路进来：
  一、要先改密码（first=1）：店主或管后台的人刚建的账号、刚给他重设过密码的，登录完先到这里；主页取"我是谁"发现要先改密码，也送到这里。
     标题"设置新密码"，下面一行小字"首次登录"；没有返回，改好进主页。
     最底下一行小字"退出登录"：不改的人能走（比如吧台平板上换个人登录），不然这台设备就停在这一页了。
     刚登录时填的密码记在内存里（pendingPassword），就不用再填原密码；中途关掉应用再打开，内存里没了，要填原密码。
  二、从"我的"进来：标题"修改密码"，原密码、新密码、确认新密码三栏，改好按钮上写一下"已修改"再返回。
  新密码 6 到 16 位，两次要一样，先在页面上查；原密码对不对、跟原来是不是一样，由后端查，报的话照显示。
  两条路改好以后，这个账号以前的登录都作废（别的手机、电脑上的掉线），这台换上后端回的新凭证接着用（api/bar.ts 的 changePassword 换好了）：
  第一条路是因为临时密码别人也知道；第二条路是 2026-12-01 用户定的（小事 2，原来自己想改的不踢别的设备）。
  样式照登录页的胶囊输入框。小程序里页面样式只对本页有效，这里自己写一份（pw- 开头）。
-->
<script setup lang="ts">
import { HOME_URL } from '@/utils/home'
import { computed, reactive, ref } from 'vue'
import { onLoad, onShow, onUnload } from '@dcloudio/uni-app'
import { changePassword, PASSWORD_OLD_WRONG } from '@/api/bar'
import type { ApiError } from '@/utils/request'
import { device, measure } from '@/utils/device'
import { canSkipOldPwd, clearSession, getSession, pendingPassword } from '@/utils/session'

const first = ref(false)
const form = reactive({ old: '', pwd: '', again: '' })
// 正在填哪一栏，那一栏的边会亮起来
const on = ref('')
const loading = ref(false)
const done = ref(false) // 从"我的"进来的改好了，过一下就返回
const error = ref('')
// 首次登录刚填过的密码就当原密码；或刚通过短信/微信手机号核验登录允许免填原密码首设
const needOld = computed(() => !pendingPassword.value && !canSkipOldPwd.value)
let timer: ReturnType<typeof setTimeout> | undefined

onLoad((query) => {
  first.value = query?.first === '1'
})
onShow(() => {
  if (!getSession()) return uni.reLaunch({ url: '/pages/login/index' })
  measure()
})
onUnload(() => {
  if (timer) clearTimeout(timer)
})

const home = () => uni.reLaunch({ url: HOME_URL })
const back = () => uni.navigateBack({ fail: home })

const submit = async () => {
  if (loading.value || done.value) return
  error.value = ''
  const old = needOld.value ? form.old : (pendingPassword.value || '')
  if (needOld.value && !old) return (error.value = '请填原密码')
  if (form.pwd.length < 6 || form.pwd.length > 16) return (error.value = '密码 6 到 16 位')
  if (form.pwd !== form.again) return (error.value = '两次密码不一致')
  loading.value = true
  try {
    await changePassword(old, form.pwd)
    if (first.value) return home()
    done.value = true
    timer = setTimeout(back, 600)
  } catch (e) {
    const err = e as ApiError
    // 记着的原密码对不上了或免旧密首设凭证已过期：把原密码那一栏放出来，让他自己填
    if (err.code === PASSWORD_OLD_WRONG && !needOld.value) {
      pendingPassword.value = ''
      canSkipOldPwd.value = false
    }
    error.value = err.message
  } finally {
    loading.value = false
  }
}
const logout = () => {
  clearSession()
  uni.reLaunch({ url: '/pages/login/index' })
}
</script>

<template>
  <view class="bp pw k62" :class="{ wide: device.pad }">
    <view class="pw-wrap" :style="`padding-top: ${device.top}px`">
      <view class="pw-head">
        <view v-if="!first" class="pw-back tap" @click="back"><image class="pw-back-icon" src="/static/icons/back.svg" /></view>
        <text class="pw-title serif">{{ first ? '设置新密码' : '修改密码' }}</text>
      </view>
      <text v-if="first" class="pw-sub">{{ needOld ? '首次登录 · 请输入初始密码并设置 6~16 位个人新密码（忘密可退出用手机验证码登录重设）' : '首次登录 · 请设置 6~16 位个人新密码' }}</text>

      <view class="pw-form">
        <view v-if="needOld" class="pw-cap" :class="{ 'is-on': on === 'o' }">
          <image class="pw-ico" src="/static/icons/lock.svg" />
          <input v-model="form.old" class="pw-input" type="text" password placeholder="原密码" placeholder-style="color: #6a6e80" confirm-type="next" @focus="on = 'o'" @blur="on = ''" />
        </view>
        <view class="pw-cap" :class="{ 'is-on': on === 'n' }">
          <image class="pw-ico" src="/static/icons/lock.svg" />
          <input v-model="form.pwd" class="pw-input" type="text" password placeholder="新密码" placeholder-style="color: #6a6e80" confirm-type="next" @focus="on = 'n'" @blur="on = ''" />
        </view>
        <view class="pw-cap" :class="{ 'is-on': on === 'a' }">
          <image class="pw-ico" src="/static/icons/lock.svg" />
          <input v-model="form.again" class="pw-input" type="text" password placeholder="确认新密码" placeholder-style="color: #6a6e80" confirm-type="done" @focus="on = 'a'" @blur="on = ''" @confirm="submit" />
        </view>
        <text class="pw-err">{{ error }}</text>
        <view class="btn btn-silver tap pw-go k62-go" :class="{ 'btn-off': loading }" @click="submit">{{ done ? '已修改' : '确认' }}</view>
      </view>
    </view>

    <text v-if="first" class="pw-foot tap" @click="logout">退出登录</text>
  </view>
</template>

<style>
.pw {
  display: flex;
  flex-direction: column;
  padding: 0 16px calc(16px + env(safe-area-inset-bottom));
}
/* 手机上铺满；平板、电脑上居中一列 */
.pw-wrap {
  width: 100%;
  max-width: 400px;
  margin: 0 auto;
}
.pw.wide .pw-wrap {
  margin-top: 10vh;
}
.pw-head {
  min-height: 40px;
  display: flex;
  align-items: center;
  gap: 12px;
}
.pw-back {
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
.pw-back-icon {
  width: 20px;
  height: 20px;
}
.pw-title {
  font-size: 30px;
  line-height: 38px;
  font-weight: 600;
  letter-spacing: 0.04em;
  color: #fff;
}
.pw-sub {
  display: block;
  margin-top: 4px;
  font-size: 13px;
  line-height: 18px;
  color: var(--mute);
}
.pw-form {
  margin-top: 32px;
}
/* 胶囊输入框：照登录页的样子 */
.pw-cap {
  height: 54px;
  margin-bottom: 12px;
  padding: 0 22px;
  border-radius: 27px;
  background: rgba(255, 255, 255, 0.05);
  border: 0.5px solid rgba(255, 255, 255, 0.1);
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.035);
  display: flex;
  align-items: center;
  gap: 12px;
  transition: border-color 0.2s, background-color 0.2s, box-shadow 0.2s;
}
.pw-cap.is-on {
  background: rgba(255, 255, 255, 0.075);
  border-color: rgba(255, 255, 255, 0.5);
  box-shadow: 0 0 0 4px rgba(255, 255, 255, 0.055);
}
.pw-ico {
  width: 20px;
  height: 20px;
  flex: none;
  opacity: 0.8;
}
.pw-input {
  flex: 1;
  min-width: 0;
  height: 52px;
  font-size: 16px;
  color: var(--txt);
}
.pw-err {
  display: block;
  min-height: 18px;
  margin: 2px 22px 12px;
  font-size: 13px;
  line-height: 18px;
  color: var(--red);
}
/* 首次登录时最底下的"退出登录"：很淡的一行小字 */
.pw-foot {
  margin-top: auto;
  align-self: center;
  padding: 13px 24px;
  font-size: 13px;
  line-height: 18px;
  color: var(--mute);
}
</style>
