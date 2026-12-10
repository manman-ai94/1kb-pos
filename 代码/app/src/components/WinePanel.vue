<!--
  存酒（增值模块）。
  手机：上面两个数（在存几瓶、即将到期几瓶）和"新增存酒"、搜索、筛选、名单；点一瓶，详情从底部滑出。
  平板：左边名单，右边是选中那一瓶的详情、记录和主按钮。
  存的是客人的东西：平台关掉存酒以后（以前开过），导航照样有"存酒"，这一页只读（readonly）：顶上"新增存酒"换成"已停用"，
    没有拍照；查、取、延期、作废、编辑、撤销、查历史照常。开没开以后端名单回的 readonly 为准。
  手机号：店员手里只有尾号（phoneTail），名单、详情、取酒面板一律写"王先生 · 尾号 6621"；完整号码只有店主有，详情里多一行"手机号"。
  搜索：店员按尾号、称呼找（输满 11 位后端只拿最后 4 位当尾号找）；店主还能按完整手机号找。
    筛选：全部、即将到期，店主多一个"历史"：填满 11 位手机号查这位客人所有的酒，每瓶后面标"在存""已取完""已作废"。
  酒名：从单上存的、有规格的，酒名后面跟着规格写（"麦卡伦 12 年 · 整瓶"，utils/format 的 wineName），名单、详情、取酒、作废都是。
  日子："存入""来自 A3 · 11-29"写存的那一次的营业日（后端回的 storedDate），到期日就是从它往后数的，两个对得上；
    记录下面的小字是那一下真的几月几号几点。
  名单右边（手机上）：能取的"取酒"；过期的店员是灰的"已过期"、店主是"延期"（点了直接延 30 天）；店员手机号错 5 次被锁住的是灰的"已锁定"。
    延期带上店主看着的到期日：回包丢了再点、另一台手机上刚延过，后端报"到期日刚变过，刷新后再看"，不会延两回。
  详情一屏只有三种能点的：照片（点了看大图）、主按钮、店主的"更多"。
    主按钮：取酒；过期时店员是灰的"已过期 · 找店主延期"、店主是"延 30 天"；查历史看到的取完、作废的是灰的"已取完""已作废"。
    "更多"（只有店主）：编辑、延 30 天（没过期时）、作废、撤销上次取酒（最近一条是没撤销过的取酒才有，点两下）。
    记录：存入、取酒、延期、作废、编辑、撤销取酒；有照片的后面一个"照片"；被撤销的取酒划掉、标"已撤销"。
      延期、作废、编辑写说明（延到哪天、原因、改了什么）；撤销取酒写撤的是哪一次和撤完剩多少（"撤销 11-29 20:02 阿杰的取酒 · 剩余约 8 成"）。
  取酒面板：客人报的完整手机号（后端核对，错了写"手机号不对，还能试 N 次"）、取完之后还剩几成、剩几成时可以拍一张；
    选"剩几成"点一下就取，选"取完"点两下。店员取完以后按编号就取不到这一瓶了：清掉选中、关掉面板，只刷新名单；
    刷新时碰上"这瓶存酒不存在"（别人在另一台手机上刚取完）也一样，不报错。店主取完、作废、撤销以后照样看得到这一瓶。
  取酒防重复（操作编号）：后端认"同一个人、同一瓶、取完之后剩的一样"就是同一次，回包丢了原样再点不会多取。
    编号只在取成了、或者报"操作编号重复了"时换；没取成的那一次（报错了、回包丢了）连同选的、填的一起记下，
    关了面板、离开页面再回来，同一瓶打开还是那样（换了"剩几成"才换编号）。
    只有一种情况不照草稿恢复：这一瓶现在的余量比草稿记的"打开那一刻"还多（店主编辑改多了、撤销了一次取酒）。
      回包丢了、其实取成的那种，余量只会变少；变多了说明草稿已经过时（照旧余量排的那一排会把能选的卡在下面），
      连同编号一起扔掉，打开是空的、照现在的余量排（上一次就算取成了也已经被撤掉，后端也不会再拿那个编号当"取过了"）。
    "取完之后"那一排照打开面板那一刻的余量排，不跟着刷新回来的余量变（店员选的那一档不会自己消失）；
    回包丢了、后端出错（不知道取成没有）：刷新以后这一瓶已经是取完之后的样子（或者取完的那瓶没了），就当上一次取成了，
    关掉面板，灰字写"刚才已经取过了"（不是出错，不用红字）。后端说余量变了（"取完之后剩的要比现在少"，别人刚取过）：
    照新的余量重排，选的那一档不在了就清掉。
  撤销上次取酒带上详情里最新那一条取酒的编号：看过以后又有人取过，后端报"这瓶刚有人取过，刷新后再看"，不会撤成别人那一次；
    回包丢了再点，后端认出那一次已经撤了，回成功。编辑回包丢了再点保存也一样（带的照片已经挂上了，后端当没改）。
  编辑改余量带上打开那一刻的余量，这期间有人取过后端会拦；编辑面板关了刷新一下，重新打开看到的是新的。
  取酒、作废盖在详情上面（关了回到详情）；新增存酒、编辑用 WineStore（编辑也在那里，跟新增共用选酒、余量、照片）。
  酒瓶旁边那根小柱子是余量：满的是没开封，越矮剩得越少。
