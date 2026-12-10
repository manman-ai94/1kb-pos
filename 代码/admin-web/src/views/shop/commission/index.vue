<!--
  提成页（增值模块"业绩和提成"，这家店开通了才有）。店主和岗位开了"看账和提成"的人能进；平台进店也能进，只能看。两块：
  规则：全店统一比例，加上指定酒款每卖一份提多少。只有店主能改；保存之后结的单才按新规则算。
    每款酒的"本月售出"要能看营业数，后端对别人回空，这里写"—"。"本月售出"含店主卖的，"本月提成"不含店主（店主不计提成，整改 D）。
    团购套餐（整改 C）：店里有套餐（或者规则里已经设了）时，指定酒款下面多一块"团购套餐"，每个套餐每份提多少，可以填 0。
    设了的按份给，没设的套餐按它分到的业绩乘统一比例；套餐里的杯不另算指定酒款。
    保存时把规则里已有的套餐原样带回去：店里的套餐没取到（取套餐只是给"添加套餐"用的）也不会把已有的设置冲掉。
    酒单上删掉的酒、后台删掉的套餐（整改 D）：那一行标"已删除 · 保存时去掉"，输入框灰着；有这样的行时保存按钮就能点。
    删掉的酒照样发给后端，后端去掉它（只去掉上一版里就有的）、回名字（dropped）；删掉的套餐不发（后端也会去掉），名字页面自己记着。
    保存后按钮旁边写"已保存 · 已去掉：麦卡伦 12 年"。
    第一次设规则（整改 D）：这家店从没存过规则、本月已经有结清的单时（后端回 canBackdate，只对店主），比例下面多一个勾选
    "本月已结的单也算（从 11 月 1 日起）"。选了，这一版从本月营业日 1 号起最早开的那一班算起；存过以后顶上那行字多写"从 11 月 1 日起"（backdated）。
    计算口径那一排（整改 D）：客人自助不计个人业绩、退款按杯扣回、店主不计提成。
    添加酒款：整个酒单一页一页取完（整改 D，原来只取前 200 款）。
  提成表：一个月里每个人的业绩和提成，退款扣回的明细，能导出成表格。系统只算数，不发钱。
  月份按营业日算。列那个月有数的人，加上现在在职、那个月月底以前建的账号（整改 D）：没卖的那一行全是 0，字淡一点。
  店主那一行业绩、单数照算，提成几栏写"不计提成"；客人自助那一行写"不计个人业绩"，头像写"客"（整改 D）。
  这个月有反结账冲回时多一列"反结账冲回"（提成，下面一行小字是业绩），没有就不显示；
  反结账冲回的行也列进"退款扣回"明细，原因写"反结账"。
  规则里有团购套餐（或者这个月有人拿了套餐提成）时多一列"套餐"（套餐提成，下面一行小字是份数），没有就不显示。
  业绩、提成、单数可能是负的（这个月退的是以前月份结的单）：负号放在 ¥ 前面，写成 −¥300。
  页面自己的类名都带 cm- 前缀，免得跟底座的全局样式撞。
-->
<script setup lang="ts">
import { computed, inject, onBeforeUnmount, onMounted, ref, type Ref } from 'vue'
import * as BarApi from '@/api/bar'
import download from '@/utils/download'
import { allows, canEdit } from '../guard'
import ShopSheet from '../components/ShopSheet.vue'

defineOptions({ name: 'ShopCommission' })

const me = inject<Ref<BarApi.Me>>('shopMe')!
const tab = ref<'rule' | 'sheet'>('rule')
const ready = ref(false)
const on = computed(() => !!me.value.modules?.includes('perf'))
/** 能进这一页：开通了业绩和提成，店主或开了"看账和提成"的人；平台进店也能进，只能看 */
const allowed = computed(() => allows(me.value, 'books'))
/** 能改规则：店主，而且不是平台进店 */
const editable = computed(() => canEdit(me.value, 'owner'))

/** 分换成元：整数不带小数点，有零头的保留两位，千位加逗号。不带正负号，负号用 minus() 另外放在 ¥ 前面 */
const yuan = (fen: number) => {
  const v = Math.abs(fen)
  const s = v % 100 === 0 ? String(v / 100) : (v / 100).toFixed(2)
  const [a, b] = s.split('.')
  return a.replace(/\B(?=(\d{3})+(?!\d))/g, ',') + (b ? '.' + b : '')
}
/** ¥ 画成小一号的地方，负号放在 ¥ 前面：−¥300 */
const minus = (fen: number) => (fen < 0 ? '−' : '')
/** 带 ¥ 的一段字：¥80、−¥13.60 */
const money = (fen: number) => minus(fen) + '¥' + yuan(fen)

