package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarGrouponDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderItemDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPaymentDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderItemMapper;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 0.7.2 #6 团购码核销自动加入团购关联商品：
 * 输入或扫码团购券码 -> 防重校验（BarPayService.payGroupon 原生券码防重）-> 自动下单对应团购套餐 -> 同步核销标已付。
 * 全程同一事务：若券码重复或套餐异常，整笔回滚，绝不残留孤儿菜品。
 */
@Service
public class BarGrouponScanService {

    public record ScanResult(Long itemId, Long grouponId, String grouponName, Integer price, Integer platform, String kind) {
        public ScanResult(Long itemId, Long grouponId, String grouponName, Integer price, Integer platform) {
            this(itemId, grouponId, grouponName, price, platform, "groupon");
        }
    }

    @Resource
    private BarGrouponService grouponService;
    @Resource
    private BarOrderService orderService;
    @Resource
    private BarPayService payService;
    @Resource
    private BarPayMethodService payMethodService;
    @Resource
    private BarOrderItemMapper itemMapper;
    @Resource
    private BarMemberCouponService memberCouponService;

    @Transactional(rollbackFor = Exception.class)
    public ScanResult scanVerify(Long orderId, String rawCode, Long grouponId, String requestId) {
        return scanVerify(orderId, rawCode, grouponId, null, requestId);
    }

    /**
     * 0.9.6 #16 扩展 targetItemId：
     * - targetItemId != null：抵扣本单已点待核销的团购套餐行（不重复下单，直接核销该行）；
     * - targetItemId == null：扫码验券并自动新挂入对应团购套餐（或 1K 系统商品券）。
     */
    @Transactional(rollbackFor = Exception.class)
    public ScanResult scanVerify(Long orderId, String rawCode, Long grouponId, Long targetItemId, String requestId) {
        return scanVerify(orderId, rawCode, grouponId, targetItemId, requestId, null, null, null);
    }

    /**
     * 1.0.13 #5/#6/#10：支持多张同款系统商品券单事务批量核销（codes）、系统商品券内含可选套餐换品选择（itemPicks），
     * 以及第三方团购套餐任选组换品选择（picks）。
     */
    @Transactional(rollbackFor = Exception.class)
    public ScanResult scanVerify(Long orderId, String rawCode, Long grouponId, Long targetItemId, String requestId,
                                 List<String> extraCodes,
                                 List<BarMemberCouponService.ItemComboPickReq> itemPicks,
                                 List<BarOrderService.Pick> clientPicks) {
        return scanVerify(orderId, rawCode, grouponId, targetItemId, requestId, extraCodes, itemPicks, clientPicks, null);
    }

