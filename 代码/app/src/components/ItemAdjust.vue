<!--
  点了单上的一样酒之后弹出来的面板：把它退掉几份，或者送给客人几份。
  手机上从底部滑出，平板上在屏幕中间。每做一次都要选一个原因，后端会记下是谁做的。
  能不能退单、能不能赠送，看这个人的岗位（老板在员工页里设）；不能做的那一样是灰的。
  赠送有每班上限（按原价算，每人各算各的；送了又退额度回来；预设优惠送的不算；店主不受限）：
    切到"赠送"时，数量下面一行小字"本班可赠 ¥32"；这一次（单价 × 份数）超了，那几个字变红、按钮变灰，后端照样拦。
    还能送多少由外面打开面板时取好传进来（giftLeft）；不限额、店主、还没取到都是空，不显示这一行。
    那一班过了第二天早上 6 点还没交（额度是这几晚合用的），后面接一截红字"11月29日 未交班"（giftNote），提醒去交班。
  桌台详情和结账页（反结账时逐样点）都用它。
  团购套餐那一行（整改 C）：标题"美团 · 双人特调"，下面"¥99 × 2"；只能退单（整份退，下面的几杯跟着退），没有"赠送"；
    收了券的那几份要先退券：最多能退"没退的 − 已收券的"份，一份都退不了时数量那一行换成"已收券，先退券"。
    收了一部分券的，下面那一行后面写"已收券 1"。套餐里的一杯不单独弹这个面板（桌台详情、结账页都只让点套餐那一行）。

  整改 D：
  - 有送有收钱（这样酒既有送出去的、又有收钱的）：退单时数量上面一排"正价 2 · 赠送 1"，默认正价。
    正价是先退收钱的，不够再退送的（最多退到一份不剩，退到送的那几份时按钮上写"含赠 1"）；赠送是只退送出去的那几份。
    只剩送的没有收钱的，不出这一排，按钮上写"赠送"。退掉送出去的那杯，送的人这一班的赠送额度回来（后端管）。
  - 这一轮已出品（不是反结账时的补单）：退单时多一排"已出品 · 未出品"，默认"已出品"，按钮写"退掉 1 份 · 出品后退"（钱照退单算，单列出来）；
    改成"未出品"（还没做就退了、点错了马上退），这次就不算出品后退，后端记下是谁改的，今日订单、交班单上看得到。
    2026-12-09 取消了"待出品"（用户定）：下单就算出品，所以每一轮都是已出品，这一排不再只限反结账中；名字旁边原来那个红色"已出品"拿掉了
    （每一样都有，不分什么）。12-09 以前下的、没点过"出品"的轮次照旧：退掉不算出品后退，这一排不出。
    补单那一轮（补记账）退掉自动不算出品后退，这一排也不出。
  - 按钮上面一行"退后应收 ¥270　原 ¥280"（赠送写"送后应收"）：选完数量、种类停 300 毫秒，后端在一个一定回滚的事务里照真的走一遍
    （预设优惠重算、减免自动降、多收、赠送额度、代金券），有说明接在后面（"满减封顶""减免降到 ¥6.80"）。
    后端说做不了（要先退款、超了本班额度、要先退券……），这一行写原因、按钮变灰。取不到就不显示，不挡操作；
    换了数量、种类还没取回来的这一会儿，上一次的那一行先变淡。
  - 操作编号由外面的页面管（照结账页的团购券面板）：面板只把退还是送、几份、退哪种、原因、记为未出品交出去，
    外面按"哪一样、退还是送、几份、退哪种"认是不是同一次，同一次就用同一个编号，做成了、或者报"操作编号重复了"才换。
    所以回包丢了，关了面板再开、退同样的份数，后端认出做过了，不会多退一份。
  - 交出去的份数、退哪种只认店员自己点的（整改 D 核对时改的）：外面重新取了单（回包丢了以后、每 15 秒）不替他改。
    以前份数超了这样酒还能退的会自动收小、"正价 · 赠送"那一排没了会自动变回正价：回包丢了（其实已经退了）一刷新，
    份数、种类被改掉，再点就换了新编号、又退一次。现在照原样留着，再点就是原样重发（同样的份数、种类、编号），后端认出做过了原样返回；
    真是别人刚退了几份、份数超了的，后端报"最多 N 份"，店员自己点加减号改了才算新的一次。
    选了"赠送"以后送的那几份没了，"正价 · 赠送"那一排照样留着（赠送 0），好让店员自己点回正价。
