<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import { me } from '@/utils/session'
import {
  getPayMethods,
  createPayMethod,
  updatePayMethod,
  togglePayMethod,
  deletePayMethod,
  type PayMethodItem,
} from '../api/payMethod'

const loading = ref(false)
const saving = ref(false)
const list = ref<PayMethodItem[]>([])

const isOwner = computed(() => !!me.owner)
const builtins = computed(() => list.value.filter((x) => x.builtin))
const customs = computed(() => list.value.filter((x) => !x.builtin))

// 新增 / 编辑弹窗
const editOpen = ref(false)
const editing = ref<PayMethodItem | null>(null)
const form = reactive({
  name: '',
  perfRatioText: '100',
  memberGiftPerfRatioText: '0',
  allowRefund: true,
  countInRev: true,
  posOrderOn: true,
  posTopupOn: false,
  scanOrderOn: false,
  scanTopupOn: false,
  enabled: true,
  sortText: '100',
})

// 删除确认弹层（全暗黑自绘，禁用 uni.showModal）
const deleteTarget = ref<PayMethodItem | null>(null)

let headPad = 14
let capRight = 0
// #ifdef MP-WEIXIN
try {
  const w: any = (uni as any).getWindowInfo ? (uni as any).getWindowInfo() : uni.getSystemInfoSync()
  const r: any = uni.getMenuButtonBoundingClientRect()
  if (r && r.top > 0) headPad = Math.max(14, Math.round(r.top))
  if (r && r.left > 0 && w && w.windowWidth > 0) capRight = Math.max(96, Math.round(w.windowWidth - r.left + 8))
} catch (_) { capRight = 104 }
// #endif

const isEditingBuiltin = computed(() => !!(editing.value && editing.value.builtin))
const editingLegacy = computed(() => (editing.value ? Number(editing.value.legacyMethod) : 90))
const isMemberEdit = computed(() => editingLegacy.value === 5)
const isGrouponEdit = computed(() => editingLegacy.value === 4)
const canTopupEdit = computed(() => !isMemberEdit.value && !isGrouponEdit.value && form.countInRev)
const canScanOrderEdit = computed(() => editingLegacy.value === 1 || editingLegacy.value === 2 || editingLegacy.value === 5)
const canScanTopupEdit = computed(() => editingLegacy.value === 1 || editingLegacy.value === 2)

function toast(title: string) {
  uni.showToast({ title, icon: 'none', duration: 2200 })
}

function val(e: any): string {
  return String((e && e.detail && e.detail.value) || '')
}

function goBack() {
  const pages = typeof getCurrentPages === 'function' ? getCurrentPages() : []
  const idx = pages.findIndex((p: any) => p && String(p.route || '').includes('pages/live62/index'))
  if (idx >= 0 && pages.length - 1 - idx > 0) {
    uni.navigateBack({ delta: pages.length - 1 - idx, fail: () => uni.reLaunch({ url: '/pages/live62/index' }) })
    return
  }
  uni.reLaunch({ url: '/pages/live62/index' })
}

async function loadAll() {
  loading.value = true
  try {
    list.value = (await getPayMethods()) || []
  } catch (e: any) {
    toast((e && e.message) || '加载支付方式失败')
  } finally {
    loading.value = false
  }
}

function sceneTags(m: PayMethodItem): string[] {
  const tags: string[] = []
  if (m.posOrderOn) tags.push('收银点单')
  if (m.posTopupOn) tags.push('收银充卡')
  if (m.scanOrderOn) tags.push('扫码点单')
  if (m.scanTopupOn) tags.push('扫码充卡')
  return tags
}

function openCreate() {
  if (!isOwner.value) return toast('仅店主可新增自定义支付方式')
  editing.value = null
  form.name = ''
  form.perfRatioText = '100'
  form.memberGiftPerfRatioText = '0'
  form.allowRefund = true
  form.countInRev = true
  form.posOrderOn = true
  form.posTopupOn = false
  form.scanOrderOn = false
  form.scanTopupOn = false
  form.enabled = true
  form.sortText = String(100 + customs.value.length * 10)
  editOpen.value = true
}

