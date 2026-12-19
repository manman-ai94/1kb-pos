package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarAgentBindDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarAgentDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarAgentLedgerDailyDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarAgentPayoutDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarAgentBindMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarAgentLedgerDailyMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarAgentMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarAgentPayoutMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarPayChannelTxnMapper;
import cn.iocoder.yudao.module.system.dal.dataobject.tenant.TenantDO;
import cn.iocoder.yudao.module.system.dal.mysql.tenant.TenantMapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.*;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 1.0.0 Batch 3 加固（6A + Helium P1-1~P1-5 + P2 全面闭环）：代理商单级直推裂变、T+1 可冲红日分润账本与只读实时看板服务。
 */
@Slf4j
@Service
public class BarAgentService {

    private static final int BIZ_DAY_CUT_HOUR = 6;
    private static final String INVITE_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final SecureRandom RNG = new SecureRandom();
    private static final String KEY_TODAY_CACHE = "bar:agent:today:";

    @Resource
    private BarAgentMapper agentMapper;
    @Resource
    private BarAgentBindMapper bindMapper;
    @Resource
    private BarAgentLedgerDailyMapper ledgerMapper;
    @Resource
    private BarAgentPayoutMapper payoutMapper;
    @Resource
    private BarPayChannelTxnMapper channelTxnMapper;
    @Resource
    private BarPayChannelRouteService routeService;
    @Resource
    private TenantMapper tenantMapper;
    @Resource
    private PasswordEncoder passwordEncoder;
    @Resource
    private BarAgentTokenStore tokenStore;
    @Resource
    private BarLoginRateLimiter loginRateLimiter;
    @Resource
    private BarSmsCodeService smsCodeService;
    @Resource
    private StringRedisTemplate stringRedisTemplate;
    @Resource
    private PlatformTransactionManager transactionManager;
    @Resource
    private Environment environment;

    private TransactionTemplate txTemplate() {
        return new TransactionTemplate(transactionManager);
    }

    private TransactionTemplate freshTxTemplate() {
        TransactionTemplate tt = new TransactionTemplate(transactionManager);
        tt.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return tt;
    }

    private boolean isProd() {
        return !environment.acceptsProfiles(Profiles.of("local", "tiyan"));
    }

    public static LocalDate bizDateOf(LocalDateTime dt) {
        LocalDateTime t = dt == null ? LocalDateTime.now() : dt;
        return t.minusHours(BIZ_DAY_CUT_HOUR).toLocalDate();
    }

    // ========== 平台侧代理管理与门店绑定 ==========

    public AgentSummaryVO createAgent(CreateAgentReq req) {
        if (req == null || req.getName() == null || req.getName().isBlank()) {
            throw exception(AGENT_AUTH_INVALID);
        }
        String phone = normalizePhone(req.getPhone());
        if (req.getPassword() == null || req.getPassword().length() < 6 || req.getPassword().length() > 32) {
            throw exception(AGENT_AUTH_INVALID);
        }
        int rateBp = req.getRateBp() == null ? 100 : req.getRateBp();
        validateRateBp(rateBp);
        int freezeDays = req.getSettleFreezeDays() == null ? BarAgentDO.DEFAULT_FREEZE_DAYS : req.getSettleFreezeDays();
        if (freezeDays < 0 || freezeDays > 90) {
            throw exception(AGENT_RATE_INVALID);
        }
        if (agentMapper.selectByPhone(phone) != null) {
            throw exception(AGENT_PHONE_EXISTS);
        }
        String pwdHash = passwordEncoder.encode(req.getPassword());
        for (int attempt = 0; attempt < 5; attempt++) {
            BarAgentDO row = new BarAgentDO();
            row.setName(cut(req.getName(), 64));
            row.setPhone(phone);
            row.setPasswordHash(pwdHash);
            row.setInviteCode(genUniqueInviteCode());
            row.setRateBp(rateBp);
            row.setSettleFreezeDays(freezeDays);
            row.setCarryBalanceFen(0L);
            row.setStatus(BarAgentDO.STATUS_ACTIVE);
            row.setTokenVersion(1);
            row.setRemark(cut(req.getRemark(), 200));
            try {
                agentMapper.insert(row);
                return toSummary(row);
            } catch (DuplicateKeyException e) {
                if (agentMapper.selectByPhone(phone) != null) {
                    throw exception(AGENT_PHONE_EXISTS);
                }
                // 仅邀请码偶发并发冲突时重试生成
            }
        }
        throw exception(AGENT_INVITE_INVALID);
    }

