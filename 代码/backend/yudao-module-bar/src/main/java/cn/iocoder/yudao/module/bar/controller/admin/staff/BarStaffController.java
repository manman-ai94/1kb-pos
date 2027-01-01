package cn.iocoder.yudao.module.bar.controller.admin.staff;

import cn.iocoder.yudao.framework.apilog.core.annotation.ApiAccessLog;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPositionDO;
import cn.iocoder.yudao.module.bar.enums.BarModules;
import cn.iocoder.yudao.module.bar.enums.BarRoles;
import cn.iocoder.yudao.module.bar.service.BarBizDayService;
import cn.iocoder.yudao.module.bar.service.BarDeptService;
import cn.iocoder.yudao.module.bar.service.BarModuleService;
import cn.iocoder.yudao.module.bar.service.BarPermService;
import cn.iocoder.yudao.module.bar.service.BarStaffApplyService;
import cn.iocoder.yudao.module.bar.service.BarStaffService;
import cn.iocoder.yudao.module.bar.service.BarStatsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.Data;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 员工、岗位和入职审批接口（1.4.0 #17/#19 Helium P0-5 撤类级 @PreAuthorize，逐方法显式细权鉴权，0 裸接口）：
 * - /apply/*：staff_apply / staff_mgr（白名单模式下严格校验）
 * - /position-create|update|delete|gift-products：role_mgr（且守 requireManageable）
 * - /position-list：staff_mgr / role_mgr（仅 role_mgr 可编辑）
 * - /list /create* /update* /status /reset-password /batch-gift-cap /op-log：staff_mgr（严禁 role_mgr 与 staff_apply 单独调用）
 */
@Tag(name = "酒吧 - 员工和岗位")
@RestController
@RequestMapping("/bar/staff")
@Validated
public class BarStaffController {

    @Resource
    private BarStaffService staffService;
    @Resource
    private BarStaffApplyService staffApplyService;
    @Resource
    private BarDeptService deptService;
    @Resource
    private BarPermService permService;
    @Resource
    private BarStatsService statsService;
    @Resource
    private BarBizDayService bizDayService;
    @Resource
    private BarModuleService moduleService;

    // ========== 岗位 ==========

    @GetMapping("/position-list")
    @PreAuthorize("@barPermService.canModule('staff_mgr', 'role_mgr')")
    @Operation(summary = "这家店的岗位，和每个岗位能做什么、有几个人、看的人能不能改")
    public CommonResult<List<PositionVO>> positionList() {
        BarPermService.Perms me = permService.current();
        boolean canEditRole = permService.canModule("role_mgr");
        Map<Long, Long> counts = staffService.getPositionIdMap().values().stream()
                .collect(Collectors.groupingBy(Function.identity(), Collectors.counting()));
        return success(staffService.getPositionList().stream().map(p -> {
            PositionVO vo = BeanUtils.toBean(p, PositionVO.class);
            vo.setCanStoreWineDirect(p.getCanStoreWineDirect() == null || p.getCanStoreWineDirect());
            vo.setCanAuditWine(p.getCanAuditWine() != null ? p.getCanAuditWine() : Boolean.TRUE.equals(p.getCanAdmin()));
            vo.setCanViewAllWine(p.getCanViewAllWine() == null || p.getCanViewAllWine());
            vo.setGiftLimited(p.getGiftCap() != null);
            vo.setMonthlyGiftCap(p.getMonthlyGiftCap());
            vo.setExtPerms(BarPermService.parseExtPerms(p.getExtPermsJson(), p));
            vo.setStaffCount(counts.getOrDefault(p.getId(), 0L).intValue());
            BarStaffService.PositionFlags flags = staffService.positionFlags(me, p);
            vo.setEditable(canEditRole && flags.editable());
            vo.setAssignable(flags.assignable());
            return vo;
        }).toList());
    }

    @PostMapping("/position-create")
    @PreAuthorize("@barPermService.canModule('role_mgr')")
    @Operation(summary = "加一个岗位。所有字段都要带")
    public CommonResult<Long> positionCreate(@Valid @RequestBody PositionVO reqVO) {
        return success(staffService.createPosition(toPosition(reqVO), reqVO.getGiftLimited()));
    }

