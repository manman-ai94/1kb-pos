<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import { getDeptTree, createDept, updateDept, deleteDept, type DeptNode } from '../api/staff'

const loading = ref(false)
const saving = ref(false)
const tree = ref<DeptNode[]>([])
const modalOpen = ref(false)
const editingId = ref<number | null>(null)
const form = reactive({
  name: '',
  parentId: 0,
  sort: 1,
  canBook: true,
  commissionEnabled: true,
})

let headPad = 14
let capRight = 0
// #ifdef MP-WEIXIN
try {
  const w: any = (uni as any).getWindowInfo ? (uni as any).getWindowInfo() : uni.getSystemInfoSync()
  const r: any = uni.getMenuButtonBoundingClientRect()
  if (r && r.top > 0) headPad = Math.max(14, Math.round(r.top))
  if (r && r.left > 0 && w && w.windowWidth > 0) capRight = Math.max(96, Math.round(w.windowWidth - r.left + 8))
} catch (_) { capRight = 104 }
// #endif

interface FlatRow {
  node: DeptNode
  depth: number
}

const flatRows = computed<FlatRow[]>(() => {
  const out: FlatRow[] = []
  const walk = (nodes: DeptNode[], depth: number) => {
    for (const n of nodes) {
      out.push({ node: n, depth })
      if (Array.isArray(n.children) && n.children.length) walk(n.children, depth + 1)
    }
  }
  walk(tree.value, 1)
  return out
})

const parentCandidates = computed<{ id: number; label: string }[]>(() => {
  const out: { id: number; label: string }[] = [{ id: 0, label: '无上级（作为一级部门）' }]
  for (const r of flatRows.value) {
    if (r.depth >= 3) continue
    if (editingId.value && r.node.id === editingId.value) continue
    const prefix = r.depth === 2 ? '└ ' : ''
    out.push({ id: r.node.id, label: prefix + r.node.name })
  }
  return out
})

const parentIdx = computed(() => {
  const idx = parentCandidates.value.findIndex((x) => x.id === form.parentId)
  return idx >= 0 ? idx : 0
})

const parentLabels = computed(() => parentCandidates.value.map((x) => x.label))

function toast(title: string) {
  uni.showToast({ title, icon: 'none', duration: 2200 })
}

function val(e: any): string {
  return String((e && e.detail && e.detail.value) || '')
}

function goBack() {
  const pages = typeof getCurrentPages === 'function' ? getCurrentPages() : []
  const idx = pages.findIndex((p: any) => p && String(p.route || '').includes('pages/live62/index'))
  if (idx >= 0 && pages.length - 1 - idx > 0) {
    uni.navigateBack({ delta: pages.length - 1 - idx, fail: () => uni.reLaunch({ url: '/pages/live62/index' }) })
    return
  }
  uni.reLaunch({ url: '/pages/live62/index' })
}

function openStaffPage() {
  uni.redirectTo({ url: '/sub-manage/staff/index?tab=staff' })
}

async function loadTree() {
  loading.value = true
  try {
    tree.value = (await getDeptTree()) || []
  } catch (e: any) {
    toast((e && e.message) || '加载部门失败')
  } finally {
    loading.value = false
  }
}

function openCreate(parentId = 0) {
  editingId.value = null
  form.name = ''
  form.parentId = parentId
  form.sort = flatRows.value.length + 1
  form.canBook = true
  form.commissionEnabled = true
  modalOpen.value = true
}

function openEdit(n: DeptNode) {
  editingId.value = n.id
  form.name = n.name
  form.parentId = n.parentId || 0
  form.sort = n.sort || 1
  form.canBook = n.canBook !== false
  form.commissionEnabled = n.commissionEnabled !== false
  modalOpen.value = true
}

function onParentChange(e: any) {
  const idx = Number((e && e.detail && e.detail.value) || 0)
  const picked = parentCandidates.value[idx]
  if (picked) form.parentId = picked.id
}

