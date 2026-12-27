package cn.iocoder.yudao.module.bar.service;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.common.enums.UserTypeEnum;
import cn.iocoder.yudao.framework.security.core.LoginUser;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.framework.web.core.util.WebFrameworkUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarMcpTokenDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarMcpTokenMapper;
import cn.iocoder.yudao.module.bar.framework.BarVisitGuard;
import cn.iocoder.yudao.module.system.service.permission.PermissionService;
import cn.iocoder.yudao.module.system.service.tenant.TenantService;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import lombok.Data;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 1.2.1 MCP 专属令牌管理与请求鉴权服务：
 * - 独立于 Admin OAuth2 Token 与渠道分润代理（bar_agent）；仅存 SHA-256 摘要，原始密钥仅在创建时返回一次；
 * - 鉴权时硬拒 visit-tenant-id、实时查库复核用户未停用且角色仍有效、强制按日配额熔断；
 * - 执行工具时通过 TenantUtils.execute(effectiveTenantId) 显式置位 ignore=false，并在 finally 彻底清理 SecurityContext。
 */
@Service
public class BarMcpAuthService {

    public static final String HEADER_MCP_TOKEN = "X-1Kb-Mcp-Token";
    public static final String TOKEN_PREFIX = "1kb_mcp_";
    private static final SecureRandom RNG = new SecureRandom();

    private static final Map<String, Integer> RISK_RANK = Map.of(
            BarMcpTokenDO.RISK_READ, 0,
            BarMcpTokenDO.RISK_MEDIUM, 1,
            BarMcpTokenDO.RISK_HIGH, 2,
            BarMcpTokenDO.RISK_CRITICAL, 3
    );

    private static final DefaultRedisScript<Long> INCR_EXPIRE_LUA = new DefaultRedisScript<>(
            "local n = redis.call('INCR', KEYS[1]) "
                    + "if n == 1 or redis.call('TTL', KEYS[1]) < 0 then redis.call('EXPIRE', KEYS[1], tonumber(ARGV[1])) end "
                    + "return n",
            Long.class);

    @Resource
    private BarMcpTokenMapper tokenMapper;
    @Resource
    private PermissionService permissionService;
    @Resource
    private TenantService tenantService;
    @Resource
    private BarPermService permService;
    @Resource
    private BarStaffOpLogService opLogService;
    @Resource
    private BarMcpWebhookService webhookService;
    @Resource
    private JdbcTemplate jdbcTemplate;
    @Resource
    private StringRedisTemplate stringRedisTemplate;

    private final Map<String, Integer> localDailyQuota = new ConcurrentHashMap<>();
    private final Map<Long, Long> lastUsedTouchAt = new ConcurrentHashMap<>();

    @Data
    public static class TokenItemVO {
        private Long id;
        private Long tenantId;
        private String name;
        private String tokenPrefix;
        private String scope;
        private String riskCap;
        private Integer dailyQuota;
        private String webhookUrl;
        private boolean hasWebhookSecret;
        private List<String> webhookEvents;
        private Integer status;
        private LocalDateTime lastUsedAt;
        private LocalDateTime expiresAt;
        private LocalDateTime createTime;
    }

    @Data
    public static class CreateTokenRespVO {
        private Long id;
        private String name;
        private String rawToken;
        private String tokenPrefix;
        private String scope;
        private String riskCap;
        private String webhookUrl;
        private String webhookSecret;
        private LocalDateTime expiresAt;
    }

    public List<TokenItemVO> listMyTokens() {
        CallerIdentity caller = requireAuthorizedManager();
        List<BarMcpTokenDO> list = TenantUtils.executeIgnore(() -> tokenMapper.selectByTenantId(caller.tenantId()));
        List<TokenItemVO> out = new ArrayList<>(list.size());
        for (BarMcpTokenDO d : list) {
            out.add(toVO(d));
        }
        return out;
    }

