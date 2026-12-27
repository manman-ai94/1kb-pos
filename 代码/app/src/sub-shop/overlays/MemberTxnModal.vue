<script setup lang="ts">
defineOptions({ options: { virtualHost: true } })
// 1.0.10 今日-10：会员交易记录多维筛选弹层（时间/姓名/手机号/桌台下拉/营销下拉/服务员/酒水名 + 点行看历史桌台订单详情）
import { computed, onMounted, ref } from 'vue'
import { state as coreState, closeOverlay, fmt, showToast } from '../../v62/core'
import { live } from '../shopLive'
import * as Api from '@/api/bar'
import { yuan } from '../../v62/live/shared'
import { buildStaffChoices } from '../../v62/logic/staffSearch'

const state = coreState as any

function ymdOffset(days: number): string {
  const d = new Date(Date.now() + days * 86400000)
  const p = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`
}

const startDate = ref<string>(ymdOffset(-6))
const endDate = ref<string>(ymdOffset(0))
const customerName = ref<string>('')
const phone = ref<string>('')
const tableNo = ref<string>('')
const staffId = ref<number>(0)
const waiterName = ref<string>('')
const productName = ref<string>('')
const filterOpen = ref<boolean>(true)

const loading = ref<boolean>(false)
const rows = ref<Api.MemberTxnQueryRow[]>([])
let querySeq = 0

// 历史桌台订单详情内嵌抽屉（严禁借用当前在座 tableId，严格按 row.orderId 拉取权威明细）
const detailOpen = ref<boolean>(false)
const detailLoading = ref<boolean>(false)
const detailRow = ref<Api.MemberTxnQueryRow | null>(null)
const detailOrder = ref<any>(null)
let detailSeq = 0

const val = (e: any) => String((e && e.detail && e.detail.value) || '')

const tableOptions = computed<string[]>(() => {
  const set = new Set<string>()
  ;(state.tables || []).forEach((t: any) => {
    const no = String((t && (t.tableNo || t.id)) || '').trim()
    if (no) set.add(no)
  })
  return ['全部桌台', ...Array.from(set)]
})
const tablePickIdx = computed<number>(() => {
  if (!tableNo.value) return 0
  const idx = tableOptions.value.indexOf(tableNo.value)
  return idx >= 0 ? idx : 0
})
function onPickTable(e: any) {
  const idx = Number((e && e.detail && e.detail.value) || 0)
  tableNo.value = idx > 0 ? (tableOptions.value[idx] || '') : ''
}

const staffOptions = computed<{ id: number; label: string }[]>(() => {
  const out: { id: number; label: string }[] = [{ id: 0, label: '全部营销' }]
  const seen = new Set<number>()
  ;(state.staffOptions || []).forEach((s: any) => {
    const id = Number(s && (s.userId || s.id))
    const nm = String((s && (s.nickname || s.name)) || '').trim()
    if (id > 0 && nm && !seen.has(id)) {
      seen.add(id)
      out.push({ id, label: nm })
    }
  })
  if (out.length === 1) {
    buildStaffChoices(state.staffOptions || [], state.staffList || []).forEach((c: any) => {
      if (!c.isWalkIn && c.id && !seen.has(Number(c.id))) {
        seen.add(Number(c.id))
        out.push({ id: Number(c.id), label: c.name })
      }
    })
  }
  return out
})
const staffLabels = computed<string[]>(() => staffOptions.value.map((x) => x.label))
const staffPickIdx = computed<number>(() => {
  const idx = staffOptions.value.findIndex((x) => x.id === staffId.value)
  return idx >= 0 ? idx : 0
})
function onPickStaff(e: any) {
  const idx = Number((e && e.detail && e.detail.value) || 0)
  const hit = staffOptions.value[idx]
  staffId.value = hit ? hit.id : 0
}

function txnTypeLabel(t: number): string {
  if (t === 1) return '充值'
  if (t === 2) return '消费'
  if (t === 3) return '退回卡'
  if (t === 4) return '撤回充值'
  if (t === 5) return '积分调整'
  return '记录'
}

function payMethodLabel(m: number | null, name?: string | null): string {
  if (name && String(name).trim()) return String(name).trim()
  if (m === 1) return '微信'
  if (m === 2) return '支付宝'
  if (m === 3) return '现金'
  if (m === 4) return '团购'
  if (m === 5) return '会员卡'
  if (m === 90) return '自定义支付'
  return ''
}

function fmtTime(raw: any): string {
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

function deltaText(r: Api.MemberTxnQueryRow): string {
  if (r.type === 5) {
    const pd = Number(r.pointsDelta || 0)
    return (pd >= 0 ? '+' : '') + pd + ' 积分'
  }
  const sum = Number(r.principalDelta || 0) + Number(r.giftDelta || 0)
  const sign = sum > 0 ? '+' : (sum < 0 ? '-' : '')
  return sign + fmt(yuan(Math.abs(sum)))
}

function isNeg(r: Api.MemberTxnQueryRow): boolean {
  if (r.type === 5) return Number(r.pointsDelta || 0) < 0
  return r.type === 2 || r.type === 4
}

async function doQuery() {
  if (!live.on) return
  const seq = ++querySeq
  loading.value = true
  try {
    const params: Record<string, any> = {}
    if (startDate.value) params.startDate = startDate.value
    if (endDate.value) params.endDate = endDate.value
    if (customerName.value.trim()) params.customerName = customerName.value.trim()
    if (phone.value.trim()) params.phone = phone.value.trim()
    if (tableNo.value) params.tableNo = tableNo.value
    if (staffId.value > 0) params.staffId = staffId.value
    if (waiterName.value.trim()) params.waiterName = waiterName.value.trim()
    if (productName.value.trim()) params.productName = productName.value.trim()
    const list = await Api.queryMemberTxns(params)
    if (seq !== querySeq) return
    rows.value = Array.isArray(list) ? list : []
  } catch (e: any) {
    if (seq !== querySeq) return
    showToast((e && e.message) || '查询失败', true)
  } finally {
    if (seq === querySeq) loading.value = false
  }
}

function resetFilters() {
  startDate.value = ymdOffset(-6)
  endDate.value = ymdOffset(0)
  customerName.value = ''
  phone.value = ''
  tableNo.value = ''
  staffId.value = 0
  waiterName.value = ''
  productName.value = ''
  doQuery()
}

async function openRowDetail(r: Api.MemberTxnQueryRow) {
  if (!r.orderId) {
    return showToast(r.tableNo ? `${r.tableNo} 桌充值/调整记录，无关联消费桌单` : '该笔为非桌台流水，无消费桌单明细')
  }
  const seq = ++detailSeq
  detailRow.value = r
  detailOrder.value = null
  detailOpen.value = true
  detailLoading.value = true
  try {
    const ord = await Api.getOrder(r.orderId)
    if (seq !== detailSeq) return
    detailOrder.value = ord
  } catch (e: any) {
    if (seq !== detailSeq) return
    showToast((e && e.message) || '历史订单详情加载失败', true)
  } finally {
    if (seq === detailSeq) detailLoading.value = false
  }
}

const detailBatches = computed<any[]>(() => {
  const d = detailOrder.value
  if (!d || !Array.isArray(d.batches)) return []
  return d.batches.filter((b: any) => !b.prepayCanceled)
})

onMounted(() => {
  doQuery()
})
</script>

<template>
  <view v-if="live.on" class="absolute inset-0 pointer-events-auto flex flex-col justify-end" data-qa="member-txn-modal">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative z-10 w-full sheet-up k63-td-sheet k63-td-tall flex flex-col overflow-hidden k64-safe-b">
      <view class="k63-op-grabber"></view>
      <view class="px-5 pb-3 border-b border-white/[0.06] shrink-0">
        <view class="k63-op-head">
          <view class="k63-op-head-l">
            <view class="k63-op-back" @click="closeOverlay()">‹</view>
            <view class="min-w-0">
              <view class="text-sm font-semibold text-[#F4F6FA]">会员交易记录</view>
              <view class="text-[10px] text-[#8E95A8] mt-0.5 truncate">共 {{ rows.length }} 条 · 点消费记录可看对应桌台历史账单</view>
            </view>
          </view>
          <view class="as-btn px-2.5 py-1 rounded-full btn-dark text-[10.5px] text-[#CFD6E6] shrink-0" @click="filterOpen = !filterOpen">{{ filterOpen ? '收起筛选 ▴' : '展开筛选 ▾' }}</view>
        </view>
      </view>

      <!-- 7 维筛选区 -->
      <view v-if="filterOpen" class="px-5 py-3 border-b border-white/[0.06] bg-[#0B0B10] space-y-2 shrink-0">
        <view class="grid grid-cols-2 gap-2">
          <picker mode="date" :value="startDate" @change="startDate = val($event)">
            <view class="px-3 py-1.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-[11px] text-[#F3F4F8] flex items-center justify-between">
              <text>起 {{ startDate }}</text>
              <text class="text-[10px] text-[#8E95A8]">▾</text>
            </view>
          </picker>
          <picker mode="date" :value="endDate" @change="endDate = val($event)">
            <view class="px-3 py-1.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-[11px] text-[#F3F4F8] flex items-center justify-between">
              <text>止 {{ endDate }}</text>
              <text class="text-[10px] text-[#8E95A8]">▾</text>
            </view>
          </picker>
        </view>
        <view class="grid grid-cols-2 gap-2">
          <input :value="customerName" placeholder="会员姓名" placeholder-style="color:#6A6E80" class="px-3 py-1.5 rounded-xl bg-[#08080C] border border-white/[0.1] text-xs text-[#F3F4F8]" @input="customerName = val($event)" />
          <input :value="phone" type="number" :maxlength="11" placeholder="手机号 / 尾号" placeholder-style="color:#6A6E80" class="px-3 py-1.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-xs text-[#F3F4F8]" @input="phone = val($event)" />
        </view>
        <view class="grid grid-cols-2 gap-2">
          <picker mode="selector" :range="tableOptions" :value="tablePickIdx" @change="onPickTable">
            <view class="px-3 py-1.5 rounded-xl bg-[#08080C] border border-white/[0.1] text-xs flex items-center justify-between" :class="tableNo ? 'text-[#F3F4F8]' : 'text-[#8E95A8]'">
              <text class="truncate">{{ tableNo ? tableNo + ' 桌' : '桌台：全部' }}</text>
              <text class="text-[10px]">▾</text>
            </view>
          </picker>
          <picker mode="selector" :range="staffLabels" :value="staffPickIdx" @change="onPickStaff">
            <view class="px-3 py-1.5 rounded-xl bg-[#08080C] border border-white/[0.1] text-xs flex items-center justify-between" :class="staffId > 0 ? 'text-[#F3F4F8]' : 'text-[#8E95A8]'">
              <text class="truncate">{{ staffId > 0 ? staffLabels[staffPickIdx] : '营销：全部' }}</text>
              <text class="text-[10px]">▾</text>
            </view>
          </picker>
        </view>
        <view class="grid grid-cols-2 gap-2">
          <input :value="waiterName" placeholder="服务员 / 操作人" placeholder-style="color:#6A6E80" class="px-3 py-1.5 rounded-xl bg-[#08080C] border border-white/[0.1] text-xs text-[#F3F4F8]" @input="waiterName = val($event)" />
          <input :value="productName" placeholder="酒水商品名称" placeholder-style="color:#6A6E80" class="px-3 py-1.5 rounded-xl bg-[#08080C] border border-white/[0.1] text-xs text-[#F3F4F8]" @input="productName = val($event)" />
        </view>
        <view class="flex items-center gap-2">
          <view class="as-btn px-4 py-2 rounded-full btn-dark text-xs text-[#9DA4B8]" @click="resetFilters()">重置</view>
          <view class="as-btn flex-1 py-2 rounded-full btn-vapor text-xs text-center font-medium" data-qa="member-txn-search-btn" @click="doQuery()">查询交易记录</view>
        </view>
      </view>

      <!-- 记录列表 -->
      <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="height:0;min-height:0">
        <view class="px-5 py-3 space-y-2.5 pb-8">
          <view v-if="loading" class="py-10 text-center text-xs text-[#7D8498]">查询交易记录中...</view>
          <view v-else-if="!rows.length" class="k63-sm-card py-10 text-center text-xs text-[#7D8498]">当前条件下暂无会员交易记录</view>
          <view
            v-for="r in rows"
            :key="r.id"
            class="k63-sm-card space-y-1.5"
            :data-qa="'member-txn-row-' + r.id"
            @click="openRowDetail(r)"
          >
            <view class="flex items-center justify-between gap-2">
              <view class="flex items-center gap-1.5 min-w-0">
                <text class="px-2 py-0.5 rounded-full text-[9.5px] font-medium shrink-0" :class="isNeg(r) ? 'bg-[#C4253D]/20 text-[#E5687D]' : 'bg-white/[0.1] text-[#E5E8F0]'">{{ txnTypeLabel(r.type) }}</text>
                <text class="text-xs font-semibold text-[#F4F6FA] truncate">{{ r.customerName || '会员' }}</text>
                <text class="text-[10.5px] font-mono-num text-[#8E95A8] shrink-0">{{ r.phoneDisplay || '' }}</text>
              </view>
              <text class="font-mono-num text-sm font-semibold shrink-0" :class="isNeg(r) ? 'text-[#E5687D]' : 'text-[#F4F6FA]'">{{ deltaText(r) }}</text>
            </view>
            <view class="flex items-center justify-between gap-2 text-[10.5px] text-[#8E95A8]">
              <text class="truncate">
                {{ [r.tableNo ? r.tableNo + '桌' : '后台', r.marketingName ? '营销:' + r.marketingName : '', r.waiterName ? '经手:' + r.waiterName : '', payMethodLabel(r.payMethod, r.payMethodName)].filter(Boolean).join(' · ') }}
              </text>
              <text class="font-mono-num shrink-0">{{ fmtTime(r.operatedAt) }}</text>
            </view>
            <view v-if="r.itemsSummary" class="text-[10.5px] text-[#CFD6E6] truncate">消费：{{ r.itemsSummary }}</view>
            <view class="flex items-center justify-between text-[10px]">
              <text class="text-[#6A6E80] truncate">{{ r.note || (r.undone ? '已撤回' : '') }}</text>
              <text v-if="r.orderId" class="k63-c-peach shrink-0">查看桌台详情 ›</text>
            </view>
          </view>
        </view>
      </scroll-view>

      <!-- 内嵌历史桌台订单详情抽屉 -->
      <view v-if="detailOpen" class="absolute inset-0 z-20 flex flex-col justify-end">
        <view class="absolute inset-0 bg-black/75" @click="detailOpen = false"></view>
        <view class="relative z-10 w-full sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.12] p-5 k63-td-tall flex flex-col overflow-hidden">
          <view class="flex items-center justify-between pb-3 border-b border-white/[0.06] shrink-0">
            <view class="min-w-0">
              <view class="text-sm font-semibold text-[#F4F6FA]">{{ (detailOrder && detailOrder.tableNo) || (detailRow && detailRow.tableNo) || '历史' }} 桌消费明细</view>
              <view class="text-[10.5px] text-[#8E95A8] mt-0.5 truncate">
                {{ detailRow ? ((detailRow.customerName || '会员') + ' · ' + (detailRow.phoneDisplay || '') + ' · ' + fmtTime(detailRow.operatedAt)) : '' }}
              </view>
            </view>
            <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center shrink-0" @click="detailOpen = false">✕</view>
          </view>

          <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="height:0;min-height:0">
            <view class="py-3 space-y-3">
              <view v-if="detailLoading" class="py-10 text-center text-xs text-[#7D8498]">加载订单明细中...</view>
              <view v-else-if="!detailOrder" class="py-10 text-center text-xs text-[#7D8498]">未查到对应订单详情</view>
              <template v-else>
                <view class="p-3 rounded-2xl bg-[#08080C] border border-white/[0.08] grid grid-cols-3 gap-2 text-center">
                  <view>
                    <view class="text-[10px] text-[#7D8498]">营销</view>
                    <view class="text-xs font-medium text-[#F4F6FA] truncate">{{ detailOrder.staffName || '自来客' }}</view>
                  </view>
                  <view>
                    <view class="text-[10px] text-[#7D8498]">应收</view>
                    <view class="font-mono-num text-xs font-semibold text-[#F4F6FA]">{{ fmt(yuan(detailOrder.payable != null ? detailOrder.payable : (detailOrder.amount || 0))) }}</view>
                  </view>
                  <view>
                    <view class="text-[10px] text-[#7D8498]">状态</view>
                    <view class="text-xs text-[#CFD6E6]">{{ detailOrder.status === 1 ? '已结清' : detailOrder.status === 2 ? '已撤台' : detailOrder.status === 3 ? '已并台' : '进行中' }}</view>
                  </view>
                </view>
                <view v-for="b in detailBatches" :key="b.id" class="p-3 rounded-2xl bg-[#08080C] border border-white/[0.08] space-y-1.5">
                  <view class="flex items-center justify-between text-[10.5px] text-[#8E95A8]">
                    <text>第 {{ b.batchNo }} 轮 · {{ b.orderedByName || '吧台' }}</text>
                    <text class="font-mono-num">{{ fmtTime(b.orderedAt) }}</text>
                  </view>
                  <view v-for="it in (b.items || [])" :key="it.id" class="flex items-center justify-between gap-2 text-xs py-1 border-t border-white/[0.05]" :style="it.kind === 2 ? 'padding-left:14px;opacity:0.75;' : ''">
                    <view class="min-w-0">
                      <text class="text-[#F4F6FA]" :class="it.voidQuantity >= it.quantity ? 'line-through opacity-50' : ''">{{ it.kind === 2 ? ('└ ' + it.productName) : it.productName }}</text>
                      <text v-if="it.specText && it.kind !== 2" class="text-[10px] text-[#8E95A8] ml-1">{{ it.specText }}</text>
                      <text v-if="it.recipeText" class="text-[10px] text-[#8E95A8] ml-1">({{ it.recipeText }})</text>
                      <text v-if="it.giftQuantity > 0 && it.kind !== 2" class="text-[9.5px] text-[#E5687D] ml-1">赠</text>
                      <text v-if="it.voidQuantity >= it.quantity" class="text-[9.5px] text-[#8E95A8] ml-1">已退</text>
                    </view>
                    <text v-if="it.kind === 2" class="font-mono-num text-[10.5px] text-[#8E95A8] shrink-0">×{{ it.quantity }}（套餐含）</text>
                    <text v-else class="font-mono-num text-[#CFD6E6] shrink-0">×{{ it.quantity }} · {{ fmt(yuan(it.amount || 0)) }}</text>
                  </view>
                </view>
              </template>
            </view>
          </scroll-view>

          <view class="pt-2.5 border-t border-white/[0.06] shrink-0 k64-safe-b">
            <view class="as-btn w-full py-2.5 rounded-full btn-dark text-xs text-center text-[#CFD6E6]" @click="detailOpen = false">返回交易记录</view>
          </view>
        </view>
      </view>
    </view>
  </view>
</template>
