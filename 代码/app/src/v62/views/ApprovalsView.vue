<script setup lang="ts">
defineOptions({ options: { virtualHost: true } })
// 0.9.0 #4 / 1.0.4 #3 (2A) 独立管理审批中心：退品 / 换品 / 超额赠 / 存酒入库 / 审核记录
// - 存酒入库审核权限已下沉至「员工与岗位」，管理审批页不再展示审核开关，仅按 canAuditWine 权限审核并禁非店主自审
import { computed, onMounted, ref, watch } from 'vue'
import { state as coreState, tmp as coreTmp, fmt, openOverlay } from '../core'
import { live, loadApprovalList, refreshApprovalSummary, reviewApprovalCenter } from '../live'
import { me } from '@/utils/session'
import { img } from '@/utils/format'
import { REQ_TYPE_VOID, REQ_TYPE_SWAP, REQ_TYPE_OVER_GIFT, REQ_TYPE_WINE_IN } from '@/api/bar'
import { parseDateMs } from '../logic/couponCombo'

const state = coreState as any
const tmp = coreTmp as any
type TabKey = 'void' | 'swap' | 'over_gift' | 'wine' | 'history'

const showWineTab = computed(() => !live.on || me.modules.includes('wine') || me.modulesOff.includes('wine'))
const tabs = computed<{ key: TabKey; label: string; qa: string }[]>(() => {
  const list: { key: TabKey; label: string; qa: string }[] = [
    { key: 'void', label: '退品', qa: 'appr-tab-void' },
    { key: 'swap', label: '换品', qa: 'appr-tab-swap' },
    { key: 'over_gift', label: '超额赠', qa: 'appr-tab-overgift' },
  ]
  if (showWineTab.value) {
    list.push({ key: 'wine', label: '存酒', qa: 'appr-tab-wine' })
  }
  list.push({ key: 'history', label: '记录', qa: 'appr-tab-history' })
  return list
})

const tab = ref<TabKey>('void')
const rows = ref<any[]>([])
const loading = ref(false)
const reviewingKey = ref<string>('')
let fetchSeq = 0

// 1.0.6 #2 审核记录筛选：桌台 / 审批类型 / 审核人（审核人严格按当前记录动态提取）
const hFilterOpen = ref(false)
const hTable = ref('')
const hType = ref<number>(0)
const hReviewer = ref('')

const historyTableOptions = computed<string[]>(() => {
  if (tab.value !== 'history') return []
  const set = new Set<string>()
  let hasEmpty = false
  rows.value.forEach((r: any) => {
    const tno = r && r.tableNo ? String(r.tableNo).trim() : ''
    if (tno) set.add(tno)
    else hasEmpty = true
  })
  const sorted = Array.from(set).sort((a, b) => a.localeCompare(b, 'zh-CN', { numeric: true }))
  if (hasEmpty) sorted.push('无桌台')
  return sorted
})

const historyTypeOptions = computed<{ val: number; label: string }[]>(() => {
  const list: { val: number; label: string }[] = [
    { val: 0, label: '全部类型' },
    { val: REQ_TYPE_VOID, label: '退品' },
    { val: REQ_TYPE_SWAP, label: '换品' },
    { val: REQ_TYPE_OVER_GIFT, label: '超额赠' },
  ]
  if (showWineTab.value || rows.value.some((r: any) => r && r.reqType === REQ_TYPE_WINE_IN)) {
    list.push({ val: REQ_TYPE_WINE_IN, label: '存酒入库' })
  }
  return list
})

const historyReviewerOptions = computed<string[]>(() => {
  if (tab.value !== 'history') return []
  const set = new Set<string>()
  rows.value.forEach((r: any) => {
    const nm = r && r.reviewerName ? String(r.reviewerName).trim() : ''
    if (nm) set.add(nm)
  })
  return Array.from(set)
})

const historyFilterCount = computed(() => {
  let n = 0
  if (hTable.value) n++
  if (hType.value) n++
  if (hReviewer.value) n++
  return n
})

