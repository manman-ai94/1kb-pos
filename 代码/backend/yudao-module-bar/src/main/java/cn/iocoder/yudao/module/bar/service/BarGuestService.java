package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.*;
import cn.iocoder.yudao.module.bar.dal.mysql.*;
import cn.iocoder.yudao.module.system.dal.dataobject.tenant.TenantDO;
import cn.iocoder.yudao.module.system.service.tenant.TenantService;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import cn.iocoder.yudao.framework.common.enums.UserTypeEnum;
import cn.iocoder.yudao.framework.security.core.LoginUser;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import org.springframework.security.core.context.SecurityContextHolder;
import lombok.Data;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.Supplier;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 客人端（6.2）：客人扫桌上的码进来，不用登录。认的是桌码（32 位随机串，建桌时生成，全平台不重复）：
 * 拿它查出是哪家店的哪张桌，后面的事都只在这家店、这张桌的范围里做。客人换不了桌（桌号只从桌码来）。
 *
 * 这一版做的都是不动钱的：看酒单（沽清的标"今日售罄"）、看本桌已点、呼叫服务、看本桌熟客名下的存酒并申请取酒。
 * 呼叫、申请取酒只是在店员的顶部任务里加一条（BarLiveService），同一张桌同时最多挂 5 条呼叫、同一瓶酒只挂一条申请。
 * 客人自己下单付款要等接上支付通道（现在没有真的收款码）：先不做，接口不存在，不会有人靠这里改到单子。
 * 上线前这几个接口要在网关上限流（代码/说明.md 的上线清单）。
 */
@Service
public class BarGuestService {

    @Resource
    private BarTableMapper tableMapper;
    @Resource
    private BarOrderMapper orderMapper;
    @Resource
    private BarOrderItemMapper itemMapper;
    @Resource
    private BarProductMapper productMapper;
    @Resource
    private BarWineMapper wineMapper;
    @Resource
    private BarLiveEventMapper eventMapper;
    @Resource
    private BarCatalogService catalogService;
    @Resource
    private BarPayService payService;
    @Resource
    private BarPayMethodService payMethodService;
    @Resource
    private BarLiveService liveService;
    @Resource
    private BarPermService permService;
    @Resource
    private BarModuleService moduleService;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarPerfService perfService;
    @Resource
    private BarStaffNameService staffNameService;
    @Resource
    private TenantService tenantService;
    @Resource
    private BarOrderService orderService;
    @Resource
    private BarAdjustService adjustService;
    @Resource
    private BarSoldoutService soldoutService;
    @Resource
    private BarRecipeService recipeService;
    @Resource
    private BarComboService comboService;
    @Resource
    private BarTableRuleService tableRuleService;
    @Resource
    private BarShopSettingService shopSettingService;
    @Resource
    private BarPaymentMapper paymentMapper;
    @Resource
    private BarOrderBatchMapper batchMapper;
    @Resource
    private BarPayChannelService channelService;
    @Resource
    private BarPayChannelRouteService routeService;
    @Resource
    private BarWxCodeService wxCodeService;
    @Resource
    private cn.iocoder.yudao.module.system.dal.mysql.user.AdminUserMapper adminUserMapper;
    @Resource
    private org.springframework.transaction.support.TransactionTemplate transactionTemplate;
    @Resource
    private org.springframework.data.redis.core.StringRedisTemplate stringRedisTemplate;

    /** 拿桌码认出是哪家店的哪张桌，在这家店里做 work。桌码不对、桌子停用了，报"桌码不对" */
    public <T> T atTable(String token, java.util.function.Function<BarTableDO, T> work) {
        if (token == null || !token.matches("[0-9a-zA-Z]{16,64}")) {
            throw exception(GUEST_TABLE_INVALID);
        }
        java.time.LocalDateTime now = java.time.LocalDateTime.now();
        Map<String, Object> seat = TenantUtils.executeIgnore((java.util.concurrent.Callable<Map<String, Object>>) () -> tableMapper.selectSeatByToken(token, now));
        if (seat == null) {
            throw exception(GUEST_TABLE_INVALID);
        }
        Long tenantId = ((Number) seat.get("tenant_id")).longValue();
        Long tableId = ((Number) seat.get("id")).longValue();
        return TenantUtils.execute(tenantId, () -> {
            BarTableDO table = tableMapper.selectById(tableId);
            if (table == null || !Integer.valueOf(BarTableDO.STATUS_ENABLED).equals(table.getStatus())) {
                throw exception(GUEST_TABLE_INVALID);
            }
            return work.apply(table);
        });
    }

