<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import dayjs from 'dayjs'
import {
  AlertOutlined,
  DownloadOutlined,
  ReloadOutlined,
  RollbackOutlined
} from '@ant-design/icons-vue'
import { message, Modal } from 'ant-design-vue'
import MoneyText from '@/components/MoneyText.vue'
import { createRequestId, errorText } from '@/api/http'
import {
  exportCommissionApi,
  exportInventoryApi,
  exportMonthlyRevenueApi,
  exportShiftBlindApi,
  getBossBoardApi,
  getCurrentShiftApi,
  getLedgerEntriesApi,
  getLedgerSummaryApi,
  getPulseApi,
  listShiftsApi,
  listShopOrphansApi,
  refundShopOrphanApi,
  type BossBoardResp,
  type LedgerEntryRow,
  type LedgerSummaryResp,
  type PulseResp,
  type ShiftItem,
  type ShopOrphanRow
} from '@/api/shop'
import { formatYuan } from '@/utils/money'
import { useAuthStore } from '@/stores/auth'

defineOptions({ name: 'ShopFinance' })

const auth = useAuthStore()
const selectedMonth = ref(dayjs().format('YYYY-MM'))
const rangeMode = ref<'today' | 'week' | 'month'>('month')
const loading = ref(false)
const exportingKey = ref('')

const pulse = ref<PulseResp | null>(null)
const bossBoard = ref<BossBoardResp | null>(null)
const currentShift = ref<ShiftItem | null>(null)
const shifts = ref<ShiftItem[]>([])
const ledgerSummary = ref<LedgerSummaryResp | null>(null)
const ledgerEntries = ref<LedgerEntryRow[]>([])
const orphans = ref<ShopOrphanRow[]>([])
const activeTab = ref('shifts')

const writeBlocked = computed(() => auth.isReadOnly || !!auth.me?.frozen)

const feeExpenseFen = computed(() => {
  const cats = ledgerSummary.value?.categories || []
  return cats.find((c) => c.key === 'fee')?.amount ?? 0
})

const LEDGER_KEY_LABEL: Record<string, string> = {
  stock: '进货',
  fresh: '冰块水果',
  repair: '维修',
  other: '其他',
  rent: '房租',
  salary: '工资',
  utility: '水电',
  fixedOther: '其他固定',
  fee: '支付手续费'
}

const CHANNEL_LABEL: Record<string, string> = {
  wechat: '微信支付',
  alipay: '支付宝',
  allinpay: '通联聚合',
  lakala: '拉卡拉聚合',
  mock: '本地模拟'
}

const channelRows = computed(() => {
  const m = pulse.value?.methods || {}
  return [
    { key: '1', name: '微信收款（净）', fen: Number(m['1'] || 0) },
    { key: '2', name: '支付宝（净）', fen: Number(m['2'] || 0) },
    { key: '3', name: '现金（净）', fen: Number(m['3'] || 0) },
    { key: '4', name: '团购核销（净）', fen: Number(m['4'] || 0) },
    { key: '5', name: '会员卡扣款（单列）', fen: Number(m['5'] || 0) }
  ]
})

async function loadAll() {
  loading.value = true
  try {
    const monthDate = `${selectedMonth.value}-01`
    const isCurrentMonth = selectedMonth.value === dayjs().format('YYYY-MM')
    const [pRes, bRes, curRes, shRes, lsRes, leRes, orpRes] = await Promise.allSettled([
      getPulseApi(
        rangeMode.value === 'month' && !isCurrentMonth
          ? { range: 'month', date: monthDate }
          : { range: rangeMode.value }
      ),
      getBossBoardApi(),
      getCurrentShiftApi(),
      listShiftsApi(),
      getLedgerSummaryApi(selectedMonth.value),
      getLedgerEntriesApi(selectedMonth.value),
      listShopOrphansApi(true)
    ])
    pulse.value = pRes.status === 'fulfilled' ? pRes.value : null
    bossBoard.value = bRes.status === 'fulfilled' ? bRes.value : null
    currentShift.value = curRes.status === 'fulfilled' ? curRes.value : null
    shifts.value = shRes.status === 'fulfilled' ? shRes.value || [] : []
    ledgerSummary.value = lsRes.status === 'fulfilled' ? lsRes.value : null
    ledgerEntries.value = leRes.status === 'fulfilled' ? leRes.value || [] : []
    orphans.value = orpRes.status === 'fulfilled' ? orpRes.value || [] : []
  } finally {
    loading.value = false
  }
}

