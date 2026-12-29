package cn.iocoder.yudao.module.bar.service;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.common.enums.CommonStatusEnum;
import cn.iocoder.yudao.framework.datapermission.core.util.DataPermissionUtils;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.*;
import cn.iocoder.yudao.module.bar.dal.mysql.*;
import cn.iocoder.yudao.module.bar.service.BarPermService.Perms;
import cn.iocoder.yudao.module.system.controller.admin.user.vo.user.UserSaveReqVO;
import cn.iocoder.yudao.module.system.dal.dataobject.tenant.TenantDO;
import cn.iocoder.yudao.module.system.dal.dataobject.user.AdminUserDO;
import cn.iocoder.yudao.module.system.dal.mysql.user.AdminUserMapper;
import cn.iocoder.yudao.module.system.service.tenant.TenantService;
import cn.iocoder.yudao.module.system.service.user.AdminUserService;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 1.3.0 Slice 6B（L3 终审全量加固）：员工自主注册与员工入职审批服务。
 *
 * 硬安全与并发红线：
 * 1. 公开查店（shop-lookup）只返回脱敏店名与部门/职位 ID+名称，全量走 IP 防枚举限流。
 * 2. 公开注册（staff-register）先验短信验证码再查店与查重，防止未鉴权枚举门店或员工手机号。
 * 3. 管理入口全部校验 extPerms.workbenchModules 白名单（非空时须含 "staff_mgr"）；受限主管列表严格过滤可见部门与职位范围，绝不泄露跨部门明文手机号。
 * 4. deptId == null 一律解析为默认部门再做部门范围校验，杜绝受限主管劫持「总经办」申请。
 * 5. 审批外层持跨店手机号互斥锁 + 内层单事务持门店锁 lockShopSettingForUpdate()，方案 A 纯字母数字 username 分配（无下划线），保留 fail-closed 哨兵 [-1L] 防反向扩权。
 */
@Slf4j
@Service
public class BarStaffApplyService {

    /** 1.4.0 #15 (Helium P0-4)：免短信未验证申请待审池独立上限（绝不阻塞已验短信真员工） */
    public static final int UNVERIFIED_PENDING_POOL_CAP = 50;
    /** 1.4.0 #17：单次批量审批/拒绝/恢复最大条数 */
    public static final int BATCH_MAX_SIZE = 50;

    @Resource
    private BarShopSettingService shopSettingService;
    @Resource
    private BarStaffApplyMapper applyMapper;
    @Resource
    private BarDeptMapper barDeptMapper;
    @Resource
    private BarPositionMapper positionMapper;
    @Resource
    private BarStaffMapper staffMapper;
    @Resource
    private AdminUserMapper userMapper;
    @Resource
    private AdminUserService userService;
    @Resource
    private TenantService tenantService;
    @Resource
    private BarPermService permService;
    @Resource
    private BarStaffService staffService;
    @Resource
    private BarDeptService deptService;
    @Resource
    private BarSmsCodeService smsCodeService;
    @Resource
    private BarLoginRateLimiter loginRateLimiter;
    @Resource
    private BarWxCodeService wxCodeService;
    @Resource
    private BarStaffOpLogService opLogService;
    @Resource
    private TransactionTemplate transactionTemplate;

    // ========== 公开：凭企业号查店 + 员工自主注册 ==========

    public ShopLookupVO shopLookup(String rawShopCode, String clientIp) {
        loginRateLimiter.checkShopLookupAllowed(clientIp);
        String code = BarShopSettingService.normalizeShopCode(rawShopCode);
        if (code == null) {
            loginRateLimiter.recordShopLookup(clientIp, true);
            throw exception(SHOP_CODE_INVALID);
        }
        BarShopSettingDO setting = shopSettingService.findByShopCodeIgnoreTenant(code);
        if (setting == null || setting.getTenantId() == null || setting.getTenantId() <= 1L) {
            loginRateLimiter.recordShopLookup(clientIp, true);
            throw exception(SHOP_CODE_INVALID);
        }
        TenantDO tenant = TenantUtils.executeIgnore(() -> tenantService.getTenant(setting.getTenantId()));
        if (!isTenantOpenForRegister(tenant, setting)) {
            loginRateLimiter.recordShopLookup(clientIp, true);
            throw exception(SHOP_CODE_INVALID);
        }
        loginRateLimiter.recordShopLookup(clientIp, false);

        Long tid = setting.getTenantId();
        return TenantUtils.execute(tid, () -> {
            ShopLookupVO vo = new ShopLookupVO();
            vo.setShopCode(code);
            vo.setShopName(StrUtil.isNotBlank(setting.getShopName()) ? setting.getShopName() : tenant.getName());
            List<BarDeptDO> depts = barDeptMapper.selectList(new LambdaQueryWrapperX<BarDeptDO>()
                    .orderByAsc(BarDeptDO::getSort).orderByAsc(BarDeptDO::getId));
            vo.setDepts(depts.stream().map(d -> new SimpleOptionVO(d.getId(), d.getName())).toList());
            List<BarPositionDO> positions = positionMapper.selectList(new LambdaQueryWrapperX<BarPositionDO>()
                    .orderByAsc(BarPositionDO::getSort).orderByAsc(BarPositionDO::getId));
            vo.setPositions(positions.stream().map(p -> new SimpleOptionVO(p.getId(), p.getName())).toList());
            return vo;
        });
    }

