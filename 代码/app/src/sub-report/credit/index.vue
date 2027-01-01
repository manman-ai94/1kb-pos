<script setup lang="ts">
// 1.6.0 Slice 4（#18）：挂账状况全页（顶部统计 + 4维筛选 + 卡片回款方式/金额 + 订单明细 + 回款→审核→反审→撤销原路退回→再回款）
import { computed, onUnmounted, ref } from 'vue'
import { onHide, onLoad, onShow } from '@dcloudio/uni-app'
import qrcode from 'qrcode-generator'
import { me, sessionGen, view } from '@/utils/session'
import { isMoneyMasked } from '@/utils/devicePrefs'
import { ensureReportReady, fmtFen, shiftYmd, monthStartYmd } from '../api/report'
import {
  getCreditStatus,
  getCreditDetail,
  repayCreditOffline,
  createCreditRepayChannel,
  auditCreditRepay,
  unauditCreditRepay,
  revokeCreditRepay,
  type CreditStatusResp,
  type CreditCardItem,
  type CreditDetailResp,
  type CreditChannelOrderResp,
} from '../api/credit'
import { getPayMethods, type PayMethodItem } from '@/api/bar'
import { ridKeeper } from '@/utils/rid'
import { refreshCredit } from '@/v62/live'

// 微信小程序胶囊避让
let headPad = 14
// #ifdef MP-WEIXIN
try {
  const r: any = uni.getMenuButtonBoundingClientRect()
  if (r && r.bottom > 0) headPad = Math.max(14, Math.round(r.bottom + 8))
} catch (_) {
  headPad = 88
}
// #endif

type TimePreset = 'all' | 'today' | 'week7' | 'month' | 'custom'
type StatusTab = 'all' | 'unpaid' | 'pending_audit' | 'audited'

const TIME_PRESETS: { id: TimePreset; label: string }[] = [
  { id: 'all', label: '全部时间' },
  { id: 'today', label: '今日' },
  { id: 'week7', label: '近7天' },
  { id: 'month', label: '本月' },
  { id: 'custom', label: '自定义' },
]

const STATUS_TABS: { id: StatusTab; label: string }[] = [
  { id: 'all', label: '全部' },
  { id: 'unpaid', label: '未回款' },
  { id: 'pending_audit', label: '待审核' },
  { id: 'audited', label: '已审核' },
]

const loading = ref(false)
const errMsg = ref('')
const data = ref<CreditStatusResp | null>(null)
const todayStr = ref('')

// 4 维筛选状态
const statusTab = ref<StatusTab>('all')
const timePreset = ref<TimePreset>('all')
const fromDate = ref('')
const toDate = ref('')
const filterSigner = ref('')
const filterStaffId = ref<number | null>(null)
const filterTable = ref('')
const filterMethodKey = ref('')
const pickerSheet = ref<'' | 'signer' | 'table' | 'method'>('')

// 详情抽屉与状态机操作
const detailOpen = ref(false)
const detailLoading = ref(false)
const detail = ref<CreditDetailResp | null>(null)
const repayWays = ref<Array<{ key: string; id?: number; legacyMethod: number; label: string }>>([])
const pickedWayKey = ref('')
const actionBusy = ref(false)

// 二次确认弹层（自定义黑曜石抽屉确认）
const confirmMode = ref<'' | 'repay' | 'audit' | 'unaudit' | 'revoke'>('')
const reasonInput = ref('')
const opRid = ridKeeper()

// 线上微信/支付宝通道收款码弹层
const channelOrder = ref<CreditChannelOrderResp | null>(null)
let pollTimer: any = null
let listSeq = 0
let detailSeq = 0
const POLL_MAX_MS = 10 * 60 * 1000

const channelQrUrl = computed(() => {
  const code = channelOrder.value && channelOrder.value.codeContent
  if (!code) return ''
  try {
    const qr = qrcode(0, 'M')
    qr.addData(code)
    qr.make()
    return qr.createDataURL(6, 4)
  } catch (_) {
    return ''
  }
})

function hasCreditPagePerm(): boolean {
  if (!me.loaded) return true
  if (!view.ownOrPhone) return false
  if (me.owner || me.readOnly) return true
  const wb = me.perms && me.perms.extPerms && Array.isArray(me.perms.extPerms.workbenchModules)
    ? me.perms.extPerms.workbenchModules
    : null
  if (wb !== null) {
    return wb.includes('credit_tabs') || (!!(me.perms && me.perms.canShift) && wb.includes('shift_close'))
  }
  return !!view.boardData || !!(me.perms && me.perms.canShift)
}

const accessDenied = computed(() => me.loaded && !hasCreditPagePerm())
const deniedMsg = computed(() => (me.loaded && !view.ownOrPhone
  ? '当前公用平板已锁定，请先在「我的」解锁后再查看挂账状况'
  : '当前职位无挂账状况查看权限'))

const summary = computed(() => (data.value && data.value.summary) || {
  totalCount: 0, totalAmount: 0,
  unpaidCount: 0, unpaidAmount: 0,
  pendingAuditCount: 0, pendingAuditAmount: 0,
  auditedCount: 0, auditedAmount: 0,
  repaidCount: 0, repaidAmount: 0,
  byMethod: [],
})
const masked = computed(() => !!(data.value && data.value.amountMasked))
const cards = computed<CreditCardItem[]>(() => (data.value && data.value.list) || [])

const activeFilterCount = computed(() => {
  let n = 0
  if (timePreset.value !== 'all') n++
  if (filterSigner.value || filterStaffId.value) n++
  if (filterTable.value) n++
  if (filterMethodKey.value) n++
  return n
})

const selectedMethodLabel = computed(() => {
  if (!filterMethodKey.value) return '全部方式'
  if (filterMethodKey.value === 'unpaid') return '未回款'
  const hit = (data.value && data.value.repayMethods || []).find((m) => m.key === filterMethodKey.value)
  return hit ? hit.label : '回款方式'
})

const pickedRepayWay = computed(() => repayWays.value.find((w) => w.key === pickedWayKey.value) || repayWays.value[0] || null)

function stageBadgeCls(code: string): string {
  if (code === 'unpaid') return 'cs-b-unpaid'
  if (code === 'pending_audit') return 'cs-b-pending'
  return 'cs-b-audited'
}

const confirmBtnCls = computed(() => (confirmMode.value === 'revoke' ? 'cs-btn-danger-fill' : ''))
const isMethodFilterUnpaid = computed(() => filterMethodKey.value === 'unpaid')

function toast(msg: string) {
  uni.showToast({ title: msg, icon: 'none', duration: 2200 })
}

function money(fen: number | null | undefined): string {
  if (masked.value || isMoneyMasked.value) return '--'
  return fmtFen(fen || 0)
}

function fmtDt(v: number | string | null | undefined): string {
  if (v == null || v === '') return ''
  const d = new Date(typeof v === 'number' ? v : String(v).replace('T', ' ').replace(/-/g, '/'))
  if (Number.isNaN(d.getTime())) return String(v)
  const pad = (n: number) => (n < 10 ? '0' + n : String(n))
  return `${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`
}

function goBack() {
  stopPoll()
  refreshCredit().catch(() => {})
  const pages = getCurrentPages()
  if (pages.length > 1) {
    uni.navigateBack()
  } else {
    uni.reLaunch({ url: '/pages/live62/index' })
  }
}

