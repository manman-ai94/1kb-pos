<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 0.7.0 #10 点单规格与数量弹窗：去掉「下单先挂起」，改为顶部商品图片展示 + 规格选择 + 数量选择
import { computed, ref, watch } from 'vue'
import { state as coreState, tmp as coreTmp, fmt, closeOverlay, showToast } from '../core'
import { img } from '@/utils/format'
import { quickAddDraft } from '../logic/ordering'

const props = defineProps<{ menuId: string }>()
const state = coreState as any
const tmp = coreTmp as any

const m = computed<any>(() => state.menu.find((x: any) => x.id === props.menuId))
const picUrls = computed<string[]>(() => {
  if (!m.value) return []
  const arr: string[] = Array.isArray(m.value.picUrls) && m.value.picUrls.length
    ? m.value.picUrls.map((u: string) => (u ? img(u) : '')).filter(Boolean)
    : []
  if (arr.length) return arr
  const raw = m.value.picUrl || m.value.image || ''
  return raw ? [img(raw)] : []
})
const picUrl = computed(() => picUrls.value[0] || '')
const heroIdx = ref<number>(0)
function onHeroChange(e: any) {
  heroIdx.value = Number(e && e.detail && e.detail.current) || 0
}
const artClass = computed(() => {
  const k = m.value && m.value.tone ? (Number(m.value.tone) % 5) : 0
  if (k === 1) return 'k63-ord-art-1'
  if (k === 2) return 'k63-ord-art-2'
  if (k === 3) return 'k63-ord-art-3'
  if (k === 4) return 'k63-ord-art-4'
  return 'k63-ord-art-0'
})
const skus = computed<any[]>(() => {
  const list: any[] = m.value && Array.isArray(m.value._skus) ? m.value._skus : []
  if (state.orderingMode === 'gift' || state.orderingMode === 'store') return list
  return list.filter((s: any) => s.sellable !== false)
})
const recipes = computed<any[]>(() => (m.value && Array.isArray(m.value._recipes) ? m.value._recipes : []))
// 1.0.5 Batch 4B：店内商品套餐与换品组选择
const isCombo = computed<boolean>(() => !!(m.value && m.value.isCombo))
// 1.1.2 #10：促销品点单选择促销员（仅普通点单模式；1人名单自动预选，随时可切「不指定」）
const isPromoOrder = computed<boolean>(() => !!(m.value && m.value.isPromoItem && (!state.orderingMode || state.orderingMode === 'order')))
const promoterChoices = computed<{ id: number; name: string }[]>(() => {
  if (!isPromoOrder.value) return []
  const allOps: { id: number; name: string }[] = Array.isArray(state.promoterOptions) && state.promoterOptions.length
    ? state.promoterOptions
    : (Array.isArray(state.staffOptions) ? state.staffOptions : [])
  const allowed: number[] = Array.isArray(m.value && m.value.promoStaffIds) ? m.value.promoStaffIds : []
  if (allowed.length > 0) {
    const allowSet = new Set(allowed.map((x) => Number(x)))
    return allOps.filter((st) => allowSet.has(Number(st.id)))
  }
  return allOps
})
const pickedPromoterId = ref<number>(0)
function initDefaultPromoter() {
  if (isPromoOrder.value && promoterChoices.value.length === 1) {
    pickedPromoterId.value = Number(promoterChoices.value[0].id)
  } else {
    pickedPromoterId.value = 0
  }
}
const pickedPromoterName = computed<string>(() => {
  if (!pickedPromoterId.value) return ''
  const hit = promoterChoices.value.find((x) => Number(x.id) === Number(pickedPromoterId.value))
  return hit ? hit.name : ''
})
const comboGroups = computed<any[]>(() => (m.value && Array.isArray(m.value._comboGroups) ? m.value._comboGroups : []))
const fixedGroups = computed<any[]>(() => comboGroups.value.filter((g: any) => Number(g.groupType) === 1))
const fixedUsedBySku = computed<Record<number, number>>(() => {
  const map: Record<number, number> = {}
  fixedGroups.value.forEach((g: any) => {
    ;(g.items || []).forEach((it: any) => {
      const sid = Number(it.skuId || 0)
      if (sid > 0) map[sid] = (map[sid] || 0) + Math.max(1, Number(it.qty || 1))
    })
  })
  return map
})
const swapGroups = computed<any[]>(() => comboGroups.value.filter((g: any) => Number(g.groupType) === 2 || Number(g.groupType) === 3))
const fixedSummary = computed<string>(() => {
  const parts: string[] = []
  fixedGroups.value.forEach((g: any) => {
    ;(g.items || []).forEach((it: any) => {
      const sk = it.skuName && it.skuName !== '份' ? `(${it.skuName})` : ''
      parts.push(`${it.productName || ''}${sk}×${it.qty || 1}`)
    })
  })
  return parts.join('、')
})
const swapPicked = ref<Record<number, Record<number, number>>>({})

