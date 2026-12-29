<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 1.3.0 Slice 4（#4a~c）：提成规则页升级为「点单业绩提成比例（阶梯全额累进）」+「会员充卡本金提成」+「单品固定提成批量设置入口」。
// 严守 Helium P0-4：保存阶梯与充卡比例时完整透传 rateBp / products / groupons，绝不静默清空历史配置。
import { computed, ref, watch } from 'vue'
import { state as coreState, fmt, showToast } from '../../v62/core'
import { closeShopScreen } from '../../v62/shopBridge'
import {
  live,
  loadShopRules,
  shopCanModule,
  shopIsOwner,
  shopPerfOn,
  shopMemberOn,
  shopPresetReadable,
  shopSaveWaiterRule,
  bpPct,
} from '../shopLive'
import { fen, yuan } from '../../v62/live/shared'
import { openEditTopupTierModal, openCouponTemplateModal, openShopScreen } from '../../v62/logic/shop63'

interface TierDraft {
  _k: number
  minYuan: string
  maxYuan: string
  ratePct: string
}

const state = coreState as any
const shop = computed<any>(() => state.shop || {})
const rule = computed<any>(() => shop.value.rule)
const rulesMode = computed<string>(() => state._shopRulesMode || 'all')
const showComm = computed<boolean>(() => rulesMode.value !== 'topup')
const showTopup = computed<boolean>(() => rulesMode.value !== 'comm')
const pageTitle = computed<string>(() => {
  if (rulesMode.value === 'topup') return '充值活动与礼券'
  if (rulesMode.value === 'comm') return '提成规则'
  return '提成与充卡档位'
})
const pageSubtitle = computed<string>(() => {
  if (rulesMode.value === 'topup') return '礼品券设置与会员充值快捷方案 · 支持按比例/赠积分'
  if (rulesMode.value === 'comm') return '点单业绩阶梯比例、充卡提成与单品固定提成'
  return '充卡算本金业绩 · 扣卡消费不重复算提成'
})
const owner = computed(() => shopIsOwner())
const canVoucher = computed(() => shopCanModule('voucher'))
const perfOn = computed(() => shopPerfOn())
const memberOn = computed(() => shopMemberOn())
const presetOn = computed(() => shopPresetReadable())

const topup = ref(500)
const fromMonthStart = ref(false)
const tierRows = ref<TierDraft[]>([])
let tierKeySeq = 0

// 严格仅当后端明确返回 rule 且 effectiveFrom 为空时才视为「未初始化」，加载中/加载失败绝不误判
const isRuleUninitialized = computed(() => perfOn.value && !!rule.value && !rule.value.effectiveFrom)

function fmtNumInput(v: number): string {
  if (!Number.isFinite(v)) return ''
  return String(v).replace(/(\.\d*?[1-9])0+$/, '$1').replace(/\.0+$/, '')
}

function ruleTiersSignature(r: any): string {
  if (!r) return ''
  const ts = Array.isArray(r.waiterTiers) ? r.waiterTiers : []
  const tSig = ts.map((t: any) => `${t.minAmount}:${t.maxAmount == null ? '' : t.maxAmount}:${t.rateBp}`).join('|')
  return `${tSig}#${r.topupRateBp != null ? r.topupRateBp : 500}#${r.effectiveFrom || ''}`
}

function hydrateFromRule(r: any) {
  topup.value = r && r.topupRateBp != null ? Number(r.topupRateBp) : 500
  const ts: any[] = r && Array.isArray(r.waiterTiers) ? r.waiterTiers : []
  tierRows.value = ts.map((t: any) => ({
    _k: ++tierKeySeq,
    minYuan: fmtNumInput(yuan(Number(t.minAmount || 0))),
    maxYuan: t.maxAmount == null ? '' : fmtNumInput(yuan(Number(t.maxAmount))),
    ratePct: fmtNumInput(Number(t.rateBp || 0) / 100),
  }))
}

watch(
  () => ruleTiersSignature(rule.value),
  () => {
    if (rule.value) hydrateFromRule(rule.value)
  },
  { immediate: true },
)

