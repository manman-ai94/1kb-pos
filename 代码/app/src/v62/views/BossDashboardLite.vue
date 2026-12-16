<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 【只在本机网页对比页用的原型，不进小程序包】老板首页"建议版"：首屏只回答三件事（赚了多少、跟平时比、有什么要处理），
// 其余收起来点开看。数都用跟现在看板同一套（v63Data、totalActiveUnpaid、审批汇总、存酒到期、看板卡片），不新算钱。
// 怎么打开：Shell.vue 里只在 H5 并且 state.bossLite 为真时换成这一页；对比页 /compare-boss.html 会把右边那台手机设成真
import { computed, ref } from 'vue'
import PulseChart from '../PulseChart.vue'
import { live } from '../live'
import { state as coreState, tmp as coreTmp, fmt, totalActiveUnpaid, tableUnpaidSpend } from '../core'
import {
  V63_RANGES, v63Data, v63Label, v63ActiveBaseline, v63PulseReadout, v63Team,
  selectV63Range, selectV63Baseline, openV63ReconModal, groupExpiringLockerGuests, openLockerExpiringModal, jumpToPostpayTables,
} from '../logic/board63'

const state = coreState as any
const tmp = coreTmp as any
const d = computed<any>(() => v63Data())
const label = computed(() => v63Label(d.value))

// 金额写法：不带 .00；过万写"1.24 万"
function money(v: any) {
  const n = Number(v || 0)
  const a = Math.abs(n)
  const sign = n < 0 ? '−' : ''
  if (a >= 10000) return `${sign}¥${(Math.round(a / 100) / 100).toFixed(2).replace(/\.?0+$/, '')} 万`
  return sign + '¥' + Math.round(a).toLocaleString('en-US')
}

const actualRev = computed(() => Number(d.value.rev || 0))
const topupVal = computed(() => Number(d.value.cardTopup || 0))
const turnover = computed(() => (d.value.turnover != null ? Number(d.value.turnover) : actualRev.value + Number(d.value.cardSpend || 0)))
const unpaid = computed(() => totalActiveUnpaid())
const unpaidTables = computed(() => (state.tables || []).filter((t: any) => ['occupied', 'precheck', 'claim'].includes(t.status) && tableUnpaidSpend(t) > 0))

// 跟平时比：今天按"上周同一天此时"（没有就昨日此时）；别的档按基线合计
const pts = computed<any[]>(() => d.value.points || [])
const lastReal = computed(() => {
  let i = pts.value.length - 1
  while (i > 0 && pts.value[i] && pts.value[i].future) i--
  return Math.max(0, i)
})
const cmp = computed<any>(() => {
  const bl = d.value.baselines || {}
  const b = state.bossRange === 'today' ? (bl.lastWeekDay || bl.yesterday) : v63ActiveBaseline(d.value)
  if (!b || !b.points || !b.points.length) return null
  const bVal = state.bossRange === 'today' ? Number(b.points[Math.min(lastReal.value, b.points.length - 1)] || 0) : b.points.reduce((s: number, v: number) => s + v, 0)
  if (bVal <= 0) return null
  const pct = Math.round(((actualRev.value - bVal) / bVal) * 100)
  return { text: `实收比${b.short}${state.bossRange === 'today' ? '同时段' : ''} ${pct >= 0 ? '+' : '−'}${Math.abs(pct)}%`, down: pct < 0 }
})

// 收款渠道：一条比例条，点开看金额
const channelsOpen = ref(false)
const channels = computed(() => {
  const v = d.value
  const rows = [
    { k: '微信', v: Number(v.wxRev || 0), c: '#2BAE66' },
    { k: '支付宝', v: Number(v.aliRev || 0), c: '#4D96FF' },
    { k: '现金', v: Number(v.cashRev || 0), c: '#D9A441' },
    { k: '团购', v: Number(v.groupRev || 0), c: '#9B7BEA' },
    { k: '会员', v: Number(v.cardSpend || 0), c: '#E06478' },
  ].filter((x) => x.v > 0)
  const sum = Math.max(rows.reduce((s, x) => s + x.v, 0), 1)
  return rows.map((x) => ({ ...x, pct: Math.max(3, Math.round((x.v / sum) * 100)) }))
})

// 要处理的事：0 的不出
const appr = computed(() => (state.approvalSummary && state.approvalSummary.total) || 0)
const wineDue = computed(() => groupExpiringLockerGuests().filter((g: any) => !(state.lockerRemindedGuests || {})[g.tail] && g.minDays <= 7).length)
const todos = computed(() => [
  appr.value > 0 ? { k: 'appr', t: `${appr.value} 条待审批`, go: () => { state.subScreen = 'approvals' } } : null,
  wineDue.value > 0 ? { k: 'wine', t: `${wineDue.value} 位客人存酒快到期`, go: () => openLockerExpiringModal() } : null,
  unpaidTables.value.length ? { k: 'unpaid', t: `${unpaidTables.value.length} 桌未结 ${money(unpaid.value)}`, go: () => jumpToPostpayTables() } : null,
].filter(Boolean) as any[])

