<!--
  员工页（店主和岗位开了"后台管理"的人能进；平台进店只能看）。上半页是人：谁在职、在哪个岗位、这个月卖了多少；下半页是岗位权限表。
  账号、密码交给底座去管，这里只多管一样：岗位。
  谁能改什么由后端算好放在每一行上（员工的 editable，岗位的 editable、assignable），页面只照着显示，再加一道"不是平台进店"：
  - 管后台的人只能给别人开不超过自己的：自己所在的岗位、比自己大的岗位整行灰着；店主、自己、岗位比自己大的人没有"编辑"。
    能改的岗位上，他自己没有的开关灰着，"最多优惠到"比他自己深的那几档灰着；自己每班赠送有上限的，给别人开赠送时额度先填成跟自己一样。
    页面上先挡一道，真正拦人的是后端。
  - 岗位接口是整条覆盖：拨一个开关、改一档、改额度、改名，都把这一行的全部字段一起发；一行一次只存一样，存不进去恢复原样。
  - 名单上的"本月业绩"要开通业绩和提成、而且能看营业数；"本月提成"要开通、而且能看账和提成。
  - 停用、删岗位都要点两下：第一下变"确认停用""确认删除"（红），3 秒不点自己恢复。
  定稿里的"微信扫码加入"还没做（要等小程序）。页面自己的类名都带 sf- 前缀，免得跟底座的全局样式撞。
-->
<script setup lang="ts">
import { computed, inject, onBeforeUnmount, onMounted, reactive, ref, watch, type Ref } from 'vue'
import * as BarApi from '@/api/bar'
import { SilentRequestError } from '@/config/axios/service'
import { allows } from '../guard'
import ShopSheet from '../components/ShopSheet.vue'

defineOptions({ name: 'ShopStaff' })

const me = inject<Ref<BarApi.Me>>('shopMe')!
const ready = ref(false)
const staff = ref<BarApi.Staff[]>([])
const positions = ref<BarApi.Position[]>([])
const commission = ref<Record<number, number>>({})

/** 能进这一页：店主、管后台的人；平台进店也能进，只能看 */
const allowed = computed(() => allows(me.value, 'admin'))
/** 能改：不是平台进店。具体哪一行能不能改，再看后端回的 editable、assignable */
const writable = computed(() => allowed.value && !me.value.readOnly)
const perfOn = computed(() => !!me.value.modules?.includes('perf'))
/** 本月业绩这一列：开通了业绩和提成，而且能看营业数 */
const showAmount = computed(() => perfOn.value && (me.value.owner || !!me.value.perms?.canSeeSales))
/** 本月提成这一列：开通了业绩和提成，而且能看账和提成 */
const showCommission = computed(() => perfOn.value && (me.value.owner || !!me.value.perms?.canSeeBooks))

const STAFF_COLS = computed(
  () => `grid-template-columns: minmax(220px, 1.6fr) 1fr ${showAmount.value ? '1fr ' : ''}${showCommission.value ? '1fr ' : ''}1.1fr 0.8fr 90px`
)
// 岗位权限表：岗位名、十样权限、删除
const POS_COLS = 'grid-template-columns: minmax(150px, 1.3fr) repeat(2, 0.7fr) 1.2fr 1fr repeat(2, 0.7fr) 0.9fr 1fr 0.8fr 0.9fr 84px'

/** 不能优惠 */
const FLOOR_NONE = 100
/** 不限 */
const FLOOR_ANY = 10
// 最多能优惠到几折。100 是不能优惠，10 是不限
const FLOORS = [
  { value: 100, name: '不能优惠' },
  { value: 95, name: '9.5 折' },
  { value: 90, name: '9 折' },
  { value: 85, name: '8.5 折' },
  { value: 80, name: '8 折' },
  { value: 75, name: '7.5 折' },
  { value: 70, name: '7 折' },
  { value: 60, name: '6 折' },
  { value: 50, name: '5 折' },
  { value: 10, name: '不限' }
]
/** 每班赠送最多 10 万元，单位：分（跟后端一样） */
const CAP_MAX = 10_000_000

