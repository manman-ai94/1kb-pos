// 手机上从"更多"点进去的几页（我的、我的业绩、存酒、记账、业绩）共用的两件小事。页面的样子见 App.vue 里 sub- 开头的那一段
import * as Api from '@/api/bar'
import { measure } from '@/utils/device'
import { getSession, me } from '@/utils/session'
import { HOME_URL } from '@/utils/home'

/** 返回。没有上一页（网页版直接打开了这一页的地址）就回首页 */
export const backHome = () => uni.navigateBack({ fail: () => uni.reLaunch({ url: HOME_URL }) })

/**
 * 页面每次露出来（onShow）先做的几件事：没登录的送回登录页；重新量一下屏幕；
 * "我是谁"还没取到过（网页版在这一页上刷新了）就取一次，平常是首页取好的，这里不重取。
 * 回 false 就是已经送去登录页了，这一页不用再往下做
 */
export const enterSub = () => {
  if (!getSession()) {
    uni.reLaunch({ url: '/pages/login/index' })
    return false
  }
  measure()
  if (!me.loaded) Api.loadMe().catch(() => {})
  return true
}
