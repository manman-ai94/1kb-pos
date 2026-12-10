<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.3 老板看板：照母本（界面稿/6.3-全端升级方案/1kb_v63_studio.html）的 renderBossDashboard() 原样搬的，
// 结构、类名、文字、顺序都不改；样式全在 styles/k63.css（脚本从母本里取的），这里不写样式。
// 从上到下：四档时间段 → 营业额和充值 → 实收、单数、客单、未结 → 五渠道光谱盘 → 实收脉搏（PulseChart，Canvas 2D）
// → 存酒到期唤醒条 → 营销业绩领奖台。
// 页面只读 state 上的字段（形状见 ../6.3-看板数据约定.md）：演示数据是母本的原数，真数据由 live.ts 填；缺着的字段给默认值。
// 6.2 看板上原来有、母本挪去别处的几样（支出、签单未回、风控、打烊战报）：母本把它们放在"更多"页和 AI 页，那两页还没换，
// 所以真数据下先在看板最底下留着入口（包在 v-if="live.on" 里，演示数据下没有，跟母本一模一样），等那两页换了再拿掉。
import { computed } from 'vue'
import PulseChart from '../PulseChart.vue'
import { live } from '../live'
import { state as coreState, tmp as coreTmp, fmt, showToast, totalActiveUnpaid, switchTab } from '../core'
import { openExpenseDetailModal, openCreditTabsModal, openAuditModal, openClosingPosterModal } from '../logic/boss'
import {
  V63_RANGES, v63Data, v63Label, v63ActiveBaseline, v63PulseReadout, v63Team,
  selectV63Range, selectV63Baseline, openV63ReconModal, openV63TeamModal,
  groupExpiringLockerGuests, openLockerExpiringModal,
  wakeExpired,
} from '../logic/board63'

const state = coreState as any
const tmp = coreTmp as any

const d = computed<any>(() => v63Data())
const label = computed(() => v63Label(d.value))
const gross = computed(() => (d.value.rev || 0) + (d.value.gift || 0) + (d.value.disc || 0) + (d.value.cardSpend || 0))
const avg = computed(() => (d.value.orders ? Math.round(d.value.rev / d.value.orders) : 0))
const floating = computed(() => totalActiveUnpaid())
const base = computed<any>(() => v63ActiveBaseline(d.value))

// Dual comparison chips (Today: 较昨日 + 较上周四; Week/Month: single)
const cmpOf = (bVal: number) => {
  const diff = (d.value.rev || 0) - bVal
  const pct = bVal > 0 ? Math.round((diff / bVal) * 100) : 0
  const sign = diff >= 0 ? '+' : '−'
  return { sign, down: diff < 0, val: `${sign}${fmt(Math.abs(diff))}`, pct: bVal > 0 ? `${sign}${Math.abs(pct)}%` : '' } // 对比的那一期是 0：没有可比的百分比，不写（不然是"涨了 ¥624 +0%"）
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
    cashPct: Math.max(4, Math.round(((v.cashRev || 0) / settleTotal) * 100)),
    grpPct: Math.max(4, Math.round(((v.groupRev || 0) / settleTotal) * 100)),
    cardPct: Math.max(4, Math.round(((v.cardSpend || 0) / settleTotal) * 100)),
  }
})

// Recent spark bars
const spark = computed<number[]>(() => {
  const r7: number[] = d.value.recent7 || []
  const rMax = Math.max(...r7, 1)
  return r7.map((v) => Math.max(3, Math.round((v / rMax) * 11)))
})

// 实收脉搏：按住曲线时的位置（0 到 1）由 PulseChart 交上来，右上角、右下角两行字照母本的 v63UpdatePulseReadout() 写
const ro = computed(() => v63PulseReadout(tmp.pulseScrub))
const pulsePts = computed<any[]>(() => d.value.points || [])
const pulseBase = computed<number[]>(() => (base.value && base.value.points) || [])
const introKey = computed(() => `${state.bossRange}|${state.bossRange === 'today' ? state.bossBaselineKey : ''}`)