function initComboPicks() {
  const next: Record<number, Record<number, number>> = {}
  swapGroups.value.forEach((g: any) => {
    const gid = Number(g.id)
    const pickQty = Math.max(1, Number(g.pickQty) || 1)
    const items: any[] = Array.isArray(g.items) ? g.items : []
    const gMap: Record<number, number> = {}
    if (Number(g.groupType) === 3) {
      // 1.0.14 单选组：仅预选在售默认项，默认项估清时不静默替选，留空让服务员一键选替代品
      items.forEach((it: any) => {
        const q = Math.max(1, Number(it.qty || 1))
        if (it.isDefault && !it.soldOut && (it.remainQty == null || Number(it.remainQty) >= q)) {
          gMap[Number(it.skuId)] = q
        }
      })
      next[gid] = gMap
      return
    }
    const defItems = items.filter((it: any) => Number(it.qty) > 0)
    const defOk = defItems.length > 0
      && defItems.every((it: any) => !it.soldOut && (it.remainQty == null || Number(it.remainQty) >= Number(it.qty)))
      && defItems.reduce((s: number, it: any) => s + Number(it.qty || 0), 0) === pickQty
    if (defOk) {
      defItems.forEach((it: any) => { gMap[Number(it.skuId)] = Number(it.qty) })
    } else {
      let left = pickQty
      for (const it of items) {
        if (left <= 0 || it.soldOut) continue
        const cap = it.remainQty != null ? Math.max(0, Number(it.remainQty)) : left
        const take = Math.min(left, cap)
        if (take > 0) {
          gMap[Number(it.skuId)] = take
          left -= take
        }
      }
    }
    next[gid] = gMap
  })
  swapPicked.value = next
}

