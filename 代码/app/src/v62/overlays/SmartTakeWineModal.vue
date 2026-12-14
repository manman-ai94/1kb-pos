<script setup lang="ts">
defineOptions({ options: { virtualHost: true } })
// 0.7.3 / 0.7.4 #9 智能取酒弹窗（含 Opus 5.5 P0-4 脱敏加固）：
// 1. 真店模式下通过 /bar/wine/table-phones 拉取本桌脱敏预订号 + 本单开台后充值号（绝不暴露明文手机号给普通店员）；
// 2. 自动默认选中预订号查询存酒；存在不同充值号可直接一键切换查酒、发验证码、核验取酒；
// 3. 方式一：手机号（或快捷号源）+ 6 位短信验证码；方式二：酒卡号 + 6 位取酒号。
import { computed, onMounted, onUnmounted, ref } from 'vue'
import * as Api from '@/api/bar'
import { ridKeeper } from '@/utils/rid'
import { state as coreState, closeOverlay, openOverlay, showToast, uid } from '../core'
import { live, refreshTables, refreshLockers } from '../live'

const props = defineProps<{ tid: string }>()
const state = coreState as any

const t = computed<any>(() => (state.tables || []).find((x: any) => x.id === props.tid) || null)

interface QuickPhone {
  key: string
  source: string
  label: string
  phone: string
  masked: string
}

function maskPhone(p: string): string {
  const s = String(p || '').replace(/\D/g, '')
  if (s.length !== 11) return s
  return s.slice(0, 3) + '****' + s.slice(7)
}

const livePhoneOpts = ref<Api.TablePhoneOption[]>([])

const quickPhones = computed<QuickPhone[]>(() => {
  if (live.on) {
    return (livePhoneOpts.value || []).map((o) => ({
      key: o.source,
      source: o.source,
      label: o.label,
      phone: '',
      masked: o.masked,
    }))
  }
  const out: QuickPhone[] = []
  const seen = new Set<string>()
  const add = (label: string, raw: any) => {
    const p = String(raw || '').replace(/\D/g, '')
    if (!/^1\d{10}$/.test(p) || seen.has(p)) return
    seen.add(p)
    out.push({ key: p, source: '', label, phone: p, masked: maskPhone(p) })
  }
  if (t.value) {
    add('预订号', t.value.reservePhone)
    const tps = Array.isArray(t.value.topupOrders) ? t.value.topupOrders : []
    tps.forEach((tp: any) => add('充值号', tp && tp.phone))
  }
  return out
})

const mode = ref<'phone' | 'card'>('phone')
const activeSource = ref<string>('')
const phoneInput = ref('')
const smsCode = ref('')
const smsCooldown = ref(0)
const smsMockCode = ref('')
let smsTimer: any = null

const cardNoInput = ref('')
const takeCodeInput = ref('')

const loading = ref(false)
const submitting = ref(false)
const queriedOnce = ref(false)
const takeMode = ref<'table' | 'full'>('table')

interface WineRow {
  key: string
  id: number | null
  slot: string
  cardNo: string
  wine: string
  guest: string
  tail: string
  remain: number
  remainLabel: string
  expireDays: number
  expired: boolean
  inUseTable: string
  raw: any
}

const foundWines = ref<WineRow[]>([])
const pickedKeys = ref<string[]>([])
const takeRid = ridKeeper()

function currentOrderId(): number | undefined {
  if (!t.value) return undefined
  const sbs = Array.isArray(t.value.subBills) ? t.value.subBills : []
  const idx = Number(state.activeSubBillIdx || 0)
  const sb = sbs[idx] || sbs[0]
  return sb && sb._orderId ? Number(sb._orderId) : undefined
}

function mapLiveWine(w: Api.Wine): WineRow {
  const r = Number(w.remain || 0)
  const label = r >= 100 ? '未开封' : ('剩 ' + Math.max(1, Math.round(r / 10)) + ' 成')
  return {
    key: 'w_' + w.id,
    id: w.id,
    slot: w.locker || '未编号',
    cardNo: w.cardNo || w.locker || ('#' + w.id),
    wine: w.specText ? (w.productName + ' · ' + w.specText) : w.productName,
    guest: w.customerName || '客人',
    tail: w.phoneTail || '',
    remain: r,
    remainLabel: label,
    expireDays: Number(w.daysLeft || 0),
    expired: !!w.expired,
    inUseTable: w.inUseTableNo || '',
    raw: w,
  }
}

