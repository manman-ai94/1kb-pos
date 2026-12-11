<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 0.6.6 手机管店 · 提成与会员充卡档位：照 6.3 母本 renderShopRulesView() 搬的。只有真数据下才有。
// 跟母本不一样的地方：
//   · 母本点一下加减号就算存了；真后端每存一次就是一版新规则，所以这里先在页面上调，调完点"保存提成比例"才存（只有店主有加减号和保存）。
//   · 高毛利单品固定提成只看不改（母本也只是一张清单）；团购套餐的每份提成这一页不画，保存时原样带回后端。
//   · 充卡档位后端只有本金和赠送，没有母本里"尝鲜档 / 最热卖"那个短标，标上写的是"第几档"。
//   · 没开通业绩提成、没开通会员储值的店，对应那一半写"未开通"。
import { computed, ref, watch } from 'vue'
import { state as coreState, fmt } from '../core'
import { live, shopIsOwner, shopPerfOn, shopMemberOn, shopPresetReadable, shopSaveRates, bpPct } from '../live'
import { yuan } from '../live/shared'
import { openEditTopupTierModal } from '../logic/shop63'

const state = coreState as any
const shop = computed<any>(() => state.shop || {})
const rule = computed<any>(() => shop.value.rule)
const owner = computed(() => shopIsOwner())
const perfOn = computed(() => shopPerfOn())
const memberOn = computed(() => shopMemberOn())
const presetOn = computed(() => shopPresetReadable())
// 页面上正在调的两个比例（万分之几）。后端的数一回来就对齐
const drink = ref(0)
const topup = ref(0)
watch(rule, (r) => { drink.value = (r && r.rateBp) || 0; topup.value = (r && r.topupRateBp) || 0 }, { immediate: true })
const dirty = computed(() => !!rule.value && (drink.value !== (rule.value.rateBp || 0) || topup.value !== (rule.value.topupRateBp || 0)))
// 一次加减 1%；后端认 0 到 50%
const clamp = (v: number) => Math.max(0, Math.min(5000, v))
function adjust(kind: string, delta: number) {
  if (kind === 'drink') drink.value = clamp(drink.value + delta * 100)
  else topup.value = clamp(topup.value + delta * 100)
}
// 高毛利单品固定提成：酒单上删掉了的不列
const specials = computed<any[]>(() => ((rule.value && rule.value.products) || []).filter((p: any) => !p.removed).map((p: any) => ({ id: p.productId, name: p.name, fixed: yuan(p.amount) })))
const tiers = computed<any[]>(() => shop.value.presets || [])
</script>

