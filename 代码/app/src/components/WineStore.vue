<!--
  新增存酒面板（整改 E）：存酒页的"新增存酒"、结账页账单上的"存酒"、已结清没清台的桌（桌台详情右上角）共用。
  手机上从底部滑出，平板上在屏幕中间。同一个面板也管店主的"编辑"（存酒详情"更多"里进来，传 edit）：跟新增共用选酒、余量、照片格子。
  从上往下：
  - 酒：一行，没选写"选酒"，选了是小图和酒名；点了整块换成选酒的样子（顶上"‹"回去）：
      从存酒页进来、编辑：顶上搜索框，下面是酒单（按分类排，下架的不列），最下面一行"自带酒"（不是本店卖的酒），选了下面多一个填酒名的框；
      从单上进来：只列这张单上的酒，一款酒的一个规格一行（"麦卡伦 12 年 · 单杯"和"整瓶"分开，单点的和团购套餐里的杯规格一样的合在一起），
        每行"可存 2 瓶"，存满的灰着写"已存满"；结清后按杯退满了钱的、退了券的那几份不能存（收尾后补；简报后改：只退一部分钱、
        补偿过的照样能存，同一份分几笔退、加起来退满了才算，后端算），因此存不了的灰着写"已退款"；
        选了哪一行，存的时候带上它的规格（specText），这一瓶的酒名后面也跟着规格。
  - 客人：从单上进来、这张单存过一瓶而且还存着的，默认选中"王先生 · 尾号 6621"（沿用那一瓶的客人，店员手里只有尾号，后端照那一瓶抄），
      旁边"其他客人"；选"其他客人"或没得沿用时，是"客人称呼""手机号"两个框。
      沿用的那一瓶刚被取完、作废了（后端报"只能沿用同一张单上的客人"）：换成两个框，能沿用的客人重新取。
  - 还剩多少：未开封、9 成……1 成，不默认选中，没选点"存入"写"请选还剩多少"。
  - 几瓶：选了未开封才有，最多 20（从单上进来最多到这一款还能存几瓶）。
  - 存多久：30 天、60 天、90 天、半年，默认选中店里设的默认天数（getWineSetting；取不到就不选，后端照店里的默认）。
  - 酒柜格子：可以不填。编辑时清空就是不放格子。
  - 照片：只存一瓶时才有（一次存几瓶没开封的不挂照片），可不拍；选了马上传，传的时候写"上传中"。存酒关着（readonly）时没有。
  - 主按钮"存入"（编辑是"保存"），点了变灰。出错写在按钮上面，面板不关。
  存进去以后发 done（带新存的那几瓶的编号），由外面关面板：存酒页选中新存的那一瓶，结账页、桌台页直接关掉。
  操作编号（只有新增有）：编号只在存成了、或者报"操作编号重复了"时换，改了填的东西也不换。
    没做成的那一次（报错了、回包丢了）连同填的东西一起记下，关了面板、离开页面再回来、从桌台页或结账页打开同一张单的都原样恢复。
    后端只认"同一个人、填的一模一样"（酒和规格、余量、几瓶、客人、酒柜格子、存多久、照片，有一样不一样都不算）：
    - 原样再点（回包丢了、没改填的）：后端认出存过了，原样回那几瓶，跟存成了一样关掉，不会多存。
    - 回包丢了以后改了填的再点：后端报"操作编号重复了"，说明上一次其实已经存进去了（按改之前填的）。这时不换个编号再存一遍，
      灰字写"已按改之前填的存入"（不是出错，不用红字），清掉这份草稿，主按钮变成"关闭"（点了发 done，外面关面板、刷新名单）；
      要改去存酒详情里找店主编辑。
    取回来的数（还能存几瓶、能沿用的客人、默认天数）不改店员选过、填过的东西：默认值只在打开后还没点过"存入"、这一样也没动过时才填
      （在"客人称呼""手机号"里打过字也算动过客人：晚回来的"能沿用的客人"不会把填好的新客人换成沿用上一位）。
  编辑（店主）改余量时带上打开那一刻看到的余量（remainSeen）：这期间有人取过，后端报"余量刚变过，刷新后再改"，
    关了面板（存酒页跟着刷新）重新打开再改。
