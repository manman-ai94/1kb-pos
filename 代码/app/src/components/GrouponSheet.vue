<!--
  团购券面板（结账页点"团购券"打开）：记团购券，一张券记一笔。手机上从底部滑出，平板上在屏幕中间。
  按钮和标题叫"团购券"不叫"团购核销"（用户 12-01 定）：这里只是记下这张券，不会去美团、抖音核销，叫"核销"新店员会以为验过了。
  以后真接上自动核销再叫回"团购核销"。
  从上往下：标题；美团 | 抖音；选项（这个平台单上还没收满券的套餐、启用着的代金券、最后一行"手填"，单选，默认第一项，
    只剩"手填"一项时这一排不显示）；手填才有的金额框；这次的收入（大数，代金券下面一行"抵 ¥100 · 团购优惠 ¥42"）；
    左下角"券码"，点开才出现输入框和"扫码"；报错；按钮。平常一打开能点的只有平台、选项、主按钮三样。
  平台默认：单上有还没收券的套餐，就是第一份的平台；没有就是这台设备上次选的（记在本机，取不到是美团）。
  张数默认 1：选中的那一项右边写"1 张"，再点一下这一项才出现加减号（套餐最多到待收的张数，代金券最多到放得下几张，
    手填最多 20 张）。只剩"手填"时，"1 张"跟在金额框后面。
  代金券放得下几张按售价算：单点还差，加上单上已有代金券多抵的那部分（团购优惠）。单点还差不够新记的售价时，
    先记的那张往回缩（最少到售价）给它让地方，所以一张一张记跟一次记几张结果一样。单点收齐了就不收了。
  券码选填：扫一张或手输点"加上"，下面多一个小胶囊（带 ×），最多跟张数一样多；去掉空白再比，同一次里不能填重。
    扫码只有 App、小程序有（utils/scan.ts）；网页版接扫码枪的，光标放在券码框里扫一下就行。
  主按钮"确认 ¥58"；这一下正好收齐、单子还占着桌时，左边多一个"结清并清台"（一下就做；2026-12-09 取消"待出品"以前，
    还有没出品的要点两下）。出错写在按钮上面，面板不关。
  面板只管选和填；记账、操作编号由结账页管。钱以后端算的为准，这里的"抵多少"只是先给人看：这一下让还差少多少，
  也就是单点还差和这几张的券面取小的（单点还差大于 0 时，单上已有的代金券都已经抵到券面；新记的放不下时先记的往回缩）。
  交出去的东西只认店员自己点的（收尾时改，照退单面板、取酒的写法）：结果不明（回包丢了、记上了但后面取账失败）时，
    结账页会刷新账，"待收几张""放得下几张"跟着变少，原来那一项收满了会从选项里消失。以前选中的会落到第一项、张数被新的上限收小，
    再点一次交出去的就变了，结账页换了新编号，后端当成新的一次照记（多记券、甚至把没收齐的单结清）。现在：
    - 点确认时给选中的那一项存一份快照，它不在选项里了就照快照显示（套餐写"已收满"）、照快照交出，不落到第一项；
    - 张数不跟着刷新回来的上限自动收小，店员点加减号才收；真超了由后端报"最多还能收 N 张"；
    - 结账页记着上一次没做成的那一份（draft），关了面板再开原样恢复（平台、哪一项、几张、手填金额、券码），不回到第一项、1 张。
    原样再点就是原样重发（同一个编号），后端认出做过了原样返回。
-->
<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { GROUPON_MANUAL, GROUPON_SET, GROUPON_VOUCHER } from '@/api/bar'
import type { Groupon, PayGrouponBody, PayInfo } from '@/api/bar'
import { yuan } from '@/utils/format'
import { cleanCode, codeTail, voucherText } from '@/utils/groupon'
import type { GrouponDraft, GrouponOpt } from '@/utils/groupon'
import { canScan, scanCode } from '@/utils/scan'

const props = defineProps<{
  show: boolean
  wide: boolean
  info: PayInfo | null
  /** 本店的团购项目（结账页取好的）。这里只用启用着的代金券；单上的套餐看 info.sets */
  groupons: Groupon[]
  busy: boolean
  /** 结账页记的时候后端回的错 */
  error: string
  /** 单子还占着桌：正好收齐时才出"结清并清台" */
  onTable: boolean
  /** 上一次没做成的那一份（结账页记着的）：打开时原样恢复。没有是空 */
  draft?: GrouponDraft | null
}>()
const emit = defineEmits<{
  (e: 'close'): void
  (e: 'submit', body: Omit<PayGrouponBody, 'orderId' | 'clearTable' | 'requestId'>, clearTable: boolean, draft: GrouponDraft): void
}>()

