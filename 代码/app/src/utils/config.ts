// 后端的地址。开发时读 .env.development；上线时在打包配置里换成正式地址。
let base: string = (import.meta.env.VITE_API_BASE as string) || 'http://127.0.0.1:48080/admin-api'
// #ifdef H5
// 网页实时评审台（studio-live.html iframe 内）或本机局域网手机真机直连（dev 模式）：默认走代理 /tiyan-api 直连体验服真数据，
// 与微信体验版小程序 100% 同库实时同步；仅在评审台顶栏主动切到「本机开发库」时才连 .env.development 的本机地址。
// 小程序构建（MP-WEIXIN）时本段完整剔除，零影响。
if (
  import.meta.env.DEV &&
  typeof window !== 'undefined' &&
  (window.self !== window.top ||
    (window.location &&
      window.location.hostname !== 'localhost' &&
      window.location.hostname !== '127.0.0.1'))
) {
  try {
    base = window.localStorage.getItem('bar:studioApi') === 'local' ? base : '/tiyan-api'
  } catch (e) {
    base = '/tiyan-api'
  }
}
// #endif
export const API_BASE: string = base
