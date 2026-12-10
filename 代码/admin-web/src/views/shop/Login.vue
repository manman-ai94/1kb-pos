<!--
  登录页：只填账号和密码。系统自己认出是哪家店；同一个账号名在不止一家店里有时，才多出一栏店铺名。
  跟商家端的登录是同一种版式：这一页的主角是 1Kb 的标志，黑底，顶上一束很淡的光打在标志上，
  底下是胶囊形的输入框和一整条银色按钮。进页面时标志上有一道光从左扫到右，只扫一次。
  标志的来历见 界面稿/品牌/gen_logo.py。
  要先改密码的（店主或店长给他建了账号、重设了密码），登录成功后不跳走，这一页当场换成"设置新密码"：
  原密码就是刚填的那个，只留在这一页的内存里，不用再填一遍；改好了才进店铺后台。
  改好以后这个账号以前的登录都作废了（临时密码别人也知道），changePassword 已经换上后端回的新凭证。
  这一页自己的类名：设置新密码时新加的两个带 lg- 前缀（lg-slogan-title、lg-foot-link），免得撞上底座的全局样式。
  这时候刷新了、关掉再开的，由门禁（guard.ts）送到 /shop/password，那一页要三栏都填。
  在店铺后台里登录失效了（被停用、被重设密码、续期凭证过期……）不弹底座的"重新登录"框，直接送回这一页（/login?expired=1），
  红字写"登录已失效"（收尾时加，见 config/axios/service.ts 的 handleAuthorized）。
-->
<script setup lang="ts">
import './shop.scss'
import { nextTick, onMounted, reactive, ref } from 'vue'
import * as authUtil from '@/utils/auth'
import { useUserStoreWithOut } from '@/store/modules/user'
import { changePassword, errorText, type LoginResp } from '@/api/bar'
import { KIND_KEY, logoutShop } from './guard'
import { BRAND } from './brand'

defineOptions({ name: 'ShopLogin' })

const form = reactive({ username: '', password: '', shopName: '' })
const needShop = ref(false)
const loading = ref(false)
const error = ref('')
/** 后端约定的错误码：同一个账号名在不止一家店里有 */
const ACCOUNT_IN_MULTIPLE_SHOPS = 1100010000

/** login 登录；password 刚登录、要先设置新密码 */
const step = ref<'login' | 'password'>('login')
const pwd = reactive({ next: '', again: '' })
const nextInput = ref<HTMLInputElement>()
/** 刚登录用的密码，设置新密码时当原密码。只放在这一页的内存里，改好就清掉 */
let loginPassword = ''

onMounted(() => {
  if (!document.getElementById('shop-font')) {
    const link = document.createElement('link')
    link.id = 'shop-font'
    link.rel = 'stylesheet'
    link.href = 'https://fonts.googleapis.com/css2?family=Noto+Serif+SC:wght@400;500;600;700&display=swap'
    document.head.appendChild(link)
  }
  document.title = `${BRAND.name} · ${BRAND.slogan}`
  // 登录失效被送回来的（config/axios/service.ts 的 handleAuthorized，收尾时加）：写一行"登录已失效"，地址栏去掉这个记号
  if (new URLSearchParams(window.location.search).get('expired') === '1') {
    error.value = '登录已失效'
    window.history.replaceState(window.history.state, '', window.location.pathname)
  }
})

