<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 0.6.6 手机管店 · 员工与岗位：照 6.3 母本 renderShopStaffView() 搬的（结构、类名、文字照母本）。只有真数据下才有。
// 跟母本不一样的地方：顶上"生成员工微信扫码入职码 / 出码"那一条不画（后端没有微信绑定、扫码入职）；
// 筛选的胶囊母本是写死的三组，这里是这家店自己的岗位；停用、重置密码都要点两下（停用是行内再点一下，重置是弹层里确认）。
import { computed, ref } from 'vue'
import { state as coreState, fmt } from '../../v62/core'
import { closeShopScreen } from '../../v62/shopBridge'
import { me } from '@/utils/session'
import { live, shopToggleStaff, loadShopMenu, shopSavePositionGiftProducts, saveShopPositionPerms } from '../shopLive'
import { openAddStaffModal, openResetStaffSheet } from '../../v62/logic/shop63'

const state = coreState as any
const shop = computed<any>(() => state.shop || {})
const all = computed<any[]>(() => shop.value.staffs || [])
const positions = computed<any[]>(() => shop.value.positions || [])
// 选中的岗位：0 是全部
const f = ref(0)
const list = computed<any[]>(() => (f.value === 0 ? all.value : all.value.filter((s: any) => s.posId === f.value)))
const activeCnt = computed(() => all.value.filter((x: any) => x.active).length)
// 点了"停用"、等着再点一下确认的那个人
const confirmId = ref(0)
function toggle(st: any) {
  if (live.busy) return
  // 停用要再点一下确认；恢复直接做
  if (st.active && confirmId.value !== st.id) { confirmId.value = st.id; return }
  confirmId.value = 0
  shopToggleStaff(st)
}

// 0.9.0 #5 按职位勾选可赠送商品（R2-P1-5：受限管理员仅能配置自己白名单子集，不可勾选全店可赠）
const giftModalPos = ref<any>(null)
const giftAllAllowed = ref<boolean>(true)
const giftSelectedIds = ref<number[]>([])
const canGrantAllGift = computed<boolean>(() => !live.on || !!me.owner || !Array.isArray(state.giftProductIds))

const menuGroups = computed(() => {
  const cats = (shop.value.cats || []) as any[]
  const myAllow = !canGrantAllGift.value && Array.isArray(state.giftProductIds) ? new Set(state.giftProductIds.map((x: any) => Number(x))) : null
  const prods = ((shop.value.products || []) as any[]).filter((p: any) => !p.off && (!myAllow || myAllow.has(Number(p.id))))
  const map: Record<number, { catId: number; catName: string; items: any[] }> = {}
  cats.forEach((c: any) => { map[c.id] = { catId: c.id, catName: c.name, items: [] } })
  prods.forEach((p: any) => {
    const cid = Number(p.catId) || 0
    if (!map[cid]) map[cid] = { catId: cid, catName: p.cat || '其他', items: [] }
    map[cid].items.push(p)
  })
  return Object.values(map).filter((g) => g.items.length > 0)
})

function giftScopeLabel(p: any): string {
  if (!p) return ''
  if (!p.canGift) return '未开赠酒权'
  if (p.giftProductIds == null) return '全店可赠'
  return `限 ${p.giftProductIds.length} 款可赠`
}

async function openPosGiftModal(p: any) {
  if (!p) return
  if (!shop.value.menuReady) await loadShopMenu()
  giftModalPos.value = p
  if (Array.isArray(p.giftProductIds) || !canGrantAllGift.value) {
    giftAllAllowed.value = false
    giftSelectedIds.value = Array.isArray(p.giftProductIds) ? p.giftProductIds.map((x: any) => Number(x)).filter((n: number) => n > 0) : []
  } else {
    giftAllAllowed.value = true
    giftSelectedIds.value = []
  }
}

function toggleGiftPid(pid: number) {
  const id = Number(pid)
  const idx = giftSelectedIds.value.indexOf(id)
  if (idx >= 0) giftSelectedIds.value = giftSelectedIds.value.filter((x) => x !== id)
  else giftSelectedIds.value = [...giftSelectedIds.value, id]
}

function isCatAllPicked(g: { items: any[] }): boolean {
  return g.items.length > 0 && g.items.every((p: any) => giftSelectedIds.value.includes(Number(p.id)))
}