function parseDraftToWire(): { ok: boolean; err?: string; tiers: { minAmount: number; maxAmount: number | null; rateBp: number }[] } {
  const tiers: { minAmount: number; maxAmount: number | null; rateBp: number }[] = []
  const numRe = /^\d+(\.\d{1,2})?$/
  for (let i = 0; i < tierRows.value.length; i++) {
    const row = tierRows.value[i]
    const minStr = String(row.minYuan || '').trim()
    const maxStr = String(row.maxYuan || '').trim()
    const pctStr = String(row.ratePct || '').trim()
    if (!minStr || !numRe.test(minStr)) {
      return { ok: false, err: `第 ${i + 1} 档起算金额格式不对（最多 2 位小数）`, tiers: [] }
    }
    const minVal = Number(minStr)
    if (!Number.isFinite(minVal) || minVal < 0 || minVal > 1000000000) {
      return { ok: false, err: `第 ${i + 1} 档起算金额须在 0 到 10 亿元之间`, tiers: [] }
    }
    const minFen = fen(minVal)
    let maxFen: number | null = null
    if (maxStr !== '') {
      if (!numRe.test(maxStr)) {
        return { ok: false, err: `第 ${i + 1} 档截止金额格式不对（最多 2 位小数）`, tiers: [] }
      }
      const maxVal = Number(maxStr)
      if (!Number.isFinite(maxVal) || maxVal > 1000000000) {
        return { ok: false, err: `第 ${i + 1} 档截止金额超出上限`, tiers: [] }
      }
      maxFen = fen(maxVal)
      if (maxFen <= minFen) {
        return { ok: false, err: `第 ${i + 1} 档截止金额须大于起算金额`, tiers: [] }
      }
    } else if (i < tierRows.value.length - 1) {
      return { ok: false, err: `仅最后一档可不填上限，请补全第 ${i + 1} 档截止金额`, tiers: [] }
    }
    if (!pctStr || !numRe.test(pctStr)) {
      return { ok: false, err: `第 ${i + 1} 档提成比例格式不对（0–50%）`, tiers: [] }
    }
    const pctVal = Number(pctStr)
    const rateBp = Math.round(pctVal * 100)
    if (!Number.isFinite(pctVal) || rateBp < 0 || rateBp > 5000) {
      return { ok: false, err: `第 ${i + 1} 档提成比例须在 0% 到 50% 之间`, tiers: [] }
    }
    if (i > 0) {
      const prev = tiers[i - 1]
      if (prev.maxAmount == null) {
        return { ok: false, err: '仅最后一档可不设上限', tiers: [] }
      }
      if (minFen <= prev.minAmount) {
        return { ok: false, err: `第 ${i + 1} 档起算金额须大于第 ${i} 档`, tiers: [] }
      }
      if (minFen < prev.maxAmount) {
        return { ok: false, err: `第 ${i} 档与第 ${i + 1} 档区间重叠`, tiers: [] }
      }
    }
    tiers.push({ minAmount: minFen, maxAmount: maxFen, rateBp })
  }
  return { ok: true, tiers }
}

const currentDraftSig = computed(() => {
  const tSig = tierRows.value
    .map((r) => {
      const mi = String(r.minYuan || '').trim()
      const ma = String(r.maxYuan || '').trim()
      const rp = String(r.ratePct || '').trim()
      const miF = mi !== '' && Number.isFinite(Number(mi)) ? fen(Number(mi)) : mi
      const maF = ma !== '' && Number.isFinite(Number(ma)) ? fen(Number(ma)) : ''
      const rpB = rp !== '' && Number.isFinite(Number(rp)) ? Math.round(Number(rp) * 100) : rp
      return `${miF}:${maF}:${rpB}`
    })
    .join('|')
  return `${tSig}#${topup.value}#${(rule.value && rule.value.effectiveFrom) || ''}`
})

const dirty = computed(() => !!rule.value && currentDraftSig.value !== ruleTiersSignature(rule.value))

const clamp = (v: number) => Math.max(0, Math.min(5000, v))
function adjustTopup(delta: number) {
  topup.value = clamp(topup.value + delta * 50)
}
const leaveWarn = ref(false)
watch(dirty, (v) => { if (!v) leaveWarn.value = false })
function goWaiterFixed() {
  if (dirty.value && owner.value) {
    leaveWarn.value = true
    return
  }
  openShopScreen('waiter_fixed')
}
function confirmLeaveToWaiterFixed() {
  leaveWarn.value = false
  openShopScreen('waiter_fixed')
}

function addTierRow() {
  if (!owner.value) return
  if (tierRows.value.length >= 20) {
    showToast('最多设置 20 档阶梯', true)
    return
  }
  const last = tierRows.value.length ? tierRows.value[tierRows.value.length - 1] : null
  let nextMin = '0'
  if (last) {
    const lastMax = String(last.maxYuan || '').trim()
    if (lastMax) {
      nextMin = lastMax
    } else {
      const lm = Number(last.minYuan || 0)
      const autoMax = Number.isFinite(lm) ? lm + 10000 : 10000
      last.maxYuan = fmtNumInput(autoMax)
      nextMin = last.maxYuan
    }
  }
  tierRows.value.push({
    _k: ++tierKeySeq,
    minYuan: nextMin,
    maxYuan: '',
    ratePct: last ? fmtNumInput(Math.min(50, (Number(last.ratePct) || 0) + 1)) : '3',
  })
}

