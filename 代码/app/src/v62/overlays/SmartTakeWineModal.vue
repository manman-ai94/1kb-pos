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

const props = defineProps<{
  tid?: string
  fromWorkbench?: boolean
  fromLockers?: boolean
  presetTitle?: string
  presetBottles?: any[]
  presetPickedIds?: number[]
}>()
const state = coreState as any

// 1.0.10 昨日-18：顶部桌台选择下拉框（工作台进智能取酒默认不选桌台，切桌立清已选酒水防串桌）
const pickedTid = ref<string>(props.tid || '')
const openTables = computed<any[]>(() =>
  (state.tables || []).filter((x: any) => x && x.status !== 'empty' && x.status !== 'reserved' && x.status !== 'sharing'),
)
const tablePickerLabels = computed<string[]>(() => ['不选桌台（核销取完）', ...openTables.value.map((x: any) => String(x.id))])
const tablePickerIdx = computed<number>(() => {
  if (!pickedTid.value) return 0
  const idx = openTables.value.findIndex((x: any) => String(x.id) === pickedTid.value)
  return idx >= 0 ? idx + 1 : 0
})
const activeTid = computed<string>(() => pickedTid.value)
const t = computed<any>(() => (activeTid.value ? (state.tables || []).find((x: any) => x.id === activeTid.value) || null : null))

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

const presetAllRows = computed<WineRow[]>(() => {
  if (!Array.isArray(props.presetBottles) || !props.presetBottles.length) return []
  return props.presetBottles.map((w: any) => mapLiveWine(w))
})
const hasPreset = computed(() => presetAllRows.value.length > 0)
const presetCardChoices = computed<{ cardNo: string; count: number }[]>(() => {
  if (!hasPreset.value) return []
  const map: Record<string, number> = {}
  const order: string[] = []
  presetAllRows.value.forEach((r) => {
    const c = String(r.cardNo || '').trim()
    if (!c) return
    if (!(c in map)) { map[c] = 0; order.push(c) }
    map[c] += 1
  })
  return order.map((cardNo) => ({ cardNo, count: map[cardNo] }))
})