function stopPoll() {
  if (pollTimer) {
    clearInterval(pollTimer)
    pollTimer = null
  }
}

function selectTimePreset(p: TimePreset) {
  timePreset.value = p
  const t = todayStr.value || new Date().toISOString().slice(0, 10)
  if (p === 'all') {
    fromDate.value = ''
    toDate.value = ''
    loadStatus()
  } else if (p === 'today') {
    fromDate.value = t
    toDate.value = t
    loadStatus()
  } else if (p === 'week7') {
    fromDate.value = shiftYmd(t, -6)
    toDate.value = t
    loadStatus()
  } else if (p === 'month') {
    fromDate.value = monthStartYmd(t)
    toDate.value = t
    loadStatus()
  } else if (p === 'custom') {
    if (!fromDate.value) fromDate.value = shiftYmd(t, -6)
    if (!toDate.value) toDate.value = t
  }
}

function onFromPick(e: any) {
  const v = String((e && e.detail && e.detail.value) || '')
  if (!v) return
  fromDate.value = v
  if (toDate.value && v > toDate.value) toDate.value = v
  loadStatus()
}

function onToPick(e: any) {
  const v = String((e && e.detail && e.detail.value) || '')
  if (!v) return
  toDate.value = v
  if (fromDate.value && v < fromDate.value) fromDate.value = v
  loadStatus()
}

function resetFilters() {
  statusTab.value = 'all'
  timePreset.value = 'all'
  fromDate.value = ''
  toDate.value = ''
  filterSigner.value = ''
  filterStaffId.value = null
  filterTable.value = ''
  filterMethodKey.value = ''
  loadStatus()
}

function pickSigner(signer: string, staffId?: number | null) {
  filterSigner.value = signer
  filterStaffId.value = staffId || null
  pickerSheet.value = ''
  loadStatus()
}

function pickTable(tb: string) {
  filterTable.value = tb
  pickerSheet.value = ''
  loadStatus()
}

function pickMethodFilter(key: string) {
  filterMethodKey.value = key
  pickerSheet.value = ''
  loadStatus()
}

async function loadRepayMethods() {
  const gen = sessionGen()
  try {
    const list: PayMethodItem[] = await getPayMethods('pos_order')
    if (gen !== sessionGen() || accessDenied.value) return
    const avail = (Array.isArray(list) ? list : [])
      .filter((x) => x.enabled !== false && x.legacyMethod !== 4 && x.legacyMethod !== 5)
    repayWays.value = avail.map((pm) => ({
      key: pm.builtin ? pm.code : ('pm_' + pm.id),
      id: pm.id,
      legacyMethod: pm.legacyMethod,
      label: pm.name,
    }))
    if (repayWays.value.length && !repayWays.value.some((w) => w.key === pickedWayKey.value)) {
      pickedWayKey.value = repayWays.value[0].key
    }
  } catch (_) {
    if (gen === sessionGen() && !repayWays.value.length) {
      toast('读取门店收款方式失败，请点刷新重试')
    }
  }
}

async function loadStatus() {
  if (accessDenied.value) return
  const seq = ++listSeq
  const gen = sessionGen()
  loading.value = true
  errMsg.value = ''
  try {
    const resp = await getCreditStatus({
      fromDate: timePreset.value === 'all' ? undefined : (fromDate.value || undefined),
      toDate: timePreset.value === 'all' ? undefined : (toDate.value || undefined),
      signer: filterStaffId.value ? undefined : (filterSigner.value || undefined),
      creditStaffId: filterStaffId.value || undefined,
      tableNo: filterTable.value || undefined,
      payMethodKey: filterMethodKey.value || undefined,
      statusFilter: statusTab.value === 'all' ? undefined : statusTab.value,
    })
    if (seq !== listSeq || gen !== sessionGen() || accessDenied.value) return
    data.value = resp
    if (resp && resp.today) todayStr.value = resp.today
  } catch (e: any) {
    if (seq !== listSeq || gen !== sessionGen()) return
    errMsg.value = (e && e.message) || '加载挂账状况失败'
  } finally {
    if (seq === listSeq) loading.value = false
  }
}

async function openDetail(card: CreditCardItem) {
  if (accessDenied.value) return
  const seq = ++detailSeq
  const gen = sessionGen()
  detailOpen.value = true
  detailLoading.value = true
  confirmMode.value = ''
  channelOrder.value = null
  stopPoll()
  try {
    if (!repayWays.value.length) await loadRepayMethods()
    const d = await getCreditDetail(card.id)
    if (seq !== detailSeq || gen !== sessionGen() || !detailOpen.value || accessDenied.value) return
    detail.value = d
  } catch (e: any) {
    if (seq !== detailSeq || gen !== sessionGen()) return
    toast((e && e.message) || '加载挂账详情失败')
    detailOpen.value = false
  } finally {
    if (seq === detailSeq) detailLoading.value = false
  }
}

function closeDetail() {
  detailSeq++
  stopPoll()
  channelOrder.value = null
  confirmMode.value = ''
  detailOpen.value = false
}

function openConfirm(mode: 'repay' | 'audit' | 'unaudit' | 'revoke') {
  if (!detail.value) return
  if (mode === 'audit' && detail.value.tab.repayRevokeProcessing) {
    toast('通道原路退回处理中，请等待退款结果后再操作')
    return
  }
  if (mode === 'repay' && !pickedRepayWay.value) {
    toast('当前未开启任何可用回款方式，请先在门店支付方式中启用')
    return
  }
  reasonInput.value = mode === 'unaudit' ? '核对回款方式有误，反审处理' : (mode === 'revoke' ? '原路退回并改用其他方式回款' : '')
  confirmMode.value = mode
}

async function refreshDetailAndList(tabId: number) {
  const [d] = await Promise.all([
    getCreditDetail(tabId).catch(() => null),
    loadStatus(),
    refreshCredit().catch(() => {}),
  ])
  if (d) detail.value = d
}

