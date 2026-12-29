<script setup lang="ts">
// 1.4.0 Slice 5 · #13 促销报表（sub-report 分包，0 占主包体积）
// 顶部总促销金额 & 总提成金额（受 canSeeBooks 保护）；4 维筛选（时间段/桌台/人员/商品）；
// 切换「按桌台（点卡片看促销明细与桌台订单详情）」与「按人员（个人 / 团队按 bar_dept 树展开，按促销金额降序）」
import { computed, ref } from 'vue'
import { onLoad, onShow } from '@dcloudio/uni-app'
import { me } from '@/utils/session'
import { isMoneyMasked } from '@/utils/devicePrefs'
import { getOrder } from '@/api/bar/tables'
import {
  getPromoReport,
  hasReportPerm,
  ensureReportReady,
  fmtFen,
  fmtTableLabel,
  shiftYmd,
  monthStartYmd,
  bizTodayYmd,
  diffDaysYmd,
  fmtTimeHm,
  orderStatusText,
  visibleOrderBatches,
  visibleBatchItems,
  fmtOrderItemQty,
  type PromoReportResp,
  type PromoTableRow,
  type PromoStaffRow,
  type PromoTeamRow,
  type ReportOrderDetailResp,
} from '../api/report'

const MODULE_IDS = ['rpt_promo']

type DatePreset = 'today' | 'yesterday' | 'week7' | 'month' | 'custom'
type MainTab = 'table' | 'staff'
type StaffSubTab = 'person' | 'team'
type TableModalTab = 'promo' | 'orders'

const DATE_PRESETS: { id: DatePreset; label: string }[] = [
  { id: 'today', label: '今日' },
  { id: 'yesterday', label: '昨日' },
  { id: 'week7', label: '近7天' },
  { id: 'month', label: '本月' },
]

const MAIN_TABS: { id: MainTab; label: string }[] = [
  { id: 'table', label: '按桌台' },
  { id: 'staff', label: '按人员' },
]

const STAFF_SUB_TABS: { id: StaffSubTab; label: string }[] = [
  { id: 'person', label: '个人' },
  { id: 'team', label: '团队部门树' },
]

const TABLE_MODAL_TABS: { id: TableModalTab; label: string }[] = [
  { id: 'promo', label: '促销明细' },
  { id: 'orders', label: '桌台订单' },
]

const loading = ref(false)
const errMsg = ref('')
const data = ref<PromoReportResp | null>(null)
const todayStr = ref('')
const preset = ref<DatePreset>('today')
const fromDate = ref('')
const toDate = ref('')
const filterTable = ref('')
const filterStaffId = ref<number | null>(null)
const filterProductId = ref<number | null>(null)
const selectedStaffLabel = ref('')
const selectedProductLabel = ref('')

const mainTab = ref<MainTab>('table')
const staffSubTab = ref<StaffSubTab>('person')
const expandedDepts = ref<Record<string, boolean>>({})

// 弹层：桌台卡片下钻 / 人员明细下钻 / 订单详情穿透
const activeTable = ref<PromoTableRow | null>(null)
const tableModalTab = ref<TableModalTab>('promo')
const activeStaff = ref<PromoStaffRow | null>(null)
const orderModalId = ref<number>(0)
const orderDetail = ref<ReportOrderDetailResp | null>(null)
const orderDetailLoading = ref(false)
const orderDetailErr = ref('')

const accessDenied = computed(() => me.loaded && !hasReportPerm(MODULE_IDS))
const effectiveToday = computed(() => todayStr.value || (data.value && data.value.today) || bizTodayYmd())
const maxRangeDays = computed<number>(() => (data.value && data.value.maxRangeDays && data.value.maxRangeDays > 0 ? data.value.maxRangeDays : 366))
const showComm = computed(() => !!(data.value && data.value.showCommission))
const orderAmtMasked = computed(() => !!(data.value && data.value.orderAmountMasked))

let reqSeq = 0
let orderSeq = 0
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

const tablePickerValues = computed<string[]>(() => {
  const base = (data.value && data.value.tableOptions) || []
  if (filterTable.value && !base.includes(filterTable.value)) {
    return ['', ...base, filterTable.value]
  }
  return ['', ...base]
})
const tablePickerLabels = computed<string[]>(() => {
  const base = (data.value && data.value.tableOptions) || []
  const labels = ['全部桌台', ...base.map((t) => fmtTableLabel(t))]
  if (filterTable.value && !base.includes(filterTable.value)) {
    labels.push(`${fmtTableLabel(filterTable.value)} (无记录)`)
  }
  return labels
})
const tablePickerIdx = computed<number>(() => {
  if (!filterTable.value) return 0
  const idx = tablePickerValues.value.indexOf(filterTable.value)
  return idx >= 0 ? idx : 0
})

const staffPickerOpts = computed(() => {
  const base = (data.value && data.value.staffOptions) || []
  const list: { id: number | null; label: string }[] = [{ id: null, label: '全部人员' }, ...base]
  if (filterStaffId.value !== null && !base.some((x) => x.id === filterStaffId.value)) {
    list.push({ id: filterStaffId.value, label: `${selectedStaffLabel.value || ('员工#' + filterStaffId.value)} (无记录)` })
  }
  return list
})
const staffPickerLabels = computed<string[]>(() => staffPickerOpts.value.map((x) => x.label))
const staffPickerIdx = computed<number>(() => {
  if (filterStaffId.value === null) return 0
  const idx = staffPickerOpts.value.findIndex((x) => x.id === filterStaffId.value)
  return idx >= 0 ? idx : 0
})

const productPickerOpts = computed(() => {
  const base = (data.value && data.value.productOptions) || []
  const list: { id: number | null; label: string }[] = [{ id: null, label: '全部商品' }, ...base]
  if (filterProductId.value !== null && !base.some((x) => x.id === filterProductId.value)) {
    list.push({ id: filterProductId.value, label: `${selectedProductLabel.value || ('商品#' + filterProductId.value)} (无记录)` })
  }
  return list
})
const productPickerLabels = computed<string[]>(() => productPickerOpts.value.map((x) => x.label))
const productPickerIdx = computed<number>(() => {
  if (filterProductId.value === null) return 0
  const idx = productPickerOpts.value.findIndex((x) => x.id === filterProductId.value)
  return idx >= 0 ? idx : 0
})

