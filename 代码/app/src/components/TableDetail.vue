<!--
  一张桌的详情。手机上从底部滑出，平板上在右边一整栏。
  减法（2026-12-08，只改手机，平板 wide 照原来）：
    空闲：按钮写"开台点单"，开了台由桌台页直接进点单页（平板还是"开台"，开完在右边一栏点"点单"）。
    下单以后：底下"还差 ¥72"那一行不写了（钱已经写在"结账 ¥72"按钮上），已结清的"已收"、多收的"多收"照写；
      状态那一行只写"已开台 · 刚刚 · 2 人"，开台的时间和人不写（下面第一轮已经写了）；开台的人一轮都没点过时，
      后面接"小王 开台"；还没点单时照原来写全。
    面板有多少内容就多高：不靠撑满（小程序里组件外面多一层壳，撑满不生效，按钮会停在半中间、下面空半屏），
      酒多了中间那一块自己滑（td-scroll 给了最高多少）。
  空闲：选人数，开台。
  已开台：看得到每一轮点了什么、还差多少；可以点单（加单）、换桌并台；还没点酒的可以撤台。
    2026-12-09 起取消了"待出品"（用户定）：下单就算交给吧台，吧台凭小票做、上。每一轮旁边不再有"出品"按钮，清台也不再多问那一下。
    点一样酒，可以把它退掉或者送给客人（由外面的页面弹出面板来做）。
    反结账中的单（结清过、又打开来改的）：标题行多一个红色"反结账"；不能换桌、并台、撤台（后端也拦）。
    反结账改少了、已经多收的，底下写"多收"（红）。
  已结清还没清台：点酒不弹退单赠送；底下是已收；右上角"反结账"（能反结账的人才有）；
    按钮是"加单"（去点单页，下单时后端接一张新单）和"清台"。
    整改 E：先付后喝的客人走的时候才存酒，右上角多一个"存酒"（店里开通了存酒才有）。"存酒""反结账"两样都有时右上角写"更多"，
    点开是这两行（反结账照样点两下）；只有一样时直接显示那一样。点"存酒"发 wine，由桌台页打开新增存酒面板（不套在详情里）。
    进行中的桌不在这里存（去结账页存）。
    在单上存酒只能存 7 天内的单（小事 5：这张单的营业日在今天往前 7 天以内，含今天）：超过的不出"存酒"，要存从存酒页新增。
      看后端回的 recent（老后端没回当在 7 天内，真存时后端照样拦）。
  撤台、反结账都要点两下：第一下变成"确认……"，3 秒不点自己恢复。清台一下就清（12-09 以前还有没出品的要点两下）。
  团购套餐（整改 C）：套餐那一行画成"套餐"：名字、平台小标签、× 份数、金额；下面缩进几行小字是它的几杯（"金汤力 × 2"，后面灰字是规格），
    不写钱、点了没反应。还在单上的每一份都收了券，名字后面一个灰色小字"已收券"。点套餐那一行弹退单面板（套餐只能退单，
    岗位不能退单的点了没反应）。套餐里的杯只画在它的套餐下面，不单独出现。
  整改 D：点一样酒时，把它那一轮出没出品、是不是反结账时的补单一起带出去（退单面板据此写"出品后退"，能改成"还没做"）。
-->
<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue'
import { KIND_IN_SET, KIND_SET } from '@/api/bar'
import type { Batch, Order, OrderDetail, OrderItem, Table } from '@/api/bar'
import { clock, img, since, yuan } from '@/utils/format'
import { PLATFORM } from '@/utils/groupon'
import { me } from '@/utils/session'

