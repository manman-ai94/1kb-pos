<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 客人端：请邻桌喝一杯（跨桌赠酒）。照 Gemini 原型 openCrossTableGiftModal() 里拼的那一段原样搬的。
// 原型里点一个选项就改 state.crossGiftForm 再把自己重画一遍；这里改 state 页面自己变。
// 打开之前的准备（没有邻桌就提示、默认选第一桌和第一款酒）还在 logic/guest.ts 的 openCrossTableGiftModal() 里。
import { computed } from 'vue'
import { state as _state, fmt, closeOverlay } from '../core'
import { live } from '../live'
import { commitCrossTableGift } from '../logic/guest'

const state = _state as any

function hasReqNoDefault(m: any): boolean {
  return live.on && Array.isArray(m._recipes) && m._recipes.some((g: any) => g.required && !(g.options || []).some((o: any) => o.isDefault))
}
function giftPrice(m: any): number {
  if (!m) return 0
  if (!live.on || !Array.isArray(m._recipes) || !m._recipes.length) return Number(m.price || 0)
  let extraFen = 0
  m._recipes.forEach((g: any) => {
    const defs = (g.options || []).filter((o: any) => o.isDefault)
    if (!defs.length) return
    const list = g.multiSelect ? defs : [defs[0]]
    list.forEach((o: any) => { extraFen += Number(o.extraPrice || 0) })
  })
  return Math.round(Number(m.price || 0) * 100 + extraFen) / 100
}

const neighbors = computed<any[]>(() => state.tables.filter((t: any) => (t.status === 'occupied' || t.status === 'precheck') && t.id !== state.guestTableId))
const giftMenu = computed<any[]>(() => state.menu.filter((m: any) => !m.isGroupPkg && !m.isCombo && !m.isBottle && !m.soldOut && m.cat !== '小食' && !hasReqNoDefault(m)))
const f = computed(() => state.crossGiftForm)
const chosenDrink = computed(() => giftMenu.value.find((m) => m.id === f.value.drinkId) || giftMenu.value[0])
const canSubmit = computed(() => !!(chosenDrink.value && neighbors.value.length > 0 && neighbors.value.some((n: any) => n.id === f.value.targetTable)))
const presets = ['这杯算我的，今晚开心', '敬邻桌一杯', '祝今晚微醺愉快']
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view @click="closeOverlay()" class="absolute inset-0 bg-black/80 backdrop-blur-sm"></view>
    <scroll-view scroll-y enhanced :show-scrollbar="false" class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] max-h-[86%] overflow-y-auto no-scrollbar">
      <view class="k64-sheet-pad p-5 pb-7 space-y-4">
        <view class="flex items-center justify-between">
          <view>
            <view class="font-serif-bar text-base text-[#F3F4F8]">请邻桌喝一杯</view>
            <view class="text-[10px] text-[#8E93A4] mt-0.5">微信先付后出 · 若邻桌婉拒，费用自动原路退回</view>
          </view>
          <view @click="closeOverlay()" class="w-8 h-8 rounded-full btn-dark text-xs flex items-center justify-center">✕</view>
        </view>

        <view>
          <view class="text-[11px] text-[#8E93A4] mb-2">1. 选择在座邻桌（仅显示桌号与人数，保护隐私）</view>
          <view class="grid grid-cols-2 gap-2">
            <view
              v-for="n in neighbors"
              :key="n.id"
              @click="state.crossGiftForm.targetTable = n.id"
              class="p-3 rounded-xl text-left flex items-center justify-between"
              :class="f.targetTable === n.id ? 'btn-silver' : 'btn-dark'"
            >
              <text class="font-display text-sm font-semibold">{{ n.id }}</text>
              <text class="text-[11px]" :class="f.targetTable === n.id ? 'text-[#060609]/70' : 'text-[#8E93A4]'">{{ n.area }} · {{ n.guests }}人</text>
            </view>
          </view>
        </view>

        <view>
          <view class="text-[11px] text-[#8E93A4] mb-2">2. 选择赠送酒款</view>
          <view class="space-y-1.5">
            <view
              v-for="m in giftMenu.slice(0, 4)"
              :key="m.id"
              @click="state.crossGiftForm.drinkId = m.id"
              class="w-full px-3.5 py-2.5 rounded-xl flex items-center justify-between text-xs"
              :class="f.drinkId === m.id ? 'card-crimson border-[#C4253D]/60' : 'btn-dark'"
            >
              <text class="font-serif-bar text-[#F3F4F8]">{{ m.name }}</text>
              <text class="font-mono-num text-[#CFD6E6]">{{ fmt(giftPrice(m)) }}</text>
            </view>
          </view>
        </view>

        <view class="space-y-2.5">
          <view class="flex items-center justify-between">
            <text class="text-[11px] text-[#8E93A4]">3. 署名与附言</text>
            <view class="flex gap-1.5">
              <view @click="state.crossGiftForm.anonymous = false" class="as-btn px-2.5 py-1 rounded-full text-[10px] text-center" :class="!f.anonymous ? 'btn-silver' : 'btn-dark'">署名 {{ state.guestTableId }} 桌</view>
              <view @click="state.crossGiftForm.anonymous = true" class="as-btn px-2.5 py-1 rounded-full text-[10px] text-center" :class="f.anonymous ? 'btn-silver' : 'btn-dark'">神秘邻桌</view>
            </view>
          </view>
          <view class="flex gap-1.5 flex-wrap">
            <view
              v-for="p in presets"
              :key="p"
              @click="state.crossGiftForm.message = p"
              class="as-btn px-2.5 py-1 rounded-full text-[10px] text-center"
              :class="f.message === p ? 'bg-white/[0.14] text-[#F3F4F8]' : 'btn-dark text-[#8E93A4]'"
            >{{ p }}</view>
          </view>
          <!-- 外面多包的这一层 view 原型里没有：tw62.css 的 space-y-* 认不到 input，不包的话上面 10 的间距就没了 -->
          <view><input :value="f.message" @input="state.crossGiftForm.message = ($event as any).detail.value" placeholder="写一句祝福语..." class="w-full px-3.5 py-2.5 rounded-xl bg-[#09090D] border border-white/[0.09] text-xs text-[#F3F4F8] outline-none" /></view>
        </view>

        <view v-if="canSubmit" @click="commitCrossTableGift()" class="as-btn w-full py-3.5 rounded-full btn-vapor text-sm text-center">
          微信支付 {{ fmt(giftPrice(chosenDrink)) }} · 送给 {{ f.targetTable }} 桌
        </view>
        <view v-else class="w-full py-3.5 rounded-full btn-dark text-xs text-[#7D8498] text-center">
          {{ neighbors.length ? '请先选择在座邻桌与酒水' : '暂无在座邻桌' }}
        </view>
      </view>
    </scroll-view>
  </view>
</template>
