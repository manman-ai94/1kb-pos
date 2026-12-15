<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 0.9.0 #3 + #11 老板看板：
// - 顶部口径严格按参考图重排：
//   营业收入 = 营业实收 + 今日充值；营业实收 = 微信 + 支付宝 + 现金 + 团购；
//   营业额 = 营业实收 + 会员消费；微信支付宝 = 微信 + 支付宝
// - 底栏双拼卡左半边改为「桌台排行」（按桌台整体消费额），「存酒到期」已迁移至数字酒柜顶栏
// - 新增「管理审批」卡片 + 5 大可勾选卡片（桌台排行、酒水销售排行按分类、出品状况=售+赠、营销赠送金额点击看详情、服务员点单业绩排行）
// - 所有卡片支持老板自行勾选显隐（不勾选即隐藏）
import { computed, ref } from 'vue'
import PulseChart from '../PulseChart.vue'
import { live, saveDashboardCardConfig } from '../live'
import { me } from '@/utils/session'
import { state as coreState, tmp as coreTmp, fmt, showToast, totalActiveUnpaid, switchTab } from '../core'
import { openMemberSheet } from '../logic/member63'
import {
  V63_RANGES, v63Data, v63Label, v63ActiveBaseline, v63PulseReadout, v63Team,
  selectV63Range, selectV63Baseline, openV63ReconModal, openV63TeamModal,
} from '../logic/board63'

const state = coreState as any
const tmp = coreTmp as any

const ALL_CARD_DEFS = [
  { key: 'hero', label: '核心营收与渠道', desc: '营业收入、充值、营业额与五渠道明细' },
  { key: 'pulse', label: '实收脉搏走势', desc: '分时段实收曲线与对比基线' },
  { key: 'approval', label: '管理审批', desc: '退品、换品、超额赠送待审快捷入口' },
  { key: 'table_team', label: '桌台排行 & 营销业绩', desc: '桌台整体消费排行与营销业绩领奖台' },
  { key: 'product_rank', label: '酒水销售排行', desc: '按分类筛选查看酒水销量与销售额' },
  { key: 'output_status', label: '出品状况', desc: '单品出品总量（销售数量 + 赠送数量）' },
  { key: 'staff_gift', label: '营销赠送金额', desc: '各营销赠送金额汇总，点击看赠送商品详情' },
  { key: 'waiter_rank', label: '服务员点单业绩排行', desc: '按服务员实际点单金额独立排行' },
] as const

const DEFAULT_CARD_KEYS = ALL_CARD_DEFS.map((c) => c.key)
const visibleSet = computed<Set<string>>(() => {
  const cfg = state.dashboardVisibleCards
  if (Array.isArray(cfg)) return new Set(cfg)
  return new Set(DEFAULT_CARD_KEYS)
})
const showCard = (key: string) => visibleSet.value.has(key)

// 自定义看板模块弹窗
const cfgModalOpen = ref(false)
const cfgDraft = ref<string[]>([])
function openCardCfgModal() {
  cfgDraft.value = Array.from(visibleSet.value)
  cfgModalOpen.value = true
}
function toggleCfgKey(key: string) {
  if (cfgDraft.value.includes(key)) cfgDraft.value = cfgDraft.value.filter((k) => k !== key)
  else cfgDraft.value = [...cfgDraft.value, key]
}
async function confirmCardCfg() {
  const next = cfgDraft.value.slice()
  if (live.on) {
    const ok = await saveDashboardCardConfig(next)
    if (ok) cfgModalOpen.value = false
  } else {
    state.dashboardVisibleCards = next
    cfgModalOpen.value = false
    showToast('看板模块显示已更新')
  }
}

const d = computed<any>(() => v63Data())
const label = computed(() => v63Label(d.value))
const tapTopup = () => (live.on ? openMemberSheet() : showToast(`${label.value}会员充值 +${fmt(d.value.cardTopup || 0)}（预收现金流，计入卡池）`))

// 0.9.0 #3 参考图四大核心恒等式：
// 营业实收 = d.rev（微信 + 支付宝 + 现金 + 团购）
// 营业收入 = 营业实收 + 充值（d.rev + d.cardTopup）
// 营业额   = 营业实收 + 会员消费（d.rev + d.cardSpend）
// 微信支付宝 = 微信 + 支付宝（d.wxRev + d.aliRev）
const actualRev = computed(() => Number(d.value.rev || 0))
const topupVal = computed(() => Number(d.value.cardTopup || 0))
const cardSpendVal = computed(() => Number(d.value.cardSpend || 0))
const totalIncome = computed(() => Math.round((actualRev.value + topupVal.value) * 100) / 100)
const turnover = computed(() => Math.round((actualRev.value + cardSpendVal.value) * 100) / 100)
const wxAliSum = computed(() => Math.round((Number(d.value.wxRev || 0) + Number(d.value.aliRev || 0)) * 100) / 100)
const floating = computed(() => totalActiveUnpaid())
const base = computed<any>(() => v63ActiveBaseline(d.value))

