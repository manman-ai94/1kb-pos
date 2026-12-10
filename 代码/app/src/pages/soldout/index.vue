<!--
  沽清：酒卖完了标"沽清"，补上了点回"在售"。人人能点，只在在售和沽清之间切；下架要在店铺后台做（要后台管理）。
  入口：店员工作台的"沽清"、点单页右上角的"沽清"。
  上面一排分类（跟点单页一样），下面一行一款：酒名、价格，右边一个小胶囊"在售"（绿点）或"沽清"（红点）。
  点胶囊就切换，不用确认（随时能切回来）。切换中那一行变灰；没切成就切回去，顶上写原因，再重新取一遍酒单（刚被下架的就不列了）。
  下架的不列出来。平板横屏排两列。
  从点单页进来的，回去时点单页自己会重新取酒单。
-->
<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import * as Api from '@/api/bar'
import type { Category, Product } from '@/api/bar'
import type { ApiError } from '@/utils/request'
import { device, measure } from '@/utils/device'
import { getSession } from '@/utils/session'
import { yuan } from '@/utils/format'

/** 酒的三种状态（Product.status）：在售、沽清、下架 */
const ON_SALE = 0
const SOLD_OUT = 1
const OFF_SHELF = 2

const wide = computed(() => device.wide) // 平板横屏：排两列
const top = computed(() => device.top)
const categories = ref<Category[]>([])
const products = ref<Product[]>([])
const activeCat = ref(0)
const loaded = ref(false)
const error = ref('')
/** 正在切的那几款：编号 → 要切成的状态。切换中那一行变灰、点不了 */
const pending = reactive<Record<number, number>>({})
let seq = 0 // 连着取了几次酒单，只认最后一次取回来的

const load = async () => {
  const n = ++seq
  const [cs, ps] = await Promise.all([Api.getCategories(), Api.getProducts()])
  if (n !== seq) return
  // 正在切的那几款，取回来的可能还是切之前的样子：先照要切成的显示
  products.value = ps.filter((p) => p.status !== OFF_SHELF).map((p) => (p.id in pending ? { ...p, status: pending[p.id] } : p))
  categories.value = cs.filter((c) => products.value.some((p) => p.categoryId === c.id))
  if (!categories.value.some((c) => c.id === activeCat.value)) activeCat.value = categories.value[0]?.id || 0
  loaded.value = true
}
onShow(() => {
  if (!getSession()) return uni.reLaunch({ url: '/pages/login/index' })
  measure()
  load().catch((e) => (error.value = (e as ApiError).message))
})

// 在列表里找到这一款改状态（重新取过酒单以后，列表里的已经不是原来那一个对象了）
const setStatus = (id: number, status: number) => {
  const p = products.value.find((x) => x.id === id)
  if (p) p.status = status
}
// 点胶囊：在售的变沽清，沽清的变回在售。先在界面上切过去，没切成再切回来
const toggle = async (p: Product) => {
  if (p.id in pending) return
  const from = p.status
  const to = from === SOLD_OUT ? ON_SALE : SOLD_OUT
  error.value = ''
  pending[p.id] = to
  setStatus(p.id, to)
  let ok = true
  try {
    await Api.soldOut(p.id, to === SOLD_OUT)
  } catch (e) {
    ok = false
    setStatus(p.id, from)
    error.value = (e as ApiError).message
  }
  delete pending[p.id]
  // 没切成：多半是刚被下架、删掉了，或者别的手机刚改过。重新取一遍（下架的就不列了）
  if (!ok) load().catch(() => {})
}

const rows = computed(() =>
  products.value
    .filter((p) => p.categoryId === activeCat.value)
    .map((p) => ({ p, price: yuan(p.price), out: p.status === SOLD_OUT, busy: p.id in pending }))
)
/** 整份酒单里沽清了几款 */
const outCount = computed(() => products.value.filter((p) => p.status === SOLD_OUT).length)
const back = () => uni.navigateBack({ fail: () => uni.reLaunch({ url: '/pages/home/index' }) })
</script>

