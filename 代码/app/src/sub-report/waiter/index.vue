<script setup lang="ts">
import { computed, ref } from 'vue'
import { onLoad, onShow } from '@dcloudio/uni-app'
import { me } from '@/utils/session'
import { isMoneyMasked } from '@/utils/devicePrefs'
import {
  getWaiterPerfReport,
  getWaiterPerfDetail,
  hasReportPerm,
  ensureReportReady,
  fmtFen,
  fmtRateBp,
  fmtTableLabel,
  shiftYmd,
  monthStartYmd,
  bizTodayYmd,
  diffDaysYmd,
  fmtTimeHm,
  type WaiterPerfReportResp,
  type WaiterPerfDetailResp,
  type WaiterPerfRow,
  type WaiterTeamRow,
  type WaiterZeroRow,
} from '../api/report'

const MODULE_IDS = ['rpt_staff']
const DATE_PRESETS = [
  { id: 'today', label: '今日' },
  { id: 'yesterday', label: '昨日' },
  { id: 'month', label: '本月' },
] as const
const VIEW_TABS = [
  { id: 'person', label: '个人' },
  { id: 'team', label: '团队' },
  { id: 'zero', label: '无业绩' },
] as const

type PresetKey = 'today' | 'yesterday' | 'month' | 'custom'
type ViewTabKey = 'person' | 'team' | 'zero'

const loading = ref(false)
const errMsg = ref('')
const data = ref<WaiterPerfReportResp | null>(null)
const todayStr = ref('')
const preset = ref<PresetKey>('today')
const fromDate = ref('')
const toDate = ref('')
const viewTab = ref<ViewTabKey>('person')
const expandedDepts = ref<Record<string, boolean>>({})

// 下钻详情弹层状态
const detailOpen = ref(false)
const detailLoading = ref(false)
const detailErr = ref('')
const detailStaffId = ref<number>(0)
const detailStaffName = ref('')
const detailData = ref<WaiterPerfDetailResp | null>(null)

const accessDenied = computed(() => me.loaded && !hasReportPerm(MODULE_IDS))
const effectiveToday = computed(() => todayStr.value || (data.value && data.value.today) || bizTodayYmd())

let reqSeq = 0
let detailSeq = 0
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
    closeDetail()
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
    const res = await getWaiterPerfReport(f || t ? { fromDate: f, toDate: t } : undefined)
    if (seq !== reqSeq) return
    data.value = res
    if (res && res.today) todayStr.value = res.today
    if (res && res.fromDate) fromDate.value = res.fromDate
    if (res && res.toDate) toDate.value = res.toDate
    alignPreset(fromDate.value, toDate.value, effectiveToday.value)
    // 默认展开第一个有业绩的团队，方便一屏看出部门结构
    if (res && res.teams && res.teams.length && Object.keys(expandedDepts.value).length === 0) {
      expandedDepts.value = { [String(res.teams[0].deptId)]: true }
    }
    if (pendingStaffId > 0) {
      const sid = pendingStaffId
      pendingStaffId = 0
      const hit = (res.list || []).find((r) => Number(r.staffId) === sid)
      const zeroHit = !hit ? (res.zeroList || []).find((z) => Number(z.staffId) === sid) : null
      if (hit) openDetail(hit.staffId, hit.staffName)
      else if (zeroHit) openDetail(zeroHit.staffId, zeroHit.staffName)
    }
  } catch (e: any) {
    if (seq !== reqSeq) return
    const msg = (e && (e.msg || e.message)) || '服务员业绩报表加载失败，请重试'
    errMsg.value = msg
    if (data.value) toast(msg)
  } finally {
    if (seq === reqSeq) loading.value = false
  }
}

function pickPreset(p: PresetKey) {
  preset.value = p
  closeDetail()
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
  closeDetail()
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
  closeDetail()
  fetchReport(nextFrom, v)
}

function toggleDept(deptId: number) {
  const k = String(deptId)
  expandedDepts.value = { ...expandedDepts.value, [k]: !expandedDepts.value[k] }
}

function isDeptOpen(deptId: number): boolean {
  return !!expandedDepts.value[String(deptId)]
}

async function openDetail(staffId: number, staffName: string) {
  detailStaffId.value = staffId
  detailStaffName.value = staffName
  detailOpen.value = true
  detailLoading.value = true
  detailErr.value = ''
  detailData.value = null
  const seq = ++detailSeq
  try {
    const res = await getWaiterPerfDetail({
      staffId,
      fromDate: fromDate.value || undefined,
      toDate: toDate.value || undefined,
    })
    if (seq !== detailSeq) return
    detailData.value = res
  } catch (e: any) {
    if (seq !== detailSeq) return
    detailErr.value = (e && (e.msg || e.message)) || '加载业绩详情失败，请点击重试'
  } finally {
    if (seq === detailSeq) detailLoading.value = false
  }
}