    @PostMapping("/position-update")
    @PreAuthorize("@barPermService.canModule('role_mgr')")
    @Operation(summary = "改一个岗位的名字和权限。整条覆盖：所有字段都要带，少一个报错、什么都不改")
    public CommonResult<Boolean> positionUpdate(@Valid @RequestBody PositionVO reqVO) {
        boolean monthlyProvided = Boolean.TRUE.equals(reqVO.getMonthlyCapProvided()) || reqVO.getMonthlyGiftCap() != null;
        boolean extProvided = reqVO.getExtPerms() != null;
        staffService.updatePosition(toPosition(reqVO), reqVO.getGiftLimited(), monthlyProvided, extProvided);
        return success(true);
    }

    @PostMapping("/position-delete")
    @PreAuthorize("@barPermService.canModule('role_mgr')")
    @Operation(summary = "删一个岗位。上面还有人的删不掉")
    public CommonResult<Boolean> positionDelete(@Valid @RequestBody IdVO reqVO) {
        staffService.deletePosition(reqVO.getId());
        return success(true);
    }

    @PostMapping("/position-gift-products")
    @PreAuthorize("@barPermService.canModule('role_mgr')")
    @Operation(summary = "0.9.0 #5 按职位勾选可赠送商品（productIds 为 null 表示全店商品可赠，否则按列表限制）")
    public CommonResult<Boolean> positionGiftProducts(@Valid @RequestBody PositionGiftProductsVO reqVO) {
        staffService.savePositionGiftProducts(reqVO.getId(), reqVO.getProductIds());
        return success(true);
    }

    @GetMapping("/position-register-qr")
    @PreAuthorize("@barPermService.canModule('role_mgr')")
    @Operation(summary = "1.6.0 #19 获取职位专属员工注册码（仅 role_mgr 可调；含防篡改 HMAC 签名与小程序码，非店主不可生成高于自身权限的职位码）")
    public CommonResult<BarStaffApplyService.PositionRegisterQrVO> positionRegisterQr(
            @RequestParam("positionId") Long positionId) {
        return success(staffApplyService.getPositionRegisterQr(positionId));
    }

    /** 只抄要存的那几栏（排序、几个人、能不能改都不是存的） */
    private static BarPositionDO toPosition(PositionVO reqVO) {
        BarPositionDO p = new BarPositionDO();
        p.setId(reqVO.getId());
        p.setName(reqVO.getName());
        p.setCanVoid(reqVO.getCanVoid());
        p.setCanGift(reqVO.getCanGift());
        p.setGiftCap(reqVO.getGiftCap());
        p.setDiscountFloor(reqVO.getDiscountFloor());
        p.setCanRefund(reqVO.getCanRefund());
        p.setCanShift(reqVO.getCanShift());
        // 没传就是能（老的后台页面不传这一项）
        p.setCanCash(reqVO.getCanCash() == null ? Boolean.TRUE : reqVO.getCanCash());
        p.setCanStoreWineDirect(reqVO.getCanStoreWineDirect());
        p.setCanAuditWine(reqVO.getCanAuditWine());
        p.setCanViewAllWine(reqVO.getCanViewAllWine());
        p.setCanSeeSales(reqVO.getCanSeeSales());
        p.setCanSeeBooks(reqVO.getCanSeeBooks());
        p.setCanPromo(reqVO.getCanPromo());
        p.setCanAdmin(reqVO.getCanAdmin());
        p.setMonthlyGiftCap(reqVO.getMonthlyGiftCap());
        if (reqVO.getExtPerms() != null) {
            p.setExtPermsJson(cn.iocoder.yudao.framework.common.util.json.JsonUtils.toJsonString(reqVO.getExtPerms()));
        }
        return p;
    }

    // ========== 员工 ==========

