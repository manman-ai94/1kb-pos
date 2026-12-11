<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 0.6.6 手机管店 · 员工与岗位：照 6.3 母本 renderShopStaffView() 搬的（结构、类名、文字照母本）。只有真数据下才有。
// 跟母本不一样的地方：顶上"生成员工微信扫码入职码 / 出码"那一条不画（后端没有微信绑定、扫码入职）；
// 筛选的胶囊母本是写死的三组，这里是这家店自己的岗位；停用、重置密码都要点两下（停用是行内再点一下，重置是弹层里确认）。
import { computed, ref } from 'vue'
import { state as coreState } from '../core'
import { live, shopToggleStaff } from '../live'
import { openAddStaffModal, openResetStaffSheet } from '../logic/shop63'

const state = coreState as any
const shop = computed<any>(() => state.shop || {})
const all = computed<any[]>(() => shop.value.staffs || [])
const positions = computed<any[]>(() => shop.value.positions || [])
// 选中的岗位：0 是全部
const f = ref(0)
const list = computed<any[]>(() => (f.value === 0 ? all.value : all.value.filter((s: any) => s.posId === f.value)))
const activeCnt = computed(() => all.value.filter((x: any) => x.active).length)
// 点了"停用"、等着再点一下确认的那个人
const confirmId = ref(0)
function toggle(st: any) {
  if (live.busy) return
  // 停用要再点一下确认；恢复直接做
  if (st.active && confirmId.value !== st.id) { confirmId.value = st.id; return }
  confirmId.value = 0
  shopToggleStaff(st)
}
</script>

<template>
  <view v-if="live.on" class="flex-1 flex flex-col overflow-hidden fade-in" data-qa="shop-staff-view">
    <view class="k63-sub-head">
      <view class="flex items-center gap-2 min-w-0">
        <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs shrink-0 text-center" data-qa="shop-back" @click="state.subScreen = null">‹</view>
        <view class="min-w-0">
          <view class="text-sm font-semibold text-[#F4F6FA] truncate">员工与岗位</view>
          <view class="text-[10px] text-[#8E95A8]">{{ activeCnt }} 人在职 · 停用不占名额</view>
        </view>
      </view>
    </view>

    <view class="k63-sm-action-bar">
      <view class="k63-sm-chip-row no-scrollbar">
        <view class="k63-sm-chip" :class="f === 0 ? 'k63-sm-chip-on' : ''" data-qa="shop-staff-filter-all" @click="f = 0; confirmId = 0">全部 {{ all.length }}</view>
        <view v-for="p in positions" :key="p.id" class="k63-sm-chip" :class="f === p.id ? 'k63-sm-chip-on' : ''" :data-qa="'shop-staff-filter-' + p.id" @click="f = p.id; confirmId = 0">{{ p.name }}</view>
      </view>
      <view class="k63-sm-add-btn" data-qa="shop-staff-add" @click="openAddStaffModal()">+ 招员工</view>
    </view>

    <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar">
      <view class="px-[18px] pb-6 space-y-2.5">
        <view v-for="st in list" :key="st.id" class="k63-sm-card space-y-2.5" :class="st.active ? '' : 'k63-sm-card-off'" :data-qa="'shop-staff-' + st.id">
          <view class="flex items-center justify-between gap-2">
            <view class="flex items-center gap-2.5 min-w-0">
              <view class="k63-sm-av" :class="st.owner ? 'k63-sm-av-boss' : ''">{{ st.name.slice(-1) }}</view>
              <view class="min-w-0">
                <view class="flex items-center gap-1.5">
                  <text class="text-[13.5px] font-semibold text-[#F4F6FA] truncate">{{ st.name }}</text>
                  <text v-if="st.role" class="k63-sm-perm">{{ st.role }}</text>
                  <text v-if="!st.active" class="k63-sm-perm k63-sm-perm-red">已停用</text>
                </view>
                <view class="text-[10px] text-[#7D8498] font-mono-num mt-0.5">账号 {{ st.account }}{{ st.phone ? ' · ' + st.phone : '' }}</view>
              </view>
            </view>
            <text v-if="st.owner" class="text-[10px] text-[#63697B]">最高权限</text>
            <view v-else-if="st.editable" class="k63-sm-soldout-btn" :class="st.active && confirmId !== st.id ? 'k63-sm-soldout-off' : 'k63-sm-soldout-on'" :data-qa="'shop-staff-toggle-' + st.id" @click="toggle(st)">{{ st.active ? (confirmId === st.id ? '确认停用' : '停用') : '恢复' }}</view>
          </view>
          <view class="flex items-center justify-between gap-2 pt-2 border-t border-white/[0.06]">
            <view class="flex items-center gap-1.5 flex-wrap">
              <template v-if="st.hasPos">
                <text v-if="st.canCash" class="k63-sm-perm k63-sm-perm-amber">可收现金/会员</text>
                <text v-else class="k63-sm-perm">仅扫码买单</text>
                <text v-if="st.canBooks" class="k63-sm-perm">看营业账本</text>
                <text v-if="st.canRefund" class="k63-sm-perm k63-sm-perm-red">退单/撤充</text>
              </template>
            </view>
            <text v-if="!st.owner && st.editable" class="text-[10.5px] text-[#9DA4B8] shrink-0" :data-qa="'shop-staff-reset-' + st.id" @click="openResetStaffSheet(st)">重置密码</text>
          </view>
        </view>
      </view>
    </scroll-view>
  </view>
</template>
