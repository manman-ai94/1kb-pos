package cn.iocoder.yudao.module.bar.service;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarShopSettingDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarSmsLogDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarSmsLogMapper;
import cn.iocoder.yudao.module.bar.service.sms.BarSmsGateway;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.*;

/**
 * 1.1.0 Batch 1：统一短信分发与记录服务（AFTER_COMMIT 异步安全落库 bar_sms_log，绝不阻塞业务事务）。
 *
 * 未配置外部短信网关密钥时统一以 status=1(模拟落库) 留痕；后续接入阿里云/腾讯云短信通道只需在本类单点替换发送实现。
 */
@Slf4j
@Service
public class BarSmsDispatchService {

    public static final String TYPE_MEMBER_PAY_CODE = "member_pay_code";
    public static final String TYPE_MEMBER_COUPON_CODE = "member_coupon_code";
    public static final String TYPE_RESERVE_OK_GUEST = "reserve_ok_guest";
    public static final String TYPE_RESERVE_OK_STAFF = "reserve_ok_staff";
    public static final String TYPE_RESERVE_ARRIVE_GUEST = "reserve_arrive_guest";
    public static final String TYPE_RESERVE_ARRIVE_STAFF = "reserve_arrive_staff";
    public static final String TYPE_MEMBER_TOPUP = "member_topup";
    public static final String TYPE_MEMBER_ADMIN_ADJUST = "member_admin_adjust";
    public static final String TYPE_MEMBER_SPEND = "member_spend";
    public static final String TYPE_MEMBER_TOPUP_COUPON = "member_topup_coupon";
    public static final String TYPE_MEMBER_MANUAL_COUPON = "member_manual_coupon";
    public static final String TYPE_CREDIT_SIGN = "credit_sign";
    public static final String TYPE_CREDIT_REPAY = "credit_repay";
    public static final String TYPE_VOUCHER_REDEEM = "voucher_redeem";
    public static final String TYPE_WINE_TAKE_CODE = "wine_take_code";
    public static final String TYPE_WINE_STORE = "wine_store";
    public static final String TYPE_WINE_TAKE = "wine_take";
    public static final String TYPE_WINE_EXTEND = "wine_extend";
    public static final String TYPE_WINE_EXPIRE_REMIND = "wine_expire_remind";

    private static final Map<String, String> LABELS = Map.ofEntries(
            Map.entry(TYPE_MEMBER_PAY_CODE, "会员消费验证码"),
            Map.entry(TYPE_MEMBER_COUPON_CODE, "会员验券验证码"),
            Map.entry(TYPE_RESERVE_OK_GUEST, "预订成功(给客人)"),
            Map.entry(TYPE_RESERVE_OK_STAFF, "预订成功(给销售)"),
            Map.entry(TYPE_RESERVE_ARRIVE_GUEST, "预订开台(给客人)"),
            Map.entry(TYPE_RESERVE_ARRIVE_STAFF, "预订开台(给销售)"),
            Map.entry(TYPE_MEMBER_TOPUP, "会员储值充值"),
            Map.entry(TYPE_MEMBER_ADMIN_ADJUST, "后台充值/消费"),
            Map.entry(TYPE_MEMBER_SPEND, "会员卡消费"),
            Map.entry(TYPE_MEMBER_TOPUP_COUPON, "充值送券通知"),
            Map.entry(TYPE_MEMBER_MANUAL_COUPON, "手动发券通知"),
            Map.entry(TYPE_CREDIT_SIGN, "签单挂账通知"),
            Map.entry(TYPE_CREDIT_REPAY, "签单回款通知"),
            Map.entry(TYPE_VOUCHER_REDEEM, "礼券核销通知"),
            Map.entry(TYPE_WINE_TAKE_CODE, "取酒验证码"),
            Map.entry(TYPE_WINE_STORE, "存酒入库通知"),
            Map.entry(TYPE_WINE_TAKE, "取酒出库通知"),
            Map.entry(TYPE_WINE_EXTEND, "存酒延期通知"),
            Map.entry(TYPE_WINE_EXPIRE_REMIND, "存酒到期提醒")
    );

    private static final Set<String> VERIFY_TYPES = Set.of(
            TYPE_MEMBER_PAY_CODE, TYPE_MEMBER_COUPON_CODE, TYPE_WINE_TAKE_CODE
    );

