<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 0.7.0 #10 & #17 店员点单页（方向 ① 老板终定）：
// - 左侧竖分类 + 右侧双列暗奢大图卡（真实酒水图或黑曜石色调徽章图）
// - 去掉「沽清」按钮；有加购数量时「+」展开为「− N +」内联步进器
// - 左下角为已加购物车按钮（点击展开购物车抽屉可改数/清空）
// - 右下角并排「落单出吧台票」+ 绯红「结账付款」（#17）
import { live } from '../live'
import { computed, ref } from 'vue'
import { state as coreState, fmt } from '../core'
import { img } from '@/utils/format'
import { quickAddDraft, decMenuDraft, changeDraftItemQty, setMenuDraftQty, setDraftItemQty, clearOrderDraft, openOrderSpecModal, submitOrderDraft, submitAndCheckout } from '../logic/ordering'
import { openTableDetail } from '../logic/tables'

const state = coreState as any
const cartOpen = ref<boolean>(false)
// 0.8.0 #10 点单点击数字手动输入数量弹窗（避免在滚动列表里嵌大量原生 input 导致微信真机穿模）
const qtyModal = ref<{ mode: 'menu' | 'draft'; id: string; name: string } | null>(null)
const qtyInput = ref<string>('')
const QTY_PRESETS = [1, 6, 12, 24]

function openQtyEdit(mode: 'menu' | 'draft', id: string, name: string, curQty: number) {
  qtyModal.value = { mode, id, name }
  qtyInput.value = String(curQty > 0 ? curQty : 1)
}

function onQtyInput(e: any) {
  qtyInput.value = String((e && e.detail && e.detail.value) || '').replace(/\D/g, '').slice(0, 2)
}

function confirmQtyEdit() {
  const qm = qtyModal.value
  if (!qm) return
  const n = Math.max(0, Math.min(99, parseInt(qtyInput.value || '0', 10) || 0))
  if (qm.mode === 'menu') setMenuDraftQty(qm.id, n)
  else {
    setDraftItemQty(qm.id, n)
    if (!state.orderDraft.length) cartOpen.value = false
  }
  qtyModal.value = null
}

const t = computed<any>(() => state.tables.find((x: any) => x.id === state.activeTableId))
const cats = computed(() => (live.on ? state.menuCats : ['特调', '整瓶', '小食', '团购']))
const items = computed<any[]>(() => state.menu.filter((m: any) => m.cat === state.orderMenuCat))
const draftTotal = computed<number>(() => state.orderDraft.reduce((s: number, d: any) => s + d.price * d.qty, 0))
const draftCount = computed<number>(() => state.orderDraft.reduce((s: number, d: any) => s + d.qty, 0))

const qtyByMenu = computed<Record<string, number>>(() => {
  const map: Record<string, number> = {}
  ;(state.orderDraft || []).forEach((d: any) => {
    map[d.menuId] = (map[d.menuId] || 0) + (Number(d.qty) || 1)
  })
  return map
})

function qtyOf(menuId: string): number {
  return qtyByMenu.value[menuId] || 0
}

function picOf(m: any): string {
  const raw = m && (m.picUrl || m.image || '')
  return raw ? img(raw) : ''
}

function artCls(m: any, idx: number): string {
  const k = m && m.tone ? (Number(m.tone) % 5) : (idx % 5)
  if (k === 1) return 'k63-ord-art-1'
  if (k === 2) return 'k63-ord-art-2'
  if (k === 3) return 'k63-ord-art-3'
  if (k === 4) return 'k63-ord-art-4'
  return 'k63-ord-art-0'
}

function emblemChar(name: string): string {
  const s = String(name || '').trim()
  return s ? s.slice(0, 1) : '酒'
}

function emblemEn(m: any): string {
  if (m && m.en) return String(m.en).slice(0, 8).toUpperCase()
  if (m && m.isGroupPkg) return 'SET'
  if (m && m.isBottle) return 'BOTTLE'
  return 'BAR'
}

function toggleCartDrawer() {
  if (!draftCount.value && !cartOpen.value) return
  cartOpen.value = !cartOpen.value
}
</script>