type SwitchKey = 'canVoid' | 'canGift' | 'canRefund' | 'canShift' | 'canSeeSales' | 'canSeeBooks' | 'canPromo' | 'canAdmin'
/** 岗位表中间的十列：收银那一组六列，管理那一组四列 */
type PosCol = SwitchKey | 'cap' | 'floor'
const POS_MID: PosCol[] = ['canVoid', 'canGift', 'cap', 'floor', 'canRefund', 'canShift', 'canSeeSales', 'canSeeBooks', 'canPromo', 'canAdmin']
const COL_NAME: Record<PosCol, string> = {
  canVoid: '退单',
  canGift: '赠送',
  cap: '每班赠送',
  floor: '最多优惠到',
  canRefund: '退款',
  canShift: '交班',
  canSeeSales: '看营业数',
  canSeeBooks: '看账和提成',
  canPromo: '建优惠',
  canAdmin: '后台管理'
}
const SWITCHES: SwitchKey[] = ['canVoid', 'canGift', 'canRefund', 'canShift', 'canSeeSales', 'canSeeBooks', 'canPromo', 'canAdmin']

const load = async () => {
  const [s, p] = await Promise.all([BarApi.getStaffList(), BarApi.getPositionList()])
  staff.value = s
  positions.value = p
  syncCaps()
  if (!showCommission.value) {
    commission.value = {}
    return
  }
  try {
    const month = await BarApi.getPerfMonth()
    commission.value = Object.fromEntries(month.list.map((l) => [l.userId, l.commission]))
  } catch {
    // 取不到时接口那边已经弹过错了；提成那一列先空着
    commission.value = {}
  }
}
onMounted(async () => {
  // 门禁进页面之前已经取过"我是谁"；万一那一下没取到，外框会再取，等它取到
  for (let i = 0; i < 40 && !me.value.shopId; i++) await new Promise((r) => setTimeout(r, 50))
  try {
    if (allowed.value) await load()
  } finally {
    ready.value = true
  }
})

const active = computed(() => staff.value.filter((s) => s.status === 0).length)
const owners = computed(() => staff.value.filter((s) => s.owner).length)
/** 分换成元：整数不带小数点，有零头的保留两位，千位加逗号。不带正负号，负号用 minus() 另外放在 ¥ 前面 */
const yuan = (fen: number) => {
  const v = Math.abs(fen)
  const s = v % 100 === 0 ? String(v / 100) : (v / 100).toFixed(2)
  const [a, b] = s.split('.')
  return a.replace(/\B(?=(\d{3})+(?!\d))/g, ',') + (b ? '.' + b : '')
}
/** ¥ 画成小一号的地方，负号放在 ¥ 前面：−¥300 */
const minus = (fen: number) => (fen < 0 ? '−' : '')
/** 输入框里的元：不加逗号 */
const plain = (fen: number) => (fen % 100 === 0 ? String(fen / 100) : (fen / 100).toFixed(2))
/** 输入框里填的元换成分；填得不对回 -1 */
const toFen = (text: string) => (/^\d{1,6}(\.\d{1,2})?$/.test(text) ? Math.round(Number(text) * 100) : -1)
const maskMobile = (m?: string) => (m && m.length === 11 ? `${m.slice(0, 3)} **** ${m.slice(7)}` : '')
const loginText = (ms?: number) => {
  if (!ms) return '—'
  const d = new Date(ms)
  const hm = `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`
  if (d.toDateString() === new Date().toDateString()) return `今天 ${hm}`
  return `${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')} ${hm}`
}
/** 新冒出来的输入框（添加岗位、改岗位名），光标直接放进去 */
const vFocus = { mounted: (el: HTMLElement) => el.focus() }

