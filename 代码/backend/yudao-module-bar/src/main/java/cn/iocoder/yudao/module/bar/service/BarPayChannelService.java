package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.common.enums.UserTypeEnum;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.security.core.LoginUser;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarLiveEventDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderBatchDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderItemDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPayChannelTxnDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPayMerchantRouteDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPaymentDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderBatchMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderItemMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarPayChannelTxnMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarPaymentMapper;
import cn.iocoder.yudao.module.bar.service.paychannel.BarPayChannel;
import cn.iocoder.yudao.module.bar.service.paychannel.BarPayChannelMock;
import cn.iocoder.yudao.module.system.dal.dataobject.tenant.TenantDO;
import cn.iocoder.yudao.module.system.service.tenant.TenantService;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.Callable;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 支付通道的适配层（0.6.8 立；1.0.0 Batch 1 升级为“一店一特约号动态路由 + 客人真支付异步闭环 + 补偿查单 + 孤儿单安全原路退 + 防跳码监控”）。
 *
 * 铁律：
 * 1. 下单时将 (channel, config_key, sub_mch_id) 永久快照在 bar_pay_channel_txn；切通道绝不影响历史单退款/查单/关单；
 * 2. 验签通过后强核对 sub_mch_id == txn.subMchId（防跨商户串户）；
 * 3. settlePaid 仅终态业务拒绝码转 PAY_ORPHAN，可重试异常（锁冲突、临时故障）一律抛出让通道重发；
 * 4. 孤儿单原路退走 lockById + callingUntil + kind=3 + 固定退款号 R...，严禁双退与已入账误退；
 * 5. 调通道外部接口严禁在数据库事务内（requireNoTx）。
 */
@Slf4j
@Service
public class BarPayChannelService implements BarPayChannelHook {

    private static final SecureRandom RANDOM = new SecureRandom();
    public static final int NOTIFY_MAX_BYTES = 64 * 1024;
    static final int CALLING_SECONDS = 60;
    /** 微信 prepay_id 拉起参数缓存有效期（分钟，低于微信 2 小时上限） */
    static final int PAYLOAD_TTL_MINUTES = 90;
    /** 补偿查单指数退避秒表：30s -> 60s -> 120s -> 300s -> 900s -> 3600s */
    private static final int[] QUERY_BACKOFF_SECONDS = {30, 60, 120, 300, 900, 3600};
    /** 客人自助扫码支付超时自动关单分钟数 */
    private static final int GUEST_PAY_TIMEOUT_MINUTES = 10;
    /** 店员收款码超时自动关单分钟数 */
    private static final int POS_PAY_TIMEOUT_MINUTES = 30;
    /** 仅以下终态业务拒绝码允许把通道已付流水标成 PAY_ORPHAN；其余错误一律抛给通道重试 */
    private static final Set<Integer> TERMINAL_ORPHAN_CODES = Set.of(
            PAYMENT_NOT_PENDING.getCode(),
            PAYMENT_NOT_EXISTS.getCode(),
            ORDER_NOT_OPEN.getCode(),
            ORDER_NOT_EXISTS.getCode(),
            PAY_NOTHING_TO_PAY.getCode(),
            PAY_AMOUNT_TOO_MUCH.getCode(),
            PAY_METHOD_DISABLED.getCode()
    );

    @Value("${BARPOS_PAY_CHANNEL:mock}")
    private String configured;

    @Value("${BARPOS_PAY_NOTIFY_RATE_PER_MIN:" + cn.iocoder.yudao.module.bar.framework.BarPayNotifyGuard.DEFAULT_PER_MIN + "}")
    private int notifyRatePerMin;

    @Autowired
    private List<BarPayChannel> channels;
    @Resource
    private BarPayChannelRouteService routeService;
    @Resource
    private BarPayChannelTxnMapper txnMapper;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private BarMcpWebhookService mcpWebhookService;
    @Resource
    private BarPaymentMapper paymentMapper;
    @Resource
    private BarOrderMapper orderMapper;
    @Resource
    private BarOrderItemMapper itemMapper;
    @Resource
    private BarOrderBatchMapper batchMapper;
    @Resource
    private BarPayService payService;
    @Resource
    @Lazy
    private BarOrderService orderService;
    @Resource
    @Lazy
    private BarSubscriptionService subscriptionService;
    @Resource
    @Lazy
    private BarMemberService memberService;
    @Resource
    @Lazy
    private BarCreditStatusService creditStatusService;
    @Resource
    private BarLiveService liveService;
    @Resource
    private TenantService tenantService;
    @Resource
    private PlatformTransactionManager transactionManager;

    private TransactionTemplate freshTx;
    private TransactionTemplate txTemplate;

    @PostConstruct
    public void init() {
        txTemplate = new TransactionTemplate(transactionManager);
        freshTx = new TransactionTemplate(transactionManager);
        freshTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        BarPayChannel ch = find(activeCode());
        if (ch == null) {
            log.error("==================== 支付通道配置不对：BARPOS_PAY_CHANNEL 只能是已注册通道。后端照常启动，出码走通道、退通道收的钱时会报错 ====================");
        } else if (!BarPayChannelMock.CODE.equals(ch.code())) {
            log.warn("==================== 支付通道：{}（{}） ====================", ch.code(),
                    ch.notReadyReason() == null ? "配置齐了" : ch.notReadyReason());
        } else {
            log.info("支付通道：mock（模拟）；到账通知入口：{}", ch.notifyOffReason() == null ? "开着（配了测试密钥）" : "关着");
        }
    }

    private String activeCode() {
        return configured == null || configured.isBlank() ? BarPayChannelMock.CODE : configured.trim().toLowerCase();
    }

    private BarPayChannel find(String code) {
        return routeService.findChannel(code);
    }

    private BarPayChannel.RouteContext routeOf(BarPayChannelTxnDO txn) {
        return new BarPayChannel.RouteContext(
                txn.getChannel(),
                txn.getConfigKey() == null || txn.getConfigKey().isBlank() ? "default" : txn.getConfigKey(),
                txn.getSubMchId(),
                txn.getChannelAppId());
    }

    // ========== 现在用的哪个通道 ==========

    public Info info() {
        Long tid = TenantContextHolder.getTenantId();
        BarPayChannel.RouteContext shopRoute = routeService.resolveForShop(tid, BarPayMerchantRouteDO.SCENE_DEFAULT);
        BarPayChannel ch = find(shopRoute.channelCode());
        Info info = new Info();
        info.setChannel(shopRoute.channelCode());
        info.setConfigKey(shopRoute.safeConfigKey());
        info.setSubMchId(shopRoute.subMchId());
        info.setReady(ch != null && ch.notReadyReason(shopRoute) == null && (!ch.isRealChannel() || shopRoute.subMchId() != null));
        info.setReason(ch == null ? PAY_CHANNEL_UNKNOWN.getMsg()
                : (ch.notReadyReason(shopRoute) != null ? ch.notReadyReason(shopRoute)
                : (ch.isRealChannel() && shopRoute.subMchId() == null ? PAY_ROUTE_SUB_MCH_REQUIRED.getMsg() : null)));
        info.setNotifyOpen(ch != null && ch.notifyOffReason(shopRoute.safeConfigKey()) == null);
        info.setNotifyRatePerMin(notifyRatePerMin);
        info.setNotifyMaxBytes(NOTIFY_MAX_BYTES);
        List<Info.One> all = new ArrayList<>();
        for (BarPayChannel c : channels) {
            Info.One one = new Info.One();
            one.setCode(c.code());
            one.setRealChannel(c.isRealChannel());
            one.setActive(c == ch);
            one.setReady(c.notReadyReason() == null);
            one.setReason(c.notReadyReason());
            one.setNotifyOpen(c.notifyOffReason() == null);
            one.setNotifyPath("/admin-api/bar/pay/notify/" + c.code());
            all.add(one);
        }
        info.setChannels(all);
        return info;
    }

    // ========== 下单（支持按店/场景动态路由 + 路由快照 + 防跨人复用 payload） ==========

    public OrderResult createOrder(Long paymentId, String guestId) {
        return createOrderInternal(paymentId, guestId, BarPayMerchantRouteDO.SCENE_POS_QR, BarPayChannelTxnDO.BIZ_ORDER, null);
    }

    /**
     * 1.0.0 Batch 2（5A）：平台自有 SaaS 订阅 H5 下单（biz_scene=3, config_key="platform", payment_id=0）。
     * 收进平台自有主商户号，绝不混入门店营业额、绝不计入门店达标流水与代理分润。
     */
    public OrderResult createPlatformSaasOrder(Long tenantId, Long billId, String billNo, int amountFen, String metaJson) {
        requireNoTx();
        return TenantUtils.execute(tenantId, () -> {
            BarPayChannel.RouteContext route = routeService.resolveForPlatformSaas();
            BarPayChannel ch = find(route.channelCode());
            if (ch == null) {
                throw exception(PAY_CHANNEL_UNKNOWN);
            }
            String rid = cut("saas-" + billNo, 64);
            BarPayChannelTxnDO txn = txnMapper.selectOne(new LambdaQueryWrapperX<BarPayChannelTxnDO>()
                    .eq(BarPayChannelTxnDO::getKind, BarPayChannelTxnDO.KIND_PAY)
                    .eq(BarPayChannelTxnDO::getIntentReqOnce, rid)
                    .last("LIMIT 1"));
            boolean newlyInserted = false;
            if (txn == null) {
                ch.requireReady(route);
                txn = new BarPayChannelTxnDO();
                txn.setKind(BarPayChannelTxnDO.KIND_PAY);
                txn.setTxnNo(newNo("P"));
                txn.setChannel(ch.code());
                txn.setConfigKey(route.safeConfigKey());
                txn.setSubMchId(route.subMchId());
                txn.setChannelAppId(route.channelAppId());
                txn.setBizScene(BarPayChannelTxnDO.BIZ_SAAS_SUB);
                txn.setOrderId(billId == null ? 0L : billId);
                txn.setPaymentId(0L);
                txn.setPayOnce(null);
                txn.setAmount(amountFen);
                txn.setStatus(BarPayChannelTxnDO.PAY_PENDING);
                txn.setRequestId(rid);
                txn.setIntentReqOnce(rid);
                txn.setNextQueryAt(LocalDateTime.now().plusSeconds(QUERY_BACKOFF_SECONDS[0]));
                txn.setQueryCount(0);
                txn.setGuestMeta(metaJson);
                txn.setOrphanRefundStatus(BarPayChannelTxnDO.ORPHAN_REFUND_NONE);
                try {
                    txnMapper.insert(txn);
                    newlyInserted = true;
                } catch (DuplicateKeyException e) {
                    txn = txnMapper.selectOne(new LambdaQueryWrapperX<BarPayChannelTxnDO>()
                            .eq(BarPayChannelTxnDO::getKind, BarPayChannelTxnDO.KIND_PAY)
                            .eq(BarPayChannelTxnDO::getIntentReqOnce, rid)
                            .last("LIMIT 1"));
                    if (txn == null) throw e;
                }
            }
            if (!newlyInserted) {
                if (!Objects.equals(txn.getAmount(), amountFen) || !Integer.valueOf(BarPayChannelTxnDO.BIZ_SAAS_SUB).equals(txn.getBizScene())) {
                    throw exception(REQUEST_ID_REUSED);
                }
                if (txn.getStatus() != BarPayChannelTxnDO.PAY_PENDING) {
                    throw exception(PAYMENT_NOT_PENDING);
                }
            }
            BarPayChannel.CreateResult result = null;
            boolean expired = txn.getPayloadExpireAt() != null && txn.getPayloadExpireAt().isBefore(LocalDateTime.now());
            if (!expired) {
                result = readPayload(txn.getPayload());
            } else if (txn.getPayload() != null) {
                throw exception(PAY_PAYLOAD_MISMATCH);
            }
            if (result == null) {
                BarPayChannel chSnap = find(txn.getChannel());
                if (chSnap == null) throw exception(PAY_CHANNEL_UNKNOWN);
                result = chSnap.createOrder(new BarPayChannel.CreateReq(
                        txn.getTxnNo(), txn.getAmount(), billId == null ? 0L : billId, "SAAS", BarPaymentDO.METHOD_WECHAT, null, routeOf(txn)));
                String payload = writePayload(result);
                if (payload != null) {
                    txnMapper.update(null, new LambdaUpdateWrapper<BarPayChannelTxnDO>()
                            .eq(BarPayChannelTxnDO::getId, txn.getId())
                            .isNull(BarPayChannelTxnDO::getPayload)
                            .set(BarPayChannelTxnDO::getPayload, payload)
                            .set(BarPayChannelTxnDO::getPayloadExpireAt, LocalDateTime.now().plusMinutes(PAYLOAD_TTL_MINUTES)));
                }
            }
            OrderResult out = new OrderResult();
            out.setChannel(txn.getChannel());
            out.setSubMchId(txn.getSubMchId());
            out.setPayNo(txn.getTxnNo());
            out.setAmount(txn.getAmount());
            out.setKind(result.kind());
            out.setCodeContent(result.codeContent());
            out.setParams(result.params() == null ? Map.of() : result.params());
            return out;
        });
    }

    /**
     * 1.0.0 Batch 2（4C）：真实支付通道会员扫码储值下单（biz_scene=2, payment_id=0）。
     * 走门店特约商户号路由；到账回调后原子入账 bar_member_txn（带 channel_txn_no），自动计入免单达标流水与代理净流水。
     */
    public OrderResult createMemberTopupOrder(int amountFen, Integer method, String guestId, String metaJson, String requestId) {
        requireNoTx();
        Long tenantId = TenantContextHolder.getTenantId();
        BarPayChannel.RouteContext route = routeService.resolveForShop(tenantId, BarPayMerchantRouteDO.SCENE_POS_QR);
        BarPayChannel ch = find(route.channelCode());
        if (ch == null) {
            throw exception(PAY_CHANNEL_UNKNOWN);
        }
        String openidHash = (guestId == null || guestId.isBlank()) ? null : sha256(guestId.trim());
        String rid = (requestId == null || requestId.isBlank()) ? null : cut("mt-" + requestId.trim(), 64);
        BarPayChannelTxnDO txn = null;
        boolean newlyInserted = false;
        if (rid != null) {
            txn = txnMapper.selectOne(new LambdaQueryWrapperX<BarPayChannelTxnDO>()
                    .eq(BarPayChannelTxnDO::getKind, BarPayChannelTxnDO.KIND_PAY)
                    .eq(BarPayChannelTxnDO::getIntentReqOnce, rid)
                    .last("LIMIT 1"));
        }
        if (txn == null) {
            ch.requireReady(route);
            txn = new BarPayChannelTxnDO();
            txn.setKind(BarPayChannelTxnDO.KIND_PAY);
            txn.setTxnNo(newNo("P"));
            txn.setChannel(ch.code());
            txn.setConfigKey(route.safeConfigKey());
            txn.setSubMchId(route.subMchId());
            txn.setChannelAppId(route.channelAppId());
            txn.setBizScene(BarPayChannelTxnDO.BIZ_MEMBER_TOPUP);
            txn.setOrderId(0L);
            txn.setPaymentId(0L);
            txn.setPayOnce(null);
            txn.setAmount(amountFen);
            txn.setStatus(BarPayChannelTxnDO.PAY_PENDING);
            txn.setRequestId(rid);
            txn.setIntentReqOnce(rid);
            txn.setNextQueryAt(LocalDateTime.now().plusSeconds(QUERY_BACKOFF_SECONDS[0]));
            txn.setQueryCount(0);
            txn.setPayerOpenidHash(openidHash);
            txn.setGuestMeta(metaJson);
            txn.setOrphanRefundStatus(BarPayChannelTxnDO.ORPHAN_REFUND_NONE);
            try {
                txnMapper.insert(txn);
                newlyInserted = true;
            } catch (DuplicateKeyException e) {
                if (rid == null) throw e;
                txn = txnMapper.selectOne(new LambdaQueryWrapperX<BarPayChannelTxnDO>()
                        .eq(BarPayChannelTxnDO::getKind, BarPayChannelTxnDO.KIND_PAY)
                        .eq(BarPayChannelTxnDO::getIntentReqOnce, rid)
                        .last("LIMIT 1"));
                if (txn == null) throw e;
            }
        }
        if (!newlyInserted) {
            if (!Objects.equals(txn.getAmount(), amountFen)
                    || !Integer.valueOf(BarPayChannelTxnDO.BIZ_MEMBER_TOPUP).equals(txn.getBizScene())
                    || !Objects.equals(txn.getGuestMeta(), metaJson)) {
                throw exception(REQUEST_ID_REUSED);
            }
            if (txn.getStatus() != BarPayChannelTxnDO.PAY_PENDING) {
                throw exception(PAYMENT_NOT_PENDING);
            }
            if (txn.getPayerOpenidHash() != null && !txn.getPayerOpenidHash().equals(openidHash)) {
                throw exception(PAY_PAYLOAD_MISMATCH);
            }
        }
        BarPayChannel.CreateResult result = null;
        boolean expired = txn.getPayloadExpireAt() != null && txn.getPayloadExpireAt().isBefore(LocalDateTime.now());
        if (!expired) {
            result = readPayload(txn.getPayload());
        } else if (txn.getPayload() != null) {
            throw exception(PAY_PAYLOAD_MISMATCH);
        }
        if (result == null) {
            BarPayChannel chSnap = find(txn.getChannel());
            if (chSnap == null) throw exception(PAY_CHANNEL_UNKNOWN);
            int payMethod = (method != null && isScan(method)) ? method : BarPaymentDO.METHOD_WECHAT;
            result = chSnap.createOrder(new BarPayChannel.CreateReq(
                    txn.getTxnNo(), txn.getAmount(), 0L, "储值", payMethod, guestId, routeOf(txn)));
            String payload = writePayload(result);
            if (payload != null) {
                txnMapper.update(null, new LambdaUpdateWrapper<BarPayChannelTxnDO>()
                        .eq(BarPayChannelTxnDO::getId, txn.getId())
                        .isNull(BarPayChannelTxnDO::getPayload)
                        .set(BarPayChannelTxnDO::getPayload, payload)
                        .set(BarPayChannelTxnDO::getPayloadExpireAt, LocalDateTime.now().plusMinutes(PAYLOAD_TTL_MINUTES)));
            }
        }
        OrderResult out = new OrderResult();
        out.setChannel(txn.getChannel());
        out.setSubMchId(txn.getSubMchId());
        out.setPayNo(txn.getTxnNo());
        out.setAmount(txn.getAmount());
        out.setKind(result.kind());
        out.setCodeContent(result.codeContent());
        out.setParams(result.params() == null ? Map.of() : result.params());
        return out;
    }

