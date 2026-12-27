<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 0.6.7 手机管店 · 开台例送（v1.3.0 #15 随桌台管理入口迁入 sub-shop 分包宿主）
// 开关、送哪一款（本店在售的酒）、送几份（1 到 20）、在哪生效（全店，或者勾几个区域）。点保存才存。
// 这里只管配置；开台时送不送、标"赠 ¥0"、不计低消和业绩都是后端做的。
import { computed, ref } from 'vue'
import { state as coreState, closeOverlay } from '../../v62/core'
import { live, shopSaveOpenGift } from '../shopLive'

const state = coreState as any
const g = computed<any>(() => (state.shop && state.shop.openGift) || { enabled: false, productId: 0, productName: '', quantity: 1, areaIds: [] })
const areas = computed<any[]>(() => (state.shop && state.shop.areas) || [])
const on = ref<boolean>(!!g.value.enabled)
const productId = ref<number>(g.value.productId || 0)
const qty = ref<number>(Math.max(1, Math.min(20, g.value.quantity || 1)))
// 勾中的区域；一个都不勾就是全店
const areaIds = ref<number[]>((g.value.areaIds || []).slice())
// 能选的酒：没下架的。原来配的那一款要是下架了也列出来（不然看不出现在送的是什么）
const picks = computed<any[]>(() => ((state.shop && state.shop.products) || []).filter((m: any) => !m.isCombo && (!m.off || m.id === productId.value)))
function toggleArea(id: number) {
  const i = areaIds.value.indexOf(id)
  if (i >= 0) areaIds.value = areaIds.value.filter((x) => x !== id)
  else areaIds.value = areaIds.value.concat([id])
}
function step(d: number) { qty.value = Math.max(1, Math.min(20, qty.value + d)) }
async function save() {
  if (live.busy) return
  if (await shopSaveOpenGift({ enabled: on.value, productId: productId.value, quantity: qty.value, areaIds: areaIds.value })) closeOverlay()
}
</script>

<template>
  <view v-if="live.on" class="absolute inset-0 pointer-events-auto flex flex-col justify-end" style="z-index:72;">
    <view class="absolute inset-0 bg-black/82 backdrop-blur-sm" @touchmove.stop.prevent @click="closeOverlay()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-3 k63-td-tall k64-safe-b" style="overflow-y:auto;" data-qa="shop-opengift-sheet">
      <view class="flex items-center justify-between">
        <view>
          <view class="text-sm font-semibold text-[#F4F6FA]">开台例送</view>
          <view class="text-[10px] text-[#8E95A8] mt-0.5">开台自动送，标 赠 ¥0，不计低消和业绩</view>
        </view>
        <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center" data-qa="shop-opengift-close" @click="closeOverlay()">✕</view>
      </view>
      <view class="grid grid-cols-2 gap-2">
        <view class="as-btn py-2 rounded-full text-[11px] text-center" :class="on ? 'btn-silver' : 'btn-dark'" data-qa="shop-opengift-on" @click="on = true">开</view>
        <view class="as-btn py-2 rounded-full text-[11px] text-center" :class="!on ? 'btn-silver' : 'btn-dark'" data-qa="shop-opengift-off" @click="on = false">关</view>
      </view>
      <view class="text-[10.5px] text-[#8E95A8]">送哪一款</view>
      <view v-if="!picks.length" class="p-2.5 rounded-xl bg-white/[0.03] border border-white/[0.06] text-[10.5px] text-[#9DA4B8]">酒单上还没有在售的酒</view>
      <scroll-view v-else scroll-y enhanced :show-scrollbar="false" class="no-scrollbar" :style="picks.length > 6 ? 'height:150px;' : ''">
        <view class="grid grid-cols-2 gap-2">
          <view v-for="m in picks" :key="m.id" class="py-2 px-3 rounded-xl text-xs text-left truncate" :class="m.id === productId ? 'btn-silver' : 'btn-dark'" :data-qa="'shop-opengift-product-' + m.id" @click="productId = m.id">{{ m.name }}</view>
        </view>
      </scroll-view>
      <view class="flex items-center justify-between">
        <text class="text-[10.5px] text-[#8E95A8]">每次开台送几份</text>
        <view class="k63-sm-stepper">
          <view class="k63-sm-step-btn" data-qa="shop-opengift-minus" @click="step(-1)">−</view>
          <text class="font-mono-num text-[14px] font-semibold text-[#F4F6FA] min-w-[34px] text-center" data-qa="shop-opengift-qty">{{ qty }}</text>
          <view class="k63-sm-step-btn" data-qa="shop-opengift-plus" @click="step(1)">+</view>
        </view>
      </view>
      <view class="text-[10.5px] text-[#8E95A8]">生效范围</view>
      <view class="grid grid-cols-4 gap-1.5">
        <view class="as-btn py-2 rounded-full text-[11px] text-center" :class="!areaIds.length ? 'btn-silver' : 'btn-dark'" data-qa="shop-opengift-area-all" @click="areaIds = []">全店</view>
        <view v-for="a in areas" :key="a.id" class="as-btn py-2 rounded-full text-[11px] text-center truncate" :class="areaIds.indexOf(a.id) >= 0 ? 'btn-silver' : 'btn-dark'" :data-qa="'shop-opengift-area-' + a.id" @click="toggleArea(a.id)">{{ a.name }}</view>
      </view>
      <view class="as-btn w-full py-3 rounded-full btn-vapor text-xs text-center" data-qa="shop-opengift-save" @click="save()">保存开台例送</view>
    </view>
  </view>
</template>
