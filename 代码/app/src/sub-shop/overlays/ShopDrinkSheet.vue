<script setup lang="ts">
// 1.0.5 Batch 1 商品极速建档 / 编辑弹层：
// 「10 秒极速建品（首屏 6 项）+ 2 个折叠抽屉（进阶售卖 / 业绩低消限卡）」
// 严守 90/8/2 黑曜石极简，暗场单手友好，不把新手老板吓跑。
defineOptions({ options: { virtualHost: true } })
import { computed, ref, watch } from 'vue'
import { state as coreState, ui, showToast, closeOverlay } from '../../v62/core'
import { openShopScreen } from '../../v62/logic/shop63'
import { live, loadShopStaff, shopSaveDrink, shopUploadDrinkPhoto, shopCreateCategory, shopIsOwner, shopPerfOn, shopCanEditCost } from '../shopLive'
import { getShopSuppliers, type ShopSupplierOption } from '@/api/bar'
import { choosePhotos } from '@/utils/upload'
import { img } from '@/utils/format'

interface SkuRow {
  uid: string
  id?: number
  name: string
  price: string
  memberPrice: string
  barcode: string
  isWholeBottle: boolean
  isDefault: boolean
  sellable: boolean
  unitRatio: string
  status?: number
}

interface PhotoItem {
  key: string
  url?: string
  photoId?: number
  preview: string
}

interface ComboItemDraft {
  uid: string
  productId: number
  skuId?: number
  productName: string
  skuName: string
  memberPayPolicy: number
  qty: number
  isDefault?: boolean
}

interface ComboGroupDraft {
  uid: string
  name: string
  groupType: 1 | 2 | 3
  pickQty: number
  items: ComboItemDraft[]
}

const props = defineProps<{ drinkId: number; productType?: number }>()
const state = coreState as any
const m = computed<any>(() => (props.drinkId ? ((state.shop && state.shop.products) || []).find((x: any) => x.id === props.drinkId) : null))
const isCombo = computed<boolean>(() => (m.value ? Number(m.value.productType || 0) === 1 : Number(props.productType || 0) === 1))
const cats = computed<any[]>(() => (state.shop && state.shop.cats) || [])
const singleProducts = computed<any[]>(() =>
  ((state.shop && state.shop.products) || []).filter((x: any) => Number(x.productType || 0) === 0 && x.id !== props.drinkId),
)

const STATIONS = [
  { id: 1, label: '吧台' },
  { id: 2, label: '厨房/小吃' },
  { id: 3, label: '前厅/水吧' },
]
const STORAGE_OPTS = [
  { id: 0, label: '不可存' },
  { id: 1, label: '仅整支' },
  { id: 2, label: '全部可存' },
]
// Boss 拍板 4A：P0 UI 只露全卡/仅本金/禁止使用，隐藏极低频「仅赠金」
const MEMBER_PAY_OPTS = [
  { id: 0, label: '所有卡可用' },
  { id: 1, label: '仅扣本金' },
  { id: 3, label: '禁会员卡' },
]
const QUICK_SKU_NAMES = ['份', '支', '打', '件']
const DEFAULT_UNIT_RATIO: Record<string, string> = { 份: '1', 支: '1', 半打: '6', 打: '12', 件: '24' }

function initSkus(): SkuRow[] {
  const existing = m.value && Array.isArray(m.value.skus) && m.value.skus.length ? m.value.skus : null
  if (existing) {
    return existing.map((sk: any, idx: number) => ({
      uid: 'sk-' + (sk.id || idx) + '-' + idx,
      id: sk.id,
      name: sk.name || '份',
      price: sk.price != null ? String(sk.price) : '',
      memberPrice: sk.memberPrice != null ? String(sk.memberPrice) : '',
      barcode: sk.barcode || '',
      isWholeBottle: !!sk.isWholeBottle,
      isDefault: !!sk.isDefault,
      sellable: sk.sellable !== false,
      unitRatio: sk.isDefault ? '1' : String(Math.max(1, Number(sk.unitRatio) || 1)),
      status: sk.status === 2 ? 2 : 0,
    }))
  }
  return [{
    uid: 'sk-def',
    name: (m.value && m.value.unitName) || '支',
    price: m.value ? String(m.value.price) : '',
    memberPrice: '',
    barcode: '',
    isWholeBottle: m.value ? !!(m.value.storagePolicy === 1) : true,
    isDefault: true,
    sellable: true,
    unitRatio: '1',
  }]
}

function initPhotos(): PhotoItem[] {
  const urls: string[] = m.value && Array.isArray(m.value.picUrls) && m.value.picUrls.length
    ? m.value.picUrls
    : (m.value && m.value.picUrl ? [m.value.picUrl] : [])
  return urls.map((u, idx) => ({ key: 'old-' + idx + '-' + u, url: u, preview: img(u) }))
}

const name = ref<string>(m.value ? m.value.name : '')
const catId = ref<number>(m.value ? m.value.catId : cats.value.length ? cats.value[0].id : 0)
const skus = ref<SkuRow[]>(initSkus())
const minQty = ref<string>(m.value && m.value.minQty != null && Number(m.value.minQty) > 1 ? String(m.value.minQty) : '')
const photos = ref<PhotoItem[]>(initPhotos())
const uploadingPhoto = ref(false)
const stationId = ref<number>(m.value ? (m.value.stationId || 1) : 1)
// 1.0.10 今日-4：新增单品默认「全部可存（2）」，存放期默认 30 天（不改动已存老商品）
const storagePolicy = ref<number>(m.value ? Number(m.value.storagePolicy || 0) : (isCombo.value ? 0 : 2))
const storageDays = ref<string>(
  m.value
    ? (m.value.storageDays != null ? String(m.value.storageDays) : '')
    : (isCombo.value ? '' : '30'),
)
// 1.0.14 #3：新增套餐默认单位「套」（编辑保留原有单位）
const comboUnit = ref<string>(
  m.value
    ? String((m.value.skus && m.value.skus[0] && m.value.skus[0].name) || m.value.unitName || '套')
    : '套',
)

// 1.0.5 Batch 4B & 1.0.14 #5：商品套餐明细（1 固定商品组 / 2 换品组 / 3 单选组 N选K种）
function initComboGroups(): ComboGroupDraft[] {
  const raw = m.value && Array.isArray(m.value.comboGroups) ? m.value.comboGroups : []
  return raw.map((g: any, gi: number) => {
    const gt: 1 | 2 | 3 = Number(g.groupType) === 3 ? 3 : (Number(g.groupType) === 2 ? 2 : 1)
    return {
      uid: 'cg-' + (g.id || gi) + '-' + gi,
      name: String(g.name || (gt === 3 ? `单选组${gi + 1}` : gt === 2 ? `任选组${gi + 1}` : '固定商品')),
      groupType: gt,
      pickQty: gt === 1 ? 0 : Math.max(1, Number(g.pickQty) || 1),
      items: Array.isArray(g.items)
        ? g.items.map((it: any, ii: number) => ({
            uid: 'ci-' + (it.id || ii) + '-' + gi + '-' + ii,
            productId: Number(it.productId),
            skuId: it.skuId ? Number(it.skuId) : undefined,
            productName: String(it.productName || `商品#${it.productId}`),
            skuName: String(it.skuName || '份'),
            memberPayPolicy: Number(it.memberPayPolicy || 0),
            qty: gt === 2 ? Math.max(0, Number(it.qty) || 0) : Math.max(1, Number(it.qty) || 1),
            isDefault: gt === 3 ? !!it.isDefault : false,
          }))
        : [],
    }
  })
}
const comboGroups = ref<ComboGroupDraft[]>(initComboGroups())
// 1.1.3 #5 & v1.3.0 #12：新增单品/套餐均默认勾选「快速添加」（保存后清空名称与金额继续录入，不关闭弹层）
const quickAdd = ref<boolean>(true)
const comboQuickResetHint = ref<boolean>(false)
function clearComboGroupsQuick() {
  comboGroups.value = []
  comboQuickResetHint.value = false
  pickerGroupIdx.value = null
}
const pickerGroupIdx = ref<number | null>(null)
const pickerSearch = ref<string>('')
const pickerCatId = ref<number>(0)
const pickerCats = computed<any[]>(() => {
  const used = new Set<number>(singleProducts.value.map((p: any) => Number(p.catId || 0)))
  return cats.value.filter((c: any) => used.has(Number(c.id)))
})
const filteredSingles = computed<any[]>(() => {
  const kw = pickerSearch.value.trim().toLowerCase()
  return singleProducts.value.filter((p: any) => {
    if (pickerCatId.value > 0 && Number(p.catId || 0) !== pickerCatId.value) return false
    if (!kw) return true
    return String(p.name || '').toLowerCase().includes(kw) || String(p.cat || '').toLowerCase().includes(kw)
  })
})
const currentPickerGroup = computed<ComboGroupDraft | null>(() =>
  pickerGroupIdx.value != null && comboGroups.value[pickerGroupIdx.value] ? comboGroups.value[pickerGroupIdx.value] : null,
)

function addFixedItemAction() {
  let idx = comboGroups.value.findIndex((g) => g.groupType === 1)
  if (idx < 0) {
    comboGroups.value.unshift({
      uid: 'cg-fixed-' + Date.now(),
      name: '固定商品',
      groupType: 1,
      pickQty: 0,
      items: [],
    })
    idx = 0
  }
  pickerSearch.value = ''
  pickerCatId.value = 0
  pickerGroupIdx.value = idx
}

// 1.0.9 #1 & 1.0.14 #5：新建换品组 / 单选组弹窗先输入组名称
const swapNameOpen = ref<boolean>(false)
const swapNameDraft = ref<string>('')
const newGroupType = ref<2 | 3>(2)
// 1.0.9 #2：分类可筛选下拉框 + 随手新增分类
const catDropOpen = ref<boolean>(false)
const catFilterKw = ref<string>('')
const newCatOpen = ref<boolean>(false)
const newCatName = ref<string>('')
const filteredCats = computed<any[]>(() => {
  const kw = catFilterKw.value.trim().toLowerCase()
  if (!kw) return cats.value
  return cats.value.filter((c: any) => String(c.name || '').toLowerCase().includes(kw))
})
const selectedCatName = computed<string>(() => {
  const hit = cats.value.find((c: any) => Number(c.id) === Number(catId.value))
  return hit ? hit.name : '请选择分类'
})
async function confirmQuickCreateCat() {
  const createdId = await shopCreateCategory(newCatName.value)
  if (createdId != null) {
    catId.value = createdId
    newCatName.value = ''
    newCatOpen.value = false
    catDropOpen.value = false
  }
}

const SWAP_DEFAULT_NAMES = ['饮料', '小吃', '啤酒']
const PICK_DEFAULT_NAMES = ['洋酒单选', '精酿单选', '小吃单选']

function addSwapGroupAction() {
  newGroupType.value = 2
  const existingNames = new Set(comboGroups.value.filter((g) => g.groupType === 2).map((g) => g.name.trim()))
  const swapCnt = comboGroups.value.filter((g) => g.groupType === 2).length + 1
  const preset = SWAP_DEFAULT_NAMES.find((n) => !existingNames.has(n))
  swapNameDraft.value = preset || `换品组 ${swapCnt}`
  swapNameOpen.value = true
}

function addPickGroupAction() {
  newGroupType.value = 3
  const existingNames = new Set(comboGroups.value.filter((g) => g.groupType === 3).map((g) => g.name.trim()))
  const pickCnt = comboGroups.value.filter((g) => g.groupType === 3).length + 1
  const preset = PICK_DEFAULT_NAMES.find((n) => !existingNames.has(n))
  swapNameDraft.value = preset || `单选组 ${pickCnt}`
  swapNameOpen.value = true
}

function confirmNewSwapGroup() {
  const nm = swapNameDraft.value.trim()
  const gt = newGroupType.value
  if (!nm) return showToast(gt === 3 ? '请输入单选组名称' : '请输入换品组名称', true)
  const cnt = comboGroups.value.filter((g) => g.groupType === gt).length + 1
  comboGroups.value.push({
    uid: (gt === 3 ? 'cg-pick-' : 'cg-swap-') + Date.now() + '-' + cnt,
    name: nm,
    groupType: gt,
    pickQty: 1,
    items: [],
  })
  swapNameOpen.value = false
  pickerSearch.value = ''
  pickerCatId.value = 0
  pickerGroupIdx.value = comboGroups.value.length - 1
}

function syncPickDefaults(g: ComboGroupDraft) {
  if (g.groupType !== 3) return
  if (!g.items.length) {
    g.pickQty = 1
    return
  }
  g.pickQty = Math.max(1, Math.min(g.items.length, Math.floor(Number(g.pickQty) || 1)))
  const defs = g.items.filter((it) => !!it.isDefault)
  if (defs.length > g.pickQty) {
    let keep = g.pickQty
    g.items.forEach((it) => {
      if (it.isDefault) {
        if (keep > 0) keep--
        else it.isDefault = false
      }
    })
  } else if (defs.length < g.pickQty) {
    let need = g.pickQty - defs.length
    for (const it of g.items) {
      if (need <= 0) break
      if (!it.isDefault) {
        it.isDefault = true
        need--
      }
    }
  }
}

function stepPickKinds(g: ComboGroupDraft, d: number) {
  if (g.groupType !== 3) return
  const maxK = Math.max(1, g.items.length)
  const next = Math.max(1, Math.min(maxK, (Number(g.pickQty) || 1) + d))
  if (next === g.pickQty) return
  g.pickQty = next
  syncPickDefaults(g)
}