const hasExtraFilter = computed(() => !!filterTable.value || filterStaffId.value !== null || filterProductId.value !== null)

function alignPreset(t: string, f: string, to: string) {
  if (!t || !f || !to) return
  if (f === t && to === t) { preset.value = 'today'; return }
  const y = shiftYmd(t, -1)
  if (y && f === y && to === y) { preset.value = 'yesterday'; return }
  if (f === shiftYmd(t, -6) && to === t) { preset.value = 'week7'; return }
  if (f === monthStartYmd(t) && to === t) { preset.value = 'month'; return }
  preset.value = 'custom'
}

async function fetchReport(qFrom?: string, qTo?: string) {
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
    activeStaff.value = null
    closeOrderModal()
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
    const res = await getPromoReport({
      fromDate: qFrom || fromDate.value || undefined,
      toDate: qTo || toDate.value || undefined,
      tableNo: filterTable.value || undefined,
      staffId: filterStaffId.value,
      productId: filterProductId.value,
    })
    if (seq !== reqSeq) return
    data.value = res
    if (res && res.today) todayStr.value = res.today
    if (res && res.fromDate) fromDate.value = res.fromDate
    if (res && res.toDate) toDate.value = res.toDate
    if (res && res.today && res.fromDate && res.toDate) {
      alignPreset(res.today, res.fromDate, res.toDate)
    }
    if (filterStaffId.value !== null) {
      const hit = (res.staffOptions || []).find((x) => x.id === filterStaffId.value)
      if (hit && hit.label) selectedStaffLabel.value = hit.label
    }
    if (filterProductId.value !== null) {
      const hit = (res.productOptions || []).find((x) => x.id === filterProductId.value)
      if (hit && hit.label) selectedProductLabel.value = hit.label
    }
    // 默认展开所有根节点部门，方便一眼看清部门树
    if (res && res.teamTree && res.teamTree.length && Object.keys(expandedDepts.value).length === 0) {
      const init: Record<string, boolean> = {}
      for (const nd of res.teamTree) {
        if (nd.depth === 1) init[String(nd.deptId)] = true
      }
      expandedDepts.value = init
    }
    if (activeTable.value) {
      const fresh = (res.tables || []).find((t) => t.tableNo === activeTable.value!.tableNo)
      activeTable.value = fresh || null
    }
    if (activeStaff.value) {
      const fresh = (res.staffList || []).find((s) => s.staffId === activeStaff.value!.staffId)
      activeStaff.value = fresh || null
    }
  } catch (e: any) {
    if (seq !== reqSeq) return
    const msg = (e && (e.msg || e.message)) || '促销报表加载失败，请重试'
    errMsg.value = msg
    if (data.value) toast(msg)
  } finally {
    if (seq === reqSeq) loading.value = false
  }
}

function pickPreset(p: DatePreset) {
  preset.value = p
  const t = effectiveToday.value
  if (p === 'today') {
    fromDate.value = t
    toDate.value = t
    fetchReport(t, t)
  } else if (p === 'yesterday') {
    const y = shiftYmd(t, -1)
    fromDate.value = y
    toDate.value = y
    fetchReport(y, y)
  } else if (p === 'week7') {
    const s = shiftYmd(t, -6)
    fromDate.value = s
    toDate.value = t
    fetchReport(s, t)
  } else if (p === 'month') {
    const m = monthStartYmd(t)
    fromDate.value = m
    toDate.value = t
    fetchReport(m, t)
  }
}

function onPickFrom(e: any) {
  const v = String((e && e.detail && e.detail.value) || '').trim()
  if (!v) return
  const nextTo = toDate.value && toDate.value >= v ? toDate.value : v
  if (diffDaysYmd(v, nextTo) > maxRangeDays.value) {
    toast(`单次查询跨度不能超过 ${maxRangeDays.value} 天`)
    return
  }
  preset.value = 'custom'
  fromDate.value = v
  toDate.value = nextTo
  fetchReport(v, nextTo)
}

function onPickTo(e: any) {
  const v = String((e && e.detail && e.detail.value) || '').trim()
  if (!v) return
  const nextFrom = fromDate.value && fromDate.value <= v ? fromDate.value : v
  if (diffDaysYmd(nextFrom, v) > maxRangeDays.value) {
    toast(`单次查询跨度不能超过 ${maxRangeDays.value} 天`)
    return
  }
  preset.value = 'custom'
  fromDate.value = nextFrom
  toDate.value = v
  fetchReport(nextFrom, v)
}

function onPickTable(e: any) {
  const idx = Number((e && e.detail && e.detail.value) || 0)
  filterTable.value = tablePickerValues.value[idx] || ''
  fetchReport()
}

function onPickStaff(e: any) {
  const idx = Number((e && e.detail && e.detail.value) || 0)
  const opt = staffPickerOpts.value[idx]
  filterStaffId.value = opt ? opt.id : null
  selectedStaffLabel.value = opt && opt.id !== null ? opt.label.replace(/ \(无记录\)$/, '') : ''
  fetchReport()
}

function onPickProduct(e: any) {
  const idx = Number((e && e.detail && e.detail.value) || 0)
  const opt = productPickerOpts.value[idx]
  filterProductId.value = opt ? opt.id : null
  selectedProductLabel.value = opt && opt.id !== null ? opt.label.replace(/ \(无记录\)$/, '') : ''
  fetchReport()
}

function resetExtraFilters() {
  filterTable.value = ''
  filterStaffId.value = null
  filterProductId.value = null
  selectedStaffLabel.value = ''
  selectedProductLabel.value = ''
  fetchReport()
}

function toggleDept(deptId: number) {
  const k = String(deptId)
  expandedDepts.value = { ...expandedDepts.value, [k]: !expandedDepts.value[k] }
}

function isDeptOpen(deptId: number): boolean {
  return !!expandedDepts.value[String(deptId)]
}

