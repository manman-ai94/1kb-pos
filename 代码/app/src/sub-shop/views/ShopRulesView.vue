<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 0.6.6 手机管店 · 提成与会员充卡档位：照 6.3 母本 renderShopRulesView() 搬的。只有真数据下才有。
// 跟母本不一样的地方：
//   · 母本点一下加减号就算存了；真后端每存一次就是一版新规则，所以这里先在页面上调，调完点"保存提成比例"才存（只有店主有加减号和保存）。
//   · 高毛利单品固定提成（0.6.7）店主能改：点一行改金额、行内删（再点一下确认）、"+ 新增"从酒单里挑。跟充卡档位一样在弹层里直接存（每存一次是一版新规则），
//     不跟上面两个比例的"保存提成比例"搅在一起；存的时候比例用后端现在的数，页面上还没存的加减不带进去也不会被冲掉。
//   · 团购套餐的每份提成这一页不画，保存时原样带回后端。
//   · 充卡档位的短标（0.6.7）可以不填，没填的标上写"第几档"。
//   · 没开通业绩提成、没开通会员储值的店，对应那一半写"未开通"。
import { computed, ref, watch } from 'vue'
import { state as coreState, fmt } from '../../v62/core'
import { closeShopScreen } from '../../v62/shopBridge'
import { live, loadShopRules, shopIsOwner, shopPerfOn, shopMemberOn, shopPresetReadable, shopSaveRates, shopSetSpecial, bpPct, shopSavePayCommission, PAY_COMM_DEFAULT, PAY_COMM_KEYS } from '../shopLive'
import { yuan } from '../../v62/live/shared'
import { openEditTopupTierModal, openShopSpecialSheet, openCouponTemplateModal } from '../../v62/logic/shop63'

const state = coreState as any
const shop = computed<any>(() => state.shop || {})
const rule = computed<any>(() => shop.value.rule)
const rulesMode = computed<string>(() => state._shopRulesMode || 'all')
const showComm = computed<boolean>(() => rulesMode.value !== 'topup')
const showTopup = computed<boolean>(() => rulesMode.value !== 'comm')
const pageTitle = computed<string>(() => {
  if (rulesMode.value === 'topup') return '充值活动与礼券'
  if (rulesMode.value === 'comm') return '提成与支付计提'
  return '提成与充卡档位'
})
const pageSubtitle = computed<string>(() => {
  if (rulesMode.value === 'topup') return '礼品券设置与会员充值快捷方案 · 支持按比例/赠积分'
  if (rulesMode.value === 'comm') return '全店默认提成、支付方式计提与单品固定提成'
  return '充卡算本金业绩 · 扣卡消费不重复算提成'
})
const owner = computed(() => shopIsOwner())
const perfOn = computed(() => shopPerfOn())
const memberOn = computed(() => shopMemberOn())
const presetOn = computed(() => shopPresetReadable())
// 页面上正在调的两个比例（万分之几）。后端的数一回来就对齐
const drink = ref(0)
const topup = ref(500)
const fromMonthStart = ref(false)
// 1.1.4 P0-3：严格仅当后端明确返回 rule 且 effectiveFrom 为空时才视为「未初始化」，加载中/加载失败绝不误判
const isRuleUninitialized = computed(() => perfOn.value && !!rule.value && !rule.value.effectiveFrom)
// 只在后端的比例真变了才对齐：改固定提成会重取规则，那时页面上还没存的加减不能被冲掉
watch(() => (rule.value ? (rule.value.rateBp || 0) + '/' + (rule.value.topupRateBp != null ? rule.value.topupRateBp : 500) + '/' + (rule.value.effectiveFrom || '') : ''), () => {
  const r = rule.value
  drink.value = (r && r.rateBp) || 0
  topup.value = r && r.topupRateBp != null ? r.topupRateBp : 500
}, { immediate: true })
const dirty = computed(() => !!rule.value && (drink.value !== (rule.value.rateBp || 0) || topup.value !== (rule.value.topupRateBp != null ? rule.value.topupRateBp : 500)))
// 一次加减 1%；后端认 0 到 50%
const clamp = (v: number) => Math.max(0, Math.min(5000, v))
function adjust(kind: string, delta: number) {
  if (kind === 'drink') drink.value = clamp(drink.value + delta * 100)
  else topup.value = clamp(topup.value + delta * 100)
}
// 1.1.4 P1-3：单品提成兼容固定金额(mode=1)与按实收比例(mode=2)，酒单上删掉了的不列
const specials = computed<any[]>(() => ((rule.value && rule.value.products) || []).filter((p: any) => !p.removed).map((p: any) => ({
  id: p.productId,
  name: p.name,
  mode: Number(p.mode || 1),
  fixed: yuan(p.amount),
  rateBp: Number(p.rateBp || 0),
})))
// 行内删除：第一下记住是哪一款，再点一下才真删
const delId = ref(0)
async function delSpecial(sp: any) {
  if (live.busy) return
  if (delId.value !== sp.id) { delId.value = sp.id; return }
  await shopSetSpecial(sp.id, null, `已去掉《${sp.name}》的固定提成`)
  delId.value = 0
}
// 点一行改金额（sp 是空就是新增）。只有店主
function editSpecial(sp: any) { if (!owner.value) return; delId.value = 0; openShopSpecialSheet(sp ? sp.id : 0) }
const tiers = computed<any[]>(() => (shop.value.plans && shop.value.plans.length ? shop.value.plans : shop.value.presets) || [])
const couponTemplates = computed<any[]>(() => shop.value.couponTemplates || [])
function planTitle(tr: any, i: number) {
  return tr.name || tr.tag || '第 ' + (i + 1) + ' 档'
}
function planChannels(tr: any) {
  const arr: string[] = []
  if (tr.allowCashier !== false) arr.push('收银')
  if (tr.allowWaiter !== false) arr.push('服务员')
  if (tr.allowMember !== false) arr.push('会员')
  return arr.join('/')
}

