<script setup lang="ts">
defineOptions({ options: { virtualHost: true } })
// 1.0.6 #9 会员列表（等级/余额/本金/赠金/积分/停启用/调积分/改等级价）+ 会员等级规则 V0-V9
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { state as coreState, fmt, showToast, openOverlay } from '../../v62/core'
import { closeShopScreen, openSubShopScreen } from '../../v62/shopBridge'
import {
  live,
  shopCanModule,
  shopCanPromo,
  shopIsOwner,
  loadShopMembers,
  shopSaveMemberLevels,
  shopDeleteMemberLevel,
  shopUpdateMemberCard,
  shopAdjustMemberPoints,
  shopCreateMember,
  shopTopupMemberCard,
  shopManualConsumeMember,
} from '../shopLive'
import * as Api from '@/api/bar'
import { yuan } from '../../v62/live/shared'

const state = coreState as any
const shop = computed<any>(() => state.shop || {})
const isAdmin = computed(() => shopCanModule('member_card'))
const canIssueCoupon = computed(() => shopCanModule('member_coupon'))
const isOwner = computed(() => shopIsOwner())
const canPromo = computed(() => shopCanPromo())

// 1.0.9 #22：会员列表去掉等级管理页签；仅从工作台「会员等级设置」入口进入时展示等级规则
const isLevelsMode = computed<boolean>(() => state._shopMembersTab === 'levels')
const searchQ = ref('')
const members = computed<any[]>(() => shop.value.members || [])
const levels = computed<any[]>(() => shop.value.memberLevels || [])
// 1.6.0 #14：门店打折类活动折扣（type === 1）供会员等级「方案折扣」勾选
const discountPromos = computed<any[]>(() =>
  (shop.value.promos || []).filter((p: any) => Number(p.type) === 1),
)

function promoRateLabel(rate?: number | null): string {
  const r = Number(rate || 100)
  if (!Number.isFinite(r) || r >= 100) return '不打折'
  return (r % 10 === 0 ? String(r / 10) : (r / 10).toFixed(1)) + '折'
}

function promoScopeTag(p: any): string {
  const cLen = Array.isArray(p.categoryIds) ? p.categoryIds.length : 0
  const pLen = Array.isArray(p.productIds) ? p.productIds.length : 0
  if (pLen > 0 && cLen > 0) return `${cLen}类+${pLen}品`
  if (pLen > 0) return `指定${pLen}品`
  if (cLen > 0) return `指定${cLen}类`
  return '全单单点'
}

function levelBadgeText(c: any): string {
  const code = String(c.levelCode || 'V0').toUpperCase()
  const lv = levels.value.find((x: any) => String(x.levelCode || '').toUpperCase() === code)
  const priceText = c.priceType === 1 ? '会员价' : '零售价'
  if (lv && Number(lv.discountMode) === 1) {
    if (!lv.discountPromoName) return `${priceText} · 方案已删除`
    const rText = lv.discountPromoRate ? promoRateLabel(lv.discountPromoRate) : ''
    const offTag = lv.discountPromoEnabled === false ? '(已停用)' : ''
    return `${priceText} · ${lv.discountPromoName}${rText ? '(' + rText + ')' : ''}${offTag}`
  }
  return `${priceText}${c.discountRate && c.discountRate < 100 ? ' · ' + promoRateLabel(c.discountRate) : ''}`
}

function findLevelByCode(code: string) {
  const norm = String(code || 'V0').toUpperCase()
  return levels.value.find((x: any) => String(x.levelCode || '').toUpperCase() === norm) || null
}

// 1.0.9 #22 & 1.0.10 昨日-24 新增会员弹层（支持选填卡号）
const createOpen = ref(false)
const createPhone = ref('')
const createName = ref('')
const createCardNo = ref('')
const createLevel = ref('V0')
const createPriceType = ref<number>(0)
const createDiscount = ref<string>('100')

// 选中一位会员进行编辑 / 充值 / 消费扣减余额
const activeCard = ref<any>(null)
const topupPrincipal = ref<string>('')
const topupGift = ref<string>('')
const topupMethod = ref<number>(3) // 默认 3 现金；1 微信；2 支付宝；90 自定义
const topupPayMethodId = ref<number | undefined>(undefined)
const topupMethods = ref<{ key: string; id?: number; legacyMethod: number; label: string }[]>([
  { key: 'cash', legacyMethod: 3, label: '现金' },
  { key: 'wx', legacyMethod: 1, label: '微信' },
  { key: 'ali', legacyMethod: 2, label: '支付宝' },
])
function pickTopupMethod(m: { key: string; id?: number; legacyMethod: number; label: string }) {
  topupMethod.value = m.legacyMethod
  topupPayMethodId.value = m.id
}
async function loadTopupPayMethods() {
  if (!live.on) return
  try {
    const pms = await Api.getPayMethods('pos_topup')
    if (Array.isArray(pms)) {
      topupMethods.value = pms.map((pm) => ({
        key: pm.builtin ? pm.code : ('pm_' + pm.id),
        id: pm.id,
        legacyMethod: pm.legacyMethod,
        label: pm.name,
      }))
      if (topupMethods.value.length) {
        const cur = topupMethods.value.find((x) => (topupPayMethodId.value ? x.id === topupPayMethodId.value : x.legacyMethod === topupMethod.value)) || topupMethods.value[0]
        pickTopupMethod(cur)
      } else {
        topupPayMethodId.value = undefined
        topupMethod.value = 0
      }
    }
  } catch (_) {}
}
const consumeAmount = ref<string>('')
const consumeReason = ref<string>('')
const consumeAsk = ref(false)
const editName = ref('')
const editPhone = ref('')
const editLevel = ref('V0')
const editPriceType = ref<number>(0)
const editDiscount = ref<string>('100')
const pointsDelta = ref<string>('')
const pointsReason = ref<string>('')
const disableAsk = ref(false)
// 1.0.7 #9b 单人完整交易流水（充值 / 消费 / 退款 / 撤充 / 积分）
const txnsOpen = ref(false)
const txnsLoading = ref(false)
const txnsErr = ref('')
const cardTxns = ref<any[]>([])
let txnsSeq = 0
const levelChoices = computed<any[]>(() =>
  levels.value.length ? levels.value : [{ levelCode: 'V0', priceType: 0, discountRate: 100 }, { levelCode: 'V1', priceType: 0, discountRate: 100 }, { levelCode: 'V2', priceType: 0, discountRate: 100 }, { levelCode: 'V3', priceType: 0, discountRate: 100 }],
)
const editLevelObj = computed<any>(() => findLevelByCode(editLevel.value))
const createLevelObj = computed<any>(() => findLevelByCode(createLevel.value))
const editLevelUsesScheme = computed<boolean>(() => !!(editLevelObj.value && Number(editLevelObj.value.discountMode) === 1))
const createLevelUsesScheme = computed<boolean>(() => !!(createLevelObj.value && Number(createLevelObj.value.discountMode) === 1))

function selectCardLevel(lv: any) {
  editLevel.value = lv.levelCode
  if (lv.priceType != null) editPriceType.value = lv.priceType === 1 ? 1 : 0
  if (Number(lv.discountMode) === 1) {
    editDiscount.value = '100'
  } else if (lv.discountRate != null) {
    editDiscount.value = String(lv.discountRate)
  }
}

