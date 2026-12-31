<script setup lang="ts">
// 1.1.2 #8 & 1.1.3 #4：商品分类独立管理模块
// - 新增分类默认序号递增（从小到大按添加先后展示）
// - 点击分类卡片直接进入编辑界面，开关更紧凑，支持直接拖动卡片排序
defineOptions({ options: { virtualHost: true } })
import { computed, onUnmounted, reactive, ref, watch } from 'vue'
import { state as coreState, showToast } from '../../v62/core'
import { closeShopScreen } from '../../v62/shopBridge'
import { img } from '@/utils/format'
import { choosePhoto } from '@/utils/upload'
import { live, shopSaveCategory, shopDeleteCategory, shopReorderCategories, shopUploadDrinkPhoto } from '../shopLive'

const state = coreState as any
const shop = computed<any>(() => state.shop || {})
const cats = computed<any[]>(() => shop.value.cats || [])

const displayCats = ref<any[]>([])
const draggingIdx = ref<number>(-1)
let dragAnchorY = 0
let dragMoved = false
const dragOffsetY = ref<number>(0)
const ROW_STEP_PX = 78

watch(
  cats,
  (list) => {
    if (draggingIdx.value < 0) {
      displayCats.value = (list || []).slice()
    }
  },
  { immediate: true, deep: true },
)

const editOpen = ref(false)
const editId = ref<number | null>(null)
const editSortStr = ref<string>('')
const editName = ref('')
const editAllowSale = ref(true)
const editAllowQr = ref(true)
const editStockVis = ref(true)
// 1.5.0 #14/#15：分类图标与商品 4 种展示布局模式（1=小图 2=商品大图 3=两列图 4=无图）
const editIconUrl = ref('')
const editIconPhotoId = ref<number | null>(null)
const editIconPreview = ref('')
const editClearIcon = ref(false)
const uploadingIcon = ref(false)
const editDisplayMode = ref<number>(1)
let iconUploadSeq = 0
const brokenIcons = reactive<Record<string, boolean>>({})

function markIconBroken(url: string) {
  if (url) brokenIcons[url] = true
}

onUnmounted(() => {
  iconUploadSeq++
  uploadingIcon.value = false
})

const DISPLAY_MODES: { value: number; title: string; sub: string; short: string }[] = [
  { value: 1, title: '小图', sub: '左小图右信息单列', short: '小图' },
  { value: 2, title: '商品大图', sub: '通栏大图沉浸展示', short: '大图' },
  { value: 3, title: '两列图', sub: '双列图文高效选品', short: '两列' },
  { value: 4, title: '无图', sub: '极简纯文字高密列表', short: '无图' },
]

function modeShortLabel(m: any): string {
  const n = Number(m || 1)
  const hit = DISPLAY_MODES.find((x) => x.value === n)
  return hit ? hit.short : '小图'
}

const iconPreviewSrc = computed<string>(() => {
  if (editIconPreview.value) return editIconPreview.value
  if (editIconUrl.value) return img(editIconUrl.value)
  return ''
})

const val = (e: any) => String((e && e.detail && e.detail.value) || '')

function nextDefaultSort(): number {
  let maxSort = 0
  cats.value.forEach((c: any) => {
    const s = Number(c && c.sort != null ? c.sort : 0)
    if (Number.isFinite(s) && s > maxSort) maxSort = s
  })
  return maxSort + 10
}

function openAdd() {
  iconUploadSeq++
  uploadingIcon.value = false
  editId.value = null
  editSortStr.value = String(nextDefaultSort())
  editName.value = ''
  editAllowSale.value = true
  editAllowQr.value = true
  editStockVis.value = true
  editIconUrl.value = ''
  editIconPhotoId.value = null
  editIconPreview.value = ''
  editClearIcon.value = false
  editDisplayMode.value = 1
  editOpen.value = true
}