// 0.9.3 #12 支付方式计提：六个开关，只有店主能改；调完点保存才存（只影响以后新结清的单）
const PAY_COMM_LABEL: Record<string, string> = { wx: '微信支付', ali: '支付宝', cash: '现金', groupon: '团购', memberPrincipal: '会员本金消费', memberGift: '会员赠送消费' }
const payCommSaved = computed<Record<string, boolean>>(() => shop.value.payComm || PAY_COMM_DEFAULT)
const payCommDraft = ref<Record<string, boolean>>({ ...PAY_COMM_DEFAULT })
watch(() => JSON.stringify(payCommSaved.value), () => { payCommDraft.value = { ...payCommSaved.value } }, { immediate: true })
const payCommDirty = computed(() => PAY_COMM_KEYS.some((k) => payCommDraft.value[k] !== payCommSaved.value[k]))
function togglePayComm(k: string) {
  if (!owner.value) return
  payCommDraft.value = { ...payCommDraft.value, [k]: !payCommDraft.value[k] }
}
</script>

<template>
  <view v-if="live.on" class="flex-1 flex flex-col overflow-hidden fade-in" data-qa="shop-rules-view">
    <view class="k63-sub-head">
      <view class="flex items-center gap-2 min-w-0">
        <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs shrink-0 text-center" data-qa="shop-back" @click="closeShopScreen()">‹</view>
        <view class="min-w-0">
          <view class="text-sm font-semibold text-[#F4F6FA] truncate">{{ pageTitle }}</view>
          <view class="text-[10px] text-[#8E95A8]">{{ pageSubtitle }}</view>
        </view>
      </view>
    </view>

    <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar">
      <view class="px-[18px] py-3.5 pb-6 space-y-4">
        <view v-if="showComm" class="space-y-2" data-qa="shop-rules-rates">
          <view class="text-[10.5px] text-[#8E95A8] px-1">全店默认提成比例</view>
          <view v-if="!perfOn" class="k63-sm-card text-xs text-[#8E95A8]" data-qa="shop-rules-perf-off">未开通</view>
          <view v-else-if="!rule" class="k63-sm-card text-xs text-[#8E95A8] flex items-center justify-between gap-2" data-qa="shop-rules-loading">
            <text>{{ shop.rulesReady ? '提成规则加载失败，请重试' : '正在加载提成规则…' }}</text>
            <view v-if="shop.rulesReady" class="as-btn px-3 py-1 rounded-full btn-dark text-[11px] text-[#CFD6E6]" @click="loadShopRules()">重试</view>
          </view>
          <template v-else>
            <view
              v-if="isRuleUninitialized"
              class="px-3.5 py-2.5 rounded-2xl bg-[#C4253D]/15 border border-[#C4253D]/35 space-y-1"
              data-qa="shop-rules-uninit-banner"
            >
              <view class="text-xs font-semibold text-[#E06478]">尚未初始化全店提成规则</view>
              <view class="text-[10.5px] text-[#CFD6E6]">{{ owner ? '请先确认全店默认比例（可保持 0% 仅按单品固定提成），点下方按钮完成初始化后即可在商品页设置单品提成。' : '尚未初始化全店提成规则，请联系店主先完成初始化。' }}</view>
            </view>
            <view class="k63-sm-card space-y-3">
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
              <view
                v-if="owner && isRuleUninitialized && rule && rule.canBackdate"
                class="pt-3 border-t border-white/[0.06] flex items-center justify-between gap-2"
                data-qa="shop-rules-backdate-row"
                @click="fromMonthStart = !fromMonthStart"
              >
                <view class="min-w-0">
                  <view class="text-xs text-[#F4F6FA]">本月已结清订单也按此规则计算</view>
                  <view class="text-[10px] text-[#7D8498]">仅首次初始化可选，保存后不可更改</view>
                </view>
                <view class="as-btn px-3 py-1 rounded-full text-[10.5px] shrink-0" :class="fromMonthStart ? 'btn-silver font-semibold' : 'btn-dark text-[#8E95A8]'">{{ fromMonthStart ? '✓ 包含本月' : '仅新单' }}</view>
              </view>
            </view>
            <view
              v-if="owner && (isRuleUninitialized || dirty)"
              class="as-btn w-full py-3 rounded-full btn-vapor text-xs font-semibold text-center"
              data-qa="shop-rules-save"
              @click="!live.busy && shopSaveRates(drink, topup, fromMonthStart)"
            >{{ isRuleUninitialized ? '初始化全店提成规则' : '保存提成比例' }}</view>
          </template>
        </view>

        <view v-if="showComm && perfOn" class="space-y-2" data-qa="shop-rules-pay-comm">
          <view class="flex items-center justify-between px-1">
            <text class="text-[10.5px] text-[#8E95A8]">支付方式计提（改了只影响以后新结清的单）</text>
            <text class="text-[10px] text-[#CFD6E6]">{{ owner ? '店主可改' : '只有店主能改' }}</text>
          </view>
          <view class="k63-sm-card">
            <view v-for="k in PAY_COMM_KEYS" :key="k" class="k63-sm-div-row gap-2">
              <text class="text-[#EEF1F7] truncate">{{ PAY_COMM_LABEL[k] }}</text>
              <view v-if="owner" class="as-btn px-3 py-1 rounded-full text-[10.5px] text-center shrink-0" :class="payCommDraft[k] ? 'btn-silver' : 'btn-dark'" :data-qa="'pay-comm-' + k" @click="togglePayComm(k)">{{ payCommDraft[k] ? '计提' : '不计提' }}</view>
              <text v-else class="text-[10.5px] shrink-0" :class="payCommDraft[k] ? 'text-[#F4F6FA]' : 'text-[#7D8498]'" :data-qa="'pay-comm-' + k">{{ payCommDraft[k] ? '计提' : '不计提' }}</text>
            </view>
          </view>
          <view v-if="shop.payComm && !shop.payCommReady" class="text-[10px] text-[#7D8498] px-1" data-qa="pay-comm-not-ready">后端还没接上，先按默认显示（会员本金、会员赠送不计提）</view>
          <view v-if="owner && payCommDirty" class="as-btn w-full py-3 rounded-full btn-vapor text-xs text-center" data-qa="pay-comm-save" @click="!live.busy && shopSavePayCommission(payCommDraft)">保存支付方式计提</view>
        </view>

        <view v-if="showComm && perfOn && rule && !isRuleUninitialized && (specials.length || owner)" class="space-y-2" data-qa="shop-rules-specials">
          <view class="flex items-center justify-between px-1">
            <text class="text-[10.5px] text-[#8E95A8]">高毛利单品专项提成（优先于全店比例）</text>
            <text v-if="owner" class="text-[10.5px] k63-c-peach" data-qa="shop-special-add" @click="editSpecial(null)">+ 新增</text>
            <text v-else class="text-[10px] text-[#CFD6E6]">{{ specials.length }} 款</text>
          </view>
          <view v-if="specials.length" class="k63-sm-card">
            <view v-for="sp in specials" :key="sp.id" class="k63-sm-div-row gap-2">
              <view class="min-w-0 flex-1 flex items-center justify-between gap-2" :data-qa="'shop-special-' + sp.id" @click="editSpecial(sp)">
                <text class="text-[#EEF1F7] truncate">{{ sp.name }}</text>
                <text class="font-mono-num k63-c-rose shrink-0">{{ sp.mode === 2 ? ('按实收提 ' + bpPct(sp.rateBp) + '%') : ('每瓶提 +' + fmt(sp.fixed)) }}{{ owner ? ' ›' : '' }}</text>
              </view>
              <text v-if="owner" class="text-[10px] shrink-0" :class="delId === sp.id ? 'text-[#E5687D]' : 'text-[#8E95A8]'" :data-qa="'shop-special-del-' + sp.id" @click="delSpecial(sp)">{{ delId === sp.id ? '再点一下确认' : '删除' }}</text>
            </view>
          </view>
          <view v-else class="k63-sm-card text-xs text-[#8E95A8]">还没有固定提成的酒</view>
        </view>

        <!-- 1.0.6 #5b & #6 礼品券设置卡片（商品券 / 代金券，图形券卡展示） -->
        <view v-if="showTopup && memberOn && presetOn" class="space-y-2" data-qa="shop-rules-coupons">
          <view class="flex items-center justify-between px-1">
            <text class="text-[10.5px] text-[#8E95A8]">礼品券设置（可关联充值赠送或核销）</text>
            <text v-if="owner" class="text-[10.5px] k63-c-peach" data-qa="shop-coupon-add" @click="openCouponTemplateModal(0, 1)">+ 添加礼券</text>
          </view>
          <view v-if="!couponTemplates.length" class="k63-sm-card py-4 text-center space-y-2">
            <view class="text-xs text-[#8E95A8]">还没有礼品券，可建商品券或代金券</view>
            <view v-if="owner" class="flex items-center justify-center gap-2">
              <view class="as-btn px-3 py-1.5 rounded-full btn-silver text-[11px]" @click="openCouponTemplateModal(0, 1)">+ 商品券</view>
              <view class="as-btn px-3 py-1.5 rounded-full btn-dark text-[11px] text-[#CFD6E6]" @click="openCouponTemplateModal(0, 2)">+ 代金券</view>
            </view>
          </view>
          <view v-else class="grid grid-cols-2 gap-2">
            <view
              v-for="tpl in couponTemplates"
              :key="tpl.id"
              class="k63-sm-tier-card text-left space-y-1.5"
              :class="tpl.enabled === false ? 'opacity-50' : ''"
              @click="owner && openCouponTemplateModal(tpl.id, tpl.couponType)"
            >
              <view class="flex items-center justify-between gap-1">
                <text class="k63-sm-tier-pill">{{ tpl.couponType === 2 ? '代金券' : '商品券' }}</text>
                <text class="text-[9.5px] text-[#8E95A8]">{{ tpl.enabled === false ? '停用' : '余 ' + Math.max(0, (tpl.totalStock || 0) - (tpl.issuedCount || 0)) }}</text>
              </view>
              <view class="text-xs font-semibold text-[#F4F6FA] truncate">{{ tpl.name }}</view>
              <view v-if="tpl.couponType === 2" class="font-mono-num text-[11px] k63-c-peach">抵 {{ fmt(tpl.faceValue) }} · 不计实收</view>
              <view v-else class="text-[10.5px] text-[#CFD6E6] truncate">{{ tpl.productName || '关联商品券' }}</view>
            </view>
          </view>
        </view>

        <!-- 1.0.6 #5c/d/e/g/h 会员充值活动方案（不限档位数量，支持固定方案 + 按比例赠送 + 赠积分 + 礼券） -->
        <view v-if="showTopup && (!memberOn || presetOn)" class="space-y-2" data-qa="shop-rules-presets">
          <view class="flex items-center justify-between px-1">
            <text class="text-[10.5px] text-[#8E95A8]">会员充值快捷方案（不限数量 · 支持按比例/赠积分/礼券）</text>
            <text v-if="memberOn && owner" class="text-[10.5px] k63-c-peach" data-qa="shop-preset-add" @click="openEditTopupTierModal(-1)">+ 新增方案</text>
          </view>
          <view v-if="!memberOn" class="k63-sm-card text-xs text-[#8E95A8]" data-qa="shop-rules-member-off">未开通</view>
          <view v-else class="grid grid-cols-2 gap-2">
            <view v-for="(tr, i) in tiers" :key="(tr.id || i) + '-' + tr.principal" class="k63-sm-tier-card text-left space-y-1" :data-qa="'shop-preset-' + tr.principal" @click="owner && openEditTopupTierModal(i)">
              <view class="flex items-center justify-between gap-1">
                <text class="k63-sm-tier-pill truncate">{{ planTitle(tr, i) }}</text>
                <text v-if="owner" class="text-[10px] text-[#8E95A8] shrink-0">改 ›</text>
              </view>
              <template v-if="tr.presetType === 2">
                <view class="font-mono-num text-[14px] font-semibold text-[#F4F6FA]">满 {{ fmt(tr.minAmount || 0) }}{{ tr.maxAmount ? '~' + fmt(tr.maxAmount) : '+' }}</view>
                <view class="font-mono-num text-[11px] k63-c-peach">按比例送 {{ bpPct(tr.giftRateBp || 0) }}%{{ tr.pointsRateBp ? ' · 积 ' + bpPct(tr.pointsRateBp) + '%' : '' }}</view>
              </template>
              <template v-else>
                <view class="font-mono-num text-[16px] font-semibold text-[#F4F6FA]">充 {{ fmt(tr.principal) }}</view>
                <view class="font-mono-num text-[11px] k63-c-peach">送 {{ fmt(tr.gift) }}{{ tr.giftPoints > 0 ? ' · +' + tr.giftPoints + '分' : '' }}</view>
              </template>
              <view class="text-[9.5px] text-[#7D8498] truncate">{{ planChannels(tr) }}{{ (tr.giftTemplates && tr.giftTemplates.length) ? ' · 赠礼券×' + tr.giftTemplates.length : '' }}</view>
            </view>
          </view>
        </view>
      </view>
    </scroll-view>
  </view>
</template>