const quickPhones = computed<QuickPhone[]>(() => {
  if (hasPreset.value) {
    const first = presetAllRows.value[0]
    if (first && first.id != null) {
      const tail = first.tail || ''
      return [{
        key: 'wine:' + first.id,
        source: 'wine:' + first.id,
        label: first.guest || '存酒客人',
        phone: '',
        masked: tail ? ('尾号 ' + tail) : '已绑手机',
      }]
    }
  }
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
const takeMode = ref<'table' | 'full'>(props.tid ? 'table' : 'full')
let tablePhoneSeq = 0
let wineQuerySeq = 0
const smsSending = ref(false)
// Helium F5：独立维护目标桌台子单下标，防跨桌/存酒管理残留全局 state.activeSubBillIdx 错挂拼台子单
const targetSubIdx = ref<number>(props.tid && !props.fromWorkbench && !props.fromLockers ? Number(state.activeSubBillIdx || 0) : 0)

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

// #11 取酒：同一酒水商品合并到一起选择取出数量（按最早到期优先先进先出分配底层酒瓶）
interface GroupedWine {
  groupKey: string
  wine: string
  availRows: WineRow[]
  expiredCount: number
  totalCount: number
  pickedQty: number
  subMeta: string
}

const groupedWines = computed<GroupedWine[]>(() => {
  // Opus 5.5 P1-3：按「客人+尾号+酒名+整支/已开封」分组，严禁把未开封整瓶与已喝剩半瓶混在一组；优先分配未在饮用中且最早到期的酒瓶
  const map = new Map<string, { wine: string; isFull: boolean; avail: WineRow[]; expired: WineRow[] }>()
  for (const w of foundWines.value) {
    const isFull = Number(w.remain || 0) >= 100
    const gKey = `${w.guest || ''}|${w.tail || ''}|${String(w.wine || '').trim() || w.key}|${isFull ? 'full' : 'open'}`
    let g = map.get(gKey)
    if (!g) {
      g = { wine: w.wine, isFull, avail: [], expired: [] }
      map.set(gKey, g)
    }
    if (w.expired) g.expired.push(w)
    else g.avail.push(w)
  }
  const out: GroupedWine[] = []
  map.forEach((g, groupKey) => {
    g.avail.sort((a, b) => {
      const aUse = a.inUseTable ? 1 : 0
      const bUse = b.inUseTable ? 1 : 0
      if (aUse !== bUse) return aUse - bUse
      return a.expireDays - b.expireDays
    })
    const pickedQty = g.avail.filter((r) => pickedKeys.value.includes(r.key)).length
    const first = g.avail[0] || g.expired[0]
    const parts: string[] = []
    parts.push(g.isFull ? '未开封整支' : (first && first.remainLabel ? first.remainLabel : '已开封余酒'))
    if (first) {
      if (first.guest) parts.push(first.guest + (first.tail ? ' · 尾号' + first.tail : ''))
      if (g.avail.length > 0) {
        const minExp = g.avail[0].expireDays
        parts.push(g.avail[0].inUseTable ? ('已在 ' + g.avail[0].inUseTable + ' 饮用') : ('最早 ' + minExp + ' 天到期'))
      }
      if (g.expired.length > 0) parts.push(g.expired.length + ' 支已过期')
    }
    out.push({
      groupKey,
      wine: g.wine,
      availRows: g.avail,
      expiredCount: g.expired.length,
      totalCount: g.avail.length + g.expired.length,
      pickedQty,
      subMeta: parts.join(' · '),
    })
  })
  return out
})

const totalAvailCount = computed(() => foundWines.value.filter((w) => !w.expired).length)

function setGroupQty(g: GroupedWine, nextQty: number) {
  if (!g.availRows.length) return showToast('该款存酒均已过期，请联系店主延期', true)
  const clamped = Math.max(0, Math.min(g.availRows.length, nextQty))
  const groupKeySet = new Set(g.availRows.map((r) => r.key))
  const others = pickedKeys.value.filter((k) => !groupKeySet.has(k))
  const picked = g.availRows.slice(0, clamped).map((r) => r.key)
  pickedKeys.value = [...others, ...picked]
  takeRid.done()
}

function togglePickAllWines() {
  if (!totalAvailCount.value) return
  if (pickedKeys.value.length >= totalAvailCount.value) {
    pickedKeys.value = []
  } else {
    pickedKeys.value = foundWines.value.filter((w) => !w.expired).map((w) => w.key)
  }
  takeRid.done()
}

function currentOrderId(): number | undefined {
  if (!t.value) return undefined
  const sbs = Array.isArray(t.value.subBills) ? t.value.subBills : []
  const sb = sbs[targetSubIdx.value] || sbs[0]
  return sb && sb._orderId ? Number(sb._orderId) : undefined
}

function mapLiveWine(w: Api.Wine): WineRow {
  const r = Number(w.remain || 0)
  const label = r >= 100 ? '整瓶 1 支' : ('余瓶 0.' + Math.max(1, Math.min(9, Math.round(r / 10))) + ' 支')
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
  const label = r10 >= 10 ? '整瓶 1 支' : ('余瓶 0.' + Math.max(1, Math.min(9, Math.round(r10))) + ' 支')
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
  const next = avail.length ? [avail[0].key] : []
  const changed = next.length !== pickedKeys.value.length || next.some((k, i) => pickedKeys.value[i] !== k)
  pickedKeys.value = next
  if (changed) takeRid.done()
}

function onPhoneInput(e: any) {
  phoneInput.value = String((e && e.detail && e.detail.value) || '').replace(/\D/g, '').slice(0, 11)
  activeSource.value = ''
  smsCode.value = ''
  smsMockCode.value = ''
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
  if (hasPreset.value && source.startsWith('wine:')) {
    wineQuerySeq++
    foundWines.value = presetAllRows.value.slice()
    queriedOnce.value = true
    return
  }
  const oid = currentOrderId()
  if (!oid && !source.startsWith('wine:')) return
  const seq = ++wineQuerySeq
  loading.value = true
  queriedOnce.value = true
  try {
    const list = await Api.smartFindWines({ orderId: oid, phoneSource: source })
    if (seq !== wineQuerySeq) return
    const rows = (list || []).map(mapLiveWine)
    foundWines.value = rows
    selectAutoFirst(rows)
  } catch (e: any) {
    if (seq !== wineQuerySeq) return
    foundWines.value = []
    pickedKeys.value = []
    showToast((e && e.message) || '查询存酒失败', true)
  } finally {
    if (seq === wineQuerySeq) loading.value = false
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
  const seq = ++wineQuerySeq
  loading.value = true
  queriedOnce.value = true
  try {
    if (live.on) {
      const list = await Api.smartFindWines({ phone: ph })
      if (seq !== wineQuerySeq) return
      const rows = (list || []).map(mapLiveWine)
      foundWines.value = rows
      selectAutoFirst(rows)
    } else {
      const rows = (state.lockers || [])
        .filter((l: any) => l && l.occupied && String(l.phone || '').replace(/\D/g, '') === ph)
        .map(mapDemoLocker)
      if (seq !== wineQuerySeq) return
      foundWines.value = rows
      selectAutoFirst(rows)
    }
  } catch (e: any) {
    if (seq !== wineQuerySeq) return
    foundWines.value = []
    pickedKeys.value = []
    showToast((e && e.message) || '查询存酒失败', true)
  } finally {
    if (seq === wineQuerySeq) loading.value = false
  }
}

async function queryByCard() {
  const card = cardNoInput.value.trim()
  const code = takeCodeInput.value.trim()
  if (!card) return showToast('请输入酒卡号或柜号', true)
  const seq = ++wineQuerySeq
  loading.value = true
  queriedOnce.value = true
  try {
    if (live.on) {
      const list = await Api.smartFindWines({ cardNo: card, takeCode: code || undefined })
      if (seq !== wineQuerySeq) return
      const rows = (list || []).map(mapLiveWine)
      foundWines.value = rows
      selectAutoFirst(rows)
    } else {
      const cardUp = card.toUpperCase()
      const rows = (state.lockers || [])
        .filter((l: any) => {
          if (!l || !l.occupied) return false
          const cMatch = String(l.cardNo || '').toUpperCase() === cardUp || String(l.slot || '').toUpperCase() === cardUp
          const tMatch = !code || String(l.takeCode || '') === code
          return cMatch && tMatch
        })
        .map(mapDemoLocker)
      if (seq !== wineQuerySeq) return
      foundWines.value = rows
      selectAutoFirst(rows)
      if (!rows.length) showToast('未查到该酒卡号的在存酒水，请核对后重试', true)
    }
  } catch (e: any) {
    if (seq !== wineQuerySeq) return
    foundWines.value = []
    pickedKeys.value = []
    showToast((e && e.message) || '未查到对应存酒订单，请核对酒卡号或取酒码', true)
  } finally {
    if (seq === wineQuerySeq) loading.value = false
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
  if (smsCooldown.value > 0 || smsSending.value) return
  const ph = phoneInput.value.replace(/\D/g, '')
  const usingSource = live.on && !!activeSource.value && !ph
  if (!usingSource && !/^1\d{10}$/.test(ph)) return showToast('请先选择本桌手机号或输入 11 位手机号', true)
  smsSending.value = true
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
  } finally {
    smsSending.value = false
  }
}

function fillMockCode() {
  if (smsMockCode.value) smsCode.value = smsMockCode.value
}

function selectPresetCard(cno: string) {
  cardNoInput.value = cno
  smsCode.value = ''
  smsMockCode.value = ''
  const sub = presetAllRows.value.filter((r) => String(r.cardNo || '').trim().toUpperCase() === cno.toUpperCase())
  foundWines.value = sub
  const avail = sub.filter((r) => !r.expired)
  const presetSet = new Set((props.presetPickedIds || []).map((x) => Number(x)))
  const hit = avail.filter((r) => r.id != null && presetSet.has(r.id)).map((r) => r.key)
  pickedKeys.value = hit.length ? hit : avail.map((r) => r.key)
  queriedOnce.value = true
  takeRid.done()
}

function switchMode(m: 'phone' | 'card') {
  if (mode.value === m) return
  mode.value = m
  wineQuerySeq++
  loading.value = false
  smsCode.value = ''
  smsMockCode.value = ''
  takeRid.done()
  if (hasPreset.value) {
    if (m === 'phone') {
      const first = presetAllRows.value[0]
      if (first && first.id != null) activeSource.value = 'wine:' + first.id
      foundWines.value = presetAllRows.value.slice()
      const avail = foundWines.value.filter((r) => !r.expired)
      const presetSet = new Set((props.presetPickedIds || []).map((x) => Number(x)))
      const hit = avail.filter((r) => r.id != null && presetSet.has(r.id)).map((r) => r.key)
      pickedKeys.value = hit.length ? hit : avail.map((r) => r.key)
      queriedOnce.value = true
    } else if (presetCardChoices.value.length > 0) {
      selectPresetCard(presetCardChoices.value[0].cardNo)
    }
    return
  }
  foundWines.value = []
  pickedKeys.value = []
  queriedOnce.value = false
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

// Helium F1(P0)：入口立刻置 submitting 独占锁（覆盖自动 queryByCard 阶段），彻底阻断酒卡模式连点破幂等并发双取酒
async function confirmTake() {
  if (submitting.value) return
  submitting.value = true
  try {
    let chosen = foundWines.value.filter((w) => isPicked(w.key))
    if (!chosen.length) {
      if (mode.value === 'card' && cardNoInput.value.trim() && takeCodeInput.value.trim()) {
        await queryByCard()
        chosen = foundWines.value.filter((w) => isPicked(w.key))
        if (!chosen.length) return
      } else {
        showToast('请先查询并勾选要取出的存酒', true)
        return
      }
    }
    await doSubmitTake(chosen)
  } finally {
    submitting.value = false
  }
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
      return showToast('请输入酒卡号和取酒码', true)
    }
  }

  try {
    if (live.on) {
      const oid = currentOrderId()
      const ids = chosen.map((w) => w.id).filter((id): id is number => id != null)
      const takeSig = JSON.stringify([
        ids,
        oid || 0,
        takeMode.value,
        mode.value,
        mode.value === 'phone' ? (usingSource ? activeSource.value : ph) : cardNoInput.value.trim(),
      ])
      const body: any = {
        wineIds: ids,
        orderId: oid,
        remainAfter: takeMode.value === 'full' ? 0 : null,
        requestId: takeRid.get(takeSig),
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
      state._wineDirtySeq = (state._wineDirtySeq || 0) + 1
      await Promise.all([refreshLockers().catch(() => {}), refreshTables().catch(() => {})])
      if (props.fromLockers && !activeTid.value) {
        closeOverlay()
      } else if (props.fromWorkbench && !activeTid.value) {
        closeOverlay()
      } else if (activeTid.value) {
        state.activeTableId = activeTid.value
        state.activeSubBillIdx = targetSubIdx.value
        openOverlay('TableDetailSheet', {})
      } else {
        closeOverlay()
      }
      showToast(takeMode.value === 'full' ? ('已核验取完 ' + cnt + ' 瓶存酒') : ('已核验取出 ' + cnt + ' 瓶到 ' + activeTid.value))
    } else {
      const tbl = t.value
      const sb = tbl && tbl.subBills && (tbl.subBills[targetSubIdx.value] || tbl.subBills[0])
      chosen.forEach((row) => {
        const l = row.raw
        if (!l) return
        if (takeMode.value === 'full' || !activeTid.value) {
          l.occupied = false
          l.inUseTable = null
        } else {
          l.inUseTable = activeTid.value
          if (sb && !sb.items.some((x: any) => x._wine && x._slot === l.slot)) {
            sb.items.push({
              uid: uid(),
              name: '取存酒 · ' + l.wine,
              spec: l.slot + ' 柜已核验出库 · ' + (Number(l.remain) >= 10 ? '整瓶 1 支' : ('余瓶 0.' + Math.max(1, Math.min(9, Math.round(Number(l.remain) || 1))) + ' 支')),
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
      if (props.fromWorkbench && !activeTid.value) {
        closeOverlay()
      } else if (activeTid.value) {
        state.activeTableId = activeTid.value
        state.activeSubBillIdx = targetSubIdx.value
        openOverlay('TableDetailSheet', {})
      } else {
        closeOverlay()
      }
      showToast(takeMode.value === 'full' || !activeTid.value ? ('已核验取完 ' + chosen.length + ' 瓶存酒') : ('已核验取出 ' + chosen.length + ' 瓶到 ' + activeTid.value))
    }
  } catch (e: any) {
    if (e && e.code === Api.REQUEST_ID_REUSED) takeRid.done()
    showToast((e && e.message) || '取酒核验失败', true)
  }
}

function onPickTargetTable(e: any) {
  const idx = Number((e && e.detail && e.detail.value) || 0)
  const nextTid = idx > 0 && openTables.value[idx - 1] ? String(openTables.value[idx - 1].id) : ''
  if (nextTid === pickedTid.value) return
  pickedTid.value = nextTid
  targetSubIdx.value = 0
  takeRid.done()
  takeMode.value = nextTid ? 'table' : 'full'
  // 1.0.13 #3：从存酒管理点「取酒」进入时，保留预设酒水与客人号源，仅切换目标桌台/核销取完去向
  if (hasPreset.value) return
  // Helium P0/P1 防串桌串客红线：切桌立清查酒结果、勾选、验证码、号源态并作废在飞查酒请求
  wineQuerySeq++
  loading.value = false
  pickedKeys.value = []
  foundWines.value = []
  queriedOnce.value = false
  smsCode.value = ''
  smsMockCode.value = ''
  livePhoneOpts.value = []
  activeSource.value = ''
  const seq = ++tablePhoneSeq
  if (live.on && nextTid) {
    const oid = currentOrderId()
    if (oid) {
      Api.getTablePhones(oid).then((opts: Api.TablePhoneOption[]) => {
        if (seq !== tablePhoneSeq || pickedTid.value !== nextTid) return
        livePhoneOpts.value = opts || []
      }).catch(() => {})
    }
  }
}

function backToTable() {
  if (props.fromWorkbench || !props.tid) {
    closeOverlay()
    return
  }
  state.activeTableId = props.tid
  openOverlay('TableDetailSheet', {})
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
  if (hasPreset.value) {
    foundWines.value = presetAllRows.value.slice()
    const avail = foundWines.value.filter((r) => !r.expired)
    const presetSet = new Set((props.presetPickedIds || []).map((x) => Number(x)))
    const hit = avail.filter((r) => r.id != null && presetSet.has(r.id)).map((r) => r.key)
    pickedKeys.value = hit.length ? hit : avail.map((r) => r.key)
    queriedOnce.value = true
    const first = foundWines.value[0]
    if (first && first.id != null) {
      activeSource.value = 'wine:' + first.id
    }
    if (presetCardChoices.value.length > 0) {
      cardNoInput.value = presetCardChoices.value[0].cardNo
    }
    return
  }
  if (live.on) {
    const oid = currentOrderId()
    const initTid = pickedTid.value
    const seq = ++tablePhoneSeq
    if (oid) {
      const opts = await Api.getTablePhones(oid).catch(() => [] as Api.TablePhoneOption[])
      if (seq !== tablePhoneSeq || pickedTid.value !== initTid) return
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
    <view class="relative sheet-up k63-td-sheet k63-td-tall flex flex-col overflow-hidden">
      <view class="k63-op-top-pin">
        <view class="k63-op-grabber"></view>
        <view class="k63-op-head">
          <view class="k63-op-head-l">
            <view class="k63-op-back" data-qa="tw-back" @click="backToTable()">‹</view>
            <view class="min-w-0">
              <text class="k63-op-tid font-display">{{ activeTid ? (activeTid + ' · 智能取酒') : '智能取酒' }}</text>
              <view class="k63-op-sub">支持预订/充值号默认查酒、验证码核验及酒卡取酒</view>
            </view>
          </view>
        </view>
        <!-- 1.0.10 昨日-18 + 1.0.11 #2：顶部目标桌台选择框加高放大醒目展示 -->
        <view class="px-5 pb-3">
          <picker mode="selector" :range="tablePickerLabels" :value="tablePickerIdx" @change="onPickTargetTable">
            <view class="px-4 py-3 rounded-2xl bg-[#09090D] border border-white/[0.16] flex items-center justify-between" data-qa="tw-table-picker">
              <text class="text-[13px] font-medium text-[#9DA4B8]">目标桌台</text>
              <text class="font-mono-num text-[14px] font-semibold text-[#F4F6FA]">{{ activeTid || '不选桌台（核销取完）' }} ▾</text>
            </view>
          </picker>
        </view>
      </view>

      <scroll-view scroll-y enhanced :show-scrollbar="false" class="k63-op-body-scroll no-scrollbar">
        <view class="k63-op-body-in space-y-3">
          <!-- 顶部方式切换：手机号+验证码 / 酒卡号+取酒码 -->
          <view class="k63-tw-tabs">
            <view class="k63-tw-tab" :class="flagCls(isPhoneMode, 'k63-tw-tab-on')" data-qa="tw-tab-phone" @click="switchMode('phone')">手机号 + 验证码</view>
            <view class="k63-tw-tab" :class="flagCls(isCardMode, 'k63-tw-tab-on')" data-qa="tw-tab-card" @click="switchMode('card')">酒卡号 + 取酒码</view>
          </view>

          <!-- 方式一：手机号 + 6位短信验证码 -->
          <template v-if="mode === 'phone'">
            <!-- 自动检测到的本桌预订号 / 充值号快捷切换（脱敏展示，点选即查） -->
            <view v-if="quickPhones.length > 0" class="space-y-1.5">
              <view class="text-[11px] text-[#8E93A4]">{{ hasPreset ? '关联存酒客人（点击下方获取短信验证码）' : '本桌关联手机号（点击直接查该号存酒）' }}</view>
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

          <!-- 方式二：酒卡号查订单 + 取酒码核验取出（1.0.11 #2 & 1.0.13 #3/#7：去掉存酒订单号字样；多张酒卡支持顶部单手切卡防混选） -->
          <template v-else>
            <view v-if="presetCardChoices.length > 1" class="space-y-1.5" data-qa="tw-preset-cards">
              <view class="text-[11px] text-[#8E93A4]">该客人名下多张酒卡（按酒卡分别输入取酒码核验）</view>
              <view class="k63-tw-qbox">
                <view
                  v-for="pc in presetCardChoices"
                  :key="pc.cardNo"
                  class="k63-tw-qpill font-mono-num"
                  :class="cardNoInput === pc.cardNo ? 'k63-tw-qpill-on' : ''"
                  @click="selectPresetCard(pc.cardNo)"
                >
                  <text class="k63-tw-qtag">酒卡</text>
                  <text>{{ pc.cardNo }} ({{ pc.count }}支)</text>
                </view>
              </view>
            </view>
            <view class="space-y-1.5">
              <view class="text-[11px] text-[#8E93A4]">酒卡号（输入后点击右边查询）</view>
              <view class="k63-sms-row">
                <input
                  :value="cardNoInput"
                  placeholder="输入酒卡号（如 JK884201 或 A01）"
                  placeholder-style="color:#5E667A"
                  :maxlength="24"
                  class="k63-tw-in font-mono-num"
                  data-qa="tw-card-input"
                  @input="onCardInput"
                  @confirm="queryByCard()"
                />
                <view class="k63-tw-qbtn" data-qa="tw-card-search" @click="queryByCard()">{{ loading ? '查询中' : '查询' }}</view>
              </view>
            </view>
            <view class="space-y-1.5">
              <view class="text-[11px] text-[#8E93A4]">取酒码（6 位核验码，输入后点下方取出）</view>
              <view class="k63-sms-row">
                <input
                  type="number"
                  :value="takeCodeInput"
                  placeholder="输入 6 位取酒码"
                  placeholder-style="color:#5E667A"
                  :maxlength="8"
                  class="k63-tw-in font-mono-num"
                  data-qa="tw-takecode-input"
                  @input="onTakeCodeInput"
                />
              </view>
            </view>
            <view v-if="!live.on" class="text-[10px] text-[#8E93A4] font-mono-num">演示酒卡：JK884201 / 取酒码 668842（或 JK591002 / 559910）</view>
          </template>

          <!-- 查出的存酒列表（#11 同一酒水合并展示，直接加减选择取出数量） -->
          <view class="space-y-2">
            <view class="flex items-center justify-between text-[11px] text-[#8E93A4]">
              <text>名下在存酒水（{{ groupedWines.length }} 款 · 共 {{ foundWines.length }} 支）</text>
              <view v-if="totalAvailCount > 0" class="flex items-center gap-2.5 font-mono-num">
                <text>已选 {{ pickedKeys.length }} 支</text>
                <text class="text-[#E06478]" @click="togglePickAllWines()">{{ pickedKeys.length >= totalAvailCount ? '清空' : '全选' }}</text>
              </view>
            </view>
            <view v-if="loading" class="k63-tw-empty">正在查询存酒记录…</view>
            <view v-else-if="groupedWines.length > 0" class="k63-tw-wlist">
              <view
                v-for="g in groupedWines"
                :key="g.groupKey"
                class="k63-tw-wcard"
                :class="g.pickedQty > 0 ? 'k63-tw-wcard-on' : ''"
                :data-qa="'tw-wine-group-' + g.groupKey"
                @click="setGroupQty(g, g.pickedQty > 0 ? 0 : 1)"
              >
                <view class="flex-1 min-w-0">
                  <view class="flex items-center gap-2">
                    <text class="text-xs font-medium text-[#F3F4F8] truncate">{{ g.wine }}</text>
                    <text class="px-1.5 py-0.5 rounded bg-white/[0.08] text-[10px] font-mono-num text-[#CFD6E6] shrink-0">存 {{ g.availRows.length }} 支</text>
                  </view>
                  <view class="text-[10px] text-[#8E93A4] font-mono-num mt-0.5 truncate">{{ g.subMeta }}</view>
                </view>
                <view class="k63-ord-step shrink-0" @click.stop>
                  <view class="k63-ord-sbtn font-mono-num" @click="setGroupQty(g, g.pickedQty - 1)">−</view>
                  <text class="k63-ord-sqty font-mono-num">{{ g.pickedQty }}</text>
                  <view class="k63-ord-sbtn k63-ord-sbtn-p font-mono-num" @click="setGroupQty(g, g.pickedQty + 1)">+</view>
                </view>
              </view>
            </view>
            <view v-else class="k63-tw-empty">
              {{ queriedOnce ? '暂未查到匹配的在存酒水，请切换手机号或核对酒卡号' : (mode === 'phone' ? '请选择本桌手机号或输入手机号查询存酒' : '请输入酒卡号点右侧「查询」查存酒，输入取酒码后点下方取出') }}
            </view>
          </view>

          <!-- 取出方式 -->
          <view v-if="foundWines.length > 0" class="space-y-1.5">
            <view class="text-[11px] text-[#8E93A4]">取出方式</view>
            <view class="k63-tw-mode">
              <view v-if="activeTid" class="k63-tw-mbtn" :class="flagCls(isTableTake, 'k63-tw-mbtn-on')" data-qa="tw-mode-table" @click="takeMode = 'table'">取出到 {{ activeTid }} 饮用</view>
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
