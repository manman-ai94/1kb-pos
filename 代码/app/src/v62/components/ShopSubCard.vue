<script setup lang="ts">
// 1.0.0 Batch 2（3A + 4C + 5A）：门店服务授权与真实通道免单进度卡
// 严守微信 iOS 虚拟支付审核红线（5A）：通过编译期 #ifndef MP-WEIXIN 将一切续期按钮、试用/达标免单文案、价格引导、弹窗与下单调用彻底剥离出小程序包；
// 小程序端仅向本人设备上的店主展示中性服务状态与到期时间；独立 H5 / PC 网页端支持店主查看本月达标进度与扫码自助续期。
defineOptions({ options: { virtualHost: true } })
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import * as Api from '@/api/bar'
import { me, view } from '@/utils/session'
import { fmtMacro } from '@/utils/devicePrefs'
import { live } from '../live'
import { fmt, showToast } from '../core'
// #ifndef MP-WEIXIN
import qrcode from 'qrcode-generator'
// #endif

const props = defineProps<{ inDrawer?: boolean; initialSub?: Api.SubStatus | null }>()
const sub = ref<Api.SubStatus | null>(props.initialSub || null)
const loadingSub = ref(!props.initialSub)
let loadSeq = 0

// #ifndef MP-WEIXIN
const checkoutOpen = ref(false)
const busy = ref(false)
const checkoutData = ref<Api.SubCheckoutResult | null>(null)
const checkoutKind = ref<number>(0)
const qrDataUrl = ref('')
let checkoutSeq = 0
const RID_TTL_MS = 15 * 60 * 1000

function ridKey(shopId: number, kind: number): string {
  return `bar_sub_rid_v2_${shopId}_${kind}`
}

function getOrCreateRid(shopId: number, kind: number): string {
  const key = ridKey(shopId, kind)
  try {
    const cached = uni.getStorageSync(key)
    if (cached && typeof cached === 'object' && typeof cached.rid === 'string' && cached.rid.length > 8) {
      if (Date.now() - Number(cached.ts || 0) < RID_TTL_MS) return cached.rid
    }
  } catch (_) {}
  const fresh = 'sub-' + shopId + '-' + kind + '-' + Date.now() + '-' + Math.random().toString(36).slice(2, 6)
  try {
    uni.setStorageSync(key, { rid: fresh, ts: Date.now() })
  } catch (_) {}
  return fresh
}

function clearRid(shopId: number, kind: number): void {
  if (!shopId || !kind) return
  try {
    uni.removeStorageSync(ridKey(shopId, kind))
  } catch (_) {}
}

function buildQrImage(content: string): string {
  try {
    const qr = qrcode(0, 'M')
    qr.addData(content)
    qr.make()
    return qr.createDataURL(6, 4)
  } catch (_) {
    return ''
  }
}
// #endif

// 严格仅店主本人且非公用店员视图下可见，防公用设备店员或店长越权窥探
const canSee = computed(() => live.on && !!me.owner && (!view.ownSwitch || !!me.ownDevice))

// #ifndef MP-WEIXIN
const canOnlineRenew = computed(() => !me.readOnly && !!me.owner && (!view.ownSwitch || !!me.ownDevice))
// #endif

async function loadSub() {
  const seq = ++loadSeq
  const shopAtCall = me.shopId
  const userAtCall = me.userId
  if (!canSee.value) {
    sub.value = null
    loadingSub.value = false
    return
  }
  if (!sub.value) loadingSub.value = true
  try {
    const res = await Api.getSubStatus()
    if (seq !== loadSeq || !canSee.value || me.shopId !== shopAtCall || me.userId !== userAtCall) return
    sub.value = res
  } catch (_) {
  } finally {
    if (seq === loadSeq) loadingSub.value = false
  }
}

