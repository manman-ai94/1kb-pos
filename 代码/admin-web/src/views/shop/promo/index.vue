<!--
  优惠页（增值模块"预设优惠"，这家店开通了才有）。照定稿做。
  店主或岗位开了"建优惠"的人预先建好几条常用的优惠，店员结账时点一下就用上。三种方式：打折、满减、送一杯指定的酒。
  左边是列表，点一条在右边看详情；开关点一下就启用或停用。平台进店只能看。
  - 适用（整改 D）：打折、满减都能限定范围：分类（多选），加上某几款酒（"添加酒款"，搜酒名；整个酒单一页一页取完，不只前 200 款）。
    都不选就是整单。列表"方式"下面一行小字、右边详情"适用"写范围（后端的 scopeText），有删掉的接在后面（removedText）。
  - 酒单上删掉的分类、酒款（整改 D）：编辑面板上照样列出来（划线、标"已删除"），下面写"N 个已删除，保存时去掉"。
    保存时照样发给后端：后端只去掉原来就有、现在删掉的那几项；去掉以后一个不剩、原来又限定了范围的，报"选的分类和酒款都已删除"，
    不会悄悄变成整单（页面上先查一遍）。要改成整单，点一下删掉的那项先拿掉。删掉的那几项叫什么，用后端回的 scope（保存时的名字）。
    送的那款酒删掉了：下拉里写"（已删除）"，存不进，要换一款。酒单取到之前不认"已删除"。
  - 新增时多一栏"状态"：启用、停用，默认启用（先建好、先不用，整改 D）。改的时候不显示，用列表的开关。
  - 满减的"减多少"要比"满多少"少（整改 D，后端也拦）。
  - 删除要点两下：第一下变"确认删除"，3 秒不点自己恢复（整改 D）。建、改、删出错，后端那句话写在面板里。
  - 每条优惠勾哪些岗位能用（整改 B）："全部"就是现在所有的岗位；以后新加的岗位不会自己勾上，编辑时看得到它没勾；一个都不勾就是仅店主。
  - 建优惠的人建的、改出来的不能超过他自己（整改 B）：打折、满减不能比他的"最多优惠到"深（只限某几个分类、某几款酒的也一样比），
    送酒要他能赠送而且每班不限额。超过他的那条他只能看：开关灰着，详情底下没有"停用""编辑"（后端回的 editable）。页面上先查一遍，后端照样拦。
  - 本月用了几次、让了多少是全店的营业数：只给店主和能看营业数的人，后端对别人回空，这两列就不显示。
    结清加一次、反结账减一次；送了又退的，次数不减、让的钱冲掉（整改 D）。上个月用的这个月冲回，数会是负的：写成 −¥68、−1 次。
  页面自己的类名都带 pm- 前缀，免得跟底座的全局样式撞。
-->
<script setup lang="ts">
import { computed, inject, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch, type Ref } from 'vue'
import * as BarApi from '@/api/bar'
import { SilentRequestError } from '@/config/axios/service'
import { allows, canEdit } from '../guard'
import ShopSheet from '../components/ShopSheet.vue'

defineOptions({ name: 'ShopPromo' })

const me = inject<Ref<BarApi.Me>>('shopMe')!
const on = computed(() => !!me.value.modules?.includes('promo'))
/** 能进这一页：开通了预设优惠，店主或开了"建优惠"的人；平台进店也能进，只能看 */
const allowed = computed(() => allows(me.value, 'promo'))
/** 能新增：不是平台进店。已有的那一条能不能改，再看后端回的 editable */
const writable = computed(() => canEdit(me.value, 'promo'))
const rowEditable = (p: BarApi.Promo) => writable.value && !!p.editable
const ready = ref(false)
const list = ref<BarApi.Promo[]>([])
const selectedId = ref(0)
const sheet = ref(false)
const saving = ref(false)
const error = ref('')
// 面板一长要往下翻，红字在最下面：出错时把它翻到看得见的地方。
// 写上字以后等这一次画完再翻（后端回的错也一样）；同一句再写一遍也翻（人可能已经往上翻走了）
const errorEl = ref<HTMLElement>()
const fail = (text: string) => {
  error.value = text
  if (text) nextTick(() => errorEl.value?.scrollIntoView({ block: 'nearest' }))
}

