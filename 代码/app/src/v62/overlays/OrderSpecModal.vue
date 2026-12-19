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
const picUrl = computed(() => {
  const raw = m.value && (m.value.picUrl || m.value.image || '')
  return raw ? img(raw) : ''
})
const artClass = computed(() => {
  const k = m.value && m.value.tone ? (Number(m.value.tone) % 5) : 0
  if (k === 1) return 'k63-ord-art-1'
  if (k === 2) return 'k63-ord-art-2'
  if (k === 3) return 'k63-ord-art-3'
  if (k === 4) return 'k63-ord-art-4'
  return 'k63-ord-art-0'
})
const skus = computed<any[]>(() => (m.value && Array.isArray(m.value._skus) ? m.value._skus : []))
const pickedSku = computed<any>(() => {
  if (!skus.value.length) return null
  return skus.value.find((s: any) => Number(s.id) === Number(tmp.specSkuId))
    || skus.value.find((s: any) => s.isDefault && !s.soldOut)
    || skus.value.find((s: any) => !s.soldOut)
    || skus.value[0]
})
const qtyText = ref<string>(String(Math.max(1, Number(tmp.specQty) || 1)))
watch(() => props.menuId, () => { qtyText.value = String(Math.max(1, Number(tmp.specQty) || 1)) })
const qty = computed<number>(() => Math.max(1, Math.min(99, parseInt(qtyText.value, 10) || Number(tmp.specQty) || 1)))
const unitPrice = computed<number>(() => {
  if (!m.value) return 0
  const base = pickedSku.value && pickedSku.value.price != null ? Number(pickedSku.value.price) : (Number(m.value.price) || 0)
  const chosen = String(tmp.specChosen || '')
  const match = chosen.match(/\+¥(\d+(?:\.\d+)?)/)
  const extra = match ? Number(match[1]) || 0 : 0
  return base + extra
})

function stepQty(d: number) {
  const next = Math.max(1, Math.min(99, qty.value + d))
  tmp.specQty = next
  qtyText.value = String(next)
}

function onSpecQtyInput(e: any) {
  const raw = String((e && e.detail && e.detail.value) || '').replace(/\D/g, '')
  qtyText.value = raw
  if (raw) {
    tmp.specQty = Math.max(1, Math.min(99, parseInt(raw, 10) || 1))
  }
}

function onSpecQtyBlur() {
  const v = Math.max(1, Math.min(99, parseInt(qtyText.value, 10) || 1))
  tmp.specQty = v
  qtyText.value = String(v)
}

function confirmAdd() {
  if (!m.value) return
  if (pickedSku.value && pickedSku.value.soldOut) {
    showToast('该规格已售罄或不在可售时段', true)
    return
  }
  onSpecQtyBlur()
  const skuId = pickedSku.value && pickedSku.value.id ? Number(pickedSku.value.id) : undefined
  quickAddDraft(m.value.id, tmp.specChosen, false, qty.value, skuId)
  closeOverlay()
}
</script>

<template>
  <view v-if="m" class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-3.5">
      <view class="flex items-center justify-between gap-2">
        <view class="min-w-0">
          <view class="font-serif-bar text-base text-[#F3F4F8] truncate">{{ m.name }}</view>
          <view v-if="m.desc" class="text-[11px] text-[#8E93A4] mt-0.5 truncate">{{ m.desc }}</view>
        </view>
        <view class="k63-op-close" @click="closeOverlay()">✕</view>
      </view>

      <!-- 商品图片展示（替代原来的「下单先挂起」） -->
      <view class="k63-spec-hero" :class="artClass">
        <image v-if="picUrl" :src="picUrl" mode="aspectFill" class="k63-ord-img" />
        <template v-else>
          <view class="k63-ord-art-emblem">
            <text class="k63-ord-art-ch">{{ m.name ? m.name.slice(0, 1) : '酒' }}</text>
          </view>
          <text class="k63-ord-art-en font-mono-num">{{ m.en ? String(m.en).slice(0, 14).toUpperCase() : 'SIGNATURE' }}</text>
        </template>
      </view>

      <!-- 多规格 SKU 选择（1.0.5 Batch 1：单杯/整瓶/打等） -->
      <view v-if="skus.length > 1" class="space-y-2" data-qa="spec-sku-group">
        <view class="text-[11px] text-[#8E93A4]">规格</view>
        <view class="flex gap-2 flex-wrap">
          <view
            v-for="sk in skus"
            :key="sk.id || sk.name"
            class="as-btn px-3.5 py-2 rounded-full text-xs text-center font-mono-num"
            :class="sk.soldOut ? 'btn-dark opacity-50' : (pickedSku && pickedSku.id === sk.id ? 'btn-silver' : 'btn-dark')"
            :data-qa="'spec-sku-' + (sk.id || sk.name)"
            @click="!sk.soldOut && (tmp.specSkuId = sk.id)"
          >{{ sk.name }} {{ fmt(sk.price) }}{{ sk.soldOut ? (sk.soldOutReason === 'WINDOW' ? ' · 非时段' : ' · 售罄') : (sk.remainQty != null ? ` · 剩${sk.remainQty}` : '') }}</view>
        </view>
      </view>

      <!-- 规格/口味选择 -->
      <view v-if="m.specs && m.specs.length" class="space-y-2">
        <view class="text-[11px] text-[#8E93A4]">{{ skus.length > 1 ? '口味 / 备注' : '规格' }}</view>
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
            :maxlength="2"
            :value="qtyText"
            class="k63-op-step-val font-mono-num text-center w-8 bg-transparent text-[#F3F4F8]"
            data-qa="spec-qty-input"
            @input="onSpecQtyInput"
            @blur="onSpecQtyBlur"
          />
          <view class="k63-op-step-btn font-mono-num" data-qa="spec-qty-plus" @click="stepQty(1)">+</view>
        </view>
      </view>

      <view class="as-btn w-full py-3 rounded-full btn-vapor text-xs text-center font-medium" data-qa="spec-confirm-add" @click="confirmAdd()">加入购物车 · {{ fmt(unitPrice * qty) }}</view>
    </view>
  </view>
</template>
