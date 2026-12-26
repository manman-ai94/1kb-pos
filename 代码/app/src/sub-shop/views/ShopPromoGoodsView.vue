<script setup lang="ts">
// 1.1.2 #10a-d：促销品独立管理模块
// - 筛选全部 / 已设促销品 / 未设促销品，支持批量勾选商品
// - 批量设为/取消促销品、批量选择促销员、批量设置促销提成（固定额 / 比例 / 固定+比例）
// - 另设独立按钮「批量设服务员单品提成」（仅店主可见，不改双轨：服务员照拿，促销员另算）
defineOptions({ options: { virtualHost: true } })
import { computed, ref } from 'vue'
import { state as coreState, fmt, showToast } from '../../v62/core'
import { closeShopScreen } from '../../v62/shopBridge'
import { openShopScreen } from '../../v62/logic/shop63'
import { live, shopBatchPromoDrinks, shopBatchUpdateDrinks, shopIsOwner, shopPerfOn } from '../shopLive'

const state = coreState as any
const shop = computed<any>(() => state.shop || {})
const all = computed<any[]>(() => (shop.value.products || []).filter((p: any) => !p.off))
const cats = computed<any[]>(() => shop.value.cats || [])
const activeStaffs = computed<any[]>(() => {
  const raw: any[] = shop.value.staffs || []
  const chosenSet = new Set(pStaffIds.value.map((x) => Number(x)))
  return raw.filter((u: any) => u.active !== false || chosenSet.has(Number(u.id)))
})

const filterMode = ref<number>(0) // 0 全部 / 1 促销品 / 2 普通品
const catId = ref<number>(0)
const searchKw = ref<string>('')
const pickedIds = ref<number[]>([])

// 弹层：promo 批量促销配置 | waiter 批量服务员单品提成
const sheetKind = ref<'' | 'promo' | 'waiter'>('')

// 促销配置表单
const pIsPromo = ref<boolean>(true)
const pEditStaff = ref<boolean>(true)
const pEditComm = ref<boolean>(true)
const pStaffIds = ref<number[]>([])
const pCommMode = ref<number>(1) // 0 不计 / 1 固定额 / 2 比例 / 3 固定+比例
const pAmtYuan = ref<string>('')
const pRatePct = ref<string>('')

// 服务员单品提成批量表单（#10d）
const canEditWaiterComm = computed(() => shopIsOwner() && shopPerfOn())
const wCommMode = ref<number>(1) // 0 跟随全店 / 1 固定 / 2 比例
const wAmtYuan = ref<string>('')
const wRatePct = ref<string>('5')

const val = (e: any) => String((e && e.detail && e.detail.value) || '')

const staffNameMap = computed<Record<number, string>>(() => {
  const m: Record<number, string> = {}
  ;(shop.value.staffs || []).forEach((u: any) => {
    m[Number(u.id)] = u.name || ''
  })
  return m
})

const promoCount = computed(() => all.value.filter((p: any) => !!p.isPromoItem).length)

const list = computed<any[]>(() => {
  const q = searchKw.value.trim().toLowerCase()
  return all.value.filter((p: any) => {
    if (filterMode.value === 1 && !p.isPromoItem) return false
    if (filterMode.value === 2 && p.isPromoItem) return false
    if (catId.value !== 0 && Number(p.catId) !== catId.value) return false
    if (q && !String(p.name || '').toLowerCase().includes(q)) return false
    return true
  })
})

function isPicked(id: number): boolean {
  return pickedIds.value.includes(Number(id))
}

function togglePick(id: number) {
  const n = Number(id)
  if (pickedIds.value.includes(n)) {
    pickedIds.value = pickedIds.value.filter((x) => x !== n)
  } else {
    pickedIds.value = [...pickedIds.value, n]
  }
}

function togglePickAllVisible() {
  const visIds = list.value.map((p: any) => Number(p.id))
  if (!visIds.length) return
  const allIn = visIds.every((id) => pickedIds.value.includes(id))
  if (allIn) {
    const drop = new Set(visIds)
    pickedIds.value = pickedIds.value.filter((id) => !drop.has(id))
  } else {
    const set = new Set(pickedIds.value)
    visIds.forEach((id) => set.add(id))
    pickedIds.value = Array.from(set)
  }
}

