<script setup lang="ts">
// 1.0.0 Batch 4 加固（7A + 8A + Helium P1-6/7/8 + P2-13/14）：
// 30 秒零人工开店 + AI 拍酒单/报桌号精确整数分核价导入 + 加密证照进件与法人微信扫码意愿确认位
import { onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { HOME_URL } from '@/utils/home'
import { getSession } from '@/utils/session'
import { choosePhoto } from '@/utils/upload'
import {
  confirmAiMenu,
  confirmAiTables,
  getKycApplyDetail,
  precheckKycApply,
  previewAiMenu,
  previewAiTables,
  registerShop30s,
  saveKycApply,
  sendOnboardSms,
  submitKycApply,
  syncKycApply,
  uploadKycSensitiveFile,
  type KycApplyDetail,
  type KycCheckItem,
  type MenuPreviewItem,
  type TablePreviewItem,
} from '@/api/bar/onboarding'

const step = ref<1 | 2 | 3>(1)
const busy = ref(false)
const smsSending = ref(false)
const smsCool = ref(0)
let smsTimer: any = null
let regRid = ''
let shopEpoch = 0

const reg = reactive({
  phone: '',
  smsCode: '',
  shopName: '',
  bossName: '',
  password: '',
  inviteCode: '',
})

const menuText = ref('【鸡尾酒】\n金汤力 68\n尼格罗尼 78\n【威士忌】\n麦卡伦12年 1280 整瓶')
const menuItems = ref<MenuPreviewItem[]>([])
const tableText = ref('大厅 A1到A6 4人桌，卡座 K1到K3 6人桌 低消800')
const tableItems = ref<TablePreviewItem[]>([])

const kyc = reactive({
  merchantName: '',
  creditCode: '',
  legalName: '',
  legalIdNo: '',
  bankNo: '',
  bankName: '',
  licenseFileId: null as number | null,
  idFrontFileId: null as number | null,
  idBackFileId: null as number | null,
  bankCardFileId: null as number | null,
  storeFrontFileId: null as number | null,
})
const kycDetail = ref<KycApplyDetail | null>(null)
const kycChecks = ref<KycCheckItem[]>([])

// Helium P1-7：MP-WEIXIN 标题栏整块下移至原生胶囊下方，彻底杜绝右上角胶囊遮挡按钮
let headPad = 14
// #ifdef MP-WEIXIN
try {
  const r: any = uni.getMenuButtonBoundingClientRect()
  if (r && r.bottom > 0) headPad = Math.max(14, Math.round(r.bottom + 8))
} catch (_) {
  headPad = 88
}
// #endif

function toast(msg: string) {
  uni.showToast({ title: msg, icon: 'none', duration: 2200 })
}

function clearTimer() {
  if (smsTimer) {
    clearInterval(smsTimer)
    smsTimer = null
  }
}

function resetShopScopedState() {
  shopEpoch += 1
  menuItems.value = []
  tableItems.value = []
  kycDetail.value = null
  kycChecks.value = []
  kyc.merchantName = ''
  kyc.creditCode = ''
  kyc.legalName = ''
  kyc.legalIdNo = ''
  kyc.bankNo = ''
  kyc.bankName = ''
  kyc.licenseFileId = null
  kyc.idFrontFileId = null
  kyc.idBackFileId = null
  kyc.bankCardFileId = null
  kyc.storeFrontFileId = null
}

function applyKycDetailToForm(d: KycApplyDetail | null) {
  kycDetail.value = d
  if (!d) return
  if (d.merchantName) kyc.merchantName = d.merchantName
  if (d.bankName) kyc.bankName = d.bankName
  if (d.licenseFileId) kyc.licenseFileId = d.licenseFileId
  if (d.idFrontFileId) kyc.idFrontFileId = d.idFrontFileId
  if (d.idBackFileId) kyc.idBackFileId = d.idBackFileId
  if (d.bankCardFileId) kyc.bankCardFileId = d.bankCardFileId
  if (d.storeFrontFileId) kyc.storeFrontFileId = d.storeFrontFileId
  if (d.precheckJson) {
    try {
      const parsed = JSON.parse(d.precheckJson)
      if (Array.isArray(parsed)) kycChecks.value = parsed
    } catch (_) {}
  }
}

function goStep(target: 1 | 2 | 3) {
  if (target > 1 && !getSession()) {
    toast('请先完成第 1 步极速开店或登录')
    return
  }
  step.value = target
}

watch(() => reg.phone, () => {
  regRid = ''
})

async function sendSms() {
  if (smsCool.value > 0 || smsSending.value) return
  if (!/^1\d{10}$/.test(reg.phone.trim())) return toast('请填 11 位手机号')
  smsSending.value = true
  try {
    const r = await sendOnboardSms(reg.phone.trim())
    toast(r.mockCode ? '测试验证码：' + r.mockCode : '验证码已发送')
    clearTimer()
    smsCool.value = 60
    smsTimer = setInterval(() => {
      smsCool.value = Math.max(0, smsCool.value - 1)
      if (smsCool.value <= 0) clearTimer()
    }, 1000)
  } catch (e: any) {
    toast((e && e.message) || '发送失败')
  } finally {
    smsSending.value = false
  }
}

async function doRegister() {
  if (busy.value) return
  if (!/^1\d{10}$/.test(reg.phone.trim())) return toast('请填 11 位手机号')
  if (!reg.smsCode.trim()) return toast('请填短信验证码')
  if (reg.shopName.trim().length < 2) return toast('请填 2-30 字门店名称')
  if (reg.password.length < 6 || reg.password.length > 16) return toast('密码 6 到 16 位')
  if (!regRid) {
    regRid = 'ob-' + Date.now() + '-' + Math.random().toString(36).slice(2, 6)
  }
  busy.value = true
  try {
    await registerShop30s({
      phone: reg.phone.trim(),
      smsCode: reg.smsCode.trim(),
      shopName: reg.shopName.trim(),
      bossName: reg.bossName.trim() || '店主',
      password: reg.password,
      inviteCode: reg.inviteCode.trim() || undefined,
      requestId: regRid,
    })
    // Helium P1-6：建新店后彻底清空上一门店的酒单/桌台/进件敏感表单，防跨店状态残留
    regRid = ''
    reg.password = ''
    reg.smsCode = ''
    resetShopScopedState()
    toast('开店成功，5 天全功能试用已开启')
    step.value = 2
  } catch (e: any) {
    toast((e && e.message) || '注册失败')
  } finally {
    busy.value = false
  }
}

async function runMenuPreview() {
  if (busy.value) return
  busy.value = true
  try {
    const res = await previewAiMenu(menuText.value)
    menuItems.value = (res.items || []).map((it) => ({
      ...it,
      priceRaw: it.priceFen != null && !it.anomaly ? formatFenToInput(it.priceFen) : (it.priceRaw || ''),
    }))
    toast(res.anomalyCount > 0 ? '已识别 ' + res.totalCount + ' 款，标红 ' + res.anomalyCount + ' 款请核价' : '已识别 ' + res.totalCount + ' 款酒水')
  } catch (e: any) {
    toast((e && e.message) || '解析失败')
  } finally {
    busy.value = false
  }
}

function formatFenToInput(fen: number): string {
  const yuan = Math.floor(fen / 100)
  const rem = fen % 100
  if (rem === 0) return String(yuan)
  return rem < 10 ? yuan + '.0' + rem : yuan + '.' + String(rem).replace(/0$/, '')
}

/** Helium P1-8：严格整数字符串解析元角分，杜绝浮点误差与实时吞小数点，无模板 as any */
function fixMenuPrice(idx: number, ev: any) {
  const item = menuItems.value[idx]
  if (!item) return
  const raw = ev && ev.detail && ev.detail.value != null ? String(ev.detail.value) : ''
  item.priceRaw = raw
  const t = raw.trim()
  if (!/^\d+(?:\.\d{1,2})?$/.test(t)) {
    item.priceFen = null
    item.anomaly = true
    item.anomalyReason = '请输入最多 2 位小数的正数金额'
    return
  }
  const parts = t.split('.')
  const yuan = parseInt(parts[0], 10)
  const dec = parts.length === 2 ? parseInt((parts[1] + '00').slice(0, 2), 10) : 0
  const fen = yuan * 100 + dec
  if (fen <= 0 || fen > 5000000) {
    item.priceFen = fen
    item.anomaly = true
    item.anomalyReason = '金额须大于 ¥0 且不超过 ¥50,000'
    return
  }
  item.priceFen = fen
  item.anomaly = false
  item.anomalyReason = ''
}

async function runMenuConfirm() {
  if (busy.value || menuItems.value.length === 0) return
  const bad = menuItems.value.find((x) => x.anomaly || !x.priceFen || x.priceFen <= 0)
  if (bad) return toast('请先修正标红异常价格：' + bad.name)
  busy.value = true
  try {
    const r = await confirmAiMenu(
      menuItems.value.map((x) => ({
        categoryName: x.categoryName,
        name: x.name,
        priceFen: Number(x.priceFen || 0),
        canStore: !!x.canStore,
      })),
    )
    toast('成功导入 ' + r.createdProducts + ' 款酒（跳过同名 ' + r.skippedDuplicates + '）')
  } catch (e: any) {
    toast((e && e.message) || '导入失败')
  } finally {
    busy.value = false
  }
}

async function runTablesPreview() {
  if (busy.value) return
  busy.value = true
  try {
    const res = await previewAiTables(tableText.value)
    tableItems.value = (res.tables || []).map((tb) => ({
      ...tb,
      minSpendRaw: tb.anomaly ? '' : (tb.minSpendFen > 0 ? formatFenToInput(tb.minSpendFen) : '0'),
    }))
    const badCnt = tableItems.value.filter((x) => x.anomaly).length
    toast(badCnt > 0 ? '已解析 ' + res.totalCount + ' 张桌，标红 ' + badCnt + ' 张请核对低消' : '已解析 ' + res.totalCount + ' 张桌台')
  } catch (e: any) {
    toast((e && e.message) || '解析失败')
  } finally {
    busy.value = false
  }
}

/** Helium P1-2：桌台低消精确整数分核改（0 至 ¥100,000），杜绝异常低消静默清零建桌 */
function fixTableMinSpend(idx: number, ev: any) {
  const tb = tableItems.value[idx]
  if (!tb) return
  const raw = ev && ev.detail && ev.detail.value != null ? String(ev.detail.value) : ''
  tb.minSpendRaw = raw
  const t = raw.trim()
  if (t === '') {
    tb.minSpendFen = 0
    tb.anomaly = false
    tb.anomalyReason = ''
    return
  }
  if (!/^\d+(?:\.\d{1,2})?$/.test(t)) {
    tb.minSpendFen = 0
    tb.anomaly = true
    tb.anomalyReason = '请输入最多 2 位小数的非负低消金额'
    return
  }
  const parts = t.split('.')
  const yuan = parseInt(parts[0], 10)
  const dec = parts.length === 2 ? parseInt((parts[1] + '00').slice(0, 2), 10) : 0
  const fen = yuan * 100 + dec
  if (fen < 0 || fen > 10000000) {
    tb.minSpendFen = 0
    tb.anomaly = true
    tb.anomalyReason = '低消须在 ¥0 至 ¥100,000 之间'
    return
  }
  tb.minSpendFen = fen
  tb.anomaly = false
  tb.anomalyReason = ''
}

async function runTablesConfirm() {
  if (busy.value || tableItems.value.length === 0) return
  const bad = tableItems.value.find((x) => x.anomaly)
  if (bad) return toast('请先修正标红桌台低消：' + bad.tableNo)
  busy.value = true
  try {
    const r = await confirmAiTables(
      tableItems.value.map((x) => ({
        areaName: x.areaName,
        tableNo: x.tableNo,
        seats: Number(x.seats || 4),
        minSpendFen: Number(x.minSpendFen || 0),
      })),
    )
    toast('成功创建 ' + r.createdTables + ' 张桌台（跳过重号 ' + r.skippedDuplicates + '）')
  } catch (e: any) {
    toast((e && e.message) || '建桌失败')
  } finally {
    busy.value = false
  }
}

async function pickKycDoc(bizType: 'license' | 'id_front' | 'id_back' | 'bank_card' | 'store_front') {
  if (busy.value) return
  // Helium P2-14：选图前即同步加锁防连点连开多相册
  busy.value = true
  try {
    const path = await choosePhoto()
    if (!path) return
    const up = await uploadKycSensitiveFile(bizType, path)
    if (bizType === 'license') kyc.licenseFileId = up.fileId
    else if (bizType === 'id_front') kyc.idFrontFileId = up.fileId
    else if (bizType === 'id_back') kyc.idBackFileId = up.fileId
    else if (bizType === 'bank_card') kyc.bankCardFileId = up.fileId
    else if (bizType === 'store_front') kyc.storeFrontFileId = up.fileId
    toast('已加密上传')
  } catch (e: any) {
    toast((e && e.message) || '上传失败')
  } finally {
    busy.value = false
  }
}

async function saveAndPrecheckKyc() {
  if (busy.value) return
  busy.value = true
  try {
    const d = await saveKycApply({ ...kyc })
    // Helium P2-8：保存草稿后先清旧预审绿灯，防预审接口失败残留过时通过态
    kycChecks.value = []
    applyKycDetailToForm(d)
    const pre = await precheckKycApply()
    kycChecks.value = pre.checks || []
    if (kycDetail.value) {
      kycDetail.value.precheckStatus = pre.precheckStatus
      kycDetail.value.precheckJson = JSON.stringify(pre.checks || [])
    }
    toast(pre.passed ? 'AI+规则预审全部通过，可提交进件' : '部分项需补正，请按下方红灯提示完善')
  } catch (e: any) {
    toast((e && e.message) || '预审失败')
  } finally {
    busy.value = false
  }
}

async function doSubmitKyc() {
  if (busy.value) return
  busy.value = true
  try {
    const res = await submitKycApply()
    applyKycDetailToForm(res)
    if (res && res.status === 3) {
      toast('进件已通过并自动激活收款通道')
    } else if (res && res.status === 2) {
      toast('进件已提交，请法人微信扫码确认意愿')
    } else {
      toast('进件已提交通道审核')
    }
  } catch (e: any) {
    toast((e && e.message) || '提交失败')
  } finally {
    busy.value = false
  }
}

async function doSyncKyc() {
  if (busy.value) return
  busy.value = true
  try {
    applyKycDetailToForm(await syncKycApply())
    toast(kycDetail.value && kycDetail.value.status === 3 ? '通道已激活，扫码收款可用' : '当前待审核/待法人扫码确认')
  } catch (e: any) {
    toast((e && e.message) || '查询失败')
  } finally {
    busy.value = false
  }
}

function copySignUrl() {
  if (!kycDetail.value || !kycDetail.value.signUrl) return
  uni.setClipboardData({
    data: kycDetail.value.signUrl,
    success: () => toast('已复制法人扫码确认链接'),
  })
}

function enterWorkbench() {
  if (!getSession()) {
    toast('请先完成开店或登录')
    return
  }
  uni.reLaunch({ url: HOME_URL })
}

function backToLogin() {
  uni.reLaunch({ url: '/pages/login/index' })
}

onMounted(async () => {
  if (getSession()) {
    step.value = 2
    const epoch = shopEpoch
    try {
      const detail = await getKycApplyDetail()
      if (epoch === shopEpoch) {
        applyKycDetailToForm(detail)
      }
    } catch (_) {}
  }
})

onUnmounted(() => {
  clearTimer()
})
</script>

<template>
  <view class="ob-page" :style="`padding-top:${headPad}px;`">
    <view class="ob-head">
      <view>
        <view class="ob-title">1Kb 极速自助开店</view>
        <view class="ob-sub">30 秒建店 · AI 录酒单桌台 · 异步支付进件</view>
      </view>
      <text v-if="step > 1" class="ob-skip" @click="enterWorkbench">进工作台 ›</text>
      <text v-else class="ob-skip" @click="backToLogin">去登录 ›</text>
    </view>

    <view class="ob-steps">
      <view class="ob-step" :class="step === 1 ? 'ob-step-on' : ''" @click="goStep(1)">1. 极速开店</view>
      <view class="ob-step" :class="step === 2 ? 'ob-step-on' : ''" @click="goStep(2)">2. AI 建酒单</view>
      <view class="ob-step" :class="step === 3 ? 'ob-step-on' : ''" @click="goStep(3)">3. 通道进件</view>
    </view>

    <scroll-view scroll-y class="ob-scroll">
      <view class="ob-body">
        <view v-if="step === 1" class="ob-card">
          <view class="ob-field">
            <text class="ob-lbl">手机号</text>
            <input v-model="reg.phone" class="ob-input" type="number" maxlength="11" placeholder="店主登录手机号" placeholder-style="color:#545A6C" />
          </view>
          <view class="ob-field">
            <text class="ob-lbl">验证码</text>
            <input v-model="reg.smsCode" class="ob-input" type="number" maxlength="6" placeholder="6位短信验证码" placeholder-style="color:#545A6C" />
            <text class="ob-pill" @click="sendSms">{{ smsCool > 0 ? smsCool + 's' : (smsSending ? '发送中' : '获取验证码') }}</text>
          </view>
          <view class="ob-field">
            <text class="ob-lbl">酒吧名</text>
            <input v-model="reg.shopName" class="ob-input" type="text" maxlength="30" placeholder="2-30 字门店名称" placeholder-style="color:#545A6C" />
          </view>
          <view class="ob-field">
            <text class="ob-lbl">登录密码</text>
            <input v-model="reg.password" class="ob-input" type="text" :password="true" maxlength="16" placeholder="6-16 位初始密码" placeholder-style="color:#545A6C" />
          </view>
          <view class="ob-field">
            <text class="ob-lbl">邀请码</text>
            <input v-model="reg.inviteCode" class="ob-input" type="text" maxlength="16" placeholder="选填（渠道代理专属 8 位码）" placeholder-style="color:#545A6C" />
          </view>
          <view class="ob-cta" @click="doRegister">{{ busy ? '正在初始化门店…' : '立即开店（送 5 天全功能试用）' }}</view>
        </view>

        <view v-if="step === 2" class="ob-stack">
          <view class="ob-card">
            <view class="ob-sec-title">AI 拍酒单 / 粘贴酒单（核价后一键建库）</view>
            <textarea v-model="menuText" class="ob-textarea" placeholder="每行一款：酒名 价格，可用【分类名】分组" placeholder-style="color:#545A6C" />
            <view class="ob-row-btns">
              <view class="ob-btn-sec" @click="runMenuPreview">AI 解析预览</view>
              <view v-if="menuItems.length > 0" class="ob-btn-pri" @click="runMenuConfirm">确认一键导入</view>
            </view>
            <view v-if="menuItems.length > 0" class="ob-preview-list">
              <view v-for="(it, idx) in menuItems" :key="idx" class="ob-prev-row" :class="it.anomaly ? 'ob-prev-bad' : ''">
                <view class="ob-prev-main">
                  <text class="ob-prev-cat">{{ it.categoryName }}</text>
                  <text class="ob-prev-name">{{ it.name }}</text>
                </view>
                <view class="ob-prev-right">
                  <input
                    class="ob-price-in"
                    type="digit"
                    :value="it.priceRaw"
                    @input="fixMenuPrice(idx, $event)"
                  />
                  <text v-if="it.anomaly" class="ob-err-txt">{{ it.anomalyReason }}</text>
                </view>
              </view>
            </view>
          </view>

          <view class="ob-card">
            <view class="ob-sec-title">AI 报桌号（一句话批量建区建桌）</view>
            <textarea v-model="tableText" class="ob-textarea" placeholder="例：大厅 A1到A10 4人桌，包厢 V1到V3 10人桌 低消1500" placeholder-style="color:#545A6C" />
            <view class="ob-row-btns">
              <view class="ob-btn-sec" @click="runTablesPreview">解析桌台</view>
              <view v-if="tableItems.length > 0" class="ob-btn-pri" @click="runTablesConfirm">确认建桌 ({{ tableItems.length }})</view>
            </view>
            <view v-if="tableItems.length > 0" class="ob-preview-list">
              <view v-for="(tb, tidx) in tableItems" :key="tidx" class="ob-prev-row" :class="tb.anomaly ? 'ob-prev-bad' : ''">
                <view class="ob-prev-main">
                  <text class="ob-prev-name">{{ tb.areaName }} · {{ tb.tableNo }}</text>
                  <text class="ob-prev-cat">{{ tb.seats }}人桌 · 低消(元)</text>
                </view>
                <view class="ob-prev-right">
                  <input
                    class="ob-price-in"
                    type="digit"
                    :value="tb.minSpendRaw"
                    placeholder="0"
                    placeholder-style="color:#545A6C"
                    @input="fixTableMinSpend(tidx, $event)"
                  />
                  <text v-if="tb.anomaly" class="ob-err-txt">{{ tb.anomalyReason }}</text>
                </view>
              </view>
            </view>
          </view>

          <view class="ob-row-btns">
            <view class="ob-btn-sec" @click="enterWorkbench">先跳过进工作台</view>
            <view class="ob-btn-pri" @click="goStep(3)">下一步：开通扫码通道 ›</view>
          </view>
        </view>

        <view v-if="step === 3" class="ob-stack">
          <view v-if="kycDetail && kycDetail.status === 4" class="ob-card ob-sign-card">
            <view class="ob-sec-title">通道进件驳回需补正</view>
            <view class="ob-err-txt">{{ kycDetail.rejectReason || '请核对资料并重新保存预审后提交' }}</view>
          </view>

          <view class="ob-card">
            <view class="ob-sec-title">证照加密上传（AES-256-GCM 私有隔离，绝不进公开图库）</view>
            <view class="ob-doc-grid">
              <view class="ob-doc-btn" @click="pickKycDoc('license')">{{ kyc.licenseFileId ? '✓ 营业执照' : '+ 营业执照' }}</view>
              <view class="ob-doc-btn" @click="pickKycDoc('id_front')">{{ kyc.idFrontFileId ? '✓ 身份证人像' : '+ 身份证人像' }}</view>
              <view class="ob-doc-btn" @click="pickKycDoc('id_back')">{{ kyc.idBackFileId ? '✓ 身份证国徽' : '+ 身份证国徽' }}</view>
              <view class="ob-doc-btn" @click="pickKycDoc('bank_card')">{{ kyc.bankCardFileId ? '✓ 结算银行卡' : '+ 结算银行卡' }}</view>
              <view class="ob-doc-btn" @click="pickKycDoc('store_front')">{{ kyc.storeFrontFileId ? '✓ 门店门头照' : '+ 门店门头照' }}</view>
            </view>

            <view class="ob-field">
              <text class="ob-lbl">商户名</text>
              <input v-model="kyc.merchantName" class="ob-input" type="text" placeholder="营业执照主体名称" placeholder-style="color:#545A6C" />
            </view>
            <view class="ob-field">
              <text class="ob-lbl">信用码</text>
              <input v-model="kyc.creditCode" class="ob-input" type="text" maxlength="18" :placeholder="kycDetail && kycDetail.creditCodeMask ? '已保存 ' + kycDetail.creditCodeMask + '（留空不变）' : '18位统一社会信用代码'" placeholder-style="color:#545A6C" />
            </view>
            <view class="ob-field">
              <text class="ob-lbl">法人姓名</text>
              <input v-model="kyc.legalName" class="ob-input" type="text" :placeholder="kycDetail && kycDetail.legalNameMask ? '已保存 ' + kycDetail.legalNameMask + '（留空不变）' : '与身份证一致'" placeholder-style="color:#545A6C" />
            </view>
            <view class="ob-field">
              <text class="ob-lbl">身份证号</text>
              <input v-model="kyc.legalIdNo" class="ob-input" type="text" maxlength="18" :placeholder="kycDetail && kycDetail.legalIdMask ? '已保存 ' + kycDetail.legalIdMask + '（留空不变）' : '18位法人身份证号'" placeholder-style="color:#545A6C" />
            </view>
            <view class="ob-field">
              <text class="ob-lbl">银行卡号</text>
              <input v-model="kyc.bankNo" class="ob-input" type="number" maxlength="19" :placeholder="kycDetail && kycDetail.bankNoMask ? '已保存 ' + kycDetail.bankNoMask + '（留空不变）' : '结算银行卡号'" placeholder-style="color:#545A6C" />
            </view>
            <view class="ob-field">
              <text class="ob-lbl">开户银行</text>
              <input v-model="kyc.bankName" class="ob-input" type="text" placeholder="例：招商银行深圳分行" placeholder-style="color:#545A6C" />
            </view>

            <view class="ob-row-btns">
              <view class="ob-btn-sec" @click="saveAndPrecheckKyc">保存并 AI 预审</view>
              <view class="ob-btn-pri" @click="doSubmitKyc">提交通道进件</view>
            </view>

            <view v-if="kycChecks.length > 0" class="ob-checks">
              <view v-for="(c, idx) in kycChecks" :key="idx" class="ob-check-row">
                <text :style="c.status === 'PASS' ? 'color:#CFD6E6;' : 'color:#E06478;'">{{ c.status === 'PASS' ? '●' : '▲' }} {{ c.message }}</text>
              </view>
            </view>
          </view>

          <view v-if="kycDetail && kycDetail.status === 2 && kycDetail.signUrl" class="ob-card ob-sign-card">
            <view class="ob-sec-title">待法人微信扫码确认签约意愿</view>
            <view class="ob-sub">请由法人本人使用微信扫码完成意愿确认，确认通过后系统自动激活本店专属特约商户号。</view>
            <view class="ob-sign-url" @click="copySignUrl">{{ kycDetail.signUrl }}（点击复制链接）</view>
            <view class="ob-btn-sec" @click="doSyncKyc">刷新进件审核状态</view>
          </view>

          <view v-if="kycDetail && kycDetail.status === 3" class="ob-card">
            <view class="ob-sec-title">✓ 进件已通过 · 特约商户号 {{ kycDetail.subMchId }}</view>
            <view class="ob-cta" @click="enterWorkbench">立即进入门店工作台 ›</view>
          </view>
        </view>
      </view>
    </scroll-view>
  </view>
</template>

<style scoped>
.ob-page {
  height: 100vh;
  display: flex;
  flex-direction: column;
  overflow: hidden;
  background: #060609;
  color: #E5E8F0;
  box-sizing: border-box;
}
.ob-head {
  padding: 6px 16px 10px;
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.ob-title {
  font-size: 18px;
  font-weight: 600;
  color: #F4F6FA;
}
.ob-sub {
  font-size: 11px;
  color: #7D8498;
  margin-top: 2px;
}
.ob-skip {
  font-size: 12px;
  color: #CFD6E6;
  padding: 5px 10px;
  border-radius: 999px;
  background: #0F0F14;
  border: 0.5px solid rgba(255, 255, 255, 0.1);
  flex-shrink: 0;
  white-space: nowrap;
}
.ob-steps {
  padding: 0 16px 10px;
  display: flex;
  gap: 8px;
}
.ob-step {
  flex: 1;
  text-align: center;
  padding: 7px 0;
  border-radius: 10px;
  font-size: 11px;
  color: #7D8498;
  background: #0F0F14;
  border: 0.5px solid rgba(255, 255, 255, 0.06);
}
.ob-step-on {
  color: #F4F6FA;
  border-color: rgba(207, 214, 230, 0.4);
  background: rgba(207, 214, 230, 0.1);
}
.ob-scroll {
  flex: 1;
  height: 0;
  min-height: 0;
}
.ob-body {
  padding: 4px 16px calc(36px + env(safe-area-inset-bottom));
}
.ob-stack {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.ob-card {
  padding: 16px 14px;
  border-radius: 16px;
  background: #0F0F14;
  border: 0.5px solid rgba(255, 255, 255, 0.08);
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.ob-sec-title {
  font-size: 13px;
  font-weight: 600;
  color: #F4F6FA;
}
.ob-field {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 9px 12px;
  border-radius: 11px;
  background: rgba(255, 255, 255, 0.03);
  border: 0.5px solid rgba(255, 255, 255, 0.07);
}
.ob-lbl {
  width: 58px;
  font-size: 12px;
  color: #8E93A4;
}
.ob-input {
  flex: 1;
  font-size: 13px;
  color: #F4F6FA;
}
.ob-pill {
  font-size: 11px;
  color: #CFD6E6;
  padding: 4px 9px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.08);
  flex-shrink: 0;
  white-space: nowrap;
}
.ob-textarea {
  width: 100%;
  height: 92px;
  padding: 10px;
  box-sizing: border-box;
  border-radius: 11px;
  background: rgba(255, 255, 255, 0.03);
  border: 0.5px solid rgba(255, 255, 255, 0.08);
  color: #F4F6FA;
  font-size: 12px;
}
.ob-cta {
  margin-top: 4px;
  height: 44px;
  border-radius: 12px;
  background: linear-gradient(135deg, #C4253D, #8C1327);
  color: #FFFFFF;
  font-size: 14px;
  font-weight: 500;
  display: flex;
  align-items: center;
  justify-content: center;
}
.ob-row-btns {
  display: flex;
  gap: 10px;
}
.ob-btn-sec,
.ob-btn-pri {
  flex: 1;
  height: 38px;
  border-radius: 10px;
  font-size: 12px;
  font-weight: 500;
  display: flex;
  align-items: center;
  justify-content: center;
}
.ob-btn-sec {
  background: rgba(255, 255, 255, 0.08);
  color: #CFD6E6;
}
.ob-btn-pri {
  background: linear-gradient(135deg, #C4253D, #8C1327);
  color: #FFFFFF;
}
.ob-preview-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.ob-prev-row {
  padding: 8px 10px;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.03);
  border: 0.5px solid rgba(255, 255, 255, 0.06);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.ob-prev-bad {
  border-color: rgba(196, 37, 61, 0.75);
  background: rgba(196, 37, 61, 0.12);
}
.ob-prev-main {
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.ob-prev-cat {
  font-size: 10px;
  color: #7D8498;
}
.ob-prev-name {
  font-size: 12px;
  color: #F4F6FA;
}
.ob-prev-right {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 2px;
}
.ob-price-in {
  width: 72px;
  text-align: right;
  font-size: 13px;
  color: #CFD6E6;
  padding: 3px 6px;
  border-radius: 6px;
  background: rgba(255, 255, 255, 0.06);
}
.ob-err-txt {
  font-size: 10px;
  color: #E06478;
}
.ob-doc-grid {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.ob-doc-btn {
  padding: 8px 10px;
  border-radius: 10px;
  font-size: 11px;
  color: #CFD6E6;
  background: rgba(255, 255, 255, 0.05);
  border: 0.5px solid rgba(255, 255, 255, 0.1);
}
.ob-checks {
  display: flex;
  flex-direction: column;
  gap: 4px;
  font-size: 11px;
}
.ob-sign-card {
  border-color: rgba(196, 37, 61, 0.45);
}
.ob-sign-url {
  padding: 10px;
  border-radius: 10px;
  background: #FFFFFF;
  color: #0F0F14;
  font-size: 11px;
  word-break: break-all;
}
</style>
