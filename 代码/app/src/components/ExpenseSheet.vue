<!--
  记一笔：随手记一笔开销（进货、冰块水果、维修、其他）。店里人人都能记。记账页和店员工作台共用这一个面板。
  "付款方式"一个胶囊"现金支出"（钱是从钱箱拿的就点上，再点一下取消）：
    点上了，直接记成交班那边的一笔现金支出（api/bar.ts 的 addShiftExpense）：跟交班页记的是同一份，交班单从应有现金里扣，
    记账照样读得到、按类别算进去，一笔钱只算一次。没有进行中的班时后端报"现在没有进行中的班"，写在按钮上面。
    钱箱里的钱只记在进行中这一班，所以点上了"哪天花的"那一排收起来（只能是今天），最下面那行"交班页记过的……"也不显示。
  没点"现金支出"：记成记账里的一笔零散开销（addLedgerExpense），可以补记昨天的。
  操作编号：同一次记一笔只记一份。回包丢了、报错了，填的东西和编号都留着：关了面板、切走页面再打开也在，再点"记下"还是同一次。
    改了后端查重比的那几样（金额、类别、说明，零散开销还有"今天"还是"昨天"；换了付款方式也算），就换一个新编号；
    记成了、或者后端报"操作编号重复了"才清掉。没有没记成的那一次时，打开是一张空的。换了人登录也清掉。
    "昨天"是哪一天，在点"记下"那一刻定下、跟着编号留着：回包丢了、营业日换了天（交了班、过了早上 6 点）再点，补记的还是那一天，
    后端认得出是同一次；记今天的不带日子，后端只看那一笔当时也是记今天的，换了天再点也认得出。
  "今天记的"（店员从工作台打开时才有）：我今天动手记的每一笔（零散开销加现金支出，删掉的也列）。
    补记成昨天的写"昨天"，现金支出写"现金支出"；删掉的整行变淡、金额划线，写"22:10 删"；
    "删"只在能删时有（后端照规矩算好的 canDelete），点两下才删，按这一笔是哪种调记账或交班的删除。
-->
<script lang="ts">
import { reactive } from 'vue'
import { ridKeeper } from '@/utils/rid'

// 下面几样所有"记一笔"面板共用（记账页的、店员工作台的），面板关了、页面切走了也还在（见上面"操作编号"）。
/** 填到一半、或者上一次没记成的那一笔 */
const draft = reactive({ amount: '', category: 0, note: '', yesterday: false, cash: false })
/** 记这一笔用的操作编号 */
const keeper = ridKeeper()
/** 上一次点"记下"时的签名（后端查重比的那几样）。空的就是没有没记成的那一次 */
let pendingSig = ''
/** 上一次点"记下"时补记的是哪一天（选了"昨天"才有）：签名没变就一直用它，不跟着换了天重新算 */
let pendingDate: string | undefined
/** 这一笔是第几个登录的人填的（utils/session 的 sessionGen()）：换了人就清掉 */
let draftGen = -1
</script>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import * as Api from '@/api/bar'
import type { LedgerEntry } from '@/api/bar'
import type { ApiError } from '@/utils/request'
import { sessionGen } from '@/utils/session'
import { clock, minusSign, monthDay, yuan } from '@/utils/format'
import { bizDate, entryKey, LEDGER_NAMES, SPEND_OPTIONS, toFen } from '@/utils/ledger'

const props = defineProps<{ show: boolean; wide: boolean; listMine: boolean }>()
const emit = defineEmits<{ (e: 'close'): void; (e: 'done'): void }>()

const form = draft
const mine = ref<LedgerEntry[]>([])
const busy = ref(false)
const error = ref('')
/** 删"今天记的"里的一笔没删成，写在"今天记的"下面 */
const listError = ref('')
/** "今天记的"里点了第一下"删"、等第二下的那一笔（utils/ledger 的 entryKey） */
const confirmKey = ref('')
let confirmTimer: ReturnType<typeof setTimeout> | undefined
const removing = ref(false)

/** 清掉填的东西和操作编号：记成了、换了人、打开时没有没记成的那一次 */
const clearDraft = () => {
  Object.assign(form, { amount: '', category: 0, note: '', yesterday: false, cash: false })
  keeper.done()
  pendingSig = ''
  pendingDate = undefined
}

