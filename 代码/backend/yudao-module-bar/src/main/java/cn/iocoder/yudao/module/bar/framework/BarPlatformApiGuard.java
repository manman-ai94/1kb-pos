package cn.iocoder.yudao.module.bar.framework;

import cn.iocoder.yudao.framework.common.exception.enums.GlobalErrorCodeConstants;
import cn.iocoder.yudao.framework.security.core.LoginUser;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.util.UrlPathHelper;

import java.util.List;
import java.util.Objects;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.PLATFORM_API_ONLY;

/**
 * 全平台共用的底座接口只给平台用（收尾时加）：店铺、套餐、菜单（/admin-api/system/tenant/**、tenant-package/**、menu/**），
 * 还有底座的基础设施（/admin-api/infra/**：系统参数、文件存储配置、数据源、定时任务、代码生成、缓存监控……）。
 *
 * 为什么要这一道：原来建店用的套餐是底座演示数据自带的"普通套餐"，里面有店铺管理、套餐、菜单、文件存储配置这些权限，
 * 建店时底座把套餐里的权限全给了店主。底座的这些接口只查权限、不分店（这些表都是全平台共用的），
 * 所以任何一个店主都能列出全平台的店铺和联系人手机号、改别家店、删别家店、给自己加名额和续期，拿到文件存储的密钥，
 * 改全平台共用的套餐和菜单（改套餐会顺带改所有店的店主权限）。不靠套餐配得对不对，在这里一律拦下：
 * 登录人不是平台那家（店铺编号 1，见 BarVisitGuard.PLATFORM_TENANT_ID）的，报"只有平台能用"。
 * 2026-12-01（简报小事 8）起店用"店铺"套餐，里面一个底座菜单都没有（两家演示店已换过去，见 scripts/setup-local.mjs 第 3b 步），
 * 店主本来就调不了这些接口（底座报"没有该操作权限"）；这一道照样留着兜底：哪天有店建在了带这些权限的套餐上，照样拦得住。
 * 店铺后台和商家端都不调这些接口（只用 /system/auth/refresh-token，不在这里面），店里的人感觉不到。
 *
 * 不用登录的几条照旧：按店名查店铺编号（登录页、测试、脚本都用）、按域名查店铺、看底座存的文件。
 * 店铺名单（simple-list）不用登录本来也能调，回全部店铺的编号和店名：没登录的一律拒（报"账号未登录"），
 * 平台切店的下拉是登录以后才调的，照常。
 * 平台带 visit-tenant-id 进店的，这里放行（登录人是平台），交给 BarVisitGuard 管"进店只能看店铺后台"。
 *
 * 以后要给店铺开放这里面的某一条（比如店里自己传文件），先想清楚它是不是只碰这家店自己的数据，再加进 {@link #PUBLIC}，
 * 还要把对应的权限加进"店铺"套餐。
 */
public class BarPlatformApiGuard implements HandlerInterceptor {

    /** 谁都能调的几条（底座本来就不用登录、也不回要紧的东西） */
    private static final List<String> PUBLIC = List.of(
            "/admin-api/system/tenant/get-id-by-name",
            "/admin-api/system/tenant/get-by-website",
            "/admin-api/infra/file/*/get/**");

    /** 不用登录也能调、但回全部店铺名单的那一条：没登录的拒 */
    private static final String SHOP_LIST = "/admin-api/system/tenant/simple-list";

    private static final AntPathMatcher MATCHER = new AntPathMatcher();

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if ("OPTIONS".equals(request.getMethod())) {
            return true;
        }
        // 按真正要走到的路径比（去掉前面的应用路径、解码），并同时校验原始 URI 防分号/双斜杠/穿越绕过
        String path = UrlPathHelper.defaultInstance.getPathWithinApplication(request);
        String rawUri = request.getRequestURI();
        boolean suspiciousPath = path == null || path.contains("..") || path.contains(";") || path.contains("\\") || path.contains("//")
                || (rawUri != null && (rawUri.contains("..") || rawUri.contains(";") || rawUri.contains("\\") || rawUri.contains("//")));
        if (suspiciousPath) {
            throw exception(PLATFORM_API_ONLY);
        }
        if (PUBLIC.stream().anyMatch(pattern -> MATCHER.match(pattern, path))) {
            return true;
        }
        LoginUser user = SecurityFrameworkUtils.getLoginUser();
        if (user == null) {
            // 走到这里还没登录的，都是底座标了"不用登录"的接口：只拦店铺名单，别的交给底座
            if (MATCHER.match(SHOP_LIST, path)) {
                throw exception(GlobalErrorCodeConstants.UNAUTHORIZED);
            }
            return true;
        }
        if (!Objects.equals(user.getTenantId(), BarVisitGuard.PLATFORM_TENANT_ID)) {
            throw exception(PLATFORM_API_ONLY);
        }
        return true;
    }

}