const submit = async () => {
  error.value = ''
  if (!form.username.trim()) return (error.value = '请填账号')
  if (!form.password) return (error.value = '请填密码')
  if (needShop.value && !form.shopName.trim()) return (error.value = '请填店铺名')
  loading.value = true
  try {
    // 这里不用模板的请求工具：登录出错要显示在这一页上，不弹模板的提示框
    const res = await fetch(`${import.meta.env.VITE_BASE_URL}${import.meta.env.VITE_API_URL}/bar/auth/login`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ username: form.username.trim(), password: form.password, shopName: needShop.value ? form.shopName.trim() : undefined })
    })
    const json = await res.json()
    if (json.code === ACCOUNT_IN_MULTIPLE_SHOPS) {
      needShop.value = true
      return (error.value = '这个账号在不止一家店里有，请再填上店铺名')
    }
    // 1002000000 是底座的"账号密码不正确"，换成更顺口的说法
    if (json.code !== 0) return (error.value = json.code === 1002000000 ? '账号或密码不正确' : json.msg || '登录失败')
    const data: LoginResp = json.data
    // 先清掉上一个人留下的登录信息，再存这一次的（存凭证只用到 accessToken、refreshToken 两样）
    useUserStoreWithOut().clearSession()
    authUtil.setTenantId(data.tenantId)
    authUtil.setToken(json.data)
    localStorage.setItem(KIND_KEY, data.platform ? 'platform' : 'shop')
    // 平台账号暂时还进底座的页面，等平台后台做好再换
    if (data.platform) return (window.location.href = '/')
    if (data.mustChangePassword) {
      loginPassword = form.password
      form.password = ''
      step.value = 'password'
      await nextTick()
      nextInput.value?.focus()
      return
    }
    // 店铺账号进店铺后台，落到哪一页由门禁按他的权限定
    window.location.href = '/shop'
  } catch {
    error.value = '连不上服务器'
  } finally {
    loading.value = false
  }
}

// 刚登录、要先设置新密码：用刚存下的登录凭证去改
const submitPassword = async () => {
  error.value = ''
  if (pwd.next.length < 6 || pwd.next.length > 16) return (error.value = '密码 6 到 16 位')
  if (pwd.next !== pwd.again) return (error.value = '两次密码不一致')
  if (pwd.next === loginPassword) return (error.value = '新密码不能跟原来的一样')
  loading.value = true
  try {
    await changePassword(loginPassword, pwd.next)
  } catch (e) {
    error.value = errorText(e, '修改失败')
    loading.value = false
    return
  }
  loginPassword = ''
  window.location.href = '/shop'
}
</script>

<template>
  <div class="shop login">
    <div class="grain"></div>
    <div class="top">
      <div class="logo">
        <img src="/brand/logo.svg" alt="1Kb" />
        <div class="sheen"></div>
      </div>
      <div v-if="step === 'login'" class="slogan"><span v-for="p in BRAND.sloganParts" :key="p">{{ p }}</span></div>
      <div v-else class="slogan lg-slogan-title">设置新密码</div>
    </div>
    <form v-if="step === 'login'" class="box" @submit.prevent="submit">
      <label class="cap">
        <img src="/shop-icons/user.svg" alt="" />
        <input v-model="form.username" aria-label="账号" placeholder="账号" autocomplete="username" autocapitalize="off" spellcheck="false" autofocus />
      </label>
      <label class="cap">
        <img src="/shop-icons/lock.svg" alt="" />
        <input v-model="form.password" aria-label="密码" placeholder="密码" type="password" autocomplete="current-password" />
      </label>
      <label v-if="needShop" class="cap">
        <img src="/shop-icons/shop.svg" alt="" />
        <input v-model="form.shopName" aria-label="店铺名" placeholder="店铺名" />
      </label>
      <div class="err" role="alert">{{ error }}</div>
      <button type="submit" class="btn btn-silver btn-block tap go" :disabled="loading">登录</button>
    </form>
    <form v-else class="box" @submit.prevent="submitPassword">
      <label class="cap">
        <img src="/shop-icons/lock.svg" alt="" />
        <input ref="nextInput" v-model="pwd.next" aria-label="新密码" placeholder="新密码" type="password" autocomplete="new-password" />
      </label>
      <label class="cap">
        <img src="/shop-icons/lock.svg" alt="" />
        <input v-model="pwd.again" aria-label="确认新密码" placeholder="确认新密码" type="password" autocomplete="new-password" />
      </label>
      <div class="err" role="alert">{{ error }}</div>
      <button type="submit" class="btn btn-silver btn-block tap go" :disabled="loading">确认</button>
    </form>
    <div v-if="step === 'login'" class="foot">账号由店主开通</div>
    <a v-else class="foot lg-foot-link tap" @click="logoutShop">退出登录</a>
  </div>
</template>