// ---------- 规则 ----------
interface Row {
  productId: number
  name: string
  price: number | null
  /** 酒单上已经删掉了：保存时去掉 */
  removed: boolean
  /** 输入框里的字，单位是元 */
  text: string
  monthQuantity: number | null
  monthCommission: number | null
}
/** 团购套餐的一行（整改 C） */
interface SetRow {
  grouponId: number
  name: string
  /** 1 美团 2 抖音 */
  platform: number
  /** 现在的团购价，套餐删掉了是 null */
  price: number | null
  removed: boolean
  /** 输入框里的字，单位是元 */
  text: string
  monthQuantity: number | null
  monthCommission: number | null
}
const RULE_COLS = 'grid-template-columns: 2.2fr 1fr 1.1fr 0.9fr 1fr 0.6fr'
/** 计算口径（整改 D：扫码点单改叫客人自助；退款按杯扣回；店主不计提成） */
const BASIS = ['结账实收计入', '折扣按折后金额', '赠送、免单不计', '退款按杯扣回', '客人自助不计个人业绩', '店主不计提成', '改规则只影响之后结的单']
const rateBp = ref(0)
const rows = ref<Row[]>([])
const setRows = ref<SetRow[]>([])
const loaded = ref('')
const saving = ref(false)
const error = ref('')
const setError = ref('')
/** 保存后按钮旁边那一行字（过几秒自己消失）：已保存；有自动去掉的写"已保存 · 已去掉：麦卡伦 12 年" */
const savedTip = ref('')
let tipTimer: ReturnType<typeof setTimeout> | undefined
onBeforeUnmount(() => clearTimeout(tipTimer))
const showTip = (text: string, ms: number) => {
  savedTip.value = text
  clearTimeout(tipTimer)
  tipTimer = setTimeout(() => (savedTip.value = ''), ms)
}
/** 能选"本月已结的单也算"：这家店从没存过规则、本月已经有结清的单（后端只对店主回真） */
const canBackdate = ref(false)
/** 现在这一版是第一次设规则时选了"本月已结的单也算"的 */
const backdated = ref(false)
/** 现在这一版从什么时候起生效，毫秒 */
const effectiveFrom = ref<number | null>(null)
/** 现在这一版从哪个营业日起，形如 2026-11-01（后端算好的） */
const effectiveDate = ref<string | null>(null)
/** 勾了"本月已结的单也算"。只是这一次保存的选项，不算改了规则 */
const fromMonthStart = ref(false)

/** 输入框里的元：整数不带小数点，有零头的保留两位，不加逗号 */
const plain = (fen: number) => (fen % 100 === 0 ? String(fen / 100) : (fen / 100).toFixed(2))
/** 输入框里的元换成分；没填对是 −1 */
const amountOf = (text: string) => (/^\d{1,5}(\.\d{1,2})?$/.test(text.trim()) ? Math.round(Number(text.trim()) * 100) : -1)
const snapshot = () =>
  JSON.stringify([rateBp.value, rows.value.map((r) => [r.productId, r.text.trim()]), setRows.value.map((r) => [r.grouponId, r.text.trim()])])
/** 有酒单上删掉的行：保存一次就去掉它们，不用先改别的 */
const hasRemoved = computed(() => rows.value.some((r) => r.removed) || setRows.value.some((r) => r.removed))
const dirty = computed(() => loaded.value !== snapshot() || hasRemoved.value)
const rateText = computed(() => String(rateBp.value / 100))

/** 营业日从早上 6 点切（跟后端 BarBizDayService.CUT_HOUR 一样）：某一刻往前推 6 小时是哪个营业日 */
const CUT_MS = 6 * 3600 * 1000
/** 今天的营业日，形如 2026-11-30（"我是谁"里带着；万一没有，就按现在往前推 6 小时） */
const bizToday = () => {
  if (me.value.bizDate) return me.value.bizDate
  const d = new Date(Date.now() - CUT_MS)
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
}
/** 某个月的 1 号："11 月 1 日"，不是今年的带上年份 */
const monthStart = (y: number, m: number) => (y === Number(bizToday().slice(0, 4)) ? '' : `${y} 年 `) + `${m} 月 1 日`
/** 本月（营业日的本月）1 号：勾选那一行用 */
const monthStartText = computed(() => {
  const d = bizToday()
  return monthStart(Number(d.slice(0, 4)), Number(d.slice(5, 7)))
})
/**
 * 现在这一版从哪个月 1 号算起（只有 backdated 的才写）：生效那天（后端给的营业日）所在的月；
 * 万一后端没给，按生效那一刻往前推 6 小时
 */
const backdatedText = computed(() => {
  if (!backdated.value || effectiveFrom.value == null) return ''
  if (effectiveDate.value) return `从 ${monthStart(Number(effectiveDate.value.slice(0, 4)), Number(effectiveDate.value.slice(5, 7)))}起`
  const d = new Date(effectiveFrom.value - CUT_MS)
  return `从 ${monthStart(d.getFullYear(), d.getMonth() + 1)}起`
})