function mapDemoLocker(l: any, idx: number): WineRow {
  const r10 = Number(l.remain || 0)
  const label = r10 >= 10 ? '未开封' : ('剩 ' + Math.max(1, r10) + ' 成')
  return {
    key: 'd_' + (l.slot || idx),
    id: null,
    slot: l.slot || '未编号',
    cardNo: l.cardNo || l.slot || '',
    wine: l.wine || '存酒',
    guest: l.guest || '客人',
    tail: l.tail || '',
    remain: r10 * 10,
    remainLabel: label,
    expireDays: Number(l.expireDays || 30),
    expired: Number(l.expireDays || 0) < 0,
    inUseTable: l.inUseTable || '',
    raw: l,
  }
}

function selectAutoFirst(rows: WineRow[]) {
  const avail = rows.filter((x) => !x.expired)
  pickedKeys.value = avail.length ? [avail[0].key] : []
  takeRid.done()
}

function onPhoneInput(e: any) {
  phoneInput.value = String((e && e.detail && e.detail.value) || '').replace(/\D/g, '').slice(0, 11)
  activeSource.value = ''
}

function onSmsInput(e: any) {
  smsCode.value = String((e && e.detail && e.detail.value) || '').replace(/\D/g, '').slice(0, 6)
}

function onCardInput(e: any) {
  cardNoInput.value = String((e && e.detail && e.detail.value) || '').trim().slice(0, 24)
}

function onTakeCodeInput(e: any) {
  takeCodeInput.value = String((e && e.detail && e.detail.value) || '').replace(/\D/g, '').slice(0, 8)
}

function pickQuickPhone(qp: QuickPhone) {
  mode.value = 'phone'
  smsCode.value = ''
  smsMockCode.value = ''
  if (live.on && qp.source) {
    activeSource.value = qp.source
    phoneInput.value = ''
    queryBySource(qp.source)
  } else {
    activeSource.value = ''
    phoneInput.value = qp.phone
    queryByPhone(qp.phone)
  }
}

async function queryBySource(source: string) {
  const oid = currentOrderId()
  if (!oid) return
  loading.value = true
  queriedOnce.value = true
  try {
    const list = await Api.smartFindWines({ orderId: oid, phoneSource: source })
    const rows = (list || []).map(mapLiveWine)
    foundWines.value = rows
    selectAutoFirst(rows)
  } catch (e: any) {
    foundWines.value = []
    pickedKeys.value = []
    showToast((e && e.message) || '查询存酒失败', true)
  } finally {
    loading.value = false
  }
}

async function queryByPhone(target?: string) {
  if (live.on && !target && !phoneInput.value && activeSource.value) {
    return queryBySource(activeSource.value)
  }
  const ph = String(target != null ? target : phoneInput.value).replace(/\D/g, '')
  if (!/^1\d{10}$/.test(ph)) {
    return showToast('请输入正确的 11 位手机号', true)
  }
  loading.value = true
  queriedOnce.value = true
  try {
    if (live.on) {
      const list = await Api.smartFindWines({ phone: ph })
      const rows = (list || []).map(mapLiveWine)
      foundWines.value = rows
      selectAutoFirst(rows)
    } else {
      const rows = (state.lockers || [])
        .filter((l: any) => l && l.occupied && String(l.phone || '').replace(/\D/g, '') === ph)
        .map(mapDemoLocker)
      foundWines.value = rows
      selectAutoFirst(rows)
    }
  } catch (e: any) {
    foundWines.value = []
    pickedKeys.value = []
    showToast((e && e.message) || '查询存酒失败', true)
  } finally {
    loading.value = false
  }
}

async function queryByCard() {
  const card = cardNoInput.value.trim()
  const code = takeCodeInput.value.trim()
  if (!card) return showToast('请输入酒卡号或柜号', true)
  if (!code) return showToast('请输入取酒号', true)
  loading.value = true
  queriedOnce.value = true
  try {
    if (live.on) {
      const list = await Api.smartFindWines({ cardNo: card, takeCode: code })
      const rows = (list || []).map(mapLiveWine)
      foundWines.value = rows
      selectAutoFirst(rows)
    } else {
      const cardUp = card.toUpperCase()
      const rows = (state.lockers || [])
        .filter((l: any) => {
          if (!l || !l.occupied) return false
          const cMatch = String(l.cardNo || '').toUpperCase() === cardUp || String(l.slot || '').toUpperCase() === cardUp
          const tMatch = String(l.takeCode || '') === code
          return cMatch && tMatch
        })
        .map(mapDemoLocker)
      foundWines.value = rows
      selectAutoFirst(rows)
      if (!rows.length) showToast('酒卡号或取酒号不正确，请核对后重试', true)
    }
  } catch (e: any) {
    foundWines.value = []
    pickedKeys.value = []
    showToast((e && e.message) || '酒卡号或取酒号不正确', true)
  } finally {
    loading.value = false
  }
}

