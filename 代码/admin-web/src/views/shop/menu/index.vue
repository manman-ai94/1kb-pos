<!--
  店铺后台 · 酒单：照定稿做。店主和岗位开了"后台管理"的人能新增、编辑、沽清、加分类；平台进店只能看。
  （店员在商家端的沽清页里也能沽清，那边只在在售和沽清之间切；这里的状态还能改成下架。）
  分类那一排最后（"＋"后面）是"团购"（整改 C）：团购项目单独一张表，选了它，顶上那行字换成团购的条数，
  右边按钮换成"新增团购项目"，下面的表换成 GrouponPanel；能不能改跟酒单同一个判断。
  酒单上删一款在团购套餐里的酒，后端会拦住并说出是哪个套餐。
  整个酒单一次取完（2026-12-01 小事 4：原来只取第一页，后台接口一页最多 200 款，超过的店后面的看不到、搜不到）；
  一页还是 8 款，页数多了页码只列头尾和当前页前后（照定稿的"‹ 1 2 3 … 6 ›"）。
-->
<script setup lang="ts">
import { computed, inject, onMounted, reactive, ref, type Ref } from 'vue'
import * as BarApi from '@/api/bar'
import { canEdit as canEditOn } from '../guard'
import ShopSheet from '../components/ShopSheet.vue'
import GrouponPanel from './GrouponPanel.vue'

defineOptions({ name: 'ShopMenu' })

const me = inject<Ref<BarApi.Me>>('shopMe')!
/** 能改酒单：不是平台进店，而且是店主或开了"后台管理"（跟门禁同一个算法） */
const canEdit = computed(() => canEditOn(me.value, 'admin'))
const categories = ref<BarApi.Category[]>([])
const products = ref<BarApi.Product[]>([])
/** 分类那一排"团购"：选了它下面换成团购项目的表 */
const GROUPON = -1
const activeCat = ref(0) // 0 表示全部，GROUPON 表示团购
const isGroupon = computed(() => activeCat.value === GROUPON)
/** 团购那张表：顶上的条数和"新增团购项目"从它那里取 */
const gp = ref<InstanceType<typeof GrouponPanel>>()
const keyword = ref('')
const page = ref(1)
const PAGE_SIZE = 8
const COLS = 'grid-template-columns: 2.4fr 1fr 1.6fr 0.9fr 1fr 0.8fr'
const STATUS = ['在售', '沽清', '下架']

// 分类和整个酒单（含沽清、下架的）。加了、改了、删了以后都重取；
// 几次重取同时在路上（整个酒单要一页一页取，慢一点）时只认最后发出去的那一次，先发的晚回来不能盖掉后发的
let loadSeq = 0
const load = async () => {
  const mine = ++loadSeq
  const [cats, list] = await Promise.all([BarApi.getCategoryList(), BarApi.getAllProducts()])
  if (mine !== loadSeq) return
  categories.value = cats
  products.value = list
}
onMounted(load)

const catName = (id: number) => categories.value.find((c) => c.id === id)?.name || ''
const filtered = computed(() =>
  products.value.filter((p) => (!activeCat.value || p.categoryId === activeCat.value) && (!keyword.value.trim() || p.name.includes(keyword.value.trim())))
)
const pages = computed(() => Math.max(1, Math.ceil(filtered.value.length / PAGE_SIZE)))
const rows = computed(() => filtered.value.slice((page.value - 1) * PAGE_SIZE, page.value * PAGE_SIZE))
/**
 * 页码那一排：7 页以内全列；多了一共列 7 格：头一页、末一页、当前页和它前后各一页，隔开的地方写"…"（0 就是"…"）。
 * 靠头、靠尾时把头 5 页或末 5 页列全。格数不变，点来点去这一排不变宽
 */
const pageNums = computed(() => {
  const n = pages.value
  const cur = Math.min(page.value, n)
  const run = (from: number, to: number) => Array.from({ length: to - from + 1 }, (_, i) => from + i)
  if (n <= 7) return run(1, n)
  if (cur <= 4) return [...run(1, 5), 0, n]
  if (cur >= n - 3) return [1, 0, ...run(n - 4, n)]
  return [1, 0, cur - 1, cur, cur + 1, 0, n]
})
const count = (status: number) => products.value.filter((p) => p.status === status).length
const pick = (id: number) => {
  activeCat.value = id
  page.value = 1
}

