<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 对照页（只在本机用来跟 Gemini 原型并排比，不进导航，上传前从 pages.json 拿掉）：原型的演示数据、原型的假状态栏。
// 网页版里把数据和所有函数挂在 window.__v62 上，名字跟原型里的一样（__v62.switchRole('boss')、__v62.openTableDetail('A1')），
// 核对脚本（界面稿/6.2-终极重画/并排对比/量/）靠它在两边做同样的事再逐项比。
import { onMounted } from 'vue'
import Shell from './Shell.vue'
import { leaveLive } from './live'
import * as core from './core'
import * as tables from './logic/tables'
import * as tables63 from './logic/tables63'
import * as ordering from './logic/ordering'
import * as checkout from './logic/checkout'
import * as orders from './logic/orders'
import * as boss from './logic/boss'
import * as more from './logic/more'
import * as lockers from './logic/lockers'
import * as guest from './logic/guest'
import * as board63 from './logic/board63'
// 网页版里画原型的假状态栏、假胶囊（跟原型并排比用）；小程序、App 里是系统和微信自己的，只让出状态栏的高
let fake = false
let top = 0
// #ifdef H5
fake = true
// #endif
// #ifndef H5
top = uni.getSystemInfoSync().statusBarHeight || 0
// #endif
const ALL = { ...core, ...tables, ...tables63, ...ordering, ...checkout, ...orders, ...boss, ...more, ...lockers, ...guest, ...board63 }
onMounted(() => {
  leaveLive() // 刚从真数据页过来的话，把原型的演示数据放回去
  // 小程序里：挂在 getApp() 上，自动化脚本用 evalApp 调（getApp().__v62.switchRole('boss')）
  try { (getApp() as any).__v62 = ALL } catch (e) {}
  // #ifdef H5
  // 对照页用跟原型同一份字体（原型是从 Google Fonts 现取的 Outfit 和思源宋体），不然字宽会差一两个像素
  if (!document.getElementById('v62-fonts')) {
    const l = document.createElement('link')
    l.id = 'v62-fonts'
    l.rel = 'stylesheet'
    l.href = 'https://fonts.googleapis.com/css2?family=Noto+Sans+SC:wght@300;400;500;600;700&family=Noto+Serif+SC:wght@500;600;700&family=Outfit:wght@400;500;600;700&display=swap'
    document.head.appendChild(l)
  }
  ;(window as any).__v62 = ALL
  // 并排对比页（界面稿/6.2-终极重画/并排对比/live.html，本机 8766）把我们这页放在框里，隔着框发"做哪个场景"过来
  window.addEventListener('message', (ev) => {
    if (ev.origin !== 'http://localhost:8766' || !ev.data || typeof ev.data.v62 !== 'string') return
    const F = (window as any).__v62
    const R = () => {}
    const item = (tid: string, i: number) => F.state.tables.find((t: any) => t.id === tid).subBills[0].items[i].uid
    if (ev.data.reset) { const o = JSON.parse(ev.data.reset); Object.keys(F.state).forEach((k) => { if (!(k in o)) delete F.state[k] }); Object.assign(F.state, o); F.closeOverlay() }
    new Function('F', 'state', 'R', 'item', ev.data.v62)(F, F.state, R, item)
  })
  ;(window as any).__v62snap = JSON.stringify(core.state)
  // #endif
})
</script>

<template>
  <Shell :fake="fake" :top="top" />
</template>
