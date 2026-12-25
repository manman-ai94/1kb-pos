<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 客人端：一款酒的详情、选规格。照 Gemini 原型 openGuestDrinkDetailModal() 里拼的那一段原样搬的。
// 原型用 window._gSpec 记选中的规格、window._redrawGSpec 重画自己；这里是 tmp.gSpec，改了页面自己变。
import { computed, reactive, watch } from 'vue'
import { state as _state, tmp as _tmp, fmt, closeOverlay, showToast } from '../core'
import { live } from '../live'
import { guestAddCart } from '../logic/guest'

const props = defineProps<{ menuId: string }>()
const state = _state as any
const tmp = _tmp as any

const m = computed(() => state.menu.find((x: any) => x.id === props.menuId))
const isCombo = computed<boolean>(() => !!(live.on && m.value && m.value.isCombo))
const comboGroups = computed<any[]>(() => (isCombo.value && Array.isArray(m.value._comboGroups) ? m.value._comboGroups : []))
const fixedSummary = computed<string>(() => {
  const parts: string[] = []
  comboGroups.value.filter((g: any) => Number(g.groupType) === 1).forEach((g: any) => {
    ;(g.items || []).forEach((it: any) => {
      const sk = it.skuName && it.skuName !== '份' ? `(${it.skuName})` : ''
      parts.push(`${it.productName || ''}${sk}×${it.qty || 1}`)
    })
  })
  return parts.join('、')
})
const swapGroups = computed<any[]>(() => comboGroups.value.filter((g: any) => Number(g.groupType) === 2 || Number(g.groupType) === 3))
const swapPicked = reactive<Record<number, Record<number, number>>>({})
const recipeGroups = computed<any[]>(() => (live.on && !isCombo.value && m.value && Array.isArray(m.value._recipes) ? m.value._recipes : []))
const recipePicked = reactive<Record<number, number[]>>({})

