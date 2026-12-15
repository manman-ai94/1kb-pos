<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 0.9.2 #4 统一验券弹窗：支持抖音券 / 美团券 / 系统赠送商品券（1K...），扫码、输码或手机号查券一键核销并自动挂入本桌
import { computed, onMounted, ref } from 'vue'
import { state as coreState, fmt, showToast } from '../core'
import { renderTableDetailSheet, scanVerifyGrouponNow } from '../logic/tables'
import { live, memberCouponsByPhone } from '../live'

const props = defineProps<{ tid: string }>()
const state = coreState as any

const grouponSets = computed<any[]>(() => (state.menu || []).filter((m: any) => m.isGroupPkg))
// P1-15：门店仅 1 个团购套餐时默认选中；有多个套餐时默认不预选，强制店员手选防核错
const selectedId = ref<string>(grouponSets.value.length === 1 ? String(grouponSets.value[0]._gid || grouponSets.value[0].id) : '')
const code = ref<string>('')
const phone = ref<string>('')
const coupons = ref<any[]>([])
const loadingCoupons = ref(false)
const queriedPhone = ref(false)

const isMemberCouponCode = computed(() => /^1K/i.test(code.value.trim()))
const canSubmit = computed(() => {
  const clean = code.value.trim()
  if (clean.length < 4) return false
  if (isMemberCouponCode.value) return true
  return grouponSets.value.length <= 1 || !!selectedId.value
})

function pickSet(m: any) {
  selectedId.value = String(m._gid || m.id)
}

function fmtExpire(raw: any) {
  if (!raw) return '长期有效'
  const p2 = (n: number) => String(n).padStart(2, '0')
  // P0-4：后端返回 expireDate（'YYYY-MM-DD' 或 Jackson LocalDate 数组 [yyyy, M, d]），演示模式兼容时间戳
  if (Array.isArray(raw) && raw.length >= 3) {
    return `有效期至 ${raw[0]}-${p2(Number(raw[1]))}-${p2(Number(raw[2]))}`
  }
  if (typeof raw === 'string' && /^\d{4}-\d{2}-\d{2}/.test(raw.trim())) {
    return `有效期至 ${raw.trim().slice(0, 10)}`
  }
  const d = new Date(Number(raw))
  if (Number.isNaN(d.getTime())) return String(raw).slice(0, 10)
  return `有效期至 ${d.getFullYear()}-${p2(d.getMonth() + 1)}-${p2(d.getDate())}`
}

async function queryMemberCoupons() {
  const clean = phone.value.replace(/\D/g, '').trim()
  if (!/^1\d{10}$/.test(clean)) return showToast('请输入 11 位会员手机号查询系统赠券', true)
  phone.value = clean
  queriedPhone.value = true
  if (live.on) {
    loadingCoupons.value = true
    try {
      const list = await memberCouponsByPhone(clean)
      coupons.value = (list || []).filter((c: any) => Number(c.status) === 0)
    } finally {
      loadingCoupons.value = false
    }
    return
  }
  const all = Array.isArray(state._demoCoupons) ? state._demoCoupons : []
  coupons.value = all.filter((c: any) => c.phone === clean && Number(c.status) === 0)
}

onMounted(() => {
  const tbl = (state.tables || []).find((x: any) => x.id === props.tid)
  const candPhone = (tbl && tbl.reservePhone) || (tbl && tbl.topupOrders && tbl.topupOrders[0] && tbl.topupOrders[0].phone) || ''
  if (/^1\d{10}$/.test(String(candPhone))) {
    phone.value = String(candPhone)
    queryMemberCoupons()
  }
})

function triggerScan() {
  // P0-7：真店模式下扫码取消或失败严禁自动填入模拟券码，杜绝误点记入假团购实收
  if (typeof uni !== 'undefined' && typeof uni.scanCode === 'function') {
    try {
      uni.scanCode({
        onlyFromCamera: false,
        success: (res: any) => {
          const raw = String((res && res.result) || '').trim()
          if (raw) {
            code.value = raw.slice(0, 32)
            showToast('已识别券码，点击确认即可核销')
          }
        },
        fail: () => {
          if (!live.on) {
            code.value = 'MT' + String(Date.now()).slice(-10)
            showToast('演示模式：已填入测试券码')
          } else {
            showToast('未识别到券码，请重新扫码或手动输入', true)
          }
        },
      })
      return
    } catch (e) {}
  }
  if (!live.on) {
    code.value = 'MT' + String(Date.now()).slice(-10)
    showToast('演示模式：已模拟填入测试券码')
  } else {
    showToast('当前环境不支持摄像头扫码，请手动输入券码', true)
  }
}

async function redeemCouponDirectly(c: any) {
  if (!c || !c.code) return
  code.value = String(c.code)
  await scanVerifyGrouponNow(props.tid, String(c.code))
}