<template>
  <view v-if="t" class="flex-1 flex flex-col overflow-hidden fade-in relative bg-[#09090D]">
    <!-- 顶栏：避让微信胶囊，左上返回桌台详情 -->
    <view class="k63-ord-head" style="padding-top:calc(var(--cap-top, 6px) + 2px);padding-right:var(--cap-right, 112px)">
      <view class="k63-ord-back" data-qa="ord-back" @click="state.subScreen = null; openTableDetail(t.id)">‹</view>
      <view class="min-w-0">
        <view class="k63-ord-title truncate">{{ t.id }} 点单</view>
        <view class="k63-ord-sub truncate">{{ (t.subBills[state.activeSubBillIdx] && t.subBills[state.activeSubBillIdx].label) || '主单' }} · 点图选规格与数量</view>
      </view>
    </view>

    <!-- 主体：左竖分类 + 右双列暗奢大图卡 -->
    <view class="flex-1 flex overflow-hidden k63-ord-body">
      <view class="k63-ord-cats no-scrollbar">
        <view
          v-for="c in cats"
          :key="c"
          class="k63-ord-cat"
          :class="state.orderMenuCat === c ? 'k63-ord-cat-on' : ''"
          :data-qa="'ord-cat-' + c"
          @click="state.orderMenuCat = c"
        >
          <view v-if="state.orderMenuCat === c" class="k63-ord-cat-bar"></view>
          <text>{{ c }}</text>
        </view>
      </view>

      <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar">
        <view class="k63-ord-grid">
          <view
            v-for="(m, idx) in items"
            :key="m.id"
            class="k63-ord-card"
            :class="m.soldOut ? 'k63-ord-card-dim' : ''"
            :data-qa="'ord-card-' + m.id"
          >
            <!-- 图片区：点击弹规格与数量选择 -->
            <view class="k63-ord-img-box" :class="artCls(m, idx)" @click="m.soldOut ? null : openOrderSpecModal(m.id)">
              <image v-if="picOf(m)" :src="picOf(m)" mode="aspectFill" class="k63-ord-img" />
              <template v-else>
                <view class="k63-ord-art-emblem">
                  <text class="k63-ord-art-ch">{{ emblemChar(m.name) }}</text>
                </view>
                <text class="k63-ord-art-en font-mono-num">{{ emblemEn(m) }}</text>
              </template>
              <text v-if="m.isGroupPkg" class="k63-ord-grp-tag">团购</text>
              <text v-if="m.soldOut" class="k63-ord-spec-tag">已售罄</text>
              <text v-else-if="m.specs && m.specs.length > 1" class="k63-ord-spec-tag">选规格</text>
            </view>

            <!-- 信息区 + 价格与内联步进器（− N +） -->
            <view class="k63-ord-info">
              <view class="min-w-0" @click="m.soldOut ? null : openOrderSpecModal(m.id)">
                <view class="k63-ord-name truncate">{{ m.name }}</view>
                <view v-if="m.desc || m.comm" class="k63-ord-desc truncate">{{ m.comm ? '提成 ' + m.comm : m.desc }}</view>
              </view>
              <view class="k63-ord-foot">
                <text class="k63-ord-price font-mono-num">{{ fmt(m.price) }}</text>
                <view v-if="!m.soldOut" class="shrink-0">
                  <view v-if="qtyOf(m.id) > 0" class="k63-ord-step">
                    <view class="k63-ord-sbtn font-mono-num" :data-qa="'ord-minus-' + m.id" @click.stop="decMenuDraft(m.id)">−</view>
                    <text class="k63-ord-sqty font-mono-num" :data-qa="'ord-qty-' + m.id" @click.stop="openQtyEdit('menu', m.id, m.name, qtyOf(m.id))">{{ qtyOf(m.id) }}</text>
                    <view class="k63-ord-sbtn k63-ord-sbtn-p font-mono-num" :data-qa="'ord-plus-' + m.id" @click.stop="quickAddDraft(m.id)">+</view>
                  </view>
                  <view v-else class="k63-ord-plus font-mono-num" :data-qa="'ord-add-' + m.id" @click.stop="quickAddDraft(m.id)">+</view>
                </view>
              </view>
            </view>
          </view>
        </view>
      </scroll-view>
    </view>

    <!-- 左下角购物车展开抽屉 -->
    <view v-if="cartOpen && draftCount > 0" class="k63-staff-mask">
      <view class="absolute inset-0 bg-black/80" @click="cartOpen = false"></view>
      <view class="k63-cart-sheet k64-safe-b">
        <view class="flex items-center justify-between">
          <text class="text-sm font-semibold text-[#F3F4F8]">本轮已加购物车（{{ draftCount }} 份）</text>
          <text class="text-xs text-[#E06478]" data-qa="ord-cart-clear" @click="clearOrderDraft(); cartOpen = false">清空</text>
        </view>
        <view class="k63-cart-list no-scrollbar">
          <view v-for="d in state.orderDraft" :key="d.uid" class="k63-cart-row">
            <view class="min-w-0 flex-1">
              <view class="text-xs font-medium text-[#F3F4F8] truncate">{{ d.name }}</view>
              <view class="text-[10px] text-[#8E93A4] truncate mt-0.5">{{ d.spec || '标准' }} · {{ fmt(d.price) }}</view>
            </view>
            <view class="k63-ord-step">
              <view class="k63-ord-sbtn font-mono-num" @click="changeDraftItemQty(d.uid, -1); if (!state.orderDraft.length) cartOpen = false">−</view>
              <text class="k63-ord-sqty font-mono-num" @click.stop="openQtyEdit('draft', d.uid, d.name, d.qty)">{{ d.qty }}</text>
              <view class="k63-ord-sbtn k63-ord-sbtn-p font-mono-num" @click="changeDraftItemQty(d.uid, 1)">+</view>
            </view>
          </view>
        </view>
      </view>
    </view>

    <!-- 0.8.0 #10 手动输入数量弹窗 -->
    <view v-if="qtyModal" class="k63-cfm-mask">
      <view class="absolute inset-0 bg-black/80" @click="qtyModal = null"></view>
      <view class="k63-cfm-card" data-qa="ord-qty-modal">
        <view class="text-sm font-semibold text-[#F3F4F8] truncate">修改数量 · {{ qtyModal.name }}</view>
        <view class="text-[11px] text-[#8E93A4]">输入 1–99 份，输入 0 将从购物车移除</view>
        <view class="k63-pay-cash-box">
          <input
            type="number"
            :maxlength="2"
            :value="qtyInput"
            :focus="!!qtyModal"
            placeholder="输入数量"
            placeholder-style="color:#5E667A"
            class="k63-pay-cash-in font-mono-num text-center"
            data-qa="ord-qty-input"
            @input="onQtyInput"
          />
        </view>
        <view class="grid grid-cols-4 gap-1.5">
          <view v-for="p in QTY_PRESETS" :key="p" class="as-btn py-1.5 rounded-full text-xs text-center font-mono-num" :class="Number(qtyInput) === p ? 'btn-silver' : 'btn-dark'" @click="qtyInput = String(p)">{{ p }}</view>
        </view>
        <view class="k63-pay-grid2">
          <view class="as-btn k63-pay-sub" @click="qtyModal = null">取消</view>
          <view class="as-btn k63-pay-wx" data-qa="ord-qty-confirm" @click="confirmQtyEdit()">确定</view>
        </view>
      </view>
    </view>

    <!-- 底部固定控制坞：左下角购物车 + 落单出吧台票 + 结账付款（#17） -->
    <view class="k63-ord-dock k64-safe-b">
      <view class="k63-ord-cart-btn" data-qa="ord-cart-btn" @click="toggleCartDrawer()">
        <text class="k63-ord-cart-ico">🛒</text>
        <view v-if="draftCount > 0" class="k63-ord-badge font-mono-num">{{ draftCount }}</view>
        <text class="k63-ord-cart-amt font-mono-num">{{ fmt(draftTotal) }}</text>
      </view>
      <view class="k63-ord-cta-row">
        <view
          class="as-btn k63-ord-btn-place"
          :class="draftCount > 0 ? '' : 'k63-ord-btn-dim'"
          data-qa="ord-submit-btn"
          @click="cartOpen = false; submitOrderDraft()"
        >落单出吧台票</view>
        <view
          class="as-btn k63-ord-btn-pay"
          data-qa="ord-pay-btn"
          @click="cartOpen = false; submitAndCheckout()"
        >结账付款</view>
      </view>
    </view>
  </view>
</template>
