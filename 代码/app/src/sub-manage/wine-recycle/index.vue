<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import {
  getRecycleProducts,
  getSimpleTables,
  getRecycleList,
  submitRecycle,
  approveRecycle,
  unapproveRecycle,
  cancelRecycle,
  stockInRecycleManual,
  type RecycleProductOpt,
  type RecycleRow,
} from '../api/stock'

const activeTab = ref<'pending' | 'approved' | 'comm'>('approved')
const loading = ref(false)
const saving = ref(false)
const canApproveRecycle = ref(false)
const canStockIn = ref(false)
const canViewScope = ref(false)
const onlyMine = ref(false)

const myApprovedCommFen = ref(0)
const myPendingCommFen = ref(0)
const myProductComms = ref<{ productId: number; productName: string; qty: number; commFen: number }[]>([])
const rows = ref<RecycleRow[]>([])
const stockItems = ref<RecycleProductOpt[]>([])
const tables = ref<{ id: number; no: string }[]>([])

// 手动勾选生成 HS 回收入库单
const pickedItemIds = ref<number[]>([])

// 提交回收弹层
const submitOpen = ref(false)
const prodSearch = ref('')
const submitForm = reactive({
  tableId: 0,
  tableNo: '',
  remark: '',
  lines: [] as { productId: number; productName: string; qty: number; commUnitFen: number }[],
})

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

const pendingRows = computed(() => rows.value.filter((r) => r.status === 0))
const approvedRows = computed(() => rows.value.filter((r) => r.status === 1))
const unstockedItemIds = computed<number[]>(() => {
  const out: number[] = []
  approvedRows.value.forEach((r) => {
    ;(r.items || []).forEach((it) => {
      if (!it.inDocId) out.push(it.id)
    })
  })
  return out
})
const filteredPickerItems = computed(() => {
  const q = prodSearch.value.trim().toLowerCase()
  return stockItems.value.filter((x) => !q || x.productName.toLowerCase().includes(q))
})
const tablePickerLabels = computed(() => ['不关联桌台', ...tables.value.map((t) => t.no)])
const tablePickerIdx = computed(() => {
  if (!submitForm.tableId) return 0
  const i = tables.value.findIndex((t) => t.id === submitForm.tableId)
  return i >= 0 ? i + 1 : 0
})

function toast(title: string) { uni.showToast({ title, icon: 'none', duration: 2000 }) }
function goBack() { uni.navigateBack() }
function val(e: any) { return String((e && e.detail && e.detail.value) || '') }
function yuan(fen: number) { return (Math.round(Number(fen || 0)) / 100).toFixed(2) }
function fmtTime(s?: string | null) { return s ? String(s).replace('T', ' ').slice(5, 16) : '' }

async function loadAll() {
  loading.value = true
  try {
    const [res, prods, tbs] = await Promise.all([
      getRecycleList({ onlyMine: onlyMine.value }),
      getRecycleProducts(),
      getSimpleTables().catch(() => []),
    ])
    canApproveRecycle.value = !!(res && res.canApproveRecycle)
    canStockIn.value = !!(res && res.canStockIn)
    canViewScope.value = !!(res && res.canViewScope)
    myApprovedCommFen.value = (res && res.myApprovedCommFen) || 0
    myPendingCommFen.value = (res && res.myPendingCommFen) || 0
    myProductComms.value = (res && res.myProductComms) || []
    rows.value = (res && res.list) || []
    stockItems.value = prods || []
    tables.value = tbs || []
    pickedItemIds.value = pickedItemIds.value.filter((id) => unstockedItemIds.value.includes(id))
  } catch (e: any) {
    toast((e && e.message) || '加载回收数据失败')
  } finally {
    loading.value = false
  }
}

function toggleOnlyMine() {
  onlyMine.value = !onlyMine.value
  loadAll()
}

function openSubmit() {
  submitForm.tableId = 0
  submitForm.tableNo = ''
  submitForm.remark = ''
  submitForm.lines = []
  prodSearch.value = ''
  submitOpen.value = true
}

function pickTable(e: any) {
  const idx = Number((e && e.detail && e.detail.value) || 0)
  if (idx === 0) {
    submitForm.tableId = 0
    submitForm.tableNo = ''
  } else if (tables.value[idx - 1]) {
    submitForm.tableId = tables.value[idx - 1].id
    submitForm.tableNo = tables.value[idx - 1].no
  }
}

