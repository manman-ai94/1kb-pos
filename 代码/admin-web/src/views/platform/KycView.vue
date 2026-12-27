<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import QRCode from 'qrcode'
import { CheckCircleOutlined, CopyOutlined, EyeOutlined, ReloadOutlined, SearchOutlined } from '@ant-design/icons-vue'
import { message } from 'ant-design-vue'
import { API_PREFIX } from '@/api/http'
import {
  approvePlatformKyc,
  getPlatformKycDetail,
  getPlatformKycList,
  type PlatformKycDetailVO,
  type PlatformKycSummaryVO
} from '@/api/platform'
import { formatDateTime } from '@/utils/money'

defineOptions({ name: 'PlatformKyc' })

const STATUS_MAP: Record<number, { label: string; alert?: boolean; muted?: boolean }> = {
  0: { label: '草稿未提交', muted: true },
  1: { label: '通道审核中' },
  2: { label: '待法人微信签约', alert: true },
  3: { label: '已激活路由' },
  4: { label: '已驳回', alert: true }
}

const loading = ref(false)
const rows = ref<PlatformKycSummaryVO[]>([])
const total = ref(0)
const query = reactive({
  pageNo: 1,
  pageSize: 20,
  status: undefined as number | undefined,
  keyword: ''
})

async function load() {
  loading.value = true
  try {
    const res = await getPlatformKycList({
      pageNo: query.pageNo,
      pageSize: query.pageSize,
      status: query.status,
      keyword: query.keyword.trim() || undefined
    })
    rows.value = res.list || []
    total.value = res.total || 0
  } finally {
    loading.value = false
  }
}

function setStatusFilter(val: number | undefined) {
  query.status = val
  query.pageNo = 1
  load()
}

function onSearch() {
  query.pageNo = 1
  load()
}

// ---------- 详情抽屉 ----------
const detailOpen = ref(false)
const detailLoading = ref(false)
const detail = ref<PlatformKycDetailVO | null>(null)
const signQrDataUrl = ref('')

interface PrecheckItem {
  field: string
  status: string
  message: string
}

function parsedPrechecks(jsonStr: string | null | undefined): PrecheckItem[] {
  if (!jsonStr) return []
  try {
    const arr = JSON.parse(jsonStr)
    return Array.isArray(arr) ? arr : []
  } catch {
    return []
  }
}

function resolveFileUrl(path: string | null | undefined): string {
  if (!path) return ''
  if (path.startsWith('http://') || path.startsWith('https://')) return path
  return `${API_PREFIX}${path.startsWith('/') ? path : '/' + path}`
}

async function openDetail(row: PlatformKycSummaryVO) {
  detailOpen.value = true
  detailLoading.value = true
  detail.value = null
  signQrDataUrl.value = ''
  try {
    const d = await getPlatformKycDetail(row.id)
    detail.value = d
    if (d.signUrl) {
      try {
        signQrDataUrl.value = await QRCode.toDataURL(d.signUrl, { width: 180, margin: 2 })
      } catch {
        signQrDataUrl.value = ''
      }
    }
  } finally {
    detailLoading.value = false
  }
}

async function copyText(txt: string) {
  try {
    await navigator.clipboard.writeText(txt)
    message.success('已复制到剪贴板')
  } catch {
    message.info(txt)
  }
}

// ---------- 回写特约商户号过审 ----------
const approveModal = reactive({
  open: false,
  saving: false,
  applyId: 0,
  applyNo: '',
  shopName: '',
  subMchId: '',
  channelAppId: ''
})

function openApprove(row: PlatformKycSummaryVO | PlatformKycDetailVO) {
  approveModal.applyId = row.id
  approveModal.applyNo = row.applyNo
  approveModal.shopName = row.shopName || `门店 #${row.tenantId}`
  approveModal.subMchId = row.subMchId || ''
  approveModal.channelAppId = ''
  approveModal.open = true
}

async function submitApprove() {
  if (!approveModal.subMchId.trim()) {
    message.error('请填写通道分配的特约商户号')
    return
  }
  approveModal.saving = true
  try {
    await approvePlatformKyc({
      applyId: approveModal.applyId,
      subMchId: approveModal.subMchId.trim(),
      channelAppId: approveModal.channelAppId.trim() || undefined
    })
    message.success('已确认过审并激活门店支付路由')
    approveModal.open = false
    detailOpen.value = false
    await load()
  } finally {
    approveModal.saving = false
  }
}

