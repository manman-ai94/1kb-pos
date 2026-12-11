<!--
  登录：只填账号和密码。同一个账号名在不止一家店里有时，才多出一栏店铺名。
  要先改密码的（店主或管后台的人刚建的账号、刚给他重设过密码的），登录完先进改密码页（设置新密码），改好才进主页；
  刚填的密码 login() 记在内存里，改密码页拿它当原密码，不用再填一遍。
  这一页的主角是 1Kb 的标志和它下面那句口号：黑底，顶上一束很淡的光打在标志上，底下是胶囊形的输入框和一整条银色按钮。
  除了标志，别的东西都压得很安静。标志的来历见 界面稿/品牌/gen_logo.py。
  进页面时标志上有一道光从左扫到右，只扫一次（小程序上没有这道光，其余一样）。
-->
<script setup lang="ts">
import { HOME_URL } from '@/utils/home'
import { reactive, ref } from 'vue'
import { onLoad } from '@dcloudio/uni-app'
import { getSession } from '@/utils/session'
import { ACCOUNT_IN_MULTIPLE_SHOPS, BAD_CREDENTIALS, login } from '@/api/bar'
import type { ApiError } from '@/utils/request'
import { BRAND } from '@/utils/brand'

const form = reactive({ username: '', password: '', shopName: '' })
const needShop = ref(false)
const loading = ref(false)
const error = ref('')
// 正在填哪一栏，那一栏的边会亮起来
const on = ref('')

// 小程序一打开先到这一页：已经登着的转去主页（等这一页先画出来再转，转不成就留在这儿重新登录，不会卡成黑屏）
// 上一次出过的错（App.vue 记的）在最底下写一行小字，方便截图给开发看
const lastError = ref('')
// 密码是不是明文显示（点右边的小眼睛切换）
const showPwd = ref(false)
// 上次登录成功的账号名记在这台设备上，下次自动填好（只记账号名，不记密码）
try { form.username = String(uni.getStorageSync('bar:lastUser') || '') } catch (e) {}
// #ifdef MP-WEIXIN
onLoad(() => {
  try { lastError.value = String(uni.getStorageSync('bar:lastError') || '').slice(0, 160) } catch (e) {}
  if (getSession()) setTimeout(() => uni.reLaunch({ url: HOME_URL }), 60)
})
// #endif

