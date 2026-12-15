<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 0.6.6 手机管店 · 上新酒 / 改酒：照 6.3 母本 openEditDrinkModal() 搬的。drinkId 是 0 就是上新酒。
// 跟母本不一样：分类是这家店自己的分类；售价那一格占整行；"可存酒"母本是一个来回按的钮，这里是两个胶囊（0.6.7 后端的酒品上有了 canStore）。
// 售价填的是元，提交时换成分；改价只影响以后新下的单（后端的规矩）。
import { computed, ref } from 'vue'
import { state as coreState, closeOverlay } from '../core'
import { live, shopSaveDrink } from '../live'

const props = defineProps<{ drinkId: number }>()
const state = coreState as any
const m = computed<any>(() => (props.drinkId ? ((state.shop && state.shop.products) || []).find((x: any) => x.id === props.drinkId) : null))
const cats = computed<any[]>(() => (state.shop && state.shop.cats) || [])
const name = ref(m.value ? m.value.name : '')
const price = ref(m.value ? String(m.value.price) : '')
const catId = ref<number>(m.value ? m.value.catId : cats.value.length ? cats.value[0].id : 0)
// 0.6.7 可存酒：上新酒默认不可存
const canStore = ref<boolean>(m.value ? !!m.value.canStore : false)
// 0.9.3 #11 这款酒算不算业绩（计提）：默认算。能进这一页的（店主、有后台管理的）就能改
const commissionable = ref<boolean>(m.value ? m.value.commissionable !== false : true)
const val = (e: any) => String(e.detail.value || '')
async function save() {
  if (live.busy) return
  if (await shopSaveDrink({ id: props.drinkId || undefined, name: name.value, price: price.value, catId: catId.value, canStore: canStore.value, commissionable: commissionable.value })) closeOverlay()
}
</script>

<template>
  <view v-if="live.on" class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/82 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-3" data-qa="shop-drink-sheet">
      <view class="flex items-center justify-between">
        <view class="text-sm font-semibold text-[#F4F6FA]">{{ m ? '编辑酒品 · ' + m.name : '手机上新酒' }}</view>
        <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center" data-qa="shop-drink-close" @click="closeOverlay()">✕</view>
      </view>
      <input type="text" :value="name" :maxlength="64" placeholder="酒品名称（如 伯爵茶酸酒）" placeholder-style="color:#6A6E80" class="w-full px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] text-xs text-[#F3F4F8]" data-qa="shop-drink-name" @input="name = val($event)" />
      <input type="digit" :value="price" placeholder="售价（元）" placeholder-style="color:#6A6E80" class="w-full px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-sm text-[#F3F4F8]" data-qa="shop-drink-price" @input="price = val($event)" />
      <view class="grid grid-cols-4 gap-1.5">
        <view v-for="c in cats" :key="c.id" class="as-btn py-2 rounded-full text-[10.5px] text-center" :class="c.id === catId ? 'btn-silver' : 'btn-dark'" :data-qa="'shop-drink-cat-' + c.id" @click="catId = c.id">{{ c.name }}</view>
      </view>
      <view class="grid grid-cols-2 gap-2">
        <view class="as-btn py-2 rounded-full text-[11px] text-center" :class="canStore ? 'btn-silver' : 'btn-dark'" data-qa="shop-drink-store-yes" @click="canStore = true">整瓶可存酒</view>
        <view class="as-btn py-2 rounded-full text-[11px] text-center" :class="!canStore ? 'btn-silver' : 'btn-dark'" data-qa="shop-drink-store-no" @click="canStore = false">不可存</view>
      </view>
      <view class="flex items-center justify-between px-1">
        <view class="min-w-0">
          <view class="text-xs text-[#F4F6FA]">计提业绩</view>
          <view class="text-[10px] text-[#7D8498]">关掉后这款酒卖的钱不算业绩</view>
        </view>
        <view class="as-btn px-3.5 py-1.5 rounded-full text-[11px] text-center shrink-0" :class="commissionable ? 'btn-silver' : 'btn-dark'" data-qa="drink-commissionable" @click="commissionable = !commissionable">{{ commissionable ? '计提' : '不计提' }}</view>
      </view>
      <view class="as-btn w-full py-3 rounded-full btn-vapor text-xs text-center" data-qa="shop-menu-save" @click="save()">{{ m ? '保存修改（同步点单页）' : '立即上架酒单' }}</view>
    </view>
  </view>
</template>
