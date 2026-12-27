<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import dayjs from 'dayjs'
import { PlayCircleOutlined, ReloadOutlined, SaveOutlined } from '@ant-design/icons-vue'
import { message } from 'ant-design-vue'
import {
  getGlobalWaiverThreshold,
  getPlatformShops,
  getPlatformShopSubStatus,
  initPlatformShopTrial,
  manualRenewPlatformShop,
  runPlatformWaiver,
  savePlatformShopSub,
  setGlobalWaiverThreshold,
  type PlatformShopVO,
  type ShopSubStatusVO
} from '@/api/platform'
import { createRequestId } from '@/api/http'
import MoneyText from '@/components/MoneyText.vue'
import { fenToPlain, formatDateTime, formatYuan, yuanToFenStrict } from '@/utils/money'

defineOptions({ name: 'PlatformSub' })

const shopList = ref<PlatformShopVO[]>([])
const selectedTenantId = ref<number | undefined>(undefined)

// ---------- 全局门槛 + 月度免单考核 ----------
const globalThresholdFen = ref(6000000)
const globalThresholdInput = ref('60000')
const savingThreshold = ref(false)
const waiverMonth = ref(dayjs().subtract(1, 'month').format('YYYY-MM'))
const waiverIncludeMock = ref(false)
const waiverOnlySelected = ref(false)
const runningWaiver = ref(false)

async function loadGlobalThreshold() {
  const fen = await getGlobalWaiverThreshold()
  globalThresholdFen.value = fen
  globalThresholdInput.value = fenToPlain(fen)
}

async function saveGlobalThreshold() {
  const fen = yuanToFenStrict(globalThresholdInput.value, false)
  if (!fen) return message.error('请输入合法的正数金额（最多两位小数）')
  savingThreshold.value = true
  try {
    const saved = await setGlobalWaiverThreshold(fen)
    globalThresholdFen.value = saved
    globalThresholdInput.value = fenToPlain(saved)
    message.success(`全局月流水免单门槛已更新为 ${formatYuan(saved)}`)
    if (selectedTenantId.value) await loadShopSub()
  } finally {
    savingThreshold.value = false
  }
}

async function triggerWaiver() {
  if (!/^\d{4}-\d{2}$/.test(waiverMonth.value.trim())) {
    return message.error('考核月份格式须为 YYYY-MM')
  }
  runningWaiver.value = true
  try {
    await runPlatformWaiver({
      tenantId: waiverOnlySelected.value ? selectedTenantId.value : undefined,
      billingMonth: waiverMonth.value.trim(),
      includeMock: waiverIncludeMock.value
    })
    message.success(`${waiverMonth.value} 月度免单考核已执行`)
    if (selectedTenantId.value) await loadShopSub()
  } finally {
    runningWaiver.value = false
  }
}

// ---------- 单店订阅详情 ----------
const subLoading = ref(false)
const sub = ref<ShopSubStatusVO | null>(null)
const progressPct = computed(() => {
  if (!sub.value || !sub.value.effectiveThresholdFen) return 0
  const p = Math.floor((Math.max(0, sub.value.currentEffectiveNetFen) * 100) / sub.value.effectiveThresholdFen)
  return Math.min(100, Math.max(0, p))
})

async function loadShopSub() {
  if (!selectedTenantId.value) return
  subLoading.value = true
  try {
    sub.value = await getPlatformShopSubStatus(selectedTenantId.value)
  } finally {
    subLoading.value = false
  }
}

const trialModal = reactive({
  open: false,
  saving: false,
  planType: 'TRIAL_MONTHLY_WAIVE',
  baseAnnualYuan: '0'
})

async function submitInitTrial() {
  if (!selectedTenantId.value) return
  const baseFen = yuanToFenStrict(trialModal.baseAnnualYuan, true)
  if (baseFen === null) return message.error('年费金额格式不正确')
  trialModal.saving = true
  try {
    await initPlatformShopTrial({
      tenantId: selectedTenantId.value,
      planType: trialModal.planType,
      baseAnnualFeeFen: baseFen
    })
    message.success('已初始化 5 天全功能免费试用')
    trialModal.open = false
    await loadShopSub()
  } finally {
    trialModal.saving = false
  }
}

const saveModal = reactive({
  open: false,
  saving: false,
  planType: 'TRIAL_MONTHLY_WAIVE',
  baseAnnualYuan: '0',
  aiMonthlyYuan: '99',
  overrideThresholdYuan: '',
  clearOverride: false,
  status: 1,
  remark: ''
})

