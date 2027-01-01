<script setup lang="ts">
// 1.3.0 Slice 6B (#17)：员工自主注册页（独立分包 sub-extra，0 占主包）
// 90/8/2 黑曜石视觉、避让右上角胶囊、0 svg / 0 Transition / 0 uni.showModal
import { computed, onUnmounted, reactive, ref, watch } from 'vue'
import { onLoad } from '@dcloudio/uni-app'
import {
  lookupShopByCode,
  sendStaffRegisterSms,
  submitStaffRegister,
  type ShopLookupOption,
} from '@/api/bar'
import type { ApiError } from '@/utils/request'

let headPad = 14
let capRight = 16
// #ifdef MP-WEIXIN
try {
  const w: any = (uni as any).getWindowInfo ? (uni as any).getWindowInfo() : uni.getSystemInfoSync()
  const r: any = uni.getMenuButtonBoundingClientRect()
  if (r && r.bottom > 0) headPad = Math.max(14, Math.round(r.bottom + 8))
  if (r && r.left > 0 && w && w.windowWidth > 0) capRight = Math.max(96, Math.round(w.windowWidth - r.left + 8))
} catch (_) {
  headPad = 88
}
// #endif

// #ifdef H5
if (typeof window !== 'undefined' && window.self !== window.top) {
  headPad = 46
  capRight = 108
}
// #endif

const form = reactive({
  shopCode: '',
  nickname: '',
  mobile: '',
  smsCode: '',
  deptId: 0,
  positionId: 0,
})

const shopLoading = ref(false)
let lookupInflight: Promise<boolean> | null = null
const shopVerified = ref(false)
const shopName = ref('')
const verifiedCode = ref('')
const depts = ref<ShopLookupOption[]>([])
const positions = ref<ShopLookupOption[]>([])

// 1.6.0 #19：职位注册码扫码锁岗/锁部门态（验签通过后锁定企业号与职位，员工无法变更）
const qrLockedMode = ref(false)
const lockedScene = ref('')
const lockedPosId = ref<number>(0)
const lockedPosSig = ref('')
const positionLocked = ref(false)
const lockedPosName = ref('')
const deptLocked = ref(false)
const lockedDeptId = ref<number>(0)
const lockedDeptName = ref('')
const qrInvalidReason = ref('')

const smsSending = ref(false)
const smsCool = ref(0)
let smsCoolPhone = ''
let smsTimer: ReturnType<typeof setInterval> | null = null

const submitting = ref(false)
const submitted = ref(false)
const submittedWithSms = ref(false)
const deptSheetOpen = ref(false)
const posSheetOpen = ref(false)

const selectedDeptName = computed(() => {
  if (deptLocked.value && lockedDeptName.value) return lockedDeptName.value
  if (!depts.value.length) return '总经办（默认）'
  const hit = depts.value.find((d) => d.id === form.deptId)
  return hit ? hit.name : '请选择部门'
})

const selectedPosName = computed(() => {
  if (positionLocked.value && lockedPosName.value) return lockedPosName.value
  if (!positions.value.length) return '待老板审批时分配'
  const hit = positions.value.find((p) => p.id === form.positionId)
  return hit ? hit.name : '请选择职位'
})

function toast(msg: string) {
  uni.showToast({ title: msg, icon: 'none', duration: 2400 })
}

function clearTimer() {
  if (smsTimer) {
    clearInterval(smsTimer)
    smsTimer = null
  }
}

onUnmounted(clearTimer)

function goBack() {
  uni.navigateBack({
    fail: () => uni.reLaunch({ url: '/pages/login/index' }),
  })
}

function normalizeRawScene(rawScene: string): string {
  if (!rawScene) return ''
  let text = String(rawScene).trim()
  try { text = decodeURIComponent(text) } catch (_) {}
  try { text = decodeURIComponent(text) } catch (_) {}
  if (/^[pr]\.[A-Za-z0-9]{1,16}\.[A-Za-z0-9]{1,12}\.[A-Za-z0-9_-]{8,24}$/.test(text)) return text
  if (/^d\.[A-Za-z0-9]{1,10}\.[A-Za-z0-9]{1,10}\.[A-Za-z0-9]{1,10}\.[A-Za-z0-9_-]{8,24}$/.test(text)) return text
  return ''
}

