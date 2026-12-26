<script setup lang="ts">
import { onMounted, ref, watch } from 'vue'
import dayjs from 'dayjs'
import { DownloadOutlined, ReloadOutlined } from '@ant-design/icons-vue'
import { message } from 'ant-design-vue'
import MoneyText from '@/components/MoneyText.vue'
import {
  exportCommissionApi,
  getPerfMonthApi,
  listStaffApi,
  pageStaffOpLogsApi,
  type PerfMonthResp,
  type StaffOpLogRow,
  type StaffRow
} from '@/api/shop'
import { errorText } from '@/api/http'

defineOptions({ name: 'ShopStaffPerf' })

const loading = ref(false)
const exporting = ref(false)
const selectedMonth = ref(dayjs().format('YYYY-MM'))
const activeTab = ref('perf')

const perf = ref<PerfMonthResp | null>(null)
const staffList = ref<StaffRow[]>([])
const opLogs = ref<StaffOpLogRow[]>([])
const opLogTotal = ref(0)
const perfNotice = ref('')

async function loadAll() {
  loading.value = true
  perfNotice.value = ''
  try {
    const [pRes, sRes, lRes] = await Promise.allSettled([
      getPerfMonthApi(selectedMonth.value),
      listStaffApi(),
      pageStaffOpLogsApi({ pageNo: 1, pageSize: 100 })
    ])
    if (pRes.status === 'fulfilled') {
      perf.value = pRes.value
    } else {
      perf.value = null
      perfNotice.value = errorText(pRes.reason, '业绩与提成模块未开通或当前岗位无看账与提成权限')
    }
    staffList.value = sRes.status === 'fulfilled' ? sRes.value || [] : []
    if (lRes.status === 'fulfilled' && lRes.value) {
      opLogs.value = lRes.value.list || []
      opLogTotal.value = lRes.value.total || 0
    } else {
      opLogs.value = []
      opLogTotal.value = 0
    }
  } finally {
    loading.value = false
  }
}

async function onExportCommission() {
  exporting.value = true
  try {
    await exportCommissionApi(selectedMonth.value)
    message.success('员工月度提成核算表已导出')
  } catch (err) {
    message.error(errorText(err, '导出失败'))
  } finally {
    exporting.value = false
  }
}

watch(selectedMonth, loadAll)
onMounted(loadAll)
</script>