function addSubmitItem(p: RecycleProductOpt) {
  const hit = submitForm.lines.find((x) => x.productId === p.productId)
  if (hit) hit.qty += 1
  else submitForm.lines.push({ productId: p.productId, productName: p.productName, qty: 1, commUnitFen: p.recycleCommFen || 0 })
}

function stepSubmitQty(idx: number, d: number) {
  const ln = submitForm.lines[idx]
  if (!ln) return
  const next = ln.qty + d
  if (next <= 0) submitForm.lines.splice(idx, 1)
  else ln.qty = next
}

async function onDoSubmit() {
  if (saving.value) return
  if (!submitForm.lines.length) return toast('请选择要回收的酒水')
  saving.value = true
  try {
    const r = await submitRecycle({
      tableId: submitForm.tableId > 0 ? submitForm.tableId : undefined,
      tableNo: submitForm.tableNo || undefined,
      remark: submitForm.remark.trim() || undefined,
      requestId: 'rc_' + Date.now() + '_' + Math.random().toString(36).slice(2, 7),
      items: submitForm.lines.map((l) => ({ productId: l.productId, qty: l.qty })),
    })
    submitOpen.value = false
    toast(r && r.status === 1 ? '回收已直接审核通过' : '已提交回收报批，待审核')
    activeTab.value = r && r.status === 1 ? 'approved' : 'pending'
    await loadAll()
  } catch (e: any) {
    toast((e && e.message) || '提交失败')
  } finally {
    saving.value = false
  }
}

function togglePickItem(itemId: number) {
  if (pickedItemIds.value.includes(itemId)) pickedItemIds.value = pickedItemIds.value.filter((x) => x !== itemId)
  else pickedItemIds.value = [...pickedItemIds.value, itemId]
}

function togglePickAllUnstocked() {
  if (pickedItemIds.value.length === unstockedItemIds.value.length && unstockedItemIds.value.length > 0) {
    pickedItemIds.value = []
  } else {
    pickedItemIds.value = [...unstockedItemIds.value]
  }
}

function onStockInSelected() {
  if (saving.value) return
  if (!pickedItemIds.value.length) return toast('请先勾选未入库的已审回收明细')
  uni.showModal({
    title: '生成回收入库单',
    content: `将已勾选的 ${pickedItemIds.value.length} 条已审酒水生成 HS 回收入库单并立即加回库存？`,
    confirmText: '确认入库',
    cancelText: '取消',
    success: async (res) => {
      if (!res.confirm || saving.value) return
      saving.value = true
      try {
        const r = await stockInRecycleManual(pickedItemIds.value, 'hs_' + Date.now() + '_' + Math.random().toString(36).slice(2, 7))
        pickedItemIds.value = []
        toast('回收入库完成 ' + (r && r.docNo ? r.docNo : ''))
        await loadAll()
      } catch (e: any) {
        toast((e && e.message) || '入库失败')
      } finally {
        saving.value = false
      }
    },
  })
}

function onApproveRow(r: RecycleRow) {
  if (saving.value) return
  uni.showModal({
    title: '审核回收酒水',
    content: `确认审核通过「${r.staffName}」提交的回收单？`,
    confirmText: '确认通过',
    cancelText: '取消',
    success: async (res) => {
      if (!res.confirm || saving.value) return
      saving.value = true
      try {
        await approveRecycle(r.id)
        toast('已审核通过')
        await loadAll()
      } catch (e: any) {
        toast((e && e.message) || '审核失败')
      } finally {
        saving.value = false
      }
    },
  })
}

function onUnapproveRow(r: RecycleRow) {
  if (saving.value) return
  uni.showModal({
    title: '撤销审核',
    content: '撤销后将退回待审态（若已生成 HS 入库单需先反审入库单），确认？',
    confirmText: '确认撤销',
    cancelText: '取消',
    success: async (res) => {
      if (!res.confirm || saving.value) return
      saving.value = true
      try {
        await unapproveRecycle(r.id)
        toast('已撤销审核')
        await loadAll()
      } catch (e: any) {
        toast((e && e.message) || '撤销失败')
      } finally {
        saving.value = false
      }
    },
  })
}