/** 一次最多记几张（跟后端一样） */
const COUPON_MAX = 20
/** 上次选的平台，记在这台设备上 */
const PLATFORM_KEY = 'barpos-groupon-platform'
const readPlatform = () => {
  try {
    return uni.getStorageSync(PLATFORM_KEY) === 2 ? 2 : 1
  } catch {
    return 1
  }
}
const savePlatform = (p: number) => {
  try {
    uni.setStorageSync(PLATFORM_KEY, p)
  } catch {
    // 记不住就算了，下次还是美团
  }
}

/** 选项里的一项：单上的一行套餐、一个代金券、手填 */
type Opt = GrouponOpt

const platform = ref(1)
const selKey = ref('') // 选中的那一项；空的就是第一项
// 选中的那一项的快照（店员点了它、或者点确认时记下）：刷新回来以后它不在选项里了（收满了、停用了），照快照显示、照快照交出
const snap = ref<Opt | null>(null)
const count = ref(1)
const stepOpen = ref(false) // 选中的那一项再点一下，才出现加减号
const amountText = ref('') // 手填：一共多少，元
const codeOpen = ref(false)
const codeText = ref('')
const codes = ref<string[]>([])
const localError = ref('') // 面板上自己查出来的错（券码填重了这类）
const errorSeen = ref(false) // 后端回的错，改了东西以后先不显示

/** 单点还差：手填最多收这么多；是 0 的话代金券也不收了 */
const normalDue = computed(() => props.info?.normalDue ?? 0)
/** 代金券还放得下多少（按售价算）：单点还差 + 单上已有代金券多抵的那部分（团购优惠）。单点收齐了是 0 */
const voucherRoom = computed(() => (normalDue.value > 0 ? normalDue.value + (props.info?.grouponOff || 0) : 0))

const options = computed<Opt[]>(() => {
  const p = platform.value
  const list: Opt[] = []
  // 这个平台单上还没收满券的套餐。同一个套餐在两轮里点过的，后面写"第 2 轮"
  const sets = (props.info?.sets || []).filter((s) => s.platform === p && s.liveQty - s.couponCount > 0)
  const times = new Map<number, number>()
  sets.forEach((s) => times.set(s.grouponId, (times.get(s.grouponId) || 0) + 1))
  for (const s of sets) {
    const left = s.liveQty - s.couponCount
    const round = (times.get(s.grouponId) || 0) > 1 && s.batchNo ? ` · 第 ${s.batchNo} 轮` : ''
    list.push({
      key: 's' + s.itemId,
      type: GROUPON_SET,
      name: s.name,
      meta: `¥${yuan(s.unitPrice)} · 待收 ${left} 张${round}`,
      max: Math.min(left, COUPON_MAX),
      price: s.unitPrice,
      face: 0,
      itemId: s.itemId
    })
  }
  // 这个平台启用着的代金券。最多到放得下几张（一张都放不下的，点确认时后端会说改记手填）
  for (const g of props.groupons) {
    if (!g.enabled || g.type !== GROUPON_VOUCHER || g.platform !== p) continue
    const text = voucherText(g)
    const fit = g.price > 0 ? Math.floor(voucherRoom.value / g.price) : 0
    list.push({
      key: 'v' + g.id,
      type: GROUPON_VOUCHER,
      name: g.name,
      meta: g.name === text ? '' : text,
      max: Math.max(1, Math.min(COUPON_MAX, fit)),
      price: g.price,
      face: Math.max(g.price, g.face || 0),
      grouponId: g.id
    })
  }
  list.push({ key: 'm', type: GROUPON_MANUAL, name: '手填', meta: '', max: COUPON_MAX, price: 0, face: 0 })
  return list
})
/**
 * 选中的那一项刷新后不在选项里了（套餐收满了、代金券停用了）：照快照来，套餐的小字写"已收满"。
 * 不落到第一项：结果不明时（其实已经记上了）落到别的一项，再点就成了另记一张
 */