const displayRows = computed<any[]>(() => {
  if (tab.value !== 'history') return rows.value
  const ft = hTable.value
  const ftp = hType.value
  const fr = hReviewer.value
  return rows.value.filter((r: any) => {
    if (ft) {
      const tno = r && r.tableNo ? String(r.tableNo).trim() : ''
      if (ft === '无桌台') {
        if (tno) return false
      } else if (tno !== ft) {
        return false
      }
    }
    if (ftp && Number(r && r.reqType ? r.reqType : 0) !== ftp) return false
    if (fr && String(r && r.reviewerName ? r.reviewerName : '').trim() !== fr) return false
    return true
  })
})

function resetHistoryFilters() {
  hTable.value = ''
  hType.value = 0
  hReviewer.value = ''
}

function goBack() {
  const wcb = tmp.returnToWorkClearBoard
  const retBoard = !!(wcb && wcb.mode === 'approvals')
  tmp.returnToWorkClearBoard = null
  state.subScreen = null
  if (retBoard) {
    state.tab = 'workbench'
    openOverlay('WorkClearBoardModal', {})
  }
}

const summary = computed(() => state.approvalSummary || {
  total: 0, voidCount: 0, swapCount: 0, overGiftCount: 0, wineCount: 0, wineAuditRequired: false, canAuditWine: false, canToggleWineAudit: false,
})

function tabCount(k: TabKey): number {
  const s = summary.value
  if (k === 'void') return s.voidCount || 0
  if (k === 'swap') return s.swapCount || 0
  if (k === 'over_gift') return s.overGiftCount || 0
  if (k === 'wine') return s.wineCount || 0
  return 0
}

function canReviewItem(r: any): boolean {
  if (!live.on) return true
  if (!r) return false
  if (r.reqType === REQ_TYPE_WINE_IN) {
    const canAudit = state.approvalSummary ? !!summary.value.canAuditWine : (!!me.owner || !!((me.perms as any) && (me.perms as any).canAuditWine))
    if (!canAudit) return false
    if (!me.owner && Number(r.applicantId) === Number(me.userId)) return false
    return true
  }
  if (r.reqType === REQ_TYPE_OVER_GIFT) {
    if (!me.owner && !((me.perms as any) && (me.perms as any).canAdmin)) return false
    if (!me.owner && Number(r.applicantId) === Number(me.userId)) return false
    return true
  }
  return !!me.owner || !!((me.perms as any) && (me.perms as any).canVoid)
}

function typeBadgeCls(rt: number): string {
  if (rt === REQ_TYPE_SWAP) return 'k63-appr-badge-swap'
  if (rt === REQ_TYPE_OVER_GIFT) return 'k63-appr-badge-gift'
  if (rt === REQ_TYPE_WINE_IN) return 'k63-appr-badge-wine'
  return 'k63-appr-badge-void'
}

function typeLabel(rt: number): string {
  if (rt === REQ_TYPE_SWAP) return '换品'
  if (rt === REQ_TYPE_OVER_GIFT) return '超额赠'
  if (rt === REQ_TYPE_WINE_IN) return '存酒入库'
  return '退品'
}

function fmtTime(val: any): string {
  if (!val) return ''
  const ms = parseDateMs(val)
  if (!Number.isFinite(ms)) return String(val)
  const d = new Date(ms)
  const p = (n: number) => String(n).padStart(2, '0')
  return `${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`
}

function previewWinePhoto(url: string) {
  if (!url) return
  const full = img(url)
  if (full) uni.previewImage({ urls: [full] })
}

function swapOldText(r: any): string {
  if (r && r.swapOldItems && r.swapOldItems.length > 1) {
    return r.swapOldItems.map((x: any) => x.productName + '×' + x.quantity).join('、')
  }
  return (r ? r.itemName : '') + ' ×' + (r ? r.quantity : 1)
}

function swapNewText(r: any): string {
  if (r && r.swapNewItems && r.swapNewItems.length > 1) {
    return r.swapNewItems.map((x: any) => x.productName + '×' + x.quantity).join('、')
  }
  return (r ? r.swapProductName : '') + ' ×' + (r ? r.swapQuantity : 1)
}