function promoStaffNames(p: any): string {
  const ids: number[] = Array.isArray(p.promoStaffIds) ? p.promoStaffIds : []
  if (!ids.length) return '全店在职员工可选'
  const names = ids.map((id) => staffNameMap.value[Number(id)] || `#${id}`)
  return names.length > 3 ? `${names.slice(0, 3).join('、')} 等${names.length}人` : names.join('、')
}

function promoRuleLabel(p: any): string {
  const mode = Number(p.promoCommMode || 0)
  const amt = Number(p.promoCommAmount || 0)
  const bp = Number(p.promoCommRateBp || 0)
  if (mode === 1) return `固定 ¥${(amt / 100).toFixed(2).replace(/\.00$/, '')}/份`
  if (mode === 2) return `比例 ${(bp / 100).toFixed(2).replace(/\.?0+$/, '')}%`
  if (mode === 3) return `固定 ¥${(amt / 100).toFixed(2).replace(/\.00$/, '')} + ${(bp / 100).toFixed(2).replace(/\.?0+$/, '')}%`
  return '暂未设促销提成'
}

function waiterRuleLabel(p: any): string {
  const mode = Number(p.commissionMode || 0)
  if (mode === 1 && p.commissionAmount != null) return `服务员定提 ¥${(Number(p.commissionAmount) / 100).toFixed(2).replace(/\.00$/, '')}`
  if (mode === 2 && p.commissionRateBp != null) return `服务员比例 ${(Number(p.commissionRateBp) / 100).toFixed(1).replace(/\.0$/, '')}%`
  return ''
}

function openPromoSheet() {
  if (!pickedIds.value.length) {
    showToast('请先勾选至少 1 款商品', true)
    return
  }
  pIsPromo.value = true
  // Helium R2/R3 P1：多选(≥2款)默认「保持原名单 + 保持原提成」，防批量操作误清已有配置；单选默认开启设为促销品，免额外点一次
  pEditStaff.value = pickedIds.value.length <= 1
  pEditComm.value = pickedIds.value.length <= 1
  if (pickedIds.value.length === 1) {
    const one = all.value.find((x: any) => Number(x.id) === pickedIds.value[0])
    if (one) {
      pStaffIds.value = Array.isArray(one.promoStaffIds) ? [...one.promoStaffIds] : []
      pCommMode.value = one.promoCommMode != null ? Number(one.promoCommMode) : 1
      pAmtYuan.value = one.promoCommAmount != null ? String(Number(one.promoCommAmount) / 100) : ''
      pRatePct.value = one.promoCommRateBp != null ? String(Number(one.promoCommRateBp) / 100) : ''
    }
  } else {
    pStaffIds.value = []
    pCommMode.value = 1
    pAmtYuan.value = ''
    pRatePct.value = ''
  }
  sheetKind.value = 'promo'
}

function openWaiterCommSheet() {
  if (!pickedIds.value.length) {
    showToast('请先勾选至少 1 款商品', true)
    return
  }
  wCommMode.value = 1
  wAmtYuan.value = ''
  wRatePct.value = '5'
  sheetKind.value = 'waiter'
}

function toggleStaff(uid: number) {
  const n = Number(uid)
  if (pStaffIds.value.includes(n)) pStaffIds.value = pStaffIds.value.filter((x) => x !== n)
  else pStaffIds.value = [...pStaffIds.value, n]
}

