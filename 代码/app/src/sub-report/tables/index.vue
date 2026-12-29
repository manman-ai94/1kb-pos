<script setup lang="ts">
import { computed, ref } from 'vue'
import { onLoad, onShow } from '@dcloudio/uni-app'
import { me } from '@/utils/session'
import { isMoneyMasked } from '@/utils/devicePrefs'
import {
  getTableStatusReport,
  hasReportPerm,
  ensureReportReady,
  fmtFen,
  shiftYmd,
  bizTodayYmd,
  fmtTimeHm,
  type TableStatusReportResp,
  type TableStatusSummary,
  type TableStatusAreaRow,
  type TableStatusRow,
  type TableStatusOrderRow,
} from '../api/report'

const MODULE_IDS = ['rpt_table']

type SettleFilterId = 'all' | 'settled' | 'unsettled'

const SETTLE_FILTERS: { id: SettleFilterId; label: string }[] = [
  { id: 'all', label: '全部' },
  { id: 'settled', label: '已结' },
  { id: 'unsettled', label: '未结' },
]

function settleFilterCount(id: SettleFilterId): number {
  if (id === 'settled') return settledCount.value
  if (id === 'unsettled') return unsettledCount.value
  return areaFilteredTables.value.length
}

const loading = ref(false)
const errMsg = ref('')
const data = ref<TableStatusReportResp | null>(null)
const todayStr = ref('')
const curDate = ref('')
const activeAreaId = ref<number | null>(null) // null = 全部区域；0 = 未分配区域的「其他」
const settleFilter = ref<SettleFilterId>('all')
const activeTable = ref<TableStatusRow | null>(null)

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

function money(fen: number | null | undefined): string {
  if (isMoneyMasked.value) return '••••'
  return fmtFen(fen)
}

function toast(title: string) {
  uni.showToast({ title, icon: 'none', duration: 2200 })
}

async function fetchReport(date?: string) {
  const seq = ++reqSeq
  loading.value = true
  errMsg.value = ''
  const ready = await ensureReportReady(MODULE_IDS)
  if (seq !== reqSeq) return
  if (ready === 'redirect') {
    loading.value = false
    return
  }
  if (ready === 'denied') {
    loading.value = false
    data.value = null
    activeTable.value = null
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
    const res = await getTableStatusReport(date ? { date } : undefined)
    if (seq !== reqSeq) return
    data.value = res
    if (res && res.today) todayStr.value = res.today
    if (res && res.date) curDate.value = res.date
    if (activeAreaId.value !== null) {
      const exists = (res.areas || []).some((a) => Number(a.id) === activeAreaId.value)
      if (!exists) activeAreaId.value = null
    }
    if (activeTable.value) {
      const fresh = (res.tables || []).find((t) => t.tableNo === activeTable.value!.tableNo)
      activeTable.value = fresh || null
    }
  } catch (e: any) {
    if (seq !== reqSeq) return
    const msg = (e && (e.msg || e.message)) || '桌台状况报表加载失败，请重试'
    errMsg.value = msg
    if (data.value) toast(msg)
  } finally {
    if (seq === reqSeq) loading.value = false
  }
}

const isToday = computed(() => !!curDate.value && !!effectiveToday.value && curDate.value === effectiveToday.value)

function goToday() {
  fetchReport()
}

function goYesterday() {
  const t = effectiveToday.value
  if (!t) return
  fetchReport(shiftYmd(t, -1))
}

function stepDay(delta: number) {
  const base = curDate.value || effectiveToday.value
  if (!base) return
  const next = shiftYmd(base, delta)
  if (!next) return
  if (effectiveToday.value && next > effectiveToday.value) return
  fetchReport(next)
}

function onDatePick(e: any) {
  const v = String((e && e.detail && e.detail.value) || '').trim()
  if (!v) return
  fetchReport(v)
}

const areas = computed<TableStatusAreaRow[]>(() => (data.value && data.value.areas) || [])

