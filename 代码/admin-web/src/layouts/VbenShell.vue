<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import {
  AuditOutlined,
  BarChartOutlined,
  BgColorsOutlined,
  CloseOutlined,
  CreditCardOutlined,
  CrownOutlined,
  DatabaseOutlined,
  EyeOutlined,
  FileExcelOutlined,
  KeyOutlined,
  LogoutOutlined,
  MenuFoldOutlined,
  MenuUnfoldOutlined,
  RobotOutlined,
  RollbackOutlined,
  SafetyCertificateOutlined,
  ShopOutlined,
  ShoppingOutlined,
  TeamOutlined,
  UserSwitchOutlined
} from '@ant-design/icons-vue'
import { message } from 'ant-design-vue'
import logoSmall from '@/assets/brand/logo-small.svg'
import { useAuthStore, type MenuItemDef } from '@/stores/auth'
import { useTabsStore } from '@/stores/tabs'
import { useThemeStore } from '@/stores/theme'
import { BRAND } from '@/utils/brand'
import request from '@/api/http'
import AiCopilotDrawer from '@/components/AiCopilotDrawer.vue'

defineOptions({ name: 'VbenShell' })

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const tabs = useTabsStore()
const themeStore = useThemeStore()

interface PatrolOption {
  tenantId: number
  shopName: string
  frozen?: boolean
}

const patrolOptions = ref<PatrolOption[]>([])
const loadingPatrol = ref(false)
const patrolPickerVal = ref<number | undefined>(undefined)

const ICON_MAP: Record<string, unknown> = {
  shop: ShopOutlined,
  audit: AuditOutlined,
  pay: CreditCardOutlined,
  sub: CrownOutlined,
  agent: UserSwitchOutlined,
  shield: SafetyCertificateOutlined,
  finance: BarChartOutlined,
  excel: FileExcelOutlined,
  catalog: ShoppingOutlined,
  stock: DatabaseOutlined,
  member: TeamOutlined,
  staff: AuditOutlined
}

const currentMenus = computed<MenuItemDef[]>(() => auth.visibleMenus)
const showAiToggle = computed(() => auth.activePerspective === 'shop')

const roleTag = computed(() => {
  if (auth.isPatrolling) return '平台 · 只读巡检'
  if (auth.isPlatformUser) return '平台超级管理员'
  if (auth.me?.owner) return '门店店主'
  return auth.me?.perms?.positionName || '门店管理'
})

async function loadPatrolShops() {
  if (!auth.isPlatformUser || auth.isPatrolling) return
  loadingPatrol.value = true
  try {
    const res = await request.get<{ list: PatrolOption[] }>(
      '/bar/platform/shops',
      { pageNo: 1, pageSize: 100 },
      { silent: true, skipVisitTenant: true }
    )
    patrolOptions.value = (res?.list || []).map((s) => ({
      tenantId: s.tenantId,
      shopName: s.shopName,
      frozen: s.frozen
    }))
  } catch {
    // 平台门店列表尚未初始化时静默兜底
    patrolOptions.value = []
  } finally {
    loadingPatrol.value = false
  }
}

watch(
  () => [auth.isPlatformUser, auth.isPatrolling],
  ([isPlat, patrolling]) => {
    if (isPlat && !patrolling) {
      patrolPickerVal.value = undefined
      loadPatrolShops()
    }
  },
  { immediate: true }
)

async function onSelectPatrol(val: unknown) {
  const tid = Number(val)
  if (!tid || tid <= 1) return
  const found = patrolOptions.value.find((s) => s.tenantId === tid)
  const name = found?.shopName || `门店 #${tid}`
  try {
    await auth.enterPatrol(tid, name)
    tabs.resetTabs()
    await router.replace('/shop/finance')
    message.info(`已切入「${name}」只读巡检视角`)
  } catch {
    await auth.exitPatrol()
    patrolPickerVal.value = undefined
    message.error('切入门店失败，请刷新门店列表重试')
  }
}

