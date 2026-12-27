<script setup lang="ts">
// 1.0.5 Batch 1 商品管理主屏：
// - 展示封面缩略图、多规格起价/规格数、出品档口、存酒类型、停售/禁扫码/下架/估清状态
// - 右上角「批量调整」进入多选模式，支持高频项批量设置并在保存前强制二次确认防误触
defineOptions({ options: { virtualHost: true } })
import { computed, ref } from 'vue'
import { state as coreState, fmt, showToast } from '../../v62/core'
import { closeShopScreen } from '../../v62/shopBridge'
import { live, shopToggleOff, shopCommNote, shopBatchUpdateDrinks, shopIsOwner, shopPerfOn, shopCreateCategory } from '../shopLive'
import { openEditDrinkModal, openShopScreen } from '../../v62/logic/shop63'
import { img } from '@/utils/format'

function openAiImport() {
  uni.navigateTo({ url: '/sub-extra/onboarding/index' })
}

const state = coreState as any
const shop = computed<any>(() => state.shop || {})
const all = computed<any[]>(() => shop.value.products || [])
const cats = computed<any[]>(() => shop.value.cats || [])

const cat = ref(0)
const typeFilter = ref<number>(0) // 0 全部 1 单品 2 套餐
const searchKw = ref('')
const catAddOpen = ref(false)
const catAddName = ref('')
async function submitAddCat() {
  const newId = await shopCreateCategory(catAddName.value)
  if (newId) {
    catAddOpen.value = false
    catAddName.value = ''
    cat.value = newId
  }
}
const singleCnt = computed(() => all.value.filter((x: any) => !x.isCombo).length)
const comboCnt = computed(() => all.value.filter((x: any) => !!x.isCombo).length)
const list = computed<any[]>(() => {
  const q = searchKw.value.trim().toLowerCase()
  return all.value
    .filter((m: any) => {
      if (typeFilter.value === 1 && m.isCombo) return false
      if (typeFilter.value === 2 && !m.isCombo) return false
      if (cat.value !== 0 && m.catId !== cat.value) return false
      if (q) {
        const nm = String(m.name || '').toLowerCase()
        const en = String(m.enName || '').toLowerCase()
        const skus: any[] = Array.isArray(m.skus) ? m.skus : []
        const hitSku = skus.some((sk: any) => String((sk && sk.name) || '').toLowerCase().includes(q))
        if (!nm.includes(q) && !en.includes(q) && !hitSku) return false
      }
      return true
    })
    .map((m: any) => ({ ...m, note: shopCommNote(m.id) }))
})
const onCnt = computed(() => all.value.filter((x: any) => !x.soldOut && !x.off).length)
const outCnt = computed(() => all.value.filter((x: any) => x.soldOut).length)

function comboSummary(m: any): string {
  const gs: any[] = Array.isArray(m.comboGroups) ? m.comboGroups : []
  if (!gs.length) return '未配明细'
  const fixedCnt = gs.filter((g: any) => Number(g.groupType) === 1).reduce((s: number, g: any) => s + (Array.isArray(g.items) ? g.items.length : 0), 0)
  const swapCnt = gs.filter((g: any) => Number(g.groupType) === 2).length
  const pickCnt = gs.filter((g: any) => Number(g.groupType) === 3).length
  const parts: string[] = []
  if (fixedCnt > 0) parts.push(`${fixedCnt} 项固定`)
  if (swapCnt > 0) parts.push(`${swapCnt} 组换品`)
  if (pickCnt > 0) parts.push(`${pickCnt} 组单选`)
  return parts.join(' + ') || `${gs.length} 组`
}

// 批量调整模式
const batchMode = ref(false)
const pickedIds = ref<number[]>([])
const batchSheetOpen = ref(false)

// 批量调整字段（undefined/null 表示「不改」）
const bCatId = ref<number | null>(null)
const bStatus = ref<number | null>(null)
const bStationId = ref<number | null>(null)
const bStoragePolicy = ref<number | null>(null)
// 1.1.3 #10：批量调整存酒天数（0=不改 1=自定义天数 2=恢复跟随门店默认）
const bStorageDaysMode = ref<number>(0)
const bStorageDays = ref<string>('')
const bAllowSale = ref<boolean | null>(null)
const bAllowQr = ref<boolean | null>(null)
const bOrderPerf = ref<boolean | null>(null)
const bMktPerf = ref<boolean | null>(null)
const bMinSpend = ref<boolean | null>(null)
const bMemberPay = ref<number | null>(null)
const canEditComm = computed(() => shopIsOwner() && shopPerfOn())
const bCommMode = ref<number | null>(null)
const bCommAmtYuan = ref<string>('')
const bCommRatePct = ref<string>('5')
const pickedOnlyCombos = computed<boolean>(() =>
  pickedIds.value.length > 0 && pickedIds.value.every((id) => {
    const p = all.value.find((x: any) => x.id === id)
    return !!(p && p.isCombo)
  }),
)
const pickedHasCombos = computed<boolean>(() =>
  pickedIds.value.some((id) => {
    const p = all.value.find((x: any) => x.id === id)
    return !!(p && p.isCombo)
  }),
)
const val = (e: any) => String((e && e.detail && e.detail.value) || '')