-->
<script lang="ts">
/** 取酒面板上没取成的那一次（报错了、回包丢了）：选的、填的和操作编号 */
interface TakeDraft {
  /** 打开面板那一刻这一瓶还剩多少（"取完之后"那一排照它排） */
  from: number
  /** 取完之后还剩多少 */
  to: number
  phone: string
  photoPath: string
  photoId: number
  /** 这一次的操作编号 */
  rid: string
}
// 放在这里（模块级，不跟着面板）：关了面板、离开页面再回来也还在。键是"第几个登录的人 | 哪一瓶"：换了人登录就用不上上一个人的
const takeDrafts = new Map<string, TakeDraft>()
</script>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import * as Api from '@/api/bar'
import type { Wine, WineList, WineLog } from '@/api/bar'
import WineStore from '@/components/WineStore.vue'
import type { ApiError } from '@/utils/request'
import { dropModule, markStale, me, sessionGen } from '@/utils/session'
import { clock, customerText, img, remainText, wineName, wineTakeOptions } from '@/utils/format'
import { rid as newRid } from '@/utils/rid'
import { choosePhoto } from '@/utils/upload'

const props = defineProps<{
  wide: boolean
  /** 存酒关着（以前开过）：没有"新增存酒"和拍照。名单取回来以后以后端说的为准 */
  readonly?: boolean
}>()

/** 几天之内算快到期（跟后端 BarWineService.SOON_DAYS 一样） */
const SOON_DAYS = 7
const VOID_REASONS = ['过期没人取', '客人不要了', '存错了']
type Mode = 'all' | 'soon' | 'history'
type MoreKey = 'edit' | 'extend' | 'void' | 'undo'
const MORE_NAMES: Record<MoreKey, string> = { edit: '编辑', extend: '延 30 天', void: '作废', undo: '撤销上次取酒' }

const data = ref<WineList | null>(null)
const history = ref<Wine[] | null>(null) // 店主按完整手机号查的历史；还没填满 11 位是空
const mode = ref<Mode>('all')
const keyword = ref('')
const selectedId = ref(0)
const detail = ref<Wine | null>(null)
const busy = ref(false)
const error = ref('')
// 不是出错、只是告诉一声的（"刚才已经取过了"）：写在报错的位置，灰字。跟 error 一起清（clearMsg）
const notice = ref('')
const clearMsg = () => {
  notice.value = error.value = ''
}
const sheet = ref(false) // 手机上从底部滑出的详情
const sub = ref<'' | 'take' | 'void'>('') // 取酒、作废的面板（盖在详情上面）
const more = ref(false) // 详情底部的"更多"点开了
const formOpen = ref(false) // 新增存酒、编辑的面板（WineStore）
const formEdit = ref<Wine | null>(null) // 编辑的是哪一瓶；空的就是新增存酒
// 取酒面板：打开那一刻的余量（"取完之后"那一排照它排）、客人报的手机号、取完之后还剩多少（-1 是还没选）、剩几成时拍的照片
const takeFrom = ref(0)
const takeTo = ref(-1)
const takePhone = ref('')
const takePhoto = reactive({ path: '', id: 0 })
const takeUploading = ref(false)
let takePhotoSeq = 0
const voidReason = ref('')
// 要点两下的：取完、作废、撤销上次取酒。第一下变成"确认……"，3 秒不点自己恢复
const armed = ref<'' | 'take' | 'void' | 'undo'>('')
let armTimer: ReturnType<typeof setTimeout> | undefined
const disarm = () => {
  armed.value = ''
  if (armTimer) clearTimeout(armTimer)
  armTimer = undefined
}
const arm = (key: 'take' | 'void' | 'undo') => {
  disarm()
  armed.value = key
  armTimer = setTimeout(() => (armed.value = ''), 3000)
}

/** 只读（存酒关着、以前开过）：名单取回来以后以后端说的为准（刚被关掉、"我是谁"还没重取时也对） */
const readonly = computed(() => (typeof data.value?.readonly === 'boolean' ? data.value.readonly : !!props.readonly))
const placeholder = computed(() => (mode.value === 'history' ? '完整手机号' : me.owner ? '尾号、手机号或称呼' : '尾号或称呼'))

const p2 = (n: number) => String(n).padStart(2, '0')
// 到期日（2026-12-12）写成 12-12。老环境回的是 [2026, 12, 12]，一样认
const md = (d: string | number[]) => {
  const [, m, day] = Array.isArray(d) ? d : String(d).split('-').map(Number)
  return `${p2(m)}-${p2(day)}`
}
const day = (ms: number) => {
  const d = new Date(ms)
  return `${p2(d.getMonth() + 1)}-${p2(d.getDate())}`
}
// 哪天存的：写存的那一次的营业日（到期日就是从它往后数的），不写日历上的日子。
// 过了半夜存的、头一班没交时存的，写日历日子会变成"存入 12-01、到期 01-29"，选的 60 天看着像 59 天
const storedDay = (w: Wine) => (w.storedDate ? md(w.storedDate) : day(w.storedAt))
const expireText = (w: Wine) =>
  w.daysLeft < 0 ? `已过期 ${-w.daysLeft} 天` : w.daysLeft === 0 ? '今天到期' : w.daysLeft <= SOON_DAYS ? `${w.daysLeft} 天后到期` : `${md(w.expireAt)} 到期`
// 详情里"到期"那一行：左边已经写了"到期"，右边不再重复（"01-29"；快到期的"4 天后""今天"；过期的"已过期 3 天"）
const dueText = (w: Wine) =>
  w.daysLeft < 0 ? `已过期 ${-w.daysLeft} 天` : w.daysLeft === 0 ? '今天' : w.daysLeft <= SOON_DAYS ? `${w.daysLeft} 天后` : md(w.expireAt)
const isPhone = (s: string) => /^1\d{10}$/.test(s)
const isStored = (w: Wine) => w.status === Api.WINE_STORED