-->
<script lang="ts">
/** 面板上填的东西。没做成时连同操作编号一起记下，下次打开原样恢复 */
interface StoreForm {
  /** 酒单上的哪款（从单上存的也是酒单上的编号）。0 是没选（自带酒也是 0；编辑时是"没换"） */
  productId: number
  /** 显示的酒名；自带酒是填的酒名 */
  productName: string
  /** 从单上存：选的是单上哪个规格（"单杯""整瓶"），没有规格是空串。编辑时是这一瓶现在的规格（只用来显示） */
  specText: string
  picUrl: string
  /** 自带酒（不在酒单上），酒名自己填 */
  own: boolean
  /** 沿用这张单上存过的那位客人（只记尾号，提交时传那一瓶的编号） */
  copy: boolean
  copyFrom: { wineId: number; customerName: string; phoneTail: string } | null
  customerName: string
  customerPhone: string
  /** 还剩多少：100 未开封，10–90 几成；-1 是还没选 */
  remain: number
  count: number
  /** 存几天：0 是没选（不传，后端用店里的默认天数） */
  days: number
  locker: string
  /** 照片：本机那张（缩略图先用它）、传上去以后的编号和地址 */
  photoPath: string
  photoId: number
  photoUrl: string
}
/** 没做成的那一次 */
interface StoreDraft {
  form: StoreForm
  /** 那一次用的操作编号 */
  rid: string
}
// 放在这里（模块级，不跟着某一个面板）：存酒页、结账页、桌台页各有一个面板，从同一张单存用同一份；离开页面再回来也还在。
// 键是"第几个登录的人 | 从哪存（o + 单号，或者 page）"：换了人登录就用不上上一个人的
const drafts = new Map<string, StoreDraft>()
</script>

<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import * as Api from '@/api/bar'
import type { Category, Product, Wine, WineEditBody, WineOrderItems, WineStoreBody } from '@/api/bar'
import type { ApiError } from '@/utils/request'
import { customerText, img, wineName, WINE_REMAIN_OPTIONS } from '@/utils/format'
import { rid as newRid } from '@/utils/rid'
import { dropModule, sessionGen } from '@/utils/session'
import { choosePhoto } from '@/utils/upload'

const props = defineProps<{
  show: boolean
  wide: boolean
  /** 从单上存：哪张单（结账页、已结清没清台的桌）。从存酒页存、编辑时不传 */
  orderId?: number
  /** 那张单的桌号，标题写"A3 存酒"（单上的酒取回来之前先用它） */
  tableNo?: string
  /** 编辑这一瓶（店主，从存酒详情的"更多"进来）。不传就是新增存酒 */
  edit?: Wine | null
  /** 存酒模块关着（以前开过）：编辑时没有拍照（新增存酒这时候本来就点不开） */
  readonly?: boolean
}>()
const emit = defineEmits<{ (e: 'close'): void; (e: 'done', ids: number[]): void }>()

const DAYS = [
  { value: 30, name: '30 天' },
  { value: 60, name: '60 天' },
  { value: 90, name: '90 天' },
  { value: 180, name: '半年' }
]
/** 一次最多存几瓶（跟后端一样） */
const COUNT_MAX = 20
/** 下架的酒（Product.status）：选酒时不列 */
const OFF_SHELF = 2

const blank = (): StoreForm => ({
  productId: 0,
  productName: '',
  specText: '',
  picUrl: '',
  own: false,
  copy: false,
  copyFrom: null,
  customerName: '',
  customerPhone: '',
  remain: -1,
  count: 1,
  days: 0,
  locker: '',
  photoPath: '',
  photoId: 0,
  photoUrl: ''
})
const clone = (f: StoreForm): StoreForm => ({ ...f, copyFrom: f.copyFrom ? { ...f.copyFrom } : null })

const form = reactive<StoreForm>(blank())
const editing = ref<Wine | null>(null) // 编辑：打开那一刻的那一瓶（之后详情刷新了也按它比"改了什么"）
const picking = ref(false) // 选酒的样子
const pickKw = ref('')
const items = ref<WineOrderItems | null>(null) // 从单上存：这张单上能存的酒
const categories = ref<Category[]>([])
const products = ref<Product[]>([])
const busy = ref(false)
const uploading = ref(false)
const error = ref('')
// 不是出错、只是告诉一声的（"已按改之前填的存入"）：灰字
const notice = ref('')
// 后端报"操作编号重复了"：上一次其实已经存进去了。主按钮变成"关闭"，不再让这一份存第二遍
const storedBefore = ref(false)
// 打开以后还没点过"存入"（也不是恢复的上一次）：默认天数、能沿用的客人取回来以后，店员没动过的那一样才照它们填上
let fresh = true
let daysTouched = false
let customerTouched = false
let openSeq = 0 // 打开了第几次：上一次打开时发出去的请求晚回来的不要
let photoSeq = 0 // 传了第几张：重拍以后，上一张晚回来的不要

