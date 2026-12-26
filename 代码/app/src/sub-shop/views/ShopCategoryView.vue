<script setup lang="ts">
// 1.1.2 #8：商品分类独立管理模块（所有分类上方「+ 添加分类」、3 开关总闸门、上下排序、改名与空分类删除）
defineOptions({ options: { virtualHost: true } })
import { computed, ref } from 'vue'
import { state as coreState, showToast } from '../../v62/core'
import { closeShopScreen } from '../../v62/shopBridge'
import { live, shopSaveCategory, shopDeleteCategory, shopReorderCategories } from '../shopLive'

const state = coreState as any
const shop = computed<any>(() => state.shop || {})
const cats = computed<any[]>(() => shop.value.cats || [])

const editOpen = ref(false)
const editId = ref<number | null>(null)
const editSort = ref<number | undefined>(undefined)
const editName = ref('')
const editAllowSale = ref(true)
const editAllowQr = ref(true)
const editStockVis = ref(true)

const val = (e: any) => String((e && e.detail && e.detail.value) || '')

function openAdd() {
  editId.value = null
  editSort.value = undefined
  editName.value = ''
  editAllowSale.value = true
  editAllowQr.value = true
  editStockVis.value = true
  editOpen.value = true
}

function openEdit(c: any) {
  editId.value = Number(c.id)
  editSort.value = c.sort != null ? Number(c.sort) : 0
  editName.value = String(c.name || '')
  editAllowSale.value = c.allowSale !== false
  editAllowQr.value = c.allowQrOrder !== false
  editStockVis.value = c.manageStockVisible !== false
  editOpen.value = true
}

async function submitEdit() {
  const nm = editName.value.trim()
  if (!nm) {
    showToast('请输入分类名称', true)
    return
  }
  const ok = await shopSaveCategory({
    id: editId.value || undefined,
    name: nm,
    sort: editSort.value,
    allowSale: editAllowSale.value,
    allowQrOrder: editAllowQr.value,
    manageStockVisible: editStockVis.value,
  })
  if (ok) {
    editOpen.value = false
  }
}

async function toggleSwitch(c: any, field: 'allowSale' | 'allowQrOrder' | 'manageStockVisible') {
  const nextVal = field === 'allowSale'
    ? c.allowSale === false
    : field === 'allowQrOrder'
      ? c.allowQrOrder === false
      : c.manageStockVisible === false
  await shopSaveCategory({
    id: Number(c.id),
    name: String(c.name || ''),
    sort: c.sort != null ? Number(c.sort) : 0,
    allowSale: field === 'allowSale' ? nextVal : c.allowSale !== false,
    allowQrOrder: field === 'allowQrOrder' ? nextVal : c.allowQrOrder !== false,
    manageStockVisible: field === 'manageStockVisible' ? nextVal : c.manageStockVisible !== false,
  })
}

async function moveCat(idx: number, delta: number) {
  const list = cats.value.slice()
  const target = idx + delta
  if (target < 0 || target >= list.length) return
  const tmp = list[idx]
  list[idx] = list[target]
  list[target] = tmp
  await shopReorderCategories(list.map((x: any) => Number(x.id)))
}

function confirmDelete(c: any) {
  const cnt = Number(c.productCount || 0)
  if (cnt > 0) {
    showToast(`「${c.name}」下还有 ${cnt} 款商品，请先移走再删`, true)
    return
  }
  uni.showModal({
    title: '删除分类',
    content: `确认删除空分类「${c.name}」吗？`,
    cancelText: '取消',
    confirmText: '删除',
    success: async (r) => {
      if (!r.confirm) return
      await shopDeleteCategory(Number(c.id), String(c.name || ''))
    },
  })
}
</script>