// 等级规则草稿（支持 V0-V9；Helium P1-1 + Carbon P0-5：用 hasRestoredDraft 保护跨屏新增活动返回后不被异步 loadShopMembers 冲掉草稿）
const levelDrafts = ref<any[]>([])
let hasRestoredDraft = false
let jumpingToPromo = false
function mapLevelDraft(lv: any) {
  return {
    ...lv,
    discountMode: Number(lv.discountMode) === 1 ? 1 : 0,
    discountPromoId: lv.discountPromoId != null ? Number(lv.discountPromoId) : null,
    deductMode: lv.deductMode != null ? Number(lv.deductMode) : 1,
    thresholdStr: String(lv.upgradeThreshold != null ? lv.upgradeThreshold : 0),
    discountStr: Number(lv.discountMode) === 1 ? '100' : String(lv.discountRate != null ? lv.discountRate : 100),
  }
}
function applyCachedDraftsIfAny(): boolean {
  const cached = state._memberLevelDraftsCache
  if (!Array.isArray(cached) || !cached.length) return false
  const restored = cached.map((x: any) => ({ ...x }))
  const createdPromoId = Number(state._lastCreatedPromoId || 0)
  const targetCode = String(state._promoPickTargetLevelCode || '').toUpperCase()
  if (createdPromoId > 0 && targetCode) {
    const hit = restored.find((x: any) => String(x.levelCode || '').toUpperCase() === targetCode)
    if (hit) {
      hit.discountMode = 1
      hit.discountPromoId = createdPromoId
      hit.discountStr = '100'
    }
  }
  state._memberLevelDraftsCache = null
  state._lastCreatedPromoId = 0
  state._promoPickTargetLevelCode = ''
  hasRestoredDraft = true
  levelDrafts.value = restored
  return true
}
watch(
  () => levels.value,
  (list) => {
    if (applyCachedDraftsIfAny()) return
    if (hasRestoredDraft) return
    levelDrafts.value = (list || []).map(mapLevelDraft)
  },
  { immediate: true },
)

onMounted(() => {
  applyCachedDraftsIfAny()
  loadShopMembers()
})

onUnmounted(() => {
  if (!jumpingToPromo) {
    state._memberLevelDraftsCache = null
    state._promoPickTargetLevelCode = ''
    state._lastCreatedPromoId = 0
  }
})

function setLevelDiscountMode(lv: any, mode: 0 | 1) {
  if (!isOwner.value) return
  lv.discountMode = mode
  if (mode === 0) {
    lv.discountPromoId = null
    if (!lv.discountStr || Number(lv.discountStr) < 10 || Number(lv.discountStr) > 100) {
      lv.discountStr = '100'
    }
  } else {
    lv.discountStr = '100'
    // 1.6.0 Boss 决策 5：切换到方案折扣时若暂无活动折扣，清晰提示去新增活动折扣
    if (!canPromo.value) {
      showToast('门店暂未开启活动折扣模块，请先开通后再配置方案折扣', true)
    } else if (!discountPromos.value.length) {
      showToast('门店暂无活动折扣，请点击「新增活动折扣」先添加', true)
    }
  }
}

function goAddPromoForLevel(lv: any) {
  if (!isOwner.value) return
  if (!canPromo.value) {
    showToast('请先在门店模块中开通或启用活动折扣功能', true)
    return
  }
  jumpingToPromo = true
  state._memberLevelDraftsCache = levelDrafts.value.map((x: any) => ({ ...x }))
  state._promoPickTargetLevelCode = String(lv.levelCode || '').toUpperCase()
  state._promoAutoOpenCreate = true
  state._promoReturnAfterCreate = true
  state._lastCreatedPromoId = 0
  openSubShopScreen('shop_promos', () => () => {
    jumpingToPromo = false
    state._memberLevelDraftsCache = null
    state._promoPickTargetLevelCode = ''
    state._promoAutoOpenCreate = false
    state._promoReturnAfterCreate = false
  })
}

const val = (e: any) => String((e && e.detail && e.detail.value) || '')

async function doSearch() {
  await loadShopMembers(searchQ.value.trim())
}

function openCreateModal() {
  if (!isAdmin.value) return
  createPhone.value = ''
  createName.value = ''
  createCardNo.value = ''
  const firstLv = levelChoices.value[0]
  createLevel.value = (firstLv && firstLv.levelCode) || 'V0'
  createPriceType.value = (firstLv && firstLv.priceType === 1) ? 1 : 0
  createDiscount.value = (firstLv && Number(firstLv.discountMode) === 1)
    ? '100'
    : String((firstLv && firstLv.discountRate != null) ? firstLv.discountRate : 100)
  createOpen.value = true
}

function openIssueCoupon(c: any) {
  if (!canIssueCoupon.value) return
  if (c && c.status === 1) return showToast('该会员卡已停用，请先启用再发券', true)
  openOverlay('MemberIssueCouponModal', { card: c })
}

function selectCreateLevel(lv: any) {
  createLevel.value = lv.levelCode
  if (lv.priceType != null) createPriceType.value = lv.priceType === 1 ? 1 : 0
  if (Number(lv.discountMode) === 1) {
    createDiscount.value = '100'
  } else if (lv.discountRate != null) {
    createDiscount.value = String(lv.discountRate)
  }
}

async function commitCreateMember() {
  if (live.busy) return
  const ph = createPhone.value.trim()
  if (!/^1\d{10}$/.test(ph)) return showToast('请输入完整的 11 位手机号', true)
  const rawDisc = Number(createDiscount.value)
  if (!Number.isFinite(rawDisc) || !Number.isInteger(rawDisc) || rawDisc < 10 || rawDisc > 100) {
    return showToast('折扣须填 10~100 整数（如 8.5 折请填 85）', true)
  }
  const ok = await shopCreateMember(
    {
      phone: ph,
      name: createName.value.trim() || undefined,
      cardNo: createCardNo.value.trim() || undefined,
      levelCode: createLevel.value,
      priceType: createPriceType.value,
      discountRate: rawDisc,
    },
    searchQ.value.trim(),
  )
  if (ok) createOpen.value = false
}

function openCardEdit(c: any) {
  if (!isAdmin.value) return
  activeCard.value = c
  topupPrincipal.value = ''
  topupGift.value = ''
  topupMethod.value = 3
  topupPayMethodId.value = undefined
  loadTopupPayMethods()
  consumeAmount.value = ''
  consumeReason.value = ''
  consumeAsk.value = false
  editName.value = c.name || ''
  editPhone.value = (c.phone && /^1\d{10}$/.test(c.phone)) ? c.phone : ''
  editLevel.value = c.levelCode || 'V0'
  editPriceType.value = c.priceType === 1 ? 1 : 0
  editDiscount.value = String(c.discountRate != null ? c.discountRate : 100)
  pointsDelta.value = ''
  pointsReason.value = ''
  disableAsk.value = false
  txnsOpen.value = false
  txnsLoading.value = false
  txnsErr.value = ''
  cardTxns.value = []
  txnsSeq++
}