// ---------- 名单 ----------
// 名单右边的按钮（手机上才有）：能取的"取酒"；过期的店员是灰的"已过期"、店主是"延期"；店员被锁住是灰的"已锁定"
const rowBtn = (w: Wine): { text: string; kind: '' | 'take' | 'extend' } | null => {
  if (!isStored(w)) return null
  if (w.expired) return me.owner ? { text: '延期', kind: 'extend' } : { text: '已过期', kind: '' }
  if (w.canTake) return { text: '取酒', kind: 'take' }
  return { text: '已锁定', kind: '' }
}
const rows = computed(() => {
  const list =
    mode.value === 'history' ? history.value || [] : (data.value?.list || []).filter((w) => mode.value !== 'soon' || w.daysLeft <= SOON_DAYS)
  return list.map((w) => {
    const live = isStored(w)
    return {
      id: w.id,
      remain: w.remain,
      productName: wineName(w.productName, w.specText),
      who: customerText(w.customerName, w.phoneTail),
      // 查历史时取完的那瓶不写余量（"已取完"右边的小标签已经说了）
      left: !live && w.status === Api.WINE_TAKEN ? '' : remainText(w.remain),
      // 在存的写到期；查历史时取完、作废的写哪天存的
      due: live ? expireText(w) : `${storedDay(w)} 存入`,
      urgent: live && w.daysLeft <= SOON_DAYS,
      // 查历史：每瓶后面标在存、已取完、已作废
      tag: mode.value === 'history' ? Api.WINE_STATUS_NAMES[w.status] || '' : '',
      live,
      btn: mode.value === 'history' ? null : rowBtn(w)
    }
  })
})
const emptyText = computed(() => {
  if (mode.value === 'history') return history.value ? '没有找到' : ''
  if (!data.value) return ''
  return keyword.value.trim() || mode.value === 'soon' ? '没有找到' : '还没有存酒'
})

// ---------- 详情 ----------
const logText = (l: WineLog) => {
  const name = Api.WINE_LOG_NAMES[l.type] || ''
  // 延期、作废、编辑写说明（延到哪天、原因、改了什么）；存入、取酒写做完还剩多少；
  // 撤销取酒写撤的是哪一次、撤完剩多少（说明就是"撤销 11-29 20:02 阿杰的取酒"，跟交班单上一句话），老记录没说明的写"撤销取酒 · 剩多少"
  if (l.type === Api.WINE_LOG_EXTEND || l.type === Api.WINE_LOG_VOID || l.type === Api.WINE_LOG_EDIT) return l.note ? `${name} · ${l.note}` : name
  if (l.type === Api.WINE_LOG_UNDO && l.note) return `${l.note} · ${remainText(l.remainAfter)}`
  return `${name} · ${remainText(l.remainAfter)}`
}
const current = computed(() => {
  const w = detail.value
  if (!w) return null
  const live = isStored(w)
  return {
    ...w,
    // 有规格的跟在酒名后面："麦卡伦 12 年 · 整瓶"
    name: wineName(w.productName, w.specText),
    who: customerText(w.customerName, w.phoneTail),
    left: remainText(w.remain),
    due: live ? dueText(w) : md(w.expireAt),
    urgent: live && w.daysLeft <= SOON_DAYS,
    photo: img(w.photoUrl),
    stored: storedDay(w),
    // 从单上存的：来自 A3 · 11-29（日子跟"存入"一样是营业日）
    from: w.tableNo ? `${w.tableNo} · ${storedDay(w)}` : '',
    lines: (w.logs || []).map((l, i) => ({
      key: l.id || i,
      text: logText(l),
      sub: `${day(l.operatedAt)} ${clock(l.operatedAt)} · ${l.operatedByName}`,
      photo: img(l.photoUrl),
      undone: !!l.undone
    }))
  }
})
// 详情底部的主按钮。act 是空的：灰的、点不动
const mainBtn = computed<{ text: string; act: '' | 'take' | 'extend' }>(() => {
  const w = detail.value
  if (!w) return { text: '', act: '' }
  if (!isStored(w)) return { text: Api.WINE_STATUS_NAMES[w.status] || '', act: '' }
  if (w.expired) return me.owner ? { text: '延 30 天', act: 'extend' } : { text: '已过期 · 找店主延期', act: '' }
  if (w.canTake) return { text: '取酒', act: 'take' }
  return { text: '已锁定 · 找店主取', act: '' }
})
// 店主的"更多"：在存的能编辑、延 30 天（过期的延期在主按钮上）、作废；最近一条是没撤销过的取酒，能撤销
const moreItems = computed<MoreKey[]>(() => {
  const w = detail.value
  if (!w || !me.owner) return []
  const list: MoreKey[] = []
  if (isStored(w)) {
    list.push('edit')
    if (!w.expired) list.push('extend')
    list.push('void')
  }
  if (w.canUndo) list.push('undo')
  return list
})
// 报错写在哪：取酒、作废面板开着写在面板里；看得到详情写在详情里；别的写在名单下面
const errAt = computed(() => (sub.value ? 'sub' : (props.wide ? !!current.value : sheet.value) ? 'detail' : 'list'))