    public AgentSummaryVO updateAgent(UpdateAgentReq req) {
        if (req == null || req.getAgentId() == null) {
            throw exception(AGENT_NOT_EXISTS);
        }
        if (req.getRateBp() != null) {
            validateRateBp(req.getRateBp());
        }
        if (req.getSettleFreezeDays() != null && (req.getSettleFreezeDays() < 0 || req.getSettleFreezeDays() > 90)) {
            throw exception(AGENT_RATE_INVALID);
        }
        boolean resetPwd = req.getNewPassword() != null && !req.getNewPassword().isBlank();
        if (resetPwd && (req.getNewPassword().length() < 6 || req.getNewPassword().length() > 32)) {
            throw exception(AGENT_AUTH_INVALID);
        }
        BarAgentDO updated = txTemplate().execute(tx -> {
            BarAgentDO agent = agentMapper.selectByIdForUpdate(req.getAgentId());
            if (agent == null) {
                throw exception(AGENT_NOT_EXISTS);
            }
            LambdaUpdateWrapper<BarAgentDO> uw = new LambdaUpdateWrapper<BarAgentDO>()
                    .eq(BarAgentDO::getId, agent.getId());
            if (req.getName() != null && !req.getName().isBlank()) {
                uw.set(BarAgentDO::getName, cut(req.getName(), 64));
                agent.setName(cut(req.getName(), 64));
            }
            if (req.getRateBp() != null) {
                uw.set(BarAgentDO::getRateBp, req.getRateBp());
                agent.setRateBp(req.getRateBp());
            }
            if (req.getSettleFreezeDays() != null) {
                uw.set(BarAgentDO::getSettleFreezeDays, req.getSettleFreezeDays());
                agent.setSettleFreezeDays(req.getSettleFreezeDays());
            }
            if (req.getRemark() != null) {
                uw.set(BarAgentDO::getRemark, cut(req.getRemark(), 200));
                agent.setRemark(cut(req.getRemark(), 200));
            }
            if (resetPwd) {
                int nextVer = (agent.getTokenVersion() == null ? 1 : agent.getTokenVersion()) + 1;
                uw.set(BarAgentDO::getPasswordHash, passwordEncoder.encode(req.getNewPassword()));
                uw.set(BarAgentDO::getTokenVersion, nextVer);
                agent.setTokenVersion(nextVer);
            }
            agentMapper.update(null, uw);
            return agent;
        });
        if (resetPwd) {
            tokenStore.revokeAll(req.getAgentId());
        }
        if (req.getRateBp() != null) {
            evictTodayCache(req.getAgentId());
        }
        return toSummary(updated);
    }

    public void setAgentStatus(Long agentId, int status) {
        if (agentId == null || (status != BarAgentDO.STATUS_ACTIVE && status != BarAgentDO.STATUS_DISABLED)) {
            throw exception(AGENT_NOT_EXISTS);
        }
        txTemplate().executeWithoutResult(tx -> {
            BarAgentDO agent = agentMapper.selectByIdForUpdate(agentId);
            if (agent == null) {
                throw exception(AGENT_NOT_EXISTS);
            }
            LambdaUpdateWrapper<BarAgentDO> uw = new LambdaUpdateWrapper<BarAgentDO>()
                    .eq(BarAgentDO::getId, agentId)
                    .set(BarAgentDO::getStatus, status);
            if (status == BarAgentDO.STATUS_DISABLED) {
                int nextVer = (agent.getTokenVersion() == null ? 1 : agent.getTokenVersion()) + 1;
                uw.set(BarAgentDO::getTokenVersion, nextVer);
            }
            agentMapper.update(null, uw);
        });
        if (status == BarAgentDO.STATUS_DISABLED) {
            tokenStore.revokeAll(agentId);
        }
    }

    public List<AgentSummaryVO> listAgents() {
        List<BarAgentDO> list = agentMapper.selectList(new LambdaQueryWrapperX<BarAgentDO>()
                .orderByDesc(BarAgentDO::getId));
        Map<Long, Long> shopCounts = bindMapper.selectAllOrdered().stream()
                .collect(Collectors.groupingBy(BarAgentBindDO::getAgentId, Collectors.counting()));
        return list.stream().map(a -> {
            AgentSummaryVO vo = toSummary(a);
            vo.setShopCount(shopCounts.getOrDefault(a.getId(), 0L).intValue());
            return vo;
        }).toList();
    }

    /** 校验邀请码并返回有效在册代理（供 Batch 4 30 秒自助建店调用） */
    public BarAgentDO resolveActiveAgentByInviteCode(String inviteCode) {
        if (inviteCode == null || inviteCode.isBlank()) {
            throw exception(AGENT_INVITE_INVALID);
        }
        String norm = inviteCode.trim().toUpperCase(Locale.ROOT);
        BarAgentDO agent = agentMapper.selectByInviteCode(norm);
        if (agent == null || !Integer.valueOf(BarAgentDO.STATUS_ACTIVE).equals(agent.getStatus())) {
            throw exception(AGENT_INVITE_INVALID);
        }
        return agent;
    }

    /** 永久绑定门店与直推代理（一店一代理，事务内复验代理有效防并发停用 TOCTOU，事务提交后清今日缓存） */
    public BarAgentBindDO bindShop(Long tenantId, String inviteCode, Integer rateBpOverride, String remark) {
        if (tenantId == null || tenantId <= 1L) {
            throw exception(AGENT_INVITE_INVALID);
        }
        if (rateBpOverride != null) {
            validateRateBp(rateBpOverride);
        }
        if (inviteCode == null || inviteCode.isBlank()) {
            throw exception(AGENT_INVITE_INVALID);
        }
        String normCode = inviteCode.trim().toUpperCase(Locale.ROOT);
        TenantDO tenant = TenantUtils.executeIgnore(() -> tenantMapper.selectById(tenantId));
        if (tenant == null) {
            throw exception(AGENT_INVITE_INVALID);
        }
        BarAgentBindDO bound = txTemplate().execute(tx -> {
            BarAgentDO agent = agentMapper.selectByInviteCode(normCode);
            if (agent == null) {
                throw exception(AGENT_INVITE_INVALID);
            }
            BarAgentDO lockedAgent = agentMapper.selectByIdForUpdate(agent.getId());
            if (lockedAgent == null || !Integer.valueOf(BarAgentDO.STATUS_ACTIVE).equals(lockedAgent.getStatus())) {
                throw exception(AGENT_INVITE_INVALID);
            }
            if (bindMapper.selectByTenantId(tenantId) != null) {
                throw exception(AGENT_ALREADY_BOUND);
            }
            BarAgentBindDO bind = new BarAgentBindDO();
            bind.setTenantId(tenantId);
            bind.setAgentId(lockedAgent.getId());
            bind.setInviteCode(lockedAgent.getInviteCode());
            bind.setRateBpOverride(rateBpOverride);
            bind.setBoundAt(LocalDateTime.now());
            bind.setRemark(cut(remark, 200));
            try {
                bindMapper.insert(bind);
            } catch (DuplicateKeyException e) {
                throw exception(AGENT_ALREADY_BOUND);
            }
            return bind;
        });
        evictTodayCache(bound.getAgentId());
        return bound;
    }

