<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 0.6.6 手机管店 · 酒单与一键沽清：照 6.3 母本 renderShopMenuView() 搬的。只有真数据下才有。
// 跟母本不一样的地方：分类是这家店自己的分类（母本写死四个）；
// 已下架的酒也列出来（写"已下架"，不出沽清按钮：后端不让对下架的酒点沽清）。
import { computed, ref } from 'vue'
import { state as coreState, fmt } from '../core'
import { live, shopToggleSoldOut, shopCommNote } from '../live'
import { openEditDrinkModal } from '../logic/shop63'

const state = coreState as any
const shop = computed<any>(() => state.shop || {})
const all = computed<any[]>(() => shop.value.products || [])
const cats = computed<any[]>(() => shop.value.cats || [])
// 选中的分类：0 是全部
const cat = ref(0)
const list = computed<any[]>(() => (cat.value === 0 ? all.value : all.value.filter((m: any) => m.catId === cat.value)).map((m: any) => ({ ...m, note: shopCommNote(m.id) })))
const onCnt = computed(() => all.value.filter((x: any) => !x.soldOut && !x.off).length)
const outCnt = computed(() => all.value.filter((x: any) => x.soldOut).length)
</script>

<template>
  <view v-if="live.on" class="flex-1 flex flex-col overflow-hidden fade-in" data-qa="shop-menu-view">
    <view class="k63-sub-head">
      <view class="flex items-center gap-2 min-w-0">
        <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs shrink-0 text-center" data-qa="shop-back" @click="state.subScreen = null">‹</view>
        <view class="min-w-0">
          <view class="text-sm font-semibold text-[#F4F6FA] truncate">酒单与沽清</view>
          <view class="text-[10px] text-[#8E95A8]">在售 {{ onCnt }} 款 · 已沽清 {{ outCnt }} 款</view>
        </view>
      </view>
    </view>

    <view class="k63-sm-action-bar">
      <view class="k63-sm-chip-row no-scrollbar">
        <view class="k63-sm-chip" :class="cat === 0 ? 'k63-sm-chip-on' : ''" data-qa="shop-menu-cat-all" @click="cat = 0">全部</view>
        <view v-for="c in cats" :key="c.id" class="k63-sm-chip" :class="cat === c.id ? 'k63-sm-chip-on' : ''" :data-qa="'shop-menu-cat-' + c.id" @click="cat = c.id">{{ c.name }}</view>
      </view>
      <view class="k63-sm-add-btn" data-qa="shop-menu-add" @click="openEditDrinkModal(0)">+ 上新酒</view>
    </view>

    <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar">
      <view class="px-[18px] pb-6 space-y-2">
        <view v-for="m in list" :key="m.id" class="k63-sm-card flex items-center justify-between gap-2.5" :class="m.soldOut || m.off ? 'k63-sm-card-off' : ''" :data-qa="'shop-menu-row-' + m.id">
          <view class="min-w-0 flex-1" :data-qa="'shop-menu-edit-' + m.id" @click="openEditDrinkModal(m.id)">
            <view class="flex items-center gap-1.5">
              <text class="text-[13.5px] font-medium text-[#F4F6FA] truncate">{{ m.name }}</text>
              <text v-if="m.canStore" class="k63-sm-perm k63-sm-perm-amber">可存酒</text>
              <text v-if="m.soldOut" class="k63-sm-perm k63-sm-perm-red">已沽清</text>
              <text v-if="m.off" class="k63-sm-perm">已下架</text>
            </view>
            <view class="text-[10.5px] text-[#7D8498] mt-0.5 flex items-center gap-2">
              <text>{{ m.cat }}</text>
              <text v-if="m.note">·</text>
              <text v-if="m.note" class="font-mono-num">{{ m.note }}</text>
            </view>
          </view>
          <view class="flex items-center gap-2.5 shrink-0">
            <text class="font-mono-num text-[15px] font-medium text-[#E5E8F0]" @click="openEditDrinkModal(m.id)">{{ fmt(m.price) }}</text>
            <view v-if="!m.off" class="k63-sm-soldout-btn" :class="m.soldOut ? 'k63-sm-soldout-on' : 'k63-sm-soldout-off'" :data-qa="'shop-menu-soldout-' + m.id" @click="!live.busy && shopToggleSoldOut(m)">{{ m.soldOut ? '恢复上架' : '沽清' }}</view>
          </view>
        </view>
      </view>
    </scroll-view>
  </view>
</template>
