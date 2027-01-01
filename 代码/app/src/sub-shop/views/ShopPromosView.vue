<script setup lang="ts">
defineOptions({ options: { virtualHost: true } })
// 1.0.6 #10 限时折扣活动管理：活动时间区间、折扣率、扫码/收银台渠道、与会员优惠同享（默认关防亏本）、自动参与、适用范围
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { state as coreState, showToast } from '../../v62/core'
import { closeShopScreen } from '../../v62/shopBridge'
import { live, loadShopPromos, shopSavePromo, shopEnablePromo, shopDeletePromo } from '../shopLive'
import { shopIsOwner } from '../../v62/live/shopLite'

const state = coreState as any
const isOwner = computed(() => shopIsOwner())
const shop = computed<any>(() => state.shop || {})
const promos = computed<any[]>(() => shop.value.promos || [])
const cats = computed<any[]>(() => shop.value.cats || [])
const products = computed<any[]>(() => (shop.value.products || []).filter((p: any) => !p.off))

const sheetOpen = ref(false)
const editId = ref<number>(0)
const name = ref('')
const rate = ref('100')
const validStartDate = ref('')
const validEndDate = ref('')
const allowScan = ref(true)
const allowCashier = ref(true)
const stackWithMember = ref(false)
const stackWithPromo = ref(false)
const autoApplyCashier = ref(false)
const autoApplyScan = ref(false)
const scopeMode = ref<number>(0)
const categoryIds = ref<number[]>([])
const productIds = ref<number[]>([])
const catDropOpen = ref(false)
const prodSearchKw = ref('')
const promoProdCatId = ref<number>(0)
const delAsk = ref(false)

function todayYmd() {
  const d = new Date()
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
}
// 1.0.13 #14：兼容后端 LocalDate 数组 [y,m,d]、时间戳与 yyyy-MM-dd 字符串，彻底杜绝列表展示成 2026,12,25 或编辑报错
function normYmd(raw: any): string {
  if (!raw) return ''
  const p2 = (n: number) => String(n).padStart(2, '0')
  if (Array.isArray(raw) && raw.length >= 3) {
    return `${raw[0]}-${p2(Number(raw[1]))}-${p2(Number(raw[2]))}`
  }
  if (typeof raw === 'number' && Number.isFinite(raw)) {
    const d = new Date(raw)
    if (!Number.isNaN(d.getTime())) return `${d.getFullYear()}-${p2(d.getMonth() + 1)}-${p2(d.getDate())}`
  }
  const s = String(raw).trim()
  const m = s.match(/^(\d{4})[-/,](\d{1,2})[-/,](\d{1,2})/)
  if (m) return `${m[1]}-${p2(Number(m[2]))}-${p2(Number(m[3]))}`
  return s.slice(0, 10)
}
const filteredProducts = computed<any[]>(() => {
  const kw = prodSearchKw.value.trim().toLowerCase()
  return products.value.filter((p: any) => {
    if (promoProdCatId.value > 0 && Number(p.catId || 0) !== promoProdCatId.value) return false
    if (!kw) return true
    return String(p.name || '').toLowerCase().includes(kw)
  })
})
const pickedCatSummary = computed<string>(() => {
  if (!categoryIds.value.length) return '请选择适用分类（可多选）'
  const names = cats.value.filter((c: any) => categoryIds.value.includes(c.id)).map((c: any) => c.name)
  return names.length ? names.join('、') : `已选 ${categoryIds.value.length} 个分类`
})

onMounted(async () => {
  const autoCreate = !!state._promoAutoOpenCreate
  if (autoCreate) state._promoAutoOpenCreate = false
  await loadShopPromos()
  if (autoCreate && isOwner.value) {
    openCreate()
  }
})

// Helium P1-2 + Carbon P0-5：放弃创建直接退出活动折扣页时彻底清理跨屏标志，防下次正常建活动误退页面
onUnmounted(() => {
  state._promoAutoOpenCreate = false
  state._promoReturnAfterCreate = false
})

const val = (e: any) => String((e && e.detail && e.detail.value) || '')

function openCreate() {
  editId.value = 0
  name.value = ''
  rate.value = '100'
  validStartDate.value = ''
  validEndDate.value = ''
  allowScan.value = true
  allowCashier.value = true
  stackWithMember.value = false
  stackWithPromo.value = false
  autoApplyCashier.value = false
  autoApplyScan.value = false
  scopeMode.value = 0
  categoryIds.value = []
  productIds.value = []
  catDropOpen.value = false
  prodSearchKw.value = ''
  delAsk.value = false
  sheetOpen.value = true
}

