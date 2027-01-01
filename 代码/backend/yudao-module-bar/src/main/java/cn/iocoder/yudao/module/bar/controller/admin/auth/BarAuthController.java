package cn.iocoder.yudao.module.bar.controller.admin.auth;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.apilog.core.annotation.ApiAccessLog;
import cn.iocoder.yudao.framework.common.enums.CommonStatusEnum;
import cn.iocoder.yudao.framework.common.enums.UserTypeEnum;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.framework.datapermission.core.util.DataPermissionUtils;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.framework.tenant.core.aop.TenantIgnore;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarShopSettingDO;
import cn.iocoder.yudao.module.bar.service.BarLoginRateLimiter;
import cn.iocoder.yudao.module.bar.service.BarShopSettingService;
import cn.iocoder.yudao.module.bar.service.BarSmsCodeService;
import cn.iocoder.yudao.module.bar.service.BarStaffApplyService;
import cn.iocoder.yudao.module.bar.service.BarStaffService;
import cn.iocoder.yudao.module.bar.service.BarWxCodeService;
import cn.iocoder.yudao.module.system.controller.admin.auth.vo.AuthLoginReqVO;
import cn.iocoder.yudao.module.system.controller.admin.auth.vo.AuthLoginRespVO;
import cn.iocoder.yudao.module.system.dal.dataobject.oauth2.OAuth2AccessTokenDO;
import cn.iocoder.yudao.module.system.dal.dataobject.tenant.TenantDO;
import cn.iocoder.yudao.module.system.dal.dataobject.user.AdminUserDO;
import cn.iocoder.yudao.module.system.dal.mysql.user.AdminUserMapper;
import cn.iocoder.yudao.module.system.enums.oauth2.OAuth2ClientConstants;
import cn.iocoder.yudao.module.system.service.auth.AdminAuthService;
import cn.iocoder.yudao.module.system.service.oauth2.OAuth2TokenService;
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
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;
import static cn.iocoder.yudao.module.system.enums.ErrorCodeConstants.AUTH_LOGIN_BAD_CREDENTIALS;
import static cn.iocoder.yudao.module.system.enums.ErrorCodeConstants.AUTH_LOGIN_USER_DISABLED;

/**
 * 登录与员工自主注册公开鉴权网关（1.3.0 Slice 6B L3 双审全量加固）：
 * 1. 账号密码登录：支持 username/mobile；多店先过滤停用账号与停用过期门店，再先验密码防枚举，仅对密码匹配门店返回 ACCOUNT_IN_MULTIPLE_SHOPS；仅密码错误扣失败次数。
 * 2. 免密手机登录（sms-login / wx-phone-login）：严禁匹配 username（防改绑后旧手机号夺权），硬性排除平台租户(1)与 super_admin；支持多店一次性 pickToken；首登 mustChangePwd 授予一次性免旧密首设资格。
 * 3. unlockBySms 租户级隔离：非法 shopCode 直拒不退化、先验手机号归属再判多店防探测、仅解目标门店该账号 username/mobile 锁桶、严禁清空全局 IP 撞库锁。
 * 4. 公开企业号查店（IP 防枚举限流）与员工自主注册入职申请（先验短信再查店查重）。
 */
