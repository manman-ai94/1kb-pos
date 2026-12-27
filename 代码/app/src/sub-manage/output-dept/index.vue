<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import {
  getOutputDeptList,
  createOutputDept,
  updateOutputDept,
  deleteOutputDept,
  bindOutputDeptProducts,
  getOutputDeptCategories,
  getOutputDeptProducts,
  type OutputDeptRow,
  type OutputDeptProductRow,
} from '../api/outputDept'

const loading = ref(false)
const saving = ref(false)
const depts = ref<OutputDeptRow[]>([])
const cats = ref<{ id: number; name: string }[]>([])
const products = ref<OutputDeptProductRow[]>([])
const catalogLoading = ref(false)
const catalogError = ref('')
const catalogTruncated = ref(false)
const catalogTotal = ref(0)

// 新增/编辑出品部门弹层
const editOpen = ref(false)
const editingId = ref<number | null>(null)
const form = reactive({
  name: '',
  sortText: '',
  enabled: true,
})

// 删除确认弹层（全暗黑自绘，禁用 uni.showModal）
const deleteTarget = ref<OutputDeptRow | null>(null)

// 关联商品弹层（左分类右商品勾选，单商品仅归属 1 个出品部门）
const bindOpen = ref(false)
const bindDept = ref<OutputDeptRow | null>(null)
const bindCatId = ref(0)
const bindKw = ref('')
const bindSelectedIds = ref<number[]>([])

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

const deptNameMap = computed<Record<number, string>>(() => {
  const m: Record<number, string> = {}
  for (const d of depts.value) m[d.id] = d.name
  return m
})

const catNameMap = computed<Record<number, string>>(() => {
  const m: Record<number, string> = {}
  for (const c of cats.value) m[Number(c.id)] = c.name
  return m
})

const prodNameMap = computed<Record<number, string>>(() => {
  const m: Record<number, string> = {}
  for (const p of products.value) m[p.id] = p.name
  return m
})

const totalBoundCount = computed(() => depts.value.reduce((s, d) => s + (d.productCount || 0), 0))

const bindFilteredProds = computed<OutputDeptProductRow[]>(() => {
  const q = bindKw.value.trim().toLowerCase()
  return products.value.filter((pr) => {
    if (bindCatId.value > 0 && Number(pr.categoryId) !== bindCatId.value) return false
    if (q && !(pr.name || '').toLowerCase().includes(q)) return false
    return true
  })
})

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

async function loadAll() {
  loading.value = true
  catalogError.value = ''
  try {
    const dList = await getOutputDeptList()
    depts.value = dList || []
    try {
      const [cList, pRes] = await Promise.all([
        getOutputDeptCategories(),
        getOutputDeptProducts(),
      ])
      cats.value = cList || []
      products.value = (pRes && pRes.list) || []
      catalogTruncated.value = !!(pRes && pRes.truncated)
      catalogTotal.value = Number((pRes && pRes.total) || products.value.length)
    } catch (ce: any) {
      catalogError.value = (ce && ce.message) || '商品目录加载失败，点此重试'
    }
  } catch (e: any) {
    toast((e && e.message) || '加载出品部门失败')
  } finally {
    loading.value = false
  }
}

async function ensureCatalog(force = false) {
  if (!force && !catalogError.value && cats.value.length && products.value.length) return
  catalogLoading.value = true
  catalogError.value = ''
  try {
    const [cList, pRes] = await Promise.all([
      getOutputDeptCategories(),
      getOutputDeptProducts(),
    ])
    cats.value = cList || []
    products.value = (pRes && pRes.list) || []
    catalogTruncated.value = !!(pRes && pRes.truncated)
    catalogTotal.value = Number((pRes && pRes.total) || products.value.length)
  } catch (e: any) {
    catalogError.value = (e && e.message) || '加载失败'
    toast((e && e.message) || '加载分类与商品失败')
  } finally {
    catalogLoading.value = false
  }
}

function previewNames(d: OutputDeptRow): string[] {
  const ids = Array.isArray(d.productIds) ? d.productIds : []
  const names: string[] = []
  for (const id of ids) {
    const n = prodNameMap.value[id]
    if (n) names.push(n)
    if (names.length >= 6) break
  }
  return names
}