const props = defineProps<{
  table: Table | null
  areaName: string
  /** 占着这张桌的单：进行中的，或者已结清还没清台的。空闲是空 */
  order: Order | null
  detail: OrderDetail | null
  now: number
  busy: boolean
  error: string
  /** 平板横屏（右边一整栏）。手机上是假：按钮写"开台点单"，面板有多少内容就多高 */
  wide?: boolean
}>()
const emit = defineEmits<{
  (e: 'open', guests: number): void
  (e: 'cancel'): void
  (e: 'order'): void
  (e: 'transfer'): void
  (e: 'pay'): void
  /** 点了一样酒：made 它那一轮出品了没有，backfill 那一轮是不是反结账时的补单 */
  (e: 'adjust', item: OrderItem, made: boolean, backfill: boolean): void
  (e: 'clear'): void
  (e: 'reopen'): void
  /** 已结清没清台的桌，右上角点了"存酒" */
  (e: 'wine'): void
}>()

const guests = ref(2)
// 已结清的桌右上角"更多"点开了（存酒、反结账两样都有时才有"更多"）
const more = ref(false)
// 要点两下的按钮现在哪一个在等第二下：cancel 撤台、reopen 反结账
const armed = ref<'' | 'cancel' | 'reopen'>('')
let armTimer: ReturnType<typeof setTimeout> | undefined
const disarm = () => {
  armed.value = ''
  if (armTimer) clearTimeout(armTimer)
}
const arm = (key: 'cancel' | 'reopen') => {
  disarm()
  armed.value = key
  armTimer = setTimeout(() => (armed.value = ''), 3000)
}
onUnmounted(disarm)
// 换了一张桌、单子换了样子（结清了、反结账了），人数和"确认……"都回到初始状态。
// 比的是一串字：每 15 秒重新取一遍单子，单子对象换了新的但还是同一张、同一个样子，不能把"确认……"冲掉
watch(
  () => `${props.table?.id}|${props.order?.id}|${props.order?.status}|${props.order?.reopened}`,
  () => {
    guests.value = Math.min(2, props.table?.seats || 2)
    disarm()
    more.value = false
  },
  { immediate: true }
)
const step = (d: number) => (guests.value = Math.min(99, Math.max(1, guests.value + d)))

/** 已结清、还没清台 */
const settled = computed(() => props.order?.status === 1)
/** 反结账中 */
const reopened = computed(() => !!props.order && props.order.status === 0 && props.order.reopened)
const hasItems = computed(() => (props.order?.itemCount || 0) > 0)
/** 还差多少：反结账改少了是负数（多收） */
const unpaid = computed(() => props.order?.unpaid || 0)
// 底下那一行：已结清的是已收；进行中的是还差，多收了写多收
const total = computed(() => {
  const o = props.order
  if (!o) return { lab: '', money: '', over: false }
  if (settled.value) return { lab: '已收', money: yuan(o.paid), over: false }
  if (unpaid.value < 0) return { lab: '多收', money: yuan(-unpaid.value), over: true }
  return { lab: '还差', money: yuan(unpaid.value), over: false }
})
// 手机上进行中的单不写"还差"那一行：钱已经写在"结账 ¥72"按钮上。已结清的"已收"、多收的"多收"没有别处写，照写。平板照原来都写
const showTotal = computed(() => !!props.wide || settled.value || unpaid.value < 0)
// "已开台 · 刚刚 · 2 人"后面那半截。平板、还没点单的：开台的时间和人（照原来）。
// 手机上点了单的：不写（下面第一轮写着几点、谁点的）；开台的人一轮都没点过，才接一句"小王 开台"（单还没取到时先不写，免得闪一下）
const openTail = computed(() => {
  const o = props.order
  if (!o) return ''
  if (props.wide || !hasItems.value) return ` · ${clock(o.openedAt)} · ${o.openedByName}`
  const rounds = props.detail?.batches
  if (!rounds || rounds.some((b) => b.orderedByName === o.openedByName)) return ''
  return ` · ${o.openedByName} 开台`
})