    /**
     * 1.6.0 #18：挂账状况线上微信/支付宝通道回款下单（biz_scene=4, payment_id=0）。
     * 到账后由 fulfillCreditRepayIntent 原子记入 bar_credit_tab(待审核) 与 bar_credit_repay_log，
     * 绝不写 bar_payment，确保绝不计入当日营业实收与盲盘现金；撤销时走 refundChannelIntentByTxnNo 原路退回。
     */
    public OrderResult createCreditRepayOrder(Long tabId, Long orderId, int amountFen, Integer method, String metaJson, String requestId) {
        requireNoTx();
        Long tenantId = TenantContextHolder.getTenantId();
        BarPayChannel.RouteContext route = routeService.resolveForShop(tenantId, BarPayMerchantRouteDO.SCENE_POS_QR);
        BarPayChannel ch = find(route.channelCode());
        if (ch == null) {
            throw exception(PAY_CHANNEL_UNKNOWN);
        }
        String rawRid = (requestId == null || requestId.isBlank()) ? null : ("cr-" + requestId.trim());
        String rid = rawRid == null ? null : (rawRid.length() <= 64 ? rawRid : ("crh-" + BarExcelSecurity.sha256Hex(rawRid).substring(0, 60)));
        BarPayChannelTxnDO txn = null;
        boolean newlyInserted = false;
        if (rid != null) {
            txn = txnMapper.selectOne(new LambdaQueryWrapperX<BarPayChannelTxnDO>()
                    .eq(BarPayChannelTxnDO::getKind, BarPayChannelTxnDO.KIND_PAY)
                    .eq(BarPayChannelTxnDO::getIntentReqOnce, rid)
                    .last("LIMIT 1"));
        }
        if (txn == null) {
            ch.requireReady(route);
            txn = new BarPayChannelTxnDO();
            txn.setKind(BarPayChannelTxnDO.KIND_PAY);
            txn.setTxnNo(newNo("P"));
            txn.setChannel(ch.code());
            txn.setConfigKey(route.safeConfigKey());
            txn.setSubMchId(route.subMchId());
            txn.setChannelAppId(route.channelAppId());
            txn.setBizScene(BarPayChannelTxnDO.BIZ_CREDIT_REPAY);
            txn.setOrderId(orderId == null ? 0L : orderId);
            txn.setPaymentId(0L);
            txn.setPayOnce(null);
            txn.setAmount(amountFen);
            txn.setStatus(BarPayChannelTxnDO.PAY_PENDING);
            txn.setRequestId(rid);
            txn.setIntentReqOnce(rid);
            txn.setNextQueryAt(LocalDateTime.now().plusSeconds(QUERY_BACKOFF_SECONDS[0]));
            txn.setQueryCount(0);
            txn.setGuestMeta(metaJson);
            txn.setOrphanRefundStatus(BarPayChannelTxnDO.ORPHAN_REFUND_NONE);
            try {
                txnMapper.insert(txn);
                newlyInserted = true;
            } catch (DuplicateKeyException e) {
                if (rid == null) throw e;
                txn = txnMapper.selectOne(new LambdaQueryWrapperX<BarPayChannelTxnDO>()
                        .eq(BarPayChannelTxnDO::getKind, BarPayChannelTxnDO.KIND_PAY)
                        .eq(BarPayChannelTxnDO::getIntentReqOnce, rid)
                        .last("LIMIT 1"));
                if (txn == null) throw e;
            }
        }
        if (!newlyInserted) {
            if (!Objects.equals(txn.getAmount(), amountFen)
                    || !Integer.valueOf(BarPayChannelTxnDO.BIZ_CREDIT_REPAY).equals(txn.getBizScene())
                    || !Objects.equals(txn.getGuestMeta(), metaJson)) {
                throw exception(REQUEST_ID_REUSED);
            }
            if (txn.getStatus() != BarPayChannelTxnDO.PAY_PENDING) {
                throw exception(PAYMENT_NOT_PENDING);
            }
        }
        BarPayChannel.CreateResult result = null;
        boolean expired = txn.getPayloadExpireAt() != null && txn.getPayloadExpireAt().isBefore(LocalDateTime.now());
        if (!expired) {
            result = readPayload(txn.getPayload());
        } else if (txn.getPayload() != null) {
            throw exception(PAY_PAYLOAD_MISMATCH);
        }
        if (result == null) {
            BarPayChannel chSnap = find(txn.getChannel());
            if (chSnap == null) throw exception(PAY_CHANNEL_UNKNOWN);
            int payMethod = (method != null && isScan(method)) ? method : BarPaymentDO.METHOD_WECHAT;
            result = chSnap.createOrder(new BarPayChannel.CreateReq(
                    txn.getTxnNo(), txn.getAmount(), orderId == null ? 0L : orderId, "挂账回款", payMethod, null, routeOf(txn)));
            String payload = writePayload(result);
            if (payload != null) {
                txnMapper.update(null, new LambdaUpdateWrapper<BarPayChannelTxnDO>()
                        .eq(BarPayChannelTxnDO::getId, txn.getId())
                        .isNull(BarPayChannelTxnDO::getPayload)
                        .set(BarPayChannelTxnDO::getPayload, payload)
                        .set(BarPayChannelTxnDO::getPayloadExpireAt, LocalDateTime.now().plusMinutes(PAYLOAD_TTL_MINUTES)));
            }
        }
        OrderResult out = new OrderResult();
        out.setChannel(txn.getChannel());
        out.setSubMchId(txn.getSubMchId());
        out.setPayNo(txn.getTxnNo());
        out.setAmount(txn.getAmount());
        out.setKind(result.kind());
        out.setCodeContent(result.codeContent());
        out.setParams(result.params() == null ? Map.of() : result.params());
        return out;
    }

    /** 根据通道流水主键查商户侧流水号（供挂账回款撤销记录退款流水号） */
    public String txnNoOf(Long txnId) {
        if (txnId == null) return null;
        BarPayChannelTxnDO row = txnMapper.selectById(txnId);
        return row == null ? null : row.getTxnNo();
    }

    /** 1.6.0 L3 P0-2：幂等重放（ticket.txnId()==null）时二次确认存在已记账退款流水并回传其流水号（fail-closed） */
    public String recordedRefundTxnNoOf(String payTxnNo, String requestId) {
        if (payTxnNo == null || payTxnNo.isBlank() || requestId == null || requestId.isBlank()) {
            return null;
        }
        String rid = cut(requestId.trim(), 64);
        BarPayChannelTxnDO row = txnMapper.selectOne(new LambdaQueryWrapperX<BarPayChannelTxnDO>()
                .eq(BarPayChannelTxnDO::getPayTxnNo, payTxnNo)
                .eq(BarPayChannelTxnDO::getKind, BarPayChannelTxnDO.KIND_REFUND)
                .eq(BarPayChannelTxnDO::getRequestId, rid)
                .eq(BarPayChannelTxnDO::getStatus, BarPayChannelTxnDO.REFUND_RECORDED)
                .last("LIMIT 1"));
        return row == null ? null : row.getTxnNo();
    }

    /**
     * 1.0.0 Batch 2（4C）：撤销真实通道扫码储值时在事务外原路退回通道资金（kind=2, biz_scene=2）。
     * 使用原储值通道快照 RouteContext，带 lockById + callingUntil 防并发双退。
     */
    public Ticket refundChannelIntentByTxnNo(String payTxnNo, int amountFen, String reason, String requestId) {
        requireNoTx();
        BarPayChannelTxnDO pay = payTxnByNo(payTxnNo);
        if (pay == null || pay.getStatus() != BarPayChannelTxnDO.PAY_PAID) {
            return null;
        }
        if (amountFen <= 0 || amountFen > pay.getAmount()) {
            throw exception(PAY_AMOUNT_TOO_MUCH);
        }
        BarPayChannel ch = find(pay.getChannel());
        if (ch == null) {
            throw exception(PAY_CHANNEL_UNKNOWN);
        }
        String rid = (requestId == null || requestId.isBlank()) ? null : cut(requestId.trim(), 64);
        BarPayChannelTxnDO row = freshTx.execute(tx -> {
            txnMapper.lockById(pay.getId());
            List<BarPayChannelTxnDO> refunds = txnMapper.selectList(new LambdaQueryWrapperX<BarPayChannelTxnDO>()
                    .eq(BarPayChannelTxnDO::getPayTxnNo, pay.getTxnNo())
                    .eq(BarPayChannelTxnDO::getKind, BarPayChannelTxnDO.KIND_REFUND)
                    .orderByAsc(BarPayChannelTxnDO::getId));
            if (rid != null && refunds.stream().anyMatch(r -> rid.equals(r.getRequestId())
                    && r.getStatus() == BarPayChannelTxnDO.REFUND_RECORDED)) {
                return null;
            }
            // Helium R3 P1-1：已明确判失败的 rid 绝不允许重提上游通道（杜绝陈旧重试绕过解冻触发双花）
            if (rid != null && refunds.stream().anyMatch(r -> rid.equals(r.getRequestId())
                    && r.getStatus() == BarPayChannelTxnDO.REFUND_FAILED)) {
                throw exception(PAY_CHANNEL_REFUND_FAILED, "该退款编号已拒退，请使用新编号重新发起");
            }
            int already = refunds.stream()
                    .filter(r -> r.getStatus() == BarPayChannelTxnDO.REFUND_RECORDED)
                    .mapToInt(r -> r.getAmount() == null ? 0 : r.getAmount()).sum();
            if (already + amountFen > pay.getAmount()) {
                throw exception(PAY_AMOUNT_TOO_MUCH);
            }
            BarPayChannelTxnDO open = refunds.stream()
                    .filter(r -> r.getStatus() == BarPayChannelTxnDO.REFUND_PENDING
                            || r.getStatus() == BarPayChannelTxnDO.REFUND_CHANNEL_DONE)
                    .findFirst().orElse(null);
            LocalDateTime now = LocalDateTime.now();
            if (open != null) {
                if (open.getAmount() != amountFen) {
                    throw exception(PAY_CHANNEL_REFUND_OPEN, yuan(open.getAmount()));
                }
                if (open.getStatus() == BarPayChannelTxnDO.REFUND_PENDING) {
                    if (open.getCallingUntil() != null && open.getCallingUntil().isAfter(now)) {
                        throw exception(PAY_CHANNEL_REFUND_BUSY);
                    }
                    LocalDateTime until = now.plusSeconds(CALLING_SECONDS);
                    txnMapper.update(null, new LambdaUpdateWrapper<BarPayChannelTxnDO>()
                            .eq(BarPayChannelTxnDO::getId, open.getId()).set(BarPayChannelTxnDO::getCallingUntil, until));
                    open.setCallingUntil(until);
                }
                return open;
            }
            BarPayChannelTxnDO created = new BarPayChannelTxnDO();
            created.setKind(BarPayChannelTxnDO.KIND_REFUND);
            created.setTxnNo(newNo("R"));
            created.setPayTxnNo(pay.getTxnNo());
            created.setChannel(pay.getChannel());
            created.setConfigKey(pay.getConfigKey());
            created.setSubMchId(pay.getSubMchId());
            created.setChannelAppId(pay.getChannelAppId());
            created.setBizScene(pay.getBizScene());
            created.setOrderId(pay.getOrderId());
            created.setPaymentId(0L);
            created.setAmount(amountFen);
            created.setStatus(BarPayChannelTxnDO.REFUND_PENDING);
            created.setRequestId(rid);
            created.setCallingUntil(now.plusSeconds(CALLING_SECONDS));
            txnMapper.insert(created);
            return created;
        });
        if (row == null) {
            return new Ticket(null);
        }
        if (row.getStatus() == BarPayChannelTxnDO.REFUND_CHANNEL_DONE) {
            return new Ticket(row.getId());
        }
        BarPayChannel.RefundResult result;
        try {
            result = ch.refund(new BarPayChannel.RefundReq(row.getTxnNo(), pay.getTxnNo(), pay.getChannelTradeNo(),
                    amountFen, pay.getAmount(), reason == null || reason.isBlank() ? "会员扫码储值撤销原路退款" : reason, routeOf(pay)));
        } catch (ServiceException e) {
            if (PAY_CHANNEL_REFUND_UNKNOWN.getCode().equals(e.getCode())) {
                releaseRefund(row.getId());
                throw e;
            }
            closeRefund(row.getId(), BarPayChannelTxnDO.REFUND_FAILED, null, e.getMessage());
            throw e;
        } catch (RuntimeException e) {
            releaseRefund(row.getId());
            throw exception(PAY_CHANNEL_REFUND_UNKNOWN);
        }
        if (result == null) {
            releaseRefund(row.getId());
            throw exception(PAY_CHANNEL_REFUND_UNKNOWN);
        }
        if (result.status() == BarPayChannel.Status.CLOSED) {
            closeRefund(row.getId(), BarPayChannelTxnDO.REFUND_FAILED, null, "通道说没退成");
            throw exception(PAY_CHANNEL_REFUND_FAILED, "通道说没退成");
        }
        // Opus P1-1：退款返回 PENDING/PROCESSING 严禁当场标已退并记本地账，锁住原退款号并挂补偿查单
        if (result.status() != BarPayChannel.Status.SUCCESS) {
            markRefundProcessing(row.getId(), result.channelRefundNo());
            throw exception(PAY_CHANNEL_REFUND_UNKNOWN);
        }
        closeRefund(row.getId(), BarPayChannelTxnDO.REFUND_CHANNEL_DONE, result.channelRefundNo(), null);
        return new Ticket(row.getId());
    }

    /** 1.0.0 Batch 1：客人扫码真支付下单（走 SCENE_GUEST_MP 路由并携带支付成功后回调元数据） */
    public OrderResult createGuestOrder(Long paymentId, String guestId, String guestMetaJson) {
        return createOrderInternal(paymentId, guestId, BarPayMerchantRouteDO.SCENE_GUEST_MP, BarPayChannelTxnDO.BIZ_ORDER, guestMetaJson);
    }

    /**
     * 1.0.0 Batch 1（Helium P0-#3）：跨桌赠酒独立待付意图下单！
     * 未付前绝不往受赠桌 B2 写 bar_order_batch / bar_order_item / bar_payment（绝不锁死 B2 结账、绝不虚涨 B2 未结余额），
     * 仅建独立 bar_pay_channel_txn(payment_id=0, pay_once=null)，到账回调后原子落到 B2；若 B2 已结清/撤台则自动转 PAY_ORPHAN。
     */
    public OrderResult createGiftIntentOrder(Long targetOrderId, String targetTableNo, int amountFen,
                                             String guestId, String guestMetaJson, String requestId) {
        requireNoTx();
        Long tenantId = TenantContextHolder.getTenantId();
        BarPayChannel.RouteContext route = routeService.resolveForShop(tenantId, BarPayMerchantRouteDO.SCENE_GUEST_MP);
        BarPayChannel ch = find(route.channelCode());
        if (ch == null) {
            throw exception(PAY_CHANNEL_UNKNOWN);
        }
        String openidHash = (guestId == null || guestId.isBlank()) ? null : sha256(guestId.trim());
        String rid = (requestId == null || requestId.isBlank()) ? null : cut(requestId.trim(), 64);
        BarPayChannelTxnDO txn = null;
        boolean newlyInserted = false;
        if (rid != null) {
            txn = txnMapper.selectOne(new LambdaQueryWrapperX<BarPayChannelTxnDO>()
                    .eq(BarPayChannelTxnDO::getKind, BarPayChannelTxnDO.KIND_PAY)
                    .eq(BarPayChannelTxnDO::getIntentReqOnce, rid)
                    .last("LIMIT 1"));
        }
        if (txn == null) {
            ch.requireReady(route);
            txn = new BarPayChannelTxnDO();
            txn.setKind(BarPayChannelTxnDO.KIND_PAY);
            txn.setTxnNo(newNo("P"));
            txn.setChannel(ch.code());
            txn.setConfigKey(route.safeConfigKey());
            txn.setSubMchId(route.subMchId());
            txn.setChannelAppId(route.channelAppId());
            txn.setBizScene(BarPayChannelTxnDO.BIZ_ORDER);
            txn.setOrderId(targetOrderId);
            txn.setPaymentId(0L);
            txn.setPayOnce(null);
            txn.setAmount(amountFen);
            txn.setStatus(BarPayChannelTxnDO.PAY_PENDING);
            txn.setRequestId(rid);
            txn.setIntentReqOnce(rid);
            txn.setNextQueryAt(LocalDateTime.now().plusSeconds(QUERY_BACKOFF_SECONDS[0]));
            txn.setQueryCount(0);
            txn.setPayerOpenidHash(openidHash);
            txn.setGuestMeta(guestMetaJson);
            txn.setOrphanRefundStatus(BarPayChannelTxnDO.ORPHAN_REFUND_NONE);
            try {
                txnMapper.insert(txn);
                newlyInserted = true;
            } catch (DuplicateKeyException e) {
                if (rid == null) {
                    throw e;
                }
                txn = txnMapper.selectOne(new LambdaQueryWrapperX<BarPayChannelTxnDO>()
                        .eq(BarPayChannelTxnDO::getKind, BarPayChannelTxnDO.KIND_PAY)
                        .eq(BarPayChannelTxnDO::getIntentReqOnce, rid)
                        .last("LIMIT 1"));
                if (txn == null) {
                    throw e;
                }
            }
        }
        // Helium P1-1：无论初次命中还是并发 DuplicateKeyException 回查，一律必经参数比对、待付状态与付款人一致性三道强校验
        if (!newlyInserted) {
            verifyGiftIntentMatch(txn, targetOrderId, amountFen, guestMetaJson);
            if (txn.getStatus() != BarPayChannelTxnDO.PAY_PENDING) {
                throw exception(PAYMENT_NOT_PENDING);
            }
            if (txn.getPayerOpenidHash() != null && !txn.getPayerOpenidHash().equals(openidHash)) {
                throw exception(PAY_PAYLOAD_MISMATCH);
            }
        }
        BarPayChannel.CreateResult result = null;
        boolean expired = txn.getPayloadExpireAt() != null && txn.getPayloadExpireAt().isBefore(LocalDateTime.now());
        if (!expired) {
            result = readPayload(txn.getPayload());
        } else if (txn.getPayload() != null) {
            throw exception(PAY_PAYLOAD_MISMATCH);
        }
        if (result == null) {
            BarPayChannel chSnap = find(txn.getChannel());
            if (chSnap == null) throw exception(PAY_CHANNEL_UNKNOWN);
            result = chSnap.createOrder(new BarPayChannel.CreateReq(
                    txn.getTxnNo(), txn.getAmount(), targetOrderId, targetTableNo, BarPaymentDO.METHOD_WECHAT, guestId, routeOf(txn)));
            String payload = writePayload(result);
            if (payload != null) {
                txnMapper.update(null, new LambdaUpdateWrapper<BarPayChannelTxnDO>()
                        .eq(BarPayChannelTxnDO::getId, txn.getId())
                        .isNull(BarPayChannelTxnDO::getPayload)
                        .set(BarPayChannelTxnDO::getPayload, payload)
                        .set(BarPayChannelTxnDO::getPayloadExpireAt, LocalDateTime.now().plusMinutes(PAYLOAD_TTL_MINUTES)));
            }
        }
        OrderResult out = new OrderResult();
        out.setChannel(txn.getChannel());
        out.setSubMchId(txn.getSubMchId());
        out.setPayNo(txn.getTxnNo());
        out.setAmount(txn.getAmount());
        out.setKind(result.kind());
        out.setCodeContent(result.codeContent());
        out.setParams(result.params() == null ? Map.of() : result.params());
        return out;
    }

