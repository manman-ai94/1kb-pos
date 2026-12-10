<!--
  店铺后台 · 酒单页里"团购"那一类（整改 C）。团购项目单独一张表，不跟酒水混在一起：
  - 套餐：平台上卖的"双人特调 99 元"，到店换几杯酒。内容一行一组：固定的一款（可以指定规格，比如"整瓶"；不选就是默认规格），
    或者几款里任选几杯（任选的按默认规格）。
  - 代金券："58 代 100"，客人花 58（售价）买、到店抵 100（券面）。
  每一条只属于一个平台（美团或抖音）；类型建好以后不能改。
  状态：停用的点一下就启用；启用的要点两下才停用（第一下变"停用后选不到 · 确认"，3 秒不点自己恢复），停用了点单页、结账面板里都选不到。
  删除也要点两下。能不能改跟酒单同一个判断（canEdit：不是平台进店，而且是店主或开了"后台管理"），不能改的人看到的是只读的表。
  顶上那行字和"新增团购项目"按钮在酒单页（index.vue）上：这里把条数、启用几条和 openNew 交出去。
  原价：表里用后端按酒单现在的价算好的（listMin、listMax）；编辑面板里照填着的内容现算，算法一样：
  固定的加起来，任选的取最低到最高；每款按选的规格加价，没选的按默认规格（每组第一个不加价的，没有就第一个）。
  填错的提示用后端回的那一句。页面自己的类名都带 gp- 前缀，免得跟底座的全局样式撞。
-->
<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import * as BarApi from '@/api/bar'
import { SilentRequestError } from '@/config/axios/service'
import ShopSheet from '../components/ShopSheet.vue'

defineOptions({ name: 'ShopGrouponPanel' })

const props = defineProps<{
  /** 能不能建、改、停用、删 */
  canEdit: boolean
  /** 搜索框里的字：按名字筛 */
  keyword: string
  /** 酒单上的酒：选酒的下拉、规格、原价都从这里取 */
  products: BarApi.Product[]
  categories: BarApi.Category[]
}>()

const PLATFORM = BarApi.GROUPON_PLATFORM
const TYPE = BarApi.GROUPON_TYPE
const SET = 1
const VOUCHER = 2
const PAGE_SIZE = 8
const COLS = 'grid-template-columns: 1.5fr 0.6fr 0.7fr 2.1fr 1fr 1.3fr 0.6fr'
/** 套餐最多几组、每组最多几杯、任选一组最多几款（跟后端一样） */
const LINE_MAX = 10
const QTY_MAX = 20
const PICK_MAX = 20

// ---------- 列表 ----------
const list = ref<BarApi.Groupon[]>([])
const loaded = ref(false)
const load = async () => {
  list.value = await BarApi.getGrouponList()
  loaded.value = true
}
onMounted(load)

const page = ref(1)
const filtered = computed(() => {
  const k = props.keyword.trim()
  return k ? list.value.filter((g) => g.name.includes(k)) : list.value
})
const pages = computed(() => Math.max(1, Math.ceil(filtered.value.length / PAGE_SIZE)))
const rows = computed(() => filtered.value.slice((page.value - 1) * PAGE_SIZE, page.value * PAGE_SIZE))
watch(
  () => props.keyword,
  () => (page.value = 1)
)
const total = computed(() => list.value.length)
const enabledCount = computed(() => list.value.filter((g) => g.enabled).length)

// "分"换成界面上的"元"：整数不带小数点，其余保留两位。
// bare 给编辑框用（不加逗号，加了保存时认不出来）；表格、"原价"、"x 代 y" 这些显示的用 yuan，千位加逗号写成 ¥1,280（跟酒单页、后台别的页一样，2026-12-02）
const bare = (fen: number) => (fen % 100 === 0 ? String(fen / 100) : (fen / 100).toFixed(2))
const yuan = (fen: number) => {
  const [a, b] = bare(fen).split('.')
  return a.replace(/\B(?=(\d{3})+(?!\d))/g, ',') + (b ? '.' + b : '')
}
/** 输入框里填的元换成分：填得不对回 -1 */
const toFen = (text: string) => (/^\d{1,6}(\.\d{1,2})?$/.test(text.trim()) ? Math.round(Number(text.trim()) * 100) : -1)