    public Long submitRegister(StaffRegisterCmd cmd, String clientIp) {
        if (cmd == null) {
            throw invalidParamException("注册信息不能为空");
        }
        loginRateLimiter.checkAndRecordStaffRegister(clientIp);

        String code = BarShopSettingService.normalizeShopCode(cmd.shopCode());
        if (code == null) {
            throw exception(SHOP_CODE_INVALID);
        }
        String nickname = StrUtil.trim(cmd.nickname());
        if (StrUtil.isBlank(nickname) || nickname.length() > 20) {
            throw invalidParamException("请填写 1 到 20 字的姓名");
        }
        String mobile = StrUtil.trim(cmd.mobile());
        if (!mobile.matches("1\\d{10}")) {
            throw exception(SMS_PHONE_INVALID);
        }

        // 1.4.0 #15 (K7 + Helium P0-4 + Carbon P1-6)：先验企业号（接入 shop-lookup 错码防爆破）+ 只读前置频控，再核销一次性短信验证码，避免限流/错码白烧真员工验证码
        loginRateLimiter.checkShopLookupAllowed(clientIp);
        BarShopSettingDO setting = shopSettingService.findByShopCodeIgnoreTenant(code);
        if (setting == null || setting.getTenantId() == null || setting.getTenantId() <= 1L) {
            loginRateLimiter.recordShopLookup(clientIp, true);
            throw exception(SHOP_CODE_INVALID);
        }
        TenantDO tenant = TenantUtils.executeIgnore(() -> tenantService.getTenant(setting.getTenantId()));
        if (!isTenantOpenForRegister(tenant, setting)) {
            loginRateLimiter.recordShopLookup(clientIp, true);
            throw exception(SHOP_CODE_INVALID);
        }

        Long tenantId = setting.getTenantId();
        String rawSmsCode = StrUtil.trim(cmd.smsCode());
        boolean smsVerified = StrUtil.isNotBlank(rawSmsCode);
        // 只读前置频控检查（未超限才消耗一次性短信验证码）
        loginRateLimiter.checkStaffRegisterTenantAllowed(tenantId, clientIp, mobile, smsVerified);
        if (smsVerified) {
            smsCodeService.verify(BarSmsCodeService.SCENE_STAFF_REGISTER, mobile, rawSmsCode);
        }
        // 门店维度双重频控记账：(ip + tenantId) 5次/分 & 20次/时 + 免短信 (mobile + tenantId) 24h ≤ 3 次
        loginRateLimiter.checkAndRecordStaffRegisterTenant(tenantId, clientIp, mobile, smsVerified);

        String wxOpenid = null;
        if (smsVerified && StrUtil.isNotBlank(cmd.wxCode())) {
            try {
                wxOpenid = wxCodeService.jscode2OpenId(cmd.wxCode());
            } catch (Exception e) {
                if (wxCodeService.isConfigured()) {
                    throw e;
                }
            }
        }
        String trimmedOpenid = smsVerified ? StrUtil.blankToDefault(StrUtil.trim(wxOpenid), null) : null;
        if (trimmedOpenid != null && trimmedOpenid.length() > 64) {
            trimmedOpenid = null;
        }
        final String finalWxOpenid = trimmedOpenid;
        final boolean finalSmsVerified = smsVerified;

        return TenantUtils.execute(tenantId, () -> transactionTemplate.execute(tx -> {
            shopSettingService.lockShopSettingForUpdate();

            Long deptId = cmd.deptId();
            if (deptId != null && deptId > 0) {
                BarDeptDO dept = barDeptMapper.selectById(deptId);
                if (dept == null) {
                    throw exception(STAFF_APPLY_DEPT_INVALID);
                }
            } else {
                deptId = null;
            }

            Long positionId = cmd.positionId();
            List<BarPositionDO> positions = positionMapper.selectList(new LambdaQueryWrapperX<BarPositionDO>()
                    .orderByAsc(BarPositionDO::getSort).orderByAsc(BarPositionDO::getId));
            if (positionId != null && positionId > 0) {
                final Long targetPosId = positionId;
                boolean exists = positions.stream().anyMatch(p -> targetPosId.equals(p.getId()));
                if (!exists) {
                    throw exception(STAFF_APPLY_POSITION_INVALID);
                }
            } else if (!positions.isEmpty()) {
                throw exception(STAFF_APPLY_POSITION_REQUIRED);
            } else {
                positionId = null;
            }

            // Helium P1-1：免短信路径在查重前先校 50 条未验池上限，杜绝池满态下通过错误码差异枚举在职/待审手机号
            if (!finalSmsVerified) {
                Long unverifiedCnt = applyMapper.selectCount(new LambdaQueryWrapperX<BarStaffApplyDO>()
                        .eq(BarStaffApplyDO::getStatus, BarStaffApplyDO.STATUS_PENDING)
                        .eq(BarStaffApplyDO::getSmsVerified, false));
                if (unverifiedCnt != null && unverifiedCnt >= UNVERIFIED_PENDING_POOL_CAP) {
                    throw exception(STAFF_APPLY_POOL_FULL);
                }
            }

            if (hasShopUserWithMobile(mobile)) {
                throw exception(finalSmsVerified ? STAFF_APPLY_MOBILE_EXISTS : STAFF_APPLY_UNVERIFIED_SUBMIT_FAILED);
            }

            List<BarStaffApplyDO> existingPending = applyMapper.selectList(new LambdaQueryWrapperX<BarStaffApplyDO>()
                    .eq(BarStaffApplyDO::getMobile, mobile)
                    .eq(BarStaffApplyDO::getStatus, BarStaffApplyDO.STATUS_PENDING)
                    .orderByDesc(BarStaffApplyDO::getId));
            if (!existingPending.isEmpty()) {
                if (!finalSmsVerified) {
                    // 无短信防扫号：撞已有账号与撞已有待审返回完全一致的收敛错误码与文案
                    throw exception(STAFF_APPLY_UNVERIFIED_SUBMIT_FAILED);
                }
                boolean hasVerifiedPending = existingPending.stream().anyMatch(r -> Boolean.TRUE.equals(r.getSmsVerified()));
                if (hasVerifiedPending) {
                    throw exception(STAFF_APPLY_ALREADY_PENDING);
                }
                // 防池饿死与防占坑：已验短信真员工自动覆盖替换同手机号的未验短信垃圾单
                BarStaffApplyDO target = existingPending.get(0);
                applyMapper.update(null, new LambdaUpdateWrapper<BarStaffApplyDO>()
                        .eq(BarStaffApplyDO::getId, target.getId())
                        .set(BarStaffApplyDO::getShopCode, code)
                        .set(BarStaffApplyDO::getNickname, nickname)
                        .set(BarStaffApplyDO::getWxOpenid, finalWxOpenid)
                        .set(BarStaffApplyDO::getSmsVerified, true)
                        .set(BarStaffApplyDO::getDeptId, deptId)
                        .set(BarStaffApplyDO::getPositionId, positionId)
                        .set(BarStaffApplyDO::getRejectReason, ""));
                for (int i = 1; i < existingPending.size(); i++) {
                    applyMapper.deleteById(existingPending.get(i).getId());
                }
                return target.getId();
            }

            BarStaffApplyDO row = new BarStaffApplyDO();
            row.setShopCode(code);
            row.setNickname(nickname);
            row.setMobile(mobile);
            row.setWxOpenid(finalWxOpenid);
            row.setSmsVerified(finalSmsVerified);
            row.setDeptId(deptId);
            row.setPositionId(positionId);
            row.setStatus(BarStaffApplyDO.STATUS_PENDING);
            applyMapper.insert(row);
            return row.getId();
        }));
    }

