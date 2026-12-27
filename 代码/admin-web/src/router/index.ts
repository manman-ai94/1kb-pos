import { createRouter, createWebHistory, type RouteRecordRaw } from 'vue-router'
import { BarApiError } from '@/api/http'
import { allowShopMenu, SHOP_MENUS, useAuthStore } from '@/stores/auth'
import { useTabsStore } from '@/stores/tabs'
import { BRAND } from '@/utils/brand'
import { clearAuthStorage, getAccessToken } from '@/utils/storage'

const routes: RouteRecordRaw[] = [
  {
    path: '/login',
    name: 'Login',
    component: () => import('@/views/auth/LoginView.vue'),
    meta: { public: true, title: '登录' }
  },
  {
    path: '/change-password',
    name: 'ChangePassword',
    component: () => import('@/views/auth/ChangePasswordView.vue'),
    meta: { title: '修改密码' }
  },
  {
    path: '/403',
    name: 'NoAccess',
    component: () => import('@/views/common/NoAccessView.vue'),
    meta: { title: '无后台访问权限' }
  },
  {
    path: '/',
    name: 'RootShell',
    component: () => import('@/layouts/VbenShell.vue'),
    children: [
      {
        path: '',
        redirect: '/platform/shops'
      },
      // ====== 平台超管 6 大模块 ======
      {
        path: 'platform/shops',
        name: 'PlatformShops',
        component: () => import('@/views/platform/ShopsView.vue'),
        meta: { title: '门店总控与冻结', group: 'platform' }
      },
      {
        path: 'platform/kyc',
        name: 'PlatformKyc',
        component: () => import('@/views/platform/KycView.vue'),
        meta: { title: '特约商户 KYC 审批', group: 'platform' }
      },
      {
        path: 'platform/pay',
        name: 'PlatformPay',
        component: () => import('@/views/platform/PayRiskView.vue'),
        meta: { title: '支付路由与孤儿单', group: 'platform' }
      },
      {
        path: 'platform/subscription',
        name: 'PlatformSub',
        component: () => import('@/views/platform/SubscriptionView.vue'),
        meta: { title: 'SaaS 订阅与免单', group: 'platform' }
      },
      {
        path: 'platform/agents',
        name: 'PlatformAgents',
        component: () => import('@/views/platform/AgentsView.vue'),
        meta: { title: '渠道代理与分润', group: 'platform' }
      },
      {
        path: 'platform/security',
        name: 'PlatformSecurity',
        component: () => import('@/views/platform/SecurityView.vue'),
        meta: { title: '安全体检与封禁', group: 'platform' }
      },
      {
        path: 'platform/mcp',
        name: 'PlatformMcp',
        component: () => import('@/views/common/McpAccessView.vue'),
        meta: { title: 'Agent / MCP 接入', group: 'platform' }
      },
      // ====== 商家后台 6 大模块 ======
      {
        path: 'shop/finance',
        name: 'ShopFinance',
        component: () => import('@/views/shop/FinanceView.vue'),
        meta: { title: '财务对账总览', group: 'shop' }
      },
      {
        path: 'shop/migration',
        name: 'ShopMigration',
        component: () => import('@/views/shop/MigrationView.vue'),
        meta: { title: 'Excel 迁店导表', group: 'shop' }
      },
      {
        path: 'shop/catalog',
        name: 'ShopCatalog',
        component: () => import('@/views/shop/CatalogView.vue'),
        meta: { title: '商品与套餐档案', group: 'shop' }
      },
      {
        path: 'shop/inventory',
        name: 'ShopInventory',
        component: () => import('@/views/shop/InventoryView.vue'),
        meta: { title: '进销存与盘点', group: 'shop' }
      },
      {
        path: 'shop/members',
        name: 'ShopMembers',
        component: () => import('@/views/shop/MembersView.vue'),
        meta: { title: '会员储值台账', group: 'shop' }
      },
      {
        path: 'shop/staff-perf',
        name: 'ShopStaffPerf',
        component: () => import('@/views/shop/StaffPerfView.vue'),
        meta: { title: '员工提成与审计', group: 'shop' }
      },
      {
        path: 'shop/mcp',
        name: 'ShopMcp',
        component: () => import('@/views/common/McpAccessView.vue'),
        meta: { title: 'Agent / MCP 接入', group: 'shop' }
      }
    ]
  },
  {
    path: '/:pathMatch(.*)*',
    redirect: '/'
  }
]

const router = createRouter({
  history: createWebHistory(import.meta.env.BASE_URL),
  routes
})

router.beforeEach(async (to) => {
  const token = getAccessToken()
  if (to.meta.public) {
    if (token && to.path === '/login') {
      return '/'
    }
    return true
  }
  if (!token) {
    return { path: '/login', replace: true }
  }

  const auth = useAuthStore()
  if (!auth.me) {
    try {
      await auth.loadMe(true)
    } catch (err) {
      // Carbon P1-4：若残留失效巡检头则先清巡检重试一次；仍失败必须清本地令牌，彻底杜绝 / ↔ /login 无限重定向死循环
      if (auth.visitTenantId) {
        try {
          await auth.exitPatrol()
        } catch {
          clearAuthStorage()
          auth.accessToken = ''
          return { path: '/login', query: { expired: '1' }, replace: true }
        }
      } else {
        if (err instanceof BarApiError && err.code === 401) {
          await auth.logout()
          return { path: '/login', query: { expired: '1' }, replace: true }
        }
        clearAuthStorage()
        auth.accessToken = ''
        return { path: '/login', replace: true }
      }
    }
  }

  const me = auth.me!
  if (me.mustChangePassword && to.path !== '/change-password') {
    return { path: '/change-password', replace: true }
  }
  if (to.path === '/change-password' || to.path === '/403') {
    return true
  }

  // 角色与视角隔离硬边界：非平台用户 100% 严禁访问任何 /platform/*
  const targetGroup = to.meta.group as 'platform' | 'shop' | undefined
  if (auth.activePerspective === 'platform') {
    if (targetGroup !== 'platform') {
      return { path: '/platform/shops', replace: true }
    }
  } else {
    if (targetGroup !== 'shop') {
      return { path: auth.defaultRoutePath, replace: true }
    }
    const menuDef = SHOP_MENUS.find((m) => m.path === to.path)
    if (menuDef && !allowShopMenu(me, menuDef)) {
      return { path: auth.defaultRoutePath, replace: true }
    }
  }

  return true
})

router.afterEach((to) => {
  const title = to.meta.title ? `${String(to.meta.title)} · ${BRAND.name}` : `${BRAND.name} · ${BRAND.slogan}`
  document.title = title
  if ((to.meta.group === 'platform' || to.meta.group === 'shop') && to.name) {
    useTabsStore().openTab({
      path: to.path,
      name: String(to.name),
      title: String(to.meta.title || '')
    })
  }
})

export default router