function openEdit(m: PayMethodItem) {
  if (!isOwner.value) return toast('仅店主可修改支付方式规则')
  editing.value = m
  form.name = m.name || ''
  form.perfRatioText = String(m.perfRatio != null ? m.perfRatio : 100)
  form.memberGiftPerfRatioText = String(m.memberGiftPerfRatio != null ? m.memberGiftPerfRatio : 0)
  form.allowRefund = m.allowRefund !== false
  form.countInRev = m.legacyMethod === 5 ? false : m.countInRev !== false
  form.posOrderOn = m.posOrderOn !== false
  form.posTopupOn = (m.legacyMethod === 4 || m.legacyMethod === 5) ? false : !!m.posTopupOn
  form.scanOrderOn = (m.legacyMethod === 1 || m.legacyMethod === 2 || m.legacyMethod === 5) ? !!m.scanOrderOn : false
  form.scanTopupOn = (m.legacyMethod === 1 || m.legacyMethod === 2) ? !!m.scanTopupOn : false
  form.enabled = m.enabled !== false
  form.sortText = String(m.sort != null ? m.sort : 100)
  editOpen.value = true
}

async function onQuickToggle(m: PayMethodItem) {
  if (!isOwner.value || saving.value) return
  saving.value = true
  try {
    await togglePayMethod(m.id, !m.enabled)
    toast(!m.enabled ? `已启用「${m.name}」` : `已停用「${m.name}」`)
    await loadAll()
  } catch (e: any) {
    toast((e && e.message) || '切换状态失败')
  } finally {
    saving.value = false
  }
}

function parseRatio(raw: string, label: string): number | null {
  const s = raw.trim()
  if (s === '') return null
  const n = Number(s)
  if (!Number.isInteger(n) || n < 0 || n > 100) {
    toast(`${label}须为 0–100 的整数`)
    return null
  }
  return n
}

async function onSave() {
  if (!isOwner.value || saving.value) return
  const nm = form.name.trim()
  if (!isEditingBuiltin.value) {
    if (!nm) return toast('请填写支付方式名称')
    if (nm.length > 20) return toast('名称最多 20 个字')
  }
  const ratio = parseRatio(form.perfRatioText, '业绩占比')
  if (ratio == null) return
  let giftRatio = 0
  if (isMemberEdit.value) {
    const gr = parseRatio(form.memberGiftPerfRatioText, '赠金业绩占比')
    if (gr == null) return
    giftRatio = gr
  }
  const sortNum = form.sortText.trim() === '' ? undefined : Number(form.sortText.trim())
  if (form.sortText.trim() !== '' && (!Number.isFinite(sortNum as number) || (sortNum as number) < 0)) {
    return toast('排序号须为非负数字')
  }
  saving.value = true
  try {
    const body = {
      name: isEditingBuiltin.value ? undefined : nm,
      perfRatio: ratio,
      memberGiftPerfRatio: isMemberEdit.value ? giftRatio : 0,
      allowRefund: form.allowRefund,
      countInRev: isMemberEdit.value ? false : form.countInRev,
      posOrderOn: form.posOrderOn,
      posTopupOn: canTopupEdit.value ? form.posTopupOn : false,
      scanOrderOn: canScanOrderEdit.value ? form.scanOrderOn : false,
      scanTopupOn: canScanTopupEdit.value ? form.scanTopupOn : false,
      enabled: form.enabled,
      sort: sortNum != null ? Math.round(sortNum) : undefined,
    }
    if (editing.value) {
      await updatePayMethod({ id: editing.value.id, ...body })
      toast('支付方式已更新')
    } else {
      await createPayMethod(body)
      toast('自定义支付方式已新增')
    }
    editOpen.value = false
    await loadAll()
  } catch (e: any) {
    toast((e && e.message) || '保存失败')
  } finally {
    saving.value = false
  }
}

function askDelete(m: PayMethodItem) {
  if (!isOwner.value || m.builtin || saving.value) return
  deleteTarget.value = m
}

async function confirmDelete() {
  const target = deleteTarget.value
  if (!target || saving.value) return
  saving.value = true
  try {
    await deletePayMethod(target.id)
    deleteTarget.value = null
    toast(`已删除「${target.name}」，历史账单不受影响`)
    await loadAll()
  } catch (e: any) {
    toast((e && e.message) || '删除失败')
  } finally {
    saving.value = false
  }
}

let firstMounted = false
onMounted(() => {
  firstMounted = true
  loadAll()
})

