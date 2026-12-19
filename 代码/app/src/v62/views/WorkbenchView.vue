<script setup lang="ts">
defineOptions({ options: { virtualHost: true } })
import { computed, onMounted, ref, watch } from 'vue'
import { me } from '@/utils/session'
import { state as coreState, showToast } from '../core'
import {
  live,
  shopIsOwner,
  leakBriefNow,
  leakBadCount,
  toggleAutoClearAfterPay,
  saveUnpaidCancelMinutesNow,
} from '../live'
import { openLeakSheet, leakCanSee } from '../logic/risk63'
import OrphanAlertBanner from '../components/OrphanAlertBanner.vue'
import {
  WB_GROUPS,
  WB_FEATURES,
  WB_FEATURE_MAP,
  WB_ICON_PATH,
  isWbFeatureVisible,
  loadWbPins,
  saveWbPins,
  dispatchWbFeature,
  type WbFeatureDef,
  type WbGroupId,
} from '../workbench/registry'

const state = coreState as any

const searchQuery = ref('')
const pinIds = ref<string[]>(loadWbPins())
const activeGroupId = ref<WbGroupId | null>(null)
const favOpen = ref(false)
const paramsOpen = ref(false)
const plannedFeature = ref<WbFeatureDef | null>(null)

const isBoss = computed(() => state.role === 'boss')

watch(
  () => [state.role, live.on, state.memberOn, state.canCash, me.shopId, me.userId],
  ([role, liveOn, _m, _c, shopId, userId], [prevRole, prevLiveOn, _pm, _pc, prevShopId, prevUserId]) => {
    pinIds.value = loadWbPins()
    if (role !== prevRole || liveOn !== prevLiveOn || shopId !== prevShopId || userId !== prevUserId) {
      activeGroupId.value = null
      favOpen.value = false
      paramsOpen.value = false
      plannedFeature.value = null
    }
  },
)

onMounted(() => {
  pinIds.value = loadWbPins()
})

// Bento 数据（全真口径，零假数据）
const apprSummary = computed(() => state.approvalSummary || { total: 0, voidCount: 0, swapCount: 0, overGiftCount: 0 })
const apprTotal = computed(() => Number(apprSummary.value.total || 0))
const apprSub = computed(() => {
  const s = apprSummary.value
  const parts: string[] = []
  if (s.voidCount > 0) parts.push('退品')
  if (s.swapCount > 0) parts.push('换品')
  if (s.overGiftCount > 0) parts.push('超额赠')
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

const pendingClearTables = computed(() =>
  (state.tables || []).filter((t: any) => t.status === 'pending_clear'),
)
const pendingClearCount = computed(() => pendingClearTables.value.length)
const pendingClearSub = computed(() => {
  if (!pendingClearTables.value.length) return '全部清爽'
  return pendingClearTables.value
    .slice(0, 2)
    .map((t: any) => t.name || t.tableNo || t.id)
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

// 常用 8 格 & 8 行目录
const visibleFeatures = computed(() => WB_FEATURES.filter((f) => isWbFeatureVisible(f)))

const favItems = computed(() =>
  pinIds.value
    .map((id) => WB_FEATURE_MAP[id])
    .filter((f): f is WbFeatureDef => !!f && isWbFeatureVisible(f))
    .slice(0, 8),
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
  state.subScreen = 'approvals'
}

function openReservationsScreen() {
  state.subScreen = 'reservations'
}

function jumpPendingClear() {
  state.tab = 'tables'
  state.subScreen = null
  state.statusFilter = 'paid'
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

// 钉选常用（仅以当前角色/模块下可见的有效列表为准，防止隐藏项幽灵占位锁死 8/8 或删空）
function effectivePinIds(): string[] {
  return pinIds.value
    .filter((id) => !!WB_FEATURE_MAP[id] && isWbFeatureVisible(WB_FEATURE_MAP[id]))
    .slice(0, 8)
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
    if (cur.length >= 8) {
      cur.pop()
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
    if (cur.length >= 8) {
      showToast('常用最多置顶 8 项')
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
              v-if="isBoss"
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
              v-if="isBoss"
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
                <text class="k63-wb-tile-lbl">{{ f.name }}</text>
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

    <!-- 底部抽屉 1：大类功能抽屉（单列大行 + 钉到常用） -->
    <view v-if="activeGroup" class="k63-wb-mask" data-qa="wb-cat-drawer">
      <view class="k63-wb-backdrop" @click="activeGroupId = null"></view>
      <view class="k63-wb-sheet">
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
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="k63-wb-sscroll no-scrollbar">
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

    <!-- 底部抽屉 2：管理常用 -->
    <view v-if="favOpen" class="k63-wb-mask" data-qa="wb-fav-drawer">
      <view class="k63-wb-backdrop" @click="favOpen = false"></view>
      <view class="k63-wb-sheet">
        <view class="k63-wb-handle"></view>
        <view class="k63-wb-shead">
          <text class="k63-wb-stitle">管理常用（{{ favItems.length }}/8）</text>
          <view class="k63-wb-sclose" hover-class="k63-press" :hover-stay-time="70" @click="favOpen = false">✕</view>
        </view>
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="k63-wb-sscroll no-scrollbar">
          <view class="k63-wb-sbody k64-safe-b">
            <view class="k63-wb-fgrid">
              <view
                v-for="f in visibleFeatures"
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
            <view class="k63-wb-btn-plat" hover-class="k63-press" :hover-stay-time="70" @click="favOpen = false">完成</view>
          </view>
        </scroll-view>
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
          <view class="k63-wb-fdesc">该功能即将上线，开放后可直接在此使用。</view>
          <view class="k63-wb-btn-plat" hover-class="k63-press" :hover-stay-time="70" @click="plannedFeature = null">知道了</view>
        </view>
      </view>
    </view>
  </view>
</template>
