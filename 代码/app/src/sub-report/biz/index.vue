<script setup lang="ts">
import { computed, ref } from 'vue'
import { onLoad, onShow } from '@dcloudio/uni-app'
import { me } from '@/utils/session'
import { isMoneyMasked } from '@/utils/devicePrefs'
import {
  getBizReport,
  hasReportPerm,
  ensureReportReady,
  fmtFen,
  shiftYmd,
  monthStartYmd,
  bizTodayYmd,
  diffDaysYmd,
  type BizReportResp,
} from '../api/report'

const MODULE_IDS = ['rpt_biz']

type PresetId = 'today' | 'yesterday' | 'week7' | 'month' | 'custom'

const BIZ_PRESETS: { id: PresetId; label: string }[] = [
  { id: 'today', label: '今日' },
  { id: 'yesterday', label: '昨日' },
  { id: 'week7', label: '近7天' },
  { id: 'month', label: '本月' },
  { id: 'custom', label: '自定义' },
]

const loading = ref(false)
const errMsg = ref('')
const data = ref<BizReportResp | null>(null)
const preset = ref<PresetId>('today')
const todayStr = ref('')
const fromDate = ref('')
const toDate = ref('')
const customOpen = ref(false)

const accessDenied = computed(() => me.loaded && !hasReportPerm(MODULE_IDS))
const effectiveToday = computed(() => todayStr.value || (data.value && data.value.today) || bizTodayYmd())

let reqSeq = 0
let skipNextShow = false

let headPad = 14
let capRight = 0
// #ifdef MP-WEIXIN
try {
  const w: any = (uni as any).getWindowInfo ? (uni as any).getWindowInfo() : uni.getSystemInfoSync()
  const r: any = uni.getMenuButtonBoundingClientRect()
  if (r && r.top > 0) headPad = Math.max(14, Math.round(r.top))
  if (r && r.left > 0 && w && w.windowWidth > 0) capRight = Math.max(96, Math.round(w.windowWidth - r.left + 8))
} catch (_) { capRight = 104 }
// #endif

function goBack() {
  const pages = typeof getCurrentPages === 'function' ? getCurrentPages() : []
  if (pages.length > 1) {
    uni.navigateBack({ fail: () => uni.reLaunch({ url: '/pages/live62/index' }) })
    return
  }
  uni.reLaunch({ url: '/pages/live62/index' })
}

function money(fen: number | null | undefined, signed = false): string {
  if (isMoneyMasked.value) return '••••'
  return fmtFen(fen, signed)
}

function toast(title: string) {
  uni.showToast({ title, icon: 'none', duration: 2200 })
}

function alignPreset(t: string, f: string, to: string) {
  if (!t || !f || !to) return
  if (f === t && to === t) {
    preset.value = 'today'
    customOpen.value = false
  } else if (f === shiftYmd(t, -1) && to === f) {
    preset.value = 'yesterday'
    customOpen.value = false
  } else if (f === shiftYmd(t, -6) && to === t) {
    preset.value = 'week7'
    customOpen.value = false
  } else if (f === monthStartYmd(t) && to === t) {
    preset.value = 'month'
    customOpen.value = false
  } else {
    preset.value = 'custom'
    customOpen.value = true
  }
}