    /** Helium P2-10：有界异步写库池（防批量发券打爆 ForkJoinPool.commonPool） */
    private static final ExecutorService SMS_LOG_EXECUTOR = new ThreadPoolExecutor(
            2, 4, 60L, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(512),
            r -> {
                Thread t = new Thread(r, "bar-sms-log");
                t.setDaemon(true);
                return t;
            },
            new ThreadPoolExecutor.CallerRunsPolicy()
    );

    @Resource
    private BarSmsLogMapper barSmsLogMapper;
    @Resource
    private BarShopSettingService shopSettingService;

    public boolean isEnabled(String bizType) {
        BarShopSettingService.SmsConfigDTO cfg = shopSettingService.smsConfig();
        return switch (bizType) {
            case TYPE_MEMBER_PAY_CODE -> Boolean.TRUE.equals(cfg.getMemberSpendVerify());
            case TYPE_MEMBER_COUPON_CODE -> Boolean.TRUE.equals(cfg.getMemberCouponVerify());
            case TYPE_RESERVE_OK_GUEST -> Boolean.TRUE.equals(cfg.getReserveOkGuest());
            case TYPE_RESERVE_OK_STAFF -> Boolean.TRUE.equals(cfg.getReserveOkStaff());
            case TYPE_RESERVE_ARRIVE_GUEST -> Boolean.TRUE.equals(cfg.getReserveArriveGuest());
            case TYPE_RESERVE_ARRIVE_STAFF -> Boolean.TRUE.equals(cfg.getReserveArriveStaff());
            case TYPE_MEMBER_TOPUP -> Boolean.TRUE.equals(cfg.getMemberTopup());
            case TYPE_MEMBER_ADMIN_ADJUST -> Boolean.TRUE.equals(cfg.getMemberAdminAdjust());
            case TYPE_MEMBER_SPEND -> Boolean.TRUE.equals(cfg.getMemberSpend());
            case TYPE_MEMBER_TOPUP_COUPON -> Boolean.TRUE.equals(cfg.getMemberTopupCoupon());
            case TYPE_MEMBER_MANUAL_COUPON -> Boolean.TRUE.equals(cfg.getMemberManualCoupon());
            case TYPE_CREDIT_SIGN -> Boolean.TRUE.equals(cfg.getCreditSignGuest());
            case TYPE_CREDIT_REPAY -> Boolean.TRUE.equals(cfg.getCreditRepayGuest());
            case TYPE_VOUCHER_REDEEM -> Boolean.TRUE.equals(cfg.getVoucherRedeemGuest());
            case TYPE_WINE_TAKE_CODE -> Boolean.TRUE.equals(cfg.getWineTakeVerify());
            case TYPE_WINE_STORE -> Boolean.TRUE.equals(cfg.getWineStoreNotify());
            case TYPE_WINE_TAKE -> Boolean.TRUE.equals(cfg.getWineTakeNotify());
            case TYPE_WINE_EXTEND -> Boolean.TRUE.equals(cfg.getWineExtendNotify());
            case TYPE_WINE_EXPIRE_REMIND -> Boolean.TRUE.equals(cfg.getWineExpireRemind());
            default -> false;
        };
    }

    /** 事务安全分发：在事务内则注册 AFTER_COMMIT 异步写入，不在事务内则立即写入（永不抛错阻断业务） */
    public void dispatch(String bizType, String phone, String content, Long refId) {
        dispatch(bizType, phone, content, refId, false, null);
    }

    /** forceRecord=true 用于验证码场景（已调用发码则必落痕）；常规通知场景按门店开关判定 */
    public void dispatch(String bizType, String phone, String content, Long refId, boolean forceRecord) {
        dispatch(bizType, phone, content, refId, forceRecord, null);
    }