watch(() => props.menuId, () => {
  Object.keys(recipePicked).forEach((k) => { delete recipePicked[Number(k)] })
  recipeGroups.value.forEach((g: any) => {
    const defs = (g.options || []).filter((o: any) => o.isDefault).map((o: any) => Number(o.id))
    recipePicked[g.id] = g.multiSelect ? defs : (defs.length ? [defs[0]] : [])
  })
  Object.keys(swapPicked).forEach((k) => { delete swapPicked[Number(k)] })
  swapGroups.value.forEach((g: any) => {
    const gid = Number(g.id)
    const pickQty = Math.max(1, Number(g.pickQty) || 1)
    const items: any[] = Array.isArray(g.items) ? g.items : []
    const gMap: Record<number, number> = {}
    if (Number(g.groupType) === 3) {
      items.forEach((it: any) => {
        const q = Math.max(1, Number(it.qty || 1))
        if (it.isDefault && !it.soldOut && (it.remainQty == null || Number(it.remainQty) >= q)) {
          gMap[Number(it.skuId)] = q
        }
      })
      swapPicked[gid] = gMap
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
    swapPicked[gid] = gMap
  })
}, { immediate: true })

function swapQty(gid: number, sid: number): number {
  return (swapPicked[gid] && swapPicked[gid][sid]) || 0
}
function swapSum(gid: number): number {
  const gm = swapPicked[gid]
  return gm ? Object.values(gm).reduce((s, n) => s + (Number(n) || 0), 0) : 0
}
function pickKindCount(gid: number): number {
  const gm = swapPicked[gid]
  return gm ? Object.values(gm).filter((n) => Number(n) > 0).length : 0
}
function togglePickKind(g: any, it: any) {
  if (it.soldOut) return
  const gid = Number(g.id)
  const sid = Number(it.skuId)
  const itemQty = Math.max(1, Number(it.qty || 1))
  const pickKinds = Math.max(1, Number(g.pickQty) || 1)
  const curGm = swapPicked[gid] || {}
  if (!(Number(curGm[sid] || 0) > 0) && it.remainQty != null && itemQty > Number(it.remainQty)) {
    showToast(`「${it.productName || '该商品'}」仅剩 ${it.remainQty} 份，暂不可选`, true)
    return
  }
  if (pickKinds === 1) {
    swapPicked[gid] = { [sid]: itemQty }
    return
  }
  const gm = { ...(swapPicked[gid] || {}) }
  if (Number(gm[sid] || 0) > 0) {
    delete gm[sid]
  } else {
    if (pickKindCount(gid) >= pickKinds) { showToast(`最多选 ${pickKinds} 种`, true); return }
    gm[sid] = itemQty
  }
  swapPicked[gid] = gm
}
function pickSwapOne(g: any, it: any) {
  if (it.soldOut) return
  swapPicked[Number(g.id)] = { [Number(it.skuId)]: 1 }
}
function stepSwap(g: any, it: any, d: number) {
  if (d > 0 && it.soldOut) return
  const gid = Number(g.id)
  const sid = Number(it.skuId)
  const pickQty = Math.max(1, Number(g.pickQty) || 1)
  const gm = { ...(swapPicked[gid] || {}) }
  const cur = Number(gm[sid] || 0)
  if (d > 0) {
    if (it.remainQty != null && cur >= Number(it.remainQty)) {
      showToast('「' + (it.productName || '该商品') + '」仅剩 ' + it.remainQty + ' 份', true)
      return
    }
    if (swapSum(gid) >= pickQty) { showToast(`最多选 ${pickQty} 份`, true); return }
    gm[sid] = cur + 1
  } else {
    const nv = Math.max(0, cur - 1)
    if (nv === 0) delete gm[sid]
    else gm[sid] = nv
  }
  swapPicked[gid] = gm
}

function isRecipeOn(gid: number, oid: number): boolean {
  return (recipePicked[gid] || []).includes(Number(oid))
}
function toggleRecipe(g: any, oid: number) {
  const nid = Number(oid)
  const cur = recipePicked[g.id] || []
  if (g.multiSelect) {
    recipePicked[g.id] = cur.includes(nid) ? cur.filter((x) => x !== nid) : [...cur, nid]
  } else {
    recipePicked[g.id] = cur.includes(nid) ? (g.required ? [nid] : []) : [nid]
  }
}

const recipeExtra = computed(() => {
  let fen = 0
  recipeGroups.value.forEach((g: any) => {
    const picked = recipePicked[g.id] || []
    ;(g.options || []).forEach((o: any) => {
      if (picked.includes(Number(o.id))) fen += Number(o.extraPrice || 0)
    })
  })
  return Math.round(fen) / 100
})

const extra = computed(() => {
  const g = String(tmp.gSpec || '')
  return (/\+¥(\d+(\.\d+)?)/.exec(g) ? Number(/\+¥(\d+(\.\d+)?)/.exec(g)![1]) : 0) + recipeExtra.value
})

function confirmAdd() {
  if (!m.value) return
  if (isCombo.value) {
    if (m.value.soldOut || m.value.comboAvailable === false) {
      showToast(m.value.comboUnavailableReason || '该套餐暂不可售', true)
      return
    }
    const picks: { groupId: number; items: { skuId: number; qty: number }[] }[] = []
    const labels: string[] = []
    const usedBySku: Record<number, number> = {}
    for (const g of swapGroups.value) {
      const gid = Number(g.id)
      const pickQty = Math.max(1, Number(g.pickQty) || 1)
      if (Number(g.groupType) === 3) {
        if (pickKindCount(gid) !== pickQty) {
          showToast(`请先选满「${g.name}」（需 ${pickQty} 种）`, true)
          return
        }
      } else if (swapSum(gid) !== pickQty) {
        showToast(`请先选满「${g.name}」（需 ${pickQty} 份）`, true)
        return
      }
      const gm = swapPicked[gid] || {}
      const gItems: { skuId: number; qty: number }[] = []
      for (const it of (g.items || [])) {
        const sid = Number(it.skuId)
        const n = Number(gm[sid] || 0)
        if (n > 0) {
          const need = (usedBySku[sid] || 0) + n
          if (it.remainQty != null && need > Number(it.remainQty)) {
            showToast(`「${it.productName || '该商品'}」仅剩 ${it.remainQty} 份`, true)
            return
          }
          usedBySku[sid] = need
          gItems.push({ skuId: sid, qty: n })
          const sk = it.skuName && it.skuName !== '份' ? '(' + it.skuName + ')' : ''
          labels.push((it.productName || '') + sk + '×' + n)
        }
      }
      if (gItems.length) picks.push({ groupId: gid, items: gItems })
    }
    if (!guestAddCart(m.value.id, '', undefined, 0, picks, labels.length ? labels.join('、') : '标准套餐')) return
    closeOverlay()
    return
  }
  if (recipeGroups.value.length) {
    const missing = recipeGroups.value.find((g: any) => g.required && !(recipePicked[g.id] || []).length)
    if (missing) {
      showToast(`请先选择「${missing.name}」`, true)
      return
    }
    const ids: number[] = []
    recipeGroups.value.forEach((g: any) => {
      ;(recipePicked[g.id] || []).forEach((id) => ids.push(id))
    })
    guestAddCart(m.value.id, tmp.gSpec, ids, recipeExtra.value)
  } else {
    guestAddCart(m.value.id, tmp.gSpec)
  }
  closeOverlay()
}
</script>

<template>
  <view v-if="m" class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view @click="closeOverlay()" class="absolute inset-0 bg-black/80 backdrop-blur-sm"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-4">
      <view class="flex items-start justify-between gap-2">
        <view>
          <view class="font-serif-bar text-lg text-[#F3F4F8]">{{ m.name }}</view>
          <view class="text-[11px] text-[#6A6E80] mt-0.5">{{ m.en }}</view>
          <view class="text-xs text-[#B4B8C7] mt-2">{{ m.desc }}</view>
        </view>
        <view @click="closeOverlay()" class="w-8 h-8 rounded-full btn-dark text-xs shrink-0 flex items-center justify-center">✕</view>
      </view>
      <view v-if="m.abv > 0" class="grid grid-cols-3 gap-2 p-3 rounded-2xl card-metal text-[10px] text-[#8E93A4]">
        <view>酒感 <text class="text-[#F3F4F8] ml-1">{{ '●'.repeat(m.abv) }}{{ '○'.repeat(5 - m.abv) }}</text></view>
        <view>甜度 <text class="text-[#F3F4F8] ml-1">{{ '●'.repeat(m.sweet) }}{{ '○'.repeat(5 - m.sweet) }}</text></view>
        <view>清爽 <text class="text-[#F3F4F8] ml-1">{{ '●'.repeat(m.fresh) }}{{ '○'.repeat(5 - m.fresh) }}</text></view>
      </view>
      <scroll-view scroll-y enhanced :show-scrollbar="false" style="max-height:46vh;" class="no-scrollbar">
        <view class="space-y-4">
      <view v-if="isCombo" class="space-y-3">
        <view v-if="fixedSummary" class="p-3 rounded-2xl card-metal text-xs text-[#CFD6E6]">
          <view class="text-[10px] text-[#8E93A4] mb-1">套餐固定含</view>
          <view>{{ fixedSummary }}</view>
        </view>
        <view v-for="g in swapGroups" :key="g.id" class="space-y-2">
          <view class="flex items-center justify-between text-[11px] text-[#CFD6E6]">
            <text>{{ g.name }}{{ Number(g.groupType) === 3 ? '（任选 ' + g.pickQty + ' 种）' : '' }}</text>
            <text v-if="Number(g.groupType) === 3" class="font-mono-num text-[#8E93A4]">已选 {{ pickKindCount(Number(g.id)) }} / {{ g.pickQty }} 种</text>
            <text v-else class="font-mono-num text-[#8E93A4]">已选 {{ swapSum(Number(g.id)) }} / {{ g.pickQty }}</text>
          </view>
          <view v-if="Number(g.groupType) === 3" class="flex gap-2 flex-wrap">
            <view
              v-for="it in (g.items || [])"
              :key="it.skuId"
              class="as-btn px-3.5 py-2 rounded-full text-xs text-center"
              :class="it.soldOut ? 'btn-dark opacity-45' : (swapQty(Number(g.id), Number(it.skuId)) > 0 ? 'btn-silver' : 'btn-dark')"
              @click="togglePickKind(g, it)"
            >{{ it.productName }}{{ it.skuName && it.skuName !== '份' ? '·' + it.skuName : '' }} ×{{ it.qty || 1 }}{{ it.soldOut ? ' · 沽清' : '' }}</view>
          </view>
          <view v-else-if="Number(g.pickQty) === 1" class="flex gap-2 flex-wrap">
            <view
              v-for="it in (g.items || [])"
              :key="it.skuId"
              class="as-btn px-3.5 py-2 rounded-full text-xs text-center"
              :class="it.soldOut ? 'btn-dark opacity-45' : (swapQty(Number(g.id), Number(it.skuId)) > 0 ? 'btn-silver' : 'btn-dark')"
              @click="pickSwapOne(g, it)"
            >{{ it.productName }}{{ it.skuName && it.skuName !== '份' ? '·' + it.skuName : '' }}{{ it.soldOut ? ' · 沽清' : '' }}</view>
          </view>
          <view v-else class="space-y-1.5">
            <view v-for="it in (g.items || [])" :key="it.skuId" class="flex items-center justify-between gap-2 px-3 py-2 rounded-xl card-metal" :class="it.soldOut ? 'opacity-45' : ''">
              <text class="text-xs text-[#F3F4F8]">{{ it.productName }}{{ it.skuName && it.skuName !== '份' ? '·' + it.skuName : '' }}{{ it.soldOut ? ' · 沽清' : '' }}</text>
              <view v-if="!it.soldOut" class="flex items-center gap-2">
                <view class="rounded-full btn-dark flex items-center justify-center text-xs" style="width:24px;height:24px;" @click="stepSwap(g, it, -1)">−</view>
                <text class="font-mono-num text-xs text-white">{{ swapQty(Number(g.id), Number(it.skuId)) }}</text>
                <view class="rounded-full btn-dark flex items-center justify-center text-xs" style="width:24px;height:24px;" @click="stepSwap(g, it, 1)">+</view>
              </view>
            </view>
          </view>
        </view>
      </view>
      <view v-if="!isCombo && (!live.on || (m.specs && m.specs.length))">
        <view class="text-[11px] text-[#8E93A4] mb-2">选择冰度 / 规格</view>
        <view class="flex gap-2 flex-wrap">
          <view
            v-for="s in m.specs"
            :key="s"
            @click="tmp.gSpec = s"
            class="as-btn px-3.5 py-2 rounded-full text-xs text-center"
            :class="tmp.gSpec === s ? 'btn-silver' : 'btn-dark'"
          >{{ s }}</view>
        </view>
      </view>
      <view v-if="recipeGroups.length" class="space-y-3">
        <view v-for="g in recipeGroups" :key="g.id">
          <view class="flex items-center gap-1.5 mb-2">
            <text class="text-[11px] text-[#CFD6E6]">{{ g.name }}</text>
            <text v-if="g.required" class="text-[9px] px-1.5 py-0.5 rounded bg-[#C4253D]/20 text-[#E06478]">必选</text>
            <text class="text-[9px] text-[#6A6E80]">{{ g.multiSelect ? '可多选' : '单选' }}</text>
          </view>
          <view class="flex gap-2 flex-wrap">
            <view
              v-for="op in (g.options || [])"
              :key="op.id"
              @click="toggleRecipe(g, Number(op.id))"
              class="as-btn px-3.5 py-2 rounded-full text-xs text-center"
              :class="isRecipeOn(g.id, Number(op.id)) ? 'btn-silver' : 'btn-dark'"
            >
              {{ op.name }}<text v-if="op.extraPrice > 0" class="font-mono-num ml-1">+¥{{ (op.extraPrice / 100).toFixed(op.extraPrice % 100 === 0 ? 0 : 2) }}</text>
            </view>
          </view>
        </view>
      </view>
        </view>
      </scroll-view>
      <view @click="confirmAdd()" class="as-btn w-full py-3.5 rounded-full btn-vapor text-xs text-center">
        加入酒单 · {{ fmt(m.price + extra) }}
      </view>
    </view>
  </view>
</template>
