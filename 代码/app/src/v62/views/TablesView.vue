<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.3 桌台页：照母本（界面稿/6.3-全端升级方案/1kb_v63_studio.html）renderTablesView() / renderTableCard() 原样搬的
// （结构、类名、文字、顺序都不改；样式全在 styles/k63.css，由 make_v63_css.py 从母本里取，这里不写样式）。
// 不收 props：数据直接读 core 里的 state（state.tables / state.areaFilter / state.statusFilter），
// 点了以后调的就是母本 onclick 里的那几个函数（logic/tables63.ts、logic/tables.ts）。
// 6.2 的那一版留在 备份/6.3桌台前-2026-12-10/。
import { live } from '../live'
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { state as coreState, tmp as coreTmp, fmt, showToast, tableUnpaidSpend, tableTotalSpend } from '../core'
import { handleLiveEvent, openEmptyTableSheet, openReservedTableSheet, openPendingClearSheet, openTableDetail } from '../logic/tables'
import { selectTableStatus, selectTableArea, getTableVisualState, tableGrouponMeta, formatOpenDuration, tableCustomerLabel, tableGiftAmount, tableTopupAmount, tableWineFlags, cashCallRows, canCash, openPendingCashSheet, tapCashCallCard, isCashRowMasked } from '../logic/tables63'
import { startOrdering } from '../logic/ordering'
import { startCheckout } from '../logic/checkout'
import { devicePrefs, tapHaptic } from '@/utils/devicePrefs'
import { me } from '@/utils/session'

const state = coreState as any
const tmp = coreTmp as any
let suppressNextTap = false
let suppressResetTimer: ReturnType<typeof setTimeout> | null = null
const openTableDirect = (tid: string) => {
  if (suppressNextTap) return
  tmp.returnToPendingCash = null
  tmp.returnToWorkClearBoard = null
  openTableDetail(tid)
}
function onCardTouchEnd() {
  if (!suppressNextTap) return
  if (suppressResetTimer) clearTimeout(suppressResetTimer)
  suppressResetTimer = setTimeout(() => {
    suppressNextTap = false
    suppressResetTimer = null
  }, 80)
}

// 1.0.11 新增#1 & rc2 P1-4：长按已开台桌台按本机设置直达点单/赠送/结账；拦截待清台红卡防误入已结单；touchend 延迟 80ms 复位防长按 ≥800ms 松手穿透叠窗
function onLongPressTable(t: any) {
  if (!t || (!devicePrefs.longPressTableEnabled && !(live.on && !!(me as any).longPressEnterTable))) return
  if (t.status === 'empty' || t.status === 'reserved') return
  if (suppressResetTimer) { clearTimeout(suppressResetTimer); suppressResetTimer = null }
  suppressNextTap = true
  tapHaptic()
  if (t.status === 'pending_clear') {
    openPendingClearSheet(t.id)
    return
  }
  tmp.returnToPendingCash = null
  tmp.returnToWorkClearBoard = null
  state.activeTableId = t.id
  state.activeSubBillIdx = 0
  const p = me.perms
  const isOwner = !!(p && p.owner)
  const hasGift = !live.on || isOwner || !!(p && p.canGift)
  const isGiftOnly = live.on && !isOwner && !!(p && p.canGift && !p.canCash && !p.canVoid && !p.canRefund && !p.canAdmin && !p.canShift && !p.canSeeSales)
  const target = isGiftOnly ? 'gift' : devicePrefs.longPressTableAction
  if (target === 'gift') {
    if (!hasGift) {
      showToast('当前账号无赠送权限，已改进入点单界面')
      startOrdering('order')
      return
    }
    startOrdering('gift')
    return
  }
  if (target === 'checkout') {
    startCheckout()
    return
  }
  startOrdering('order')
}
const nowMs = ref(Date.now())
let durTimer: ReturnType<typeof setInterval> | null = null
onMounted(() => { durTimer = setInterval(() => { nowMs.value = Date.now() }, 30000) })
onUnmounted(() => { if (durTimer) clearInterval(durTimer); durTimer = null })