async function loadCardTxns(cardId: number) {
  if (!live.on) return
  const seq = ++txnsSeq
  txnsLoading.value = true
  txnsErr.value = ''
  try {
    const list = await Api.getMemberTxns(cardId)
    if (seq !== txnsSeq || !activeCard.value || activeCard.value.id !== cardId) return
    cardTxns.value = Array.isArray(list) ? list : []
  } catch (e: any) {
    if (seq !== txnsSeq || !activeCard.value || activeCard.value.id !== cardId) return
    txnsErr.value = (e && e.message) || '暂无权限查看流水或网络异常'
    cardTxns.value = []
  } finally {
    if (seq === txnsSeq) txnsLoading.value = false
  }
}

function toggleCardTxns() {
  if (!activeCard.value) return
  txnsOpen.value = !txnsOpen.value
  if (txnsOpen.value) loadCardTxns(activeCard.value.id)
}

function txnTypeText(t: number): string {
  if (t === 1) return '充值'
  if (t === 2) return '消费'
  if (t === 3) return '退回卡'
  if (t === 4) return '撤回充值'
  if (t === 5) return '积分调整'
  return '记录'
}

function fmtTxnTime(ms?: number | null): string {
  if (!ms) return ''
  const d = new Date(ms)
  if (Number.isNaN(d.getTime())) return ''
  const p = (n: number) => String(n).padStart(2, '0')
  return `${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`
}

function txnDeltaText(tx: any): string {
  if (tx.type === 5) {
    const pd = Number(tx.pointsDelta || 0)
    return (pd >= 0 ? '+' : '') + pd + ' 积分'
  }
  if (tx.amountMasked) return '--'
  const totalFen = Number(tx.principalDelta || 0) + Number(tx.giftDelta || 0)
  const sign = totalFen > 0 ? '+' : (totalFen < 0 ? '-' : '')
  const base = sign + fmt(yuan(Math.abs(totalFen)))
  const pd = Number(tx.pointsDelta || 0)
  return pd ? `${base} · ${pd > 0 ? '+' : ''}${pd}分` : base
}

function txnSubText(tx: any): string {
  const parts: string[] = []
  if (tx.type !== 5) {
    const p = Number(tx.principalDelta || 0)
    const g = Number(tx.giftDelta || 0)
    if (p) parts.push(`本金${p > 0 ? '+' : '-'}${fmt(yuan(Math.abs(p)))}`)
    if (g) parts.push(`赠金${g > 0 ? '+' : '-'}${fmt(yuan(Math.abs(g)))}`)
  }
  if (tx.tableNo) parts.push(tx.tableNo + '桌')
  if (tx.who) parts.push(tx.who)
  if (tx.note) parts.push(tx.note)
  if (tx.undone) parts.push('已撤销')
  return parts.join(' · ')
}

function phoneText(c: any) {
  if (isOwner.value && c.phone && c.phone.length === 11) return c.phone
  return c.phoneTail ? '尾号 ' + c.phoneTail : (c.phone || '—')
}

async function saveCardMeta() {
  if (!activeCard.value || live.busy) return
  const nm = editName.value.trim()
  if (!nm) return showToast('会员姓名不能为空', true)
  const ph = editPhone.value.trim()
  const origPh = (activeCard.value.phone && /^1\d{10}$/.test(activeCard.value.phone)) ? activeCard.value.phone : ''
  if (ph && !/^1\d{10}$/.test(ph)) {
    return showToast('修改手机号须填写完整 11 位手机号', true)
  }
  const rawDisc = Number(editDiscount.value)
  if (!Number.isFinite(rawDisc) || !Number.isInteger(rawDisc) || rawDisc < 10 || rawDisc > 100) {
    return showToast('折扣率须填 10~100 整数（100 表示无折扣）', true)
  }
  const ok = await shopUpdateMemberCard(
    {
      cardId: activeCard.value.id,
      name: nm,
      phone: ph && ph !== origPh ? ph : undefined,
      levelCode: editLevel.value,
      priceType: editPriceType.value,
      discountRate: rawDisc,
    },
    searchQ.value.trim(),
  )
  if (ok) activeCard.value = null
}

async function toggleCardStatus() {
  if (!activeCard.value || live.busy) return
  const nextStatus = activeCard.value.status === 1 ? 0 : 1
  if (nextStatus === 1 && !disableAsk.value) {
    disableAsk.value = true
    return
  }
  const ok = await shopUpdateMemberCard(
    { cardId: activeCard.value.id, status: nextStatus },
    searchQ.value.trim(),
  )
  if (ok) { disableAsk.value = false; activeCard.value = null }
}

async function commitPoints(sign: number) {
  if (!activeCard.value || live.busy) return
  const cardId = activeCard.value.id
  const raw = Math.abs(Math.round(Number(pointsDelta.value) || 0))
  if (!raw) return showToast('请输入大于 0 的积分数值', true)
  const ok = await shopAdjustMemberPoints(
    { cardId, delta: sign * raw, reason: pointsReason.value.trim() || undefined },
    searchQ.value.trim(),
  )
  if (ok) {
    pointsDelta.value = ''
    pointsReason.value = ''
    if (activeCard.value && activeCard.value.id === cardId) {
      const updated = members.value.find((x: any) => x.id === cardId)
      activeCard.value = updated || null
      if (txnsOpen.value && activeCard.value) loadCardTxns(cardId)
    }
  }
}

async function commitTopup() {
  if (!activeCard.value || live.busy) return
  if (live.on && !topupMethods.value.length) return showToast('当前未开启任何会员充值收款方式，请先在支付方式中开启', true)
  if (activeCard.value.status === 1) return showToast('该会员卡已停用，请先恢复启用', true)
  const cardId = activeCard.value.id
  const p = Number(topupPrincipal.value)
  const g = topupGift.value.trim() ? Number(topupGift.value) : 0
  if (!Number.isFinite(p) || p < 1) return showToast('充值本金至少 1 元', true)
  if (!Number.isFinite(g) || g < 0) return showToast('赠送金额不能为负数', true)
  const ok = await shopTopupMemberCard(
    { cardId, principalYuan: p, giftYuan: g, payMethod: topupMethod.value, payMethodId: topupPayMethodId.value },
    searchQ.value.trim(),
  )
  if (ok) {
    topupPrincipal.value = ''
    topupGift.value = ''
    if (activeCard.value && activeCard.value.id === cardId) {
      const updated = members.value.find((x: any) => x.id === cardId)
      if (updated) activeCard.value = updated
      if (txnsOpen.value) loadCardTxns(cardId)
    }
  }
}

async function commitManualConsume() {
  if (!activeCard.value || live.busy) return
  if (activeCard.value.status === 1) return showToast('该会员卡已停用，无法扣减余额', true)
  const cardId = activeCard.value.id
  const amt = Number(consumeAmount.value)
  if (!Number.isFinite(amt) || amt <= 0) return showToast('请输入大于 0 的扣减金额', true)
  if (amt > Number(activeCard.value.balance || 0) + 0.001) {
    return showToast(`余额不足，当前仅剩 ${fmt(activeCard.value.balance)}`, true)
  }
  if (!consumeAsk.value) {
    consumeAsk.value = true
    return
  }
  const ok = await shopManualConsumeMember(
    { cardId, amountYuan: amt, reason: consumeReason.value.trim() || undefined },
    searchQ.value.trim(),
  )
  if (ok) {
    consumeAmount.value = ''
    consumeReason.value = ''
    consumeAsk.value = false
    if (activeCard.value && activeCard.value.id === cardId) {
      const updated = members.value.find((x: any) => x.id === cardId)
      if (updated) activeCard.value = updated
      if (txnsOpen.value) loadCardTxns(cardId)
    }
  }
}