function startCooldown() {
  if (smsTimer) clearInterval(smsTimer)
  smsCooldown.value = 60
  smsTimer = setInterval(() => {
    smsCooldown.value = Math.max(0, smsCooldown.value - 1)
    if (smsCooldown.value <= 0 && smsTimer) {
      clearInterval(smsTimer)
      smsTimer = null
    }
  }, 1000)
}

async function sendVerifySms() {
  if (smsCooldown.value > 0) return
  const ph = phoneInput.value.replace(/\D/g, '')
  const usingSource = live.on && !!activeSource.value && !ph
  if (!usingSource && !/^1\d{10}$/.test(ph)) return showToast('请先选择本桌手机号或输入 11 位手机号', true)
  try {
    if (live.on) {
      const oid = currentOrderId()
      const res = await Api.sendWineSmsCode(usingSource ? { orderId: oid, phoneSource: activeSource.value } : { phone: ph })
      smsMockCode.value = (res && res.mockCode) || ''
      startCooldown()
      showToast(smsMockCode.value ? ('验证码已发送（体验码 ' + smsMockCode.value + '）') : '验证码已发送至客人手机')
    } else {
      const code = String(Math.floor(100000 + Math.random() * 900000))
      smsMockCode.value = code
      startCooldown()
      showToast('演示验证码：' + code)
    }
  } catch (e: any) {
    showToast((e && e.message) || '发送验证码失败', true)
  }
}

function fillMockCode() {
  if (smsMockCode.value) smsCode.value = smsMockCode.value
}

function switchMode(m: 'phone' | 'card') {
  if (mode.value === m) return
  mode.value = m
  foundWines.value = []
  pickedKeys.value = []
  queriedOnce.value = false
  takeRid.done()
  if (m === 'phone') {
    if (live.on && activeSource.value) queryBySource(activeSource.value)
    else if (/^1\d{10}$/.test(phoneInput.value)) queryByPhone(phoneInput.value)
  }
}

function isPicked(key: string): boolean {
  return pickedKeys.value.indexOf(key) >= 0
}

function togglePick(row: WineRow) {
  if (row.expired) return showToast('该瓶存酒已过期，请联系店主延期', true)
  const list = [...pickedKeys.value]
  const idx = list.indexOf(row.key)
  if (idx >= 0) list.splice(idx, 1)
  else list.push(row.key)
  pickedKeys.value = list
  // 切换勾选时重置防重操作编号，避免换选不同酒触发编号重复
  takeRid.done()
}

async function confirmTake() {
  if (submitting.value) return
  const chosen = foundWines.value.filter((w) => isPicked(w.key))
  if (!chosen.length) {
    if (mode.value === 'card' && cardNoInput.value.trim() && takeCodeInput.value.trim()) {
      await queryByCard()
      const after = foundWines.value.filter((w) => isPicked(w.key))
      if (!after.length) return
      return doSubmitTake(after)
    }
    return showToast('请先查询并勾选要取出的存酒', true)
  }
  await doSubmitTake(chosen)
}

