package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPlatformKvDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarShopSubBillDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarShopSubDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarPayChannelTxnMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarPlatformKvMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarShopSubBillMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarShopSubMapper;
import cn.iocoder.yudao.module.bar.enums.BarModules;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.*;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 1.0.0 Batch 2（3A + 4C + 5A）：门店商业订阅、5 天全功能试用、基础年费（不免最低 ¥2,000/年）、
 * ¥99/月 AI 管家与增值模块订阅、真实通道月净流水达标自动免次月（默认 ¥60,000/月，支持平台单店覆写、含扫码储值净额与跨月退款冲红）。
 *
 * 商业与财务红线：
 * 1. 基础收银软件年费严禁低于 ¥2,000/年（200,000 分）；
 * 2. 5 天试用态绝不往 bar_shop_module 插行污染 everOn，由 BarModuleService 动态读取本服务判断；
 * 3. 所有到期时间统一对齐营业日切点 06:00:00，绝不在凌晨营业高峰中突然锁功能；
 * 4. 达标流水口径：仅认真实支付通道（剔除 mock/mock_backup/现金/签单/团购/线下手工储值/SaaS 订阅），
 *    含真实通道订单净实收（biz_scene=1）+ 真实通道扫码储值净额（biz_scene=2）扣减当月与跨月原路退款，
 *    净额为负时滚账冲红至下月（carry_refund_fen <= 0）；
 * 5. 新店注册当月不满整月（day > 1）自动顺延首个完整自然月观察期（grace_until_month）。
 */
@Slf4j
@Service
public class BarSubscriptionService {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int BIZ_DAY_CUT_HOUR = 6;
    private static final Set<String> VALID_PLANS = Set.of(
            BarShopSubDO.PLAN_TRIAL_MONTHLY_WAIVE,
            BarShopSubDO.PLAN_ANNUAL_BUYOUT
    );

    @Value("${BARPOS_WAIVER_THRESHOLD_FEN:" + BarShopSubDO.DEFAULT_WAIVER_THRESHOLD_FEN + "}")
    private int envDefaultThresholdFen;

    @Resource
    private BarShopSubMapper subMapper;
    @Resource
    private BarShopSubBillMapper billMapper;
    @Resource
    private BarPlatformKvMapper kvMapper;
    @Resource
    private BarPayChannelTxnMapper channelTxnMapper;
    @Resource
    @Lazy
    private BarPayChannelService channelService;
    @Resource
    @Lazy
    private BarPayService payService;
    @Resource
    private StringRedisTemplate stringRedisTemplate;
    @Resource
    private Environment environment;
    @Resource
    private PlatformTransactionManager transactionManager;

    private TransactionTemplate txTemplate() {
        return new TransactionTemplate(transactionManager);
    }

    // ========== 全局默认达标门槛（平台动态可配，默认 ¥60,000/月） ==========

    public int getGlobalThresholdFen() {
        BarPlatformKvDO kv = kvMapper.selectById(BarPlatformKvDO.KEY_WAIVER_THRESHOLD_FEN);
        if (kv != null && kv.getV() != null && !kv.getV().isBlank()) {
            try {
                int v = Integer.parseInt(kv.getV().trim());
                if (v > 0) return v;
            } catch (NumberFormatException ignored) {
            }
        }
        return envDefaultThresholdFen > 0 ? envDefaultThresholdFen : BarShopSubDO.DEFAULT_WAIVER_THRESHOLD_FEN;
    }

    public int setGlobalThresholdFen(int thresholdFen) {
        if (thresholdFen <= 0) {
            throw exception(SUB_THRESHOLD_INVALID);
        }
        BarPlatformKvDO existing = kvMapper.selectById(BarPlatformKvDO.KEY_WAIVER_THRESHOLD_FEN);
        if (existing == null) {
            BarPlatformKvDO row = new BarPlatformKvDO();
            row.setK(BarPlatformKvDO.KEY_WAIVER_THRESHOLD_FEN);
            row.setV(String.valueOf(thresholdFen));
            row.setRemark("平台全局免次月AI订阅费月流水门槛（分）");
            kvMapper.insert(row);
        } else {
            kvMapper.update(null, new LambdaUpdateWrapper<BarPlatformKvDO>()
                    .eq(BarPlatformKvDO::getK, BarPlatformKvDO.KEY_WAIVER_THRESHOLD_FEN)
                    .set(BarPlatformKvDO::getV, String.valueOf(thresholdFen)));
        }
        return thresholdFen;
    }

    // ========== 动态模块授权判断（供 BarModuleService 调用，绝不污染 bar_shop_module） ==========

    public boolean hasSubRow(Long tenantId) {
        return tenantId != null && subMapper.selectByTenantId(tenantId) != null;
    }

    /**
     * 动态判断某门店在商业订阅下是否解锁指定增值模块：
     * - 未建 bar_shop_sub 的存量老店/测试店：AI 模块放行兼容既有功能，其余模块默认关（按 bar_shop_module 原机制）；
     * - 已建 bar_shop_sub 的商业门店：5 天试用期内全开；否则须基础年费未过期且 AI/增值有效期未过期。
     */
    public boolean isModuleUnlockedBySub(Long tenantId, String module) {
        if (tenantId == null || !BarModules.NAMES.containsKey(module)) {
            return false;
        }
        return isModuleUnlockedBySub(subMapper.selectByTenantId(tenantId), module);
    }

    /** 供 BarModuleService.getEnabledList 复用单次查询结果，消除循环 9 次查库 */
    public BarShopSubDO getSub(Long tenantId) {
        return tenantId == null ? null : subMapper.selectByTenantId(tenantId);
    }

    public boolean isModuleUnlockedBySub(BarShopSubDO sub, String module) {
        if (!BarModules.NAMES.containsKey(module)) {
            return false;
        }
        if (sub == null) {
            // Opus P2-5：生产环境未初始化订阅记录的门店严禁永久免费用 AI（仅 local/tiyan 兼容存量演示与老测试）
            boolean allowLegacy = environment != null && environment.acceptsProfiles(Profiles.of("local", "tiyan"));
            return allowLegacy && BarModules.AI.equals(module);
        }
        if (!Integer.valueOf(BarShopSubDO.STATUS_ACTIVE).equals(sub.getStatus())) {
            return false;
        }
        LocalDateTime now = LocalDateTime.now();
        // 5 天全功能免费试用期：全部 8 个增值模块（含 AI 管家）全开
        if (sub.getTrialEndAt() != null && now.isBefore(sub.getTrialEndAt())) {
            return true;
        }
        // 基础收银年费若明确设置且已过期，增值模块同步锁定
        if (sub.getBaseExpireAt() != null && !now.isBefore(sub.getBaseExpireAt())) {
            return false;
        }
        return sub.getAiExpireAt() != null && now.isBefore(sub.getAiExpireAt());
    }