function togglePickItemDefault(g: ComboGroupDraft, itemIdx: number) {
  if (g.groupType !== 3) return
  const it = g.items[itemIdx]
  if (!it) return
  const k = Math.max(1, Math.min(g.items.length, Number(g.pickQty) || 1))
  if (k === 1) {
    g.items.forEach((x, idx) => { x.isDefault = idx === itemIdx })
    return
  }
  if (it.isDefault) {
    it.isDefault = false
  } else {
    const curCnt = g.items.filter((x) => !!x.isDefault).length
    if (curCnt >= k) {
      showToast(`已勾满 ${k} 种默认商品，请先取消一项再选`, true)
      return
    }
    it.isDefault = true
  }
}

function pickDefaultCount(g: ComboGroupDraft): number {
  return g.items.filter((x) => !!x.isDefault).length
}

function toggleSwapPickerItem(p: any, sku?: any) {
  const gIdx = pickerGroupIdx.value
  if (gIdx == null || !comboGroups.value[gIdx]) return
  const g = comboGroups.value[gIdx]
  const targetSku = sku || (Array.isArray(p.skus) && (p.skus.find((s: any) => s.isDefault) || p.skus[0])) || null
  const skuId = targetSku && targetSku.id ? Number(targetSku.id) : undefined
  const skuName = targetSku && targetSku.name ? String(targetSku.name) : String(p.unitName || '份')
  const existIdx = g.items.findIndex((it) => it.productId === Number(p.id) && Number(it.skuId || 0) === Number(skuId || 0))
  if (existIdx >= 0) {
    g.items.splice(existIdx, 1)
    if (g.groupType === 3) {
      syncPickDefaults(g)
    } else if (g.items.length > 0 && g.items.every((it) => it.qty <= 0)) {
      g.items[0].qty = 1
      g.pickQty = 1
    }
    return
  }
  const isFirst = g.items.length === 0
  if (g.groupType === 3) {
    const curDefs = g.items.filter((it) => !!it.isDefault).length
    g.items.push({
      uid: 'ci-new-' + Date.now() + '-' + g.items.length,
      productId: Number(p.id),
      skuId,
      productName: String(p.name || ''),
      skuName,
      memberPayPolicy: Number(p.memberPayPolicy || 0),
      qty: 1,
      isDefault: curDefs < Math.max(1, Number(g.pickQty) || 1),
    })
    return
  }
  g.items.push({
    uid: 'ci-new-' + Date.now() + '-' + g.items.length,
    productId: Number(p.id),
    skuId,
    productName: String(p.name || ''),
    skuName,
    memberPayPolicy: Number(p.memberPayPolicy || 0),
    qty: isFirst ? 1 : 0,
    isDefault: false,
  })
  if (isFirst) {
    g.pickQty = 1
  }
}

function closeComboPicker() {
  const g = currentPickerGroup.value
  if (g && g.groupType === 2 && g.items.length > 0) {
    // 1.0.10 今日-3a + Helium P1-1：仅当全为 0 时兜底首个为 1 份，绝不静默改写已有默认配比与 pickQty
    const sum = g.items.reduce((s, it) => s + (Number(it.qty) || 0), 0)
    if (sum <= 0) {
      g.items[0].qty = 1
      g.pickQty = 1
    }
  } else if (g && g.groupType === 3 && g.items.length > 0) {
    syncPickDefaults(g)
  }
  pickerGroupIdx.value = null
}

function pickerItemQty(p: any, sku?: any): number {
  const gIdx = pickerGroupIdx.value
  if (gIdx == null || !comboGroups.value[gIdx]) return 0
  const g = comboGroups.value[gIdx]
  const targetSku = sku || (Array.isArray(p.skus) && (p.skus.find((s: any) => s.isDefault) || p.skus[0])) || null
  const skuId = targetSku && targetSku.id ? Number(targetSku.id) : 0
  const hit = g.items.find((it) => it.productId === Number(p.id) && Number(it.skuId || 0) === skuId)
  return hit ? Number(hit.qty || 0) : 0
}

function pickerItemInGroup(p: any, sku?: any): boolean {
  const gIdx = pickerGroupIdx.value
  if (gIdx == null || !comboGroups.value[gIdx]) return false
  const g = comboGroups.value[gIdx]
  const targetSku = sku || (Array.isArray(p.skus) && (p.skus.find((s: any) => s.isDefault) || p.skus[0])) || null
  const skuId = targetSku && targetSku.id ? Number(targetSku.id) : 0
  return g.items.some((it) => it.productId === Number(p.id) && Number(it.skuId || 0) === skuId)
}

// 1.1.3 #6：套餐固定/换品/单选组按当前分类一键全选 / 取消全选
const pickerCatLabel = computed<string>(() => {
  if (!pickerCatId.value) return '全部分类'
  const c = pickerCats.value.find((x: any) => Number(x.id) === pickerCatId.value)
  return c ? String(c.name) : '当前分类'
})

function pickerCatEntries(): { p: any; sk: any }[] {
  const out: { p: any; sk: any }[] = []
  filteredSingles.value.forEach((p: any) => {
    if (Array.isArray(p.skus) && p.skus.length > 1) {
      p.skus.forEach((sk: any) => out.push({ p, sk }))
    } else {
      out.push({ p, sk: null })
    }
  })
  return out
}

const pickerAllCatSelected = computed<boolean>(() => {
  const list = pickerCatEntries()
  return list.length > 0 && list.every(({ p, sk }) => pickerItemInGroup(p, sk))
})

function togglePickAllInPickerCat() {
  const gIdx = pickerGroupIdx.value
  if (gIdx == null || !comboGroups.value[gIdx]) return
  const g = comboGroups.value[gIdx]
  const entries = pickerCatEntries()
  if (!entries.length) return
  if (pickerAllCatSelected.value) {
    const dropKeys = new Set(entries.map(({ p, sk }) => {
      const targetSku = sk || (Array.isArray(p.skus) && (p.skus.find((s: any) => s.isDefault) || p.skus[0])) || null
      const skuId = targetSku && targetSku.id ? Number(targetSku.id) : 0
      return `${Number(p.id)}:${skuId}`
    }))
    g.items = g.items.filter((it) => !dropKeys.has(`${it.productId}:${Number(it.skuId || 0)}`))
    if (g.groupType === 3) {
      if (g.items.length === 0) g.pickQty = 1
      else if (g.pickQty > g.items.length) g.pickQty = g.items.length
    }
    return
  }
  entries.forEach(({ p, sk }) => {
    const targetSku = sk || (Array.isArray(p.skus) && (p.skus.find((s: any) => s.isDefault) || p.skus[0])) || null
    const skuId = targetSku && targetSku.id ? Number(targetSku.id) : undefined
    const skuName = targetSku && targetSku.name ? String(targetSku.name) : String(p.unitName || '支')
    if (g.items.some((it) => it.productId === Number(p.id) && Number(it.skuId || 0) === Number(skuId || 0))) return
    const initQty = g.groupType === 2 ? (g.items.length === 0 ? Math.max(1, g.pickQty || 1) : 0) : 1
    g.items.push({
      uid: `ci-${Date.now()}-${Math.random().toString(36).slice(2, 6)}`,
      productId: Number(p.id),
      productName: String(p.name || ''),
      skuId,
      skuName,
      memberPayPolicy: Number(p.memberPayPolicy || 0),
      qty: initQty,
      isDefault: false,
    })
  })
  if (g.groupType === 3) {
    const k = Math.max(1, Math.min(g.items.length, Math.floor(Number(g.pickQty) || 1)))
    g.pickQty = k
    const curDef = g.items.filter((x) => x.isDefault).length
    if (curDef < k) {
      let need = k - curDef
      for (const it of g.items) {
        if (!it.isDefault && need > 0) {
          it.isDefault = true
          need--
        }
      }
    }
  }
}

function stepPickerItem(p: any, sku: any, d: number) {
  const gIdx = pickerGroupIdx.value
  if (gIdx == null || !comboGroups.value[gIdx]) return
  const g = comboGroups.value[gIdx]
  const targetSku = sku || (Array.isArray(p.skus) && (p.skus.find((s: any) => s.isDefault) || p.skus[0])) || null
  const skuId = targetSku && targetSku.id ? Number(targetSku.id) : undefined
  const skuName = targetSku && targetSku.name ? String(targetSku.name) : String(p.unitName || '份')
  const existIdx = g.items.findIndex((it) => it.productId === Number(p.id) && Number(it.skuId || 0) === Number(skuId || 0))
  if (d > 0) {
    if (existIdx >= 0) {
      g.items[existIdx].qty = Math.min(99, g.items[existIdx].qty + 1)
    } else {
      g.items.push({
        uid: 'ci-new-' + Date.now() + '-' + g.items.length,
        productId: Number(p.id),
        skuId,
        productName: String(p.name || ''),
        skuName,
        memberPayPolicy: Number(p.memberPayPolicy || 0),
        qty: 1,
      })
    }
  } else if (d < 0 && existIdx >= 0) {
    const next = g.items[existIdx].qty - 1
    if (next <= 0) {
      g.items.splice(existIdx, 1)
    } else {
      g.items[existIdx].qty = next
    }
  }
}

function openPickerForGroup(idx: number) {
  pickerSearch.value = ''
  pickerCatId.value = 0
  pickerGroupIdx.value = idx
}

function removeComboGroup(idx: number) {
  comboGroups.value.splice(idx, 1)
  if (pickerGroupIdx.value === idx) pickerGroupIdx.value = null
  if (!comboGroups.value.length) comboQuickResetHint.value = false
}

function stepSwapPickQty(g: ComboGroupDraft, d: number) {
  const next = Math.max(1, Math.min(99, g.pickQty + d))
  if (next === g.pickQty) return
  g.pickQty = next
  // 若该组仅 1 个商品配置了默认数量，自动跟随新的必选份数，免手工反复改数
  const posItems = g.items.filter((it) => it.qty > 0)
  if (posItems.length === 1) {
    posItems[0].qty = next
  }
}

function stepComboItemQty(g: ComboGroupDraft, itemIdx: number, d: number) {
  const it = g.items[itemIdx]
  if (!it) return
  const minVal = g.groupType === 2 ? 0 : 1
  it.qty = Math.max(minVal, Math.min(99, it.qty + d))
  if (g.groupType === 2) {
    const sum = g.items.reduce((s, x) => s + Math.max(0, Number(x.qty) || 0), 0)
    g.pickQty = Math.max(1, sum)
  }
}

// 1.0.11 #10：换品组直接点击数量框修改数量，任选份数自动跟随合计
function setComboItemQty(g: ComboGroupDraft, itemIdx: number, raw: string) {
  const it = g.items[itemIdx]
  if (!it) return
  const cleaned = String(raw || '').replace(/\D/g, '')
  const minVal = g.groupType === 2 ? 0 : 1
  const n = cleaned === '' ? minVal : Math.max(minVal, Math.min(99, parseInt(cleaned, 10) || 0))
  it.qty = n
  if (g.groupType === 2) {
    const sum = g.items.reduce((s, x) => s + Math.max(0, Number(x.qty) || 0), 0)
    g.pickQty = Math.max(1, sum)
  }
}

// 1.0.11 #11：顶部切换「基础设置 / 业绩与低消」模块
const activeSection = ref<'base' | 'perf'>('base')
const isBaseSec = computed(() => activeSection.value === 'base')

function removeComboItem(g: ComboGroupDraft, itemIdx: number) {
  g.items.splice(itemIdx, 1)
  if (g.groupType === 2 && g.items.length > 0 && g.items.every((x) => x.qty === 0)) {
    g.items[0].qty = g.pickQty
  } else if (g.groupType === 3) {
    syncPickDefaults(g)
  }
}

function pickSingleForCombo(p: any, sku?: any) {
  const gIdx = pickerGroupIdx.value
  if (gIdx == null || !comboGroups.value[gIdx]) return
  const g = comboGroups.value[gIdx]
  const targetSku = sku || (Array.isArray(p.skus) && (p.skus.find((s: any) => s.isDefault) || p.skus[0])) || null
  const skuId = targetSku && targetSku.id ? Number(targetSku.id) : undefined
  const skuName = targetSku && targetSku.name ? String(targetSku.name) : String(p.unitName || '份')
  const dup = g.items.find((it) => it.productId === Number(p.id) && Number(it.skuId || 0) === Number(skuId || 0))
  if (dup) {
    if (g.groupType === 1) {
      dup.qty = Math.min(99, dup.qty + 1)
      showToast(`已将「${p.name}」数量 +1`)
    } else {
      showToast(`「${p.name}」已在该换品组中`, true)
    }
    return
  }
  const initQty = g.groupType === 2 ? (g.items.length === 0 ? g.pickQty : 0) : 1
  g.items.push({
    uid: 'ci-new-' + Date.now() + '-' + g.items.length,
    productId: Number(p.id),
    skuId,
    productName: String(p.name || ''),
    skuName,
    memberPayPolicy: Number(p.memberPayPolicy || 0),
    qty: initQty,
  })
  showToast(`已加入「${p.name}${skuName && skuName !== '份' ? '·' + skuName : ''}」`)
}

function swapDefaultSum(g: ComboGroupDraft): number {
  return g.items.reduce((s, it) => s + (Number(it.qty) || 0), 0)
}

