<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 客人端小程序的酒单页：照 Gemini 原型 renderGuestView() 原样搬的（结构、类名、文字都不改）。
import { live } from '../live'
import { computed, getCurrentInstance, nextTick, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { state as _state, fmt } from '../core'
import { img } from '@/utils/format'
import {
  guestCartTotals,
  guestMenuQty as _guestMenuQty,
  openGuestDrinkDetailModal,
  guestAddCart,
  guestSubCartDefault,
  guestPayCart,
  openGuestTableBillModal,
  openGuestLockerModal,
  openGuestCallModal,
  openFlavorRadarModal,
  openCrossTableGiftModal
} from '../logic/guest'

const state = _state as any
// 逻辑文件不做类型检查，这两个函数回来的数在这里说明一下是数字
const guestMenuQty = _guestMenuQty as (menuId: string) => number

// 原型里分类是写死的；真数据用店里酒单自己的分类（过滤空分类及客人端不展示的「团购」）
const cats = computed<string[]>(() => {
  if (!live.on) return ['全部', '特调', '整瓶', '小食']
  const nonGrp = (state.menu || []).filter((m: any) => !m.isGroupPkg)
  const valid = (state.menuCats || []).filter((c: string) => c !== '团购' && nonGrp.some((m: any) => m.cat === c))
  return ['全部', ...valid]
})
watch(cats, (arr) => {
  if (!arr.includes(state.guestCategory)) state.guestCategory = '全部'
}, { immediate: true })
function abvDots(v: any): string {
  const n = Math.max(0, Math.min(5, Math.round(Number(v) || 0)))
  return '●'.repeat(n) + '○'.repeat(5 - n)
}
const brokenIcons = reactive<Record<string, boolean>>({})
function markIconBroken(url: string) {
  if (url) brokenIcons[url] = true
}

function catMetaOf(cat: string): { iconUrl: string; displayMode: number } {
  const map = (state as any).menuCatMeta
  const hit = map && Object.prototype.hasOwnProperty.call(map, cat) ? map[cat] : null
  if (hit) {
    const dm = Number(hit.displayMode || 1)
    return { iconUrl: String(hit.iconUrl || ''), displayMode: dm >= 1 && dm <= 4 ? dm : 1 }
  }
  return { iconUrl: '', displayMode: live.on ? 1 : 4 }
}

function catIconOf(cat: string): string {
  if (cat === '全部') return ''
  const u = catMetaOf(cat).iconUrl
  return u && !brokenIcons[u] ? u : ''
}

const realCats = computed<string[]>(() => cats.value.filter((c) => c !== '全部'))

// 1.5.0 #14/#15：客人端按分类分组渲染，每个分类独立支持图标与 4 种展示布局（1=小图 2=商品大图 3=两列图 4=无图）
const guestSections = computed(() => {
  const allDrinks = (state.menu || []).filter((m: any) => !m.isGroupPkg)
  const targetCats = state.guestCategory === '全部' ? realCats.value : [state.guestCategory]
  const secs = targetCats
    .map((cat, idx) => {
      const meta = catMetaOf(cat)
      const items = allDrinks
        .filter((m: any) => m.cat === cat)
        .sort((a: any, b: any) => (b.featured ? 1 : 0) - (a.featured ? 1 : 0))
      return {
        cat,
        idx,
        anchorId: 'guest-sec-' + idx,
        iconUrl: meta.iconUrl,
        displayMode: meta.displayMode,
        items,
      }
    })
    .filter((s) => s.items.length > 0)
  if (state.guestCategory === '全部') {
    const known = new Set(realCats.value)
    const uncat = allDrinks
      .filter((m: any) => !known.has(m.cat))
      .sort((a: any, b: any) => (b.featured ? 1 : 0) - (a.featured ? 1 : 0))
    if (uncat.length) {
      secs.push({
        cat: '其他',
        idx: secs.length,
        anchorId: 'guest-sec-' + secs.length,
        iconUrl: '',
        displayMode: live.on ? 1 : 4,
        items: uncat,
      })
    }
  }
  return secs
})

const guestSecTops = ref<{ cat: string; top: number }[]>([])
const guestScrollActiveCat = ref<string>('')
const guestScrollTarget = ref<string>('')
let guestMeasureTimer: any = null
let guestMeasureSeq = 0
let guestScrollLockUntil = 0
const inst = getCurrentInstance()

function scheduleMeasureSections() {
  if (guestMeasureTimer) { clearTimeout(guestMeasureTimer); guestMeasureTimer = null }
  nextTick(() => {
    guestMeasureTimer = setTimeout(() => {
      guestMeasureTimer = null
      measureSections()
    }, 120)
  })
}

function measureSections() {
  const seq = ++guestMeasureSeq
  const secs = guestSections.value
  if (!secs.length) { guestSecTops.value = []; guestScrollActiveCat.value = ''; return }
  const fallback: { cat: string; top: number }[] = []
  let acc = 0
  secs.forEach((s) => {
    fallback.push({ cat: s.cat, top: acc })
    const n = s.items.length
    const bodyH = s.displayMode === 1
      ? n * 98
      : s.displayMode === 2
        ? n * 270
        : s.displayMode === 3
          ? Math.ceil(n / 2) * 194
          : n * 86
    acc += 32 + bodyH + 14
  })
  guestSecTops.value = fallback
  if (!guestScrollActiveCat.value || !secs.some((s) => s.cat === guestScrollActiveCat.value)) {
    guestScrollActiveCat.value = secs[0].cat
  }
  try {
    const q = uni.createSelectorQuery().in(inst && inst.proxy ? inst.proxy : undefined)
    q.select('#guest-menu-scroll').boundingClientRect()
    q.select('#guest-menu-scroll').scrollOffset(() => {})
    q.selectAll('.k63-guest-sec').boundingClientRect()
    q.exec((res: any) => {
      if (seq !== guestMeasureSeq) return
      if (!Array.isArray(res) || !res[0] || !Array.isArray(res[2]) || !res[2].length) return
      const baseTop = Number(res[0].top) || 0
      const scrollTop = Number((res[1] && res[1].scrollTop) || 0)
      const measured: { cat: string; top: number }[] = []
      res[2].forEach((r: any, i: number) => {
        if (secs[i]) measured.push({ cat: secs[i].cat, top: Math.max(0, Math.round((Number(r.top) || 0) - baseTop + scrollTop)) })
      })
      if (measured.length) guestSecTops.value = measured
    })
  } catch (e) {}
}

function isGuestCatSoft(c: string): boolean {
  return state.guestCategory === '全部' && guestScrollActiveCat.value === c
}

function onPickGuestCat(c: string) {
  state.guestCategory = c
  guestScrollActiveCat.value = c === '全部' ? (guestSections.value[0]?.cat || '') : c
  guestScrollLockUntil = Date.now() + 360
  guestScrollTarget.value = ''
  nextTick(() => {
    const first = guestSections.value[0]
    if (first && c !== '全部') guestScrollTarget.value = first.anchorId
  })
}

function onGuestScroll(e: any) {
  if (state.guestCategory !== '全部' || Date.now() < guestScrollLockUntil) return
  const st = Number((e && e.detail && e.detail.scrollTop) || 0)
  const list = guestSecTops.value
  if (!list.length) return
  let active = list[0].cat
  for (let i = 0; i < list.length; i++) {
    if (st + 80 >= list[i].top) active = list[i].cat
    else break
  }
  if (guestScrollActiveCat.value !== active) guestScrollActiveCat.value = active
}

const guestSectionsSig = computed<string>(() =>
  `${state.guestCategory}|` + guestSections.value.map((s) => `${s.cat}:${s.displayMode}:${s.iconUrl}:${s.items.length}`).join('|')
)
onMounted(() => {
  scheduleMeasureSections()
})
onUnmounted(() => {
  guestMeasureSeq++
  if (guestMeasureTimer) { clearTimeout(guestMeasureTimer); guestMeasureTimer = null }
})
watch(guestSectionsSig, () => {
  scheduleMeasureSections()
})

function picOf(m: any): string {
  const raw = m && (m.picUrl || m.image || '')
  return raw ? img(raw) : ''
}
function artCls(m: any, idx: number): string {
  const k = m && m.tone ? (Number(m.tone) % 5) : (idx % 5)
  if (k === 1) return 'k63-ord-art-1'
  if (k === 2) return 'k63-ord-art-2'
  if (k === 3) return 'k63-ord-art-3'
  if (k === 4) return 'k63-ord-art-4'
  return 'k63-ord-art-0'
}
function emblemChar(name: string): string {
  const s = String(name || '').trim()
  return s ? s.slice(0, 1) : '酒'
}
function guestStatusBadge(m: any): string {
  if (!m) return ''
  if (m.soldOut) return m.soldOutReason === 'WINDOW' ? (m.windowText || '暂未开售') : '已售罄'
  if (m.remainQty != null) return `仅剩 ${m.remainQty}`
  return ''
}
const lastDrink = computed(() => state.menu.find((m: any) => m.id === state.lastGuestDrinkId))
const cart = computed(() => guestCartTotals() as { entries: any[]; cnt: number; sum: number })
const cartCnt = computed(() => cart.value.cnt)
const cartSum = computed(() => cart.value.sum)
const shopInfoModal = ref(false)
const shopInfo = computed<any>(() => (state as any).guestShopInfo || null)
const guestClosed = computed<boolean>(() => live.on && (state as any).guestOpenNow === false)
const guestAutoWipeHint = computed<string>(() => {
  if (!live.on || !shopInfo.value) return ''
  const wm = Number(shopInfo.value.wipeMode || 0)
  if (wm <= 0 || shopInfo.value.wipeScanEnabled === false) return ''
  if (wm === 1) return '结账自动抹分'
  if (wm === 2) return '结账自动抹角分'
  if (wm === 3) return '结账自动抹元'
  return ''
})
const shopGallery = computed<string[]>(() => {
  const m = shopInfo.value && shopInfo.value.media
  if (!m) return []
  const arr: string[] = []
  if (Array.isArray(m.bannerUrls)) m.bannerUrls.forEach((u: string) => { if (u) arr.push(u) })
  if (m.doorUrl) arr.push(m.doorUrl)
  if (m.logoUrl) arr.push(m.logoUrl)
  return arr
})
const shopLicenses = computed<{ label: string; url: string }[]>(() => {
  const m = shopInfo.value && shopInfo.value.media
  if (!m) return []
  const out: { label: string; url: string }[] = []
  if (m.bizLicenseUrl) out.push({ label: '营业执照', url: m.bizLicenseUrl })
  if (m.foodLicenseUrl) out.push({ label: '食品经营许可证', url: m.foodLicenseUrl })
  return out
})
function callShopPhone(ph?: string | null) {
  if (!ph) return
  uni.makePhoneCall({ phoneNumber: String(ph), fail: () => {} })
}
function openShopNav() {
  const info = shopInfo.value
  if (!info) return
  const lat = Number(info.latitude)
  const lng = Number(info.longitude)
  if (!isNaN(lat) && !isNaN(lng) && (lat !== 0 || lng !== 0)) {
    uni.openLocation({
      latitude: lat,
      longitude: lng,
      name: info.shopName || state.shopName || '门店',
      address: info.address || '',
      fail: () => {},
    })
  } else if (info.address) {
    uni.setClipboardData({ data: String(info.address), success: () => uni.showToast({ title: '已复制地址', icon: 'none' }) })
  }
}
function previewShopImg(url: string) {
  if (!url) return
  const full = img(url)
  uni.previewImage({ urls: [full], current: full })
}
</script>

<template>
  <view class="flex-1 flex flex-col overflow-hidden fade-in">
    <view class="px-5 pt-1 pb-2.5 pr-28" style="padding-right:var(--cap-right, 112px)">
      <view class="flex items-center gap-2" :class="live.on ? 'min-w-0' : ''" @click="live.on && shopInfo ? (shopInfoModal = true) : null">
        <text class="font-serif-bar text-xl text-[#F3F4F8]" :class="live.on ? 'truncate min-w-0' : ''">{{ state.shopName }}</text>
        <text class="px-2 py-0.5 rounded-full bg-white/[0.08] font-mono-num text-[10px] text-[#CFD6E6]" :class="live.on ? 'shrink-0 whitespace-nowrap' : ''">{{ state.guestTableId }} 座</text>
        <text v-if="live.on && shopInfo" class="text-[10px] text-[#8E93A4] shrink-0">门店详情 ›</text>
      </view>
      <view v-if="guestClosed" class="mt-2 px-3 py-1.5 rounded-xl bg-[#C4253D]/20 border border-[#C4253D]/40 text-[11px] text-[#FF8DA3]">
        当前非营业时段（{{ (shopInfo && shopInfo.openHoursText) || '已打烊' }}），暂仅支持浏览酒单
      </view>
      <view class="flex items-center gap-2 mt-1.5">
        <view @click="openGuestTableBillModal()" class="as-btn px-2.5 py-1 rounded-full btn-dark text-[10px] text-center">本桌已点</view>
        <view @click="openGuestLockerModal()" class="as-btn px-2.5 py-1 rounded-full btn-dark text-[10px] text-center">我的存酒</view>
        <view @click="openGuestCallModal()" class="as-btn px-2.5 py-1 rounded-full btn-dark text-[10px] text-center">呼叫服务</view>
      </view>
    </view>

    <scroll-view id="guest-menu-scroll" scroll-y enhanced :show-scrollbar="false" :scroll-into-view="guestScrollTarget" :scroll-with-animation="true" class="flex-1 overflow-y-auto no-scrollbar" @scroll="onGuestScroll">
      <view class="px-5 space-y-3.5 pb-28">
        <view class="grid grid-cols-3 gap-2">
          <view @click="openFlavorRadarModal()" class="col-span-2 p-3 rounded-2xl card-crimson text-left flex items-center justify-between">
            <view><view class="font-serif-bar text-xs text-[#F3F4F8]">帮我选一杯</view><view class="text-[10px] text-[#8E93A4] mt-0.5">按口味挑酒，3 秒选好</view></view>
            <text class="text-xs text-[#E06478]">›</text>
          </view>
          <view @click="openCrossTableGiftModal()" class="p-3 rounded-2xl card-metal text-left flex flex-col justify-between">
            <view class="text-xs text-[#F3F4F8]">请邻桌喝</view><view class="text-[10px] text-[#8E93A4]">跨桌赠酒</view>
          </view>
        </view>

        <view v-if="lastDrink && !lastDrink.soldOut" class="p-3 rounded-2xl card-metal flex items-center justify-between gap-2">
          <view class="min-w-0">
            <view class="text-[10px] text-[#8E93A4]">刚才喝过</view>
            <view class="font-serif-bar text-xs text-[#F3F4F8] truncate mt-0.5">{{ lastDrink.name }} · {{ fmt(lastDrink.price) }}</view>
          </view>
          <view @click="guestAddCart(lastDrink.id)" class="as-btn px-3 py-1.5 rounded-full btn-silver text-[11px] shrink-0 text-center">再来一杯</view>
        </view>

        <scroll-view scroll-x enhanced enable-flex :show-scrollbar="false" class="w-full whitespace-nowrap border-b border-white/[0.06] no-scrollbar">
          <view class="gap-4" style="display:inline-flex;min-width:100%;">
            <view
              v-for="c in cats"
              :key="c"
              @click="onPickGuestCat(c)"
              class="as-btn k63-guest-cat-tab text-center"
              :class="state.guestCategory === c ? 'text-[#F3F4F8] font-semibold border-b border-[#C4253D]' : (isGuestCatSoft(c) ? 'text-[#CFD6E6]' : 'text-[#6A6E80]')"
            >
              <image v-if="catIconOf(c)" :src="img(catIconOf(c))" mode="aspectFill" class="k63-guest-cat-ico" @error="markIconBroken(catIconOf(c))" />
              <text>{{ c }}</text>
            </view>
          </view>
        </scroll-view>

        <view class="space-y-4">
          <view v-for="sec in guestSections" :key="sec.cat" :id="sec.anchorId" class="k63-guest-sec" :data-qa="'guest-sec-mode-' + sec.displayMode">
            <view v-if="state.guestCategory === '全部' || (sec.iconUrl && !brokenIcons[sec.iconUrl])" class="k63-guest-sec-head">
              <view class="k63-guest-sec-l">
                <image v-if="sec.iconUrl && !brokenIcons[sec.iconUrl]" :src="img(sec.iconUrl)" mode="aspectFill" class="k63-guest-sec-ico" @error="markIconBroken(sec.iconUrl)" />
                <text class="k63-guest-sec-title truncate">{{ sec.cat }}</text>
              </view>
              <text class="k63-guest-sec-cnt font-mono-num shrink-0">{{ sec.items.length }} 款</text>
            </view>

            <!-- 模式 1：小图（左小图右文卡片） -->
            <view v-if="sec.displayMode === 1" class="k63-guest-list-sm">
              <view
                v-for="(m, idx) in sec.items"
                :key="m.id"
                class="k63-guest-card-sm"
                :class="m.soldOut ? 'opacity-45' : ''"
              >
                <view class="k63-guest-thumb-sm" :class="artCls(m, idx)" @click="m.soldOut ? null : openGuestDrinkDetailModal(m.id)">
                  <image v-if="picOf(m)" :src="picOf(m)" mode="aspectFill" class="k63-guest-img" />
                  <view v-else class="k63-ord-emblem-sm">
                    <text class="k63-ord-emblem-ch-sm">{{ emblemChar(m.name) }}</text>
                  </view>
                </view>
                <view class="min-w-0 flex-1 flex flex-col justify-between gap-1.5">
                  <view @click="m.soldOut ? null : openGuestDrinkDetailModal(m.id)" class="min-w-0">
                    <view class="flex items-center gap-1.5 flex-wrap">
                      <text class="font-serif-bar text-[14px] text-[#F3F4F8]">{{ m.name }}</text>
                      <text v-if="m.featured" class="text-[9px] px-1.5 py-0.5 rounded bg-[#C4253D]/25 text-[#E06478]">主理人推荐</text>
                      <text v-if="guestStatusBadge(m)" class="text-[9px] px-1.5 py-0.5 rounded bg-white/[0.08]" :class="m.soldOut ? 'text-[#8E93A4]' : 'text-[#CFD6E6]'">{{ guestStatusBadge(m) }}</text>
                    </view>
                    <view v-if="m.desc || m.en" class="text-[10.5px] text-[#8E93A4] truncate mt-0.5">{{ m.desc || m.en }}</view>
                  </view>
                  <view class="flex items-center justify-between gap-2">
                    <view class="flex items-center gap-2 font-mono-num text-[11px] min-w-0" @click="m.soldOut ? null : openGuestDrinkDetailModal(m.id)">
                      <text class="text-[#F3F4F8] text-sm font-medium">{{ fmt(m.price) }}</text>
                      <text v-if="m.abv > 0" class="text-[9.5px] text-[#6A6E80] truncate">{{ abvDots(m.abv) }}</text>
                    </view>
                    <view class="shrink-0">
                      <template v-if="!m.soldOut">
                        <view v-if="guestMenuQty(m.id) > 0" class="flex items-center gap-2">
                          <view @click.stop="guestSubCartDefault(m.id)" class="w-7 h-7 rounded-full btn-dark font-mono-num flex items-center justify-center">−</view>
                          <text class="font-mono-num text-xs">{{ guestMenuQty(m.id) }}</text>
                          <view @click.stop="guestAddCart(m.id)" class="w-7 h-7 rounded-full btn-silver font-mono-num flex items-center justify-center">+</view>
                        </view>
                        <view v-else @click.stop="guestAddCart(m.id)" class="w-7 h-7 rounded-full btn-silver text-base leading-none flex items-center justify-center">+</view>
                      </template>
                    </view>
                  </view>
                </view>
              </view>
            </view>

            <!-- 模式 2：商品大图（单列通栏大图） -->
            <view v-else-if="sec.displayMode === 2" class="k63-guest-list-lg">
              <view
                v-for="(m, idx) in sec.items"
                :key="m.id"
                class="k63-guest-card-lg"
                :class="m.soldOut ? 'opacity-45' : ''"
              >
                <view class="k63-guest-hero-lg" :class="artCls(m, idx)" @click="m.soldOut ? null : openGuestDrinkDetailModal(m.id)">
                  <image v-if="picOf(m)" :src="picOf(m)" mode="aspectFill" class="k63-guest-img" />
                  <template v-else>
                    <view class="k63-ord-art-emblem">
                      <text class="k63-ord-art-ch">{{ emblemChar(m.name) }}</text>
                    </view>
                    <text v-if="m.en" class="k63-ord-art-en font-mono-num">{{ m.en }}</text>
                  </template>
                  <text v-if="m.featured" class="k63-guest-badge-l">主理人推荐</text>
                  <text v-if="guestStatusBadge(m)" class="k63-guest-badge-r">{{ guestStatusBadge(m) }}</text>
                </view>
                <view class="k63-guest-body-lg">
                  <view @click="m.soldOut ? null : openGuestDrinkDetailModal(m.id)">
                    <view class="font-serif-bar text-[15px] text-[#F3F4F8]">{{ m.name }}</view>
                    <view v-if="m.en" class="text-[10px] text-[#6A6E80] tracking-wide mt-0.5">{{ m.en }}</view>
                    <view v-if="m.desc" class="text-[11px] text-[#8E93A4] mt-1">{{ m.desc }}</view>
                  </view>
                  <view class="flex items-center justify-between gap-2 mt-1">
                    <view class="flex items-center gap-2.5 font-mono-num text-[11px]" @click="m.soldOut ? null : openGuestDrinkDetailModal(m.id)">
                      <text class="text-[#F3F4F8] text-sm font-medium">{{ fmt(m.price) }}</text>
                      <text v-if="m.abv > 0" class="text-[10px] text-[#6A6E80]">酒感 {{ abvDots(m.abv) }}</text>
                      <text v-if="!m.soldOut" class="text-[10px] text-[#8E93A4]">选规格 ›</text>
                    </view>
                    <view class="shrink-0">
                      <template v-if="!m.soldOut">
                        <view v-if="guestMenuQty(m.id) > 0" class="flex items-center gap-2">
                          <view @click.stop="guestSubCartDefault(m.id)" class="w-7 h-7 rounded-full btn-dark font-mono-num flex items-center justify-center">−</view>
                          <text class="font-mono-num text-xs">{{ guestMenuQty(m.id) }}</text>
                          <view @click.stop="guestAddCart(m.id)" class="w-7 h-7 rounded-full btn-silver font-mono-num flex items-center justify-center">+</view>
                        </view>
                        <view v-else @click.stop="guestAddCart(m.id)" class="w-8 h-8 rounded-full btn-silver text-base leading-none flex items-center justify-center">+</view>
                      </template>
                    </view>
                  </view>
                </view>
              </view>
            </view>

            <!-- 模式 3：两列图（双列图文卡片） -->
            <view v-else-if="sec.displayMode === 3" class="k63-guest-grid-2">
              <view
                v-for="(m, idx) in sec.items"
                :key="m.id"
                class="k63-guest-card-2"
                :class="m.soldOut ? 'opacity-45' : ''"
              >
                <view class="k63-guest-hero-2" :class="artCls(m, idx)" @click="m.soldOut ? null : openGuestDrinkDetailModal(m.id)">
                  <image v-if="picOf(m)" :src="picOf(m)" mode="aspectFill" class="k63-guest-img" />
                  <template v-else>
                    <view class="k63-ord-art-emblem">
                      <text class="k63-ord-art-ch">{{ emblemChar(m.name) }}</text>
                    </view>
                  </template>
                  <text v-if="m.featured" class="k63-guest-badge-l">推荐</text>
                  <text v-if="guestStatusBadge(m)" class="k63-guest-badge-r">{{ guestStatusBadge(m) }}</text>
                </view>
                <view class="k63-guest-body-2">
                  <view class="min-w-0" @click="m.soldOut ? null : openGuestDrinkDetailModal(m.id)">
                    <view class="font-serif-bar text-[13px] text-[#F3F4F8] truncate">{{ m.name }}</view>
                    <view v-if="m.desc || m.en" class="text-[10px] text-[#8E93A4] truncate mt-0.5">{{ m.desc || m.en }}</view>
                  </view>
                  <view class="flex items-center justify-between gap-1">
                    <text class="font-mono-num text-[#F3F4F8] text-[13px] font-medium truncate min-w-0" @click="m.soldOut ? null : openGuestDrinkDetailModal(m.id)">{{ fmt(m.price) }}</text>
                    <view v-if="!m.soldOut" class="shrink-0">
                      <view v-if="guestMenuQty(m.id) > 0" class="k63-ord-step">
                        <view @click.stop="guestSubCartDefault(m.id)" class="k63-ord-sbtn font-mono-num">−</view>
                        <text class="k63-ord-sqty font-mono-num">{{ guestMenuQty(m.id) }}</text>
                        <view @click.stop="guestAddCart(m.id)" class="k63-ord-sbtn k63-ord-sbtn-p font-mono-num">+</view>
                      </view>
                      <view v-else @click.stop="guestAddCart(m.id)" class="k63-ord-plus font-mono-num">+</view>
                    </view>
                  </view>
                </view>
              </view>
            </view>

            <!-- 模式 4：无图（经典纯文字精奢列表） -->
            <view v-else class="k63-guest-list-noimg">
              <view
                v-for="m in sec.items"
                :key="m.id"
                class="k63-guest-row-noimg"
                :class="m.soldOut ? 'opacity-45' : ''"
              >
                <view @click="m.soldOut ? null : openGuestDrinkDetailModal(m.id)" class="min-w-0 flex-1">
                  <view class="flex items-center gap-1.5 flex-wrap">
                    <text class="font-serif-bar text-[15px] text-[#F3F4F8]">{{ m.name }}</text>
                    <text v-if="m.featured" class="text-[9px] px-1.5 py-0.5 rounded bg-[#C4253D]/25 text-[#E06478]">主理人推荐</text>
                    <text v-if="guestStatusBadge(m)" class="text-[9px] px-1.5 py-0.5 rounded bg-white/[0.08]" :class="m.soldOut ? 'text-[#8E93A4]' : 'text-[#CFD6E6]'">{{ guestStatusBadge(m) }}</text>
                  </view>
                  <view v-if="m.en" class="text-[10px] text-[#6A6E80] tracking-wide mt-0.5">{{ m.en }}</view>
                  <view v-if="m.desc" class="text-[11px] text-[#8E93A4] mt-1">{{ m.desc }}</view>
                  <view class="flex items-center gap-3 mt-1.5 font-mono-num text-[11px]">
                    <text class="text-[#F3F4F8] text-sm font-medium">{{ fmt(m.price) }}</text>
                    <text v-if="m.abv > 0" class="text-[10px] text-[#6A6E80]">酒感 {{ abvDots(m.abv) }}</text>
                    <text v-if="!m.soldOut" class="text-[10px] text-[#8E93A4]">选规格 ›</text>
                  </view>
                </view>
                <view class="shrink-0">
                  <template v-if="!m.soldOut">
                    <view v-if="guestMenuQty(m.id) > 0" class="flex items-center gap-2">
                      <view @click.stop="guestSubCartDefault(m.id)" class="w-7 h-7 rounded-full btn-dark font-mono-num flex items-center justify-center">−</view>
                      <text class="font-mono-num text-xs">{{ guestMenuQty(m.id) }}</text>
                      <view @click.stop="guestAddCart(m.id)" class="w-7 h-7 rounded-full btn-silver font-mono-num flex items-center justify-center">+</view>
                    </view>
                    <view v-else @click.stop="guestAddCart(m.id)" class="w-8 h-8 rounded-full btn-silver text-base leading-none flex items-center justify-center">+</view>
                  </template>
                </view>
              </view>
            </view>
          </view>
        </view>
      </view>
    </scroll-view>

    <view v-if="cartCnt > 0" class="absolute bottom-5 left-5 right-5 z-20 floating-nav rounded-full p-2 pl-4 flex items-center justify-between bump" style="bottom:max(20px, calc(var(--safe-b, 12px) + 8px))">
      <view>
        <text class="font-mono-num text-base font-medium silver-text">{{ fmt(cartSum) }}</text>
        <text class="text-[10px] text-[#8E93A4] ml-1.5">{{ cartCnt }}杯 · 付款即出酒{{ guestAutoWipeHint ? (' · ' + guestAutoWipeHint) : '' }}</text>
      </view>
      <view @click="guestPayCart()" class="as-btn px-5 py-2.5 rounded-full btn-vapor text-xs text-center">{{ guestClosed ? '已打烊' : '微信支付' }}</view>
    </view>

    <!-- 1.1.0 Batch 1：客人端门店信息与证照公示弹层 -->
    <view v-if="shopInfoModal && shopInfo" class="fixed inset-0 z-50 bg-black/75 flex justify-center" style="align-items:flex-end;" @click="shopInfoModal = false">
      <view class="w-full border-t border-white/[0.1] flex flex-col overflow-hidden k64-safe-b" style="height:80vh;background:#0F0F14;border-radius:20px 20px 0 0;" @click.stop>
        <view class="px-5 py-3 border-b border-white/[0.08] flex items-center justify-between">
          <view class="min-w-0">
            <view class="font-serif-bar text-base text-[#F3F4F8] truncate">{{ shopInfo.shopName || state.shopName }}</view>
            <view class="text-[10.5px] text-[#8E93A4] mt-0.5">{{ shopInfo.openNow === false ? '当前打烊 · ' : '营业中 · ' }}{{ shopInfo.openHoursText || '全天营业' }}</view>
          </view>
          <view class="as-btn px-3 py-1 rounded-full btn-dark text-xs text-[#CFD6E6]" @click="shopInfoModal = false">关闭</view>
        </view>
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="height:0;min-height:0;">
          <view class="px-5 py-4 space-y-3 text-xs">
            <view v-if="shopInfo.notice" class="p-3 rounded-xl border border-white/[0.07] text-[#CFD6E6] leading-relaxed" style="background:#08080D;">{{ shopInfo.notice }}</view>
            <view v-if="shopInfo.address" class="p-3 rounded-xl border border-white/[0.07] flex items-center justify-between gap-2" style="background:#08080D;">
              <view class="min-w-0 flex-1">
                <view class="text-[10px] text-[#8E93A4]">门店地址</view>
                <view class="text-[#F3F4F8] mt-0.5">{{ shopInfo.address }}</view>
              </view>
              <view class="as-btn px-3 py-1.5 rounded-full btn-silver text-[11px] shrink-0" @click="openShopNav">导航</view>
            </view>
            <view v-if="shopInfo.contactPhone || shopInfo.complaintPhone" class="p-3 rounded-xl border border-white/[0.07] space-y-2" style="background:#08080D;">
              <view v-if="shopInfo.contactPhone" class="flex items-center justify-between gap-2">
                <text class="text-[#9DA4B8]">联系电话：<text class="font-mono-num text-[#F3F4F8]">{{ shopInfo.contactPhone }}</text></text>
                <view class="as-btn px-3 py-1 rounded-full btn-dark text-[10.5px] text-[#CFD6E6]" @click="callShopPhone(shopInfo.contactPhone)">拨打</view>
              </view>
              <view v-if="shopInfo.complaintPhone" class="flex items-center justify-between gap-2">
                <text class="text-[#9DA4B8]">投诉监督：<text class="font-mono-num text-[#F3F4F8]">{{ shopInfo.complaintPhone }}</text></text>
                <view class="as-btn px-3 py-1 rounded-full btn-dark text-[10.5px] text-[#CFD6E6]" @click="callShopPhone(shopInfo.complaintPhone)">拨打</view>
              </view>
            </view>
            <view v-if="shopGallery.length" class="space-y-1.5">
              <view class="text-[10.5px] text-[#8E93A4]">门店实景</view>
              <view class="flex flex-wrap gap-2">
                <image v-for="(u, i) in shopGallery" :key="u + i" :src="img(u)" mode="aspectFill" class="w-20 h-20 rounded-xl border border-white/[0.1]" @click="previewShopImg(u)" />
              </view>
            </view>
            <view v-if="shopLicenses.length" class="space-y-1.5">
              <view class="text-[10.5px] text-[#8E93A4]">资质证照公示（点击大图核验）</view>
              <view class="grid grid-cols-2 gap-2">
                <view v-for="lic in shopLicenses" :key="lic.label" class="p-2 rounded-xl border border-white/[0.08] space-y-1.5" style="background:#08080D;" @click="previewShopImg(lic.url)">
                  <image :src="img(lic.url)" mode="aspectFill" class="w-full rounded-lg" style="height:96px;" />
                  <view class="text-center text-[10.5px] text-[#CFD6E6]">{{ lic.label }}</view>
                </view>
              </view>
            </view>
          </view>
        </scroll-view>
      </view>
    </view>
  </view>
</template>