    // ========== 门店后台：入职申请列表、修改、通过、拒绝、恢复 ==========

    public ApplyListVO listApplies(Integer status) {
        Perms me = requireStaffAdmin(true);
        int targetStatus = Integer.valueOf(BarStaffApplyDO.STATUS_REJECTED).equals(status)
                ? BarStaffApplyDO.STATUS_REJECTED : BarStaffApplyDO.STATUS_PENDING;

        List<BarDeptDO> allDepts = deptService.listAllReadOnly();
        Long defaultDeptId = resolveDefaultDeptIdFromList(allDepts);
        Map<Long, String> deptMap = allDepts.stream()
                .collect(Collectors.toMap(BarDeptDO::getId, BarDeptDO::getName, (a, b) -> a));
        Map<Long, BarPositionDO> posMap = positionMapper.selectList().stream()
                .collect(Collectors.toMap(BarPositionDO::getId, Function.identity(), (a, b) -> a));
        Set<Long> myAllowedDepts = resolveMyAllowedDeptSet(me);

        List<BarStaffApplyDO> allPending = applyMapper.selectList(new LambdaQueryWrapperX<BarStaffApplyDO>()
                .eq(BarStaffApplyDO::getStatus, BarStaffApplyDO.STATUS_PENDING)
                .orderByDesc(BarStaffApplyDO::getId));
        List<BarStaffApplyDO> allRejected = applyMapper.selectList(new LambdaQueryWrapperX<BarStaffApplyDO>()
                .eq(BarStaffApplyDO::getStatus, BarStaffApplyDO.STATUS_REJECTED)
                .orderByDesc(BarStaffApplyDO::getId));

        // 受限主管严格只看自己可见部门与不高于自身职位的申请，杜绝跨部门明文手机号泄露
        List<BarStaffApplyDO> visiblePending = filterVisibleApplies(me, allPending, defaultDeptId, myAllowedDepts, posMap);
        List<BarStaffApplyDO> visibleRejected = filterVisibleApplies(me, allRejected, defaultDeptId, myAllowedDepts, posMap);
        List<BarStaffApplyDO> targetRows = targetStatus == BarStaffApplyDO.STATUS_REJECTED ? visibleRejected : visiblePending;

        Map<Long, String> reviewerNames = new HashMap<>();
        Set<Long> reviewerIds = targetRows.stream().map(BarStaffApplyDO::getReviewedBy)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        if (!reviewerIds.isEmpty()) {
            DataPermissionUtils.executeIgnore(() -> {
                for (AdminUserDO u : userMapper.selectBatchIds(reviewerIds)) {
                    reviewerNames.put(u.getId(), u.getNickname());
                }
            });
        }

        List<StaffApplyVO> out = targetRows.stream().map(r -> {
            StaffApplyVO vo = new StaffApplyVO();
            vo.setId(r.getId());
            vo.setShopCode(r.getShopCode());
            vo.setNickname(r.getNickname());
            vo.setMobile(r.getMobile());
            vo.setHasWxBound(StrUtil.isNotBlank(r.getWxOpenid()));
            vo.setSmsVerified(Boolean.TRUE.equals(r.getSmsVerified()));
            Long effDeptId = r.getDeptId() != null ? r.getDeptId() : defaultDeptId;
            vo.setDeptId(r.getDeptId());
            vo.setDeptName(effDeptId == null ? BarDeptService.DEFAULT_DEPT_NAME : deptMap.getOrDefault(effDeptId, BarDeptService.DEFAULT_DEPT_NAME));
            vo.setPositionId(r.getPositionId());
            BarPositionDO pos = r.getPositionId() == null ? null : posMap.get(r.getPositionId());
            vo.setPositionName(pos == null ? "未选职位" : pos.getName());
            vo.setStatus(r.getStatus());
            vo.setReviewedBy(r.getReviewedBy());
            vo.setReviewedByName(r.getReviewedBy() == null ? null : reviewerNames.get(r.getReviewedBy()));
            vo.setReviewedAt(r.getReviewedAt());
            vo.setRejectReason(r.getRejectReason());
            vo.setCreatedUserId(r.getCreatedUserId());
            vo.setCreateTime(r.getCreateTime());
            vo.setEditable(!me.isReadOnly() && canManageApply(me, pos, effDeptId, myAllowedDepts));
            return vo;
        }).toList();

        ApplyListVO res = new ApplyListVO();
        res.setList(out);
        res.setPendingCount(visiblePending.size());
        res.setRejectedCount(visibleRejected.size());
        return res;
    }