    public CreateTokenRespVO createToken(String name, String riskCap, Integer dailyQuota,
                                         Integer expireDays, String webhookUrl, List<String> webhookEvents) {
        CallerIdentity caller = requireAuthorizedManager();
        String cleanName = StrUtil.trimToNull(name);
        if (cleanName == null || cleanName.length() > 64) {
            throw exception(MCP_TOKEN_FORBIDDEN, "请填写 1~64 字的接入名称");
        }

        String scope = caller.platform() ? BarMcpTokenDO.SCOPE_PLATFORM : BarMcpTokenDO.SCOPE_SHOP;
        String normalizedRisk = normalizeRiskCap(riskCap, caller.platform());
        int safeQuota = dailyQuota == null ? 500 : Math.max(10, Math.min(20000, dailyQuota));
        LocalDateTime expiresAt = (expireDays != null && expireDays > 0)
                ? LocalDateTime.now().plusDays(Math.min(3650, expireDays))
                : null;

        String safeWebhookUrl = webhookService.validateAndNormalizeUrl(webhookUrl);
        String cleanEvents = webhookService.sanitizeEvents(webhookEvents);
        String webhookSecret = safeWebhookUrl != null ? generateSecret("whsec_", 24) : null;

        String rawToken = generateSecret(TOKEN_PREFIX, 32);
        String prefix = rawToken.substring(0, Math.min(18, rawToken.length())) + "...";
        String hash = BarMcpConfirmService.sha256Hex(rawToken);

        BarMcpTokenDO entity = new BarMcpTokenDO();
        entity.setTenantId(caller.tenantId());
        entity.setUserId(caller.userId());
        entity.setName(cleanName);
        entity.setTokenPrefix(prefix);
        entity.setTokenHash(hash);
        entity.setScope(scope);
        entity.setRiskCap(normalizedRisk);
        entity.setDailyQuota(safeQuota);
        entity.setWebhookUrl(safeWebhookUrl);
        entity.setWebhookSecret(webhookSecret);
        entity.setWebhookEvents(cleanEvents);
        entity.setStatus(BarMcpTokenDO.STATUS_ACTIVE);
        entity.setExpiresAt(expiresAt);

        TenantUtils.executeIgnore(() -> tokenMapper.insert(entity));
        opLogService.record("MCP_TOKEN_CREATE", entity.getId(),
                "签发 MCP 密钥「" + cleanName + "」(" + scope + "/" + normalizedRisk + ")");

        CreateTokenRespVO resp = new CreateTokenRespVO();
        resp.setId(entity.getId());
        resp.setName(cleanName);
        resp.setRawToken(rawToken);
        resp.setTokenPrefix(prefix);
        resp.setScope(scope);
        resp.setRiskCap(normalizedRisk);
        resp.setWebhookUrl(safeWebhookUrl);
        resp.setWebhookSecret(webhookSecret);
        resp.setExpiresAt(expiresAt);
        return resp;
    }

    public void revokeToken(Long tokenId) {
        CallerIdentity caller = requireAuthorizedManager();
        BarMcpTokenDO existing = requireOwnedToken(tokenId, caller.tenantId());
        BarMcpTokenDO upd = new BarMcpTokenDO();
        upd.setId(existing.getId());
        upd.setStatus(BarMcpTokenDO.STATUS_REVOKED);
        TenantUtils.executeIgnore(() -> tokenMapper.updateById(upd));
        opLogService.record("MCP_TOKEN_REVOKE", existing.getId(),
                "吊销 MCP 密钥「" + existing.getName() + "」");
    }

    public Map<String, Object> updateWebhook(Long tokenId, String webhookUrl, List<String> webhookEvents, boolean rotateSecret) {
        CallerIdentity caller = requireAuthorizedManager();
        BarMcpTokenDO existing = requireOwnedToken(tokenId, caller.tenantId());
        String safeUrl = webhookService.validateAndNormalizeUrl(webhookUrl);
        String cleanEvents = webhookService.sanitizeEvents(webhookEvents);

        String newSecret = null;
        BarMcpTokenDO upd = new BarMcpTokenDO();
        upd.setId(existing.getId());
        upd.setWebhookUrl(safeUrl == null ? "" : safeUrl);
        upd.setWebhookEvents(cleanEvents);
        if (safeUrl == null) {
            upd.setWebhookSecret("");
        } else if (rotateSecret || StrUtil.isBlank(existing.getWebhookSecret())) {
            newSecret = generateSecret("whsec_", 24);
            upd.setWebhookSecret(newSecret);
        }
        TenantUtils.executeIgnore(() -> tokenMapper.updateById(upd));
        opLogService.record("MCP_WEBHOOK_SAVE", existing.getId(),
                "更新 MCP「" + existing.getName() + "」主动推送配置");

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("id", existing.getId());
        res.put("webhookUrl", safeUrl);
        res.put("webhookEvents", StrUtil.isBlank(cleanEvents) ? List.of() : Arrays.asList(cleanEvents.split(",")));
        if (newSecret != null) {
            res.put("webhookSecret", newSecret);
        }
        return res;
    }