const fromOrder = computed(() => !props.edit && !!props.orderId)
const draftKey = () => `${sessionGen()}|${props.orderId ? 'o' + props.orderId : 'page'}`
const title = computed(() => {
  if (props.edit) return '编辑'
  if (!props.orderId) return '新增存酒'
  return `${items.value?.tableNo || props.tableNo || ''} 存酒`.trim()
})

// ---------- 打开 ----------
watch(
  () => props.show,
  (on) => {
    if (on) open()
  }
)
const open = () => {
  const n = ++openSeq
  photoSeq++
  uploading.value = false
  picking.value = false
  pickKw.value = ''
  error.value = ''
  notice.value = ''
  storedBefore.value = false
  daysTouched = false
  customerTouched = false
  if (props.edit) {
    const w = props.edit
    editing.value = w
    fresh = false
    // 余量是老数据里的几分之几（75 这种）时一个都不选，不点就是不改
    Object.assign(form, blank(), {
      productName: w.productName,
      specText: w.specText || '',
      picUrl: w.picUrl || '',
      customerName: w.customerName,
      customerPhone: w.customerPhone || '',
      remain: WINE_REMAIN_OPTIONS.some((o) => o.value === w.remain) ? w.remain : -1,
      locker: w.locker || '',
      photoUrl: w.photoUrl || ''
    })
    loadMenu(n)
    return
  }
  editing.value = null
  const d = drafts.get(draftKey())
  Object.assign(form, blank(), d ? clone(d.form) : {})
  fresh = !d
  items.value = null
  if (props.orderId) loadItems(n)
  else loadMenu(n)
  loadSetting(n)
}
const close = () => emit('close')

// 报错：写在按钮上面。存酒刚被关掉（"还没开通"）：从开通名单里拿掉，存酒页跟着变成只读
const fail = (e: unknown) => {
  const x = e as ApiError
  error.value = x.message
  if (x.code === Api.MODULE_OFF) dropModule('wine')
}

// 这张单上能存的酒、能沿用的客人。客人只在还没点过"存入"、店员也没动过客人那一栏（点过胶囊、在两个框里打过字）时照它默认选中。
// renewCustomer：沿用的那一瓶刚被取完、作废了，后端不让沿用：照取回来的换掉能沿用的那一位（不替店员选中它，两个框照样露着）
const loadItems = async (n: number, renewCustomer = false) => {
  if (!props.orderId) return
  try {
    const it = await Api.getWineOrderItems(props.orderId)
    if (n !== openSeq) return
    items.value = it
    if (renewCustomer) {
      form.copyFrom = it.customer ? { ...it.customer } : null
      form.copy = false
    } else if (fresh && !customerTouched) {
      form.copyFrom = it.customer ? { ...it.customer } : null
      form.copy = !!it.customer
    }
  } catch (e) {
    if (n === openSeq) fail(e)
  }
}
// 酒单（从存酒页存、编辑时选酒用）。取不到照样能选"自带酒"
const loadMenu = async (n: number) => {
  try {
    const [cs, ps] = await Promise.all([Api.getCategories(), Api.getProducts()])
    if (n !== openSeq) return
    categories.value = cs
    products.value = ps.filter((p) => p.status !== OFF_SHELF)
  } catch (e) {
    if (n === openSeq) fail(e)
  }
}
// 店里设的默认天数：没点过"存入"、店员也没点过"存多久"时默认选中它
const loadSetting = async (n: number) => {
  try {
    const s = await Api.getWineSetting()
    if (n !== openSeq) return
    if (fresh && !daysTouched && DAYS.some((d) => d.value === s.defaultDays)) form.days = s.defaultDays
  } catch (e) {
    if (n === openSeq) fail(e)
  }
}

// ---------- 选酒 ----------
/**
 * 单上的酒（一款酒的一个规格一行）：还能存几瓶；key 是酒款 + 规格，name 是带规格的酒名（"麦卡伦 12 年 · 单杯"）。
 * refundedOut：还能存 0 瓶是因为结清后退款拿掉了（按杯退满了钱的、退了券的；不扣它就还能存），灰着写"已退款"，不写"已存满"
 */
