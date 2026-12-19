<script setup lang="ts">
// 1.0.0 Batch 2（3A + 4C + 5A）：门店服务授权与真实通道免单进度卡
// 严守微信 iOS 虚拟支付审核红线（5A）：通过编译期 #ifndef MP-WEIXIN 将一切续期按钮、价格引导、弹窗与下单调用彻底剥离出小程序包；
// 小程序端仅展示到期时间、本月进度与联系顾问中性提示；独立 H5 / PC 网页端支持扫码自助续期与真实二维码渲染。
defineOptions({ options: { virtualHost: true } })
import { computed, onMounted, ref, watch } from 'vue'
import * as Api from '@/api/bar'
import { me } from '@/utils/session'
import { live } from '../live'
import { fmt, showToast } from '../core'
// #ifndef MP-WEIXIN
import qrcode from 'qrcode-generator'
// #endif

const sub = ref<Api.SubStatus | null>(null)
let loadSeq = 0

// #ifndef MP-WEIXIN
const checkoutOpen = ref(false)
const busy = ref(false)
const checkoutData = ref<Api.SubCheckoutResult | null>(null)
const qrDataUrl = ref('')
let checkoutSeq = 0
const ridByKind: Record<number, string> = {}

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

const canSee = computed(() => {
  if (!live.on) return false
  return !!(me.owner || (me.perms && (me.perms.canAdmin || me.perms.canSeeSales)))
})

// #ifndef MP-WEIXIN
const canOnlineRenew = computed(() => {
  if (me.readOnly) return false
  return !!(me.owner || (me.perms && me.perms.canAdmin))
})
// #endif

