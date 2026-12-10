<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.3 桌台页：照母本（界面稿/6.3-全端升级方案/1kb_v63_studio.html）renderTablesView() / renderTableCard() 原样搬的
// （结构、类名、文字、顺序都不改；样式全在 styles/k63.css，由 make_v63_css.py 从母本里取，这里不写样式）。
// 不收 props：数据直接读 core 里的 state（state.tables / state.areaFilter / state.statusFilter），
// 点了以后调的就是母本 onclick 里的那几个函数（logic/tables63.ts、logic/tables.ts）。
// 6.2 的那一版留在 备份/6.3桌台前-2026-12-10/。
import { live } from '../live'
import { computed } from 'vue'
import { state as coreState, fmt, tableUnpaidSpend, tableTotalSpend } from '../core'
import { handleLiveEvent, openEmptyTableSheet, openReservedTableSheet, openPendingClearSheet, openTableDetail } from '../logic/tables'
import { selectTableStatus, selectTableArea, getTableVisualState, cashCallRows, canCash, openPendingCashSheet } from '../logic/tables63'

const state = coreState as any

// renderTablesView() 里拼 HTML 之前先算好的那几样
const counts = computed(() => {
  const c: Record<string, number> = { empty: 0, reserved: 0, opened: 0, paid: 0, postpay: 0 }
  state.tables.forEach((t: any) => { c[getTableVisualState(t)]++ })
  return c
})

const cashCallList = computed<any[]>(() => cashCallRows())
const cashCallIds = computed(() => cashCallList.value.map((x: any) => x.tid).filter((x: string, i: number, a: string[]) => a.indexOf(x) === i).join('/'))
const cashCallAmt = computed(() => cashCallList.value.reduce((s: number, t: any) => s + t.amount, 0))

// 母本里区域是写死的五个；真数据用店里自己建的区域
const areas = computed<string[]>(() => (live.on ? ['全部', ...Array.from(new Set(state.tables.map((t: any) => t.area).filter(Boolean))) as string[]] : ['全部', '大厅', '吧台', '露台', '包厢']))
const areaOn = (a: string) => state.areaFilter === a && state.statusFilter === 'all'
const filtered = computed(() =>
  state.tables.filter((t: any) => {
    if (state.areaFilter !== '全部' && t.area !== state.areaFilter) return false
    if (state.statusFilter === 'all') return true
    return getTableVisualState(t) === state.statusFilter
  })
)

const legend = computed(() => [
  { id: 'empty', label: '空台', num: counts.value.empty, dot: 'k63-dot-empty', color: '#B8C0D2' },
  { id: 'reserved', label: '预订', num: counts.value.reserved, dot: 'k63-dot-purple', color: '#D7C2FF' },
  { id: 'opened', label: '开台', num: counts.value.opened, dot: 'k63-dot-amber', color: '#F9CF7E' },
  { id: 'paid', label: '消费', num: counts.value.paid, dot: 'k63-dot-red', color: '#FF7892' },
  { id: 'postpay', label: '后结', num: counts.value.postpay, dot: 'k63-dot-blue', color: '#90BCFF' }
])

// renderTableCard(t) 里先算好的那几个数
const cards = computed(() =>
  filtered.value.map((t: any) => {
    const vs = getTableVisualState(t)
    const unpaid = tableUnpaidSpend(t)
    const spend = tableTotalSpend(t)
    const pct = t.minSpend > 0 ? Math.min(100, Math.round((spend / t.minSpend) * 100)) : 0
    return { t, vs, unpaid, spend, pct, isEmpty: vs === 'empty', isRes: vs === 'reserved', isOpened: vs === 'opened', isPaid: vs === 'paid', subs: (t.subBills || []).length }
  })
)

// 真数据下还有"已结清没清台"的桌：样子照母本归到空台，点开还是原来的清台面板（直接开台后端不认）
const tapEmpty = (t: any) => (t.status === 'pending_clear' ? openPendingClearSheet(t.id) : openEmptyTableSheet(t.id))

// 顶上的实时任务条母本没有；真数据下留着（客人扫码下单要认领、申请取存酒、呼叫服务都靠它），演示模式不出
const topEv = computed(() => (state.liveEvents || [])[0])
</script>