const loadMine = () => {
  if (!props.listMine) return
  Api.getLedgerMine()
    .then((list) => (mine.value = list))
    .catch(() => {})
}

watch(
  () => props.show,
  (open) => {
    confirmKey.value = ''
    if (!open) return
    if (draftGen !== sessionGen()) {
      clearDraft()
      draftGen = sessionGen()
    }
    if (!pendingSig) clearDraft()
    error.value = ''
    listError.value = ''
    loadMine()
  }
)

// 点上、取消"现金支出"：上一次记现金支出报的错（"现在没有进行中的班"）跟零散开销无关，换了付款方式就不再挂着
const toggleCash = () => {
  form.cash = !form.cash
  error.value = ''
}

const submit = async () => {
  if (busy.value) return
  const amount = toFen(form.amount)
  if (amount <= 0) return (error.value = '请填金额')
  if (!form.category) return (error.value = '请选类别')
  const category = form.category
  const note = form.note.trim()
  const cash = form.cash
  // 现金支出只能记今天（钱箱里的钱只记在进行中这一班）
  const yesterday = !cash && form.yesterday
  // 签名只取后端查重比的那几样：现金支出比金额、类别、说明；零散开销再比记今天还是补记昨天。跟上一次不一样就换一个新编号，
  // "昨天"是哪一天也在这时定下（签名没变就一直用它：换了天再点，补记的还是原来那一天，后端认得出是同一次）
  const sig = JSON.stringify(cash ? ['cash', amount, category, note] : ['ledger', amount, category, note, yesterday])
  if (sig !== pendingSig) {
    keeper.fresh()
    pendingSig = sig
    pendingDate = yesterday ? bizDate(-1) : undefined
  }
  const date = pendingDate
  draftGen = sessionGen()
  busy.value = true
  error.value = ''
  try {
    if (cash) await Api.addShiftExpense(amount, category, note || undefined, keeper.get())
    else await Api.addLedgerExpense({ amount, category, note: note || undefined, date, requestId: keeper.get() })
    clearDraft()
    emit('done')
    if (props.listMine) loadMine()
    else emit('close')
  } catch (e) {
    const x = e as ApiError
    // 同一个编号后端认出填的不一样：这个编号不能再用，再点一下换新的
    if (x.code === Api.REQUEST_ID_REUSED) {
      keeper.done()
      pendingSig = ''
      pendingDate = undefined
    }
    error.value = x.message
  } finally {
    busy.value = false
  }
}

// ---------- 今天记的 ----------
const mineRows = computed(() => {
  const today = bizDate(0)
  const yesterday = bizDate(-1)
  return mine.value.map((e) => {
    const parts: string[] = []
    // 补记成以前的写哪天（一般是"昨天"）；今天的写几点记的，删掉的不写（换成几点删的）
    if (e.date && e.date !== today) parts.push(e.date === yesterday ? '昨天' : monthDay(e.date))
    else if (!e.removed) parts.push(clock(e.spentAt))
    if (e.source === 'cash') parts.push('现金支出')
    if (e.removed) parts.push(e.removedAt ? `${clock(e.removedAt)} 删` : '已删')
    return {
      key: entryKey(e),
      e,
      name: (LEDGER_NAMES[e.key] || e.key) + (e.note ? ' · ' + e.note : ''),
      sub: parts.join(' · '),
      minus: minusSign(e.amount),
      money: yuan(Math.abs(e.amount))
    }
  })
})

// 删一笔要点两下：第一下按钮变成"确认删"，三秒内再点一下才真的删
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
    emit('done')
  } catch (x) {
    // 删过了（别人刚删、或者回包丢了再点）、这一班刚交了：刷新一下，列表上照实显示
    listError.value = (x as ApiError).message
  } finally {
    removing.value = false
    loadMine()
  }
}
</script>