function readH5QueryFallback(): Record<string, string> {
  const out: Record<string, string> = {}
  // #ifdef H5
  try {
    if (typeof window !== 'undefined' && window.location) {
      const candidates = [window.location.search || '']
      const hash = window.location.hash || ''
      const qi = hash.indexOf('?')
      if (qi >= 0) candidates.push(hash.slice(qi))
      for (const qs of candidates) {
        if (!qs) continue
        const sp = new URLSearchParams(qs.startsWith('?') ? qs.slice(1) : qs)
        sp.forEach((v, k) => { if (!out[k] && v) out[k] = v })
      }
    }
  } catch (_) {}
  // #endif
  return out
}

function clearQrLockMode() {
  qrLockedMode.value = false
  lockedScene.value = ''
  lockedPosId.value = 0
  lockedPosSig.value = ''
  positionLocked.value = false
  lockedPosName.value = ''
  deptLocked.value = false
  lockedDeptId.value = 0
  lockedDeptName.value = ''
  qrInvalidReason.value = ''
  shopVerified.value = false
  verifiedCode.value = ''
  shopName.value = ''
  depts.value = []
  positions.value = []
  form.shopCode = ''
  form.deptId = 0
  form.positionId = 0
  // Carbon P2-2：H5 切换手动注册时剥离 URL 中的 ?scene= 参数，防刷新重锁
  // #ifdef H5
  try {
    if (typeof window !== 'undefined' && window.history && window.history.replaceState) {
      window.history.replaceState(null, '', window.location.pathname + '#/sub-extra/staff-register/index')
    }
  } catch (_) {}
  // #endif
}

onLoad((opts: any) => {
  const merged: Record<string, string> = { ...readH5QueryFallback() }
  if (opts && typeof opts === 'object') {
    for (const k of Object.keys(opts)) {
      if (opts[k] != null && String(opts[k]).trim() !== '') {
        merged[k] = String(opts[k]).trim()
      }
    }
  }
  const cleanScene = merged.scene ? normalizeRawScene(merged.scene) : ''
  if (cleanScene) {
    qrLockedMode.value = true
    lockedScene.value = cleanScene
    onLookupShop()
    return
  }
  if (merged.scene) {
    qrLockedMode.value = true
    qrInvalidReason.value = '职位注册码无效或已被篡改，请联系店长重新获取'
    return
  }
  const qCode = (merged.shopCode || merged.code || '').toUpperCase().replace(/[^A-Z0-9]/g, '')
  const qPid = Number(merged.positionId || merged.pid || 0)
  const qSig = (merged.posSig || merged.sig || '').trim()
  if (qCode && (qPid > 0 || qSig)) {
    qrLockedMode.value = true
    lockedPosId.value = Number.isFinite(qPid) && qPid > 0 ? qPid : 0
    lockedPosSig.value = qSig
    form.shopCode = qCode
    onLookupShop()
  } else if (qCode.length >= 6) {
    form.shopCode = qCode
    onLookupShop()
  }
})

function onShopCodeInput(e: any) {
  if (positionLocked.value) return
  const raw = String((e && e.detail && e.detail.value) || '').toUpperCase().replace(/[^A-Z0-9]/g, '')
  form.shopCode = raw
  if (verifiedCode.value && raw !== verifiedCode.value) {
    shopVerified.value = false
    shopName.value = ''
    depts.value = []
    positions.value = []
    form.deptId = 0
    form.positionId = 0
  }
}

function onTapDeptSelect() {
  if (deptLocked.value) {
    toast('扫码已锁定该部门，不可自行变更')
    return
  }
  if (depts.value.length) {
    deptSheetOpen.value = true
  } else {
    toast('请先查询有效门店企业号')
  }
}

function onTapPosSelect() {
  if (positionLocked.value) {
    toast('扫码已锁定该职位，不可自行变更')
    return
  }
  if (positions.value.length) {
    posSheetOpen.value = true
  } else {
    toast(shopVerified.value ? '该门店暂未配置职位，审批时由老板分配' : '请先查询有效门店企业号')
  }
}

