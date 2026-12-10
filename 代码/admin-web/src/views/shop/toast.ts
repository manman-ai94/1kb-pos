// 店铺后台自己的提示条，和"现在是不是在店铺后台里"的判断（收尾时加）。
// 店铺的人在店铺后台里，接口报错不能弹底座自带的白色通知、白色消息框（CLAUDE.md："不要让用户看到底座自带的任何界面"）：
// config/axios/service.ts 碰上不带 silent 的请求出错时（列表上的开关、加分类、加区域、取数失败、断网、服务器出错），
// 在店铺后台里改用这里的提示条；登录失效时不弹底座的"重新登录"框，直接回我们自己的登录页（/login?expired=1，登录页写"登录已失效"）。
// 面板里的错照旧写在各自面板的红字里（那些请求带 silent，不走这里）。
// 样子照店铺后台的玻璃块（shop.scss 的 .glass）：深色半透明、细边，前面一个红点表示出错；屏幕上方正中，3 秒后自己淡出。
// 这个文件不引用别的模块：service.ts 引用它，而 guard.ts 又（经过接口）引用 service.ts，免得绕成一个圈。

/** 记在浏览器里的身份（跟 guard.ts 的 KIND_KEY 是同一个）：platform 平台管理员，shop 店铺的人 */
const KIND_KEY = 'barpos-kind'
/** 提示条留多久 */
const SHOW_MS = 3000

/**
 * 现在是不是在店铺后台里：店铺的人（不管在哪一页），或者开着店铺后台的页面（平台进店也算）。
 * 看浏览器地址，不看路由：刷新页面时第一个出错的请求发生在路由走完第一跳之前，那时路由上还是"/"
 */
export const inShopUi = (): boolean => {
  let kind: string | null = null
  try {
    kind = localStorage.getItem(KIND_KEY)
  } catch {
    // 取不到就只看地址
  }
  const path = window.location.pathname
  return kind === 'shop' || path === '/shop' || path.startsWith('/shop/')
}

let box: HTMLDivElement | null = null
let label: HTMLSpanElement | null = null
let timer: ReturnType<typeof setTimeout> | undefined

const mount = () => {
  box = document.createElement('div')
  box.setAttribute('role', 'alert')
  Object.assign(box.style, {
    position: 'fixed',
    top: '22px',
    left: '50%',
    zIndex: '3000',
    maxWidth: 'min(560px, calc(100vw - 32px))',
    padding: '11px 18px',
    borderRadius: '14px',
    background: 'rgba(38, 38, 42, 0.94)',
    webkitBackdropFilter: 'blur(22px) saturate(160%)',
    backdropFilter: 'blur(22px) saturate(160%)',
    border: '0.5px solid rgba(255, 255, 255, 0.12)',
    boxShadow: '0 14px 36px rgba(0, 0, 0, 0.5), 0 2px 6px rgba(0, 0, 0, 0.3)',
    color: '#f3f3f5',
    fontFamily: "-apple-system, BlinkMacSystemFont, 'PingFang SC', 'HarmonyOS Sans SC', 'MiSans', 'Microsoft YaHei', sans-serif",
    fontSize: '14px',
    lineHeight: '20px',
    display: 'flex',
    alignItems: 'center',
    gap: '10px',
    pointerEvents: 'none',
    opacity: '0',
    transform: 'translate(-50%, -6px)',
    transition: 'opacity 0.18s ease, transform 0.18s ease'
  })
  const dot = document.createElement('span')
  Object.assign(dot.style, { width: '7px', height: '7px', borderRadius: '50%', background: '#ff6b57', flex: 'none' })
  label = document.createElement('span')
  box.append(dot, label)
  document.body.appendChild(box)
}

/** 在屏幕上方正中出一行字，3 秒后自己淡出；同时只有一条，新的换掉旧的 */
export const shopToast = (text: string) => {
  if (!text) return
  if (!box || !label || !box.isConnected) mount()
  label!.textContent = text
  box!.style.opacity = '1'
  box!.style.transform = 'translate(-50%, 0)'
  if (timer) clearTimeout(timer)
  timer = setTimeout(() => {
    if (!box) return
    box.style.opacity = '0'
    box.style.transform = 'translate(-50%, -6px)'
  }, SHOW_MS)
}