<template>
  <view class="bp so" :class="{ wide }">
    <!-- 小程序右上角有微信的胶囊按钮：这一行右边让出它的宽度（utils/device.ts 的 capRight；网页版、App 是 0），放不下的小字自己折到下一行 -->
    <view class="so-head" :style="`padding-top: ${top}px; padding-right: ${Math.max(16, device.capRight)}px`">
      <view class="so-back tap" @click="back"><image class="so-back-icon" src="/static/icons/back.svg" /></view>
      <text class="so-title serif">沽清</text>
      <text v-if="outCount" class="so-sub">沽清 {{ outCount }} 款</text>
    </view>

    <scroll-view scroll-x class="so-chips" :show-scrollbar="false">
      <view class="so-chips-row">
        <view v-for="c in categories" :key="c.id" class="chip tap" :class="{ 'is-on': activeCat === c.id }" @click="activeCat = c.id">{{ c.name }}</view>
      </view>
    </scroll-view>
    <text v-if="error" class="so-err">{{ error }}</text>

    <view class="so-list">
      <view v-for="r in rows" :key="r.p.id" class="so-row" :class="{ 'is-out': r.out, 'is-busy': r.busy }">
        <text class="so-name serif">{{ r.p.name }}</text>
        <text class="so-price serif"><text class="money-sign">¥</text>{{ r.price }}</text>
        <view class="so-state tap" @click="toggle(r.p)">
          <view class="so-pill">
            <view class="dot" :class="r.out ? 'dot-red' : 'dot-green'"></view>
            <text>{{ r.out ? '沽清' : '在售' }}</text>
          </view>
        </view>
      </view>
    </view>
    <text v-if="loaded && !products.length" class="so-empty">暂无酒水</text>
  </view>
</template>

<style>
/* 沽清页自己的样式，类名都是 so- 开头 */
.so {
  padding-bottom: 40px;
}
.so-head {
  padding: 14px 16px 0;
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
}
.so-back {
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
.so-back-icon {
  width: 20px;
  height: 20px;
}
.so-title {
  font-size: 30px;
  line-height: 38px;
  font-weight: 600;
  letter-spacing: 0.04em;
  color: #fff;
}
.so-sub {
  font-size: 13px;
  color: var(--mute);
}
.so-chips {
  margin-top: 14px;
  width: 100%;
  white-space: nowrap;
}
.so-chips-row {
  display: flex;
  gap: 10px;
  padding: 0 16px;
}
.so-err {
  display: block;
  margin: 12px 16px 0;
  font-size: 13px;
  color: var(--red);
}
/* 一行一款，平铺，只用细线分开 */
.so-list {
  margin-top: 8px;
  padding: 0 16px;
}
.so-row {
  min-height: 64px;
  display: flex;
  align-items: center;
  gap: 12px;
  border-bottom: 0.5px solid var(--hair);
}
.so-name {
  flex: 1;
  min-width: 0;
  font-size: 17px;
  line-height: 22px;
  font-weight: 600;
  color: #fff;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.so-price {
  flex: none;
  font-size: 17px;
  font-weight: 500;
  color: var(--txt2);
}
/* 胶囊外面包一层，点的范围上下各多 5px，凑够 44 高 */
.so-state {
  flex: none;
  padding: 5px 0 5px 4px;
}
.so-pill {
  height: 34px;
  min-width: 76px;
  padding: 0 14px;
  border-radius: 17px;
  border: 0.5px solid rgba(255, 255, 255, 0.16);
  background: rgba(255, 255, 255, 0.04);
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 7px;
  font-size: 14px;
  color: var(--txt2);
}
/* 沽清的：胶囊淡淡一层红，酒名和价格变淡（跟点单页一样） */
.so-row.is-out .so-pill {
  border-color: rgba(196, 37, 61, 0.5);
  background: rgba(196, 37, 61, 0.12);
  color: var(--red);
}
.so-row.is-out .so-name,
.so-row.is-out .so-price {
  opacity: 0.4;
}
/* 切换中：整行变灰，点不了 */
.so-row.is-busy {
  opacity: 0.45;
  pointer-events: none;
}
.so-empty {
  display: block;
  padding: 80px 0;
  text-align: center;
  font-size: 14px;
  color: var(--mute);
}

/* ---------- 平板横屏：两列 ---------- */
.so.wide .so-head {
  padding-left: 24px;
  padding-right: 24px;
}
.so.wide .so-chips-row {
  padding: 0 24px;
}
.so.wide .so-err {
  margin-left: 24px;
  margin-right: 24px;
}
.so.wide .so-list {
  margin-top: 14px;
  padding: 0 24px;
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  column-gap: 40px;
}
</style>