// ---------- 取数 ----------
let listSeq = 0
let histSeq = 0
let detailSeq = 0
const loadList = async () => {
  const n = ++listSeq
  const kw = mode.value === 'history' ? '' : keyword.value.trim()
  const list = await Api.getWineList(kw || undefined)
  if (n !== listSeq) return
  data.value = list
  // 名单上说的开关跟"我是谁"对不上（刚被关掉、刚开回来）：同步一下，导航和别的页面跟着变
  if (list.readonly === true && me.modules.includes('wine')) dropModule('wine')
  else if (list.readonly === false && !me.modules.includes('wine')) markStale()
}
const loadHistory = async () => {
  const n = ++histSeq
  const kw = keyword.value.trim()
  if (mode.value !== 'history' || !isPhone(kw)) {
    history.value = null
    return
  }
  const list = await Api.getWineHistory(kw)
  if (n === histSeq) history.value = list
}
// 选中那一瓶的详情（平板上没选中的先选名单第一瓶）。
// 店员按编号取不到取完、作废的（别人在另一台手机上刚取完）："这瓶存酒不存在"，不报错，清掉选中
const loadDetail = async () => {
  if (props.wide && !selectedId.value) selectedId.value = rows.value[0]?.id || 0
  const id = selectedId.value
  const n = ++detailSeq
  if (!id) {
    detail.value = null
    return
  }
  try {
    const w = await Api.getWine(id)
    if (n === detailSeq && selectedId.value === id) detail.value = w
  } catch (e) {
    if (n !== detailSeq || selectedId.value !== id) return
    if ((e as ApiError).code !== Api.WINE_NOT_EXISTS) throw e
    dropSelected()
    // 平板上照旧选名单第一瓶（刚取完的那一瓶名单里已经没有了）
    const next = props.wide ? rows.value.find((r) => r.id !== id) : undefined
    if (!next) return
    selectedId.value = next.id
    const w = await Api.getWine(next.id).catch(() => null)
    if (selectedId.value !== next.id) return
    detail.value = w
    if (!w) selectedId.value = 0
  }
}
const load = async () => {
  await Promise.all([loadList(), loadHistory()])
  await loadDetail()
}
const refresh = () => load().catch((e) => (error.value = (e as ApiError).message))
onMounted(refresh)
defineExpose({ load })

let searching: ReturnType<typeof setTimeout> | undefined
const search = () => {
  if (searching) clearTimeout(searching)
  searching = setTimeout(refresh, 300)
}
const setMode = (m: Mode) => {
  if (mode.value === m) return
  mode.value = m
  clearMsg()
  refresh()
}
onUnmounted(() => {
  disarm()
  if (searching) clearTimeout(searching)
})
// 手机横过来变成平板的样子：滑出的详情收起来，右边一栏照选中的那一瓶（没有就选第一瓶）
watch(
  () => props.wide,
  (w) => {
    if (!w) return
    sheet.value = false
    loadDetail().catch(() => {})
  }
)

// ---------- 选中、关面板 ----------
const closeMore = () => {
  more.value = false
  if (armed.value === 'undo') disarm()
}
const dropSelected = () => {
  selectedId.value = 0
  detail.value = null
  sheet.value = false
  sub.value = ''
  closeMore()
}
// 点一瓶：取回详情再滑出来（平板上右边一栏换成它）。取到了回 true
const select = async (id: number, open = true) => {
  if (busy.value) return false
  clearMsg()
  closeMore()
  selectedId.value = id
  try {
    await loadDetail()
  } catch (e) {
    error.value = (e as ApiError).message
    return false
  }
  if (!detail.value || detail.value.id !== id) return false
  if (open && !props.wide) sheet.value = true
  return true
}
const closeSheet = () => {
  sheet.value = false
  closeMore()
  clearMsg()
}
const closeSub = () => {
  sub.value = ''
  disarm()
  clearMsg()
}
const preview = (url: string) => {
  if (url) uni.previewImage({ urls: [url], current: url })
}

// 做一件事（延期、作废、撤销），做完刷新名单和详情。做成了回 true；之后刷新出错不算没做成
const act = async (fn: () => Promise<unknown>) => {
  if (busy.value) return false
  busy.value = true
  clearMsg()
  let ok = true
  try {
    await fn()
  } catch (e) {
    ok = false
    error.value = (e as ApiError).message
  }
  await load().catch(() => {})
  busy.value = false
  return ok
}

// ---------- 新增存酒、编辑 ----------
const openStore = () => {
  if (readonly.value) return
  clearMsg()
  formEdit.value = null
  formOpen.value = true
}
const openEdit = () => {
  if (!detail.value) return
  clearMsg()
  formEdit.value = detail.value
  formOpen.value = true
}
// 存进去了：选中新存的那一瓶（平板右边一栏就是它）；编辑完：刷新详情。
// 存酒报"操作编号重复了"（灰字"已按改之前填的存入"）以后点"关闭"也走这里（ids 是空的）：只刷新名单
const formDone = async (ids: number[]) => {
  const stored = !formEdit.value
  formOpen.value = false
  if (stored && ids.length) selectedId.value = ids[0]
  await refresh()
}
// 编辑面板没保存就关了：刷新一下（后端报"余量刚变过"时，重新打开看到的是新的余量）
const closeForm = () => {
  const editing = !!formEdit.value
  formOpen.value = false
  if (editing) refresh()
}

// ---------- 取酒 ----------
const takeOptions = computed(() => wineTakeOptions(takeFrom.value))
/** 剩几成、存酒开着时能拍一张 */
const takePhotoOn = computed(() => !readonly.value && takeTo.value > 0)
const takeText = computed(() => (takeTo.value === 0 ? (armed.value === 'take' ? '确认取完' : '取完') : '取酒'))
const takeKey = (id: number) => `${sessionGen()}|${id}`
const clearTakePhoto = () => {
  takePhotoSeq++
  takeUploading.value = false
  takePhoto.path = ''
  takePhoto.id = 0
}
// 打开取酒面板：这一瓶上一次没取成的（报错了、回包丢了）原样恢复，没有就是空的，"取完之后"那一排照现在的余量排。
// 现在的余量比草稿记的"打开那一刻"还多（店主编辑改多了、撤销了一次取酒）：草稿过时了，连同编号扔掉（见开头"取酒防重复"）
const openTakePanel = () => {
  const w = detail.value
  if (!w) return
  let d = takeDrafts.get(takeKey(w.id))
  if (d && w.remain > d.from) {
    takeDrafts.delete(takeKey(w.id))
    d = undefined
  }
  clearTakePhoto()
  takeFrom.value = d ? d.from : w.remain
  takeTo.value = d ? d.to : -1
  takePhone.value = d ? d.phone : ''
  if (d) {
    takePhoto.path = d.photoPath
    takePhoto.id = d.photoId
  }
  disarm()
  clearMsg()
  sub.value = 'take'
}
/** 后端回的错是不是"不知道取成没有"：连不上、回包丢了、后端自己出错 */
const unknownOutcome = (code: number) => code === -1 || (code >= 500 && code < 1000)
/**
 * 刷新以后看这一瓶是不是已经是取完之后的样子：取完的那瓶店员这边没了（按编号取不到）、店主这边是"已取完"；
 * 剩几成的还在存、余量已经不比选的那一档多
 */