function openCreate() {
  editingId.value = null
  form.name = ''
  form.sortText = String((depts.value.length + 1) * 10)
  form.enabled = true
  editOpen.value = true
}

function openEdit(d: OutputDeptRow) {
  editingId.value = d.id
  form.name = d.name || ''
  form.sortText = String(d.sort != null ? d.sort : 0)
  form.enabled = d.status !== 1
  editOpen.value = true
}

async function onSaveDept() {
  if (saving.value) return
  const nm = form.name.trim()
  if (!nm) return toast('请填写出品部门名称')
  if (nm.length > 24) return toast('名称最多 24 个字')
  const rawSort = form.sortText.trim()
  const sortNum = rawSort === '' ? undefined : Number(rawSort)
  if (rawSort !== '' && (isNaN(sortNum as number) || !Number.isFinite(sortNum))) {
    return toast('排序号请填数字')
  }
  const status = form.enabled ? 0 : 1
  saving.value = true
  try {
    if (editingId.value) {
      await updateOutputDept({
        id: editingId.value,
        name: nm,
        sort: sortNum != null ? Math.round(sortNum) : undefined,
        status,
      })
      toast('出品部门已更新')
    } else {
      await createOutputDept({
        name: nm,
        sort: sortNum != null ? Math.round(sortNum) : undefined,
        status,
      })
      toast('出品部门已创建')
    }
    editOpen.value = false
    await loadAll()
  } catch (e: any) {
    toast((e && e.message) || '保存失败')
  } finally {
    saving.value = false
  }
}

function askDelete(d: OutputDeptRow) {
  if (saving.value) return
  deleteTarget.value = d
}

async function confirmDelete() {
  const target = deleteTarget.value
  if (!target || saving.value) return
  saving.value = true
  try {
    await deleteOutputDept(target.id)
    deleteTarget.value = null
    toast('出品部门已删除')
    await loadAll()
  } catch (e: any) {
    toast((e && e.message) || '删除失败')
  } finally {
    saving.value = false
  }
}

function openBind(d: OutputDeptRow) {
  bindDept.value = d
  bindCatId.value = 0
  bindKw.value = ''
  bindSelectedIds.value = Array.isArray(d.productIds) ? [...d.productIds] : []
  bindOpen.value = true
  ensureCatalog()
}

function countSelectedInCat(catId: number): number {
  const sel = new Set<number>(bindSelectedIds.value)
  let n = 0
  for (const pr of products.value) {
    if ((catId === 0 || Number(pr.categoryId) === catId) && sel.has(pr.id)) n++
  }
  return n
}

function toggleBindProd(id: number) {
  if (bindSelectedIds.value.includes(id)) {
    bindSelectedIds.value = bindSelectedIds.value.filter((x) => x !== id)
  } else {
    bindSelectedIds.value = [...bindSelectedIds.value, id]
  }
}

function selectAllBindCurrent() {
  const next = new Set<number>(bindSelectedIds.value)
  for (const pr of bindFilteredProds.value) next.add(pr.id)
  bindSelectedIds.value = Array.from(next)
}

function clearBindCurrent() {
  const drop = new Set<number>(bindFilteredProds.value.map((x) => x.id))
  bindSelectedIds.value = bindSelectedIds.value.filter((id) => !drop.has(id))
}

function otherDeptLabel(pr: OutputDeptProductRow): string {
  if (!pr.outputDeptId || !bindDept.value || pr.outputDeptId === bindDept.value.id) return ''
  return pr.outputDeptName || deptNameMap.value[pr.outputDeptId] || '其他部门'
}

async function onSaveBind() {
  const d = bindDept.value
  if (!d || saving.value) return
  saving.value = true
  try {
    const cnt = await bindOutputDeptProducts(d.id, bindSelectedIds.value, true)
    bindOpen.value = false
    toast(`已关联 ${cnt} 款商品至「${d.name}」`)
    await loadAll()
  } catch (e: any) {
    toast((e && e.message) || '保存关联失败')
  } finally {
    saving.value = false
  }
}

let firstMounted = false
onMounted(() => {
  firstMounted = true
  loadAll()
})

