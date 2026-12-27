<script setup lang="ts">
import { computed, ref } from 'vue'
import { onLoad, onShow } from '@dcloudio/uni-app'
import { me } from '@/utils/session'
import { isMoneyMasked } from '@/utils/devicePrefs'
import {
  getGiftReport,
  hasReportPerm,
  ensureReportReady,
  fmtFen,
  fmtTableLabel,
  shiftYmd,
  monthStartYmd,
  bizTodayYmd,
  diffDaysYmd,
  fmtTimeHm,
  type GiftReportResp,
  type GiftStaffRow,
  type GiftTableCardRow,
} from '../api/report'

const MODULE_IDS = ['rpt_gift']
const DATE_PRESETS = [
  { id: 'today', label: '今日' },
  { id: 'yesterday', label: '昨日' },
  { id: 'month', label: '本月' },
] as const
const TABLE_DETAIL_TABS = [
  { id: 'gift', label: '赠送明细' },
  { id: 'consume', label: '查看消费' },
] as const

type PresetKey = 'today' | 'yesterday' | 'month' | 'custom'
type TableDetailTab = 'gift' | 'consume'

const loading = ref(false)
const errMsg = ref('')
const data = ref<GiftReportResp | null>(null)
const todayStr = ref('')
const preset = ref<PresetKey>('today')
const fromDate = ref('')
const toDate = ref('')

// 下钻状态：选中的人员 -> 选中的桌台卡片 + 双视角（赠送明细 / 查看消费）
const activeStaff = ref<GiftStaffRow | null>(null)
const activeTableCard = ref<GiftTableCardRow | null>(null)
const tableDetailTab = ref<TableDetailTab>('gift')

const accessDenied = computed(() => me.loaded && !hasReportPerm(MODULE_IDS))
const effectiveToday = computed(() => todayStr.value || (data.value && data.value.today) || bizTodayYmd())

let reqSeq = 0
let skipNextShow = false
let pendingStaffId = 0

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

function capText(row: GiftStaffRow): string {
  if (row.owner) return '店主 · 不限'
  if (row.monthlyGiftCap == null) return '月限 不限'
  return `月限 ${money(row.monthlyGiftCap)}`
}

function toast(title: string) {
  uni.showToast({ title, icon: 'none', duration: 2200 })
}

async function fetchReport(f?: string, t?: string) {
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
    activeTableCard.value = null
    activeStaff.value = null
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
    const res = await getGiftReport(f || t ? { fromDate: f, toDate: t } : undefined)
    if (seq !== reqSeq) return
    data.value = res
    if (res && res.today) todayStr.value = res.today
    if (res && res.fromDate) fromDate.value = res.fromDate
    if (res && res.toDate) toDate.value = res.toDate
    alignPreset(fromDate.value, toDate.value, effectiveToday.value)

    if (pendingStaffId > 0) {
      const sid = pendingStaffId
      pendingStaffId = 0
      const hit = (res.list || []).find((x) => Number(x.staffId) === sid)
      if (hit) activeStaff.value = hit
    } else if (activeStaff.value) {
      const freshStaff = (res.list || []).find((x) => Number(x.staffId) === Number(activeStaff.value!.staffId))
      activeStaff.value = freshStaff || null
      if (freshStaff && activeTableCard.value) {
        const freshCard = (freshStaff.tables || []).find((tb) => tb.tableNo === activeTableCard.value!.tableNo)
        activeTableCard.value = freshCard || null
      } else {
        activeTableCard.value = null
      }
    }
  } catch (e: any) {
    if (seq !== reqSeq) return
    const msg = (e && (e.msg || e.message)) || '赠送报表加载失败，请重试'
    errMsg.value = msg
    if (data.value) toast(msg)
  } finally {
    if (seq === reqSeq) loading.value = false
  }
}

function pickPreset(p: PresetKey) {
  preset.value = p
  activeTableCard.value = null
  activeStaff.value = null
  const t = effectiveToday.value
  if (p === 'today') {
    fetchReport()
    return
  }
  if (p === 'yesterday') {
    const y = shiftYmd(t, -1)
    if (y) fetchReport(y, y)
    return
  }
  if (p === 'month') {
    const m = monthStartYmd(t)
    if (m) fetchReport(m, t)
  }
}