    // ========== 新店 5 天试用初始化（供 Batch 4 30 秒开店与平台接口共用） ==========

    public BarShopSubDO initNewShopTrial(Long tenantId, LocalDateTime registeredAt, Integer baseAnnualFeeFen, String planType) {
        if (tenantId == null) {
            throw exception(SUB_NOT_EXISTS);
        }
        String plan = (planType == null || planType.isBlank()) ? BarShopSubDO.PLAN_TRIAL_MONTHLY_WAIVE : planType.trim();
        if (!VALID_PLANS.contains(plan)) {
            throw exception(SUB_PLAN_INVALID);
        }
        // 双轨兼容校验：直客轨（TRIAL_MONTHLY_WAIVE）默认 0 且 >= 0；年费开户包/买断轨（ANNUAL_BUYOUT）最低 ¥2,000/年
        int defaultFee = BarShopSubDO.PLAN_ANNUAL_BUYOUT.equals(plan) ? BarShopSubDO.MIN_BASE_ANNUAL_FEE_FEN : 0;
        int baseFee = baseAnnualFeeFen == null ? defaultFee : baseAnnualFeeFen;
        validateBaseFeeForPlan(plan, baseFee);
        LocalDateTime reg = registeredAt == null ? LocalDateTime.now() : registeredAt;
        LocalDate bizDay = bizDateOf(reg);
        // 5 天全功能试用，统一对齐第 6 个营业日 06:00（如今日开店，可完整覆盖 5 个营业夜）
        LocalDateTime trialEnd = bizDay.plusDays(5).atTime(BIZ_DAY_CUT_HOUR, 0);
        // 4C 细化：注册当月不满整月（非 1 号注册），顺延首个完整自然月观察期
        String graceUntilMonth = bizDay.getDayOfMonth() > 1
                ? YearMonth.from(bizDay).plusMonths(1).toString()
                : YearMonth.from(bizDay).toString();

        // Helium R3 P1-2：DuplicateKeyException 移到 REQUIRES_NEW 事务外捕获，回滚后用新快照读已存在行，彻底杜绝 REPEATABLE READ 返回 null
        TransactionTemplate freshTx = new TransactionTemplate(transactionManager);
        freshTx.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        try {
            return TenantUtils.execute(tenantId, () -> freshTx.execute(tx -> {
                BarShopSubDO existing = subMapper.selectByTenantId(tenantId);
                if (existing != null) {
                    return existing;
                }
                BarShopSubDO row = new BarShopSubDO();
                row.setTenantId(tenantId);
                row.setPlanType(plan);
                row.setBaseAnnualFeeFen(baseFee);
                row.setTrialStartAt(reg);
                row.setTrialEndAt(trialEnd);
                row.setAiMonthlyFeeFen(BarShopSubDO.DEFAULT_AI_MONTHLY_FEE_FEN);
                row.setMonthlyThresholdFen(null);
                row.setGraceUntilMonth(graceUntilMonth);
                row.setCarryRefundFen(0L);
                row.setStatus(BarShopSubDO.STATUS_ACTIVE);
                row.setVersion(1);
                subMapper.insert(row);
                return row;
            }));
        } catch (DuplicateKeyException e) {
            return TenantUtils.execute(tenantId, () -> subMapper.selectByTenantId(tenantId));
        }
    }

    // ========== 平台配置与对公人工补录 ==========

    public BarShopSubDO platformSaveSub(PlatformSaveReq req) {
        if (req == null || req.getTenantId() == null) {
            throw exception(SUB_NOT_EXISTS);
        }
        if (req.getPlanType() != null && !VALID_PLANS.contains(req.getPlanType().trim())) {
            throw exception(SUB_PLAN_INVALID);
        }
        if (req.getBaseAnnualFeeFen() != null && req.getBaseAnnualFeeFen() < 0) {
            throw exception(SUB_AMOUNT_INVALID);
        }
        if (req.getMonthlyThresholdFen() != null && req.getMonthlyThresholdFen() <= 0) {
            throw exception(SUB_THRESHOLD_INVALID);
        }
        if (req.getAiMonthlyFeeFen() != null && req.getAiMonthlyFeeFen() <= 0) {
            throw exception(SUB_AMOUNT_INVALID);
        }
        if (req.getGraceUntilMonth() != null && !req.getGraceUntilMonth().isBlank()
                && !req.getGraceUntilMonth().trim().matches("\\d{4}-(?:0[1-9]|1[0-2])")) {
            throw exception(SUB_MONTH_INVALID);
        }
        if (req.getStatus() != null && req.getStatus() != BarShopSubDO.STATUS_ACTIVE
                && req.getStatus() != BarShopSubDO.STATUS_DISABLED) {
            throw exception(SUB_PLAN_INVALID);
        }
        return TenantUtils.execute(req.getTenantId(), () -> txTemplate().execute(tx -> {
            BarShopSubDO sub = subMapper.selectByTenantIdForUpdate(req.getTenantId());
            if (sub == null) {
                String effPlan = req.getPlanType() == null ? BarShopSubDO.PLAN_TRIAL_MONTHLY_WAIVE : req.getPlanType().trim();
                int defFee = BarShopSubDO.PLAN_ANNUAL_BUYOUT.equals(effPlan) ? BarShopSubDO.MIN_BASE_ANNUAL_FEE_FEN : 0;
                int effBaseFee = req.getBaseAnnualFeeFen() == null ? defFee : req.getBaseAnnualFeeFen();
                validateBaseFeeForPlan(effPlan, effBaseFee);
                sub = new BarShopSubDO();
                sub.setTenantId(req.getTenantId());
                sub.setPlanType(effPlan);
                sub.setBaseAnnualFeeFen(effBaseFee);
                sub.setBaseExpireAt(alignBizDaySixAm(req.getBaseExpireAt()));
                sub.setTrialStartAt(req.getTrialStartAt());
                sub.setTrialEndAt(alignBizDaySixAm(req.getTrialEndAt()));
                sub.setAiExpireAt(alignBizDaySixAm(req.getAiExpireAt()));
                sub.setAiMonthlyFeeFen(req.getAiMonthlyFeeFen() == null ? BarShopSubDO.DEFAULT_AI_MONTHLY_FEE_FEN : req.getAiMonthlyFeeFen());
                sub.setMonthlyThresholdFen(req.getMonthlyThresholdFen());
                sub.setGraceUntilMonth(req.getGraceUntilMonth() == null || req.getGraceUntilMonth().isBlank() ? null : req.getGraceUntilMonth().trim());
                sub.setCarryRefundFen(0L);
                sub.setStatus(req.getStatus() == null ? BarShopSubDO.STATUS_ACTIVE : req.getStatus());
                sub.setVersion(1);
                sub.setRemark(cut(req.getRemark(), 200));
                subMapper.insert(sub);
                return sub;
            }
            String effPlan = req.getPlanType() != null ? req.getPlanType().trim() : sub.getPlanType();
            int effBaseFee = req.getBaseAnnualFeeFen() != null ? req.getBaseAnnualFeeFen()
                    : (sub.getBaseAnnualFeeFen() == null ? 0 : sub.getBaseAnnualFeeFen());
            validateBaseFeeForPlan(effPlan, effBaseFee);
            LambdaUpdateWrapper<BarShopSubDO> u = new LambdaUpdateWrapper<BarShopSubDO>()
                    .eq(BarShopSubDO::getId, sub.getId())
                    .eq(BarShopSubDO::getTenantId, req.getTenantId())
                    .eq(BarShopSubDO::getVersion, sub.getVersion() == null ? 0 : sub.getVersion())
                    .set(BarShopSubDO::getVersion, (sub.getVersion() == null ? 0 : sub.getVersion()) + 1);
            if (req.getPlanType() != null) u.set(BarShopSubDO::getPlanType, req.getPlanType().trim());
            if (req.getBaseAnnualFeeFen() != null) u.set(BarShopSubDO::getBaseAnnualFeeFen, req.getBaseAnnualFeeFen());
            if (req.getBaseExpireAt() != null) u.set(BarShopSubDO::getBaseExpireAt, alignBizDaySixAm(req.getBaseExpireAt()));
            if (req.getTrialEndAt() != null) u.set(BarShopSubDO::getTrialEndAt, alignBizDaySixAm(req.getTrialEndAt()));
            if (req.getAiExpireAt() != null) u.set(BarShopSubDO::getAiExpireAt, alignBizDaySixAm(req.getAiExpireAt()));
            if (req.getAiMonthlyFeeFen() != null) u.set(BarShopSubDO::getAiMonthlyFeeFen, req.getAiMonthlyFeeFen());
            if (Boolean.TRUE.equals(req.getClearThresholdOverride())) {
                u.set(BarShopSubDO::getMonthlyThresholdFen, null);
            } else if (req.getMonthlyThresholdFen() != null) {
                u.set(BarShopSubDO::getMonthlyThresholdFen, req.getMonthlyThresholdFen());
            }
            if (req.getGraceUntilMonth() != null) u.set(BarShopSubDO::getGraceUntilMonth, req.getGraceUntilMonth().isBlank() ? null : req.getGraceUntilMonth().trim());
            if (req.getStatus() != null) u.set(BarShopSubDO::getStatus, req.getStatus());
            if (req.getRemark() != null) u.set(BarShopSubDO::getRemark, cut(req.getRemark(), 200));
            int rows = subMapper.update(null, u);
            if (rows != 1) {
                throw exception(PAY_CHANNEL_REFUND_RETRY);
            }
            return subMapper.selectById(sub.getId());
        }));
    }

