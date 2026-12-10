<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 老板看板：照 Gemini 原型 renderBossDashboard() 原样搬的（结构、类名、文字都不改）。
// "营收脉搏"那条线原型是内嵌的 svg，小程序不认：照原型的坐标用 PulseChart 一笔笔画出来（不是贴图）。
import { computed } from 'vue'
import PulseChart from '../PulseChart.vue'
import { live, setBossRange } from '../live'
import { state as coreState, fmt, showToast, totalActiveUnpaid, openOverlay } from '../core'
import { toggleBossFeatureWine, openExpenseDetailModal, openCreditTabsModal, openAuditModal, openClosingPosterModal } from '../logic/boss'

const state = coreState as any

const ranges = [{ id: 'today', l: '今晚' }, { id: 'week', l: '本周' }, { id: 'month', l: '本月' }]
// 真数据下的时间段（2026-12-10 用户定的，原型只有上面三段）：一排七个，"客单"那一行不要了，位置让给这一排
const liveRanges = [{ id: 'today', l: '今日' }, { id: 'yesterday', l: '昨日' }, { id: 'week', l: '本周' }, { id: 'lastweek', l: '上周' }, { id: 'month', l: '本月' }, { id: 'lastmonth', l: '上月' }, { id: 'custom', l: '自定义' }]
const LOADING = { loading: true, label: '正在取数…', hot: [], team: [], logs: [], gift: 0, fixed: 0, expenses: [] }
// 看的不是今日时，下面几块（热销前三、团队业绩、风控）用这一段自己的数；今日和演示数据下是空，照原来的走
const extra = computed<any>(() => (live.on && state.bossRange !== 'today' ? (state.boardExtra && state.boardExtra.key === state.bossRange ? state.boardExtra : LOADING) : null))
const pickRange = (id: string) => (id === 'custom' ? openOverlay('BoardRangeSheet') : setBossRange(id))

const d = computed<any>(() => state.dashboardData[state.bossRange])
const varExp = computed(() => state.expenses.reduce((s: number, e: any) => s + e.amt, 0))
// 真数据：这一段的支出后端算好了（expTotal）；演示数据照原型拿固定日摊加零散的
const totalExp = computed(() => (d.value.expTotal != null ? d.value.expTotal : d.value.fixedDaily + varExp.value))
const net = computed(() => d.value.rev - totalExp.value)
const unpaidCredit = computed(() => state.creditTabs.filter((c: any) => !c.settled).reduce((s: number, c: any) => s + c.amt, 0))
const avg = computed(() => (d.value.orders ? Math.round(d.value.rev / d.value.orders) : 0))

const coords = computed<any[]>(() => {
  const pts = d.value.points
  const maxV = Math.max(...pts.map((p: any) => p.rev), 100)
  return pts.map((p: any, i: number) => ({ x: 16 + (i * (296 / (pts.length - 1))), y: 66 - Math.round((p.rev / maxV) * 48), ...p }))
})
const tip = computed<any>(() => (state.pulseTooltipIdx !== null ? coords.value[state.pulseTooltipIdx] : null))
const featuredOf = (tip: any) => { const m = state.menu.find((x: any) => x.id === tip.menuId); return !!(m && m.featured) }
const copyTip = (tip: any) => { if (tip.copy) uni.setClipboardData({ data: tip.copy, showToast: false }); showToast('已复制唤醒话术，可直接粘贴发微信') }
const topWines = computed<any[]>(() => extra.value ? extra.value.hot : [...state.menu].filter((m: any) => !m.isGroupPkg && (m.sales || 0) > 0).sort((a: any, b: any) => (b.sales || 0) - (a.sales || 0)).slice(0, 3))

</script>

