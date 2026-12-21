<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 0.9.2 #4 & 0.9.6 #16 统一验券弹窗：
// - 支持抖音券 / 美团券 / 系统赠送商品券（1K...），扫码、输码或手机号查券一键核销
// - 结账页打钩团购点验券：锁定 targetItem 直接抵扣，不重复挂单
// - 结账页未打钩点验券：扫码或确认时若本桌有已点待验券团购商品，弹窗询问是否抵扣该已点团购商品
import { computed, onMounted, ref } from 'vue'
import { state as coreState, tmp, fmt, showToast, closeOverlay, activeSubBill } from '../core'
import { renderTableDetailSheet, scanVerifyGrouponNow } from '../logic/tables'
import { live, whoNow, memberCouponsByPhone, loadPay, redeemVoucherNow, refreshTables } from '../live'
import * as Api from '@/api/bar'
import { yuan } from '../live/shared'

const props = defineProps<{
  tid: string
  fromCheckout?: boolean
  targetItem?: any
  preselectedItem?: any
  pendingGrouponItems?: any[]
}>()
const state = coreState as any

const grouponSets = computed<any[]>(() => (state.menu || []).filter((m: any) => m.isGroupPkg))
const pendingList = computed<any[]>(() => Array.isArray(props.pendingGrouponItems) ? props.pendingGrouponItems.filter((x: any) => x && x.isGroupPkg && !x.paidOnline) : [])
const lockedTarget = computed<any>(() => (props.targetItem && props.targetItem.isGroupPkg ? props.targetItem : null))
const preferredPending = computed<any>(() =>
  (props.preselectedItem && props.preselectedItem.isGroupPkg && !props.preselectedItem.paidOnline ? props.preselectedItem : null)
  || pendingList.value[0]
  || null
)

// P1-15 & 0.9.11 Bug#1：门店仅 1 个团购套餐或结账页已有预选/待核团购商品时默认对准该套餐；其余多套餐场景强制手选防核错
const selectedId = ref<string>(
  lockedTarget.value
    ? String(lockedTarget.value._gid || lockedTarget.value.menuId || '')
    : preferredPending.value
      ? String(preferredPending.value._gid || preferredPending.value.menuId || '')
      : grouponSets.value.length === 1
        ? String(grouponSets.value[0]._gid || grouponSets.value[0].id)
        : ''
)
const code = ref<string>('')
const phone = ref<string>('')
const coupons = ref<any[]>([])
const loadingCoupons = ref(false)
const queriedPhone = ref(false)

// 1.0.10 昨日-25：区分商品券与代金券，并检测本桌是否有未结/后结待结消费
const productCoupons = computed<any[]>(() => coupons.value.filter((c: any) => Number(c.couponType || 1) !== 2))
const voucherCoupons = computed<any[]>(() => coupons.value.filter((c: any) => Number(c.couponType || 1) === 2))
const currentTableObj = computed<any>(() => (state.tables || []).find((x: any) => x.id === props.tid) || null)
const currentSubBill = computed<any>(() => activeSubBill(currentTableObj.value))
const tableUnpaidYuan = computed<number>(() => {
  const sb = currentSubBill.value
  if (!sb) return 0
  if (sb.unpaid != null) return Math.max(0, Number(sb.unpaid) || 0)
  return (sb.items || []).reduce((s: number, it: any) => s + (it && !it.gifted && !it.voided && !it.paidOnline ? Number(it.price || 0) * Number(it.qty || 1) : 0), 0)
})
const currentOrderId = computed<number>(() => Number((currentSubBill.value && currentSubBill.value._orderId) || 0))

const isMemberCouponCode = computed(() => /^1K/i.test(code.value.trim()))
const canSubmit = computed(() => {
  const clean = code.value.trim()
  if (clean.length < 4) return false
  if (lockedTarget.value) return !isMemberCouponCode.value
  if (isMemberCouponCode.value) return true
  if (pendingList.value.length > 0) return true
  return grouponSets.value.length <= 1 || !!selectedId.value
})

function onClose() {
  if (props.fromCheckout) closeOverlay()
  else renderTableDetailSheet()
}

function pickSet(m: any) {
  selectedId.value = String(m._gid || m.id)
}