// ---------- 酒单上的酒 ----------
const byId = computed(() => new Map(props.products.map((p) => [p.id!, p])))
/** 选酒的下拉按分类分组；分类找不到的放最后 */
const productGroups = computed(() => {
  const known = new Set(props.categories.map((c) => c.id))
  const groups = props.categories
    .map((c) => ({ name: c.name, items: props.products.filter((p) => p.categoryId === c.id) }))
    .filter((g) => g.items.length)
  const rest = props.products.filter((p) => !known.has(p.categoryId))
  if (rest.length) groups.push({ name: '其他', items: rest })
  return groups
})
/** 任选那一组"加一款"的下拉：已经在这一组里的不再列 */
const groupsExcept = (ids: number[]) =>
  productGroups.value.map((g) => ({ name: g.name, items: g.items.filter((p) => !ids.includes(p.id!)) })).filter((g) => g.items.length)
const STATUS_TAG = ['', '（沽清）', '（下架）']
const optLabel = (p: BarApi.Product) => p.name + (STATUS_TAG[p.status] || '')
/** 保存时的酒名：酒单上找不到这款酒时照这个显示 */
const savedNames = ref<Record<number, string>>({})
const nameOf = (id: number) => byId.value.get(id)?.name ?? savedNames.value[id] ?? '已删除'

// ---------- 原价 ----------
/** 算原价用的一组：几杯、哪几款、固定的那一款选的规格（规格组名 → 选项名，空的是默认） */
interface PriceLine {
  pick: boolean
  qty: number
  ids: number[]
  specs: Record<string, string>
}
/** 一款酒一杯多少钱：酒单价加上规格的加价；没选的组按默认规格（第一个不加价的，没有就第一个） */
const unitOf = (p: BarApi.Product, specs: Record<string, string>) => {
  let unit = p.price
  for (const g of p.specs || []) {
    if (!g.options?.length) continue
    const want = specs[g.name]
    const o = (want ? g.options.find((x) => x.name === want) : undefined) ?? g.options.find((x) => !x.priceDelta) ?? g.options[0]
    unit += o.priceDelta || 0
  }
  return unit
}
/** 原价：固定的加起来，任选的取最低到最高。有一组没选酒、或者酒单上找不到，就不算 */
const rangeOf = (lines: PriceLine[]): [number, number] | null => {
  if (!lines.length) return null
  let min = 0
  let max = 0
  for (const l of lines) {
    const units: number[] = []
    for (const id of l.ids) {
      const p = byId.value.get(id)
      if (!p) return null
      units.push(unitOf(p, l.pick ? {} : l.specs))
    }
    if (!units.length) return null
    min += l.qty * Math.min(...units)
    max += l.qty * Math.max(...units)
  }
  return [min, max]
}
const rangeText = ([min, max]: [number, number]) => (min === max ? `原价 ¥${yuan(min)}` : `原价 ¥${yuan(min)}–${yuan(max)}`)
const specMap = (specs?: BarApi.GrouponSpecPick[]) => Object.fromEntries((specs || []).map((s) => [s.group, s.option]))
/** 表里的原价：后端回了就用后端的；没回就照酒单现在的价自己算 */
const listText = (g: BarApi.Groupon) => {
  if (g.type !== SET) return ''
  const r: [number, number] | null =
    g.listMin != null && g.listMax != null
      ? [g.listMin, g.listMax]
      : rangeOf((g.contents || []).map((l) => ({ pick: l.productIds.length > 1, qty: l.qty, ids: l.productIds, specs: specMap(l.specs) })))
  return r ? rangeText(r) : ''
}
/** 内容：后端回的摘要（"金汤力 · 莫吉托 · 盐烤坚果""麦卡伦 12 年 整瓶 · 任选 2 杯""58 代 100"）；没回就照同样的样子自己拼 */
const contentText = (g: BarApi.Groupon) => {
  if (g.text) return g.text
  if (g.type === VOUCHER) return `${yuan(g.price)} 代 ${yuan(g.face || 0)}`
  return (g.contents || [])
    .map((l) => {
      if (l.productIds.length > 1) return `任选 ${l.qty} 杯`
      const name = l.names?.[0] ?? byId.value.get(l.productIds[0])?.name ?? ''
      const specs = (l.specs || []).map((s) => ' ' + s.option).join('')
      return name + specs + (l.qty > 1 ? ` × ${l.qty}` : '')
    })
    .join(' · ')
}