async function loadSub() {
  const seq = ++loadSeq
  const shopAtCall = me.shopId
  const userAtCall = me.userId
  if (!canSee.value) {
    sub.value = null
    return
  }
  try {
    const res = await Api.getSubStatus()
    if (seq !== loadSeq || !canSee.value || me.shopId !== shopAtCall || me.userId !== userAtCall) return
    sub.value = res
  } catch (_) {}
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

const progressPct = computed(() => {
  if (!sub.value || !sub.value.effectiveThresholdFen) return 0
  const eff = Math.max(0, Number(sub.value.currentEffectiveNetFen) || 0)
  // 用 Math.floor 杜绝差 ¥1 就提前显示 100% 满条
  return Math.min(100, Math.floor((eff * 100) / sub.value.effectiveThresholdFen))
})

const statusLabel = computed(() => {
  if (!sub.value) return ''
  if (sub.value.status === 0) return '服务已停用'
  if (sub.value.inTrial) return '5天全功能试用中'
  if (sub.value.baseExpired) return '基础服务已到期'
  if (sub.value.planType === 'ANNUAL_BUYOUT' && sub.value.aiActive) return '年度方案生效中'
  if (sub.value.aiActive) return '服务有效'
  return '增值服务已到期'
})

// #ifndef MP-WEIXIN
async function startCheckout(kind: number) {
  if (!canOnlineRenew.value || busy.value) return
  const seq = ++checkoutSeq
  const shopAtCall = me.shopId
  const userAtCall = me.userId
  if (!ridByKind[kind]) {
    ridByKind[kind] = 'sub-' + shopAtCall + '-' + kind + '-' + Date.now() + '-' + Math.random().toString(36).slice(2, 6)
  }
  busy.value = true
  try {
    const res = await Api.createSubCheckout(kind, 1, ridByKind[kind])
    if (seq !== checkoutSeq || me.shopId !== shopAtCall || me.userId !== userAtCall) return
    if (res.paid) {
      delete ridByKind[kind]
      checkoutOpen.value = false
      checkoutData.value = null
      qrDataUrl.value = ''
      showToast('已生效，服务有效期已延长')
      await loadSub()
      return
    }
    checkoutData.value = res
    qrDataUrl.value = res.codeContent ? buildQrImage(res.codeContent) : ''
    checkoutOpen.value = true
  } catch (e: any) {
    if (seq !== checkoutSeq || me.shopId !== shopAtCall || me.userId !== userAtCall) return
    if (e && (e.code === Api.REQUEST_ID_REUSED || e.code === Api.PAYMENT_NOT_PENDING)) {
      delete ridByKind[kind]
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
  busy.value = true
  try {
    const st = await Api.getSubBillStatus(billId, true)
    if (seq !== checkoutSeq || !checkoutOpen.value || me.shopId !== shopAtCall || me.userId !== userAtCall) return
    if (st.paid) {
      delete ridByKind[1]
      delete ridByKind[2]
      showToast('支付已确认，服务有效期已延长')
      checkoutOpen.value = false
      checkoutData.value = null
      qrDataUrl.value = ''
      await loadSub()
    } else {
      showToast('暂未收到到账通知，请完成支付后再查', true)
    }
  } catch (e: any) {
    if (seq !== checkoutSeq || me.shopId !== shopAtCall || me.userId !== userAtCall) return
    showToast((e && e.msg) || '查单失败', true)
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
    qrDataUrl.value = ''
    busy.value = false
    delete ridByKind[1]
    delete ridByKind[2]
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
    qrDataUrl.value = ''
    busy.value = false
  }
})
// #endif

onMounted(() => {
  loadSub()
})
</script>

<template>
  <view v-if="canSee && sub && sub.initialized" class="space-y-2" data-qa="more-shop-sub">
    <view class="flex items-center justify-between px-1">
      <text class="text-[10px] text-[#6A6E80]">门店服务授权</text>
      <text class="text-[10px]" :style="sub.aiActive ? 'color:#CFD6E6;' : 'color:#E06478;'">{{ statusLabel }}</text>
    </view>
    <view class="w-full p-3.5 rounded-2xl card-metal space-y-2.5 text-xs">
      <view class="flex items-center justify-between">
        <text class="text-[#8E93A4]">基础收银有效期</text>
        <text class="font-mono-num text-[#E5E8F0]">{{ fmtDate(sub.baseExpireAt) }}</text>
      </view>
      <view class="flex items-center justify-between">
        <text class="text-[#8E93A4]">{{ sub.inTrial ? '试用期截止' : 'AI 管家与增值到期' }}</text>
        <text class="font-mono-num" :style="sub.aiActive ? 'color:#CFD6E6;' : 'color:#E06478;'">
          {{ fmtDate(sub.inTrial ? sub.trialEndAt : sub.aiExpireAt) }}
        </text>
      </view>
      <view v-if="sub.planType === 'TRIAL_MONTHLY_WAIVE'" class="pt-1 space-y-1.5" style="border-top:0.5px solid rgba(255,255,255,0.06);">
        <view class="flex items-center justify-between text-[11px]">
          <text class="text-[#8E93A4]">{{ sub.currentMonth }} 真实通道达标进度</text>
          <text class="font-mono-num text-[#CFD6E6]">{{ yuanText(sub.currentEffectiveNetFen) }} / {{ yuanText(sub.effectiveThresholdFen) }}</text>
        </view>
        <view class="w-full rounded-full overflow-hidden" style="height:5px;background:rgba(255,255,255,0.08);">
          <view class="rounded-full" :style="`height:5px;width:${progressPct}%;background:${sub.waiverReached ? '#CFD6E6' : '#C4253D'};`" />
        </view>
        <view class="text-[10px] text-[#7D8498]">
          {{ sub.waiverReached ? '本月真实通道净流水已达标，次月自动享增值权益延续' : '含真实通道收款及扫码储值净额（不含现金/签单/手工充卡）' }}
        </view>
        <view v-if="sub.currentCarryInFen < 0" class="text-[10px]" style="color:#E06478;">
          含上月跨月退款冲红 {{ yuanText(sub.currentCarryInFen) }}
        </view>
      </view>

      <!-- 5A 合规铁律：小程序编译产物彻底剥离一切缴费按钮/弹窗/价格引导，仅展示有效期与联系顾问中性提示 -->
      <!-- #ifdef MP-WEIXIN -->
      <view class="pt-1 text-[11px] text-[#8E95A8]" style="border-top:0.5px solid rgba(255,255,255,0.06);">
        如需了解或调整门店服务方案，请联系您的 1Kb 专属顾问。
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
