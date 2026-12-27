import axios, { type AxiosError, type AxiosRequestConfig, type InternalAxiosRequestConfig } from 'axios'
import { message } from 'ant-design-vue'
import {
  clearAuthStorage,
  getAccessToken,
  getRefreshToken,
  getTenantId,
  getVisitTenantId,
  setTokens
} from '@/utils/storage'

export const API_PREFIX = import.meta.env.VITE_API_PREFIX || '/admin-api'

export interface BarRequestConfig extends AxiosRequestConfig {
  /** 静默模式：业务报错不弹全局提示，抛 SilentRequestError 交由调用方内联展示 */
  silent?: boolean
  /** 跳过 Authorization 注入（如登录、解锁短信） */
  skipAuth?: boolean
  /** 跳过 visit-tenant-id（如平台退回自身总控前清理状态） */
  skipVisitTenant?: boolean
}

export class BarApiError extends Error {
  readonly code: number
  constructor(code: number, msg: string) {
    super(msg)
    this.name = 'BarApiError'
    this.code = code
  }
}

export function errorText(err: unknown, fallback = '操作失败'): string {
  if (err instanceof BarApiError) return err.message || fallback
  if (err instanceof Error && err.message) return err.message
  if (typeof err === 'string' && err) return err
  return fallback
}

export function createRequestId(prefix = 'adm'): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return `${prefix}_${crypto.randomUUID().replace(/-/g, '').slice(0, 24)}`
  }
  return `${prefix}_${Date.now().toString(36)}_${Math.random().toString(36).slice(2, 10)}`
}

const http = axios.create({
  baseURL: API_PREFIX,
  timeout: 30000,
  withCredentials: false
})

// ---------- 401 单飞刷新队列 ----------
let isRefreshing = false
let waitQueue: Array<{ resolve: (token: string) => void; reject: (err: unknown) => void }> = []
let redirectingLogin = false

function flushQueue(err: unknown, newToken?: string) {
  const list = waitQueue
  waitQueue = []
  for (const item of list) {
    if (err || !newToken) item.reject(err || new Error('登录已失效'))
    else item.resolve(newToken)
  }
}

const PASSWORD_MUST_CHANGE = 1100007036
let redirectingChangePwd = false

function redirectToChangePassword() {
  if (redirectingChangePwd) return
  const base = (import.meta.env.BASE_URL || '/').replace(/\/$/, '')
  const target = `${base}/change-password`
  const curPath = window.location.pathname.replace(/\/+$/, '')
  if (!curPath.endsWith('/change-password')) {
    redirectingChangePwd = true
    window.location.href = target
  }
}

function redirectToLoginExpired() {
  if (redirectingLogin) return
  redirectingLogin = true
  clearAuthStorage()
  const base = (import.meta.env.BASE_URL || '/').replace(/\/$/, '')
  const target = `${base}/login?expired=1`
  if (!window.location.pathname.endsWith('/login')) {
    window.location.href = target
  } else {
    redirectingLogin = false
  }
}

async function doRefreshToken(): Promise<string> {
  const rt = getRefreshToken()
  if (!rt) throw new BarApiError(401, '登录已失效')
  const tid = getTenantId()
  const res = await axios.post(
    `${API_PREFIX}/system/auth/refresh-token?refreshToken=${encodeURIComponent(rt)}`,
    undefined,
    { headers: tid ? { 'tenant-id': String(tid) } : {} }
  )
  const payload = res.data
  if (!payload || payload.code !== 0 || !payload.data?.accessToken) {
    throw new BarApiError(401, payload?.msg || '刷新登录凭证失败')
  }
  setTokens(payload.data.accessToken, payload.data.refreshToken || rt)
  return payload.data.accessToken as string
}

http.interceptors.request.use((config: InternalAxiosRequestConfig) => {
  const ext = config as InternalAxiosRequestConfig & BarRequestConfig
  const token = getAccessToken()
  if (!ext.skipAuth && token) {
    config.headers.set('Authorization', `Bearer ${token}`)
  }
  const tid = getTenantId()
  if (tid) {
    config.headers.set('tenant-id', String(tid))
  }
  const vtid = getVisitTenantId()
  if (!ext.skipAuth && !ext.skipVisitTenant && token && vtid && vtid !== tid) {
    config.headers.set('visit-tenant-id', String(vtid))
  }
  if ((config.method || 'get').toUpperCase() === 'GET') {
    config.headers.set('Cache-Control', 'no-cache')
  }
  return config
})

