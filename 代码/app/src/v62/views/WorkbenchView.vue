<script setup lang="ts">
defineOptions({ options: { virtualHost: true } })
import { computed, onMounted, ref, watch } from 'vue'
import { me, view } from '@/utils/session'
import { fmtMacro } from '@/utils/devicePrefs'
import { state as coreState, tmp as coreTmp, fmt, showToast, openOverlay, tableTotalSpend, tableUnpaidSpend } from '../core'
import {
  live,
  shopCan,
  shopIsOwner,
  leakBriefNow,
  leakBadCount,
  refreshShopHome,
  loadLeakBrief,
  refreshApprovalSummary,
  refreshMore,
  refreshOrders,
  refreshMenu,
  refreshBossBooks,
  loadClearBoard,
  toggleAutoClearAfterPay,
  saveUnpaidCancelMinutesNow,
} from '../live'
import { openLeakSheet, leakCanSee } from '../logic/risk63'
import { openShiftCloseModal, openAddExpenseModal } from '../logic/more'
import { openExpenseDetailModal, openCreditTabsModal, openAuditModal, openClosingPosterModal } from '../logic/boss'
import OrphanAlertBanner from '../components/OrphanAlertBanner.vue'
import {
  MAX_WB_PINS,
  WB_GROUPS,
  WB_FEATURES,
  WB_FEATURE_MAP,
  WB_PRESET_CARDS,
  WB_ICON_PATH,
  isWbFeatureVisible,
  loadWbPins,
  saveWbPins,
  loadWbCards,
  saveWbCards,
  dispatchWbFeature,
  type WbFeatureDef,
  type WbGroupId,
  type WbPresetCardId,
} from '../workbench/registry'

const state = coreState as any
const tmp = coreTmp as any

const searchQuery = ref('')
const pinIds = ref<string[]>(loadWbPins())
const enabledCardIds = ref<WbPresetCardId[]>(loadWbCards())
const activeGroupId = ref<WbGroupId | null>(null)
const favOpen = ref(false)
const paramsOpen = ref(false)
const plannedFeature = ref<WbFeatureDef | null>(null)

const isBoss = computed(() => state.role === 'boss')

function refreshWbLiveData() {
  if (!live.on || !live.ready) return
  refreshOrders().catch(() => {})
  refreshApprovalSummary().catch(() => {})
  refreshMore().catch(() => {})
  loadClearBoard().catch(() => {})
  if (!state.menu.length) refreshMenu().catch(() => {})
  if (shopCan()) refreshShopHome()
  if (isBoss.value) {
    if (leakCanSee()) loadLeakBrief()
    if (view.boardData) refreshBossBooks().catch(() => {})
  }
}

watch(
  () => [
    state.role,
    live.on,
    live.ready,
    state.memberOn,
    state.canCash,
    me.shopId,
    me.userId,
    me.owner,
    me.perms.canAdmin,
    me.perms.canSeeSales,
    me.perms.canPromo,
    me.perms.canShift,
    me.perms.canCash,
    view.ownOrPhone,
    me.perms.extPerms && Array.isArray(me.perms.extPerms.workbenchModules)
      ? me.perms.extPerms.workbenchModules.join(',')
      : '__null__',
  ],
  ([role, liveOn, ready, _m, _c, shopId, userId], [prevRole, prevLiveOn, prevReady, _pm, _pc, prevShopId, prevUserId]) => {
    pinIds.value = loadWbPins()
    enabledCardIds.value = loadWbCards()
    if (role !== prevRole || liveOn !== prevLiveOn || ready !== prevReady || shopId !== prevShopId || userId !== prevUserId) {
      if (role !== prevRole || liveOn !== prevLiveOn || shopId !== prevShopId || userId !== prevUserId) {
        activeGroupId.value = null
        favOpen.value = false
        paramsOpen.value = false
        plannedFeature.value = null
      }
      if (liveOn && ready) refreshWbLiveData()
    }
  },
)

onMounted(() => {
  pinIds.value = loadWbPins()
  enabledCardIds.value = loadWbCards()
  refreshWbLiveData()
})

// 当班快捷与老板今日账本（原 MoreView 收编，全真口径，零假数据）
const canShiftPill = computed(() => !live.on || !!me.owner || !!me.perms.canShift)
const canExpensePill = computed(() => !live.on || !!me.owner || (state.canCash !== false && !!me.perms.canCash))
const shiftCashExp = computed(() =>
  (state.expenses || []).filter((e: any) => e.isCash).reduce((s: number, e: any) => s + (Number(e.amt) || 0), 0),
)
const shiftWaiting = computed(() => !!(state.shift && (state.shift.closed || state.shift.pendingAccept)))
const todayData = computed<any>(() => (state.dashboardData && state.dashboardData.today) || {})
const totalExp = computed(() =>
  todayData.value.expTotal != null
    ? todayData.value.expTotal
    : (todayData.value.fixedDaily || 0) + (state.expenses || []).reduce((s: number, e: any) => s + (Number(e.amt) || 0), 0),
)
const netToday = computed(() => (todayData.value.rev || 0) - totalExp.value)
const unpaidCredit = computed(() =>
  (state.creditTabs || []).filter((c: any) => !c.settled).reduce((s: number, c: any) => s + (Number(c.amt) || 0), 0),
)
const auditCount = computed(() => (state.auditLogs || []).length)
const giftUsed = computed(() => (state.shift && state.shift.giftQuotaUsed) || 0)

function onShiftPillTap() {
  if (isBoss.value && shiftWaiting.value) {
    openAuditModal()
  } else {
    openShiftCloseModal()
  }
}

