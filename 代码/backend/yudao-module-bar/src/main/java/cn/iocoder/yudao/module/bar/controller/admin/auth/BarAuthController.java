package cn.iocoder.yudao.module.bar.controller.admin.auth;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.apilog.core.annotation.ApiAccessLog;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.framework.datapermission.core.util.DataPermissionUtils;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.framework.tenant.core.aop.TenantIgnore;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.bar.service.BarLoginRateLimiter;
import cn.iocoder.yudao.module.bar.service.BarSmsCodeService;
import cn.iocoder.yudao.module.bar.service.BarStaffService;
import cn.iocoder.yudao.module.system.controller.admin.auth.vo.AuthLoginReqVO;
import cn.iocoder.yudao.module.system.controller.admin.auth.vo.AuthLoginRespVO;
import cn.iocoder.yudao.module.system.dal.dataobject.oauth2.OAuth2AccessTokenDO;
import cn.iocoder.yudao.module.system.dal.dataobject.tenant.TenantDO;
import cn.iocoder.yudao.module.system.dal.dataobject.user.AdminUserDO;
import cn.iocoder.yudao.module.system.dal.mysql.user.AdminUserMapper;
import cn.iocoder.yudao.module.system.service.auth.AdminAuthService;
import cn.iocoder.yudao.module.system.service.permission.PermissionService;
import cn.iocoder.yudao.module.system.service.tenant.TenantService;
import cn.iocoder.yudao.module.system.service.user.AdminUserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.annotation.security.PermitAll;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.Data;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.List;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.ACCOUNT_IN_MULTIPLE_SHOPS;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.PASSWORD_OLD_WRONG;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.SMS_CODE_INVALID;

/**
 * 登录：只填账号和密码，系统自己认出是哪家店。还有自己改密码。
 * 1.0.0 Batch 1 加固：接入双维登录失败限流锁号（账号+IP / IP 防撞库，防恶意脚本把营业中收银机整晚锁死）与店主手机号短信秒解。
 */
@Tag(name = "酒吧 - 登录")
@RestController
@RequestMapping("/bar/auth")
@Validated
public class BarAuthController {

    private static final Long PLATFORM_TENANT_ID = 1L;

    @Resource
    private AdminAuthService authService;
    @Resource
    private AdminUserMapper userMapper;
    @Resource
    private AdminUserService userService;
    @Resource
    private TenantService tenantService;
    @Resource
    private PermissionService permissionService;
    @Resource
    private BarStaffService staffService;
    @Resource
    private BarLoginRateLimiter loginRateLimiter;
    @Resource
    private BarSmsCodeService smsCodeService;

    @PostMapping("/login")
    @PermitAll
    @TenantIgnore
    @ApiAccessLog(responseEnable = false, sanitizeKeys = {"password", "accessToken", "refreshToken"})
    @Operation(summary = "只用账号和密码登录，自动认出是哪家店（含双维失败限流锁号）")
    public CommonResult<LoginRespVO> login(@Valid @RequestBody LoginReqVO reqVO, HttpServletRequest request) {
        String username = reqVO.getUsername().trim();
        String clientIp = clientIp(request);
        loginRateLimiter.checkAllowed(username, clientIp);
        try {
            Long tenantId = resolveTenantId(reqVO);
            AuthLoginReqVO loginReqVO = new AuthLoginReqVO();
            loginReqVO.setUsername(username);
            loginReqVO.setPassword(reqVO.getPassword());
            loginReqVO.setCaptchaVerification(reqVO.getCaptchaVerification());
            LoginRespVO resp = TenantUtils.execute(tenantId, () -> {
                AuthLoginRespVO token = authService.login(loginReqVO);
                tenantService.validTenant(tenantId);
                LoginRespVO respVO = BeanUtils.toBean(token, LoginRespVO.class);
                respVO.setTenantId(tenantId);
                respVO.setPlatform(permissionService.hasAnyRoles(token.getUserId(), "super_admin"));
                respVO.setMustChangePassword(!respVO.getPlatform() && staffService.mustChangePassword(token.getUserId()));
                return respVO;
            });
            loginRateLimiter.clearOnSuccess(username, clientIp);
            return success(resp);
        } catch (RuntimeException e) {
            loginRateLimiter.recordFailure(username, clientIp);
            throw e;
        }
    }