onShow(() => {
  if (firstMounted) loadAll()
})
</script>

<template>
  <view class="od-page">
    <!-- 顶部栏 -->
    <view class="od-head" :style="'padding-top:' + headPad + 'px;padding-right:' + Math.max(16, capRight) + 'px;'">
      <view class="od-head-l">
        <view class="od-back" @click="goBack">‹</view>
        <view class="od-title-wrap">
          <text class="od-title">出品部门</text>
          <text class="od-sub od-mono">{{ depts.length }} 个部门 · 已归属 {{ totalBoundCount }} 款商品</text>
        </view>
      </view>
    </view>

    <!-- 规则摘要条 -->
    <view class="od-tip">
      <text class="od-tip-t">单商品仅归属 1 个出品部门；勾选其他部门的商品将自动改绑至此部门，删除部门仅解绑商品归属。</text>
      <text v-if="catalogError" class="od-tip-err" @click="ensureCatalog(true)">商品目录加载异常（{{ catalogError }}），点此重试</text>
      <text v-else-if="catalogTruncated" class="od-tip-err">本店商品共 {{ catalogTotal }} 款，当前已加载前 {{ products.length }} 款用于快速勾选。</text>
    </view>

    <!-- 出品部门卡片列表 -->
    <scroll-view scroll-y enhanced :show-scrollbar="false" class="od-scroll" style="height:0;min-height:0;">
      <view class="od-list">
        <view v-if="loading" class="od-empty">加载出品部门中…</view>
        <view v-else-if="!depts.length" class="od-empty">
          <text class="od-empty-t">暂无出品部门</text>
          <text class="od-empty-s">点击下方新增如「吧台出品」「厨房小吃」「水吧」并关联对应商品</text>
        </view>
        <view
          v-for="d in depts"
          :key="d.id"
          class="od-card"
          :class="d.status === 1 ? 'od-card-off' : ''"
          :data-qa="'out-dept-card-' + d.id"
        >
          <view class="od-card-top">
            <view class="od-card-l">
              <text class="od-name">{{ d.name }}</text>
              <text class="od-status" :class="d.status === 1 ? 'od-status-off' : 'od-status-on'">{{ d.status === 1 ? '已停用' : '启用中' }}</text>
            </view>
            <text class="od-cnt od-mono">{{ d.productCount || 0 }} 款商品</text>
          </view>

          <view v-if="previewNames(d).length" class="od-chips">
            <text v-for="(pn, idx) in previewNames(d)" :key="idx" class="od-chip">{{ pn }}</text>
            <text v-if="(d.productCount || 0) > previewNames(d).length" class="od-chip od-chip-more od-mono">+{{ (d.productCount || 0) - previewNames(d).length }}</text>
          </view>
          <view v-else class="od-none-prod">暂未关联商品</view>

          <view class="od-actions">
            <text class="od-sort od-mono">排序 {{ d.sort || 0 }}</text>
            <view class="od-act-group">
              <view class="od-act-btn od-act-bind" :data-qa="'out-dept-bind-' + d.id" @click="openBind(d)">关联商品</view>
              <view class="od-act-btn" :data-qa="'out-dept-edit-' + d.id" @click="openEdit(d)">编辑</view>
              <view class="od-act-btn od-act-del" :data-qa="'out-dept-del-' + d.id" @click="askDelete(d)">删除</view>
            </view>
          </view>
        </view>
      </view>
    </scroll-view>

    <!-- 底部操作栏 -->
    <view class="od-foot">
      <view class="od-add-btn" data-qa="out-dept-create" @click="openCreate">+ 新增出品部门</view>
    </view>

    <!-- 新增 / 编辑出品部门弹层 -->
    <view v-if="editOpen" class="od-mask" @click="editOpen = false">
      <view class="od-sheet" @click.stop>
        <view class="od-sh-head">
          <text class="od-sh-title">{{ editingId ? '编辑出品部门' : '新增出品部门' }}</text>
          <view class="od-sh-close" @click="editOpen = false">关闭</view>
        </view>
        <view class="od-sh-body">
          <view class="od-field">
            <text class="od-label">出品部门名称 *</text>
            <input
              class="od-input"
              :maxlength="24"
              :value="form.name"
              placeholder="如：吧台出品 / 热厨小吃 / 水吧"
              placeholder-style="color:#5B6172"
              data-qa="out-dept-name-input"
              @input="form.name = val($event)"
            />
          </view>
          <view class="od-field">
            <text class="od-label">排序（数字越小越靠前）</text>
            <input
              class="od-input od-mono"
              type="number"
              :maxlength="6"
              :value="form.sortText"
              placeholder="如 10"
              placeholder-style="color:#5B6172"
              @input="form.sortText = val($event)"
            />
          </view>
          <view class="od-sw-row" @click="form.enabled = !form.enabled">
            <view class="od-sw-info">
              <text class="od-sw-t">启用状态</text>
              <text class="od-sw-d">停用后暂不参与出品分单，已关联商品归属保留</text>
            </view>
            <view class="od-tog" :class="form.enabled ? 'od-tog-on' : ''"><view class="od-knob"></view></view>
          </view>
        </view>
        <view class="od-sh-foot">
          <view class="od-add-btn" data-qa="out-dept-save" @click="onSaveDept">{{ saving ? '保存中…' : '保存出品部门' }}</view>
        </view>
      </view>
    </view>

    <!-- 左分类右商品勾选关联弹层 -->
    <view v-if="bindOpen && bindDept" class="od-mask" @click="bindOpen = false">
      <view class="od-sheet od-sheet-tall" @click.stop>
        <view class="od-sh-head">
          <view class="od-title-wrap">
            <text class="od-sh-title">关联商品 · {{ bindDept.name }}</text>
            <text class="od-sub od-mono">已勾选 {{ bindSelectedIds.length }} 款 · 单品仅归属 1 个出品部门</text>
          </view>
          <view class="od-sh-close" @click="bindOpen = false">关闭</view>
        </view>

        <view class="od-bind-bar">
          <input
            class="od-search"
            :value="bindKw"
            placeholder="搜商品名…"
            placeholder-style="color:#5B6172"
            @input="bindKw = val($event)"
          />
          <view class="od-mini-btn" @click="selectAllBindCurrent">全选</view>
          <view class="od-mini-btn" @click="clearBindCurrent">清空</view>
        </view>

        <view class="od-split">
          <scroll-view scroll-y enhanced :show-scrollbar="false" class="od-cats" style="height:100%;min-height:0;">
            <view class="od-cat" :class="bindCatId === 0 ? 'od-cat-on' : ''" @click="bindCatId = 0">
              <text class="od-cat-n">全部</text>
              <text v-if="countSelectedInCat(0) > 0" class="od-cat-cnt od-mono">{{ countSelectedInCat(0) }}</text>
            </view>
            <view
              v-for="c in cats"
              :key="'odc-' + c.id"
              class="od-cat"
              :class="bindCatId === c.id ? 'od-cat-on' : ''"
              @click="bindCatId = c.id"
            >
              <text class="od-cat-n">{{ c.name }}</text>
              <text v-if="countSelectedInCat(c.id) > 0" class="od-cat-cnt od-mono">{{ countSelectedInCat(c.id) }}</text>
            </view>
          </scroll-view>

          <scroll-view scroll-y enhanced :show-scrollbar="false" class="od-prods" style="height:100%;min-height:0;">
            <view v-if="catalogLoading" class="od-gp-empty">加载商品中…</view>
            <view v-else-if="catalogError" class="od-gp-empty" @click="ensureCatalog(true)">加载失败，点此重试</view>
            <view v-else-if="!bindFilteredProds.length" class="od-gp-empty">当前分类下暂无商品</view>
            <view
              v-for="pr in bindFilteredProds"
              :key="'odp-' + pr.id"
              class="od-prod"
              :class="bindSelectedIds.includes(pr.id) ? 'od-prod-on' : ''"
              :data-qa="'out-dept-prod-' + pr.id"
              @click="toggleBindProd(pr.id)"
            >
              <view class="od-chk" :class="bindSelectedIds.includes(pr.id) ? 'od-chk-on' : ''">
                <text v-if="bindSelectedIds.includes(pr.id)" class="od-chk-mark">✓</text>
              </view>
              <view class="od-prod-mid">
                <text class="od-prod-n">{{ pr.name }}</text>
                <view class="od-prod-tags">
                  <text v-if="catNameMap[pr.categoryId]" class="od-prod-cat">{{ catNameMap[pr.categoryId] }}</text>
                  <text v-if="pr.status === 2" class="od-prod-off">已下架</text>
                  <text v-if="otherDeptLabel(pr)" class="od-prod-move">原：{{ otherDeptLabel(pr) }}</text>
                </view>
              </view>
            </view>
          </scroll-view>
        </view>

        <view class="od-sh-foot od-foot-row">
          <view class="od-cancel-btn" @click="bindOpen = false">取消</view>
          <view class="od-add-btn od-flex1" data-qa="out-dept-bind-save" @click="onSaveBind">{{ saving ? '保存中…' : ('保存关联（' + bindSelectedIds.length + ' 款）') }}</view>
        </view>
      </view>
    </view>

    <!-- 删除确认弹层 -->
    <view v-if="deleteTarget" class="od-cfm-mask" @click="deleteTarget = null">
      <view class="od-cfm-card" @click.stop>
        <text class="od-cfm-title">删除出品部门</text>
        <text class="od-cfm-desc">确认删除「{{ deleteTarget.name }}」吗？{{ (deleteTarget.productCount || 0) > 0 ? ('其关联的 ' + deleteTarget.productCount + ' 款商品将自动解除归属，不会删除商品本身。') : '删除后不可恢复。' }}</text>
        <view class="od-cfm-acts">
          <view class="od-cancel-btn od-flex1" @click="deleteTarget = null">取消</view>
          <view class="od-add-btn od-flex1" data-qa="out-dept-del-confirm" @click="confirmDelete">{{ saving ? '删除中…' : '确认删除' }}</view>
        </view>
      </view>
    </view>
  </view>