function removeTierRow(idx: number) {
  if (!owner.value) return
  tierRows.value.splice(idx, 1)
}

function tierPreviewText(tr: TierDraft): string {
  const minStr = String(tr.minYuan || '').trim()
  const maxStr = String(tr.maxYuan || '').trim()
  const pctStr = String(tr.ratePct || '').trim()
  const minNum = Number(minStr)
  const maxNum = Number(maxStr)
  const minTxt = minStr !== '' && Number.isFinite(minNum) ? fmt(minNum) : '¥?'
  const rangeTxt = maxStr === '' ? `${minTxt} 以上` : `${minTxt} ~ ${Number.isFinite(maxNum) ? fmt(maxNum) : '¥?'}(不含)`
  const pctTxt = pctStr !== '' && Number.isFinite(Number(pctStr)) ? `${pctStr}%` : '?%'
  return `${rangeTxt} · 提 ${pctTxt}`
}

const tierGapHint = computed<string>(() => {
  const parsed = parseDraftToWire()
  if (!parsed.ok || parsed.tiers.length < 2) return ''
  for (let i = 1; i < parsed.tiers.length; i++) {
    const prev = parsed.tiers[i - 1]
    const cur = parsed.tiers[i]
    if (prev.maxAmount != null && cur.minAmount > prev.maxAmount) {
      return `提示：${fmt(yuan(prev.maxAmount))} ~ ${fmt(yuan(cur.minAmount))} 之间存在空白区间，落入该区间将按 0% 计算`
    }
  }
  return ''
})

const val = (e: any) => String((e && e.detail && e.detail.value) || '')

async function saveWaiterRuleNow() {
  if (live.busy) return
  const parsed = parseDraftToWire()
  if (!parsed.ok) {
    showToast(parsed.err || '阶梯填写有误', true)
    return
  }
  await shopSaveWaiterRule(parsed.tiers, topup.value, fromMonthStart.value)
}