/** "本月使用""本月让利"：后端回了数才显示（只给店主和能看营业数的人） */
const showStats = computed(() => list.value.some((p) => p.monthCount != null))
const COLS = computed(() =>
  showStats.value ? 'grid-template-columns: 1.7fr 1.2fr 1.4fr 0.8fr 0.9fr 0.6fr' : 'grid-template-columns: 1.7fr 1.2fr 1.4fr 0.6fr'
)
const TYPES = [
  { value: 1, name: '打折' },
  { value: 2, name: '满减' },
  { value: 3, name: '送酒' }
]
/** 送酒：送哪款酒另外选，不用"适用" */
const GIFT = 3
/** 适用范围里的一项是分类还是某一款酒（跟后端 BarPromoDO.ScopeItem 一样） */
const KIND_CATEGORY = 1
const KIND_PRODUCT = 2
const DAYS = [
  { value: 1, name: '一' },
  { value: 2, name: '二' },
  { value: 3, name: '三' },
  { value: 4, name: '四' },
  { value: 5, name: '五' },
  { value: 6, name: '六' },
  { value: 7, name: '日' }
]
const form = reactive({
  id: 0,
  name: '',
  type: 1,
  rateText: '',
  categoryIds: [] as number[],
  productIds: [] as number[],
  thresholdText: '',
  reduceText: '',
  giftProductId: 0,
  /** 送的酒保存时的名字：酒单上删掉了，下拉里照样写得出来 */
  giftName: '',
  days: [] as number[],
  startTime: '',
  endTime: '',
  positionIds: [] as number[],
  /** 新增时的"状态"：默认启用 */
  enabled: true
})

/** 分换成元：整数不带小数点，有零头的保留两位，千位加逗号。不带正负号，负号用 minus() 另外放在 ¥ 前面 */
const yuan = (fen: number) => {
  const v = Math.abs(fen)
  const s = v % 100 === 0 ? String(v / 100) : (v / 100).toFixed(2)
  const [a, b] = s.split('.')
  return a.replace(/\B(?=(\d{3})+(?!\d))/g, ',') + (b ? '.' + b : '')
}
/** ¥ 画成小一号的地方，负号放在 ¥ 前面：−¥68 */
const minus = (n: number) => (n < 0 ? '−' : '')
/** 带 ¥ 的一段字：¥96、−¥68 */
const money = (fen: number) => minus(fen) + '¥' + yuan(fen)
/** 次数，负的写成 −1 */
const times = (n: number) => minus(n) + Math.abs(n)
const plain = (fen?: number | null) => (fen ? (fen % 100 === 0 ? String(fen / 100) : (fen / 100).toFixed(2)) : '')
const toFen = (text: string) => (/^\d{1,6}(\.\d{1,2})?$/.test(text.trim()) ? Math.round(Number(text) * 100) : -1)

const load = async () => {
  list.value = await BarApi.getPromoList()
  if (!list.value.some((p) => p.id === selectedId.value)) selectedId.value = list.value[0]?.id || 0
}
onMounted(async () => {
  // 门禁进页面之前已经取过"我是谁"；万一那一下没取到，外框会再取，等它取到再看开没开通、能不能进
  for (let i = 0; i < 40 && !me.value.shopId; i++) await new Promise((r) => setTimeout(r, 50))
  try {
    if (allowed.value) await load()
  } finally {
    ready.value = true
  }
})

const current = computed(() => list.value.find((p) => p.id === selectedId.value) || null)
const enabledCount = computed(() => list.value.filter((p) => p.enabled).length)
const monthTotal = computed(() => list.value.reduce((s, p) => s + (p.monthAmount || 0), 0))

// ---------- 适用写成给人看的 ----------
/** 限定了范围（分类或酒款，含删掉的） */
const hasScope = (p: BarApi.Promo) => !!(p.categoryIds?.length || p.productIds?.length)
/** 范围里删掉的那几项："小食已删除"。后端回的已经带"已删除"就照用 */
const goneText = (p: BarApi.Promo) => {
  const t = (p.removedText || '').trim()
  return !t || t.includes('已删除') ? t : t + '已删除'
}
/** 适用："招牌、金汤力"，有删掉的接在后面："招牌（小食已删除）"；不限范围写"整单" */
const scopeLabel = (p: BarApi.Promo) => {
  const base = p.scopeText || ''
  const gone = goneText(p)
  if (!gone || base.includes('已删除')) return base || '整单'
  return base && base !== '整单' ? `${base}（${gone}）` : gone
}
/** 列表"方式"下面那一行小字：限定了范围的写范围，整单的不写；送的酒删掉了写一句 */
const scopeLine = (p: BarApi.Promo) => (p.type === GIFT ? goneText(p) : hasScope(p) || goneText(p) ? scopeLabel(p) : '')

