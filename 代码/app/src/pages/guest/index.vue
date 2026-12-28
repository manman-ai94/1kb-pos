<script setup lang="ts">
// 6.2 客人端：客人扫桌上的码进来，不用登录。地址 pages/guest/index?t=桌码。界面是原型的客人端（v62/views/GuestView），数据是后端的（v62/live.ts 的"客人端"）。
import { onHide, onLoad, onShow, onUnload } from '@dcloudio/uni-app'
import Shell from '@/v62/Shell.vue'
import { enterGuest, refreshGuest, live } from '@/v62/live'
import { initNetworkMonitor, onNetworkRecovered } from '@/utils/network'
import { state } from '@/v62/core'

const top = uni.getSystemInfoSync().statusBarHeight || 0
let token = ''
let guestAlive = false
let refreshing = false
let unsubNet: (() => void) | null = null

function refreshGuestSafe() {
  if (!guestAlive || refreshing || !token) return
  refreshing = true
  // 若首屏断网导致菜单为空，网络恢复后重新完整进门；否则轻量刷新客人端数据
  const p = (!live.ready || live.who !== 'guest' || !Array.isArray((state as any).menu) || !(state as any).menu.length)
    ? enterGuest(token)
    : refreshGuest()
  Promise.resolve(p).catch(() => {}).finally(() => { refreshing = false })
}

function bindNet() {
  initNetworkMonitor()
  guestAlive = true
  if (!unsubNet) {
    unsubNet = onNetworkRecovered(() => { refreshGuestSafe() })
  }
}

function unbindNet() {
  guestAlive = false
  if (unsubNet) { unsubNet(); unsubNet = null }
}

onLoad((q: any) => {
  // 小程序码扫进来的桌码在 scene 里，普通链接在 t 里
  token = String((q && (q.t || (q.scene ? decodeURIComponent(q.scene) : ''))) || '')
  bindNet()
  enterGuest(token)
})
onShow(() => {
  bindNet()
  if (live.ready && live.who === 'guest') refreshGuestSafe()
})
onHide(unbindNet)
onUnload(unbindNet)
</script>

<template>
  <Shell :top="top" />
</template>