function fmtExpire(raw: any) {
  if (!raw) return '长期有效'
  const p2 = (n: number) => String(n).padStart(2, '0')
  if (Array.isArray(raw) && raw.length >= 3) {
    return `有效期至 ${raw[0]}-${p2(Number(raw[1]))}-${p2(Number(raw[2]))}`
  }
  if (typeof raw === 'string' && /^\d{4}-\d{2}-\d{2}/.test(raw.trim())) {
    return `有效期至 ${raw.trim().slice(0, 10)}`
  }
  const d = new Date(Number(raw))
  if (Number.isNaN(d.getTime())) return String(raw).slice(0, 10)
  return `有效期至 ${d.getFullYear()}-${p2(d.getMonth() + 1)}-${p2(d.getDate())}`
}

async function queryMemberCoupons() {
  const clean = phone.value.replace(/\D/g, '').trim()
  if (!/^1\d{10}$/.test(clean)) return showToast('请输入 11 位会员手机号查询系统赠券', true)
  phone.value = clean
  queriedPhone.value = true
  // 1.0.10 昨日-25 & Helium P0-1：同店同人同桌同单 5 分钟内内存记忆上次查券手机号（翻台/换桌/切店立即失效，防串单误核销）
  ;(tmp as any)._lastVerifyPhone = { phone: clean, tid: props.tid, orderId: currentOrderId.value, who: whoNow(), ts: Date.now() }
  if (live.on) {
    loadingCoupons.value = true
    try {
      const list = await memberCouponsByPhone(clean)
      coupons.value = (list || []).filter((c: any) => Number(c.status) === 0)
    } finally {
      loadingCoupons.value = false
    }
    return
  }
  const all = Array.isArray(state._demoCoupons) ? state._demoCoupons : []
  coupons.value = all.filter((c: any) => c.phone === clean && Number(c.status) === 0)
}

onMounted(() => {
  const tbl = (state.tables || []).find((x: any) => x.id === props.tid)
  const mem = (tmp as any)._lastVerifyPhone
  const curWho = whoNow()
  const curOid = currentOrderId.value
  const memValid = !!(
    mem
    && mem.who === curWho
    && mem.tid === props.tid
    && (live.on ? (curOid > 0 && Number(mem.orderId) === curOid) : true)
    && (Date.now() - Number(mem.ts || 0) < 300000)
    && /^1\d{10}$/.test(String(mem.phone || ''))
  )
  if (mem && !memValid) {
    ;(tmp as any)._lastVerifyPhone = null
  }
  const candPhone = (memValid ? String(mem.phone) : '')
    || (tbl && tbl.reservePhone)
    || (tbl && tbl.topupOrders && tbl.topupOrders[0] && tbl.topupOrders[0].phone)
    || ''
  if (/^1\d{10}$/.test(String(candPhone))) {
    phone.value = String(candPhone)
    queryMemberCoupons()
  }
})

async function finishVerify(clean: string, gid?: any, targetItemId?: any) {
  const ok = await scanVerifyGrouponNow(props.tid, clean, gid, targetItemId, !!props.fromCheckout)
  if (ok && props.fromCheckout && live.on) {
    await loadPay().catch(() => {})
    // 0.9.6 P1-4：若从「未结·待核券」按单分账入口进入且抵扣完已无待付单品，自动退出 splitMode 以便直接 ¥0 结清退回
    if (state.checkout.splitMode) {
      const t = state.tables.find((x: any) => x.id === props.tid)
      const sb = activeSubBill(t)
      const sel = state.checkout.splitSelected || []
      const hasNormalLeft = !!(sb && sb.items.some((i: any) => sel.includes(i.uid) && !i.isGroupPkg && !i.gifted && !i.paidOnline && !i.voided))
      if (!hasNormalLeft) {
        state.checkout.splitMode = false
        state.checkout.splitSelected = []
      }
    }
  }
}

function promptOffsetIfNeeded(clean: string) {
  // 0.9.6 #16 & 0.9.11 Bug#1：结账页点击两个验券统一先找本桌已点关联团购商品，提示是否直接抵扣（是=抵扣已点 / 否=再生成此券商品）
  const bySel = selectedId.value
    ? pendingList.value.find((x: any) => String(x._gid || x.menuId) === selectedId.value)
    : null
  const byPre = props.preselectedItem
    ? pendingList.value.find((x: any) => x.uid === props.preselectedItem.uid)
    : null
  // 当已选定具体团购套餐（如店员主动切选套餐 B）时仅匹配同套餐待核销项，严禁回退误抵不同 SKU
  const samePre = byPre && selectedId.value && String(byPre._gid || byPre.menuId) === selectedId.value ? byPre : null
  const cand = selectedId.value ? (samePre || bySel) : (byPre || pendingList.value[0])
  if (!cand) return false
  uni.showModal({
    title: '是否抵扣已点团购？',
    content: `本桌已有已点待验券的团购商品「${cand.name}」（${fmt(cand.price)}），是否用券码 ${clean} 直接抵扣此单内存在的团购商品？`,
    confirmText: '抵扣此项',
    cancelText: '另挂新项',
    success: async (res) => {
      if (res.confirm) {
        const tidVal = live.on ? Number(cand._id) : (cand._id || cand.uid)
        await finishVerify(clean, cand._gid || undefined, tidVal)
      } else if (res.cancel) {
        const rawId = selectedId.value || String(cand._gid || cand.menuId || '')
        if (grouponSets.value.length > 1 && !rawId) {
          showToast('另生成新商品请先点选下方对应团购套餐', true)
          return
        }
        const gid = live.on && /^\d+$/.test(rawId) ? Number(rawId) : (rawId || undefined)
        await finishVerify(clean, gid, undefined)
      }
    },
  })
  return true
}

