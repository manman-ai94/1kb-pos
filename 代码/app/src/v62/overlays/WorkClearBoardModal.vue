<script setup lang="ts">
defineOptions({ options: { virtualHost: true } })
// 1.0.2 #1/#7 工作台《待清台》图形总览弹窗：
// - 以直观图形卡片分区展示「可清台（已结清零阻塞）」与「暂不可清台（未结算订单 / 挂审 / 补差 / 现金呼叫）」；
// - 点击可清台卡片直接确认清台；点击暂不可清台卡片直接跳转对应桌台或管理审批处理；
// - 右上角「一键清台」按物理桌逐桌批量安全清台，严禁强清未结或挂审桌台。
import { computed, onMounted, ref } from 'vue'
import type { BlockedTableItem, ClearTableItem } from '@/api/bar'
import { me, view } from '@/utils/session'
import { state as coreState, tmp as coreTmp, fmt, closeOverlay, openOverlay, showToast } from '../core'
import { live, loadClearBoard, clearTablesBatchNow } from '../live'
import { yuan } from '../live/shared'
import { parseDateMs } from '../logic/couponCombo'

const state = coreState as any
const tmp = coreTmp as any

const loading = ref(true)
const loadError = ref('')
const busy = ref(false)
const clearable = ref<ClearTableItem[]>([])
const blocked = ref<BlockedTableItem[]>([])

const clearCount = computed(() => clearable.value.length)
const blockedCount = computed(() => blocked.value.length)
const canGoEod = computed(() => {
  if (!live.on) return state.role === 'boss'
  if (me.readOnly) return false
  if (me.owner && !view.ownOrPhone) return false
  return me.owner || !!(me.perms && me.perms.canShift && me.perms.canCash !== false)
})

function onTapDailyClose() {
  if (!live.on) {
    showToast('收银日结需登录真门店账号使用', true)
    return
  }
  closeOverlay()
  uni.navigateTo({ url: '/sub-report/biz/index?eod=1' })
}

function fmtTime(val: any): string {
  if (!val) return ''
  const ms = parseDateMs(val)
  if (!Number.isFinite(ms)) return ''
  const d = new Date(ms)
  const p = (n: number) => String(n).padStart(2, '0')
  return `${p(d.getHours())}:${p(d.getMinutes())}`
}

async function fetchBoard() {
  loading.value = true
  loadError.value = ''
  try {
    const res = await loadClearBoard()
    clearable.value = Array.isArray(res && res.clearable) ? res.clearable : []
    blocked.value = Array.isArray(res && res.blocked) ? res.blocked : []
    state.clearBoardClearable = clearable.value
  } catch (e: any) {
    loadError.value = (e && e.msg) || '加载失败，请检查网络后重试'
  } finally {
    loading.value = false
  }
}

function onTapClearOne(item: ClearTableItem) {
  if (busy.value) return
  const splitNote = item.splitCount > 0 ? `（含 ${item.orderCount} 张已结拼台子单）` : ''
  uni.showModal({
    title: `清台 ${item.tableNo}`,
    content: `确认将 ${item.tableNo}${splitNote} 清空恢复为空闲桌台？`,
    cancelText: '取消',
    confirmText: '确认清台',
    success: async (r) => {
      if (!r.confirm) return
      busy.value = true
      try {
        await clearTablesBatchNow([item.tableId])
        await fetchBoard()
      } finally {
        busy.value = false
      }
    },
  })
}

function onTapClearAll() {
  if (busy.value || !clearable.value.length) return
  const ids = clearable.value.map((x) => x.tableId)
  const nos = clearable.value.slice(0, 6).map((x) => x.tableNo).join('、')
  const suffix = clearable.value.length > 6 ? ` 等 ${clearable.value.length} 桌` : ''
  uni.showModal({
    title: `全部清台（${ids.length} 桌）`,
    content: `将一次性清空以下已结清桌台：${nos}${suffix}。有未结订单或待审的桌台会自动跳过。`,
    cancelText: '再想想',
    confirmText: '全部清台',
    success: async (r) => {
      if (!r.confirm) return
      busy.value = true
      try {
        await clearTablesBatchNow(ids)
        await fetchBoard()
      } finally {
        busy.value = false
      }
    },
  })
}