function openEdit(c: any) {
  if (dragMoved) return
  iconUploadSeq++
  uploadingIcon.value = false
  editId.value = Number(c.id)
  editSortStr.value = c.sort != null ? String(Number(c.sort)) : '0'
  editName.value = String(c.name || '')
  editAllowSale.value = c.allowSale !== false
  editAllowQr.value = c.allowQrOrder !== false
  editStockVis.value = c.manageStockVisible !== false
  editIconUrl.value = String(c.iconUrl || '')
  editIconPhotoId.value = null
  editIconPreview.value = ''
  editClearIcon.value = false
  const dm = Number(c.displayMode || 1)
  editDisplayMode.value = dm >= 1 && dm <= 4 ? dm : 1
  editOpen.value = true
}

function closeEditModal() {
  if (uploadingIcon.value) {
    showToast('图标正在上传，请稍候', true)
    return
  }
  iconUploadSeq++
  editOpen.value = false
}

async function onPickCategoryIcon() {
  if (uploadingIcon.value) return
  const seq = ++iconUploadSeq
  let path: string | null = null
  try {
    path = await choosePhoto()
  } catch (e: any) {
    if (seq === iconUploadSeq && e && e.msg) showToast(e.msg, true)
    return
  }
  if (!path || seq !== iconUploadSeq || !editOpen.value) return
  uploadingIcon.value = true
  try {
    const saved = await shopUploadDrinkPhoto(path)
    if (seq !== iconUploadSeq || !editOpen.value) return
    editIconPhotoId.value = saved.id
    editIconPreview.value = path
    editClearIcon.value = false
    showToast('图标已上传，保存后生效')
  } catch (e: any) {
    if (seq !== iconUploadSeq || !editOpen.value) return
    showToast((e && e.msg) || '图标上传失败，请重试', true)
  } finally {
    if (seq === iconUploadSeq) uploadingIcon.value = false
  }
}

function onClearCategoryIcon() {
  if (uploadingIcon.value) return
  editIconUrl.value = ''
  editIconPhotoId.value = null
  editIconPreview.value = ''
  editClearIcon.value = true
}

async function submitEdit() {
  if (uploadingIcon.value) {
    showToast('图标正在上传，请稍候', true)
    return
  }
  const nm = editName.value.trim()
  if (!nm) {
    showToast('请输入分类名称', true)
    return
  }
  const rawSort = editSortStr.value.trim()
  let sortVal: number | undefined = undefined
  if (rawSort !== '') {
    const n = Math.floor(Number(rawSort))
    if (!Number.isFinite(n) || n < 0 || n > 999999) {
      showToast('排序号请填写 0–999999 的整数', true)
      return
    }
    sortVal = n
  }
  const payload: any = {
    id: editId.value || undefined,
    name: nm,
    sort: sortVal,
    allowSale: editAllowSale.value,
    allowQrOrder: editAllowQr.value,
    manageStockVisible: editStockVis.value,
    displayMode: editDisplayMode.value,
  }
  if (editIconPhotoId.value) {
    payload.iconPhotoId = editIconPhotoId.value
  } else if (editClearIcon.value) {
    payload.clearIcon = true
    payload.iconUrl = ''
  } else if (editIconUrl.value) {
    payload.iconUrl = editIconUrl.value
  }
  const ok = await shopSaveCategory(payload)
  if (ok) {
    editOpen.value = false
  }
}

function touchClientY(e: any): number | null {
  const t = (e && e.touches && e.touches[0]) || (e && e.changedTouches && e.changedTouches[0]) || e
  if (!t) return null
  const y = t.clientY != null ? t.clientY : t.pageY
  return typeof y === 'number' && Number.isFinite(y) ? y : null
}

function onDragStart(idx: number, e: any) {
  if (live.busy || displayCats.value.length <= 1) return
  const y = touchClientY(e)
  if (y == null) return
  draggingIdx.value = idx
  dragAnchorY = y
  dragOffsetY.value = 0
  dragMoved = false
}

