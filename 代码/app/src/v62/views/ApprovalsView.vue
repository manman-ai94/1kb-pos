<script setup lang="ts">
defineOptions({ options: { virtualHost: true } })
// 0.9.0 #4 独立管理审批中心：退品 / 换品 / 超额赠送 / 审核记录
import { computed, onMounted, ref, watch } from 'vue'
import { state as coreState, fmt } from '../core'
import { live, loadApprovalList, refreshApprovalSummary, reviewApprovalCenter } from '../live'
import { me } from '@/utils/session'
import { REQ_TYPE_VOID, REQ_TYPE_SWAP, REQ_TYPE_OVER_GIFT } from '@/api/bar'

const state = coreState as any
type TabKey = 'void' | 'swap' | 'over_gift' | 'history'
const TABS: { key: TabKey; label: string; qa: string }[] = [
  { key: 'void', label: '退品', qa: 'appr-tab-void' },
  { key: 'swap', label: '换品', qa: 'appr-tab-swap' },
  { key: 'over_gift', label: '超额赠', qa: 'appr-tab-overgift' },
  { key: 'history', label: '审核记录', qa: 'appr-tab-history' },
]
const tab = ref<TabKey>('void')
function tabCount(k: TabKey): number {
  const s = summary.value
  if (k === 'void') return s.voidCount || 0
  if (k === 'swap') return s.swapCount || 0
  if (k === 'over_gift') return s.overGiftCount || 0
  return 0
}
const rows = ref<any[]>([])
const loading = ref(false)
const summary = computed(() => state.approvalSummary || { total: 0, voidCount: 0, swapCount: 0, overGiftCount: 0 })

function canReviewItem(r: any): boolean {
  if (!live.on) return true
  if (!r) return false
  if (r.reqType === REQ_TYPE_OVER_GIFT) {
    if (!me.owner && !((me.perms as any) && (me.perms as any).canAdmin)) return false
    if (!me.owner && Number(r.applicantId) === Number(me.userId)) return false
    return true
  }
  return !!me.owner || !!((me.perms as any) && (me.perms as any).canVoid)
}

function tabCls(k: TabKey): string {
  // 0.9.5 #10 提高管理审批页签选中态对比度：选中用拉丝铂金银亮卡深字，未选中用清晰暗卡亮字
  return tab.value === k
    ? 'btn-silver font-semibold border-transparent'
    : 'bg-white/[0.05] border-white/[0.12] text-[#CFD6E6]'
}

function typeBadgeCls(rt: number): string {
  if (rt === REQ_TYPE_SWAP) return 'bg-white/[0.08] text-[#CFD6E6]'
  if (rt === REQ_TYPE_OVER_GIFT) return 'bg-[#C4253D]/20 text-[#E06478]'
  return 'bg-white/[0.06] text-[#9DA4B8]'
}

function typeLabel(rt: number): string {
  if (rt === REQ_TYPE_SWAP) return '换品'
  if (rt === REQ_TYPE_OVER_GIFT) return '超额赠送'
  return '退品'
}

function fmtTime(val: any): string {
  if (!val) return ''
  const d = typeof val === 'number' ? new Date(val) : new Date(String(val).replace(' ', 'T'))
  if (Number.isNaN(d.getTime())) return String(val)
  const p = (n: number) => String(n).padStart(2, '0')
  return `${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`
}

async function fetchTab() {
  if (!live.on) {
    rows.value = []
    return
  }
  loading.value = true
  try {
    if (tab.value === 'history') {
      rows.value = await loadApprovalList('history')
    } else {
      const rt = tab.value === 'swap' ? REQ_TYPE_SWAP : tab.value === 'over_gift' ? REQ_TYPE_OVER_GIFT : REQ_TYPE_VOID
      rows.value = await loadApprovalList('pending', rt)
    }
    refreshApprovalSummary().catch(() => {})
  } finally {
    loading.value = false
  }
}