/** 编辑框里的元（价格框、规格里的加价）：整数不带小数点，有零头的保留两位，不加逗号（加了保存时认不出来） */
const plain = (fen: number) => (fen % 100 === 0 ? String(fen / 100) : (fen / 100).toFixed(2))
/** 表格里显示的元：跟 plain 一样，再千位加逗号，写成 ¥1,280（跟后台别的页一样）。价格不会是负的，不用另放负号 */
const yuan = (fen: number) => {
  const [a, b] = plain(fen).split('.')
  return a.replace(/\B(?=(\d{3})+(?!\d))/g, ',') + (b ? '.' + b : '')
}
const specText = (p: BarApi.Product) => (p.specs?.length ? p.specs.map((g) => g.name).join(' · ') : '无')

// 点状态：在售和沽清互相切换
const toggleSoldOut = async (p: BarApi.Product) => {
  if (!canEdit.value || p.status === 2) return
  const next = p.status === 0 ? 1 : 0
  await BarApi.updateProductStatus(p.id!, next)
  p.status = next
}

// ---------- 新增分类 ----------
const addingCat = ref(false)
const newCat = ref('')
const saveCat = async () => {
  const name = newCat.value.trim()
  addingCat.value = false
  newCat.value = ''
  if (!name || !canEdit.value) return
  await BarApi.createCategory({ name, sort: categories.value.length + 1 })
  await load()
}

// ---------- 新增、编辑商品 ----------
const sheet = ref(false)
const saving = ref(false)
const error = ref('')
const confirmDelete = ref(false)
const blank = () => ({ id: 0, categoryId: 0, name: '', enName: '', priceYuan: '', flavor: '', isNew: false, status: 0, specsText: '', keep: {} as Partial<BarApi.Product> })
const form = reactive(blank())

// 规格写成几行字，一行一组：  冰量: 正常冰, 少冰, 去冰     加价写在选项后面：添加利+10
const specsToText = (specs?: BarApi.SpecGroup[]) =>
  (specs || []).map((g) => `${g.name}: ${g.options.map((o) => o.name + (o.priceDelta ? '+' + plain(o.priceDelta) : '')).join(', ')}`).join('\n')
const textToSpecs = (text: string): BarApi.SpecGroup[] => {
  const groups: BarApi.SpecGroup[] = []
  for (const line of text.split('\n')) {
    const [name, rest] = line.split(/[:：]/)
    if (!name?.trim() || !rest?.trim()) continue
    const options = rest
      .split(/[,，、]/)
      .map((s) => s.trim())
      .filter(Boolean)
      .map((s) => {
        const m = s.match(/^(.*?)\+(\d+(?:\.\d{1,2})?)$/)
        return m ? { name: m[1].trim(), priceDelta: Math.round(parseFloat(m[2]) * 100) } : { name: s, priceDelta: 0 }
      })
    if (options.length) groups.push({ name: name.trim(), options })
  }
  return groups
}

