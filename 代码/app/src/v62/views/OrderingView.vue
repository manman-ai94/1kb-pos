<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 0.7.0 #10 & #17 店员点单页（方向 ① 老板终定）：
// - 左侧竖分类 + 右侧双列暗奢大图卡（真实酒水图或黑曜石色调徽章图）
// - 去掉「沽清」按钮；有加购数量时「+」展开为「− N +」内联步进器
// - 左下角为已加购物车按钮（点击展开购物车抽屉可改数/清空）
// - 右下角并排「落单出吧台票」+ 绯红「结账付款」（#17）
import { live, submitQuickOrderAndCheckout } from '../live'
import { computed, getCurrentInstance, nextTick, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { state as coreState, fmt, showToast, openOverlay, closeOverlay } from '../core'
import { img } from '@/utils/format'
import { quickAddDraft, decMenuDraft, changeDraftItemQty, setMenuDraftQty, setDraftItemQty, clearOrderDraft, saveCurrentOrderDraft, openOrderSpecModal, submitOrderDraft, submitAndCheckout, submitGiftDraft, submitStoreDraft } from '../logic/ordering'

const props = defineProps<{ quickMode?: boolean }>()
const isQuickMode = computed<boolean>(() => !!props.quickMode)

const state = coreState as any
const cartOpen = ref<boolean>(false)
// 0.8.0 #10 点单点击数字手动输入数量弹窗（避免在滚动列表里嵌大量原生 input 导致微信真机穿模）
const qtyModal = ref<{ mode: 'menu' | 'draft'; id: string; name: string } | null>(null)
const qtyInput = ref<string>('')
const QTY_PRESETS = [1, 6, 12, 24]

function openQtyEdit(mode: 'menu' | 'draft', id: string, name: string, curQty: number) {
  qtyModal.value = { mode, id, name }
  qtyInput.value = String(curQty > 0 ? curQty : 1)
}

function onQtyInput(e: any) {
  qtyInput.value = String((e && e.detail && e.detail.value) || '').replace(/\D/g, '').slice(0, 5)
}

function confirmQtyEdit() {
  const qm = qtyModal.value
  if (!qm) return
  const n = Math.max(0, Math.min(99999, parseInt(qtyInput.value || '0', 10) || 0))
  if (n > 0) {
    if (qm.mode === 'menu') {
      const m = (state.menu || []).find((x: any) => x.id === qm.id)
      const lim = tableLimitOf(m)
      if (lim > 0 && n > lim) {
        showToast(`本桌限点 ${lim} 份`, true)
        return
      }
      if (mode.value !== 'store' && m) {
        let capRem: number | null = m.remainQty != null ? Number(m.remainQty) : null
        if (capRem == null && Array.isArray(m._skus) && m._skus.length) {
          const draftLines = (state.orderDraft || []).filter((x: any) => x.menuId === m.id)
          const singleSkuId = draftLines.length === 1 && draftLines[0]._skuId ? Number(draftLines[0]._skuId) : 0
          const hitSku = singleSkuId
            ? m._skus.find((s: any) => Number(s.id) === singleSkuId)
            : (m._skus.find((s: any) => s.isDefault && !s.soldOut) || m._skus[0])
          if (hitSku && hitSku.remainQty != null) capRem = Number(hitSku.remainQty)
        }
        if (capRem != null && n > capRem) {
          showToast(`「${m.name}」今日仅剩 ${capRem} 份`, true)
          return
        }
      }
    } else {
      const d = (state.orderDraft || []).find((x: any) => x.uid === qm.id)
      if (d) {
        const m = (state.menu || []).find((x: any) => x.id === d.menuId)
        const lim = tableLimitOf(m)
        const otherMenuQty = (state.orderDraft || [])
          .filter((x: any) => x.menuId === d.menuId && x.uid !== d.uid)
          .reduce((s: number, x: any) => s + (Number(x.qty) || 0), 0)
        if (lim > 0 && otherMenuQty + n > lim) {
          showToast(`本桌限点 ${lim} 份`, true)
          return
        }
        if (mode.value !== 'store' && m) {
          const sku = d._skuId && Array.isArray(m._skus) ? m._skus.find((s: any) => Number(s.id) === Number(d._skuId)) : null
          const skuRem = sku && sku.remainQty != null ? Number(sku.remainQty) : (m.remainQty != null ? Number(m.remainQty) : null)
          if (skuRem != null) {
            const otherSkuQty = (state.orderDraft || [])
              .filter((x: any) => x.menuId === d.menuId && x.uid !== d.uid && (!d._skuId || Number(x._skuId || 0) === Number(d._skuId)))
              .reduce((s: number, x: any) => s + (Number(x.qty) || 0), 0)
            if (otherSkuQty + n > skuRem) {
              showToast(`「${d.name}」今日仅剩 ${skuRem} 份`, true)
              return
            }
          }
        }
      }
    }
  }
  if (qm.mode === 'menu') setMenuDraftQty(qm.id, n)
  else {
    setDraftItemQty(qm.id, n)
    if (!state.orderDraft.length) cartOpen.value = false
  }
  qtyModal.value = null
}

const t = computed<any>(() => (isQuickMode.value ? null : state.tables.find((x: any) => x.id === state.activeTableId)))
// 0.9.0 #5 三模式：order 正常点单 | gift 赠送点单 | store 存酒选品（仅点单模式恒定为 order，不污染物理桌规则与草稿）
const mode = computed<'order' | 'gift' | 'store'>(() => (isQuickMode.value ? 'order' : (state.orderingMode === 'gift' || state.orderingMode === 'store' ? state.orderingMode : 'order')))
const modeTitle = computed(() => (isQuickMode.value ? '点单' : mode.value === 'gift' ? '赠送点单' : mode.value === 'store' ? '选择存酒商品' : '点单'))
const modeSub = computed(() => {
  if (isQuickMode.value) return '仅点单模式 · 选完商品直接点击右下角「结账付款」'
  if (mode.value === 'gift') return '仅展示当前职位可赠送商品 · 选完点击右下角「赠送」'
  if (mode.value === 'store') return '仅展示可存酒商品 · 选完点击右下角「存酒」录入客人信息'
  return ((t.value && t.value.subBills[state.activeSubBillIdx] && t.value.subBills[state.activeSubBillIdx].label) || '主单') + ' · 点图选规格与数量'
})

const storeFallback = computed<boolean>(() => {
  if (mode.value !== 'store') return false
  const all = (state.menu || []).filter((m: any) => !m.isGroupPkg && !m.isCombo)
  return all.length > 0 && !all.some((m: any) => !!m.canStore)
})

const activeTableRule = computed<any>(() => {
  if (isQuickMode.value || !live.on || !t.value) return null
  const tid = Number(t.value._id || 0)
  if (!tid) return null
  const map = state.tableRulesById
  return (map && map[tid]) || null
})

const activeTableLimitMap = computed<Record<number, number>>(() => {
  const out: Record<number, number> = {}
  const r = activeTableRule.value
  if (r && Array.isArray(r.qtyLimits)) {
    r.qtyLimits.forEach((it: any) => {
      if (it && it.productId && Number(it.maxQty) > 0) {
        out[Number(it.productId)] = Number(it.maxQty)
      }
    })
  }
  return out
})

function tableLimitOf(m: any): number {
  if (mode.value !== 'order' || !m || !m._id) return 0
  return activeTableLimitMap.value[Number(m._id)] || 0
}

const filteredMenu = computed<any[]>(() => {
  const all = state.menu || []
  if (mode.value === 'gift') {
    const allow = state.giftProductIds
    const allowSet = Array.isArray(allow) ? new Set(allow.map((x: any) => Number(x))) : null
    return all.filter((m: any) => {
      if (m.isGroupPkg) return false
      if (allowSet) return allowSet.has(Number(m._id))
      return true
    })
  }
  if (mode.value === 'store') {
    const nonGrp = all.filter((m: any) => !m.isGroupPkg && !m.isCombo)
    const marked = nonGrp.filter((m: any) => !!m.canStore)
    return marked.length ? marked : nonGrp
  }
  // 1.0.9 #3：普通点单隐藏所有规格均不勾选“为售卖”的商品；赠送与存酒照常展示
  let base = all.filter((m: any) => m.hasSellableSku !== false)
  // 1.0.12 Part B2（新增#5b）：应用桌台可见限制（白名单=1 仅展示所选；黑名单=2 隐藏所选）
  const rule = activeTableRule.value
  if (rule && (rule.visibleMode === 1 || rule.visibleMode === 2)) {
    const visSet = new Set<number>(Array.isArray(rule.visibleProductIds) ? rule.visibleProductIds.map((x: any) => Number(x)) : [])
    base = base.filter((m: any) => {
      if (m.isGroupPkg) return true
      const pid = Number(m._id)
      return rule.visibleMode === 1 ? visSet.has(pid) : !visSet.has(pid)
    })
  }
  return base
})

const giftQuotaInfo = computed(() => {
  if (mode.value !== 'gift') return null
  if (live.on) {
    const q = state.giftQuota
    if (!q) return { text: '正在读取本班赠送额度...', over: false, unlimited: false, left: null }
    if (q.unlimited) return { text: '店主/不限赠送额度', over: false, unlimited: true, left: null }
    const left = Math.max(0, Number(q.left) || 0)
    const cap = Number(q.cap) || 0
    const over = Math.round(draftTotal.value * 100) > Math.round(left * 100)
    return { text: `本班剩余赠额 ${fmt(left)} / 总额 ${fmt(cap)}`, over, unlimited: false, left }
  }
  if (state.role === 'boss') return { text: '店主 · 不限赠送额度', over: false, unlimited: true, left: null }
  const cap = Number(state.shift.giftQuotaTotal) || 0
  const used = Number(state.shift.giftQuotaUsed) || 0
  const left = Math.max(0, cap - used)
  return { text: `本班剩余赠额 ${fmt(left)} / 总额 ${fmt(cap)}`, over: Math.round(draftTotal.value * 100) > Math.round(left * 100), unlimited: false, left }
})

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
  return { iconUrl: '', displayMode: live.on ? 1 : 3 }
}