// 一句大白话（原型：前端照数拼；正式做时改成后端简报给的那句）
const brief = computed(() => {
  const parts: string[] = []
  if (cmp.value) parts.push(cmp.value.down ? `${label.value}比平时弱一些` : `${label.value}比平时好`)
  const top = (cards.value.productSalesRank || [])[0]
  if (top) parts.push(`${top.name}卖得最好`)
  const t0 = unpaidTables.value[0]
  if (t0) parts.push(`${t0.id} 还没结`)
  return parts.length ? parts.join('，') + '。' : ''
})

// 排行：只出第一名，点开看前几名
const DEMO_CARDS = {
  tableRank: [{ tableNo: 'V1', totalAmount: 3680 }, { tableNo: 'A1', totalAmount: 1416 }, { tableNo: 'B2', totalAmount: 860 }],
  waiterOrderRank: [{ staffName: '阿杰', amount: 3820 }, { staffName: '林夕', amount: 1960 }, { staffName: '小陈', amount: 1120 }],
  productSalesRank: [{ name: '麦卡伦 12 年双桶', soldAmount: 3840 }, { name: '迷迭香金汤力', soldAmount: 1872 }, { name: '桂花尼格罗尼', soldAmount: 1584 }],
}
const cards = computed<any>(() => (live.on ? state.dashboardCards || {} : DEMO_CARDS))
const staffEff = (p: any) => (p && p.effAmt != null ? Number(p.effAmt) : Number((p && p.amt) || 0))
const ranks = computed(() => [
  { k: 'team', t: '营销王', rows: [...v63Team(d.value)].sort((a: any, b: any) => staffEff(b) - staffEff(a)).slice(0, 5).map((p: any) => ({ n: p.name, v: staffEff(p) })) },
  { k: 'table', t: '桌台王', rows: (cards.value.tableRank || []).slice(0, 5).map((r: any) => ({ n: r.tableNo + ' 桌', v: r.totalAmount })) },
  { k: 'waiter', t: '点单王', rows: (cards.value.waiterOrderRank || []).slice(0, 5).map((r: any) => ({ n: r.staffName, v: r.amount })) },
  { k: 'product', t: '酒水王', rows: (cards.value.productSalesRank || []).slice(0, 5).map((r: any) => ({ n: r.name, v: r.soldAmount })) },
].filter((r) => r.rows.length))
const rankOpen = ref<string>('')

// 曲线
const base = computed<any>(() => v63ActiveBaseline(d.value))
const pulseBase = computed<number[]>(() => (base.value && base.value.points) || [])
const ro = computed(() => v63PulseReadout(tmp.pulseScrub))
const introKey = computed(() => `lite|${state.bossRange}|${state.bossBaselineKey}`)
const baseChips = computed<any[]>(() => {
  const bl = d.value.baselines
  if (state.bossRange !== 'today' || !bl) return []
  return [['yesterday', bl.yesterday], ['lastWeekDay', bl.lastWeekDay]].filter((x: any) => x[1]).map((x: any) => ({ key: x[0], t: '对比' + x[1].short, on: state.bossBaselineKey === x[0] }))
})
</script>