async function runExport(kind: 'rev' | 'shift' | 'inv' | 'comm') {
  exportingKey.value = kind
  try {
    const m = selectedMonth.value
    if (kind === 'rev') await exportMonthlyRevenueApi(m)
    else if (kind === 'shift') await exportShiftBlindApi(m)
    else if (kind === 'inv') {
      await exportInventoryApi({
        fromDate: `${m}-01`,
        toDate: dayjs(`${m}-01`).endOf('month').format('YYYY-MM-DD')
      })
    } else if (kind === 'comm') await exportCommissionApi(m)
    message.success('对账表 .xlsx 已生成下载')
  } catch (err) {
    message.error(errorText(err, '导出失败'))
  } finally {
    exportingKey.value = ''
  }
}

function confirmOrphanRefund(row: ShopOrphanRow) {
  if (writeBlocked.value) return
  Modal.confirm({
    title: '二次确认：原路退回通道孤儿单？',
    content: `将把通道单 ${row.txnNo || `#${row.id}`} 的 ${formatYuan(row.amount)} 原路退回给客人，退回后不可撤销。`,
    okText: '确认原路退回',
    okType: 'danger',
    cancelText: '取消',
    async onOk() {
      await refundShopOrphanApi({
        payTxnId: row.id,
        reason: '门店对账台核实孤儿单原路退回',
        requestId: createRequestId('sorp')
      })
      message.success('孤儿单已提交原路退回')
      await loadAll()
    }
  })
}

watch([selectedMonth, rangeMode], () => {
  loadAll()
})

onMounted(loadAll)
</script>

