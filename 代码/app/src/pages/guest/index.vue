<script setup lang="ts">
// 6.2 客人端：客人扫桌上的码进来，不用登录。地址 pages/guest/index?t=桌码。界面是原型的客人端（v62/views/GuestView），数据是后端的（v62/live.ts 的"客人端"）。
import { onLoad, onShow } from '@dcloudio/uni-app'
import Shell from '@/v62/Shell.vue'
import { enterGuest, refreshGuest, live } from '@/v62/live'

const top = uni.getSystemInfoSync().statusBarHeight || 0
let token = ''
onLoad((q: any) => {
  // 小程序码扫进来的桌码在 scene 里，普通链接在 t 里
  token = String((q && (q.t || (q.scene ? decodeURIComponent(q.scene) : ''))) || '')
  enterGuest(token)
})
onShow(() => { if (live.ready && live.who === 'guest') refreshGuest().catch(() => {}) })
</script>

<template>
  <Shell :top="top" />
</template>