function onTapBlocked(item: BlockedTableItem) {
  // 1.0.4 #1 + Carbon P1-5：带目标身份的返回栈，仅从本入口跳出的同桌/审批才自动回跳待清台总览
  const targetTid = item.focusCardId || item.tableNo
  tmp.returnToPendingCash = null
  tmp.returnToWorkClearBoard = item.blockType === 'approval'
    ? { mode: 'approvals' }
    : { mode: 'table', tid: targetTid }
  closeOverlay()
  if (item.blockType === 'approval') {
    state.subScreen = 'approvals'
    return
  }
  state.subScreen = null
  state.tab = 'tables'
  state.statusFilter = 'all'
  state.activeTableId = targetTid
  state.activeSubBillIdx = 0
  state.selectedItemUid = null
  openOverlay('TableDetailSheet', {})
}

onMounted(() => {
  fetchBoard()
})
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex flex-col justify-end" style="z-index:70;" data-qa="wb-clear-board-modal">
    <view class="absolute inset-0 bg-black/80" @touchmove.stop.prevent @click="closeOverlay()"></view>
    <view class="relative sheet-up wcb-sheet">
      <view class="k63-wb-handle"></view>
      <!-- 顶部栏：最左上角返回键 + 标题 + 右上角一键清台 -->
      <view class="wcb-head">
        <view class="flex items-center gap-2.5 min-w-0 flex-1">
          <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs shrink-0 text-center" hover-class="k63-press" :hover-stay-time="70" data-qa="wcb-back" @click="closeOverlay()">‹</view>
          <view class="min-w-0 flex-1">
            <view class="wcb-title">待清台总览</view>
            <view class="wcb-sub font-mono-num">可清台 {{ clearCount }} 桌 · 暂不可清 {{ blockedCount }} 桌</view>
          </view>
        </view>
        <view class="flex items-center gap-2 shrink-0">
          <view
            v-if="canGoEod"
            class="wcb-btn-eod"
            hover-class="k63-press"
            :hover-stay-time="70"
            data-qa="wcb-go-eod"
            @click="onTapDailyClose()"
          >日结</view>
          <view
            class="wcb-btn-all"
            :class="clearCount > 0 && !busy ? 'wcb-btn-all-on' : 'wcb-btn-all-off'"
            hover-class="k63-press"
            :hover-stay-time="70"
            data-qa="wcb-clear-all"
            @click="onTapClearAll()"
          >全部清台{{ clearCount > 0 ? ' (' + clearCount + ')' : '' }}</view>
        </view>
      </view>

      <scroll-view scroll-y enhanced :show-scrollbar="false" class="wcb-scroll no-scrollbar">
        <view class="wcb-body">
          <view v-if="loading" class="wcb-empty">正在核对全店桌台状态...</view>

          <view v-else-if="loadError" class="wcb-empty">
            <view class="wcb-empty-t">{{ loadError }}</view>
            <view class="wcb-retry" hover-class="k63-press" :hover-stay-time="70" @click="fetchBoard()">重新加载</view>
          </view>

          <view v-else-if="!clearCount && !blockedCount" class="wcb-empty">
            <view class="wcb-empty-t">全店桌台已清爽</view>
            <view class="wcb-empty-s">当前没有已结清待清台或在桌阻塞的桌台</view>
          </view>

          <template v-else>
            <!-- 分区一：可清台（绿色/铂金图形桌台卡） -->
            <view v-if="clearCount > 0" class="wcb-sec">
              <view class="wcb-sec-head">
                <view class="wcb-sec-l">
                  <view class="wcb-dot-ok"></view>
                  <text class="wcb-sec-name">可立即清台</text>
                </view>
                <text class="wcb-sec-tip font-mono-num">{{ clearCount }} 桌 · 点卡片清台</text>
              </view>
              <view class="wcb-grid">
                <view
                  v-for="item in clearable"
                  :key="'clr-' + item.tableId"
                  class="wcb-card wcb-card-ok"
                  hover-class="k63-press"
                  :hover-stay-time="70"
                  :data-qa="'wcb-ok-' + item.tableNo"
                  @click="onTapClearOne(item)"
                >
                  <view class="wcb-card-top">
                    <text class="font-display wcb-tno">{{ item.tableNo }}</text>
                    <text v-if="item.areaName" class="wcb-area">{{ item.areaName }}</text>
                  </view>
                  <view class="wcb-card-mid">
                    <text v-if="(item.totalAmount || 0) > 0" class="font-mono-num wcb-amt">{{ fmt(yuan(item.totalAmount || 0)) }}</text>
                    <text v-else-if="item.allVoidedOnly || item.guestLabel === '全退已清'" class="text-xs font-medium text-[#CFD6E6]">退空待清</text>
                    <text v-else-if="item.emptyOnly || item.guestLabel === '开台未点单'" class="text-xs font-medium text-[#CFD6E6]">未点单空台</text>
                    <text v-else class="font-mono-num wcb-amt">¥0.00</text>
                    <text v-if="item.splitCount > 0" class="wcb-tag-split">{{ item.orderCount }}单</text>
                  </view>
                  <view class="wcb-card-meta">
                    <text class="truncate">{{ item.guestLabel || '已结清' }}{{ item.paidAt ? ' · ' + fmtTime(item.paidAt) : '' }}</text>
                  </view>
                  <view class="wcb-card-act wcb-act-ok">点击清台</view>
                </view>
              </view>
            </view>

            <!-- 分区二：暂不可清台（未结算 / 待审批 / 补差 / 现金呼叫） -->
            <view v-if="blockedCount > 0" class="wcb-sec">
              <view class="wcb-sec-head">
                <view class="wcb-sec-l">
                  <view class="wcb-dot-blk"></view>
                  <text class="wcb-sec-name">暂不可清台（需先处理）</text>
                </view>
                <text class="wcb-sec-tip font-mono-num">{{ blockedCount }} 桌 · 点卡片跳转</text>
              </view>
              <view class="wcb-grid">
                <view
                  v-for="item in blocked"
                  :key="'blk-' + item.tableId"
                  class="wcb-card wcb-card-blk"
                  hover-class="k63-press"
                  :hover-stay-time="70"
                  :data-qa="'wcb-blk-' + item.tableNo"
                  @click="onTapBlocked(item)"
                >
                  <view class="wcb-card-top">
                    <text class="font-display wcb-tno">{{ item.tableNo }}</text>
                    <text class="wcb-tag-blk">{{ item.blockType === 'approval' ? '待审核' : '未结清' }}</text>
                  </view>
                  <view class="wcb-blk-why">{{ item.blockReason }}</view>
                  <view class="wcb-card-meta font-mono-num">
                    <text v-if="item.unpaidAmount > 0" style="color:#F08093;">未结 {{ fmt(yuan(item.unpaidAmount)) }}</text>
                    <text v-else class="truncate">{{ item.guestLabel || '需先核查' }}</text>
                  </view>
                  <view class="wcb-card-act wcb-act-blk">{{ item.blockType === 'approval' ? '去审批处理 ›' : '进桌台处理 ›' }}</view>
                </view>
              </view>
            </view>
          </template>
        </view>
      </scroll-view>
    </view>
  </view>
