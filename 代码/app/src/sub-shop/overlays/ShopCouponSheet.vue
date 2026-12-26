<script setup lang="ts">
defineOptions({ options: { virtualHost: true } })
// 1.0.6 #6 礼品券模板编辑器：商品券（可绑一般商品或可选套餐）/ 代金券（纯优惠抵扣，严禁计入实收）
import { computed, ref } from 'vue'
import { state as coreState, closeOverlay, showToast } from '../../v62/core'
import { live, shopSaveCouponTemplate, shopToggleCouponTemplate } from '../shopLive'

const props = defineProps<{ tplId?: number; defaultType?: number }>()
const state = coreState as any
const shop = computed<any>(() => state.shop || {})
const existing = computed<any>(() => (shop.value.couponTemplates || []).find((x: any) => Number(x.id) === Number(props.tplId)) || null)

const couponType = ref<number>(existing.value ? (existing.value.couponType === 2 ? 2 : 1) : (props.defaultType === 2 ? 2 : 1))
const name = ref<string>(existing.value ? existing.value.name : '')
const totalStock = ref<string>(existing.value ? String(existing.value.totalStock || 999999) : '999999')
const faceValue = ref<string>(existing.value && existing.value.faceValue > 0 ? String(existing.value.faceValue) : '')
const productId = ref<number>(existing.value && existing.value.productId ? Number(existing.value.productId) : 0)
// 1.0.10 今日-13（2B）：商品券支持关联多款商品打包全送（最多 10 款，每款 1~20 份）
const pickedItems = ref<{ productId: number; productName: string; quantity: number }[]>(
  existing.value && Array.isArray(existing.value.items) && existing.value.items.length
    ? existing.value.items.map((x: any) => ({ productId: Number(x.productId), productName: String(x.productName || ''), quantity: Math.max(1, Number(x.quantity || 1)) }))
    : (existing.value && existing.value.productId && !(Array.isArray(existing.value.groups) && existing.value.groups.length)
      ? [{ productId: Number(existing.value.productId), productName: String(existing.value.productName || ''), quantity: 1 }]
      : []),
)
// 1.1.3 #12（3A）：商品券单品自选组（每组任选 K 种，支持按分类一键全选）
interface CouponGroupDraft {
  name: string
  pickQty: number
  items: { productId: number; productName: string; quantity: number }[]
}
const pickedGroups = ref<CouponGroupDraft[]>(
  existing.value && Array.isArray(existing.value.groups)
    ? existing.value.groups.map((g: any, gi: number) => ({
        name: String(g.name || `单品组${gi + 1}`),
        pickQty: Math.max(1, Number(g.pickQty || 1)),
        items: Array.isArray(g.items)
          ? g.items.map((x: any) => ({ productId: Number(x.productId), productName: String(x.productName || ''), quantity: Math.max(1, Number(x.quantity || 1)) }))
          : [],
      }))
    : [],
)
const productPickOpen = ref(false)
const productQuery = ref('')
const productCatId = ref<number>(0)
const groupPickerIdx = ref<number>(-1)
const groupProdQuery = ref('')
const groupProdCatId = ref<number>(0)
const shopCats = computed<any[]>(() => shop.value.cats || [])

function normYmd(raw: any): string {
  if (!raw) return ''
  const p2 = (n: number) => String(n).padStart(2, '0')
  if (Array.isArray(raw) && raw.length >= 3) return `${raw[0]}-${p2(Number(raw[1]))}-${p2(Number(raw[2]))}`
  if (typeof raw === 'number' && Number.isFinite(raw)) {
    const d = new Date(raw)
    if (!Number.isNaN(d.getTime())) return `${d.getFullYear()}-${p2(d.getMonth() + 1)}-${p2(d.getDate())}`
  }
  const s = String(raw).trim()
  const m = s.match(/^(\d{4})[-/,](\d{1,2})[-/,](\d{1,2})/)
  if (m) return `${m[1]}-${p2(Number(m[2]))}-${p2(Number(m[3]))}`
  return s.slice(0, 10)
}
const validMode = ref<number>(existing.value ? Number(existing.value.validMode || 2) : 2)
const validStart = ref<string>(existing.value ? normYmd(existing.value.validStart) : '')
const validEnd = ref<string>(existing.value ? normYmd(existing.value.validEnd) : '')
function todayYmd() {
  const d = new Date()
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
}
const delayValue = ref<string>(existing.value ? String(existing.value.delayValue || 0) : '0')
const delayUnit = ref<number>(existing.value ? Number(existing.value.delayUnit || 1) : 1)
const validDays = ref<string>(existing.value ? String(existing.value.validDays || 90) : '90')

const thresholdMode = ref<number>(existing.value ? Number(existing.value.thresholdMode || 0) : 0)
const thresholdAmount = ref<string>(existing.value && existing.value.thresholdAmount > 0 ? String(existing.value.thresholdAmount) : '')
const maxPerTable = ref<string>(existing.value ? String(existing.value.maxPerTable || 99) : '99')
const areaMode = ref<number>(existing.value ? Number(existing.value.areaMode || 0) : 0)
const areaIds = ref<number[]>(existing.value && Array.isArray(existing.value.areaIds) ? existing.value.areaIds.slice() : [])