    /**
     * 平台人工对公补录续期（5A 兜底）：支持基础年费（最低 ¥2,000/年）、AI 月费、年费买断增值包，带 requestId 幂等。
     */
    public BarShopSubBillDO platformManualRenew(ManualRenewReq req) {
        if (req == null || req.getTenantId() == null) {
            throw exception(SUB_NOT_EXISTS);
        }
        int kind = req.getKind() == null ? BarShopSubBillDO.KIND_AI_MONTHLY : req.getKind();
        if (kind != BarShopSubBillDO.KIND_AI_MONTHLY && kind != BarShopSubBillDO.KIND_BASE_ANNUAL
                && kind != BarShopSubBillDO.KIND_ANNUAL_BUYOUT) {
            throw exception(SUB_CHECKOUT_NOT_ALLOWED);
        }
        int periods = req.getPeriods() == null ? 1 : req.getPeriods();
        if (periods < 1 || periods > 12) {
            throw exception(SUB_AMOUNT_INVALID);
        }
        int amountFen = req.getAmountFen() == null ? 0 : req.getAmountFen();
        if (amountFen <= 0) {
            throw exception(SUB_AMOUNT_INVALID);
        }
        if (kind == BarShopSubBillDO.KIND_BASE_ANNUAL && amountFen < BarShopSubDO.MIN_BASE_ANNUAL_FEE_FEN * periods) {
            throw exception(SUB_BASE_FEE_TOO_LOW);
        }
        String rid = normalizeRid(req.getRequestId());
        if (subMapper.selectByTenantId(req.getTenantId()) == null) {
            String initPlan = kind == BarShopSubBillDO.KIND_ANNUAL_BUYOUT
                    ? BarShopSubDO.PLAN_ANNUAL_BUYOUT : BarShopSubDO.PLAN_TRIAL_MONTHLY_WAIVE;
            int initBaseFee = (kind == BarShopSubBillDO.KIND_BASE_ANNUAL || kind == BarShopSubBillDO.KIND_ANNUAL_BUYOUT)
                    ? BarShopSubDO.MIN_BASE_ANNUAL_FEE_FEN : 0;
            initNewShopTrial(req.getTenantId(), LocalDateTime.now(), initBaseFee, initPlan);
        }
        return TenantUtils.execute(req.getTenantId(), () -> txTemplate().execute(tx -> {
            BarShopSubDO sub = subMapper.selectByTenantIdForUpdate(req.getTenantId());
            if (sub == null) {
                throw exception(SUB_NOT_EXISTS);
            }
            if (rid != null) {
                BarShopSubBillDO done = billMapper.selectByTenantAndReq(req.getTenantId(), rid);
                if (done != null) {
                    if (Integer.valueOf(kind).equals(done.getKind())
                            && Integer.valueOf(periods).equals(done.getPeriods())
                            && Integer.valueOf(amountFen).equals(done.getAmountFen())
                            && Integer.valueOf(BarShopSubBillDO.PAY_PAID).equals(done.getPayStatus())
                            && Integer.valueOf(BarShopSubBillDO.METHOD_MANUAL_RECORD).equals(done.getPayMethod())) {
                        return done;
                    }
                    throw exception(REQUEST_ID_REUSED);
                }
            }
            LocalDateTime now = LocalDateTime.now();
            LocalDateTime start;
            LocalDateTime end;
            if (kind == BarShopSubBillDO.KIND_BASE_ANNUAL) {
                start = maxAnchor(now, sub.getBaseExpireAt());
                end = addYearsAligned(start, periods);
            } else if (kind == BarShopSubBillDO.KIND_ANNUAL_BUYOUT) {
                start = maxAnchor(now, sub.getAiExpireAt());
                end = addYearsAligned(start, periods);
            } else {
                start = maxAnchor(now, sub.getAiExpireAt());
                end = addMonthsAligned(start, periods);
            }
            BarShopSubBillDO bill = new BarShopSubBillDO();
            bill.setTenantId(req.getTenantId());
            bill.setBillNo(newBillNo());
            bill.setBillingMonth(YearMonth.from(bizDateOf(now)).toString());
            bill.setKind(kind);
            bill.setPeriods(periods);
            bill.setAmountFen(amountFen);
            bill.setChannelOrderNetFen(0L);
            bill.setMemberTopupNetFen(0L);
            bill.setCarryInFen(0L);
            bill.setEffectiveNetFen(0L);
            bill.setThresholdFen(effectiveThreshold(sub));
            bill.setPayStatus(BarShopSubBillDO.PAY_PAID);
            bill.setPayMethod(BarShopSubBillDO.METHOD_MANUAL_RECORD);
            bill.setPeriodStartAt(start);
            bill.setPeriodEndAt(end);
            bill.setPaidAt(now);
            bill.setRemark(cut(req.getRemark() == null ? "平台对公补录续期" : req.getRemark(), 200));
            bill.setRequestId(rid);
            billMapper.insert(bill);

            LambdaUpdateWrapper<BarShopSubDO> u = new LambdaUpdateWrapper<BarShopSubDO>()
                    .eq(BarShopSubDO::getId, sub.getId())
                    .eq(BarShopSubDO::getTenantId, req.getTenantId())
                    .eq(BarShopSubDO::getVersion, sub.getVersion() == null ? 0 : sub.getVersion())
                    .set(BarShopSubDO::getVersion, (sub.getVersion() == null ? 0 : sub.getVersion()) + 1);
            if (kind == BarShopSubBillDO.KIND_BASE_ANNUAL) {
                u.set(BarShopSubDO::getBaseExpireAt, end);
            } else {
                u.set(BarShopSubDO::getAiExpireAt, end);
                if (kind == BarShopSubBillDO.KIND_ANNUAL_BUYOUT) {
                    u.set(BarShopSubDO::getPlanType, BarShopSubDO.PLAN_ANNUAL_BUYOUT);
                    if (sub.getBaseAnnualFeeFen() == null || sub.getBaseAnnualFeeFen() < BarShopSubDO.MIN_BASE_ANNUAL_FEE_FEN) {
                        u.set(BarShopSubDO::getBaseAnnualFeeFen, BarShopSubDO.MIN_BASE_ANNUAL_FEE_FEN);
                    }
                }
            }
            int rows = subMapper.update(null, u);
            if (rows != 1) {
                throw exception(PAY_CHANNEL_REFUND_RETRY);
            }
            return bill;
        }));
    }