const cmpOf = (bVal: number) => {
  const diff = (d.value.rev || 0) - bVal
  const pct = bVal > 0 ? Math.round((diff / bVal) * 100) : 0
  const sign = diff >= 0 ? '+' : '−'
  return { sign, down: diff < 0, val: `${sign}${fmt(Math.abs(diff))}`, pct: bVal > 0 ? `${sign}${Math.abs(pct)}%` : '' }
}
const cmpEntries = computed<any[]>(() => {
  const bl = d.value.baselines
  if (state.bossRange !== 'today' || !bl) return []
  return [
    { key: 'yesterday', label: '较昨日', b: bl.yesterday },
    { key: 'lastWeekDay', label: bl.lastWeekDay ? `较${bl.lastWeekDay.short}` : '', b: bl.lastWeekDay },
  ].filter((e) => e.b && e.b.points && e.b.points.length).map((e) => ({ ...e, on: state.bossBaselineKey === e.key, ...cmpOf(e.b.points[e.b.points.length - 1]) }))
})
const cmpSingle = computed<any>(() => {
  const b = base.value
  if (state.bossRange === 'today' || !b || !b.points || !b.points.length) return null
  const bVal = state.bossRange === 'yesterday' ? b.points[b.points.length - 1] : b.points.reduce((s: number, v: number) => s + v, 0)
  return { short: b.short, ...cmpOf(bVal) }
})

// 2+3 Channels
const ch = computed(() => {
  const v = d.value
  const settleTotal = Math.max((v.wxRev || 0) + (v.aliRev || 0) + (v.cashRev || 0) + (v.groupRev || 0) + (v.cardSpend || 0), 1)
  return {
    wxPct: Math.round(((v.wxRev || 0) / settleTotal) * 100),
    aliPct: Math.round(((v.aliRev || 0) / settleTotal) * 100),
    cashPct: (v.cashRev || 0) > 0 ? Math.max(4, Math.round(((v.cashRev || 0) / settleTotal) * 100)) : 0,
    grpPct: (v.groupRev || 0) > 0 ? Math.max(4, Math.round(((v.groupRev || 0) / settleTotal) * 100)) : 0,
    cardPct: (v.cardSpend || 0) > 0 ? Math.max(4, Math.round(((v.cardSpend || 0) / settleTotal) * 100)) : 0,
  }
})

const spark = computed<number[]>(() => {
  const r7: number[] = d.value.recent7 || []
  const rMax = Math.max(...r7, 1)
  return r7.map((v) => Math.max(3, Math.round((v / rMax) * 11)))
})

const ro = computed(() => v63PulseReadout(tmp.pulseScrub))
const pulsePts = computed<any[]>(() => d.value.points || [])
const pulseBase = computed<number[]>(() => (base.value && base.value.points) || [])
const introKey = computed(() => `${state.bossRange}|${state.bossRange === 'today' ? state.bossBaselineKey : ''}`)

// 营销业绩 Top 3
const teamSorted = computed<any[]>(() => [...v63Team(d.value)].sort((a: any, b: any) => b.amt - a.amt))
const top3 = computed(() => teamSorted.value.slice(0, 3))
const lead = computed<any>(() => top3.value[0] || { name: '阿杰', short: '杰', amt: 0, orders: 0 })
const second = computed<any>(() => top3.value[1])
const third = computed<any>(() => top3.value[2])

// 审批汇总
const apprSummary = computed(() => state.approvalSummary || { total: 0, voidCount: 0, swapCount: 0, overGiftCount: 0 })

const canEditCards = computed(() => !live.on || !!me.owner)

// 5 大扩展统计模块数据（P1-6：真数据下首屏加载中或失败严格返回空结构，严禁向真店老板泄露演示假数据！）
const extCards = computed<any>(() => {
  if (live.on) {
    return state.dashboardCards || { categories: [], tableRank: [], productSalesRank: [], outputStatus: [], staffGifts: [], waiterOrderRank: [] }
  }
  return {
    categories: [{ id: 1, name: '特调' }, { id: 2, name: '整瓶' }, { id: 3, name: '小食' }],
    tableRank: [
      { tableNo: 'V1', totalAmount: 3680, orderCount: 2, guests: 8 },
      { tableNo: 'A1', totalAmount: 1416, orderCount: 1, guests: 3 },
      { tableNo: 'B2', totalAmount: 860, orderCount: 1, guests: 4 },
    ],
    productSalesRank: [
      { productId: 1, name: '麦卡伦 12 年双桶', categoryId: 2, categoryName: '整瓶', soldQty: 3, soldAmount: 3840 },
      { productId: 2, name: '迷迭香金汤力', categoryId: 1, categoryName: '特调', soldQty: 24, soldAmount: 1872 },
      { productId: 3, name: '桂花尼格罗尼', categoryId: 1, categoryName: '特调', soldQty: 18, soldAmount: 1584 },
      { productId: 4, name: '黑松露薯条', categoryId: 3, categoryName: '小食', soldQty: 14, soldAmount: 672 },
    ],
    outputStatus: [
      { productId: 2, name: '迷迭香金汤力', categoryId: 1, categoryName: '特调', soldQty: 24, giftQty: 2, outputQty: 26 },
      { productId: 3, name: '桂花尼格罗尼', categoryId: 1, categoryName: '特调', soldQty: 18, giftQty: 1, outputQty: 19 },
      { productId: 4, name: '黑松露薯条', categoryId: 3, categoryName: '小食', soldQty: 14, giftQty: 3, outputQty: 17 },
    ],
    staffGifts: [
      { staffId: 1, staffName: '阿杰', totalAmount: 264, totalQty: 3, items: [{ tableNo: 'A1', productName: '桂花尼格罗尼', quantity: 2, amount: 176, reason: '熟客招待', operatedAt: '22:15' }, { tableNo: 'V1', productName: '黑松露薯条', quantity: 1, amount: 88, reason: '生日礼遇', operatedAt: '23:05' }] },
      { staffId: 2, staffName: '林夕', totalAmount: 78, totalQty: 1, items: [{ tableNo: 'B2', productName: '迷迭香金汤力', quantity: 1, amount: 78, reason: '老客回访', operatedAt: '21:50' }] },
    ],
    waiterOrderRank: [
      { staffId: 1, staffName: '阿杰', amount: 3820, itemCount: 28, orderCount: 8 },
      { staffId: 2, staffName: '林夕', amount: 1960, itemCount: 16, orderCount: 5 },
      { staffId: 3, staffName: '小陈', amount: 1120, itemCount: 11, orderCount: 4 },
    ],
  }
})