    @Transactional(rollbackFor = Exception.class)
    public void updateApply(UpdateApplyCmd cmd) {
        Perms me = requireStaffAdmin(false);
        if (cmd == null || cmd.id() == null) {
            throw exception(STAFF_APPLY_NOT_EXISTS);
        }
        String nickname = StrUtil.trim(cmd.nickname());
        if (StrUtil.isBlank(nickname) || nickname.length() > 20) {
            throw invalidParamException("请填写 1 到 20 字的姓名");
        }
        String mobile = StrUtil.trim(cmd.mobile());
        if (!mobile.matches("1\\d{10}")) {
            throw exception(SMS_PHONE_INVALID);
        }
        shopSettingService.lockShopSettingForUpdate();
        BarStaffApplyDO row = applyMapper.selectById(cmd.id());
        if (row == null) {
            throw exception(STAFF_APPLY_NOT_EXISTS);
        }
        if (!Integer.valueOf(BarStaffApplyDO.STATUS_PENDING).equals(row.getStatus())) {
            throw exception(STAFF_APPLY_STATUS_INVALID);
        }
        requireCanManageExisting(me, row);

        Long deptId = cmd.deptId();
        Long effectiveTargetDept;
        if (deptId != null && deptId > 0) {
            if (barDeptMapper.selectById(deptId) == null) {
                throw exception(STAFF_APPLY_DEPT_INVALID);
            }
            effectiveTargetDept = deptId;
        } else {
            deptId = null;
            effectiveTargetDept = resolveDefaultDeptIdReadOnly();
        }
        requireDeptWithinScopeStrict(me, effectiveTargetDept);

        Long positionId = cmd.positionId();
        if (positionId != null && positionId > 0) {
            BarPositionDO targetPos = positionMapper.selectById(positionId);
            if (targetPos == null) {
                throw exception(STAFF_APPLY_POSITION_INVALID);
            }
            if (!me.isOwner() && !permService.within(me, targetPos)) {
                throw exception(POSITION_ABOVE_ME);
            }
        } else {
            positionId = null;
        }

        assertMobileNotInShopUsers(mobile);
        assertNoPendingApplyForMobile(mobile, row.getId());

        boolean mobileChanged = !mobile.equals(StrUtil.trim(row.getMobile()));
        LambdaUpdateWrapper<BarStaffApplyDO> uw = new LambdaUpdateWrapper<BarStaffApplyDO>()
                .eq(BarStaffApplyDO::getId, row.getId())
                .set(BarStaffApplyDO::getNickname, nickname)
                .set(BarStaffApplyDO::getMobile, mobile)
                .set(BarStaffApplyDO::getDeptId, deptId)
                .set(BarStaffApplyDO::getPositionId, positionId);
        // 更换手机号后清空旧微信绑定并撤销旧短信验证标记，防旧申请人 openid 错绑给新号员工
        if (mobileChanged) {
            uw.set(BarStaffApplyDO::getWxOpenid, null);
            uw.set(BarStaffApplyDO::getSmsVerified, false);
        }
        applyMapper.update(null, uw);
        opLogService.record(BarStaffOpLogDO.ACT_STAFF_PERM, row.getId(),
                "修改入职申请「" + nickname + "」信息");
    }

    public ApproveResult approveApply(Long id) {
        Perms me = requireStaffAdmin(false);
        if (id == null) {
            throw exception(STAFF_APPLY_NOT_EXISTS);
        }
        BarStaffApplyDO pre = applyMapper.selectById(id);
        if (pre == null) {
            throw exception(STAFF_APPLY_NOT_EXISTS);
        }
        String preMobile = StrUtil.trim(pre.getMobile());
        if (!preMobile.matches("1\\d{10}")) {
            throw exception(SMS_PHONE_INVALID);
        }
        // 外层先持跨店手机号互斥锁，串行化跨店同毫秒并发审批同一手机号的全局 username 分配
        return staffService.withGlobalMobileLock(preMobile, () ->
                transactionTemplate.execute(tx -> approveApplyInTx(id, preMobile, me)));
    }