const confirmApproveItem = ref<any>(null)
async function onReview(item: any, approve: boolean) {
  // 0.9.5 #15 同意已付商品退品（涉及原路退款）前弹出二次确认弹窗
  if (approve && item && item.reqType === REQ_TYPE_VOID && item.paidMark && !item.isGroupPkg) {
    confirmApproveItem.value = item
    return
  }
  const ok = await reviewApprovalCenter(item, approve)
  if (ok) await fetchTab()
}
async function confirmApproveNow() {
  const item = confirmApproveItem.value
  if (!item) return
  confirmApproveItem.value = null
  const ok = await reviewApprovalCenter(item, true)
  if (ok) await fetchTab()
}

watch(tab, () => { fetchTab() })
onMounted(async () => {
  await refreshApprovalSummary()
  // 默认落到第一个有待审的页签
  const s = summary.value
  if (s.voidCount > 0) tab.value = 'void'
  else if (s.swapCount > 0) tab.value = 'swap'
  else if (s.overGiftCount > 0) tab.value = 'over_gift'
  await fetchTab()
})
</script>

<template>
  <view class="flex-1 flex flex-col overflow-hidden fade-in bg-[#09090D]" data-qa="approvals-view">
    <view class="k63-sub-head" style="padding-top:calc(var(--cap-top, 6px) + 2px);padding-right:var(--cap-right, 112px)">
      <view class="flex items-center gap-2.5 min-w-0">
        <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs shrink-0 text-center" data-qa="approvals-back" @click="state.subScreen = null">‹</view>
        <view class="min-w-0">
          <view class="text-sm font-semibold text-[#F4F6FA] truncate">管理审批</view>
          <view class="text-[10px] text-[#8E95A8] font-mono-num">待处理 {{ summary.total }} 项 · 挂审期间锁定对应桌台结账</view>
        </view>
      </view>
    </view>

    <!-- 4 个分类页签：退品 / 换品 / 超额赠送 / 审核记录 -->
    <view class="px-4 py-2.5 grid grid-cols-4 gap-1.5 border-b border-white/[0.06] shrink-0">
      <view
        v-for="tItem in TABS"
        :key="tItem.key"
        class="py-2 rounded-xl text-center text-xs font-medium border relative"
        :class="tabCls(tItem.key)"
        :data-qa="tItem.qa"
        @click="tab = tItem.key"
      >
        <text>{{ tItem.label }}</text>
        <text v-if="tabCount(tItem.key) > 0" class="ml-1 text-[10px] font-mono-num" :class="tab === tItem.key ? 'font-semibold' : 'text-[#E06478]'" :style="tab === tItem.key ? 'color:#9C172D;' : ''">{{ tabCount(tItem.key) }}</text>
      </view>
    </view>

    <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar">
      <view class="px-4 py-3 pb-8 space-y-2.5">
        <view v-if="loading" class="py-12 text-center text-xs text-[#7D8498]">加载中...</view>
        <view v-else-if="!rows.length" class="py-12 text-center space-y-1.5">
          <view class="text-sm font-medium text-[#CFD6E6]">{{ tab === 'history' ? '暂无审核记录' : '当前无待审批事项' }}</view>
          <view class="text-[11px] text-[#7D8498]">所有退品、已付换品、超额赠送申请都会汇总到这里</view>
        </view>

        <view v-for="r in rows" :key="r.id" class="p-3.5 rounded-2xl card-metal space-y-2.5" :data-qa="'appr-card-' + r.id">
          <!-- 头部：桌号 + 类型标 + 状态/时间 -->
          <view class="flex items-center justify-between gap-2">
            <view class="flex items-center gap-1.5 min-w-0">
              <text class="px-2 py-0.5 rounded-lg bg-white/[0.08] text-xs font-semibold font-mono-num text-[#F4F6FA]">{{ r.tableNo || '桌台' }}</text>
              <text class="px-1.5 py-0.5 rounded text-[10px] font-medium" :class="typeBadgeCls(r.reqType)">{{ typeLabel(r.reqType) }}</text>
              <text v-if="r.isGroupPkg" class="px-1.5 py-0.5 rounded text-[10px] bg-[#C4253D]/20 text-[#E06478]">团购券</text>
              <text v-else-if="r.paidMark && r.reqType === REQ_TYPE_VOID" class="px-1.5 py-0.5 rounded text-[10px] bg-white/[0.08] text-[#CFD6E6]">已付</text>
            </view>
            <view class="flex items-center gap-1.5 shrink-0">
              <text v-if="tab === 'history'" class="text-[10.5px] font-medium" :class="r.status === 1 ? 'text-[#CFD6E6]' : 'text-[#7D8498]'">{{ r.status === 1 ? '已通过' : '已驳回' }}</text>
              <text class="text-[10.5px] text-[#7D8498] font-mono-num">{{ fmtTime(tab === 'history' ? r.reviewedAt : r.appliedAt) }}</text>
            </view>
          </view>

          <!-- 正文：按类型展示核心明细与金额（0.9.6 #7 支持多原品 → 多新品换品明细） -->
          <view v-if="r.reqType === REQ_TYPE_SWAP" class="p-2.5 rounded-xl bg-white/[0.03] border border-white/[0.06] space-y-1">
            <view class="flex items-center justify-between gap-2 text-xs">
              <text class="text-[#9DA4B8] flex-1">原已付：{{ r.swapOldItems && r.swapOldItems.length > 1 ? r.swapOldItems.map((x: any) => x.productName + '×' + x.quantity).join('、') : (r.itemName + ' ×' + r.quantity) }}</text>
              <text class="font-mono-num text-[#9DA4B8] shrink-0">{{ fmt(r.itemAmountYuan) }}</text>
            </view>
            <view class="flex items-center justify-between gap-2 text-xs font-semibold">
              <text class="text-[#F4F6FA] flex-1">换购为：{{ r.swapNewItems && r.swapNewItems.length > 1 ? r.swapNewItems.map((x: any) => x.productName + '×' + x.quantity).join('、') : (r.swapProductName + ' ×' + r.swapQuantity) }}</text>
              <text class="font-mono-num text-[#CFD6E6] shrink-0">{{ fmt(r.swapNewItems && r.swapNewItems.length ? r.swapNewItems.reduce((s: number, x: any) => s + (x.amountYuan || 0), 0) : r.swapUnitPriceYuan * (r.swapQuantity || 1)) }}</text>
            </view>
            <view class="text-[11px] font-mono-num mt-0.5" :class="r.swapDiffAmount > 0 ? 'text-[#E06478]' : 'text-[#8E95A8]'">
              {{ r.swapDiffAmount > 0 ? `需补差 ${fmt(r.swapDiffYuan)}（同意后挂起，付清差价自动出吧台票）` : '平价换品（差价 ¥0，同意后直接出新品票）' }}
            </view>
          </view>

          <view v-else-if="r.reqType === REQ_TYPE_OVER_GIFT" class="p-2.5 rounded-xl bg-white/[0.03] border border-white/[0.06] space-y-1">
            <view class="flex items-center justify-between gap-2 text-xs">
              <text class="text-[#F4F6FA] font-medium flex-1">{{ r.overGiftSummary || r.itemName }}</text>
              <text class="font-mono-num font-semibold text-[#E06478] shrink-0">原价 {{ fmt(r.overGiftYuan) }}</text>
            </view>
            <view class="text-[10.5px] text-[#8E95A8]">超本班赠额申请 · 审批通过后豁免额度拦截并记在申请人名下</view>
          </view>

          <view v-else class="p-2.5 rounded-xl bg-white/[0.03] border border-white/[0.06] flex items-center justify-between gap-2">
            <view class="min-w-0 flex-1">
              <view class="text-xs font-semibold text-[#F4F6FA] truncate">{{ r.itemName || '商品退品' }} ×{{ r.quantity || 1 }}</view>
              <view class="text-[10.5px] text-[#8E95A8] mt-0.5">{{ r.part === 'gift' ? '退赠品（同意后自动退回赠额）' : (r.isGroupPkg ? '团购套餐（同意后自动冲退团购券）' : '正价商品退品') }}</view>
            </view>
            <text class="text-xs font-mono-num font-semibold text-[#CFD6E6] shrink-0">{{ fmt(r.itemAmountYuan) }}</text>
          </view>

          <!-- 原因与申请人 / 审核人 -->
          <view class="text-[11px] text-[#9DA4B8] space-y-1">
            <view>原因：{{ r.reason }} · 申请人：{{ r.applicantName }}</view>
            <view v-if="tab === 'history' && r.reviewerName" class="text-[#7D8498]">
              审核人：{{ r.reviewerName }}{{ r.reviewNote ? ' · ' + r.reviewNote : '' }}
            </view>
          </view>

          <!-- 待审操作栏 -->
          <view v-if="tab !== 'history'" class="pt-1 flex items-center gap-2">
            <template v-if="canReviewItem(r)">
              <view class="as-btn flex-1 py-2 rounded-full bg-[#C4253D]/15 text-[#E06478] border border-[#C4253D]/35 text-xs text-center" :data-qa="'appr-reject-' + r.id" @click="onReview(r, false)">驳回</view>
              <view class="as-btn flex-1 py-2 rounded-full btn-silver text-xs font-semibold text-center" :data-qa="'appr-approve-' + r.id" @click="onReview(r, true)">同意</view>
            </template>
            <view v-else class="w-full py-1.5 text-center text-[11px] text-[#7D8498]">{{ r.reqType === REQ_TYPE_OVER_GIFT && Number(r.applicantId) === Number(me.userId) ? '超额赠送不可自审，等待店长或店主审批' : '等待有权管理员审批' }}</view>
          </view>
        </view>
      </view>
    </scroll-view>

    <!-- 0.9.5 #15 同意已付商品退品二次确认弹窗 -->
    <view v-if="confirmApproveItem" class="absolute inset-0 z-30 flex items-center justify-center p-5">
      <view class="absolute inset-0 bg-black/80" @click="confirmApproveItem = null"></view>
      <view class="relative z-10 w-full max-w-[310px] rounded-[24px] bg-[#13131A] border border-white/[0.14] p-5 space-y-3" data-qa="appr-refund-confirm2">
        <view class="text-sm font-semibold text-[#F4F6FA]">再次确认同意退品</view>
        <view class="p-3 rounded-xl bg-white/[0.04] border border-white/[0.08] space-y-1 text-xs">
          <view class="text-[#F4F6FA] font-medium">{{ confirmApproveItem.tableNo || '桌台' }} · {{ confirmApproveItem.itemName || '已付商品' }} ×{{ confirmApproveItem.quantity || 1 }}</view>
          <view class="text-[#E06478] font-mono-num">涉及已付金额 {{ fmt(confirmApproveItem.itemAmountYuan) }}</view>
          <view class="text-[10.5px] text-[#8E95A8]">原因：{{ confirmApproveItem.reason || '无' }}</view>
        </view>
        <view class="text-[11px] text-[#9DA4B8]">确认同意后该商品将正式退品生效，请核对金额后再操作。</view>
        <view class="grid grid-cols-2 gap-2 pt-1">
          <view class="as-btn py-2.5 rounded-full btn-dark text-xs text-center" @click="confirmApproveItem = null">再想想</view>
          <view class="as-btn py-2.5 rounded-full btn-silver text-xs font-semibold text-center" data-qa="appr-refund-confirm2-ok" @click="confirmApproveNow()">确认同意</view>
        </view>
      </view>
    </view>
  </view>
</template>
