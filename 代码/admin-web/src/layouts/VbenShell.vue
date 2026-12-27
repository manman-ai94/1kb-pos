<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import {
  ApiOutlined,
  AuditOutlined,
  BarChartOutlined,
  BgColorsOutlined,
  CloseOutlined,
  CompassOutlined,
  CreditCardOutlined,
  CrownOutlined,
  DatabaseOutlined,
  EyeOutlined,
  FileExcelOutlined,
  KeyOutlined,
  LogoutOutlined,
  MenuFoldOutlined,
  MenuOutlined,
  MenuUnfoldOutlined,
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
const mobileNavOpen = ref(false)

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
  staff: AuditOutlined,
  mcp: ApiOutlined
}

const currentMenus = computed<MenuItemDef[]>(() => auth.visibleMenus)
const showAiToggle = computed(() => auth.activePerspective === 'shop')

const workspaceTitle = computed(() => {
  if (auth.activePerspective === 'platform') return '1Kb 平台总控'
  return auth.me?.shopName || '1Kb 门店管理'
})

const workspaceSub = computed(() => {
  if (auth.isPatrolling) return '只读巡检'
  if (auth.isPlatformUser) return '公司管理后台'
  if (auth.me?.owner) return '店主视角'
  return auth.me?.perms?.positionName || '门店后台'
})

const roleTag = computed(() => {
  if (auth.isPatrolling) return '只读巡检'
  if (auth.isPlatformUser) return '平台超管'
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
    mobileNavOpen.value = false
    await router.replace('/shop/finance')
    message.info(`已进入「${name}」只读巡检`)
  } catch {
    await auth.exitPatrol()
    patrolPickerVal.value = undefined
    message.error('进入门店失败，请刷新门店列表重试')
  }
}

async function onExitPatrol() {
  try {
    await auth.exitPatrol()
    patrolPickerVal.value = undefined
    tabs.resetTabs()
    themeStore.setAiDrawer(false)
    mobileNavOpen.value = false
    await router.replace('/platform/shops')
    message.success('已返回平台总控')
  } catch {
    message.error('返回平台总控失败')
  }
}

function goMenu(path: string) {
  if (route.path !== path) {
    router.push(path)
  }
  mobileNavOpen.value = false
}

function onCloseTab(path: string) {
  const next = tabs.closeTab(path)
  if (route.path === path) {
    router.push(next || auth.defaultRoutePath)
  }
}

async function onLogout() {
  mobileNavOpen.value = false
  tabs.resetTabs()
  await auth.logout()
  await router.replace('/login')
}

onMounted(() => {
  if (auth.isPlatformUser && !auth.isPatrolling) {
    loadPatrolShops()
  }
})
</script>

