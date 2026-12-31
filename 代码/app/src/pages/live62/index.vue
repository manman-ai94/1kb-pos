<script setup lang="ts">
// 6.2 的真页面：原型的界面、后端的真数据（v62/live.ts）。
// 0.6.3：等"我是谁"取到、角色和落在哪一格定下来（live.ready）再画界面。以前一进来先按默认的店员版画一帧再换成老板版，
// 底栏"看板""桌台"会同时亮一下；取"我是谁"失败还被吞掉，断网、后端重启时老板会被进成一张空的店员页。
import { ref } from 'vue'
import { onHide, onShareAppMessage, onShow, onUnload } from '@dcloudio/uni-app'
import Shell from '@/v62/Shell.vue'
import * as Api from '@/api/bar'
import { clearSession, getSession, me, view } from '@/utils/session'
import { applyKeepScreenOn } from '@/utils/devicePrefs'
import { initNetworkMonitor, netState, onNetworkRecovered } from '@/utils/network'
import { live, enterLive, leaveLive, refreshTables, refreshBoard, refreshBossBooks, refreshMore, refreshLive, refreshShift, refreshShopHome, whoNow } from '@/v62/live'
import { state, ui, openOverlay, closeOverlay } from '@/v62/core'
import { openMemberSheet } from '@/v62/logic/member63'

const top = (((uni as any).getWindowInfo ? (uni as any).getWindowInfo() : uni.getSystemInfoSync()).statusBarHeight) || 0
// 进不来的原因（连不上服务器……）。有字就出"重试"，不出界面
const err = ref('')
const booting = ref(false)
// 界面上现在这份数据是不是眼下登着的这个人的。换了账号再进来时，上一个人的界面先不露出来，等这个人的取好了再画
const mine = ref(false)
let timer: any = null
let unsubNet: (() => void) | null = null
let pageAlive = false
let pendingReboot = false
let pollBusy = false
const stop = () => { if (timer) clearInterval(timer); timer = null }
const onLeavePage = () => {
  pageAlive = false
  pendingReboot = false
  stop()
  if (unsubNet) { unsubNet(); unsubNet = null }
}