    @GetMapping("/list")
    @PreAuthorize("@barPermService.canModule('staff_mgr')")
    @Operation(summary = "这家店所有的人：店主、员工、已停用的")
    public CommonResult<List<StaffVO>> list() {
        BarPermService.Perms me = permService.current();
        Long myId = SecurityFrameworkUtils.getLoginUserId();
        // 本月业绩（营业日的 1 号到今天）："每人卖了多少"收在业绩和提成模块里，要开通了、而且看的人能看营业数才算
        Map<Long, BarStatsService.Perf> perf = moduleService.isOn(BarModules.PERF) && me.isCanSeeSales()
                ? statsService.performance(bizDayService.monthRange()) : null;
        java.util.Set<Long> allowedPerfUsers = deptService.allowedDeptUserIds(me);
        boolean maskOutOfScopePii = !me.isOwner() && !me.isReadOnly() && allowedPerfUsers != null;
        Map<Long, Long> positionIds = staffService.getPositionIdMap();
        Map<Long, cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffDO> metaMap = staffService.getStaffMetaMap();
        List<cn.iocoder.yudao.module.bar.dal.dataobject.BarDeptDO> depts = deptService.listAll();
        Map<Long, String> deptNameMap = depts.stream().collect(Collectors.toMap(
                cn.iocoder.yudao.module.bar.dal.dataobject.BarDeptDO::getId,
                cn.iocoder.yudao.module.bar.dal.dataobject.BarDeptDO::getName, (a, b) -> a));
        Long defDeptId = depts.stream().filter(d -> Boolean.TRUE.equals(d.getIsDefault()))
                .map(cn.iocoder.yudao.module.bar.dal.dataobject.BarDeptDO::getId)
                .findFirst().orElse(depts.isEmpty() ? null : depts.get(0).getId());
        String curMonth = staffService.currentBizMonth();
        Map<Long, BarPositionDO> positions = staffService.getPositionList().stream()
                .collect(Collectors.toMap(BarPositionDO::getId, Function.identity()));
        return success(staffService.getUserList().stream().map(u -> {
            boolean owner = permService.isOwner(u.getId());
            BarPositionDO position = positions.get(positionIds.get(u.getId()));
            cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffDO meta = metaMap.get(u.getId());
            boolean outOfScope = maskOutOfScopePii && !java.util.Objects.equals(u.getId(), myId) && !allowedPerfUsers.contains(u.getId());
            StaffVO vo = new StaffVO();
            vo.setUserId(u.getId());
            vo.setUsername(outOfScope ? "" : u.getUsername());
            vo.setNickname(u.getNickname());
            vo.setMobile(outOfScope ? maskMobile(u.getMobile()) : u.getMobile());
            vo.setStatus(u.getStatus());
            vo.setLoginDate(u.getLoginDate());
            vo.setOwner(owner);
            vo.setPositionId(positionIds.get(u.getId()));
            vo.setPositionName(owner ? "店主" : position == null ? "" : position.getName());
            Long did = meta != null && meta.getDeptId() != null ? meta.getDeptId() : defDeptId;
            vo.setDeptId(did);
            vo.setDeptName(did == null ? BarDeptService.DEFAULT_DEPT_NAME : deptNameMap.getOrDefault(did, BarDeptService.DEFAULT_DEPT_NAME));
            vo.setStaffNo(meta != null ? meta.getStaffNo() : null);
            vo.setViewDeptIds(meta == null ? null : BarPermService.parseLongList(meta.getViewDeptIds()));
            vo.setViewCategoryIds(owner || meta == null ? null : BarPermService.parseLongList(meta.getViewCategoryIds()));
            vo.setGiftProductIdsOverride(meta == null ? null : BarPermService.parseLongList(meta.getGiftProductIdsOverride()));
            boolean customCap = meta != null && Integer.valueOf(1).equals(meta.getCustomGiftCap());
            vo.setCustomGiftCap(customCap);
            Integer effMonthlyCap = owner ? null : (customCap ? meta.getMonthlyGiftCap() : (position == null ? null : position.getMonthlyGiftCap()));
            int mUsed = meta != null && curMonth.equals(meta.getMonthlyGiftMonth()) && meta.getMonthlyGiftUsed() != null ? meta.getMonthlyGiftUsed() : 0;
            vo.setMonthlyGiftCap(effMonthlyCap);
            vo.setMonthlyGiftUsed(mUsed);
            vo.setMonthlyGiftLeft(effMonthlyCap == null ? null : Math.max(0, effMonthlyCap - mUsed));
            boolean creditOn = owner || (meta != null && Boolean.TRUE.equals(meta.getCreditSignEnabled()));
            Integer creditCap = owner ? null : (meta == null ? null : meta.getCreditSignCap());
            int creditUsed = owner ? 0 : (meta != null && meta.getCreditInFlight() != null ? Math.max(0, meta.getCreditInFlight()) : 0);
            vo.setCreditSignEnabled(creditOn);
            vo.setCreditSignCap(creditCap);
            vo.setCreditInFlight(creditUsed);
            vo.setCreditLeft(owner || !creditOn || creditCap == null ? null : Math.max(0, creditCap - creditUsed));
            if (perf != null && (allowedPerfUsers == null || allowedPerfUsers.contains(u.getId()))) {
                vo.setMonthAmount(perf.containsKey(u.getId()) ? perf.get(u.getId()).getAmount() : 0);
            }
            vo.setEditable(staffService.staffEditable(me, myId, u.getId(), owner, position));
            vo.setBasicProfileEditable(staffService.staffBasicProfileEditable(me, myId, u.getId(), owner, position, meta, defDeptId));
            return vo;
        }).toList());
    }