function onDragMove(e: any) {
  if (draggingIdx.value < 0) return
  const y = touchClientY(e)
  if (y == null) return
  const dy = y - dragAnchorY
  dragOffsetY.value = dy
  const cur = draggingIdx.value
  if (dy > ROW_STEP_PX * 0.55 && cur < displayCats.value.length - 1) {
    const list = displayCats.value.slice()
    const tmp = list[cur]
    list[cur] = list[cur + 1]
    list[cur + 1] = tmp
    displayCats.value = list
    draggingIdx.value = cur + 1
    dragAnchorY = y
    dragOffsetY.value = 0
    dragMoved = true
  } else if (dy < -ROW_STEP_PX * 0.55 && cur > 0) {
    const list = displayCats.value.slice()
    const tmp = list[cur]
    list[cur] = list[cur - 1]
    list[cur - 1] = tmp
    displayCats.value = list
    draggingIdx.value = cur - 1
    dragAnchorY = y
    dragOffsetY.value = 0
    dragMoved = true
  }
}

async function onDragEnd() {
  if (draggingIdx.value < 0) return
  const changed = dragMoved
  draggingIdx.value = -1
  dragOffsetY.value = 0
  if (changed) {
    const newIds = displayCats.value.map((x: any) => Number(x.id))
    const oldIds = cats.value.map((x: any) => Number(x.id))
    const same = newIds.length === oldIds.length && newIds.every((id, i) => id === oldIds[i])
    if (!same) {
      const ok = await shopReorderCategories(newIds)
      if (!ok) displayCats.value = cats.value.slice()
    }
    setTimeout(() => { dragMoved = false }, 120)
  } else {
    dragMoved = false
  }
}

