<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { LockOutlined, MobileOutlined, SafetyOutlined, ShopOutlined, UserOutlined } from '@ant-design/icons-vue'
import logoSvg from '@/assets/brand/logo.svg'
import noisePng from '@/assets/brand/noise.png'
import { AUTH_CODES, changePasswordApi, loginApi, unlockBySmsApi, unlockSmsSendApi } from '@/api/auth'
import { BarApiError, errorText } from '@/api/http'
import { useAuthStore } from '@/stores/auth'
import { useTabsStore } from '@/stores/tabs'
import { BRAND } from '@/utils/brand'
import { setTokens } from '@/utils/storage'

defineOptions({ name: 'LoginView' })

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const tabs = useTabsStore()

const step = ref<'login' | 'unlock' | 'password'>('login')
const needShop = ref(false)
const loading = ref(false)
const errMsg = ref('')
const infoMsg = ref('')

const form = reactive({
  username: '',
  password: '',
  shopName: ''
})

const unlockForm = reactive({
  phone: '',
  code: '',
  mockCode: '',
  sending: false,
  countdown: 0
})

const pwdForm = reactive({
  next: '',
  again: ''
})
let tempOldPassword = ''
let timer: ReturnType<typeof setInterval> | undefined

onMounted(() => {
  if (route.query.expired === '1') {
    errMsg.value = '登录状态已失效，请重新登录'
    router.replace({ path: '/login', query: {} })
  }
})

function startCountdown(sec = 60) {
  unlockForm.countdown = sec
  if (timer) clearInterval(timer)
  timer = setInterval(() => {
    if (unlockForm.countdown <= 1) {
      unlockForm.countdown = 0
      if (timer) clearInterval(timer)
    } else {
      unlockForm.countdown -= 1
    }
  }, 1000)
}

async function handleLogin() {
  errMsg.value = ''
  infoMsg.value = ''
  const username = form.username.trim()
  if (!username) return (errMsg.value = '请输入账号')
  if (!form.password) return (errMsg.value = '请输入密码')
  if (needShop.value && !form.shopName.trim()) return (errMsg.value = '请输入店铺名称')

  loading.value = true
  try {
    const resp = await loginApi({
      username,
      password: form.password,
      shopName: needShop.value ? form.shopName.trim() : undefined
    })
    tabs.resetTabs()
    auth.setSession(resp.accessToken, resp.refreshToken, resp.tenantId)
    if (resp.mustChangePassword && !resp.platform) {
      tempOldPassword = form.password
      form.password = ''
      step.value = 'password'
      return
    }
    await auth.loadMe(true)
    await router.replace(auth.defaultRoutePath)
  } catch (e) {
    if (e instanceof BarApiError) {
      if (e.code === AUTH_CODES.ACCOUNT_IN_MULTIPLE_SHOPS) {
        needShop.value = true
        errMsg.value = '该账号存在于多家门店，请补充店铺名称'
        return
      }
      if (e.code === AUTH_CODES.LOGIN_LOCKED) {
        errMsg.value = e.message || '密码连续输错已临时锁号，请通过店主手机号短信秒解'
        step.value = 'unlock'
        return
      }
      if (e.code === AUTH_CODES.WRONG_CREDENTIAL) {
        errMsg.value = '账号或密码不正确'
        return
      }
    }
    errMsg.value = errorText(e, '登录失败')
  } finally {
    loading.value = false
  }
}

async function handleSendUnlockSms() {
  errMsg.value = ''
  infoMsg.value = ''
  const phone = unlockForm.phone.trim()
  if (!/^1\d{10}$/.test(phone)) {
    errMsg.value = '请输入 11 位店主或本人手机号'
    return
  }
  unlockForm.sending = true
  try {
    const r = await unlockSmsSendApi(phone)
    unlockForm.mockCode = r.mockCode || ''
    infoMsg.value = r.mockCode ? `验证码已发送（演示环境测试码：${r.mockCode}）` : '验证码已发送，请查收短信'
    startCountdown(60)
  } catch (e) {
    errMsg.value = errorText(e, '验证码发送失败')
  } finally {
    unlockForm.sending = false
  }
}

async function handleUnlockBySms() {
  errMsg.value = ''
  infoMsg.value = ''
  if (!form.username.trim()) return (errMsg.value = '请先填写要解锁的账号')
  if (!/^1\d{10}$/.test(unlockForm.phone.trim())) return (errMsg.value = '请输入 11 位手机号')
  if (!unlockForm.code.trim()) return (errMsg.value = '请输入短信验证码')
  loading.value = true
  try {
    await unlockBySmsApi({
      username: form.username.trim(),
      phone: unlockForm.phone.trim(),
      code: unlockForm.code.trim()
    })
    infoMsg.value = '账号已解锁，请重新输入密码登录'
    unlockForm.code = ''
    step.value = 'login'
  } catch (e) {
    errMsg.value = errorText(e, '短信解锁失败')
  } finally {
    loading.value = false
  }
}

