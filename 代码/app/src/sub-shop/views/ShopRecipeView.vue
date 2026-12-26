<script setup lang="ts">
// 1.0.5 Batch 3 做法管理主屏（1A 老板拍板：做法加价留做法表与快照，不污染商品库）：
// - 做法组（名称 / 是否必选 / 支持多选）+ 组内做法（名称 / 加价分 / 默认选中 / 删）
// - 左下角「按分组关联商品」+ 右下角「确定」，另提供加价做法销量统计抽屉
defineOptions({ options: { virtualHost: true } })
import { computed, ref } from 'vue'
import * as Api from '@/api/bar'
import { state, fmt, showToast } from '../../v62/core'
import { closeShopScreen } from '../../v62/shopBridge'
import {
  live,
  whoNow,
  shopCanSeeSales,
  shopSaveRecipeGroup,
  shopDeleteRecipeGroup,
  shopBindRecipeGroupProducts,
} from '../shopLive'

const s = state as any
const shop = computed(() => (s.shop && s.shop.who === whoNow() ? s.shop : { cats: [], products: [], recipes: [], recipesReady: false }))
const groups = computed<any[]>(() => shop.value.recipes || [])
const cats = computed<any[]>(() => shop.value.cats || [])
// 保留已下架商品（列表行尾标「已下架」），确保已关联的下架品可见且可解绑，与卡片“已关联 N 款”恒等
const allProducts = computed<any[]>(() => (shop.value.products || []).filter((p: any) => !!p))
const canSeeSales = computed(() => shopCanSeeSales())

function yuanStr(fen: number) {
  const n = Number(fen || 0)
  if (!n) return ''
  const v = n / 100
  return Number.isInteger(v) ? String(v) : v.toFixed(2).replace(/0+$/, '').replace(/\.$/, '')
}

// ==================== 新增 / 编辑做法组抽屉 ====================
interface OptDraft {
  uid: string
  id?: number
  name: string
  extraYuan: string
  isDefault: boolean
}
const editOpen = ref(false)
const editId = ref<number | undefined>(undefined)
const editName = ref('')
const editRequired = ref(false)
const editMulti = ref(false)
const editOpts = ref<OptDraft[]>([])
const editPickedProductIds = ref<number[]>([])

function openCreateGroup() {
  editId.value = undefined
  editName.value = ''
  editRequired.value = false
  editMulti.value = false
  editOpts.value = [
    { uid: 'o1-' + Date.now(), name: '', extraYuan: '', isDefault: false },
  ]
  editPickedProductIds.value = []
  editOpen.value = true
}

function openEditGroup(g: any) {
  editId.value = Number(g.id)
  editName.value = g.name || ''
  editRequired.value = !!g.required
  editMulti.value = !!g.multiSelect
  editOpts.value = (g.options || []).map((o: any, idx: number) => ({
    uid: 'oe-' + (o.id || idx) + '-' + Date.now(),
    id: o.id ? Number(o.id) : undefined,
    name: o.name || '',
    extraYuan: o.extraPrice ? yuanStr(o.extraPrice) : '',
    isDefault: !!o.isDefault,
  }))
  if (!editOpts.value.length) {
    editOpts.value = [{ uid: 'oe-0-' + Date.now(), name: '', extraYuan: '', isDefault: false }]
  }
  editPickedProductIds.value = Array.isArray(g.productIds) ? g.productIds.map((x: any) => Number(x)) : []
  editOpen.value = true
}

function addOptRow() {
  if (editOpts.value.length >= 30) return showToast('每组最多添加 30 个做法', true)
  editOpts.value.push({ uid: 'o-' + Date.now() + '-' + editOpts.value.length, name: '', extraYuan: '', isDefault: false })
}
function removeOptRow(idx: number) {
  if (editOpts.value.length <= 1) return showToast('至少保留 1 个做法', true)
  editOpts.value.splice(idx, 1)
}
function toggleOptDefault(idx: number) {
  const cur = editOpts.value[idx]
  if (!cur) return
  const next = !cur.isDefault
  if (!editMulti.value && next) {
    editOpts.value.forEach((o, i) => { o.isDefault = i === idx })
  } else {
    cur.isDefault = next
  }
}
function toggleMultiSelect() {
  editMulti.value = !editMulti.value
  // 切回单选时仅保留第一个默认项
  if (!editMulti.value) {
    let seen = false
    editOpts.value.forEach((o) => {
      if (o.isDefault) {
        if (seen) o.isDefault = false
        else seen = true
      }
    })
  }
}