    // ========== 真实通道月流水统计 & 月度自动免单引擎（4C） ==========

    public record MonthNet(long orderNetFen, long memberTopupNetFen) {
        public long totalNetFen() {
            return orderNetFen + memberTopupNetFen;
        }
    }

    /**
     * 统计某门店某自然月（按 06:00 营业日切点：[M-01 06:00, M+1-01 06:00)）的真实通道净实收。
     * 严格剔除现金、签单、团购、线下手工记账储值、SaaS订阅（biz_scene=3），生产强制 includeMock=false 剔除模拟通道。
     * 包含：真实通道订单净实收（biz_scene=1）+ 真实通道扫码储值净额（biz_scene=2，扣同月与跨月原路退款）。
     */
    public MonthNet computeMonthChannelNet(Long tenantId, YearMonth ym, boolean includeMock) {
        LocalDateTime fromAt = ym.atDay(1).atTime(BIZ_DAY_CUT_HOUR, 0);
        LocalDateTime toAt = ym.plusMonths(1).atDay(1).atTime(BIZ_DAY_CUT_HOUR, 0);
        List<Map<String, Object>> rows = TenantUtils.executeIgnore(
                () -> channelTxnMapper.selectChannelNetSummary(fromAt, toAt, tenantId, includeMock));
        long totalGross = 0L;
        long totalRefund = 0L;
        long memberTopupNet = 0L;
        if (rows != null) {
            for (Map<String, Object> r : rows) {
                totalGross += toLong(r.get("gross_fen"));
                totalRefund += toLong(r.get("refund_fen"));
                memberTopupNet += toLong(r.get("member_topup_net_fen"));
            }
        }
        long totalNet = totalGross - totalRefund;
        long orderNet = totalNet - memberTopupNet;
        return new MonthNet(orderNet, memberTopupNet);
    }

