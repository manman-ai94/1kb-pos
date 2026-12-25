<script setup lang="ts">
// 1.0.0 Batch 3 加固（6A + Helium P1-6/P1-7/P2-9）：代理商独立手机只读分润看板
import { onMounted, onUnmounted, reactive, ref } from 'vue'
import {
  agentLogin,
  agentLogout,
  agentSendSms,
  clearAgentToken,
  getAgentDashboard,
  getAgentLedger,
  getAgentPayouts,
  getAgentShops,
  getAgentToken,
  setAgentToken,
  type AgentDashboard,
  type AgentLedgerRow,
  type AgentPayoutRow,
  type AgentShopRow,
} from '@/api/bar/agent'

const authed = ref(false)
const loading = ref(false)
const smsSending = ref(false)
const tab = ref<'shops' | 'ledger' | 'payouts'>('shops')
const loginMode = ref<'pwd' | 'sms'>('pwd')
const smsCool = ref(0)
const form = reactive({ phone: '', password: '', smsCode: '' })
const dash = ref<AgentDashboard | null>(null)
const shops = ref<AgentShopRow[]>([])
const ledger = ref<AgentLedgerRow[]>([])
const payouts = ref<AgentPayoutRow[]>([])
let loadSeq = 0
let smsTimer: any = null

let headPad = 14
let capRight = 0
// #ifdef MP-WEIXIN
try {
  const w: any = (uni as any).getWindowInfo ? (uni as any).getWindowInfo() : uni.getSystemInfoSync()
  const r: any = uni.getMenuButtonBoundingClientRect()
  if (r && r.top > 0) headPad = Math.max(14, Math.round(r.top))
  if (r && r.left > 0 && w && w.windowWidth > 0) {
    capRight = Math.max(96, Math.round(w.windowWidth - r.left + 8))
  }
} catch (_) {
  capRight = 104
}
// #endif

function toast(msg: string) {
  uni.showToast({ title: msg, icon: 'none', duration: 2200 })
}

function clearData() {
  dash.value = null
  shops.value = []
  ledger.value = []
  payouts.value = []
}

function clearSmsTimer() {
  if (smsTimer) {
    clearInterval(smsTimer)
    smsTimer = null
  }
}

function fmtYuan(fen?: number | null): string {
  const n = Number(fen || 0) / 100
  const sign = n < 0 ? '-' : ''
  return sign + '¥' + Math.abs(n).toFixed(2)
}

function fmtBp(bp?: number | null): string {
  return ((Number(bp || 0)) / 100).toFixed(2) + '%'
}

function fmtDate(d: any): string {
  if (!d) return ''
  if (Array.isArray(d) && d.length >= 3) {
    const p = (v: number) => (v < 10 ? '0' + v : String(v))
    return `${d[0]}-${p(d[1])}-${p(d[2])}`
  }
  if (typeof d === 'number') {
    const dt = new Date(d < 1e12 ? d * 1000 : d)
    const p = (v: number) => (v < 10 ? '0' + v : String(v))
    return `${dt.getFullYear()}-${p(dt.getMonth() + 1)}-${p(dt.getDate())}`
  }
  return String(d).slice(0, 10)
}

async function loadAll(force = false) {
  if (loading.value && !force) return
  const seq = ++loadSeq
  loading.value = true
  try {
    const [d, s, l, p] = await Promise.all([
      getAgentDashboard(),
      getAgentShops(),
      getAgentLedger(),
      getAgentPayouts(),
    ])
    if (seq !== loadSeq) return
    dash.value = d
    shops.value = s || []
    ledger.value = l || []
    payouts.value = p || []
    authed.value = true
  } catch (e: any) {
    if (seq !== loadSeq) return
    if (e && e.code === 401) {
      authed.value = false
      clearData()
      clearAgentToken()
    } else {
      toast((e && e.message) || '加载失败')
    }
  } finally {
    if (seq === loadSeq) loading.value = false
  }
}

async function sendSms() {
  if (smsCool.value > 0 || smsSending.value) return
  if (!/^1\d{10}$/.test(form.phone.trim())) {
    toast('请输入 11 位手机号')
    return
  }
  smsSending.value = true
  try {
    const r = await agentSendSms(form.phone.trim())
    toast(r.mockCode ? '测试验证码：' + r.mockCode : '验证码已发送')
    clearSmsTimer()
    smsCool.value = 60
    smsTimer = setInterval(() => {
      smsCool.value = Math.max(0, smsCool.value - 1)
      if (smsCool.value <= 0) clearSmsTimer()
    }, 1000)
  } catch (e: any) {
    toast((e && e.message) || '发送失败')
  } finally {
    smsSending.value = false
  }
}

