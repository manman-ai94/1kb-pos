<!--
  店铺后台的外框：左边悬浮导航，右边是各个页面。
  "我是谁"由门禁（guard.ts）每次换页之前取好，放在 shopMe 里，这里 provide 给各页（inject('shopMe')）。
  导航上只放这个人能进的页（guard.ts 的 allows，跟门禁同一个算法）；左下角写岗位名，平台进店写"平台 · 只读"。
  左下角右边是"改密码"和"退出"两行小字（改密码 2026-12-01 加，小事 3）：改密码去 /shop/password（自己打开的那种，
  标题"修改密码"，底下是"返回"）；平台的账号（进店只读，或者没进店直接开了店铺后台）只有"退出"，平台的密码不在这里改。
  两行上下排：横着排的话名字只剩三个字宽，"陈老板"都要折行。
-->
<script setup lang="ts">
import './shop.scss'
import { computed, onMounted, provide } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { allows, decide, loadShopMe, logoutShop, PASSWORD_PATH, shopMe, shopPages } from './guard'
import { BRAND } from './brand'

defineOptions({ name: 'ShopLayout' })

const route = useRoute()
const router = useRouter()
const me = shopMe
provide('shopMe', me)

// 导航上每一页的图标。页的顺序、名字、谁能进，都写在 router/modules/remaining.ts 里 /shop 下面
const ICONS: Record<string, string> = {
  '/shop/menu': 'M5 6h14M5 12h14M5 18h9',
  '/shop/tables': 'M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM13 13h7v7h-7z',
  '/shop/staff': 'M9 11a3.5 3.5 0 1 0 0-7 3.5 3.5 0 0 0 0 7zM3 20a6 6 0 0 1 12 0M16 4.5a3.5 3.5 0 0 1 0 6.5M18 14.5a6 6 0 0 1 3 5.5',
  '/shop/promo': 'M4 9V6a1 1 0 0 1 1-1h14a1 1 0 0 1 1 1v3a3 3 0 0 0 0 6v3a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1v-3a3 3 0 0 0 0-6zM14 5v14',
  '/shop/commission': 'M6 18L18 6M7.5 9.5a2 2 0 1 0 0-4 2 2 0 0 0 0 4zM16.5 18.5a2 2 0 1 0 0-4 2 2 0 0 0 0 4z',
  '/shop/settings': 'M12 9a3 3 0 1 0 0 6 3 3 0 0 0 0-6zM4 12h2M18 12h2M12 4v2M12 18v2'
}
const NAV = computed(() => shopPages().filter((p) => allows(me.value, p.need)))

// 左下角那个人下面的一行：岗位名（店主写"店主"），平台进店写"平台 · 只读"
const role = computed(() => {
  if (me.value.readOnly) return '平台 · 只读'
  if (me.value.owner) return '店主'
  return me.value.perms?.positionName || ''
})

onMounted(async () => {
  // 标题用的思源宋体。开发阶段先从 Google 字体加载；上线前要换成自己托管的字体文件（国内打不开 Google）
  if (!document.getElementById('shop-font')) {
    const link = document.createElement('link')
    link.id = 'shop-font'
    link.rel = 'stylesheet'
    link.href = 'https://fonts.googleapis.com/css2?family=Noto+Serif+SC:wght@400;500;600;700&display=swap'
    document.head.appendChild(link)
  }
  // 门禁进页面之前已经取过；万一那一下没取到（断网，门禁先放行了），这里再取一次，取到了再按门禁的规矩看这一页能不能待
  if (!me.value.shopId) {
    await loadShopMe().catch(() => undefined)
    const go = me.value.shopId ? decide(me.value, route) : true
    if (go !== true) await router.replace(go)
  }
  if (me.value.shopName) document.title = `${me.value.shopName} · 店铺后台`
})
</script>

<template>
  <div class="shop">
    <nav class="side glass">
      <div class="side-brand">
        <span class="side-mark silver" aria-hidden="true">{{ me.shopName.slice(0, 1) }}</span>
        <div>
          <div class="side-name">{{ me.shopName }}</div>
          <div class="mute" style="margin-top: 2px; font-size: 12px">店铺后台</div>
        </div>
      </div>
      <router-link v-for="n in NAV" :key="n.path" :to="n.path" class="side-link tap" :class="{ 'is-on': route.path.startsWith(n.path) }">
        <svg aria-hidden="true" width="20" height="20" viewBox="0 0 24 24" fill="none" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round"><path :d="ICONS[n.path] || ''" /></svg>
        {{ n.title }}
      </router-link>
      <div class="side-foot">
        <img src="/brand/logo-small.svg" alt="1Kb" />
        <span>{{ BRAND.sloganParts.join(' ') }}</span>
      </div>
      <div class="side-user">
        <span class="avatar" aria-hidden="true">{{ me.nickname.slice(0, 1) }}</span>
        <div style="flex: 1; min-width: 0">
          <div style="font-size: 14px; font-weight: 600">{{ me.nickname }}</div>
          <div v-if="role" class="mute" style="font-size: 12px">{{ role }}</div>
        </div>
        <div class="sl-acts">
          <router-link v-if="!me.readOnly && !me.platform" :to="PASSWORD_PATH" class="sl-act mute tap">改密码</router-link>
          <a class="sl-act mute tap" @click="logoutShop">退出</a>
        </div>
      </div>
    </nav>
    <main class="main"><router-view /></main>
  </div>
</template>

<style lang="scss" scoped>
// 左下角右边的"改密码""退出"：跟原来的"退出"一样的小字、最淡的颜色，靠右上下排；只有一行（平台进店）时上下居中。
// 类名带 sl- 前缀，免得跟底座的全局样式撞
.sl-acts {
  flex: none;
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 2px;
}
.sl-act {
  font-size: 12px;
  line-height: 17px;
  white-space: nowrap;
}
</style>