async function doSubmitTake(chosen: WineRow[]) {
  const ph = phoneInput.value.replace(/\D/g, '')
  const usingSource = live.on && !!activeSource.value && !ph
  if (mode.value === 'phone') {
    if (!usingSource && !/^1\d{10}$/.test(ph)) return showToast('请选择本桌手机号或输入 11 位手机号', true)
    if (!/^\d{6}$/.test(smsCode.value)) return showToast('请输入 6 位短信验证码', true)
    if (!live.on && smsMockCode.value && smsCode.value !== smsMockCode.value) {
      return showToast('验证码不正确，请核对', true)
    }
  } else {
    if (!cardNoInput.value.trim() || !takeCodeInput.value.trim()) {
      return showToast('请输入酒卡号和取酒号', true)
    }
  }

  submitting.value = true
  try {
    if (live.on) {
      const oid = currentOrderId()
      const ids = chosen.map((w) => w.id).filter((id): id is number => id != null)
      const body: any = {
        wineIds: ids,
        orderId: oid,
        remainAfter: takeMode.value === 'full' ? 0 : null,
        requestId: takeRid.get(),
      }
      if (mode.value === 'phone') {
        if (usingSource) body.phoneSource = activeSource.value
        else body.phone = ph
        body.smsCode = smsCode.value.trim()
      } else {
        body.cardNo = cardNoInput.value.trim()
        body.takeCode = takeCodeInput.value.trim()
      }
      const cnt = await Api.smartTakeWine(body)
      takeRid.done()
      await Promise.all([refreshLockers().catch(() => {}), refreshTables().catch(() => {})])
      state.activeTableId = props.tid
      openOverlay('TableDetailSheet', {})
      showToast(takeMode.value === 'full' ? ('已核验取完 ' + cnt + ' 瓶存酒') : ('已核验取出 ' + cnt + ' 瓶到 ' + props.tid))
    } else {
      const tbl = t.value
      const sb = tbl && tbl.subBills && (tbl.subBills[state.activeSubBillIdx || 0] || tbl.subBills[0])
      chosen.forEach((row) => {
        const l = row.raw
        if (!l) return
        if (takeMode.value === 'full') {
          l.occupied = false
          l.inUseTable = null
        } else {
          l.inUseTable = props.tid
          if (sb && !sb.items.some((x: any) => x._wine && x._slot === l.slot)) {
            sb.items.push({
              uid: uid(),
              name: '取存酒 · ' + l.wine,
              spec: l.slot + ' 柜已核验出库 · 余' + l.remain + '成',
              qty: 1,
              price: 0,
              state: 'served',
              gifted: true,
              paidOnline: false,
              isBottle: true,
              isGroupPkg: false,
              rushed: false,
              _wine: true,
              _slot: l.slot,
            })
          }
        }
      })
      state.activeTableId = props.tid
      openOverlay('TableDetailSheet', {})
      showToast(takeMode.value === 'full' ? ('已核验取完 ' + chosen.length + ' 瓶存酒') : ('已核验取出 ' + chosen.length + ' 瓶到 ' + props.tid))
    }
  } catch (e: any) {
    showToast((e && e.message) || '取酒核验失败', true)
  } finally {
    submitting.value = false
  }
}

function backToTable() {
  state.activeTableId = props.tid
  openOverlay('TableDetailSheet', {})
}

function goLockerWall() {
  closeOverlay()
  state.tab = 'more'
  state.subScreen = 'lockers'
}

const isPhoneMode = computed(() => mode.value === 'phone')
const isCardMode = computed(() => mode.value === 'card')
const isTableTake = computed(() => takeMode.value === 'table')
const isFullTake = computed(() => takeMode.value === 'full')

function flagCls(on: boolean, cls: string): string {
  return on ? cls : ''
}

function quickPillCls(qp: QuickPhone): string {
  if (mode.value !== 'phone') return ''
  if (live.on) return activeSource.value === qp.source ? 'k63-tw-qpill-on' : ''
  return phoneInput.value === qp.phone ? 'k63-tw-qpill-on' : ''
}

function wineCardCls(key: string): string {
  return isPicked(key) ? 'k63-tw-wcard-on' : ''
}

function chkCls(key: string): string {
  return isPicked(key) ? 'k63-tw-chk-on' : ''
}

onMounted(async () => {
  if (live.on) {
    const oid = currentOrderId()
    if (oid) {
      const opts = await Api.getTablePhones(oid).catch(() => [] as Api.TablePhoneOption[])
      livePhoneOpts.value = opts || []
      if (opts && opts.length > 0) {
        activeSource.value = opts[0].source
        queryBySource(opts[0].source)
      }
    }
    return
  }
  const list = quickPhones.value
  if (list.length > 0) {
    phoneInput.value = list[0].phone
    queryByPhone(list[0].phone)
  }
})

