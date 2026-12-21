<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 弹层的总开关：core.ts 的 openOverlay('名字', 参数) 开哪一块，这里就画哪一块（相当于原型的 #overlay-root）。
// 小程序不认 <component :is>，所以一块块写出来。新加弹层：在 overlays/ 里放文件，然后重新生成这个文件（见 搬运规矩.md）。
import { computed } from 'vue'
import { ui } from './core'
import AddExpenseModal from './overlays/AddExpenseModal.vue'
import AuditModal from './overlays/AuditModal.vue'
import ClosingPosterModal from './overlays/ClosingPosterModal.vue'
import CreditSignerModal from './overlays/CreditSignerModal.vue'
import CreditTabsModal from './overlays/CreditTabsModal.vue'
import CrossGiftSuccess from './overlays/CrossGiftSuccess.vue'
import CrossTableGift from './overlays/CrossTableGift.vue'
import EmptyTableSheet from './overlays/EmptyTableSheet.vue'
import ExpenseDetailModal from './overlays/ExpenseDetailModal.vue'
import FlavorRadar from './overlays/FlavorRadar.vue'
import GuestCall from './overlays/GuestCall.vue'
import GuestDrinkDetail from './overlays/GuestDrinkDetail.vue'
import GuestLocker from './overlays/GuestLocker.vue'
import GuestPayTicket from './overlays/GuestPayTicket.vue'
import GuestTableBill from './overlays/GuestTableBill.vue'
import LockerCardModal from './overlays/LockerCardModal.vue'
import NewLockerModal from './overlays/NewLockerModal.vue'
import CustomerNoteModal from './overlays/CustomerNoteModal.vue'
import BoardRangeSheet from './overlays/BoardRangeSheet.vue'
import OrderDetailModal from './overlays/OrderDetailModal.vue'
import OrderSpecModal from './overlays/OrderSpecModal.vue'
import PendingClearSheet from './overlays/PendingClearSheet.vue'
import ReservedTableSheet from './overlays/ReservedTableSheet.vue'
import ShiftCloseModal from './overlays/ShiftCloseModal.vue'
import SplitTenderModal from './overlays/SplitTenderModal.vue'
import TableActionsMenu from './overlays/TableActionsMenu.vue'
import TableDetailSheet from './overlays/TableDetailSheet.vue'
import TargetTablePicker from './overlays/TargetTablePicker.vue'
import VoidRefundPrompt from './overlays/VoidRefundPrompt.vue'
import WhiteQrPaymentModal from './overlays/WhiteQrPaymentModal.vue'
// 6.3 桌台：服务员亮码、吧台待收现金
import StaffQrPaySheet from './overlays/StaffQrPaySheet.vue'
import PendingCashSheet from './overlays/PendingCashSheet.vue'
import MemberSheet from './overlays/MemberSheet.vue'
// 6.3 老板看板的五块弹层（对账、营销业绩明细、存酒到期唤醒的列表 / 一位客人的详情 / 续期）
import V63ReconModal from './overlays/V63ReconModal.vue'
import V63TeamModal from './overlays/V63TeamModal.vue'
import LockerExpiringModal from './overlays/LockerExpiringModal.vue'
import LockerGuestDetailSheet from './overlays/LockerGuestDetailSheet.vue'
import RenewLockerModal from './overlays/RenewLockerModal.vue'
// 0.6.6 手机管店：招员工 / 重置密码、上新酒 / 改酒、改低消 / 新增桌台、充卡快捷档位
import ShopStaffSheet from './overlays/ShopStaffSheet.vue'
import ShopDrinkSheet from './overlays/ShopDrinkSheet.vue'
import ShopTableSheet from './overlays/ShopTableSheet.vue'
import ShopTierSheet from './overlays/ShopTierSheet.vue'
import ShopCouponSheet from './overlays/ShopCouponSheet.vue'
// 0.6.7：固定提成、常用签单人、开台例送、桌贴码海报
import ShopSpecialSheet from './overlays/ShopSpecialSheet.vue'
import ShopSignerSheet from './overlays/ShopSignerSheet.vue'
import ShopOpenGiftSheet from './overlays/ShopOpenGiftSheet.vue'
import ShopTablePosterSheet from './overlays/ShopTablePosterSheet.vue'
// 0.6.8：漏水体检（更多 → 老板经营账本）
import LeakCheckSheet from './overlays/LeakCheckSheet.vue'
// 0.7.2：团购扫码核销 + 复台选择弹窗；0.7.3：智能取酒弹窗
import GrouponScanModal from './overlays/GrouponScanModal.vue'
import ReopenTableModal from './overlays/ReopenTableModal.vue'
import SmartTakeWineModal from './overlays/SmartTakeWineModal.vue'
// 0.8.0 #5：手动分渠道原路退款弹窗
import ManualRefundModal from './overlays/ManualRefundModal.vue'
// 0.9.0 #9：已付款商品换品审批弹窗
import SwapItemModal from './overlays/SwapItemModal.vue'
// 1.0.1：黑曜石收工战绩卡（Canvas 2D 双模式真保存）
import ShiftPosterModal from './overlays/ShiftPosterModal.vue'
// 1.0.2 #1/#7：工作台《待清台》图形总览与一键清台弹窗
import WorkClearBoardModal from './overlays/WorkClearBoardModal.vue'
// 1.0.10 今日-10/11：会员交易多维查询 & 会员发券弹窗
import MemberIssueCouponModal from './overlays/MemberIssueCouponModal.vue'
import MemberTxnModal from './overlays/MemberTxnModal.vue'
const o = computed(() => (ui as any).overlay)
</script>