function swapNewYuan(r: any): number {
  if (r && r.swapNewItems && r.swapNewItems.length) {
    return r.swapNewItems.reduce((s: number, x: any) => s + (x.amountYuan || 0), 0)
  }
  return r ? r.swapUnitPriceYuan * (r.swapQuantity || 1) : 0
}

async function fetchTab() {
  const seq = ++fetchSeq
  if (!live.on) {
    rows.value = []
    return
  }
  loading.value = true
  try {
    let list: any[]
    if (tab.value === 'history') {
      list = await loadApprovalList('history')
    } else {
      const rt = tab.value === 'swap'
        ? REQ_TYPE_SWAP
        : tab.value === 'over_gift'
          ? REQ_TYPE_OVER_GIFT
          : tab.value === 'wine'
            ? REQ_TYPE_WINE_IN
            : REQ_TYPE_VOID
      list = await loadApprovalList('pending', rt)
    }
    if (seq !== fetchSeq) return
    rows.value = list
    if (tab.value === 'history') {
      if (hTable.value && !historyTableOptions.value.includes(hTable.value)) hTable.value = ''
      if (hReviewer.value && !historyReviewerOptions.value.includes(hReviewer.value)) hReviewer.value = ''
    }
    refreshApprovalSummary().catch(() => {})
  } finally {
    if (seq === fetchSeq) loading.value = false
  }
}

const confirmApproveItem = ref<any>(null)
function itemKey(r: any): string {
  return `${r && r.reqType ? r.reqType : 1}-${r && r.id ? r.id : 0}`
}

async function onReview(item: any, approve: boolean) {
  if (reviewingKey.value) return
  // 0.9.5 #15 同意已付商品退品（涉及原路退款）前弹出二次确认弹窗
  if (approve && item && item.reqType === REQ_TYPE_VOID && item.paidMark && !item.isGroupPkg) {
    confirmApproveItem.value = item
    return
  }
  reviewingKey.value = itemKey(item)
  try {
    const ok = await reviewApprovalCenter(item, approve)
    if (ok) await fetchTab()
  } finally {
    reviewingKey.value = ''
  }
}

async function confirmApproveNow() {
  const item = confirmApproveItem.value
  if (!item || reviewingKey.value) return
  confirmApproveItem.value = null
  reviewingKey.value = itemKey(item)
  try {
    const ok = await reviewApprovalCenter(item, true)
    if (ok) await fetchTab()
  } finally {
    reviewingKey.value = ''
  }
}

let mountedDone = false
watch(tab, (next) => {
  if (next !== 'history') hFilterOpen.value = false
  if (mountedDone) fetchTab()
})

onMounted(async () => {
  await refreshApprovalSummary()
  const initTab = state._approvalInitTab
  state._approvalInitTab = null
  const s = summary.value
  if (initTab === 'wine' && showWineTab.value) {
    tab.value = 'wine'
  } else if (s.voidCount > 0) {
    tab.value = 'void'
  } else if (s.swapCount > 0) {
    tab.value = 'swap'
  } else if (s.overGiftCount > 0) {
    tab.value = 'over_gift'
  } else if (s.wineCount > 0 && showWineTab.value) {
    tab.value = 'wine'
  }
  mountedDone = true
  await fetchTab()
})
</script>