function openSaveSub() {
  if (!sub.value) return
  saveModal.planType = sub.value.planType || 'TRIAL_MONTHLY_WAIVE'
  saveModal.baseAnnualYuan = fenToPlain(sub.value.baseAnnualFeeFen)
  saveModal.aiMonthlyYuan = fenToPlain(sub.value.aiMonthlyFeeFen || 9900)
  saveModal.overrideThresholdYuan = sub.value.shopThresholdOverrideFen ? fenToPlain(sub.value.shopThresholdOverrideFen) : ''
  saveModal.clearOverride = false
  saveModal.status = sub.value.status ?? 1
  saveModal.remark = ''
  saveModal.open = true
}

async function submitSaveSub() {
  if (!selectedTenantId.value) return
  const baseFen = yuanToFenStrict(saveModal.baseAnnualYuan, true)
  const aiFen = yuanToFenStrict(saveModal.aiMonthlyYuan, false)
  if (baseFen === null || aiFen === null) return message.error('金额格式不正确')
  let thresholdFen: number | null | undefined = undefined
  if (!saveModal.clearOverride && saveModal.overrideThresholdYuan.trim()) {
    const parsed = yuanToFenStrict(saveModal.overrideThresholdYuan, false)
    if (!parsed) return message.error('单店门槛覆写金额格式不正确')
    thresholdFen = parsed
  }
  saveModal.saving = true
  try {
    await savePlatformShopSub({
      tenantId: selectedTenantId.value,
      planType: saveModal.planType,
      baseAnnualFeeFen: baseFen,
      aiMonthlyFeeFen: aiFen,
      monthlyThresholdFen: saveModal.clearOverride ? null : thresholdFen,
      clearThresholdOverride: saveModal.clearOverride,
      status: saveModal.status,
      remark: saveModal.remark.trim() || undefined
    })
    message.success('门店订阅方案已更新')
    saveModal.open = false
    await loadShopSub()
  } finally {
    saveModal.saving = false
  }
}

const renewModal = reactive({
  open: false,
  saving: false,
  kind: 1,
  periods: 1,
  amountYuan: '99',
  remark: ''
})

async function submitManualRenew() {
  if (!selectedTenantId.value) return
  const fen = yuanToFenStrict(renewModal.amountYuan, false)
  if (!fen) return message.error('请填写合法的实收金额')
  renewModal.saving = true
  try {
    await manualRenewPlatformShop({
      tenantId: selectedTenantId.value,
      kind: renewModal.kind,
      periods: renewModal.periods,
      amountFen: fen,
      remark: renewModal.remark.trim() || '平台对公人工补录续期',
      requestId: createRequestId('sub')
    })
    message.success('人工补录续期已生效')
    renewModal.open = false
    await loadShopSub()
  } finally {
    renewModal.saving = false
  }
}

const BILL_KIND: Record<number, string> = {
  1: 'AI 增值月费',
  2: '基础年费',
  3: '年费买断',
  4: '月流水达标免单'
}

onMounted(async () => {
  await loadGlobalThreshold()
  const res = await getPlatformShops({ pageNo: 1, pageSize: 100 })
  shopList.value = res.list || []
  if (shopList.value.length) {
    selectedTenantId.value = shopList.value[0].tenantId
    await loadShopSub()
  }
})
</script>