const STATIONS = [
  { id: 1, label: '吧台' },
  { id: 2, label: '厨房' },
  { id: 3, label: '前厅' },
]
const STORAGE_OPTS = [
  { id: 0, label: '不可存' },
  { id: 1, label: '仅整支' },
  { id: 2, label: '全部可存' },
]
const MEMBER_PAY_OPTS = [
  { id: 0, label: '全卡' },
  { id: 1, label: '仅本金' },
  { id: 2, label: '仅赠金' },
  { id: 3, label: '禁卡' },
]

function stationLabel(id: number): string {
  if (id === 2) return '厨房'
  if (id === 3) return '前厅'
  return '吧台'
}
function storageLabel(p: number): string {
  if (p === 1) return '整支可存'
  if (p === 2) return '全部可存'
  return ''
}

function toggleBatchMode() {
  batchMode.value = !batchMode.value
  pickedIds.value = []
  batchSheetOpen.value = false
}

function isPicked(id: number): boolean {
  return pickedIds.value.includes(id)
}

function togglePick(id: number) {
  const idx = pickedIds.value.indexOf(id)
  if (idx >= 0) pickedIds.value.splice(idx, 1)
  else pickedIds.value.push(id)
}

function pickAllVisible() {
  const visIds = list.value.map((x: any) => Number(x.id))
  const allIn = visIds.length > 0 && visIds.every((id) => pickedIds.value.includes(id))
  if (allIn) {
    pickedIds.value = pickedIds.value.filter((id) => !visIds.includes(id))
  } else {
    const merged = new Set([...pickedIds.value, ...visIds])
    pickedIds.value = Array.from(merged)
  }
}

function resetBatchFields() {
  bCatId.value = null
  bStatus.value = null
  bStationId.value = null
  bStoragePolicy.value = null
  bStorageDaysMode.value = 0
  bStorageDays.value = ''
  bAllowSale.value = null
  bAllowQr.value = null
  bOrderPerf.value = null
  bMktPerf.value = null
  bMinSpend.value = null
  bMemberPay.value = null
  bCommMode.value = null
  bCommAmtYuan.value = ''
  bCommRatePct.value = '5'
}

function openBatchSheet() {
  if (!pickedIds.value.length) {
    showToast('请先勾选要批量调整的商品', true)
    return
  }
  resetBatchFields()
  batchSheetOpen.value = true
}

function toggleTriBool(cur: boolean | null, target: boolean): boolean | null {
  return cur === target ? null : target
}