async function doLogin() {
  if (loading.value) return
  const ph = form.phone.trim()
  if (!/^1\d{10}$/.test(ph)) return toast('请输入 11 位手机号')
  if (loginMode.value === 'pwd' && !form.password) return toast('请输入密码')
  if (loginMode.value === 'sms' && !form.smsCode.trim()) return toast('请输入短信验证码')
  loading.value = true
  try {
    const res = await agentLogin(
      ph,
      loginMode.value === 'pwd' ? form.password : undefined,
      loginMode.value === 'sms' ? form.smsCode.trim() : undefined,
    )
    setAgentToken(res.agentToken)
    form.password = ''
    form.smsCode = ''
    await loadAll(true)
  } catch (e: any) {
    toast((e && e.message) || '登录失败')
  } finally {
    loading.value = false
  }
}

async function doLogout() {
  // Helium P1-6：先递增 loadSeq 彻底作废在途刷新请求，杜绝登出后看板被旧响应复活
  loadSeq++
  loading.value = false
  authed.value = false
  tab.value = 'shops'
  clearData()
  form.password = ''
  form.smsCode = ''
  try {
    await agentLogout()
  } catch (_) {
    clearAgentToken()
  }
}

function copyInvite() {
  if (!dash.value || !dash.value.inviteCode) return
  uni.setClipboardData({
    data: dash.value.inviteCode,
    success: () => toast('邀请码已复制'),
  })
}

function backToShopLogin() {
  uni.reLaunch({ url: '/pages/login/index' })
}

onMounted(() => {
  if (getAgentToken()) {
    loadAll()
  }
})

onUnmounted(() => {
  loadSeq++
  clearSmsTimer()
})
</script>

