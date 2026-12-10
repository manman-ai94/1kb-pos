<script setup lang="ts">
// 6.2 的真页面：原型的界面、后端的真数据（v62/live.ts）。本机先用这个地址试，一块块接完以后顶替 pages/home；接完之前不上传。
import { onHide, onShow, onUnload } from '@dcloudio/uni-app'
import Shell from '@/v62/Shell.vue'
import * as Api from '@/api/bar'
import { getSession } from '@/utils/session'
import { live, enterLive, refreshTables, refreshLive, whoNow } from '@/v62/live'
import { state, ui } from '@/v62/core'

const top = uni.getSystemInfoSync().statusBarHeight || 0
let timer: any = null
const stop = () => { if (timer) clearInterval(timer); timer = null }
onShow(async () => {
  if (!getSession()) return uni.reLaunch({ url: '/pages/login/index' })
  await Api.loadMe().catch(() => {})
  if (!live.ready || live.who !== whoNow()) await enterLive() // 第一次进来，或者换了账号
  else refreshTables().catch(() => {})
  stop()
  // 顶部任务（客人扫码加单、呼叫、取酒、邻桌赠酒）每 5 秒取一次，停在哪一格都取（只是一个很轻的接口）；
  // 别人开的台、收的钱：停在桌台页、没开着面板时每 15 秒取一次整张桌台图（它里面也会顺带取任务）
  let tick = 0
  timer = setInterval(() => {
    tick++
    if (live.busy || (state as any).role === 'guest') return
    const onTables = (state as any).tab === 'tables' && !(state as any).subScreen && !ui.overlay
    if (tick % 3 === 0 && onTables) refreshTables().catch(() => {})
    else refreshLive().catch(() => {})
  }, 5000)
})
onHide(stop)
onUnload(stop)
</script>

<template>
  <Shell :top="top" />
</template>