const orderProducts = computed(() =>
  (items.value?.products || []).map((p) => {
    const room = Math.max(0, p.quantity - p.stored)
    const refunded = p.refunded || 0
    return {
      ...p,
      spec: p.specText || '',
      key: `${p.productId}|${p.specText || ''}`,
      name: wineName(p.productName, p.specText),
      src: img(p.picUrl),
      room,
      refundedOut: room <= 0 && refunded > 0 && p.quantity + refunded > p.stored
    }
  })
)
/** 单上那一行是不是选中的这一样（酒款、规格都一样） */
const isPicked = (p: { productId: number; spec: string }) => p.productId === form.productId && p.spec === (form.specText || '')
/** 酒单按分类排，搜索框里有字时只列名字（含英文名）对得上的 */
const groups = computed(() => {
  const kw = pickKw.value.trim().toLowerCase()
  const hit = (p: Product) => !kw || p.name.toLowerCase().includes(kw) || (p.enName || '').toLowerCase().includes(kw)
  return categories.value
    .map((c) => ({
      id: c.id,
      name: c.name,
      list: products.value.filter((p) => p.categoryId === c.id && hit(p)).map((p) => ({ id: p.id, name: p.name, picUrl: p.picUrl || '', src: img(p.picUrl) }))
    }))
    .filter((g) => g.list.length)
})
const openPick = () => {
  if (busy.value) return
  pickKw.value = ''
  picking.value = true
}
// 选了一款酒。spec 是单上那一行的规格（从单上选的才有；从酒单选的没有规格）
const choose = (id: number, name: string, picUrl: string, spec = '') => {
  form.productId = id
  form.productName = name
  form.specText = spec
  form.picUrl = picUrl
  form.own = false
  picking.value = false
  error.value = ''
}
const pickOrderProduct = (p: { productId: number; productName: string; spec: string; picUrl?: string | null; room: number }) => {
  if (p.room <= 0) return
  choose(p.productId, p.productName, p.picUrl || '', p.spec)
  // 换了一样酒：几瓶不超过这一样还能存的（只在店员自己换酒时收，取回来的数变了不自动改）
  form.count = Math.max(1, Math.min(form.count, COUNT_MAX, p.room))
}
// 自带酒：下面多一个填酒名的框。编辑时还没换过酒的，先填上现在的酒名
const pickOwn = () => {
  if (!form.own) {
    const keep = !!props.edit && !form.productId
    form.own = true
    form.productId = 0
    form.specText = ''
    form.picUrl = ''
    if (!keep) form.productName = ''
  }
  picking.value = false
  error.value = ''
}
/** 酒那一行：没选是空（写"选酒"）；自带酒写"自带酒"；有规格的跟在酒名后面 */
const wine = computed(() => {
  if (form.own) return { name: '自带酒', src: '', mark: '自' }
  if (!form.productName) return null
  return { name: wineName(form.productName, form.specText), src: img(form.picUrl), mark: form.productName.slice(0, 1) }
})

// ---------- 客人、余量、几瓶、存多久 ----------
const pickCopy = (on: boolean) => {
  customerTouched = true
  form.copy = on
  error.value = ''
}
// 在"客人称呼""手机号"里打了字：也算动过客人，晚回来的"能沿用的客人"不再把它换成沿用
const touchCustomer = () => {
  customerTouched = true
}
const pickRemain = (v: number) => {
  form.remain = v
  if (v !== 100) form.count = 1
  error.value = ''
}
/** 几瓶最多多少：从单上存的是这一样（酒款 + 规格）还能存几瓶（至少 1，存满了也不自动改店员选的数，存的时候后端会说） */
const countMax = computed(() => {
  if (!fromOrder.value || !form.productId) return COUNT_MAX
  const p = orderProducts.value.find(isPicked)
  return p ? Math.max(1, Math.min(COUNT_MAX, p.room)) : COUNT_MAX
})
const stepCount = (d: number) => {
  if (d > 0 && form.count >= countMax.value) return
  form.count = Math.max(1, form.count + d)
}
const pickDays = (v: number) => {
  daysTouched = true
  form.days = v
}

