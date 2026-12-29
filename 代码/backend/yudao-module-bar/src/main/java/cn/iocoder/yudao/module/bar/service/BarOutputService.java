package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderAdjustDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderBatchDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderItemDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarShiftDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderAdjustMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderBatchMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderItemMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarShiftMapper;
import cn.iocoder.yudao.module.bar.service.BarBizDayService.DateRange;
import jakarta.annotation.Resource;
import lombok.Data;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

/**
 * 出品数量统计（增值模块）。只读，不另外存数，每次从点单记录、退单赠送记录里现数。
 *
 * 数哪几轮：
 * - 每一轮下单记下了当时那一班的班次和营业日（见 BarBizDayService）。按天、按周、按月按这一轮的营业日数，按班按这一轮的班次数。
 *   点了、没退的都算，不管这张单结没结账。以前的日子、以前的班都能翻（翻到哪一段由控制器定，见 BarOutputController）。
 * - 反结账时退掉的酒，也是从原来下单那天扣；反结账时"补单"的那一轮，算补单那天。
 *
 * 怎么数（整改 D）：
 * - 出品份数 = 点的 − 退的 + 出品后退的：出品之后才退的那几份（退单那一刻这一轮已出品，见 BarAdjustService）酒确实做了，照算，另外单独数出来。
 *   出品前退的不算。
 * - 送的也算出品（酒确实做了、出了），另外数出其中送了几份（含按预设优惠送的），再数出其中按优惠送的几份（"含优惠 1 份"）。
 *   送了又退的那杯只算一次（算退单）：退掉送出去的那几份时，明细上送着的份数已经减了，送的人那一行也冲回去。
 * - 存酒的客人来取酒不算：那瓶酒卖的时候已经数过了，取酒不走点单。
 * - 团购套餐（整改 C）按里面的杯算：套餐那一行（kind 1）不算份数，下面的杯（kind 2）跟单点的酒一样数，退掉的套餐跟着退掉的杯不算；
 *   套餐不能送，杯送的份数永远是 0。套餐出品后退时，下面每杯都记出品后退（退几份套餐 × 每份几杯）。以后改这里也要留着"跳过套餐那一行"。
 *
 * 按人看（店员那一栏）：
 * - 份数按谁点的（跟业绩用的是同一份数据）；点单人是空的（客人自己扫码点的）记在 0 号"客人自助"名下。
 * - "赠"按动手送的人（按优惠送的，动手的就是点"用"的那个人），送了又退冲回原来送的人；"出品后退"按动手退的人，套餐折成杯。
 *   只数这几轮上的赠送、退单记录。
 */
@Service
public class BarOutputService {

    /** 客人自己扫码点的，统一记在这个编号下（跟业绩、提成是同一个） */
    public static final long SELF_ORDER = BarShareService.SELF_ORDER;

    @Resource
    private BarOrderBatchMapper batchMapper;
    @Resource
    private BarOrderItemMapper itemMapper;
    @Resource
    private BarOrderAdjustMapper adjustMapper;
    @Resource
    private BarShiftMapper shiftMapper;

    /** 一段营业日里（两头都含）出了多少：按每一轮下单记下的营业日（0.9.6 #4 未付未出票或已取消的先付批次不计入出品） */
    public Board board(DateRange range) {
        return count(batchMapper.selectList(new LambdaQueryWrapperX<BarOrderBatchDO>()
                        .ge(BarOrderBatchDO::getBizDate, range.from()).le(BarOrderBatchDO::getBizDate, range.to()))
                .stream()
                .filter(b -> !Boolean.TRUE.equals(b.getPrepayPending()) && !Boolean.TRUE.equals(b.getPrepayCanceled()))
                .toList());
    }

    /** 某一班里出了多少：按每一轮下单记下的班次 */
    public Board boardOfShift(Long shiftId) {
        if (shiftId == null) {
            return new Board();
        }
        return count(batchMapper.selectList(new LambdaQueryWrapperX<BarOrderBatchDO>()
                        .eq(BarOrderBatchDO::getShiftId, shiftId))
                .stream()
                .filter(b -> !Boolean.TRUE.equals(b.getPrepayPending()) && !Boolean.TRUE.equals(b.getPrepayCanceled()))
                .toList());
    }