<template>
  <view class="ex">
  <view class="mask" :class="{ 'is-open': show }" style="z-index: 40" @click="emit('close')"></view>
  <view class="sheet card ex-sheet" :class="{ 'is-open': show, 'is-center': wide }" style="z-index: 41">
    <view v-if="!wide" class="sheet-bar"></view>
    <!-- 面板里的东西包一层：小屏手机上一屏放不下时整块面板上下滑，不把输入框、"今天记的"挤扁 -->
    <view class="ex-body">
      <text class="fm-title serif">记一笔</text>
      <view class="fm-money">
        <text class="fm-money-sign serif">¥</text>
        <input v-model="form.amount" class="fm-money-input serif" type="digit" placeholder="0" placeholder-style="color: #525668" maxlength="10" />
      </view>
      <text class="lab fm-lab">类别</text>
      <view class="fm-chips">
        <view v-for="o in SPEND_OPTIONS" :key="o.value" class="chip tap" :class="{ 'is-on': form.category === o.value }" @click="form.category = o.value">{{ o.name }}</view>
      </view>
      <text class="lab fm-lab">付款方式</text>
      <view class="fm-chips">
        <view class="chip tap" :class="{ 'is-on': form.cash }" @click="toggleCash">现金支出</view>
      </view>
      <template v-if="!form.cash">
        <text class="lab fm-lab">哪天花的</text>
        <view class="fm-chips">
          <view class="chip tap" :class="{ 'is-on': !form.yesterday }" @click="form.yesterday = false">今天</view>
          <view class="chip tap" :class="{ 'is-on': form.yesterday }" @click="form.yesterday = true">昨天</view>
        </view>
      </template>
      <input v-model="form.note" class="fm-input" style="margin-top: 18px" placeholder="说明，可以不填" placeholder-style="color: #6a6e80" maxlength="50" />
      <text v-if="error" class="fm-err">{{ error }}</text>
      <view class="btn btn-silver tap fm-go" :class="{ 'btn-off': busy }" @click="submit">记下</view>
      <text v-if="!form.cash" class="ex-hint">交班页记过的现金支出不用再记</text>

      <template v-if="listMine && mine.length">
        <text class="lab fm-lab">今天记的</text>
        <text v-if="listError" class="fm-err ex-err">{{ listError }}</text>
        <view class="ex-mine">
          <view v-for="x in mineRows" :key="x.key" class="ex-row" :class="{ 'is-struck': x.e.removed }">
            <view class="ex-info">
              <text class="ex-name">{{ x.name }}</text>
              <text class="ex-time">{{ x.sub }}</text>
            </view>
            <text class="ex-amt serif" :class="{ 'struck-amt': x.e.removed }">{{ x.minus }}<text class="money-sign">¥</text>{{ x.money }}</text>
            <text v-if="x.e.canDelete" class="ex-del tap" :class="{ 'is-sure': confirmKey === x.key }" @click="remove(x.e)">{{ confirmKey === x.key ? '确认删' : '删' }}</text>
          </view>
        </view>
      </template>
    </view>
  </view>
  </view>
</template>

<style>
/* 一屏放不下（小屏手机上又有"今天记的"）：整块面板上下滑；里面那一层不跟着缩，输入框、列表不被挤扁 */
.ex-sheet {
  overflow-y: auto;
}
.ex-body {
  flex: none;
}
.ex-hint {
  display: block;
  margin-top: 12px;
  text-align: center;
  font-size: 12px;
  color: var(--mute);
}
.ex-err {
  margin-top: 6px;
}
.ex-mine {
  margin-top: 4px;
  max-height: 150px;
  overflow-y: auto;
}
.ex-row {
  height: 50px;
  display: flex;
  align-items: center;
  gap: 12px;
  border-bottom: 0.5px solid var(--hair);
}
.ex-row:last-child {
  border-bottom: 0;
}
.ex-info {
  flex: 1;
  min-width: 0;
}
.ex-name {
  display: block;
  font-size: 15px;
  color: var(--txt);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.ex-time {
  display: block;
  font-size: 12px;
  color: var(--mute);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.ex-amt {
  flex: none;
  font-size: 17px;
  font-weight: 600;
}
.ex-del {
  flex: none;
  height: 30px;
  padding: 0 12px;
  border-radius: 15px;
  border: 0.5px solid rgba(255, 255, 255, 0.2);
  font-size: 13px;
  line-height: 30px;
  color: var(--txt2);
}
.ex-del.is-sure {
  border-color: rgba(196, 37, 61, 0.6);
  color: var(--red);
}
</style>
