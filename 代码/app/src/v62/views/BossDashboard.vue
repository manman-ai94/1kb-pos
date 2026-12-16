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
import { computed, onMounted, ref } from 'vue'
import PulseChart from '../PulseChart.vue'
import { live, saveDashboardCardConfig, reloadCurrentDashboardCards } from '../live'
import { me } from '@/utils/session'
import { state as coreState, tmp as coreTmp, fmt, showToast, totalActiveUnpaid } from '../core'
import { openMemberSheet } from '../logic/member63'
import { openShiftCloseModal } from '../logic/more'
import {
  V63_RANGES, v63Data, v63Label, v63ActiveBaseline, v63PulseReadout, v63Team,
  selectV63Range, selectV63Baseline, openV63ReconModal, openV63TeamModal,
  groupExpiringLockerGuests, openLockerExpiringModal, wakeExpired,
  jumpToPostpayTables, v63PeriodText,
} from '../logic/board63'

const state = coreState as any
const tmp = coreTmp as any

const ALL_CARD_DEFS = [
  { key: 'hero', label: '核心营收与渠道' },
  { key: 'pulse', label: '实收脉搏走势' },
  { key: 'approval', label: '管理审批' },
  { key: 'wake_team', label: '存酒提醒 & 营销' },
  { key: 'table_rank', label: '桌台排行' },
  { key: 'product_rank', label: '酒水销售排行' },
  { key: 'output_status', label: '商品出品排行' },
  { key: 'sales_rank', label: '销售业绩排行' },
  { key: 'waiter_rank', label: '点单业绩排行' },
  { key: 'staff_gift', label: '营销赠送金额' },
] as const

// 默认最开始只展示前面 4 个核心模块；桌台排行等后 5 个按需勾选开启
const DEFAULT_CARD_KEYS = ['hero', 'pulse', 'approval', 'wake_team']
const ALL_CARD_KEYS = ALL_CARD_DEFS.map((c) => c.key)
const visibleSet = computed<Set<string>>(() => {
  const cfg = state.dashboardVisibleCards
  if (Array.isArray(cfg)) {
    const expanded: string[] = []
    cfg.forEach((k: string) => {
      if (k === 'table_team') {
        expanded.push('wake_team', 'table_rank')
      } else {
        expanded.push(k)
      }
    })
    return new Set(expanded)
  }
  return new Set(DEFAULT_CARD_KEYS)
})
const showCard = (key: string) => visibleSet.value.has(key)
const prodOutPaired = computed(() => showCard('product_rank') && showCard('output_status'))
// 0.9.3 #14 第 5 卡位：左 桌台排行 | 右 点单业绩排行（两个都勾了才双拼，只勾一个就占整行）
const tableWaiterPaired = computed(() => showCard('table_rank') && showCard('waiter_rank'))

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
const topupModalOpen = ref(false)
const tapTopup = () => {
  topupModalOpen.value = true
  if (live.on && (!state.dashboardCards || !state.dashboardCards.topupMethods)) {
    reloadCurrentDashboardCards().catch(() => {})
  }
}
const cardsLoading = computed(() => live.on && !!state.dashboardCardsLoading)
const cardsError = computed(() => live.on && !!state.dashboardCardsError)
onMounted(() => {
  if (live.on && !state.dashboardCards) {
    reloadCurrentDashboardCards().catch(() => {})
  }
})
const openMemberTopupFromDetail = () => {
  topupModalOpen.value = false
  if (live.on) openMemberSheet()
  else showToast('演示模式：请切换至真店版进行会员充值')
}

// 0.9.0 #3 参考图四大核心恒等式：
// 营业实收 = d.rev（微信 + 支付宝 + 现金 + 团购）
// 营业收入 = 营业实收 + 充值（d.rev + d.cardTopup）
// 营业额   = 营业实收 + 会员消费（d.rev + d.cardSpend）
// 微信支付宝 = 微信 + 支付宝（d.wxRev + d.aliRev）
const actualRev = computed(() => Number(d.value.rev || 0))
const topupVal = computed(() => Number(d.value.cardTopup || 0))
const cardSpendVal = computed(() => Number(d.value.cardSpend || 0))
const totalIncome = computed(() => Math.round((actualRev.value + topupVal.value) * 100) / 100)
// 营业额：0.9.3 起后端直接给（turnover）；老后端没给时照旧 = 营业实收 + 会员消费
const turnover = computed(() => (d.value.turnover != null ? Number(d.value.turnover) : Math.round((actualRev.value + cardSpendVal.value) * 100) / 100))
// 0.9.3 #18 收款总额：只用后端算好的数（= 营业额 + 会员充值 − 会员消费 = 四渠道 + 会员充值）；老后端没给就不出这颗胶囊
const totalReceived = computed<number | null>(() => (d.value.totalReceived != null ? Number(d.value.totalReceived) : null))
const receivedModalOpen = ref(false)
// 0.9.3 #17 会员消费拆成本金、赠送（后端给的两个数）；老后端没给就照旧只出一个会员消费
const hasMemberSplit = computed(() => d.value.memberPrincipalSpend != null && d.value.memberGiftSpend != null)
// 0.9.3 #15 脉搏上的时段文案
const periodText = computed(() => v63PeriodText(d.value))
const wxAliSum = computed(() => Math.round((Number(d.value.wxRev || 0) + Number(d.value.aliRev || 0)) * 100) / 100)
const floating = computed(() => totalActiveUnpaid())
const base = computed<any>(() => v63ActiveBaseline(d.value))

const cmpOf = (bVal: number) => {
  const cur = Number(d.value.rev || 0)
  const diff = cur - bVal
  const sign = diff >= 0 ? '+' : '−'
  let pct = '0%'
  if (bVal > 0) {
    pct = `${sign}${Math.abs(Math.round((diff / bVal) * 100))}%`
  } else {
    // 首页改动 4：对比的那天没营业，算不出涨跌，不写"+¥137,696 新增"（看着像暴涨）
    return { sign: '', down: false, val: '无营业', pct: '' }
  }
  return { sign, down: diff < 0, val: `${sign}${fmt(Math.abs(diff))}`, pct }
}
const pulsePts = computed<any[]>(() => d.value.points || [])
const pulseBase = computed<number[]>(() => (base.value && base.value.points) || [])
const lastRealIdx = computed(() => {
  const pts = pulsePts.value
  if (!pts.length) return 0
  let idx = pts.length - 1
  while (idx > 0 && pts[idx] && pts[idx].future) idx--
  return idx
})
const cmpEntries = computed<any[]>(() => {
  const bl = d.value.baselines
  if (state.bossRange !== 'today' || !bl) return []
  return [
    { key: 'yesterday', label: '较昨日', b: bl.yesterday },
    { key: 'lastWeekDay', label: bl.lastWeekDay ? `较${bl.lastWeekDay.short}` : '', b: bl.lastWeekDay },
  ]
    .filter((e) => e.b && e.b.points && e.b.points.length)
    .map((e) => {
      // 0.9.4 #5：今日 7 刻度下基线按同一刻度对齐，须取最后一个非未来点（昨日此时 / 上周此时），绝不能取末尾全天值
      const idx = Math.min(lastRealIdx.value, e.b.points.length - 1)
      return { ...e, on: state.bossBaselineKey === e.key, ...cmpOf(e.b.points[idx]) }
    })
})
const cmpSingle = computed<any>(() => {
  const b = base.value
  if (state.bossRange === 'today' || !b || !b.points || !b.points.length) return null
  const isDayRange = state.bossRange === 'yesterday' || (state.bossRange === 'custom' && state.bossCustom && state.bossCustom.mode === 'day')
  const bVal = isDayRange ? b.points[b.points.length - 1] : b.points.reduce((s: number, v: number) => s + v, 0)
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
    // 首页改动 3：现金、团购、会员消费也写占比（上面三个 Pct 是画条用的，最少 4%，不能拿来写字）
    cashShare: Math.round(((v.cashRev || 0) / settleTotal) * 100),
    grpShare: Math.round(((v.groupRev || 0) / settleTotal) * 100),
    cardShare: Math.round(((v.cardSpend || 0) / settleTotal) * 100),
  }
})

const spark = computed<number[]>(() => {
  const r7: number[] = d.value.recent7 || []
  const rMax = Math.max(...r7, 1)
  return r7.map((v) => Math.max(3, Math.round((v / rMax) * 11)))
})

const ro = computed(() => v63PulseReadout(tmp.pulseScrub))
const introKey = computed(() => `${state.bossRange}|${state.bossRange === 'today' ? state.bossBaselineKey : ''}`)

