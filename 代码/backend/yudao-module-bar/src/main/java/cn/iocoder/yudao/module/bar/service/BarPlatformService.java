package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPayChannelTxnDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarShopSubDO;
import cn.iocoder.yudao.module.bar.framework.BarVisitGuard;
import cn.iocoder.yudao.module.system.dal.dataobject.tenant.TenantDO;
import cn.iocoder.yudao.module.system.service.tenant.TenantService;
import jakarta.annotation.Resource;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.PLATFORM_FREEZE_SELF_FORBIDDEN;
import static cn.iocoder.yudao.module.system.enums.ErrorCodeConstants.TENANT_NOT_EXISTS;

/**
 * 1.2.0 平台超管跨租户只读总览与门店软冻结服务（仅由 @PreAuthorize("@ss.hasRole('super_admin')") 调用）。
 * 所有汇总均走参数化批量查询，零 N+1；严禁输出密码与敏感明文。
 */
@Slf4j
@Service
public class BarPlatformService {

    @Resource
    private JdbcTemplate jdbcTemplate;
    @Resource
    private TenantService tenantService;
    @Resource
    private BarShopSettingService shopSettingService;
    @Resource
    private BarPayChannelService payChannelService;

    public PageResult<ShopOverviewVO> pageShops(int pageNo, int pageSize, String keyword, Boolean frozenFilter, boolean includeMock) {
        int safePage = Math.max(1, pageNo);
        int safeSize = Math.max(1, Math.min(200, pageSize));
        String kw = keyword == null ? "" : keyword.trim();

        StringBuilder where = new StringBuilder(" WHERE t.deleted = 0 AND t.id <> 1 ");
        List<Object> params = new ArrayList<>();
        if (!kw.isEmpty()) {
            where.append(" AND (t.name LIKE ? ESCAPE '\\\\' OR CAST(t.id AS CHAR) = ? OR u.username LIKE ? ESCAPE '\\\\' OR t.contact_name LIKE ? ESCAPE '\\\\') ");
            String escaped = kw.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
            String like = "%" + escaped + "%";
            params.add(like);
            params.add(kw);
            params.add(like);
            params.add(like);
        }
        if (frozenFilter != null) {
            if (Boolean.TRUE.equals(frozenFilter)) {
                where.append(" AND st.frozen = b'1' ");
            } else {
                where.append(" AND (st.frozen IS NULL OR st.frozen = b'0') ");
            }
        }

        String fromSql = " FROM system_tenant t "
                + " LEFT JOIN system_users u ON u.id = t.contact_user_id AND u.deleted = 0 "
                + " LEFT JOIN bar_shop_setting st ON st.tenant_id = t.id AND st.deleted = 0 ";

        Long total = jdbcTemplate.queryForObject("SELECT COUNT(*) " + fromSql + where, Long.class, params.toArray());
        if (total == null || total == 0L) {
            return new PageResult<>(List.of(), 0L);
        }

        List<Object> pageParams = new ArrayList<>(params);
        pageParams.add(safeSize);
        pageParams.add((safePage - 1) * safeSize);

        List<Map<String, Object>> baseRows = jdbcTemplate.queryForList(
                "SELECT t.id AS tenant_id, t.name AS shop_name, t.status AS tenant_status, t.contact_name, t.contact_mobile, "
                        + " t.create_time, u.username AS owner_username, u.nickname AS owner_nickname, "
                        + " CASE WHEN st.frozen = b'1' THEN 1 ELSE 0 END AS frozen, st.frozen_reason, st.frozen_at "
                        + fromSql + where
                        + " ORDER BY t.id DESC LIMIT ? OFFSET ?",
                pageParams.toArray());
        if (baseRows.isEmpty()) {
            return new PageResult<>(List.of(), total);
        }

        List<Long> tenantIds = baseRows.stream().map(r -> toLong(r.get("tenant_id"))).filter(Objects::nonNull).toList();
        String inPlaceholders = tenantIds.stream().map(x -> "?").collect(Collectors.joining(","));
        Object[] idArgs = tenantIds.toArray();

        // 1) 开通模块
        Map<Long, List<String>> modulesByTenant = new HashMap<>();
        for (Map<String, Object> r : jdbcTemplate.queryForList(
                "SELECT tenant_id, module FROM bar_shop_module WHERE deleted = 0 AND enabled = 1 AND tenant_id IN (" + inPlaceholders + ")",
                idArgs)) {
            Long tid = toLong(r.get("tenant_id"));
            String m = str(r.get("module"));
            if (tid != null && m != null) {
                modulesByTenant.computeIfAbsent(tid, k -> new ArrayList<>()).add(m);
            }
        }

        // 2) 记账手续费率
        Map<Long, Integer> feeByTenant = new HashMap<>();
        for (Map<String, Object> r : jdbcTemplate.queryForList(
                "SELECT tenant_id, fee_rate_bp FROM bar_ledger_setting WHERE deleted = 0 AND tenant_id IN (" + inPlaceholders + ")",
                idArgs)) {
            Long tid = toLong(r.get("tenant_id"));
            if (tid != null) {
                feeByTenant.put(tid, toInt(r.get("fee_rate_bp")));
            }
        }

        // 3) 商业订阅状态
        Map<Long, Map<String, Object>> subByTenant = new HashMap<>();
        for (Map<String, Object> r : jdbcTemplate.queryForList(
                "SELECT tenant_id, plan_type, status, trial_end_at, base_expire_at, ai_expire_at, monthly_threshold_fen "
                        + " FROM bar_shop_sub WHERE deleted = 0 AND tenant_id IN (" + inPlaceholders + ")",
                idArgs)) {
            Long tid = toLong(r.get("tenant_id"));
            if (tid != null) {
                subByTenant.put(tid, r);
            }
        }

        // 4) 待处理孤儿单数
        Map<Long, Long> orphanByTenant = new HashMap<>();
        List<Object> orphanArgs = new ArrayList<>();
        orphanArgs.add(BarPayChannelTxnDO.KIND_PAY);
        orphanArgs.add(BarPayChannelTxnDO.PAY_ORPHAN);
        orphanArgs.add(BarPayChannelTxnDO.ORPHAN_REFUND_DONE);
        orphanArgs.addAll(tenantIds);
        for (Map<String, Object> r : jdbcTemplate.queryForList(
                "SELECT tenant_id, COUNT(*) AS cnt FROM bar_pay_channel_txn "
                        + " WHERE deleted = 0 AND kind = ? AND status = ? AND COALESCE(orphan_refund_status, 0) <> ? "
                        + " AND tenant_id IN (" + inPlaceholders + ") GROUP BY tenant_id",
                orphanArgs.toArray())) {
            Long tid = toLong(r.get("tenant_id"));
            if (tid != null) {
                orphanByTenant.put(tid, toLongVal(r.get("cnt")));
            }
        }

        // 5) 近 7 日通道实收与防跳码占比（复用现有权威口径）
        Map<Long, BarPayChannelService.ShopChannelRatioVO> ratioByTenant = new HashMap<>();
        try {
            for (BarPayChannelService.ShopChannelRatioVO rv : payChannelService.channelRatioMonitor(7, 30, 3, null, includeMock)) {
                if (rv.getTenantId() != null) {
                    ratioByTenant.put(rv.getTenantId(), rv);
                }
            }
        } catch (Exception e) {
            log.error("[平台门店总览] 统计近7日通道占比失败，跳码预警可能失明", e);
        }

        LocalDateTime now = LocalDateTime.now();
        List<ShopOverviewVO> list = new ArrayList<>(baseRows.size());
        for (Map<String, Object> r : baseRows) {
            Long tid = toLong(r.get("tenant_id"));
            ShopOverviewVO vo = new ShopOverviewVO();
            vo.setTenantId(tid);
            vo.setShopName(str(r.get("shop_name")));
            vo.setTenantStatus(toInt(r.get("tenant_status")));
            vo.setOwnerUsername(str(r.get("owner_username")));
            vo.setOwnerNickname(str(r.get("owner_nickname")) != null ? str(r.get("owner_nickname")) : str(r.get("contact_name")));
            vo.setContactMobileMask(maskPhone(str(r.get("contact_mobile"))));
            vo.setCreateTime(toLdt(r.get("create_time")));

            List<String> mods = modulesByTenant.getOrDefault(tid, List.of());
            vo.setEnabledModules(mods);
            vo.setEnabledModuleCount(mods.size());
            vo.setFeeRateBp(feeByTenant.getOrDefault(tid, 0));

            Map<String, Object> sub = subByTenant.get(tid);
            if (sub != null) {
                vo.setSubInitialized(true);
                vo.setSubPlanType(str(sub.get("plan_type")));
                int st = toInt(sub.get("status"));
                vo.setSubStatus(st);
                LocalDateTime trialEnd = toLdt(sub.get("trial_end_at"));
                LocalDateTime baseExp = toLdt(sub.get("base_expire_at"));
                LocalDateTime aiExp = toLdt(sub.get("ai_expire_at"));
                vo.setTrialEndAt(trialEnd);
                vo.setBaseExpireAt(baseExp);
                vo.setAiExpireAt(aiExp);
                boolean inTrial = trialEnd != null && now.isBefore(trialEnd);
                boolean baseExpired = baseExp != null && !now.isBefore(baseExp);
                boolean aiActive = st == BarShopSubDO.STATUS_ACTIVE && (inTrial || (!baseExpired && aiExp != null && now.isBefore(aiExp)));
                vo.setSubInTrial(inTrial);
                vo.setAiActive(aiActive);
                vo.setSubExpireAt(inTrial ? trialEnd : (aiExp != null ? aiExp : baseExp));
                vo.setSubLabel(st == BarShopSubDO.STATUS_DISABLED ? "已停用"
                        : (inTrial ? "5天试用中" : (aiActive ? "正常生效" : "已到期")));
            } else {
                vo.setSubInitialized(false);
                vo.setSubLabel("未初始化");
            }

            BarPayChannelService.ShopChannelRatioVO rv = ratioByTenant.get(tid);
            if (rv != null) {
                vo.setLast7dChannelNetFen(rv.getChannelNetFen());
                vo.setLast7dSettledTotalFen(rv.getSettledTotalFen());
                vo.setChannelRatioPct(rv.getRatioPct());
                vo.setChannelRatioWarn(rv.isWarn());
                vo.setChannelRatioWarnReason(rv.getWarnReason());
            } else {
                vo.setLast7dChannelNetFen(0L);
                vo.setLast7dSettledTotalFen(0L);
                vo.setChannelRatioPct(0);
                vo.setChannelRatioWarn(false);
            }

            vo.setPendingOrphanCount(orphanByTenant.getOrDefault(tid, 0L));
            vo.setFrozen(isTruthy(r.get("frozen")));
            vo.setFrozenReason(str(r.get("frozen_reason")));
            vo.setFrozenAt(toLdt(r.get("frozen_at")));
            list.add(vo);
        }
        return new PageResult<>(list, total);
    }