// Top-3 Marketing Performance Podium (No percentages!)
const teamSorted = computed<any[]>(() => [...v63Team(d.value)].sort((a: any, b: any) => b.amt - a.amt))
const top3 = computed(() => teamSorted.value.slice(0, 3))
const lead = computed<any>(() => top3.value[0] || { name: '阿杰', short: '杰', amt: 0, orders: 0 })
const second = computed<any>(() => top3.value[1])
const third = computed<any>(() => top3.value[2])
const gapText = computed(() => (second.value ? ` · 领先 ${fmt(Math.max(0, lead.value.amt - second.value.amt))}` : ''))
const runners = computed(() => top3.value.slice(1))

// 3. Expiring Bottle Wake-Up Strip (Grouped by Guest)
const wake = computed<any>(() => {
  const groups: any[] = groupExpiringLockerGuests()
  const pending = groups.filter((g) => !(state.lockerRemindedGuests || {})[g.tail] && g.minDays <= 7)
  if (!pending.length) return { none: true }
  const urgent = pending.filter((g) => !wakeExpired(g.minDays)).sort((a, b) => a.minDays - b.minDays)
  const first = urgent[0] || pending[0]
  const shortWine = String(first.bottles[0].wine || '').split(' ')[0]
  const dayStr = wakeExpired(first.minDays) ? `已过期` : live.on && first.minDays === 0 ? `今日到期` : `剩 ${first.minDays} 天`
  const moreTxt = pending.length > 1 ? ` 等 ${pending.length} 位熟客` : ''
  return { none: false, text: `存酒到期 · ${first.guest}《${shortWine}》${dayStr}${moreTxt}` }
})

// ---- 真数据下暂时留在看板底下的老入口（见文件开头的说明）----
const extra = computed<any>(() => (live.on && state.bossRange !== 'today' && state.boardExtra && state.boardExtra.key === state.bossRange ? state.boardExtra : null))
const varExp = computed(() => (state.expenses || []).reduce((s: number, e: any) => s + e.amt, 0))
const totalExp = computed(() => (d.value.expTotal != null ? d.value.expTotal : (d.value.fixedDaily || 0) + varExp.value))
const net = computed(() => (d.value.rev || 0) - totalExp.value)
const unpaidCredit = computed(() => (state.creditTabs || []).filter((c: any) => !c.settled).reduce((s: number, c: any) => s + c.amt, 0))
</script>