function isDeptNodeVisible(node: PromoTeamRow): boolean {
  if (!node.ancestorIds || !node.ancestorIds.length) return true
  for (const aid of node.ancestorIds) {
    if (!expandedDepts.value[String(aid)]) return false
  }
  return true
}

const visibleTeamNodes = computed<PromoTeamRow[]>(() => {
  const list = (data.value && data.value.teamTree) || []
  return list.filter((n) => isDeptNodeVisible(n))
})

function openTableCard(row: PromoTableRow) {
  activeTable.value = row
  tableModalTab.value = 'promo'
}

function openStaffCard(row: PromoStaffRow) {
  activeStaff.value = row
}

async function openOrderDetail(orderId: number | null | undefined) {
  if (!orderId || orderId <= 0) return
  orderModalId.value = orderId
  orderDetail.value = null
  orderDetailErr.value = ''
  orderDetailLoading.value = true
  const seq = ++orderSeq
  try {
    const res = await getOrder(orderId)
    if (seq !== orderSeq) return
    orderDetail.value = res as unknown as ReportOrderDetailResp
  } catch (e: any) {
    if (seq !== orderSeq) return
    orderDetailErr.value = (e && (e.msg || e.message)) || '加载订单详情失败，请重试'
  } finally {
    if (seq === orderSeq) orderDetailLoading.value = false
  }
}

function closeOrderModal() {
  orderModalId.value = 0
  orderDetail.value = null
  orderDetailErr.value = ''
  orderSeq++
}

function modeTag(mode: number): string {
  if (mode === 1) return '固定提成'
  if (mode === 2) return '比例提成'
  if (mode === 3) return '固定+比例'
  return '无提成'
}

function mainTabCount(id: MainTab): number {
  if (!data.value) return 0
  return id === 'table' ? (data.value.tables || []).length : (data.value.staffList || []).length
}

function staffSubCount(id: StaffSubTab): number {
  if (!data.value) return 0
  return id === 'person' ? (data.value.staffList || []).length : (data.value.teamTree || []).length
}

function tableModalCount(id: TableModalTab): number {
  if (!activeTable.value) return 0
  return id === 'promo' ? (activeTable.value.items || []).length : (activeTable.value.orders || []).length
}

onLoad((opts: any) => {
  const f = opts && opts.fromDate ? String(opts.fromDate).trim() : ''
  const t = opts && opts.toDate ? String(opts.toDate).trim() : ''
  if (f) fromDate.value = f
  if (t) toDate.value = t
  skipNextShow = true
  fetchReport(f || undefined, t || undefined)
})

onShow(() => {
  if (skipNextShow) {
    skipNextShow = false
    return
  }
  fetchReport()
})
</script>