const activeSummary = computed<TableStatusSummary>(() => {
  const empty: TableStatusSummary = {
    totalConsumeAmount: 0,
    paidAmount: 0,
    pendingPayAmount: 0,
    postpayAmount: 0,
    prepayPendingAmount: 0,
    creditAmount: 0,
    refundedAmount: 0,
    totalTables: 0,
    openedTables: 0,
    openRateBp: 0,
    openRateText: '0%',
    turnoverCount: 0,
    turnoverRateBp: 0,
    turnoverRateText: '0%',
  }
  if (!data.value) return empty
  if (activeAreaId.value !== null) {
    const found = areas.value.find((a) => Number(a.id) === activeAreaId.value)
    if (found && found.summary) return found.summary
  }
  return data.value.summary || empty
})

const areaFilteredTables = computed<TableStatusRow[]>(() => {
  const list = (data.value && data.value.tables) || []
  if (activeAreaId.value === null) return list
  return list.filter((t) => Number(t.areaId) === activeAreaId.value)
})

const settledCount = computed(() => areaFilteredTables.value.filter((t) => !!t.settled).length)
const unsettledCount = computed(() => areaFilteredTables.value.filter((t) => !t.settled).length)

const filteredTables = computed<TableStatusRow[]>(() => {
  const list = areaFilteredTables.value
  if (settleFilter.value === 'settled') return list.filter((t) => !!t.settled)
  if (settleFilter.value === 'unsettled') return list.filter((t) => !t.settled)
  return list
})

function tableStaffText(tr: TableStatusRow): string {
  if (tr.staffNames && tr.staffNames.length) return tr.staffNames.join('、')
  return '自来客'
}

function tableSettleBadge(tr: TableStatusRow): string {
  if (tr.settled) return '已结'
  if (!tr.hasOpenOrder && tr.pendingPayAmount <= 0 && tr.creditAmount > 0) return '签单未回'
  return '未结'
}

function ordWaiterText(ord: TableStatusOrderRow): string {
  if (ord.waiterNames && ord.waiterNames.length) return ord.waiterNames.join('、')
  return '—'
}

function ordPaidSegments(ord: TableStatusOrderRow): string[] {
  const segs: string[] = []
  if (ord.paidBreakdown && ord.paidBreakdown.length) {
    for (const pb of ord.paidBreakdown) {
      if (pb.amount > 0) segs.push(`${pb.label} ${money(pb.amount)}`)
    }
  } else if (ord.paidAmount > 0) {
    segs.push(`已付 ${money(ord.paidAmount)}`)
  }
  if (ord.creditAmount > 0) segs.push(`签单 ${money(ord.creditAmount)}`)
  if (ord.pendingPayAmount > 0) segs.push(`待付 ${money(ord.pendingPayAmount)}`)
  if (ord.refundedAmount > 0) segs.push(`退 ${money(ord.refundedAmount)}`)
  if (!segs.length) segs.push(`已付 ${money(0)}`)
  return segs
}

onLoad((opts: any) => {
  const qDate = opts && opts.date ? String(opts.date).trim() : ''
  if (qDate) curDate.value = qDate
  skipNextShow = true
  fetchReport(qDate || undefined)
})

onShow(() => {
  if (skipNextShow) {
    skipNextShow = false
    return
  }
  fetchReport(curDate.value || undefined)
})
</script>

