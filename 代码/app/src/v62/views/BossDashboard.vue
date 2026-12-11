<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.3 老板看板：照母本（界面稿/6.3-全端升级方案/1kb_v63_studio.html）的 renderBossDashboard() 原样搬的，
// 结构、类名、文字、顺序都不改；样式全在 styles/k63.css（脚本从母本里取的），这里不写样式。
// 从上到下：四档时间段 → 营业额和充值 → 实收、单数、客单、未结 → 五渠道光谱盘 → 实收脉搏（PulseChart，Canvas 2D）
// → 存酒到期唤醒条 → 营销业绩领奖台。
// 页面只读 state 上的字段（形状见 ../6.3-看板数据约定.md）：演示数据是母本的原数，真数据由 live.ts 填；缺着的字段给默认值。
// 6.2 看板上原来有、母本挪去别处的几样（支出、净结余、签单未回、风控、打烊战报）：0.6.1 起挪到"更多"页的老板经营账本，看板只留母本的四块。
import { computed } from 'vue'
import PulseChart from '../PulseChart.vue'
import { live } from '../live'
import { state as coreState, tmp as coreTmp, fmt, showToast, totalActiveUnpaid, switchTab } from '../core'
import { openMemberSheet } from '../logic/member63'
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
// 今日充值 ›：真数据下打开会员储值面板（查卡、建卡、充值）；演示数据照母本只出一句提示
const tapTopup = () => (live.on ? openMemberSheet() : showToast(`${label.value}会员充值 +${fmt(d.value.cardTopup || 0)}（预收现金流，计入卡池）`))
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

// 3. Expiring Bottle Wake-Up Strip (Grouped by Guest)
const wake = computed<any>(() => {
  const groups: any[] = groupExpiringLockerGuests()
  const pending = groups.filter((g) => !(state.lockerRemindedGuests || {})[g.tail] && g.minDays <= 7)
  if (!pending.length) return { none: true }
  const urgent = pending.filter((g) => !wakeExpired(g.minDays)).sort((a, b) => a.minDays - b.minDays)
  const first = urgent[0] || pending[0]
  const shortWine = String(first.bottles[0].wine || '').split(' ')[0]
  const dayStr = wakeExpired(first.minDays) ? `已过期` : live.on && first.minDays === 0 ? `今日到期` : `剩 ${first.minDays} 天`
  return { none: false, count: pending.length, sub: `${first.guest}《${shortWine}》${dayStr.replace(/ /g, '')}` }
})

// ---- 真数据下暂时留在看板底下的老入口（见文件开头的说明）----
</script>

<template>
  <!-- 0.6.4：照母本，整页是一个竖着排的弹性盒子（k63-board 自己会滚）：长屏脉搏卡伸展、底卡沉底，矮屏整页滚动 -->
    <view class="k63-board no-scrollbar" style="min-height:0;-webkit-overflow-scrolling:touch;">
      <!-- 1. Hero Revenue Dial -->
      <view class="k63-hero">
        <!-- 顶行跟右上角微信胶囊水平对齐：高度、右边让出的宽度、离状态栏多远都是 Shell.vue 量出来的（--cap-h、--cap-right、--cap-top） -->
        <view class="k63-top-row" style="margin-top:calc(var(--cap-top, 4px) - 4px)">
          <view class="k63-range-pills">
            <view v-for="r in V63_RANGES" :key="r.id" class="k63-range-pill" :class="state.bossRange === r.id ? 'k63-range-pill-on' : ''" :data-qa="'boss-range-' + r.id" @click="selectV63Range(r.id)">{{ r.l }}</view>
          </view>
        </view>

        <view class="k63-hero-main">
          <view class="k63-hero-btn" data-qa="boss-hero-gross" @click="openV63ReconModal()">
            <view class="k63-hero-kicker"><text>{{ label }}营业额</text><text class="text-[#63697B]">›</text></view>
            <!-- ¥ 和数字是两个并排的 text（不嵌套）：安卓上嵌套的 text 基线和渐变会错位（三星 S25 实测，Gemini 0.6.2） -->
            <view class="flex items-baseline"><text class="k63-hero-yen font-mono-num" style="opacity:1;color:rgba(232,236,244,0.8)">¥</text><text class="k63-hero-fig font-mono-num" id="v63HeroRev">{{ gross.toLocaleString('en-US') }}</text></view>
          </view>
          <view class="k63-topup-btn" data-qa="boss-hero-topup" @click="tapTopup()">
            <view class="k63-topup-kicker"><text>{{ label }}充值</text><text class="text-[#63697B]">›</text></view>
            <view class="k63-topup-val font-mono-num">+{{ fmt(d.cardTopup || 0) }}</view>
          </view>
        </view>

        <view class="k63-subline">
          <view class="k63-submeta font-mono-num" @click="openV63ReconModal()">
            <text>实收 <text class="text-[#F4F6FA] font-medium">{{ fmt(d.rev || 0) }}</text></text>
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

      <!-- 3. Unified Bottom Split Card: 左=存酒到期 | 右=营销业绩（0.6.4 母本） -->
      <view class="k63-board-foot">
        <view class="k63-bottom-split">
          <!-- 真数据下没开通存酒的店：左半边不出数，写一句 -->
          <view v-if="live.on && state.wakeHidden" class="k63-split-left k63-split-left-clear">
            <view class="k63-split-head"><text>存酒到期</text></view>
            <view class="k63-wake-sub">本店没开通存酒</view>
          </view>
          <view v-else-if="wake.none" class="k63-split-left k63-split-left-clear" data-qa="boss-wake-strip" @click="openLockerExpiringModal()">
            <view class="k63-split-head"><text>存酒到期</text><text class="text-[#63697B]">›</text></view>
            <view class="k63-wake-big"><text class="k63-wake-num font-mono-num" style="background:none;-webkit-text-fill-color:#D2D8E8;">0</text><text class="k63-wake-unit">位待唤醒</text></view>
            <view class="k63-wake-sub">本周临期已全部跟进</view>
            <view class="k63-wake-cta" style="color:#9298AA;">查看存酒 ›</view>
          </view>
          <view v-else class="k63-split-left" data-qa="boss-wake-strip" @click="openLockerExpiringModal()">
            <view class="k63-split-head">
              <view class="k63-split-title"><view class="k63-risk-dot" style="width:6px;height:6px;display:inline-block;"></view><text>存酒到期</text></view>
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
            <!-- 真数据下这一段还没有人开张：不摆演示用的名字，写一句话 -->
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
    </view>
</template>
