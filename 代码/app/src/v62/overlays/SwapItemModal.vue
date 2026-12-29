<script setup lang="ts">
defineOptions({ options: { virtualHost: true } })
// 0.9.2 #7 & 0.9.6 #7 多商品换品弹窗：支持 1 换多 / 多换多，分类上方搜索框 + 紧凑 3 列多排选酒 + 已选新商品数量步进 + 底部预设原因
import { computed, ref } from 'vue'
import { state as coreState, fmt, closeOverlay, showToast } from '../core'
import { live, submitSwapItem } from '../live'
import { canVoidDirect } from '../logic/tables'

interface OldSwapItem {
  uid: string
  itemId?: number
  name: string
  qty: number
  amount: number
}
interface PickedNewItem {
  productId: number
  name: string
  price: number
  qty: number
}

const props = defineProps<{
  itemUid: string
  itemId?: number
  itemName: string
  itemQty: number
  itemAmount: number
  oldItems?: OldSwapItem[]
  isUnpaid?: boolean
  isPrepayPending?: boolean
}>()
const state = coreState as any
const directSwap = computed(() => !!props.isPrepayPending || canVoidDirect())

const REASONS = ['客人换口味', '换同价/高价品牌', '升级整瓶酒水', '点错需更换']
const searchQuery = ref<string>('')
const cat = ref<string>('全部')
const pickedList = ref<PickedNewItem[]>([])
const reason = ref<string>(REASONS[0])

const oldList = computed<OldSwapItem[]>(() => {
  if (Array.isArray(props.oldItems) && props.oldItems.length) return props.oldItems
  return [{
    uid: props.itemUid,
    itemId: props.itemId,
    name: props.itemName,
    qty: Math.max(1, Number(props.itemQty) || 1),
    amount: Number(props.itemAmount) || 0,
  }]
})
const oldSummary = computed<string>(() =>
  oldList.value.map((x) => `${x.name}×${x.qty}`).join('、')
)
const oldTotal = computed<number>(() =>
  Math.round(oldList.value.reduce((s, x) => s + (Number(x.amount) || 0), 0) * 100) / 100
)

// 1.0.10 昨日-26（3-1A）+ rc2 P1-4：允许换入店内套餐（排除第三方团购券、估清、不可售规格及默认子杯估清的套餐）
const availableProducts = computed<any[]>(() =>
  (state.menu || []).filter((m: any) => !m.isGroupPkg && !m.soldOut && !(m.isCombo && m.comboDefaultSoldOut) && m.hasSellableSku !== false && m._id)
)
const cats = computed<string[]>(() => {
  const set = new Set<string>()
  availableProducts.value.forEach((m: any) => { if (m.cat) set.add(m.cat) })
  return ['全部', ...Array.from(set)]
})
const filtered = computed<any[]>(() => {
  const kw = searchQuery.value.trim().toLowerCase()
  return availableProducts.value.filter((m: any) => {
    if (cat.value !== '全部' && m.cat !== cat.value) return false
    if (!kw) return true
    return String(m.name || '').toLowerCase().includes(kw) || String(m.cat || '').toLowerCase().includes(kw)
  })
})

function pickedQtyOf(pid: number): number {
  const hit = pickedList.value.find((x) => x.productId === pid)
  return hit ? hit.qty : 0
}

function addProduct(p: any) {
  const pid = Number(p && p._id)
  if (!pid) return
  const idx = pickedList.value.findIndex((x) => x.productId === pid)
  if (idx >= 0) {
    pickedList.value[idx].qty = Math.min(99999, pickedList.value[idx].qty + 1)
  } else {
    if (pickedList.value.length >= 20) return showToast('一次最多换购 20 款商品', true)
    pickedList.value.push({ productId: pid, name: String(p.name || ''), price: Number(p.price) || 0, qty: 1 })
  }
}

function stepPicked(pid: number, delta: number) {
  const idx = pickedList.value.findIndex((x) => x.productId === pid)
  if (idx < 0) return
  const next = pickedList.value[idx].qty + delta
  if (next <= 0) pickedList.value.splice(idx, 1)
  else pickedList.value[idx].qty = Math.min(99999, next)
}

const newTotal = computed<number>(() =>
  Math.round(pickedList.value.reduce((s, x) => s + x.price * x.qty, 0) * 100) / 100
)
const newTotalQty = computed<number>(() => pickedList.value.reduce((s, x) => s + x.qty, 0))
const diffYuan = computed<number>(() => Math.round((newTotal.value - oldTotal.value) * 100) / 100)
// 1.0.10 昨日-26（3-2A）：未结单尚未收款允许更换任意价格；已付款商品严格限制新总额 >= 原总额
const priceTooLow = computed<boolean>(() => !props.isUnpaid && pickedList.value.length > 0 && diffYuan.value < 0)