<style lang="scss" scoped>
.login {
  // 最外层的 .shop 已经是铺满整屏的固定层，这里不要再改 position，否则铺不满
  display: flex;
  flex-direction: column;
  align-items: center;
  padding: 0 28px 28px;
  // 顶上一束很淡的光，照在标志那一带，越往下越暗
  background:
    radial-gradient(60% 46% at 50% 0%, rgba(255, 255, 255, 0.115) 0%, rgba(255, 255, 255, 0.04) 44%, rgba(255, 255, 255, 0) 74%),
    #09090a;
}
// 一层很淡的颗粒，让大片的黑有点材质，不是一块死黑
.grain {
  position: absolute;
  inset: 0;
  background-image: url('/brand/noise.png');
  background-size: 128px 128px;
  opacity: 0.42;
  pointer-events: none;
}
.top,
.box,
.foot {
  position: relative;
}
.top {
  margin-top: 17vh;
  display: flex;
  flex-direction: column;
  align-items: center;
}
// 标志的长宽比是 216.3 : 116.4
.logo {
  position: relative;
  width: 193px;
  height: 104px;
  img {
    display: block;
    width: 100%;
    height: 100%;
  }
}
// 一道光扫过标志：这一层只在标志的笔画里看得见
.sheen {
  position: absolute;
  inset: 0;
  -webkit-mask: url('/brand/logo.svg') center / 100% 100% no-repeat;
  mask: url('/brand/logo.svg') center / 100% 100% no-repeat;
  background: linear-gradient(104deg, rgba(255, 255, 255, 0) 43%, rgba(255, 255, 255, 0.95) 50%, rgba(255, 255, 255, 0) 57%) no-repeat;
  background-size: 300% 100%;
  background-position: 130% 0;
  animation: sheen 1.5s 0.55s cubic-bezier(0.4, 0, 0.2, 1) both;
}
@keyframes sheen {
  from {
    background-position: 130% 0;
  }
  to {
    background-position: -30% 0;
  }
}
@media (prefers-reduced-motion: reduce) {
  .sheen {
    display: none;
  }
}
// 口号：细体，字拉开一点。几段之间空一小格，不用标点
.slogan {
  margin-top: 26px;
  padding-left: 0.3em; // 字距加在每个字后面，往右补回来才居中
  font-size: 16px;
  line-height: 22px;
  font-weight: 300;
  letter-spacing: 0.3em;
  color: #c9c9d0;
  white-space: nowrap;
  span + span {
    margin-left: 0.55em;
  }
}
// 设置新密码时，口号的位置换成标题：同样的细体、拉开的字，亮一点（/shop/password 那一页也是这个样子）
.lg-slogan-title {
  font-size: 17px;
  color: var(--txt);
}
.box {
  width: 100%;
  max-width: 360px;
  margin-top: 7vh;
}
.cap {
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
  cursor: text;
  transition:
    border-color 0.2s,
    background-color 0.2s,
    box-shadow 0.2s;
  &:focus-within {
    background: rgba(255, 255, 255, 0.075);
    border-color: rgba(255, 255, 255, 0.5);
    box-shadow: 0 0 0 4px rgba(255, 255, 255, 0.055);
  }
  img {
    width: 20px;
    height: 20px;
    flex: none;
    opacity: 0.8;
  }
  input {
    flex: 1;
    min-width: 0;
    height: 52px;
    border: 0;
    outline: none;
    background: transparent;
    font-size: 16px;
    font-family: inherit;
    color: var(--txt);
    &::placeholder {
      color: #6f6f76;
    }
    // 浏览器自动填上账号密码时，别把底色换成它自己的浅色
    &:-webkit-autofill {
      -webkit-text-fill-color: var(--txt);
      transition: background-color 9999s ease-out;
    }
  }
}
.err {
  min-height: 18px;
  margin: 2px 22px 12px;
  font-size: 13px;
  line-height: 18px;
}
.go {
  height: 56px;
  border-radius: 28px;
  font-size: 17px;
  box-shadow:
    inset 0 1px 0 rgba(255, 255, 255, 0.9),
    0 10px 28px rgba(0, 0, 0, 0.5),
    0 0 34px rgba(255, 255, 255, 0.07);
}
.foot {
  margin-top: auto;
  padding-top: 24px;
  font-size: 12px;
  line-height: 18px;
  color: #5f5f66;
}
// 设置新密码时，最下面换成一行小字按钮"退出登录"：亮一点，点的范围留够 44 高，离底还是 28
.lg-foot-link {
  margin-bottom: -13px;
  padding: 13px 16px;
  font-size: 13px;
  color: var(--mute);
}
</style>