    private static String maskMobile(String mobile) {
        if (mobile == null || mobile.isBlank()) {
            return "";
        }
        String m = mobile.trim();
        if (m.length() >= 7) {
            return m.substring(0, 3) + "****" + m.substring(m.length() - 4);
        }
        return "****";
    }

    @PostMapping("/create-v2")
    @PreAuthorize("@barPermService.canModule('staff_mgr')")
    @ApiAccessLog(responseEnable = false, sanitizeKeys = {"password", "initPassword"})
    @Operation(summary = "1.1.0 Batch 2 & 1.3.0 Slice 2：新建员工（工号/部门/可看部门与分类范围/独立月赠额/挂账签单额度）")
    public CommonResult<BarStaffService.CreateStaffV2Result> createV2(@Valid @RequestBody CreateV2VO reqVO) {
        return success(staffService.createStaffV2(new BarStaffService.CreateStaffV2Cmd(
                reqVO.getNickname(), reqVO.getUsername(), reqVO.getPassword(), reqVO.getMobile(),
                reqVO.getPositionId(), reqVO.getDeptId(), reqVO.getStaffNo(), reqVO.getViewDeptIds(),
                reqVO.getViewCategoryIds(), reqVO.getGiftProductIdsOverride(), reqVO.getMonthlyGiftCap(),
                reqVO.getCustomGiftCap(), reqVO.getCreditSignEnabled(), reqVO.getCreditSignCap())));
    }

    @PostMapping("/update-v2")
    @PreAuthorize("@barPermService.canModule('staff_mgr')")
    @ApiAccessLog(responseEnable = false, sanitizeKeys = {"password"})
    @Operation(summary = "1.1.0 Batch 2 & 1.3.0 Slice 2：编辑员工扩展档案（部门/工号/可看部门与分类范围/赠品白名单/月赠额/挂账签单额度）")
    public CommonResult<Boolean> updateV2(@Valid @RequestBody UpdateV2VO reqVO) {
        staffService.updateStaffV2(new BarStaffService.UpdateStaffV2Cmd(
                reqVO.getUserId(), reqVO.getNickname(), reqVO.getMobile(), reqVO.getPositionId(), reqVO.getPassword(),
                reqVO.getDeptId(), reqVO.getStaffNo(),
                Boolean.TRUE.equals(reqVO.getViewDeptIdsProvided()), reqVO.getViewDeptIds(),
                Boolean.TRUE.equals(reqVO.getViewCategoryIdsProvided()), reqVO.getViewCategoryIds(),
                Boolean.TRUE.equals(reqVO.getGiftOverrideProvided()), reqVO.getGiftProductIdsOverride(),
                Boolean.TRUE.equals(reqVO.getMonthlyCapProvided()), reqVO.getMonthlyGiftCap(), reqVO.getCustomGiftCap(),
                Boolean.TRUE.equals(reqVO.getCreditSignProvided()), reqVO.getCreditSignEnabled(), reqVO.getCreditSignCap()));
        return success(true);
    }

    @PostMapping("/batch-gift-cap")
    @PreAuthorize("@barPermService.canModule('staff_mgr')")
    @Operation(summary = "1.1.0 Batch 2：批量设置员工月度赠送额度")
    public CommonResult<Integer> batchGiftCap(@Valid @RequestBody BatchGiftCapVO reqVO) {
        return success(staffService.batchSetMonthlyGiftCap(
                reqVO.getUserIds(), reqVO.getMonthlyGiftCap(), Boolean.TRUE.equals(reqVO.getFollowPosition())));
    }

    @GetMapping("/op-log")
    @PreAuthorize("@barPermService.canModule('staff_mgr')")
    @Operation(summary = "1.1.0 Batch 2：按员工分页检索敏感操作日志")
    public CommonResult<cn.iocoder.yudao.framework.common.pojo.PageResult<cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffOpLogDO>> opLog(
            @RequestParam(value = "operatorId", required = false) Long operatorId,
            @RequestParam(value = "actionType", required = false) String actionType,
            @RequestParam(value = "pageNo", defaultValue = "1") Integer pageNo,
            @RequestParam(value = "pageSize", defaultValue = "20") Integer pageSize) {
        return success(staffService.getStaffOpLogs(operatorId, actionType, pageNo, pageSize));
    }