    // ========== 代理独立登录与登出（物理隔离于 system_users） ==========

    public BarSmsCodeService.SendResult sendLoginSms(String phone, String clientIp) {
        String ph = normalizePhone(phone);
        // Helium P2-2：先校验确为在册正常代理再下发短信，防止外部滥刷短信配额
        BarAgentDO agent = agentMapper.selectByPhone(ph);
        if (agent == null || !Integer.valueOf(BarAgentDO.STATUS_ACTIVE).equals(agent.getStatus())) {
            throw exception(AGENT_AUTH_INVALID);
        }
        return smsCodeService.send(BarSmsCodeService.SCENE_AGENT_LOGIN, ph, clientIp);
    }

    public LoginResultVO login(String phone, String password, String smsCode, String clientIp) {
        String ph = normalizePhone(phone);
        String limitKey = "agent:" + ph;
        loginRateLimiter.checkAllowed(limitKey, clientIp);
        try {
            BarAgentDO agent = agentMapper.selectByPhone(ph);
            if (agent == null) {
                throw exception(AGENT_AUTH_INVALID);
            }
            // Helium P2-2：先核验密码/短信码，凭证通过后再检查是否停用，杜绝未认证枚举停用账号
            boolean authed = false;
            if (smsCode != null && !smsCode.isBlank()) {
                smsCodeService.verify(BarSmsCodeService.SCENE_AGENT_LOGIN, ph, smsCode);
                authed = true;
            } else if (password != null && !password.isBlank()) {
                authed = agent.getPasswordHash() != null && passwordEncoder.matches(password, agent.getPasswordHash());
            }
            if (!authed) {
                throw exception(AGENT_AUTH_INVALID);
            }
            if (!Integer.valueOf(BarAgentDO.STATUS_ACTIVE).equals(agent.getStatus())) {
                throw exception(AGENT_DISABLED);
            }
            loginRateLimiter.clearOnSuccess(limitKey, clientIp);
            int ver = agent.getTokenVersion() == null ? 1 : agent.getTokenVersion();
            String token = tokenStore.issue(agent.getId(), ver);
            LoginResultVO out = new LoginResultVO();
            out.setAgentToken(token);
            out.setExpiresIn(BarAgentTokenStore.TTL_SECONDS);
            out.setAgentId(agent.getId());
            out.setName(agent.getName());
            out.setInviteCode(agent.getInviteCode());
            out.setRateBp(agent.getRateBp());
            return out;
        } catch (RuntimeException e) {
            loginRateLimiter.recordFailure(limitKey, clientIp);
            throw e;
        }
    }

    public void logout(String token) {
        tokenStore.revokeOne(token);
    }

    // ========== T+1 真实通道日分润结算（严守 bound_at 起点 + 冻结期迟到回调修正 + 幂等） ==========

