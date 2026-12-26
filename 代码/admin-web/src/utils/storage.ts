const K = {
  ACCESS_TOKEN: 'onekb_admin_access_token',
  REFRESH_TOKEN: 'onekb_admin_refresh_token',
  TENANT_ID: 'onekb_admin_tenant_id',
  VISIT_TENANT_ID: 'onekb_admin_visit_tenant_id',
  VISIT_SHOP_NAME: 'onekb_admin_visit_shop_name',
  THEME: 'onekb_admin_theme',
  AI_DRAWER: 'onekb_admin_ai_drawer_open'
} as const

export function getAccessToken(): string {
  return localStorage.getItem(K.ACCESS_TOKEN) || ''
}

export function getRefreshToken(): string {
  return localStorage.getItem(K.REFRESH_TOKEN) || ''
}

export function setTokens(accessToken: string, refreshToken: string): void {
  localStorage.setItem(K.ACCESS_TOKEN, accessToken)
  localStorage.setItem(K.REFRESH_TOKEN, refreshToken)
}

export function getTenantId(): number | null {
  const v = localStorage.getItem(K.TENANT_ID)
  if (!v) return null
  const n = Number(v)
  return Number.isFinite(n) && n > 0 ? n : null
}

export function setTenantId(tenantId: number): void {
  localStorage.setItem(K.TENANT_ID, String(tenantId))
}

export function getVisitTenantId(): number | null {
  const v = localStorage.getItem(K.VISIT_TENANT_ID)
  if (!v) return null
  const n = Number(v)
  return Number.isFinite(n) && n > 0 ? n : null
}

export function getVisitShopName(): string {
  return localStorage.getItem(K.VISIT_SHOP_NAME) || ''
}

export function setVisitTenant(tenantId: number | null, shopName = ''): void {
  if (tenantId && tenantId > 1) {
    localStorage.setItem(K.VISIT_TENANT_ID, String(tenantId))
    localStorage.setItem(K.VISIT_SHOP_NAME, shopName)
  } else {
    localStorage.removeItem(K.VISIT_TENANT_ID)
    localStorage.removeItem(K.VISIT_SHOP_NAME)
  }
}

export function clearAuthStorage(): void {
  localStorage.removeItem(K.ACCESS_TOKEN)
  localStorage.removeItem(K.REFRESH_TOKEN)
  localStorage.removeItem(K.TENANT_ID)
  localStorage.removeItem(K.VISIT_TENANT_ID)
  localStorage.removeItem(K.VISIT_SHOP_NAME)
}

export function getStoredTheme(): 'dark' | 'light' {
  return localStorage.getItem(K.THEME) === 'light' ? 'light' : 'dark'
}

export function setStoredTheme(mode: 'dark' | 'light'): void {
  localStorage.setItem(K.THEME, mode)
}

export function getStoredAiDrawer(): boolean {
  return localStorage.getItem(K.AI_DRAWER) === '1'
}

export function setStoredAiDrawer(open: boolean): void {
  localStorage.setItem(K.AI_DRAWER, open ? '1' : '0')
}