<template>
  <div class="space-y-4">
    <div class="kb-card flex flex-wrap items-center justify-between gap-3 p-4">
      <div>
        <div class="text-[15px] font-semibold text-[var(--kb-text)]">员工月度提成核算与敏感操作审计日志</div>
        <div class="mt-0.5 text-[12px] text-[var(--kb-muted)]">
          提成按结清记录与退款扣回精确核定；Excel 迁店导表与所有敏感写操作均完整写入审计日志
        </div>
      </div>
      <div class="flex flex-wrap items-center gap-2">
        <input
          v-model="selectedMonth"
          type="month"
          class="rounded border border-[var(--kb-border-strong)] bg-[var(--kb-bg)] px-2.5 py-1 text-[12px] text-[var(--kb-text)] outline-none"
        />
        <a-button size="small" :loading="exporting" @click="onExportCommission">
          <template #icon><DownloadOutlined /></template>
          导出月度提成 .xlsx
        </a-button>
        <a-button size="small" :loading="loading" @click="loadAll">
          <template #icon><ReloadOutlined /></template>
          刷新
        </a-button>
      </div>
    </div>

    <div v-if="perfNotice" class="rounded-lg border border-[var(--kb-crimson-border)] bg-[var(--kb-crimson-soft)] px-4 py-2.5 text-[12px] text-[var(--kb-crimson)]">
      {{ perfNotice }}
    </div>

    <div v-if="perf?.total" class="grid grid-cols-2 gap-3 lg:grid-cols-4">
      <div class="kb-card p-3.5">
        <div class="text-[12px] text-[var(--kb-muted)]">全店净有效业绩（{{ perf.month }}）</div>
        <div class="mt-1 text-[22px] font-semibold"><MoneyText :fen="perf.total.amount" /></div>
      </div>
      <div class="kb-card p-3.5">
        <div class="text-[12px] text-[var(--kb-muted)]">员工应付提成合计</div>
        <div class="mt-1 text-[22px] font-semibold"><MoneyText :fen="perf.total.commission" /></div>
      </div>
      <div class="kb-card p-3.5">
        <div class="text-[12px] text-[var(--kb-muted)]">会员实充业绩（不含迁入）</div>
        <div class="mt-1 text-[22px] font-semibold"><MoneyText :fen="perf.total.topupAmount" /></div>
      </div>
      <div class="kb-card p-3.5">
        <div class="text-[12px] text-[var(--kb-muted)]">敏感操作审计记录</div>
        <div class="kb-num mt-1 text-[22px] font-semibold">{{ opLogTotal }} 条</div>
      </div>
    </div>

    <div class="kb-card p-4">
      <a-tabs v-model:activeKey="activeTab" size="small">
        <a-tab-pane key="perf" :tab="`月度提成核算表 (${perf?.list?.length || 0})`">
          <vxe-table
            :data="perf?.list || []"
            border="inner"
            size="small"
            height="460"
            :scroll-y="{ enabled: true, gt: 30 }"
            :loading="loading"
          >
            <vxe-column field="name" title="员工" width="120" />
            <vxe-column field="orderCount" title="单数" width="76" align="right" />
            <vxe-column title="结清业绩" width="120" align="right">
              <template #default="{ row }"><MoneyText :fen="row.grossAmount" /></template>
            </vxe-column>
            <vxe-column title="退款/反结冲回" width="130" align="right">
              <template #default="{ row }">
                <MoneyText :fen="-(row.refundAmount + row.reopenAmount)" :danger="row.refundAmount + row.reopenAmount > 0" />
              </template>
            </vxe-column>
            <vxe-column title="充值业绩" width="115" align="right">
              <template #default="{ row }"><MoneyText :fen="row.topupAmount" /></template>
            </vxe-column>
            <vxe-column title="净有效业绩" width="125" align="right">
              <template #default="{ row }"><MoneyText :fen="row.amount" /></template>
            </vxe-column>
            <vxe-column title="退款扣回提成" width="120" align="right">
              <template #default="{ row }"><MoneyText :fen="-row.clawback" :danger="row.clawback > 0" /></template>
            </vxe-column>
            <vxe-column title="应付提成" width="120" align="right">
              <template #default="{ row }">
                <span v-if="row.owner" class="text-[11px] text-[var(--kb-muted)]">店主不计</span>
                <MoneyText v-else :fen="row.commission" />
              </template>
            </vxe-column>
          </vxe-table>
        </a-tab-pane>

        <a-tab-pane key="oplogs" :tab="`操作审计日志 (${opLogs.length})`">
          <vxe-table
            :data="opLogs"
            border="inner"
            size="small"
            height="460"
            :scroll-y="{ enabled: true, gt: 40 }"
            :loading="loading"
          >
            <vxe-column field="operatedAt" title="操作时间" width="165" />
            <vxe-column field="operatorName" title="操作人" width="110" />
            <vxe-column title="动作标识" width="175">
              <template #default="{ row }">
                <span class="kb-badge" :class="String(row.actionType).includes('EXCEL') ? 'is-crimson' : ''">
                  {{ row.actionType }}
                </span>
              </template>
            </vxe-column>
            <vxe-column field="summary" title="审计摘要" min-width="260" />
          </vxe-table>
        </a-tab-pane>

        <a-tab-pane key="staff" :tab="`门店在职人员 (${staffList.length})`">
          <vxe-table :data="staffList" border="inner" size="small" height="460" :loading="loading">
            <vxe-column field="nickname" title="姓名" width="120" />
            <vxe-column field="username" title="登录账号" width="150" />
            <vxe-column title="岗位" width="130">
              <template #default="{ row }">
                <span class="kb-badge">{{ row.owner ? '门店店主' : row.positionName || '未分配' }}</span>
              </template>
            </vxe-column>
            <vxe-column title="状态" width="90">
              <template #default="{ row }">
                <span class="kb-badge" :class="row.status !== 0 ? 'is-crimson' : ''">{{ row.status === 0 ? '在职' : '已停用' }}</span>
              </template>
            </vxe-column>
            <vxe-column field="loginDate" title="最近登录" min-width="160" />
          </vxe-table>
        </a-tab-pane>
      </a-tabs>
    </div>
  </div>
</template>