    private ApproveResult approveApplyInTx(Long id, String lockedMobile, Perms me) {
        shopSettingService.lockShopSettingForUpdate();
        BarStaffApplyDO row = applyMapper.selectById(id);
        if (row == null) {
            throw exception(STAFF_APPLY_NOT_EXISTS);
        }
        if (!Integer.valueOf(BarStaffApplyDO.STATUS_PENDING).equals(row.getStatus())) {
            throw exception(STAFF_APPLY_STATUS_INVALID);
        }
        String mobile = StrUtil.trim(row.getMobile());
        if (!mobile.equals(lockedMobile)) {
            // 极端并发下在拿锁间隙有人改了手机号，要求重提交
            throw exception(REQUEST_ID_REUSED);
        }
        if (row.getPositionId() == null) {
            throw exception(STAFF_APPLY_POSITION_REQUIRED);
        }
        BarPositionDO pos = positionMapper.selectById(row.getPositionId());
        if (pos == null) {
            throw exception(STAFF_APPLY_POSITION_INVALID);
        }
        if (!me.isOwner() && !permService.within(me, pos)) {
            throw exception(POSITION_ABOVE_ME);
        }

        Long resolvedDeptId;
        if (row.getDeptId() != null && row.getDeptId() > 0) {
            if (barDeptMapper.selectById(row.getDeptId()) == null) {
                throw exception(STAFF_APPLY_DEPT_INVALID);
            }
            resolvedDeptId = row.getDeptId();
        } else {
            resolvedDeptId = deptService.ensureDefaultDept();
        }
        requireDeptWithinScopeStrict(me, resolvedDeptId);

        assertMobileNotInShopUsers(mobile);
        staffService.requireQuota();

        // 方案 A（纯字母数字无下划线）：保留 system_users.username 全平台唯一
        // 1.3.1 P1-1：严禁使用可猜测的手机号前 6 位，统一改为 8 位 SecureRandom 强随机临时密码并一次性回传给审批人
        String shopCode = StrUtil.blankToDefault(StrUtil.trim(shopSettingService.ensureShopCode()), row.getShopCode());
        String username = staffService.resolveGlobalUniqueUsername(mobile, shopCode);
        String initPassword = BarStaffService.generateTempPassword();

        UserSaveReqVO reqVO = new UserSaveReqVO();
        reqVO.setUsername(username);
        reqVO.setPassword(initPassword);
        reqVO.setNickname(row.getNickname().trim());
        reqVO.setMobile(mobile);
        reqVO.setPostIds(Collections.emptySet());
        Long newUserId = DataPermissionUtils.executeIgnore(() -> userService.createUser(reqVO));

        // 保留 fail-closed 哨兵 [-1L]，绝不坍缩为 null 反向扩权成全店权限
        String inheritDeptJson = inheritScopeJsonSafely(me.isOwner(), me.getViewDeptIds());
        String inheritCatJson = inheritScopeJsonSafely(me.isOwner(), me.getViewCategoryIds());

        // Helium P2-2 纵深防线：仅 smsVerified=true 的申请才允许写入 wx_openid
        String openidToBind = Boolean.TRUE.equals(row.getSmsVerified()) ? row.getWxOpenid() : null;
        String staffNo = insertStaffWithRetry(newUserId, pos, resolvedDeptId, inheritDeptJson, inheritCatJson, openidToBind);

        Long reviewerId = SecurityFrameworkUtils.getLoginUserId();
        int updated = applyMapper.update(null, new LambdaUpdateWrapper<BarStaffApplyDO>()
                .eq(BarStaffApplyDO::getId, row.getId())
                .eq(BarStaffApplyDO::getStatus, BarStaffApplyDO.STATUS_PENDING)
                .set(BarStaffApplyDO::getStatus, BarStaffApplyDO.STATUS_APPROVED)
                .set(BarStaffApplyDO::getReviewedBy, reviewerId)
                .set(BarStaffApplyDO::getReviewedAt, LocalDateTime.now())
                .set(BarStaffApplyDO::getCreatedUserId, newUserId));
        if (updated != 1) {
            throw exception(STAFF_APPLY_STATUS_INVALID);
        }

        opLogService.record(BarStaffOpLogDO.ACT_STAFF_PERM, newUserId,
                "审批通过员工「" + row.getNickname() + "」入职（工号 " + staffNo + "）");
        return new ApproveResult(newUserId, row.getNickname(), username, mobile, staffNo, initPassword);
    }

    @Transactional(rollbackFor = Exception.class)
    public void rejectApply(Long id, String rejectReason) {
        Perms me = requireStaffAdmin(false);
        rejectApplyInTx(id, rejectReason, me);
    }

    private void rejectApplyInTx(Long id, String rejectReason, Perms me) {
        if (id == null) {
            throw exception(STAFF_APPLY_NOT_EXISTS);
        }
        shopSettingService.lockShopSettingForUpdate();
        BarStaffApplyDO row = applyMapper.selectById(id);
        if (row == null) {
            throw exception(STAFF_APPLY_NOT_EXISTS);
        }
        if (!Integer.valueOf(BarStaffApplyDO.STATUS_PENDING).equals(row.getStatus())) {
            throw exception(STAFF_APPLY_STATUS_INVALID);
        }
        requireCanManageExisting(me, row);

        String reason = StrUtil.trim(rejectReason);
        if (reason != null && reason.length() > 200) {
            reason = reason.substring(0, 200);
        }
        applyMapper.update(null, new LambdaUpdateWrapper<BarStaffApplyDO>()
                .eq(BarStaffApplyDO::getId, row.getId())
                .eq(BarStaffApplyDO::getStatus, BarStaffApplyDO.STATUS_PENDING)
                .set(BarStaffApplyDO::getStatus, BarStaffApplyDO.STATUS_REJECTED)
                .set(BarStaffApplyDO::getReviewedBy, SecurityFrameworkUtils.getLoginUserId())
                .set(BarStaffApplyDO::getReviewedAt, LocalDateTime.now())
                .set(BarStaffApplyDO::getRejectReason, StrUtil.nullToEmpty(reason)));
        opLogService.record(BarStaffOpLogDO.ACT_STAFF_PERM, row.getId(),
                "拒绝员工「" + row.getNickname() + "」入职申请");
    }

    @Transactional(rollbackFor = Exception.class)
    public void restoreApply(Long id) {
        Perms me = requireStaffAdmin(false);
        restoreApplyInTx(id, me);
    }

    private void restoreApplyInTx(Long id, Perms me) {
        if (id == null) {
            throw exception(STAFF_APPLY_NOT_EXISTS);
        }
        shopSettingService.lockShopSettingForUpdate();
        BarStaffApplyDO row = applyMapper.selectById(id);
        if (row == null) {
            throw exception(STAFF_APPLY_NOT_EXISTS);
        }
        if (!Integer.valueOf(BarStaffApplyDO.STATUS_REJECTED).equals(row.getStatus())) {
            throw exception(STAFF_APPLY_STATUS_INVALID);
        }
        requireCanManageExisting(me, row);

        assertMobileNotInShopUsers(row.getMobile());
        assertNoPendingApplyForMobile(row.getMobile(), row.getId());
        // Helium P2-1：恢复未验短信申请时同步守卫 50 条未验池上限
        if (!Boolean.TRUE.equals(row.getSmsVerified())) {
            Long unverifiedCnt = applyMapper.selectCount(new LambdaQueryWrapperX<BarStaffApplyDO>()
                    .eq(BarStaffApplyDO::getStatus, BarStaffApplyDO.STATUS_PENDING)
                    .eq(BarStaffApplyDO::getSmsVerified, false));
            if (unverifiedCnt != null && unverifiedCnt >= UNVERIFIED_PENDING_POOL_CAP) {
                throw exception(STAFF_APPLY_POOL_FULL);
            }
        }

        applyMapper.update(null, new LambdaUpdateWrapper<BarStaffApplyDO>()
                .eq(BarStaffApplyDO::getId, row.getId())
                .eq(BarStaffApplyDO::getStatus, BarStaffApplyDO.STATUS_REJECTED)
                .set(BarStaffApplyDO::getStatus, BarStaffApplyDO.STATUS_PENDING)
                .set(BarStaffApplyDO::getReviewedBy, null)
                .set(BarStaffApplyDO::getReviewedAt, null)
                .set(BarStaffApplyDO::getRejectReason, ""));
        opLogService.record(BarStaffOpLogDO.ACT_STAFF_PERM, row.getId(),
                "将已拒绝申请「" + row.getNickname() + "」恢复待审批");
    }

