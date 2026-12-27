<script setup lang="ts">
import { reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { message } from 'ant-design-vue'
import { changePasswordApi } from '@/api/auth'
import { errorText } from '@/api/http'
import { useAuthStore } from '@/stores/auth'
import { setTokens } from '@/utils/storage'

defineOptions({ name: 'ChangePasswordView' })

const router = useRouter()
const auth = useAuthStore()
const loading = ref(false)
const err = ref('')
const form = reactive({ oldPwd: '', nextPwd: '', againPwd: '' })

async function submit() {
  err.value = ''
  if (!form.oldPwd) return (err.value = '请填写当前原密码')
  if (form.nextPwd.length < 6 || form.nextPwd.length > 16) return (err.value = '新密码需 6 到 16 位')
  if (form.nextPwd !== form.againPwd) return (err.value = '两次输入的新密码不一致')
  loading.value = true
  try {
    const res = await changePasswordApi(form.oldPwd, form.nextPwd)
    if (res?.accessToken && res.refreshToken) {
      setTokens(res.accessToken, res.refreshToken)
    }
    await auth.loadMe(true)
    message.success('密码修改成功，旧设备登录凭证已全部作废')
    await router.replace(auth.defaultRoutePath)
  } catch (e) {
    err.value = errorText(e, '修改密码失败')
  } finally {
    loading.value = false
  }
}
async function onLogout() {
  await auth.logout()
  await router.replace('/login')
}
</script>

<template>
  <div class="flex h-full w-full items-center justify-center bg-[var(--kb-bg)] p-6">
    <div class="kb-panel w-full max-w-[420px] p-7">
      <h1 class="mb-5 text-[20px] font-semibold text-[var(--kb-text)]">修改登录密码</h1>
      <form class="space-y-4" @submit.prevent="submit">
        <div>
          <label class="kb-field-label">原密码</label>
          <a-input-password v-model:value="form.oldPwd" autocomplete="current-password" />
        </div>
        <div>
          <label class="kb-field-label">新密码（6–16 位）</label>
          <a-input-password v-model:value="form.nextPwd" autocomplete="new-password" />
        </div>
        <div>
          <label class="kb-field-label">确认新密码</label>
          <a-input-password v-model:value="form.againPwd" autocomplete="new-password" />
        </div>
        <div v-if="err" class="text-[13.5px] text-[var(--kb-crimson-text)]">{{ err }}</div>
        <div class="flex gap-2.5 pt-2">
          <a-button v-if="!auth.me?.mustChangePassword" class="!h-[42px]" @click="router.back()">返回</a-button>
          <a-button v-else class="!h-[42px]" @click="onLogout">退出登录</a-button>
          <a-button type="primary" html-type="submit" :loading="loading" class="!h-[42px] flex-1">保存新密码</a-button>
        </div>
      </form>
    </div>
  </div>
</template>
