package cn.iocoder.yudao.module.bar.framework;

import cn.iocoder.yudao.framework.tenant.config.TenantProperties;
import org.springframework.beans.factory.annotation.Autowired;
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
 * 都排在最前面（比底座的进店拦截器先跑）：平台进店的、拿别家店的店铺编号来的，都先在这里报我们自己的错。
 * 一样的先后（order 相同）按这里挂的顺序跑。
 */
@Configuration
public class BarWebConfig implements WebMvcConfigurer {

    /** 底座关掉多租户时没有这一项（我们一直开着），没有就不跳过 */
    @Autowired(required = false)
    private TenantProperties tenantProperties;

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
                        "/admin-api/system/menu/**", "/admin-api/infra/**")
                .order(Ordered.HIGHEST_PRECEDENCE);
    }

}