function policyMask(p: number): number {
  if (p === 1) return 1
  if (p === 2) return 2
  if (p === 3) return 0
  return 3
}
function policyLabel(p: number): string {
  if (p === 1) return '仅扣本金'
  if (p === 2) return '仅扣赠金'
  if (p === 3) return '禁会员卡'
  return '所有卡可用'
}
const liveComboWarnings = computed<string[]>(() => {
  if (!isCombo.value) return []
  const cMask = policyMask(memberPayPolicy.value)
  const cLabel = policyLabel(memberPayPolicy.value)
  const seen = new Set<number>()
  const out: string[] = []
  comboGroups.value.forEach((g) => {
    g.items.forEach((it) => {
      if (seen.has(it.productId)) return
      const liveP = singleProducts.value.find((x: any) => Number(x.id) === it.productId)
      const iPol = liveP != null ? Number(liveP.memberPayPolicy || 0) : Number(it.memberPayPolicy || 0)
      const iMask = policyMask(iPol)
      if ((cMask & ~iMask) !== 0) {
        seen.add(it.productId)
        out.push(`组件「${it.productName}」为【${policyLabel(iPol)}】，严于套餐【${cLabel}】`)
      }
    })
  })
  return out
})

// 折叠抽屉 1：进阶售卖、简介与排序
const drawerSaleOpen = ref(false)
const allowSale = ref<boolean>(m.value ? m.value.allowSale !== false : true)
const allowQrOrder = ref<boolean>(m.value ? m.value.allowQrOrder !== false : true)
const intro = ref<string>(m.value ? (m.value.intro || '') : '')
const sort = ref<string>(m.value ? String(m.value.sort || 0) : '0')
const statusVal = ref<number>(m.value && m.value.off ? 2 : 0)
const statusTouched = ref(false)
// 1.0.5 Batch 3：商品关联的做法组
const allRecipeGroups = computed<any[]>(() => (state.shop && Array.isArray(state.shop.recipes) ? state.shop.recipes : []))
const recipeGroupIds = ref<number[]>(
  m.value && Array.isArray(m.value.recipeGroupIds) ? m.value.recipeGroupIds.map((x: any) => Number(x)) : [],
)
function toggleRecipeGroup(gid: number) {
  const idx = recipeGroupIds.value.indexOf(gid)
  if (idx >= 0) recipeGroupIds.value.splice(idx, 1)
  else recipeGroupIds.value.push(gid)
}

// 折叠抽屉 2：业绩、低消与会员卡限制
const drawerFinOpen = ref(false)
const countOrderPerf = ref<boolean>(m.value ? m.value.countOrderPerf !== false : true)
const countMktPerf = ref<boolean>(m.value ? m.value.countMktPerf !== false : true)
const countMinSpend = ref<boolean>(m.value ? m.value.countMinSpend !== false : true)
// 1.1.0 Batch 3：库存开关、预警阈值与单瓶回收提成（元）
const NON_STOCK_CAT_RE = /(小吃|小食|果盘|拼盘|零食|炸物|烧烤|主食|甜品|套餐|团购|其他|其它|杂项|服务|香烟)/
function defaultManageStockForCat(cid: number): boolean {
  if (isCombo.value) return false
  const hit = cats.value.find((c: any) => Number(c.id) === Number(cid))
  return !(hit && NON_STOCK_CAT_RE.test(String(hit.name || '').trim()))
}
const manageStockTouched = ref<boolean>(false)
const manageStock = ref<boolean>(m.value ? m.value.manageStock !== false : defaultManageStockForCat(catId.value))
watch(catId, (cid) => {
  if (!m.value && !manageStockTouched.value && !isCombo.value) {
    manageStock.value = defaultManageStockForCat(cid)
  }
})
function toggleManageStock() {
  manageStock.value = !manageStock.value
  manageStockTouched.value = true
}
const stockWarnQty = ref<string>(m.value && m.value.stockWarnQty != null ? String(m.value.stockWarnQty) : '')
const recycleCommYuan = ref<string>(m.value && m.value.recycleCommFen > 0 ? String(Math.round(Number(m.value.recycleCommFen)) / 100) : '')
// 1.1.2 #11：管理库存开启后展开默认供应商与进价（进价仅具成本权可见可改）
const canEditCost = computed(() => shopCanEditCost())
const supplierId = ref<number>(m.value && m.value.supplierId ? Number(m.value.supplierId) : 0)
const supplierDropOpen = ref<boolean>(false)
const suppliers = ref<ShopSupplierOption[]>([])
const costPriceYuan = ref<string>(
  m.value && m.value.costPrice != null && Number(m.value.costPrice) > 0
    ? String(Math.round(Number(m.value.costPrice)) / 100)
    : '',
)
const costPriceTouched = ref<boolean>(false)
const selectedSupplierName = computed<string>(() => {
  if (!supplierId.value) return '不选供应商'
  const hit = suppliers.value.find((s) => Number(s.id) === Number(supplierId.value))
  if (hit) return hit.name
  if (m.value && Number(m.value.supplierId) === Number(supplierId.value) && m.value.supplierName) {
    return String(m.value.supplierName)
  }
  return '不选供应商'
})
if (live.on && !isCombo.value) {
  getShopSuppliers().then((res) => {
    if (Array.isArray(res)) {
      suppliers.value = res
      if (supplierId.value > 0 && !res.some((s) => Number(s.id) === Number(supplierId.value))) {
        supplierId.value = 0
      }
    }
  }).catch(() => {})
}
// 1.1.2 #9：业绩与低消内促销品属性（促销品开关、勾选促销员、促销提成额与比例）
const isPromoItem = ref<boolean>(!!(m.value && m.value.isPromoItem))
const promoStaffIds = ref<number[]>(
  m.value && Array.isArray(m.value.promoStaffIds) ? m.value.promoStaffIds.map((x: any) => Number(x)).filter((n: number) => n > 0) : [],
)
const promoCommMode = ref<number>(m.value && m.value.promoCommMode != null ? Number(m.value.promoCommMode) : 0)
const promoCommAmtYuan = ref<string>(
  m.value && m.value.promoCommAmount > 0 ? String(Math.round(Number(m.value.promoCommAmount)) / 100) : '',
)
const promoCommRatePct = ref<string>(
  m.value && m.value.promoCommRateBp > 0 ? String(Math.round(Number(m.value.promoCommRateBp)) / 100) : '',
)
const shopStaffs = computed<any[]>(() => {
  const raw: any[] = (state.shop && state.shop.staffs) || []
  const chosenSet = new Set(promoStaffIds.value.map((x) => Number(x)))
  return raw.filter((u: any) => u.active !== false || chosenSet.has(Number(u.id)))
})
if (live.on && !(state.shop && state.shop.staffReady)) {
  loadShopStaff().catch(() => {})
}
function togglePromoStaff(uid: number) {
  const n = Number(uid)
  if (promoStaffIds.value.includes(n)) promoStaffIds.value = promoStaffIds.value.filter((x) => x !== n)
  else promoStaffIds.value = [...promoStaffIds.value, n]
}
const memberPayPolicy = ref<number>(m.value ? Number(m.value.memberPayPolicy || 0) : 0)
// 1.0.5 Batch 4A（5A）：商品级服务员提成（写入版本化 BarCommissionRuleDO；仅店主且开通提成模块可见）
const canEditComm = computed(() => shopIsOwner() && shopPerfOn())
const COMM_MODES = [
  { id: 0, label: '跟随全店' },
  { id: 1, label: '固定(元)' },
  { id: 2, label: '比例(%)' },
]
const QUICK_RATE_BPS = [0, 500, 1000, 1500]
const commMode = ref<number>(m.value && m.value.commissionMode != null ? Number(m.value.commissionMode) : 0)
const commAmtYuan = ref<string>(
  m.value && m.value.commissionMode === 1 && m.value.commissionAmount != null
    ? String(Math.round(Number(m.value.commissionAmount)) / 100)
    : '',
)
const commRateBp = ref<number>(
  m.value && m.value.commissionMode === 2 && m.value.commissionRateBp != null
    ? Number(m.value.commissionRateBp)
    : 500,
)
const commRatePctText = ref<string>(String(commRateBp.value / 100))
function pickQuickRateBp(bp: number) {
  commRateBp.value = bp
  commRatePctText.value = String(bp / 100)
}
function onCommRateInput(e: any) {
  const txt = val(e)
  commRatePctText.value = txt
  const n = Number(txt)
  if (Number.isFinite(n) && n >= 0 && n <= 50) {
    commRateBp.value = Math.round(n * 100)
  }
}

const saleSummary = computed(() => {
  const parts: string[] = []
  parts.push(allowSale.value ? '允许销售' : '已禁售')
  parts.push(allowQrOrder.value ? '允许扫码' : '禁扫码')
  if (intro.value.trim()) parts.push('有简介')
  if (Number(sort.value) > 0) parts.push(`排序 ${sort.value}`)
  return parts.join(' · ')
})

const finSummary = computed(() => {
  const mpLabel = memberPayPolicy.value === 1 ? '仅本金' : memberPayPolicy.value === 2 ? '仅赠金' : memberPayPolicy.value === 3 ? '禁会员卡' : '全卡可用'
  const flags: string[] = []
  if (countMinSpend.value) flags.push('计低消')
  if (countOrderPerf.value && countMktPerf.value) flags.push('双业绩')
  else if (countOrderPerf.value) flags.push('仅点单业绩')
  else if (countMktPerf.value) flags.push('仅营销业绩')
  else flags.push('不计业绩')
  return `${mpLabel} · ${flags.join('/')}`
})

const val = (e: any) => String((e && e.detail && e.detail.value) || '')

const defaultSkuName = computed<string>(() => {
  const def = skus.value.find((s) => s.isDefault) || skus.value[0]
  return (def && def.name && def.name.trim()) || '默认单位'
})

function pickQuickSkuName(sk: SkuRow, qn: string) {
  sk.name = qn
  if (qn === '支' || qn === '瓶' || qn === '打' || qn === '半打' || qn === '件' || qn === '箱') sk.isWholeBottle = true
  else if (qn === '份' || qn === '杯') sk.isWholeBottle = false
  if (!sk.isDefault) {
    sk.unitRatio = DEFAULT_UNIT_RATIO[qn] || '1'
  }
}

function addSku(presetName?: string) {
  if (skus.value.length >= 20) {
    showToast('最多添加 20 个规格', true)
    return
  }
  const used = new Set(skus.value.map((x) => x.name))
  const pick = presetName || QUICK_SKU_NAMES.find((n) => !used.has(n)) || `规格${skus.value.length + 1}`
  skus.value.push({
    uid: 'sk-new-' + Date.now() + '-' + skus.value.length,
    name: pick,
    price: '',
    memberPrice: '',
    barcode: '',
    isWholeBottle: pick === '支' || pick === '瓶' || pick === '打' || pick === '半打' || pick === '件' || pick === '箱',
    isDefault: false,
    sellable: true,
    unitRatio: DEFAULT_UNIT_RATIO[pick] || '1',
  })
}

function setDefaultSku(idx: number) {
  skus.value.forEach((s, i) => {
    s.isDefault = i === idx
    if (i === idx) {
      s.unitRatio = '1'
    } else {
      s.sellable = true
    }
  })
}

function removeSku(idx: number) {
  if (skus.value.length <= 1) {
    showToast('至少保留 1 个规格', true)
    return
  }
  const wasDef = skus.value[idx].isDefault
  skus.value.splice(idx, 1)
  if (wasDef && skus.value.length) {
    skus.value[0].isDefault = true
    skus.value[0].unitRatio = '1'
  }
}

let uploadTasks = 0
async function onPickPhoto() {
  if (uploadingPhoto.value) return
  const remain = 6 - photos.value.length
  if (remain <= 0) {
    showToast('最多上传 6 张商品图片', true)
    return
  }
  let paths: string[] = []
  try {
    paths = await choosePhotos(remain)
  } catch (e: any) {
    if (e && e.msg) showToast(e.msg, true)
    return
  }
  if (!paths.length) return
  uploadTasks++
  uploadingPhoto.value = true
  try {
    const okList: PhotoItem[] = []
    let failCnt = 0
    for (let i = 0; i < paths.length; i++) {
      if (photos.value.length + okList.length >= 6) break
      try {
        const saved = await shopUploadDrinkPhoto(paths[i])
        okList.push({ key: 'new-' + saved.id + '-' + Date.now() + '-' + i, photoId: saved.id, preview: paths[i] })
      } catch (_) {
        failCnt++
      }
    }
    const slot = Math.max(0, 6 - photos.value.length)
    const toAdd = okList.slice(0, slot)
    if (toAdd.length) {
      photos.value.push(...toAdd)
      showToast(failCnt > 0 ? `成功上传 ${toAdd.length} 张，${failCnt} 张失败` : `已上传 ${toAdd.length} 张图片，保存后生效`)
    } else if (failCnt > 0) {
      showToast('图片上传失败，请重试', true)
    }
  } finally {
    uploadTasks = Math.max(0, uploadTasks - 1)
    uploadingPhoto.value = uploadTasks > 0
  }
}

function removePhoto(idx: number) {
  photos.value.splice(idx, 1)
}