function fmtDate(raw?: number | string | null) {
  if (raw == null || raw === '') return '未设置'
  if (typeof raw === 'number' || /^\d{10,13}$/.test(String(raw))) {
    const n = Number(raw)
    const d = new Date(n < 1e12 ? n * 1000 : n)
    if (!Number.isNaN(d.getTime())) {
      const p = (v: number) => (v < 10 ? '0' + v : String(v))
      return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`
    }
  }
  return String(raw).replace('T', ' ').slice(0, 16)
}

function yuanText(fen: number) {
  return fmt((Number(fen) || 0) / 100)
}

function macroYuanText(fen: number) {
  return fmtMacro((Number(fen) || 0) / 100)
}

// #ifndef MP-WEIXIN
const progressPct = computed(() => {
  if (!sub.value || !sub.value.effectiveThresholdFen) return 0
  const eff = Math.max(0, Number(sub.value.currentEffectiveNetFen) || 0)
  // 用 Math.floor 杜绝差 ¥1 就提前显示 100% 满条
  return Math.min(100, Math.floor((eff * 100) / sub.value.effectiveThresholdFen))
})
// #endif

const statusLabel = computed(() => {
  const s = sub.value
  if (!s) return ''
  if (s.status === 0) return '服务已停用'
  let label = '服务有效'
  // #ifdef MP-WEIXIN
  label = s.baseExpired ? '服务已到期' : '服务有效'
  // #endif
  // #ifndef MP-WEIXIN
  if (s.inTrial) label = '5天全功能试用中'
  else if (s.baseExpired) label = '基础服务已到期'
  else if (s.planType === 'ANNUAL_BUYOUT' && s.aiActive) label = '年度方案生效中'
  else if (s.aiActive) label = '服务有效'
  else label = '增值服务已到期'
  // #endif
  return label
})

const statusAlert = computed(() => {
  const s = sub.value
  if (!s) return false
  let alert = s.status === 0 || !!s.baseExpired
  // #ifndef MP-WEIXIN
  alert = s.status === 0 || !!s.baseExpired || !s.aiActive
  // #endif
  return alert
})

const aiDateLabel = computed(() => {
  const s = sub.value
  let label = 'AI 管家有效期'
  // #ifndef MP-WEIXIN
  label = s && s.inTrial ? '试用期截止' : 'AI 管家与增值到期'
  // #endif
  return label
})

// #ifndef MP-WEIXIN
async function startCheckout(kind: number) {
  if (!canOnlineRenew.value || busy.value) return
  const seq = ++checkoutSeq
  const shopAtCall = me.shopId
  const userAtCall = me.userId
  const rid = getOrCreateRid(shopAtCall, kind)
  busy.value = true
  try {
    const res = await Api.createSubCheckout(kind, 1, rid)
    if (seq !== checkoutSeq || me.shopId !== shopAtCall || me.userId !== userAtCall) return
    if (res.paid) {
      clearRid(shopAtCall, kind)
      checkoutOpen.value = false
      checkoutData.value = null
      checkoutKind.value = 0
      qrDataUrl.value = ''
      showToast('检测到上笔账单已支付，已刷新有效期；如需继续续期请再点一次')
      await loadSub()
      return
    }
    checkoutKind.value = kind
    checkoutData.value = res
    qrDataUrl.value = res.codeContent ? buildQrImage(res.codeContent) : ''
    checkoutOpen.value = true
  } catch (e: any) {
    if (seq !== checkoutSeq || me.shopId !== shopAtCall || me.userId !== userAtCall) return
    if (e && (e.code === Api.REQUEST_ID_REUSED || e.code === Api.PAYMENT_NOT_PENDING)) {
      clearRid(shopAtCall, kind)
    }
    showToast((e && e.msg) || '创建账单失败', true)
  } finally {
    if (seq === checkoutSeq) busy.value = false
  }
}

async function checkPaidNow() {
  if (!checkoutData.value || busy.value) return
  const seq = ++checkoutSeq
  const shopAtCall = me.shopId
  const userAtCall = me.userId
  const billId = checkoutData.value.billId
  const paidKind = checkoutKind.value
  busy.value = true
  try {
    const st = await Api.getSubBillStatus(billId, true)
    if (seq !== checkoutSeq || me.shopId !== shopAtCall || me.userId !== userAtCall) return
    if (st.paid) {
      clearRid(shopAtCall, paidKind)
      checkoutOpen.value = false
      checkoutData.value = null
      checkoutKind.value = 0
      qrDataUrl.value = ''
      showToast('支付已确认，服务有效期已延长')
      await loadSub()
    } else if (checkoutOpen.value) {
      showToast('暂未收到到账通知，请完成支付后再查', true)
    }
  } catch (e: any) {
    if (seq !== checkoutSeq || me.shopId !== shopAtCall || me.userId !== userAtCall) return
    if (checkoutOpen.value) showToast((e && e.msg) || '查单失败', true)
  } finally {
    if (seq === checkoutSeq) busy.value = false
  }
}

function copyPayCode() {
  if (!checkoutData.value || !checkoutData.value.codeContent) return
  uni.setClipboardData({
    data: checkoutData.value.codeContent,
    success: () => showToast('已复制支付链接'),
  })
}
// #endif

watch(
  [canSee, () => live.on, () => me.shopId, () => me.userId],
  ([see]) => {
    loadSeq++
    sub.value = null
    // #ifndef MP-WEIXIN
    checkoutSeq++
    checkoutOpen.value = false
    checkoutData.value = null
    checkoutKind.value = 0
    qrDataUrl.value = ''
    busy.value = false
    // #endif
    if (see) loadSub()
  },
)
// #ifndef MP-WEIXIN
watch(canOnlineRenew, (ok) => {
  if (!ok) {
    checkoutSeq++
    checkoutOpen.value = false
    checkoutData.value = null
    checkoutKind.value = 0
    qrDataUrl.value = ''
    busy.value = false
  }
})
// #endif

onMounted(() => {
  loadSub()
  uni.$on('bar-mine-show', loadSub)
})

onUnmounted(() => {
  loadSeq++
  // #ifndef MP-WEIXIN
  checkoutSeq++
  // #endif
  uni.$off('bar-mine-show', loadSub)
})
</script>

<template>
  <view v-if="canSee && loadingSub && !sub" class="p-4 rounded-2xl card-metal text-center text-xs text-[#8E93A4]" data-qa="more-shop-sub-loading">正在同步门店服务授权…</view>
  <view v-else-if="canSee && sub && sub.initialized" class="space-y-2" data-qa="more-shop-sub">
    <view v-if="!props.inDrawer" class="flex items-center justify-between px-1">
      <text class="text-[10px] text-[#6A6E80]">门店服务授权</text>
      <text class="text-[10px]" :style="statusAlert ? 'color:#E06478;' : 'color:#CFD6E6;'">{{ statusLabel }}</text>
    </view>
    <view class="w-full p-3.5 rounded-2xl card-metal space-y-2.5 text-xs">
      <view class="flex items-center justify-between">
        <text class="text-[#8E93A4]">基础收银有效期</text>
        <text class="font-mono-num text-[#E5E8F0]">{{ fmtDate(sub.baseExpireAt) }}</text>
      </view>
      <view class="flex items-center justify-between">
        <text class="text-[#8E93A4]">{{ aiDateLabel }}</text>
        <text class="font-mono-num" :style="sub.aiActive ? 'color:#CFD6E6;' : 'color:#E06478;'">
          {{ fmtDate(sub.inTrial ? sub.trialEndAt : sub.aiExpireAt) }}
        </text>
      </view>

      <!-- #ifndef MP-WEIXIN -->
      <view v-if="sub.planType === 'TRIAL_MONTHLY_WAIVE'" class="pt-1 space-y-1.5" style="border-top:0.5px solid rgba(255,255,255,0.06);">
        <view class="flex items-center justify-between text-[11px]">
          <text class="text-[#8E93A4]">{{ sub.currentMonth }} 真实通道达标进度</text>
          <text class="font-mono-num text-[#CFD6E6]">{{ macroYuanText(sub.currentEffectiveNetFen) }} / {{ yuanText(sub.effectiveThresholdFen) }}</text>
        </view>
        <view class="w-full rounded-full overflow-hidden" style="height:5px;background:rgba(255,255,255,0.08);">
          <view class="rounded-full" :style="`height:5px;width:${progressPct}%;background:${sub.waiverReached ? '#CFD6E6' : '#C4253D'};`" />
        </view>
        <view class="text-[10px] text-[#7D8498]">
          {{ sub.waiverReached ? '本月真实通道净流水已达标，次月自动享增值权益延续' : '含真实通道收款及扫码储值净额（不含现金/签单/手工充卡）' }}
        </view>
        <view v-if="sub.currentCarryInFen < 0" class="text-[10px]" style="color:#E06478;">
          含上月跨月退款冲红 {{ macroYuanText(sub.currentCarryInFen) }}
        </view>
      </view>
      <!-- #endif -->

      <!-- 5A 合规铁律：小程序编译产物彻底剥离一切缴费按钮/弹窗/达标免单/导流引导，仅展示中性状态与到期时间 -->
      <!-- #ifdef MP-WEIXIN -->
      <view class="pt-1 text-[11px] text-[#8E95A8]" style="border-top:0.5px solid rgba(255,255,255,0.06);">
        服务有效期由门店管理员线下统一维护。
      </view>
      <!-- #endif -->

      <!-- #ifndef MP-WEIXIN -->
      <view v-if="canOnlineRenew" class="pt-1.5 flex items-center justify-end gap-2" style="border-top:0.5px solid rgba(255,255,255,0.06);">
        <view
          class="px-3 py-1.5 rounded-full text-[11px] font-medium"
          style="background:rgba(255,255,255,0.08);color:#CFD6E6;"
          @click="startCheckout(2)"
        >续期年费</view>
        <view
          v-if="sub.planType === 'TRIAL_MONTHLY_WAIVE'"
          class="px-3 py-1.5 rounded-full text-[11px] font-medium"
          style="background:linear-gradient(135deg,#C4253D,#8C1327);color:#FFFFFF;"
          @click="startCheckout(1)"
        >续期 AI 管家</view>
      </view>
      <!-- #endif -->
    </view>

    <!-- #ifndef MP-WEIXIN -->
    <view v-if="checkoutOpen && checkoutData" class="k63-staff-mask">
      <view class="absolute inset-0 bg-black/80" @click="checkoutOpen = false" />
      <view class="relative z-10 w-full sheet-up k63-staff-sheet k64-safe-b">
        <view class="flex items-center justify-between">
          <view class="text-sm font-semibold text-[#F4F6FA]">门店服务续期</view>
          <view class="w-7 h-7 rounded-full btn-dark text-xs flex items-center justify-center" @click="checkoutOpen = false">✕</view>
        </view>
        <view class="space-y-1.5 text-xs text-[#CFD6E6]">
          <view class="flex items-center justify-between">
            <text class="text-[#8E93A4]">账单号</text>
            <text class="font-mono-num">{{ checkoutData.billNo }}</text>
          </view>
          <view class="flex items-center justify-between">
            <text class="text-[#8E93A4]">应付金额</text>
            <text class="font-mono-num text-sm font-semibold">{{ yuanText(checkoutData.amountFen) }}</text>
          </view>
          <view class="flex items-center justify-between">
            <text class="text-[#8E93A4]">通道单号</text>
            <text class="font-mono-num text-[11px]">{{ checkoutData.payNo }}</text>
          </view>
        </view>
        <view v-if="qrDataUrl" class="p-3 rounded-xl flex flex-col items-center gap-2" style="background:#FFFFFF;">
          <image :src="qrDataUrl" mode="aspectFit" style="width:180px;height:180px;" />
          <text class="text-[11px]" style="color:#0F0F14;">微信 / 支付宝扫码完成续期</text>
        </view>
        <view v-else-if="checkoutData.codeContent" class="p-3 rounded-xl text-[11px] font-mono-num" style="background:#FFFFFF;color:#0F0F14;word-break:break-all;" @click="copyPayCode">
          {{ checkoutData.codeContent }}（点击复制）
        </view>
        <view class="flex items-center gap-2 pt-1">
          <view class="flex-1 py-2.5 rounded-xl btn-dark text-center text-xs text-[#CFD6E6]" @click="checkoutOpen = false">稍后再说</view>
          <view
            class="flex-1 py-2.5 rounded-xl text-center text-xs font-medium text-white"
            style="background:linear-gradient(135deg,#C4253D,#8C1327);"
            @click="checkPaidNow()"
          >{{ busy ? '核验中…' : '我已完成支付' }}</view>
        </view>
      </view>
    </view>
    <!-- #endif -->
  </view>
</template>
