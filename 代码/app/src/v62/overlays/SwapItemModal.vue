<script setup lang="ts">
defineOptions({ options: { virtualHost: true } })
// 0.9.2 #7 换品弹窗：分类上方搜索框 + 紧凑 3 列多排酒水 + 换购条下移 + 底部预设原因（无自定义原因）
import { computed, ref } from 'vue'
import { state as coreState, fmt, closeOverlay, showToast } from '../core'
import { live, submitSwapItem } from '../live'
import { canVoidDirect } from '../logic/tables'

const props = defineProps<{ itemUid: string; itemId?: number; itemName: string; itemQty: number; itemAmount: number }>()
const state = coreState as any
const directSwap = computed(() => canVoidDirect())

const REASONS = ['客人换口味', '换同价/高价品牌', '升级整瓶酒水', '点错需更换']
const searchQuery = ref<string>('')
const cat = ref<string>('全部')
const pickedId = ref<number>(0)
const newQty = ref<number>(Math.max(1, Number(props.itemQty) || 1))
const reason = ref<string>(REASONS[0])

const availableProducts = computed<any[]>(() =>
  (state.menu || []).filter((m: any) => !m.isGroupPkg && !m.soldOut && m._id)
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
const pickedProduct = computed<any>(() => availableProducts.value.find((m: any) => Number(m._id) === pickedId.value) || null)
const newTotal = computed<number>(() => (pickedProduct.value ? Number(pickedProduct.value.price || 0) * newQty.value : 0))
const oldTotal = computed<number>(() => Number(props.itemAmount || 0))
const diffYuan = computed<number>(() => Math.round((newTotal.value - oldTotal.value) * 100) / 100)
const priceTooLow = computed<boolean>(() => !!pickedProduct.value && diffYuan.value < 0)

function stepQty(delta: number) {
  newQty.value = Math.max(1, Math.min(99, newQty.value + delta))
}

async function onSubmit() {
  if (!pickedProduct.value) return showToast('请先选择要换购的新商品', true)
  if (priceTooLow.value) return showToast('换购金额低于原商品，金额不足无法换品', true)
  const finalReason = reason.value || REASONS[0]
  if (!live.on) {
    closeOverlay()
    showToast('演示模式：已提交换品')
    return
  }
  if (!props.itemId) return showToast('原商品编号缺失，请刷新重试', true)
  await submitSwapItem(props.itemId, Number(pickedProduct.value._id), newQty.value, finalReason)
}
</script>

<template>
  <view class="k63-staff-mask pointer-events-auto" data-qa="swap-item-modal">
    <view class="absolute inset-0 bg-black/80" @click="closeOverlay()"></view>
    <view class="relative z-10 w-full sheet-up k63-td-sheet k63-td-tall flex flex-col overflow-hidden">
      <view class="k63-td-head flex items-center gap-2.5 pt-3">
        <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center shrink-0" @click="closeOverlay()">‹</view>
        <view class="flex-1 min-w-0">
          <view class="text-sm font-semibold text-[#F4F6FA] truncate">已付款商品换品</view>
          <view class="text-[10.5px] text-[#8E95A8] truncate">原品：{{ itemName }} ×{{ itemQty }}（实付 {{ fmt(oldTotal) }}）</view>
        </view>
      </view>

      <!-- 0.9.2 #7 分类上方商品搜索框 -->
      <view class="px-4 pt-2 pb-1 shrink-0">
        <view class="flex items-center gap-2 px-3 py-1.5 rounded-xl bg-[#08080C] border border-white/[0.1]">
          <text class="text-xs text-[#6A6E80] shrink-0">⌕</text>
          <input
            :value="searchQuery"
            placeholder="搜索酒水名称..."
            placeholder-style="color:#5E667A"
            class="flex-1 text-xs text-[#F4F6FA]"
            data-qa="swap-search-input"
            @input="(e: any) => searchQuery = String((e && e.detail && e.detail.value) || '')"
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
            :class="cat === c ? 'bg-white/[0.08] border-white/40 text-[#F4F6FA]' : 'bg-white/[0.03] border-white/[0.07] text-[#8E95A8]'"
            @click="cat = c"
          >{{ c }}</view>
        </view>
      </scroll-view>

      <!-- 可换商品列表：紧凑 3 列多排，扩大选酒可视区 -->
      <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="min-height:0;">
        <view class="px-4 py-2.5 space-y-2.5">
          <view v-if="!filtered.length" class="py-8 text-center text-xs text-[#6A6E80]">未找到匹配酒水</view>
          <view v-else class="grid grid-cols-3 gap-1.5">
            <view
              v-for="p in filtered"
              :key="p.id"
              class="p-2 rounded-xl border space-y-1"
              :class="Number(p._id) === pickedId ? 'bg-[#C4253D]/15 border-[#C4253D]/60 text-[#F4F6FA]' : 'bg-white/[0.03] border-white/[0.07] text-[#CFD6E6]'"
              :data-qa="'swap-prod-' + p._id"
              @click="pickedId = Number(p._id)"
            >
              <view class="text-[11px] font-medium truncate">{{ p.name }}</view>
              <view class="flex items-center justify-between text-[10px] font-mono-num">
                <text class="text-[#8E95A8]">{{ fmt(p.price) }}</text>
                <text v-if="Number(p._id) === pickedId" class="text-[#E06478]">✓</text>
              </view>
            </view>
          </view>
        </view>
      </scroll-view>

      <!-- 换购条下移 + 换品原因固定最底（无自定义输入框） -->
      <view class="px-4 pt-2.5 pb-3 border-t border-white/[0.08] space-y-2 shrink-0 k64-safe-b">
        <view v-if="pickedProduct" class="p-2.5 rounded-2xl bg-white/[0.04] border border-white/[0.08] space-y-1.5">
          <view class="flex items-center justify-between gap-2">
            <view class="min-w-0 flex-1">
              <view class="text-xs font-semibold text-[#F4F6FA] truncate">换购：{{ pickedProduct.name }}</view>
              <view class="text-[10.5px] text-[#8E95A8] font-mono-num">单价 {{ fmt(pickedProduct.price) }} · 总额 {{ fmt(newTotal) }}</view>
            </view>
            <view class="flex items-center gap-2 shrink-0">
              <view class="w-7 h-7 rounded-full btn-dark flex items-center justify-center text-xs font-mono-num" @click="stepQty(-1)">−</view>
              <text class="text-xs font-mono-num font-semibold w-5 text-center">{{ newQty }}</text>
              <view class="w-7 h-7 rounded-full btn-silver flex items-center justify-center text-xs font-mono-num" @click="stepQty(1)">+</view>
            </view>
          </view>
          <view
            class="px-2.5 py-1.5 rounded-xl text-[10.5px] font-medium"
            :class="priceTooLow ? 'bg-[#C4253D]/20 text-[#E06478] border border-[#C4253D]/40' : 'bg-white/[0.06] text-[#CFD6E6]'"
            data-qa="swap-diff-banner"
          >
            <text v-if="priceTooLow">金额不足无法换品：换购价 {{ fmt(newTotal) }} 低于原价 {{ fmt(oldTotal) }}</text>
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
            :class="!pickedProduct || priceTooLow ? 'bg-white/[0.06] text-[#6A6E80]' : 'btn-vapor'"
            data-qa="swap-submit-btn"
            @click="onSubmit()"
          >{{ directSwap ? '确认直接换品' : '提交换品审批' }}</view>
        </view>
      </view>
    </view>
  </view>
</template>