// ---------- 启用、停用：停用要点两下 ----------
const stopId = ref(0)
let stopTimer: ReturnType<typeof setTimeout> | undefined
const resetStop = () => {
  stopId.value = 0
  clearTimeout(stopTimer)
}
const clickState = async (g: BarApi.Groupon) => {
  if (!props.canEdit || !g.id) return
  if (g.enabled && stopId.value !== g.id) {
    stopId.value = g.id
    clearTimeout(stopTimer)
    stopTimer = setTimeout(() => (stopId.value = 0), 3000)
    return
  }
  resetStop()
  const next = !g.enabled
  g.enabled = next
  try {
    await BarApi.updateGrouponEnabled(g.id, next)
  } catch {
    g.enabled = !next // 接口那边已经弹过错，这里恢复原样
  }
}

// ---------- 新增、编辑 ----------
/** 编辑面板里的一组 */
interface EditLine {
  key: number
  /** 假：固定的一款；真：几款里任选 qty 杯 */
  pick: boolean
  qty: number
  /** 固定的那一款，0 是还没选 */
  productId: number
  /** 任选的几款 */
  ids: number[]
  /** 固定的那一款指定的规格：规格组名 → 选项名，空的是默认 */
  specs: Record<string, string>
}
let lineSeq = 0
const newLine = (): EditLine => ({ key: ++lineSeq, pick: false, qty: 1, productId: 0, ids: [], specs: {} })
/** 这款酒的每个规格组先放一个空的（默认），下拉才认得出选的是"默认" */
const blankSpecs = (productId: number): Record<string, string> =>
  Object.fromEntries((byId.value.get(productId)?.specs || []).filter((g) => g.options?.length).map((g) => [g.name, '']))

const sheet = ref(false)
const saving = ref(false)
const error = ref('')
// 套餐的内容一长，面板要往下翻；出错时把那一行红字翻到看得见的地方。
// 同步触发：保存时先清空再写上同一句，合在一拍里看会当成没变，就不翻了
const errorEl = ref<HTMLElement>()
watch(
  error,
  (text) => {
    if (text) nextTick(() => errorEl.value?.scrollIntoView({ block: 'nearest' }))
  },
  { flush: 'sync' }
)
const form = reactive({
  id: 0,
  platform: 1,
  type: SET,
  name: '',
  priceText: '',
  faceText: '',
  enabled: true,
  sort: 0,
  lines: [] as EditLine[]
})

// 删除要点两下：第一下变"确认删除"，3 秒不点自己恢复
const confirmDelete = ref(false)
let deleteTimer: ReturnType<typeof setTimeout> | undefined
const resetDelete = () => {
  confirmDelete.value = false
  clearTimeout(deleteTimer)
}
watch(sheet, (open) => !open && resetDelete())
onBeforeUnmount(() => {
  clearTimeout(stopTimer)
  clearTimeout(deleteTimer)
})

const openNew = () => {
  if (!props.canEdit) return
  Object.assign(form, { id: 0, platform: 1, type: SET, name: '', priceText: '', faceText: '', enabled: true, sort: 0, lines: [newLine()] })
  savedNames.value = {}
  error.value = ''
  resetDelete()
  sheet.value = true
}
const plain = (fen?: number | null) => (fen == null ? '' : bare(fen))
const openEdit = (g: BarApi.Groupon) => {
  if (!props.canEdit || !g.id) return
  const names: Record<number, string> = {}
  const lines = (g.contents || []).map((l): EditLine => {
    l.productIds.forEach((id, i) => {
      if (l.names?.[i]) names[id] = l.names[i]
    })
    const pick = l.productIds.length > 1
    const first = l.productIds[0] || 0
    return {
      key: ++lineSeq,
      pick,
      qty: l.qty,
      productId: pick ? 0 : first,
      ids: pick ? [...l.productIds] : [],
      // 存着的规格盖在默认上面；这款酒已经没有的组、没有的选项也留着，让人看见（下拉里写"已没有"），保存时后端会拦
      specs: pick ? {} : { ...blankSpecs(first), ...specMap(l.specs) }
    }
  })
  Object.assign(form, {
    id: g.id,
    platform: g.platform,
    type: g.type,
    name: g.name,
    priceText: plain(g.price),
    faceText: plain(g.face),
    enabled: g.enabled !== false,
    sort: g.sort ?? 0,
    lines: lines.length || g.type !== SET ? lines : [newLine()]
  })
  savedNames.value = names
  error.value = ''
  resetDelete()
  sheet.value = true
}
/** 类型只有新建时能选，建好以后不能改 */
const pickType = (t: number) => {
  if (form.id) return
  form.type = t
  if (t === SET && !form.lines.length) form.lines.push(newLine())
}