function toggleGiftCat(g: { items: any[] }) {
  const ids = g.items.map((p: any) => Number(p.id))
  if (isCatAllPicked(g)) {
    const drop = new Set(ids)
    giftSelectedIds.value = giftSelectedIds.value.filter((x) => !drop.has(x))
  } else {
    const set = new Set([...giftSelectedIds.value, ...ids])
    giftSelectedIds.value = Array.from(set)
  }
}

async function savePosGiftProducts() {
  const p = giftModalPos.value
  if (!p) return
  const payload = giftAllAllowed.value ? null : giftSelectedIds.value
  const ok = await shopSavePositionGiftProducts(p.id, payload)
  if (ok) giftModalPos.value = null
}

// 0.9.5 #9 / 1.0.4 #3 (2A) 手机端岗位权限开关（含「存酒免审直入柜」「存酒入库审批」等 11 项开关，保存即刻生效）
const PERM_ITEMS = [
  { key: 'canCash', label: '可收现金 / 会员', desc: '关闭后结账遇现金须推给吧台收现金（可测无现金权流程）', qa: 'shop-pos-perm-cash' },
  { key: 'canStoreWineDirect', label: '存酒免审直入柜', desc: '关闭后该岗位员工存酒须进「管理审批 → 存酒」审核通过才入柜', qa: 'shop-pos-perm-wine-direct' },
  { key: 'canAuditWine', label: '存酒入库审批', desc: '允许在「管理审批 → 存酒」中通过或驳回他人提交的存酒入库', qa: 'shop-pos-perm-wine-audit' },
  { key: 'canViewAllWine', label: '查看全部存酒订单', desc: '关闭后该岗位在存酒页仅能输入手机号/后4位精确查询，不可浏览全店存酒', qa: 'shop-pos-perm-wine-viewall' },
  { key: 'canVoid', label: '直接退品', desc: '关闭后退品须挂「审」走管理审批', qa: 'shop-pos-perm-void' },
  { key: 'canRefund', label: '原路退款 / 撤充', desc: '配合退品权可直接原路退款，亦可撤销充值', qa: 'shop-pos-perm-refund' },
  { key: 'canGift', label: '赠酒权限', desc: '允许桌台改赠与赠送点单', qa: 'shop-pos-perm-gift' },
  { key: 'canShift', label: '交班盲盘', desc: '允许发起当班现金盲盘交班', qa: 'shop-pos-perm-shift' },
  { key: 'canSeeSales', label: '看营业数据', desc: '允许查看看板与营业统计', qa: 'shop-pos-perm-sales' },
  { key: 'canSeeBooks', label: '看账本与提成', desc: '允许查看支出、利润与全店提成明细', qa: 'shop-pos-perm-books' },
  { key: 'canPromo', label: '建优惠', desc: '允许新建、修改、停用预设优惠（打折由最低折扣控制）', qa: 'shop-pos-perm-promo' },
  { key: 'canAdmin', label: '门店后台管理', desc: '允许维护酒单、桌台、员工与门店规则', qa: 'shop-pos-perm-admin' },
] as const
const permModalPos = ref<any>(null)
const permDraft = ref<Record<string, boolean>>({})
const permSaving = ref<boolean>(false)

function openPosPermModal(p: any) {
  if (!p) return
  permModalPos.value = p
  const d: Record<string, boolean> = {}
  PERM_ITEMS.forEach((it) => { d[it.key] = !!p[it.key] })
  permDraft.value = d
}

function togglePermFlag(k: string) {
  if (!permModalPos.value || !permModalPos.value.editable) return
  permDraft.value = { ...permDraft.value, [k]: !permDraft.value[k] }
}

async function commitPosPerms() {
  const p = permModalPos.value
  if (!p || permSaving.value || !p.editable) return
  permSaving.value = true
  try {
    const ok = await saveShopPositionPerms(p.id, { ...permDraft.value })
    if (ok) permModalPos.value = null
  } finally {
    permSaving.value = false
  }
}
</script>