// 当前选中区域下的全部桌台：第二排 5 态数字跟着上面区域联动（选「全部」算全场，选「露台」只算露台）
const areaTables = computed(() =>
  state.areaFilter === '全部'
    ? state.tables
    : state.tables.filter((t: any) => t.area === state.areaFilter)
)
// Opus 5.5 P1-2：「拼台中」占位卡归入「开台」统计与筛选桶，确保顶部各态合计 100% 等于「全部」且筛选「开台」时不丢失拼台中桌台
const tableFilterBucket = (t: any) => {
  const vs = getTableVisualState(t)
  return vs === 'sharing' ? 'opened' : vs
}
const counts = computed(() => {
  const c: Record<string, number> = { empty: 0, reserved: 0, opened: 0, paid: 0, postpay: 0, groupon: 0 }
  areaTables.value.forEach((t: any) => {
    const b = tableFilterBucket(t)
    c[b] = (c[b] || 0) + 1
  })
  return c
})

// 0.9.3 #9 待收现金横滑区：一张卡一张单（金额是后端算的该收多少）；没有待收时整块不出、不占高度
const cashCallList = computed<any[]>(() => cashCallRows())

// 母本里区域是写死的五个；真数据用店里自己建的区域
const areas = computed<string[]>(() => (live.on ? ['全部', ...Array.from(new Set(state.tables.map((t: any) => t.area).filter(Boolean))) as string[]] : ['全部', '大厅', '吧台', '露台', '包厢']))
// 第一排区域永远保持当前选中项高亮（不会在点了下面 5 态后整排灭灯）
const areaOn = (a: string) => state.areaFilter === a
const filtered = computed(() =>
  areaTables.value.filter((t: any) => state.statusFilter === 'all' || tableFilterBucket(t) === state.statusFilter)
)

const legend = computed(() => [
  { id: 'all', label: '全部', num: areaTables.value.length, dot: '', color: '#F4F6FA' },
  { id: 'empty', label: '空台', num: counts.value.empty, dot: 'k63-dot-empty', color: '#B8C0D2' },
  { id: 'reserved', label: '预订', num: counts.value.reserved, dot: 'k63-dot-purple', color: '#D7C2FF' },
  { id: 'opened', label: '开台', num: counts.value.opened, dot: 'k63-dot-amber', color: '#F5A855' },
  { id: 'paid', label: '消费', num: counts.value.paid, dot: 'k63-dot-red', color: '#FF7892' },
  { id: 'postpay', label: '后结', num: counts.value.postpay, dot: 'k63-dot-blue', color: '#90BCFF' },
  { id: 'groupon', label: '团购', num: counts.value.groupon, dot: 'k63-dot-rose', color: '#F5A6DF' }
])

const fmtPlain = (v: number) => {
  const n = Math.round((Number(v) || 0) * 100) / 100
  const parts = String(n).split('.')
  parts[0] = parts[0].replace(/\B(?=(\d{3})+(?!\d))/g, ',')
  return parts.join('.')
}

const fmtMinShort = (v: number) => {
  const n = Math.round(Number(v) || 0)
  if (n >= 10000) {
    const w = n / 10000
    return (Number.isInteger(w) ? String(w) : w.toFixed(1).replace(/\.0$/, '')) + 'w'
  }
  return fmtPlain(n)
}

// 1.1.0 Batch 1 + Batch 2 + P3：门店级桌台金额总开关 + 职位 4 项金额隐私遮罩（兼看 hideOrderAmount 与单卡 _amountMasked）+ 6 态自定义高对比暗场宝石色
const extPerms = computed<any>(() => (live.on && me.perms && !me.perms.owner && me.perms.extPerms) || null)
const showTableAmt = computed<boolean>(() => {
  if (!live.on) return true
  if ((me as any).showTableAmount === false) return false
  if (extPerms.value && (extPerms.value.hideTableCardAmount || extPerms.value.hideOrderAmount)) return false
  return true
})
const showTopupAmt = computed<boolean>(() => showTableAmt.value && !(extPerms.value && extPerms.value.hideTopupAmount))
const showGiftAmt = computed<boolean>(() => showTableAmt.value && !(extPerms.value && extPerms.value.hideGiftAmount))
const customColors = computed<Record<string, string>>(() => (live.on && (me as any).tableColors) || {})
function cardBgStyle(key: string): string {
  const hex = customColors.value && customColors.value[key]
  if (!hex || typeof hex !== 'string') return ''
  return `background:${hex};background-image:none;border-color:rgba(255,255,255,0.14);`
}