// ---------- 套餐的内容 ----------
const setPick = (l: EditLine, pick: boolean) => {
  if (l.pick === pick) return
  if (pick) {
    l.ids = l.productId ? [l.productId] : []
    l.specs = {} // 任选的组不能指定规格
  } else {
    l.productId = l.ids[0] || 0
    l.specs = blankSpecs(l.productId)
  }
  l.pick = pick
}
const stepQty = (l: EditLine, d: number) => {
  l.qty = Math.max(1, Math.min(QTY_MAX, l.qty + d))
}
/** 换了一款酒：规格回到默认（规格是那款酒自己的） */
const resetSpecs = (l: EditLine) => {
  l.specs = blankSpecs(l.productId)
}
/** 固定的那一款要出几个规格下拉：这款酒现在的规格组，加上存着的、这款酒已经没有的组 */
const specGroups = (l: EditLine) => {
  const groups = (byId.value.get(l.productId)?.specs || []).filter((g) => g.options?.length).map((g) => ({ name: g.name, options: g.options.map((o) => o.name) }))
  for (const name of Object.keys(l.specs)) {
    if (l.specs[name] && !groups.some((g) => g.name === name)) groups.push({ name, options: [] })
  }
  return groups
}
const addPick = (l: EditLine, e: Event) => {
  const el = e.target as HTMLSelectElement
  const id = Number(el.value)
  el.value = ''
  if (id && !l.ids.includes(id) && l.ids.length < PICK_MAX) l.ids.push(id)
}
const dropPick = (l: EditLine, id: number) => {
  l.ids = l.ids.filter((x) => x !== id)
}
const addLine = () => {
  if (form.lines.length < LINE_MAX) form.lines.push(newLine())
}
const dropLine = (l: EditLine) => {
  if (form.lines.length > 1) form.lines = form.lines.filter((x) => x !== l)
}
/** 编辑面板里的原价：照填着的内容现算 */
const editRange = computed(() =>
  form.type === SET
    ? rangeOf(form.lines.map((l) => ({ pick: l.pick, qty: l.qty, ids: l.pick ? l.ids : l.productId ? [l.productId] : [], specs: l.specs })))
    : null
)
/** 代金券的预览："58 代 100" */
const voucherPreview = computed(() => {
  const price = toFen(form.priceText)
  const face = toFen(form.faceText)
  return price > 0 && face > 0 ? `${yuan(price)} 代 ${yuan(face)}` : ''
})