async function submitConfirm() {
  if (actionBusy.value || !detail.value) return
  const tab = detail.value.tab
  const mode = confirmMode.value
  if (!mode) return
  actionBusy.value = true
  try {
    if (mode === 'repay') {
      const way = pickedRepayWay.value
      if (!way) return
      const isScan = way.legacyMethod === 1 || way.legacyMethod === 2
      const rid = opRid.get(`cr-repay-${tab.id}-${way.key}`)
      if (!detail.value.fakePay && isScan) {
        const res = await createCreditRepayChannel(tab.id, way.legacyMethod, way.id, rid)
        opRid.done()
        confirmMode.value = ''
        channelOrder.value = res
        startPollChannel(tab.id)
        return
      }
      await repayCreditOffline(tab.id, way.legacyMethod, way.id, rid)
      opRid.done()
      confirmMode.value = ''
      toast('已登记回款，进入待审核')
      await refreshDetailAndList(tab.id)
    } else if (mode === 'audit') {
      const rid = opRid.get(`cr-audit-${tab.id}`)
      await auditCreditRepay(tab.id, rid)
      opRid.done()
      confirmMode.value = ''
      toast('审核通过')
      await refreshDetailAndList(tab.id)
    } else if (mode === 'unaudit') {
      const rid = opRid.get(`cr-unaudit-${tab.id}`)
      await unauditCreditRepay(tab.id, reasonInput.value.trim() || '反审回退待审核', rid)
      opRid.done()
      confirmMode.value = ''
      toast('已反审，可撤销回款原路退回')
      await refreshDetailAndList(tab.id)
    } else if (mode === 'revoke') {
      const rid = opRid.get(`cr-revoke-${tab.id}`)
      await revokeCreditRepay(tab.id, reasonInput.value.trim() || '撤销回款原路退回', rid)
      opRid.done()
      confirmMode.value = ''
      toast('已撤销回款并原路退回，可重新选择方式回款')
      await refreshDetailAndList(tab.id)
    }
  } catch (e: any) {
    const code = Number(e && e.code)
    // 确定性通道拒退(1100047012)、通道配置不可用(1100047002/003)、状态机驳回或幂等冲突(1100017001)时必须重置 rid，防止下次点击复用已拒退 rid 形成死锁
    if ([1100047012, 1100047002, 1100047003, 1100017001, 1100059081, 1100059082, 1100059083, 1100059084].includes(code)) {
      opRid.done()
    }
    toast((e && e.message) || '操作失败，请重试')
  } finally {
    actionBusy.value = false
  }
}

function startPollChannel(tabId: number) {
  stopPoll()
  const gen = sessionGen()
  const startedAt = Date.now()
  pollTimer = setInterval(async () => {
    if (gen !== sessionGen() || accessDenied.value || !detailOpen.value || !channelOrder.value) {
      stopPoll()
      return
    }
    if (Date.now() - startedAt > POLL_MAX_MS) {
      stopPoll()
      toast('收款码等待超时，如客人已付款请点「刷新到账状态」')
      return
    }
    try {
      const d = await getCreditDetail(tabId)
      if (gen !== sessionGen() || !detailOpen.value) {
        stopPoll()
        return
      }
      if (d && d.tab && d.tab.settled) {
        stopPoll()
        channelOrder.value = null
        detail.value = d
        toast('线上通道回款已到账，进入待审核')
        loadStatus()
        refreshCredit().catch(() => {})
      }
    } catch (_) {
      // ignore transient poll error
    }
  }, 2500)
}

function copyPayCode() {
  if (!channelOrder.value || !channelOrder.value.codeContent) return
  uni.setClipboardData({
    data: channelOrder.value.codeContent,
    success: () => toast('收款链接已复制'),
  })
}

function onReasonInput(e: any) {
  reasonInput.value = String((e && e.detail && e.detail.value) || '')
}

onLoad(async () => {
  const st = await ensureReportReady(['credit_tabs', 'shift_close'])
  if (st === 'redirect') return
  if (st === 'error') {
    errMsg.value = '账号权限同步失败，请点击刷新重试'
    return
  }
  if (accessDenied.value) return
  await Promise.all([loadRepayMethods(), loadStatus()])
})

onShow(() => {
  if (accessDenied.value) {
    stopPoll()
    closeDetail()
    data.value = null
    return
  }
  if (channelOrder.value && detailOpen.value && detail.value && detail.value.tab && !detail.value.tab.settled) {
    startPollChannel(detail.value.tab.id)
  } else if (data.value && !detailOpen.value) {
    loadStatus()
  }
})

onHide(() => {
  stopPoll()
})

onUnmounted(() => {
  stopPoll()
})
</script>