<template>
  <view class="ts-page" data-qa="report-tables-page">
    <!-- 顶部栏 -->
    <view class="ts-head" :style="'padding-top:' + headPad + 'px;padding-right:' + Math.max(16, capRight) + 'px;'">
      <view class="ts-head-l">
        <view class="ts-back" data-qa="tables-back" @click="goBack">‹</view>
        <view class="ts-title-wrap">
          <text class="ts-title">桌台状况</text>
          <text class="ts-sub ts-mono">{{ (data && data.bizPeriodLabel) || '单日营业日统计' }}</text>
        </view>
      </view>
    </view>

    <!-- 单日营业日选择栏 -->
    <view v-if="!accessDenied" class="ts-date-bar">
      <view class="ts-day-nav">
        <view class="ts-step" data-qa="tables-prev-day" @click="stepDay(-1)">‹</view>
        <picker mode="date" :value="curDate || effectiveToday" :end="effectiveToday" @change="onDatePick">
          <view class="ts-date-pill ts-mono" data-qa="tables-pick-date">
            <text>{{ curDate || '今日' }}</text>
            <text v-if="isToday" class="ts-today-tag">今日</text>
          </view>
        </picker>
        <view class="ts-step" :class="isToday ? 'ts-step-off' : ''" data-qa="tables-next-day" @click="stepDay(1)">›</view>
      </view>
      <view class="ts-quick">
        <view class="ts-qbtn" :class="isToday ? 'ts-qbtn-on' : ''" data-qa="tables-btn-today" @click="goToday">今日</view>
        <view class="ts-qbtn" :class="!isToday && effectiveToday && curDate === shiftYmd(effectiveToday, -1) ? 'ts-qbtn-on' : ''" data-qa="tables-btn-yesterday" @click="goYesterday">昨日</view>
      </view>
    </view>

    <scroll-view scroll-y enhanced :show-scrollbar="false" class="ts-scroll" style="height:0;min-height:0;">
      <view class="ts-body">
        <view v-if="accessDenied" class="ts-denied" data-qa="tables-denied">
          <text class="ts-denied-t">暂无桌台状况报表查看权限</text>
          <text class="ts-denied-d">当前职位未开启经营数据查看权限，或当前设备处于公共收银锁屏态</text>
          <view class="ts-denied-btn" @click="goBack">返回上一页</view>
        </view>
        <view v-else-if="loading && !data" class="ts-state">正在核算桌台状况…</view>
        <view v-else-if="errMsg && !data" class="ts-state ts-state-err" @click="fetchReport(curDate || undefined)">
          <text>{{ errMsg }}</text>
          <text class="ts-retry">点击重试</text>
        </view>

        <template v-else-if="data">
          <view v-if="errMsg" class="ts-err-bar" data-qa="tables-err-banner" @click="fetchReport(curDate || undefined)">
            <text>{{ errMsg }}（当前仍展示 {{ data.date }} 数据）· 点击重试</text>
          </view>
          <!-- 顶部 9 宫格总览（#7e：去顶部解释小字并压小卡片高度） -->
          <view class="ts-card" data-qa="tables-kpi-card">
            <view class="ts-kpi-grid ts-mono">
              <view class="ts-kpi" data-qa="tables-kpi-consume">
                <text class="ts-kpi-k">桌台消费总金额</text>
                <text class="ts-kpi-v ts-kpi-hi">{{ money(activeSummary.totalConsumeAmount) }}</text>
              </view>
              <view class="ts-kpi" data-qa="tables-kpi-paid">
                <text class="ts-kpi-k">已付款金额</text>
                <text class="ts-kpi-v">{{ money(activeSummary.paidAmount) }}</text>
              </view>
              <view class="ts-kpi" data-qa="tables-kpi-pending">
                <text class="ts-kpi-k">待付款金额</text>
                <text class="ts-kpi-v" :class="activeSummary.pendingPayAmount > 0 ? 'ts-val-red' : ''">{{ money(activeSummary.pendingPayAmount) }}</text>
              </view>
              <view class="ts-kpi" data-qa="tables-kpi-postpay">
                <text class="ts-kpi-k">后结（未付）</text>
                <text class="ts-kpi-v" :class="activeSummary.postpayAmount > 0 ? 'ts-val-blue' : ''">{{ money(activeSummary.postpayAmount) }}</text>
              </view>
              <view class="ts-kpi" data-qa="tables-kpi-total">
                <text class="ts-kpi-k">总桌数</text>
                <text class="ts-kpi-v">{{ activeSummary.totalTables }}</text>
              </view>
              <view class="ts-kpi" data-qa="tables-kpi-opened">
                <text class="ts-kpi-k">开台数</text>
                <text class="ts-kpi-v">{{ activeSummary.openedTables }}</text>
              </view>
              <view class="ts-kpi" data-qa="tables-kpi-open-rate">
                <text class="ts-kpi-k">开台率</text>
                <text class="ts-kpi-v ts-kpi-hi">{{ activeSummary.openRateText }}</text>
              </view>
              <view class="ts-kpi" data-qa="tables-kpi-turnover">
                <text class="ts-kpi-k">翻台数</text>
                <text class="ts-kpi-v">{{ activeSummary.turnoverCount }}</text>
              </view>
              <view class="ts-kpi" data-qa="tables-kpi-turnover-rate">
                <text class="ts-kpi-k">翻台率</text>
                <text class="ts-kpi-v ts-kpi-hi">{{ activeSummary.turnoverRateText }}</text>
              </view>
            </view>
          </view>

          <!-- 区域筛选胶囊 -->
          <view v-if="areas.length" class="ts-areas">
            <view
              class="ts-area-pill"
              :class="activeAreaId === null ? 'ts-area-on' : ''"
              data-qa="tables-area-all"
              @click="activeAreaId = null"
            >全部 ({{ data.summary.openedTables }}/{{ data.summary.totalTables }})</view>
            <view
              v-for="a in areas"
              :key="a.id"
              class="ts-area-pill"
              :class="activeAreaId === Number(a.id) ? 'ts-area-on' : ''"
              :data-qa="'tables-area-' + a.id"
              @click="activeAreaId = Number(a.id)"
            >{{ a.name }} ({{ a.summary.openedTables }}/{{ a.summary.totalTables }})</view>
          </view>

          <!-- #7d：区域下方「全部 / 已结 / 未结」筛选 -->
          <view class="ts-settle-bar ts-mono" data-qa="tables-settle-filter">
            <view
              v-for="sf in SETTLE_FILTERS"
              :key="sf.id"
              class="ts-settle-pill"
              :class="settleFilter === sf.id ? 'ts-settle-on' : ''"
              :data-qa="'tables-filter-' + sf.id"
              @click="settleFilter = sf.id"
            >{{ sf.label }} ({{ settleFilterCount(sf.id) }})</view>
          </view>

          <!-- 桌台消费排行 -->
          <view class="ts-sec-head">
            <text class="ts-sec-t">桌台消费排行</text>
            <text class="ts-sec-s ts-mono">共 {{ filteredTables.length }} 桌 · 点桌台看订单明细</text>
          </view>

          <view v-if="!filteredTables.length" class="ts-empty" data-qa="tables-empty">当日该筛选条件下暂无桌台消费记录</view>

          <view v-else class="ts-list">
            <view
              v-for="(tr, idx) in filteredTables"
              :key="tr.tableNo + '-' + tr.tableId"
              class="ts-row"
              :data-qa="'tables-row-' + idx"
              @click="activeTable = tr"
            >
              <view class="ts-row-l">
                <text class="ts-rank ts-mono" :class="idx === 0 ? 'ts-rank-1' : idx < 3 ? 'ts-rank-top' : ''">{{ idx + 1 }}</text>
                <view class="ts-row-info">
                  <view class="ts-row-top">
                    <text class="ts-tno ts-mono">{{ tr.tableNo }} 桌</text>
                    <text class="ts-tag">{{ tr.areaName }}</text>
                    <text class="ts-tag" :class="tr.settled ? 'ts-tag-settled' : 'ts-tag-unsettled'" :data-qa="'tables-settled-' + tr.tableNo">{{ tableSettleBadge(tr) }}</text>
                    <text v-if="tr.turnoverCount > 0" class="ts-tag ts-tag-turn ts-mono">翻台 ×{{ tr.turnoverCount }}</text>
                    <text v-if="tr.subOrderCount > 0" class="ts-tag ts-tag-sub">含搭台</text>
                    <text v-if="tr.mainSittingCount === 0 && tr.prepayPendingAmount > 0" class="ts-tag ts-tag-prep">先付待付</text>
                  </view>
                  <text class="ts-row-meta">营销：{{ tableStaffText(tr) }} · 共 {{ tr.orderCount }} 单</text>
                </view>
              </view>
              <view class="ts-row-r ts-mono">
                <text class="ts-row-amt">{{ money(tr.totalConsumeAmount) }}</text>
                <text v-if="tr.postpayAmount > 0" class="ts-row-flag ts-val-blue">后结 {{ money(tr.postpayAmount) }}</text>
                <text v-else-if="tr.pendingPayAmount > 0" class="ts-row-flag ts-val-red">待付 {{ money(tr.pendingPayAmount) }}</text>
                <text v-else-if="tr.creditAmount > 0 && tr.paidAmount > 0" class="ts-row-flag ts-val-red">已付 {{ money(tr.paidAmount) }} · 签单 {{ money(tr.creditAmount) }}</text>
                <text v-else-if="tr.creditAmount > 0" class="ts-row-flag ts-val-red">签单 {{ money(tr.creditAmount) }}</text>
                <text v-else class="ts-row-flag">已付 {{ money(tr.paidAmount) }}</text>
                <text v-if="tr.refundedAmount > 0" class="ts-row-subflag">已退 {{ money(tr.refundedAmount) }}</text>
              </view>
            </view>
          </view>
        </template>
      </view>
    </scroll-view>

    <!-- 桌台订单明细下钻弹层（全暗黑自绘；#7a 分渠道已付 + #7b 负责→营销、已结清位→点单人） -->
    <view v-if="!accessDenied && activeTable" class="ts-mask">
      <view class="ts-backdrop" @click="activeTable = null" @touchmove.stop.prevent></view>
      <view class="ts-sheet" data-qa="tables-orders-modal">
        <view class="ts-sheet-head">
          <view class="ts-sheet-back" data-qa="tables-orders-close" @click="activeTable = null">‹</view>
          <view class="ts-sheet-title-wrap">
            <text class="ts-sheet-title ts-mono">{{ activeTable.tableNo }} 桌 · 消费订单明细</text>
            <text class="ts-sheet-sub ts-mono">{{ activeTable.areaName }} · 营销：{{ tableStaffText(activeTable) }} · 消费 {{ money(activeTable.totalConsumeAmount) }}</text>
          </view>
        </view>
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="ts-sheet-scroll" style="height:0;min-height:0;">
          <view class="ts-sheet-list">
            <view v-if="!activeTable.orders.length" class="ts-empty">暂无订单明细</view>
            <view v-for="ord in activeTable.orders" :key="ord.orderId" class="ts-ord" :data-qa="'tables-ord-' + ord.orderId">
              <view class="ts-ord-head ts-mono">
                <view class="ts-ord-head-l">
                  <text class="ts-ord-no">单号 {{ ord.orderNo }}</text>
                  <text v-if="ord.subNo > 0" class="ts-tag ts-tag-sub">搭台 #{{ ord.subNo }}</text>
                  <text class="ts-ord-st ts-st-ok" :data-qa="'tables-ord-waiter-' + ord.orderId">点单：{{ ordWaiterText(ord) }}</text>
                </view>
                <text class="ts-ord-time">{{ fmtTimeHm(ord.openedAt) }}{{ ord.closedAt ? ' – ' + fmtTimeHm(ord.closedAt) : '' }}</text>
              </view>
              <view class="ts-ord-meta-row">
                <text class="ts-ord-meta">营销：{{ ord.staffName || '自来客' }}</text>
                <text v-if="ord.status !== 1 || ord.creditAmount > 0" class="ts-ord-st ts-st-warn">{{ ord.statusText }}</text>
              </view>
              <view v-if="ord.items && ord.items.length" class="ts-ord-items">
                <view v-for="(it, ii) in ord.items" :key="ii" class="ts-ord-item" :class="it.voided ? 'ts-item-void' : ''">
                  <view class="ts-ord-item-l">
                    <text class="ts-item-name" :class="it.voided ? 'ts-strike' : ''">{{ it.name }} ×{{ it.quantity }}</text>
                    <text v-if="it.combo" class="ts-mini-b ts-mini-combo">套</text>
                    <text v-if="it.voided" class="ts-mini-b ts-mini-void">退</text>
                    <text v-else-if="it.gifted" class="ts-mini-b ts-mini-gift">赠</text>
                    <text v-if="it.prepayPending" class="ts-mini-b ts-mini-prep">待付</text>
                  </view>
                  <text class="ts-item-amt ts-mono" :class="it.voided ? 'ts-strike' : ''">{{ it.gifted ? '¥0' : money(it.amount) }}</text>
                </view>
              </view>
              <view class="ts-ord-foot ts-mono">
                <view class="ts-ord-f-l ts-ord-paid-wrap" :data-qa="'tables-ord-paid-' + ord.orderId">
                  <text v-for="(seg, si) in ordPaidSegments(ord)" :key="si" class="ts-ord-paid-seg">{{ seg }}</text>
                </view>
                <text class="ts-ord-f-r">消费 {{ money(ord.consumeAmount) }}</text>
              </view>
            </view>
          </view>
        </scroll-view>
      </view>
    </view>
  </view>