const openNew = () => {
  Object.assign(form, blank(), { categoryId: activeCat.value || categories.value[0]?.id || 0 })
  error.value = ''
  confirmDelete.value = false
  sheet.value = true
}
const openEdit = (p: BarApi.Product) => {
  Object.assign(form, blank(), {
    id: p.id,
    categoryId: p.categoryId,
    name: p.name,
    enName: p.enName || '',
    priceYuan: plain(p.price),
    flavor: p.flavor || '',
    isNew: !!p.isNew,
    status: p.status,
    specsText: specsToText(p.specs),
    keep: p
  })
  error.value = ''
  confirmDelete.value = false
  sheet.value = true
}
const save = async () => {
  error.value = ''
  if (!form.name.trim()) return (error.value = '请填名称')
  if (!form.categoryId) return (error.value = '请选分类')
  if (!/^\d+(\.\d{1,2})?$/.test(form.priceYuan.trim())) return (error.value = '价格填数字，最多两位小数')
  const k = form.keep
  const data: BarApi.Product = {
    categoryId: form.categoryId,
    name: form.name.trim(),
    enName: form.enName.trim() || undefined,
    picUrl: k.picUrl,
    price: Math.round(parseFloat(form.priceYuan) * 100),
    costPrice: k.costPrice,
    specs: textToSpecs(form.specsText),
    flavor: form.flavor.trim() || undefined,
    tone: k.tone,
    strength: k.strength,
    sweetness: k.sweetness,
    freshness: k.freshness,
    isNew: form.isNew,
    status: form.status,
    sort: k.sort ?? products.value.length + 1
  }
  saving.value = true
  try {
    try {
      if (form.id) await BarApi.updateProduct({ ...data, id: form.id })
      else await BarApi.createProduct(data)
    } catch (e) {
      // 后端的错写在面板里，不弹提示（收尾时改）
      error.value = BarApi.errorText(e, '保存失败')
      return
    }
    sheet.value = false
    await load()
  } finally {
    saving.value = false
  }
}
const remove = async () => {
  if (!confirmDelete.value) return (confirmDelete.value = true)
  error.value = ''
  try {
    await BarApi.deleteProduct(form.id)
  } catch (e) {
    // 删不了（在团购套餐里……，后端说出是哪个套餐）写在面板里
    confirmDelete.value = false
    error.value = BarApi.errorText(e, '删除失败')
    return
  }
  sheet.value = false
  await load()
  if (page.value > pages.value) page.value = pages.value
}
</script>

