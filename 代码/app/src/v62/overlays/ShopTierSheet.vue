<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 0.6.6 & 0.9.2 #3 手机管店 · 会员充卡快捷档位（支持每档配置附赠系统商品券：酒水 + 张数 + 有效天数）
import { computed, ref } from 'vue'
import { state as coreState, fmt, closeOverlay, showToast } from '../core'
import { live, shopSavePresets } from '../live'

const props = defineProps<{ idx: number }>()
const state = coreState as any
const tiers = computed<any[]>(() => (state.shop && state.shop.presets) || [])
const tr = computed<any>(() => (props.idx >= 0 ? tiers.value[props.idx] || null : null))
const pri = ref(tr.value ? String(tr.value.principal) : '')
const gif = ref(tr.value ? String(tr.value.gift) : '')
const tag = ref(tr.value ? tr.value.tag || '' : '')
const coupons = ref<{ productId: number; productName: string; quantity: number; validDays: number }[]>(
  tr.value && Array.isArray(tr.value.giftCoupons)
    ? tr.value.giftCoupons.map((c: any) => ({
        productId: Number(c.productId),
        productName: String(c.productName || ''),
        quantity: Math.max(1, Number(c.quantity || 1)),
        validDays: Math.max(0, Number(c.validDays || 0)),
      }))
    : []
)
const pickOpen = ref(false)
const pickQuery = ref('')
const delAsk = ref(false)
const val = (e: any) => String((e && e.detail && e.detail.value) || '')

const menuProducts = computed<any[]>(() =>
  (state.menu || []).filter((m: any) => !m.isGroupPkg && !m.isCombo && m._id).filter((m: any) => {
    const kw = pickQuery.value.trim().toLowerCase()
    return !kw || String(m.name || '').toLowerCase().includes(kw)
  })
)

function addCouponProduct(m: any) {
  const pid = Number(m._id)
  const hit = coupons.value.find((c) => c.productId === pid)
  if (hit) {
    hit.quantity = Math.min(20, hit.quantity + 1)
  } else {
    if (coupons.value.length >= 6) return showToast('每档最多配置 6 种赠送商品券', true)
    coupons.value.push({ productId: pid, productName: m.name, quantity: 1, validDays: 30 })
  }
  pickOpen.value = false
  pickQuery.value = ''
}

function stepCouponQty(idx: number, delta: number) {
  const c = coupons.value[idx]
  if (!c) return
  const next = c.quantity + delta
  if (next <= 0) coupons.value.splice(idx, 1)
  else c.quantity = Math.min(20, next)
}

function cycleValidDays(idx: number) {
  const c = coupons.value[idx]
  if (!c) return
  const seq = [30, 90, 180, 0]
  const pos = seq.indexOf(c.validDays)
  c.validDays = seq[(pos + 1) % seq.length]
}

async function save() {
  if (live.busy) return
  const one = {
    principal: Number(pri.value) || 0,
    gift: Math.max(0, Number(gif.value) || 0),
    tag: tag.value.trim(),
    giftCoupons: coupons.value.slice(),
  }
  const list = tiers.value.map((x: any) => ({
    principal: x.principal,
    gift: x.gift,
    tag: x.tag || '',
    giftCoupons: Array.isArray(x.giftCoupons) ? x.giftCoupons : [],
  }))
  if (tr.value) list[props.idx] = one
  else list.push(one)
  if (await shopSavePresets(list, `已保存快捷档位：充 ${fmt(one.principal)} 送 ${fmt(one.gift)}${one.giftCoupons.length ? ' · 含赠券' : ''}`)) closeOverlay()
}
async function del() {
  if (live.busy || !tr.value) return
  if (!delAsk.value) { delAsk.value = true; return }
  const list = tiers.value
    .filter((_: any, i: number) => i !== props.idx)
    .map((x: any) => ({
      principal: x.principal,
      gift: x.gift,
      tag: x.tag || '',
      giftCoupons: Array.isArray(x.giftCoupons) ? x.giftCoupons : [],
    }))
  if (await shopSavePresets(list, `已删除快捷档位：充 ${fmt(tr.value.principal)}`)) closeOverlay()
}
</script>