<template>
  <div class="kb-page">
    <div class="kb-page-head">
      <div>
        <h1 class="kb-page-title hidden md:block">订阅与满额免单</h1>
        <p class="kb-page-sub !mt-0 md:!mt-1.5">管理满额免月费门槛、执行月度真实通道考核，以及维护单店订阅与对公续期。</p>
      </div>
    </div>

    <!-- 全局规则区（双栏极简横线分段） -->
    <section class="grid grid-cols-1 gap-6 border-y border-[var(--kb-border)] py-6 lg:grid-cols-2 lg:divide-x lg:divide-[var(--kb-border)]">
      <div class="space-y-3 lg:pr-6">
        <div class="flex items-baseline justify-between">
          <div class="kb-section-title">平台月流水免单门槛</div>
          <span class="kb-num text-[14px] text-[var(--kb-muted)]">当前 {{ formatYuan(globalThresholdFen) }}</span>
        </div>
        <p class="m-0 text-[13.5px] text-[var(--kb-muted)]">
          默认 ¥60,000/月，仅统计真实通道净实收（含扫码储值），不计模拟、现金及迁店期初余额。
        </p>
        <div class="flex flex-wrap items-center gap-2.5 pt-1">
          <a-input v-model:value="globalThresholdInput" prefix="¥" class="w-[180px]" />
          <a-button type="primary" :loading="savingThreshold" @click="saveGlobalThreshold">
            <template #icon><SaveOutlined /></template>
            更新全局门槛
          </a-button>
        </div>
      </div>

      <div class="space-y-3 border-t border-[var(--kb-border)] pt-6 lg:border-t-0 lg:pt-0 lg:pl-6">
        <div class="kb-section-title">手动执行月度免单考核</div>
        <p class="m-0 text-[13.5px] text-[var(--kb-muted)]">
          按指定月份汇总真实通道净流水，达标门店自动延期 1 个月 AI 增值服务（支持幂等重跑）。
        </p>
        <div class="flex flex-wrap items-center gap-3 pt-1">
          <a-input v-model:value="waiverMonth" placeholder="YYYY-MM" class="w-[130px]" />
          <a-checkbox v-model:checked="waiverOnlySelected">仅当前门店</a-checkbox>
          <a-checkbox v-model:checked="waiverIncludeMock">联调含模拟</a-checkbox>
          <a-button type="primary" :loading="runningWaiver" class="sm:ml-auto" @click="triggerWaiver">
            <template #icon><PlayCircleOutlined /></template>
            执行考核
          </a-button>
        </div>
      </div>
    </section>

    <!-- 单店订阅运维区 -->
    <section class="space-y-6">
      <div class="kb-toolbar">
        <div class="flex flex-wrap items-center gap-2.5">
          <a-select
            v-model:value="selectedTenantId"
            show-search
            class="w-full sm:w-[270px]"
            placeholder="选择门店查看订阅状态"
            :options="shopList.map((s) => ({ value: s.tenantId, label: `${s.shopName} (#${s.tenantId})` }))"
            @change="loadShopSub"
          />
          <a-button :loading="subLoading" @click="loadShopSub">
            <template #icon><ReloadOutlined /></template>
            刷新
          </a-button>
        </div>
        <div class="flex flex-wrap items-center gap-2">
          <a-button @click="trialModal.open = true">初始化 5 天试用</a-button>
          <a-button @click="openSaveSub">调整方案与门槛</a-button>
          <a-button type="primary" @click="renewModal.open = true">对公补录续期</a-button>
        </div>
      </div>

      <a-spin :spinning="subLoading">
        <div v-if="sub" class="space-y-6">
          <div class="kb-metrics-ruler grid-cols-2 lg:grid-cols-4">
            <div class="kb-metric-item">
              <div class="kb-metric-label">订阅状态</div>
              <div class="kb-metric-val !text-[24px]" :class="sub.aiActive ? '' : 'is-crimson'">
                {{ sub.inTrial ? '5 天试用中' : sub.aiActive ? '增值生效中' : '未激活 / 到期' }}
              </div>
              <div class="kb-metric-sub">{{ sub.planType }}</div>
            </div>
            <div class="kb-metric-item">
              <div class="kb-metric-label">本月有效通道净流水（{{ sub.currentMonth }}）</div>
              <div class="kb-metric-val"><MoneyText :fen="sub.currentEffectiveNetFen" display /></div>
              <div class="kb-num kb-metric-sub">
                订单 {{ formatYuan(sub.currentOrderNetFen) }} + 储值 {{ formatYuan(sub.currentMemberTopupNetFen) }}
              </div>
            </div>
            <div class="kb-metric-item">
              <div class="kb-metric-label">免单达标进度</div>
              <div class="kb-metric-val" :class="{ 'is-emerald': sub.waiverReached }">
                {{ progressPct }}%
              </div>
              <div class="kb-num kb-metric-sub">
                目标 {{ formatYuan(sub.effectiveThresholdFen) }}{{ sub.shopThresholdOverrideFen ? '（单店覆写）' : '' }}
              </div>
            </div>
            <div class="kb-metric-item">
              <div class="kb-metric-label">服务到期时间</div>
              <div class="kb-num mt-2 text-[14.5px] text-[var(--kb-text)]">试用至 {{ formatDateTime(sub.trialEndAt) }}</div>
              <div class="kb-num mt-1 text-[14.5px] text-[var(--kb-text)]">增值至 {{ formatDateTime(sub.aiExpireAt) }}</div>
            </div>
          </div>

          <div>
            <div class="mb-3 kb-section-title">近期订阅与免单账单</div>
            <div class="kb-ledger">
              <vxe-table :data="sub.recentBills || []" border="none" show-overflow="tooltip">
                <vxe-column title="账单号" width="210">
                  <template #default="{ row }"><span class="kb-num">{{ row.billNo }}</span></template>
                </vxe-column>
                <vxe-column title="类型" width="145">
                  <template #default="{ row }">{{ BILL_KIND[row.kind] || `类型 ${row.kind}` }}</template>
                </vxe-column>
                <vxe-column field="periods" title="期数" width="80" align="right" />
                <vxe-column title="金额" width="135" align="right">
                  <template #default="{ row }"><MoneyText :fen="row.amountFen" /></template>
                </vxe-column>
                <vxe-column field="billingMonth" title="考核月" width="105" />
                <vxe-column title="有效期至" width="170">
                  <template #default="{ row }"><span class="kb-num">{{ formatDateTime(row.periodEndAt) }}</span></template>
                </vxe-column>
                <vxe-column field="remark" title="备注" min-width="180" />
              </vxe-table>
            </div>
          </div>
        </div>
      </a-spin>
    </section>

    <!-- 弹窗：初始化试用 -->
    <a-modal v-model:open="trialModal.open" title="初始化 5 天全功能试用" :confirm-loading="trialModal.saving" @ok="submitInitTrial">
      <div class="space-y-4 py-1">
        <div>
          <label class="kb-field-label">销售方案</label>
          <a-select
            v-model:value="trialModal.planType"
            style="width: 100%"
            :options="[
              { value: 'TRIAL_MONTHLY_WAIVE', label: '直客月免单轨（TRIAL_MONTHLY_WAIVE）' },
              { value: 'ANNUAL_BUYOUT', label: '年费买断轨（ANNUAL_BUYOUT，最低 ¥2,000/年）' }
            ]"
          />
        </div>
        <div>
          <label class="kb-field-label">基础年费（元，买断轨不可低于 2000）</label>
          <a-input v-model:value="trialModal.baseAnnualYuan" prefix="¥" />
        </div>
      </div>
    </a-modal>

    <!-- 弹窗：调整方案 / 门槛覆写 -->
    <a-modal v-model:open="saveModal.open" title="调整门店订阅配置与免单门槛" :confirm-loading="saveModal.saving" @ok="submitSaveSub">
      <div class="space-y-4 py-1">
        <div class="grid grid-cols-2 gap-3">
          <div>
            <label class="kb-field-label">方案类型</label>
            <a-select
              v-model:value="saveModal.planType"
              style="width: 100%"
              :options="[
                { value: 'TRIAL_MONTHLY_WAIVE', label: 'TRIAL_MONTHLY_WAIVE' },
                { value: 'ANNUAL_BUYOUT', label: 'ANNUAL_BUYOUT' }
              ]"
            />
          </div>
          <div>
            <label class="kb-field-label">状态</label>
            <a-select
              v-model:value="saveModal.status"
              style="width: 100%"
              :options="[
                { value: 1, label: '启用' },
                { value: 2, label: '停用' }
              ]"
            />
          </div>
        </div>
        <div class="grid grid-cols-2 gap-3">
          <div>
            <label class="kb-field-label">基础年费（元）</label>
            <a-input v-model:value="saveModal.baseAnnualYuan" prefix="¥" />
          </div>
          <div>
            <label class="kb-field-label">AI 增值月费（元）</label>
            <a-input v-model:value="saveModal.aiMonthlyYuan" prefix="¥" />
          </div>
        </div>
        <div>
          <label class="kb-field-label">单店免单月门槛覆写（元，留空沿用全局）</label>
          <a-input v-model:value="saveModal.overrideThresholdYuan" prefix="¥" :disabled="saveModal.clearOverride" placeholder="如 80000" />
          <a-checkbox v-model:checked="saveModal.clearOverride" class="mt-2">清除单店覆写，恢复跟随全局门槛</a-checkbox>
        </div>
        <div>
          <label class="kb-field-label">备注</label>
          <a-input v-model:value="saveModal.remark" />
        </div>
      </div>
    </a-modal>

    <!-- 弹窗：对公人工补录续期 -->
    <a-modal v-model:open="renewModal.open" title="对公人工补录续期" :confirm-loading="renewModal.saving" @ok="submitManualRenew">
      <div class="space-y-4 py-1">
        <div class="grid grid-cols-2 gap-3">
          <div>
            <label class="kb-field-label">缴费类型</label>
            <a-select
              v-model:value="renewModal.kind"
              style="width: 100%"
              :options="[
                { value: 1, label: 'AI 增值月费（按月）' },
                { value: 2, label: '基础收银年费（按年，≥¥2000）' },
                { value: 3, label: '年费买断（按年，≥¥2000）' }
              ]"
            />
          </div>
          <div>
            <label class="kb-field-label">期数（月/年）</label>
            <a-input-number v-model:value="renewModal.periods" :min="1" :max="12" style="width: 100%" />
          </div>
        </div>
        <div>
          <label class="kb-field-label">实收对公金额（元）</label>
          <a-input v-model:value="renewModal.amountYuan" prefix="¥" />
        </div>
        <div>
          <label class="kb-field-label">对公回单号/备注</label>
          <a-input v-model:value="renewModal.remark" placeholder="银行回单编号" />
        </div>
      </div>
    </a-modal>
  </div>
</template>