    public SettleDayResult settleDay(LocalDate bizDate, boolean includeMock) {
        if (bizDate == null || !bizDate.isBefore(bizDateOf(LocalDateTime.now()))) {
            throw exception(AGENT_SETTLE_DATE_INVALID);
        }
        if (includeMock && isProd()) {
            throw exception(AGENT_SETTLE_DATE_INVALID);
        }
        LocalDateTime fromAt = bizDate.atTime(BIZ_DAY_CUT_HOUR, 0);
        LocalDateTime toAt = bizDate.plusDays(1).atTime(BIZ_DAY_CUT_HOUR, 0);
        // Helium P1-1：仅纳入在当日结束（toAt）之前已完成绑定的门店，杜绝吃绑前历史营收
        List<BarAgentBindDO> binds = bindMapper.selectAllOrdered().stream()
                .filter(b -> b.getBoundAt() == null || b.getBoundAt().isBefore(toAt))
                .toList();
        SettleDayResult result = new SettleDayResult();
        result.setBizDate(bizDate);
        if (binds.isEmpty()) {
            return result;
        }
        Map<Long, BarAgentDO> agentMap = agentMapper.selectList(new LambdaQueryWrapperX<>())
                .stream().collect(Collectors.toMap(BarAgentDO::getId, a -> a));
        List<Long> tenantIds = binds.stream().map(BarAgentBindDO::getTenantId).distinct().toList();

        // SQL 内已强制过滤 COALESCE(done_at, create_time) >= GREATEST(fromAt, bound_at)
        List<Map<String, Object>> stats = TenantUtils.executeIgnore(() ->
                channelTxnMapper.selectChannelGrossRefundByTenants(fromAt, toAt, tenantIds, includeMock));
        Map<Long, long[]> byTenant = new HashMap<>();
        for (Map<String, Object> m : stats) {
            byTenant.put(toLong(m.get("tenant_id")), new long[]{toLong(m.get("gross_fen")), toLong(m.get("refund_fen"))});
        }

        int created = 0;
        int updated = 0;
        int skipped = 0;
        long totalCommission = 0L;
        for (BarAgentBindDO bind : binds) {
            long[] gr = byTenant.get(bind.getTenantId());
            if (gr == null || (gr[0] == 0L && gr[1] == 0L)) {
                continue;
            }
            BarAgentDO agent = agentMap.get(bind.getAgentId());
            if (agent == null) {
                continue;
            }
            long gross = gr[0];
            long refund = gr[1];
            long net = gross - refund;
            int effRateBp = bind.getRateBpOverride() != null ? bind.getRateBpOverride() : agent.getRateBp();

            BarAgentLedgerDailyDO existing = ledgerMapper.selectUnique(bind.getAgentId(), bind.getTenantId(), bizDate);
            if (existing != null) {
                // Helium P1-2：仍在冻结期（status=0 未并入打款单）且因迟到回调/退款导致净额变化时，按原锁定费率原子修正
                if (Integer.valueOf(BarAgentLedgerDailyDO.STATUS_FROZEN).equals(existing.getStatus())
                        && (!Objects.equals(existing.getChannelGrossFen(), gross)
                        || !Objects.equals(existing.getChannelRefundFen(), refund))) {
                    int lockedRate = existing.getRateBp() == null ? effRateBp : existing.getRateBp();
                    long newComm = calcCommissionFen(net, lockedRate);
                    int rows = txTemplate().execute(tx -> {
                        BarAgentLedgerDailyDO locked = ledgerMapper.selectUniqueForUpdate(bind.getAgentId(), bind.getTenantId(), bizDate);
                        if (locked == null || !Integer.valueOf(BarAgentLedgerDailyDO.STATUS_FROZEN).equals(locked.getStatus())) {
                            return 0;
                        }
                        return ledgerMapper.update(null, new LambdaUpdateWrapper<BarAgentLedgerDailyDO>()
                                .eq(BarAgentLedgerDailyDO::getId, locked.getId())
                                .eq(BarAgentLedgerDailyDO::getStatus, BarAgentLedgerDailyDO.STATUS_FROZEN)
                                .set(BarAgentLedgerDailyDO::getChannelGrossFen, gross)
                                .set(BarAgentLedgerDailyDO::getChannelRefundFen, refund)
                                .set(BarAgentLedgerDailyDO::getChannelNetFen, net)
                                .set(BarAgentLedgerDailyDO::getCommissionFen, newComm));
                    });
                    if (rows == 1) {
                        updated++;
                        totalCommission += newComm;
                    } else {
                        skipped++;
                    }
                } else {
                    skipped++;
                }
                continue;
            }

            long comm = calcCommissionFen(net, effRateBp);
            BarAgentLedgerDailyDO row = new BarAgentLedgerDailyDO();
            row.setAgentId(bind.getAgentId());
            row.setTenantId(bind.getTenantId());
            row.setBizDate(bizDate);
            row.setChannelGrossFen(gross);
            row.setChannelRefundFen(refund);
            row.setChannelNetFen(net);
            row.setRateBp(effRateBp);
            row.setCommissionFen(comm);
            row.setStatus(BarAgentLedgerDailyDO.STATUS_FROZEN);
            try {
                ledgerMapper.insert(row);
                created++;
                totalCommission += comm;
            } catch (DuplicateKeyException ignored) {
                skipped++;
            }
        }
        result.setCreatedRows(created);
        result.setUpdatedRows(updated);
        result.setSkippedRows(skipped);
        result.setTotalCommissionFen(totalCommission);
        return result;
    }

    public static long calcCommissionFen(long netFen, int rateBp) {
        return Math.floorDiv(Math.multiplyExact(netFen, (long) rateBp), 10000L);
    }

    // ========== 过冻结期生成打款单（禁空单、事务外捕跨代理重复 rid、含负余额滚转冲红） ==========