<template>
  <view v-if="live.on" class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/82 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative z-10 w-full sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 flex flex-col overflow-hidden" style="max-height:82%;" data-qa="shop-preset-sheet">
      <view class="flex items-center justify-between shrink-0 pb-2">
        <view class="text-sm font-semibold text-[#F4F6FA]">{{ tr ? '编辑充卡档位' : '新增充卡快捷档位' }}</view>
        <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center" data-qa="shop-preset-close" @click="closeOverlay()">✕</view>
      </view>
      <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="max-height:60vh;min-height:0;">
        <view class="space-y-3 pb-3">
          <view class="grid grid-cols-2 gap-2">
            <view class="text-[10px] text-[#8E95A8]">充值本金（元）</view>
            <view class="text-[10px] text-[#8E95A8]">赠送金额（元）</view>
          </view>
          <view class="grid grid-cols-2 gap-2">
            <input type="digit" :value="pri" placeholder="充值本金（元）" placeholder-style="color:#6A6E80" class="px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-sm text-[#F3F4F8]" data-qa="shop-preset-principal" @input="pri = val($event); delAsk = false" />
            <input type="digit" :value="gif" placeholder="赠送金额（元）" placeholder-style="color:#6A6E80" class="px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-sm text-[#F3F4F8]" data-qa="shop-preset-gift" @input="gif = val($event); delAsk = false" />
          </view>
          <view class="text-[10px] text-[#8E95A8]">短标（可不填，如 最热卖）</view>
          <input type="text" :value="tag" :maxlength="6" placeholder="最多 6 个字" placeholder-style="color:#6A6E80" class="w-full px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] text-xs text-[#F3F4F8]" data-qa="shop-preset-tag" @input="tag = val($event); delAsk = false" />

          <!-- 0.9.2 #3 本档附赠系统商品券 -->
          <view class="space-y-2 pt-1">
            <view class="flex items-center justify-between">
              <text class="text-[11px] text-[#8E95A8]">附赠系统商品券（可选）</text>
              <view class="as-btn px-2.5 py-1 rounded-full btn-dark text-[10.5px] text-[#CFD6E6]" data-qa="shop-preset-add-coupon" @click="pickOpen = !pickOpen">{{ pickOpen ? '收起酒单' : '+ 添加赠券商品' }}</view>
            </view>
            <view v-if="coupons.length" class="space-y-1.5">
              <view v-for="(c, ci) in coupons" :key="c.productId" class="px-3 py-2 rounded-xl bg-white/[0.04] border border-white/[0.08] flex items-center justify-between gap-2">
                <view class="min-w-0 flex-1">
                  <view class="text-xs text-[#F3F4F8] truncate">{{ c.productName }}</view>
                  <text class="text-[10px] text-[#8E95A8] underline" @click="cycleValidDays(ci)">{{ c.validDays > 0 ? c.validDays + ' 天有效（点切换）' : '长期有效（点切换）' }}</text>
                </view>
                <view class="flex items-center gap-1.5 shrink-0">
                  <view class="w-7 h-7 rounded-full btn-dark flex items-center justify-center text-xs" @click="stepCouponQty(ci, -1)">−</view>
                  <text class="text-xs font-mono-num w-5 text-center text-[#F3F4F8]">{{ c.quantity }}</text>
                  <view class="w-7 h-7 rounded-full btn-silver flex items-center justify-center text-xs" @click="stepCouponQty(ci, 1)">+</view>
                </view>
              </view>
            </view>
            <view v-if="pickOpen" class="p-2.5 rounded-2xl bg-[#08080C] border border-white/[0.08] space-y-2">
              <input :value="pickQuery" placeholder="搜酒水名添加赠券..." placeholder-style="color:#5E667A" class="w-full px-2.5 py-1.5 rounded-lg bg-white/[0.04] text-xs text-[#F3F4F8]" @input="pickQuery = val($event)" />
              <view class="grid grid-cols-2 gap-1.5" style="max-height:150px;overflow-y:auto;">
                <view v-for="m in menuProducts" :key="m.id" class="px-2.5 py-1.5 rounded-lg btn-dark text-[11px] text-[#CFD6E6] truncate" @click="addCouponProduct(m)">+ {{ m.name }}</view>
              </view>
            </view>
          </view>
        </view>
      </scroll-view>
      <view class="space-y-2 pt-2 border-t border-white/[0.06] shrink-0">
        <view class="as-btn w-full py-3 rounded-full btn-vapor text-xs text-center" data-qa="shop-preset-save" @click="save()">保存档位（同步到收银充值面板）</view>
        <view v-if="tr && tiers.length > 1" class="as-btn w-full py-3 rounded-full btn-dark text-xs text-center" :class="delAsk ? 'text-[#E5687D]' : ''" data-qa="shop-preset-del" @click="del()">{{ delAsk ? '再点一下确认删除' : '删除此档' }}</view>
      </view>
    </view>
  </view>
</template>
