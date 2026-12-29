<script setup lang="ts">
// 1.0.12 Part A（新增#3）：商品大类独立「时段品」模块
// - 可新增多条时段规则，时间段全部使用 <picker mode="time"> 选择，不手填
// - 支持勾选商品分类（以后新增该分类的商品自动按此时段可售）与批量选商品（左分类竖列、右商品多选）
defineOptions({ options: { virtualHost: true } })
import { computed, onMounted, ref } from 'vue'
import { state as coreState, fmt, showToast } from '../../v62/core'
import { closeShopScreen } from '../../v62/shopBridge'
import {
  live,
  whoNow,
  shopCanModule,
  loadShopTimeWindows,
  shopSaveTimeWindow,
  shopToggleTimeWindow,
  shopDeleteTimeWindow,
} from '../shopLive'

const state = coreState as any
const shop = computed(() => (state.shop && state.shop.who === whoNow() ? state.shop : { cats: [], products: [], timeWindows: [] }))
const isAdmin = computed(() => shopCanModule('time_window'))
const cats = computed<any[]>(() => shop.value.cats || [])
const products = computed<any[]>(() => (shop.value.products || []).filter((p: any) => p && !p.off))
const rules = computed<any[]>(() => shop.value.timeWindows || [])

const catNameById = computed<Record<number, string>>(() => {
  const m: Record<number, string> = {}
  cats.value.forEach((c: any) => { m[Number(c.id)] = c.name })
  return m
})

onMounted(() => {
  if (live.on) loadShopTimeWindows()
})

const val = (e: any) => String((e && e.detail && e.detail.value) || '')

// ==================== 新增 / 编辑时段规则抽屉 ====================
const sheetOpen = ref(false)
const editId = ref<number>(0)
const draftName = ref('')
const draftWindows = ref<{ start: string; end: string }[]>([{ start: '20:00', end: '02:00' }])
const draftCatIds = ref<number[]>([])
const draftProdIds = ref<number[]>([])
const draftEnabled = ref(true)
// 顶部双页签防嵌套纵向滚动：0 = 时段与分类，1 = 批量选商品（左分类右商品）
const sheetTab = ref<number>(0)
const isTabRule = computed(() => sheetTab.value === 0)

// 左分类右商品筛选状态
const pickCatId = ref<number>(0)
const pickKw = ref('')
const rightProducts = computed<any[]>(() => {
  const q = pickKw.value.trim().toLowerCase()
  return products.value.filter((p: any) => {
    if (pickCatId.value > 0 && Number(p.catId || 0) !== pickCatId.value) return false
    if (q && !String(p.name || '').toLowerCase().includes(q)) return false
    return true
  })
})
const allRightPicked = computed(() => {
  const list = rightProducts.value
  return list.length > 0 && list.every((p: any) => draftProdIds.value.includes(Number(p.id)))
})

function openCreate() {
  if (!isAdmin.value) return showToast('时段品规则仅店长/老板可配置', true)
  editId.value = 0
  draftName.value = ''
  draftWindows.value = [{ start: '20:00', end: '02:00' }]
  draftCatIds.value = []
  draftProdIds.value = []
  draftEnabled.value = true
  sheetTab.value = 0
  pickCatId.value = 0
  pickKw.value = ''
  sheetOpen.value = true
}

function openEdit(r: any) {
  if (!isAdmin.value) return
  editId.value = Number(r.id || 0)
  draftName.value = String(r.name || '')
  draftWindows.value = Array.isArray(r.windows) && r.windows.length
    ? r.windows.map((w: any) => ({ start: String(w.start || '20:00'), end: String(w.end || '02:00') }))
    : [{ start: '20:00', end: '02:00' }]
  draftCatIds.value = Array.isArray(r.categoryIds) ? r.categoryIds.map((x: any) => Number(x)) : []
  draftProdIds.value = Array.isArray(r.productIds) ? r.productIds.map((x: any) => Number(x)) : []
  draftEnabled.value = r.enabled !== false
  sheetTab.value = 0
  pickCatId.value = 0
  pickKw.value = ''
  sheetOpen.value = true
}

function applyPreset(label: string, start: string, end: string) {
  if (!draftName.value.trim()) draftName.value = label
  draftWindows.value = [{ start, end }]
}