    public BarAgentPayoutDO generatePayout(Long agentId, String settleMonth, LocalDate cutoffOverride, String requestId) {
        if (agentId == null) {
            throw exception(AGENT_NOT_EXISTS);
        }
        if (settleMonth == null || !settleMonth.trim().matches("\\d{4}-(?:0[1-9]|1[0-2])")) {
            throw exception(SUB_MONTH_INVALID);
        }
        String month = settleMonth.trim();
        String rid = normalizeRid(requestId);
        LocalDate today = bizDateOf(LocalDateTime.now());

        try {
            return freshTxTemplate().execute(tx -> {
                BarAgentDO agent = agentMapper.selectByIdForUpdate(agentId);
                if (agent == null) {
                    throw exception(AGENT_NOT_EXISTS);
                }
                if (rid != null) {
                    BarAgentPayoutDO existing = payoutMapper.selectByRequestId(rid);
                    if (existing != null) {
                        if (agentId.equals(existing.getAgentId()) && month.equals(existing.getSettleMonth())) {
                            return existing;
                        }
                        throw exception(REQUEST_ID_REUSED);
                    }
                }
                int freezeDays = agent.getSettleFreezeDays() == null ? BarAgentDO.DEFAULT_FREEZE_DAYS : agent.getSettleFreezeDays();
                // 即使 freezeDays=0 也最晚只结至昨日（当日尚未出 T+1 日账），保持前后端边界完全一致
                LocalDate maxAllowed = today.minusDays(Math.max(1, freezeDays));
                LocalDate cutoff;
                if (cutoffOverride != null) {
                    if (isProd() && cutoffOverride.isAfter(maxAllowed)) {
                        throw exception(AGENT_SETTLE_DATE_INVALID);
                    }
                    if (!cutoffOverride.isBefore(today)) {
                        throw exception(AGENT_SETTLE_DATE_INVALID);
                    }
                    cutoff = cutoffOverride;
                } else {
                    cutoff = maxAllowed;
                }

                List<BarAgentLedgerDailyDO> rows = ledgerMapper.selectUnpaidUpToForUpdate(agentId, cutoff);
                // Helium P1-5：无新可结算日账时严禁重复生成空垃圾结算单
                if (rows.isEmpty()) {
                    throw exception(AGENT_PAYOUT_NOTHING_TO_SETTLE);
                }
                long grossComm = rows.stream().mapToLong(r -> r.getCommissionFen() == null ? 0L : r.getCommissionFen()).sum();
                long carryIn = agent.getCarryBalanceFen() == null ? 0L : agent.getCarryBalanceFen();
                long total = grossComm + carryIn;
                long payable = Math.max(0L, total);
                long carryOut = Math.min(0L, total);

                LocalDateTime now = LocalDateTime.now();
                BarAgentPayoutDO payout = new BarAgentPayoutDO();
                payout.setPayoutNo(newPayoutNo());
                payout.setAgentId(agentId);
                payout.setSettleMonth(month);
                payout.setFreezeCutoffDate(cutoff);
                payout.setGrossCommissionFen(grossComm);
                payout.setCarryInFen(carryIn);
                payout.setPayableFen(payable);
                payout.setCarryOutFen(carryOut);
                if (payable == 0L) {
                    payout.setStatus(BarAgentPayoutDO.STATUS_PAID);
                    payout.setPaidAt(now);
                    payout.setBankVoucher(carryOut < 0 ? "CARRY_FORWARD" : "ZERO_PAYABLE");
                    payout.setRemark(carryOut < 0 ? "本期冲红后余额为负，自动滚转下期" : "本期无可结算正额");
                } else {
                    payout.setStatus(BarAgentPayoutDO.STATUS_PENDING);
                    payout.setRemark("截至 " + cutoff + " 过冻结期分润汇总");
                }
                payout.setRequestId(rid);
                payoutMapper.insert(payout);

                List<Long> ids = rows.stream().map(BarAgentLedgerDailyDO::getId).toList();
                ledgerMapper.update(null, new LambdaUpdateWrapper<BarAgentLedgerDailyDO>()
                        .in(BarAgentLedgerDailyDO::getId, ids)
                        .in(BarAgentLedgerDailyDO::getStatus, List.of(BarAgentLedgerDailyDO.STATUS_FROZEN, BarAgentLedgerDailyDO.STATUS_SETTLEABLE))
                        .set(BarAgentLedgerDailyDO::getStatus, BarAgentLedgerDailyDO.STATUS_ROLLED_PAYOUT)
                        .set(BarAgentLedgerDailyDO::getPayoutId, payout.getId())
                        .set(BarAgentLedgerDailyDO::getSettledAt, now));
                agentMapper.update(null, new LambdaUpdateWrapper<BarAgentDO>()
                        .eq(BarAgentDO::getId, agentId)
                        .set(BarAgentDO::getCarryBalanceFen, carryOut));
                return payout;
            });
        } catch (DuplicateKeyException e) {
            if (rid != null) {
                BarAgentPayoutDO replay = payoutMapper.selectByRequestId(rid);
                if (replay != null && agentId.equals(replay.getAgentId()) && month.equals(replay.getSettleMonth())) {
                    return replay;
                }
            }
            throw exception(REQUEST_ID_REUSED);
        }
    }

    public BarAgentPayoutDO markPayoutPaid(Long payoutId, String bankVoucher, String remark) {
        if (payoutId == null) {
            throw exception(AGENT_PAYOUT_NOT_EXISTS);
        }
        return txTemplate().execute(tx -> {
            BarAgentPayoutDO p = payoutMapper.selectByIdForUpdate(payoutId);
            if (p == null) {
                throw exception(AGENT_PAYOUT_NOT_EXISTS);
            }
            if (Integer.valueOf(BarAgentPayoutDO.STATUS_PAID).equals(p.getStatus())) {
                throw exception(AGENT_PAYOUT_ALREADY_PAID);
            }
            LocalDateTime now = LocalDateTime.now();
            String voucher = cut(bankVoucher, 128);
            String rm = remark == null ? p.getRemark() : cut(remark, 200);
            payoutMapper.update(null, new LambdaUpdateWrapper<BarAgentPayoutDO>()
                    .eq(BarAgentPayoutDO::getId, payoutId)
                    .eq(BarAgentPayoutDO::getStatus, BarAgentPayoutDO.STATUS_PENDING)
                    .set(BarAgentPayoutDO::getStatus, BarAgentPayoutDO.STATUS_PAID)
                    .set(BarAgentPayoutDO::getPaidAt, now)
                    .set(BarAgentPayoutDO::getBankVoucher, voucher)
                    .set(BarAgentPayoutDO::getRemark, rm));
            p.setStatus(BarAgentPayoutDO.STATUS_PAID);
            p.setPaidAt(now);
            p.setBankVoucher(voucher);
            p.setRemark(rm);
            return p;
        });
    }

    public List<BarAgentPayoutDO> listPlatformPayouts(Long agentId, int pageNo, int pageSize) {
        int safePage = Math.max(1, pageNo);
        int safeSize = Math.max(1, Math.min(pageSize, 100));
        return payoutMapper.selectByAgent(agentId, (safePage - 1) * safeSize, safeSize);
    }

    /** Helium P2-1：代理端专用脱敏打款单列表，严禁暴露 requestId/creator/updater 等内部审计字段 */
    public List<PayoutRowVO> listAgentPayouts(Long agentId, int pageNo, int pageSize) {
        requireActiveAgent(agentId);
        int safePage = Math.max(1, pageNo);
        int safeSize = Math.max(1, Math.min(pageSize, 100));
        return payoutMapper.selectByAgent(agentId, (safePage - 1) * safeSize, safeSize).stream().map(p -> {
            PayoutRowVO vo = new PayoutRowVO();
            vo.setId(p.getId());
            vo.setPayoutNo(p.getPayoutNo());
            vo.setSettleMonth(p.getSettleMonth());
            vo.setFreezeCutoffDate(p.getFreezeCutoffDate());
            vo.setGrossCommissionFen(p.getGrossCommissionFen());
            vo.setCarryInFen(p.getCarryInFen());
            vo.setPayableFen(p.getPayableFen());
            vo.setCarryOutFen(p.getCarryOutFen());
            vo.setStatus(p.getStatus());
            vo.setPaidAt(p.getPaidAt());
            return vo;
        }).toList();
    }