-->
<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue'
import { KIND_SET, previewAdjust } from '@/api/bar'
import type { AdjustPart, AdjustPreview, OrderItem } from '@/api/bar'
import { money, yuan } from '@/utils/format'
import { PLATFORM } from '@/utils/groupon'

const props = withDefaults(
  defineProps<{
    show: boolean
    wide: boolean
    item: OrderItem | null
    busy: boolean
    error: string
    canVoid: boolean
    canGift: boolean
    /** 本班还能送多少，单位：分。空是不限额、店主，或者还没取到：不显示"本班可赠"那一行 */
    giftLeft?: number | null
    /** 跟在"本班可赠"后面的一截红字，比如"11月29日 未交班"。空就不显示 */
    giftNote?: string
    /** 这样酒那一轮出品了没有 */
    made?: boolean
    /** 那一轮是反结账时从结账页"补单"下的（补记账，酒早就上过了）：退掉不算出品后退 */
    backfill?: boolean
  }>(),
  { giftLeft: null, giftNote: '', made: false, backfill: false }
)
const emit = defineEmits<{
  (e: 'close'): void
  /** part：退单退哪一种（赠送不用，给 charged）；notMade：已出品的这一轮这次记成"未出品"（不算出品后退） */
  (e: 'submit', type: 'void' | 'gift', quantity: number, reason: string, part: AdjustPart, notMade: boolean): void
}>()

const REASONS = { void: ['点错了', '客人不要了', '沽清', '做错了'], gift: ['熟客', '活动', '赔礼', '老板请'] }
/** 选完数量、种类，停多久再去看退后应收（连点加减号时不一下一下排队锁单） */
const PREVIEW_DELAY = 300
const type = ref<'void' | 'gift'>('void')
const qty = ref(1)
const reason = ref('')
const part = ref<AdjustPart>('charged') // 有送有收钱时退哪种
const notMadePick = ref(false) // 这次退单记成"未出品"
/** 团购套餐那一行 */
const isSet = computed(() => props.item?.kind === KIND_SET)
// 还在单上的份数（退掉的不算）
const live = computed(() => (props.item ? props.item.quantity - props.item.voidQuantity : 0))
// 其中送出去的、收钱的（套餐不能送）
const gifts = computed(() => (props.item && !isSet.value ? Math.max(0, Math.min(live.value, props.item.giftQuantity)) : 0))
const charged = computed(() => live.value - gifts.value)
/** 有送有收钱：退单时让店员选退哪种 */
const both = computed(() => charged.value > 0 && gifts.value > 0)
/**
 * 这次退哪种：店员自己点的（不点就是先退收钱的；只剩送的，先退收钱的退的就是送的）。
 * 不跟着单子自动变：选了"赠送"、送的那几份后来没了（多半是上一次回包丢了、其实已经退了），照样是"赠送"，
 * 再点就是原样重发，后端认出做过了；要退正价的，店员自己点回"正价"
 */