// ---------- 照片 ----------
/** 能拍照：存酒开着，只存一瓶（编辑一直是一瓶） */
const photoOn = computed(() => !props.readonly && (!!props.edit || form.remain !== 100 || form.count === 1))
const thumb = computed(() => form.photoPath || img(form.photoUrl))
const pickPhoto = async () => {
  if (uploading.value || busy.value) return
  let path: string | null = null
  try {
    path = await choosePhoto()
  } catch (e) {
    error.value = (e as ApiError).message
    return
  }
  if (!path) return
  const n = ++photoSeq
  const before = { photoPath: form.photoPath, photoId: form.photoId, photoUrl: form.photoUrl }
  Object.assign(form, { photoPath: path, photoId: 0, photoUrl: '' })
  uploading.value = true
  error.value = ''
  try {
    const saved = await Api.uploadWinePhoto(path)
    if (n !== photoSeq) return
    form.photoId = saved.id
    form.photoUrl = saved.url
  } catch (e) {
    if (n !== photoSeq) return
    // 没传上：回到拍之前的样子（编辑时还是原来那张）
    Object.assign(form, before)
    fail(e)
  } finally {
    if (n === photoSeq) uploading.value = false
  }
}
// 后端说照片挂不上（没传上、已经挂过）：清掉这一张，编辑时回到原来那张
const dropPhoto = () => {
  photoSeq++
  uploading.value = false
  Object.assign(form, { photoPath: '', photoId: 0, photoUrl: editing.value?.photoUrl || '' })
}

// ---------- 存入 ----------
const check = () => {
  if (form.own ? !form.productName.trim() : !form.productId && !props.edit) return form.own ? '请填酒名' : '请选酒'
  if (props.edit || !(form.copy && form.copyFrom)) {
    if (!form.customerName.trim()) return '请填客人的称呼'
    const phone = form.customerPhone.trim()
    // 编辑时手机号没改就不查（店主拿到的就是原来的号码）
    if ((!props.edit || phone !== (editing.value?.customerPhone || '')) && !/^1\d{10}$/.test(phone)) return '手机号填 11 位'
  }
  if (!props.edit && form.remain < 0) return '请选还剩多少'
  return ''
}
const storeBody = (requestId: string): WineStoreBody => {
  const count = form.remain === 100 ? form.count : 1
  const b: WineStoreBody = { remain: form.remain, count, locker: form.locker.trim(), days: form.days || undefined, requestId }
  if (props.orderId) b.orderId = props.orderId
  if (form.own) b.productName = form.productName.trim()
  else b.productId = form.productId
  // 从单上存：单上哪个规格（"单杯""整瓶"分开数）
  if (props.orderId && !form.own && form.specText) b.specText = form.specText
  if (form.copy && form.copyFrom) b.copyCustomerFrom = form.copyFrom.wineId
  else {
    b.customerName = form.customerName.trim()
    b.customerPhone = form.customerPhone.trim()
  }
  if (count === 1 && form.photoId && photoOn.value) b.photoId = form.photoId
  return b
}
const submitStore = async () => {
  const key = draftKey()
  // 编号：上一次没做成的接着用，没有才生成；发出去之前先记下（回包丢了也知道用的是哪个）
  const requestId = drafts.get(key)?.rid || newRid()
  drafts.set(key, { form: clone(form), rid: requestId })
  fresh = false
  busy.value = true
  error.value = ''
  notice.value = ''
  try {
    const ids = await Api.storeWine(storeBody(requestId))
    drafts.delete(key)
    emit('done', ids)
  } catch (e) {
    const code = (e as ApiError).code
    fail(e)
    const d = drafts.get(key)
    if (code === Api.REQUEST_ID_REUSED) {
      // 这个编号上一次其实存进去了（回包丢了以后又改了填的）：不换编号再存一遍（那样就多存了一份），
      // 清掉这份草稿，主按钮变成"关闭"，关了外面刷新名单。存进去的是改之前填的那一版，灰字说一声（不是出错）
      drafts.delete(key)
      storedBefore.value = true
      error.value = ''
      notice.value = '已按改之前填的存入'
    } else if (code === Api.PHOTO_NOT_EXISTS) {
      dropPhoto()
      if (d) d.form = clone(form)
    } else if (code === Api.WINE_ORDER_EXCEEDED) {
      // 别人刚从这张单存过：重取"可存几瓶"（店员选的几瓶不自动改）
      loadItems(openSeq)
    } else if (code === Api.WINE_CUSTOMER_INVALID) {
      // 沿用的那一瓶刚被取完、作废了（只能沿用还存着的）：这一次什么都没存。换成两个框填客人，能沿用的客人重新取
      form.copy = false
      form.copyFrom = null
      customerTouched = true
      if (d) d.form = clone(form)
      loadItems(openSeq, true)
    }
  } finally {
    busy.value = false
  }
}