async function fetchReport(qFrom?: string, qTo?: string) {
  const seq = ++reqSeq
  loading.value = true
  errMsg.value = ''
  const ready = await ensureReportReady(MODULE_IDS)
  if (seq !== reqSeq) return
  if (ready === 'redirect' || ready === 'denied') {
    loading.value = false
    return
  }
  if (ready === 'error') {
    loading.value = false
    const msg = '账号权限同步失败，请点击重试'
    errMsg.value = msg
    if (data.value) toast(msg)
    return
  }
  try {
    const res = await getBizReport(qFrom || qTo ? { fromDate: qFrom, toDate: qTo } : undefined)
    if (seq !== reqSeq) return
    data.value = res
    if (res && res.today) todayStr.value = res.today
    if (res && res.fromDate) fromDate.value = res.fromDate
    if (res && res.toDate) toDate.value = res.toDate
    if (res && res.today && res.fromDate && res.toDate) {
      alignPreset(res.today, res.fromDate, res.toDate)
    }
  } catch (e: any) {
    if (seq !== reqSeq) return
    const msg = (e && (e.msg || e.message)) || '营业报表加载失败，请重试'
    errMsg.value = msg
    if (data.value) toast(msg)
  } finally {
    if (seq === reqSeq) loading.value = false
  }
}

function selectPreset(id: PresetId) {
  preset.value = id
  const t = effectiveToday.value
  if (id === 'custom') {
    customOpen.value = true
    return
  }
  customOpen.value = false
  if (id === 'today') {
    fetchReport()
  } else if (id === 'yesterday') {
    const y = t ? shiftYmd(t, -1) : ''
    fetchReport(y, y)
  } else if (id === 'week7') {
    const s = t ? shiftYmd(t, -6) : ''
    fetchReport(s, t)
  } else if (id === 'month') {
    const m = t ? monthStartYmd(t) : ''
    fetchReport(m, t)
  }
}

function onFromPick(e: any) {
  const v = String((e && e.detail && e.detail.value) || '').trim()
  if (!v) return
  const nextTo = !toDate.value || toDate.value < v ? v : toDate.value
  if (diffDaysYmd(v, nextTo) > 366) {
    toast('查询区间最长支持 366 天')
    return
  }
  preset.value = 'custom'
  customOpen.value = true
  fromDate.value = v
  toDate.value = nextTo
  fetchReport(fromDate.value, toDate.value)
}

function onToPick(e: any) {
  const v = String((e && e.detail && e.detail.value) || '').trim()
  if (!v) return
  const nextFrom = fromDate.value || v
  if (v < nextFrom) {
    toast('结束日期不能早于开始日期')
    return
  }
  if (diffDaysYmd(nextFrom, v) > 366) {
    toast('查询区间最长支持 366 天')
    return
  }
  preset.value = 'custom'
  customOpen.value = true
  fromDate.value = nextFrom
  toDate.value = v
  fetchReport(nextFrom, v)
}

const channelPctList = computed(() => {
  const d = data.value
  if (!d) return []
  const denom = Math.max(
    Math.abs(d.wxRev || 0)
      + Math.abs(d.aliRev || 0)
      + Math.abs(d.cashRev || 0)
      + Math.abs(d.meituanRev || 0)
      + Math.abs(d.douyinRev || 0)
      + Math.abs(d.grouponOtherRev || 0)
      + Math.abs(d.otherRev || 0),
    1,
  )
  const rows: { key: string; name: string; amount: number; pct: number; dotCls: string }[] = [
    { key: 'wx', name: '微信支付', amount: d.wxRev || 0, pct: Math.round((Math.max(0, d.wxRev || 0) / denom) * 100), dotCls: 'dot-wx' },
    { key: 'ali', name: '支付宝', amount: d.aliRev || 0, pct: Math.round((Math.max(0, d.aliRev || 0) / denom) * 100), dotCls: 'dot-ali' },
    { key: 'cash', name: '现金', amount: d.cashRev || 0, pct: Math.round((Math.max(0, d.cashRev || 0) / denom) * 100), dotCls: 'dot-cash' },
    { key: 'meituan', name: '美团券', amount: d.meituanRev || 0, pct: Math.round((Math.max(0, d.meituanRev || 0) / denom) * 100), dotCls: 'dot-mt' },
    { key: 'douyin', name: '抖音券', amount: d.douyinRev || 0, pct: Math.round((Math.max(0, d.douyinRev || 0) / denom) * 100), dotCls: 'dot-dy' },
  ]
  if ((d.grouponOtherRev || 0) !== 0) {
    rows.push({
      key: 'grp_other',
      name: '其他团购券',
      amount: d.grouponOtherRev || 0,
      pct: Math.round((Math.max(0, d.grouponOtherRev || 0) / denom) * 100),
      dotCls: 'dot-dy',
    })
  }
  if ((d.otherRev || 0) !== 0 || (d.customRevItems && d.customRevItems.length > 0)) {
    rows.push({
      key: 'other',
      name: '其他实收',
      amount: d.otherRev || 0,
      pct: Math.round((Math.max(0, d.otherRev || 0) / denom) * 100),
      dotCls: 'dot-other',
    })
  }
  return rows
})