<template>
  <view class="flex-1 flex flex-col overflow-hidden">
    <!-- Top Row: Area Tabs Aligned with WeChat Capsule -->
    <view class="k63-area-top no-scrollbar">
      <view
        v-for="a in areas"
        :key="a"
        class="k63-area-btn"
        :class="areaOn(a) ? 'k63-area-btn-on' : ''"
        :data-qa="a === '全部' ? 'tables-area-all' : 'tables-area-' + a"
        @click="selectTableArea(a)"
      >{{ a }}</view>
    </view>

    <!-- Single-Row Frameless 5-State Legend & Filter Bar -->
    <view class="k63-status-row">
      <view
        v-for="s in legend"
        :key="s.id"
        class="k63-dot-btn"
        :class="state.statusFilter === s.id ? 'k63-dot-btn-on' : ''"
        :data-qa="'tables-state-' + s.id"
        @click="selectTableStatus(s.id)"
      >
        <view class="k63-dot" :class="s.dot"></view>
        <text>{{ s.label }}</text>
        <text class="font-mono-num" :style="'color:' + s.color + ';font-weight:500;'">{{ s.num }}</text>
      </view>
    </view>

    <!-- 母本没有这一条：只有真数据下才出（见上面 topEv 的说明），样子是 6.2 原来的 -->
    <view
      v-if="live.on && topEv"
      class="mx-5 mt-2 p-2.5 px-3.5 rounded-2xl flex items-center justify-between gap-2 cursor-pointer fade-in"
      :class="topEv.kind === 'qr_known' ? 'card-metal' : 'card-crimson'"
      data-qa="tables-live-event"
      @click="handleLiveEvent(topEv.id)"
    >
      <view class="min-w-0">
        <view class="flex items-center gap-1.5">
          <view class="w-1.5 h-1.5 rounded-full shrink-0" :class="topEv.kind === 'qr_known' ? 'bg-[#CFD6E6]' : 'bg-[#C4253D]'"></view>
          <text class="text-xs text-[#F3F4F8] truncate font-medium">{{ topEv.title }}</text>
        </view>
        <view class="text-[10px] text-[#8E93A4] truncate mt-0.5 pl-3">{{ topEv.sub }}</view>
      </view>
      <view class="px-3 py-1 rounded-full text-[11px] shrink-0" :class="topEv.kind === 'qr_known' ? 'btn-dark text-[#F3F4F8]' : 'btn-vapor'">{{ topEv.cta }}</view>
    </view>

    <view v-if="cashCallList.length > 0" class="k63-cash-bar font-mono-num" data-qa="tables-cash-bar" @click="openPendingCashSheet()">
      <text>● 吧台待收现金 · {{ cashCallIds }} 呼叫收银</text>
      <text style="font-weight:600;">{{ fmt(cashCallAmt) }} {{ canCash() ? '去入箱' : '待吧台收' }} ›</text>
    </view>

    <!-- 3-Column 5-State Luxury Dark-Glass Sculpted Floor Grid -->
    <scroll-view scroll-y enhanced class="flex-1 overflow-y-auto no-scrollbar" :show-scrollbar="false">
      <view class="k63-tbl-grid no-scrollbar">
        <view v-if="filtered.length === 0" class="col-span-3 py-12 text-center text-xs text-[#63697B]">该状态下暂无桌台</view>
        <template v-for="c in cards" :key="c.t.id">
          <!-- 空台 -->
          <view v-if="c.isEmpty" class="k63-tbl-card k63-tbl-empty" :data-qa="'table-card-' + c.t.id" @click="tapEmpty(c.t)">
            <view class="flex items-center justify-between w-full">
              <text class="font-display text-[16px] font-medium k63-empty-id">{{ c.t.id }}</text>
              <text class="text-[10px] k63-empty-sub">{{ c.t.seats }}座</text>
            </view>
            <view class="w-full">
              <view class="text-[11px] k63-empty-sub">空台</view>
              <view v-if="c.t.minSpend > 0" class="text-[9.5px] k63-empty-id font-mono-num mt-1">低消 {{ fmt(c.t.minSpend) }}</view>
            </view>
          </view>
          <!-- 预订 -->
          <view v-else-if="c.isRes" class="k63-tbl-card k63-tbl-res" :data-qa="'table-card-' + c.t.id" @click="openReservedTableSheet(c.t.id)">
            <view class="flex items-center justify-between w-full gap-1">
              <text class="font-display text-[16px] font-semibold text-[#F4F6FA]">{{ c.t.id }}</text>
              <text class="k63-purple-pill font-mono-num">订 {{ c.t.reserveTime }}</text>
            </view>
            <view class="w-full">
              <view class="text-[12px] font-medium text-[#F4F6FA] truncate">{{ c.t.reserveName }} · {{ c.t.guests }}人</view>
              <view class="k63-purple-sub font-mono-num truncate">{{ c.t.deposit > 0 ? '定金 ' + fmt(c.t.deposit) : '已锁台' }}</view>
            </view>
          </view>
          <!-- 开台（已开台、还没点酒） -->
          <view v-else-if="c.isOpened" class="k63-tbl-card k63-tbl-opened" :data-qa="'table-card-' + c.t.id" @click="openTableDetail(c.t.id)">
            <view class="flex items-center justify-between w-full gap-1">
              <text class="font-display text-[16px] font-semibold text-[#FFFFFF]">{{ c.t.id }}</text>
              <text class="text-[10px] k63-amber-badge">{{ c.t.guests }}人</text>
            </view>
            <view class="w-full">
              <view class="k63-tbl-amt font-mono-num">¥0</view>
              <view class="k63-amber-sub">已开台 · 待点酒</view>
              <view class="flex items-center justify-between text-[10px] text-[#9DA4B8] mt-2">
                <text class="truncate">{{ c.t.staff || '未认领' }}</text>
                <text class="font-mono-num text-[#6B7184]">{{ c.t.openedAt }}</text>
              </view>
            </view>
          </view>
          <!-- 消费（已付消费中） -->
          <view v-else-if="c.isPaid" class="k63-tbl-card k63-tbl-paid" :data-qa="'table-card-' + c.t.id" @click="openTableDetail(c.t.id)">
            <view class="flex items-center justify-between w-full gap-1">
              <view class="flex items-center gap-1 min-w-0">
                <text class="font-display text-[16px] font-semibold text-[#FFFFFF]">{{ c.t.id }}</text>
                <text v-if="c.subs > 1" class="k63-tbl-tag">搭{{ c.subs }}</text>
              </view>
              <text class="text-[10px] k63-red-badge">{{ c.t.guests }}人</text>
            </view>
            <view class="w-full">
              <view class="k63-tbl-amt font-mono-num truncate">{{ fmt(c.spend) }}</view>
              <view class="k63-red-sub">已付消费中</view>
              <view class="flex items-center justify-between text-[10px] text-[#9DA4B8] mt-2">
                <text class="truncate">{{ c.t.staff || '未认领' }}</text>
                <text class="font-mono-num text-[#6B7184]">{{ c.t.openedAt }}</text>
              </view>
            </view>
          </view>
          <!-- 后结（后结未付 · 冰川蓝） -->
          <view v-else class="k63-tbl-card k63-tbl-postpay" :data-qa="'table-card-' + c.t.id" @click="openTableDetail(c.t.id)">
            <view class="flex items-center justify-between w-full gap-1">
              <view class="flex items-center gap-1 min-w-0">
                <text class="font-display text-[16px] font-semibold text-[#FFFFFF]">{{ c.t.id }}</text>
                <text v-if="c.t.linkedTo" class="k63-tbl-tag">联</text>
                <text v-if="c.subs > 1" class="k63-tbl-tag">搭{{ c.subs }}</text>
              </view>
              <text class="text-[10px] shrink-0" :class="c.t.cashCall ? 'k63-red-badge' : 'k63-blue-badge'">{{ c.t.cashCall ? '现金呼吧台' : c.t.guests + '人' }}</text>
            </view>
            <view class="w-full">
              <view class="k63-tbl-amt font-mono-num truncate">{{ fmt(c.unpaid) }}</view>
              <view class="truncate" :class="c.t.cashCall ? 'k63-red-sub' : 'k63-blue-sub'">{{ c.t.cashCall ? '待吧台收现' : '后结未付' }}</view>
              <view class="flex items-center justify-between text-[10px] text-[#9DA4B8] mt-2">
                <text class="truncate">{{ c.t.staff || '未认领' }}</text>
                <text class="font-mono-num text-[#6B7184]">{{ c.t.openedAt }}</text>
              </view>
              <view v-if="c.t.minSpend > 0" class="k63-min-track">
                <view :class="c.pct >= 100 ? 'k63-min-done' : 'k63-min-ing'" :style="`width:${c.pct}%`"></view>
              </view>
            </view>
          </view>
        </template>
      </view>
    </scroll-view>
  </view>
</template>