async function boot() {
  initNetworkMonitor()
  pageAlive = true
  if (!unsubNet) {
    unsubNet = onNetworkRecovered(() => {
      if (!pageAlive) return
      if (booting.value) { pendingReboot = true; return }
      boot()
    })
  }
  applyKeepScreenOn()
  if (booting.value) return
  if (!getSession()) return uni.reLaunch({ url: '/pages/login/index' })
  booting.value = true
  err.value = ''
  mine.value = live.ready && live.who === whoNow()
  try {
    // 凭证真的失效（401、续期也换不了）时，请求那一层会清掉登录并转去登录页，这里接到的是"请重新登录"，不用再管
    await Api.loadMe()
    if (!pageAlive) return
    // 1.5.3 #1：每次回到前台刷新 me 后同步门店自动清台与超时取消开关，避免设置页改完回台沿用旧状态误清台
    ;(state as any).autoClearAfterPay = !!(me as any).autoClearAfterPay
    if ((me as any).unpaidCancelMinutes != null) {
      ;(state as any).unpaidCancelMinutes = Number((me as any).unpaidCancelMinutes)
    }
    if (me.mustChangePassword) {
      uni.reLaunch({ url: '/pages/password/index?first=1' })
      return
    }
    if (!live.ready || live.who !== whoNow()) await enterLive() // 第一次进来，或者换了账号
    else {
      // 0.9.10 切回前台仅刷当前停留的页签，避免停在看板时误刷整张桌台导致掉帧
      const tab = (state as any).tab
      if (tab === 'dashboard' && (state as any).role === 'boss') {
        if (view.boardData) refreshBoard().catch(() => {})
        refreshLive().catch(() => {})
      } else if (tab === 'tables') {
        refreshTables().catch(() => {})
      } else if (tab === 'workbench') {
        refreshMore().catch(() => {})
        refreshShopHome().catch(() => {})
        if ((state as any).role === 'boss' && view.boardData) refreshBossBooks().catch(() => {})
        refreshLive().catch(() => {})
        uni.$emit('bar-orphan-reload', { expand: false })
      } else if (tab === 'more') {
        refreshMore().catch(() => {})
        refreshLive().catch(() => {})
        uni.$emit('bar-mine-show')
      } else {
        refreshLive().catch(() => {})
      }
    }
    if (!pageAlive) return
    mine.value = true
    try {
      const eodDirty = uni.getStorageSync('bar_eod_shift_dirty')
      if (eodDirty) {
        uni.removeStorageSync('bar_eod_shift_dirty')
        refreshShift().catch(() => {})
        if (view.boardData && (state as any).tab !== 'dashboard') refreshBoard().catch(() => {})
      }
    } catch (_) {}
    consumeEodJumpIntent()
  } catch (e: any) {
    if (e && e.code === 401) return
    // 连不上服务器、后端正在重启、后端报错：登录不清。还没进来的（或者换了账号、这个人的还没取到）给一个重试；
    // 已经在自己的界面里的接着用，下面照常把定时刷新开起来（网好了它自己会取到）
    if (!mine.value) { err.value = (e && e.code === -1) || !e || !e.message ? '连不上服务器，可能是网络断了或者系统正在更新' : e.message; return }
  } finally {
    booting.value = false
    if (pendingReboot && pageAlive) {
      pendingReboot = false
      setTimeout(() => { if (pageAlive) boot() }, 0)
    }
  }
  if (!pageAlive) return
  stop()
  // 顶部任务（客人扫码加单、呼叫、取酒、邻桌赠酒）每 5 秒取一次，停在哪一格都取（只是一个很轻的接口）；
  // 别人开的台、收的钱：停在桌台页、没开着面板时每 15 秒取一次整张桌台图（它里面也会顺带取任务）；
  // 弱网在途请求未完成时跳过本拍防堆积；断网态降频至 30 秒轻探一次防系统漏发事件造成假离线锁死
  let tick = 0
  timer = setInterval(() => {
    tick++
    if (pollBusy || live.busy || (state as any).role === 'guest') return
    if (!netState.online) {
      if (tick % 6 !== 0) return
      pollBusy = true
      refreshLive().catch(() => {}).finally(() => { pollBusy = false })
      return
    }
    const onTables = (state as any).tab === 'tables' && !(state as any).subScreen && !ui.overlay
    pollBusy = true
    const req = (tick % 3 === 0 && onTables) ? refreshTables() : refreshLive()
    req.catch(() => {}).finally(() => { pollBusy = false })
  }, 5000)
}
const relogin = () => { leaveLive(); clearSession(); uni.reLaunch({ url: '/pages/login/index' }) }
function consumeEodJumpIntent() {
  try {
    const raw: any = uni.getStorageSync('bar_eod_jump_intent')
    if (!raw || typeof raw !== 'object') return
    uni.removeStorageSync('bar_eod_jump_intent')
    if (raw.ts && Date.now() - Number(raw.ts) > 60000) return
    const s = state as any
    if (raw.type === 'approvals') {
      closeOverlay()
      s.subScreen = 'approvals'
    } else if (raw.type === 'clear_board') {
      s.subScreen = null
      openOverlay('WorkClearBoardModal', {})
    } else if (raw.type === 'orders') {
      closeOverlay()
      s.subScreen = 'orders'
      refreshTables().catch(() => {})
    } else if (raw.type === 'tables') {
      closeOverlay()
      s.subScreen = null
      s.tab = 'tables'
      refreshTables().catch(() => {})
    } else if (raw.type === 'workbench') {
      closeOverlay()
      s.subScreen = null
      s.tab = 'workbench'
      refreshMore().catch(() => {})
      refreshLive().catch(() => {})
      uni.$emit('bar-orphan-reload', { expand: true })
    } else if (raw.type === 'member_list') {
      closeOverlay()
      s.subScreen = null
      openMemberSheet()
    }
  } catch (_) {}
}
onShow(boot)
onHide(onLeavePage)
onUnload(onLeavePage)
// 开启小程序右上角「转发给朋友」（仅分享登录入口，不带当前登录态）
onShareAppMessage(() => ({
  title: '1Kb 酒吧收银',
  path: '/pages/login/index',
}))
</script>

<template>
  <Shell v-if="live.ready && mine && !err" :top="top" />
  <view v-else style="height:100vh;background:#060609;display:flex;flex-direction:column;align-items:center;justify-content:center;padding:0 40px;" data-qa="live-boot">
    <template v-if="err">
      <text style="font-size:14px;color:#F3F4F8;text-align:center;line-height:1.6;">{{ err }}</text>
      <view style="margin-top:22px;padding:11px 34px;border-radius:999px;background:#E5E8F0;color:#060609;font-size:13px;font-weight:600;" data-qa="live-retry" @click="boot()">重试</view>
      <!-- 重试也进不来的（比如这个账号的店已经不在了）：给一条出路，退出去重新登录 -->
      <text style="margin-top:18px;font-size:12px;color:#8E93A4;text-decoration:underline;" data-qa="live-relogin" @click="relogin()">换个账号登录</text>
    </template>
    <text v-else style="font-size:12px;color:#6A6E80;">正在进入…</text>
  </view>
</template>