    @PostMapping("/create")
    @PreAuthorize("@barPermService.canModule('staff_mgr')")
    @ApiAccessLog(responseEnable = false, sanitizeKeys = {"password"})
    @Operation(summary = "添加员工：建一个能登录的账号，并分好岗位。首次登录要先改密码")
    public CommonResult<Long> create(@Valid @RequestBody CreateVO reqVO) {
        return success(staffService.createStaff(reqVO.getUsername(), reqVO.getPassword(), reqVO.getNickname(), reqVO.getMobile(), reqVO.getPositionId()));
    }

    @PostMapping("/update")
    @PreAuthorize("@barPermService.canModule('staff_mgr')")
    @ApiAccessLog(responseEnable = false, sanitizeKeys = {"password"})
    @Operation(summary = "改员工的名字、手机号、岗位；填了新密码就顺便重设密码（他下次登录要先改密码）")
    public CommonResult<Boolean> update(@Valid @RequestBody UpdateVO reqVO) {
        staffService.updateStaff(reqVO.getUserId(), reqVO.getNickname(), reqVO.getMobile(), reqVO.getPositionId(), reqVO.getPassword());
        return success(true);
    }

    @PostMapping("/status")
    @PreAuthorize("@barPermService.canModule('staff_mgr')")
    @Operation(summary = "停用或启用一个员工。停用之后他马上掉线；在职账号满了不能启用")
    public CommonResult<Boolean> status(@Valid @RequestBody StatusVO reqVO) {
        staffService.updateStaffStatus(reqVO.getUserId(), reqVO.getStatus());
        return success(true);
    }

    @PostMapping("/reset-password")
    @PreAuthorize("@barPermService.canModule('staff_mgr')")
    @ApiAccessLog(responseEnable = false)
    @Operation(summary = "0.6.6 重置一个员工的密码：系统生成一个临时密码回给界面（只回这一次）。他下次登录要先改密码，已经登录的手机马上掉线。店主的不能重置")
    public CommonResult<String> resetPassword(@Valid @RequestBody ResetPasswordVO reqVO) {
        return success(staffService.resetPassword(reqVO.getUserId()));
    }

    // ========== 1.3.0 Slice 6B & 1.4.0 #17：员工入职审批与批量审批 ==========

    @GetMapping("/apply/options")
    @PreAuthorize("@barPermService.canAdminOrWb('staff_apply', 'staff_mgr')")
    @Operation(summary = "1.4.0 #17：获取审批员权限范围内的部门与可分配职位选项（仅返回 id/name）")
    public CommonResult<BarStaffApplyService.ApplyOptionsVO> applyOptions() {
        return success(staffApplyService.getApplyOptions());
    }

    @GetMapping("/apply/list")
    @PreAuthorize("@barPermService.canAdminOrWb('staff_apply', 'staff_mgr')")
    @Operation(summary = "1.3.0 Slice 6B：查询待审批(0)或已拒绝(2)的员工入职申请列表（含待审红点角标数）")
    public CommonResult<BarStaffApplyService.ApplyListVO> applyList(
            @RequestParam(value = "status", defaultValue = "0") Integer status) {
        return success(staffApplyService.listApplies(status));
    }

    @PostMapping("/apply/update")
    @PreAuthorize("@barPermService.canAdminOrWb('staff_apply', 'staff_mgr')")
    @Operation(summary = "1.3.0 Slice 6B：审批前修改申请人的姓名、手机号、部门、职位（防提权与手机号防重）")
    public CommonResult<Boolean> applyUpdate(@Valid @RequestBody ApplyUpdateVO reqVO) {
        staffApplyService.updateApply(new BarStaffApplyService.UpdateApplyCmd(
                reqVO.getId(), reqVO.getNickname(), reqVO.getMobile(), reqVO.getDeptId(), reqVO.getPositionId()));
        return success(true);
    }

    @PostMapping("/apply/approve")
    @PreAuthorize("@barPermService.canAdminOrWb('staff_apply', 'staff_mgr')")
    @ApiAccessLog(responseEnable = false, sanitizeKeys = {"initPassword"})
    @Operation(summary = "1.3.1 安全热修：审批通过员工入职（单事务悲观锁校验名额与防重，8位随机初始密码 + mustChangePwd=true）")
    public CommonResult<BarStaffApplyService.ApproveResult> applyApprove(@Valid @RequestBody ApplyIdVO reqVO) {
        return success(staffApplyService.approveApply(reqVO.getId()));
    }

