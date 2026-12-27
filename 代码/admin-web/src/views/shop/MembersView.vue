<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { DownloadOutlined, ReloadOutlined } from '@ant-design/icons-vue'
import { message } from 'ant-design-vue'
import MoneyText from '@/components/MoneyText.vue'
import {
  downloadExcelBizExportApi,
  listMemberLevelsApi,
  listMembersApi,
  type MemberCardRow,
  type MemberLevelItem
} from '@/api/shop'
import { errorText } from '@/api/http'

defineOptions({ name: 'ShopMembers' })

const loading = ref(false)
const exporting = ref(false)
const query = ref('')
const activeTab = ref('cards')

const cards = ref<MemberCardRow[]>([])
const levels = ref<MemberLevelItem[]>([])
const loadNotice = ref('')

async function loadAll() {
  loading.value = true
  loadNotice.value = ''
  try {
    const [cRes, lRes] = await Promise.allSettled([
      listMembersApi(query.value.trim() || undefined),
      listMemberLevelsApi()
    ])
    if (cRes.status === 'fulfilled') {
      cards.value = cRes.value || []
    } else {
      cards.value = []
      loadNotice.value = errorText(cRes.reason, '会员储值模块未开通或当前岗位无查看权限')
    }
    levels.value = lRes.status === 'fulfilled' ? lRes.value || [] : []
  } finally {
    loading.value = false
  }
}

async function onExportMembers() {
  exporting.value = true
  try {
    await downloadExcelBizExportApi('member')
    message.success('会员储值台账 .xlsx 已导出')
  } catch (err) {
    message.error(errorText(err, '导出失败'))
  } finally {
    exporting.value = false
  }
}

onMounted(loadAll)
</script>

<template>
  <div class="kb-page">
    <div class="kb-page-head">
      <div>
        <h1 class="kb-page-title hidden md:block">会员与储值台账</h1>
        <p class="kb-page-sub !mt-0 md:!mt-1.5">本金与赠金双桶分离核算；老店批量迁入请走「迁店导表」，自动隔离期初余额不污染营收。</p>
      </div>
      <div class="flex flex-wrap items-center gap-2.5">
        <a-button :loading="exporting" @click="onExportMembers">
          <template #icon><DownloadOutlined /></template>
          导出会员 .xlsx
        </a-button>
        <a-button :loading="loading" @click="loadAll">
          <template #icon><ReloadOutlined /></template>
          刷新
        </a-button>
      </div>
    </div>

    <div class="kb-toolbar">
      <div class="flex w-full items-center gap-2 sm:w-auto">
        <a-input
          v-model:value="query"
          class="w-full sm:w-[270px]"
          allow-clear
          placeholder="搜索手机号、尾号或会员姓名"
          @press-enter="loadAll"
        />
        <button type="button" class="kb-btn-quiet" :disabled="loading" @click="loadAll">查询</button>
      </div>
    </div>

    <div v-if="loadNotice" class="rounded-md border border-[var(--kb-crimson-border)] bg-[var(--kb-crimson-soft)] px-4 py-3 text-[14px] text-[var(--kb-crimson-text)]">
      {{ loadNotice }}
    </div>

    <a-tabs v-model:activeKey="activeTab">
      <a-tab-pane key="cards" :tab="`会员储值卡 (${cards.length})`">
        <div class="kb-ledger">
          <vxe-table
            :data="cards"
            border="none"
            height="540"
            :scroll-y="{ enabled: true, gt: 40 }"
            :loading="loading"
          >
            <vxe-column title="会员与手机号" min-width="200">
              <template #default="{ row }">
                <div class="flex items-center gap-2">
                  <span class="text-[15px] font-medium text-[var(--kb-text)]">{{ row.name || '未填姓名' }}</span>
                  <span class="kb-code-tag">{{ row.levelCode || 'V0' }}</span>
                </div>
                <div class="kb-num mt-0.5 text-[13px] text-[var(--kb-muted)]">
                  {{ row.phone || (row.phoneTail ? `****${row.phoneTail}` : '—') }}
                  <span v-if="row.cardNo"> · 卡号 {{ row.cardNo }}</span>
                </div>
              </template>
            </vxe-column>
            <vxe-column title="实充本金余额" width="145" align="right">
              <template #default="{ row }"><span class="font-medium"><MoneyText :fen="row.principalBalance" /></span></template>
            </vxe-column>
            <vxe-column title="赠送金余额" width="135" align="right">
              <template #default="{ row }"><MoneyText :fen="row.giftBalance" muted /></template>
            </vxe-column>
            <vxe-column title="累计实充 / 消费" width="190" align="right">
              <template #default="{ row }">
                <div><MoneyText :fen="row.totalTopup ?? 0" /></div>
                <div class="mt-0.5 text-[13px] text-[var(--kb-muted)]">消费 <MoneyText :fen="row.totalSpend ?? 0" muted /></div>
              </template>
            </vxe-column>
            <vxe-column title="积分" width="95" align="right">
              <template #default="{ row }"><span class="kb-num text-[var(--kb-text-2)]">{{ row.points }}</span></template>
            </vxe-column>
            <vxe-column title="状态" width="95">
              <template #default="{ row }">
                <span class="kb-status" :class="row.status !== 0 ? 'is-crimson' : 'is-muted'">{{ row.status === 0 ? '正常' : '停用' }}</span>
              </template>
            </vxe-column>
          </vxe-table>
        </div>
      </a-tab-pane>

      <a-tab-pane key="levels" :tab="`V0–V9 等级权益 (${levels.length})`">
        <div class="kb-ledger">
          <vxe-table :data="levels" border="none" height="460">
            <vxe-column title="等级" width="170">
              <template #default="{ row }">
                <span class="kb-code-tag mr-2">{{ row.levelCode }}</span>
                <span class="font-medium">{{ row.name }}</span>
              </template>
            </vxe-column>
            <vxe-column title="升级门槛" width="150" align="right">
              <template #default="{ row }"><MoneyText :fen="row.upgradeThreshold" /></template>
            </vxe-column>
            <vxe-column title="执行价格" width="120">
              <template #default="{ row }">{{ row.priceType === 1 ? '会员价' : '零售价' }}</template>
            </vxe-column>
            <vxe-column title="等级折扣" width="110" align="right">
              <template #default="{ row }">
                <span class="kb-num">{{ row.discountRate >= 100 ? '无折' : `${(row.discountRate / 10).toFixed(1)} 折` }}</span>
              </template>
            </vxe-column>
            <vxe-column title="状态" width="100">
              <template #default="{ row }">
                <span class="kb-status" :class="row.enabled ? 'is-muted' : 'is-crimson'">{{ row.enabled ? '启用' : '停用' }}</span>
              </template>
            </vxe-column>
          </vxe-table>
        </div>
      </a-tab-pane>
    </a-tabs>
  </div>
</template>
