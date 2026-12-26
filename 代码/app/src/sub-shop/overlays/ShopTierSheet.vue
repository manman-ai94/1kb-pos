<script setup lang="ts">
defineOptions({ options: { virtualHost: true } })
// 1.0.6 #5 会员充值方案弹层：高度同开台卡片（k63-td-tall），支持固定方案/按比例赠送、赠积分、适用端三勾、赠送礼券设置
import { computed, ref } from 'vue'
import { state as coreState, fmt, closeOverlay, showToast } from '../../v62/core'
import { live, shopSavePlans } from '../shopLive'

const props = defineProps<{ idx: number }>()
const state = coreState as any
const shop = computed<any>(() => state.shop || {})
const plans = computed<any[]>(() => (shop.value.plans && shop.value.plans.length ? shop.value.plans : shop.value.presets) || [])
const tr = computed<any>(() => (props.idx >= 0 ? plans.value[props.idx] || null : null))
const couponTemplates = computed<any[]>(() => (shop.value.couponTemplates || []).filter((t: any) => t.enabled !== false))

const name = ref<string>(tr.value ? (tr.value.name || tr.value.tag || '') : '')
const presetType = ref<number>(tr.value && tr.value.presetType === 2 ? 2 : 1)
const pri = ref<string>(tr.value && tr.value.principal > 0 ? String(tr.value.principal) : '')
const gif = ref<string>(tr.value && tr.value.gift > 0 ? String(tr.value.gift) : '0')
const giftPoints = ref<string>(tr.value && tr.value.giftPoints > 0 ? String(tr.value.giftPoints) : '0')

const minAmt = ref<string>(tr.value && tr.value.minAmount != null ? String(tr.value.minAmount) : '0')
const maxAmt = ref<string>(tr.value && tr.value.maxAmount != null ? String(tr.value.maxAmount) : '')
const giftRatePct = ref<string>(tr.value && tr.value.giftRateBp > 0 ? String(tr.value.giftRateBp / 100) : '')
const pointsRatePct = ref<string>(tr.value && tr.value.pointsRateBp > 0 ? String(tr.value.pointsRateBp / 100) : '')

const tag = ref<string>(tr.value ? tr.value.tag || '' : '')
const allowCashier = ref<boolean>(tr.value ? tr.value.allowCashier !== false : true)
const allowWaiter = ref<boolean>(tr.value ? tr.value.allowWaiter !== false : true)
const allowMember = ref<boolean>(tr.value ? tr.value.allowMember !== false : true)

const giftTemplates = ref<{ templateId: number; templateName: string; couponType: number; quantity: number }[]>(
  tr.value && Array.isArray(tr.value.giftTemplates)
    ? tr.value.giftTemplates.map((g: any) => ({
        templateId: Number(g.templateId),
        templateName: String(g.templateName || ''),
        couponType: g.couponType === 2 ? 2 : 1,
        quantity: Math.max(1, Number(g.quantity || 1)),
      }))
    : [],
)
const tplPickOpen = ref(false)
const delAsk = ref(false)
const val = (e: any) => String((e && e.detail && e.detail.value) || '')

function tplNameOf(id: number, fallback: string) {
  const hit = (shop.value.couponTemplates || []).find((x: any) => Number(x.id) === Number(id))
  return hit ? hit.name : (fallback || '礼券 #' + id)
}

function addGiftTemplate(tpl: any) {
  const tid = Number(tpl.id)
  const hit = giftTemplates.value.find((g) => g.templateId === tid)
  if (hit) {
    hit.quantity = Math.min(20, hit.quantity + 1)
  } else {
    if (giftTemplates.value.length >= 10) return showToast('单方案最多挂 10 种礼品券', true)
    giftTemplates.value.push({
      templateId: tid,
      templateName: tpl.name,
      couponType: tpl.couponType === 2 ? 2 : 1,
      quantity: 1,
    })
  }
  tplPickOpen.value = false
}