    @PostMapping("/apply/batch-approve")
    @PreAuthorize("@barPermService.canAdminOrWb('staff_apply', 'staff_mgr')")
    @ApiAccessLog(responseEnable = false, sanitizeKeys = {"initPassword"})
    @Operation(summary = "1.4.0 #17：批量审批通过员工入职（按 ID 升序逐条独立事务审批，返回成功初密清单与失败明细）")
    public CommonResult<BarStaffApplyService.BatchApproveResult> applyBatchApprove(@Valid @RequestBody ApplyBatchIdsVO reqVO) {
        return success(staffApplyService.batchApproveApplies(reqVO.getIds()));
    }

    @PostMapping("/apply/reject")
    @PreAuthorize("@barPermService.canAdminOrWb('staff_apply', 'staff_mgr')")
    @Operation(summary = "1.3.0 Slice 6B：拒绝员工入职申请")
    public CommonResult<Boolean> applyReject(@Valid @RequestBody ApplyRejectVO reqVO) {
        staffApplyService.rejectApply(reqVO.getId(), reqVO.getRejectReason());
        return success(true);
    }

    @PostMapping("/apply/batch-reject")
    @PreAuthorize("@barPermService.canAdminOrWb('staff_apply', 'staff_mgr')")
    @Operation(summary = "1.4.0 #17：批量拒绝员工入职申请（逐条独立事务）")
    public CommonResult<BarStaffApplyService.BatchActionResult> applyBatchReject(@Valid @RequestBody ApplyBatchRejectVO reqVO) {
        return success(staffApplyService.batchRejectApplies(reqVO.getIds(), reqVO.getRejectReason()));
    }

    @PostMapping("/apply/restore")
    @PreAuthorize("@barPermService.canAdminOrWb('staff_apply', 'staff_mgr')")
    @Operation(summary = "1.3.0 Slice 6B：将已拒绝的入职申请恢复为待审批（二次校验同店手机号未注册）")
    public CommonResult<Boolean> applyRestore(@Valid @RequestBody ApplyIdVO reqVO) {
        staffApplyService.restoreApply(reqVO.getId());
        return success(true);
    }

    @PostMapping("/apply/batch-restore")
    @PreAuthorize("@barPermService.canAdminOrWb('staff_apply', 'staff_mgr')")
    @Operation(summary = "1.4.0 #17：批量恢复已拒绝的入职申请为待审批（逐条独立事务）")
    public CommonResult<BarStaffApplyService.BatchActionResult> applyBatchRestore(@Valid @RequestBody ApplyBatchIdsVO reqVO) {
        return success(staffApplyService.batchRestoreApplies(reqVO.getIds()));
    }

    @Data
    public static class ApplyBatchIdsVO {
        @NotEmpty(message = "请至少选择 1 条申请记录")
        @Size(max = 50, message = "单次最多批量处理 50 条申请")
        private List<Long> ids;
    }

    @Data
    public static class ApplyBatchRejectVO {
        @NotEmpty(message = "请至少选择 1 条申请记录")
        @Size(max = 50, message = "单次最多批量处理 50 条申请")
        private List<Long> ids;
        @Size(max = 200, message = "拒绝原因最多 200 个字")
        private String rejectReason;
    }

    @Data
    public static class ApplyIdVO {
        @NotNull(message = "请选择申请记录")
        private Long id;
    }

    @Data
    public static class ApplyRejectVO {
        @NotNull(message = "请选择申请记录")
        private Long id;
        @Size(max = 200, message = "拒绝原因最多 200 个字")
        private String rejectReason;
    }

    @Data
    public static class ApplyUpdateVO {
        @NotNull(message = "请选择申请记录")
        private Long id;
        @NotBlank(message = "请填姓名")
        @Size(max = 20, message = "姓名最多 20 个字")
        private String nickname;
        @NotBlank(message = "请填 11 位手机号")
        @Pattern(regexp = "^1\\d{10}$", message = "请填 11 位有效手机号")
        private String mobile;
        private Long deptId;
        private Long positionId;
    }

    @Data
    public static class ResetPasswordVO {
        @NotNull(message = "请选员工")
        private Long userId;
    }

    @Data
    public static class IdVO {
        @NotNull(message = "请选岗位")
        private Long id;
    }

    @Data
    public static class PositionGiftProductsVO {
        @NotNull(message = "请选岗位")
        private Long id;
        /** null=全店商品可赠；列表=仅允许列表中的商品ID */
        private List<Long> productIds;
    }