/** 后端的错要显示在面板里的那句话（接口不弹框时才有；弹过框的这里不再写一遍） */
const failText = (e: unknown) => (e instanceof SilentRequestError ? e.message : '')
const save = async () => {
  error.value = ''
  const name = form.name.trim()
  if (!name) return (error.value = '请填名称')
  const isSet = form.type === SET
  const priceName = isSet ? '团购价' : '售价'
  const price = toFen(form.priceText)
  if (price < 0) return (error.value = `${priceName}填数字，最多两位小数`)
  if (price === 0) return (error.value = `${priceName}要大于 0`)
  const data: BarApi.GrouponSave = { platform: form.platform, type: form.type, name, price, enabled: form.enabled, sort: form.sort }
  if (isSet) {
    if (!form.lines.length) return (error.value = '套餐里至少要有一组酒')
    for (const [i, l] of form.lines.entries()) {
      if (!l.pick && !l.productId) return (error.value = `第 ${i + 1} 组没选酒`)
      if (l.pick && l.ids.length < 2) return (error.value = `第 ${i + 1} 组任选至少两款`)
    }
    data.contents = form.lines.map((l) => {
      if (l.pick) return { qty: l.qty, productIds: [...l.ids] }
      const specs = Object.entries(l.specs)
        .filter(([, option]) => option)
        .map(([group, option]) => ({ group, option }))
      return specs.length ? { qty: l.qty, productIds: [l.productId], specs } : { qty: l.qty, productIds: [l.productId] }
    })
  } else {
    const face = toFen(form.faceText)
    if (face < 0) return (error.value = '券面填数字，最多两位小数')
    if (face < price) return (error.value = '券面不能比售价低')
    data.face = face
  }
  saving.value = true
  try {
    if (form.id) await BarApi.updateGroupon({ ...data, id: form.id })
    else await BarApi.createGroupon(data)
    sheet.value = false
    await load()
  } catch (e) {
    error.value = failText(e)
  } finally {
    saving.value = false
  }
}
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
    await BarApi.deleteGroupon(form.id)
    sheet.value = false
    await load()
    if (page.value > pages.value) page.value = pages.value
  } catch (e) {
    error.value = failText(e)
  } finally {
    saving.value = false
  }
}

defineExpose({ openNew, total, enabledCount })
</script>