async function submitEditGroup() {
  const nm = editName.value.trim()
  if (!nm) return showToast('请填写做法组名称', true)
  const opts: { id?: number; name: string; extraPrice: number; isDefault: boolean; sort: number }[] = []
  const seenNames = new Set<string>()
  for (let i = 0; i < editOpts.value.length; i++) {
    const o = editOpts.value[i]
    const onm = o.name.trim()
    if (!onm) return showToast(`请填写第 ${i + 1} 个做法名称`, true)
    if (seenNames.has(onm)) return showToast(`做法名称重复：${onm}`, true)
    seenNames.add(onm)
    const rawExtra = o.extraYuan.trim()
    let extraFen = 0
    if (rawExtra !== '') {
      if (!/^\d+(\.\d{1,2})?$/.test(rawExtra)) return showToast(`「${onm}」加价最多保留 2 位小数`, true)
      const v = Number(rawExtra)
      if (!Number.isFinite(v) || v < 0 || v > 10000) return showToast(`「${onm}」加价请填 0–10000 元`, true)
      extraFen = Math.round(v * 100)
    }
    opts.push({ id: o.id, name: onm, extraPrice: extraFen, isDefault: !!o.isDefault, sort: i })
  }
  const ok = await shopSaveRecipeGroup({
    id: editId.value,
    name: nm,
    required: editRequired.value,
    multiSelect: editMulti.value,
    options: opts,
    productIds: [...editPickedProductIds.value],
  })
  if (ok) editOpen.value = false
}

function confirmDeleteGroup(g: any) {
  uni.showModal({
    title: '删除做法组',
    content: `确定删除「${g.name}」吗？历史订单中的已点做法快照不会受影响。`,
    confirmText: '确认删除',
    success: async (res) => {
      if (!res.confirm) return
      await shopDeleteRecipeGroup(Number(g.id), g.name)
    },
  })
}

// ==================== 按分组批量关联商品抽屉 ====================
const bindOpen = ref(false)
// directGroupId 有值表示从列表直接关联并立存；为 0 表示从编辑抽屉左下角进入，点确定回写 editPickedProductIds
const bindDirectGroupId = ref(0)
const bindGroupTitle = ref('')
const bindCatId = ref(0)
const bindKw = ref('')
const bindPickedIds = ref<number[]>([])

const bindVisibleProducts = computed<any[]>(() => {
  const q = bindKw.value.trim().toLowerCase()
  return allProducts.value.filter((p: any) => {
    if (bindCatId.value && Number(p.catId) !== bindCatId.value) return false
    if (q && !(p.name || '').toLowerCase().includes(q)) return false
    return true
  })
})

function openBindFromList(g: any) {
  bindDirectGroupId.value = Number(g.id)
  bindGroupTitle.value = g.name || ''
  bindCatId.value = 0
  bindKw.value = ''
  bindPickedIds.value = Array.isArray(g.productIds) ? g.productIds.map((x: any) => Number(x)) : []
  bindOpen.value = true
}

function openBindFromEdit() {
  bindDirectGroupId.value = 0
  bindGroupTitle.value = editName.value.trim() || '新建做法组'
  bindCatId.value = 0
  bindKw.value = ''
  bindPickedIds.value = [...editPickedProductIds.value]
  bindOpen.value = true
}

function toggleBindProd(pid: number) {
  const idx = bindPickedIds.value.indexOf(pid)
  if (idx >= 0) bindPickedIds.value.splice(idx, 1)
  else bindPickedIds.value.push(pid)
}

const bindAllVisibleSelected = computed<boolean>(() => {
  const ids = bindVisibleProducts.value.map((p: any) => Number(p.id))
  return ids.length > 0 && ids.every((id) => bindPickedIds.value.includes(id))
})
const bindVisibleSelectedCount = computed<number>(() =>
  bindVisibleProducts.value.filter((p: any) => bindPickedIds.value.includes(Number(p.id))).length,
)
const editPickedProducts = computed<any[]>(() => {
  const set = new Set(editPickedProductIds.value)
  return allProducts.value.filter((p: any) => set.has(Number(p.id)))
})

