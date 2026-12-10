<!--
  店铺后台 · 桌台：照定稿做。左边是桌台格子，右边是选中那张桌的桌码和资料。
  店主和岗位开了"后台管理"的人能加区域、加桌台、批量加、编辑、启用停用；平台进店只能看（桌码照样能下载）。
-->
<script setup lang="ts">
import { computed, inject, onMounted, reactive, ref, watch, type Ref } from 'vue'
import QRCode from 'qrcode'
import * as BarApi from '@/api/bar'
import { canEdit as canEditOn } from '../guard'
import ShopSheet from '../components/ShopSheet.vue'

defineOptions({ name: 'ShopTables' })

const me = inject<Ref<BarApi.Me>>('shopMe')!
/** 能改桌台：不是平台进店，而且是店主或开了"后台管理"（跟门禁同一个算法） */
const canEdit = computed(() => canEditOn(me.value, 'admin'))
const areas = ref<BarApi.Area[]>([])
const tables = ref<BarApi.Table[]>([])
const activeArea = ref(0) // 0 表示全部
const selectedId = ref(0)
const qr = ref('')

const load = async () => {
  areas.value = await BarApi.getAreaList()
  tables.value = await BarApi.getTableList()
  if (!tables.value.some((t) => t.id === selectedId.value)) selectedId.value = tables.value[0]?.id || 0
}
onMounted(load)

const areaName = (id: number) => areas.value.find((a) => a.id === id)?.name || ''
const shown = computed(() => tables.value.filter((t) => !activeArea.value || t.areaId === activeArea.value))
const selected = computed(() => tables.value.find((t) => t.id === selectedId.value))

// 桌码：一个普通网址的二维码，网址里带这张桌的随机串。客人端小程序做好之后扫它就能进到这张桌
const qrUrl = (t: BarApi.Table) => `${window.location.origin}/t/${t.qrToken}`
watch(
  selected,
  async (t) => {
    qr.value = t?.qrToken ? await QRCode.toDataURL(qrUrl(t), { margin: 1, width: 464, color: { dark: '#111111', light: '#FFFFFF' } }) : ''
  },
  { immediate: true }
)
const download = () => {
  if (!selected.value || !qr.value) return
  const a = document.createElement('a')
  a.href = qr.value
  a.download = `桌码-${selected.value.no}.png`
  a.click()
}
const toggle = async () => {
  const t = selected.value
  if (!t || !canEdit.value) return
  const next = t.status === 0 ? 1 : 0
  await BarApi.updateTableStatus(t.id!, next)
  t.status = next
}

// ---------- 新增区域 ----------
const addingArea = ref(false)
const newArea = ref('')
const saveArea = async () => {
  const name = newArea.value.trim()
  addingArea.value = false
  newArea.value = ''
  if (!name || !canEdit.value) return
  await BarApi.createArea({ name, sort: areas.value.length + 1 })
  await load()
}

// ---------- 新增、编辑、批量新增 ----------
const sheet = ref<'' | 'one' | 'batch'>('')
const open = computed({ get: () => !!sheet.value, set: (v) => !v && (sheet.value = '') })
const saving = ref(false)
const error = ref('')
const confirmDelete = ref(false)
const form = reactive({ id: 0, areaId: 0, no: '', seats: '4', prefix: '', start: '1', count: '6' })