async function save() {
  if (live.busy || uploadingPhoto.value) return
  let sendComboGroups: any[] | undefined = undefined
  if (isCombo.value) {
    if (!comboGroups.value.length) return showToast('请先添加至少 1 个固定商品、换品组或单选组', true)
    sendComboGroups = []
    for (let i = 0; i < comboGroups.value.length; i++) {
      const g = comboGroups.value[i]
      const gName = (g.name || '').trim()
      if (!gName) return showToast(`第 ${i + 1} 组名称不能为空`, true)
      if (!g.items.length) return showToast(`「${gName}」至少添加 1 款单品`, true)
      if (g.groupType === 2) {
        const sum = swapDefaultSum(g)
        if (sum <= 0) {
          return showToast(`换品组「${gName}」请至少设置 1 份默认商品数量`, true)
        }
        g.pickQty = sum
      } else if (g.groupType === 3) {
        const k = Math.floor(Number(g.pickQty) || 0)
        if (k < 1 || k > g.items.length) {
          return showToast(`单选组「${gName}」任选种数须在 1 到 ${g.items.length} 之间`, true)
        }
        const defCnt = pickDefaultCount(g)
        if (defCnt !== k) {
          return showToast(`单选组「${gName}」需勾选恰好 ${k} 种默认商品（当前已勾 ${defCnt} 种）`, true)
        }
      }
      sendComboGroups.push({
        name: gName,
        groupType: g.groupType,
        pickQty: g.groupType === 1 ? 0 : g.pickQty,
        sort: i,
        items: g.items.map((it, ii) => ({
          productId: it.productId,
          skuId: it.skuId,
          qty: g.groupType === 2 ? Math.max(0, Math.floor(Number(it.qty) || 0)) : Math.max(1, Math.floor(Number(it.qty) || 1)),
          isDefault: g.groupType === 3 ? !!it.isDefault : false,
          sort: ii,
        })),
      })
    }
  }
  let sendCommMode: number | undefined = undefined
  let sendCommAmt: number | undefined = undefined
  let sendCommRateBp: number | undefined = undefined
  if (canEditComm.value) {
    if (commMode.value === 1) {
      const raw = commAmtYuan.value.trim()
      if (!/^\d+(\.\d{1,2})?$/.test(raw)) return showToast('固定提成请填正确金额（最多 2 位小数）', true)
      const fenVal = Math.round(Number(raw) * 100)
      if (fenVal < 0 || fenVal > 1000000) return showToast('固定提成范围 0–10000 元', true)
      sendCommMode = 1
      sendCommAmt = fenVal
    } else if (commMode.value === 2) {
      const raw = commRatePctText.value.trim()
      if (!/^\d+(\.\d{1,2})?$/.test(raw)) {
        return showToast('提成比例填 0%–50% 的数字（步长 0.5%）', true)
      }
      const pct = Number(raw)
      const bp = Math.round(pct * 100)
      if (!Number.isFinite(pct) || bp < 0 || bp > 5000 || bp % 50 !== 0) {
        return showToast('提成比例填 0%–50%，步长 0.5%', true)
      }
      sendCommMode = 2
      sendCommRateBp = bp
    } else {
      sendCommMode = 0
    }
  }
  let sendRecycleCommFen = 0
  let sendCostPriceFen: number | undefined = undefined
  if (!isCombo.value && manageStock.value) {
    const rawRc = recycleCommYuan.value.trim()
    if (rawRc !== '') {
      if (!/^\d+(\.\d{1,2})?$/.test(rawRc)) {
        return showToast('单瓶回收提成请填正确金额（最多 2 位小数）', true)
      }
      const rcFen = Math.round(Number(rawRc) * 100)
      if (rcFen < 0 || rcFen > 1000000) {
        return showToast('单瓶回收提成范围 0–10000 元', true)
      }
      sendRecycleCommFen = rcFen
    }
    if (canEditCost.value && (costPriceTouched.value || !m.value)) {
      const rawCp = costPriceYuan.value.trim()
      if (rawCp !== '') {
        if (!/^\d+(\.\d{1,2})?$/.test(rawCp)) {
          return showToast('进价请填正确金额（最多 2 位小数）', true)
        }
        const cpFen = Math.round(Number(rawCp) * 100)
        if (cpFen < 0 || cpFen > 100000000) {
          return showToast('进价范围 0–1000000 元', true)
        }
        sendCostPriceFen = cpFen
      } else if (costPriceTouched.value) {
        sendCostPriceFen = 0
      }
    }
  }
  const keptUrls = photos.value.filter((p) => !!p.url).map((p) => p.url as string)
  const newPhotoIds = photos.value.filter((p) => !!p.photoId).map((p) => p.photoId as number)
  const resolvedComboUnit = (comboUnit.value || '').trim() || '套'
  // 1.1.2 Helium P1-1 / P2-6：严格校验促销提成格式与上下限；仅店主可改促销提成；关闭促销品开关保留历史配置不清空
  let sendPromoCommMode: number | undefined
  let sendPromoCommAmt: number | undefined
  let sendPromoCommRateBp: number | undefined
  if (isPromoItem.value && canEditComm.value) {
    sendPromoCommMode = promoCommMode.value
    if (promoCommMode.value === 1 || promoCommMode.value === 3) {
      const raw = promoCommAmtYuan.value.trim()
      if (!/^\d+(\.\d{1,2})?$/.test(raw)) {
        showToast('促销固定提成请填正确金额（最多 2 位小数）', true)
        return
      }
      const fenVal = Math.round(Number(raw) * 100)
      if (fenVal < 0 || fenVal > 1000000) {
        showToast('促销固定提成范围 0–10000 元', true)
        return
      }
      sendPromoCommAmt = fenVal
    } else {
      sendPromoCommAmt = 0
    }
    if (promoCommMode.value === 2 || promoCommMode.value === 3) {
      const raw = promoCommRatePct.value.trim()
      const pct = Number(raw)
      if (!/^\d+(\.\d{1,2})?$/.test(raw) || !Number.isFinite(pct) || pct < 0 || pct > 50) {
        showToast('促销提成比例须在 0%–50% 之间', true)
        return
      }
      sendPromoCommRateBp = Math.round(pct * 100)
    } else {
      sendPromoCommRateBp = 0
    }
  }
  const myOverlay = (ui as any).overlay
  const savedAsOff = statusVal.value === 2
  const ok = await shopSaveDrink({
    id: props.drinkId || undefined,
    productType: isCombo.value ? 1 : 0,
    name: name.value,
    catId: catId.value,
    unitName: isCombo.value ? resolvedComboUnit : undefined,
    minQty: isCombo.value ? '' : minQty.value,
    picUrls: keptUrls,
    photoIds: newPhotoIds,
    skus: isCombo.value
      ? [{
          id: skus.value[0] ? skus.value[0].id : undefined,
          name: resolvedComboUnit,
          price: skus.value[0] ? skus.value[0].price : '',
          memberPrice: skus.value[0] ? skus.value[0].memberPrice : '',
          barcode: skus.value[0] ? skus.value[0].barcode : '',
          isWholeBottle: false,
          isDefault: true,
          status: skus.value[0] ? skus.value[0].status : 0,
        }]
      : skus.value.map((s) => ({
          id: s.id,
          name: s.name,
          price: s.price,
          memberPrice: s.memberPrice,
          barcode: s.barcode,
          isWholeBottle: s.isWholeBottle,
          isDefault: s.isDefault,
          sellable: s.isDefault ? s.sellable : true,
          unitRatio: s.isDefault ? 1 : s.unitRatio,
          status: s.status,
        })),
    recipeGroupIds: isCombo.value ? undefined : [...recipeGroupIds.value],
    comboGroups: sendComboGroups,
    stationId: isCombo.value ? 1 : stationId.value,
    storagePolicy: isCombo.value ? 0 : storagePolicy.value,
    storageDays: !isCombo.value && storagePolicy.value > 0 ? storageDays.value : '',
    allowSale: allowSale.value,
    allowQrOrder: allowQrOrder.value,
    intro: intro.value,
    sort: sort.value,
    status: m.value ? (statusTouched.value ? statusVal.value : undefined) : statusVal.value,
    countOrderPerf: countOrderPerf.value,
    countMktPerf: countMktPerf.value,
    countMinSpend: countMinSpend.value,
    manageStock: isCombo.value ? false : (!m.value && !manageStockTouched.value ? undefined : manageStock.value),
    stockWarnQty: isCombo.value || !manageStock.value ? '' : stockWarnQty.value.trim(),
    recycleCommFen: sendRecycleCommFen,
    costPrice: sendCostPriceFen,
    supplierId: !isCombo.value && manageStock.value && supplierId.value > 0 ? supplierId.value : null,
    clearSupplierId: !isCombo.value && (!manageStock.value || supplierId.value <= 0),
    memberPayPolicy: memberPayPolicy.value,
    commissionMode: sendCommMode,
    commissionAmount: sendCommAmt,
    commissionRateBp: sendCommRateBp,
    isPromoItem: isPromoItem.value,
    promoStaffIds: isPromoItem.value ? [...promoStaffIds.value] : undefined,
    promoCommMode: sendPromoCommMode,
    promoCommAmount: sendPromoCommAmt,
    promoCommRateBp: sendPromoCommRateBp,
  })
  if (ok) {
    // 1.1.3 #5 & v1.3.0 #12：新增单品/套餐开启「快速添加」时保存后清空个体强属性留在弹窗继续录入
    if (!m.value && quickAdd.value) {
      name.value = ''
      photos.value = []
      intro.value = ''
      statusVal.value = 0
      statusTouched.value = false
      catDropOpen.value = false
      catFilterKw.value = ''
      newCatOpen.value = false
      newCatName.value = ''
      supplierDropOpen.value = false
      swapNameOpen.value = false
      pickerGroupIdx.value = null
      activeSection.value = 'base'
      skus.value = skus.value.map((s) => ({ ...s, price: '', memberPrice: '', barcode: '', status: 0 }))
      // 复位个体强属性，避免上一款/套的起售数、成本、提成或促销归属静默污染下一款
      minQty.value = ''
      costPriceYuan.value = ''
      costPriceTouched.value = false
      recycleCommYuan.value = ''
      stockWarnQty.value = ''
      isPromoItem.value = false
      promoStaffIds.value = []
      promoCommMode.value = 0
      promoCommAmtYuan.value = ''
      promoCommRatePct.value = ''
      commMode.value = 0
      commAmtYuan.value = ''
      commRateBp.value = 500
      commRatePctText.value = '5'
      if (isCombo.value) {
        const stamp = Date.now()
        comboGroups.value = comboGroups.value.map((g, gi) => ({
          ...g,
          uid: `cg-q-${stamp}-${gi}`,
          items: g.items.map((it, ii) => ({ ...it, uid: `ci-q-${stamp}-${gi}-${ii}` })),
        }))
        comboQuickResetHint.value = comboGroups.value.length > 0
        showToast(savedAsOff ? '套餐已存为下架，名称与售价已清空（下一套默认在售）' : '套餐已上架，已清空名称与售价可继续录入')
      } else {
        showToast(savedAsOff ? '商品已存为下架，名称与金额已清空（下一款默认在售）' : '已上架，可继续快速录入下一款')
      }
    } else if ((ui as any).overlay === myOverlay) {
      closeOverlay()
    }
  }
}
</script>