function pickAllBindCat() {
  const ids = bindVisibleProducts.value.map((p: any) => Number(p.id))
  const allIn = ids.length > 0 && ids.every((id) => bindPickedIds.value.includes(id))
  if (allIn) bindPickedIds.value = bindPickedIds.value.filter((id) => !ids.includes(id))
  else bindPickedIds.value = Array.from(new Set([...bindPickedIds.value, ...ids]))
}

async function confirmBindModal() {
  if (bindDirectGroupId.value > 0) {
    const ok = await shopBindRecipeGroupProducts(bindDirectGroupId.value, [...bindPickedIds.value])
    if (ok) bindOpen.value = false
  } else {
    editPickedProductIds.value = [...bindPickedIds.value]
    bindOpen.value = false
  }
}

// ==================== 做法加价销量统计抽屉（1A：按快照聚合，不污染商品库） ====================
const statsOpen = ref(false)
const statsLoading = ref(false)
const statsRange = ref(0) // 0=今日 1=近7天
const statsRows = ref<Api.RecipeSalesStatVO[]>([])

function dayOffsetStr(daysAgo: number) {
  const d = new Date(Date.now() - daysAgo * 86400000 - 6 * 3600000)
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
}

let statsReqSeq = 0

async function loadStats(rangeIdx: number) {
  statsRange.value = rangeIdx
  statsLoading.value = true
  const seq = ++statsReqSeq
  const who = whoNow()
  try {
    // 1.0.10 今日-6：今日与近 7 天统一由后端按当前开班营业日锚定（避免跨日未交班漏统计）
    const rows = rangeIdx === 0
      ? await Api.getRecipeSalesStats(undefined, undefined, true, 1)
      : await Api.getRecipeSalesStats(undefined, undefined, true, 7)
    if (seq !== statsReqSeq || who !== whoNow()) return
    statsRows.value = rows || []
  } catch (e: any) {
    if (seq !== statsReqSeq || who !== whoNow()) return
    showToast((e && e.msg) || '统计加载失败', true)
  } finally {
    if (seq === statsReqSeq && who === whoNow()) {
      statsLoading.value = false
    }
  }
}

function openStatsModal() {
  statsOpen.value = true
  loadStats(0)
}
</script>

