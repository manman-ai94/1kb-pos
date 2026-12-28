package cn.iocoder.yudao.module.bar.framework;

import cn.iocoder.yudao.framework.security.core.LoginUser;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.util.UrlPathHelper;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.SHOP_FROZEN;

/**
 * 1.2.0 门店软冻结写保护守卫：
 * - 门店被平台软冻结（bar_shop_setting.frozen = 1）时，拦截该门店的一切业务写操作（POST/PUT/DELETE/PATCH）；
 * - 完整放行只读查账与导出（GET/HEAD/OPTIONS）、账号登录/短信解锁/改密、只读 AI 问数、支付回调通知及平台管理接口。
 */
public class BarShopFreezeGuard implements HandlerInterceptor {

    private static final Set<String> READ_METHODS = Set.of("GET", "HEAD", "OPTIONS");

    private static final List<String> EXEMPT_PATHS = List.of(
            "/admin-api/bar/auth/**",
            "/admin-api/bar/pay/notify/**",
            "/admin-api/bar/ai/ask",
            "/admin-api/bar/platform/**",
            "/admin-api/bar/kyc/platform/**",
            "/admin-api/bar/pay/platform/**",
            "/admin-api/bar/sub/platform/**",
            "/admin-api/bar/printer/platform/**",
            "/admin-api/bar/agent/**",
            "/admin-api/bar/module/**",
            "/admin-api/bar/ledger/fee-set",
            "/admin-api/bar/mcp",
            "/admin-api/bar/mcp/tokens/revoke",
            "/admin-api/bar/onboarding/sms-send",
            "/admin-api/bar/onboarding/register"
    );

    private static final AntPathMatcher MATCHER = new AntPathMatcher();

    private final JdbcTemplate jdbcTemplate;

    public BarShopFreezeGuard(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (READ_METHODS.contains(request.getMethod())) {
            return true;
        }
        String path = UrlPathHelper.defaultInstance.getPathWithinApplication(request);
        String rawUri = request.getRequestURI();
        // 纵深防御：同时校验解码路径与原始 URI，拒绝含 .. / ; / \ / // 的异常路径绕过白名单匹配
        boolean suspiciousPath = path == null || path.contains("..") || path.contains(";") || path.contains("\\") || path.contains("//")
                || (rawUri != null && (rawUri.contains("..") || rawUri.contains(";") || rawUri.contains("\\") || rawUri.contains("//")));
        if (!suspiciousPath && EXEMPT_PATHS.stream().anyMatch(p -> MATCHER.match(p, path))) {
            return true;
        }
        LoginUser user = SecurityFrameworkUtils.getLoginUser();
        if (user == null) {
            return true;
        }
        // 平台管理员自身租户不拦截（若带 visit-tenant-id 进店，已由前置 BarVisitGuard 拦写）
        if (Objects.equals(user.getTenantId(), BarVisitGuard.PLATFORM_TENANT_ID)) {
            return true;
        }
        Long tenantId = TenantContextHolder.getTenantId();
        if (tenantId == null || tenantId <= BarVisitGuard.PLATFORM_TENANT_ID) {
            tenantId = user.getTenantId();
        }
        if (tenantId == null || tenantId <= BarVisitGuard.PLATFORM_TENANT_ID) {
            return true;
        }
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT frozen, frozen_reason FROM bar_shop_setting WHERE tenant_id = ? AND deleted = 0 LIMIT 1",
                tenantId);
        if (!rows.isEmpty() && isTruthy(rows.get(0).get("frozen"))) {
            Object reasonObj = rows.get(0).get("frozen_reason");
            String reason = reasonObj == null || String.valueOf(reasonObj).isBlank()
                    ? "平台风控软冻结" : String.valueOf(reasonObj).trim();
            throw exception(SHOP_FROZEN, reason);
        }
        return true;
    }

    private static boolean isTruthy(Object val) {
        if (val == null) return false;
        if (val instanceof Boolean b) return b;
        if (val instanceof Number n) return n.intValue() != 0;
        if (val instanceof byte[] bs) return bs.length > 0 && bs[0] != 0;
        String s = String.valueOf(val).trim();
        return "1".equals(s) || "true".equalsIgnoreCase(s);
    }

}
