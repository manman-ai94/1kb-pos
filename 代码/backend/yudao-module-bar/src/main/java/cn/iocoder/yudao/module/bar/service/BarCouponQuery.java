package cn.iocoder.yudao.module.bar.service;

import cn.hutool.core.collection.CollUtil;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPaymentDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarPaymentMapper;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * 团购券收款的几个查法（整改 C）。只读，给点单、退单、结账、交班单、桌台详情共用。
 *
 * "还有效的团购券" = 收款里 method = 4（团购券）、coupon_active = 1 的那几行。一行就是一张券；
 * 整张退了以后 coupon_active 改成空，就不算了（同一个券码以后能再记）。
 * 套餐券认 groupon_item_id（付的是单上哪一行套餐）；代金券按记的先后（编号从小到大）排。
 *
 * 都是普通读，底座自动加"只看本店"。在事务里用时要放在锁单之后（锁单之后的普通读读到的才是最新提交的）；
 * 防重复的操作编号要在调它之前查（锁单之后的第一次普通读，见 BarPayService 开头）。
 */
@Service
public class BarCouponQuery {

    @Resource
    private BarPaymentMapper paymentMapper;

    /** 这张单上每一行套餐收了几张还有效的套餐券。键是套餐那一行的编号（订单明细的编号）；一张没收的不在里面 */
    public Map<Long, Integer> recordedByItem(Long orderId) {
        return orderId == null ? new HashMap<>() : recordedByItem(List.of(orderId));
    }

    /** 几张单一起查（待出品、桌台这类一次取全的）。键是套餐那一行的编号；一张没收的不在里面 */
    public Map<Long, Integer> recordedByItem(Collection<Long> orderIds) {
        Map<Long, Integer> counts = new HashMap<>();
        if (CollUtil.isEmpty(orderIds)) {
            return counts;
        }
        for (BarPaymentDO p : paymentMapper.selectList(active()
                .in(BarPaymentDO::getOrderId, orderIds)
                .eq(BarPaymentDO::getGrouponType, BarPaymentDO.GROUPON_SET))) {
            if (p.getGrouponItemId() != null) {
                counts.merge(p.getGrouponItemId(), 1, Integer::sum);
            }
        }
        return counts;
    }

    /** 0.9.6 #17 这几张单上每一行套餐已核销的有效券码列表（按核销先后排）；键是套餐明细编号 */
    public Map<Long, List<String>> codesByItem(Collection<Long> orderIds) {
        Map<Long, List<String>> codes = new HashMap<>();
        if (CollUtil.isEmpty(orderIds)) {
            return codes;
        }
        for (BarPaymentDO p : paymentMapper.selectList(active()
                .in(BarPaymentDO::getOrderId, orderIds)
                .eq(BarPaymentDO::getGrouponType, BarPaymentDO.GROUPON_SET)
                .orderByAsc(BarPaymentDO::getId))) {
            if (p.getGrouponItemId() != null && p.getCouponCode() != null && !p.getCouponCode().isBlank()) {
                codes.computeIfAbsent(p.getGrouponItemId(), k -> new ArrayList<>()).add(p.getCouponCode().trim());
            }
        }
        return codes;
    }

    /** 单上这一行套餐收了几张还有效的券 */
    public int recordedOf(Long orderId, Long itemId) {
        if (orderId == null || itemId == null) {
            return 0;
        }
        return Math.toIntExact(paymentMapper.selectCount(active()
                .eq(BarPaymentDO::getOrderId, orderId)
                .eq(BarPaymentDO::getGrouponType, BarPaymentDO.GROUPON_SET)
                .eq(BarPaymentDO::getGrouponItemId, itemId)));
    }

    /** 这张单上还有效的代金券，按记的先后（编号从小到大） */
    public List<BarPaymentDO> activeVouchers(Long orderId) {
        if (orderId == null) {
            return new ArrayList<>();
        }
        return paymentMapper.selectList(active()
                .eq(BarPaymentDO::getOrderId, orderId)
                .eq(BarPaymentDO::getGrouponType, BarPaymentDO.GROUPON_VOUCHER)
                .orderByAsc(BarPaymentDO::getId));
    }

    /**
     * 本店这个券码还有效的那一张；没有是空。code 要先用 BarGrouponMath.cleanCode 洗过，原样比（不用 LIKE，% 和 _ 不会误报）。
     * 这是普通读，两张桌同时记同一个码时两边都查不到，靠唯一索引兜底（后插的撞键）
     */
    public BarPaymentDO findActiveCode(String code) {
        if (code == null || code.isEmpty()) {
            return null;
        }
        return paymentMapper.selectOne(active().eq(BarPaymentDO::getCouponCode, code).last("LIMIT 1"));
    }

    /**
     * 同一次记的几张，按编号排。firstId 是那一次第一张的收款编号（groupon_batch_id 都写的它）；传同一次里别的那几张的编号也行。
     * 查不到这一笔是空列表；没有批次的老团购券就是它自己一张
     */
    public List<BarPaymentDO> batch(Long firstId) {
        BarPaymentDO first = firstId == null ? null : paymentMapper.selectById(firstId);
        if (first == null) {
            return new ArrayList<>();
        }
        Long batchId = first.getGrouponBatchId() != null ? first.getGrouponBatchId() : first.getId();
        // 带上单号，走 (店、单号) 那个索引
        List<BarPaymentDO> list = paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                .eq(BarPaymentDO::getOrderId, first.getOrderId())
                .eq(BarPaymentDO::getGrouponBatchId, batchId)
                .orderByAsc(BarPaymentDO::getId));
        if (list.isEmpty()) {
            list = new ArrayList<>(List.of(first));
        }
        return list;
    }

    /** 还有效的团购券 */
    private static LambdaQueryWrapperX<BarPaymentDO> active() {
        return new LambdaQueryWrapperX<BarPaymentDO>()
                .eq(BarPaymentDO::getMethod, BarPaymentDO.METHOD_GROUPON)
                .eq(BarPaymentDO::getCouponActive, BarPaymentDO.COUPON_ACTIVE);
    }

}