<template>
  <view class="cs-page" data-qa="credit-status-page">
    <!-- 顶部栏 -->
    <view class="cs-head" :style="{ paddingTop: headPad + 'px' }">
      <view class="cs-head-row">
        <view class="cs-back" hover-class="k63-press" :hover-stay-time="70" data-qa="cs-back" @click="goBack()">‹</view>
        <view class="cs-head-mid">
          <view class="cs-title">挂账状况</view>
          <view class="cs-sub">挂账回款独立核算 · 不计入当日营业实收与盲盘现金</view>
        </view>
        <view class="cs-refresh" hover-class="k63-press" :hover-stay-time="70" data-qa="cs-refresh" @click="loadStatus()">刷新</view>
      </view>
    </view>

    <view v-if="accessDenied" class="cs-denied" data-qa="cs-denied">
      <view class="cs-denied-title">暂无访问权限</view>
      <view class="cs-denied-desc">{{ deniedMsg }}</view>
      <view class="cs-btn-ghost cs-denied-btn" @click="goBack()">返回上一页</view>
    </view>

    <scroll-view v-else scroll-y enhanced :show-scrollbar="false" class="cs-scroll">
      <view class="cs-wrap">
        <!-- 1. 顶部统计汇总卡片 -->
        <view class="cs-stat-card" data-qa="cs-summary-card">
          <view class="cs-stat-top">
            <view>
              <view class="cs-stat-lbl">筛选挂账总额（{{ summary.totalCount }} 笔）</view>
              <view class="cs-stat-hero font-mono-num">{{ money(summary.totalAmount) }}</view>
            </view>
            <view class="cs-stat-repaid-box">
              <view class="cs-stat-lbl">累计已回款</view>
              <view class="cs-stat-repaid font-mono-num">{{ money(summary.repaidAmount) }}</view>
            </view>
          </view>
          <view class="cs-stat-grid">
            <view class="cs-stat-cell" @click="statusTab = 'unpaid'; loadStatus()">
              <text class="cs-cell-lbl">未回款 · {{ summary.unpaidCount }}笔</text>
              <text class="cs-cell-val cs-val-red font-mono-num">{{ money(summary.unpaidAmount) }}</text>
            </view>
            <view class="cs-stat-cell cs-cell-sep" @click="statusTab = 'pending_audit'; loadStatus()">
              <text class="cs-cell-lbl">待审核 · {{ summary.pendingAuditCount }}笔</text>
              <text class="cs-cell-val cs-val-amber font-mono-num">{{ money(summary.pendingAuditAmount) }}</text>
            </view>
            <view class="cs-stat-cell cs-cell-sep" @click="statusTab = 'audited'; loadStatus()">
              <text class="cs-cell-lbl">已审核 · {{ summary.auditedCount }}笔</text>
              <text class="cs-cell-val cs-val-green font-mono-num">{{ money(summary.auditedAmount) }}</text>
            </view>
          </view>
          <view v-if="summary.byMethod && summary.byMethod.length" class="cs-method-strip">
            <text class="cs-ms-lbl">回款渠道：</text>
            <view class="cs-ms-list">
              <view v-for="ms in summary.byMethod" :key="ms.key" class="cs-ms-chip font-mono-num">
                {{ ms.label }} {{ money(ms.amount) }} ({{ ms.count }})
              </view>
            </view>
          </view>
        </view>

        <!-- 2. 状态速筛 + 4 维筛选条 -->
        <view class="cs-filter-box" data-qa="cs-filter-box">
          <!-- 状态 Tabs -->
          <view class="cs-status-tabs">
            <view
              v-for="st in STATUS_TABS"
              :key="st.id"
              class="cs-st-tab"
              :class="statusTab === st.id ? 'cs-st-tab-on' : ''"
              :data-qa="'cs-st-' + st.id"
              @click="statusTab = st.id; loadStatus()"
            >{{ st.label }}</view>
          </view>

          <!-- 时间筛选 -->
          <view class="cs-time-row">
            <view
              v-for="tp in TIME_PRESETS"
              :key="tp.id"
              class="cs-pill"
              :class="timePreset === tp.id ? 'cs-pill-on' : ''"
              :data-qa="'cs-time-' + tp.id"
              @click="selectTimePreset(tp.id)"
            >{{ tp.label }}</view>
          </view>
          <view v-if="timePreset === 'custom'" class="cs-custom-date">
            <picker mode="date" :value="fromDate" @change="onFromPick">
              <view class="cs-date-chip font-mono-num">{{ fromDate || '开始营业日' }}</view>
            </picker>
            <text class="cs-date-sep">至</text>
            <picker mode="date" :value="toDate" @change="onToPick">
              <view class="cs-date-chip font-mono-num">{{ toDate || '结束营业日' }}</view>
            </picker>
          </view>

          <!-- 签单人 / 桌台 / 回款方式 三维筛选下拉 -->
          <view class="cs-dim-row">
            <view
              class="cs-dim-btn"
              :class="(filterSigner || filterStaffId) ? 'cs-dim-btn-on' : ''"
              data-qa="cs-filter-signer"
              @click="pickerSheet = 'signer'"
            >
              <text class="cs-dim-txt">{{ filterSigner || '全部签单人' }}</text>
              <text class="cs-dim-arr">▾</text>
            </view>
            <view
              class="cs-dim-btn"
              :class="filterTable ? 'cs-dim-btn-on' : ''"
              data-qa="cs-filter-table"
              @click="pickerSheet = 'table'"
            >
              <text class="cs-dim-txt">{{ filterTable ? (filterTable + '桌') : '全部桌台' }}</text>
              <text class="cs-dim-arr">▾</text>
            </view>
            <view
              class="cs-dim-btn"
              :class="filterMethodKey ? 'cs-dim-btn-on' : ''"
              data-qa="cs-filter-method"
              @click="pickerSheet = 'method'"
            >
              <text class="cs-dim-txt">{{ selectedMethodLabel }}</text>
              <text class="cs-dim-arr">▾</text>
            </view>
            <view v-if="activeFilterCount > 0" class="cs-reset-btn" data-qa="cs-filter-reset" @click="resetFilters()">重置</view>
          </view>
        </view>

        <!-- 3. 挂账卡片列表 -->
        <view v-if="errMsg" class="cs-empty cs-val-red">{{ errMsg }}</view>
        <view v-else-if="loading && !cards.length" class="cs-empty">加载中…</view>
        <view v-else-if="!cards.length" class="cs-empty">当前筛选条件下暂无挂账记录</view>
        <view v-else class="cs-list">
          <view
            v-for="c in cards"
            :key="c.id"
            class="cs-card"
            hover-class="k63-press"
            :hover-stay-time="70"
            :data-qa="'cs-card-' + c.id"
            @click="openDetail(c)"
          >
            <view class="cs-card-top">
              <view class="cs-card-who">
                <text class="cs-card-signer">{{ c.signer }}</text>
                <text class="cs-card-tbl">{{ c.tableNo }}</text>
                <view
                  class="cs-stage-badge"
                  :class="stageBadgeCls(c.stageCode)"
                >{{ c.stageLabel }}</view>
              </view>
              <view class="cs-card-amt font-mono-num">{{ money(c.amount) }}</view>
            </view>

            <view class="cs-card-meta font-mono-num">
              <text>签单 {{ c.bizDate || '' }} {{ fmtDt(c.signedAt) }}</text>
              <text v-if="c.note"> · {{ c.note }}</text>
            </view>

            <!-- 卡片底部回款支付方式与回款金额 -->
            <view class="cs-card-foot">
              <view v-if="c.settled" class="cs-repay-info">
                <text class="cs-repay-way">{{ c.repaidPayMethodName || '已回款' }}</text>
                <text class="cs-repay-val font-mono-num">回款 {{ money(c.repaidAmount) }}</text>
                <text v-if="c.auditedByName && c.stageCode === 'audited'" class="cs-repay-aud">· {{ c.auditedByName }}审</text>
              </view>
              <view v-else class="cs-repay-info">
                <text class="cs-repay-wait">待收款核销</text>
              </view>
              <text class="cs-card-go">查看明细 ›</text>
            </view>
          </view>
          <view v-if="data && data.truncated" class="cs-trunc-tip">当前展示前 500 条，上方统计已包含全部 {{ data.totalMatched }} 笔记录</view>
        </view>
      </view>
    </scroll-view>

    <!-- 筛选下拉抽屉（签单人 / 桌台 / 回款方式） -->
    <view v-if="pickerSheet" class="cs-mask" @click="pickerSheet = ''">
      <view class="cs-picker-sheet" @click.stop>
        <view class="cs-ps-head">
          <text class="cs-ps-title">
            {{ pickerSheet === 'signer' ? '按签单人筛选' : pickerSheet === 'table' ? '按桌台筛选' : '按回款方式筛选' }}
          </text>
          <text class="cs-ps-close" @click="pickerSheet = ''">完成</text>
        </view>
        <scroll-view scroll-y class="cs-ps-scroll">
          <template v-if="pickerSheet === 'signer'">
            <view class="cs-ps-opt" :class="!filterSigner && !filterStaffId ? 'cs-ps-opt-on' : ''" @click="pickSigner('', null)">
              <text>全部签单人</text>
            </view>
            <view
              v-for="s in (data && data.signers) || []"
              :key="(s.creditStaffId || '') + ':' + s.signer"
              class="cs-ps-opt"
              :class="(s.creditStaffId && filterStaffId === s.creditStaffId) || (!s.creditStaffId && filterSigner === s.signer) ? 'cs-ps-opt-on' : ''"
              @click="pickSigner(s.signer, s.creditStaffId)"
            >
              <text>{{ s.signer }}</text>
              <text class="cs-ps-cnt font-mono-num">{{ s.count }} 笔</text>
            </view>
          </template>
          <template v-else-if="pickerSheet === 'table'">
            <view class="cs-ps-opt" :class="!filterTable ? 'cs-ps-opt-on' : ''" @click="pickTable('')">
              <text>全部桌台</text>
            </view>
            <view
              v-for="tb in (data && data.tables) || []"
              :key="tb"
              class="cs-ps-opt"
              :class="filterTable === tb ? 'cs-ps-opt-on' : ''"
              @click="pickTable(tb)"
            >
              <text>{{ tb }}</text>
            </view>
          </template>
          <template v-else-if="pickerSheet === 'method'">
            <view class="cs-ps-opt" :class="!filterMethodKey ? 'cs-ps-opt-on' : ''" @click="pickMethodFilter('')">
              <text>全部回款方式</text>
            </view>
            <view class="cs-ps-opt" :class="isMethodFilterUnpaid ? 'cs-ps-opt-on' : ''" @click="pickMethodFilter('unpaid')">
              <text>未回款</text>
            </view>
            <view
              v-for="m in (data && data.repayMethods) || []"
              :key="m.key"
              class="cs-ps-opt"
              :class="filterMethodKey === m.key ? 'cs-ps-opt-on' : ''"
              @click="pickMethodFilter(m.key)"
            >
              <text>{{ m.label }}</text>
            </view>
          </template>
        </scroll-view>
      </view>
    </view>

    <!-- 挂账卡片详情 + 订单消费明细 + 状态机操作抽屉 -->
    <view v-if="detailOpen" class="cs-mask" data-qa="cs-detail-drawer" @click="closeDetail()">
      <view class="cs-detail-sheet" @click.stop>
        <view class="cs-ds-head">
          <view class="cs-back" @click="closeDetail()">‹</view>
          <view class="cs-ds-title-wrap">
            <view class="cs-title">挂账订单明细</view>
            <view v-if="detail && detail.tab" class="cs-sub font-mono-num">
              {{ detail.tab.signer }} · {{ detail.tab.tableNo }} · 挂账 {{ money(detail.tab.amount) }}
            </view>
          </view>
          <view
            v-if="detail && detail.tab"
            class="cs-stage-badge"
            :class="stageBadgeCls(detail.tab.stageCode)"
          >{{ detail.tab.stageLabel }}</view>
        </view>

        <view v-if="detailLoading" class="cs-empty">正在读取订单明细…</view>
        <scroll-view v-else-if="detail" scroll-y class="cs-ds-scroll">
          <view class="cs-ds-body">
            <!-- 挂账状态与回款信息 -->
            <view class="cs-sec-card">
              <view class="cs-sec-title">挂账与回款信息</view>
              <view class="cs-kv"><text class="cs-k">签单人 / 桌台</text><text class="cs-v">{{ detail.tab.signer }} · {{ detail.tab.tableNo }}</text></view>
              <view class="cs-kv"><text class="cs-k">签单营业日</text><text class="cs-v font-mono-num">{{ detail.tab.bizDate || '-' }} · {{ fmtDt(detail.tab.signedAt) }}</text></view>
              <view class="cs-kv"><text class="cs-k">经手签单</text><text class="cs-v">{{ detail.tab.signedByName || '-' }}</text></view>
              <view class="cs-kv"><text class="cs-k">挂账金额</text><text class="cs-v font-mono-num cs-val-red">{{ money(detail.tab.amount) }}</text></view>
              <view v-if="detail.tab.note" class="cs-kv"><text class="cs-k">备注</text><text class="cs-v">{{ detail.tab.note }}</text></view>
              <template v-if="detail.tab.settled">
                <view class="cs-kv"><text class="cs-k">回款方式</text><text class="cs-v">{{ detail.tab.repaidPayMethodName || '-' }}{{ detail.tab.channelRepay ? '（线上通道）' : '' }}</text></view>
                <view class="cs-kv"><text class="cs-k">回款金额</text><text class="cs-v font-mono-num cs-val-green">{{ money(detail.tab.repaidAmount) }}</text></view>
                <view class="cs-kv"><text class="cs-k">回款登记</text><text class="cs-v font-mono-num">{{ detail.tab.repaidByName || '-' }} · {{ fmtDt(detail.tab.repaidAt) }}</text></view>
                <view v-if="detail.tab.stageCode === 'audited'" class="cs-kv">
                  <text class="cs-k">审核通过</text>
                  <text class="cs-v font-mono-num">{{ detail.tab.auditedByName || '-' }} · {{ fmtDt(detail.tab.auditedAt) }}</text>
                </view>
              </template>
              <view v-if="detail.tab.unauditReason" class="cs-kv">
                <text class="cs-k">最近反审</text>
                <text class="cs-v">{{ detail.tab.unauditedByName }} · {{ detail.tab.unauditReason }}</text>
              </view>
            </view>

            <!-- 挂账订单消费明细 -->
            <view v-if="detail.order" class="cs-sec-card" data-qa="cs-order-items">
              <view class="cs-sec-title">订单消费明细（#{{ detail.order.orderId }}）</view>
              <view class="cs-kv"><text class="cs-k">营销归属 / 开台人</text><text class="cs-v">{{ detail.order.staffName || '自来客' }} / {{ detail.order.openedByName || '-' }}</text></view>
              <view class="cs-kv">
                <text class="cs-k">消费原价 / 应收</text>
                <text class="cs-v font-mono-num">{{ money(detail.order.totalAmount) }} / {{ money(detail.order.payAmount) }}</text>
              </view>
              <view v-if="detail.order.payments && detail.order.payments.length" class="cs-kv">
                <text class="cs-k">原单已付渠道</text>
                <view class="cs-v font-mono-num">
                  <text v-for="(p, idx) in detail.order.payments" :key="idx">{{ idx > 0 ? ' · ' : '' }}{{ p.label }} {{ money(p.amount) }}</text>
                </view>
              </view>
              <view class="cs-items-list">
                <view v-for="it in detail.order.items" :key="it.id" class="cs-item-row">
                  <view class="cs-item-l">
                    <text class="cs-item-nm">{{ it.productName }}</text>
                    <text v-if="it.specText" class="cs-item-sp">{{ it.specText }}</text>
                    <text class="cs-item-by">下单：{{ it.orderedByName || '-' }}<text v-if="it.giftQuantity > 0"> · 赠{{ it.giftQuantity }}</text><text v-if="it.voidQuantity > 0"> · 退{{ it.voidQuantity }}</text></text>
                  </view>
                  <view class="cs-item-r font-mono-num">
                    <text class="cs-item-qty">×{{ Math.max(0, it.quantity - it.voidQuantity) }}{{ it.unitName || '份' }}</text>
                    <text class="cs-item-amt">{{ money(it.lineAmount) }}</text>
                  </view>
                </view>
              </view>
            </view>

            <!-- 回款方式选择（仅未回款态展示） -->
            <view v-if="detail.tab.stageCode === 'unpaid' && detail.canRepay" class="cs-sec-card" data-qa="cs-repay-picker">
              <view class="cs-sec-title">选择回款支付方式</view>
              <view class="cs-way-grid">
                <view
                  v-for="w in repayWays"
                  :key="w.key"
                  class="cs-way-pill"
                  :class="pickedWayKey === w.key ? 'cs-way-pill-on' : ''"
                  :data-qa="'cs-way-' + w.key"
                  @click="pickedWayKey = w.key"
                >{{ w.label }}</view>
              </view>
              <view v-if="channelOrder" class="cs-qr-box" data-qa="cs-channel-qr">
                <view class="cs-qr-tip">请客人使用微信/支付宝扫码支付 {{ money(channelOrder.amount) }}</view>
                <view v-if="channelQrUrl" class="cs-qr-white">
                  <image :src="channelQrUrl" mode="aspectFit" class="cs-qr-img" />
                </view>
                <view class="cs-qr-no font-mono-num">通道流水：{{ channelOrder.payNo }}</view>
                <view class="cs-qr-acts">
                  <view class="cs-btn-ghost" @click="copyPayCode()">复制收款链接</view>
                  <view class="cs-btn-ghost" @click="refreshDetailAndList(detail.tab.id)">刷新到账状态</view>
                </view>
              </view>
            </view>

            <!-- 操作审计轨迹 -->
            <view v-if="detail.logs && detail.logs.length" class="cs-sec-card">
              <view class="cs-sec-title">回款与审核轨迹</view>
              <view v-for="lg in detail.logs" :key="lg.id" class="cs-log-row">
                <view class="cs-log-top">
                  <text class="cs-log-act">{{ lg.actionLabel }}</text>
                  <text class="cs-log-dt font-mono-num">{{ fmtDt(lg.operatedAt) }}</text>
                </view>
                <view class="cs-log-sub">
                  <text>{{ lg.operatorName }}</text>
                  <text v-if="lg.payMethodName"> · {{ lg.payMethodName }}</text>
                  <text v-if="lg.amount > 0" class="font-mono-num"> · {{ money(lg.amount) }}</text>
                  <text v-if="lg.reason"> · {{ lg.reason }}</text>
                </view>
              </view>
            </view>
          </view>
        </scroll-view>

        <!-- 底部状态驱动操作栏 -->
        <view v-if="detail && detail.tab" class="cs-ds-foot">
          <template v-if="detail.tab.stageCode === 'unpaid'">
            <view
              v-if="detail.canRepay"
              class="cs-btn-primary"
              data-qa="cs-act-repay"
              @click="openConfirm('repay')"
            >确认回款 {{ money(detail.tab.amount) }}（{{ pickedRepayWay ? pickedRepayWay.label : '选择方式' }}）</view>
            <view v-else class="cs-foot-hint">当前职位无登记回款权限</view>
          </template>
          <template v-else-if="detail.tab.stageCode === 'pending_audit'">
            <view v-if="detail.tab.repayRevokeProcessing" class="cs-revoke-banner" data-qa="cs-revoke-processing">
              通道原路退回处理中，请点击右侧按钮续查退款状态（处理期间暂不可审核）
            </view>
            <view class="cs-foot-pair">
              <view
                v-if="detail.canRevokeRepay && !detail.tab.legacyRepay"
                class="cs-btn-danger"
                data-qa="cs-act-revoke"
                @click="openConfirm('revoke')"
              >{{ detail.tab.repayRevokeProcessing ? '继续查询原路退回' : '撤销回款（原路退回）' }}</view>
              <view
                v-if="detail.canAudit && !detail.tab.repayRevokeProcessing"
                class="cs-btn-primary"
                data-qa="cs-act-audit"
                @click="openConfirm('audit')"
              >审核通过</view>
            </view>
          </template>
          <template v-else-if="detail.tab.stageCode === 'audited'">
            <view v-if="detail.tab.legacyRepay" class="cs-foot-hint">历史旧版已入实收回款记录，已归档锁定</view>
            <view
              v-else-if="detail.canUnaudit"
              class="cs-btn-warn"
              data-qa="cs-act-unaudit"
              @click="openConfirm('unaudit')"
            >反审（退回待审核后可撤销原路退回）</view>
            <view v-else class="cs-foot-hint">已审核归档 · 仅店主或管理员可反审</view>
          </template>
        </view>
      </view>
    </view>

    <!-- 黑曜石二次确认弹窗 -->
    <view v-if="confirmMode && detail" class="cs-mask cs-mask-top" data-qa="cs-confirm-sheet" @click="confirmMode = ''">
      <view class="cs-confirm-box" @click.stop>
        <view class="cs-cf-title">
          {{ confirmMode === 'repay' ? '确认登记挂账回款'
            : confirmMode === 'audit' ? '确认审核通过'
            : confirmMode === 'unaudit' ? '确认反审此笔回款'
            : '确认撤销回款并原路退回' }}
        </view>
        <view class="cs-cf-desc">
          <template v-if="confirmMode === 'repay'">
            将「{{ detail.tab.signer }} · {{ detail.tab.tableNo }}」挂账 {{ money(detail.tab.amount) }} 以「{{ pickedRepayWay ? pickedRepayWay.label : '' }}」方式登记回款并进入待审核（不计入当日营业实收与盲盘现金）。
          </template>
          <template v-else-if="confirmMode === 'audit'">
            确认已核实「{{ detail.tab.repaidPayMethodName }} {{ money(detail.tab.repaidAmount) }}」回款到账？审核后状态转为已审核。
          </template>
          <template v-else-if="confirmMode === 'unaudit'">
            反审后该笔挂账将回退至「待审核」，随后可操作撤销原路退回并重新选择回款方式。
          </template>
          <template v-else>
            将把「{{ detail.tab.repaidPayMethodName }} {{ money(detail.tab.repaidAmount) }}」原路退回（线上通道将触发原路退款），挂账恢复为「未回款」并可重新回款。
          </template>
        </view>
        <input
          v-if="confirmMode === 'unaudit' || confirmMode === 'revoke'"
          type="text"
          :value="reasonInput"
          maxlength="120"
          placeholder="填写操作原因（选填）"
          placeholder-style="color:#6E7488"
          class="cs-cf-input"
          @input="onReasonInput"
        />
        <view class="cs-cf-acts">
          <view class="cs-btn-ghost" @click="confirmMode = ''">取消</view>
          <view
            class="cs-btn-primary"
            :class="confirmBtnCls"
            data-qa="cs-confirm-ok"
            @click="submitConfirm()"
          >{{ actionBusy ? '处理中…' : '确认执行' }}</view>
        </view>
      </view>
    </view>
  </view>