// 0.9.4 #4 营销业绩 Top 3：统一展示有效业绩并按有效业绩降序（老后端无 effAmt 时回退 amt）
const staffEff = (p: any) => (p && p.effAmt != null ? Number(p.effAmt) : Number((p && p.amt) || 0))
const teamSorted = computed<any[]>(() => [...v63Team(d.value)].sort((a: any, b: any) => staffEff(b) - staffEff(a)))
const top3 = computed(() => teamSorted.value.slice(0, 3))
const lead = computed<any>(() => top3.value[0] || { name: '阿杰', short: '杰', amt: 0, effAmt: 0, orders: 0 })
const second = computed<any>(() => top3.value[1])
const third = computed<any>(() => top3.value[2])

// 存酒到期提醒（双拼卡左半边）
const wake = computed<any>(() => {
  const groups: any[] = groupExpiringLockerGuests()
  const pending = groups.filter((g) => !(state.lockerRemindedGuests || {})[g.tail] && g.minDays <= 7)
  if (!pending.length) return { none: true }
  const urgent = pending.filter((g) => !wakeExpired(g.minDays)).sort((a, b) => a.minDays - b.minDays)
  const first = urgent[0] || pending[0]
  const firstBottle = first && Array.isArray(first.bottles) && first.bottles[0] ? first.bottles[0] : null
  const shortWine = String((firstBottle && firstBottle.wine) || '').split(' ')[0]
  const dayStr = wakeExpired(first.minDays) ? '已过期' : live.on && first.minDays === 0 ? '今日到期' : `剩 ${first.minDays} 天`
  return { none: false, count: pending.length, sub: `${first.guest}《${shortWine}》${dayStr.replace(/ /g, '')}` }
})

// 审批汇总
const apprSummary = computed(() => state.approvalSummary || { total: 0, voidCount: 0, swapCount: 0, overGiftCount: 0 })

const canEditCards = computed(() => !live.on || !!me.owner)