    /** 平台软冻结 / 解冻指定门店（冻结态拦截门店业务写操作，放行只读查账与导出） */
    public ShopFreezeRespVO setShopFreeze(Long tenantId, boolean frozen, String reason) {
        if (tenantId == null || Objects.equals(tenantId, BarVisitGuard.PLATFORM_TENANT_ID)) {
            throw exception(PLATFORM_FREEZE_SELF_FORBIDDEN);
        }
        TenantDO tenant = TenantUtils.executeIgnore(() -> tenantService.getTenant(tenantId));
        if (tenant == null) {
            throw exception(TENANT_NOT_EXISTS);
        }
        Long opId = SecurityFrameworkUtils.getLoginUserId();
        TenantUtils.execute(tenantId, () -> shopSettingService.setFrozen(frozen, reason, opId));
        log.info("[平台软冻结] tenantId={} shop={} frozen={} opId={}", tenantId, tenant.getName(), frozen, opId);

        ShopFreezeRespVO resp = new ShopFreezeRespVO();
        resp.setTenantId(tenantId);
        resp.setShopName(tenant.getName());
        resp.setFrozen(frozen);
        resp.setFrozenReason(frozen ? (reason == null || reason.isBlank() ? "平台风控软冻结" : reason.trim()) : null);
        return resp;
    }