// 统计当前规则里已设「单品固定提成 (mode=1, amount>0)」与老规则按比例 (mode=2) 的商品数
const fixedProducts = computed<any[]>(() =>
  ((rule.value && rule.value.products) || []).filter((p: any) => !p.removed && Number(p.mode || 1) !== 2 && Number(p.amount || 0) > 0),
)
const legacyRateCount = computed<number>(
  () => ((rule.value && rule.value.products) || []).filter((p: any) => !p.removed && Number(p.mode || 1) === 2).length,
)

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
          <view class="flex items-center justify-between px-1">
            <text class="text-[10.5px] text-[#8E95A8]">点单业绩提成比例</text>
            <text v-if="owner && perfOn && rule" class="text-[10.5px] text-[#CFD6E6]" data-qa="shop-rules-tier-add" @click="addTierRow()">+ 添加阶梯</text>
          </view>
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
              <view class="text-xs font-semibold text-[#E06478]">尚未初始化门店提成规则</view>
              <view class="text-[10.5px] text-[#CFD6E6]">{{ owner ? '可先添加点单业绩阶梯（或不设阶梯保持 0%），点下方按钮完成初始化后即可批量设置单品固定提成。' : '尚未初始化提成规则，请联系店主先完成初始化。' }}</view>
            </view>

            <view class="k63-sm-card space-y-3" data-qa="shop-rules-tier-card">
              <view>
                <view class="text-[13px] font-medium text-[#F4F6FA]">全额累进阶梯（按动态查询周期实时匹配）</view>
                <view class="text-[10px] text-[#7D8498] mt-0.5">左闭右开 [起算, 截止)，末档留空表示以上 · 仅可计提商品计入基数</view>
              </view>

              <view v-if="!tierRows.length" class="sr-empty" data-qa="shop-rules-tier-empty">
                <text class="text-xs text-[#8E95A8]">当前未设阶梯（点单业绩提成默认 0%）</text>
                <view v-if="owner" class="as-btn sr-add-pill" data-qa="shop-rules-tier-add-empty" @click="addTierRow()">+ 新增第 1 档阶梯</view>
              </view>

              <view v-else class="space-y-2">
                <view
                  v-for="(tr, idx) in tierRows"
                  :key="tr._k"
                  class="sr-tier-box"
                  :data-qa="'shop-rules-tier-' + idx"
                >
                  <view class="flex items-center justify-between gap-2">
                    <view class="flex items-center gap-1.5 min-w-0">
                      <text class="sr-tier-idx">第 {{ idx + 1 }} 档</text>
                      <text class="font-mono-num text-[10.5px] text-[#CFD6E6] truncate">{{ tierPreviewText(tr) }}</text>
                    </view>
                    <text
                      v-if="owner"
                      class="text-[10.5px] text-[#E06478] shrink-0"
                      :data-qa="'shop-rules-tier-del-' + idx"
                      @click="removeTierRow(idx)"
                    >删除</text>
                  </view>

                  <view class="sr-tier-grid">
                    <view class="sr-field">
                      <text class="sr-field-lbl">起算 (元)</text>
                      <input
                        v-if="owner"
                        type="digit"
                        :value="tr.minYuan"
                        placeholder="0"
                        placeholder-style="color:#6A6E80"
                        class="sr-inp font-mono-num"
                        :data-qa="'shop-rules-tier-min-' + idx"
                        @input="tr.minYuan = val($event)"
                      />
                      <view v-else class="sr-ro font-mono-num">{{ tr.minYuan || '0' }}</view>
                    </view>
                    <view class="sr-field">
                      <text class="sr-field-lbl">{{ idx === tierRows.length - 1 ? '截止 (空=以上)' : '截止 (元)' }}</text>
                      <input
                        v-if="owner"
                        type="digit"
                        :value="tr.maxYuan"
                        :placeholder="idx === tierRows.length - 1 ? '不限' : '填上限'"
                        placeholder-style="color:#6A6E80"
                        class="sr-inp font-mono-num"
                        :data-qa="'shop-rules-tier-max-' + idx"
                        @input="tr.maxYuan = val($event)"
                      />
                      <view v-else class="sr-ro font-mono-num">{{ tr.maxYuan || '不限' }}</view>
                    </view>
                    <view class="sr-field">
                      <text class="sr-field-lbl">比例 (%)</text>
                      <input
                        v-if="owner"
                        type="digit"
                        :value="tr.ratePct"
                        placeholder="0–50"
                        placeholder-style="color:#6A6E80"
                        class="sr-inp font-mono-num"
                        :data-qa="'shop-rules-tier-rate-' + idx"
                        @input="tr.ratePct = val($event)"
                      />
                      <view v-else class="sr-ro font-mono-num">{{ tr.ratePct || '0' }}%</view>
                    </view>
                  </view>
                </view>
              </view>

              <view v-if="tierGapHint" class="text-[10px] text-[#E06478] px-1" data-qa="shop-rules-tier-gap">{{ tierGapHint }}</view>

              <view class="pt-3 border-t border-white/[0.06] flex items-center justify-between">
                <view>
                  <view class="text-[13px] font-medium text-[#F4F6FA]">会员充卡本金提成</view>
                  <view class="text-[10px] text-[#7D8498] mt-0.5">只按实收本金算（不含赠金 · 步长 0.5% · 撤回自动冲回）</view>
                </view>
                <view v-if="owner" class="k63-sm-stepper">
                  <view class="k63-sm-step-btn" data-qa="shop-rules-topup-minus" @click="adjustTopup(-1)">−</view>
                  <text class="font-mono-num text-[14px] font-semibold text-[#CFD6E6] min-w-[34px] text-center" data-qa="shop-rules-topup">{{ bpPct(topup) }}%</text>
                  <view class="k63-sm-step-btn" data-qa="shop-rules-topup-plus" @click="adjustTopup(1)">+</view>
                </view>
                <text v-else class="font-mono-num text-[14px] font-semibold text-[#CFD6E6] min-w-[34px] text-center" data-qa="shop-rules-topup">{{ bpPct(topup) }}%</text>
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
              @click="!live.busy && saveWaiterRuleNow()"
            >{{ isRuleUninitialized ? '初始化提成规则' : '保存阶梯与充卡比例' }}</view>
          </template>
        </view>

        <!-- 1.3.0 Slice 4（#4b/#4c）：移除原高毛利单品内联列表，改为直达「服务员单品固定提成」批量设置页入口卡片 -->
        <view v-if="showComm && perfOn && rule" class="space-y-2" data-qa="shop-rules-waiter-fixed-card">
          <view class="text-[10.5px] text-[#8E95A8] px-1">服务员单品固定提成</view>
          <view
            class="k63-sm-card flex items-center justify-between gap-3"
            data-qa="shop-rules-goto-waiter-fixed"
            @click="goWaiterFixed()"
          >
            <view class="min-w-0 flex-1 space-y-1">
              <view class="text-[13px] font-medium text-[#F4F6FA]">商品服务员单品固定提成</view>
              <view class="text-[10.5px] text-[#8E95A8]">
                已设 <text class="font-mono-num text-[#F4F6FA] font-semibold">{{ fixedProducts.length }}</text> 款 · 叠加计入总提成（支持按分类批量设置）
              </view>
              <view v-if="legacyRateCount > 0" class="text-[10px] text-[#7D8498]">
                另有 {{ legacyRateCount }} 款历史按比例旧规则（兼容只读保留）
              </view>
            </view>
            <view class="as-btn sr-entry-pill shrink-0">{{ owner ? '批量设置 ›' : '查看 ›' }}</view>
          </view>
          <view
            v-if="leaveWarn"
            class="px-3.5 py-2.5 rounded-2xl bg-[#C4253D]/15 border border-[#C4253D]/35 flex items-center justify-between gap-2"
            data-qa="shop-rules-leave-warn"
          >
            <text class="text-[10.5px] text-[#E06478] flex-1">当前阶梯修改尚未保存，离开将放弃草稿</text>
            <view class="flex items-center gap-1.5 shrink-0">
              <view class="as-btn px-2.5 py-1 rounded-full btn-dark text-[10.5px] text-[#CFD6E6]" @click="leaveWarn = false">留在本页</view>
              <view class="as-btn px-2.5 py-1 rounded-full btn-vapor text-[10.5px] font-semibold" @click="confirmLeaveToWaiterFixed()">仍要前往</view>
            </view>
          </view>
        </view>

        <!-- 1.0.6 #5b & #6 礼品券设置卡片（商品券 / 代金券，图形券卡展示） -->
        <view v-if="showTopup && memberOn && presetOn" class="space-y-2" data-qa="shop-rules-coupons">
          <view class="flex items-center justify-between px-1">
            <text class="text-[10.5px] text-[#8E95A8]">礼品券设置（可关联充值赠送或核销）</text>
            <text v-if="canVoucher" class="text-[10.5px] k63-c-peach" data-qa="shop-coupon-add" @click="openCouponTemplateModal(0, 1)">+ 添加礼券</text>
          </view>
          <view v-if="!couponTemplates.length" class="k63-sm-card py-4 text-center space-y-2">
            <view class="text-xs text-[#8E95A8]">还没有礼品券，可建商品券或代金券</view>
            <view v-if="canVoucher" class="flex items-center justify-center gap-2">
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
              @click="canVoucher && openCouponTemplateModal(tpl.id, tpl.couponType)"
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