<template>
  <div class="head">
    <span class="head-title">酒单</span>
    <span v-if="isGroupon" class="mute">团购 {{ gp?.total ?? 0 }} 项 · 启用 {{ gp?.enabledCount ?? 0 }}</span>
    <span v-else class="mute">{{ products.length }} 款 · 在售 {{ count(0) }} · 沽清 {{ count(1) }}</span>
    <span v-if="canEdit" class="head-right">
      <button v-if="isGroupon" type="button" class="btn btn-silver tap" @click="gp?.openNew()">新增团购项目</button>
      <button v-else type="button" class="btn btn-silver tap" @click="openNew">新增商品</button>
    </span>
  </div>

  <div class="chips">
    <a class="chip tap" :class="{ 'is-on': activeCat === 0 }" @click="pick(0)">全部</a>
    <a v-for="c in categories" :key="c.id" class="chip tap" :class="{ 'is-on': activeCat === c.id }" @click="pick(c.id)">{{ c.name }}</a>
    <template v-if="canEdit">
      <input v-if="addingCat" v-model="newCat" class="chip-input" placeholder="分类名" maxlength="32" autofocus @keyup.enter="saveCat" @blur="saveCat" />
      <a v-else class="chip tap" aria-label="新增分类" @click="addingCat = true">＋</a>
    </template>
    <a class="chip tap" :class="{ 'is-on': isGroupon }" @click="pick(GROUPON)"><span class="dot mn-violet" aria-hidden="true"></span>团购</a>
    <label class="search">
      <svg aria-hidden="true" width="14" height="14" viewBox="0 0 16 16" fill="none" stroke="#85858C" stroke-width="1.5" stroke-linecap="round"><circle cx="7" cy="7" r="5" /><path d="M11 11l3.5 3.5" /></svg>
      <input v-model="keyword" :placeholder="isGroupon ? '搜索团购项目' : '搜索商品'" @input="page = 1" />
    </label>
  </div>

  <GrouponPanel v-if="isGroupon" ref="gp" :can-edit="canEdit" :keyword="keyword" :products="products" :categories="categories" />
  <div v-else class="tbl card">
    <div class="tr th" :style="COLS"><span>商品</span><span>分类</span><span>规格</span><span>价格</span><span>状态</span><span>{{ canEdit ? '操作' : '' }}</span></div>
    <div v-for="p in rows" :key="p.id" class="tr td" :style="COLS">
      <span style="display: flex; align-items: center; gap: 14px; min-width: 0">
        <img v-if="p.picUrl" :src="p.picUrl" alt="" class="thumb" />
        <span v-else class="thumb-blank" aria-hidden="true">{{ p.name.slice(0, 1) }}</span>
        <span style="min-width: 0">
          <span style="display: flex; align-items: center"><span class="name">{{ p.name }}</span><span v-if="p.isNew" class="tag-new">新</span></span>
          <span v-if="p.enName" class="mute" style="display: block; margin-top: 2px; font-size: 11px; letter-spacing: 0.1em">{{ p.enName }}</span>
        </span>
      </span>
      <span>{{ catName(p.categoryId) }}</span>
      <span>{{ specText(p) }}</span>
      <span class="money"><i>¥</i>{{ yuan(p.price) }}</span>
      <a class="state tap" :class="{ 'is-red': p.status === 1 }" :style="canEdit && p.status !== 2 ? '' : 'cursor: default'" @click="toggleSoldOut(p)">
        <span class="dot" :class="p.status === 0 ? 'green' : p.status === 1 ? 'red' : ''"></span>{{ STATUS[p.status] }}
      </a>
      <span><a v-if="canEdit" class="link tap" @click="openEdit(p)">编辑</a></span>
    </div>
    <div v-if="!rows.length" class="empty">暂无商品</div>
    <div v-if="filtered.length > PAGE_SIZE" class="pager">
      <span>第 {{ page }} / {{ pages }} 页</span>
      <span class="pager-nums">
        <a class="pg tap" :class="{ 'is-off': page === 1 }" @click="page > 1 && page--">‹</a>
        <template v-for="(n, i) in pageNums" :key="i">
          <span v-if="!n" class="mn-gap" aria-hidden="true">…</span>
          <a v-else class="pg tap" :class="{ 'is-on': n === page }" @click="page = n">{{ n }}</a>
        </template>
        <a class="pg tap" :class="{ 'is-off': page === pages }" @click="page < pages && page++">›</a>
      </span>
    </div>
  </div>

  <ShopSheet v-model="sheet" :title="form.id ? '编辑商品' : '新增商品'">
    <label class="field"><span>名称</span><input v-model="form.name" maxlength="64" placeholder="金汤力" /></label>
    <label class="field"><span>英文名</span><input v-model="form.enName" maxlength="64" placeholder="可不填" /></label>
    <div class="row2">
      <label class="field"
        ><span>分类</span>
        <select v-model="form.categoryId">
          <option v-for="c in categories" :key="c.id" :value="c.id">{{ c.name }}</option>
        </select>
      </label>
      <label class="field"><span>价格（元）</span><input v-model="form.priceYuan" inputmode="decimal" placeholder="68" /></label>
    </div>
    <label class="field"><span>口味</span><input v-model="form.flavor" maxlength="64" placeholder="清爽 · 微苦" /></label>
    <label class="field"><span>规格</span><textarea v-model="form.specsText" placeholder="冰量: 正常冰, 少冰, 去冰&#10;基酒: 哥顿, 添加利+10"></textarea></label>
    <div class="field">
      <span>状态</span>
      <div class="seg">
        <a v-for="(s, i) in STATUS" :key="s" class="chip tap" :class="{ 'is-on': form.status === i }" @click="form.status = i">{{ s }}</a>
        <a class="chip tap" :class="{ 'is-on': form.isNew }" style="margin-left: auto" @click="form.isNew = !form.isNew">新品</a>
      </div>
    </div>
    <div v-if="error" class="err">{{ error }}</div>
    <template #foot>
      <button v-if="form.id" type="button" class="btn btn-ghost btn-danger tap" @click="remove">{{ confirmDelete ? '确认删除' : '删除' }}</button>
      <button type="button" class="btn btn-silver tap" style="flex: 1" :disabled="saving" @click="save">保存</button>
    </template>
  </ShopSheet>
</template>

<style lang="scss" scoped>
// 分类那一排"团购"前面的紫色小圆点：紫色只表示团购（06 第 1.6 节）
.dot.mn-violet {
  margin-right: 7px;
  background: #a98bff;
}
// 页码里的"…"：跟一个页码一样宽，这一排的宽度不跟着变
.mn-gap {
  width: 32px;
  text-align: center;
}
</style>