const allowScan = ref<boolean>(existing.value ? existing.value.allowScan !== false : true)
const allowWaiter = ref<boolean>(existing.value ? existing.value.allowWaiter !== false : true)
const allowCashier = ref<boolean>(existing.value ? existing.value.allowCashier !== false : true)
const usageNote = ref<string>(existing.value ? String(existing.value.usageNote || '') : '')

const val = (e: any) => String((e && e.detail && e.detail.value) || '')
const allProducts = computed<any[]>(() => (shop.value.products || []).filter((p: any) => !p.off))
const allSingleProducts = computed<any[]>(() => allProducts.value.filter((p: any) => !p.isCombo && Number(p.productType || 0) !== 1))
const filteredProducts = computed<any[]>(() => {
  const kw = productQuery.value.trim().toLowerCase()
  return allProducts.value.filter((p: any) => {
    if (productCatId.value > 0 && Number(p.catId || 0) !== productCatId.value) return false
    return !kw || String(p.name || '').toLowerCase().includes(kw)
  })
})
const filteredGroupProducts = computed<any[]>(() => {
  const kw = groupProdQuery.value.trim().toLowerCase()
  return allSingleProducts.value.filter((p: any) => {
    if (groupProdCatId.value > 0 && Number(p.catId || 0) !== groupProdCatId.value) return false
    return !kw || String(p.name || '').toLowerCase().includes(kw)
  })
})
const activeGroupDraft = computed<CouponGroupDraft | null>(() => {
  const idx = groupPickerIdx.value
  return idx >= 0 && idx < pickedGroups.value.length ? pickedGroups.value[idx] : null
})
const groupCatAllPicked = computed<boolean>(() => {
  const g = activeGroupDraft.value
  const list = filteredGroupProducts.value
  if (!g || !list.length) return false
  const set = new Set(g.items.map((x) => Number(x.productId)))
  return list.every((p: any) => set.has(Number(p.id)))
})
function isItemPicked(pid: number): boolean {
  return pickedItems.value.some((x) => Number(x.productId) === Number(pid))
}
function togglePickItem(p: any) {
  const pid = Number(p.id)
  const idx = pickedItems.value.findIndex((x) => Number(x.productId) === pid)
  if (idx >= 0) {
    pickedItems.value.splice(idx, 1)
  } else {
    if (pickedItems.value.length >= 10) return showToast('一张商品券最多关联 10 款固定商品', true)
    pickedItems.value.push({ productId: pid, productName: String(p.name || ''), quantity: 1 })
  }
  productId.value = pickedItems.value.length ? pickedItems.value[0].productId : 0
}
function removePickedItem(idx: number) {
  pickedItems.value.splice(idx, 1)
  productId.value = pickedItems.value.length ? pickedItems.value[0].productId : 0
}
function stepPickedItemQty(idx: number, delta: number) {
  const row = pickedItems.value[idx]
  if (!row) return
  const next = row.quantity + delta
  if (next <= 0) {
    removePickedItem(idx)
    return
  }
  if (next > 20) return showToast('单款商品最多 20 份', true)
  row.quantity = next
}
function setPickedItemQty(idx: number, raw: string) {
  const row = pickedItems.value[idx]
  if (!row) return
  const n = Math.floor(Number(raw))
  if (!Number.isFinite(n) || n <= 0) return
  row.quantity = Math.max(1, Math.min(20, n))
}