const discountParts = computed(() => {
  const d = data.value
  if (!d) return []
  const arr: { label: string; amount: number }[] = []
  if (d.rateOff) arr.push({ label: '手动折扣', amount: d.rateOff })
  if (d.reduceOff) arr.push({ label: '减免/代金券', amount: d.reduceOff })
  if (d.promoOff) arr.push({ label: '活动优惠', amount: d.promoOff })
  if (d.memberPriceOff) arr.push({ label: '会员价', amount: d.memberPriceOff })
  if (d.wipeOff) arr.push({ label: '抹零', amount: d.wipeOff })
  if (d.grouponOff) arr.push({ label: '团购差价', amount: d.grouponOff })
  return arr
})

onLoad((opts: any) => {
  const qFrom = opts && opts.fromDate ? String(opts.fromDate).trim() : ''
  const qTo = opts && opts.toDate ? String(opts.toDate).trim() : ''
  if (qFrom) fromDate.value = qFrom
  if (qTo) toDate.value = qTo
  if (qFrom || qTo) {
    preset.value = 'custom'
    customOpen.value = true
  }
  skipNextShow = true
  fetchReport(qFrom || undefined, qTo || undefined)
})

onShow(() => {
  if (skipNextShow) {
    skipNextShow = false
    return
  }
  fetchReport(fromDate.value || undefined, toDate.value || undefined)
})
</script>

