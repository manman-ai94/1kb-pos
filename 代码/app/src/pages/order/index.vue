<!--
  点单页：给一张已经开台的桌点酒、加酒。
  手机竖屏：上面是分类，中间是酒的列表，底部悬浮一条"本次点了多少、下单"。
  平板横屏：左边是酒的卡片，右边一整栏是本次点的清单和"下单"按钮。
  价格只是显示用的。真正的金额由后端按酒单自己算，这里传过去的只有"哪款、几份、选了什么规格"。
  从已结清还没清台的桌点"加单"进来：副标题写"新单"，下单时后端在这张桌接一张新单，下完回桌台页按桌重新取单。
  从结账页"补单"进来（地址带 backfill=1，只有反结账中的单）：标题"A3 补单"，这一轮直接算已出品（补记账，酒早就上过了）。
  每次下单带一个操作编号：没下成再点一次还是同一个（后端认出做过了不会下两遍）；点的酒、份数改了就换一个新的，只改备注不换。
  右上角"沽清"进沽清页（人人能点）。每次回到这一页都重新取一遍单子和酒单：刚沽清、恢复在售的酒马上对上。
  团购套餐（整改 C）：店里有启用的套餐，分类最后多一个"团购"（前面一个紫色小圆点），里面一张卡片一个套餐，名字旁边写平台，
    口味那一行换成内容摘要。固定的酒里有沽清、下架的，或者任选的一组全都点不了，整张卡片标"沽清"、点不了（用已经取来的酒单算）。
    点加号：只有固定的酒，直接加进"本次"；有任选的，弹选杯的面板（SetPicker）挑够了再加。
    "本次"里套餐写"美团 · 双人特调"，下面一行是挑中的酒，单价是团购价；"本次 N 杯"按套餐里的杯数算。
    下单时套餐传 { grouponId, quantity, picks }，价钱只认后端项目上的团购价。
-->
<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { onLoad, onShow } from '@dcloudio/uni-app'
import * as Api from '@/api/bar'
import type { Category, Groupon, OrderDetail, Product, SetPick } from '@/api/bar'
import SetPicker from '@/components/SetPicker.vue'
import type { ApiError } from '@/utils/request'
import { device, measure } from '@/utils/device'
import { img, yuan } from '@/utils/format'
import { PLATFORM } from '@/utils/groupon'
import { ridKeeper } from '@/utils/rid'

interface Chosen {
  group: string
  option: string
  priceDelta: number
}
/** 本次点的一行：一款酒（product），或者一份团购套餐（groupon，带着任选挑了哪几款） */
interface Line {
  key: string
  product?: Product
  groupon?: Groupon
  specs: Chosen[]
  /** 套餐里任选的组挑了哪几款。酒、只有固定酒的套餐是空 */
  picks: SetPick[]
  qty: number
  /** 单价（含规格加价；套餐是团购价），单位：分，只用来显示 */
  unit: number
  /** 每份几杯：酒是 1，套餐是里面一共几杯。"本次 N 杯"按它数 */
  cups: number
  /** 给人看的：名字（套餐写"美团 · 双人特调"）、规格那一行（套餐写挑中的酒）、图（套餐没有） */
  name: string
  spec: string
  pic: string
}

/** 分类那一排最后的"团购"：用一个不会是分类编号的数 */
const GROUPON_CAT = -1

const orderId = ref(0)
const backfill = ref(false) // 反结账时从结账页来补单
const order = ref<OrderDetail | null>(null)
const categories = ref<Category[]>([])
const products = ref<Product[]>([])
const sets = ref<Groupon[]>([]) // 启用的团购套餐
const activeCat = ref(0)
const cart = ref<Line[]>([])
const remark = ref('')
const wide = computed(() => device.wide) // 平板横屏
const top = computed(() => device.top) // 给手机顶上的状态栏留的高度
const busy = ref(false)
const error = ref('')
const cartOpen = ref(false) // 手机上点开看本次点的清单
// 选规格的面板
const picking = ref<Product | null>(null)
const chosen = reactive<Record<string, string>>({})
const pickQty = ref(1)
// 选杯的面板（有任选的团购套餐）
const pickingSet = ref<Groupon | null>(null)