async function onExitPatrol() {
  try {
    await auth.exitPatrol()
    patrolPickerVal.value = undefined
    tabs.resetTabs()
    themeStore.setAiDrawer(false)
    await router.replace('/platform/shops')
    message.success('已退回平台超管总控台')
  } catch {
    message.error('退回平台总控失败')
  }
}

function goMenu(path: string) {
  if (route.path !== path) {
    router.push(path)
  }
  if (typeof window !== 'undefined' && window.innerWidth < 768 && !themeStore.sidebarCollapsed) {
    themeStore.toggleSidebar()
  }
}

function onCloseTab(path: string) {
  const next = tabs.closeTab(path)
  if (route.path === path) {
    router.push(next || auth.defaultRoutePath)
  }
}

async function onLogout() {
  tabs.resetTabs()
  await auth.logout()
  await router.replace('/login')
}

onMounted(() => {
  if (typeof window !== 'undefined' && window.innerWidth < 768 && !themeStore.sidebarCollapsed) {
    themeStore.toggleSidebar()
  }
  if (auth.isPlatformUser && !auth.isPatrolling) {
    loadPatrolShops()
  }
})
</script>

<template>
  <div class="flex h-full w-full flex-col overflow-hidden bg-[var(--kb-bg)] text-[var(--kb-text)]">
    <!-- 平台只读巡检常驻绯烟红横幅（受 1_100_007_031 / 1_100_007_026 写保护） -->
    <div
      v-if="auth.isPatrolling"
      class="kb-no-print flex h-10 flex-none items-center justify-between border-b border-[var(--kb-crimson-border)] bg-[var(--kb-crimson)] px-4 text-[13px] font-medium text-white"
    >
      <div class="flex items-center gap-2">
        <EyeOutlined />
        <span>
          当前正以平台只读身份巡检门店「{{ auth.me?.shopName || auth.visitShopName }}」（租户 #{{ auth.visitTenantId }} · 受 1_100_007_031 写保护）
        </span>
      </div>
      <button
        type="button"
        class="inline-flex cursor-pointer items-center gap-1.5 rounded border border-white/40 bg-black/20 px-3 py-1 text-xs font-medium text-white transition hover:bg-black/35"
        @click="onExitPatrol"
      >
        <RollbackOutlined />
        <span>一键退回平台总控</span>
      </button>
    </div>

    <!-- 门店被平台软冻结提示横幅（拦截业务写操作，放行只读查账与导出） -->
    <div
      v-if="!auth.isPatrolling && auth.me?.frozen"
      class="kb-no-print flex h-9 flex-none items-center justify-between border-b border-[var(--kb-crimson-border)] bg-[var(--kb-crimson-soft)] px-4 text-[12px] text-[var(--kb-crimson)]"
    >
      <span>
        当前门店已被平台软冻结（{{ auth.me.frozenReason || '风控或账期冻结' }}），业务写入受限，仅支持只读查账与 Excel 对账导出。
      </span>
      <span class="kb-badge is-crimson">1_100_057_001 写保护</span>
    </div>

    <div class="relative flex min-h-0 flex-1 overflow-hidden">
      <!-- 手机端展开导航时的点击关闭遮罩 -->
      <div
        v-if="!themeStore.sidebarCollapsed"
        class="fixed inset-0 z-30 bg-black/55 md:hidden"
        @click="themeStore.toggleSidebar"
      />
      <!-- 左侧导航栏 -->
      <aside
        class="kb-no-print flex flex-none flex-col border-r border-[var(--kb-border)] bg-[var(--kb-surface)] transition-all duration-200"
        :class="themeStore.sidebarCollapsed ? 'w-[56px] sm:w-[68px]' : 'fixed inset-y-0 left-0 z-40 w-[228px] shadow-2xl md:static md:shadow-none'"
      >
        <!-- 品牌区 -->
        <div class="flex h-14 items-center gap-2.5 border-b border-[var(--kb-border)] px-4">
          <img :src="logoSmall" alt="1Kb" class="h-6 w-auto flex-none" />
          <div v-if="!themeStore.sidebarCollapsed" class="min-w-0 flex-1">
            <div class="truncate text-[13px] font-semibold text-[var(--kb-text)]">
              {{ auth.activePerspective === 'platform' ? BRAND.platformTitle : auth.me?.shopName || BRAND.shopTitle }}
            </div>
            <div class="truncate text-[11px] text-[var(--kb-muted)]">
              {{ auth.activePerspective === 'platform' ? 'Platform Control' : '商家经营与导表' }}
            </div>
          </div>
        </div>

        <!-- 动态角色菜单 -->
        <nav class="flex-1 space-y-1 overflow-y-auto px-2.5 py-3">
          <button
            v-for="item in currentMenus"
            :key="item.path"
            type="button"
            class="flex w-full cursor-pointer items-center gap-2.5 rounded-md border px-3 py-2.5 text-left text-[13px] transition"
            :class="
              route.path === item.path
                ? 'border-[var(--kb-crimson-border)] bg-[var(--kb-crimson-soft)] font-medium text-[var(--kb-text)]'
                : 'border-transparent bg-transparent text-[var(--kb-text-2)] hover:bg-[var(--kb-hover)]'
            "
            @click="goMenu(item.path)"
          >
            <component
              :is="ICON_MAP[item.icon] || ShopOutlined"
              class="text-[15px]"
              :class="route.path === item.path ? 'text-[var(--kb-crimson)]' : 'text-[var(--kb-muted)]'"
            />
            <span v-if="!themeStore.sidebarCollapsed" class="truncate">{{ item.title }}</span>
          </button>
        </nav>

        <!-- 左下角操作人名片 -->
        <div class="border-t border-[var(--kb-border)] p-3">
          <div class="flex items-center gap-2.5">
            <div
              class="flex h-8 w-8 flex-none items-center justify-center rounded-full border border-[var(--kb-border-strong)] bg-[var(--kb-elevated)] text-xs font-semibold text-[var(--kb-text)]"
            >
              {{ (auth.me?.nickname || 'U').slice(0, 1) }}
            </div>
            <div v-if="!themeStore.sidebarCollapsed" class="min-w-0 flex-1">
              <div class="truncate text-[13px] font-medium text-[var(--kb-text)]">{{ auth.me?.nickname || '管理员' }}</div>
              <div class="truncate text-[11px] text-[var(--kb-muted)]">{{ roleTag }}</div>
            </div>
          </div>
          <div v-if="!themeStore.sidebarCollapsed" class="mt-2.5 flex items-center justify-between gap-2 text-xs">
            <button
              v-if="!auth.isReadOnly && !auth.isPlatformUser"
              type="button"
              class="inline-flex cursor-pointer items-center gap-1 border-0 bg-transparent p-0 text-[var(--kb-muted)] hover:text-[var(--kb-text)]"
              @click="router.push('/change-password')"
            >
              <KeyOutlined />
              <span>改密码</span>
            </button>
            <span v-else class="text-[11px] text-[var(--kb-muted)]">{{ BRAND.slogan }}</span>
            <button
              type="button"
              class="inline-flex cursor-pointer items-center gap-1 border-0 bg-transparent p-0 text-[var(--kb-muted)] hover:text-[var(--kb-crimson)]"
              @click="onLogout"
            >
              <LogoutOutlined />
              <span>退出</span>
            </button>
          </div>
        </div>
      </aside>

      <!-- 右侧主工作区 + 可折叠 AI 副驾 -->
      <div class="flex min-w-0 flex-1 flex-col overflow-hidden">
        <!-- 顶栏 -->
        <header
          class="kb-no-print flex h-14 flex-none items-center justify-between gap-3 border-b border-[var(--kb-border)] bg-[var(--kb-surface)] px-4"
        >
          <div class="flex min-w-0 items-center gap-3">
            <a-button type="text" size="small" @click="themeStore.toggleSidebar">
              <template #icon>
                <MenuUnfoldOutlined v-if="themeStore.sidebarCollapsed" />
                <MenuFoldOutlined v-else />
              </template>
            </a-button>
            <div class="truncate text-sm font-medium text-[var(--kb-text)]">
              {{ route.meta.title || '工作台' }}
            </div>
            <span v-if="auth.me?.bizDate && auth.activePerspective === 'shop'" class="kb-badge kb-num text-[11px]">
              营业日 {{ auth.me.bizDate }}
            </span>
          </div>

          <div class="flex items-center gap-2.5">
            <!-- 平台超管：门店只读巡检切换器 -->
            <div v-if="auth.isPlatformUser && !auth.isPatrolling" class="flex items-center gap-2">
              <a-select
                v-model:value="patrolPickerVal"
                show-search
                allow-clear
                size="small"
                class="w-[140px] sm:w-[220px]"
                placeholder="切店只读巡检..."
                :loading="loadingPatrol"
                :filter-option="
                  (input: string, opt: any) =>
                    String(opt?.label || '')
                      .toLowerCase()
                      .includes(input.toLowerCase())
                "
                :options="
                  patrolOptions.map((s) => ({
                    value: s.tenantId,
                    label: `#${s.tenantId} ${s.shopName}${s.frozen ? ' [已冻结]' : ''}`
                  }))
                "
                @change="onSelectPatrol"
              />
            </div>

            <!-- 深浅主题切换（浅色供财务白天打印核账） -->
            <a-tooltip :title="themeStore.isDark ? '切换浅色打印模式（财务核账）' : '切回黑曜石暗黑模式'">
              <a-button size="small" @click="themeStore.toggleTheme">
                <template #icon><BgColorsOutlined /></template>
                <span class="hidden sm:inline">{{ themeStore.isDark ? '浅色打印' : '暗黑模式' }}</span>
              </a-button>
            </a-tooltip>

            <!-- 商家视角：右侧可折叠 AI 经营副驾开关 -->
            <a-button
              v-if="showAiToggle"
              size="small"
              :type="themeStore.aiDrawerOpen ? 'primary' : 'default'"
              @click="themeStore.toggleAiDrawer"
            >
              <template #icon><RobotOutlined /></template>
              <span class="hidden sm:inline">AI 副驾</span>
            </a-button>
          </div>
        </header>

        <!-- 多标签页栏（yudao-ui-admin-vben TabsView） -->
        <div
          v-if="tabs.tabs.length"
          class="kb-no-print flex h-9 flex-none items-center gap-1 overflow-x-auto border-b border-[var(--kb-border)] bg-[var(--kb-bg)] px-3"
        >
          <div
            v-for="tab in tabs.tabs"
            :key="tab.path"
            class="group inline-flex h-7 flex-none cursor-pointer items-center gap-1.5 rounded border px-2.5 text-xs transition"
            :class="
              route.path === tab.path
                ? 'border-[var(--kb-crimson-border)] bg-[var(--kb-surface)] font-medium text-[var(--kb-text)]'
                : 'border-transparent bg-transparent text-[var(--kb-muted)] hover:bg-[var(--kb-elevated)] hover:text-[var(--kb-text-2)]'
            "
            @click="goMenu(tab.path)"
          >
            <span
              class="h-1.5 w-1.5 rounded-full"
              :class="route.path === tab.path ? 'bg-[var(--kb-crimson)]' : 'bg-transparent'"
            />
            <span>{{ tab.title }}</span>
            <CloseOutlined
              v-if="tabs.tabs.length > 1"
              class="ml-0.5 text-[10px] opacity-60 hover:text-[var(--kb-crimson)] hover:opacity-100"
              @click.stop="onCloseTab(tab.path)"
            />
          </div>
        </div>

        <!-- 主画布 + 右侧 25% 可折叠 AI 抽屉 -->
        <div class="flex min-h-0 flex-1 overflow-hidden">
          <main class="min-w-0 flex-1 overflow-auto p-4">
            <router-view v-slot="{ Component }">
              <keep-alive :include="tabs.cachedNames">
                <component :is="Component" :key="`${auth.visitTenantId || 0}:${route.path}`" />
              </keep-alive>
            </router-view>
          </main>
          <AiCopilotDrawer
            v-if="showAiToggle"
            :open="themeStore.aiDrawerOpen"
            @close="themeStore.setAiDrawer(false)"
          />
        </div>
      </div>
    </div>
  </div>
</template>