    /** 这张桌上占着桌的单，主单在前 */
    private List<BarOrderDO> ordersOn(BarTableDO table) {
        List<BarOrderDO> list = orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                .eq(BarOrderDO::getTableId, table.getId()).isNotNull(BarOrderDO::getOpenKey).orderByAsc(BarOrderDO::getId));
        list.sort(Comparator.comparing((BarOrderDO o) -> o.getSubNo() == null ? 0 : o.getSubNo()).thenComparing(BarOrderDO::getId));
        return list;
    }

    public Menu menu(String token) {
        return atTable(token, table -> {
            Menu m = new Menu();
            TenantDO shop = tenantService.getTenant(cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder.getRequiredTenantId());
            BarShopSettingService.ShopProfileDTO profile = shopSettingService.getFull(shop == null ? "" : shop.getName()).getProfile();
            m.setShopName(profile.getShopName());
            m.setShopInfo(profile);
            m.setOpenNow(Boolean.TRUE.equals(profile.getOpenNow()));
            m.setTableNo(table.getNo());
            List<Cat> cats = new ArrayList<>();
            java.util.Set<Long> qrAllowedCatIds = new java.util.HashSet<>();
            catalogService.getCategoryList().forEach(c -> {
                if (Boolean.FALSE.equals(c.getAllowSale()) || Boolean.FALSE.equals(c.getAllowQrOrder())) {
                    return;
                }
                qrAllowedCatIds.add(c.getId());
                Cat x = new Cat();
                x.setId(c.getId());
                x.setName(c.getName());
                x.setIconUrl(c.getIconUrl());
                int dm = c.getDisplayMode() != null
                        && c.getDisplayMode() >= BarCategoryDO.DISPLAY_SMALL
                        && c.getDisplayMode() <= BarCategoryDO.DISPLAY_NO_IMG
                        ? c.getDisplayMode() : BarCategoryDO.DISPLAY_SMALL;
                x.setDisplayMode(dm);
                cats.add(x);
            });
            m.setCategories(cats);
            List<BarProductDO> rawProducts = productMapper.selectList(new LambdaQueryWrapperX<BarProductDO>()
                    .ne(BarProductDO::getStatus, BarProductDO.STATUS_OFF)
                    .orderByAsc(BarProductDO::getSort).orderByAsc(BarProductDO::getId));
            // 1.0.12 Part B2（新增#5b）& 1.1.2 #8：分类总闸门 + 单品开关 + 桌台可见规则过滤客人端可见酒单
            cn.iocoder.yudao.module.bar.dal.dataobject.BarTableRuleDO tableRule = tableRuleService.getRule(table.getId());
            Map<Long, Integer> tableLimitMap = tableRuleService.maxQtyMap(tableRule);
            List<BarProductDO> visibleProducts = rawProducts.stream()
                    .filter(p -> p.getCategoryId() == null || qrAllowedCatIds.contains(p.getCategoryId()))
                    .filter(p -> !Boolean.FALSE.equals(p.getAllowSale()) && !Boolean.FALSE.equals(p.getAllowQrOrder()))
                    .filter(p -> tableRuleService.isProductVisible(tableRule, p.getId()))
                    .toList();
            Map<Long, BarProductDO> prodMap = visibleProducts.stream()
                    .collect(java.util.stream.Collectors.toMap(BarProductDO::getId, p -> p, (a, b) -> a));
            Map<Long, List<BarProductSkuDO>> skuMap = catalogService.listSkusByProductIds(prodMap.keySet());
            List<BarProductSkuDO> allSkus = skuMap.values().stream().flatMap(List::stream).toList();
            Map<Long, BarSoldoutService.EffectiveState> soldMap = soldoutService.effectiveMap(allSkus, prodMap);
            Map<Long, List<BarRecipeService.RecipeGroupVO>> recipeMap = recipeService.mapGroupsByProductIds(prodMap.keySet());
            Map<Long, BarComboService.ComboMeta> comboMap = comboService.hydrateCombos(visibleProducts);
            List<Drink> drinks = new ArrayList<>();
            visibleProducts.forEach(p -> {
                Drink d = new Drink();
                d.setId(p.getId());
                d.setCategoryId(p.getCategoryId());
                d.setProductType(p.getProductType() != null ? p.getProductType() : BarProductDO.TYPE_SINGLE);
                d.setName(p.getName());
                d.setEnName(p.getEnName());
                d.setPicUrl(p.getPicUrl());
                d.setIntro(p.getIntro());
                d.setPrice(p.getPrice());
                d.setFlavor(p.getFlavor());
                d.setStrength(p.getStrength());
                d.setSweetness(p.getSweetness());
                d.setFreshness(p.getFreshness());
                d.setSpecs(p.getSpecs());
                d.setRecipes(recipeMap.getOrDefault(p.getId(), List.of()));
                List<BarProductSkuDO> rawSkus = skuMap.getOrDefault(p.getId(), List.of());
                // 1.0.9 #3：客人扫码点单严格过滤 sellable=false 的默认非售卖规格；若商品所有规格均不可售卖则不向客人展示
                List<DrinkSku> activeSkus = rawSkus.stream()
                        .filter(s -> !Integer.valueOf(BarProductSkuDO.STATUS_OFF).equals(s.getStatus())
                                && !Boolean.FALSE.equals(s.getSellable()))
                        .map(s -> {
                            BarSoldoutService.EffectiveState st = soldMap.getOrDefault(s.getId(), BarSoldoutService.EffectiveState.NORMAL);
                            DrinkSku ds = new DrinkSku();
                            ds.setId(s.getId());
                            ds.setName(s.getName());
                            ds.setPrice(s.getPrice());
                            ds.setIsDefault(Boolean.TRUE.equals(s.getIsDefault()));
                            ds.setSoldOut(st.isSoldOut());
                            ds.setRemainQty(st.getRemainQty());
                            ds.setSoldOutReason(st.getReason());
                            ds.setWindowText(st.getWindowText());
                            return ds;
                        }).toList();
                if (!rawSkus.isEmpty() && activeSkus.isEmpty() && !Objects.equals(p.getProductType(), BarProductDO.TYPE_COMBO)) {
                    return;
                }
                d.setSkus(activeSkus);
                if (activeSkus.isEmpty()) {
                    d.setSoldOut(Integer.valueOf(BarProductDO.STATUS_SOLD_OUT).equals(p.getStatus()));
                } else {
                    boolean allSold = activeSkus.stream().allMatch(DrinkSku::isSoldOut);
                    d.setSoldOut(allSold);
                    // Carbon P0-1 + Helium P1-3：未全部估清时优先选首个当前可售 SKU（与 previewNormalItem 100% 同序），同步展示真实售价与余量，严禁展示¥68实扣¥1280或打出「仅剩0」
                    DrinkSku rep = allSold
                            ? activeSkus.stream().filter(s -> Boolean.TRUE.equals(s.getIsDefault())).findFirst().orElse(activeSkus.get(0))
                            : activeSkus.stream().filter(s -> !s.isSoldOut()).findFirst().orElse(activeSkus.get(0));
                    if (!allSold && rep.getPrice() != null) {
                        d.setPrice(rep.getPrice());
                    }
                    d.setDefaultAvailSkuId(allSold ? null : rep.getId());
                    d.setRemainQty(allSold ? null : rep.getRemainQty());
                    d.setSoldOutReason(allSold ? rep.getSoldOutReason() : null);
                    d.setWindowText(rep.getWindowText());
                }
                d.setFeatured(Boolean.TRUE.equals(p.getFeatured()));
                d.setTableMaxQty(tableLimitMap.get(p.getId()));
                if (Objects.equals(p.getProductType(), BarProductDO.TYPE_COMBO)) {
                    BarComboService.ComboMeta cm = comboMap.get(p.getId());
                    if (cm != null) {
                        d.setComboGroups(cm.getGroups());
                        d.setComboAvailable(cm.isAvailable());
                        d.setComboDefaultSoldOut(cm.isDefaultSoldOut());
                        d.setComboUnavailableReason(cm.getUnavailableReason());
                        if (!cm.isAvailable()) {
                            d.setSoldOut(true);
                        }
                    } else {
                        d.setComboGroups(List.of());
                        d.setComboAvailable(false);
                        d.setSoldOut(true);
                    }
                }
                drinks.add(d);
            });
            m.setProducts(drinks);
            // 刚才喝过：这张桌现在的单上最后点的那一样单点酒
            List<BarOrderDO> orders = ordersOn(table);
            if (!orders.isEmpty()) {
                BarOrderDO main = orders.get(0);
                m.setStaffName(main.getStaffId() == null ? null : staffNameService.getNickname(main.getStaffId()));
                List<Long> ids = orders.stream().map(BarOrderDO::getId).toList();
                BarOrderItemDO last = itemMapper.selectOne(new LambdaQueryWrapperX<BarOrderItemDO>()
                        .in(BarOrderItemDO::getOrderId, ids).eq(BarOrderItemDO::getKind, BarOrderItemDO.KIND_NORMAL)
                        .orderByDesc(BarOrderItemDO::getId).last("LIMIT 1"));
                if (last != null && nz(last.getQuantity()) - nz(last.getVoidQuantity()) > 0) {
                    m.setLastProductId(last.getProductId());
                }
            }
            // 1.0.0 Batch 1 + 1.3.0 Slice 3 (Carbon P0-2)：客人可自助下单须同时满足通道/模拟就绪 且 微信扫码点单开关开启
            Long tid = TenantContextHolder.getRequiredTenantId();
            m.setCanOrder((payService.isFakePayEnabled()
                    || routeService.isChannelReadyForShop(tid, BarPayMerchantRouteDO.SCENE_GUEST_MP))
                    && payMethodService.isScanOrderEnabled(BarPaymentDO.METHOD_WECHAT));
            return m;
        });
    }

    public Bill bill(String token) {
        return atTable(token, table -> {
            Bill b = new Bill();
            b.setTableNo(table.getNo());
            List<Line> lines = new ArrayList<>();
            int unpaid = 0;
            for (BarOrderDO o : ordersOn(table)) {
                BarPayService.Quote q = payService.quote(o);
                int orderUnpaid = Math.max(0, q.getRemaining() - q.getMinDiff());
                int hiddenPrepaySum = 0;
                boolean settled = Integer.valueOf(BarOrderDO.STATUS_PAID).equals(o.getStatus());
                // 1.0.0 Batch 1：过滤掉尚未付款的先付后出票（prepayPending）客人未付批次，绝不在未付前污染本桌账单与未结金额
                Set<Long> unpaidPrepayBatches = new HashSet<>();
                batchMapper.selectList(new LambdaQueryWrapperX<BarOrderBatchDO>()
                        .eq(BarOrderBatchDO::getOrderId, o.getId())
                        .eq(BarOrderBatchDO::getPrepayPending, true)
                        .eq(BarOrderBatchDO::getPrepayCanceled, false))
                        .forEach(bt -> unpaidPrepayBatches.add(bt.getId()));
                for (BarOrderItemDO it : itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                        .eq(BarOrderItemDO::getOrderId, o.getId()).orderByDesc(BarOrderItemDO::getId))) {
                    int kind = BarOrderItemDO.kindOf(it.getKind());
                    int left = nz(it.getQuantity()) - nz(it.getVoidQuantity());
                    if (kind == BarOrderItemDO.KIND_IN_SET || left <= 0) {
                        continue;
                    }
                    if (it.getBatchId() != null && unpaidPrepayBatches.contains(it.getBatchId())
                            && !Boolean.TRUE.equals(it.getPaidMark())) {
                        int gQty = Math.min(nz(it.getGiftQuantity()), left);
                        hiddenPrepaySum += Math.max(0, nz(it.getUnitPrice()) * (left - gQty) - nz(it.getPromoOff()) - nz(it.getMemberPriceOff()));
                        continue;
                    }
                    int gift = Math.min(nz(it.getGiftQuantity()), left);
                    Line l = new Line();
                    l.setName(it.getProductName());
                    l.setSpec(it.getSpecText());
                    l.setQuantity(left);
                    l.setAmount(nz(it.getUnitPrice()) * (left - gift));
                    l.setGift(gift == left);
                    l.setPaid(settled || Boolean.TRUE.equals(it.getPaidMark()));
                    // 邻桌送的：钱是送的人付的，这一桌一分不出。金额写 0、标成送的，写明是谁送的
                    // （Gemini 验收第 8 项：以前按原价列在本桌已点里，客人会以为被多收钱）
                    if (it.getCrossFrom() != null) {
                        l.setAmount(0);
                        l.setGift(true);
                        l.setPaid(false);
                        l.setCrossFrom(it.getCrossFrom());
                    }
                    lines.add(l);
                }
                unpaid += Math.max(0, orderUnpaid - hiddenPrepaySum);
            }
            b.setLines(lines);
            b.setUnpaid(unpaid);
            return b;
        });
    }

    // ---------- 客人自己点单（先付后出）----------
    // 没登录的客人不具备员工身份：技术归属字段临时填本桌负责员工（无则填店主）；
    // 员工业绩另算：有负责员工归他，无则空着（客人自助），待店员认领桌台后再归属认领人。

    public OrderResult order(String token, List<BarOrderService.PlaceItem> items, String requestId, HttpServletRequest request) {
        return order(token, items, requestId, null, null, request);
    }

    /**
     * 1.0.0 Batch 1：客人自己点单（先付后出）。
     * - 当门店配置了显式支付路由、或非 fakePay 环境、或 payMode="channel" 时，走真通道异步闭环：
     *   prepay=true 下单（未付前不出吧台票、不加销量、不刷任务）→ 调通道下单拿 mp/qr 参数 → 到账回调/查单补偿释放出票与任务；
     * - 当纯 fakePay 体验模式且无门店路由时，保持原有当场模拟到账体验兼容既有测试。
     */
    public OrderResult order(String token, List<BarOrderService.PlaceItem> items, String requestId,
                             String wxCode, String payMode, HttpServletRequest request) {
        if (items == null || items.isEmpty() || items.size() > 30) {
            throw exception(ORDER_ITEMS_EMPTY);
        }
        for (BarOrderService.PlaceItem it : items) {
            if (it == null || it.getProductId() == null || it.getGrouponId() != null) {
                throw exception(PRODUCT_NOT_EXISTS);
            }
            it.setHold(null);
            it.setPicks(null);
            it.setPromoterId(null);
        }
        return atTable(token, table -> {
            shopSettingService.requireNotFrozen();
            if (!shopSettingService.isOpenNow()) {
                String hrs = BarShopSettingService.openHoursSummary(shopSettingService.get());
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("门店当前已打烊（营业时间：" + hrs + "），暂不支持扫码点单");
            }
            Long tenantId = TenantContextHolder.getRequiredTenantId();
            boolean useChannel = !payService.isFakePayEnabled()
                    || "channel".equalsIgnoreCase(payMode)
                    || routeService.hasExplicitEnabledRoute(tenantId, BarPayMerchantRouteDO.SCENE_GUEST_MP);
            if (!useChannel && !payService.isFakePayEnabled()) {
                throw exception(GUEST_PAY_NOT_READY);
            }
            if (useChannel && !routeService.isChannelReadyForShop(tenantId, BarPayMerchantRouteDO.SCENE_GUEST_MP)) {
                throw exception(GUEST_PAY_NOT_READY);
            }
            // 1.3.0 Slice 3 (Carbon P0-2)：在任何开台/落批次事务之前强校扫码点单开关，杜绝在座桌免付白挂菜出单
            payMethodService.resolveForScanOrder(BarPaymentDO.METHOD_WECHAT, null);
            List<BarOrderDO> orders = ordersOn(table);
            BarOrderDO main = orders.stream().filter(o -> Integer.valueOf(BarOrderDO.STATUS_OPEN).equals(o.getStatus())).findFirst()
                    .orElse(orders.isEmpty() ? null : orders.get(0));
            Long staffId = main == null ? null : main.getStaffId();
            Long acting = resolveActingUser(tenantId, staffId, null);
            if (acting == null) {
                throw exception(GUEST_PAY_NOT_READY);
            }
            String openId = (useChannel && wxCode != null && !wxCode.isBlank()) ? wxCodeService.jscode2OpenId(wxCode) : null;
            return asUser(acting, tenantId, request, () -> {
                boolean wasEmpty = main == null;
                Long orderId = wasEmpty ? orderService.openSelf(table.getId()) : main.getId();
                Long batchId;
                try {
                    batchId = cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(
                            () -> orderService.placeOrder(orderId, items, null, requestId, false, true, useChannel));
                } catch (RuntimeException e) {
                    if (wasEmpty) {
                        try { orderService.cancelOrder(orderId, true); } catch (RuntimeException ignored) {}
                    }
                    throw e;
                }
                List<BarOrderItemDO> rows = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                        .eq(BarOrderItemDO::getBatchId, batchId).eq(BarOrderItemDO::getKind, BarOrderItemDO.KIND_NORMAL)
                        .orderByAsc(BarOrderItemDO::getId));
                Long realOrderId = rows.isEmpty() ? orderId : rows.get(0).getOrderId();
                OrderResult r = new OrderResult();
                r.setTableNo(table.getNo());
                r.setNames(rows.stream().map(x -> x.getProductName() + (x.getSpecText() == null || x.getSpecText().isBlank() ? "" : "(" + x.getSpecText() + ")") + "×" + x.getQuantity()).toList());
                r.setAmount(rows.stream().mapToInt(x -> nz(x.getUnitPrice()) * nz(x.getQuantity())).sum());
                if (!rows.isEmpty() && rows.stream().allMatch(x -> Boolean.TRUE.equals(x.getPaidMark()))) {
                    r.setPaid(true);
                    return r;
                }
                String payRid = requestId == null || requestId.isBlank() ? null : requestId.trim();
                if (payRid != null && payRid.length() > 36) {
                    payRid = payRid.substring(0, 36);
                }
                final String finalPayRid = payRid;
                Long payId;
                try {
                    payId = cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(
                            () -> payService.payItemsForGuest(realOrderId, BarPaymentDO.METHOD_WECHAT, null, rows.stream().map(BarOrderItemDO::getId).toList(), finalPayRid));
                    // Helium P1-5：回传金额与实时任务标题统一对齐 payItems 实际创建的收款金额（含自动抹零/优惠）
                    BarPaymentDO actualPay = payId == null ? null : paymentMapper.selectById(payId);
                    if (actualPay != null && actualPay.getAmount() != null) {
                        r.setAmount(actualPay.getAmount());
                    }
                } catch (RuntimeException e) {
                    // Helium P0-1：仅在非“操作编号重复/已有在途支付”时尝试安全清理（cancelPrepayBatchAfterChannelClosed 内部严守无待付/无已付）
                    boolean skipCleanup = e instanceof cn.iocoder.yudao.framework.common.exception.ServiceException se
                            && (REQUEST_ID_REUSED.getCode().equals(se.getCode()) || PAY_HAS_PENDING.getCode().equals(se.getCode()));
                    if (!skipCleanup) {
                        if (useChannel) {
                            try { orderService.cancelPrepayBatchAfterChannelClosed(batchId); } catch (RuntimeException ignored) {}
                        } else if (wasEmpty) {
                            try { orderService.cancelOrder(orderId, true); } catch (RuntimeException ignored) {}
                        }
                    }
                    throw e;
                }
                String staffName = staffId == null ? null : staffNameService.getNickname(staffId);
                String list = rows.stream().limit(3).map(x -> x.getProductName() + " ×" + x.getQuantity())
                        .collect(java.util.stream.Collectors.joining("、"))
                        + (rows.size() > 3 ? " 等" + rows.size() + "样" : "");
                if (useChannel) {
                    Map<String, Object> meta = new LinkedHashMap<>();
                    meta.put("kind", (wasEmpty || staffId == null) ? "order_empty" : "order_known");
                    meta.put("fromTableId", table.getId());
                    meta.put("tableNo", table.getNo());
                    meta.put("refId", rows.isEmpty() ? null : rows.get(0).getId());
                    if (wasEmpty || staffId == null) {
                        meta.put("title", table.getNo() + " 空台扫码新单 " + yuan(r.getAmount()));
                        meta.put("sub", list + " · 吧台已出单，请认领本桌");
                    } else {
                        int comm = estimateCommission(rows);
                        meta.put("title", table.getNo() + " 扫码加单 " + yuan(r.getAmount()) + " · 吧台已出单");
                        meta.put("sub", list + (comm > 0 ? " · 提成 +" + yuan(comm) : "") + " 归 " + staffName);
                    }
                    BarPayChannelService.OrderResult co;
                    try {
                        co = channelService.createGuestOrder(payId, openId, cn.iocoder.yudao.framework.common.util.json.JsonUtils.toJsonString(meta));
                    } catch (RuntimeException e) {
                        // Helium P0-1：遇到“原单已存在/付款人变更/状态已变”绝不误杀原单；且仅当 cancelPending 明确成功才清理预付批次
                        boolean keepExisting = e instanceof cn.iocoder.yudao.framework.common.exception.ServiceException se
                                && (PAY_PAYLOAD_MISMATCH.getCode().equals(se.getCode())
                                || PAYMENT_NOT_PENDING.getCode().equals(se.getCode())
                                || PAY_CHANNEL_CHANGED.getCode().equals(se.getCode())
                                || PAY_CHANNEL_IN_TX.getCode().equals(se.getCode()));
                        if (!keepExisting) {
                            boolean canceledOk = false;
                            try {
                                payService.cancelPending(payId);
                                canceledOk = true;
                            } catch (RuntimeException ignored) {
                            }
                            if (canceledOk) {
                                try { orderService.cancelPrepayBatchAfterChannelClosed(batchId); } catch (RuntimeException ignored) {}
                            }
                        }
                        throw e;
                    }
                    r.setPaid(false);
                    r.setPaymentId(payId);
                    r.setPayNo(co.getPayNo());
                    r.setChannel(co.getChannel());
                    r.setPayKind(co.getKind());
                    r.setCodeContent(co.getCodeContent());
                    r.setPayParams(co.getParams());
                    return r;
                }
                try {
                    cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(
                            () -> { payService.fakeConfirm(payId, BarPaymentDO.METHOD_WECHAT); return null; });
                } catch (RuntimeException e) {
                    payService.cancelPending(payId);
                    throw e;
                }
                r.setPaid(true);
                r.setPaymentId(payId);
                if (wasEmpty || staffId == null) {
                    liveService.add(BarLiveEventDO.KIND_QR_EMPTY, table.getNo(), realOrderId, rows.isEmpty() ? null : rows.get(0).getId(),
                            table.getNo() + " 空台扫码新单 " + yuan(r.getAmount()), list + " · 吧台已出单，请认领本桌");
                } else {
                    int comm = estimateCommission(rows);
                    liveService.add(BarLiveEventDO.KIND_QR_KNOWN, table.getNo(), realOrderId, rows.isEmpty() ? null : rows.get(0).getId(),
                            table.getNo() + " 扫码加单 " + yuan(r.getAmount()) + " · 吧台已出单",
                            list + (comm > 0 ? " · 提成 +" + yuan(comm) : "") + " 归 " + staffName);
                }
                return r;
            });
        });
    }

    // ---------- 请邻桌喝一杯（跨桌赠酒）----------
    // 这杯酒记在受赠那一桌的单上（吧台照它出），钱也收在那张单上、把这一行标成已付：受赠桌的应收、还差都不变。
    // 业绩归送酒这一桌的负责员工；这一桌没有负责员工的先空着，谁点"我来送"归谁。
    // 邻桌婉拒（店员在桌台详情里点）：这一行退掉、钱原路退回，不用退单、退款的权限（只能对赠酒这一行做）。
    // 这杯酒的原价含在受赠桌的合计里，另外记在 cross_amount 上：算受赠桌的低消时拿掉（交接文档：不计入受赠桌低消）。

    /** 能送的邻桌：别的在座的桌（有进行中的单）。只给桌号、区域、人数 */
    public List<Neighbor> neighbors(String token) {
        return atTable(token, table -> {
            Map<Long, String> areas = new HashMap<>();
            List<Neighbor> out = new ArrayList<>();
            orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                            .eq(BarOrderDO::getStatus, BarOrderDO.STATUS_OPEN).isNotNull(BarOrderDO::getOpenKey)
                            .ne(BarOrderDO::getTableId, table.getId()).orderByAsc(BarOrderDO::getTableNo))
                    .forEach(o -> {
                        if (out.stream().anyMatch(n -> n.getTableNo().equals(o.getTableNo()))) {
                            return;
                        }
                        Neighbor n = new Neighbor();
                        n.setTableNo(o.getTableNo());
                        n.setGuests(o.getGuests());
                        out.add(n);
                    });
            return out;
        });
    }

    public GiftResult gift(String token, String toTableNo, Long productId, boolean anonymous, String message, String requestId,
                           HttpServletRequest request) {
        return gift(token, toTableNo, productId, anonymous, message, requestId, null, null, request);
    }

    /** 1.0.0 Batch 1：跨桌赠酒支持真支付异步闭环（未付前 prepay=true 绝不污染受赠桌账单/低消/吧台任务） */
    public GiftResult gift(String token, String toTableNo, Long productId, boolean anonymous, String message, String requestId,
                           String wxCode, String payMode, HttpServletRequest request) {
        return atTable(token, from -> {
            shopSettingService.requireNotFrozen();
            if (!shopSettingService.isOpenNow()) {
                String hrs = BarShopSettingService.openHoursSummary(shopSettingService.get());
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("门店当前已打烊（营业时间：" + hrs + "），暂不支持扫码赠酒");
            }
            Long tenantId = TenantContextHolder.getRequiredTenantId();
            boolean useChannel = !payService.isFakePayEnabled()
                    || "channel".equalsIgnoreCase(payMode)
                    || routeService.hasExplicitEnabledRoute(tenantId, BarPayMerchantRouteDO.SCENE_GUEST_MP);
            if (!useChannel && !payService.isFakePayEnabled()) {
                throw exception(GUEST_PAY_NOT_READY);
            }
            if (useChannel && !routeService.isChannelReadyForShop(tenantId, BarPayMerchantRouteDO.SCENE_GUEST_MP)) {
                throw exception(GUEST_PAY_NOT_READY);
            }
            BarTableDO to = toTableNo == null ? null : tableMapper.selectOne(BarTableDO::getNo, toTableNo.trim());
            if (to == null || to.getId().equals(from.getId())) {
                throw exception(GUEST_GIFT_TARGET);
            }
            BarOrderDO target = ordersOn(to).stream().filter(o -> Integer.valueOf(BarOrderDO.STATUS_OPEN).equals(o.getStatus())).findFirst().orElse(null);
            if (target == null) {
                throw exception(GUEST_GIFT_TARGET);
            }
            Long fromStaff = ordersOn(from).stream().map(BarOrderDO::getStaffId).filter(Objects::nonNull).findFirst().orElse(null);
            Long acting = resolveActingUser(tenantId, fromStaff, target.getStaffId());
            if (acting == null) {
                throw exception(GUEST_PAY_NOT_READY);
            }
            String openId = (useChannel && wxCode != null && !wxCode.isBlank()) ? wxCodeService.jscode2OpenId(wxCode) : null;
            String fromLabel = anonymous ? "神秘邻桌" : from.getNo() + " 桌";
            String note = message == null || message.isBlank() ? "今晚开心" : message.trim().substring(0, Math.min(40, message.trim().length()));
            BarProductDO giftProd = productId == null ? null : productMapper.selectById(productId);
            if (giftProd == null) {
                throw exception(PRODUCT_NOT_EXISTS);
            }
            if (Objects.equals(giftProd.getProductType(), BarProductDO.TYPE_COMBO)) {
                throw exception(COMBO_CROSS_GIFT_NOT_ALLOWED);
            }
            // 1.0.9 P0-2 + P2-2 + 1.1.2 Helium P1-2：分类总闸门与单品开关同步前置校验，杜绝真通道扣款后回调炸 PAY_ORPHAN
            BarCategoryDO giftCat = giftProd.getCategoryId() == null ? null : catalogService.getCategory(giftProd.getCategoryId());
            if (Objects.equals(giftProd.getStatus(), BarProductDO.STATUS_OFF)
                    || Boolean.FALSE.equals(giftProd.getAllowSale())
                    || (giftCat != null && Boolean.FALSE.equals(giftCat.getAllowSale()))) {
                throw exception(PRODUCT_NOT_ON_SALE, giftProd.getName());
            }
            if (Boolean.FALSE.equals(giftProd.getAllowQrOrder())
                    || (giftCat != null && Boolean.FALSE.equals(giftCat.getAllowQrOrder()))) {
                throw exception(PRODUCT_NOT_FOR_QR, giftProd.getName());
            }
            List<BarProductSkuDO> gSkus = catalogService.listSkusByProductIds(List.of(giftProd.getId())).getOrDefault(giftProd.getId(), List.of());
            int priceFen;
            Long pickedGiftSkuId = null;
            if (!gSkus.isEmpty()) {
                Map<Long, BarSoldoutService.EffectiveState> stMap = soldoutService.effectiveMap(gSkus, Map.of(giftProd.getId(), giftProd));
                BarProductSkuDO activeSku = gSkus.stream()
                        .filter(s -> !Objects.equals(s.getStatus(), BarProductSkuDO.STATUS_OFF))
                        .filter(s -> !Boolean.FALSE.equals(s.getSellable()))
                        .filter(s -> !stMap.getOrDefault(s.getId(), BarSoldoutService.EffectiveState.NORMAL).isSoldOut())
                        .findFirst().orElse(null);
                if (activeSku == null) {
                    throw exception(PRODUCT_NOT_ON_SALE, giftProd.getName());
                }
                pickedGiftSkuId = activeSku.getId();
                priceFen = nz(activeSku.getPrice());
            } else {
                if (!Integer.valueOf(BarProductDO.STATUS_ON_SALE).equals(giftProd.getStatus())) {
                    throw exception(PRODUCT_NOT_ON_SALE, giftProd.getName());
                }
                priceFen = nz(giftProd.getPrice());
            }
            final Long finalPickedGiftSkuId = pickedGiftSkuId;
            // 1.0.12 Part B2：跨桌赠酒在拉起支付前校验送酒方本桌可见性（受赠桌回调落单走 placeOrderForCrossGift 防孤儿单）
            cn.iocoder.yudao.module.bar.dal.dataobject.BarTableRuleDO fromRule = tableRuleService.getRule(from.getId());
            if (!tableRuleService.isProductVisible(fromRule, giftProd.getId())) {
                throw exception(TABLE_PRODUCT_HIDDEN, giftProd.getName());
            }
            // 1.3.0 Slice 3 (Carbon P0-2 + Helium P1-4)：跨桌赠酒在创建真通道订单或落受赠桌批次前统一强校微信扫码点单开关
            payMethodService.resolveForScanOrder(BarPaymentDO.METHOD_WECHAT, null);
            // Helium P0-#3：真通道跨桌赠酒走独立支付意图（bar_pay_channel_txn），付款前绝不往受赠桌 B2 落批次/明细/待付单，彻底杜绝恶意锁死邻桌结账
            if (useChannel) {
                BarProductDO prod = giftProd;
                // 1.0.5 Batch 3：跨桌赠酒核算默认做法加价并校验无未填必选做法，同时锁定 recipeOptionIds 到 gift_intent 防止履约差价
                BarRecipeService.ResolvedRecipes giftRecipes = recipeService.resolveForOrder(prod, null);
                priceFen = Math.addExact(priceFen, giftRecipes.getExtraUnit());
                if (priceFen <= 0) {
                    throw exception(PAY_NOTHING_TO_PAY);
                }
                String giftRid = requestId == null || requestId.isBlank() ? null : requestId.trim();
                if (giftRid != null && giftRid.length() > 64) {
                    giftRid = giftRid.substring(0, 64);
                }
                Map<String, Object> meta = new LinkedHashMap<>();
                meta.put("kind", "gift_intent");
                meta.put("fromTableId", from.getId());
                meta.put("targetOrderId", target.getId());
                meta.put("tableNo", to.getNo());
                meta.put("productId", prod.getId());
                if (finalPickedGiftSkuId != null) {
                    meta.put("skuId", finalPickedGiftSkuId);
                }
                // 始终显式锁定 recipeOptionIds（即便为空列表 [] 也写入），防止回调落单前后台新设付费默认做法导致价格漂移误变孤儿单
                meta.put("recipeOptionIds", giftRecipes.getCanonicalOptionIds());
                meta.put("drinkName", prod.getName());
                meta.put("fromStaffId", fromStaff);
                meta.put("actingUserId", acting);
                meta.put("fromLabel", fromLabel);
                meta.put("message", note);
                meta.put("price", priceFen);
                BarPayChannelService.OrderResult co = channelService.createGiftIntentOrder(
                        target.getId(), to.getNo(), priceFen, openId,
                        cn.iocoder.yudao.framework.common.util.json.JsonUtils.toJsonString(meta), giftRid);
                GiftResult r = new GiftResult();
                r.setTargetNo(to.getNo());
                r.setDrinkName(prod.getName());
                r.setPrice(co.getAmount() != null ? co.getAmount() : priceFen);
                r.setFromLabel(fromLabel);
                r.setMessage(note);
                r.setPaid(false);
                r.setPaymentId(null);
                r.setPayNo(co.getPayNo());
                r.setChannel(co.getChannel());
                r.setPayKind(co.getKind());
                r.setCodeContent(co.getCodeContent());
                r.setPayParams(co.getParams());
                return r;
            }
            return asUser(acting, tenantId, request, () -> {
                BarOrderService.PlaceItem one = new BarOrderService.PlaceItem();
                one.setProductId(productId);
                if (finalPickedGiftSkuId != null) {
                    one.setSkuId(finalPickedGiftSkuId);
                }
                one.setQuantity(1);
                Long batchId = cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(
                        () -> orderService.placeOrderForCrossGift(target.getId(), List.of(one), requestId, fromLabel, note));
                BarOrderItemDO row = itemMapper.selectOne(new LambdaQueryWrapperX<BarOrderItemDO>()
                        .eq(BarOrderItemDO::getBatchId, batchId).orderByAsc(BarOrderItemDO::getId).last("LIMIT 1"));
                GiftResult r = new GiftResult();
                r.setTargetNo(to.getNo());
                r.setDrinkName(row.getProductName());
                r.setPrice(nz(row.getUnitPrice()));
                r.setFromLabel(fromLabel);
                r.setMessage(note);
                if (Boolean.TRUE.equals(row.getPaidMark())) {
                    r.setPaid(true);
                    return r;
                }
                itemMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<BarOrderItemDO>()
                        .eq(BarOrderItemDO::getId, row.getId())
                        .set(BarOrderItemDO::getOrderedBy, fromStaff)
                        .set(BarOrderItemDO::getCrossFrom, fromLabel)
                        .set(BarOrderItemDO::getCrossNote, note));
                String payRid = requestId == null || requestId.isBlank() ? null : requestId.trim();
                if (payRid != null && payRid.length() > 36) {
                    payRid = payRid.substring(0, 36);
                }
                final String finalPayRid = payRid;
                Long payId = cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(
                        () -> payService.payItemsForGuest(row.getOrderId(), BarPaymentDO.METHOD_WECHAT, null, List.of(row.getId()), finalPayRid));
                try {
                    cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(
                            () -> { payService.fakeConfirm(payId, BarPaymentDO.METHOD_WECHAT); return null; });
                } catch (RuntimeException e) {
                    payService.cancelPending(payId);
                    throw e;
                }
                r.setPaid(true);
                r.setPaymentId(payId);
                addCross(row.getOrderId(), r.getPrice());
                liveService.add(BarLiveEventDO.KIND_GIFT, to.getNo(), row.getOrderId(), row.getId(),
                        "跨桌赠酒 · " + fromLabel + " → " + to.getNo(),
                        row.getProductName() + " ×1（已付 " + yuan(r.getPrice()) + " · 附言：" + note + "）");
                return r;
            });
        });
    }

    public PayStatusResult payStatus(String token, Long paymentId, boolean syncChannel) {
        return payStatus(token, paymentId, null, syncChannel);
    }

    /**
     * 1.0.0 Batch 1（Helium P1-#4）：客人支付结果轮询（支持 paymentId 或 payNo）。
     * 1. 强属主校验：只允许查询由当前桌码发起的支付（guestMeta.fromTableId == table.id 或 order.tableId == table.id），彻底封死跨桌 IDOR；
     * 2. sync=true 走 3 秒单流水 Redis 冷却，防止恶意高频刷上游通道查单配额。
     */
    public PayStatusResult payStatus(String token, Long paymentId, String payNo, boolean syncChannel) {
        return atTable(token, table -> {
            boolean hasPayNo = payNo != null && !payNo.isBlank();
            if (!hasPayNo && (paymentId == null || paymentId <= 0L)) {
                throw exception(PAYMENT_NOT_EXISTS);
            }
            // Helium P1-1：严禁混传 A1 的 paymentId + B2 的 payNo 绕过属主校验
            BarPayChannelTxnDO txn;
            BarPaymentDO p;
            if (hasPayNo) {
                txn = channelService.payTxnByNo(payNo);
                if (txn == null) {
                    throw exception(PAYMENT_NOT_EXISTS);
                }
                if (paymentId != null && paymentId > 0 && !paymentId.equals(txn.getPaymentId())) {
                    throw exception(PAYMENT_NOT_EXISTS);
                }
                p = (txn.getPaymentId() != null && txn.getPaymentId() > 0) ? paymentMapper.selectById(txn.getPaymentId()) : null;
            } else {
                p = paymentMapper.selectById(paymentId);
                txn = channelService.payTxnEntity(paymentId, null);
                if (txn == null && p == null) {
                    throw exception(PAYMENT_NOT_EXISTS);
                }
            }
            // 严格属主校验：guestMeta 含 fromTableId 时只认 fromTableId，不再回退到 p.orderId（防止受赠桌越权看送酒方支付状态）
            boolean hasFromMeta = false;
            boolean owned = false;
            if (txn != null && txn.getGuestMeta() != null) {
                com.fasterxml.jackson.databind.JsonNode meta = cn.iocoder.yudao.framework.common.util.json.JsonUtils.parseTreeQuietly(txn.getGuestMeta());
                if (meta != null && meta.has("fromTableId") && !meta.get("fromTableId").isNull()) {
                    hasFromMeta = true;
                    owned = table.getId().equals(meta.get("fromTableId").asLong());
                }
            }
            if (!hasFromMeta && p != null && p.getOrderId() != null) {
                BarOrderDO ord = orderMapper.selectById(p.getOrderId());
                owned = ord != null && table.getId().equals(ord.getTableId());
            }
            if (!owned) {
                throw exception(PAYMENT_NOT_EXISTS);
            }
            if (syncChannel && txn != null && txn.getStatus() == BarPayChannelTxnDO.PAY_PENDING) {
                boolean allowSync = false;
                try {
                    allowSync = Boolean.TRUE.equals(stringRedisTemplate.opsForValue().setIfAbsent(
                            "bar:guest:sync:" + txn.getTxnNo(), "1", java.time.Duration.ofSeconds(3)));
                } catch (RuntimeException ignored) {
                }
                if (allowSync) {
                    try {
                        channelService.syncByPayNo(txn.getTxnNo());
                    } catch (RuntimeException ignored) {
                    }
                    txn = channelService.payTxnEntity(paymentId, txn.getTxnNo());
                    if (txn != null && txn.getPaymentId() != null && txn.getPaymentId() > 0) {
                        p = paymentMapper.selectById(txn.getPaymentId());
                    } else if (paymentId != null && paymentId > 0) {
                        p = paymentMapper.selectById(paymentId);
                    }
                }
            }
            boolean paid = (p != null && Integer.valueOf(BarPaymentDO.STATUS_RECEIVED).equals(p.getStatus()))
                    || (txn != null && Integer.valueOf(BarPayChannelTxnDO.PAY_PAID).equals(txn.getStatus()));
            boolean orphan = txn != null && Integer.valueOf(BarPayChannelTxnDO.PAY_ORPHAN).equals(txn.getStatus());
            boolean canceled = !paid && !orphan && (
                    (p != null && Integer.valueOf(BarPaymentDO.STATUS_CANCELED).equals(p.getStatus()))
                            || (txn != null && Integer.valueOf(BarPayChannelTxnDO.PAY_CLOSED).equals(txn.getStatus())));
            PayStatusResult out = new PayStatusResult();
            out.setPaymentId(p != null ? p.getId() : (txn != null && txn.getPaymentId() != null && txn.getPaymentId() > 0 ? txn.getPaymentId() : paymentId));
            out.setPayNo(txn != null ? txn.getTxnNo() : payNo);
            out.setPaid(paid);
            out.setCanceled(canceled);
            out.setOrphan(orphan);
            out.setStatusText(out.isPaid() ? "已支付 · 吧台已出单"
                    : out.isOrphan() ? "支付已扣款但受赠桌/本桌已结账，已通知门店原路退回"
                    : out.isCanceled() ? "支付已取消" : "等待支付确认中");
            return out;
        });
    }

    /** 选出在职可用的技术代理操作人（优先负责员工 → 目标桌员工 → 店主 → 本店任一在职账号，避免回退到已停用账号） */
    private Long resolveActingUser(Long tenantId, Long primaryStaffId, Long secondaryStaffId) {
        if (primaryStaffId != null) return primaryStaffId;
        if (secondaryStaffId != null) return secondaryStaffId;
        TenantDO shop = tenantService.getTenant(tenantId);
        if (shop != null && shop.getContactUserId() != null) {
            cn.iocoder.yudao.module.system.dal.dataobject.user.AdminUserDO u =
                    cn.iocoder.yudao.framework.datapermission.core.util.DataPermissionUtils.executeIgnore(
                            () -> adminUserMapper.selectById(shop.getContactUserId()));
            if (u != null && Integer.valueOf(0).equals(u.getStatus())) {
                return u.getId();
            }
        }
        cn.iocoder.yudao.module.system.dal.dataobject.user.AdminUserDO any =
                cn.iocoder.yudao.framework.datapermission.core.util.DataPermissionUtils.executeIgnore(
                        () -> adminUserMapper.selectOne(new LambdaQueryWrapperX<cn.iocoder.yudao.module.system.dal.dataobject.user.AdminUserDO>()
                                .eq(cn.iocoder.yudao.module.system.dal.dataobject.user.AdminUserDO::getStatus, 0)
                                .orderByAsc(cn.iocoder.yudao.module.system.dal.dataobject.user.AdminUserDO::getId)
                                .last("LIMIT 1")));
        return any != null ? any.getId() : (shop == null ? null : shop.getContactUserId());
    }

    /** 店员点了"我来送"：这杯赠酒还没人名下的（送酒那一桌没有负责员工），归送的人 */
    /** 顶部任务点了认领 / 查看：标成已处理；是跨桌赠酒的，这杯酒还没人名下就归点的这个人。一个事务做完。回做没做成（别人先点了是假） */
    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public boolean handleEvent(Long eventId) {
        BarLiveEventDO e = liveService.get(eventId);
        // 待收现金不能用"认领"划掉（钱没收就没了）：只能走吧台确认入箱或者撤掉
        if (e != null && BarCashCallService.KIND_CASH.equals(e.getKind())) {
            return false;
        }
        boolean mine = liveService.handle(eventId);
        if (mine && e != null && BarLiveEventDO.KIND_GIFT.equals(e.getKind())) {
            giftDelivered(e.getRefId(), cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils.getLoginUserId());
        }
        return mine;
    }

    public void giftDelivered(Long itemId, Long staffId) {
        if (itemId == null || staffId == null) {
            return;
        }
        itemMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<BarOrderItemDO>()
                .eq(BarOrderItemDO::getId, itemId).isNotNull(BarOrderItemDO::getCrossFrom).isNull(BarOrderItemDO::getOrderedBy)
                .set(BarOrderItemDO::getOrderedBy, staffId));
    }

    /** 邻桌婉拒：钱原路退回送酒的人，这一行退掉。只能对赠酒这一行做；通道收的钱走 refundWithLocal 先空跑本地再调通道。返回退了多少分 */
    public int declineGift(Long itemId) {
        BarOrderItemDO seen = itemId == null ? null : itemMapper.selectById(itemId);
        int left = seen == null ? 0 : nz(seen.getQuantity()) - nz(seen.getVoidQuantity());
        if (seen == null || seen.getCrossFrom() == null || left <= 0) {
            throw exception(GUEST_GIFT_ITEM);
        }
        // 1.0.8 必改 12：未送达允许任意服务员现场婉拒退回；一旦已认领送达，必须具备退款 + 退单双权限（前置快速拦截 + 事务内 FOR UPDATE 复核杜绝 TOCTOU）
        if (liveService.isGiftDelivered(seen.getOrderId(), itemId, false)) {
            permService.requireRefund();
            permService.requireVoid();
        }
        BarPaymentDO payment = paymentMapper.selectOne(new LambdaQueryWrapperX<BarPaymentDO>()
                .eq(BarPaymentDO::getOrderId, seen.getOrderId()).eq(BarPaymentDO::getMarkItems, String.valueOf(itemId))
                .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED).last("LIMIT 1"));
        int amount = payment == null ? 0 : payment.getAmount() - nz(payment.getRefundedAmount());
        String why = "邻桌婉拒赠酒";
        String reqId = "gift-decline-" + itemId;
        Runnable checkItemOnly = () -> {
            BarOrderItemDO cur = itemMapper.selectById(itemId);
            if (cur == null || cur.getCrossFrom() == null || nz(cur.getQuantity()) - nz(cur.getVoidQuantity()) != left) {
                throw exception(GUEST_GIFT_ITEM);
            }
        };
        Runnable checkStillOpen = () -> {
            checkItemOnly.run();
            if (liveService.isGiftDelivered(seen.getOrderId(), itemId, true)) {
                permService.requireRefund();
                permService.requireVoid();
            }
        };
        Integer back = payService.refundWithLocal(payment == null ? null : payment.getId(), amount, why, reqId, checkStillOpen, prep -> {
            payService.lockOpenOrder(seen.getOrderId());
            // 1.0.8 P1-2：仅在非通道或干跑阶段（出款前）校验送达权限；一旦真通道已出款（prep != null && !prep.dry()），
            // 严禁因并发认领送达抛权限异常回滚已出款的本地退款与赠酒作废（防钱退酒不作废双损）
            if (prep == null || prep.dry()) {
                checkStillOpen.run();
            } else {
                checkItemOnly.run();
            }
            if (amount > 0) {
                payService.refund(payment.getId(), amount, why, reqId, null, null, prep);
            }
            adjustService.voidPaidItem(itemId, left, why, reqId, true);
            syncCrossAmount(seen.getOrderId());
            return amount;
        });
        return back == null ? 0 : back;
    }

    /**
     * 已经付掉的一行酒（客人扫码自己付的、按品分账付掉的）原路退：这一行的钱从付它的那一笔里退回去，这一行退掉。返回退了多少分。
     * 2026-12-10 加的（Gemini 验收第 4 项），0.6.9 接 refundWithLocal（通道收的钱先空跑本地再调通道）。要退款 + 退单双权限。
     * 钱和酒都没了，这一行自然不再算谁的业绩和提成；退款、退品各记一条，风控日志里看得到。
     * 邻桌送的酒不走这里（走 declineGift）；单子已经结清的不走这里（到订单里原位全退）。
     */
    public int refundPaidItem(Long itemId, String reason) {
        permService.requireRefund();
        permService.requireVoid();
        BarOrderItemDO seen = itemId == null ? null : itemMapper.selectById(itemId);
        if (seen != null && BarOrderItemDO.kindOf(seen.getKind()) == BarOrderItemDO.KIND_IN_SET) {
            throw exception(GROUPON_ITEM_LOCKED);
        }
        int left = seen == null ? 0 : nz(seen.getQuantity()) - nz(seen.getVoidQuantity());
        if (seen == null || !Boolean.TRUE.equals(seen.getPaidMark()) || seen.getCrossFrom() != null || left <= 0) {
            throw exception(SPLIT_ITEM_NOT_PAID);
        }
        // P0-2a：换品后生成的新明细涉及跨原收款/补差收款多笔链路，统一走「退品审批 + 手动分渠道原路退款」避免退 ¥0 或漏退原款
        if (seen.getSwapRequestId() != null) {
            throw exception(SWAP_REFUND_USE_MANUAL);
        }
        String why = reason == null || reason.isBlank() ? "已付酒水原路退款" : reason.trim();
        String id = String.valueOf(itemId);
        BarPaymentDO payment = paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                        .eq(BarPaymentDO::getOrderId, seen.getOrderId()).eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED)
                        .isNotNull(BarPaymentDO::getMarkItems).orderByDesc(BarPaymentDO::getId)).stream()
                .filter(x -> java.util.Arrays.asList(x.getMarkItems().split(",")).contains(id)).findFirst().orElse(null);
        int amount = paidItemRefundAmount(payment, seen);
        String reqId = "paid-item-" + itemId;
        Runnable checkStillOpen = () -> {
            BarOrderItemDO cur = itemMapper.selectById(itemId);
            if (cur == null || !Boolean.TRUE.equals(cur.getPaidMark()) || cur.getCrossFrom() != null
                    || nz(cur.getQuantity()) - nz(cur.getVoidQuantity()) != left) {
                throw exception(SPLIT_ITEM_NOT_PAID);
            }
            // Carbon P0-1：调外部支付通道退款前先校存酒等退单前置钩子（含套餐子杯已存酒检查），杜绝通道已退钱但本地退单被拦截造成资金流失
            adjustService.checkVoidBeforeRefund(seen.getOrderId(), itemId, left);
            BarPaymentDO curPay = payment == null ? null : paymentMapper.selectById(payment.getId());
            if (paidItemRefundAmount(curPay, cur) != amount) {
                throw exception(PAY_CHANNEL_REFUND_RETRY);
            }
        };
        Integer back = payService.refundWithLocal(payment == null ? null : payment.getId(), amount, why, reqId, checkStillOpen, prep -> {
            if (prep == null) {
                payService.lockOpenOrder(seen.getOrderId());
                checkStillOpen.run();
            }
            if (amount > 0) {
                payService.refund(payment.getId(), amount, why, reqId, null, null, prep);
            }
            adjustService.voidPaidItem(itemId, left, why, reqId, null);
            return amount;
        });
        return back == null ? 0 : back;
    }

    /**
     * 按品分账或扫码自付的一行酒实际该退多少分（与 BarPayService.payItems 对称）：
     * 扣除行级预设优惠 promoOff，并在该笔收款经过整单折扣/抹零封顶（amount < 明细原价和）时按各未退明细净权重精确分摊到分。
     */
    private int paidItemRefundAmount(BarPaymentDO payment, BarOrderItemDO target) {
        if (payment == null || target == null) {
            return 0;
        }
        int paymentLeft = Math.max(0, nz(payment.getAmount()) - nz(payment.getRefundedAmount()));
        if (paymentLeft <= 0) {
            return 0;
        }
        Map<Long, Integer> weights = new java.util.LinkedHashMap<>();
        String mark = payment.getMarkItems();
        if (mark != null && !mark.isBlank()) {
            for (String raw : mark.split(",")) {
                Long mid;
                try {
                    mid = Long.valueOf(raw.trim());
                } catch (NumberFormatException ignored) {
                    continue;
                }
                BarOrderItemDO it = mid.equals(target.getId()) ? target : itemMapper.selectById(mid);
                if (it == null) {
                    continue;
                }
                int charge = Math.max(0, nz(it.getQuantity()) - nz(it.getVoidQuantity()) - nz(it.getGiftQuantity()));
                if (charge <= 0) {
                    continue;
                }
                weights.put(mid, Math.max(0, nz(it.getUnitPrice()) * charge - nz(it.getPromoOff()) - nz(it.getMemberPriceOff())));
            }
        }
        if (!weights.containsKey(target.getId())) {
            int charge = Math.max(0, nz(target.getQuantity()) - nz(target.getVoidQuantity()) - nz(target.getGiftQuantity()));
            if (charge <= 0) {
                return 0;
            }
            weights.put(target.getId(), Math.max(0, nz(target.getUnitPrice()) * charge - nz(target.getPromoOff()) - nz(target.getMemberPriceOff())));
        }
        int sumW = weights.values().stream().mapToInt(Integer::intValue).sum();
        if (sumW <= 0) {
            return 0;
        }
        int pool = Math.min(paymentLeft, sumW);
        return BarShareService.allocate(pool, weights).getOrDefault(target.getId(), 0);
    }

    private void addCross(Long orderId, int delta) {
        orderMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<BarOrderDO>()
                .eq(BarOrderDO::getId, orderId).setSql("cross_amount = GREATEST(0, cross_amount + (" + delta + "))"));
    }

    /** 锁单后按当前仍未退的邻桌赠酒明细精确重算 cross_amount，彻底杜绝并发累减漂移 */
    private void syncCrossAmount(Long orderId) {
        int cross = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                        .eq(BarOrderItemDO::getOrderId, orderId).isNotNull(BarOrderItemDO::getCrossFrom)).stream()
                .mapToInt(x -> nz(x.getUnitPrice()) * Math.max(0, nz(x.getQuantity()) - nz(x.getVoidQuantity()) - nz(x.getGiftQuantity())))
                .sum();
        orderMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<BarOrderDO>()
                .eq(BarOrderDO::getId, orderId).set(BarOrderDO::getCrossAmount, Math.max(0, cross)));
    }

    @Data
    public static class Neighbor {
        private String tableNo;
        private Integer guests;
    }

    @Data
    public static class GiftResult {
        private String targetNo;
        private String drinkName;
        /** 单位：分 */
        private int price;
        private String fromLabel;
        private String message;
        /** 1.0.0 Batch 1：是否已当场完成支付（真通道异步模式为 false，需拉起支付后轮询 payStatus） */
        private boolean paid;
        private Long paymentId;
        private String payNo;
        private String channel;
        private String payKind;
        private String codeContent;
        private Map<String, String> payParams;
    }

    @Data
    public static class PayStatusResult {
        private Long paymentId;
        private String payNo;
        private boolean paid;
        private boolean canceled;
        private boolean orphan;
        private String statusText;
    }

    /** 临时当成某个人在做（只在客人下单这一条路上用），做完把"现在是谁"清掉 */
    private <T> T asUser(Long userId, Long tenantId, HttpServletRequest request, Supplier<T> work) {
        LoginUser user = new LoginUser();
        user.setId(userId);
        user.setUserType(UserTypeEnum.ADMIN.getValue());
        user.setTenantId(tenantId);
        try {
            SecurityFrameworkUtils.setLoginUser(user, request);
            return work.get();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private static String yuan(int fen) {
        return fen % 100 == 0 ? "¥" + fen / 100 : "¥" + String.format("%.2f", fen / 100.0);
    }

    @Data
    public static class OrderResult {
        private String tableNo;
        private List<String> names;
        /** 这一轮付了多少，单位：分 */
        private int amount;
        /** 1.0.0 Batch 1：是否已当场完成支付（真通道异步模式为 false，需拉起 wx.requestPayment 或扫码并轮询 payStatus） */
        private boolean paid;
        private Long paymentId;
        private String payNo;
        private String channel;
        private String payKind;
        private String codeContent;
        private Map<String, String> payParams;
    }

    /** 呼叫服务：在店员的顶部任务里加一条。同一张桌同时最多挂 5 条 */
    public void call(String token, String text) {
        String what = text == null ? "" : text.trim();
        if (what.isEmpty()) {
            throw exception(GUEST_CALL_EMPTY);
        }
        String shortText = what.length() > 30 ? what.substring(0, 30) : what;
        atTable(token, table -> {
            shopSettingService.requireNotFrozen();
            if (liveService.openCount(table.getNo(), BarLiveEventDO.KIND_CALL) >= BarLiveService.MAX_OPEN_PER_TABLE) {
                throw exception(GUEST_CALL_TOO_MANY);
            }
            List<BarOrderDO> orders = ordersOn(table);
            liveService.add(BarLiveEventDO.KIND_CALL, table.getNo(), orders.isEmpty() ? null : orders.get(0).getId(), null,
                    table.getNo() + " 呼叫服务 · " + shortText, "客人扫码呼叫");
            return null;
        });
    }

    /** 这张桌名下的存酒：开台时店员填的熟客尾号对得上的、存着的。没填尾号是空（客人要找店员） */
    public List<WineCard> wines(String token) {
        return atTable(token, table -> {
            List<WineCard> out = new ArrayList<>();
            String tail = tailOf(table);
            if (tail == null) {
                return out;
            }
            for (BarWineDO w : winesOf(tail)) {
                WineCard c = new WineCard();
                c.setId(w.getId());
                c.setProductName(w.getProductName());
                c.setCustomerName(w.getCustomerName());
                c.setRemain(w.getRemain());
                c.setLocker(w.getLocker());
                c.setDaysLeft(w.getExpireAt() == null ? null : (int) ChronoUnit.DAYS.between(LocalDate.now(), w.getExpireAt()));
                c.setRequested(pickupOpen(w.getId()));
                out.add(c);
            }
            return out;
        });
    }

    /** 申请取存酒：在店员的顶部任务里加一条"我来取"。同一瓶酒已经挂着申请的，不重复加 */
    public void requestPickup(String token, Long wineId) {
        atTable(token, table -> {
            shopSettingService.requireNotFrozen();
            String tail = tailOf(table);
            BarWineDO wine = tail == null ? null : winesOf(tail).stream().filter(w -> w.getId().equals(wineId)).findFirst().orElse(null);
            if (wine == null) {
                throw exception(GUEST_WINE_INVALID);
            }
            if (!pickupOpen(wineId)) {
                List<BarOrderDO> orders = ordersOn(table);
                liveService.add(BarLiveEventDO.KIND_WINE, table.getNo(), orders.isEmpty() ? null : orders.get(0).getId(), wineId,
                        table.getNo() + " 申请取存酒 · " + (wine.getLocker() == null ? "" : wine.getLocker() + " ") + wine.getProductName(),
                        wine.getCustomerName() + "（尾号 " + tail + " · 余 " + (nz(wine.getRemain()) >= 100 ? "未开封" : nz(wine.getRemain()) / 10 + " 成") + "）");
            }
            return null;
        });
    }

    private String tailOf(BarTableDO table) {
        return ordersOn(table).stream().map(BarOrderDO::getCustomerTail).filter(Objects::nonNull).findFirst().orElse(null);
    }

    private List<BarWineDO> winesOf(String tail) {
        return wineMapper.selectList(new LambdaQueryWrapperX<BarWineDO>()
                .eq(BarWineDO::getStatus, BarWineDO.STATUS_STORED).likeLeft(BarWineDO::getCustomerPhone, tail)
                .orderByAsc(BarWineDO::getExpireAt));
    }

    private boolean pickupOpen(Long wineId) {
        return eventMapper.selectCount(new LambdaQueryWrapperX<BarLiveEventDO>()
                .eq(BarLiveEventDO::getKind, BarLiveEventDO.KIND_WINE).eq(BarLiveEventDO::getRefId, wineId)
                .eq(BarLiveEventDO::getStatus, BarLiveEventDO.STATUS_OPEN)) > 0;
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }

    @Data
    public static class Menu {
        private String shopName;
        /** 1.1.0 Batch 1：客人端门店公开资料（地址/坐标/电话/营业时段/公告/证照图/是否营业中） */
        private BarShopSettingService.ShopProfileDTO shopInfo;
        private boolean openNow;
        private String tableNo;
        /** 这张桌的负责员工。没开台、没指定是空 */
        private String staffName;
        private List<Cat> categories;
        private List<Drink> products;
        /** 刚才喝过的那一款。没有是空 */
        private Long lastProductId;
        /** 客人能不能自己下单付款（接上支付通道以前是假） */
        private boolean canOrder;
    }

    @Data
    public static class Cat {
        private Long id;
        private String name;
        /** 1.5.0 #14 分类图标图片 URL */
        private String iconUrl;
        /** 1.5.0 #15 分类商品展示布局：1=小图 2=商品大图 3=两列图 4=无图 */
        private Integer displayMode;
    }

    @Data
    public static class Drink {
        private Long id;
        private Long categoryId;
        private Integer productType;
        private String name;
        private String enName;
        private String picUrl;
        private String intro;
        /** 单位：分 */
        private Integer price;
        private String flavor;
        /** 酒感、甜度、清爽，1 到 5。没填是空 */
        private Integer strength;
        private Integer sweetness;
        private Integer freshness;
        private List<BarProductDO.SpecGroup> specs;
        private List<BarRecipeService.RecipeGroupVO> recipes;
        private List<DrinkSku> skus;
        private Long defaultAvailSkuId;
        private boolean soldOut;
        private Integer remainQty;
        private String soldOutReason;
        private String windowText;
        /** 置顶（主理人推荐） */
        private boolean featured;
        /** 1.0.12 Part B2（新增#5b）：本桌该商品限点份数（null=不限） */
        private Integer tableMaxQty;
        /** 1.0.5 Batch 4B：店内商品套餐分组与可用态 */
        private List<BarComboService.ComboGroupResp> comboGroups;
        private Boolean comboAvailable;
        private Boolean comboDefaultSoldOut;
        private String comboUnavailableReason;
    }

    @Data
    public static class DrinkSku {
        private Long id;
        private String name;
        private Integer price;
        private Boolean isDefault;
        private boolean soldOut;
        private Integer remainQty;
        private String soldOutReason;
        private String windowText;
    }

    @Data
    public static class Bill {
        private String tableNo;
        private List<Line> lines;
        /** 单上的酒还差多少没付，单位：分 */
        private int unpaid;
    }

    @Data
    public static class Line {
        private String name;
        private String spec;
        private int quantity;
        /** 单位：分。送的是 0 */
        private int amount;
        private boolean gift;
        private boolean paid;
        /** 邻桌送的：谁送的（"A3 桌"或者"一位朋友"）。不是送的是空 */
        private String crossFrom;
    }

    @Data
    public static class WineCard {
        private Long id;
        private String productName;
        private String customerName;
        /** 100 是没开封，别的是几成 × 10 */
        private Integer remain;
        private String locker;
        private Integer daysLeft;
        /** 已经申请了取酒、店员还没处理 */
        private boolean requested;
    }

    /**
     * 这几行酒照现在的提成规则大概提多少（分）：指定了每份多少的酒款按份算，别的按全店比例。只是任务条上给店员看一眼的估数，
     * 真正的提成等这张单结清以后由 BarPerfService 算（打折、退单都会变）。没开通业绩提成、还没定规则是 0。
     */
    private int estimateCommission(List<BarOrderItemDO> rows) {
        if (!moduleService.isOn(cn.iocoder.yudao.module.bar.enums.BarModules.PERF)) {
            return 0;
        }
        cn.iocoder.yudao.module.bar.dal.dataobject.BarCommissionRuleDO rule = perfService.currentRule();
        if (rule == null) {
            return 0;
        }
        java.util.Map<Long, cn.iocoder.yudao.module.bar.dal.dataobject.BarCommissionRuleDO.Fixed> byPid = new java.util.HashMap<>();
        if (rule.getProducts() != null) {
            rule.getProducts().forEach(f -> {
                if (f != null && f.getProductId() != null) {
                    byPid.put(f.getProductId(), f);
                }
            });
        }
        int defRate = rule.getRateBp() == null ? 0 : rule.getRateBp();
        long sum = 0;
        for (BarOrderItemDO x : rows) {
            if (Boolean.FALSE.equals(x.getCountMktPerf())) {
                continue;
            }
            cn.iocoder.yudao.module.bar.dal.dataobject.BarCommissionRuleDO.Fixed fp = x.getProductId() == null ? null : byPid.get(x.getProductId());
            if (fp != null && !fp.isRateMode() && fp.getAmount() != null) {
                sum += (long) fp.getAmount() * nz(x.getQuantity());
            } else {
                int bp = (fp != null && fp.isRateMode()) ? (fp.getRateBp() == null ? 0 : fp.getRateBp()) : defRate;
                sum += Math.round((double) nz(x.getUnitPrice()) * nz(x.getQuantity()) * bp / 10000.0);
            }
        }
        // 估数取到整元（原型上写的是 +¥7）
        return (int) (Math.round(sum / 100.0) * 100);
    }

}