const tookAlready = (id: number, to: number) => {
  const w = detail.value
  if (selectedId.value !== id || !w || w.id !== id) return to === 0
  if (!isStored(w)) return to === 0 && w.status === Api.WINE_TAKEN
  return to > 0 && w.remain <= to
}
// 名单上的"取酒"：先取回这一瓶最新的样子（还剩多少、能不能取）
const openTake = async (id: number) => {
  if (busy.value) return
  if (!(await select(id, false))) return
  if (detail.value?.canTake) openTakePanel()
}
const pickTake = (v: number) => {
  takeTo.value = v
  disarm()
  clearMsg()
}
const pickTakePhoto = async () => {
  if (takeUploading.value || busy.value) return
  let path: string | null = null
  try {
    path = await choosePhoto()
  } catch (e) {
    error.value = (e as ApiError).message
    return
  }
  if (!path) return
  const n = ++takePhotoSeq
  takePhoto.path = path
  takePhoto.id = 0
  takeUploading.value = true
  clearMsg()
  try {
    const saved = await Api.uploadWinePhoto(path)
    if (n === takePhotoSeq) takePhoto.id = saved.id
  } catch (e) {
    if (n !== takePhotoSeq) return
    takePhoto.path = ''
    error.value = (e as ApiError).message
    // 存酒刚被关掉：拍照没了，存酒页跟着变成只读（取酒照常）
    if ((e as ApiError).code === Api.MODULE_OFF) dropModule('wine')
  } finally {
    if (n === takePhotoSeq) takeUploading.value = false
  }
}
const submitTake = async () => {
  const w = detail.value
  if (!w || busy.value || takeUploading.value || takeTo.value < 0 || !w.canTake) return
  const phone = takePhone.value.trim()
  if (!isPhone(phone)) {
    error.value = '手机号填 11 位'
    return
  }
  // 取完点两下
  if (takeTo.value === 0 && armed.value !== 'take') return arm('take')
  disarm()
  const to = takeTo.value
  const all = to === 0
  const key = takeKey(w.id)
  // 操作编号：这一瓶上一次没取成、取完之后剩的一样，接着用（回包丢了再点，后端认出取过了）；换了"剩几成"换一个新的。
  // 发出去之前连同选的、填的一起记下
  const old = takeDrafts.get(key)
  const requestId = old && old.to === to ? old.rid : newRid()
  takeDrafts.set(key, { from: takeFrom.value, to, phone, photoPath: takePhoto.path, photoId: takePhoto.id, rid: requestId })
  busy.value = true
  clearMsg()
  try {
    await Api.takeWine(w.id, to, phone, !all && takePhotoOn.value && takePhoto.id ? takePhoto.id : undefined, requestId)
  } catch (e) {
    const x = e as ApiError
    error.value = x.message
    if (x.code === Api.REQUEST_ID_REUSED) takeDrafts.delete(key)
    if (x.code === Api.PHOTO_NOT_EXISTS) {
      clearTakePhoto()
      const d = takeDrafts.get(key)
      if (d) Object.assign(d, { photoPath: '', photoId: 0 })
    }
    // 这一瓶已经取完、作废了（别人刚取走）：面板关掉，店员这边名单里它没了
    if (x.code === Api.WINE_NOT_STORED || x.code === Api.WINE_NOT_EXISTS) sub.value = ''
    // 错了几次、锁住、过期、余量变了：名单、详情跟着刷新（面板上填的、选的不改）
    await load().catch(() => {})
    if (unknownOutcome(x.code) && tookAlready(w.id, to)) {
      // 不知道取成没有，刷新回来这一瓶已经是取完之后的样子：就当上一次取成了。不是出错，灰字说一声
      takeDrafts.delete(key)
      sub.value = ''
      error.value = ''
      notice.value = '刚才已经取过了'
    } else if (x.code === Api.WINE_TAKE_INVALID && detail.value?.id === w.id && isStored(detail.value)) {
      // 别人刚取过、余量变了："取完之后"那一排照新的余量排，选的那一档不在了就清掉
      takeFrom.value = detail.value.remain
      if (!takeOptions.value.some((o) => o.value === to)) takeTo.value = -1
    }
    busy.value = false
    return
  }
  takeDrafts.delete(key)
  sub.value = ''
  // 店员取完：按编号再也取不到这一瓶了，清掉选中、关掉详情，只刷新名单（平板上照旧选名单第一瓶）。店主照样看得到它
  if (all && !me.owner) dropSelected()
  await load().catch(() => {})
  busy.value = false
}