function closeDetail() {
  detailOpen.value = false
  detailSeq++
}

function tabLabel(id: ViewTabKey, base: string): string {
  if (!data.value) return base
  if (id === 'person') return `${base} (${(data.value.list || []).length})`
  if (id === 'team') return `${base} (${(data.value.teams || []).length})`
  return `${base} (${(data.value.zeroList || []).length})`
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

function tierDesc(minAmt: number, maxAmt: number | null, rateBp: number): string {
  if (isMoneyMasked.value) return `•••• ${fmtRateBp(rateBp)}`
  const minText = money(minAmt)
  const range = maxAmt == null ? `${minText} 以上` : `${minText}–${money(maxAmt)}`
  return `${range} ${fmtRateBp(rateBp)}`
}

const showComm = computed(() => !!(data.value && data.value.showCommission))
const list = computed<WaiterPerfRow[]>(() => (data.value && data.value.list) || [])
const teams = computed<WaiterTeamRow[]>(() => (data.value && data.value.teams) || [])
const zeroList = computed<WaiterZeroRow[]>(() => (data.value && data.value.zeroList) || [])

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
  if (detailOpen.value && detailStaffId.value > 0 && !accessDenied.value) {
    openDetail(detailStaffId.value, detailStaffName.value)
  }
})
</script>