function onPickFrom(e: any) {
  const v = String((e && e.detail && e.detail.value) || '').trim()
  if (!v) return
  const nextTo = toDate.value && toDate.value >= v ? toDate.value : v
  if (diffDaysYmd(v, nextTo) > 366) {
    toast('单次查询跨度不能超过 366 天')
    return
  }
  preset.value = 'custom'
  fromDate.value = v
  toDate.value = nextTo
  activeTableCard.value = null
  activeStaff.value = null
  fetchReport(v, nextTo)
}

function onPickTo(e: any) {
  const v = String((e && e.detail && e.detail.value) || '').trim()
  if (!v) return
  const nextFrom = fromDate.value && fromDate.value <= v ? fromDate.value : v
  if (diffDaysYmd(nextFrom, v) > 366) {
    toast('单次查询跨度不能超过 366 天')
    return
  }
  preset.value = 'custom'
  fromDate.value = nextFrom
  toDate.value = v
  activeTableCard.value = null
  activeStaff.value = null
  fetchReport(nextFrom, v)
}

function openStaff(st: GiftStaffRow) {
  activeStaff.value = st
  activeTableCard.value = null
}

function openTableCard(card: GiftTableCardRow, initTab: TableDetailTab = 'gift') {
  tableDetailTab.value = initTab
  activeTableCard.value = card
}

function alignPreset(f: string, t: string, td: string) {
  if (!f || !t || !td) return
  if (f === td && t === td) { preset.value = 'today'; return }
  const y = shiftYmd(td, -1)
  if (y && f === y && t === y) { preset.value = 'yesterday'; return }
  const m = monthStartYmd(td)
  if (m && f === m && t === td) { preset.value = 'month'; return }
  preset.value = 'custom'
}

function ratioHigh(card: GiftTableCardRow): boolean {
  return card.fullGift || (card.giftRatioBp != null && card.giftRatioBp >= 10000)
}

const staffList = computed<GiftStaffRow[]>(() => (data.value && data.value.list) || [])