    /**
     * 岗位和它的权限（十样）。新建、改都用它：整条覆盖、所有字段必填（少一个报"请选……"、什么都不改）。
     * 不再"不填当关"：改岗位是整条写回去的，没带的开关会被当成"不变"、没带的每班赠送却会被写成不限，同一个接口两种意思。
     */
    @Data
    public static class PositionVO {
        private Long id;
        @NotBlank(message = "请填岗位名")
        @Size(max = 10, message = "岗位名最多 10 个字")
        private String name;
        @NotNull(message = "请选能不能退单")
        private Boolean canVoid;
        @NotNull(message = "请选能不能赠送")
        private Boolean canGift;
        /** 每班赠送限不限额。假是不限（giftCap 不管，存空） */
        @NotNull(message = "请选每班赠送限不限额")
        private Boolean giftLimited;
        /** 每班最多送多少，单位：分。限额时必填，1 分到 10 万元；按原价算，每人各算各的，预设优惠送的不算 */
        private Integer giftCap;
        /** 0.9.0 #5 该职位允许赠送的商品ID列表（null=全店可赠） */
        private List<Long> giftProductIds;
        /** 整单优惠最低能到几折，百分数：100 是不能优惠，90 是最多优惠到 9 折，10 是不限 */
        @NotNull(message = "请选最多能优惠到几折")
        private Integer discountFloor;
        @NotNull(message = "请选能不能退款")
        private Boolean canRefund;
        @NotNull(message = "请选能不能交班")
        private Boolean canShift;
        /** 经手现金和挂账（收现金、签单、交班盲盘）。不传就是能 */
        private Boolean canCash;
        /** 1.0.4 #3 (2A) 存酒免审直入柜（不传新建默认真、更新保留原值） */
        private Boolean canStoreWineDirect;
        /** 1.0.4 #3 (2A) 存酒入库审批（不传新建默认跟 canAdmin 走、更新保留原值） */
        private Boolean canAuditWine;
        /** 1.0.6 #7d 查看全部存酒订单（不传新建默认真、更新保留原值） */
        private Boolean canViewAllWine;
        /** 看营业数：老板版工作台、出品、小结、业绩排行、每人卖了多少、以前的交班单 */
        @NotNull(message = "请选能不能看营业数")
        private Boolean canSeeSales;
        /** 看账和提成：记账、房租工资、全员的提成 */
        @NotNull(message = "请选能不能看账和提成")
        private Boolean canSeeBooks;
        /** 建优惠：建、改、停用、删预设优惠，不能超过自己的权限 */
        @NotNull(message = "请选能不能建优惠")
        private Boolean canPromo;
        /** 后台管理：酒单、桌台、员工和岗位，只能给别人开不超过自己的权限 */
        @NotNull(message = "请选能不能后台管理")
        private Boolean canAdmin;
        /** 这个岗位上有几个人。只在返回时有 */
        private Integer staffCount;
        /** 看的人能不能改这个岗位（开关、改名、删）。只在返回时有 */
        private Boolean editable;
        /** 看的人能不能把人分进这个岗位（添加员工、换岗位）。只在返回时有 */
        private Boolean assignable;
        /** 1.1.0 Batch 2：职位默认月度赠送额度（分，null=不限） */
        private Integer monthlyGiftCap;
        /** 1.1.0 Batch 2：更新职位时是否显式传了 monthlyGiftCap（用于区分清空为不限 vs 旧前端未传） */
        private Boolean monthlyCapProvided;
        /** 1.1.0 Batch 2：职位 6 大区精细权限矩阵 */
        private BarPermService.ExtPerms extPerms;
    }

    @Data
    public static class StaffVO {
        private Long userId;
        private String username;
        private String nickname;
        private String mobile;
        /** 0 在职 1 已停用 */
        private Integer status;
        private LocalDateTime loginDate;
        private Boolean owner;
        private Long positionId;
        private String positionName;
        /** 1.1.0 Batch 2：部门、工号、可看部门范围、个人赠品白名单、月度赠额与当月余量 */
        private Long deptId;
        private String deptName;
        private String staffNo;
        private List<Long> viewDeptIds;
        /** 1.3.0 Slice 2 (#14a)：可查看数据的商品分类 ID 范围（null/空=全部） */
        private List<Long> viewCategoryIds;
        private List<Long> giftProductIdsOverride;
        private Boolean customGiftCap;
        private Integer monthlyGiftCap;
        private Integer monthlyGiftUsed;
        private Integer monthlyGiftLeft;
        /** 1.3.0 Slice 2 (#14b)：员工挂账签单开关、在途上限、当前在途已用、可用剩余（单位：分） */
        private Boolean creditSignEnabled;
        private Integer creditSignCap;
        private Integer creditInFlight;
        private Integer creditLeft;
        /** 本月业绩（营业日的 1 号到今天），单位：分。没开通业绩和提成、或者看的人不能看营业数时是空 */
        private Integer monthAmount;
        /** 看的人能不能改他（名字、手机号、岗位、重设密码、停用启用）。平台进店时是假 */
        private Boolean editable;
        /** 1.4.0 #19：非店主编辑平级/上级非店主员工时为 true（仅开放纯基础档案：姓名/工号/部门） */
        private Boolean basicProfileEditable;
    }