const lost = computed<Opt | null>(() => {
  const s = snap.value
  if (!s || s.key !== selKey.value || options.value.some((o) => o.key === s.key)) return null
  if (s.type !== GROUPON_SET) return s
  // "¥99 · 待收 1 张 · 第 1 轮"换成"¥99 · 已收满 · 第 1 轮"（同一个套餐点了几轮时，看得出是哪一轮）。
  // 快照本身已经写着"已收满"（照它又点了一次还是没做成、或者关了再开恢复的那一份）就照原样，不把"第 1 轮"丢掉
  const meta = /待收 \d+ 张/.test(s.meta)
    ? s.meta.replace(/待收 \d+ 张/, '已收满')
    : s.meta.includes('已收满')
      ? s.meta
      : `¥${yuan(s.price)} · 已收满`
  return { ...s, meta }
})
/** 面板上列出来的选项：刷新后不在了的那一项（照快照）排在最前面 */
const shown = computed<Opt[]>(() => (lost.value ? [lost.value, ...options.value] : options.value))
/** 只剩"手填"一项时，选项这一排不显示 */
const showOpts = computed(() => shown.value.length > 1)
const sel = computed(() => lost.value || options.value.find((o) => o.key === selKey.value) || options.value[0])
const isManual = computed(() => sel.value.type === GROUPON_MANUAL)
/**
 * 这次记几张：店员点的。不跟着刷新回来的上限自动收小（收小了交出去的就变了，结账页会换新编号、多记一次）；
 * 点加减号时才按上限收，真超了由后端报"最多还能收 N 张"
 */
const n = computed(() => Math.max(1, count.value))

const toFen = (text: string) => {
  const t = text.trim()
  return /^\d{1,7}(\.\d{1,2})?$/.test(t) ? Math.round(parseFloat(t) * 100) : NaN
}
const manualFen = computed(() => toFen(amountText.value))
/** 这次的收入：套餐按团购价、代金券按售价、手填按填的数 */
const income = computed(() => {
  if (!isManual.value) return sel.value.price * n.value
  return Number.isNaN(manualFen.value) ? 0 : manualFen.value
})
/**
 * 代金券这一下抵多少（先给人看）：让还差少多少，单点还差和这几张的券面取小的。
 * 单点还差比售价少也照样能记：先记的那张往回缩，还差正好减到 0（单点 130 已经抵了 100，再记一张：抵 ¥30）。
 * 放不下的不算（点确认时后端会说）
 */
const offset = computed(() => {
  const o = sel.value
  if (o.type !== GROUPON_VOUCHER) return 0
  if (normalDue.value <= 0 || voucherRoom.value < o.price * n.value) return 0
  return Math.min(o.face * n.value, normalDue.value)
})
// 抵 ¥100 · 团购优惠 ¥42（抵不满时写实际抵的；没比售价多抵的不写团购优惠）
const offsetText = computed(() => {
  const off = offset.value
  if (!off) return ''
  const extra = off - sel.value.price * n.value
  return `抵 ¥${yuan(off)}${extra > 0 ? ` · 团购优惠 ¥${yuan(extra)}` : ''}`
})
/** 这一下记完正好收齐（还差减到 0、单点没多收），单子还占着桌：多一个"结清并清台" */
const exact = computed(() => {
  const i = props.info
  if (!i || !props.onTable || normalDue.value < 0) return false
  const o = sel.value
  const cut = o.type === GROUPON_SET ? o.price * n.value : o.type === GROUPON_VOUCHER ? offset.value : income.value
  return cut > 0 && cut === i.remaining
})
const ready = computed(() => !props.busy && (!isManual.value || manualFen.value > 0))
const mainText = computed(() => (isManual.value && !(manualFen.value > 0) ? '确认' : `确认 ¥${yuan(income.value)}`))
const shownError = computed(() => localError.value || (errorSeen.value ? '' : props.error))
const codeFull = computed(() => codes.value.length >= n.value)

// 改了东西：自己查出来的错清掉，后端上一次回的错先不显示
const touch = () => {
  localError.value = ''
  errorSeen.value = true
}
watch(
  () => props.error,
  () => (errorSeen.value = false)
)