<template>
  <view v-if="live.on" class="absolute inset-0 pointer-events-auto flex flex-col justify-end" style="z-index:72;">
    <view class="absolute inset-0 bg-black/82 backdrop-blur-sm" @touchmove.stop.prevent @click="closeOverlay()"></view>
    <view class="relative sheet-up sds-sheet" data-qa="shop-drink-sheet">
      <view class="sds-head">
        <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-sm flex items-center justify-center shrink-0" data-qa="shop-drink-close" @click="closeOverlay()">‹</view>
        <view class="min-w-0 flex-1">
          <view class="text-sm font-semibold text-[#F4F6FA] truncate">
            {{ isCombo ? (m ? '编辑套餐 · ' + m.name : '新建商品套餐') : (m ? '编辑商品 · ' + m.name : '极速上新商品') }}
          </view>
          <view class="text-[10px] text-[#7D8498] mt-0.5">
            {{ isCombo ? '配固定商品与换品组，暗场可 1 秒按默认入单或一键换选' : '填名称、分类与售价即可上架，进阶项按需展开' }}
          </view>
        </view>
      </view>

      <!-- 1.0.11 #11：上方切换按钮「基础设置 / 业绩与低消」 -->
      <view class="px-5 pb-2.5 flex items-center justify-between gap-2 shrink-0" style="border-bottom:0.5px solid rgba(255,255,255,0.07);">
        <view class="flex items-center gap-1.5">
          <view class="as-btn px-3 py-1 rounded-full text-[11px]" :class="isBaseSec ? 'btn-silver font-semibold' : 'btn-dark text-[#9DA4B8]'" data-qa="shop-drink-tab-base" @click="activeSection = 'base'">基础设置</view>
          <view class="as-btn px-3 py-1 rounded-full text-[11px]" :class="!isBaseSec ? 'btn-silver font-semibold' : 'btn-dark text-[#9DA4B8]'" data-qa="shop-drink-tab-perf" @click="activeSection = 'perf'">业绩与低消</view>
        </view>
        <view class="flex items-center gap-1" data-qa="shop-drink-top-status">
          <view class="as-btn sds-mini-tag" :class="statusVal === 0 ? 'sds-mini-tag-on' : ''" @click="statusVal = 0; statusTouched = true">在售</view>
          <view class="as-btn sds-mini-tag" :class="statusVal === 2 ? 'sds-mini-tag-red' : ''" @click="statusVal = 2; statusTouched = true">下架</view>
        </view>
      </view>

      <scroll-view scroll-y enhanced :show-scrollbar="false" class="sds-scroll no-scrollbar">
        <view v-if="activeSection === 'base'" class="sds-body">
          <!-- 1.0.11 #11：左侧紧凑名称+分类，右侧放大商品主图框 -->
          <view class="sds-block">
            <view class="flex items-start gap-3">
              <view class="flex-1 min-w-0 space-y-2.5">
                <view class="space-y-1">
                  <view class="sds-lbl">{{ isCombo ? '套餐名称' : '商品名称' }} <text class="sds-req">*</text></view>
                  <input
                    type="text"
                    :value="name"
                    :maxlength="64"
                    :placeholder="isCombo ? '套餐名' : '商品名'"
                    placeholder-style="color:#6A6E80"
                    class="sds-inp-sm w-full"
                    data-qa="shop-drink-name"
                    @input="name = val($event)"
                  />
                </view>
                <view class="space-y-1">
                  <view class="flex items-center justify-between gap-1">
                    <view class="sds-lbl">{{ isCombo ? '套餐分类' : '商品分类' }} <text class="sds-req">*</text></view>
                    <view class="as-btn sds-mini-tag sds-mini-tag-on" data-qa="shop-drink-add-cat" @click="newCatOpen = !newCatOpen">{{ newCatOpen ? '收起' : '+ 分类' }}</view>
                  </view>
                  <view class="sds-inp-sm flex items-center justify-between" data-qa="shop-drink-cat-trigger" @click="catDropOpen = !catDropOpen">
                    <text class="text-xs truncate" :class="catId ? 'text-[#F4F6FA]' : 'text-[#6A6E80]'">{{ selectedCatName }}</text>
                    <text class="text-[10.5px] text-[#8E95A8] shrink-0">{{ catDropOpen ? '▴' : '▾' }}</text>
                  </view>
                </view>
              </view>
              <!-- 1.0.13 #12：多张图片缩略图紧凑排在右侧主图正下方，绝不单独占一整行 -->
              <view class="shrink-0 space-y-1" style="width:94px;">
                <view v-if="photos.length" class="sds-photo-item" style="width:94px;height:94px;" data-qa="shop-drink-photo-add" @click="onPickPhoto()">
                  <image :src="photos[0].preview" mode="aspectFill" class="sds-photo-img" />
                  <view class="sds-photo-del" @click.stop="removePhoto(0)">✕</view>
                  <view class="sds-photo-cover">{{ photos.length }}/6 图</view>
                </view>
                <view v-else class="sds-photo-add" style="width:94px;height:94px;" data-qa="shop-drink-photo-add" @click="onPickPhoto()">
                  <text class="text-lg text-[#8E95A8]">{{ uploadingPhoto ? '…' : '+' }}</text>
                  <text class="text-[10px] text-[#6A6E80]">上传图片</text>
                </view>
                <view v-if="photos.length > 1" class="grid grid-cols-3 gap-1" style="width:94px;" data-qa="shop-drink-photo-thumbs">
                  <view v-for="(ph, idx) in photos.slice(1)" :key="ph.key" class="sds-photo-item" style="width:28px;height:28px;border-radius:6px;">
                    <image :src="ph.preview" mode="aspectFill" class="sds-photo-img" />
                    <view class="sds-photo-del" style="width:13px;height:13px;font-size:8px;top:1px;right:1px;" @click.stop="removePhoto(idx + 1)">✕</view>
                  </view>
                  <view v-if="photos.length < 6" class="sds-photo-add" style="width:28px;height:28px;border-radius:6px;" @click="onPickPhoto()">
                    <text class="text-xs text-[#8E95A8]">+</text>
                  </view>
                </view>
              </view>
            </view>
            <view v-if="newCatOpen" class="flex items-center gap-2 pt-1.5">
              <input
                type="text"
                :value="newCatName"
                :maxlength="24"
                placeholder="输入新分类名称（如：精酿 / 特调）"
                placeholder-style="color:#6A6E80"
                class="sds-inp-sm flex-1"
                data-qa="shop-drink-new-cat-input"
                @input="newCatName = val($event)"
              />
              <view class="as-btn sds-add-sku shrink-0" style="padding:7px 14px;" data-qa="shop-drink-new-cat-save" @click="confirmQuickCreateCat()">确定</view>
            </view>
            <view v-if="catDropOpen" class="sds-sku-card mt-1.5" data-qa="shop-drink-cat-panel">
              <view class="flex flex-wrap gap-1.5">
                <view
                  v-for="c in cats"
                  :key="c.id"
                  class="as-btn sds-chip"
                  :class="c.id === catId ? 'sds-chip-on' : ''"
                  :data-qa="'shop-drink-cat-' + c.id"
                  @click="catId = c.id; catDropOpen = false"
                >{{ c.name }}</view>
                <view v-if="!cats.length" class="text-[11px] text-[#6A6E80] py-1">暂无分类，请点「+ 分类」</view>
              </view>
            </view>
          </view>

          <!-- 3A. 套餐售价与单位（1.0.14 #3：单位与售价、会员价同一行，默认「套」） -->
          <view v-if="isCombo && skus.length" class="sds-block">
            <view class="sds-lbl">套餐售价 · 会员价 · 单位 <text class="sds-req">*</text></view>
            <view class="flex items-center gap-2">
              <input
                type="digit"
                :value="skus[0].price"
                placeholder="售价(元)"
                placeholder-style="color:#6A6E80"
                class="sds-inp font-mono-num flex-1"
                data-qa="shop-drink-price"
                @input="skus[0].price = val($event)"
              />
              <input
                type="digit"
                :value="skus[0].memberPrice"
                placeholder="会员价(选填)"
                placeholder-style="color:#6A6E80"
                class="sds-inp font-mono-num flex-1"
                data-qa="shop-drink-sku-mprice-0"
                @input="skus[0].memberPrice = val($event)"
              />
              <input
                type="text"
                :value="comboUnit"
                :maxlength="8"
                placeholder="套"
                placeholder-style="color:#6A6E80"
                class="sds-inp text-center shrink-0"
                style="width:62px;"
                data-qa="shop-combo-unit"
                @input="comboUnit = val($event)"
              />
            </view>
          </view>

          <!-- 3B. 套餐明细构造器（固定商品 + 换品组 + 单选组） -->
          <view v-if="isCombo" class="sds-block" data-qa="shop-combo-builder">
            <view class="flex items-center justify-between gap-2">
              <view class="sds-lbl">套餐明细 <text class="sds-req">*</text></view>
              <view class="flex items-center gap-1.5 flex-wrap">
                <view class="sds-mini-tag sds-mini-tag-on" data-qa="shop-combo-add-fixed" @click="addFixedItemAction()">+ 固定商品</view>
                <view class="sds-add-sku" data-qa="shop-combo-add-swap" @click="addSwapGroupAction()">+ 换品组</view>
                <view class="sds-add-sku" data-qa="shop-combo-add-pick" @click="addPickGroupAction()">+ 单选组</view>
              </view>
            </view>
            <view v-if="comboQuickResetHint && comboGroups.length" class="sds-quick-hint" data-qa="shop-combo-quick-hint">
              <text class="sds-quick-hint-txt">已沿用上一套分组明细，可直接微调或一键清空重配</text>
              <view class="as-btn sds-quick-hint-btn" data-qa="shop-combo-quick-clear" @click="clearComboGroupsQuick()">清空分组</view>
            </view>
            <view v-if="!comboGroups.length" class="sds-combo-empty">
              点上方「+ 固定商品」「+ 换品组」或「+ 单选组」配置套餐内单品（不支持套餐嵌套）
            </view>
            <view v-else class="space-y-2.5">
              <view v-for="(g, gi) in comboGroups" :key="g.uid" class="sds-sku-card space-y-2" :data-qa="'shop-combo-group-' + gi">
                <view class="flex items-center justify-between gap-2">
                  <view class="flex items-center gap-1.5 flex-1 min-w-0">
                    <text class="sds-mini-tag" :class="g.groupType === 1 ? 'sds-mini-tag-on' : 'sds-mini-tag-red'">{{ g.groupType === 3 ? '单选组' : g.groupType === 2 ? '换品组' : '固定' }}</text>
                    <input
                      type="text"
                      :value="g.name"
                      :maxlength="24"
                      placeholder="组名称"
                      placeholder-style="color:#6A6E80"
                      class="sds-inp-sm flex-1"
                      @input="g.name = val($event)"
                    />
                  </view>
                  <view class="flex items-center gap-1.5 shrink-0">
                    <view class="sds-mini-tag sds-mini-tag-on" @click="openPickerForGroup(gi)">+ 选品</view>
                    <view class="sds-del-txt" @click="removeComboGroup(gi)">删组</view>
                  </view>
                </view>

                <!-- 1.0.11 #10：换品组任选份数自动跟随下方商品数量合计 -->
                <view v-if="g.groupType === 2" class="flex items-center justify-between gap-2 px-1">
                  <text class="text-[11px] text-[#8E95A8]">任选份数（随下方合计自动）</text>
                  <text class="text-[11px] font-mono-num text-[#CFD6E6]">共 {{ swapDefaultSum(g) }} 份</text>
                </view>
                <!-- 1.0.14 #5：单选组（N选K种），每种商品自行设定出品数量 -->
                <view v-else-if="g.groupType === 3" class="flex items-center justify-between gap-2 px-1">
                  <text class="text-[11px] text-[#8E95A8]">任选种数（已设默认 {{ pickDefaultCount(g) }}/{{ g.pickQty }} 种）</text>
                  <view class="flex items-center gap-1.5 shrink-0">
                    <view class="sds-step-btn" @click="stepPickKinds(g, -1)">−</view>
                    <text class="font-mono-num text-xs text-white text-center" style="min-width:28px;">{{ g.pickQty }} 种</text>
                    <view class="sds-step-btn" @click="stepPickKinds(g, 1)">+</view>
                  </view>
                </view>

                <view v-if="!g.items.length" class="text-[11px] text-[#6A6E80] px-1">暂未添加商品，点右上角「+ 选品」</view>
                <view v-else class="space-y-1.5">
                  <view v-for="(it, ii) in g.items" :key="it.uid" class="sds-combo-item">
                    <view
                      v-if="g.groupType === 3"
                      class="as-btn px-2 py-0.5 rounded-full text-[10px] shrink-0"
                      :class="it.isDefault ? 'btn-silver font-semibold' : 'btn-dark text-[#8E95A8]'"
                      @click="togglePickItemDefault(g, ii)"
                    >{{ it.isDefault ? '默认' : '备选' }}</view>
                    <view class="min-w-0 flex-1">
                      <view class="text-xs text-[#F4F6FA] truncate">
                        {{ it.productName }}<text v-if="it.skuName && it.skuName !== '份'" class="text-[#8E95A8]"> · {{ it.skuName }}</text>
                      </view>
                      <view v-if="g.groupType === 2" class="text-[9.5px] text-[#7D8498]">{{ it.qty > 0 ? '默认选 ' + it.qty + ' 份' : '备选（默认 0）' }}</view>
                      <view v-else-if="g.groupType === 3" class="text-[9.5px] text-[#7D8498]">选中后出品 {{ it.qty }} 份</view>
                    </view>
                    <view class="flex items-center gap-1.5 shrink-0">
                      <view class="sds-step-btn" @click="stepComboItemQty(g, ii, -1)">−</view>
                      <input
                        type="number"
                        :value="String(it.qty)"
                        class="font-mono-num text-xs text-white text-center rounded-lg bg-white/[0.06]"
                        style="width:32px;height:24px;"
                        @input="setComboItemQty(g, ii, val($event))"
                      />
                      <view class="sds-step-btn" @click="stepComboItemQty(g, ii, 1)">+</view>
                      <view class="sds-del-txt" @click="removeComboItem(g, ii)">✕</view>
                    </view>
                  </view>
                </view>
              </view>
            </view>

            <!-- 6A 会员卡限制实时预警卡 -->
            <view v-if="liveComboWarnings.length" class="sds-warn-card" data-qa="shop-combo-warn">
              <view class="text-[11px] font-semibold text-[#E06478]">⚠ 会员卡结账策略提醒（仍可保存）</view>
              <view v-for="(w, wi) in liveComboWarnings" :key="wi" class="text-[10.5px] text-[#CFD6E6] mt-0.5">· {{ w }}</view>
              <view class="text-[10px] text-[#8E95A8] mt-1">结账时按套餐自身策略执行，请确认是否将套餐调为更严格策略。</view>
            </view>
          </view>

          <!-- 3. 单品规格与售价（支持单规格默认「份」或点 + 加规格） -->
          <view v-if="!isCombo" class="sds-block">
            <view class="flex items-center justify-between gap-2">
              <view class="sds-lbl">商品规格与售价 <text class="sds-req">*</text></view>
              <view class="sds-add-sku" data-qa="shop-drink-add-sku" @click="addSku()">+ 加规格</view>
            </view>
            <view class="space-y-2">
              <view v-for="(sk, idx) in skus" :key="sk.uid" class="sds-sku-card" :data-qa="'shop-drink-sku-' + idx">
                <view class="flex items-center justify-between gap-2 pb-1.5">
                  <text class="text-[10px]" :class="sk.isDefault ? 'text-[#CFD6E6]' : 'text-[#7D8498]'">
                    {{ sk.isDefault ? '默认单位（关联库存与存酒单位）' : '新增规格' }}
                  </text>
                  <view
                    v-if="sk.isDefault"
                    class="as-btn sds-mini-tag"
                    :class="sk.sellable ? 'sds-mini-tag-on' : 'sds-mini-tag-red'"
                    :data-qa="'shop-drink-sku-sellable-' + idx"
                    @click="sk.sellable = !sk.sellable"
                  >{{ sk.sellable ? '✓ 为售卖' : '☐ 不售卖(仅存酒/赠送)' }}</view>
                </view>
                <view class="flex items-center gap-2">
                  <input
                    type="text"
                    :value="sk.name"
                    :maxlength="32"
                    placeholder="规格名（份/支/打/件）"
                    placeholder-style="color:#6A6E80"
                    class="sds-inp-sm"
                    style="width:80px;flex:none;"
                    :data-qa="'shop-drink-sku-name-' + idx"
                    @input="sk.name = val($event)"
                  />
                  <input
                    type="digit"
                    :value="sk.price"
                    placeholder="售价(元)"
                    placeholder-style="color:#6A6E80"
                    class="sds-inp-sm font-mono-num flex-1"
                    :data-qa="idx === 0 ? 'shop-drink-price' : 'shop-drink-sku-price-' + idx"
                    @input="sk.price = val($event)"
                  />
                  <input
                    type="digit"
                    :value="sk.memberPrice"
                    placeholder="会员价(不填同售价)"
                    placeholder-style="color:#6A6E80"
                    class="sds-inp-sm font-mono-num flex-1"
                    :data-qa="'shop-drink-sku-mprice-' + idx"
                    @input="sk.memberPrice = val($event)"
                  />
                </view>
                <!-- 1.0.9 #3（1A）：非默认规格右侧填写相对默认单位的正整数换算数量 -->
                <view v-if="!sk.isDefault" class="flex items-center justify-end gap-1.5 pt-1.5" :data-qa="'shop-drink-sku-ratio-row-' + idx">
                  <text class="text-[10.5px] text-[#8E95A8]">换算：1 {{ sk.name || '规格' }} =</text>
                  <input
                    type="number"
                    :value="sk.unitRatio"
                    :maxlength="4"
                    placeholder="1"
                    placeholder-style="color:#6A6E80"
                    class="sds-inp-sm font-mono-num text-center"
                    style="width:60px;flex:none;"
                    :data-qa="'shop-drink-sku-ratio-' + idx"
                    @input="sk.unitRatio = val($event).replace(/\D/g, '')"
                  />
                  <text class="text-[10.5px] text-[#CFD6E6]">{{ defaultSkuName }}</text>
                </view>
                <view class="flex items-center justify-between gap-2 pt-1.5">
                  <view class="flex items-center gap-1.5 flex-wrap">
                    <view
                      v-for="qn in QUICK_SKU_NAMES"
                      :key="qn"
                      class="sds-mini-tag"
                      :class="sk.name === qn ? 'sds-mini-tag-on' : ''"
                      @click="pickQuickSkuName(sk, qn)"
                    >{{ qn }}</view>
                    <view
                      class="sds-mini-tag"
                      :class="sk.isWholeBottle ? 'sds-mini-tag-on' : ''"
                      :data-qa="'shop-drink-sku-bottle-' + idx"
                      @click="sk.isWholeBottle = !sk.isWholeBottle"
                    >{{ sk.isWholeBottle ? '✓ 整支' : '整支' }}</view>
                  </view>
                  <view class="flex items-center gap-2 shrink-0">
                    <view
                      class="sds-mini-tag"
                      :class="sk.isDefault ? 'sds-mini-tag-red' : ''"
                      @click="setDefaultSku(idx)"
                    >{{ sk.isDefault ? '默认' : '设默认' }}</view>
                    <view v-if="skus.length > 1" class="sds-del-txt" @click="removeSku(idx)">删</view>
                  </view>
                </view>
                <view v-if="drawerSaleOpen" class="pt-1.5">
                  <input
                    type="text"
                    :value="sk.barcode"
                    :maxlength="64"
                    placeholder="商品条码（选填，留空不生成假码）"
                    placeholder-style="color:#6A6E80"
                    class="sds-inp-sm font-mono-num"
                    @input="sk.barcode = val($event)"
                  />
                </view>
              </view>
            </view>
            <!-- 1.0.10 今日-3b：起点数填数放商品规格与售价处（留空不限） -->
            <view class="flex items-center gap-2 pt-1.5">
              <text class="text-[11px] text-[#8E95A8] shrink-0">起点数</text>
              <input
                type="number"
                :value="minQty"
                :maxlength="3"
                placeholder="不填则不限制起点数（如填 6 表示 6 份起售）"
                placeholder-style="color:#6A6E80"
                class="sds-inp-sm font-mono-num flex-1"
                data-qa="shop-drink-min-qty"
                @input="minQty = val($event).replace(/\D/g, '')"
              />
            </view>
          </view>

          <!-- 4. 关联做法组（1.0.10 今日-3b：直接放在售价和规格下面） -->
          <view v-if="!isCombo && allRecipeGroups.length" class="sds-block" data-qa="shop-drink-recipes-block">
            <view class="sds-lbl">关联做法组（点单可选冰度 / 甜度 / 加料）</view>
            <view class="flex items-center gap-1.5 flex-wrap">
              <view
                v-for="rg in allRecipeGroups"
                :key="rg.id"
                class="as-btn sds-mini-tag"
                :class="recipeGroupIds.includes(Number(rg.id)) ? 'sds-mini-tag-on' : ''"
                @click="toggleRecipeGroup(Number(rg.id))"
              >{{ rg.name }}{{ rg.required ? '·必选' : '' }}</view>
            </view>
          </view>

          <!-- 5. 出品部门（默认吧台；套餐子品各自按单品档口出票） -->
          <view v-if="!isCombo" class="sds-block">
            <view class="sds-lbl">出品部门（关联后续打印机分单）</view>
            <view class="grid grid-cols-3 gap-2">
              <view
                v-for="st in STATIONS"
                :key="st.id"
                class="as-btn sds-seg"
                :class="stationId === st.id ? 'sds-seg-on' : ''"
                :data-qa="'shop-drink-station-' + st.id"
                @click="stationId = st.id"
              >{{ st.label }}</view>
            </view>
          </view>

          <!-- 6. 存酒类型（1.0.10 今日-4：新增单品默认全部可存 + 30天；套餐父行不存酒） -->
          <view v-if="!isCombo" class="sds-block">
            <view class="sds-lbl">存酒类型（新增默认全部可存 · 30天）</view>
            <view class="grid grid-cols-3 gap-2">
              <view
                v-for="sp in STORAGE_OPTS"
                :key="sp.id"
                class="as-btn sds-seg"
                :class="storagePolicy === sp.id ? 'sds-seg-on' : ''"
                :data-qa="'shop-drink-storage-' + sp.id"
                @click="storagePolicy = sp.id"
              >{{ sp.label }}</view>
            </view>
            <view v-if="storagePolicy > 0" class="flex items-center gap-2 pt-2">
              <text class="text-[11px] text-[#8E95A8] shrink-0">存放期（天）</text>
              <input
                type="number"
                :value="storageDays"
                :maxlength="4"
                placeholder="留空跟随门店默认（90天）"
                placeholder-style="color:#6A6E80"
                class="sds-inp-sm font-mono-num flex-1"
                data-qa="shop-drink-storage-days"
                @input="storageDays = val($event).replace(/\D/g, '')"
              />
            </view>
          </view>

          <!-- 1.0.11 #11：进阶售卖、简介与排序全部展开显示 -->
          <view class="sds-drawer">
            <view class="sds-drawer-body" style="padding-top:12px;">
              <view class="sds-lbl">进阶售卖、简介与排序</view>
              <view class="sds-switch-row">
                <view class="min-w-0">
                  <view class="text-xs text-[#F4F6FA]">允许销售</view>
                  <view class="text-[10px] text-[#7D8498]">关闭后点单页隐藏，不可下单</view>
                </view>
                <view class="as-btn sds-tog" :class="allowSale ? 'sds-tog-on' : ''" data-qa="shop-drink-allow-sale" @click="allowSale = !allowSale">{{ allowSale ? '开启' : '关闭' }}</view>
              </view>
              <view class="sds-switch-row">
                <view class="min-w-0">
                  <view class="text-xs text-[#F4F6FA]">允许扫码点单</view>
                  <view class="text-[10px] text-[#7D8498]">关闭后仅店员可点，客人桌码不可见</view>
                </view>
                <view class="as-btn sds-tog" :class="allowQrOrder ? 'sds-tog-on' : ''" data-qa="shop-drink-allow-qr" @click="allowQrOrder = !allowQrOrder">{{ allowQrOrder ? '开启' : '关闭' }}</view>
              </view>
              <!-- 1.1.2 #9：商品属性内加入「管理库存」选项（与预警/回收提成同区管理） -->
              <template v-if="!isCombo">
                <view class="sds-switch-row">
                  <view class="min-w-0">
                    <view class="text-xs text-[#F4F6FA]">管理库存</view>
                    <view class="text-[10px] text-[#7D8498]">关闭后不出现在库存总览、出入库与盘点中</view>
                  </view>
                  <view class="as-btn sds-tog" :class="manageStock ? 'sds-tog-on' : ''" data-qa="shop-drink-manage-stock" @click="toggleManageStock()">{{ manageStock ? '管理' : '不管理' }}</view>
                </view>
                <view v-if="manageStock" class="space-y-2" data-qa="shop-drink-stock-fields">
                  <view class="grid grid-cols-2 gap-2">
                    <view class="space-y-1">
                      <view class="text-[10px] text-[#8E95A8]">默认供应商</view>
                      <view class="sds-inp-sm flex items-center justify-between" data-qa="shop-drink-supplier-trigger" @click="supplierDropOpen = !supplierDropOpen">
                        <text class="text-xs truncate" :class="supplierId ? 'text-[#F4F6FA]' : 'text-[#6A6E80]'">{{ selectedSupplierName }}</text>
                        <text class="text-[10px] text-[#8E95A8] shrink-0">{{ supplierDropOpen ? '▴' : '▾' }}</text>
                      </view>
                    </view>
                    <view v-if="canEditCost" class="space-y-1">
                      <view class="text-[10px] text-[#8E95A8]">商品进价（元）</view>
                      <input
                        type="digit"
                        :value="costPriceYuan"
                        placeholder="0.00"
                        placeholder-style="color:#6A6E80"
                        class="sds-inp-sm font-mono-num"
                        data-qa="shop-drink-cost-price"
                        @input="costPriceYuan = val($event); costPriceTouched = true"
                      />
                    </view>
                    <view v-else class="space-y-1">
                      <view class="text-[10px] text-[#8E95A8]">商品进价</view>
                      <view class="sds-inp-sm flex items-center text-[10px] text-[#6A6E80]">无成本权限</view>
                    </view>
                  </view>
                  <view v-if="supplierDropOpen" class="sds-sku-card" data-qa="shop-drink-supplier-panel">
                    <view class="flex flex-wrap gap-1.5">
                      <view
                        class="as-btn sds-chip"
                        :class="supplierId === 0 ? 'sds-chip-on' : ''"
                        @click="supplierId = 0; supplierDropOpen = false"
                      >不选供应商</view>
                      <view
                        v-for="sp in suppliers"
                        :key="'sup-' + sp.id"
                        class="as-btn sds-chip"
                        :class="supplierId === sp.id ? 'sds-chip-on' : ''"
                        @click="supplierId = sp.id; supplierDropOpen = false"
                      >{{ sp.name }}</view>
                      <view v-if="!suppliers.length" class="text-[10px] text-[#6A6E80] py-1">暂无供应商，可在采购入库页新建</view>
                    </view>
                  </view>
                  <view class="grid grid-cols-2 gap-2">
                    <view class="space-y-1">
                      <view class="text-[10px] text-[#8E95A8]">库存预警阈值（基准单位）</view>
                      <input
                        type="number"
                        :value="stockWarnQty"
                        placeholder="留空不预警"
                        placeholder-style="color:#6A6E80"
                        class="sds-inp-sm font-mono-num"
                        @input="stockWarnQty = val($event).replace(/\D/g, '')"
                      />
                    </view>
                    <view class="space-y-1">
                      <view class="text-[10px] text-[#8E95A8]">单瓶回收提成（元）</view>
                      <input
                        type="digit"
                        :value="recycleCommYuan"
                        placeholder="0"
                        placeholder-style="color:#6A6E80"
                        class="sds-inp-sm font-mono-num"
                        @input="recycleCommYuan = val($event)"
                      />
                    </view>
                  </view>
                </view>
              </template>
              <view class="space-y-1">
                <view class="sds-lbl">商品简介（点单页展示 1 行）</view>
                <input
                  type="text"
                  :value="intro"
                  :maxlength="100"
                  placeholder="如 清爽微酸 · 佛手柑茶香"
                  placeholder-style="color:#6A6E80"
                  class="sds-inp-sm"
                  data-qa="shop-drink-intro"
                  @input="intro = val($event)"
                />
              </view>
              <view class="flex items-center gap-2">
                <text class="text-[11px] text-[#8E95A8] shrink-0">排序（越小越靠前）</text>
                <input
                  type="number"
                  :value="sort"
                  :maxlength="5"
                  placeholder="0"
                  placeholder-style="color:#6A6E80"
                  class="sds-inp-sm font-mono-num flex-1"
                  data-qa="shop-drink-sort"
                  @input="sort = val($event).replace(/\D/g, '')"
                />
              </view>
            </view>
          </view>
        </view>

        <!-- 1.0.11 #11：点击上方「业绩与低消」后直接展示完整业绩模块内容 -->
        <view v-else class="sds-body" data-qa="shop-drink-perf-panel">
          <view class="sds-drawer">
            <view class="sds-drawer-body" style="padding-top:12px;">
              <view class="sds-switch-row">
                <view class="min-w-0">
                  <view class="text-xs text-[#F4F6FA]">计入点单业绩</view>
                  <view class="text-[10px] text-[#7D8498]">关闭后服务员点此酒不计点单业绩</view>
                </view>
                <view class="as-btn sds-tog" :class="countOrderPerf ? 'sds-tog-on' : ''" data-qa="shop-drink-order-perf" @click="countOrderPerf = !countOrderPerf">{{ countOrderPerf ? '计入' : '不计' }}</view>
              </view>
              <view class="sds-switch-row">
                <view class="min-w-0">
                  <view class="text-xs text-[#F4F6FA]">计入营销业绩</view>
                  <view class="text-[10px] text-[#7D8498]">关闭后此酒销售额不计入营销计提</view>
                </view>
                <view class="as-btn sds-tog" :class="countMktPerf ? 'sds-tog-on' : ''" data-qa="drink-commissionable" @click="countMktPerf = !countMktPerf">{{ countMktPerf ? '计入' : '不计' }}</view>
              </view>
              <view class="sds-switch-row">
                <view class="min-w-0">
                  <view class="text-xs text-[#F4F6FA]">计入低消</view>
                  <view class="text-[10px] text-[#7D8498]">关闭后（如香烟/杂费）不抵扣卡座低消</view>
                </view>
                <view class="as-btn sds-tog" :class="countMinSpend ? 'sds-tog-on' : ''" data-qa="shop-drink-min-spend" @click="countMinSpend = !countMinSpend">{{ countMinSpend ? '计入' : '不计' }}</view>
              </view>
              <!-- 1.1.2 #9：业绩与低消内加入「促销品」开关，开启后勾选促销员并配置促销提成 -->
              <view class="sds-switch-row">
                <view class="min-w-0">
                  <view class="text-xs text-[#F4F6FA]">促销品</view>
                  <view class="text-[10px] text-[#7D8498]">开启后点单可选促销员，与服务员原有提成双轨独立</view>
                </view>
                <view class="as-btn sds-tog" :class="isPromoItem ? 'sds-tog-on' : ''" data-qa="shop-drink-promo-toggle" @click="isPromoItem = !isPromoItem">{{ isPromoItem ? '开启' : '关闭' }}</view>
              </view>
              <view v-if="isPromoItem" class="space-y-2 p-2.5 rounded-xl bg-white/[0.03] border border-white/[0.07]" data-qa="shop-drink-promo-box">
                <view class="text-[10.5px] text-[#8E95A8]">勾选可选促销员（不勾选则点单时全店在职员工可选）</view>
                <view class="flex flex-wrap gap-1.5">
                  <view
                    v-for="st in shopStaffs"
                    :key="st.id"
                    class="as-btn sds-chip"
                    :class="promoStaffIds.includes(Number(st.id)) ? 'sds-chip-on' : ''"
                    :data-qa="'shop-drink-promo-staff-' + st.id"
                    @click="togglePromoStaff(Number(st.id))"
                  >{{ st.name }}{{ st.active === false ? '(已停用)' : '' }}</view>
                  <view v-if="!shopStaffs.length" class="text-[10px] text-[#6A6E80]">可在「工作台 → 促销品」中批量选择促销员</view>
                </view>
                <template v-if="canEditComm">
                  <view class="text-[10.5px] text-[#8E95A8] pt-1">促销提成方式（仅店主可设）</view>
                  <view class="grid grid-cols-4 gap-1.5">
                    <view class="as-btn sds-seg" :class="promoCommMode === 0 ? 'sds-seg-on' : ''" @click="promoCommMode = 0">不计</view>
                    <view class="as-btn sds-seg" :class="promoCommMode === 1 ? 'sds-seg-on' : ''" @click="promoCommMode = 1">固定额</view>
                    <view class="as-btn sds-seg" :class="promoCommMode === 2 ? 'sds-seg-on' : ''" @click="promoCommMode = 2">比例%</view>
                    <view class="as-btn sds-seg" :class="promoCommMode === 3 ? 'sds-seg-on' : ''" @click="promoCommMode = 3">额+比例</view>
                  </view>
                  <view v-if="promoCommMode === 1 || promoCommMode === 3" class="flex items-center gap-2">
                    <input
                      type="digit"
                      :value="promoCommAmtYuan"
                      placeholder="每份固定促销提成（元）"
                      placeholder-style="color:#6A6E80"
                      class="sds-inp-sm font-mono-num flex-1"
                      @input="promoCommAmtYuan = val($event)"
                    />
                    <text class="text-[11px] text-[#8E95A8] shrink-0">元 / 份</text>
                  </view>
                  <view v-if="promoCommMode === 2 || promoCommMode === 3" class="flex items-center gap-2">
                    <input
                      type="digit"
                      :value="promoCommRatePct"
                      placeholder="按实收比例（0–50）"
                      placeholder-style="color:#6A6E80"
                      class="sds-inp-sm font-mono-num flex-1"
                      @input="promoCommRatePct = val($event)"
                    />
                    <text class="text-[11px] text-[#8E95A8] shrink-0">%</text>
                  </view>
                </template>
                <view v-else class="text-[10px] text-[#6A6E80] pt-1">促销提成额与比例仅店主可修改</view>
              </view>
              <view class="space-y-1.5 pt-1">
                <view class="sds-lbl">会员卡结账限制</view>
                <view class="grid grid-cols-3 gap-2">
                  <view
                    v-for="mp in MEMBER_PAY_OPTS"
                    :key="mp.id"
                    class="as-btn sds-seg"
                    :class="memberPayPolicy === mp.id ? 'sds-seg-on' : ''"
                    :data-qa="'shop-drink-mp-' + mp.id"
                    @click="memberPayPolicy = mp.id"
                  >{{ mp.label }}</view>
                </view>
              </view>
              <view v-if="canEditComm" class="space-y-2 pt-1.5" style="border-top:0.5px solid rgba(255,255,255,0.06);">
                <view class="sds-lbl">服务员单品提成（自动写入新版规则，不漂移老账）</view>
                <view
                  v-if="state.shop && state.shop.rule && !state.shop.rule.effectiveFrom"
                  class="px-3 py-2 rounded-xl bg-[#C4253D]/15 border border-[#C4253D]/35 flex items-center justify-between gap-2"
                  data-qa="shop-drink-rule-uninit"
                >
                  <text class="text-[10.5px] text-[#E06478]">全店提成规则尚未初始化，设单品提成前请先初始化</text>
                  <view class="as-btn px-2.5 py-1 rounded-full btn-vapor text-[10.5px] font-medium shrink-0" data-qa="shop-drink-go-init-rule" @click="closeOverlay(); openShopScreen('rules', { mode: 'comm' })">去初始化 ›</view>
                </view>
                <view class="grid grid-cols-3 gap-2">
                  <view
                    v-for="cm in COMM_MODES"
                    :key="cm.id"
                    class="as-btn sds-seg"
                    :class="commMode === cm.id ? 'sds-seg-on' : ''"
                    :data-qa="'shop-drink-cm-' + cm.id"
                    @click="commMode = cm.id"
                  >{{ cm.label }}</view>
                </view>
                <view v-if="commMode === 1" class="flex items-center gap-2">
                  <input
                    type="digit"
                    :value="commAmtYuan"
                    placeholder="每卖 1 份提成（元，0=不提成）"
                    placeholder-style="color:#6A6E80"
                    class="sds-inp-sm font-mono-num flex-1"
                    data-qa="shop-drink-comm-amt"
                    @input="commAmtYuan = val($event)"
                  />
                  <text class="text-[11px] text-[#8E95A8] shrink-0">元 / 份</text>
                </view>
                <view v-if="commMode === 2" class="space-y-1.5">
                  <view class="flex items-center gap-1.5 flex-wrap">
                    <view
                      v-for="bp in QUICK_RATE_BPS"
                      :key="bp"
                      class="as-btn sds-mini-tag font-mono-num"
                      :class="commRateBp === bp ? 'sds-mini-tag-on' : ''"
                      @click="pickQuickRateBp(bp)"
                    >{{ bp / 100 }}%</view>
                  </view>
                  <view class="flex items-center gap-2">
                    <input
                      type="digit"
                      :value="commRatePctText"
                      placeholder="按实收比例（0–50，步长 0.5）"
                      placeholder-style="color:#6A6E80"
                      class="sds-inp-sm font-mono-num flex-1"
                      data-qa="shop-drink-comm-rate"
                      @input="onCommRateInput"
                    />
                    <text class="text-[11px] text-[#8E95A8] shrink-0">%</text>
                  </view>
                  <view class="text-[10px] text-[#7D8498]">注：按比例仅作用于营销月表；服务员按单品固定金额叠加。</view>
                </view>
              </view>
              <view v-else class="text-[10px] text-[#6A6E80] pt-1">
                单品提成规则由店主在「工作台 → 提成规则」统一版本化管理，不漂移历史账。
              </view>
            </view>
          </view>
        </view>
      </scroll-view>

      <view class="sds-foot k64-safe-b space-y-2">
        <!-- 1.1.3 #5 & v1.3.0 #12：新增单品/套餐共用「快速添加」开关（默认开启） -->
        <view
          v-if="!m"
          class="flex items-center justify-between px-3 py-2 rounded-xl bg-white/[0.03] border border-white/[0.07]"
          data-qa="shop-drink-quick-add"
          @click="quickAdd = !quickAdd"
        >
          <view class="min-w-0">
            <view class="text-[11.5px] font-medium text-[#E5E8F0]">快速添加</view>
            <view class="text-[10px] text-[#7D8498]">{{ isCombo ? '保存后清空套餐名与售价并保留分组，方便连续录入下一套' : '保存后清空名称和金额，不关闭弹窗方便连续录入' }}</view>
          </view>
          <view class="as-btn sds-tog shrink-0" :class="quickAdd ? 'sds-tog-on' : ''">{{ quickAdd ? '✓ 已勾' : '关闭' }}</view>
        </view>
        <view class="as-btn w-full py-3 rounded-full btn-vapor text-xs font-semibold text-center" data-qa="shop-menu-save" @click="save()">
          {{ isCombo ? (m ? '保存套餐（同步点单页）' : (quickAdd ? '保存并继续添加套餐' : '立即上架套餐')) : (m ? '保存修改（同步点单页）' : (quickAdd ? '保存并继续添加' : '立即上架商品')) }}
        </view>
      </view>
    </view>

    <!-- 1.0.9 #1 & 1.0.14 #5：新建换品组 / 单选组时先输入组名称弹窗 -->
    <view v-if="swapNameOpen" class="absolute inset-0 flex items-center justify-center px-5" style="z-index:85;">
      <view class="absolute inset-0 bg-black/75" @touchmove.stop.prevent @click="swapNameOpen = false"></view>
      <view class="relative w-full rounded-2xl bg-[#101016] border border-white/[0.12] p-4 space-y-3" data-qa="shop-swap-name-modal">
        <view class="text-sm font-semibold text-[#F4F6FA]">{{ newGroupType === 3 ? '新建单选组（按种选品）' : '新建换品组（按份混搭）' }}</view>
        <input
          type="text"
          :value="swapNameDraft"
          :maxlength="24"
          :placeholder="newGroupType === 3 ? '输入单选组名称（如：洋酒单选 / 精酿单选）' : '输入换品组名称（如：洋酒任选 / 软饮任选）'"
          placeholder-style="color:#6A6E80"
          class="sds-inp w-full"
          data-qa="shop-swap-name-input"
          @input="swapNameDraft = val($event)"
        />
        <view class="flex items-center gap-2">
          <view class="as-btn flex-1 py-2.5 rounded-full btn-dark text-xs text-center" @click="swapNameOpen = false">取消</view>
          <view class="as-btn flex-1 py-2.5 rounded-full btn-vapor text-xs font-semibold text-center" data-qa="shop-swap-name-confirm" @click="confirmNewSwapGroup()">下一步 · 选商品</view>
        </view>
      </view>
    </view>

    <!-- 套餐单品选择器子抽屉（1.0.10 今日-2/3a：左边竖列分类；固定商品用 - 数量 +，换品组用「加入」按钮，定高 84vh） -->
    <view v-if="pickerGroupIdx != null" class="absolute inset-0 flex flex-col justify-end" style="z-index:80;">
      <view class="absolute inset-0 bg-black/75" @touchmove.stop.prevent @click="closeComboPicker()"></view>
      <view class="relative sheet-up sds-sheet" data-qa="shop-combo-picker">
        <view class="sds-head">
          <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-sm flex items-center justify-center shrink-0" data-qa="shop-combo-picker-back" @click="closeComboPicker()">‹</view>
          <view class="min-w-0 flex-1">
            <view class="text-sm font-semibold text-[#F4F6FA] truncate">
              选择单品 · {{ currentPickerGroup ? currentPickerGroup.name : '' }}
            </view>
            <view class="text-[10px] text-[#7D8498] mt-0.5">
              {{ currentPickerGroup && currentPickerGroup.groupType === 3 ? '点「加入」或按分类一键全选，选好点下方完成' : currentPickerGroup && currentPickerGroup.groupType === 2 ? '点「加入」或按分类一键全选换品，选好点下方完成' : '使用 − 数量 + 或按分类一键全选固定商品，选好点下方完成' }}
            </view>
          </view>
        </view>
        <view class="px-[18px] pt-2 pb-2 shrink-0 space-y-2">
          <input
            type="text"
            :value="pickerSearch"
            placeholder="搜索单品名..."
            placeholder-style="color:#6A6E80"
            class="sds-inp-sm w-full"
            @input="pickerSearch = val($event)"
          />
          <!-- 1.1.3 #6：按分类一键全选条（固定/换品/单选组三类通用） -->
          <view class="flex items-center justify-between gap-2 px-2.5 py-1.5 rounded-xl bg-white/[0.03] border border-white/[0.07]">
            <text class="text-[11px] text-[#9DA4B8] truncate">{{ pickerCatLabel }}（{{ filteredSingles.length }} 款）</text>
            <view
              class="as-btn px-3 py-1 rounded-full text-[11px] font-medium shrink-0"
              :class="pickerAllCatSelected ? 'btn-silver font-semibold' : 'btn-dark text-[#E5E8F0]'"
              data-qa="shop-combo-picker-all-cat"
              @click="togglePickAllInPickerCat()"
            >{{ pickerAllCatSelected ? '取消本类全选' : '本分类一键全选' }}</view>
          </view>
        </view>
        <view class="flex-1 flex overflow-hidden" style="height:0;min-height:0;">
          <!-- 左列竖排分类 -->
          <scroll-view scroll-y enhanced :show-scrollbar="false" class="no-scrollbar shrink-0" style="width:76px;height:100%;border-right:1px solid rgba(255,255,255,0.07);padding:4px 6px 16px 10px;">
            <view class="space-y-1">
              <view
                class="px-1.5 py-2 rounded-lg text-[11px] truncate text-center"
                :class="pickerCatId === 0 ? 'btn-silver font-semibold' : 'text-[#9DA4B8]'"
                @click="pickerCatId = 0"
              >全部</view>
              <view
                v-for="c in pickerCats"
                :key="'pc-' + c.id"
                class="px-1.5 py-2 rounded-lg text-[11px] truncate text-center"
                :class="pickerCatId === c.id ? 'btn-silver font-semibold' : 'text-[#9DA4B8]'"
                @click="pickerCatId = c.id"
              >{{ c.name }}</view>
            </view>
          </scroll-view>
          <!-- 右列单品列表 -->
          <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 no-scrollbar" style="height:100%;min-width:0;">
            <view class="px-3 py-1.5 space-y-2 pb-6 k64-safe-b">
              <view v-if="!filteredSingles.length" class="text-center text-xs text-[#7D8498] py-8">没有可选单品，请先上架普通单品</view>
              <view v-for="p in filteredSingles" :key="p.id" class="sds-sku-card">
                <view class="flex items-center justify-between gap-2">
                  <view class="min-w-0 flex-1">
                    <view class="flex items-center gap-1.5 flex-wrap">
                      <text class="text-xs font-medium text-[#F4F6FA] truncate">{{ p.name }}</text>
                      <text v-if="p.off" class="sds-mini-tag">已下架</text>
                      <text v-else-if="p.soldOut" class="sds-mini-tag sds-mini-tag-red">已沽清</text>
                    </view>
                    <view class="text-[10px] text-[#7D8498]">{{ p.cat }} · ¥{{ p.price }}</view>
                  </view>
                  <template v-if="!p.skus || p.skus.length <= 1">
                    <view
                      v-if="currentPickerGroup && (currentPickerGroup.groupType === 2 || currentPickerGroup.groupType === 3)"
                      class="as-btn px-3 py-1 rounded-full text-[11px] shrink-0"
                      :class="pickerItemInGroup(p, null) ? 'btn-silver font-semibold' : 'btn-dark text-[#CFD6E6]'"
                      @click="toggleSwapPickerItem(p, null)"
                    >{{ pickerItemInGroup(p, null) ? '已加入' : '加入' }}</view>
                    <view v-else class="flex items-center gap-1.5 shrink-0">
                      <view class="sds-step-btn" @click="stepPickerItem(p, null, -1)">−</view>
                      <text class="font-mono-num text-xs w-5 text-center" :class="pickerItemInGroup(p, null) ? 'text-white font-semibold' : 'text-[#6A6E80]'">{{ pickerItemQty(p, null) }}</text>
                      <view class="sds-step-btn" @click="stepPickerItem(p, null, 1)">+</view>
                    </view>
                  </template>
                </view>
                <view v-if="p.skus && p.skus.length > 1" class="space-y-1.5 pt-2">
                  <view
                    v-for="sk in p.skus"
                    :key="sk.id || sk.name"
                    class="flex items-center justify-between gap-2 px-2 py-1 rounded-lg"
                    style="background:rgba(255,255,255,0.03);"
                  >
                    <text class="text-[11px] text-[#CFD6E6] truncate">{{ sk.name }} · ¥{{ sk.price }}{{ sk.soldOut ? '·沽清' : '' }}</text>
                    <view
                      v-if="currentPickerGroup && (currentPickerGroup.groupType === 2 || currentPickerGroup.groupType === 3)"
                      class="as-btn px-2.5 py-0.5 rounded-full text-[10.5px] shrink-0"
                      :class="pickerItemInGroup(p, sk) ? 'btn-silver font-semibold' : 'btn-dark text-[#CFD6E6]'"
                      @click="toggleSwapPickerItem(p, sk)"
                    >{{ pickerItemInGroup(p, sk) ? '已加入' : '加入' }}</view>
                    <view v-else class="flex items-center gap-1.5 shrink-0">
                      <view class="sds-step-btn" @click="stepPickerItem(p, sk, -1)">−</view>
                      <text class="font-mono-num text-xs w-5 text-center" :class="pickerItemInGroup(p, sk) ? 'text-white font-semibold' : 'text-[#6A6E80]'">{{ pickerItemQty(p, sk) }}</text>
                      <view class="sds-step-btn" @click="stepPickerItem(p, sk, 1)">+</view>
                    </view>
                  </view>
                </view>
              </view>
            </view>
          </scroll-view>
        </view>
        <!-- 1.1.3 #6：更大更醒目的底部「完成选品」主按钮 -->
        <view class="sds-foot k64-safe-b">
          <view
            class="as-btn w-full py-3.5 rounded-full btn-vapor text-sm font-semibold text-center"
            data-qa="shop-combo-picker-done"
            @click="closeComboPicker()"
          >完成选品{{ currentPickerGroup ? '（已选 ' + currentPickerGroup.items.length + ' 项）' : '' }}</view>
        </view>
      </view>
    </view>
  </view>