<template>
  <div class="flex h-full w-full flex-col overflow-hidden bg-[var(--kb-bg)] text-[var(--kb-text)]">
    <!-- 平台只读巡检常驻横幅 -->
    <div
      v-if="auth.isPatrolling"
      class="kb-no-print flex min-h-[44px] flex-none flex-wrap items-center justify-between gap-2 bg-[var(--kb-crimson)] px-4 py-2 text-[14px] font-medium text-white md:px-6"
    >
      <div class="flex items-center gap-2.5">
        <EyeOutlined class="text-[15px]" />
        <span>
          只读巡检中：正在查看「{{ auth.me?.shopName || auth.visitShopName || `门店 #${auth.visitTenantId}` }}」，仅允许查账与导出
        </span>
      </div>
      <button
        type="button"
        class="inline-flex cursor-pointer items-center gap-1.5 rounded-md border border-white/35 bg-black/20 px-3 py-1.5 text-[13.5px] font-medium text-white transition hover:bg-black/35"
        @click="onExitPatrol"
      >
        <RollbackOutlined />
        <span>返回平台总控</span>
      </button>
    </div>

    <!-- 门店冻结只读提示 -->
    <div
      v-else-if="!auth.isPatrolling && auth.me?.frozen"
      class="kb-no-print flex min-h-[40px] flex-none items-center justify-between border-b border-[var(--kb-crimson-border)] bg-[var(--kb-crimson-soft)] px-4 py-1.5 text-[13.5px] text-[var(--kb-crimson-text)] md:px-6"
    >
      <span>当前门店已冻结业务写入（{{ auth.me.frozenReason || '风控或账期冻结' }}），仅支持历史账目核对与报表导出。</span>
    </div>

    <div class="flex min-h-0 flex-1 overflow-hidden">
      <!-- 桌面端极简建筑侧栏（手机端彻底隐藏，0px 占用） -->
      <aside
        class="kb-no-print hidden flex-none flex-col border-r border-[var(--kb-border)] bg-[var(--kb-rail)] transition-all duration-200 md:flex"
        :class="themeStore.sidebarCollapsed ? 'w-[68px]' : 'w-[244px]'"
      >
        <!-- 品牌区 -->
        <div class="flex h-16 items-center gap-3 px-4">
          <span class="kb-logo-chip">
            <img :src="logoSmall" alt="1Kb" class="h-7 w-7 flex-none" />
          </span>
          <div v-if="!themeStore.sidebarCollapsed" class="min-w-0 flex-1">
            <div class="truncate text-[15px] font-semibold tracking-tight text-[var(--kb-text)]">
              {{ workspaceTitle }}
            </div>
            <div class="truncate text-[13px] text-[var(--kb-muted)]">
              {{ workspaceSub }}
            </div>
          </div>
        </div>

        <!-- 菜单区（去框化、左细绯烟红指示条） -->
        <nav class="flex-1 space-y-1 overflow-y-auto px-3 py-3">
          <button
            v-for="item in currentMenus"
            :key="item.path"
            type="button"
            class="group relative flex w-full cursor-pointer items-center gap-3 rounded-md border-0 px-3 py-2.5 text-left text-[14.5px] outline-none transition"
            :class="[
              route.path === item.path
                ? 'bg-[var(--kb-elevated)] font-medium text-[var(--kb-text)]'
                : 'bg-transparent text-[var(--kb-muted)] hover:bg-[var(--kb-hover)] hover:text-[var(--kb-text)]',
              themeStore.sidebarCollapsed ? 'justify-center px-0' : ''
            ]"
            :title="item.title"
            @click="goMenu(item.path)"
          >
            <span
              v-if="route.path === item.path"
              class="absolute left-0 top-2 bottom-2 w-[2.5px] rounded-r bg-[var(--kb-crimson)]"
            />
            <component
              :is="ICON_MAP[item.icon]"
              class="flex-none text-[16px]"
              :class="route.path === item.path ? 'text-[var(--kb-crimson-text)]' : 'text-[var(--kb-subtle)] group-hover:text-[var(--kb-text-2)]'"
            />
            <span v-if="!themeStore.sidebarCollapsed" class="truncate">{{ item.title }}</span>
          </button>
        </nav>

        <!-- 底部账户区（纯文字瑞士排布，彻底去掉单字圆圈头像） -->
        <div class="border-t border-[var(--kb-border)] px-4 py-4">
          <div v-if="!themeStore.sidebarCollapsed">
            <div class="truncate text-[14px] font-medium text-[var(--kb-text)]">
              {{ auth.me?.nickname || '管理员' }}
            </div>
            <div class="mt-0.5 truncate text-[13px] text-[var(--kb-muted)]">
              {{ roleTag }}
            </div>
            <div class="mt-3 flex items-center justify-between border-t border-[var(--kb-border)] pt-3 text-[13px]">
              <button
                v-if="!auth.isReadOnly && !auth.isPlatformUser"
                type="button"
                class="inline-flex cursor-pointer items-center gap-1.5 border-0 bg-transparent p-0 text-[var(--kb-muted)] transition hover:text-[var(--kb-text)]"
                @click="router.push('/change-password')"
              >
                <KeyOutlined />
                <span>改密</span>
              </button>
              <span v-else-if="auth.isPatrolling" class="text-[13px] text-[var(--kb-crimson-text)]">只读巡检</span>
              <span v-else class="kb-num text-[13px] text-[var(--kb-subtle)]">1Kb</span>
              <button
                type="button"
                class="inline-flex cursor-pointer items-center gap-1.5 border-0 bg-transparent p-0 text-[var(--kb-muted)] transition hover:text-[var(--kb-crimson-text)]"
                @click="onLogout"
              >
                <LogoutOutlined />
                <span>退出</span>
              </button>
            </div>
          </div>
          <div v-else class="flex justify-center">
            <button
              type="button"
              title="退出登录"
              class="inline-flex h-9 w-9 cursor-pointer items-center justify-center rounded-md border-0 bg-transparent text-[15px] text-[var(--kb-muted)] transition hover:bg-[var(--kb-elevated)] hover:text-[var(--kb-crimson-text)]"
              @click="onLogout"
            >
              <LogoutOutlined />
            </button>
          </div>
        </div>
      </aside>

      <!-- 主工作区 -->
      <div class="flex min-w-0 flex-1 flex-col overflow-hidden">
        <!-- 顶栏：手机端原生导航条 / 桌面端克制工具栏 -->
        <header
          class="kb-no-print flex h-14 flex-none items-center justify-between gap-3 border-b border-[var(--kb-border)] bg-[var(--kb-bg)] px-4 md:px-9"
        >
          <div class="flex min-w-0 items-center gap-2.5">
            <!-- 手机端汉堡菜单按钮 -->
            <button
              type="button"
              aria-label="打开导航菜单"
              class="inline-flex h-10 w-10 flex-none cursor-pointer items-center justify-center rounded-md border border-[var(--kb-border)] bg-[var(--kb-surface)] text-[17px] text-[var(--kb-text)] md:hidden"
              @click="mobileNavOpen = true"
            >
              <MenuOutlined />
            </button>

            <!-- 桌面端折叠侧栏按钮 -->
            <button
              type="button"
              aria-label="切换侧栏"
              class="hidden h-9 w-9 flex-none cursor-pointer items-center justify-center rounded-md border-0 bg-transparent text-[16px] text-[var(--kb-muted)] transition hover:bg-[var(--kb-elevated)] hover:text-[var(--kb-text)] md:inline-flex"
              @click="themeStore.toggleSidebar"
            >
              <MenuUnfoldOutlined v-if="themeStore.sidebarCollapsed" />
              <MenuFoldOutlined v-else />
            </button>

            <!-- 手机端显示当前页标题；桌面端显示克制面包屑（不与下方 H1 重复） -->
            <div class="flex min-w-0 items-center gap-2">
              <span class="hidden text-[13.5px] text-[var(--kb-subtle)] md:inline">{{ workspaceTitle }}</span>
              <span class="hidden text-[13px] text-[var(--kb-subtle)] opacity-50 md:inline">/</span>
              <span class="truncate text-[16px] font-semibold text-[var(--kb-text)] md:text-[13.5px] md:font-medium md:text-[var(--kb-text-2)]">
                {{ (route.meta?.title as string) || workspaceTitle }}
              </span>
            </div>

            <span
              v-if="auth.me?.bizDate && auth.activePerspective === 'shop'"
              class="kb-num hidden text-[13px] text-[var(--kb-muted)] sm:inline"
            >
              · 营业日 {{ auth.me.bizDate }}
            </span>
          </div>

          <div class="flex flex-none items-center gap-2.5">
            <!-- 桌面端快速巡店选择器 -->
            <div v-if="auth.isPlatformUser && !auth.isPatrolling" class="hidden items-center md:flex">
              <a-select
                v-model:value="patrolPickerVal"
                show-search
                allow-clear
                :loading="loadingPatrol"
                placeholder="切换门店只读巡检"
                style="width: 224px"
                :filter-option="
                  (input: string, opt: any) => String(opt?.label || '').toLowerCase().includes(input.toLowerCase())
                "
                :options="
                  patrolOptions.map((s) => ({
                    value: s.tenantId,
                    label: `${s.shopName} (#${s.tenantId})${s.frozen ? ' · 已冻结' : ''}`
                  }))
                "
                @change="onSelectPatrol"
              />
            </div>

            <!-- 深浅主题切换 -->
            <button
              type="button"
              :title="themeStore.mode === 'dark' ? '切浅色主题（方便白天打印对账）' : '切回黑曜石暗色'"
              class="inline-flex h-9 cursor-pointer items-center gap-1.5 rounded-md border border-[var(--kb-border)] bg-[var(--kb-surface)] px-3 text-[13.5px] font-medium text-[var(--kb-text-2)] transition hover:border-[var(--kb-border-strong)] hover:text-[var(--kb-text)]"
              @click="themeStore.toggleTheme"
            >
              <BgColorsOutlined class="text-[14px]" />
              <span class="hidden lg:inline">{{ themeStore.mode === 'dark' ? '浅色打印' : '暗黑模式' }}</span>
            </button>

            <!-- 经营助手开关 -->
            <button
              v-if="showAiToggle"
              type="button"
              class="inline-flex h-9 cursor-pointer items-center gap-1.5 rounded-md border px-3 text-[13.5px] font-medium transition"
              :class="
                themeStore.aiDrawerOpen
                  ? 'border-[var(--kb-border-strong)] bg-[var(--kb-elevated)] text-[var(--kb-text)]'
                  : 'border-[var(--kb-border)] bg-[var(--kb-surface)] text-[var(--kb-text-2)] hover:border-[var(--kb-border-strong)] hover:text-[var(--kb-text)]'
              "
              @click="themeStore.toggleAiDrawer"
            >
              <CompassOutlined class="text-[14px]" />
              <span class="hidden sm:inline">经营助手</span>
            </button>
          </div>
        </header>

        <!-- 桌面端多标签页栏（仅在同时打开 >= 2 个页面时自动出现，平时 0 空间浪费） -->
        <div
          v-if="tabs.tabs.length > 1"
          class="kb-no-print hidden h-10 flex-none items-center gap-1.5 overflow-x-auto border-b border-[var(--kb-border)] bg-[var(--kb-bg)] px-9 md:flex"
        >
          <div
            v-for="t in tabs.tabs"
            :key="t.path"
            class="group inline-flex h-7 flex-none cursor-pointer items-center gap-2 rounded-md px-2.5 text-[13px] transition"
            :class="
              route.path === t.path
                ? 'bg-[var(--kb-elevated)] font-medium text-[var(--kb-text)]'
                : 'text-[var(--kb-muted)] hover:bg-[var(--kb-hover)] hover:text-[var(--kb-text-2)]'
            "
            @click="goMenu(t.path)"
          >
            <span>{{ t.title }}</span>
            <CloseOutlined
              v-if="tabs.tabs.length > 1"
              class="text-[11px] opacity-55 hover:text-[var(--kb-crimson-text)] hover:opacity-100"
              @click.stop="onCloseTab(t.path)"
            />
          </div>
        </div>

        <!-- 主内容区 + 右侧可折叠经营助手抽屉 -->
        <div class="flex min-h-0 flex-1 overflow-hidden">
          <main class="kb-main-canvas min-w-0 flex-1 overflow-y-auto px-4 py-4 md:px-10 md:py-8">
            <router-view v-slot="{ Component }">
              <keep-alive :include="tabs.cachedNames">
                <component :is="Component" :key="`${auth.activePerspective}-${auth.visitTenantId || 0}-${route.path}`" />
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

    <!-- 手机端全高抽屉导航菜单 -->
    <a-drawer
      v-model:open="mobileNavOpen"
      placement="left"
      :width="290"
      :closable="false"
      :body-style="{ padding: 0, background: 'var(--kb-rail)' }"
      class="md:hidden"
    >
      <div class="flex h-full flex-col bg-[var(--kb-rail)] text-[var(--kb-text)]">
        <div class="flex items-center justify-between border-b border-[var(--kb-border)] px-5 py-4">
          <div class="flex items-center gap-3">
            <span class="kb-logo-chip">
              <img :src="logoSmall" alt="1Kb" class="h-7 w-7 flex-none" />
            </span>
            <div>
              <div class="text-[16px] font-semibold text-[var(--kb-text)]">{{ workspaceTitle }}</div>
              <div class="text-[13px] text-[var(--kb-muted)]">{{ workspaceSub }}</div>
            </div>
          </div>
          <button
            type="button"
            class="inline-flex h-9 w-9 cursor-pointer items-center justify-center rounded-md border-0 bg-transparent text-[16px] text-[var(--kb-muted)]"
            @click="mobileNavOpen = false"
          >
            <CloseOutlined />
          </button>
        </div>

        <!-- 手机端快速巡店选择 -->
        <div v-if="auth.isPlatformUser && !auth.isPatrolling" class="border-b border-[var(--kb-border)] px-4 py-3.5">
          <div class="mb-2 text-[13px] text-[var(--kb-muted)]">进入门店只读巡检</div>
          <a-select
            v-model:value="patrolPickerVal"
            show-search
            allow-clear
            :loading="loadingPatrol"
            placeholder="选择门店"
            style="width: 100%"
            :options="
              patrolOptions.map((s) => ({
                value: s.tenantId,
                label: `${s.shopName} (#${s.tenantId})${s.frozen ? ' · 已冻结' : ''}`
              }))
            "
            @change="onSelectPatrol"
          />
        </div>

        <nav class="flex-1 space-y-1 overflow-y-auto px-3 py-3">
          <button
            v-for="item in currentMenus"
            :key="item.path"
            type="button"
            class="relative flex w-full cursor-pointer items-center gap-3.5 rounded-lg border-0 px-4 py-3 text-left text-[15px] outline-none transition"
            :class="
              route.path === item.path
                ? 'bg-[var(--kb-elevated)] font-medium text-[var(--kb-text)]'
                : 'bg-transparent text-[var(--kb-muted)]'
            "
            @click="goMenu(item.path)"
          >
            <span
              v-if="route.path === item.path"
              class="absolute left-0 top-2.5 bottom-2.5 w-[3px] rounded-r bg-[var(--kb-crimson)]"
            />
            <component
              :is="ICON_MAP[item.icon]"
              class="text-[17px]"
              :class="route.path === item.path ? 'text-[var(--kb-crimson-text)]' : 'text-[var(--kb-subtle)]'"
            />
            <span>{{ item.title }}</span>
          </button>
        </nav>

        <div class="border-t border-[var(--kb-border)] px-5 py-4">
          <div class="min-w-0">
            <div class="truncate text-[15px] font-medium text-[var(--kb-text)]">{{ auth.me?.nickname || '管理员' }}</div>
            <div class="mt-0.5 truncate text-[13px] text-[var(--kb-muted)]">{{ roleTag }}</div>
          </div>
          <div class="mt-4 grid grid-cols-2 gap-2.5">
            <a-button
              v-if="!auth.isReadOnly && !auth.isPlatformUser"
              block
              @click="
                () => {
                  mobileNavOpen = false
                  router.push('/change-password')
                }
              "
            >
              修改密码
            </a-button>
            <a-button block danger :class="auth.isReadOnly || auth.isPlatformUser ? 'col-span-2' : ''" @click="onLogout">
              退出登录
            </a-button>
          </div>
        </div>
      </div>
    </a-drawer>
  </div>
</template>