const toggle = async (p: BarApi.Promo) => {
  if (!rowEditable(p)) return
  p.enabled = !p.enabled
  try {
    await BarApi.enablePromo(p.id!, !!p.enabled)
  } catch {
    p.enabled = !p.enabled
  }
}

// ---------- 建优惠的人不能超过自己（店主不管） ----------
/** 不能优惠 */
const FLOOR_NONE = 100
/** 不限 */
const FLOOR_ANY = 10
/** 我自己最多优惠到几折（店主不限） */
const myFloor = computed(() => (me.value.owner ? FLOOR_ANY : (me.value.perms?.discountFloor ?? FLOOR_NONE)))
/** 我能不能建这种方式：打折、满减要我自己能优惠；送酒要我能赠送而且每班不限额 */
const typeOk = (type: number) => {
  if (me.value.owner) return true
  if (type === GIFT) return !!me.value.perms?.canGift && me.value.perms.giftCap == null
  return myFloor.value < FLOOR_NONE
}
/** 打几折的输入框：我有"最多优惠到"的限制就写"最低 9 折" */
const ratePlaceholder = computed(() =>
  myFloor.value > FLOOR_ANY && myFloor.value < FLOOR_NONE ? `最低 ${myFloor.value / 10} 折` : '8 或 8.8'
)
/** 比我的"最多优惠到"深：折后 × 100 < 原价 × 最多优惠到（满减按刚好满额那一刻算）。我是不限的不管 */
const deeper = (after: number, total: number) => myFloor.value > FLOOR_ANY && after * 100 < total * myFloor.value

// ---------- 酒单：分类和整个酒单（编辑面板的"适用"、送哪款酒、"添加酒款"用） ----------
const categories = ref<BarApi.Category[]>([])
const products = ref<BarApi.Product[]>([])
/** 酒单取到过了。取到之前不认"已删除"：没取到的不能当成删掉了 */
const catalogReady = ref(false)
const catalogFailed = ref(false)
let catalogSeq = 0
/** 每次打开面板都重取（别处可能刚删了、加了酒）；取到之前先用上一次的 */
const loadCatalog = async () => {
  const mine = ++catalogSeq
  catalogFailed.value = false
  try {
    const [cats, prods] = await Promise.all([BarApi.getCategoryList(), BarApi.getAllProducts()])
    if (mine !== catalogSeq) return
    categories.value = cats
    products.value = prods
    catalogReady.value = true
  } catch {
    // 接口那边已经弹过错；没取到就不标"已删除"
    if (mine === catalogSeq) catalogFailed.value = true
  }
}
const categoryIdSet = computed(() => new Set(categories.value.map((c) => c.id)))
const productById = computed(() => new Map(products.value.map((p) => [p.id!, p])))
const catName = (id: number) => categories.value.find((c) => c.id === id)?.name || ''
/** 删掉的那几项叫什么：后端回的 scope 里存着保存时的名字。键是"种类:编号" */
const savedNames = ref<Record<string, string>>({})
const goneName = (kind: number, id: number) => savedNames.value[`${kind}:${id}`] || ''
const productName = (id: number) => productById.value.get(id)?.name || goneName(KIND_PRODUCT, id)
/** 面板上选着的、酒单上已经删掉的分类和酒款 */
const goneCategoryIds = computed(() => (catalogReady.value ? form.categoryIds.filter((id) => !categoryIdSet.value.has(id)) : []))
const goneProductIds = computed(() => (catalogReady.value ? form.productIds.filter((id) => !productById.value.has(id)) : []))
const goneCount = computed(() => goneCategoryIds.value.length + goneProductIds.value.length)
/** 选着的、还在酒单上的 */
const liveCount = computed(() => form.categoryIds.length + form.productIds.length - goneCount.value)
/** 送的那款酒酒单上没有了（删掉了，或者酒单还没取到）：下拉里先放一项它自己，免得空着 */
const giftOption = computed(() => {
  const id = form.giftProductId
  if (!id || productById.value.has(id)) return null
  if (!catalogReady.value) return { id, name: form.giftName || '…' }
  return { id, name: form.giftName ? form.giftName + '（已删除）' : '已删除' }
})
const giftGone = computed(() => catalogReady.value && !!form.giftProductId && !productById.value.has(form.giftProductId))