    /** 1.4.0 #17：专供仅含 staff_apply 权限的审批员获取受范围收窄的部门与可分配职位选项（绝不泄露员工名单或职位权限详情） */
    public ApplyOptionsVO getApplyOptions() {
        Perms me = requireStaffAdmin(true);
        Set<Long> allowedDepts = resolveMyAllowedDeptSet(me);
        List<BarDeptDO> allDepts = deptService.listAllReadOnly();
        List<SimpleOptionVO> deptOpts = allDepts.stream()
                .filter(d -> allowedDepts == null || allowedDepts.contains(d.getId()))
                .map(d -> new SimpleOptionVO(d.getId(), d.getName()))
                .toList();
        List<BarPositionDO> allPos = positionMapper.selectList(new LambdaQueryWrapperX<BarPositionDO>()
                .orderByAsc(BarPositionDO::getSort).orderByAsc(BarPositionDO::getId));
        List<SimpleOptionVO> posOpts = allPos.stream()
                .filter(p -> me.isOwner() || me.isReadOnly() || permService.within(me, p))
                .map(p -> new SimpleOptionVO(p.getId(), p.getName()))
                .toList();
        ApplyOptionsVO vo = new ApplyOptionsVO();
        vo.setDepts(deptOpts);
        vo.setPositions(posOpts);
        return vo;
    }

    /**
     * 1.4.0 #17 (Helium P2-2 + Helium P1-2 + Carbon P1-2)：批量审批通过（严禁外层大事务套多把 Redis 锁）。
     * 按 ID 升序逐条独立调用 approveApply(id)，单条失败仅记录原因，不回滚已通过记录；
     * 越权/跨部门/不存在的 ID 绝不在鉴权前预读或泄露 nickname 与精确状态。
     */
    public BatchApproveResult batchApproveApplies(List<Long> rawIds) {
        Perms me = requireStaffAdmin(false);
        Set<Long> myAllowedDepts = resolveMyAllowedDeptSet(me);
        Long defaultDeptId = resolveDefaultDeptIdReadOnly();
        List<Long> ids = normalizeBatchIds(rawIds);
        List<BatchApproveItem> succeeded = new ArrayList<>();
        List<BatchFailItem> failed = new ArrayList<>();
        for (Long id : ids) {
            try {
                ApproveResult r = approveApply(id);
                succeeded.add(new BatchApproveItem(id, r.userId(), r.nickname(), r.username(), r.mobile(), r.staffNo(), r.initPassword()));
            } catch (cn.iocoder.yudao.framework.common.exception.ServiceException se) {
                failed.add(buildSafeFailItem(me, myAllowedDepts, defaultDeptId, id, se.getMessage()));
            } catch (Exception ex) {
                log.warn("[batchApproveApplies] applyId={} 审批异常", id, ex);
                failed.add(buildSafeFailItem(me, myAllowedDepts, defaultDeptId, id, "审批处理失败，请重试"));
            }
        }
        return new BatchApproveResult(succeeded, failed);
    }

    /** 1.4.0 #17：批量拒绝（逐条独立事务，按 ID 升序；越权 ID 严禁泄露申请人姓名） */
    public BatchActionResult batchRejectApplies(List<Long> rawIds, String rejectReason) {
        Perms me = requireStaffAdmin(false);
        Set<Long> myAllowedDepts = resolveMyAllowedDeptSet(me);
        Long defaultDeptId = resolveDefaultDeptIdReadOnly();
        List<Long> ids = normalizeBatchIds(rawIds);
        List<Long> succeeded = new ArrayList<>();
        List<BatchFailItem> failed = new ArrayList<>();
        for (Long id : ids) {
            try {
                transactionTemplate.executeWithoutResult(tx -> rejectApplyInTx(id, rejectReason, me));
                succeeded.add(id);
            } catch (cn.iocoder.yudao.framework.common.exception.ServiceException se) {
                failed.add(buildSafeFailItem(me, myAllowedDepts, defaultDeptId, id, se.getMessage()));
            } catch (Exception ex) {
                log.warn("[batchRejectApplies] applyId={} 拒绝异常", id, ex);
                failed.add(buildSafeFailItem(me, myAllowedDepts, defaultDeptId, id, "拒绝处理失败，请重试"));
            }
        }
        return new BatchActionResult(succeeded, failed);
    }