    /**
     * 单店月度免单考核（幂等：同一门店同一考核月份仅执行一次，靠 bar_shop_sub_bill.uk_tenant_waiver_once 兜底）：
     * - 考核 billingMonth（如 2027-01）的真实通道净实收 + 跨月退款滚账冲红（carry_refund_fen）；
     * - 达标（或处于新店首月不满整月观察期）→ 生成 0 元免单快照，自动延长 ai_expire_at 至次次月 1 号 06:00；
     * - 未达标 → 生成 ¥99 待付月账单；
     * - 净额为负（如跨月大额原路退款冲成负）→ 负额滚存至 carry_refund_fen 冲减下月考核基数。
     */
    public BarShopSubBillDO evaluateMonthlyWaiver(Long tenantId, YearMonth billingMonth, boolean includeMock) {
        if (tenantId == null || billingMonth == null) {
            throw exception(SUB_MONTH_INVALID);
        }
        // Helium P1-8：严禁提前考核当月或未来月份；非本地 fakePay 生产环境严禁 includeMock=true
        YearMonth currentBizMonth = YearMonth.from(bizDateOf(LocalDateTime.now()));
        if (!billingMonth.isBefore(currentBizMonth)) {
            throw exception(SUB_MONTH_INVALID);
        }
        if (includeMock && (payService == null || !payService.isFakePayEnabled())) {
            throw exception(SUB_CHECKOUT_NOT_ALLOWED);
        }
        String ymStr = billingMonth.toString();
        MonthNet net = computeMonthChannelNet(tenantId, billingMonth, includeMock);
        int globalThreshold = getGlobalThresholdFen();

        return TenantUtils.execute(tenantId, () -> txTemplate().execute(tx -> {
            BarShopSubDO sub = subMapper.selectByTenantIdForUpdate(tenantId);
            if (sub == null) {
                throw exception(SUB_NOT_EXISTS);
            }
            if (!Integer.valueOf(BarShopSubDO.STATUS_ACTIVE).equals(sub.getStatus())
                    || !BarShopSubDO.PLAN_TRIAL_MONTHLY_WAIVE.equals(sub.getPlanType())) {
                return null;
            }
            BarShopSubBillDO already = billMapper.selectByTenantAndWaiverOnce(tenantId, ymStr);
            if (already != null) {
                return already;
            }
            // Helium P1-8：严禁乱序回跑早于 lastWaiverMonth 的旧月污染 carry_refund_fen
            if (sub.getLastWaiverMonth() != null && ymStr.compareTo(sub.getLastWaiverMonth()) <= 0) {
                throw exception(SUB_MONTH_INVALID);
            }
            long carryIn = sub.getCarryRefundFen() == null ? 0L : Math.min(0L, sub.getCarryRefundFen());
            long effectiveNet = net.orderNetFen() + net.memberTopupNetFen() + carryIn;
            long nextCarry = effectiveNet < 0L ? effectiveNet : 0L;
            int threshold = effectiveThreshold(sub, globalThreshold);

            // Helium P0-2：覆盖期延至次次月 4 号 06:00，完全覆盖次月 3 号 06:30 延迟免单任务，彻底消除每月 1~3 号 48.5 小时集体断服窗口！
            YearMonth coveredMonth = billingMonth.plusMonths(1);
            LocalDateTime periodStart = coveredMonth.atDay(1).atTime(BIZ_DAY_CUT_HOUR, 0);
            LocalDateTime periodEnd = coveredMonth.plusMonths(1).atDay(4).atTime(BIZ_DAY_CUT_HOUR, 0);
            boolean inGrace = sub.getGraceUntilMonth() != null && ymStr.compareTo(sub.getGraceUntilMonth()) < 0;
            boolean waived = inGrace || effectiveNet >= threshold;

            BarShopSubBillDO bill = new BarShopSubBillDO();
            bill.setTenantId(tenantId);
            bill.setBillNo(newBillNo());
            bill.setBillingMonth(ymStr);
            bill.setPeriods(1);
            bill.setChannelOrderNetFen(net.orderNetFen());
            bill.setMemberTopupNetFen(net.memberTopupNetFen());
            bill.setCarryInFen(carryIn);
            bill.setEffectiveNetFen(effectiveNet);
            bill.setThresholdFen(threshold);
            bill.setWaiverOnce(ymStr);
            bill.setPeriodStartAt(periodStart);
            bill.setPeriodEndAt(periodEnd);
            if (waived) {
                bill.setKind(BarShopSubBillDO.KIND_WAIVER_FREE);
                bill.setAmountFen(0);
                bill.setPayStatus(BarShopSubBillDO.PAY_WAIVED);
                bill.setPayMethod(BarShopSubBillDO.METHOD_WAIVER);
                bill.setPaidAt(LocalDateTime.now());
                bill.setRemark(inGrace
                        ? "新店注册当月不满整月，观察期自动顺延免次月 AI 订阅费"
                        : "上月真实通道净流水达标，自动免次月 AI 订阅费");
            } else {
                int fee = sub.getAiMonthlyFeeFen() == null ? BarShopSubDO.DEFAULT_AI_MONTHLY_FEE_FEN : sub.getAiMonthlyFeeFen();
                bill.setKind(BarShopSubBillDO.KIND_AI_MONTHLY);
                bill.setAmountFen(fee);
                bill.setPayStatus(BarShopSubBillDO.PAY_PENDING);
                bill.setPayMethod(BarShopSubBillDO.METHOD_NONE);
                bill.setRemark("上月真实通道净流水未达免单门槛，需缴纳月度 AI 订阅费");
            }
            try {
                billMapper.insert(bill);
            } catch (DuplicateKeyException e) {
                return billMapper.selectByTenantAndWaiverOnce(tenantId, ymStr);
            }

            LocalDateTime nextAiExpire = sub.getAiExpireAt();
            if (waived) {
                if (!inGrace && nextAiExpire != null && nextAiExpire.isAfter(periodStart.plusDays(10))) {
                    // Opus P2-5：已预付 AI 订阅费的门店当月达标，在现有到期日基础上顺延 1 个月，不吞预付权益
                    nextAiExpire = addMonthsAligned(nextAiExpire, 1);
                } else if (nextAiExpire == null || periodEnd.isAfter(nextAiExpire)) {
                    nextAiExpire = periodEnd;
                }
            }
            int rows = subMapper.update(null, new LambdaUpdateWrapper<BarShopSubDO>()
                    .eq(BarShopSubDO::getId, sub.getId())
                    .eq(BarShopSubDO::getTenantId, tenantId)
                    .eq(BarShopSubDO::getVersion, sub.getVersion() == null ? 0 : sub.getVersion())
                    .set(BarShopSubDO::getVersion, (sub.getVersion() == null ? 0 : sub.getVersion()) + 1)
                    .set(BarShopSubDO::getCarryRefundFen, nextCarry)
                    .set(BarShopSubDO::getLastWaiverMonth, ymStr)
                    .set(waived, BarShopSubDO::getAiExpireAt, nextAiExpire));
            if (rows != 1) {
                throw exception(PAY_CHANNEL_REFUND_RETRY);
            }
            return bill;
        }));
    }

    /** 批量考核全部启用 TRIAL_MONTHLY_WAIVE 的门店（定时任务或平台手动触发，无硬上限游标分页） */
    public int evaluateAllShopsForMonth(YearMonth billingMonth, boolean includeMock) {
        int count = 0;
        long afterId = 0L;
        while (true) {
            final long cursor = afterId;
            List<BarShopSubDO> batch = TenantUtils.executeIgnore(() -> subMapper.selectActiveWaivePlans(cursor, 100));
            if (batch == null || batch.isEmpty()) {
                break;
            }
            for (BarShopSubDO sub : batch) {
                if (sub.getId() != null && sub.getId() > afterId) {
                    afterId = sub.getId();
                }
                try {
                    if (evaluateMonthlyWaiver(sub.getTenantId(), billingMonth, includeMock) != null) {
                        count++;
                    }
                } catch (Exception e) {
                    log.error("[月度免单考核] tenant={} month={} 考核失败: {}", sub.getTenantId(), billingMonth, e.getMessage());
                }
            }
            if (batch.size() < 100 || afterId <= cursor) {
                break;
            }
        }
        return count;
    }

    // ========== 独立 H5 / PC 网页自助缴费（5A：走平台自有主商户号 biz_scene=3，绝不混入任何门店特约号） ==========

