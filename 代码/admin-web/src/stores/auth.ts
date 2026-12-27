import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import { getMeApi, logoutApi, type MeResp } from '@/api/auth'
import {
  clearAuthStorage,
  getAccessToken,
  getTenantId,
  getVisitShopName,
  getVisitTenantId,
  setTenantId,
  setTokens,
  setVisitTenant
} from '@/utils/storage'

export interface MenuItemDef {
  path: string
  name: string
  title: string
  icon: string
  group: 'platform' | 'shop'
  need?: 'admin' | 'books' | 'sales' | 'owner'
  module?: string
}

export const PLATFORM_MENUS: MenuItemDef[] = [
  { path: '/platform/shops', name: 'PlatformShops', title: '门店总控与冻结', icon: 'shop', group: 'platform' },
  { path: '/platform/kyc', name: 'PlatformKyc', title: '特约商户 KYC 审批', icon: 'audit', group: 'platform' },
  { path: '/platform/pay', name: 'PlatformPay', title: '支付路由与孤儿单', icon: 'pay', group: 'platform' },
  { path: '/platform/subscription', name: 'PlatformSub', title: 'SaaS 订阅与免单', icon: 'sub', group: 'platform' },
  { path: '/platform/agents', name: 'PlatformAgents', title: '渠道代理与分润', icon: 'agent', group: 'platform' },
  { path: '/platform/security', name: 'PlatformSecurity', title: '安全体检与封禁', icon: 'shield', group: 'platform' },
  { path: '/platform/mcp', name: 'PlatformMcp', title: 'Agent / MCP 接入', icon: 'mcp', group: 'platform' }
]

export const SHOP_MENUS: MenuItemDef[] = [
  { path: '/shop/finance', name: 'ShopFinance', title: '财务对账总览', icon: 'finance', group: 'shop', need: 'sales' },
  { path: '/shop/migration', name: 'ShopMigration', title: 'Excel 迁店导表', icon: 'excel', group: 'shop', need: 'admin' },
  { path: '/shop/catalog', name: 'ShopCatalog', title: '商品与套餐档案', icon: 'catalog', group: 'shop', need: 'admin' },
  { path: '/shop/inventory', name: 'ShopInventory', title: '进销存与盘点', icon: 'stock', group: 'shop', need: 'admin' },
  { path: '/shop/members', name: 'ShopMembers', title: '会员储值台账', icon: 'member', group: 'shop', need: 'admin' },
  { path: '/shop/staff-perf', name: 'ShopStaffPerf', title: '员工提成与审计', icon: 'staff', group: 'shop', need: 'admin' },
  { path: '/shop/mcp', name: 'ShopMcp', title: 'Agent / MCP 接入', icon: 'mcp', group: 'shop', need: 'owner' }
]

export function allowShopMenu(me: MeResp | null, item: MenuItemDef): boolean {
  if (!me) return false
  if (item.need === 'owner') {
    return !me.readOnly && !!me.owner
  }
  if (me.readOnly || me.owner) return true
  const p = me.perms
  if (!p) return false
  switch (item.need) {
    case 'admin':
      return !!p.canAdmin
    case 'books':
      return !!p.canSeeBooks || !!p.canAdmin
    case 'sales':
      return !!p.canSeeSales || !!p.canSeeBooks || !!p.canAdmin
    default:
      return true
  }
}

export const useAuthStore = defineStore('auth', () => {
  const me = ref<MeResp | null>(null)
  const accessToken = ref<string>(getAccessToken())
  const tenantId = ref<number | null>(getTenantId())
  const visitTenantId = ref<number | null>(getVisitTenantId())
  const visitShopName = ref<string>(getVisitShopName())
  const loadingMe = ref(false)
  let inflightMe: Promise<MeResp> | null = null

  const isLoggedIn = computed(() => !!accessToken.value)
  const isPlatformUser = computed(() => !!me.value?.platform)
  const isPatrolling = computed(() => isPlatformUser.value && !!visitTenantId.value && visitTenantId.value !== 1)
  const isReadOnly = computed(() => !!me.value?.readOnly || isPatrolling.value)
  const activePerspective = computed<'platform' | 'shop'>(() =>
    isPlatformUser.value && !isPatrolling.value ? 'platform' : 'shop'
  )

  const visibleMenus = computed<MenuItemDef[]>(() => {
    if (!me.value) return []
    if (activePerspective.value === 'platform') {
      return PLATFORM_MENUS
    }
    return SHOP_MENUS.filter((m) => allowShopMenu(me.value, m))
  })

  const defaultRoutePath = computed(() => {
    if (activePerspective.value === 'platform') return '/platform/shops'
    return visibleMenus.value[0]?.path || '/403'
  })

  function setSession(token: string, refresh: string, tid: number) {
    setTokens(token, refresh)
    setTenantId(tid)
    setVisitTenant(null, '')
    accessToken.value = token
    tenantId.value = tid
    visitTenantId.value = null
    visitShopName.value = ''
    me.value = null
  }

  async function loadMe(force = false): Promise<MeResp> {
    if (!force && me.value) return me.value
    if (!force && inflightMe) return inflightMe
    loadingMe.value = true
    const p = getMeApi(false)
      .then((res) => {
        me.value = res
        if (res.readOnly && res.shopName) {
          visitShopName.value = res.shopName
          if (visitTenantId.value) setVisitTenant(visitTenantId.value, res.shopName)
        }
        return res
      })
      .finally(() => {
        loadingMe.value = false
        inflightMe = null
      })
    inflightMe = p
    return p
  }

  /** 平台超管进入指定门店只读巡检 */
  async function enterPatrol(targetTenantId: number, shopName: string): Promise<MeResp> {
    setVisitTenant(targetTenantId, shopName)
    visitTenantId.value = targetTenantId
    visitShopName.value = shopName
    me.value = null
    return await loadMe(true)
  }

  /** 一键退回平台总控 */
  async function exitPatrol(): Promise<MeResp> {
    setVisitTenant(null, '')
    visitTenantId.value = null
    visitShopName.value = ''
    me.value = null
    return await loadMe(true)
  }

  async function logout() {
    try {
      await logoutApi()
    } catch {
      // 退出接口失败仍清本地会话
    }
    clearAuthStorage()
    accessToken.value = ''
    tenantId.value = null
    visitTenantId.value = null
    visitShopName.value = ''
    me.value = null
  }

  return {
    me,
    accessToken,
    tenantId,
    visitTenantId,
    visitShopName,
    loadingMe,
    isLoggedIn,
    isPlatformUser,
    isPatrolling,
    isReadOnly,
    activePerspective,
    visibleMenus,
    defaultRoutePath,
    setSession,
    loadMe,
    enterPatrol,
    exitPatrol,
    logout
  }
})