// ---------- 员工 ----------
const sheet = ref(false)
const saving = ref(false)
const error = ref('')
const form = reactive({ userId: 0, owner: false, status: 0, nickname: '', username: '', mobile: '', positionId: 0, password: '' })
/** 能把人分进去的岗位：添加员工、换岗位的下拉只列这些 */
const assignable = computed(() => positions.value.filter((p) => p.assignable))
/** 开着的开关有几个 */
const weight = (p: BarApi.Position) => SWITCHES.filter((k) => p[k]).length
/** 权限最少的岗位：开着的开关最少；一样多的，最多优惠到的折扣浅的（数大）；再一样，排在前面的 */
const leastPos = (list: BarApi.Position[]) =>
  list.reduce<BarApi.Position | undefined>((best, p) => {
    if (!best) return p
    const a = weight(p)
    const b = weight(best)
    return a < b || (a === b && p.discountFloor > best.discountFloor) ? p : best
  }, undefined)

// 停用要点两下：第一下变"确认停用"，3 秒不点自己恢复
const confirmStop = ref(false)
let stopTimer: ReturnType<typeof setTimeout> | undefined
const resetStop = () => {
  confirmStop.value = false
  clearTimeout(stopTimer)
}
watch(sheet, (open) => !open && resetStop())

const openNew = () => {
  if (!writable.value) return
  Object.assign(form, { userId: 0, owner: false, status: 0, nickname: '', username: '', mobile: '', positionId: leastPos(assignable.value)?.id || 0, password: '' })
  resetStop()
  error.value = ''
  sheet.value = true
}
const openEdit = (s: BarApi.Staff) => {
  if (!writable.value || !s.editable) return
  Object.assign(form, { userId: s.userId, owner: s.owner, status: s.status, nickname: s.nickname, username: s.username, mobile: s.mobile || '', positionId: s.positionId || 0, password: '' })
  resetStop()
  error.value = ''
  sheet.value = true
}
/** 后端的错要显示在面板里的那句话（接口不弹框时才有；弹过框的这里不再写一遍） */
const failText = (e: unknown) => (e instanceof SilentRequestError ? e.message : '')
const save = async () => {
  error.value = ''
  if (!form.nickname.trim()) return (error.value = '请填姓名')
  if (!form.userId && !/^[a-zA-Z0-9]{4,30}$/.test(form.username.trim())) return (error.value = '账号用 4 到 30 位的字母或数字')
  if (form.mobile.trim() && !/^1\d{10}$/.test(form.mobile.trim())) return (error.value = '手机号填 11 位，也可以不填')
  // 一个岗位都没有：岗位那一栏已经写着"先添加岗位"，保存按钮也是灰的
  if (!form.owner && !assignable.value.length) return
  if (!form.owner && !form.positionId) return (error.value = '请选岗位')
  if (!form.userId && (form.password.length < 6 || form.password.length > 16)) return (error.value = '密码 6 到 16 位')
  if (form.userId && form.password && (form.password.length < 6 || form.password.length > 16)) return (error.value = '新密码 6 到 16 位')
  saving.value = true
  try {
    if (form.userId) {
      await BarApi.updateStaff({ userId: form.userId, nickname: form.nickname.trim(), mobile: form.mobile.trim(), positionId: form.owner ? undefined : form.positionId, password: form.password || undefined })
    } else {
      await BarApi.createStaff({ nickname: form.nickname.trim(), username: form.username.trim(), password: form.password, mobile: form.mobile.trim(), positionId: form.positionId })
    }
    sheet.value = false
    await load()
  } catch (e) {
    error.value = failText(e)
  } finally {
    saving.value = false
  }
}
const toggleStatus = async () => {
  const stopping = form.status === 0
  if (stopping && !confirmStop.value) {
    confirmStop.value = true
    clearTimeout(stopTimer)
    stopTimer = setTimeout(() => (confirmStop.value = false), 3000)
    return
  }
  resetStop()
  error.value = ''
  saving.value = true
  try {
    await BarApi.updateStaffStatus(form.userId, stopping ? 1 : 0)
    sheet.value = false
    await load()
  } catch (e) {
    // 启用时在职账号满了，后端的错写在面板里
    error.value = failText(e)
  } finally {
    saving.value = false
  }
}