// renderTableCard(t) 里先算好的那几个数
const cards = computed(() =>
  filtered.value.map((t: any) => {
    const vs = getTableVisualState(t)
    const unpaid = tableUnpaidSpend(t)
    const spend = tableTotalSpend(t)
    const g = tableGrouponMeta(t)
    const dur = formatOpenDuration(t, nowMs.value)
    const customer = tableCustomerLabel(t)
    const topupAmt = tableTopupAmount(t)
    const giftAmt = tableGiftAmount(t)
    const cardAmtOn = showTableAmt.value && !t._amountMasked
    const topupNum = topupAmt > 0 ? (showTopupAmt.value && !t._amountMasked ? fmtPlain(topupAmt) : '--') : ''
    const giftNum = giftAmt > 0 ? (showGiftAmt.value && !t._amountMasked ? fmtPlain(giftAmt) : '--') : ''
    const postpayNum = unpaid > 0 && vs !== 'groupon' ? (cardAmtOn ? fmtPlain(unpaid) : '--') : ''
    const wine = tableWineFlags(t, state.lockers, state.liveEvents)
    const staffText = t.staff || '未认领'
    const heroAmt = vs === 'opened' ? 0 : (spend > 0 ? spend : unpaid)
    const heroAmtNum = cardAmtOn ? fmtPlain(heroAmt) : '--'
    const colorKey = vs === 'empty' ? 'empty' : vs === 'reserved' ? 'reserved' : (vs === 'opened' || vs === 'sharing') ? 'opened' : vs === 'groupon' ? 'groupon' : vs === 'paid' ? 'paid' : 'postpay'
    const bgStyle = cardBgStyle(colorKey)
    const hasMin = (Number(t.minSpend) || 0) > 0
    const minMet = cardAmtOn && hasMin && spend >= t.minSpend
    const minBadge = hasMin ? ('低' + fmtMinShort(t.minSpend) + (minMet ? '✓' : '')) : '无低消'
    const pct = cardAmtOn && hasMin ? Math.min(100, Math.round((spend / t.minSpend) * 100)) : 0
    return { t, vs, bgStyle, unpaid, spend, heroAmt, heroAmtNum, cardAmtOn, dur, customer, topupNum, giftNum, postpayNum, hasTake: wine.hasTake, hasStore: wine.hasStore, staffText, isWalkIn: t.staff === '自来客', hasMin, minMet, minBadge, pct, isEmpty: vs === 'empty', isSharing: vs === 'sharing', isRes: vs === 'reserved', isOpened: vs === 'opened', isGroup: vs === 'groupon', isPaid: vs === 'paid', hasGroup: g.hasGroup, subs: (t.subBills || []).length }
  })
)

// 真数据下还有"已结清没清台"的桌：样子照母本归到空台，点开还是原来的清台面板（直接开台后端不认）
const tapEmpty = (t: any) => (t.status === 'pending_clear' ? openPendingClearSheet(t.id) : openEmptyTableSheet(t.id))
// 0.9.1 #4 主桌清台后仍有拼台子单在座时显示「拼台中」并占用原桌：点击提示占用并直达首个拼台子单
const tapSharing = (t: any) => {
  const firstSub = Array.isArray(t.shareSubIds) && t.shareSubIds.length ? t.shareSubIds[0] : ''
  showToast(`${t.id} 拼台中（桌台已占用，全部拼台清台后释放）`)
  if (firstSub) openTableDirect(firstSub)
}

// 顶上的实时任务母本没有。真数据下只有要人去办的（呼叫服务、申请取酒、跨桌赠酒、空桌扫码要认领）才出，而且只是一条极细的单行；
// 熟桌扫码加单（只是提示）不出（live.ts 取任务时就拿掉了）。平时这里什么都没有，跟母本一样（Gemini 0.6.1 定的）
const topEv = computed(() => (state.liveEvents || []).find((e: any) => e.kind !== 'qr_known'))
</script>