const usePart = computed<AdjustPart>(() => part.value)
/** "正价 · 赠送"那一排：有送有收钱时出；选着"赠送"的一直留着，好让店员自己点回正价 */
const partShown = computed(() => type.value === 'void' && (both.value || part.value === 'gift'))
// 套餐收了券的那几份：要先退券才能退单
const recorded = computed(() => (isSet.value ? Math.min(live.value, props.item?.couponCount || 0) : 0))
// 退单：正价最多退到一份不剩（套餐扣掉收了券的），赠送只退送着的那几份；赠送只能送还在收钱的那几份（套餐不能送）
const maxVoid = computed(() => (usePart.value === 'gift' ? gifts.value : live.value - recorded.value))
const maxGift = computed(() => (isSet.value ? 0 : charged.value))
const max = computed(() => (type.value === 'void' ? maxVoid.value : maxGift.value))
// 这个人的岗位能做哪样、这样酒还能不能做
const giftOk = computed(() => props.canGift && maxGift.value > 0)
// 现在选的这一样，岗位能不能做（不能的那一样是灰的，按钮也是灰的）
const allowed = computed(() => (type.value === 'void' ? props.canVoid : giftOk.value))
/** 这一轮已出品，而且不是补单那一轮：退掉算出品后退 */
const madeShown = computed(() => !!props.made && !props.backfill)
/** 退已出品的那一轮：多一排"已出品 · 未出品" */
const madeChoice = computed(() => type.value === 'void' && madeShown.value)
const notMade = computed(() => madeChoice.value && notMadePick.value)
// 退正价退到了送出去的那几份：其中几份是送的（按钮上写"含赠 1"；全是送的写"赠送"）。份数比还能退的多（原样重发那一下）时不推算
const giftIn = computed(() =>
  type.value === 'void' && usePart.value === 'charged' && qty.value <= max.value ? Math.min(gifts.value, Math.max(0, qty.value - charged.value)) : 0
)
// 标题：酒名；套餐写"美团 · 双人特调"
const title = computed(() => {
  const i = props.item
  if (!i) return ''
  return isSet.value ? [PLATFORM[i.grouponPlatform || 0], i.productName].filter(Boolean).join(' · ') : i.productName
})
// 下面一行：少冰 · ¥38 × 2；套餐：¥99 × 2，收了一部分券的后面写"已收券 1"
const sub = computed(() => {
  const i = props.item
  if (!i) return ''
  const base = `¥${yuan(i.unitPrice)} × ${live.value}`
  if (isSet.value) return recorded.value > 0 && maxVoid.value > 0 ? `${base} · 已收券 ${recorded.value}` : base
  return (i.specText ? i.specText + ' · ' : '') + base
})
// 面板打开、换了一样酒，才回到初始状态（比的是一串字，外面重新取数据不会把选好的冲掉）。
// 操作编号不在这里换：由外面的页面按"是不是同一次"管
watch(
  () => `${props.show}|${props.item?.id}`,
  () => {
    type.value = props.canVoid || isSet.value ? 'void' : 'gift'
    qty.value = 1
    reason.value = ''
    part.value = 'charged'
    notMadePick.value = false
  }
)
// 外面重新取了单、最多能做的份数变少了：份数不自动收小（见开头"交出去的份数、退哪种只认店员自己点的"）。
// 加减号一点就回到能做的范围里
const pick = (t: 'void' | 'gift') => {
  if ((t === 'gift' && !giftOk.value) || (t === 'void' && !props.canVoid)) return
  type.value = t
  qty.value = 1
  reason.value = ''
  part.value = 'charged'
  notMadePick.value = false
}
// 换了退哪种：份数不超过这一种最多能退的
const pickPart = (p: AdjustPart) => {
  part.value = p
  qty.value = Math.max(1, Math.min(qty.value, maxVoid.value))
}
// 加减号：回到 1 到最多能做的份数之间（份数比还能做的多时，点一下就回到范围里）
const step = (d: number) => (qty.value = Math.max(1, Math.min(max.value, qty.value + d)))
// 本班可赠：只在"赠送"、而且外面给了数（有上限）时显示。这一次送的按原价算（单价 × 份数），超了就送不出去
const showQuota = computed(() => type.value === 'gift' && props.giftLeft != null)
const overQuota = computed(() => showQuota.value && !!props.item && props.item.unitPrice * qty.value > (props.giftLeft ?? 0))