<template>
  <view class="rp-page" data-qa="report-biz-page">
    <!-- 顶部栏 -->
    <view class="rp-head" :style="'padding-top:' + headPad + 'px;padding-right:' + Math.max(16, capRight) + 'px;'">
      <view class="rp-head-l">
        <view class="rp-back" data-qa="biz-back" @click="goBack">‹</view>
        <view class="rp-title-wrap">
          <text class="rp-title">营业报表</text>
          <text class="rp-sub rp-mono">{{ (data && data.bizPeriodLabel) || '营业日统计' }} · {{ (data && data.orderCount) || 0 }} 单</text>
        </view>
      </view>
    </view>

    <!-- 营业日筛选栏 -->
    <view v-if="!accessDenied" class="rp-filter">
      <view class="rp-pills">
        <view
          v-for="p in BIZ_PRESETS"
          :key="p.id"
          class="rp-pill"
          :class="preset === p.id ? 'rp-pill-on' : ''"
          :data-qa="'biz-range-' + p.id"
          @click="selectPreset(p.id)"
        >{{ p.label }}</view>
      </view>
      <view v-if="customOpen" class="rp-date-row">
        <picker mode="date" :value="fromDate || effectiveToday" :end="effectiveToday" @change="onFromPick">
          <view class="rp-date-chip rp-mono" data-qa="biz-pick-from">{{ fromDate || '开始日期' }}</view>
        </picker>
        <text class="rp-date-sep">至</text>
        <picker mode="date" :value="toDate || effectiveToday" :start="fromDate || undefined" :end="effectiveToday" @change="onToPick">
          <view class="rp-date-chip rp-mono" data-qa="biz-pick-to">{{ toDate || '结束日期' }}</view>
        </picker>
      </view>
    </view>

    <scroll-view scroll-y enhanced :show-scrollbar="false" class="rp-scroll" style="height:0;min-height:0;">
      <view class="rp-body">
        <view v-if="accessDenied" class="rp-denied" data-qa="biz-denied">
          <text class="rp-denied-t">暂无营业报表查看权限</text>
          <text class="rp-denied-d">当前职位未开启经营数据查看权限，或当前设备处于公共收银锁屏态</text>
          <view class="rp-denied-btn" @click="goBack">返回上一页</view>
        </view>
        <view v-else-if="loading && !data" class="rp-state">正在核算营业报表…</view>
        <view v-else-if="errMsg && !data" class="rp-state rp-state-err" @click="fetchReport(fromDate || undefined, toDate || undefined)">
          <text>{{ errMsg }}</text>
          <text class="rp-retry">点击重试</text>
        </view>

        <template v-else-if="data">
          <view v-if="errMsg" class="rp-err-bar" data-qa="biz-err-banner" @click="fetchReport(fromDate || undefined, toDate || undefined)">
            <text>{{ errMsg }}（当前仍展示 {{ data.fromDate === data.toDate ? data.fromDate : data.fromDate + ' ~ ' + data.toDate }} 数据）· 点击重试</text>
          </view>
          <!-- 核心三指标 Hero 卡 -->
          <view class="rp-hero" data-qa="biz-hero-card">
            <view class="rp-hero-top">
              <view class="rp-hero-l">
                <text class="rp-kicker">营业额（折后）</text>
                <text class="rp-big rp-mono" data-qa="biz-turnover">{{ money(data.turnover) }}</text>
              </view>
              <view class="rp-hero-r">
                <text class="rp-kicker">结清 / 单均</text>
                <text class="rp-hero-meta rp-mono">{{ data.orderCount }} 单 · {{ money(data.avgOrderAmount) }}</text>
              </view>
            </view>
            <view class="rp-hero-grid">
              <view class="rp-hero-cell">
                <text class="rp-cell-k">营业实收（落袋）</text>
                <text class="rp-cell-v rp-mono" data-qa="biz-actual-rev">{{ money(data.actualRev) }}</text>
              </view>
              <view class="rp-hero-sep"></view>
              <view class="rp-hero-cell">
                <text class="rp-cell-k">收款总额（含充值）</text>
                <text class="rp-cell-v rp-mono rp-val-hi" data-qa="biz-total-received">{{ money(data.totalReceived) }}</text>
              </view>
            </view>
          </view>

          <!-- 账目恒等核对卡 -->
          <view class="rp-card" data-qa="biz-recon-card">
            <view class="rp-card-head">
              <text class="rp-card-t">营业额与实收对账</text>
              <text class="rp-card-sub">全整数分算 · 0 分尾差</text>
            </view>
            <view class="rp-ledger">
              <view class="rp-row">
                <view class="rp-row-l">
                  <text class="rp-row-k">营业额（折后）</text>
                  <text class="rp-row-d">各实收渠道 + 会员本金 + 会员赠送</text>
                </view>
                <text class="rp-row-v rp-mono">{{ money(data.turnover) }}</text>
              </view>
              <view class="rp-row">
                <view class="rp-row-l">
                  <text class="rp-row-k">− 会员本金扣卡</text>
                  <text class="rp-row-d">消耗储值卡本金（充值当日已计入进账）</text>
                </view>
                <text class="rp-row-v rp-mono rp-val-crimson" data-qa="biz-member-principal">{{ money(-data.memberPrincipalSpend, true) }}</text>
              </view>
              <view class="rp-row">
                <view class="rp-row-l">
                  <text class="rp-row-k">− 会员赠送扣卡</text>
                  <text class="rp-row-d">消耗储值卡赠金，无新进账</text>
                </view>
                <text class="rp-row-v rp-mono rp-val-crimson" data-qa="biz-member-gift">{{ money(-data.memberGiftSpend, true) }}</text>
              </view>
              <view class="rp-row rp-row-em">
                <view class="rp-row-l">
                  <text class="rp-row-k-em">= 营业实收（各渠道落袋）</text>
                  <text class="rp-row-d">所有开启「计入实收」渠道净额之和</text>
                </view>
                <text class="rp-row-v-em rp-mono">{{ money(data.actualRev) }}</text>
              </view>
              <view class="rp-row">
                <view class="rp-row-l">
                  <text class="rp-row-k">+ 会员充值（净本金）</text>
                  <text class="rp-row-d">已扣除撤回充值，不含赠金与迁店期初</text>
                  <view v-if="data.topupMethods && data.topupMethods.length" class="rp-inline-tags">
                    <text v-for="(tm, idx) in data.topupMethods" :key="idx" class="rp-mini-tag rp-mono">{{ tm.label }} {{ money(tm.amount) }}</text>
                  </view>
                </view>
                <text class="rp-row-v rp-mono" data-qa="biz-card-topup">{{ money(data.cardTopup, true) }}</text>
              </view>
              <view class="rp-row rp-row-em">
                <view class="rp-row-l">
                  <text class="rp-row-k-em">= 收款总额</text>
                  <text class="rp-row-d">营业实收 + 会员充值 = 营业额 + 充值 − 扣卡</text>
                </view>
                <text class="rp-row-v-big rp-mono">{{ money(data.totalReceived) }}</text>
              </view>
            </view>
          </view>

          <!-- 各支付方式实收明细 -->
          <view class="rp-card" data-qa="biz-channels-card">
            <view class="rp-card-head">
              <text class="rp-card-t">各支付方式实收</text>
              <text class="rp-card-sub rp-mono">合计 {{ money(data.actualRev) }}</text>
            </view>
            <view class="rp-ch-list">
              <view v-for="ch in channelPctList" :key="ch.key" class="rp-ch-row">
                <view class="rp-ch-l">
                  <view class="rp-dot" :class="ch.dotCls"></view>
                  <text class="rp-ch-name">{{ ch.name }}</text>
                  <text v-if="ch.amount < 0" class="rp-ch-neg">净退</text>
                  <text v-else class="rp-ch-pct rp-mono">{{ ch.pct }}%</text>
                </view>
                <text class="rp-ch-val rp-mono">{{ money(ch.amount) }}</text>
              </view>
            </view>

            <!-- 自定义计入实收明细 -->
            <view v-if="data.customRevItems && data.customRevItems.length" class="rp-sub-box" data-qa="biz-custom-rev-box">
              <text class="rp-sub-title">其他自定义实收明细</text>
              <view v-for="(it, idx) in data.customRevItems" :key="idx" class="rp-sub-row">
                <text class="rp-sub-k">{{ it.name }}</text>
                <text class="rp-sub-v rp-mono">{{ money(it.amount) }}</text>
              </view>
            </view>

            <!-- 非实收单列 -->
            <view v-if="data.nonRevAmount !== 0 || (data.nonRevItems && data.nonRevItems.length)" class="rp-sub-box rp-sub-box-muted" data-qa="biz-non-rev-box">
              <view class="rp-sub-head">
                <text class="rp-sub-title">非实收方式（单列不计实收）</text>
                <text class="rp-sub-v rp-mono">{{ money(data.nonRevAmount) }}</text>
              </view>
              <view v-for="(it, idx) in data.nonRevItems" :key="idx" class="rp-sub-row">
                <text class="rp-sub-k">{{ it.name }}</text>
                <text class="rp-sub-v rp-mono">{{ money(it.amount) }}</text>
              </view>
            </view>
          </view>

          <!-- 优惠让利与赠退 -->
          <view class="rp-card" data-qa="biz-discount-card">
            <view class="rp-card-head">
              <text class="rp-card-t">优惠让利与赠退</text>
              <text class="rp-card-sub">已在折后营业额中扣减</text>
            </view>
            <view class="rp-stat-grid">
              <view class="rp-stat-cell">
                <text class="rp-cell-k">优惠让利</text>
                <text class="rp-stat-v rp-mono" data-qa="biz-discount-amt">{{ money(data.discountAmount) }}</text>
              </view>
              <view class="rp-stat-cell">
                <text class="rp-cell-k">赠酒（{{ data.giftCount }} 份）</text>
                <text class="rp-stat-v rp-mono">{{ money(data.giftAmount) }}</text>
              </view>
              <view class="rp-stat-cell">
                <text class="rp-cell-k">退单（{{ data.voidCount }} 份）</text>
                <text class="rp-stat-v rp-mono">{{ money(data.voidAmount) }}</text>
              </view>
              <view class="rp-stat-cell">
                <text class="rp-cell-k">退款（{{ data.refundCount }} 笔）</text>
                <text class="rp-stat-v rp-mono">{{ money(data.refundAmount) }}</text>
              </view>
            </view>
            <view v-if="discountParts.length" class="rp-inline-tags rp-tags-pad">
              <text v-for="(dp, idx) in discountParts" :key="idx" class="rp-mini-tag rp-mono">{{ dp.label }} {{ money(dp.amount) }}</text>
            </view>
          </view>

          <!-- 实时未结与累计签单 -->
          <view class="rp-card" data-qa="biz-snapshot-card">
            <view class="rp-card-head">
              <text class="rp-card-t">实时在桌未结与挂账</text>
              <text class="rp-card-sub">门店实时快照 · 不随日期回溯</text>
            </view>
            <view class="rp-snap-grid">
              <view class="rp-snap-cell">
                <text class="rp-cell-k">当前在桌未结（{{ data.activeUnpaidCount }} 单）</text>
                <text class="rp-snap-v rp-mono" :class="data.activeUnpaidAmount > 0 ? 'rp-val-blue' : ''" data-qa="biz-active-unpaid">{{ money(data.activeUnpaidAmount) }}</text>
              </view>
              <view class="rp-snap-cell">
                <text class="rp-cell-k">累计签单未回（{{ data.unpaidCreditCount }} 笔）</text>
                <text class="rp-snap-v rp-mono" :class="data.unpaidCreditAmount > 0 ? 'rp-val-crimson' : ''" data-qa="biz-unpaid-credit">{{ money(data.unpaidCreditAmount) }}</text>
              </view>
            </view>
          </view>
        </template>
      </view>
    </scroll-view>
  </view>