    // ========== 代理手机端只读实时看板（SQL 聚合零截断 + 批量查询零 N+1 + 严格脱敏） ==========

    public DashboardVO dashboard(Long agentId) {
        BarAgentDO agent = requireActiveAgent(agentId);
        List<BarAgentBindDO> binds = bindMapper.selectByAgentId(agentId);
        LocalDate today = bizDateOf(LocalDateTime.now());
        YearMonth curYm = YearMonth.from(today);
        LocalDate monthStart = curYm.atDay(1);
        int freezeDays = agent.getSettleFreezeDays() == null ? BarAgentDO.DEFAULT_FREEZE_DAYS : agent.getSettleFreezeDays();
        LocalDate freezeCutoff = today.minusDays(Math.max(1, freezeDays));

        Map<String, Object> lSum = ledgerMapper.summarizeDashboard(agentId, monthStart, today, freezeCutoff);
        long monthNet = toLong(lSum == null ? null : lSum.get("month_net_fen"));
        long monthComm = toLong(lSum == null ? null : lSum.get("month_comm_fen"));
        long unsettledComm = toLong(lSum == null ? null : lSum.get("unsettled_comm_fen"));
        long settleableComm = toLong(lSum == null ? null : lSum.get("settleable_comm_fen"));

        Map<String, Object> pSum = payoutMapper.sumPaidAndPending(agentId);
        long paidTotal = toLong(pSum == null ? null : pSum.get("paid_fen"));
        long pendingPayout = toLong(pSum == null ? null : pSum.get("pending_fen"));

        TodayEstimate est = todayEstimate(agent, binds, today);
        int activeCount = binds.isEmpty() ? 0 : active3dTenantIds(
                binds.stream().map(BarAgentBindDO::getTenantId).toList(), today).size();
        long carry = agent.getCarryBalanceFen() == null ? 0L : agent.getCarryBalanceFen();

        DashboardVO vo = new DashboardVO();
        vo.setAgentId(agent.getId());
        vo.setName(agent.getName());
        vo.setInviteCode(agent.getInviteCode());
        vo.setRateBp(agent.getRateBp());
        vo.setSettleFreezeDays(freezeDays);
        vo.setCarryBalanceFen(carry);
        vo.setShopCount(binds.size());
        vo.setActiveShopCount(activeCount);
        vo.setInactive3dShopCount(Math.max(0, binds.size() - activeCount));
        vo.setTodayBizDate(today);
        vo.setTodayEstimateNetFen(est.netFen());
        vo.setTodayEstimateCommissionFen(est.commissionFen());
        vo.setCurrentMonth(curYm.toString());
        vo.setMonthNetFen(monthNet + est.netFen());
        vo.setMonthCommissionFen(monthComm + est.commissionFen());
        vo.setUnsettledCommissionFen(unsettledComm + carry);
        vo.setSettleableCommissionFen(Math.max(0L, settleableComm + carry));
        vo.setPendingPayoutFen(pendingPayout);
        vo.setPaidCommissionFen(paidTotal);
        return vo;
    }

    /** 脱敏名下门店列表（SQL GROUP BY 零截断 + 批量路由查询零 N+1 + 3 日活跃标签） */
    public List<ShopRowVO> shops(Long agentId) {
        BarAgentDO agent = requireActiveAgent(agentId);
        List<BarAgentBindDO> binds = bindMapper.selectByAgentId(agentId);
        if (binds.isEmpty()) {
            return List.of();
        }
        List<Long> tenantIds = binds.stream().map(BarAgentBindDO::getTenantId).distinct().toList();
        LocalDate today = bizDateOf(LocalDateTime.now());
        LocalDate monthStart = YearMonth.from(today).atDay(1);

        Map<Long, TenantDO> tenants = TenantUtils.executeIgnore(() ->
                tenantMapper.selectBatchIds(tenantIds).stream().collect(Collectors.toMap(TenantDO::getId, t -> t)));
        Set<Long> active3d = active3dTenantIds(tenantIds, today);
        Set<Long> routeReadySet = routeService.enabledRouteTenantIds(tenantIds);

        Map<Long, long[]> monthMap = new HashMap<>();
        for (Map<String, Object> m : ledgerMapper.sumMonthByShop(agentId, monthStart, today)) {
            monthMap.put(toLong(m.get("tenant_id")), new long[]{toLong(m.get("month_net_fen")), toLong(m.get("month_comm_fen"))});
        }
        Map<Long, Long> todayNetMap = todayNetByTenants(tenantIds, today);

        List<ShopRowVO> out = new ArrayList<>(binds.size());
        for (BarAgentBindDO b : binds) {
            TenantDO t = tenants.get(b.getTenantId());
            int effRate = b.getRateBpOverride() != null ? b.getRateBpOverride() : agent.getRateBp();
            long[] settled = monthMap.getOrDefault(b.getTenantId(), new long[]{0L, 0L});
            long todayNet = todayNetMap.getOrDefault(b.getTenantId(), 0L);
            long todayComm = calcCommissionFen(todayNet, effRate);
            boolean isActive = active3d.contains(b.getTenantId());

            ShopRowVO row = new ShopRowVO();
            row.setShopMaskName(maskShopName(t == null ? null : t.getName()));
            row.setBoundAt(b.getBoundAt());
            row.setRateBp(effRate);
            row.setPayRouteReady(routeReadySet.contains(b.getTenantId()));
            row.setActive3d(isActive);
            row.setActivityTag(isActive ? "活跃" : "近3日无通道流水");
            row.setMonthNetFen(settled[0] + todayNet);
            row.setMonthCommissionFen(settled[1] + todayComm);
            out.add(row);
        }
        return out;
    }