const loadRule = async () => {
  const rule = await BarApi.getPerfRule()
  rateBp.value = rule.rateBp
  canBackdate.value = !!rule.canBackdate
  backdated.value = !!rule.backdated
  effectiveFrom.value = rule.effectiveFrom ?? null
  effectiveDate.value = rule.effectiveDate ?? null
  if (!canBackdate.value) fromMonthStart.value = false
  rows.value = rule.products.map((p) => ({
    productId: p.productId,
    name: p.name,
    price: p.price,
    removed: p.removed,
    text: plain(p.amount),
    monthQuantity: p.monthQuantity,
    monthCommission: p.monthCommission
  }))
  setRows.value = (rule.groupons || []).map((g) => ({
    grouponId: g.grouponId,
    name: g.name,
    platform: g.platform,
    price: g.price,
    removed: g.removed,
    text: plain(g.amount),
    monthQuantity: g.monthQuantity,
    monthCommission: g.monthCommission
  }))
  loaded.value = snapshot()
}
// 一次调半个点，0 到 50%
const step = (d: number) => {
  rateBp.value = Math.max(0, Math.min(5000, rateBp.value + d * 50))
}
const remove = (r: Row) => {
  rows.value = rows.value.filter((x) => x !== r)
}
const save = async () => {
  if (!editable.value) return
  error.value = ''
  setError.value = ''
  const products: { productId: number; amount: number }[] = []
  for (const r of rows.value) {
    const amount = amountOf(r.text)
    // 酒单上删掉的那几行照样带上：后端去掉它们、回名字。它们的输入框灰着，数不对也不拦
    if (amount < 0 && !r.removed) return (error.value = `${r.name}的每份提成没填对。不计提成就填 0`)
    products.push({ productId: r.productId, amount: Math.max(0, amount) })
  }
  // 团购套餐：规则里已有的原样带回去；删掉的套餐不发（后端也会去掉），名字记下来写在"已去掉"里
  const groupons: { grouponId: number; amount: number }[] = []
  const droppedSets: string[] = []
  for (const r of setRows.value) {
    if (r.removed) {
      droppedSets.push(setLabel(r))
      continue
    }
    const amount = amountOf(r.text)
    if (amount < 0) return (setError.value = `${setLabel(r)}的每份提成没填对。不计提成就填 0`)
    groupons.push({ grouponId: r.grouponId, amount })
  }
  // 第一次设规则才有"本月已结的单也算"；存过以后再带，后端报错
  const backdate = fromMonthStart.value && canBackdate.value
  saving.value = true
  try {
    let saved: BarApi.PerfRuleSaved
    try {
      saved = await BarApi.savePerfRule({ rateBp: rateBp.value, products, groupons, ...(backdate ? { fromMonthStart: true } : {}) })
    } catch (e) {
      // 后端的错写在规则卡片的红字里，不弹提示（收尾时改）
      error.value = BarApi.errorText(e, '保存失败')
      return
    }
    const dropped = [...new Set([...(Array.isArray(saved?.dropped) ? saved.dropped : []), ...droppedSets])]
    fromMonthStart.value = false
    await loadRule()
    if (dropped.length) showTip(`已保存 · 已去掉：${dropped.join('、')}`, 8000)
    else showTip(backdate ? `已保存，${backdatedText.value || '从 ' + monthStartText.value + '起'}按新规则` : '已保存，之后结的单按新规则', 4000)
  } finally {
    saving.value = false
  }
}

// ---------- 添加酒款：整个酒单（整改 D：原来只取前 200 款） ----------
const picker = ref(false)
const all = ref<BarApi.Product[]>([])
/** 酒单取到过了 / 取失败了（取到之前不写"都加过了"） */
const allReady = ref(false)
const allFailed = ref(false)
const keyword = ref('')
let pickSeq = 0
const openPicker = async () => {
  keyword.value = ''
  picker.value = true
  const mine = ++pickSeq
  allFailed.value = false
  try {
    const list = await BarApi.getAllProducts()
    if (mine !== pickSeq) return
    all.value = list
    allReady.value = true
  } catch {
    // 接口那边已经弹过错
    if (mine === pickSeq) allFailed.value = true
  }
}
const candidates = computed(() => {
  const taken = new Set(rows.value.map((r) => r.productId))
  const k = keyword.value.trim()
  return all.value.filter((p) => !taken.has(p.id!) && (!k || p.name.includes(k)))
})
const add = (p: BarApi.Product) => {
  rows.value.push({ productId: p.id!, name: p.name, price: p.price, removed: false, text: '', monthQuantity: null, monthCommission: null })
}