const delTarget = ref<any>(null)
function confirmDelete(c: any) {
  const cnt = Number(c.productCount || 0)
  if (cnt > 0) {
    showToast(`「${c.name}」下还有 ${cnt} 款商品，请先移走再删`, true)
    return
  }
  delTarget.value = c
}
async function doConfirmDelete() {
  const c = delTarget.value
  if (!c) return
  delTarget.value = null
  await shopDeleteCategory(Number(c.id), String(c.name || ''))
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
            <view class="text-[10px] text-[#8E95A8]">共 {{ displayCats.length }} 个 · 点卡片编辑 · 按住左侧 ⋮⋮ 拖动排序</view>
          </view>
        </view>
      </view>
    </view>

    <!-- 1.1.2 #8：在所有分类上方常驻「+ 添加分类」按钮 -->
    <view class="px-4 pb-2.5 shrink-0">
      <view
        class="as-btn w-full py-2.5 rounded-2xl btn-vapor text-xs font-semibold text-center"
        data-qa="shop-cat-add-top"
        @click="openAdd()"
      >+ 添加分类</view>
    </view>

    <scroll-view :scroll-y="draggingIdx < 0" enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="height:0;min-height:0;">
      <view class="px-4 pb-8 space-y-2">
        <view v-if="!displayCats.length" class="py-12 text-center text-xs text-[#6A6E80]">
          暂无分类，点上方「+ 添加分类」开始建分类
        </view>
        <view
          v-for="(c, idx) in displayCats"
          :key="c.id"
          class="sc-card"
          :class="draggingIdx === idx ? 'sc-card-drag' : ''"
          :style="draggingIdx === idx ? { transform: 'translateY(' + Math.max(-44, Math.min(44, dragOffsetY)) + 'px) scale(1.015)', zIndex: 20 } : {}"
          :data-qa="'shop-cat-card-' + c.id"
          @click="openEdit(c)"
        >
          <view class="flex items-center justify-between gap-2">
            <!-- 左侧拖动排序手柄 + 分类名 -->
            <view class="flex items-center gap-2 min-w-0 flex-1">
              <view
                class="sc-drag-handle shrink-0"
                :data-qa="'shop-cat-drag-' + c.id"
                @click.stop
                @touchstart.stop="onDragStart(idx, $event)"
                @touchmove.stop.prevent="onDragMove($event)"
                @touchend.stop="onDragEnd()"
                @touchcancel.stop="onDragEnd()"
              >
                <text class="sc-drag-dots">⋮⋮</text>
              </view>
              <image v-if="c.iconUrl && !brokenIcons[c.iconUrl]" :src="img(c.iconUrl)" mode="aspectFill" class="sc-cat-ico shrink-0" @error="markIconBroken(c.iconUrl)" />
              <view class="min-w-0 flex-1">
                <view class="flex items-center gap-1.5">
                  <text class="text-xs font-semibold text-[#F4F6FA] truncate">{{ c.name }}</text>
                  <text class="text-[10px] font-mono-num text-[#8E95A8] shrink-0">{{ c.productCount || 0 }}款</text>
                  <text class="sc-mode-pill shrink-0">{{ modeShortLabel(c.displayMode) }}</text>
                  <text class="text-[9.5px] font-mono-num text-[#6A6E80] shrink-0">#{{ c.sort != null ? c.sort : (idx + 1) * 10 }}</text>
                </view>
              </view>
            </view>

            <!-- 右侧小巧删除键 + 编辑提示 -->
            <view class="flex items-center gap-1.5 shrink-0">
              <view class="as-btn sc-act-del" :data-qa="'shop-cat-del-' + c.id" @click.stop="confirmDelete(c)">删</view>
              <text class="text-xs text-[#6A6E80]">›</text>
            </view>
          </view>

          <!-- 1.1.4 #2：卡片仅展示收银/扫码/库存开关状态，去掉列表页直接开关防误触，点击卡片进编辑修改 -->
          <view class="flex items-center gap-1.5" style="margin-top:8px;padding-top:7px;border-top:0.5px solid rgba(255,255,255,0.06);">
            <view
              class="sc-sw-mini"
              :class="c.allowSale !== false ? 'sc-sw-on' : 'sc-sw-off'"
              :data-qa="'shop-cat-sw-sale-' + c.id"
            >
              <view class="sc-sw-dot" :class="c.allowSale !== false ? 'sc-sw-dot-on' : ''"></view>
              <text>收银 {{ c.allowSale !== false ? '开' : '关' }}</text>
            </view>
            <view
              class="sc-sw-mini"
              :class="c.allowQrOrder !== false ? 'sc-sw-on' : 'sc-sw-off'"
              :data-qa="'shop-cat-sw-qr-' + c.id"
            >
              <view class="sc-sw-dot" :class="c.allowQrOrder !== false ? 'sc-sw-dot-on' : ''"></view>
              <text>扫码 {{ c.allowQrOrder !== false ? '开' : '关' }}</text>
            </view>
            <view
              class="sc-sw-mini"
              :class="c.manageStockVisible !== false ? 'sc-sw-on' : 'sc-sw-off'"
              :data-qa="'shop-cat-sw-stock-' + c.id"
            >
              <view class="sc-sw-dot" :class="c.manageStockVisible !== false ? 'sc-sw-dot-on' : ''"></view>
              <text>库存 {{ c.manageStockVisible !== false ? '开' : '关' }}</text>
            </view>
          </view>
        </view>
      </view>
    </scroll-view>

    <!-- 新建 / 编辑分类弹层 -->
    <view v-if="editOpen" class="sc-mask" @click="closeEditModal()">
      <view class="sc-modal" data-qa="shop-cat-modal" @click.stop>
        <view class="flex items-center justify-between shrink-0">
          <text class="text-sm font-semibold text-[#F4F6FA]">{{ editId ? '编辑商品分类' : '添加商品分类' }}</text>
          <view class="text-xs text-[#8E95A8] px-2 py-1" @click="closeEditModal()">✕</view>
        </view>
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="sc-modal-scroll no-scrollbar">
          <view class="grid grid-cols-3 gap-2" style="margin-top:12px;">
            <view class="col-span-2 space-y-1">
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
            <view class="space-y-1">
              <view class="text-[11px] text-[#8E95A8]">序号（小在前）</view>
              <input
                type="number"
                :value="editSortStr"
                :maxlength="6"
                placeholder="10"
                placeholder-style="color:#6A6E80"
                class="sc-inp font-mono-num"
                data-qa="shop-cat-sort-input"
                @input="editSortStr = val($event)"
              />
            </view>
          </view>

          <!-- 1.5.0 #14 分类图标上传 / 更换 / 清除（复用商品图片上传接口） -->
          <view class="sc-sec-block" style="margin-top:12px;">
            <view class="text-[11px] text-[#8E95A8] mb-2">分类图标（可选，点单双端同步展示）</view>
            <view class="sc-ico-row">
              <view class="sc-ico-box" @click="onPickCategoryIcon()">
                <image v-if="iconPreviewSrc" :src="iconPreviewSrc" mode="aspectFill" class="sc-ico-img" />
                <text v-else class="text-xs text-[#6A6E80]">+ 图</text>
              </view>
              <view class="flex-1 min-w-0 space-y-1.5">
                <view class="flex items-center gap-2">
                  <view
                    class="as-btn sc-ico-btn"
                    :class="uploadingIcon ? 'opacity-50' : ''"
                    data-qa="shop-cat-icon-upload"
                    @click="onPickCategoryIcon()"
                  >{{ uploadingIcon ? '上传中…' : (iconPreviewSrc ? '更换图标' : '上传图标') }}</view>
                  <view
                    v-if="iconPreviewSrc"
                    class="as-btn sc-ico-clr"
                    data-qa="shop-cat-icon-clear"
                    @click="onClearCategoryIcon()"
                  >清除</view>
                </view>
                <view class="text-[10px] text-[#6A6E80]">支持 JPG/PNG/WEBP，≤4MB，建议 1:1 暗底或透明图标</view>
              </view>
            </view>
          </view>

          <!-- 1.5.0 #15 分类商品 4 种展示布局模式 -->
          <view class="sc-sec-block" style="margin-top:12px;">
            <view class="text-[11px] text-[#8E95A8] mb-2">商品展示布局（店员点单与客人扫码同步）</view>
            <view class="grid grid-cols-2 gap-2">
              <view
                v-for="dm in DISPLAY_MODES"
                :key="dm.value"
                class="as-btn sc-mode-card"
                :class="editDisplayMode === dm.value ? 'sc-mode-card-on' : ''"
                :data-qa="'shop-cat-mode-' + dm.value"
                @click="editDisplayMode = dm.value"
              >
                <view class="sc-mode-wire">
                  <!-- 模式 1：左小图右文 -->
                  <view v-if="dm.value === 1" class="sc-w-sm">
                    <view class="sc-w-box"></view>
                    <view class="sc-w-lines">
                      <view class="sc-w-l1"></view>
                      <view class="sc-w-l2"></view>
                    </view>
                  </view>
                  <!-- 模式 2：通栏大图 -->
                  <view v-else-if="dm.value === 2" class="sc-w-lg">
                    <view class="sc-w-hero"></view>
                    <view class="sc-w-l1"></view>
                  </view>
                  <!-- 模式 3：两列图 -->
                  <view v-else-if="dm.value === 3" class="sc-w-grid">
                    <view class="sc-w-col"><view class="sc-w-sq"></view><view class="sc-w-l2"></view></view>
                    <view class="sc-w-col"><view class="sc-w-sq"></view><view class="sc-w-l2"></view></view>
                  </view>
                  <!-- 模式 4：无图纯文字 -->
                  <view v-else class="sc-w-txt">
                    <view class="sc-w-l1"></view>
                    <view class="sc-w-l2"></view>
                    <view class="sc-w-l1"></view>
                  </view>
                </view>
                <view class="min-w-0 flex-1">
                  <view class="flex items-center justify-between gap-1">
                    <text class="text-xs font-semibold" :class="editDisplayMode === dm.value ? 'text-[#FFFFFF]' : 'text-[#CFD6E6]'">{{ dm.title }}</text>
                    <view v-if="editDisplayMode === dm.value" class="sc-mode-dot"></view>
                  </view>
                  <view class="text-[9.5px] text-[#8E95A8] mt-0.5 truncate">{{ dm.sub }}</view>
                </view>
              </view>
            </view>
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
        </scroll-view>
        <view class="shrink-0" style="margin-top:14px;">
          <view
            class="as-btn w-full py-2.5 rounded-full btn-vapor text-xs font-semibold text-center"
            :class="uploadingIcon ? 'opacity-50' : ''"
            data-qa="shop-cat-save-btn"
            @click="submitEdit()"
          >
            {{ editId ? '保存修改' : '确认添加' }}
          </view>
        </view>
      </view>
    </view>

    <!-- 删除空分类二次确认弹层 -->
    <view v-if="delTarget" class="sc-mask" style="align-items:center;padding:20px;" @click="delTarget = null">
      <view class="w-full max-w-[310px] rounded-2xl bg-[#101016] border border-[#C4253D]/35 p-5 space-y-3" @click.stop>
        <view class="text-sm font-semibold text-[#F4F6FA]">确认删除分类「{{ delTarget.name }}」？</view>
        <view class="text-xs text-[#9DA4B8]">空分类删除后不可恢复。</view>
        <view class="grid grid-cols-2 gap-2 pt-1">
          <view class="as-btn py-2 rounded-full btn-dark text-xs text-center text-[#CFD6E6]" @click="delTarget = null">取消</view>
          <view class="as-btn py-2 rounded-full btn-vapor text-xs font-semibold text-center" data-qa="shop-cat-del-ok" @click="doConfirmDelete()">删除</view>
        </view>
      </view>
    </view>
  </view>
</template>

<style scoped>
.sc-card {
  position: relative;
  padding: 10px 12px;
  border-radius: 14px;
  background: rgba(18, 18, 25, 0.92);
  border: 1px solid rgba(255, 255, 255, 0.08);
  transition: border-color 0.15s ease, box-shadow 0.15s ease;
}
.sc-card-drag {
  border-color: rgba(207, 214, 230, 0.55);
  box-shadow: 0 10px 26px rgba(0, 0, 0, 0.65);
  background: rgba(26, 27, 38, 0.98);
}
.sc-drag-handle {
  width: 24px;
  height: 28px;
  border-radius: 8px;
  background: rgba(255, 255, 255, 0.05);
  border: 0.5px solid rgba(255, 255, 255, 0.09);
  display: flex;
  align-items: center;
  justify-content: center;
  touch-action: none;
}
.sc-drag-dots {
  font-size: 12px;
  line-height: 1;
  color: #9DA4B8;
  letter-spacing: -1px;
}
.sc-act-del {
  padding: 2px 8px;
  border-radius: 999px;
  font-size: 10px;
  color: #E06478;
  background: rgba(196, 37, 61, 0.12);
  border: 1px solid rgba(196, 37, 61, 0.28);
}
.sc-sw-mini {
  flex: 1;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 4px;
  padding: 3px 6px;
  border-radius: 999px;
  font-size: 9.5px;
  line-height: 1.3;
}
.sc-sw-dot {
  width: 5px;
  height: 5px;
  border-radius: 999px;
  background: #55596A;
}
.sc-sw-dot-on {
  background: #CFD6E6;
}
.sc-sw-on {
  background: rgba(207, 214, 230, 0.1);
  border: 0.5px solid rgba(207, 214, 230, 0.25);
  color: #E5E8F0;
}
.sc-sw-off {
  background: rgba(255, 255, 255, 0.025);
  border: 0.5px solid rgba(255, 255, 255, 0.06);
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
  max-height: 86vh;
  display: flex;
  flex-direction: column;
  padding: 18px 18px max(28px, env(safe-area-inset-bottom));
  border-top-left-radius: 24px;
  border-top-right-radius: 24px;
  background: #101016;
  border-top: 1px solid rgba(255, 255, 255, 0.12);
}
.sc-modal-scroll {
  max-height: 64vh;
  overflow-y: auto;
}
.sc-cat-ico {
  width: 28px;
  height: 28px;
  border-radius: 8px;
  border: 0.5px solid rgba(255, 255, 255, 0.14);
  background: rgba(255, 255, 255, 0.04);
  display: block;
}
.sc-mode-pill {
  padding: 1px 6px;
  border-radius: 999px;
  font-size: 9px;
  line-height: 1.4;
  color: #CFD6E6;
  background: rgba(207, 214, 230, 0.1);
  border: 0.5px solid rgba(207, 214, 230, 0.22);
}
.sc-sec-block {
  padding: 10px 11px;
  border-radius: 14px;
  background: rgba(255, 255, 255, 0.025);
  border: 1px solid rgba(255, 255, 255, 0.06);
}
.sc-ico-row {
  display: flex;
  align-items: center;
  gap: 10px;
}
.sc-ico-box {
  width: 48px;
  height: 48px;
  border-radius: 12px;
  background: #0B0B10;
  border: 1px dashed rgba(207, 214, 230, 0.24);
  overflow: hidden;
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}
.sc-ico-img {
  width: 100%;
  height: 100%;
  display: block;
}
.sc-ico-btn {
  padding: 5px 12px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 500;
  color: #0B0B10;
  background: #E5E8F0;
}
.sc-ico-clr {
  padding: 5px 10px;
  border-radius: 999px;
  font-size: 11px;
  color: #E06478;
  background: rgba(196, 37, 61, 0.12);
  border: 0.5px solid rgba(196, 37, 61, 0.3);
}
.sc-mode-card {
  padding: 8px 9px;
  border-radius: 12px;
  background: #0B0B10;
  border: 1px solid rgba(255, 255, 255, 0.08);
  display: flex;
  align-items: center;
  gap: 8px;
}
.sc-mode-card-on {
  background: rgba(207, 214, 230, 0.09);
  border-color: rgba(229, 232, 240, 0.52);
  box-shadow: 0 0 0 0.5px rgba(229, 232, 240, 0.18);
}
.sc-mode-dot {
  width: 6px;
  height: 6px;
  border-radius: 999px;
  background: #FF4D6D;
  flex-shrink: 0;
}
.sc-mode-wire {
  width: 30px;
  height: 28px;
  border-radius: 6px;
  background: rgba(255, 255, 255, 0.04);
  border: 0.5px solid rgba(255, 255, 255, 0.08);
  padding: 3px;
  box-sizing: border-box;
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: center;
}
.sc-w-sm {
  width: 100%;
  display: flex;
  align-items: center;
  gap: 3px;
}
.sc-w-box {
  width: 10px;
  height: 10px;
  border-radius: 2px;
  background: rgba(207, 214, 230, 0.48);
  flex-shrink: 0;
}
.sc-w-lines {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 3px;
}
.sc-w-lg {
  width: 100%;
  display: flex;
  flex-direction: column;
  gap: 3px;
}
.sc-w-hero {
  width: 100%;
  height: 12px;
  border-radius: 2px;
  background: rgba(207, 214, 230, 0.48);
}
.sc-w-grid {
  width: 100%;
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 3px;
}
.sc-w-col {
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.sc-w-sq {
  width: 100%;
  height: 11px;
  border-radius: 2px;
  background: rgba(207, 214, 230, 0.48);
}
.sc-w-txt {
  width: 100%;
  display: flex;
  flex-direction: column;
  gap: 3px;
}
.sc-w-l1 {
  width: 100%;
  height: 2.5px;
  border-radius: 2px;
  background: rgba(207, 214, 230, 0.55);
}
.sc-w-l2 {
  width: 70%;
  height: 2px;
  border-radius: 2px;
  background: rgba(142, 149, 168, 0.45);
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