<template>
  <view v-if="live.on" class="flex-1 flex flex-col overflow-hidden fade-in" data-qa="shop-recipe-view">
    <!-- 顶栏 -->
    <view class="k63-sub-head" style="padding-right:var(--cap-right, 112px);">
      <view class="flex items-center justify-between gap-2 w-full">
        <view class="flex items-center gap-2 min-w-0 flex-1">
          <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs shrink-0 text-center" data-qa="recipe-back" @click="closeShopScreen()">‹</view>
          <view class="min-w-0">
            <view class="text-sm font-semibold text-[#F4F6FA] truncate">做法管理</view>
            <view class="text-[10px] text-[#8E95A8]">共 {{ groups.length }} 个做法组 · 加价按快照统计</view>
          </view>
        </view>
        <view class="flex items-center gap-1.5 shrink-0">
          <view v-if="canSeeSales" class="as-btn rc-top-btn" data-qa="recipe-stats-btn" @click="openStatsModal()">加价统计</view>
          <view class="as-btn rc-top-btn rc-top-btn-on" data-qa="recipe-add-btn" @click="openCreateGroup()">+ 做法组</view>
        </view>
      </view>
    </view>

    <!-- 做法组列表 -->
    <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar">
      <view class="px-[18px] space-y-2.5" style="padding-bottom:84px;">
        <view
          v-for="g in groups"
          :key="g.id"
          class="k63-sm-card"
          :data-qa="'recipe-group-' + g.id"
        >
          <view class="flex items-start justify-between gap-2">
            <view class="min-w-0 flex-1">
              <view class="flex items-center gap-1.5 flex-wrap">
                <text class="text-[14px] font-medium text-[#F4F6FA]">{{ g.name }}</text>
                <text v-if="g.required" class="k63-sm-perm k63-sm-perm-red">必选</text>
                <text v-if="g.multiSelect" class="k63-sm-perm k63-sm-perm-amber">多选</text>
                <text v-else class="k63-sm-perm">单选</text>
                <text class="text-[10.5px] rc-dim">已关联 {{ (g.productIds && g.productIds.length) || 0 }} 款商品</text>
              </view>
            </view>
            <view class="flex items-center gap-1.5 shrink-0">
              <view class="as-btn rc-mini-btn" @click="openBindFromList(g)">关联商品</view>
              <view class="as-btn rc-mini-btn" @click="openEditGroup(g)">编辑</view>
              <view class="as-btn rc-mini-btn rc-mini-del" @click="confirmDeleteGroup(g)">删</view>
            </view>
          </view>

          <view class="flex items-center gap-1.5 flex-wrap mt-2.5">
            <view
              v-for="o in (g.options || [])"
              :key="o.id"
              class="rc-opt-chip"
              :class="o.isDefault ? 'rc-opt-chip-def' : ''"
            >
              <text>{{ o.name }}</text>
              <text v-if="o.extraPrice > 0" class="font-mono-num rc-extra-txt"> +{{ fmt(o.extraPrice / 100) }}</text>
              <text v-if="o.isDefault" class="rc-def-dot"> · 默认</text>
            </view>
          </view>
        </view>

        <view v-if="!groups.length" class="py-12 text-center space-y-2">
          <view class="text-xs rc-dim">{{ shop.recipesReady ? '还没有配置做法组' : '正在加载做法…' }}</view>
          <view v-if="shop.recipesReady" class="text-[11px] rc-dim">可建「冰度 / 甜度 / 加料升级」并按组批量关联酒水</view>
        </view>
      </view>
    </scroll-view>

    <!-- 新增 / 编辑做法组抽屉（1.0.9 #8/#9 + 附则定高 84vh，下方常驻关联商品与按钮，右下角仅保留保存） -->
    <view v-if="editOpen" class="rc-mask">
      <view class="rc-backdrop" @touchmove.stop.prevent @click="editOpen = false"></view>
      <view class="rc-sheet rc-sheet-tall k64-safe-b">
        <view class="flex items-center justify-between mb-3 shrink-0">
          <view class="text-sm font-semibold text-[#F4F6FA]">{{ editId ? '编辑做法组' : '新增做法组' }}</view>
          <view class="as-btn-c w-7 h-7 rounded-full btn-dark text-xs text-center" @click="editOpen = false">✕</view>
        </view>

        <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 no-scrollbar" style="height:0;min-height:0;">
          <view class="space-y-3" style="padding-bottom:12px;">
            <view>
              <view class="text-[11px] text-[#8E95A8] mb-1">组名称（必填）</view>
              <view class="rc-input-box">
                <input v-model="editName" maxlength="32" class="w-full text-xs text-[#F4F6FA]" placeholder="例如：冰度、甜度、加料升级" placeholder-style="color:#6E7488" />
              </view>
            </view>

            <view class="flex items-center gap-2">
              <view
                class="as-btn flex-1 py-2 px-3 rounded-xl flex items-center justify-between text-xs"
                :class="editRequired ? 'rc-sw-on' : 'rc-sw-off'"
                @click="editRequired = !editRequired"
              >
                <text>是否必选</text>
                <text class="font-semibold">{{ editRequired ? '必选' : '选填' }}</text>
              </view>
              <view
                class="as-btn flex-1 py-2 px-3 rounded-xl flex items-center justify-between text-xs"
                :class="editMulti ? 'rc-sw-on' : 'rc-sw-off'"
                @click="toggleMultiSelect()"
              >
                <text>是否多选</text>
                <text class="font-semibold">{{ editMulti ? '多选' : '单选' }}</text>
              </view>
            </view>

            <view class="space-y-2">
              <view class="flex items-center justify-between">
                <text class="text-[11px] text-[#8E95A8]">组内做法（设默认后点单 1 秒免弹窗加单）</text>
                <view class="as-btn rc-mini-btn" @click="addOptRow()">+ 添加做法</view>
              </view>

              <view v-for="(o, idx) in editOpts" :key="o.uid" class="rc-opt-row">
                <view class="flex-1 rc-input-box">
                  <input v-model="o.name" maxlength="32" class="w-full text-xs text-[#F4F6FA]" placeholder="做法名（如少冰/+Shot）" placeholder-style="color:#6E7488" />
                </view>
                <view class="rc-price-box">
                  <input v-model="o.extraYuan" type="digit" class="w-full text-xs font-mono-num text-[#F4F6FA] text-right" placeholder="加价¥" placeholder-style="color:#6E7488" />
                </view>
                <view
                  class="as-btn rc-def-btn"
                  :class="o.isDefault ? 'rc-def-btn-on' : ''"
                  @click="toggleOptDefault(idx)"
                >默认</view>
                <view class="as-btn rc-del-btn" @click="removeOptRow(idx)">✕</view>
              </view>
            </view>

            <!-- 1.0.9 #8：下方常驻展示已关联商品 + 关联商品按钮 -->
            <view class="pt-2 space-y-2" style="border-top:1px solid rgba(255,255,255,0.07);">
              <view class="flex items-center justify-between">
                <text class="text-[11px] text-[#8E95A8]">关联商品（已选 {{ editPickedProductIds.length }} 款）</text>
                <view class="as-btn rc-mini-btn" data-qa="recipe-bind-btn" @click="openBindFromEdit()">
                  + 关联商品
                </view>
              </view>
              <view v-if="editPickedProducts.length" class="flex flex-wrap gap-1.5">
                <view
                  v-for="p in editPickedProducts.slice(0, 12)"
                  :key="p.id"
                  class="rc-opt-chip"
                >{{ p.name }}</view>
                <view v-if="editPickedProducts.length > 12" class="rc-opt-chip rc-dim">等 {{ editPickedProducts.length }} 款</view>
              </view>
              <view v-else class="text-[11px] rc-dim py-1">暂未关联商品，点击右侧「+ 关联商品」勾选</view>
            </view>
          </view>
        </scroll-view>

        <!-- 1.0.9 #8：右下角仅保留保存按钮 -->
        <view class="flex items-center justify-end pt-3 shrink-0" style="border-top:1px solid rgba(255,255,255,0.08);">
          <view class="as-btn py-2.5 rounded-full btn-vapor text-xs font-semibold text-center" style="padding-left:32px;padding-right:32px;" data-qa="recipe-save-btn" @click="submitEditGroup()">
            保存
          </view>
        </view>
      </view>
    </view>

    <!-- 按分组关联商品抽屉（1.0.10 今日-4：分类放左边竖列，整体上移展示更多商品，定高 84vh） -->
    <view v-if="bindOpen" class="rc-mask" style="z-index:55;">
      <view class="rc-backdrop" @touchmove.stop.prevent @click="bindOpen = false"></view>
      <view class="rc-sheet rc-sheet-tall k64-safe-b">
        <view class="flex items-center justify-between mb-2 shrink-0">
          <view class="text-sm font-semibold text-[#F4F6FA] truncate">关联商品 · {{ bindGroupTitle }}</view>
          <view class="as-btn-c w-7 h-7 rounded-full btn-dark text-xs text-center shrink-0" @click="bindOpen = false">✕</view>
        </view>

        <view class="mb-2 shrink-0">
          <view class="rc-input-box" style="padding:6px 10px;">
            <input v-model="bindKw" class="w-full text-xs text-[#F4F6FA]" placeholder="搜索商品名" placeholder-style="color:#6E7488" />
          </view>
        </view>

        <view class="flex-1 flex overflow-hidden gap-2" style="height:0;min-height:0;">
          <!-- 左列竖排分类 -->
          <scroll-view scroll-y enhanced :show-scrollbar="false" class="no-scrollbar shrink-0" style="width:76px;height:100%;border-right:1px solid rgba(255,255,255,0.07);padding-right:4px;">
            <view class="space-y-1 pb-4">
              <view
                class="px-2 py-2 rounded-lg text-[11px] truncate text-center"
                :class="bindCatId === 0 ? 'btn-silver font-semibold' : 'text-[#9DA4B8]'"
                @click="bindCatId = 0"
              >全部</view>
              <view
                v-for="c in cats"
                :key="c.id"
                class="px-2 py-2 rounded-lg text-[11px] truncate text-center"
                :class="bindCatId === c.id ? 'btn-silver font-semibold' : 'text-[#9DA4B8]'"
                @click="bindCatId = c.id"
              >{{ c.name }}</view>
            </view>
          </scroll-view>

          <!-- 右列：全选当前分类 + 商品清单 -->
          <view class="flex-1 flex flex-col overflow-hidden" style="min-width:0;">
            <view
              v-if="bindVisibleProducts.length"
              class="rc-prod-row mb-1.5 shrink-0"
              style="padding:7px 10px;background:rgba(207,214,230,0.06);border-color:rgba(207,214,230,0.16);"
              data-qa="recipe-bind-select-all"
              @click="pickAllBindCat()"
            >
              <view class="rc-chk" :class="bindAllVisibleSelected ? 'rc-chk-on' : ''">
                {{ bindAllVisibleSelected ? '✓' : '' }}
              </view>
              <text class="text-xs font-medium text-[#F4F6FA] flex-1">全选本类</text>
              <text class="text-[11px] rc-dim font-mono-num">{{ bindVisibleSelectedCount }}/{{ bindVisibleProducts.length }}</text>
            </view>

            <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 no-scrollbar" style="height:0;min-height:0;">
              <view class="space-y-1.5" style="padding-bottom:10px;">
                <view
                  v-for="p in bindVisibleProducts"
                  :key="p.id"
                  class="rc-prod-row"
                  style="padding:8px 10px;"
                  @click="toggleBindProd(Number(p.id))"
                >
                  <view class="rc-chk" :class="bindPickedIds.includes(Number(p.id)) ? 'rc-chk-on' : ''">
                    {{ bindPickedIds.includes(Number(p.id)) ? '✓' : '' }}
                  </view>
                  <text class="text-xs text-[#F4F6FA] flex-1 truncate">{{ p.name }}</text>
                  <text v-if="p.off" class="text-[10px] rc-dim shrink-0">已下架</text>
                  <text class="text-[11px] rc-dim font-mono-num">{{ fmt(p.price) }}</text>
                </view>
              </view>
            </scroll-view>
          </view>
        </view>

        <view class="flex items-center gap-2 pt-2.5 shrink-0" style="border-top:1px solid rgba(255,255,255,0.08);">
          <view class="text-xs text-[#CFD6E6] flex-1">已选 <text class="font-mono-num font-semibold text-white">{{ bindPickedIds.length }}</text> 款</view>
          <view class="as-btn px-5 py-2 rounded-full btn-silver text-xs font-semibold" @click="confirmBindModal()">保存关联</view>
        </view>
      </view>
    </view>

    <!-- 加价做法销量统计抽屉（1.0.10 今日-6：统一固定高度 rc-sheet-tall 84vh） -->
    <view v-if="statsOpen" class="rc-mask">
      <view class="rc-backdrop" @touchmove.stop.prevent @click="statsOpen = false"></view>
      <view class="rc-sheet rc-sheet-tall k64-safe-b">
        <view class="flex items-center justify-between mb-3 shrink-0">
          <view class="text-sm font-semibold text-[#F4F6FA]">加价做法销量统计</view>
          <view class="as-btn-c w-7 h-7 rounded-full btn-dark text-xs text-center" @click="statsOpen = false">✕</view>
        </view>
        <view class="flex items-center gap-2 mb-3 shrink-0">
          <view class="as-btn px-3 py-1.5 rounded-full text-xs" :class="statsRange === 0 ? 'btn-silver font-semibold' : 'btn-dark'" @click="loadStats(0)">今日</view>
          <view class="as-btn px-3 py-1.5 rounded-full text-xs" :class="statsRange === 1 ? 'btn-silver font-semibold' : 'btn-dark'" @click="loadStats(1)">近 7 天</view>
        </view>
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 no-scrollbar" style="height:0;min-height:0;">
          <view v-if="statsLoading" class="py-8 text-center text-xs rc-dim">正在统计…</view>
          <view v-else-if="!statsRows.length" class="py-8 text-center text-xs rc-dim">所选时段暂无加价做法销量</view>
          <view v-else class="space-y-2 pb-4">
            <view v-for="row in statsRows" :key="row.optionId" class="rc-prod-row">
              <view class="flex-1 min-w-0">
                <view class="text-xs text-[#F4F6FA] truncate">{{ row.optionName }}</view>
                <view class="text-[10px] rc-dim">{{ row.groupName }}</view>
              </view>
              <view class="text-right font-mono-num">
                <view class="text-xs text-[#F4F6FA]">{{ row.salesQty }} 份</view>
                <view class="text-[10.5px] rc-extra-txt">{{ fmt(row.salesAmount / 100) }}</view>
              </view>
            </view>
          </view>
        </scroll-view>
      </view>
    </view>
  </view>