<template>
  <div class="tbl card">
    <div class="tr th" :style="COLS"><span>项目</span><span>平台</span><span>类型</span><span>内容</span><span>价格</span><span>状态</span><span>{{ canEdit ? '操作' : '' }}</span></div>
    <div v-for="g in rows" :key="g.id" class="tr td" :class="{ 'gp-stop': !g.enabled }" :style="COLS">
      <span class="name gp-clip" :title="g.name">{{ g.name }}</span>
      <span>{{ PLATFORM[g.platform] }}</span>
      <span>{{ TYPE[g.type] }}</span>
      <span class="gp-clip" :title="contentText(g)">{{ contentText(g) }}</span>
      <span class="gp-price">
        <span class="money"><i>¥</i>{{ yuan(g.price) }}</span>
        <span v-if="listText(g)" class="gp-sub">{{ listText(g) }}</span>
      </span>
      <a class="state" :class="{ tap: canEdit, 'is-red': stopId === g.id }" :style="canEdit ? '' : 'cursor: default'" @click="clickState(g)">
        <span class="dot" :class="stopId === g.id ? 'red' : g.enabled ? 'green' : ''"></span>{{ stopId === g.id ? '停用后选不到 · 确认' : g.enabled ? '启用' : '停用' }}
      </a>
      <span><a v-if="canEdit" class="link tap" @click="openEdit(g)">编辑</a></span>
    </div>
    <div v-if="loaded && !rows.length" class="empty">暂无团购项目</div>
    <div v-if="filtered.length > PAGE_SIZE" class="pager">
      <span>第 {{ page }} / {{ pages }} 页</span>
      <span class="pager-nums">
        <a class="pg tap" :class="{ 'is-off': page === 1 }" @click="page > 1 && page--">‹</a>
        <a v-for="n in pages" :key="n" class="pg tap" :class="{ 'is-on': n === page }" @click="page = n">{{ n }}</a>
        <a class="pg tap" :class="{ 'is-off': page === pages }" @click="page < pages && page++">›</a>
      </span>
    </div>
  </div>

  <ShopSheet v-model="sheet" :title="form.id ? '编辑团购项目' : '新增团购项目'">
    <div class="field">
      <span>平台</span>
      <div class="seg">
        <a v-for="p in [1, 2]" :key="p" class="chip tap" :class="{ 'is-on': form.platform === p }" @click="form.platform = p">{{ PLATFORM[p] }}</a>
      </div>
    </div>
    <div class="field">
      <span>类型</span>
      <div class="seg">
        <a
          v-for="t in [SET, VOUCHER]"
          :key="t"
          class="chip"
          :class="{ 'is-on': form.type === t, tap: !form.id, 'gp-chip-off': !!form.id && form.type !== t }"
          :aria-disabled="!!form.id"
          @click="pickType(t)"
          >{{ TYPE[t] }}</a
        >
      </div>
    </div>
    <label class="field"><span>名称</span><input v-model="form.name" maxlength="16" :placeholder="form.type === SET ? '双人特调' : '100 元代金券'" /></label>

    <template v-if="form.type === SET">
      <label class="field"><span>团购价（元）</span><input v-model="form.priceText" inputmode="decimal" maxlength="9" placeholder="99" /></label>
      <div class="field">
        <span>内容</span>
        <div v-for="(l, i) in form.lines" :key="l.key" class="gp-line">
          <div class="gp-line-head">
            <span class="gp-seg" role="group" :aria-label="'第 ' + (i + 1) + ' 组'">
              <a class="tap" :class="{ 'is-on': !l.pick }" @click="setPick(l, false)">固定</a>
              <a class="tap" :class="{ 'is-on': l.pick }" @click="setPick(l, true)">任选</a>
            </span>
            <span class="gp-qty">
              <a class="gp-step tap" :class="{ 'is-off': l.qty <= 1 }" aria-label="少一杯" @click="stepQty(l, -1)">−</a>
              <span class="gp-qty-num">× {{ l.qty }}</span>
              <a class="gp-step tap" :class="{ 'is-off': l.qty >= QTY_MAX }" aria-label="多一杯" @click="stepQty(l, 1)">+</a>
            </span>
            <a v-if="form.lines.length > 1" class="gp-del tap" aria-label="删掉这一组" @click="dropLine(l)">✕</a>
          </div>
          <template v-if="!l.pick">
            <select v-model="l.productId" class="gp-sel" aria-label="选酒" @change="resetSpecs(l)">
              <option :value="0" disabled>选酒</option>
              <optgroup v-for="grp in productGroups" :key="grp.name" :label="grp.name">
                <option v-for="p in grp.items" :key="p.id" :value="p.id">{{ optLabel(p) }}</option>
              </optgroup>
              <option v-if="l.productId && !byId.has(l.productId)" :value="l.productId" disabled>{{ nameOf(l.productId) }}</option>
            </select>
            <div v-if="specGroups(l).length" class="gp-specs">
              <select v-for="sg in specGroups(l)" :key="sg.name" v-model="l.specs[sg.name]" class="gp-sel" :aria-label="sg.name">
                <option value="">{{ sg.name }} · 默认</option>
                <option v-for="o in sg.options" :key="o" :value="o">{{ o }}</option>
                <option v-if="l.specs[sg.name] && !sg.options.includes(l.specs[sg.name])" :value="l.specs[sg.name]" disabled>{{ l.specs[sg.name] }}（已没有）</option>
              </select>
            </div>
          </template>
          <template v-else>
            <div v-if="l.ids.length" class="gp-pills">
              <span v-for="id in l.ids" :key="id" class="gp-pill"
                >{{ nameOf(id) }}<a class="tap" :aria-label="'去掉' + nameOf(id)" @click="dropPick(l, id)">✕</a></span
              >
            </div>
            <select v-if="l.ids.length < PICK_MAX" class="gp-sel" aria-label="加一款" @change="addPick(l, $event)">
              <option value="">加一款</option>
              <optgroup v-for="grp in groupsExcept(l.ids)" :key="grp.name" :label="grp.name">
                <option v-for="p in grp.items" :key="p.id" :value="p.id">{{ optLabel(p) }}</option>
              </optgroup>
            </select>
          </template>
        </div>
        <a v-if="form.lines.length < LINE_MAX" class="gp-add-line tap" @click="addLine">加一组</a>
        <div v-if="editRange" class="gp-list">{{ rangeText(editRange) }}</div>
      </div>
    </template>
    <template v-else>
      <div class="row2">
        <label class="field"><span>售价（元）</span><input v-model="form.priceText" inputmode="decimal" maxlength="9" placeholder="58" /></label>
        <label class="field"><span>券面（元）</span><input v-model="form.faceText" inputmode="decimal" maxlength="9" placeholder="100" /></label>
      </div>
      <div v-if="voucherPreview" class="gp-preview">{{ voucherPreview }}</div>
    </template>

    <div class="field">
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
</template>