    /** 代理只读日分润账本（支持分页，脱敏门店名） */
    public List<LedgerRowVO> ledger(Long agentId, String month, int pageNo, int pageSize) {
        requireActiveAgent(agentId);
        LocalDate from = null;
        LocalDate to = null;
        if (month != null && !month.isBlank()) {
            if (!month.trim().matches("\\d{4}-(?:0[1-9]|1[0-2])")) {
                throw exception(SUB_MONTH_INVALID);
            }
            YearMonth ym = YearMonth.parse(month.trim());
            from = ym.atDay(1);
            to = ym.atEndOfMonth();
        }
        int safePage = Math.max(1, pageNo);
        int safeSize = Math.max(1, Math.min(pageSize, 100));
        List<BarAgentLedgerDailyDO> rows = ledgerMapper.selectByAgentRange(agentId, from, to, (safePage - 1) * safeSize, safeSize);
        if (rows.isEmpty()) {
            return List.of();
        }
        List<Long> tids = rows.stream().map(BarAgentLedgerDailyDO::getTenantId).distinct().toList();
        Map<Long, String> maskNames = TenantUtils.executeIgnore(() ->
                tenantMapper.selectBatchIds(tids).stream()
                        .collect(Collectors.toMap(TenantDO::getId, t -> maskShopName(t.getName()))));
        return rows.stream().map(r -> {
            LedgerRowVO vo = new LedgerRowVO();
            vo.setId(r.getId());
            vo.setBizDate(r.getBizDate());
            vo.setShopMaskName(maskNames.getOrDefault(r.getTenantId(), "***"));
            vo.setChannelGrossFen(r.getChannelGrossFen());
            vo.setChannelRefundFen(r.getChannelRefundFen());
            vo.setChannelNetFen(r.getChannelNetFen());
            vo.setRateBp(r.getRateBp());
            vo.setCommissionFen(r.getCommissionFen());
            vo.setStatus(r.getStatus());
            return vo;
        }).toList();
    }

    // ========== 内部工具 ==========

    private record TodayEstimate(long netFen, long commissionFen) {}

    private TodayEstimate todayEstimate(BarAgentDO agent, List<BarAgentBindDO> binds, LocalDate today) {
        if (binds.isEmpty()) {
            return new TodayEstimate(0L, 0L);
        }
        String cacheKey = KEY_TODAY_CACHE + agent.getId() + ":" + today;
        if (stringRedisTemplate != null) {
            try {
                String cached = stringRedisTemplate.opsForValue().get(cacheKey);
                if (cached != null && !cached.isBlank()) {
                    Map<?, ?> m = JsonUtils.parseObject(cached, Map.class);
                    if (m != null) {
                        return new TodayEstimate(toLong(m.get("netFen")), toLong(m.get("commissionFen")));
                    }
                }
            } catch (Exception ignored) {
            }
        }
        List<Long> tids = binds.stream().map(BarAgentBindDO::getTenantId).distinct().toList();
        Map<Long, Long> todayNets = todayNetByTenants(tids, today);
        long netTotal = 0L;
        long commTotal = 0L;
        for (BarAgentBindDO b : binds) {
            long net = todayNets.getOrDefault(b.getTenantId(), 0L);
            if (net != 0L) {
                int rate = b.getRateBpOverride() != null ? b.getRateBpOverride() : agent.getRateBp();
                netTotal += net;
                commTotal += calcCommissionFen(net, rate);
            }
        }
        if (stringRedisTemplate != null) {
            try {
                stringRedisTemplate.opsForValue().set(cacheKey,
                        JsonUtils.toJsonString(Map.of("netFen", netTotal, "commissionFen", commTotal)),
                        Duration.ofSeconds(60));
            } catch (Exception ignored) {
            }
        }
        return new TodayEstimate(netTotal, commTotal);
    }

    private Map<Long, Long> todayNetByTenants(List<Long> tenantIds, LocalDate today) {
        if (tenantIds == null || tenantIds.isEmpty()) {
            return Map.of();
        }
        LocalDateTime fromAt = today.atTime(BIZ_DAY_CUT_HOUR, 0);
        LocalDateTime toAt = today.plusDays(1).atTime(BIZ_DAY_CUT_HOUR, 0);
        List<Map<String, Object>> stats = TenantUtils.executeIgnore(() ->
                channelTxnMapper.selectChannelGrossRefundByTenants(fromAt, toAt, tenantIds, false));
        Map<Long, Long> out = new HashMap<>();
        for (Map<String, Object> m : stats) {
            out.put(toLong(m.get("tenant_id")), toLong(m.get("gross_fen")) - toLong(m.get("refund_fen")));
        }
        return out;
    }

    private Set<Long> active3dTenantIds(List<Long> tenantIds, LocalDate today) {
        if (tenantIds == null || tenantIds.isEmpty()) {
            return Set.of();
        }
        LocalDateTime sinceAt = today.minusDays(2).atTime(BIZ_DAY_CUT_HOUR, 0);
        List<Map<String, Object>> rows = TenantUtils.executeIgnore(() ->
                channelTxnMapper.selectLastChannelPaidByTenants(sinceAt, tenantIds, false));
        Set<Long> active = new HashSet<>();
        for (Map<String, Object> m : rows) {
            active.add(toLong(m.get("tenant_id")));
        }
        return active;
    }

    private void evictTodayCache(Long agentId) {
        try {
            if (stringRedisTemplate != null && agentId != null) {
                stringRedisTemplate.delete(KEY_TODAY_CACHE + agentId + ":" + bizDateOf(LocalDateTime.now()));
            }
        } catch (Exception ignored) {
        }
    }