<template>
  <AddExpenseModal v-if="o && o.name === 'AddExpenseModal'" v-bind="o.props" />
  <AuditModal v-else-if="o && o.name === 'AuditModal'" v-bind="o.props" />
  <ClosingPosterModal v-else-if="o && o.name === 'ClosingPosterModal'" v-bind="o.props" />
  <CreditSignerModal v-else-if="o && o.name === 'CreditSignerModal'" v-bind="o.props" />
  <CreditTabsModal v-else-if="o && o.name === 'CreditTabsModal'" v-bind="o.props" />
  <CrossGiftSuccess v-else-if="o && o.name === 'CrossGiftSuccess'" v-bind="o.props" />
  <CrossTableGift v-else-if="o && o.name === 'CrossTableGift'" v-bind="o.props" />
  <EmptyTableSheet v-else-if="o && o.name === 'EmptyTableSheet'" v-bind="o.props" />
  <ExpenseDetailModal v-else-if="o && o.name === 'ExpenseDetailModal'" v-bind="o.props" />
  <FlavorRadar v-else-if="o && o.name === 'FlavorRadar'" v-bind="o.props" />
  <GuestCall v-else-if="o && o.name === 'GuestCall'" v-bind="o.props" />
  <GuestDrinkDetail v-else-if="o && o.name === 'GuestDrinkDetail'" v-bind="o.props" />
  <GuestLocker v-else-if="o && o.name === 'GuestLocker'" v-bind="o.props" />
  <GuestPayTicket v-else-if="o && o.name === 'GuestPayTicket'" v-bind="o.props" />
  <GuestTableBill v-else-if="o && o.name === 'GuestTableBill'" v-bind="o.props" />
  <LockerCardModal v-else-if="o && o.name === 'LockerCardModal'" v-bind="o.props" />
  <NewLockerModal v-else-if="o && o.name === 'NewLockerModal'" v-bind="o.props" />
  <CustomerNoteModal v-else-if="o && o.name === 'CustomerNoteModal'" v-bind="o.props" />
  <BoardRangeSheet v-else-if="o && o.name === 'BoardRangeSheet'" v-bind="o.props" />
  <OrderDetailModal v-else-if="o && o.name === 'OrderDetailModal'" v-bind="o.props" />
  <OrderSpecModal v-else-if="o && o.name === 'OrderSpecModal'" v-bind="o.props" />
  <PendingClearSheet v-else-if="o && o.name === 'PendingClearSheet'" v-bind="o.props" />
  <ReservedTableSheet v-else-if="o && o.name === 'ReservedTableSheet'" v-bind="o.props" />
  <ShiftCloseModal v-else-if="o && o.name === 'ShiftCloseModal'" v-bind="o.props" />
  <ShiftPosterModal v-else-if="o && o.name === 'ShiftPosterModal'" v-bind="o.props" />
  <WorkClearBoardModal v-else-if="o && o.name === 'WorkClearBoardModal'" v-bind="o.props" />
  <SplitTenderModal v-else-if="o && o.name === 'SplitTenderModal'" v-bind="o.props" />
  <TableActionsMenu v-else-if="o && o.name === 'TableActionsMenu'" v-bind="o.props" />
  <TableDetailSheet v-else-if="o && o.name === 'TableDetailSheet'" v-bind="o.props" />
  <TargetTablePicker v-else-if="o && o.name === 'TargetTablePicker'" v-bind="o.props" />
  <VoidRefundPrompt v-else-if="o && o.name === 'VoidRefundPrompt'" v-bind="o.props" />
  <WhiteQrPaymentModal v-else-if="o && o.name === 'WhiteQrPaymentModal'" v-bind="o.props" />
  <StaffQrPaySheet v-else-if="o && o.name === 'StaffQrPaySheet'" v-bind="o.props" />
  <PendingCashSheet v-else-if="o && o.name === 'PendingCashSheet'" v-bind="o.props" />
  <MemberSheet v-else-if="o && o.name === 'MemberSheet'" v-bind="o.props" />
  <V63ReconModal v-else-if="o && o.name === 'V63ReconModal'" v-bind="o.props" />
  <V63TeamModal v-else-if="o && o.name === 'V63TeamModal'" v-bind="o.props" />
  <LockerExpiringModal v-else-if="o && o.name === 'LockerExpiringModal'" v-bind="o.props" />
  <LockerGuestDetailSheet v-else-if="o && o.name === 'LockerGuestDetailSheet'" v-bind="o.props" />
  <RenewLockerModal v-else-if="o && o.name === 'RenewLockerModal'" v-bind="o.props" />
  <ShopStaffSheet v-else-if="o && o.name === 'ShopStaffSheet'" v-bind="o.props" />
  <ShopDrinkSheet v-else-if="o && o.name === 'ShopDrinkSheet'" :key="String((o.props && o.props.drinkId) || 0) + '-' + String((o.props && o.props.productType) || 0)" v-bind="o.props" />
  <ShopTableSheet v-else-if="o && o.name === 'ShopTableSheet'" v-bind="o.props" />
  <ShopTierSheet v-else-if="o && o.name === 'ShopTierSheet'" v-bind="o.props" />
  <ShopCouponSheet v-else-if="o && o.name === 'ShopCouponSheet'" v-bind="o.props" />
  <ShopSpecialSheet v-else-if="o && o.name === 'ShopSpecialSheet'" v-bind="o.props" />
  <ShopSignerSheet v-else-if="o && o.name === 'ShopSignerSheet'" v-bind="o.props" />
  <ShopOpenGiftSheet v-else-if="o && o.name === 'ShopOpenGiftSheet'" v-bind="o.props" />
  <ShopTablePosterSheet v-else-if="o && o.name === 'ShopTablePosterSheet'" v-bind="o.props" />
  <LeakCheckSheet v-else-if="o && o.name === 'LeakCheckSheet'" v-bind="o.props" />
  <GrouponScanModal v-else-if="o && o.name === 'GrouponScanModal'" v-bind="o.props" />
  <ReopenTableModal v-else-if="o && o.name === 'ReopenTableModal'" v-bind="o.props" />
  <SmartTakeWineModal v-else-if="o && o.name === 'SmartTakeWineModal'" v-bind="o.props" />
  <ManualRefundModal v-else-if="o && o.name === 'ManualRefundModal'" v-bind="o.props" />
  <SwapItemModal v-else-if="o && o.name === 'SwapItemModal'" v-bind="o.props" />
  <MemberIssueCouponModal v-else-if="o && o.name === 'MemberIssueCouponModal'" v-bind="o.props" />
  <MemberTxnModal v-else-if="o && o.name === 'MemberTxnModal'" v-bind="o.props" />
</template>
