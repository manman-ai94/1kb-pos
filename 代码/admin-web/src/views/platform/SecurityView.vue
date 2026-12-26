<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ReloadOutlined, SafetyCertificateOutlined, StopOutlined } from '@ant-design/icons-vue'
import { message, Modal } from 'ant-design-vue'
import {
  disablePlatformDefaultAccounts,
  getPlatformSecurityCheck,
  type SecurityCheckReport
} from '@/api/platform'

defineOptions({ name: 'PlatformSecurity' })

const loading = ref(false)
const banning = ref(false)
const report = ref<SecurityCheckReport | null>(null)

async function load() {
  loading.value = true
  try {
    report.value = await getPlatformSecurityCheck()
  } finally {
    loading.value = false
  }
}

function confirmDisableDefaultAccounts() {
  Modal.confirm({
    title: '高危确认：一键封禁全部底座默认演示账号',
    content: '将立即停用平台及内置演示租户下的所有默认演示账号（yudao / yuanma / test / admin1 等），同步吊销其全部 DB + Redis 登录凭证，并关闭自助注册参数。普通门店员工账号不受影响。',
    okText: '确认立即封禁并踢下线',
    okType: 'danger',
    cancelText: '取消',
    async onOk() {
      banning.value = true
      try {
        const res = await disablePlatformDefaultAccounts()
        message.success(`已封禁 ${res.disabledUsernames.length} 个默认账号，踢出 ${res.evictedTokens} 条在线令牌`)
        await load()
      } finally {
        banning.value = false
      }
    }
  })
}

onMounted(load)
</script>

<template>
  <div class="space-y-4">
    <div class="kb-panel flex flex-wrap items-center justify-between gap-3 p-4">
      <div class="flex items-center gap-3">
        <SafetyCertificateOutlined
          class="text-2xl"
          :class="report?.passed ? 'text-[var(--kb-emerald)]' : 'text-[var(--kb-crimson)]'"
        />
        <div>
          <div class="text-base font-semibold">
            生产上线安全体检报告（只读 Fail-Fast 闸门）
          </div>
          <div class="text-xs text-[var(--kb-muted)]">
            当前环境：{{ report?.prodProfile ? '生产配置（未通过将拒启动）' : '非生产联调环境（展示待上锁项）' }} ·
            支付通道：{{ report?.payChannel || '—' }}
          </div>
        </div>
      </div>
      <div class="flex items-center gap-2">
        <a-button :loading="loading" @click="load">
          <template #icon><ReloadOutlined /></template>
          重新体检
        </a-button>
        <a-button type="primary" danger :loading="banning" @click="confirmDisableDefaultAccounts">
          <template #icon><StopOutlined /></template>
          一键封禁默认演示账号
        </a-button>
      </div>
    </div>

    <a-spin :spinning="loading">
      <div v-if="report" class="space-y-4">
        <div class="kb-card-strip grid-cols-2 lg:grid-cols-4">
          <div class="kb-kpi-cell">
            <div class="kb-kpi-label">总检状态</div>
            <div class="kb-kpi-val" :class="report.passed ? 'text-[var(--kb-emerald)]' : 'is-crimson'">
              {{ report.passed ? '全部通过' : `${report.failures.length} 项待上锁` }}
            </div>
          </div>
          <div class="kb-kpi-cell">
            <div class="kb-kpi-label">模拟到账开关（bar.fake-pay）</div>
            <div class="kb-kpi-val" :class="report.fakePay ? 'is-crimson' : 'text-[var(--kb-emerald)]'">
              {{ report.fakePay ? '开启（高危）' : '已关闭' }}
            </div>
          </div>
          <div class="kb-kpi-cell">
            <div class="kb-kpi-label">活跃底座演示账号</div>
            <div class="kb-kpi-val kb-num" :class="report.activeDefaultAccounts.length > 0 ? 'is-crimson' : ''">
              {{ report.activeDefaultAccounts.length }}
            </div>
          </div>
          <div class="kb-kpi-cell">
            <div class="kb-kpi-label">平台 admin 弱口令检查</div>
            <div class="kb-kpi-val" :class="report.adminUsingDefaultPassword ? 'is-crimson' : 'text-[var(--kb-emerald)]'">
              {{ report.adminUsingDefaultPassword ? '仍为默认密码' : '已加固' }}
            </div>
          </div>
        </div>

        <div class="kb-panel p-4">
          <div class="mb-3 text-sm font-medium">体检明细清单</div>
          <div v-if="!report.failures.length" class="rounded border border-[rgba(47,168,110,0.35)] bg-[var(--kb-emerald-soft)] p-3 text-xs text-[var(--kb-emerald)]">
            全部安全红线均已达标，满足真店生产上线条件。
          </div>
          <div v-else class="space-y-2">
            <div
              v-for="(item, idx) in report.failures"
              :key="idx"
              class="flex items-start gap-2.5 rounded border border-[var(--kb-crimson-border)] bg-[var(--kb-crimson-soft)] px-3.5 py-2.5 text-xs text-[var(--kb-text)]"
            >
              <span class="kb-dot is-crimson mt-1.5" />
              <span>{{ item }}</span>
            </div>
          </div>
        </div>
      </div>
    </a-spin>
  </div>
</template>
