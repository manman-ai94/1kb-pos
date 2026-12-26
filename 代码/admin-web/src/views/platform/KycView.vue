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

const STATUS_MAP: Record<number, { label: string; cls: string }> = {
  0: { label: '草稿未提交', cls: '' },
  1: { label: '已提交通道审核', cls: '' },
  2: { label: '待法人微信扫码签约', cls: 'is-crimson' },
  3: { label: '已过审并激活路由', cls: 'is-ok' },
  4: { label: '已驳回', cls: 'is-crimson' }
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

// ---------- 详情抽屉（含 5 项加密证照短效看图 + 法人扫码签约 sign_url） ----------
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

// ---------- 平台确认通道过审并回写 sub_mch_id ----------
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
    message.error('请填写通道分配的特约商户号 sub_mch_id')
    return
  }
  approveModal.saving = true
  try {
    await approvePlatformKyc({
      applyId: approveModal.applyId,
      subMchId: approveModal.subMchId.trim(),
      channelAppId: approveModal.channelAppId.trim() || undefined
    })
    message.success('已确认过审并自动激活门店支付特约号路由')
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
  <div class="space-y-4">
    <div class="kb-panel flex flex-wrap items-center gap-3 p-3.5">
      <a-input
        v-model:value="query.keyword"
        placeholder="搜索进件单号 / 商户名 / 店名 / 租户ID"
        allow-clear
        style="width: 280px"
        @press-enter="
          () => {
            query.pageNo = 1
            load()
          }
        "
      >
        <template #prefix><SearchOutlined class="text-[var(--kb-muted)]" /></template>
      </a-input>
      <a-select
        v-model:value="query.status"
        placeholder="进件状态"
        allow-clear
        style="width: 180px"
        :options="Object.entries(STATUS_MAP).map(([k, v]) => ({ value: Number(k), label: v.label }))"
        @change="
          () => {
            query.pageNo = 1
            load()
          }
        "
      />
      <div class="ml-auto flex items-center gap-2">
        <a-button
          type="primary"
          @click="
            () => {
              query.pageNo = 1
              load()
            }
          "
        >
          查询
        </a-button>
        <a-button :loading="loading" @click="load">
          <template #icon><ReloadOutlined /></template>
          刷新
        </a-button>
      </div>
    </div>

    <div class="kb-panel p-3">
      <vxe-table :data="rows" :loading="loading" border="inner" stripe round show-overflow max-height="580" size="small">
        <vxe-column field="applyNo" title="进件单号" width="185">
          <template #default="{ row }"><span class="kb-num text-xs">{{ row.applyNo }}</span></template>
        </vxe-column>
        <vxe-column title="归属门店" min-width="150">
          <template #default="{ row }">
            <div class="font-medium">{{ row.shopName || `门店 #${row.tenantId}` }}</div>
            <div class="kb-num text-[11px] text-[var(--kb-muted)]">#{{ row.tenantId }} · {{ row.channelCode }}</div>
          </template>
        </vxe-column>
        <vxe-column field="merchantName" title="主体商户名称" min-width="160" />
        <vxe-column title="脱敏证照信息" min-width="210">
          <template #default="{ row }">
            <div class="kb-num text-xs">法人：{{ row.legalNameMask || '—' }} · {{ row.legalIdMask || '—' }}</div>
            <div class="kb-num text-[11px] text-[var(--kb-muted)]">卡号：{{ row.bankNoMask || '—' }}</div>
          </template>
        </vxe-column>
        <vxe-column title="状态" width="155">
          <template #default="{ row }">
            <span class="kb-badge" :class="STATUS_MAP[row.status]?.cls || ''">
              {{ STATUS_MAP[row.status]?.label || `状态 ${row.status}` }}
            </span>
          </template>
        </vxe-column>
        <vxe-column field="subMchId" title="特约商户号" width="140">
          <template #default="{ row }"><span class="kb-num">{{ row.subMchId || '—' }}</span></template>
        </vxe-column>
        <vxe-column title="更新时间" width="150">
          <template #default="{ row }"><span class="kb-num text-xs">{{ formatDateTime(row.updateTime) }}</span></template>
        </vxe-column>
        <vxe-column title="操作" width="175" fixed="right">
          <template #default="{ row }">
            <div class="flex items-center gap-1.5">
              <a-button size="small" type="link" @click="openDetail(row)">
                <template #icon><EyeOutlined /></template>
                详情/证照
              </a-button>
              <a-button
                v-if="(row.status === 1 || row.status === 2) && row.precheckStatus === 1"
                size="small"
                type="link"
                @click="openApprove(row)"
              >
                <template #icon><CheckCircleOutlined /></template>
                回写过审
              </a-button>
            </div>
          </template>
        </vxe-column>
      </vxe-table>

      <div class="mt-3 flex justify-end">
        <a-pagination
          v-model:current="query.pageNo"
          v-model:page-size="query.pageSize"
          :total="total"
          show-size-changer
          @change="load"
        />
      </div>
    </div>

    <!-- 详情抽屉 -->
    <a-drawer v-model:open="detailOpen" title="特约商户 KYC 进件核验（全脱敏 · 120s 短效看图）" width="680">
      <a-spin :spinning="detailLoading">
        <div v-if="detail" class="space-y-4">
          <div class="flex items-center justify-between rounded-lg border border-[var(--kb-border)] bg-[var(--kb-elevated)] p-3.5">
            <div>
              <div class="text-sm font-semibold">{{ detail.merchantName || detail.shopName }}</div>
              <div class="kb-num mt-0.5 text-xs text-[var(--kb-muted)]">
                单号 {{ detail.applyNo }} · 门店 #{{ detail.tenantId }}（{{ detail.shopName }}）
              </div>
            </div>
            <div class="flex items-center gap-2">
              <span class="kb-badge" :class="STATUS_MAP[detail.status]?.cls || ''">
                {{ STATUS_MAP[detail.status]?.label }}
              </span>
              <a-button
                v-if="(detail.status === 1 || detail.status === 2) && detail.precheckStatus === 1"
                type="primary"
                size="small"
                @click="openApprove(detail)"
              >
                确认过审并激活路由
              </a-button>
            </div>
          </div>

          <!-- 驳回原因 -->
          <div
            v-if="detail.rejectReason"
            class="rounded-lg border border-[var(--kb-crimson-border)] bg-[var(--kb-crimson-soft)] p-3 text-xs text-[var(--kb-text)]"
          >
            <strong>驳回原因：</strong>{{ detail.rejectReason }}
          </div>

          <!-- 法人微信扫码意愿确认 -->
          <div
            v-if="detail.signUrl"
            class="flex items-center gap-4 rounded-lg border border-[var(--kb-crimson-border)] bg-[var(--kb-elevated)] p-4"
          >
            <img
              v-if="signQrDataUrl"
              :src="signQrDataUrl"
              alt="法人微信扫码签约二维码"
              class="h-28 w-28 flex-none rounded bg-white p-1.5"
            />
            <div class="min-w-0 flex-1 space-y-2">
              <div class="text-sm font-medium text-[var(--kb-crimson)]">待法人微信扫码完成开户意愿确认</div>
              <div class="break-all text-xs text-[var(--kb-muted)]">{{ detail.signUrl }}</div>
              <a-button size="small" @click="copyText(detail.signUrl!)">
                <template #icon><CopyOutlined /></template>
                复制签约链接发给法人
              </a-button>
            </div>
          </div>

          <!-- 脱敏结构化资料 -->
          <div class="grid grid-cols-2 gap-3 rounded-lg border border-[var(--kb-border)] p-3.5 text-xs">
            <div><span class="text-[var(--kb-muted)]">信用代码：</span><span class="kb-num">{{ detail.creditCodeMask || '—' }}</span></div>
            <div><span class="text-[var(--kb-muted)]">法人姓名：</span>{{ detail.legalNameMask || '—' }}</div>
            <div><span class="text-[var(--kb-muted)]">法人身份证：</span><span class="kb-num">{{ detail.legalIdMask || '—' }}</span></div>
            <div><span class="text-[var(--kb-muted)]">结算银行卡：</span><span class="kb-num">{{ detail.bankNoMask || '—' }}</span></div>
            <div><span class="text-[var(--kb-muted)]">开户行：</span>{{ detail.bankName || '—' }}</div>
            <div><span class="text-[var(--kb-muted)]">已激活特约号：</span><span class="kb-num">{{ detail.subMchId || '—' }}</span></div>
          </div>

          <!-- 规则预审红绿灯 -->
          <div v-if="parsedPrechecks(detail.precheckJson).length" class="space-y-1.5">
            <div class="text-xs font-medium text-[var(--kb-muted)]">OCR + 规则预审结果</div>
            <div class="grid grid-cols-2 gap-2">
              <div
                v-for="item in parsedPrechecks(detail.precheckJson)"
                :key="item.field"
                class="flex items-center gap-2 rounded border border-[var(--kb-border)] bg-[var(--kb-elevated)] px-2.5 py-1.5 text-xs"
              >
                <span class="kb-dot" :class="item.status === 'PASS' ? 'is-ok' : 'is-crimson'" />
                <span class="truncate">{{ item.message }}</span>
              </div>
            </div>
          </div>

          <!-- 5 项 AES-GCM 加密证照（经 /bar/kyc/file-view 120s 短效签名直出） -->
          <div class="space-y-2">
            <div class="text-xs font-medium text-[var(--kb-muted)]">加密证照原件（120 秒短效鉴权链接，禁止缓存）</div>
            <div class="grid grid-cols-3 gap-3">
              <div
                v-for="doc in [
                  { label: '营业执照', url: detail.licenseViewUrl },
                  { label: '身份证人像面', url: detail.idFrontViewUrl },
                  { label: '身份证国徽面', url: detail.idBackViewUrl },
                  { label: '结算银行卡', url: detail.bankCardViewUrl },
                  { label: '门店门头照', url: detail.storeFrontViewUrl }
                ]"
                :key="doc.label"
                class="rounded-lg border border-[var(--kb-border)] bg-[var(--kb-elevated)] p-2 text-center"
              >
                <div class="mb-1.5 text-xs text-[var(--kb-muted)]">{{ doc.label }}</div>
                <a-image
                  v-if="doc.url"
                  :src="resolveFileUrl(doc.url)"
                  :height="92"
                  style="object-fit: cover; border-radius: 4px"
                />
                <div v-else class="flex h-[92px] items-center justify-center text-xs text-[var(--kb-muted)]">
                  未上传或已清理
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
      <div class="space-y-3">
        <div class="kb-num text-xs text-[var(--kb-muted)]">进件单号：{{ approveModal.applyNo }}</div>
        <div>
          <div class="mb-1 text-xs text-[var(--kb-muted)]">特约商户号 sub_mch_id（必填，一店一号禁止共用）</div>
          <a-input v-model:value="approveModal.subMchId" placeholder="例如：1688001234" />
        </div>
        <div>
          <div class="mb-1 text-xs text-[var(--kb-muted)]">通道绑定 AppID（可选）</div>
          <a-input v-model:value="approveModal.channelAppId" placeholder="可留空" />
        </div>
      </div>
    </a-modal>
  </div>
</template>