</template>

<style scoped>
.cs-page {
  height: 100vh;
  background: #060609;
  color: #F4F6FA;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}
.cs-head {
  padding: 12px 14px 10px;
  border-bottom: 0.5px solid rgba(255, 255, 255, 0.08);
  background: linear-gradient(180deg, #111118 0%, #09090E 100%);
  flex-shrink: 0;
}
.cs-head-row {
  display: flex;
  align-items: center;
  gap: 10px;
}
.cs-back {
  width: 32px;
  height: 32px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.08);
  border: 0.5px solid rgba(255, 255, 255, 0.12);
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 18px;
  color: #F4F6FA;
  flex-shrink: 0;
}
.cs-head-mid {
  flex: 1;
  min-width: 0;
}
.cs-title {
  font-size: 15px;
  font-weight: 600;
  color: #F4F6FA;
}
.cs-sub {
  font-size: 10.5px;
  color: #8E95A8;
  margin-top: 2px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.cs-refresh {
  padding: 5px 11px;
  border-radius: 999px;
  font-size: 11px;
  color: #D7DCE8;
  background: rgba(255, 255, 255, 0.07);
  border: 0.5px solid rgba(255, 255, 255, 0.12);
  flex-shrink: 0;
}
.cs-scroll {
  flex: 1;
  height: 0;
}
.cs-wrap {
  padding: 12px 14px calc(28px + env(safe-area-inset-bottom));
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.cs-stat-card {
  border-radius: 18px;
  padding: 14px;
  background: radial-gradient(ellipse 80% 50% at 15% 0%, rgba(196, 37, 61, 0.16), transparent 68%), #111118;
  border: 0.5px solid rgba(255, 255, 255, 0.11);
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.cs-stat-top {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 10px;
}
.cs-stat-lbl {
  font-size: 11px;
  color: #8E95A8;
}
.cs-stat-hero {
  font-size: 24px;
  font-weight: 700;
  color: #F4F6FA;
  margin-top: 3px;
}
.cs-stat-repaid-box {
  text-align: right;
}
.cs-stat-repaid {
  font-size: 15px;
  font-weight: 600;
  color: #6CE0A4;
  margin-top: 3px;
}
.cs-stat-grid {
  display: flex;
  border-top: 0.5px solid rgba(255, 255, 255, 0.08);
  padding-top: 10px;
}
.cs-stat-cell {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 3px;
  padding: 0 6px;
}
.cs-cell-sep {
  border-left: 0.5px solid rgba(255, 255, 255, 0.08);
}
.cs-cell-lbl {
  font-size: 10.5px;
  color: #8E95A8;
}
.cs-cell-val {
  font-size: 13.5px;
  font-weight: 600;
}
.cs-val-red { color: #F06A7E; }
.cs-val-amber { color: #F5C369; }
.cs-val-green { color: #6CE0A4; }
.cs-method-strip {
  border-top: 0.5px solid rgba(255, 255, 255, 0.07);
  padding-top: 8px;
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.cs-ms-lbl {
  font-size: 10.5px;
  color: #8E95A8;
}
.cs-ms-list {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.cs-ms-chip {
  font-size: 10.5px;
  color: #DCE1EE;
  padding: 3px 8px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.06);
  border: 0.5px solid rgba(255, 255, 255, 0.09);
}
.cs-filter-box {
  border-radius: 16px;
  padding: 10px 12px;
  background: #101017;
  border: 0.5px solid rgba(255, 255, 255, 0.09);
  display: flex;
  flex-direction: column;
  gap: 9px;
}
.cs-status-tabs {
  display: flex;
  gap: 6px;
}
.cs-st-tab {
  flex: 1;
  text-align: center;
  padding: 6px 0;
  border-radius: 10px;
  font-size: 11.5px;
  color: #939AB0;
  background: rgba(255, 255, 255, 0.04);
}
.cs-st-tab-on {
  color: #09090D;
  font-weight: 600;
  background: linear-gradient(135deg, #F4F6FA 0%, #C8CFDF 100%);
}
.cs-time-row {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.cs-pill {
  padding: 4px 10px;
  border-radius: 999px;
  font-size: 11px;
  color: #98A0B6;
  background: rgba(255, 255, 255, 0.05);
  border: 0.5px solid rgba(255, 255, 255, 0.08);
}
.cs-pill-on {
  color: #F4F6FA;
  border-color: rgba(196, 37, 61, 0.65);
  background: rgba(196, 37, 61, 0.22);
}
.cs-custom-date {
  display: flex;
  align-items: center;
  gap: 8px;
}
.cs-date-chip {
  padding: 5px 10px;
  border-radius: 10px;
  font-size: 11.5px;
  color: #F4F6FA;
  background: #171722;
  border: 0.5px solid rgba(255, 255, 255, 0.12);
}
.cs-date-sep {
  font-size: 11px;
  color: #7D8498;
}
.cs-dim-row {
  display: flex;
  align-items: center;
  gap: 6px;
}
.cs-dim-btn {
  flex: 1;
  min-width: 0;
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 6px 8px;
  border-radius: 10px;
  background: #171722;
  border: 0.5px solid rgba(255, 255, 255, 0.1);
  font-size: 11px;
  color: #B4BCCE;
}
.cs-dim-btn-on {
  border-color: rgba(196, 37, 61, 0.55);
  color: #F4F6FA;
}
.cs-dim-txt {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.cs-dim-arr {
  font-size: 10px;
  color: #7D8498;
  margin-left: 3px;
}
.cs-reset-btn {
  padding: 6px 9px;
  border-radius: 10px;
  font-size: 11px;
  color: #F06A7E;
  background: rgba(196, 37, 61, 0.14);
  flex-shrink: 0;
}
.cs-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.cs-card {
  border-radius: 16px;
  padding: 12px 14px;
  background: linear-gradient(180deg, #14141D 0%, #0E0E15 100%);
  border: 0.5px solid rgba(255, 255, 255, 0.1);
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.cs-card-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.cs-card-who {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
  flex: 1;
}
.cs-card-signer {
  font-size: 13.5px;
  font-weight: 600;
  color: #F4F6FA;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.cs-card-tbl {
  font-size: 11px;
  color: #D7DCE8;
  padding: 1px 6px;
  border-radius: 6px;
  background: rgba(255, 255, 255, 0.08);
  flex-shrink: 0;
}
.cs-stage-badge {
  font-size: 10px;
  padding: 2px 7px;
  border-radius: 999px;
  flex-shrink: 0;
}
.cs-b-unpaid { background: rgba(240, 106, 126, 0.18); color: #F06A7E; }
.cs-b-pending { background: rgba(245, 195, 105, 0.18); color: #F5C369; }
.cs-b-audited { background: rgba(108, 224, 164, 0.18); color: #6CE0A4; }
.cs-card-amt {
  font-size: 15px;
  font-weight: 700;
  color: #F4F6FA;
  flex-shrink: 0;
}
.cs-card-meta {
  font-size: 11px;
  color: #848B9F;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.cs-card-foot {
  border-top: 0.5px solid rgba(255, 255, 255, 0.07);
  padding-top: 7px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.cs-repay-info {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
  flex: 1;
  flex-wrap: wrap;
}
.cs-repay-way {
  font-size: 11px;
  color: #E7ECF6;
  padding: 2px 7px;
  border-radius: 6px;
  background: rgba(255, 255, 255, 0.08);
}
.cs-repay-val {
  font-size: 11.5px;
  color: #6CE0A4;
  font-weight: 600;
}
.cs-repay-aud {
  font-size: 10.5px;
  color: #8E95A8;
}
.cs-repay-wait {
  font-size: 11px;
  color: #F06A7E;
}
.cs-card-go {
  font-size: 11px;
  color: #9AA2B8;
  flex-shrink: 0;
}
.cs-empty {
  padding: 44px 16px;
  text-align: center;
  font-size: 12.5px;
  color: #7D8498;
}
.cs-trunc-tip {
  text-align: center;
  font-size: 10.5px;
  color: #7D8498;
  padding: 6px 0;
}
.cs-mask {
  position: fixed;
  inset: 0;
  z-index: 60;
  background: rgba(0, 0, 0, 0.78);
  display: flex;
  flex-direction: column;
  justify-content: flex-end;
}
.cs-mask-top {
  z-index: 80;
  justify-content: center;
  align-items: center;
  padding: 20px;
}
.cs-picker-sheet {
  max-height: 62vh;
  background: #12121A;
  border-radius: 20px 20px 0 0;
  border-top: 0.5px solid rgba(255, 255, 255, 0.14);
  display: flex;
  flex-direction: column;
  overflow: hidden;
  padding-bottom: env(safe-area-inset-bottom);
}
.cs-ps-head {
  padding: 12px 16px;
  border-bottom: 0.5px solid rgba(255, 255, 255, 0.08);
  display: flex;
  justify-content: space-between;
  align-items: center;
}
.cs-ps-title { font-size: 14px; font-weight: 600; color: #F4F6FA; }
.cs-ps-close { font-size: 12px; color: #A6AEBF; }
.cs-ps-scroll { max-height: 50vh; }
.cs-ps-opt {
  padding: 12px 16px;
  border-bottom: 0.5px solid rgba(255, 255, 255, 0.05);
  display: flex;
  justify-content: space-between;
  align-items: center;
  font-size: 13px;
  color: #D2D8E6;
}
.cs-ps-opt-on { color: #F06A7E; font-weight: 600; background: rgba(196, 37, 61, 0.08); }
.cs-ps-cnt { font-size: 11px; color: #848B9F; }
.cs-detail-sheet {
  height: 86vh;
  background: linear-gradient(180deg, #13131C 0%, #09090E 100%);
  border-radius: 22px 22px 0 0;
  border-top: 0.5px solid rgba(255, 255, 255, 0.14);
  display: flex;
  flex-direction: column;
  overflow: hidden;
}
.cs-ds-head {
  padding: 12px 14px;
  border-bottom: 0.5px solid rgba(255, 255, 255, 0.08);
  display: flex;
  align-items: center;
  gap: 10px;
  flex-shrink: 0;
}
.cs-ds-title-wrap { flex: 1; min-width: 0; }
.cs-ds-scroll { flex: 1; height: 0; }
.cs-ds-body {
  padding: 12px 14px 20px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.cs-sec-card {
  border-radius: 14px;
  padding: 12px;
  background: rgba(255, 255, 255, 0.035);
  border: 0.5px solid rgba(255, 255, 255, 0.08);
  display: flex;
  flex-direction: column;
  gap: 7px;
}
.cs-sec-title {
  font-size: 12px;
  font-weight: 600;
  color: #E7ECF6;
  margin-bottom: 2px;
}
.cs-kv {
  display: flex;
  justify-content: space-between;
  gap: 10px;
  font-size: 11.5px;
}
.cs-k { color: #848B9F; flex-shrink: 0; }
.cs-v { color: #E7ECF6; text-align: right; word-break: break-all; }
.cs-items-list {
  border-top: 0.5px solid rgba(255, 255, 255, 0.07);
  padding-top: 6px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.cs-item-row {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 10px;
}
.cs-item-l { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 2px; }
.cs-item-nm { font-size: 12.5px; color: #F4F6FA; font-weight: 500; }
.cs-item-sp { font-size: 10.5px; color: #8E95A8; }
.cs-item-by { font-size: 10.5px; color: #757C90; }
.cs-item-r { text-align: right; flex-shrink: 0; display: flex; flex-direction: column; gap: 2px; }
.cs-item-qty { font-size: 11px; color: #9DA5BA; }
.cs-item-amt { font-size: 12.5px; color: #F4F6FA; font-weight: 600; }
.cs-way-grid {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.cs-way-pill {
  padding: 7px 14px;
  border-radius: 999px;
  font-size: 12px;
  color: #C7CEE0;
  background: rgba(255, 255, 255, 0.06);
  border: 0.5px solid rgba(255, 255, 255, 0.12);
}
.cs-way-pill-on {
  color: #09090D;
  font-weight: 600;
  background: linear-gradient(135deg, #F4F6FA 0%, #C8CFDF 100%);
  border-color: transparent;
}
.cs-qr-box {
  margin-top: 8px;
  padding: 12px;
  border-radius: 14px;
  background: rgba(196, 37, 61, 0.1);
  border: 0.5px solid rgba(196, 37, 61, 0.35);
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
}
.cs-qr-tip { font-size: 12px; color: #F4F6FA; text-align: center; }
.cs-qr-white {
  background: #FFFFFF;
  padding: 12px;
  border-radius: 12px;
  display: flex;
  align-items: center;
  justify-content: center;
}
.cs-qr-img {
  width: 180px;
  height: 180px;
  display: block;
}
.cs-qr-no { font-size: 10.5px; color: #A6AEBF; word-break: break-all; text-align: center; }
.cs-qr-acts { display: flex; gap: 8px; width: 100%; }
.cs-revoke-banner {
  margin-bottom: 8px;
  padding: 8px 10px;
  border-radius: 10px;
  font-size: 11.5px;
  line-height: 1.45;
  color: #F5C369;
  background: rgba(245, 195, 105, 0.12);
  border: 0.5px solid rgba(245, 195, 105, 0.38);
}
.cs-denied {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  padding: 32px 24px;
  gap: 10px;
}
.cs-denied-title { font-size: 16px; font-weight: 600; color: #F4F6FA; }
.cs-denied-desc { font-size: 12.5px; color: #8E95A8; text-align: center; line-height: 1.5; }
.cs-denied-btn { flex: none; padding: 9px 24px; margin-top: 6px; }
.cs-log-row {
  padding: 6px 0;
  border-top: 0.5px solid rgba(255, 255, 255, 0.06);
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.cs-log-top { display: flex; justify-content: space-between; font-size: 11.5px; }
.cs-log-act { color: #E7ECF6; font-weight: 500; }
.cs-log-dt { color: #848B9F; font-size: 10.5px; }
.cs-log-sub { font-size: 11px; color: #8E95A8; }
.cs-ds-foot {
  padding: 10px 14px calc(16px + env(safe-area-inset-bottom));
  border-top: 0.5px solid rgba(255, 255, 255, 0.09);
  background: #0B0B11;
  flex-shrink: 0;
}
.cs-foot-pair { display: flex; gap: 10px; }
.cs-foot-hint { text-align: center; font-size: 12px; color: #848B9F; padding: 8px 0; }
.cs-btn-primary {
  flex: 1;
  text-align: center;
  padding: 11px 14px;
  border-radius: 999px;
  font-size: 13px;
  font-weight: 600;
  color: #09090D;
  background: linear-gradient(135deg, #F4F6FA 0%, #C8CFDF 100%);
}
.cs-btn-danger {
  flex: 1;
  text-align: center;
  padding: 11px 12px;
  border-radius: 999px;
  font-size: 12.5px;
  font-weight: 600;
  color: #F06A7E;
  background: rgba(196, 37, 61, 0.16);
  border: 0.5px solid rgba(240, 106, 126, 0.45);
}
.cs-btn-danger-fill {
  color: #FFF;
  background: linear-gradient(135deg, #D9304E 0%, #A91D35 100%);
}
.cs-btn-warn {
  text-align: center;
  padding: 11px 14px;
  border-radius: 999px;
  font-size: 13px;
  font-weight: 600;
  color: #F5C369;
  background: rgba(245, 195, 105, 0.14);
  border: 0.5px solid rgba(245, 195, 105, 0.42);
}
.cs-btn-ghost {
  flex: 1;
  text-align: center;
  padding: 10px 12px;
  border-radius: 999px;
  font-size: 12.5px;
  color: #C7CEE0;
  background: rgba(255, 255, 255, 0.08);
}
.cs-confirm-box {
  width: 100%;
  max-width: 360px;
  border-radius: 20px;
  padding: 18px 16px;
  background: #14141E;
  border: 0.5px solid rgba(255, 255, 255, 0.15);
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.cs-cf-title { font-size: 15px; font-weight: 600; color: #F4F6FA; }
.cs-cf-desc { font-size: 12.5px; line-height: 1.5; color: #A6AEBF; }
.cs-cf-input {
  width: 100%;
  box-sizing: border-box;
  padding: 9px 12px;
  border-radius: 10px;
  background: #0B0B11;
  border: 0.5px solid rgba(255, 255, 255, 0.14);
  font-size: 12.5px;
  color: #F4F6FA;
}
.cs-cf-acts { display: flex; gap: 10px; margin-top: 4px; }
</style>
