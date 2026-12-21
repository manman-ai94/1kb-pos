<script setup lang="ts">
defineOptions({ options: { virtualHost: true } })
// 1.0.10 今日-11：会员发券弹层（支持工作台选人发券 & 会员列表右栏直达发券，图形礼券卡 + 数量步进 + ridKeeper 幂等）
import { computed, onMounted, ref } from 'vue'
import { state as coreState, closeOverlay, fmt, showToast } from '../core'
import { live, shopCan, shopIsOwner, shopIssueMemberCoupons } from '../live'
import * as Api from '@/api/bar'
import { yuan } from '../live/shared'

const props = defineProps<{ card?: any }>()
const state = coreState as any

const isOwner = computed(() => shopIsOwner())
const loading = ref(false)
const memberQuery = ref('')
const members = ref<any[]>([])
const pickedCard = ref<any>(props.card ? { ...props.card } : null)
const pickingMember = ref(!props.card)

const templates = ref<any[]>([])
const qtyMap = ref<Record<number, number>>({})
const reason = ref('')
const val = (e: any) => String((e && e.detail && e.detail.value) || '')

function phoneText(c: any): string {
  if (!c) return ''
  if (isOwner.value && c.phone && String(c.phone).length === 11) return String(c.phone)
  return c.phoneTail ? '尾号 ' + c.phoneTail : (c.phone || '—')
}

function tplValidText(t: any): string {
  if (t.validMode === 1) return (t.validStart || '') + ' ~ ' + (t.validEnd || '')
  if (t.validMode === 3) return '至 ' + (t.validEnd || '长期')
  return '领后 ' + (t.validDays || 30) + ' 天有效'
}

function tplSummary(t: any): string {
  if (t.couponType === 2) {
    const face = fmt(yuan(t.faceValue || 0))
    if (t.thresholdMode === 1 && t.thresholdAmount > 0) return '满 ' + fmt(yuan(t.thresholdAmount)) + ' 抵 ' + face
    if (t.thresholdMode === 2 && t.thresholdAmount > 0) return '每满 ' + fmt(yuan(t.thresholdAmount)) + ' 抵 ' + face
    return '无门槛抵 ' + face + '（不计实收）'
  }
  if (Array.isArray(t.items) && t.items.length > 0) {
    return t.items.map((x: any) => (x.productName || '商品') + '×' + (x.quantity || 1)).join(' + ')
  }
  return t.productName || '指定商品'
}

function remainStock(t: any): number {
  const total = Number(t.totalStock != null ? t.totalStock : 999999)
  const issued = Number(t.issuedCount || 0)
  return Math.max(0, total - issued)
}

const enabledTemplates = computed<any[]>(() =>
  templates.value.filter((t: any) => t && t.enabled !== false && remainStock(t) > 0),
)

const totalSelectedCount = computed<number>(() => {
  let sum = 0
  const m = qtyMap.value
  Object.keys(m).forEach((k) => {
    const n = Number(m[Number(k)] || 0)
    if (n > 0) sum += n
  })
  return sum
})

function stepQty(tpl: any, delta: number) {
  const id = Number(tpl.id)
  const cur = Number(qtyMap.value[id] || 0)
  const next = cur + delta
  if (next < 0) return
  if (delta > 0) {
    if (totalSelectedCount.value + delta > 50) return showToast('单次发券最多 50 张', true)
    const rem = remainStock(tpl)
    if (next > rem) return showToast(`该券仅剩库存 ${rem} 张`, true)
  }
  const copy = { ...qtyMap.value }
  if (next === 0) delete copy[id]
  else copy[id] = next
  qtyMap.value = copy
}

async function loadMembers(q?: string) {
  if (!live.on) return
  try {
    const list = await Api.getMemberCards(q || undefined)
    members.value = (list || [])
      .filter((c: any) => c.status !== 1)
      .map((c: any) => ({
        id: c.id,
        name: c.name || '',
        phone: c.phone || '',
        phoneTail: c.phoneTail || '',
        cardNo: c.cardNo || '',
        levelCode: c.levelCode || 'V0',
        balance: yuan(c.balance || 0),
      }))
  } catch (e) {}
}

onMounted(async () => {
  if (!live.on) return
  loading.value = true
  try {
    const [tpls] = await Promise.all([
      Api.getCouponTemplates().catch(() => []),
      pickingMember.value ? loadMembers() : Promise.resolve(),
    ])
    templates.value = Array.isArray(tpls) ? tpls : []
  } finally {
    loading.value = false
  }
})

function chooseMember(c: any) {
  pickedCard.value = c
  pickingMember.value = false
}

