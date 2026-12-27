<script setup lang="ts">
// 小程序组件去外层壳，保证 flex 布局在微信端与 H5 100% 一致
defineOptions({ options: { virtualHost: true } })
// 1.3.0 Slice 4（#4c）：商品服务员单品固定提成批量设置页
// 左商品分类 + 右商品列表：支持勾选批量填入统一固定提成金额 / 批量清空，或逐行直接输入单品固定提成，一键批量保存！
// 严守 Helium P0-4：后端统一写入 mode=1 固定金额，完整透传保留阶梯规则、充卡比例与未改动商品（含老规则 mode=2 兼容只读不崩溃）。
import { computed, reactive, ref, watch } from 'vue'
import { state as coreState, fmt, showToast } from '../../v62/core'
import { closeShopScreen } from '../../v62/shopBridge'
import { openShopScreen } from '../../v62/logic/shop63'
import {
  live,
  shopIsOwner,
  shopPerfOn,
  shopBatchSaveWaiterFixed,
  bpPct,
} from '../shopLive'
import { fen, yuan } from '../../v62/live/shared'

const state = coreState as any
const shop = computed<any>(() => state.shop || {})
const rule = computed<any>(() => shop.value.rule)
const owner = computed(() => shopIsOwner())
const perfOn = computed(() => shopPerfOn())
const isRuleUninitialized = computed(() => perfOn.value && !!rule.value && !rule.value.effectiveFrom)

// 1.3.0 Slice 4（Helium P1-6 / Carbon P1-4）：保留已下架商品（标已下架），保证与规则页计数一致且可清理已下架商品固定提成配额
const all = computed<any[]>(() => shop.value.products || [])
const cats = computed<any[]>(() => shop.value.cats || [])

const catId = ref<number>(0)
const filterMode = ref<number>(0) // 0 全部 / 1 已设固定提成 / 2 未设
const searchKw = ref<string>('')
const pickedIds = ref<number[]>([])
const batchYuan = ref<string>('')

// 服务端当前快照：pid -> { mode, amountFen, rateBp }
const serverRuleMap = computed<Record<number, { mode: number; amountFen: number; rateBp: number }>>(() => {
  const map: Record<number, { mode: number; amountFen: number; rateBp: number }> = {}
  const prods: any[] = (rule.value && rule.value.products) || []
  prods.forEach((p: any) => {
    if (!p || p.removed || !p.productId) return
    map[Number(p.productId)] = {
      mode: Number(p.mode || 1),
      amountFen: p.amount != null ? Number(p.amount) : 0,
      rateBp: p.rateBp != null ? Number(p.rateBp) : 0,
    }
  })
  return map
})

function fmtYuanStr(amountFen: number): string {
  if (!amountFen || amountFen <= 0) return ''
  const v = yuan(amountFen)
  return String(v).replace(/(\.\d*?[1-9])0+$/, '$1').replace(/\.0+$/, '')
}

function serverFixedText(pid: number): string {
  const s = serverRuleMap.value[pid]
  if (!s || s.mode === 2 || !(s.amountFen > 0)) return ''
  return fmtYuanStr(s.amountFen)
}

function legacyRateBpOf(pid: number): number | null {
  const s = serverRuleMap.value[pid]
  if (!s || s.mode !== 2) return null
  return s.rateBp
}

// 本地草稿映射：只存用户改动过的商品（pid -> 文本，'' 表示清除固定提成）
const drafts = reactive<Record<number, string>>({})

// 当后端规则版本真实变更时，清空本地已保存草稿（纳入 rateBp，避免同版本轮询刷掉未保存草稿）
watch(
  () => (rule.value ? `${rule.value.effectiveFrom || ''}:${((rule.value.products) || []).length}:${((rule.value.products) || []).map((x: any) => `${x.productId}=${x.mode || 1}:${x.amount != null ? x.amount : ''}:${x.rateBp != null ? x.rateBp : ''}`).join(',')}` : ''),
  (nv, ov) => {
    if (ov && nv !== ov) {
      Object.keys(drafts).forEach((k) => {
        delete drafts[Number(k)]
      })
    }
  },
)