// ---------- 添加酒款（打折、满减的适用范围） ----------
const picker = ref(false)
const keyword = ref('')
const openPicker = () => {
  keyword.value = ''
  picker.value = true
}
const candidates = computed(() => {
  const taken = new Set(form.productIds)
  const k = keyword.value.trim()
  return products.value.filter((p) => !taken.has(p.id!) && (!k || p.name.includes(k)))
})
const addProduct = (p: BarApi.Product) => {
  if (!form.productIds.includes(p.id!)) form.productIds.push(p.id!)
}
const dropProduct = (id: number) => {
  form.productIds = form.productIds.filter((x) => x !== id)
}

// ---------- 新增、编辑 ----------
/** 适用岗位的选项：本店现在的岗位 */
const options = ref<BarApi.PositionOption[]>([])
/** 选项取到了才显示"适用岗位"、才把勾的岗位发给后端（取不到的话：新建按当时所有的岗位，编辑不动原来勾的） */
const optionsReady = ref(false)
const allPicked = computed(() => options.value.length > 0 && options.value.every((o) => form.positionIds.includes(o.id)))
let openSeq = 0
const openSheet = (p?: BarApi.Promo) => {
  if (p ? !rowEditable(p) : !writable.value) return
  Object.assign(form, {
    id: p?.id || 0,
    name: p?.name || '',
    // 新建的默认选第一种我能建的方式
    type: p?.type || TYPES.find((t) => typeOk(t.value))?.value || 1,
    rateText: p?.rate ? String(p.rate / 10) : '',
    categoryIds: [...(p?.categoryIds || [])],
    productIds: [...(p?.productIds || [])],
    thresholdText: plain(p?.threshold),
    reduceText: plain(p?.reduce),
    giftProductId: p?.giftProductId || 0,
    giftName: p?.giftProductName || '',
    days: [...(p?.days || [])],
    startTime: p?.startTime || '',
    endTime: p?.endTime || '',
    positionIds: [],
    enabled: true
  })
  savedNames.value = Object.fromEntries((p?.scope || []).map((s) => [`${s.kind}:${s.id}`, s.name]))
  error.value = ''
  resetDelete()
  optionsReady.value = false
  sheet.value = true
  const mine = ++openSeq
  // 岗位、酒单每次打开都重取（别处可能刚加了岗位、删了酒）
  BarApi.getPromoPositionOptions()
    .then((opts) => {
      if (mine !== openSeq) return
      options.value = opts
      const ids = new Set(opts.map((o) => o.id))
      // 新建默认勾上现在所有的岗位；编辑照原来勾的（已经删掉的岗位不算）
      form.positionIds = p ? (p.positionIds || []).filter((id) => ids.has(id)) : opts.map((o) => o.id)
      optionsReady.value = true
    })
    .catch(() => undefined) // 取不到时接口那边已经弹过错；"适用岗位"这一栏不显示，存的时候不动它
  loadCatalog()
}
const flip = (arr: number[], v: number) => {
  const i = arr.indexOf(v)
  if (i >= 0) arr.splice(i, 1)
  else arr.push(v)
}
const pickType = (type: number) => {
  if (typeOk(type)) form.type = type
}
/** 点"全部"：把现在的岗位都勾上，再点一次也一样（不会全取消）。要设成仅店主，逐个点掉岗位 */
const pickAll = () => {
  form.positionIds = options.value.map((o) => o.id)
}
/** 建、改、删出错：后端那句话（silent 请求才有；别的错接口那边已经弹过） */
const failText = (e: unknown) => (e instanceof SilentRequestError ? e.message : '')
const save = async () => {
  error.value = ''
  const name = form.name.trim()
  if (!name) return fail('请填名称')
  if (!typeOk(form.type)) return fail(form.type === GIFT ? '送酒的优惠，要岗位能赠送而且每班不限额才能建' : '你的岗位不能打折和减免')
  const tooDeep = `你最多优惠到 ${myFloor.value / 10} 折，建的优惠不能更低`
  const data: BarApi.Promo = { name, type: form.type, days: form.days, startTime: form.startTime || null, endTime: form.endTime || null }
  if (form.type === 1) {
    const n = Number(form.rateText)
    if (!/^\d(\.\d)?$/.test(form.rateText.trim()) || n < 1 || n > 9.9) return fail('几折填 1 到 9.9，比如 8 或 8.8')
    data.rate = Math.round(n * 10)
    // 打几折：折后就是原价的 rate%（只对某几款酒、某几个分类打也一样比）
    if (deeper(data.rate, 100)) return fail(tooDeep)
  } else if (form.type === 2) {
    const threshold = toFen(form.thresholdText)
    const reduce = toFen(form.reduceText)
    if (threshold <= 0 || reduce <= 0) return fail('满多少、减多少都要填')
    if (reduce >= threshold) return fail('减的要比满的少')
    if (deeper(threshold - reduce, threshold)) return fail(tooDeep)
    data.threshold = threshold
    data.reduce = reduce
  } else {
    if (!form.giftProductId) return fail('请选送哪款酒')
    if (giftGone.value) return fail('要送的酒已删除')
    data.giftProductId = form.giftProductId
  }
  if (form.type !== GIFT) {
    // 删掉的那几项照样发：后端只去掉原来就有的；一个不剩时报错，不会悄悄变成整单
    if (goneCount.value && !liveCount.value) return fail('选的分类和酒款都已删除')
    data.categoryIds = [...form.categoryIds]
    data.productIds = [...form.productIds]
  }
  if (!!form.startTime !== !!form.endTime) return fail('时段要么开始和结束都填，要么都不填')
  if (optionsReady.value) data.positionIds = [...form.positionIds]
  if (!form.id) data.enabled = form.enabled
  saving.value = true
  try {
    if (form.id) await BarApi.updatePromo({ ...data, id: form.id })
    else selectedId.value = await BarApi.createPromo(data)
    sheet.value = false
    await load()
  } catch (e) {
    fail(failText(e))
  } finally {
    saving.value = false
  }
}