async function handleFirstPassword() {
  errMsg.value = ''
  if (pwdForm.next.length < 6 || pwdForm.next.length > 16) return (errMsg.value = '新密码长度需为 6 到 16 位')
  if (pwdForm.next !== pwdForm.again) return (errMsg.value = '两次输入的新密码不一致')
  if (pwdForm.next === tempOldPassword) return (errMsg.value = '新密码不能与初始密码相同')
  loading.value = true
  try {
    const res = await changePasswordApi(tempOldPassword, pwdForm.next)
    if (res?.accessToken && res.refreshToken) {
      setTokens(res.accessToken, res.refreshToken)
    }
    tempOldPassword = ''
    await auth.loadMe(true)
    await router.replace(auth.defaultRoutePath)
  } catch (e) {
    errMsg.value = errorText(e, '设置新密码失败')
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <div class="kb-login-page relative flex h-full w-full flex-col items-center justify-center overflow-auto px-6 py-10">
    <div class="kb-login-grain" :style="{ backgroundImage: `url(${noisePng})` }" />

    <div class="relative z-10 w-full max-w-[408px]">
      <!-- 品牌标识：6.3 绯烟红圆点 Logo -->
      <div class="mb-9 flex flex-col items-center">
        <div class="relative h-[86px] w-[160px]">
          <img :src="logoSvg" alt="1Kb" class="block h-full w-full" />
        </div>
        <div class="mt-4 text-[15px] tracking-[0.28em] text-[#DCE2EE]">
          <span v-for="(part, idx) in BRAND.sloganParts" :key="part" :class="{ 'ml-3': idx > 0 }">
            {{ part }}
          </span>
        </div>
        <div class="mt-2 text-[14px] text-[#939EB4]">
          {{ step === 'login' ? '管理总控与商家后台' : step === 'unlock' ? '店主手机号短信秒解' : '首次登录请设置新密码' }}
        </div>
      </div>

      <!-- 主表单区 -->
      <div class="rounded-xl border border-[rgba(216,224,240,0.12)] bg-[#0B0C11]/95 p-7 shadow-2xl">
        <!-- Step 1: 两栏自动识店登录 -->
        <form v-if="step === 'login'" class="space-y-5" @submit.prevent="handleLogin">
          <div>
            <label class="mb-2 block text-[14px] font-medium text-[#B8C1D4]">账号</label>
            <a-input
              v-model:value="form.username"
              size="large"
              placeholder="输入平台或门店账号"
              autocomplete="username"
              allow-clear
            >
              <template #prefix><UserOutlined class="text-[#8E98AD]" /></template>
            </a-input>
          </div>
          <div>
            <label class="mb-2 block text-[14px] font-medium text-[#B8C1D4]">密码</label>
            <a-input-password
              v-model:value="form.password"
              size="large"
              placeholder="输入登录密码"
              autocomplete="current-password"
            >
              <template #prefix><LockOutlined class="text-[#8E98AD]" /></template>
            </a-input-password>
          </div>
          <div v-if="needShop">
            <label class="mb-2 block text-[14px] font-medium text-[#B8C1D4]">店铺名称（同名账号识别）</label>
            <a-input v-model:value="form.shopName" size="large" placeholder="输入所属门店名称" allow-clear>
              <template #prefix><ShopOutlined class="text-[#8E98AD]" /></template>
            </a-input>
          </div>

          <div v-if="errMsg" class="rounded-md border border-[var(--kb-crimson-border)] bg-[var(--kb-crimson-soft)] px-3.5 py-2.5 text-[13.5px] text-[#F2556B]">
            {{ errMsg }}
          </div>
          <div v-if="infoMsg" class="rounded-md border border-[rgba(56,184,124,0.38)] bg-[var(--kb-emerald-soft)] px-3.5 py-2.5 text-[13.5px] text-[#55D195]">
            {{ infoMsg }}
          </div>

          <a-button type="primary" html-type="submit" size="large" block :loading="loading" class="mt-2 !h-12 text-[15px] font-medium">
            登 录
          </a-button>

          <div class="flex items-center justify-between pt-1 text-[13.5px] text-[#939EB4]">
            <span>自动识别平台与门店视角</span>
            <button
              type="button"
              class="cursor-pointer border-0 bg-transparent p-0 text-[13.5px] text-[#DCE2EE] underline-offset-4 hover:text-[#F2556B] hover:underline"
              @click="
                () => {
                  errMsg = ''
                  infoMsg = ''
                  step = 'unlock'
                }
              "
            >
              锁号短信解锁
            </button>
          </div>
        </form>

        <!-- Step 2: 失败锁号短信解锁 -->
        <form v-else-if="step === 'unlock'" class="space-y-5" @submit.prevent="handleUnlockBySms">
          <div>
            <label class="mb-2 block text-[14px] font-medium text-[#B8C1D4]">需解锁账号</label>
            <a-input v-model:value="form.username" size="large" placeholder="输入被锁定的登录账号">
              <template #prefix><UserOutlined class="text-[#8E98AD]" /></template>
            </a-input>
          </div>
          <div>
            <label class="mb-2 block text-[14px] font-medium text-[#B8C1D4]">店主或本人 11 位手机号</label>
            <a-input v-model:value="unlockForm.phone" size="large" maxlength="11" placeholder="请输入 11 位手机号">
              <template #prefix><MobileOutlined class="text-[#8E98AD]" /></template>
            </a-input>
          </div>
          <div>
            <label class="mb-2 block text-[14px] font-medium text-[#B8C1D4]">短信验证码</label>
            <div class="flex gap-2">
              <a-input v-model:value="unlockForm.code" size="large" maxlength="6" placeholder="6 位验证码">
                <template #prefix><SafetyOutlined class="text-[#8E98AD]" /></template>
              </a-input>
              <a-button
                size="large"
                :loading="unlockForm.sending"
                :disabled="unlockForm.countdown > 0"
                @click="handleSendUnlockSms"
              >
                {{ unlockForm.countdown > 0 ? `${unlockForm.countdown}s` : '获取验证码' }}
              </a-button>
            </div>
          </div>

          <div v-if="errMsg" class="rounded-md border border-[var(--kb-crimson-border)] bg-[var(--kb-crimson-soft)] px-3.5 py-2.5 text-[13.5px] text-[#F2556B]">
            {{ errMsg }}
          </div>
          <div v-if="infoMsg" class="rounded-md border border-[rgba(56,184,124,0.38)] bg-[var(--kb-emerald-soft)] px-3.5 py-2.5 text-[13.5px] text-[#55D195]">
            {{ infoMsg }}
          </div>

          <a-button type="primary" html-type="submit" size="large" block :loading="loading" class="!h-12 text-[15px] font-medium">
            验证并立即解锁
          </a-button>
          <div class="text-center">
            <button
              type="button"
              class="cursor-pointer border-0 bg-transparent text-[13.5px] text-[#939EB4] hover:text-[#EDF0F7]"
              @click="
                () => {
                  errMsg = ''
                  infoMsg = ''
                  step = 'login'
                }
              "
            >
              返回账号密码登录
            </button>
          </div>
        </form>

        <!-- Step 3: 首次登录强制设新密码 -->
        <form v-else class="space-y-5" @submit.prevent="handleFirstPassword">
          <div>
            <label class="mb-2 block text-[14px] font-medium text-[#B8C1D4]">设置新密码（6–16 位）</label>
            <a-input-password v-model:value="pwdForm.next" size="large" placeholder="输入新密码" autocomplete="new-password" />
          </div>
          <div>
            <label class="mb-2 block text-[14px] font-medium text-[#B8C1D4]">确认新密码</label>
            <a-input-password v-model:value="pwdForm.again" size="large" placeholder="再次输入新密码" autocomplete="new-password" />
          </div>
          <div v-if="errMsg" class="rounded-md border border-[var(--kb-crimson-border)] bg-[var(--kb-crimson-soft)] px-3.5 py-2.5 text-[13.5px] text-[#F2556B]">
            {{ errMsg }}
          </div>
          <a-button type="primary" html-type="submit" size="large" block :loading="loading" class="!h-12 text-[15px] font-medium">
            确认并进入后台
          </a-button>
        </form>
      </div>

      <div class="mt-6 text-center text-[13px] text-[#707A8E]">
        1Kb 酒吧收银系统 · 账号由平台或门店店主开通
      </div>
    </div>
  </div>
</template>

<style scoped>
.kb-login-page {
  background:
    radial-gradient(58% 42% at 50% 0%, rgba(196, 37, 61, 0.12) 0%, rgba(207, 214, 230, 0.04) 44%, rgba(6, 6, 9, 0) 76%),
    #060609;
}

.kb-login-grain {
  position: absolute;
  inset: 0;
  background-size: 128px 128px;
  opacity: 0.35;
  pointer-events: none;
}
</style>
