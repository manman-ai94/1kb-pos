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
    message.success(`${waiverMonth.value} 月度真实通道免单考核已执行（幂等防重）`)
    if (selectedTenantId.value) await loadShopSub()
  } finally {
    runningWaiver.value = false
  }
}

// ---------- 单店订阅详情 & 配置 & 对公补录 ----------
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

// 初始化 5 天试用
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
    message.success('已为门店初始化 5 天全功能免费试用')
    trialModal.open = false
    await loadShopSub()
  } finally {
    trialModal.saving = false
  }
}

// 编辑订阅配置 / 单店门槛覆写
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

// 对公人工补录续期
const renewModal = reactive({
  open: false,
  saving: false,
  kind: 2,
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
  1: '基础年费',
  2: 'AI 增值月费',
  3: '月流水达标免单',
  4: '年费买断'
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
  <div class="space-y-4">
    <!-- 全局免单门槛与月度考核控制台 -->
    <div class="grid grid-cols-1 gap-4 lg:grid-cols-2">
      <div class="kb-panel space-y-3 p-4">
        <div class="text-sm font-semibold">平台全局月流水免 ¥99 订阅费门槛</div>
        <div class="text-xs text-[var(--kb-muted)]">
          默认 ¥60,000/月（真实通道净实收含扫码储值，严禁计入模拟/现金/线下储值与迁店期初余额）。
        </div>
        <div class="flex items-center gap-2">
          <a-input v-model:value="globalThresholdInput" prefix="¥" style="width: 180px" />
          <a-button type="primary" :loading="savingThreshold" @click="saveGlobalThreshold">
            <template #icon><SaveOutlined /></template>
            更新全局门槛
          </a-button>
          <span class="kb-num ml-auto text-xs text-[var(--kb-muted)]">当前：{{ formatYuan(globalThresholdFen) }}</span>
        </div>
      </div>

      <div class="kb-panel space-y-3 p-4">
        <div class="text-sm font-semibold">手动触发月度真实通道免单考核</div>
        <div class="flex flex-wrap items-center gap-2.5">
          <a-input v-model:value="waiverMonth" placeholder="YYYY-MM" style="width: 120px" />
          <a-checkbox v-model:checked="waiverOnlySelected">仅当前选中门店</a-checkbox>
          <a-checkbox v-model:checked="waiverIncludeMock">联调含 mock</a-checkbox>
          <a-button type="primary" :loading="runningWaiver" class="ml-auto" @click="triggerWaiver">
            <template #icon><PlayCircleOutlined /></template>
            执行考核
          </a-button>
        </div>
      </div>
    </div>

    <!-- 单店订阅状态与运维台 -->
    <div class="kb-panel space-y-4 p-4">
      <div class="flex flex-wrap items-center gap-2.5">
        <a-select
          v-model:value="selectedTenantId"
          show-search
          style="width: 260px"
          placeholder="选择门店查看订阅状态"
          :options="shopList.map((s) => ({ value: s.tenantId, label: `#${s.tenantId} ${s.shopName}` }))"
          @change="loadShopSub"
        />
        <a-button :loading="subLoading" @click="loadShopSub">
          <template #icon><ReloadOutlined /></template>
          刷新
        </a-button>
        <div class="ml-auto flex flex-wrap gap-2">
          <a-button @click="trialModal.open = true">初始化 5 天试用</a-button>
          <a-button @click="openSaveSub">调整方案/单店门槛</a-button>
          <a-button type="primary" @click="renewModal.open = true">对公人工补录续期</a-button>
        </div>
      </div>

      <a-spin :spinning="subLoading">
        <div v-if="sub" class="space-y-4">
          <div class="kb-card-strip grid-cols-2 lg:grid-cols-4">
            <div class="kb-kpi-cell">
              <div class="kb-kpi-label">订阅模式与状态</div>
              <div class="mt-1 flex items-center gap-2">
                <span class="kb-badge" :class="sub.aiActive ? 'is-ok' : 'is-crimson'">
                  {{ sub.inTrial ? '5天试用中' : sub.aiActive ? '增值生效中' : '未激活/已到期' }}
                </span>
                <span class="text-xs text-[var(--kb-muted)]">{{ sub.planType }}</span>
              </div>
            </div>
            <div class="kb-kpi-cell">
              <div class="kb-kpi-label">本月真实通道有效净流水（{{ sub.currentMonth }}）</div>
              <div class="kb-kpi-val"><MoneyText :fen="sub.currentEffectiveNetFen" /></div>
              <div class="kb-num mt-1 text-[11px] text-[var(--kb-muted)]">
                订单 {{ formatYuan(sub.currentOrderNetFen) }} + 扫码储值 {{ formatYuan(sub.currentMemberTopupNetFen) }}
              </div>
            </div>
            <div class="kb-kpi-cell">
              <div class="kb-kpi-label">免单达标门槛进度</div>
              <div class="kb-kpi-val kb-num" :class="{ 'text-[var(--kb-emerald)]': sub.waiverReached }">
                {{ progressPct }}%
              </div>
              <div class="kb-num mt-1 text-[11px] text-[var(--kb-muted)]">
                目标 {{ formatYuan(sub.effectiveThresholdFen) }}
                <span v-if="sub.shopThresholdOverrideFen">（单店覆写）</span>
              </div>
            </div>
            <div class="kb-kpi-cell">
              <div class="kb-kpi-label">到期时间（对齐 06:00 营业日）</div>
              <div class="kb-num text-xs text-[var(--kb-text)]">试用至：{{ formatDateTime(sub.trialEndAt) }}</div>
              <div class="kb-num mt-1 text-xs text-[var(--kb-text)]">AI 至：{{ formatDateTime(sub.aiExpireAt) }}</div>
            </div>
          </div>

          <!-- 近期订阅账单 -->
          <div>
            <div class="mb-2 text-xs font-medium text-[var(--kb-muted)]">近期订阅与免单账单</div>
            <vxe-table :data="sub.recentBills || []" border="inner" stripe size="small" max-height="360">
              <vxe-column field="billNo" title="账单号" width="190">
                <template #default="{ row }"><span class="kb-num text-xs">{{ row.billNo }}</span></template>
              </vxe-column>
              <vxe-column title="类型" width="130">
                <template #default="{ row }">{{ BILL_KIND[row.kind] || `类型 ${row.kind}` }}</template>
              </vxe-column>
              <vxe-column field="periods" title="期数" width="70" align="right" />
              <vxe-column title="金额" width="120" align="right">
                <template #default="{ row }"><MoneyText :fen="row.amountFen" /></template>
              </vxe-column>
              <vxe-column field="billingMonth" title="考核月" width="95" />
              <vxe-column title="有效期至" width="155">
                <template #default="{ row }"><span class="kb-num text-xs">{{ formatDateTime(row.periodEndAt) }}</span></template>
              </vxe-column>
              <vxe-column field="remark" title="备注" min-width="180" />
            </vxe-table>
          </div>
        </div>
      </a-spin>
    </div>

    <!-- 弹窗：初始化试用 -->
    <a-modal v-model:open="trialModal.open" title="初始化 5 天全功能试用" :confirm-loading="trialModal.saving" @ok="submitInitTrial">
      <div class="space-y-3">
        <div>
          <div class="mb-1 text-xs text-[var(--kb-muted)]">销售方案</div>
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
          <div class="mb-1 text-xs text-[var(--kb-muted)]">基础年费（元，买断轨不可低于 2000）</div>
          <a-input v-model:value="trialModal.baseAnnualYuan" prefix="¥" />
        </div>
      </div>
    </a-modal>

    <!-- 弹窗：调整方案 / 门槛覆写 -->
    <a-modal v-model:open="saveModal.open" title="调整门店订阅配置与免单门槛" :confirm-loading="saveModal.saving" @ok="submitSaveSub">
      <div class="space-y-3">
        <div class="grid grid-cols-2 gap-3">
          <div>
            <div class="mb-1 text-xs text-[var(--kb-muted)]">方案类型</div>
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
            <div class="mb-1 text-xs text-[var(--kb-muted)]">状态</div>
            <a-select
              v-model:value="saveModal.status"
              style="width: 100%"
              :options="[
                { value: 1, label: '启用' },
                { value: 0, label: '停用' }
              ]"
            />
          </div>
        </div>
        <div class="grid grid-cols-2 gap-3">
          <div>
            <div class="mb-1 text-xs text-[var(--kb-muted)]">基础年费（元）</div>
            <a-input v-model:value="saveModal.baseAnnualYuan" prefix="¥" />
          </div>
          <div>
            <div class="mb-1 text-xs text-[var(--kb-muted)]">AI 增值月费（元）</div>
            <a-input v-model:value="saveModal.aiMonthlyYuan" prefix="¥" />
          </div>
        </div>
        <div>
          <div class="mb-1 text-xs text-[var(--kb-muted)]">单店免单月门槛覆写（元，留空沿用全局）</div>
          <a-input v-model:value="saveModal.overrideThresholdYuan" prefix="¥" :disabled="saveModal.clearOverride" placeholder="如 80000" />
          <a-checkbox v-model:checked="saveModal.clearOverride" class="mt-1.5">清除单店覆写，恢复跟随全局门槛</a-checkbox>
        </div>
        <div>
          <div class="mb-1 text-xs text-[var(--kb-muted)]">备注</div>
          <a-input v-model:value="saveModal.remark" />
        </div>
      </div>
    </a-modal>

    <!-- 弹窗：对公人工补录续期 -->
    <a-modal v-model:open="renewModal.open" title="对公人工补录续期" :confirm-loading="renewModal.saving" @ok="submitManualRenew">
      <div class="space-y-3">
        <div class="grid grid-cols-2 gap-3">
          <div>
            <div class="mb-1 text-xs text-[var(--kb-muted)]">缴费类型</div>
            <a-select
              v-model:value="renewModal.kind"
              style="width: 100%"
              :options="[
                { value: 2, label: 'AI 增值月费（按月）' },
                { value: 1, label: '基础收银年费（按年，≥¥2000）' },
                { value: 4, label: '年费买断（按年，≥¥2000）' }
              ]"
            />
          </div>
          <div>
            <div class="mb-1 text-xs text-[var(--kb-muted)]">期数（月/年）</div>
            <a-input-number v-model:value="renewModal.periods" :min="1" :max="12" style="width: 100%" />
          </div>
        </div>
        <div>
          <div class="mb-1 text-xs text-[var(--kb-muted)]">实收对公金额（元）</div>
          <a-input v-model:value="renewModal.amountYuan" prefix="¥" />
        </div>
        <div>
          <div class="mb-1 text-xs text-[var(--kb-muted)]">对公回单号/备注</div>
          <a-input v-model:value="renewModal.remark" placeholder="银行回单编号" />
        </div>
      </div>
    </a-modal>
  </div>
</template>