<template>
  <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar">
    <view class="k63-board no-scrollbar">
      <!-- 1. Hero Revenue Dial -->
      <view class="k63-hero">
        <view class="k63-top-row">
          <view class="k63-range-pills">
            <view v-for="r in V63_RANGES" :key="r.id" class="k63-range-pill" :class="state.bossRange === r.id ? 'k63-range-pill-on' : ''" :data-qa="'boss-range-' + r.id" @click="selectV63Range(r.id)">{{ r.l }}</view>
          </view>
        </view>

        <view class="k63-hero-main">
          <view class="k63-hero-btn" data-qa="boss-hero-gross" @click="openV63ReconModal()">
            <view class="k63-hero-kicker"><text>{{ label }}营业额</text><text class="text-[#63697B]">›</text></view>
            <text class="k63-hero-fig font-mono-num" id="v63HeroRev" style="display:block"><text class="k63-hero-yen" style="opacity:1;-webkit-text-fill-color:rgba(232,236,244,0.8)">¥</text>{{ gross.toLocaleString('en-US') }}</text>
          </view>
          <view class="k63-topup-btn" data-qa="boss-hero-topup" @click="showToast(`${label}会员充值 +${fmt(d.cardTopup || 0)}（预收现金流，计入卡池）`)">
            <view class="k63-topup-kicker"><text>{{ label }}充值</text><text class="text-[#63697B]">›</text></view>
            <view class="k63-topup-val font-mono-num">+{{ fmt(d.cardTopup || 0) }}</view>
          </view>
        </view>

        <view class="k63-subline">
          <view class="k63-submeta font-mono-num" @click="openV63ReconModal()">
            <text>实收 <text class="text-[#F4F6FA] font-medium">{{ fmt(d.rev || 0) }}</text></text>
            <text class="text-[#63697B]">·</text>
            <text>{{ d.orders || 0 }}单</text>
            <text class="text-[#63697B]">·</text>
            <text>客单 {{ fmt(avg) }}</text>
          </view>
          <view class="k63-floating-pill font-mono-num" data-qa="boss-floating" @click="switchTab('tables')">未结 {{ fmt(floating) }}</view>
        </view>

        <!-- 2+3 Architectural Channel Instrument (Optical Spectrum Bar + Kinetic Sheen + 会员消费) -->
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
              <view class="k63-ch-mini-track"><view class="k63-ch-mini-fill" :style="`width:${Math.min(100, ch.cashPct * 3)}%;background:#8B95AC;`"></view></view>
            </view>
            <view class="k63-ch-sec-cell k63-ch-pri-sep">
              <view class="k63-ch-label-wrap"><view class="k63-ch-dot k63-ch-dot-grp"></view><text class="k63-ch-sec-name">团购</text></view>
              <text class="k63-ch-sec-val font-mono-num">{{ fmt(d.groupRev || 0) }}</text>
              <view class="k63-ch-mini-track"><view class="k63-ch-mini-fill" :style="`width:${Math.min(100, ch.grpPct * 3)}%;background:#E55A74;`"></view></view>
            </view>
            <view class="k63-ch-sec-cell k63-ch-pri-sep">
              <view class="k63-ch-label-wrap"><view class="k63-ch-dot k63-ch-dot-card"></view><text class="k63-ch-sec-name">会员消费</text></view>
              <text class="k63-ch-sec-val font-mono-num">{{ fmt(d.cardSpend || 0) }}</text>
              <view class="k63-ch-mini-track"><view class="k63-ch-mini-fill" :style="`width:${Math.min(100, ch.cardPct * 3)}%;background:#EE9560;`"></view></view>
            </view>
          </view>
        </view>
      </view>

      <!-- 2. 60fps Optical-Fiber Pulse -->
      <view class="k63-pulse-card">
        <view class="k63-pulse-head">
          <text>实收脉搏</text>
          <!-- 这一班开了超过一天没交（只有真数据下会有）：没按住曲线时右上角标红 -->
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

      <!-- 3. Expiring Bottle Wake-Up Strip (Grouped by Guest)；真数据下没开通存酒的店不出这一条（live.ts 设 state.wakeHidden） -->
      <template v-if="!(live.on && state.wakeHidden)">
        <view v-if="wake.none" class="k63-risk-strip" style="background:rgba(255,255,255,0.03);border-color:rgba(255,255,255,0.09);" data-qa="boss-wake-strip" @click="openLockerExpiringModal()">
          <view class="flex items-center gap-2 text-[12px] text-[#D2D8E8]"><text>存酒到期 · 本周临期客人已全部唤醒</text></view>
          <text class="text-[11.5px] text-[#9298AA]">查看 ›</text>
        </view>
        <view v-else class="k63-risk-strip" data-qa="boss-wake-strip" @click="openLockerExpiringModal()">
          <view class="flex items-center gap-2 text-[12px] text-[#F4F6FA] min-w-0">
            <view class="k63-risk-dot"></view>
            <text class="truncate">{{ wake.text }}</text>
          </view>
          <text class="text-[11.5px] text-[#E5687D] font-medium shrink-0 ml-2">唤醒 ›</text>
        </view>
      </template>

      <!-- 4. 营销业绩 (Clean Header + Top-3 Podium · Zero Awkward Suffix) -->
      <view class="k63-team-card" data-qa="boss-team" @click="openV63TeamModal()">
        <view class="k63-team-head">
          <text>营销业绩</text>
          <text class="text-[11px] text-[#63697B]">完整排行 ›</text>
        </view>
        <!-- 真数据下这一段还没有人开张：不摆演示用的名字，写一句话 -->
        <view v-if="live.on && !top3.length" class="text-[11px] text-[#63697B]">{{ state.bossRange === 'today' ? '还没有人开张' : '这一段没有业绩' }}</view>
        <template v-else>
          <view class="k63-team-row">
            <view class="k63-team-left">
              <view class="k63-medallions">
                <view class="k63-av k63-av-1">{{ lead.short }}<view class="k63-av-1-dot"></view></view>
                <view v-if="second" class="k63-av k63-av-2">{{ second.short }}</view>
                <view v-if="third" class="k63-av k63-av-3">{{ third.short }}</view>
              </view>
              <view class="min-w-0">
                <view class="flex items-center gap-2 whitespace-nowrap">
                  <view class="k63-medal-1 font-mono-num">NO.1</view>
                  <text class="k63-lead-name">{{ lead.name }}</text>
                </view>
                <view class="font-mono-num k63-lead-meta">{{ lead.orders }}单{{ gapText }}</view>
              </view>
            </view>
            <view class="flex items-center gap-1 shrink-0">
              <text class="k63-lead-amt font-mono-num">{{ fmt(lead.amt) }}</text>
            </view>
          </view>
          <template v-if="runners.length">
            <view class="k63-podium-divider"></view>
            <view class="k63-podium-sub">
              <view v-for="(p, idx) in runners" :key="idx" class="k63-tp-cell" :class="idx > 0 ? 'k63-tp-sep' : ''">
                <view class="k63-runner-wrap">
                  <view class="font-mono-num k63-medal-num" :class="idx === 0 ? 'k63-medal-2' : 'k63-medal-3'">{{ idx + 2 }}</view>
                  <text class="k63-runner-name">{{ p.name }}</text>
                </view>
                <text class="font-mono-num k63-runner-amt">{{ fmt(p.amt) }}</text>
              </view>
            </view>
          </template>
        </template>
      </view>

      <!-- 真数据下暂留的老入口：支出、净结余、签单未回、风控验收、打烊战报（母本把它们放在"更多"页和 AI 页，那两页换了以后这里拿掉） -->
      <view v-if="live.on" class="space-y-2" style="margin-top:11px">
        <view class="grid grid-cols-3 gap-2">
          <view class="as-btn p-3 rounded-2xl card-metal text-left" data-qa="boss-old-expense" @click="openExpenseDetailModal()">
            <view class="text-[10px] text-[#8E93A4]">支出 ›</view>
            <view class="font-mono-num text-sm font-medium text-[#F3F4F8] mt-1">{{ fmt(totalExp) }}</view>
          </view>
          <view class="p-3 rounded-2xl card-metal">
            <view class="text-[10px] text-[#8E93A4]">净结余</view>
            <view class="font-mono-num text-sm font-medium mt-1" :class="net >= 0 ? 'text-[#CFD6E6]' : 'text-[#E06478]'">{{ fmt(net) }}</view>
          </view>
          <view class="as-btn p-3 rounded-2xl card-metal text-left" data-qa="boss-old-credit" @click="openCreditTabsModal()">
            <view class="text-[10px] text-[#8E93A4]">签单未回 ›</view>
            <view class="font-mono-num text-sm font-medium text-[#E06478] mt-1">{{ fmt(unpaidCredit) }}</view>
          </view>
        </view>
        <view class="w-full p-3 rounded-2xl card-crimson flex items-center justify-between text-xs" data-qa="boss-old-audit" @click="openAuditModal()">
          <text class="text-[#F3F4F8]">{{ state.shift.closed || state.shift.pendingAccept ? '有交班盲盘单待验收 · ' : '' }}风控 {{ extra ? extra.logs.length : state.auditLogs.length }} 条 · 赠 {{ fmt(extra ? extra.gift : state.shift.giftQuotaUsed) }}</text>
          <text class="text-[#E06478]">{{ state.shift.closed || state.shift.pendingAccept ? '验收 ›' : '查看 ›' }}</text>
        </view>
        <view v-if="state.bossRange === 'today'" class="w-full p-3 rounded-2xl card-metal flex items-center justify-between text-xs" data-qa="boss-old-poster" @click="openClosingPosterModal()">
          <text class="text-[#F3F4F8]">打烊战报</text>
          <text class="text-[#8E93A4]">生成 ›</text>
        </view>
      </view>
    </view>
  </scroll-view>
</template>