function openEdit(p: any) {
  if (p.type !== 1) return showToast('满减/送酒类老规则请在后台调整', true)
  editId.value = p.id
  name.value = p.name || ''
  rate.value = String(p.rate || 100)
  validStartDate.value = normYmd(p.validStartDate)
  validEndDate.value = normYmd(p.validEndDate)
  allowScan.value = p.allowScan !== false
  allowCashier.value = p.allowCashier !== false
  stackWithMember.value = !!p.stackWithMember
  stackWithPromo.value = !!p.stackWithPromo
  autoApplyCashier.value = !!p.autoApplyCashier
  autoApplyScan.value = !!p.autoApplyScan
  const cIds = Array.isArray(p.categoryIds) ? p.categoryIds.slice() : []
  const pIds = Array.isArray(p.productIds) ? p.productIds.slice() : []
  categoryIds.value = cIds
  productIds.value = pIds
  scopeMode.value = cIds.length ? 1 : pIds.length ? 2 : 0
  catDropOpen.value = false
  prodSearchKw.value = ''
  delAsk.value = false
  sheetOpen.value = true
}

function toggleId(arr: number[], id: number) {
  const idx = arr.indexOf(id)
  if (idx >= 0) arr.splice(idx, 1)
  else arr.push(id)
}

async function save() {
  if (live.busy) return
  const r = Math.round(Number(rate.value) || 0)
  if (!name.value.trim()) return showToast('请填写活动名称', true)
  if (r < 10 || r > 100) return showToast('折扣率请填 10 到 100（100 表示不打折，88 表示 8.8 折）', true)
  if (scopeMode.value === 1 && !categoryIds.value.length) return showToast('请至少选择一个分类', true)
  if (scopeMode.value === 2 && !productIds.value.length) return showToast('请至少选择一款商品', true)
  const isCreating = !editId.value
  const ok = await shopSavePromo({
    id: editId.value || undefined,
    name: name.value.trim(),
    type: 1,
    rate: r,
    validStartDate: validStartDate.value.trim() || null,
    validEndDate: validEndDate.value.trim() || null,
    allowScan: allowScan.value,
    allowCashier: allowCashier.value,
    stackWithMember: stackWithMember.value,
    stackWithPromo: stackWithPromo.value,
    autoApplyCashier: autoApplyCashier.value,
    autoApplyScan: autoApplyScan.value,
    categoryIds: scopeMode.value === 1 ? categoryIds.value.slice() : [],
    productIds: scopeMode.value === 2 ? productIds.value.slice() : [],
  })
  if (ok) {
    sheetOpen.value = false
    if (isCreating && state._promoReturnAfterCreate) {
      state._promoReturnAfterCreate = false
      closeShopScreen()
    }
  }
}

async function doDelete() {
  if (!editId.value || live.busy) return
  if (!delAsk.value) { delAsk.value = true; return }
  const ok = await shopDeletePromo(editId.value, name.value)
  if (ok) sheetOpen.value = false
}
</script>