function onCancelRow(r: RecycleRow) {
  if (saving.value) return
  uni.showModal({
    title: '取消回收',
    content: '确认取消此待审回收单？',
    confirmText: '确认取消',
    cancelText: '返回',
    success: async (res) => {
      if (!res.confirm || saving.value) return
      saving.value = true
      try {
        await cancelRecycle(r.id)
        toast('已取消回收')
        await loadAll()
      } catch (e: any) {
        toast((e && e.message) || '取消失败')
      } finally {
        saving.value = false
      }
    },
  })
}

let mounted = false
onMounted(() => { mounted = true; loadAll() })
onShow(() => { if (mounted) loadAll() })
</script>

<template>
  <view class="wr-page">
    <view class="wr-head" :style="{ paddingTop: headPad + 'px', paddingRight: (capRight > 0 ? capRight : 16) + 'px' }">
      <view class="wr-head-l">
        <view class="wr-back" @click="goBack">‹</view>
        <view class="wr-title-wrap">
          <text class="wr-title">回收酒水</text>
          <text class="wr-sub">整瓶回收提成 · 手动勾选/日结统一 HS 入库防双入</text>
        </view>
      </view>
    </view>

    <view class="wr-top-bar">
      <view class="wr-tabs">
        <view class="wr-tab" :class="activeTab === 'approved' ? 'wr-tab-on' : ''" @click="activeTab = 'approved'">已审核 ({{ approvedRows.length }})</view>
        <view class="wr-tab" :class="activeTab === 'pending' ? 'wr-tab-on' : ''" @click="activeTab = 'pending'">待审核 ({{ pendingRows.length }})</view>
        <view class="wr-tab" :class="activeTab === 'comm' ? 'wr-tab-on' : ''" @click="activeTab = 'comm'">我的提成</view>
      </view>
      <view class="wr-sub-bar">
        <view v-if="canViewScope" class="wr-scope-btn" :class="onlyMine ? 'wr-scope-on' : ''" @click="toggleOnlyMine">{{ onlyMine ? '仅看本人' : '当前权限范围' }}</view>
        <view v-else class="wr-meta">仅查看本人回收记录</view>
        <view class="wr-new-btn" @click="openSubmit">+ 登记回收</view>
      </view>
    </view>

    <!-- Tab 1：已审核酒水（支持手动全选/部分勾选生成 HS 入库单 + 反审） -->
    <template v-if="activeTab === 'approved'">
      <view v-if="canStockIn && unstockedItemIds.length > 0" class="wr-hs-bar">
        <view class="wr-btn-ghost" @click="togglePickAllUnstocked">{{ pickedItemIds.length === unstockedItemIds.length ? '取消全选' : ('全选未入库(' + unstockedItemIds.length + ')') }}</view>
        <view class="wr-btn-red" @click="onStockInSelected">生成 HS 入库 ({{ pickedItemIds.length }})</view>
      </view>
      <scroll-view scroll-y enhanced :show-scrollbar="false" class="wr-scroll" style="height:0;min-height:0;">
        <view class="wr-list">
          <view v-if="loading && !rows.length" class="wr-empty">加载中…</view>
          <view v-else-if="!approvedRows.length" class="wr-empty">暂无已审核回收酒水</view>
          <view v-for="r in approvedRows" :key="r.id" class="wr-card">
            <view class="wr-row-bt">
              <text class="wr-name">{{ r.staffName }}{{ r.tableNo ? (' · 桌台 ' + r.tableNo) : '' }}</text>
              <text class="wr-comm wr-mono">提成 ¥{{ yuan(r.totalCommFen) }}</text>
            </view>
            <text class="wr-meta">审核 {{ r.auditedByName || '系统' }} · {{ fmtTime(r.auditedAt || r.createTime) }}</text>
            <view class="wr-items">
              <view
                v-for="it in r.items"
                :key="it.id"
                class="wr-item-row"
                @click="!it.inDocId && canStockIn ? togglePickItem(it.id) : null"
              >
                <view class="wr-item-l">
                  <text v-if="!it.inDocId && canStockIn" class="wr-chk" :class="pickedItemIds.includes(it.id) ? 'wr-chk-on' : ''">{{ pickedItemIds.includes(it.id) ? '✓' : '' }}</text>
                  <text class="wr-item-n">{{ it.productName }} ×{{ it.qty }}</text>
                </view>
                <text class="wr-st" :class="it.inDocId ? 'wr-st-ok' : 'wr-st-wait'">{{ it.inDocId ? '已入库(HS)' : '待入库' }}</text>
              </view>
            </view>
            <view v-if="canApproveRecycle && !r.anyStocked" class="wr-acts">
              <view class="wr-btn-ghost" @click="onUnapproveRow(r)">撤销审核</view>
            </view>
          </view>
        </view>
      </scroll-view>
    </template>

    <!-- Tab 2：待审核 -->
    <scroll-view v-else-if="activeTab === 'pending'" scroll-y enhanced :show-scrollbar="false" class="wr-scroll" style="height:0;min-height:0;">
      <view class="wr-list">
        <view v-if="!pendingRows.length" class="wr-empty">暂无待审核回收单</view>
        <view v-for="r in pendingRows" :key="r.id" class="wr-card">
          <view class="wr-row-bt">
            <text class="wr-name">{{ r.staffName }}{{ r.tableNo ? (' · 桌台 ' + r.tableNo) : '' }}</text>
            <text class="wr-comm wr-mono">预估提成 ¥{{ yuan(r.totalCommFen) }}</text>
          </view>
          <text class="wr-meta">{{ fmtTime(r.createTime) }}{{ r.remark ? (' · ' + r.remark) : '' }}</text>
          <view class="wr-items">
            <view v-for="it in r.items" :key="it.id" class="wr-row-bt">
              <text class="wr-item-n">{{ it.productName }} ×{{ it.qty }}</text>
              <text class="wr-meta wr-mono">¥{{ yuan(it.commTotalFen) }}</text>
            </view>
          </view>
          <view class="wr-acts">
            <view class="wr-btn-ghost" @click="onCancelRow(r)">取消回收</view>
            <view v-if="canApproveRecycle" class="wr-btn-red" @click="onApproveRow(r)">审核通过</view>
          </view>
        </view>
      </view>
    </scroll-view>

    <!-- Tab 3：我的回收提成汇总 -->
    <scroll-view v-else scroll-y enhanced :show-scrollbar="false" class="wr-scroll" style="height:0;min-height:0;">
      <view class="wr-list">
        <view class="wr-kpi-row">
          <view class="wr-kpi">
            <text class="wr-kpi-n wr-mono" style="color:#8CE0B0;">¥{{ yuan(myApprovedCommFen) }}</text>
            <text class="wr-kpi-l">已审核回收提成</text>
          </view>
          <view class="wr-kpi">
            <text class="wr-kpi-n wr-mono" style="color:#FFB86B;">¥{{ yuan(myPendingCommFen) }}</text>
            <text class="wr-kpi-l">待审核预估提成</text>
          </view>
        </view>
        <view v-if="!myProductComms.length" class="wr-empty">暂无个人已审核回收酒水提成</view>
        <view v-for="m in myProductComms" :key="m.productId" class="wr-card">
          <view class="wr-row-bt">
            <text class="wr-name">{{ m.productName }}</text>
            <text class="wr-comm wr-mono">¥{{ yuan(m.commFen) }}</text>
          </view>
          <text class="wr-meta wr-mono">累计回收 {{ m.qty }} 瓶</text>
        </view>
      </view>
    </scroll-view>

    <!-- 登记回收酒水弹层 -->
    <view v-if="submitOpen" class="wr-mask" @click="submitOpen = false">
      <view class="wr-sheet" style="height:86vh;" @click.stop>
        <view class="wr-sh-head">
          <text class="wr-sh-title">登记回收酒水</text>
          <view class="wr-sh-close" @click="submitOpen = false">关闭</view>
        </view>
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="wr-scroll" style="height:0;min-height:0;">
          <view class="wr-sh-body">
            <view class="wr-field">
              <text class="wr-lbl">关联桌台（选填）</text>
              <picker :range="tablePickerLabels" :value="tablePickerIdx" @change="pickTable">
                <view class="wr-picker">{{ tablePickerLabels[tablePickerIdx] }}</view>
              </picker>
            </view>

            <view class="wr-field">
              <text class="wr-lbl">已选回收酒水（{{ submitForm.lines.length }} 款）</text>
              <view v-for="(ln, idx) in submitForm.lines" :key="ln.productId" class="wr-sel-row">
                <view>
                  <text class="wr-item-n">{{ ln.productName }}</text>
                  <text class="wr-meta wr-mono"> · 单瓶提成 ¥{{ yuan(ln.commUnitFen) }}</text>
                </view>
                <view class="wr-step">
                  <view class="wr-step-b" @click="stepSubmitQty(idx, -1)">-</view>
                  <text class="wr-mono">{{ ln.qty }}</text>
                  <view class="wr-step-b" @click="stepSubmitQty(idx, 1)">+</view>
                </view>
              </view>
            </view>

            <view class="wr-field">
              <text class="wr-lbl">选择管库存酒水（点击加入）</text>
              <input class="wr-inp" :value="prodSearch" placeholder="搜酒名…" placeholder-style="color:#5B6172" @input="prodSearch = val($event)" />
              <view class="wr-chips">
                <view v-for="p in filteredPickerItems" :key="p.productId" class="wr-chip" @click="addSubmitItem(p)">+ {{ p.productName }}</view>
              </view>
            </view>

            <view class="wr-field">
              <text class="wr-lbl">备注（选填）</text>
              <input class="wr-inp" :value="submitForm.remark" placeholder="如：未开封整支回库" placeholder-style="color:#5B6172" @input="submitForm.remark = val($event)" />
            </view>
          </view>
        </scroll-view>
        <view class="wr-foot">
          <view class="wr-primary-btn" @click="onDoSubmit">{{ saving ? '提交中…' : '提交回收' }}</view>
        </view>
      </view>
    </view>
  </view>