// ---------- 团购套餐（整改 C） ----------
/** 店里的团购套餐（不含代金券、删掉的）："添加套餐"从这里挑，也用来看要不要显示团购套餐那一块。取不到不弹框 */
const sets = ref<BarApi.Groupon[]>([])
const loadSets = async () => {
  try {
    sets.value = (await BarApi.getGrouponList(true)).filter((g) => g.type === 1)
  } catch {
    // 取不到就先不列可加的套餐；规则里已有的照样显示、保存时照样带回去
  }
}
/** 团购套餐那一块：店里有套餐，或者规则里已经设了套餐（删掉的也要让人看到）才显示 */
const showSets = computed(() => sets.value.length > 0 || setRows.value.length > 0)
const setLabel = (r: { platform: number; name: string }) => `${BarApi.GROUPON_PLATFORM[r.platform] || ''} · ${r.name}`
const removeSet = (r: SetRow) => {
  setRows.value = setRows.value.filter((x) => x !== r)
}
const setPicker = ref(false)
const setKeyword = ref('')
const openSetPicker = () => {
  setKeyword.value = ''
  setPicker.value = true
  loadSets()
}
const setCandidates = computed(() => {
  const taken = new Set(setRows.value.map((r) => r.grouponId))
  const k = setKeyword.value.trim()
  return sets.value.filter((g) => !taken.has(g.id!) && (!k || g.name.includes(k)))
})
const addSet = (g: BarApi.Groupon) => {
  setRows.value.push({ grouponId: g.id!, name: g.name, platform: g.platform, price: g.price, removed: false, text: '', monthQuantity: null, monthCommission: null })
}

// ---------- 提成表 ----------
const DEDUCT_COLS = 'grid-template-columns: 1.1fr 0.6fr 1fr 1fr 1fr 2fr'
const month = ref<BarApi.PerfMonth | null>(null)
const denied = ref(false)
const exporting = ref(false)
// 这个月有反结账冲回的钱，才多一列"反结账冲回"
const hasReopen = computed(() => !!month.value?.list.some((l) => l.reopenAmount || l.reopenCommission))
// 规则里有团购套餐，或者这个月有人拿了套餐提成（规则后来去掉了套餐，合计也要对得上），才多一列"套餐"
const hasSet = computed(() => setRows.value.length > 0 || !!month.value?.list.some((l) => l.setCommission || l.setQuantity))
const SHEET_COLS = computed(
  () => `grid-template-columns: minmax(180px, 1.6fr) 0.6fr 1fr 1fr 1fr ${hasSet.value ? '1fr ' : ''}1fr ${hasReopen.value ? '1.1fr ' : ''}1.1fr`
)
// 客人自助那一行（不计个人业绩）、店主那一行（不计提成）：一句话横跨后面几列提成
const selfSpan = computed(() => `grid-column: span ${4 + (hasSet.value ? 1 : 0) + (hasReopen.value ? 1 : 0)}`)
const hasReopenRows = computed(() => !!month.value?.deductions.some((d) => d.kind === 'reopen'))
/** 这个月没卖、也没被扣、没冲回的人（提成表列全员，这些行全是 0，字淡一点） */
const idle = (l: BarApi.PerfLine) =>
  !l.orderCount &&
  !l.grossAmount &&
  !l.refundAmount &&
  !l.amount &&
  !l.reopenAmount &&
  !l.commission &&
  !l.clawback &&
  !l.reopenCommission &&
  !l.fixedQuantity &&
  !l.setQuantity