<template>
  <view class="flex-1 flex flex-col overflow-hidden fade-in bg-[#09090D]" data-qa="approvals-view">
    <view class="k63-sub-head" style="padding-top:calc(var(--cap-top, 6px) + 2px);padding-right:var(--cap-right, 112px)">
      <view class="flex items-center gap-2.5 min-w-0">
        <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs shrink-0 text-center" data-qa="approvals-back" @click="goBack()">‹</view>
        <view class="min-w-0">
          <view class="text-sm font-semibold text-[#F4F6FA] truncate">管理审批</view>
          <view class="text-[10px] text-[#8E95A8] font-mono-num">待处理 {{ summary.total }} 项 · 退换赠挂审锁定桌台结账，存酒未审不可取</view>
        </view>
      </view>
    </view>

    <!-- 分类页签：退品 / 换品 / 超额赠 / 存酒 / 记录（纯 CSS 暗场高对比色，绝不出现白底看不清） -->
    <view class="px-4 py-2.5 border-b border-white/[0.06] shrink-0" :class="tabs.length === 5 ? 'appr-tabs-5' : 'appr-tabs-4'">
      <view
        v-for="tItem in tabs"
        :key="tItem.key"
        class="k63-appr-tab"
        :class="tab === tItem.key ? 'k63-appr-tab-on' : ''"
        :data-qa="tItem.qa"
        @click="tab = tItem.key"
      >
        <text>{{ tItem.label }}</text>
        <text v-if="tabCount(tItem.key) > 0" class="text-[10px] font-mono-num" :style="tab === tItem.key ? 'margin-left:2px;color:#FFD4DC;font-weight:700;' : 'margin-left:2px;color:#E06478;font-weight:600;'">{{ tabCount(tItem.key) }}</text>
      </view>
    </view>

    <!-- 1.0.6 #2 审核记录筛选栏：桌台 / 审批类型 / 审核人（按当前记录动态提取） -->
    <view v-if="tab === 'history'" class="px-4 py-2 border-b border-white/[0.06] shrink-0 space-y-2" data-qa="appr-history-bar">
      <view class="flex items-center justify-between gap-2">
        <text class="text-[11px] text-[#8E95A8] font-mono-num">
          {{ historyFilterCount > 0 ? ('筛选 ' + displayRows.length + ' / ' + rows.length + ' 条记录') : ('共 ' + rows.length + ' 条审核记录') }}
        </text>
        <view class="flex items-center gap-1.5">
          <view v-if="historyFilterCount > 0" class="appr-fchip" data-qa="appr-h-reset" @click="resetHistoryFilters()">重置</view>
          <view
            class="appr-fchip"
            :class="hFilterOpen || historyFilterCount > 0 ? 'appr-fchip-on' : ''"
            data-qa="appr-h-filter-toggle"
            @click="hFilterOpen = !hFilterOpen"
          >
            筛选{{ historyFilterCount > 0 ? ' (' + historyFilterCount + ')' : '' }} {{ hFilterOpen ? '▴' : '▾' }}
          </view>
        </view>
      </view>

      <view v-if="hFilterOpen" class="appr-filter-panel" data-qa="appr-h-filter-panel">
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="no-scrollbar" style="max-height:38vh;">
          <view class="space-y-2.5" style="padding-right:2px;">
            <view class="space-y-1.5">
              <view class="appr-flbl">审批类型</view>
              <view class="flex flex-wrap gap-1.5">
                <view
                  v-for="tp in historyTypeOptions"
                  :key="'ht-' + tp.val"
                  class="appr-fchip"
                  :class="hType === tp.val ? 'appr-fchip-on' : ''"
                  :data-qa="'appr-h-type-' + tp.val"
                  @click="hType = tp.val"
                >{{ tp.label }}</view>
              </view>
            </view>

            <view v-if="historyTableOptions.length" class="space-y-1.5">
              <view class="appr-flbl">桌台</view>
              <view class="flex flex-wrap gap-1.5">
                <view class="appr-fchip" :class="hTable === '' ? 'appr-fchip-on' : ''" @click="hTable = ''">全部</view>
                <view
                  v-for="tb in historyTableOptions"
                  :key="'htb-' + tb"
                  class="appr-fchip font-mono-num"
                  :class="hTable === tb ? 'appr-fchip-on' : ''"
                  :data-qa="'appr-h-table-' + tb"
                  @click="hTable = hTable === tb ? '' : tb"
                >{{ tb }}</view>
              </view>
            </view>

            <view class="space-y-1.5">
              <view class="appr-flbl">审核人（按当前记录）</view>
              <view v-if="historyReviewerOptions.length" class="flex flex-wrap gap-1.5">
                <view class="appr-fchip" :class="hReviewer === '' ? 'appr-fchip-on' : ''" @click="hReviewer = ''">全部</view>
                <view
                  v-for="rv in historyReviewerOptions"
                  :key="'hrv-' + rv"
                  class="appr-fchip"
                  :class="hReviewer === rv ? 'appr-fchip-on' : ''"
                  :data-qa="'appr-h-reviewer-' + rv"
                  @click="hReviewer = hReviewer === rv ? '' : rv"
                >{{ rv }}</view>
              </view>
              <view v-else class="text-[11px] text-[#6A6E80]">当前记录暂无审核人</view>
            </view>
          </view>
        </scroll-view>
        <view class="flex items-center justify-end gap-2 pt-1.5 border-t border-white/[0.06]">
          <view v-if="historyFilterCount > 0" class="appr-fchip" @click="resetHistoryFilters()">清空条件</view>
          <view class="appr-fchip appr-fchip-on" @click="hFilterOpen = false">收起</view>
        </view>
      </view>
    </view>

    <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar">
      <view class="px-4 py-3 pb-8 space-y-2.5">
        <view v-if="loading" class="py-12 text-center text-xs text-[#7D8498]">加载中...</view>
        <view v-else-if="!rows.length" class="py-12 text-center space-y-1.5">
          <view class="text-sm font-medium text-[#CFD6E6]">{{ tab === 'history' ? '暂无审核记录' : (tab === 'wine' ? '当前无待审核存酒' : '当前无待审批事项') }}</view>
          <view class="text-[11px] text-[#7D8498]">{{ tab === 'wine' ? '可在「员工与岗位 → 岗位权限」关闭某岗位的「存酒免审直入柜」，该岗位提交的存酒将汇总到这里' : '所有退品、已付换品、超额赠送与存酒入库申请都会汇总到这里' }}</view>
        </view>
        <view v-else-if="!displayRows.length" class="py-12 text-center space-y-2">
          <view class="text-sm font-medium text-[#CFD6E6]">当前筛选条件下暂无审核记录</view>
          <view class="appr-fchip appr-fchip-on" style="display:inline-block;" @click="resetHistoryFilters()">清空筛选条件</view>
        </view>

        <view v-for="r in displayRows" :key="itemKey(r)" class="p-3.5 rounded-2xl card-metal space-y-2.5" :data-qa="'appr-card-' + itemKey(r)">
          <!-- 头部：桌号 + 类型标 + 状态/时间 -->
          <view class="flex items-center justify-between gap-2">
            <view class="flex items-center gap-1.5 min-w-0">
              <text class="px-2 py-0.5 rounded-lg bg-white/[0.08] text-xs font-semibold font-mono-num text-[#F4F6FA]">{{ r.tableNo || '桌台' }}</text>
              <text :class="typeBadgeCls(r.reqType)">{{ typeLabel(r.reqType) }}</text>
              <text v-if="r.isGroupPkg" class="k63-appr-badge-gift">团购券</text>
              <text v-else-if="r.paidMark && r.reqType === REQ_TYPE_VOID" class="k63-appr-badge-swap">已付</text>
            </view>
            <view class="flex items-center gap-1.5 shrink-0">
              <text v-if="tab === 'history'" class="text-[10.5px] font-medium" :style="r.status === 1 ? 'color:#CFD6E6;' : 'color:#E06478;'">{{ r.status === 1 ? '已通过' : '已驳回' }}</text>
              <text class="text-[10.5px] text-[#7D8498] font-mono-num">{{ fmtTime(tab === 'history' ? r.reviewedAt : r.appliedAt) }}</text>
            </view>
          </view>

          <!-- 正文 A：存酒入库审核 -->
          <view v-if="r.reqType === REQ_TYPE_WINE_IN" class="p-2.5 rounded-xl bg-white/[0.03] border border-white/[0.06] space-y-1.5">
            <view class="flex items-center justify-between gap-2">
              <view class="min-w-0 flex-1">
                <view class="text-xs font-semibold text-[#F4F6FA] truncate">{{ r.itemName || '存酒申请' }}</view>
                <view class="text-[11px] text-[#9DA4B8] mt-0.5">
                  客人：{{ r.wineCustomerName || '客人' }}{{ r.winePhoneTail ? ' · 尾号 ' + r.winePhoneTail : '' }}
                </view>
              </view>
              <text class="text-xs font-mono-num font-semibold shrink-0" style="color:#A6D0FF;">{{ r.wineRemainText || '未开封' }}</text>
            </view>
            <view class="flex items-center justify-between gap-2 text-[10.5px] text-[#8E95A8] font-mono-num">
              <text>{{ r.wineLocker ? '格口 ' + r.wineLocker : '未填格口' }}{{ r.wineExpireAt ? ' · 到期 ' + r.wineExpireAt : '' }}</text>
              <text v-if="r.winePhotoUrl" class="text-[#CFD6E6]" @click.stop="previewWinePhoto(r.winePhotoUrl)">查看存酒照片 ›</text>
            </view>
          </view>

          <!-- 正文 B：换品 -->
          <view v-else-if="r.reqType === REQ_TYPE_SWAP" class="p-2.5 rounded-xl bg-white/[0.03] border border-white/[0.06] space-y-1">
            <view class="flex items-center justify-between gap-2 text-xs">
              <text class="text-[#9DA4B8] flex-1">原已付：{{ swapOldText(r) }}</text>
              <text class="font-mono-num text-[#9DA4B8] shrink-0">{{ fmt(r.itemAmountYuan) }}</text>
            </view>
            <view class="flex items-center justify-between gap-2 text-xs font-semibold">
              <text class="text-[#F4F6FA] flex-1">换购为：{{ swapNewText(r) }}</text>
              <text class="font-mono-num text-[#CFD6E6] shrink-0">{{ fmt(swapNewYuan(r)) }}</text>
            </view>
            <view class="text-[11px] font-mono-num mt-0.5" :style="r.swapDiffAmount > 0 ? 'color:#E06478;' : 'color:#8E95A8;'">
              {{ r.swapDiffAmount > 0 ? ('需补差 ' + fmt(r.swapDiffYuan) + '（同意后挂起，付清差价自动出吧台票）') : '平价换品（差价 ¥0，同意后直接出新品票）' }}
            </view>
          </view>

          <!-- 正文 C：超额赠送 -->
          <view v-else-if="r.reqType === REQ_TYPE_OVER_GIFT" class="p-2.5 rounded-xl bg-white/[0.03] border border-white/[0.06] space-y-1">
            <view class="flex items-center justify-between gap-2 text-xs">
              <text class="text-[#F4F6FA] font-medium flex-1">{{ r.overGiftSummary || r.itemName }}</text>
              <text class="font-mono-num font-semibold text-[#E06478] shrink-0">原价 {{ fmt(r.overGiftYuan) }}</text>
            </view>
            <view class="text-[10.5px] text-[#8E95A8]">超本班赠额申请 · 审批通过后豁免额度拦截并记在申请人名下</view>
          </view>

          <!-- 正文 D：退品 -->
          <view v-else class="p-2.5 rounded-xl bg-white/[0.03] border border-white/[0.06] flex items-center justify-between gap-2">
            <view class="min-w-0 flex-1">
              <view class="text-xs font-semibold text-[#F4F6FA] truncate">{{ r.itemName || '商品退品' }} ×{{ r.quantity || 1 }}</view>
              <view class="text-[10.5px] text-[#8E95A8] mt-0.5">{{ r.part === 'gift' ? '退赠品（同意后自动退回赠额）' : (r.isGroupPkg ? '团购套餐（同意后自动冲退团购券）' : '正价商品退品') }}</view>
            </view>
            <text class="text-xs font-mono-num font-semibold text-[#CFD6E6] shrink-0">{{ fmt(r.itemAmountYuan) }}</text>
          </view>

          <!-- 原因与申请人 / 审核人 -->
          <view class="text-[11px] text-[#9DA4B8] space-y-1">
            <view>{{ r.reqType === REQ_TYPE_WINE_IN ? '存酒人' : '原因：' + (r.reason || '无') + ' · 申请人' }}：{{ r.applicantName }}</view>
            <view v-if="tab === 'history' && r.reviewerName" class="text-[#7D8498]">
              审核人：{{ r.reviewerName }}{{ r.reviewNote ? ' · ' + r.reviewNote : '' }}
            </view>
          </view>

          <!-- 待审操作栏（暗场高对比配色：深石墨驳回 + 绯烟红同意，彻底消灭白底看不清） -->
          <view v-if="tab !== 'history'" class="pt-1 flex items-center gap-2.5">
            <template v-if="canReviewItem(r)">
              <view
                class="k63-appr-btn-no"
                :class="reviewingKey === itemKey(r) ? 'k63-appr-btn-dis' : ''"
                hover-class="k63-press"
                :hover-stay-time="70"
                :data-qa="'appr-reject-' + itemKey(r)"
                @click="onReview(r, false)"
              >驳回</view>
              <view
                class="k63-appr-btn-ok"
                :class="reviewingKey === itemKey(r) ? 'k63-appr-btn-dis' : ''"
                hover-class="k63-press"
                :hover-stay-time="70"
                :data-qa="'appr-approve-' + itemKey(r)"
                @click="onReview(r, true)"
              >{{ reviewingKey === itemKey(r) ? '处理中...' : (r.reqType === REQ_TYPE_WINE_IN ? '同意入柜' : '同意') }}</view>
            </template>
            <view v-else class="w-full py-1.5 text-center text-[11px] text-[#7D8498]">
              {{ (r.reqType === REQ_TYPE_OVER_GIFT || r.reqType === REQ_TYPE_WINE_IN) && Number(r.applicantId) === Number(me.userId)
                ? '本人提交不可自审，等待店主或其他管理员审批'
                : '等待有权管理员审批' }}
            </view>
          </view>
        </view>
      </view>
    </scroll-view>

    <!-- 0.9.5 #15 同意已付商品退品二次确认弹窗 -->
    <view v-if="confirmApproveItem" class="absolute inset-0 z-30 flex items-center justify-center p-5">
      <view class="absolute inset-0 bg-black/80" @touchmove.stop.prevent @click="confirmApproveItem = null"></view>
      <view class="relative z-10 w-full max-w-[310px] rounded-[24px] bg-[#13131A] border border-white/[0.14] p-5 space-y-3" data-qa="appr-refund-confirm2">
        <view class="text-sm font-semibold text-[#F4F6FA]">再次确认同意退品</view>
        <view class="p-3 rounded-xl bg-white/[0.04] border border-white/[0.08] space-y-1 text-xs">
          <view class="text-[#F4F6FA] font-medium">{{ confirmApproveItem.tableNo || '桌台' }} · {{ confirmApproveItem.itemName || '已付商品' }} ×{{ confirmApproveItem.quantity || 1 }}</view>
          <view class="text-[#E06478] font-mono-num">涉及已付金额 {{ fmt(confirmApproveItem.itemAmountYuan) }}</view>
          <view class="text-[10.5px] text-[#8E95A8]">原因：{{ confirmApproveItem.reason || '无' }}</view>
        </view>
        <view class="text-[11px] text-[#9DA4B8]">确认同意后该商品将正式退品生效，请核对金额后再操作。</view>
        <view class="flex items-center gap-2.5 pt-1">
          <view class="k63-appr-btn-no" @click="confirmApproveItem = null">再想想</view>
          <view class="k63-appr-btn-ok" data-qa="appr-refund-confirm2-ok" @click="confirmApproveNow()">确认同意</view>
        </view>
      </view>
    </view>
  </view>
</template>

<style scoped>
.appr-tabs-5 {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 6px;
}
.appr-tabs-4 {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 6px;
}
.appr-wine-bar {
  padding: 11px 13px;
  border-radius: 14px;
  background: rgba(255, 255, 255, 0.045);
  border: 0.5px solid rgba(255, 255, 255, 0.10);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}
.appr-filter-panel {
  padding: 10px 12px;
  border-radius: 14px;
  background: rgba(255, 255, 255, 0.035);
  border: 0.5px solid rgba(255, 255, 255, 0.09);
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.appr-flbl {
  font-size: 10.5px;
  color: #7D8498;
}
.appr-fchip {
  padding: 5px 10px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.05);
  border: 0.5px solid rgba(255, 255, 255, 0.09);
  color: #CFD6E6;
  font-size: 11px;
}
.appr-fchip-on {
  background: rgba(196, 37, 61, 0.24);
  border-color: rgba(224, 100, 120, 0.55);
  color: #FFF5F7;
  font-weight: 600;
}
</style>