function triggerScan() {
  // P0-7：真店模式下扫码取消或失败严禁自动填入模拟券码，杜绝误点记入假团购实收
  if (typeof uni !== 'undefined' && typeof uni.scanCode === 'function') {
    try {
      uni.scanCode({
        onlyFromCamera: false,
        success: (res: any) => {
          const raw = String((res && res.result) || '').trim()
          if (raw) {
            const clean = raw.slice(0, 32)
            code.value = clean
            // 0.9.6 #16 结账页未打钩团购商品时，扫码完成立即弹出提示询问是否抵扣已点团购商品
            if (!lockedTarget.value && !/^1K/i.test(clean) && pendingList.value.length > 0) {
              promptOffsetIfNeeded(clean)
            } else {
              showToast('已识别券码，点击确认即可核销')
            }
          }
        },
        fail: () => {
          if (!live.on) {
            const clean = 'MT' + String(Date.now()).slice(-10)
            code.value = clean
            if (!lockedTarget.value && pendingList.value.length > 0) promptOffsetIfNeeded(clean)
            else showToast('演示模式：已填入测试券码')
          } else {
            showToast('未识别到券码，请重新扫码或手动输入', true)
          }
        },
      })
      return
    } catch (e) {}
  }
  if (!live.on) {
    const clean = 'MT' + String(Date.now()).slice(-10)
    code.value = clean
    if (!lockedTarget.value && pendingList.value.length > 0) promptOffsetIfNeeded(clean)
    else showToast('演示模式：已模拟填入测试券码')
  } else {
    showToast('当前环境不支持摄像头扫码，请手动输入券码', true)
  }
}

async function redeemCouponDirectly(c: any) {
  if (!c || !c.code) return
  if (Number(c.couponType || 1) === 2) {
    if (tableUnpaidYuan.value <= 0) {
      return showToast('本桌暂无未结/后结消费，需先点单后方可核销代金券', true)
    }
    if (!live.on) return showToast('演示模式暂不支持核销代金券')
    if (props.fromCheckout) {
      const res = await redeemVoucherNow(String(c.code))
      if (res) await queryMemberCoupons()
      return
    }
    if (!currentOrderId.value) return showToast('未找到本桌订单号', true)
    if (live.busy) return
    live.busy = true
    try {
      const res = await Api.redeemMemberVoucher(currentOrderId.value, String(c.code))
      await refreshTables().catch(() => {})
      showToast(`已核销代金券，抵扣 ${fmt(yuan((res && res.actualDiscount) || 0))}（不计入实收）`)
      await queryMemberCoupons()
    } catch (e: any) {
      showToast((e && e.message) || '代金券核销失败', true)
    } finally {
      live.busy = false
    }
    return
  }
  code.value = String(c.code)
  await finishVerify(String(c.code))
}