http.interceptors.response.use(
  async (response) => {
    const ext = response.config as InternalAxiosRequestConfig & BarRequestConfig & { _retried?: boolean }
    const isBlob = ext.responseType === 'blob' || ext.responseType === 'arraybuffer'

    if (isBlob) {
      const contentType = String(response.headers['content-type'] || '')
      if (!contentType.includes('application/json')) {
        return response
      }
      // 后端导出接口返回 JSON 报错时解码
      const text = response.data instanceof Blob ? await response.data.text() : new TextDecoder().decode(response.data)
      const json = JSON.parse(text)
      if (json.code === 401) {
        return handle401(ext)
      }
      if (Number(json.code) === PASSWORD_MUST_CHANGE) {
        redirectToChangePassword()
        return Promise.reject(new BarApiError(PASSWORD_MUST_CHANGE, json.msg || '首次登录请先修改密码'))
      }
      const err = new BarApiError(json.code ?? -1, json.msg || '导出失败')
      if (!ext.silent) message.error(err.message)
      return Promise.reject(err)
    }

    const body = response.data
    if (body && typeof body === 'object' && 'code' in body) {
      if (body.code === 0) {
        return body.data
      }
      if (body.code === 401) {
        return handle401(ext)
      }
      if (Number(body.code) === PASSWORD_MUST_CHANGE) {
        redirectToChangePassword()
        return Promise.reject(new BarApiError(PASSWORD_MUST_CHANGE, body.msg || '首次登录请先修改密码'))
      }
      const err = new BarApiError(Number(body.code), body.msg || '操作失败')
      if (!ext.silent) {
        message.error(err.message)
      }
      return Promise.reject(err)
    }
    return body
  },
  async (error: AxiosError) => {
    const ext = (error.config || {}) as InternalAxiosRequestConfig & BarRequestConfig & { _retried?: boolean }
    if (error.response?.status === 401) {
      return handle401(ext)
    }
    const msg = error.response?.status ? `服务器错误（HTTP ${error.response.status}）` : '无法连接后端服务，请检查网络或本地后端'
    if (!ext.silent) {
      message.error(msg)
    }
    return Promise.reject(new BarApiError(error.response?.status || -1, msg))
  }
)

async function handle401(config: InternalAxiosRequestConfig & BarRequestConfig & { _retried?: boolean }) {
  if (config._retried || config.skipAuth) {
    redirectToLoginExpired()
    return Promise.reject(new BarApiError(401, '登录已失效'))
  }
  config._retried = true

  if (!isRefreshing) {
    isRefreshing = true
    try {
      const newToken = await doRefreshToken()
      flushQueue(null, newToken)
      config.headers.set('Authorization', `Bearer ${newToken}`)
      return http(config)
    } catch (e) {
      flushQueue(e)
      redirectToLoginExpired()
      return Promise.reject(e)
    } finally {
      isRefreshing = false
    }
  }

  return new Promise((resolve, reject) => {
    waitQueue.push({
      resolve: (newToken) => {
        config.headers.set('Authorization', `Bearer ${newToken}`)
        resolve(http(config))
      },
      reject
    })
  })
}

export const request = {
  get<T>(url: string, params?: Record<string, unknown>, config?: BarRequestConfig): Promise<T> {
    return http.get(url, { ...config, params }) as Promise<T>
  },
  post<T>(url: string, data?: unknown, config?: BarRequestConfig): Promise<T> {
    return http.post(url, data, config) as Promise<T>
  },
  put<T>(url: string, data?: unknown, config?: BarRequestConfig): Promise<T> {
    return http.put(url, data, config) as Promise<T>
  },
  delete<T>(url: string, params?: Record<string, unknown>, config?: BarRequestConfig): Promise<T> {
    return http.delete(url, { ...config, params }) as Promise<T>
  },
  upload<T>(url: string, formData: FormData, config?: BarRequestConfig): Promise<T> {
    return http.post(url, formData, {
      ...config,
      headers: { ...(config?.headers || {}), 'Content-Type': 'multipart/form-data' }
    }) as Promise<T>
  },
  async download(url: string, params?: Record<string, unknown>, fallbackFilename = 'export.xlsx'): Promise<void> {
    const res = (await http.get(url, {
      params,
      responseType: 'blob',
      timeout: 60000
    })) as unknown as { data: Blob; headers: Record<string, string> }
    const disposition = res.headers?.['content-disposition'] || ''
    let filename = fallbackFilename
    const utf8Match = disposition.match(/filename\*=UTF-8''([^;]+)/i)
    const plainMatch = disposition.match(/filename="?([^";]+)"?/i)
    if (utf8Match?.[1]) {
      filename = decodeURIComponent(utf8Match[1])
    } else if (plainMatch?.[1]) {
      try {
        filename = decodeURIComponent(plainMatch[1])
      } catch {
        filename = plainMatch[1]
      }
    }
    const blobUrl = URL.createObjectURL(res.data)
    const link = document.createElement('a')
    link.href = blobUrl
    link.download = filename
    document.body.appendChild(link)
    link.click()
    link.remove()
    setTimeout(() => URL.revokeObjectURL(blobUrl), 2000)
  }
}

export default request