    public Map<String, Object> testWebhook(Long tokenId) {
        CallerIdentity caller = requireAuthorizedManager();
        BarMcpTokenDO existing = requireOwnedToken(tokenId, caller.tenantId());
        return webhookService.sendTestPing(existing);
    }

    /**
     * 校验外部 MCP 请求并实时复核用户状态、角色与单日配额。
     */
    public BarMcpTokenDO authenticateRequest(HttpServletRequest request) {
        // 严禁任何 MCP 请求夹带 visit-tenant-id 巡检头
        if (request != null && (WebFrameworkUtils.getVisitTenantId(request) != null
                || StrUtil.isNotBlank(request.getHeader("visit-tenant-id")))) {
            throw exception(MCP_TOKEN_FORBIDDEN, "MCP 网关禁止携带 visit-tenant-id 请求头");
        }
        String rawToken = extractToken(request);
        if (rawToken == null || !rawToken.startsWith(TOKEN_PREFIX)) {
            throw exception(MCP_TOKEN_INVALID);
        }
        String hash = BarMcpConfirmService.sha256Hex(rawToken);
        BarMcpTokenDO token = TenantUtils.executeIgnore(() -> tokenMapper.selectByTokenHash(hash));
        if (token == null || !Integer.valueOf(BarMcpTokenDO.STATUS_ACTIVE).equals(token.getStatus())) {
            throw exception(MCP_TOKEN_INVALID);
        }
        if (token.getExpiresAt() != null && token.getExpiresAt().isBefore(LocalDateTime.now())) {
            throw exception(MCP_TOKEN_INVALID);
        }

        // 实时查库复核绑定账号未停用、未删除、归属租户有效且角色未降级
        verifyLiveOwnerAndRole(token);

        // 重置外层租户上下文为令牌真实归属租户（防止外部伪造 tenant-id 头污染外层访问日志）
        TenantContextHolder.setTenantId(token.getTenantId());
        TenantContextHolder.setIgnore(false);

        // 单日调用配额熔断
        enforceDailyQuota(token);

        // 节流更新最近调用时间（每 60 秒最多写一次，避免高频行锁）
        touchLastUsedAsync(token.getId());
        return token;
    }

    public boolean isRiskAllowed(String tokenRiskCap, String toolRisk) {
        int cap = RISK_RANK.getOrDefault(StrUtil.nullToEmpty(tokenRiskCap).toLowerCase(Locale.ROOT), 0);
        int req = RISK_RANK.getOrDefault(StrUtil.nullToEmpty(toolRisk).toLowerCase(Locale.ROOT), 99);
        return cap >= req;
    }

