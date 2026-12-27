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
  <div class="kb-page">
    <div class="kb-page-head">
      <div>
        <h1 class="kb-page-title hidden md:block">员工提成与审计日志</h1>
        <p class="kb-page-sub !mt-0 md:!mt-1.5">按结清业绩与退款冲回精准核算提成，敏感操作与导表写入全程留痕。</p>
      </div>
      <div class="flex flex-wrap items-center gap-2.5">
        <input v-model="selectedMonth" type="month" class="kb-month-input" />
        <a-button :loading="exporting" @click="onExportCommission">
          <template #icon><DownloadOutlined /></template>
          导出月度提成 .xlsx
        </a-button>
        <a-button :loading="loading" @click="loadAll">
          <template #icon><ReloadOutlined /></template>
          刷新
        </a-button>
      </div>
    </div>

    <div v-if="perfNotice" class="rounded-md border border-[var(--kb-crimson-border)] bg-[var(--kb-crimson-soft)] px-4 py-3 text-[14px] text-[var(--kb-crimson-text)]">
      {{ perfNotice }}
    </div>

    <section v-if="perf?.total" class="kb-metrics-ruler grid-cols-2 lg:grid-cols-4">
      <div class="kb-metric-item">
        <div class="kb-metric-label">全店净有效业绩（{{ perf.month }}）</div>
        <div class="kb-metric-val"><MoneyText :fen="perf.total.amount" display /></div>
        <div class="kb-metric-sub">已扣减退款与反结冲回</div>
      </div>
      <div class="kb-metric-item">
        <div class="kb-metric-label">员工应付提成合计</div>
        <div class="kb-metric-val"><MoneyText :fen="perf.total.commission" display /></div>
        <div class="kb-metric-sub">不含店主账号</div>
      </div>
      <div class="kb-metric-item">
        <div class="kb-metric-label">会员实充业绩</div>
        <div class="kb-metric-val"><MoneyText :fen="perf.total.topupAmount" display /></div>
        <div class="kb-metric-sub">不含老店迁入期初余额</div>
      </div>
      <div class="kb-metric-item">
        <div class="kb-metric-label">敏感操作审计记录</div>
        <div class="kb-metric-val">{{ opLogTotal }}</div>
        <div class="kb-metric-sub">本店累计审计留痕条数</div>
      </div>
    </section>

    <a-tabs v-model:activeKey="activeTab">
      <a-tab-pane key="perf" :tab="`月度提成核算 (${perf?.list?.length || 0})`">
        <div class="kb-ledger">
          <vxe-table
            :data="perf?.list || []"
            border="none"
            height="480"
            :scroll-y="{ enabled: true, gt: 30 }"
            :loading="loading"
          >
            <vxe-column title="员工 / 单数" width="155">
              <template #default="{ row }">
                <div class="text-[15px] font-medium">{{ row.name }}</div>
                <div class="kb-num mt-0.5 text-[13px] text-[var(--kb-muted)]">{{ row.orderCount }} 单</div>
              </template>
            </vxe-column>
            <vxe-column title="结清业绩" width="135" align="right">
              <template #default="{ row }"><MoneyText :fen="row.grossAmount" /></template>
            </vxe-column>
            <vxe-column title="退款/反结冲回" width="145" align="right">
              <template #default="{ row }">
                <MoneyText :fen="-(row.refundAmount + row.reopenAmount)" :danger="row.refundAmount + row.reopenAmount > 0" />
              </template>
            </vxe-column>
            <vxe-column title="充值业绩" width="130" align="right">
              <template #default="{ row }"><MoneyText :fen="row.topupAmount" /></template>
            </vxe-column>
            <vxe-column title="净有效业绩" width="140" align="right">
              <template #default="{ row }"><span class="font-medium"><MoneyText :fen="row.amount" /></span></template>
            </vxe-column>
            <vxe-column title="退款扣回提成" width="135" align="right">
              <template #default="{ row }"><MoneyText :fen="-row.clawback" :danger="row.clawback > 0" /></template>
            </vxe-column>
            <vxe-column title="应付提成" width="135" align="right">
              <template #default="{ row }">
                <span v-if="row.owner" class="text-[13px] text-[var(--kb-muted)]">店主不计</span>
                <span v-else class="font-medium"><MoneyText :fen="row.commission" /></span>
              </template>
            </vxe-column>
          </vxe-table>
        </div>
      </a-tab-pane>

      <a-tab-pane key="oplogs" :tab="`操作审计日志 (${opLogs.length})`">
        <div class="kb-ledger">
          <vxe-table
            :data="opLogs"
            border="none"
            height="480"
            :scroll-y="{ enabled: true, gt: 40 }"
            :loading="loading"
          >
            <vxe-column title="时间与操作人" width="205">
              <template #default="{ row }">
                <div class="kb-num text-[14px]">{{ row.operatedAt }}</div>
                <div class="mt-0.5 text-[13px] text-[var(--kb-muted)]">{{ row.operatorName }}</div>
              </template>
            </vxe-column>
            <vxe-column title="动作标识" width="195">
              <template #default="{ row }">
                <span class="kb-code-tag" :class="String(row.actionType).includes('EXCEL') ? '!text-[var(--kb-crimson-text)]' : ''">
                  {{ row.actionType }}
                </span>
              </template>
            </vxe-column>
            <vxe-column field="summary" title="审计摘要" min-width="260" />
          </vxe-table>
        </div>
      </a-tab-pane>

      <a-tab-pane key="staff" :tab="`在职人员 (${staffList.length})`">
        <div class="kb-ledger">
          <vxe-table :data="staffList" border="none" height="480" :loading="loading">
            <vxe-column title="姓名与账号" width="195">
              <template #default="{ row }">
                <div class="text-[15px] font-medium">{{ row.nickname }}</div>
                <div class="kb-num mt-0.5 text-[13px] text-[var(--kb-muted)]">{{ row.username }}</div>
              </template>
            </vxe-column>
            <vxe-column title="岗位" width="145">
              <template #default="{ row }">
                <span>{{ row.owner ? '门店店主' : row.positionName || '未分配' }}</span>
              </template>
            </vxe-column>
            <vxe-column title="状态" width="105">
              <template #default="{ row }">
                <span class="kb-status" :class="row.status !== 0 ? 'is-crimson' : 'is-muted'">{{ row.status === 0 ? '在职' : '已停用' }}</span>
              </template>
            </vxe-column>
            <vxe-column title="最近登录" min-width="175">
              <template #default="{ row }"><span class="kb-num text-[var(--kb-muted)]">{{ row.loginDate || '—' }}</span></template>
            </vxe-column>
          </vxe-table>
        </div>
      </a-tab-pane>
    </a-tabs>
  </div>
</template>