function swapItemQty(gid: number, skuId: number): number {
  const gm = swapPicked.value[gid]
  return gm ? Number(gm[skuId] || 0) : 0
}
function swapGroupSum(gid: number): number {
  const gm = swapPicked.value[gid]
  if (!gm) return 0
  return Object.values(gm).reduce((s, n) => s + (Number(n) || 0), 0)
}
function pickGroupCount(gid: number): number {
  const gm = swapPicked.value[gid]
  if (!gm) return 0
  return Object.values(gm).filter((n) => Number(n) > 0).length
}
function togglePickKindItem(g: any, it: any) {
  if (it.soldOut) return
  const gid = Number(g.id)
  const sid = Number(it.skuId)
  const itemQty = Math.max(1, Number(it.qty || 1))
  const pickKinds = Math.max(1, Number(g.pickQty) || 1)
  const curGm = swapPicked.value[gid] || {}
  const turningOn = pickKinds === 1 ? !(Number(curGm[sid] || 0) > 0) : !(Number(curGm[sid] || 0) > 0)
  if (turningOn && it.remainQty != null) {
    const mult = Math.max(1, Number(qty.value) || 1)
    const needVsEff = itemQty * mult + Math.max(0, mult - 1) * (fixedUsedBySku.value[sid] || 0)
    if (needVsEff > Number(it.remainQty)) {
      showToast(`「${it.productName || '该商品'}」库存余量不足（可选余量 ${it.remainQty} 份）`, true)
      return
    }
  }
  if (pickKinds === 1) {
    swapPicked.value = { ...swapPicked.value, [gid]: { [sid]: itemQty } }
    return
  }
  const gm = { ...(swapPicked.value[gid] || {}) }
  if (Number(gm[sid] || 0) > 0) {
    delete gm[sid]
  } else {
    if (pickGroupCount(gid) >= pickKinds) {
      showToast(`「${g.name}」最多选 ${pickKinds} 种，请先取消一项`, true)
      return
    }
    gm[sid] = itemQty
  }
  swapPicked.value = { ...swapPicked.value, [gid]: gm }
}
function pickSwapSingle(g: any, it: any) {
  if (it.soldOut) return
  const gid = Number(g.id)
  const sid = Number(it.skuId)
  swapPicked.value = { ...swapPicked.value, [gid]: { [sid]: 1 } }
}
function stepSwapItem(g: any, it: any, d: number) {
  if (d > 0 && it.soldOut) return
  const gid = Number(g.id)
  const sid = Number(it.skuId)
  const pickQty = Math.max(1, Number(g.pickQty) || 1)
  const gm = { ...(swapPicked.value[gid] || {}) }
  const cur = Number(gm[sid] || 0)
  if (d > 0) {
    if (it.remainQty != null && cur >= Number(it.remainQty)) {
      showToast('「' + (it.productName || '该商品') + '」今日仅剩 ' + it.remainQty + ' 份', true)
      return
    }
    if (swapGroupSum(gid) >= pickQty) {
      showToast(`「${g.name}」最多选 ${pickQty} 份，请先减少其他选项`, true)
      return
    }
    gm[sid] = cur + 1
  } else {
    const nv = Math.max(0, cur - 1)
    if (nv === 0) delete gm[sid]
    else gm[sid] = nv
  }
  swapPicked.value = { ...swapPicked.value, [gid]: gm }
}
const comboMissingText = computed<string>(() => {
  if (!isCombo.value) return ''
  if (m.value && m.value.comboAvailable === false) return m.value.comboUnavailableReason || '套餐含已沽清固定项'
  for (const g of swapGroups.value) {
    const pickQty = Math.max(1, Number(g.pickQty) || 1)
    if (Number(g.groupType) === 3) {
      const cur = pickGroupCount(Number(g.id))
      if (cur < pickQty) return `还差 ${pickQty - cur} 种：${g.name}`
      if (cur > pickQty) return `${g.name} 多选了 ${cur - pickQty} 种`
    } else {
      const cur = swapGroupSum(Number(g.id))
      if (cur < pickQty) return `还差 ${pickQty - cur} 份：${g.name}`
      if (cur > pickQty) return `${g.name} 多选了 ${cur - pickQty} 份`
    }
  }
  return ''
})
const pickedSku = computed<any>(() => {
  if (!skus.value.length) return null
  return skus.value.find((s: any) => Number(s.id) === Number(tmp.specSkuId))
    || skus.value.find((s: any) => s.isDefault && !s.soldOut)
    || skus.value.find((s: any) => !s.soldOut)
    || skus.value[0]
})

// 1.0.5 Batch 3：做法选择状态（打开弹窗自动预选各组默认项；单选切换互斥、多选自由勾选）
const pickedRecipeIds = ref<number[]>([])
function initDefaultRecipes() {
  const defs: number[] = []
  recipes.value.forEach((g: any) => {
    const dOpts = (g.options || []).filter((o: any) => o.isDefault)
    if (dOpts.length) {
      if (g.multiSelect) dOpts.forEach((o: any) => defs.push(Number(o.id)))
      else defs.push(Number(dOpts[0].id))
    }
  })
  pickedRecipeIds.value = defs
}
initDefaultRecipes()
initComboPicks()
initDefaultPromoter()

