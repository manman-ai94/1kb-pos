package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.common.enums.UserTypeEnum;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.security.core.LoginUser;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPayChannelTxnDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPaymentDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarPayChannelTxnMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarPaymentMapper;
import cn.iocoder.yudao.module.bar.service.paychannel.BarPayChannel;
import cn.iocoder.yudao.module.bar.service.paychannel.BarPayChannelMock;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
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
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 支付通道的适配层（0.6.8）：真支付通道（合作方的接口）来之前先立好的那一层。通道自己只管"下单、认通知、退款、查单"
 * （{@link BarPayChannel}，现在两个实现：mock 模拟、real 真通道的骨架），别的都在这里，而且已经用模拟通道整条测过。
 * 以后拿到接口文档，只改 BarPayChannelReal 一个类。
 *
 * 用哪个通道：环境变量 BARPOS_PAY_CHANNEL，mock（默认）或 real。写错了、real 没配齐，后端照样起得来，
 * 只是出码、退款时报一句清楚的话（PAY_CHANNEL_UNKNOWN、PAY_CHANNEL_NOT_CONFIGURED、PAY_CHANNEL_NOT_READY）。
 * 不动现在的收款：/bar/pay/pay 出码、"模拟客人已扫码"、取消，一行没改；这一层是多出来的一条路。
 *
 * 一笔扫码收款走通道的全过程：
 * 1. 店员照旧点收款（/bar/pay/pay，BarPayService.pay），记下一笔"等待支付"的收款。
 * 2. 下单（/bar/pay/channel-order，{@link #createOrder}）：给这笔收款登记一条通道流水（bar_pay_channel_txn，带一个随机的
 *    支付流水号 P…，给通道当商户单号），再调通道的下单，拿回收款码的内容或小程序支付的参数。一笔收款只登记一条（唯一索引兜底），
 *    再调一次原样回上次的结果。调通道不在数据库事务里。
 * 3. 客人付了，通道往 POST /bar/pay/notify/{通道名} 发到账通知（{@link #notify}，不用登录）：
 *    a. 先验签（通道自己验）。验不过：什么都不做，库都不查，只回"没成"。
 *    b. 拿通知里的支付流水号查出是哪家店的哪条流水。店铺只从这里取，通知里写什么店都不看。查不到：拒。
 *    c. 通道名跟流水上记的不一样：拒。金额跟流水上记的不一样：拒，原因记在流水上（note），不入账。
 *    d. 入账：走 BarPayService.confirmReceived，就是"模拟客人已扫码"走的那同一条路（锁单 → 这笔收款还在等待支付才入 → 已收、
 *       班次、营业日、收齐了结清），不另算一遍钱。流水改成"已到账"跟入账在同一个事务里。
 *    e. 同一笔通知来多少次、同时来几条，只入一次账：入账那条路第一件事是锁单，排在后面的看到这笔收款已经不是等待支付，
 *       再看流水已经是"已到账"，就直接回"收到了"。
 *    f. 通道说到账了，本地却入不了账（店员已经取消了这一笔、单子已经结束）：流水记成"待人工"（PAY_ORPHAN），打一条错误日志，
 *       回"收到了"（不然通道会一直重发）。钱在通道那边，要人工原路退回。
 * 4. 通知一直没来：主动查单（/bar/pay/channel-sync，{@link #sync}），通道说付了就照 3d 入账。
 *
 * 到账通知进来时没有登录的人：入账那一下临时当成"出码的那个店员"在做（结清记录上的经手人、自动开的班记他），照 BarGuestService 的做法。
 *
 * 原路退款（{@link #beforeRefund}、{@link #afterRefundRecorded}，BarPayService.refund 只在两处各调一下）：
 * - 只管"通道收到的钱"：这笔收款有一条已到账的通道流水。别的（现金、团购券、会员卡、点"模拟客人已扫码"到账的）照原来的退。
 * - 先让通道退，通道说退了才记本地（BarPayService.refund 开头就是这么定的）。顺序：
 *   登记一条退款流水（随机的退款流水号 R…，自己单独提交）→ 调通道退款（带这个流水号）→ 标"通道已退" → 本地照旧算、照旧记 →
 *   同一个事务里把流水标成"了结"、记下是本地哪一笔退款。退多少、扣谁的业绩，口径一点没动。
 * - 防多退：一笔收款同时最多有一条没了结的退款流水（登记时锁住这笔收款的通道流水排队）。
 *   通道回话丢了、或者通道退了本地没记成：再点一次、金额一样，就接着那一条，带同一个退款流水号去问通道（通道认出是同一次），
 *   不会多退；金额不一样报"有一笔 X 元的退款还没了结，先按这个金额再退一次"。同一个操作编号已经退过记过的，不再碰通道。
 * - 通道明确说没退成：流水作废（REFUND_FAILED），本地一分不动。
 *
 * 每个接口只认本店的数据（靠底座按店铺编号自动加条件）；只有到账通知那一下是先不分店查流水号，再切到流水所在的那家店里做。
 * 这里不把密钥、通知原文写进日志和库：通知只留一个 SHA-256 摘要。
 */
@Slf4j
@Service
public class BarPayChannelService implements BarPayChannelHook {

    private static final SecureRandom RANDOM = new SecureRandom();
    /** 通知原文最长多少字节，超过的直接拒（0.6.9 起在 BarPayNotifyGuard 里拦，回 413） */
    public static final int NOTIFY_MAX_BYTES = 64 * 1024;
    /** 退款流水登记以后，"正在调通道"的记号留多少秒：这段时间里别人不能拿同一条去调通道；进程中途停了，过了这么久别人才能接手 */
    static final int CALLING_SECONDS = 60;

    /** 用哪个通道：mock（默认）、real */
    @Value("${BARPOS_PAY_CHANNEL:mock}")
    private String configured;

    /** 到账通知入口同一个来源 IP 一分钟最多几次（BarPayNotifyGuard 用的同一个数，这里只是给 channel-info 看） */
    @Value("${BARPOS_PAY_NOTIFY_RATE_PER_MIN:" + cn.iocoder.yudao.module.bar.framework.BarPayNotifyGuard.DEFAULT_PER_MIN + "}")
    private int notifyRatePerMin;

    @Autowired
    private List<BarPayChannel> channels;
    @Resource
    private BarPayChannelTxnMapper txnMapper;
    @Resource
    private BarPaymentMapper paymentMapper;
    @Resource
    private BarOrderMapper orderMapper;
    @Resource
    private BarPayService payService;
    @Resource
    private PlatformTransactionManager transactionManager;

    /** 单独开、单独提交的小事务（登记退款流水用）：外面要是还套着一个事务，它回滚了这里登记的也留着 */
    private TransactionTemplate freshTx;

    @PostConstruct
    public void init() {
        freshTx = new TransactionTemplate(transactionManager);
        freshTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        BarPayChannel ch = find(activeCode());
        // 只打通道名和"缺哪几个配置"的变量名，不打任何值
        if (ch == null) {
            log.error("==================== 支付通道配置不对：BARPOS_PAY_CHANNEL 只能是 mock 或 real。后端照常启动，出码走通道、退通道收的钱时会报错 ====================");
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
        return code == null ? null : channels.stream().filter(c -> c.code().equals(code)).findFirst().orElse(null);
    }

    private BarPayChannel active() {
        BarPayChannel ch = find(activeCode());
        if (ch == null) {
            throw exception(PAY_CHANNEL_UNKNOWN);
        }
        return ch;
    }

    // ========== 现在用的哪个通道 ==========

    /** 现在用的哪个通道、能不能用、通知入口开没开；另外把每个通道各自的状态都列出来（填好配置重启以后，在这里看生没生效） */
    public Info info() {
        Info info = new Info();
        info.setChannel(activeCode());
        BarPayChannel ch = find(activeCode());
        info.setReady(ch != null && ch.notReadyReason() == null);
        info.setReason(ch == null ? PAY_CHANNEL_UNKNOWN.getMsg() : ch.notReadyReason());
        info.setNotifyOpen(ch != null && ch.notifyOffReason() == null);
        info.setNotifyRatePerMin(notifyRatePerMin);
        info.setNotifyMaxBytes(NOTIFY_MAX_BYTES);
        List<Info.One> all = new ArrayList<>();
        for (BarPayChannel c : channels) {
            Info.One one = new Info.One();
            one.setCode(c.code());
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

    // ========== 下单 ==========

    /**
     * 给一笔等待支付的扫码收款在通道那边下单，拿回收款码的内容或小程序支付的参数。同一笔再调一次原样回上次的。
     * guestId：客人标识（小程序支付要的 openid），店员出码时不带。调用时不能在数据库事务里（里面要调通道）
     */
    public OrderResult createOrder(Long paymentId, String guestId) {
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
        BarPayChannel ch = active();
        BarPayChannelTxnDO txn = payTxnOf(paymentId);
        if (txn == null) {
            // 通道用不了就不登记（真通道没配齐、没接上，这里就报出去了）
            ch.requireReady();
            txn = new BarPayChannelTxnDO();
            txn.setKind(BarPayChannelTxnDO.KIND_PAY);
            txn.setTxnNo(newNo("P"));
            txn.setChannel(ch.code());
            txn.setOrderId(payment.getOrderId());
            txn.setPaymentId(paymentId);
            txn.setPayOnce(paymentId);
            txn.setAmount(payment.getAmount());
            txn.setStatus(BarPayChannelTxnDO.PAY_PENDING);
            try {
                txnMapper.insert(txn);
            } catch (DuplicateKeyException e) {
                // 同一笔收款两边同时下单：后到的撞了唯一索引，用先到的那一条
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
        BarPayChannel.CreateResult result = readPayload(txn.getPayload());
        if (result == null) {
            requireNoTx();
            BarOrderDO order = orderMapper.selectById(payment.getOrderId());
            result = ch.createOrder(new BarPayChannel.CreateReq(txn.getTxnNo(), txn.getAmount(), payment.getOrderId(),
                    order == null ? null : order.getTableNo(), payment.getMethod(), guestId));
            String payload = writePayload(result);
            if (payload != null) {
                txnMapper.update(null, new LambdaUpdateWrapper<BarPayChannelTxnDO>()
                        .eq(BarPayChannelTxnDO::getId, txn.getId()).set(BarPayChannelTxnDO::getPayload, payload));
            }
        }
        OrderResult out = new OrderResult();
        out.setChannel(ch.code());
        out.setPayNo(txn.getTxnNo());
        out.setAmount(txn.getAmount());
        out.setKind(result.kind());
        out.setCodeContent(result.codeContent());
        out.setParams(result.params() == null ? Map.of() : result.params());
        return out;
    }

    // ========== 到账通知 ==========

    /**
     * 通道发来的到账通知。不用登录，谁都能打到这个地址，所以：先验签，验不过什么都不做。规矩见类开头第 3 步。
     * code 是地址最后那一段的通道名；body 是通知原文；headers 的名字都是小写。回给通道的应答由通道自己定格式
     */
    public BarPayChannel.NotifyReply notify(String code, String body, Map<String, String> headers, HttpServletRequest request) {
        BarPayChannel ch = find(code);
        if (ch == null) {
            return new BarPayChannel.NotifyReply(404, "text/plain;charset=UTF-8", "FAIL");
        }
        if (ch.notifyOffReason() != null) {
            BarPayChannel.NotifyReply off = ch.reply(false, "NOTIFY_OFF");
            return new BarPayChannel.NotifyReply(404, off.contentType(), off.body());
        }
        BarPayChannel.Notify n;
        try {
            n = ch.parseNotify(body, headers);
        } catch (ServiceException e) {
            // 验签没过、内容不对：到此为止，库都不查。日志里只记原因，不记原文
            log.warn("[支付通道 {}] 到账通知被拒：{}", ch.code(), e.getMessage());
            return ch.reply(false, PAY_CHANNEL_SIGN_INVALID.getCode().equals(e.getCode()) ? "SIGN_INVALID"
                    : PAY_CHANNEL_NOTIFY_OFF.getCode().equals(e.getCode()) ? "NOTIFY_OFF" : "NOTIFY_INVALID");
        } catch (RuntimeException e) {
            log.warn("[支付通道 {}] 到账通知解析不了：{}", ch.code(), e.getClass().getSimpleName());
            return ch.reply(false, "NOTIFY_INVALID");
        }
        if (n == null || n.payNo() == null || n.status() == null) {
            return ch.reply(false, "NOTIFY_INVALID");
        }
        String digest = sha256(body);
        // 是哪家店的哪条流水：只从本地流水上取（通知里没有登录的人，通知里写的店也不能信）
        Map<String, Object> seat = TenantUtils.executeIgnore(
                (Callable<Map<String, Object>>) () -> txnMapper.selectSeatByTxnNo(n.payNo()));
        if (seat == null) {
            log.warn("[支付通道 {}] 到账通知里的流水号本地没有（原文摘要 {}）", ch.code(), digest);
            return ch.reply(false, "TXN_NOT_FOUND");
        }
        Long tenantId = ((Number) seat.get("tenant_id")).longValue();
        Long txnId = ((Number) seat.get("id")).longValue();
        try {
            return TenantUtils.execute(tenantId, () -> {
                return handleNotify(ch, tenantId, txnId, n, digest, request);
            });
        } catch (RuntimeException e) {
            // 数据库忙、判了死锁这类：回"没成"，通道过一会儿会再发，再来一次照样只入一次账
            log.error("[支付通道 {}] 到账通知没处理成（流水 {}），等通道重发：{}", ch.code(), txnId, e.toString());
            return ch.reply(false, "RETRY_LATER");
        }
    }

    /** 验过签、找到了流水之后的事。已经切到流水所在的那家店里 */
    private BarPayChannel.NotifyReply handleNotify(BarPayChannel ch, Long tenantId, Long txnId, BarPayChannel.Notify n,
                                                   String digest, HttpServletRequest request) {
        BarPayChannelTxnDO txn = txnMapper.selectById(txnId);
        if (txn == null || txn.getKind() != BarPayChannelTxnDO.KIND_PAY) {
            return ch.reply(false, "TXN_NOT_FOUND");
        }
        if (!ch.code().equals(txn.getChannel())) {
            note(txnId, "别的通道（" + ch.code() + "）发来了这一笔的通知，没认");
            log.error("[支付通道 {}] 流水 {} 是 {} 通道的，这条通知没认", ch.code(), txnId, txn.getChannel());
            return ch.reply(false, "CHANNEL_MISMATCH");
        }
        txnMapper.touchNotify(txnId, LocalDateTime.now(), digest);
        if (n.amount() != txn.getAmount()) {
            note(txnId, "金额不符：通道说 " + n.amount() + " 分，本地 " + txn.getAmount() + " 分，没入账");
            log.error("[支付通道 {}] 流水 {} 金额不符：通道说 {} 分，本地 {} 分，没入账", ch.code(), txnId, n.amount(), txn.getAmount());
            return ch.reply(false, "AMOUNT_MISMATCH");
        }
        switch (n.status()) {
            case SUCCESS -> settlePaid(ch, txn, n.channelTradeNo(), n.method(), tenantId, request);
            case CLOSED -> markClosed(txnId, n.channelTradeNo());
            default -> {
                // 还没付：记一次就行
            }
        }
        return ch.reply(true, null);
    }

    /**
     * 通道说这一笔付了：入账（走 BarPayService.confirmReceived，跟"模拟客人已扫码"同一条路），同一个事务里把流水标成已到账。
     * 已经入过账的直接返回（同一笔来几次只入一次）；入不了账的记成"待人工"。impersonate 给了请求，入账时临时当成出码的店员
     */
    private void settlePaid(BarPayChannel ch, BarPayChannelTxnDO txn, String channelTradeNo, Integer method,
                            Long tenantId, HttpServletRequest impersonate) {
        if (txn.getStatus() == BarPayChannelTxnDO.PAY_PAID || txn.getStatus() == BarPayChannelTxnDO.PAY_ORPHAN) {
            return;
        }
        Long txnId = txn.getId();
        String tradeNo = cut(channelTradeNo, 64);
        // 入账成功之后、同一个事务里：流水改成已到账。改不到（状态被别人动了）就整个回滚，等通道重发
        Runnable markPaid = () -> {
            int rows = txnMapper.update(null, new LambdaUpdateWrapper<BarPayChannelTxnDO>()
                    .eq(BarPayChannelTxnDO::getId, txnId)
                    .in(BarPayChannelTxnDO::getStatus, BarPayChannelTxnDO.PAY_PENDING, BarPayChannelTxnDO.PAY_CLOSED)
                    .set(BarPayChannelTxnDO::getStatus, BarPayChannelTxnDO.PAY_PAID)
                    .set(BarPayChannelTxnDO::getChannelTradeNo, tradeNo)
                    .set(BarPayChannelTxnDO::getDoneAt, LocalDateTime.now())
                    .set(BarPayChannelTxnDO::getNote, null));
            if (rows != 1) {
                throw new IllegalStateException("通道流水 " + txnId + " 的状态变了，这次不入账");
            }
        };
        BarPaymentDO payment = paymentMapper.selectById(txn.getPaymentId());
        Long actor = payment == null ? null : payment.getReceivedBy();
        try {
            if (impersonate != null && actor != null) {
                asUser(actor, tenantId, impersonate, () -> payService.confirmReceived(txn.getPaymentId(), method, markPaid));
            } else {
                payService.confirmReceived(txn.getPaymentId(), method, markPaid);
            }
        } catch (ServiceException e) {
            BarPayChannelTxnDO now = txnMapper.selectById(txnId);
            if (now != null && now.getStatus() == BarPayChannelTxnDO.PAY_PAID) {
                // 同一笔的另一条通知先入了账：这一条什么都不用做
                return;
            }
            // 通道那边钱到了，本地入不了账（这笔收款已经取消、已经用别的办法收了、单子结束了）：记成待人工，不让通道一直重发
            int rows = txnMapper.update(null, new LambdaUpdateWrapper<BarPayChannelTxnDO>()
                    .eq(BarPayChannelTxnDO::getId, txnId)
                    .in(BarPayChannelTxnDO::getStatus, BarPayChannelTxnDO.PAY_PENDING, BarPayChannelTxnDO.PAY_CLOSED)
                    .set(BarPayChannelTxnDO::getStatus, BarPayChannelTxnDO.PAY_ORPHAN)
                    .set(BarPayChannelTxnDO::getChannelTradeNo, tradeNo)
                    .set(BarPayChannelTxnDO::getNote, cut("通道到账了，本地入不了账：" + e.getMessage() + "。要人工原路退回", 200)));
            if (rows == 1) {
                log.error("[支付通道 {}] 流水 {}（收款 {}）通道到账 {} 分，本地入不了账：{}。要人工原路退回",
                        ch.code(), txnId, txn.getPaymentId(), txn.getAmount(), e.getMessage());
            }
        }
    }

    private void markClosed(Long txnId, String channelTradeNo) {
        txnMapper.update(null, new LambdaUpdateWrapper<BarPayChannelTxnDO>()
                .eq(BarPayChannelTxnDO::getId, txnId)
                .eq(BarPayChannelTxnDO::getStatus, BarPayChannelTxnDO.PAY_PENDING)
                .set(BarPayChannelTxnDO::getStatus, BarPayChannelTxnDO.PAY_CLOSED)
                .set(BarPayChannelTxnDO::getChannelTradeNo, cut(channelTradeNo, 64)));
    }

    // ========== 主动查单 ==========

    /** 通知一直没来：去问通道这一笔付了没有，付了就入账。回这笔收款的通道流水现在的样子。调用时不能在数据库事务里 */
    public TxnVO sync(Long paymentId) {
        BarPayChannelTxnDO txn = paymentId == null ? null : payTxnOf(paymentId);
        if (txn == null) {
            throw exception(PAY_CHANNEL_TXN_NOT_EXISTS);
        }
        if (txn.getStatus() == BarPayChannelTxnDO.PAY_PENDING || txn.getStatus() == BarPayChannelTxnDO.PAY_CLOSED) {
            BarPayChannel ch = find(txn.getChannel());
            if (ch == null) {
                throw exception(PAY_CHANNEL_UNKNOWN);
            }
            requireNoTx();
            BarPayChannel.QueryResult q = ch.query(txn.getTxnNo());
            if (q != null && q.status() == BarPayChannel.Status.SUCCESS) {
                if (q.amount() == null || !q.amount().equals(txn.getAmount())) {
                    note(txn.getId(), "金额不符：通道查单说 " + q.amount() + " 分，本地 " + txn.getAmount() + " 分，没入账");
                    throw exception(PAY_CHANNEL_AMOUNT_MISMATCH);
                }
                settlePaid(ch, txn, q.channelTradeNo(), q.method(), null, null);
            } else if (q != null && q.status() == BarPayChannel.Status.CLOSED) {
                markClosed(txn.getId(), q.channelTradeNo());
            }
        }
        return toVO(txnMapper.selectById(txn.getId()));
    }

    // ========== 原路退款（BarPayChannelHook） ==========

    @Override
    public boolean viaChannel(Long paymentId) {
        BarPayChannelTxnDO pay = paymentId == null ? null : payTxnOf(paymentId);
        return pay != null && pay.getStatus() == BarPayChannelTxnDO.PAY_PAID;
    }

    /** 调支付通道的地方都先过这一下：线程上开着数据库事务就直接拒（0.6.9：严禁在事务里、拿着锁调通道） */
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
            // 不是通道收的钱（点"模拟客人已扫码"到账的也在这里）：照原来的退
            return null;
        }
        requireNoTx();
        // 预查：明显不对的不去碰通道，交给本地的核对报出具体的错
        if (amount == null || amount <= 0 || payment.getStatus() != BarPaymentDO.STATUS_RECEIVED) {
            return new Ticket(null);
        }
        BarPayChannel ch = find(pay.getChannel());
        if (ch == null) {
            throw exception(PAY_CHANNEL_UNKNOWN);
        }
        // 1. 登记一条退款流水（单独提交）。同一笔收款的几次退款在这里排队
        BarPayChannelTxnDO row = freshTx.execute(tx -> reserveRefund(pay, amount, requestId));
        if (row == null) {
            return new Ticket(null);
        }
        if (row.getStatus() == BarPayChannelTxnDO.REFUND_CHANNEL_DONE) {
            // 上一次通道已经退了，只差本地记账：不再碰通道
            return new Ticket(row.getId());
        }
        // 2. 调通道退款，带本系统的退款流水号（同一个流水号通道只退一次）
        BarPayChannel.RefundResult result;
        try {
            result = ch.refund(new BarPayChannel.RefundReq(row.getTxnNo(), pay.getTxnNo(), pay.getChannelTradeNo(),
                    amount, pay.getAmount(), reason));
        } catch (ServiceException e) {
            if (PAY_CHANNEL_REFUND_UNKNOWN.getCode().equals(e.getCode())) {
                // 不知道退没退：流水留着（"正在调"的记号放开），下次带同一个流水号再问
                releaseRefund(row.getId());
                log.error("[支付通道 {}] 退款流水 {}（收款 {}，{} 分）通道没回话，不知道退没退：按同样的金额再退一次会带同一个流水号再问",
                        ch.code(), row.getId(), pay.getPaymentId(), amount);
                throw e;
            }
            // 通道明确没退（或者通道根本没接上）：这一条作废，本地一分不动
            closeRefund(row.getId(), BarPayChannelTxnDO.REFUND_FAILED, null, e.getMessage());
            throw e;
        } catch (RuntimeException e) {
            // 别的意外一律当"不知道退没退"：流水留着
            releaseRefund(row.getId());
            log.error("[支付通道 {}] 退款流水 {} 调通道出了意外：{}", ch.code(), row.getId(), e.getClass().getSimpleName());
            throw exception(PAY_CHANNEL_REFUND_UNKNOWN);
        }
        if (result == null || result.status() == BarPayChannel.Status.CLOSED) {
            closeRefund(row.getId(), BarPayChannelTxnDO.REFUND_FAILED, null, "通道说没退成");
            throw exception(PAY_CHANNEL_REFUND_FAILED, "通道说没退成");
        }
        // 3. 通道退了（或受理了）：标"通道已退等本地记账"
        closeRefund(row.getId(), BarPayChannelTxnDO.REFUND_CHANNEL_DONE, result.channelRefundNo(), null);
        return new Ticket(row.getId());
    }

    /**
     * 登记一条退款流水，或者找回上一次没了结的那一条。在单独的事务里调。回空 = 不用登记（这个操作编号已经退过记过了，
     * 或者金额超了：都交给本地的核对去回上次的结果、报具体的错）
     */
    private BarPayChannelTxnDO reserveRefund(BarPayChannelTxnDO pay, int amount, String requestId) {
        // 锁住这笔收款的通道流水：同一笔收款的几次退款一个一个来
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
                // 有人正拿着这一条在调通道（另一个店员同时点、同一个人连点）：这一次不调，免得同一笔退款问通道两遍
                if (open.getCallingUntil() != null && open.getCallingUntil().isAfter(now)) {
                    throw exception(PAY_CHANNEL_REFUND_BUSY);
                }
                // 上一次调通道没了结（没回话、进程中途停了）：接手，带同一个退款流水号再问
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
        row.setOrderId(pay.getOrderId());
        row.setPaymentId(pay.getPaymentId());
        row.setAmount(amount);
        row.setStatus(BarPayChannelTxnDO.REFUND_PENDING);
        row.setRequestId(requestId);
        row.setCallingUntil(now.plusSeconds(CALLING_SECONDS));
        txnMapper.insert(row);
        return row;
    }

    /** 调完通道以后改退款流水的状态（单独提交）。只改还在"已登记等通道"的那一条 */
    private void closeRefund(Long id, int status, String channelRefundNo, String note) {
        freshTx.executeWithoutResult(tx -> txnMapper.update(null, new LambdaUpdateWrapper<BarPayChannelTxnDO>()
                .eq(BarPayChannelTxnDO::getId, id)
                .eq(BarPayChannelTxnDO::getStatus, BarPayChannelTxnDO.REFUND_PENDING)
                .set(BarPayChannelTxnDO::getStatus, status)
                .set(channelRefundNo != null, BarPayChannelTxnDO::getChannelTradeNo, cut(channelRefundNo, 64))
                .set(note != null, BarPayChannelTxnDO::getNote, cut(note, 200))
                .set(BarPayChannelTxnDO::getCallingUntil, null)
                .set(status == BarPayChannelTxnDO.REFUND_FAILED, BarPayChannelTxnDO::getDoneAt, LocalDateTime.now())));
    }

    /** 调通道没了结（不知道退没退）：流水留在"已登记等通道"，把"正在调"的记号放开，马上就能再点一次接着问 */
    private void releaseRefund(Long id) {
        freshTx.executeWithoutResult(tx -> txnMapper.update(null, new LambdaUpdateWrapper<BarPayChannelTxnDO>()
                .eq(BarPayChannelTxnDO::getId, id)
                .eq(BarPayChannelTxnDO::getStatus, BarPayChannelTxnDO.REFUND_PENDING)
                .set(BarPayChannelTxnDO::getCallingUntil, null)
                .set(BarPayChannelTxnDO::getNote, "通道没回话，不知道退没退：按同样的金额再退一次（带同一个流水号再问，不会多退）")));
    }

    @Override
    public void refundNotRecorded(Ticket ticket, Throwable cause) {
        if (ticket == null || ticket.txnId() == null) {
            return;
        }
        String why = cause == null ? "" : cause instanceof ServiceException ? cause.getMessage() : cause.getClass().getSimpleName();
        // 钱通道已经退了、本地没记上：打错误日志，原因写在流水上（/bar/pay/channel-txns 看得到）。流水留在"通道已退等本地记账"，
        // 按同样的金额再退一次就接着记，不会再调通道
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
        // 本地记上了退款，通道那边却没有一条"已退"的流水对着（预查没过、流水被别的动了）：不能只记本地，整个回滚
        if (ticket.txnId() == null) {
            throw exception(PAY_CHANNEL_REFUND_RETRY);
        }
        int rows = txnMapper.update(null, new LambdaUpdateWrapper<BarPayChannelTxnDO>()
                .eq(BarPayChannelTxnDO::getId, ticket.txnId())
                .eq(BarPayChannelTxnDO::getStatus, BarPayChannelTxnDO.REFUND_CHANNEL_DONE)
                .set(BarPayChannelTxnDO::getStatus, BarPayChannelTxnDO.REFUND_RECORDED)
                .set(BarPayChannelTxnDO::getNote, null)
                .set(BarPayChannelTxnDO::getRefundId, refundId)
                .set(BarPayChannelTxnDO::getDoneAt, LocalDateTime.now()));
        if (rows != 1) {
            throw exception(PAY_CHANNEL_REFUND_RETRY);
        }
    }

    // ========== 取消等待支付的收款之前：先关单（BarPayChannelHook） ==========

    @Override
    public void beforeCancel(BarPaymentDO payment) {
        if (payment == null || payment.getStatus() != BarPaymentDO.STATUS_PENDING) {
            // 这一笔已经不是等待支付了：不碰通道，本地会报"不是等待支付的状态"
            return;
        }
        BarPayChannelTxnDO txn = payTxnOf(payment.getId());
        if (txn == null || txn.getStatus() != BarPayChannelTxnDO.PAY_PENDING) {
            // 没在通道下过单；或者通道那边已经关了、已经记成待人工：本地照常取消
            return;
        }
        requireNoTx();
        BarPayChannel ch = find(txn.getChannel());
        if (ch == null) {
            throw exception(PAY_CHANNEL_UNKNOWN);
        }
        BarPayChannel.CloseResult r;
        try {
            r = ch.close(txn.getTxnNo());
        } catch (ServiceException e) {
            // 通道说不清关没关（没回话、通道现在用不了）：本地不取消。原话照报，店员过一会儿再点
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
            // 客人其实已经付了：不能取消，转去入账（跟到账通知同一条路）
            if (r.amount() != null && !r.amount().equals(txn.getAmount())) {
                note(txn.getId(), "金额不符：通道关单时说已付 " + r.amount() + " 分，本地 " + txn.getAmount() + " 分，没入账");
                log.error("[支付通道 {}] 流水 {} 关单时通道说已付 {} 分，本地 {} 分，没入账", ch.code(), txn.getId(), r.amount(), txn.getAmount());
                throw exception(PAY_CHANNEL_AMOUNT_MISMATCH);
            }
            settlePaid(ch, txn, r.channelTradeNo(), r.method(), null, null);
            BarPayChannelTxnDO now = txnMapper.selectById(txn.getId());
            throw exception(now != null && now.getStatus() == BarPayChannelTxnDO.PAY_PAID
                    ? PAY_CHANNEL_CANCEL_PAID : PAY_CHANNEL_CANCEL_PAID_STUCK);
        }
        // 回了个看不懂的：当没回话
        log.error("[支付通道 {}] 流水 {}（收款 {}）关单的回话看不懂。本地这一笔没有取消", ch.code(), txn.getId(), txn.getPaymentId());
        throw exception(PAY_CHANNEL_CLOSE_UNKNOWN);
    }

    /** 本机测试用的探头接口用：这个支付流水号得是本店的，不是就报"没有这笔通道流水" */
    public void requireOwnPayNo(String payNo) {
        BarPayChannelTxnDO txn = payNo == null ? null : txnMapper.selectOne(BarPayChannelTxnDO::getTxnNo, payNo);
        if (txn == null) {
            throw exception(PAY_CHANNEL_TXN_NOT_EXISTS);
        }
    }

    // ========== 查流水（对账用） ==========

    /** 一笔收款（或一张单）的通道流水：收款那一条和它的每一次退款。只回本店的 */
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

    // ========== 内部用的 ==========

    /** 这笔收款的那一条通道流水（kind 1）；没走通道是空 */
    private BarPayChannelTxnDO payTxnOf(Long paymentId) {
        return txnMapper.selectOne(new LambdaQueryWrapperX<BarPayChannelTxnDO>()
                .eq(BarPayChannelTxnDO::getPaymentId, paymentId)
                .eq(BarPayChannelTxnDO::getKind, BarPayChannelTxnDO.KIND_PAY));
    }

    private void note(Long txnId, String text) {
        txnMapper.update(null, new LambdaUpdateWrapper<BarPayChannelTxnDO>()
                .eq(BarPayChannelTxnDO::getId, txnId).set(BarPayChannelTxnDO::getNote, cut(text, 200)));
    }

    /** 临时当成某个店员在做（到账通知进来时没有登录的人）。照 BarGuestService.asUser */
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

    /** 出一个流水号：前缀 + 26 位随机的十六进制大写（27 个字符，通道的商户单号一般限 32 个字符以内、只许字母数字） */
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
        // 太长存不下就不存：下次再调通道要一遍（通道认同一个流水号）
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
        vo.setOrderId(t.getOrderId());
        vo.setPaymentId(t.getPaymentId());
        vo.setRefundId(t.getRefundId());
        vo.setAmount(t.getAmount());
        vo.setStatus(t.getStatus());
        vo.setChannelTradeNo(t.getChannelTradeNo());
        vo.setNotifyCount(t.getNotifyCount());
        vo.setLastNotifyAt(t.getLastNotifyAt());
        vo.setNote(t.getNote());
        vo.setDoneAt(t.getDoneAt());
        vo.setCreateTime(t.getCreateTime());
        return vo;
    }

    /** 下单的结果，给前端拉起支付用 */
    @Data
    public static class OrderResult {
        /** 走的哪个通道：mock、real */
        private String channel;
        /** 本系统的支付流水号 */
        private String payNo;
        /** 金额，单位：分 */
        private Integer amount;
        /** qr 收款码（codeContent 是码的内容）；mp 小程序里拉起支付（params）；mock 模拟（没有真的码） */
        private String kind;
        private String codeContent;
        private Map<String, String> params;
    }

    /** 一条通道流水（对账用，不带下单参数） */
    @Data
    public static class TxnVO {
        private Long id;
        /** 1 收款 2 退款 */
        private Integer kind;
        private String txnNo;
        private String payTxnNo;
        private String channel;
        private Long orderId;
        private Long paymentId;
        private Long refundId;
        private Integer amount;
        /** 见 BarPayChannelTxnDO：收款 0 等到账 1 已到账 2 通道关了 3 待人工；退款 10 已登记 11 通道已退 12 了结 13 没退成 */
        private Integer status;
        private String channelTradeNo;
        private Integer notifyCount;
        private LocalDateTime lastNotifyAt;
        private String note;
        private LocalDateTime doneAt;
        private LocalDateTime createTime;
    }

    /** 现在用的哪个通道 */
    @Data
    public static class Info {
        /** BARPOS_PAY_CHANNEL 配的是什么（小写） */
        private String channel;
        /** 现在用的通道能不能用 */
        private boolean ready;
        /** 不能用的原因（缺哪几个配置只写变量名）；能用是空 */
        private String reason;
        /** 现在用的通道，到账通知入口开没开 */
        private boolean notifyOpen;
        /** 到账通知入口：同一个来源 IP 一分钟最多几次（0 是不限），超了回 429 */
        private int notifyRatePerMin;
        /** 到账通知入口：请求体最多多少字节，超了回 413 */
        private int notifyMaxBytes;
        private List<One> channels;

        @Data
        public static class One {
            private String code;
            private boolean active;
            private boolean ready;
            private String reason;
            private boolean notifyOpen;
            /** 到账通知发到哪（前面加上对外的域名） */
            private String notifyPath;
        }
    }

}