function displayText(pid: number): string {
  if (Object.prototype.hasOwnProperty.call(drafts, pid)) {
    return drafts[pid]
  }
  return serverFixedText(pid)
}

function setDraft(pid: number, raw: string) {
  const clean = raw
  const orig = serverFixedText(pid)
  const hasLegacy = legacyRateBpOf(pid) != null
  if (clean.trim() === orig && !hasLegacy) {
    delete drafts[pid]
  } else {
    drafts[pid] = clean
  }
}

function isRowDirty(pid: number): boolean {
  if (!Object.prototype.hasOwnProperty.call(drafts, pid)) return false
  const cur = String(drafts[pid]).trim()
  if (legacyRateBpOf(pid) != null) return true
  return cur !== serverFixedText(pid)
}

function isClearingLegacy(pid: number): boolean {
  return legacyRateBpOf(pid) != null
    && Object.prototype.hasOwnProperty.call(drafts, pid)
    && String(drafts[pid]).trim() === ''
}

function hasEffectiveFixed(pid: number): boolean {
  const txt = displayText(pid).trim()
  return /^\d+(\.\d{1,2})?$/.test(txt) && fen(Number(txt)) > 0
}

const configuredCount = computed(() => all.value.filter((p: any) => hasEffectiveFixed(Number(p.id))).length)

const list = computed<any[]>(() => {
  const q = searchKw.value.trim().toLowerCase()
  return all.value.filter((p: any) => {
    const pid = Number(p.id)
    if (filterMode.value === 1 && !hasEffectiveFixed(pid)) return false
    if (filterMode.value === 2 && hasEffectiveFixed(pid)) return false
    if (catId.value !== 0 && Number(p.catId) !== catId.value) return false
    if (q && !String(p.name || '').toLowerCase().includes(q)) return false
    return true
  })
})

const dirtyEntries = computed<{ productId: number; raw: string }[]>(() => {
  const out: { productId: number; raw: string }[] = []
  const validIds = new Set(all.value.map((p: any) => Number(p.id)))
  Object.keys(drafts).forEach((k) => {
    const pid = Number(k)
    if (!validIds.has(pid)) return
    if (isRowDirty(pid)) {
      out.push({ productId: pid, raw: String(drafts[pid] || '').trim() })
    }
  })
  return out
})

const allVisiblePicked = computed(() => {
  if (!list.value.length) return false
  return list.value.every((p: any) => pickedIds.value.includes(Number(p.id)))
})

function isPicked(id: number): boolean {
  return pickedIds.value.includes(Number(id))
}

function togglePick(id: number) {
  if (!owner.value) return
  const n = Number(id)
  if (pickedIds.value.includes(n)) {
    pickedIds.value = pickedIds.value.filter((x) => x !== n)
  } else {
    pickedIds.value = [...pickedIds.value, n]
  }
}

function togglePickAllVisible() {
  if (!owner.value) return
  const visIds = list.value.map((p: any) => Number(p.id))
  if (!visIds.length) return
  if (allVisiblePicked.value) {
    const drop = new Set(visIds)
    pickedIds.value = pickedIds.value.filter((id) => !drop.has(id))
  } else {
    const merged = new Set(pickedIds.value)
    visIds.forEach((id) => merged.add(id))
    pickedIds.value = Array.from(merged)
  }
}

const val = (e: any) => String((e && e.detail && e.detail.value) || '')

