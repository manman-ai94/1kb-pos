<!--
  记账（增值模块，店里开通了、这台设备上又给看账和提成，才有这一页）。回答一个问题：收了多少、花了多少、还剩多少。
  上面一张大卡：这个月的结余，下面是收入和支出。可以翻到以前的月份。负数的负号放在 ¥ 前面（−¥150），不写成 ¥−150。
  支出明细：一根按比例分段的条，下面每一类一行（固定的写"固定"，随手记的写几笔，自动算进来的写"自动"）。
    现金支出（钱从钱箱出的）按它的类别并进进货、冰块水果、维修、其他，不单列一类。
  再下面是这个月的每一笔开销：零散开销和现金支出合在一起，现金支出的副标题后面写"· 现金支出"。
    删掉的不真删：整行变淡、金额划线，副标题换成"阿杰 22:10 删"，不算钱，也不算进"几笔"。
    "删"只在能删时有（后端照规矩算好的 canDelete：零散开销别人记的只有店主能删；现金支出照交班的规矩，交了班的只有店主），
    点两下才删，按这一笔是哪种调记账或交班的删除。
  房租、工资、水电这些固定开销每月填一次，只有店主能填。第一个月从第一笔收款那天摊起，开始用之前的月份不算、不提醒、不能填；
    没填的月份沿用最近一次填的。
    要提醒时（后端算好的 needFixed）最上面一张提醒卡片给店主，沿用着的副标题写"暂按 10 月的数算"。
    支出明细下面一行小字：第一个月"固定开销 15 日起摊 · 已摊 16 天"；沿用着的"固定开销暂按 10 月的数算"（只写给不是店主的人，
    店主看提醒卡片，同一件事一屏只说一次）；开始用之前的月份"开始使用前，不算固定开销"；别的跟以前一样。
    填的面板：看的是本月时，标题下面两个小胶囊"11 月 | 12 月"，点"12 月"就是提前填下个月；带出的数写"带出了 10 月的数"。
  平板：左边是结余和支出明细，右边是每一笔开销。
-->
<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import * as Api from '@/api/bar'
import type { LedgerEntry, LedgerSummary } from '@/api/bar'
import ExpenseSheet from '@/components/ExpenseSheet.vue'
import type { ApiError } from '@/utils/request'
import { me } from '@/utils/session'
import { clock, minusSign, monthDay, yuan } from '@/utils/format'
import { entryKey, LEDGER_NAMES, toFen } from '@/utils/ledger'

defineProps<{ wide: boolean }>()

// 支出明细那根条的颜色：从亮到暗的六档银色，花得最多的最亮
const SHADES = ['#f3f4f8', '#d2d7e3', '#9a9ca5', '#74767e', '#525668', '#3d3e44']
const FIXED_ROWS = [
  { key: 'rent', name: '房租' },
  { key: 'salary', name: '工资' },
  { key: 'utility', name: '水电' },
  { key: 'other', name: '其他固定' }
] as const

const data = ref<LedgerSummary | null>(null)
const entries = ref<LedgerEntry[]>([])
const adding = ref(false)
const fixing = ref(false)
const busy = ref(false)
const error = ref('')
/** 删一笔没删成，写在"每一笔"下面 */
const listError = ref('')
/** 固定开销面板：正在填哪个月（形如 2026-12），这个月自己填过没有，没填时带出的是哪个月的数 */
const fixed = reactive({ month: '', rent: '', salary: '', utility: '', other: '', filled: false, from: null as string | null })

// 翻月份翻得快时，只认最后一次取回来的
let loadSeq = 0
const load = async (month?: string) => {
  const m = month || data.value?.month
  const seq = ++loadSeq
  const [summary, list] = await Promise.all([Api.getLedgerSummary(m), Api.getLedgerEntries(m)])
  if (seq !== loadSeq) return
  data.value = summary
  entries.value = list
}
const reloadQuiet = () => {
  load().catch(() => {})
}
onMounted(() => reloadQuiet())

