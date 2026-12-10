<!--
  每日经营小结（增值模块，店里开通了才有）：把一天的数写成几句大白话，放在老板的工作台（平板）、看板（手机）上。
  打开时：关店了给今天的，不然给昨天的。左右两个箭头翻前一天、后一天。
  两种样子：
    平板的工作台（照原来）：一张卡片，几句话全写出来，箭头在卡片上。
    手机的看板（fold，2026-12-08 新导航）：卡片上只露第一句（放不下折到第二行为止），点了从底部滑出面板：全文，和翻前一天、后一天的箭头。
      卡片上一直是打开时默认给的那一天（base）；面板里翻到哪天都不动卡片，下次点开又从那一天看起。
-->
<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import * as Api from '@/api/bar'
import type { Digest } from '@/api/bar'
import { bizDate } from '@/utils/ledger'

defineProps<{
  /** 手机看板上的样子：只露第一句，点开看全文 */
  fold?: boolean
}>()

const data = ref<Digest | null>(null) // 正在看的那一天（平板：卡片上的；手机：面板里的）
const base = ref<Digest | null>(null) // 打开时默认给的那一天（手机卡片上露的那一句）
const open = ref(false) // 手机上的面板
let seq = 0 // 翻得快的时候，只认最后一次取回来的
const load = (daysAgo?: number) => {
  const n = ++seq
  return Api.getDigest(daysAgo == null ? undefined : bizDate(-daysAgo))
    .then((d) => {
      if (n !== seq) return
      data.value = d
      if (daysAgo == null) base.value = d
    })
    .catch(() => {})
}
onMounted(() => load())

const titleOf = (d: Digest | null) => (!d ? '小结' : d.daysAgo === 0 ? '今日小结' : d.daysAgo === 1 ? '昨日小结' : '小结')
const title = computed(() => titleOf(data.value))
const older = () => data.value && data.value.daysAgo < 60 && load(data.value.daysAgo + 1)
const newer = () => data.value && data.value.daysAgo > 0 && load(data.value.daysAgo - 1)
// 手机：点开面板，从卡片上那一天看起
const show = () => {
  seq++ // 上一次翻页还没回来的不要了
  data.value = base.value
  open.value = true
}
</script>

<template>
  <!-- 手机的看板：只露第一句，点开看全文 -->
  <view v-if="fold && base" class="dg-wrap">
    <view class="card dg-fold tap" @click="show">
      <view class="dg-fold-head">
        <text class="lab">{{ titleOf(base) }}</text>
        <text class="dg-date">{{ base.dateText }}</text>
        <image class="wk-more-icon dg-fold-go" src="/static/icons/chevron.svg" />
      </view>
      <view class="dg-fold-line">{{ base.lines[0] || '' }}</view>
    </view>
    <view class="mask" :class="{ 'is-open': open }" style="z-index: 40" @click="open = false"></view>
    <view class="sheet card is-fit dg-sheet" :class="{ 'is-open': open }" style="z-index: 41">
      <view class="sheet-bar"></view>
      <template v-if="data">
        <view class="dg-sheet-head">
          <text class="sheet-title serif">{{ title }}</text>
          <view class="dg-arrows">
            <text class="dg-arrow tap" :class="{ 'is-off': data.daysAgo >= 60 }" @click="older">‹</text>
            <text class="dg-arrow tap" :class="{ 'is-off': data.daysAgo === 0 }" @click="newer">›</text>
          </view>
        </view>
        <text class="dg-sheet-date">{{ data.dateText }}</text>
        <scroll-view scroll-y class="dg-sheet-lines">
          <text v-for="(line, i) in data.lines" :key="i" class="dg-line" :class="{ 'is-first': i === 0 && data.hasData }">{{ line }}</text>
        </scroll-view>
      </template>
    </view>
  </view>

  <!-- 平板的工作台：照原来，全写在卡片上 -->
  <view v-else-if="!fold && data" class="card dg">
    <view class="dg-head">
      <text class="lab">{{ title }}</text>
      <text class="dg-date">{{ data.dateText }}</text>
      <view class="dg-arrows">
        <text class="dg-arrow tap" @click="older">‹</text>
        <text class="dg-arrow tap" :class="{ 'is-off': data.daysAgo === 0 }" @click="newer">›</text>
      </view>
    </view>
    <text v-for="(line, i) in data.lines" :key="i" class="dg-line" :class="{ 'is-first': i === 0 && data.hasData }">{{ line }}</text>
  </view>
</template>

<style>
.dg {
  margin-top: 12px;
  border-radius: 20px;
  padding: 12px 10px 16px 18px;
}
.dg-head {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 4px;
}
.dg-date {
  font-size: 12px;
  color: var(--mute);
}
.dg-arrows {
  margin-left: auto;
  display: flex;
}
.dg-arrow {
  width: 34px;
  height: 34px;
  text-align: center;
  line-height: 32px;
  font-size: 20px;
  color: var(--txt2);
}
.dg-arrow.is-off {
  opacity: 0.25;
}
.dg-line {
  display: block;
  padding-right: 8px;
  margin-top: 6px;
  font-size: 15px;
  line-height: 23px;
  color: var(--txt2);
}
/* 第一句是最要紧的：收了多少 */
.dg-line.is-first {
  margin-top: 0;
  font-size: 17px;
  line-height: 26px;
  font-weight: 600;
  color: #fff;
}

/* ---------- 手机的看板：只露第一句 ---------- */
.dg-fold {
  margin-top: 12px;
  padding: 14px 14px 14px 18px;
}
.dg-fold-head {
  display: flex;
  align-items: center;
  gap: 10px;
}
.dg-fold-go {
  margin-left: auto;
}
.dg-fold-line {
  margin-top: 6px;
  padding-right: 4px;
  font-size: 15px;
  line-height: 22px;
  color: var(--txt);
  /* 最多两行，再长的点开看 */
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
/* 点开的面板：标题和翻页的箭头一行，下面是日期和全文 */
.dg-sheet-head {
  display: flex;
  align-items: center;
}
.dg-sheet-head .dg-arrows {
  margin-right: -8px;
}
.dg-sheet-date {
  display: block;
  margin-top: 4px;
  font-size: 13px;
  color: var(--mute);
}
.dg-sheet-lines {
  flex: none;
  max-height: 58vh;
  margin-top: 14px;
}
</style>