const openOne = (t?: BarApi.Table) => {
  Object.assign(form, { id: t?.id || 0, areaId: t?.areaId || activeArea.value || areas.value[0]?.id || 0, no: t?.no || '', seats: String(t?.seats || 4) })
  error.value = ''
  confirmDelete.value = false
  sheet.value = 'one'
}
const openBatch = () => {
  Object.assign(form, { id: 0, areaId: activeArea.value || areas.value[0]?.id || 0, prefix: '', start: '1', count: '6', seats: '4' })
  error.value = ''
  sheet.value = 'batch'
}
const int = (s: string) => (/^\d+$/.test(s.trim()) ? parseInt(s, 10) : NaN)
const preview = computed(() => {
  const start = int(form.start)
  const count = int(form.count)
  if (Number.isNaN(start) || Number.isNaN(count) || count < 1) return ''
  const p = form.prefix.trim()
  return count === 1 ? `${p}${start}` : `${p}${start} 到 ${p}${start + count - 1}`
})
const save = async () => {
  error.value = ''
  if (!form.areaId) return (error.value = '请先建一个区域')
  const seats = int(form.seats)
  if (Number.isNaN(seats) || seats < 1 || seats > 99) return (error.value = '座位数填 1 到 99')
  saving.value = true
  try {
    try {
      if (sheet.value === 'batch') {
        const start = int(form.start)
        const count = int(form.count)
        if (Number.isNaN(start)) return (error.value = '起始号填数字')
        if (Number.isNaN(count) || count < 1 || count > 100) return (error.value = '数量填 1 到 100')
        await BarApi.createTableBatch({ areaId: form.areaId, prefix: form.prefix.trim(), start, count, seats })
      } else {
        if (!form.no.trim()) return (error.value = '请填桌号')
        const data = { areaId: form.areaId, no: form.no.trim(), seats, status: selected.value && form.id ? selected.value.status : 0 }
        if (form.id) await BarApi.updateTable({ ...data, id: form.id, sort: selected.value?.sort })
        else selectedId.value = await BarApi.createTable(data)
      }
    } catch (e) {
      // 后端的错（桌号重了、区域不在了……）写在面板里，不弹提示（收尾时改）
      error.value = BarApi.errorText(e, '保存失败')
      return
    }
    sheet.value = ''
    await load()
  } finally {
    saving.value = false
  }
}
const remove = async () => {
  if (!confirmDelete.value) return (confirmDelete.value = true)
  error.value = ''
  try {
    await BarApi.deleteTable(form.id)
  } catch (e) {
    // 删不了（这张桌上有单……）写在面板里
    confirmDelete.value = false
    error.value = BarApi.errorText(e, '删除失败')
    return
  }
  sheet.value = ''
  await load()
}
</script>