@Tag(name = "酒吧 - 登录与员工注册")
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
    private OAuth2TokenService oauth2TokenService;
    @Resource
    private TenantService tenantService;
    @Resource
    private PermissionService permissionService;
    @Resource
    private BarStaffService staffService;
    @Resource
    private BarShopSettingService shopSettingService;
    @Resource
    private BarStaffApplyService staffApplyService;
    @Resource
    private BarLoginRateLimiter loginRateLimiter;
    @Resource
    private BarSmsCodeService smsCodeService;
    @Resource
    private BarWxCodeService wxCodeService;

    @PostMapping("/login")
    @PermitAll
    @TenantIgnore
    @ApiAccessLog(responseEnable = false, sanitizeKeys = {"password", "accessToken", "refreshToken"})
    @Operation(summary = "账号或手机号+密码登录，自动认店；多店先过滤活跃账号并验密防枚举再下发选店清单")
    public CommonResult<LoginRespVO> login(@Valid @RequestBody LoginReqVO reqVO, HttpServletRequest request) {
        String input = reqVO.getUsername().trim();
        String clientIp = clientIp(request);
        boolean shopSpecified = StrUtil.isNotBlank(reqVO.getShopCode()) || StrUtil.isNotBlank(reqVO.getShopName());
        List<AdminUserDO> rawCandidates = findMatchingUsersForPassword(input, reqVO.getShopCode(), reqVO.getShopName());
        List<AdminUserDO> candidates = (!shopSpecified && rawCandidates.size() > 1)
                ? preferActiveUsers(rawCandidates) : rawCandidates;

        Set<Long> checkTenants = candidates.stream().map(AdminUserDO::getTenantId)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        if (checkTenants.size() == 1) {
            loginRateLimiter.checkAllowed(checkTenants.iterator().next(), input, clientIp);
        } else {
            loginRateLimiter.checkAllowedForTenants(checkTenants, input, clientIp);
        }

        try {
            if (!shopSpecified && candidates.size() > 1) {
                // 先验密码再决定是否下发多店清单，严禁未验密码泄露员工任职门店列表
                List<AdminUserDO> pwdMatched = candidates.stream()
                        .filter(u -> userService.isPasswordMatch(reqVO.getPassword(), u.getPassword()))
                        .toList();
                if (pwdMatched.isEmpty()) {
                    throw exception(AUTH_LOGIN_BAD_CREDENTIALS);
                }
                // 同名/同号在多店存在时（无论两店密码是否相同），未指定门店均返回选店清单，且只列密码匹配门店
                return multiShopResult(pwdMatched, null);
            }

            Long tenantId = candidates.isEmpty() ? PLATFORM_TENANT_ID : candidates.get(0).getTenantId();
            String actualUsername = candidates.isEmpty() ? input : candidates.get(0).getUsername();
            AuthLoginReqVO loginReqVO = new AuthLoginReqVO();
            loginReqVO.setUsername(actualUsername);
            loginReqVO.setPassword(reqVO.getPassword());
            loginReqVO.setCaptchaVerification(reqVO.getCaptchaVerification());
            LoginRespVO resp = TenantUtils.execute(tenantId, () -> {
                AuthLoginRespVO token = authService.login(loginReqVO);
                tenantService.validTenant(tenantId);
                LoginRespVO respVO = BeanUtils.toBean(token, LoginRespVO.class);
                respVO.setTenantId(tenantId);
                respVO.setPlatform(permissionService.hasAnyRoles(token.getUserId(), "super_admin"));
                boolean isOwner = permissionService.hasAnyRoles(token.getUserId(), "tenant_admin");
                respVO.setMustChangePassword(!respVO.getPlatform() && !isOwner && staffService.mustChangePassword(token.getUserId()));
                return respVO;
            });
            loginRateLimiter.clearOnSuccess(tenantId, input, clientIp);
            if (!actualUsername.equalsIgnoreCase(input)) {
                loginRateLimiter.clearOnSuccess(tenantId, actualUsername, clientIp);
            }
            return success(resp);
        } catch (ServiceException se) {
            // 仅凭据错误扣减失败次数，避免点到停用账号/过期门店误锁在职新店
            if (Objects.equals(se.getCode(), AUTH_LOGIN_BAD_CREDENTIALS.getCode())) {
                if (checkTenants.size() == 1) {
                    loginRateLimiter.recordFailure(checkTenants.iterator().next(), input, clientIp);
                } else {
                    loginRateLimiter.recordFailureForTenants(checkTenants, input, clientIp);
                }
            }
            throw se;
        } catch (RuntimeException e) {
            loginRateLimiter.recordFailureForTenants(checkTenants, input, clientIp);
            throw e;
        }
    }

    @PostMapping("/sms-login-send")
    @PermitAll
    @TenantIgnore
    @Operation(summary = "1.3.0 Slice 6B：发送手机验证码登录短信（不泄露账号存在性）")
    public CommonResult<BarSmsCodeService.SendResult> smsLoginSend(@Valid @RequestBody PhoneSendVO reqVO,
                                                                   HttpServletRequest request) {
        return success(smsCodeService.send(BarSmsCodeService.SCENE_SMS_LOGIN, reqVO.getPhone(), clientIp(request)));
    }

    @PostMapping("/sms-login")
    @PermitAll
    @TenantIgnore
    @ApiAccessLog(responseEnable = false, sanitizeKeys = {"code", "pickToken", "accessToken", "refreshToken"})
    @Operation(summary = "1.3.0 Slice 6B：手机验证码登录（仅匹配真实绑定 mobile，硬排除平台超管，支持多店一次性 pickToken）")
    public CommonResult<LoginRespVO> smsLogin(@Valid @RequestBody SmsLoginReqVO reqVO, HttpServletRequest request) {
        String clientIp = clientIp(request);
        if (StrUtil.isNotBlank(reqVO.getPickToken())) {
            return finishPickTokenLogin("sms", reqVO.getPickToken(), reqVO.getShopCode(), reqVO.getShopName(), clientIp);
        }
        String phone = StrUtil.trim(reqVO.getPhone());
        if (!phone.matches("1\\d{10}")) {
            throw exception(SMS_PHONE_INVALID);
        }
        loginRateLimiter.checkAllowed(0L, phone, clientIp);
        try {
            smsCodeService.verify(BarSmsCodeService.SCENE_SMS_LOGIN, phone, reqVO.getCode());
        } catch (RuntimeException e) {
            loginRateLimiter.recordFailure(0L, phone, clientIp);
            throw e;
        }

        boolean shopSpecified = StrUtil.isNotBlank(reqVO.getShopCode()) || StrUtil.isNotBlank(reqVO.getShopName());
        List<AdminUserDO> rawCandidates = findMatchingUsersByVerifiedMobile(phone, reqVO.getShopCode(), reqVO.getShopName());
        List<AdminUserDO> candidates = (!shopSpecified && rawCandidates.size() > 1)
                ? preferActiveUsers(rawCandidates) : rawCandidates;
        if (candidates.isEmpty()) {
            throw exception(AUTH_MOBILE_NOT_FOUND);
        }
        if (candidates.size() > 1) {
            String pickToken = issueMultiShopPickToken("sms", phone, clientIp, "", candidates);
            return multiShopResult(candidates, pickToken);
        }
        AdminUserDO target = candidates.get(0);
        loginRateLimiter.checkAllowed(target.getTenantId(), phone, clientIp);
        LoginRespVO resp = issueTokenForVerifiedUser(target, phone, clientIp, null);
        loginRateLimiter.clearOnSuccess(target.getTenantId(), phone, clientIp);
        return success(resp);
    }

    @PostMapping("/wx-phone-login")
    @PermitAll
    @TenantIgnore
    @ApiAccessLog(responseEnable = false, sanitizeKeys = {"code", "phoneCode", "pickToken", "accessToken", "refreshToken"})
    @Operation(summary = "1.3.0 Slice 6B：微信小程序一键手机号登录（带前置 IP 防刷，仅匹配真实 mobile，硬排除平台超管）")
    public CommonResult<LoginRespVO> wxPhoneLogin(@RequestBody WxPhoneLoginReqVO reqVO, HttpServletRequest request) {
        String clientIp = clientIp(request);
        loginRateLimiter.checkAndRecordWxPhoneLogin(clientIp);
        if (reqVO != null && StrUtil.isNotBlank(reqVO.getPickToken())) {
            return finishPickTokenLogin("wx", reqVO.getPickToken(), reqVO.getShopCode(), reqVO.getShopName(), clientIp);
        }
        String phoneCode = reqVO == null ? null : reqVO.getPhoneCode();
        String phone = wxCodeService.getPhoneNumber(phoneCode);
        String wxOpenid = null;
        if (reqVO != null && StrUtil.isNotBlank(reqVO.getCode())) {
            try {
                wxOpenid = wxCodeService.jscode2OpenId(reqVO.getCode());
            } catch (Exception ignored) {
            }
        }
        loginRateLimiter.checkAllowed(0L, phone, clientIp);
        String shopCode = reqVO == null ? null : reqVO.getShopCode();
        String shopName = reqVO == null ? null : reqVO.getShopName();
        boolean shopSpecified = StrUtil.isNotBlank(shopCode) || StrUtil.isNotBlank(shopName);
        List<AdminUserDO> rawCandidates = findMatchingUsersByVerifiedMobile(phone, shopCode, shopName);
        List<AdminUserDO> candidates = (!shopSpecified && rawCandidates.size() > 1)
                ? preferActiveUsers(rawCandidates) : rawCandidates;
        if (candidates.isEmpty()) {
            loginRateLimiter.recordFailure(0L, phone, clientIp);
            throw exception(AUTH_MOBILE_NOT_FOUND);
        }
        if (candidates.size() > 1) {
            String pickToken = issueMultiShopPickToken("wx", phone, clientIp, StrUtil.nullToEmpty(wxOpenid), candidates);
            return multiShopResult(candidates, pickToken);
        }
        AdminUserDO target = candidates.get(0);
        loginRateLimiter.checkAllowed(target.getTenantId(), phone, clientIp);
        LoginRespVO resp = issueTokenForVerifiedUser(target, phone, clientIp, wxOpenid);
        loginRateLimiter.clearOnSuccess(target.getTenantId(), phone, clientIp);
        return success(resp);
    }

    @GetMapping("/shop-lookup")
    @PermitAll
    @TenantIgnore
    @Operation(summary = "1.3.0 Slice 6B / 1.6.0 #19：凭企业号或职位注册码 scene 查询脱敏门店、部门与职位（支持防篡改验签锁岗/锁部门，带 IP 防枚举限流）")
    public CommonResult<BarStaffApplyService.ShopLookupVO> shopLookup(
            @RequestParam(value = "shopCode", required = false) @Size(max = 16, message = "企业号格式不正确") String shopCode,
            @RequestParam(value = "positionId", required = false) Long positionId,
            @RequestParam(value = "posSig", required = false) @Size(max = 32, message = "注册码签名格式不正确") String posSig,
            @RequestParam(value = "scene", required = false) @Size(max = 64, message = "注册码参数格式不正确") String scene,
            HttpServletRequest request) {
        return success(staffApplyService.shopLookup(shopCode, positionId, posSig, scene, clientIp(request)));
    }

    @PostMapping("/staff-register-sms")
    @PermitAll
    @TenantIgnore
    @Operation(summary = "1.3.0 Slice 6B：员工自主注册发送手机验证码")
    public CommonResult<BarSmsCodeService.SendResult> staffRegisterSms(@Valid @RequestBody PhoneSendVO reqVO,
                                                                       HttpServletRequest request) {
        return success(smsCodeService.send(BarSmsCodeService.SCENE_STAFF_REGISTER, reqVO.getPhone(), clientIp(request)));
    }

    @PostMapping("/staff-register")
    @PermitAll
    @TenantIgnore
    @ApiAccessLog(responseEnable = false, sanitizeKeys = {"smsCode", "wxCode"})
    @Operation(summary = "1.3.0 Slice 6B：员工自主提交入职注册申请（进入门店老板审批队列）")
    public CommonResult<Long> staffRegister(@Valid @RequestBody StaffRegisterVO reqVO, HttpServletRequest request) {
        Long id = staffApplyService.submitRegister(new BarStaffApplyService.StaffRegisterCmd(
                reqVO.getShopCode(), reqVO.getNickname(), reqVO.getMobile(), reqVO.getSmsCode(),
                reqVO.getDeptId(), reqVO.getPositionId(), reqVO.getWxCode(), reqVO.getPosSig(), reqVO.getScene()), clientIp(request));
        return success(id);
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
    @Operation(summary = "1.0.0 Batch 1 / 1.3.0 L3 加固：按租户精准解锁目标账号登录锁（绝不跨租户、绝不清全局 IP 撞库锁）")
    public CommonResult<Boolean> unlockBySms(@Valid @RequestBody UnlockVerifyVO reqVO, HttpServletRequest request) {
        String phone = reqVO.getPhone().trim();
        smsCodeService.verify(BarSmsCodeService.SCENE_LOGIN_UNLOCK, phone, reqVO.getCode());
        String username = reqVO.getUsername().trim();

        Long specifiedTenantId = null;
        if (StrUtil.isNotBlank(reqVO.getShopCode())) {
            specifiedTenantId = resolveSpecifiedTenantId(reqVO.getShopCode(), null);
            if (specifiedTenantId == null) {
                throw exception(SHOP_CODE_INVALID);
            }
        } else if (reqVO.getTenantId() != null) {
            if (reqVO.getTenantId() <= cn.iocoder.yudao.module.bar.framework.BarVisitGuard.PLATFORM_TENANT_ID) {
                throw exception(SMS_CODE_INVALID);
            }
            specifiedTenantId = reqVO.getTenantId();
        }
        final Long targetTenantId = specifiedTenantId;

        List<AdminUserDO> users = TenantUtils.executeIgnore(() -> DataPermissionUtils.executeIgnore(() ->
                userMapper.selectList(new LambdaQueryWrapperX<AdminUserDO>()
                        .eqIfPresent(AdminUserDO::getTenantId, targetTenantId)
                        .gt(AdminUserDO::getTenantId, cn.iocoder.yudao.module.bar.framework.BarVisitGuard.PLATFORM_TENANT_ID)
                        .and(w -> w.eq(AdminUserDO::getUsername, username).or().eq(AdminUserDO::getMobile, username)))));

        // 先核验已验证手机号确实属于至少一个命中账号的本人或该店店主，再判断多店（防无关手机号探测多店存在性）
        List<AdminUserDO> authorizedUsers = TenantUtils.executeIgnore(() -> DataPermissionUtils.executeIgnore(() -> {
            List<AdminUserDO> okList = new ArrayList<>();
            for (AdminUserDO u : users) {
                if (isPhoneAuthorizedForUser(phone, u)) {
                    okList.add(u);
                }
            }
            return okList;
        }));
        if (authorizedUsers.isEmpty()) {
            throw exception(SMS_CODE_INVALID);
        }

        Set<Long> allTenants = users.stream().map(AdminUserDO::getTenantId)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        // 跨租户硬隔离：同账号/手机号分布在多家门店且未指定目标门店时，禁止未指定门店直接解锁
        if (targetTenantId == null && allTenants.size() > 1) {
            throw exception(ACCOUNT_IN_MULTIPLE_SHOPS);
        }

        Long unlockTenantId = targetTenantId != null ? targetTenantId : authorizedUsers.get(0).getTenantId();
        Set<String> keys = new LinkedHashSet<>();
        keys.add(username);
        for (AdminUserDO u : authorizedUsers) {
            if (StrUtil.isNotBlank(u.getUsername())) keys.add(u.getUsername().trim());
            if (StrUtil.isNotBlank(u.getMobile())) keys.add(u.getMobile().trim());
        }
        loginRateLimiter.unlockForTenant(unlockTenantId, keys, clientIp(request));
        return success(true);
    }

    @PostMapping("/password")
    @ApiAccessLog(responseEnable = false, sanitizeKeys = {"oldPassword", "newPassword", "accessToken", "refreshToken"})
    @Operation(summary = "自己改密码。支持已通过手机/微信验证的首次设密免填原密码；其余情况严格校验原密码。改好后全端旧令牌作废并换新凭证")
    public CommonResult<PasswordRespVO> password(@Valid @RequestBody PasswordVO reqVO, HttpServletRequest request) {
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        OAuth2AccessTokenDO token;
        if (StrUtil.isBlank(reqVO.getOldPassword())) {
            String bearer = extractBearerToken(request);
            if (!loginRateLimiter.consumeFirstPwdWithoutOld(bearer, userId)) {
                throw exception(PASSWORD_OLD_WRONG);
            }
            token = staffService.setFirstPasswordVerifiedByPhone(reqVO.getNewPassword());
        } else {
            token = staffService.changeOwnPassword(reqVO.getOldPassword(), reqVO.getNewPassword());
        }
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

    // ========== 内部辅助：两套独立匹配、活跃过滤、选店凭证与免密签发 ==========

    /** 密码登录专用：允许 username 或 mobile 匹配（含平台超管租户） */
    private List<AdminUserDO> findMatchingUsersForPassword(String input, String shopCode, String shopName) {
        String key = StrUtil.trim(input);
        if (StrUtil.isBlank(key)) {
            return List.of();
        }
        boolean shopSpecified = StrUtil.isNotBlank(shopCode) || StrUtil.isNotBlank(shopName);
        Long targetTenantId = resolveSpecifiedTenantId(shopCode, shopName);
        if (shopSpecified && targetTenantId == null) {
            return List.of();
        }
        List<AdminUserDO> raw = TenantUtils.executeIgnore(() -> DataPermissionUtils.executeIgnore(() ->
                userMapper.selectList(new LambdaQueryWrapperX<AdminUserDO>()
                        .eqIfPresent(AdminUserDO::getTenantId, targetTenantId)
                        .and(w -> w.eq(AdminUserDO::getUsername, key).or().eq(AdminUserDO::getMobile, key))
                        .orderByAsc(AdminUserDO::getId))));
        return filterExistingTenantUsers(raw, true);
    }

    /**
     * 免密手机登录（sms-login / wx-phone-login）专用：
     * 1) 严禁匹配 username（彻底杜绝改绑/解绑手机后旧手机号持有人夺权）；
     * 2) 硬性排除平台租户(1)与 super_admin 角色（平台超管仅允许密码登录）。
     */
    private List<AdminUserDO> findMatchingUsersByVerifiedMobile(String phone, String shopCode, String shopName) {
        String key = StrUtil.trim(phone);
        if (StrUtil.isBlank(key)) {
            return List.of();
        }
        boolean shopSpecified = StrUtil.isNotBlank(shopCode) || StrUtil.isNotBlank(shopName);
        Long targetTenantId = resolveSpecifiedTenantId(shopCode, shopName);
        if (shopSpecified && (targetTenantId == null || targetTenantId <= PLATFORM_TENANT_ID)) {
            return List.of();
        }
        List<AdminUserDO> raw = TenantUtils.executeIgnore(() -> DataPermissionUtils.executeIgnore(() ->
                userMapper.selectList(new LambdaQueryWrapperX<AdminUserDO>()
                        .eqIfPresent(AdminUserDO::getTenantId, targetTenantId)
                        .gt(AdminUserDO::getTenantId, PLATFORM_TENANT_ID)
                        .eq(AdminUserDO::getMobile, key)
                        .orderByAsc(AdminUserDO::getId))));
        List<AdminUserDO> valid = filterExistingTenantUsers(raw, false);
        return valid.stream().filter(u -> !isSuperAdminInTenant(u)).toList();
    }

    private List<AdminUserDO> filterExistingTenantUsers(List<AdminUserDO> raw, boolean allowPlatform) {
        if (raw.isEmpty()) {
            return List.of();
        }
        List<AdminUserDO> valid = new ArrayList<>();
        Set<Long> seenUserIds = new LinkedHashSet<>();
        for (AdminUserDO u : raw) {
            if (u == null || u.getId() == null || !seenUserIds.add(u.getId())) {
                continue;
            }
            Long tid = u.getTenantId();
            if (tid == null) {
                continue;
            }
            if (PLATFORM_TENANT_ID.equals(tid)) {
                if (allowPlatform) {
                    valid.add(u);
                }
                continue;
            }
            TenantDO t = TenantUtils.executeIgnore(() -> tenantService.getTenant(tid));
            if (t != null) {
                valid.add(u);
            }
        }
        return valid;
    }

    /** 多店命中时优先筛出在职且租户启用未过期的活跃账号；仅当全员不可用时保留原列表以透出准确禁用/过期报错 */
    private List<AdminUserDO> preferActiveUsers(List<AdminUserDO> users) {
        LocalDateTime now = LocalDateTime.now();
        List<AdminUserDO> active = new ArrayList<>();
        for (AdminUserDO u : users) {
            if (CommonStatusEnum.isDisable(u.getStatus())) {
                continue;
            }
            Long tid = u.getTenantId();
            if (PLATFORM_TENANT_ID.equals(tid)) {
                active.add(u);
                continue;
            }
            TenantDO t = TenantUtils.executeIgnore(() -> tenantService.getTenant(tid));
            if (t != null && CommonStatusEnum.ENABLE.getStatus().equals(t.getStatus())
                    && (t.getExpireTime() == null || !t.getExpireTime().isBefore(now))) {
                active.add(u);
            }
        }
        return active.isEmpty() ? users : active;
    }

    private boolean isSuperAdminInTenant(AdminUserDO u) {
        if (u == null || u.getId() == null || u.getTenantId() == null) return false;
        if (PLATFORM_TENANT_ID.equals(u.getTenantId())) return true;
        return Boolean.TRUE.equals(TenantUtils.execute(u.getTenantId(),
                () -> permissionService.hasAnyRoles(u.getId(), "super_admin")));
    }

    private boolean isPhoneAuthorizedForUser(String phone, AdminUserDO u) {
        if (phone.equals(StrUtil.trim(u.getMobile()))) {
            return true;
        }
        TenantDO tenant = tenantService.getTenant(u.getTenantId());
        if (tenant != null && phone.equals(StrUtil.trim(tenant.getContactMobile()))) {
            return true;
        }
        if (tenant != null && tenant.getContactUserId() != null) {
            AdminUserDO owner = userMapper.selectById(tenant.getContactUserId());
            return owner != null && phone.equals(StrUtil.trim(owner.getMobile()));
        }
        return false;
    }

    private Long resolveSpecifiedTenantId(String shopCode, String shopName) {
        if (StrUtil.isNotBlank(shopCode)) {
            BarShopSettingDO setting = shopSettingService.findByShopCodeIgnoreTenant(shopCode);
            return setting == null ? null : setting.getTenantId();
        }
        if (StrUtil.isNotBlank(shopName)) {
            String sn = shopName.trim();
            TenantDO tenant = TenantUtils.executeIgnore(() -> tenantService.getTenantByName(sn));
            if (tenant != null) {
                return tenant.getId();
            }
            // 兼容门店在门店设置中改过展示店名（仅唯一命中时返回，重名返回 null 强制走企业号选店）
            return shopSettingService.findSingleTenantIdByShopNameIgnoreTenant(sn);
        }
        return null;
    }

    private CommonResult<LoginRespVO> multiShopResult(List<AdminUserDO> users, String pickToken) {
        List<ShopChoiceVO> choices = new ArrayList<>();
        Set<Long> seenTenants = new LinkedHashSet<>();
        for (AdminUserDO u : users) {
            Long tid = u.getTenantId();
            if (tid == null || !seenTenants.add(tid)) {
                continue;
            }
            TenantDO t = TenantUtils.executeIgnore(() -> tenantService.getTenant(tid));
            if (t == null) {
                continue;
            }
            String sc = PLATFORM_TENANT_ID.equals(tid) ? "" : StrUtil.nullToEmpty(shopSettingService.ensureShopCodeForTenant(tid));
            String displayName = TenantUtils.execute(tid, () -> {
                BarShopSettingDO st = shopSettingService.get();
                return StrUtil.isNotBlank(st.getShopName()) ? st.getShopName() : t.getName();
            });
            ShopChoiceVO ch = new ShopChoiceVO();
            ch.setShopCode(sc);
            ch.setShopName(displayName);
            choices.add(ch);
        }
        LoginRespVO data = new LoginRespVO();
        data.setPickToken(pickToken);
        data.setShops(choices);
        CommonResult<LoginRespVO> r = new CommonResult<>();
        r.setCode(ACCOUNT_IN_MULTIPLE_SHOPS.getCode());
        r.setMsg("该账号在多家门店任职，请选择要进入的门店");
        r.setData(data);
        return r;
    }

    private String issueMultiShopPickToken(String scene, String phone, String clientIp, String wxOpenid, List<AdminUserDO> users) {
        String tids = users.stream().map(AdminUserDO::getTenantId).filter(Objects::nonNull)
                .distinct().map(String::valueOf).collect(Collectors.joining(","));
        String safeOpenid = wxOpenid == null ? "" : wxOpenid.replace("|", "");
        String payload = scene + "|" + phone + "|" + clientIp + "|" + tids + "|" + safeOpenid;
        return loginRateLimiter.issuePickToken(payload);
    }

    private CommonResult<LoginRespVO> finishPickTokenLogin(String expectedScene, String pickToken,
                                                           String shopCode, String shopName, String clientIp) {
        if (StrUtil.isBlank(shopCode) && StrUtil.isBlank(shopName)) {
            throw exception(AUTH_PICK_TOKEN_INVALID);
        }
        String payload = loginRateLimiter.consumePickToken(pickToken);
        if (StrUtil.isBlank(payload)) {
            throw exception(AUTH_PICK_TOKEN_INVALID);
        }
        String[] parts = payload.split("\\|", -1);
        if (parts.length < 5 || !expectedScene.equals(parts[0]) || !clientIp.equals(parts[2])) {
            throw exception(AUTH_PICK_TOKEN_INVALID);
        }
        String phone = parts[1];
        Set<Long> allowedTenants = Arrays.stream(parts[3].split(","))
                .filter(StrUtil::isNotBlank)
                .map(Long::valueOf)
                .collect(Collectors.toSet());
        String wxOpenid = StrUtil.blankToDefault(parts[4], null);

        Long targetTenantId = resolveSpecifiedTenantId(shopCode, shopName);
        if (targetTenantId == null || targetTenantId <= PLATFORM_TENANT_ID || !allowedTenants.contains(targetTenantId)) {
            throw exception(AUTH_PICK_TOKEN_INVALID);
        }
        loginRateLimiter.checkAllowed(targetTenantId, phone, clientIp);
        List<AdminUserDO> matched = findMatchingUsersByVerifiedMobile(phone, shopCode, shopName);
        if (matched.size() != 1) {
            throw exception(AUTH_MOBILE_NOT_FOUND);
        }
        LoginRespVO resp = issueTokenForVerifiedUser(matched.get(0), phone, clientIp, wxOpenid);
        loginRateLimiter.clearOnSuccess(targetTenantId, phone, clientIp);
        return success(resp);
    }

    private LoginRespVO issueTokenForVerifiedUser(AdminUserDO matchedUser, String verifiedPhone,
                                                  String clientIp, String optionalWxOpenid) {
        Long tenantId = matchedUser.getTenantId();
        if (tenantId == null || tenantId <= PLATFORM_TENANT_ID) {
            throw exception(AUTH_MOBILE_NOT_FOUND);
        }
        return TenantUtils.execute(tenantId, () -> DataPermissionUtils.executeIgnore(() -> {
            tenantService.validTenant(tenantId);
            AdminUserDO fresh = userMapper.selectById(matchedUser.getId());
            if (fresh == null || !verifiedPhone.equals(StrUtil.trim(fresh.getMobile()))) {
                throw exception(AUTH_MOBILE_NOT_FOUND);
            }
            if (permissionService.hasAnyRoles(fresh.getId(), "super_admin")) {
                throw exception(AUTH_MOBILE_NOT_FOUND);
            }
            if (CommonStatusEnum.isDisable(fresh.getStatus())) {
                throw exception(AUTH_LOGIN_USER_DISABLED);
            }
            userService.updateUserLogin(fresh.getId(), clientIp);
            if (StrUtil.isNotBlank(optionalWxOpenid)) {
                staffService.bindWxOpenid(fresh.getId(), optionalWxOpenid);
            }
            OAuth2AccessTokenDO token = oauth2TokenService.createAccessToken(
                    fresh.getId(), UserTypeEnum.ADMIN.getValue(), OAuth2ClientConstants.CLIENT_ID_DEFAULT, null);
            boolean isOwner = permissionService.hasAnyRoles(fresh.getId(), "tenant_admin");
            boolean mustChange = !isOwner && staffService.mustChangePassword(fresh.getId());
            if (mustChange) {
                loginRateLimiter.grantFirstPwdWithoutOld(token.getAccessToken(), fresh.getId());
            }
            LoginRespVO respVO = new LoginRespVO();
            respVO.setUserId(fresh.getId());
            respVO.setAccessToken(token.getAccessToken());
            respVO.setRefreshToken(token.getRefreshToken());
            respVO.setExpiresTime(token.getExpiresTime());
            respVO.setTenantId(tenantId);
            respVO.setPlatform(false);
            respVO.setMustChangePassword(mustChange);
            respVO.setCanSetPwdWithoutOld(mustChange);
            return respVO;
        }));
    }

    private static String extractBearerToken(HttpServletRequest req) {
        if (req == null) return null;
        String auth = req.getHeader("Authorization");
        if (auth != null && auth.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return auth.substring(7).trim();
        }
        return null;
    }

    /**
     * 1.0.0 Batch 1（Helium P1-#6）+ v1.3.3 L3 加固：
     * 1. 仅来源 remoteAddr 为受信任内网/本机反代时才解析转发头，防外网直连伪造 XFF 绕过限流；
     * 2. 优先从 X-Forwarded-For 右侧取首个非受信任反代 IP（Caddy/Nginx 默认追加真实对端到右侧，
     *    免疫客户端伪造左侧 XFF 以及在标准反代下伪造 X-Real-IP 绕过限流）；
     * 3. 仅当 X-Forwarded-For 缺失或无合法 IP 时才回退 X-Real-IP。
     */
    public static String clientIp(HttpServletRequest req) {
        if (req == null) return "unknown";
        String remote = normalizeIp(req.getRemoteAddr());
        if (isTrustedProxy(remote)) {
            String xff = req.getHeader("X-Forwarded-For");
            if (xff != null && !xff.isBlank()) {
                String[] parts = xff.split(",");
                for (int i = parts.length - 1; i >= 0; i--) {
                    String cand = normalizeIp(parts[i]);
                    if (isValidIp(cand) && !isTrustedProxy(cand)) {
                        return cand;
                    }
                }
                for (int i = parts.length - 1; i >= 0; i--) {
                    String cand = normalizeIp(parts[i]);
                    if (isValidIp(cand)) {
                        return cand;
                    }
                }
            }
            String realIp = normalizeIp(req.getHeader("X-Real-IP"));
            if (isValidIp(realIp)) {
                return realIp;
            }
        }
        return isValidIp(remote) ? remote : "unknown";
    }

    private static String normalizeIp(String raw) {
        if (raw == null) return "";
        String ip = raw.trim();
        if (ip.regionMatches(true, 0, "::ffff:", 0, 7)) {
            ip = ip.substring(7);
        }
        return ip;
    }

    private static boolean isTrustedProxy(String ip) {
        String norm = normalizeIp(ip);
        if (norm.isEmpty()) return false;
        return "127.0.0.1".equals(norm) || "::1".equals(norm) || "0:0:0:0:0:0:0:1".equals(norm)
                || norm.startsWith("10.") || norm.startsWith("192.168.")
                || norm.matches("^172\\.(1[6-9]|2[0-9]|3[0-1])\\..*");
    }

    private static boolean isValidIp(String ip) {
        return ip != null && ip.trim().matches("[0-9a-fA-F.:]{3,45}");
    }

    @Data
    public static class LoginReqVO {
        @NotBlank(message = "请填账号或手机号")
        private String username;
        @NotBlank(message = "请填密码")
        private String password;
        private String shopCode;
        private String shopName;
        private String captchaVerification;
    }

    @Data
    public static class PhoneSendVO {
        @NotBlank(message = "请填手机号")
        @Pattern(regexp = "^1\\d{10}$", message = "请填 11 位有效手机号")
        private String phone;
    }

    @Data
    public static class SmsLoginReqVO {
        private String phone;
        private String code;
        private String shopCode;
        private String shopName;
        private String pickToken;
    }

    @Data
    public static class WxPhoneLoginReqVO {
        private String code;
        private String phoneCode;
        private String shopCode;
        private String shopName;
        private String pickToken;
    }

    @Data
    public static class StaffRegisterVO {
        @Size(max = 16, message = "企业号格式不正确")
        private String shopCode;
        @NotBlank(message = "请填姓名")
        @Size(max = 20, message = "姓名最多 20 个字")
        private String nickname;
        @NotBlank(message = "请填 11 位手机号")
        @Pattern(regexp = "^1\\d{10}$", message = "请填 11 位有效手机号")
        private String mobile;
        /** 1.4.0 #15：短信验证码非必填；留空免短信提交但不绑微信，填了则先校验再绑微信 */
        @Size(max = 12, message = "验证码格式不正确")
        private String smsCode;
        private Long deptId;
        private Long positionId;
        private String wxCode;
        /** 1.6.0 #19 职位注册码防篡改签名（扫码注册必填，后端强验与 shopCode+positionId 匹配） */
        @Size(max = 32, message = "注册码签名格式不正确")
        private String posSig;
        /** 1.6.0 #19 紧凑职位注册码 scene（含防篡改签名与可选锁定部门） */
        @Size(max = 64, message = "注册码参数格式不正确")
        private String scene;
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
        /** 多店兼职账号解锁时必传企业号或 tenantId，防跨租户解锁 */
        private String shopCode;
        private Long tenantId;
    }

    @Data
    public static class ShopChoiceVO {
        private String shopCode;
        private String shopName;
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
        /** 已通过短信/微信手机号登录且需首设密码时为 true，改密页可免填未知原密码 */
        private Boolean canSetPwdWithoutOld;
        /** 多店选择时回传的一次性凭证（仅 sms-login / wx-phone-login 使用） */
        private String pickToken;
        /** 多店匹配时下发的脱敏门店列表 */
        private List<ShopChoiceVO> shops;
    }

    @Data
    public static class PasswordVO {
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
