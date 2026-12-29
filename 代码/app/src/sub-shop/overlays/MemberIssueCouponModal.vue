<script setup lang="ts">
defineOptions({ options: { virtualHost: true } })
// 1.0.10 今日-11：会员发券弹层（支持工作台选人发券 & 会员列表右栏直达发券，图形礼券卡 + 数量步进 + ridKeeper 幂等）
import { computed, onMounted, ref } from 'vue'
import { state as coreState, closeOverlay, fmt, showToast } from '../../v62/core'
import { live, shopCanModule, shopIsOwner, shopIssueMemberCoupons } from '../shopLive'
import * as Api from '@/api/bar'
import { yuan } from '../../v62/live/shared'

const props = defineProps<{ card?: any }>()
const state = coreState as any

const isOwner = computed(() => shopIsOwner())
const loading = ref(false)
const memberQuery = ref('')
const members = ref<any[]>([])
// 1.0.11 #15：支持单选与批量多选会员发券（上限 50 人）
const pickedCards = ref<any[]>(props.card ? [{ ...props.card }] : [])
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

// 1.0.13 #13：发券与批量发券支持直接点击数字输入框修改张数
function setQtyDirect(tpl: any, raw: string) {
  const id = Number(tpl.id)
  const digits = String(raw || '').replace(/\D/g, '')
  const want = digits ? parseInt(digits, 10) : 0
  const cur = Number(qtyMap.value[id] || 0)
  const otherSum = totalSelectedCount.value - cur
  const rem = remainStock(tpl)
  const cap = Math.max(0, Math.min(rem, 50 - otherSum))
  let next = Math.max(0, want)
  if (next > cap) {
    showToast(rem < 50 - otherSum ? `该券仅剩库存 ${rem} 张` : '单次发券最多 50 张', true)
    next = cap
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

function isMemberPicked(id: number): boolean {
  return pickedCards.value.some((c: any) => Number(c.id) === Number(id))
}

function togglePickMember(c: any) {
  const id = Number(c && c.id)
  if (!id) return
  const idx = pickedCards.value.findIndex((x: any) => Number(x.id) === id)
  if (idx >= 0) {
    pickedCards.value.splice(idx, 1)
  } else {
    if (pickedCards.value.length >= 50) return showToast('单次批量发券最多选 50 位会员', true)
    pickedCards.value.push(c)
  }
}

const allPageMembersPicked = computed(() => members.value.length > 0 && members.value.every((m: any) => isMemberPicked(m.id)))

function toggleSelectAllMembers() {
  if (!members.value.length) return
  const allOn = members.value.every((m: any) => isMemberPicked(m.id))
  if (allOn) {
    const curIds = new Set(members.value.map((m: any) => Number(m.id)))
    pickedCards.value = pickedCards.value.filter((c: any) => !curIds.has(Number(c.id)))
  } else {
    for (const m of members.value) {
      if (pickedCards.value.length >= 50) break
      if (!isMemberPicked(m.id)) pickedCards.value.push(m)
    }
  }
}

async function openMemberPicker() {
  pickingMember.value = !pickingMember.value
  if (pickingMember.value && !members.value.length) await loadMembers(memberQuery.value.trim())
}

async function confirmIssue() {
  if (live.busy || !shopCanModule('member_coupon')) return
  if (!pickedCards.value.length) return showToast('请至少选择 1 位要发券的会员', true)
  const items: { templateId: number; quantity: number }[] = []
  Object.keys(qtyMap.value).forEach((k) => {
    const qty = Number(qtyMap.value[Number(k)] || 0)
    if (qty > 0) items.push({ templateId: Number(k), quantity: qty })
  })
  if (!items.length) return showToast('请至少选择 1 张礼券', true)
  const cardIds = pickedCards.value.map((c: any) => Number(c.id))
  if (totalSelectedCount.value * cardIds.length > 500) {
    return showToast('单次批量发券总张数不可超过 500 张', true)
  }
  const ok = await shopIssueMemberCoupons({
    cardId: cardIds.length === 1 ? cardIds[0] : undefined,
    cardIds: cardIds.length > 1 ? cardIds : undefined,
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
          <!-- 目标会员选择卡（1.0.11 #15 支持单选与批量多选会员） -->
          <view class="p-3 rounded-2xl bg-[#08080C] border border-white/[0.08] space-y-2">
            <view class="flex items-center justify-between gap-2">
              <text class="text-[11px] font-medium text-[#CFD6E6]">发放对象（已选 {{ pickedCards.length }} 人）</text>
              <view class="flex items-center gap-2">
                <text v-if="pickingMember && members.length" class="text-[10.5px] text-[#CFD6E6]" @click="toggleSelectAllMembers()">{{ allPageMembersPicked ? '取消本页全选' : '全选本页' }}</text>
                <text class="text-[10.5px] k63-c-peach" @click="openMemberPicker()">{{ pickingMember ? '收起列表' : '批量选人' }}</text>
              </view>
            </view>
            <view v-if="pickedCards.length && !pickingMember" class="flex flex-wrap gap-1.5">
              <view v-for="pc in pickedCards" :key="'pc-' + pc.id" class="px-2.5 py-1 rounded-full bg-white/[0.06] border border-white/[0.1] flex items-center gap-1.5 text-[11px]">
                <text class="text-[#F4F6FA]">{{ pc.name || '会员' }}</text>
                <text class="text-[10px] font-mono-num text-[#8E95A8]">{{ phoneText(pc) }}</text>
                <text class="text-[10px] text-[#8E95A8]" @click="togglePickMember(pc)">✕</text>
              </view>
            </view>
            <view v-if="pickingMember" class="space-y-2">
              <view class="flex items-center gap-2">
                <input :value="memberQuery" placeholder="搜会员姓名 / 手机号 / 尾号..." placeholder-style="color:#6A6E80" class="flex-1 px-3 py-2 rounded-xl bg-[#101016] border border-white/[0.1] text-xs text-[#F3F4F8]" @input="memberQuery = val($event)" @confirm="loadMembers(memberQuery.trim())" />
                <view class="as-btn px-3 py-2 rounded-xl btn-silver text-xs shrink-0" @click="loadMembers(memberQuery.trim())">搜索</view>
              </view>
              <view class="space-y-1.5">
                <view v-if="!members.length" class="py-3 text-center text-[11px] text-[#7D8498]">暂无可选启用会员</view>
                <view v-for="m in members" :key="m.id" class="px-3 py-2 rounded-xl flex items-center justify-between gap-2" :class="isMemberPicked(m.id) ? 'btn-silver' : 'btn-dark'" @click="togglePickMember(m)">
                  <view class="flex items-center gap-1.5 min-w-0">
                    <text class="text-xs font-semibold shrink-0">{{ isMemberPicked(m.id) ? '☑' : '☐' }}</text>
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
                  <input
                    type="number"
                    :value="String(qtyMap[t.id] || 0)"
                    class="font-mono-num text-sm font-semibold text-center rounded-lg bg-white/[0.06] border border-white/[0.1]"
                    :class="(qtyMap[t.id] || 0) > 0 ? 'text-[#F4F6FA]' : 'text-[#8E95A8]'"
                    style="width:46px;height:28px;"
                    :data-qa="'issue-qty-inp-' + t.id"
                    @input="setQtyDirect(t, val($event))"
                  />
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
          :class="pickedCards.length && totalSelectedCount > 0 ? 'btn-vapor' : 'btn-dark opacity-50'"
          data-qa="member-issue-confirm"
          @click="confirmIssue()"
        >{{ !pickedCards.length ? '请先选择目标会员' : totalSelectedCount > 0 ? (pickedCards.length > 1 ? ('批量发送 · ' + pickedCards.length + ' 人 × ' + totalSelectedCount + ' 张（共 ' + (pickedCards.length * totalSelectedCount) + ' 张）') : ('确认发放 ' + totalSelectedCount + ' 张礼券')) : '请选择至少 1 张礼券' }}</view>
      </view>
    </view>
  </view>
</template>
