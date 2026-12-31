<script setup lang="ts">
// 1.4.0 Slice 5 · #14 优惠汇总表（sub-report 分包，0 占主包体积）
// 顶部总览：优惠总额、礼券核销张数、礼券核销拉动消费总额；
// Tab「折扣」：实体/代金券优惠（标来源）、折扣优惠、抹零优惠，点订单看详情；
// Tab「礼券」：子切「发券（会员搜索 + 点看已核销/未核销明细）」与「核销（按订单展示 + 点看订单详情）」
import { computed, ref } from 'vue'
import { onLoad, onShow } from '@dcloudio/uni-app'
import { me } from '@/utils/session'
import { isMoneyMasked } from '@/utils/devicePrefs'
import { getOrder } from '@/api/bar/tables'
import {
  getDiscountReport,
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
  type DiscountReportResp,
  type DiscountCouponMemberRow,
  type ReportOrderDetailResp,
} from '../api/report'

const MODULE_IDS = ['rpt_discount']

type DatePreset = 'today' | 'yesterday' | 'week7' | 'month' | 'custom'
type MainTab = 'discount' | 'coupon'
type DiscountBucket = 'all' | 'voucher' | 'discount' | 'wipe'
type CouponSubTab = 'issue' | 'redeem'
type MemberCouponTab = 'used' | 'unused'

const DATE_PRESETS: { id: DatePreset; label: string }[] = [
  { id: 'today', label: '今日' },
  { id: 'yesterday', label: '昨日' },
  { id: 'week7', label: '近7天' },
  { id: 'month', label: '本月' },
]

const BUCKETS: { id: DiscountBucket; label: string }[] = [
  { id: 'all', label: '全部' },
  { id: 'voucher', label: '实体/代金券' },
  { id: 'discount', label: '折扣优惠' },
  { id: 'wipe', label: '抹零/减免' },
]

const MAIN_TABS: { id: MainTab; label: string }[] = [
  { id: 'discount', label: '折扣' },
  { id: 'coupon', label: '礼券' },
]

const COUPON_SUB_TABS: { id: CouponSubTab; label: string }[] = [
  { id: 'issue', label: '发券' },
  { id: 'redeem', label: '验券' },
]

const MEMBER_COUPON_TABS: { id: MemberCouponTab; label: string }[] = [
  { id: 'used', label: '已验券' },
  { id: 'unused', label: '未验券/其他' },
]

const loading = ref(false)
const errMsg = ref('')
const data = ref<DiscountReportResp | null>(null)
const todayStr = ref('')
const preset = ref<DatePreset>('today')
const fromDate = ref('')
const toDate = ref('')
const keyword = ref('')

const mainTab = ref<MainTab>('discount')
const bucketTab = ref<DiscountBucket>('all')
const couponSubTab = ref<CouponSubTab>('issue')

// 弹层：会员发券明细（已核销/未核销） & 订单详情穿透
const activeMember = ref<DiscountCouponMemberRow | null>(null)
const memberCouponTab = ref<MemberCouponTab>('used')
const orderModalId = ref<number>(0)
const orderDetail = ref<ReportOrderDetailResp | null>(null)
const orderDetailLoading = ref(false)
const orderDetailErr = ref('')

const accessDenied = computed(() => me.loaded && !hasReportPerm(MODULE_IDS))
const effectiveToday = computed(() => todayStr.value || (data.value && data.value.today) || bizTodayYmd())
const maxRangeDays = computed<number>(() => (data.value && data.value.maxRangeDays && data.value.maxRangeDays > 0 ? data.value.maxRangeDays : 366))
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

function money(fen: number | null | undefined, signed = false): string {
  if (isMoneyMasked.value) return '••••'
  return fmtFen(fen, signed)
}