async function onSubmit() {
  if (!pickedList.value.length) return showToast('请先选择要换购的新商品（可多选）', true)
  if (priceTooLow.value) return showToast('换购总额低于原商品总额，金额不足无法换品', true)
  const finalReason = reason.value || REASONS[0]
  if (!live.on) {
    closeOverlay()
    showToast('演示模式：已提交多品换品')
    return
  }
  const itemIds = oldList.value.map((x) => Number(x.itemId)).filter((n) => n > 0)
  if (!itemIds.length) return showToast('原商品编号缺失，请刷新重试', true)
  const newItems = pickedList.value.map((x) => ({ productId: x.productId, quantity: x.qty }))
  await submitSwapItem({ itemIds, newItems, reason: finalReason })
}

function onSearchInput(e: any) {
  searchQuery.value = String((e && e.detail && e.detail.value) || '')
}
</script>

<template>
  <view class="k63-staff-mask pointer-events-auto" data-qa="swap-item-modal">
    <view class="absolute inset-0 bg-black/80" @click="closeOverlay()"></view>
    <view class="relative z-10 w-full sheet-up k63-td-sheet k63-td-tall flex flex-col overflow-hidden">
      <view class="k63-td-head flex items-center gap-2.5 pt-3">
        <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center shrink-0" @click="closeOverlay()">‹</view>
        <view class="flex-1 min-w-0">
          <view class="text-sm font-semibold text-[#F4F6FA] truncate">{{ isUnpaid ? '未结商品换品（支持套餐/多选）' : '已付款商品换品（支持套餐/多选）' }}</view>
          <view class="text-[10.5px] text-[#8E95A8] truncate">原品{{ oldList.length > 1 ? `（${oldList.length} 项）` : '' }}：{{ oldSummary }} · {{ isUnpaid ? '原价' : '实付' }} {{ fmt(oldTotal) }}</view>
        </view>
      </view>

      <!-- 分类上方商品搜索框 -->
      <view class="px-4 pt-2 pb-1 shrink-0">
        <view class="flex items-center gap-2 px-3 py-1.5 rounded-xl bg-[#08080C] border border-white/[0.1]">
          <text class="text-xs text-[#6A6E80] shrink-0">⌕</text>
          <input
            :value="searchQuery"
            placeholder="搜索酒水名称..."
            placeholder-style="color:#5E667A"
            class="flex-1 text-xs text-[#F4F6FA]"
            data-qa="swap-search-input"
            @input="onSearchInput"
          />
          <text v-if="searchQuery" class="text-[10px] text-[#8E95A8] px-1 shrink-0" @click="searchQuery = ''">✕</text>
        </view>
      </view>

      <!-- 分类筛选条 -->
      <scroll-view scroll-x enhanced :show-scrollbar="false" class="px-4 py-1.5 border-b border-white/[0.06] shrink-0 whitespace-nowrap">
        <view class="flex items-center gap-1.5">
          <view
            v-for="c in cats"
            :key="c"
            class="px-3 py-1 rounded-full text-[11px] border shrink-0"
            :class="cat === c ? 'btn-silver font-medium' : 'bg-white/[0.03] border-white/[0.07] text-[#8E95A8]'"
            @click="cat = c"
          >{{ c }}</view>
        </view>
      </scroll-view>

      <!-- 可换商品列表：紧凑 3 列多排，点击即加入/加份 -->
      <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="min-height:0;">
        <view class="px-4 py-2.5 space-y-2.5">
          <view v-if="!filtered.length" class="py-8 text-center text-xs text-[#6A6E80]">未找到匹配酒水</view>
          <view v-else class="grid grid-cols-3 gap-1.5">
            <view
              v-for="p in filtered"
              :key="p.id"
              class="p-2 rounded-xl border space-y-1"
              :class="pickedQtyOf(Number(p._id)) > 0 ? 'bg-[#C4253D]/15 border-[#C4253D]/60 text-[#F4F6FA]' : 'bg-white/[0.03] border-white/[0.07] text-[#CFD6E6]'"
              :data-qa="'swap-prod-' + p._id"
              @click="addProduct(p)"
            >
              <view class="flex items-center gap-1">
                <view class="text-[11px] font-medium truncate flex-1">{{ p.name }}</view>
                <text v-if="p.isCombo" class="text-[9px] px-1 rounded bg-white/[0.08] text-[#CFD6E6] shrink-0">套</text>
              </view>
              <view class="flex items-center justify-between text-[10px] font-mono-num">
                <text class="text-[#8E95A8]">{{ fmt(p.price) }}</text>
                <text v-if="pickedQtyOf(Number(p._id)) > 0" class="text-[#E06478] font-semibold">×{{ pickedQtyOf(Number(p._id)) }}</text>
              </view>
            </view>
          </view>
        </view>
      </scroll-view>

      <!-- 已选多新品明细 + 差价条 + 底部预设原因 -->
      <view class="px-4 pt-2.5 pb-3 border-t border-white/[0.08] space-y-2 shrink-0 k64-safe-b">
        <view v-if="pickedList.length" class="p-2.5 rounded-2xl bg-white/[0.04] border border-white/[0.08] space-y-1.5">
          <view class="flex items-center justify-between text-[10.5px] text-[#8E95A8] font-mono-num">
            <text>已选换购（{{ pickedList.length }} 款 · {{ newTotalQty }} 份）</text>
            <text class="text-[#F4F6FA] font-semibold">新总额 {{ fmt(newTotal) }}</text>
          </view>
          <scroll-view scroll-y class="no-scrollbar" style="max-height:92px;">
            <view class="space-y-1.5">
              <view v-for="pk in pickedList" :key="pk.productId" class="flex items-center justify-between gap-2 text-xs">
                <view class="min-w-0 flex-1 flex items-center gap-1.5">
                  <text class="text-[#F4F6FA] truncate">{{ pk.name }}</text>
                  <text class="text-[10px] text-[#8E95A8] font-mono-num shrink-0">{{ fmt(pk.price) }}</text>
                </view>
                <view class="flex items-center gap-2 shrink-0">
                  <view class="w-7 h-7 rounded-full btn-dark flex items-center justify-center text-xs font-mono-num" @click="stepPicked(pk.productId, -1)">−</view>
                  <text class="text-xs font-mono-num font-semibold w-5 text-center">{{ pk.qty }}</text>
                  <view class="w-7 h-7 rounded-full btn-silver flex items-center justify-center text-xs font-mono-num" @click="stepPicked(pk.productId, 1)">+</view>
                </view>
              </view>
            </view>
          </scroll-view>
          <view
            class="px-2.5 py-1.5 rounded-xl text-[10.5px] font-medium"
            :class="priceTooLow ? 'bg-[#C4253D]/20 text-[#E06478] border border-[#C4253D]/40' : 'bg-white/[0.06] text-[#CFD6E6]'"
            data-qa="swap-diff-banner"
          >
            <text v-if="priceTooLow">金额不足无法换品：新总额 {{ fmt(newTotal) }} 低于原总额 {{ fmt(oldTotal) }}</text>
            <text v-else-if="isUnpaid">{{ directSwap ? '未结换品：确认后原商品自动移除并替换为所选新品（应收按新品重算）' : '未结换品：审批通过后原商品自动移除并替换为新品' }}</text>
            <text v-else-if="diffYuan === 0">{{ directSwap ? '平价换品（差价 ¥0）：免审批，确认即出吧台票' : '平价换品（差价 ¥0）：审批通过后直接出吧台票' }}</text>
            <text v-else>{{ directSwap ? '高价换品（需补差 ' + fmt(diffYuan) + '）：免审批，确认后挂起待补差' : '高价换品（需补差 ' + fmt(diffYuan) + '）：审批通过后挂起待补差' }}</text>
          </view>
        </view>

        <view class="flex items-center gap-1.5 flex-wrap" data-qa="swap-reasons">
          <text class="text-[10.5px] text-[#8E95A8] shrink-0">原因</text>
          <view
            v-for="r in REASONS"
            :key="r"
            class="px-2.5 py-1 rounded-full text-[10.5px] border"
            :class="reason === r ? 'bg-white/[0.08] border-white/40 text-[#F4F6FA]' : 'bg-white/[0.03] border-white/[0.07] text-[#8E95A8]'"
            @click="reason = r"
          >{{ r }}</view>
        </view>

        <view class="flex items-center gap-2 pt-1">
          <view class="as-btn flex-1 py-2.5 rounded-full btn-dark text-xs text-center" @click="closeOverlay()">取消</view>
          <view
            class="as-btn flex-1 py-2.5 rounded-full text-xs font-semibold text-center"
            :class="!pickedList.length || priceTooLow ? 'bg-white/[0.06] text-[#6A6E80]' : 'btn-vapor'"
            data-qa="swap-submit-btn"
            @click="onSubmit()"
          >{{ directSwap ? '确认直接换品' : '提交换品审批' }}</view>
        </view>
      </view>
    </view>
  </view>
</template>