const cancel = () => {
  if (props.busy) return
  if (armed.value !== 'cancel') return arm('cancel')
  disarm()
  emit('cancel')
}
// 清台一下就清（12-09 取消待出品以前，还有没出品的要多确认一下）
const clear = () => {
  if (props.busy) return
  disarm()
  emit('clear')
}
const reopen = () => {
  if (props.busy) return
  if (armed.value !== 'reopen') return arm('reopen')
  disarm()
  more.value = false
  emit('reopen')
}
// 已结清没清台的桌右上角：存酒（店里开通了存酒，而且这张单在 7 天内）、反结账（能反结账的人）。两样都有时收进"更多"
const canWine = computed(() => settled.value && me.modules.includes('wine') && props.order?.recent !== false)
const canReopen = computed(() => settled.value && !!props.order?.canReopen)
const toggleMore = () => {
  more.value = !more.value
  if (!more.value && armed.value === 'reopen') disarm()
}
const closeMore = () => {
  more.value = false
  if (armed.value === 'reopen') disarm()
}
const wine = () => {
  if (props.busy) return
  closeMore()
  emit('wine')
}
// 已结清的单点酒不弹退单赠送。套餐只能退单：岗位不能退单的，点套餐没反应。
// 这一轮出没出品、是不是补单一起带出去：退单面板据此写"出品后退"
const adjust = (item: OrderItem, b: Pick<Batch, 'made' | 'backfill'>) => {
  if (settled.value) return
  if (item.kind === KIND_SET && !me.perms.canVoid) return
  emit('adjust', item, !!b.made, !!b.backfill)
}
// 新下的一轮排在最上面。套餐里的几杯不单独列，挂在它的套餐下面
const batches = computed(() =>
  [...(props.detail?.batches || [])].reverse().map((b) => {
    const cupsOf = new Map<number, OrderItem[]>()
    for (const i of b.items) {
      if (i.kind !== KIND_IN_SET || !i.parentId) continue
      cupsOf.set(i.parentId, [...(cupsOf.get(i.parentId) || []), i])
    }
    return {
      ...b,
      time: clock(b.orderedAt),
      items: b.items
        .filter((i) => i.kind !== KIND_IN_SET)
        .map((i) => {
          // live 是还在单上的份数（退掉的不算）；全退掉的那一行变灰
          const live = i.quantity - i.voidQuantity
          const isSet = i.kind === KIND_SET
          return {
            ...i,
            src: isSet ? '' : img(i.picUrl),
            money: yuan(i.amount),
            live,
            isSet,
            platform: isSet ? PLATFORM[i.grouponPlatform || 0] || '' : '',
            // 套餐：还在单上的每一份都收了券
            recorded: isSet && live > 0 && (i.couponCount || 0) >= live,
            cups: isSet
              ? (cupsOf.get(i.id) || []).map((c) => ({ id: c.id, text: `${c.productName} × ${c.quantity - c.voidQuantity}`, spec: c.specText || '' }))
              : []
          }
        })
    }
  })
)
</script>