// 每次打开回到初始状态：平台照单上第一份还没收券的套餐，没有就照这台设备上次选的；第一项、1 张、券码收起来。
// 上一次没做成（结账页记着 draft）：原样恢复上一次交出去的平台、那一项（快照）、张数、手填金额、券码
watch(
  () => props.show,
  (on) => {
    if (!on) return
    const d = props.draft
    if (d) {
      platform.value = d.platform
      selKey.value = d.opt.key
      snap.value = { ...d.opt }
      count.value = Math.max(1, d.count)
      stepOpen.value = false
      amountText.value = d.amountText
      codes.value = [...d.codes]
      codeOpen.value = d.codes.length > 0
      codeText.value = ''
      localError.value = ''
      errorSeen.value = false
      return
    }
    const first = (props.info?.sets || []).find((s) => s.liveQty > s.couponCount)
    platform.value = first ? first.platform : readPlatform()
    selKey.value = ''
    snap.value = null
    count.value = 1
    stepOpen.value = false
    amountText.value = ''
    codeOpen.value = false
    codeText.value = ''
    codes.value = []
    localError.value = ''
    errorSeen.value = false
  }
)

// 换了平台、换了一项：张数回到 1（已经填了几个券码的，按券码的个数，不超过这一项的上限），加减号收起来
const resetCount = () => {
  count.value = Math.max(1, Math.min(sel.value.max, codes.value.length))
  if (codes.value.length > count.value) codes.value = codes.value.slice(0, count.value)
  stepOpen.value = false
}
const pickPlatform = (p: number) => {
  if (p === platform.value) return
  touch()
  platform.value = p
  selKey.value = ''
  resetCount()
  savePlatform(p)
}
const tapOpt = (o: Opt) => {
  touch()
  if (o.key !== sel.value.key) {
    selKey.value = o.key
    snap.value = { ...o }
    resetCount()
    return
  }
  // 再点一下选中的这一项：出加减号（只能记 1 张的不出）
  if (o.max > 1) stepOpen.value = true
}
const step = (d: number) => {
  touch()
  // 加号到了上限不动：刷新后上限变小、张数比上限还多时，点加号不会反过来把张数收小（减号照常收到上限以内）
  if (d > 0 && n.value >= sel.value.max) return
  count.value = Math.min(sel.value.max, Math.max(1, n.value + d))
  // 券码最多跟张数一样多：张数减了，后填的几个去掉
  if (codes.value.length > count.value) codes.value = codes.value.slice(0, count.value)
}

// ---------- 券码 ----------
// 加一个券码：去掉空白，4 到 100 位，同一次里不能重复，最多跟张数一样多。加上了回 true
const addCode = (raw: string) => {
  const c = cleanCode(raw)
  if (!c) return true
  const len = Array.from(c).length
  if (len < 4 || len > 100) {
    localError.value = '券码要 4 到 100 位'
    return false
  }
  if (codes.value.includes(c)) {
    localError.value = `同一张券码填了两次：${codeTail(c)}`
    return false
  }
  if (codeFull.value) {
    localError.value = `券码最多填 ${n.value} 个`
    return false
  }
  codes.value = [...codes.value, c]
  localError.value = ''
  return true
}
const addTyped = () => {
  touch()
  if (addCode(codeText.value)) codeText.value = ''
}
const scan = async () => {
  if (codeFull.value) return
  touch()
  try {
    const text = await scanCode()
    if (text) addCode(text)
  } catch {
    localError.value = '扫码没成功'
  }
}
const removeCode = (c: string) => {
  touch()
  codes.value = codes.value.filter((x) => x !== c)
}

// ---------- 确认 ----------
const go = (clearTable: boolean) => {
  if (props.busy) return
  // 券码框里还有没点"加上"的，先加上
  if (codeOpen.value && codeText.value.trim()) {
    if (!addCode(codeText.value)) return
    codeText.value = ''
  }
  const o = sel.value
  if (o.type === GROUPON_MANUAL && !(manualFen.value > 0)) {
    localError.value = '金额没填对'
    return
  }
  localError.value = ''
  errorSeen.value = false
  savePlatform(platform.value)
  // 交出去的是哪一项记下来（快照）：刷新回来它不在选项里了，照样是它，不落到第一项
  selKey.value = o.key
  snap.value = { ...o }
  const body: Omit<PayGrouponBody, 'orderId' | 'clearTable' | 'requestId'> = { type: o.type, count: n.value, codes: [...codes.value] }
  if (o.type === GROUPON_SET) body.itemId = o.itemId
  else if (o.type === GROUPON_VOUCHER) body.grouponId = o.grouponId
  else {
    body.platform = platform.value
    body.amount = manualFen.value
  }
  const draft: GrouponDraft = { platform: platform.value, opt: { ...o }, count: n.value, amountText: amountText.value, codes: [...codes.value] }
  emit('submit', body, clearTable, draft)
}
</script>