// ---------- 编辑（店主） ----------
// 只传改了的那几样；一样都没改就直接关掉
const submitEdit = async () => {
  const w = editing.value
  if (!w) return
  const b: WineEditBody = { id: w.id }
  let changed = false
  const name = form.customerName.trim()
  if (name !== w.customerName) {
    b.customerName = name
    changed = true
  }
  const phone = form.customerPhone.trim()
  if (phone !== (w.customerPhone || '')) {
    b.customerPhone = phone
    changed = true
  }
  if (form.productId) {
    b.productId = form.productId
    changed = true
  } else if (form.own && form.productName.trim() !== w.productName) {
    b.productName = form.productName.trim()
    changed = true
  }
  const locker = form.locker.trim()
  if (locker !== (w.locker || '')) {
    b.locker = locker
    changed = true
  }
  if (form.remain >= 0 && form.remain !== w.remain) {
    b.remain = form.remain
    // 打开那一刻看到的余量：这期间有人取过，后端不让改（不把别人刚取的那一下盖掉）
    b.remainSeen = w.remain
    changed = true
  }
  if (form.photoId && photoOn.value) {
    b.photoId = form.photoId
    changed = true
  }
  if (!changed) return close()
  busy.value = true
  error.value = ''
  try {
    await Api.editWine(b)
    emit('done', [w.id])
  } catch (e) {
    fail(e)
    if ((e as ApiError).code === Api.PHOTO_NOT_EXISTS) dropPhoto()
  } finally {
    busy.value = false
  }
}

const submit = () => {
  if (busy.value || uploading.value) return
  // 已按改之前填的存入（上一次其实存进去了）：主按钮是"关闭"，外面关面板、刷新名单
  if (storedBefore.value) return emit('done', [])
  const err = check()
  if (err) {
    error.value = err
    return
  }
  if (props.edit) submitEdit()
  else submitStore()
}
</script>