// 删除要点两下：第一下变"确认删除"，3 秒不点自己恢复
const confirmDelete = ref(false)
let deleteTimer: ReturnType<typeof setTimeout> | undefined
function resetDelete() {
  confirmDelete.value = false
  clearTimeout(deleteTimer)
}
// 面板关了：删除的确认作废，添加酒款的面板跟着关
watch(sheet, (open) => {
  if (open) return
  resetDelete()
  picker.value = false
})
onBeforeUnmount(() => clearTimeout(deleteTimer))
const remove = async () => {
  if (!confirmDelete.value) {
    confirmDelete.value = true
    clearTimeout(deleteTimer)
    deleteTimer = setTimeout(() => (confirmDelete.value = false), 3000)
    return
  }
  resetDelete()
  error.value = ''
  saving.value = true
  try {
    await BarApi.deletePromo(form.id)
    sheet.value = false
    await load()
  } catch (e) {
    fail(failText(e))
  } finally {
    saving.value = false
  }
}
</script>

<template>
  <template v-if="on && allowed">
    <div class="head">
      <span class="head-title">优惠</span>
      <span class="mute">{{ list.length }} 条 · 启用 {{ enabledCount }}{{ monthTotal ? ' · 本月让利 ' + money(monthTotal) : '' }}</span>
      <span v-if="writable" class="head-right"><button type="button" class="btn btn-silver tap" @click="openSheet()">新增优惠</button></span>
    </div>

    <div v-if="ready" class="with-aside">
      <div class="tbl card" style="margin-top: 0">
        <div class="tr th" :style="COLS">
          <span>名称</span><span>方式</span><span>时段</span><template v-if="showStats"><span>本月使用</span><span>本月让利</span></template><span>启用</span>
        </div>
        <div v-for="p in list" :key="p.id" class="tr td pm-row tap" :class="{ 'is-sel': p.id === selectedId, 'is-stop': !p.enabled }" :style="COLS" @click="selectedId = p.id!">
          <span class="name">{{ p.name }}</span>
          <span class="pm-rule">
            <span>{{ p.ruleText }}</span>
            <span v-if="scopeLine(p)" class="pm-rule-sub" :title="scopeLine(p)">{{ scopeLine(p) }}</span>
          </span>
          <span>{{ p.timeText }}</span>
          <template v-if="showStats">
            <span>{{ p.monthCount ? times(p.monthCount) + ' 次' : '—' }}</span>
            <span v-if="p.monthAmount" class="money">{{ minus(p.monthAmount) }}<i>¥</i>{{ yuan(p.monthAmount) }}</span>
            <span v-else>—</span>
          </template>
          <span>
            <i
              class="pm-sw"
              :class="{ 'is-on': p.enabled, 'is-fixed': !rowEditable(p) }"
              role="switch"
              :aria-checked="!!p.enabled"
              :aria-disabled="!rowEditable(p)"
              :aria-label="p.name + '启用'"
              @click.stop="toggle(p)"
            ></i>
          </span>
        </div>
        <div v-if="!list.length" class="empty">还没有优惠。建几条常用的，店员结账时点一下就用上</div>
      </div>

      <aside v-if="current" class="aside card">
        <div style="display: flex; align-items: baseline; gap: 12px">
          <span class="pm-name">{{ current.name }}</span>
          <span class="mute">{{ current.enabled ? current.ruleText : '已停用' }}</span>
        </div>
        <!-- 本月没用过、没让利的写"—"，跟左边列表一样 -->
        <div v-if="current.monthCount != null" class="pm-stats">
          <div>
            <div class="pm-stat-num" :class="{ 'is-none': !current.monthCount }">{{ current.monthCount ? times(current.monthCount) : '—' }}</div>
            <div class="pm-stat-lab">本月使用</div>
          </div>
          <div>
            <div v-if="current.monthAmount" class="pm-stat-num">{{ minus(current.monthAmount) }}<i>¥</i>{{ yuan(current.monthAmount) }}</div>
            <div v-else class="pm-stat-num is-none">—</div>
            <div class="pm-stat-lab">本月让利</div>
          </div>
        </div>
        <div style="margin-top: 6px">
          <div class="frow">
            <span>方式</span><span>{{ current.ruleText }}{{ current.type === GIFT && goneText(current) && !current.ruleText?.includes('已删除') ? '（已删除）' : '' }}</span>
          </div>
          <div v-if="current.type !== GIFT" class="frow">
            <span>适用</span><span class="pm-clip" :title="scopeLabel(current)">{{ scopeLabel(current) }}</span>
          </div>
          <div class="frow"><span>时段</span><span>{{ current.timeText }}</span></div>
          <div class="frow"><span>适用岗位</span><span class="pm-clip" :title="current.positionText">{{ current.positionText || '—' }}</span></div>
          <div class="frow"><span>同单叠加</span><span>否</span></div>
        </div>
        <div v-if="rowEditable(current)" class="aside-foot">
          <button type="button" class="btn btn-ghost tap" @click="toggle(current)">{{ current.enabled ? '停用' : '启用' }}</button>
          <button type="button" class="btn btn-ghost tap" style="flex: 1" @click="openSheet(current)">编辑</button>
        </div>
      </aside>
    </div>

    <ShopSheet v-model="sheet" :title="form.id ? '编辑优惠' : '新增优惠'">
      <label class="field"><span>名称</span><input v-model="form.name" maxlength="12" placeholder="比如 欢乐时光" /></label>
      <div class="field">
        <span>方式</span>
        <div class="seg">
          <a
            v-for="t in TYPES"
            :key="t.value"
            class="chip"
            :class="{ 'is-on': form.type === t.value, tap: typeOk(t.value), 'pm-chip-off': !typeOk(t.value) }"
            :aria-disabled="!typeOk(t.value)"
            @click="pickType(t.value)"
            >{{ t.name }}</a
          >
        </div>
      </div>

      <label v-if="form.type === 1" class="field"><span>打几折</span><input v-model="form.rateText" maxlength="3" inputmode="decimal" :placeholder="ratePlaceholder" /></label>
      <div v-else-if="form.type === 2" class="row2">
        <label class="field"><span>满多少元</span><input v-model="form.thresholdText" maxlength="8" inputmode="decimal" placeholder="300" /></label>
        <label class="field"><span>减多少元</span><input v-model="form.reduceText" maxlength="8" inputmode="decimal" placeholder="30" /></label>
      </div>
      <label v-else class="field">
        <span>送哪款酒（1 杯，要先点在单上）</span>
        <select v-model="form.giftProductId">
          <option :value="0" disabled>请选</option>
          <!-- 送的酒删掉了：写"（已删除）"，存不进，要换一款 -->
          <option v-if="giftOption" :value="giftOption.id" disabled>{{ giftOption.name }}</option>
          <option v-for="p in products" :key="p.id" :value="p.id">{{ p.name }}</option>
        </select>
      </label>

      <!-- 适用（打折、满减）：分类多选，加上某几款酒；都不选就是整单。删掉的照样列着，点一下先拿掉 -->
      <div v-if="form.type !== GIFT" class="field">
        <span>适用（不选就是整单）</span>
        <div class="pm-sub">分类</div>
        <div class="seg pm-wrap">
          <a v-for="c in categories" :key="c.id" class="chip tap" :class="{ 'is-on': form.categoryIds.includes(c.id) }" @click="flip(form.categoryIds, c.id)">{{ c.name }}</a>
          <a v-for="id in goneCategoryIds" :key="'gone-' + id" class="chip tap pm-gone" :aria-label="(goneName(KIND_CATEGORY, id) || '分类') + '已删除，点一下拿掉'" @click="flip(form.categoryIds, id)">
            <s v-if="goneName(KIND_CATEGORY, id)">{{ goneName(KIND_CATEGORY, id) }}</s><span class="pm-tag">已删除</span>
          </a>
        </div>
        <div class="pm-sub">酒款</div>
        <div class="seg pm-wrap">
          <template v-for="id in form.productIds" :key="'p-' + id">
            <a v-if="goneProductIds.includes(id)" class="chip tap pm-gone" :aria-label="(goneName(KIND_PRODUCT, id) || '酒款') + '已删除，点一下拿掉'" @click="dropProduct(id)">
              <s v-if="goneName(KIND_PRODUCT, id)">{{ goneName(KIND_PRODUCT, id) }}</s><span class="pm-tag">已删除</span>
            </a>
            <a v-else class="chip is-on tap pm-picked" :aria-label="'去掉' + productName(id)" @click="dropProduct(id)">{{ productName(id) || '…' }}<i aria-hidden="true">✕</i></a>
          </template>
          <a class="chip tap pm-add" @click="openPicker">添加酒款</a>
        </div>
        <div v-if="goneCount" class="pm-note">{{ goneCount }} 个已删除，保存时去掉</div>
      </div>

      <div class="field">
        <span>星期（不选就是每天）</span>
        <div class="seg">
          <a v-for="d in DAYS" :key="d.value" class="chip tap pm-day" :class="{ 'is-on': form.days.includes(d.value) }" @click="flip(form.days, d.value)">{{ d.name }}</a>
        </div>
      </div>
      <div class="row2">
        <label class="field"><span>开始（不填就是全天）</span><input v-model="form.startTime" type="time" /></label>
        <label class="field"><span>结束</span><input v-model="form.endTime" type="time" /></label>
      </div>
      <div v-if="optionsReady" class="field">
        <span>适用岗位</span>
        <div class="seg pm-wrap" style="align-items: center">
          <template v-if="options.length">
            <a class="chip tap" :class="{ 'is-on': allPicked }" @click="pickAll">全部</a>
            <a v-for="o in options" :key="o.id" class="chip tap" :class="{ 'is-on': form.positionIds.includes(o.id) }" @click="flip(form.positionIds, o.id)">{{ o.name }}</a>
          </template>
          <span v-if="!form.positionIds.length" class="pm-only">仅店主</span>
        </div>
      </div>
      <!-- 新增时才有：先建好、先不用就选停用（改的时候用列表上的开关） -->
      <div v-if="!form.id" class="field">
        <span>状态</span>
        <div class="seg">
          <a class="chip tap" :class="{ 'is-on': form.enabled }" @click="form.enabled = true">启用</a>
          <a class="chip tap" :class="{ 'is-on': !form.enabled }" @click="form.enabled = false">停用</a>
        </div>
      </div>
      <div v-if="error" ref="errorEl" class="err" role="alert">{{ error }}</div>
      <template #foot>
        <button v-if="form.id" type="button" class="btn btn-ghost btn-danger tap" :disabled="saving" @click="remove">{{ confirmDelete ? '确认删除' : '删除' }}</button>
        <button type="button" class="btn btn-silver tap" style="flex: 1" :disabled="saving" @click="save">保存</button>
      </template>
    </ShopSheet>

    <!-- 添加酒款：搜酒名，点一款加一款（整个酒单），加过的不再列 -->
    <ShopSheet v-model="picker" title="添加酒款" :sub="catalogReady ? candidates.length + ' 款可选' : ''">
      <label class="field" style="margin-top: 14px"><input v-model="keyword" placeholder="搜酒名" aria-label="搜酒名" /></label>
      <div style="margin-top: 10px">
        <a v-for="p in candidates" :key="p.id" class="pm-pick tap" @click="addProduct(p)">
          <span class="name">{{ p.name }}</span>
          <span class="pm-pick-cat">{{ catName(p.categoryId) }}</span>
          <span class="money"><i>¥</i>{{ yuan(p.price) }}</span>
          <span class="pm-pick-add" aria-hidden="true">+</span>
        </a>
        <div v-if="!candidates.length && (catalogReady || catalogFailed)" class="empty">
          {{ keyword.trim() ? '没有找到' : catalogReady ? '酒单上的酒都加过了' : '加载失败' }}
        </div>
      </div>
      <template #foot>
        <button type="button" class="btn btn-silver tap" style="flex: 1" @click="picker = false">好了</button>
      </template>
    </ShopSheet>
  </template>
  <div v-else-if="ready || me.shopId" class="empty" style="padding-top: 120px">{{ on ? '没有建优惠的权限' : '这家店还没开通预设优惠' }}</div>