<template>
  <view class="mask" :class="{ 'is-open': show }" style="z-index: 30" @click="emit('close')"></view>
  <view class="sheet card gs" :class="{ 'is-open': show, 'is-center': wide }" style="z-index: 31">
    <view v-if="!wide" class="sheet-bar"></view>
    <text class="cf-title">团购券</text>

    <view class="seg gs-seg">
      <view class="seg-item tap" :class="{ 'is-on': platform === 1 }" @click="pickPlatform(1)">美团</view>
      <view class="seg-item tap" :class="{ 'is-on': platform === 2 }" @click="pickPlatform(2)">抖音</view>
    </view>

    <!-- 选项：单上还没收满券的套餐、代金券、手填。选中的那一项右边写几张，再点一下出加减号 -->
    <scroll-view v-if="showOpts" scroll-y class="gs-opts">
      <view v-for="o in shown" :key="o.key" class="gs-opt tap" :class="{ 'is-on': o.key === sel.key }" @click="tapOpt(o)">
        <view class="gs-radio"></view>
        <view class="gs-opt-info">
          <text class="gs-opt-name serif">{{ o.name }}</text>
          <text v-if="o.meta" class="gs-opt-meta">{{ o.meta }}</text>
        </view>
        <template v-if="o.key === sel.key">
          <view v-if="stepOpen" class="stepper stepper-sm">
            <view class="st-btn tap" :class="{ 'btn-off': n <= 1 }" @click.stop="step(-1)"><image class="st-icon" src="/static/icons/minus.svg" /></view>
            <text class="st-num serif">{{ n }}</text>
            <view class="st-btn st-plus tap" :class="{ 'btn-off': n >= o.max }" @click.stop="step(1)"><image class="st-icon" src="/static/icons/plus-dark.svg" /></view>
          </view>
          <text v-else class="gs-count">{{ n }} 张</text>
        </template>
      </view>
    </scroll-view>

    <!-- 手填：一共多少（不预填）；只剩手填一项时，张数跟在后面 -->
    <view v-if="isManual" class="gs-manual">
      <view class="fm-money gs-money">
        <text class="fm-money-sign serif">¥</text>
        <input v-model="amountText" class="fm-money-input serif" type="digit" placeholder="0" placeholder-style="color: #525668" maxlength="10" @input="touch" />
      </view>
      <template v-if="!showOpts">
        <view v-if="stepOpen" class="stepper stepper-sm">
          <view class="st-btn tap" :class="{ 'btn-off': n <= 1 }" @click="step(-1)"><image class="st-icon" src="/static/icons/minus.svg" /></view>
          <text class="st-num serif">{{ n }}</text>
          <view class="st-btn st-plus tap" :class="{ 'btn-off': n >= sel.max }" @click="step(1)"><image class="st-icon" src="/static/icons/plus-dark.svg" /></view>
        </view>
        <text v-else class="gs-count gs-count-tap tap" @click="stepOpen = true">{{ n }} 张</text>
      </template>
    </view>
    <!-- 这次的收入 -->
    <template v-else>
      <view class="cf-big gs-big"><text class="cf-big-yen">¥</text><text class="silver-text cf-big-num">{{ yuan(income) }}</text></view>
      <text v-if="offsetText" class="cf-sub">{{ offsetText }}</text>
    </template>

    <!-- 券码：点开才出现 -->
    <view class="gs-codes">
      <text v-if="!codeOpen" class="gs-link tap" @click="codeOpen = true">券码</text>
      <template v-else>
        <view v-if="!codeFull" class="gs-code-row">
          <input v-model="codeText" class="gs-code-input" placeholder="券码" placeholder-style="color: #8e93a4" maxlength="120" :focus="codeOpen" @input="touch" @confirm="addTyped" />
          <text class="gs-mini tap" @click="addTyped">加上</text>
          <text v-if="canScan" class="gs-mini tap" @click="scan">扫码</text>
        </view>
        <view v-if="codes.length" class="gs-chips">
          <view v-for="c in codes" :key="c" class="gs-chip">
            <text>{{ codeTail(c) }}</text>
            <text class="gs-chip-x tap" @click="removeCode(c)">×</text>
          </view>
        </view>
      </template>
    </view>

    <text v-if="shownError" class="cf-err">{{ shownError }}</text>
    <view class="cf-actions">
      <view v-if="exact" class="btn btn-ghost tap" :class="{ 'btn-off': !ready }" @click="ready && go(true)">结清并清台</view>
      <view class="btn btn-silver tap" :class="{ 'btn-off': !ready }" @click="ready && go(false)">{{ mainText }}</view>
    </view>
  </view>