// 1) 桌台排行 Top3 + 完整弹窗
const tableRankTop3 = computed<any[]>(() => (extCards.value.tableRank || []).slice(0, 3))
const tableRankModalOpen = ref(false)

// 2) 酒水销售排行（按分类筛选）
const salesCatId = ref<number>(0) // 0=全部
const salesExpanded = ref(false)
const filteredProductSales = computed<any[]>(() => {
  const list = extCards.value.productSalesRank || []
  return salesCatId.value === 0 ? list : list.filter((x: any) => Number(x.categoryId) === salesCatId.value)
})
const shownProductSales = computed<any[]>(() => (salesExpanded.value ? filteredProductSales.value : filteredProductSales.value.slice(0, 5)))

// 3) 出品状况
const outputExpanded = ref(false)
const shownOutputs = computed<any[]>(() => {
  const list = extCards.value.outputStatus || []
  return outputExpanded.value ? list : list.slice(0, 6)
})

// 4) 营销赠送金额 + 点击下钻详情弹窗
const activeGiftStaff = ref<any>(null)
</script>

<template>
  <view class="k63-board no-scrollbar" style="min-height:0;-webkit-overflow-scrolling:touch;overflow-y:auto;">
    <!-- 顶行：四档时间段 + 自定义模块勾选按钮（严格避让微信右上角胶囊） -->
    <view class="k63-top-row" style="margin-top:calc(var(--cap-top, 4px) - 4px)">
      <view class="k63-range-pills">
        <view v-for="r in V63_RANGES" :key="r.id" class="k63-range-pill" :class="state.bossRange === r.id ? 'k63-range-pill-on' : ''" :data-qa="'boss-range-' + r.id" @click="selectV63Range(r.id)">{{ r.l }}</view>
      </view>
      <view
        v-if="canEditCards"
        class="px-2.5 py-1 rounded-full bg-white/[0.06] border border-white/[0.1] text-[10.5px] text-[#CFD6E6] shrink-0"
        data-qa="boss-cfg-btn"
        @click="openCardCfgModal()"
      >模块</view>
    </view>

    <!-- 1. Hero 营收与渠道（严格按参考图口径：营业收入=实收+充值；营业额=实收+会员消费；微信支付宝=微信+支付宝） -->
    <view v-if="showCard('hero')" class="k63-hero">
      <view class="k63-hero-main">
        <view class="k63-hero-btn" data-qa="boss-hero-gross" @click="openV63ReconModal()">
          <view class="k63-hero-kicker"><text>营业收入</text><text class="text-[#63697B]">›</text></view>
          <view class="flex items-baseline">
            <text class="k63-hero-yen font-mono-num" style="opacity:1;color:rgba(232,236,244,0.8)">¥</text>
            <text class="k63-hero-fig font-mono-num" id="v63HeroRev">{{ fmt(totalIncome).replace(/^¥/, '') }}</text>
          </view>
          <view class="text-xs text-[#CFD6E6] font-mono-num mt-1" data-qa="boss-actual-rev">营业实收 {{ fmt(actualRev) }}</view>
        </view>
        <view class="k63-topup-btn" data-qa="boss-hero-topup" @click="tapTopup()">
          <view class="k63-topup-kicker"><text>{{ label }}充值</text><text class="text-[#63697B]">›</text></view>
          <view class="k63-topup-val font-mono-num">+{{ fmt(topupVal) }}</view>
          <view class="text-xs text-[#CFD6E6] font-mono-num mt-1.5 text-right" data-qa="boss-floating" @click.stop="switchTab('tables')">未结 {{ fmt(floating) }}</view>
        </view>
      </view>

      <!-- 营业额（实收+会员消费） + 微信支付宝合计条（紧贴渠道卡片上方，100%还原参考图） -->
      <view class="flex items-center justify-between gap-2 pt-2.5 pb-1.5 border-t border-white/[0.06] mt-2">
        <view class="text-[13px] font-semibold text-[#F4F6FA] font-mono-num" data-qa="boss-turnover" @click="openV63ReconModal()">
          <text class="text-[#9DA4B8] mr-2">营业额</text>{{ fmt(turnover) }}
        </view>
        <view
          class="flex items-center gap-1.5 px-2.5 py-1 rounded-full bg-white/[0.06] border border-white/[0.08]"
          data-qa="boss-wx-ali-sum"
          @click="openV63ReconModal()"
        >
          <text class="text-[10.5px] text-[#CFD6E6]">微信支付宝</text>
          <text class="text-xs font-semibold text-[#F4F6FA] font-mono-num">{{ fmt(wxAliSum) }}</text>
          <text class="text-[10px] text-[#7D8498]">›</text>
        </view>
      </view>

      <!-- 2+3 五渠道光谱盘 -->
      <view class="k63-ch-card" data-qa="boss-channels" @click="openV63ReconModal()">
        <view class="k63-ch-spectrum">
          <view class="k63-ch-seg k63-ch-seg-wx" :style="`width:${ch.wxPct}%`"></view>
          <view class="k63-ch-seg k63-ch-seg-ali" :style="`width:${ch.aliPct}%`"></view>
          <view class="k63-ch-seg k63-ch-seg-cash" :style="`width:${ch.cashPct}%`"></view>
          <view class="k63-ch-seg k63-ch-seg-grp" :style="`width:${ch.grpPct}%`"></view>
          <view class="k63-ch-seg k63-ch-seg-card" :style="`width:${ch.cardPct}%`"></view>
        </view>
        <view class="k63-ch-pri">
          <view class="k63-ch-pri-cell">
            <view class="k63-ch-pri-head">
              <view class="k63-ch-label-wrap"><view class="k63-ch-dot k63-ch-dot-wx"></view><text class="k63-ch-pri-name">微信支付</text></view>
              <text class="k63-ch-pri-pct font-mono-num">{{ ch.wxPct }}%</text>
            </view>
            <view class="k63-ch-pri-val font-mono-num">{{ fmt(d.wxRev || 0) }}</view>
            <view class="k63-ch-track"><view class="k63-ch-fill-wx" :style="`width:${ch.wxPct}%`"></view></view>
          </view>
          <view class="k63-ch-pri-cell k63-ch-pri-sep">
            <view class="k63-ch-pri-head">
              <view class="k63-ch-label-wrap"><view class="k63-ch-dot k63-ch-dot-ali"></view><text class="k63-ch-pri-name">支付宝</text></view>
              <text class="k63-ch-pri-pct font-mono-num">{{ ch.aliPct }}%</text>
            </view>
            <view class="k63-ch-pri-val font-mono-num">{{ fmt(d.aliRev || 0) }}</view>
            <view class="k63-ch-track"><view class="k63-ch-fill-ali" :style="`width:${ch.aliPct}%`"></view></view>
          </view>
        </view>
        <view class="k63-ch-sec">
          <view class="k63-ch-sec-cell">
            <view class="k63-ch-label-wrap"><view class="k63-ch-dot k63-ch-dot-cash"></view><text class="k63-ch-sec-name">现金</text></view>
            <text class="k63-ch-sec-val font-mono-num">{{ fmt(d.cashRev || 0) }}</text>
            <view class="k63-ch-mini-track"><view class="k63-ch-mini-fill" :style="`width:${Math.min(100, ch.cashPct * 3)}%;background:#CFD6E6;`"></view></view>
          </view>
          <view class="k63-ch-sec-cell k63-ch-pri-sep">
            <view class="k63-ch-label-wrap"><view class="k63-ch-dot k63-ch-dot-grp"></view><text class="k63-ch-sec-name">团购</text></view>
            <text class="k63-ch-sec-val font-mono-num">{{ fmt(d.groupRev || 0) }}</text>
            <view class="k63-ch-mini-track"><view class="k63-ch-mini-fill" :style="`width:${Math.min(100, ch.grpPct * 3)}%;background:#B088FF;`"></view></view>
          </view>
          <view class="k63-ch-sec-cell k63-ch-pri-sep">
            <view class="k63-ch-label-wrap"><view class="k63-ch-dot k63-ch-dot-card"></view><text class="k63-ch-sec-name">会员消费</text></view>
            <text class="k63-ch-sec-val font-mono-num">{{ fmt(d.cardSpend || 0) }}</text>
            <view class="k63-ch-mini-track"><view class="k63-ch-mini-fill" :style="`width:${Math.min(100, ch.cardPct * 3)}%;background:#E8A85A;`"></view></view>
          </view>
        </view>
      </view>
    </view>

    <!-- 2. 实收脉搏 -->
    <view v-if="showCard('pulse')" class="k63-pulse-card">
      <view class="k63-pulse-head">
        <text>实收脉搏</text>
        <text v-if="live.on && tmp.pulseScrub == null && state.bossRange === 'today' && d.staleDays > 0" class="k63-pulse-readout k63-pulse-readout-down font-mono-num">已跨 {{ d.staleDays }} 天未交班</text>
        <text v-else class="k63-pulse-readout font-mono-num" :class="ro.idle ? 'k63-pulse-readout-idle' : ro.down ? 'k63-pulse-readout-down' : ''" id="v63PulseReadout">{{ ro.text }}</text>
      </view>
      <view class="k63-cmp-row">
        <view v-for="e in cmpEntries" :key="e.key" class="k63-cmp-chip" :class="e.on ? 'k63-cmp-chip-on' : ''" :data-qa="'boss-cmp-' + e.key" @click="selectV63Baseline(e.key)">
          <view><view class="k63-cmp-dash"></view>{{ e.label }}</view>
          <text class="k63-cmp-val font-mono-num" :class="e.down ? 'k63-cmp-val-down' : ''">{{ e.val }}<text class="k63-cmp-pct">{{ e.pct }}</text></text>
        </view>
        <view v-if="cmpSingle" class="k63-cmp-chip k63-cmp-chip-on" style="cursor:default;">
          <view><view class="k63-cmp-dash"></view>较{{ cmpSingle.short }}</view>
          <text class="k63-cmp-val font-mono-num" :class="cmpSingle.down ? 'k63-cmp-val-down' : ''">{{ cmpSingle.val }}<text class="k63-cmp-pct">{{ cmpSingle.pct }}</text></text>
        </view>
      </view>
      <PulseChart :pts="pulsePts" :base-vals="pulseBase" :intro-key="introKey" :surge="tmp.pulseSurge" :settled="!!tmp.pulseSettled" @scrub="tmp.pulseScrub = $event" />
      <view class="k63-pulse-foot">
        <view><view class="k63-trend-bars"><view v-for="(h, i) in spark" :key="i" :class="i === spark.length - 1 ? 'k63-trend-bar k63-trend-hot' : (i >= spark.length - 3 ? 'k63-trend-bar k63-trend-mid' : 'k63-trend-bar')" :style="`height:${h}px`"></view></view><text>{{ d.streakText || '' }}</text></view>
        <text class="font-mono-num text-[#9298AA]" id="v63PulseHint">{{ ro.hint }}</text>
      </view>
    </view>

    <!-- 3. 管理审批卡片（#4 + #11） -->
    <view
      v-if="showCard('approval')"
      class="p-3.5 rounded-2xl card-metal flex items-center justify-between gap-2"
      data-qa="boss-approval-card"
      @click="state.subScreen = 'approvals'"
    >
      <view class="min-w-0 flex-1 space-y-1">
        <view class="flex items-center gap-2">
          <text class="text-xs font-semibold text-[#F4F6FA]">管理审批</text>
          <text
            v-if="apprSummary.total > 0"
            class="px-2 py-0.5 rounded-full bg-[#C4253D] text-[10px] font-semibold text-white font-mono-num"
          >{{ apprSummary.total }} 项待审</text>
          <text v-else class="text-[10.5px] text-[#7D8498]">暂无待审</text>
        </view>
        <view class="text-[11px] text-[#8E95A8] font-mono-num">
          退品 {{ apprSummary.voidCount }} · 换品 {{ apprSummary.swapCount }} · 超额赠 {{ apprSummary.overGiftCount }}
        </view>
      </view>
      <text class="text-xs shrink-0" :class="apprSummary.total > 0 ? 'text-[#E06478] font-medium' : 'text-[#8E95A8]'">{{ apprSummary.total > 0 ? '去审批 ›' : '审核记录 ›' }}</text>
    </view>

    <!-- 4. 双拼底卡：左=桌台排行（取代存酒到期） | 右=营销业绩 -->
    <view v-if="showCard('table_team')" class="k63-board-foot">
      <view class="k63-bottom-split">
        <view class="k63-split-left" data-qa="boss-table-rank" @click="tableRankModalOpen = true">
          <view class="k63-split-head">
            <text>桌台排行</text>
            <text class="text-[10.5px] text-[#7D8498] whitespace-nowrap">完整 ›</text>
          </view>
          <view v-if="!tableRankTop3.length" class="k63-wake-sub">这一段暂无桌台消费</view>
          <view v-else class="k63-rank-list">
            <view
              v-for="(tr, ti) in tableRankTop3"
              :key="tr.tableNo"
              class="k63-rank-row"
              :class="ti === 0 ? 'k63-rank-row-1' : ''"
            >
              <view class="k63-rank-left">
                <text :class="ti === 0 ? 'k63-rank-badge-1' : ti === 1 ? 'k63-rank-badge-2' : 'k63-rank-badge-3'" class="font-mono-num">{{ ti === 0 ? 'NO.1' : ti + 1 }}</text>
                <text :class="ti === 0 ? 'k63-rank-name-1' : 'k63-rank-name'" class="font-mono-num">{{ tr.tableNo }}</text>
              </view>
              <text :class="ti === 0 ? 'k63-rank-amt-1' : 'k63-rank-amt'" class="font-mono-num">{{ fmt(tr.totalAmount) }}</text>
            </view>
          </view>
        </view>

        <view class="k63-split-vsep"></view>
        <view class="k63-split-right" data-qa="boss-team" @click="openV63TeamModal()">
          <view class="k63-split-head">
            <text>营销业绩</text>
            <text class="text-[10.5px] text-[#7D8498] whitespace-nowrap">完整排行 ›</text>
          </view>
          <view v-if="live.on && !top3.length" class="k63-wake-sub">{{ state.bossRange === 'today' ? '还没有人开张' : '这一段没有业绩' }}</view>
          <view v-else class="k63-rank-list">
            <view class="k63-rank-row k63-rank-row-1">
              <view class="k63-rank-left">
                <text class="k63-rank-badge-1 font-mono-num">NO.1</text>
                <text class="k63-rank-name-1">{{ lead.name }}</text>
              </view>
              <text class="k63-rank-amt-1 font-mono-num">{{ fmt(lead.amt) }}</text>
            </view>
            <view v-if="second" class="k63-rank-row">
              <view class="k63-rank-left">
                <text class="k63-rank-badge-2 font-mono-num">2</text>
                <text class="k63-rank-name">{{ second.name }}</text>
              </view>
              <text class="k63-rank-amt font-mono-num">{{ fmt(second.amt) }}</text>
            </view>
            <view v-if="third" class="k63-rank-row">
              <view class="k63-rank-left">
                <text class="k63-rank-badge-3 font-mono-num">3</text>
                <text class="k63-rank-name">{{ third.name }}</text>
              </view>
              <text class="k63-rank-amt font-mono-num">{{ fmt(third.amt) }}</text>
            </view>
          </view>
        </view>
      </view>
    </view>

    <!-- 5. 酒水销售排行（可按分类筛选） -->
    <view v-if="showCard('product_rank')" class="p-3.5 rounded-2xl card-metal space-y-2.5" data-qa="boss-product-rank">
      <view class="flex items-center justify-between">
        <text class="text-xs font-semibold text-[#F4F6FA]">酒水销售排行</text>
        <text v-if="filteredProductSales.length > 5" class="text-[10.5px] text-[#8E95A8]" @click="salesExpanded = !salesExpanded">{{ salesExpanded ? '收起' : `全部 ${filteredProductSales.length} 款 ›` }}</text>
      </view>
      <scroll-view scroll-x enhanced :show-scrollbar="false" class="whitespace-nowrap">
        <view class="flex items-center gap-1.5">
          <view
            class="px-2.5 py-1 rounded-full text-[10.5px] border shrink-0"
            :class="salesCatId === 0 ? 'bg-white/[0.08] border-white/40 text-[#F4F6FA]' : 'bg-white/[0.03] border-white/[0.07] text-[#8E95A8]'"
            @click="salesCatId = 0"
          >全部</view>
          <view
            v-for="c in extCards.categories || []"
            :key="c.id"
            class="px-2.5 py-1 rounded-full text-[10.5px] border shrink-0"
            :class="salesCatId === c.id ? 'bg-white/[0.08] border-white/40 text-[#F4F6FA]' : 'bg-white/[0.03] border-white/[0.07] text-[#8E95A8]'"
            @click="salesCatId = c.id"
          >{{ c.name }}</view>
        </view>
      </scroll-view>
      <view v-if="!shownProductSales.length" class="py-3 text-center text-[11px] text-[#7D8498]">该分类暂无销售数据</view>
      <view v-else class="space-y-1.5">
        <view v-for="(p, idx) in shownProductSales" :key="p.productId + '-' + idx" class="flex items-center justify-between gap-2 py-1 border-b border-white/[0.06]">
          <view class="flex items-center gap-2 min-w-0 flex-1">
            <text class="w-4 text-center text-[10.5px] font-mono-num" :class="idx === 0 ? 'text-[#E06478] font-semibold' : 'text-[#7D8498]'">{{ idx + 1 }}</text>
            <view class="min-w-0 flex-1">
              <view class="text-xs text-[#F4F6FA] truncate">{{ p.name }}</view>
              <view class="text-[10px] text-[#7D8498]">{{ p.categoryName }}</view>
            </view>
          </view>
          <view class="text-right shrink-0 font-mono-num">
            <view class="text-xs font-semibold text-[#CFD6E6]">{{ fmt(p.soldAmount) }}</view>
            <view class="text-[10px] text-[#8E95A8]">售 {{ p.soldQty }} 份</view>
          </view>
        </view>
      </view>
    </view>

    <!-- 6. 出品状况（单品出品数量 = 销售数量 + 赠送数量，退品不计） -->
    <view v-if="showCard('output_status')" class="p-3.5 rounded-2xl card-metal space-y-2" data-qa="boss-output-status">
      <view class="flex items-center justify-between">
        <view class="flex items-center gap-1.5">
          <text class="text-xs font-semibold text-[#F4F6FA]">出品状况</text>
          <text class="text-[10px] text-[#7D8498]">销售 + 赠送</text>
        </view>
        <text v-if="(extCards.outputStatus || []).length > 6" class="text-[10.5px] text-[#8E95A8]" @click="outputExpanded = !outputExpanded">{{ outputExpanded ? '收起' : `全部 ${(extCards.outputStatus || []).length} 款 ›` }}</text>
      </view>
      <view v-if="!shownOutputs.length" class="py-3 text-center text-[11px] text-[#7D8498]">这一段暂无出品记录</view>
      <view v-else class="space-y-1.5">
        <view v-for="o in shownOutputs" :key="o.productId" class="flex items-center justify-between gap-2 py-1 border-b border-white/[0.06]">
          <text class="text-xs text-[#F4F6FA] truncate flex-1">{{ o.name }}</text>
          <view class="flex items-center gap-2 shrink-0 font-mono-num">
            <text class="text-[10.5px] text-[#8E95A8]">售 {{ o.soldQty }} · 赠 {{ o.giftQty }}</text>
            <text class="text-xs font-semibold text-[#CFD6E6] shrink-0 text-right">共 {{ o.outputQty }}</text>
          </view>
        </view>
      </view>
    </view>

    <!-- 7. 营销赠送金额（点击查看赠送商品明细） -->
    <view v-if="showCard('staff_gift')" class="p-3.5 rounded-2xl card-metal space-y-2" data-qa="boss-staff-gift">
      <view class="flex items-center justify-between">
        <text class="text-xs font-semibold text-[#F4F6FA]">营销赠送金额</text>
        <text class="text-[10px] text-[#7D8498]">点人员查看赠送明细</text>
      </view>
      <view v-if="!(extCards.staffGifts || []).length" class="py-3 text-center text-[11px] text-[#7D8498]">这一段暂无赠送记录</view>
      <view v-else class="space-y-1.5">
        <view
          v-for="sg in extCards.staffGifts"
          :key="sg.staffId"
          class="flex items-center justify-between gap-2 py-1.5 px-2 rounded-xl bg-white/[0.03] border border-white/[0.05]"
          :data-qa="'boss-gift-staff-' + sg.staffId"
          @click="activeGiftStaff = sg"
        >
          <view class="min-w-0">
            <text class="text-xs font-medium text-[#F4F6FA]">{{ sg.staffName }}</text>
            <text class="text-[10.5px] text-[#8E95A8] ml-2 font-mono-num">共 {{ sg.totalQty }} 份</text>
          </view>
          <view class="flex items-center gap-1 shrink-0 font-mono-num">
            <text class="text-xs font-semibold text-[#E06478]">{{ fmt(sg.totalAmount) }}</text>
            <text class="text-[10.5px] text-[#7D8498]">›</text>
          </view>
        </view>
      </view>
    </view>

    <!-- 8. 服务员点单业绩排行（独立于营销业绩） -->
    <view v-if="showCard('waiter_rank')" class="p-3.5 rounded-2xl card-metal space-y-2 mb-3" data-qa="boss-waiter-rank">
      <view class="flex items-center justify-between">
        <text class="text-xs font-semibold text-[#F4F6FA]">服务员点单业绩排行</text>
        <text class="text-[10px] text-[#7D8498]">按点单人折前消费统计</text>
      </view>
      <view v-if="!(extCards.waiterOrderRank || []).length" class="py-3 text-center text-[11px] text-[#7D8498]">这一段暂无服务员点单记录</view>
      <view v-else class="space-y-1.5">
        <view v-for="(w, wi) in extCards.waiterOrderRank" :key="w.staffId" class="flex items-center justify-between gap-2 py-1 border-b border-white/[0.06]">
          <view class="flex items-center gap-2 min-w-0">
            <text class="w-5 text-center text-[10.5px] font-mono-num" :class="wi === 0 ? 'text-[#E06478] font-semibold' : 'text-[#7D8498]'">{{ wi === 0 ? 'NO.1' : wi + 1 }}</text>
            <text class="text-xs font-medium text-[#F4F6FA] truncate">{{ w.staffName }}</text>
            <text class="text-[10px] text-[#7D8498] font-mono-num">{{ w.orderCount }}单 · {{ w.itemCount }}份</text>
          </view>
          <text class="text-xs font-semibold text-[#CFD6E6] font-mono-num shrink-0">{{ fmt(w.amount) }}</text>
        </view>
      </view>
    </view>

    <!-- 若所有模块均被隐藏时的兜底提示 -->
    <view v-if="!ALL_CARD_DEFS.some((c) => showCard(c.key))" class="py-12 text-center space-y-2">
      <view class="text-sm text-[#CFD6E6]">当前已隐藏全部看板模块</view>
      <view class="px-4 py-2 rounded-full btn-vapor text-xs mx-auto" @click="openCardCfgModal()">重新勾选模块</view>
    </view>

    <!-- 弹窗 1：自定义勾选看板模块 -->
    <view v-if="cfgModalOpen" class="k63-staff-mask">
      <view class="absolute inset-0 bg-black/80" @click="cfgModalOpen = false"></view>
      <view class="k63-td-sheet k63-td-tall fade-in" data-qa="boss-cfg-modal">
        <view class="k63-td-head flex items-center gap-2.5 pt-3">
          <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center shrink-0" @click="cfgModalOpen = false">‹</view>
          <view class="flex-1 min-w-0">
            <view class="text-sm font-semibold text-[#F4F6FA]">自定义看板显示模块</view>
            <view class="text-[10.5px] text-[#8E95A8]">勾选即展示，取消勾选即隐藏</view>
          </view>
          <text class="text-xs text-[#E06478] shrink-0" @click="cfgDraft = DEFAULT_CARD_KEYS.slice()">全选</text>
        </view>
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar">
          <view class="px-4 py-3 space-y-2">
            <view
              v-for="c in ALL_CARD_DEFS"
              :key="c.key"
              class="p-3 rounded-xl border flex items-center justify-between gap-2"
              :class="cfgDraft.includes(c.key) ? 'bg-[#C4253D]/15 border-[#C4253D]/40 text-[#F4F6FA]' : 'bg-white/[0.03] border-white/[0.07] text-[#8E95A8]'"
              :data-qa="'boss-cfg-item-' + c.key"
              @click="toggleCfgKey(c.key)"
            >
              <view class="min-w-0 flex-1">
                <view class="text-xs font-semibold">{{ c.label }}</view>
                <view class="text-[10.5px] text-[#7D8498] mt-0.5">{{ c.desc }}</view>
              </view>
              <view class="w-5 h-5 rounded-lg border flex items-center justify-center text-xs shrink-0" :class="cfgDraft.includes(c.key) ? 'bg-[#C4253D] border-[#C4253D] text-white' : 'border-white/[0.14]'">
                {{ cfgDraft.includes(c.key) ? '✓' : '' }}
              </view>
            </view>
          </view>
        </scroll-view>
        <view class="px-4 py-3 border-t border-white/[0.08] flex items-center gap-2 shrink-0 k64-safe-b">
          <view class="as-btn flex-1 py-2.5 rounded-full btn-dark text-xs text-center" @click="cfgModalOpen = false">取消</view>
          <view class="as-btn flex-1 py-2.5 rounded-full btn-vapor text-xs font-semibold text-center" data-qa="boss-cfg-save" @click="confirmCardCfg()">保存设置</view>
        </view>
      </view>
    </view>

    <!-- 弹窗 2：桌台排行完整榜 -->
    <view v-if="tableRankModalOpen" class="k63-staff-mask">
      <view class="absolute inset-0 bg-black/80" @click="tableRankModalOpen = false"></view>
      <view class="k63-td-sheet k63-td-tall fade-in" data-qa="boss-table-rank-modal">
        <view class="k63-td-head flex items-center gap-2.5 pt-3">
          <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center shrink-0" @click="tableRankModalOpen = false">‹</view>
          <view class="flex-1 min-w-0">
            <view class="text-sm font-semibold text-[#F4F6FA]">桌台消费完整排行</view>
            <view class="text-[10.5px] text-[#8E95A8]">按桌台整体折前消费降序</view>
          </view>
        </view>
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar">
          <view class="px-4 py-3 space-y-2">
            <view v-if="!(extCards.tableRank || []).length" class="py-12 text-center text-xs text-[#7D8498]">暂无桌台消费记录</view>
            <view v-for="(tr, idx) in extCards.tableRank" :key="tr.tableNo" class="p-3 rounded-xl bg-white/[0.03] border border-white/[0.06] flex items-center justify-between">
              <view class="flex items-center gap-2.5">
                <text class="w-6 text-center text-xs font-mono-num" :class="idx === 0 ? 'text-[#E06478] font-semibold' : 'text-[#8E95A8]'">{{ idx + 1 }}</text>
                <view>
                  <view class="text-xs font-semibold text-[#F4F6FA] font-mono-num">{{ tr.tableNo }} 桌</view>
                  <view class="text-[10.5px] text-[#7D8498] font-mono-num">{{ tr.orderCount }} 轮 · {{ tr.guests }} 位客人</view>
                </view>
              </view>
              <text class="text-sm font-semibold text-[#CFD6E6] font-mono-num">{{ fmt(tr.totalAmount) }}</text>
            </view>
          </view>
        </scroll-view>
      </view>
    </view>

    <!-- 弹窗 3：营销赠送商品详情 -->
    <view v-if="activeGiftStaff" class="k63-staff-mask">
      <view class="absolute inset-0 bg-black/80" @click="activeGiftStaff = null"></view>
      <view class="k63-td-sheet k63-td-tall fade-in" data-qa="boss-gift-detail-modal">
        <view class="k63-td-head flex items-center gap-2.5 pt-3">
          <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center shrink-0" @click="activeGiftStaff = null">‹</view>
          <view class="flex-1 min-w-0">
            <view class="text-sm font-semibold text-[#F4F6FA]">{{ activeGiftStaff.staffName }} · 赠送明细</view>
            <view class="text-[10.5px] text-[#8E95A8] font-mono-num">共 {{ activeGiftStaff.totalQty }} 份 · 合计 {{ fmt(activeGiftStaff.totalAmount) }}</view>
          </view>
        </view>
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar">
          <view class="px-4 py-3 space-y-2">
            <view v-for="(it, idx) in activeGiftStaff.items || []" :key="idx" class="p-3 rounded-xl bg-white/[0.03] border border-white/[0.06] space-y-1">
              <view class="flex items-center justify-between gap-2">
                <view class="flex items-center gap-1.5 min-w-0">
                  <text class="px-1.5 py-0.5 rounded bg-white/[0.08] text-[10px] font-mono-num text-[#CFD6E6]">{{ it.tableNo || '桌台' }}</text>
                  <text class="text-xs font-medium text-[#F4F6FA] truncate">{{ it.productName }} ×{{ it.quantity }}</text>
                </view>
                <text class="text-xs font-semibold font-mono-num text-[#E06478] shrink-0">{{ fmt(it.amount) }}</text>
              </view>
              <view class="text-[10.5px] text-[#7D8498]">原因：{{ it.reason || '赠酒' }}{{ it.operatedAt ? ' · ' + it.operatedAt : '' }}</view>
            </view>
          </view>
        </scroll-view>
      </view>
    </view>
  </view>
</template>