// ---------- 退后应收（后端预演一遍） ----------
/** 能去看的时候是这一次选的样子（哪一样、单上现在的份数、退还是送、几份、退哪种、记为未出品），不能看是空 */
const pvKey = computed(() => {
  const i = props.item
  if (!props.show || !i || !allowed.value || max.value <= 0 || qty.value > max.value) return ''
  const v = type.value === 'void'
  return [i.id, i.quantity, i.voidQuantity, i.giftQuantity, type.value, qty.value, v ? usePart.value : '', v && notMade.value ? 1 : 0].join('|')
})
/** 最近一次取回来的：是哪一次选的样子、退还是送 */
const pv = ref<{ key: string; type: 'void' | 'gift'; data: AdjustPreview } | null>(null)
let pvTimer: ReturnType<typeof setTimeout> | undefined
let pvSeq = 0 // 连着取了几次，只认最后一次
watch(
  pvKey,
  (key) => {
    if (pvTimer) clearTimeout(pvTimer)
    const n = ++pvSeq
    if (!key) {
      pv.value = null
      return
    }
    const item = props.item!
    const t = type.value
    const q = qty.value
    const p = usePart.value
    const nm = notMade.value
    pvTimer = setTimeout(async () => {
      try {
        const data = await previewAdjust(item.id, t, q, p, nm)
        if (n === pvSeq) pv.value = { key, type: t, data }
      } catch {
        // 取不到就不显示这一行，不挡操作
        if (n === pvSeq) pv.value = null
      }
    }, PREVIEW_DELAY)
  },
  { immediate: true }
)
onUnmounted(() => {
  if (pvTimer) clearTimeout(pvTimer)
})
/** 跟现在选的一样的那一次（还没取回来、或者选的已经变了是空） */
const pvNow = computed(() => (pv.value && pv.value.key === pvKey.value ? pv.value.data : null))
/** 上一次的还留着、这一次的还没回来：那一行先变淡 */
const pvStale = computed(() => !!pv.value && pv.value.key !== pvKey.value)
// 退后应收 ¥270　原 ¥280 · 满减封顶。"出品后退"写在按钮上，这里不重复
const pvText = computed(() => {
  const x = pv.value
  if (!x) return ''
  const d = x.data
  if (!d.ok) return d.message || ''
  if (d.payableAfter == null || d.payableBefore == null) return ''
  const head = `${x.type === 'gift' ? '送后应收' : '退后应收'} ${money(d.payableAfter)}　原 ${money(d.payableBefore)}`
  return [head, ...(d.notes || []).filter((t) => !t.startsWith('出品后退'))].join(' · ')
})
/** 那一行写的是做不了的原因（红） */
const pvBad = computed(() => !!pv.value && !pv.value.data.ok)
/** 后端说这一次做不了：按钮变灰 */
const pvBlocked = computed(() => !!pvNow.value && !pvNow.value.ok)
/** 这次退单算出品后退：后端预演回来了以它为准，还没回来先照这一轮出没出品算 */
const afterMade = computed(() => {
  if (type.value !== 'void') return false
  const d = pvNow.value
  return d && d.ok ? !!d.afterMade : madeShown.value && !notMade.value
})
// 按钮上的字：退掉 2 份 · 含赠 1 · 出品后退；送出 1 份
const goText = computed(() => {
  if (type.value === 'gift') return `送出 ${qty.value} 份`
  const parts = [`退掉 ${qty.value} 份`]
  if (giftIn.value > 0) parts.push(giftIn.value >= qty.value ? '赠送' : `含赠 ${giftIn.value}`)
  if (afterMade.value) parts.push('出品后退')
  return parts.join(' · ')
})

const ready = computed(() => max.value > 0 && allowed.value && !!reason.value && !props.busy && !overQuota.value && !pvBlocked.value)
const go = () => {
  if (!ready.value || !props.item) return
  emit('submit', type.value, qty.value, reason.value, type.value === 'void' ? usePart.value : 'charged', notMade.value)
}
</script>