<template>
  <view class="ag-page" :style="`padding-top:${headPad}px;`">
    <view v-if="!authed" class="ag-login-wrap">
      <view class="ag-brand">
        <text class="ag-logo">1Kb</text>
        <text class="ag-badge">代理商只读分润端</text>
      </view>
      <view class="ag-sub">仅展示真实通道分润汇总与脱敏门店活跃态</view>

      <view class="ag-mode-row">
        <view class="ag-mode-btn" :class="loginMode === 'pwd' ? 'ag-mode-on' : ''" @click="loginMode = 'pwd'">密码登录</view>
        <view class="ag-mode-btn" :class="loginMode === 'sms' ? 'ag-mode-on' : ''" @click="loginMode = 'sms'">短信验证码</view>
      </view>

      <view class="ag-card">
        <view class="ag-field">
          <text class="ag-lbl">手机号</text>
          <input v-model="form.phone" class="ag-input" type="number" maxlength="11" placeholder="请输入代理手机号" placeholder-style="color:#545A6C" />
        </view>
        <view v-if="loginMode === 'pwd'" class="ag-field">
          <text class="ag-lbl">密码</text>
          <input v-model="form.password" class="ag-input" type="text" :password="true" placeholder="请输入登录密码" placeholder-style="color:#545A6C" @confirm="doLogin" />
        </view>
        <view v-else class="ag-field">
          <text class="ag-lbl">验证码</text>
          <input v-model="form.smsCode" class="ag-input" type="number" maxlength="6" placeholder="6位短信码" placeholder-style="color:#545A6C" @confirm="doLogin" />
          <text class="ag-sms-btn" @click="sendSms">{{ smsCool > 0 ? smsCool + 's' : (smsSending ? '发送中' : '获取验证码') }}</text>
        </view>
        <view class="ag-cta" @click="doLogin">{{ loading ? '正在验证…' : '进入分润看板 ›' }}</view>
      </view>

      <view class="ag-back-link" @click="backToShopLogin">返回门店收银登录 ›</view>
    </view>

    <scroll-view v-else scroll-y class="ag-scroll">
      <view class="ag-body" v-if="dash">
        <view class="ag-top-bar" :style="capRight > 0 ? `padding-right:${capRight}px;` : ''">
          <view class="ag-top-left">
            <view class="ag-name">{{ dash.name }}</view>
            <view class="ag-meta">直推分润 {{ fmtBp(dash.rateBp) }} · 冻结 {{ dash.settleFreezeDays }} 天</view>
          </view>
          <view class="ag-top-acts">
            <text class="ag-ghost-btn" @click="loadAll()">{{ loading ? '…' : '刷新' }}</text>
            <text class="ag-ghost-btn" @click="doLogout">退出</text>
          </view>
        </view>

        <view class="ag-invite-card" @click="copyInvite">
          <view>
            <view class="ag-k">我的专属裂变邀请码（新店 30 秒开店填此码永久锁绑）</view>
            <view class="ag-invite-code">{{ dash.inviteCode }}</view>
          </view>
          <view class="ag-copy-pill">一键复制</view>
        </view>

        <view class="ag-hero-card">
          <view class="ag-hero-row">
            <view>
              <view class="ag-k">{{ dash.currentMonth }} 本月累计分润（含今日预估）</view>
              <view class="ag-big-num">{{ fmtYuan(dash.monthCommissionFen) }}</view>
            </view>
            <view class="ag-right">
              <view class="ag-k">今日预估分润</view>
              <view class="ag-today-num">{{ fmtYuan(dash.todayEstimateCommissionFen) }}</view>
            </view>
          </view>
          <view class="ag-grid3">
            <view class="ag-cell">
              <view class="ag-k">本月真实净流水</view>
              <view class="ag-v">{{ fmtYuan(dash.monthNetFen) }}</view>
            </view>
            <view class="ag-cell">
              <view class="ag-k">可结 / 待打款</view>
              <view class="ag-v">{{ fmtYuan(dash.settleableCommissionFen + (dash.pendingPayoutFen || 0)) }}</view>
            </view>
            <view class="ag-cell">
              <view class="ag-k">累计已打款</view>
              <view class="ag-v">{{ fmtYuan(dash.paidCommissionFen) }}</view>
            </view>
          </view>
          <view v-if="dash.pendingPayoutFen > 0" class="ag-k" style="margin-top:8px;">
            其中已生成打款单待财务打款 {{ fmtYuan(dash.pendingPayoutFen) }}
          </view>
          <view v-if="dash.carryBalanceFen < 0" class="ag-carry-warn">
            含上期大额退款负余额待冲红 {{ fmtYuan(dash.carryBalanceFen) }}
          </view>
        </view>

        <view class="ag-stat-strip">
          <text class="ag-strip-txt">名下门店 {{ dash.shopCount }} 家</text>
          <text class="ag-strip-ok">活跃 {{ dash.activeShopCount }}</text>
          <text class="ag-strip-warn">近3日无流水 {{ dash.inactive3dShopCount }}</text>
        </view>

        <view class="ag-tabs">
          <view class="ag-tab" :class="tab === 'shops' ? 'ag-tab-on' : ''" @click="tab = 'shops'">名下门店 ({{ shops.length }})</view>
          <view class="ag-tab" :class="tab === 'ledger' ? 'ag-tab-on' : ''" @click="tab = 'ledger'">日分润账本</view>
          <view class="ag-tab" :class="tab === 'payouts' ? 'ag-tab-on' : ''" @click="tab = 'payouts'">打款记录</view>
        </view>

        <view v-if="tab === 'shops'" class="ag-list">
          <view v-if="shops.length === 0" class="ag-empty">暂未绑定直推门店，复制上方邀请码发给酒吧老板即可锁绑</view>
          <view v-for="(s, idx) in shops" :key="idx" class="ag-item">
            <view class="ag-item-top">
              <view class="ag-shop-title">
                <text class="ag-shop-name">{{ s.shopMaskName }}</text>
                <text class="ag-tag" :class="s.active3d ? 'ag-tag-ok' : 'ag-tag-warn'">{{ s.activityTag }}</text>
              </view>
              <text class="ag-route-pill">{{ s.payRouteReady ? '通道已通' : '待进件' }}</text>
            </view>
            <view class="ag-item-bot">
              <text class="ag-k">本月通道净额 {{ fmtYuan(s.monthNetFen) }}</text>
              <text class="ag-v-em">分润 {{ fmtYuan(s.monthCommissionFen) }}</text>
            </view>
          </view>
        </view>

        <view v-if="tab === 'ledger'" class="ag-list">
          <view v-if="ledger.length === 0" class="ag-empty">暂无 T+1 日账记录（次日 06:15 自动生成）</view>
          <view v-for="r in ledger" :key="r.id" class="ag-item">
            <view class="ag-item-top">
              <text class="ag-shop-name">{{ fmtDate(r.bizDate) }} · {{ r.shopMaskName }}</text>
              <text class="ag-v-em" :style="r.commissionFen < 0 ? 'color:#E06478;' : ''">{{ fmtYuan(r.commissionFen) }}</text>
            </view>
            <view class="ag-item-bot">
              <text class="ag-k">实收 {{ fmtYuan(r.channelGrossFen) }} / 退 {{ fmtYuan(r.channelRefundFen) }} / {{ fmtBp(r.rateBp) }}</text>
              <text class="ag-k">{{ r.status === 2 ? '已并入打款单' : '冻结/待结' }}</text>
            </view>
          </view>
        </view>

        <view v-if="tab === 'payouts'" class="ag-list">
          <view v-if="payouts.length === 0" class="ag-empty">暂无打款记录（每月 15 日结算过冻结期金额）</view>
          <view v-for="p in payouts" :key="p.id" class="ag-item">
            <view class="ag-item-top">
              <text class="ag-shop-name">{{ p.settleMonth }} · {{ p.payoutNo }}</text>
              <text class="ag-v-em">{{ fmtYuan(p.payableFen) }}</text>
            </view>
            <view class="ag-item-bot">
              <text class="ag-k">截至 {{ fmtDate(p.freezeCutoffDate) }} · {{ p.status === 1 ? '已打款/结转' : '待打款' }}</text>
              <text v-if="p.carryOutFen < 0" class="ag-k" style="color:#E06478;">滚转 {{ fmtYuan(p.carryOutFen) }}</text>
            </view>
          </view>
        </view>
      </view>
    </scroll-view>
  </view>