    /** 这几轮下单里出了多少 */
    private Board count(List<BarOrderBatchDO> batches) {
        Board board = new Board();
        if (batches.isEmpty()) {
            return board;
        }
        Map<Long, BarOrderBatchDO> batchMap = new HashMap<>();
        List<Long> batchIds = new ArrayList<>(batches.size());
        for (BarOrderBatchDO b : batches) {
            batchMap.put(b.getId(), b);
            batchIds.add(b.getId());
        }
        List<BarOrderItemDO> items = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                .in(BarOrderItemDO::getBatchId, batchIds).orderByAsc(BarOrderItemDO::getId));
        Map<Long, BarOrderItemDO> byId = new HashMap<>();
        // 每份套餐里一共几杯（下面每一杯的 set_qty 加起来），套餐出品后退折成杯用。键是套餐那一行的编号
        Map<Long, Integer> cupsPerSet = new HashMap<>();
        for (BarOrderItemDO item : items) {
            byId.put(item.getId(), item);
            if (BarOrderItemDO.kindOf(item.getKind()) == BarOrderItemDO.KIND_IN_SET && item.getParentId() != null) {
                cupsPerSet.merge(item.getParentId(), nz(item.getSetQty()), Integer::sum);
            }
        }
        Map<Long, Row> products = new LinkedHashMap<>();
        Map<Long, Row> staff = new LinkedHashMap<>();
        for (BarOrderItemDO item : items) {
            // 团购套餐与店内商品套餐父行只管钱，不算出品杯数：出品数其旗下 kind=2 子杯
            if (!BarOrderItemDO.countsForOps(item)) {
                continue;
            }
            int voidMade = nz(item.getVoidMadeQuantity());
            int out = nz(item.getQuantity()) - nz(item.getVoidQuantity()) + voidMade;
            if (out <= 0) {
                continue;
            }
            int gift = Math.min(nz(item.getGiftQuantity()), out);
            Row p = products.computeIfAbsent(item.getProductId(), k -> new Row());
            p.setId(item.getProductId());
            // 酒名、图片用最近一次下单时的：酒单改过名的，按新名字显示
            p.setName(item.getProductName());
            p.setPicUrl(item.getPicUrl());
            p.quantity += out;
            p.giftQuantity += gift;
            p.voidMadeQuantity += voidMade;
            // 份数记在实际点单人（batch.orderedBy）头上；1.4.0 K2 item.orderedBy 专职营销归属，不再混用；客人自助轮次固定归 SELF_ORDER
            BarOrderBatchDO batch = item.getBatchId() == null ? null : batchMap.get(item.getBatchId());
            Long placer = (batch != null && Boolean.TRUE.equals(batch.getSelfOrder()))
                    ? SELF_ORDER
                    : (batch != null ? batch.getOrderedBy() : item.getOrderedBy());
            row(staff, (placer == null || placer <= 0) ? SELF_ORDER : placer).quantity += out;
            board.quantity += out;
            board.giftQuantity += gift;
            board.voidMadeQuantity += voidMade;
        }