<template>
  <view v-if="live.on" class="flex-1 flex flex-col overflow-hidden fade-in" data-qa="shop-category-view">
    <view class="k63-sub-head" style="padding-right:var(--cap-right, 112px);">
      <view class="flex items-center justify-between gap-2 w-full">
        <view class="flex items-center gap-2 min-w-0 flex-1">
          <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs shrink-0 text-center" data-qa="shop-cat-back" @click="closeShopScreen()">‹</view>
          <view class="min-w-0">
            <view class="text-sm font-semibold text-[#F4F6FA] truncate">商品分类</view>
            <view class="text-[10px] text-[#8E95A8]">共 {{ cats.length }} 个分类 · 三端总开关与排序</view>
          </view>
        </view>
      </view>
    </view>

    <!-- 1.1.2 #8（PM 明确要求）：在所有分类上方常驻「+ 添加分类」按钮 -->
    <view class="px-4 pb-2.5 shrink-0">
      <view
        class="as-btn w-full py-2.5 rounded-2xl btn-vapor text-xs font-semibold text-center"
        data-qa="shop-cat-add-top"
        @click="openAdd()"
      >+ 添加分类</view>
    </view>

    <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="height:0;min-height:0;">
      <view class="px-4 pb-8 space-y-2.5">
        <view v-if="!cats.length" class="py-12 text-center text-xs text-[#6A6E80]">
          暂无分类，点上方「+ 添加分类」开始建分类
        </view>
        <view
          v-for="(c, idx) in cats"
          :key="c.id"
          class="sc-card"
          :data-qa="'shop-cat-card-' + c.id"
        >
          <view class="flex items-center justify-between gap-2">
            <view class="min-w-0 flex-1">
              <view class="flex items-center gap-2">
                <text class="text-xs font-semibold text-[#F4F6FA] truncate">{{ c.name }}</text>
                <text class="text-[10px] font-mono-num text-[#8E95A8] shrink-0">{{ c.productCount || 0 }} 款</text>
              </view>
            </view>
            <view class="flex items-center gap-1.5 shrink-0">
              <view
                class="as-btn sc-act-btn"
                :class="idx === 0 ? 'opacity-45' : ''"
                :data-qa="'shop-cat-up-' + c.id"
                @click="moveCat(idx, -1)"
              >↑</view>
              <view
                class="as-btn sc-act-btn"
                :class="idx === cats.length - 1 ? 'opacity-45' : ''"
                :data-qa="'shop-cat-down-' + c.id"
                @click="moveCat(idx, 1)"
              >↓</view>
              <view class="as-btn sc-act-btn" :data-qa="'shop-cat-edit-' + c.id" @click="openEdit(c)">改名</view>
              <view class="as-btn sc-act-del" :data-qa="'shop-cat-del-' + c.id" @click="confirmDelete(c)">删</view>
            </view>
          </view>

          <!-- 三端总开关（分类级 AND 闸门，不覆盖单品自身开关） -->
          <view class="grid grid-cols-3 gap-1.5 mt-2.5 pt-2.5" style="border-top:0.5px solid rgba(255,255,255,0.06);">
            <view
              class="as-btn sc-sw-pill"
              :class="c.allowSale !== false ? 'sc-sw-on' : 'sc-sw-off'"
              :data-qa="'shop-cat-sw-sale-' + c.id"
              @click="toggleSwitch(c, 'allowSale')"
            >
              <text class="text-[10.5px]">收银销售</text>
              <text class="text-[9.5px]">{{ c.allowSale !== false ? '开' : '关' }}</text>
            </view>
            <view
              class="as-btn sc-sw-pill"
              :class="c.allowQrOrder !== false ? 'sc-sw-on' : 'sc-sw-off'"
              :data-qa="'shop-cat-sw-qr-' + c.id"
              @click="toggleSwitch(c, 'allowQrOrder')"
            >
              <text class="text-[10.5px]">扫码点单</text>
              <text class="text-[9.5px]">{{ c.allowQrOrder !== false ? '开' : '关' }}</text>
            </view>
            <view
              class="as-btn sc-sw-pill"
              :class="c.manageStockVisible !== false ? 'sc-sw-on' : 'sc-sw-off'"
              :data-qa="'shop-cat-sw-stock-' + c.id"
              @click="toggleSwitch(c, 'manageStockVisible')"
            >
              <text class="text-[10.5px]">库存可见</text>
              <text class="text-[9.5px]">{{ c.manageStockVisible !== false ? '开' : '关' }}</text>
            </view>
          </view>
        </view>
      </view>
    </scroll-view>

    <!-- 新建 / 编辑分类弹层 -->
    <view v-if="editOpen" class="sc-mask" @click="editOpen = false">
      <view class="sc-modal" data-qa="shop-cat-modal" @click.stop>
        <view class="flex items-center justify-between">
          <text class="text-sm font-semibold text-[#F4F6FA]">{{ editId ? '编辑商品分类' : '添加商品分类' }}</text>
          <view class="text-xs text-[#8E95A8] px-2 py-1" @click="editOpen = false">✕</view>
        </view>
        <view class="space-y-1.5" style="margin-top:12px;">
          <view class="text-[11px] text-[#8E95A8]">分类名称</view>
          <input
            type="text"
            :value="editName"
            :maxlength="24"
            placeholder="如：香槟 / 精酿 / 小食"
            placeholder-style="color:#6A6E80"
            class="sc-inp"
            data-qa="shop-cat-name-input"
            @input="editName = val($event)"
          />
        </view>
        <view class="space-y-2" style="margin-top:12px;">
          <view class="sc-row">
            <view>
              <view class="text-xs text-[#F4F6FA]">在收银台显示并允许销售</view>
              <view class="text-[10px] text-[#6A6E80]">关闭后收银台点单隐藏该分类</view>
            </view>
            <view class="as-btn sc-tog" :class="editAllowSale ? 'sc-tog-on' : ''" @click="editAllowSale = !editAllowSale">{{ editAllowSale ? '开启' : '关闭' }}</view>
          </view>
          <view class="sc-row">
            <view>
              <view class="text-xs text-[#F4F6FA]">在扫码点单显示</view>
              <view class="text-[10px] text-[#6A6E80]">关闭后客人扫码菜单不可见</view>
            </view>
            <view class="as-btn sc-tog" :class="editAllowQr ? 'sc-tog-on' : ''" @click="editAllowQr = !editAllowQr">{{ editAllowQr ? '开启' : '关闭' }}</view>
          </view>
          <view class="sc-row">
            <view>
              <view class="text-xs text-[#F4F6FA]">在库存管理中显示</view>
              <view class="text-[10px] text-[#6A6E80]">关闭后库存总览与出入库自动隐藏</view>
            </view>
            <view class="as-btn sc-tog" :class="editStockVis ? 'sc-tog-on' : ''" @click="editStockVis = !editStockVis">{{ editStockVis ? '开启' : '关闭' }}</view>
          </view>
        </view>
        <view style="margin-top:16px;">
          <view class="as-btn w-full py-2.5 rounded-full btn-vapor text-xs font-semibold text-center" data-qa="shop-cat-save-btn" @click="submitEdit()">
            {{ editId ? '保存修改' : '确认添加' }}
          </view>
        </view>
      </view>
    </view>
  </view>