</template>

<style scoped>
.sds-sheet {
  border-radius: 26px 26px 0 0;
  background: #0F0F15;
  border-top: 0.5px solid rgba(255, 255, 255, 0.12);
  display: flex;
  flex-direction: column;
  height: 84vh;
  overflow: hidden;
}
.sds-head {
  padding: 16px 18px 12px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  border-bottom: 0.5px solid rgba(255, 255, 255, 0.07);
  flex-shrink: 0;
}
.sds-scroll {
  flex: 1;
  height: 0;
  min-height: 0;
  max-height: 70vh;
}
.sds-body {
  padding: 14px 18px 18px;
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.sds-block {
  display: flex;
  flex-direction: column;
  gap: 7px;
}
.sds-lbl {
  font-size: 11px;
  color: #8E95A8;
  font-weight: 500;
}
.sds-req {
  color: #E06478;
}
.sds-inp {
  width: 100%;
  height: 40px;
  padding: 0 12px;
  border-radius: 12px;
  background: #08080C;
  border: 0.5px solid rgba(255, 255, 255, 0.10);
  font-size: 13px;
  color: #F4F6FA;
  box-sizing: border-box;
}
.sds-inp-sm {
  height: 34px;
  padding: 0 10px;
  border-radius: 10px;
  background: #08080C;
  border: 0.5px solid rgba(255, 255, 255, 0.10);
  font-size: 12px;
  color: #F4F6FA;
  box-sizing: border-box;
}
.sds-chip {
  padding: 6px 12px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.05);
  border: 0.5px solid rgba(255, 255, 255, 0.10);
  color: #CFD6E6;
  font-size: 11px;
}
.sds-chip-on {
  background: rgba(207, 214, 230, 0.18);
  border-color: rgba(229, 232, 240, 0.52);
  color: #FFFFFF;
  font-weight: 600;
}
.sds-seg {
  padding: 8px 6px;
  border-radius: 12px;
  background: rgba(255, 255, 255, 0.045);
  border: 0.5px solid rgba(255, 255, 255, 0.09);
  color: #B4BACB;
  font-size: 11.5px;
  text-align: center;
}
.sds-seg-on {
  background: rgba(207, 214, 230, 0.18);
  border-color: rgba(229, 232, 240, 0.50);
  color: #FFFFFF;
  font-weight: 600;
}
.sds-add-sku {
  padding: 4px 10px;
  border-radius: 999px;
  background: rgba(196, 37, 61, 0.20);
  border: 0.5px solid rgba(224, 100, 120, 0.45);
  color: #FFF5F7;
  font-size: 10.5px;
  font-weight: 500;
}
.sds-sku-card {
  padding: 10px;
  border-radius: 14px;
  background: rgba(255, 255, 255, 0.035);
  border: 0.5px solid rgba(255, 255, 255, 0.08);
}
.sds-mini-tag {
  padding: 3px 8px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.05);
  border: 0.5px solid rgba(255, 255, 255, 0.09);
  color: #9DA4B8;
  font-size: 10px;
}
.sds-mini-tag-on {
  background: rgba(207, 214, 230, 0.18);
  border-color: rgba(229, 232, 240, 0.45);
  color: #FFFFFF;
}
.sds-mini-tag-red {
  background: rgba(196, 37, 61, 0.22);
  border-color: rgba(224, 100, 120, 0.52);
  color: #FFF5F7;
}
.sds-del-txt {
  font-size: 10.5px;
  color: #E06478;
  padding: 2px 6px;
}
.sds-photo-item {
  position: relative;
  width: 58px;
  height: 58px;
  border-radius: 12px;
  overflow: hidden;
  border: 0.5px solid rgba(255, 255, 255, 0.12);
  background: #08080C;
}
.sds-photo-img {
  width: 100%;
  height: 100%;
  display: block;
}
.sds-photo-del {
  position: absolute;
  top: 2px;
  right: 2px;
  width: 16px;
  height: 16px;
  border-radius: 50%;
  background: rgba(0, 0, 0, 0.72);
  color: #FFFFFF;
  font-size: 9px;
  display: flex;
  align-items: center;
  justify-content: center;
}
.sds-photo-cover {
  position: absolute;
  left: 0;
  right: 0;
  bottom: 0;
  background: rgba(0, 0, 0, 0.65);
  color: #E5E8F0;
  font-size: 9px;
  text-align: center;
  padding: 1px 0;
}
.sds-photo-add {
  width: 58px;
  height: 58px;
  border-radius: 12px;
  border: 0.5px dashed rgba(255, 255, 255, 0.22);
  background: rgba(255, 255, 255, 0.03);
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
}
.sds-drawer {
  border-radius: 16px;
  background: rgba(255, 255, 255, 0.03);
  border: 0.5px solid rgba(255, 255, 255, 0.08);
  overflow: hidden;
}
.sds-drawer-head {
  padding: 12px 14px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}