    /** 1.1.3 #12：支持透传商品券单品自选组选择（groupPicks） */
    @Transactional(rollbackFor = Exception.class)
    public ScanResult scanVerify(Long orderId, String rawCode, Long grouponId, Long targetItemId, String requestId,
                                 List<String> extraCodes,
                                 List<BarMemberCouponService.ItemComboPickReq> itemPicks,
                                 List<BarOrderService.Pick> clientPicks,
                                 List<BarMemberCouponService.GroupPickReq> groupPicks) {
        String code = rawCode == null ? "" : rawCode.trim();
        List<String> batchCodes = new ArrayList<>();
        if (extraCodes != null) {
            for (String ec : extraCodes) {
                String c = ec == null ? "" : ec.trim();
                if (c.length() >= 4 && !batchCodes.contains(c)) {
                    batchCodes.add(c);
                }
            }
        }
        if (code.isEmpty() && !batchCodes.isEmpty()) {
            code = batchCodes.get(0);
        }
        if (code.length() < 4 || code.length() > 32) {
            throw exception(GROUPON_SCAN_CODE_INVALID);
        }
        if (!batchCodes.contains(code)) {
            batchCodes.add(0, code);
        }
        // 0.9.6 #16 指定抵扣本单已点待核销团购商品行
        if (targetItemId != null) {
            // 系统赠送商品券（1K...）不能拿来抵扣第三方团购套餐
            if (code.toUpperCase().startsWith("1K") || memberCouponService.existsByCode(code)) {
                throw exception(GROUPON_OFFSET_INVALID);
            }
            BarOrderItemDO targetItem = itemMapper.selectById(targetItemId);
            if (targetItem == null
                    || !orderId.equals(targetItem.getOrderId())
                    || BarOrderItemDO.kindOf(targetItem.getKind()) != BarOrderItemDO.KIND_SET) {
                throw exception(GROUPON_OFFSET_INVALID);
            }
            // 同 requestId 弱网重试由 payGroupon 锁单后先查防重原样放行，剩余可核张数在锁内 planSet 严检
            payService.payGrouponKeepOpen(orderId, BarPaymentDO.GROUPON_SET, targetItem.getId(),
                    targetItem.getGrouponId(), targetItem.getGrouponPlatform(),
                    1, null, List.of(code), requestId);
            return new ScanResult(targetItem.getId(), targetItem.getGrouponId(),
                    targetItem.getProductName(), targetItem.getUnitPrice(), targetItem.getGrouponPlatform(), "groupon_offset");
        }
        // 0.9.2 #4 & 1.0.13 #6/#10 统一验券入口：1K 开头系统商品券码或命中本店系统商品券时严格走系统赠券通道（支持批量 + 可选套餐换品）
        if (code.toUpperCase().startsWith("1K") || memberCouponService.existsByCode(code)) {
            BarMemberCouponService.BatchRedeemResult br = memberCouponService.redeemBatchToOrder(orderId, batchCodes, requestId, itemPicks, groupPicks);
            BarMemberCouponService.RedeemResult first = br.items().get(0);
            String label = br.count() > 1 ? (first.productName() + " ×" + br.count() + "张") : first.productName();
            return new ScanResult(first.itemId(), first.couponId(), label, 0, 3, "member_coupon");
        }
        // 1.3.0 Slice 3 (Carbon P1-4)：自动匹配套餐时同步按 bar_pay_method 过滤停用平台，确保单开美团或抖音时免手选直核
        List<BarGrouponDO> sets = grouponService.getList().stream()
                .filter(g -> Integer.valueOf(BarGrouponDO.TYPE_SET).equals(g.getType()) && Boolean.TRUE.equals(g.getEnabled()))
                .filter(g -> payMethodService.isGrouponEnabled(g.getPlatform()))
                .toList();
        BarGrouponDO target = null;
        if (grouponId != null) {
            target = sets.stream().filter(g -> grouponId.equals(g.getId())).findFirst().orElse(null);
        } else if (sets.size() == 1) {
            target = sets.get(0);
        } else if (sets.size() > 1) {
            // P1-15：门店配置了多个团购套餐时，必须明确选套餐，避免默认核错套餐
            throw exception(GROUPON_SCAN_PICK_REQUIRED);
        }
        if (target == null) {
            throw exception(GROUPON_SCAN_NO_SET);
        }

        // 构造套餐下单项：优先采用前端传入的任选换品 picks，未传时兜底挑该组第一款
        BarOrderService.PlaceItem pi = new BarOrderService.PlaceItem();
        pi.setGrouponId(target.getId());
        pi.setQuantity(1);
        List<BarOrderService.Pick> picks = new ArrayList<>();
        if (clientPicks != null && !clientPicks.isEmpty()) {
            picks.addAll(clientPicks);
        } else {
            List<BarGrouponDO.Line> lines = target.getContents() == null ? List.of() : target.getContents();
            for (int i = 0; i < lines.size(); i++) {
                BarGrouponDO.Line line = lines.get(i);
                if (line.getProductIds() != null && line.getProductIds().size() > 1) {
                    BarOrderService.Pick pk = new BarOrderService.Pick();
                    pk.setLine(i);
                    pk.setProductId(line.getProductIds().get(0));
                    pk.setQuantity(line.getQty() == null || line.getQty() <= 0 ? 1 : line.getQty());
                    picks.add(pk);
                }
            }
        }
        if (!picks.isEmpty()) {
            pi.setPicks(picks);
        }

        String placeRid = null;
        if (requestId != null && !requestId.isBlank()) {
            String trimmed = requestId.trim();
            placeRid = trimmed.length() <= 30
                    ? trimmed + ":p"
                    : cn.hutool.crypto.digest.DigestUtil.md5Hex(trimmed).substring(0, 30) + ":p";
        }
        Long batchId = orderService.placeOrder(orderId, List.of(pi), "团购扫码核销", placeRid, false);
        BarOrderItemDO setItem = itemMapper.selectOne(new LambdaQueryWrapperX<BarOrderItemDO>()
                .eq(BarOrderItemDO::getBatchId, batchId)
                .eq(BarOrderItemDO::getKind, BarOrderItemDO.KIND_SET)
                .orderByDesc(BarOrderItemDO::getId)
                .last("LIMIT 1"));
        if (setItem == null) {
            throw exception(GROUPON_SCAN_NO_SET);
        }

        payService.payGrouponKeepOpen(orderId, BarPaymentDO.GROUPON_SET, setItem.getId(), target.getId(), target.getPlatform(),
                1, null, List.of(code), requestId);

        return new ScanResult(setItem.getId(), target.getId(), target.getName(), target.getPrice(), target.getPlatform());
    }

}