onLoad((opts: any) => {
  const f = opts && opts.fromDate ? String(opts.fromDate).trim() : ''
  const t = opts && opts.toDate ? String(opts.toDate).trim() : ''
  const sid = opts && opts.staffId ? Number(opts.staffId) : 0
  if (sid > 0 && Number.isFinite(sid)) pendingStaffId = sid
  if (f || t) {
    preset.value = 'custom'
    fromDate.value = f || t
    toDate.value = t || f
  }
  skipNextShow = true
  fetchReport(f || undefined, t || undefined)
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
  <view class="gf-page" data-qa="report-gift-page">
    <!-- 顶部栏 -->
    <view class="gf-head" :style="'padding-top:' + headPad + 'px;padding-right:' + Math.max(16, capRight) + 'px;'">
      <view class="gf-head-l">
        <view class="gf-back" data-qa="gift-back" @click="goBack">‹</view>
        <view class="gf-title-wrap">
          <text class="gf-title">员工赠送报表</text>
          <text class="gf-sub gf-mono">{{ (data && data.bizPeriodLabel) || '手动赠酒汇总与桌台占比' }}</text>
        </view>
      </view>
    </view>

    <!-- 营业日筛选条 -->
    <view v-if="!accessDenied" class="gf-filter">
      <view class="gf-presets">
        <view
          v-for="p in DATE_PRESETS"
          :key="p.id"
          class="gf-pill"
          :class="preset === p.id ? 'gf-pill-on' : ''"
          :data-qa="'gift-preset-' + p.id"
          @click="pickPreset(p.id)"
        >{{ p.label }}</view>
      </view>
      <view class="gf-range gf-mono">
        <picker mode="date" :value="fromDate || effectiveToday" :end="effectiveToday" @change="onPickFrom">
          <view class="gf-date-chip" data-qa="gift-pick-from">{{ fromDate || effectiveToday }}</view>
        </picker>
        <text class="gf-date-sep">至</text>
        <picker mode="date" :value="toDate || effectiveToday" :end="effectiveToday" @change="onPickTo">
          <view class="gf-date-chip" data-qa="gift-pick-to">{{ toDate || effectiveToday }}</view>
        </picker>
      </view>
    </view>

    <scroll-view scroll-y enhanced :show-scrollbar="false" class="gf-scroll" style="height:0;min-height:0;">
      <view class="gf-body">
        <view v-if="accessDenied" class="gf-denied" data-qa="gift-denied">
          <text class="gf-denied-t">暂无赠送报表查看权限</text>
          <text class="gf-denied-d">当前职位未开启经营数据查看权限，或当前设备处于公共收银锁屏态</text>
          <view class="gf-denied-btn" @click="goBack">返回上一页</view>
        </view>
        <view v-else-if="loading && !data" class="gf-state">正在统计手动赠酒明细…</view>
        <view v-else-if="errMsg && !data" class="gf-state gf-state-err" @click="fetchReport(fromDate || undefined, toDate || undefined)">
          <text>{{ errMsg }}</text>
          <text class="gf-retry">点击重试</text>
        </view>

        <template v-else-if="data">
          <view v-if="errMsg" class="gf-err-bar" data-qa="gift-err-banner" @click="fetchReport(fromDate || undefined, toDate || undefined)">
            <text>{{ errMsg }}（当前仍展示 {{ data.fromDate }} 至 {{ data.toDate }} 数据）· 点击重试</text>
          </view>

          <!-- 顶部汇总卡 -->
          <view class="gf-hero" data-qa="gift-summary-card">
            <view class="gf-hero-top">
              <view class="gf-hero-main">
                <text class="gf-hero-k">手动赠酒净原价</text>
                <text class="gf-hero-v gf-mono" data-qa="gift-total-amt">{{ money(data.totalGiftAmount) }}</text>
              </view>
              <view class="gf-hero-right gf-mono">
                <text class="gf-hero-k">赠送总份数</text>
                <text class="gf-hero-qty" data-qa="gift-total-qty">{{ data.totalGiftQty }} 份</text>
              </view>
            </view>
            <view class="gf-hero-meta gf-mono">
              <text>涉及 {{ data.staffCount }} 人 · {{ data.tableCount }} 张桌</text>
              <text class="gf-note">按原赠酒营业日净额核算，已排除商品券核销与预设优惠，并扣除送了又退</text>
            </view>
            <view v-if="data.deptRestricted" class="gf-scope-tip">当前仅展示你授权部门范围内的员工赠酒记录</view>
          </view>

          <!-- 人员汇总列表 -->
          <view class="gf-sec-head">
            <text class="gf-sec-t">人员赠送汇总</text>
            <text class="gf-sec-s gf-mono">按赠送总金额降序 · 点人员看桌台卡片</text>
          </view>

          <view v-if="!staffList.length" class="gf-empty" data-qa="gift-empty">该时间段暂无手动赠酒记录</view>

          <view v-else class="gf-list">
            <view
              v-for="(st, idx) in staffList"
              :key="st.staffId"
              class="gf-row"
              :data-qa="'gift-staff-' + st.staffId"
              @click="openStaff(st)"
            >
              <view class="gf-row-l">
                <text class="gf-rank gf-mono" :class="idx === 0 ? 'gf-rank-1' : idx < 3 ? 'gf-rank-top' : ''">{{ idx + 1 }}</text>
                <view class="gf-row-info">
                  <view class="gf-name-line">
                    <text class="gf-name">{{ st.staffName }}</text>
                    <text v-if="st.staffNo" class="gf-badge gf-mono">#{{ st.staffNo }}</text>
                    <text class="gf-badge">{{ st.deptName }}</text>
                  </view>
                  <view class="gf-meta-line gf-mono">
                    <text class="gf-cap-tag">{{ capText(st) }}</text>
                    <text class="gf-meta">{{ st.totalGiftQty }} 份 · {{ st.tableCount }} 桌</text>
                  </view>
                </view>
              </view>
              <view class="gf-row-r gf-mono">
                <text class="gf-row-amt">{{ money(st.totalGiftAmount) }}</text>
                <text class="gf-row-go">桌台明细 ›</text>
              </view>
            </view>
          </view>
        </template>
      </view>
    </scroll-view>

    <!-- 弹层 1：人员赠送明细（按同一桌台号聚合为一张卡片） -->
    <view v-if="!accessDenied && activeStaff" class="gf-mask">
      <view class="gf-backdrop" @click="activeStaff = null" @touchmove.stop.prevent></view>
      <view class="gf-sheet" data-qa="gift-staff-modal">
        <view class="gf-sheet-head">
          <view class="gf-sheet-back" data-qa="gift-staff-close" @click="activeStaff = null">‹</view>
          <view class="gf-sheet-title-wrap">
            <text class="gf-sheet-title">{{ activeStaff.staffName }} · 桌台赠送明细</text>
            <text class="gf-sheet-sub gf-mono">{{ capText(activeStaff) }} · 共 {{ activeStaff.totalGiftQty }} 份 · {{ money(activeStaff.totalGiftAmount) }}</text>
          </view>
        </view>
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="gf-sheet-scroll" style="height:0;min-height:0;">
          <view class="gf-sheet-body">
            <view
              v-for="card in activeStaff.tables"
              :key="card.tableNo"
              class="gf-tcard"
              :data-qa="'gift-table-card-' + card.tableNo"
              @click="openTableCard(card, 'gift')"
            >
              <view class="gf-tcard-top">
                <view class="gf-tcard-tl">
                  <text class="gf-tcard-no gf-mono">{{ fmtTableLabel(card.tableNo) }}</text>
                  <text class="gf-badge gf-mono">{{ card.orderCount }} 笔单</text>
                </view>
                <text
                  class="gf-ratio gf-mono"
                  :class="ratioHigh(card) ? 'gf-ratio-red' : ''"
                  :data-qa="'gift-ratio-' + card.tableNo"
                >{{ card.fullGift ? '全赠送' : ('占比 ' + card.giftRatioText) }}</text>
              </view>

              <view class="gf-tcard-grid gf-mono">
                <view class="gf-tcell">
                  <text class="gf-tcell-k">手动赠酒</text>
                  <text class="gf-tcell-v gf-val-red">{{ money(card.giftAmount) }}（{{ card.giftQty }} 份）</text>
                </view>
                <view class="gf-tcell">
                  <text class="gf-tcell-k">该桌总买单消费</text>
                  <text class="gf-tcell-v">{{ money(card.tableConsumeAmount) }}</text>
                </view>
              </view>

              <view class="gf-tcard-foot">
                <text class="gf-tcard-hint">点卡片看赠酒明细</text>
                <view
                  class="gf-consume-btn"
                  :data-qa="'gift-view-consume-' + card.tableNo"
                  @click.stop="openTableCard(card, 'consume')"
                >查看消费 ›</view>
              </view>
            </view>
          </view>
        </scroll-view>
      </view>
    </view>

    <!-- 弹层 2：单桌详情（赠送明细 / 查看消费 双视角切换） -->
    <view v-if="!accessDenied && activeTableCard" class="gf-mask gf-mask-top">
      <view class="gf-backdrop" @click="activeTableCard = null" @touchmove.stop.prevent></view>
      <view class="gf-sheet" data-qa="gift-table-detail-modal">
        <view class="gf-sheet-head">
          <view class="gf-sheet-back" data-qa="gift-table-detail-close" @click="activeTableCard = null">‹</view>
          <view class="gf-sheet-title-wrap">
            <text class="gf-sheet-title gf-mono">{{ fmtTableLabel(activeTableCard.tableNo) }} · {{ activeStaff ? activeStaff.staffName : '' }}</text>
            <text class="gf-sheet-sub gf-mono">赠酒 {{ money(activeTableCard.giftAmount) }} / 消费 {{ money(activeTableCard.tableConsumeAmount) }} · {{ activeTableCard.fullGift ? '全赠送' : ('占比 ' + activeTableCard.giftRatioText) }}</text>
          </view>
        </view>

        <view class="gf-dtabs">
          <view
            v-for="tb in TABLE_DETAIL_TABS"
            :key="tb.id"
            class="gf-dtab"
            :class="tableDetailTab === tb.id ? 'gf-dtab-on' : ''"
            :data-qa="'gift-dtab-' + tb.id"
            @click="tableDetailTab = tb.id"
          >{{ tb.label }}</view>
        </view>

        <scroll-view scroll-y enhanced :show-scrollbar="false" class="gf-sheet-scroll" style="height:0;min-height:0;">
          <view class="gf-sheet-body">
            <!-- 视角 A：赠送商品明细 -->
            <template v-if="tableDetailTab === 'gift'">
              <view v-if="!activeTableCard.giftItems.length" class="gf-empty">暂无赠送商品明细</view>
              <view
                v-for="gi in activeTableCard.giftItems"
                :key="gi.adjustId"
                class="gf-gitem"
                :data-qa="'gift-item-' + gi.adjustId"
              >
                <view class="gf-gitem-l">
                  <view class="gf-name-line">
                    <text class="gf-gitem-name">{{ gi.productName }} ×{{ gi.quantity }}</text>
                    <text v-if="gi.overGiftApproved" class="gf-mini-red">超额审批</text>
                  </view>
                  <text class="gf-gitem-reason">原因：{{ gi.reason || '手动赠送' }}</text>
                  <text class="gf-gitem-meta gf-mono">单号 {{ gi.orderNo || '—' }}{{ gi.operatedAt ? (' · ' + fmtTimeHm(gi.operatedAt)) : '' }}</text>
                </view>
                <text class="gf-gitem-amt gf-mono">{{ money(gi.amount) }}</text>
              </view>
            </template>

            <!-- 视角 B：查看消费（该桌完整消费订单） -->
            <template v-else>
              <view v-if="!activeTableCard.orders.length" class="gf-empty">暂无关联消费订单</view>
              <view v-else-if="activeTableCard.orderCount > activeTableCard.orders.length" class="gf-note">该桌涉及 {{ activeTableCard.orderCount }} 笔订单，此处展示最近 {{ activeTableCard.orders.length }} 笔（消费金额已按全量计算）</view>
              <view
                v-for="ord in activeTableCard.orders"
                :key="ord.orderId"
                class="gf-ord"
                :data-qa="'gift-consume-ord-' + ord.orderId"
              >
                <view class="gf-ord-head gf-mono">
                  <view class="gf-ord-hl">
                    <text class="gf-ord-no">单号 {{ ord.orderNo }}</text>
                    <text v-if="ord.subNo > 0" class="gf-badge">搭台 #{{ ord.subNo }}</text>
                    <text class="gf-ord-st" :class="ord.status === 1 && ord.creditAmount <= 0 ? 'gf-st-ok' : 'gf-st-warn'">{{ ord.statusText }}</text>
                  </view>
                  <text class="gf-ord-time">{{ fmtTimeHm(ord.openedAt) }}{{ ord.closedAt ? (' – ' + fmtTimeHm(ord.closedAt)) : '' }}</text>
                </view>
                <text class="gf-ord-meta">负责：{{ ord.staffName || '自来客' }} · {{ ord.payText }}</text>
                <view v-if="ord.items && ord.items.length" class="gf-ord-items">
                  <view v-for="(it, ii) in ord.items" :key="ii" class="gf-ord-item" :class="it.voided ? 'gf-item-void' : ''">
                    <view class="gf-ord-il">
                      <text class="gf-ord-iname" :class="it.voided ? 'gf-strike' : ''">{{ it.name }} ×{{ it.quantity }}</text>
                      <text v-if="it.combo" class="gf-mb gf-mb-combo">套</text>
                      <text v-if="it.voided" class="gf-mb gf-mb-void">退</text>
                      <text v-else-if="it.gifted" class="gf-mb gf-mb-gift">赠</text>
                      <text v-if="it.prepayPending" class="gf-mb gf-mb-prep">待付</text>
                    </view>
                    <text class="gf-ord-iamt gf-mono" :class="it.voided ? 'gf-strike' : ''">{{ it.gifted ? '¥0' : money(it.amount) }}</text>
                  </view>
                </view>
                <view class="gf-ord-foot gf-mono">
                  <text class="gf-ord-fl">已付 {{ money(ord.paidAmount) }}{{ ord.creditAmount > 0 ? (' · 签单 ' + money(ord.creditAmount)) : '' }}{{ ord.pendingPayAmount > 0 ? (' · 待付 ' + money(ord.pendingPayAmount)) : '' }}{{ ord.refundedAmount > 0 ? (' · 退 ' + money(ord.refundedAmount)) : '' }}</text>
                  <text class="gf-ord-fr">消费 {{ money(ord.consumeAmount) }}</text>
                </view>
              </view>
            </template>
          </view>
        </scroll-view>
      </view>
    </view>
  </view>
</template>

<style scoped>
.gf-page {
  width: 100%;
  height: 100vh;
  background: #060609;
  color: #F4F6FA;
  display: flex;
  flex-direction: column;
  overflow: hidden;
  box-sizing: border-box;
}
.gf-mono {
  font-family: "Outfit", -apple-system, BlinkMacSystemFont, "PingFang SC", sans-serif;
  font-variant-numeric: tabular-nums;
}
.gf-head {
  padding: 14px 16px 10px;
  background: #0B0B10;
  border-bottom: 1px solid rgba(255, 255, 255, 0.07);
  flex-shrink: 0;
}
.gf-head-l {
  display: flex;
  align-items: center;
  gap: 10px;
}
.gf-back {
  width: 34px;
  height: 34px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.06);
  border: 1px solid rgba(255, 255, 255, 0.1);
  color: #E5E8F0;
  font-size: 20px;
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}
.gf-title-wrap {
  display: flex;
  flex-direction: column;
  min-width: 0;
}
.gf-title {
  font-size: 16px;
  font-weight: 700;
  color: #F4F6FA;
  line-height: 1.25;
}
.gf-sub {
  font-size: 11px;
  color: #8E95A8;
  margin-top: 2px;
}
.gf-filter {
  padding: 10px 14px;
  background: #0B0B10;
  border-bottom: 1px solid rgba(255, 255, 255, 0.06);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  flex-wrap: wrap;
  flex-shrink: 0;
}
.gf-presets {
  display: flex;
  align-items: center;
  gap: 6px;
}
.gf-pill {
  padding: 5px 12px;
  border-radius: 999px;
  font-size: 12px;
  color: #9DA4B8;
  background: rgba(255, 255, 255, 0.04);
  border: 1px solid rgba(255, 255, 255, 0.08);
}
.gf-pill-on {
  background: #E5E8F0;
  border-color: #FFFFFF;
  color: #0B0B10;
  font-weight: 600;
}
.gf-range {
  display: flex;
  align-items: center;
  gap: 5px;
}
.gf-date-chip {
  padding: 4px 9px;
  border-radius: 8px;
  background: rgba(255, 255, 255, 0.05);
  border: 1px solid rgba(255, 255, 255, 0.09);
  color: #CFD6E6;
  font-size: 11px;
}
.gf-date-sep {
  font-size: 11px;
  color: #7D8498;
}
.gf-scroll {
  flex: 1;
  width: 100%;
}
.gf-body {
  padding: 12px 14px 36px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.gf-state, .gf-empty {
  padding: 44px 16px;
  text-align: center;
  font-size: 12px;
  color: #7D8498;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
}
.gf-state-err {
  color: #E06478;
}
.gf-retry {
  padding: 5px 14px;
  border-radius: 999px;
  border: 1px solid rgba(196, 37, 61, 0.45);
  background: rgba(196, 37, 61, 0.14);
  color: #F2A5B2;
  font-size: 11px;
}
.gf-err-bar {
  padding: 9px 12px;
  border-radius: 12px;
  background: rgba(196, 37, 61, 0.14);
  border: 1px solid rgba(196, 37, 61, 0.35);
  color: #F2A5B2;
  font-size: 11.5px;
}
.gf-denied {
  padding: 64px 24px;
  display: flex;
  flex-direction: column;
  align-items: center;
  text-align: center;
  gap: 10px;
}
.gf-denied-t {
  font-size: 15px;
  font-weight: 600;
  color: #F4F6FA;
}
.gf-denied-d {
  font-size: 12px;
  color: #8E95A8;
  line-height: 1.5;
}
.gf-denied-btn {
  margin-top: 8px;
  padding: 9px 22px;
  border-radius: 999px;
  background: #E5E8F0;
  color: #0B0B10;
  font-size: 12px;
  font-weight: 600;
}
.gf-hero {
  background: linear-gradient(155deg, #16141C 0%, #0D0E14 100%);
  border: 1px solid rgba(255, 255, 255, 0.09);
  border-radius: 16px;
  padding: 14px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.gf-hero-top {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 12px;
}
.gf-hero-main {
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.gf-hero-right {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 4px;
}
.gf-hero-k {
  font-size: 11px;
  color: #8E95A8;
}
.gf-hero-v {
  font-size: 26px;
  font-weight: 700;
  color: #E06478;
  line-height: 1.1;
}
.gf-hero-qty {
  font-size: 18px;
  font-weight: 700;
  color: #E5E8F0;
  line-height: 1.1;
}
.gf-hero-meta {
  display: flex;
  flex-direction: column;
  gap: 3px;
  padding-top: 8px;
  border-top: 1px solid rgba(255, 255, 255, 0.06);
  font-size: 11.5px;
  color: #CFD6E6;
}
.gf-note {
  font-size: 10.5px;
  color: #7D8498;
}
.gf-scope-tip {
  font-size: 11px;
  color: #8E95A8;
}
.gf-sec-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 8px;
  padding: 2px 2px 0;
}
.gf-sec-t {
  font-size: 13px;
  font-weight: 700;
  color: #F4F6FA;
}
.gf-sec-s {
  font-size: 11px;
  color: #7D8498;
}
.gf-list {
  display: flex;
  flex-direction: column;
  gap: 9px;
}
.gf-row {
  background: #0F0F14;
  border: 1px solid rgba(255, 255, 255, 0.08);
  border-radius: 14px;
  padding: 12px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}
.gf-row-l {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
  flex: 1;
}
.gf-rank {
  width: 24px;
  height: 24px;
  border-radius: 8px;
  background: rgba(255, 255, 255, 0.06);
  color: #8E95A8;
  font-size: 12px;
  font-weight: 600;
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}
.gf-rank-1 {
  background: #E5E8F0;
  color: #0B0B10;
  font-weight: 700;
}
.gf-rank-top {
  background: rgba(207, 214, 230, 0.16);
  color: #F4F6FA;
}
.gf-row-info {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
  flex: 1;
}
.gf-name-line {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 5px;
}
.gf-name {
  font-size: 14px;
  font-weight: 600;
  color: #F4F6FA;
}
.gf-badge {
  padding: 1px 6px;
  border-radius: 5px;
  background: rgba(255, 255, 255, 0.07);
  color: #A6AEBF;
  font-size: 10px;
}
.gf-meta-line {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
}
.gf-cap-tag {
  padding: 1px 6px;
  border-radius: 5px;
  background: rgba(207, 214, 230, 0.1);
  color: #CFD6E6;
  font-size: 10.5px;
}
.gf-meta {
  font-size: 11px;
  color: #8E95A8;
}
.gf-row-r {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 2px;
  flex-shrink: 0;
}
.gf-row-amt {
  font-size: 16px;
  font-weight: 700;
  color: #E06478;
}
.gf-row-go {
  font-size: 10.5px;
  color: #8E95A8;
}
.gf-val-red {
  color: #E06478;
}

/* 弹层 */
.gf-mask {
  position: fixed;
  top: 0;
  right: 0;
  bottom: 0;
  left: 0;
  z-index: 90;
  display: flex;
  flex-direction: column;
  justify-content: flex-end;
}
.gf-mask-top {
  z-index: 96;
}
.gf-backdrop {
  position: absolute;
  top: 0;
  right: 0;
  bottom: 0;
  left: 0;
  background: rgba(0, 0, 0, 0.78);
}
.gf-sheet {
  position: relative;
  z-index: 2;
  height: 86vh;
  background: #0B0B10;
  border-top-left-radius: 20px;
  border-top-right-radius: 20px;
  border-top: 1px solid rgba(255, 255, 255, 0.12);
  display: flex;
  flex-direction: column;
  overflow: hidden;
}
.gf-sheet-head {
  padding: 14px 16px 12px;
  border-bottom: 1px solid rgba(255, 255, 255, 0.08);
  display: flex;
  align-items: center;
  gap: 10px;
  flex-shrink: 0;
}
.gf-sheet-back {
  width: 32px;
  height: 32px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.06);
  border: 1px solid rgba(255, 255, 255, 0.1);
  color: #E5E8F0;
  font-size: 19px;
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}
.gf-sheet-title-wrap {
  display: flex;
  flex-direction: column;
  min-width: 0;
}
.gf-sheet-title {
  font-size: 15px;
  font-weight: 700;
  color: #F4F6FA;
}
.gf-sheet-sub {
  font-size: 11px;
  color: #8E95A8;
  margin-top: 2px;
}
.gf-sheet-scroll {
  flex: 1;
  width: 100%;
}
.gf-sheet-body {
  padding: 12px 14px 36px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.gf-tcard {
  background: #101118;
  border: 1px solid rgba(255, 255, 255, 0.08);
  border-radius: 14px;
  padding: 12px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.gf-tcard-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.gf-tcard-tl {
  display: flex;
  align-items: center;
  gap: 6px;
}
.gf-tcard-no {
  font-size: 15px;
  font-weight: 700;
  color: #F4F6FA;
}
.gf-ratio {
  padding: 3px 9px;
  border-radius: 999px;
  background: rgba(207, 214, 230, 0.12);
  color: #E5E8F0;
  font-size: 11.5px;
  font-weight: 600;
}
.gf-ratio-red {
  background: rgba(196, 37, 61, 0.22);
  border: 1px solid rgba(196, 37, 61, 0.4);
  color: #F2A5B2;
}
.gf-tcard-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}
.gf-tcell {
  padding: 8px 10px;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.03);
  border: 1px solid rgba(255, 255, 255, 0.05);
  display: flex;
  flex-direction: column;
  gap: 3px;
}
.gf-tcell-k {
  font-size: 10.5px;
  color: #8E95A8;
}
.gf-tcell-v {
  font-size: 13px;
  font-weight: 600;
  color: #E5E8F0;
}
.gf-tcard-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding-top: 8px;
  border-top: 1px solid rgba(255, 255, 255, 0.06);
}
.gf-tcard-hint {
  font-size: 11px;
  color: #7D8498;
}
.gf-consume-btn {
  padding: 5px 12px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.08);
  border: 1px solid rgba(255, 255, 255, 0.12);
  color: #E5E8F0;
  font-size: 11.5px;
  font-weight: 600;
}
.gf-dtabs {
  margin: 10px 14px 0;
  padding: 4px;
  border-radius: 12px;
  background: #12131B;
  border: 1px solid rgba(255, 255, 255, 0.07);
  display: flex;
  gap: 6px;
  flex-shrink: 0;
}
.gf-dtab {
  flex: 1;
  text-align: center;
  padding: 8px 6px;
  border-radius: 9px;
  font-size: 12px;
  color: #9DA4B8;
  font-weight: 500;
}
.gf-dtab-on {
  background: #E5E8F0;
  color: #0B0B10;
  font-weight: 700;
}
.gf-gitem {
  background: #101118;
  border: 1px solid rgba(255, 255, 255, 0.07);
  border-radius: 12px;
  padding: 11px 12px;
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
}
.gf-gitem-l {
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
  flex: 1;
}
.gf-gitem-name {
  font-size: 13px;
  font-weight: 600;
  color: #F4F6FA;
}
.gf-mini-red {
  padding: 1px 5px;
  border-radius: 4px;
  background: rgba(196, 37, 61, 0.2);
  color: #F2A5B2;
  font-size: 10px;
}
.gf-gitem-reason {
  font-size: 11.5px;
  color: #CFD6E6;
}
.gf-gitem-meta {
  font-size: 10.5px;
  color: #7D8498;
}
.gf-gitem-amt {
  font-size: 14px;
  font-weight: 700;
  color: #E06478;
  flex-shrink: 0;
}
.gf-ord {
  background: #101118;
  border: 1px solid rgba(255, 255, 255, 0.08);
  border-radius: 14px;
  padding: 12px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.gf-ord-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.gf-ord-hl {
  display: flex;
  align-items: center;
  gap: 6px;
}
.gf-ord-no {
  font-size: 13px;
  font-weight: 700;
  color: #F4F6FA;
}
.gf-ord-st {
  padding: 1px 6px;
  border-radius: 5px;
  font-size: 10px;
}
.gf-st-ok {
  background: rgba(207, 214, 230, 0.14);
  color: #E5E8F0;
}
.gf-st-warn {
  background: rgba(196, 37, 61, 0.18);
  color: #F2A5B2;
}
.gf-ord-time {
  font-size: 11px;
  color: #8E95A8;
}
.gf-ord-meta {
  font-size: 11px;
  color: #8E95A8;
}
.gf-ord-items {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 8px 0;
  border-top: 1px solid rgba(255, 255, 255, 0.06);
  border-bottom: 1px solid rgba(255, 255, 255, 0.06);
}
.gf-ord-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.gf-item-void {
  opacity: 0.55;
}
.gf-ord-il {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 5px;
  min-width: 0;
  flex: 1;
}
.gf-ord-iname {
  font-size: 12px;
  color: #E5E8F0;
}
.gf-strike {
  text-decoration: line-through;
}
.gf-mb {
  padding: 1px 4px;
  border-radius: 4px;
  font-size: 9.5px;
}
.gf-mb-combo {
  background: rgba(120, 148, 224, 0.18);
  color: #A9C2FF;
}
.gf-mb-void {
  background: rgba(255, 255, 255, 0.08);
  color: #9DA4B8;
}
.gf-mb-gift {
  background: rgba(196, 37, 61, 0.2);
  color: #F2A5B2;
}
.gf-mb-prep {
  background: rgba(255, 255, 255, 0.1);
  color: #CFD6E6;
}
.gf-ord-iamt {
  font-size: 12px;
  color: #CFD6E6;
  flex-shrink: 0;
}
.gf-ord-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-size: 11.5px;
}
.gf-ord-fl {
  color: #8E95A8;
}
.gf-ord-fr {
  color: #F4F6FA;
  font-weight: 700;
}
</style>