<template>
  <view v-if="live.on" class="flex-1 flex flex-col overflow-hidden fade-in" data-qa="shop-promos-view">
    <view class="k63-sub-head">
      <view class="flex items-center gap-2 min-w-0">
        <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs shrink-0 text-center" @click="closeShopScreen()">‹</view>
        <view class="min-w-0">
          <view class="text-sm font-semibold text-[#F4F6FA] truncate">活动折扣管理</view>
          <view class="text-[10px] text-[#8E95A8]">默认与会员优惠互斥防亏本 · 可单独勾选同享</view>
        </view>
      </view>
    </view>

    <view class="px-[18px] pb-2 shrink-0 flex items-center justify-between gap-2">
      <text class="text-[10.5px] text-[#8E95A8]">共 {{ promos.length }} 个活动</text>
      <view class="as-btn px-3.5 py-1.5 rounded-full btn-silver text-[11px] font-medium shrink-0" @click="openCreate()">+ 新建限时折扣</view>
    </view>

    <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="height:0;min-height:0;">
      <view class="px-[18px] py-3 pb-8 space-y-2.5">
        <view v-if="!promos.length" class="k63-sm-card py-10 text-center text-xs text-[#7D8498]">暂无折扣活动，点右上角新建</view>
        <view v-for="p in promos" :key="p.id" class="k63-sm-card space-y-2" @click="openEdit(p)">
          <view class="flex items-center justify-between gap-2">
            <view class="flex items-center gap-2 min-w-0">
              <text class="text-[13px] font-semibold text-[#F4F6FA] truncate">{{ p.name }}</text>
              <text class="px-2 py-0.5 rounded-full text-[10px] font-mono-num bg-white/[0.08] text-[#E5E8F0] shrink-0">{{ p.ruleText }}</text>
            </view>
            <view class="as-btn px-2.5 py-1 rounded-full text-[10px] shrink-0" :class="p.enabled ? 'btn-silver' : 'btn-dark text-[#7D8498]'" @click.stop="shopEnablePromo(p.id, !p.enabled, p.name)">{{ p.enabled ? '启用中' : '已停用' }}</view>
          </view>
          <view class="flex flex-wrap items-center gap-1.5 text-[10px] text-[#8E95A8]">
            <text v-if="p.validStartDate || p.validEndDate" class="px-2 py-0.5 rounded bg-white/[0.04] font-mono-num" data-qa="promo-date-badge">{{ normYmd(p.validStartDate) || '不限' }} ~ {{ normYmd(p.validEndDate) || '不限' }}</text>
            <text class="px-2 py-0.5 rounded bg-white/[0.04]">{{ p.scopeText || '整单适用' }}</text>
            <text class="px-2 py-0.5 rounded" :class="p.stackWithMember ? 'bg-[#C4253D]/20 text-[#E5687D]' : 'bg-white/[0.04] text-[#CFD6E6]'">{{ p.stackWithMember ? '与会员优惠同享' : '与会员互斥（取更优）' }}</text>
            <text class="px-2 py-0.5 rounded" :class="p.stackWithPromo ? 'bg-[#C4253D]/20 text-[#E5687D]' : 'bg-white/[0.04] text-[#9DA4B8]'">{{ p.stackWithPromo ? '可叠其他活动' : '活动互斥' }}</text>
            <text v-if="p.autoApplyCashier || p.autoApplyScan" class="px-2 py-0.5 rounded bg-white/[0.04] text-[#CFD6E6]">自动参与</text>
          </view>
        </view>
      </view>
    </scroll-view>

    <!-- 新建/编辑折扣活动底栏弹窗 -->
    <view v-if="sheetOpen" class="absolute inset-0 z-30 flex flex-col justify-end">
      <view class="absolute inset-0 bg-black/80" @click="sheetOpen = false"></view>
      <view class="relative z-10 w-full sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 k63-td-tall flex flex-col overflow-hidden">
        <view class="flex items-center justify-between shrink-0 pb-3">
          <view class="text-sm font-semibold text-[#F4F6FA]">{{ editId ? '编辑折扣活动' : '新建限时折扣活动' }}</view>
          <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center" @click="sheetOpen = false">✕</view>
        </view>

        <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar k63-op-body-scroll">
          <view class="space-y-3.5 pb-4">
            <view class="grid grid-cols-3 gap-2">
              <view class="col-span-2 space-y-1">
                <view class="text-[10.5px] text-[#8E95A8]">活动名称（12字内）</view>
                <input :value="name" :maxlength="12" placeholder="如：周三女士之夜" placeholder-style="color:#6A6E80" class="w-full px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.1] text-xs text-[#F3F4F8]" @input="name = val($event)" />
              </view>
              <view class="space-y-1">
                <view class="text-[10.5px] text-[#8E95A8]">折扣率（%）</view>
                <input type="number" :value="rate" placeholder="100" placeholder-style="color:#6A6E80" class="w-full px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-xs text-[#F3F4F8]" @input="rate = val($event)" />
              </view>
            </view>

            <view class="grid grid-cols-2 gap-2">
              <view class="space-y-1">
                <view class="flex items-center justify-between">
                  <text class="text-[10.5px] text-[#8E95A8]">开始日期</text>
                  <text v-if="validStartDate" class="text-[10px] text-[#8E95A8]" @click="validStartDate = ''">清空</text>
                </view>
                <picker mode="date" :value="validStartDate || todayYmd()" @change="validStartDate = val($event)">
                  <view class="w-full px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-xs flex items-center justify-between" :class="validStartDate ? 'text-[#F3F4F8]' : 'text-[#6A6E80]'" data-qa="promo-start-picker">
                    <text>{{ validStartDate || '不限（点选）' }}</text>
                    <text class="text-[10px] text-[#8E95A8]">▾</text>
                  </view>
                </picker>
              </view>
              <view class="space-y-1">
                <view class="flex items-center justify-between">
                  <text class="text-[10.5px] text-[#8E95A8]">结束日期</text>
                  <text v-if="validEndDate" class="text-[10px] text-[#8E95A8]" @click="validEndDate = ''">清空</text>
                </view>
                <picker mode="date" :value="validEndDate || validStartDate || todayYmd()" @change="validEndDate = val($event)">
                  <view class="w-full px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-xs flex items-center justify-between" :class="validEndDate ? 'text-[#F3F4F8]' : 'text-[#6A6E80]'" data-qa="promo-end-picker">
                    <text>{{ validEndDate || '不限（点选）' }}</text>
                    <text class="text-[10px] text-[#8E95A8]">▾</text>
                  </view>
                </picker>
              </view>
            </view>

            <!-- 1.0.11 #16：适用商品范围移至日期下方，指定分类平铺展示更多，指定商品采用左分类右商品布局 -->
            <view class="space-y-2">
              <view class="flex items-center justify-between">
                <text class="text-[10.5px] text-[#8E95A8]">适用商品范围</text>
                <text v-if="scopeMode === 1 && categoryIds.length" class="text-[10px] font-mono-num text-[#CFD6E6]">已选 {{ categoryIds.length }} 类</text>
                <text v-else-if="scopeMode === 2 && productIds.length" class="text-[10px] font-mono-num text-[#CFD6E6]">已选 {{ productIds.length }} 款</text>
              </view>
              <view class="grid grid-cols-3 gap-1.5">
                <view class="as-btn py-2 rounded-xl text-[11px] text-center" :class="scopeMode === 0 ? 'btn-silver' : 'btn-dark text-[#9DA4B8]'" @click="scopeMode = 0">全店整单</view>
                <view class="as-btn py-2 rounded-xl text-[11px] text-center" :class="scopeMode === 1 ? 'btn-silver' : 'btn-dark text-[#9DA4B8]'" @click="scopeMode = 1">指定分类</view>
                <view class="as-btn py-2 rounded-xl text-[11px] text-center" :class="scopeMode === 2 ? 'btn-silver' : 'btn-dark text-[#9DA4B8]'" @click="scopeMode = 2">指定商品</view>
              </view>
              <view v-if="scopeMode === 1" class="p-2.5 rounded-xl bg-[#08080C] border border-white/[0.08]">
                <view class="grid grid-cols-3 gap-1.5">
                  <view v-for="c in cats" :key="c.id" class="px-2 py-2 rounded-lg flex items-center gap-1.5 text-xs" :class="categoryIds.includes(c.id) ? 'btn-silver font-medium' : 'btn-dark text-[#9DA4B8]'" @click="toggleId(categoryIds, c.id)">
                    <text class="text-[10px] shrink-0">{{ categoryIds.includes(c.id) ? '✓' : '' }}</text>
                    <text class="truncate">{{ c.name }}</text>
                  </view>
                </view>
              </view>
              <view v-if="scopeMode === 2" class="p-2.5 rounded-xl bg-[#08080C] border border-white/[0.08] space-y-2">
                <input :value="prodSearchKw" placeholder="搜索商品名称..." placeholder-style="color:#6A6E80" class="w-full px-3 py-1.5 rounded-lg bg-[#101016] border border-white/[0.1] text-xs text-[#F3F4F8]" data-qa="promo-prod-search" @input="prodSearchKw = val($event)" />
                <view class="flex gap-2 items-start">
                  <view class="shrink-0 space-y-1" style="width:70px;padding-right:6px;border-right:1px solid rgba(255,255,255,0.08);">
                    <view class="px-1.5 py-1.5 rounded-lg text-[10.5px] text-center truncate" :class="promoProdCatId === 0 ? 'btn-silver font-semibold' : 'text-[#9DA4B8]'" @click="promoProdCatId = 0">全部</view>
                    <view v-for="c in cats" :key="'pc-' + c.id" class="px-1.5 py-1.5 rounded-lg text-[10.5px] text-center truncate" :class="promoProdCatId === c.id ? 'btn-silver font-semibold' : 'text-[#9DA4B8]'" @click="promoProdCatId = c.id">{{ c.name }}</view>
                  </view>
                  <view class="flex-1 min-w-0 space-y-1">
                    <view v-if="!filteredProducts.length" class="py-4 text-center text-[11px] text-[#6A6E80]">未找到匹配商品</view>
                    <view v-for="p in filteredProducts" :key="p.id" class="px-2.5 py-1.5 rounded-lg flex items-center gap-2 text-xs" :class="productIds.includes(p.id) ? 'bg-white/[0.1] text-white' : 'text-[#9DA4B8]'" @click="toggleId(productIds, p.id)">
                      <view class="k63-td-chk" :class="productIds.includes(p.id) ? 'k63-td-chk-on' : ''">{{ productIds.includes(p.id) ? '✓' : '' }}</view>
                      <text class="truncate flex-1">{{ p.name }}</text>
                    </view>
                  </view>
                </view>
              </view>
            </view>

            <view class="space-y-1.5">
              <view class="text-[10.5px] text-[#8E95A8]">参与渠道与自动折扣</view>
              <view class="grid grid-cols-2 gap-1.5">
                <view class="as-btn py-2 rounded-xl text-[11px] text-center" :class="allowCashier ? 'btn-silver' : 'btn-dark text-[#7D8498]'" @click="allowCashier = !allowCashier">{{ allowCashier ? '✓ 收银台参与' : '收银台参与' }}</view>
                <view class="as-btn py-2 rounded-xl text-[11px] text-center" :class="allowScan ? 'btn-silver' : 'btn-dark text-[#7D8498]'" @click="allowScan = !allowScan">{{ allowScan ? '✓ 扫码点单参与' : '扫码点单参与' }}</view>
                <view class="as-btn py-2 rounded-xl text-[11px] text-center" :class="autoApplyCashier ? 'btn-silver' : 'btn-dark text-[#7D8498]'" @click="autoApplyCashier = !autoApplyCashier">{{ autoApplyCashier ? '✓ 收银台自动折扣' : '收银台自动折扣' }}</view>
                <view class="as-btn py-2 rounded-xl text-[11px] text-center" :class="autoApplyScan ? 'btn-silver' : 'btn-dark text-[#7D8498]'" @click="autoApplyScan = !autoApplyScan">{{ autoApplyScan ? '✓ 扫码点单自动折扣' : '扫码点单自动折扣' }}</view>
              </view>
            </view>

            <view class="p-3 rounded-2xl bg-white/[0.04] border border-white/[0.08] flex items-center justify-between gap-3">
              <view class="min-w-0 flex-1">
                <view class="text-xs font-medium text-[#F4F6FA]">是否与会员优惠同享</view>
                <view class="text-[10px] text-[#8E95A8] mt-0.5">关闭时防折上折：会员价/等级折与本活动自动取更优</view>
              </view>
              <view class="as-btn px-3 py-1.5 rounded-full text-[11px] shrink-0" :class="stackWithMember ? 'btn-vapor' : 'btn-dark text-[#CFD6E6]'" @click="stackWithMember = !stackWithMember">{{ stackWithMember ? '同享' : '互斥' }}</view>
            </view>

            <view class="p-3 rounded-2xl bg-white/[0.04] border border-white/[0.08] flex items-center justify-between gap-3" data-qa="promo-stack-toggle">
              <view class="min-w-0 flex-1">
                <view class="text-xs font-medium text-[#F4F6FA]">允许与其他活动叠加</view>
                <view class="text-[10px] text-[#8E95A8] mt-0.5">{{ isOwner ? '默认关闭防误折亏本 · 仅双方均开启时顺序折上折（团购不参加）' : '仅店主可配置可叠加活动（防突破岗位折扣底线）' }}</view>
              </view>
              <view class="as-btn px-3 py-1.5 rounded-full text-[11px] shrink-0" :class="stackWithPromo ? 'btn-vapor' : (isOwner ? 'btn-dark text-[#CFD6E6]' : 'btn-dark text-[#6A6E80]')" @click="isOwner ? (stackWithPromo = !stackWithPromo) : showToast('仅店主可配置可叠加活动', true)">{{ stackWithPromo ? '可叠加' : '互斥' }}</view>
            </view>
          </view>
        </scroll-view>

        <view class="space-y-2 pt-2.5 border-t border-white/[0.06] shrink-0 k64-safe-b">
          <view class="as-btn w-full py-3 rounded-full btn-vapor text-xs text-center font-medium" @click="save()">保存折扣活动</view>
          <view v-if="editId" class="as-btn w-full py-2.5 rounded-full btn-dark text-xs text-center" :class="delAsk ? 'text-[#E5687D]' : 'text-[#8E95A8]'" @click="doDelete()">{{ delAsk ? '再点一下确认删除' : '删除此活动' }}</view>
        </view>
      </view>
    </view>
  </view>
</template>