async function confirmVerify() {
  const clean = code.value.trim()
  if (clean.length < 4) return showToast('请输入或扫描 4 位以上券码', true)
  // 分支 1：结账页已勾选团购商品 → 直接抵扣该已点团购商品
  if (lockedTarget.value) {
    if (isMemberCouponCode.value) return showToast('系统赠送商品券不可抵扣第三方团购套餐', true)
    const tidVal = live.on ? Number(lockedTarget.value._id) : (lockedTarget.value._id || lockedTarget.value.uid)
    await finishVerify(clean, lockedTarget.value._gid || undefined, tidVal)
    return
  }
  // 分支 2：结账页未勾选团购商品，但本桌已有待验券团购商品 → 弹窗询问是否抵扣
  if (!isMemberCouponCode.value && pendingList.value.length > 0) {
    promptOffsetIfNeeded(clean)
    return
  }
  if (!isMemberCouponCode.value && grouponSets.value.length > 1 && !selectedId.value) {
    return showToast('验抖音/美团券请先点选对应团购套餐', true)
  }
  const rawId = isMemberCouponCode.value ? '' : selectedId.value
  const gid = live.on && /^\d+$/.test(rawId) ? Number(rawId) : (rawId || undefined)
  await finishVerify(clean, gid, undefined)
}
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="onClose()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-3.5 k63-td-tall k64-safe-b flex flex-col overflow-hidden" data-qa="groupon-scan-modal">
      <view class="k63-op-head shrink-0">
        <view class="k63-op-head-l">
          <view class="k63-op-back" @click="onClose()">‹</view>
          <view class="min-w-0">
            <view class="text-sm font-semibold text-[#F3F4F8]">{{ tid }} {{ lockedTarget ? '验券抵扣' : '验券' }}</view>
            <view class="text-[10px] text-[#8E93A4] mt-0.5">{{ lockedTarget ? '扫码或输码核销，直接抵扣已点团购商品' : '抖音券 / 美团券 / 系统赠送商品券统一核销，商品自动挂入本桌' }}</view>
          </view>
        </view>
      </view>

      <scroll-view scroll-y class="flex-1" style="height:0;min-height:0">
        <view class="space-y-3.5">
          <!-- 0.9.6 #16 锁定抵扣已点团购商品提示卡 -->
          <view v-if="lockedTarget" class="p-3 rounded-2xl card-crimson space-y-1" data-qa="groupon-offset-target">
            <view class="flex items-center justify-between text-xs">
              <text class="text-[#F4F6FA] font-semibold truncate">抵扣已点：{{ lockedTarget.name }} ×{{ lockedTarget.qty || 1 }}</text>
              <text class="font-mono-num text-[#CFD6E6] shrink-0">{{ fmt(lockedTarget.price) }}</text>
            </view>
            <view class="text-[10px] text-[#9DA4B8]">扫抖音 / 美团券码或手动输入，确认后直接抵扣此团购商品（不重复下单）</view>
          </view>

          <!-- 统一券码输入 + 扫码按钮 -->
          <view class="k63-scan-row">
            <input
              :value="code"
              :maxlength="32"
              :placeholder="lockedTarget ? '扫一扫或输入抖音/美团核销码' : '输入抖音/美团/系统赠券码（如 1K...）'"
              placeholder-style="color:#6A6E80"
              class="flex-1 px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.12] font-mono-num text-sm text-[#F3F4F8]"
              data-qa="groupon-code-input"
              @input="code = ($event as any).detail.value"
            />
            <view class="as-btn k63-scan-btn" data-qa="groupon-scan-btn" @click="triggerScan()">扫一扫</view>
          </view>

          <view v-if="isMemberCouponCode && !lockedTarget" class="px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.12] text-[11px] text-[#CFD6E6]">
            已识别为系统赠送商品券 · 点下方确认后直接将赠品挂入本桌，无需选择团购套餐
          </view>

          <!-- 按手机号速查系统赠送商品券（锁定抵扣团购商品时隐藏） -->
          <view v-if="!lockedTarget" class="rounded-2xl bg-[#08080C] border border-white/[0.08] p-3 space-y-2">
            <view class="flex items-center justify-between text-[11px]">
              <text class="text-[#CFD6E6] font-medium">系统赠送商品券（按会员手机号查券）</text>
              <text v-if="coupons.length" class="text-[10px] font-mono-num text-[#8E93A4]">可用 {{ coupons.length }} 张</text>
            </view>
            <view class="flex items-center gap-2">
              <input
                :value="phone"
                type="number"
                :maxlength="11"
                placeholder="输入会员 11 位手机号查可用赠券"
                placeholder-style="color:#6A6E80"
                class="flex-1 px-3 py-2 rounded-xl bg-[#101016] border border-white/[0.1] font-mono-num text-xs text-[#F3F4F8]"
                data-qa="coupon-phone-input"
                @input="phone = ($event as any).detail.value"
              />
              <view class="as-btn btn-dark px-3 py-2 rounded-xl text-[11px] shrink-0" data-qa="coupon-phone-search" @click="queryMemberCoupons()">{{ loadingCoupons ? '查询中' : '查赠券' }}</view>
            </view>
            <view v-if="coupons.length" class="space-y-2">
              <view v-if="voucherCoupons.length" class="space-y-1.5">
                <view class="px-2.5 py-1.5 rounded-xl text-[10.5px]" :class="tableUnpaidYuan > 0 ? 'bg-[#C4253D]/15 text-[#E5687D]' : 'bg-white/[0.04] text-[#9DA4B8]'" data-qa="voucher-consume-hint">
                  {{ tableUnpaidYuan > 0 ? ('本桌有未结/后结待付消费 ' + fmt(tableUnpaidYuan) + '，可点击下方代金券直接抵扣') : '本桌暂无未结/后结消费，需先点单后方可核销代金券' }}
                </view>
                <view
                  v-for="c in voucherCoupons"
                  :key="'vc-' + (c.id || c.code)"
                  class="px-3 py-2 rounded-xl bg-[#101016] border border-white/[0.08] flex items-center justify-between gap-2"
                  data-qa="member-voucher-row"
                >
                  <view class="min-w-0">
                    <view class="flex items-center gap-1.5">
                      <text class="px-1.5 py-0.5 rounded text-[9px] bg-[#C4253D]/25 text-[#E5687D] shrink-0">代金券</text>
                      <text class="text-xs font-medium text-[#F3F4F8] truncate">{{ c.productName || '代金券' }} · 抵 {{ fmt(yuan(c.faceValue || 0)) }}</text>
                    </view>
                    <view class="text-[10px] text-[#8E93A4] font-mono-num">{{ c.code }} · {{ fmtExpire(c.expireDate || c.expireAt) }}</view>
                  </view>
                  <view class="as-btn px-3 py-1.5 rounded-full text-[11px] shrink-0" :class="tableUnpaidYuan > 0 ? 'btn-vapor' : 'btn-dark opacity-50'" data-qa="member-voucher-redeem" @click="redeemCouponDirectly(c)">{{ tableUnpaidYuan > 0 ? '抵扣' : '需点单' }}</view>
                </view>
              </view>
              <view v-if="productCoupons.length" class="space-y-1.5">
                <view
                  v-for="c in productCoupons"
                  :key="c.id || c.code"
                  class="px-3 py-2 rounded-xl bg-[#101016] border border-white/[0.08] flex items-center justify-between gap-2"
                  data-qa="member-coupon-row"
                >
                  <view class="min-w-0">
                    <view class="text-xs font-medium text-[#F3F4F8] truncate">{{ c.productName }}</view>
                    <view class="text-[10px] text-[#8E93A4] font-mono-num">{{ c.code }} · {{ fmtExpire(c.expireDate || c.expireAt) }}</view>
                  </view>
                  <view class="as-btn btn-vapor px-3 py-1.5 rounded-full text-[11px] shrink-0" data-qa="member-coupon-redeem" @click="redeemCouponDirectly(c)">核销</view>
                </view>
              </view>
            </view>
            <view v-else-if="queriedPhone && !loadingCoupons" class="text-[10px] text-[#6A6E80] py-1">该手机号暂无可用系统商品券或代金券</view>
          </view>

          <!-- 抖音 / 美团团购套餐选择（锁定抵扣或系统券码时自动隐藏） -->
          <view v-if="grouponSets.length && !isMemberCouponCode && !lockedTarget" class="space-y-2">
            <view class="text-[11px] text-[#8E93A4]">抖音 / 美团团购套餐（验第三方团购券时点选）</view>
            <view class="space-y-1.5">
              <view
                v-for="m in grouponSets"
                :key="m.id"
                class="k63-reopen-card"
                :class="selectedId === String(m._gid || m.id) ? 'k63-reopen-on' : ''"
                @click="pickSet(m)"
              >
                <view class="flex items-center justify-between text-xs gap-2">
                  <view class="flex items-center gap-1.5 min-w-0">
                    <text v-if="m.specs && m.specs[0]" class="text-[9px] px-1.5 py-0.5 rounded bg-white/[0.08] text-[#CFD6E6] shrink-0">{{ String(m.specs[0]).replace('券核销', '') }}</text>
                    <text class="text-[#F3F4F8] font-medium truncate">{{ m.name }}</text>
                  </view>
                  <text class="font-mono-num text-[#F3F4F8] shrink-0">{{ fmt(m.price) }}</text>
                </view>
                <view v-if="m.desc" class="text-[10px] text-[#8E93A4] truncate">{{ m.desc }}</view>
              </view>
            </view>
          </view>
        </view>
      </scroll-view>

      <view
        class="as-btn w-full py-3 rounded-full text-xs text-center font-medium shrink-0"
        :class="canSubmit ? 'btn-vapor' : 'btn-dark opacity-50'"
        data-qa="groupon-confirm-btn"
        @click="confirmVerify()"
      >{{ lockedTarget ? '确认验券抵扣该团购商品' : isMemberCouponCode ? '确认核销系统商品券' : '确认验券并挂入本桌' }}</view>
    </view>
  </view>
</template>