function addCouponGroup() {
  if (pickedGroups.value.length >= 10) return showToast('一张商品券最多设 10 个单品组', true)
  pickedGroups.value.push({
    name: `单品组${pickedGroups.value.length + 1}`,
    pickQty: 1,
    items: [],
  })
  openGroupPicker(pickedGroups.value.length - 1)
}
function removeCouponGroup(gIdx: number) {
  pickedGroups.value.splice(gIdx, 1)
  if (groupPickerIdx.value === gIdx) groupPickerIdx.value = -1
  else if (groupPickerIdx.value > gIdx) groupPickerIdx.value -= 1
}
function stepGroupPickQty(gIdx: number, delta: number) {
  const g = pickedGroups.value[gIdx]
  if (!g) return
  const cap = Math.max(1, g.items.length || 50)
  g.pickQty = Math.max(1, Math.min(cap, g.pickQty + delta))
}
function setGroupPickQty(gIdx: number, raw: string) {
  const g = pickedGroups.value[gIdx]
  if (!g) return
  const n = Math.floor(Number(raw))
  if (!Number.isFinite(n) || n <= 0) return
  const cap = Math.max(1, g.items.length || 50)
  g.pickQty = Math.max(1, Math.min(cap, n))
}
function openGroupPicker(gIdx: number) {
  groupPickerIdx.value = gIdx
  groupProdQuery.value = ''
  groupProdCatId.value = 0
}
function isGroupItemPicked(g: CouponGroupDraft | null, pid: number): boolean {
  return !!(g && g.items.some((x) => Number(x.productId) === Number(pid)))
}
function toggleGroupItemPick(p: any) {
  const g = activeGroupDraft.value
  if (!g) return
  const pid = Number(p.id)
  const idx = g.items.findIndex((x) => Number(x.productId) === pid)
  if (idx >= 0) {
    g.items.splice(idx, 1)
    if (g.items.length > 0 && g.pickQty > g.items.length) g.pickQty = g.items.length
  } else {
    if (g.items.length >= 50) return showToast('单个单品组最多选 50 款单品', true)
    g.items.push({ productId: pid, productName: String(p.name || ''), quantity: 1 })
  }
}
function toggleGroupCatSelectAll() {
  const g = activeGroupDraft.value
  const list = filteredGroupProducts.value
  if (!g || !list.length) return
  if (groupCatAllPicked.value) {
    const rmSet = new Set(list.map((p: any) => Number(p.id)))
    g.items = g.items.filter((x) => !rmSet.has(Number(x.productId)))
    if (g.items.length > 0 && g.pickQty > g.items.length) g.pickQty = g.items.length
    showToast(`已取消本类 ${list.length} 款`)
  } else {
    const exist = new Set(g.items.map((x) => Number(x.productId)))
    let added = 0
    for (const p of list) {
      const pid = Number(p.id)
      if (exist.has(pid)) continue
      if (g.items.length >= 50) {
        showToast('单个单品组最多选 50 款，已选满', true)
        break
      }
      g.items.push({ productId: pid, productName: String(p.name || ''), quantity: 1 })
      exist.add(pid)
      added++
    }
    if (added > 0) showToast(`已一键加入本类 ${added} 款单品`)
  }
}
function removeGroupItem(gIdx: number, itemIdx: number) {
  const g = pickedGroups.value[gIdx]
  if (!g) return
  g.items.splice(itemIdx, 1)
  if (g.items.length > 0 && g.pickQty > g.items.length) g.pickQty = g.items.length
}
function stepGroupItemQty(gIdx: number, itemIdx: number, delta: number) {
  const g = pickedGroups.value[gIdx]
  const row = g && g.items[itemIdx]
  if (!g || !row) return
  const next = row.quantity + delta
  if (next <= 0) {
    removeGroupItem(gIdx, itemIdx)
    return
  }
  if (next > 20) return showToast('单款商品最多 20 份', true)
  row.quantity = next
}
function setGroupItemQty(gIdx: number, itemIdx: number, raw: string) {
  const g = pickedGroups.value[gIdx]
  const row = g && g.items[itemIdx]
  if (!g || !row) return
  const n = Math.floor(Number(raw))
  if (!Number.isFinite(n) || n <= 0) return
  row.quantity = Math.max(1, Math.min(20, n))
}
const areas = computed<any[]>(() => shop.value.areas || [])

function toggleArea(id: number) {
  const idx = areaIds.value.indexOf(id)
  if (idx >= 0) areaIds.value.splice(idx, 1)
  else areaIds.value.push(id)
}

async function save() {
  if (live.busy) return
  if (!name.value.trim()) return showToast('请填写礼品券名称', true)
  if (couponType.value === 1) {
    if (!pickedItems.value.length && !pickedGroups.value.length) {
      return showToast('商品券请先关联固定商品或添加至少 1 个单品组', true)
    }
    for (let i = 0; i < pickedGroups.value.length; i++) {
      const g = pickedGroups.value[i]
      if (!g.items.length) return showToast(`「${g.name || ('单品组' + (i + 1))}」请至少选择 1 款单品`, true)
      if (g.pickQty < 1 || g.pickQty > g.items.length) {
        return showToast(`「${g.name || ('单品组' + (i + 1))}」任选数量须在 1~${g.items.length} 种之间`, true)
      }
    }
  }
  if (couponType.value === 2 && !(Number(faceValue.value) > 0)) return showToast('代金券请填写大于 0 的面值', true)
  if (validMode.value === 1 && (!validStart.value.trim() || !validEnd.value.trim())) return showToast('固定日期模式请填写开始与结束日期（YYYY-MM-DD）', true)
  if (validMode.value === 3 && !validEnd.value.trim()) return showToast('请填写固定截止日期（YYYY-MM-DD）', true)
  const ok = await shopSaveCouponTemplate({
    id: existing.value ? existing.value.id : undefined,
    name: name.value.trim(),
    couponType: couponType.value,
    totalStock: Number(totalStock.value) || 999999,
    faceValue: couponType.value === 2 ? Number(faceValue.value) || 0 : 0,
    productId: couponType.value === 1 && pickedItems.value.length ? pickedItems.value[0].productId : null,
    items: couponType.value === 1 ? pickedItems.value.map((x) => ({ productId: x.productId, productName: x.productName, quantity: x.quantity })) : [],
    groups: couponType.value === 1
      ? pickedGroups.value.map((g, gi) => ({
          name: g.name.trim() || `单品组${gi + 1}`,
          pickQty: Math.max(1, Math.min(g.items.length, g.pickQty)),
          items: g.items.map((x) => ({ productId: x.productId, productName: x.productName, quantity: Math.max(1, Math.min(20, x.quantity)) })),
        }))
      : [],
    validMode: validMode.value,
    validStart: validStart.value.trim() || null,
    validEnd: validEnd.value.trim() || null,
    delayValue: Number(delayValue.value) || 0,
    delayUnit: delayUnit.value,
    validDays: Number(validDays.value) || 90,
    thresholdMode: thresholdMode.value,
    thresholdAmount: thresholdMode.value > 0 ? Number(thresholdAmount.value) || 0 : 0,
    maxPerTable: Number(maxPerTable.value) || 99,
    areaMode: areaMode.value,
    areaIds: areaMode.value === 1 ? areaIds.value.slice() : [],
    allowScan: allowScan.value,
    allowWaiter: allowWaiter.value,
    allowCashier: allowCashier.value,
    usageNote: usageNote.value.trim(),
    enabled: existing.value ? existing.value.enabled !== false : true,
  })
  if (ok) closeOverlay()
}