</template>

<style scoped>
.sc-card {
  padding: 12px;
  border-radius: 16px;
  background: rgba(18, 18, 25, 0.92);
  border: 1px solid rgba(255, 255, 255, 0.08);
}
.sc-act-btn {
  padding: 4px 8px;
  border-radius: 999px;
  font-size: 10.5px;
  color: #CFD6E6;
  background: rgba(255, 255, 255, 0.06);
  border: 1px solid rgba(255, 255, 255, 0.1);
}
.sc-act-del {
  padding: 4px 8px;
  border-radius: 999px;
  font-size: 10.5px;
  color: #E06478;
  background: rgba(196, 37, 61, 0.12);
  border: 1px solid rgba(196, 37, 61, 0.28);
}
.sc-sw-pill {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 6px 9px;
  border-radius: 10px;
}
.sc-sw-on {
  background: rgba(207, 214, 230, 0.12);
  border: 1px solid rgba(207, 214, 230, 0.28);
  color: #F4F6FA;
}
.sc-sw-off {
  background: rgba(255, 255, 255, 0.03);
  border: 1px solid rgba(255, 255, 255, 0.07);
  color: #6A6E80;
}
.sc-mask {
  position: fixed;
  inset: 0;
  z-index: 80;
  background: rgba(0, 0, 0, 0.78);
  display: flex;
  align-items: flex-end;
  justify-content: center;
}
.sc-modal {
  width: 100%;
  max-width: 480px;
  padding: 18px 18px max(28px, env(safe-area-inset-bottom));
  border-top-left-radius: 24px;
  border-top-right-radius: 24px;
  background: #101016;
  border-top: 1px solid rgba(255, 255, 255, 0.12);
}
.sc-inp {
  width: 100%;
  height: 38px;
  padding: 0 12px;
  border-radius: 12px;
  background: #0B0B10;
  border: 1px solid rgba(255, 255, 255, 0.12);
  color: #F4F6FA;
  font-size: 13px;
  box-sizing: border-box;
}
.sc-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 8px 10px;
  border-radius: 12px;
  background: rgba(255, 255, 255, 0.03);
  border: 1px solid rgba(255, 255, 255, 0.06);
}
.sc-tog {
  padding: 4px 12px;
  border-radius: 999px;
  font-size: 11px;
  color: #8E95A8;
  background: rgba(255, 255, 255, 0.06);
  border: 1px solid rgba(255, 255, 255, 0.1);
}
.sc-tog-on {
  color: #0B0B10;
  background: #CFD6E6;
  border-color: #CFD6E6;
  font-weight: 600;
}
</style>