const minOrderQty = computed<number>(() => {
  const modeNow = state.orderingMode || 'order'
  if (modeNow !== 'order' || !m.value || m.value.isCombo) return 1
  const mq = Number(m.value.minQty || 1)
  return mq > 1 ? mq : 1
})
const qtyText = ref<string>(String(Math.max(minOrderQty.value, Number(tmp.specQty) || minOrderQty.value)))
watch(() => props.menuId, () => {
  heroIdx.value = 0
  const floor = minOrderQty.value
  const initV = Math.max(floor, Number(tmp.specQty) || floor)
  tmp.specQty = initV
  qtyText.value = String(initV)
  initDefaultRecipes()
  initComboPicks()
  initDefaultPromoter()
})
const MAX_ORDER_QTY = 99999
const qty = computed<number>(() => Math.max(minOrderQty.value, Math.min(MAX_ORDER_QTY, parseInt(qtyText.value, 10) || Number(tmp.specQty) || minOrderQty.value)))

function isRecipePicked(optId: number) {
  return pickedRecipeIds.value.includes(Number(optId))
}
function toggleRecipeOpt(g: any, opt: any) {
  const oid = Number(opt.id)
  const gOptIds = new Set((g.options || []).map((x: any) => Number(x.id)))
  if (g.multiSelect) {
    const idx = pickedRecipeIds.value.indexOf(oid)
    if (idx >= 0) pickedRecipeIds.value.splice(idx, 1)
    else pickedRecipeIds.value.push(oid)
  } else {
    const already = pickedRecipeIds.value.includes(oid)
    const rest = pickedRecipeIds.value.filter((id) => !gOptIds.has(id))
    // 必选单选组不可取消成空；非必选单选组再次点击可取消
    if (already && !g.required) {
      pickedRecipeIds.value = rest
    } else {
      pickedRecipeIds.value = [...rest, oid]
    }
  }
}

const recipeExtraYuan = computed<number>(() => {
  let fen = 0
  const set = new Set(pickedRecipeIds.value)
  recipes.value.forEach((g: any) => {
    ;(g.options || []).forEach((o: any) => {
      if (set.has(Number(o.id))) fen += Number(o.extraFen || 0)
    })
  })
  return Math.round(fen) / 100
})

const unitPrice = computed<number>(() => {
  if (!m.value) return 0
  const base = pickedSku.value && pickedSku.value.price != null ? Number(pickedSku.value.price) : (Number(m.value.price) || 0)
  const chosen = String(tmp.specChosen || '')
  const match = chosen.match(/\+¥(\d+(?:\.\d+)?)/)
  const extra = match ? Number(match[1]) || 0 : 0
  return Math.round((base + extra + recipeExtraYuan.value) * 100) / 100
})

function stepQty(d: number) {
  const next = Math.max(minOrderQty.value, Math.min(MAX_ORDER_QTY, qty.value + d))
  tmp.specQty = next
  qtyText.value = String(next)
}

function onSpecQtyInput(e: any) {
  const raw = String((e && e.detail && e.detail.value) || '').replace(/\D/g, '').slice(0, 5)
  qtyText.value = raw
  if (raw) {
    tmp.specQty = Math.max(minOrderQty.value, Math.min(MAX_ORDER_QTY, parseInt(raw, 10) || minOrderQty.value))
  }
}

function onSpecQtyBlur() {
  const v = Math.max(minOrderQty.value, Math.min(MAX_ORDER_QTY, parseInt(qtyText.value, 10) || minOrderQty.value))
  tmp.specQty = v
  qtyText.value = String(v)
}

