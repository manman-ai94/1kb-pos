<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 0.6.7 手机管店 · 常用签单人：母本没有这一块，照门店管理现成弹层的样子拼的。店主或有"后台管理"的人。
// 名单在签单挂账的面板上做成快捷胶囊（点一下填名字）。1 到 16 个字、不重名、最多 50 个，后端也拦。
// 删除要再点一下确认：第一下名字变成"删 某某？"，再点才真删。
import { computed, ref } from 'vue'
import { state as coreState, closeOverlay } from '../core'
import { live, shopAddSigner, shopDelSigner } from '../live'

const state = coreState as any
const list = computed<any[]>(() => (state.shop && state.shop.signers) || [])
const name = ref('')
const delId = ref(0)
const val = (e: any) => String(e.detail.value || '')
async function add() {
  if (live.busy || !name.value.trim()) return
  delId.value = 0
  if (await shopAddSigner(name.value)) name.value = ''
}
async function del(s: any) {
  if (live.busy) return
  if (delId.value !== s.id) { delId.value = s.id; return }
  await shopDelSigner(s)
  delId.value = 0
}
</script>

<template>
  <view v-if="live.on" class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/82 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-3" data-qa="shop-signer-sheet">
      <view class="flex items-center justify-between">
        <view>
          <view class="text-sm font-semibold text-[#F4F6FA]">常用签单人 · {{ list.length }} 人</view>
          <view class="text-[10px] text-[#8E95A8] mt-0.5">签单挂账时一点即填 · 点名字删除</view>
        </view>
        <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center" data-qa="shop-signer-close" @click="closeOverlay()">✕</view>
      </view>
      <view v-if="!list.length" class="p-2.5 rounded-xl bg-white/[0.03] border border-white/[0.06] text-[10.5px] text-[#9DA4B8]">还没有常用签单人</view>
      <view v-else style="max-height:200px;overflow-y:auto;">
        <view class="grid grid-cols-3 gap-2">
          <view v-for="s in list" :key="s.id" class="as-btn py-2 px-2 rounded-full text-[11px] text-center truncate" :class="delId === s.id ? 'btn-dark text-[#E5687D]' : 'btn-dark'" :data-qa="'shop-signer-del-' + s.id" @click="del(s)">{{ delId === s.id ? '再点一下删除' : s.name + ' ✕' }}</view>
        </view>
      </view>
      <view class="flex items-center gap-2">
        <input type="text" :value="name" :maxlength="16" placeholder="签单人称呼（如 陈股东）" placeholder-style="color:#6A6E80" class="flex-1 px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] text-xs text-[#F3F4F8]" data-qa="shop-signer-input" @input="name = val($event); delId = 0" />
        <view class="as-btn px-4 py-2.5 rounded-full text-xs text-center" :class="name.trim() ? 'btn-silver' : 'btn-dark'" data-qa="shop-signer-add" @click="add()">添加</view>
      </view>
    </view>
  </view>
</template>