async function onSave() {
  if (saving.value) return
  const nm = form.name.trim()
  if (!nm) return toast('请填写部门名称')
  saving.value = true
  try {
    if (editingId.value) {
      await updateDept({
        id: editingId.value,
        name: nm,
        parentId: form.parentId,
        sort: form.sort,
        canBook: form.canBook,
        commissionEnabled: form.commissionEnabled,
      })
      toast('部门已更新')
    } else {
      await createDept({
        name: nm,
        parentId: form.parentId,
        sort: form.sort,
        canBook: form.canBook,
        commissionEnabled: form.commissionEnabled,
      })
      toast('部门已创建')
    }
    modalOpen.value = false
    await loadTree()
  } catch (e: any) {
    toast((e && e.message) || '保存失败')
  } finally {
    saving.value = false
  }
}

function onDelete(n: DeptNode) {
  if (saving.value) return
  uni.showModal({
    title: '删除部门',
    content: `确认删除部门「${n.name}」吗？有子部门或员工时无法删除。`,
    confirmText: '确认删除',
    cancelText: '取消',
    success: async (res) => {
      if (!res.confirm || saving.value) return
      saving.value = true
      try {
        await deleteDept(n.id)
        toast('已删除')
        await loadTree()
      } catch (e: any) {
        toast((e && e.message) || '删除失败')
      } finally {
        saving.value = false
      }
    },
  })
}

let firstMounted = false
onMounted(() => {
  firstMounted = true
  loadTree()
})

onShow(() => {
  if (firstMounted) loadTree()
})
</script>

<template>
  <view class="dp-page">
    <view class="dp-head" :style="'padding-top:' + headPad + 'px;padding-right:' + Math.max(16, capRight) + 'px;'">
      <view class="dp-head-l">
        <view class="dp-back" @click="goBack">‹</view>
        <view class="dp-title-wrap">
          <text class="dp-title">部门管理</text>
          <text class="dp-sub">最多 3 级 · 支持订台与部门提成隔离</text>
        </view>
      </view>
      <view class="dp-head-r" @click="openStaffPage">员工管理 ›</view>
    </view>

    <scroll-view scroll-y enhanced :show-scrollbar="false" class="dp-scroll" style="height:0;min-height:0;">
      <view class="dp-list">
        <view v-if="loading" class="dp-empty">加载部门架构中…</view>
        <view v-else-if="!flatRows.length" class="dp-empty">暂无部门，点击底部新增</view>
        <view
          v-for="row in flatRows"
          :key="row.node.id"
          class="dp-card"
          :style="'margin-left:' + ((row.depth - 1) * 18) + 'px;'"
        >
          <view class="dp-card-top">
            <view class="dp-card-l">
              <text class="dp-depth">L{{ row.depth }}</text>
              <text class="dp-name">{{ row.node.name }}</text>
              <text v-if="row.node.isDefault" class="dp-tag-def">默认</text>
            </view>
            <text class="dp-cnt">{{ row.node.staffCount || 0 }} 人</text>
          </view>
          <view class="dp-badges">
            <text class="dp-badge" :class="row.node.canBook !== false ? 'dp-badge-on' : 'dp-badge-off'">{{ row.node.canBook !== false ? '支持订台' : '禁止订台' }}</text>
            <text class="dp-badge" :class="row.node.commissionEnabled !== false ? 'dp-badge-on' : 'dp-badge-off'">{{ row.node.commissionEnabled !== false ? '开启提成(营销可选)' : '关闭提成(隐藏营销)' }}</text>
          </view>
          <view class="dp-actions">
            <view v-if="row.depth < 3" class="dp-act-btn" @click="openCreate(row.node.id)">+ 加子部门</view>
            <view class="dp-act-btn" @click="openEdit(row.node)">编辑</view>
            <view v-if="!row.node.isDefault" class="dp-act-btn dp-act-del" @click="onDelete(row.node)">删除</view>
          </view>
        </view>
      </view>
    </scroll-view>

    <view class="dp-foot">
      <view class="dp-add-btn" @click="openCreate(0)">+ 新增一级部门</view>
    </view>

    <!-- 新建/编辑部门弹层 -->
    <view v-if="modalOpen" class="dp-mask" @click="modalOpen = false">
      <view class="dp-sheet" @click.stop>
        <view class="dp-sh-head">
          <text class="dp-sh-title">{{ editingId ? '编辑部门' : '新增部门' }}</text>
          <view class="dp-sh-close" @click="modalOpen = false">关闭</view>
        </view>
        <view class="dp-sh-body">
          <view class="dp-field">
            <text class="dp-label">部门名称</text>
            <input class="dp-input" :maxlength="24" :value="form.name" placeholder="如：营销一部 / 吧台出品部" placeholder-style="color:#5B6172" @input="form.name = val($event)" />
          </view>
          <view class="dp-field">
            <text class="dp-label">上级部门（最多 3 级）</text>
            <picker mode="selector" :range="parentLabels" :value="parentIdx" @change="onParentChange">
              <view class="dp-picker">{{ parentLabels[parentIdx] }} ▾</view>
            </picker>
          </view>
          <view class="dp-sw-row" @click="form.canBook = !form.canBook">
            <view class="dp-sw-info">
              <text class="dp-sw-t">支持订台</text>
              <text class="dp-sw-d">关闭后该部门员工无法创建新预订</text>
            </view>
            <view class="dp-tog" :class="form.canBook ? 'dp-tog-on' : ''"><view class="dp-knob"></view></view>
          </view>
          <view class="dp-sw-row" @click="form.commissionEnabled = !form.commissionEnabled">
            <view class="dp-sw-info">
              <text class="dp-sw-t">部门提成开关</text>
              <text class="dp-sw-d">关闭后该部门员工不出现在开台/改台导购营销员候选名单</text>
            </view>
            <view class="dp-tog" :class="form.commissionEnabled ? 'dp-tog-on' : ''"><view class="dp-knob"></view></view>
          </view>
        </view>
        <view class="dp-sh-foot">
          <view class="dp-add-btn" @click="onSave">{{ saving ? '保存中…' : '保存部门' }}</view>
        </view>
      </view>
    </view>
  </view>