<template>
  <view class="k63-board no-scrollbar" style="min-height:0;-webkit-overflow-scrolling:touch;overflow-y:auto;">
    <!-- 顶行：四档时间段 -->
    <view class="k63-top-row" style="margin-top:calc(var(--cap-top, 4px) - 4px)">
      <view class="k63-range-pills">
        <view v-for="r in V63_RANGES" :key="r.id" class="k63-range-pill" :class="state.bossRange === r.id ? 'k63-range-pill-on' : ''" @click="selectV63Range(r.id)">{{ r.l }}</view>
      </view>
    </view>

    <!-- 一句大白话 -->
    <view v-if="brief" style="font-size:13px;line-height:1.6;color:#CFD6E6;padding:2px 4px 0;">{{ brief }}</view>

    <!-- 1. 赚了多少：一个大数字 + 一句对比 + 一行小字 -->
    <view class="card-metal" style="border-radius:22px;padding:16px 18px 14px;" data-qa="lite-hero" @click="openV63ReconModal()">
      <view style="font-size:11.5px;color:#8E95A8;display:flex;justify-content:space-between;"><text>{{ label }}营业额</text><text style="color:#63697B;">明细 ›</text></view>
      <view class="font-mono-num" style="font-size:40px;line-height:1.15;font-weight:600;color:#F4F6FA;margin-top:4px;">{{ money(turnover) }}</view>
      <view v-if="cmp" style="font-size:12.5px;margin-top:4px;" :style="cmp.down ? 'color:#E06478' : 'color:#5FD39A'">{{ cmp.text }}</view>
      <view class="font-mono-num" style="font-size:11.5px;color:#8E95A8;margin-top:8px;">实收 {{ money(actualRev) }} · 充值 {{ money(topupVal) }} · 未结 {{ money(unpaid) }}</view>

      <!-- 收款渠道：比例条，点开看金额 -->
      <view style="margin-top:12px;" data-qa="lite-channels" @click.stop="channelsOpen = !channelsOpen">
        <view style="display:flex;height:8px;border-radius:4px;overflow:hidden;background:rgba(255,255,255,0.06);">
          <view v-for="c in channels" :key="c.k" :style="`width:${c.pct}%;background:${c.c};`"></view>
        </view>
        <view style="display:flex;flex-wrap:wrap;gap:4px 10px;margin-top:6px;font-size:10.5px;color:#8E95A8;">
          <view v-for="c in channels" :key="c.k" style="display:flex;align-items:center;gap:4px;">
            <view :style="`width:6px;height:6px;border-radius:3px;background:${c.c};`"></view>
            <text>{{ c.k }}</text>
            <text v-if="channelsOpen" class="font-mono-num" style="color:#E5E8F0;">{{ money(c.v) }}</text>
          </view>
          <text style="margin-left:auto;color:#63697B;">{{ channelsOpen ? '收起' : '点开看金额' }}</text>
        </view>
      </view>
    </view>

    <!-- 2. 要我处理的：有事才出 -->
    <view v-if="todos.length" style="display:flex;flex-wrap:wrap;gap:6px;" data-qa="lite-todos">
      <view v-for="t in todos" :key="t.k" style="padding:6px 11px;border-radius:999px;font-size:11.5px;background:rgba(224,100,120,0.14);color:#F09AA9;border:1px solid rgba(224,100,120,0.28);" @click="t.go()">{{ t.t }} ›</view>
    </view>

    <!-- 3. 跟平时比：曲线 -->
    <view class="k63-pulse-card">
      <view class="k63-pulse-head">
        <text>实收走势</text>
        <text class="k63-pulse-readout font-mono-num" :class="ro.idle ? 'k63-pulse-readout-idle' : ro.down ? 'k63-pulse-readout-down' : ''">{{ ro.text }}</text>
      </view>
      <view v-if="baseChips.length" style="display:flex;gap:6px;margin:2px 0 4px;">
        <view v-for="b in baseChips" :key="b.key" style="padding:3px 9px;border-radius:999px;font-size:10.5px;" :style="b.on ? 'background:rgba(255,255,255,0.12);color:#F4F6FA;' : 'background:rgba(255,255,255,0.04);color:#8E95A8;'" @click="selectV63Baseline(b.key)">{{ b.t }}</view>
      </view>
      <PulseChart :pts="pts" :base-vals="pulseBase" :intro-key="introKey" :surge="tmp.pulseSurge" :settled="!!tmp.pulseSettled" @scrub="tmp.pulseScrub = $event" />
    </view>

    <!-- 4. 排行：只出第一名，点开看前五 -->
    <view style="display:grid;grid-template-columns:1fr 1fr;gap:8px;" data-qa="lite-ranks">
      <view v-for="r in ranks" :key="r.k" class="card-metal" style="border-radius:16px;padding:10px 12px;" :style="rankOpen === r.k ? 'grid-column:span 2;' : ''" @click="rankOpen = rankOpen === r.k ? '' : r.k">
        <view style="font-size:10.5px;color:#8E95A8;display:flex;justify-content:space-between;"><text>{{ r.t }}</text><text style="color:#63697B;">{{ rankOpen === r.k ? '收起' : '›' }}</text></view>
        <template v-if="rankOpen !== r.k">
          <view style="font-size:13px;color:#F4F6FA;margin-top:4px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;">{{ r.rows[0].n }}</view>
          <view class="font-mono-num" style="font-size:12px;color:#CFD6E6;">{{ money(r.rows[0].v) }}</view>
        </template>
        <view v-else style="margin-top:6px;">
          <view v-for="(x, i) in r.rows" :key="i" style="display:flex;justify-content:space-between;font-size:12px;padding:3px 0;" :style="i ? 'color:#CFD6E6' : 'color:#F4F6FA'">
            <text>{{ i + 1 }}. {{ x.n }}</text><text class="font-mono-num">{{ money(x.v) }}</text>
          </view>
        </view>
      </view>
    </view>
    <view style="height:24px;"></view>
  </view>
</template>
