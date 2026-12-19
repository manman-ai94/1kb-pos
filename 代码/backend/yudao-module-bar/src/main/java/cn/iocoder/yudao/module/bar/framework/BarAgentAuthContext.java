package cn.iocoder.yudao.module.bar.framework;

import cn.iocoder.yudao.framework.common.exception.enums.GlobalErrorCodeConstants;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;

/**
 * 1.0.0 Batch 3（6A）：代理商独立鉴权上下文（ThreadLocal）。
 * 与 Spring Security Admin LoginUser 及 TenantContextHolder 完全物理隔离，
 * 代理请求绝不写入 SecurityFrameworkUtils，杜绝以任何方式越权访问门店或平台后台接口。
 */
public final class BarAgentAuthContext {

    public record Principal(Long agentId, String token) {}

    private static final ThreadLocal<Principal> HOLDER = new ThreadLocal<>();

    private BarAgentAuthContext() {}

    public static void set(Long agentId, String token) {
        HOLDER.set(new Principal(agentId, token));
    }

    public static Long getAgentId() {
        Principal p = HOLDER.get();
        return p == null ? null : p.agentId();
    }

    public static String getToken() {
        Principal p = HOLDER.get();
        return p == null ? null : p.token();
    }

    public static Long requireAgentId() {
        Long id = getAgentId();
        if (id == null) {
            throw exception(GlobalErrorCodeConstants.UNAUTHORIZED);
        }
        return id;
    }

    public static void clear() {
        HOLDER.remove();
    }
}