    private OrderResult createOrderInternal(Long paymentId, String guestId, int routeScene, int bizScene, String guestMetaJson) {
        BarPaymentDO payment = paymentId == null ? null : paymentMapper.selectById(paymentId);
        if (payment == null) {
            throw exception(PAYMENT_NOT_EXISTS);
        }
        if (!isScan(payment.getMethod())) {
            throw exception(PAY_CHANNEL_NOT_SCAN);
        }
        if (payment.getStatus() != BarPaymentDO.STATUS_PENDING) {
            throw exception(PAYMENT_NOT_PENDING);
        }
        Long tenantId = TenantContextHolder.getTenantId();
        BarPayChannel.RouteContext route = routeService.resolveForShop(tenantId, routeScene);
        BarPayChannel ch = find(route.channelCode());
        if (ch == null) {
            throw exception(PAY_CHANNEL_UNKNOWN);
        }
        String openidHash = (guestId == null || guestId.isBlank()) ? null : sha256(guestId.trim());
        BarPayChannelTxnDO txn = payTxnOf(paymentId);
        if (txn == null) {
            ch.requireReady(route);
            txn = new BarPayChannelTxnDO();
            txn.setKind(BarPayChannelTxnDO.KIND_PAY);
            txn.setTxnNo(newNo("P"));
            txn.setChannel(ch.code());
            txn.setConfigKey(route.safeConfigKey());
            txn.setSubMchId(route.subMchId());
            txn.setChannelAppId(route.channelAppId());
            txn.setBizScene(bizScene);
            txn.setOrderId(payment.getOrderId());
            txn.setPaymentId(paymentId);
            txn.setPayOnce(paymentId);
            txn.setAmount(payment.getAmount());
            txn.setStatus(BarPayChannelTxnDO.PAY_PENDING);
            txn.setNextQueryAt(LocalDateTime.now().plusSeconds(QUERY_BACKOFF_SECONDS[0]));
            txn.setQueryCount(0);
            txn.setPayerOpenidHash(openidHash);
            txn.setGuestMeta(guestMetaJson);
            txn.setOrphanRefundStatus(BarPayChannelTxnDO.ORPHAN_REFUND_NONE);
            try {
                txnMapper.insert(txn);
            } catch (DuplicateKeyException e) {
                txn = payTxnOf(paymentId);
                if (txn == null) {
                    throw e;
                }
            }
        }
        if (!ch.code().equals(txn.getChannel())) {
            throw exception(PAY_CHANNEL_CHANGED);
        }
        if (txn.getStatus() != BarPayChannelTxnDO.PAY_PENDING) {
            throw exception(PAYMENT_NOT_PENDING);
        }
        // 防跨人（含空 wxCode 绕过）复用 prepay_id 及防过期参数（Helium P1-#7）
        if (txn.getPayerOpenidHash() != null && !txn.getPayerOpenidHash().equals(openidHash)) {
            throw exception(PAY_PAYLOAD_MISMATCH);
        }
        BarPayChannel.CreateResult result = null;
        boolean expired = txn.getPayloadExpireAt() != null && txn.getPayloadExpireAt().isBefore(LocalDateTime.now());
        if (!expired) {
            result = readPayload(txn.getPayload());
        } else if (txn.getPayload() != null) {
            throw exception(PAY_PAYLOAD_MISMATCH);
        }
        if (result == null) {
            requireNoTx();
            BarOrderDO order = orderMapper.selectById(payment.getOrderId());
            result = ch.createOrder(new BarPayChannel.CreateReq(txn.getTxnNo(), txn.getAmount(), payment.getOrderId(),
                    order == null ? null : order.getTableNo(), payment.getMethod(), guestId, routeOf(txn)));
            String payload = writePayload(result);
            LocalDateTime expireAt = LocalDateTime.now().plusMinutes(PAYLOAD_TTL_MINUTES);
            if (payload != null) {
                txnMapper.update(null, new LambdaUpdateWrapper<BarPayChannelTxnDO>()
                        .eq(BarPayChannelTxnDO::getId, txn.getId())
                        .isNull(BarPayChannelTxnDO::getPayload)
                        .set(BarPayChannelTxnDO::getPayload, payload)
                        .set(BarPayChannelTxnDO::getPayloadExpireAt, expireAt));
            }
        }
        OrderResult out = new OrderResult();
        out.setChannel(txn.getChannel());
        out.setSubMchId(txn.getSubMchId());
        out.setPayNo(txn.getTxnNo());
        out.setAmount(txn.getAmount());
        out.setKind(result.kind());
        out.setCodeContent(result.codeContent());
        out.setParams(result.params() == null ? Map.of() : result.params());
        return out;
    }

    // ========== 到账通知（支持 /notify/{channel} 与 /notify/{channel}/{configKey}） ==========

    public BarPayChannel.NotifyReply notify(String code, String body, Map<String, String> headers, HttpServletRequest request) {
        return notify(code, "default", body, headers, request);
    }

    public BarPayChannel.NotifyReply notify(String code, String configKey, String body, Map<String, String> headers, HttpServletRequest request) {
        String cfgKey = (configKey == null || configKey.isBlank()) ? "default" : configKey.trim();
        BarPayChannel ch = find(code);
        if (ch == null) {
            return new BarPayChannel.NotifyReply(404, "text/plain;charset=UTF-8", "FAIL");
        }
        if (ch.notifyOffReason(cfgKey) != null) {
            BarPayChannel.NotifyReply off = ch.reply(false, "NOTIFY_OFF");
            return new BarPayChannel.NotifyReply(404, off.contentType(), off.body());
        }
        BarPayChannel.Notify n;
        try {
            n = ch.parseNotify(cfgKey, body, headers);
        } catch (ServiceException e) {
            log.warn("[支付通道 {}/{}] 到账通知被拒：{}", ch.code(), cfgKey, e.getMessage());
            return ch.reply(false, PAY_CHANNEL_SIGN_INVALID.getCode().equals(e.getCode()) ? "SIGN_INVALID"
                    : PAY_CHANNEL_NOTIFY_OFF.getCode().equals(e.getCode()) ? "NOTIFY_OFF" : "NOTIFY_INVALID");
        } catch (RuntimeException e) {
            log.warn("[支付通道 {}/{}] 到账通知解析不了：{}", ch.code(), cfgKey, e.getClass().getSimpleName());
            return ch.reply(false, "NOTIFY_INVALID");
        }
        if (n == null || n.payNo() == null || n.status() == null) {
            return ch.reply(false, "NOTIFY_INVALID");
        }
        String digest = sha256(body);
        Map<String, Object> seat = TenantUtils.executeIgnore(
                (Callable<Map<String, Object>>) () -> txnMapper.selectSeatByTxnNo(n.payNo()));
        if (seat == null) {
            log.warn("[支付通道 {}] 到账通知里的流水号本地没有（原文摘要 {}）", ch.code(), digest);
            return ch.reply(false, "TXN_NOT_FOUND");
        }
        Long tenantId = ((Number) seat.get("tenant_id")).longValue();
        Long txnId = ((Number) seat.get("id")).longValue();
        try {
            return TenantUtils.execute(tenantId, () -> handleNotify(ch, cfgKey, tenantId, txnId, n, digest, request));
        } catch (RuntimeException e) {
            log.error("[支付通道 {}] 到账通知没处理成（流水 {}），等通道重发：{}", ch.code(), txnId, e.toString());
            return ch.reply(false, "RETRY_LATER");
        }
    }

    private BarPayChannel.NotifyReply handleNotify(BarPayChannel ch, String cfgKey, Long tenantId, Long txnId,
                                                   BarPayChannel.Notify n, String digest, HttpServletRequest request) {
        BarPayChannelTxnDO txn = txnMapper.selectById(txnId);
        if (txn == null || txn.getKind() != BarPayChannelTxnDO.KIND_PAY) {
            return ch.reply(false, "TXN_NOT_FOUND");
        }
        if (!ch.code().equals(txn.getChannel())) {
            note(txnId, "别的通道（" + ch.code() + "）发来了这一笔的通知，没认");
            log.error("[支付通道 {}] 流水 {} 是 {} 通道的，这条通知没认", ch.code(), txnId, txn.getChannel());
            return ch.reply(false, "CHANNEL_MISMATCH");
        }
        String snapCfg = txn.getConfigKey() == null || txn.getConfigKey().isBlank() ? "default" : txn.getConfigKey();
        if (!snapCfg.equalsIgnoreCase(cfgKey)) {
            note(txnId, "配置组不符：回调 " + cfgKey + "，本地 " + snapCfg);
            log.error("[支付通道 {}] 流水 {} 配置组不符：回调 {}，本地 {}", ch.code(), txnId, cfgKey, snapCfg);
            return ch.reply(false, "CONFIG_MISMATCH");
        }
        // 1.0.0 Batch 1（防二清串户强校验）：只要本地快照了 sub_mch_id，回调若带 sub_mch_id 必须严格相等；真实通道回调必带 sub_mch_id
        if (txn.getSubMchId() != null && !txn.getSubMchId().isBlank()) {
            boolean missingOnReal = ch.isRealChannel() && (n.subMchId() == null || n.subMchId().isBlank());
            boolean mismatch = n.subMchId() != null && !n.subMchId().isBlank() && !txn.getSubMchId().equals(n.subMchId().trim());
            if (missingOnReal || mismatch) {
                note(txnId, "特约商户号不符：拒绝入账（防串户）");
                log.error("[支付通道 {}] 流水 {} 特约商户号不符，已拒绝入账", ch.code(), txnId);
                return ch.reply(false, "SUB_MCH_MISMATCH");
            }
        }
        txnMapper.touchNotify(txnId, LocalDateTime.now(), digest);
        if (n.amount() != txn.getAmount()) {
            note(txnId, "金额不符：通道说 " + n.amount() + " 分，本地 " + txn.getAmount() + " 分，没入账");
            log.error("[支付通道 {}] 流水 {} 金额不符：通道说 {} 分，本地 {} 分，没入账", ch.code(), txnId, n.amount(), txn.getAmount());
            return ch.reply(false, "AMOUNT_MISMATCH");
        }
        switch (n.status()) {
            case SUCCESS -> settlePaid(ch, txn, n.channelTradeNo(), n.method(), tenantId, request);
            case CLOSED -> {
                if (txn.getGuestMeta() != null) {
                    closeAndCleanupAtomically(txn, n.channelTradeNo());
                } else {
                    markClosed(txnId, n.channelTradeNo());
                }
            }
            default -> {
            }
        }
        return ch.reply(true, null);
    }

