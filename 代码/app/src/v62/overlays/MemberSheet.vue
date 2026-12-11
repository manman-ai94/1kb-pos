<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 0.6.1 会员储值面板（母本没有这一块，照现成面板的写法拼的）。两种用法：
//   mode = 'manage'：查卡、充值（没有卡，充值就是建卡）。看板"今日充值 ›"、更多页"会员储值"进来。
//   mode = 'pay'   ：结账时扣卡。按手机号或尾号找到卡，从卡里扣这张单还差的钱（余额不够就扣到没有为止，剩下的换别的方式收）。
// 钱都以后端为准：余额是后端给的，充值、扣卡成功以后重新取一遍。
import { computed, onMounted, ref } from 'vue'
import { state as coreState, fmt, closeOverlay } from '../core'
import { live, memberSearch, memberTopupNow, memberPayNow, memberTxns, memberCanUndo, memberUndoNow, seatedTableNos, memberPresets, refreshTables } from '../live'

// table：在哪一桌里打开的（结账页进来的带桌号，充值记到这一桌名下；看板、更多页进来的没有，算无桌散充）
const props = defineProps<{ mode: string; due: number; table?: string }>()
// 扣卡时余额不够，可以先切到充值，充完再切回来
const mode = ref(props.mode)
const paying = computed(() => mode.value === 'pay')
const state = coreState as any
// 这笔充值的业绩算给谁：默认是现在操作的人，可以改成别的员工（0.6.4：充值本金算业绩）
const staff = ref<string>(state.currentStaff || '')
const staffs = computed<string[]>(() => (state.staffList && state.staffList.length ? state.staffList : [state.currentStaff]).filter(Boolean))
// 关联桌号：这笔充值记在哪一桌名下（排行的明细按桌号分）。空着是"吧台（无桌）"；从结账页进来的默认是当前那一桌，可以改
const tableSel = ref<string>(props.table || '')
const tableOpts = computed<string[]>(() => { const l = seatedTableNos(); return props.table && !l.includes(props.table) ? [props.table, ...l] : l })
// 充值流水：点开才取。confirmId 是点了"撤回"、等着再点一下确认的那一笔
const showTx = ref(false)
const txns = ref<any[]>([])
const confirmId = ref(0)
const canUndo = computed(() => memberCanUndo())
async function loadTx() { txns.value = picked.value ? await memberTxns(picked.value.id) : [] }
async function toggleTx() { showTx.value = !showTx.value; confirmId.value = 0; if (showTx.value) await loadTx() }
async function undo(t: any) {
  const c = await memberUndoNow(t.id, picked.value.phone)
  confirmId.value = 0
  if (c) { picked.value = c; cards.value = [c] }
  await loadTx()
}
const q = ref('')
const cards = ref<any[]>([])
const picked = ref<any>(null)
const searched = ref(false)
const name = ref('')
const amount = ref('')
const gift = ref('')
const method = ref('wx')
// 充值快捷档位（0.6.6）：打开面板时取店主在"门店管理 → 提成与充卡档"里配的（本金、赠送，元）；取不到就是原来这四个
const presets = ref<any[]>([{ principal: 200, gift: 0 }, { principal: 500, gift: 0 }, { principal: 1000, gift: 0 }, { principal: 2000, gift: 0 }])
onMounted(async () => {
  // 0.6.7 打开时悄悄重取一遍桌台："关联桌号"里的在座桌要是最新的（取不到不提示）
  if (live.on) { try { const p: any = refreshTables(); if (p && p.catch) p.catch(() => {}) } catch (e) {} }
  presets.value = await memberPresets()
})
// 0.6.7 有一档带短标：按钮上把短标带出来，一行排两个才放得下（按钮不折行）
const anyTag = computed(() => presets.value.some((x: any) => !!x.tag))
// 点一档：本金填进去，这一档配的赠送也一起填进赠送框（防手抖输错赠送）；这一档不送就把赠送框清空
function pickPreset(p: any) { amount.value = String(p.principal); gift.value = p.gift > 0 ? String(p.gift) : '' }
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
  showTx.value = false; txns.value = []; confirmId.value = 0
  if (picked.value) name.value = picked.value.name || ''
}
function pick(c: any) { picked.value = c; q.value = c.phone; name.value = c.name || ''; showTx.value = false; txns.value = []; confirmId.value = 0 }
async function topup() {
  const phone = picked.value ? picked.value.phone : q.value.trim()
  const c = await memberTopupNow({ phone, name: name.value.trim(), principal: pri.value, gift: gif.value, method: method.value, staff: staff.value, table: tableSel.value })
  if (c) { picked.value = c; cards.value = [c]; amount.value = ''; gift.value = ''; if (showTx.value) await loadTx(); if (props.mode === 'pay') mode.value = 'pay' }
}
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-3" style="max-height:88%;overflow-y:auto;" data-qa="member-sheet">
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
      <template v-else-if="searched && cards.length === 0">
        <view class="py-3 text-center text-xs text-[#8E93A4]">{{ paying ? (fullPhone ? '这个手机号还没有卡' : '没有找到这张卡；要建新卡请填完整的 11 位手机号') : fullPhone ? '这个手机号还没有卡，充值即建卡' : '没有找到；建新卡请填完整的 11 位手机号' }}</view>
        <!-- 结账时查不到卡：当场建卡充值，桌号带着（这笔充值的业绩和明细记在这一桌名下），充完自动回到扣卡 -->
        <view v-if="paying && fullPhone" class="as-btn w-full py-3 rounded-full btn-silver text-xs text-center" data-qa="member-create" @click="mode = 'manage'">建卡并充值 ›</view>
      </template>

      <!-- 充值流水：查到卡以后可以点开看；有退款和现金权限的人可以撤回（点两下：撤回 → 确认撤回） -->
      <view v-if="picked && !paying" class="space-y-1.5" data-qa="member-tx-block">
        <view class="flex items-center justify-between px-1 text-[10px]" data-qa="member-tx-toggle" @click="toggleTx()">
          <text class="text-[#8E93A4]">充值流水</text>
          <text class="text-[#CFD6E6]">{{ showTx ? '收起' : '查看 ›' }}</text>
        </view>
        <view v-if="showTx" class="rounded-xl bg-[#08080C] border border-white/[0.08] px-3 py-1" style="max-height:150px;overflow-y:auto;">
          <view v-if="!txns.length" class="py-3 text-center text-[10px] text-[#6A6E80]">还没有充值记录</view>
          <view v-for="t in txns" :key="t.id" class="py-2 border-b border-white/[0.05] flex items-center justify-between gap-2 text-[10.5px]" :data-qa="'member-tx-' + t.id">
            <view class="min-w-0">
              <view class="font-mono-num" :class="t.undo ? 'text-[#9DA4B8]' : t.undone ? 'text-[#6A6E80]' : 'text-[#F3F4F8]'">{{ t.undo ? '撤回 ' : '充值 ' }}{{ (t.principal >= 0 ? '+' : '') + fmt(t.principal) }}{{ t.gift ? (t.undo ? ' · 扣回赠送 ' : ' · 送 ') + fmt(Math.abs(t.gift)) : '' }}{{ t.undone ? '（已撤回）' : '' }}</view>
              <view class="text-[#6A6E80] truncate mt-0.5">{{ [t.at, t.method, t.staff ? '归 ' + t.staff : '', t.table ? t.table + ' 桌' : '吧台'].filter(Boolean).join(' · ') }}</view>
            </view>
            <template v-if="canUndo && !t.undo && !t.undone">
              <view v-if="confirmId === t.id" class="flex items-center gap-1.5 shrink-0">
                <view class="as-btn px-2.5 py-1 rounded-full btn-vapor text-[10px] text-center" data-qa="member-undo-yes" @click="undo(t)">确认撤回</view>
                <view class="as-btn px-2.5 py-1 rounded-full btn-dark text-[10px] text-center" data-qa="member-undo-no" @click="confirmId = 0">不撤</view>
              </view>
              <view v-else class="as-btn px-2.5 py-1 rounded-full btn-dark text-[10px] text-[#E06478] text-center shrink-0" data-qa="member-undo" @click="confirmId = t.id">撤回</view>
            </template>
          </view>
        </view>
      </view>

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
        <view class="grid gap-2" :class="anyTag ? 'grid-cols-2' : presets.length > 4 || presets.some((x) => x.gift > 0) ? 'grid-cols-3' : 'grid-cols-4'">
          <view v-for="p in presets" :key="p.principal" class="as-btn py-2 px-2 rounded-full font-mono-num text-[11px] text-center truncate" :class="pri === p.principal ? 'btn-silver' : 'btn-dark'" :data-qa="'member-amt-' + p.principal" @click="pickPreset(p)">{{ (p.tag ? p.tag + ' · ' : '') + (p.gift > 0 ? p.principal + ' 送 ' + p.gift : p.principal) }}</view>
        </view>
        <view class="grid grid-cols-2 gap-2">
          <input type="digit" :value="amount" placeholder="充值本金（元）" placeholder-style="color:#6A6E80" class="px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-sm text-[#F3F4F8]" data-qa="member-amount" @input="amount = val($event)" />
          <input type="digit" :value="gift" placeholder="赠送（元，可不填）" placeholder-style="color:#6A6E80" class="px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-sm text-[#F3F4F8]" data-qa="member-gift" @input="gift = val($event)" />
        </view>
        <!-- 业绩归属：充值本金算这位员工的业绩（0.6.4） -->
        <view class="flex items-center gap-2" data-qa="member-staff-row">
          <text class="text-[10px] text-[#8E93A4] shrink-0">业绩归属</text>
          <view class="flex items-center gap-1.5 overflow-x-auto no-scrollbar">
            <view v-for="n in staffs" :key="n" class="as-btn px-2.5 py-1 rounded-full text-[10px] text-center shrink-0" :class="staff === n ? 'btn-silver' : 'btn-dark'" @click="staff = n">{{ n }}</view>
          </view>
        </view>
        <!-- 关联桌号：这笔充值记在哪一桌名下；不选就是吧台（无桌散充） -->
        <view class="flex items-center gap-2" data-qa="member-table-row">
          <text class="text-[10px] text-[#8E93A4] shrink-0">关联桌号</text>
          <view class="flex items-center gap-1.5 overflow-x-auto no-scrollbar">
            <view class="as-btn px-2.5 py-1 rounded-full text-[10px] text-center shrink-0" :class="tableSel === '' ? 'btn-silver' : 'btn-dark'" data-qa="member-table-none" @click="tableSel = ''">吧台（无桌）</view>
            <view v-for="n in tableOpts" :key="n" class="as-btn px-2.5 py-1 rounded-full font-mono-num text-[10px] text-center shrink-0" :class="tableSel === n ? 'btn-silver' : 'btn-dark'" :data-qa="'member-table-' + n" @click="tableSel = n">{{ n }}</view>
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