async function submitPromoBatch() {
  if (!pickedIds.value.length) return
  if (!pIsPromo.value) {
    const ok = await shopBatchPromoDrinks({
      productIds: [...pickedIds.value],
      isPromoItem: false,
    })
    if (ok) {
      sheetKind.value = ''
      pickedIds.value = []
    }
    return
  }
  if (pEditStaff.value && !shop.value.staffReady) {
    showToast('员工名单加载失败，请刷新后重试', true)
    return
  }
  let amtFen = 0
  let rateBp = 0
  const editComm = canEditWaiterComm.value && pEditComm.value
  if (editComm && (pCommMode.value === 1 || pCommMode.value === 3)) {
    const raw = pAmtYuan.value.trim()
    if (!/^\d+(\.\d{1,2})?$/.test(raw)) {
      showToast('请填写正确的固定提成金额（元）', true)
      return
    }
    amtFen = Math.round(Number(raw) * 100)
    if (amtFen < 0 || amtFen > 1000000) {
      showToast('固定提成范围 0–10000 元', true)
      return
    }
  }
  if (editComm && (pCommMode.value === 2 || pCommMode.value === 3)) {
    const raw = pRatePct.value.trim()
    const pct = Number(raw)
    if (!/^\d+(\.\d{1,2})?$/.test(raw) || !Number.isFinite(pct) || pct < 0 || pct > 50) {
      showToast('提成比例须在 0%–50% 之间', true)
      return
    }
    rateBp = Math.round(pct * 100)
  }
  const ok = await shopBatchPromoDrinks({
    productIds: [...pickedIds.value],
    isPromoItem: true,
    promoStaffIds: pEditStaff.value ? [...pStaffIds.value] : undefined,
    promoCommMode: editComm ? pCommMode.value : undefined,
    promoCommAmount: editComm ? amtFen : undefined,
    promoCommRateBp: editComm ? rateBp : undefined,
  })
  if (ok) {
    sheetKind.value = ''
    pickedIds.value = []
  }
}

async function submitWaiterCommBatch() {
  if (!pickedIds.value.length) return
  const payload: any = { productIds: [...pickedIds.value], commissionMode: wCommMode.value }
  if (wCommMode.value === 1) {
    const raw = wAmtYuan.value.trim()
    if (!/^\d+(\.\d{1,2})?$/.test(raw)) {
      showToast('请填正确的服务员固定提成金额', true)
      return
    }
    const fenVal = Math.round(Number(raw) * 100)
    if (fenVal < 0 || fenVal > 1000000) {
      showToast('固定提成范围 0–10000 元', true)
      return
    }
    payload.commissionAmount = fenVal
  } else if (wCommMode.value === 2) {
    const raw = wRatePct.value.trim()
    const pct = Number(raw)
    const bp = Math.round(pct * 100)
    if (!/^\d+(\.\d{1,2})?$/.test(raw) || !Number.isFinite(pct) || bp < 0 || bp > 5000 || bp % 50 !== 0) {
      showToast('服务员提成比例填 0%–50%，步长 0.5%', true)
      return
    }
    payload.commissionRateBp = bp
  }
  const ok = await shopBatchUpdateDrinks(payload)
  if (ok) {
    sheetKind.value = ''
    pickedIds.value = []
  }
}
</script>