    @Data
    public static class CreateV2VO {
        @NotBlank(message = "请填姓名")
        @Size(max = 20, message = "姓名最多 20 个字")
        private String nickname;
        @Pattern(regexp = "^$|^[a-zA-Z0-9]{4,30}$", message = "账号用 4 到 30 位的字母或数字")
        private String username;
        @Pattern(regexp = "^$|^.{6,16}$", message = "密码 6 到 16 位")
        private String password;
        @NotBlank(message = "请填 11 位手机号")
        @Pattern(regexp = "^1\\d{10}$", message = "请填 11 位有效手机号")
        private String mobile;
        @NotNull(message = "请选岗位")
        private Long positionId;
        private Long deptId;
        private String staffNo;
        @Size(max = 500, message = "部门范围选择过多")
        private List<Long> viewDeptIds;
        @Size(max = 500, message = "商品分类范围选择过多")
        private List<Long> viewCategoryIds;
        private List<Long> giftProductIdsOverride;
        private Integer monthlyGiftCap;
        private Boolean customGiftCap;
        private Boolean creditSignEnabled;
        private Integer creditSignCap;
    }

    @Data
    public static class UpdateV2VO {
        @NotNull(message = "请选员工")
        private Long userId;
        @NotBlank(message = "请填姓名")
        @Size(max = 20, message = "姓名最多 20 个字")
        private String nickname;
        @Pattern(regexp = "^$|^1\\d{10}$", message = "手机号填 11 位，也可以不填")
        private String mobile;
        private Long positionId;
        @Pattern(regexp = "^$|^.{6,16}$", message = "密码 6 到 16 位")
        private String password;
        private Long deptId;
        private String staffNo;
        private Boolean viewDeptIdsProvided;
        @Size(max = 500, message = "部门范围选择过多")
        private List<Long> viewDeptIds;
        private Boolean viewCategoryIdsProvided;
        @Size(max = 500, message = "商品分类范围选择过多")
        private List<Long> viewCategoryIds;
        private Boolean giftOverrideProvided;
        private List<Long> giftProductIdsOverride;
        private Boolean monthlyCapProvided;
        private Integer monthlyGiftCap;
        private Boolean customGiftCap;
        private Boolean creditSignProvided;
        private Boolean creditSignEnabled;
        private Integer creditSignCap;
    }

    @Data
    public static class BatchGiftCapVO {
        @NotEmpty(message = "请选择员工")
        private List<Long> userIds;
        private Integer monthlyGiftCap;
        private Boolean followPosition;
    }

    @Data
    public static class CreateVO {
        @NotBlank(message = "请填姓名")
        @Size(max = 20, message = "姓名最多 20 个字")
        private String nickname;
        @NotBlank(message = "请填账号")
        @Pattern(regexp = "^[a-zA-Z0-9]{4,30}$", message = "账号用 4 到 30 位的字母或数字")
        private String username;
        @NotBlank(message = "请填密码")
        @Size(min = 6, max = 16, message = "密码 6 到 16 位")
        private String password;
        @Pattern(regexp = "^$|^1\\d{10}$", message = "手机号填 11 位，也可以不填")
        private String mobile;
        @NotNull(message = "请选岗位")
        private Long positionId;
    }

    @Data
    public static class UpdateVO {
        @NotNull(message = "请选员工")
        private Long userId;
        @NotBlank(message = "请填姓名")
        @Size(max = 20, message = "姓名最多 20 个字")
        private String nickname;
        @Pattern(regexp = "^$|^1\\d{10}$", message = "手机号填 11 位，也可以不填")
        private String mobile;
        /** 店主不用填 */
        private Long positionId;
        /** 不改密码就不填。给别人重设的，他下次登录要先改密码 */
        @Pattern(regexp = "^$|^.{6,16}$", message = "密码 6 到 16 位")
        private String password;
    }

    @Data
    public static class StatusVO {
        @NotNull(message = "请选员工")
        private Long userId;
        @NotNull(message = "请选停用还是启用")
        @Min(value = 0, message = "状态不对") @Max(value = 1, message = "状态不对")
        private Integer status;
    }

}
