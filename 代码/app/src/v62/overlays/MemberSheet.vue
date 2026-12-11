<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 0.6.1 会员储值面板（母本没有这一块，照现成面板的写法拼的）。两种用法：
//   mode = 'manage'：查卡、充值（没有卡，充值就是建卡）。看板"今日充值 ›"、更多页"会员储值"进来。
//   mode = 'pay'   ：结账时扣卡。按手机号或尾号找到卡，从卡里扣这张单还差的钱（余额不够就扣到没有为止，剩下的换别的方式收）。
// 钱都以后端为准：余额是后端给的，充值、扣卡成功以后重新取一遍。
import { computed, ref } from 'vue'
import { state as coreState, fmt, closeOverlay } from '../core'
import { live, memberSearch, memberTopupNow, memberPayNow } from '../live'

// table：在哪一桌里打开的（结账页进来的带桌号，充值记到这一桌名下；看板、更多页进来的没有，算无桌散充）
const props = defineProps<{ mode: string; due: number; table?: string }>()
// 扣卡时余额不够，可以先切到充值，充完再切回来
const mode = ref(props.mode)
const paying = computed(() => mode.value === 'pay')
const state = coreState as any
// 这笔充值的业绩算给谁：默认是现在操作的人，可以改成别的员工（0.6.4：充值本金算业绩）
const staff = ref<string>(state.currentStaff || '')
const staffs = computed<string[]>(() => (state.staffList && state.staffList.length ? state.staffList : [state.currentStaff]).filter(Boolean))
const q = ref('')
const cards = ref<any[]>([])
const picked = ref<any>(null)
const searched = ref(false)
const name = ref('')
const amount = ref('')
const gift = ref('')
const method = ref('wx')
const AMOUNTS = [200, 500, 1000, 2000]
const METHODS = [{ id: 'wx', label: '微信' }, { id: 'ali', label: '支付宝' }, { id: 'cash', label: '现金' }]
const val = (e: any) => String(e.detail.value || '')
const fullPhone = computed(() => /^1\d{10}$/.test(q.value.trim()))
const pri = computed(() => Number(amount.value) || 0)
const gif = computed(() => Number(gift.value) || 0)
// 扣多少：卡里的钱够就扣这张单还差的，不够就把卡里的扣完
const take = computed(() => (picked.value ? Math.min(picked.value.balance, props.due) : 0))