<style lang="scss" scoped>
.gp-clip {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
// 停用的：名字淡一点
.gp-stop .name {
  opacity: 0.45;
}
// 价格那一格：上面是团购价或售价，下面一行小字是原价
.gp-price {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.gp-sub {
  font-size: 11px;
  color: var(--mute);
  white-space: nowrap;
}
// 编辑时类型改不了：没选的那一个灰着
.chip.gp-chip-off {
  opacity: 0.35;
  cursor: default;
}
// 套餐里的一组
.gp-line {
  margin-top: 10px;
  padding: 12px;
  border-radius: 14px;
  background: rgba(255, 255, 255, 0.03);
  border: 0.5px solid rgba(255, 255, 255, 0.12);
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.gp-line-head {
  display: flex;
  align-items: center;
  gap: 10px;
}
// 固定 | 任选
.gp-seg {
  display: inline-flex;
  height: 30px;
  padding: 2px;
  border-radius: 15px;
  background: rgba(255, 255, 255, 0.05);
  border: 0.5px solid rgba(255, 255, 255, 0.14);
  a {
    padding: 0 12px;
    border-radius: 13px;
    display: flex;
    align-items: center;
    font-size: 13px;
    color: var(--txt2);
    user-select: none;
  }
  a.is-on {
    background: linear-gradient(180deg, #fcfcfd 0%, #c4c6cd 100%);
    color: #0b0b0c;
    font-weight: 600;
  }
}
.gp-qty {
  margin-left: auto;
  display: inline-flex;
  align-items: center;
  gap: 8px;
}
.gp-qty-num {
  min-width: 34px;
  text-align: center;
  font-size: 14px;
  color: var(--txt);
  font-variant-numeric: tabular-nums;
}
.gp-step {
  width: 28px;
  height: 28px;
  border-radius: 14px;
  border: 1px solid rgba(255, 255, 255, 0.24);
  background: rgba(255, 255, 255, 0.05);
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 16px;
  color: var(--txt);
  user-select: none;
  &.is-off {
    opacity: 0.3;
    cursor: default;
  }
}
.gp-del {
  width: 28px;
  height: 28px;
  border-radius: 14px;
  background: rgba(255, 255, 255, 0.07);
  border: 0.5px solid var(--hair);
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 12px;
  color: var(--mute);
}
// 组里的下拉：比表单的输入框矮一点（选择器写两层，盖过 .field select）
.gp-line .gp-sel {
  width: 100%;
  height: 40px;
  margin: 0;
  padding: 0 12px;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.05);
  border: 0.5px solid rgba(255, 255, 255, 0.14);
  font-size: 14px;
  color: var(--txt);
  font-family: inherit;
  outline: none;
  appearance: none;
  -webkit-appearance: none;
  &:focus {
    border-color: rgba(255, 255, 255, 0.5);
  }
  option,
  optgroup {
    background: #1e1e21;
    color: var(--txt);
  }
}
.gp-specs {
  display: flex;
  gap: 8px;
  > * {
    flex: 1;
    min-width: 0;
  }
}
// 任选里已经加的几款：小胶囊，带 ✕
.gp-pills {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.gp-pill {
  height: 30px;
  padding: 0 6px 0 12px;
  border-radius: 15px;
  display: inline-flex;
  align-items: center;
  gap: 4px;
  background: rgba(255, 255, 255, 0.06);
  border: 0.5px solid rgba(255, 255, 255, 0.16);
  font-size: 13px;
  color: var(--txt);
  a {
    width: 20px;
    height: 20px;
    border-radius: 10px;
    display: flex;
    align-items: center;
    justify-content: center;
    font-size: 10px;
    color: var(--mute);
  }
}
.gp-add-line {
  margin-top: 10px;
  height: 40px;
  border-radius: 12px;
  border: 1px dashed rgba(255, 255, 255, 0.24);
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 14px;
  color: var(--txt2);
}
.gp-list {
  margin-top: 10px;
  font-size: 13px;
  color: var(--mute);
}
.gp-preview {
  margin-top: 12px;
  font-family: var(--serif);
  font-size: 18px;
  font-weight: 600;
  color: #fff;
}
</style>