<template>
  <div class="with-aside">
    <div class="head">
      <span class="head-title">桌台</span>
      <span class="mute">{{ tables.length }} 桌 · {{ areas.length }} 个区域</span>
      <span v-if="canEdit" class="head-right">
        <button type="button" class="btn btn-ghost tap" @click="openBatch">批量新增</button>
        <button type="button" class="btn btn-silver tap" @click="openOne()">新增桌台</button>
      </span>
    </div>

    <div class="chips">
      <a class="chip tap" :class="{ 'is-on': activeArea === 0 }" @click="activeArea = 0">全部 {{ tables.length }}</a>
      <a v-for="a in areas" :key="a.id" class="chip tap" :class="{ 'is-on': activeArea === a.id }" @click="activeArea = a.id">{{ a.name }} {{ a.tableCount }}</a>
      <template v-if="canEdit">
        <input v-if="addingArea" v-model="newArea" class="chip-input" placeholder="区域名" maxlength="32" autofocus @keyup.enter="saveArea" @blur="saveArea" />
        <a v-else class="chip tap" aria-label="新增区域" @click="addingArea = true">＋</a>
      </template>
    </div>

    <div class="grid">
      <a v-for="t in shown" :key="t.id" class="tcard card tap" :class="{ 'is-sel': t.id === selectedId, 'is-off': t.status === 1 }" @click="selectedId = t.id!">
        <span style="display: flex; align-items: center">
          <span class="serif tno">{{ t.no }}</span>
          <svg aria-hidden="true" style="margin-left: auto" width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="#85858C" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round"><path d="M4 4h6v6H4zM14 4h6v6h-6zM4 14h6v6H4zM14 14h2v2h-2zM18 18h2v2h-2zM18 14h2M14 18h2" /></svg>
        </span>
        <span class="txt2" style="margin-top: 6px; font-size: 13px">{{ areaName(t.areaId) }} · {{ t.seats }} 人</span>
        <span class="state" style="margin-top: auto"><span class="dot" :class="t.status === 0 ? 'green' : ''"></span>{{ t.status === 0 ? '启用中' : '已停用' }}</span>
      </a>
    </div>
    <div v-if="!shown.length" class="empty">暂无桌台</div>
  </div>

  <aside v-if="selected" class="aside card">
    <div style="display: flex; align-items: baseline; gap: 12px">
      <span class="serif" style="font-size: 34px; font-weight: 600; color: #fff">{{ selected.no }}</span>
      <span class="mute">{{ areaName(selected.areaId) }} · {{ selected.seats }} 人</span>
    </div>
    <div class="qr"><img v-if="qr" :src="qr" :alt="`${selected.no} 的桌码`" /></div>
    <div class="mute" style="margin-top: 12px; text-align: center; font-size: 13px">顾客微信扫码点单</div>
    <div style="margin-top: 14px">
      <div class="frow"><span>桌号</span><span>{{ selected.no }}</span></div>
      <div class="frow"><span>区域</span><span>{{ areaName(selected.areaId) }}</span></div>
      <div class="frow"><span>座位数</span><span>{{ selected.seats }}</span></div>
    </div>
    <div class="aside-foot">
      <template v-if="canEdit">
        <button type="button" class="btn btn-ghost tap" @click="toggle">{{ selected.status === 0 ? '停用' : '启用' }}</button>
        <button type="button" class="btn btn-ghost tap" @click="openOne(selected)">编辑</button>
      </template>
      <button type="button" class="btn btn-ghost tap" style="flex: 1" @click="download">下载桌码</button>
    </div>
  </aside>

  <ShopSheet v-model="open" :title="sheet === 'batch' ? '批量新增' : form.id ? '编辑桌台' : '新增桌台'" :sub="sheet === 'batch' ? preview : ''">
    <label class="field"
      ><span>区域</span>
      <select v-model="form.areaId">
        <option v-for="a in areas" :key="a.id" :value="a.id">{{ a.name }}</option>
      </select>
    </label>
    <template v-if="sheet === 'batch'">
      <div class="row2">
        <label class="field"><span>前缀</span><input v-model="form.prefix" maxlength="8" placeholder="A" /></label>
        <label class="field"><span>起始号</span><input v-model="form.start" inputmode="numeric" /></label>
      </div>
      <div class="row2">
        <label class="field"><span>数量</span><input v-model="form.count" inputmode="numeric" /></label>
        <label class="field"><span>座位数</span><input v-model="form.seats" inputmode="numeric" /></label>
      </div>
    </template>
    <div v-else class="row2">
      <label class="field"><span>桌号</span><input v-model="form.no" maxlength="16" placeholder="A3" /></label>
      <label class="field"><span>座位数</span><input v-model="form.seats" inputmode="numeric" /></label>
    </div>
    <div v-if="error" class="err">{{ error }}</div>
    <template #foot>
      <button v-if="sheet === 'one' && form.id" type="button" class="btn btn-ghost btn-danger tap" @click="remove">{{ confirmDelete ? '确认删除' : '删除' }}</button>
      <button type="button" class="btn btn-silver tap" style="flex: 1" :disabled="saving" @click="save">保存</button>
    </template>
  </ShopSheet>
</template>

<style lang="scss" scoped>
.grid {
  margin-top: 16px;
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(172px, 1fr));
  gap: 12px;
}
.tcard {
  height: 150px;
  border-radius: 20px;
  padding: 16px 18px;
  display: flex;
  flex-direction: column;
  &.is-sel { box-shadow: 0 0 0 2px #f3f3f5; }
  &.is-off { opacity: 0.45; }
}
.tno { font-size: 30px; line-height: 36px; font-weight: 600; color: #fff; }
.qr {
  margin: 18px auto 0;
  width: 232px;
  height: 232px;
  flex: none;
  border-radius: 22px;
  background: #fff;
  display: flex;
  align-items: center;
  justify-content: center;
  box-shadow: 0 16px 40px rgba(0, 0, 0, 0.5);
  img { width: 200px; height: 200px; display: block; image-rendering: pixelated; }
}
</style>
