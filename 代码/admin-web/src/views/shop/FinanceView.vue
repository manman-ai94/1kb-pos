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
  <div class="kb-page">
    <!-- 无框大字阶页头 -->
    <div class="kb-page-head">
      <div>
        <h1 class="kb-page-title hidden md:block">财务对账总览</h1>
        <p class="kb-page-sub !mt-0 md:!mt-1.5">按营业日精准核算实收、交班盲盘与开销，支持导出标准对账表及浅色打印。</p>
      </div>
      <div class="flex flex-wrap items-center gap-2.5">
        <div class="kb-seg-group">
          <button type="button" class="kb-seg-btn" :class="{ 'is-active': rangeMode === 'today' }" @click="rangeMode = 'today'">今日</button>
          <button type="button" class="kb-seg-btn" :class="{ 'is-active': rangeMode === 'week' }" @click="rangeMode = 'week'">本周</button>
          <button type="button" class="kb-seg-btn" :class="{ 'is-active': rangeMode === 'month' }" @click="rangeMode = 'month'">按月</button>
        </div>
        <input v-model="selectedMonth" type="month" class="kb-month-input" />
        <a-button :loading="loading" @click="loadAll">
          <template #icon><ReloadOutlined /></template>
          刷新
        </a-button>
      </div>
    </div>

    <!-- 待处理通道孤儿单绯烟红警示 -->
    <div v-if="orphans.length > 0" class="rounded-lg border border-[var(--kb-crimson-border)] bg-[var(--kb-crimson-soft)] p-4">
      <div class="mb-3 flex flex-wrap items-center justify-between gap-2">
        <div class="flex items-center gap-2 text-[15px] font-semibold text-[var(--kb-crimson-text)]">
          <AlertOutlined />
          <span>发现 {{ orphans.length }} 笔待处理通道孤儿单（客人已扣款但未落单）</span>
        </div>
        <span class="text-[13px] text-[var(--kb-muted)]">核实无误后可原路退回</span>
      </div>
      <div class="divide-y divide-[var(--kb-crimson-border)]">
        <div
          v-for="o in orphans"
          :key="o.id"
          class="flex flex-wrap items-center justify-between gap-3 py-2.5 first:pt-0 last:pb-0 text-[14px]"
        >
          <div class="flex flex-wrap items-center gap-3">
            <span class="kb-status is-crimson">{{ CHANNEL_LABEL[o.channel] || o.channel }}</span>
            <span class="kb-num font-semibold text-[var(--kb-crimson-text)]">{{ formatYuan(o.amount) }}</span>
            <span class="kb-num text-[13.5px] text-[var(--kb-text-2)]">{{ o.txnNo }}</span>
            <span class="text-[13.5px] text-[var(--kb-muted)]">{{ o.note || '超时关单后到账' }}</span>
          </div>
          <a-button danger :disabled="writeBlocked" @click="confirmOrphanRefund(o)">
            <template #icon><RollbackOutlined /></template>
            原路退回
          </a-button>
        </div>
      </div>
    </div>

    <!-- 瑞士私行无框核心财务数字标尺 -->
    <section class="kb-metrics-ruler grid-cols-2 lg:grid-cols-4">
      <div class="kb-metric-item">
        <div class="kb-metric-label">
          营业实收（不含卡扣）
          <span v-if="pulse?.bizPeriodLabel" class="ml-1 text-[13px]">{{ pulse.bizPeriodLabel }}</span>
        </div>
        <div class="kb-metric-val"><MoneyText :fen="pulse?.rev ?? 0" display /></div>
        <div class="kb-num kb-metric-sub">结清 {{ pulse?.orders ?? 0 }} 单</div>
      </div>
      <div class="kb-metric-item">
        <div class="kb-metric-label">会员储值实充本金</div>
        <div class="kb-metric-val"><MoneyText :fen="pulse?.memberTopup ?? 0" display /></div>
        <div class="kb-metric-sub">不含老店迁入期初余额</div>
      </div>
      <div class="kb-metric-item">
        <div class="kb-metric-label">今日退款</div>
        <div class="kb-metric-val" :class="{ 'is-crimson': (bossBoard?.refundAmount || 0) > 0 }">
          <MoneyText :fen="bossBoard?.refundAmount ?? 0" display :danger="(bossBoard?.refundAmount || 0) > 0" />
        </div>
        <div class="kb-num kb-metric-sub">
          退款 {{ bossBoard?.refundCount ?? 0 }} 笔 / 退单 {{ bossBoard?.voidCount ?? 0 }} / 赠酒 {{ formatYuan(pulse?.giftAmount ?? 0) }}
        </div>
      </div>
      <div class="kb-metric-item">
        <div class="kb-metric-label">月度记账结余（{{ selectedMonth }}）</div>
        <div class="kb-metric-val">
          <MoneyText v-if="ledgerSummary" :fen="ledgerSummary.balance ?? 0" display />
          <span v-else class="text-[18px] text-[var(--kb-muted)]">未开通记账</span>
        </div>
        <div v-if="ledgerSummary" class="kb-num kb-metric-sub">
          支出 {{ formatYuan(ledgerSummary.expense ?? 0) }}（手续费 {{ formatYuan(feeExpenseFen) }}）
        </div>
      </div>
    </section>

    <!-- 收款渠道拆解 + 四大报表导出 -->
    <section class="grid grid-cols-1 gap-7 lg:grid-cols-12">
      <div class="lg:col-span-7">
        <div class="mb-3 flex flex-wrap items-center justify-between gap-2">
          <div class="kb-section-title">收款渠道净实收</div>
          <span v-if="currentShift" class="kb-num text-[13px] text-[var(--kb-muted)]">
            当前班次 #{{ currentShift.id }}（{{ currentShift.bizDate }}）· 备用金 {{ formatYuan(currentShift.floatAmount) }}
          </span>
        </div>
        <div class="divide-y divide-[var(--kb-border)] border-y border-[var(--kb-border)]">
          <div
            v-for="ch in channelRows"
            :key="ch.key"
            class="flex items-center justify-between py-3 text-[14.5px]"
          >
            <span class="text-[var(--kb-text-2)]">{{ ch.name }}</span>
            <span class="text-[15.5px] font-medium"><MoneyText :fen="ch.fen" /></span>
          </div>
        </div>
      </div>

      <div class="lg:col-span-5">
        <div class="mb-3 flex items-center justify-between">
          <div class="kb-section-title">财务对账表导出（.xlsx）</div>
          <span class="kb-num text-[13px] text-[var(--kb-muted)]">{{ selectedMonth }}</span>
        </div>
        <div class="grid grid-cols-1 gap-2.5 sm:grid-cols-2 lg:grid-cols-1">
          <a-button block class="!h-[42px] !text-left" :loading="exportingKey === 'rev'" @click="runExport('rev')">
            <template #icon><DownloadOutlined /></template>
            月度营业实收与收款退款总表
          </a-button>
          <a-button block class="!h-[42px] !text-left" :loading="exportingKey === 'shift'" @click="runExport('shift')">
            <template #icon><DownloadOutlined /></template>
            交班盲盘与现金收支明细表
          </a-button>
          <a-button block class="!h-[42px] !text-left" :loading="exportingKey === 'inv'" @click="runExport('inv')">
            <template #icon><DownloadOutlined /></template>
            进销存单据与盘点盈亏差异表
          </a-button>
          <a-button block class="!h-[42px] !text-left" :loading="exportingKey === 'comm'" @click="runExport('comm')">
            <template #icon><DownloadOutlined /></template>
            员工月度业绩与提成核算表
          </a-button>
        </div>
      </div>
    </section>

    <!-- 历史交班盲盘 & 记账支出明细 -->
    <section>
      <a-tabs v-model:activeKey="activeTab">
        <a-tab-pane key="shifts" :tab="`历史交班盲盘 (${shifts.length})`">
          <div class="kb-ledger">
            <vxe-table
              :data="shifts"
              border="none"
              height="400"
              :scroll-y="{ enabled: true, gt: 30 }"
              :loading="loading"
            >
              <vxe-column title="班次与营业日" width="165">
                <template #default="{ row }">
                  <div class="kb-num font-medium">#{{ row.id }} · {{ row.bizDate }}</div>
                  <div class="mt-0.5 text-[13px] text-[var(--kb-muted)]">{{ row.closedByName || '—' }}</div>
                </template>
              </vxe-column>
              <vxe-column title="盲盘状态" width="130">
                <template #default="{ row }">
                  <span v-if="row.acceptPending" class="kb-status is-crimson">待老板验收</span>
                  <span v-else class="kb-status is-muted">{{ row.blind ? '盲盘已验' : '明盘' }}</span>
                </template>
              </vxe-column>
              <vxe-column title="本班净实收" width="145" align="right">
                <template #default="{ row }">
                  <span v-if="row.acceptPending && !auth.me?.owner" class="text-[var(--kb-muted)]">待验收</span>
                  <MoneyText v-else-if="row.receivedAmount != null || row.report?.received != null" :fen="row.receivedAmount ?? row.report?.received ?? 0" />
                  <span v-else class="text-[var(--kb-muted)]">—</span>
                </template>
              </vxe-column>
              <vxe-column title="备用金" width="120" align="right">
                <template #default="{ row }"><MoneyText :fen="row.floatAmount ?? 0" muted /></template>
              </vxe-column>
              <vxe-column title="实点现金" width="130" align="right">
                <template #default="{ row }">
                  <MoneyText v-if="row.cashCounted != null" :fen="row.cashCounted" />
                  <span v-else class="text-[var(--kb-muted)]">—</span>
                </template>
              </vxe-column>
              <vxe-column title="现金差额" width="130" align="right">
                <template #default="{ row }">
                  <span v-if="row.acceptPending && !auth.me?.owner" class="text-[var(--kb-muted)]">待验收</span>
                  <MoneyText v-else-if="row.cashDiff != null" :fen="row.cashDiff" :danger="row.cashDiff < 0" />
                  <span v-else class="text-[var(--kb-muted)]">—</span>
                </template>
              </vxe-column>
              <vxe-column title="交班时间" min-width="165">
                <template #default="{ row }"><span class="kb-num text-[var(--kb-muted)]">{{ row.closedAt || '—' }}</span></template>
              </vxe-column>
            </vxe-table>
          </div>
        </a-tab-pane>

        <a-tab-pane key="ledger" :tab="`月度开销与现金支出 (${ledgerEntries.length})`">
          <div class="kb-ledger">
            <vxe-table
              :data="ledgerEntries"
              border="none"
              height="400"
              :scroll-y="{ enabled: true, gt: 30 }"
              :loading="loading"
            >
              <vxe-column title="营业日" width="125">
                <template #default="{ row }"><span class="kb-num">{{ row.date }}</span></template>
              </vxe-column>
              <vxe-column title="来源与类别" width="180">
                <template #default="{ row }">
                  <div>{{ LEDGER_KEY_LABEL[row.key || ''] || row.key || '其他' }}</div>
                  <div class="mt-0.5 text-[13px] text-[var(--kb-muted)]">{{ row.source === 'cash' ? '钱箱现金' : '零散记账' }}</div>
                </template>
              </vxe-column>
              <vxe-column title="支出金额" width="145" align="right">
                <template #default="{ row }">
                  <span :class="row.removed || row.removedAt ? 'line-through opacity-50' : 'font-medium'">
                    <MoneyText :fen="row.amount" />
                  </span>
                </template>
              </vxe-column>
              <vxe-column field="note" title="备注说明" min-width="200" />
              <vxe-column field="spentByName" title="经手人" width="110" />
              <vxe-column title="状态" width="100">
                <template #default="{ row }">
                  <span v-if="row.removed || row.removedAt" class="kb-status is-muted">已作废</span>
                  <span v-else class="kb-status">有效</span>
                </template>
              </vxe-column>
            </vxe-table>
          </div>
        </a-tab-pane>
      </a-tabs>
    </section>
  </div>
</template>