const rawCats = computed<string[]>(() => (live.on ? state.menuCats : ['特调', '整瓶', '小食', '团购']))
// 0.9.0 #8 & 1.5.0 #14/#15：点单页右侧全分类纵向顺滑排列，每分类独立透传图标与 4 种展示布局（1=小图 2=商品大图 3=两列图 4=无图）
const catSections = computed(() =>
  rawCats.value
    .map((cat, idx) => {
      const meta = catMetaOf(cat)
      return {
        cat,
        idx,
        anchorId: 'ord-sec-' + idx,
        iconUrl: meta.iconUrl,
        displayMode: meta.displayMode,
        items: filteredMenu.value.filter((m: any) => m.cat === cat),
      }
    })
    .filter((s) => s.items.length > 0)
)
const cats = computed<string[]>(() => catSections.value.map((s) => s.cat))
const sectionsLayoutSig = computed<string>(() =>
  catSections.value.map((s) => `${s.cat}:${s.displayMode}:${s.iconUrl}:${s.items.length}`).join('|')
)

function exitOrdering() {
  // 0.9.5 #12 未清台时保留同一服务员当前桌购物车；返回后再次进点单自动恢复
  const curMode = mode.value
  if (!isQuickMode.value && curMode === 'order') saveCurrentOrderDraft()
  const ret = state._orderingReturn || null
  state._orderingReturn = null
  state.orderingMode = 'order'
  // 1.0.10 昨日-21：返回按钮回到上一操作界面（例如桌台点存酒/赠酒/点单进入选酒后，返回回到桌台详情而非直接退回首页）
  if (ret && (ret.overlay || ret.subScreen)) {
    state.subScreen = ret.subScreen || null
    if (ret.tab) state.tab = ret.tab
    if (ret.overlay && ret.overlay.name) {
      openOverlay(ret.overlay.name, ret.overlay.props || {})
    } else {
      closeOverlay()
    }
    return
  }
  state.subScreen = null
  state.tab = 'tables'
  closeOverlay()
}
const scrollTarget = ref<string>('')
let scrollLockUntil = 0
let measureTimer: any = null
let measureSeq = 0
const secTops = ref<{ cat: string; top: number }[]>([])
const inst = getCurrentInstance()