<style scoped>
.sr-empty {
  padding: 14px 12px;
  border-radius: 14px;
  background: rgba(255, 255, 255, 0.025);
  border: 1px dashed rgba(255, 255, 255, 0.12);
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
}
.sr-add-pill {
  padding: 6px 14px;
  border-radius: 999px;
  background: rgba(207, 214, 230, 0.14);
  border: 1px solid rgba(229, 232, 240, 0.35);
  color: #F4F6FA;
  font-size: 11px;
  font-weight: 600;
}
.sr-tier-box {
  padding: 10px 11px;
  border-radius: 14px;
  background: rgba(8, 8, 12, 0.72);
  border: 1px solid rgba(255, 255, 255, 0.08);
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.sr-tier-idx {
  padding: 2px 7px;
  border-radius: 999px;
  background: rgba(207, 214, 230, 0.14);
  color: #E5E8F0;
  font-size: 10px;
  font-weight: 600;
  flex-shrink: 0;
}
.sr-tier-grid {
  display: grid;
  grid-template-columns: 1fr 1fr 0.85fr;
  gap: 8px;
}
.sr-field {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}
.sr-field-lbl {
  font-size: 9.5px;
  color: #7D8498;
}
.sr-inp {
  height: 32px;
  padding: 0 8px;
  border-radius: 9px;
  background: #0F0F15;
  border: 1px solid rgba(255, 255, 255, 0.12);
  color: #F4F6FA;
  font-size: 12px;
  box-sizing: border-box;
  width: 100%;
}
.sr-ro {
  height: 32px;
  line-height: 32px;
  padding: 0 8px;
  border-radius: 9px;
  background: rgba(255, 255, 255, 0.03);
  color: #CFD6E6;
  font-size: 12px;
}
.sr-entry-pill {
  padding: 6px 12px;
  border-radius: 999px;
  background: rgba(207, 214, 230, 0.14);
  border: 1px solid rgba(229, 232, 240, 0.3);
  color: #F4F6FA;
  font-size: 11px;
  font-weight: 600;
}
</style>