// Bento 数据（全真口径，零假数据）
const apprSummary = computed(() => state.approvalSummary || { total: 0, voidCount: 0, swapCount: 0, overGiftCount: 0, wineCount: 0, wineAuditRequired: false, canAuditWine: false })
const apprTotal = computed(() => Number(apprSummary.value.total || 0))
const apprSub = computed(() => {
  const s = apprSummary.value
  const parts: string[] = []
  if (s.voidCount > 0) parts.push('退品')
  if (s.swapCount > 0) parts.push('换品')
  if (s.overGiftCount > 0) parts.push('超额赠')
  if (s.wineCount > 0) parts.push('存酒')
  if (!parts.length) return apprTotal.value > 0 ? '待处理' : '全部已清'
  return parts.slice(0, 2).join(' · ')
})

const validOrders = computed(() => (state.orders || []).filter((o: any) => !o.reversed))
const todayOrderCount = computed(() => validOrders.value.length)

const sparkBars = computed(() => {
  const r7: number[] = (state.dashboardData && state.dashboardData.today && state.dashboardData.today.recent7) || []
  if (!r7.length) return []
  const src = r7.slice(-6)
  const max = Math.max(...src, 1)
  return src.map((v) => Math.max(4, Math.round((v / max) * 14)))
})

const tonightReservations = computed(() =>
  (state.reservations || []).filter((r: any) => !r.dateLabel || r.dateLabel === '今晚'),
)
const tonightResvCount = computed(() => tonightReservations.value.length)
const nextResvLabel = computed(() => {
  const list = tonightReservations.value
  if (!list.length) return '暂无预订'
  const first = list[0]
  const t = first && (first.time || first.arriveTime || '')
  return t ? `${t} 起` : `${list.length} 桌已锁`
})

// 1.0.4 #1 + Carbon P0-1 / Helium P2-1：真数据优先采用后端 /bar/order/clear-board 权威口径，兜底按物理桌严格排除反结账/定金/0元/低消差额桌
const pendingClearTables = computed(() => {
  if (live.on && Array.isArray(state.clearBoardClearable)) {
    return (state.clearBoardClearable as any[]).map((x: any) => ({
      id: String(x.tableNo || x.tableId || ''),
      name: String(x.tableNo || x.tableId || ''),
    }))
  }
  const byPhys = new Map<string, any[]>()
  ;((state.tables || []) as any[]).forEach((t: any) => {
    if (!t || t.status === 'empty' || t.status === 'reserved' || t.status === 'sharing') return
    const key = String(t.parentTableNo || t.id || '')
    if (!key) return
    const arr = byPhys.get(key) || []
    arr.push(t)
    byPhys.set(key, arr)
  })
  const out: { id: string; name: string }[] = []
  byPhys.forEach((cards, key) => {
    const allClearable = cards.every((c: any) => {
      if ((c.pendingVoidCount > 0) || c.cashCall) return false
      if (c.status === 'pending_clear') return true
      const sb = Array.isArray(c.subBills) && c.subBills[0]
      if (!sb || sb._reopened || (Number(c.deposit) || 0) > 0) return false
      const hasPaid = (Number(sb._paidNet) || 0) > 0 || (Number(sb.partialPaid) || 0) > 0
      const noOverpaid = !(Number(sb._overpaid) > 0)
      const noMinDiff = !(Number(sb._minDiff) > 0)
      return tableUnpaidSpend(c) === 0 && tableTotalSpend(c) > 0 && hasPaid && noOverpaid && noMinDiff
    })
    if (allClearable) out.push({ id: key, name: key })
  })
  return out
})
const pendingClearCount = computed(() => pendingClearTables.value.length)
const pendingClearSub = computed(() => {
  if (!pendingClearTables.value.length) return '全部清爽'
  return pendingClearTables.value
    .slice(0, 2)
    .map((t) => t.name || t.id)
    .join(' · ')
})

// 独立提醒条（诚实对应现行已可用的「经营体检」LeakCheckSheet）
const showInsightBar = computed(() => isBoss.value && (leakCanSee() || !live.on))
const insightText = computed(() => {
  if (!live.on) return '经营体检 · 登录真账号后查看账目与风控'
  const bad = leakBadCount(leakBriefNow())
  if (bad === null) return '经营体检 · 点击查看今日待查明细'
  if (bad > 0) return `经营体检 · 今日 ${bad} 项待查`
  return '经营体检 · 今日正常'
})

// 常用最多 20 格 & 8 行目录
const visibleFeatures = computed(() => WB_FEATURES.filter((f) => isWbFeatureVisible(f)))

const favItems = computed(() =>
  pinIds.value
    .map((id) => WB_FEATURE_MAP[id])
    .filter((f): f is WbFeatureDef => !!f && isWbFeatureVisible(f))
    .slice(0, MAX_WB_PINS),
)

// v1.3.0 #10：工作台预设卡片（基础设置卡片 / 财务卡片），严格按 isWbFeatureVisible 过滤权限并本地持久化显隐
const availablePresetCards = computed(() =>
  WB_PRESET_CARDS.map((card) => {
    const items = card.featureIds
      .map((id) => WB_FEATURE_MAP[id])
      .filter((f): f is WbFeatureDef => !!f && isWbFeatureVisible(f))
      .map((f) => ({
        feature: f,
        label: (card.labelOverrides && card.labelOverrides[f.id]) || f.name,
      }))
    const previewText = items.map((x) => x.label).join(' · ')
    return { ...card, items, previewText }
  }).filter((c) => c.items.length > 0),
)

const activePresetCards = computed(() =>
  availablePresetCards.value.filter((c) => enabledCardIds.value.includes(c.id)),
)

function isPresetCardOn(id: WbPresetCardId): boolean {
  return enabledCardIds.value.includes(id)
}