function scheduleMeasureSections() {
  if (measureTimer) { clearTimeout(measureTimer); measureTimer = null }
  nextTick(() => {
    measureTimer = setTimeout(() => {
      measureTimer = null
      measureSections()
    }, 120)
  })
}

function measureSections() {
  const seq = ++measureSeq
  const secs = catSections.value
  if (!secs.length) { secTops.value = []; return }
  // 兜底按各分类展示布局估算高度偏移，确保任意端立即可用
  const fallback: { cat: string; top: number }[] = []
  let acc = 0
  secs.forEach((s) => {
    fallback.push({ cat: s.cat, top: acc })
    const n = s.items.length
    const bodyH = s.displayMode === 1
      ? n * 86
      : s.displayMode === 2
        ? n * 234
        : s.displayMode === 4
          ? n * 62
          : Math.ceil(n / 2) * 198
    acc += 34 + bodyH + 12
  })
  secTops.value = fallback
  try {
    const q = uni.createSelectorQuery().in(inst && inst.proxy ? inst.proxy : undefined)
    q.select('#ord-right-scroll').boundingClientRect()
    q.select('#ord-right-scroll').scrollOffset(() => {})
    q.selectAll('.k63-ord-sec').boundingClientRect()
    q.exec((res: any) => {
      if (seq !== measureSeq) return
      if (!Array.isArray(res) || !res[0] || !Array.isArray(res[2]) || !res[2].length) return
      const baseTop = Number(res[0].top) || 0
      const scrollTop = Number((res[1] && res[1].scrollTop) || 0)
      const measured: { cat: string; top: number }[] = []
      res[2].forEach((r: any, i: number) => {
        if (secs[i]) measured.push({ cat: secs[i].cat, top: Math.max(0, Math.round((Number(r.top) || 0) - baseTop + scrollTop)) })
      })
      if (measured.length) secTops.value = measured
    })
  } catch (e) {}
}

let enteredMode: 'order' | 'gift' | 'store' = 'order'
onMounted(() => {
  enteredMode = mode.value
  if (cats.value.length && !cats.value.includes(state.orderMenuCat)) state.orderMenuCat = cats.value[0]
  scheduleMeasureSections()
})
onUnmounted(() => {
  measureSeq++
  if (measureTimer) { clearTimeout(measureTimer); measureTimer = null }
  if (!isQuickMode.value && enteredMode === 'order' && mode.value === 'order') saveCurrentOrderDraft()
  if (state.orderingMode !== 'order') state.orderingMode = 'order'
  state._orderingReturn = null
})
watch(() => [sectionsLayoutSig.value, mode.value], () => {
  if (cats.value.length && !cats.value.includes(state.orderMenuCat)) state.orderMenuCat = cats.value[0]
  scheduleMeasureSections()
})

function onPickCat(cat: string) {
  state.orderMenuCat = cat
  const hit = catSections.value.find((s) => s.cat === cat)
  if (!hit) return
  scrollLockUntil = Date.now() + 450
  scrollTarget.value = ''
  nextTick(() => { scrollTarget.value = hit.anchorId })
}

function onRightScroll(e: any) {
  if (Date.now() < scrollLockUntil) return
  const st = Number((e && e.detail && e.detail.scrollTop) || 0)
  const list = secTops.value
  if (!list.length) return
  let active = list[0].cat
  for (let i = 0; i < list.length; i++) {
    if (st + 36 >= list[i].top) active = list[i].cat
    else break
  }
  if (state.orderMenuCat !== active) state.orderMenuCat = active
}

const draftTotal = computed<number>(() => state.orderDraft.reduce((s: number, d: any) => s + d.price * d.qty, 0))
const draftCount = computed<number>(() => state.orderDraft.reduce((s: number, d: any) => s + d.qty, 0))

const qtyByMenu = computed<Record<string, number>>(() => {
  const map: Record<string, number> = {}
  ;(state.orderDraft || []).forEach((d: any) => {
    map[d.menuId] = (map[d.menuId] || 0) + (Number(d.qty) || 1)
  })
  return map
})

function qtyOf(menuId: string): number {
  return qtyByMenu.value[menuId] || 0
}

function visibleSkusOf(m: any): any[] {
  const list: any[] = m && Array.isArray(m._skus) ? m._skus : []
  if (mode.value === 'gift' || mode.value === 'store') return list
  return list.filter((s: any) => s.sellable !== false)
}
function displayPriceOf(m: any): number {
  const vis = visibleSkusOf(m)
  if (!vis.length) return m && m.minPrice != null ? m.minPrice : (m ? m.price : 0)
  const avail = vis.filter((s: any) => !s.soldOut)
  const pool = avail.length ? avail : vis
  return Math.min(...pool.map((s: any) => Number(s.price) || 0))
}