/** 这个月有人有数：才显示合计那一行，不然写"这个月没有结清的单" */
const hasActivity = computed(() => !!month.value?.list.some((l) => !idle(l)))
const monthName = computed(() => {
  if (!month.value) return ''
  const [y, m] = month.value.month.split('-')
  return `${y} 年 ${Number(m)} 月`
})
const loadMonth = async (ym?: string) => {
  try {
    month.value = await BarApi.getPerfMonth(ym)
  } catch {
    denied.value = !month.value
  }
}
const shift = (d: number) => {
  if (!month.value || (d > 0 && month.value.current)) return
  const [y, m] = month.value.month.split('-').map(Number)
  const next = new Date(y, m - 1 + d, 1)
  loadMonth(`${next.getFullYear()}-${String(next.getMonth() + 1).padStart(2, '0')}`)
}
const exportSheet = async () => {
  if (!month.value) return
  exporting.value = true
  try {
    download.file(await BarApi.exportPerfMonth(month.value.month), `提成表-${month.value.month}.xlsx`, 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet')
  } finally {
    exporting.value = false
  }
}
const timeText = (ms: number) => {
  const d = new Date(ms)
  const p = (n: number) => String(n).padStart(2, '0')
  return `${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`
}
const pick = (t: 'rule' | 'sheet') => {
  tab.value = t
  // 还没取到（包括上次加载失败的）就取一次：断网好了再点"提成表"就能出来
  if (t === 'sheet' && !month.value) {
    denied.value = false
    loadMonth()
  }
}

onMounted(async () => {
  // 门禁进页面之前已经取过"我是谁"；万一那一下没取到，外框会再取，等它取到再看开没开通、能不能进
  for (let i = 0; i < 40 && !me.value.shopId; i++) await new Promise((r) => setTimeout(r, 50))
  try {
    if (allowed.value) await Promise.all([loadRule(), loadSets()])
  } finally {
    ready.value = true
  }
})
</script>

<template>
  <template v-if="on && allowed">
    <div class="head">
      <span class="head-title">提成</span>
      <div class="chips">
        <a class="chip tap" :class="{ 'is-on': tab === 'rule' }" @click="pick('rule')">规则</a>
        <a class="chip tap" :class="{ 'is-on': tab === 'sheet' }" @click="pick('sheet')">提成表</a>
      </div>
      <template v-if="tab === 'rule'">
        <span class="mute">统一比例 {{ rateText }}% · 指定酒款 {{ rows.length }} 款{{ showSets ? ` · 团购套餐 ${setRows.length} 个` : '' }}{{ backdatedText ? ' · ' + backdatedText : '' }}</span>
        <span v-if="editable" class="head-right">
          <span v-if="savedTip" class="cm-saved" role="status" :title="savedTip"><span class="dot green"></span><span class="cm-saved-text">{{ savedTip }}</span></span>
          <button type="button" class="btn btn-silver tap" :disabled="saving || !dirty" @click="save">保存</button>
        </span>
      </template>
      <template v-else-if="month">
        <span class="head-right">
          <span class="cm-month-nav">
            <a class="tap" aria-label="上个月" @click="shift(-1)">‹</a>
            <span>{{ monthName }}</span>
            <a class="tap" :class="{ 'is-off': month.current }" aria-label="下个月" @click="shift(1)">›</a>
          </span>
          <button type="button" class="btn btn-ghost tap" :disabled="exporting || !month.list.length" @click="exportSheet">导出</button>
        </span>
      </template>
    </div>

    <!-- 规则 -->
    <div v-if="tab === 'rule' && ready" class="cm-rule">
      <section class="card cm-rate">
        <span class="lab">统一比例</span>
        <div class="cm-stepper">
          <a v-if="editable" class="cm-round tap" aria-label="减少" @click="step(-1)">−</a>
          <span class="cm-big"><span>{{ rateText }}</span><i>%</i></span>
          <a v-if="editable" class="cm-round tap" aria-label="增加" @click="step(1)">+</a>
        </div>
        <div class="mute" style="margin-top: 8px; text-align: center; font-size: 13px">个人业绩 × 比例</div>
        <!-- 第一次设规则、本月已经有结清的单时才有 -->
        <label v-if="editable && canBackdate" class="cm-check">
          <input v-model="fromMonthStart" type="checkbox" class="cm-check-input" />
          <span class="cm-box" aria-hidden="true"></span>
          <span>本月已结的单也算（从 {{ monthStartText }}起）</span>
        </label>
        <div class="cm-basis">
          <span class="lab">计算口径</span>
          <div style="margin-top: 8px">
            <div v-for="b in BASIS" :key="b" class="cm-basis-row"><span aria-hidden="true"></span>{{ b }}</div>
          </div>
        </div>
      </section>

      <div class="cm-side">
        <section class="card cm-fixed">
          <div class="cm-fixed-head">
            <span class="lab">指定酒款</span>
            <span class="mute" style="margin-left: 12px; font-size: 13px">固定金额优先</span>
            <span v-if="editable" style="margin-left: auto"><button type="button" class="btn btn-ghost btn-sm tap" @click="openPicker">添加酒款</button></span>
          </div>
          <div class="tr th" :style="RULE_COLS"><span>酒款</span><span>售价</span><span>每份提成</span><span>本月售出</span><span>本月提成</span><span>{{ editable ? '操作' : '' }}</span></div>
          <div v-for="r in rows" :key="r.productId" class="tr td" :style="RULE_COLS">
            <span style="min-width: 0">
              <span class="name">{{ r.name }}</span>
              <span v-if="r.removed" class="cm-gone">已删除 · 保存时去掉</span>
            </span>
            <span v-if="r.price != null" class="money"><i>¥</i>{{ yuan(r.price) }}</span>
            <span v-else>—</span>
            <span>
              <label class="cm-amount" :class="{ 'is-gone': r.removed }"
                ><i>¥</i><input v-model="r.text" inputmode="decimal" maxlength="8" :disabled="!editable || r.removed" :aria-label="r.name + '每份提成'"
              /></label>
            </span>
            <span>{{ r.monthQuantity ?? '—' }}</span>
            <span v-if="r.monthCommission" class="money">{{ minus(r.monthCommission) }}<i>¥</i>{{ yuan(r.monthCommission) }}</span>
            <span v-else>—</span>
            <span><a v-if="editable" class="link tap" @click="remove(r)">移除</a></span>
          </div>
          <div v-if="!rows.length" class="empty">没有指定酒款，所有酒都按统一比例算</div>
          <div v-if="error" class="err" role="alert" style="margin: 0; padding: 14px 22px">{{ error }}</div>
        </section>

        <!-- 团购套餐（整改 C）：每份提多少，可以填 0 -->
        <section v-if="showSets" class="card cm-fixed">
          <div class="cm-fixed-head">
            <span class="lab">团购套餐</span>
            <span v-if="editable" style="margin-left: auto"><button type="button" class="btn btn-ghost btn-sm tap" @click="openSetPicker">添加套餐</button></span>
          </div>
          <div class="tr th" :style="RULE_COLS"><span>套餐</span><span>团购价</span><span>每份提成</span><span>本月售出</span><span>本月提成</span><span>{{ editable ? '操作' : '' }}</span></div>
          <div v-for="r in setRows" :key="r.grouponId" class="tr td" :style="RULE_COLS">
            <span style="min-width: 0">
              <span class="name">{{ setLabel(r) }}</span>
              <span v-if="r.removed" class="cm-gone">已删除 · 保存时去掉</span>
            </span>
            <span v-if="r.price != null" class="money"><i>¥</i>{{ yuan(r.price) }}</span>
            <span v-else>—</span>
            <span>
              <label class="cm-amount" :class="{ 'is-gone': r.removed }"
                ><i>¥</i><input v-model="r.text" inputmode="decimal" maxlength="8" :disabled="!editable || r.removed" :aria-label="setLabel(r) + '每份提成'"
              /></label>
            </span>
            <span>{{ r.monthQuantity ?? '—' }}</span>
            <span v-if="r.monthCommission" class="money">{{ minus(r.monthCommission) }}<i>¥</i>{{ yuan(r.monthCommission) }}</span>
            <span v-else>—</span>
            <span><a v-if="editable" class="link tap" @click="removeSet(r)">移除</a></span>
          </div>
          <div v-if="!setRows.length" class="empty">没有单设的套餐，都按统一比例算</div>
          <div v-if="setError" class="err" role="alert" style="margin: 0; padding: 14px 22px">{{ setError }}</div>
        </section>
      </div>
    </div>

    <!-- 提成表 -->
    <template v-if="tab === 'sheet'">
      <div v-if="denied" class="empty" style="padding-top: 120px">加载失败</div>
      <template v-else-if="month">
        <div class="tbl card" style="margin-top: 0">
          <div class="tr th" :style="SHEET_COLS">
            <span>员工</span><span>单数</span><span>业绩</span><span>按比例</span><span>指定酒款</span><span v-if="hasSet">套餐</span><span>退款扣回</span><span v-if="hasReopen">反结账冲回</span><span>提成</span>
          </div>
          <div v-for="l in month.list" :key="l.userId" class="tr td" :class="{ 'cm-idle': idle(l) }" :style="SHEET_COLS">
            <span style="display: flex; align-items: center; gap: 14px; min-width: 0">
              <span class="avatar" aria-hidden="true">{{ l.selfOrder ? '客' : l.name.slice(0, 1) }}</span>
              <span class="name">{{ l.name }}</span>
            </span>
            <span>{{ minus(l.orderCount) }}{{ Math.abs(l.orderCount) }}</span>
            <span class="money">{{ minus(l.amount) }}<i>¥</i>{{ yuan(l.amount) }}</span>
            <template v-if="l.selfOrder"><span class="mute" :style="selfSpan">不计个人业绩</span></template>
            <template v-else-if="l.owner"><span class="mute" :style="selfSpan">不计提成</span></template>
            <template v-else>
              <span>{{ l.rateCommission ? money(l.rateCommission) : '—' }}</span>
              <span>{{ l.fixedCommission ? money(l.fixedCommission) + ' · ' + l.fixedQuantity + ' 份' : '—' }}</span>
              <span v-if="hasSet" class="cm-stack">
                <span>{{ l.setCommission ? money(l.setCommission) : '—' }}</span>
                <span v-if="l.setQuantity" class="cm-note">{{ l.setQuantity }} 份</span>
              </span>
              <span :class="{ 'cm-is-red': l.clawback }">{{ l.clawback ? '−¥' + yuan(l.clawback) : '—' }}</span>
              <span v-if="hasReopen" class="cm-stack">
                <span :class="{ 'cm-is-red': l.reopenCommission }">{{ l.reopenCommission ? '−¥' + yuan(l.reopenCommission) : '—' }}</span>
                <span v-if="l.reopenAmount" class="cm-note">业绩 −¥{{ yuan(l.reopenAmount) }}</span>
              </span>
              <span class="money cm-total">{{ minus(l.commission) }}<i>¥</i>{{ yuan(l.commission) }}</span>
            </template>
          </div>
          <div v-if="hasActivity" class="tr td cm-sum" :style="SHEET_COLS">
            <span class="txt2">合计</span>
            <span></span>
            <span class="money">{{ minus(month.total.amount) }}<i>¥</i>{{ yuan(month.total.amount) }}</span>
            <span>{{ month.total.rateCommission ? money(month.total.rateCommission) : '—' }}</span>
            <span>{{ month.total.fixedCommission ? money(month.total.fixedCommission) : '—' }}</span>
            <span v-if="hasSet" class="cm-stack">
              <span>{{ month.total.setCommission ? money(month.total.setCommission) : '—' }}</span>
              <span v-if="month.total.setQuantity" class="cm-note">{{ month.total.setQuantity }} 份</span>
            </span>
            <span :class="{ 'cm-is-red': month.total.clawback }">{{ month.total.clawback ? '−¥' + yuan(month.total.clawback) : '—' }}</span>
            <span v-if="hasReopen" class="cm-stack">
              <span :class="{ 'cm-is-red': month.total.reopenCommission }">{{ month.total.reopenCommission ? '−¥' + yuan(month.total.reopenCommission) : '—' }}</span>
              <span v-if="month.total.reopenAmount" class="cm-note">业绩 −¥{{ yuan(month.total.reopenAmount) }}</span>
            </span>
            <span class="money cm-total">{{ minus(month.total.commission) }}<i>¥</i>{{ yuan(month.total.commission) }}</span>
          </div>
          <div v-else class="empty">这个月没有结清的单</div>
        </div>

        <template v-if="month.deductions.length">
          <div class="head" style="margin-top: 14px">
            <span class="cm-sub-title">退款扣回</span>
            <span class="mute">{{ month.deductions.length }} 笔 · {{ hasReopenRows ? '记在退款、反结账那天' : '记在退款那天' }}</span>
          </div>
          <div class="tbl card" style="margin-top: 0">
            <div class="tr th" :style="DEDUCT_COLS"><span>时间</span><span>桌号</span><span>员工</span><span>扣回业绩</span><span>扣回提成</span><span>原因</span></div>
            <div v-for="(d, i) in month.deductions" :key="i" class="tr td" :style="DEDUCT_COLS" style="height: 56px">
              <span>{{ d.refundedAt ? timeText(d.refundedAt) : '—' }}</span>
              <span>{{ d.tableNo }}</span>
              <span class="cm-txt">{{ d.name }}</span>
              <span>{{ money(d.amount) }}</span>
              <span>{{ d.commission ? money(d.commission) : '—' }}</span>
              <span style="overflow: hidden; text-overflow: ellipsis; white-space: nowrap">{{ d.kind === 'reopen' ? '反结账' : d.reason || '—' }}</span>
            </div>
          </div>
        </template>
      </template>
    </template>

    <ShopSheet v-model="picker" title="添加酒款" :sub="allReady ? candidates.length + ' 款可选' : ''">
      <label class="field" style="margin-top: 14px"><input v-model="keyword" placeholder="搜酒名" aria-label="搜酒名" /></label>
      <div style="margin-top: 10px">
        <a v-for="p in candidates" :key="p.id" class="cm-pick tap" @click="add(p)">
          <span class="name">{{ p.name }}</span>
          <span class="money"><i>¥</i>{{ yuan(p.price) }}</span>
          <span class="cm-pick-add" aria-hidden="true">+</span>
        </a>
        <div v-if="!candidates.length && (allReady || allFailed)" class="empty">
          {{ keyword.trim() ? '没有找到' : allReady ? '酒单上的酒都加过了' : '加载失败' }}
        </div>
      </div>
      <template #foot>
        <button type="button" class="btn btn-silver tap" style="flex: 1" @click="picker = false">好了</button>
      </template>
    </ShopSheet>

    <ShopSheet v-model="setPicker" title="添加套餐" :sub="setCandidates.length + ' 个可选'">
      <label class="field" style="margin-top: 14px"><input v-model="setKeyword" placeholder="搜套餐名" aria-label="搜套餐名" /></label>
      <div style="margin-top: 10px">
        <a v-for="g in setCandidates" :key="g.id" class="cm-pick tap" @click="addSet(g)">
          <span class="name">{{ setLabel(g) }}<span v-if="!g.enabled" class="cm-off">已停用</span></span>
          <span class="money"><i>¥</i>{{ yuan(g.price) }}</span>
          <span class="cm-pick-add" aria-hidden="true">+</span>
        </a>
        <div v-if="!setCandidates.length" class="empty">{{ setKeyword.trim() ? '没有找到' : '团购套餐都加过了' }}</div>
      </div>
      <template #foot>
        <button type="button" class="btn btn-silver tap" style="flex: 1" @click="setPicker = false">好了</button>
      </template>
    </ShopSheet>
  </template>
  <div v-else-if="ready" class="empty" style="padding-top: 120px">{{ on ? '没有看账和提成的权限' : '这家店还没开通业绩和提成' }}</div>
</template>

<style lang="scss" scoped>
.cm-rule {
  display: flex;
  align-items: flex-start;
  gap: 20px;
}
.cm-rate {
  flex: none;
  width: 380px;
  border-radius: 24px;
  padding: 24px;
}
.cm-stepper {
  margin-top: 22px;
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.cm-round {
  width: 44px;
  height: 44px;
  border-radius: 22px;
  border: 1px solid rgba(255, 255, 255, 0.24);
  background: rgba(255, 255, 255, 0.05);
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 22px;
  color: var(--txt);
  user-select: none;
}
// 大数字：银色金属质感
.cm-big {
  flex: 1;
  display: inline-flex;
  align-items: baseline;
  justify-content: center;
  font-family: var(--serif);
  font-weight: 600;
  background: linear-gradient(180deg, #fff 0%, #a9acb5 100%);
  -webkit-background-clip: text;
  background-clip: text;
  -webkit-text-fill-color: transparent;
  color: transparent;
  font-variant-numeric: tabular-nums;
  span {
    font-size: 96px;
    line-height: 104px;
  }
  i {
    font-style: normal;
    font-size: 36px;
    margin-left: 4px;
  }
}
// "本月已结的单也算"：一个方的勾选框（真的 checkbox 藏起来，键盘照样能勾）
.cm-check {
  position: relative;
  margin-top: 18px;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 10px;
  font-size: 13px;
  color: var(--txt2);
  cursor: pointer;
  user-select: none;
}
.cm-check-input {
  position: absolute;
  width: 1px;
  height: 1px;
  opacity: 0;
  pointer-events: none;
}
.cm-box {
  flex: none;
  position: relative;
  width: 18px;
  height: 18px;
  border-radius: 6px;
  border: 1px solid rgba(255, 255, 255, 0.32);
  background: rgba(255, 255, 255, 0.05);
  &::after {
    content: '';
    position: absolute;
    left: 5px;
    top: 1px;
    width: 5px;
    height: 10px;
    border: solid #0b0b0c;
    border-width: 0 2px 2px 0;
    transform: rotate(45deg);
    opacity: 0;
  }
}
.cm-check-input:checked + .cm-box {
  border-color: transparent;
  background: linear-gradient(180deg, #fcfcfd 0%, #c4c6cd 100%);
  &::after {
    opacity: 1;
  }
}
.cm-check-input:focus-visible + .cm-box {
  outline: 2px solid rgba(255, 255, 255, 0.5);
  outline-offset: 2px;
}
.cm-basis {
  margin-top: 28px;
  border-top: 0.5px solid var(--hair);
  padding-top: 20px;
}
.cm-basis-row {
  height: 42px;
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 14px;
  color: var(--txt2);
  span {
    flex: none;
    width: 5px;
    height: 5px;
    border-radius: 5px;
    background: rgba(255, 255, 255, 0.4);
  }
}
// 右边一栏：指定酒款，下面是团购套餐
.cm-side {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 20px;
}
.cm-fixed {
  overflow: hidden;
}
// 酒单上删掉的酒、后台删掉的套餐：名字下面一行小字
.cm-gone {
  display: block;
  margin-top: 2px;
  font-size: 12px;
  color: var(--mute);
}
// 添加套餐的面板里，停用了的套餐名字后面一个灰的小字
.cm-off {
  margin-left: 8px;
  font-family: var(--sans);
  font-size: 12px;
  font-weight: 400;
  color: var(--mute);
}
.cm-fixed-head {
  height: 64px;
  display: flex;
  align-items: center;
  padding: 0 22px;
  border-bottom: 0.5px solid var(--hair);
}
.cm-amount {
  display: inline-flex;
  align-items: center;
  width: 92px;
  height: 34px;
  padding: 0 12px;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.05);
  border: 0.5px solid rgba(255, 255, 255, 0.14);
  font-size: 14px;
  color: var(--txt);
  &:focus-within {
    border-color: rgba(255, 255, 255, 0.5);
  }
  i {
    font-style: normal;
    margin-right: 6px;
    color: var(--txt2);
  }
  input {
    flex: 1;
    min-width: 0;
    border: 0;
    outline: none;
    background: transparent;
    color: inherit;
    font: inherit;
    font-variant-numeric: tabular-nums;
  }
  // 删掉的那一行：保存时就去掉了，框淡一点
  &.is-gone {
    opacity: 0.45;
  }
}
.cm-saved {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  font-size: 13px;
  color: var(--txt2);
}
// 去掉的酒多的时候一行放不下：省略，鼠标放上去看全
.cm-saved-text {
  max-width: 420px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.cm-month-nav {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-family: var(--serif);
  font-size: 17px;
  font-weight: 600;
  color: #fff;
  a {
    width: 36px;
    height: 36px;
    border-radius: 18px;
    display: flex;
    align-items: center;
    justify-content: center;
    font-family: var(--sans);
    font-size: 20px;
    font-weight: 400;
    color: var(--txt2);
    user-select: none;
    &.is-off {
      opacity: 0.25;
      cursor: default;
    }
  }
  span {
    min-width: 118px;
    text-align: center;
  }
}
.cm-sub-title {
  font-family: var(--serif);
  font-size: 22px;
  line-height: 30px;
  font-weight: 600;
  letter-spacing: 0.06em;
  color: #fff;
}
.cm-txt {
  color: var(--txt);
}
.cm-is-red {
  color: var(--red);
}
// 反结账冲回那一格：上面是冲回的提成，下面一行小字是冲回的业绩
.cm-stack {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.cm-note {
  font-size: 12px;
  color: var(--mute);
  white-space: nowrap;
}
.cm-total {
  font-size: 18px;
  color: #fff;
}
.cm-sum {
  background: rgba(255, 255, 255, 0.03);
}
// 这个月没卖的人：整行的字淡一点（分隔线不淡）
.cm-idle > * {
  opacity: 0.45;
}
.cm-pick {
  height: 60px;
  display: flex;
  align-items: center;
  gap: 14px;
  border-bottom: 0.5px solid var(--hair);
  .name {
    flex: 1;
    min-width: 0;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
}
.cm-pick-add {
  width: 30px;
  height: 30px;
  border-radius: 15px;
  border: 1px solid rgba(255, 255, 255, 0.24);
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 18px;
  color: var(--txt);
}
</style>