function confirmAdd() {
  if (!m.value) return
  if (isCombo.value) {
    if (m.value.soldOut || m.value.comboAvailable === false) {
      showToast(m.value.comboUnavailableReason || '该套餐已沽清或不在可售时段', true)
      return
    }
    if (comboMissingText.value) {
      showToast(comboMissingText.value, true)
      return
    }
    onSpecQtyBlur()
    // 跨组同 SKU 限量合并校验（防换品组 + 单选组共享同一限量子杯超卖）
    const usedBySku: Record<number, number> = {}
    for (const g of swapGroups.value) {
      const gid = Number(g.id)
      const gm = swapPicked.value[gid] || {}
      for (const it of (g.items || [])) {
        const sid = Number(it.skuId)
        const n = Number(gm[sid] || 0)
        if (n > 0) {
          const need = (usedBySku[sid] || 0) + n * qty.value
          const extraFixed = Math.max(0, qty.value - 1) * (fixedUsedBySku.value[sid] || 0)
          if (it.remainQty != null && (need + extraFixed) > Number(it.remainQty)) {
            showToast(`「${it.productName || '该商品'}」今日余量不足（可选余量 ${it.remainQty} 份，当前共需 ${need + extraFixed} 份）`, true)
            return
          }
          usedBySku[sid] = need
        }
      }
    }
    const picks: { groupId: number; items: { skuId: number; qty: number }[] }[] = []
    const labelParts: string[] = []
    swapGroups.value.forEach((g: any) => {
      const gid = Number(g.id)
      const gm = swapPicked.value[gid] || {}
      const gItems: { skuId: number; qty: number }[] = []
      ;(g.items || []).forEach((it: any) => {
        const sid = Number(it.skuId)
        const n = Number(gm[sid] || 0)
        if (n > 0) {
          gItems.push({ skuId: sid, qty: n })
          const sk = it.skuName && it.skuName !== '份' ? `(${it.skuName})` : ''
          labelParts.push(`${it.productName || ''}${sk}×${n}`)
        }
      })
      if (gItems.length) picks.push({ groupId: gid, items: gItems })
    })
    const specText = labelParts.length ? labelParts.join('、') : '标准套餐'
    quickAddDraft(
      m.value.id, '', !!tmp.specHold, qty.value, undefined, undefined, picks, specText,
      isPromoOrder.value && pickedPromoterId.value > 0 ? pickedPromoterId.value : undefined,
      isPromoOrder.value && pickedPromoterId.value > 0 ? pickedPromoterName.value : undefined,
    )
    tmp.specHold = false
    closeOverlay()
    return
  }
  if (pickedSku.value && pickedSku.value.soldOut) {
    showToast('该规格已沽清或不在可售时段', true)
    return
  }
  // 校验所有必选做法组至少选 1 项
  const pickedSet = new Set(pickedRecipeIds.value)
  for (const g of recipes.value) {
    if (g.required && !(g.options || []).some((o: any) => pickedSet.has(Number(o.id)))) {
      showToast(`请先选择「${g.name}」`, true)
      return
    }
  }
  onSpecQtyBlur()
  const skuId = pickedSku.value && pickedSku.value.id ? Number(pickedSku.value.id) : undefined
  if (state.orderingMode !== 'store') {
    const skuRem = pickedSku.value && pickedSku.value.remainQty != null
      ? Number(pickedSku.value.remainQty)
      : (m.value && m.value.remainQty != null ? Number(m.value.remainQty) : null)
    if (skuRem != null) {
      const curSkuDraftQty = (state.orderDraft || [])
        .filter((d: any) => d.menuId === m.value.id && (!skuId || Number(d._skuId || 0) === skuId))
        .reduce((s: number, d: any) => s + (Number(d.qty) || 0), 0)
      if (curSkuDraftQty + qty.value > skuRem) {
        showToast(`「${m.value.name}」今日仅剩 ${skuRem} 份${curSkuDraftQty > 0 ? `（购物车已有 ${curSkuDraftQty} 份）` : ''}`, true)
        return
      }
    }
  }
  const rIds = recipes.value.length ? [...pickedRecipeIds.value] : undefined
  quickAddDraft(
    m.value.id, tmp.specChosen, false, qty.value, skuId, rIds, undefined, undefined,
    isPromoOrder.value && pickedPromoterId.value > 0 ? pickedPromoterId.value : undefined,
    isPromoOrder.value && pickedPromoterId.value > 0 ? pickedPromoterName.value : undefined,
  )
  closeOverlay()
}
</script>

