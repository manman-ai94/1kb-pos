// 登录以后的首页在哪。小程序包里只有新界面（pages/live62），老的首页（pages/home，现在只有平板横屏在用）不编进去，
// 所以小程序直接去 live62；网页版、App 照旧先到 pages/home（手机它会自己转去 live62，平板留在老首页）。0.6.0-Prep 加的
let url = '/pages/home/index'
// #ifdef MP-WEIXIN
url = '/pages/live62/index'
// #endif
// #ifdef H5
if (
  typeof window !== 'undefined' &&
  (window.self !== window.top || Math.min(window.innerWidth || 0, window.innerHeight || 0) < 600)
) {
  url = '/pages/live62/index'
}
// #endif
export const HOME_URL = url