async function search() {
  const k = q.value.trim()
  if (k.length < 4) return
  cards.value = await memberSearch(k)
  searched.value = true
  picked.value = cards.value.length === 1 ? cards.value[0] : null
  if (picked.value) name.value = picked.value.name || ''
}
function pick(c: any) { picked.value = c; q.value = c.phone; name.value = c.name || '' }
async function topup() {
  const phone = picked.value ? picked.value.phone : q.value.trim()
  const c = await memberTopupNow({ phone, name: name.value.trim(), principal: pri.value, gift: gif.value, method: method.value, staff: staff.value, table: props.table })
  if (c) { picked.value = c; cards.value = [c]; amount.value = ''; gift.value = ''; if (props.mode === 'pay') mode.value = 'pay' }
}
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-3" data-qa="member-sheet">
      <view class="flex items-center justify-between">
        <view>
          <view class="text-sm font-semibold text-[#F4F6FA]">{{ paying ? '会员卡扣款 · ' + fmt(due) : '会员储值' }}</view>
          <view class="text-[10px] text-[#8E93A4] mt-0.5">{{ paying ? '先扣本金再扣赠送 · 会员消费单列，不重复算实收' : '充值本金算归属员工业绩，不算酒水实收 · 现金充值计入本班应有现金' }}</view>
        </view>
        <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center" data-qa="member-close" @click="closeOverlay()">✕</view>
      </view>

      <view class="flex items-center gap-2">
        <input type="number" :value="q" :maxlength="11" :placeholder="paying ? '手机号或后 4 位' : '手机号（11 位）或后 4 位'" placeholder-style="color:#6A6E80" class="flex-1 px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-sm text-[#F3F4F8]" data-qa="member-phone" @input="q = val($event); picked = null; searched = false" />
        <view class="as-btn px-4 py-2.5 rounded-full text-xs text-center" :class="q.trim().length >= 4 ? 'btn-silver' : 'btn-dark'" data-qa="member-search" @click="search()">查卡</view>
      </view>

      <view v-if="searched && cards.length > 1 && !picked" class="space-y-2">
        <view v-for="c in cards" :key="c.id" class="w-full py-3 px-4 rounded-xl btn-dark text-left text-xs flex justify-between" @click="pick(c)">
          <text>{{ c.name || '会员' }} · <text class="font-mono-num">{{ c.phone }}</text></text>
          <text class="text-[#CFD6E6] font-mono-num">余 {{ fmt(c.balance) }}</text>
        </view>
      </view>

      <view v-if="picked" class="p-3.5 rounded-2xl card-metal flex items-center justify-between" data-qa="member-card">
        <view>
          <view class="text-xs text-[#F3F4F8] font-medium">{{ picked.name || '会员' }} · <text class="font-mono-num">{{ picked.phone }}</text></view>
          <view class="text-[10px] text-[#8E93A4] mt-1 font-mono-num">本金 {{ fmt(picked.principal) }} · 赠送 {{ fmt(picked.gift) }} · 累计充值 {{ fmt(picked.totalTopup) }}</view>
        </view>
        <view class="text-right">
          <view class="text-[10px] text-[#8E93A4]">余额</view>
          <view class="font-mono-num text-lg font-medium silver-text">{{ fmt(picked.balance) }}</view>
        </view>
      </view>
      <view v-else-if="searched && cards.length === 0" class="py-3 text-center text-xs text-[#8E93A4]">{{ paying ? '没有找到这张卡' : fullPhone ? '这个手机号还没有卡，充值即建卡' : '没有找到；建新卡请填完整的 11 位手机号' }}</view>

      <!-- 扣卡 -->
      <template v-if="paying">
        <view v-if="picked && picked.balance < due" class="flex items-center justify-between px-1">
          <text class="text-[10px] text-[#E06478]">余额不够这一单：先扣 {{ fmt(take) }}，剩下 {{ fmt(due - take) }} 换别的方式收</text>
          <text class="text-[10px] text-[#CFD6E6] underline shrink-0 ml-2" data-qa="member-go-topup" @click="mode = 'manage'">先充值 ›</text>
        </view>
        <view class="as-btn w-full py-3 rounded-full text-xs text-center" :class="picked && take > 0 ? 'btn-vapor' : 'btn-dark'" data-qa="member-pay" @click="picked && take > 0 && memberPayNow(picked.id, take)">{{ picked ? (take > 0 ? '确认扣卡 ' + fmt(take) : '卡里没有余额') : '先查到卡' }}</view>
      </template>

      <!-- 充值 -->
      <template v-else-if="picked || (searched && fullPhone)">
        <input v-if="!picked" :value="name" :maxlength="16" placeholder="称呼（如 林先生，可不填）" placeholder-style="color:#6A6E80" class="w-full px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] text-xs text-[#F3F4F8]" data-qa="member-name" @input="name = val($event)" />
        <view class="grid grid-cols-4 gap-2">
          <view v-for="a in AMOUNTS" :key="a" class="as-btn py-2 rounded-full font-mono-num text-[11px] text-center" :class="pri === a ? 'btn-silver' : 'btn-dark'" :data-qa="'member-amt-' + a" @click="amount = String(a)">{{ a }}</view>
        </view>
        <view class="grid grid-cols-2 gap-2">
          <input type="digit" :value="amount" placeholder="充值本金（元）" placeholder-style="color:#6A6E80" class="px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-sm text-[#F3F4F8]" data-qa="member-amount" @input="amount = val($event)" />
          <input type="digit" :value="gift" placeholder="赠送（元，可不填）" placeholder-style="color:#6A6E80" class="px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-sm text-[#F3F4F8]" data-qa="member-gift" @input="gift = val($event)" />
        </view>
        <!-- 业绩归属：充值本金算这位员工的业绩（0.6.4） -->
        <view class="flex items-center gap-2" data-qa="member-staff-row">
          <text class="text-[10px] text-[#8E93A4] shrink-0">业绩归属{{ table ? ' · ' + table + ' 桌' : '' }}</text>
          <view class="flex items-center gap-1.5 overflow-x-auto no-scrollbar">
            <view v-for="n in staffs" :key="n" class="as-btn px-2.5 py-1 rounded-full text-[10px] text-center shrink-0" :class="staff === n ? 'btn-silver' : 'btn-dark'" @click="staff = n">{{ n }}</view>
          </view>
        </view>
        <view class="grid grid-cols-3 gap-2">
          <view v-for="m in METHODS" :key="m.id" class="as-btn py-2 rounded-full text-[11px] text-center" :class="method === m.id ? 'btn-silver' : 'btn-dark'" :data-qa="'member-method-' + m.id" @click="method = m.id">{{ m.label }}</view>
        </view>
        <view class="as-btn w-full py-3 rounded-full text-xs text-center" :class="pri > 0 ? 'btn-vapor' : 'btn-dark'" data-qa="member-topup" @click="pri > 0 && !live.busy && topup()">{{ pri > 0 ? '确认充值 ' + fmt(pri) + (gif > 0 ? ' · 送 ' + fmt(gif) : '') : '填充值金额' }}</view>
      </template>
    </view>
  </view>
</template>