// ---------- 岗位权限 ----------
/** 这一行能不能改：不是平台进店，而且后端说能改（管后台的人改不了自己所在的岗位、比自己大的岗位） */
const rowEditable = (p: BarApi.Position) => writable.value && !!p.editable
/** 我自己有没有这一样（店主样样都有） */
const myHas = (k: SwitchKey) => me.value.owner || !!me.value.perms?.[k]
/** 这个开关能不能拨：这一行能改；关掉随时能关，打开要我自己也有 */
const canFlip = (p: BarApi.Position, k: SwitchKey) => rowEditable(p) && (!!p[k] || myHas(k))
/** 我自己最多优惠到几折（店主不限） */
const myFloor = computed(() => (me.value.owner ? FLOOR_ANY : (me.value.perms?.discountFloor ?? FLOOR_NONE)))
/** 我自己每班最多送多少（分）。空是不限（店主不限） */
const myCap = computed(() => (me.value.owner ? null : (me.value.perms?.giftCap ?? null)))
/** "最多优惠到"比我自己深的那几档给不了，灰着 */
const floorOff = (v: number) => myFloor.value > FLOOR_ANY && v < myFloor.value

/** 正在存的岗位。一行一次只存一样：接口是整条覆盖，同一行两样同时存会互相盖掉 */
const busy = reactive<Record<number, boolean>>({})
/** 岗位表底下那一行红字：页面上先查出来的错，和加、改、删岗位时后端回的错（收尾时起这几个请求不弹提示） */
const posError = ref('')

/** 这一行要发的全部字段：接口是整条覆盖，少一个后端报错、什么都不改 */
const posBody = (p: BarApi.Position): BarApi.PositionSave & { id: number } => ({
  id: p.id!,
  name: p.name,
  canVoid: !!p.canVoid,
  canGift: !!p.canGift,
  giftLimited: !!p.giftLimited,
  giftCap: p.giftLimited ? p.giftCap : null,
  discountFloor: Number(p.discountFloor),
  canRefund: !!p.canRefund,
  canShift: !!p.canShift,
  canSeeSales: !!p.canSeeSales,
  canSeeBooks: !!p.canSeeBooks,
  canPromo: !!p.canPromo,
  canAdmin: !!p.canAdmin
})

/** 改这一行的几样，连同别的字段一起存；存不进去恢复原样 */
const savePos = async (p: BarApi.Position, patch: Partial<BarApi.PositionSave>) => {
  const id = p.id!
  if (busy[id]) return
  const old = posBody(p)
  Object.assign(p, patch)
  busy[id] = true
  posError.value = ''
  try {
    await BarApi.updatePosition(posBody(p))
  } catch (e) {
    Object.assign(p, old)
    // 后端的错（超出自己的权限……）写在岗位表底下的红字里，不弹提示（收尾时改）
    posError.value = BarApi.errorText(e, '保存失败')
  } finally {
    busy[id] = false
    syncCap(p)
  }
}

const flip = (p: BarApi.Position, k: SwitchKey) => {
  if (!canFlip(p, k)) return
  const patch: Partial<BarApi.PositionSave> = {}
  patch[k] = !p[k]
  // 自己每班赠送有上限的人给别人开赠送：这个岗位不限额、或者额度比自己大的，额度先填成跟自己一样（不然超过自己，后端不让开）
  const cap = myCap.value
  if (k === 'canGift' && patch.canGift && cap != null && (!p.giftLimited || p.giftCap == null || p.giftCap > cap)) {
    patch.giftLimited = true
    patch.giftCap = cap
  }
  savePos(p, patch)
}
const setFloor = (p: BarApi.Position, e: Event) => {
  const v = Number((e.target as HTMLSelectElement).value)
  if (v !== p.discountFloor) savePos(p, { discountFloor: v })
}