// 5 大扩展统计模块 + 充值支付方式明细（真数据下未加载完成返回空结构，不泄露演示假数据）
const extCards = computed<any>(() => {
  if (live.on) {
    return state.dashboardCards || { categories: [], areas: [], tableRank: [], productSalesRank: [], outputStatus: [], staffGifts: [], waiterOrderRank: [], topupMethods: null, topupLogs: [] }
  }
  return {
    categories: [{ id: 1, name: '特调' }, { id: 2, name: '整瓶' }, { id: 3, name: '小食' }],
    areas: [{ id: 1, name: '卡座区' }, { id: 2, name: '散台区' }],
    tableRank: [
      { tableNo: 'V1', areaId: 1, areaName: '卡座区', totalAmount: 3680, orderCount: 2, guests: 8, orders: [{ orderId: 1, orderNo: '04821', openedAt: '21:10', closedAt: '23:20', status: 1, staffName: '阿杰', totalAmount: 3680, paidAmount: 3680, payText: '微信', items: [{ name: '麦卡伦 12 年双桶', quantity: 2, amount: 2560, gifted: false, voided: false }, { name: '黑松露薯条', quantity: 2, amount: 1120, gifted: false, voided: false }] }] },
      { tableNo: 'A1', areaId: 2, areaName: '散台区', totalAmount: 1416, orderCount: 1, guests: 3, orders: [{ orderId: 2, orderNo: '04822', openedAt: '21:45', closedAt: '', status: 0, staffName: '林夕', totalAmount: 1416, paidAmount: 0, payText: '未结', items: [{ name: '桂花尼格罗尼', quantity: 4, amount: 352, gifted: false, voided: false }] }] },
      { tableNo: 'B2', areaId: 2, areaName: '散台区', totalAmount: 860, orderCount: 1, guests: 4, orders: [] },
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
    topupMethods: [
      { method: 1, label: '微信支付', amount: 5000, count: 1 },
      { method: 2, label: '支付宝', amount: 2000, count: 1 },
      { method: 3, label: '现金', amount: 1000, count: 1 },
    ],
    topupLogs: [
      { txnId: 101, payMethod: 1, payLabel: '微信支付', amount: 5000, undo: false, undone: false, tableNo: 'A1', cardName: '林先生', phoneTail: '8842', staffName: '阿杰', at: '21:40' },
      { txnId: 102, payMethod: 2, payLabel: '支付宝', amount: 2000, undo: false, undone: false, tableNo: 'T1', cardName: '王总', phoneTail: '3319', staffName: '小陈', at: '22:18' },
      { txnId: 103, payMethod: 3, payLabel: '现金', amount: 1000, undo: false, undone: false, tableNo: '', cardName: '陈小姐', phoneTail: '5910', staffName: '林夕', at: '22:55' },
    ],
  }
})

// 充值支付方式占比
const topupMethodRows = computed<any[]>(() => {
  const list: any[] = extCards.value.topupMethods || []
  const sum = Math.max(list.reduce((s, x) => s + Number(x.amount || 0), 0), 1)
  return list.map((m) => ({
    ...m,
    pct: Number(m.amount || 0) > 0 ? Math.round((Number(m.amount || 0) / sum) * 100) : 0,
    dotCls: m.method === 1 ? 'k63-ch-dot-wx' : m.method === 2 ? 'k63-ch-dot-ali' : 'k63-ch-dot-cash',
    barColor: m.method === 1 ? '#C4253D' : m.method === 2 ? '#4D96FF' : '#CFD6E6',
  }))
})

// 1) 桌台排行 Top3 + 完整弹窗（0.9.5 #14 支持按区域筛选 + 点击查看该桌具体消费订单）
const tableRankTop3 = computed<any[]>(() => (extCards.value.tableRank || []).slice(0, 3))
const tableRankModalOpen = ref(false)
const tableAreaId = ref<number>(0) // 0=全部
const activeTableRank = ref<any>(null)
const filteredTableRank = computed<any[]>(() => {
  const list = extCards.value.tableRank || []
  return tableAreaId.value === 0 ? list : list.filter((x: any) => Number(x.areaId || 0) === tableAreaId.value)
})

// 2) 酒水销售排行（按分类筛选，卡片只显示前 3，点击看整体完整排行弹窗）
const salesCatId = ref<number>(0) // 0=全部
const salesRankModalOpen = ref(false)
const filteredProductSales = computed<any[]>(() => {
  const list = extCards.value.productSalesRank || []
  return salesCatId.value === 0 ? list : list.filter((x: any) => Number(x.categoryId) === salesCatId.value)
})
const productSalesTop3 = computed<any[]>(() => filteredProductSales.value.slice(0, 3))

// 3) 出品排行（0.9.5 #14 完整弹窗支持按商品分类筛选）
const outputCatId = ref<number>(0) // 0=全部
const outputRankModalOpen = ref(false)
const filteredOutputStatus = computed<any[]>(() => {
  const list = extCards.value.outputStatus || []
  return outputCatId.value === 0 ? list : list.filter((x: any) => Number(x.categoryId) === outputCatId.value)
})
const outputTop3 = computed<any[]>(() => (extCards.value.outputStatus || []).slice(0, 3))

// 4) 营销赠送金额 + 点击下钻详情弹窗
const activeGiftStaff = ref<any>(null)

// 5) 服务员点单业绩排行（卡片只显示前 3，点击看整体完整排行弹窗）
const waiterRankModalOpen = ref(false)
const waiterRankTop3 = computed<any[]>(() => (extCards.value.waiterOrderRank || []).slice(0, 3))
</script>

<template>
  <view class="k63-board no-scrollbar" style="min-height:0;-webkit-overflow-scrolling:touch;overflow-y:auto;gap:14px;">
    <!-- 首页改动 5：卡片间距 9 → 14（上面 style 里的 gap） -->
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

    <!-- 1. Hero 营收与渠道：营业额=微信+支付宝+现金+团购+会员消费；今日充值点击看支付方式明细；渠道卡右下角显示未结 -->
    <view v-if="showCard('hero')" class="k63-hero">
      <view class="k63-hero-main">
        <view class="k63-hero-btn" data-qa="boss-hero-gross" @click="openV63ReconModal()">
          <view class="k63-hero-kicker"><text>营业额</text><text class="text-[#63697B]">›</text></view>
          <view class="flex items-baseline">
            <text class="k63-hero-yen font-mono-num" style="opacity:1;color:rgba(232,236,244,0.8)">¥</text>
            <text class="k63-hero-fig font-mono-num" id="v63HeroRev">{{ fmt(turnover).replace(/^¥/, '') }}</text>
          </view>
          <view class="text-[11px] text-[#CFD6E6] font-mono-num mt-1" data-qa="boss-actual-rev">营业实收 {{ fmt(actualRev) }}</view>
        </view>
        <view class="k63-topup-btn" data-qa="boss-hero-topup" @click="tapTopup()">
          <view class="k63-topup-kicker"><text>{{ label }}充值</text><text class="text-[#63697B]">›</text></view>
          <!-- 首页改动 1：充值缩小变灰，不跟营业额抢眼 -->
          <view class="k63-topup-val font-mono-num" style="font-size:22px;background:none;-webkit-text-fill-color:#B9C1D0;color:#B9C1D0;">{{ fmt(topupVal) }}</view>
          <view class="text-[11px] mt-1 opacity-0">&#160;</view>
        </view>
      </view>

      <!-- 微信支付宝合计条（已按 #17 去掉点单消费）；0.9.3 #18 最左边加「收款总额」 -->
      <!-- 首页改动 2：两颗合计胶囊的数字不加粗、变淡（对账时才看） -->
      <view class="flex items-center gap-2 pt-2 pb-1 border-t border-white/[0.06] mt-1.5" :class="totalReceived != null ? 'justify-between' : 'justify-end'">
        <!-- 首页改动 6：胶囊外面包一层透明点击区（上下各多 8），看起来大小不变，手指不容易点偏 -->
        <view v-if="totalReceived != null" style="padding:8px 0;margin:-8px 0;" @click="receivedModalOpen = true">
        <view
          class="flex items-center gap-1.5 px-2.5 py-0.5 rounded-full bg-white/[0.06] border border-white/[0.08]"
          data-qa="boss-total-received"
        >
          <text class="text-[10px] text-[#CFD6E6]">收款总额</text>
          <text class="text-[11.5px] font-mono-num" style="font-weight:500;color:#C3CAD8;">{{ fmt(totalReceived) }}</text>
          <text class="text-[10px] text-[#7D8498]">›</text>
        </view>
        </view>
        <view style="padding:8px 0;margin:-8px 0;" @click="openV63ReconModal()">
        <view
          class="flex items-center gap-1.5 px-2.5 py-0.5 rounded-full bg-white/[0.06] border border-white/[0.08]"
          data-qa="boss-wx-ali-sum"
        >
          <text class="text-[10px] text-[#CFD6E6]">微信支付宝</text>
          <text class="text-[11.5px] font-mono-num" style="font-weight:500;color:#C3CAD8;">{{ fmt(wxAliSum) }}</text>
          <text class="text-[10px] text-[#7D8498]">›</text>
        </view>
        </view>
      </view>

      <!-- 2+3 五渠道光谱盘（点单消费卡片；右下角放未结） -->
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
            <view class="flex items-center justify-between gap-1">
              <view class="k63-ch-label-wrap"><view class="k63-ch-dot k63-ch-dot-cash"></view><text class="k63-ch-sec-name">现金</text></view>
              <text class="k63-ch-pri-pct font-mono-num">{{ ch.cashShare }}%</text>
            </view>
            <text class="k63-ch-sec-val font-mono-num">{{ fmt(d.cashRev || 0) }}</text>
            <view class="k63-ch-mini-track"><view class="k63-ch-mini-fill" :style="`width:${Math.min(100, ch.cashPct * 3)}%;background:#CFD6E6;`"></view></view>
          </view>
          <view class="k63-ch-sec-cell k63-ch-pri-sep">
            <view class="flex items-center justify-between gap-1">
              <view class="k63-ch-label-wrap"><view class="k63-ch-dot k63-ch-dot-grp"></view><text class="k63-ch-sec-name">团购</text></view>
              <text class="k63-ch-pri-pct font-mono-num">{{ ch.grpShare }}%</text>
            </view>
            <text class="k63-ch-sec-val font-mono-num">{{ fmt(d.groupRev || 0) }}</text>
            <view class="k63-ch-mini-track"><view class="k63-ch-mini-fill" :style="`width:${Math.min(100, ch.grpPct * 3)}%;background:#B088FF;`"></view></view>
          </view>
          <view class="k63-ch-sec-cell k63-ch-pri-sep">
            <view class="flex items-center justify-between gap-1">
              <view class="k63-ch-label-wrap"><view class="k63-ch-dot k63-ch-dot-card"></view><text class="k63-ch-sec-name">会员消费</text></view>
              <text class="k63-ch-pri-pct font-mono-num">{{ ch.cardShare }}%</text>
            </view>
            <template v-if="hasMemberSplit">
              <view class="flex items-baseline justify-between gap-1" data-qa="boss-ch-member-principal">
                <text class="k63-ch-sec-name">本金</text>
                <text class="text-[11.5px] font-medium text-[#F4F6FA] font-mono-num truncate">{{ fmt(d.memberPrincipalSpend) }}</text>
              </view>
              <view class="flex items-baseline justify-between gap-1" data-qa="boss-ch-member-gift">
                <text class="k63-ch-sec-name">赠送</text>
                <text class="text-[11.5px] font-medium text-[#F4F6FA] font-mono-num truncate">{{ fmt(d.memberGiftSpend) }}</text>
              </view>
            </template>
            <text v-else class="k63-ch-sec-val font-mono-num">{{ fmt(d.cardSpend || 0) }}</text>
            <view class="k63-ch-mini-track"><view class="k63-ch-mini-fill" :style="`width:${Math.min(100, ch.cardPct * 3)}%;background:#E8A85A;`"></view></view>
          </view>
        </view>
        <view class="flex items-center justify-end px-3 py-1.5 border-t border-white/[0.06]">
          <view class="flex items-center gap-1 text-[11px] font-mono-num text-[#CFD6E6]" style="padding:8px 0 8px 24px;margin:-8px 0;" data-qa="boss-floating" @click.stop="jumpToPostpayTables()">
            <!-- 首页改动 7：有没结的钱时「未结」做成一颗按钮（是要去处理的钱）；是 0 时照旧安静 -->
            <view
              class="flex items-center gap-1"
              :style="floating > 0 ? 'padding:3px 10px;border-radius:999px;background:rgba(224,100,120,0.14);border:1px solid rgba(224,100,120,0.32);' : ''"
            >
              <text :style="floating > 0 ? 'color:#F09AA9;' : 'color:#8E95A8;'">未结</text>
              <text class="font-semibold" :style="floating > 0 ? 'color:#FFE3E8;' : 'color:#F4F6FA;'">{{ fmt(floating) }}</text>
              <text :style="floating > 0 ? 'color:#F09AA9;' : 'color:#63697B;'">›</text>
            </view>
          </view>
        </view>
      </view>
    </view>

    <!-- 2. 实收脉搏 -->
    <view v-if="showCard('pulse')" class="k63-pulse-card">
      <view class="k63-pulse-head">
        <view class="flex items-baseline gap-1.5 min-w-0">
          <text class="shrink-0">实收脉搏</text>
          <text class="text-[10px] text-[#7D8498] font-mono-num truncate" data-qa="boss-pulse-period">{{ periodText }}</text>
        </view>
        <!-- 首页改动 8：「已跨 N 天未交班」点一下直接打开交班盲盘 -->
        <text v-if="live.on && tmp.pulseScrub == null && state.bossRange === 'today' && d.staleDays > 0" class="k63-pulse-readout k63-pulse-readout-down font-mono-num" style="padding:6px 0 6px 12px;margin:-6px 0;" data-qa="boss-stale-shift" @click="openShiftCloseModal()">已跨 {{ d.staleDays }} 天未交班 ›</text>
        <text v-else class="k63-pulse-readout font-mono-num" :class="ro.idle ? 'k63-pulse-readout-idle' : ro.down ? 'k63-pulse-readout-down' : ''" id="v63PulseReadout">{{ ro.text }}</text>
      </view>
      <view class="k63-cmp-row">
        <view v-for="e in cmpEntries" :key="e.key" class="k63-cmp-chip" :class="e.on ? 'k63-cmp-chip-on' : ''" :data-qa="'boss-cmp-' + e.key" @click="selectV63Baseline(e.key)">
          <view class="flex items-center"><view class="k63-cmp-dash"></view><text>{{ e.label }}</text></view>
          <text class="k63-cmp-val font-mono-num" :class="e.down ? 'k63-cmp-val-down' : ''">{{ e.val }}<text class="k63-cmp-pct">{{ e.pct }}</text></text>
        </view>
        <view v-if="cmpSingle" class="k63-cmp-chip k63-cmp-chip-on">
          <view class="flex items-center"><view class="k63-cmp-dash"></view><text>较{{ cmpSingle.short }}</text></view>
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
      class="px-3.5 rounded-2xl card-metal flex items-center justify-between gap-2 shrink-0"
      :class="apprSummary.total > 0 ? 'py-2.5' : 'py-1.5'"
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
        <!-- 首页改动 4：没有待审时只留一行细条（不写"退品 0 · 换品 0 · 超额赠 0"） -->
        <view v-if="apprSummary.total > 0" class="text-[11px] text-[#8E95A8] font-mono-num">
          退品 {{ apprSummary.voidCount }} · 换品 {{ apprSummary.swapCount }} · 超额赠 {{ apprSummary.overGiftCount }}
        </view>
      </view>
      <text class="text-xs shrink-0" :class="apprSummary.total > 0 ? 'text-[#E06478] font-medium' : 'text-[#8E95A8]'">{{ apprSummary.total > 0 ? '去审批 ›' : '审核记录 ›' }}</text>
    </view>

    <!-- 4. 双拼底卡：左=存酒到期提醒 | 右=营销业绩（默认展示的第 4 个模块） -->
    <view v-if="showCard('wake_team')" class="k63-board-foot">
      <view class="k63-bottom-split">
        <view v-if="live.on && state.wakeHidden" class="k63-split-left k63-split-left-clear">
          <view class="k63-split-head"><text>存酒到期提醒</text></view>
          <view class="k63-wake-sub">本店没开通存酒</view>
        </view>
        <view v-else-if="wake.none" class="k63-split-left k63-split-left-clear" data-qa="boss-wake-strip" @click="openLockerExpiringModal()">
          <view class="k63-split-head"><text>存酒到期提醒</text><text class="text-[#63697B]">›</text></view>
          <!-- 首页改动 4：没人要唤醒时不出大大的 0，写一句小字 -->
          <view class="k63-wake-sub" style="margin-top:8px;color:#CFD6E6;">本周没人要唤醒</view>
          <view class="k63-wake-sub">临期已全部跟进</view>
          <view class="k63-wake-cta" style="color:#9298AA;">查看存酒 ›</view>
        </view>
        <view v-else class="k63-split-left" data-qa="boss-wake-strip" @click="openLockerExpiringModal()">
          <view class="k63-split-head">
            <view class="k63-split-title"><view class="k63-risk-dot" style="width:6px;height:6px;display:inline-block;"></view><text>存酒到期提醒</text></view>
            <text class="text-[#F07D92] text-[10.5px]">唤醒 ›</text>
          </view>
          <view class="k63-wake-big">
            <text class="k63-wake-num font-mono-num">{{ wake.count }}</text>
            <text class="k63-wake-unit">位熟客</text>
          </view>
          <view class="k63-wake-sub">{{ wake.sub }}</view>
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
              <text class="k63-rank-amt-1 font-mono-num">{{ fmt(staffEff(lead)) }}</text>
            </view>
            <view v-if="second" class="k63-rank-row">
              <view class="k63-rank-left">
                <text class="k63-rank-badge-2 font-mono-num">2</text>
                <text class="k63-rank-name">{{ second.name }}</text>
              </view>
              <text class="k63-rank-amt font-mono-num">{{ fmt(staffEff(second)) }}</text>
            </view>
            <view v-if="third" class="k63-rank-row">
              <view class="k63-rank-left">
                <text class="k63-rank-badge-3 font-mono-num">3</text>
                <text class="k63-rank-name">{{ third.name }}</text>
              </view>
              <text class="k63-rank-amt font-mono-num">{{ fmt(staffEff(third)) }}</text>
            </view>
          </view>
        </view>
      </view>
    </view>

    <!-- 5. 0.9.3 #14 第 5 卡位双拼：左半卡 = 桌台排行 Top3 ｜ 右半卡 = 点单业绩排行 Top3（各点开看完整排行） -->
    <view v-if="showCard('table_rank') || showCard('waiter_rank')" class="shrink-0" data-qa="boss-table-waiter-split">
      <view
        class="k63-bottom-split"
        :class="tableWaiterPaired ? 'k63-bottom-split-50' : 'k63-bottom-split-1'"
      >
        <view v-if="showCard('table_rank')" class="k63-split-right" data-qa="boss-table-rank" @click="tableRankModalOpen = true">
          <view class="k63-split-head">
            <text>桌台排行</text>
            <text class="text-[10px] text-[#7D8498] whitespace-nowrap" data-qa="boss-table-rank-more">全部 ›</text>
          </view>
          <view v-if="cardsLoading" class="k63-wake-sub">正在同步…</view>
          <view v-else-if="cardsError" class="k63-wake-sub text-[#E06478]" @click.stop="reloadCurrentDashboardCards()">超时点重试</view>
          <view v-else-if="!tableRankTop3.length" class="k63-wake-sub">暂无桌台消费</view>
          <view v-else class="k63-rank-list">
            <view v-for="(tr, ti) in tableRankTop3" :key="tr.tableNo" class="k63-rank-row" :class="ti === 0 ? 'k63-rank-row-1' : ''">
              <view class="k63-rank-left">
                <text :class="ti === 0 ? 'k63-rank-badge-1' : ti === 1 ? 'k63-rank-badge-2' : 'k63-rank-badge-3'" class="font-mono-num">{{ ti === 0 ? '1' : ti + 1 }}</text>
                <text :class="ti === 0 ? 'k63-rank-name-1' : 'k63-rank-name'" class="font-mono-num">{{ tr.tableNo }} 桌</text>
              </view>
              <text :class="ti === 0 ? 'k63-rank-amt-1' : 'k63-rank-amt'" class="font-mono-num">{{ fmt(tr.totalAmount) }}</text>
            </view>
          </view>
        </view>

        <view v-if="tableWaiterPaired" class="k63-split-vsep"></view>

        <view v-if="showCard('waiter_rank')" class="k63-split-right" data-qa="boss-waiter-rank" @click="waiterRankModalOpen = true">
          <view class="k63-split-head">
            <text>点单业绩排行</text>
            <text class="text-[10px] text-[#7D8498] whitespace-nowrap" data-qa="boss-waiter-rank-more">全部 ›</text>
          </view>
          <view v-if="cardsLoading" class="k63-wake-sub">正在同步…</view>
          <view v-else-if="cardsError" class="k63-wake-sub text-[#E06478]" @click.stop="reloadCurrentDashboardCards()">超时点重试</view>
          <view v-else-if="!waiterRankTop3.length" class="k63-wake-sub">暂无点单记录</view>
          <view v-else class="k63-rank-list">
            <view v-for="(w, wi) in waiterRankTop3" :key="w.staffId" class="k63-rank-row" :class="wi === 0 ? 'k63-rank-row-1' : ''">
              <view class="k63-rank-left">
                <text :class="wi === 0 ? 'k63-rank-badge-1' : wi === 1 ? 'k63-rank-badge-2' : 'k63-rank-badge-3'" class="font-mono-num">{{ wi === 0 ? '1' : wi + 1 }}</text>
                <text :class="wi === 0 ? 'k63-rank-name-1' : 'k63-rank-name'">{{ w.staffName }}</text>
              </view>
              <text :class="wi === 0 ? 'k63-rank-amt-1' : 'k63-rank-amt'" class="font-mono-num">{{ fmt(w.amount) }}</text>
            </view>
          </view>
        </view>
      </view>
    </view>

    <!-- 6. 双拼卡 A：左半卡 = 酒水销售排行 Top3 ｜ 右半卡 = 商品出品排行 Top3（#20） -->
    <view v-if="showCard('product_rank') || showCard('output_status')" class="shrink-0">
      <view
        class="k63-bottom-split"
        :class="prodOutPaired ? 'k63-bottom-split-50' : 'k63-bottom-split-1'"
      >
        <view v-if="showCard('product_rank')" class="k63-split-right" data-qa="boss-product-rank" @click="salesRankModalOpen = true">
          <view class="k63-split-head">
            <text>酒水销售排行</text>
            <text class="text-[10px] text-[#7D8498] whitespace-nowrap" data-qa="boss-product-rank-more">全部 ›</text>
          </view>
          <view v-if="cardsLoading" class="k63-wake-sub">正在同步…</view>
          <view v-else-if="cardsError" class="k63-wake-sub text-[#E06478]" @click.stop="reloadCurrentDashboardCards()">超时点重试</view>
          <view v-else-if="!productSalesTop3.length" class="k63-wake-sub">暂无销售数据</view>
          <view v-else class="k63-rank-list">
            <view v-for="(p, idx) in productSalesTop3" :key="p.productId + '-' + idx" class="k63-rank-row" :class="idx === 0 ? 'k63-rank-row-1' : ''">
              <view class="k63-rank-left">
                <text :class="idx === 0 ? 'k63-rank-badge-1' : idx === 1 ? 'k63-rank-badge-2' : 'k63-rank-badge-3'" class="font-mono-num">{{ idx === 0 ? '1' : idx + 1 }}</text>
                <text :class="idx === 0 ? 'k63-rank-name-1' : 'k63-rank-name'">{{ p.name }}</text>
              </view>
              <text :class="idx === 0 ? 'k63-rank-amt-1' : 'k63-rank-amt'" class="font-mono-num">{{ fmt(p.soldAmount) }}</text>
            </view>
          </view>
        </view>

        <view v-if="showCard('product_rank') && showCard('output_status')" class="k63-split-vsep"></view>

        <view v-if="showCard('output_status')" class="k63-split-right" data-qa="boss-output-status" @click="outputRankModalOpen = true">
          <view class="k63-split-head">
            <text>商品出品排行</text>
            <text class="text-[10px] text-[#7D8498] whitespace-nowrap" data-qa="boss-output-rank-more">全部 ›</text>
          </view>
          <view v-if="cardsLoading" class="k63-wake-sub">正在同步…</view>
          <view v-else-if="cardsError" class="k63-wake-sub text-[#E06478]" @click.stop="reloadCurrentDashboardCards()">超时点重试</view>
          <view v-else-if="!outputTop3.length" class="k63-wake-sub">暂无出品记录</view>
          <view v-else class="k63-rank-list">
            <view v-for="(o, oi) in outputTop3" :key="o.productId" class="k63-rank-row" :class="oi === 0 ? 'k63-rank-row-1' : ''">
              <view class="k63-rank-left">
                <text :class="oi === 0 ? 'k63-rank-badge-1' : oi === 1 ? 'k63-rank-badge-2' : 'k63-rank-badge-3'" class="font-mono-num">{{ oi === 0 ? '1' : oi + 1 }}</text>
                <text :class="oi === 0 ? 'k63-rank-name-1' : 'k63-rank-name'">{{ o.name }}</text>
              </view>
              <text :class="oi === 0 ? 'k63-rank-amt-1' : 'k63-rank-amt'" class="font-mono-num">{{ o.outputQty }}份</text>
            </view>
          </view>
        </view>
      </view>
    </view>

    <!-- 8. 营销赠送金额（点击查看赠送商品明细） -->
    <view v-if="showCard('staff_gift')" class="p-3.5 rounded-2xl card-metal space-y-2 shrink-0" data-qa="boss-staff-gift">
      <view class="flex items-center justify-between">
        <text class="text-xs font-semibold text-[#F4F6FA]">营销赠送金额</text>
        <text class="text-[10px] text-[#7D8498]">点人员查看赠送明细</text>
      </view>
      <view v-if="cardsLoading" class="py-3 text-center text-[11px] text-[#7D8498]">正在同步赠送数据…</view>
      <view v-else-if="cardsError" class="py-3 text-center text-[11px] text-[#E06478]" @click.stop="reloadCurrentDashboardCards()">同步超时，点击重新加载</view>
      <view v-else-if="!(extCards.staffGifts || []).length" class="py-3 text-center text-[11px] text-[#7D8498]">这一段暂无赠送记录</view>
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

    <!-- 9. 销售业绩排行（0.9.3 #14 点单业绩排行挪到第 5 卡位跟桌台排行双拼，这里只剩销售业绩，勾了才出） -->
    <view v-if="showCard('sales_rank')" class="shrink-0">
      <view class="k63-bottom-split k63-bottom-split-1">
        <view class="k63-split-right" data-qa="boss-sales-perf-rank" @click="openV63TeamModal()">
          <view class="k63-split-head">
            <text>销售业绩排行</text>
            <text class="text-[10px] text-[#7D8498] whitespace-nowrap">全部 ›</text>
          </view>
          <view v-if="live.on && !top3.length" class="k63-wake-sub">暂无销售业绩</view>
          <view v-else class="k63-rank-list">
            <view v-for="(s, si) in top3" :key="s.name + '-' + si" class="k63-rank-row" :class="si === 0 ? 'k63-rank-row-1' : ''">
              <view class="k63-rank-left">
                <text :class="si === 0 ? 'k63-rank-badge-1' : si === 1 ? 'k63-rank-badge-2' : 'k63-rank-badge-3'" class="font-mono-num">{{ si === 0 ? '1' : si + 1 }}</text>
                <text :class="si === 0 ? 'k63-rank-name-1' : 'k63-rank-name'">{{ s.name }}</text>
              </view>
              <text :class="si === 0 ? 'k63-rank-amt-1' : 'k63-rank-amt'" class="font-mono-num">{{ fmt(s.amt) }}</text>
            </view>
          </view>
        </view>
      </view>
    </view>

    <!-- 若所有模块均被隐藏时的兜底提示 -->
    <view v-if="!ALL_CARD_DEFS.some((c) => showCard(c.key))" class="py-12 text-center space-y-2">
      <view class="text-sm text-[#CFD6E6]">当前已隐藏全部看板模块</view>
      <view class="px-4 py-2 rounded-full btn-vapor text-xs mx-auto" @click="openCardCfgModal()">重新勾选模块</view>
    </view>

    <!-- 弹窗 1：自定义勾选看板模块（#19 紧凑双列小方块多选框，一屏看完免长列表滚动） -->
    <view v-if="cfgModalOpen" class="k63-staff-mask">
      <view class="absolute inset-0 bg-black/80" @click="cfgModalOpen = false"></view>
      <view class="relative z-10 w-full sheet-up k63-staff-sheet k64-safe-b" data-qa="boss-cfg-modal">
        <view class="flex items-center justify-between gap-2">
          <view class="flex items-center gap-2 min-w-0">
            <text class="text-sm font-semibold text-[#F4F6FA]">看板模块</text>
            <text class="text-[10.5px] text-[#7D8498] font-mono-num">已选 {{ cfgDraft.length }}/{{ ALL_CARD_DEFS.length }}</text>
          </view>
          <view class="flex items-center gap-3 shrink-0">
            <text class="text-[11px] text-[#8E95A8]" @click="cfgDraft = DEFAULT_CARD_KEYS.slice()">默认前4个</text>
            <text class="text-xs text-[#E06478]" @click="cfgDraft = ALL_CARD_KEYS.slice()">全选</text>
          </view>
        </view>
        <view class="grid grid-cols-2 gap-2">
          <view
            v-for="c in ALL_CARD_DEFS"
            :key="c.key"
            class="px-2.5 py-2.5 rounded-xl border flex items-center gap-2"
            :class="cfgDraft.includes(c.key) ? 'bg-[#C4253D]/15 border-[#C4253D]/40 text-[#F4F6FA]' : 'bg-white/[0.03] border-white/[0.07] text-[#8E95A8]'"
            :data-qa="'boss-cfg-item-' + c.key"
            @click="toggleCfgKey(c.key)"
          >
            <view class="w-4 h-4 rounded border flex items-center justify-center text-[10px] shrink-0" :class="cfgDraft.includes(c.key) ? 'bg-[#C4253D] border-[#C4253D] text-white' : 'border-white/[0.14]'">
              {{ cfgDraft.includes(c.key) ? '✓' : '' }}
            </view>
            <text class="text-xs font-medium truncate">{{ c.label }}</text>
          </view>
        </view>
        <view class="flex items-center gap-2 pt-1">
          <view class="as-btn flex-1 py-2.5 rounded-full btn-dark text-xs text-center" @click="cfgModalOpen = false">取消</view>
          <view class="as-btn flex-1 py-2.5 rounded-full btn-vapor text-xs font-semibold text-center" data-qa="boss-cfg-save" @click="confirmCardCfg()">保存设置</view>
        </view>
      </view>
    </view>

    <!-- 弹窗 2：桌台排行完整榜（0.9.5 #14 支持按区域筛选 + 点击查看该桌具体消费订单） -->
    <view v-if="tableRankModalOpen" class="k63-staff-mask">
      <view class="absolute inset-0 bg-black/80" @click="tableRankModalOpen = false"></view>
      <view class="relative z-10 w-full sheet-up k63-td-sheet k63-td-tall flex flex-col overflow-hidden" data-qa="boss-table-rank-modal">
        <view class="k63-td-head flex items-center gap-2.5 pt-3">
          <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center shrink-0" @click="tableRankModalOpen = false">‹</view>
          <view class="flex-1 min-w-0">
            <view class="text-sm font-semibold text-[#F4F6FA]">桌台消费完整排行</view>
            <view class="text-[10.5px] text-[#8E95A8]">按区域筛选 · 点桌台查看具体消费订单</view>
          </view>
        </view>
        <view v-if="(extCards.areas || []).length" class="px-4 py-2 border-b border-white/[0.06] flex items-center gap-1.5 overflow-x-auto no-scrollbar shrink-0">
          <view
            class="px-2.5 py-1 rounded-full text-[11px] shrink-0"
            :class="tableAreaId === 0 ? 'btn-silver font-medium' : 'btn-dark text-[#9DA4B8]'"
            data-qa="boss-table-area-all"
            @click="tableAreaId = 0"
          >全部</view>
          <view
            v-for="a in extCards.areas"
            :key="a.id"
            class="px-2.5 py-1 rounded-full text-[11px] shrink-0"
            :class="tableAreaId === Number(a.id) ? 'btn-silver font-medium' : 'btn-dark text-[#9DA4B8]'"
            :data-qa="'boss-table-area-' + a.id"
            @click="tableAreaId = Number(a.id)"
          >{{ a.name }}</view>
        </view>
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="min-height:0;">
          <view class="px-4 py-3 space-y-2">
            <view v-if="!filteredTableRank.length" class="py-12 text-center text-xs text-[#7D8498]">该区域暂无桌台消费记录</view>
            <view
              v-for="(tr, idx) in filteredTableRank"
              :key="tr.tableNo"
              class="p-3 rounded-xl bg-white/[0.03] border border-white/[0.06] flex items-center justify-between gap-2"
              :data-qa="'boss-table-row-' + idx"
              @click="activeTableRank = tr"
            >
              <view class="flex items-center gap-2.5 min-w-0">
                <text class="w-6 text-center text-xs font-mono-num shrink-0" :class="idx === 0 ? 'text-[#E06478] font-semibold' : 'text-[#8E95A8]'">{{ idx + 1 }}</text>
                <view class="min-w-0">
                  <view class="flex items-center gap-1.5">
                    <text class="text-xs font-semibold text-[#F4F6FA] font-mono-num">{{ tr.tableNo }} 桌</text>
                    <text v-if="tr.areaName" class="px-1.5 py-0.5 rounded bg-white/[0.08] text-[9.5px] text-[#9DA4B8]">{{ tr.areaName }}</text>
                  </view>
                  <view class="text-[10.5px] text-[#7D8498] font-mono-num">{{ tr.orderCount }} 轮 · {{ tr.guests }} 位客人</view>
                </view>
              </view>
              <view class="flex items-center gap-1.5 shrink-0">
                <text class="text-sm font-semibold text-[#CFD6E6] font-mono-num">{{ fmt(tr.totalAmount) }}</text>
                <text class="text-xs text-[#63697B]">›</text>
              </view>
            </view>
          </view>
        </scroll-view>
      </view>
    </view>

    <!-- 弹窗 2b：0.9.5 #14 单桌具体消费订单明细 -->
    <view v-if="activeTableRank" class="k63-staff-mask" style="z-index:85;">
      <view class="absolute inset-0 bg-black/80" @click="activeTableRank = null"></view>
      <view class="relative z-10 w-full sheet-up k63-td-sheet k63-td-tall flex flex-col overflow-hidden" data-qa="boss-table-orders-modal">
        <view class="k63-td-head flex items-center gap-2.5 pt-3">
          <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center shrink-0" @click="activeTableRank = null">‹</view>
          <view class="flex-1 min-w-0">
            <view class="text-sm font-semibold text-[#F4F6FA]">{{ activeTableRank.tableNo }} 桌 · 消费订单明细</view>
            <view class="text-[10.5px] text-[#8E95A8] font-mono-num">{{ activeTableRank.areaName ? activeTableRank.areaName + ' · ' : '' }}{{ activeTableRank.orderCount }} 张单 · 合计 {{ fmt(activeTableRank.totalAmount) }}</view>
          </view>
        </view>
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="min-height:0;">
          <view class="px-4 py-3 space-y-2.5">
            <view v-if="!(activeTableRank.orders || []).length" class="py-12 text-center text-xs text-[#7D8498]">暂无可展示的订单明细</view>
            <view v-for="ord in activeTableRank.orders || []" :key="ord.orderId" class="p-3.5 rounded-2xl bg-white/[0.03] border border-white/[0.07] space-y-2">
              <view class="flex items-center justify-between gap-2 text-[11px] font-mono-num">
                <view class="flex items-center gap-1.5 min-w-0">
                  <text class="text-[#F4F6FA] font-semibold">单号 {{ ord.orderNo }}</text>
                  <text class="px-1.5 py-0.5 rounded text-[9.5px]" :class="ord.status === 1 ? 'bg-white/[0.08] text-[#CFD6E6]' : 'bg-[#C4253D]/20 text-[#E06478]'">{{ ord.status === 1 ? '已结清' : '在座未结' }}</text>
                </view>
                <text class="text-[#7D8498] shrink-0">{{ ord.openedAt }}{{ ord.closedAt ? ' – ' + ord.closedAt : '' }}</text>
              </view>
              <view class="text-[10.5px] text-[#8E95A8]">营销：{{ ord.staffName || '自来客' }} · {{ ord.payText || '未结' }}</view>
              <view v-if="(ord.items || []).length" class="pt-1.5 border-t border-white/[0.06] space-y-1">
                <view v-for="(it, ii) in ord.items" :key="ii" class="flex items-center justify-between gap-2 text-xs" :class="it.voided ? 'opacity-50' : ''">
                  <view class="flex items-center gap-1.5 min-w-0">
                    <text class="text-[#E5E8F0] truncate" :class="it.voided ? 'line-through' : ''">{{ it.name }} ×{{ it.quantity }}</text>
                    <text v-if="it.voided" class="k63-tag-void">退</text>
                    <text v-else-if="it.gifted" class="k63-td-mini-tag">赠</text>
                  </view>
                  <text class="font-mono-num text-[#CFD6E6] shrink-0" :class="it.voided ? 'line-through' : ''">{{ it.gifted ? '¥0' : fmt(it.amount) }}</text>
                </view>
              </view>
              <view class="pt-1.5 border-t border-white/[0.06] flex items-center justify-between text-[11px] font-mono-num">
                <text class="text-[#8E95A8]">已付 {{ fmt(ord.paidAmount) }}</text>
                <text class="text-[#F4F6FA] font-semibold">消费 {{ fmt(ord.totalAmount) }}</text>
              </view>
            </view>
          </view>
        </scroll-view>
      </view>
    </view>

    <!-- 弹窗 3：营销赠送商品详情 -->
    <view v-if="activeGiftStaff" class="k63-staff-mask">
      <view class="absolute inset-0 bg-black/80" @click="activeGiftStaff = null"></view>
      <view class="relative z-10 w-full sheet-up k63-td-sheet k63-td-tall flex flex-col overflow-hidden" data-qa="boss-gift-detail-modal">
        <view class="k63-td-head flex items-center gap-2.5 pt-3">
          <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center shrink-0" @click="activeGiftStaff = null">‹</view>
          <view class="flex-1 min-w-0">
            <view class="text-sm font-semibold text-[#F4F6FA]">{{ activeGiftStaff.staffName }} · 赠送明细</view>
            <view class="text-[10.5px] text-[#8E95A8] font-mono-num">共 {{ activeGiftStaff.totalQty }} 份 · 合计 {{ fmt(activeGiftStaff.totalAmount) }}</view>
          </view>
        </view>
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="min-height:0;">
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

    <!-- 弹窗 4：充值支付方式明细 -->
    <view v-if="topupModalOpen" class="k63-staff-mask">
      <view class="absolute inset-0 bg-black/80" @click="topupModalOpen = false"></view>
      <view class="relative z-10 w-full sheet-up k63-td-sheet k63-td-tall flex flex-col overflow-hidden" data-qa="boss-topup-modal">
        <view class="k63-td-head flex items-center gap-2.5 pt-3">
          <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center shrink-0" @click="topupModalOpen = false">‹</view>
          <view class="flex-1 min-w-0">
            <view class="text-sm font-semibold text-[#F4F6FA]">{{ label }}充值 · 支付方式明细</view>
            <view class="text-[10.5px] text-[#8E95A8] font-mono-num">净充值合计 {{ fmt(topupVal) }}</view>
          </view>
        </view>
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="min-height:0;">
          <view class="px-4 py-3 space-y-3">
            <!-- 支付方式汇总 -->
            <view class="p-3.5 rounded-2xl bg-white/[0.03] border border-white/[0.07] space-y-2.5">
              <view class="flex items-center justify-between">
                <text class="text-xs font-semibold text-[#F4F6FA]">按支付方式汇总</text>
                <text class="text-xs font-semibold font-mono-num text-[#CFD6E6]">{{ fmt(topupVal) }}</text>
              </view>
              <view v-if="!topupMethodRows.length" class="py-3 text-center text-[11px] text-[#7D8498]">
                {{ live.on ? '当前连接的远端后端尚未同步充值分项字段，切换「本机开发库」或发版后立即显示' : '这一段暂无充值记录' }}
              </view>
              <view v-else class="space-y-2.5">
                <view v-for="m in topupMethodRows" :key="m.method" class="space-y-1">
                  <view class="flex items-center justify-between text-xs">
                    <view class="flex items-center gap-1.5">
                      <view class="k63-ch-dot" :class="m.dotCls"></view>
                      <text class="text-[#F4F6FA]">{{ m.label }}</text>
                      <text class="text-[10.5px] text-[#7D8498] font-mono-num">{{ m.count }} 笔</text>
                    </view>
                    <view class="flex items-center gap-2 font-mono-num">
                      <text class="text-[10.5px] text-[#8E95A8]">{{ m.pct }}%</text>
                      <text class="font-semibold text-[#F4F6FA]">{{ fmt(m.amount) }}</text>
                    </view>
                  </view>
                  <view class="h-1.5 rounded-full bg-white/[0.06] overflow-hidden">
                    <view class="h-full rounded-full" :style="`width:${m.pct}%;background:${m.barColor};`"></view>
                  </view>
                </view>
              </view>
            </view>

            <!-- 逐笔充值流水 -->
            <view class="space-y-2">
              <view class="text-xs font-semibold text-[#CFD6E6]">充值记录</view>
              <view v-if="!(extCards.topupLogs || []).length" class="py-6 text-center text-[11px] text-[#7D8498]">这一段暂无充值流水</view>
              <view
                v-for="t in extCards.topupLogs || []"
                :key="t.txnId"
                class="p-3 rounded-xl bg-white/[0.03] border border-white/[0.06] flex items-center justify-between gap-2"
                :class="t.undone ? 'opacity-50' : ''"
              >
                <view class="min-w-0 flex-1 space-y-1">
                  <view class="flex items-center gap-1.5">
                    <text class="px-1.5 py-0.5 rounded bg-white/[0.08] text-[10px] text-[#CFD6E6]">{{ t.payLabel }}</text>
                    <text class="text-xs font-medium text-[#F4F6FA] truncate" :class="t.undone ? 'line-through text-[#8E95A8]' : ''">{{ t.cardName || '会员' }}{{ t.phoneTail ? ' · ' + t.phoneTail : '' }}</text>
                    <text v-if="t.undo" class="text-[10px] text-[#E06478]">撤回</text>
                    <text v-else-if="t.undone" class="text-[10px] text-[#7D8498]">已撤销</text>
                  </view>
                  <view class="text-[10.5px] text-[#7D8498] font-mono-num">
                    {{ t.tableNo ? t.tableNo + ' 桌' : '无桌散充' }}{{ t.staffName ? ' · 归属 ' + t.staffName : '' }}{{ t.at ? ' · ' + t.at : '' }}
                  </view>
                </view>
                <text class="text-xs font-semibold font-mono-num shrink-0" :class="t.undo ? 'text-[#E06478]' : t.undone ? 'line-through text-[#7D8498]' : 'text-[#F4F6FA]'">
                  {{ t.undo ? '−' + fmt(Math.abs(t.amount)) : fmt(t.amount) }}
                </text>
              </view>
            </view>
          </view>
        </scroll-view>
        <view class="px-4 py-3 border-t border-white/[0.08] flex items-center gap-2 shrink-0 k64-safe-b">
          <view class="as-btn flex-1 py-2.5 rounded-full btn-dark text-xs text-center" @click="topupModalOpen = false">关闭</view>
          <view class="as-btn flex-1 py-2.5 rounded-full btn-vapor text-xs font-semibold text-center" data-qa="boss-topup-go-member" @click="openMemberTopupFromDetail()">去会员充值</view>
        </view>
      </view>
    </view>

    <!-- 弹窗 4b：0.9.3 #18 收款总额明细（每个数都是后端给的，前端不自己加减） -->
    <view v-if="receivedModalOpen && totalReceived != null" class="k63-staff-mask">
      <view class="absolute inset-0 bg-black/80" @click="receivedModalOpen = false"></view>
      <view class="relative z-10 w-full sheet-up k63-staff-sheet k64-safe-b" data-qa="boss-received-modal">
        <view class="flex items-center justify-between gap-2">
          <view class="min-w-0">
            <view class="text-sm font-semibold text-[#F4F6FA]">{{ label }}收款总额</view>
            <view class="text-[10.5px] text-[#8E95A8]">营业额 + 会员充值 − 会员消费</view>
          </view>
          <view class="w-8 h-8 rounded-full btn-dark text-xs flex items-center justify-center shrink-0" data-qa="boss-received-close" @click="receivedModalOpen = false">✕</view>
        </view>
        <view class="rounded-2xl bg-white/[0.025] border border-white/[0.08] divide-y divide-white/[0.07] text-xs">
          <view class="p-3 flex justify-between items-center">
            <text class="text-[#D2D8E8]">营业额</text>
            <text class="font-mono-num font-medium text-[#F4F6FA]">{{ fmt(turnover) }}</text>
          </view>
          <view class="p-3 flex justify-between items-center">
            <text class="text-[#D2D8E8]">+ 会员充值</text>
            <text class="font-mono-num font-medium text-[#F4F6FA]">{{ fmt(topupVal) }}</text>
          </view>
          <view class="p-3 flex justify-between items-center">
            <view>
              <view class="text-[#D2D8E8]">− 会员消费</view>
              <view v-if="hasMemberSplit" class="text-[10px] text-[#63697B] mt-0.5 font-mono-num">本金 {{ fmt(d.memberPrincipalSpend) }} · 赠送 {{ fmt(d.memberGiftSpend) }}</view>
            </view>
            <text class="font-mono-num font-medium text-[#E5687D]">−{{ fmt(cardSpendVal) }}</text>
          </view>
          <view class="p-3 flex justify-between items-center bg-white/[0.03]">
            <text class="text-[#F4F6FA] font-medium">= 收款总额</text>
            <text class="font-mono-num text-base font-semibold text-[#F4F6FA]">{{ fmt(totalReceived) }}</text>
          </view>
        </view>
        <view class="space-y-1.5">
          <view class="text-[10.5px] text-[#8E95A8] px-1">落袋核对（两边相等）</view>
          <view class="rounded-2xl bg-white/[0.025] border border-white/[0.08] divide-y divide-white/[0.07] text-xs">
            <view class="p-3 flex justify-between items-center"><text class="text-[#D2D8E8]">点单微信</text><text class="font-mono-num text-[#F4F6FA]">{{ fmt(d.wxRev || 0) }}</text></view>
            <view class="p-3 flex justify-between items-center"><text class="text-[#D2D8E8]">点单支付宝</text><text class="font-mono-num text-[#F4F6FA]">{{ fmt(d.aliRev || 0) }}</text></view>
            <view class="p-3 flex justify-between items-center"><text class="text-[#D2D8E8]">点单现金</text><text class="font-mono-num text-[#F4F6FA]">{{ fmt(d.cashRev || 0) }}</text></view>
            <view class="p-3 flex justify-between items-center"><text class="text-[#D2D8E8]">团购</text><text class="font-mono-num text-[#F4F6FA]">{{ fmt(d.groupRev || 0) }}</text></view>
            <view class="p-3 flex justify-between items-center"><text class="text-[#D2D8E8]">会员充值</text><text class="font-mono-num text-[#F4F6FA]">{{ fmt(topupVal) }}</text></view>
            <view class="p-3 flex justify-between items-center bg-white/[0.03]"><text class="text-[#F4F6FA] font-medium">= 收款总额</text><text class="font-mono-num font-semibold text-[#F4F6FA]">{{ fmt(totalReceived) }}</text></view>
          </view>
        </view>
      </view>
    </view>

    <!-- 弹窗 5：酒水销售完整排行 -->
    <view v-if="salesRankModalOpen" class="k63-staff-mask">
      <view class="absolute inset-0 bg-black/80" @click="salesRankModalOpen = false"></view>
      <view class="relative z-10 w-full sheet-up k63-td-sheet k63-td-tall flex flex-col overflow-hidden" data-qa="boss-sales-rank-modal">
        <view class="k63-td-head flex items-center gap-2.5 pt-3">
          <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center shrink-0" @click="salesRankModalOpen = false">‹</view>
          <view class="flex-1 min-w-0">
            <view class="text-sm font-semibold text-[#F4F6FA]">酒水销售完整排行</view>
            <view class="text-[10.5px] text-[#8E95A8]">共 {{ filteredProductSales.length }} 款 · 可按分类筛选</view>
          </view>
        </view>
        <view class="px-4 py-2 border-b border-white/[0.06] shrink-0">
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
        </view>
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="min-height:0;">
          <view class="px-4 py-3 space-y-2">
            <view v-if="!filteredProductSales.length" class="py-12 text-center text-xs text-[#7D8498]">该分类暂无销售数据</view>
            <view v-for="(p, idx) in filteredProductSales" :key="p.productId + '-' + idx" class="p-3 rounded-xl bg-white/[0.03] border border-white/[0.06] flex items-center justify-between gap-2">
              <view class="flex items-center gap-2.5 min-w-0 flex-1">
                <text class="w-6 text-center text-xs font-mono-num" :class="idx === 0 ? 'text-[#E06478] font-semibold' : 'text-[#8E95A8]'">{{ idx + 1 }}</text>
                <view class="min-w-0 flex-1">
                  <view class="text-xs font-medium text-[#F4F6FA] truncate">{{ p.name }}</view>
                  <view class="text-[10.5px] text-[#7D8498]">{{ p.categoryName }} · 售 {{ p.soldQty }} 份</view>
                </view>
              </view>
              <text class="text-sm font-semibold text-[#CFD6E6] font-mono-num shrink-0">{{ fmt(p.soldAmount) }}</text>
            </view>
          </view>
        </scroll-view>
      </view>
    </view>

    <!-- 弹窗 6：出品完整排行（0.9.5 #14 支持按商品分类筛选） -->
    <view v-if="outputRankModalOpen" class="k63-staff-mask">
      <view class="absolute inset-0 bg-black/80" @click="outputRankModalOpen = false"></view>
      <view class="relative z-10 w-full sheet-up k63-td-sheet k63-td-tall flex flex-col overflow-hidden" data-qa="boss-output-rank-modal">
        <view class="k63-td-head flex items-center gap-2.5 pt-3">
          <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center shrink-0" @click="outputRankModalOpen = false">‹</view>
          <view class="flex-1 min-w-0">
            <view class="text-sm font-semibold text-[#F4F6FA]">出品完整排行</view>
            <view class="text-[10.5px] text-[#8E95A8]">共 {{ filteredOutputStatus.length }} 款 · 出品总数 = 销售 + 赠送</view>
          </view>
        </view>
        <view v-if="(extCards.categories || []).length" class="px-4 py-2 border-b border-white/[0.06] flex items-center gap-1.5 overflow-x-auto no-scrollbar shrink-0">
          <view
            class="px-2.5 py-1 rounded-full text-[11px] shrink-0"
            :class="outputCatId === 0 ? 'btn-silver font-medium' : 'btn-dark text-[#9DA4B8]'"
            data-qa="boss-output-cat-all"
            @click="outputCatId = 0"
          >全部</view>
          <view
            v-for="c in extCards.categories"
            :key="c.id"
            class="px-2.5 py-1 rounded-full text-[11px] shrink-0"
            :class="outputCatId === Number(c.id) ? 'btn-silver font-medium' : 'btn-dark text-[#9DA4B8]'"
            :data-qa="'boss-output-cat-' + c.id"
            @click="outputCatId = Number(c.id)"
          >{{ c.name }}</view>
        </view>
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="min-height:0;">
          <view class="px-4 py-3 space-y-2">
            <view v-if="!filteredOutputStatus.length" class="py-12 text-center text-xs text-[#7D8498]">该分类暂无出品记录</view>
            <view v-for="(o, idx) in filteredOutputStatus" :key="o.productId + '-' + idx" class="p-3 rounded-xl bg-white/[0.03] border border-white/[0.06] flex items-center justify-between gap-2">
              <view class="flex items-center gap-2.5 min-w-0 flex-1">
                <text class="w-6 text-center text-xs font-mono-num" :class="idx === 0 ? 'text-[#E06478] font-semibold' : 'text-[#8E95A8]'">{{ idx + 1 }}</text>
                <view class="min-w-0 flex-1">
                  <view class="text-xs font-medium text-[#F4F6FA] truncate">{{ o.name }}</view>
                  <view class="text-[10.5px] text-[#7D8498] font-mono-num">{{ o.categoryName ? o.categoryName + ' · ' : '' }}销售 {{ o.soldQty }} 份 · 赠送 {{ o.giftQty }} 份</view>
                </view>
              </view>
              <text class="text-sm font-semibold text-[#CFD6E6] font-mono-num shrink-0">共 {{ o.outputQty }} 份</text>
            </view>
          </view>
        </scroll-view>
      </view>
    </view>

    <!-- 弹窗 7：服务员点单业绩完整排行 -->
    <view v-if="waiterRankModalOpen" class="k63-staff-mask">
      <view class="absolute inset-0 bg-black/80" @click="waiterRankModalOpen = false"></view>
      <view class="relative z-10 w-full sheet-up k63-td-sheet k63-td-tall flex flex-col overflow-hidden" data-qa="boss-waiter-rank-modal">
        <view class="k63-td-head flex items-center gap-2.5 pt-3">
          <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center shrink-0" @click="waiterRankModalOpen = false">‹</view>
          <view class="flex-1 min-w-0">
            <view class="text-sm font-semibold text-[#F4F6FA]">服务员点单业绩完整排行</view>
            <view class="text-[10.5px] text-[#8E95A8]">按实际点单人折前消费降序 · 计提 / 不计提按商品设置</view>
          </view>
        </view>
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="min-height:0;">
          <view class="px-4 py-3 space-y-2">
            <view v-if="!(extCards.waiterOrderRank || []).length" class="py-12 text-center text-xs text-[#7D8498]">这一段暂无服务员点单记录</view>
            <view v-for="(w, idx) in extCards.waiterOrderRank || []" :key="w.staffId" class="p-3 rounded-xl bg-white/[0.03] border border-white/[0.06] flex items-center justify-between gap-2">
              <view class="flex items-center gap-2.5 min-w-0 flex-1">
                <text class="w-6 text-center text-xs font-mono-num" :class="idx === 0 ? 'text-[#E06478] font-semibold' : 'text-[#8E95A8]'">{{ idx === 0 ? 'NO.1' : idx + 1 }}</text>
                <view class="min-w-0 flex-1">
                  <view class="text-xs font-medium text-[#F4F6FA] truncate">{{ w.staffName }}</view>
                  <view class="text-[10.5px] text-[#7D8498] font-mono-num">{{ w.orderCount }} 轮点单 · 共 {{ w.itemCount }} 份</view>
                  <!-- 0.9.3 #11 计提 / 不计提 / 单品固定提成（后端算好的；老后端没给的那一项不出） -->
                  <view v-if="w.commissionableAmount != null || w.nonCommissionableAmount != null || w.fixedCommission != null" class="text-[10.5px] text-[#8E95A8] font-mono-num truncate" :data-qa="'boss-waiter-comm-' + w.staffId">
                    <text v-if="w.commissionableAmount != null">计提 {{ fmt(w.commissionableAmount) }}</text>
                    <text v-if="w.nonCommissionableAmount != null"> · 不计提 {{ fmt(w.nonCommissionableAmount) }}</text>
                    <text v-if="w.fixedCommission != null" class="k63-c-peach"> · 固定提成 {{ fmt(w.fixedCommission) }}</text>
                  </view>
                </view>
              </view>
              <view class="shrink-0 text-right">
                <view class="text-[10px] text-[#7D8498]">点单总额</view>
                <text class="text-sm font-semibold text-[#CFD6E6] font-mono-num">{{ fmt(w.amount) }}</text>
              </view>
            </view>
          </view>
        </scroll-view>
      </view>
    </view>
  </view>
</template>