    private static String maskPhone(String p) {
        if (p == null || p.isBlank()) return "";
        String t = p.trim();
        if (t.length() < 7) return "****";
        return t.substring(0, 3) + "****" + t.substring(t.length() - 4);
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

    private static LocalDateTime toLdt(Object v) {
        if (v instanceof LocalDateTime ldt) return ldt;
        if (v instanceof Timestamp ts) return ts.toLocalDateTime();
        return null;
    }

    private static boolean isTruthy(Object val) {
        if (val == null) return false;
        if (val instanceof Boolean b) return b;
        if (val instanceof Number n) return n.intValue() != 0;
        if (val instanceof byte[] bs) return bs.length > 0 && bs[0] != 0;
        String s = String.valueOf(val).trim();
        return "1".equals(s) || "true".equalsIgnoreCase(s);
    }

    @Data
    public static class ShopOverviewVO {
        private Long tenantId;
        private String shopName;
        private Integer tenantStatus;
        private String ownerUsername;
        private String ownerNickname;
        private String contactMobileMask;
        private Integer enabledModuleCount;
        private List<String> enabledModules;
        private Integer feeRateBp;
        private Boolean subInitialized;
        private String subPlanType;
        private Integer subStatus;
        private Boolean subInTrial;
        private Boolean aiActive;
        private String subLabel;
        private LocalDateTime trialEndAt;
        private LocalDateTime baseExpireAt;
        private LocalDateTime aiExpireAt;
        private LocalDateTime subExpireAt;
        private Long last7dChannelNetFen;
        private Long last7dSettledTotalFen;
        private Integer channelRatioPct;
        private Boolean channelRatioWarn;
        private String channelRatioWarnReason;
        private Long pendingOrphanCount;
        private Boolean frozen;
        private String frozenReason;
        private LocalDateTime frozenAt;
        private LocalDateTime createTime;
    }

    @Data
    public static class ShopFreezeRespVO {
        private Long tenantId;
        private String shopName;
        private Boolean frozen;
        private String frozenReason;
    }
}