const load = async () => {
  const [o, cs, ps, gs] = await Promise.all([
    Api.getOrder(orderId.value),
    Api.getCategories(),
    Api.getProducts(),
    // 团购项目取不到不耽误点酒：没有"团购"那一项就是了
    Api.getGroupons().catch(() => [] as Groupon[])
  ])
  order.value = o
  products.value = ps.filter((p) => p.status !== 2) // 下架的不显示；沽清的显示但点不了
  categories.value = cs.filter((c) => products.value.some((p) => p.categoryId === c.id))
  sets.value = gs.filter((g) => g.type === Api.GROUPON_SET && g.enabled) // 代金券、停用的不在点单页
  const stay = activeCat.value === GROUPON_CAT ? sets.value.length > 0 : categories.value.some((c) => c.id === activeCat.value)
  if (!stay) activeCat.value = categories.value[0]?.id || (sets.value.length ? GROUPON_CAT : 0)
}
onLoad((query) => {
  orderId.value = Number(query?.orderId || 0)
  backfill.value = query?.backfill === '1'
})
// 第一次进来、从沽清页回来都重新取一遍。上一次的报错（比如"金汤力 已沽清或下架"）回来时已经过时了，先清掉
onShow(() => {
  measure()
  error.value = ''
  load().catch((e) => (error.value = (e as ApiError).message))
})
const goSoldOut = () => uni.navigateTo({ url: '/pages/soldout/index' })
// 已结清还没清台的单：下单时接一张新单
const newOrder = computed(() => !backfill.value && order.value?.status === 1)
const title = computed(() => {
  const no = order.value?.tableNo || ''
  if (backfill.value) return no + ' 补单'
  return wide.value ? no + ' 点单' : no
})
const sub = computed(() => {
  const o = order.value
  if (!o) return ''
  return newOrder.value ? `${o.guests} 人 · 新单` : `${o.guests} 人 · 已点 ¥${yuan(o.amount)}`
})
const goText = computed(() => (backfill.value ? '补单' : '下单'))

const qtyOf = (productId: number) => cart.value.filter((l) => l.product?.id === productId).reduce((s, l) => s + l.qty, 0)
const setQtyOf = (grouponId: number) => cart.value.filter((l) => l.groupon?.id === grouponId).reduce((s, l) => s + l.qty, 0)
const TONE = ['', 'green', 'amber', 'red', 'blue', 'violet']
const shown = computed(() =>
  products.value
    .filter((p) => p.categoryId === activeCat.value)
    .map((p) => ({ p, src: img(p.picUrl), price: yuan(p.price), qty: qtyOf(p.id), out: p.status === 1, tone: TONE[p.tone || 0] }))
)

// ---------- 团购套餐 ----------
const byId = computed(() => new Map(products.value.map((p) => [p.id, p])))
// 这一款现在点得了：在酒单上、在售（下架的已经不在 products 里了）
const onSale = (productId: number) => byId.value.get(productId)?.status === 0
// 套餐点得了：固定的酒都在售，任选的每一组至少有一款在售
const setOk = (g: Groupon) => (g.contents || []).every((l) => (l.productIds.length === 1 ? onSale(l.productIds[0]) : l.productIds.some(onSale)))
const hasPicks = (g: Groupon) => (g.contents || []).some((l) => l.productIds.length > 1)
const cupsOf = (g: Groupon) => (g.contents || []).reduce((s, l) => s + l.qty, 0)
const shownSets = computed(() =>
  activeCat.value === GROUPON_CAT ? sets.value.map((g) => ({ g, tag: PLATFORM[g.platform] || '', price: yuan(g.price), qty: setQtyOf(g.id), out: !setOk(g) })) : []
)
// 挑中的酒，写在"本次"套餐那一行下面：古典 × 2 · 莫吉托
const picksText = (g: Groupon, picks: SetPick[]) =>
  picks
    .map((p) => {
      const l = g.contents?.[p.line]
      const i = l ? l.productIds.indexOf(p.productId) : -1
      const name = byId.value.get(p.productId)?.name || (l && i >= 0 ? l.names?.[i] : '') || ''
      return p.quantity > 1 ? `${name} × ${p.quantity}` : name
    })
    .join(' · ')

const lines = computed(() => cart.value.map((l) => ({ ...l, src: img(l.pic), amount: yuan(l.unit * l.qty) })))
const count = computed(() => cart.value.reduce((s, l) => s + l.qty * l.cups, 0))
const total = computed(() => yuan(cart.value.reduce((s, l) => s + l.unit * l.qty, 0)))

// 加进"本次"：同一款、同样规格（套餐是同一个、同样挑法）的合成一行
const put = (line: Omit<Line, 'qty'>, n: number) => {
  const old = cart.value.find((l) => l.key === line.key)
  if (old) old.qty = Math.min(99, old.qty + n)
  else cart.value.push({ ...line, qty: n })
}
const upsert = (product: Product, specs: Chosen[], n: number) =>
  put(
    {
      key: product.id + '|' + specs.map((s) => s.option).join('|'),
      product,
      specs,
      picks: [],
      unit: product.price + specs.reduce((s, x) => s + x.priceDelta, 0),
      cups: 1,
      name: product.name,
      spec: specs.map((s) => s.option).join(' · '),
      pic: product.picUrl || ''
    },
    n
  )
