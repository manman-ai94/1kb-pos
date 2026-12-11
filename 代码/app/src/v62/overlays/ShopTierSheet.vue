<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 0.6.6 手机管店 · 会员充卡快捷档位：照 6.3 母本 openEditTopupTierModal() 搬的。idx 是改第几档（从 0 数），-1 是新增。只有店主。
// 后端是整表替换（1 到 6 档、本金不重复）：这里把改完的整张表交回去，存完重新取。
// 跟母本不一样：短标可以不填（0.6.7 加的，最多 6 个字；不填的档位卡上写"第几档"）；多一个"删除此档"（母本没有删，但最多 6 档，得能删；要再点一下确认，只剩一档时不出）；新增时不预填数。
import { computed, ref } from 'vue'
import { state as coreState, fmt, closeOverlay } from '../core'
import { live, shopSavePresets } from '../live'

const props = defineProps<{ idx: number }>()
const state = coreState as any
const tiers = computed<any[]>(() => (state.shop && state.shop.presets) || [])
const tr = computed<any>(() => (props.idx >= 0 ? tiers.value[props.idx] || null : null))
const pri = ref(tr.value ? String(tr.value.principal) : '')
const gif = ref(tr.value ? String(tr.value.gift) : '')
const tag = ref(tr.value ? tr.value.tag || '' : '')
const delAsk = ref(false)
const val = (e: any) => String(e.detail.value || '')
async function save() {
  if (live.busy) return
  const one = { principal: Number(pri.value) || 0, gift: Math.max(0, Number(gif.value) || 0), tag: tag.value.trim() }
  const list = tiers.value.map((x: any) => ({ principal: x.principal, gift: x.gift, tag: x.tag || '' }))
  if (tr.value) list[props.idx] = one
  else list.push(one)
  if (await shopSavePresets(list, `已保存快捷档位：充 ${fmt(one.principal)} 送 ${fmt(one.gift)}`)) closeOverlay()
}
async function del() {
  if (live.busy || !tr.value) return
  if (!delAsk.value) { delAsk.value = true; return }
  const list = tiers.value.filter((_: any, i: number) => i !== props.idx).map((x: any) => ({ principal: x.principal, gift: x.gift, tag: x.tag || '' }))
  if (await shopSavePresets(list, `已删除快捷档位：充 ${fmt(tr.value.principal)}`)) closeOverlay()
}
</script>

<template>
  <view v-if="live.on" class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/82 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-3" data-qa="shop-preset-sheet">
      <view class="flex items-center justify-between">
        <view class="text-sm font-semibold text-[#F4F6FA]">{{ tr ? '编辑充卡档位' : '新增充卡快捷档位' }}</view>
        <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center" data-qa="shop-preset-close" @click="closeOverlay()">✕</view>
      </view>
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
      <view class="as-btn w-full py-3 rounded-full btn-vapor text-xs text-center" data-qa="shop-preset-save" @click="save()">保存档位（同步到收银充值面板）</view>
      <view v-if="tr && tiers.length > 1" class="as-btn w-full py-3 rounded-full btn-dark text-xs text-center" :class="delAsk ? 'text-[#E5687D]' : ''" data-qa="shop-preset-del" @click="del()">{{ delAsk ? '再点一下确认删除' : '删除此档' }}</view>
    </view>
  </view>
</template>