<template>
  <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar fade-in">
    <view class="px-5 pb-8 space-y-4">
      <view class="pt-1 pr-28">
        <view class="text-[11px] text-[#8E93A4]">{{ extra ? extra.label + (extra.loading ? '' : ' · ' + liveRanges.find((r) => r.id === state.bossRange)!.l) : state.shift.name + ' · ' + (state.shift.closed ? '待老板验收交班' : '营业中') }}</view>
        <view class="font-mono-num text-[36px] leading-tight font-medium silver-text mt-0.5">{{ fmt(d.rev) }}</view>
      </view>

      <!-- 真数据：一排七个时间段，占原来"几单 · 客单 · 桌未结"那一行的位置（那一行用户定了不要） -->
      <view v-if="live.on" class="flex gap-1 bg-white/[0.04] p-0.5 rounded-full">
        <view v-for="r in liveRanges" :key="r.id" class="as-btn flex-1 py-1 rounded-full text-[10px] text-center whitespace-nowrap" :class="state.bossRange === r.id ? 'bg-[#E5E8F0] text-[#060609] font-semibold' : 'text-[#8E93A4]'" @click="pickRange(r.id)">{{ r.l }}</view>
      </view>
      <view v-else class="flex items-center justify-between">
        <view class="text-[11px] text-[#8E93A4] font-mono-num">{{ d.orders }}单 · 客单 {{ fmt(avg) }} · 桌未结 {{ fmt(totalActiveUnpaid()) }}</view>
        <view class="flex gap-1 bg-white/[0.04] p-0.5 rounded-full">
          <view v-for="r in ranges" :key="r.id" class="as-btn px-2.5 py-0.5 rounded-full text-[10px] text-center" :class="state.bossRange === r.id ? 'bg-[#E5E8F0] text-[#060609] font-semibold' : 'text-[#8E93A4]'" @click="state.bossRange = r.id; state.pulseTooltipIdx = null">{{ r.l }}</view>
        </view>
      </view>

      <view class="p-3.5 rounded-2xl card-metal relative">
        <view class="flex items-center justify-between text-[10px] text-[#8E93A4] mb-1">
          <text>营收脉搏</text>
          <!-- 这一班开了超过一天没交（只有真数据下会有）：右上角标红，横轴这时按天标 -->
          <text v-if="!tip && live.on && state.bossRange === 'today' && d.staleDays > 0" class="text-[#E06478] font-mono-num">已跨 {{ d.staleDays }} 天未交班</text>
          <text v-else class="text-[#CFD6E6] font-mono-num">{{ tip ? `${tip.t} 累计 ${fmt(tip.rev)} · ${tip.orders}单` : '点击节点查看时段累计' }}</text>
        </view>
        <PulseChart :coords="coords" :selected="state.pulseTooltipIdx" @pick="state.pulseTooltipIdx = $event" />
      </view>

      <view class="grid grid-cols-3 gap-2">
        <view class="as-btn p-3 rounded-2xl card-metal text-left" @click="openExpenseDetailModal()">
          <view class="text-[10px] text-[#8E93A4]">支出 ›</view>
          <view class="font-mono-num text-sm font-medium text-[#F3F4F8] mt-1">{{ fmt(totalExp) }}</view>
        </view>
        <view class="p-3 rounded-2xl card-metal">
          <view class="text-[10px] text-[#8E93A4]">净结余</view>
          <view class="font-mono-num text-sm font-medium mt-1" :class="net >= 0 ? 'text-[#CFD6E6]' : 'text-[#E06478]'">{{ fmt(net) }}</view>
        </view>
        <view class="as-btn p-3 rounded-2xl card-metal text-left" @click="openCreditTabsModal()">
          <view class="text-[10px] text-[#8E93A4]">签单未回 ›</view>
          <view class="font-mono-num text-sm font-medium text-[#E06478] mt-1">{{ fmt(unpaidCredit) }}</view>
        </view>
      </view>

      <view class="w-full p-3 rounded-2xl card-crimson flex items-center justify-between text-xs" @click="openAuditModal()">
        <text class="text-[#F3F4F8]">{{ state.shift.closed || state.shift.pendingAccept ? '有交班盲盘单待验收 · ' : '' }}风控 {{ extra ? extra.logs.length : state.auditLogs.length }} 条 · 赠 {{ fmt(extra ? extra.gift : state.shift.giftQuotaUsed) }}</text>
        <text class="text-[#E06478]">{{ state.shift.closed || state.shift.pendingAccept ? '验收 ›' : '查看 ›' }}</text>
      </view>

      <!-- 经营副驾和打烊战报说的是"现在"：翻到别的时间段时不出 -->
      <view v-if="!extra" class="p-4 rounded-2xl card-metal space-y-3">
        <view class="flex items-center justify-between">
          <text class="font-serif-bar text-sm text-[#F3F4F8]">今夜经营副驾</text>
          <view class="as-btn px-2.5 py-1 rounded-full btn-dark text-[10px] text-[#CFD6E6] text-center" @click="openClosingPosterModal()">打烊战报</view>
        </view>
        <view class="space-y-2.5 text-xs">
          <view v-for="(tip, ti) in state.copilot" :key="ti" class="flex items-center justify-between gap-2" :class="ti < state.copilot.length - 1 ? 'pb-2.5 border-b border-white/[0.06]' : ''">
            <view class="text-[#CFD2DC] leading-snug">{{ tip.text }}</view>
            <view v-if="tip.kind === 'feature'" class="as-btn px-2.5 py-1 rounded-full text-[10px] shrink-0 text-center" :class="featuredOf(tip) ? 'btn-silver' : 'btn-vapor'" @click="toggleBossFeatureWine(tip.menuId)">{{ featuredOf(tip) ? '已置顶' : '一键置顶' }}</view>
            <view v-else class="as-btn px-2.5 py-1 rounded-full btn-dark text-[10px] shrink-0 text-center" @click="copyTip(tip)">复制话术</view>
          </view>
          <view v-if="!state.copilot.length" class="text-[#8E93A4] leading-snug">今晚还没有要提醒的</view>
        </view>
      </view>

      <view class="grid grid-cols-2 gap-2">
        <view class="p-3.5 rounded-2xl card-metal space-y-1.5 text-[11px]">
          <view class="text-[10px] text-[#8E93A4]">热销前三</view>
          <view v-for="(w, i) in topWines" :key="w.id" class="flex justify-between gap-1"><text class="truncate text-[#E5E8F0]">{{ i + 1 }}. {{ w.name }}</text><text class="font-mono-num text-[#8E93A4] shrink-0">{{ w.sales }}份</text></view>
          <view v-if="live.on && !topWines.length" class="text-[#6A6E80]">{{ extra ? '这一段没卖出酒' : '还没卖出酒' }}</view>
        </view>
        <view class="p-3.5 rounded-2xl card-metal space-y-1.5 text-[11px]">
          <view class="text-[10px] text-[#8E93A4]">团队业绩</view>
          <view v-for="(p, pi) in (extra ? extra.team : state.teamPerf)" :key="pi" class="flex justify-between"><text :class="p.off ? 'text-[#6A6E80]' : ''">{{ p.name }}</text><text class="font-mono-num" :class="p.off ? 'text-[#6A6E80]' : 'text-[#CFD6E6]'">{{ p.text }}</text></view>
          <view v-if="live.on && !(extra ? extra.team : state.teamPerf).length" class="text-[#6A6E80]">{{ extra ? '这一段没有业绩' : '还没有人开张' }}</view>
        </view>
      </view>

      <view class="p-4 rounded-2xl card-metal space-y-2 text-xs">
        <view class="text-[11px] text-[#8E93A4] mb-1">实收构成（不含签单 · 实时恒等）</view>
        <view class="flex justify-between"><text>微信支付</text><text class="font-mono-num">{{ fmt(d.wxRev) }}</text></view>
        <view class="flex justify-between"><text>支付宝</text><text class="font-mono-num">{{ fmt(d.aliRev) }}</text></view>
        <view class="flex justify-between"><text>现金实收</text><text class="font-mono-num">{{ fmt(d.cashRev) }}</text></view>
        <view class="flex justify-between"><text>美团/抖音团购</text><text class="font-mono-num">{{ fmt(d.groupRev) }}</text></view>
      </view>
    </view>
  </scroll-view>
</template>