    /**
     * 在显式绑定租户（ignore=false）与独立 LoginUser 上下文中执行工具调用，finally 彻底清理。
     * - platformShopReadOnly = true 仅限已实时复核 super_admin 的平台令牌调用「单店只读」工具时开启，
     *   此时置 visitTenantId = targetTenant，使 BarPermService.current() 精确返回只读巡检视角。
     */
    public <T> T executeAsToken(BarMcpTokenDO token, Long effectiveTenantId,
                                boolean platformShopReadOnly, Callable<T> action) {
        long targetTenant = effectiveTenantId != null ? effectiveTenantId : token.getTenantId();
        LoginUser loginUser = new LoginUser();
        loginUser.setId(token.getUserId());
        loginUser.setUserType(UserTypeEnum.ADMIN.getValue());
        loginUser.setTenantId(token.getTenantId());
        loginUser.setVisitTenantId(
                platformShopReadOnly && BarMcpTokenDO.SCOPE_PLATFORM.equals(token.getScope()) && targetTenant > BarVisitGuard.PLATFORM_TENANT_ID
                        ? targetTenant
                        : null);

        try {
            HttpServletRequest curReq = null;
            RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
            if (attrs instanceof ServletRequestAttributes sra) {
                curReq = sra.getRequest();
            }
            if (curReq != null) {
                SecurityFrameworkUtils.setLoginUser(loginUser, curReq);
            } else {
                SecurityContextHolder.getContext().setAuthentication(
                        new UsernamePasswordAuthenticationToken(loginUser, null, Collections.emptyList()));
            }
            return TenantUtils.execute(targetTenant, () -> {
                try {
                    return action.call();
                } catch (RuntimeException re) {
                    throw re;
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    /** 供主动 Webhook 投递前复用实时账号/角色/租户有效性校验（异常转 false） */
    public boolean isTokenLiveAndAuthorized(BarMcpTokenDO token) {
        if (token == null || !Integer.valueOf(BarMcpTokenDO.STATUS_ACTIVE).equals(token.getStatus())) {
            return false;
        }
        if (token.getExpiresAt() != null && token.getExpiresAt().isBefore(LocalDateTime.now())) {
            return false;
        }
        try {
            verifyLiveOwnerAndRole(token);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private void verifyLiveOwnerAndRole(BarMcpTokenDO token) {
        if (token.getTenantId() != null && token.getTenantId() > BarVisitGuard.PLATFORM_TENANT_ID) {
            // P1-2：补齐被 TenantSecurityWebFilter 豁免的租户禁用/过期/软删校验
            tenantService.validTenant(token.getTenantId());
        }
        List<Map<String, Object>> users = jdbcTemplate.queryForList(
                "SELECT id, status, tenant_id FROM system_users WHERE id = ? AND deleted = 0 LIMIT 1",
                token.getUserId());
        if (users.isEmpty()) {
            throw exception(MCP_TOKEN_INVALID);
        }
        Map<String, Object> u = users.get(0);
        Number statusNum = (Number) u.get("status");
        Number userTenantNum = (Number) u.get("tenant_id");
        if (statusNum == null || statusNum.intValue() != 0
                || userTenantNum == null || !Objects.equals(userTenantNum.longValue(), token.getTenantId())) {
            throw exception(MCP_TOKEN_INVALID);
        }

        if (BarMcpTokenDO.SCOPE_PLATFORM.equals(token.getScope())) {
            if (!Objects.equals(token.getTenantId(), BarVisitGuard.PLATFORM_TENANT_ID)) {
                throw exception(MCP_TOKEN_INVALID);
            }
            boolean isSuper = Boolean.TRUE.equals(TenantUtils.execute(BarVisitGuard.PLATFORM_TENANT_ID,
                    () -> permissionService.hasAnyRoles(token.getUserId(), "super_admin")));
            if (!isSuper) {
                throw exception(MCP_TOKEN_FORBIDDEN, "绑定账号已不再具备平台超管角色");
            }
        } else {
            if (token.getTenantId() == null || token.getTenantId() <= BarVisitGuard.PLATFORM_TENANT_ID) {
                throw exception(MCP_TOKEN_INVALID);
            }
            boolean isOwner = Boolean.TRUE.equals(TenantUtils.execute(token.getTenantId(),
                    () -> permService.isOwner(token.getUserId())));
            if (!isOwner) {
                throw exception(MCP_TOKEN_FORBIDDEN, "绑定账号已不再具备门店店主权限");
            }
        }
    }

    private void enforceDailyQuota(BarMcpTokenDO token) {
        int cap = token.getDailyQuota() == null ? 500 : token.getDailyQuota();
        if (cap <= 0) {
            return;
        }
        String key = "bar:mcp:quota:" + token.getId() + ":" + LocalDate.now();
        if (stringRedisTemplate != null) {
            try {
                Long n = stringRedisTemplate.execute(INCR_EXPIRE_LUA, List.of(key), String.valueOf(26 * 3600));
                if (n != null && n > cap) {
                    throw exception(MCP_QUOTA_EXCEEDED);
                }
                return;
            } catch (cn.iocoder.yudao.framework.common.exception.ServiceException se) {
                throw se;
            } catch (Exception ignored) {
            }
        }
        if (localDailyQuota.size() > 2048) {
            localDailyQuota.clear();
        }
        int cur = localDailyQuota.merge(key, 1, Integer::sum);
        if (cur > cap) {
            throw exception(MCP_QUOTA_EXCEEDED);
        }
    }

    private void touchLastUsedAsync(Long tokenId) {
        long now = System.currentTimeMillis();
        Long prev = lastUsedTouchAt.get(tokenId);
        if (prev != null && now - prev < 60_000L) {
            return;
        }
        lastUsedTouchAt.put(tokenId, now);
        try {
            BarMcpTokenDO upd = new BarMcpTokenDO();
            upd.setId(tokenId);
            upd.setLastUsedAt(LocalDateTime.now());
            TenantUtils.executeIgnore(() -> tokenMapper.updateById(upd));
        } catch (Exception ignored) {
        }
    }

    private record CallerIdentity(long userId, long tenantId, boolean platform) {}

    private CallerIdentity requireAuthorizedManager() {
        LoginUser loginUser = SecurityFrameworkUtils.getLoginUser();
        Long tenantId = TenantContextHolder.getTenantId();
        if (loginUser == null || loginUser.getId() == null) {
            throw exception(MCP_TOKEN_INVALID);
        }
        if (loginUser.getVisitTenantId() != null) {
            throw exception(MCP_TOKEN_FORBIDDEN, "只读巡检模式不可管理 MCP 接入密钥");
        }
        long userTenant = loginUser.getTenantId() != null ? loginUser.getTenantId() : (tenantId != null ? tenantId : 0L);
        if (userTenant == BarVisitGuard.PLATFORM_TENANT_ID) {
            if (!permissionService.hasAnyRoles(loginUser.getId(), "super_admin")) {
                throw exception(MCP_TOKEN_FORBIDDEN, "仅平台超级管理员可管理平台级 MCP 密钥");
            }
            return new CallerIdentity(loginUser.getId(), BarVisitGuard.PLATFORM_TENANT_ID, true);
        }
        if (userTenant <= BarVisitGuard.PLATFORM_TENANT_ID) {
            throw exception(MCP_TOKEN_FORBIDDEN, "无效租户上下文");
        }
        if (!permService.isOwner(loginUser.getId())) {
            throw exception(MCP_TOKEN_FORBIDDEN, "仅门店店主可管理本店 MCP 接入密钥");
        }
        return new CallerIdentity(loginUser.getId(), userTenant, false);
    }

    private BarMcpTokenDO requireOwnedToken(Long tokenId, long tenantId) {
        if (tokenId == null || tokenId <= 0) {
            throw exception(MCP_TOKEN_NOT_EXISTS);
        }
        BarMcpTokenDO entity = TenantUtils.executeIgnore(() -> tokenMapper.selectById(tokenId));
        if (entity == null || !Objects.equals(entity.getTenantId(), tenantId)) {
            throw exception(MCP_TOKEN_NOT_EXISTS);
        }
        return entity;
    }

    private String normalizeRiskCap(String riskCap, boolean isPlatform) {
        if (!isPlatform) {
            return BarMcpTokenDO.RISK_READ;
        }
        String r = StrUtil.blankToDefault(riskCap, BarMcpTokenDO.RISK_READ).trim().toLowerCase(Locale.ROOT);
        if (!RISK_RANK.containsKey(r)) {
            return BarMcpTokenDO.RISK_READ;
        }
        return r;
    }

    private String extractToken(HttpServletRequest request) {
        if (request == null) {
            return null;
        }
        String direct = StrUtil.trimToNull(request.getHeader(HEADER_MCP_TOKEN));
        if (direct != null) {
            return direct;
        }
        String auth = StrUtil.trimToNull(request.getHeader("Authorization"));
        if (auth != null && auth.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return StrUtil.trimToNull(auth.substring(7));
        }
        return null;
    }

    private static String generateSecret(String prefix, int randomBytes) {
        byte[] bytes = new byte[randomBytes];
        RNG.nextBytes(bytes);
        return prefix + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static TokenItemVO toVO(BarMcpTokenDO d) {
        TokenItemVO vo = new TokenItemVO();
        vo.setId(d.getId());
        vo.setTenantId(d.getTenantId());
        vo.setName(d.getName());
        vo.setTokenPrefix(d.getTokenPrefix());
        vo.setScope(d.getScope());
        vo.setRiskCap(d.getRiskCap());
        vo.setDailyQuota(d.getDailyQuota());
        vo.setWebhookUrl(StrUtil.trimToNull(d.getWebhookUrl()));
        vo.setHasWebhookSecret(StrUtil.isNotBlank(d.getWebhookSecret()));
        vo.setWebhookEvents(StrUtil.isBlank(d.getWebhookEvents())
                ? List.of() : Arrays.asList(d.getWebhookEvents().split(",")));
        vo.setStatus(d.getStatus());
        vo.setLastUsedAt(d.getLastUsedAt());
        vo.setExpiresAt(d.getExpiresAt());
        vo.setCreateTime(d.getCreateTime());
        return vo;
    }
}