    private void settlePaid(BarPayChannel ch, BarPayChannelTxnDO txn, String channelTradeNo, Integer method,
                            Long tenantId, HttpServletRequest impersonate) {
        if (txn.getStatus() == BarPayChannelTxnDO.PAY_PAID || txn.getStatus() == BarPayChannelTxnDO.PAY_ORPHAN) {
            return;
        }
        Long txnId = txn.getId();
        String tradeNo = cut(channelTradeNo, 64);
        JsonNode guestMeta = txn.getGuestMeta() == null ? null : JsonUtils.parseTreeQuietly(txn.getGuestMeta());
        // 1.0.0 Batch 2（5A）：平台 SaaS 订阅独立 H5 缴费到账回调（biz_scene=3）
        if (Integer.valueOf(BarPayChannelTxnDO.BIZ_SAAS_SUB).equals(txn.getBizScene())
                && (txn.getPaymentId() == null || txn.getPaymentId() == 0L)) {
            fulfillSaasSubIntent(ch, txn, guestMeta, tradeNo, tenantId);
            return;
        }
        // 1.0.0 Batch 2（4C）：门店真实支付通道会员扫码储值到账回调（biz_scene=2）
        if (Integer.valueOf(BarPayChannelTxnDO.BIZ_MEMBER_TOPUP).equals(txn.getBizScene())
                && (txn.getPaymentId() == null || txn.getPaymentId() == 0L)) {
            fulfillMemberTopupIntent(ch, txn, guestMeta, tradeNo, method, tenantId, impersonate);
            return;
        }
        // 1.6.0 #18：门店线上通道挂账回款到账回调（biz_scene=4）
        if (Integer.valueOf(BarPayChannelTxnDO.BIZ_CREDIT_REPAY).equals(txn.getBizScene())
                && (txn.getPaymentId() == null || txn.getPaymentId() == 0L)) {
            fulfillCreditRepayIntent(ch, txn, guestMeta, tradeNo, method, tenantId, impersonate);
            return;
        }
        // 1.0.0 Batch 1（Helium P0-#3）：跨桌赠酒独立意图到账回调 —— 直到钱真到账才原子写入受赠桌，未付绝不锁死受赠桌
        if (guestMeta != null && "gift_intent".equals(textOf(guestMeta, "kind"))
                && (txn.getPaymentId() == null || txn.getPaymentId() == 0L)) {
            fulfillGiftIntent(ch, txn, guestMeta, tradeNo, method, tenantId, impersonate);
            return;
        }
        Runnable markPaid = () -> {
            int rows = txnMapper.update(null, new LambdaUpdateWrapper<BarPayChannelTxnDO>()
                    .eq(BarPayChannelTxnDO::getId, txnId)
                    .in(BarPayChannelTxnDO::getStatus, BarPayChannelTxnDO.PAY_PENDING, BarPayChannelTxnDO.PAY_CLOSED)
                    .set(BarPayChannelTxnDO::getStatus, BarPayChannelTxnDO.PAY_PAID)
                    .set(BarPayChannelTxnDO::getChannelTradeNo, tradeNo)
                    .set(BarPayChannelTxnDO::getDoneAt, LocalDateTime.now())
                    .set(BarPayChannelTxnDO::getNextQueryAt, null)
                    .set(BarPayChannelTxnDO::getNote, null));
            if (rows != 1) {
                throw new IllegalStateException("通道流水 " + txnId + " 的状态变了，这次不入账");
            }
            // 1.0.0 Batch 1：跨桌赠酒到账后在同一事务内才累加受赠桌 cross_amount（未付绝不提前污染受赠桌低消）
            if (guestMeta != null && "gift".equals(textOf(guestMeta, "kind"))) {
                int price = guestMeta.has("price") ? guestMeta.get("price").asInt(0) : 0;
                if (price > 0 && txn.getOrderId() != null) {
                    orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>()
                            .eq(BarOrderDO::getId, txn.getOrderId())
                            .setSql("cross_amount = GREATEST(0, cross_amount + (" + price + "))"));
                }
            }
        };
        BarPaymentDO payment = paymentMapper.selectById(txn.getPaymentId());
        Long actor = payment == null ? null : payment.getReceivedBy();
        try {
            if (impersonate != null && actor != null) {
                asUser(actor, tenantId, impersonate, () -> cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(() -> {
                    payService.confirmReceived(txn.getPaymentId(), method, markPaid);
                    return null;
                }));
            } else {
                cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(() -> {
                    payService.confirmReceived(txn.getPaymentId(), method, markPaid);
                    return null;
                });
            }
            // 支付成功后才发客人点单 / 跨桌赠酒的顶部实时任务（未付绝不刷爆吧台屏）
            if (guestMeta != null) {
                fireGuestPostPayEvent(guestMeta, txn.getOrderId());
            }
        } catch (ServiceException e) {
            BarPayChannelTxnDO now = txnMapper.selectById(txnId);
            if (now != null && now.getStatus() == BarPayChannelTxnDO.PAY_PAID) {
                return;
            }
            // 1.0.0 Batch 1 修复 Helium P0 雷：仅明确终态业务拒绝码才转 PAY_ORPHAN，其余异常（锁超时、临时冲突等）必须抛回让通道重试！
            if (!TERMINAL_ORPHAN_CODES.contains(e.getCode())) {
                log.warn("[支付通道 {}] 流水 {} 入账遇可重试业务异常(code={})，回退重试不误标孤儿：{}",
                        ch.code(), txnId, e.getCode(), e.getMessage());
                throw e;
            }
            int rows = txnMapper.update(null, new LambdaUpdateWrapper<BarPayChannelTxnDO>()
                    .eq(BarPayChannelTxnDO::getId, txnId)
                    .in(BarPayChannelTxnDO::getStatus, BarPayChannelTxnDO.PAY_PENDING, BarPayChannelTxnDO.PAY_CLOSED)
                    .set(BarPayChannelTxnDO::getStatus, BarPayChannelTxnDO.PAY_ORPHAN)
                    .set(BarPayChannelTxnDO::getChannelTradeNo, tradeNo)
                    .set(BarPayChannelTxnDO::getNextQueryAt, null)
                    .set(BarPayChannelTxnDO::getNote, cut("通道到账了，本地入不了账：" + e.getMessage() + "。待原路退回", 200)));
            if (rows == 1) {
                log.error("[支付通道 {}] 流水 {}（收款 {}）通道到账 {} 分，本地入不了账：{}。已标孤儿单并触发门店与平台告警",
                        ch.code(), txnId, txn.getPaymentId(), txn.getAmount(), e.getMessage());
                if (mcpWebhookService != null) {
                    Long shopTid = TenantContextHolder.getTenantId();
                    Map<String, Object> ev = new LinkedHashMap<>();
                    ev.put("payTxnId", txnId);
                    ev.put("txnNo", txn.getTxnNo());
                    ev.put("shopTenantId", shopTid);
                    ev.put("channel", ch.code());
                    ev.put("amountFen", txn.getAmount());
                    ev.put("reason", e.getMessage());
                    mcpWebhookService.dispatchEventAfterCommit(1L, "platform", "risk.orphan_payment", ev);
                    if (shopTid != null && shopTid > 1L) {
                        mcpWebhookService.dispatchEventAfterCommit(shopTid, "shop", "risk.orphan_payment", ev);
                    }
                }
            }
        }
    }

    /** 1.0.0 Batch 2（5A）：平台 SaaS 订阅单事务原子履约 */
    private void fulfillSaasSubIntent(BarPayChannel ch, BarPayChannelTxnDO txn, JsonNode meta, String tradeNo, Long tenantId) {
        Long txnId = txn.getId();
        Long billId = (meta != null && meta.has("billId") && !meta.get("billId").isNull()) ? meta.get("billId").asLong() : txn.getOrderId();
        int periods = (meta != null && meta.has("periods")) ? meta.get("periods").asInt(1) : 1;
        try {
            txTemplate.executeWithoutResult(tx -> {
                BarPayChannelTxnDO cur = txnMapper.selectById(txnId);
                if (cur == null || cur.getStatus() == BarPayChannelTxnDO.PAY_PAID || cur.getStatus() == BarPayChannelTxnDO.PAY_ORPHAN) {
                    return;
                }
                subscriptionService.confirmSaasCheckoutPaid(tenantId, billId, periods, cur.getTxnNo(), cur.getAmount());
                int rows = txnMapper.update(null, new LambdaUpdateWrapper<BarPayChannelTxnDO>()
                        .eq(BarPayChannelTxnDO::getId, txnId)
                        .in(BarPayChannelTxnDO::getStatus, BarPayChannelTxnDO.PAY_PENDING, BarPayChannelTxnDO.PAY_CLOSED)
                        .set(BarPayChannelTxnDO::getStatus, BarPayChannelTxnDO.PAY_PAID)
                        .set(BarPayChannelTxnDO::getChannelTradeNo, tradeNo)
                        .set(BarPayChannelTxnDO::getDoneAt, LocalDateTime.now())
                        .set(BarPayChannelTxnDO::getNextQueryAt, null)
                        .set(BarPayChannelTxnDO::getNote, null));
                if (rows != 1) {
                    throw new IllegalStateException("SaaS订阅流水 " + txnId + " 状态变化");
                }
            });
        } catch (ServiceException e) {
            BarPayChannelTxnDO now = txnMapper.selectById(txnId);
            if (now != null && now.getStatus() == BarPayChannelTxnDO.PAY_PAID) return;
            boolean terminal = TERMINAL_ORPHAN_CODES.contains(e.getCode())
                    || SUB_NOT_EXISTS.getCode().equals(e.getCode())
                    || SUB_BILL_NOT_EXISTS.getCode().equals(e.getCode())
                    || PAY_CHANNEL_AMOUNT_MISMATCH.getCode().equals(e.getCode());
            if (!terminal) throw e;
            txnMapper.update(null, new LambdaUpdateWrapper<BarPayChannelTxnDO>()
                    .eq(BarPayChannelTxnDO::getId, txnId)
                    .in(BarPayChannelTxnDO::getStatus, BarPayChannelTxnDO.PAY_PENDING, BarPayChannelTxnDO.PAY_CLOSED)
                    .set(BarPayChannelTxnDO::getStatus, BarPayChannelTxnDO.PAY_ORPHAN)
                    .set(BarPayChannelTxnDO::getChannelTradeNo, tradeNo)
                    .set(BarPayChannelTxnDO::getNextQueryAt, null)
                    .set(BarPayChannelTxnDO::getNote, cut("SaaS订阅到账但账单异常：" + e.getMessage() + "。待原路退回", 200)));
        }
    }

    /** 1.0.0 Batch 2（4C）：真实通道会员扫码储值单事务原子入账 */
    private void fulfillMemberTopupIntent(BarPayChannel ch, BarPayChannelTxnDO txn, JsonNode meta, String tradeNo,
                                          Integer method, Long tenantId, HttpServletRequest impersonate) {
        Long txnId = txn.getId();
        if (meta == null) {
            return;
        }
        String phone = textOf(meta, "phone");
        String name = textOf(meta, "name");
        int principal = meta.has("principal") ? meta.get("principal").asInt(txn.getAmount()) : txn.getAmount();
        int gift = meta.has("gift") ? meta.get("gift").asInt(0) : 0;
        int payMethod = (method != null && isScan(method)) ? method : (meta.has("payMethod") ? meta.get("payMethod").asInt(BarPaymentDO.METHOD_WECHAT) : BarPaymentDO.METHOD_WECHAT);
        Long staffId = meta.has("staffId") && !meta.get("staffId").isNull() ? meta.get("staffId").asLong() : null;
        Long operatorId = meta.has("operatorId") && !meta.get("operatorId").isNull() ? meta.get("operatorId").asLong() : staffId;
        String tableNo = textOf(meta, "tableNo");
        Long tableOrderId = meta.has("tableOrderId") && !meta.get("tableOrderId").isNull() ? meta.get("tableOrderId").asLong() : null;
        Long presetId = meta.has("presetId") && !meta.get("presetId").isNull() ? meta.get("presetId").asLong() : null;
        Long payMethodId = meta.has("payMethodId") && !meta.get("payMethodId").isNull() ? meta.get("payMethodId").asLong() : null;
        String payMethodName = textOf(meta, "payMethodName");
        Runnable work = () -> cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(() -> {
            txTemplate.executeWithoutResult(tx -> {
                BarPayChannelTxnDO cur = txnMapper.selectById(txnId);
                if (cur == null || cur.getStatus() == BarPayChannelTxnDO.PAY_PAID || cur.getStatus() == BarPayChannelTxnDO.PAY_ORPHAN) {
                    return;
                }
                if (!Integer.valueOf(principal).equals(cur.getAmount())) {
                    throw exception(PAY_CHANNEL_AMOUNT_MISMATCH);
                }
                Runnable markPaid = () -> {
                    int rows = txnMapper.update(null, new LambdaUpdateWrapper<BarPayChannelTxnDO>()
                            .eq(BarPayChannelTxnDO::getId, txnId)
                            .in(BarPayChannelTxnDO::getStatus, BarPayChannelTxnDO.PAY_PENDING, BarPayChannelTxnDO.PAY_CLOSED)
                            .set(BarPayChannelTxnDO::getStatus, BarPayChannelTxnDO.PAY_PAID)
                            .set(BarPayChannelTxnDO::getChannelTradeNo, tradeNo)
                            .set(BarPayChannelTxnDO::getDoneAt, LocalDateTime.now())
                            .set(BarPayChannelTxnDO::getNextQueryAt, null)
                            .set(BarPayChannelTxnDO::getNote, null));
                    if (rows != 1) {
                        throw new IllegalStateException("会员扫码储值流水 " + txnId + " 状态变化");
                    }
                };
                memberService.confirmChannelTopup(phone, name, principal, gift, payMethod, payMethodId, payMethodName,
                        staffId, operatorId, tableNo, tableOrderId, cur.getTxnNo(), markPaid, presetId);
            });
            return null;
        });
        try {
            if (operatorId != null) {
                asUser(operatorId, tenantId, impersonate, work);
            } else {
                work.run();
            }
        } catch (ServiceException e) {
            BarPayChannelTxnDO now = txnMapper.selectById(txnId);
            if (now != null && now.getStatus() == BarPayChannelTxnDO.PAY_PAID) return;
            boolean terminal = TERMINAL_ORPHAN_CODES.contains(e.getCode())
                    || MEMBER_CARD_OFF.getCode().equals(e.getCode())
                    || MEMBER_PHONE_INVALID.getCode().equals(e.getCode())
                    || MEMBER_AMOUNT_INVALID.getCode().equals(e.getCode())
                    || PAY_CHANNEL_AMOUNT_MISMATCH.getCode().equals(e.getCode());
            if (!terminal) throw e;
            txnMapper.update(null, new LambdaUpdateWrapper<BarPayChannelTxnDO>()
                    .eq(BarPayChannelTxnDO::getId, txnId)
                    .in(BarPayChannelTxnDO::getStatus, BarPayChannelTxnDO.PAY_PENDING, BarPayChannelTxnDO.PAY_CLOSED)
                    .set(BarPayChannelTxnDO::getStatus, BarPayChannelTxnDO.PAY_ORPHAN)
                    .set(BarPayChannelTxnDO::getChannelTradeNo, tradeNo)
                    .set(BarPayChannelTxnDO::getNextQueryAt, null)
                    .set(BarPayChannelTxnDO::getNote, cut("扫码储值到账但入卡失败：" + e.getMessage() + "。待原路退回", 200)));
        }
    }

    /** 1.6.0 #18：线上通道挂账回款到账单事务原子履约（入待审核、不写 bar_payment） */
    private void fulfillCreditRepayIntent(BarPayChannel ch, BarPayChannelTxnDO txn, JsonNode meta, String tradeNo,
                                          Integer method, Long tenantId, HttpServletRequest impersonate) {
        Long txnId = txn.getId();
        if (meta == null) {
            return;
        }
        Long tabId = meta.has("tabId") && !meta.get("tabId").isNull() ? meta.get("tabId").asLong() : null;
        int payMethod = (method != null && isScan(method)) ? method
                : (meta.has("method") ? meta.get("method").asInt(BarPaymentDO.METHOD_WECHAT) : BarPaymentDO.METHOD_WECHAT);
        Long payMethodId = meta.has("payMethodId") && !meta.get("payMethodId").isNull() ? meta.get("payMethodId").asLong() : null;
        String payMethodName = textOf(meta, "payMethodName");
        Long operatorId = meta.has("operatorId") && !meta.get("operatorId").isNull() ? meta.get("operatorId").asLong() : null;
        Runnable work = () -> cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(() -> {
            txTemplate.executeWithoutResult(tx -> {
                BarPayChannelTxnDO cur = txnMapper.selectById(txnId);
                if (cur == null || cur.getStatus() == BarPayChannelTxnDO.PAY_PAID || cur.getStatus() == BarPayChannelTxnDO.PAY_ORPHAN) {
                    return;
                }
                Runnable markPaid = () -> {
                    int rows = txnMapper.update(null, new LambdaUpdateWrapper<BarPayChannelTxnDO>()
                            .eq(BarPayChannelTxnDO::getId, txnId)
                            .in(BarPayChannelTxnDO::getStatus, BarPayChannelTxnDO.PAY_PENDING, BarPayChannelTxnDO.PAY_CLOSED)
                            .set(BarPayChannelTxnDO::getStatus, BarPayChannelTxnDO.PAY_PAID)
                            .set(BarPayChannelTxnDO::getChannelTradeNo, tradeNo)
                            .set(BarPayChannelTxnDO::getDoneAt, LocalDateTime.now())
                            .set(BarPayChannelTxnDO::getNextQueryAt, null)
                            .set(BarPayChannelTxnDO::getNote, null));
                    if (rows != 1) {
                        throw new IllegalStateException("挂账回款流水 " + txnId + " 状态变化");
                    }
                };
                creditStatusService.confirmChannelRepay(tabId, cur.getTxnNo(), cur.getAmount(), cur.getOrderId(),
                        payMethod, payMethodId, payMethodName, operatorId, markPaid);
            });
            return null;
        });
        try {
            if (operatorId != null) {
                asUser(operatorId, tenantId, impersonate, work);
            } else {
                work.run();
            }
        } catch (ServiceException e) {
            BarPayChannelTxnDO now = txnMapper.selectById(txnId);
            if (now != null && now.getStatus() == BarPayChannelTxnDO.PAY_PAID) return;
            boolean terminal = TERMINAL_ORPHAN_CODES.contains(e.getCode())
                    || CREDIT_NOT_EXISTS.getCode().equals(e.getCode())
                    || CREDIT_NOT_UNPAID.getCode().equals(e.getCode())
                    || PAY_CHANNEL_AMOUNT_MISMATCH.getCode().equals(e.getCode());
            if (!terminal) throw e;
            int rows = txnMapper.update(null, new LambdaUpdateWrapper<BarPayChannelTxnDO>()
                    .eq(BarPayChannelTxnDO::getId, txnId)
                    .in(BarPayChannelTxnDO::getStatus, BarPayChannelTxnDO.PAY_PENDING, BarPayChannelTxnDO.PAY_CLOSED)
                    .set(BarPayChannelTxnDO::getStatus, BarPayChannelTxnDO.PAY_ORPHAN)
                    .set(BarPayChannelTxnDO::getChannelTradeNo, tradeNo)
                    .set(BarPayChannelTxnDO::getNextQueryAt, null)
                    .set(BarPayChannelTxnDO::getNote, cut("挂账回款到账但本地入账失败：" + e.getMessage() + "。待原路退回", 200)));
            if (rows == 1) {
                log.error("[支付通道 {}] 挂账回款流水 {}（tabId={}）通道到账 {} 分，本地入账失败：{}。已标孤儿单并触发告警",
                        ch.code(), txnId, tabId, txn.getAmount(), e.getMessage());
                if (mcpWebhookService != null) {
                    Long shopTid = TenantContextHolder.getTenantId();
                    Map<String, Object> ev = new LinkedHashMap<>();
                    ev.put("payTxnId", txnId);
                    ev.put("txnNo", txn.getTxnNo());
                    ev.put("bizScene", BarPayChannelTxnDO.BIZ_CREDIT_REPAY);
                    ev.put("tabId", tabId);
                    ev.put("shopTenantId", shopTid);
                    ev.put("channel", ch.code());
                    ev.put("amountFen", txn.getAmount());
                    ev.put("reason", e.getMessage());
                    mcpWebhookService.dispatchEventAfterCommit(1L, "platform", "risk.orphan_payment", ev);
                    if (shopTid != null && shopTid > 1L) {
                        mcpWebhookService.dispatchEventAfterCommit(shopTid, "shop", "risk.orphan_payment", ev);
                    }
                }
            }
        }
    }

    /**
     * 1.0.0 Batch 1（Helium P0-#3）：跨桌赠酒独立意图到账履约。
     * 先对 bar_pay_channel_txn 行锁防并发重放；再切代理操作人往受赠桌落明细+入账+加 cross_amount+发任务；
     * 若受赠桌在付款期间已结账/撤台或酒品已沽清，按终态拒绝自动标 PAY_ORPHAN 触发原路退回，绝不污染受赠桌。
     */
    private void fulfillGiftIntent(BarPayChannel ch, BarPayChannelTxnDO txn, JsonNode meta, String tradeNo,
                                   Integer method, Long tenantId, HttpServletRequest impersonate) {
        Long txnId = txn.getId();
        Long targetOrderId = meta.has("targetOrderId") ? meta.get("targetOrderId").asLong() : txn.getOrderId();
        Long productId = meta.has("productId") ? meta.get("productId").asLong() : null;
        Long fromStaffId = meta.has("fromStaffId") && !meta.get("fromStaffId").isNull() ? meta.get("fromStaffId").asLong() : null;
        Long actingUserId = meta.has("actingUserId") && !meta.get("actingUserId").isNull() ? meta.get("actingUserId").asLong() : null;
        String targetNo = textOf(meta, "tableNo");
        String fromLabel = textOf(meta, "fromLabel");
        String note = textOf(meta, "message");
        String drinkName = textOf(meta, "drinkName");
        int price = meta.has("price") ? meta.get("price").asInt(txn.getAmount()) : txn.getAmount();
        int finalMethod = (method != null && isScan(method)) ? method : BarPaymentDO.METHOD_WECHAT;

        Runnable work = () -> {
            BarOrderItemDO created = cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(() -> txTemplate.execute(tx -> {
                // 先锁受赠桌主单（遵守全仓锁序：先 bar_order，再明细/支付/通道流水），整条履约原子提交或整体回滚，绝不遗留脏单
                payService.lockOpenOrder(targetOrderId);
                BarPayChannelTxnDO cur = txnMapper.selectById(txnId);
                if (cur == null || cur.getStatus() == BarPayChannelTxnDO.PAY_PAID || cur.getStatus() == BarPayChannelTxnDO.PAY_ORPHAN) {
                    return null;
                }
                BarOrderService.PlaceItem one = new BarOrderService.PlaceItem();
                one.setProductId(productId);
                Long giftSkuId = meta.has("skuId") && !meta.get("skuId").isNull() ? meta.get("skuId").asLong() : null;
                if (giftSkuId != null) {
                    one.setSkuId(giftSkuId);
                }
                if (meta.has("recipeOptionIds") && meta.get("recipeOptionIds").isArray()) {
                    List<Long> rids = new ArrayList<>();
                    meta.get("recipeOptionIds").forEach(n -> { if (n != null && !n.isNull()) rids.add(n.asLong()); });
                    one.setRecipeOptionIds(rids);
                }
                one.setQuantity(1);
                String batchRid = "gi-" + txn.getTxnNo();
                Long batchId = orderService.placeOrderForCrossGift(targetOrderId, List.of(one), batchRid, fromLabel, note);
                BarOrderItemDO row = itemMapper.selectOne(new LambdaQueryWrapperX<BarOrderItemDO>()
                        .eq(BarOrderItemDO::getBatchId, batchId).orderByAsc(BarOrderItemDO::getId).last("LIMIT 1"));
                if (row == null) {
                    throw exception(PRODUCT_NOT_EXISTS);
                }
                if (row.getUnitPrice() == null || !row.getUnitPrice().equals(txn.getAmount())) {
                    throw exception(PAY_CHANNEL_AMOUNT_MISMATCH);
                }
                itemMapper.update(null, new LambdaUpdateWrapper<BarOrderItemDO>()
                        .eq(BarOrderItemDO::getId, row.getId())
                        .set(BarOrderItemDO::getOrderedBy, fromStaffId)
                        .set(BarOrderItemDO::getCrossFrom, fromLabel)
                        .set(BarOrderItemDO::getCrossNote, note));
                // 1.3.0 Slice 3 (Carbon P0-2)：真通道已扣款回调履约赠酒，严禁因事后关停开关拒收导致回调死循环
                Long payId = payService.payItemsAfterChannelPaid(row.getOrderId(), finalMethod, List.of(row.getId()), batchRid);
                BarPaymentDO payRow = paymentMapper.selectById(payId);
                if (payRow == null || payRow.getAmount() == null || !payRow.getAmount().equals(txn.getAmount())) {
                    throw exception(PAY_CHANNEL_AMOUNT_MISMATCH);
                }
                Runnable markPaid = () -> {
                    int rows = txnMapper.update(null, new LambdaUpdateWrapper<BarPayChannelTxnDO>()
                            .eq(BarPayChannelTxnDO::getId, txnId)
                            .in(BarPayChannelTxnDO::getStatus, BarPayChannelTxnDO.PAY_PENDING, BarPayChannelTxnDO.PAY_CLOSED)
                            .set(BarPayChannelTxnDO::getStatus, BarPayChannelTxnDO.PAY_PAID)
                            .set(BarPayChannelTxnDO::getPaymentId, payId)
                            .set(BarPayChannelTxnDO::getPayOnce, payId)
                            .set(BarPayChannelTxnDO::getChannelTradeNo, tradeNo)
                            .set(BarPayChannelTxnDO::getDoneAt, LocalDateTime.now())
                            .set(BarPayChannelTxnDO::getNextQueryAt, null)
                            .set(BarPayChannelTxnDO::getNote, null));
                    if (rows != 1) {
                        throw new IllegalStateException("赠酒意图通道流水 " + txnId + " 状态变化");
                    }
                    orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>()
                            .eq(BarOrderDO::getId, row.getOrderId())
                            .setSql("cross_amount = GREATEST(0, cross_amount + (" + txn.getAmount() + "))"));
                };
                payService.confirmReceived(payId, finalMethod, markPaid);
                return row;
            }));
            if (created != null) {
                liveService.add(BarLiveEventDO.KIND_GIFT, targetNo, created.getOrderId(), created.getId(),
                        "跨桌赠酒 · " + fromLabel + " → " + targetNo,
                        (drinkName != null ? drinkName : created.getProductName()) + " ×1（已付 ¥" + yuan(txn.getAmount()) + " · 附言：" + note + "）");
            }
        };
        try {
            if (actingUserId != null) {
                asUser(actingUserId, tenantId, impersonate, work);
            } else {
                work.run();
            }
        } catch (ServiceException e) {
            BarPayChannelTxnDO now = txnMapper.selectById(txnId);
            if (now != null && now.getStatus() == BarPayChannelTxnDO.PAY_PAID) {
                return;
            }
            boolean terminal = TERMINAL_ORPHAN_CODES.contains(e.getCode())
                    || PRODUCT_NOT_ON_SALE.getCode().equals(e.getCode())
                    || PRODUCT_NOT_EXISTS.getCode().equals(e.getCode())
                    || PRODUCT_SOLDOUT_INSUFFICIENT.getCode().equals(e.getCode())
                    || PRODUCT_SOLDOUT_WINDOW.getCode().equals(e.getCode())
                    || PRODUCT_NOT_FOR_QR.getCode().equals(e.getCode())
                    || RECIPE_REQUIRED.getCode().equals(e.getCode())
                    || RECIPE_INVALID.getCode().equals(e.getCode())
                    || SPLIT_NOTHING_DUE.getCode().equals(e.getCode())
                    || PAY_CHANNEL_AMOUNT_MISMATCH.getCode().equals(e.getCode());
            if (!terminal) {
                throw e;
            }
            txnMapper.update(null, new LambdaUpdateWrapper<BarPayChannelTxnDO>()
                    .eq(BarPayChannelTxnDO::getId, txnId)
                    .in(BarPayChannelTxnDO::getStatus, BarPayChannelTxnDO.PAY_PENDING, BarPayChannelTxnDO.PAY_CLOSED)
                    .set(BarPayChannelTxnDO::getStatus, BarPayChannelTxnDO.PAY_ORPHAN)
                    .set(BarPayChannelTxnDO::getChannelTradeNo, tradeNo)
                    .set(BarPayChannelTxnDO::getNextQueryAt, null)
                    .set(BarPayChannelTxnDO::getNote, cut("跨桌赠酒到账但受赠桌已结账/商品停售：" + e.getMessage() + "。待原路退回", 200)));
        }
    }

    private void fireGuestPostPayEvent(JsonNode meta, Long orderId) {
        try {
            String kind = textOf(meta, "kind");
            String tableNo = textOf(meta, "tableNo");
            Long refId = meta.has("refId") && !meta.get("refId").isNull() ? meta.get("refId").asLong() : null;
            String title = textOf(meta, "title");
            String sub = textOf(meta, "sub");
            if (title == null || tableNo == null) {
                return;
            }
            if ("gift".equals(kind)) {
                liveService.add(BarLiveEventDO.KIND_GIFT, tableNo, orderId, refId, title, sub);
            } else if ("order_empty".equals(kind)) {
                liveService.add(BarLiveEventDO.KIND_QR_EMPTY, tableNo, orderId, refId, title, sub);
            } else if ("order_known".equals(kind)) {
                liveService.add(BarLiveEventDO.KIND_QR_KNOWN, tableNo, orderId, refId, title, sub);
            }
        } catch (Exception e) {
            log.warn("[支付通道] 客人到账后发实时任务失败 orderId={}: {}", orderId, e.getMessage());
        }
    }

    private int markClosed(Long txnId, String channelTradeNo) {
        return txnMapper.update(null, new LambdaUpdateWrapper<BarPayChannelTxnDO>()
                .eq(BarPayChannelTxnDO::getId, txnId)
                .eq(BarPayChannelTxnDO::getStatus, BarPayChannelTxnDO.PAY_PENDING)
                .set(BarPayChannelTxnDO::getStatus, BarPayChannelTxnDO.PAY_CLOSED)
                .set(BarPayChannelTxnDO::getNextQueryAt, null)
                .set(BarPayChannelTxnDO::getChannelTradeNo, cut(channelTradeNo, 64)));
    }

    // ========== 主动查单 & 超时补偿 Job 执行单元 ==========

    public TxnVO sync(Long paymentId) {
        BarPayChannelTxnDO txn = paymentId == null ? null : payTxnOf(paymentId);
        if (txn == null) {
            throw exception(PAY_CHANNEL_TXN_NOT_EXISTS);
        }
        return syncTxn(txn);
    }

    /** 1.0.0 Batch 1：按流水号主动查单（供跨桌赠酒独立意图与客人状态轮询共用） */
    public TxnVO syncByPayNo(String payNo) {
        BarPayChannelTxnDO txn = payTxnByNo(payNo);
        if (txn == null) {
            throw exception(PAY_CHANNEL_TXN_NOT_EXISTS);
        }
        return syncTxn(txn);
    }

    private TxnVO syncTxn(BarPayChannelTxnDO txn) {
        if (txn.getStatus() == BarPayChannelTxnDO.PAY_PENDING || txn.getStatus() == BarPayChannelTxnDO.PAY_CLOSED) {
            BarPayChannel ch = find(txn.getChannel());
            if (ch == null) {
                throw exception(PAY_CHANNEL_UNKNOWN);
            }
            requireNoTx();
            BarPayChannel.QueryResult q = ch.query(txn.getTxnNo(), routeOf(txn));
            if (q != null && q.status() == BarPayChannel.Status.SUCCESS) {
                // Helium P0-#1：严格 Fail-Closed 金额核对，缺金额或金额不符一律拒绝入账
                if (q.amount() == null || !q.amount().equals(txn.getAmount())) {
                    note(txn.getId(), "金额不符：通道查单说 " + q.amount() + " 分，本地 " + txn.getAmount() + " 分，没入账");
                    throw exception(PAY_CHANNEL_AMOUNT_MISMATCH);
                }
                settlePaid(ch, txn, q.channelTradeNo(), q.method(), TenantContextHolder.getTenantId(), null);
            } else if (q != null && q.status() == BarPayChannel.Status.CLOSED) {
                if (txn.getGuestMeta() != null) {
                    closeAndCleanupAtomically(txn, q.channelTradeNo());
                } else {
                    markClosed(txn.getId(), q.channelTradeNo());
                }
            }
        }
        return toVO(txnMapper.selectById(txn.getId()));
    }

    /**
     * 1.0.0 Batch 1：超时查单补偿 Job 单笔执行器（严守：先 query → 未付且超时才 close → close 回 SUCCESS 转入账，
     * close 回 CLOSED 才关本地支付+取消超时未结批次+自动撤弃单空台；close 未知则指数退避下轮再问）。
     */
    public void compensatePendingTxn(Long tenantId, Long txnId) {
        requireNoTx();
        BarPayChannelTxnDO txn = txnMapper.selectById(txnId);
        if (txn == null || txn.getKind() != BarPayChannelTxnDO.KIND_PAY || txn.getStatus() != BarPayChannelTxnDO.PAY_PENDING) {
            return;
        }
        BarPayChannel ch = find(txn.getChannel());
        if (ch == null || ch.notReadyReason(routeOf(txn)) != null) {
            scheduleNextBackoff(txn);
            return;
        }
        BarPayChannel.RouteContext route = routeOf(txn);
        BarPayChannel.QueryResult q;
        try {
            q = ch.query(txn.getTxnNo(), route);
        } catch (RuntimeException e) {
            log.warn("[补偿查单] 流水 {} 查单异常，退避重试：{}", txnId, e.getMessage());
            scheduleNextBackoff(txn);
            return;
        }
        if (q != null && q.status() == BarPayChannel.Status.SUCCESS) {
            if (q.amount() == null || !q.amount().equals(txn.getAmount())) {
                note(txnId, "补偿查单金额缺失或不符：通道 " + q.amount() + " 分，本地 " + txn.getAmount() + " 分，已暂停自动查单待人工核查");
                txnMapper.update(null, new LambdaUpdateWrapper<BarPayChannelTxnDO>()
                        .eq(BarPayChannelTxnDO::getId, txnId).set(BarPayChannelTxnDO::getNextQueryAt, null));
                return;
            }
            settlePaid(ch, txn, q.channelTradeNo(), q.method(), tenantId, null);
            return;
        }
        if (q != null && q.status() == BarPayChannel.Status.CLOSED) {
            closeAndCleanupAtomically(txn, q.channelTradeNo());
            return;
        }
        // 仍为 PENDING：判断是否达到关单超时（客人端 10 分钟 / 收银端与挂账回款 30 分钟）
        boolean isCreditRepay = Integer.valueOf(BarPayChannelTxnDO.BIZ_CREDIT_REPAY).equals(txn.getBizScene());
        int timeoutMin = (!isCreditRepay && txn.getGuestMeta() != null) ? GUEST_PAY_TIMEOUT_MINUTES : POS_PAY_TIMEOUT_MINUTES;
        LocalDateTime now = LocalDateTime.now();
        if (txn.getCreateTime() != null && txn.getCreateTime().plusMinutes(timeoutMin).isBefore(now)) {
            try {
                BarPayChannel.CloseResult cr = ch.close(txn.getTxnNo(), route);
                if (cr != null && cr.status() == BarPayChannel.Status.SUCCESS) {
                    boolean badAmount = (ch.isRealChannel() && cr.amount() == null)
                            || (cr.amount() != null && !cr.amount().equals(txn.getAmount()));
                    if (badAmount) {
                        note(txnId, "补偿关单通道说已付但金额缺失或不符：" + cr.amount() + " 分 vs 本地 " + txn.getAmount() + " 分");
                        txnMapper.update(null, new LambdaUpdateWrapper<BarPayChannelTxnDO>()
                                .eq(BarPayChannelTxnDO::getId, txnId).set(BarPayChannelTxnDO::getNextQueryAt, null));
                        return;
                    }
                    settlePaid(ch, txn, cr.channelTradeNo(), cr.method(), tenantId, null);
                    return;
                }
                if (cr != null && cr.status() == BarPayChannel.Status.CLOSED) {
                    closeAndCleanupAtomically(txn, null);
                    return;
                }
            } catch (RuntimeException e) {
                log.warn("[补偿关单] 流水 {} 关单未知，保留下轮重试：{}", txnId, e.getMessage());
            }
        }
        scheduleNextBackoff(txn);
    }

    /**
     * 1.4.0 Slice 6（Helium P1-2 & Carbon P1-2）：门店侧主动同步或关闭未完成的会员扫码储值流水（biz_scene=2, status=0）。
     * 先调通道查单；若已支付则严格校验金额后入账，若未支付则调通道关单并在明确 CLOSED 后闭单，杜绝日结被弃单储值永久卡死。
     */
    public TxnVO syncOrClosePendingTopup(Long txnId) {
        requireNoTx();
        if (txnId == null) {
            throw exception(PAYMENT_NOT_EXISTS);
        }
        BarPayChannelTxnDO txn = txnMapper.selectById(txnId);
        boolean isMemberTopup = txn != null && Integer.valueOf(BarPayChannelTxnDO.BIZ_MEMBER_TOPUP).equals(txn.getBizScene());
        boolean isCreditRepay = txn != null && Integer.valueOf(BarPayChannelTxnDO.BIZ_CREDIT_REPAY).equals(txn.getBizScene());
        boolean isGiftIntent = txn != null && Integer.valueOf(BarPayChannelTxnDO.BIZ_ORDER).equals(txn.getBizScene())
                && (txn.getPaymentId() == null || txn.getPaymentId() == 0L);
        if (txn == null || !Integer.valueOf(BarPayChannelTxnDO.KIND_PAY).equals(txn.getKind())
                || (!isMemberTopup && !isCreditRepay && !isGiftIntent)) {
            throw exception(PAYMENT_NOT_EXISTS);
        }
        if (txn.getStatus() == BarPayChannelTxnDO.PAY_PENDING) {
            Long tenantId = TenantContextHolder.getTenantId();
            BarPayChannel ch = find(txn.getChannel());
            BarPayChannel.RouteContext route = routeOf(txn);
            if (ch == null) {
                throw exception(PAY_CHANNEL_NOT_READY, "通道不可用");
            }
            String notReady = ch.notReadyReason(route);
            if (notReady != null) {
                throw exception(PAY_CHANNEL_NOT_READY, notReady);
            }
            BarPayChannel.QueryResult q = ch.query(txn.getTxnNo(), route);
            if (q != null && q.status() == BarPayChannel.Status.SUCCESS) {
                if (q.amount() == null || !q.amount().equals(txn.getAmount())) {
                    note(txn.getId(), "查单金额不符：通道 " + q.amount() + " 分 vs 本地 " + txn.getAmount() + " 分");
                    throw exception(PAY_CHANNEL_AMOUNT_MISMATCH);
                }
                settlePaid(ch, txn, q.channelTradeNo(), q.method(), tenantId, null);
            } else if (q != null && q.status() == BarPayChannel.Status.CLOSED) {
                closeAndCleanupAtomically(txn, q.channelTradeNo());
            } else {
                BarPayChannel.CloseResult cr = ch.close(txn.getTxnNo(), route);
                if (cr != null && cr.status() == BarPayChannel.Status.SUCCESS) {
                    boolean badAmount = (ch.isRealChannel() && cr.amount() == null)
                            || (cr.amount() != null && !cr.amount().equals(txn.getAmount()));
                    if (badAmount) {
                        note(txn.getId(), "关单通道说已付但金额缺失或不符：" + cr.amount() + " 分 vs 本地 " + txn.getAmount() + " 分");
                        throw exception(PAY_CHANNEL_AMOUNT_MISMATCH);
                    }
                    settlePaid(ch, txn, cr.channelTradeNo(), cr.method(), tenantId, null);
                } else if (cr != null && cr.status() == BarPayChannel.Status.CLOSED) {
                    closeAndCleanupAtomically(txn, null);
                } else {
                    throw exception(PAY_CHANNEL_CLOSE_UNKNOWN);
                }
            }
        }
        return toVO(txnMapper.selectById(txn.getId()));
    }

    /**
     * 1.0.0 Opus P1-1：处理中退款单主动查单对账（仅当通道 queryRefund 明确返回 SUCCESS 才落账；
     * 返回 CLOSED 才转 REFUND_FAILED；返回 PENDING 或异常则指数退避下轮再查，全程锁住同一退款单号绝不双退）。
     */
    public void compensatePendingRefund(Long tenantId, Long refundTxnId) {
        requireNoTx();
        BarPayChannelTxnDO row = txnMapper.selectById(refundTxnId);
        if (row == null || (row.getKind() != BarPayChannelTxnDO.KIND_REFUND && row.getKind() != BarPayChannelTxnDO.KIND_ORPHAN_REFUND)
                || row.getStatus() != BarPayChannelTxnDO.REFUND_PENDING) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        if (row.getCallingUntil() != null && row.getCallingUntil().isAfter(now)) {
            return;
        }
        BarPayChannel ch = find(row.getChannel());
        if (ch == null || ch.notReadyReason(routeOf(row)) != null) {
            scheduleNextBackoff(row);
            return;
        }
        BarPayChannel.RefundResult qr;
        try {
            qr = ch.queryRefund(row.getTxnNo(), row.getPayTxnNo(), routeOf(row));
        } catch (RuntimeException e) {
            log.warn("[补偿查退款] 退款流水 {} 查单异常，退避重试：{}", refundTxnId, e.getMessage());
            scheduleNextBackoff(row);
            return;
        }
        if (qr != null && qr.status() == BarPayChannel.Status.SUCCESS) {
            String chRefNo = qr.channelRefundNo() != null ? cut(qr.channelRefundNo(), 64) : row.getChannelTradeNo();
            if (row.getKind() == BarPayChannelTxnDO.KIND_ORPHAN_REFUND) {
                freshTx.executeWithoutResult(tx -> {
                    LocalDateTime doneAt = LocalDateTime.now();
                    int updated = txnMapper.update(null, new LambdaUpdateWrapper<BarPayChannelTxnDO>()
                            .eq(BarPayChannelTxnDO::getId, row.getId())
                            .eq(BarPayChannelTxnDO::getStatus, BarPayChannelTxnDO.REFUND_PENDING)
                            .set(BarPayChannelTxnDO::getStatus, BarPayChannelTxnDO.REFUND_RECORDED)
                            .set(chRefNo != null, BarPayChannelTxnDO::getChannelTradeNo, chRefNo)
                            .set(BarPayChannelTxnDO::getCallingUntil, null)
                            .set(BarPayChannelTxnDO::getNextQueryAt, null)
                            .set(BarPayChannelTxnDO::getNote, "补偿查退款确认已退成")
                            .setSql("done_at = COALESCE(done_at, NOW())"));
                    if (updated == 1 && row.getPayTxnNo() != null) {
                        txnMapper.update(null, new LambdaUpdateWrapper<BarPayChannelTxnDO>()
                                .eq(BarPayChannelTxnDO::getTxnNo, row.getPayTxnNo())
                                .eq(BarPayChannelTxnDO::getKind, BarPayChannelTxnDO.KIND_PAY)
                                .set(BarPayChannelTxnDO::getOrphanRefundStatus, BarPayChannelTxnDO.ORPHAN_REFUND_DONE)
                                .set(BarPayChannelTxnDO::getDoneAt, doneAt)
                                .set(BarPayChannelTxnDO::getNote, cut("孤儿单已原路退回(" + row.getTxnNo() + ")", 200)));
                    }
                });
            } else {
                closeRefund(row.getId(), BarPayChannelTxnDO.REFUND_CHANNEL_DONE, chRefNo, "补偿查退款确认通道已退，待本地续记");
            }
            return;
        }
        if (qr != null && qr.status() == BarPayChannel.Status.CLOSED) {
            closeRefund(row.getId(), BarPayChannelTxnDO.REFUND_FAILED, null, "补偿查退款确认通道已拒退");
            if (row.getKind() == BarPayChannelTxnDO.KIND_ORPHAN_REFUND && row.getPayTxnNo() != null) {
                freshTx.executeWithoutResult(tx -> txnMapper.update(null, new LambdaUpdateWrapper<BarPayChannelTxnDO>()
                        .eq(BarPayChannelTxnDO::getTxnNo, row.getPayTxnNo())
                        .eq(BarPayChannelTxnDO::getKind, BarPayChannelTxnDO.KIND_PAY)
                        .eq(BarPayChannelTxnDO::getOrphanRefundStatus, BarPayChannelTxnDO.ORPHAN_REFUND_ING)
                        .set(BarPayChannelTxnDO::getOrphanRefundStatus, BarPayChannelTxnDO.ORPHAN_REFUND_NONE)));
            } else if (row.getKind() == BarPayChannelTxnDO.KIND_REFUND
                    && Integer.valueOf(BarPayChannelTxnDO.BIZ_CREDIT_REPAY).equals(row.getBizScene())
                    && row.getPayTxnNo() != null) {
                creditStatusService.unfreezeChannelRevokeByTxn(row.getPayTxnNo(), row.getRequestId());
            }
            return;
        }
        scheduleNextBackoff(row);
    }

    /**
     * 1.0.0 Batch 1（Helium 复审 P1-2）：单事务原子关单 + 本地收款/预付批次清理。
     * 遵守全仓锁序（先 bar_order/bar_payment 再 bar_pay_channel_txn）：
     * 若遭遇瞬时锁冲突/死锁，整笔事务回滚、txn 仍为 PAY_PENDING（保留 next_query_at），由通道重发或补偿 Job 自动重试，绝不永久遗留挂死待付单。
     */
    private void closeAndCleanupAtomically(BarPayChannelTxnDO txn, String channelTradeNo) {
        txTemplate.executeWithoutResult(tx -> {
            BarPayChannelTxnDO cur = txnMapper.selectById(txn.getId());
            if (cur == null || cur.getStatus() != BarPayChannelTxnDO.PAY_PENDING) {
                return;
            }
            if (cur.getPaymentId() != null && cur.getPaymentId() > 0L) {
                BarPaymentDO payment = paymentMapper.selectById(cur.getPaymentId());
                if (payment != null && Integer.valueOf(BarPaymentDO.STATUS_PENDING).equals(payment.getStatus())) {
                    try {
                        payService.cancelPendingAfterChannelClosed(cur.getPaymentId());
                    } catch (ServiceException se) {
                        if (!PAYMENT_NOT_PENDING.getCode().equals(se.getCode())
                                && !PAYMENT_NOT_EXISTS.getCode().equals(se.getCode())) {
                            throw se;
                        }
                    }
                }
                // 仅按 payment.markItems 精准关联本笔支付覆盖的预付批次；严禁兜底强拆同桌他人未付批次
                Set<Long> targetBatches = new LinkedHashSet<>();
                if (payment != null && payment.getMarkItems() != null && !payment.getMarkItems().isBlank()) {
                    for (String tok : payment.getMarkItems().split(",")) {
                        try {
                            BarOrderItemDO it = itemMapper.selectById(Long.valueOf(tok.trim()));
                            if (it != null && it.getBatchId() != null) {
                                targetBatches.add(it.getBatchId());
                            }
                        } catch (NumberFormatException ignored) {
                        }
                    }
                }
                for (Long bid : targetBatches) {
                    orderService.cancelPrepayBatchAfterChannelClosed(bid);
                }
            }
            markClosed(cur.getId(), channelTradeNo);
        });
    }

    private void scheduleNextBackoff(BarPayChannelTxnDO txn) {
        int cnt = (txn.getQueryCount() == null ? 0 : txn.getQueryCount()) + 1;
        // 超过 24 小时停止自动轮询，转人工核查
        LocalDateTime next = (txn.getCreateTime() != null && txn.getCreateTime().plusHours(24).isBefore(LocalDateTime.now()))
                ? null
                : LocalDateTime.now().plusSeconds(QUERY_BACKOFF_SECONDS[Math.min(cnt, QUERY_BACKOFF_SECONDS.length - 1)]);
        txnMapper.update(null, new LambdaUpdateWrapper<BarPayChannelTxnDO>()
                .eq(BarPayChannelTxnDO::getId, txn.getId())
                // Opus P1-N1：同时兼容 PAY_PENDING(0) 与 REFUND_PENDING(10)，确保退款查单退避与 24h 转人工生效
                .eq(BarPayChannelTxnDO::getStatus, txn.getStatus())
                .set(BarPayChannelTxnDO::getQueryCount, cnt)
                .set(BarPayChannelTxnDO::getNextQueryAt, next));
    }

    // ========== 1.0.0 Batch 1（2A）：孤儿单（PAY_ORPHAN）双端列表与一键安全原路退回 ==========

    /** 查孤儿单列表：platformMode=true 可查全平台或指定门店；否则严守本店租户隔离 */
    public List<OrphanVO> listOrphans(Long tenantId, boolean onlyPending, boolean platformMode) {
        Long filterTenant = platformMode ? tenantId : TenantContextHolder.getRequiredTenantId();
        List<Map<String, Object>> rows = TenantUtils.executeIgnore(
                () -> txnMapper.selectOrphansCrossTenant(filterTenant, onlyPending, 100));
        Map<Long, String> shopNames = new HashMap<>();
        List<OrphanVO> out = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            Long tid = toLong(r.get("tenant_id"));
            OrphanVO vo = new OrphanVO();
            vo.setId(toLong(r.get("id")));
            vo.setTenantId(tid);
            if (tid != null) {
                vo.setShopName(shopNames.computeIfAbsent(tid, id -> {
                    TenantDO t = tenantService.getTenant(id);
                    return t == null ? ("门店#" + id) : t.getName();
                }));
            }
            vo.setTxnNo(str(r.get("txn_no")));
            vo.setChannel(str(r.get("channel")));
            vo.setSubMchId(str(r.get("sub_mch_id")));
            vo.setOrderId(toLong(r.get("order_id")));
            vo.setPaymentId(toLong(r.get("payment_id")));
            vo.setAmount(toInt(r.get("amount")));
            vo.setChannelTradeNo(str(r.get("channel_trade_no")));
            vo.setNote(str(r.get("note")));
            vo.setOrphanRefundStatus(toInt(r.get("orphan_refund_status")));
            vo.setCreateTime(toDateTime(r.get("create_time")));
            vo.setLastNotifyAt(toDateTime(r.get("last_notify_at")));
            // 查桌号便于老板暗场一眼辨认
            if (tid != null && vo.getOrderId() != null) {
                String tno = TenantUtils.execute(tid, () -> {
                    BarOrderDO o = orderMapper.selectById(vo.getOrderId());
                    return o == null ? null : o.getTableNo();
                });
                vo.setTableNo(tno);
            }
            out.add(vo);
        }
        return out;
    }

    public long pendingOrphanCountForCurrentShop() {
        return txnMapper.selectCount(new LambdaQueryWrapperX<BarPayChannelTxnDO>()
                .eq(BarPayChannelTxnDO::getKind, BarPayChannelTxnDO.KIND_PAY)
                .eq(BarPayChannelTxnDO::getStatus, BarPayChannelTxnDO.PAY_ORPHAN)
                .ne(BarPayChannelTxnDO::getOrphanRefundStatus, BarPayChannelTxnDO.ORPHAN_REFUND_DONE));
    }

    /**
     * 1.0.0 Batch 1（2A）：孤儿单安全一键原路退回。
     * - platformMode=true：平台管理员可跨店发起；platformMode=false：仅限本店老板/有退款权店长；
     * - 复用 lockById + callingUntil + kind=3 + 固定退款号 R... 防并发双退；
     * - 发起前二次强校验本地 payment 确未入账（防补记账后误退钱货两空）；
     * - 全程使用原支付流水快照的 RouteContext（切通道后照样原路退回）。
     */
    public OrphanRefundResult refundOrphan(Long payTxnId, String reason, String requestId, boolean platformMode) {
        requireNoTx();
        if (payTxnId == null) {
            throw exception(PAY_CHANNEL_TXN_NOT_EXISTS);
        }
        Long targetTenant;
        if (platformMode) {
            // Helium P1-#9：按主键精准定位所属门店，彻底消除 LIMIT 500 截断风险
            Map<String, Object> seat = TenantUtils.executeIgnore(() -> txnMapper.selectSeatById(payTxnId));
            if (seat == null) {
                throw exception(PAY_ORPHAN_NOT_ORPHAN);
            }
            targetTenant = toLong(seat.get("tenant_id"));
        } else {
            targetTenant = TenantContextHolder.getRequiredTenantId();
        }
        String cleanReason = (reason == null || reason.isBlank()) ? "孤儿单原路退回" : cut(reason.trim(), 50);
        String rid = (requestId == null || requestId.isBlank()) ? ("orphan-" + payTxnId) : cut(requestId.trim(), 64);
        return TenantUtils.execute(targetTenant, () -> executeOrphanRefund(payTxnId, cleanReason, rid, platformMode));
    }

    private OrphanRefundResult executeOrphanRefund(Long payTxnId, String reason, String rid, boolean platformMode) {
        // 1. 独立事务加行锁抢占/复用 kind=3 孤儿退款单
        OrphanReserve reserved = freshTx.execute(tx -> {
            txnMapper.lockById(payTxnId);
            BarPayChannelTxnDO pay = txnMapper.selectById(payTxnId);
            if (pay == null || pay.getKind() != BarPayChannelTxnDO.KIND_PAY) {
                throw exception(PAY_CHANNEL_TXN_NOT_EXISTS);
            }
            if (pay.getStatus() != BarPayChannelTxnDO.PAY_ORPHAN) {
                throw exception(PAY_ORPHAN_NOT_ORPHAN);
            }
            if (Integer.valueOf(BarPayChannelTxnDO.ORPHAN_REFUND_DONE).equals(pay.getOrphanRefundStatus())) {
                throw exception(PAY_ORPHAN_ALREADY_REFUNDED);
            }
            // 二次核查本地 payment 确未入账（防钱货两空；paymentId=0 表示独立意图单未入账）
            if (pay.getPaymentId() != null && pay.getPaymentId() > 0L) {
                BarPaymentDO localPay = paymentMapper.selectById(pay.getPaymentId());
                if (localPay != null && Integer.valueOf(BarPaymentDO.STATUS_RECEIVED).equals(localPay.getStatus())) {
                    throw exception(PAY_ORPHAN_LOCAL_PAID);
                }
            }
            // Helium P1-#9：改按 payTxnNo 查重，彻底杜绝 paymentId=null/0 时查重失效引发双退
            List<BarPayChannelTxnDO> existing = txnMapper.selectList(new LambdaQueryWrapperX<BarPayChannelTxnDO>()
                    .eq(BarPayChannelTxnDO::getPayTxnNo, pay.getTxnNo())
                    .eq(BarPayChannelTxnDO::getKind, BarPayChannelTxnDO.KIND_ORPHAN_REFUND)
                    .orderByAsc(BarPayChannelTxnDO::getId));
            BarPayChannelTxnDO doneRow = existing.stream()
                    .filter(r -> r.getStatus() == BarPayChannelTxnDO.REFUND_RECORDED)
                    .findFirst().orElse(null);
            if (doneRow != null) {
                // Helium P2-3：返回 null refundRow 让 freshTx 正常提交自愈状态，退出事务后再抛 PAY_ORPHAN_ALREADY_REFUNDED
                txnMapper.update(null, new LambdaUpdateWrapper<BarPayChannelTxnDO>()
                        .eq(BarPayChannelTxnDO::getId, pay.getId())
                        .set(BarPayChannelTxnDO::getOrphanRefundStatus, BarPayChannelTxnDO.ORPHAN_REFUND_DONE));
                return new OrphanReserve(pay, null);
            }
            BarPayChannelTxnDO open = existing.stream()
                    .filter(r -> r.getStatus() == BarPayChannelTxnDO.REFUND_PENDING
                            || r.getStatus() == BarPayChannelTxnDO.REFUND_CHANNEL_DONE)
                    .findFirst().orElse(null);
            LocalDateTime now = LocalDateTime.now();
            if (open != null) {
                if (open.getStatus() == BarPayChannelTxnDO.REFUND_PENDING) {
                    if (open.getCallingUntil() != null && open.getCallingUntil().isAfter(now)) {
                        throw exception(PAY_CHANNEL_REFUND_BUSY);
                    }
                    LocalDateTime until = now.plusSeconds(CALLING_SECONDS);
                    txnMapper.update(null, new LambdaUpdateWrapper<BarPayChannelTxnDO>()
                            .eq(BarPayChannelTxnDO::getId, open.getId())
                            .set(BarPayChannelTxnDO::getCallingUntil, until));
                    open.setCallingUntil(until);
                }
                return new OrphanReserve(pay, open);
            }
            // Opus P1-2：若该孤儿单曾有失败退款记录，门店侧严禁自助换号重试（必须由平台人工核查后带新 requestId 发起，防双退）
            boolean hasPriorFailed = existing.stream().anyMatch(r -> r.getStatus() == BarPayChannelTxnDO.REFUND_FAILED);
            if (hasPriorFailed) {
                if (!platformMode) {
                    throw exception(PAY_CHANNEL_REFUND_FAILED, "上次孤儿单退款失败，为防重复退款请联系平台人工核查后再处理");
                }
                if (rid != null && existing.stream().anyMatch(r -> rid.equals(r.getRequestId())
                        && r.getStatus() == BarPayChannelTxnDO.REFUND_FAILED)) {
                    throw exception(REQUEST_ID_REUSED);
                }
            }
            BarPayChannelTxnDO row = new BarPayChannelTxnDO();
            row.setKind(BarPayChannelTxnDO.KIND_ORPHAN_REFUND);
            row.setTxnNo(newNo("R"));
            row.setPayTxnNo(pay.getTxnNo());
            row.setChannel(pay.getChannel());
            row.setConfigKey(pay.getConfigKey());
            row.setSubMchId(pay.getSubMchId());
            row.setBizScene(pay.getBizScene());
            row.setOrderId(pay.getOrderId());
            row.setPaymentId(pay.getPaymentId());
            row.setAmount(pay.getAmount());
            row.setStatus(BarPayChannelTxnDO.REFUND_PENDING);
            row.setRequestId(rid);
            row.setCallingUntil(now.plusSeconds(CALLING_SECONDS));
            txnMapper.insert(row);
            txnMapper.update(null, new LambdaUpdateWrapper<BarPayChannelTxnDO>()
                    .eq(BarPayChannelTxnDO::getId, pay.getId())
                    .set(BarPayChannelTxnDO::getOrphanRefundStatus, BarPayChannelTxnDO.ORPHAN_REFUND_ING));
            return new OrphanReserve(pay, row);
        });

        BarPayChannelTxnDO pay = reserved.pay();
        BarPayChannelTxnDO refundRow = reserved.refundRow();
        if (refundRow == null) {
            throw exception(PAY_ORPHAN_ALREADY_REFUNDED);
        }
        String channelRefundNo = refundRow.getChannelTradeNo();
        if (refundRow.getStatus() != BarPayChannelTxnDO.REFUND_CHANNEL_DONE) {
            BarPayChannel ch = find(pay.getChannel());
            if (ch == null) {
                releaseRefund(refundRow.getId());
                throw exception(PAY_CHANNEL_UNKNOWN);
            }
            BarPayChannel.RefundResult res;
            try {
                res = ch.refund(new BarPayChannel.RefundReq(
                        refundRow.getTxnNo(), pay.getTxnNo(), pay.getChannelTradeNo(),
                        pay.getAmount(), pay.getAmount(), reason, routeOf(pay)));
            } catch (ServiceException e) {
                if (PAY_CHANNEL_REFUND_UNKNOWN.getCode().equals(e.getCode())) {
                    releaseRefund(refundRow.getId());
                    throw e;
                }
                closeRefund(refundRow.getId(), BarPayChannelTxnDO.REFUND_FAILED, null, e.getMessage());
                resetOrphanStatusToNone(pay.getId());
                throw e;
            } catch (RuntimeException e) {
                releaseRefund(refundRow.getId());
                throw exception(PAY_CHANNEL_REFUND_UNKNOWN);
            }
            if (res == null) {
                releaseRefund(refundRow.getId());
                throw exception(PAY_CHANNEL_REFUND_UNKNOWN);
            }
            if (res.status() == BarPayChannel.Status.CLOSED) {
                closeRefund(refundRow.getId(), BarPayChannelTxnDO.REFUND_FAILED, null, "通道拒绝孤儿单退款");
                resetOrphanStatusToNone(pay.getId());
                throw exception(PAY_CHANNEL_REFUND_FAILED, "通道拒绝孤儿单退款");
            }
            // Opus P1-1：孤儿单退款返回 PENDING/PROCESSING 严禁消警标已退，保持 ORPHAN_REFUND_ING + 同一退款号待查单对账
            if (res.status() != BarPayChannel.Status.SUCCESS) {
                markRefundProcessing(refundRow.getId(), res.channelRefundNo());
                throw exception(PAY_CHANNEL_REFUND_UNKNOWN);
            }
            channelRefundNo = res.channelRefundNo();
        }
        final String finalRefundNo = cut(channelRefundNo, 64);
        freshTx.executeWithoutResult(tx -> {
            LocalDateTime doneAt = LocalDateTime.now();
            txnMapper.update(null, new LambdaUpdateWrapper<BarPayChannelTxnDO>()
                    .eq(BarPayChannelTxnDO::getId, refundRow.getId())
                    .set(BarPayChannelTxnDO::getStatus, BarPayChannelTxnDO.REFUND_RECORDED)
                    .set(BarPayChannelTxnDO::getChannelTradeNo, finalRefundNo)
                    .set(BarPayChannelTxnDO::getCallingUntil, null)
                    .set(BarPayChannelTxnDO::getNote, cut("孤儿单已原路退回：" + reason, 200))
                    .set(BarPayChannelTxnDO::getDoneAt, doneAt));
            txnMapper.update(null, new LambdaUpdateWrapper<BarPayChannelTxnDO>()
                    .eq(BarPayChannelTxnDO::getId, pay.getId())
                    .set(BarPayChannelTxnDO::getOrphanRefundStatus, BarPayChannelTxnDO.ORPHAN_REFUND_DONE)
                    .set(BarPayChannelTxnDO::getDoneAt, doneAt)
                    .set(BarPayChannelTxnDO::getNote, cut("孤儿单已原路退回(" + refundRow.getTxnNo() + ")", 200)));
        });
        OrphanRefundResult out = new OrphanRefundResult();
        out.setPayTxnId(pay.getId());
        out.setRefundTxnNo(refundRow.getTxnNo());
        out.setChannelRefundNo(finalRefundNo);
        out.setAmount(pay.getAmount());
        return out;
    }

    private void resetOrphanStatusToNone(Long payTxnId) {
        freshTx.executeWithoutResult(tx -> txnMapper.update(null, new LambdaUpdateWrapper<BarPayChannelTxnDO>()
                .eq(BarPayChannelTxnDO::getId, payTxnId)
                .eq(BarPayChannelTxnDO::getOrphanRefundStatus, BarPayChannelTxnDO.ORPHAN_REFUND_ING)
                .set(BarPayChannelTxnDO::getOrphanRefundStatus, BarPayChannelTxnDO.ORPHAN_REFUND_NONE)));
    }

    private record OrphanReserve(BarPayChannelTxnDO pay, BarPayChannelTxnDO refundRow) {}

    // ========== 1.0.0 Batch 1（1A 细化 #1）：平台侧门店“通道实收 ÷ 系统已结总额”防跳码预警 ==========

    public List<ShopChannelRatioVO> channelRatioMonitor(int days, int warnPct, int minLowDays, Long tenantId, boolean includeMock) {
        int d = Math.max(1, Math.min(days, 30));
        int warnThreshold = Math.max(1, Math.min(warnPct, 100));
        int needDays = Math.max(1, Math.min(minLowDays, d));
        LocalDate to = BarBizDayService.naturalDate(LocalDateTime.now());
        LocalDate from = to.minusDays(d - 1L);
        LocalDateTime fromAt = from.atTime(BarBizDayService.CUT_HOUR, 0);
        LocalDateTime toAt = to.plusDays(1L).atTime(BarBizDayService.CUT_HOUR, 0);

        List<Map<String, Object>> settledRows = TenantUtils.executeIgnore(
                () -> txnMapper.selectDailySettledByShop(from, to, tenantId));
        List<Map<String, Object>> chRows = TenantUtils.executeIgnore(
                () -> txnMapper.selectDailyChannelNetByShop(fromAt, toAt, tenantId, includeMock));

        Map<Long, Map<LocalDate, Long>> settledMap = new LinkedHashMap<>();
        for (Map<String, Object> r : settledRows) {
            Long tid = toLong(r.get("tenant_id"));
            LocalDate bd = toLocalDate(r.get("biz_date"));
            long amt = toLongVal(r.get("settled_fen"));
            if (tid != null && bd != null) {
                settledMap.computeIfAbsent(tid, k -> new HashMap<>()).put(bd, amt);
            }
        }
        Map<Long, Map<LocalDate, Long>> channelMap = new LinkedHashMap<>();
        for (Map<String, Object> r : chRows) {
            Long tid = toLong(r.get("tenant_id"));
            LocalDate bd = toLocalDate(r.get("biz_date"));
            long amt = toLongVal(r.get("channel_net_fen"));
            if (tid != null && bd != null) {
                channelMap.computeIfAbsent(tid, k -> new HashMap<>()).put(bd, amt);
            }
        }
        Set<Long> allTenants = new LinkedHashSet<>(settledMap.keySet());
        allTenants.addAll(channelMap.keySet());

        List<ShopChannelRatioVO> out = new ArrayList<>();
        for (Long tid : allTenants) {
            Map<LocalDate, Long> sByDay = settledMap.getOrDefault(tid, Map.of());
            Map<LocalDate, Long> cByDay = channelMap.getOrDefault(tid, Map.of());
            long sumSettled = 0L;
            long sumChannel = 0L;
            int curStreak = 0;
            int maxStreak = 0;
            int operatingDays = 0;
            for (LocalDate cur = from; !cur.isAfter(to); cur = cur.plusDays(1)) {
                long s = sByDay.getOrDefault(cur, 0L);
                long c = Math.max(0L, cByDay.getOrDefault(cur, 0L));
                sumSettled += s;
                sumChannel += c;
                if (s > 0) {
                    operatingDays++;
                    int pct = (int) Math.min(100L, (c * 100L) / s);
                    if (pct < warnThreshold) {
                        curStreak++;
                        maxStreak = Math.max(maxStreak, curStreak);
                    } else {
                        curStreak = 0;
                    }
                }
            }
            int ratioPct = sumSettled <= 0 ? 0 : (int) Math.min(100L, (Math.max(0L, sumChannel) * 100L) / sumSettled);
            TenantDO t = tenantService.getTenant(tid);
            ShopChannelRatioVO vo = new ShopChannelRatioVO();
            vo.setTenantId(tid);
            vo.setShopName(t == null ? ("门店#" + tid) : t.getName());
            vo.setDays(d);
            vo.setOperatingDays(operatingDays);
            vo.setSettledTotalFen(sumSettled);
            vo.setChannelNetFen(sumChannel);
            vo.setRatioPct(ratioPct);
            vo.setConsecutiveLowDays(curStreak);
            vo.setMaxConsecutiveLowDays(maxStreak);
            vo.setWarn(maxStreak >= needDays && sumSettled > 0);
            vo.setWarnReason(vo.isWarn() ? ("连续 " + maxStreak + " 个营业日通道实收占比低于 " + warnThreshold + "%，疑似跳码走个人码") : null);
            out.add(vo);
        }
        out.sort(Comparator.comparing(ShopChannelRatioVO::isWarn).reversed()
                .thenComparingInt(ShopChannelRatioVO::getRatioPct));
        return out;
    }

    // ========== 原路退款（BarPayChannelHook，使用原流水 RouteContext 快照） ==========

    @Override
    public boolean viaChannel(Long paymentId) {
        BarPayChannelTxnDO pay = paymentId == null ? null : payTxnOf(paymentId);
        return pay != null && pay.getStatus() == BarPayChannelTxnDO.PAY_PAID;
    }

    @Override
    public java.util.Set<Long> viaChannelIds(java.util.Collection<Long> paymentIds) {
        if (paymentIds == null || paymentIds.isEmpty()) {
            return java.util.Set.of();
        }
        return txnMapper.selectList(new LambdaQueryWrapperX<BarPayChannelTxnDO>()
                        .select(BarPayChannelTxnDO::getPaymentId)
                        .in(BarPayChannelTxnDO::getPaymentId, paymentIds)
                        .eq(BarPayChannelTxnDO::getKind, BarPayChannelTxnDO.KIND_PAY)
                        .eq(BarPayChannelTxnDO::getStatus, BarPayChannelTxnDO.PAY_PAID))
                .stream().map(BarPayChannelTxnDO::getPaymentId).filter(java.util.Objects::nonNull)
                .collect(java.util.stream.Collectors.toSet());
    }

    private static void requireNoTx() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw exception(PAY_CHANNEL_IN_TX);
        }
    }

    @Override
    public Ticket beforeRefund(BarPaymentDO payment, Integer amount, String requestId, String reason) {
        if (payment == null) {
            return null;
        }
        BarPayChannelTxnDO pay = payTxnOf(payment.getId());
        if (pay == null || pay.getStatus() != BarPayChannelTxnDO.PAY_PAID) {
            return null;
        }
        requireNoTx();
        if (amount == null || amount <= 0 || payment.getStatus() != BarPaymentDO.STATUS_RECEIVED) {
            return new Ticket(null);
        }
        BarPayChannel ch = find(pay.getChannel());
        if (ch == null) {
            throw exception(PAY_CHANNEL_UNKNOWN);
        }
        BarPayChannelTxnDO row = freshTx.execute(tx -> reserveRefund(pay, amount, requestId));
        if (row == null) {
            return new Ticket(null);
        }
        if (row.getStatus() == BarPayChannelTxnDO.REFUND_CHANNEL_DONE) {
            return new Ticket(row.getId());
        }
        BarPayChannel.RefundResult result;
        try {
            result = ch.refund(new BarPayChannel.RefundReq(row.getTxnNo(), pay.getTxnNo(), pay.getChannelTradeNo(),
                    amount, pay.getAmount(), reason, routeOf(pay)));
        } catch (ServiceException e) {
            if (PAY_CHANNEL_REFUND_UNKNOWN.getCode().equals(e.getCode())) {
                releaseRefund(row.getId());
                log.error("[支付通道 {}] 退款流水 {}（收款 {}，{} 分）通道没回话，不知道退没退：按同样的金额再退一次会带同一个流水号再问",
                        ch.code(), row.getId(), pay.getPaymentId(), amount);
                throw e;
            }
            closeRefund(row.getId(), BarPayChannelTxnDO.REFUND_FAILED, null, e.getMessage());
            throw e;
        } catch (RuntimeException e) {
            releaseRefund(row.getId());
            log.error("[支付通道 {}] 退款流水 {} 调通道出了意外：{}", ch.code(), row.getId(), e.getClass().getSimpleName());
            throw exception(PAY_CHANNEL_REFUND_UNKNOWN);
        }
        if (result == null) {
            releaseRefund(row.getId());
            throw exception(PAY_CHANNEL_REFUND_UNKNOWN);
        }
        if (result.status() == BarPayChannel.Status.CLOSED) {
            closeRefund(row.getId(), BarPayChannelTxnDO.REFUND_FAILED, null, "通道说没退成");
            throw exception(PAY_CHANNEL_REFUND_FAILED, "通道说没退成");
        }
        // Opus P1-1：退款返回 PENDING/PROCESSING 严禁当场标已退并记本地账，锁住原退款号并挂补偿查单
        if (result.status() != BarPayChannel.Status.SUCCESS) {
            markRefundProcessing(row.getId(), result.channelRefundNo());
            throw exception(PAY_CHANNEL_REFUND_UNKNOWN);
        }
        closeRefund(row.getId(), BarPayChannelTxnDO.REFUND_CHANNEL_DONE, result.channelRefundNo(), null);
        return new Ticket(row.getId());
    }

    private BarPayChannelTxnDO reserveRefund(BarPayChannelTxnDO pay, int amount, String requestId) {
        txnMapper.lockById(pay.getId());
        List<BarPayChannelTxnDO> refunds = txnMapper.selectList(new LambdaQueryWrapperX<BarPayChannelTxnDO>()
                .eq(BarPayChannelTxnDO::getPaymentId, pay.getPaymentId())
                .eq(BarPayChannelTxnDO::getKind, BarPayChannelTxnDO.KIND_REFUND)
                .orderByAsc(BarPayChannelTxnDO::getId));
        if (requestId != null && refunds.stream().anyMatch(r -> requestId.equals(r.getRequestId())
                && r.getStatus() == BarPayChannelTxnDO.REFUND_RECORDED)) {
            return null;
        }
        BarPayChannelTxnDO open = refunds.stream().filter(r -> r.getStatus() == BarPayChannelTxnDO.REFUND_PENDING
                || r.getStatus() == BarPayChannelTxnDO.REFUND_CHANNEL_DONE).findFirst().orElse(null);
        LocalDateTime now = LocalDateTime.now();
        if (open != null) {
            if (open.getAmount() != amount) {
                throw exception(PAY_CHANNEL_REFUND_OPEN, yuan(open.getAmount()));
            }
            if (open.getStatus() == BarPayChannelTxnDO.REFUND_PENDING) {
                if (open.getCallingUntil() != null && open.getCallingUntil().isAfter(now)) {
                    throw exception(PAY_CHANNEL_REFUND_BUSY);
                }
                LocalDateTime until = now.plusSeconds(CALLING_SECONDS);
                txnMapper.update(null, new LambdaUpdateWrapper<BarPayChannelTxnDO>()
                        .eq(BarPayChannelTxnDO::getId, open.getId()).set(BarPayChannelTxnDO::getCallingUntil, until));
                open.setCallingUntil(until);
            }
            return open;
        }
        BarPaymentDO payment = paymentMapper.selectById(pay.getPaymentId());
        if (payment == null || payment.getStatus() != BarPaymentDO.STATUS_RECEIVED
                || amount > payment.getAmount() - (payment.getRefundedAmount() == null ? 0 : payment.getRefundedAmount())) {
            return null;
        }
        BarPayChannelTxnDO row = new BarPayChannelTxnDO();
        row.setKind(BarPayChannelTxnDO.KIND_REFUND);
        row.setTxnNo(newNo("R"));
        row.setPayTxnNo(pay.getTxnNo());
        row.setChannel(pay.getChannel());
        row.setConfigKey(pay.getConfigKey());
        row.setSubMchId(pay.getSubMchId());
        row.setBizScene(pay.getBizScene());
        row.setOrderId(pay.getOrderId());
        row.setPaymentId(pay.getPaymentId());
        row.setAmount(amount);
        row.setStatus(BarPayChannelTxnDO.REFUND_PENDING);
        row.setRequestId(requestId);
        row.setCallingUntil(now.plusSeconds(CALLING_SECONDS));
        txnMapper.insert(row);
        return row;
    }

    private void closeRefund(Long id, int status, String channelRefundNo, String note) {
        freshTx.executeWithoutResult(tx -> txnMapper.update(null, new LambdaUpdateWrapper<BarPayChannelTxnDO>()
                .eq(BarPayChannelTxnDO::getId, id)
                .eq(BarPayChannelTxnDO::getStatus, BarPayChannelTxnDO.REFUND_PENDING)
                .set(BarPayChannelTxnDO::getStatus, status)
                .set(channelRefundNo != null, BarPayChannelTxnDO::getChannelTradeNo, cut(channelRefundNo, 64))
                .set(note != null, BarPayChannelTxnDO::getNote, cut(note, 200))
                .set(BarPayChannelTxnDO::getCallingUntil, null)
                .set(BarPayChannelTxnDO::getNextQueryAt, null)
                // Opus P2-1：通道退成或失败当下即写死完成时间，后续本地记账不覆盖，防跨 06:00 营业日代理分润重复扣减
                .set(status == BarPayChannelTxnDO.REFUND_CHANNEL_DONE || status == BarPayChannelTxnDO.REFUND_FAILED,
                        BarPayChannelTxnDO::getDoneAt, LocalDateTime.now())));
    }

    /** Opus P1-1：通道返回 PROCESSING/PENDING 时释放即时占位但保持 REFUND_PENDING 与原退款号，并排入补偿查退款队列 */
    private void markRefundProcessing(Long id, String channelRefundNo) {
        LocalDateTime nextAt = LocalDateTime.now().plusSeconds(30);
        freshTx.executeWithoutResult(tx -> txnMapper.update(null, new LambdaUpdateWrapper<BarPayChannelTxnDO>()
                .eq(BarPayChannelTxnDO::getId, id)
                .eq(BarPayChannelTxnDO::getStatus, BarPayChannelTxnDO.REFUND_PENDING)
                .set(channelRefundNo != null, BarPayChannelTxnDO::getChannelTradeNo, cut(channelRefundNo, 64))
                .set(BarPayChannelTxnDO::getCallingUntil, null)
                .set(BarPayChannelTxnDO::getNextQueryAt, nextAt)
                .set(BarPayChannelTxnDO::getNote, "通道退款处理中，已锁定原退款单号并排入自动查单对账，请勿重复操作")));
    }

    private void releaseRefund(Long id) {
        LocalDateTime nextAt = LocalDateTime.now().plusSeconds(30);
        freshTx.executeWithoutResult(tx -> txnMapper.update(null, new LambdaUpdateWrapper<BarPayChannelTxnDO>()
                .eq(BarPayChannelTxnDO::getId, id)
                .eq(BarPayChannelTxnDO::getStatus, BarPayChannelTxnDO.REFUND_PENDING)
                .set(BarPayChannelTxnDO::getCallingUntil, null)
                .set(BarPayChannelTxnDO::getNextQueryAt, nextAt)
                .set(BarPayChannelTxnDO::getNote, "通道没回话，不知道退没退：已排入自动查单，按同样金额再退也会带同一个流水号再问，不会多退")));
    }

    @Override
    public void refundNotRecorded(Ticket ticket, Throwable cause) {
        if (ticket == null || ticket.txnId() == null) {
            return;
        }
        String why = cause == null ? "" : cause instanceof ServiceException ? cause.getMessage() : cause.getClass().getSimpleName();
        log.error("[支付通道] 退款流水 {} 通道已经退了，本地没记上：{}。按同样的金额再退一次会接着记，不会多退", ticket.txnId(), why);
        try {
            freshTx.executeWithoutResult(tx -> txnMapper.update(null, new LambdaUpdateWrapper<BarPayChannelTxnDO>()
                    .eq(BarPayChannelTxnDO::getId, ticket.txnId())
                    .eq(BarPayChannelTxnDO::getStatus, BarPayChannelTxnDO.REFUND_CHANNEL_DONE)
                    .set(BarPayChannelTxnDO::getNote, cut("通道已退，本地没记上：" + why + "。按同样的金额再退一次就接上，不会多退", 200))));
        } catch (RuntimeException e) {
            log.error("[支付通道] 退款流水 {} 的说明没写上：{}", ticket.txnId(), e.getClass().getSimpleName());
        }
    }

    @Override
    public void afterRefundRecorded(Ticket ticket, Long refundId) {
        if (ticket == null) {
            return;
        }
        if (ticket.txnId() == null) {
            throw exception(PAY_CHANNEL_REFUND_RETRY);
        }
        int rows = txnMapper.update(null, new LambdaUpdateWrapper<BarPayChannelTxnDO>()
                .eq(BarPayChannelTxnDO::getId, ticket.txnId())
                .eq(BarPayChannelTxnDO::getStatus, BarPayChannelTxnDO.REFUND_CHANNEL_DONE)
                .set(BarPayChannelTxnDO::getStatus, BarPayChannelTxnDO.REFUND_RECORDED)
                .set(BarPayChannelTxnDO::getNote, null)
                .set(BarPayChannelTxnDO::getRefundId, refundId)
                // Opus P2-1：保留通道退成时刻的 done_at，不再覆盖，防止跨 06:00 营业日归属漂移
                .setSql("done_at = COALESCE(done_at, NOW())"));
        if (rows != 1) {
            throw exception(PAY_CHANNEL_REFUND_RETRY);
        }
    }

    // ========== 取消等待支付的收款之前：先关单（使用原流水 RouteContext 快照） ==========

    @Override
    public void beforeCancel(BarPaymentDO payment) {
        if (payment == null || payment.getStatus() != BarPaymentDO.STATUS_PENDING) {
            return;
        }
        BarPayChannelTxnDO txn = payTxnOf(payment.getId());
        if (txn == null || txn.getStatus() != BarPayChannelTxnDO.PAY_PENDING) {
            return;
        }
        requireNoTx();
        BarPayChannel ch = find(txn.getChannel());
        if (ch == null) {
            throw exception(PAY_CHANNEL_UNKNOWN);
        }
        BarPayChannel.CloseResult r;
        try {
            r = ch.close(txn.getTxnNo(), routeOf(txn));
        } catch (ServiceException e) {
            log.error("[支付通道 {}] 流水 {}（收款 {}）关单没成：{}。本地这一笔没有取消", ch.code(), txn.getId(), txn.getPaymentId(), e.getMessage());
            throw e;
        } catch (RuntimeException e) {
            log.error("[支付通道 {}] 流水 {}（收款 {}）关单出了意外：{}。本地这一笔没有取消", ch.code(), txn.getId(), txn.getPaymentId(),
                    e.getClass().getSimpleName());
            throw exception(PAY_CHANNEL_CLOSE_UNKNOWN);
        }
        if (r != null && r.status() == BarPayChannel.Status.CLOSED) {
            markClosed(txn.getId(), null);
            return;
        }
        if (r != null && r.status() == BarPayChannel.Status.SUCCESS) {
            if ((ch.isRealChannel() && r.amount() == null) || (r.amount() != null && !r.amount().equals(txn.getAmount()))) {
                note(txn.getId(), "金额不符：通道关单时说已付 " + r.amount() + " 分，本地 " + txn.getAmount() + " 分，没入账");
                log.error("[支付通道 {}] 流水 {} 关单时通道说已付 {} 分，本地 {} 分，没入账", ch.code(), txn.getId(), r.amount(), txn.getAmount());
                throw exception(PAY_CHANNEL_AMOUNT_MISMATCH);
            }
            settlePaid(ch, txn, r.channelTradeNo(), r.method(), TenantContextHolder.getTenantId(), null);
            BarPayChannelTxnDO now = txnMapper.selectById(txn.getId());
            throw exception(now != null && now.getStatus() == BarPayChannelTxnDO.PAY_PAID
                    ? PAY_CHANNEL_CANCEL_PAID : PAY_CHANNEL_CANCEL_PAID_STUCK);
        }
        log.error("[支付通道 {}] 流水 {}（收款 {}）关单的回话看不懂。本地这一笔没有取消", ch.code(), txn.getId(), txn.getPaymentId());
        throw exception(PAY_CHANNEL_CLOSE_UNKNOWN);
    }

    public void requireOwnPayNo(String payNo) {
        BarPayChannelTxnDO txn = payNo == null ? null : txnMapper.selectOne(BarPayChannelTxnDO::getTxnNo, payNo);
        if (txn == null) {
            throw exception(PAY_CHANNEL_TXN_NOT_EXISTS);
        }
    }

    public List<TxnVO> list(Long paymentId, Long orderId) {
        if (paymentId == null && orderId == null) {
            return List.of();
        }
        return txnMapper.selectList(new LambdaQueryWrapperX<BarPayChannelTxnDO>()
                        .eqIfPresent(BarPayChannelTxnDO::getPaymentId, paymentId)
                        .eqIfPresent(BarPayChannelTxnDO::getOrderId, orderId)
                        .orderByAsc(BarPayChannelTxnDO::getId))
                .stream().map(BarPayChannelService::toVO).toList();
    }

    /** 客人端查单状态（返回实体供属主校验） */
    public BarPayChannelTxnDO payTxnEntity(Long paymentId, String payNo) {
        if (payNo != null && !payNo.isBlank()) {
            return payTxnByNo(payNo);
        }
        return paymentId == null ? null : payTxnOf(paymentId);
    }

    public BarPayChannelTxnDO payTxnByNo(String payNo) {
        return payNo == null || payNo.isBlank() ? null : txnMapper.selectOne(new LambdaQueryWrapperX<BarPayChannelTxnDO>()
                .eq(BarPayChannelTxnDO::getTxnNo, payNo.trim())
                .eq(BarPayChannelTxnDO::getKind, BarPayChannelTxnDO.KIND_PAY));
    }

    // ========== 内部辅助 ==========

    private BarPayChannelTxnDO payTxnOf(Long paymentId) {
        if (paymentId == null || paymentId <= 0L) {
            return null;
        }
        return txnMapper.selectOne(new LambdaQueryWrapperX<BarPayChannelTxnDO>()
                .eq(BarPayChannelTxnDO::getPaymentId, paymentId)
                .eq(BarPayChannelTxnDO::getKind, BarPayChannelTxnDO.KIND_PAY));
    }

    private void note(Long txnId, String text) {
        txnMapper.update(null, new LambdaUpdateWrapper<BarPayChannelTxnDO>()
                .eq(BarPayChannelTxnDO::getId, txnId).set(BarPayChannelTxnDO::getNote, cut(text, 200)));
    }

    private void asUser(Long userId, Long tenantId, HttpServletRequest request, Runnable work) {
        LoginUser user = new LoginUser();
        user.setId(userId);
        user.setUserType(UserTypeEnum.ADMIN.getValue());
        user.setTenantId(tenantId);
        try {
            SecurityFrameworkUtils.setLoginUser(user, request);
            work.run();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private static String newNo(String prefix) {
        byte[] bytes = new byte[13];
        RANDOM.nextBytes(bytes);
        return prefix + HexFormat.of().withUpperCase().formatHex(bytes);
    }

    private static boolean isScan(Integer method) {
        return method != null && (method == BarPaymentDO.METHOD_WECHAT || method == BarPaymentDO.METHOD_ALIPAY);
    }

    private static String cut(String s, int max) {
        return s == null ? null : s.length() > max ? s.substring(0, max) : s;
    }

    private static String yuan(int fen) {
        return fen % 100 == 0 ? String.valueOf(fen / 100) : String.format("%.2f", fen / 100.0);
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest((text == null ? "" : text).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("这台机器算不了 SHA-256", e);
        }
    }

    private static String writePayload(BarPayChannel.CreateResult result) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("kind", result.kind());
        map.put("codeContent", result.codeContent());
        map.put("params", result.params() == null ? Map.of() : result.params());
        String json = JsonUtils.toJsonString(map);
        return json.length() > 2000 ? null : json;
    }

    private static BarPayChannel.CreateResult readPayload(String payload) {
        JsonNode json = payload == null ? null : JsonUtils.parseTreeQuietly(payload);
        if (json == null || !json.isObject()) {
            return null;
        }
        Map<String, String> params = new LinkedHashMap<>();
        JsonNode p = json.get("params");
        if (p != null && p.isObject()) {
            p.fields().forEachRemaining(e -> params.put(e.getKey(), e.getValue().asText()));
        }
        return new BarPayChannel.CreateResult(textOf(json, "kind"), textOf(json, "codeContent"), params);
    }

    private static String textOf(JsonNode json, String field) {
        JsonNode node = json.get(field);
        return node == null || node.isNull() ? null : node.asText();
    }

    /** 1.0.0 Batch 1（Helium P1-2）：复用意图 rid 时严格比对关键业务参数，严防改桌/改酒/改价错发错付 */
    private static void verifyGiftIntentMatch(BarPayChannelTxnDO txn, Long targetOrderId, int amountFen, String guestMetaJson) {
        if (!Objects.equals(txn.getOrderId(), targetOrderId) || !Objects.equals(txn.getAmount(), amountFen)) {
            throw exception(REQUEST_ID_REUSED);
        }
        JsonNode a = txn.getGuestMeta() == null ? null : JsonUtils.parseTreeQuietly(txn.getGuestMeta());
        JsonNode b = guestMetaJson == null ? null : JsonUtils.parseTreeQuietly(guestMetaJson);
        if (a == null || b == null) {
            throw exception(REQUEST_ID_REUSED);
        }
        for (String k : List.of("kind", "fromTableId", "targetOrderId", "productId", "skuId", "fromLabel", "message")) {
            if (!Objects.equals(textOf(a, k), textOf(b, k))) {
                throw exception(REQUEST_ID_REUSED);
            }
        }
        JsonNode ra = a.get("recipeOptionIds");
        JsonNode rb = b.get("recipeOptionIds");
        boolean aEmpty = ra == null || ra.isNull() || (ra.isArray() && ra.isEmpty());
        boolean bEmpty = rb == null || rb.isNull() || (rb.isArray() && rb.isEmpty());
        if (aEmpty != bEmpty || (!aEmpty && !Objects.equals(ra, rb))) {
            throw exception(REQUEST_ID_REUSED);
        }
    }

    private static Long toLong(Object v) {
        if (v == null) return null;
        if (v instanceof Number n) return n.longValue();
        try { return Long.valueOf(String.valueOf(v)); } catch (Exception e) { return null; }
    }

    private static long toLongVal(Object v) {
        Long l = toLong(v);
        return l == null ? 0L : l;
    }

    private static int toInt(Object v) {
        Long l = toLong(v);
        return l == null ? 0 : l.intValue();
    }

    private static String str(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    private static LocalDateTime toDateTime(Object v) {
        if (v instanceof LocalDateTime ldt) return ldt;
        if (v instanceof java.sql.Timestamp ts) return ts.toLocalDateTime();
        return null;
    }

    private static LocalDate toLocalDate(Object v) {
        if (v instanceof LocalDate d) return d;
        if (v instanceof java.sql.Date d) return d.toLocalDate();
        if (v == null) return null;
        try { return LocalDate.parse(String.valueOf(v).substring(0, 10)); } catch (Exception e) { return null; }
    }

    private static TxnVO toVO(BarPayChannelTxnDO t) {
        if (t == null) {
            return null;
        }
        TxnVO vo = new TxnVO();
        vo.setId(t.getId());
        vo.setKind(t.getKind());
        vo.setTxnNo(t.getTxnNo());
        vo.setPayTxnNo(t.getPayTxnNo());
        vo.setChannel(t.getChannel());
        vo.setConfigKey(t.getConfigKey());
        vo.setSubMchId(t.getSubMchId());
        vo.setBizScene(t.getBizScene());
        vo.setOrderId(t.getOrderId());
        vo.setPaymentId(t.getPaymentId());
        vo.setRefundId(t.getRefundId());
        vo.setAmount(t.getAmount());
        vo.setStatus(t.getStatus());
        vo.setOrphanRefundStatus(t.getOrphanRefundStatus());
        vo.setChannelTradeNo(t.getChannelTradeNo());
        vo.setNotifyCount(t.getNotifyCount());
        vo.setLastNotifyAt(t.getLastNotifyAt());
        vo.setNote(t.getNote());
        vo.setDoneAt(t.getDoneAt());
        vo.setCreateTime(t.getCreateTime());
        return vo;
    }

    @Data
    public static class OrderResult {
        private String channel;
        private String subMchId;
        private String payNo;
        private Integer amount;
        private String kind;
        private String codeContent;
        private Map<String, String> params;
    }

    @Data
    public static class TxnVO {
        private Long id;
        private Integer kind;
        private String txnNo;
        private String payTxnNo;
        private String channel;
        private String configKey;
        private String subMchId;
        private Integer bizScene;
        private Long orderId;
        private Long paymentId;
        private Long refundId;
        private Integer amount;
        private Integer status;
        private Integer orphanRefundStatus;
        private String channelTradeNo;
        private Integer notifyCount;
        private LocalDateTime lastNotifyAt;
        private String note;
        private LocalDateTime doneAt;
        private LocalDateTime createTime;
    }

    @Data
    public static class OrphanVO {
        private Long id;
        private Long tenantId;
        private String shopName;
        private String tableNo;
        private String txnNo;
        private String channel;
        private String subMchId;
        private Long orderId;
        private Long paymentId;
        private Integer amount;
        private String channelTradeNo;
        private String note;
        private Integer orphanRefundStatus;
        private LocalDateTime createTime;
        private LocalDateTime lastNotifyAt;
    }

    @Data
    public static class OrphanRefundResult {
        private Long payTxnId;
        private String refundTxnNo;
        private String channelRefundNo;
        private Integer amount;
    }

    @Data
    public static class ShopChannelRatioVO {
        private Long tenantId;
        private String shopName;
        private int days;
        private int operatingDays;
        private long settledTotalFen;
        private long channelNetFen;
        private int ratioPct;
        private int consecutiveLowDays;
        private int maxConsecutiveLowDays;
        private boolean warn;
        private String warnReason;
    }

    @Data
    public static class Info {
        private String channel;
        private String configKey;
        private String subMchId;
        private boolean ready;
        private String reason;
        private boolean notifyOpen;
        private int notifyRatePerMin;
        private int notifyMaxBytes;
        private List<One> channels;

        @Data
        public static class One {
            private String code;
            private boolean realChannel;
            private boolean active;
            private boolean ready;
            private String reason;
            private boolean notifyOpen;
            private String notifyPath;
        }
    }

}