const upsertSet = (g: Groupon, picks: SetPick[], n: number) =>
  put(
    {
      key: 'g' + g.id + '|' + picks.map((p) => `${p.line}:${p.productId}:${p.quantity}`).sort().join('|'),
      groupon: g,
      specs: [],
      picks,
      unit: g.price,
      cups: cupsOf(g),
      name: `${PLATFORM[g.platform] || ''} · ${g.name}`,
      spec: picksText(g, picks),
      pic: ''
    },
    n
  )
// 套餐的加号：只有固定的酒直接加；有任选的先挑
const addSet = (g: Groupon) => {
  if (!setOk(g)) return
  error.value = ''
  if (!hasPicks(g)) return upsertSet(g, [], 1)
  pickingSet.value = g
}
const confirmSet = (picks: SetPick[], n: number) => {
  if (pickingSet.value) upsertSet(pickingSet.value, picks, n)
  pickingSet.value = null
}
const add = (product: Product) => {
  if (product.status !== 0) return
  error.value = ''
  if (!product.specs?.length) return upsert(product, [], 1)
  // 有规格的先选规格：每一组默认选第一个
  picking.value = product
  Object.keys(chosen).forEach((k) => delete chosen[k])
  product.specs.forEach((g) => (chosen[g.name] = g.options[0]?.name || ''))
  pickQty.value = 1
}
const pickSpecs = computed<Chosen[]>(() =>
  (picking.value?.specs || []).map((g) => {
    const option = g.options.find((o) => o.name === chosen[g.name]) || g.options[0]
    return { group: g.name, option: option.name, priceDelta: option.priceDelta || 0 }
  })
)
const pickPrice = computed(() => yuan(((picking.value?.price || 0) + pickSpecs.value.reduce((s, x) => s + x.priceDelta, 0)) * pickQty.value))
const confirmPick = () => {
  if (!picking.value) return
  upsert(picking.value, pickSpecs.value, pickQty.value)
  picking.value = null
}
const change = (key: string, d: number) => {
  const line = cart.value.find((l) => l.key === key)
  if (!line) return
  line.qty += d
  if (line.qty <= 0) cart.value = cart.value.filter((l) => l.key !== key)
  if (!cart.value.length) cartOpen.value = false
}
// 列表上的减号：减掉这款酒（这个套餐）最后加的那一份
const minus = (productId: number) => {
  const last = [...cart.value].reverse().find((l) => l.product?.id === productId)
  if (last) change(last.key, -1)
}
const minusSet = (grouponId: number) => {
  const last = [...cart.value].reverse().find((l) => l.groupon?.id === grouponId)
  if (last) change(last.key, -1)
}
const clear = () => {
  cart.value = []
  remark.value = ''
  cartOpen.value = false
}
// 操作编号：点的酒、份数一变就换一个新的。只改备注不换（后端只认点了什么、几份，只改备注再点一次也不会下两遍）
const rid = ridKeeper()
watch(cart, () => rid.done(), { deep: true })
const back = () => uni.navigateBack({ fail: () => uni.reLaunch({ url: '/pages/home/index' }) })
const submit = async () => {
  if (busy.value || !cart.value.length) return
  busy.value = true
  error.value = ''
  try {
    await Api.placeOrder(
      orderId.value,
      cart.value.map((l) =>
        l.groupon
          ? { grouponId: l.groupon.id, quantity: l.qty, picks: l.picks.length ? l.picks : undefined }
          : { productId: l.product!.id, quantity: l.qty, specs: l.specs.map((s) => ({ group: s.group, option: s.option })) }
      ),
      remark.value.trim() || undefined,
      rid.get(),
      backfill.value
    )
    rid.done()
    back()
  } catch (e) {
    const err = e as ApiError
    error.value = err.message
    // 同一个编号换了参数：下次点换一个新编号
    if (err.code === Api.REQUEST_ID_REUSED) rid.done()
    cartOpen.value = false
    load().catch(() => {}) // 多半是有酒刚被沽清了，或者这张桌刚被清台、接了新单，重新取一遍
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <view class="bp op" :class="{ wide }">
    <view class="op-main">
      <view class="op-head" :style="wide ? '' : `padding-top: ${top}px; padding-right: ${Math.max(16, device.capRight)}px`">
        <view class="op-back tap" @click="back"><image class="op-back-icon" src="/static/icons/back.svg" /></view>
        <text class="op-title serif">{{ title }}</text>
        <text v-if="order" class="op-sub">{{ sub }}</text>
        <text class="op-soldout tap" @click="goSoldOut">沽清</text>
      </view>

      <scroll-view scroll-x class="op-chips" :show-scrollbar="false">
        <view class="op-chips-row">
          <view v-for="c in categories" :key="c.id" class="chip tap" :class="{ 'is-on': activeCat === c.id }" @click="activeCat = c.id">{{ c.name }}</view>
          <view v-if="sets.length" class="chip tap op-chip-gp" :class="{ 'is-on': activeCat === GROUPON_CAT }" @click="activeCat = GROUPON_CAT">
            <view class="dot tone-violet"></view><text>团购</text>
          </view>
        </view>
      </scroll-view>
      <text v-if="error" class="op-err">{{ error }}</text>

      <view class="op-list">
        <view v-for="it in shown" :key="it.p.id" class="op-item" :class="{ 'is-out': it.out, 'is-in': it.qty > 0 }">
          <image v-if="it.src" class="op-pic" :src="it.src" mode="aspectFill" />
          <view v-else class="op-pic op-pic-blank serif">{{ it.p.name.slice(0, 1) }}</view>
          <view class="op-info">
            <text class="op-name serif-bar">{{ it.p.name }}</text>
            <view v-if="it.out" class="op-flavor"><view class="dot dot-red"></view><text style="color: var(--red)">沽清</text></view>
            <view v-else-if="it.p.flavor" class="op-flavor"><view class="dot" :class="'tone-' + it.tone"></view><text>{{ it.p.flavor }}</text></view>
            <view class="op-foot">
              <text class="op-price serif"><text class="money-sign">¥</text>{{ it.price }}</text>
              <view v-if="!it.out" class="stepper">
                <template v-if="it.qty > 0">
                  <view class="st-btn tap" @click="minus(it.p.id)"><image class="st-icon" src="/static/icons/minus.svg" /></view>
                  <text class="st-num serif">{{ it.qty }}</text>
                </template>
                <view class="st-btn st-plus tap" @click="add(it.p)"><image class="st-icon" src="/static/icons/plus-dark.svg" /></view>
              </view>
            </view>
          </view>
        </view>
        <!-- 团购：一张卡片一个套餐 -->
        <view v-for="s in shownSets" :key="'g' + s.g.id" class="op-item" :class="{ 'is-out': s.out, 'is-in': s.qty > 0 }">
          <view class="op-pic op-pic-blank serif">团</view>
          <view class="op-info">
            <view class="op-name-row">
              <text class="op-name serif-bar">{{ s.g.name }}</text>
              <text class="gp-tag">{{ s.tag }}</text>
            </view>
            <view v-if="s.out" class="op-flavor"><view class="dot dot-red"></view><text style="color: var(--red)">沽清</text></view>
            <view v-else class="op-flavor"><text class="op-set-text">{{ s.g.text }}</text></view>
            <view class="op-foot">
              <text class="op-price serif"><text class="money-sign">¥</text>{{ s.price }}</text>
              <view v-if="!s.out" class="stepper">
                <template v-if="s.qty > 0">
                  <view class="st-btn tap" @click="minusSet(s.g.id)"><image class="st-icon" src="/static/icons/minus.svg" /></view>
                  <text class="st-num serif">{{ s.qty }}</text>
                </template>
                <view class="st-btn st-plus tap" @click="addSet(s.g)"><image class="st-icon" src="/static/icons/plus-dark.svg" /></view>
              </view>
            </view>
          </view>
        </view>
      </view>
    </view>

    <!-- ============ 平板：右边一整栏，本次点的清单 ============ -->
    <view v-if="wide" class="op-side card">
      <view class="op-side-head">
        <text class="op-side-title serif">本次点单</text>
        <text class="op-side-count">{{ count }} 杯</text>
        <text v-if="count" class="op-clear tap" @click="clear">清空</text>
      </view>
      <scroll-view scroll-y class="op-lines">
        <view v-for="l in lines" :key="l.key" class="op-line">
          <image v-if="l.src" class="op-line-pic" :src="l.src" mode="aspectFill" />
          <view v-else class="op-line-pic op-pic-blank serif">{{ l.groupon ? '团' : l.name.slice(0, 1) }}</view>
          <view class="op-line-info">
            <text class="op-line-name serif">{{ l.name }}</text>
            <text v-if="l.spec" class="op-line-spec">{{ l.spec }}</text>
          </view>
          <view class="stepper stepper-sm">
            <view class="st-btn tap" @click="change(l.key, -1)"><image class="st-icon" src="/static/icons/minus.svg" /></view>
            <text class="st-num serif">{{ l.qty }}</text>
            <view class="st-btn st-plus tap" @click="change(l.key, 1)"><image class="st-icon" src="/static/icons/plus-dark.svg" /></view>
          </view>
          <text class="op-line-amt serif"><text class="money-sign">¥</text>{{ l.amount }}</text>
        </view>
        <input v-if="count" v-model="remark" class="op-remark" maxlength="200" placeholder="备注" placeholder-style="color: #8e93a4" />
      </scroll-view>
      <view class="op-total">
        <text class="lab">本次</text>
        <view class="serif op-total-amt"><text class="op-yen">¥</text><text class="silver-text op-total-num">{{ total }}</text></view>
      </view>
      <view class="btn btn-vapor tap" :class="{ 'btn-off': busy || !count }" @click="submit">{{ goText }}{{ count ? ' ¥' + total : '' }}</view>
    </view>

    <!-- ============ 手机：底部悬浮的"本次" ============ -->
    <view v-if="!wide" class="op-bar glass">
      <view class="op-bar-left tap" @click="cartOpen = true">
        <text class="op-bar-count">已选 {{ count }} 份</text>
        <text class="op-bar-amt silver-text"><text class="money-sign">¥</text>{{ total }}</text>
      </view>
      <view class="op-bar-go tap" :class="[count ? 'btn-vapor' : 'btn-ghost', { 'btn-off': busy || !count }]" @click="submit">{{ goText }}</view>
    </view>

    <!-- ============ 手机：本次点的清单 ============ -->
    <template v-if="!wide">
      <view class="mask" :class="{ 'is-open': cartOpen }" @click="cartOpen = false"></view>
      <view class="sheet card" :class="{ 'is-open': cartOpen }">
        <view class="sheet-bar"></view>
        <view class="op-side-head">
          <text class="op-side-title serif">本次点单</text>
          <text class="op-side-count">{{ count }} 杯</text>
          <text class="op-clear tap" @click="clear">清空</text>
        </view>
        <scroll-view scroll-y class="op-lines">
          <view v-for="l in lines" :key="l.key" class="op-line">
            <view class="op-line-info">
              <text class="op-line-name serif">{{ l.name }}</text>
              <text v-if="l.spec" class="op-line-spec">{{ l.spec }}</text>
            </view>
            <view class="stepper stepper-sm">
              <view class="st-btn tap" @click="change(l.key, -1)"><image class="st-icon" src="/static/icons/minus.svg" /></view>
              <text class="st-num serif">{{ l.qty }}</text>
              <view class="st-btn st-plus tap" @click="change(l.key, 1)"><image class="st-icon" src="/static/icons/plus-dark.svg" /></view>
            </view>
            <text class="op-line-amt serif"><text class="money-sign">¥</text>{{ l.amount }}</text>
          </view>
          <input v-model="remark" class="op-remark" maxlength="200" placeholder="备注" placeholder-style="color: #8e93a4" />
        </scroll-view>
        <view class="btn btn-vapor tap" :class="{ 'btn-off': busy }" style="margin-top: 14px" @click="submit">{{ goText }} ¥{{ total }}</view>
      </view>
    </template>

    <!-- ============ 选规格 ============ -->
    <view class="mask" :class="{ 'is-open': !!picking }" style="z-index: 20" @click="picking = null"></view>
    <view class="sheet pick card" :class="{ 'is-open': !!picking, 'is-center': wide }" style="z-index: 21">
      <view v-if="!wide" class="sheet-bar"></view>
      <template v-if="picking">
        <text class="pick-name serif">{{ picking.name }}</text>
        <view v-for="g in picking.specs" :key="g.name" class="pick-group">
          <text class="lab">{{ g.name }}</text>
          <view class="pick-options">
            <view v-for="o in g.options" :key="o.name" class="chip tap" :class="{ 'is-on': chosen[g.name] === o.name }" @click="chosen[g.name] = o.name">
              {{ o.name }}{{ o.priceDelta ? ' +' + yuan(o.priceDelta) : '' }}
            </view>
          </view>
        </view>
        <view class="pick-qty">
          <text class="lab">数量</text>
          <view class="stepper" style="margin-left: auto">
            <view class="st-btn tap" @click="pickQty = Math.max(1, pickQty - 1)"><image class="st-icon" src="/static/icons/minus.svg" /></view>
            <text class="st-num serif">{{ pickQty }}</text>
            <view class="st-btn st-plus tap" @click="pickQty = Math.min(99, pickQty + 1)"><image class="st-icon" src="/static/icons/plus-dark.svg" /></view>
          </view>
        </view>
        <view class="btn btn-silver tap pick-go" @click="confirmPick">加入 ¥{{ pickPrice }}</view>
      </template>
    </view>

    <!-- ============ 选杯（有任选的团购套餐） ============ -->
    <SetPicker :show="!!pickingSet" :wide="wide" :groupon="pickingSet" :products="products" @close="pickingSet = null" @add="confirmSet" />
  </view>
</template>

<style>
/* ---------- 手机竖屏 ---------- */
.op-main {
  padding-bottom: 120px;
}
.op-head {
  padding: 14px 16px 0;
  display: flex;
  align-items: center;
  gap: 12px;
}
.op-back {
  width: 40px;
  height: 40px;
  flex: none;
  border-radius: 20px;
  background: rgba(255, 255, 255, 0.07);
  border: 0.5px solid var(--hair);
  display: flex;
  align-items: center;
  justify-content: center;
}
.op-back-icon {
  width: 20px;
  height: 20px;
}
.op-title {
  font-size: 30px;
  line-height: 38px;
  font-weight: 600;
  letter-spacing: 0.04em;
  color: #fff;
}
.op-sub {
  font-size: 13px;
  color: var(--mute);
}
/* 右上角的"沽清"：文字按钮，点的范围 44 高 */
.op-soldout {
  margin-left: auto;
  flex: none;
  height: 44px;
  line-height: 44px;
  padding-left: 12px;
  font-size: 15px;
  color: var(--txt2);
}
.op-chips {
  margin-top: 14px;
  width: 100%;
  white-space: nowrap;
}
.op-chips-row {
  display: flex;
  gap: 10px;
  padding: 0 16px;
}
/* 横着放不下时（多了"团购"一项，手机上就放不下了）要能滑：右边的 padding 算不进能滑的宽度，
   最后补一个空的小块（加上间距一共 16px），滑到最右边时"团购"不贴屏幕边 */
.op-chips-row::after {
  content: '';
  flex: none;
  width: 6px;
}
/* 分类最后的"团购"：前面一个紫色小圆点 */
.op-chip-gp {
  gap: 7px;
}
.op-err {
  display: block;
  margin: 12px 16px 0;
  font-size: 13px;
  color: var(--red);
}
.op-list {
  margin-top: 8px;
  padding: 0 16px;
}
.op-item {
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 14px 0;
  border-bottom: 0.5px solid var(--hair);
}
.op-pic {
  width: 64px;
  height: 64px;
  flex: none;
  border-radius: 12px;
  background: #111;
}
.op-pic-blank {
  background: rgba(255, 255, 255, 0.05);
  border: 0.5px solid var(--hair);
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 18px;
  color: var(--txt2);
}
.op-info {
  flex: 1;
  min-width: 0;
}
.op-name {
  display: block;
  font-size: 17px;
  line-height: 22px;
  font-weight: 600;
  color: #fff;
}
.op-flavor {
  margin-top: 3px;
  display: flex;
  align-items: center;
  gap: 7px;
  font-size: 12px;
  line-height: 16px;
  color: var(--txt2);
}
/* 团购套餐：名字旁边一个平台的小标签；口味那一行是内容摘要，长了省略 */
.op-name-row {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.op-name-row .op-name {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.op-set-text {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.op-item.is-out .gp-tag {
  opacity: 0.4;
}
.op-foot {
  margin-top: 6px;
  display: flex;
  align-items: center;
  min-height: 36px;
}
.op-price {
  font-size: 18px;
  font-weight: 500;
  color: var(--txt);
}
.op-foot .stepper {
  margin-left: auto;
}
.op-item.is-out .op-pic,
.op-item.is-out .op-name,
.op-item.is-out .op-price {
  opacity: 0.4;
}

/* 底部悬浮的"本次" */
.op-bar {
  position: fixed;
  left: 16px;
  right: 16px;
  bottom: calc(18px + env(safe-area-inset-bottom));
  height: 64px;
  border-radius: 32px;
  padding: 0 8px 0 24px;
  display: flex;
  align-items: center;
  z-index: 5;
}
.op-bar-left {
  flex: 1;
  display: flex;
  align-items: baseline;
  gap: 10px;
}
.op-bar-amt {
  font-size: 24px;
  font-weight: 600;
  color: #fff;
}
.op-bar-count {
  font-size: 13px;
  color: var(--txt2);
}
.op-bar-go {
  height: 48px;
  padding: 0 30px;
  border-radius: 24px;
  display: flex;
  align-items: center;
  font-size: 16px;
  font-weight: 600;
  letter-spacing: 0.04em;
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.9), 0 2px 8px rgba(0, 0, 0, 0.35);
}

/* 本次点的清单（手机的面板和平板的右栏共用） */
.op-side-head {
  display: flex;
  align-items: baseline;
}
.op-side-title {
  font-size: 26px;
  line-height: 34px;
  font-weight: 600;
  color: #fff;
}
.op-side-count {
  margin-left: 12px;
  font-size: 14px;
  color: var(--mute);
}
.op-clear {
  margin-left: auto;
  font-size: 14px;
  color: var(--txt2);
}
.op-lines {
  flex: 1;
  min-height: 0;
  margin-top: 10px;
}
.op-line {
  min-height: 62px;
  display: flex;
  align-items: center;
  gap: 12px;
}
.op-line-pic {
  width: 42px;
  height: 42px;
  flex: none;
  border-radius: 9px;
  background: #111;
}
.op-line-info {
  flex: 1;
  min-width: 0;
}
.op-line-name {
  display: block;
  font-size: 16px;
  font-weight: 600;
}
.op-line-spec {
  display: block;
  margin-top: 2px;
  font-size: 12px;
  color: var(--mute);
}
.op-line-amt {
  width: 64px;
  text-align: right;
  font-size: 16px;
  font-weight: 500;
}
.op-remark {
  margin-top: 10px;
  width: 100%;
  height: 48px;
  padding: 0 14px;
  border-radius: 14px;
  border: 0.5px dashed rgba(255, 255, 255, 0.22);
  font-size: 14px;
  color: var(--txt);
}
.op-total {
  margin-top: 12px;
  border-top: 0.5px solid var(--hair);
  padding: 16px 0;
  display: flex;
  align-items: flex-end;
}
.op-total .lab {
  padding-bottom: 8px;
}
.op-total-amt {
  margin-left: auto;
  font-weight: 600;
}
.op-yen {
  font-size: 18px;
  margin-right: 3px;
  color: var(--txt2);
}
.op-total-num {
  font-size: 40px;
  line-height: 46px;
}

/* 选规格 */
.pick {
  height: auto;
  max-height: 80vh;
}
.pick-name {
  font-size: 26px;
  line-height: 34px;
  font-weight: 600;
  color: #fff;
}
.pick-group {
  margin-top: 20px;
}
.pick-options {
  margin-top: 10px;
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
}
.pick-qty {
  margin-top: 24px;
  display: flex;
  align-items: center;
}
.pick-go {
  margin-top: 24px;
}

/* ---------- 平板横屏 ---------- */
.wide .op-main {
  margin: 0 432px 0 16px;
  padding-bottom: 24px;
}
.wide .op-head {
  padding: 16px 0 0;
  height: 80px;
}
.wide .op-chips-row {
  padding: 0;
}
.wide .op-err {
  margin-left: 0;
}
.wide .op-list {
  margin-top: 18px;
  padding: 0;
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 14px;
}
.wide .op-item {
  display: block;
  padding: 0;
  border: 0.5px solid rgba(255, 255, 255, 0.09);
  border-radius: 18px;
  background: linear-gradient(180deg, #1e1e21 0%, #151517 100%);
  overflow: hidden;
}
.wide .op-item.is-in {
  box-shadow: 0 0 0 1.5px rgba(243, 243, 245, 0.85);
}
.wide .op-pic {
  width: 100%;
  height: 124px;
  border-radius: 0;
  display: flex;
}
.wide .op-info {
  padding: 12px 14px 14px;
}
.op-side {
  position: fixed;
  right: 16px;
  top: 16px;
  bottom: 16px;
  width: 400px;
  border-radius: 24px;
  padding: 26px 24px 24px;
  display: flex;
  flex-direction: column;
}

/* ============ 手机：6.2 照原型的点单页（左边一列分类，右边一张张金属卡，底下一条合计加绯红按钮） ============ */
.op:not(.wide) .op-main {
  display: grid;
  grid-template-columns: 80px 1fr;
  grid-template-rows: auto 1fr;
  min-height: 100vh;
  padding-bottom: 0;
}
.op:not(.wide) .op-head {
  grid-column: 1 / 3;
  padding: 4px 20px 10px;
  gap: 8px;
  border-bottom: 0.5px solid rgba(255, 255, 255, 0.07);
}
.op:not(.wide) .op-back {
  width: 32px;
  height: 32px;
  border-radius: 16px;
  background: rgba(255, 255, 255, 0.06);
  border: 0.5px solid rgba(255, 255, 255, 0.09);
}
.op:not(.wide) .op-back-icon {
  width: 14px;
  height: 14px;
}
.op:not(.wide) .op-title {
  font-size: 14px;
  line-height: 20px;
  font-weight: 600;
  letter-spacing: 0;
}
.op:not(.wide) .op-sub {
  font-size: 10px;
  color: var(--mute);
}
.op:not(.wide) .op-soldout {
  height: 26px;
  line-height: 26px;
  padding: 0 10px;
  border-radius: 13px;
  font-size: 10px;
  color: #cfd2dc;
  background: rgba(255, 255, 255, 0.06);
  border: 0.5px solid rgba(255, 255, 255, 0.09);
}
.op:not(.wide) .op-chips {
  grid-column: 1;
  grid-row: 2;
  margin-top: 0;
  width: 80px;
  background: #0a0a0e;
  border-right: 0.5px solid rgba(255, 255, 255, 0.06);
  white-space: normal;
}
.op:not(.wide) .op-chips-row {
  flex-direction: column;
  gap: 4px;
  padding: 8px 0 120px;
}
.op:not(.wide) .op-chips-row::after {
  display: none;
}
.op:not(.wide) .op-chips .chip {
  height: 40px;
  padding: 0;
  border: 0;
  border-radius: 0;
  background: transparent;
  justify-content: center;
  font-size: 12px;
  font-weight: 400;
  color: #6a6e80;
}
.op:not(.wide) .op-chips .chip.is-on {
  color: var(--txt);
  font-weight: 600;
  background: rgba(255, 255, 255, 0.06);
  border-right: 2px solid var(--crimson);
  box-shadow: none;
}
.op:not(.wide) .op-chips .chip .dot {
  display: none;
}
.op:not(.wide) .op-err {
  grid-column: 2;
}
.op:not(.wide) .op-list {
  grid-column: 2;
  grid-row: 2;
  margin-top: 0;
  padding: 14px 14px 110px;
}
.op:not(.wide) .op-item {
  margin-bottom: 10px;
  padding: 12px;
  gap: 8px;
  border-radius: 16px;
  background: linear-gradient(165deg, rgba(28, 28, 36, 0.86) 0%, rgba(15, 15, 20, 0.94) 100%);
  border: 0.5px solid rgba(255, 255, 255, 0.08);
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.05);
}
.op:not(.wide) .op-item.is-out {
  opacity: 0.45;
}
.op:not(.wide) .op-pic {
  display: none;
}
.op:not(.wide) .op-info {
  display: grid;
  grid-template-columns: 1fr auto;
  align-items: center;
  gap: 2px 8px;
  flex: 1;
  min-width: 0;
}
.op:not(.wide) .op-name,
.op:not(.wide) .op-name-row {
  grid-column: 1;
  font-size: 14px;
  line-height: 20px;
  font-weight: 500;
  color: var(--txt);
}
.op:not(.wide) .op-flavor {
  grid-column: 1;
  margin-top: 0;
  font-size: 10px;
  color: var(--mute);
}
.op:not(.wide) .op-flavor .dot {
  display: none;
}
.op:not(.wide) .op-foot {
  grid-column: 2;
  grid-row: 1 / 4;
  margin-top: 0;
  flex-direction: column;
  align-items: flex-end;
  gap: 6px;
}
.op:not(.wide) .op-price {
  font-size: 12px;
  font-weight: 400;
  color: var(--mute);
}
.op:not(.wide) .st-btn {
  width: 32px;
  height: 32px;
  border-radius: 16px;
}
.op:not(.wide) .st-num {
  min-width: 24px;
  font-size: 13px;
}
.op:not(.wide) .op-bar {
  left: 0;
  right: 0;
  bottom: 0;
  height: auto;
  border-radius: 0;
  padding: 16px 16px calc(16px + env(safe-area-inset-bottom));
  background: #0b0b10;
  border: 0;
  border-top: 0.5px solid rgba(255, 255, 255, 0.08);
  box-shadow: none;
  -webkit-backdrop-filter: none;
  backdrop-filter: none;
}
.op:not(.wide) .op-bar-left {
  flex-direction: column;
  align-items: flex-start;
  gap: 0;
}
.op:not(.wide) .op-bar-count {
  font-size: 10px;
  line-height: 14px;
  color: var(--mute);
}
.op:not(.wide) .op-bar-amt {
  font-size: 18px;
  line-height: 24px;
  font-weight: 500;
}
.op:not(.wide) .op-bar-go {
  height: 40px;
  padding: 0 24px;
  border-radius: 20px;
  font-size: 12px;
  letter-spacing: 0;
}
/* 6.2 第二遍：价格在酒名下面一行小字，右边只有加减号；加号是银色的圆 */
.op:not(.wide) .op-item {
  padding: 12px;
  align-items: center;
}
.op:not(.wide) .op-foot {
  display: contents;
}
.op:not(.wide) .op-name,
.op:not(.wide) .op-name-row {
  grid-row: 1;
  font-weight: 400;
}
.op:not(.wide) .op-flavor {
  display: none;
}
.op:not(.wide) .op-price {
  grid-column: 1;
  grid-row: 2;
  font-size: 10px;
  line-height: 14px;
  color: var(--mute);
}
.op:not(.wide) .op-foot .stepper {
  grid-column: 2;
  grid-row: 1 / 3;
  margin: 0;
}
.op:not(.wide) .st-plus {
  background: linear-gradient(180deg, #f6f7fa 0%, #d2d7e3 100%);
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.9), 0 4px 14px rgba(0, 0, 0, 0.35);
  border: 0;
}
.op:not(.wide) .op-bar-go.btn-vapor {
  box-shadow: inset 0 1px 0 rgba(255, 210, 218, 0.25), 0 6px 18px rgba(196, 37, 61, 0.28);
  font-weight: 600;
}
</style>
