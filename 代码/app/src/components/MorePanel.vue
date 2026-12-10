<!--
  更多（手机首页底下最后一格，2026-12-08 新导航）：最上面是自己，下面一组一组的入口，每行右边写现在的状态。
  这一块只管画：有哪几组、每行写什么状态、谁看得到哪一行，都是首页（pages/home）算好了传进来的；点了哪一行也交回首页去开。
    最上面的名片：点了进"我的"页（改密码、退出登录）。
    名片下面那一行"本班业绩"（stat）：店里开通了业绩和提成、这台设备上又不给看营业数的人才有，点了进"我的业绩"页。
    组：当班（交班、沽清、记一笔）、客人（存酒）、经营（记账、业绩、出品）。一行都没有的组不传进来。
  每行左边的小图标在 static/icons/ 里，文件名是"这一行的 key 加 -row"（shift-row.svg）。
  状态前面带红点的（alert）：没交班、存酒即将到期。
-->
<script setup lang="ts">
import { minusSign, yuan } from '@/utils/format'

defineProps<{
  /** 名片：称呼、下面一行小字（店名 · 岗位） */
  name: string
  sub: string
  /** 本班业绩那一行。不给就没有这一行。amount 单位：分 */
  stat: { amount: number; sub: string } | null
  groups: { key: string; name: string; rows: { key: string; name: string; val: string; alert: boolean }[] }[]
}>()
const emit = defineEmits<{ (e: 'me'): void; (e: 'stat'): void; (e: 'go', key: string): void }>()
</script>

<template>
  <view class="mr-wrap">
    <view class="card">
      <view class="mr-me tap" @click="emit('me')">
        <view class="profile-avatar serif">{{ name.slice(0, 1) }}</view>
        <view class="mr-me-info">
          <text class="profile-name serif">{{ name }}</text>
          <text class="profile-sub">{{ sub }}</text>
        </view>
        <image class="mine-row-arrow" src="/static/icons/chevron.svg" />
      </view>
      <view v-if="stat" class="mr-stat tap" @click="emit('stat')">
        <text class="mr-stat-lab">本班业绩</text>
        <text class="mr-stat-num serif">{{ minusSign(stat.amount) }}<text class="money-sign">¥</text>{{ yuan(Math.abs(stat.amount)) }}</text>
        <text class="mr-stat-sub">{{ stat.sub }}</text>
        <image class="mine-row-arrow" src="/static/icons/chevron.svg" />
      </view>
    </view>

    <view v-for="g in groups" :key="g.key">
      <text class="mr-glab">{{ g.name }}</text>
      <view class="card mine-list mr-list">
        <view v-for="r in g.rows" :key="r.key" class="mine-row mr-row tap" :class="'mr-row-' + r.key" @click="emit('go', r.key)">
          <image class="mr-ico" :src="`/static/icons/${r.key}-row.svg`" />
          <text class="mr-name">{{ r.name }}</text>
          <view class="mr-val">
            <view v-if="r.alert" class="dot dot-red"></view>
            <text class="mr-val-text">{{ r.val }}</text>
          </view>
          <image class="mine-row-arrow" src="/static/icons/chevron.svg" />
        </view>
      </view>
    </view>
  </view>
</template>

<style>
/* 名片：头像、称呼和岗位、右边一个小箭头 */
.mr-me {
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 18px 14px 18px 18px;
}
.mr-me-info {
  flex: 1;
  min-width: 0;
}
/* 名片下面一行：本班业绩 ¥952.60　　5 单 · 提成 ¥12 › */
.mr-stat {
  margin: 0 14px 0 18px;
  min-height: 52px;
  border-top: 0.5px solid var(--hair);
  display: flex;
  align-items: center;
  gap: 10px;
}
.mr-stat-lab {
  flex: none;
  font-size: 13px;
  color: var(--mute);
}
.mr-stat-num {
  flex: none;
  font-size: 20px;
  line-height: 26px;
  font-weight: 500;
  color: var(--txt);
}
.mr-stat-sub {
  flex: 1;
  min-width: 0;
  text-align: right;
  font-size: 13px;
  color: var(--mute);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
/* 组名：当班、客人、经营 */
.mr-glab {
  display: block;
  margin: 22px 6px 9px;
  font-size: 13px;
  line-height: 18px;
  letter-spacing: 0.08em;
  color: var(--mute);
}
.mine-list.mr-list {
  margin-top: 0;
  padding: 0 14px 0 16px;
}
.mr-ico {
  width: 22px;
  height: 22px;
  flex: none;
}
.mr-name {
  flex: none;
  font-size: 16px;
  color: var(--txt);
}
/* 右边的状态：放不下的用省略号，名字不让它挤 */
.mr-val {
  flex: 1;
  min-width: 0;
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 7px;
}
.mr-val-text {
  min-width: 0;
  font-size: 14px;
  color: var(--mute);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
</style>