        // 店员那一栏的"赠""出品后退"：按动手的人，只数这几轮上的记录
        List<BarOrderAdjustDO> adjusts = adjustMapper.selectList(new LambdaQueryWrapperX<BarOrderAdjustDO>()
                .in(BarOrderAdjustDO::getBatchId, batchIds).orderByAsc(BarOrderAdjustDO::getId));
        Map<Long, BarOrderAdjustDO> gifts = new HashMap<>();
        adjusts.forEach(a -> gifts.put(a.getId(), a));
        for (BarOrderAdjustDO a : adjusts) {
            int quantity = nz(a.getQuantity());
            BarOrderItemDO adjItem = byId.get(a.getItemId());
            boolean adjBundle = BarOrderItemDO.isBundleParent(adjItem);
            int adjCups = adjBundle ? Math.multiplyExact(quantity, cupsPerSet.getOrDefault(adjItem.getId(), 0)) : quantity;
            if (Integer.valueOf(BarOrderAdjustDO.TYPE_GIFT).equals(a.getType())) {
                if (a.getOperatedBy() != null) {
                    row(staff, a.getOperatedBy()).giftQuantity += adjCups;
                }
                if (a.getPromoId() != null) {
                    board.promoGiftQuantity += adjCups;
                }
                continue;
            }
            // 退掉送出去的那几份：冲回原来送的人（那条赠送跟这条退单在同一样酒上，也就在这几轮里）
            BarOrderAdjustDO gift = BarStatsService.isGiftReversal(a) ? gifts.get(a.getRefId()) : null;
            if (gift != null) {
                if (gift.getOperatedBy() != null) {
                    row(staff, gift.getOperatedBy()).giftQuantity -= adjCups;
                }
                if (gift.getPromoId() != null) {
                    board.promoGiftQuantity -= adjCups;
                }
            }
            if (Boolean.TRUE.equals(a.getAfterMade()) && a.getOperatedBy() != null) {
                // 团购/店内套餐父行退单按份记，出品后退折成杯：退几份 × 每份几杯
                row(staff, a.getOperatedBy()).voidMadeQuantity += adjCups;
            }
        }
        // 一样都没剩的人不列（比如送了又退、点的又全退了）
        staff.values().removeIf(r -> r.quantity == 0 && r.giftQuantity == 0 && r.voidMadeQuantity == 0);
        // 从多到少排；一样多的，编号小的在前（保证每次排出来都一样）
        Comparator<Row> order = Comparator.comparingInt(Row::getQuantity).reversed().thenComparing(Row::getId);
        board.products.addAll(products.values().stream().sorted(order).toList());
        board.staff.addAll(staff.values().stream().sorted(order).toList());
        return board;
    }

    private static Row row(Map<Long, Row> staff, Long userId) {
        return staff.computeIfAbsent(userId, k -> {
            Row r = new Row();
            r.setId(k);
            return r;
        });
    }

    /**
     * 按班翻：这一班的开班、交班时间，前一班、后一班的编号（班是一个接一个开的，编号的顺序就是先后）。
     * shiftId 是空（现在没有进行中的班）：只给前一班，就是最近的那一班
     */
    public ShiftNav shiftNav(Long shiftId) {
        ShiftNav nav = new ShiftNav();
        BarShiftDO shift = shiftId == null ? null : shiftMapper.selectById(shiftId);
        if (shift != null) {
            nav.setShiftId(shift.getId());
            nav.setOpenedAt(shift.getOpenedAt());
            nav.setClosedAt(shift.getClosedAt());
            nav.setBizDate(BarBizDayService.bizDateOf(shift));
            nav.setOpen(BarShiftService.isOpen(shift));
        }
        LambdaQueryWrapperX<BarShiftDO> prev = new LambdaQueryWrapperX<>();
        if (shift != null) {
            prev.lt(BarShiftDO::getId, shift.getId());
        }
        BarShiftDO before = shiftMapper.selectOne(prev.orderByDesc(BarShiftDO::getId).last("LIMIT 1"));
        nav.setPrevShiftId(before == null ? null : before.getId());
        if (shift != null) {
            BarShiftDO after = shiftMapper.selectOne(new LambdaQueryWrapperX<BarShiftDO>()
                    .gt(BarShiftDO::getId, shift.getId()).orderByAsc(BarShiftDO::getId).last("LIMIT 1"));
            nav.setNextShiftId(after == null ? null : after.getId());
        }
        return nav;
    }

    private static int nz(Integer value) {
        return value == null ? 0 : value;
    }

    @Data
    public static class Board {
        /** 一共出了几份（含送的、含出品后退的） */
        private int quantity;
        /** 其中送了几份（手动送的加按优惠送的） */
        private int giftQuantity;
        /** 送的里面按预设优惠送的几份 */
        private int promoGiftQuantity;
        /** 出品后退了几份（已经算在 quantity 里） */
        private int voidMadeQuantity;
        /** 每款酒，从多到少 */
        private final List<Row> products = new ArrayList<>();
        /** 每个人：点了几份（按点单的人）、送了几份、出品后退了几份（按动手的人），点得多的在前 */
        private final List<Row> staff = new ArrayList<>();
    }

    /** 一款酒或一个人的一行 */
    @Data
    public static class Row {
        /** 酒款编号，或者员工编号（客人自助是 0） */
        private Long id;
        private String name;
        private String picUrl;
        /** 出了几份。人：他点的 */
        private int quantity;
        /** 其中送了几份。人：他送的（送了又退的冲掉） */
        private int giftQuantity;
        /** 出品后退了几份。人：他退的（套餐折成杯） */
        private int voidMadeQuantity;
    }

    /** 按班翻用的：这一班和它前后的班 */
    @Data
    public static class ShiftNav {
        /** 这一班。没有（现在没有进行中的班）是空 */
        private Long shiftId;
        private LocalDateTime openedAt;
        /** 交班的时间。还开着是空 */
        private LocalDateTime closedAt;
        private LocalDate bizDate;
        /** 还开着 */
        private boolean open;
        /** 前一班、后一班的编号。翻到头是空 */
        private Long prevShiftId;
        private Long nextShiftId;
    }

}