    @PostMapping("/unlock-sms-send")
    @PermitAll
    @TenantIgnore
    @Operation(summary = "1.0.0 Batch 1：登录锁定时发送店主手机号解锁验证码")
    public CommonResult<BarSmsCodeService.SendResult> unlockSmsSend(@Valid @RequestBody UnlockSendVO reqVO,
                                                                    HttpServletRequest request) {
        return success(smsCodeService.send(BarSmsCodeService.SCENE_LOGIN_UNLOCK, reqVO.getPhone(), clientIp(request)));
    }

    @PostMapping("/unlock-by-sms")
    @PermitAll
    @TenantIgnore
    @ApiAccessLog(responseEnable = false, sanitizeKeys = {"code", "smsCode"})
    @Operation(summary = "1.0.0 Batch 1：店主手机号短信验证码秒解账号与当前 IP 登录锁")
    public CommonResult<Boolean> unlockBySms(@Valid @RequestBody UnlockVerifyVO reqVO, HttpServletRequest request) {
        String phone = reqVO.getPhone().trim();
        smsCodeService.verify(BarSmsCodeService.SCENE_LOGIN_UNLOCK, phone, reqVO.getCode());
        String username = reqVO.getUsername().trim();
        // 核验手机号确属该账号本人或其所在门店的店主，防无关手机号替别人解锁暴力破解
        boolean matched = Boolean.TRUE.equals(TenantUtils.executeIgnore(() -> DataPermissionUtils.executeIgnore(() -> {
            List<AdminUserDO> users = userMapper.selectList(new LambdaQueryWrapperX<AdminUserDO>()
                    .eq(AdminUserDO::getUsername, username));
            for (AdminUserDO u : users) {
                if (phone.equals(StrUtil.trim(u.getMobile()))) {
                    return true;
                }
                TenantDO tenant = tenantService.getTenant(u.getTenantId());
                if (tenant != null && phone.equals(StrUtil.trim(tenant.getContactMobile()))) {
                    return true;
                }
                if (tenant != null && tenant.getContactUserId() != null) {
                    AdminUserDO owner = userMapper.selectById(tenant.getContactUserId());
                    if (owner != null && phone.equals(StrUtil.trim(owner.getMobile()))) {
                        return true;
                    }
                }
            }
            return false;
        })));
        if (!matched) {
            throw exception(SMS_CODE_INVALID);
        }
        loginRateLimiter.unlock(username, clientIp(request));
        return success(true);
    }

    @PostMapping("/password")
    @ApiAccessLog(responseEnable = false, sanitizeKeys = {"oldPassword", "newPassword", "accessToken", "refreshToken"})
    @Operation(summary = "自己改密码。人人能用（店主也能）；原密码对不对交给底座去核对，新密码 6 到 16 位、不能跟原来一样。"
            + "改好以后这个账号以前的登录都作废（别的设备掉线），回一份新的凭证给这台设备接着用")
    public CommonResult<PasswordRespVO> password(@Valid @RequestBody PasswordVO reqVO) {
        OAuth2AccessTokenDO token = staffService.changeOwnPassword(reqVO.getOldPassword(), reqVO.getNewPassword());
        PasswordRespVO respVO = new PasswordRespVO();
        if (token != null) {
            respVO.setAccessToken(token.getAccessToken());
            respVO.setRefreshToken(token.getRefreshToken());
            respVO.setExpiresTime(token.getExpiresTime());
        }
        return success(respVO);
    }

    @PostMapping("/verify-password")
    @ApiAccessLog(responseEnable = false, sanitizeKeys = {"password"})
    @Operation(summary = "公用机切回店主视图前二次验密（复用同套哈希校验 + 独立按账号连错5次锁15分钟，与登录 IP 桶彻底隔离）")
    public CommonResult<Boolean> verifyPassword(@Valid @RequestBody VerifyPasswordVO reqVO) {
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        Long tenantId = TenantContextHolder.getTenantId();
        loginRateLimiter.checkOwnUnlockAllowed(tenantId, userId);
        // 仅查询已通过令牌鉴权的本人记录；兼容平台 super_admin 进店体验时跨租户查询，普通用户严格校验归属当前门店租户
        AdminUserDO user = userId == null ? null : TenantUtils.executeIgnore(() -> userMapper.selectById(userId));
        boolean tenantAllowed = user != null && (
                (tenantId != null && tenantId.equals(user.getTenantId()))
                        || permissionService.hasAnyRoles(userId, "super_admin"));
        if (!tenantAllowed || !userService.isPasswordMatch(reqVO.getPassword(), user.getPassword())) {
            loginRateLimiter.recordOwnUnlockFailure(tenantId, userId);
            throw exception(PASSWORD_OLD_WRONG);
        }
        loginRateLimiter.clearOwnUnlockOnSuccess(tenantId, userId);
        return success(true);
    }

