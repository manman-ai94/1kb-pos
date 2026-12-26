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
  <div class="space-y-4">
    <div class="kb-card flex flex-wrap items-center justify-between gap-3 p-4">
      <div>
        <div class="text-[15px] font-semibold text-[var(--kb-text)]">会员储值卡台账（本金 / 赠金双桶分离）</div>
        <div class="mt-0.5 text-[12px] text-[var(--kb-muted)]">
          老店批量迁入请走「Excel 迁店导表 · 老店会员储值迁移」（自动标记 MIGRATION_INIT，0 污染营业与免单口径）
        </div>
      </div>
      <div class="flex flex-wrap items-center gap-2">
        <a-input
          v-model:value="query"
          size="small"
          style="width: 200px"
          allow-clear
          placeholder="搜索手机号 / 4位尾号 / 姓名"
          @press-enter="loadAll"
        />
        <a-button size="small" :loading="exporting" @click="onExportMembers">
          <template #icon><DownloadOutlined /></template>
          导出会员 .xlsx
        </a-button>
        <a-button size="small" :loading="loading" @click="loadAll">
          <template #icon><ReloadOutlined /></template>
          查询
        </a-button>
      </div>
    </div>

    <div v-if="loadNotice" class="rounded-lg border border-[var(--kb-crimson-border)] bg-[var(--kb-crimson-soft)] px-4 py-2.5 text-[12px] text-[var(--kb-crimson)]">
      {{ loadNotice }}
    </div>

    <div class="kb-card p-4">
      <a-tabs v-model:activeKey="activeTab" size="small">
        <a-tab-pane key="cards" :tab="`会员储值卡 (${cards.length})`">
          <vxe-table
            :data="cards"
            border="inner"
            size="small"
            height="520"
            :scroll-y="{ enabled: true, gt: 40 }"
            :loading="loading"
          >
            <vxe-column title="手机号" width="130">
              <template #default="{ row }">
                <span class="kb-num">{{ row.phone || (row.phoneTail ? `****${row.phoneTail}` : '—') }}</span>
              </template>
            </vxe-column>
            <vxe-column field="name" title="会员姓名" width="120" />
            <vxe-column title="等级" width="80">
              <template #default="{ row }"><span class="kb-badge">{{ row.levelCode || 'V0' }}</span></template>
            </vxe-column>
            <vxe-column field="cardNo" title="自定义卡号" width="120" />
            <vxe-column title="实充本金余额" width="135" align="right">
              <template #default="{ row }"><MoneyText :fen="row.principalBalance" /></template>
            </vxe-column>
            <vxe-column title="赠送金余额" width="125" align="right">
              <template #default="{ row }"><MoneyText :fen="row.giftBalance" muted /></template>
            </vxe-column>
            <vxe-column title="累计实充" width="125" align="right">
              <template #default="{ row }"><MoneyText :fen="row.totalTopup ?? 0" /></template>
            </vxe-column>
            <vxe-column title="累计消费" width="125" align="right">
              <template #default="{ row }"><MoneyText :fen="row.totalSpend ?? 0" /></template>
            </vxe-column>
            <vxe-column field="points" title="积分" width="90" align="right" />
            <vxe-column title="状态" width="80">
              <template #default="{ row }">
                <span class="kb-badge" :class="row.status !== 0 ? 'is-crimson' : ''">{{ row.status === 0 ? '正常' : '停用' }}</span>
              </template>
            </vxe-column>
          </vxe-table>
        </a-tab-pane>

        <a-tab-pane key="levels" :tab="`V0–V9 等级权益 (${levels.length})`">
          <vxe-table :data="levels" border="inner" size="small" height="420">
            <vxe-column field="levelCode" title="等级编码" width="100" />
            <vxe-column field="name" title="等级名称" width="140" />
            <vxe-column title="升级门槛" width="140" align="right">
              <template #default="{ row }"><MoneyText :fen="row.upgradeThreshold" /></template>
            </vxe-column>
            <vxe-column title="执行价格" width="110">
              <template #default="{ row }">{{ row.priceType === 1 ? '会员价' : '零售价' }}</template>
            </vxe-column>
            <vxe-column title="等级折扣" width="100" align="right">
              <template #default="{ row }">
                <span class="kb-num">{{ row.discountRate >= 100 ? '无折' : `${(row.discountRate / 10).toFixed(1)}折` }}</span>
              </template>
            </vxe-column>
            <vxe-column title="状态" width="90">
              <template #default="{ row }"><span class="kb-badge">{{ row.enabled ? '启用' : '停用' }}</span></template>
            </vxe-column>
          </vxe-table>
        </a-tab-pane>
      </a-tabs>
    </div>
  </div>
</template>