function stepTplQty(i: number, delta: number) {
  const item = giftTemplates.value[i]
  if (!item) return
  const next = item.quantity + delta
  if (next <= 0) giftTemplates.value.splice(i, 1)
  else item.quantity = Math.min(20, next)
}

async function save() {
  if (live.busy) return
  if (shop.value.plansLoadFailed) return showToast('充值方案列表加载失败，请返回刷新后再保存', true)
  if (presetType.value === 1) {
    if (!(Number(pri.value) >= 1)) return showToast('固定方案充值本金至少 1 元', true)
  } else {
    if (!(Number(giftRatePct.value) > 0)) return showToast('按比例赠送请填写大于 0 的赠金比例（%）', true)
  }
  const one: any = {
    id: tr.value && tr.value.id ? tr.value.id : undefined,
    name: name.value.trim() || (presetType.value === 2 ? '比例充值方案' : `充${Number(pri.value) || 0}方案`),
    presetType: presetType.value,
    principal: presetType.value === 1 ? Number(pri.value) || 0 : 0,
    gift: presetType.value === 1 ? Math.max(0, Number(gif.value) || 0) : 0,
    giftPoints: presetType.value === 1 ? Math.max(0, Math.round(Number(giftPoints.value) || 0)) : 0,
    minAmount: presetType.value === 2 ? Math.max(0, Number(minAmt.value) || 0) : 0,
    maxAmount: presetType.value === 2 && maxAmt.value.trim() !== '' ? Math.max(0, Number(maxAmt.value) || 0) : null,
    giftRateBp: presetType.value === 2 ? Math.round((Number(giftRatePct.value) || 0) * 100) : 0,
    pointsRateBp: presetType.value === 2 ? Math.round((Number(pointsRatePct.value) || 0) * 100) : 0,
    allowCashier: allowCashier.value,
    allowWaiter: allowWaiter.value,
    allowMember: allowMember.value,
    tag: tag.value.trim(),
    giftCoupons: tr.value && Array.isArray(tr.value.giftCoupons) ? tr.value.giftCoupons : [],
    giftTemplates: giftTemplates.value.slice(),
  }
  const list = plans.value.map((x: any) => ({ ...x }))
  if (tr.value) list[props.idx] = one
  else list.push(one)
  const msg = presetType.value === 2
    ? `已保存比例方案：${one.name}`
    : `已保存方案：充 ${fmt(one.principal)} 送 ${fmt(one.gift)}`
  if (await shopSavePlans(list, msg)) closeOverlay()
}

async function del() {
  if (live.busy || !tr.value) return
  if (!delAsk.value) { delAsk.value = true; return }
  const list = plans.value.filter((_: any, i: number) => i !== props.idx).map((x: any) => ({ ...x }))
  if (await shopSavePlans(list, `已删除充值方案：${tr.value.name || fmt(tr.value.principal)}`)) closeOverlay()
}
</script>