function togglePresetCard(id: WbPresetCardId) {
  const cur = enabledCardIds.value.slice()
  const idx = cur.indexOf(id)
  const def = WB_PRESET_CARDS.find((c) => c.id === id)
  const label = def ? def.drawerName : '卡片'
  if (idx >= 0) {
    cur.splice(idx, 1)
    showToast(`已从工作台隐藏「${label}」`)
  } else {
    cur.push(id)
    showToast(`已添加「${label}」到工作台`)
  }
  enabledCardIds.value = cur
  saveWbCards(cur)
}

const favGrouped = computed(() =>
  dirGroups.value.map((g) => ({
    ...g,
    pickedCount: g.items.filter((it) => isPinned(it.id)).length,
  })),
)

const dirGroups = computed(() =>
  WB_GROUPS.map((g) => {
    const items = visibleFeatures.value.filter((f) => f.group === g.id)
    if (!items.length) return null
    const summary = isBoss.value
      ? g.summary
      : items
          .map((it) => it.name.replace(/设置|管理|记录|活动|报表|列表/g, '') || it.name)
          .slice(0, 4)
          .join(' · ')
    const allPlanned = items.every((it) => !it.live)
    return { ...g, items, summary, allPlanned }
  }).filter((x): x is NonNullable<typeof x> => x !== null),
)

const searchHits = computed(() => {
  const q = searchQuery.value.trim().toLowerCase()
  if (!q) return []
  return visibleFeatures.value.filter((f) => {
    const g = WB_GROUPS.find((x) => x.id === f.group)
    const gName = g ? g.name : ''
    return f.name.toLowerCase().includes(q) || f.desc.toLowerCase().includes(q) || gName.includes(q)
  })
})

const activeGroup = computed(() => {
  if (!activeGroupId.value) return null
  return dirGroups.value.find((g) => g.id === activeGroupId.value) || null
})

function groupNameOf(gid: WbGroupId): string {
  const g = WB_GROUPS.find((x) => x.id === gid)
  return g ? g.name : ''
}

// 顶部 Bento 与提醒条动作
function openOrdersScreen() {
  state.subScreen = 'orders'
}

function openApprovalsScreen() {
  tmp.returnToWorkClearBoard = null
  state.subScreen = 'approvals'
}

function openReservationsScreen() {
  state.subScreen = 'reservations'
}

function jumpPendingClear() {
  openOverlay('WorkClearBoardModal', {})
}

function tapInsightBar() {
  if (live.on) openLeakSheet()
  else showToast('漏水体检：登录真账号后可用')
}

// 点击功能项
function tapFeature(f: WbFeatureDef) {
  activeGroupId.value = null
  const res = dispatchWbFeature(f)
  if (res === 'planned') {
    plannedFeature.value = f
  } else if (res === 'open_params') {
    paramsOpen.value = true
  }
}

// 钉选常用（仅以当前角色/模块下可见的有效列表为准，最多 20 项）
function effectivePinIds(): string[] {
  return pinIds.value
    .filter((id) => !!WB_FEATURE_MAP[id] && isWbFeatureVisible(WB_FEATURE_MAP[id]))
    .slice(0, MAX_WB_PINS)
}

function isPinned(id: string): boolean {
  return effectivePinIds().includes(id)
}

function togglePin(id: string) {
  const cur = effectivePinIds()
  const idx = cur.indexOf(id)
  if (idx >= 0) {
    if (cur.length <= 1) {
      showToast('至少保留 1 项常用')
      return
    }
    cur.splice(idx, 1)
    showToast('已移出常用')
  } else {
    if (cur.length >= MAX_WB_PINS) {
      showToast(`常用最多置顶 ${MAX_WB_PINS} 项`)
      return
    }
    cur.unshift(id)
    showToast('已钉到首页常用')
  }
  pinIds.value = cur
  saveWbPins(cur)
}

function toggleFavPick(id: string) {
  const cur = effectivePinIds()
  const idx = cur.indexOf(id)
  if (idx >= 0) {
    if (cur.length <= 1) {
      showToast('至少保留 1 项常用')
      return
    }
    cur.splice(idx, 1)
  } else {
    if (cur.length >= MAX_WB_PINS) {
      showToast(`常用最多置顶 ${MAX_WB_PINS} 项`)
      return
    }
    cur.push(id)
  }
  pinIds.value = cur
  saveWbPins(cur)
}

// 参数设置抽屉（加防连点锁，防弱网并发乱序覆盖）
const UNPAID_PRESETS = [0, 5, 10, 15, 30, 60]
const unpaidCancelCur = computed(() =>
  state.unpaidCancelMinutes != null ? Number(state.unpaidCancelMinutes) : 10,
)
const canToggleAutoClear = computed(() => !live.on || shopIsOwner())
const paramSaving = ref(false)

async function onToggleAutoClear() {
  if (paramSaving.value) return
  if (!live.on) {
    state.autoClearAfterPay = !state.autoClearAfterPay
    showToast(state.autoClearAfterPay ? '已开启付款后自动清台' : '已关闭付款后自动清台')
    return
  }
  paramSaving.value = true
  try {
    await toggleAutoClearAfterPay()
  } finally {
    paramSaving.value = false
  }
}

async function pickUnpaidCancel(mins: number) {
  if (paramSaving.value) return
  if (!live.on) {
    state.unpaidCancelMinutes = mins
    showToast(mins === 0 ? '已关闭自动取消' : `已设为 ${mins} 分钟`)
    return
  }
  paramSaving.value = true
  try {
    await saveUnpaidCancelMinutesNow(mins)
  } finally {
    paramSaving.value = false
  }
}
</script>