// ---------- 月份 ----------
/** 形如 2026-11 的月份往后推 n 个月（n 是负数就往前推） */
const addMonth = (m: string, n: number) => {
  const [y, mm] = m.split('-').map(Number)
  const d = new Date(y, mm - 1 + n, 1)
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}`
}
/** 几月：10 月；跟正在看的不是同一年的带上年份：2025 年 12 月 */
const monthWord = (m: string) => {
  const [y, mm] = m.split('-').map(Number)
  const year = data.value ? Number(data.value.month.split('-')[0]) : y
  return y === year ? `${mm} 月` : `${y} 年 ${mm} 月`
}
const monthName = computed(() => {
  if (!data.value) return ''
  const [y, m] = data.value.month.split('-')
  return `${y} 年 ${Number(m)} 月`
})
const shift = (d: number) => {
  if (!data.value || (d > 0 && data.value.current)) return
  listError.value = ''
  load(addMonth(data.value.month, d)).catch(() => {})
}

// ---------- 支出明细 ----------
const rows = computed(() => {
  const d = data.value
  if (!d) return []
  return d.categories.map((c, i) => ({
    key: c.key,
    name: LEDGER_NAMES[c.key] || c.key,
    sub: c.kind === 'fixed' ? '固定' : c.kind === 'auto' && !c.count ? '自动' : `${c.count} 笔`,
    minus: minusSign(c.amount),
    money: yuan(Math.abs(c.amount)),
    // 占比不到 1% 的写"<1%"，不写 0%；不是正数的（某一天退得多，手续费冲回来）不写占比
    pct: d.expense <= 0 || c.amount <= 0 ? '' : Math.round((c.amount / d.expense) * 100) >= 1 ? Math.round((c.amount / d.expense) * 100) + '%' : '<1%',
    grow: Math.max(1, Math.round((c.amount / Math.max(1, d.expense)) * 1000)),
    shade: SHADES[Math.min(i, SHADES.length - 1)]
  }))
})
// 支出明细下面那行小字（见最上面的说明）
const hint = computed(() => {
  const d = data.value
  if (!d) return ''
  if (d.beforeStart) return '开始使用前，不算固定开销'
  const borrowed = !d.fixedFilled && d.fixedFrom && !me.owner ? `固定开销暂按 ${monthWord(d.fixedFrom)}的数算` : ''
  // 第一个月：从开始那天摊起（这个月没填、也没得沿用的，没有可摊的，不写）
  if (d.firstMonth && d.startDate && (d.fixedFilled || d.fixedFrom)) {
    const from = `${Number(d.startDate.split('-')[2])} 日起摊 · 已摊 ${d.daysCounted} 天`
    return borrowed ? `${borrowed} · ${from}` : `固定开销 ${from}`
  }
  if (borrowed) return borrowed
  return d.fixedFilled && d.current ? `固定开销摊到今天 · 第 ${d.daysCounted} 天，共 ${d.days} 天` : ''
})

// ---------- 每一笔 ----------
/** 某个时刻是几月几日 */
const dayOfMs = (ms: number) => {
  const d = new Date(ms)
  return `${d.getMonth() + 1}月${d.getDate()}日`
}
/** 删掉的那一笔：阿杰 22:10 删。删的那天跟记的那天不是同一天的，带上日子 */
const removedText = (e: LedgerEntry) => {
  const at = e.removedAt ? (dayOfMs(e.removedAt) === dayOfMs(e.spentAt) ? clock(e.removedAt) : `${dayOfMs(e.removedAt)} ${clock(e.removedAt)}`) : ''
  return [e.removedByName || '', at, '删'].filter(Boolean).join(' ')
}
const list = computed(() =>
  entries.value.map((e) => ({
    key: entryKey(e),
    e,
    title: (LEDGER_NAMES[e.key] || e.key) + (e.note ? ' · ' + e.note : ''),
    // 记在哪个营业日（补记的是补的那天），几点记的，谁记的
    sub: e.removed
      ? removedText(e)
      : `${e.date ? monthDay(e.date) : dayOfMs(e.spentAt)} ${clock(e.spentAt)} · ${e.spentByName || ''}${e.source === 'cash' ? ' · 现金支出' : ''}`,
    minus: minusSign(e.amount),
    money: yuan(Math.abs(e.amount))
  }))
)
/** 几笔：删掉的不算 */
const activeCount = computed(() => entries.value.filter((e) => !e.removed).length)

// 删一笔要点两下：第一下按钮变成"确认删"，三秒内再点一下才真的删，免得手滑。
// 零散开销和现金支出编号会重，认哪一笔用 entryKey
const confirmKey = ref('')
let confirmTimer: ReturnType<typeof setTimeout> | undefined
const removing = ref(false)
const remove = async (e: LedgerEntry) => {
  if (removing.value) return
  const k = entryKey(e)
  if (confirmKey.value !== k) {
    confirmKey.value = k
    if (confirmTimer) clearTimeout(confirmTimer)
    confirmTimer = setTimeout(() => (confirmKey.value = ''), 3000)
    return
  }
  confirmKey.value = ''
  if (confirmTimer) clearTimeout(confirmTimer)
  removing.value = true
  listError.value = ''
  try {
    await Api.deleteLedgerEntry(e)
  } catch (x) {
    // 删过了（别人刚删、或者回包丢了再点）、这一班刚交了：刷新一下，列表上照实显示
    listError.value = (x as ApiError).message
  } finally {
    removing.value = false
    load().catch(() => {})
  }
}

// ---------- 固定开销（只有店主） ----------
// 这个月能不能填：开始用的那个月起（一笔钱都还没收过的店，本月）；开始用之前的不能填。下个月在面板里切过去填
const canFill = computed(() => {
  const d = data.value
  return !!d && me.owner && (d.startDate ? !d.beforeStart : d.current)
})
// 看的是本月时，面板顶上两个小胶囊：本月、下个月
const fixedMonths = computed(() => (data.value?.current ? [data.value.month, addMonth(data.value.month, 1)] : []))
const text = (fen: number) => (fen ? (fen % 100 === 0 ? String(fen / 100) : (fen / 100).toFixed(2)) : '')
// 切月份切得快时，只认最后一次取回来的
let fixedSeq = 0
const loadFixed = async (month: string) => {
  const seq = ++fixedSeq
  const f = await Api.getLedgerFixed(month)
  if (seq !== fixedSeq) return false
  Object.assign(fixed, { month, rent: text(f.rent), salary: text(f.salary), utility: text(f.utility), other: text(f.other), filled: f.filled, from: f.fromMonth || null })
  return true
}
const openFixed = async () => {
  if (!data.value || !me.owner || busy.value) return
  error.value = ''
  try {
    if (await loadFixed(data.value.month)) fixing.value = true
  } catch {
    // 没取到就不打开
  }
}
const pickFixedMonth = async (month: string) => {
  if (busy.value || month === fixed.month) return
  error.value = ''
  try {
    await loadFixed(month)
  } catch (e) {
    error.value = (e as ApiError).message
  }
}
const saveFixed = async () => {
  if (busy.value || !fixed.month) return
  const v = { rent: 0, salary: 0, utility: 0, other: 0 }
  for (const r of FIXED_ROWS) {
    const t = fixed[r.key].trim()
    const fen = t ? toFen(t) : 0
    if (fen < 0) return (error.value = `${r.name}没填对`)
    v[r.key] = fen
  }
  busy.value = true
  error.value = ''
  try {
    await Api.saveLedgerFixed({ month: fixed.month, ...v })
    fixing.value = false
    load().catch(() => {})
  } catch (e) {
    error.value = (e as ApiError).message
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <view class="lg" :class="{ wide }">
    <view class="lg-bar">
      <view class="lg-month">
        <text class="lg-arrow tap" @click="shift(-1)">‹</text>
        <text class="lg-month-name serif">{{ monthName }}</text>
        <text class="lg-arrow tap" :class="{ 'is-off': !data || data.current }" @click="shift(1)">›</text>
      </view>
      <view class="lg-add silver tap" @click="adding = true">记一笔</view>
    </view>

    <view v-if="data" class="lg-body">
      <view class="lg-main-col">
        <!-- 这个月的固定开销要提醒店主：没填的，沿用着以前的数的 -->
        <view v-if="data.needFixed && me.owner" class="card lg-remind tap" @click="openFixed">
          <view class="dot dot-red"></view>
          <view class="lg-remind-info">
            <text class="lg-remind-title">{{ Number(data.month.split('-')[1]) }} 月固定开销未填写</text>
            <text class="lg-remind-sub">{{ data.fixedFrom ? `暂按 ${monthWord(data.fixedFrom)}的数算` : '房租、工资、水电' }}</text>
          </view>
          <text class="lg-remind-go">填写</text>
        </view>

        <view class="card lg-sum">
          <text class="lab">{{ data.current ? '本月结余' : '当月结余' }}</text>
          <view class="serif wk-big lg-big"><text class="wk-big-yen">{{ minusSign(data.balance) }}¥</text><text class="silver-text lg-big-num">{{ yuan(Math.abs(data.balance)) }}</text></view>
          <view class="lg-two">
            <view class="lg-cell">
              <view class="lg-cell-lab"><view class="dot dot-green"></view><text>收入</text></view>
              <text class="lg-cell-num serif">{{ minusSign(data.income) }}<text class="money-sign">¥</text>{{ yuan(Math.abs(data.income)) }}</text>
            </view>
            <view class="lg-cell">
              <view class="lg-cell-lab"><view class="dot dot-red"></view><text>支出</text></view>
              <text class="lg-cell-num serif">{{ minusSign(data.expense) }}<text class="money-sign">¥</text>{{ yuan(Math.abs(data.expense)) }}</text>
            </view>
          </view>
        </view>

        <view class="card lg-detail">
          <view class="lg-detail-head">
            <text class="lab">支出明细</text>
            <text v-if="canFill && !data.needFixed" class="lg-fix tap" @click="openFixed">固定开销</text>
          </view>
          <template v-if="rows.length">
            <view class="lg-ratio">
              <view v-for="r in rows" :key="r.key" class="lg-seg" :style="`flex-grow: ${r.grow}; background: ${r.shade}`"></view>
            </view>
            <view v-for="r in rows" :key="r.key" class="lg-row">
              <view class="lg-row-dot" :style="`background: ${r.shade}`"></view>
              <text class="lg-row-name">{{ r.name }}</text>
              <text class="lg-row-sub">{{ r.sub }}</text>
              <text class="lg-row-amt serif">{{ r.minus }}<text class="money-sign">¥</text>{{ r.money }}</text>
              <text class="lg-row-pct">{{ r.pct }}</text>
            </view>
          </template>
          <text v-else class="wk-empty">这个月还没有支出</text>
        </view>
        <text v-if="hint" class="lg-hint">{{ hint }}</text>
      </view>

      <view class="lg-side-col">
        <view class="lg-list-head"><text class="lab">每一笔</text><text v-if="activeCount" class="lg-count">{{ activeCount }} 笔</text></view>
        <text v-if="listError" class="fm-err lg-list-err">{{ listError }}</text>
        <view class="card lg-list">
          <view v-for="x in list" :key="x.key" class="lg-entry" :class="{ 'is-struck': x.e.removed }">
            <view class="lg-entry-info">
              <text class="lg-entry-title">{{ x.title }}</text>
              <text class="lg-entry-sub">{{ x.sub }}</text>
            </view>
            <text class="lg-entry-amt serif" :class="{ 'struck-amt': x.e.removed }">{{ x.minus }}<text class="money-sign">¥</text>{{ x.money }}</text>
            <text v-if="x.e.canDelete" class="lg-del tap" :class="{ 'is-sure': confirmKey === x.key }" @click="remove(x.e)">{{ confirmKey === x.key ? '确认删' : '删' }}</text>
          </view>
          <text v-if="!list.length" class="wk-empty">进货、冰块水果这些，随手记一笔</text>
        </view>
      </view>
    </view>

    <ExpenseSheet :show="adding" :wide="wide" :list-mine="false" @close="adding = false" @done="reloadQuiet" />

    <!-- 填固定开销 -->
    <view class="mask" :class="{ 'is-open': fixing }" style="z-index: 40" @click="fixing = false"></view>
    <view class="sheet card" :class="{ 'is-open': fixing, 'is-center': wide }" style="z-index: 41">
      <view v-if="!wide" class="sheet-bar"></view>
      <text class="fm-title serif">{{ fixedMonths.length ? '固定开销' : monthName + '固定开销' }}</text>
      <!-- 看的是本月：本月、下个月两个胶囊，点下个月就是提前填 -->
      <view v-if="fixedMonths.length" class="fm-chips">
        <view v-for="m in fixedMonths" :key="m" class="chip tap" :class="{ 'is-on': fixed.month === m }" @click="pickFixedMonth(m)">{{ Number(m.split('-')[1]) }} 月</view>
      </view>
      <text v-if="!fixed.filled && fixed.from" class="lg-prefill">带出了 {{ monthWord(fixed.from) }}的数，对的话直接保存</text>
      <view v-for="r in FIXED_ROWS" :key="r.key" class="lg-fixed-row">
        <text class="lg-fixed-name">{{ r.name }}</text>
        <view class="lg-fixed-box"><text class="lg-fixed-sign">¥</text><input v-model="fixed[r.key]" class="lg-fixed-input" type="digit" placeholder="0" placeholder-style="color: #525668" maxlength="10" /></view>
      </view>
      <text class="lg-prefill">一个月的总数。系统按天数平摊到每一天</text>
      <text v-if="error" class="fm-err">{{ error }}</text>
      <view class="btn btn-silver tap fm-go" :class="{ 'btn-off': busy }" @click="saveFixed">保存</view>
    </view>
  </view>
</template>

<style>
.lg-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.lg-month {
  display: flex;
  align-items: center;
  gap: 2px;
}
.lg-arrow {
  width: 36px;
  height: 36px;
  text-align: center;
  line-height: 34px;
  font-size: 22px;
  color: var(--txt2);
}
.lg-arrow.is-off {
  opacity: 0.25;
}
.lg-month-name {
  font-size: 17px;
  font-weight: 600;
  color: #fff;
}
.lg-add {
  height: 34px;
  padding: 0 16px;
  border-radius: 17px;
  display: flex;
  align-items: center;
  font-size: 14px;
  font-weight: 600;
  letter-spacing: 0.04em;
}
.lg-remind {
  margin-top: 12px;
  min-height: 68px;
  padding: 0 18px;
  border-radius: 20px;
  display: flex;
  align-items: center;
  gap: 12px;
}
.lg-remind-info {
  flex: 1;
  min-width: 0;
}
.lg-remind-title {
  display: block;
  font-size: 16px;
  line-height: 22px;
  font-weight: 600;
  color: #fff;
}
.lg-remind-sub {
  display: block;
  font-size: 13px;
  color: var(--mute);
}
.lg-remind-go {
  flex: none;
  height: 34px;
  padding: 0 16px;
  border-radius: 17px;
  border: 1px solid rgba(255, 255, 255, 0.24);
  font-size: 14px;
  line-height: 32px;
  color: var(--txt);
}
.lg-sum {
  margin-top: 12px;
  border-radius: 20px;
  padding: 16px 18px;
}
.lg-big {
  margin-top: 4px;
}
.lg-big-num {
  font-size: 52px;
  line-height: 58px;
  letter-spacing: -0.01em;
}
.lg-two {
  margin-top: 14px;
  border-top: 0.5px solid var(--hair);
  padding-top: 12px;
  display: flex;
}
.lg-cell {
  flex: 1;
}
.lg-cell-lab {
  display: flex;
  align-items: center;
  gap: 7px;
  font-size: 12px;
  color: var(--mute);
}
.lg-cell-num {
  display: block;
  margin-top: 4px;
  font-size: 20px;
  font-weight: 600;
}
.lg-detail {
  margin-top: 12px;
  border-radius: 20px;
  padding: 16px 18px 2px;
}
.lg-detail-head {
  display: flex;
  align-items: center;
}
.lg-fix {
  margin-left: auto;
  font-size: 13px;
  color: var(--txt2);
  text-decoration: underline;
}
.lg-ratio {
  margin-top: 12px;
  margin-bottom: 6px;
  display: flex;
  gap: 3px;
}
.lg-seg {
  flex-basis: 0;
  min-width: 5px;
  height: 8px;
  border-radius: 4px;
}
.lg-row {
  height: 46px;
  display: flex;
  align-items: center;
  gap: 10px;
  border-bottom: 0.5px solid var(--hair);
}
.lg-row:last-child {
  border-bottom: 0;
}
.lg-row-dot {
  width: 8px;
  height: 8px;
  flex: none;
  border-radius: 8px;
}
.lg-row-name {
  font-size: 15px;
}
.lg-row-sub {
  font-size: 12px;
  color: var(--mute);
}
.lg-row-amt {
  margin-left: auto;
  font-size: 16px;
  font-weight: 500;
}
.lg-row-pct {
  width: 36px;
  text-align: right;
  font-size: 12px;
  color: var(--mute);
}
.lg-hint {
  display: block;
  margin-top: 10px;
  padding: 0 6px;
  font-size: 12px;
  color: var(--mute);
}
.lg-list-head {
  margin-top: 18px;
  height: 24px;
  padding: 0 6px;
  display: flex;
  align-items: center;
}
.lg-count {
  margin-left: auto;
  font-size: 13px;
  color: var(--mute);
}
.lg-list-err {
  margin-top: 6px;
  padding: 0 6px;
}
.lg-list {
  margin-top: 10px;
  border-radius: 20px;
  padding: 2px 18px;
}
.lg-entry {
  min-height: 60px;
  display: flex;
  align-items: center;
  gap: 12px;
  border-bottom: 0.5px solid var(--hair);
}
.lg-entry:last-child {
  border-bottom: 0;
}
.lg-entry-info {
  flex: 1;
  min-width: 0;
}
.lg-entry-title {
  display: block;
  font-size: 15px;
  line-height: 21px;
  color: #fff;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.lg-entry-sub {
  display: block;
  margin-top: 1px;
  font-size: 12px;
  color: var(--mute);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.lg-entry-amt {
  flex: none;
  font-size: 17px;
  font-weight: 600;
}
.lg-del {
  flex: none;
  height: 30px;
  padding: 0 12px;
  border-radius: 15px;
  border: 0.5px solid rgba(255, 255, 255, 0.2);
  font-size: 13px;
  line-height: 30px;
  color: var(--txt2);
}
.lg-del.is-sure {
  border-color: rgba(196, 37, 61, 0.6);
  color: var(--red);
}
/* 填固定开销的面板 */
.lg-prefill {
  display: block;
  margin-top: 8px;
  font-size: 13px;
  color: var(--mute);
}
.lg-fixed-row {
  margin-top: 12px;
  display: flex;
  align-items: center;
  gap: 12px;
}
.lg-fixed-name {
  width: 76px;
  flex: none;
  font-size: 16px;
  color: var(--txt);
}
.lg-fixed-box {
  flex: 1;
  min-width: 0;
  height: 48px;
  padding: 0 14px;
  border-radius: 14px;
  background: rgba(255, 255, 255, 0.05);
  border: 0.5px solid rgba(255, 255, 255, 0.14);
  display: flex;
  align-items: center;
}
.lg-fixed-sign {
  margin-right: 8px;
  color: var(--txt2);
}
.lg-fixed-input {
  flex: 1;
  min-width: 0;
  height: 40px;
  font-size: 18px;
  color: #fff;
}
/* 平板横屏：左边是结余和支出明细，右边是每一笔 */
.lg.wide .lg-body {
  display: flex;
  align-items: flex-start;
  gap: 20px;
}
.lg.wide .lg-main-col {
  flex: 1;
  min-width: 0;
}
.lg.wide .lg-side-col {
  width: 420px;
  flex: none;
}
.lg.wide .lg-list-head {
  margin-top: 12px;
}
</style>
