package cn.iocoder.yudao.module.bar.framework;

import cn.iocoder.yudao.framework.security.core.LoginUser;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.system.service.permission.PermissionService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.util.UrlPathHelper;

import java.util.List;
import java.util.Map;
import java.util.Objects;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.PASSWORD_MUST_CHANGE;

/**
 * 1.3.1 安全热修（Opus P1-1 + L3 双红队加固）：后端强制改密守卫。
 * - 当非平台、非店主（tenant_admin）登录账号在所属门店的 bar_staff.must_change_pwd = 1 时，
 *   硬拦截除「改密 / 查本人身份 / 刷新凭证 / 登出 / 精确公开入口」外的一切业务读写接口（含 onboarding AI/建档与 agent 内部接口）；
 * - 排在 ApiAccessLogInterceptor（order=0）之后（order=1），确保被拦截请求的 @ApiAccessLog(sanitizeKeys) 脱敏注解依然生效；
 * - 严防路径穿越（.. / ; / \ / //）绕过白名单。
 */
public class BarMustChangePwdGuard implements HandlerInterceptor {

    private static final List<String> EXEMPT_EXACT_PATHS = List.of(
            "/admin-api/bar/auth/password",
            "/admin-api/bar/auth/login",
            "/admin-api/bar/auth/sms-login-send",
            "/admin-api/bar/auth/sms-login",
            "/admin-api/bar/auth/wx-phone-login",
            "/admin-api/bar/auth/shop-lookup",
            "/admin-api/bar/auth/staff-register-sms",
            "/admin-api/bar/auth/staff-register",
            "/admin-api/bar/auth/unlock-sms-send",
            "/admin-api/bar/auth/unlock-by-sms",
            "/admin-api/bar/onboarding/sms-send",
            "/admin-api/bar/onboarding/register",
            "/admin-api/bar/agent/login",
            "/admin-api/bar/agent/sms-send",
            "/admin-api/bar/shop/me",
            "/admin-api/bar/photo/view",
            "/admin-api/bar/mcp",
            "/admin-api/system/auth/logout",
            "/admin-api/system/auth/refresh-token",
            "/admin-api/system/auth/get-permission-info"
    );

    private static final List<String> EXEMPT_PATTERNS = List.of(
            "/admin-api/bar/guest/**",
            "/admin-api/bar/pay/notify/**"
    );

    private static final AntPathMatcher MATCHER = new AntPathMatcher();

    private final JdbcTemplate jdbcTemplate;
    private final PermissionService permissionService;

    public BarMustChangePwdGuard(JdbcTemplate jdbcTemplate, PermissionService permissionService) {
        this.jdbcTemplate = jdbcTemplate;
        this.permissionService = permissionService;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        LoginUser user = SecurityFrameworkUtils.getLoginUser();
        if (user == null || user.getId() == null) {
            return true;
        }
        Long tenantId = user.getTenantId();
        if (tenantId == null || Objects.equals(tenantId, BarVisitGuard.PLATFORM_TENANT_ID)) {
            return true;
        }
        String path = UrlPathHelper.defaultInstance.getPathWithinApplication(request);
        boolean suspiciousPath = path == null || path.contains("..") || path.contains(";")
                || path.contains("\\") || path.contains("//");
        if (!suspiciousPath && isExemptPath(path)) {
            return true;
        }
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT must_change_pwd FROM bar_staff WHERE tenant_id = ? AND user_id = ? AND deleted = 0 LIMIT 1",
                tenantId, user.getId());
        if (!rows.isEmpty() && isTruthy(rows.get(0).get("must_change_pwd"))) {
            // 与 BarShopController.me 与 BarAuthController.login 保持严格一致：店主(tenant_admin)与平台超管豁免
            if (permissionService != null
                    && permissionService.hasAnyRoles(user.getId(), "tenant_admin", "super_admin")) {
                return true;
            }
            throw exception(PASSWORD_MUST_CHANGE);
        }
        return true;
    }

    private static boolean isExemptPath(String rawPath) {
        String p = rawPath.length() > 1 && rawPath.endsWith("/")
                ? rawPath.substring(0, rawPath.length() - 1) : rawPath;
        if (EXEMPT_EXACT_PATHS.contains(p)) {
            return true;
        }
        return EXEMPT_PATTERNS.stream().anyMatch(pattern -> MATCHER.match(pattern, p));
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