</template>

<style scoped>
.rc-top-btn {
  padding: 6px 11px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 500;
  color: #CFD6E6;
  background: rgba(255, 255, 255, 0.05);
  border: 1px solid rgba(255, 255, 255, 0.12);
}
.rc-top-btn-on {
  color: #09090D;
  background: #CFD6E6;
  border-color: #CFD6E6;
}
.rc-mini-btn {
  padding: 4px 9px;
  border-radius: 999px;
  font-size: 10.5px;
  color: #CFD6E6;
  background: rgba(255, 255, 255, 0.05);
  border: 1px solid rgba(255, 255, 255, 0.11);
}
.rc-mini-del {
  color: #E06478;
  border-color: rgba(196, 37, 61, 0.35);
}
.rc-dim {
  color: #7D8498;
}
.rc-extra-txt {
  color: #CFD6E6;
}
.rc-opt-chip {
  padding: 4px 9px;
  border-radius: 8px;
  font-size: 11px;
  color: #C8CEDE;
  background: rgba(255, 255, 255, 0.04);
  border: 1px solid rgba(255, 255, 255, 0.08);
}
.rc-opt-chip-def {
  color: #F4F6FA;
  border-color: rgba(207, 214, 230, 0.34);
  background: rgba(207, 214, 230, 0.1);
}
.rc-def-dot {
  font-size: 10px;
  color: #9DA6BC;
}
.rc-mask {
  position: absolute;
  inset: 0;
  z-index: 50;
  display: flex;
  align-items: flex-end;
}
.rc-backdrop {
  position: absolute;
  inset: 0;
  background: rgba(0, 0, 0, 0.72);
}
.rc-sheet {
  position: relative;
  z-index: 1;
  width: 100%;
  background: #101016;
  border-top-left-radius: 22px;
  border-top-right-radius: 22px;
  border-top: 1px solid rgba(255, 255, 255, 0.12);
  padding: 18px 18px 20px;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}