<template>
  <view class="flex-1 flex flex-col overflow-hidden k63-tbl-bg">
    <!-- Top Row: Area Tabs Aligned with WeChat Capsule -->
    <!-- 区域这一行跟右上角微信胶囊水平对齐（--cap-top、--cap-h、--cap-right 是 Shell.vue 量的） -->
    <view class="k63-area-top no-scrollbar" style="margin-top:calc(var(--cap-top, 5px) - 5px)">
      <view
        v-for="a in areas"
        :key="a"
        class="k63-area-btn"
        :class="areaOn(a) ? 'k63-area-btn-on' : ''"
        :data-qa="a === '全部' ? 'tables-area-all' : 'tables-area-' + a"
        @click="selectTableArea(a)"
      >{{ a }}</view>
    </view>

    <!-- Single-Row Frameless Status Legend & Filter Bar (All + 5 States) -->
    <view class="k63-status-row no-scrollbar">
      <view
        v-for="s in legend"
        :key="s.id"
        class="k63-dot-btn"
        :class="state.statusFilter === s.id ? 'k63-dot-btn-on' : ''"
        :data-qa="'tables-state-' + s.id"
        @click="selectTableStatus(s.id)"
      >
        <view v-if="s.dot" class="k63-dot" :class="s.dot"></view>
        <text>{{ s.label }}</text>
        <text class="font-mono-num" :style="'color:' + s.color + ';font-weight:500;'">{{ s.num }}</text>
      </view>
    </view>

    <!-- 母本没有这一条：真数据下有要人去办的任务时才出，极细的一行 -->
    <view v-if="live.on && topEv" class="mx-5 mt-2 px-3.5 py-1.5 rounded-full card-crimson flex items-center justify-between gap-2 text-[11px] fade-in" data-qa="tables-live-event" @click="handleLiveEvent(topEv.id)">
      <view class="flex items-center gap-1.5 min-w-0">
        <view class="w-1.5 h-1.5 rounded-full shrink-0 bg-[#C4253D]"></view>
        <text class="text-[#F3F4F8] truncate">{{ topEv.title }}</text>
      </view>
      <text class="text-[#FF8DA3] shrink-0 whitespace-nowrap">{{ topEv.cta }} ›</text>
    </view>

    <!-- 0.9.3 #9 & 0.9.11 #9 & 1.0.1 PM-Bug#2 待收现金横滑区：与下方 3 列桌台卡片宽度与边距逐像素对齐，底留深黑呼吸边 -->
    <view v-if="cashCallList.length > 0" class="shrink-0 fade-in k63-cash-strip" data-qa="tables-cash-strip">
      <view class="flex items-center justify-between text-[11px] mb-1.5">
        <view class="flex items-center gap-1.5 min-w-0">
          <view class="w-1.5 h-1.5 rounded-full shrink-0 bg-[#C4253D]"></view>
          <text class="text-[#F3F4F8] truncate">待收款 · {{ cashCallList.length }} 单</text>
        </view>
        <text class="text-[#8E93A4] shrink-0" data-qa="tables-cash-all" @click="openPendingCashSheet()">{{ canCash() ? '全部 ›' : '待收款 ›' }}</text>
      </view>
      <scroll-view scroll-x enhanced :show-scrollbar="false" class="k63-cash-scroll no-scrollbar">
        <view class="k63-cash-track">
          <view
            v-for="c in cashCallList"
            :key="c.key"
            class="as-btn k63-cash-card card-crimson"
            :data-qa="'tables-cash-card-' + c.key"
            @click="tapCashCallCard(c)"
          >
            <view class="text-xs font-semibold text-[#F4F6FA] font-mono-num truncate">{{ c.tid }}{{ c.sub ? ' · 搭#' + c.sub : '' }}</view>
            <view class="font-mono-num text-lg font-medium text-[#FF8DA3] truncate">{{ isCashRowMasked(c) ? '--' : fmt(c.amount) }}</view>
            <view class="text-[10px] text-[#9DA4B8] font-mono-num truncate">{{ c.staff || '值班' }}{{ c.calledAt ? ' · ' + c.calledAt : c.openedAt ? ' · ' + c.openedAt : '' }}</view>
          </view>
        </view>
      </scroll-view>
    </view>

    <!-- 3-Column 5-State Luxury Dark-Glass Sculpted Floor Grid -->
    <scroll-view scroll-y enhanced class="flex-1 overflow-y-auto no-scrollbar" :show-scrollbar="false" style="height:0;min-height:0;">
      <view class="k63-tbl-grid no-scrollbar">
        <view v-if="filtered.length === 0" class="col-span-3 py-12 text-center text-xs text-[#63697B]">该状态下暂无桌台</view>
        <template v-for="c in cards" :key="c.t.id">
          <!-- 空台（方向 ① 精奢账本 · 哑光黑曜石底） -->
          <view v-if="c.isEmpty" class="k63-tbl-card k63-tbl-empty" :style="c.bgStyle" :data-qa="'table-card-' + c.t.id" @click="tapEmpty(c.t)">
            <view class="k63-d3-head">
              <text class="k63-d3-id k63-d3-id-dim font-display">{{ c.t.id }}</text>
              <text class="k63-d3-dur font-mono-num">{{ c.t.seats }}座</text>
            </view>
            <view class="k63-d3-body">
              <text v-if="c.t.minSpend > 0" class="k63-d1-empty-min font-mono-num">低消 {{ fmt(c.t.minSpend) }}</text>
            </view>
            <view class="k63-d3-foot">
              <text>空台</text>
            </view>
          </view>
          <!-- 拼台中占位卡（0.9.1 #4 主桌清台/撤台后仍有拼台子单在座，原桌保持占用不可新开） -->
          <view v-else-if="c.isSharing" class="k63-tbl-card k63-tbl-opened" :style="c.bgStyle" :data-qa="'table-card-' + c.t.id" @click="tapSharing(c.t)">
            <view class="k63-d3-head">
              <text class="k63-d3-id font-display">{{ c.t.id }}</text>
              <text class="k63-d1-stamp">拼</text>
            </view>
            <view class="k63-d3-body">
              <text class="text-sm font-semibold" style="color:#F5A855;">拼台中</text>
              <text class="k63-d3-cue truncate">{{ c.t.shareCount || 1 }} 桌拼台在座</text>
            </view>
            <view class="k63-d3-foot">
              <view class="k63-d3-who">
                <view class="k63-d3-dot k63-d3-dot-amber"></view>
                <text class="truncate">桌台占用中</text>
              </view>
            </view>
          </view>
          <!-- 预订（方向 ① 精奢账本 · 纯净星云紫玻璃卡，零斜纹，不显示定金） -->
          <view v-else-if="c.isRes" class="k63-tbl-card k63-tbl-res" :style="c.bgStyle" :data-qa="'table-card-' + c.t.id" @click="openReservedTableSheet(c.t.id)">
            <view class="k63-d3-head">
              <text class="k63-d3-id font-display">{{ c.t.id }}</text>
              <text class="k63-d3-dur k63-d3-dur-res font-mono-num">{{ c.t.reserveTime }}</text>
            </view>
            <view class="k63-d3-body">
              <text class="k63-d3-res-name truncate">{{ c.t.reserveName || '预订客人' }}</text>
              <text class="k63-d3-cue k63-d3-cue-res truncate">{{ c.t.remark || (c.t.guests ? c.t.guests + '位预订' : '预订锁台') }}</text>
            </view>
            <view class="k63-d3-foot">
              <view class="k63-d3-who">
                <view class="k63-d3-dot k63-d3-dot-purple"></view>
                <text class="truncate">{{ c.t.staff || '预订' }}</text>
              </view>
              <text class="k63-d3-min font-mono-num" :class="c.hasMin ? 'k63-d3-min-has' : 'k63-d3-min-none'">{{ c.minBadge }}</text>
            </view>
          </view>
          <!-- 在座四态（方向 ① 精奢账本 · 瑞士私行左右对位 + 经典暗玻璃全卡色彩区分，零绿色） -->
          <view
            v-else
            class="k63-tbl-card"
            :class="c.isOpened ? 'k63-tbl-opened' : c.isGroup ? 'k63-tbl-group' : c.isPaid ? 'k63-tbl-paid' : 'k63-tbl-postpay'"
            :style="c.bgStyle"
            :data-qa="'table-card-' + c.t.id"
            @click="openTableDirect(c.t.id)"
            @longpress="onLongPressTable(c.t)"
            @touchend="onCardTouchEnd()"
            @touchcancel="onCardTouchEnd()"
          >
            <view class="k63-d3-top">
              <view class="k63-d3-sub">
                <text class="k63-d3-time font-mono-num">{{ c.t.openedAt }}</text>
                <text class="k63-d3-dur font-mono-num">{{ c.dur }}</text>
              </view>
              <view class="k63-d3-head">
                <text class="k63-d3-id font-display">{{ c.t.id }}</text>
                <view v-if="c.hasTake || c.hasStore || c.t.linkedTo || c.t.isSubCard || c.subs > 1 || (c.hasGroup && !c.isGroup)" class="k63-d3-tags">
                  <text v-if="c.t.isSubCard" class="k63-d1-stamp">拼</text>
                  <text v-if="c.hasTake" class="k63-d1-stamp k63-d1-stamp-wine">取</text>
                  <text v-else-if="c.hasStore" class="k63-d1-stamp k63-d1-stamp-wine">存</text>
                  <text v-if="c.t.linkedTo" class="k63-d1-stamp">联</text>
                  <text v-if="c.subs > 1" class="k63-d1-stamp">搭{{ c.subs }}</text>
                  <text v-if="c.hasGroup && !c.isGroup" class="k63-d1-stamp">团</text>
                </view>
              </view>
              <text v-if="c.customer" class="k63-d3-member truncate">{{ c.customer }}</text>
            </view>
            <view class="k63-d3-body">
              <view class="k63-d1-amt font-mono-num">
                <text v-if="c.cardAmtOn" class="k63-d1-cur">¥</text>
                <text class="k63-d1-val truncate">{{ c.heroAmtNum }}</text>
              </view>
              <view v-if="c.topupNum || c.giftNum || c.postpayNum" class="k63-d1-ledger">
                <view v-if="c.topupNum" class="k63-d1-row">
                  <text class="k63-d1-k">充</text>
                  <text class="k63-d1-v font-mono-num">{{ c.topupNum }}</text>
                </view>
                <view v-if="c.giftNum" class="k63-d1-row">
                  <text class="k63-d1-k">赠</text>
                  <text class="k63-d1-v k63-d1-v-soft font-mono-num">{{ c.giftNum }}</text>
                </view>
                <view v-if="c.postpayNum" class="k63-d1-row">
                  <text class="k63-d1-k">后结</text>
                  <text class="k63-d1-v k63-d1-v-post font-mono-num">{{ c.postpayNum }}</text>
                </view>
              </view>
            </view>
            <view class="k63-d3-foot">
              <view class="k63-d3-who">
                <view class="k63-d3-dot" :class="c.isOpened ? 'k63-d3-dot-amber' : c.isGroup ? 'k63-d3-dot-rose' : c.isPaid ? 'k63-d3-dot-red' : 'k63-d3-dot-blue'"></view>
                <text class="truncate" :class="c.isWalkIn ? 'k63-tbl-walkin' : ''">{{ c.staffText }}</text>
              </view>
              <text class="k63-d3-min font-mono-num" :class="c.minMet ? 'k63-d3-min-met' : c.hasMin ? 'k63-d3-min-has' : 'k63-d3-min-none'">{{ c.minBadge }}</text>
            </view>
            <view v-if="c.t.minSpend > 0 && c.cardAmtOn" class="k63-min-track k63-min-abs">
              <view class="k63-min-fill" :class="c.isGroup ? 'k63-min-rose' : c.isPaid ? 'k63-min-red' : 'k63-min-blue'" :style="`width:${c.pct}%`"></view>
            </view>
          </view>
        </template>
      </view>
    </scroll-view>
  </view>
</template>