    private BarAgentDO requireActiveAgent(Long agentId) {
        BarAgentDO a = agentId == null ? null : agentMapper.selectById(agentId);
        if (a == null) {
            throw exception(AGENT_NOT_EXISTS);
        }
        if (!Integer.valueOf(BarAgentDO.STATUS_ACTIVE).equals(a.getStatus())) {
            throw exception(AGENT_DISABLED);
        }
        return a;
    }

    public static String maskShopName(String raw) {
        if (raw == null || raw.isBlank()) {
            return "***";
        }
        String s = raw.trim();
        int len = s.codePointCount(0, s.length());
        if (len <= 1) {
            return "*";
        }
        int firstEnd = s.offsetByCodePoints(0, 1);
        if (len == 2) {
            return s.substring(0, firstEnd) + "*";
        }
        int lastStart = s.offsetByCodePoints(0, len - 1);
        return s.substring(0, firstEnd) + (len == 3 ? "*" : "***") + s.substring(lastStart);
    }

    private String genUniqueInviteCode() {
        for (int attempt = 0; attempt < 20; attempt++) {
            StringBuilder sb = new StringBuilder(8);
            for (int i = 0; i < 8; i++) {
                sb.append(INVITE_CHARS.charAt(RNG.nextInt(INVITE_CHARS.length())));
            }
            String code = sb.toString();
            if (agentMapper.selectByInviteCode(code) == null) {
                return code;
            }
        }
        throw exception(AGENT_INVITE_INVALID);
    }

    private static String newPayoutNo() {
        byte[] bytes = new byte[10];
        RNG.nextBytes(bytes);
        return "AP" + HexFormat.of().withUpperCase().formatHex(bytes);
    }

    private static String normalizePhone(String phone) {
        String ph = phone == null ? "" : phone.replaceAll("\\s+", "");
        if (!ph.matches("^1\\d{10}$")) {
            throw exception(SMS_PHONE_INVALID);
        }
        return ph;
    }

    private static void validateRateBp(int rateBp) {
        if (rateBp < BarAgentDO.MIN_RATE_BP || rateBp > BarAgentDO.MAX_RATE_BP) {
            throw exception(AGENT_RATE_INVALID);
        }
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
        try {
            return Long.parseLong(String.valueOf(v));
        } catch (Exception e) {
            return 0L;
        }
    }

    private static AgentSummaryVO toSummary(BarAgentDO a) {
        AgentSummaryVO vo = new AgentSummaryVO();
        vo.setId(a.getId());
        vo.setName(a.getName());
        vo.setPhone(a.getPhone());
        vo.setInviteCode(a.getInviteCode());
        vo.setRateBp(a.getRateBp());
        vo.setSettleFreezeDays(a.getSettleFreezeDays());
        vo.setCarryBalanceFen(a.getCarryBalanceFen() == null ? 0L : a.getCarryBalanceFen());
        vo.setStatus(a.getStatus());
        vo.setRemark(a.getRemark());
        vo.setCreateTime(a.getCreateTime());
        return vo;
    }

    // ========== DTO / VO ==========

    @Data
    public static class CreateAgentReq {
        private String name;
        private String phone;
        private String password;
        private Integer rateBp;
        private Integer settleFreezeDays;
        private String remark;
    }

    @Data
    public static class UpdateAgentReq {
        private Long agentId;
        private String name;
        private Integer rateBp;
        private Integer settleFreezeDays;
        private String newPassword;
        private String remark;
    }

    @Data
    public static class AgentSummaryVO {
        private Long id;
        private String name;
        private String phone;
        private String inviteCode;
        private Integer rateBp;
        private Integer settleFreezeDays;
        private Long carryBalanceFen;
        private Integer status;
        private Integer shopCount;
        private String remark;
        private LocalDateTime createTime;
    }

    @Data
    public static class LoginResultVO {
        private String agentToken;
        private long expiresIn;
        private Long agentId;
        private String name;
        private String inviteCode;
        private Integer rateBp;
    }

    @Data
    public static class SettleDayResult {
        private LocalDate bizDate;
        private int createdRows;
        private int updatedRows;
        private int skippedRows;
        private long totalCommissionFen;
    }

    @Data
    public static class DashboardVO {
        private Long agentId;
        private String name;
        private String inviteCode;
        private Integer rateBp;
        private Integer settleFreezeDays;
        private Long carryBalanceFen;
        private int shopCount;
        private int activeShopCount;
        private int inactive3dShopCount;
        private LocalDate todayBizDate;
        private long todayEstimateNetFen;
        private long todayEstimateCommissionFen;
        private String currentMonth;
        private long monthNetFen;
        private long monthCommissionFen;
        private long unsettledCommissionFen;
        private long settleableCommissionFen;
        /** 已并入打款单、财务待打款金额（消除打款前余额“凭空消失”误解） */
        private long pendingPayoutFen;
        private long paidCommissionFen;
    }

    @Data
    public static class ShopRowVO {
        private String shopMaskName;
        private LocalDateTime boundAt;
        private int rateBp;
        private boolean payRouteReady;
        private boolean active3d;
        private String activityTag;
        private long monthNetFen;
        private long monthCommissionFen;
    }

    @Data
    public static class LedgerRowVO {
        private Long id;
        private LocalDate bizDate;
        private String shopMaskName;
        private Long channelGrossFen;
        private Long channelRefundFen;
        private Long channelNetFen;
        private Integer rateBp;
        private Long commissionFen;
        private Integer status;
    }

    @Data
    public static class PayoutRowVO {
        private Long id;
        private String payoutNo;
        private String settleMonth;
        private LocalDate freezeCutoffDate;
        private Long grossCommissionFen;
        private Long carryInFen;
        private Long payableFen;
        private Long carryOutFen;
        private Integer status;
        private LocalDateTime paidAt;
    }
}