.rc-sheet-tall {
  height: 84vh;
}
.rc-sheet-bind {
  height: 82vh;
}
.rc-input-box {
  padding: 8px 10px;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.05);
  border: 1px solid rgba(255, 255, 255, 0.11);
}
.rc-sw-on {
  color: #09090D;
  background: #CFD6E6;
  border: 1px solid #CFD6E6;
}
.rc-sw-off {
  color: #CFD6E6;
  background: rgba(255, 255, 255, 0.04);
  border: 1px solid rgba(255, 255, 255, 0.1);
}
.rc-opt-row {
  display: flex;
  align-items: center;
  gap: 6px;
}
.rc-price-box {
  width: 70px;
  padding: 8px 8px;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.05);
  border: 1px solid rgba(255, 255, 255, 0.11);
  flex-shrink: 0;
}
.rc-def-btn {
  padding: 7px 8px;
  border-radius: 9px;
  font-size: 10.5px;
  color: #8E95A8;
  background: rgba(255, 255, 255, 0.04);
  border: 1px solid rgba(255, 255, 255, 0.1);
  flex-shrink: 0;
}
.rc-def-btn-on {
  color: #09090D;
  background: #CFD6E6;
  border-color: #CFD6E6;
  font-weight: 600;
}
.rc-del-btn {
  width: 26px;
  height: 28px;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 11px;
  color: #E06478;
  flex-shrink: 0;
}
.rc-prod-row {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 9px 11px;
  border-radius: 11px;
  background: rgba(255, 255, 255, 0.03);
  border: 1px solid rgba(255, 255, 255, 0.07);
}
.rc-chk {
  width: 17px;
  height: 17px;
  border-radius: 5px;
  border: 1px solid rgba(255, 255, 255, 0.25);
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 10px;
  color: #09090D;
  flex-shrink: 0;
}
.rc-chk-on {
  background: #CFD6E6;
  border-color: #CFD6E6;
}
</style>
