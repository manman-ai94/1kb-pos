// 跟后端说话的唯一入口：自动带上登录凭证和店铺编号；凭证过期时自动换新的，换不了就回登录页。
// 碰到业务错误（权限被关、模块被关、折扣深度被调……）顺手让"我是谁"过一会儿重取（session.ts 的 markStale），
// 界面在下一次碰壁后自己跟着变。
// 传照片（utils/upload.ts）走 uni.uploadFile，不走这里，但用这里导出的三样：请求头（authHeader）、换凭证（refresh）、
// 把后端回的包换成数据或报错（unwrap），所以登录、续期、退回登录页、碰壁重取"我是谁"这几件事两边一个样。
import { API_BASE } from './config'
import { clearSession, getSession, markStale, sessionGen, setTokens } from './session'

export class ApiError extends Error {
  code: number
  constructor(code: number, message: string) {
    super(message)
    this.code = code
  }
}

type Method = 'GET' | 'POST' | 'PUT' | 'DELETE'

/** "我是谁"自己的接口：它出错不再去重取"我是谁"，免得来回取 */
const ME_PATH = '/bar/shop/me'

/** 带登录凭证和店铺编号的请求头。没登录是空的。传照片也用它（不带 Content-Type：上传要用自己的） */
export function authHeader(): Record<string, string> {
  const session = getSession()
  if (!session) return {}
  return { Authorization: 'Bearer ' + session.accessToken, 'tenant-id': String(session.tenantId) }
}

/** 现在存着的登录凭证（没登录是空）。请求发出去时记一下用的是哪个，回来 401 时好知道别人是不是已经换过新的了 */
export const tokenNow = () => { const s = getSession(); return s ? s.accessToken : '' }

function send(method: Method, path: string, data: any, withAuth: boolean): Promise<any> {
  const header: Record<string, string> = { 'Content-Type': 'application/json', ...(withAuth ? authHeader() : {}) }
  return new Promise((resolve, reject) => {
    uni.request({
      url: API_BASE + path,
      method,
      data,
      header,
      success: (res) => resolve(res.data),
      fail: () => reject(new ApiError(-1, '连不上服务器'))
    })
  })
}

/**
 * 凭证过期了，用续期凭证换一对新的。只换存着的凭证，"我是谁"不动。换上了回 true，调的人拿新凭证再发一次。
 * gen：发这个请求时是第几个登录的人（sessionGen()）。已经换了人就不换、不重发（不能拿新登录的人的凭证去做上一个人的事）
 */
export function refresh(gen: number): Promise<boolean> {
  // 单飞：一进页面好几个接口一起发，凭证过期时它们同时回 401。以前各换各的——第一个换成功以后续期凭证就作废了，
  // 后面几个拿着作废的去换、换不了，就把人踢回登录页。现在同一时刻只换一次，其余的等这一次的结果，再拿新凭证重发（0.6.3）
  if (refreshing && refreshing.gen === gen) return refreshing.p
  const p = doRefresh(gen).finally(() => { if (refreshing && refreshing.p === p) refreshing = null })
  refreshing = { gen, p }
  return p
}
let refreshing: { gen: number; p: Promise<boolean> } | null = null

/**
 * 真去换一次。回 true 是换上了；回 false 是后端明说换不了（续期凭证也过期了、被作废了）或者已经换了人。
 * 连不上服务器（断网、后端正在重启）不是"换不了"：照样抛出"连不上服务器"，调的人不会因此把登录清掉
 */
async function doRefresh(gen: number): Promise<boolean> {
  const session = getSession()
  if (gen !== sessionGen() || !session?.refreshToken) return false
  const json = await send('POST', '/system/auth/refresh-token?refreshToken=' + encodeURIComponent(session.refreshToken), undefined, true)
  // 回来的不是后端正常的包（网关的报错页、空的），或者后端自己出了错（5xx）：算"连不上"，不算"换不了"，登录不清
  if (!json || typeof json.code !== 'number' || (json.code >= 500 && json.code < 600)) throw new ApiError(-1, '连不上服务器')
  if (json.code !== 0) return false
  // 换的这一会儿已经换了人（退出、重新登录）：这对凭证是上一个人的，不要
  if (gen !== sessionGen()) return false
  setTokens(json.data.accessToken, json.data.refreshToken)
  return true
}

/**
 * 后端回的包（{ code, data, msg }）换成数据；不是 0 就抛 ApiError。凭证换过一次（refresh）还是 401 才交给这里：
 * - 401：退回登录页（请求在路上时已经换了人就不退：不能把新登录的人退回去）
 * - 别的业务错误（后端回了错误码）：权限、开通情况可能变了，"我是谁"过一会儿重取
 * gen：发请求时是第几个登录的人；path：接口地址（认出是不是"我是谁"自己）；withAuth：是不是带了登录凭证
 */
export function unwrap<T>(json: any, path: string, gen: number, withAuth = true): T {
  if (withAuth && json?.code === 401) {
    if (gen === sessionGen()) {
      clearSession()
      uni.reLaunch({ url: '/pages/login/index' })
    }
    throw new ApiError(401, '请重新登录')
  }
  if (!json || json.code !== 0) {
    if (withAuth && typeof json?.code === 'number' && path.split('?')[0] !== ME_PATH) markStale()
    throw new ApiError(json?.code ?? -1, json?.msg || '出错了')
  }
  return json.data as T
}

export async function request<T = any>(method: Method, path: string, data?: any, opts: { auth?: boolean } = {}): Promise<T> {
  const withAuth = opts.auth !== false
  const gen = sessionGen()
  const used = withAuth ? tokenNow() : ''
  let json = await send(method, path, data, withAuth)
  if (withAuth && json?.code === 401) {
    // 这个请求在路上的时候，别的请求已经把凭证换成新的了：不用再换，直接拿新的重发
    const swapped = gen === sessionGen() && !!tokenNow() && tokenNow() !== used
    if (swapped || (await refresh(gen))) json = await send(method, path, data, true)
  }
  return unwrap<T>(json, path, gen, withAuth)
}