    public CheckoutResult createSaasCheckout(Long tenantId, int kind, int periods, String requestId) {
        if (tenantId == null) {
            throw exception(SUB_NOT_EXISTS);
        }
        if (kind != BarShopSubBillDO.KIND_AI_MONTHLY && kind != BarShopSubBillDO.KIND_BASE_ANNUAL) {
            throw exception(SUB_CHECKOUT_NOT_ALLOWED);
        }
        if (periods < 1 || periods > 12) {
            throw exception(SUB_AMOUNT_INVALID);
        }
        String rid = normalizeRid(requestId);
        // 第 1 步（短事务）：建待付订阅账单（严格校验基础年费 >= ¥2,000，显式绑定租户上下文）
        BarShopSubBillDO bill = TenantUtils.execute(tenantId, () -> txTemplate().execute(tx -> {
            BarShopSubDO sub = subMapper.selectByTenantIdForUpdate(tenantId);
            if (sub == null) {
                throw exception(SUB_NOT_EXISTS);
            }
            if (!Integer.valueOf(BarShopSubDO.STATUS_ACTIVE).equals(sub.getStatus())) {
                throw exception(SUB_CHECKOUT_NOT_ALLOWED);
            }
            int unitFee = (kind == BarShopSubBillDO.KIND_BASE_ANNUAL)
                    ? Math.max(BarShopSubDO.MIN_BASE_ANNUAL_FEE_FEN, sub.getBaseAnnualFeeFen() == null ? BarShopSubDO.MIN_BASE_ANNUAL_FEE_FEN : sub.getBaseAnnualFeeFen())
                    : (sub.getAiMonthlyFeeFen() == null ? BarShopSubDO.DEFAULT_AI_MONTHLY_FEE_FEN : sub.getAiMonthlyFeeFen());
            int amountFen;
            try {
                amountFen = Math.multiplyExact(unitFee, periods);
            } catch (ArithmeticException ex) {
                throw exception(SUB_AMOUNT_INVALID);
            }
            if (rid != null) {
                BarShopSubBillDO existing = billMapper.selectByTenantAndReq(tenantId, rid);
                if (existing != null) {
                    // Helium P1-5：重放严格比对 kind + periods + amountFen 全一致，杜绝改价后少付多得
                    if (Integer.valueOf(kind).equals(existing.getKind())
                            && Integer.valueOf(periods).equals(existing.getPeriods())
                            && Integer.valueOf(amountFen).equals(existing.getAmountFen())) {
                        return existing;
                    }
                    throw exception(REQUEST_ID_REUSED);
                }
            }
            LocalDateTime now = LocalDateTime.now();
            BarShopSubBillDO row = new BarShopSubBillDO();
            row.setTenantId(tenantId);
            row.setBillNo(newBillNo());
            row.setBillingMonth(YearMonth.from(bizDateOf(now)).toString());
            row.setKind(kind);
            row.setPeriods(periods);
            row.setAmountFen(amountFen);
            row.setChannelOrderNetFen(0L);
            row.setMemberTopupNetFen(0L);
            row.setCarryInFen(0L);
            row.setEffectiveNetFen(0L);
            row.setThresholdFen(effectiveThreshold(sub));
            row.setPayStatus(BarShopSubBillDO.PAY_PENDING);
            row.setPayMethod(BarShopSubBillDO.METHOD_H5_PLATFORM);
            row.setRemark(kind == BarShopSubBillDO.KIND_BASE_ANNUAL
                    ? "H5 自助缴纳基础收银年费（" + periods + "年）"
                    : "H5 自助订阅 AI 经营管家（" + periods + "个月）");
            row.setRequestId(rid);
            try {
                billMapper.insert(row);
            } catch (DuplicateKeyException e) {
                if (rid != null) {
                    BarShopSubBillDO replay = billMapper.selectByTenantAndReq(tenantId, rid);
                    if (replay != null && Integer.valueOf(kind).equals(replay.getKind())
                            && Integer.valueOf(periods).equals(replay.getPeriods())
                            && Integer.valueOf(amountFen).equals(replay.getAmountFen())) {
                        return replay;
                    }
                }
                throw exception(REQUEST_ID_REUSED);
            }
            return row;
        }));

        if (Integer.valueOf(BarShopSubBillDO.PAY_PAID).equals(bill.getPayStatus())) {
            CheckoutResult done = new CheckoutResult();
            done.setBillId(bill.getId());
            done.setBillNo(bill.getBillNo());
            done.setPayNo(bill.getPlatformPayTxnNo());
            done.setAmountFen(bill.getAmountFen());
            done.setPaid(true);
            return done;
        }
        // Helium P1-5：严禁对已取消/已免单的非待付账单继续拉起通道下单
        if (!Integer.valueOf(BarShopSubBillDO.PAY_PENDING).equals(bill.getPayStatus())) {
            throw exception(PAYMENT_NOT_PENDING);
        }
        int lockedPeriods = bill.getPeriods() == null ? 1 : Math.max(1, bill.getPeriods());
        // 第 2 步（事务外）：调平台主商户支付通道下单（biz_scene=3, config_key=platform，固定 billNo 幂等复用原单）
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("kind", "saas_sub");
        meta.put("billId", bill.getId());
        meta.put("billNo", bill.getBillNo());
        meta.put("subKind", bill.getKind());
        meta.put("periods", lockedPeriods);
        BarPayChannelService.OrderResult co = channelService.createPlatformSaasOrder(
                tenantId, bill.getId(), bill.getBillNo(), bill.getAmountFen(), JsonUtils.toJsonString(meta));
        if (bill.getPlatformPayTxnNo() == null || bill.getPlatformPayTxnNo().isBlank()) {
            TenantUtils.execute(tenantId, () -> billMapper.update(null, new LambdaUpdateWrapper<BarShopSubBillDO>()
                    .eq(BarShopSubBillDO::getId, bill.getId())
                    .eq(BarShopSubBillDO::getTenantId, tenantId)
                    .isNull(BarShopSubBillDO::getPlatformPayTxnNo)
                    .set(BarShopSubBillDO::getPlatformPayTxnNo, co.getPayNo())));
        }
        CheckoutResult out = new CheckoutResult();
        out.setBillId(bill.getId());
        out.setBillNo(bill.getBillNo());
        out.setPayNo(co.getPayNo());
        out.setAmountFen(bill.getAmountFen());
        out.setChannel(co.getChannel());
        out.setPayKind(co.getKind());
        out.setCodeContent(co.getCodeContent());
        out.setPayParams(co.getParams());
        out.setPaid(false);
        return out;
    }