</template>

<style scoped>
.ts-page {
  width: 100%;
  height: 100vh;
  background: #060609;
  color: #F4F6FA;
  display: flex;
  flex-direction: column;
  overflow: hidden;
  box-sizing: border-box;
}
.ts-mono {
  font-family: "Outfit", -apple-system, BlinkMacSystemFont, "PingFang SC", sans-serif;
  font-variant-numeric: tabular-nums;
}
.ts-head {
  padding: 14px 16px 10px;
  background: #0B0B10;
  border-bottom: 1px solid rgba(255, 255, 255, 0.07);
  flex-shrink: 0;
}
.ts-head-l {
  display: flex;
  align-items: center;
  gap: 10px;
}
.ts-back {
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
.ts-title-wrap {
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.ts-title {
  font-size: 16px;
  font-weight: 600;
  color: #F4F6FA;
}
.ts-sub {
  font-size: 11px;
  color: #8E95A8;
}
.ts-date-bar {
  padding: 9px 14px;
  background: #0A0A0F;
  border-bottom: 1px solid rgba(255, 255, 255, 0.06);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  flex-shrink: 0;
}
.ts-day-nav {
  display: flex;
  align-items: center;
  gap: 6px;
}
.ts-step {
  width: 28px;
  height: 28px;
  border-radius: 50%;
  background: rgba(255, 255, 255, 0.06);
  border: 1px solid rgba(255, 255, 255, 0.09);
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 16px;
  color: #E5E8F0;
}
.ts-step-off {
  opacity: 0.3;
}
.ts-date-pill {
  padding: 5px 11px;
  border-radius: 10px;
  background: #13131A;
  border: 1px solid rgba(255, 255, 255, 0.11);
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12.5px;
  color: #F4F6FA;
}
.ts-today-tag {
  padding: 1px 5px;
  border-radius: 5px;
  background: rgba(196, 37, 61, 0.22);
  color: #E06478;
  font-size: 10px;
}
.ts-quick {
  display: flex;
  align-items: center;
  gap: 6px;
}
.ts-qbtn {
  padding: 5px 10px;
  border-radius: 999px;
  font-size: 11.5px;
  color: #9DA4B8;
  background: rgba(255, 255, 255, 0.04);
  border: 1px solid rgba(255, 255, 255, 0.08);
}
.ts-qbtn-on {
  background: #E5E8F0;
  color: #0B0B10;
  border-color: #E5E8F0;
  font-weight: 600;
}
.ts-scroll {
  flex: 1;
  width: 100%;
}
.ts-body {
  padding: 12px 14px 36px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.ts-state {
  padding: 48px 16px;
  text-align: center;
  font-size: 13px;
  color: #8E95A8;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.ts-state-err {
  color: #E06478;
}
.ts-retry {
  font-size: 12px;
  color: #CFD6E6;
}
.ts-card {
  background: linear-gradient(160deg, #14141E 0%, #0E0E14 100%);
  border: 1px solid rgba(255, 255, 255, 0.09);
  border-radius: 13px;
  padding: 8px 9px;
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.ts-kpi-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 5px;
}
.ts-kpi {
  padding: 6px 6px;
  border-radius: 9px;
  background: rgba(255, 255, 255, 0.03);
  border: 1px solid rgba(255, 255, 255, 0.06);
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.ts-kpi-k {
  font-size: 9.5px;
  color: #8E95A8;
  line-height: 1.2;
}
.ts-kpi-v {
  font-size: 13px;
  font-weight: 600;
  color: #CFD6E6;
}
.ts-kpi-hi {
  color: #F4F6FA;
  font-weight: 700;
}
.ts-val-red {
  color: #E06478;
}
.ts-val-blue {
  color: #8AB8FF;
}
.ts-settle-bar {
  display: flex;
  align-items: center;
  gap: 6px;
}
.ts-settle-pill {
  padding: 5px 11px;
  border-radius: 999px;
  font-size: 11px;
  color: #9DA4B8;
  background: rgba(255, 255, 255, 0.04);
  border: 1px solid rgba(255, 255, 255, 0.08);
}
.ts-settle-on {
  background: #C4253D;
  border-color: #C4253D;
  color: #FFFFFF;
  font-weight: 600;
}
.ts-tag-settled {
  background: rgba(207, 214, 230, 0.14);
  color: #E5E8F0;
}
.ts-tag-unsettled {
  background: rgba(196, 37, 61, 0.2);
  color: #F08093;
}
.ts-ord-meta-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.ts-ord-paid-wrap {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  min-width: 0;
  flex: 1;
}
.ts-ord-paid-seg {
  font-size: 11px;
  color: #B4BCCF;
}
.ts-areas {
  display: flex;
  align-items: center;
  gap: 6px;
  overflow-x: auto;
  padding-bottom: 2px;
}
.ts-area-pill {
  padding: 6px 11px;
  border-radius: 999px;
  font-size: 11.5px;
  color: #9DA4B8;
  background: rgba(255, 255, 255, 0.04);
  border: 1px solid rgba(255, 255, 255, 0.08);
  white-space: nowrap;
  flex-shrink: 0;
}
.ts-area-on {
  background: #E5E8F0;
  color: #0B0B10;
  border-color: #E5E8F0;
  font-weight: 600;
}
.ts-sec-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
}
.ts-sec-t {
  font-size: 13.5px;
  font-weight: 600;
  color: #F4F6FA;
}
.ts-sec-s {
  font-size: 11px;
  color: #7D8498;
}
.ts-empty {
  padding: 36px 12px;
  text-align: center;
  font-size: 12.5px;
  color: #7D8498;
}
.ts-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.ts-row {
  padding: 12px;
  border-radius: 14px;
  background: #0F0F14;
  border: 1px solid rgba(255, 255, 255, 0.08);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}
.ts-row-l {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
  flex: 1;
}
.ts-rank {
  min-width: 22px;
  height: 22px;
  padding: 0 5px;
  border-radius: 7px;
  background: rgba(255, 255, 255, 0.06);
  color: #8E95A8;
  font-size: 11px;
  font-weight: 600;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}
.ts-rank-1 {
  background: #E6EAF2;
  color: #101018;
}
.ts-rank-top {
  background: rgba(229, 232, 240, 0.16);
  color: #E5E8F0;
}
.ts-row-info {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}
.ts-row-top {
  display: flex;
  align-items: center;
  gap: 5px;
  flex-wrap: wrap;
}
.ts-tno {
  font-size: 13.5px;
  font-weight: 600;
  color: #F4F6FA;
}
.ts-tag {
  padding: 1px 6px;
  border-radius: 5px;
  background: rgba(255, 255, 255, 0.07);
  font-size: 10px;
  color: #A6AEBF;
}
.ts-tag-turn {
  background: rgba(196, 37, 61, 0.18);
  color: #E06478;
}
.ts-tag-sub {
  background: rgba(92, 155, 255, 0.16);
  color: #8AB8FF;
}
.ts-row-meta {
  font-size: 11px;
  color: #7D8498;
}
.ts-row-r {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 3px;
  flex-shrink: 0;
}
.ts-row-amt {
  font-size: 15px;
  font-weight: 700;
  color: #F4F6FA;
}
.ts-row-flag {
  font-size: 10.5px;
  color: #8E95A8;
}
.ts-mask {
  position: fixed;
  inset: 0;
  z-index: 90;
  display: flex;
  flex-direction: column;
  justify-content: flex-end;
}
.ts-backdrop {
  position: absolute;
  inset: 0;
  background: rgba(0, 0, 0, 0.78);
}
.ts-sheet {
  position: relative;
  z-index: 1;
  height: 82vh;
  background: #101016;
  border-top: 1px solid rgba(255, 255, 255, 0.12);
  border-radius: 22px 22px 0 0;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}
.ts-sheet-head {
  padding: 14px 16px 12px;
  border-bottom: 1px solid rgba(255, 255, 255, 0.07);
  display: flex;
  align-items: center;
  gap: 10px;
  flex-shrink: 0;
}
.ts-sheet-back {
  width: 32px;
  height: 32px;
  border-radius: 50%;
  background: rgba(255, 255, 255, 0.07);
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 18px;
  color: #F4F6FA;
  flex-shrink: 0;
}
.ts-sheet-title-wrap {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.ts-sheet-title {
  font-size: 14.5px;
  font-weight: 600;
  color: #F4F6FA;
}
.ts-sheet-sub {
  font-size: 11px;
  color: #8E95A8;
}
.ts-sheet-scroll {
  flex: 1;
  width: 100%;
}
.ts-sheet-list {
  padding: 12px 14px 36px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.ts-ord {
  padding: 12px;
  border-radius: 14px;
  background: rgba(255, 255, 255, 0.03);
  border: 1px solid rgba(255, 255, 255, 0.07);
  display: flex;
  flex-direction: column;
  gap: 7px;
}
.ts-ord-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.ts-ord-head-l {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.ts-ord-no {
  font-size: 12.5px;
  font-weight: 600;
  color: #F4F6FA;
}
.ts-ord-st {
  padding: 1px 6px;
  border-radius: 5px;
  font-size: 10px;
}
.ts-st-ok {
  background: rgba(255, 255, 255, 0.08);
  color: #CFD6E6;
}
.ts-st-warn {
  background: rgba(196, 37, 61, 0.2);
  color: #E06478;
}
.ts-ord-time {
  font-size: 11px;
  color: #7D8498;
  flex-shrink: 0;
}
.ts-ord-meta {
  font-size: 11px;
  color: #8E95A8;
}
.ts-ord-items {
  padding-top: 7px;
  border-top: 1px solid rgba(255, 255, 255, 0.06);
  display: flex;
  flex-direction: column;
  gap: 5px;
}
.ts-ord-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-size: 12px;
}
.ts-item-void {
  opacity: 0.48;
}
.ts-ord-item-l {
  display: flex;
  align-items: center;
  gap: 5px;
  min-width: 0;
  flex: 1;
}
.ts-item-name {
  color: #E5E8F0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.ts-strike {
  text-decoration: line-through;
}
.ts-mini-b {
  padding: 1px 4px;
  border-radius: 4px;
  font-size: 9.5px;
  flex-shrink: 0;
}
.ts-mini-combo {
  background: rgba(156, 123, 255, 0.2);
  color: #C7B3FF;
}
.ts-mini-void {
  background: rgba(255, 255, 255, 0.08);
  color: #9DA4B8;
}
.ts-mini-gift {
  background: rgba(196, 37, 61, 0.2);
  color: #E06478;
}
.ts-mini-prep {
  background: rgba(92, 155, 255, 0.18);
  color: #8AB8FF;
}
.ts-item-amt {
  color: #CFD6E6;
  flex-shrink: 0;
}
.ts-ord-foot {
  padding-top: 7px;
  border-top: 1px solid rgba(255, 255, 255, 0.06);
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 11.5px;
}
.ts-ord-f-l {
  color: #8E95A8;
}
.ts-ord-f-r {
  color: #F4F6FA;
  font-weight: 600;
}
.ts-denied {
  padding: 72px 24px;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 10px;
  text-align: center;
}
.ts-denied-t {
  font-size: 15px;
  font-weight: 600;
  color: #F4F6FA;
}
.ts-denied-d {
  font-size: 12px;
  color: #8E95A8;
  line-height: 1.5;
}
.ts-denied-btn {
  margin-top: 8px;
  padding: 8px 20px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.08);
  border: 1px solid rgba(255, 255, 255, 0.14);
  font-size: 12.5px;
  color: #E5E8F0;
}
.ts-err-bar {
  padding: 9px 12px;
  border-radius: 10px;
  background: rgba(196, 37, 61, 0.16);
  border: 1px solid rgba(196, 37, 61, 0.36);
  font-size: 11.5px;
  color: #F08093;
  line-height: 1.45;
}
.ts-tag-prep {
  background: rgba(92, 155, 255, 0.18);
  color: #8AB8FF;
}
.ts-row-subflag {
  font-size: 10px;
  color: #9DA4B8;
}
</style>