    /** 1.4.0 #17：批量恢复待审批（逐条独立事务，按 ID 升序；越权 ID 严禁泄露申请人姓名） */
    public BatchActionResult batchRestoreApplies(List<Long> rawIds) {
        Perms me = requireStaffAdmin(false);
        Set<Long> myAllowedDepts = resolveMyAllowedDeptSet(me);
        Long defaultDeptId = resolveDefaultDeptIdReadOnly();
        List<Long> ids = normalizeBatchIds(rawIds);
        List<Long> succeeded = new ArrayList<>();
        List<BatchFailItem> failed = new ArrayList<>();
        for (Long id : ids) {
            try {
                transactionTemplate.executeWithoutResult(tx -> restoreApplyInTx(id, me));
                succeeded.add(id);
            } catch (cn.iocoder.yudao.framework.common.exception.ServiceException se) {
                failed.add(buildSafeFailItem(me, myAllowedDepts, defaultDeptId, id, se.getMessage()));
            } catch (Exception ex) {
                log.warn("[batchRestoreApplies] applyId={} 恢复异常", id, ex);
                failed.add(buildSafeFailItem(me, myAllowedDepts, defaultDeptId, id, "恢复处理失败，请重试"));
            }
        }
        return new BatchActionResult(succeeded, failed);
    }

    /** Helium P1-2 & Carbon P1-2：仅对当前审批员有权限查看的申请回填姓名与具体原因，越权或不存在的 ID 统一收敛防姓名/状态枚举 */
    private BatchFailItem buildSafeFailItem(Perms me, Set<Long> myAllowedDepts, Long defaultDeptId, Long id, String rawReason) {
        BarStaffApplyDO snap = applyMapper.selectById(id);
        if (snap == null) {
            return new BatchFailItem(id, "", "申请记录不存在或无权操作");
        }
        BarPositionDO pos = snap.getPositionId() == null ? null : positionMapper.selectById(snap.getPositionId());
        Long effDept = snap.getDeptId() != null ? snap.getDeptId() : defaultDeptId;
        if (!canManageApply(me, pos, effDept, myAllowedDepts)) {
            return new BatchFailItem(id, "", "申请记录不存在或无权操作");
        }
        return new BatchFailItem(id, StrUtil.nullToEmpty(snap.getNickname()), rawReason);
    }

    private static List<Long> normalizeBatchIds(List<Long> rawIds) {
        if (rawIds == null || rawIds.isEmpty()) {
            throw invalidParamException("请至少选择 1 条入职申请");
        }
        List<Long> clean = rawIds.stream().filter(x -> x != null && x > 0).distinct().sorted().toList();
        if (clean.isEmpty()) {
            throw invalidParamException("请至少选择 1 条入职申请");
        }
        if (clean.size() > BATCH_MAX_SIZE) {
            throw invalidParamException("单次批量处理最多支持 " + BATCH_MAX_SIZE + " 条申请");
        }
        return clean;
    }

    // ========== 内部辅助 ==========

    /** 1.4.0 #17/#19：统一校验入职审批权限（owner || (wb!=null ? wb含staff_apply/staff_mgr : canAdmin)，平台只读仅放行只读接口） */
    private Perms requireStaffAdmin(boolean allowReadOnly) {
        Perms me = permService.current();
        if (me.isReadOnly()) {
            if (!allowReadOnly) {
                throw exception(PERM_DENIED, "审批员工入职");
            }
            return me;
        }
        permService.requireModule("员工管理与入职审批", "staff_apply", "staff_mgr");
        return me;
    }

    private String insertStaffWithRetry(Long userId, BarPositionDO pos, Long deptId,
                                        String inheritDeptJson, String inheritCatJson, String rawOpenid) {
        String cleanOpenid = StrUtil.blankToDefault(StrUtil.trim(rawOpenid), null);
        if (cleanOpenid != null && cleanOpenid.length() > 64) {
            cleanOpenid = null;
        }
        for (int attempt = 0; attempt < 3; attempt++) {
            String staffNo = staffService.nextAutoStaffNo();
            BarStaffDO staff = new BarStaffDO();
            staff.setUserId(userId);
            staff.setPositionId(pos.getId());
            staff.setMustChangePwd(true);
            staff.setDeptId(deptId);
            staff.setStaffNo(staffNo);
            staff.setStaffNoActive(staffNo);
            staff.setViewDeptIds(inheritDeptJson);
            staff.setViewCategoryIds(inheritCatJson);
            staff.setCustomGiftCap(0);
            staff.setMonthlyGiftCap(pos.getMonthlyGiftCap());
            staff.setCreditSignEnabled(false);
            staff.setCreditInFlight(0);
            staff.setWxOpenid(cleanOpenid);
            try {
                staffMapper.insert(staff);
                return staffNo;
            } catch (DuplicateKeyException e) {
                if (attempt == 2) {
                    throw invalidParamException("工号分配冲突，请稍后重试");
                }
            }
        }
        throw invalidParamException("工号分配冲突，请稍后重试");
    }

    private static String inheritScopeJsonSafely(boolean isOwner, List<Long> scope) {
        if (isOwner || scope == null || scope.isEmpty()) {
            return null;
        }
        // Fail-Closed 哨兵 -1L：原样保留 [-1]，绝不因滤除负数坍缩为 null 变成全店范围
        if (scope.stream().anyMatch(x -> x != null && x < 0)) {
            return "[-1]";
        }
        return BarStaffService.normalizeIdListJson(scope, false);
    }

    private boolean isTenantOpenForRegister(TenantDO tenant, BarShopSettingDO setting) {
        if (tenant == null || !CommonStatusEnum.ENABLE.getStatus().equals(tenant.getStatus())) {
            return false;
        }
        if (tenant.getExpireTime() != null && tenant.getExpireTime().isBefore(LocalDateTime.now())) {
            return false;
        }
        return !Boolean.TRUE.equals(setting.getFrozen());
    }

    private boolean hasShopUserWithMobile(String mobile) {
        Long cnt = DataPermissionUtils.executeIgnore(() -> userMapper.selectCount(
                new LambdaQueryWrapperX<AdminUserDO>()
                        .and(w -> w.eq(AdminUserDO::getMobile, mobile).or().eq(AdminUserDO::getUsername, mobile))));
        return cnt != null && cnt > 0;
    }