function toast(title: string) {
  uni.showToast({ title, icon: 'none', duration: 2200 })
}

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
    activeMember.value = null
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
    const res = await getDiscountReport({
      fromDate: qFrom || fromDate.value || undefined,
      toDate: qTo || toDate.value || undefined,
      keyword: keyword.value.trim() || undefined,
    })
    if (seq !== reqSeq) return
    data.value = res
    if (res && res.today) todayStr.value = res.today
    if (res && res.fromDate) fromDate.value = res.fromDate
    if (res && res.toDate) toDate.value = res.toDate
    if (res && res.today && res.fromDate && res.toDate) {
      alignPreset(res.today, res.fromDate, res.toDate)
    }
    if (activeMember.value) {
      const fresh = (res.issuedMembers || []).find((m) =>
        (activeMember.value!.cardId && m.cardId === activeMember.value!.cardId)
        || (m.phone === activeMember.value!.phone && m.memberName === activeMember.value!.memberName),
      )
      activeMember.value = fresh || null
    }
  } catch (e: any) {
    if (seq !== reqSeq) return
    const msg = (e && (e.msg || e.message)) || '优惠汇总表加载失败，请重试'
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

function onKeywordInput(e: any) {
  keyword.value = String((e && e.detail && e.detail.value) || '')
}

function searchMembers() {
  fetchReport()
}

function clearKeyword() {
  keyword.value = ''
  fetchReport()
}

function openMemberModal(m: DiscountCouponMemberRow) {
  activeMember.value = m
  memberCouponTab.value = m.usedCoupons && m.usedCoupons.length > 0 ? 'used' : 'unused'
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

function fmtShortDt(raw: any): string {
  if (!raw) return ''
  const p = (n: number) => String(n).padStart(2, '0')
  if (Array.isArray(raw) && raw.length >= 5) {
    return `${p(Number(raw[1]))}-${p(Number(raw[2]))} ${p(Number(raw[3]))}:${p(Number(raw[4]))}`
  }
  if (typeof raw === 'string' && raw.length >= 16) return raw.slice(5, 16).replace('T', ' ')
  const d = new Date(Number(raw))
  if (Number.isNaN(d.getTime())) return ''
  return `${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`
}

const showVoucherBucket = computed(() => bucketTab.value === 'all' || bucketTab.value === 'voucher')
const showDiscountBucket = computed(() => bucketTab.value === 'all' || bucketTab.value === 'discount')
const showWipeBucket = computed(() => bucketTab.value === 'all' || bucketTab.value === 'wipe')

function couponSubCount(id: CouponSubTab): number {
  if (!data.value) return 0
  return id === 'issue' ? (data.value.couponIssuedCount || 0) : (data.value.couponRedeemCount || 0)
}

function memberCouponCount(id: MemberCouponTab): number {
  if (!activeMember.value) return 0
  return id === 'used' ? (activeMember.value.usedCoupons || []).length : (activeMember.value.unusedCoupons || []).length
}

const hasAnyDiscountRow = computed(() => {
  if (!data.value) return false
  const v = showVoucherBucket.value ? (data.value.voucherItems || []).length : 0
  const d = showDiscountBucket.value ? (data.value.discountItems || []).length : 0
  const w = showWipeBucket.value ? (data.value.wipeItems || []).length : 0
  return v + d + w > 0
})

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
  <view class="dc-page" data-qa="report-discount-page">
    <!-- 顶部栏 -->
    <view class="dc-head" :style="'padding-top:' + headPad + 'px;padding-right:' + Math.max(16, capRight) + 'px;'">
      <view class="dc-head-l">
        <view class="dc-back" data-qa="discount-back" @click="goBack">‹</view>
        <view class="dc-title-wrap">
          <text class="dc-title">优惠汇总表</text>
          <text class="dc-sub dc-mono">{{ (data && data.bizPeriodLabel) || '折扣让利 · 代金券 · 礼券发核' }}</text>
        </view>
      </view>
    </view>

    <!-- 日期筛选 -->
    <view v-if="!accessDenied" class="dc-filter">
      <view class="dc-pills">
        <view
          v-for="p in DATE_PRESETS"
          :key="p.id"
          class="dc-pill"
          :class="preset === p.id ? 'dc-pill-on' : ''"
          :data-qa="'discount-preset-' + p.id"
          @click="pickPreset(p.id)"
        >{{ p.label }}</view>
      </view>
      <view class="dc-date-row dc-mono">
        <picker mode="date" :value="fromDate || effectiveToday" :end="effectiveToday" @change="onPickFrom">
          <view class="dc-date-chip" data-qa="discount-pick-from">{{ fromDate || effectiveToday }}</view>
        </picker>
        <text class="dc-sep">至</text>
        <picker mode="date" :value="toDate || effectiveToday" :end="effectiveToday" @change="onPickTo">
          <view class="dc-date-chip" data-qa="discount-pick-to">{{ toDate || effectiveToday }}</view>
        </picker>
      </view>
    </view>

    <scroll-view scroll-y enhanced :show-scrollbar="false" class="dc-scroll" style="height:0;min-height:0;">
      <view class="dc-body">
        <view v-if="accessDenied" class="dc-denied" data-qa="discount-denied">
          <text class="dc-denied-t">暂无优惠汇总表查看权限</text>
          <text class="dc-denied-d">当前职位未开启优惠汇总表查看权限，或当前设备处于公共收银锁屏态</text>
          <view class="dc-denied-btn" @click="goBack">返回上一页</view>
        </view>
        <view v-else-if="loading && !data" class="dc-state">正在汇总优惠与礼券记录…</view>
        <view v-else-if="errMsg && !data" class="dc-state dc-state-err" @click="fetchReport()">
          <text>{{ errMsg }}</text>
          <text class="dc-retry">点击重试</text>
        </view>

        <template v-else-if="data">
          <view v-if="errMsg" class="dc-err-bar" @click="fetchReport()">
            <text>{{ errMsg }} · 点击重试</text>
          </view>

          <!-- 顶部总览 Hero 卡：优惠总额 / 礼券核销张数 / 礼券核销拉动消费总额 -->
          <view class="dc-hero" data-qa="discount-summary-card">
            <view class="dc-hero-top">
              <view class="dc-hero-main">
                <text class="dc-kicker">优惠总额（实体/代金券 + 折扣 + 抹零）</text>
                <text class="dc-big dc-mono" data-qa="discount-total-amt">{{ money(data.totalDiscountAmount) }}</text>
              </view>
              <view class="dc-hero-r dc-mono">
                <text class="dc-kicker">礼券验券</text>
                <text class="dc-hero-cnt" data-qa="discount-redeem-cnt">{{ data.couponRedeemCount }} 张</text>
              </view>
            </view>

            <view class="dc-hero-grid dc-mono">
              <view class="dc-hcell">
                <text class="dc-hk">礼券拉动消费总额</text>
                <text class="dc-hv dc-hv-hi" data-qa="discount-driven-consume">{{ orderAmtMasked ? '--' : money(data.couponDrivenConsumeAmount) }}</text>
              </view>
              <view class="dc-hcell">
                <text class="dc-hk">实体/代金券</text>
                <text class="dc-hv" data-qa="discount-voucher-total">{{ money(data.voucherTotal) }}</text>
              </view>
              <view class="dc-hcell">
                <text class="dc-hk">折扣优惠</text>
                <text class="dc-hv" data-qa="discount-disc-total">{{ money(data.discountTotal) }}</text>
              </view>
              <view class="dc-hcell">
                <text class="dc-hk">抹零/减免</text>
                <text class="dc-hv" data-qa="discount-wipe-total">{{ money(data.wipeTotal) }}</text>
              </view>
            </view>

            <!-- 1.5.3 #6：首屏直出礼券发券/充值赠券统计，点击直达「礼券 → 发券」明细 -->
            <view
              class="dc-hero-issue dc-mono"
              data-qa="discount-hero-issued"
              @click="mainTab = 'coupon'; couponSubTab = 'issue'"
            >
              <text class="dc-hi-k">发券共 {{ data.couponIssuedCount || 0 }} 张（充值赠券 {{ data.couponIssuedTopupCount || 0 }} · 手工 {{ data.couponIssuedManualCount || 0 }}）</text>
              <text class="dc-hi-go">明细 ›</text>
            </view>
          </view>

          <!-- 一级 Tab：折扣 / 礼券 -->
          <view class="dc-tabs">
            <view
              v-for="mt in MAIN_TABS"
              :key="mt.id"
              class="dc-tab"
              :class="mainTab === mt.id ? 'dc-tab-on' : ''"
              :data-qa="'discount-tab-' + mt.id"
              @click="mainTab = mt.id"
            >{{ mt.label }}</view>
          </view>

          <!-- Tab 1：折扣 -->
          <template v-if="mainTab === 'discount'">
            <view class="dc-sub-pills">
              <view
                v-for="bk in BUCKETS"
                :key="bk.id"
                class="dc-sp"
                :class="bucketTab === bk.id ? 'dc-sp-on' : ''"
                :data-qa="'discount-bucket-' + bk.id"
                @click="bucketTab = bk.id"
              >{{ bk.label }}</view>
            </view>

            <view v-if="!hasAnyDiscountRow" class="dc-empty" data-qa="discount-empty-disc">该时间段暂无此类优惠记录</view>

            <template v-else>
              <!-- 分组 1：实体 / 代金券优惠 -->
              <view v-if="showVoucherBucket && data.voucherItems && data.voucherItems.length" class="dc-group" data-qa="discount-group-voucher">
                <view class="dc-group-head">
                  <text class="dc-group-t">实体 / 代金券优惠</text>
                  <text class="dc-group-v dc-mono">{{ money(data.voucherTotal) }}</text>
                </view>
                <view
                  v-for="(it, idx) in data.voucherItems"
                  :key="'v-' + idx"
                  class="dc-row"
                  @click="openOrderDetail(it.orderId)"
                >
                  <view class="dc-row-l">
                    <view class="dc-row-top">
                      <text class="dc-src-tag">{{ it.sourceTag }}</text>
                      <text class="dc-scheme">{{ it.schemeName }}</text>
                    </view>
                    <text class="dc-meta dc-mono">{{ fmtTableLabel(it.tableNo) }} · #{{ it.orderNo }} · {{ it.bizDate }} {{ fmtTimeHm(it.operatedAt) }}</text>
                  </view>
                  <view class="dc-row-r dc-mono">
                    <text class="dc-amt" :class="it.amount < 0 ? 'dc-amt-neg' : ''">{{ money(it.amount, it.reversed) }}</text>
                    <text class="dc-go">订单 ›</text>
                  </view>
                </view>
              </view>

              <!-- 分组 2：折扣优惠 -->
              <view v-if="showDiscountBucket && data.discountItems && data.discountItems.length" class="dc-group" data-qa="discount-group-disc">
                <view class="dc-group-head">
                  <text class="dc-group-t">折扣优惠（手动打折 / 活动 / 会员价）</text>
                  <text class="dc-group-v dc-mono">{{ money(data.discountTotal) }}</text>
                </view>
                <view
                  v-for="(it, idx) in data.discountItems"
                  :key="'d-' + idx"
                  class="dc-row"
                  @click="openOrderDetail(it.orderId)"
                >
                  <view class="dc-row-l">
                    <view class="dc-row-top">
                      <text class="dc-src-tag">{{ it.sourceTag }}</text>
                      <text class="dc-scheme">{{ it.schemeName }}</text>
                    </view>
                    <text class="dc-meta dc-mono">{{ fmtTableLabel(it.tableNo) }} · #{{ it.orderNo }} · {{ it.bizDate }} {{ fmtTimeHm(it.operatedAt) }}</text>
                  </view>
                  <view class="dc-row-r dc-mono">
                    <text class="dc-amt" :class="it.amount < 0 ? 'dc-amt-neg' : ''">{{ money(it.amount, it.reversed) }}</text>
                    <text class="dc-go">订单 ›</text>
                  </view>
                </view>
              </view>

              <!-- 分组 3：抹零 / 手动减免优惠 -->
              <view v-if="showWipeBucket && data.wipeItems && data.wipeItems.length" class="dc-group" data-qa="discount-group-wipe">
                <view class="dc-group-head">
                  <text class="dc-group-t">抹零优惠（手动减免 / 自动与手动抹零）</text>
                  <text class="dc-group-v dc-mono">{{ money(data.wipeTotal) }}</text>
                </view>
                <view
                  v-for="(it, idx) in data.wipeItems"
                  :key="'w-' + idx"
                  class="dc-row"
                  @click="openOrderDetail(it.orderId)"
                >
                  <view class="dc-row-l">
                    <view class="dc-row-top">
                      <text class="dc-src-tag">{{ it.sourceTag }}</text>
                      <text class="dc-scheme">{{ it.schemeName }}</text>
                    </view>
                    <text class="dc-meta dc-mono">{{ fmtTableLabel(it.tableNo) }} · #{{ it.orderNo }} · {{ it.bizDate }} {{ fmtTimeHm(it.operatedAt) }}</text>
                  </view>
                  <view class="dc-row-r dc-mono">
                    <text class="dc-amt" :class="it.amount < 0 ? 'dc-amt-neg' : ''">{{ money(it.amount, it.reversed) }}</text>
                    <text class="dc-go">订单 ›</text>
                  </view>
                </view>
              </view>
            </template>
          </template>

          <!-- Tab 2：礼券（子切：发券 / 核销） -->
          <template v-else>
            <view class="dc-sub-pills">
              <view
                v-for="ct in COUPON_SUB_TABS"
                :key="ct.id"
                class="dc-sp"
                :class="couponSubTab === ct.id ? 'dc-sp-on' : ''"
                :data-qa="'discount-coupon-' + ct.id"
                @click="couponSubTab = ct.id"
              >{{ ct.label }} ({{ couponSubCount(ct.id) }} 张)</view>
            </view>

            <!-- 子切 2a：发券 -->
            <template v-if="couponSubTab === 'issue'">
              <view class="dc-search-bar">
                <input
                  class="dc-search-in"
                  :value="keyword"
                  :placeholder="data.phoneMasked ? '搜会员姓名或手机后 4 位' : '搜会员姓名或手机号'"
                  placeholder-style="color:#6F768A;"
                  confirm-type="search"
                  @input="onKeywordInput"
                  @confirm="searchMembers"
                />
                <view v-if="keyword" class="dc-search-clr" @click="clearKeyword">清空</view>
                <view class="dc-search-btn" data-qa="discount-search-btn" @click="searchMembers">筛选</view>
              </view>

              <view class="dc-issue-stat dc-mono">
                <text>共发 {{ data.couponIssuedCount }} 张</text>
                <text>充值赠券 {{ data.couponIssuedTopupCount }} 张 · 手动发券 {{ data.couponIssuedManualCount }} 张</text>
              </view>

              <view v-if="!data.issuedMembers || !data.issuedMembers.length" class="dc-empty" data-qa="discount-empty-issue">该时间段暂无发券记录</view>
              <view v-else class="dc-list">
                <view
                  v-for="(mb, idx) in data.issuedMembers"
                  :key="mb.cardId || idx"
                  class="dc-mcard"
                  :data-qa="'discount-member-' + (mb.cardId || idx)"
                  @click="openMemberModal(mb)"
                >
                  <view class="dc-mcard-top">
                    <view class="dc-mcard-l">
                      <text class="dc-mname">{{ mb.memberName }}</text>
                      <text class="dc-mphone dc-mono">{{ mb.phone || '无手机号' }}</text>
                    </view>
                    <text class="dc-go">券明细 ›</text>
                  </view>
                  <view class="dc-mcard-tags dc-mono">
                    <text class="dc-mtag">共发 {{ mb.issuedCount }} 张</text>
                    <text class="dc-mtag">充值赠 {{ mb.topupIssuedCount }} · 手发 {{ mb.manualIssuedCount }}</text>
                    <text class="dc-mtag dc-mtag-hi">已核 {{ mb.usedCount }} · 未核 {{ mb.unusedCount }}</text>
                  </view>
                </view>
              </view>
            </template>

            <!-- 子切 2b：核销 -->
            <template v-else>
              <view v-if="!data.redeemedOrders || !data.redeemedOrders.length" class="dc-empty" data-qa="discount-empty-redeem">该时间段暂无礼券验券记录</view>
              <view v-else class="dc-list">
                <view
                  v-for="(ord, idx) in data.redeemedOrders"
                  :key="ord.orderId || idx"
                  class="dc-rcard"
                  :data-qa="'discount-redeem-ord-' + (ord.orderId || idx)"
                  @click="openOrderDetail(ord.orderId)"
                >
                  <view class="dc-mcard-top">
                    <view class="dc-mcard-l dc-mono">
                      <text class="dc-mname">{{ fmtTableLabel(ord.tableNo) }} · #{{ ord.orderNo }}</text>
                      <text class="dc-badge">{{ ord.couponCount }} 张</text>
                    </view>
                    <text class="dc-go">订单详情 ›</text>
                  </view>
                  <view class="dc-rcard-mid dc-mono">
                    <text class="dc-meta">会员：{{ ord.memberName || '会员' }} {{ ord.phone }}</text>
                    <text class="dc-rc-consume">拉动消费 {{ orderAmtMasked ? '--' : money(ord.orderConsumeAmount) }}</text>
                  </view>
                  <view class="dc-rc-chips">
                    <text v-for="cp in ord.coupons" :key="cp.couponId" class="dc-rc-chip dc-mono">
                      {{ cp.couponTypeText }} · {{ cp.couponName }}<text v-if="cp.couponType === 2 && cp.usedDiscountAmount > 0">（抵 {{ money(cp.usedDiscountAmount) }}）</text>
                    </text>
                  </view>
                </view>
              </view>
            </template>
          </template>
        </template>
      </view>
    </scroll-view>

    <!-- 弹层 1：会员发券明细（已核销 / 未核销） -->
    <view v-if="!accessDenied && activeMember" class="dc-mask">
      <view class="dc-backdrop" @click="activeMember = null" @touchmove.stop.prevent></view>
      <view class="dc-sheet" data-qa="discount-member-modal">
        <view class="dc-sheet-head">
          <view class="dc-sheet-back" @click="activeMember = null">‹</view>
          <view class="dc-sheet-tw">
            <text class="dc-sheet-t">{{ activeMember.memberName }} · 礼券明细</text>
            <text class="dc-sheet-s dc-mono">{{ activeMember.phone || '无手机号' }} · 共 {{ activeMember.issuedCount }} 张</text>
          </view>
        </view>
        <view class="dc-sheet-tabs">
          <view
            v-for="mct in MEMBER_COUPON_TABS"
            :key="mct.id"
            class="dc-stab"
            :class="memberCouponTab === mct.id ? 'dc-stab-on' : ''"
            @click="memberCouponTab = mct.id"
          >{{ mct.label }} ({{ memberCouponCount(mct.id) }})</view>
        </view>
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="dc-sheet-scroll" style="height:0;min-height:0;">
          <view class="dc-sheet-body">
            <template v-if="memberCouponTab === 'used'">
              <view v-if="!activeMember.usedCoupons.length" class="dc-empty-in">暂无已验礼券</view>
              <view
                v-for="cp in activeMember.usedCoupons"
                :key="cp.couponId"
                class="dc-cp-row"
                @click="openOrderDetail(cp.usedOrderId)"
              >
                <view class="dc-cp-top">
                  <text class="dc-cp-name">{{ cp.couponName }}</text>
                  <text class="dc-cp-st dc-st-used">{{ cp.statusText }}</text>
                </view>
                <view class="dc-cp-meta dc-mono">
                  <text>{{ cp.couponTypeText }} · {{ cp.issueSourceText }} · 券码 {{ cp.code }}</text>
                </view>
                <view class="dc-cp-meta dc-mono">
                  <text>验券于 {{ fmtShortDt(cp.usedAt) }} · 单号 #{{ cp.usedOrderNo }}</text>
                  <text v-if="cp.couponType === 2 && cp.usedDiscountAmount > 0" class="dc-amt-inline">抵 {{ money(cp.usedDiscountAmount) }}</text>
                </view>
              </view>
            </template>
            <template v-else>
              <view v-if="!activeMember.unusedCoupons.length" class="dc-empty-in">暂无未验礼券</view>
              <view v-for="cp in activeMember.unusedCoupons" :key="cp.couponId" class="dc-cp-row">
                <view class="dc-cp-top">
                  <text class="dc-cp-name">{{ cp.couponName }}</text>
                  <text class="dc-cp-st">{{ cp.statusText }}</text>
                </view>
                <view class="dc-cp-meta dc-mono">
                  <text>{{ cp.couponTypeText }} · {{ cp.issueSourceText }} · 券码 {{ cp.code }}</text>
                </view>
                <view class="dc-cp-meta dc-mono">
                  <text>发券 {{ fmtShortDt(cp.issuedAt) }}{{ cp.expireDate ? (' · 有效期至 ' + cp.expireDate) : '' }}</text>
                </view>
              </view>
            </template>
          </view>
        </scroll-view>
      </view>
    </view>

    <!-- 弹层 2：订单详情穿透（/bar/order/get） -->
    <view v-if="!accessDenied && orderModalId > 0" class="dc-mask dc-mask-top">
      <view class="dc-backdrop" @click="closeOrderModal" @touchmove.stop.prevent></view>
      <view class="dc-sheet" data-qa="discount-order-modal">
        <view class="dc-sheet-head">
          <view class="dc-sheet-back" @click="closeOrderModal">‹</view>
          <view class="dc-sheet-tw">
            <text class="dc-sheet-t">订单详情 #{{ String(orderModalId % 100000).padStart(5, '0') }}</text>
            <text class="dc-sheet-s dc-mono" v-if="orderDetail">{{ fmtTableLabel(orderDetail.tableNo) }} · {{ orderStatusText(orderDetail.status) }}</text>
          </view>
        </view>
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="dc-sheet-scroll" style="height:0;min-height:0;">
          <view class="dc-sheet-body">
            <view v-if="orderDetailLoading" class="dc-state">正在加载订单详情…</view>
            <view v-else-if="orderDetailErr" class="dc-state dc-state-err" @click="openOrderDetail(orderModalId)">{{ orderDetailErr }}</view>
            <template v-else-if="orderDetail">
              <view class="dc-ord-summary dc-mono">
                <view class="dc-os-row"><text class="dc-os-k">消费原价</text><text class="dc-os-v">{{ orderDetail.amountMasked ? '--' : money(orderDetail.amount) }}</text></view>
                <view class="dc-os-row"><text class="dc-os-k">应收金额</text><text class="dc-os-v">{{ orderDetail.amountMasked ? '--' : money(orderDetail.payable != null ? orderDetail.payable : orderDetail.amount) }}</text></view>
                <view class="dc-os-row"><text class="dc-os-k">营销人员</text><text class="dc-os-v">{{ orderDetail.staffName || '自来客' }}</text></view>
              </view>
              <view v-for="(b, bi) in visibleOrderBatches(orderDetail)" :key="b.id || bi" class="dc-batch-box">
                <text class="dc-batch-t dc-mono">第 {{ bi + 1 }} 轮 · {{ b.orderedByName || (b.selfOrder ? '客人自助' : '员工') }} · {{ fmtTimeHm(b.orderedAt) }}{{ b.prepayPending ? ' · 待付' : '' }}</text>
                <view v-for="(it, ii) in visibleBatchItems(b)" :key="it.id || ii" class="dc-bitem dc-mono">
                  <text class="dc-bitem-n">{{ it.productName }} {{ fmtOrderItemQty(it) }}</text>
                  <text class="dc-bitem-a">{{ orderDetail.amountMasked ? '--' : money(it.amount) }}</text>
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
.dc-page { width: 100%; height: 100vh; background: #060609; color: #F4F6FA; display: flex; flex-direction: column; overflow: hidden; box-sizing: border-box; }
.dc-mono { font-family: "Outfit", -apple-system, BlinkMacSystemFont, "PingFang SC", sans-serif; font-variant-numeric: tabular-nums; }
.dc-head { padding: 14px 16px 10px; background: #0B0B10; border-bottom: 1px solid rgba(255, 255, 255, 0.07); flex-shrink: 0; }
.dc-head-l { display: flex; align-items: center; gap: 10px; }
.dc-back { width: 34px; height: 34px; border-radius: 50%; background: rgba(255, 255, 255, 0.07); border: 1px solid rgba(255, 255, 255, 0.1); display: flex; align-items: center; justify-content: center; font-size: 20px; color: #F4F6FA; flex-shrink: 0; }
.dc-title-wrap { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.dc-title { font-size: 16px; font-weight: 600; color: #F4F6FA; }
.dc-sub { font-size: 11px; color: #8E95A8; }
.dc-filter { padding: 10px 14px; background: #0A0A0F; border-bottom: 1px solid rgba(255, 255, 255, 0.06); display: flex; flex-direction: column; gap: 8px; flex-shrink: 0; }
.dc-pills { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }
.dc-pill { padding: 5px 11px; border-radius: 999px; font-size: 12px; color: #9DA4B8; background: rgba(255, 255, 255, 0.04); border: 1px solid rgba(255, 255, 255, 0.08); }
.dc-pill-on { background: #E5E8F0; color: #0B0B10; border-color: #E5E8F0; font-weight: 600; }
.dc-date-row { display: flex; align-items: center; gap: 8px; }
.dc-date-chip { padding: 5px 10px; border-radius: 9px; background: #13131A; border: 1px solid rgba(255, 255, 255, 0.1); font-size: 11.5px; color: #E5E8F0; }
.dc-sep { font-size: 11px; color: #6F768A; }
.dc-scroll { flex: 1; width: 100%; }
.dc-body { padding: 12px 14px 36px; display: flex; flex-direction: column; gap: 12px; }
.dc-state { padding: 44px 16px; text-align: center; font-size: 13px; color: #8E95A8; display: flex; flex-direction: column; gap: 8px; }
.dc-state-err { color: #E06478; }
.dc-retry { font-size: 12px; color: #CFD6E6; }
.dc-err-bar { padding: 8px 12px; border-radius: 10px; background: rgba(196, 37, 61, 0.14); border: 1px solid rgba(196, 37, 61, 0.35); font-size: 11.5px; color: #F19AA8; }
.dc-denied { margin-top: 32px; padding: 28px 18px; border-radius: 16px; background: #0F0F14; border: 1px solid rgba(255, 255, 255, 0.08); display: flex; flex-direction: column; align-items: center; gap: 8px; text-align: center; }
.dc-denied-t { font-size: 15px; font-weight: 600; color: #F4F6FA; }
.dc-denied-d { font-size: 12px; color: #8E95A8; line-height: 1.5; }
.dc-denied-btn { margin-top: 8px; padding: 8px 20px; border-radius: 999px; background: #E5E8F0; color: #0B0B10; font-size: 12.5px; font-weight: 600; }
.dc-hero { background: linear-gradient(155deg, #161621 0%, #0E0E14 100%); border: 1px solid rgba(255, 255, 255, 0.1); border-radius: 18px; padding: 15px; display: flex; flex-direction: column; gap: 12px; }
.dc-hero-top { display: flex; align-items: flex-start; justify-content: space-between; gap: 10px; }
.dc-hero-main { display: flex; flex-direction: column; gap: 4px; }
.dc-hero-r { display: flex; flex-direction: column; align-items: flex-end; gap: 4px; }
.dc-kicker { font-size: 11px; color: #8E95A8; }
.dc-big { font-size: 26px; font-weight: 700; color: #E06478; line-height: 1.1; }
.dc-hero-cnt { font-size: 18px; font-weight: 700; color: #F4F6FA; }
.dc-hero-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px; padding-top: 10px; border-top: 1px solid rgba(255, 255, 255, 0.08); }
.dc-hcell { padding: 7px 10px; border-radius: 10px; background: rgba(255, 255, 255, 0.03); display: flex; align-items: baseline; justify-content: space-between; gap: 6px; }
.dc-hk { font-size: 11px; color: #8E95A8; }
.dc-hv { font-size: 13px; font-weight: 600; color: #E5E8F0; }
.dc-hv-hi { color: #F4F6FA; font-weight: 700; }
.dc-hero-issue { margin-top: 2px; padding: 7px 10px; border-radius: 10px; background: rgba(196, 37, 61, 0.1); border: 1px solid rgba(196, 37, 61, 0.25); display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.dc-hi-k { font-size: 11.5px; color: #F3D1D7; }
.dc-hi-go { font-size: 11px; color: #F4F6FA; font-weight: 600; flex-shrink: 0; }
.dc-tabs { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 6px; padding: 4px; border-radius: 12px; background: #0F0F14; border: 1px solid rgba(255, 255, 255, 0.08); }
.dc-tab { text-align: center; padding: 8px 0; border-radius: 9px; font-size: 13px; color: #9DA4B8; }
.dc-tab-on { background: #E5E8F0; color: #0B0B10; font-weight: 600; }
.dc-sub-pills { display: flex; gap: 6px; flex-wrap: wrap; }
.dc-sp { padding: 5px 11px; border-radius: 999px; font-size: 11.5px; color: #9DA4B8; background: rgba(255, 255, 255, 0.04); border: 1px solid rgba(255, 255, 255, 0.08); }
.dc-sp-on { background: rgba(196, 37, 61, 0.18); border-color: rgba(196, 37, 61, 0.5); color: #F4F6FA; font-weight: 600; }
.dc-empty { padding: 40px 16px; text-align: center; font-size: 13px; color: #7D8498; background: #0F0F14; border-radius: 16px; border: 1px solid rgba(255, 255, 255, 0.07); }
.dc-empty-in { padding: 28px 16px; text-align: center; font-size: 12.5px; color: #7D8498; }
.dc-group { background: #0F0F14; border: 1px solid rgba(255, 255, 255, 0.08); border-radius: 16px; overflow: hidden; }
.dc-group-head { padding: 11px 14px; background: rgba(255, 255, 255, 0.03); border-bottom: 1px solid rgba(255, 255, 255, 0.06); display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.dc-group-t { font-size: 12.5px; font-weight: 600; color: #CFD6E6; }
.dc-group-v { font-size: 13px; font-weight: 700; color: #F4F6FA; }
.dc-row { padding: 11px 14px; border-bottom: 1px solid rgba(255, 255, 255, 0.05); display: flex; align-items: center; justify-content: space-between; gap: 10px; }
.dc-row:last-child { border-bottom: none; }
.dc-row-l { display: flex; flex-direction: column; gap: 4px; min-width: 0; flex: 1; }
.dc-row-top { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }
.dc-src-tag { padding: 1px 6px; border-radius: 5px; font-size: 10px; background: rgba(196, 37, 61, 0.16); border: 1px solid rgba(196, 37, 61, 0.35); color: #F19AA8; flex-shrink: 0; }
.dc-scheme { font-size: 13px; font-weight: 500; color: #F4F6FA; }
.dc-meta { font-size: 11px; color: #7D8498; }
.dc-row-r { display: flex; flex-direction: column; align-items: flex-end; gap: 2px; flex-shrink: 0; }
.dc-amt { font-size: 14px; font-weight: 700; color: #E06478; }
.dc-amt-neg { color: #8AB8FF; }
.dc-amt-inline { font-size: 11px; color: #E06478; font-weight: 600; }
.dc-go { font-size: 11px; color: #CFD6E6; }
.dc-search-bar { display: flex; align-items: center; gap: 8px; background: #0F0F14; border: 1px solid rgba(255, 255, 255, 0.1); border-radius: 12px; padding: 6px 10px; }
.dc-search-in { flex: 1; font-size: 13px; color: #F4F6FA; height: 28px; }
.dc-search-clr { font-size: 11.5px; color: #8E95A8; padding: 4px 6px; }
.dc-search-btn { padding: 5px 12px; border-radius: 8px; background: #E5E8F0; color: #0B0B10; font-size: 12px; font-weight: 600; }
.dc-issue-stat { display: flex; align-items: center; justify-content: space-between; font-size: 11.5px; color: #9DA4B8; padding: 0 2px; }
.dc-list { display: flex; flex-direction: column; gap: 10px; }
.dc-mcard, .dc-rcard { background: #0F0F14; border: 1px solid rgba(255, 255, 255, 0.08); border-radius: 15px; padding: 12px 14px; display: flex; flex-direction: column; gap: 8px; }
.dc-mcard-top { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.dc-mcard-l { display: flex; align-items: center; gap: 8px; min-width: 0; }
.dc-mname { font-size: 14px; font-weight: 600; color: #F4F6FA; }
.dc-mphone { font-size: 12px; color: #9DA4B8; }
.dc-badge { padding: 1px 7px; border-radius: 6px; font-size: 10.5px; background: rgba(255, 255, 255, 0.06); color: #CFD6E6; }
.dc-mcard-tags { display: flex; flex-wrap: wrap; gap: 6px; }
.dc-mtag { padding: 3px 8px; border-radius: 7px; background: rgba(255, 255, 255, 0.04); font-size: 11px; color: #9DA4B8; }
.dc-mtag-hi { background: rgba(196, 37, 61, 0.14); color: #F4F6FA; }
.dc-rcard-mid { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.dc-rc-consume { font-size: 12.5px; font-weight: 600; color: #F4F6FA; }
.dc-rc-chips { display: flex; flex-wrap: wrap; gap: 6px; }
.dc-rc-chip { padding: 3px 8px; border-radius: 7px; background: rgba(255, 255, 255, 0.04); border: 1px solid rgba(255, 255, 255, 0.07); font-size: 11px; color: #CFD6E6; }
.dc-mask { position: fixed; inset: 0; z-index: 60; display: flex; align-items: flex-end; justify-content: center; }
.dc-mask-top { z-index: 80; }
.dc-backdrop { position: absolute; inset: 0; background: rgba(0, 0, 0, 0.72); }
.dc-sheet { position: relative; z-index: 1; width: 100%; height: 78vh; background: #0C0C12; border-top-left-radius: 20px; border-top-right-radius: 20px; border-top: 1px solid rgba(255, 255, 255, 0.12); display: flex; flex-direction: column; overflow: hidden; }
.dc-sheet-head { padding: 14px 16px; border-bottom: 1px solid rgba(255, 255, 255, 0.08); display: flex; align-items: center; gap: 10px; flex-shrink: 0; }
.dc-sheet-back { width: 32px; height: 32px; border-radius: 50%; background: rgba(255, 255, 255, 0.08); display: flex; align-items: center; justify-content: center; font-size: 19px; color: #F4F6FA; flex-shrink: 0; }
.dc-sheet-tw { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.dc-sheet-t { font-size: 15px; font-weight: 600; color: #F4F6FA; }
.dc-sheet-s { font-size: 11.5px; color: #9DA4B8; }
.dc-sheet-tabs { display: flex; gap: 8px; padding: 10px 14px 0; flex-shrink: 0; }
.dc-stab { padding: 6px 14px; border-radius: 999px; font-size: 12px; color: #9DA4B8; background: rgba(255, 255, 255, 0.04); border: 1px solid rgba(255, 255, 255, 0.08); }
.dc-stab-on { background: #E5E8F0; color: #0B0B10; font-weight: 600; }
.dc-sheet-scroll { flex: 1; width: 100%; }
.dc-sheet-body { padding: 12px 14px 28px; display: flex; flex-direction: column; gap: 8px; }
.dc-cp-row { padding: 11px 12px; border-radius: 12px; background: #13131B; border: 1px solid rgba(255, 255, 255, 0.07); display: flex; flex-direction: column; gap: 4px; }
.dc-cp-top { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.dc-cp-name { font-size: 13px; font-weight: 600; color: #F4F6FA; }
.dc-cp-st { padding: 2px 7px; border-radius: 6px; font-size: 10.5px; background: rgba(255, 255, 255, 0.07); color: #CFD6E6; }
.dc-st-used { background: rgba(196, 37, 61, 0.18); color: #F19AA8; }
.dc-cp-meta { display: flex; align-items: center; justify-content: space-between; gap: 8px; font-size: 11px; color: #8E95A8; }
.dc-ord-summary { padding: 12px; border-radius: 12px; background: #13131B; border: 1px solid rgba(255, 255, 255, 0.08); display: flex; flex-direction: column; gap: 6px; }
.dc-os-row { display: flex; justify-content: space-between; font-size: 12.5px; }
.dc-os-k { color: #8E95A8; }
.dc-os-v { color: #F4F6FA; font-weight: 600; }
.dc-batch-box { padding: 11px 12px; border-radius: 12px; background: #121219; border: 1px solid rgba(255, 255, 255, 0.06); display: flex; flex-direction: column; gap: 6px; }
.dc-batch-t { font-size: 11px; color: #8E95A8; }
.dc-bitem { display: flex; justify-content: space-between; font-size: 12.5px; color: #E5E8F0; }
.dc-bitem-n { color: #D2D8E8; }
.dc-bitem-a { color: #F4F6FA; font-weight: 600; }
</style>