// 每班赠送：输入框里填元，空着是不限。离开输入框或按回车就存
const capDraft = reactive<Record<number, string>>({})
const capOf = (p: BarApi.Position) => (p.giftLimited && p.giftCap != null ? p.giftCap : null)
const syncCap = (p: BarApi.Position) => {
  if (p.id) capDraft[p.id] = capOf(p) == null ? '' : plain(capOf(p)!)
}
const syncCaps = () => positions.value.forEach(syncCap)
const saveCap = (p: BarApi.Position) => {
  const id = p.id!
  if (!rowEditable(p) || busy[id]) return syncCap(p)
  const text = (capDraft[id] ?? '').trim()
  const cur = capOf(p)
  if (!text) return cur == null ? syncCap(p) : savePos(p, { giftLimited: false, giftCap: null })
  const fen = toFen(text)
  if (fen < 1 || fen > CAP_MAX) {
    posError.value = '每班赠送额度 0.01 到 100000 元'
    return syncCap(p)
  }
  if (fen === cur) return syncCap(p)
  return savePos(p, { giftLimited: true, giftCap: fen })
}
const blurTarget = (e: Event) => (e.target as HTMLInputElement).blur()

// 改岗位名：点一下名字
const renaming = ref(0)
const renameText = ref('')
const startRename = (p: BarApi.Position) => {
  if (!rowEditable(p)) return
  renaming.value = p.id!
  renameText.value = p.name
}
const rename = (p: BarApi.Position) => {
  const name = renameText.value.trim()
  renaming.value = 0
  if (!name || name === p.name) return
  savePos(p, { name })
}

// 添加岗位：新的岗位什么都没开
const addingPos = ref(false)
const newPos = ref('')
const addPos = async () => {
  const name = newPos.value.trim()
  addingPos.value = false
  newPos.value = ''
  if (!name || !writable.value) return
  posError.value = ''
  try {
    await BarApi.createPosition({
      name,
      canVoid: false,
      canGift: false,
      giftLimited: false,
      giftCap: null,
      discountFloor: FLOOR_NONE,
      canRefund: false,
      canShift: false,
      canSeeSales: false,
      canSeeBooks: false,
      canPromo: false,
      canAdmin: false
    })
  } catch (e) {
    // 后端的错（重名了……）写在岗位表底下的红字里，不弹提示（收尾时改）
    posError.value = BarApi.errorText(e, '添加失败')
    return
  }
  await load()
}

// 删岗位要点两下：第一下变"确认删除"，3 秒不点自己恢复。上面还有人的删不了
const confirmDel = ref(0)
let delTimer: ReturnType<typeof setTimeout> | undefined
const removePos = async (p: BarApi.Position) => {
  if (!rowEditable(p) || p.staffCount) return
  if (confirmDel.value !== p.id) {
    confirmDel.value = p.id!
    clearTimeout(delTimer)
    delTimer = setTimeout(() => (confirmDel.value = 0), 3000)
    return
  }
  clearTimeout(delTimer)
  confirmDel.value = 0
  posError.value = ''
  try {
    await BarApi.deletePosition(p.id!)
  } catch (e) {
    // 删不了（刚有人被分到这个岗位……）写在岗位表底下
    posError.value = BarApi.errorText(e, '删除失败')
    return
  }
  await load()
}
onBeforeUnmount(() => {
  clearTimeout(stopTimer)
  clearTimeout(delTimer)
})
</script>