<template>
  <view v-if="live.on" class="flex-1 flex flex-col overflow-hidden fade-in" data-qa="shop-rules-view">
    <view class="k63-sub-head">
      <view class="flex items-center gap-2 min-w-0">
        <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs shrink-0 text-center" data-qa="shop-back" @click="state.subScreen = null">‹</view>
        <view class="min-w-0">
          <view class="text-sm font-semibold text-[#F4F6FA] truncate">提成与充卡档位</view>
          <view class="text-[10px] text-[#8E95A8]">充卡算本金业绩 · 扣卡消费不重复算提成</view>
        </view>
      </view>
    </view>

    <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar">
      <view class="px-[18px] py-3.5 pb-6 space-y-4">
        <view class="space-y-2" data-qa="shop-rules-rates">
          <view class="text-[10.5px] text-[#8E95A8] px-1">全店默认提成比例</view>
          <view v-if="!perfOn" class="k63-sm-card text-xs text-[#8E95A8]" data-qa="shop-rules-perf-off">未开通</view>
          <view v-else-if="rule" class="k63-sm-card space-y-3">
            <view class="flex items-center justify-between">
              <view>
                <view class="text-[13px] font-medium text-[#F4F6FA]">全店酒水实收提成</view>
                <view class="text-[10px] text-[#7D8498] mt-0.5">客人扫码单 100% 归属桌台负责员工</view>
              </view>
              <view v-if="owner" class="k63-sm-stepper">
                <view class="k63-sm-step-btn" data-qa="shop-rules-drink-minus" @click="adjust('drink', -1)">−</view>
                <text class="font-mono-num text-[14px] font-semibold text-[#F4F6FA] min-w-[34px] text-center" data-qa="shop-rules-drink">{{ bpPct(drink) }}%</text>
                <view class="k63-sm-step-btn" data-qa="shop-rules-drink-plus" @click="adjust('drink', 1)">+</view>
              </view>
              <text v-else class="font-mono-num text-[14px] font-semibold text-[#F4F6FA] min-w-[34px] text-center" data-qa="shop-rules-drink">{{ bpPct(drink) }}%</text>
            </view>
            <view class="pt-3 border-t border-white/[0.06] flex items-center justify-between">
              <view>
                <view class="text-[13px] font-medium k63-c-peach">会员充卡本金提成</view>
                <view class="text-[10px] text-[#7D8498] mt-0.5">只按实收本金算（不含赠金 · 撤回自动冲回）</view>
              </view>
              <view v-if="owner" class="k63-sm-stepper">
                <view class="k63-sm-step-btn" data-qa="shop-rules-topup-minus" @click="adjust('topup', -1)">−</view>
                <text class="font-mono-num text-[14px] font-semibold k63-c-peach min-w-[34px] text-center" data-qa="shop-rules-topup">{{ bpPct(topup) }}%</text>
                <view class="k63-sm-step-btn" data-qa="shop-rules-topup-plus" @click="adjust('topup', 1)">+</view>
              </view>
              <text v-else class="font-mono-num text-[14px] font-semibold k63-c-peach min-w-[34px] text-center" data-qa="shop-rules-topup">{{ bpPct(topup) }}%</text>
            </view>
          </view>
          <view v-if="perfOn && owner && dirty" class="as-btn w-full py-3 rounded-full btn-vapor text-xs text-center" data-qa="shop-rules-save" @click="!live.busy && shopSaveRates(drink, topup)">保存提成比例</view>
        </view>

        <view v-if="perfOn && specials.length" class="space-y-2" data-qa="shop-rules-specials">
          <view class="flex items-center justify-between px-1">
            <text class="text-[10.5px] text-[#8E95A8]">高毛利整瓶固定提成（优先于全店比例）</text>
            <text class="text-[10px] text-[#CFD6E6]">{{ specials.length }} 款</text>
          </view>
          <view class="k63-sm-card">
            <view v-for="sp in specials" :key="sp.id" class="k63-sm-div-row">
              <text class="text-[#EEF1F7]">{{ sp.name }}</text>
              <text class="font-mono-num k63-c-rose">每瓶提 +{{ fmt(sp.fixed) }}</text>
            </view>
          </view>
        </view>

        <view v-if="!memberOn || presetOn" class="space-y-2" data-qa="shop-rules-presets">
          <view class="flex items-center justify-between px-1">
            <text class="text-[10.5px] text-[#8E95A8]">会员充值快捷档位（防暗场手抖输错赠送）</text>
            <text v-if="memberOn && owner && tiers.length < 6" class="text-[10.5px] k63-c-peach" data-qa="shop-preset-add" @click="openEditTopupTierModal(-1)">+ 新增档位</text>
          </view>
          <view v-if="!memberOn" class="k63-sm-card text-xs text-[#8E95A8]" data-qa="shop-rules-member-off">未开通</view>
          <view v-else class="grid grid-cols-2 gap-2">
            <view v-for="(tr, i) in tiers" :key="tr.principal" class="k63-sm-tier-card text-left space-y-1" :data-qa="'shop-preset-' + tr.principal" @click="owner && openEditTopupTierModal(i)">
              <view class="flex items-center justify-between">
                <text class="k63-sm-tier-pill">第 {{ i + 1 }} 档</text>
                <text v-if="owner" class="text-[10px] text-[#8E95A8]">改 ›</text>
              </view>
              <view class="font-mono-num text-[16px] font-semibold text-[#F4F6FA]">充 {{ fmt(tr.principal) }}</view>
              <view class="font-mono-num text-[11px] k63-c-peach">送 {{ fmt(tr.gift) }} · 到账 {{ fmt(tr.principal + tr.gift) }}</view>
            </view>
          </view>
        </view>
      </view>
    </scroll-view>
  </view>
</template>