function onLookupShop(): Promise<boolean> {
  const hasScene = qrLockedMode.value && !!lockedScene.value
  const code = form.shopCode.trim().toUpperCase()
  if (!hasScene && code.length < 6) {
    toast('请输入 6 位门店企业号')
    return Promise.resolve(false)
  }
  if (shopVerified.value && (!hasScene ? verifiedCode.value === code : positionLocked.value) && (!qrLockedMode.value || positionLocked.value)) {
    return Promise.resolve(true)
  }
  if (lookupInflight) return lookupInflight
  shopLoading.value = true
  qrInvalidReason.value = ''
  let task: Promise<boolean> | null = null
  task = (async () => {
    try {
      const reqPid = !hasScene && qrLockedMode.value ? (lockedPosId.value || null) : null
      const reqSig = !hasScene && qrLockedMode.value ? (lockedPosSig.value || null) : null
      const res = await lookupShopByCode(hasScene ? null : code, reqPid, reqSig, hasScene ? lockedScene.value : null)
      shopVerified.value = true
      verifiedCode.value = res.shopCode
      form.shopCode = res.shopCode
      shopName.value = res.shopName || '已验证门店'
      depts.value = Array.isArray(res.depts) ? res.depts : []
      positions.value = Array.isArray(res.positions) ? res.positions : []
      if (res.deptLocked && res.lockedDeptId) {
        deptLocked.value = true
        lockedDeptId.value = res.lockedDeptId
        lockedDeptName.value = res.lockedDeptName || ''
        form.deptId = res.lockedDeptId
      } else {
        deptLocked.value = false
        lockedDeptId.value = 0
        lockedDeptName.value = ''
        form.deptId = depts.value.length ? depts.value[0].id : 0
      }
      if (res.positionLocked && res.lockedPositionId) {
        positionLocked.value = true
        lockedPosId.value = res.lockedPositionId
        lockedPosName.value = res.lockedPositionName || ''
        form.positionId = res.lockedPositionId
      } else {
        positionLocked.value = false
        lockedPosName.value = ''
        form.positionId = positions.value.length ? positions.value[0].id : 0
      }
      return true
    } catch (e) {
      const err = e as ApiError
      shopVerified.value = false
      verifiedCode.value = ''
      shopName.value = ''
      depts.value = []
      positions.value = []
      form.deptId = 0
      form.positionId = 0
      positionLocked.value = false
      lockedPosName.value = ''
      deptLocked.value = false
      lockedDeptId.value = 0
      lockedDeptName.value = ''
      const msg = err.message || '未找到对应门店，请向老板核对企业号'
      if (qrLockedMode.value) {
        qrInvalidReason.value = msg
      }
      toast(msg)
      return false
    } finally {
      shopLoading.value = false
      if (lookupInflight === task) lookupInflight = null
    }
  })()
  lookupInflight = task
  return task
}

watch(() => form.mobile, (nv) => {
  if (smsCool.value > 0 && String(nv || '').trim() !== smsCoolPhone) {
    clearTimer()
    smsCool.value = 0
    smsCoolPhone = ''
  }
})

async function onSendSms() {
  if (smsSending.value) return
  const mob = form.mobile.trim()
  if (smsCool.value > 0 && mob === smsCoolPhone) return
  if (!/^1\d{10}$/.test(mob)) return toast('请输入 11 位有效手机号')
  smsSending.value = true
  try {
    const res = await sendStaffRegisterSms(mob)
    smsCoolPhone = mob
    toast(res && res.mockCode ? '测试验证码：' + res.mockCode : '验证码已发送')
    clearTimer()
    smsCool.value = 60
    smsTimer = setInterval(() => {
      smsCool.value = Math.max(0, smsCool.value - 1)
      if (smsCool.value <= 0) {
        smsCoolPhone = ''
        clearTimer()
      }
    }, 1000)
  } catch (e) {
    const err = e as ApiError
    toast(err.message || '发送验证码失败')
  } finally {
    smsSending.value = false
  }
}

function onWxFillPhone(e: any) {
  const detail = (e && e.detail) || {}
  if (detail.errMsg && String(detail.errMsg).includes('deny')) {
    return toast('已取消微信授权，请手动输入手机号')
  }
  toast('暂未开通企业微信自动填号，请手动输入手机号并用短信验证')
}