    /**
     * 平台通道回调到账后原子激活订阅（必须在同一事务中由 BarPayChannelService.settlePaid 调入）。
     * 严守 Fail-Closed 金额校验，授权到期时间统一对齐 06:00。
     */
    public void confirmSaasCheckoutPaid(Long tenantId, Long billId, int periods, String payNo, int paidAmountFen) {
        BarShopSubDO sub = subMapper.selectByTenantIdForUpdate(tenantId);
        if (sub == null) {
            throw exception(SUB_NOT_EXISTS);
        }
        BarShopSubBillDO bill = billId != null ? billMapper.selectByIdForUpdate(billId) : null;
        if (bill == null && payNo != null) {
            BarShopSubBillDO byTxn = billMapper.selectByPayTxnNo(payNo);
            bill = byTxn == null ? null : billMapper.selectByIdForUpdate(byTxn.getId());
        }
        if (bill == null || !tenantId.equals(bill.getTenantId())) {
            throw exception(SUB_BILL_NOT_EXISTS);
        }
        if (Integer.valueOf(BarShopSubBillDO.PAY_PAID).equals(bill.getPayStatus())) {
            return;
        }
        if (!Integer.valueOf(BarShopSubBillDO.PAY_PENDING).equals(bill.getPayStatus())) {
            throw exception(PAYMENT_NOT_PENDING);
        }
        if (!Integer.valueOf(paidAmountFen).equals(bill.getAmountFen())) {
            throw exception(PAY_CHANNEL_AMOUNT_MISMATCH);
        }
        // Helium P1-5：回调激活期数严格以落库账单 bill.periods 为准，绝不信任未持久化透传参数
        int p = bill.getPeriods() != null && bill.getPeriods() > 0 ? bill.getPeriods() : Math.max(1, periods);
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime start;
        LocalDateTime end;
        boolean isBase = Integer.valueOf(BarShopSubBillDO.KIND_BASE_ANNUAL).equals(bill.getKind());
        if (isBase) {
            start = maxAnchor(now, sub.getBaseExpireAt());
            end = addYearsAligned(start, p);
        } else {
            start = maxAnchor(now, sub.getAiExpireAt());
            end = addMonthsAligned(start, p);
        }
        billMapper.update(null, new LambdaUpdateWrapper<BarShopSubBillDO>()
                .eq(BarShopSubBillDO::getId, bill.getId())
                .eq(BarShopSubBillDO::getTenantId, tenantId)
                .eq(BarShopSubBillDO::getPayStatus, BarShopSubBillDO.PAY_PENDING)
                .set(BarShopSubBillDO::getPayStatus, BarShopSubBillDO.PAY_PAID)
                .set(BarShopSubBillDO::getPlatformPayTxnNo, payNo)
                .set(BarShopSubBillDO::getPeriodStartAt, start)
                .set(BarShopSubBillDO::getPeriodEndAt, end)
                .set(BarShopSubBillDO::getPaidAt, now));
        LambdaUpdateWrapper<BarShopSubDO> u = new LambdaUpdateWrapper<BarShopSubDO>()
                .eq(BarShopSubDO::getId, sub.getId())
                .eq(BarShopSubDO::getTenantId, tenantId)
                .eq(BarShopSubDO::getVersion, sub.getVersion() == null ? 0 : sub.getVersion())
                .set(BarShopSubDO::getVersion, (sub.getVersion() == null ? 0 : sub.getVersion()) + 1);
        if (isBase) {
            u.set(BarShopSubDO::getBaseExpireAt, end);
        } else {
            u.set(BarShopSubDO::getAiExpireAt, end);
        }
        int rows = subMapper.update(null, u);
        if (rows != 1) {
            throw exception(PAY_CHANNEL_REFUND_RETRY);
        }
    }

    public BillStatusVO billStatus(Long tenantId, Long billId, boolean sync) {
        BarShopSubBillDO bill = billId == null ? null : billMapper.selectById(billId);
        if (bill == null || !tenantId.equals(bill.getTenantId())) {
            throw exception(SUB_BILL_NOT_EXISTS);
        }
        if (sync && Integer.valueOf(BarShopSubBillDO.PAY_PENDING).equals(bill.getPayStatus())
                && bill.getPlatformPayTxnNo() != null && !bill.getPlatformPayTxnNo().isBlank()) {
            final String payNoToSync = bill.getPlatformPayTxnNo();
            boolean allow = false;
            try {
                allow = Boolean.TRUE.equals(stringRedisTemplate.opsForValue().setIfAbsent(
                        "bar:sub:sync:" + payNoToSync, "1", Duration.ofSeconds(3)));
            } catch (RuntimeException ignored) {
            }
            if (allow) {
                try {
                    TenantUtils.execute(tenantId, () -> channelService.syncByPayNo(payNoToSync));
                } catch (RuntimeException ignored) {
                }
                bill = billMapper.selectById(billId);
            }
        }
        BillStatusVO vo = new BillStatusVO();
        vo.setBillId(bill.getId());
        vo.setBillNo(bill.getBillNo());
        vo.setPayNo(bill.getPlatformPayTxnNo());
        vo.setPayStatus(bill.getPayStatus());
        vo.setPaid(Integer.valueOf(BarShopSubBillDO.PAY_PAID).equals(bill.getPayStatus()));
        vo.setPeriodEndAt(bill.getPeriodEndAt());
        return vo;
    }

    // ========== 门店老板订阅状态看板 ==========

    public StatusVO statusForShop(Long tenantId) {
        return TenantUtils.execute(tenantId, () -> statusForShopInner(tenantId));
    }

    private StatusVO statusForShopInner(Long tenantId) {
        BarShopSubDO sub = subMapper.selectByTenantId(tenantId);
        int globalThreshold = getGlobalThresholdFen();
        YearMonth curMonth = YearMonth.from(bizDateOf(LocalDateTime.now()));
        MonthNet curNet = computeMonthChannelNet(tenantId, curMonth, false);

        StatusVO vo = new StatusVO();
        vo.setTenantId(tenantId);
        vo.setInitialized(sub != null);
        vo.setGlobalThresholdFen(globalThreshold);
        vo.setCurrentMonth(curMonth.toString());
        vo.setCurrentOrderNetFen(curNet.orderNetFen());
        vo.setCurrentMemberTopupNetFen(curNet.memberTopupNetFen());
        if (sub == null) {
            vo.setPlanType(BarShopSubDO.PLAN_TRIAL_MONTHLY_WAIVE);
            vo.setBaseAnnualFeeFen(0);
            vo.setAiMonthlyFeeFen(BarShopSubDO.DEFAULT_AI_MONTHLY_FEE_FEN);
            vo.setEffectiveThresholdFen(globalThreshold);
            vo.setCurrentCarryInFen(0L);
            vo.setCurrentEffectiveNetFen(curNet.totalNetFen());
            vo.setAiActive(true);
            vo.setInTrial(false);
            vo.setWaiverReached(curNet.totalNetFen() >= globalThreshold);
            vo.setRecentBills(List.of());
            return vo;
        }
        LocalDateTime now = LocalDateTime.now();
        int threshold = effectiveThreshold(sub, globalThreshold);
        long carryIn = sub.getCarryRefundFen() == null ? 0L : Math.min(0L, sub.getCarryRefundFen());
        long effNet = curNet.totalNetFen() + carryIn;
        boolean inTrial = sub.getTrialEndAt() != null && now.isBefore(sub.getTrialEndAt());
        boolean baseExpired = sub.getBaseExpireAt() != null && !now.isBefore(sub.getBaseExpireAt());
        boolean aiActive = Integer.valueOf(BarShopSubDO.STATUS_ACTIVE).equals(sub.getStatus())
                && (inTrial || (!baseExpired && sub.getAiExpireAt() != null && now.isBefore(sub.getAiExpireAt())));

        vo.setPlanType(sub.getPlanType());
        vo.setBaseAnnualFeeFen(sub.getBaseAnnualFeeFen());
        vo.setBaseExpireAt(sub.getBaseExpireAt());
        vo.setTrialStartAt(sub.getTrialStartAt());
        vo.setTrialEndAt(sub.getTrialEndAt());
        vo.setAiExpireAt(sub.getAiExpireAt());
        vo.setAiMonthlyFeeFen(sub.getAiMonthlyFeeFen());
        vo.setShopThresholdOverrideFen(sub.getMonthlyThresholdFen());
        vo.setEffectiveThresholdFen(threshold);
        vo.setGraceUntilMonth(sub.getGraceUntilMonth());
        vo.setCurrentCarryInFen(carryIn);
        vo.setCurrentEffectiveNetFen(effNet);
        vo.setLastWaiverMonth(sub.getLastWaiverMonth());
        vo.setInTrial(inTrial);
        vo.setBaseExpired(baseExpired);
        vo.setAiActive(aiActive);
        vo.setWaiverReached(effNet >= threshold);
        vo.setStatus(sub.getStatus());
        vo.setRecentBills(billMapper.selectRecentByTenant(tenantId, 12));
        return vo;
    }