/** 1.0.5 Batch 3/4B & 1.0.9 #10：暗场 1 秒加单判断；存酒选酒态（mode='store'）永不弹做法框 */
function needsSpecModal(m: any): boolean {
  if (!m || mode.value === 'store') return false
  if (mode.value === 'order' && m.isPromoItem) return true
  if (m.isCombo) return !!m.comboDefaultSoldOut
  if (visibleSkusOf(m).length > 1) return true
  const rgs: any[] = Array.isArray(m._recipes) ? m._recipes : []
  return rgs.some((g: any) => g.required && !(g.options || []).some((o: any) => o.isDefault))
}
function quickAddItem(m: any) {
  if (!m) return
  const mq = mode.value === 'order' && m.minQty != null && Number(m.minQty) > 1 ? Number(m.minQty) : 1
  const cur = qtyOf(m.id)
  const addStep = cur === 0 ? mq : 1
  const lim = tableLimitOf(m)
  if (lim > 0 && cur + addStep > lim) {
    showToast(`本桌限点 ${lim} 份`, true)
    return
  }
  if (mode.value !== 'store' && m.remainQty != null && cur + addStep > Number(m.remainQty)) {
    showToast(`「${m.name}」今日仅剩 ${m.remainQty} 份`, true)
    return
  }
  quickAddDraft(m.id, undefined, false, addStep)
}
function onTapCard(m: any) {
  if (isUnavailable(m)) return
  if (mode.value === 'store') {
    quickAddDraft(m.id)
    return
  }
  openOrderSpecModal(m.id)
}
function picsOf(m: any): string[] {
  if (!m) return []
  const arr: string[] = Array.isArray(m.picUrls) && m.picUrls.length
    ? m.picUrls.map((u: string) => (u ? img(u) : '')).filter(Boolean)
    : []
  if (arr.length) return arr
  const single = picOf(m)
  return single ? [single] : []
}
function isUnavailable(m: any): boolean {
  if (!m) return true
  return !!m.soldOut || (!!m.isCombo && m.comboAvailable === false)
}
function hasSwapGroup(m: any): boolean {
  return !!(m && m.isCombo && Array.isArray(m._comboGroups) && m._comboGroups.some((g: any) => Number(g.groupType) === 2 || Number(g.groupType) === 3))
}
function onQuickCheckoutTap() {
  cartOpen.value = false
  if (!state.orderDraft.length) {
    showToast('请先选择商品', true)
    return
  }
  if (live.on) {
    submitQuickOrderAndCheckout()
  } else {
    showToast('仅点单直结请在真账号登录后使用', true)
  }
}
function openQuickOrdersList() {
  state.subScreen = 'orders'
}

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

function emblemEn(m: any): string {
  if (m && m.en) return String(m.en).slice(0, 8).toUpperCase()
  if (m && (m.isGroupPkg || m.isCombo)) return 'SET'
  if (m && m.isBottle) return 'BOTTLE'
  return 'BAR'
}

function itemTypeTag(m: any): string {
  if (!m) return ''
  if (m.isGroupPkg) return '团购'
  if (m.isCombo) return '套餐'
  if (m.isPromoItem) return '促销'
  return ''
}

function itemBadgeText(m: any): string {
  if (!m) return ''
  if (isUnavailable(m)) {
    return (m.soldOutReason === 'WINDOW' || (m.comboUnavailableReason && m.comboUnavailableReason.indexOf('时段') >= 0)) ? '非时段' : '已售罄'
  }
  if (m.isCombo && m.comboDefaultSoldOut) return '需换选'
  if (hasSwapGroup(m)) return '可换品'
  const lim = tableLimitOf(m)
  if (lim > 0) return `限${lim}份`
  if (m.remainQty != null && mode.value === 'order' && m.minQty && m.minQty > 1) return `剩${m.remainQty}·${m.minQty}起`
  if (m.remainQty != null) return `剩${m.remainQty}`
  if (mode.value === 'order' && m.minQty && m.minQty > 1) return `${m.minQty}份起`
  if (mode.value !== 'store' && (visibleSkusOf(m).length > 1 || (m._recipes && m._recipes.length) || (m.specs && m.specs.length > 1))) {
    return visibleSkusOf(m).length > 1 ? '多规格' : (m._recipes && m._recipes.length ? '选做法' : '选规格')
  }
  return ''
}

function toggleCartDrawer() {
  if (!draftCount.value && !cartOpen.value) return
  cartOpen.value = !cartOpen.value
}
</script>