async function openMemberPicker() {
  pickingMember.value = true
  if (!members.value.length) await loadMembers(memberQuery.value.trim())
}

async function confirmIssue() {
  if (live.busy || !shopCan()) return
  if (!pickedCard.value || !pickedCard.value.id) return showToast('请先选择要发券的会员', true)
  const items: { templateId: number; quantity: number }[] = []
  Object.keys(qtyMap.value).forEach((k) => {
    const qty = Number(qtyMap.value[Number(k)] || 0)
    if (qty > 0) items.push({ templateId: Number(k), quantity: qty })
  })
  if (!items.length) return showToast('请至少选择 1 张礼券', true)
  const ok = await shopIssueMemberCoupons({
    cardId: Number(pickedCard.value.id),
    items,
    reason: reason.value.trim() || undefined,
  })
  if (ok) closeOverlay()
}
</script>

<template>
  <view v-if="live.on" class="absolute inset-0 pointer-events-auto flex flex-col justify-end" data-qa="member-issue-coupon-modal">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative z-10 w-full sheet-up k63-td-sheet k63-td-tall flex flex-col overflow-hidden">
      <view class="k63-op-grabber"></view>
      <view class="px-5 pb-3 border-b border-white/[0.06] shrink-0">
        <view class="k63-op-head">
          <view class="k63-op-head-l">
            <view class="k63-op-back" @click="closeOverlay()">‹</view>
            <view class="min-w-0">
              <view class="text-sm font-semibold text-[#F4F6FA]">会员发券</view>
              <view class="text-[10px] text-[#8E95A8] mt-0.5 truncate">选择礼券与张数定向发放给会员（自动扣减券库存）</view>
            </view>
          </view>
        </view>
      </view>

      <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="height:0;min-height:0">
        <view class="p-5 space-y-3.5">
          <!-- 目标会员选择卡 -->
          <view class="p-3 rounded-2xl bg-[#08080C] border border-white/[0.08] space-y-2">
            <view class="flex items-center justify-between gap-2">
              <text class="text-[11px] font-medium text-[#CFD6E6]">发放对象</text>
              <text v-if="pickedCard" class="text-[10.5px] k63-c-peach" @click="openMemberPicker()">{{ pickingMember ? '收起列表' : '切换会员' }}</text>
            </view>
            <view v-if="pickedCard && !pickingMember" class="flex items-center justify-between gap-2 px-3 py-2 rounded-xl bg-white/[0.04] border border-white/[0.08]">
              <view class="flex items-center gap-1.5 min-w-0">
                <text class="px-1.5 py-0.5 rounded-full text-[9.5px] font-mono-num bg-white/[0.1] text-[#E5E8F0] shrink-0">{{ pickedCard.levelCode || 'V0' }}</text>
                <text class="text-xs font-medium text-[#F4F6FA] truncate">{{ pickedCard.name || '会员' }}</text>
                <text class="text-[11px] font-mono-num text-[#8E95A8] shrink-0">{{ phoneText(pickedCard) }}</text>
              </view>
              <text v-if="pickedCard.cardNo" class="text-[10px] font-mono-num text-[#9DA4B8] shrink-0">卡号 {{ pickedCard.cardNo }}</text>
            </view>
            <view v-if="pickingMember" class="space-y-2">
              <view class="flex items-center gap-2">
                <input :value="memberQuery" placeholder="搜会员姓名 / 手机号 / 尾号..." placeholder-style="color:#6A6E80" class="flex-1 px-3 py-2 rounded-xl bg-[#101016] border border-white/[0.1] text-xs text-[#F3F4F8]" @input="memberQuery = val($event)" @confirm="loadMembers(memberQuery.trim())" />
                <view class="as-btn px-3 py-2 rounded-xl btn-silver text-xs shrink-0" @click="loadMembers(memberQuery.trim())">搜索</view>
              </view>
              <view class="space-y-1.5" style="max-height:156px;overflow-y:auto;">
                <view v-if="!members.length" class="py-3 text-center text-[11px] text-[#7D8498]">暂无可选启用会员</view>
                <view v-for="m in members" :key="m.id" class="px-3 py-2 rounded-xl flex items-center justify-between gap-2" :class="pickedCard && pickedCard.id === m.id ? 'btn-silver' : 'btn-dark'" @click="chooseMember(m)">
                  <view class="flex items-center gap-1.5 min-w-0">
                    <text class="text-[10px] font-mono-num shrink-0">{{ m.levelCode }}</text>
                    <text class="text-xs font-medium truncate">{{ m.name || '会员' }}</text>
                    <text class="text-[10.5px] font-mono-num text-[#8E95A8] shrink-0">{{ phoneText(m) }}</text>
                  </view>
                  <text class="text-[10.5px] font-mono-num shrink-0">余 {{ fmt(m.balance) }}</text>
                </view>
              </view>
            </view>
          </view>

          <!-- 图形礼券网格 -->
          <view class="space-y-2">
            <view class="flex items-center justify-between px-1">
              <text class="text-[11px] font-medium text-[#CFD6E6]">选择赠送礼券</text>
              <text class="text-[10px] text-[#8E95A8] font-mono-num">已选 {{ totalSelectedCount }} 张（单次上限 50）</text>
            </view>
            <view v-if="loading" class="py-8 text-center text-xs text-[#7D8498]">加载礼券模板中...</view>
            <view v-else-if="!enabledTemplates.length" class="k63-sm-card py-8 text-center text-xs text-[#7D8498]">暂无可发放的启用礼券，请先在「礼券设置」新建</view>
            <view v-else class="grid grid-cols-2 gap-2.5">
              <view
                v-for="t in enabledTemplates"
                :key="t.id"
                class="rounded-2xl p-3 flex flex-col justify-between space-y-2.5 border"
                :class="(qtyMap[t.id] || 0) > 0 ? 'card-crimson border-[#C4253D]/60' : 'bg-[#08080C] border-white/[0.09]'"
                :data-qa="'issue-tpl-' + t.id"
              >
                <view class="space-y-1.5">
                  <view class="flex items-center justify-between gap-1">
                    <text class="px-2 py-0.5 rounded-full text-[9.5px] font-medium" :class="t.couponType === 2 ? 'bg-[#C4253D]/25 text-[#E5687D]' : 'bg-white/[0.1] text-[#E5E8F0]'">{{ t.couponType === 2 ? '代金券' : '商品券' }}</text>
                    <text class="text-[9.5px] font-mono-num text-[#7D8498]">余 {{ remainStock(t) }}</text>
                  </view>
                  <view v-if="t.couponType === 2" class="font-mono-num text-base font-semibold text-[#F4F6FA]">{{ fmt(yuan(t.faceValue || 0)) }}</view>
                  <view v-else class="text-xs font-semibold text-[#F4F6FA] truncate">{{ t.name }}</view>
                  <view v-if="t.couponType === 2" class="text-[11px] font-medium text-[#CFD6E6] truncate">{{ t.name }}</view>
                  <view class="text-[10px] text-[#8E95A8] truncate">{{ tplSummary(t) }}</view>
                  <view class="text-[9.5px] text-[#6A6E80] font-mono-num truncate">{{ tplValidText(t) }}</view>
                </view>

                <view class="flex items-center justify-between pt-2 border-t border-white/[0.07]">
                  <view class="as-btn-c w-7 h-7 rounded-full btn-dark text-sm text-center" @click="stepQty(t, -1)">−</view>
                  <text class="font-mono-num text-sm font-semibold" :class="(qtyMap[t.id] || 0) > 0 ? 'text-[#F4F6FA]' : 'text-[#6A6E80]'">{{ qtyMap[t.id] || 0 }}</text>
                  <view class="as-btn-c w-7 h-7 rounded-full text-sm text-center" :class="(qtyMap[t.id] || 0) > 0 ? 'btn-vapor' : 'btn-silver'" @click="stepQty(t, 1)">+</view>
                </view>
              </view>
            </view>
          </view>

          <!-- 发券备注 -->
          <view class="space-y-1.5">
            <view class="text-[10.5px] text-[#8E95A8] px-1">发券说明（选填，留痕记入审计）</view>
            <input type="text" :value="reason" :maxlength="48" placeholder="如：生日礼遇 / 熟客回馈 / 活动补偿" placeholder-style="color:#6A6E80" class="w-full px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] text-xs text-[#F3F4F8]" @input="reason = val($event)" />
          </view>
        </view>
      </scroll-view>

      <view class="px-5 pt-3 pb-6 border-t border-white/[0.06] shrink-0 k64-safe-b">
        <view
          class="as-btn w-full py-3 rounded-full text-xs text-center font-medium"
          :class="pickedCard && totalSelectedCount > 0 ? 'btn-vapor' : 'btn-dark opacity-50'"
          data-qa="member-issue-confirm"
          @click="confirmIssue()"
        >{{ !pickedCard ? '请先选择目标会员' : totalSelectedCount > 0 ? '确认发放 ' + totalSelectedCount + ' 张礼券' : '请选择至少 1 张礼券' }}</view>
      </view>
    </view>
  </view>
</template>