<template>
  <view class="k63-wb-page fade-in" data-qa="workbench-view">
    <!-- 顶栏：避让右上微信胶囊，放搜索胶囊 -->
    <view class="k63-wb-top">
      <view class="k63-wb-search">
        <image class="k63-wb-search-ico" :src="WB_ICON_PATH('search')" mode="aspectFit" />
        <input
          v-model="searchQuery"
          class="k63-wb-search-in"
          type="text"
          placeholder="搜索功能，如 盘点 / 打印 / 存酒"
          confirm-type="search"
        />
        <view
          v-if="searchQuery"
          class="k63-wb-search-clr"
          hover-class="k63-press"
          :hover-stay-time="70"
          @click="searchQuery = ''"
        >✕</view>
      </view>
    </view>

    <!-- 主内容滚动区 -->
    <scroll-view scroll-y enhanced :show-scrollbar="false" class="k63-wb-scroll no-scrollbar">
      <view class="k63-wb-body">
        <!-- 1.0.0 Batch 1（2A）：老板/店长工作台孤儿单显著提醒与一键原路退回 -->
        <OrphanAlertBanner v-if="live.on" />
        <!-- 搜索结果态 -->
        <template v-if="searchQuery.trim()">
          <view v-if="searchHits.length" class="k63-wb-slist">
            <view
              v-for="(f, idx) in searchHits"
              :key="f.id"
              class="k63-wb-frow"
              :class="[idx > 0 ? 'k63-wb-frow-sep' : '', f.live ? '' : 'k63-wb-tile-dim']"
              hover-class="k63-press"
              :hover-stay-time="70"
              @click="tapFeature(f)"
            >
              <view class="k63-wb-ico-box" :class="f.accent ? 'k63-wb-ico-ruby' : ''">
                <image class="k63-wb-ico" :src="WB_ICON_PATH(f.icon)" mode="aspectFit" />
              </view>
              <view class="k63-wb-fmain">
                <view class="k63-wb-fname-row">
                  <text class="k63-wb-fname">{{ f.name }}</text>
                  <text v-if="!f.live" class="k63-wb-tag-todo">待开发</text>
                </view>
                <view class="k63-wb-fdesc">{{ f.desc }}</view>
              </view>
              <text class="k63-wb-dir-sum">{{ groupNameOf(f.group) }} ›</text>
            </view>
          </view>
          <view v-else class="k63-wb-empty">未找到相关功能</view>
        </template>

        <!-- 常规主屏态 -->
        <template v-else>
          <!-- 块 1 · Bento 独立微卡（老板 2×2 / 店员 1×2） -->
          <view class="k63-wb-bento-grid">
            <view
              class="k63-wb-bento-card"
              hover-class="k63-press"
              :hover-stay-time="70"
              data-qa="wb-bento-approvals"
              @click="openApprovalsScreen()"
            >
              <view v-if="apprTotal > 0" class="k63-wb-spectrum"></view>
              <view class="k63-wb-bento-top">
                <view class="k63-wb-bento-lbl">
                  <view v-if="apprTotal > 0" class="k63-wb-dot-red"></view>
                  <text>待审批</text>
                </view>
                <text class="k63-wb-chev">›</text>
              </view>
              <view class="k63-wb-bento-bot">
                <view class="k63-wb-val-wrap">
                  <text class="font-mono-num k63-wb-num">{{ apprTotal }}</text>
                </view>
                <text class="k63-wb-sub">{{ apprSub }}</text>
              </view>
            </view>

            <view
              class="k63-wb-bento-card"
              hover-class="k63-press"
              :hover-stay-time="70"
              data-qa="wb-bento-orders"
              @click="openOrdersScreen()"
            >
              <view class="k63-wb-bento-top">
                <view class="k63-wb-bento-lbl"><text>今日订单</text></view>
                <text class="k63-wb-chev">›</text>
              </view>
              <view class="k63-wb-bento-bot">
                <view class="k63-wb-val-wrap">
                  <text class="font-mono-num k63-wb-num">{{ todayOrderCount }}</text>
                  <text class="k63-wb-unit">笔</text>
                </view>
                <view v-if="sparkBars.length" class="k63-wb-spark">
                  <view
                    v-for="(h, i) in sparkBars"
                    :key="i"
                    :class="i === sparkBars.length - 1 ? 'k63-wb-spark-bar-last' : 'k63-wb-spark-bar'"
                    :style="'height:' + h + 'px'"
                  ></view>
                </view>
              </view>
            </view>

            <view
              class="k63-wb-bento-card"
              hover-class="k63-press"
              :hover-stay-time="70"
              data-qa="wb-bento-reservations"
              @click="openReservationsScreen()"
            >
              <view class="k63-wb-bento-top">
                <view class="k63-wb-bento-lbl"><text>今晚预订</text></view>
                <text class="k63-wb-chev">›</text>
              </view>
              <view class="k63-wb-bento-bot">
                <view class="k63-wb-val-wrap">
                  <text class="font-mono-num k63-wb-num">{{ tonightResvCount }}</text>
                  <text class="k63-wb-unit">桌</text>
                </view>
                <text class="font-mono-num k63-wb-sub">{{ nextResvLabel }}</text>
              </view>
            </view>

            <view
              class="k63-wb-bento-card"
              hover-class="k63-press"
              :hover-stay-time="70"
              data-qa="wb-bento-clear"
              @click="jumpPendingClear()"
            >
              <view class="k63-wb-bento-top">
                <view class="k63-wb-bento-lbl"><text>待清台</text></view>
                <text class="k63-wb-chev">›</text>
              </view>
              <view class="k63-wb-bento-bot">
                <view class="k63-wb-val-wrap">
                  <text class="font-mono-num k63-wb-num">{{ pendingClearCount }}</text>
                  <text class="k63-wb-unit">桌</text>
                </view>
                <text class="k63-wb-sub">{{ pendingClearSub }}</text>
              </view>
            </view>
          </view>

          <!-- 块 1.5 · 当班双胶囊条（按交班/现金权限收口，单颗自适应整行防留白） -->
          <view
            v-if="canShiftPill || canExpensePill"
            class="wb-duty-row"
            :class="canShiftPill && canExpensePill ? '' : 'wb-duty-row-one'"
            data-qa="wb-duty-bar"
          >
            <view
              v-if="canShiftPill"
              class="wb-duty-pill"
              hover-class="k63-press"
              :hover-stay-time="70"
              data-qa="wb-shift-close"
              @click="onShiftPillTap()"
            >
              <view class="wb-duty-l">
                <view v-if="isBoss && shiftWaiting" class="k63-wb-dot-red"></view>
                <text class="wb-duty-name">交班盲盘</text>
              </view>
              <text class="wb-duty-sub" :class="isBoss && shiftWaiting ? 'wb-duty-sub-red' : ''">{{ isBoss && shiftWaiting ? '待验收 ›' : '去交班 ›' }}</text>
            </view>
            <view
              v-if="canExpensePill"
              class="wb-duty-pill"
              hover-class="k63-press"
              :hover-stay-time="70"
              data-qa="wb-cash-expense"
              @click="openAddExpenseModal()"
            >
              <text class="wb-duty-name">记现金支出</text>
              <text class="font-mono-num wb-duty-sub">{{ fmt(shiftCashExp) }} ›</text>
            </view>
          </view>

          <!-- 独立 1 行经营体检提醒条（仅老板/有体检权限可见） -->
          <view
            v-if="showInsightBar"
            class="k63-wb-insight"
            hover-class="k63-press"
            :hover-stay-time="70"
            data-qa="wb-insight-bar"
            @click="tapInsightBar()"
          >
            <view class="k63-wb-insight-l">
              <view class="k63-wb-insight-ico">
                <image class="k63-wb-insight-img" :src="WB_ICON_PATH('wine_audit')" mode="aspectFit" />
              </view>
              <text class="k63-wb-insight-txt">{{ insightText }}</text>
            </view>
            <text class="k63-wb-chev">›</text>
          </view>

          <!-- 块 1.8 · 老板今日经营账本（真数据老板可见，从原「更多」收编；3A 金额隐身白名单仅遮此处宏观账目） -->
          <view v-if="live.on && isBoss" class="wb-books-card" data-qa="wb-boss-books">
            <view class="wb-books-top">
              <view
                class="wb-books-cell"
                hover-class="k63-press"
                :hover-stay-time="70"
                data-qa="wb-expense"
                @click="openExpenseDetailModal()"
              >
                <text class="wb-books-lbl">今日支出 ›</text>
                <text class="font-mono-num wb-books-val">{{ fmtMacro(totalExp) }}</text>
              </view>
              <view class="wb-books-cell wb-books-sep">
                <text class="wb-books-lbl">今日净结余</text>
                <text class="font-mono-num wb-books-val" :class="netToday >= 0 ? 'wb-val-plat' : 'wb-val-red'">{{ fmtMacro(netToday) }}</text>
              </view>
              <view
                class="wb-books-cell wb-books-sep"
                hover-class="k63-press"
                :hover-stay-time="70"
                data-qa="wb-credit"
                @click="openCreditTabsModal()"
              >
                <text class="wb-books-lbl">签单未回 ›</text>
                <text class="font-mono-num wb-books-val" :class="unpaidCredit > 0 ? 'wb-val-red' : 'wb-val-plat'">{{ fmtMacro(unpaidCredit) }}</text>
              </view>
            </view>
            <view class="wb-books-foot">
              <view
                class="wb-books-act wb-books-act-l"
                hover-class="k63-press"
                :hover-stay-time="70"
                data-qa="wb-audit"
                @click="openAuditModal()"
              >
                <view v-if="shiftWaiting" class="k63-wb-dot-red"></view>
                <text class="wb-books-act-txt" :class="shiftWaiting ? 'wb-val-red' : ''">
                  {{ shiftWaiting ? '待验收 · ' : '' }}风控 {{ auditCount }} 条 · 赠 {{ fmtMacro(giftUsed) }} ›
                </text>
              </view>
              <view
                class="wb-books-act wb-books-act-r"
                hover-class="k63-press"
                :hover-stay-time="70"
                data-qa="wb-poster"
                @click="openClosingPosterModal()"
              >
                <text class="wb-books-poster">打烊战报 ›</text>
              </view>
            </view>
          </view>

          <!-- 块 2 · 常用 8 格 -->
          <view class="k63-wb-panel" data-qa="wb-fav-panel">
            <view class="k63-wb-panel-head">
              <view class="k63-wb-title-wrap">
                <view class="k63-wb-tick"></view>
                <text class="k63-wb-title">常用</text>
              </view>
              <view class="k63-wb-edit" hover-class="k63-press" :hover-stay-time="70" @click="favOpen = true">管理</view>
            </view>
            <view class="k63-wb-grid">
              <view
                v-for="f in favItems"
                :key="f.id"
                class="k63-wb-tile"
                :class="f.live ? '' : 'k63-wb-tile-dim'"
                hover-class="k63-press"
                :hover-stay-time="70"
                :data-qa="'wb-fav-' + f.id"
                @click="tapFeature(f)"
              >
                <view class="k63-wb-ico-box" :class="f.accent ? 'k63-wb-ico-ruby' : ''">
                  <image class="k63-wb-ico" :src="WB_ICON_PATH(f.icon)" mode="aspectFit" />
                  <view v-if="!f.live" class="k63-wb-tag-todo k63-wb-tag-pin">待开发</view>
                </view>
                <text class="k63-wb-tile-lbl wb-tile-lbl-fit">{{ f.name }}</text>
              </view>
            </view>
          </view>

          <!-- 块 2.5 · v1.3.0 #10 预设卡片（基础设置卡片 / 财务卡片，严格按权限过滤且支持管理抽屉一键显隐） -->
          <view
            v-for="card in activePresetCards"
            :key="card.id"
            class="k63-wb-panel"
            :data-qa="'wb-preset-panel-' + card.id"
          >
            <view class="k63-wb-panel-head">
              <view class="k63-wb-title-wrap">
                <view class="k63-wb-tick"></view>
                <text class="k63-wb-title">{{ card.name }}</text>
              </view>
              <view class="k63-wb-edit" hover-class="k63-press" :hover-stay-time="70" @click="favOpen = true">管理</view>
            </view>
            <view class="k63-wb-grid">
              <view
                v-for="item in card.items"
                :key="card.id + '-' + item.feature.id"
                class="k63-wb-tile"
                :class="item.feature.live ? '' : 'k63-wb-tile-dim'"
                hover-class="k63-press"
                :hover-stay-time="70"
                :data-qa="'wb-card-' + card.id + '-' + item.feature.id"
                @click="tapFeature(item.feature)"
              >
                <view class="k63-wb-ico-box" :class="item.feature.accent ? 'k63-wb-ico-ruby' : ''">
                  <image class="k63-wb-ico" :src="WB_ICON_PATH(item.feature.icon)" mode="aspectFit" />
                  <view v-if="!item.feature.live" class="k63-wb-tag-todo k63-wb-tag-pin">待开发</view>
                </view>
                <text class="k63-wb-tile-lbl wb-tile-lbl-fit">{{ item.label }}</text>
              </view>
            </view>
          </view>

          <!-- 块 3 · Apple 设置风全部功能目录 -->
          <view class="k63-wb-dir-panel" data-qa="wb-dir-panel">
            <view
              v-for="(g, idx) in dirGroups"
              :key="g.id"
              class="k63-wb-dir-row"
              :class="idx > 0 ? 'k63-wb-dir-sep' : ''"
              hover-class="k63-press"
              :hover-stay-time="70"
              :data-qa="'wb-dir-' + g.id"
              @click="activeGroupId = g.id"
            >
              <view class="k63-wb-dir-l">
                <view class="k63-wb-dir-ico">
                  <image class="k63-wb-dir-img" :src="WB_ICON_PATH(g.icon)" mode="aspectFit" />
                </view>
                <text class="k63-wb-dir-name">{{ g.name }}</text>
              </view>
              <view class="k63-wb-dir-r">
                <text class="k63-wb-dir-sum">{{ g.summary }}</text>
                <text v-if="g.allPlanned" class="k63-wb-tag-todo">待开发</text>
                <text class="k63-wb-chev">›</text>
              </view>
            </view>
          </view>
        </template>
      </view>
    </scroll-view>

    <!-- 底部抽屉 1：大类功能抽屉（1.0.2 #2 与报表抽屉高度统一固定 76vh） -->
    <view v-if="activeGroup" class="k63-wb-mask" data-qa="wb-cat-drawer">
      <view class="k63-wb-backdrop" @touchmove.stop.prevent @click="activeGroupId = null"></view>
      <view class="k63-wb-sheet k63-wb-sheet-fixed">
        <view class="k63-wb-handle"></view>
        <view class="k63-wb-shead">
          <view class="k63-wb-shead-l">
            <view class="k63-wb-dir-ico">
              <image class="k63-wb-dir-img" :src="WB_ICON_PATH(activeGroup.icon)" mode="aspectFit" />
            </view>
            <text class="k63-wb-stitle">{{ activeGroup.name }}</text>
          </view>
          <view class="k63-wb-sclose" hover-class="k63-press" :hover-stay-time="70" @click="activeGroupId = null">✕</view>
        </view>
        <scroll-view :key="activeGroup.id" scroll-y enhanced :show-scrollbar="false" class="k63-wb-sscroll no-scrollbar">
          <view class="k63-wb-sbody k64-safe-b">
            <view class="k63-wb-slist">
              <view
                v-for="(f, idx) in activeGroup.items"
                :key="f.id"
                class="k63-wb-frow"
                :class="[idx > 0 ? 'k63-wb-frow-sep' : '', f.live ? '' : 'k63-wb-tile-dim']"
                hover-class="k63-press"
                :hover-stay-time="70"
                :data-qa="'wb-item-' + f.id"
                @click="tapFeature(f)"
              >
                <view class="k63-wb-ico-box" :class="f.accent ? 'k63-wb-ico-ruby' : ''">
                  <image class="k63-wb-ico" :src="WB_ICON_PATH(f.icon)" mode="aspectFit" />
                </view>
                <view class="k63-wb-fmain">
                  <view class="k63-wb-fname-row">
                    <text class="k63-wb-fname">{{ f.name }}</text>
                    <text v-if="!f.live" class="k63-wb-tag-todo">待开发</text>
                  </view>
                  <view class="k63-wb-fdesc">{{ f.desc }}</view>
                </view>
                <view
                  class="k63-wb-pin"
                  :class="isPinned(f.id) ? 'k63-wb-pin-on' : ''"
                  hover-class="k63-press"
                  :hover-stay-time="70"
                  @click.stop="togglePin(f.id)"
                >
                  <image class="k63-wb-pin-img" :src="WB_ICON_PATH(isPinned(f.id) ? 'pin-on' : 'pin-off')" mode="aspectFit" />
                </view>
                <text class="k63-wb-chev">›</text>
              </view>
            </view>
          </view>
        </scroll-view>
      </view>
    </view>

    <!-- 底部抽屉 2：管理工作台（v1.3.0 #10 顶部预设卡片一键开关 + 下方常用快捷上限 20 项，完成按钮吸底） -->
    <view v-if="favOpen" class="k63-wb-mask" data-qa="wb-fav-drawer">
      <view class="k63-wb-backdrop" @touchmove.stop.prevent @click="favOpen = false"></view>
      <view class="k63-wb-sheet k63-wb-sheet-fixed">
        <view class="k63-wb-handle"></view>
        <view class="k63-wb-shead">
          <text class="k63-wb-stitle">工作台管理（常用 {{ favItems.length }}/{{ MAX_WB_PINS }}）</text>
          <view class="k63-wb-sclose" hover-class="k63-press" :hover-stay-time="70" @click="favOpen = false">✕</view>
        </view>
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="k63-wb-sscroll no-scrollbar">
          <view class="k63-wb-sbody">
            <!-- v1.3.0 #10：顶部预设卡片一键开关/添加 -->
            <view v-if="availablePresetCards.length" class="wb-preset-sec" data-qa="wb-preset-cards-sec">
              <view class="k63-wb-fsec-head k63-wb-fsec-first">
                <view class="k63-wb-fsec-l">
                  <view class="k63-wb-tick"></view>
                  <text class="k63-wb-fsec-name">预设卡片（一键展示到工作台）</text>
                </view>
                <text class="font-mono-num k63-wb-fsec-cnt">已开 {{ activePresetCards.length }}/{{ availablePresetCards.length }}</text>
              </view>
              <view class="k63-wb-slist">
                <view
                  v-for="(card, ci) in availablePresetCards"
                  :key="card.id"
                  class="wb-preset-row"
                  :class="ci > 0 ? 'k63-wb-frow-sep' : ''"
                  hover-class="k63-press"
                  :hover-stay-time="70"
                  :data-qa="'wb-card-toggle-' + card.id"
                  @click="togglePresetCard(card.id)"
                >
                  <view class="k63-wb-dir-ico">
                    <image class="k63-wb-dir-img" :src="WB_ICON_PATH(card.icon)" mode="aspectFit" />
                  </view>
                  <view class="k63-wb-fmain">
                    <view class="k63-wb-fname-row">
                      <text class="wb-preset-name">{{ card.drawerName }}</text>
                      <text class="font-mono-num wb-preset-cnt">{{ card.items.length }} 项</text>
                    </view>
                    <view class="wb-preset-desc">{{ card.previewText }}</view>
                  </view>
                  <view class="k63-wb-tog" :class="isPresetCardOn(card.id) ? 'k63-wb-tog-on' : ''">
                    <view :class="isPresetCardOn(card.id) ? 'k63-wb-tog-knob-on' : 'k63-wb-tog-knob'"></view>
                  </view>
                </view>
              </view>
              <view class="wb-preset-div">
                <text class="wb-preset-div-txt">常用快捷（最多 {{ MAX_WB_PINS }} 项）</text>
              </view>
            </view>

            <view v-for="(g, gi) in favGrouped" :key="g.id">
              <view class="k63-wb-fsec-head" :class="gi === 0 && !availablePresetCards.length ? 'k63-wb-fsec-first' : ''">
                <view class="k63-wb-fsec-l">
                  <view class="k63-wb-dir-ico" style="width:22px;height:22px;border-radius:7px;">
                    <image class="k63-wb-dir-img" style="width:13px;height:13px;" :src="WB_ICON_PATH(g.icon)" mode="aspectFit" />
                  </view>
                  <text class="k63-wb-fsec-name">{{ g.name }}</text>
                </view>
                <text class="font-mono-num k63-wb-fsec-cnt">已选 {{ g.pickedCount }}/{{ g.items.length }}</text>
              </view>
              <view class="k63-wb-fgrid">
                <view
                  v-for="f in g.items"
                  :key="f.id"
                  class="k63-wb-fpick"
                  :class="isPinned(f.id) ? 'k63-wb-fpick-on' : ''"
                  hover-class="k63-press"
                  :hover-stay-time="70"
                  @click="toggleFavPick(f.id)"
                >
                  <view>{{ f.name }}</view>
                  <view v-if="!f.live" class="k63-wb-fpick-sub">待开发</view>
                </view>
              </view>
            </view>
          </view>
        </scroll-view>
        <view class="k63-wb-sfoot">
          <view class="k63-wb-btn-plat" hover-class="k63-press" :hover-stay-time="70" @click="favOpen = false">完成（{{ favItems.length }}/{{ MAX_WB_PINS }}）</view>
        </view>
      </view>
    </view>

    <!-- 底部抽屉 3：最小参数设置 -->
    <view v-if="paramsOpen" class="k63-wb-mask" data-qa="wb-params-drawer">
      <view class="k63-wb-backdrop" @click="paramsOpen = false"></view>
      <view class="k63-wb-sheet">
        <view class="k63-wb-handle"></view>
        <view class="k63-wb-shead">
          <text class="k63-wb-stitle">参数设置</text>
          <view class="k63-wb-sclose" hover-class="k63-press" :hover-stay-time="70" @click="paramsOpen = false">✕</view>
        </view>
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="k63-wb-sscroll no-scrollbar">
          <view class="k63-wb-sbody k64-safe-b">
            <view class="k63-wb-slist">
              <view
                v-if="canToggleAutoClear"
                class="k63-wb-pr-row"
                hover-class="k63-press"
                :hover-stay-time="70"
                @click="onToggleAutoClear()"
              >
                <view class="k63-wb-fmain">
                  <view class="k63-wb-fname">付款后自动清台</view>
                  <view class="k63-wb-fdesc">{{ state.autoClearAfterPay ? '整单付完即刻清台回空桌' : '付完保留桌台便于续单' }}</view>
                </view>
                <view class="k63-wb-tog" :class="state.autoClearAfterPay ? 'k63-wb-tog-on' : ''">
                  <view :class="state.autoClearAfterPay ? 'k63-wb-tog-knob-on' : 'k63-wb-tog-knob'"></view>
                </view>
              </view>
              <view class="k63-wb-pr-row" :class="canToggleAutoClear ? 'k63-wb-frow-sep' : ''">
                <view class="k63-wb-fmain">
                  <view class="k63-wb-fname">未结订单自动取消</view>
                  <view class="k63-wb-fdesc">超时未付自动取消且不出票</view>
                </view>
                <text class="font-mono-num k63-wb-dir-sum">{{ unpaidCancelCur > 0 ? unpaidCancelCur + ' 分钟' : '已关闭' }}</text>
              </view>
              <view class="k63-wb-pr-chips">
                <view
                  v-for="m in UNPAID_PRESETS"
                  :key="m"
                  class="font-mono-num k63-wb-pr-chip"
                  :class="unpaidCancelCur === m ? 'k63-wb-pr-chip-on' : ''"
                  hover-class="k63-press"
                  :hover-stay-time="70"
                  @click="pickUnpaidCancel(m)"
                >{{ m === 0 ? '关闭' : m + ' 分钟' }}</view>
              </view>
            </view>
          </view>
        </scroll-view>
      </view>
    </view>

    <!-- 底部抽屉 4：即将上线轻弹层 -->
    <view v-if="plannedFeature" class="k63-wb-mask" data-qa="wb-planned-drawer">
      <view class="k63-wb-backdrop" @click="plannedFeature = null"></view>
      <view class="k63-wb-sheet">
        <view class="k63-wb-handle"></view>
        <view class="k63-wb-shead">
          <text class="k63-wb-stitle">{{ plannedFeature.name }}</text>
          <view class="k63-wb-sclose" hover-class="k63-press" :hover-stay-time="70" @click="plannedFeature = null">✕</view>
        </view>
        <view class="k63-wb-sbody k64-safe-b">
          <view class="k63-wb-fdesc">{{ plannedFeature.desc }}</view>
          <view class="k63-wb-fdesc wb-planned-hint">{{ plannedFeature.plannedHint || '该功能即将上线，开放后可直接在此使用。' }}</view>
          <view class="k63-wb-btn-plat" hover-class="k63-press" :hover-stay-time="70" @click="plannedFeature = null">知道了</view>
        </view>
      </view>
    </view>
  </view>