function applyBatchYuan() {
  if (!owner.value) return
  if (!pickedIds.value.length) {
    showToast('请先勾选商品', true)
    return
  }
  const raw = batchYuan.value.trim()
  if (!/^\d+(\.\d{1,2})?$/.test(raw)) {
    showToast('请填写正确的固定提成金额（最多 2 位小数）', true)
    return
  }
  const num = Number(raw)
  if (!Number.isFinite(num) || num < 0 || num > 10000) {
    showToast('固定提成金额范围 0–10000 元', true)
    return
  }
  const normalized = num === 0 ? '' : fmtYuanStr(fen(num))
  pickedIds.value.forEach((pid) => setDraft(pid, normalized))
  showToast(num === 0 ? `已清空 ${pickedIds.value.length} 款商品提成（点下方保存生效）` : `已为 ${pickedIds.value.length} 款填入 ¥${normalized}/份（点下方保存生效）`)
}

function clearBatchPicked() {
  if (!owner.value || !pickedIds.value.length) return
  pickedIds.value.forEach((pid) => setDraft(pid, ''))
  showToast(`已清空 ${pickedIds.value.length} 款商品提成（点下方保存生效）`)
}

function resetAllDrafts() {
  Object.keys(drafts).forEach((k) => {
    delete drafts[Number(k)]
  })
}

async function submitBatchSave() {
  if (!owner.value || live.busy) return
  if (isRuleUninitialized.value) {
    showToast('请先在提成规则页初始化门店提成规则', true)
    return
  }
  if (!dirtyEntries.value.length) {
    showToast('暂无修改项需要保存', true)
    return
  }
  const payload: { productId: number; amount: number | null }[] = []
  for (const item of dirtyEntries.value) {
    if (item.raw === '') {
      payload.push({ productId: item.productId, amount: null })
      continue
    }
    if (!/^\d+(\.\d{1,2})?$/.test(item.raw)) {
      const p = all.value.find((x: any) => Number(x.id) === item.productId)
      showToast(`《${p ? p.name : ''}》提成金额格式不对（最多 2 位小数）`, true)
      return
    }
    const amtFen = fen(Number(item.raw))
    if (amtFen < 0 || amtFen > 1000000) {
      const p = all.value.find((x: any) => Number(x.id) === item.productId)
      showToast(`《${p ? p.name : ''}》固定提成须在 0–10000 元之间`, true)
      return
    }
    payload.push({ productId: item.productId, amount: amtFen === 0 ? null : amtFen })
  }
  const ok = await shopBatchSaveWaiterFixed(payload)
  if (ok) {
    resetAllDrafts()
    pickedIds.value = []
    batchYuan.value = ''
  }
}
</script>

