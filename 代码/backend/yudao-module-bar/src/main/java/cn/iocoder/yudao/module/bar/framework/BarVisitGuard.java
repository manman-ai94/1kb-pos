package cn.iocoder.yudao.module.bar.framework;

import cn.iocoder.yudao.framework.security.core.LoginUser;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.framework.web.core.util.WebFrameworkUtils;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.util.UrlPathHelper;

import java.util.List;
import java.util.Objects;
import java.util.Set;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.PLATFORM_VIEW_ONLY;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.PLATFORM_VISIT_SHOP_ONLY;

/**
 * 平台进店只能看店铺后台，不能改。
 *
 * 底座有"平台切换进某家店"的功能：平台账号的请求带上 visit-tenant-id，底座就把这次请求的店铺换成那家店，
 * 而且这时底座的角色、权限检查一律放行（@ss.hasAnyRoles、@ss.hasPermission 都是真），哪怕这个平台账号只开了"租户切换"一项权限。
 * 所以平台进店时，这里只放行两样，别的一律拦下：
 * 1. 看店铺后台：GET（HEAD）酒吧自己的接口 /admin-api/bar/**（店铺后台的各页只调这些），
 *    加上底座外壳要用的几条只读接口（字典、切店的下拉、站内信的未读数和未读列表），见 {@link #VISIT_READABLE}。
 * 2. 浏览器的 OPTIONS（跨域预检）。
 * 改的（POST、PUT、DELETE……）一律报 PLATFORM_VIEW_ONLY；看底座别的接口（GET 也算）报 PLATFORM_VISIT_SHOP_ONLY。
 * GET 也要管，是因为底座有的查看接口会把要紧的东西原样给出去：比如 /system/oauth2-token/page 会回这家店每个账号正在用的登录凭证，
 * 平台拿到店主的凭证、不带进店头去调接口，后端就当是店主本人在操作，"只能看"就被绕开了。只放行看得见的那几条，以后底座加了新接口也不会漏。
 * 挂在所有 /admin-api/** 上，跳过底座本来就不切店的登录和个人资料那几条（见 BarWebConfig）。直接读请求头，不管它跟底座的进店拦截器谁先谁后。
 *
 * 顺带兜一道防串店：带了别家店的 visit-tenant-id、而登录人不是平台那家的账号，看和改一律拒绝。
 * 现在底座自己也会拒绝（要有"租户切换"这一项权限，店铺用的套餐里没有），这一道是防以后有人把它加进套餐。
 *
 * 平台在底座的页面里选了"访问某家店"以后，平台自己的事（建店、开模块，连看底座别的页面）也会被拦，要先退出访问：
 * 这正是"进店只能看店铺后台"的意思。客人小程序走 /app-api/**、支付通道的回调没有登录人，都不受影响。
 */
public class BarVisitGuard implements HandlerInterceptor {

    /** 底座里"平台"那一条的店铺编号，固定是 1（跟 BarAuthController.PLATFORM_TENANT_ID 同一个数） */
    public static final Long PLATFORM_TENANT_ID = 1L;

    /** 只是看的请求方法 */
    private static final Set<String> READ_METHODS = Set.of("GET", "HEAD");

    /**
     * 平台进店时能看的接口。酒吧自己的全在 /admin-api/bar/ 下面（店铺后台各页只调这些）；
     * 底座的只放外壳要用的几条：字典（页面一打开就取）、切店的下拉（店铺名单）、站内信的未读数和未读列表（右上角的铃铛）。
     * 这几条都只回字典、店名、平台账号自己的消息，没有店里的数，也没有登录凭证
     */
    private static final List<String> VISIT_READABLE = List.of(
            "/admin-api/bar/**",
            "/admin-api/system/dict-data/simple-list",
            "/admin-api/system/dict-data/list-all-simple",
            "/admin-api/system/tenant/simple-list",
            "/admin-api/system/notify-message/get-unread-count",
            "/admin-api/system/notify-message/get-unread-list");

    /**
     * 1.2.0 L3 P0-1 加固：平台跨租户接口严禁带 visit-tenant-id 访问。
     * 底座 TenantVisitContextInterceptor 会在设置 visitTenantId 后让 @PreAuthorize 跳过角色校验，
     * 必须在此前置硬拦截，杜绝仅含 system:tenant:visit 的非 super_admin 平台子账号借巡检头越权查全平台敏感接口与 KYC 证照解密看图链接。
     */
    private static final List<String> VISIT_FORBIDDEN = List.of(
            "/admin-api/bar/platform/**",
            "/admin-api/bar/kyc/platform/**",
            "/admin-api/bar/pay/platform/**",
            "/admin-api/bar/sub/platform/**",
            "/admin-api/bar/agent/platform/**",
            "/admin-api/bar/printer/platform/**",
            "/admin-api/bar/module/shop-list",
            "/admin-api/bar/module/set",
            "/admin-api/bar/ledger/fee-set",
            "/admin-api/bar/mcp",
            "/admin-api/bar/mcp/**");

    private static final AntPathMatcher MATCHER = new AntPathMatcher();

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        LoginUser user = SecurityFrameworkUtils.getLoginUser();
        if (user == null) {
            return true;
        }
        Long visitTenantId = WebFrameworkUtils.getVisitTenantId(request);
        if (visitTenantId == null || Objects.equals(visitTenantId, user.getTenantId())) {
            return true;
        }
        // 不是平台的账号拿别家店的编号来：看和改都不行
        if (!Objects.equals(user.getTenantId(), PLATFORM_TENANT_ID)) {
            throw exception(PLATFORM_VIEW_ONLY);
        }
        String method = request.getMethod();
        if ("OPTIONS".equals(method)) {
            return true;
        }
        // 按真正要走到的路径比（去掉前面的应用路径、解码），并同时校验原始 URI 防分号/双斜杠/穿越绕过
        String path = UrlPathHelper.defaultInstance.getPathWithinApplication(request);
        String rawUri = request.getRequestURI();
        boolean suspiciousPath = path == null || path.contains("..") || path.contains(";") || path.contains("\\") || path.contains("//")
                || (rawUri != null && (rawUri.contains("..") || rawUri.contains(";") || rawUri.contains("\\") || rawUri.contains("//")));
        // Carbon P1-3：AI 经营副驾口语问数（POST /bar/ai/ask）严格只读零写库，平台巡检放行
        boolean readOnlyAiAsk = !suspiciousPath && "POST".equals(method) && "/admin-api/bar/ai/ask".equals(path);
        if (!READ_METHODS.contains(method) && !readOnlyAiAsk) {
            throw exception(PLATFORM_VIEW_ONLY);
        }
        if (suspiciousPath || VISIT_FORBIDDEN.stream().anyMatch(pattern -> MATCHER.match(pattern, path))) {
            throw exception(PLATFORM_VISIT_SHOP_ONLY);
        }
        if (VISIT_READABLE.stream().noneMatch(pattern -> MATCHER.match(pattern, path))) {
            throw exception(PLATFORM_VISIT_SHOP_ONLY);
        }
        return true;
    }

}