<template>
  <view v-if="live.on" class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/82 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative z-10 w-full sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 k63-td-tall flex flex-col overflow-hidden" data-qa="shop-preset-sheet">
      <view class="flex items-center justify-between shrink-0 pb-2.5">
        <view class="text-sm font-semibold text-[#F4F6FA]">{{ tr ? '编辑充值方案' : '新增充值方案' }}</view>
        <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center" data-qa="shop-preset-close" @click="closeOverlay()">✕</view>
      </view>

      <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar k63-op-body-scroll">
        <view class="space-y-3 pb-3">
          <view class="grid grid-cols-2 gap-2">
            <view class="as-btn py-2 rounded-xl text-xs text-center" :class="presetType === 1 ? 'btn-silver font-semibold' : 'btn-dark text-[#9DA4B8]'" @click="presetType = 1">按方案赠送（固定档）</view>
            <view class="as-btn py-2 rounded-xl text-xs text-center" :class="presetType === 2 ? 'btn-silver font-semibold' : 'btn-dark text-[#9DA4B8]'" @click="presetType = 2">按比例赠送（区间）</view>
          </view>

          <view class="grid grid-cols-3 gap-2">
            <view class="col-span-2 space-y-1">
              <view class="text-[10px] text-[#8E95A8]">充值方案名称</view>
              <input type="text" :value="name" :maxlength="24" placeholder="如：尊享千充档 / 满额送15%" placeholder-style="color:#6A6E80" class="w-full px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.1] text-xs text-[#F3F4F8]" @input="name = val($event); delAsk = false" />
            </view>
            <view class="space-y-1">
              <view class="text-[10px] text-[#8E95A8]">短标（6字内）</view>
              <input type="text" :value="tag" :maxlength="6" placeholder="最热卖" placeholder-style="color:#6A6E80" class="w-full px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.1] text-xs text-[#F3F4F8]" data-qa="shop-preset-tag" @input="tag = val($event); delAsk = false" />
            </view>
          </view>

          <!-- 模式 1：按方案赠送 -->
          <template v-if="presetType === 1">
            <view class="grid grid-cols-3 gap-2">
              <view class="space-y-1">
                <view class="text-[10px] text-[#8E95A8]">充值金额（元）</view>
                <input type="digit" :value="pri" placeholder="500" placeholder-style="color:#6A6E80" class="w-full px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-xs text-[#F3F4F8]" data-qa="shop-preset-principal" @input="pri = val($event); delAsk = false" />
              </view>
              <view class="space-y-1">
                <view class="text-[10px] text-[#8E95A8]">赠送金额（元）</view>
                <input type="digit" :value="gif" placeholder="50" placeholder-style="color:#6A6E80" class="w-full px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-xs text-[#F3F4F8]" data-qa="shop-preset-gift" @input="gif = val($event); delAsk = false" />
              </view>
              <view class="space-y-1">
                <view class="text-[10px] text-[#8E95A8]">赠送积分</view>
                <input type="number" :value="giftPoints" placeholder="0" placeholder-style="color:#6A6E80" class="w-full px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-xs text-[#F3F4F8]" @input="giftPoints = val($event); delAsk = false" />
              </view>
            </view>
          </template>

          <!-- 模式 2：按比例赠送 -->
          <template v-else>
            <view class="grid grid-cols-2 gap-2">
              <view class="space-y-1">
                <view class="text-[10px] text-[#8E95A8]">起始金额（含，默认 0）</view>
                <input type="digit" :value="minAmt" placeholder="0" placeholder-style="color:#6A6E80" class="w-full px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-xs text-[#F3F4F8]" @input="minAmt = val($event); delAsk = false" />
              </view>
              <view class="space-y-1">
                <view class="text-[10px] text-[#8E95A8]">截止金额（留空不限）</view>
                <input type="digit" :value="maxAmt" placeholder="不限制" placeholder-style="color:#6A6E80" class="w-full px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-xs text-[#F3F4F8]" @input="maxAmt = val($event); delAsk = false" />
              </view>
            </view>
            <view class="grid grid-cols-2 gap-2">
              <view class="space-y-1">
                <view class="text-[10px] text-[#8E95A8]">赠金额比例（% · 必填）</view>
                <input type="digit" :value="giftRatePct" placeholder="如：15" placeholder-style="color:#6A6E80" class="w-full px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-xs text-[#F3F4F8]" @input="giftRatePct = val($event); delAsk = false" />
              </view>
              <view class="space-y-1">
                <view class="text-[10px] text-[#8E95A8]">赠积分比例（% · 选填）</view>
                <input type="digit" :value="pointsRatePct" placeholder="不填不赠" placeholder-style="color:#6A6E80" class="w-full px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-xs text-[#F3F4F8]" @input="pointsRatePct = val($event); delAsk = false" />
              </view>
            </view>
          </template>

          <!-- 适用端多选（默认全勾） -->
          <view class="space-y-1.5 pt-1 border-t border-white/[0.06]">
            <view class="text-[10.5px] text-[#8E95A8]">允许使用渠道（默认全勾）</view>
            <view class="grid grid-cols-3 gap-1.5">
              <view class="as-btn py-2 rounded-xl text-[10.5px] text-center" :class="allowCashier ? 'btn-silver' : 'btn-dark text-[#7D8498]'" @click="allowCashier = !allowCashier">{{ allowCashier ? '✓ 收银端' : '收银端' }}</view>
              <view class="as-btn py-2 rounded-xl text-[10.5px] text-center" :class="allowWaiter ? 'btn-silver' : 'btn-dark text-[#7D8498]'" @click="allowWaiter = !allowWaiter">{{ allowWaiter ? '✓ 服务员' : '服务员' }}</view>
              <view class="as-btn py-2 rounded-xl text-[10.5px] text-center" :class="allowMember ? 'btn-silver' : 'btn-dark text-[#7D8498]'" @click="allowMember = !allowMember">{{ allowMember ? '✓ 会员端' : '会员端' }}</view>
            </view>
          </view>

          <!-- 赠送礼券设置（关联礼品券模板） -->
          <view class="space-y-2 pt-1 border-t border-white/[0.06]">
            <view class="flex items-center justify-between">
              <text class="text-[11px] text-[#8E95A8]">赠送礼券设置（可选）</text>
              <view class="as-btn px-2.5 py-1 rounded-full btn-dark text-[10.5px] text-[#CFD6E6]" @click="tplPickOpen = !tplPickOpen">{{ tplPickOpen ? '收起礼券' : '+ 勾选赠送礼券' }}</view>
            </view>
            <view v-if="giftTemplates.length" class="space-y-1.5">
              <view v-for="(gt, gi) in giftTemplates" :key="gt.templateId" class="px-3 py-2 rounded-xl bg-white/[0.04] border border-white/[0.08] flex items-center justify-between gap-2">
                <view class="min-w-0 flex-1">
                  <view class="text-xs text-[#F3F4F8] truncate">{{ tplNameOf(gt.templateId, gt.templateName) }}</view>
                  <text class="text-[10px] text-[#8E95A8]">{{ gt.couponType === 2 ? '代金券（纯优惠）' : '商品券' }}</text>
                </view>
                <view class="flex items-center gap-1.5 shrink-0">
                  <view class="w-7 h-7 rounded-full btn-dark flex items-center justify-center text-xs" @click="stepTplQty(gi, -1)">−</view>
                  <text class="text-xs font-mono-num w-5 text-center text-[#F3F4F8]">{{ gt.quantity }}</text>
                  <view class="w-7 h-7 rounded-full btn-silver flex items-center justify-center text-xs" @click="stepTplQty(gi, 1)">+</view>
                </view>
              </view>
            </view>
            <view v-if="tplPickOpen" class="p-2.5 rounded-2xl bg-[#08080C] border border-white/[0.08] space-y-1.5">
              <view v-if="!couponTemplates.length" class="text-[11px] text-[#7D8498] text-center py-2">暂无启用礼品券，请先在上一页添加礼券</view>
              <view v-else class="grid grid-cols-2 gap-1.5" style="max-height:140px;overflow-y:auto;">
                <view v-for="tpl in couponTemplates" :key="tpl.id" class="px-2.5 py-1.5 rounded-lg btn-dark text-[11px] text-[#CFD6E6] truncate" @click="addGiftTemplate(tpl)">+ {{ tpl.name }}</view>
              </view>
            </view>
          </view>
        </view>
      </scroll-view>

      <view class="space-y-2 pt-2 border-t border-white/[0.06] shrink-0 k64-safe-b">
        <view class="as-btn w-full py-3 rounded-full btn-vapor text-xs text-center font-medium" data-qa="shop-preset-save" @click="save()">保存方案（同步到收银充值面板）</view>
        <view v-if="tr && plans.length > 1" class="as-btn w-full py-2.5 rounded-full btn-dark text-xs text-center" :class="delAsk ? 'text-[#E5687D]' : ''" data-qa="shop-preset-del" @click="del()">{{ delAsk ? '再点一下确认删除' : '删除此方案' }}</view>
      </view>
    </view>
  </view>
</template>