onShow(() => {
  if (firstMounted) loadAll()
})
</script>

<template>
  <view class="pm-page" data-qa="pay-method-page">
    <!-- 顶部栏 -->
    <view class="pm-head" :style="'padding-top:' + headPad + 'px;padding-right:' + Math.max(16, capRight) + 'px;'">
      <view class="pm-head-l">
        <view class="pm-back" data-qa="pm-back" @click="goBack">‹</view>
        <view class="pm-title-wrap">
          <text class="pm-title">支付方式</text>
          <text class="pm-sub pm-mono">内置 {{ builtins.length }} 项 · 自定义 {{ customs.length }} 项{{ isOwner ? '' : ' · 只读' }}</text>
        </view>
      </view>
    </view>

    <!-- 规则摘要条 -->
    <view class="pm-tip">
      <text class="pm-tip-t">业绩占比按收款入账瞬间冻结，只影响此后新单；自定义线下方式（如刷卡/公账）强制禁开客人扫码端，防逃单。</text>
    </view>

    <!-- 列表 -->
    <scroll-view scroll-y enhanced :show-scrollbar="false" class="pm-scroll" style="height:0;min-height:0;">
      <view class="pm-list">
        <view v-if="loading && !list.length" class="pm-empty">加载支付方式中…</view>

        <!-- 系统内置 6 项 -->
        <template v-if="builtins.length">
          <view class="pm-sec-head">
            <text class="pm-sec-t">系统内置（不可删除 · 美团与抖音独立开关）</text>
          </view>
          <view
            v-for="m in builtins"
            :key="m.id"
            class="pm-card"
            :class="!m.enabled ? 'pm-card-off' : ''"
            :data-qa="'pm-card-' + m.code"
          >
            <view class="pm-card-top">
              <view class="pm-card-l">
                <text class="pm-name">{{ m.name }}</text>
                <text class="pm-badge-bi">内置</text>
                <text class="pm-status" :class="m.enabled ? 'pm-status-on' : 'pm-status-off'">{{ m.enabled ? '启用中' : '已停用' }}</text>
              </view>
              <view v-if="isOwner" class="pm-tog" :class="m.enabled ? 'pm-tog-on' : ''" :data-qa="'pm-toggle-' + m.code" @click="onQuickToggle(m)">
                <view class="pm-knob"></view>
              </view>
            </view>

            <view class="pm-metrics">
              <text class="pm-chip pm-mono">{{ m.legacyMethod === 5 ? ('本金业绩 ' + m.perfRatio + '% · 赠金 ' + m.memberGiftPerfRatio + '%') : ('业绩占比 ' + m.perfRatio + '%') }}</text>
              <text class="pm-chip" :class="m.countInRev ? 'pm-chip-hi' : 'pm-chip-muted'">{{ m.countInRev ? '计入实收' : '不计实收' }}</text>
              <text class="pm-chip" :class="m.allowRefund ? '' : 'pm-chip-warn'">{{ m.allowRefund ? '允许退款' : '禁退款' }}</text>
            </view>

            <view class="pm-scenes">
              <text v-for="sc in sceneTags(m)" :key="sc" class="pm-scene">{{ sc }}</text>
              <text v-if="!sceneTags(m).length" class="pm-scene-none">所有业务场景已关闭</text>
            </view>

            <view v-if="isOwner" class="pm-actions">
              <text class="pm-sort pm-mono">排序 {{ m.sort }}</text>
              <view class="pm-act-group">
                <view class="pm-act-btn pm-act-edit" :data-qa="'pm-edit-' + m.code" @click="openEdit(m)">配置规则</view>
              </view>
            </view>
          </view>
        </template>

        <!-- 自定义线下收款 -->
        <view class="pm-sec-head" style="margin-top:6px;">
          <text class="pm-sec-t">自定义线下支付（POS刷卡 / 对公转账 / 团购平台补充等）</text>
        </view>
        <view v-if="!customs.length && !loading" class="pm-empty-card">
          <text class="pm-empty-t">暂无自定义支付方式</text>
          <text class="pm-empty-s">可新增「POS刷卡」「对公转账」「免单挂账」等，自由配置业绩占比与是否计入营业实收</text>
        </view>
        <view
          v-for="m in customs"
          :key="m.id"
          class="pm-card"
          :class="!m.enabled ? 'pm-card-off' : ''"
          :data-qa="'pm-card-' + m.id"
        >
          <view class="pm-card-top">
            <view class="pm-card-l">
              <text class="pm-name">{{ m.name }}</text>
              <text class="pm-badge-cu">自定义</text>
              <text class="pm-status" :class="m.enabled ? 'pm-status-on' : 'pm-status-off'">{{ m.enabled ? '启用中' : '已停用' }}</text>
            </view>
            <view v-if="isOwner" class="pm-tog" :class="m.enabled ? 'pm-tog-on' : ''" :data-qa="'pm-toggle-' + m.id" @click="onQuickToggle(m)">
              <view class="pm-knob"></view>
            </view>
          </view>

          <view class="pm-metrics">
            <text class="pm-chip pm-mono">业绩占比 {{ m.perfRatio }}%</text>
            <text class="pm-chip" :class="m.countInRev ? 'pm-chip-hi' : 'pm-chip-warn'">{{ m.countInRev ? '计入实收' : '不计实收（单列）' }}</text>
            <text class="pm-chip" :class="m.allowRefund ? '' : 'pm-chip-warn'">{{ m.allowRefund ? '允许退款' : '禁退款' }}</text>
          </view>

          <view class="pm-scenes">
            <text v-for="sc in sceneTags(m)" :key="sc" class="pm-scene">{{ sc }}</text>
            <text v-if="!sceneTags(m).length" class="pm-scene-none">所有业务场景已关闭</text>
          </view>

          <view v-if="isOwner" class="pm-actions">
            <text class="pm-sort pm-mono">排序 {{ m.sort }} · 扫码端已锁禁</text>
            <view class="pm-act-group">
              <view class="pm-act-btn pm-act-edit" :data-qa="'pm-edit-' + m.id" @click="openEdit(m)">编辑</view>
              <view class="pm-act-btn pm-act-del" :data-qa="'pm-del-' + m.id" @click="askDelete(m)">删除</view>
            </view>
          </view>
        </view>
      </view>
    </scroll-view>

    <!-- 底部操作栏（仅店主可新增） -->
    <view v-if="isOwner" class="pm-foot">
      <view class="pm-add-btn" data-qa="pm-create-btn" @click="openCreate">+ 新增自定义支付方式</view>
    </view>

    <!-- 新增 / 编辑抽屉弹层 -->
    <view v-if="editOpen" class="pm-mask" @click="editOpen = false">
      <view class="pm-sheet" @click.stop>
        <view class="pm-sh-head">
          <text class="pm-sh-title">{{ editing ? ('配置 · ' + editing.name) : '新增自定义支付方式' }}</text>
          <view class="pm-sh-close" @click="editOpen = false">关闭</view>
        </view>
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="pm-sh-scroll" style="max-height:72vh;">
          <view class="pm-sh-body">
            <!-- 名称 -->
            <view class="pm-field">
              <text class="pm-label">支付方式名称 {{ isEditingBuiltin ? '（内置项不可改名）' : '*' }}</text>
              <input
                v-if="!isEditingBuiltin"
                class="pm-input"
                :maxlength="20"
                :value="form.name"
                placeholder="如：POS刷卡 / 对公转账 / 霸王餐抵扣"
                placeholder-style="color:#5B6172"
                data-qa="pm-name-input"
                @input="form.name = val($event)"
              />
              <view v-else class="pm-input pm-input-ro">{{ form.name }}</view>
            </view>

            <!-- 业绩占比 -->
            <view class="pm-field">
              <view class="pm-label-row">
                <text class="pm-label">{{ isMemberEdit ? '会员本金业绩占比（0–100%）' : '业绩占比（0–100%，销售与营销共用）' }}</text>
                <view class="pm-quick-pills">
                  <view class="pm-qpill" :class="form.perfRatioText === '100' ? 'pm-qpill-on' : ''" @click="form.perfRatioText = '100'">100%</view>
                  <view class="pm-qpill" :class="form.perfRatioText === '50' ? 'pm-qpill-on' : ''" @click="form.perfRatioText = '50'">50%</view>
                  <view class="pm-qpill" :class="form.perfRatioText === '0' ? 'pm-qpill-on' : ''" @click="form.perfRatioText = '0'">0%</view>
                </view>
              </view>
              <input
                class="pm-input pm-mono"
                type="number"
                :maxlength="3"
                :value="form.perfRatioText"
                placeholder="0 到 100 整数"
                placeholder-style="color:#5B6172"
                data-qa="pm-ratio-input"
                @input="form.perfRatioText = val($event)"
              />
            </view>

            <!-- 会员赠金业绩占比 -->
            <view v-if="isMemberEdit" class="pm-field">
              <view class="pm-label-row">
                <text class="pm-label">会员赠金业绩占比（0–100%，默认 0%）</text>
                <view class="pm-quick-pills">
                  <view class="pm-qpill" :class="form.memberGiftPerfRatioText === '100' ? 'pm-qpill-on' : ''" @click="form.memberGiftPerfRatioText = '100'">100%</view>
                  <view class="pm-qpill" :class="form.memberGiftPerfRatioText === '50' ? 'pm-qpill-on' : ''" @click="form.memberGiftPerfRatioText = '50'">50%</view>
                  <view class="pm-qpill" :class="form.memberGiftPerfRatioText === '0' ? 'pm-qpill-on' : ''" @click="form.memberGiftPerfRatioText = '0'">0%</view>
                </view>
              </view>
              <input
                class="pm-input pm-mono"
                type="number"
                :maxlength="3"
                :value="form.memberGiftPerfRatioText"
                placeholder="0 到 100 整数"
                placeholder-style="color:#5B6172"
                data-qa="pm-gift-ratio-input"
                @input="form.memberGiftPerfRatioText = val($event)"
              />
            </view>

            <!-- 核心财务开关 -->
            <view class="pm-box">
              <view class="pm-sw-row" @click="form.enabled = !form.enabled">
                <view class="pm-sw-info">
                  <text class="pm-sw-t">启用总开关</text>
                  <text class="pm-sw-d">停用后各收银与扫码入口均不再可选，已结历史单不受影响</text>
                </view>
                <view class="pm-tog" :class="form.enabled ? 'pm-tog-on' : ''"><view class="pm-knob"></view></view>
              </view>

              <view class="pm-sw-row" @click="form.allowRefund = !form.allowRefund">
                <view class="pm-sw-info">
                  <text class="pm-sw-t">允许退款 / 冲回</text>
                  <text class="pm-sw-d">关闭后该方式收到的款项禁止单笔退款或原位全退冲回</text>
                </view>
                <view class="pm-tog" :class="form.allowRefund ? 'pm-tog-on' : ''"><view class="pm-knob"></view></view>
              </view>

              <view class="pm-sw-row" :class="isMemberEdit ? 'pm-sw-locked' : ''" @click="!isMemberEdit && (form.countInRev = !form.countInRev, !form.countInRev && (form.posTopupOn = false))">
                <view class="pm-sw-info">
                  <text class="pm-sw-t">计入营业实收</text>
                  <text class="pm-sw-d">{{ isMemberEdit ? '会员卡扣款锁定不计实收（充卡当日已计入进账）' : '关闭则不计入今日实收与脉搏曲线，在对账单单列「非实收/优惠」（同时不可用于会员充卡）' }}</text>
                </view>
                <view class="pm-tog" :class="form.countInRev ? 'pm-tog-on' : ''"><view class="pm-knob"></view></view>
              </view>
            </view>

            <!-- 业务场景开关 -->
            <view class="pm-box">
              <view class="pm-sw-row" @click="form.posOrderOn = !form.posOrderOn">
                <view class="pm-sw-info">
                  <text class="pm-sw-t">收银端点单收款</text>
                  <text class="pm-sw-d">{{ isGrouponEdit ? '关闭后该平台团购券核销将被拦截' : '开启后出现在结账页收款区' }}</text>
                </view>
                <view class="pm-tog" :class="form.posOrderOn ? 'pm-tog-on' : ''"><view class="pm-knob"></view></view>
              </view>

              <view class="pm-sw-row" :class="!canTopupEdit ? 'pm-sw-locked' : ''" @click="canTopupEdit && (form.posTopupOn = !form.posTopupOn)">
                <view class="pm-sw-info">
                  <text class="pm-sw-t">收银端会员充值</text>
                  <text class="pm-sw-d">{{ canTopupEdit ? '开启后会员办卡与充卡可选此收款方式' : (!form.countInRev ? '不计入实收的方式不可用于会员充卡' : '会员卡与团购券不可用于给会员卡充值') }}</text>
                </view>
                <view class="pm-tog" :class="form.posTopupOn ? 'pm-tog-on' : ''"><view class="pm-knob"></view></view>
              </view>

              <view class="pm-sw-row" :class="!canScanOrderEdit ? 'pm-sw-locked' : ''" @click="canScanOrderEdit && (form.scanOrderOn = !form.scanOrderOn)">
                <view class="pm-sw-info">
                  <text class="pm-sw-t">客人扫码点单支付</text>
                  <text class="pm-sw-d">{{ canScanOrderEdit ? '控制客人桌码点单页能否使用该方式付款' : '安全硬锁：线下与自定义方式禁开扫码端，防假点逃单' }}</text>
                </view>
                <view class="pm-tog" :class="form.scanOrderOn ? 'pm-tog-on' : ''"><view class="pm-knob"></view></view>
              </view>

              <view class="pm-sw-row" :class="!canScanTopupEdit ? 'pm-sw-locked' : ''" @click="canScanTopupEdit && (form.scanTopupOn = !form.scanTopupOn)">
                <view class="pm-sw-info">
                  <text class="pm-sw-t">客人扫码会员充值</text>
                  <text class="pm-sw-d">{{ canScanTopupEdit ? '控制客人扫码自助储值能否使用该通道' : '仅微信支付与支付宝支持客人端在线储值' }}</text>
                </view>
                <view class="pm-tog" :class="form.scanTopupOn ? 'pm-tog-on' : ''"><view class="pm-knob"></view></view>
              </view>
            </view>

            <!-- 排序 -->
            <view class="pm-field">
              <text class="pm-label">排序（数字越小越靠前）</text>
              <input
                class="pm-input pm-mono"
                type="number"
                :maxlength="5"
                :value="form.sortText"
                placeholder="如 100"
                placeholder-style="color:#5B6172"
                @input="form.sortText = val($event)"
              />
            </view>
          </view>
        </scroll-view>
        <view class="pm-sh-foot">
          <view class="pm-add-btn" data-qa="pm-save-btn" @click="onSave">{{ saving ? '保存中…' : '保存配置' }}</view>
        </view>
      </view>
    </view>

    <!-- 删除确认弹层 -->
    <view v-if="deleteTarget" class="pm-cfm-mask" @click="deleteTarget = null">
      <view class="pm-cfm-card" @click.stop>
        <text class="pm-cfm-title">删除自定义支付方式</text>
        <text class="pm-cfm-desc">确认删除「{{ deleteTarget.name }}」吗？删除后新单不可再选，但历史已结订单、退款记录与营业报表中的名称与金额将完整保留不受影响。</text>
        <view class="pm-cfm-acts">
          <view class="pm-cancel-btn pm-flex1" @click="deleteTarget = null">取消</view>
          <view class="pm-add-btn pm-flex1" data-qa="pm-del-confirm" @click="confirmDelete">{{ saving ? '删除中…' : '确认删除' }}</view>
        </view>
      </view>
    </view>
  </view>