onMounted(load)
</script>

<template>
  <div class="kb-page">
    <div class="flex items-start justify-between gap-3">
      <div class="min-w-0">
        <h1 class="kb-page-title hidden md:block">特约商户进件审批</h1>
        <p class="kb-page-sub !mt-0 md:!mt-1.5">核验门店商户资质与加密证照原件，回写特约商户号并激活收款路由。</p>
      </div>
      <a-button class="flex-none" :loading="loading" @click="load">
        <template #icon><ReloadOutlined /></template>
        <span class="hidden sm:inline">刷新</span>
      </a-button>
    </div>

    <div class="kb-toolbar">
      <div class="kb-seg-group overflow-x-auto">
        <button type="button" class="kb-seg-btn" :class="{ 'is-active': query.status === undefined }" @click="setStatusFilter(undefined)">
          全部
        </button>
        <button type="button" class="kb-seg-btn" :class="{ 'is-active': query.status === 1 }" @click="setStatusFilter(1)">
          审核中
        </button>
        <button type="button" class="kb-seg-btn" :class="{ 'is-active': query.status === 2 }" @click="setStatusFilter(2)">
          待签约
        </button>
        <button type="button" class="kb-seg-btn" :class="{ 'is-active': query.status === 3 }" @click="setStatusFilter(3)">
          已激活
        </button>
        <button type="button" class="kb-seg-btn" :class="{ 'is-active': query.status === 4 }" @click="setStatusFilter(4)">
          已驳回
        </button>
      </div>

      <div class="flex w-full items-center gap-2 sm:w-auto">
        <a-input
          v-model:value="query.keyword"
          placeholder="搜索单号、商户名或店名"
          allow-clear
          class="w-full sm:w-[260px]"
          @press-enter="onSearch"
        >
          <template #prefix><SearchOutlined class="text-[var(--kb-subtle)]" /></template>
        </a-input>
        <button type="button" class="kb-btn-quiet" @click="onSearch">查询</button>
      </div>
    </div>

    <!-- 桌面端台账 -->
    <div class="kb-ledger hidden md:block">
      <vxe-table :data="rows" :loading="loading" border="none" show-overflow="tooltip">
        <vxe-column title="商户与门店" min-width="220">
          <template #default="{ row }">
            <div class="truncate text-[15px] font-medium text-[var(--kb-text)]">
              {{ row.merchantName || row.shopName || `门店 #${row.tenantId}` }}
            </div>
            <div class="kb-num mt-0.5 truncate text-[13px] text-[var(--kb-muted)]">
              {{ row.applyNo }} / #{{ row.tenantId }} {{ row.shopName || '' }}
            </div>
          </template>
        </vxe-column>

        <vxe-column title="脱敏法人与结算卡" min-width="210">
          <template #default="{ row }">
            <div class="kb-num text-[14px] text-[var(--kb-text-2)]">
              {{ row.legalNameMask || '—' }} · {{ row.legalIdMask || '—' }}
            </div>
            <div class="kb-num mt-0.5 text-[13px] text-[var(--kb-muted)]">
              卡号 {{ row.bankNoMask || '—' }}
            </div>
          </template>
        </vxe-column>

        <vxe-column title="状态" width="150">
          <template #default="{ row }">
            <span
              class="kb-status"
              :class="{
                'is-crimson': STATUS_MAP[row.status]?.alert,
                'is-muted': STATUS_MAP[row.status]?.muted
              }"
            >
              {{ STATUS_MAP[row.status]?.label || `状态 ${row.status}` }}
            </span>
          </template>
        </vxe-column>

        <vxe-column title="特约商户号" width="160">
          <template #default="{ row }">
            <div class="kb-num text-[14px] text-[var(--kb-text)]">{{ row.subMchId || '—' }}</div>
            <div class="kb-num mt-0.5 text-[13px] text-[var(--kb-muted)]">{{ formatDateTime(row.updateTime) }}</div>
          </template>
        </vxe-column>

        <vxe-column title="操作" width="175" align="right">
          <template #default="{ row }">
            <div class="inline-flex items-center justify-end gap-1">
              <button type="button" class="kb-link-btn" @click="openDetail(row)">
                <EyeOutlined />
                <span>证照</span>
              </button>
              <button
                v-if="(row.status === 1 || row.status === 2) && row.precheckStatus === 1"
                type="button"
                class="kb-link-btn is-primary"
                @click="openApprove(row)"
              >
                <CheckCircleOutlined />
                <span>过审</span>
              </button>
            </div>
          </template>
        </vxe-column>
      </vxe-table>
    </div>

    <!-- 手机端卡片 -->
    <a-spin :spinning="loading" class="md:hidden">
      <div v-if="rows.length" class="kb-mobile-list md:hidden">
        <article
          v-for="row in rows"
          :key="row.id"
          class="kb-mobile-card"
          :class="{ 'is-alert': STATUS_MAP[row.status]?.alert }"
        >
          <div class="flex items-start justify-between gap-3">
            <div class="min-w-0">
              <h3 class="m-0 truncate text-[16px] font-semibold text-[var(--kb-text)]">
                {{ row.merchantName || row.shopName || `门店 #${row.tenantId}` }}
              </h3>
              <div class="kb-num mt-1 text-[13px] text-[var(--kb-muted)]">{{ row.applyNo }}</div>
            </div>
            <span class="kb-status flex-none" :class="{ 'is-crimson': STATUS_MAP[row.status]?.alert }">
              {{ STATUS_MAP[row.status]?.label || `状态 ${row.status}` }}
            </span>
          </div>
          <div class="my-3.5 space-y-1 border-y border-[var(--kb-border)] py-3 text-[13.5px] text-[var(--kb-muted)]">
            <div class="kb-num">法人：{{ row.legalNameMask || '—' }}（{{ row.legalIdMask || '—' }}）</div>
            <div class="kb-num">结算卡：{{ row.bankNoMask || '—' }}</div>
            <div class="kb-num">特约号：{{ row.subMchId || '待分配' }}</div>
          </div>
          <div class="flex gap-2.5">
            <a-button block class="!h-[42px]" @click="openDetail(row)">查看详情与证照</a-button>
            <a-button
              v-if="(row.status === 1 || row.status === 2) && row.precheckStatus === 1"
              type="primary"
              block
              class="!h-[42px]"
              @click="openApprove(row)"
            >
              回写过审
            </a-button>
          </div>
        </article>
      </div>
      <div v-else-if="!loading" class="py-12 text-center text-[14px] text-[var(--kb-muted)] md:hidden">
        暂无进件申请记录
      </div>
    </a-spin>

    <div v-if="total > query.pageSize" class="flex justify-end pt-1">
      <a-pagination
        v-model:current="query.pageNo"
        v-model:page-size="query.pageSize"
        :total="total"
        show-size-changer
        @change="load"
      />
    </div>

    <!-- 详情抽屉 -->
    <a-drawer v-model:open="detailOpen" title="特约商户进件核验" width="min(680px, 100vw)">
      <a-spin :spinning="detailLoading">
        <div v-if="detail" class="space-y-6">
          <div class="flex flex-wrap items-center justify-between gap-3 border-b border-[var(--kb-border)] pb-4">
            <div>
              <div class="text-[17px] font-semibold text-[var(--kb-text)]">{{ detail.merchantName || detail.shopName }}</div>
              <div class="kb-num mt-1 text-[13.5px] text-[var(--kb-muted)]">
                单号 {{ detail.applyNo }} · 门店 #{{ detail.tenantId }}（{{ detail.shopName }}）
              </div>
            </div>
            <div class="flex items-center gap-3">
              <span class="kb-status" :class="{ 'is-crimson': STATUS_MAP[detail.status]?.alert }">
                {{ STATUS_MAP[detail.status]?.label }}
              </span>
              <a-button
                v-if="(detail.status === 1 || detail.status === 2) && detail.precheckStatus === 1"
                type="primary"
                @click="openApprove(detail)"
              >
                确认过审并激活
              </a-button>
            </div>
          </div>

          <div
            v-if="detail.rejectReason"
            class="rounded-md border border-[var(--kb-crimson-border)] bg-[var(--kb-crimson-soft)] p-3.5 text-[14px] text-[var(--kb-crimson-text)]"
          >
            <strong>驳回原因：</strong>{{ detail.rejectReason }}
          </div>

          <div
            v-if="detail.signUrl"
            class="flex flex-wrap items-center gap-4 rounded-lg border border-[var(--kb-crimson-border)] bg-[var(--kb-elevated)] p-4"
          >
            <img
              v-if="signQrDataUrl"
              :src="signQrDataUrl"
              alt="法人微信扫码签约二维码"
              class="h-28 w-28 flex-none rounded bg-white p-1.5"
            />
            <div class="min-w-0 flex-1 space-y-2">
              <div class="text-[15px] font-medium text-[var(--kb-crimson-text)]">待法人微信扫码完成开户意愿确认</div>
              <div class="kb-num break-all text-[13px] text-[var(--kb-muted)]">{{ detail.signUrl }}</div>
              <a-button @click="copyText(detail.signUrl!)">
                <template #icon><CopyOutlined /></template>
                复制签约链接发给法人
              </a-button>
            </div>
          </div>

          <div class="grid grid-cols-1 gap-3 border-y border-[var(--kb-border)] py-4 text-[14px] sm:grid-cols-2">
            <div><span class="text-[var(--kb-muted)]">信用代码：</span><span class="kb-num">{{ detail.creditCodeMask || '—' }}</span></div>
            <div><span class="text-[var(--kb-muted)]">法人姓名：</span>{{ detail.legalNameMask || '—' }}</div>
            <div><span class="text-[var(--kb-muted)]">法人身份证：</span><span class="kb-num">{{ detail.legalIdMask || '—' }}</span></div>
            <div><span class="text-[var(--kb-muted)]">结算银行卡：</span><span class="kb-num">{{ detail.bankNoMask || '—' }}</span></div>
            <div><span class="text-[var(--kb-muted)]">开户行：</span>{{ detail.bankName || '—' }}</div>
            <div><span class="text-[var(--kb-muted)]">特约商户号：</span><span class="kb-num">{{ detail.subMchId || '—' }}</span></div>
          </div>

          <div v-if="parsedPrechecks(detail.precheckJson).length" class="space-y-2.5">
            <div class="kb-section-title">自动预审结果</div>
            <div class="grid grid-cols-1 gap-2 sm:grid-cols-2">
              <div
                v-for="item in parsedPrechecks(detail.precheckJson)"
                :key="item.field"
                class="flex items-center gap-2.5 rounded-md border border-[var(--kb-border)] px-3 py-2 text-[13.5px]"
              >
                <span class="kb-dot" :class="item.status === 'PASS' ? 'is-ok' : 'is-crimson'" />
                <span class="truncate">{{ item.message }}</span>
              </div>
            </div>
          </div>

          <div class="space-y-3">
            <div class="kb-section-title">加密证照原件（120 秒短效直出）</div>
            <div class="grid grid-cols-2 gap-3 sm:grid-cols-3">
              <div
                v-for="doc in [
                  { label: '营业执照', url: detail.licenseViewUrl },
                  { label: '身份证人像面', url: detail.idFrontViewUrl },
                  { label: '身份证国徽面', url: detail.idBackViewUrl },
                  { label: '结算银行卡', url: detail.bankCardViewUrl },
                  { label: '门店门头照', url: detail.storeFrontViewUrl }
                ]"
                :key="doc.label"
                class="rounded-lg border border-[var(--kb-border)] bg-[var(--kb-elevated)] p-2.5 text-center"
              >
                <div class="mb-2 text-[13px] text-[var(--kb-muted)]">{{ doc.label }}</div>
                <a-image
                  v-if="doc.url"
                  :src="resolveFileUrl(doc.url)"
                  :height="96"
                  style="object-fit: cover; border-radius: 4px"
                />
                <div v-else class="flex h-[96px] items-center justify-center text-[13px] text-[var(--kb-muted)]">
                  未上传
                </div>
              </div>
            </div>
          </div>
        </div>
      </a-spin>
    </a-drawer>

    <!-- 回写特约商户号过审弹窗 -->
    <a-modal
      v-model:open="approveModal.open"
      :title="`确认通道过审 · ${approveModal.shopName}`"
      :confirm-loading="approveModal.saving"
      ok-text="确认过审并激活路由"
      @ok="submitApprove"
    >
      <div class="space-y-4 py-1">
        <div class="kb-num text-[13.5px] text-[var(--kb-muted)]">进件单号：{{ approveModal.applyNo }}</div>
        <div>
          <label class="kb-field-label">特约商户号 sub_mch_id（必填，一店一号禁止共用）</label>
          <a-input v-model:value="approveModal.subMchId" placeholder="例如：1688001234" />
        </div>
        <div>
          <label class="kb-field-label">通道绑定 AppID（可选）</label>
          <a-input v-model:value="approveModal.channelAppId" placeholder="可留空" />
        </div>
      </div>
    </a-modal>
  </div>
</template>