<template>
  <view v-if="live.on" class="flex-1 flex flex-col overflow-hidden fade-in" data-qa="shop-promo-goods-view">
    <view class="k63-sub-head" style="padding-right:var(--cap-right, 112px);">
      <view class="flex items-center justify-between gap-2 w-full">
        <view class="flex items-center gap-2 min-w-0 flex-1">
          <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs shrink-0 text-center" data-qa="shop-promo-back" @click="closeShopScreen()">‹</view>
          <view class="min-w-0">
            <view class="text-sm font-semibold text-[#F4F6FA] truncate">促销品管理</view>
            <view class="text-[10px] text-[#8E95A8]">已设 {{ promoCount }} 款促销品 · 双轨提成（服务员原提成照拿）</view>
          </view>
        </view>
      </view>
    </view>

    <!-- 搜索 + 状态筛选 + 全选本类 -->
    <view class="px-4 pb-2 space-y-2 shrink-0">
      <view class="flex items-center gap-2 px-3 py-1.5 rounded-xl bg-[#0B0B10] border border-white/[0.1]">
        <input
          type="text"
          :value="searchKw"
          placeholder="搜索商品名称"
          placeholder-style="color:#6E7488"
          class="flex-1 text-xs text-[#F4F6FA]"
          @input="searchKw = val($event)"
        />
        <view v-if="searchKw" class="text-xs text-[#8E95A8] px-1" @click="searchKw = ''">✕</view>
      </view>
      <view class="flex items-center justify-between gap-2">
        <view class="flex items-center gap-1.5">
          <view class="sp-pill" :class="filterMode === 0 ? 'sp-pill-on' : ''" @click="filterMode = 0">全部 {{ all.length }}</view>
          <view class="sp-pill" :class="filterMode === 1 ? 'sp-pill-on' : ''" @click="filterMode = 1">促销品 {{ promoCount }}</view>
          <view class="sp-pill" :class="filterMode === 2 ? 'sp-pill-on' : ''" @click="filterMode = 2">普通品</view>
        </view>
        <view class="as-btn sp-pickall" data-qa="shop-promo-pick-all" @click="togglePickAllVisible()">全选本类</view>
      </view>
    </view>

    <!-- 左分类右商品多选列表 -->
    <view class="flex-1 flex overflow-hidden" style="height:0;min-height:0;">
      <scroll-view scroll-y enhanced :show-scrollbar="false" class="no-scrollbar shrink-0" style="width:76px;height:100%;border-right:1px solid rgba(255,255,255,0.07);">
        <view class="space-y-1" style="padding:4px 6px 96px 8px;">
          <view
            class="px-1.5 py-2.5 rounded-lg text-[11px] truncate text-center"
            :class="catId === 0 ? 'btn-silver font-semibold' : 'text-[#9DA4B8]'"
            @click="catId = 0"
          >全部</view>
          <view
            v-for="c in cats"
            :key="c.id"
            class="px-1.5 py-2.5 rounded-lg text-[11px] truncate text-center"
            :class="catId === c.id ? 'btn-silver font-semibold' : 'text-[#9DA4B8]'"
            @click="catId = Number(c.id)"
          >{{ c.name }}</view>
        </view>
      </scroll-view>

      <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="height:100%;min-width:0;">
        <view class="px-3 space-y-2" style="padding-bottom:100px;">
          <view v-if="!list.length" class="py-12 text-center text-xs text-[#6A6E80]">当前筛选下暂无在售商品</view>
          <view
            v-for="p in list"
            :key="p.id"
            class="sp-card"
            :class="isPicked(p.id) ? 'sp-card-picked' : ''"
            :data-qa="'shop-promo-item-' + p.id"
            @click="togglePick(p.id)"
          >
            <view class="flex items-start gap-2.5">
              <view class="sp-chk" :class="isPicked(p.id) ? 'sp-chk-on' : ''">{{ isPicked(p.id) ? '✓' : '' }}</view>
              <view class="min-w-0 flex-1">
                <view class="flex items-center justify-between gap-2">
                  <view class="flex items-center gap-1.5 min-w-0">
                    <text v-if="p.isPromoItem" class="sp-tag-crimson shrink-0">促销</text>
                    <text class="text-xs font-semibold text-[#F4F6FA] truncate">{{ p.name }}</text>
                  </view>
                  <text class="text-xs font-mono-num text-[#CFD6E6] shrink-0">{{ fmt(p.price) }}</text>
                </view>
                <view v-if="p.isPromoItem" class="mt-1 space-y-1">
                  <view class="text-[10.5px] text-[#CFD6E6]">促销提成：{{ promoRuleLabel(p) }}</view>
                  <view class="text-[10px] text-[#8E95A8]">促销员：{{ promoStaffNames(p) }}</view>
                </view>
                <view v-else class="text-[10px] text-[#6A6E80] mt-1">未开启促销品（勾选后点下方批量设置）</view>
                <view v-if="waiterRuleLabel(p)" class="text-[10px] text-[#8E95A8] mt-0.5">{{ waiterRuleLabel(p) }}</view>
              </view>
            </view>
          </view>
        </view>
      </scroll-view>
    </view>

    <!-- 底部批量操作栏 -->
    <view class="sp-foot k64-safe-b">
      <view class="flex items-center justify-between gap-2 mb-2">
        <text class="text-[11px] text-[#8E95A8]">已选 <text class="text-[#F4F6FA] font-mono-num font-semibold">{{ pickedIds.length }}</text> 款商品</text>
        <text v-if="pickedIds.length" class="text-[11px] text-[#8E95A8]" @click="pickedIds = []">清空勾选</text>
      </view>
      <view class="flex items-center gap-2">
        <view
          class="as-btn flex-1 py-2.5 rounded-full btn-vapor text-xs font-semibold text-center"
          data-qa="shop-promo-batch-btn"
          @click="openPromoSheet()"
        >批量设促销与提成</view>
        <view
          v-if="canEditWaiterComm"
          class="as-btn px-3.5 py-2.5 rounded-full btn-dark text-xs text-[#CFD6E6] text-center shrink-0"
          data-qa="shop-promo-waiter-comm-btn"
          @click="openWaiterCommSheet()"
        >服务员单品提成</view>
      </view>
    </view>

    <!-- 弹层 1：批量促销品 / 促销员 / 促销提成 -->
    <view v-if="sheetKind === 'promo'" class="sp-mask" @click="sheetKind = ''">
      <view class="sp-modal" data-qa="shop-promo-batch-modal" @click.stop>
        <view class="flex items-center justify-between">
          <text class="text-sm font-semibold text-[#F4F6FA]">批量设置促销品（已选 {{ pickedIds.length }} 款）</text>
          <view class="text-xs text-[#8E95A8] px-2 py-1" @click="sheetKind = ''">✕</view>
        </view>
        <scroll-view scroll-y enhanced :show-scrollbar="false" style="max-height:66vh;margin-top:12px;" class="no-scrollbar">
          <view class="space-y-3 pb-2">
            <view class="sp-row">
              <view>
                <view class="text-xs text-[#F4F6FA]">设为促销品</view>
                <view class="text-[10px] text-[#6A6E80]">开启后点单可选促销员，与服务员提成双轨并行</view>
              </view>
              <view class="as-btn sp-tog" :class="pIsPromo ? 'sp-tog-on' : ''" @click="pIsPromo = !pIsPromo">{{ pIsPromo ? '开启' : '取消' }}</view>
            </view>

            <template v-if="pIsPromo">
              <view class="space-y-1.5">
                <view class="flex items-center justify-between">
                  <text class="text-[11px] text-[#8E95A8]">可选促销员（留空=全店在职员工可选）</text>
                  <text class="text-[10.5px] text-[#CFD6E6]" @click="pEditStaff = !pEditStaff">{{ pEditStaff ? '本次覆盖名单' : '保持原名单' }}</text>
                </view>
                <view v-if="pEditStaff" class="flex flex-wrap gap-1.5">
                  <view
                    v-for="st in activeStaffs"
                    :key="st.id"
                    class="as-btn sp-chip"
                    :class="pStaffIds.includes(Number(st.id)) ? 'sp-chip-on' : ''"
                    :data-qa="'shop-promo-staff-' + st.id"
                    @click="toggleStaff(Number(st.id))"
                  >{{ st.name }}{{ st.active === false ? '(已停用)' : '' }}</view>
                  <view v-if="!activeStaffs.length" class="text-[11px] text-[#6A6E80]">暂无在职员工</view>
                </view>
              </view>

              <view v-if="canEditWaiterComm" class="space-y-2">
                <view class="flex items-center justify-between gap-2">
                  <text class="text-[11px] text-[#8E95A8]">促销提成方式（仅店主可设）</text>
                  <text class="text-[10.5px] text-[#CFD6E6] shrink-0" @click="pEditComm = !pEditComm">{{ pEditComm ? '本次覆盖提成' : '保持原提成' }}</text>
                </view>
                <template v-if="pEditComm">
                  <view class="grid grid-cols-4 gap-1.5">
                    <view class="as-btn sp-seg" :class="pCommMode === 0 ? 'sp-seg-on' : ''" @click="pCommMode = 0">不计</view>
                    <view class="as-btn sp-seg" :class="pCommMode === 1 ? 'sp-seg-on' : ''" @click="pCommMode = 1">固定额</view>
                    <view class="as-btn sp-seg" :class="pCommMode === 2 ? 'sp-seg-on' : ''" @click="pCommMode = 2">比例%</view>
                    <view class="as-btn sp-seg" :class="pCommMode === 3 ? 'sp-seg-on' : ''" @click="pCommMode = 3">额+比例</view>
                  </view>
                  <view v-if="pCommMode === 1 || pCommMode === 3" class="flex items-center gap-2">
                    <input
                      type="digit"
                      :value="pAmtYuan"
                      placeholder="每份固定促销提成（元）"
                      placeholder-style="color:#6A6E80"
                      class="sp-inp font-mono-num flex-1"
                      data-qa="shop-promo-amt-input"
                      @input="pAmtYuan = val($event)"
                    />
                    <text class="text-[11px] text-[#8E95A8] shrink-0">元 / 份</text>
                  </view>
                  <view v-if="pCommMode === 2 || pCommMode === 3" class="flex items-center gap-2">
                    <input
                      type="digit"
                      :value="pRatePct"
                      placeholder="按实收比例（0–50）"
                      placeholder-style="color:#6A6E80"
                      class="sp-inp font-mono-num flex-1"
                      data-qa="shop-promo-rate-input"
                      @input="pRatePct = val($event)"
                    />
                    <text class="text-[11px] text-[#8E95A8] shrink-0">%</text>
                  </view>
                </template>
              </view>
              <view v-else class="text-[10.5px] text-[#6A6E80]">促销提成额与比例仅店主可修改，本次保存仅更新促销品标记与促销员名单。</view>
            </template>
          </view>
        </scroll-view>
        <view style="margin-top:12px;">
          <view class="as-btn w-full py-2.5 rounded-full btn-vapor text-xs font-semibold text-center" data-qa="shop-promo-save-btn" @click="submitPromoBatch()">
            保存至所选 {{ pickedIds.length }} 款商品
          </view>
        </view>
      </view>
    </view>

    <!-- 弹层 2：批量设置服务员单品提成（#10d） -->
    <view v-if="sheetKind === 'waiter'" class="sp-mask" @click="sheetKind = ''">
      <view class="sp-modal" data-qa="shop-waiter-comm-modal" @click.stop>
        <view class="flex items-center justify-between">
          <text class="text-sm font-semibold text-[#F4F6FA]">批量设服务员单品提成（{{ pickedIds.length }} 款）</text>
          <view class="text-xs text-[#8E95A8] px-2 py-1" @click="sheetKind = ''">✕</view>
        </view>
        <view class="text-[10.5px] text-[#8E95A8] mt-1.5">自动生成新版提成规则，不影响历史已结账单，且与促销员提成双轨独立。</view>
        <view
          v-if="shop.rule && !shop.rule.effectiveFrom"
          class="mt-2.5 px-3 py-2 rounded-xl bg-[#C4253D]/15 border border-[#C4253D]/35 flex items-center justify-between gap-2"
          data-qa="shop-promo-rule-uninit"
        >
          <text class="text-[10.5px] text-[#E06478]">全店提成规则尚未初始化</text>
          <view class="as-btn px-2.5 py-1 rounded-full btn-vapor text-[10.5px] font-medium shrink-0" @click="sheetKind = ''; openShopScreen('rules', { mode: 'comm' })">去初始化 ›</view>
        </view>
        <view class="space-y-2.5" style="margin-top:12px;">
          <view class="grid grid-cols-3 gap-2">
            <view class="as-btn sp-seg" :class="wCommMode === 0 ? 'sp-seg-on' : ''" @click="wCommMode = 0">跟随全店</view>
            <view class="as-btn sp-seg" :class="wCommMode === 1 ? 'sp-seg-on' : ''" @click="wCommMode = 1">固定(元)</view>
            <view class="as-btn sp-seg" :class="wCommMode === 2 ? 'sp-seg-on' : ''" @click="wCommMode = 2">比例(%)</view>
          </view>
          <view v-if="wCommMode === 1" class="flex items-center gap-2">
            <input
              type="digit"
              :value="wAmtYuan"
              placeholder="每份固定提成（元，0=不提成）"
              placeholder-style="color:#6A6E80"
              class="sp-inp font-mono-num flex-1"
              @input="wAmtYuan = val($event)"
            />
            <text class="text-[11px] text-[#8E95A8] shrink-0">元 / 份</text>
          </view>
          <view v-if="wCommMode === 2" class="flex items-center gap-2">
            <input
              type="digit"
              :value="wRatePct"
              placeholder="按实收比例（0–50，步长 0.5）"
              placeholder-style="color:#6A6E80"
              class="sp-inp font-mono-num flex-1"
              @input="wRatePct = val($event)"
            />
            <text class="text-[11px] text-[#8E95A8] shrink-0">%</text>
          </view>
        </view>
        <view style="margin-top:16px;">
          <view class="as-btn w-full py-2.5 rounded-full btn-vapor text-xs font-semibold text-center" @click="submitWaiterCommBatch()">
            确认批量写入提成规则
          </view>
        </view>
      </view>
    </view>
  </view>