</template>

<style scoped>
.wr-page { display: flex; flex-direction: column; width: 100%; height: 100vh; background: #060609; color: #F3F4F8; overflow: hidden; }
.wr-head { display: flex; align-items: center; padding: 14px 16px 10px; border-bottom: 1px solid rgba(255,255,255,0.07); flex-shrink: 0; }
.wr-head-l { display: flex; align-items: center; gap: 10px; }
.wr-back { width: 32px; height: 32px; border-radius: 999px; background: #14151D; border: 1px solid rgba(255,255,255,0.1); display: flex; align-items: center; justify-content: center; font-size: 18px; color: #CFD6E6; }
.wr-title-wrap { display: flex; flex-direction: column; }
.wr-title { font-size: 15px; font-weight: 600; color: #F3F4F8; }
.wr-sub { font-size: 10px; color: #8E93A4; margin-top: 1px; }
.wr-top-bar { padding: 8px 14px 4px; display: flex; flex-direction: column; gap: 8px; flex-shrink: 0; }
.wr-tabs { display: flex; gap: 8px; }
.wr-tab { flex: 1; text-align: center; padding: 8px 0; border-radius: 10px; background: #0F0F14; border: 1px solid rgba(255,255,255,0.07); font-size: 12px; color: #8E93A4; }
.wr-tab-on { background: rgba(207,214,230,0.14); border-color: rgba(207,214,230,0.38); color: #F3F4F8; font-weight: 600; }
.wr-sub-bar { display: flex; align-items: center; justify-content: space-between; }
.wr-scope-btn { padding: 5px 10px; border-radius: 999px; background: #14151D; border: 1px solid rgba(255,255,255,0.1); font-size: 11px; color: #CFD6E6; }
.wr-scope-on { border-color: rgba(196,37,61,0.6); color: #FF8DA3; }
.wr-new-btn { padding: 6px 12px; border-radius: 999px; background: linear-gradient(135deg, #C4253D, #8C1327); color: #fff; font-size: 11.5px; font-weight: 600; }
.wr-hs-bar { display: flex; align-items: center; justify-content: space-between; padding: 6px 14px; background: #0C0D12; border-top: 1px solid rgba(255,255,255,0.06); border-bottom: 1px solid rgba(255,255,255,0.06); flex-shrink: 0; }
.wr-scroll { flex: 1; width: 100%; }
.wr-list { padding: 8px 14px max(24px, calc(16px + env(safe-area-inset-bottom))); display: flex; flex-direction: column; gap: 10px; }
.wr-empty { padding: 48px 0; text-align: center; font-size: 12px; color: #6E7487; }
.wr-card { background: #0F0F14; border: 1px solid rgba(255,255,255,0.08); border-radius: 14px; padding: 12px; display: flex; flex-direction: column; gap: 6px; }
.wr-row-bt { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.wr-name { font-size: 13.5px; font-weight: 600; color: #F3F4F8; }
.wr-comm { font-size: 12.5px; font-weight: 600; color: #CFD6E6; }
.wr-meta { font-size: 10.5px; color: #8E93A4; }
.wr-items { border-top: 1px solid rgba(255,255,255,0.05); padding-top: 6px; display: flex; flex-direction: column; gap: 6px; }
.wr-item-row { display: flex; align-items: center; justify-content: space-between; padding: 4px 0; }
.wr-item-l { display: flex; align-items: center; gap: 8px; }
.wr-chk { width: 18px; height: 18px; border-radius: 5px; border: 1px solid rgba(255,255,255,0.25); display: flex; align-items: center; justify-content: center; font-size: 11px; color: #fff; }
.wr-chk-on { background: #C4253D; border-color: #C4253D; }
.wr-item-n { font-size: 12px; color: #E5E8F0; }
.wr-st { font-size: 10px; padding: 2px 7px; border-radius: 999px; }
.wr-st-ok { background: rgba(140,224,176,0.15); color: #8CE0B0; }
.wr-st-wait { background: rgba(255,184,107,0.16); color: #FFB86B; }
.wr-acts { display: flex; justify-content: flex-end; gap: 8px; padding-top: 4px; }
.wr-btn-ghost { padding: 5px 12px; border-radius: 999px; background: #181A24; border: 1px solid rgba(255,255,255,0.12); color: #CFD6E6; font-size: 11px; }
.wr-btn-red { padding: 5px 12px; border-radius: 999px; background: linear-gradient(135deg, #C4253D, #8C1327); color: #fff; font-size: 11px; font-weight: 600; }
.wr-kpi-row { display: flex; gap: 8px; }
.wr-kpi { flex: 1; background: #0F0F14; border: 1px solid rgba(255,255,255,0.08); border-radius: 12px; padding: 12px 8px; display: flex; flex-direction: column; align-items: center; gap: 3px; }
.wr-kpi-n { font-size: 16px; font-weight: 600; }
.wr-kpi-l { font-size: 10.5px; color: #8E93A4; }
.wr-mask { position: fixed; inset: 0; z-index: 60; background: rgba(0,0,0,0.78); display: flex; flex-direction: column; justify-content: flex-end; }
.wr-sheet { background: #101016; border-top: 1px solid rgba(255,255,255,0.12); border-radius: 24px 24px 0 0; display: flex; flex-direction: column; overflow: hidden; }
.wr-sh-head { display: flex; align-items: center; justify-content: space-between; padding: 14px 16px; border-bottom: 1px solid rgba(255,255,255,0.07); flex-shrink: 0; }
.wr-sh-title { font-size: 14.5px; font-weight: 600; color: #F3F4F8; }
.wr-sh-close { font-size: 12px; color: #8E93A4; padding: 4px 8px; }
.wr-sh-body { padding: 14px 16px 24px; display: flex; flex-direction: column; gap: 12px; }
.wr-field { display: flex; flex-direction: column; gap: 6px; }
.wr-lbl { font-size: 11px; color: #8E93A4; }
.wr-picker { height: 38px; border-radius: 10px; background: #171822; border: 1px solid rgba(255,255,255,0.1); padding: 0 12px; display: flex; align-items: center; font-size: 12.5px; color: #F3F4F8; }
.wr-sel-row { display: flex; align-items: center; justify-content: space-between; background: #151620; border: 1px solid rgba(255,255,255,0.08); border-radius: 10px; padding: 8px 10px; }
.wr-step { display: flex; align-items: center; gap: 10px; }
.wr-step-b { width: 26px; height: 26px; border-radius: 7px; background: #232635; display: flex; align-items: center; justify-content: center; font-size: 15px; color: #F3F4F8; }
.wr-inp { height: 36px; border-radius: 9px; background: #0C0D12; border: 1px solid rgba(255,255,255,0.1); padding: 0 10px; font-size: 12px; color: #F3F4F8; }
.wr-chips { display: flex; flex-wrap: wrap; gap: 6px; margin-top: 4px; }
.wr-chip { padding: 6px 10px; border-radius: 10px; background: #161722; border: 1px solid rgba(255,255,255,0.09); font-size: 11px; color: #CFD6E6; }
.wr-foot { padding: 10px 16px max(18px, env(safe-area-inset-bottom)); border-top: 1px solid rgba(255,255,255,0.07); flex-shrink: 0; }
.wr-primary-btn { height: 42px; border-radius: 999px; background: linear-gradient(135deg, #C4253D, #8C1327); color: #fff; font-size: 13.5px; font-weight: 600; display: flex; align-items: center; justify-content: center; }
.wr-mono { font-variant-numeric: tabular-nums; }
</style>