<template>
  <template v-if="allowed">
    <div class="head">
      <span class="head-title">员工</span>
      <span class="mute">{{ staff.length }} 人 · 在职 {{ active }}{{ staff.length - active ? ' · 已停用 ' + (staff.length - active) : '' }}</span>
      <span v-if="writable" class="head-right"><button type="button" class="btn btn-silver tap" @click="openNew">添加员工</button></span>
    </div>

    <div class="tbl card" style="margin-top: 0">
      <div class="tr th" :style="STAFF_COLS">
        <span>员工</span><span>岗位</span><span v-if="showAmount">本月业绩</span><span v-if="showCommission">本月提成</span><span>最近登录</span><span>状态</span><span>{{ writable ? '操作' : '' }}</span>
      </div>
      <div v-for="s in staff" :key="s.userId" class="tr td" :class="{ 'sf-off': s.status !== 0 }" :style="STAFF_COLS">
        <span style="display: flex; align-items: center; gap: 14px; min-width: 0">
          <span class="avatar" aria-hidden="true">{{ s.nickname.slice(0, 1) }}</span>
          <span style="min-width: 0">
            <span class="name">{{ s.nickname }}</span>
            <span class="mute" style="display: block; margin-top: 2px; font-size: 12px">{{ s.username }}{{ maskMobile(s.mobile) ? ' · ' + maskMobile(s.mobile) : '' }}</span>
          </span>
        </span>
        <span>{{ s.positionName || '没分岗位' }}</span>
        <span v-if="showAmount">
          <span v-if="s.monthAmount" class="money">{{ minus(s.monthAmount) }}<i>¥</i>{{ yuan(s.monthAmount) }}</span>
          <template v-else>—</template>
        </span>
        <span v-if="showCommission">
          <span v-if="commission[s.userId]" class="money">{{ minus(commission[s.userId]) }}<i>¥</i>{{ yuan(commission[s.userId]) }}</span>
          <template v-else>—</template>
        </span>
        <span>{{ loginText(s.loginDate) }}</span>
        <span class="state"><span class="dot" :class="s.status === 0 ? 'green' : ''"></span>{{ s.status === 0 ? '在职' : '已停用' }}</span>
        <span><a v-if="writable && s.editable" class="link tap" @click="openEdit(s)">编辑</a></span>
      </div>
    </div>

    <div class="head" style="margin-top: 14px">
      <span class="sf-h2">岗位权限</span>
    </div>
    <div class="tbl card" style="margin-top: 0">
      <!-- 窄屏放不下时，这张表自己横着滚 -->
      <div class="sf-scroll">
        <div class="sf-wide">
          <div class="tr sf-group" :style="POS_COLS">
            <span></span>
            <span class="sf-g" style="grid-column: span 6">收银</span>
            <span class="sf-g" style="grid-column: span 4">管理</span>
            <span></span>
          </div>
          <div class="tr th" :style="POS_COLS">
            <span>岗位</span>
            <span v-for="c in POS_MID" :key="c">{{ COL_NAME[c] }}</span>
            <span></span>
          </div>
          <!-- 店主：样样都有、不限，改不了 -->
          <div class="tr td" :style="POS_COLS">
            <span class="sf-pos"><span class="name">店主</span><span class="mute sf-count">{{ owners }} 人</span></span>
            <template v-for="c in POS_MID" :key="c">
              <span v-if="c === 'cap' || c === 'floor'" class="txt2">不限</span>
              <span v-else><i class="sf-sw is-on is-fixed" role="switch" aria-checked="true" aria-disabled="true" :aria-label="'店主' + COL_NAME[c]"></i></span>
            </template>
            <span></span>
          </div>
          <div v-for="p in positions" :key="p.id" class="tr td" :style="POS_COLS">
            <span class="sf-pos">
              <input v-if="renaming === p.id" v-model="renameText" v-focus class="sf-input" maxlength="10" :aria-label="p.name + '改名'" @keyup.enter="rename(p)" @blur="rename(p)" />
              <template v-else>
                <a v-if="rowEditable(p)" class="name tap" @click="startRename(p)">{{ p.name }}</a>
                <span v-else class="name">{{ p.name }}</span>
                <span class="mute sf-count">{{ p.staffCount || 0 }} 人</span>
              </template>
            </span>
            <template v-for="c in POS_MID" :key="c">
              <!-- 每班赠送：赠送没开时是"—" -->
              <span v-if="c === 'cap'">
                <span v-if="!p.canGift" class="sf-none">—</span>
                <label v-else class="sf-cap" :class="{ 'is-off': !rowEditable(p) }">
                  <i v-if="capDraft[p.id!]">¥</i>
                  <input
                    v-model="capDraft[p.id!]"
                    inputmode="decimal"
                    maxlength="9"
                    placeholder="不限"
                    :disabled="!rowEditable(p) || busy[p.id!]"
                    :aria-label="p.name + '每班赠送'"
                    @keyup.enter="blurTarget"
                    @blur="saveCap(p)"
                  />
                </label>
              </span>
              <span v-else-if="c === 'floor'">
                <select class="sf-select" :value="p.discountFloor" :disabled="!rowEditable(p) || busy[p.id!]" :aria-label="p.name + '最多优惠到'" @change="setFloor(p, $event)">
                  <option v-for="f in FLOORS" :key="f.value" :value="f.value" :disabled="floorOff(f.value)">{{ f.name }}</option>
                </select>
              </span>
              <span v-else>
                <i
                  class="sf-sw"
                  :class="{ 'is-on': p[c], 'is-fixed': !canFlip(p, c), tap: canFlip(p, c) }"
                  role="switch"
                  :aria-checked="!!p[c]"
                  :aria-disabled="!canFlip(p, c)"
                  :aria-label="p.name + COL_NAME[c]"
                  @click="flip(p, c)"
                ></i>
              </span>
            </template>
            <span>
              <a v-if="rowEditable(p) && !p.staffCount" class="link tap" :class="{ 'sf-red': confirmDel === p.id }" @click="removePos(p)">{{ confirmDel === p.id ? '确认删除' : '删除' }}</a>
            </span>
          </div>
          <div v-if="writable" class="tr td" :style="POS_COLS">
            <span>
              <input v-if="addingPos" v-model="newPos" v-focus class="sf-input" placeholder="岗位名" maxlength="10" aria-label="岗位名" @keyup.enter="addPos" @blur="addPos" />
              <a v-else class="link tap" @click="addingPos = true">添加岗位</a>
            </span>
          </div>
        </div>
      </div>
      <div v-if="posError" class="err sf-err" role="alert">{{ posError }}</div>
    </div>

    <ShopSheet v-model="sheet" :title="form.userId ? '编辑员工' : '添加员工'" :sub="form.userId ? form.username : ''">
      <label class="field"><span>姓名</span><input v-model="form.nickname" maxlength="20" placeholder="单上显示的名字" /></label>
      <label v-if="!form.userId" class="field"><span>账号</span><input v-model="form.username" maxlength="30" placeholder="登录用，4 到 30 位字母或数字" autocomplete="off" autocapitalize="off" spellcheck="false" /></label>
      <label class="field"><span>手机号</span><input v-model="form.mobile" maxlength="11" placeholder="可以不填" inputmode="numeric" /></label>
      <label v-if="!form.owner && assignable.length" class="field">
        <span>岗位</span>
        <select v-model="form.positionId">
          <option :value="0" disabled>请选岗位</option>
          <option v-for="p in assignable" :key="p.id" :value="p.id">{{ p.name }}</option>
        </select>
      </label>
      <div v-else-if="!form.owner" class="field">
        <span>岗位</span>
        <div class="sf-hint">先添加岗位</div>
      </div>
      <label class="field">
        <span>{{ form.userId ? '新密码' : '密码' }}</span>
        <input v-model="form.password" maxlength="16" :placeholder="form.userId ? '不改就空着' : '6 到 16 位 · 首次登录需改'" autocomplete="new-password" />
      </label>
      <div v-if="error" class="err" role="alert">{{ error }}</div>
      <template #foot>
        <button
          v-if="form.userId && !form.owner && form.userId !== me.userId"
          type="button"
          class="btn btn-ghost tap"
          :class="{ 'btn-danger': confirmStop }"
          :disabled="saving"
          @click="toggleStatus"
        >
          {{ form.status !== 0 ? '启用' : confirmStop ? '确认停用' : '停用' }}
        </button>
        <button type="button" class="btn btn-silver tap" style="flex: 1" :disabled="saving || (!form.owner && !assignable.length)" @click="save">保存</button>
      </template>
    </ShopSheet>
  </template>
  <div v-else-if="ready" class="empty" style="padding-top: 120px">没有后台管理的权限</div>
