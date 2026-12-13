<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 空台开台面板：照 Gemini 原型 renderEmptyTableSheet(tid) 里那一段 HTML 原样搬的（结构、类名、文字都不改）。
// 打开：openOverlay('EmptyTableSheet', { tid })（logic/tables.ts 的 openEmptyTableSheet / renderEmptyTableSheet）。
import { live } from '../live'
import { computed } from 'vue'
import { state as coreState, closeOverlay } from '../core'
import { matchOpenTail, confirmOpenTable, createReservation } from '../logic/tables'

const props = defineProps<{ tid: string }>()
const state = coreState as any

const t = computed(() => state.tables.find((x: any) => x.id === props.tid))
const f = computed(() => state.openForm)
import { todayStr } from '../live'
</script>

<template>
  <view v-if="t" class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="closeOverlay()"></view>
    <scroll-view scroll-y enhanced :show-scrollbar="false" class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] max-h-[85%] overflow-y-auto no-scrollbar">
      <view class="k64-sheet-pad p-5 pb-7 space-y-4">
        <view class="flex items-center justify-between">
          <view>
            <text class="font-display text-lg font-semibold text-[#F3F4F8]">{{ t.id }} 开台</text> <text class="text-xs text-[#8E93A4] ml-2">{{ t.area }} · {{ t.seats }}座</text>
          </view>
          <view class="w-8 h-8 rounded-full btn-dark text-xs flex items-center justify-center" @click="closeOverlay()">✕</view>
        </view>

        <view class="flex items-center justify-between py-2 border-b border-white/[0.06]">
          <text class="text-xs text-[#8E93A4]">人数</text>
          <view class="flex items-center gap-3">
            <view class="w-8 h-8 rounded-full btn-dark font-mono-num flex items-center justify-center" @click="state.openForm.guests = Math.max(1, state.openForm.guests - 1)">−</view>
            <text class="font-mono-num text-base w-6 text-center">{{ f.guests }}</text>
            <view class="w-8 h-8 rounded-full btn-dark font-mono-num flex items-center justify-center" @click="state.openForm.guests = Math.min(12, state.openForm.guests + 1)">+</view>
          </view>
        </view>

        <view class="flex items-center justify-between py-2 border-b border-white/[0.06]">
          <text class="text-xs text-[#8E93A4] shrink-0">营销 / 归属</text>
          <!-- 员工多了（原型只有三个人）：名字不换行、不挤扁，这一排自己横着滑；首位支持选「自来客」（无营销归属） -->
          <view class="flex gap-1.5 ml-2 min-w-0 overflow-x-auto no-scrollbar">
            <view v-for="s in ['自来客', ...(state.staffList || [])]" :key="s" class="as-btn px-3 py-1 rounded-full text-xs text-center shrink-0 whitespace-nowrap" :class="f.staff === s ? 'btn-silver' : 'btn-dark'" @click="state.openForm.staff = s">{{ s }}</view>
          </view>
        </view>

        <view class="space-y-2">
          <view class="flex items-center justify-between">
            <text class="text-xs text-[#8E93A4]">熟客尾号（查存酒与小抄）</text>
            <view v-if="!live.on" class="as-btn text-[10px] text-[#CFD6E6] underline underline-offset-2 text-center" @click="matchOpenTail(tid, '8842')">试填 8842</view>
          </view>
          <input :value="f.tail" placeholder="输入手机后 4 位（选填）" placeholder-style="color:#9ca3af" :maxlength="4" class="w-full px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.09] text-xs font-mono-num text-[#F3F4F8] outline-none" style="height:38px" @input="matchOpenTail(tid, ($event as any).detail.value)" />
          <view v-if="f.matchedLocker" class="p-3 rounded-xl card-crimson flex items-center justify-between gap-2">
            <view class="text-[11px]">
              <view class="text-[#F3F4F8] font-medium">{{ f.matchedLocker.guest }} · {{ f.matchedLocker.slot }} {{ f.matchedLocker.wine }}</view>
              <view class="text-[#8E93A4] mt-0.5">{{ f.matchedLocker.inUseTable ? '已在 ' + f.matchedLocker.inUseTable + ' 饮用中' : '余 ' + f.matchedLocker.remain + ' 成 · ' + f.matchedLocker.pref }}</view>
            </view>
            <view v-if="!f.matchedLocker.inUseTable" class="as-btn px-2.5 py-1 rounded-full text-[10px] shrink-0 text-center" :class="f.takeOutLocker ? 'btn-vapor' : 'btn-dark'" @click="state.openForm.takeOutLocker = !state.openForm.takeOutLocker">{{ f.takeOutLocker ? '已选开台取酒' : '顺手取酒' }}</view>
          </view>
        </view>

        <view>
          <view class="text-[11px] text-[#8E93A4] flex items-center gap-1" @click="state.openForm.showMore = !state.openForm.showMore">
            <text>{{ live.on ? '更多（低消）' : '更多（低消 / 开台例送）' }}</text><text>{{ f.showMore ? '▴' : '▾' }}</text>
          </view>
          <view v-if="f.showMore" class="mt-2.5 p-3 rounded-xl bg-white/[0.03] border border-white/[0.06] space-y-2.5">
            <view class="flex items-center justify-between">
              <text class="text-[11px] text-[#8E93A4]">卡座低消</text>
              <view class="flex gap-1.5">
                <view v-for="v in [0, 500, 1000, 2000]" :key="v" class="as-btn px-2.5 py-1 rounded-full text-[10px] font-mono-num text-center" :class="f.minSpend === v ? 'btn-silver' : 'btn-dark'" @click="state.openForm.minSpend = v">{{ v === 0 ? '无' : '¥' + v }}</view>
              </view>
            </view>
            <!-- 开台例送：门店还没配送哪一款，真数据下先不出这个开关（Gemini：别留死按钮）。门店设置里能配了再放出来 -->
            <view v-if="!live.on" class="flex items-center justify-between">
              <text class="text-[11px] text-[#8E93A4]">开台例送（盐烤坚果 ¥0）</text>
              <view class="as-btn px-3 py-1 rounded-full text-[10px] text-center" :class="f.includeGift ? 'btn-silver' : 'btn-dark'" @click="state.openForm.includeGift = !state.openForm.includeGift">{{ f.includeGift ? '开启' : '关闭' }}</view>
            </view>
          </view>
        </view>

        <!-- 预订锁台：原型里没有新建预订的入口，用户 2026-12-09 定放这里；只有真数据下才出（对照页跟原型照旧一样） -->
        <view v-if="live.on">
          <view class="text-[11px] text-[#8E93A4] flex items-center gap-1" @click="state.openForm.showReserve = !state.openForm.showReserve">
            <text>预订锁台（先留桌 / 收定金）</text><text>{{ f.showReserve ? '▴' : '▾' }}</text>
          </view>
          <view v-if="f.showReserve" class="mt-2.5 p-3 rounded-xl bg-white/[0.03] border border-white/[0.06] space-y-2.5">
            <view class="flex items-center justify-between">
              <text class="text-[11px] text-[#8E93A4]">客人称呼</text>
              <input :value="f.reserveName" placeholder="如 陈小姐" placeholder-style="color:#6A6E80" :maxlength="12" class="w-20 px-2 py-1 rounded-lg bg-[#08080C] border border-white/[0.1] text-right text-xs" style="width:120px" @input="state.openForm.reserveName = ($event as any).detail.value" />
            </view>
            <view class="flex items-center justify-between">
              <text class="text-[11px] text-[#8E93A4]">预订日期（只有今晚的才锁台）</text>
              <picker mode="date" :value="f.reserveDate || todayStr()" :start="todayStr()" @change="state.openForm.reserveDate = ($event as any).detail.value">
                <view class="as-btn px-3 py-1 rounded-full text-[10px] font-mono-num text-center btn-silver">{{ !f.reserveDate || f.reserveDate === todayStr() ? '今晚' : f.reserveDate.slice(5).replace('-', '月') + '日' }}</view>
              </picker>
            </view>
            <view class="flex items-center justify-between">
              <text class="text-[11px] text-[#8E93A4]">预计到店</text>
              <picker mode="time" :value="f.reserveTime || '21:00'" @change="state.openForm.reserveTime = ($event as any).detail.value">
                <view class="as-btn px-3 py-1 rounded-full text-[10px] font-mono-num text-center" :class="f.reserveTime ? 'btn-silver' : 'btn-dark'">{{ f.reserveTime || '选时间' }}</view>
              </picker>
            </view>
            <view class="flex items-center justify-between">
              <text class="text-[11px] text-[#8E93A4]">定金（元，不收填 0）</text>
              <input type="digit" :value="f.reserveDeposit" placeholder="0" placeholder-style="color:#6A6E80" class="w-20 px-2 py-1 rounded-lg bg-[#08080C] border border-white/[0.1] font-mono-num text-right text-xs" @input="state.openForm.reserveDeposit = ($event as any).detail.value" />
            </view>
            <view class="flex items-center justify-between">
              <text class="text-[11px] text-[#8E93A4]">定金收款</text>
              <view class="flex gap-1.5">
                <view class="as-btn px-3 py-1 rounded-full text-[10px] text-center" :class="f.reserveMethod !== 'ali' ? 'btn-silver' : 'btn-dark'" @click="state.openForm.reserveMethod = 'wx'">微信</view>
                <view class="as-btn px-3 py-1 rounded-full text-[10px] text-center" :class="f.reserveMethod === 'ali' ? 'btn-silver' : 'btn-dark'" @click="state.openForm.reserveMethod = 'ali'">支付宝</view>
              </view>
            </view>
            <view class="as-btn w-full py-3 rounded-full btn-vapor text-xs text-center" @click="createReservation(tid)">{{ !f.reserveDate || f.reserveDate === todayStr() ? '确认锁台' : '记下预订（当天才锁台）' }}</view>
          </view>
        </view>

        <!-- 展开了"预订锁台"就不出这两个开台的按钮：以前填着预订的表，手一滑点成了开台（Gemini 复验提的） -->
        <view v-if="!(live.on && f.showReserve)" class="grid grid-cols-3 gap-2 pt-1">
          <view class="as-btn py-3 rounded-full btn-dark text-xs text-center" @click="confirmOpenTable(tid, false)">仅开台</view>
          <view class="as-btn col-span-2 py-3 rounded-full btn-vapor text-xs text-center" @click="confirmOpenTable(tid, true)">开台并点单</view>
        </view>
      </view>
    </scroll-view>
  </view>
</template>