</template>

<style scoped>
.ag-page {
  height: 100vh;
  display: flex;
  flex-direction: column;
  overflow: hidden;
  background: #060609;
  color: #E5E8F0;
  box-sizing: border-box;
}
.ag-login-wrap {
  flex: 1;
  overflow-y: auto;
  padding: 48px 22px calc(32px + env(safe-area-inset-bottom));
}
.ag-brand {
  display: flex;
  align-items: center;
  gap: 10px;
}
.ag-logo {
  font-size: 28px;
  font-weight: 600;
  color: #F4F6FA;
  letter-spacing: 0.5px;
}
.ag-badge {
  font-size: 11px;
  padding: 3px 10px;
  border-radius: 999px;
  background: rgba(196, 37, 61, 0.16);
  color: #E06478;
  border: 0.5px solid rgba(196, 37, 61, 0.45);
}
.ag-sub {
  margin-top: 8px;
  font-size: 12px;
  color: #7D8498;
}
.ag-mode-row {
  margin-top: 24px;
  display: flex;
  gap: 10px;
}
.ag-mode-btn {
  padding: 7px 14px;
  border-radius: 999px;
  font-size: 12px;
  color: #8E93A4;
  background: #0F0F14;
  border: 0.5px solid rgba(255, 255, 255, 0.08);
}
.ag-mode-on {
  color: #F4F6FA;
  border-color: rgba(207, 214, 230, 0.45);
  background: rgba(207, 214, 230, 0.1);
}
.ag-card {
  margin-top: 14px;
  padding: 18px 16px;
  border-radius: 16px;
  background: #0F0F14;
  border: 0.5px solid rgba(255, 255, 255, 0.08);
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.ag-field {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 12px;
  border-radius: 12px;
  background: rgba(255, 255, 255, 0.03);
  border: 0.5px solid rgba(255, 255, 255, 0.07);
}
.ag-lbl {
  width: 52px;
  font-size: 12px;
  color: #8E93A4;
}
.ag-input {
  flex: 1;
  font-size: 14px;
  color: #F4F6FA;
}
.ag-sms-btn {
  font-size: 12px;
  color: #CFD6E6;
  padding: 4px 10px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.08);
  flex-shrink: 0;
  white-space: nowrap;
}
.ag-cta {
  margin-top: 6px;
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
.ag-back-link {
  margin-top: 22px;
  text-align: center;
  font-size: 12px;
  color: #7D8498;
}
.ag-scroll {
  flex: 1;
  height: 0;
  min-height: 0;
}
.ag-body {
  padding: 10px 16px calc(36px + env(safe-area-inset-bottom));
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.ag-top-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.ag-top-left {
  min-width: 0;
  flex: 1;
}
.ag-name {
  font-size: 17px;
  font-weight: 600;
  color: #F4F6FA;
}
.ag-meta {
  font-size: 11px;
  color: #8E93A4;
  margin-top: 2px;
}
.ag-top-acts {
  display: flex;
  gap: 8px;
  flex-shrink: 0;
  white-space: nowrap;
}
.ag-ghost-btn {
  font-size: 11px;
  padding: 5px 10px;
  border-radius: 999px;
  background: #0F0F14;
  color: #CFD6E6;
  border: 0.5px solid rgba(255, 255, 255, 0.1);
}
.ag-invite-card {
  padding: 12px 14px;
  border-radius: 14px;
  background: #0F0F14;
  border: 0.5px solid rgba(207, 214, 230, 0.16);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.ag-invite-code {
  margin-top: 4px;
  font-size: 18px;
  font-weight: 600;
  letter-spacing: 2px;
  color: #F4F6FA;
}
.ag-copy-pill {
  font-size: 11px;
  padding: 6px 12px;
  border-radius: 999px;
  background: rgba(207, 214, 230, 0.14);
  color: #E5E8F0;
  flex-shrink: 0;
  white-space: nowrap;
}
.ag-hero-card {
  padding: 16px 14px;
  border-radius: 16px;
  background: linear-gradient(160deg, #15151D 0%, #0D0D13 100%);
  border: 0.5px solid rgba(255, 255, 255, 0.09);
}
.ag-hero-row {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
}
.ag-big-num {
  margin-top: 4px;
  font-size: 26px;
  font-weight: 500;
  color: #F4F6FA;
}
.ag-today-num {
  margin-top: 4px;
  font-size: 16px;
  font-weight: 500;
  color: #CFD6E6;
}
.ag-right {
  text-align: right;
}
.ag-grid3 {
  margin-top: 14px;
  padding-top: 12px;
  border-top: 0.5px solid rgba(255, 255, 255, 0.07);
  display: flex;
  justify-content: space-between;
}
.ag-cell {
  flex: 1;
}
.ag-k {
  font-size: 10px;
  color: #7D8498;
}
.ag-v {
  margin-top: 3px;
  font-size: 13px;
  font-weight: 500;
  color: #CFD6E6;
}
.ag-v-em {
  font-size: 13px;
  font-weight: 600;
  color: #E5E8F0;
}
.ag-carry-warn {
  margin-top: 10px;
  font-size: 11px;
  color: #E06478;
}
.ag-stat-strip {
  padding: 10px 14px;
  border-radius: 12px;
  background: #0F0F14;
  border: 0.5px solid rgba(255, 255, 255, 0.06);
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 12px;
}
.ag-strip-txt {
  color: #CFD6E6;
}
.ag-strip-ok {
  color: #CFD6E6;
}
.ag-strip-warn {
  color: #E06478;
}
.ag-tabs {
  display: flex;
  gap: 8px;
}
.ag-tab {
  flex: 1;
  text-align: center;
  padding: 8px 0;
  border-radius: 10px;
  font-size: 12px;
  color: #7D8498;
  background: #0F0F14;
  border: 0.5px solid rgba(255, 255, 255, 0.06);
}
.ag-tab-on {
  color: #F4F6FA;
  border-color: rgba(207, 214, 230, 0.35);
  background: rgba(207, 214, 230, 0.09);
}
.ag-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.ag-empty {
  padding: 28px 16px;
  text-align: center;
  font-size: 12px;
  color: #7D8498;
  background: #0F0F14;
  border-radius: 14px;
}
.ag-item {
  padding: 12px 14px;
  border-radius: 14px;
  background: #0F0F14;
  border: 0.5px solid rgba(255, 255, 255, 0.07);
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.ag-item-top,
.ag-item-bot {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.ag-shop-title {
  display: flex;
  align-items: center;
  gap: 8px;
}
.ag-shop-name {
  font-size: 13px;
  font-weight: 500;
  color: #F4F6FA;
}
.ag-tag {
  font-size: 10px;
  padding: 2px 7px;
  border-radius: 999px;
}
.ag-tag-ok {
  background: rgba(207, 214, 230, 0.12);
  color: #CFD6E6;
}
.ag-tag-warn {
  background: rgba(196, 37, 61, 0.16);
  color: #E06478;
}
.ag-route-pill {
  font-size: 10px;
  color: #8E93A4;
}
</style>