async function confirmVerify() {
  const clean = code.value.trim()
  if (clean.length < 4) return showToast('请输入或扫描 4 位以上券码', true)
  if (!isMemberCouponCode.value && grouponSets.value.length > 1 && !selectedId.value) {
    return showToast('验抖音/美团券请先点选对应团购套餐', true)
  }
  const rawId = isMemberCouponCode.value ? '' : selectedId.value
  const gid = live.on && /^\d+$/.test(rawId) ? Number(rawId) : (rawId || undefined)
  await scanVerifyGrouponNow(props.tid, clean, gid as any)
}
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="renderTableDetailSheet()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-3.5 flex flex-col overflow-hidden" style="max-height:84%" data-qa="groupon-scan-modal">
      <view class="k63-op-head shrink-0">
        <view class="k63-op-head-l">
          <view class="k63-op-back" @click="renderTableDetailSheet()">‹</view>
          <view class="min-w-0">
            <view class="text-sm font-semibold text-[#F3F4F8]">{{ tid }} 验券</view>
            <view class="text-[10px] text-[#8E93A4] mt-0.5">抖音券 / 美团券 / 系统赠送商品券统一核销，商品自动挂入本桌</view>
          </view>
        </view>
      </view>

      <scroll-view scroll-y class="flex-1" style="max-height:54vh;min-height:0">
        <view class="space-y-3.5">
          <!-- 统一券码输入 + 扫码按钮 -->
          <view class="k63-scan-row">
            <input
              :value="code"
              :maxlength="32"
              placeholder="输入抖音/美团/系统赠券码（如 1K...）"
              placeholder-style="color:#6A6E80"
              class="flex-1 px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.12] font-mono-num text-sm text-[#F3F4F8]"
              data-qa="groupon-code-input"
              @input="code = ($event as any).detail.value"
            />
            <view class="as-btn k63-scan-btn" data-qa="groupon-scan-btn" @click="triggerScan()">扫一扫</view>
          </view>

          <view v-if="isMemberCouponCode" class="px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.12] text-[11px] text-[#CFD6E6]">
            已识别为系统赠送商品券 · 点下方确认后直接将赠品挂入本桌，无需选择团购套餐
          </view>

          <!-- 按手机号速查系统赠送商品券 -->
          <view class="rounded-2xl bg-[#08080C] border border-white/[0.08] p-3 space-y-2">
            <view class="flex items-center justify-between text-[11px]">
              <text class="text-[#CFD6E6] font-medium">系统赠送商品券（按会员手机号查券）</text>
              <text v-if="coupons.length" class="text-[10px] font-mono-num text-[#8E93A4]">可用 {{ coupons.length }} 张</text>
            </view>
            <view class="flex items-center gap-2">
              <input
                :value="phone"
                type="number"
                :maxlength="11"
                placeholder="输入会员 11 位手机号查可用赠券"
                placeholder-style="color:#6A6E80"
                class="flex-1 px-3 py-2 rounded-xl bg-[#101016] border border-white/[0.1] font-mono-num text-xs text-[#F3F4F8]"
                data-qa="coupon-phone-input"
                @input="phone = ($event as any).detail.value"
              />
              <view class="as-btn btn-dark px-3 py-2 rounded-xl text-[11px] shrink-0" data-qa="coupon-phone-search" @click="queryMemberCoupons()">{{ loadingCoupons ? '查询中' : '查赠券' }}</view>
            </view>
            <view v-if="coupons.length" class="space-y-1.5">
              <view
                v-for="c in coupons"
                :key="c.id || c.code"
                class="px-3 py-2 rounded-xl bg-[#101016] border border-white/[0.08] flex items-center justify-between gap-2"
                data-qa="member-coupon-row"
              >
                <view class="min-w-0">
                  <view class="text-xs font-medium text-[#F3F4F8] truncate">{{ c.productName }}</view>
                  <view class="text-[10px] text-[#8E93A4] font-mono-num">{{ c.code }} · {{ fmtExpire(c.expireDate || c.expireAt) }}</view>
                </view>
                <view class="as-btn btn-vapor px-3 py-1.5 rounded-full text-[11px] shrink-0" data-qa="member-coupon-redeem" @click="redeemCouponDirectly(c)">核销</view>
              </view>
            </view>
            <view v-else-if="queriedPhone && !loadingCoupons" class="text-[10px] text-[#6A6E80] py-1">该手机号暂无可用系统商品券</view>
          </view>

          <!-- 抖音 / 美团团购套餐选择（系统券码时自动隐藏） -->
          <view v-if="grouponSets.length && !isMemberCouponCode" class="space-y-2">
            <view class="text-[11px] text-[#8E93A4]">抖音 / 美团团购套餐（验第三方团购券时点选）</view>
            <view class="space-y-1.5">
              <view
                v-for="m in grouponSets"
                :key="m.id"
                class="k63-reopen-card"
                :class="selectedId === String(m._gid || m.id) ? 'k63-reopen-on' : ''"
                @click="pickSet(m)"
              >
                <view class="flex items-center justify-between text-xs gap-2">
                  <view class="flex items-center gap-1.5 min-w-0">
                    <text v-if="m.specs && m.specs[0]" class="text-[9px] px-1.5 py-0.5 rounded bg-white/[0.08] text-[#CFD6E6] shrink-0">{{ String(m.specs[0]).replace('券核销', '') }}</text>
                    <text class="text-[#F3F4F8] font-medium truncate">{{ m.name }}</text>
                  </view>
                  <text class="font-mono-num text-[#F3F4F8] shrink-0">{{ fmt(m.price) }}</text>
                </view>
                <view v-if="m.desc" class="text-[10px] text-[#8E93A4] truncate">{{ m.desc }}</view>
              </view>
            </view>
          </view>
        </view>
      </scroll-view>

      <view
        class="as-btn w-full py-3 rounded-full text-xs text-center font-medium shrink-0"
        :class="canSubmit ? 'btn-vapor' : 'btn-dark opacity-50'"
        data-qa="groupon-confirm-btn"
        @click="confirmVerify()"
      >{{ isMemberCouponCode ? '确认核销系统商品券' : '确认验券并挂入本桌' }}</view>
    </view>
  </view>
</template>