</template>

<style scoped>
.od-page { display: flex; flex-direction: column; width: 100%; height: 100vh; background: #060609; color: #F3F4F8; overflow: hidden; }
.od-mono { font-variant-numeric: tabular-nums; font-family: "Outfit", -apple-system, BlinkMacSystemFont, "PingFang SC", sans-serif; }
.od-head { display: flex; align-items: center; justify-content: space-between; padding: 14px 16px 10px; border-bottom: 1px solid rgba(255,255,255,0.07); flex-shrink: 0; }
.od-head-l { display: flex; align-items: center; gap: 10px; }
.od-back { width: 32px; height: 32px; border-radius: 999px; background: #14151D; border: 1px solid rgba(255,255,255,0.1); display: flex; align-items: center; justify-content: center; font-size: 18px; color: #CFD6E6; }
.od-title-wrap { display: flex; flex-direction: column; }
.od-title { font-size: 15px; font-weight: 600; color: #F3F4F8; }
.od-sub { font-size: 10.5px; color: #8E93A4; margin-top: 1px; }

.od-tip { padding: 8px 16px; background: #0B0B10; border-bottom: 1px solid rgba(255,255,255,0.06); flex-shrink: 0; display: flex; flex-direction: column; gap: 4px; }
.od-tip-t { font-size: 11px; color: #8E93A4; line-height: 1.45; }
.od-tip-err { font-size: 11px; color: #FF8DA3; line-height: 1.4; }

.od-scroll { flex: 1; width: 100%; }
.od-list { padding: 12px 16px 24px; display: flex; flex-direction: column; gap: 10px; }
.od-empty { padding: 52px 20px; display: flex; flex-direction: column; align-items: center; gap: 6px; text-align: center; }
.od-empty-t { font-size: 13px; color: #CFD6E6; font-weight: 500; }
.od-empty-s { font-size: 11px; color: #6E7487; line-height: 1.5; }

.od-card { background: #0F0F14; border: 1px solid rgba(255,255,255,0.08); border-radius: 14px; padding: 12px; display: flex; flex-direction: column; gap: 8px; }
.od-card-off { opacity: 0.65; }
.od-card-top { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.od-card-l { display: flex; align-items: center; gap: 8px; min-width: 0; }
.od-name { font-size: 14.5px; font-weight: 600; color: #F3F4F8; }
.od-status { font-size: 10px; padding: 1px 7px; border-radius: 999px; }
.od-status-on { background: rgba(207,214,230,0.12); color: #CFD6E6; }
.od-status-off { background: rgba(196,37,61,0.16); color: #FF8DA3; }
.od-cnt { font-size: 11.5px; color: #CFD6E6; flex-shrink: 0; }

.od-chips { display: flex; flex-wrap: wrap; gap: 5px; }
.od-chip { font-size: 10.5px; color: #B4BACB; padding: 2px 8px; border-radius: 999px; background: rgba(255,255,255,0.05); border: 1px solid rgba(255,255,255,0.06); }
.od-chip-more { color: #E5E8F0; background: rgba(207,214,230,0.12); }
.od-none-prod { font-size: 11px; color: #6E7487; }

.od-actions { display: flex; align-items: center; justify-content: space-between; gap: 8px; padding-top: 8px; border-top: 1px solid rgba(255,255,255,0.05); }
.od-sort { font-size: 10.5px; color: #7C8296; }
.od-act-group { display: flex; gap: 7px; }
.od-act-btn { font-size: 11px; color: #CFD6E6; padding: 4px 10px; border-radius: 999px; background: rgba(255,255,255,0.06); border: 1px solid rgba(255,255,255,0.08); }
.od-act-bind { background: rgba(207,214,230,0.16); color: #F3F4F8; border-color: rgba(207,214,230,0.28); font-weight: 500; }
.od-act-del { color: #FF8DA3; border-color: rgba(196,37,61,0.25); background: rgba(196,37,61,0.1); }

.od-foot { padding: 10px 16px; padding-bottom: max(14px, env(safe-area-inset-bottom)); background: #0B0B10; border-top: 1px solid rgba(255,255,255,0.08); flex-shrink: 0; }
.od-add-btn { height: 42px; border-radius: 999px; background: linear-gradient(135deg, #C4253D, #8C1327); color: #F8FAFC; font-size: 13.5px; font-weight: 600; display: flex; align-items: center; justify-content: center; }
.od-cancel-btn { height: 42px; padding: 0 18px; border-radius: 999px; background: #14151D; border: 1px solid rgba(255,255,255,0.12); color: #CFD6E6; font-size: 13px; display: flex; align-items: center; justify-content: center; }
.od-flex1 { flex: 1; }
.od-foot-row { display: flex; gap: 10px; align-items: center; }

.od-mask { position: fixed; inset: 0; z-index: 50; background: rgba(0,0,0,0.78); display: flex; align-items: flex-end; }
.od-sheet { width: 100%; background: #0F0F14; border-top: 1px solid rgba(255,255,255,0.12); border-radius: 20px 20px 0 0; display: flex; flex-direction: column; overflow: hidden; }
.od-sheet-tall { height: 84vh; }
.od-sh-head { display: flex; align-items: center; justify-content: space-between; padding: 14px 16px; border-bottom: 1px solid rgba(255,255,255,0.08); flex-shrink: 0; }
.od-sh-title { font-size: 14.5px; font-weight: 600; color: #F3F4F8; }
.od-sh-close { font-size: 12px; color: #8E93A4; padding: 4px 10px; border-radius: 999px; background: rgba(255,255,255,0.06); }
.od-sh-body { padding: 14px 16px; display: flex; flex-direction: column; gap: 12px; }
.od-sh-foot { padding: 10px 16px; padding-bottom: max(16px, env(safe-area-inset-bottom)); border-top: 1px solid rgba(255,255,255,0.07); background: #0B0B10; flex-shrink: 0; }

.od-field { display: flex; flex-direction: column; gap: 5px; }
.od-label { font-size: 11px; color: #8E93A4; }
.od-input { height: 38px; padding: 0 12px; border-radius: 10px; background: #08080D; border: 1px solid rgba(255,255,255,0.1); font-size: 13px; color: #F3F4F8; }
.od-sw-row { display: flex; align-items: center; justify-content: space-between; gap: 10px; padding: 6px 0; }
.od-sw-info { display: flex; flex-direction: column; gap: 2px; flex: 1; }
.od-sw-t { font-size: 13px; color: #E5E8F0; }
.od-sw-d { font-size: 10.5px; color: #7C8296; }
.od-tog { width: 42px; height: 24px; border-radius: 999px; background: rgba(255,255,255,0.12); padding: 2px; box-sizing: border-box; display: flex; align-items: center; flex-shrink: 0; }
.od-tog-on { background: #C4253D; justify-content: flex-end; }
.od-knob { width: 20px; height: 20px; border-radius: 999px; background: #F3F4F8; }

.od-bind-bar { display: flex; align-items: center; gap: 8px; padding: 10px 14px; border-bottom: 1px solid rgba(255,255,255,0.06); flex-shrink: 0; }
.od-search { flex: 1; height: 34px; padding: 0 12px; border-radius: 10px; background: #08080D; border: 1px solid rgba(255,255,255,0.1); font-size: 12px; color: #F3F4F8; }
.od-mini-btn { height: 34px; padding: 0 10px; border-radius: 10px; background: rgba(255,255,255,0.06); border: 1px solid rgba(255,255,255,0.09); color: #CFD6E6; font-size: 11px; display: flex; align-items: center; justify-content: center; flex-shrink: 0; }

.od-split { flex: 1; min-height: 0; display: flex; overflow: hidden; }
.od-cats { width: 96px; flex-shrink: 0; background: #0A0A0F; border-right: 1px solid rgba(255,255,255,0.07); }
.od-cat { padding: 11px 8px; display: flex; align-items: center; justify-content: space-between; gap: 4px; border-left: 2px solid transparent; }
.od-cat-on { background: #14151E; border-left-color: #C4253D; }
.od-cat-n { font-size: 11.5px; color: #9DA4B8; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.od-cat-on .od-cat-n { color: #F3F4F8; font-weight: 600; }
.od-cat-cnt { font-size: 9.5px; padding: 1px 5px; border-radius: 999px; background: rgba(196,37,61,0.22); color: #FF8DA3; flex-shrink: 0; }

.od-prods { flex: 1; background: #08080D; padding: 8px 10px; box-sizing: border-box; }
.od-gp-empty { padding: 40px 12px; text-align: center; font-size: 12px; color: #6E7487; }
.od-prod { display: flex; align-items: center; gap: 9px; padding: 10px; margin-bottom: 6px; border-radius: 11px; background: #0F0F14; border: 1px solid rgba(255,255,255,0.06); }
.od-prod-on { border-color: rgba(196,37,61,0.5); background: rgba(196,37,61,0.08); }
.od-chk { width: 18px; height: 18px; border-radius: 5px; border: 1px solid rgba(255,255,255,0.22); display: flex; align-items: center; justify-content: center; flex-shrink: 0; }
.od-chk-on { background: #C4253D; border-color: #C4253D; }
.od-chk-mark { font-size: 11px; color: #FFFFFF; font-weight: 700; }
.od-prod-mid { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 3px; }
.od-prod-n { font-size: 12.5px; color: #F3F4F8; font-weight: 500; }
.od-prod-tags { display: flex; flex-wrap: wrap; gap: 4px; }
.od-prod-cat { font-size: 9.5px; color: #8E93A4; padding: 1px 5px; border-radius: 5px; background: rgba(255,255,255,0.05); }
.od-prod-off { font-size: 9.5px; color: #8E93A4; padding: 1px 5px; border-radius: 5px; background: rgba(255,255,255,0.08); }
.od-prod-move { font-size: 9.5px; color: #FF8DA3; padding: 1px 6px; border-radius: 5px; background: rgba(196,37,61,0.16); }

.od-cfm-mask { position: fixed; inset: 0; z-index: 60; background: rgba(0,0,0,0.8); display: flex; align-items: center; justify-content: center; padding: 24px; }
.od-cfm-card { width: 100%; max-width: 320px; background: #101018; border: 1px solid rgba(255,255,255,0.12); border-radius: 18px; padding: 18px; display: flex; flex-direction: column; gap: 12px; }
.od-cfm-title { font-size: 15px; font-weight: 600; color: #F3F4F8; }
.od-cfm-desc { font-size: 12px; color: #9DA4B8; line-height: 1.5; }
.od-cfm-acts { display: flex; gap: 10px; margin-top: 4px; }
</style>