const nextLevelCode = computed<string>(() => {
  const used = new Set(levelDrafts.value.map((x: any) => String(x.levelCode || '').toUpperCase()))
  for (let i = 0; i <= 9; i++) {
    if (!used.has('V' + i)) return 'V' + i
  }
  return 'V' + levelDrafts.value.length
})

function addNextLevel() {
  if (levelDrafts.value.length >= 10) return showToast('最多支持 V0 到 V9 共 10 个等级', true)
  const code = nextLevelCode.value
  const nextIdx = Number(code.slice(1)) || levelDrafts.value.length
  levelDrafts.value.push({
    levelCode: code,
    name: code + ' 会员',
    sort: nextIdx,
    upgradeMode: 1,
    upgradeThreshold: nextIdx * 1000,
    thresholdStr: String(nextIdx * 1000),
    priceType: 0,
    discountRate: 100,
    discountStr: '100',
    discountMode: 0,
    discountPromoId: null,
    deductMode: 1,
    enabled: true,
  })
}

function removeLevel(lv: any, idx: number) {
  if (!isOwner.value || live.busy) return
  if (String(lv.levelCode || '').toUpperCase() === 'V0') {
    return showToast('V0 为默认基础等级不可删除', true)
  }
  if (!lv.id) {
    levelDrafts.value.splice(idx, 1)
    return
  }
  uni.showModal({
    title: '删除会员等级',
    content: `确认删除等级「${lv.levelCode} · ${lv.name || lv.levelCode}」？若仍有会员处于该等级系统将拦截删除。`,
    confirmText: '确认删除',
    success: async (res) => {
      if (res.confirm) {
        hasRestoredDraft = true
        const ok = await shopDeleteMemberLevel(lv.levelCode)
        if (ok) {
          levelDrafts.value = levelDrafts.value.filter((x: any) => String(x.levelCode || '').toUpperCase() !== String(lv.levelCode || '').toUpperCase())
        }
      }
    },
  })
}

async function saveLevels() {
  if (!isOwner.value || live.busy) return
  for (const lv of levelDrafts.value) {
    const discMode = Number(lv.discountMode) === 1 ? 1 : 0
    if (discMode === 1) {
      if (!lv.discountPromoId || Number(lv.discountPromoId) <= 0) {
        return showToast(`${lv.levelCode} 已勾选方案折扣，请选择一条活动折扣或点击新增`, true)
      }
      // Carbon P2-1：仅在活动折扣模块开启且已拉到活动列表时做前端存在性拦截，避免模块关闭期间误拦修改其他等级
      if (canPromo.value && shop.value.promosReady) {
        const exists = discountPromos.value.some((p: any) => Number(p.id) === Number(lv.discountPromoId))
        if (!exists) {
          return showToast(`${lv.levelCode} 原关联的活动折扣已删除，请重新选择或新增`, true)
        }
      }
    } else {
      const d = Number(lv.discountStr)
      if (!Number.isFinite(d) || !Number.isInteger(d) || d < 10 || d > 100) {
        return showToast(`${lv.levelCode} 折扣须填 10~100 整数（如 8.5 折请填 85）`, true)
      }
    }
  }
  const payload = levelDrafts.value.map((lv: any) => {
    const discMode = Number(lv.discountMode) === 1 ? 1 : 0
    const parsedRate = Number(lv.discountStr)
    return {
      ...lv,
      upgradeThreshold: Math.max(0, Number(lv.thresholdStr) || 0),
      discountMode: discMode,
      discountRate: discMode === 0 ? parsedRate : 100,
      discountPromoId: discMode === 1 ? Number(lv.discountPromoId) : null,
      deductMode: [1, 2, 3].includes(Number(lv.deductMode)) ? Number(lv.deductMode) : 1,
    }
  })
  const ok = await shopSaveMemberLevels(payload)
  if (ok) {
    hasRestoredDraft = false
    state._memberLevelDraftsCache = null
    state._promoPickTargetLevelCode = ''
    state._lastCreatedPromoId = 0
    levelDrafts.value = (levels.value || []).map(mapLevelDraft)
  }
}

function cycleUpgradeMode(lv: any) {
  lv.upgradeMode = (Number(lv.upgradeMode || 0) + 1) % 3
}
function upgradeModeText(m: number) {
  if (m === 1) return '按累计充值'
  if (m === 2) return '按累计消费'
  return '仅手工调整'
}
function deductModeText(m: number) {
  if (m === 2) return '优先赠送'
  if (m === 3) return '按余额比例'
  return '优先本金'
}
</script>