<template>
  <view v-if="t || isQuickMode" class="flex-1 flex flex-col overflow-hidden fade-in relative bg-[#09090D]">
    <!-- 顶栏：避让微信胶囊；普通模式左上返回桌台详情，仅点单模式右侧带今日订单/待收款入口 -->
    <view class="k63-ord-head" style="padding-top:calc(var(--cap-top, 6px) + 2px);padding-right:var(--cap-right, 112px)">
      <view v-if="!isQuickMode" class="k63-ord-back" data-qa="ord-back" @click="exitOrdering()">‹</view>
      <view class="min-w-0 flex-1">
        <view class="k63-ord-title truncate">{{ isQuickMode ? '点单' : ((t ? t.id + ' ' : '') + modeTitle) }}</view>
        <view class="k63-ord-sub truncate">{{ modeSub }}</view>
      </view>
      <view v-if="isQuickMode" class="as-btn px-2.5 py-1 rounded-full btn-dark text-[10.5px] text-[#CFD6E6] shrink-0" data-qa="ord-quick-orders-btn" @click="openQuickOrdersList()">待收/订单</view>
    </view>

    <!-- 0.9.0 #5 赠送额度提示条 / 存酒筛选提示条 -->
    <view v-if="mode === 'gift' && giftQuotaInfo" class="px-3.5 py-2 border-b border-white/[0.06] flex items-center justify-between gap-2 bg-[#101016]" data-qa="ord-gift-quota-bar">
      <text class="text-[11px] font-medium" :class="giftQuotaInfo.over ? 'text-[#E06478]' : 'text-[#CFD6E6]'">{{ giftQuotaInfo.text }}</text>
      <text v-if="draftTotal > 0" class="text-[11px] font-mono-num shrink-0" :class="giftQuotaInfo.over ? 'text-[#E06478] font-semibold' : 'text-[#8E95A8]'">已选 {{ fmt(draftTotal) }}{{ giftQuotaInfo.over ? '（超额）' : '' }}</text>
    </view>
    <view v-else-if="mode === 'store' && storeFallback" class="px-3.5 py-1.5 border-b border-white/[0.06] bg-[#101016]">
      <text class="text-[10.5px] text-[#8E95A8]">酒单暂未单独勾选「可存酒」标签，已展示全店非团购酒水供选择</text>
    </view>

    <!-- 主体：左竖分类（含图标）+ 右按分类独立布局渲染（1小图/2大图/3两列图/4无图） -->
    <view class="flex-1 flex overflow-hidden k63-ord-body">
      <view class="k63-ord-cats no-scrollbar">
        <view
          v-for="sec in catSections"
          :key="sec.cat"
          class="k63-ord-cat"
          :class="state.orderMenuCat === sec.cat ? 'k63-ord-cat-on' : ''"
          :data-qa="'ord-cat-' + sec.cat"
          @click="onPickCat(sec.cat)"
        >
          <view v-if="state.orderMenuCat === sec.cat" class="k63-ord-cat-bar"></view>
          <view class="k63-ord-cat-inner">
            <image v-if="sec.iconUrl && !brokenIcons[sec.iconUrl]" :src="img(sec.iconUrl)" mode="aspectFill" class="k63-ord-cat-ico" @error="markIconBroken(sec.iconUrl)" />
            <text class="k63-ord-cat-txt">{{ sec.cat }}</text>
          </view>
        </view>
      </view>

      <scroll-view
        id="ord-right-scroll"
        scroll-y
        enhanced
        :show-scrollbar="false"
        :scroll-into-view="scrollTarget"
        :scroll-with-animation="true"
        class="flex-1 overflow-y-auto no-scrollbar"
        @scroll="onRightScroll"
      >
        <view class="pb-6">
          <view v-if="!catSections.length" class="px-4 py-12 text-center space-y-1.5">
            <view class="text-sm font-medium text-[#CFD6E6]">{{ mode === 'gift' ? '当前职位暂无可赠送商品' : '暂无可选商品' }}</view>
            <view class="text-[11px] text-[#7D8498]">{{ mode === 'gift' ? '请联系店主在「工作台 → 职位管理」中勾选本职位可赠送商品' : '请先在酒单中上架酒水' }}</view>
          </view>
          <view v-for="sec in catSections" :key="sec.cat" :id="sec.anchorId" class="k63-ord-sec" :data-qa="'ord-sec-mode-' + sec.displayMode">
            <view class="k63-ord-sec-head">
              <view class="k63-ord-sec-l">
                <image v-if="sec.iconUrl && !brokenIcons[sec.iconUrl]" :src="img(sec.iconUrl)" mode="aspectFill" class="k63-ord-sec-ico" @error="markIconBroken(sec.iconUrl)" />
                <text class="text-[11px] font-semibold text-[#CFD6E6] tracking-wide truncate">{{ sec.cat }}</text>
              </view>
              <text class="text-[10px] text-[#6A6E80] font-mono-num shrink-0">{{ sec.items.length }} 款</text>
            </view>

            <!-- 模式 1：小图（单列左小图右信息） -->
            <view v-if="sec.displayMode === 1" class="k63-ord-list-sm">
              <view
                v-for="(m, idx) in sec.items"
                :key="m.id"
                class="k63-ord-card-sm"
                :class="isUnavailable(m) ? 'k63-ord-card-dim' : ''"
                :data-qa="'ord-card-' + m.id"
              >
                <view class="k63-ord-thumb-sm" :class="artCls(m, idx)" @click="onTapCard(m)">
                  <image v-if="picOf(m)" :src="picOf(m)" mode="aspectFill" class="k63-ord-img" />
                  <view v-else class="k63-ord-emblem-sm">
                    <text class="k63-ord-emblem-ch-sm">{{ emblemChar(m.name) }}</text>
                  </view>
                </view>
                <view class="k63-ord-info-sm">
                  <view class="min-w-0" @click="onTapCard(m)">
                    <view class="k63-ord-name truncate">{{ m.name }}</view>
                    <view v-if="m.desc" class="k63-ord-desc truncate">{{ m.desc }}</view>
                    <view v-if="itemTypeTag(m) || itemBadgeText(m)" class="k63-ord-tags-row">
                      <text v-if="itemTypeTag(m)" class="k63-ord-tag-grp">{{ itemTypeTag(m) }}</text>
                      <text v-if="itemBadgeText(m)" :class="isUnavailable(m) ? 'k63-ord-tag-dim' : 'k63-ord-tag-spec'">{{ itemBadgeText(m) }}</text>
                    </view>
                  </view>
                  <view class="k63-ord-foot">
                    <text class="k63-ord-price font-mono-num">{{ fmt(displayPriceOf(m)) }}{{ visibleSkusOf(m).length > 1 ? '起' : '' }}</text>
                    <view v-if="!isUnavailable(m)" class="shrink-0">
                      <view v-if="qtyOf(m.id) > 0" class="k63-ord-step">
                        <view class="k63-ord-sbtn font-mono-num" :data-qa="'ord-minus-' + m.id" @click.stop="decMenuDraft(m.id)">−</view>
                        <text class="k63-ord-sqty font-mono-num" :data-qa="'ord-qty-' + m.id" @click.stop="openQtyEdit('menu', m.id, m.name, qtyOf(m.id))">{{ qtyOf(m.id) }}</text>
                        <view class="k63-ord-sbtn k63-ord-sbtn-p font-mono-num" :data-qa="'ord-plus-' + m.id" @click.stop="needsSpecModal(m) ? openOrderSpecModal(m.id) : quickAddItem(m)">+</view>
                      </view>
                      <view v-else class="k63-ord-plus font-mono-num" :data-qa="'ord-add-' + m.id" @click.stop="needsSpecModal(m) ? openOrderSpecModal(m.id) : quickAddItem(m)">+</view>
                    </view>
                  </view>
                </view>
              </view>
            </view>

            <!-- 模式 2：商品大图（单列通栏大图卡） -->
            <view v-else-if="sec.displayMode === 2" class="k63-ord-list-lg">
              <view
                v-for="(m, idx) in sec.items"
                :key="m.id"
                class="k63-ord-card-lg"
                :class="isUnavailable(m) ? 'k63-ord-card-dim' : ''"
                :data-qa="'ord-card-' + m.id"
              >
                <view class="k63-ord-img-lg" :class="artCls(m, idx)" @click="onTapCard(m)">
                  <swiper
                    v-if="picsOf(m).length > 1"
                    class="k63-ord-img"
                    circular
                    indicator-dots
                    indicator-color="rgba(255,255,255,0.28)"
                    indicator-active-color="#CFD6E6"
                  >
                    <swiper-item v-for="(u, pi) in picsOf(m)" :key="pi">
                      <image :src="u" mode="aspectFill" class="k63-ord-img" />
                    </swiper-item>
                  </swiper>
                  <image v-else-if="picOf(m)" :src="picOf(m)" mode="aspectFill" class="k63-ord-img" />
                  <template v-else>
                    <view class="k63-ord-art-emblem">
                      <text class="k63-ord-art-ch">{{ emblemChar(m.name) }}</text>
                    </view>
                    <text class="k63-ord-art-en font-mono-num">{{ emblemEn(m) }}</text>
                  </template>
                  <text v-if="itemTypeTag(m)" class="k63-ord-grp-tag">{{ itemTypeTag(m) }}</text>
                  <text v-if="itemBadgeText(m)" :class="isUnavailable(m) ? 'k63-ord-spec-tag k63-ord-spec-tag-dim' : 'k63-ord-spec-tag'">{{ itemBadgeText(m) }}</text>
                </view>
                <view class="k63-ord-info-lg">
                  <view class="min-w-0" @click="onTapCard(m)">
                    <view class="k63-ord-name-lg truncate">{{ m.name }}</view>
                    <view v-if="m.desc" class="k63-ord-desc truncate">{{ m.desc }}</view>
                  </view>
                  <view class="k63-ord-foot">
                    <text class="k63-ord-price font-mono-num">{{ fmt(displayPriceOf(m)) }}{{ visibleSkusOf(m).length > 1 ? '起' : '' }}</text>
                    <view v-if="!isUnavailable(m)" class="shrink-0">
                      <view v-if="qtyOf(m.id) > 0" class="k63-ord-step">
                        <view class="k63-ord-sbtn font-mono-num" :data-qa="'ord-minus-' + m.id" @click.stop="decMenuDraft(m.id)">−</view>
                        <text class="k63-ord-sqty font-mono-num" :data-qa="'ord-qty-' + m.id" @click.stop="openQtyEdit('menu', m.id, m.name, qtyOf(m.id))">{{ qtyOf(m.id) }}</text>
                        <view class="k63-ord-sbtn k63-ord-sbtn-p font-mono-num" :data-qa="'ord-plus-' + m.id" @click.stop="needsSpecModal(m) ? openOrderSpecModal(m.id) : quickAddItem(m)">+</view>
                      </view>
                      <view v-else class="k63-ord-plus font-mono-num" :data-qa="'ord-add-' + m.id" @click.stop="needsSpecModal(m) ? openOrderSpecModal(m.id) : quickAddItem(m)">+</view>
                    </view>
                  </view>
                </view>
              </view>
            </view>

            <!-- 模式 4：无图（极简高密纯文字行） -->
            <view v-else-if="sec.displayMode === 4" class="k63-ord-list-noimg">
              <view
                v-for="m in sec.items"
                :key="m.id"
                class="k63-ord-card-noimg"
                :class="isUnavailable(m) ? 'k63-ord-card-dim' : ''"
                :data-qa="'ord-card-' + m.id"
              >
                <view class="k63-ord-noimg-main" @click="onTapCard(m)">
                  <view class="k63-ord-name truncate">{{ m.name }}</view>
                  <view v-if="m.desc" class="k63-ord-desc truncate">{{ m.desc }}</view>
                  <view v-if="itemTypeTag(m) || itemBadgeText(m)" class="k63-ord-tags-row">
                    <text v-if="itemTypeTag(m)" class="k63-ord-tag-grp">{{ itemTypeTag(m) }}</text>
                    <text v-if="itemBadgeText(m)" :class="isUnavailable(m) ? 'k63-ord-tag-dim' : 'k63-ord-tag-spec'">{{ itemBadgeText(m) }}</text>
                  </view>
                </view>
                <view class="k63-ord-noimg-r">
                  <text class="k63-ord-price font-mono-num">{{ fmt(displayPriceOf(m)) }}{{ visibleSkusOf(m).length > 1 ? '起' : '' }}</text>
                  <view v-if="!isUnavailable(m)" class="shrink-0">
                    <view v-if="qtyOf(m.id) > 0" class="k63-ord-step">
                      <view class="k63-ord-sbtn font-mono-num" :data-qa="'ord-minus-' + m.id" @click.stop="decMenuDraft(m.id)">−</view>
                      <text class="k63-ord-sqty font-mono-num" :data-qa="'ord-qty-' + m.id" @click.stop="openQtyEdit('menu', m.id, m.name, qtyOf(m.id))">{{ qtyOf(m.id) }}</text>
                      <view class="k63-ord-sbtn k63-ord-sbtn-p font-mono-num" :data-qa="'ord-plus-' + m.id" @click.stop="needsSpecModal(m) ? openOrderSpecModal(m.id) : quickAddItem(m)">+</view>
                    </view>
                    <view v-else class="k63-ord-plus font-mono-num" :data-qa="'ord-add-' + m.id" @click.stop="needsSpecModal(m) ? openOrderSpecModal(m.id) : quickAddItem(m)">+</view>
                  </view>
                </view>
              </view>
            </view>

            <!-- 模式 3：两列图（经典双列图文网格） -->
            <view v-else class="k63-ord-grid">
              <view
                v-for="(m, idx) in sec.items"
                :key="m.id"
                class="k63-ord-card"
                :class="isUnavailable(m) ? 'k63-ord-card-dim' : ''"
                :data-qa="'ord-card-' + m.id"
              >
                <!-- 图片区：1.0.9 #6 多图支持轮播滑动；#10 存酒态直加不弹做法框 -->
                <view class="k63-ord-img-box" :class="artCls(m, idx)" @click="onTapCard(m)">
                  <swiper
                    v-if="picsOf(m).length > 1"
                    class="k63-ord-img"
                    circular
                    indicator-dots
                    indicator-color="rgba(255,255,255,0.28)"
                    indicator-active-color="#CFD6E6"
                  >
                    <swiper-item v-for="(u, pi) in picsOf(m)" :key="pi">
                      <image :src="u" mode="aspectFill" class="k63-ord-img" />
                    </swiper-item>
                  </swiper>
                  <image v-else-if="picOf(m)" :src="picOf(m)" mode="aspectFill" class="k63-ord-img" />
                  <template v-else>
                    <view class="k63-ord-art-emblem">
                      <text class="k63-ord-art-ch">{{ emblemChar(m.name) }}</text>
                    </view>
                    <text class="k63-ord-art-en font-mono-num">{{ emblemEn(m) }}</text>
                  </template>
                  <text v-if="itemTypeTag(m)" class="k63-ord-grp-tag">{{ itemTypeTag(m) }}</text>
                  <text v-if="itemBadgeText(m)" :class="isUnavailable(m) ? 'k63-ord-spec-tag k63-ord-spec-tag-dim' : 'k63-ord-spec-tag'">{{ itemBadgeText(m) }}</text>
                </view>

                <!-- 信息区 + 价格与内联步进器（− N +） -->
                <view class="k63-ord-info">
                  <view class="min-w-0" @click="onTapCard(m)">
                    <view class="k63-ord-name truncate">{{ m.name }}</view>
                    <!-- 0.9.5 #6 点单界面不显示商品提成金额，仅展示口味/描述 -->
                    <view v-if="m.desc" class="k63-ord-desc truncate">{{ m.desc }}</view>
                  </view>
                  <view class="k63-ord-foot">
                    <text class="k63-ord-price font-mono-num">{{ fmt(displayPriceOf(m)) }}{{ visibleSkusOf(m).length > 1 ? '起' : '' }}</text>
                    <view v-if="!isUnavailable(m)" class="shrink-0">
                      <view v-if="qtyOf(m.id) > 0" class="k63-ord-step">
                        <view class="k63-ord-sbtn font-mono-num" :data-qa="'ord-minus-' + m.id" @click.stop="decMenuDraft(m.id)">−</view>
                        <text class="k63-ord-sqty font-mono-num" :data-qa="'ord-qty-' + m.id" @click.stop="openQtyEdit('menu', m.id, m.name, qtyOf(m.id))">{{ qtyOf(m.id) }}</text>
                        <view class="k63-ord-sbtn k63-ord-sbtn-p font-mono-num" :data-qa="'ord-plus-' + m.id" @click.stop="needsSpecModal(m) ? openOrderSpecModal(m.id) : quickAddItem(m)">+</view>
                      </view>
                      <view v-else class="k63-ord-plus font-mono-num" :data-qa="'ord-add-' + m.id" @click.stop="needsSpecModal(m) ? openOrderSpecModal(m.id) : quickAddItem(m)">+</view>
                    </view>
                  </view>
                </view>
              </view>
            </view>
          </view>
        </view>
      </scroll-view>
    </view>

    <!-- 左下角购物车展开抽屉 -->
    <view v-if="cartOpen && draftCount > 0" class="k63-staff-mask">
      <view class="absolute inset-0 bg-black/80" @click="cartOpen = false"></view>
      <view class="k63-cart-sheet k64-safe-b">
        <view class="flex items-center justify-between">
          <text class="text-sm font-semibold text-[#F3F4F8]">本轮已加购物车（{{ draftCount }} 份）</text>
          <text class="text-xs text-[#E06478]" data-qa="ord-cart-clear" @click="clearOrderDraft(); cartOpen = false">清空</text>
        </view>
        <view class="k63-cart-list no-scrollbar">
          <view v-for="d in state.orderDraft" :key="d.uid" class="k63-cart-row">
            <view class="min-w-0 flex-1">
              <view class="text-xs font-medium text-[#F3F4F8] truncate">{{ d.name }}</view>
              <view class="text-[10px] text-[#8E93A4] mt-0.5" style="white-space:normal;word-break:break-all;">{{ ((d._promoterName && (d.skuSpecText || d.recipeText)) ? '促销·' + d._promoterName + ' · ' : '') + (d.skuSpecText ? d.skuSpecText + ' · ' : (!d.recipeText ? ((d.spec || '标准') + ' · ') : '')) + (d.recipeText ? '做法：' + d.recipeText + ' · ' : '') + fmt(d.price) }}</view>
            </view>
            <view class="k63-ord-step">
              <view class="k63-ord-sbtn font-mono-num" @click="changeDraftItemQty(d.uid, -1); if (!state.orderDraft.length) cartOpen = false">−</view>
              <text class="k63-ord-sqty font-mono-num" @click.stop="openQtyEdit('draft', d.uid, d.name, d.qty)">{{ d.qty }}</text>
              <view class="k63-ord-sbtn k63-ord-sbtn-p font-mono-num" @click="changeDraftItemQty(d.uid, 1)">+</view>
            </view>
          </view>
        </view>
      </view>
    </view>

    <!-- 0.8.0 #10 手动输入数量弹窗 -->
    <view v-if="qtyModal" class="k63-cfm-mask">
      <view class="absolute inset-0 bg-black/80" @click="qtyModal = null"></view>
      <view class="k63-cfm-card" data-qa="ord-qty-modal">
        <view class="text-sm font-semibold text-[#F3F4F8] truncate">修改数量 · {{ qtyModal.name }}</view>
        <view class="text-[11px] text-[#8E93A4]">输入正整数份数（最高 99999），输入 0 将从购物车移除</view>
        <view class="k63-pay-cash-box">
          <input
            type="number"
            :maxlength="5"
            :value="qtyInput"
            :focus="!!qtyModal"
            placeholder="输入数量"
            placeholder-style="color:#5E667A"
            class="k63-pay-cash-in font-mono-num text-center"
            data-qa="ord-qty-input"
            @input="onQtyInput"
          />
        </view>
        <view class="grid grid-cols-4 gap-1.5">
          <view v-for="p in QTY_PRESETS" :key="p" class="as-btn py-1.5 rounded-full text-xs text-center font-mono-num" :class="Number(qtyInput) === p ? 'btn-silver' : 'btn-dark'" @click="qtyInput = String(p)">{{ p }}</view>
        </view>
        <view class="k63-pay-grid2">
          <view class="as-btn k63-pay-sub" @click="qtyModal = null">取消</view>
          <view class="as-btn k63-pay-wx" data-qa="ord-qty-confirm" @click="confirmQtyEdit()">确定</view>
        </view>
      </view>
    </view>

    <!-- 底部固定控制坞：仅点单模式只有购物车+结账；正常模式=购物车+落单+结账；赠送模式=购物车+赠送；存酒模式=购物车+存酒 -->
    <view class="k63-ord-dock" :class="isQuickMode ? '' : 'k64-safe-b'">
      <view class="k63-ord-cart-btn" data-qa="ord-cart-btn" @click="toggleCartDrawer()">
        <text class="k63-ord-cart-ico">🛒</text>
        <view v-if="draftCount > 0" class="k63-ord-badge font-mono-num">{{ draftCount > 999 ? '999+' : draftCount }}</view>
        <text class="k63-ord-cart-amt font-mono-num">{{ mode === 'store' ? `${draftCount} 支` : fmt(draftTotal) }}</text>
      </view>
      <view v-if="isQuickMode" class="flex-1 flex items-center justify-end">
        <view
          class="as-btn k63-ord-btn-pay"
          :class="draftCount > 0 ? '' : 'k63-ord-btn-dim'"
          style="min-width:144px;padding:0 24px;"
          data-qa="ord-quick-pay-btn"
          @click="onQuickCheckoutTap()"
        >结账付款</view>
      </view>
      <view v-else-if="mode === 'gift'" class="flex-1 flex items-center justify-end">
        <view
          class="as-btn k63-ord-btn-pay"
          :class="draftCount > 0 ? '' : 'k63-ord-btn-dim'"
          style="min-width:132px;padding:0 22px;"
          data-qa="ord-gift-submit-btn"
          @click="cartOpen = false; submitGiftDraft()"
        >赠送{{ draftCount > 0 ? `（${draftCount} 份）` : '' }}</view>
      </view>
      <view v-else-if="mode === 'store'" class="flex-1 flex items-center justify-end">
        <view
          class="as-btn k63-ord-btn-pay"
          :class="draftCount > 0 ? '' : 'k63-ord-btn-dim'"
          style="min-width:132px;padding:0 22px;"
          data-qa="ord-store-submit-btn"
          @click="cartOpen = false; submitStoreDraft()"
        >存酒{{ draftCount > 0 ? `（${draftCount} 支）` : '' }}</view>
      </view>
      <view v-else class="k63-ord-cta-row">
        <view
          class="as-btn k63-ord-btn-place"
          :class="draftCount > 0 ? '' : 'k63-ord-btn-dim'"
          data-qa="ord-submit-btn"
          @click="cartOpen = false; submitOrderDraft()"
        >落单出吧台票</view>
        <view
          class="as-btn k63-ord-btn-pay"
          :class="draftCount > 0 ? '' : 'k63-ord-btn-dim'"
          data-qa="ord-pay-btn"
          @click="cartOpen = false; submitAndCheckout()"
        >结账付款</view>
      </view>
    </view>
  </view>
  <view v-else class="flex-1 flex flex-col items-center justify-center gap-3 bg-[#09090D] px-6 text-center">
    <view class="text-sm text-[#CFD6E6]">当前桌台已变更或已清台</view>
    <view class="as-btn px-5 py-2.5 rounded-full btn-silver text-xs" @click="exitOrdering()">返回桌台</view>
  </view>
</template>
