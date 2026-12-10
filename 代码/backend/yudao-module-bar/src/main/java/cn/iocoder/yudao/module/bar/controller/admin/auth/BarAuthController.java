package cn.iocoder.yudao.module.bar.controller.admin.auth;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.framework.tenant.core.aop.TenantIgnore;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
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
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.annotation.security.PermitAll;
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

/**
 * 登录：只填账号和密码，系统自己认出是哪家店。还有自己改密码。
 *
 * 底座原来的登录要先填店铺名。这里只多做一件事：按账号找到它在哪家店，
 * 然后原样交给底座的登录去验（验证码、密码、账号是否停用、登录日志，都还是底座那一套，一步没少）。
 * 账号名在所有店里不重名（BarAccountRules 管着），所以一般按账号就能认出是哪家店；
 * 以前留下来的同名账号，登录时要再填上店铺名。
 *
 * 首次登录改密码：店主或管后台的人给他建账号、重设密码以后，登录回的 mustChangePassword 是真，
 * 我们的两个界面先让他改密码（/bar/auth/password）再往下走。后端别的接口不拦。
 * 自己改密码（被要求的、自己想改的都一样，2026-12-01 起）：改好以后这个账号以前的登录（别的手机、电脑上的，
 * 包括别人用临时密码登的）都作废，改密码的这台设备拿回一份新的凭证接着用。
 */
@Tag(name = "酒吧 - 登录")
@RestController
@RequestMapping("/bar/auth")
@Validated
public class BarAuthController {

    /** 底座里"平台"这一条的编号固定是 1。账号哪家店都找不到时，就按平台的账号去验，结果自然是"账号或密码不正确" */
    private static final Long PLATFORM_TENANT_ID = 1L;

    @Resource
    private AdminAuthService authService;
    @Resource
    private AdminUserMapper userMapper;
    @Resource
    private TenantService tenantService;
    @Resource
    private PermissionService permissionService;
    @Resource
    private BarStaffService staffService;

    @PostMapping("/login")
    @PermitAll
    @TenantIgnore
    @Operation(summary = "只用账号和密码登录，自动认出是哪家店")
    public CommonResult<LoginRespVO> login(@Valid @RequestBody LoginReqVO reqVO) {
        Long tenantId = resolveTenantId(reqVO);
        AuthLoginReqVO loginReqVO = new AuthLoginReqVO();
        loginReqVO.setUsername(reqVO.getUsername().trim());
        loginReqVO.setPassword(reqVO.getPassword());
        loginReqVO.setCaptchaVerification(reqVO.getCaptchaVerification());
        return success(TenantUtils.execute(tenantId, () -> {
            AuthLoginRespVO token = authService.login(loginReqVO);
            // 密码对了之后再看店铺是不是被停用或到期，免得没密码的人也能探出哪家店停了
            tenantService.validTenant(tenantId);
            LoginRespVO respVO = BeanUtils.toBean(token, LoginRespVO.class);
            respVO.setTenantId(tenantId);
            respVO.setPlatform(permissionService.hasAnyRoles(token.getUserId(), "super_admin"));
            // 在那家店里查他的员工行。店主、平台没有员工行，都是假
            respVO.setMustChangePassword(!respVO.getPlatform() && staffService.mustChangePassword(token.getUserId()));
            return respVO;
        }));
    }

    @PostMapping("/password")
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

    private Long resolveTenantId(LoginReqVO reqVO) {
        // 填了店铺名的，按店铺名找
        if (StrUtil.isNotBlank(reqVO.getShopName())) {
            TenantDO tenant = tenantService.getTenantByName(reqVO.getShopName().trim());
            return tenant != null ? tenant.getId() : PLATFORM_TENANT_ID;
        }
        // 没填的，按账号在所有店里找
        List<AdminUserDO> users = TenantUtils.executeIgnore(
                () -> userMapper.selectList(AdminUserDO::getUsername, reqVO.getUsername().trim()));
        if (users.size() > 1) {
            throw exception(ACCOUNT_IN_MULTIPLE_SHOPS);
        }
        return users.isEmpty() ? PLATFORM_TENANT_ID : users.get(0).getTenantId();
    }

    @Data
    public static class LoginReqVO {
        @NotBlank(message = "请填账号")
        private String username;
        @NotBlank(message = "请填密码")
        private String password;
        /** 店铺名。平时不用填；同一个账号名在不止一家店里有时才要填 */
        private String shopName;
        /** 验证码的校验结果。开了验证码的环境里要带上 */
        private String captchaVerification;
    }

    @Data
    public static class LoginRespVO {
        private Long userId;
        private String accessToken;
        private String refreshToken;
        private LocalDateTime expiresTime;
        /** 登录到了哪家店 */
        private Long tenantId;
        /** 是不是平台管理员：平台管理员进平台的页面，其他人进店铺后台 */
        private Boolean platform;
        /** 要先改密码：店主或管后台的人给他建账号、重设密码以后，他自己还没改过。店主、平台都是假 */
        private Boolean mustChangePassword;
    }

    @Data
    public static class PasswordVO {
        /**
         * 原密码。不要求最短：底座建店、建账号允许 4 到 16 位，短的老密码也得能改；对不对由底座核对。
         * 最长 64（真密码最长 16 位），太长的直接当原密码不对，不拿去核对
         */
        @NotEmpty(message = "请填原密码")
        @Size(max = 64, message = "原密码不对")
        private String oldPassword;
        @NotBlank(message = "请填新密码")
        @Size(min = 6, max = 16, message = "密码 6 到 16 位")
        private String newPassword;
    }

    @Data
    public static class PasswordRespVO {
        /**
         * 改好以后这个账号以前的登录都作废了（2026-12-01 起自己想改的也一样），这台设备换用这一份新的凭证（跟登录成功时回的一样）
         */
        private String accessToken;
        private String refreshToken;
        private LocalDateTime expiresTime;
    }

}