</template>

<style lang="scss" scoped>
.sf-h2 {
  font-family: var(--serif);
  font-size: 22px;
  line-height: 30px;
  font-weight: 600;
  letter-spacing: 0.06em;
  color: #fff;
}
.td.sf-off .name,
.td.sf-off .avatar {
  opacity: 0.45;
}
// 岗位表比内容区宽时自己横着滚，不把整页撑宽
.sf-scroll {
  overflow-x: auto;
}
.sf-wide {
  min-width: 1000px;
}
// 表头上面一行："收银""管理"两组，下面一条细线管着这一组的几列（.tr 是外框的全局样式，这里写两个类压过它）
.tr.sf-group {
  height: 34px;
  align-items: end;
  border-bottom: 0;
}
.sf-g {
  margin-right: 18px;
  padding-bottom: 6px;
  border-bottom: 0.5px solid rgba(255, 255, 255, 0.16);
  font-size: 12px;
  letter-spacing: 0.12em;
  color: var(--txt2);
}
.sf-pos {
  display: flex;
  align-items: baseline;
  min-width: 0;
  .name {
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
}
.sf-count {
  flex: none;
  margin-left: 10px;
  font-size: 12px;
}
.sf-none {
  color: rgba(255, 255, 255, 0.28);
}
.link.sf-red {
  color: var(--red);
}
.err.sf-err {
  margin: 0;
  padding: 14px 22px;
  border-top: 0.5px solid var(--hair);
}
// 开关：开着是银色，关着是空的；灰着的是改不了的
.sf-sw {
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
.sf-select {
  height: 34px;
  padding: 0 12px;
  border-radius: 17px;
  border: 0.5px solid rgba(255, 255, 255, 0.16);
  background: rgba(255, 255, 255, 0.05);
  color: var(--txt);
  font-size: 13px;
  font-family: inherit;
  outline: none;
  cursor: pointer;
  appearance: none;
  -webkit-appearance: none;
  &:disabled {
    cursor: default;
    opacity: 0.45;
  }
  option {
    background: #1e1e21;
    color: var(--txt);
  }
  option:disabled {
    color: rgba(255, 255, 255, 0.3);
  }
}
// 每班赠送：小胶囊输入框，空着显示"不限"
.sf-cap {
  display: inline-flex;
  align-items: center;
  width: 88px;
  height: 34px;
  padding: 0 12px;
  border-radius: 17px;
  border: 0.5px solid rgba(255, 255, 255, 0.16);
  background: rgba(255, 255, 255, 0.05);
  font-size: 13px;
  color: var(--txt);
  cursor: text;
  &:focus-within {
    border-color: rgba(255, 255, 255, 0.5);
  }
  i {
    font-style: normal;
    margin-right: 3px;
    color: var(--txt2);
  }
  input {
    flex: 1;
    min-width: 0;
    border: 0;
    outline: none;
    background: transparent;
    color: inherit;
    font: inherit;
    font-variant-numeric: tabular-nums;
    &::placeholder {
      color: var(--txt2);
    }
  }
  &.is-off {
    cursor: default;
    opacity: 0.45;
  }
}
.sf-input {
  width: 130px;
  height: 34px;
  padding: 0 12px;
  border-radius: 17px;
  border: 0.5px solid rgba(255, 255, 255, 0.4);
  background: rgba(255, 255, 255, 0.06);
  color: var(--txt);
  font-size: 14px;
  font-family: inherit;
  outline: none;
}
// 一个岗位都没有时，岗位那一栏的样子跟输入框一样大，字是淡的
.sf-hint {
  margin-top: 8px;
  height: 46px;
  padding: 0 14px;
  border-radius: 12px;
  border: 0.5px dashed rgba(255, 255, 255, 0.18);
  display: flex;
  align-items: center;
  font-size: 15px;
  color: var(--mute);
}
</style>