function submitBatch() {
  const payload: any = { productIds: pickedIds.value.slice() }
  const summary: string[] = []
  if (bCatId.value != null) {
    payload.categoryId = bCatId.value
    const c = cats.value.find((x: any) => x.id === bCatId.value)
    summary.push(`分类→${c ? c.name : ''}`)
  }
  if (bStatus.value != null) {
    payload.status = bStatus.value
    summary.push(bStatus.value === 0 ? '改为在售' : '改为下架')
  }
  if (bStationId.value != null) {
    payload.stationId = bStationId.value
    summary.push(`档口→${stationLabel(bStationId.value)}`)
  }
  if (bStoragePolicy.value != null) {
    payload.storagePolicy = bStoragePolicy.value
    summary.push(`存酒→${bStoragePolicy.value === 0 ? '不可存' : bStoragePolicy.value === 1 ? '仅整支' : '全部可存'}`)
  }
  if (!pickedOnlyCombos.value && bStoragePolicy.value !== 0) {
    if (bStorageDaysMode.value === 1) {
      const rawDays = bStorageDays.value.trim()
      const dNum = Math.floor(Number(rawDays))
      if (!/^\d+$/.test(rawDays) || !Number.isFinite(dNum) || dNum < 1 || dNum > 3650) {
        showToast('存酒天数请填写 1–3650 之间的整数', true)
        return
      }
      payload.storageDays = dNum
      summary.push(`存酒天数→${dNum}天`)
    } else if (bStorageDaysMode.value === 2) {
      payload.clearStorageDays = true
      summary.push('存酒天数→跟随门店默认')
    }
  }
  if (bAllowSale.value != null) { payload.allowSale = bAllowSale.value; summary.push(bAllowSale.value ? '允许销售' : '禁止销售') }
  if (bAllowQr.value != null) { payload.allowQrOrder = bAllowQr.value; summary.push(bAllowQr.value ? '允许扫码' : '禁止扫码') }
  if (bOrderPerf.value != null) { payload.countOrderPerf = bOrderPerf.value; summary.push(bOrderPerf.value ? '计点单业绩' : '不计点单业绩') }
  if (bMktPerf.value != null) { payload.countMktPerf = bMktPerf.value; summary.push(bMktPerf.value ? '计营销业绩' : '不计营销业绩') }
  if (bMinSpend.value != null) { payload.countMinSpend = bMinSpend.value; summary.push(bMinSpend.value ? '计入低消' : '不计低消') }
  if (bMemberPay.value != null) {
    payload.memberPayPolicy = bMemberPay.value
    summary.push(`会员卡→${bMemberPay.value === 1 ? '仅本金' : bMemberPay.value === 2 ? '仅赠金' : bMemberPay.value === 3 ? '禁卡' : '全卡'}`)
  }
  if (canEditComm.value && bCommMode.value != null) {
    if (bCommMode.value === 1) {
      const raw = bCommAmtYuan.value.trim()
      if (!/^\d+(\.\d{1,2})?$/.test(raw)) {
        showToast('固定提成请填正确金额（最多 2 位小数）', true)
        return
      }
      const fenVal = Math.round(Number(raw) * 100)
      if (fenVal < 0 || fenVal > 1000000) {
        showToast('固定提成范围 0–10000 元', true)
        return
      }
      payload.commissionMode = 1
      payload.commissionAmount = fenVal
      summary.push(`提成→固定¥${raw}/份`)
    } else if (bCommMode.value === 2) {
      const raw = bCommRatePct.value.trim()
      const pct = Number(raw)
      const bp = Math.round(pct * 100)
      if (!/^\d+(\.\d{1,2})?$/.test(raw) || !Number.isFinite(pct) || bp < 0 || bp > 5000 || bp % 50 !== 0) {
        showToast('提成比例填 0%–50%，步长 0.5%', true)
        return
      }
      payload.commissionMode = 2
      payload.commissionRateBp = bp
      summary.push(`提成→比例${raw}%`)
    } else {
      payload.commissionMode = 0
      summary.push('提成→跟随全店')
    }
  }
  if (!summary.length) {
    showToast('请至少点选一项要修改的设置', true)
    return
  }
  const n = pickedIds.value.length
  uni.showModal({
    title: `批量调整 ${n} 款商品`,
    content: `即将对选中的 ${n} 款商品执行：${summary.join('、')}。确认修改吗？`,
    cancelText: '再检查',
    confirmText: '确认修改',
    success: async (r) => {
      if (!r.confirm) return
      const ok = await shopBatchUpdateDrinks(payload)
      if (ok) {
        batchSheetOpen.value = false
        batchMode.value = false
        pickedIds.value = []
      }
    },
  })
}
</script>