// ---------- 主按钮、"更多"：延期、作废、撤销（店主） ----------
// 延 30 天：带上看着的到期日（名单上那一行、详情里的），刚延过的（回包丢了再点）后端不再延一次
const extend = (w: Wine | null | undefined) => {
  if (w) act(() => Api.extendWine(w.id, 30, w.expireAt))
}
const tapMain = () => {
  if (busy.value) return
  if (mainBtn.value.act === 'take') openTakePanel()
  else if (mainBtn.value.act === 'extend') extend(detail.value)
}
const tapRow = (id: number, kind: '' | 'take' | 'extend') => {
  if (kind === 'take') openTake(id)
  else if (kind === 'extend') extend(data.value?.list.find((w) => w.id === id))
}
const toggleMore = () => {
  if (busy.value) return
  if (more.value) closeMore()
  else more.value = true
}
const openVoid = () => {
  voidReason.value = ''
  disarm()
  clearMsg()
  sub.value = 'void'
}
const submitVoid = async () => {
  const w = detail.value
  if (!w || busy.value || !voidReason.value) return
  if (armed.value !== 'void') return arm('void')
  disarm()
  if (await act(() => Api.voidWine(w.id, voidReason.value))) sub.value = ''
}
const undo = async () => {
  const w = detail.value
  if (!w || busy.value) return
  if (armed.value !== 'undo') return arm('undo')
  disarm()
  closeMore()
  // 带上看着的是哪一条取酒（详情里最新那一条）：看过以后又有人取过，后端不撤（不撤成别人那一次）
  await act(() => Api.undoWineTake(w.id, w.logs?.[0]?.id ?? 0))
}
const tapMore = (k: MoreKey) => {
  if (busy.value) return
  if (k === 'undo') return undo()
  closeMore()
  if (k === 'edit') openEdit()
  else if (k === 'extend') extend(detail.value)
  else openVoid()
}
</script>