</template>

<style scoped>
.pm-page { display: flex; flex-direction: column; width: 100%; height: 100vh; background: #060609; color: #F3F4F8; overflow: hidden; }
.pm-mono { font-variant-numeric: tabular-nums; font-family: "Outfit", -apple-system, BlinkMacSystemFont, "PingFang SC", sans-serif; }
.pm-head { display: flex; align-items: center; justify-content: space-between; padding: 14px 16px 10px; border-bottom: 1px solid rgba(255,255,255,0.07); flex-shrink: 0; }
.pm-head-l { display: flex; align-items: center; gap: 10px; }
.pm-back { width: 32px; height: 32px; border-radius: 999px; background: #14151D; border: 1px solid rgba(255,255,255,0.1); display: flex; align-items: center; justify-content: center; font-size: 18px; color: #CFD6E6; }
.pm-title-wrap { display: flex; flex-direction: column; }
.pm-title { font-size: 15px; font-weight: 600; color: #F3F4F8; }
.pm-sub { font-size: 10.5px; color: #8E93A4; margin-top: 1px; }

.pm-tip { padding: 8px 16px; background: #0B0B10; border-bottom: 1px solid rgba(255,255,255,0.06); flex-shrink: 0; }
.pm-tip-t { font-size: 11px; color: #8E93A4; line-height: 1.45; }

.pm-scroll { flex: 1; width: 100%; }
.pm-list { padding: 12px 16px 26px; display: flex; flex-direction: column; gap: 10px; }
.pm-sec-head { padding: 2px 2px 0; }
.pm-sec-t { font-size: 11px; color: #8E93A4; font-weight: 500; }
.pm-empty { padding: 48px 16px; text-align: center; font-size: 12px; color: #6E7487; }
.pm-empty-card { background: #0F0F14; border: 1px dashed rgba(255,255,255,0.12); border-radius: 14px; padding: 20px 16px; display: flex; flex-direction: column; align-items: center; gap: 5px; text-align: center; }
.pm-empty-t { font-size: 13px; color: #CFD6E6; font-weight: 500; }
.pm-empty-s { font-size: 11px; color: #6E7487; line-height: 1.45; }

.pm-card { background: #0F0F14; border: 1px solid rgba(255,255,255,0.08); border-radius: 14px; padding: 12px; display: flex; flex-direction: column; gap: 8px; }
.pm-card-off { opacity: 0.6; }
.pm-card-top { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.pm-card-l { display: flex; align-items: center; gap: 6px; min-width: 0; flex-wrap: wrap; }
.pm-name { font-size: 14.5px; font-weight: 600; color: #F3F4F8; }
.pm-badge-bi { font-size: 9.5px; padding: 1px 6px; border-radius: 999px; background: rgba(207,214,230,0.12); color: #CFD6E6; }
.pm-badge-cu { font-size: 9.5px; padding: 1px 6px; border-radius: 999px; background: rgba(196,37,61,0.18); color: #FF8DA3; }
.pm-status { font-size: 9.5px; padding: 1px 6px; border-radius: 999px; }
.pm-status-on { background: rgba(255,255,255,0.07); color: #E5E8F0; }
.pm-status-off { background: rgba(196,37,61,0.15); color: #FF8DA3; }

.pm-metrics { display: flex; flex-wrap: wrap; gap: 5px; }
.pm-chip { font-size: 10.5px; color: #B4BACB; padding: 2px 8px; border-radius: 8px; background: rgba(255,255,255,0.05); border: 1px solid rgba(255,255,255,0.06); }
.pm-chip-hi { color: #E5E8F0; background: rgba(207,214,230,0.12); border-color: rgba(207,214,230,0.2); }
.pm-chip-muted { color: #8E93A4; }
.pm-chip-warn { color: #FF8DA3; background: rgba(196,37,61,0.14); border-color: rgba(196,37,61,0.25); }

.pm-scenes { display: flex; flex-wrap: wrap; gap: 5px; }
.pm-scene { font-size: 10px; color: #9DA4B8; padding: 1px 7px; border-radius: 999px; background: #14151D; border: 1px solid rgba(255,255,255,0.07); }
.pm-scene-none { font-size: 10.5px; color: #6E7487; }

.pm-actions { display: flex; align-items: center; justify-content: space-between; gap: 8px; padding-top: 8px; border-top: 1px solid rgba(255,255,255,0.05); }
.pm-sort { font-size: 10px; color: #7C8296; }
.pm-act-group { display: flex; gap: 7px; }
.pm-act-btn { font-size: 11px; color: #CFD6E6; padding: 4px 11px; border-radius: 999px; background: rgba(255,255,255,0.06); border: 1px solid rgba(255,255,255,0.08); }
.pm-act-edit { background: rgba(207,214,230,0.14); color: #F3F4F8; border-color: rgba(207,214,230,0.24); font-weight: 500; }
.pm-act-del { color: #FF8DA3; border-color: rgba(196,37,61,0.25); background: rgba(196,37,61,0.1); }

.pm-foot { padding: 10px 16px; padding-bottom: max(14px, env(safe-area-inset-bottom)); background: #0B0B10; border-top: 1px solid rgba(255,255,255,0.08); flex-shrink: 0; }
.pm-add-btn { height: 42px; border-radius: 999px; background: linear-gradient(135deg, #C4253D, #8C1327); color: #F8FAFC; font-size: 13.5px; font-weight: 600; display: flex; align-items: center; justify-content: center; }
.pm-cancel-btn { height: 42px; padding: 0 18px; border-radius: 999px; background: #14151D; border: 1px solid rgba(255,255,255,0.12); color: #CFD6E6; font-size: 13px; display: flex; align-items: center; justify-content: center; }
.pm-flex1 { flex: 1; }

.pm-mask { position: fixed; inset: 0; z-index: 50; background: rgba(0,0,0,0.78); display: flex; align-items: flex-end; }
.pm-sheet { width: 100%; background: #0F0F14; border-top: 1px solid rgba(255,255,255,0.12); border-radius: 20px 20px 0 0; display: flex; flex-direction: column; overflow: hidden; }
.pm-sh-head { display: flex; align-items: center; justify-content: space-between; padding: 14px 16px; border-bottom: 1px solid rgba(255,255,255,0.08); flex-shrink: 0; }
.pm-sh-title { font-size: 14.5px; font-weight: 600; color: #F3F4F8; }
.pm-sh-close { font-size: 12px; color: #8E93A4; padding: 4px 10px; border-radius: 999px; background: rgba(255,255,255,0.06); }
.pm-sh-scroll { width: 100%; }
.pm-sh-body { padding: 14px 16px; display: flex; flex-direction: column; gap: 12px; }
.pm-sh-foot { padding: 10px 16px; padding-bottom: max(16px, env(safe-area-inset-bottom)); border-top: 1px solid rgba(255,255,255,0.07); background: #0B0B10; flex-shrink: 0; }

.pm-field { display: flex; flex-direction: column; gap: 5px; }
.pm-label-row { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.pm-label { font-size: 11px; color: #8E93A4; }
.pm-quick-pills { display: flex; gap: 5px; }
.pm-qpill { font-size: 10px; color: #9DA4B8; padding: 2px 7px; border-radius: 999px; background: rgba(255,255,255,0.06); border: 1px solid rgba(255,255,255,0.08); }
.pm-qpill-on { background: rgba(207,214,230,0.22); color: #F3F4F8; border-color: rgba(207,214,230,0.38); font-weight: 600; }
.pm-input { height: 38px; padding: 0 12px; border-radius: 10px; background: #08080D; border: 1px solid rgba(255,255,255,0.1); font-size: 13px; color: #F3F4F8; }
.pm-input-ro { display: flex; align-items: center; color: #9DA4B8; background: rgba(255,255,255,0.03); }

.pm-box { background: #0A0A0F; border: 1px solid rgba(255,255,255,0.07); border-radius: 12px; padding: 4px 12px; display: flex; flex-direction: column; }
.pm-sw-row { display: flex; align-items: center; justify-content: space-between; gap: 10px; padding: 9px 0; border-bottom: 1px solid rgba(255,255,255,0.05); }
.pm-sw-row:last-child { border-bottom: none; }
.pm-sw-locked { opacity: 0.48; }
.pm-sw-info { display: flex; flex-direction: column; gap: 2px; flex: 1; }
.pm-sw-t { font-size: 12.5px; color: #E5E8F0; }
.pm-sw-d { font-size: 10px; color: #7C8296; line-height: 1.4; }
.pm-tog { width: 42px; height: 24px; border-radius: 999px; background: rgba(255,255,255,0.12); padding: 2px; box-sizing: border-box; display: flex; align-items: center; flex-shrink: 0; }
.pm-tog-on { background: #C4253D; justify-content: flex-end; }
.pm-knob { width: 20px; height: 20px; border-radius: 999px; background: #F3F4F8; }

.pm-cfm-mask { position: fixed; inset: 0; z-index: 60; background: rgba(0,0,0,0.8); display: flex; align-items: center; justify-content: center; padding: 24px; }
.pm-cfm-card { width: 100%; max-width: 320px; background: #101018; border: 1px solid rgba(255,255,255,0.12); border-radius: 18px; padding: 18px; display: flex; flex-direction: column; gap: 12px; }
.pm-cfm-title { font-size: 15px; font-weight: 600; color: #F3F4F8; }
.pm-cfm-desc { font-size: 12px; color: #9DA4B8; line-height: 1.5; }
.pm-cfm-acts { display: flex; gap: 10px; margin-top: 4px; }
</style>