<template>
  <view v-if="live.on" class="flex-1 flex flex-col overflow-hidden fade-in" data-qa="shop-menu-view">
    <view class="k63-sub-head" style="padding-right:var(--cap-right, 112px);">
      <view class="flex items-center justify-between gap-2 w-full">
        <view class="flex items-center gap-2 min-w-0 flex-1">
          <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs shrink-0 text-center" data-qa="shop-back" @click="closeShopScreen()">‹</view>
          <view class="min-w-0">
            <view class="text-sm font-semibold text-[#F4F6FA] truncate">商品管理</view>
            <view class="text-[10px] text-[#8E95A8]">在售 {{ onCnt }} 款 · 已沽清 {{ outCnt }} 款</view>
          </view>
        </view>
        <view class="flex items-center gap-1.5 shrink-0">
          <view
            v-if="!batchMode"
            class="as-btn sm-batch-btn shrink-0"
            data-qa="shop-menu-goto-ai-import"
            @click="openAiImport()"
          >AI导入</view>
          <view
            class="as-btn sm-batch-btn shrink-0"
            :class="batchMode ? 'sm-batch-btn-on' : ''"
            data-qa="shop-menu-batch-toggle"
            @click="toggleBatchMode()"
          >{{ batchMode ? '退出批量' : '批量调整' }}</view>
        </view>
      </view>
    </view>

    <!-- 1.1.2 #1：顶部商品搜索框 + 1.3.0 Slice 4 服务员单品固定提成入口（避开胶囊窄屏挤压） -->
    <view class="px-4 pb-2 shrink-0 flex items-center gap-2" data-qa="shop-menu-search-bar">
      <view class="flex-1 min-w-0 flex items-center gap-2 px-3 py-1.5 rounded-xl bg-[#0B0B10] border border-white/[0.1]">
        <input
          type="text"
          :value="searchKw"
          placeholder="搜索商品名称 / 规格"
          placeholder-style="color:#6E7488"
          class="flex-1 text-xs text-[#F4F6FA]"
          data-qa="shop-menu-search-input"
          @input="searchKw = val($event)"
        />
        <view v-if="searchKw" class="text-xs text-[#8E95A8] px-1" data-qa="shop-menu-search-clear" @click="searchKw = ''">✕</view>
      </view>
      <view
        v-if="!batchMode && shopPerfOn()"
        class="as-btn sm-batch-btn shrink-0"
        data-qa="shop-menu-goto-waiter-fixed"
        @click="openShopScreen('waiter_fixed')"
      >单品提成</view>
    </view>

    <!-- 1.0.10 今日-1：顶部类型与操作栏 + 主体左竖分类右商品列表 -->
    <view class="px-4 pb-2 flex items-center justify-between gap-2 shrink-0" data-qa="shop-menu-type-bar">
      <view class="flex items-center gap-1 min-w-0">
        <view class="sm-type-pill shrink-0" :class="typeFilter === 0 ? 'sm-type-pill-on' : ''" data-qa="shop-menu-type-all" @click="typeFilter = 0">全部 {{ all.length }}</view>
        <view class="sm-type-pill shrink-0" :class="typeFilter === 1 ? 'sm-type-pill-on' : ''" data-qa="shop-menu-type-single" @click="typeFilter = 1">单品 {{ singleCnt }}</view>
        <view class="sm-type-pill shrink-0" :class="typeFilter === 2 ? 'sm-type-pill-on' : ''" data-qa="shop-menu-type-combo" @click="typeFilter = 2">套餐 {{ comboCnt }}</view>
      </view>
      <view v-if="batchMode" class="k63-sm-add-btn shrink-0" data-qa="shop-menu-pick-all" @click="pickAllVisible()">全选本类</view>
      <view v-else class="flex items-center gap-1.5 shrink-0">
        <view class="k63-sm-add-btn sm-add-combo shrink-0" data-qa="shop-menu-add-combo" @click="openEditDrinkModal(0, 1)">+ 套餐</view>
        <view class="k63-sm-add-btn shrink-0" data-qa="shop-menu-add" @click="openEditDrinkModal(0, 0)">+ 单品</view>
      </view>
    </view>

    <view class="flex-1 flex overflow-hidden" style="min-height:0;">
      <!-- 左列竖排分类 -->
      <scroll-view scroll-y enhanced :show-scrollbar="false" class="no-scrollbar shrink-0" style="width:76px;height:100%;border-right:1px solid rgba(255,255,255,0.07);">
        <view class="space-y-1" style="padding:4px 6px 84px 8px;">
          <view
            class="px-1 py-2 rounded-lg text-[10.5px] text-center font-medium text-[#E5E8F0] border border-white/[0.14] bg-white/[0.06]"
            data-qa="shop-menu-add-cat"
            @click="catAddName = ''; catAddOpen = true"
          >+ 分类</view>
          <view
            class="px-1.5 py-2.5 rounded-lg text-[11px] truncate text-center"
            :class="cat === 0 ? 'btn-silver font-semibold' : 'text-[#9DA4B8]'"
            data-qa="shop-menu-cat-all"
            @click="cat = 0"
          >全部</view>
          <view
            v-for="c in cats"
            :key="c.id"
            class="px-1.5 py-2.5 rounded-lg text-[11px] truncate text-center"
            :class="cat === c.id ? 'btn-silver font-semibold' : 'text-[#9DA4B8]'"
            :data-qa="'shop-menu-cat-' + c.id"
            @click="cat = c.id"
          >{{ c.name }}</view>
        </view>
      </scroll-view>

      <!-- 右列商品卡片 -->
      <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="height:100%;min-width:0;">
        <view class="px-3 space-y-2" style="padding-bottom:84px;">
          <view
            v-for="m in list"
            :key="m.id"
            class="k63-sm-card flex items-center justify-between gap-2"
            :class="m.soldOut || m.off || !m.allowSale ? 'k63-sm-card-off' : ''"
            :data-qa="'shop-menu-row-' + m.id"
            @click="batchMode ? togglePick(m.id) : null"
          >
            <view class="flex items-center gap-2 min-w-0 flex-1" :data-qa="'shop-menu-edit-' + m.id" @click="!batchMode && openEditDrinkModal(m.id, m.isCombo ? 1 : 0)">
              <view v-if="batchMode" class="sm-check" :class="isPicked(m.id) ? 'sm-check-on' : ''">{{ isPicked(m.id) ? '✓' : '' }}</view>
              <view class="sm-thumb shrink-0">
                <image v-if="m.picUrl" :src="img(m.picUrl)" mode="aspectFill" class="sm-thumb-img" />
                <text v-else class="sm-thumb-ch">{{ m.name ? m.name.slice(0, 1) : '酒' }}</text>
              </view>
              <view class="min-w-0 flex-1">
                <view class="flex items-center gap-1 flex-wrap">
                  <text v-if="m.isCombo" class="sm-tag-combo">套餐</text>
                  <text class="text-[13px] font-medium text-[#F4F6FA] truncate">{{ m.name }}</text>
                  <text v-if="!m.isCombo && m.skuCount > 1" class="sm-tag-silver">{{ m.skuCount }}规格</text>
                  <text v-if="!m.isCombo && storageLabel(m.storagePolicy)" class="k63-sm-perm k63-sm-perm-amber">{{ storageLabel(m.storagePolicy) }}</text>
                  <text v-if="!m.isCombo && m.storagePolicy > 0" class="k63-sm-perm" data-qa="shop-menu-storage-days-tag">{{ m.storageDays > 0 ? m.storageDays + '天' : '默认天数' }}</text>
                  <text v-if="m.off" class="k63-sm-perm k63-sm-perm-red">已下架</text>
                  <text v-else-if="m.soldOut" class="k63-sm-perm k63-sm-perm-red">已沽清</text>
                  <text v-else-if="m.isCombo && m.comboAvailable === false" class="k63-sm-perm k63-sm-perm-red">组件售罄</text>
                  <text v-else-if="m.isCombo && m.comboDefaultSoldOut" class="k63-sm-perm k63-sm-perm-amber">默认估清</text>
                  <text v-if="!m.allowSale" class="k63-sm-perm k63-sm-perm-red">禁售</text>
                  <text v-else-if="!m.allowQrOrder" class="k63-sm-perm">禁扫码</text>
                </view>
                <view class="text-[10.5px] text-[#7D8498] mt-0.5 flex items-center gap-1.5 flex-wrap">
                  <text v-if="m.isCombo">{{ comboSummary(m) }}</text>
                  <text v-else>{{ stationLabel(m.stationId) }}</text>
                  <text v-if="!m.countMinSpend">· 不计低消</text>
                  <text v-if="m.memberPayPolicy === 1">· 仅本金</text>
                  <text v-else-if="m.memberPayPolicy === 2">· 仅赠金</text>
                  <text v-else-if="m.memberPayPolicy === 3">· 禁会员卡</text>
                  <text v-if="m.note">· {{ m.note }}</text>
                </view>
                <view v-if="m.isCombo && m.comboWarnings && m.comboWarnings.length" class="text-[10px] text-[#E06478] mt-0.5 truncate">
                  ⚠ {{ m.comboWarnings[0] }}
                </view>
              </view>
            </view>
            <view class="flex items-center gap-1.5 shrink-0">
              <view class="text-right" @click="!batchMode && openEditDrinkModal(m.id, m.isCombo ? 1 : 0)">
                <text class="font-mono-num text-[14px] font-medium text-[#E5E8F0]">{{ fmt(m.skuCount > 1 ? m.minPrice : m.price) }}</text>
                <text v-if="m.skuCount > 1" class="text-[9.5px] text-[#7D8498]">起</text>
              </view>
              <view
                v-if="!batchMode"
                class="k63-sm-soldout-btn"
                :class="m.off ? 'k63-sm-soldout-on' : 'k63-sm-soldout-off'"
                :data-qa="'shop-menu-off-' + m.id"
                @click.stop="!live.busy && shopToggleOff(m)"
              >{{ m.off ? '上架' : '下架' }}</view>
            </view>
          </view>
          <view v-if="!list.length" class="py-10 text-center text-xs text-[#7D8498]">当前分类暂无商品</view>
        </view>
      </scroll-view>
    </view>

    <!-- 批量调整底部浮动栏 -->
    <view v-if="batchMode" class="sm-batch-bar k64-safe-b" data-qa="shop-menu-batch-bar">
      <view class="text-xs text-[#CFD6E6]">已选 <text class="font-mono-num font-semibold text-white">{{ pickedIds.length }}</text> 款商品</view>
      <view class="flex items-center gap-2">
        <view v-if="pickedIds.length" class="as-btn px-3 py-2 rounded-full btn-dark text-xs" @click="pickedIds = []">清空</view>
        <view class="as-btn px-4 py-2 rounded-full btn-vapor text-xs font-semibold" data-qa="shop-menu-batch-open" @click="openBatchSheet()">设置选中项</view>
      </view>
    </view>

    <!-- 批量调整设置抽屉 -->
    <view v-if="batchSheetOpen" class="sm-mask" data-qa="shop-menu-batch-sheet">
      <view class="absolute inset-0 bg-black/80" @touchmove.stop.prevent @click="batchSheetOpen = false"></view>
      <view class="relative sheet-up sm-sheet">
        <view class="flex items-center justify-between pb-3 border-b border-white/[0.07]">
          <view>
            <view class="text-sm font-semibold text-[#F4F6FA]">批量调整（{{ pickedIds.length }} 款商品）</view>
            <view class="text-[10px] text-[#7D8498] mt-0.5">仅点选需要统一修改的项目，未选项目保持原样</view>
          </view>
          <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center" @click="batchSheetOpen = false">✕</view>
        </view>

        <scroll-view scroll-y enhanced :show-scrollbar="false" class="no-scrollbar" style="max-height:56vh;">
          <view class="py-3 space-y-3.5">
            <view class="space-y-1.5">
              <view class="text-[11px] text-[#8E95A8]">调整分类</view>
              <view class="flex flex-wrap gap-1.5">
                <view v-for="c in cats" :key="c.id" class="sm-bchip" :class="bCatId === c.id ? 'sm-bchip-on' : ''" @click="bCatId = bCatId === c.id ? null : c.id">{{ c.name }}</view>
              </view>
            </view>

            <view class="space-y-1.5">
              <view class="text-[11px] text-[#8E95A8]">上架状态</view>
              <view class="flex gap-2">
                <view class="sm-bchip" :class="bStatus === 0 ? 'sm-bchip-on' : ''" @click="bStatus = bStatus === 0 ? null : 0">批量上架(在售)</view>
                <view class="sm-bchip" :class="bStatus === 2 ? 'sm-bchip-red' : ''" @click="bStatus = bStatus === 2 ? null : 2">批量下架</view>
              </view>
            </view>

            <view v-if="!pickedOnlyCombos" class="space-y-1.5">
              <view class="text-[11px] text-[#8E95A8]">出品部门{{ pickedHasCombos ? '（仅对单品生效）' : '' }}</view>
              <view class="flex gap-2">
                <view v-for="st in STATIONS" :key="st.id" class="sm-bchip" :class="bStationId === st.id ? 'sm-bchip-on' : ''" @click="bStationId = bStationId === st.id ? null : st.id">{{ st.label }}</view>
              </view>
            </view>

            <!-- 1.1.4 #6：存酒类型与商品存酒天数并排紧邻展示 -->
            <view v-if="!pickedOnlyCombos" class="space-y-1.5" data-qa="shop-menu-batch-storage-days">
              <view class="flex items-center justify-between gap-2">
                <text class="text-[11px] text-[#8E95A8]">存酒类型 · 商品存酒天数{{ pickedHasCombos ? '（套餐始终不可存）' : '' }}</text>
              </view>
              <view class="flex items-center gap-1.5 flex-wrap">
                <view v-for="sp in STORAGE_OPTS" :key="sp.id" class="sm-bchip" :class="bStoragePolicy === sp.id ? 'sm-bchip-on' : ''" @click="bStoragePolicy = bStoragePolicy === sp.id ? null : sp.id">{{ sp.label }}</view>
                <template v-if="bStoragePolicy !== 0">
                  <view class="sm-days-pill" :class="bStorageDaysMode === 1 ? 'sm-days-pill-on' : ''">
                    <text class="text-[10.5px] text-[#8E95A8] shrink-0">存酒</text>
                    <input
                      type="number"
                      :value="bStorageDays"
                      :maxlength="4"
                      placeholder="天数"
                      placeholder-style="color:#6A6E80"
                      class="font-mono-num text-[11.5px] text-[#F4F6FA] text-center"
                      style="width:44px;height:22px;"
                      data-qa="shop-menu-batch-storage-days-input"
                      @input="bStorageDays = val($event).replace(/\D/g, ''); bStorageDaysMode = bStorageDays ? 1 : 0"
                    />
                    <text class="text-[10.5px] text-[#8E95A8] shrink-0">天</text>
                  </view>
                  <view class="sm-bchip" :class="bStorageDaysMode === 2 ? 'sm-bchip-on' : ''" @click="bStorageDaysMode = bStorageDaysMode === 2 ? 0 : 2; if (bStorageDaysMode === 2) bStorageDays = ''">跟随默认</view>
                </template>
              </view>
            </view>

            <view class="space-y-1.5">
              <view class="text-[11px] text-[#8E95A8]">会员卡结账限制</view>
              <view class="flex gap-2">
                <view v-for="mp in MEMBER_PAY_OPTS" :key="mp.id" class="sm-bchip" :class="bMemberPay === mp.id ? 'sm-bchip-on' : ''" @click="bMemberPay = bMemberPay === mp.id ? null : mp.id">{{ mp.label }}</view>
              </view>
            </view>

            <view v-if="canEditComm" class="space-y-1.5">
              <view class="text-[11px] text-[#8E95A8]">服务员提成（自动写入新版规则）</view>
              <view
                v-if="shop.rule && !shop.rule.effectiveFrom"
                class="px-3 py-2 rounded-xl bg-[#C4253D]/15 border border-[#C4253D]/35 flex items-center justify-between gap-2"
                data-qa="shop-menu-batch-rule-uninit"
              >
                <text class="text-[10.5px] text-[#E06478]">全店提成规则尚未初始化</text>
                <view class="as-btn px-2.5 py-1 rounded-full btn-vapor text-[10.5px] font-medium shrink-0" @click="batchSheetOpen = false; openShopScreen('rules', { mode: 'comm' })">去初始化 ›</view>
              </view>
              <view class="flex gap-2 flex-wrap">
                <view class="sm-bchip" :class="bCommMode === 0 ? 'sm-bchip-on' : ''" @click="bCommMode = bCommMode === 0 ? null : 0">跟随全店</view>
                <view class="sm-bchip" :class="bCommMode === 1 ? 'sm-bchip-on' : ''" @click="bCommMode = bCommMode === 1 ? null : 1">固定金额(元)</view>
                <view class="sm-bchip" :class="bCommMode === 2 ? 'sm-bchip-on' : ''" @click="bCommMode = bCommMode === 2 ? null : 2">按比例(营销)</view>
              </view>
              <view v-if="bCommMode === 1" class="flex items-center gap-2 pt-1">
                <input
                  type="digit"
                  :value="bCommAmtYuan"
                  placeholder="每份提成（元，0=不提成）"
                  placeholder-style="color:#6A6E80"
                  class="sm-binp font-mono-num flex-1"
                  @input="bCommAmtYuan = val($event)"
                />
                <text class="text-[11px] text-[#8E95A8]">元/份</text>
              </view>
              <view v-if="bCommMode === 2" class="flex items-center gap-2 pt-1">
                <input
                  type="digit"
                  :value="bCommRatePct"
                  placeholder="0–50，步长 0.5"
                  placeholder-style="color:#6A6E80"
                  class="sm-binp font-mono-num flex-1"
                  @input="bCommRatePct = val($event)"
                />
                <text class="text-[11px] text-[#8E95A8]">%</text>
              </view>
            </view>

            <view class="space-y-2">
              <view class="text-[11px] text-[#8E95A8]">售卖、业绩与低消开关</view>
              <view class="grid grid-cols-2 gap-2">
                <view class="sm-tri-row">
                  <text class="text-[11px] text-[#CFD6E6]">允许销售</text>
                  <view class="flex gap-1">
                    <text class="sm-tri" :class="bAllowSale === true ? 'sm-bchip-on' : ''" @click="bAllowSale = toggleTriBool(bAllowSale, true)">开</text>
                    <text class="sm-tri" :class="bAllowSale === false ? 'sm-bchip-red' : ''" @click="bAllowSale = toggleTriBool(bAllowSale, false)">关</text>
                  </view>
                </view>
                <view class="sm-tri-row">
                  <text class="text-[11px] text-[#CFD6E6]">扫码点单</text>
                  <view class="flex gap-1">
                    <text class="sm-tri" :class="bAllowQr === true ? 'sm-bchip-on' : ''" @click="bAllowQr = toggleTriBool(bAllowQr, true)">开</text>
                    <text class="sm-tri" :class="bAllowQr === false ? 'sm-bchip-red' : ''" @click="bAllowQr = toggleTriBool(bAllowQr, false)">关</text>
                  </view>
                </view>
                <view class="sm-tri-row">
                  <text class="text-[11px] text-[#CFD6E6]">点单业绩</text>
                  <view class="flex gap-1">
                    <text class="sm-tri" :class="bOrderPerf === true ? 'sm-bchip-on' : ''" @click="bOrderPerf = toggleTriBool(bOrderPerf, true)">计</text>
                    <text class="sm-tri" :class="bOrderPerf === false ? 'sm-bchip-red' : ''" @click="bOrderPerf = toggleTriBool(bOrderPerf, false)">不计</text>
                  </view>
                </view>
                <view class="sm-tri-row">
                  <text class="text-[11px] text-[#CFD6E6]">营销业绩</text>
                  <view class="flex gap-1">
                    <text class="sm-tri" :class="bMktPerf === true ? 'sm-bchip-on' : ''" @click="bMktPerf = toggleTriBool(bMktPerf, true)">计</text>
                    <text class="sm-tri" :class="bMktPerf === false ? 'sm-bchip-red' : ''" @click="bMktPerf = toggleTriBool(bMktPerf, false)">不计</text>
                  </view>
                </view>
                <view class="sm-tri-row">
                  <text class="text-[11px] text-[#CFD6E6]">计入低消</text>
                  <view class="flex gap-1">
                    <text class="sm-tri" :class="bMinSpend === true ? 'sm-bchip-on' : ''" @click="bMinSpend = toggleTriBool(bMinSpend, true)">计</text>
                    <text class="sm-tri" :class="bMinSpend === false ? 'sm-bchip-red' : ''" @click="bMinSpend = toggleTriBool(bMinSpend, false)">不计</text>
                  </view>
                </view>
              </view>
            </view>
          </view>
        </scroll-view>

        <view class="pt-3 border-t border-white/[0.07] k64-safe-b">
          <view class="as-btn w-full py-3 rounded-full btn-vapor text-xs font-semibold text-center" data-qa="shop-menu-batch-submit" @click="submitBatch()">确认批量调整</view>
        </view>
      </view>
    </view>

    <!-- 1.1.2 #1：左侧分类栏快速添加分类轻弹窗 -->
    <view v-if="catAddOpen" class="absolute inset-0 z-40 flex items-center justify-center p-5" data-qa="shop-menu-add-cat-modal">
      <view class="absolute inset-0 bg-black/80" @click="catAddOpen = false"></view>
      <view class="relative z-10 w-full max-w-[310px] rounded-2xl bg-[#101016] border border-white/[0.14] p-5 space-y-3">
        <view class="text-sm font-semibold text-[#F4F6FA]">添加商品分类</view>
        <input
          type="text"
          :maxlength="24"
          :value="catAddName"
          placeholder="如：精酿啤酒 / 威士忌 / 小吃"
          placeholder-style="color:#6A6E80"
          class="w-full px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] text-sm text-[#F3F4F8]"
          data-qa="shop-menu-add-cat-input"
          @input="catAddName = val($event)"
        />
        <view class="grid grid-cols-2 gap-2 pt-1">
          <view class="as-btn py-2.5 rounded-full btn-dark text-xs text-center text-[#CFD6E6]" @click="catAddOpen = false">取消</view>
          <view class="as-btn py-2.5 rounded-full btn-vapor text-xs font-semibold text-center" data-qa="shop-menu-add-cat-ok" @click="submitAddCat()">确认添加</view>
        </view>
      </view>
    </view>
  </view>