<template>
  <view class="wn" :class="{ wide }">
    <view class="wn-list-col">
      <view class="card wn-stats">
        <view class="wn-stat"><view class="wn-stat-lab"><text>在存</text></view><text class="wn-stat-num serif">{{ data ? data.storedCount : 0 }}<text class="wn-unit">瓶</text></text></view>
        <view class="wn-stat"><view class="wn-stat-lab"><view class="dot dot-red"></view><text>即将到期</text></view><text class="wn-stat-num serif">{{ data ? data.soonCount + data.expiredCount : 0 }}<text class="wn-unit">瓶</text></text></view>
        <text v-if="readonly" class="tg tg-mute wn-off">已停用</text>
        <view v-else class="btn btn-silver tap wn-new" @click="openStore">新增存酒</view>
      </view>

      <view class="wn-tools">
        <view class="wn-search">
          <image class="wn-search-icon" src="/static/icons/search.svg" />
          <input v-model="keyword" class="wn-search-input" :placeholder="placeholder" placeholder-style="color: #6a6e80" confirm-type="search" @input="search" @confirm="refresh" />
        </view>
        <view class="wn-filters">
          <view class="chip tap" :class="{ 'is-on': mode === 'all' }" @click="setMode('all')">全部</view>
          <view class="chip tap" :class="{ 'is-on': mode === 'soon' }" @click="setMode('soon')">即将到期</view>
          <view v-if="me.owner" class="chip tap" :class="{ 'is-on': mode === 'history' }" @click="setMode('history')">历史</view>
        </view>
      </view>

      <view v-if="rows.length" class="card wn-list">
        <view v-for="w in rows" :key="w.id" class="wn-row tap" :class="{ 'is-sel': wide && w.id === selectedId }" @click="select(w.id)">
          <view class="wn-bottle"><view class="wn-bottle-fill" :style="`height: ${w.remain}%`"></view></view>
          <view class="wn-info">
            <text class="wn-name serif">{{ w.productName }}</text>
            <text class="wn-who">{{ w.who }}</text>
            <text class="wn-sub">{{ w.left ? w.left + ' · ' : '' }}<text :class="{ 'wn-urgent': w.urgent }">{{ w.due }}</text></text>
          </view>
          <text v-if="w.tag" class="tg" :class="{ 'tg-mute': !w.live }">{{ w.tag }}</text>
          <view v-else-if="!wide && w.btn" class="wn-take" :class="w.btn.kind ? 'tap' : 'is-off'" @click.stop="tapRow(w.id, w.btn.kind)">{{ w.btn.text }}</view>
        </view>
      </view>
      <text v-else-if="emptyText" class="wn-empty">{{ emptyText }}</text>
      <text v-if="error && errAt === 'list'" class="wn-err">{{ error }}</text>
      <text v-else-if="notice && errAt === 'list'" class="wn-err is-note">{{ notice }}</text>
    </view>

    <!-- ============ 详情：平板在右边一整栏，手机从底部滑出 ============ -->
    <view v-if="!wide" class="mask" :class="{ 'is-open': sheet }" style="z-index: 30" @click="closeSheet"></view>
    <view class="card wn-detail" :class="wide ? 'wn-side' : ['sheet', 'is-tall', { 'is-open': sheet }]" :style="wide ? '' : 'z-index: 31'">
      <view v-if="!wide" class="sheet-bar"></view>
      <template v-if="current">
        <scroll-view scroll-y class="wn-d-body">
          <view class="wn-d-head">
            <view class="wn-bottle wn-bottle-lg"><view class="wn-bottle-fill" :style="`height: ${current.remain}%`"></view></view>
            <view class="wn-info">
              <text class="wn-d-name serif">{{ current.name }}</text>
              <text class="wn-who">{{ current.who }}</text>
              <text class="wn-d-left">{{ current.left }}</text>
            </view>
            <image v-if="current.photo" class="wn-d-photo tap" :src="current.photo" mode="aspectFill" @click="preview(current.photo)" />
          </view>
          <view class="wn-kv"><text>存入</text><text>{{ current.stored }}</text></view>
          <view class="wn-kv"><text>到期</text><text :class="{ 'wn-urgent': current.urgent }">{{ current.due }}</text></view>
          <view class="wn-kv"><text>经手</text><text>{{ current.storedByName }}</text></view>
          <view v-if="current.locker" class="wn-kv"><text>酒柜</text><text>{{ current.locker }}</text></view>
          <view v-if="current.from" class="wn-kv"><text>来自</text><text>{{ current.from }}</text></view>
          <view v-if="me.owner && current.customerPhone" class="wn-kv"><text>手机号</text><text>{{ current.customerPhone }}</text></view>
          <text class="lab wn-d-lab">记录</text>
          <view v-for="l in current.lines" :key="l.key" class="wn-log" :class="{ 'is-struck': l.undone }">
            <view class="wn-log-main">
              <text class="wn-log-text struck-amt">{{ l.text }}</text>
              <text v-if="l.undone" class="tg">已撤销</text>
              <text v-if="l.photo" class="wn-log-photo tap" @click="preview(l.photo)">照片</text>
            </view>
            <text class="wn-log-sub">{{ l.sub }}</text>
          </view>
        </scroll-view>
        <text v-if="error && errAt === 'detail'" class="wn-err">{{ error }}</text>
        <text v-else-if="notice && errAt === 'detail'" class="wn-err is-note">{{ notice }}</text>
        <view class="wn-d-actions">
          <!-- 店主的"更多"：编辑、延 30 天、作废、撤销上次取酒 -->
          <view v-if="moreItems.length" class="mo">
            <view class="btn btn-ghost tap wn-d-side" :class="{ 'btn-off': busy }" @click="toggleMore">更多</view>
            <view v-if="more" class="mo-catch" @click="closeMore"></view>
            <view v-if="more" class="mo-menu is-left glass">
              <view v-for="k in moreItems" :key="k" class="mo-item tap" :class="{ 'is-sure': k === 'undo' && armed === 'undo' }" @click="tapMore(k)">
                {{ k === 'undo' && armed === 'undo' ? '确认撤销' : MORE_NAMES[k] }}
              </view>
            </view>
          </view>
          <view class="btn tap wn-d-main" :class="mainBtn.act ? ['btn-silver', { 'btn-off': busy }] : 'btn-ghost btn-off'" @click="tapMain">{{ mainBtn.text }}</view>
        </view>
      </template>
      <text v-else-if="wide" class="wn-empty">点左边的一瓶看详情</text>
    </view>

    <!-- ============ 取酒、作废：盖在详情上面，手机从底部滑出，平板在中间 ============ -->
    <view class="mask" :class="{ 'is-open': !!sub }" style="z-index: 32" @click="closeSub"></view>
    <view class="sheet card" :class="{ 'is-open': sub === 'take', 'is-center': wide }" style="z-index: 33">
      <view v-if="!wide" class="sheet-bar"></view>
      <template v-if="current">
        <text class="fm-title serif">取酒</text>
        <text class="wn-who wn-line">{{ current.name }} · {{ current.who }} · {{ current.left }}</text>
        <input v-model="takePhone" class="fm-input wn-phone" type="number" maxlength="11" placeholder="客人手机号" placeholder-style="color: #6a6e80" />
        <text class="lab fm-lab">取完之后</text>
        <view class="fm-chips">
          <view v-for="o in takeOptions" :key="o.value" class="chip tap" :class="{ 'is-on': takeTo === o.value }" @click="pickTake(o.value)">{{ o.name }}</view>
        </view>
        <!-- 剩几成、存酒开着时可以拍一张，可不拍 -->
        <view v-if="takePhotoOn" class="wn-photo">
          <text class="lab">照片</text>
          <view v-if="!takePhoto.path" class="ph tap" style="margin-left: auto" @click="pickTakePhoto">
            <image class="ph-icon" src="/static/icons/camera.svg" />
            <text class="ph-text">拍照</text>
          </view>
          <view v-else class="ph tap" :class="{ 'is-busy': takeUploading }" style="margin-left: auto" @click="pickTakePhoto">
            <image class="ph-img" :src="takePhoto.path" mode="aspectFill" />
            <text class="ph-tag">{{ takeUploading ? '上传中' : '重拍' }}</text>
          </view>
        </view>
        <text v-if="error && errAt === 'sub'" class="fm-err">{{ error }}</text>
        <view class="btn btn-silver tap fm-go" :class="{ 'btn-off': takeTo < 0 || busy || takeUploading || !current.canTake, 'is-sure': armed === 'take' }" @click="submitTake">{{ takeText }}</view>
      </template>
    </view>
    <view class="sheet card" :class="{ 'is-open': sub === 'void', 'is-center': wide }" style="z-index: 33">
      <view v-if="!wide" class="sheet-bar"></view>
      <template v-if="current">
        <text class="fm-title serif">作废</text>
        <text class="wn-who wn-line">{{ current.name }} · {{ current.who }} · {{ current.left }}</text>
        <text class="lab fm-lab">原因</text>
        <view class="fm-chips">
          <view v-for="r in VOID_REASONS" :key="r" class="chip tap" :class="{ 'is-on': voidReason === r }" @click="voidReason = r">{{ r }}</view>
        </view>
        <text v-if="error && errAt === 'sub'" class="fm-err">{{ error }}</text>
        <view class="btn btn-silver tap fm-go" :class="{ 'btn-off': !voidReason || busy, 'is-sure': armed === 'void' }" @click="submitVoid">{{ armed === 'void' ? '确认作废' : '作废' }}</view>
      </template>
    </view>

    <!-- ============ 新增存酒、编辑 ============ -->
    <WineStore :show="formOpen" :wide="wide" :edit="formEdit" :readonly="readonly" @close="closeForm" @done="formDone" />
  </view>
</template>