</template>

<style scoped>
.rp-page {
  width: 100%;
  height: 100vh;
  background: #060609;
  color: #F4F6FA;
  display: flex;
  flex-direction: column;
  overflow: hidden;
  box-sizing: border-box;
}
.rp-mono {
  font-family: "Outfit", -apple-system, BlinkMacSystemFont, "PingFang SC", sans-serif;
  font-variant-numeric: tabular-nums;
}
.rp-head {
  padding: 14px 16px 10px;
  background: #0B0B10;
  border-bottom: 1px solid rgba(255, 255, 255, 0.07);
  flex-shrink: 0;
}
.rp-head-l {
  display: flex;
  align-items: center;
  gap: 10px;
}
.rp-back {
  width: 34px;
  height: 34px;
  border-radius: 50%;
  background: rgba(255, 255, 255, 0.07);
  border: 1px solid rgba(255, 255, 255, 0.1);
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 20px;
  color: #F4F6FA;
  flex-shrink: 0;
}
.rp-title-wrap {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.rp-title {
  font-size: 16px;
  font-weight: 600;
  color: #F4F6FA;
}
.rp-sub {
  font-size: 11px;
  color: #8E95A8;
}
.rp-filter {
  padding: 10px 14px;
  background: #0A0A0F;
  border-bottom: 1px solid rgba(255, 255, 255, 0.06);
  display: flex;
  flex-direction: column;
  gap: 8px;
  flex-shrink: 0;
}
.rp-pills {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.rp-pill {
  padding: 5px 12px;
  border-radius: 999px;
  font-size: 12px;
  color: #9DA4B8;
  background: rgba(255, 255, 255, 0.04);
  border: 1px solid rgba(255, 255, 255, 0.08);
}
.rp-pill-on {
  background: #E5E8F0;
  color: #0B0B10;
  border-color: #E5E8F0;
  font-weight: 600;
}
.rp-date-row {
  display: flex;
  align-items: center;
  gap: 8px;
}
.rp-date-chip {
  padding: 6px 12px;
  border-radius: 10px;
  background: #13131A;
  border: 1px solid rgba(255, 255, 255, 0.12);
  font-size: 12px;
  color: #E5E8F0;
}
.rp-date-sep {
  font-size: 11px;
  color: #6F768A;
}
.rp-scroll {
  flex: 1;
  width: 100%;
}
.rp-body {
  padding: 12px 14px 36px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.rp-state {
  padding: 48px 16px;
  text-align: center;
  font-size: 13px;
  color: #8E95A8;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.rp-state-err {
  color: #E06478;
}
.rp-retry {
  font-size: 12px;
  color: #CFD6E6;
}
.rp-hero {
  background: linear-gradient(155deg, #161621 0%, #0E0E14 100%);
  border: 1px solid rgba(255, 255, 255, 0.1);
  border-radius: 18px;
  padding: 16px;
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.rp-hero-top {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
}
.rp-hero-l {
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.rp-hero-r {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 4px;
}
.rp-kicker {
  font-size: 11px;
  color: #8E95A8;
}
.rp-big {
  font-size: 28px;
  font-weight: 700;
  color: #F4F6FA;
  line-height: 1.1;
}
.rp-hero-meta {
  font-size: 12px;
  color: #CFD6E6;
}
.rp-hero-grid {
  display: flex;
  align-items: center;
  padding-top: 12px;
  border-top: 1px solid rgba(255, 255, 255, 0.08);
}
.rp-hero-cell {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.rp-hero-sep {
  width: 1px;
  height: 30px;
  background: rgba(255, 255, 255, 0.08);
  margin: 0 12px;
}
.rp-cell-k {
  font-size: 11px;
  color: #8E95A8;
}
.rp-cell-v {
  font-size: 16px;
  font-weight: 600;
  color: #E5E8F0;
}
.rp-val-hi {
  color: #F4F6FA;
}
.rp-val-crimson {
  color: #E06478;
}
.rp-val-blue {
  color: #8AB8FF;
}
.rp-card {
  background: #0F0F14;
  border: 1px solid rgba(255, 255, 255, 0.08);
  border-radius: 16px;
  padding: 14px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.rp-card-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 8px;
}
.rp-card-t {
  font-size: 13.5px;
  font-weight: 600;
  color: #F4F6FA;
}
.rp-card-sub {
  font-size: 11px;
  color: #7D8498;
}
.rp-ledger {
  display: flex;
  flex-direction: column;
  border-radius: 12px;
  background: rgba(255, 255, 255, 0.02);
  border: 1px solid rgba(255, 255, 255, 0.06);
  overflow: hidden;
}
.rp-row {
  padding: 11px 12px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  border-bottom: 1px solid rgba(255, 255, 255, 0.05);
}
.rp-row:last-child {
  border-bottom: none;
}
.rp-row-em {
  background: rgba(255, 255, 255, 0.035);
}
.rp-row-l {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
  flex: 1;
}
.rp-row-k {
  font-size: 12.5px;
  color: #D2D8E8;
}
.rp-row-k-em {
  font-size: 13px;
  font-weight: 600;
  color: #F4F6FA;
}
.rp-row-d {
  font-size: 10.5px;
  color: #6F768A;
}
.rp-row-v {
  font-size: 13.5px;
  font-weight: 500;
  color: #E5E8F0;
  flex-shrink: 0;
}
.rp-row-v-em {
  font-size: 14.5px;
  font-weight: 600;
  color: #F4F6FA;
  flex-shrink: 0;
}
.rp-row-v-big {
  font-size: 16px;
  font-weight: 700;
  color: #F4F6FA;
  flex-shrink: 0;
}
.rp-inline-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 4px;
}
.rp-tags-pad {
  padding-top: 4px;
}
.rp-mini-tag {
  padding: 2px 7px;
  border-radius: 6px;
  background: rgba(255, 255, 255, 0.05);
  border: 1px solid rgba(255, 255, 255, 0.07);
  font-size: 10.5px;
  color: #B4BCCF;
}
.rp-ch-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.rp-ch-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 8px 10px;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.025);
  border: 1px solid rgba(255, 255, 255, 0.05);
}
.rp-ch-l {
  display: flex;
  align-items: center;
  gap: 8px;
}
.rp-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
}
.dot-wx { background: #FF4D6D; }
.dot-ali { background: #5C9BFF; }
.dot-cash { background: #CFD6E6; }
.dot-mt { background: #9C7BFF; }
.dot-dy { background: #E06478; }
.dot-other { background: #7D8498; }
.rp-ch-name {
  font-size: 12.5px;
  color: #E5E8F0;
}
.rp-ch-pct {
  font-size: 11px;
  color: #7D8498;
}
.rp-ch-val {
  font-size: 13.5px;
  font-weight: 600;
  color: #F4F6FA;
}
.rp-sub-box {
  padding: 10px 12px;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.03);
  border: 1px solid rgba(255, 255, 255, 0.07);
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.rp-sub-box-muted {
  background: rgba(196, 37, 61, 0.06);
  border-color: rgba(196, 37, 61, 0.2);
}
.rp-sub-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.rp-sub-title {
  font-size: 11.5px;
  color: #B4BCCF;
  font-weight: 500;
}
.rp-sub-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 12px;
}
.rp-sub-k {
  color: #9DA4B8;
}
.rp-sub-v {
  color: #E5E8F0;
  font-weight: 500;
}
.rp-stat-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}
.rp-stat-cell {
  padding: 10px 11px;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.025);
  border: 1px solid rgba(255, 255, 255, 0.05);
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.rp-stat-v {
  font-size: 14px;
  font-weight: 600;
  color: #E5E8F0;
}
.rp-snap-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}
.rp-snap-cell {
  padding: 12px;
  border-radius: 12px;
  background: rgba(255, 255, 255, 0.03);
  border: 1px solid rgba(255, 255, 255, 0.07);
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.rp-snap-v {
  font-size: 16px;
  font-weight: 700;
  color: #E5E8F0;
}
.rp-denied {
  padding: 72px 24px;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 10px;
  text-align: center;
}
.rp-denied-t {
  font-size: 15px;
  font-weight: 600;
  color: #F4F6FA;
}
.rp-denied-d {
  font-size: 12px;
  color: #8E95A8;
  line-height: 1.5;
}
.rp-denied-btn {
  margin-top: 8px;
  padding: 8px 20px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.08);
  border: 1px solid rgba(255, 255, 255, 0.14);
  font-size: 12.5px;
  color: #E5E8F0;
}
.rp-err-bar {
  padding: 9px 12px;
  border-radius: 10px;
  background: rgba(196, 37, 61, 0.16);
  border: 1px solid rgba(196, 37, 61, 0.36);
  font-size: 11.5px;
  color: #F08093;
  line-height: 1.45;
}
.rp-ch-neg {
  padding: 1px 5px;
  border-radius: 4px;
  background: rgba(196, 37, 61, 0.2);
  color: #E06478;
  font-size: 10px;
}
</style>