<template>
  <view v-if="m" class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 k64-safe-b flex flex-col overflow-hidden" style="height:82vh;gap:12px;">
      <view class="flex items-center justify-between gap-2 shrink-0">
        <view class="min-w-0">
          <view class="font-serif-bar text-base text-[#F3F4F8] truncate">{{ m.name }}</view>
          <view v-if="m.desc" class="text-[11px] text-[#8E93A4] mt-0.5 truncate">{{ m.desc }}</view>
        </view>
        <view class="k63-op-close" @click="closeOverlay()">✕</view>
      </view>

      <!-- 1.0.9 #6：多图滑动轮播 + 展开详情图片严格 aspectFit 保持原比例不裁切 -->
      <view class="k63-spec-hero shrink-0 relative" :class="artClass" style="background:#0B0B10;">
        <swiper
          v-if="picUrls.length > 1"
          class="k63-ord-img"
          :current="heroIdx"
          circular
          indicator-dots
          indicator-color="rgba(255,255,255,0.28)"
          indicator-active-color="#CFD6E6"
          @change="onHeroChange"
        >
          <swiper-item v-for="(u, i) in picUrls" :key="i">
            <image :src="u" mode="aspectFit" class="k63-ord-img" />
          </swiper-item>
        </swiper>
        <image v-else-if="picUrl" :src="picUrl" mode="aspectFit" class="k63-ord-img" />
        <template v-else>
          <view class="k63-ord-art-emblem">
            <text class="k63-ord-art-ch">{{ m.name ? m.name.slice(0, 1) : '酒' }}</text>
          </view>
          <text class="k63-ord-art-en font-mono-num">{{ m.en ? String(m.en).slice(0, 14).toUpperCase() : 'SIGNATURE' }}</text>
        </template>
        <view
          v-if="picUrls.length > 1"
          class="font-mono-num text-[10px] text-[#F4F6FA] px-2 py-0.5 rounded-full"
          style="position:absolute;right:10px;bottom:10px;background:rgba(0,0,0,0.58);"
        >{{ heroIdx + 1 }} / {{ picUrls.length }}</view>
      </view>

      <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 no-scrollbar" style="height:0;min-height:0;">
        <view class="space-y-3">
          <!-- 1.0.5 Batch 4B：店内商品套餐固定摘要 + 换品组 -->
          <template v-if="isCombo">
            <view v-if="fixedSummary" class="px-3 py-2 rounded-xl bg-white/[0.04] border border-white/[0.07]">
              <view class="text-[10px] text-[#7D8498]">套餐固定含</view>
              <view class="text-xs text-[#CFD6E6] mt-0.5">{{ fixedSummary }}</view>
            </view>
            <view v-for="g in swapGroups" :key="g.id" class="space-y-2" :data-qa="'spec-combo-group-' + g.id">
              <view class="flex items-center justify-between text-[11px]">
                <text class="text-[#CFD6E6] font-medium">{{ g.name }}{{ Number(g.groupType) === 3 ? '（任选 ' + g.pickQty + ' 种）' : '' }}</text>
                <text
                  v-if="Number(g.groupType) === 3"
                  class="font-mono-num"
                  :class="pickGroupCount(Number(g.id)) === Number(g.pickQty) ? 'text-[#8E93A4]' : 'text-[#E06478]'"
                >
                  已选 {{ pickGroupCount(Number(g.id)) }} / {{ g.pickQty }} 种
                </text>
                <text
                  v-else
                  class="font-mono-num"
                  :class="swapGroupSum(Number(g.id)) === Number(g.pickQty) ? 'text-[#8E93A4]' : 'text-[#E06478]'"
                >
                  已选 {{ swapGroupSum(Number(g.id)) }} / {{ g.pickQty }} 份
                </text>
              </view>
              <!-- 1.0.14 单选组（N选K种）：按单品种类选，每种按设定数量出 -->
              <view v-if="Number(g.groupType) === 3" class="flex gap-2 flex-wrap">
                <view
                  v-for="it in (g.items || [])"
                  :key="it.skuId"
                  class="as-btn px-3.5 py-2 rounded-full text-xs text-center"
                  :class="it.soldOut ? 'btn-dark opacity-45' : (swapItemQty(Number(g.id), Number(it.skuId)) > 0 ? 'btn-silver' : 'btn-dark')"
                  @click="togglePickKindItem(g, it)"
                >{{ it.productName }}{{ it.skuName && it.skuName !== '份' ? '·' + it.skuName : '' }} ×{{ it.qty || 1 }}{{ it.soldOut ? ' · 沽清' : '' }}</view>
              </view>
              <!-- 任选 1 份：点击即切，零多余步进 -->
              <view v-else-if="Number(g.pickQty) === 1" class="flex gap-2 flex-wrap">
                <view
                  v-for="it in (g.items || [])"
                  :key="it.skuId"
                  class="as-btn px-3.5 py-2 rounded-full text-xs text-center"
                  :class="it.soldOut ? 'btn-dark opacity-45' : (swapItemQty(Number(g.id), Number(it.skuId)) > 0 ? 'btn-silver' : 'btn-dark')"
                  @click="pickSwapSingle(g, it)"
                >{{ it.productName }}{{ it.skuName && it.skuName !== '份' ? '·' + it.skuName : '' }}{{ it.soldOut ? ' · 沽清' : '' }}</view>
              </view>
              <!-- 任选多份：内联步进器 -->
              <view v-else class="space-y-1.5">
                <view
                  v-for="it in (g.items || [])"
                  :key="it.skuId"
                  class="flex items-center justify-between gap-2 px-3 py-2 rounded-xl bg-white/[0.04] border border-white/[0.07]"
                  :class="it.soldOut ? 'opacity-45' : ''"
                >
                  <view class="min-w-0 flex-1">
                    <text class="text-xs text-[#F3F4F8]">{{ it.productName }}</text>
                    <text v-if="it.skuName && it.skuName !== '份'" class="text-[10.5px] text-[#8E93A4] ml-1">{{ it.skuName }}</text>
                    <text v-if="it.soldOut" class="text-[10px] text-[#E06478] ml-1.5">沽清</text>
                    <text v-else-if="it.remainQty != null" class="text-[10px] text-[#8E93A4] ml-1.5 font-mono-num">剩{{ it.remainQty }}</text>
                  </view>
                  <view v-if="!it.soldOut" class="k63-op-stepper">
                    <view class="k63-op-step-btn font-mono-num" @click="stepSwapItem(g, it, -1)">−</view>
                    <text class="k63-op-step-val font-mono-num text-center text-[#F3F4F8]" style="min-width:24px;">{{ swapItemQty(Number(g.id), Number(it.skuId)) }}</text>
                    <view class="k63-op-step-btn font-mono-num" @click="stepSwapItem(g, it, 1)">+</view>
                  </view>
                </view>
              </view>
            </view>
          </template>

          <!-- 多规格 SKU 选择（1.0.5 Batch 1：单杯/整瓶/打等） -->
          <view v-if="!isCombo && skus.length > 1" class="space-y-2" data-qa="spec-sku-group">
            <view class="text-[11px] text-[#8E93A4]">规格</view>
            <view class="flex gap-2 flex-wrap">
              <view
                v-for="sk in skus"
                :key="sk.id || sk.name"
                class="as-btn px-3.5 py-2 rounded-full text-xs text-center font-mono-num"
                :class="sk.soldOut ? 'btn-dark opacity-50' : (pickedSku && pickedSku.id === sk.id ? 'btn-silver' : 'btn-dark')"
                :data-qa="'spec-sku-' + (sk.id || sk.name)"
                @click="!sk.soldOut && (tmp.specSkuId = sk.id)"
              >{{ sk.name }} {{ fmt(sk.price) }}{{ sk.soldOut ? (sk.soldOutReason === 'WINDOW' ? ' · 非时段' : ' · 沽清') : (sk.remainQty != null ? ` · 剩${sk.remainQty}` : '') }}</view>
            </view>
          </view>

          <!-- 1.0.5 Batch 3 关联做法组（冰度 / 甜度 / 加料升级） -->
          <template v-if="!isCombo">
            <view v-for="rg in recipes" :key="rg.id" class="space-y-2" :data-qa="'spec-recipe-' + rg.id">
              <view class="flex items-center gap-1.5 text-[11px] text-[#8E93A4]">
                <text>{{ rg.name }}</text>
                <text v-if="rg.required" class="text-[10px]" style="color:#E06478;">必选</text>
                <text v-if="rg.multiSelect" class="text-[10px] text-[#CFD6E6]">可多选</text>
              </view>
              <view class="flex gap-2 flex-wrap">
                <view
                  v-for="op in (rg.options || [])"
                  :key="op.id"
                  class="as-btn px-3.5 py-2 rounded-full text-xs text-center"
                  :class="isRecipePicked(op.id) ? 'btn-silver' : 'btn-dark'"
                  :data-qa="'spec-recipe-opt-' + op.id"
                  @click="toggleRecipeOpt(rg, op)"
                >{{ op.name }}{{ op.extraPrice > 0 ? ' +' + fmt(op.extraPrice) : '' }}</view>
              </view>
            </view>
          </template>

          <!-- 1.1.2 #10：促销品选择促销员（双轨独立，不影响服务员原有提成） -->
          <view v-if="isPromoOrder" class="space-y-2" data-qa="spec-promoter-group">
            <view class="flex items-center justify-between text-[11px]">
              <text class="text-[#CFD6E6] font-medium">促销员（可选）</text>
              <text class="text-[10px] text-[#8E93A4]">双轨计提 · 服务员原提成照拿</text>
            </view>
            <view class="flex gap-2 flex-wrap">
              <view
                class="as-btn px-3.5 py-2 rounded-full text-xs text-center"
                :class="pickedPromoterId === 0 ? 'btn-silver' : 'btn-dark'"
                data-qa="spec-promoter-none"
                @click="pickedPromoterId = 0"
              >不指定</view>
              <view
                v-for="st in promoterChoices"
                :key="st.id"
                class="as-btn px-3.5 py-2 rounded-full text-xs text-center"
                :class="pickedPromoterId === Number(st.id) ? 'btn-silver' : 'btn-dark'"
                :data-qa="'spec-promoter-' + st.id"
                @click="pickedPromoterId = Number(st.id)"
              >{{ st.name }}</view>
            </view>
          </view>

          <!-- 旧版规格/口味选择 -->
          <view v-if="!isCombo && m.specs && m.specs.length" class="space-y-2">
            <view class="text-[11px] text-[#8E93A4]">{{ skus.length > 1 || recipes.length ? '备注' : '规格' }}</view>
            <view class="flex gap-2 flex-wrap">
              <view
                v-for="s in m.specs"
                :key="s"
                class="as-btn px-3.5 py-2 rounded-full text-xs text-center"
                :class="tmp.specChosen === s ? 'btn-silver' : 'btn-dark'"
                @click="tmp.specChosen = s"
              >{{ s }}</view>
            </view>
          </view>
        </view>
      </scroll-view>

      <!-- 数量选择 -->
      <view class="k63-spec-qty-row">
        <view>
          <text class="text-xs text-[#8E93A4]">数量</text>
          <text class="ml-2 font-mono-num text-sm text-[#F3F4F8] font-medium">{{ fmt(unitPrice * qty) }}</text>
        </view>
        <view class="k63-op-stepper">
          <view class="k63-op-step-btn font-mono-num" data-qa="spec-qty-minus" @click="stepQty(-1)">−</view>
          <input
            type="number"
            :maxlength="5"
            :value="qtyText"
            class="k63-op-step-val font-mono-num text-center bg-transparent text-[#F3F4F8]"
            style="min-width:48px;width:56px;"
            data-qa="spec-qty-input"
            @input="onSpecQtyInput"
            @blur="onSpecQtyBlur"
          />
          <view class="k63-op-step-btn font-mono-num" data-qa="spec-qty-plus" @click="stepQty(1)">+</view>
        </view>
      </view>

      <view class="as-btn w-full py-3 rounded-full btn-vapor text-xs text-center font-medium" data-qa="spec-confirm-add" @click="confirmAdd()">
        {{ isCombo && comboMissingText ? comboMissingText : '加入购物车 · ' + fmt(unitPrice * qty) }}
      </view>
    </view>
  </view>
</template>