<template>
  <view class="wst">
    <view class="mask" :class="{ 'is-open': show }" style="z-index: 40" @click="close"></view>
    <view class="sheet card" :class="{ 'is-open': show, 'is-center': wide }" style="z-index: 41">
      <view v-if="!wide" class="sheet-bar"></view>

      <!-- ============ 选酒 ============ -->
      <template v-if="picking">
        <view class="wst-pick-head">
          <view class="wst-back tap" @click="picking = false"><image class="wst-back-icon" src="/static/icons/back.svg" /></view>
          <text v-if="fromOrder" class="wst-pick-title serif">选酒</text>
          <view v-else class="wst-search">
            <image class="wst-search-icon" src="/static/icons/search.svg" />
            <input v-model="pickKw" class="wst-search-input" placeholder="搜索" placeholder-style="color: #6a6e80" confirm-type="search" />
          </view>
        </view>
        <scroll-view scroll-y class="wst-scroll">
          <!-- 从单上存：只列这张单上的酒 -->
          <template v-if="fromOrder">
            <view
              v-for="p in orderProducts"
              :key="p.key"
              class="wst-opt"
              :class="{ tap: p.room > 0, 'is-full': p.room <= 0, 'is-on': isPicked(p) }"
              @click="pickOrderProduct(p)"
            >
              <image v-if="p.src" class="wst-pic" :src="p.src" mode="aspectFill" />
              <view v-else class="wst-pic wst-pic-blank serif">{{ p.productName.slice(0, 1) }}</view>
              <text class="wst-opt-name serif">{{ p.name }}</text>
              <text class="wst-opt-note">{{ p.room > 0 ? `可存 ${p.room} 瓶` : p.refundedOut ? '已退款' : '已存满' }}</text>
            </view>
            <text v-if="items && !orderProducts.length" class="wst-empty">没有能存的酒</text>
          </template>
          <!-- 从存酒页存、编辑：酒单按分类排，最下面一行自带酒 -->
          <template v-else>
            <view v-for="g in groups" :key="g.id">
              <text class="lab wst-group">{{ g.name }}</text>
              <view v-for="p in g.list" :key="p.id" class="wst-opt tap" :class="{ 'is-on': p.id === form.productId }" @click="choose(p.id, p.name, p.picUrl)">
                <image v-if="p.src" class="wst-pic" :src="p.src" mode="aspectFill" />
                <view v-else class="wst-pic wst-pic-blank serif">{{ p.name.slice(0, 1) }}</view>
                <text class="wst-opt-name serif">{{ p.name }}</text>
              </view>
            </view>
            <view class="wst-opt wst-own tap" :class="{ 'is-on': form.own }" @click="pickOwn">
              <view class="wst-pic wst-pic-blank serif">自</view>
              <text class="wst-opt-name serif">自带酒</text>
            </view>
          </template>
        </scroll-view>
      </template>

      <!-- ============ 填表 ============ -->
      <template v-else>
        <text class="fm-title serif">{{ title }}</text>
        <scroll-view scroll-y class="wst-scroll">
          <!-- 酒 -->
          <view class="wst-wine tap" @click="openPick">
            <template v-if="wine">
              <image v-if="wine.src" class="wst-pic wst-pic-sm" :src="wine.src" mode="aspectFill" />
              <view v-else class="wst-pic wst-pic-sm wst-pic-blank serif">{{ wine.mark }}</view>
              <text class="wst-wine-name serif">{{ wine.name }}</text>
            </template>
            <text v-else class="wst-wine-ph">选酒</text>
            <image class="wst-chev" src="/static/icons/chevron.svg" />
          </view>
          <input v-if="form.own" v-model="form.productName" class="fm-input" placeholder="酒名" placeholder-style="color: #6a6e80" maxlength="64" />

          <!-- 客人：从单上存、这张单存过一瓶的，默认沿用那一位 -->
          <template v-if="!edit && form.copyFrom">
            <text class="lab fm-lab">客人</text>
            <view class="fm-chips">
              <view class="chip tap" :class="{ 'is-on': form.copy }" @click="pickCopy(true)">{{ customerText(form.copyFrom.customerName, form.copyFrom.phoneTail) }}</view>
              <view class="chip tap" :class="{ 'is-on': !form.copy }" @click="pickCopy(false)">其他客人</view>
            </view>
          </template>
          <view v-if="edit || !form.copy || !form.copyFrom" class="wst-two">
            <view class="wst-field">
              <text class="lab">客人称呼</text>
              <input v-model="form.customerName" class="fm-input" placeholder="王先生" placeholder-style="color: #6a6e80" maxlength="20" @input="touchCustomer" />
            </view>
            <view class="wst-field">
              <text class="lab">手机号</text>
              <input v-model="form.customerPhone" class="fm-input" type="number" placeholder="11 位" placeholder-style="color: #6a6e80" maxlength="11" @input="touchCustomer" />
            </view>
          </view>

          <text class="lab fm-lab">还剩多少</text>
          <view class="fm-chips">
            <view v-for="o in WINE_REMAIN_OPTIONS" :key="o.value" class="chip tap" :class="{ 'is-on': form.remain === o.value }" @click="pickRemain(o.value)">{{ o.name }}</view>
          </view>

          <view v-if="!edit && form.remain === 100" class="wst-row">
            <text class="lab">几瓶</text>
            <view class="stepper" style="margin-left: auto">
              <view class="st-btn tap" :class="{ 'btn-off': form.count <= 1 }" @click="stepCount(-1)"><image class="st-icon" src="/static/icons/minus.svg" /></view>
              <text class="st-num serif">{{ form.count }}</text>
              <view class="st-btn st-plus tap" :class="{ 'btn-off': form.count >= countMax }" @click="stepCount(1)"><image class="st-icon" src="/static/icons/plus-dark.svg" /></view>
            </view>
          </view>

          <template v-if="!edit">
            <text class="lab fm-lab">存多久</text>
            <view class="fm-chips">
              <view v-for="d in DAYS" :key="d.value" class="chip tap" :class="{ 'is-on': form.days === d.value }" @click="pickDays(d.value)">{{ d.name }}</view>
            </view>
          </template>

          <text class="lab fm-lab">酒柜格子</text>
          <input v-model="form.locker" class="fm-input" placeholder="可以不填，比如 A-3" placeholder-style="color: #6a6e80" maxlength="20" />

          <!-- 照片：只存一瓶时才有，可不拍 -->
          <view v-if="photoOn" class="wst-row wst-photo">
            <text class="lab">照片</text>
            <view v-if="!thumb" class="ph tap" style="margin-left: auto" @click="pickPhoto">
              <image class="ph-icon" src="/static/icons/camera.svg" />
              <text class="ph-text">拍照</text>
            </view>
            <view v-else class="ph tap" :class="{ 'is-busy': uploading }" style="margin-left: auto" @click="pickPhoto">
              <image class="ph-img" :src="thumb" mode="aspectFill" />
              <text class="ph-tag">{{ uploading ? '上传中' : '重拍' }}</text>
            </view>
          </view>
        </scroll-view>
        <text v-if="error" class="fm-err">{{ error }}</text>
        <text v-else-if="notice" class="fm-note">{{ notice }}</text>
        <view class="btn btn-silver tap fm-go" :class="{ 'btn-off': busy || uploading }" @click="submit">{{ storedBefore ? '关闭' : edit ? '保存' : '存入' }}</view>
      </template>
    </view>
  </view>
