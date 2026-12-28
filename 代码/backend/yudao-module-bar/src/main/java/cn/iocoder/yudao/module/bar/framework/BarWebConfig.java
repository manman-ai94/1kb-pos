package cn.iocoder.yudao.module.bar.framework;

import cn.iocoder.yudao.framework.tenant.config.TenantProperties;
import cn.iocoder.yudao.framework.common.enums.WebFilterOrderEnum;
import cn.iocoder.yudao.module.bar.dal.mysql.BarAgentMapper;
import cn.iocoder.yudao.module.bar.service.BarAgentTokenStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.ACCOUNT_IMPORT_OFF;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.ACCOUNT_REGISTER_OFF;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.SMS_AUTH_OFF;

/**
 * 把酒吧自己的拦截器挂上：
 * - BarBaseApiGuard：挂在底座绕开我们规矩的接口上，进来的一律报错：导入用户；自助注册；短信登录、发短信验证码、短信找回密码
 *   （后两样收尾时加，见 BarBaseApiGuard）。三样各报各的错。
 * - BarVisitGuard：挂在所有 /admin-api/** 上，平台进店时只能看店铺后台（改的一律拦，看的只放酒吧自己的接口和底座外壳那几条）。
 *   跳过 yudao.tenant.ignore-visit-urls 里那几条（登录、个人资料）：底座在那几条上本来就不切店，
 *   平台登录、退出、续期凭证、取自己的菜单、改自己的资料不能被拦。
 * - BarPlatformApiGuard（收尾时加）：店铺、套餐、菜单、底座基础设施这些全平台共用的接口，店里的账号一律不能调。
 *   排在 BarVisitGuard 后面：平台进店的先由 BarVisitGuard 管。
 * - BarPayNotifyGuard（0.6.9，是个过滤器不是拦截器）：支付通道到账通知入口门口的限流和请求体大小上限，见下面 barPayNotifyGuard。
 * 都排在最前面（比底座的进店拦截器先跑）：平台进店的、拿别家店的店铺编号来的，都先在这里报我们自己的错。
 * 一样的先后（order 相同）按这里挂的顺序跑。
 */
@Configuration
public class BarWebConfig implements WebMvcConfigurer {

    /** 底座关掉多租户时没有这一项（我们一直开着），没有就不跳过 */
    @Autowired(required = false)
    private TenantProperties tenantProperties;
    @Autowired
    private BarAgentTokenStore agentTokenStore;
    @Autowired
    private BarAgentMapper agentMapper;
    @Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;
    @Autowired
    private cn.iocoder.yudao.module.system.service.permission.PermissionService permissionService;

    /**
     * 0.6.9 支付通道到账通知入口门口的限流和请求体大小上限（BarPayNotifyGuard）：只挂在 /admin-api/bar/pay/notify/* 上，
     * 排在底座"把请求体读进内存"的过滤器（REQUEST_BODY_CACHE_FILTER）前一位，也就在登录那一套前面。
     * 一分钟最多几次读环境变量 BARPOS_PAY_NOTIFY_RATE_PER_MIN（默认 120，0 是不限）
     */
    @Bean
    public FilterRegistrationBean<BarPayNotifyGuard> barPayNotifyGuard(
            StringRedisTemplate stringRedisTemplate,
            @Value("${BARPOS_PAY_NOTIFY_RATE_PER_MIN:" + BarPayNotifyGuard.DEFAULT_PER_MIN + "}") int perMin) {
        FilterRegistrationBean<BarPayNotifyGuard> bean = new FilterRegistrationBean<>(new BarPayNotifyGuard(stringRedisTemplate, perMin));
        bean.addUrlPatterns("/admin-api/bar/pay/notify/*");
        bean.setOrder(WebFilterOrderEnum.REQUEST_BODY_CACHE_FILTER - 1);
        bean.setName("barPayNotifyGuard");
        return bean;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new BarBaseApiGuard(ACCOUNT_IMPORT_OFF))
                .addPathPatterns("/admin-api/system/user/import")
                .order(Ordered.HIGHEST_PRECEDENCE);
        registry.addInterceptor(new BarBaseApiGuard(ACCOUNT_REGISTER_OFF))
                .addPathPatterns("/admin-api/system/auth/register")
                .order(Ordered.HIGHEST_PRECEDENCE);
        registry.addInterceptor(new BarBaseApiGuard(SMS_AUTH_OFF))
                .addPathPatterns("/admin-api/system/auth/send-sms-code", "/admin-api/system/auth/sms-login",
                        "/admin-api/system/auth/reset-password")
                .order(Ordered.HIGHEST_PRECEDENCE);
        String[] skip = tenantProperties == null ? new String[0]
                : tenantProperties.getIgnoreVisitUrls().toArray(new String[0]);
        registry.addInterceptor(new BarVisitGuard())
                .addPathPatterns("/admin-api/**")
                .excludePathPatterns(skip)
                .order(Ordered.HIGHEST_PRECEDENCE);
        registry.addInterceptor(new BarPlatformApiGuard())
                .addPathPatterns("/admin-api/system/tenant/**", "/admin-api/system/tenant-package/**",
                        "/admin-api/system/menu/**", "/admin-api/infra/**",
                        "/admin-api/bar/platform/**",
                        "/admin-api/bar/agent/platform/**",
                        "/admin-api/bar/kyc/platform/**",
                        "/admin-api/bar/pay/platform/**",
                        "/admin-api/bar/sub/platform/**",
                        "/admin-api/bar/printer/platform/**",
                        "/admin-api/bar/module/shop-list",
                        "/admin-api/bar/module/set",
                        "/admin-api/bar/ledger/fee-set")
                .order(Ordered.HIGHEST_PRECEDENCE);
        // 1.0.0 Batch 3（6A）：代理商独立鉴权拦截器（物理隔离于 Admin OAuth2 Token 与多租户上下文）
        registry.addInterceptor(new BarAgentAuthInterceptor(agentTokenStore, agentMapper))
                .addPathPatterns("/admin-api/bar/agent/**")
                .excludePathPatterns("/admin-api/bar/agent/login",
                        "/admin-api/bar/agent/sms-send",
                        "/admin-api/bar/agent/platform/**")
                .order(Ordered.HIGHEST_PRECEDENCE + 1);
        // 1.2.0 门店软冻结写保护守卫（冻结态拦截业务写操作，放行只读查账与导出）
        registry.addInterceptor(new BarShopFreezeGuard(jdbcTemplate))
                .addPathPatterns("/admin-api/bar/**")
                .order(Ordered.HIGHEST_PRECEDENCE + 2);
        // 1.3.1 安全热修（Opus P1-1 + L3 双审加固）：排在 ApiAccessLogInterceptor(order=0) 后，保脱敏同时硬阻断未改密会话
        registry.addInterceptor(new BarMustChangePwdGuard(jdbcTemplate, permissionService))
                .addPathPatterns("/admin-api/**")
                .order(1);
    }

}