</template>

<style>
.gs {
  height: auto;
}
.gs-seg {
  margin-top: 18px;
  flex: none;
}
/* 选项多的时候自己滚，按钮不动；小手机上面板放不下时先缩这一段（至少留一行） */
.gs-opts {
  margin-top: 10px;
  max-height: 34vh;
  min-height: 56px;
  flex: 0 1 auto;
}
.gs-opt {
  min-height: 56px;
  padding: 6px 0;
  display: flex;
  align-items: center;
  gap: 12px;
}
.gs-opt + .gs-opt {
  border-top: 0.5px solid var(--hair);
}
.gs-radio {
  width: 20px;
  height: 20px;
  flex: none;
  border-radius: 10px;
  border: 1.5px solid rgba(255, 255, 255, 0.3);
  display: flex;
  align-items: center;
  justify-content: center;
}
.gs-opt.is-on .gs-radio {
  border-color: #f3f4f8;
}
.gs-opt.is-on .gs-radio::after {
  content: '';
  width: 10px;
  height: 10px;
  border-radius: 5px;
  background: #f3f4f8;
}
.gs-opt-info {
  flex: 1;
  min-width: 0;
}
.gs-opt-name {
  display: block;
  font-size: 16px;
  line-height: 22px;
  font-weight: 600;
  color: var(--txt2);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.gs-opt.is-on .gs-opt-name {
  color: #fff;
}
.gs-opt-meta {
  display: block;
  margin-top: 2px;
  font-size: 12px;
  line-height: 16px;
  color: var(--mute);
}
.gs-count {
  flex: none;
  font-size: 14px;
  color: var(--txt2);
}
/* 只剩手填时跟在金额框后面的"1 张"：做成能点的小胶囊 */
.gs-count-tap {
  height: 36px;
  padding: 0 14px;
  border-radius: 18px;
  border: 0.5px solid rgba(255, 255, 255, 0.2);
  display: flex;
  align-items: center;
}
.gs-manual {
  margin-top: 14px;
  display: flex;
  align-items: center;
  gap: 12px;
  flex: none;
}
.gs-money {
  flex: 1;
  min-width: 0;
  margin-top: 0;
}
.gs-big {
  margin-top: 18px;
}
/* 券码：左下角一个小链接，点开是输入框、加上、扫码，下面一排小胶囊 */
.gs-codes {
  margin-top: 14px;
  flex: none;
}
.gs-link {
  display: inline-block;
  height: 32px;
  line-height: 32px;
  font-size: 14px;
  color: var(--txt2);
  text-decoration: underline;
  text-underline-offset: 4px;
}
.gs-code-row {
  display: flex;
  align-items: center;
  gap: 8px;
}
.gs-code-input {
  flex: 1;
  min-width: 0;
  height: 40px;
  padding: 0 12px;
  border-radius: 12px;
  border: 0.5px solid rgba(255, 255, 255, 0.2);
  background: rgba(255, 255, 255, 0.05);
  font-size: 15px;
  color: var(--txt);
}
.gs-mini {
  flex: none;
  height: 36px;
  padding: 0 14px;
  border-radius: 18px;
  border: 0.5px solid rgba(255, 255, 255, 0.22);
  display: flex;
  align-items: center;
  font-size: 14px;
  color: var(--txt2);
}
.gs-chips {
  margin-top: 10px;
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.gs-chip {
  height: 30px;
  padding: 0 4px 0 12px;
  border-radius: 15px;
  border: 0.5px solid rgba(255, 255, 255, 0.16);
  background: rgba(255, 255, 255, 0.06);
  display: inline-flex;
  align-items: center;
  gap: 2px;
  font-size: 13px;
  color: var(--txt);
}
.gs-chip-x {
  width: 26px;
  height: 26px;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 16px;
  color: var(--mute);
}
</style>