<template>
  <view class="mask" :class="{ 'is-open': show }" style="z-index: 30" @click="emit('close')"></view>
  <view class="sheet card" :class="{ 'is-open': show, 'is-center': wide }" style="z-index: 31">
    <view v-if="!wide" class="sheet-bar"></view>
    <template v-if="item">
      <view class="ia-head">
        <text class="ia-name serif">{{ title }}</text>
      </view>
      <text class="ia-sub">{{ sub }}</text>

      <template v-if="live > 0">
        <view class="ia-types">
          <view class="chip tap" :class="{ 'is-on': type === 'void', 'is-off': !canVoid }" @click="pick('void')">退单</view>
          <view v-if="!isSet" class="chip tap" :class="{ 'is-on': type === 'gift', 'is-off': !giftOk }" @click="pick('gift')">赠送</view>
        </view>

        <!-- 套餐还在单上的每一份都收了券：先去结账页退券 -->
        <text v-if="isSet && maxVoid === 0" class="ia-locked">已收券，先退券</text>
        <template v-else>
          <!-- 有送有收钱：退哪种（选着"赠送"的，送的没了也留着，好点回正价） -->
          <view v-if="partShown" class="seg ia-seg">
            <view class="seg-item tap" :class="{ 'is-on': part === 'charged' }" @click="pickPart('charged')">正价 {{ charged }}</view>
            <view class="seg-item tap" :class="{ 'is-on': part === 'gift' }" @click="pickPart('gift')">赠送 {{ gifts }}</view>
          </view>
          <!-- 退已出品的那一轮：默认算出品后退，改成未出品要留名（后端记） -->
          <view v-if="madeChoice" class="seg ia-seg">
            <view class="seg-item tap" :class="{ 'is-on': !notMadePick }" @click="notMadePick = false">已出品</view>
            <view class="seg-item tap" :class="{ 'is-on': notMadePick }" @click="notMadePick = true">未出品</view>
          </view>
          <view class="ia-row">
            <text class="lab">数量</text>
            <view class="stepper" style="margin-left: auto">
              <view class="st-btn tap" @click="step(-1)"><image class="st-icon" src="/static/icons/minus.svg" /></view>
              <text class="st-num serif">{{ qty }}</text>
              <view class="st-btn st-plus tap" @click="step(1)"><image class="st-icon" src="/static/icons/plus-dark.svg" /></view>
            </view>
          </view>
          <view v-if="showQuota" class="ia-quota">
            <text :class="{ 'ia-quota-over': overQuota }">本班可赠 {{ money(giftLeft || 0) }}</text>
            <text v-if="giftNote" class="ia-quota-note">{{ ' · ' + giftNote }}</text>
          </view>

          <text class="lab ia-lab">原因</text>
          <view class="ia-reasons">
            <view v-for="r in REASONS[type]" :key="r" class="chip tap" :class="{ 'is-on': reason === r }" @click="reason = r">{{ r }}</view>
          </view>

          <text v-if="error" class="ia-err">{{ error }}</text>
          <!-- 退后应收：后端预演出来的；做不了写原因（红） -->
          <text v-if="pvText" class="ia-pv" :class="{ 'is-stale': pvStale, 'is-bad': pvBad }">{{ pvText }}</text>
          <view class="btn btn-silver tap ia-go" :class="{ 'btn-off': !ready }" @click="go">{{ goText }}</view>
        </template>
      </template>
      <text v-else class="ia-none">{{ isSet ? '已全部退掉' : '这样酒已经全部退掉了' }}</text>
    </template>
  </view>
</template>

<style>
.ia-head {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}
.ia-name {
  min-width: 0;
  font-size: 26px;
  line-height: 34px;
  font-weight: 600;
  color: #fff;
}
.ia-sub {
  margin-top: 4px;
  font-size: 13px;
  color: var(--mute);
}
.ia-types {
  margin-top: 18px;
  display: flex;
  gap: 10px;
}
.ia-types .chip {
  height: 40px;
  padding: 0 22px;
  border-radius: 20px;
}
.ia-types .chip.is-off {
  opacity: 0.35;
}
/* 正价 · 赠送、已出品 · 未出品 */
.ia-seg {
  margin-top: 14px;
}
.ia-row {
  margin-top: 20px;
  display: flex;
  align-items: center;
}
.ia-lab {
  display: block;
  margin-top: 20px;
}
/* 本班可赠 ¥32：超了变红；后面那截"11月29日 未交班"一直是红的 */
.ia-quota {
  margin-top: 10px;
  font-size: 13px;
  line-height: 18px;
  color: var(--mute);
}
.ia-quota-over,
.ia-quota-note {
  color: var(--red);
}
.ia-reasons {
  margin-top: 10px;
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
}
.ia-err {
  margin-top: 14px;
  font-size: 13px;
  color: var(--red);
}
/* 按钮上面一行：退后应收 ¥270　原 ¥280。还没取回来的这一会儿先变淡；做不了的原因是红的 */
.ia-pv {
  display: block;
  margin-top: 16px;
  font-size: 13px;
  line-height: 18px;
  color: var(--txt2);
  transition: opacity 0.15s ease;
}
.ia-pv.is-stale {
  opacity: 0.4;
}
.ia-pv.is-bad {
  color: var(--red);
}
.ia-go {
  margin-top: 22px;
}
.ia-pv + .ia-go {
  margin-top: 12px;
}
.ia-none {
  padding: 40px 0 24px;
  text-align: center;
  font-size: 14px;
  color: var(--mute);
}
/* 团购套餐收齐了券：数量那一行换成这一句 */
.ia-locked {
  display: block;
  margin-top: 20px;
  padding: 10px 0 24px;
  font-size: 15px;
  line-height: 22px;
  color: var(--txt2);
}
</style>