function getWxLoginCode(): Promise<string> {
  return new Promise((resolve) => {
    // #ifdef MP-WEIXIN
    uni.login({
      provider: 'weixin',
      success: (res: any) => resolve(String((res && res.code) || '')),
      fail: () => resolve(''),
    })
    // #endif
    // #ifndef MP-WEIXIN
    resolve('')
    // #endif
  })
}

async function onSubmit() {
  if (submitting.value) return
  if (qrLockedMode.value && !positionLocked.value) {
    toast(qrInvalidReason.value || '该职位注册码已失效，请联系店长重新获取')
    return
  }
  const code = form.shopCode.trim().toUpperCase()
  if (!lockedScene.value && code.length < 6) return toast('请填写门店企业号')
  const name = form.nickname.trim()
  if (!name || name.length > 20) return toast('请填写 1~20 字姓名')
  const mob = form.mobile.trim()
  if (!/^1\d{10}$/.test(mob)) return toast('请填写 11 位有效手机号')
  const sms = form.smsCode.trim()
  if (sms && !/^\d{6}$/.test(sms)) return toast('短信验证码须为 6 位数字，或留空直接提交')

  // Carbon P1-5：先锁 submitting 再 await onLookupShop()，杜绝双击并发提交烧短信码
  submitting.value = true
  try {
    if (!shopVerified.value || (!lockedScene.value && verifiedCode.value !== code)) {
      const okLookup = await onLookupShop()
      if (!okLookup || !shopVerified.value) return
    }
    const submitPosId = positionLocked.value ? lockedPosId.value : form.positionId
    const submitDeptId = deptLocked.value ? lockedDeptId.value : form.deptId
    if (positions.value.length > 0 && !submitPosId) {
      toast('请选择申请职位')
      return
    }
    // 1.4.0 #15 (K7 + Helium P0-4)：仅在填写短信验证码时才取 wxCode 绑定微信；免短信跳过 wx.login 绝不绑微信
    const wxCode = sms ? await getWxLoginCode() : ''
    await submitStaffRegister({
      shopCode: verifiedCode.value || code,
      nickname: name,
      mobile: mob,
      smsCode: sms || undefined,
      deptId: submitDeptId || null,
      positionId: submitPosId || null,
      wxCode: sms && wxCode ? wxCode : undefined,
      posSig: positionLocked.value && !lockedScene.value && lockedPosSig.value ? lockedPosSig.value : undefined,
      scene: positionLocked.value && lockedScene.value ? lockedScene.value : undefined,
    })
    submittedWithSms.value = !!sms
    submitted.value = true
  } catch (e) {
    const err = e as ApiError
    const errCode = Number((err && err.code) || 0)
    // Carbon P1-5：填表期间删岗/删部门导致注册码失效时自动解锁并展示切换手动注册横幅
    if (qrLockedMode.value && (errCode === 1100059077 || errCode === 1100059072 || errCode === 1100059071)) {
      positionLocked.value = false
      deptLocked.value = false
      qrInvalidReason.value = (err && err.message) || '该职位注册码已失效，请联系店长重新获取'
    }
    toast((err && err.message) || '提交入职申请失败')
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <view class="sr-page">
    <view class="sr-head" :style="'padding-top:' + headPad + 'px;padding-right:' + capRight + 'px;'">
      <view class="sr-back" data-qa="reg-back" @click="goBack">‹</view>
      <view class="sr-title-wrap">
        <text class="sr-title">员工注册</text>
        <text class="sr-sub">填写门店企业号与个人资料，提交老板审批入职</text>
      </view>
    </view>

    <!-- 提交成功态 -->
    <view v-if="submitted" class="sr-done-wrap" data-qa="reg-done">
      <view class="sr-done-card">
        <view class="sr-done-mark">✓</view>
        <text class="sr-done-title">入职申请已提交</text>
        <text class="sr-done-shop">{{ shopName }}（企业号 {{ verifiedCode }}）</text>
        <view class="sr-done-tips">
          <text class="sr-done-tip">1. 请通知店长或老板在「工作台 → 员工审批」中审核通过。</text>
          <text class="sr-done-tip">{{ submittedWithSms ? '2. 已完成短信验证，审批通过后可向老板获取随机初始密码或用手机验证码登录。' : '2. 本次为免短信提交（未绑定微信），审批通过后请向老板/店长获取随机初始密码登录。' }}</text>
          <text class="sr-done-tip">3. 首次登录系统将强制引导您修改为个人密码。</text>
        </view>
        <view class="sr-primary-btn" data-qa="reg-done-back" @click="goBack">返回登录页</view>
      </view>
    </view>

    <!-- 注册表单 -->
    <scroll-view v-else scroll-y enhanced :show-scrollbar="false" class="sr-scroll" style="height:0;min-height:0;">
      <view class="sr-body">
        <!-- 1.6.0 #19：职位码失效提示 -->
        <view v-if="qrInvalidReason" class="sr-err-banner" data-qa="reg-qr-invalid">
          <text class="sr-err-txt">{{ qrInvalidReason }}</text>
          <view class="sr-err-btn" data-qa="reg-qr-clear" @click="clearQrLockMode">改用企业号手动注册</view>
        </view>
        <!-- 1.6.0 #19：职位码扫码锁定提示 -->
        <view v-else-if="positionLocked" class="sr-lock-banner" data-qa="reg-pos-locked-banner">
          <text class="sr-lock-txt">已通过职位专属注册码进入 · 门店「{{ shopName }}」· 职位「{{ selectedPosName }}」已锁定不可更改</text>
        </view>
        <view class="sr-card">
          <view class="sr-field">
            <text class="sr-label">门店企业号 *{{ positionLocked ? '（扫码已锁定）' : '' }}</text>
            <view v-if="positionLocked" class="sr-select sr-select-locked" data-qa="reg-shop-code-locked">
              <text class="sr-select-txt sr-mono">{{ form.shopCode }} · {{ shopName }}</text>
              <text class="sr-lock-pill">已锁定</text>
            </view>
            <template v-else>
              <view class="sr-row">
                <input
                  class="sr-input sr-mono sr-flex1"
                  :value="form.shopCode"
                  :maxlength="16"
                  placeholder="向老板获取 6 位企业号"
                  placeholder-style="color:#5B6172"
                  data-qa="reg-shop-code"
                  @input="onShopCodeInput"
                  @blur="form.shopCode.length >= 6 && onLookupShop()"
                />
                <view class="sr-lookup-btn" data-qa="reg-lookup-btn" @click="onLookupShop">
                  {{ shopLoading ? '查询中…' : (shopVerified ? '已匹配' : '查询门店') }}
                </view>
              </view>
              <view v-if="shopVerified" class="sr-shop-badge" data-qa="reg-shop-name">
                <text class="sr-shop-dot"></text>
                <text class="sr-shop-txt">已匹配门店：{{ shopName }}</text>
              </view>
            </template>
          </view>

          <view class="sr-field">
            <text class="sr-label">姓名 *</text>
            <input
              v-model="form.nickname"
              class="sr-input"
              :maxlength="20"
              placeholder="输入真实姓名或店内称呼"
              placeholder-style="color:#5B6172"
              data-qa="reg-nickname"
            />
          </view>

          <view class="sr-field">
            <text class="sr-label">手机号 *</text>
            <view class="sr-row">
              <input
                v-model="form.mobile"
                class="sr-input sr-mono sr-flex1"
                type="number"
                :maxlength="11"
                placeholder="输入 11 位手机号（审批后作登录账号）"
                placeholder-style="color:#5B6172"
                data-qa="reg-mobile"
              />
              <!-- #ifdef MP-WEIXIN -->
              <button class="sr-wx-btn" open-type="getPhoneNumber" @getphonenumber="onWxFillPhone">微信填号</button>
              <!-- #endif -->
            </view>
          </view>

          <view class="sr-field">
            <text class="sr-label">短信验证码（选填，验证后可绑微信）</text>
            <view class="sr-row">
              <input
                v-model="form.smsCode"
                class="sr-input sr-mono sr-flex1"
                type="number"
                :maxlength="6"
                placeholder="选填 6 位验证码，留空可直接提交"
                placeholder-style="color:#5B6172"
                data-qa="reg-sms-code"
              />
              <view
                class="sr-code-btn"
                :class="smsCool > 0 || smsSending ? 'sr-code-btn-off' : ''"
                data-qa="reg-send-sms"
                @click="onSendSms"
              >{{ smsCool > 0 ? smsCool + 's' : (smsSending ? '发送中' : '获取验证码') }}</view>
            </view>
          </view>

          <view class="sr-grid2">
            <view class="sr-field">
              <text class="sr-label">所属部门{{ deptLocked ? '（已锁定）' : '' }}</text>
              <view
                class="sr-select"
                :class="deptLocked ? 'sr-select-locked' : ''"
                data-qa="reg-dept-pick"
                @click="onTapDeptSelect"
              >
                <text class="sr-select-txt">{{ selectedDeptName }}</text>
                <text v-if="deptLocked" class="sr-lock-pill">不可更改</text>
                <text v-else class="sr-select-arr">▾</text>
              </view>
            </view>
            <view class="sr-field">
              <text class="sr-label">申请职位 *{{ positionLocked ? '（已锁定）' : '' }}</text>
              <view
                class="sr-select"
                :class="positionLocked ? 'sr-select-locked' : ''"
                data-qa="reg-pos-pick"
                @click="onTapPosSelect"
              >
                <text class="sr-select-txt">{{ selectedPosName }}</text>
                <text v-if="positionLocked" class="sr-lock-pill">不可更改</text>
                <text v-else class="sr-select-arr">▾</text>
              </view>
            </view>
          </view>
        </view>

        <view class="sr-note">
          <text class="sr-note-t">入职说明</text>
          <text class="sr-note-d">· 同门店内一个手机号仅可注册一个账号，支持跨不同门店兼职。</text>
          <text class="sr-note-d">· 老板审批通过后将生成 8 位随机初始密码，首次登录须立即改密。</text>
        </view>
      </view>
    </scroll-view>

    <view v-if="!submitted" class="sr-foot">
      <view class="sr-primary-btn" :class="submitting ? 'sr-btn-busy' : ''" data-qa="reg-submit" @click="onSubmit">
        {{ submitting ? '提交中…' : '保存并提交审批' }}
      </view>
    </view>

    <!-- 部门选择暗黑弹层 -->
    <view v-if="deptSheetOpen" class="sr-mask" @click="deptSheetOpen = false">
      <view class="sr-sheet" @click.stop>
        <view class="sr-sh-head">
          <text class="sr-sh-title">选择所属部门</text>
          <text class="sr-sh-close" @click="deptSheetOpen = false">关闭</text>
        </view>
        <scroll-view scroll-y class="sr-sh-list">
          <view
            v-for="d in depts"
            :key="d.id"
            class="sr-sh-item"
            :class="form.deptId === d.id ? 'sr-sh-item-on' : ''"
            @click="form.deptId = d.id; deptSheetOpen = false"
          >
            <text>{{ d.name }}</text>
            <text v-if="form.deptId === d.id" class="sr-sh-chk">✓</text>
          </view>
        </scroll-view>
      </view>
    </view>

    <!-- 职位选择暗黑弹层 -->
    <view v-if="posSheetOpen" class="sr-mask" @click="posSheetOpen = false">
      <view class="sr-sheet" @click.stop>
        <view class="sr-sh-head">
          <text class="sr-sh-title">选择申请职位</text>
          <text class="sr-sh-close" @click="posSheetOpen = false">关闭</text>
        </view>
        <scroll-view scroll-y class="sr-sh-list">
          <view
            v-for="p in positions"
            :key="p.id"
            class="sr-sh-item"
            :class="form.positionId === p.id ? 'sr-sh-item-on' : ''"
            @click="form.positionId = p.id; posSheetOpen = false"
          >
            <text>{{ p.name }}</text>
            <text v-if="form.positionId === p.id" class="sr-sh-chk">✓</text>
          </view>
        </scroll-view>
      </view>
    </view>
  </view>
</template>

<style scoped>
.sr-page { display: flex; flex-direction: column; height: 100vh; background: #060609; color: #F3F4F8; overflow: hidden; }
.sr-head { display: flex; align-items: center; gap: 10px; padding: 14px 16px 12px; border-bottom: 1px solid rgba(255,255,255,0.06); flex-shrink: 0; }
.sr-back { width: 32px; height: 32px; border-radius: 999px; background: rgba(255,255,255,0.06); border: 1px solid rgba(255,255,255,0.1); display: flex; align-items: center; justify-content: center; font-size: 20px; color: #CFD6E6; flex-shrink: 0; }
.sr-title-wrap { display: flex; flex-direction: column; gap: 2px; min-width: 0; flex: 1; }
.sr-title { font-size: 16px; font-weight: 600; color: #F4F6FA; }
.sr-sub { font-size: 11px; color: #8E93A4; }

.sr-scroll { flex: 1; width: 100%; }
.sr-body { padding: 14px 16px 24px; display: flex; flex-direction: column; gap: 12px; }
.sr-card { background: #0F0F14; border: 1px solid rgba(255,255,255,0.08); border-radius: 16px; padding: 14px; display: flex; flex-direction: column; gap: 12px; }
.sr-field { display: flex; flex-direction: column; gap: 6px; }
.sr-label { font-size: 11.5px; color: #9DA4B8; }
.sr-row { display: flex; align-items: center; gap: 8px; }
.sr-flex1 { flex: 1; min-width: 0; }
.sr-input { height: 42px; padding: 0 12px; border-radius: 11px; background: #08080D; border: 1px solid rgba(255,255,255,0.1); font-size: 13.5px; color: #F3F4F8; box-sizing: border-box; }
.sr-mono { font-variant-numeric: tabular-nums; letter-spacing: 0.04em; }
.sr-lookup-btn { height: 42px; padding: 0 14px; border-radius: 11px; background: rgba(207,214,230,0.12); border: 1px solid rgba(207,214,230,0.28); color: #E5E8F0; font-size: 12px; font-weight: 500; display: flex; align-items: center; justify-content: center; flex-shrink: 0; white-space: nowrap; }
.sr-code-btn { height: 42px; padding: 0 13px; border-radius: 11px; background: rgba(255,255,255,0.08); border: 1px solid rgba(229,232,240,0.18); color: #CFD6E6; font-size: 12px; display: flex; align-items: center; justify-content: center; flex-shrink: 0; white-space: nowrap; }
.sr-wx-btn { height: 42px; line-height: 42px; padding: 0 12px; margin: 0; border-radius: 11px; background: rgba(207,214,230,0.12); border: 1px solid rgba(207,214,230,0.24); color: #E5E8F0; font-size: 11.5px; flex-shrink: 0; white-space: nowrap; }
.sr-wx-btn::after { border: none; }
.sr-code-btn-off { color: #6B7287; background: rgba(255,255,255,0.04); border-color: rgba(255,255,255,0.07); }
.sr-shop-badge { display: flex; align-items: center; gap: 6px; padding: 7px 10px; border-radius: 9px; background: rgba(207,214,230,0.08); border: 1px solid rgba(207,214,230,0.2); }
.sr-shop-dot { width: 6px; height: 6px; border-radius: 999px; background: #CFD6E6; flex-shrink: 0; }
.sr-shop-txt { font-size: 12px; color: #E5E8F0; }

.sr-grid2 { display: grid; grid-template-columns: 1fr 1fr; gap: 10px; }
.sr-select { height: 42px; padding: 0 11px; border-radius: 11px; background: #08080D; border: 1px solid rgba(255,255,255,0.1); display: flex; align-items: center; justify-content: space-between; gap: 6px; }
.sr-select-locked { background: rgba(207,214,230,0.06); border-color: rgba(207,214,230,0.22); }
.sr-select-txt { font-size: 13px; color: #F3F4F8; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; flex: 1; }
.sr-select-arr { font-size: 11px; color: #8E93A4; flex-shrink: 0; }
.sr-lock-pill { font-size: 10px; color: #E5E8F0; padding: 2px 7px; border-radius: 999px; background: rgba(196,37,61,0.22); border: 1px solid rgba(224,100,120,0.4); flex-shrink: 0; }
.sr-lock-banner { padding: 10px 12px; border-radius: 12px; background: rgba(207,214,230,0.08); border: 1px solid rgba(207,214,230,0.2); }
.sr-lock-txt { font-size: 11.5px; color: #E5E8F0; line-height: 1.45; }
.sr-err-banner { padding: 11px 12px; border-radius: 12px; background: rgba(196,37,61,0.14); border: 1px solid rgba(224,100,120,0.42); display: flex; flex-direction: column; gap: 8px; }
.sr-err-txt { font-size: 12px; color: #FF8DA3; line-height: 1.45; }
.sr-err-btn { align-self: flex-start; padding: 5px 12px; border-radius: 999px; background: rgba(255,255,255,0.08); border: 1px solid rgba(255,255,255,0.14); font-size: 11.5px; color: #F3F4F8; }

.sr-note { padding: 12px 14px; border-radius: 14px; background: rgba(255,255,255,0.03); border: 1px solid rgba(255,255,255,0.06); display: flex; flex-direction: column; gap: 5px; }
.sr-note-t { font-size: 11.5px; font-weight: 600; color: #CFD6E6; }
.sr-note-d { font-size: 11px; color: #7C8296; line-height: 1.5; }

.sr-foot { padding: 10px 16px; padding-bottom: max(16px, env(safe-area-inset-bottom)); background: #0B0B10; border-top: 1px solid rgba(255,255,255,0.08); flex-shrink: 0; }
.sr-primary-btn { height: 46px; border-radius: 999px; background: linear-gradient(135deg, #C4253D, #8C1327); color: #F8FAFC; font-size: 14.5px; font-weight: 600; display: flex; align-items: center; justify-content: center; letter-spacing: 0.04em; }
.sr-btn-busy { opacity: 0.6; }

.sr-done-wrap { flex: 1; display: flex; align-items: center; justify-content: center; padding: 24px 18px; }
.sr-done-card { width: 100%; background: #0F0F14; border: 1px solid rgba(229,232,240,0.14); border-radius: 20px; padding: 24px 18px; display: flex; flex-direction: column; align-items: center; gap: 12px; }
.sr-done-mark { width: 48px; height: 48px; border-radius: 999px; background: rgba(196,37,61,0.18); border: 1px solid rgba(196,37,61,0.5); color: #FF8DA3; font-size: 24px; font-weight: 700; display: flex; align-items: center; justify-content: center; }
.sr-done-title { font-size: 17px; font-weight: 600; color: #F4F6FA; }
.sr-done-shop { font-size: 12.5px; color: #CFD6E6; }
.sr-done-tips { width: 100%; padding: 12px; border-radius: 12px; background: #08080D; border: 1px solid rgba(255,255,255,0.06); display: flex; flex-direction: column; gap: 6px; box-sizing: border-box; }
.sr-done-tip { font-size: 11.5px; color: #9DA4B8; line-height: 1.5; }

.sr-mask { position: fixed; inset: 0; z-index: 60; background: rgba(0,0,0,0.72); display: flex; align-items: flex-end; }
.sr-sheet { width: 100%; max-height: 60vh; background: #12131A; border-top: 1px solid rgba(255,255,255,0.12); border-radius: 20px 20px 0 0; display: flex; flex-direction: column; overflow: hidden; padding-bottom: max(14px, env(safe-area-inset-bottom)); }
.sr-sh-head { display: flex; align-items: center; justify-content: space-between; padding: 14px 16px; border-bottom: 1px solid rgba(255,255,255,0.07); }
.sr-sh-title { font-size: 14.5px; font-weight: 600; color: #F4F6FA; }
.sr-sh-close { font-size: 12px; color: #8E93A4; padding: 4px 10px; border-radius: 999px; background: rgba(255,255,255,0.06); }
.sr-sh-list { max-height: 320px; padding: 8px 16px; box-sizing: border-box; }
.sr-sh-item { padding: 13px 12px; border-radius: 11px; display: flex; align-items: center; justify-content: space-between; font-size: 13.5px; color: #CFD6E6; border-bottom: 1px solid rgba(255,255,255,0.05); }
.sr-sh-item-on { background: rgba(207,214,230,0.1); color: #FFFFFF; font-weight: 600; }
.sr-sh-chk { color: #FF8DA3; font-weight: 700; }
</style>