</template>

<style lang="scss" scoped>
.pm-row {
  cursor: pointer;
  &.is-sel {
    background: rgba(255, 255, 255, 0.06);
    box-shadow: inset 2px 0 0 #f3f3f5;
  }
  &.is-stop .name {
    opacity: 0.45;
  }
}
// 列表的"方式"：上面是方式，下面一行小字是适用范围（整单的不写）
.pm-rule {
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
  padding-right: 12px;
}
.pm-rule-sub {
  font-size: 12px;
  color: var(--mute);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.pm-name {
  font-family: var(--serif);
  font-size: 30px;
  font-weight: 600;
  color: #fff;
}
.pm-stats {
  margin-top: 20px;
  padding: 18px 0;
  border-top: 0.5px solid var(--hair);
  border-bottom: 0.5px solid var(--hair);
  display: flex;
  gap: 44px;
}
.pm-stat-num {
  font-family: var(--serif);
  font-size: 30px;
  line-height: 36px;
  font-weight: 600;
  color: #fff;
  i {
    font-style: normal;
    font-size: 16px;
    margin-right: 3px;
  }
  /* 本月没用过：写"—"，淡一点 */
  &.is-none {
    color: var(--mute);
  }
}
.pm-stat-lab {
  margin-top: 2px;
  font-size: 12px;
  color: var(--mute);
}
.pm-day {
  padding: 0;
  width: 38px;
  justify-content: center;
}
// 适用岗位、适用范围写得长的，一行放不下就省略，鼠标放上去看全
.pm-clip {
  max-width: 220px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
// 建不了的方式：灰着点不了
.chip.pm-chip-off {
  opacity: 0.35;
  cursor: default;
}
.pm-only {
  font-size: 13px;
  color: var(--mute);
}
// 一排胶囊放不下就换行
.pm-wrap {
  flex-wrap: wrap;
}
// "适用"里的小标题：分类、酒款
.pm-sub {
  margin-top: 12px;
  font-size: 12px;
  color: var(--txt2);
}
// 选着的酒款：亮着，后面一个小叉，点一下去掉
.pm-picked i {
  margin-left: 7px;
  font-style: normal;
  font-size: 11px;
  font-weight: 400;
  opacity: 0.55;
}
// 添加酒款：虚线框
.chip.pm-add {
  border-style: dashed;
  border-color: rgba(255, 255, 255, 0.3);
  color: var(--txt);
}
// 酒单上已删掉的分类、酒款：名字划线，后面一个中性的小标签
.chip.pm-gone {
  border-style: dashed;
  color: var(--mute);
  s {
    text-decoration: line-through;
  }
}
.pm-tag {
  margin-left: 6px;
  height: 16px;
  padding: 0 5px;
  border-radius: 8px;
  background: rgba(255, 255, 255, 0.09);
  font-size: 10px;
  line-height: 16px;
  color: var(--txt2);
}
.pm-gone .pm-tag:first-child {
  margin-left: 0;
}
.pm-note {
  margin-top: 10px;
  font-size: 12px;
  color: var(--mute);
}
// 添加酒款面板的一行：酒名、分类、售价、加号
.pm-pick {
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
.pm-pick-cat {
  flex: none;
  max-width: 84px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 12px;
  color: var(--mute);
}
.pm-pick-add {
  flex: none;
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
// 开关：开着是银色，关着是空的（跟员工页的岗位权限开关一个样子）；灰着的是改不了的
.pm-sw {
  display: inline-block;
  position: relative;
  width: 40px;
  height: 24px;
  border-radius: 12px;
  background: rgba(255, 255, 255, 0.1);
  border: 0.5px solid rgba(255, 255, 255, 0.14);
  cursor: pointer;
  vertical-align: middle;
  transition: background-color 0.18s ease;
  &::after {
    content: '';
    position: absolute;
    left: 2px;
    top: 2px;
    width: 19px;
    height: 19px;
    border-radius: 10px;
    background: #85858c;
    transition:
      transform 0.18s ease,
      background-color 0.18s ease;
  }
  &.is-on {
    background: linear-gradient(180deg, #fcfcfd 0%, #c4c6cd 100%);
    border-color: transparent;
    &::after {
      transform: translateX(16px);
      background: #0b0b0c;
    }
  }
  &.is-fixed {
    cursor: default;
    opacity: 0.45;
  }
}
</style>