</template>

<style scoped>
.wcb-sheet {
  height: 82vh;
  max-height: 82vh;
  border-radius: 24px 24px 0 0;
  background: radial-gradient(ellipse 75% 36% at 18% 0%, rgba(196, 37, 61, 0.16), transparent 68%), linear-gradient(180deg, #13131B 0%, #0A0A0F 100%);
  border-top: 0.5px solid rgba(255, 255, 255, 0.13);
  display: flex;
  flex-direction: column;
  overflow: hidden;
  box-sizing: border-box;
}
.wcb-head {
  padding: 12px 16px;
  border-bottom: 0.5px solid rgba(255, 255, 255, 0.08);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-shrink: 0;
}
.wcb-title {
  font-size: 15px;
  font-weight: 600;
  color: #F4F6FA;
}
.wcb-sub {
  font-size: 11px;
  color: #8E95A8;
  margin-top: 2px;
}
.wcb-btn-eod {
  padding: 7px 12px;
  border-radius: 999px;
  font-size: 11.5px;
  font-weight: 600;
  white-space: nowrap;
  background: rgba(229, 232, 240, 0.14);
  border: 0.5px solid rgba(229, 232, 240, 0.34);
  color: #F4F6FA;
}
.wcb-btn-all {
  padding: 7px 12px;
  border-radius: 999px;
  font-size: 11.5px;
  font-weight: 600;
  white-space: nowrap;
}
.wcb-btn-all-on {
  background: linear-gradient(180deg, #C4253D 0%, #8C1327 100%);
  border: 0.5px solid rgba(255, 160, 175, 0.32);
  color: #FFF5F7;
}
.wcb-btn-all-off {
  background: rgba(255, 255, 255, 0.06);
  border: 0.5px solid rgba(255, 255, 255, 0.09);
  color: #6E7588;
}
.wcb-scroll {
  flex: 1;
  height: 0;
  min-height: 0;
}
.wcb-body {
  padding: 14px 16px calc(24px + var(--safe-b, 12px));
  display: flex;
  flex-direction: column;
  gap: 16px;
}
.wcb-empty {
  padding: 40px 16px;
  text-align: center;
  color: #7D8498;
  font-size: 12px;
}
.wcb-empty-t {
  font-size: 14px;
  font-weight: 500;
  color: #CFD6E6;
}
.wcb-empty-s {
  font-size: 11.5px;
  color: #7D8498;
  margin-top: 4px;
}
.wcb-retry {
  display: inline-flex;
  margin-top: 12px;
  padding: 7px 18px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.08);
  border: 0.5px solid rgba(255, 255, 255, 0.14);
  color: #F4F6FA;
  font-size: 12px;
}
.wcb-sec {
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.wcb-sec-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.wcb-sec-l {
  display: flex;
  align-items: center;
  gap: 7px;
}
.wcb-dot-ok {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #CFD6E6;
}
.wcb-dot-blk {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #E06478;
}
.wcb-sec-name {
  font-size: 12.5px;
  font-weight: 600;
  color: #EEF1F7;
}
.wcb-sec-tip {
  font-size: 10.5px;
  color: #7D8498;
}
.wcb-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}
.wcb-card {
  border-radius: 16px;
  padding: 12px;
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
}
.wcb-card-ok {
  background: linear-gradient(165deg, rgba(36, 38, 50, 0.88) 0%, rgba(16, 17, 24, 0.96) 100%);
  border: 0.5px solid rgba(207, 214, 230, 0.24);
  box-shadow: inset 0 0.5px 0 rgba(255, 255, 255, 0.14);
}
.wcb-card-blk {
  background: linear-gradient(165deg, rgba(196, 37, 61, 0.14) 0%, rgba(16, 14, 20, 0.96) 100%);
  border: 0.5px solid rgba(196, 37, 61, 0.34);
  box-shadow: inset 0 0.5px 0 rgba(255, 160, 175, 0.12);
}
.wcb-card-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
}
.wcb-tno {
  font-size: 20px;
  font-weight: 700;
  color: #F4F6FA;
  line-height: 1.1;
}
.wcb-area {
  font-size: 10px;
  color: #8E95A8;
  padding: 2px 6px;
  border-radius: 6px;
  background: rgba(255, 255, 255, 0.06);
  white-space: nowrap;
}
.wcb-tag-split {
  font-size: 10px;
  color: #CFD6E6;
  padding: 1px 6px;
  border-radius: 6px;
  background: rgba(207, 214, 230, 0.12);
}
.wcb-tag-blk {
  font-size: 10px;
  font-weight: 500;
  color: #F08093;
  padding: 2px 6px;
  border-radius: 6px;
  background: rgba(196, 37, 61, 0.22);
  white-space: nowrap;
}
.wcb-card-mid {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 4px;
}
.wcb-amt {
  font-size: 14px;
  font-weight: 500;
  color: #E5E8F0;
}
.wcb-blk-why {
  font-size: 12px;
  font-weight: 500;
  color: #F4F6FA;
  line-height: 1.3;
}
.wcb-card-meta {
  font-size: 10.5px;
  color: #8E95A8;
  display: flex;
  align-items: center;
  min-width: 0;
}
.wcb-card-act {
  margin-top: 2px;
  padding: 6px 8px;
  border-radius: 10px;
  font-size: 11px;
  font-weight: 600;
  text-align: center;
}
.wcb-act-ok {
  background: rgba(207, 214, 230, 0.16);
  border: 0.5px solid rgba(207, 214, 230, 0.34);
  color: #F4F6FA;
}
.wcb-act-blk {
  background: rgba(196, 37, 61, 0.2);
  border: 0.5px solid rgba(224, 100, 120, 0.36);
  color: #FFE4E9;
}
</style>