</template>

<style>
.wst-scroll {
  flex: 1;
  min-height: 0;
  max-height: 58vh;
  margin-top: 6px;
}
.sheet.is-center .wst-scroll {
  max-height: 60vh;
}
/* 酒那一行：跟输入框一个样子，右边一个小箭头 */
.wst-wine {
  margin-top: 10px;
  height: 52px;
  padding: 0 12px 0 10px;
  border-radius: 14px;
  background: rgba(255, 255, 255, 0.05);
  border: 0.5px solid rgba(255, 255, 255, 0.14);
  display: flex;
  align-items: center;
  gap: 10px;
}
.wst-wine-name {
  flex: 1;
  min-width: 0;
  font-size: 16px;
  font-weight: 600;
  color: #fff;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.wst-wine-ph {
  flex: 1;
  padding-left: 4px;
  font-size: 16px;
  color: var(--mute);
}
.wst-chev {
  width: 14px;
  height: 14px;
  flex: none;
}
.wst-pic {
  width: 40px;
  height: 40px;
  flex: none;
  border-radius: 9px;
  background: #111;
}
.wst-pic-sm {
  width: 32px;
  height: 32px;
  border-radius: 8px;
}
.wst-pic-blank {
  background: rgba(255, 255, 255, 0.06);
  border: 0.5px solid var(--hair);
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 14px;
  color: var(--txt2);
}
.wst-two {
  display: flex;
  gap: 12px;
}
.wst-field {
  margin-top: 18px;
  flex: 1;
  min-width: 0;
}
.wst-row {
  margin-top: 18px;
  display: flex;
  align-items: center;
}
/* 选酒 */
.wst-pick-head {
  display: flex;
  align-items: center;
  gap: 12px;
}
.wst-back {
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
.wst-back-icon {
  width: 20px;
  height: 20px;
}
.wst-pick-title {
  font-size: 22px;
  line-height: 28px;
  font-weight: 600;
  color: #fff;
}
.wst-search {
  flex: 1;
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
.wst-search-icon {
  width: 16px;
  height: 16px;
  flex: none;
}
.wst-search-input {
  flex: 1;
  min-width: 0;
  height: 38px;
  font-size: 15px;
  color: var(--txt);
}
.wst-group {
  display: block;
  margin-top: 14px;
}
.wst-opt {
  min-height: 58px;
  display: flex;
  align-items: center;
  gap: 12px;
  border-bottom: 0.5px solid var(--hair);
}
.wst-opt-name {
  flex: 1;
  min-width: 0;
  font-size: 16px;
  font-weight: 600;
  color: var(--txt);
}
.wst-opt.is-on .wst-opt-name {
  color: #fff;
}
/* 选中的那一款：名字前面一道银色的竖线 */
.wst-opt.is-on {
  box-shadow: inset 2px 0 0 #f3f4f8;
  padding-left: 10px;
}
.wst-opt-note {
  flex: none;
  font-size: 13px;
  color: var(--txt2);
}
/* 这张单上存满了的：灰着，点不动 */
.wst-opt.is-full {
  opacity: 0.4;
}
.wst-own {
  border-bottom: 0;
}
.wst-empty {
  display: block;
  padding: 36px 0;
  text-align: center;
  font-size: 14px;
  color: var(--mute);
}
</style>