onUnmounted(() => {
  if (smsTimer) clearInterval(smsTimer)
})
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="backToTable()"></view>
    <view class="relative sheet-up k63-op-sheet k63-op-compact flex flex-col overflow-hidden">
      <view class="k63-op-top-pin">
        <view class="k63-op-grabber"></view>
        <view class="k63-op-head">
          <view class="k63-op-head-l">
            <view class="k63-op-back" data-qa="tw-back" @click="backToTable()">‹</view>
            <view class="min-w-0">
              <text class="k63-op-tid font-display">{{ tid }} · 智能取酒</text>
              <view class="k63-op-sub">支持预订/充值号默认查酒、验证码核验及酒卡取酒</view>
            </view>
          </view>
          <view class="k63-td-top-btn" data-qa="tw-locker-wall" @click="goLockerWall()">存酒柜</view>
        </view>
      </view>

      <scroll-view scroll-y enhanced :show-scrollbar="false" class="k63-op-body-scroll no-scrollbar">
        <view class="k63-op-body-in space-y-3">
          <!-- 顶部方式切换：手机号+验证码 / 酒卡号+取酒号 -->
          <view class="k63-tw-tabs">
            <view class="k63-tw-tab" :class="flagCls(isPhoneMode, 'k63-tw-tab-on')" data-qa="tw-tab-phone" @click="switchMode('phone')">手机号 + 验证码</view>
            <view class="k63-tw-tab" :class="flagCls(isCardMode, 'k63-tw-tab-on')" data-qa="tw-tab-card" @click="switchMode('card')">酒卡号 + 取酒号</view>
          </view>

          <!-- 方式一：手机号 + 6位短信验证码 -->
          <template v-if="mode === 'phone'">
            <!-- 自动检测到的本桌预订号 / 充值号快捷切换（脱敏展示，点选即查） -->
            <view v-if="quickPhones.length > 0" class="space-y-1.5">
              <view class="text-[11px] text-[#8E93A4]">本桌关联手机号（点击直接查该号存酒）</view>
              <view class="k63-tw-qbox">
                <view
                  v-for="qp in quickPhones"
                  :key="qp.key"
                  class="k63-tw-qpill font-mono-num"
                  :class="quickPillCls(qp)"
                  :data-qa="'tw-qphone-' + qp.masked.slice(-4)"
                  @click="pickQuickPhone(qp)"
                >
                  <text class="k63-tw-qtag">{{ qp.label }}</text>
                  <text>{{ qp.masked }}</text>
                </view>
              </view>
            </view>

            <!-- 手动输入其他手机号行 -->
            <view class="space-y-1.5">
              <view class="text-[11px] text-[#8E93A4]">{{ activeSource ? '或手动输入其他客户手机号' : '客户手机号' }}</view>
              <view class="k63-sms-row">
                <input
                  type="number"
                  :value="phoneInput"
                  placeholder="输入 11 位客户手机号"
                  placeholder-style="color:#5E667A"
                  :maxlength="11"
                  class="k63-tw-in font-mono-num"
                  data-qa="tw-phone-input"
                  @input="onPhoneInput"
                />
                <view class="k63-tw-qbtn" data-qa="tw-phone-search" @click="queryByPhone()">{{ loading ? '查询中' : '查存酒' }}</view>
              </view>
            </view>

            <!-- 下方接短信验证码 -->
            <view class="space-y-1.5">
              <view class="text-[11px] text-[#8E93A4]">短信验证码（防冒领核验）</view>
              <view class="k63-sms-row">
                <input
                  type="number"
                  :value="smsCode"
                  placeholder="输入 6 位短信验证码"
                  placeholder-style="color:#5E667A"
                  :maxlength="6"
                  class="k63-tw-in font-mono-num"
                  data-qa="tw-sms-input"
                  @input="onSmsInput"
                />
                <view
                  class="k63-tw-qbtn font-mono-num"
                  data-qa="tw-sms-send"
                  @click="sendVerifySms()"
                >{{ smsCooldown > 0 ? smsCooldown + 's' : '获取验证码' }}</view>
              </view>
              <view v-if="smsMockCode" class="k63-sms-tip font-mono-num" data-qa="tw-sms-mock" @click="fillMockCode()">
                <text>体验测试码：{{ smsMockCode }}</text>
                <text class="text-[#FFFFFF]">点击填入</text>
              </view>
            </view>
          </template>

          <!-- 方式二：酒卡号 + 取酒号 -->
          <template v-else>
            <view class="space-y-1.5">
              <view class="text-[11px] text-[#8E93A4]">酒卡号（支持酒卡号 JKxxxxxx 或酒柜号）</view>
              <view class="k63-sms-row">
                <input
                  :value="cardNoInput"
                  placeholder="输入酒卡号（如 JK884201 或 A01）"
                  placeholder-style="color:#5E667A"
                  :maxlength="24"
                  class="k63-tw-in font-mono-num"
                  data-qa="tw-card-input"
                  @input="onCardInput"
                />
              </view>
            </view>
            <view class="space-y-1.5">
              <view class="text-[11px] text-[#8E93A4]">取酒号（6 位核验码）</view>
              <view class="k63-sms-row">
                <input
                  type="number"
                  :value="takeCodeInput"
                  placeholder="输入 6 位取酒号"
                  placeholder-style="color:#5E667A"
                  :maxlength="8"
                  class="k63-tw-in font-mono-num"
                  data-qa="tw-takecode-input"
                  @input="onTakeCodeInput"
                />
                <view class="k63-tw-qbtn" data-qa="tw-card-search" @click="queryByCard()">{{ loading ? '核验中' : '核验查酒' }}</view>
              </view>
            </view>
            <view v-if="!live.on" class="text-[10px] text-[#8E93A4] font-mono-num">演示酒卡：JK884201 / 取酒号 668842（或 JK591002 / 559910）</view>
          </template>

          <!-- 查出的存酒列表 -->
          <view class="space-y-2">
            <view class="flex items-center justify-between text-[11px] text-[#8E93A4]">
              <text>名下在存酒水（{{ foundWines.length }} 瓶）</text>
              <text v-if="foundWines.length > 0" class="font-mono-num">已选 {{ pickedKeys.length }} 瓶</text>
            </view>
            <view v-if="loading" class="k63-tw-empty">正在查询存酒记录…</view>
            <view v-else-if="foundWines.length > 0" class="k63-tw-wlist">
              <view
                v-for="w in foundWines"
                :key="w.key"
                class="k63-tw-wcard"
                :class="wineCardCls(w.key)"
                :data-qa="'tw-wine-' + w.slot"
                @click="togglePick(w)"
              >
                <view class="k63-tw-chk" :class="chkCls(w.key)">✓</view>
                <view class="flex-1 min-w-0">
                  <view class="flex items-center justify-between gap-2">
                    <text class="text-xs text-[#F3F4F8] truncate">{{ w.wine }}</text>
                    <text class="text-[11px] font-mono-num text-[#CFD6E6] shrink-0">{{ w.remainLabel }}</text>
                  </view>
                  <view class="text-[10px] text-[#8E93A4] font-mono-num mt-0.5 truncate">
                    {{ w.guest }} · 尾号{{ w.tail }} · 卡号 {{ w.cardNo }} · {{ w.inUseTable ? ('已在 ' + w.inUseTable + ' 饮用') : (w.expired ? '已过期' : w.expireDays + '天到期') }}
                  </view>
                </view>
              </view>
            </view>
            <view v-else class="k63-tw-empty">
              {{ queriedOnce ? '暂未查到匹配的在存酒水，请切换手机号或核对酒卡号' : (mode === 'phone' ? '请选择本桌手机号或输入手机号查询存酒' : '请输入酒卡号与取酒号后点击核验查酒') }}
            </view>
          </view>

          <!-- 取出方式 -->
          <view v-if="foundWines.length > 0" class="space-y-1.5">
            <view class="text-[11px] text-[#8E93A4]">取出方式</view>
            <view class="k63-tw-mode">
              <view class="k63-tw-mbtn" :class="flagCls(isTableTake, 'k63-tw-mbtn-on')" data-qa="tw-mode-table" @click="takeMode = 'table'">取出到 {{ tid }} 饮用</view>
              <view class="k63-tw-mbtn" :class="flagCls(isFullTake, 'k63-tw-mbtn-on')" data-qa="tw-mode-full" @click="takeMode = 'full'">整瓶取完核销</view>
            </view>
          </view>
        </view>
      </scroll-view>

      <view class="k63-op-foot-pin k64-safe-b">
        <view class="as-btn k63-op-btn-open" data-qa="tw-confirm-btn" @click="confirmTake()">
          {{ submitting ? '核验取酒中…' : (pickedKeys.length > 0 ? ('确认核验并取酒（已选 ' + pickedKeys.length + ' 瓶）') : '核验并取酒') }}
        </view>
      </view>
    </view>
  </view>
</template>