<template>
  <view v-if="table" class="td" :class="{ 'is-fit': !wide }">
    <view class="td-head">
      <text class="td-no serif">{{ table.no }}</text>
      <text class="td-sub">{{ areaName }} · {{ table.seats }} 人</text>
      <text v-if="reopened" class="tg tg-red td-tag">反结账</text>
      <!-- 右上角：进行中的单换桌并台；已结清的单存酒、反结账（两样都有时收进"更多"） -->
      <text v-if="order && !settled && !reopened" class="td-link tap" @click="emit('transfer')">换桌 · 并台</text>
      <view v-else-if="canWine && canReopen" class="mo td-more">
        <text class="td-link tap" @click="toggleMore">更多</text>
        <view v-if="more" class="mo-catch" @click="closeMore"></view>
        <view v-if="more" class="mo-menu is-down glass">
          <view class="mo-item tap" @click="wine">存酒</view>
          <view class="mo-item tap" :class="{ 'is-sure': armed === 'reopen' }" @click="reopen">{{ armed === 'reopen' ? '确认反结账' : '反结账' }}</view>
        </view>
      </view>
      <text v-else-if="canWine" class="td-link tap" @click="wine">存酒</text>
      <text v-else-if="canReopen" class="td-link tap" :class="{ 'is-armed': armed === 'reopen' }" @click="reopen">{{ armed === 'reopen' ? '确认反结账' : '反结账' }}</text>
    </view>

    <template v-if="order">
      <view class="td-state">
        <template v-if="settled">
          <view class="dot dot-green"></view>
          <text style="color: var(--green)">已结清{{ order.closedAt ? ' · ' + clock(order.closedAt) : '' }}</text>
          <text class="mute">· {{ order.guests }} 人 · {{ order.openedByName }}</text>
        </template>
        <template v-else>
          <view class="dot dot-amber"></view>
          <text style="color: var(--amber)">已开台 · {{ since(order.openedAt, now) }}</text>
          <text class="mute">· {{ order.guests }} 人{{ openTail }}</text>
        </template>
      </view>

      <scroll-view scroll-y class="td-scroll">
        <view v-if="!hasItems" class="td-empty mute">还没点单</view>
        <view v-for="b in batches" :key="b.id" class="td-batch">
          <view class="td-batch-head">
            <text class="lab">第 {{ b.batchNo }} 轮 · {{ b.time }} · {{ b.orderedByName }}</text>
            <text v-if="b.itemCount === 0" class="td-made-done">已退</text>
            <text v-else-if="b.backfill" class="td-made-done">补单</text>
          </view>
          <text v-if="b.remark" class="td-remark">{{ b.remark }}</text>
          <view v-for="i in b.items" :key="i.id">
            <view class="td-item" :class="{ tap: !settled, 'is-gone': i.live === 0 }" @click="adjust(i, b)">
              <image v-if="i.src" class="td-pic" :src="i.src" mode="aspectFill" />
              <view v-else class="td-pic td-pic-blank serif">{{ i.isSet ? '团' : i.productName.slice(0, 1) }}</view>
              <view class="td-item-info">
                <!-- 套餐：名字、平台、已收券 -->
                <view v-if="i.isSet" class="td-set-head">
                  <text class="td-item-name serif">{{ i.productName }}</text>
                  <text class="gp-tag">{{ i.platform }}</text>
                  <text v-if="i.recorded" class="td-set-done">已收券</text>
                </view>
                <text v-else class="td-item-name serif">{{ i.productName }}</text>
                <view v-if="(!i.isSet && i.specText) || i.voidQuantity || i.giftQuantity" class="td-item-sub">
                  <text v-if="i.giftQuantity" class="td-mark td-mark-gift">赠 {{ i.giftQuantity }}</text>
                  <text v-if="i.voidQuantity" class="td-mark">退 {{ i.voidQuantity }}</text>
                  <text v-if="!i.isSet && i.specText" class="td-item-spec">{{ i.specText }}</text>
                </view>
              </view>
              <text class="td-item-qty">× {{ i.live }}</text>
              <text class="td-item-amt serif"><text class="money-sign">¥</text>{{ i.money }}</text>
            </view>
            <!-- 套餐里的几杯：缩进的小字，不写钱、点了没反应 -->
            <view v-if="i.cups.length" class="td-cups" :class="{ 'is-gone': i.live === 0 }">
              <view v-for="c in i.cups" :key="c.id" class="td-cup">
                <text>{{ c.text }}</text>
                <text v-if="c.spec" class="td-item-spec">{{ c.spec }}</text>
              </view>
            </view>
          </view>
        </view>
      </scroll-view>

      <view v-if="showTotal" class="td-total">
        <text class="lab">{{ total.lab }}</text>
        <view class="serif td-amt">
          <text class="td-yen">¥</text>
          <text class="td-num" :class="total.over ? 'is-over' : 'silver-text'">{{ total.money }}</text>
        </view>
      </view>
      <text v-if="error" class="td-err">{{ error }}</text>
      <view class="td-actions">
        <!-- 已结清：加单（接新单）、清台 -->
        <template v-if="settled">
          <view class="btn btn-ghost tap td-side-btn" :class="{ 'btn-off': busy }" @click="emit('order')">加单</view>
          <view class="btn btn-silver tap td-main-btn" :class="{ 'btn-off': busy }" @click="clear">
            清台
          </view>
        </template>
        <!-- 还没点酒（反结账的不能撤台）：撤台、点单 -->
        <template v-else-if="!hasItems && !reopened">
          <view class="btn btn-ghost tap td-side-btn" :class="{ 'btn-off': busy }" @click="cancel">{{ armed === 'cancel' ? '确认撤台' : '撤台' }}</view>
          <view class="btn btn-silver tap td-main-btn" @click="emit('order')">点单</view>
        </template>
        <template v-else>
          <view class="btn btn-ghost tap td-side-btn" @click="emit('order')">加单</view>
          <view class="btn btn-vapor tap td-main-btn" @click="emit('pay')">{{ unpaid > 0 ? `结账 ¥${yuan(unpaid)}` : '结账' }}</view>
        </template>
      </view>
    </template>

    <template v-else>
      <view class="td-state"><view class="dot"></view><text class="mute">空闲</text></view>
      <view class="td-guests">
        <text class="lab">人数</text>
        <view class="stepper stepper-lg" style="margin-left: auto">
          <view class="st-btn tap" @click="step(-1)"><image class="st-icon" src="/static/icons/minus.svg" /></view>
          <text class="st-num serif">{{ guests }}</text>
          <view class="st-btn st-plus tap" @click="step(1)"><image class="st-icon" src="/static/icons/plus-dark.svg" /></view>
        </view>
      </view>
      <text v-if="error" class="td-err">{{ error }}</text>
      <view class="td-actions td-open">
        <view class="btn btn-vapor tap td-main-btn" :class="{ 'btn-off': busy }" @click="emit('open', guests)">{{ wide ? '开台' : '开台点单' }}</view>
      </view>
    </template>
  </view>