    /** 支持 dedupKey 唯一幂等防重（如存酒到期每日提醒） */
    public void dispatch(String bizType, String phone, String content, Long refId, boolean forceRecord, String dedupKey) {
        String ph = phone == null ? "" : phone.trim();
        if (!ph.matches("1\\d{10}")) {
            return;
        }
        Long tenantId = TenantContextHolder.getTenantId();
        if (tenantId == null || tenantId <= 0) {
            return;
        }
        if (!forceRecord && !isEnabled(bizType)) {
            return;
        }
        Long opId = SecurityFrameworkUtils.getLoginUserId();
        BarShopSettingDO st = shopSettingService.get();
        String sign = StrUtil.isNotBlank(st.getShortName()) ? ("【" + st.getShortName().trim() + "】")
                : (StrUtil.isNotBlank(st.getShopName()) ? ("【" + st.getShopName().trim() + "】") : "【1Kb酒吧】");
        String safeBody = StrUtil.nullToEmpty(content);
        // Helium P0-1 纵深防御：安全验证类短信即使上游误传 4~8 位数字验证码也强制脱敏为 ******
        if (VERIFY_TYPES.contains(bizType)) {
            safeBody = safeBody.replaceAll("(?<!\\d)\\d{4,8}(?!\\d)", "******");
        }
        String fullContent = sign + safeBody;
        if (fullContent.length() > 490) {
            fullContent = fullContent.substring(0, 487) + "...";
        }
        final String finalContent = fullContent;
        final String normDedup = StrUtil.blankToDefault(StrUtil.trim(dedupKey), null);
        Runnable job = () -> writeLogSafe(tenantId, bizType, ph, finalContent, refId, opId, normDedup);
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    SMS_LOG_EXECUTOR.execute(job);
                }
            });
        } else {
            job.run();
        }
    }

    /** Helium P2-10：批量同类型分发（如批量发券），单次读门店设置，避免事务内 N+1 查库 */
    public void dispatchBatch(String bizType, List<Map.Entry<String, Long>> phoneRefList, String content) {
        if (phoneRefList == null || phoneRefList.isEmpty()) return;
        Long tenantId = TenantContextHolder.getTenantId();
        if (tenantId == null || tenantId <= 0 || !isEnabled(bizType)) return;
        Long opId = SecurityFrameworkUtils.getLoginUserId();
        BarShopSettingDO st = shopSettingService.get();
        String sign = StrUtil.isNotBlank(st.getShortName()) ? ("【" + st.getShortName().trim() + "】")
                : (StrUtil.isNotBlank(st.getShopName()) ? ("【" + st.getShopName().trim() + "】") : "【1Kb酒吧】");
        String fullContent = sign + StrUtil.nullToEmpty(content);
        if (fullContent.length() > 490) fullContent = fullContent.substring(0, 487) + "...";
        final String fc = fullContent;
        List<Map.Entry<String, Long>> snapshot = List.copyOf(phoneRefList);
        Runnable job = () -> {
            for (Map.Entry<String, Long> e : snapshot) {
                String ph = e.getKey() == null ? "" : e.getKey().trim();
                if (ph.matches("1\\d{10}")) {
                    writeLogSafe(tenantId, bizType, ph, fc, e.getValue(), opId, null);
                }
            }
        };
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    SMS_LOG_EXECUTOR.execute(job);
                }
            });
        } else {
            job.run();
        }
    }

    public boolean alreadyRemindedToday(Long refId, LocalDateTime dayStart) {
        if (refId == null || dayStart == null) return false;
        return barSmsLogMapper.selectCount(new LambdaQueryWrapperX<BarSmsLogDO>()
                .eq(BarSmsLogDO::getBizType, TYPE_WINE_EXPIRE_REMIND)
                .eq(BarSmsLogDO::getRefId, refId)
                .ge(BarSmsLogDO::getSentAt, dayStart)) > 0;
    }

    public PageResult<BarSmsLogDO> pageLogs(String bizType, String phoneTail, Integer status, int pageNo, int pageSize, boolean includeVerifyCodes) {
        int pNo = Math.max(1, pageNo);
        int pSize = Math.max(1, Math.min(100, pageSize));
        String cleanType = StrUtil.blankToDefault(bizType, null);
        if (!includeVerifyCodes && cleanType != null && VERIFY_TYPES.contains(cleanType)) {
            return new PageResult<>(List.of(), 0L);
        }
        LambdaQueryWrapperX<BarSmsLogDO> q = new LambdaQueryWrapperX<BarSmsLogDO>()
                .eqIfPresent(BarSmsLogDO::getBizType, cleanType)
                .eqIfPresent(BarSmsLogDO::getPhoneTail, StrUtil.blankToDefault(phoneTail, null))
                .eqIfPresent(BarSmsLogDO::getStatus, status)
                .orderByDesc(BarSmsLogDO::getSentAt)
                .orderByDesc(BarSmsLogDO::getId);
        if (!includeVerifyCodes) {
            q.notIn(BarSmsLogDO::getBizType, VERIFY_TYPES);
        }
        Page<BarSmsLogDO> p = barSmsLogMapper.selectPage(new Page<>(pNo, pSize), q);
        return new PageResult<>(p.getRecords(), p.getTotal());
    }

    public List<Map<String, String>> bizTypeOptions() {
        return LABELS.entrySet().stream()
                .map(e -> Map.of("code", e.getKey(), "label", e.getValue()))
                .toList();
    }

    /** 1.3.2 验证码场景真实审计落库（严格脱敏 ******，按真实网关回执写入 STATUS_SENT / STATUS_FAIL / STATUS_MOCK 与通道名） */
    public void dispatchVerifyAudit(String bizType, String phone, String maskedContent, BarSmsGateway.SendResult gwRes) {
        String ph = phone == null ? "" : phone.trim();
        if (!ph.matches("1\\d{10}")) {
            return;
        }
        Long tenantId = TenantContextHolder.getTenantId();
        if (tenantId == null || tenantId <= 0) {
            return;
        }
        Long opId = SecurityFrameworkUtils.getLoginUserId();
        BarShopSettingDO st = shopSettingService.get();
        String sign = StrUtil.isNotBlank(st.getShortName()) ? ("【" + st.getShortName().trim() + "】")
                : (StrUtil.isNotBlank(st.getShopName()) ? ("【" + st.getShopName().trim() + "】") : "【1Kb酒吧】");
        String safeBody = StrUtil.nullToEmpty(maskedContent).replaceAll("(?<!\\d)\\d{4,8}(?!\\d)", "******");
        String fullContent = sign + safeBody;
        if (fullContent.length() > 490) {
            fullContent = fullContent.substring(0, 487) + "...";
        }
        int status = (gwRes == null || gwRes.mock()) ? BarSmsLogDO.STATUS_MOCK
                : (gwRes.ok() ? BarSmsLogDO.STATUS_SENT : BarSmsLogDO.STATUS_FAIL);
        String channel = gwRes == null ? BarSmsGateway.PROVIDER_MOCK : StrUtil.blankToDefault(gwRes.channel(), BarSmsGateway.PROVIDER_MOCK);
        String errMsg = (gwRes != null && !gwRes.ok())
                ? StrUtil.nullToEmpty(gwRes.errorMsg()).replaceAll("(?<!\\d)\\d{4,8}(?!\\d)", "******")
                : null;
        final String fc = fullContent;
        Runnable job = () -> writeLogWithStatus(tenantId, bizType, ph, fc, null, opId, null, status, channel, errMsg);
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    SMS_LOG_EXECUTOR.execute(job);
                }
            });
        } else {
            job.run();
        }
    }

    private void writeLogSafe(Long tenantId, String bizType, String phone, String content, Long refId, Long opId, String dedupKey) {
        writeLogWithStatus(tenantId, bizType, phone, content, refId, opId, dedupKey, BarSmsLogDO.STATUS_MOCK, "mock", null);
    }

    private void writeLogWithStatus(Long tenantId, String bizType, String phone, String content, Long refId, Long opId,
                                    String dedupKey, int status, String channel, String errorMsg) {
        try {
            TenantUtils.execute(tenantId, () -> {
                BarSmsLogDO row = new BarSmsLogDO();
                row.setBizType(bizType);
                row.setBizLabel(LABELS.getOrDefault(bizType, bizType));
                row.setPhoneMask(maskPhone(phone));
                row.setPhoneTail(phone.substring(phone.length() - 4));
                row.setContent(content);
                row.setStatus(status);
                row.setChannel(channel);
                row.setErrorMsg(errorMsg != null && errorMsg.length() > 240 ? errorMsg.substring(0, 240) : errorMsg);
                row.setRefId(refId);
                row.setOperatorId(opId);
                row.setDedupKey(dedupKey);
                row.setSentAt(LocalDateTime.now());
                barSmsLogMapper.insert(row);
            });
        } catch (org.springframework.dao.DuplicateKeyException dup) {
            // dedupKey 幂等防重命中，静默忽略
        } catch (Exception e) {
            log.warn("[BarSmsDispatch] 写短信日志失败 tenantId={} bizType={} err={}", tenantId, bizType, e.getMessage());
        }
    }

    private static String maskPhone(String ph) {
        if (ph == null || ph.length() < 7) return "****";
        return ph.substring(0, 3) + "****" + ph.substring(ph.length() - 4);
    }
}
