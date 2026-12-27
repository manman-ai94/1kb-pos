<script setup lang="ts">
defineOptions({ options: { virtualHost: true } })
// sub-shop 独立分包专属弹窗宿主：仅渲染 10 个后台管店/会员弹层（与主包 OverlayHost.vue 集合 100% 互斥，全量按实体主键设 :key 防表单串数据）
import { computed } from 'vue'
import { ui } from '../v62/core'
import ShopStaffSheet from './overlays/ShopStaffSheet.vue'
import ShopDrinkSheet from './overlays/ShopDrinkSheet.vue'
import ShopTableSheet from './overlays/ShopTableSheet.vue'
import ShopTierSheet from './overlays/ShopTierSheet.vue'
import ShopCouponSheet from './overlays/ShopCouponSheet.vue'
import ShopSpecialSheet from './overlays/ShopSpecialSheet.vue'
import ShopTablePosterSheet from './overlays/ShopTablePosterSheet.vue'
import ShopOpenGiftSheet from './overlays/ShopOpenGiftSheet.vue'
import MemberIssueCouponModal from './overlays/MemberIssueCouponModal.vue'
import MemberTxnModal from './overlays/MemberTxnModal.vue'

defineProps<{ active: boolean }>()
const o = computed(() => (ui as any).overlay)
const p = computed<any>(() => (o.value && o.value.props) || {})
</script>

<template>
  <template v-if="active && o">
    <ShopStaffSheet v-if="o.name === 'ShopStaffSheet'" :key="String(p.mode || '') + '-' + String(p.staffId || 0)" v-bind="p" />
    <ShopDrinkSheet v-else-if="o.name === 'ShopDrinkSheet'" :key="String(p.drinkId || 0) + '-' + String(p.productType || 0)" v-bind="p" />
    <ShopTableSheet v-else-if="o.name === 'ShopTableSheet'" :key="String(p.mode || '') + '-' + String(p.tableId || 0)" v-bind="p" />
    <ShopTierSheet v-else-if="o.name === 'ShopTierSheet'" :key="String(p.idx == null ? -1 : p.idx)" v-bind="p" />
    <ShopCouponSheet v-else-if="o.name === 'ShopCouponSheet'" :key="String(p.tplId || 0) + '-' + String(p.defaultType || 1)" v-bind="p" />
    <ShopSpecialSheet v-else-if="o.name === 'ShopSpecialSheet'" :key="String(p.productId || 0)" v-bind="p" />
    <ShopTablePosterSheet v-else-if="o.name === 'ShopTablePosterSheet'" :key="String(p.tableId || 0)" v-bind="p" />
    <ShopOpenGiftSheet v-else-if="o.name === 'ShopOpenGiftSheet'" :key="'og-' + String(p._seq || 0)" v-bind="p" />
    <MemberIssueCouponModal v-else-if="o.name === 'MemberIssueCouponModal'" :key="String((p.card && p.card.id) || 0)" v-bind="p" />
    <MemberTxnModal v-else-if="o.name === 'MemberTxnModal'" :key="'c' + String(p.cardId || 0) + '-m' + String(p.memberId || 0)" v-bind="p" />
  </template>
</template>
