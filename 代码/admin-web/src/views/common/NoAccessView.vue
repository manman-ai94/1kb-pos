<script setup lang="ts">
import { useRouter } from 'vue-router'
import { useAuthStore } from '@/stores/auth'

defineOptions({ name: 'NoAccessView' })

const router = useRouter()
const auth = useAuthStore()

async function handleLogout() {
  await auth.logout()
  await router.replace('/login')
}
</script>

<template>
  <div class="flex h-full w-full flex-col items-center justify-center bg-[var(--kb-bg)] p-6 text-center">
    <div class="kb-panel max-w-md p-8">
      <div class="kb-display-num text-[42px] font-medium text-[var(--kb-crimson-text)]">403</div>
      <div class="mt-3 text-[18px] font-semibold text-[var(--kb-text)]">当前岗位暂无后台管理权限</div>
      <div class="mt-2.5 text-[14px] leading-relaxed text-[var(--kb-muted)]">
        管理后台仅向门店店主或拥有「后台管理 / 看账 / 看营业数」权限的岗位开放。普通收银员请使用微信商家端小程序。
      </div>
      <a-button type="primary" class="mt-6 !h-[42px] !px-6" @click="handleLogout">切换账号登录</a-button>
    </div>
  </div>
</template>