</template>

<style>
.td {
  display: flex;
  flex-direction: column;
  flex: 1;
  min-height: 0;
  height: 100%;
}
.td-head {
  display: flex;
  align-items: baseline;
}
.td-no {
  font-size: 36px;
  line-height: 44px;
  font-weight: 600;
  color: #fff;
}
.td-sub {
  margin-left: 14px;
  font-size: 14px;
  color: var(--mute);
}
.td-tag {
  margin-left: 10px;
  align-self: center;
}
.td-link {
  margin-left: auto;
  font-size: 14px;
  color: var(--txt2);
}
.td-link.is-armed {
  font-weight: 600;
  color: var(--red);
}
/* 右上角的"更多"：菜单往下开、跟右边对齐（App.vue 的 mo） */
.td-more {
  margin-left: auto;
}
.td-more .td-link {
  margin-left: 0;
}
.td-state {
  margin-top: 8px;
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  font-size: 13px;
  line-height: 18px;
}
.td-scroll {
  flex: 1;
  min-height: 0;
  margin-top: 12px;
}
.td-empty {
  padding: 36px 0;
  text-align: center;
  font-size: 14px;
}
.td-batch {
  padding-bottom: 6px;
}
.td-batch-head {
  height: 40px;
  display: flex;
  align-items: center;
}
.td-made-done {
  margin-left: auto;
  font-size: 12px;
  color: var(--mute);
}
.td-remark {
  display: block;
  margin-bottom: 4px;
  padding: 8px 12px;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.05);
  font-size: 13px;
  color: var(--txt2);
}
.td-item {
  min-height: 56px;
  display: flex;
  align-items: center;
  gap: 12px;
}
.td-pic {
  width: 42px;
  height: 42px;
  flex: none;
  border-radius: 9px;
  background: #111;
}
.td-pic-blank {
  background: rgba(255, 255, 255, 0.06);
  border: 0.5px solid var(--hair);
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 15px;
  color: var(--txt2);
}
.td-item-info {
  flex: 1;
  min-width: 0;
}
.td-item-name {
  display: block;
  font-size: 16px;
  font-weight: 600;
}
.td-item-sub {
  margin-top: 3px;
  display: flex;
  align-items: center;
  gap: 6px;
}
.td-item-spec {
  font-size: 12px;
  color: var(--mute);
}
/* 小标签：这样酒退了几份、送了几份 */
.td-mark {
  height: 18px;
  padding: 0 7px;
  border-radius: 9px;
  border: 0.5px solid rgba(255, 255, 255, 0.22);
  display: inline-flex;
  align-items: center;
  flex: none;
  font-size: 11px;
  color: var(--txt2);
}
/* 赠送用实心的浅色标签，退单用空心的。不另外占一种点缀色 */
.td-mark-gift {
  border-color: transparent;
  background: rgba(255, 255, 255, 0.16);
  color: #fff;
}
/* 全退掉的那一行 */
.td-item.is-gone .td-pic,
.td-item.is-gone .td-item-name,
.td-item.is-gone .td-item-qty,
.td-item.is-gone .td-item-amt {
  opacity: 0.38;
}
.td-item.is-gone .td-item-name {
  text-decoration: line-through;
}
.td-item-qty {
  font-size: 13px;
  color: var(--mute);
}
/* 团购套餐那一行：名字后面一个平台的小标签，收齐了券再跟一个灰色小字"已收券" */
.td-set-head {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.td-set-head .td-item-name {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.td-set-done {
  flex: none;
  font-size: 12px;
  color: var(--mute);
}
.td-item.is-gone .gp-tag {
  opacity: 0.38;
}
/* 套餐里的几杯：跟套餐名对齐（让开图片的宽度），小字 */
.td-cups {
  padding: 0 0 8px 54px;
}
.td-cup {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  line-height: 20px;
  color: var(--txt2);
}
.td-cups.is-gone {
  opacity: 0.38;
}
.td-item-amt {
  width: 64px;
  text-align: right;
  font-size: 16px;
  font-weight: 500;
}
.td-total {
  border-top: 0.5px solid var(--hair);
  padding-top: 14px;
  display: flex;
  align-items: flex-end;
}
.td-total .lab {
  padding-bottom: 8px;
}
.td-amt {
  margin-left: auto;
  font-weight: 600;
}
.td-yen {
  font-size: 18px;
  margin-right: 3px;
  color: var(--txt2);
}
.td-num {
  font-size: 40px;
  line-height: 46px;
}
/* 多收：金额用红色 */
.td-num.is-over {
  color: var(--red);
}
.td-guests {
  margin-top: 26px;
  display: flex;
  align-items: center;
}
.td-err {
  margin-top: 12px;
  font-size: 13px;
  color: var(--red);
}
.td-actions {
  margin-top: 14px;
  display: flex;
  gap: 12px;
}
.td-side-btn {
  width: 124px;
  flex: none;
}
.td-main-btn {
  flex: 1;
}
/* 空闲时的"开台"：平板上右边一整栏高，按钮推到最底下 */
.td-open {
  margin-top: auto;
}
/*
 * 手机上从底部滑出（is-fit）：面板有多少内容就多高，不靠撑满。
 * 小程序里组件外面多一层壳，flex: 1、height: 100% 传不到这一层，原来按钮停在半中间、下面空半屏（空闲时加减号紧贴着"开台"）。
 * 酒多了中间那一块自己滑：最高 = 面板最高（88vh）减去上下固定的几样（小横条、桌号、状态、已收或多收那一行、报错、按钮、留白、底部安全区）
 */
.td.is-fit {
  flex: none;
  height: auto;
}
.td.is-fit .td-scroll {
  flex: none;
  max-height: calc(88vh - 330px - env(safe-area-inset-bottom));
}
.td.is-fit .td-empty {
  padding: 22px 0 14px;
}
.td.is-fit .td-open {
  margin-top: 24px;
}

/* ============ 手机：6.2 照原型的桌台面板 ============ */
.td.is-fit .td-head {
  padding: 8px 0 0;
  align-items: center;
}
.td.is-fit .td-no {
  font-size: 20px;
  line-height: 28px;
  font-weight: 600;
  letter-spacing: 0;
}
.td.is-fit .td-sub {
  font-size: 12px;
  color: var(--mute);
}
.td.is-fit .td-link {
  height: 30px;
  line-height: 30px;
  padding: 0 12px;
  border-radius: 15px;
  font-size: 12px;
  color: #cfd2dc;
  background: rgba(255, 255, 255, 0.06);
  border: 0.5px solid rgba(255, 255, 255, 0.09);
}
.td.is-fit .td-state {
  margin-top: 6px;
  padding-bottom: 12px;
  font-size: 11px;
  border-bottom: 0.5px solid rgba(255, 255, 255, 0.06);
}
.td.is-fit .td-batch-head {
  margin-top: 10px;
  height: auto;
  min-height: 0;
}
.td.is-fit .td-batch-head .lab {
  font-size: 10px;
  color: #6a6e80;
}
.td.is-fit .td-pic {
  display: none;
}
.td.is-fit .td-item {
  display: grid;
  grid-template-columns: 1fr auto;
  gap: 0 8px;
  align-items: center;
  height: auto;
  min-height: 0;
  padding: 12px 0;
  border-bottom: 0.5px solid rgba(255, 255, 255, 0.06);
}
.td.is-fit .td-item-info {
  grid-column: 1;
  grid-row: 1 / 3;
  margin: 0;
  min-width: 0;
}
.td.is-fit .td-item-name {
  font-size: 13px;
  line-height: 18px;
  font-weight: 500;
  color: var(--txt);
}
.td.is-fit .td-item-sub {
  margin-top: 2px;
}
.td.is-fit .td-item-spec {
  font-size: 10px;
  color: #6a6e80;
}
.td.is-fit .td-item-amt {
  grid-column: 2;
  grid-row: 1;
  width: auto;
  text-align: right;
  font-size: 13px;
  line-height: 18px;
  font-weight: 400;
  color: var(--txt);
}
.td.is-fit .td-item-qty {
  grid-column: 2;
  grid-row: 2;
  width: auto;
  margin: 0;
  text-align: right;
  font-size: 10px;
  line-height: 14px;
  color: #525668;
}
.td.is-fit .td-actions {
  display: grid;
  grid-template-columns: 1fr 2fr;
  gap: 8px;
  margin-top: 0;
  padding-top: 16px;
  border-top: 0.5px solid rgba(255, 255, 255, 0.08);
}
.td.is-fit .td-actions.td-open {
  grid-template-columns: 1fr;
  border-top: 0;
}
.td.is-fit .td-side-btn,
.td.is-fit .td-main-btn {
  width: auto;
  flex: none;
  font-size: 12px;
}
/* 6.2 第三遍：底下那一条是通栏的深色底，按钮 42 高（原型 py-3 加 1px 边） */
.td.is-fit .td-actions {
  margin: 0 -20px;
  padding: 16px 20px calc(16px + env(safe-area-inset-bottom));
  background: #0b0b10;
  border-top: 1px solid rgba(255, 255, 255, 0.08);
}
.td.is-fit .td-actions.td-open {
  border-top: 0;
  background: transparent;
}
.td.is-fit .td-side-btn,
.td.is-fit .td-main-btn {
  height: 42px;
  border-radius: 21px;
  border-width: 1px;
}
.td.is-fit .td-head {
  padding-top: 12px;
}
.td.is-fit .td-item,
.td.is-fit .td-state {
  border-bottom-width: 1px;
}
.td.is-fit .td-item-qty {
  line-height: 15px;
}
.td.is-fit .td-link {
  border-width: 1px;
}
</style>
