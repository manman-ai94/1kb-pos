<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.3 存酒到期唤醒里一位客人的详情：照母本 renderLockerGuestDetailSheet(g) 里拼的那一段原样搬的。
// 上面是这位客人和手机号（点了直拨）、他的几瓶酒；过期的多一块"续存酒周期"（+7 / +15 / +30 / +60 天）；
// 中间是一段能换口气的微信话术；底下三条路：复制话术去微信发、一键拨电话、发提醒短信。
// g 是打开那一刻的这位客人（母本也是这么传的）。没续过期的，名单变了（比如换了提醒状态）跟着名单里的走；
// 刚续过期的已经不在临期名单里了，就用手上这一份（话术是"刚帮你续了 N 天"那一句）。
import { computed } from 'vue'
import { state as coreState, fmt, closeOverlay } from '../core'
import {
  groupExpiringLockerGuests, buildGuestWakeCopy, fmtPhone, callGuestPhone, openLockerExpiringModal,
  extendGuestLockers, copyGuestWakeWechat, sendGuestWakeSms,
  wakeExpired, wakeDaysText,
} from '../logic/board63'

const props = defineProps<{ g: any }>()
const state = coreState as any
const g = computed<any>(() => (props.g.extended ? props.g : (groupExpiringLockerGuests() as any[]).find((x) => x.tail === props.g.tail) || props.g))
const tone = computed<string>(() => state.lockerWakeTone || 'casual')
const copy = computed(() => buildGuestWakeCopy(g.value, tone.value))
const doneType = computed(() => (state.lockerRemindedGuests || {})[g.value.tail])
const doneWx = computed(() => doneType.value === 'wx')
const RENEW_DAYS = [7, 15, 30, 60]
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 flex flex-col justify-between k63-td-tall k64-safe-b overflow-hidden">
      <view class="space-y-4">
        <view class="flex items-center justify-between">
          <view class="text-xs text-[#9298AA] flex items-center gap-1" data-qa="wake-detail-back" @click="openLockerExpiringModal(null)">‹ 返回列表</view>
          <view class="w-7 h-7 rounded-full btn-dark text-xs flex items-center justify-center" data-qa="wake-detail-close" @click="closeOverlay()">✕</view>
        </view>

        <!-- VIP At-a-Glance Header + 1-Tap Phone Dial -->
        <view class="flex items-center justify-between gap-2">
          <view class="flex items-center gap-3">
            <view class="k63-wake-av" style="width:38px;height:38px;font-size:14px;">{{ g.short }}</view>
            <view>
              <view class="flex items-center gap-2">
                <text class="text-sm font-semibold text-[#F4F6FA]">{{ g.guest }}</text>
                <text v-if="g.lastSpend > 0" class="font-mono-num text-[10.5px] text-[#9298AA]">上次消费 {{ fmt(g.lastSpend) }}</text>
              </view>
              <view class="k63-phone-pill font-mono-num mt-1" style="color:#F4F6FA;" data-qa="wake-detail-call" @click="callGuestPhone(g.phone, g.guest)">
                <text>☎</text><text>{{ fmtPhone(g.phone) }}</text><text class="text-[10px] text-[#E5687D]">拨打 ›</text>
              </view>
            </view>
          </view>
        </view>

        <!-- Grouped Bottles -->
        <view class="flex flex-wrap gap-1.5">
          <view v-for="b in g.bottles" :key="b._id || b.slot" class="px-2.5 py-1 rounded-xl bg-white/[0.035] border border-white/[0.08] text-[10.5px] text-[#D2D8E8] font-mono-num">
            {{ b.slot }} {{ b.wine }} · {{ Number(b.remain) >= 10 ? '整瓶 1 支' : ('余瓶 0.' + Math.max(1, Math.min(9, Math.round(Number(b.remain) || 1))) + ' 支') }} · <text :class="b.expireDays <= 3 ? 'text-[#E5687D]' : 'text-[#9298AA]'">{{ wakeDaysText(b.expireDays) }}</text>
          </view>
        </view>

        <!-- Expired Bonus Action: Choose Renewal Period! -->
        <view v-if="wakeExpired(g.minDays)" class="p-3 rounded-2xl card-crimson space-y-2.5">
          <view class="flex items-center justify-between text-xs">
            <text class="text-[#F4F6FA] font-medium">给这瓶酒续存酒周期</text>
            <text class="text-[10px] text-[#E5687D]">续完自动更新唤醒话术</text>
          </view>
          <view class="grid grid-cols-4 gap-1.5">
            <view v-for="days in RENEW_DAYS" :key="days" class="as-btn py-2 rounded-full font-mono-num text-[11px] text-center" :class="days === 30 ? 'btn-silver' : 'btn-dark'" :data-qa="'wake-renew-' + days" @click="extendGuestLockers(g.tail, days)">+{{ days }}天</view>
          </view>
        </view>

        <!-- Clean Single Message Box -->
        <view class="p-3.5 rounded-2xl bg-[#08080C] border border-white/[0.08] space-y-2">
          <view class="flex items-center justify-between text-[10.5px]">
            <text class="text-[#9298AA]">微信人话建议</text>
            <text class="text-[#D2D8E8] underline underline-offset-2" data-qa="wake-detail-tone" @click="state.lockerWakeTone = (state.lockerWakeTone === 'casual' ? 'polite' : 'casual')">{{ tone === 'casual' ? '换主理人礼貌版' : '换熟人随口约' }}</text>
          </view>
          <view class="text-[12px] text-[#F4F6FA] leading-relaxed">“{{ copy }}”</view>
        </view>
      </view>
      <!-- 3-Path Execution: WeChat Copy / Direct Phone Call / SMS -->
      <view class="space-y-2 pt-3">
        <view class="as-btn w-full py-3 rounded-full text-xs text-center" :class="doneWx ? 'btn-silver' : 'btn-vapor'" data-qa="wake-detail-copy" @click="copyGuestWakeWechat(g.tail, g)">{{ doneType === 'wx' ? '已复制话术 · 去微信粘贴发送 ✓' : '复制话术，去微信发给 TA' }}</view>
        <view class="grid grid-cols-2 gap-2">
          <view class="as-btn py-2.5 rounded-full btn-dark text-xs text-center" data-qa="wake-detail-call2" @click="callGuestPhone(g.phone, g.guest)">☎ 一键拨打电话</view>
          <view class="as-btn py-2.5 rounded-full btn-dark text-xs text-center" data-qa="wake-detail-sms" @click="sendGuestWakeSms(g.tail, g)">{{ doneType === 'sms' ? '已发提醒短信 ✓' : '发提醒短信' }}</view>
        </view>
      </view>
    </view>
  </view>
</template>