.sds-drawer-body {
  padding: 0 14px 14px;
  display: flex;
  flex-direction: column;
  gap: 10px;
  border-top: 0.5px solid rgba(255, 255, 255, 0.06);
  padding-top: 12px;
}
.sds-switch-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}
.sds-tog {
  padding: 5px 12px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.06);
  border: 0.5px solid rgba(255, 255, 255, 0.10);
  color: #8E95A8;
  font-size: 11px;
  flex-shrink: 0;
}
.sds-tog-on {
  background: rgba(207, 214, 230, 0.20);
  border-color: rgba(229, 232, 240, 0.50);
  color: #FFFFFF;
  font-weight: 600;
}
.sds-foot {
  padding: 12px 18px 16px;
  border-top: 0.5px solid rgba(255, 255, 255, 0.07);
  flex-shrink: 0;
}
.sds-combo-empty {
  padding: 14px 12px;
  border-radius: 14px;
  background: rgba(255, 255, 255, 0.025);
  border: 0.5px dashed rgba(255, 255, 255, 0.14);
  font-size: 11px;
  color: #7D8498;
  text-align: center;
}
.sds-combo-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 7px 9px;
  border-radius: 10px;
  background: rgba(8, 8, 12, 0.7);
  border: 0.5px solid rgba(255, 255, 255, 0.06);
}
.sds-step-btn {
  width: 24px;
  height: 24px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.08);
  color: #F4F6FA;
  font-size: 13px;
  display: flex;
  align-items: center;
  justify-content: center;
}
.sds-warn-card {
  padding: 10px 12px;
  border-radius: 14px;
  background: rgba(196, 37, 61, 0.12);
  border: 0.5px solid rgba(224, 100, 120, 0.42);
}
.sds-quick-hint {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 7px 10px;
  border-radius: 11px;
  background: rgba(207, 214, 230, 0.08);
  border: 0.5px solid rgba(229, 232, 240, 0.20);
}
.sds-quick-hint-txt {
  font-size: 10.5px;
  color: #CFD6E6;
  flex: 1;
  min-width: 0;
}
.sds-quick-hint-btn {
  padding: 3px 9px;
  border-radius: 999px;
  background: rgba(196, 37, 61, 0.18);
  border: 0.5px solid rgba(224, 100, 120, 0.45);
  color: #FF9EB0;
  font-size: 10px;
  font-weight: 500;
  flex-shrink: 0;
  white-space: nowrap;
}
</style>