<template>
  <view class="wp-page" data-qa="report-waiter-page">
    <!-- 顶部栏 -->
    <view class="wp-head" :style="'padding-top:' + headPad + 'px;padding-right:' + Math.max(16, capRight) + 'px;'">
      <view class="wp-head-l">
        <view class="wp-back" data-qa="waiter-back" @click="goBack">‹</view>
        <view class="wp-title-wrap">
          <text class="wp-title">服务员业绩报表</text>
          <text class="wp-sub wp-mono">{{ (data && data.bizPeriodLabel) || '点单业绩与阶梯提成' }}</text>
        </view>
      </view>
    </view>

    <!-- 营业日筛选条 -->
    <view v-if="!accessDenied" class="wp-filter">
      <view class="wp-presets">
        <view
          v-for="p in DATE_PRESETS"
          :key="p.id"
          class="wp-pill"
          :class="preset === p.id ? 'wp-pill-on' : ''"
          :data-qa="'waiter-preset-' + p.id"
          @click="pickPreset(p.id)"
        >{{ p.label }}</view>
      </view>
      <view class="wp-range wp-mono">
        <picker mode="date" :value="fromDate || effectiveToday" :end="effectiveToday" @change="onPickFrom">
          <view class="wp-date-chip" data-qa="waiter-pick-from">{{ fromDate || effectiveToday }}</view>
        </picker>
        <text class="wp-date-sep">至</text>
        <picker mode="date" :value="toDate || effectiveToday" :end="effectiveToday" @change="onPickTo">
          <view class="wp-date-chip" data-qa="waiter-pick-to">{{ toDate || effectiveToday }}</view>
        </picker>
      </view>
    </view>

    <scroll-view scroll-y enhanced :show-scrollbar="false" class="wp-scroll" style="height:0;min-height:0;">
      <view class="wp-body">
        <view v-if="accessDenied" class="wp-denied" data-qa="waiter-denied">
          <text class="wp-denied-t">暂无服务员业绩报表查看权限</text>
          <text class="wp-denied-d">当前职位未开启经营数据查看权限，或当前设备处于公共收银锁屏态</text>
          <view class="wp-denied-btn" @click="goBack">返回上一页</view>
        </view>
        <view v-else-if="loading && !data" class="wp-state">正在核算服务员点单业绩…</view>
        <view v-else-if="errMsg && !data" class="wp-state wp-state-err" @click="fetchReport(fromDate || undefined, toDate || undefined)">
          <text>{{ errMsg }}</text>
          <text class="wp-retry">点击重试</text>
        </view>

        <template v-else-if="data">
          <view v-if="errMsg" class="wp-err-bar" data-qa="waiter-err-banner" @click="fetchReport(fromDate || undefined, toDate || undefined)">
            <text>{{ errMsg }}（当前仍展示 {{ data.fromDate }} 至 {{ data.toDate }} 数据）· 点击重试</text>
          </view>

          <!-- 顶部汇总卡 -->
          <view class="wp-hero" data-qa="waiter-summary-card">
            <view class="wp-hero-top">
              <view class="wp-hero-main">
                <text class="wp-hero-k">有效计提业绩</text>
                <text class="wp-hero-v wp-mono" data-qa="waiter-total-comm">{{ money(data.total.commissionableAmount) }}</text>
              </view>
              <view v-if="showComm" class="wp-hero-right">
                <text class="wp-hero-k">预计总提成</text>
                <text class="wp-hero-comm wp-mono" data-qa="waiter-total-payout">{{ money(data.total.totalCommission) }}</text>
              </view>
              <view v-else class="wp-hero-right">
                <text class="wp-tag-muted">{{ data.perfModuleOn ? '无看账权限·提成已隐藏' : '提成模块未开启' }}</text>
              </view>
            </view>

            <view class="wp-stat-grid wp-mono">
              <view class="wp-stat">
                <text class="wp-stat-k">销售总额</text>
                <text class="wp-stat-v">{{ money(data.total.amount) }}</text>
              </view>
              <view class="wp-stat">
                <text class="wp-stat-k">不计提业绩</text>
                <text class="wp-stat-v wp-val-dim">{{ money(data.total.nonCommissionableAmount) }}</text>
              </view>
              <view v-if="showComm" class="wp-stat">
                <text class="wp-stat-k">阶梯业绩提成</text>
                <text class="wp-stat-v">{{ money(data.total.tierCommission) }}</text>
              </view>
              <view v-if="showComm" class="wp-stat">
                <text class="wp-stat-k">单品固定提成</text>
                <text class="wp-stat-v">{{ money(data.total.fixedCommission) }}</text>
              </view>
            </view>

            <view v-if="showComm && data.tiers && data.tiers.length" class="wp-tiers wp-mono">
              <text class="wp-tiers-k">当期全额累进阶梯：</text>
              <text v-for="(tr, ti) in data.tiers" :key="ti" class="wp-tier-chip">{{ tierDesc(tr.minAmount, tr.maxAmount, tr.rateBp) }}</text>
            </view>
            <view v-if="data.deptRestricted" class="wp-scope-tip">当前仅展示你授权部门范围内的服务员业绩数据</view>
          </view>

          <!-- 三视角分段切页：个人 / 团队 / 无业绩 -->
          <view class="wp-tabs">
            <view
              v-for="tb in VIEW_TABS"
              :key="tb.id"
              class="wp-tab"
              :class="viewTab === tb.id ? 'wp-tab-on' : ''"
              :data-qa="'waiter-tab-' + tb.id"
              @click="viewTab = tb.id"
            >{{ tabLabel(tb.id, tb.label) }}</view>
          </view>

          <!-- 1) 个人视图 -->
          <view v-if="viewTab === 'person'" class="wp-list" data-qa="waiter-person-list">
            <view v-if="!list.length" class="wp-empty">该时间段暂无服务员点单业绩</view>
            <view
              v-for="(w, wi) in list"
              :key="w.staffId"
              class="wp-card"
              :data-qa="'waiter-row-' + w.staffId"
              @click="openDetail(w.staffId, w.staffName)"
            >
              <view class="wp-card-top">
                <view class="wp-card-l">
                  <text class="wp-rank wp-mono" :class="wi === 0 ? 'wp-rank-1' : wi < 3 ? 'wp-rank-top' : ''">{{ wi + 1 }}</text>
                  <view class="wp-person-info">
                    <view class="wp-name-line">
                      <text class="wp-name">{{ w.staffName }}</text>
                      <text v-if="w.staffNo" class="wp-badge wp-mono">#{{ w.staffNo }}</text>
                      <text class="wp-badge">{{ w.deptName }}</text>
                      <text v-if="w.owner" class="wp-badge wp-badge-dim">店主免提</text>
                    </view>
                    <text class="wp-meta wp-mono">销售 {{ money(w.amount) }} · {{ w.orderCount }} 单 · {{ w.itemCount }} 份</text>
                  </view>
                </view>
                <view class="wp-card-r wp-mono">
                  <text class="wp-comm-amt">{{ money(w.commissionableAmount) }}</text>
                  <text class="wp-comm-sub">计提业绩 ›</text>
                </view>
              </view>

              <view v-if="showComm" class="wp-card-foot wp-mono">
                <view class="wp-foot-cell">
                  <text class="wp-foot-k">阶梯比例</text>
                  <text class="wp-foot-v">{{ w.owner ? '免提' : fmtRateBp(w.matchedTierRateBp) }}</text>
                </view>
                <view class="wp-foot-cell">
                  <text class="wp-foot-k">业绩提成</text>
                  <text class="wp-foot-v">{{ money(w.tierCommission) }}</text>
                </view>
                <view class="wp-foot-cell">
                  <text class="wp-foot-k">固定提成</text>
                  <text class="wp-foot-v">{{ money(w.fixedCommission) }}</text>
                </view>
                <view class="wp-foot-cell wp-foot-cell-hi">
                  <text class="wp-foot-k">总提成</text>
                  <text class="wp-foot-v wp-val-red">{{ money(w.totalCommission) }}</text>
                </view>
              </view>
            </view>
          </view>

          <!-- 2) 团队视图（按现有部门 bar_dept 直属部门分组汇总，点击展开旗下服务员） -->
          <view v-else-if="viewTab === 'team'" class="wp-list" data-qa="waiter-team-list">
            <view class="wp-scope-tip">按员工直属部门汇总（不重复累加子部门），点击部门可展开旗下成员</view>
            <view v-if="!teams.length" class="wp-empty">当前授权范围内暂无部门业绩数据</view>
            <view
              v-for="tm in teams"
              :key="tm.deptId"
              class="wp-team-card"
              :data-qa="'waiter-team-' + tm.deptId"
            >
              <view class="wp-team-head" @click="toggleDept(tm.deptId)">
                <view class="wp-team-hl">
                  <view class="wp-name-line">
                    <text class="wp-team-name">{{ tm.deptName }}</text>
                    <text v-if="tm.fullPath && tm.fullPath !== tm.deptName" class="wp-team-path">{{ tm.fullPath }}</text>
                  </view>
                  <text class="wp-meta wp-mono">有业绩 {{ tm.activeCount }} 人 · 无业绩 {{ tm.zeroCount }} 人 · 销售 {{ money(tm.amount) }}</text>
                </view>
                <view class="wp-team-hr wp-mono">
                  <text class="wp-comm-amt">{{ money(tm.commissionableAmount) }}</text>
                  <text class="wp-team-arrow">{{ isDeptOpen(tm.deptId) ? '收起 ∧' : '展开 ∨' }}</text>
                </view>
              </view>

              <view v-if="showComm" class="wp-card-foot wp-mono">
                <view class="wp-foot-cell">
                  <text class="wp-foot-k">业绩提成</text>
                  <text class="wp-foot-v">{{ money(tm.tierCommission) }}</text>
                </view>
                <view class="wp-foot-cell">
                  <text class="wp-foot-k">固定提成</text>
                  <text class="wp-foot-v">{{ money(tm.fixedCommission) }}</text>
                </view>
                <view class="wp-foot-cell wp-foot-cell-hi">
                  <text class="wp-foot-k">团队总提成</text>
                  <text class="wp-foot-v wp-val-red">{{ money(tm.totalCommission) }}</text>
                </view>
              </view>

              <view v-if="isDeptOpen(tm.deptId)" class="wp-team-members" :data-qa="'waiter-team-members-' + tm.deptId">
                <view
                  v-for="m in tm.members"
                  :key="m.staffId"
                  class="wp-member-row"
                  :data-qa="'waiter-team-member-' + m.staffId"
                  @click="openDetail(m.staffId, m.staffName)"
                >
                  <view class="wp-member-l">
                    <text class="wp-member-name">{{ m.staffName }}</text>
                    <text class="wp-member-sub wp-mono">计提 {{ money(m.commissionableAmount) }} · 销售 {{ money(m.amount) }}</text>
                  </view>
                  <view class="wp-member-r wp-mono">
                    <text v-if="showComm" class="wp-member-comm">{{ m.owner ? '免提' : ('提 ' + money(m.totalCommission)) }}</text>
                    <text class="wp-member-go">明细 ›</text>
                  </view>
                </view>
                <view
                  v-for="zm in tm.zeroMembers"
                  :key="'z-' + zm.staffId"
                  class="wp-member-row wp-member-zero"
                  @click="openDetail(zm.staffId, zm.staffName)"
                >
                  <view class="wp-member-l">
                    <text class="wp-member-name">{{ zm.staffName }}</text>
                    <text class="wp-member-sub">当期无点单业绩</text>
                  </view>
                  <text class="wp-member-go wp-mono">{{ money(0) }} ›</text>
                </view>
              </view>
            </view>
          </view>

          <!-- 3) 无业绩服务员列表 -->
          <view v-else class="wp-list" data-qa="waiter-zero-list">
            <view v-if="!zeroList.length" class="wp-empty">授权范围内所有在职服务员当期均有业绩</view>
            <view
              v-for="z in zeroList"
              :key="z.staffId"
              class="wp-zero-row"
              :data-qa="'waiter-zero-' + z.staffId"
              @click="openDetail(z.staffId, z.staffName)"
            >
              <view class="wp-zero-l">
                <view class="wp-name-line">
                  <text class="wp-name">{{ z.staffName }}</text>
                  <text v-if="z.staffNo" class="wp-badge wp-mono">#{{ z.staffNo }}</text>
                  <text class="wp-badge">{{ z.deptName }}</text>
                </view>
                <text class="wp-meta">当期在职 · 暂无有效点单业绩</text>
              </view>
              <text class="wp-zero-r wp-mono">{{ money(0) }} ›</text>
            </view>
          </view>
        </template>
      </view>
    </scroll-view>

    <!-- 服务员下钻详情弹层（顶部三联汇总 + 按桌台分组商品明细） -->
    <view v-if="!accessDenied && detailOpen" class="wp-mask">
      <view class="wp-backdrop" @click="closeDetail" @touchmove.stop.prevent></view>
      <view class="wp-sheet" data-qa="waiter-detail-modal">
        <view class="wp-sheet-head">
          <view class="wp-sheet-back" data-qa="waiter-detail-close" @click="closeDetail">‹</view>
          <view class="wp-sheet-title-wrap">
            <text class="wp-sheet-title">{{ detailStaffName }} · 业绩明细</text>
            <text class="wp-sheet-sub wp-mono">{{ (detailData && detailData.bizPeriodLabel) || (fromDate + ' 至 ' + toDate) }}</text>
          </view>
        </view>

        <scroll-view scroll-y enhanced :show-scrollbar="false" class="wp-sheet-scroll" style="height:0;min-height:0;">
          <view class="wp-sheet-body">
            <view v-if="detailLoading" class="wp-state">正在加载点单明细…</view>
            <view v-else-if="detailErr" class="wp-state wp-state-err" @click="openDetail(detailStaffId, detailStaffName)">
              <text>{{ detailErr }}</text>
              <text class="wp-retry">点击重试</text>
            </view>
            <template v-else-if="detailData">
              <!-- 顶部三联汇总：销售总金额 / 计提业绩 / 不计提业绩 -->
              <view class="wp-d-sum wp-mono" data-qa="waiter-detail-summary">
                <view class="wp-d-cell">
                  <text class="wp-d-k">销售总金额</text>
                  <text class="wp-d-v">{{ money(detailData.staff.amount) }}</text>
                </view>
                <view class="wp-d-cell">
                  <text class="wp-d-k">计提业绩</text>
                  <text class="wp-d-v wp-d-hi">{{ money(detailData.staff.commissionableAmount) }}</text>
                </view>
                <view class="wp-d-cell">
                  <text class="wp-d-k">不计提业绩</text>
                  <text class="wp-d-v wp-val-dim">{{ money(detailData.staff.nonCommissionableAmount) }}</text>
                </view>
              </view>

              <view v-if="detailData.showCommission" class="wp-d-comm wp-mono" data-qa="waiter-detail-comm">
                <text v-if="detailData.staff.owner">店主账号免计提成</text>
                <text v-else>命中阶梯 {{ fmtRateBp(detailData.staff.matchedTierRateBp) }} · 业绩提成 {{ money(detailData.staff.tierCommission) }} + 固定提成 {{ money(detailData.staff.fixedCommission) }} = 总提成 {{ money(detailData.staff.totalCommission) }}</text>
              </view>

              <view v-if="!detailData.tables.length" class="wp-empty">该时间段暂无点单商品明细</view>

              <!-- 按桌台分组卡片 -->
              <view v-for="tb in detailData.tables" :key="tb.tableNo" class="wp-d-table" :data-qa="'waiter-detail-table-' + tb.tableNo">
                <view class="wp-d-thead wp-mono">
                  <view class="wp-d-tl">
                    <text class="wp-d-tno">{{ fmtTableLabel(tb.tableNo) }}</text>
                    <text class="wp-badge">{{ tb.orderCount }} 单 · {{ tb.itemCount }} 份</text>
                  </view>
                  <view class="wp-d-tr">
                    <text class="wp-d-tamt">{{ money(tb.amount) }}</text>
                    <text class="wp-d-tsub">计提 {{ money(tb.commissionableAmount) }}</text>
                  </view>
                </view>

                <view class="wp-d-items">
                  <view v-for="(it, ii) in tb.items" :key="it.orderId + '-' + it.itemId + '-' + ii" class="wp-d-item">
                    <view class="wp-d-il">
                      <view class="wp-d-iname-row">
                        <text class="wp-d-iname">{{ it.productName }} ×{{ it.soldQty }}</text>
                        <text v-if="it.combo" class="wp-mini wp-mini-combo">套</text>
                        <text class="wp-mini" :class="it.commissionable ? 'wp-mini-ok' : 'wp-mini-no'">{{ it.commTag }}</text>
                        <text v-if="detailData.showCommission && (it.fixedCommission || 0) > 0" class="wp-mini wp-mini-fix wp-mono">固定提成 {{ money(it.fixedCommission) }}</text>
                      </view>
                      <text class="wp-d-imeta wp-mono">单号 {{ it.orderNo }}{{ it.subNo > 0 ? (' · 搭台#' + it.subNo) : '' }} · {{ it.settled ? '已结清' : '在座未结' }}{{ it.orderedAt ? (' · ' + fmtTimeHm(it.orderedAt)) : '' }}</text>
                    </view>
                    <view class="wp-d-ir wp-mono">
                      <text class="wp-d-iamt">{{ money(it.netAmount) }}</text>
                      <text v-if="it.k1Deducted" class="wp-d-ik1">计提 {{ money(it.commissionableAmount) }}</text>
                    </view>
                  </view>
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
.wp-page {
  width: 100%;
  height: 100vh;
  background: #060609;
  color: #F4F6FA;
  display: flex;
  flex-direction: column;
  overflow: hidden;
  box-sizing: border-box;
}
.wp-mono {
  font-family: "Outfit", -apple-system, BlinkMacSystemFont, "PingFang SC", sans-serif;
  font-variant-numeric: tabular-nums;
}
.wp-head {
  padding: 14px 16px 10px;
  background: #0B0B10;
  border-bottom: 1px solid rgba(255, 255, 255, 0.07);
  flex-shrink: 0;
}
.wp-head-l {
  display: flex;
  align-items: center;
  gap: 10px;
}
.wp-back {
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
.wp-title-wrap {
  display: flex;
  flex-direction: column;
  min-width: 0;
}
.wp-title {
  font-size: 16px;
  font-weight: 700;
  color: #F4F6FA;
  line-height: 1.25;
}
.wp-sub {
  font-size: 11px;
  color: #8E95A8;
  margin-top: 2px;
}
.wp-filter {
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
.wp-presets {
  display: flex;
  align-items: center;
  gap: 6px;
}
.wp-pill {
  padding: 5px 12px;
  border-radius: 999px;
  font-size: 12px;
  color: #9DA4B8;
  background: rgba(255, 255, 255, 0.04);
  border: 1px solid rgba(255, 255, 255, 0.08);
}
.wp-pill-on {
  background: #E5E8F0;
  border-color: #FFFFFF;
  color: #0B0B10;
  font-weight: 600;
}
.wp-range {
  display: flex;
  align-items: center;
  gap: 5px;
}
.wp-date-chip {
  padding: 4px 9px;
  border-radius: 8px;
  background: rgba(255, 255, 255, 0.05);
  border: 1px solid rgba(255, 255, 255, 0.09);
  color: #CFD6E6;
  font-size: 11px;
}
.wp-date-sep {
  font-size: 11px;
  color: #7D8498;
}
.wp-scroll {
  flex: 1;
  width: 100%;
}
.wp-body {
  padding: 12px 14px 36px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.wp-state, .wp-empty {
  padding: 44px 16px;
  text-align: center;
  font-size: 12px;
  color: #7D8498;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
}
.wp-state-err {
  color: #E06478;
}
.wp-retry {
  padding: 5px 14px;
  border-radius: 999px;
  border: 1px solid rgba(196, 37, 61, 0.45);
  background: rgba(196, 37, 61, 0.14);
  color: #F2A5B2;
  font-size: 11px;
}
.wp-err-bar {
  padding: 9px 12px;
  border-radius: 12px;
  background: rgba(196, 37, 61, 0.14);
  border: 1px solid rgba(196, 37, 61, 0.35);
  color: #F2A5B2;
  font-size: 11.5px;
}
.wp-denied {
  padding: 64px 24px;
  display: flex;
  flex-direction: column;
  align-items: center;
  text-align: center;
  gap: 10px;
}
.wp-denied-t {
  font-size: 15px;
  font-weight: 600;
  color: #F4F6FA;
}
.wp-denied-d {
  font-size: 12px;
  color: #8E95A8;
  line-height: 1.5;
}
.wp-denied-btn {
  margin-top: 8px;
  padding: 9px 22px;
  border-radius: 999px;
  background: #E5E8F0;
  color: #0B0B10;
  font-size: 12px;
  font-weight: 600;
}
.wp-hero {
  background: linear-gradient(155deg, #14151E 0%, #0D0E14 100%);
  border: 1px solid rgba(255, 255, 255, 0.09);
  border-radius: 16px;
  padding: 14px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.wp-hero-top {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 12px;
}
.wp-hero-main {
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.wp-hero-right {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 4px;
}
.wp-hero-k {
  font-size: 11px;
  color: #8E95A8;
}
.wp-hero-v {
  font-size: 26px;
  font-weight: 700;
  color: #F4F6FA;
  line-height: 1.1;
}
.wp-hero-comm {
  font-size: 19px;
  font-weight: 700;
  color: #E06478;
  line-height: 1.1;
}
.wp-tag-muted {
  padding: 4px 8px;
  border-radius: 8px;
  background: rgba(255, 255, 255, 0.06);
  color: #9DA4B8;
  font-size: 10.5px;
}
.wp-stat-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}
.wp-stat {
  padding: 9px 10px;
  border-radius: 11px;
  background: rgba(255, 255, 255, 0.03);
  border: 1px solid rgba(255, 255, 255, 0.05);
  display: flex;
  flex-direction: column;
  gap: 3px;
}
.wp-stat-k {
  font-size: 10.5px;
  color: #8E95A8;
}
.wp-stat-v {
  font-size: 14px;
  font-weight: 600;
  color: #E5E8F0;
}
.wp-val-dim {
  color: #8E95A8;
}
.wp-val-red {
  color: #E06478;
}
.wp-tiers {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 5px;
  padding-top: 8px;
  border-top: 1px solid rgba(255, 255, 255, 0.06);
}
.wp-tiers-k {
  font-size: 10.5px;
  color: #7D8498;
}
.wp-tier-chip {
  padding: 2px 7px;
  border-radius: 6px;
  background: rgba(207, 214, 230, 0.08);
  color: #CFD6E6;
  font-size: 10.5px;
}
.wp-scope-tip {
  font-size: 11px;
  color: #8E95A8;
}
.wp-tabs {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 4px;
  border-radius: 12px;
  background: #0F0F14;
  border: 1px solid rgba(255, 255, 255, 0.07);
}
.wp-tab {
  flex: 1;
  text-align: center;
  padding: 8px 6px;
  border-radius: 9px;
  font-size: 12px;
  color: #9DA4B8;
  font-weight: 500;
}
.wp-tab-on {
  background: #E5E8F0;
  color: #0B0B10;
  font-weight: 700;
}
.wp-list {
  display: flex;
  flex-direction: column;
  gap: 9px;
}
.wp-card, .wp-team-card, .wp-zero-row {
  background: #0F0F14;
  border: 1px solid rgba(255, 255, 255, 0.08);
  border-radius: 14px;
  padding: 12px;
}
.wp-card-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}
.wp-card-l {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
  flex: 1;
}
.wp-rank {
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
.wp-rank-1 {
  background: #E5E8F0;
  color: #0B0B10;
  font-weight: 700;
}
.wp-rank-top {
  background: rgba(207, 214, 230, 0.16);
  color: #F4F6FA;
}
.wp-person-info {
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
  flex: 1;
}
.wp-name-line {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 5px;
}
.wp-name {
  font-size: 14px;
  font-weight: 600;
  color: #F4F6FA;
}
.wp-badge {
  padding: 1px 6px;
  border-radius: 5px;
  background: rgba(255, 255, 255, 0.07);
  color: #A6AEBF;
  font-size: 10px;
}
.wp-badge-dim {
  background: rgba(255, 255, 255, 0.05);
  color: #7D8498;
}
.wp-meta {
  font-size: 11px;
  color: #8E95A8;
}
.wp-card-r {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 2px;
  flex-shrink: 0;
}
.wp-comm-amt {
  font-size: 16px;
  font-weight: 700;
  color: #F4F6FA;
}
.wp-comm-sub {
  font-size: 10.5px;
  color: #8E95A8;
}
.wp-card-foot {
  margin-top: 10px;
  padding-top: 9px;
  border-top: 1px solid rgba(255, 255, 255, 0.06);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
}
.wp-foot-cell {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.wp-foot-cell-hi {
  align-items: flex-end;
}
.wp-foot-k {
  font-size: 10px;
  color: #7D8498;
}
.wp-foot-v {
  font-size: 12px;
  font-weight: 600;
  color: #CFD6E6;
}
.wp-team-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}
.wp-team-hl {
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
  flex: 1;
}
.wp-team-name {
  font-size: 14px;
  font-weight: 700;
  color: #F4F6FA;
}
.wp-team-path {
  font-size: 10.5px;
  color: #7D8498;
}
.wp-team-hr {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 2px;
  flex-shrink: 0;
}
.wp-team-arrow {
  font-size: 10.5px;
  color: #9DA4B8;
}
.wp-team-members {
  margin-top: 10px;
  padding-top: 8px;
  border-top: 1px dashed rgba(255, 255, 255, 0.08);
  display: flex;
  flex-direction: column;
  gap: 7px;
}
.wp-member-row {
  padding: 9px 10px;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.03);
  border: 1px solid rgba(255, 255, 255, 0.05);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.wp-member-zero {
  opacity: 0.72;
}
.wp-member-l {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.wp-member-name {
  font-size: 13px;
  font-weight: 600;
  color: #E5E8F0;
}
.wp-member-sub {
  font-size: 11px;
  color: #8E95A8;
}
.wp-member-r {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 2px;
  flex-shrink: 0;
}
.wp-member-comm {
  font-size: 12px;
  font-weight: 600;
  color: #E06478;
}
.wp-member-go {
  font-size: 11px;
  color: #8E95A8;
}
.wp-zero-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}
.wp-zero-l {
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
}
.wp-zero-r {
  font-size: 13px;
  color: #7D8498;
  flex-shrink: 0;
}

/* 弹层 */
.wp-mask {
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
.wp-backdrop {
  position: absolute;
  top: 0;
  right: 0;
  bottom: 0;
  left: 0;
  background: rgba(0, 0, 0, 0.78);
}
.wp-sheet {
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
.wp-sheet-head {
  padding: 14px 16px 12px;
  border-bottom: 1px solid rgba(255, 255, 255, 0.08);
  display: flex;
  align-items: center;
  gap: 10px;
  flex-shrink: 0;
}
.wp-sheet-back {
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
.wp-sheet-title-wrap {
  display: flex;
  flex-direction: column;
  min-width: 0;
}
.wp-sheet-title {
  font-size: 15px;
  font-weight: 700;
  color: #F4F6FA;
}
.wp-sheet-sub {
  font-size: 11px;
  color: #8E95A8;
  margin-top: 2px;
}
.wp-sheet-scroll {
  flex: 1;
  width: 100%;
}
.wp-sheet-body {
  padding: 12px 14px 36px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.wp-d-sum {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
}
.wp-d-cell {
  padding: 10px;
  border-radius: 12px;
  background: #12131B;
  border: 1px solid rgba(255, 255, 255, 0.07);
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.wp-d-k {
  font-size: 10.5px;
  color: #8E95A8;
}
.wp-d-v {
  font-size: 15px;
  font-weight: 700;
  color: #CFD6E6;
}
.wp-d-hi {
  color: #F4F6FA;
}
.wp-d-comm {
  padding: 9px 11px;
  border-radius: 10px;
  background: rgba(196, 37, 61, 0.11);
  border: 1px solid rgba(196, 37, 61, 0.25);
  color: #F2A5B2;
  font-size: 11.5px;
  line-height: 1.45;
}
.wp-d-table {
  background: #101118;
  border: 1px solid rgba(255, 255, 255, 0.08);
  border-radius: 14px;
  padding: 12px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.wp-d-thead {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding-bottom: 8px;
  border-bottom: 1px solid rgba(255, 255, 255, 0.06);
}
.wp-d-tl {
  display: flex;
  align-items: center;
  gap: 6px;
}
.wp-d-tno {
  font-size: 14px;
  font-weight: 700;
  color: #F4F6FA;
}
.wp-d-tr {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 2px;
}
.wp-d-tamt {
  font-size: 14px;
  font-weight: 700;
  color: #E5E8F0;
}
.wp-d-tsub {
  font-size: 10.5px;
  color: #8E95A8;
}
.wp-d-items {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.wp-d-item {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
}
.wp-d-il {
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
  flex: 1;
}
.wp-d-iname-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 5px;
}
.wp-d-iname {
  font-size: 12.5px;
  color: #E5E8F0;
  font-weight: 500;
}
.wp-d-imeta {
  font-size: 10.5px;
  color: #7D8498;
}
.wp-mini {
  padding: 1px 5px;
  border-radius: 4px;
  font-size: 10px;
}
.wp-mini-ok {
  background: rgba(207, 214, 230, 0.14);
  color: #E5E8F0;
}
.wp-mini-no {
  background: rgba(255, 255, 255, 0.06);
  color: #7D8498;
}
.wp-mini-combo {
  background: rgba(120, 148, 224, 0.18);
  color: #A9C2FF;
}
.wp-mini-fix {
  background: rgba(196, 37, 61, 0.18);
  color: #F2A5B2;
}
.wp-d-ir {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 2px;
  flex-shrink: 0;
}
.wp-d-iamt {
  font-size: 13px;
  font-weight: 600;
  color: #E5E8F0;
}
.wp-d-ik1 {
  font-size: 10px;
  color: #8E95A8;
}
</style>