<style>
.wn-stats {
  padding: 14px 14px 14px 18px;
  display: flex;
  align-items: center;
}
.wn-stat {
  flex: 1;
}
.wn-stat-lab {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 13px;
  line-height: 18px;
  color: var(--txt2);
}
.wn-stat-num {
  display: block;
  margin-top: 4px;
  font-size: 24px;
  line-height: 30px;
  font-weight: 600;
  color: #fff;
}
.wn-unit {
  margin-left: 4px;
  font-size: 12px;
  font-weight: 400;
  color: var(--mute);
}
.wn-new {
  width: 112px;
  height: 46px;
  flex: none;
  border-radius: 23px;
  font-size: 15px;
}
/* 存酒关着（以前开过）：顶上"新增存酒"的地方换成一个小标签 */
.wn-off {
  margin-right: 8px;
}
/* 搜索框一行，筛选的小胶囊一行（平板上并成一行） */
.wn-tools {
  margin-top: 14px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.wn-search {
  min-width: 0;
  height: 40px;
  padding: 0 14px;
  border-radius: 20px;
  background: rgba(255, 255, 255, 0.06);
  border: 0.5px solid rgba(255, 255, 255, 0.1);
  display: flex;
  align-items: center;
  gap: 8px;
}
.wn-search-icon {
  width: 16px;
  height: 16px;
  flex: none;
}
.wn-search-input {
  flex: 1;
  min-width: 0;
  height: 38px;
  font-size: 14px;
  color: var(--txt);
}
.wn-filters {
  display: flex;
  align-items: center;
  gap: 8px;
}
.wn-filters .chip {
  height: 36px;
  padding: 0 14px;
  border-radius: 18px;
  font-size: 14px;
}
.wn-list {
  margin-top: 12px;
  padding: 4px 16px;
}
.wn-row {
  min-height: 84px;
  display: flex;
  align-items: center;
  gap: 14px;
}
.wn-row.is-sel {
  margin: 0 -10px;
  padding: 0 10px;
  border-radius: 14px;
  background: rgba(255, 255, 255, 0.07);
}
/* 酒瓶余量：一根小柱子，里面的高度就是还剩多少 */
.wn-bottle {
  width: 14px;
  height: 46px;
  flex: none;
  border-radius: 7px;
  border: 1px solid rgba(255, 255, 255, 0.3);
  display: flex;
  align-items: flex-end;
  overflow: hidden;
}
.wn-bottle-fill {
  width: 100%;
  background: linear-gradient(180deg, #f6f7fa 0%, #a2a4ad 100%);
}
.wn-bottle-lg {
  width: 20px;
  height: 64px;
  border-radius: 10px;
}
.wn-info {
  flex: 1;
  min-width: 0;
}
.wn-name {
  display: block;
  font-size: 17px;
  line-height: 24px;
  font-weight: 600;
  color: #fff;
}
.wn-who {
  display: block;
  font-size: 13px;
  line-height: 18px;
  color: var(--txt2);
}
.wn-sub {
  display: block;
  margin-top: 2px;
  font-size: 12px;
  line-height: 18px;
  color: var(--mute);
}
.wn-urgent {
  color: var(--red);
}
.wn-take {
  height: 36px;
  padding: 0 16px;
  border-radius: 18px;
  border: 1px solid rgba(255, 255, 255, 0.26);
  background: rgba(255, 255, 255, 0.05);
  display: flex;
  align-items: center;
  flex: none;
  font-size: 14px;
  color: var(--txt);
}
/* 灰的、点不动：过期（店员）、手机号错 5 次被锁住（店员） */
.wn-take.is-off {
  opacity: 0.4;
}
.wn-empty {
  display: block;
  padding: 56px 0;
  text-align: center;
  font-size: 14px;
  color: var(--mute);
}
.wn-err {
  display: block;
  margin-top: 12px;
  font-size: 13px;
  color: var(--red);
}
/* 同一个位置，但不是出错、只是告诉一声的（"刚才已经取过了"）：灰字 */
.wn-err.is-note {
  color: var(--txt2);
}
/* 详情 */
.wn-detail {
  display: flex;
  flex-direction: column;
}
.wn-d-body {
  flex: 1;
  min-height: 0;
}
.wn-d-head {
  display: flex;
  align-items: center;
  gap: 16px;
  margin-bottom: 14px;
}
.wn-d-name {
  display: block;
  font-size: 24px;
  line-height: 32px;
  font-weight: 600;
  color: #fff;
}
.wn-d-left {
  display: block;
  margin-top: 4px;
  font-size: 15px;
  color: #fff;
}
/* 最近一张照片：点了看大图 */
.wn-d-photo {
  width: 56px;
  height: 56px;
  flex: none;
  border-radius: 12px;
  background: #111;
  border: 0.5px solid rgba(255, 255, 255, 0.14);
}
.wn-kv {
  height: 42px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  border-bottom: 0.5px solid var(--hair);
  font-size: 14px;
  color: var(--txt2);
}
.wn-d-lab {
  display: block;
  margin-top: 16px;
}
.wn-log {
  padding: 8px 0;
}
.wn-log-main {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}
.wn-log-text {
  font-size: 14px;
  line-height: 20px;
  color: var(--txt);
}
.wn-log-photo {
  font-size: 12px;
  line-height: 20px;
  color: var(--txt2);
}
.wn-log-sub {
  display: block;
  margin-top: 2px;
  font-size: 12px;
  color: var(--mute);
}
.wn-d-actions {
  margin-top: 14px;
  display: flex;
  gap: 10px;
  flex: none;
}
.wn-d-side {
  width: 92px;
  flex: none;
  font-size: 15px;
}
.wn-d-main {
  flex: 1;
  min-width: 0;
}
/* 取酒、作废的面板 */
.wn-line {
  margin-top: 4px;
}
.wn-phone {
  margin-top: 18px;
}
.wn-photo {
  margin-top: 18px;
  display: flex;
  align-items: center;
}
/* 平板横屏：左边名单，右边详情 */
.wn.wide {
  display: flex;
  align-items: flex-start;
  gap: 20px;
}
.wn.wide .wn-list-col {
  flex: 1;
  min-width: 0;
}
.wn.wide .wn-tools {
  flex-direction: row;
  align-items: center;
  gap: 8px;
}
.wn.wide .wn-search {
  flex: 1;
}
.wn.wide .wn-side {
  width: 400px;
  flex: none;
  height: calc(100vh - 120px);
  padding: 24px;
}
</style>