<template>
  <div class="space-y-4">
    <!-- 顶部标题与月份筛选 + 四大财务 .xlsx 一键导出 -->
    <div class="kb-card flex flex-wrap items-center justify-between gap-3 p-4">
      <div>
        <div class="text-[15px] font-semibold text-[var(--kb-text)]">财务对账总览与四大报表导出</div>
        <div class="mt-0.5 text-[12px] text-[var(--kb-muted)]">
          所有金额取自后端整数分，按营业日精准核算；支持白天打印切浅色主题与四大标准 .xlsx 一键导出
        </div>
      </div>
      <div class="flex flex-wrap items-center gap-2">
        <a-radio-group v-model:value="rangeMode" size="small" button-style="solid">
          <a-radio-button value="today">今日</a-radio-button>
          <a-radio-button value="week">本周</a-radio-button>
          <a-radio-button value="month">按月</a-radio-button>
        </a-radio-group>
        <input
          v-model="selectedMonth"
          type="month"
          class="rounded border border-[var(--kb-border-strong)] bg-[var(--kb-bg)] px-2.5 py-1 text-[12px] text-[var(--kb-text)] outline-none"
        />
        <a-button size="small" :loading="loading" @click="loadAll">
          <template #icon><ReloadOutlined /></template>
          刷新
        </a-button>
      </div>
    </div>

    <!-- 四大财务对账 .xlsx 一键导出条 -->
    <div class="kb-card p-4">
      <div class="mb-2.5 flex items-center justify-between">
        <span class="text-[13px] font-semibold text-[var(--kb-text)]">四大财务对账 .xlsx 一键导出（Apache Fesod 引擎 · 防公式注入）</span>
        <span class="text-[11px] text-[var(--kb-muted)]">导出月份：{{ selectedMonth }}</span>
      </div>
      <div class="grid grid-cols-1 gap-2.5 sm:grid-cols-2 lg:grid-cols-4">
        <a-button block :loading="exportingKey === 'rev'" @click="runExport('rev')">
          <template #icon><DownloadOutlined /></template>
          ① 月度实收与收款退款总表
        </a-button>
        <a-button block :loading="exportingKey === 'shift'" @click="runExport('shift')">
          <template #icon><DownloadOutlined /></template>
          ② 交班盲盘与现金收支明细
        </a-button>
        <a-button block :loading="exportingKey === 'inv'" @click="runExport('inv')">
          <template #icon><DownloadOutlined /></template>
          ③ 进销存11类单据与盘点差异
        </a-button>
        <a-button block :loading="exportingKey === 'comm'" @click="runExport('comm')">
          <template #icon><DownloadOutlined /></template>
          ④ 员工月度业绩与提成核算表
        </a-button>
      </div>
    </div>

    <!-- 门店待处理通道孤儿单绯烟红预警 -->
    <div v-if="orphans.length > 0" class="rounded-lg border border-[var(--kb-crimson-border)] bg-[var(--kb-crimson-soft)] p-4">
      <div class="mb-2 flex items-center justify-between">
        <div class="flex items-center gap-2 text-[13px] font-semibold text-[var(--kb-crimson)]">
          <AlertOutlined />
          <span>发现 {{ orphans.length }} 笔待处理支付通道孤儿单（客人已扣款但未落单）</span>
        </div>
        <span class="text-[11px] text-[var(--kb-muted)]">核实无误后可一键原路退回</span>
      </div>
      <div class="space-y-1.5">
        <div
          v-for="o in orphans"
          :key="o.id"
          class="flex flex-wrap items-center justify-between gap-2 rounded border border-[var(--kb-crimson-border)] bg-[var(--kb-surface)] px-3 py-2 text-[12px]"
        >
          <div class="flex flex-wrap items-center gap-3">
            <span class="kb-badge is-crimson">{{ CHANNEL_LABEL[o.channel] || o.channel }}</span>
            <span class="kb-num font-semibold text-[var(--kb-crimson)]">{{ formatYuan(o.amount) }}</span>
            <span class="font-mono text-[11px] text-[var(--kb-text-2)]">{{ o.txnNo }}</span>
            <span class="text-[var(--kb-muted)]">{{ o.note || '超时关单后到账' }}</span>
          </div>
          <a-button
            size="small"
            danger
            :disabled="writeBlocked"
            @click="confirmOrphanRefund(o)"
          >
            <template #icon><RollbackOutlined /></template>
            原路退回
          </a-button>
        </div>
      </div>
    </div>

    <!-- 核心 KPI 四宫格 -->
    <div class="grid grid-cols-2 gap-3 lg:grid-cols-4">
      <div class="kb-card p-4">
        <div class="text-[12px] text-[var(--kb-muted)]">
          营业实收（不含卡扣）
          <span v-if="pulse?.bizPeriodLabel" class="ml-1 text-[11px]">{{ pulse.bizPeriodLabel }}</span>
        </div>
        <div class="mt-1.5 text-[24px] font-semibold">
          <MoneyText :fen="pulse?.rev ?? 0" />
        </div>
        <div class="mt-1 text-[11px] text-[var(--kb-muted)]">结清 {{ pulse?.orders ?? 0 }} 单</div>
      </div>
      <div class="kb-card p-4">
        <div class="text-[12px] text-[var(--kb-muted)]">会员储值实充本金</div>
        <div class="mt-1.5 text-[24px] font-semibold">
          <MoneyText :fen="pulse?.memberTopup ?? 0" />
        </div>
        <div class="mt-1 text-[11px] text-[var(--kb-muted)]">老店迁入 MIGRATION_INIT 不计入</div>
      </div>
      <div class="kb-card p-4">
        <div class="text-[12px] text-[var(--kb-muted)]">今日退款 / 期间赠酒优惠</div>
        <div class="mt-1.5 text-[24px] font-semibold">
          <MoneyText :fen="bossBoard?.refundAmount ?? 0" :danger="(bossBoard?.refundAmount || 0) > 0" />
        </div>
        <div class="mt-1 text-[11px] text-[var(--kb-muted)]">
          今日退款 {{ bossBoard?.refundCount ?? 0 }} 笔 · 退单 {{ bossBoard?.voidCount ?? 0 }} 份 · 赠酒 {{ formatYuan(pulse?.giftAmount ?? 0) }}
        </div>
      </div>
      <div class="kb-card p-4">
        <div class="text-[12px] text-[var(--kb-muted)]">月度记账结余（{{ selectedMonth }}）</div>
        <div class="mt-1.5 text-[24px] font-semibold">
          <MoneyText v-if="ledgerSummary" :fen="ledgerSummary.balance ?? 0" />
          <span v-else class="text-[15px] text-[var(--kb-muted)]">未开通记账模块</span>
        </div>
        <div v-if="ledgerSummary" class="mt-1 text-[11px] text-[var(--kb-muted)]">
          月支出 {{ formatYuan(ledgerSummary.expense ?? 0) }}（含手续费 {{ formatYuan(feeExpenseFen) }}）
        </div>
      </div>
    </div>

    <!-- 收款渠道分项条 -->
    <div class="kb-card p-4">
      <div class="mb-2.5 flex items-center justify-between">
        <span class="text-[13px] font-semibold text-[var(--kb-text)]">收款渠道净实收拆解</span>
        <span v-if="currentShift" class="kb-badge">
          当前班次 #{{ currentShift.id }}（{{ currentShift.bizDate }}）进行中 · 备用金 {{ formatYuan(currentShift.floatAmount) }}
        </span>
      </div>
      <div class="grid grid-cols-2 gap-2.5 sm:grid-cols-5">
        <div
          v-for="ch in channelRows"
          :key="ch.key"
          class="rounded border border-[var(--kb-border)] bg-[var(--kb-elevated)] px-3 py-2.5"
        >
          <div class="text-[11px] text-[var(--kb-muted)]">{{ ch.name }}</div>
          <div class="mt-1 text-[16px] font-semibold">
            <MoneyText :fen="ch.fen" />
          </div>
        </div>
      </div>
    </div>

    <!-- 交班盲盘历史 & 记账支出明细 VxeTable -->
    <div class="kb-card p-4">
      <a-tabs v-model:activeKey="activeTab" size="small">
        <a-tab-pane key="shifts" :tab="`历史交班盲盘台账 (${shifts.length})`">
          <vxe-table
            :data="shifts"
            border="inner"
            size="small"
            height="360"
            :scroll-y="{ enabled: true, gt: 30 }"
            :loading="loading"
          >
            <vxe-column field="id" title="班次ID" width="84" />
            <vxe-column field="bizDate" title="营业日" width="110" />
            <vxe-column title="盲盘状态" width="120">
              <template #default="{ row }">
                <span v-if="row.acceptPending" class="kb-badge is-crimson">待老板验收</span>
                <span v-else class="kb-badge">{{ row.blind ? '盲盘已验' : '明盘' }}</span>
              </template>
            </vxe-column>
            <vxe-column title="本班净实收" width="130" align="right">
              <template #default="{ row }">
                <span v-if="row.acceptPending && !auth.me?.owner" class="text-[var(--kb-muted)]">待验收</span>
                <MoneyText v-else-if="row.receivedAmount != null || row.report?.received != null" :fen="row.receivedAmount ?? row.report?.received ?? 0" />
                <span v-else class="text-[var(--kb-muted)]">—</span>
              </template>
            </vxe-column>
            <vxe-column title="备用金" width="110" align="right">
              <template #default="{ row }"><MoneyText :fen="row.floatAmount ?? 0" /></template>
            </vxe-column>
            <vxe-column title="实点现金" width="120" align="right">
              <template #default="{ row }">
                <MoneyText v-if="row.cashCounted != null" :fen="row.cashCounted" />
                <span v-else class="text-[var(--kb-muted)]">—</span>
              </template>
            </vxe-column>
            <vxe-column title="现金差额" width="120" align="right">
              <template #default="{ row }">
                <span v-if="row.acceptPending && !auth.me?.owner" class="text-[var(--kb-muted)]">待验收</span>
                <MoneyText v-else-if="row.cashDiff != null" :fen="row.cashDiff" :danger="row.cashDiff < 0" />
                <span v-else class="text-[var(--kb-muted)]">—</span>
              </template>
            </vxe-column>
            <vxe-column field="closedByName" title="交班人" width="110" />
            <vxe-column field="closedAt" title="交班时间" min-width="150" />
          </vxe-table>
        </a-tab-pane>

        <a-tab-pane key="ledger" :tab="`月度开销与现金支出 (${ledgerEntries.length})`">
          <vxe-table
            :data="ledgerEntries"
            border="inner"
            size="small"
            height="360"
            :scroll-y="{ enabled: true, gt: 30 }"
            :loading="loading"
          >
            <vxe-column field="date" title="营业日" width="110" />
            <vxe-column title="来源" width="100">
              <template #default="{ row }">
                <span class="kb-badge">{{ row.source === 'cash' ? '钱箱现金' : '零散记账' }}</span>
              </template>
            </vxe-column>
            <vxe-column title="类别" width="100">
              <template #default="{ row }">{{ LEDGER_KEY_LABEL[row.key || ''] || row.key || '其他' }}</template>
            </vxe-column>
            <vxe-column title="支出金额" width="130" align="right">
              <template #default="{ row }">
                <span :class="row.removed || row.removedAt ? 'line-through opacity-50' : ''">
                  <MoneyText :fen="row.amount" />
                </span>
              </template>
            </vxe-column>
            <vxe-column field="note" title="备注说明" min-width="180" />
            <vxe-column field="spentByName" title="经手人" width="100" />
            <vxe-column title="状态" width="90">
              <template #default="{ row }">
                <span v-if="row.removed || row.removedAt" class="text-[11px] text-[var(--kb-muted)]">已作废</span>
                <span v-else class="kb-badge">有效</span>
              </template>
            </vxe-column>
          </vxe-table>
        </a-tab-pane>
      </a-tabs>
    </div>
  </div>
</template>