function addWindowRow() {
  if (draftWindows.value.length >= 4) return showToast('最多添加 4 个可售时间段', true)
  draftWindows.value.push({ start: '18:00', end: '22:00' })
}

function removeWindowRow(idx: number) {
  if (draftWindows.value.length <= 1) return showToast('至少保留 1 个可售时间段', true)
  draftWindows.value.splice(idx, 1)
}

function onPickTime(idx: number, key: 'start' | 'end', e: any) {
  const v = val(e).trim()
  if (!v || !draftWindows.value[idx]) return
  draftWindows.value[idx][key] = v
}

function toggleCat(cid: number) {
  const i = draftCatIds.value.indexOf(cid)
  if (i >= 0) draftCatIds.value.splice(i, 1)
  else draftCatIds.value.push(cid)
}

function toggleProd(pid: number) {
  const i = draftProdIds.value.indexOf(pid)
  if (i >= 0) draftProdIds.value.splice(i, 1)
  else draftProdIds.value.push(pid)
}

function togglePickAllRight() {
  const ids = rightProducts.value.map((p: any) => Number(p.id))
  if (!ids.length) return
  if (allRightPicked.value) {
    const drop = new Set(ids)
    draftProdIds.value = draftProdIds.value.filter((x) => !drop.has(x))
  } else {
    const set = new Set([...draftProdIds.value, ...ids])
    draftProdIds.value = Array.from(set)
  }
}

function catPickedProdCount(cid: number): number {
  const set = new Set(draftProdIds.value)
  return products.value.filter((p: any) => (cid === 0 || Number(p.catId || 0) === cid) && set.has(Number(p.id))).length
}

function ruleCatsSummary(r: any): string {
  const ids: number[] = Array.isArray(r.categoryIds) ? r.categoryIds : []
  if (!ids.length) return ''
  return ids.map((id) => catNameById.value[Number(id)] || ('分类#' + id)).join('、')
}

async function commitSave() {
  const nm = draftName.value.trim()
  if (!nm) return showToast('请填写时段名称（如：早场 / 晚市）', true)
  for (let i = 0; i < draftWindows.value.length; i++) {
    const w = draftWindows.value[i]
    if (!w.start || !w.end || w.start === w.end) {
      return showToast(`第 ${i + 1} 段起止时间不能相同`, true)
    }
  }
  if (!draftCatIds.value.length && !draftProdIds.value.length) {
    return showToast('请至少选择 1 个商品分类或具体商品', true)
  }
  const ok = await shopSaveTimeWindow({
    id: editId.value || undefined,
    name: nm,
    windows: draftWindows.value.map((w) => ({ start: w.start, end: w.end })),
    categoryIds: [...draftCatIds.value],
    productIds: [...draftProdIds.value],
    enabled: draftEnabled.value,
  })
  if (ok) sheetOpen.value = false
}

function confirmDelete(r: any) {
  uni.showModal({
    title: '删除时段规则',
    content: `确认删除时段「${r.name}」？删除后对应商品将立即解除此时段限制。`,
    confirmText: '确认删除',
    confirmColor: '#C4253D',
    success: async (res) => {
      if (res.confirm) await shopDeleteTimeWindow(Number(r.id))
    },
  })
}
</script>