async function toggleEnabled() {
  if (!existing.value || live.busy) return
  const ok = await shopToggleCouponTemplate(existing.value.id, !existing.value.enabled, existing.value.name)
  if (ok) closeOverlay()
}
</script>

<template>
  <view v-if="live.on" class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/82 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative z-10 w-full sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 k63-td-tall flex flex-col overflow-hidden" data-qa="shop-coupon-sheet">
      <view class="flex items-center gap-2.5 shrink-0 pb-3">
        <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-sm flex items-center justify-center shrink-0" data-qa="shop-coupon-back" @click="closeOverlay()">‹</view>
        <view class="min-w-0 flex-1">
          <view class="text-sm font-semibold text-[#F4F6FA]">{{ existing ? '编辑礼品券' : '新建礼品券' }}</view>
          <view class="text-[10px] text-[#8E95A8] mt-0.5">支持商品券（含可选套餐）与代金券（纯优惠抵扣）</view>
        </view>
      </view>

      <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar k63-op-body-scroll">
        <view class="space-y-3.5 pb-4">
          <view v-if="!existing" class="grid grid-cols-2 gap-2">
            <view class="as-btn py-2.5 rounded-xl text-xs text-center" :class="couponType === 1 ? 'btn-silver font-semibold' : 'btn-dark text-[#9DA4B8]'" @click="couponType = 1">商品券（抵商品/套餐）</view>
            <view class="as-btn py-2.5 rounded-xl text-xs text-center" :class="couponType === 2 ? 'btn-silver font-semibold' : 'btn-dark text-[#9DA4B8]'" @click="couponType = 2">代金券（抵扣现金）</view>
          </view>
          <view v-else class="px-3 py-2 rounded-xl bg-white/[0.04] border border-white/[0.08] flex items-center justify-between text-xs">
            <text class="text-[#8E95A8]">券类型</text>
            <text class="text-[#F4F6FA] font-medium">{{ couponType === 2 ? '代金券' : '商品券' }}</text>
          </view>

          <view class="space-y-1.5">
            <view class="text-[10.5px] text-[#8E95A8]">礼品券名称（必填）</view>
            <input type="text" :value="name" :maxlength="32" placeholder="如：特调赠送券 / 满300减50代金券" placeholder-style="color:#6A6E80" class="w-full px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] text-xs text-[#F3F4F8]" @input="name = val($event)" />
          </view>

          <view class="grid grid-cols-2 gap-2">
            <view class="space-y-1.5">
              <view class="text-[10.5px] text-[#8E95A8]">总发券数（默认 999999）</view>
              <input type="number" :value="totalStock" placeholder="999999" placeholder-style="color:#6A6E80" class="w-full px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-xs text-[#F3F4F8]" @input="totalStock = val($event)" />
            </view>
            <view v-if="couponType === 2" class="space-y-1.5">
              <view class="text-[10.5px] text-[#8E95A8]">面值（元 · 不计入实收）</view>
              <input type="digit" :value="faceValue" placeholder="如：50" placeholder-style="color:#6A6E80" class="w-full px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-xs text-[#F3F4F8]" @input="faceValue = val($event)" />
            </view>
            <view v-else class="space-y-1.5">
              <view class="text-[10.5px] text-[#8E95A8]">每桌限用张数</view>
              <input type="number" :value="maxPerTable" placeholder="99" placeholder-style="color:#6A6E80" class="w-full px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-xs text-[#F3F4F8]" @input="maxPerTable = val($event)" />
            </view>
          </view>

          <view v-if="couponType === 2" class="px-3 py-2 rounded-xl card-crimson text-[10.5px] text-[#E5687D]">
            财务红线：门店自发代金券按纯优惠抵扣应收，严格不计入当天实收、业绩与员工提成。
          </view>

          <view v-if="couponType === 1" class="space-y-3">
            <!-- 固定商品区 -->
            <view class="space-y-2">
              <view class="flex items-center justify-between">
                <text class="text-[10.5px] text-[#8E95A8]">固定商品 / 套餐（打包全送，可留空仅配单品组）</text>
                <text class="text-[10.5px] k63-c-peach" @click="productPickOpen = !productPickOpen">{{ productPickOpen ? '收起商品库' : (pickedItems.length ? '+ 继续添加' : '选择商品') }}</text>
              </view>
              <view v-if="pickedItems.length" class="space-y-1.5">
                <view v-for="(it, idx) in pickedItems" :key="'ci-' + it.productId" class="px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.1] flex items-center justify-between gap-2">
                  <view class="flex items-center gap-2 min-w-0 flex-1">
                    <view
                      class="as-btn-c rounded-full text-xs text-center shrink-0"
                      style="width:22px;height:22px;line-height:20px;background:rgba(196,37,61,0.2);border:1px solid rgba(229,104,125,0.45);color:#E5687D;"
                      data-qa="coupon-item-del"
                      @click="removePickedItem(idx)"
                    >−</view>
                    <text class="text-xs text-[#F3F4F8] truncate">{{ it.productName }}</text>
                  </view>
                  <view class="flex items-center gap-1.5 shrink-0">
                    <view class="as-btn-c w-7 h-7 rounded-full btn-dark text-xs text-center" @click="stepPickedItemQty(idx, -1)">−</view>
                    <input
                      type="number"
                      :value="String(it.quantity)"
                      class="font-mono-num text-xs text-[#F4F6FA] rounded-lg bg-white/[0.06] border border-white/[0.12] text-center"
                      style="width:36px;height:26px;padding:0 2px;"
                      data-qa="coupon-item-qty-input"
                      @input="setPickedItemQty(idx, val($event))"
                    />
                    <view class="as-btn-c w-7 h-7 rounded-full btn-silver text-xs text-center" @click="stepPickedItemQty(idx, 1)">+</view>
                  </view>
                </view>
                <view class="text-[10px] text-[#7D8498]">核销此券时一次性免费赠送以上固定商品（点左侧红减号移除，数字可直接点击修改）</view>
              </view>
              <view v-else class="px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] text-xs text-[#6A6E80]" @click="productPickOpen = !productPickOpen">
                点击选择 1~10 款固定酒水或店内套餐（选填）
              </view>
              <!-- 1.0.11 #17：新建礼品券商品选择改为左边分类、右边商品 -->
              <view v-if="productPickOpen" class="p-2.5 rounded-2xl bg-[#08080C] border border-white/[0.08] space-y-2">
                <input :value="productQuery" placeholder="搜商品或套餐名..." placeholder-style="color:#5E667A" class="w-full px-2.5 py-1.5 rounded-lg bg-white/[0.04] text-xs text-[#F3F4F8]" @input="productQuery = val($event)" />
                <view class="flex gap-2 items-start">
                  <view class="shrink-0 space-y-1" style="width:68px;padding-right:6px;border-right:1px solid rgba(255,255,255,0.08);">
                    <view class="px-1.5 py-1.5 rounded-lg text-[10.5px] text-center truncate" :class="productCatId === 0 ? 'btn-silver font-semibold' : 'text-[#9DA4B8]'" @click="productCatId = 0">全部</view>
                    <view v-for="c in shopCats" :key="'cc-' + c.id" class="px-1.5 py-1.5 rounded-lg text-[10.5px] text-center truncate" :class="productCatId === c.id ? 'btn-silver font-semibold' : 'text-[#9DA4B8]'" @click="productCatId = c.id">{{ c.name }}</view>
                  </view>
                  <view class="flex-1 min-w-0 grid grid-cols-2 gap-1.5">
                    <view v-if="!filteredProducts.length" class="col-span-2 py-4 text-center text-[11px] text-[#6A6E80]">该分类暂无可选商品</view>
                    <view v-for="p in filteredProducts" :key="p.id" class="px-2.5 py-1.5 rounded-lg text-[11px] truncate" :class="isItemPicked(p.id) ? 'btn-silver' : 'btn-dark text-[#CFD6E6]'" @click="togglePickItem(p)">{{ isItemPicked(p.id) ? '✓ ' : '+ ' }}{{ p.name }}</view>
                  </view>
                </view>
              </view>
            </view>

            <!-- 1.1.3 #12（3A）：单品自选组（单品组）配置区 -->
            <view class="space-y-2 pt-2 border-t border-white/[0.06]" data-qa="coupon-groups-editor">
              <view class="flex items-center justify-between">
                <text class="text-[10.5px] text-[#8E95A8]">单品组（验券时现场任选 K 种）</text>
                <text class="text-[10.5px] k63-c-peach" data-qa="coupon-group-add" @click="addCouponGroup()">+ 添加单品组</text>
              </view>
              <view v-if="!pickedGroups.length" class="px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.08] text-[11px] text-[#6A6E80]" @click="addCouponGroup()">
                暂未设置单品组，点击「+ 添加单品组」可配置如「啤酒 6 选 1」「软饮任选 2 种」
              </view>
              <view v-for="(g, gIdx) in pickedGroups" :key="'cg-ed-' + gIdx" class="p-3 rounded-2xl bg-[#08080C] border border-white/[0.09] space-y-2">
                <view class="flex items-center justify-between gap-2">
                  <input
                    type="text"
                    :value="g.name"
                    :maxlength="24"
                    placeholder="单品组名称（如：精酿任选）"
                    placeholder-style="color:#6A6E80"
                    class="flex-1 min-w-0 px-2.5 py-1.5 rounded-lg bg-white/[0.04] border border-white/[0.08] text-xs text-[#F3F4F8]"
                    @input="g.name = val($event)"
                  />
                  <view class="as-btn px-2.5 py-1 rounded-full btn-dark text-[10px] text-[#E5687D] shrink-0" @click="removeCouponGroup(gIdx)">删组</view>
                </view>
                <view class="flex items-center justify-between gap-2">
                  <view class="flex items-center gap-1.5">
                    <text class="text-[10.5px] text-[#9DA4B8]">验券时任选</text>
                    <view class="as-btn-c rounded-full btn-dark text-xs text-center" style="width:24px;height:24px;" @click="stepGroupPickQty(gIdx, -1)">−</view>
                    <input
                      type="number"
                      :value="String(g.pickQty)"
                      class="font-mono-num text-xs text-[#F4F6FA] rounded-lg bg-white/[0.06] border border-white/[0.12] text-center"
                      style="width:34px;height:24px;padding:0 2px;"
                      @input="setGroupPickQty(gIdx, val($event))"
                    />
                    <view class="as-btn-c rounded-full btn-silver text-xs text-center" style="width:24px;height:24px;" @click="stepGroupPickQty(gIdx, 1)">+</view>
                    <text class="text-[10.5px] text-[#9DA4B8]">种（共 {{ g.items.length }} 款可选）</text>
                  </view>
                  <view class="as-btn px-2.5 py-1 rounded-full btn-silver text-[10.5px] font-medium shrink-0" data-qa="coupon-group-pick-btn" @click="openGroupPicker(gIdx)">+ 选单品</view>
                </view>
                <view v-if="g.items.length" class="space-y-1.5 pt-1 border-t border-white/[0.05]">
                  <view v-for="(gi, itemIdx) in g.items" :key="'cgi-ed-' + gIdx + '-' + gi.productId" class="px-2.5 py-1.5 rounded-xl bg-[#101016] border border-white/[0.08] flex items-center justify-between gap-2">
                    <view class="flex items-center gap-2 min-w-0 flex-1">
                      <view
                        class="as-btn-c rounded-full text-xs text-center shrink-0"
                        style="width:20px;height:20px;line-height:18px;background:rgba(196,37,61,0.2);border:1px solid rgba(229,104,125,0.45);color:#E5687D;"
                        @click="removeGroupItem(gIdx, itemIdx)"
                      >−</view>
                      <text class="text-xs text-[#F3F4F8] truncate">{{ gi.productName }}</text>
                    </view>
                    <view class="flex items-center gap-1.5 shrink-0">
                      <view class="as-btn-c rounded-full btn-dark text-xs text-center" style="width:24px;height:24px;" @click="stepGroupItemQty(gIdx, itemIdx, -1)">−</view>
                      <input
                        type="number"
                        :value="String(gi.quantity)"
                        class="font-mono-num text-xs text-[#F4F6FA] rounded-lg bg-white/[0.06] border border-white/[0.12] text-center"
                        style="width:34px;height:24px;padding:0 2px;"
                        @input="setGroupItemQty(gIdx, itemIdx, val($event))"
                      />
                      <view class="as-btn-c rounded-full btn-silver text-xs text-center" style="width:24px;height:24px;" @click="stepGroupItemQty(gIdx, itemIdx, 1)">+</view>
                    </view>
                  </view>
                </view>
              </view>
            </view>
          </view>

          <view class="space-y-2 pt-1 border-t border-white/[0.06]">
            <view class="text-[10.5px] text-[#8E95A8]">使用日期规则</view>
            <view class="grid grid-cols-3 gap-1.5">
              <view class="as-btn py-2 rounded-xl text-[10.5px] text-center" :class="validMode === 1 ? 'btn-silver' : 'btn-dark text-[#9DA4B8]'" @click="validMode = 1">固定日期</view>
              <view class="as-btn py-2 rounded-xl text-[10.5px] text-center" :class="validMode === 2 ? 'btn-silver' : 'btn-dark text-[#9DA4B8]'" @click="validMode = 2">领后相对天数</view>
              <view class="as-btn py-2 rounded-xl text-[10.5px] text-center" :class="validMode === 3 ? 'btn-silver' : 'btn-dark text-[#9DA4B8]'" @click="validMode = 3">相对+固定截止</view>
            </view>
            <view v-if="validMode === 1" class="grid grid-cols-2 gap-2">
              <picker mode="date" :value="validStart || todayYmd()" @change="validStart = val($event)">
                <view class="px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-xs flex items-center justify-between" :class="validStart ? 'text-[#F3F4F8]' : 'text-[#6A6E80]'" data-qa="coupon-valid-start-picker">
                  <text>{{ validStart || '选择开始日期' }}</text>
                  <text class="text-[10px] text-[#8E95A8]">▾</text>
                </view>
              </picker>
              <picker mode="date" :value="validEnd || validStart || todayYmd()" @change="validEnd = val($event)">
                <view class="px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-xs flex items-center justify-between" :class="validEnd ? 'text-[#F3F4F8]' : 'text-[#6A6E80]'" data-qa="coupon-valid-end-picker">
                  <text>{{ validEnd || '选择结束日期' }}</text>
                  <text class="text-[10px] text-[#8E95A8]">▾</text>
                </view>
              </picker>
            </view>
            <view v-else class="grid grid-cols-3 gap-2">
              <view class="space-y-1">
                <view class="text-[10px] text-[#7D8498]">领后延迟生效</view>
                <input type="number" :value="delayValue" placeholder="0" placeholder-style="color:#6A6E80" class="w-full px-2.5 py-2 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-xs text-[#F3F4F8]" @input="delayValue = val($event)" />
              </view>
              <view class="space-y-1">
                <view class="text-[10px] text-[#7D8498]">延迟单位</view>
                <view class="as-btn py-2 rounded-xl btn-dark text-xs text-center" @click="delayUnit = delayUnit === 1 ? 2 : 1">{{ delayUnit === 2 ? '小时' : '天' }}</view>
              </view>
              <view v-if="validMode === 2" class="space-y-1">
                <view class="text-[10px] text-[#7D8498]">有效天数</view>
                <input type="number" :value="validDays" placeholder="90" placeholder-style="color:#6A6E80" class="w-full px-2.5 py-2 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-xs text-[#F3F4F8]" @input="validDays = val($event)" />
              </view>
              <view v-else class="space-y-1">
                <view class="text-[10px] text-[#7D8498]">截止日期</view>
                <picker mode="date" :value="validEnd || todayYmd()" @change="validEnd = val($event)">
                  <view class="w-full px-2.5 py-2 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-xs flex items-center justify-between" :class="validEnd ? 'text-[#F3F4F8]' : 'text-[#6A6E80]'" data-qa="coupon-rel-end-picker">
                    <text>{{ validEnd || '选日期' }}</text>
                    <text class="text-[10px] text-[#8E95A8]">▾</text>
                  </view>
                </picker>
              </view>
            </view>
          </view>

          <view class="space-y-2 pt-1 border-t border-white/[0.06]">
            <view class="text-[10.5px] text-[#8E95A8]">核销门槛与每桌限制</view>
            <view class="grid grid-cols-3 gap-1.5">
              <view class="as-btn py-2 rounded-xl text-[10.5px] text-center" :class="thresholdMode === 0 ? 'btn-silver' : 'btn-dark text-[#9DA4B8]'" @click="thresholdMode = 0">不限门槛</view>
              <view class="as-btn py-2 rounded-xl text-[10.5px] text-center" :class="thresholdMode === 1 ? 'btn-silver' : 'btn-dark text-[#9DA4B8]'" @click="thresholdMode = 1">应付满用 1 张</view>
              <view class="as-btn py-2 rounded-xl text-[10.5px] text-center" :class="thresholdMode === 2 ? 'btn-silver' : 'btn-dark text-[#9DA4B8]'" @click="thresholdMode = 2">应付每满用 1 张</view>
            </view>
            <view class="grid grid-cols-2 gap-2">
              <input v-if="thresholdMode > 0" type="digit" :value="thresholdAmount" placeholder="门槛金额（元）" placeholder-style="color:#6A6E80" class="px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-xs text-[#F3F4F8]" @input="thresholdAmount = val($event)" />
              <input v-if="couponType === 2" type="number" :value="maxPerTable" placeholder="每桌最多用几张（默认99）" placeholder-style="color:#6A6E80" class="px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-xs text-[#F3F4F8]" @input="maxPerTable = val($event)" />
            </view>
          </view>

          <view v-if="areas.length" class="space-y-1.5 pt-1 border-t border-white/[0.06]">
            <view class="flex items-center justify-between">
              <text class="text-[10.5px] text-[#8E95A8]">适用桌台区域</text>
              <view class="flex items-center gap-1.5">
                <view class="as-btn px-2.5 py-1 rounded-full text-[10px]" :class="areaMode === 0 ? 'btn-silver' : 'btn-dark'" @click="areaMode = 0">全部区域</view>
                <view class="as-btn px-2.5 py-1 rounded-full text-[10px]" :class="areaMode === 1 ? 'btn-silver' : 'btn-dark'" @click="areaMode = 1">部分区域</view>
              </view>
            </view>
            <view v-if="areaMode === 1" class="flex flex-wrap gap-1.5">
              <view v-for="a in areas" :key="a.id" class="as-btn px-2.5 py-1 rounded-full text-[10.5px]" :class="areaIds.includes(a.id) ? 'btn-silver' : 'btn-dark text-[#9DA4B8]'" @click="toggleArea(a.id)">{{ a.name }}</view>
            </view>
          </view>

          <view class="space-y-1.5 pt-1 border-t border-white/[0.06]">
            <view class="text-[10.5px] text-[#8E95A8]">核销渠道（默认全勾）</view>
            <view class="grid grid-cols-3 gap-1.5">
              <view class="as-btn py-2 rounded-xl text-[10.5px] text-center" :class="allowScan ? 'btn-silver' : 'btn-dark text-[#7D8498]'" @click="allowScan = !allowScan">{{ allowScan ? '✓ 扫码点单' : '扫码点单' }}</view>
              <view class="as-btn py-2 rounded-xl text-[10.5px] text-center" :class="allowWaiter ? 'btn-silver' : 'btn-dark text-[#7D8498]'" @click="allowWaiter = !allowWaiter">{{ allowWaiter ? '✓ 服务员核销' : '服务员核销' }}</view>
              <view class="as-btn py-2 rounded-xl text-[10.5px] text-center" :class="allowCashier ? 'btn-silver' : 'btn-dark text-[#7D8498]'" @click="allowCashier = !allowCashier">{{ allowCashier ? '✓ 收银台核销' : '收银台核销' }}</view>
            </view>
          </view>

          <view class="space-y-1.5">
            <view class="text-[10.5px] text-[#8E95A8]">礼券使用说明（可选）</view>
            <input type="text" :value="usageNote" :maxlength="120" placeholder="如：周末及节假日通用，不与其它优惠同享" placeholder-style="color:#6A6E80" class="w-full px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] text-xs text-[#F3F4F8]" @input="usageNote = val($event)" />
          </view>
        </view>
      </scroll-view>

      <view class="space-y-2 pt-2.5 border-t border-white/[0.06] shrink-0 k64-safe-b">
        <view class="as-btn w-full py-3 rounded-full btn-vapor text-xs text-center font-medium" @click="save()">{{ existing ? '保存礼券修改' : '创建礼品券' }}</view>
        <view v-if="existing" class="as-btn w-full py-2.5 rounded-full btn-dark text-xs text-center" :class="existing.enabled ? 'text-[#E5687D]' : 'text-[#CFD6E6]'" @click="toggleEnabled()">{{ existing.enabled ? '停用此礼券' : '重新启用此礼券' }}</view>
      </view>

      <!-- 1.1.3 #12：单品组选品子抽屉（左分类右单品 + 本分类一键全选 + 醒目大完成按钮） -->
      <view v-if="activeGroupDraft" class="absolute inset-0 z-20 flex flex-col justify-end" data-qa="coupon-group-picker-drawer">
        <view class="absolute inset-0 bg-black/80" @click="groupPickerIdx = -1"></view>
        <view class="relative z-10 w-full sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.14] p-5 flex flex-col overflow-hidden" style="height:82vh;">
          <view class="flex items-center gap-2.5 pb-3 border-b border-white/[0.07] shrink-0">
            <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-sm flex items-center justify-center shrink-0" data-qa="coupon-group-picker-back" @click="groupPickerIdx = -1">‹</view>
            <view class="min-w-0 flex-1">
              <view class="text-sm font-semibold text-[#F4F6FA] truncate">选择单品 · {{ activeGroupDraft.name || '单品组' }}</view>
              <view class="text-[10px] text-[#8E95A8] mt-0.5">仅展示单品（不含套餐），已选 {{ activeGroupDraft.items.length }} 款 / 最多 50 款</view>
            </view>
          </view>
          <view class="pt-2.5 pb-2 space-y-2 shrink-0">
            <input :value="groupProdQuery" placeholder="搜单品名称..." placeholder-style="color:#5E667A" class="w-full px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.1] text-xs text-[#F3F4F8]" @input="groupProdQuery = val($event)" />
            <view class="flex items-center justify-between gap-2 px-2.5 py-1.5 rounded-xl bg-white/[0.04] border border-white/[0.08]">
              <text class="text-[11px] text-[#9DA4B8]">当前展示 {{ filteredGroupProducts.length }} 款单品</text>
              <view
                class="as-btn px-3 py-1 rounded-full text-[11px] font-medium shrink-0"
                :class="groupCatAllPicked ? 'btn-dark text-[#E5687D]' : 'btn-silver'"
                data-qa="coupon-group-select-all"
                @click="toggleGroupCatSelectAll()"
              >{{ groupCatAllPicked ? '取消本类全选' : '本分类一键全选' }}</view>
            </view>
          </view>
          <view class="flex-1 flex gap-2 overflow-hidden" style="min-height:0;">
            <scroll-view scroll-y enhanced :show-scrollbar="false" class="shrink-0 no-scrollbar" style="width:76px;height:100%;padding-right:6px;border-right:1px solid rgba(255,255,255,0.08);">
              <view class="space-y-1 pb-4">
                <view class="px-1.5 py-2 rounded-lg text-[10.5px] text-center truncate" :class="groupProdCatId === 0 ? 'btn-silver font-semibold' : 'text-[#9DA4B8]'" @click="groupProdCatId = 0">全部</view>
                <view v-for="c in shopCats" :key="'gc-' + c.id" class="px-1.5 py-2 rounded-lg text-[10.5px] text-center truncate" :class="groupProdCatId === c.id ? 'btn-silver font-semibold' : 'text-[#9DA4B8]'" @click="groupProdCatId = c.id">{{ c.name }}</view>
              </view>
            </scroll-view>
            <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 min-w-0 no-scrollbar" style="height:100%;">
              <view class="grid grid-cols-2 gap-1.5 pb-4">
                <view v-if="!filteredGroupProducts.length" class="col-span-2 py-8 text-center text-xs text-[#6A6E80]">该分类暂无可选单品</view>
                <view
                  v-for="p in filteredGroupProducts"
                  :key="'gp-' + p.id"
                  class="px-2.5 py-2 rounded-xl text-[11px] truncate"
                  :class="isGroupItemPicked(activeGroupDraft, p.id) ? 'btn-silver font-medium' : 'btn-dark text-[#CFD6E6]'"
                  @click="toggleGroupItemPick(p)"
                >{{ isGroupItemPicked(activeGroupDraft, p.id) ? '✓ ' : '+ ' }}{{ p.name }}</view>
              </view>
            </scroll-view>
          </view>
          <view class="pt-3 border-t border-white/[0.07] shrink-0 k64-safe-b">
            <view class="as-btn w-full py-3 rounded-full btn-vapor text-sm font-semibold text-center" data-qa="coupon-group-pick-done" @click="groupPickerIdx = -1">完成选品（已选 {{ activeGroupDraft.items.length }} 款）</view>
          </view>
        </view>
      </view>
    </view>
  </view>
</template>