</template>

<style scoped>
.sm-batch-btn {
  padding: 6px 12px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.06);
  border: 0.5px solid rgba(255, 255, 255, 0.12);
  color: #CFD6E6;
  font-size: 11px;
}
.sm-batch-btn-on {
  background: rgba(196, 37, 61, 0.24);
  border-color: rgba(224, 100, 120, 0.55);
  color: #FFF5F7;
  font-weight: 600;
}
.sm-check {
  width: 20px;
  height: 20px;
  border-radius: 50%;
  border: 1px solid rgba(255, 255, 255, 0.25);
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 11px;
  color: #FFFFFF;
  flex-shrink: 0;
}
.sm-check-on {
  background: #C4253D;
  border-color: #E06478;
}
.sm-thumb {
  width: 40px;
  height: 40px;
  border-radius: 10px;
  overflow: hidden;
  background: rgba(255, 255, 255, 0.05);
  border: 0.5px solid rgba(255, 255, 255, 0.08);
  display: flex;
  align-items: center;
  justify-content: center;
}
.sm-thumb-img {
  width: 40px;
  height: 40px;
}
.sm-thumb-ch {
  font-size: 14px;
  color: #8E95A8;
  font-weight: 500;
}
.sm-tag-silver {
  padding: 1px 6px;
  border-radius: 6px;
  background: rgba(207, 214, 230, 0.14);
  color: #DCE1EC;
  font-size: 9.5px;
}
.sm-tag-combo {
  padding: 1px 6px;
  border-radius: 6px;
  background: rgba(196, 37, 61, 0.24);
  border: 0.5px solid rgba(224, 100, 120, 0.45);
  color: #FFF5F7;
  font-size: 9.5px;
  font-weight: 600;
}
.sm-add-combo {
  background: rgba(207, 214, 230, 0.12);
  border: 0.5px solid rgba(229, 232, 240, 0.26);
  color: #E5E8F0;
}
.sm-type-pill {
  padding: 4px 10px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.04);
  border: 0.5px solid rgba(255, 255, 255, 0.08);
  color: #8E95A8;
  font-size: 10.5px;
}
.sm-type-pill-on {
  background: rgba(207, 214, 230, 0.16);
  border-color: rgba(229, 232, 240, 0.45);
  color: #FFFFFF;
  font-weight: 600;
}
.sm-binp {
  height: 34px;
  padding: 0 10px;
  border-radius: 10px;
  background: #08080C;
  border: 0.5px solid rgba(255, 255, 255, 0.12);
  font-size: 12px;
  color: #F4F6FA;
  box-sizing: border-box;
}
.sm-batch-bar {
  position: absolute;
  left: 0;
  right: 0;
  bottom: 0;
  padding: 10px 18px 14px;
  background: #12121A;
  border-top: 0.5px solid rgba(255, 255, 255, 0.12);
  display: flex;
  align-items: center;
  justify-content: space-between;
  z-index: 30;
}
.sm-mask {
  position: absolute;
  inset: 0;
  z-index: 35;
  display: flex;
  flex-direction: column;
  justify-content: flex-end;
}
.sm-sheet {
  border-radius: 26px 26px 0 0;
  background: #0F0F15;
  border-top: 0.5px solid rgba(255, 255, 255, 0.12);
  padding: 16px 18px 14px;
}
.sm-bchip {
  padding: 6px 12px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.05);
  border: 0.5px solid rgba(255, 255, 255, 0.10);
  color: #B4BACB;
  font-size: 11px;
}
.sm-bchip-on {
  background: rgba(207, 214, 230, 0.22);
  border-color: rgba(229, 232, 240, 0.55);
  color: #FFFFFF;
  font-weight: 600;
}
.sm-bchip-red {
  background: rgba(196, 37, 61, 0.26);
  border-color: rgba(224, 100, 120, 0.55);
  color: #FFF5F7;
  font-weight: 600;
}
.sm-days-pill {
  display: flex;
  align-items: center;
  gap: 4px;
  padding: 2px 9px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.05);
  border: 0.5px solid rgba(255, 255, 255, 0.14);
}
.sm-days-pill-on {
  background: rgba(207, 214, 230, 0.16);
  border-color: rgba(229, 232, 240, 0.55);
}
.sm-tri-row {
  padding: 8px 10px;
  border-radius: 12px;
  background: rgba(255, 255, 255, 0.035);
  border: 0.5px solid rgba(255, 255, 255, 0.08);
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.sm-tri {
  padding: 3px 8px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.05);
  color: #8E95A8;
  font-size: 10px;
}
</style>