    private Long resolveTenantId(LoginReqVO reqVO) {
        if (StrUtil.isNotBlank(reqVO.getShopName())) {
            TenantDO tenant = tenantService.getTenantByName(reqVO.getShopName().trim());
            return tenant != null ? tenant.getId() : PLATFORM_TENANT_ID;
        }
        List<AdminUserDO> users = TenantUtils.executeIgnore(
                () -> userMapper.selectList(AdminUserDO::getUsername, reqVO.getUsername().trim()));
        if (users.size() > 1) {
            throw exception(ACCOUNT_IN_MULTIPLE_SHOPS);
        }
        return users.isEmpty() ? PLATFORM_TENANT_ID : users.get(0).getTenantId();
    }

    /** 1.0.0 Batch 1（Helium P1-#6）：仅来源 remoteAddr 为受信任内网/本机反代时才解析转发头，防外网直连伪造 XFF 绕过限流 */
    public static String clientIp(HttpServletRequest req) {
        if (req == null) return "unknown";
        String remote = req.getRemoteAddr() == null ? "unknown" : req.getRemoteAddr().trim();
        if (isTrustedProxy(remote)) {
            String realIp = req.getHeader("X-Real-IP");
            if (isValidIp(realIp)) {
                return realIp.trim();
            }
            String xff = req.getHeader("X-Forwarded-For");
            if (xff != null && !xff.isBlank()) {
                // 从右向左找第一个非受信反代的有效 IP，防客户端在最左段伪造
                String[] parts = xff.split(",");
                for (int i = parts.length - 1; i >= 0; i--) {
                    String cand = parts[i].trim();
                    if (isValidIp(cand) && !isTrustedProxy(cand)) {
                        return cand;
                    }
                }
                for (int i = parts.length - 1; i >= 0; i--) {
                    String cand = parts[i].trim();
                    if (isValidIp(cand)) {
                        return cand;
                    }
                }
            }
        }
        return isValidIp(remote) ? remote : "unknown";
    }

    private static boolean isTrustedProxy(String ip) {
        if (ip == null) return false;
        return "127.0.0.1".equals(ip) || "::1".equals(ip) || "0:0:0:0:0:0:0:1".equals(ip)
                || ip.startsWith("10.") || ip.startsWith("192.168.")
                || ip.matches("^172\\.(1[6-9]|2[0-9]|3[0-1])\\..*");
    }

    private static boolean isValidIp(String ip) {
        return ip != null && ip.trim().matches("[0-9a-fA-F.:]{3,45}");
    }

    @Data
    public static class LoginReqVO {
        @NotBlank(message = "请填账号")
        private String username;
        @NotBlank(message = "请填密码")
        private String password;
        private String shopName;
        private String captchaVerification;
    }

    @Data
    public static class UnlockSendVO {
        @NotBlank(message = "请填手机号")
        private String phone;
    }

    @Data
    public static class UnlockVerifyVO {
        @NotBlank(message = "请填要解锁的账号")
        private String username;
        @NotBlank(message = "请填手机号")
        private String phone;
        @NotBlank(message = "请填短信验证码")
        private String code;
    }

    @Data
    public static class LoginRespVO {
        private Long userId;
        private String accessToken;
        private String refreshToken;
        private LocalDateTime expiresTime;
        private Long tenantId;
        private Boolean platform;
        private Boolean mustChangePassword;
    }

    @Data
    public static class PasswordVO {
        @NotEmpty(message = "请填原密码")
        @Size(max = 64, message = "原密码不对")
        private String oldPassword;
        @NotBlank(message = "请填新密码")
        @Size(min = 6, max = 16, message = "密码 6 到 16 位")
        private String newPassword;
    }

    @Data
    public static class PasswordRespVO {
        private String accessToken;
        private String refreshToken;
        private LocalDateTime expiresTime;
    }

    @Data
    public static class VerifyPasswordVO {
        @NotEmpty(message = "请填当前登录密码")
        @Size(max = 64, message = "密码格式不对")
        private String password;
    }

}