<template>
  <view v-if="live.on" class="flex-1 flex flex-col overflow-hidden fade-in" data-qa="shop-waiter-fixed-view">
    <view class="k63-sub-head" style="padding-right:var(--cap-right, 112px);">
      <view class="flex items-center justify-between gap-2 w-full">
        <view class="flex items-center gap-2 min-w-0 flex-1">
          <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs shrink-0 text-center" data-qa="wf-back" @click="closeShopScreen()">‹</view>
          <view class="min-w-0">
            <view class="text-sm font-semibold text-[#F4F6FA] truncate">服务员单品固定提成</view>
            <view class="text-[10px] text-[#8E95A8]">已设 {{ configuredCount }} 款 · 叠加计入服务员总提成</view>
          </view>
        </view>
      </view>
    </view>

    <!-- 未初始化规则提醒 -->
    <view v-if="isRuleUninitialized" class="px-4 pb-2 shrink-0" data-qa="wf-uninit-banner">
      <view class="px-3 py-2 rounded-xl bg-[#C4253D]/15 border border-[#C4253D]/35 flex items-center justify-between gap-2">
        <text class="text-[10.5px] text-[#E06478]">全店提成规则尚未初始化，设单品固定提成前请先初始化</text>
        <view class="as-btn px-2.5 py-1 rounded-full btn-vapor text-[10.5px] font-medium shrink-0" @click="openShopScreen('rules', { mode: 'comm' })">去初始化 ›</view>
      </view>
    </view>

    <!-- 搜索 + 状态筛选 + 全选本类 -->
    <view class="px-4 pb-2 space-y-2 shrink-0">
      <view class="flex items-center gap-2 px-3 py-1.5 rounded-xl bg-[#0B0B10] border border-white/[0.1]">
        <input
          type="text"
          :value="searchKw"
          placeholder="搜索商品名称"
          placeholder-style="color:#6E7488"
          class="flex-1 text-xs text-[#F4F6FA]"
          data-qa="wf-search-input"
          @input="searchKw = val($event)"
        />
        <view v-if="searchKw" class="text-xs text-[#8E95A8] px-1" @click="searchKw = ''">✕</view>
      </view>
      <view class="flex items-center justify-between gap-2">
        <view class="flex items-center gap-1.5">
          <view class="wf-pill" :class="filterMode === 0 ? 'wf-pill-on' : ''" data-qa="wf-filter-all" @click="filterMode = 0">全部 {{ all.length }}</view>
          <view class="wf-pill" :class="filterMode === 1 ? 'wf-pill-on' : ''" data-qa="wf-filter-set" @click="filterMode = 1">已设 {{ configuredCount }}</view>
          <view class="wf-pill" :class="filterMode === 2 ? 'wf-pill-on' : ''" data-qa="wf-filter-unset" @click="filterMode = 2">未设</view>
        </view>
        <view v-if="owner" class="as-btn wf-pickall" data-qa="wf-pick-all" @click="togglePickAllVisible()">{{ allVisiblePicked ? '取消本类' : '全选本类' }}</view>
      </view>
    </view>

    <!-- 左分类 + 右商品列表 -->
    <view class="flex-1 flex overflow-hidden" style="height:0;min-height:0;">
      <scroll-view scroll-y enhanced :show-scrollbar="false" class="no-scrollbar shrink-0" style="width:76px;height:100%;border-right:1px solid rgba(255,255,255,0.07);">
        <view class="space-y-1" style="padding:4px 6px 110px 8px;">
          <view
            class="px-1.5 py-2.5 rounded-lg text-[11px] truncate text-center"
            :class="catId === 0 ? 'btn-silver font-semibold' : 'text-[#9DA4B8]'"
            data-qa="wf-cat-all"
            @click="catId = 0"
          >全部</view>
          <view
            v-for="c in cats"
            :key="c.id"
            class="px-1.5 py-2.5 rounded-lg text-[11px] truncate text-center"
            :class="catId === c.id ? 'btn-silver font-semibold' : 'text-[#9DA4B8]'"
            :data-qa="'wf-cat-' + c.id"
            @click="catId = Number(c.id)"
          >{{ c.name }}</view>
        </view>
      </scroll-view>

      <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="height:100%;min-width:0;">
        <view class="px-3 space-y-2" style="padding-bottom:110px;">
          <view v-if="!list.length" class="py-12 text-center text-xs text-[#6A6E80]">当前筛选下暂无商品</view>
          <view
            v-for="p in list"
            :key="p.id"
            class="wf-card"
            :class="[isPicked(p.id) ? 'wf-card-picked' : '', isRowDirty(Number(p.id)) ? 'wf-card-dirty' : '']"
            :data-qa="'wf-row-' + p.id"
            @click="togglePick(p.id)"
          >
            <view class="flex items-center justify-between gap-2">
              <view class="flex items-center gap-2 min-w-0 flex-1">
                <view v-if="owner" class="wf-chk" :class="isPicked(p.id) ? 'wf-chk-on' : ''">{{ isPicked(p.id) ? '✓' : '' }}</view>
                <view class="min-w-0 flex-1">
                  <view class="flex items-center gap-1.5 min-w-0">
                    <text v-if="p.isCombo" class="wf-tag-combo shrink-0">套餐</text>
                    <text v-if="p.off" class="wf-tag-off shrink-0">已下架</text>
                    <text class="text-xs font-semibold text-[#F4F6FA] truncate">{{ p.name }}</text>
                    <text v-if="isRowDirty(Number(p.id))" class="wf-tag-dirty shrink-0">{{ isClearingLegacy(Number(p.id)) ? '将清旧比例' : '已改' }}</text>
                  </view>
                  <view class="text-[10px] text-[#7D8498] mt-0.5 flex items-center gap-1.5 flex-wrap">
                    <text class="font-mono-num">{{ fmt(p.skuCount > 1 ? p.minPrice : p.price) }}</text>
                    <text v-if="legacyRateBpOf(Number(p.id)) != null && !isRowDirty(Number(p.id))" class="text-[#8E95A8]">· 旧比例 {{ bpPct(legacyRateBpOf(Number(p.id)) || 0) }}%</text>
                    <text v-if="p.countOrderPerf === false" class="text-[#E06478]">· 不计点单业绩（不产生提成）</text>
                  </view>
                </view>
              </view>

              <view class="wf-inp-wrap shrink-0" @click.stop>
                <template v-if="owner">
                  <text class="text-[10.5px] text-[#8E95A8]">¥</text>
                  <input
                    type="digit"
                    :value="displayText(Number(p.id))"
                    placeholder="未设"
                    placeholder-style="color:#5B6073"
                    class="wf-inp font-mono-num"
                    :data-qa="'wf-input-' + p.id"
                    @input="setDraft(Number(p.id), val($event))"
                  />
                  <text class="text-[10px] text-[#7D8498]">/份</text>
                </template>
                <text v-else class="font-mono-num text-xs" :class="displayText(Number(p.id)) ? 'text-[#F4F6FA]' : 'text-[#6A6E80]'">
                  {{ displayText(Number(p.id)) ? '¥' + displayText(Number(p.id)) + '/份' : '未设' }}
                </text>
              </view>
            </view>
          </view>
        </view>
      </scroll-view>
    </view>

    <!-- 底部批量操作与一键保存栏 -->
    <view v-if="owner" class="wf-foot k64-safe-b space-y-2" data-qa="wf-foot">
      <view v-if="pickedIds.length" class="wf-batch-bar" data-qa="wf-batch-bar">
        <text class="text-[11px] text-[#CFD6E6] shrink-0">已选 <text class="font-mono-num font-semibold text-[#F4F6FA]">{{ pickedIds.length }}</text></text>
        <input
          type="digit"
          :value="batchYuan"
          placeholder="统一金额(元)"
          placeholder-style="color:#6A6E80"
          class="wf-batch-inp font-mono-num flex-1"
          data-qa="wf-batch-yuan"
          @input="batchYuan = val($event)"
        />
        <view class="as-btn wf-batch-ok shrink-0" data-qa="wf-batch-apply" @click="applyBatchYuan()">填入</view>
        <view class="as-btn wf-batch-clr shrink-0" data-qa="wf-batch-clear" @click="clearBatchPicked()">清空</view>
      </view>

      <view class="flex items-center gap-2">
        <view
          v-if="dirtyEntries.length"
          class="as-btn px-3.5 py-2.5 rounded-full btn-dark text-xs text-[#CFD6E6] shrink-0"
          data-qa="wf-reset"
          @click="resetAllDrafts()"
        >重置</view>
        <view
          class="as-btn flex-1 py-2.5 rounded-full text-xs font-semibold text-center"
          :class="dirtyEntries.length ? 'btn-vapor' : 'btn-dark text-[#6A6E80]'"
          data-qa="wf-save-btn"
          @click="submitBatchSave()"
        >{{ dirtyEntries.length ? `一键批量保存（已改 ${dirtyEntries.length} 款）` : '勾选批量填入或逐行填写后保存' }}</view>
      </view>
    </view>
    <view v-else class="wf-foot k64-safe-b text-center text-[11px] text-[#7D8498]">
      服务员单品固定提成仅店主可修改
    </view>
  </view>