</template>

<style scoped>
.wb-duty-row {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}
.wb-duty-row-one {
  grid-template-columns: minmax(0, 1fr);
}
.wb-duty-pill {
  height: 44px;
  padding: 0 12px;
  border-radius: 14px;
  background: linear-gradient(180deg, rgba(255, 255, 255, 0.045) 0%, rgba(255, 255, 255, 0.02) 100%);
  border: 0.5px solid rgba(255, 255, 255, 0.08);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
}
.wb-duty-l {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.wb-duty-name {
  font-size: 12px;
  font-weight: 500;
  color: #E5E8F0;
  white-space: nowrap;
}
.wb-duty-sub {
  font-size: 11px;
  color: #8E93A4;
  white-space: nowrap;
  flex-shrink: 0;
}
.wb-duty-sub-red {
  color: #E06478;
  font-weight: 500;
}
.wb-staff-appr {
  height: 38px;
  padding: 0 13px;
  border-radius: 14px;
  background: rgba(196, 37, 61, 0.08);
  border: 0.5px solid rgba(196, 37, 61, 0.24);
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.wb-appr-badge {
  padding: 1px 6px;
  border-radius: 999px;
  background: #C4253D;
  color: #FFFFFF;
  font-size: 10px;
  line-height: 15px;
}
.wb-books-card {
  border-radius: 16px;
  background: #0F0F14;
  border: 0.5px solid rgba(255, 255, 255, 0.08);
  overflow: hidden;
}
.wb-books-top {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
}
.wb-books-cell {
  padding: 12px 10px 11px;
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}
.wb-books-sep {
  border-left: 0.5px solid rgba(255, 255, 255, 0.06);
}
.wb-books-lbl {
  font-size: 10px;
  color: #8E93A4;
  white-space: nowrap;
}
.wb-books-val {
  font-size: 14px;
  font-weight: 500;
  color: #E5E8F0;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.wb-val-plat {
  color: #CFD6E6;
}
.wb-val-red {
  color: #E06478;
}
.wb-books-foot {
  border-top: 0.5px solid rgba(255, 255, 255, 0.06);
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0 12px;
  height: 38px;
  gap: 8px;
}
.wb-books-act {
  display: flex;
  align-items: center;
  gap: 5px;
  min-width: 0;
  height: 100%;
}
.wb-books-act-l {
  flex: 1;
}
.wb-books-act-r {
  flex-shrink: 0;
  padding-left: 10px;
  border-left: 0.5px solid rgba(255, 255, 255, 0.06);
}
.wb-books-act-txt {
  font-size: 11px;
  color: #9FA5B5;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.wb-books-poster {
  font-size: 11px;
  font-weight: 500;
  color: #CFD6E6;
  white-space: nowrap;
}
.wb-tile-lbl-fit {
  max-width: 100%;
  padding: 0 2px;
  box-sizing: border-box;
  overflow: hidden;
  text-overflow: ellipsis;
}
.wb-preset-sec {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.wb-preset-row {
  padding: 11px 12px;
  display: flex;
  align-items: center;
  gap: 10px;
}
.wb-preset-name {
  font-size: 13.5px;
  font-weight: 500;
  color: #F1F3F8;
  line-height: 1.25;
}
.wb-preset-desc {
  font-size: 11px;
  color: #7E859A;
  margin-top: 3px;
  line-height: 1.35;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.wb-preset-cnt {
  font-size: 10px;
  color: #8E93A4;
  padding: 1px 6px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.06);
  flex-shrink: 0;
}
.wb-preset-div {
  padding-top: 6px;
  border-top: 0.5px solid rgba(255, 255, 255, 0.07);
}
.wb-preset-div-txt {
  font-size: 11px;
  color: #7D8498;
}
.wb-planned-hint {
  white-space: normal;
  line-height: 1.5;
  color: #B4BCCF;
}
</style>
