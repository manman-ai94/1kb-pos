<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ReloadOutlined, StopOutlined } from '@ant-design/icons-vue'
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
    title: '高危确认：一键封禁全部默认演示账号',
    content: '将立即停用平台及内置演示租户下的所有默认演示账号（yudao / yuanma / test / admin1 等），同步吊销其全部在线令牌并关闭自助注册。普通门店员工账号不受影响。',
    okText: '确认封禁并踢下线',
    okType: 'danger',
    cancelText: '取消',
    async onOk() {
      banning.value = true
      try {
        const res = await disablePlatformDefaultAccounts()
        message.success(`已封禁 ${res.disabledUsernames.length} 个默认账号，踢出 ${res.evictedTokens} 条在线凭证`)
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
  <div class="kb-page">
    <div class="kb-page-head">
      <div>
        <h1 class="kb-page-title hidden md:block">安全体检</h1>
        <p class="kb-page-sub !mt-0 md:!mt-1.5">
          当前环境：{{ report?.prodProfile ? '生产模式（未达标将阻止启动）' : '体验/联调环境（展示上线前待加固项）' }}
          <span v-if="report?.payChannel" class="kb-num"> · 支付通道 {{ report.payChannel }}</span>
          <span v-if="report?.smsProvider" class="kb-num"> · 短信通道 {{ report.smsProvider }}({{ report.smsLiveConfigured ? '已就绪' : '未就绪' }})</span>
        </p>
      </div>
      <div class="flex flex-wrap items-center gap-2.5">
        <a-button :loading="loading" @click="load">
          <template #icon><ReloadOutlined /></template>
          重新体检
        </a-button>
        <a-button type="primary" danger :loading="banning" @click="confirmDisableDefaultAccounts">
          <template #icon><StopOutlined /></template>
          停用默认演示账号
        </a-button>
      </div>
    </div>

    <a-spin :spinning="loading">
      <div v-if="report" class="space-y-7">
        <section class="kb-metrics-ruler grid-cols-2 lg:grid-cols-3">
          <div class="kb-metric-item">
            <div class="kb-metric-label">体检结论</div>
            <div class="kb-metric-val" :class="report.passed ? 'is-emerald' : 'is-crimson'">
              {{ report.passed ? '全部达标' : `${report.failures.length} 项待加固` }}
            </div>
            <div class="kb-metric-sub">生产上线前强制红线</div>
          </div>
          <div class="kb-metric-item">
            <div class="kb-metric-label">模拟到账开关</div>
            <div class="kb-metric-val" :class="report.fakePay ? 'is-crimson' : 'is-emerald'">
              {{ report.fakePay ? '已开启' : '已关闭' }}
            </div>
            <div class="kb-metric-sub">bar.fake-pay 生产必须关闭</div>
          </div>
          <div class="kb-metric-item">
            <div class="kb-metric-label">活跃演示账号</div>
            <div class="kb-metric-val" :class="{ 'is-crimson': report.activeDefaultAccounts.length > 0 }">
              {{ report.activeDefaultAccounts.length }}
            </div>
            <div class="kb-metric-sub">上线前须清零</div>
          </div>
          <div class="kb-metric-item">
            <div class="kb-metric-label">超管初始口令</div>
            <div class="kb-metric-val" :class="report.adminUsingDefaultPassword ? 'is-crimson' : 'is-emerald'">
              {{ report.adminUsingDefaultPassword ? '未修改' : '已加固' }}
            </div>
            <div class="kb-metric-sub">平台根账号安全检查</div>
          </div>
          <div class="kb-metric-item">
            <div class="kb-metric-label">真实短信通道</div>
            <div class="kb-metric-val" :class="report.smsLiveConfigured ? 'is-emerald' : 'is-crimson'">
              {{ report.smsLiveConfigured ? (report.smsProvider || '已就绪') : '未配置' }}
            </div>
            <div class="kb-metric-sub">阿里云 / 腾讯云真实验证码</div>
          </div>
          <div class="kb-metric-item">
            <div class="kb-metric-label">云打印真密钥</div>
            <div class="kb-metric-val" :class="!(report.unconfiguredPrinterVendors?.length) ? 'is-emerald' : 'is-crimson'">
              {{ (report.unconfiguredPrinterVendors?.length) ? `${report.unconfiguredPrinterVendors.length} 厂商缺失` : ((report.livePrinterVendors?.length || 0) > 0 ? `${report.livePrinterVendors?.length} 厂商就绪` : '无启用缺配') }}
            </div>
            <div class="kb-metric-sub">生产严禁沙盒模拟假出票</div>
          </div>
        </section>

        <section>
          <div class="mb-3 kb-section-title">体检明细清单</div>
          <div
            v-if="!report.failures.length"
            class="border-y border-[var(--kb-border)] py-5 text-[14.5px] text-[var(--kb-emerald)]"
          >
            全部安全红线均已达标，满足真店生产上线条件。
          </div>
          <div v-else class="divide-y divide-[var(--kb-border)] border-y border-[var(--kb-border)]">
            <div
              v-for="(item, idx) in report.failures"
              :key="idx"
              class="flex items-start gap-3 py-4 text-[14.5px] text-[var(--kb-text)]"
            >
              <span class="kb-dot is-crimson mt-2" />
              <span>{{ item }}</span>
            </div>
          </div>
        </section>

        <section v-if="report.warnings && report.warnings.length">
          <div class="mb-3 kb-section-title">运行时运维告警（不阻断启动，建议尽快补齐）</div>
          <div class="divide-y divide-[var(--kb-border)] border-y border-[var(--kb-border)]">
            <div
              v-for="(item, idx) in report.warnings"
              :key="idx"
              class="flex items-start gap-3 py-4 text-[14.5px] text-[var(--kb-text)]"
            >
              <span class="kb-dot is-amber mt-2" />
              <span>{{ item }}</span>
            </div>
          </div>
        </section>
      </div>
    </a-spin>
  </div>
</template>