<template>
  <view class="pm-page" data-qa="report-promo-page">
    <!-- 顶部栏 -->
    <view class="pm-head" :style="'padding-top:' + headPad + 'px;padding-right:' + Math.max(16, capRight) + 'px;'">
      <view class="pm-head-l">
        <view class="pm-back" data-qa="promo-back" @click="goBack">‹</view>
        <view class="pm-title-wrap">
          <text class="pm-title">促销报表</text>
          <text class="pm-sub pm-mono">{{ (data && data.bizPeriodLabel) || '促销金额与退款冲减提成' }}</text>
        </view>
      </view>
    </view>

    <!-- 4 维筛选条：时间段 / 桌台 / 人员 / 商品 -->
    <view v-if="!accessDenied" class="pm-filter">
      <view class="pm-row-top">
        <view class="pm-pills">
          <view
            v-for="p in DATE_PRESETS"
            :key="p.id"
            class="pm-pill"
            :class="preset === p.id ? 'pm-pill-on' : ''"
            :data-qa="'promo-preset-' + p.id"
            @click="pickPreset(p.id)"
          >{{ p.label }}</view>
        </view>
        <view v-if="hasExtraFilter" class="pm-reset" data-qa="promo-reset" @click="resetExtraFilters">重置</view>
      </view>
      <view class="pm-date-row pm-mono">
        <picker mode="date" :value="fromDate || effectiveToday" :end="effectiveToday" @change="onPickFrom">
          <view class="pm-date-chip" data-qa="promo-pick-from">{{ fromDate || effectiveToday }}</view>
        </picker>
        <text class="pm-sep">至</text>
        <picker mode="date" :value="toDate || effectiveToday" :end="effectiveToday" @change="onPickTo">
          <view class="pm-date-chip" data-qa="promo-pick-to">{{ toDate || effectiveToday }}</view>
        </picker>
      </view>
      <view class="pm-dim-grid">
        <picker mode="selector" :range="tablePickerLabels" :value="tablePickerIdx" @change="onPickTable">
          <view class="pm-dim-chip" :class="filterTable ? 'pm-dim-on' : ''" data-qa="promo-filter-table">
            <text class="pm-dim-t">{{ tablePickerLabels[tablePickerIdx] || '全部桌台' }}</text>
            <text class="pm-dim-arr">▾</text>
          </view>
        </picker>
        <picker mode="selector" :range="staffPickerLabels" :value="staffPickerIdx" @change="onPickStaff">
          <view class="pm-dim-chip" :class="filterStaffId !== null ? 'pm-dim-on' : ''" data-qa="promo-filter-staff">
            <text class="pm-dim-t">{{ staffPickerLabels[staffPickerIdx] || '全部人员' }}</text>
            <text class="pm-dim-arr">▾</text>
          </view>
        </picker>
        <picker mode="selector" :range="productPickerLabels" :value="productPickerIdx" @change="onPickProduct">
          <view class="pm-dim-chip" :class="filterProductId !== null ? 'pm-dim-on' : ''" data-qa="promo-filter-product">
            <text class="pm-dim-t">{{ productPickerLabels[productPickerIdx] || '全部商品' }}</text>
            <text class="pm-dim-arr">▾</text>
          </view>
        </picker>
      </view>
    </view>

    <scroll-view scroll-y enhanced :show-scrollbar="false" class="pm-scroll" style="height:0;min-height:0;">
      <view class="pm-body">
        <view v-if="accessDenied" class="pm-denied" data-qa="promo-denied">
          <text class="pm-denied-t">暂无促销报表查看权限</text>
          <text class="pm-denied-d">当前职位未开启促销报表查看权限，或当前设备处于公共收银锁屏态</text>
          <view class="pm-denied-btn" @click="goBack">返回上一页</view>
        </view>
        <view v-else-if="loading && !data" class="pm-state">正在核算促销金额与提成…</view>
        <view v-else-if="errMsg && !data" class="pm-state pm-state-err" @click="fetchReport()">
          <text>{{ errMsg }}</text>
          <text class="pm-retry">点击重试</text>
        </view>

        <template v-else-if="data">
          <view v-if="errMsg" class="pm-err-bar" @click="fetchReport()">
            <text>{{ errMsg }} · 点击重试</text>
          </view>

          <!-- 顶部汇总卡：总促销金额 & 总提成金额（受 canSeeBooks 保护） -->
          <view class="pm-hero" data-qa="promo-summary-card">
            <view class="pm-hero-top">
              <view class="pm-hero-main">
                <text class="pm-kicker">总促销金额</text>
                <text class="pm-big pm-mono" data-qa="promo-total-amt">{{ money(data.totalPromoAmount) }}</text>
              </view>
              <view v-if="showComm" class="pm-hero-r">
                <text class="pm-kicker">总提成金额</text>
                <text class="pm-comm pm-mono" data-qa="promo-total-comm">{{ money(data.totalCommission) }}</text>
              </view>
              <view v-else class="pm-hero-r">
                <text class="pm-tag-muted">{{ data.perfModuleOn ? '无看账权限·提成已隐藏' : '提成模块未开启' }}</text>
              </view>
            </view>

            <view class="pm-stat-grid pm-mono">
              <view class="pm-stat">
                <text class="pm-stat-k">促销净份数</text>
                <text class="pm-stat-v">{{ data.totalPromoQty }} 份</text>
              </view>
              <view class="pm-stat">
                <text class="pm-stat-k">涉及桌/人</text>
                <text class="pm-stat-v">{{ data.tableCount }} 桌 · {{ data.staffCount }} 人</text>
              </view>
              <view v-if="showComm" class="pm-stat">
                <text class="pm-stat-k">固定提成</text>
                <text class="pm-stat-v">{{ money(data.totalFixedCommission) }}</text>
              </view>
              <view v-if="showComm" class="pm-stat">
                <text class="pm-stat-k">比例提成</text>
                <text class="pm-stat-v">{{ money(data.totalRateCommission) }}</text>
              </view>
            </view>
            <view v-if="data.deptRestricted" class="pm-scope-tip">当前仅展示你授权部门范围内的促销业绩数据</view>
          </view>

          <!-- 主维度切换：按桌台 / 按人员 -->
          <view class="pm-tabs">
            <view
              v-for="mt in MAIN_TABS"
              :key="mt.id"
              class="pm-tab"
              :class="mainTab === mt.id ? 'pm-tab-on' : ''"
              :data-qa="'promo-tab-' + mt.id"
              @click="mainTab = mt.id"
            >{{ mt.label }} ({{ mainTabCount(mt.id) }})</view>
          </view>

          <!-- 视角 1：按桌台 -->
          <template v-if="mainTab === 'table'">
            <view v-if="!data.tables || !data.tables.length" class="pm-empty" data-qa="promo-empty-table">当前条件下暂无促销桌台记录</view>
            <view v-else class="pm-list">
              <view
                v-for="tb in data.tables"
                :key="tb.tableNo"
                class="pm-card"
                :data-qa="'promo-table-' + tb.tableNo"
                @click="openTableCard(tb)"
              >
                <view class="pm-card-top">
                  <view class="pm-card-tl">
                    <text class="pm-card-name pm-mono">{{ fmtTableLabel(tb.tableNo) }}</text>
                    <text class="pm-badge pm-mono">{{ tb.orderCount }} 单 · {{ tb.itemCount }} 份</text>
                  </view>
                  <text class="pm-go">桌台详情 ›</text>
                </view>
                <view class="pm-card-nums pm-mono">
                  <view class="pm-num-cell">
                    <text class="pm-num-k">促销金额</text>
                    <text class="pm-num-v pm-num-hi">{{ money(tb.promoAmount) }}</text>
                  </view>
                  <view v-if="showComm" class="pm-num-cell">
                    <text class="pm-num-k">促销提成</text>
                    <text class="pm-num-v pm-val-crimson">{{ money(tb.totalCommission) }}</text>
                  </view>
                </view>
              </view>
            </view>
          </template>

          <!-- 视角 2：按人员（个人 / 团队按 bar_dept 树展开） -->
          <template v-else>
            <view class="pm-sub-tabs">
              <view
                v-for="st in STAFF_SUB_TABS"
                :key="st.id"
                class="pm-sub-tab"
                :class="staffSubTab === st.id ? 'pm-sub-tab-on' : ''"
                :data-qa="'promo-sub-' + st.id"
                @click="staffSubTab = st.id"
              >{{ st.label }} ({{ staffSubCount(st.id) }})</view>
            </view>

            <!-- 个人排行 -->
            <template v-if="staffSubTab === 'person'">
              <view v-if="!data.staffList || !data.staffList.length" class="pm-empty" data-qa="promo-empty-staff">当前条件下暂无人员促销记录</view>
              <view v-else class="pm-list">
                <view
                  v-for="(st, idx) in data.staffList"
                  :key="st.staffId"
                  class="pm-staff-row"
                  :data-qa="'promo-staff-' + st.staffId"
                  @click="openStaffCard(st)"
                >
                  <view class="pm-staff-l">
                    <text class="pm-rank pm-mono" :class="idx === 0 ? 'pm-rank-1' : idx < 3 ? 'pm-rank-top' : ''">{{ idx + 1 }}</text>
                    <view class="pm-staff-info">
                      <view class="pm-name-line">
                        <text class="pm-card-name">{{ st.staffName }}</text>
                        <text v-if="st.staffNo" class="pm-badge pm-mono">#{{ st.staffNo }}</text>
                        <text class="pm-badge">{{ st.deptName }}</text>
                      </view>
                      <text class="pm-meta pm-mono">{{ st.tableCount }} 桌 · {{ st.orderCount }} 单 · {{ st.itemCount }} 份</text>
                    </view>
                  </view>
                  <view class="pm-staff-r pm-mono">
                    <text class="pm-num-v pm-num-hi">{{ money(st.promoAmount) }}</text>
                    <text v-if="showComm" class="pm-comm-s">提成 {{ money(st.totalCommission) }}</text>
                    <text class="pm-go">明细 ›</text>
                  </view>
                </view>
              </view>
            </template>

            <!-- 团队部门树（按 bar_dept 树层级展开，按促销金额降序） -->
            <template v-else>
              <view v-if="!visibleTeamNodes.length" class="pm-empty" data-qa="promo-empty-team">当前条件下暂无部门促销记录</view>
              <view v-else class="pm-tree">
                <view
                  v-for="nd in visibleTeamNodes"
                  :key="nd.deptId"
                  class="pm-dept-wrap"
                  :style="'margin-left:' + Math.min(nd.depth - 1, 4) * 14 + 'px;'"
                >
                  <view
                    class="pm-dept-card"
                    :data-qa="'promo-dept-' + nd.deptId"
                    @click="toggleDept(nd.deptId)"
                  >
                    <view class="pm-dept-l">
                      <text class="pm-dept-arrow">{{ isDeptOpen(nd.deptId) ? '▾' : '▸' }}</text>
                      <view class="pm-dept-info">
                        <text class="pm-dept-name">{{ nd.deptName }}</text>
                        <text class="pm-meta pm-mono">{{ nd.memberCount }} 人 · {{ nd.orderCount }} 单 · {{ nd.itemCount }} 份</text>
                      </view>
                    </view>
                    <view class="pm-dept-r pm-mono">
                      <text class="pm-num-v pm-num-hi">{{ money(nd.promoAmount) }}</text>
                      <text v-if="showComm" class="pm-comm-s">提成 {{ money(nd.totalCommission) }}</text>
                    </view>
                  </view>
                  <view v-if="isDeptOpen(nd.deptId) && nd.directMembers && nd.directMembers.length" class="pm-dept-members">
                    <view
                      v-for="mb in nd.directMembers"
                      :key="mb.staffId"
                      class="pm-member-row"
                      :data-qa="'promo-team-member-' + mb.staffId"
                      @click="openStaffCard(mb)"
                    >
                      <view class="pm-member-l">
                        <text class="pm-member-name">{{ mb.staffName }}</text>
                        <text class="pm-meta pm-mono">{{ mb.itemCount }} 份 · {{ mb.tableCount }} 桌</text>
                      </view>
                      <view class="pm-member-r pm-mono">
                        <text class="pm-member-amt">{{ money(mb.promoAmount) }}</text>
                        <text v-if="showComm" class="pm-comm-xs">提成 {{ money(mb.totalCommission) }}</text>
                      </view>
                    </view>
                  </view>
                </view>
              </view>
            </template>
          </template>
        </template>
      </view>
    </scroll-view>

    <!-- 弹层 1：按桌台详情（促销商品明细 + 桌台订单详情） -->
    <view v-if="!accessDenied && activeTable" class="pm-mask">
      <view class="pm-backdrop" @click="activeTable = null" @touchmove.stop.prevent></view>
      <view class="pm-sheet" data-qa="promo-table-modal">
        <view class="pm-sheet-head">
          <view class="pm-sheet-back" @click="activeTable = null">‹</view>
          <view class="pm-sheet-tw">
            <text class="pm-sheet-t">{{ fmtTableLabel(activeTable.tableNo) }} · 促销与订单详情</text>
            <text class="pm-sheet-s pm-mono">促销 {{ money(activeTable.promoAmount) }}<text v-if="showComm"> · 提成 {{ money(activeTable.totalCommission) }}</text></text>
          </view>
        </view>
        <view class="pm-sheet-tabs">
          <view
            v-for="tt in TABLE_MODAL_TABS"
            :key="tt.id"
            class="pm-stab"
            :class="tableModalTab === tt.id ? 'pm-stab-on' : ''"
            @click="tableModalTab = tt.id"
          >{{ tt.label }} ({{ tableModalCount(tt.id) }})</view>
        </view>
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="pm-sheet-scroll" style="height:0;min-height:0;">
          <view class="pm-sheet-body">
            <template v-if="tableModalTab === 'promo'">
              <view
                v-for="(it, idx) in activeTable.items"
                :key="idx"
                class="pm-line"
                @click="openOrderDetail(it.orderId)"
              >
                <view class="pm-line-top">
                  <text class="pm-line-name">{{ it.productName }} <text class="pm-line-q pm-mono">×{{ it.quantity }}</text></text>
                  <text class="pm-line-amt pm-mono">{{ money(it.promoAmount) }}</text>
                </view>
                <view class="pm-line-meta pm-mono">
                  <text>促销员：{{ it.promoterName }} · #{{ it.orderNo }} · {{ it.settled ? '已结' : '在桌' }}</text>
                  <text v-if="showComm" class="pm-comm-xs">{{ modeTag(it.promoCommMode) }} {{ money(it.totalCommission) }}</text>
                </view>
              </view>
            </template>
            <template v-else>
              <view
                v-for="ord in activeTable.orders"
                :key="ord.orderId"
                class="pm-ord-card"
                @click="openOrderDetail(ord.orderId)"
              >
                <view class="pm-line-top">
                  <text class="pm-line-name pm-mono">#{{ ord.orderNo }} · {{ ord.statusText }}</text>
                  <text class="pm-line-amt pm-mono">{{ orderAmtMasked ? '--' : money(ord.consumeAmount) }}</text>
                </view>
                <view class="pm-line-meta pm-mono">
                  <text>营销：{{ ord.staffName }} · {{ ord.payText }}</text>
                  <text class="pm-go">完整订单 ›</text>
                </view>
              </view>
            </template>
          </view>
        </scroll-view>
      </view>
    </view>

    <!-- 弹层 2：人员促销明细 -->
    <view v-if="!accessDenied && activeStaff" class="pm-mask">
      <view class="pm-backdrop" @click="activeStaff = null" @touchmove.stop.prevent></view>
      <view class="pm-sheet" data-qa="promo-staff-modal">
        <view class="pm-sheet-head">
          <view class="pm-sheet-back" @click="activeStaff = null">‹</view>
          <view class="pm-sheet-tw">
            <text class="pm-sheet-t">{{ activeStaff.staffName }} · 促销明细</text>
            <text class="pm-sheet-s pm-mono">{{ activeStaff.deptName }} · 促销 {{ money(activeStaff.promoAmount) }}<text v-if="showComm"> · 提成 {{ money(activeStaff.totalCommission) }}</text></text>
          </view>
        </view>
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="pm-sheet-scroll" style="height:0;min-height:0;">
          <view class="pm-sheet-body">
            <view
              v-for="(it, idx) in activeStaff.items"
              :key="idx"
              class="pm-line"
              @click="openOrderDetail(it.orderId)"
            >
              <view class="pm-line-top">
                <text class="pm-line-name">{{ it.productName }} <text class="pm-line-q pm-mono">×{{ it.quantity }}</text></text>
                <text class="pm-line-amt pm-mono">{{ money(it.promoAmount) }}</text>
              </view>
              <view class="pm-line-meta pm-mono">
                <text>{{ fmtTableLabel(it.tableNo) }} · #{{ it.orderNo }} · {{ it.bizDate }} {{ fmtTimeHm(it.orderedAt) }}</text>
                <text v-if="showComm" class="pm-comm-xs">提成 {{ money(it.totalCommission) }}</text>
              </view>
            </view>
          </view>
        </scroll-view>
      </view>
    </view>

    <!-- 弹层 3：完整订单详情穿透（/bar/order/get） -->
    <view v-if="!accessDenied && orderModalId > 0" class="pm-mask pm-mask-top">
      <view class="pm-backdrop" @click="closeOrderModal" @touchmove.stop.prevent></view>
      <view class="pm-sheet" data-qa="promo-order-modal">
        <view class="pm-sheet-head">
          <view class="pm-sheet-back" @click="closeOrderModal">‹</view>
          <view class="pm-sheet-tw">
            <text class="pm-sheet-t">订单详情 #{{ String(orderModalId % 100000).padStart(5, '0') }}</text>
            <text class="pm-sheet-s pm-mono" v-if="orderDetail">{{ fmtTableLabel(orderDetail.tableNo) }} · {{ orderStatusText(orderDetail.status) }}</text>
          </view>
        </view>
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="pm-sheet-scroll" style="height:0;min-height:0;">
          <view class="pm-sheet-body">
            <view v-if="orderDetailLoading" class="pm-state">正在加载订单详情…</view>
            <view v-else-if="orderDetailErr" class="pm-state pm-state-err" @click="openOrderDetail(orderModalId)">{{ orderDetailErr }}</view>
            <template v-else-if="orderDetail">
              <view class="pm-ord-summary pm-mono">
                <view class="pm-os-row"><text class="pm-os-k">消费原价</text><text class="pm-os-v">{{ orderDetail.amountMasked ? '--' : money(orderDetail.amount) }}</text></view>
                <view class="pm-os-row"><text class="pm-os-k">应收金额</text><text class="pm-os-v">{{ orderDetail.amountMasked ? '--' : money(orderDetail.payable != null ? orderDetail.payable : orderDetail.amount) }}</text></view>
                <view class="pm-os-row"><text class="pm-os-k">营销人员</text><text class="pm-os-v">{{ orderDetail.staffName || '自来客' }}</text></view>
              </view>
              <view v-for="(b, bi) in visibleOrderBatches(orderDetail)" :key="b.id || bi" class="pm-batch-box">
                <text class="pm-batch-t pm-mono">第 {{ bi + 1 }} 轮 · {{ b.orderedByName || (b.selfOrder ? '客人自助' : '员工') }} · {{ fmtTimeHm(b.orderedAt) }}{{ b.prepayPending ? ' · 待付' : '' }}</text>
                <view v-for="(it, ii) in visibleBatchItems(b)" :key="it.id || ii" class="pm-bitem pm-mono">
                  <text class="pm-bitem-n">{{ it.productName }} {{ fmtOrderItemQty(it) }}</text>
                  <text class="pm-bitem-a">{{ orderDetail.amountMasked ? '--' : money(it.amount) }}</text>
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
.pm-page { width: 100%; height: 100vh; background: #060609; color: #F4F6FA; display: flex; flex-direction: column; overflow: hidden; box-sizing: border-box; }
.pm-mono { font-family: "Outfit", -apple-system, BlinkMacSystemFont, "PingFang SC", sans-serif; font-variant-numeric: tabular-nums; }
.pm-head { padding: 14px 16px 10px; background: #0B0B10; border-bottom: 1px solid rgba(255, 255, 255, 0.07); flex-shrink: 0; }
.pm-head-l { display: flex; align-items: center; gap: 10px; }
.pm-back { width: 34px; height: 34px; border-radius: 50%; background: rgba(255, 255, 255, 0.07); border: 1px solid rgba(255, 255, 255, 0.1); display: flex; align-items: center; justify-content: center; font-size: 20px; color: #F4F6FA; flex-shrink: 0; }
.pm-title-wrap { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.pm-title { font-size: 16px; font-weight: 600; color: #F4F6FA; }
.pm-sub { font-size: 11px; color: #8E95A8; }
.pm-filter { padding: 10px 14px; background: #0A0A0F; border-bottom: 1px solid rgba(255, 255, 255, 0.06); display: flex; flex-direction: column; gap: 8px; flex-shrink: 0; }
.pm-row-top { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.pm-pills { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }
.pm-pill { padding: 5px 11px; border-radius: 999px; font-size: 12px; color: #9DA4B8; background: rgba(255, 255, 255, 0.04); border: 1px solid rgba(255, 255, 255, 0.08); }
.pm-pill-on { background: #E5E8F0; color: #0B0B10; border-color: #E5E8F0; font-weight: 600; }
.pm-reset { padding: 4px 10px; border-radius: 999px; font-size: 11px; color: #E06478; border: 1px solid rgba(196, 37, 61, 0.4); background: rgba(196, 37, 61, 0.12); }
.pm-date-row { display: flex; align-items: center; gap: 8px; }
.pm-date-chip { padding: 5px 10px; border-radius: 9px; background: #13131A; border: 1px solid rgba(255, 255, 255, 0.1); font-size: 11.5px; color: #E5E8F0; }
.pm-sep { font-size: 11px; color: #6F768A; }
.pm-dim-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 6px; }
.pm-dim-chip { padding: 6px 8px; border-radius: 10px; background: #13131A; border: 1px solid rgba(255, 255, 255, 0.09); display: flex; align-items: center; justify-content: space-between; gap: 4px; }
.pm-dim-on { border-color: rgba(229, 232, 240, 0.45); background: rgba(229, 232, 240, 0.1); }
.pm-dim-t { font-size: 11.5px; color: #D2D8E8; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.pm-dim-arr { font-size: 10px; color: #7D8498; flex-shrink: 0; }
.pm-scroll { flex: 1; width: 100%; }
.pm-body { padding: 12px 14px 36px; display: flex; flex-direction: column; gap: 12px; }
.pm-state { padding: 44px 16px; text-align: center; font-size: 13px; color: #8E95A8; display: flex; flex-direction: column; gap: 8px; }
.pm-state-err { color: #E06478; }
.pm-retry { font-size: 12px; color: #CFD6E6; }
.pm-err-bar { padding: 8px 12px; border-radius: 10px; background: rgba(196, 37, 61, 0.14); border: 1px solid rgba(196, 37, 61, 0.35); font-size: 11.5px; color: #F19AA8; }
.pm-denied { margin-top: 32px; padding: 28px 18px; border-radius: 16px; background: #0F0F14; border: 1px solid rgba(255, 255, 255, 0.08); display: flex; flex-direction: column; align-items: center; gap: 8px; text-align: center; }
.pm-denied-t { font-size: 15px; font-weight: 600; color: #F4F6FA; }
.pm-denied-d { font-size: 12px; color: #8E95A8; line-height: 1.5; }
.pm-denied-btn { margin-top: 8px; padding: 8px 20px; border-radius: 999px; background: #E5E8F0; color: #0B0B10; font-size: 12.5px; font-weight: 600; }
.pm-hero { background: linear-gradient(155deg, #161621 0%, #0E0E14 100%); border: 1px solid rgba(255, 255, 255, 0.1); border-radius: 18px; padding: 15px; display: flex; flex-direction: column; gap: 12px; }
.pm-hero-top { display: flex; align-items: flex-start; justify-content: space-between; gap: 10px; }
.pm-hero-main { display: flex; flex-direction: column; gap: 4px; }
.pm-hero-r { display: flex; flex-direction: column; align-items: flex-end; gap: 4px; }
.pm-kicker { font-size: 11px; color: #8E95A8; }
.pm-big { font-size: 26px; font-weight: 700; color: #F4F6FA; line-height: 1.1; }
.pm-comm { font-size: 20px; font-weight: 700; color: #E06478; line-height: 1.15; }
.pm-tag-muted { padding: 4px 8px; border-radius: 8px; background: rgba(255, 255, 255, 0.05); font-size: 10.5px; color: #8E95A8; }
.pm-stat-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px; padding-top: 10px; border-top: 1px solid rgba(255, 255, 255, 0.08); }
.pm-stat { display: flex; align-items: baseline; justify-content: space-between; padding: 6px 10px; border-radius: 10px; background: rgba(255, 255, 255, 0.025); }
.pm-stat-k { font-size: 11px; color: #8E95A8; }
.pm-stat-v { font-size: 12.5px; font-weight: 600; color: #E5E8F0; }
.pm-scope-tip { font-size: 11px; color: #8E95A8; }
.pm-tabs { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 6px; padding: 4px; border-radius: 12px; background: #0F0F14; border: 1px solid rgba(255, 255, 255, 0.08); }
.pm-tab { text-align: center; padding: 8px 0; border-radius: 9px; font-size: 12.5px; color: #9DA4B8; }
.pm-tab-on { background: #E5E8F0; color: #0B0B10; font-weight: 600; }
.pm-sub-tabs { display: flex; gap: 8px; }
.pm-sub-tab { padding: 5px 12px; border-radius: 999px; font-size: 12px; color: #9DA4B8; background: rgba(255, 255, 255, 0.04); border: 1px solid rgba(255, 255, 255, 0.08); }
.pm-sub-tab-on { background: rgba(196, 37, 61, 0.18); border-color: rgba(196, 37, 61, 0.5); color: #F4F6FA; font-weight: 600; }
.pm-empty { padding: 40px 16px; text-align: center; font-size: 13px; color: #7D8498; background: #0F0F14; border-radius: 16px; border: 1px solid rgba(255, 255, 255, 0.07); }
.pm-list { display: flex; flex-direction: column; gap: 10px; }
.pm-card { background: #0F0F14; border: 1px solid rgba(255, 255, 255, 0.08); border-radius: 16px; padding: 13px 14px; display: flex; flex-direction: column; gap: 10px; }
.pm-card-top { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.pm-card-tl { display: flex; align-items: center; gap: 7px; min-width: 0; }
.pm-card-name { font-size: 14px; font-weight: 600; color: #F4F6FA; }
.pm-badge { padding: 1px 6px; border-radius: 6px; background: rgba(255, 255, 255, 0.06); font-size: 10.5px; color: #9DA4B8; }
.pm-go { font-size: 11px; color: #CFD6E6; flex-shrink: 0; }
.pm-card-nums { display: flex; align-items: center; gap: 18px; }
.pm-num-cell { display: flex; flex-direction: column; gap: 2px; }
.pm-num-k { font-size: 10.5px; color: #7D8498; }
.pm-num-v { font-size: 15px; font-weight: 600; color: #E5E8F0; }
.pm-num-hi { color: #F4F6FA; font-weight: 700; }
.pm-val-crimson { color: #E06478; }
.pm-staff-row { background: #0F0F14; border: 1px solid rgba(255, 255, 255, 0.08); border-radius: 14px; padding: 12px 14px; display: flex; align-items: center; justify-content: space-between; gap: 10px; }
.pm-staff-l { display: flex; align-items: center; gap: 10px; min-width: 0; flex: 1; }
.pm-rank { width: 22px; height: 22px; border-radius: 50%; background: rgba(255, 255, 255, 0.06); color: #9DA4B8; font-size: 11px; font-weight: 700; display: flex; align-items: center; justify-content: center; flex-shrink: 0; }
.pm-rank-1 { background: #C4253D; color: #F4F6FA; }
.pm-rank-top { background: rgba(229, 232, 240, 0.16); color: #F4F6FA; }
.pm-staff-info { display: flex; flex-direction: column; gap: 3px; min-width: 0; }
.pm-name-line { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }
.pm-meta { font-size: 11px; color: #7D8498; }
.pm-staff-r { display: flex; flex-direction: column; align-items: flex-end; gap: 2px; flex-shrink: 0; }
.pm-comm-s { font-size: 11px; color: #E06478; }
.pm-comm-xs { font-size: 10.5px; color: #E06478; }
.pm-tree { display: flex; flex-direction: column; gap: 8px; }
.pm-dept-wrap { display: flex; flex-direction: column; gap: 6px; }
.pm-dept-card { background: #0F0F14; border: 1px solid rgba(255, 255, 255, 0.08); border-radius: 14px; padding: 11px 13px; display: flex; align-items: center; justify-content: space-between; gap: 10px; }
.pm-dept-l { display: flex; align-items: center; gap: 8px; min-width: 0; }
.pm-dept-arrow { font-size: 12px; color: #9DA4B8; width: 14px; text-align: center; }
.pm-dept-info { display: flex; flex-direction: column; gap: 2px; }
.pm-dept-name { font-size: 13.5px; font-weight: 600; color: #F4F6FA; }
.pm-dept-r { display: flex; flex-direction: column; align-items: flex-end; gap: 2px; flex-shrink: 0; }
.pm-dept-members { margin-left: 16px; display: flex; flex-direction: column; gap: 5px; }
.pm-member-row { padding: 9px 12px; border-radius: 11px; background: rgba(255, 255, 255, 0.03); border: 1px solid rgba(255, 255, 255, 0.06); display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.pm-member-l { display: flex; flex-direction: column; gap: 2px; }
.pm-member-name { font-size: 12.5px; font-weight: 500; color: #E5E8F0; }
.pm-member-r { display: flex; flex-direction: column; align-items: flex-end; gap: 1px; }
.pm-member-amt { font-size: 13px; font-weight: 600; color: #F4F6FA; }
.pm-mask { position: fixed; inset: 0; z-index: 60; display: flex; align-items: flex-end; justify-content: center; }
.pm-mask-top { z-index: 80; }
.pm-backdrop { position: absolute; inset: 0; background: rgba(0, 0, 0, 0.72); }
.pm-sheet { position: relative; z-index: 1; width: 100%; height: 78vh; background: #0C0C12; border-top-left-radius: 20px; border-top-right-radius: 20px; border-top: 1px solid rgba(255, 255, 255, 0.12); display: flex; flex-direction: column; overflow: hidden; }
.pm-sheet-head { padding: 14px 16px; border-bottom: 1px solid rgba(255, 255, 255, 0.08); display: flex; align-items: center; gap: 10px; flex-shrink: 0; }
.pm-sheet-back { width: 32px; height: 32px; border-radius: 50%; background: rgba(255, 255, 255, 0.08); display: flex; align-items: center; justify-content: center; font-size: 19px; color: #F4F6FA; flex-shrink: 0; }
.pm-sheet-tw { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.pm-sheet-t { font-size: 15px; font-weight: 600; color: #F4F6FA; }
.pm-sheet-s { font-size: 11.5px; color: #9DA4B8; }
.pm-sheet-tabs { display: flex; gap: 8px; padding: 10px 14px 0; flex-shrink: 0; }
.pm-stab { padding: 6px 14px; border-radius: 999px; font-size: 12px; color: #9DA4B8; background: rgba(255, 255, 255, 0.04); border: 1px solid rgba(255, 255, 255, 0.08); }
.pm-stab-on { background: #E5E8F0; color: #0B0B10; font-weight: 600; }
.pm-sheet-scroll { flex: 1; width: 100%; }
.pm-sheet-body { padding: 12px 14px 28px; display: flex; flex-direction: column; gap: 8px; }
.pm-line, .pm-ord-card { padding: 11px 12px; border-radius: 12px; background: #13131B; border: 1px solid rgba(255, 255, 255, 0.07); display: flex; flex-direction: column; gap: 5px; }
.pm-line-top { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.pm-line-name { font-size: 13px; font-weight: 600; color: #F4F6FA; }
.pm-line-q { font-size: 12px; color: #9DA4B8; }
.pm-line-amt { font-size: 13.5px; font-weight: 700; color: #F4F6FA; }
.pm-line-meta { display: flex; align-items: center; justify-content: space-between; gap: 8px; font-size: 11px; color: #8E95A8; }
.pm-ord-summary { padding: 12px; border-radius: 12px; background: #13131B; border: 1px solid rgba(255, 255, 255, 0.08); display: flex; flex-direction: column; gap: 6px; }
.pm-os-row { display: flex; justify-content: space-between; font-size: 12.5px; }
.pm-os-k { color: #8E95A8; }
.pm-os-v { color: #F4F6FA; font-weight: 600; }
.pm-batch-box { padding: 11px 12px; border-radius: 12px; background: #121219; border: 1px solid rgba(255, 255, 255, 0.06); display: flex; flex-direction: column; gap: 6px; }
.pm-batch-t { font-size: 11px; color: #8E95A8; }
.pm-bitem { display: flex; justify-content: space-between; font-size: 12.5px; color: #E5E8F0; }
.pm-bitem-n { color: #D2D8E8; }
.pm-bitem-a { color: #F4F6FA; font-weight: 600; }
</style>