const submit = async () => {
  if (loading.value) return
  error.value = ''
  if (!form.username.trim()) return (error.value = '请填账号')
  if (!form.password) return (error.value = '请填密码')
  if (needShop.value && !form.shopName.trim()) return (error.value = '请填店铺名')
  loading.value = true
  try {
    const r = await login(form.username.trim(), form.password, needShop.value ? form.shopName.trim() : undefined)
    try { uni.setStorageSync('bar:lastUser', form.username.trim()) } catch (e) {}
    try { uni.removeStorageSync('bar:lastError') } catch (e) {} // 登录成功了：上一次的错不再挂在登录页底下
    uni.reLaunch({ url: r.mustChangePassword ? '/pages/password/index?first=1' : HOME_URL })
  } catch (e) {
    const err = e as ApiError
    if (err.code === ACCOUNT_IN_MULTIPLE_SHOPS) needShop.value = true
    error.value = err.code === BAD_CREDENTIALS ? '账号或密码不正确' : err.message
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <view class="bp lg k62">
    <view class="lg-grain"></view>

    <view class="lg-top">
      <view class="lg-logo">
        <image class="lg-logo-img" src="/static/brand/logo.svg" />
        <!-- #ifndef MP -->
        <view class="lg-sheen"></view>
        <!-- #endif -->
      </view>
      <view class="lg-slogan">
        <text v-for="p in BRAND.sloganParts" :key="p" class="lg-slogan-part">{{ p }}</text>
      </view>
    </view>

    <view class="lg-form">
      <view class="lg-cap" :class="{ 'is-on': on === 'u' }">
        <image class="lg-ico" src="/static/icons/user.svg" />
        <input v-model="form.username" class="lg-input" type="text" placeholder="账号" placeholder-style="color: #6a6e80" confirm-type="next" @focus="on = 'u'" @blur="on = ''" />
      </view>
      <view class="lg-cap" :class="{ 'is-on': on === 'p' }">
        <image class="lg-ico" src="/static/icons/lock.svg" />
        <input v-model="form.password" class="lg-input" type="text" :password="!showPwd" placeholder="密码" placeholder-style="color: #6a6e80" confirm-type="done" @focus="on = 'p'" @blur="on = ''" @confirm="submit" />
        <image class="lg-ico lg-eye" :src="showPwd ? '/static/icons/eye.svg' : '/static/icons/eye-off.svg'" data-qa="login-eye" @click="showPwd = !showPwd" />
      </view>
      <view v-if="needShop" class="lg-cap" :class="{ 'is-on': on === 's' }">
        <image class="lg-ico" src="/static/icons/shop.svg" />
        <input v-model="form.shopName" class="lg-input" type="text" placeholder="店铺名" placeholder-style="color: #6a6e80" confirm-type="done" @focus="on = 's'" @blur="on = ''" @confirm="submit" />
      </view>
      <text class="lg-err">{{ error }}</text>
      <view class="btn btn-silver tap lg-go k62-go" :class="{ 'btn-off': loading }" @click="submit">登录</view>
    </view>

    <text class="lg-foot">账号由店主开通</text>
    <view v-if="lastError" style="position:fixed;left:16px;right:16px;bottom:10px;font-size:10px;line-height:1.4;color:#6a6e80;word-break:break-all;">上次出错：{{ lastError }}</view>
  </view>
</template>

<style>
.lg {
  position: relative;
  display: flex;
  flex-direction: column;
  align-items: center;
  padding: 0 28px calc(28px + env(safe-area-inset-bottom));
  /* 顶上一束很淡的光，照在标志那一带，越往下越暗 */
  background:
    radial-gradient(82% 44% at 50% 0%, rgba(255, 255, 255, 0.115) 0%, rgba(255, 255, 255, 0.04) 44%, rgba(255, 255, 255, 0) 74%),
    #060609;
}
/* 一层很淡的颗粒，让大片的黑有点材质，不是一块死黑 */
.lg-grain {
  position: absolute;
  left: 0;
  top: 0;
  right: 0;
  bottom: 0;
  background-image: url('@/static/brand/noise.png');
  background-size: 128px 128px;
  opacity: 0.42;
  pointer-events: none;
}
.lg-top,
.lg-form,
.lg-foot {
  position: relative;
}
.lg-top {
  margin-top: 19vh;
  display: flex;
  flex-direction: column;
  align-items: center;
}
/* 标志的长宽比是 216.3 : 116.4 */
.lg-logo {
  position: relative;
  width: 156px;
  height: 84px;
}
.lg-logo-img {
  display: block;
  width: 100%;
  height: 100%;
}
/* 口号：细体，字拉开一点。几段之间空一小格，不用标点 */
.lg-slogan {
  margin-top: 22px;
  display: flex;
  justify-content: center;
  /* 字距是加在每个字后面的，最后一个字后面也有，往右补回来才居中 */
  padding-left: 0.3em;
  font-size: 15px;
  line-height: 22px;
  font-weight: 300;
  letter-spacing: 0.3em;
  color: #c9c9d0;
}
.lg-slogan-part + .lg-slogan-part {
  margin-left: 0.55em;
}
.lg-form {
  width: 100%;
  max-width: 360px;
  margin-top: 8vh;
}
.lg-cap {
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
.lg-cap.is-on {
  background: rgba(255, 255, 255, 0.075);
  border-color: rgba(255, 255, 255, 0.5);
  box-shadow: 0 0 0 4px rgba(255, 255, 255, 0.055);
}
.lg-ico {
  width: 20px;
  height: 20px;
  flex: none;
  opacity: 0.8;
}
.lg-eye {
  padding: 8px;
  margin-right: -8px;
  box-sizing: content-box;
}
.lg-input {
  flex: 1;
  min-width: 0;
  height: 52px;
  font-size: 16px;
  color: var(--txt);
}
.lg-err {
  display: block;
  min-height: 18px;
  margin: 2px 22px 12px;
  font-size: 13px;
  line-height: 18px;
  color: var(--red);
}
.lg-go {
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.9), 0 10px 28px rgba(0, 0, 0, 0.5), 0 0 34px rgba(255, 255, 255, 0.07);
}
.lg-foot {
  margin-top: auto;
  padding-top: 24px;
  font-size: 12px;
  line-height: 18px;
  color: #5f5f66;
}
/* #ifndef MP */
/* 一道光扫过标志：这一层只在标志的笔画里看得见 */
.lg-sheen {
  position: absolute;
  left: 0;
  top: 0;
  right: 0;
  bottom: 0;
  -webkit-mask: url('@/static/brand/logo.svg') center / 100% 100% no-repeat;
  mask: url('@/static/brand/logo.svg') center / 100% 100% no-repeat;
  background: linear-gradient(104deg, rgba(255, 255, 255, 0) 43%, rgba(255, 255, 255, 0.95) 50%, rgba(255, 255, 255, 0) 57%) no-repeat;
  background-size: 300% 100%;
  background-position: 130% 0;
  animation: lg-sheen 1.5s 0.55s cubic-bezier(0.4, 0, 0.2, 1) both;
}
@keyframes lg-sheen {
  from {
    background-position: 130% 0;
  }
  to {
    background-position: -30% 0;
  }
}
/* #endif */
/* 平板横屏、电脑：标志放大一号 */
@media (min-width: 900px) {
  .lg-top {
    margin-top: 17vh;
  }
  .lg-logo {
    width: 193px;
    height: 104px;
  }
  .lg-slogan {
    margin-top: 26px;
    font-size: 16px;
  }
  .lg-form {
    margin-top: 7vh;
  }
}
@media (prefers-reduced-motion: reduce) {
  .lg-sheen {
    display: none;
  }
}
</style>