<template>
  <view v-if="live.on" class="flex-1 flex flex-col overflow-hidden fade-in" data-qa="shop-members-view">
    <view class="k63-sub-head">
      <view class="flex items-center gap-2 min-w-0 flex-1">
        <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs shrink-0 text-center" @click="closeShopScreen()">‹</view>
        <view class="min-w-0">
          <view class="text-sm font-semibold text-[#F4F6FA] truncate">{{ isLevelsMode ? '会员等级设置' : '会员列表' }}</view>
          <view class="text-[10px] text-[#8E95A8] truncate">{{ isLevelsMode ? 'V0–V9 自动升级与价格规则' : ('共 ' + members.length + ' 位会员 · 点卡片可充值与扣减余额') }}</view>
        </view>
      </view>
      <view v-if="!isLevelsMode && isAdmin" class="as-btn px-3 py-1.5 rounded-full btn-vapor text-xs font-medium shrink-0" data-qa="member-add-btn" @click="openCreateModal()">+ 新增会员</view>
    </view>

    <!-- 会员列表（1.0.9 #22 去掉等级管理页签） -->
    <template v-if="!isLevelsMode">
      <view class="px-[18px] pb-2.5 shrink-0 flex items-center gap-2">
        <input :value="searchQ" placeholder="搜会员姓名或手机号..." placeholder-style="color:#6A6E80" class="flex-1 px-3.5 py-2 rounded-xl bg-[#08080C] border border-white/[0.1] text-xs text-[#F3F4F8]" @input="searchQ = val($event)" @confirm="doSearch()" />
        <view class="as-btn px-3.5 py-2 rounded-xl btn-silver text-xs shrink-0 text-center" @click="doSearch()">查询</view>
      </view>

      <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="height:0;min-height:0;">
        <view class="px-[18px] pb-8 space-y-2.5">
          <view v-if="!members.length" class="k63-sm-card py-10 text-center text-xs text-[#7D8498]">暂无匹配会员记录</view>
          <view v-for="c in members" :key="c.id" class="k63-sm-card space-y-2" @click="openCardEdit(c)">
            <view class="flex items-center justify-between gap-2">
              <view class="flex items-center gap-2 min-w-0">
                <text class="px-2 py-0.5 rounded-full text-[10px] font-mono-num font-semibold bg-white/[0.1] text-[#E5E8F0] shrink-0">{{ c.levelCode || 'V0' }}</text>
                <text class="text-[13px] font-medium text-[#F4F6FA] truncate">{{ c.name || '未填姓名' }}</text>
                <text class="text-[11px] font-mono-num text-[#8E95A8] shrink-0">{{ phoneText(c) }}</text>
              </view>
              <view class="flex items-center gap-1.5 shrink-0">
                <text v-if="c.status === 1" class="px-2 py-0.5 rounded-full text-[9.5px] bg-[#C4253D]/20 text-[#E5687D]">已停用</text>
                <template v-else>
                  <text class="text-[10px] text-[#CFD6E6]">{{ levelBadgeText(c) }}</text>
                  <view v-if="canIssueCoupon" class="as-btn px-2.5 py-1 rounded-full btn-vapor text-[10px] font-medium shrink-0" :data-qa="'member-issue-btn-' + c.id" @click.stop="openIssueCoupon(c)">发券</view>
                </template>
              </view>
            </view>
            <view v-if="c.cardNo" class="text-[10px] font-mono-num text-[#7D8498]">卡号 {{ c.cardNo }}</view>
            <view class="grid grid-cols-4 gap-1.5 pt-1.5 border-t border-white/[0.05]">
              <view>
                <view class="text-[9.5px] text-[#7D8498]">总余额</view>
                <view class="font-mono-num text-xs font-semibold text-[#F4F6FA]">{{ fmt(c.balance) }}</view>
              </view>
              <view>
                <view class="text-[9.5px] text-[#7D8498]">本金余额</view>
                <view class="font-mono-num text-xs text-[#CFD6E6]">{{ fmt(c.principal) }}</view>
              </view>
              <view>
                <view class="text-[9.5px] text-[#7D8498]">赠送余额</view>
                <view class="font-mono-num text-xs k63-c-peach">{{ fmt(c.gift) }}</view>
              </view>
              <view>
                <view class="text-[9.5px] text-[#7D8498]">积分余额</view>
                <view class="font-mono-num text-xs text-[#E5E8F0]">{{ c.points || 0 }}</view>
              </view>
            </view>
          </view>
        </view>
      </scroll-view>
    </template>

    <!-- Tab 2: 等级规则 V0-V9 -->
    <template v-else>
      <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="height:0;min-height:0;">
        <view class="px-[18px] pb-8 space-y-2.5">
          <view class="px-3 py-2 rounded-xl bg-white/[0.04] border border-white/[0.08] text-[10.5px] text-[#9DA4B8]">
            会员达到升级门槛自动晋级（默认零售价，高级别可设会员价与专属折扣；与限时折扣默认互斥取更优防亏本）。
          </view>
          <view v-for="(lv, idx) in levelDrafts" :key="lv.levelCode + '-' + idx" class="k63-sm-card space-y-2">
            <view class="flex items-center justify-between gap-2">
              <view class="flex items-center gap-2">
                <text class="px-2 py-0.5 rounded-full text-[11px] font-mono-num font-semibold btn-silver">{{ lv.levelCode }}</text>
                <input v-if="isOwner" :value="lv.name" :maxlength="12" style="width:112px" class="px-2 py-1 rounded-lg bg-[#08080C] border border-white/[0.08] text-xs text-[#F3F4F8]" @input="lv.name = val($event)" />
                <text v-else class="text-xs text-[#F4F6FA]">{{ lv.name }}</text>
              </view>
              <view class="flex items-center gap-1.5 shrink-0">
                <view v-if="isOwner" class="as-btn px-2.5 py-1 rounded-full text-[10px]" :class="lv.priceType === 1 ? 'btn-silver' : 'btn-dark text-[#9DA4B8]'" @click="lv.priceType = lv.priceType === 1 ? 0 : 1">{{ lv.priceType === 1 ? '享会员价' : '享零售价' }}</view>
                <text v-else class="text-[10.5px] text-[#9DA4B8]">{{ lv.priceType === 1 ? '享会员价' : '享零售价' }}</text>
                <view v-if="isOwner && lv.levelCode !== 'V0'" class="as-btn px-2 py-1 rounded-full btn-dark text-[10px] text-[#E5687D]" :data-qa="'level-del-' + lv.levelCode" @click="removeLevel(lv, idx)">删除</view>
              </view>
            </view>
            <view class="grid grid-cols-2 gap-2 pt-1 border-t border-white/[0.05]">
              <view class="space-y-1">
                <view class="text-[9.5px] text-[#7D8498]">升级条件</view>
                <view class="as-btn py-1.5 rounded-lg btn-dark text-[10.5px] text-center text-[#CFD6E6]" @click="isOwner && cycleUpgradeMode(lv)">{{ upgradeModeText(lv.upgradeMode) }}</view>
              </view>
              <view class="space-y-1">
                <view class="text-[9.5px] text-[#7D8498]">门槛（元）</view>
                <input :disabled="!isOwner || lv.upgradeMode === 0" type="digit" :value="lv.thresholdStr" class="w-full px-2 py-1.5 rounded-lg bg-[#08080C] border border-white/[0.08] font-mono-num text-xs text-[#F3F4F8]" @input="lv.thresholdStr = val($event)" />
              </view>
            </view>
            <!-- 1.6.0 #14：折扣设置独立成行（默认 100% 会员折扣率不打折，可手动勾选「方案折扣」关联活动折扣或一键新增） -->
            <view class="pt-1.5 border-t border-white/[0.05] space-y-2" :data-qa="'level-discount-row-' + lv.levelCode">
              <view class="flex items-center justify-between gap-2">
                <text class="text-[9.5px] text-[#7D8498]">折扣设置</text>
                <view v-if="isOwner" class="flex items-center gap-1.5">
                  <view
                    class="as-btn px-2.5 py-1 rounded-full text-[10px]"
                    :class="Number(lv.discountMode) !== 1 ? 'btn-silver font-semibold' : 'btn-dark text-[#9DA4B8]'"
                    :data-qa="'level-dmode-rate-' + lv.levelCode"
                    @click="setLevelDiscountMode(lv, 0)"
                  >会员折扣率</view>
                  <view
                    class="as-btn px-2.5 py-1 rounded-full text-[10px]"
                    :class="Number(lv.discountMode) === 1 ? 'btn-silver font-semibold' : 'btn-dark text-[#9DA4B8]'"
                    :data-qa="'level-dmode-promo-' + lv.levelCode"
                    @click="setLevelDiscountMode(lv, 1)"
                  >{{ Number(lv.discountMode) === 1 ? '✓ 方案折扣' : '方案折扣' }}</view>
                </view>
                <text v-else class="text-[10px] text-[#CFD6E6]">{{ Number(lv.discountMode) === 1 ? '方案折扣' : '会员折扣率' }}</text>
              </view>
              <!-- 模式 0：会员折扣率（默认 100% 不打折） -->
              <view v-if="Number(lv.discountMode) !== 1" class="flex items-center gap-2">
                <input
                  :disabled="!isOwner"
                  type="number"
                  :value="lv.discountStr"
                  placeholder="100 表示不打折"
                  placeholder-style="color:#5B6172"
                  class="flex-1 px-2.5 py-1.5 rounded-lg bg-[#08080C] border border-white/[0.08] font-mono-num text-xs text-[#F3F4F8]"
                  :data-qa="'level-rate-inp-' + lv.levelCode"
                  @input="lv.discountStr = val($event)"
                />
                <text class="text-[10.5px] font-mono-num text-[#9DA4B8] shrink-0">{{ promoRateLabel(Number(lv.discountStr)) }}</text>
              </view>
              <!-- 模式 1：方案折扣（关联活动折扣，仅方案选中商品参与） -->
              <view v-else class="space-y-1.5" :data-qa="'level-promo-picker-' + lv.levelCode">
                <!-- Carbon P2-1：非店主只读或活动模块关闭时，直接展示等级 VO 附带的方案只读摘要，不误报「暂无活动折扣」 -->
                <view v-if="!isOwner || !canPromo" class="p-2.5 rounded-xl bg-[#08080C] border border-white/[0.08] flex items-center justify-between gap-2">
                  <text class="text-[11px] text-[#CFD6E6]">
                    {{ lv.discountPromoName ? `${lv.discountPromoName}（${promoRateLabel(lv.discountPromoRate)}）${lv.discountPromoEnabled === false ? ' · 已停用' : ''}` : (lv.discountPromoId ? '原关联活动已删除' : '未选择活动折扣') }}
                  </text>
                  <text v-if="!canPromo" class="text-[9.5px] text-[#8E95A8] shrink-0">活动模块未开</text>
                </view>
                <view v-else-if="!discountPromos.length" class="p-2.5 rounded-xl bg-[#08080C] border border-[#C4253D]/35 flex items-center justify-between gap-2">
                  <text class="text-[10.5px] text-[#FF8DA3] flex-1">暂无活动折扣，请先添加活动折扣方案</text>
                  <view
                    class="as-btn px-3 py-1.5 rounded-full btn-vapor text-[10.5px] font-medium shrink-0"
                    :data-qa="'level-add-promo-' + lv.levelCode"
                    @click="goAddPromoForLevel(lv)"
                  >+ 新增活动折扣</view>
                </view>
                <template v-else>
                  <view class="flex flex-wrap gap-1.5">
                    <view
                      v-for="p in discountPromos"
                      :key="lv.levelCode + '-pr-' + p.id"
                      class="as-btn px-2.5 py-1.5 rounded-xl text-[10.5px] flex items-center gap-1"
                      :class="Number(lv.discountPromoId) === Number(p.id) ? 'btn-silver font-semibold' : 'btn-dark text-[#CFD6E6]'"
                      :data-qa="'level-pick-promo-' + lv.levelCode + '-' + p.id"
                      @click="lv.discountPromoId = p.id"
                    >
                      <text>{{ p.name }}</text>
                      <text class="font-mono-num" style="opacity:0.8;">{{ promoRateLabel(p.rate) }}</text>
                      <text class="text-[9px]" style="opacity:0.7;">· {{ promoScopeTag(p) }}</text>
                      <text v-if="!p.enabled" class="text-[9px] text-[#E5687D]">(停用)</text>
                    </view>
                    <view
                      class="as-btn px-2.5 py-1.5 rounded-xl btn-dark text-[10.5px] text-[#FF8DA3] border border-[#C4253D]/40"
                      :data-qa="'level-add-promo-' + lv.levelCode"
                      @click="goAddPromoForLevel(lv)"
                    >+ 新增</view>
                  </view>
                  <view v-if="lv.discountPromoId && !discountPromos.some((p: any) => Number(p.id) === Number(lv.discountPromoId))" class="text-[10px] text-[#FF8DA3]">
                    原关联的活动折扣已删除，请重新勾选或新增
                  </view>
                  <view v-else class="text-[9.5px] text-[#7D8498]">仅方案内选中的商品/分类参与打折，未选商品保持原价</view>
                </template>
              </view>
            </view>
            <view class="pt-1.5 border-t border-white/[0.05] space-y-1">
              <view class="text-[9.5px] text-[#7D8498]">消费扣款顺序</view>
              <view v-if="isOwner" class="grid grid-cols-3 gap-1.5">
                <view
                  v-for="opt in [{ v: 1, label: '优先本金' }, { v: 2, label: '优先赠送' }, { v: 3, label: '按余额比例' }]"
                  :key="lv.levelCode + '-dm-' + opt.v"
                  class="as-btn py-1.5 rounded-lg text-[10.5px] text-center"
                  :class="(lv.deductMode || 1) === opt.v ? 'btn-silver font-semibold' : 'btn-dark text-[#9DA4B8]'"
                  :data-qa="'level-deduct-' + lv.levelCode + '-' + opt.v"
                  @click="lv.deductMode = opt.v"
                >{{ opt.label }}</view>
              </view>
              <view v-else class="text-[11px] text-[#CFD6E6]">{{ deductModeText(lv.deductMode || 1) }}</view>
            </view>
          </view>

          <view v-if="isOwner" class="flex items-center gap-2 pt-1">
            <view v-if="levelDrafts.length < 10" class="as-btn flex-1 py-3 rounded-full btn-dark text-xs text-center" @click="addNextLevel()">+ 新增 {{ nextLevelCode }}</view>
            <view class="as-btn flex-1 py-3 rounded-full btn-vapor text-xs text-center font-medium" @click="saveLevels()">保存等级规则</view>
          </view>
        </view>
      </scroll-view>
    </template>

    <!-- 会员操作底栏弹窗（1.0.11 #7：顶部按钮切换交易流水、可改姓名手机号、紧凑单屏排布、调积分紧跟消费后） -->
    <view v-if="activeCard" class="absolute inset-0 z-30 flex flex-col justify-end">
      <view class="absolute inset-0 bg-black/80" @click="activeCard = null"></view>
      <view class="relative z-10 w-full sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-4 k63-td-tall flex flex-col overflow-hidden">
        <view class="flex items-center justify-between gap-2 shrink-0 pb-2.5">
          <view class="min-w-0 flex-1">
            <view class="text-sm font-semibold text-[#F4F6FA] truncate">{{ activeCard.name || '会员' }} · {{ phoneText(activeCard) }}</view>
            <view class="text-[10px] text-[#8E95A8] mt-0.5 truncate">余额 {{ fmt(activeCard.balance) }}（本 {{ fmt(activeCard.principal) }} / 赠 {{ fmt(activeCard.gift) }}）· 积分 {{ activeCard.points || 0 }}</view>
          </view>
          <view class="flex items-center gap-1.5 shrink-0">
            <view class="as-btn px-2.5 py-1 rounded-full text-[11px]" :class="txnsOpen ? 'btn-silver font-semibold' : 'btn-dark text-[#CFD6E6]'" data-qa="member-txns-toggle" @click="toggleCardTxns()">{{ txnsOpen ? '返回操作' : '交易流水' }}</view>
            <view class="as-btn-c w-7 h-7 rounded-full btn-dark text-xs text-center" @click="activeCard = null">✕</view>
          </view>
        </view>

        <!-- 顶部切「交易流水」后，下方整块切换为流水展示 -->
        <scroll-view v-if="txnsOpen" scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar k63-op-body-scroll" style="height:0;min-height:0;" data-qa="member-txns-section">
          <view class="space-y-1.5 pb-4">
            <view v-if="txnsLoading" class="py-6 text-center text-[11px] text-[#7D8498]">加载交易流水中...</view>
            <view v-else-if="txnsErr" class="py-4 text-center text-[11px] text-[#E5687D]">{{ txnsErr }}</view>
            <view v-else-if="!cardTxns.length" class="py-6 text-center text-[11px] text-[#7D8498]">暂无充值、消费或积分记录</view>
            <view v-else class="space-y-1.5">
              <view v-for="tx in cardTxns" :key="tx.id" class="px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.08] space-y-1">
                <view class="flex items-center justify-between gap-2">
                  <view class="flex items-center gap-1.5 min-w-0">
                    <text class="px-2 py-0.5 rounded-full text-[9.5px] bg-white/[0.1] text-[#E5E8F0] shrink-0">{{ txnTypeText(tx.type) }}</text>
                    <text v-if="tx.tableNo" class="px-1.5 py-0.5 rounded text-[9.5px] font-mono-num bg-[#C4253D]/20 text-[#E5687D] shrink-0" data-qa="member-txn-table">{{ tx.tableNo }}桌</text>
                    <text class="text-[10px] font-mono-num text-[#7D8498] truncate">{{ fmtTxnTime(tx.operatedAt) }}</text>
                  </view>
                  <text class="font-mono-num text-xs font-semibold shrink-0" :class="(tx.type === 2 || tx.type === 4 || (tx.type === 5 && (tx.pointsDelta || 0) < 0)) ? 'text-[#E5687D]' : 'text-[#F4F6FA]'">{{ txnDeltaText(tx) }}</text>
                </view>
                <view v-if="txnSubText(tx)" class="text-[10px] text-[#8E95A8] truncate">{{ txnSubText(tx) }}</view>
              </view>
            </view>
          </view>
        </scroll-view>

        <!-- 默认单屏紧凑操作面板：充值 -> 消费扣减 -> 调整积分 -> 资料与等级（不用滑动即可看完） -->
        <scroll-view v-else scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar k63-op-body-scroll" style="height:0;min-height:0;">
          <view class="space-y-2 pb-2">
            <!-- 1. 会员充值（1.0.13 #4：现金/微信/支付宝独立一行放大加醒目） -->
            <view class="p-2.5 rounded-2xl bg-white/[0.03] border border-white/[0.08] space-y-2" data-qa="member-card-topup-section">
              <view class="flex items-center justify-between gap-2">
                <text class="text-[11px] font-medium text-[#E5E8F0]">会员充值</text>
                <text class="text-[10px] text-[#8E95A8]">选择收款方式后充值</text>
              </view>
              <view v-if="!topupMethods.length" class="text-[11px] text-[#E06478] py-1">当前未开启收银端会员充值收款方式</view>
              <view v-else class="flex flex-wrap gap-2" data-qa="member-topup-methods">
                <view
                  v-for="tm in topupMethods"
                  :key="tm.key"
                  class="as-btn px-3 py-2 rounded-xl text-xs text-center font-semibold"
                  style="min-width:74px;flex:1 0 28%;"
                  :class="(topupPayMethodId ? topupPayMethodId === tm.id : topupMethod === tm.legacyMethod) ? 'btn-silver' : 'btn-dark text-[#CFD6E6]'"
                  :data-qa="'member-topup-m-' + tm.key"
                  @click="pickTopupMethod(tm)"
                >{{ tm.label }}</view>
              </view>
              <view class="flex items-center gap-1.5">
                <input type="digit" :value="topupPrincipal" placeholder="本金(元)" placeholder-style="color:#6A6E80" class="flex-1 px-2.5 py-1.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-xs text-[#F3F4F8]" data-qa="member-topup-principal-inp" @input="topupPrincipal = val($event)" />
                <input type="digit" :value="topupGift" placeholder="赠送(元)" placeholder-style="color:#6A6E80" class="flex-1 px-2.5 py-1.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-xs text-[#F3F4F8]" data-qa="member-topup-gift-inp" @input="topupGift = val($event)" />
                <view class="as-btn px-3 py-1.5 rounded-full btn-vapor text-[11px] font-medium shrink-0" data-qa="member-card-topup-btn" @click="commitTopup()">充值</view>
              </view>
            </view>

            <!-- 2. 消费扣减余额 -->
            <view class="p-2.5 rounded-2xl bg-white/[0.03] border border-white/[0.08] space-y-1.5" data-qa="member-card-consume-section">
              <view class="flex items-center justify-between gap-2">
                <text class="text-[11px] font-medium text-[#E5E8F0]">消费扣减余额</text>
                <text class="text-[9.5px] text-[#8E95A8]">先扣本金再扣赠金</text>
              </view>
              <view class="flex items-center gap-1.5">
                <input type="digit" :value="consumeAmount" placeholder="扣减金额(元)" placeholder-style="color:#6A6E80" class="flex-1 px-2.5 py-1.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-xs text-[#F3F4F8]" data-qa="member-consume-amount-inp" @input="consumeAmount = val($event); consumeAsk = false" />
                <input type="text" :value="consumeReason" placeholder="备注(选填)" placeholder-style="color:#6A6E80" class="flex-1 px-2.5 py-1.5 rounded-xl bg-[#08080C] border border-white/[0.1] text-xs text-[#F3F4F8]" data-qa="member-consume-reason-inp" @input="consumeReason = val($event)" />
                <view class="as-btn px-3 py-1.5 rounded-full text-[11px] font-medium shrink-0" :class="consumeAsk ? 'btn-vapor' : 'btn-dark text-[#E5687D]'" data-qa="member-card-consume-btn" @click="commitManualConsume()">
                  {{ consumeAsk ? '确认扣' : '扣减' }}
                </view>
              </view>
            </view>

            <!-- 3. 调整积分（紧跟消费后） -->
            <view class="p-2.5 rounded-2xl bg-white/[0.03] border border-white/[0.08] space-y-1.5">
              <view class="text-[11px] font-medium text-[#E5E8F0]">调整积分（仅留痕，不可抵现）</view>
              <view class="flex items-center gap-1.5">
                <input type="number" :value="pointsDelta" placeholder="积分数值" placeholder-style="color:#6A6E80" class="flex-1 px-2.5 py-1.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-xs text-[#F3F4F8]" @input="pointsDelta = val($event)" />
                <input type="text" :value="pointsReason" placeholder="原因(选填)" placeholder-style="color:#6A6E80" class="flex-1 px-2.5 py-1.5 rounded-xl bg-[#08080C] border border-white/[0.1] text-xs text-[#F3F4F8]" @input="pointsReason = val($event)" />
                <view class="as-btn px-2.5 py-1.5 rounded-xl btn-dark text-[11px] text-[#CFD6E6] shrink-0" @click="commitPoints(1)">+加</view>
                <view class="as-btn px-2.5 py-1.5 rounded-xl btn-dark text-[11px] text-[#E5687D] shrink-0" @click="commitPoints(-1)">−扣</view>
              </view>
            </view>

            <!-- 4. 修改会员姓名、手机号、等级与折扣 -->
            <view class="p-2.5 rounded-2xl bg-white/[0.03] border border-white/[0.08] space-y-2">
              <view class="grid grid-cols-2 gap-1.5">
                <view class="space-y-1">
                  <view class="text-[9.5px] text-[#8E95A8]">会员姓名</view>
                  <input type="text" maxlength="32" :value="editName" placeholder="会员姓名" placeholder-style="color:#6A6E80" class="w-full px-2.5 py-1.5 rounded-xl bg-[#08080C] border border-white/[0.1] text-xs text-[#F3F4F8]" data-qa="member-edit-name-inp" @input="editName = val($event)" />
                </view>
                <view class="space-y-1">
                  <view class="text-[9.5px] text-[#8E95A8]">手机号（仅管理员改）</view>
                  <input type="number" maxlength="11" :value="editPhone" :placeholder="phoneText(activeCard)" placeholder-style="color:#6A6E80" class="w-full px-2.5 py-1.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-xs text-[#F3F4F8]" data-qa="member-edit-phone-inp" @input="editPhone = val($event)" />
                </view>
              </view>
              <view class="flex flex-wrap items-center gap-1">
                <view v-for="lv in levelChoices" :key="lv.levelCode" class="as-btn px-2.5 py-1 rounded-full text-[10.5px] font-mono-num" :class="editLevel === lv.levelCode ? 'btn-silver font-semibold' : 'btn-dark text-[#9DA4B8]'" @click="selectCardLevel(lv)">{{ lv.levelCode }}</view>
              </view>
              <view class="flex items-center gap-1.5">
                <view class="as-btn px-2.5 py-1.5 rounded-xl text-[11px] shrink-0" :class="editPriceType === 0 ? 'btn-silver' : 'btn-dark text-[#9DA4B8]'" @click="editPriceType = 0">零售价</view>
                <view class="as-btn px-2.5 py-1.5 rounded-xl text-[11px] shrink-0" :class="editPriceType === 1 ? 'btn-silver' : 'btn-dark text-[#9DA4B8]'" @click="editPriceType = 1">会员价</view>
                <view v-if="editLevelUsesScheme" class="flex-1 px-2.5 py-1.5 rounded-xl bg-white/[0.04] border border-white/[0.08] text-[10.5px] text-[#9DA4B8] truncate">按方案折扣：{{ (editLevelObj && editLevelObj.discountPromoName) || '已绑定方案' }}</view>
                <input v-else type="number" :value="editDiscount" placeholder="折扣率%(100无折)" placeholder-style="color:#6A6E80" class="flex-1 px-2.5 py-1.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-xs text-[#F3F4F8]" @input="editDiscount = val($event)" />
                <view class="as-btn px-3 py-1.5 rounded-full btn-silver text-[11px] font-medium shrink-0" data-qa="member-edit-save-btn" @click="saveCardMeta()">保存</view>
              </view>
            </view>
          </view>
        </scroll-view>

        <view class="grid grid-cols-2 gap-2 pt-2 border-t border-white/[0.06] shrink-0 k64-safe-b">
          <view class="as-btn py-2 rounded-full btn-dark text-xs text-center text-[#CFD6E6]" @click="activeCard = null">关闭</view>
          <view class="as-btn py-2 rounded-full btn-dark text-xs text-center" :class="activeCard.status === 1 ? 'text-[#CFD6E6]' : 'text-[#E5687D]'" @click="toggleCardStatus()">{{ activeCard.status === 1 ? '恢复启用' : (disableAsk ? '再点确认停用' : '停用此卡') }}</view>
        </view>
      </view>
    </view>

    <!-- 1.0.9 #22 新增会员底栏抽屉（固定高度 k63-td-tall） -->
    <view v-if="createOpen" class="absolute inset-0 z-30 flex flex-col justify-end" data-qa="member-create-modal">
      <view class="absolute inset-0 bg-black/80" @click="createOpen = false"></view>
      <view class="relative z-10 w-full sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 k63-td-tall flex flex-col overflow-hidden">
        <view class="flex items-center justify-between shrink-0 pb-3">
          <view>
            <view class="text-sm font-semibold text-[#F4F6FA]">新增会员</view>
            <view class="text-[10.5px] text-[#8E95A8] mt-0.5">填写手机号即可建卡，后续可在卡片内充值或扣减</view>
          </view>
          <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center" @click="createOpen = false">✕</view>
        </view>
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar k63-op-body-scroll">
          <view class="space-y-3.5 pb-4">
            <view class="space-y-1.5">
              <view class="text-[10.5px] text-[#8E95A8]">手机号（11 位必填）</view>
              <input type="number" maxlength="11" :value="createPhone" placeholder="输入客人 11 位手机号" placeholder-style="color:#6A6E80" class="w-full px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-xs text-[#F3F4F8]" data-qa="member-create-phone-inp" @input="createPhone = val($event)" />
            </view>
            <view class="space-y-1.5">
              <view class="text-[10.5px] text-[#8E95A8]">会员姓名（选填）</view>
              <input type="text" maxlength="32" :value="createName" placeholder="不填默认按手机尾号命名" placeholder-style="color:#6A6E80" class="w-full px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] text-xs text-[#F3F4F8]" data-qa="member-create-name-inp" @input="createName = val($event)" />
            </view>
            <view class="space-y-1.5">
              <view class="text-[10.5px] text-[#8E95A8]">实体卡号（选填，留空自动忽略）</view>
              <input type="text" maxlength="32" :value="createCardNo" placeholder="可填实体卡号或自定义编号" placeholder-style="color:#6A6E80" class="w-full px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-xs text-[#F3F4F8]" data-qa="member-create-cardno-inp" @input="createCardNo = val($event)" />
            </view>
            <view class="space-y-1.5">
              <view class="text-[10.5px] text-[#8E95A8]">初始等级</view>
              <view class="flex flex-wrap gap-1.5">
                <view v-for="lv in levelChoices" :key="'clv-' + lv.levelCode" class="as-btn px-3 py-1.5 rounded-full text-xs font-mono-num" :class="createLevel === lv.levelCode ? 'btn-silver font-semibold' : 'btn-dark text-[#9DA4B8]'" @click="selectCreateLevel(lv)">{{ lv.levelCode }}</view>
              </view>
            </view>
            <view class="grid grid-cols-2 gap-2">
              <view class="space-y-1.5">
                <view class="text-[10.5px] text-[#8E95A8]">价格类型</view>
                <view class="grid grid-cols-2 gap-1.5">
                  <view class="as-btn py-2 rounded-xl text-xs text-center" :class="createPriceType === 0 ? 'btn-silver' : 'btn-dark text-[#9DA4B8]'" @click="createPriceType = 0">零售价</view>
                  <view class="as-btn py-2 rounded-xl text-xs text-center" :class="createPriceType === 1 ? 'btn-silver' : 'btn-dark text-[#9DA4B8]'" @click="createPriceType = 1">会员价</view>
                </view>
              </view>
              <view class="space-y-1.5">
                <view class="text-[10.5px] text-[#8E95A8]">{{ createLevelUsesScheme ? '等级方案折扣' : '专属折扣（100 无折）' }}</view>
                <view v-if="createLevelUsesScheme" class="w-full px-3 py-2 rounded-xl bg-white/[0.04] border border-white/[0.08] text-xs text-[#CFD6E6] truncate">{{ (createLevelObj && createLevelObj.discountPromoName) || '按等级方案生效' }}</view>
                <input v-else type="number" :value="createDiscount" class="w-full px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-xs text-[#F3F4F8]" @input="createDiscount = val($event)" />
              </view>
            </view>
          </view>
        </scroll-view>
        <view class="pt-2.5 border-t border-white/[0.06] shrink-0 k64-safe-b">
          <view class="as-btn w-full py-2.5 rounded-full btn-vapor text-xs text-center font-medium" data-qa="member-create-confirm-btn" @click="commitCreateMember()">确认新增会员</view>
        </view>
      </view>
    </view>
  </view>
</template>
