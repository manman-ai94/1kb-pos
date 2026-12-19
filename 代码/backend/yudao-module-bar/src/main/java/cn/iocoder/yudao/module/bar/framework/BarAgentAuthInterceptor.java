package cn.iocoder.yudao.module.bar.framework;

import cn.iocoder.yudao.framework.common.exception.enums.GlobalErrorCodeConstants;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarAgentDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarAgentMapper;
import cn.iocoder.yudao.module.bar.service.BarAgentTokenStore;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.servlet.HandlerInterceptor;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;

/**
 * 1.0.0 Batch 3 加固（Helium P1-3）：代理手机端专用独立鉴权拦截器。
 * 实时核验状态未停用 + tokenVersion 与数据库完全匹配，确保停用或改密瞬时踢下线，且绝不写入 Spring Security LoginUser。
 */
public class BarAgentAuthInterceptor implements HandlerInterceptor {

    public static final String HEADER_AGENT_TOKEN = "X-Agent-Token";

    private final BarAgentTokenStore tokenStore;
    private final BarAgentMapper agentMapper;

    public BarAgentAuthInterceptor(BarAgentTokenStore tokenStore, BarAgentMapper agentMapper) {
        this.tokenStore = tokenStore;
        this.agentMapper = agentMapper;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if ("OPTIONS".equals(request.getMethod())) {
            return true;
        }
        String token = request.getHeader(HEADER_AGENT_TOKEN);
        BarAgentTokenStore.TokenPayload payload = tokenStore.resolve(token);
        if (payload == null || payload.agentId() == null) {
            throw exception(GlobalErrorCodeConstants.UNAUTHORIZED);
        }
        BarAgentDO agent = agentMapper.selectById(payload.agentId());
        int dbVer = agent == null || agent.getTokenVersion() == null ? 1 : agent.getTokenVersion();
        if (agent == null
                || !Integer.valueOf(BarAgentDO.STATUS_ACTIVE).equals(agent.getStatus())
                || payload.tokenVersion() != dbVer) {
            tokenStore.revokeOne(token);
            throw exception(GlobalErrorCodeConstants.UNAUTHORIZED);
        }
        BarAgentAuthContext.set(payload.agentId(), token.trim());
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
        BarAgentAuthContext.clear();
    }
}