</template>

<style scoped>
.wf-pill {
  padding: 5px 10px;
  border-radius: 999px;
  font-size: 11px;
  color: #8E95A8;
  background: rgba(255, 255, 255, 0.05);
  border: 1px solid rgba(255, 255, 255, 0.08);
}
.wf-pill-on {
  color: #0B0B10;
  background: #CFD6E6;
  border-color: #CFD6E6;
  font-weight: 600;
}
.wf-pickall {
  padding: 5px 10px;
  border-radius: 999px;
  font-size: 11px;
  color: #CFD6E6;
  background: rgba(255, 255, 255, 0.07);
  border: 1px solid rgba(255, 255, 255, 0.14);
}
.wf-card {
  padding: 10px 11px;
  border-radius: 14px;
  background: rgba(18, 18, 25, 0.9);
  border: 1px solid rgba(255, 255, 255, 0.07);
}
.wf-card-picked {
  border-color: rgba(207, 214, 230, 0.42);
  background: rgba(207, 214, 230, 0.06);
}
.wf-card-dirty {
  border-color: rgba(196, 37, 61, 0.52);
}
.wf-chk {
  width: 18px;
  height: 18px;
  border-radius: 6px;
  border: 1px solid rgba(255, 255, 255, 0.24);
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 11px;
  color: #0B0B10;
  flex-shrink: 0;
}
.wf-chk-on {
  background: #CFD6E6;
  border-color: #CFD6E6;
  font-weight: 700;
}
.wf-tag-combo {
  padding: 1px 5px;
  border-radius: 5px;
  background: rgba(196, 37, 61, 0.24);
  border: 0.5px solid rgba(224, 100, 120, 0.45);
  color: #FFF5F7;
  font-size: 9.5px;
  font-weight: 600;
}
.wf-tag-off {
  padding: 1px 5px;
  border-radius: 5px;
  background: rgba(255, 255, 255, 0.08);
  border: 0.5px solid rgba(255, 255, 255, 0.16);
  color: #9DA4B8;
  font-size: 9.5px;
  font-weight: 600;
}
.wf-tag-dirty {
  padding: 1px 5px;
  border-radius: 5px;
  background: rgba(196, 37, 61, 0.22);
  color: #E5687D;
  font-size: 9px;
  font-weight: 600;
}
.wf-inp-wrap {
  display: flex;
  align-items: center;
  gap: 3px;
  padding: 0 8px;
  height: 32px;
  border-radius: 10px;
  background: #08080C;
  border: 1px solid rgba(255, 255, 255, 0.12);
}
.wf-inp {
  width: 54px;
  height: 30px;
  font-size: 12.5px;
  color: #F4F6FA;
  text-align: right;
}
.wf-foot {
  padding: 10px 16px 14px;
  background: rgba(12, 12, 18, 0.96);
  border-top: 1px solid rgba(255, 255, 255, 0.08);
}
.wf-batch-bar {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 6px 8px;
  border-radius: 12px;
  background: rgba(255, 255, 255, 0.04);
  border: 1px solid rgba(255, 255, 255, 0.08);
}
.wf-batch-inp {
  height: 30px;
  padding: 0 9px;
  border-radius: 8px;
  background: #08080C;
  border: 1px solid rgba(255, 255, 255, 0.12);
  color: #F4F6FA;
  font-size: 12px;
  min-width: 0;
}
.wf-batch-ok {
  padding: 5px 11px;
  border-radius: 999px;
  background: #CFD6E6;
  color: #0B0B10;
  font-size: 11px;
  font-weight: 600;
}
.wf-batch-clr {
  padding: 5px 10px;
  border-radius: 999px;
  background: rgba(196, 37, 61, 0.22);
  border: 1px solid rgba(224, 100, 120, 0.45);
  color: #F4F6FA;
  font-size: 11px;
}
</style>