</template>

<style scoped>
.dp-page { display: flex; flex-direction: column; width: 100%; height: 100vh; background: #060609; color: #F3F4F8; overflow: hidden; }
.dp-head { display: flex; align-items: center; justify-content: space-between; padding: 14px 16px 10px; border-bottom: 1px solid rgba(255,255,255,0.07); flex-shrink: 0; }
.dp-head-l { display: flex; align-items: center; gap: 10px; }
.dp-back { width: 32px; height: 32px; border-radius: 999px; background: #14151D; border: 1px solid rgba(255,255,255,0.1); display: flex; align-items: center; justify-content: center; font-size: 18px; color: #CFD6E6; }
.dp-title-wrap { display: flex; flex-direction: column; }
.dp-title { font-size: 15px; font-weight: 600; color: #F3F4F8; }
.dp-sub { font-size: 10px; color: #8E93A4; margin-top: 1px; }
.dp-head-r { font-size: 11px; color: #CFD6E6; padding: 5px 10px; border-radius: 999px; background: rgba(255,255,255,0.06); border: 1px solid rgba(255,255,255,0.1); }

.dp-scroll { flex: 1; width: 100%; }
.dp-list { padding: 12px 16px 24px; display: flex; flex-direction: column; gap: 10px; }
.dp-empty { padding: 48px 0; text-align: center; font-size: 12px; color: #6E7487; }
.dp-card { background: #0F0F14; border: 1px solid rgba(255,255,255,0.08); border-radius: 14px; padding: 12px; display: flex; flex-direction: column; gap: 8px; }
.dp-card-top { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.dp-card-l { display: flex; align-items: center; gap: 6px; min-width: 0; }
.dp-depth { font-size: 10px; font-weight: 600; color: #CFD6E6; padding: 1px 6px; border-radius: 6px; background: rgba(255,255,255,0.08); }
.dp-name { font-size: 14px; font-weight: 600; color: #F3F4F8; }
.dp-tag-def { font-size: 9.5px; color: #E06478; padding: 1px 6px; border-radius: 6px; background: rgba(196,37,61,0.18); }
.dp-cnt { font-size: 11.5px; color: #9DA4B8; font-variant-numeric: tabular-nums; }
.dp-badges { display: flex; gap: 6px; flex-wrap: wrap; }
.dp-badge { font-size: 10.5px; padding: 2px 8px; border-radius: 999px; }
.dp-badge-on { background: rgba(207,214,230,0.1); color: #CFD6E6; }
.dp-badge-off { background: rgba(196,37,61,0.15); color: #FF8DA3; }
.dp-actions { display: flex; gap: 8px; justify-content: flex-end; padding-top: 4px; border-top: 1px solid rgba(255,255,255,0.05); }
.dp-act-btn { font-size: 11px; color: #CFD6E6; padding: 4px 10px; border-radius: 999px; background: rgba(255,255,255,0.06); }
.dp-act-del { color: #FF8DA3; }

.dp-foot { padding: 10px 16px; padding-bottom: max(14px, env(safe-area-inset-bottom)); background: #0B0B10; border-top: 1px solid rgba(255,255,255,0.08); flex-shrink: 0; }
.dp-add-btn { height: 42px; border-radius: 999px; background: linear-gradient(135deg, #C4253D, #8C1327); color: #F8FAFC; font-size: 13.5px; font-weight: 600; display: flex; align-items: center; justify-content: center; }

.dp-mask { position: fixed; inset: 0; z-index: 50; background: rgba(0,0,0,0.75); display: flex; align-items: flex-end; }
.dp-sheet { width: 100%; background: #0F0F14; border-top: 1px solid rgba(255,255,255,0.1); border-radius: 20px 20px 0 0; display: flex; flex-direction: column; }
.dp-sh-head { display: flex; align-items: center; justify-content: space-between; padding: 14px 16px; border-bottom: 1px solid rgba(255,255,255,0.08); }
.dp-sh-title { font-size: 14.5px; font-weight: 600; }
.dp-sh-close { font-size: 12px; color: #8E93A4; padding: 4px 10px; border-radius: 999px; background: rgba(255,255,255,0.06); }
.dp-sh-body { padding: 14px 16px; display: flex; flex-direction: column; gap: 12px; }
.dp-field { display: flex; flex-direction: column; gap: 5px; }
.dp-label { font-size: 11px; color: #8E93A4; }
.dp-input { height: 38px; padding: 0 12px; border-radius: 10px; background: #08080D; border: 1px solid rgba(255,255,255,0.1); font-size: 13px; color: #F3F4F8; }
.dp-picker { height: 38px; padding: 0 12px; border-radius: 10px; background: #08080D; border: 1px solid rgba(255,255,255,0.1); font-size: 12.5px; color: #F3F4F8; display: flex; align-items: center; }
.dp-sw-row { display: flex; align-items: center; justify-content: space-between; gap: 10px; padding: 6px 0; }
.dp-sw-info { display: flex; flex-direction: column; gap: 2px; flex: 1; }
.dp-sw-t { font-size: 13px; color: #E5E8F0; }
.dp-sw-d { font-size: 10.5px; color: #7C8296; }
.dp-tog { width: 42px; height: 24px; border-radius: 999px; background: rgba(255,255,255,0.12); padding: 2px; box-sizing: border-box; display: flex; align-items: center; flex-shrink: 0; }
.dp-tog-on { background: #C4253D; justify-content: flex-end; }
.dp-knob { width: 20px; height: 20px; border-radius: 999px; background: #F3F4F8; }
.dp-sh-foot { padding: 10px 16px; padding-bottom: max(16px, env(safe-area-inset-bottom)); }
</style>