    private void assertMobileNotInShopUsers(String mobile) {
        if (hasShopUserWithMobile(mobile)) {
            throw exception(STAFF_APPLY_MOBILE_EXISTS);
        }
    }

    private void assertNoPendingApplyForMobile(String mobile, Long excludeApplyId) {
        Long cnt = applyMapper.selectCount(new LambdaQueryWrapperX<BarStaffApplyDO>()
                .eq(BarStaffApplyDO::getMobile, mobile)
                .eq(BarStaffApplyDO::getStatus, BarStaffApplyDO.STATUS_PENDING)
                .neIfPresent(BarStaffApplyDO::getId, excludeApplyId));
        if (cnt != null && cnt > 0) {
            throw exception(STAFF_APPLY_ALREADY_PENDING);
        }
    }

    private Long resolveDefaultDeptIdReadOnly() {
        return resolveDefaultDeptIdFromList(deptService.listAllReadOnly());
    }

    private static Long resolveDefaultDeptIdFromList(List<BarDeptDO> all) {
        if (all == null || all.isEmpty()) {
            return null;
        }
        return all.stream().filter(d -> Boolean.TRUE.equals(d.getIsDefault()))
                .map(BarDeptDO::getId).findFirst().orElse(all.get(0).getId());
    }

    private Set<Long> resolveMyAllowedDeptSet(Perms me) {
        if (me == null || me.isOwner() || me.isReadOnly()) {
            return null;
        }
        List<Long> scope = me.getViewDeptIds();
        if (scope == null || scope.isEmpty()) {
            return null;
        }
        return deptService.expandSubtreeIds(scope);
    }

    private List<BarStaffApplyDO> filterVisibleApplies(Perms me, List<BarStaffApplyDO> rows,
                                                       Long defaultDeptId, Set<Long> myAllowedDepts,
                                                       Map<Long, BarPositionDO> posMap) {
        if (me.isOwner() || me.isReadOnly()) {
            return rows;
        }
        return rows.stream().filter(r -> {
            BarPositionDO pos = r.getPositionId() == null ? null : posMap.get(r.getPositionId());
            Long effDept = r.getDeptId() != null ? r.getDeptId() : defaultDeptId;
            return canManageApply(me, pos, effDept, myAllowedDepts);
        }).toList();
    }

    private boolean canManageApply(Perms me, BarPositionDO pos, Long effDeptId, Set<Long> myAllowedDepts) {
        if (me == null || me.isReadOnly()) {
            return false;
        }
        if (me.isOwner()) {
            return true;
        }
        if (pos != null && !permService.within(me, pos)) {
            return false;
        }
        if (myAllowedDepts != null) {
            return effDeptId != null && myAllowedDepts.contains(effDeptId);
        }
        return true;
    }

    private void requireDeptWithinScopeStrict(Perms me, Long effectiveDeptId) {
        if (me == null || me.isOwner()) {
            return;
        }
        List<Long> myScope = me.getViewDeptIds();
        if (myScope == null || myScope.isEmpty()) {
            return;
        }
        if (effectiveDeptId == null) {
            throw exception(PERM_DENIED, "操作可见部门范围以外的入职申请");
        }
        staffService.requireDeptWithinScope(me, effectiveDeptId);
    }

    private void requireCanManageExisting(Perms me, BarStaffApplyDO row) {
        if (me.isOwner()) {
            return;
        }
        if (row.getPositionId() != null) {
            BarPositionDO pos = positionMapper.selectById(row.getPositionId());
            if (pos != null && !permService.within(me, pos)) {
                throw exception(POSITION_ABOVE_ME);
            }
        }
        Long effDeptId = row.getDeptId() != null ? row.getDeptId() : resolveDefaultDeptIdReadOnly();
        requireDeptWithinScopeStrict(me, effDeptId);
    }

    // ========== DTO / VO ==========

    public record StaffRegisterCmd(String shopCode, String nickname, String mobile, String smsCode,
                                   Long deptId, Long positionId, String wxCode) {}

    public record UpdateApplyCmd(Long id, String nickname, String mobile, Long deptId, Long positionId) {}

    public record ApproveResult(Long userId, String nickname, String username, String mobile, String staffNo, String initPassword) {}

    public record BatchApproveItem(Long applyId, Long userId, String nickname, String username, String mobile,
                                   String staffNo, String initPassword) {}

    public record BatchFailItem(Long applyId, String nickname, String reason) {}

    public record BatchApproveResult(List<BatchApproveItem> succeeded, List<BatchFailItem> failed) {}

    public record BatchActionResult(List<Long> succeeded, List<BatchFailItem> failed) {}

    @Data
    public static class ApplyOptionsVO {
        private List<SimpleOptionVO> depts;
        private List<SimpleOptionVO> positions;
    }

    @Data
    public static class SimpleOptionVO {
        private Long id;
        private String name;

        public SimpleOptionVO() {}

        public SimpleOptionVO(Long id, String name) {
            this.id = id;
            this.name = name;
        }
    }

    @Data
    public static class ShopLookupVO {
        private String shopCode;
        private String shopName;
        private List<SimpleOptionVO> depts;
        private List<SimpleOptionVO> positions;
    }

    @Data
    public static class StaffApplyVO {
        private Long id;
        private String shopCode;
        private String nickname;
        private String mobile;
        private Boolean hasWxBound;
        private Boolean smsVerified;
        private Long deptId;
        private String deptName;
        private Long positionId;
        private String positionName;
        private Integer status;
        private Long reviewedBy;
        private String reviewedByName;
        private LocalDateTime reviewedAt;
        private String rejectReason;
        private Long createdUserId;
        private LocalDateTime createTime;
        private Boolean editable;
    }

    @Data
    public static class ApplyListVO {
        private List<StaffApplyVO> list;
        private Integer pendingCount;
        private Integer rejectedCount;
    }
}