    // ========== 内部辅助 ==========

    /** 双轨兼容底价校验：直客轨（TRIAL_MONTHLY_WAIVE）允许 baseFee >= 0；年费买断/开户包轨（ANNUAL_BUYOUT）必须 >= ¥2,000/年 */
    private static void validateBaseFeeForPlan(String planType, int baseFeeFen) {
        if (baseFeeFen < 0) {
            throw exception(SUB_AMOUNT_INVALID);
        }
        if (BarShopSubDO.PLAN_ANNUAL_BUYOUT.equals(planType) && baseFeeFen < BarShopSubDO.MIN_BASE_ANNUAL_FEE_FEN) {
            throw exception(SUB_BASE_FEE_TOO_LOW);
        }
    }

    private int effectiveThreshold(BarShopSubDO sub) {
        return effectiveThreshold(sub, getGlobalThresholdFen());
    }

    private static int effectiveThreshold(BarShopSubDO sub, int globalThreshold) {
        return (sub != null && sub.getMonthlyThresholdFen() != null && sub.getMonthlyThresholdFen() > 0)
                ? sub.getMonthlyThresholdFen() : globalThreshold;
    }

    public static LocalDate bizDateOf(LocalDateTime dt) {
        LocalDateTime t = dt == null ? LocalDateTime.now() : dt;
        return t.minusHours(BIZ_DAY_CUT_HOUR).toLocalDate();
    }

    /** 所有有效期统一对齐 06:00 营业日切点（避免凌晨 00:00 营业中突然锁模块） */
    public static LocalDateTime alignBizDaySixAm(LocalDateTime dt) {
        if (dt == null) return null;
        if (dt.getHour() == BIZ_DAY_CUT_HOUR && dt.getMinute() == 0 && dt.getSecond() == 0 && dt.getNano() == 0) {
            return dt;
        }
        return dt.toLocalDate().atTime(BIZ_DAY_CUT_HOUR, 0);
    }

    private static LocalDateTime maxAnchor(LocalDateTime now, LocalDateTime existingExpire) {
        LocalDateTime base = bizDateOf(now).atTime(BIZ_DAY_CUT_HOUR, 0);
        if (existingExpire != null && existingExpire.isAfter(now)) {
            return existingExpire;
        }
        return base;
    }

    private static LocalDateTime addMonthsAligned(LocalDateTime anchor, int months) {
        return anchor.toLocalDate().plusMonths(months).atTime(BIZ_DAY_CUT_HOUR, 0);
    }

    private static LocalDateTime addYearsAligned(LocalDateTime anchor, int years) {
        return anchor.toLocalDate().plusYears(years).atTime(BIZ_DAY_CUT_HOUR, 0);
    }

    private static String newBillNo() {
        byte[] bytes = new byte[12];
        RANDOM.nextBytes(bytes);
        return "S" + HexFormat.of().withUpperCase().formatHex(bytes);
    }

    private static String normalizeRid(String rid) {
        if (rid == null || rid.isBlank()) return null;
        String t = rid.trim();
        if (t.length() > 64) {
            throw exception(REQUEST_ID_REUSED);
        }
        return t;
    }

    private static String cut(String s, int max) {
        if (s == null || s.isBlank()) return null;
        String t = s.trim();
        return t.length() > max ? t.substring(0, max) : t;
    }

    private static long toLong(Object v) {
        if (v == null) return 0L;
        if (v instanceof Number n) return n.longValue();
        try { return Long.parseLong(String.valueOf(v)); } catch (Exception e) { return 0L; }
    }

    // ========== DTOs ==========

    @Data
    public static class PlatformSaveReq {
        private Long tenantId;
        private String planType;
        private Integer baseAnnualFeeFen;
        private LocalDateTime baseExpireAt;
        private LocalDateTime trialStartAt;
        private LocalDateTime trialEndAt;
        private LocalDateTime aiExpireAt;
        private Integer aiMonthlyFeeFen;
        private Integer monthlyThresholdFen;
        private Boolean clearThresholdOverride;
        private String graceUntilMonth;
        private Integer status;
        private String remark;
    }

    @Data
    public static class ManualRenewReq {
        private Long tenantId;
        private Integer kind;
        private Integer periods;
        private Integer amountFen;
        private String remark;
        private String requestId;
    }

    @Data
    public static class CheckoutResult {
        private Long billId;
        private String billNo;
        private String payNo;
        private Integer amountFen;
        private String channel;
        private String payKind;
        private String codeContent;
        private Map<String, String> payParams;
        private boolean paid;
    }

    @Data
    public static class BillStatusVO {
        private Long billId;
        private String billNo;
        private String payNo;
        private Integer payStatus;
        private boolean paid;
        private LocalDateTime periodEndAt;
    }

    @Data
    public static class StatusVO {
        private Long tenantId;
        private boolean initialized;
        private String planType;
        private Integer baseAnnualFeeFen;
        private LocalDateTime baseExpireAt;
        private LocalDateTime trialStartAt;
        private LocalDateTime trialEndAt;
        private LocalDateTime aiExpireAt;
        private Integer aiMonthlyFeeFen;
        private Integer globalThresholdFen;
        private Integer shopThresholdOverrideFen;
        private Integer effectiveThresholdFen;
        private String graceUntilMonth;
        private String currentMonth;
        private long currentOrderNetFen;
        private long currentMemberTopupNetFen;
        private long currentCarryInFen;
        private long currentEffectiveNetFen;
        private String lastWaiverMonth;
        private boolean inTrial;
        private boolean baseExpired;
        private boolean aiActive;
        private boolean waiverReached;
        private Integer status;
        private List<BarShopSubBillDO> recentBills;
    }

}
