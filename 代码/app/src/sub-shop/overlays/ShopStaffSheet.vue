<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 0.6.6 手机管店 · 招员工 / 重置密码（照 6.3 母本 openAddStaffModal() 搬的；母本的重置密码只是一条提示，这里做成同样样子的弹层）。两种用法：
//   mode = 'add'  ：填称呼、登录账号、手机号（可不填）、选岗位 → 建账号。
//   mode = 'reset'：先确认，再让后端生成新的临时密码。
// 临时密码只在这个弹层里显示这一次、可以一键复制：只放在这个组件自己的变量里，关掉就没了，不存本地、不打日志。
// 跟母本不一样：岗位是这家店自己的岗位（母本写死四个）；岗位下面那行说明照岗位上的开关现拼（母本是写死的四句话）。
import { computed, ref } from 'vue'
import { state as coreState, closeOverlay, showToast } from '../../v62/core'
import { live, shopCreateStaff, shopResetPassword } from '../shopLive'

const props = defineProps<{ mode: string; staffId?: number; staffName?: string; account?: string }>()
const state = coreState as any
const adding = computed(() => props.mode === 'add')
// 能选的岗位：看的人能把人分进去的那些
const roles = computed<any[]>(() => ((state.shop && state.shop.positions) || []).filter((p: any) => p.assignable))
const name = ref('')
const acc = ref('')
const mobile = ref('')
const roleId = ref(0)
const cur = computed<any>(() => roles.value.find((r: any) => r.id === roleId.value) || roles.value[0] || null)
const curDesc = computed(() => {
  const r = cur.value
  if (!r) return '还没有可选的岗位'
  return [r.canCash ? '可收现金/会员' : '仅扫码买单', r.canBooks ? '看营业账本' : '', r.canRefund ? '退单/撤充' : ''].filter(Boolean).join(' · ')
})
// 做成以后要显示的：账号和临时密码
const done = ref<any>(null)
const val = (e: any) => String(e.detail.value || '')
function copy() {
  if (!done.value) return
  uni.setClipboardData({ data: done.value.password, showToast: false, success: () => showToast('临时密码已复制') } as any)
}
async function create() {
  if (live.busy || !cur.value) return
  const r = await shopCreateStaff({ name: name.value, account: acc.value, mobile: mobile.value, positionId: cur.value.id })
  // 临时密码没拿到（账号已经建好）：不显示空的密码框，关掉弹层，名单里点他的"重置密码"再拿
  if (r && r.password) { done.value = { who: name.value.trim(), account: r.account, password: r.password }; copy() } else if (r) closeOverlay()
}
async function reset() {
  if (live.busy) return
  const pwd = await shopResetPassword(props.staffId as number)
  if (pwd) { done.value = { who: props.staffName || '', account: props.account || '', password: pwd }; copy() }
}
</script>

<template>
  <view v-if="live.on" class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/82 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-3" data-qa="shop-staff-sheet">
      <view class="flex items-center justify-between">
        <view>
          <view class="text-sm font-semibold text-[#F4F6FA]">{{ done ? (adding ? '已开通 ' + done.who : '已重置 ' + done.who + ' 临时密码') : adding ? '添加新员工' : '重置密码 · ' + (staffName || '') }}</view>
          <view class="text-[10px] text-[#8E95A8] mt-0.5">{{ done ? '首次登录须修改' : adding ? '建完自动生成临时密码 · 首次登录强制自设新密码' : '旧手机登录立即失效 · 首次登录须修改' }}</view>
        </view>
        <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center" data-qa="shop-staff-close" @click="closeOverlay()">✕</view>
      </view>

      <!-- 做成了：账号和临时密码只在这里显示这一次 -->
      <template v-if="done">
        <view class="p-3.5 rounded-2xl card-metal text-xs space-y-1.5" data-qa="shop-staff-pwd-box">
          <view class="flex justify-between"><text class="text-[#8E95A8]">登录账号</text><text class="text-[#F4F6FA] font-medium font-mono-num">{{ done.account }}</text></view>
          <view class="flex justify-between"><text class="text-[#8E95A8]">临时密码</text><text class="text-[#F4F6FA] font-medium font-mono-num" data-qa="shop-staff-pwd">{{ done.password }}</text></view>
        </view>
        <view class="as-btn w-full py-3 rounded-full btn-silver text-xs text-center" data-qa="shop-staff-copy" @click="copy()">复制临时密码</view>
      </template>

      <template v-else-if="adding">
        <view class="grid grid-cols-2 gap-2">
          <input type="text" :value="name" :maxlength="20" placeholder="员工称呼（如 小陆）" placeholder-style="color:#6A6E80" class="px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] text-xs text-[#F3F4F8]" data-qa="shop-staff-name" @input="name = val($event)" />
          <input type="text" :value="acc" :maxlength="30" placeholder="登录账号（如 xiaolu）" placeholder-style="color:#6A6E80" class="px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-xs text-[#F3F4F8]" data-qa="shop-staff-account" @input="acc = val($event)" />
        </view>
        <input type="number" :value="mobile" :maxlength="11" placeholder="手机号（可不填）" placeholder-style="color:#6A6E80" class="w-full px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-xs text-[#F3F4F8]" data-qa="shop-staff-mobile" @input="mobile = val($event)" />
        <view class="space-y-1.5">
          <view class="text-[10.5px] text-[#8E95A8]">选择岗位（自动配齐 11 项细粒度权限）</view>
          <view class="grid grid-cols-2 gap-2">
            <view v-for="r in roles" :key="r.id" class="py-2 px-3 rounded-xl text-xs text-left" :class="cur && r.id === cur.id ? 'btn-silver' : 'btn-dark'" :data-qa="'shop-staff-role-' + r.id" @click="roleId = r.id">{{ r.name }}</view>
          </view>
          <view class="p-2.5 rounded-xl bg-white/[0.03] border border-white/[0.06] text-[10.5px] text-[#9DA4B8]">{{ curDesc }}</view>
        </view>
        <view class="as-btn w-full py-3 rounded-full btn-vapor text-xs text-center" data-qa="shop-staff-create" @click="create()">创建账号并复制临时密码</view>
      </template>

      <!-- 重置密码：这一层就是二次确认，点了才调后端 -->
      <template v-else>
        <view class="p-3.5 rounded-2xl card-metal text-xs space-y-1.5">
          <view class="flex justify-between"><text class="text-[#8E95A8]">登录账号</text><text class="text-[#F4F6FA] font-medium font-mono-num">{{ account }}</text></view>
        </view>
        <view class="as-btn w-full py-3 rounded-full btn-vapor text-xs text-center" data-qa="shop-staff-reset-yes" @click="reset()">确认重置</view>
      </template>
    </view>
  </view>
</template>