<template>
  <view v-if="live.on" class="flex-1 flex flex-col overflow-hidden fade-in" data-qa="shop-time-window-view">
    <view class="k63-sub-head" style="padding-right:var(--cap-right, 112px);">
      <view class="flex items-center justify-between gap-2 w-full">
        <view class="flex items-center gap-2 min-w-0 flex-1">
          <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs shrink-0 text-center" data-qa="tw-back" @click="closeShopScreen()">‹</view>
          <view class="min-w-0">
            <view class="text-sm font-semibold text-[#F4F6FA] truncate">时段品</view>
            <view class="text-[10px] text-[#8E95A8]">共 {{ rules.length }} 条时段规则 · 选分类自动覆盖未来新品</view>
          </view>
        </view>
        <view v-if="isAdmin" class="as-btn px-3 py-1.5 rounded-full btn-vapor text-xs font-medium shrink-0" data-qa="tw-add-btn" @click="openCreate()">+ 新增时段</view>
      </view>
    </view>

    <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="height:0;min-height:0;">
      <view class="px-[18px] py-3 pb-8 space-y-2.5">
        <view class="px-3 py-2 rounded-xl bg-white/[0.04] border border-white/[0.08] text-[10.5px] text-[#9DA4B8]">
          仅在所选时间段内可点单（含客人扫码点单），其余时段自动估清；勾选分类后，以后新增到该分类的商品也自动按此时段可售。
        </view>
        <view v-if="!rules.length" class="k63-sm-card py-10 text-center text-xs text-[#7D8498]">暂无时段品规则，点右上角「+ 新增时段」</view>
        <view v-for="r in rules" :key="r.id" class="k63-sm-card space-y-2" :data-qa="'tw-rule-' + r.id" @click="openEdit(r)">
          <view class="flex items-center justify-between gap-2">
            <view class="min-w-0 flex-1">
              <view class="flex items-center gap-1.5">
                <text class="text-[13.5px] font-semibold text-[#F4F6FA] truncate">{{ r.name }}</text>
                <text class="px-2 py-0.5 rounded-full text-[9.5px] shrink-0" :class="r.enabled ? 'bg-white/[0.1] text-[#E5E8F0]' : 'bg-white/[0.04] text-[#7D8498]'">{{ r.enabled ? '生效中' : '已停用' }}</text>
              </view>
              <view class="text-[11px] font-mono-num text-[#CFD6E6] mt-0.5">{{ r.windowText || '未设时段' }}</view>
            </view>
            <view v-if="isAdmin" class="flex items-center gap-1.5 shrink-0">
              <view class="as-btn px-2.5 py-1 rounded-full text-[10px]" :class="r.enabled ? 'btn-silver' : 'btn-dark text-[#8E95A8]'" @click.stop="shopToggleTimeWindow(r.id, !r.enabled)">{{ r.enabled ? '停用' : '启用' }}</view>
              <view class="as-btn px-2 py-1 rounded-full btn-dark text-[10px] text-[#E5687D]" @click.stop="confirmDelete(r)">删</view>
            </view>
          </view>
          <view class="flex flex-wrap items-center gap-1.5 text-[10px] text-[#8E95A8] pt-1.5 border-t border-white/[0.05]">
            <text v-if="r.categoryIds && r.categoryIds.length" class="px-2 py-0.5 rounded bg-white/[0.05] text-[#CFD6E6]">分类({{ r.categoryIds.length }})：{{ ruleCatsSummary(r) }} · 含未来新品</text>
            <text v-if="r.productIds && r.productIds.length" class="px-2 py-0.5 rounded bg-white/[0.04]">指定商品 {{ r.productIds.length }} 款</text>
          </view>
        </view>
      </view>
    </scroll-view>

    <!-- 新增 / 编辑时段规则抽屉（统一高卡片 k63-td-tall + 顶部双页签彻底杜绝嵌套纵向滚动） -->
    <view v-if="sheetOpen" class="absolute inset-0 z-30 flex flex-col justify-end" data-qa="tw-edit-modal">
      <view class="absolute inset-0 bg-black/80" @click="sheetOpen = false"></view>
      <view class="relative z-10 w-full sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-4 k63-td-tall flex flex-col overflow-hidden k64-safe-b">
        <view class="flex items-center justify-between pb-2.5 shrink-0">
          <view>
            <view class="text-sm font-semibold text-[#F4F6FA]">{{ editId ? '编辑时段品规则' : '新增时段品规则' }}</view>
            <view class="text-[10px] text-[#8E95A8] mt-0.5">已选 {{ draftCatIds.length }} 个分类 · {{ draftProdIds.length }} 款商品</view>
          </view>
          <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center" @click="sheetOpen = false">✕</view>
        </view>

        <!-- 顶部切换：时段与分类 / 批量选商品 -->
        <view class="grid grid-cols-2 gap-2 pb-2.5 shrink-0">
          <view class="as-btn py-2 rounded-xl text-xs text-center" :class="isTabRule ? 'btn-silver font-semibold' : 'btn-dark text-[#9DA4B8]'" data-qa="tw-tab-rule" @click="sheetTab = 0">时段与分类 ({{ draftCatIds.length }})</view>
          <view class="as-btn py-2 rounded-xl text-xs text-center" :class="!isTabRule ? 'btn-silver font-semibold' : 'btn-dark text-[#9DA4B8]'" data-qa="tw-tab-prods" @click="sheetTab = 1">批量选商品 ({{ draftProdIds.length }})</view>
        </view>

        <!-- Tab 0：时段名称 + 选择可售时间段 + 绑定分类 -->
        <scroll-view v-if="isTabRule" scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="height:0;min-height:0;">
          <view class="space-y-3 pb-4">
            <view class="space-y-1">
              <view class="text-[10.5px] text-[#8E95A8]">时段名称（必填）</view>
              <input :value="draftName" :maxlength="64" placeholder="如：早场特调 / 晚市生啤 / 午夜小吃" placeholder-style="color:#6A6E80" class="w-full px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.1] text-xs text-[#F3F4F8]" data-qa="tw-name-inp" @input="draftName = val($event)" />
            </view>

            <view class="space-y-2">
              <view class="flex items-center justify-between">
                <text class="text-[10.5px] text-[#8E95A8]">可售时间段（点击选择，支持跨午夜）</text>
                <view class="as-btn px-2.5 py-0.5 rounded-full btn-dark text-[10px] text-[#CFD6E6]" @click="addWindowRow()">+ 加时段</view>
              </view>
              <view class="flex items-center gap-1.5 flex-wrap">
                <view class="as-btn px-2.5 py-1 rounded-full btn-dark text-[10px] text-[#CFD6E6]" @click="applyPreset('早场时段', '18:00', '22:00')">早场 18:00–22:00</view>
                <view class="as-btn px-2.5 py-1 rounded-full btn-dark text-[10px] text-[#CFD6E6]" @click="applyPreset('晚市时段', '20:00', '02:00')">晚市 20:00–02:00</view>
                <view class="as-btn px-2.5 py-1 rounded-full btn-dark text-[10px] text-[#CFD6E6]" @click="applyPreset('午夜时段', '22:00', '04:00')">午夜 22:00–04:00</view>
              </view>
              <view v-for="(w, wi) in draftWindows" :key="'w-' + wi" class="flex items-center gap-2">
                <picker mode="time" :value="w.start" class="flex-1" @change="onPickTime(wi, 'start', $event)">
                  <view class="px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.1] flex items-center justify-between">
                    <text class="font-mono-num text-xs text-[#F4F6FA]">{{ w.start }}</text>
                    <text class="text-[10px] text-[#8E95A8]">▾</text>
                  </view>
                </picker>
                <text class="text-xs text-[#7D8498]">至</text>
                <picker mode="time" :value="w.end" class="flex-1" @change="onPickTime(wi, 'end', $event)">
                  <view class="px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.1] flex items-center justify-between">
                    <text class="font-mono-num text-xs text-[#F4F6FA]">{{ w.end }}</text>
                    <text class="text-[10px] text-[#8E95A8]">▾</text>
                  </view>
                </picker>
                <view v-if="draftWindows.length > 1" class="as-btn px-2 py-1 text-[11px] text-[#E5687D]" @click="removeWindowRow(wi)">删</view>
              </view>
            </view>

            <view class="space-y-1.5 pt-2 border-t border-white/[0.06]">
              <view class="text-[10.5px] text-[#CFD6E6] font-medium">按分类绑定（可选 · 以后新增该分类的商品自动按此时段可售）</view>
              <view class="flex flex-wrap gap-1.5">
                <view
                  v-for="c in cats"
                  :key="'cat-' + c.id"
                  class="as-btn px-3 py-1.5 rounded-full text-xs"
                  :class="draftCatIds.includes(Number(c.id)) ? 'btn-silver font-semibold' : 'btn-dark text-[#9DA4B8]'"
                  :data-qa="'tw-cat-' + c.id"
                  @click="toggleCat(Number(c.id))"
                >{{ draftCatIds.includes(Number(c.id)) ? '✓ ' : '' }}{{ c.name }}</view>
              </view>
              <view v-if="!cats.length" class="text-[11px] text-[#6A6E80]">暂无商品分类</view>
            </view>
          </view>
        </scroll-view>

        <!-- Tab 1：左分类竖列 + 右商品多选（零嵌套滚动） -->
        <view v-else class="flex-1 flex flex-col overflow-hidden" style="min-height:0;">
          <view class="flex items-center gap-2 pb-2 shrink-0">
            <input :value="pickKw" placeholder="搜索商品名称..." placeholder-style="color:#6A6E80" class="flex-1 px-3 py-1.5 rounded-xl bg-[#08080C] border border-white/[0.1] text-xs text-[#F3F4F8]" @input="pickKw = val($event)" />
            <view class="as-btn px-3 py-1.5 rounded-xl text-[11px] shrink-0" :class="allRightPicked ? 'btn-silver font-semibold' : 'btn-dark text-[#CFD6E6]'" @click="togglePickAllRight()">{{ allRightPicked ? '取消本类' : '全选本类' }}</view>
          </view>
          <view class="flex-1 flex overflow-hidden rounded-2xl bg-[#08080C] border border-white/[0.08]" style="min-height:0;">
            <!-- 左分类竖列 -->
            <scroll-view scroll-y enhanced :show-scrollbar="false" class="shrink-0 no-scrollbar border-r border-white/[0.07]" style="width:94px;height:100%;">
              <view class="p-1.5 space-y-1">
                <view
                  class="px-2 py-2 rounded-xl text-[11px] truncate"
                  :class="pickCatId === 0 ? 'btn-silver font-semibold' : 'text-[#9DA4B8]'"
                  @click="pickCatId = 0"
                >全部 ({{ catPickedProdCount(0) }})</view>
                <view
                  v-for="c in cats"
                  :key="'lc-' + c.id"
                  class="px-2 py-2 rounded-xl text-[11px] truncate"
                  :class="pickCatId === Number(c.id) ? 'btn-silver font-semibold' : 'text-[#9DA4B8]'"
                  @click="pickCatId = Number(c.id)"
                >{{ c.name }}{{ catPickedProdCount(Number(c.id)) > 0 ? ('·' + catPickedProdCount(Number(c.id))) : '' }}</view>
              </view>
            </scroll-view>
            <!-- 右商品列表 -->
            <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 no-scrollbar" style="height:100%;">
              <view class="p-2 space-y-1.5">
                <view v-if="!rightProducts.length" class="py-8 text-center text-[11px] text-[#6A6E80]">该分类下暂无商品</view>
                <view
                  v-for="p in rightProducts"
                  :key="'rp-' + p.id"
                  class="px-2.5 py-2 rounded-xl border border-white/[0.07] flex items-center justify-between gap-2"
                  :style="draftProdIds.includes(Number(p.id)) ? 'background:rgba(207,214,230,0.1);border-color:rgba(207,214,230,0.35);' : ''"
                  :data-qa="'tw-prod-' + p.id"
                  @click="toggleProd(Number(p.id))"
                >
                  <view class="min-w-0 flex-1">
                    <view class="text-xs text-[#F4F6FA] truncate">{{ p.name }}</view>
                    <view class="text-[10px] font-mono-num text-[#8E95A8]">{{ fmt(p.price) }}{{ draftCatIds.includes(Number(p.catId || 0)) ? ' · 已随分类生效' : '' }}</view>
                  </view>
                  <text class="text-sm font-mono-num shrink-0" :class="draftProdIds.includes(Number(p.id)) ? 'text-[#F4F6FA]' : 'text-[#6A6E80]'">{{ draftProdIds.includes(Number(p.id)) ? '☑' : '☐' }}</text>
                </view>
              </view>
            </scroll-view>
          </view>
        </view>

        <view class="grid grid-cols-2 gap-2 pt-3 border-t border-white/[0.06] shrink-0">
          <view class="as-btn py-2.5 rounded-full btn-dark text-xs text-center text-[#CFD6E6]" @click="sheetOpen = false">取消</view>
          <view class="as-btn py-2.5 rounded-full btn-vapor text-xs text-center font-medium" data-qa="tw-save-btn" @click="commitSave()">保存时段规则</view>
        </view>
      </view>
    </view>
  </view>
</template>