<template>
  <view v-if="live.on" class="flex-1 flex flex-col overflow-hidden fade-in" data-qa="shop-staff-view">
    <view class="k63-sub-head">
      <view class="flex items-center gap-2 min-w-0">
        <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs shrink-0 text-center" data-qa="shop-back" @click="closeShopScreen()">‹</view>
        <view class="min-w-0">
          <view class="text-sm font-semibold text-[#F4F6FA] truncate">员工与岗位</view>
          <view class="text-[10px] text-[#8E95A8]">{{ activeCnt }} 人在职 · 停用不占名额</view>
        </view>
      </view>
    </view>

    <view class="k63-sm-action-bar">
      <view class="k63-sm-chip-row no-scrollbar">
        <view class="k63-sm-chip" :class="f === 0 ? 'k63-sm-chip-on' : ''" data-qa="shop-staff-filter-all" @click="f = 0; confirmId = 0">全部 {{ all.length }}</view>
        <view v-for="p in positions" :key="p.id" class="k63-sm-chip" :class="f === p.id ? 'k63-sm-chip-on' : ''" :data-qa="'shop-staff-filter-' + p.id" @click="f = p.id; confirmId = 0">{{ p.name }}</view>
      </view>
      <view class="k63-sm-add-btn" data-qa="shop-staff-add" @click="openAddStaffModal()">+ 招员工</view>
    </view>

    <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar">
      <view class="px-[18px] pb-6 space-y-2.5">
        <!-- 0.9.5 #9 岗位权限开关配置（含可收现金/会员） -->
        <view v-if="positions.length" class="k63-sm-card space-y-2" data-qa="shop-pos-perm-card">
          <view class="flex items-center justify-between gap-2">
            <view class="text-[12.5px] font-semibold text-[#F4F6FA]">岗位权限开关</view>
            <text class="text-[10px] text-[#7D8498]">点岗位开关现金/退品/退款等权限</text>
          </view>
          <view class="flex items-center gap-1.5 flex-wrap">
            <view
              v-for="p in positions"
              :key="'pp-' + p.id"
              class="px-2.5 py-1.5 rounded-lg bg-white/[0.04] border border-white/[0.08] flex items-center gap-1.5"
              :data-qa="'shop-pos-perm-btn-' + p.id"
              @click="openPosPermModal(p)"
            >
              <text class="text-[11.5px] font-medium text-[#E5E8F0]">{{ p.name }}</text>
              <text class="text-[10px]" :class="p.canCash ? 'text-[#CFD6E6]' : 'text-[#E06478]'">{{ p.canCash ? '可收现' : '仅扫码' }}</text>
              <text v-if="p.canStoreWineDirect === false" class="text-[10px] text-[#E06478]">存酒需审</text>
              <text v-if="p.canViewAllWine === false" class="text-[10px] text-[#E06478]">限号查酒</text>
            </view>
          </view>
        </view>

        <!-- 0.9.0 #5 按职位设置可赠送商品白名单 -->
        <view v-if="positions.length" class="k63-sm-card space-y-2" data-qa="shop-pos-gift-card">
          <view class="flex items-center justify-between gap-2">
            <view class="text-[12.5px] font-semibold text-[#F4F6FA]">职位可赠送商品配置</view>
            <text class="text-[10px] text-[#7D8498]">点职位勾选允许赠送的酒水</text>
          </view>
          <view class="flex items-center gap-1.5 flex-wrap">
            <view
              v-for="p in positions"
              :key="'pg-' + p.id"
              class="px-2.5 py-1.5 rounded-lg bg-white/[0.04] border border-white/[0.08] flex items-center gap-1.5"
              :data-qa="'shop-pos-gift-btn-' + p.id"
              @click="openPosGiftModal(p)"
            >
              <text class="text-[11.5px] font-medium text-[#E5E8F0]">{{ p.name }}</text>
              <text class="text-[10px]" :class="p.giftProductIds != null ? 'text-[#E06478]' : 'text-[#8E95A8]'">{{ giftScopeLabel(p) }}</text>
            </view>
          </view>
        </view>

        <view v-for="st in list" :key="st.id" class="k63-sm-card space-y-2.5" :class="st.active ? '' : 'k63-sm-card-off'" :data-qa="'shop-staff-' + st.id">
          <view class="flex items-center justify-between gap-2">
            <view class="flex items-center gap-2.5 min-w-0">
              <view class="k63-sm-av" :class="st.owner ? 'k63-sm-av-boss' : ''">{{ st.name.slice(-1) }}</view>
              <view class="min-w-0">
                <view class="flex items-center gap-1.5">
                  <text class="text-[13.5px] font-semibold text-[#F4F6FA] truncate">{{ st.name }}</text>
                  <text v-if="st.role" class="k63-sm-perm">{{ st.role }}</text>
                  <text v-if="!st.active" class="k63-sm-perm k63-sm-perm-red">已停用</text>
                </view>
                <view class="text-[10px] text-[#7D8498] font-mono-num mt-0.5">账号 {{ st.account }}{{ st.phone ? ' · ' + st.phone : '' }}</view>
              </view>
            </view>
            <text v-if="st.owner" class="text-[10px] text-[#63697B]">最高权限</text>
            <view v-else-if="st.editable" class="k63-sm-soldout-btn" :class="st.active && confirmId !== st.id ? 'k63-sm-soldout-off' : 'k63-sm-soldout-on'" :data-qa="'shop-staff-toggle-' + st.id" @click="toggle(st)">{{ st.active ? (confirmId === st.id ? '确认停用' : '停用') : '恢复' }}</view>
          </view>
          <view class="flex items-center justify-between gap-2 pt-2 border-t border-white/[0.06]">
            <view class="flex items-center gap-1.5 flex-wrap">
              <template v-if="st.hasPos">
                <text v-if="st.canCash" class="k63-sm-perm k63-sm-perm-amber">可收现金/会员</text>
                <text v-else class="k63-sm-perm">仅扫码买单</text>
                <text v-if="st.canBooks" class="k63-sm-perm">看营业账本</text>
                <text v-if="st.canRefund" class="k63-sm-perm k63-sm-perm-red">退单/撤充</text>
              </template>
            </view>
            <text v-if="!st.owner && st.editable" class="text-[10.5px] text-[#9DA4B8] shrink-0" :data-qa="'shop-staff-reset-' + st.id" @click="openResetStaffSheet(st)">重置密码</text>
          </view>
        </view>
      </view>
    </scroll-view>

    <!-- 0.9.5 #9 岗位权限开关抽屉 -->
    <view v-if="permModalPos" class="k63-staff-mask">
      <view class="absolute inset-0 bg-black/80" @click="permModalPos = null"></view>
      <view class="relative z-10 w-full sheet-up k63-td-sheet k63-td-tall flex flex-col overflow-hidden" data-qa="shop-pos-perm-sheet">
        <view class="k63-td-head flex items-center gap-2.5 pt-3">
          <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center shrink-0" @click="permModalPos = null">‹</view>
          <view class="flex-1 min-w-0">
            <view class="text-sm font-semibold text-[#F4F6FA] truncate">{{ permModalPos.name }} · 权限开关</view>
            <view class="text-[10px] text-[#8E95A8]">{{ permModalPos.editable ? '保存后立即生效，不改动已配的可赠送商品清单' : '当前账号不可修改此岗位权限（只读）' }}</view>
          </view>
        </view>
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="min-height:0;">
          <view class="px-4 py-3 space-y-2">
            <view
              v-for="item in PERM_ITEMS"
              :key="item.key"
              class="px-3.5 py-2.5 rounded-2xl bg-white/[0.03] border border-white/[0.07] flex items-center justify-between gap-3"
              :data-qa="item.qa"
              @click="togglePermFlag(item.key)"
            >
              <view class="min-w-0 flex-1">
                <view class="text-xs font-medium text-[#F4F6FA]">{{ item.label }}</view>
                <view class="text-[10px] text-[#7D8498] mt-0.5">{{ item.desc }}</view>
              </view>
              <view
                class="px-3 py-1 rounded-full text-[11px] font-medium shrink-0 text-center"
                :class="permDraft[item.key] ? 'btn-silver' : 'btn-dark text-[#7D8498]'"
              >{{ permDraft[item.key] ? '已开启' : '已关闭' }}</view>
            </view>
          </view>
        </scroll-view>
        <view class="px-4 pt-3 pb-6 border-t border-white/[0.06] shrink-0 k64-safe-b">
          <view
            v-if="permModalPos.editable"
            class="as-btn w-full py-3 rounded-full btn-vapor text-xs font-semibold text-center"
            data-qa="shop-pos-perm-save"
            @click="commitPosPerms()"
          >{{ permSaving ? '保存中…' : '保存权限并立即生效' }}</view>
          <view v-else class="as-btn w-full py-3 rounded-full btn-dark text-xs text-center" @click="permModalPos = null">关闭</view>
        </view>
      </view>
    </view>

    <!-- 0.9.0 #5 职位可赠送商品配置弹窗 -->
    <view v-if="giftModalPos" class="k63-staff-mask">
      <view class="absolute inset-0 bg-black/80" @click="giftModalPos = null"></view>
      <view class="relative z-10 w-full sheet-up k63-td-sheet k63-td-tall flex flex-col overflow-hidden" data-qa="shop-pos-gift-modal">
        <view class="k63-td-head flex items-center gap-2.5 pt-3">
          <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center shrink-0" @click="giftModalPos = null">‹</view>
          <view class="flex-1 min-w-0">
            <view class="text-sm font-semibold text-[#F4F6FA] truncate">{{ giftModalPos.name }} · 可赠送商品</view>
            <view class="text-[10px] text-[#8E95A8]">控制该岗位在「赠送点单」与「改赠」时可选的酒水</view>
          </view>
        </view>

        <view class="px-4 py-2.5 flex items-center gap-2 border-b border-white/[0.06] shrink-0">
          <view
            v-if="canGrantAllGift"
            class="flex-1 py-2 rounded-xl text-center text-xs font-medium border"
            :class="giftAllAllowed ? 'bg-white/[0.08] border-white/40 text-[#F4F6FA]' : 'bg-white/[0.03] border-white/[0.08] text-[#8E95A8]'"
            data-qa="pos-gift-mode-all"
            @click="giftAllAllowed = true"
          >全店商品可赠</view>
          <view
            class="flex-1 py-2 rounded-xl text-center text-xs font-medium border"
            :class="!giftAllAllowed ? 'bg-[#C4253D]/20 border-[#C4253D]/60 text-[#F4F6FA]' : 'bg-white/[0.03] border-white/[0.08] text-[#8E95A8]'"
            data-qa="pos-gift-mode-custom"
            @click="giftAllAllowed = false"
          >仅限指定商品（{{ giftSelectedIds.length }}）</view>
        </view>

        <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="min-height:0;">
          <view class="px-4 py-3 space-y-3">
            <view v-if="giftAllAllowed" class="p-4 rounded-2xl bg-white/[0.03] border border-white/[0.06] text-center space-y-1">
              <view class="text-xs font-medium text-[#CFD6E6]">当前设为「全店商品可赠」</view>
              <view class="text-[11px] text-[#7D8498]">该岗位人员可赠送店内全部非团购在售酒水（仍受本班赠送额度限制）</view>
            </view>
            <template v-else>
              <view v-if="!menuGroups.length" class="py-10 text-center text-xs text-[#7D8498]">暂无在售酒水</view>
              <view v-for="g in menuGroups" :key="g.catId" class="space-y-1.5">
                <view class="flex items-center justify-between py-1">
                  <text class="text-xs font-semibold text-[#CFD6E6]">{{ g.catName }}</text>
                  <text class="text-[11px] text-[#E06478]" @click="toggleGiftCat(g)">{{ isCatAllPicked(g) ? '取消本类' : '全选本类' }}</text>
                </view>
                <view class="grid grid-cols-2 gap-1.5">
                  <view
                    v-for="p in g.items"
                    :key="p.id"
                    class="px-2.5 py-2 rounded-xl border flex items-center justify-between gap-1.5"
                    :class="giftSelectedIds.includes(Number(p.id)) ? 'bg-[#C4253D]/15 border-[#C4253D]/60 text-[#F4F6FA]' : 'bg-white/[0.03] border-white/[0.07] text-[#9DA4B8]'"
                    :data-qa="'pos-gift-prod-' + p.id"
                    @click="toggleGiftPid(p.id)"
                  >
                    <view class="min-w-0 flex-1">
                      <view class="text-[11.5px] font-medium truncate">{{ p.name }}</view>
                      <view class="text-[10px] font-mono-num text-[#7D8498]">{{ fmt(p.price) }}</view>
                    </view>
                    <text class="text-xs shrink-0">{{ giftSelectedIds.includes(Number(p.id)) ? '✓' : '' }}</text>
                  </view>
                </view>
              </view>
            </template>
          </view>
        </scroll-view>

        <view class="px-4 py-3 border-t border-white/[0.08] flex items-center gap-2 shrink-0 k64-safe-b">
          <view class="as-btn flex-1 py-2.5 rounded-full btn-dark text-xs text-center" @click="giftModalPos = null">取消</view>
          <view class="as-btn flex-1 py-2.5 rounded-full btn-vapor text-xs font-semibold text-center" data-qa="pos-gift-save-btn" @click="savePosGiftProducts()">保存配置</view>
        </view>
      </view>
    </view>
  </view>
</template>