</template>

<style scoped>
.sp-pill {
  padding: 5px 10px;
  border-radius: 999px;
  font-size: 11px;
  color: #8E95A8;
  background: rgba(255, 255, 255, 0.05);
  border: 1px solid rgba(255, 255, 255, 0.08);
}
.sp-pill-on {
  color: #0B0B10;
  background: #CFD6E6;
  border-color: #CFD6E6;
  font-weight: 600;
}
.sp-pickall {
  padding: 5px 10px;
  border-radius: 999px;
  font-size: 11px;
  color: #CFD6E6;
  background: rgba(255, 255, 255, 0.07);
  border: 1px solid rgba(255, 255, 255, 0.14);
}
.sp-card {
  padding: 11px 12px;
  border-radius: 14px;
  background: rgba(18, 18, 25, 0.9);
  border: 1px solid rgba(255, 255, 255, 0.07);
}
.sp-card-picked {
  border-color: rgba(207, 214, 230, 0.42);
  background: rgba(207, 214, 230, 0.07);
}
.sp-chk {
  width: 18px;
  height: 18px;
  border-radius: 6px;
  border: 1px solid rgba(255, 255, 255, 0.24);
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 11px;
  color: #0B0B10;
  margin-top: 1px;
  flex-shrink: 0;
}
.sp-chk-on {
  background: #CFD6E6;
  border-color: #CFD6E6;
  font-weight: 700;
}
.sp-tag-crimson {
  padding: 1px 6px;
  border-radius: 999px;
  font-size: 9.5px;
  color: #F4F6FA;
  background: #C4253D;
}
.sp-foot {
  padding: 10px 16px 14px;
  background: rgba(12, 12, 18, 0.96);
  border-top: 1px solid rgba(255, 255, 255, 0.08);
}
.sp-mask {
  position: fixed;
  inset: 0;
  z-index: 80;
  background: rgba(0, 0, 0, 0.78);
  display: flex;
  align-items: flex-end;
  justify-content: center;
}
.sp-modal {
  width: 100%;
  max-width: 480px;
  padding: 18px 18px max(28px, env(safe-area-inset-bottom));
  border-top-left-radius: 24px;
  border-top-right-radius: 24px;
  background: #101016;
  border-top: 1px solid rgba(255, 255, 255, 0.12);
}
.sp-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 10px 12px;
  border-radius: 12px;
  background: rgba(255, 255, 255, 0.03);
  border: 1px solid rgba(255, 255, 255, 0.07);
}
.sp-tog {
  padding: 4px 12px;
  border-radius: 999px;
  font-size: 11px;
  color: #8E95A8;
  background: rgba(255, 255, 255, 0.06);
  border: 1px solid rgba(255, 255, 255, 0.1);
}
.sp-tog-on {
  color: #0B0B10;
  background: #CFD6E6;
  border-color: #CFD6E6;
  font-weight: 600;
}
.sp-chip {
  padding: 6px 12px;
  border-radius: 999px;
  font-size: 11px;
  color: #9DA4B8;
  background: rgba(255, 255, 255, 0.05);
  border: 1px solid rgba(255, 255, 255, 0.09);
}
.sp-chip-on {
  color: #0B0B10;
  background: #CFD6E6;
  border-color: #CFD6E6;
  font-weight: 600;
}
.sp-seg {
  padding: 7px 6px;
  border-radius: 10px;
  font-size: 11px;
  text-align: center;
  color: #9DA4B8;
  background: rgba(255, 255, 255, 0.05);
  border: 1px solid rgba(255, 255, 255, 0.08);
}
.sp-seg-on {
  color: #0B0B10;
  background: #CFD6E6;
  border-color: #CFD6E6;
  font-weight: 600;
}
.sp-inp {
  height: 36px;
  padding: 0 12px;
  border-radius: 10px;
  background: #0B0B10;
  border: 1px solid rgba(255, 255, 255, 0.12);
  color: #F4F6FA;
  font-size: 12.5px;
  box-sizing: border-box;
}
</style>
