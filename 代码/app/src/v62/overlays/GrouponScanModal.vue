<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 0.7.2 #6 团购扫码核销弹窗：输入团购码 / 点击调微信扫码 -> 成功后自动将团购关联套餐加入本桌消费并标已核
import { computed, ref } from 'vue'
import { state as coreState, fmt, showToast } from '../core'
import { renderTableDetailSheet, scanVerifyGrouponNow } from '../logic/tables'
import { live } from '../live'

const props = defineProps<{ tid: string }>()
const state = coreState as any

const grouponSets = computed<any[]>(() => (state.menu || []).filter((m: any) => m.isGroupPkg))
// P1-15：门店仅 1 个团购套餐时默认选中；有多个套餐时默认不预选，强制店员手选防核错
const selectedId = ref<string>(grouponSets.value.length === 1 ? String(grouponSets.value[0]._gid || grouponSets.value[0].id) : '')
const code = ref<string>('')

function pickSet(m: any) {
  selectedId.value = String(m._gid || m.id)
}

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
            showToast('已识别团购码，点击确认即可核销')
          }
        },
        fail: () => {
          if (!live.on) {
            code.value = 'MT' + String(Date.now()).slice(-10)
            showToast('演示模式：已填入测试团购码')
          } else {
            showToast('未识别到团购码，请重新扫码或手动输入', true)
          }
        },
      })
      return
    } catch (e) {}
  }
  if (!live.on) {
    code.value = 'MT' + String(Date.now()).slice(-10)
    showToast('演示模式：已模拟填入团购码')
  } else {
    showToast('当前环境不支持摄像头扫码，请手动输入团购券码', true)
  }
}

async function confirmVerify() {
  const clean = code.value.trim()
  if (clean.length < 4) return showToast('请输入或扫描 4 位以上团购券码', true)
  if (grouponSets.value.length > 1 && !selectedId.value) {
    return showToast('门店有多个团购套餐，请先点选要核销的套餐', true)
  }
  const rawId = selectedId.value
  const gid = live.on && /^\d+$/.test(rawId) ? Number(rawId) : (rawId || undefined)
  await scanVerifyGrouponNow(props.tid, clean, gid as any)
}
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="renderTableDetailSheet()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-3.5" data-qa="groupon-scan-modal">
      <view class="k63-op-head">
        <view class="k63-op-head-l">
          <view class="k63-op-back" @click="renderTableDetailSheet()">‹</view>
          <view class="min-w-0">
            <view class="text-sm font-semibold text-[#F3F4F8]">{{ tid }} 团购扫码核销</view>
            <view class="text-[10px] text-[#8E93A4] mt-0.5">输码或扫码核销，自动将团购关联商品加入本桌消费</view>
          </view>
        </view>
      </view>

      <!-- 团购核销码输入 + 扫码按钮 -->
      <view class="k63-scan-row">
        <input
          :value="code"
          :maxlength="32"
          placeholder="输入美团/抖音团购核销码"
          placeholder-style="color:#6A6E80"
          class="flex-1 px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.12] font-mono-num text-sm text-[#F3F4F8]"
          data-qa="groupon-code-input"
          @input="code = ($event as any).detail.value"
        />
        <view class="as-btn k63-scan-btn" data-qa="groupon-scan-btn" @click="triggerScan()">扫一扫</view>
      </view>

      <!-- 关联团购套餐选择 -->
      <view v-if="grouponSets.length" class="space-y-2">
        <view class="text-[11px] text-[#8E93A4]">选择核销对应的团购套餐</view>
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

      <view
        class="as-btn w-full py-3 rounded-full text-xs text-center font-medium"
        :class="code.trim().length >= 4 && (grouponSets.length <= 1 || !!selectedId) ? 'btn-vapor' : 'btn-dark opacity-50'"
        data-qa="groupon-confirm-btn"
        @click="confirmVerify()"
      >确认核销并加入本桌消费</view>
    </view>
  </view>
</template>
