package cn.iocoder.yudao.module.bar.service;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.common.enums.CommonStatusEnum;
import cn.iocoder.yudao.framework.common.enums.UserTypeEnum;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.datapermission.core.util.DataPermissionUtils;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPositionDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarPositionMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarStaffMapper;
import cn.iocoder.yudao.module.bar.service.BarPermService.Perms;
import cn.iocoder.yudao.module.system.controller.admin.user.vo.profile.UserProfileUpdatePasswordReqVO;
import cn.iocoder.yudao.module.system.controller.admin.user.vo.user.UserSaveReqVO;
import cn.iocoder.yudao.module.system.dal.dataobject.oauth2.OAuth2AccessTokenDO;
import cn.iocoder.yudao.module.system.dal.dataobject.tenant.TenantDO;
import cn.iocoder.yudao.module.system.dal.dataobject.user.AdminUserDO;
import cn.iocoder.yudao.module.system.dal.mysql.user.AdminUserMapper;
import cn.iocoder.yudao.module.system.enums.oauth2.OAuth2ClientConstants;
import cn.iocoder.yudao.module.system.service.oauth2.OAuth2TokenService;
import cn.iocoder.yudao.module.system.service.tenant.TenantService;
import cn.iocoder.yudao.module.system.service.user.AdminUserService;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.util.*;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;
import static cn.iocoder.yudao.module.system.enums.ErrorCodeConstants.USER_PASSWORD_FAILED;

/**
 * 岗位和员工。店主和管后台的人（岗位开了"后台管理"）能用，接口上拦（BarRoles.ADMIN）；平台进店只能看。
 *
 * 一、谁能管谁
 * - 店主：所有岗位、所有员工（店主的账号不能停用，自己也不能停用自己）。
 * - 管后台的人：只能给别人开不超过自己的（"不超过"怎么算见 BarPermService.within）。
 *   新加岗位：新岗位不超过自己。
 *   改岗位（名字、开关）：这个岗位现在不超过自己、改完也不超过自己，而且不是自己所在的岗位（店长也改不了自己的权限）。
 *   删岗位：不超过自己、不是自己的岗位、上面没人。
 *   加员工：分到的岗位不超过自己（可以跟自己同一个岗位）。
 *   改员工（名字、手机号、岗位、重设密码、停用启用）：对方不是店主、不是自己、现在的岗位不超过自己，换去的岗位也不超过自己。
 *   同岗位的人互相能改（"不超过"包括一样大）。自己的资料请店主改，自己的密码在"我的"里改（/bar/auth/password）。
 *   没分岗位的员工（用底座接口直接建出来的）当成什么都没开，管后台的人能给他分岗位。
 *   对方挂着任何底座角色的（店主用底座接口给他分的），只有店主能动（见 BarPermService.staffWithin）。
 * - 平台进店（只能看）：岗位、员工给界面的"能不能改"（editable、assignable）一律是假；改的请求在 BarVisitGuard 就被拦下了。
 *
 * 二、账号交给底座，不绕开底座的任何检查；但调底座要绕开底座的"数据范围"
 * 员工的账号、密码、名字、手机号、停用，都交给底座去管，这里不自己存密码。
 * 底座按"数据范围"过滤用户表：没有底座角色的账号只看得到、改得到自己。我们建的员工都没有底座角色（店长也没有），
 * 不绕开的话，店长改别人：查人查不到（报"用户不存在"）、改人改不到（0 行，不报错，接口却回成功）、
 * 查手机号重复只查得到自己（重复的号悄悄存进去）、建账号时名额只数到他自己。
 * 所以这里调底座的地方一律包在 DataPermissionUtils.executeIgnore 里；谁能改谁由上面第一部分管。
 * 只看本店（店铺编号）的那道条件是另一套，不受影响，别家店照样碰不到。
 *
 * 三、账号名和名额交给 BarAccountRules（挂在底座的建账号、改账号、启用上，一处管）：
 * 账号名在所有店里不重名；停用的账号不占名额。这里建账号前自己先查一遍在职的有几个（停用的不算），
 * 满了报"在职账号已满"，免得看到底座的原话；启用时的名额由切面查，这里不再查一遍。
 *
 * 四、首次登录改密码（bar_staff.must_change_pwd）
 * 店主或管后台的人建账号、审批入职、给别人重设密码之后是 1；员工自己改过密码（{@link #changeOwnPassword}）之后是 0。
 * 店主在员工页改自己的密码不算重设，不置 1。前端双端与后端全局守卫（BarMustChangePwdGuard）联合强拦：
 * 未完成改密前仅放行改密、查本人身份、刷新与登出，业务读写接口一律返回 PASSWORD_MUST_CHANGE（1100007036）。已经有的账号不逼着改。
 * 自己改好密码时（不管是不是 1），这个账号以前的登录一律作废，改密码的这台换一份新凭证接着用：
 * 是 1 的是因为临时密码别人也知道；不是 1 的、自己想改的，2026-12-01 用户定也一样（多半是怕密码漏了）。
 *
 * 五、改员工那一行（bar_staff）不能用 updateById
 * positionId 是"总是写"的：拿一个只填了编号和别的栏的新对象去 updateById，会把这个人的岗位清成空。
 * 所以改岗位以外的栏（下次登录先改密码、赠送计数）一律用 LambdaUpdateWrapper 只 set 那几栏。
 * 这里改员工行只锁员工行，不碰订单和班次，跟收银那边"订单 → 班次 → 员工行"的上锁顺序不会互相卡死。
 *
 * 六、其他
 * - 新店自带三个岗位（店长、调酒师、服务员），只补一次（门店设置里记着补过没有）；平台进店时不补，只读现有的。
 * - 停用一个人、给他重设密码之后，他已经登录的手机马上掉线；自己改密码也让这个账号在别的设备上的登录全部掉线，
 *   正在改的这台换新凭证接着用（见第四部分）。
 */
@Service
public class BarStaffService {

    /** 每班赠送最多 10 万元，单位：分 */
    public static final int GIFT_CAP_MAX = 100_000_00;
    /** 员工挂账签单在途上限最多 100 万元，单位：分 */
    public static final int CREDIT_SIGN_CAP_MAX = 1_000_000_00;
    private static final int VIEW_CATEGORY_JSON_MAX = 1000;

    @Resource
    private BarPositionMapper positionMapper;
    @Resource
    private BarStaffMapper staffMapper;
    @Resource
    private cn.iocoder.yudao.module.bar.dal.mysql.BarCategoryMapper categoryMapper;
    @Resource
    private AdminUserService userService;
    @Resource
    private AdminUserMapper userMapper;
    @Resource
    private OAuth2TokenService tokenService;
    @Resource
    private TenantService tenantService;
    @Resource
    private BarPermService permService;
    @Resource
    private BarShopSettingService shopSettingService;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarDeptService deptService;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarStaffOpLogService opLogService;
    @Resource
    private BarBizDayService bizDayService;
    @Resource
    private org.springframework.data.redis.core.StringRedisTemplate stringRedisTemplate;
    @Resource
    private org.springframework.transaction.support.TransactionTemplate transactionTemplate;

    private static final org.springframework.data.redis.core.script.DefaultRedisScript<Long> MOBILE_UNLOCK_LUA =
            new org.springframework.data.redis.core.script.DefaultRedisScript<>(
                    "if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('DEL', KEYS[1]) else return 0 end",
                    Long.class);
    private final Set<String> localMobileLocks = java.util.concurrent.ConcurrentHashMap.newKeySet();

    // ========== 岗位 ==========

    /**
     * 这家店的岗位。新店第一次打开员工页时，先给三个常见的：店长（除了"看账和提成"都开，最多优惠到 7 折，每班赠送不限）、
     * 调酒师、服务员（什么都没开，等店主自己开）。
     * 只补这一次（门店设置里记着补过没有）：店主把岗位删光了，不会再补回来；两个人同时第一次打开，也只补一遍；
     * 第一次打开时店里已经有岗位了（比如先建过），就不另补。平台进店时只读、不补：新店还没补过的，平台看到的是空的
     */
    public List<BarPositionDO> getPositionList() {
        if (!permService.visiting() && !Boolean.TRUE.equals(shopSettingService.get().getPositionsSeeded())) {
            shopSettingService.seedPositionsOnce(() -> {
                if (selectPositions().isEmpty()) {
                    positionMapper.insert(presetManager());
                    positionMapper.insert(preset("调酒师", 2));
                    positionMapper.insert(preset("服务员", 3));
                }
            });
        }
        return selectPositions();
    }

    private List<BarPositionDO> selectPositions() {
        return positionMapper.selectList(new LambdaQueryWrapperX<BarPositionDO>()
                .orderByAsc(BarPositionDO::getSort).orderByAsc(BarPositionDO::getId));
    }

    /** 什么都没开的岗位：不能优惠，每班赠送不限（赠送没开，用不上） */
    private static BarPositionDO preset(String name, int sort) {
        BarPositionDO p = new BarPositionDO();
        p.setName(name);
        p.setSort(sort);
        p.setCanVoid(false);
        p.setCanGift(false);
        p.setGiftCap(null);
        p.setDiscountFloor(BarPositionDO.FLOOR_NONE);
        p.setCanRefund(false);
        p.setCanShift(false);
        p.setCanSeeSales(false);
        p.setCanSeeBooks(false);
        p.setCanPromo(false);
        p.setCanAdmin(false);
        p.setCanStoreWineDirect(true);
        p.setCanAuditWine(false);
        p.setCanViewAllWine(true);
        return p;
    }

    /**
     * 新店自带的店长：退单、赠送（每班不限）、最多优惠到 7 折、退款、交班、看营业数、建优惠、后台管理都开；
     * 看账和提成关着（房租工资、全员的提成默认只给店主，Claude 定）
     */
    private static BarPositionDO presetManager() {
        BarPositionDO p = preset("店长", 1);
        p.setCanVoid(true);
        p.setCanGift(true);
        p.setDiscountFloor(70);
        p.setCanRefund(true);
        p.setCanShift(true);
        p.setCanSeeSales(true);
        p.setCanPromo(true);
        p.setCanAdmin(true);
        p.setCanStoreWineDirect(true);
        p.setCanAuditWine(true);
        p.setCanViewAllWine(true);
        return p;
    }

    /**
     * 加一个岗位。giftLimited：每班赠送限不限额（不限时 giftCap 不管，存空）。
     * 管后台的人加的岗位不能超过自己
     */
    public Long createPosition(BarPositionDO position, boolean giftLimited) {
        if (position.getCanStoreWineDirect() == null) {
            position.setCanStoreWineDirect(Boolean.TRUE);
        }
        if (position.getCanAuditWine() == null) {
            position.setCanAuditWine(Boolean.TRUE.equals(position.getCanAdmin()));
        }
        if (position.getCanViewAllWine() == null) {
            position.setCanViewAllWine(Boolean.TRUE);
        }
        validatePosition(null, position, giftLimited);
        permService.requireWithin(permService.current(), position);
        position.setId(null);
        position.setSort(selectPositions().stream().mapToInt(BarPositionDO::getSort).max().orElse(0) + 1);
        positionMapper.insert(position);
        opLogService.record(cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffOpLogDO.ACT_STAFF_PERM,
                position.getId(), "新增职位「" + position.getName() + "」");
        return position.getId();
    }

    /**
     * 改一个岗位的名字和权限。整条覆盖：每一栏都要带（接口上保证），没带的不是"不变"。
     * 管后台的人：不能改自己所在的岗位、不能改比自己大的岗位，改完也不能超过自己。
     * 1.1.0 Batch 2：同步将职位月度赠额下发给该职位下 custom_gift_cap=0 的员工（手动独立设过的员工 custom_gift_cap=1 绝不覆盖）。
     */
    @Transactional(rollbackFor = Exception.class)
    public void updatePosition(BarPositionDO position, boolean giftLimited, boolean monthlyCapProvided, boolean extPermsProvided) {
        BarPositionDO old = position.getId() == null ? null : positionMapper.selectById(position.getId());
        if (old == null) {
            throw exception(POSITION_NOT_EXISTS);
        }
        Perms me = permService.current();
        requireManageable(me, old);
        if (!monthlyCapProvided) {
            position.setMonthlyGiftCap(old.getMonthlyGiftCap());
        }
        if (!extPermsProvided) {
            position.setExtPermsJson(old.getExtPermsJson());
        }
        validatePosition(old.getId(), position, giftLimited);
        // R2-P1-5：先回填未在旧接口修改的 giftProductIds 与 1.0.4 存酒权限字段再校验 requireWithin，避免老客户端漏传误覆写
        if (position.getGiftProductIds() == null) {
            position.setGiftProductIds(old.getGiftProductIds());
        }
        if (position.getCanStoreWineDirect() == null) {
            position.setCanStoreWineDirect(old.getCanStoreWineDirect() == null ? Boolean.TRUE : old.getCanStoreWineDirect());
        }
        if (position.getCanAuditWine() == null) {
            position.setCanAuditWine(old.getCanAuditWine() != null ? old.getCanAuditWine() : Boolean.TRUE.equals(old.getCanAdmin()));
        }
        if (position.getCanViewAllWine() == null) {
            position.setCanViewAllWine(old.getCanViewAllWine() == null ? Boolean.TRUE : old.getCanViewAllWine());
        }
        permService.requireWithin(me, position);
        position.setSort(null);
        // 每班赠送与月度赠送是"总是写"的：改成不限时写回空
        positionMapper.updateById(position);
        if (monthlyCapProvided && !Objects.equals(old.getMonthlyGiftCap(), position.getMonthlyGiftCap())) {
            // 仅同步跟随职位的员工（custom_gift_cap = 0），绝不覆盖在员工页单独设过额度的员工（custom_gift_cap = 1）
            staffMapper.update(null, new LambdaUpdateWrapper<BarStaffDO>()
                    .eq(BarStaffDO::getPositionId, old.getId())
                    .eq(BarStaffDO::getCustomGiftCap, 0)
                    .set(BarStaffDO::getMonthlyGiftCap, position.getMonthlyGiftCap()));
        }
        opLogService.record(cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffOpLogDO.ACT_STAFF_PERM,
                old.getId(), "修改职位「" + position.getName() + "」权限");
    }

    public void updatePosition(BarPositionDO position, boolean giftLimited) {
        updatePosition(position, giftLimited, false, false);
    }

    /** 0.9.0 #5 按职位保存可赠送商品白名单（null=全店商品可赠，列表=仅允许指定商品ID） */
    public void savePositionGiftProducts(Long positionId, List<Long> productIds) {
        BarPositionDO old = positionId == null ? null : positionMapper.selectById(positionId);
        if (old == null) {
            throw exception(POSITION_NOT_EXISTS);
        }
        Perms me = permService.current();
        requireManageable(me, old);
        List<Long> clean = productIds == null ? null : productIds.stream().filter(Objects::nonNull).distinct().toList();
        // R2-P1-5：对写入的新配置同样校验 requireWithin，杜绝受限管理员把下级岗位扩权为全店可赠或越权酒水
        BarPositionDO check = cn.iocoder.yudao.framework.common.util.object.BeanUtils.toBean(old, BarPositionDO.class);
        check.setGiftProductIds(clean);
        permService.requireWithin(me, check);
        // Helium P0-1：仅精准更新 giftProductIds，严禁 updateById 误把 FieldStrategy.ALWAYS 的 monthlyGiftCap 覆写为 NULL
        positionMapper.update(null, new LambdaUpdateWrapper<BarPositionDO>()
                .eq(BarPositionDO::getId, old.getId())
                .set(BarPositionDO::getGiftProductIds, clean == null ? null : cn.iocoder.yudao.framework.common.util.json.JsonUtils.toJsonString(clean)));
    }

    /** 删一个岗位。上面还有人的删不掉；管后台的人删不了自己所在的、比自己大的 */
    public void deletePosition(Long id) {
        BarPositionDO old = positionMapper.selectById(id);
        if (old == null) {
            throw exception(POSITION_NOT_EXISTS);
        }
        requireManageable(permService.current(), old);
        if (staffMapper.selectCount(BarStaffDO::getPositionId, id) > 0) {
            throw exception(POSITION_HAS_STAFF);
        }
        positionMapper.deleteById(id);
    }

    /** 管后台的人能不能动这个已有的岗位：不是自己所在的，而且不超过自己。店主都能 */
    private void requireManageable(Perms me, BarPositionDO position) {
        if (me.isOwner()) {
            return;
        }
        if (Objects.equals(position.getId(), me.getPositionId())) {
            throw exception(POSITION_IS_MINE);
        }
        if (!permService.within(me, position)) {
            throw exception(POSITION_ABOVE_ME);
        }
    }

    private void validatePosition(Long id, BarPositionDO position, boolean giftLimited) {
        position.setName(position.getName().trim());
        BarPositionDO same = positionMapper.selectOne(BarPositionDO::getName, position.getName());
        if (same != null && !same.getId().equals(id)) {
            throw exception(POSITION_NAME_DUPLICATE);
        }
        Integer floor = position.getDiscountFloor();
        if (floor == null || floor < BarPositionDO.FLOOR_ANY || floor > BarPositionDO.FLOOR_NONE) {
            throw exception(POSITION_FLOOR_INVALID);
        }
        // 每班赠送：不限存空；限额 1 分到 10 万元（界面上按元填，0 不收）
        if (!giftLimited) {
            position.setGiftCap(null);
        } else if (position.getGiftCap() == null || position.getGiftCap() < 1 || position.getGiftCap() > GIFT_CAP_MAX) {
            throw exception(GIFT_CAP_INVALID);
        }
        if (position.getMonthlyGiftCap() != null && (position.getMonthlyGiftCap() < 1 || position.getMonthlyGiftCap() > GIFT_CAP_MAX * 10)) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("月度赠送额度须在 0.01 元到 100 万元之间");
        }
        // 1.4.0 #18/#19 (Helium P0-5 + P2-9)：OWNER-only 高危模块严禁授出到任何非店主职位的工作台白名单（忽略大小写与空白）
        if (StrUtil.isNotBlank(position.getExtPermsJson())) {
            BarPermService.ExtPerms parsed = BarPermService.parseExtPerms(position.getExtPermsJson(), position);
            if (parsed != null && parsed.getWorkbenchModules() != null) {
                for (String mod : parsed.getWorkbenchModules()) {
                    if (mod == null) continue;
                    String norm = mod.trim().toLowerCase(java.util.Locale.ROOT);
                    if (BarPermService.OWNER_ONLY_WB_MODULES.contains(norm)) {
                        throw exception(WB_MODULE_OWNER_ONLY, ownerOnlyModuleLabel(norm));
                    }
                }
            }
        }
    }

    private static String ownerOnlyModuleLabel(String mod) {
        return switch (mod) {
            case "pay_way" -> "支付方式";
            case "comm_rule" -> "提成规则";
            case "param_set" -> "参数设置";
            default -> mod;
        };
    }

    /**
     * 看的人对这个岗位能做什么，给界面变灰用（后端照样拦）：
     * editable 能改开关、改名、删（不超过自己，而且不是自己所在的）；assignable 能把人分进来（不超过自己，可以是自己所在的）。
     * 店主都能；平台进店一律不能
     */
    public PositionFlags positionFlags(Perms me, BarPositionDO position) {
        if (me.isReadOnly()) {
            return new PositionFlags(false, false);
        }
        if (me.isOwner()) {
            return new PositionFlags(true, true);
        }
        boolean within = permService.within(me, position);
        return new PositionFlags(within && !Objects.equals(position.getId(), me.getPositionId()), within);
    }

    /** 看的人对一个岗位能做什么 */
    public record PositionFlags(boolean editable, boolean assignable) {
    }

    // ========== 员工 ==========

    /** 这家店所有的账号（包括店主、包括已停用的） */
    public List<AdminUserDO> getUserList() {
        List<AdminUserDO> users = new ArrayList<>();
        DataPermissionUtils.executeIgnore(() -> users.addAll(userMapper.selectList()));
        users.sort(Comparator.comparing(AdminUserDO::getId));
        return users;
    }

    /** 1.4.0 #21（Helium P2-7）：按主键单查当前租户下单个账号（自动受租户隔离约束，避免事务持锁内全表扫用户） */
    public AdminUserDO getTenantUser(Long userId) {
        if (userId == null) {
            return null;
        }
        final AdminUserDO[] holder = new AdminUserDO[1];
        DataPermissionUtils.executeIgnore(() -> holder[0] = userMapper.selectById(userId));
        return holder[0];
    }

    /** 每个员工在哪个岗位。键是员工编号 */
    public Map<Long, Long> getPositionIdMap() {
        Map<Long, Long> map = new HashMap<>();
        for (BarStaffDO staff : staffMapper.selectList()) {
            if (staff.getPositionId() != null) {
                map.put(staff.getUserId(), staff.getPositionId());
            }
        }
        return map;
    }

    /** 1.1.0 Batch 2：每个员工完整扩展档案（部门、工号、可看部门范围、个人赠品白名单、月度赠额与已用） */
    public Map<Long, BarStaffDO> getStaffMetaMap() {
        Map<Long, BarStaffDO> map = new HashMap<>();
        for (BarStaffDO staff : staffMapper.selectList()) {
            if (staff.getUserId() != null) {
                map.put(staff.getUserId(), staff);
            }
        }
        return map;
    }

    public String currentBizMonth() {
        return bizDayService.today().toString().substring(0, 7);
    }

    /**
     * 看的人能不能改这个员工（名字、手机号、岗位、重设密码、停用启用），给界面变灰用（后端照样拦）。
     * 店主都能（店主自己的账号不能停用，由停用那一步拦）；管后台的人不能改店主、不能改自己、不能改岗位比自己大的；平台进店一律不能。
     * position 是这个员工现在的岗位，没分岗位是空
     */
    public boolean staffEditable(Perms me, Long myUserId, Long userId, boolean owner, BarPositionDO position) {
        if (me.isReadOnly()) {
            return false;
        }
        if (me.isOwner()) {
            return true;
        }
        return !owner && !Objects.equals(userId, myUserId) && permService.staffWithin(me, userId, position);
    }

    /**
     * 1.4.0 #19 (K5 + Helium P0-5)：非店主 staff_mgr/role_mgr 对平级/上级非店主员工（!staffWithin）仅开放纯基础档案编辑
     *（仅允许改 nickname / staffNo / deptId，硬禁改 mobile / password / positionId / status / 权限 / 额度 / 数据范围）。
     * 店主、本人、挂有底座角色的账号及超出本人可见部门范围的员工一律返回 false。
     */
    public boolean staffBasicProfileEditable(Perms me, Long myUserId, Long userId, boolean owner,
                                             BarPositionDO position, BarStaffDO meta, Long defaultDeptId) {
        if (me == null || me.isReadOnly() || me.isOwner() || owner || Objects.equals(userId, myUserId)) {
            return false;
        }
        if (permService.hasBaseRoles(userId)) {
            return false;
        }
        if (permService.staffWithin(me, userId, position)) {
            // 下属员工已经拥有完整 editable=true，无需走受限基础档案模式
            return false;
        }
        if (me.getViewDeptIds() != null && !me.getViewDeptIds().isEmpty()) {
            Long effDept = meta != null && meta.getDeptId() != null ? meta.getDeptId() : defaultDeptId;
            if (effDept == null) {
                return false;
            }
            Set<Long> myTree = deptService.expandSubtreeIds(me.getViewDeptIds());
            if (!myTree.contains(effDept)) {
                return false;
            }
        }
        return true;
    }

    /**
     * 添加员工：建一个能登录的账号，并分好岗位。首次登录要先改密码。
     * 账号名在所有店里不能重复（BarAccountRules 查）；在职账号满了不能加（停用的不算）。
     * Helium P2-NEW-2：外层 Redis 手机号分布式锁 + 内层 TransactionTemplate，确保事务 COMMIT 晚于业务完成且早于释锁。
     */
    public Long createStaff(String username, String password, String nickname, String mobile, Long positionId) {
        String cleanPhone = StrUtil.blankToDefault(StrUtil.trim(mobile), null);
        java.util.function.Supplier<Long> action = () -> transactionTemplate.execute(tx -> {
            shopSettingService.lockShopSettingForUpdate();
            BarPositionDO position = requirePosition(positionId);
            Perms me = permService.current();
            if (!me.isOwner() && !permService.within(me, position)) {
                throw exception(POSITION_ABOVE_ME);
            }
            requireQuota();
            if (cleanPhone != null) {
                assertMobileUniqueInShop(cleanPhone, null);
            }
            UserSaveReqVO reqVO = new UserSaveReqVO();
            reqVO.setUsername(username.trim());
            reqVO.setPassword(password);
            reqVO.setNickname(nickname.trim());
            reqVO.setMobile(cleanPhone);
            reqVO.setPostIds(Collections.emptySet());
            // 绕开数据范围：不然店长建账号时，底座查手机号重复、数名额都只看得到他自己
            Long userId = DataPermissionUtils.executeIgnore(() -> userService.createUser(reqVO));
            setPosition(userId, positionId, true);
            assignDefaultMetaIfEmpty(userId, position, me);
            opLogService.record(cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffOpLogDO.ACT_STAFF_PERM,
                    userId, "新增员工「" + nickname.trim() + "」");
            return userId;
        });
        return cleanPhone != null ? withGlobalMobileLock(cleanPhone, action) : action.get();
    }

    /**
     * 1.1.0 Batch 2：升级版添加员工（手机号必填、密码留空自动生成安全初始密码并回传一次、自动补零工号 01 起可改唯一、部门/可看范围/个人赠品白名单/个人月赠额）。
     * Helium P2-NEW-2：外层 Redis 手机号锁 + 内层 TransactionTemplate，杜绝锁先于事务 COMMIT 释放。
     */
    public CreateStaffV2Result createStaffV2(CreateStaffV2Cmd cmd) {
        if (cmd == null) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("参数不能为空");
        }
        String mobile = StrUtil.trim(cmd.mobile());
        if (!mobile.matches("1\\d{10}")) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("新建员工必须填写 11 位手机号");
        }
        return withGlobalMobileLock(mobile, () -> transactionTemplate.execute(tx -> {
            // 事务首行先持门店锁再读名额与手机号唯一性，杜绝 REPEATABLE READ MVCC 快照并发超额建号
            shopSettingService.lockShopSettingForUpdate();
            BarPositionDO position = requirePosition(cmd.positionId());
            Perms me = permService.current();
            if (!me.isOwner() && !permService.within(me, position)) {
                throw exception(POSITION_ABOVE_ME);
            }
            boolean creditOn = Boolean.TRUE.equals(cmd.creditSignEnabled());
            validateStaffOverridesWithin(me, cmd.giftProductIdsOverride(), cmd.monthlyGiftCap(), cmd.customGiftCap(),
                    true, cmd.viewDeptIds(),
                    true, cmd.viewCategoryIds(),
                    creditOn || cmd.creditSignCap() != null, creditOn, cmd.creditSignCap());
            String viewCategoryJson = normalizeAndValidateCategoryIdsJson(cmd.viewCategoryIds());
            requireQuota();
            assertMobileUniqueInShop(mobile, null);
            String rawPwd = StrUtil.trim(cmd.password());
            boolean autoPwd = StrUtil.isBlank(rawPwd);
            String finalPwd = autoPwd ? generateTempPassword() : rawPwd;
            if (finalPwd.length() < 6 || finalPwd.length() > 16) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("密码长度须为 6 到 16 位");
            }
            String uname = StrUtil.trim(cmd.username());
            if (StrUtil.isBlank(uname)) {
                String shopCode = shopSettingService.ensureShopCode();
                uname = resolveGlobalUniqueUsername(mobile, shopCode);
            }
            Long resolvedDeptId = resolveDeptId(cmd.deptId());
            requireDeptWithinScope(me, resolvedDeptId);
            String resolvedStaffNo = resolveUniqueStaffNo(cmd.staffNo(), null);

            UserSaveReqVO reqVO = new UserSaveReqVO();
            reqVO.setUsername(uname);
            reqVO.setPassword(finalPwd);
            reqVO.setNickname(cmd.nickname().trim());
            reqVO.setMobile(mobile);
            reqVO.setPostIds(Collections.emptySet());
            Long userId = DataPermissionUtils.executeIgnore(() -> userService.createUser(reqVO));
            setPosition(userId, cmd.positionId(), true);

            boolean customCap = Boolean.TRUE.equals(cmd.customGiftCap());
            Integer effMonthlyCap = customCap ? cmd.monthlyGiftCap() : position.getMonthlyGiftCap();
            String viewDeptJson = normalizeIdListJson(cmd.viewDeptIds(), false);
            String giftOverrideJson = cmd.giftProductIdsOverride() == null ? null : normalizeIdListJson(cmd.giftProductIdsOverride(), true);

            try {
                staffMapper.update(null, new LambdaUpdateWrapper<BarStaffDO>()
                        .eq(BarStaffDO::getUserId, userId)
                        .set(BarStaffDO::getDeptId, resolvedDeptId)
                        .set(BarStaffDO::getStaffNo, resolvedStaffNo)
                        .set(BarStaffDO::getStaffNoActive, resolvedStaffNo)
                        .set(BarStaffDO::getViewDeptIds, viewDeptJson)
                        .set(BarStaffDO::getViewCategoryIds, viewCategoryJson)
                        .set(BarStaffDO::getGiftProductIdsOverride, giftOverrideJson)
                        .set(BarStaffDO::getCustomGiftCap, customCap ? 1 : 0)
                        .set(BarStaffDO::getMonthlyGiftCap, effMonthlyCap)
                        .set(BarStaffDO::getCreditSignEnabled, creditOn)
                        .set(BarStaffDO::getCreditSignCap, cmd.creditSignCap())
                        .set(BarStaffDO::getCreditInFlight, 0));
            } catch (org.springframework.dao.DuplicateKeyException e) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("工号「" + resolvedStaffNo + "」已被其他员工使用");
            }
            opLogService.record(cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffOpLogDO.ACT_STAFF_PERM,
                    userId, "新建员工「" + cmd.nickname().trim() + "」(工号 " + resolvedStaffNo + ")");
            return new CreateStaffV2Result(userId, uname, resolvedStaffNo, autoPwd ? finalPwd : null);
        }));
    }

    /**
     * 1.1.0 Batch 2 & 1.4.0 #19 (K5 + Helium P0-5)：升级版编辑员工。
     * - 店主或编辑下属（staffWithin）：完整放行（含姓名/手机/密码/职位/部门/工号/范围/赠额/挂账）；
     * - 非店主编辑平级/上级非店主且无底座角色员工（!staffWithin）：严格限定纯基础档案白名单（仅允许改 nickname / staffNo / deptId），
     *   携带任何 mobile / positionId / password / 数据范围 / 赠额 / 挂账字段一律硬拒 STAFF_ABOVE_ME；
     * - 店主账号与本人账号 100% 不可被非店主触碰。
     */
    @Transactional(rollbackFor = Exception.class)
    public void updateStaffV2(UpdateStaffV2Cmd cmd) {
        shopSettingService.lockShopSettingForUpdate();
        AdminUserDO targetUser = requireStaff(cmd.userId());
        Long myId = SecurityFrameworkUtils.getLoginUserId();
        boolean owner = permService.isOwner(cmd.userId());
        Perms me = permService.current();
        BarPositionDO currentPos = owner ? null : positionOf(cmd.userId());

        if (!me.isOwner()) {
            if (owner) {
                throw exception(STAFF_IS_OWNER);
            }
            if (Objects.equals(cmd.userId(), myId)) {
                throw exception(STAFF_SELF_EDIT);
            }
            if (!permService.staffWithin(me, cmd.userId(), currentPos)) {
                if (permService.hasBaseRoles(cmd.userId())) {
                    throw exception(STAFF_ABOVE_ME);
                }
                // 防改店长手机号/密码/职位夺权硬锁：平级/上级仅允许纯基础档案白名单（nickname / staffNo / deptId）
                if (cmd.mobile() != null
                        || cmd.positionId() != null
                        || StrUtil.isNotBlank(cmd.password())
                        || cmd.viewDeptIdsProvided()
                        || cmd.viewCategoryIdsProvided()
                        || cmd.giftOverrideProvided()
                        || cmd.monthlyCapProvided()
                        || cmd.creditSignProvided()) {
                    throw exception(STAFF_ABOVE_ME);
                }
                BarStaffDO existingRow = staffMapper.selectOne(BarStaffDO::getUserId, cmd.userId());
                List<cn.iocoder.yudao.module.bar.dal.dataobject.BarDeptDO> allDepts = deptService.listAllReadOnly();
                Map<Long, cn.iocoder.yudao.module.bar.dal.dataobject.BarDeptDO> deptById = allDepts.stream()
                        .collect(java.util.stream.Collectors.toMap(
                                cn.iocoder.yudao.module.bar.dal.dataobject.BarDeptDO::getId, d -> d, (a, b) -> a));
                Long defDept = allDepts.stream().filter(d -> Boolean.TRUE.equals(d.getIsDefault()))
                        .map(cn.iocoder.yudao.module.bar.dal.dataobject.BarDeptDO::getId)
                        .findFirst().orElse(allDepts.isEmpty() ? null : allDepts.get(0).getId());
                Long curDept = existingRow != null && existingRow.getDeptId() != null ? existingRow.getDeptId() : defDept;
                if (me.getViewDeptIds() != null && !me.getViewDeptIds().isEmpty()) {
                    Set<Long> myTree = deptService.expandSubtreeIds(me.getViewDeptIds());
                    if (curDept == null || !myTree.contains(curDept)) {
                        throw exception(STAFF_ABOVE_ME);
                    }
                }
                Long resolvedDeptId = null;
                String deptChangeLog = "";
                if (cmd.deptId() != null) {
                    resolvedDeptId = resolveDeptId(cmd.deptId());
                    requireDeptWithinScope(me, resolvedDeptId);
                    // Carbon P2-1：禁将平级/上级员工调入关闭订台或关闭提成的部门变相剥夺业务权限
                    if (!Objects.equals(curDept, resolvedDeptId)) {
                        cn.iocoder.yudao.module.bar.dal.dataobject.BarDeptDO oldDept = curDept == null ? null : deptById.get(curDept);
                        cn.iocoder.yudao.module.bar.dal.dataobject.BarDeptDO newDept = deptById.get(resolvedDeptId);
                        boolean oldCanBook = oldDept == null || !Boolean.FALSE.equals(oldDept.getCanBook());
                        boolean newCanBook = newDept == null || !Boolean.FALSE.equals(newDept.getCanBook());
                        boolean oldComm = oldDept == null || !Boolean.FALSE.equals(oldDept.getCommissionEnabled());
                        boolean newComm = newDept == null || !Boolean.FALSE.equals(newDept.getCommissionEnabled());
                        if ((oldCanBook && !newCanBook) || (oldComm && !newComm)) {
                            throw exception(STAFF_ABOVE_ME);
                        }
                        String oldNm = oldDept != null ? oldDept.getName() : "默认部门";
                        String newNm = newDept != null ? newDept.getName() : String.valueOf(resolvedDeptId);
                        deptChangeLog = "（部门 " + oldNm + " → " + newNm + "）";
                    }
                }
                AdminUserDO basicUser = new AdminUserDO();
                basicUser.setId(targetUser.getId());
                basicUser.setNickname(cmd.nickname().trim());
                DataPermissionUtils.executeIgnore(() -> userMapper.updateById(basicUser));

                BarStaffDO row = existingRow;
                if (row == null) {
                    row = new BarStaffDO();
                    row.setUserId(cmd.userId());
                    row.setPositionId(null);
                    row.setMustChangePwd(false);
                    staffMapper.insert(row);
                }
                LambdaUpdateWrapper<BarStaffDO> uw = new LambdaUpdateWrapper<BarStaffDO>()
                        .eq(BarStaffDO::getId, row.getId());
                if (resolvedDeptId != null) {
                    uw.set(BarStaffDO::getDeptId, resolvedDeptId);
                }
                if (StrUtil.isNotBlank(cmd.staffNo())) {
                    String sn = resolveUniqueStaffNo(cmd.staffNo(), row.getId());
                    uw.set(BarStaffDO::getStaffNo, sn);
                    uw.set(BarStaffDO::getStaffNoActive, sn);
                }
                if (StrUtil.isNotBlank(uw.getSqlSet())) {
                    try {
                        staffMapper.update(null, uw);
                    } catch (org.springframework.dao.DuplicateKeyException e) {
                        throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("该工号已被其他员工使用");
                    }
                }
                opLogService.record(cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffOpLogDO.ACT_STAFF_PERM,
                        cmd.userId(), "修改员工「" + cmd.nickname().trim() + "」基础档案" + deptChangeLog);
                return;
            }
        }

        updateStaff(cmd.userId(), cmd.nickname(), cmd.mobile(), cmd.positionId(), cmd.password());
        if (!owner) {
            validateStaffOverridesWithin(me, cmd.giftProductIdsOverride(), cmd.monthlyGiftCap(), cmd.customGiftCap(),
                    cmd.viewDeptIdsProvided(), cmd.viewDeptIds(),
                    cmd.viewCategoryIdsProvided(), cmd.viewCategoryIds(),
                    cmd.creditSignProvided(), Boolean.TRUE.equals(cmd.creditSignEnabled()), cmd.creditSignCap());
        }
        String validatedViewCatJson = (!owner && cmd.viewCategoryIdsProvided())
                ? normalizeAndValidateCategoryIdsJson(cmd.viewCategoryIds()) : null;
        BarStaffDO row = staffMapper.selectOne(BarStaffDO::getUserId, cmd.userId());
        if (row == null) {
            // 店主或历史无 bar_staff 行时补建档案行以保存工号与部门
            row = new BarStaffDO();
            row.setUserId(cmd.userId());
            row.setPositionId(owner ? null : cmd.positionId());
            row.setMustChangePwd(false);
            staffMapper.insert(row);
        }
        LambdaUpdateWrapper<BarStaffDO> uw = new LambdaUpdateWrapper<BarStaffDO>()
                .eq(BarStaffDO::getId, row.getId());
        if (cmd.deptId() != null) {
            Long resolvedDeptId = resolveDeptId(cmd.deptId());
            requireDeptWithinScope(me, resolvedDeptId);
            uw.set(BarStaffDO::getDeptId, resolvedDeptId);
        }
        if (StrUtil.isNotBlank(cmd.staffNo())) {
            String sn = resolveUniqueStaffNo(cmd.staffNo(), row.getId());
            uw.set(BarStaffDO::getStaffNo, sn);
            uw.set(BarStaffDO::getStaffNoActive, sn);
        }
        if (cmd.viewDeptIdsProvided()) {
            uw.set(BarStaffDO::getViewDeptIds, normalizeIdListJson(cmd.viewDeptIds(), false));
        }
        if (!owner && cmd.viewCategoryIdsProvided()) {
            uw.set(BarStaffDO::getViewCategoryIds, validatedViewCatJson);
        }
        if (cmd.giftOverrideProvided()) {
            uw.set(BarStaffDO::getGiftProductIdsOverride,
                    cmd.giftProductIdsOverride() == null ? null : normalizeIdListJson(cmd.giftProductIdsOverride(), true));
        }
        if (!owner && cmd.monthlyCapProvided()) {
            boolean custom = Boolean.TRUE.equals(cmd.customGiftCap());
            BarPositionDO pos = cmd.positionId() == null ? null : positionMapper.selectById(cmd.positionId());
            Integer capToStore = custom ? cmd.monthlyGiftCap() : (pos == null ? null : pos.getMonthlyGiftCap());
            uw.set(BarStaffDO::getCustomGiftCap, custom ? 1 : 0);
            uw.set(BarStaffDO::getMonthlyGiftCap, capToStore);
        }
        if (!owner && cmd.creditSignProvided()) {
            boolean creditOn = Boolean.TRUE.equals(cmd.creditSignEnabled());
            uw.set(BarStaffDO::getCreditSignEnabled, creditOn);
            uw.set(BarStaffDO::getCreditSignCap, cmd.creditSignCap());
        }
        if (StrUtil.isNotBlank(uw.getSqlSet())) {
            try {
                staffMapper.update(null, uw);
            } catch (org.springframework.dao.DuplicateKeyException e) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("该工号已被其他员工使用");
            }
        }
        opLogService.record(cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffOpLogDO.ACT_STAFF_PERM,
                cmd.userId(), "修改员工「" + cmd.nickname().trim() + "」档案与赠额配置");
    }

    /** 1.1.0 L3 P1-6：受限主管（非店主且限定了 viewDeptIds）建/改员工部门时，目标部门必须落在自身可见部门子树内 */
    void requireDeptWithinScope(Perms me, Long targetDeptId) {
        if (me == null || me.isOwner() || targetDeptId == null) {
            return;
        }
        List<Long> myScope = me.getViewDeptIds();
        if (myScope == null || myScope.isEmpty()) {
            return;
        }
        Set<Long> allowed = deptService.expandSubtreeIds(myScope);
        if (!allowed.contains(targetDeptId)) {
            throw exception(PERM_DENIED, "将员工划入可见范围以外的部门");
        }
    }

    /** 1.1.0 Batch 2：批量设置员工月度赠送额度（支持独立覆盖 custom_gift_cap=1 或恢复跟随职位 custom_gift_cap=0） */
    @Transactional(rollbackFor = Exception.class)
    public int batchSetMonthlyGiftCap(List<Long> userIds, Integer monthlyGiftCap, boolean followPosition) {
        if (userIds == null || userIds.isEmpty()) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("请至少选择 1 名员工");
        }
        if (!followPosition && monthlyGiftCap != null && (monthlyGiftCap < 1 || monthlyGiftCap > GIFT_CAP_MAX * 10)) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("月度赠送额度须在 0.01 元到 100 万元之间");
        }
        Perms me = permService.current();
        Long myId = SecurityFrameworkUtils.getLoginUserId();
        if (!followPosition) {
            validateStaffOverridesWithin(me, null, monthlyGiftCap, true, false, null, false, null, false, false, null);
        }
        List<Long> uniqIds = userIds.stream().filter(Objects::nonNull).distinct().sorted().toList();
        int updated = 0;
        for (Long uid : uniqIds) {
            requireStaff(uid);
            if (permService.isOwner(uid)) {
                throw exception(STAFF_IS_OWNER);
            }
            if (!me.isOwner() && Objects.equals(uid, myId)) {
                throw exception(STAFF_SELF_EDIT);
            }
            BarPositionDO pos = positionOf(uid);
            if (!me.isOwner() && !permService.staffWithin(me, uid, pos)) {
                throw exception(STAFF_ABOVE_ME);
            }
            BarStaffDO row = staffMapper.selectOne(new LambdaQueryWrapperX<BarStaffDO>()
                    .eq(BarStaffDO::getUserId, uid).last("FOR UPDATE"));
            if (row == null) continue;
            Integer cap = followPosition ? (pos == null ? null : pos.getMonthlyGiftCap()) : monthlyGiftCap;
            staffMapper.update(null, new LambdaUpdateWrapper<BarStaffDO>()
                    .eq(BarStaffDO::getId, row.getId())
                    .set(BarStaffDO::getCustomGiftCap, followPosition ? 0 : 1)
                    .set(BarStaffDO::getMonthlyGiftCap, cap));
            updated++;
        }
        opLogService.record(cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffOpLogDO.ACT_STAFF_PERM,
                null, "批量调整 " + updated + " 名员工月度赠额" + (followPosition ? "（恢复跟随职位）" : (monthlyGiftCap == null ? "（不限）" : ("（¥" + BarPermService.yuanText(monthlyGiftCap) + "）"))));
        return updated;
    }

    public cn.iocoder.yudao.framework.common.pojo.PageResult<cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffOpLogDO> getStaffOpLogs(
            Long operatorId, String actionType, int pageNo, int pageSize) {
        Perms me = permService.current();
        Long myId = SecurityFrameworkUtils.getLoginUserId();
        Set<Long> allowedDeptUsers = deptService.allowedDeptUserIds(me);
        cn.iocoder.yudao.framework.common.pojo.PageResult<cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffOpLogDO> res;
        if (operatorId != null) {
            requireStaff(operatorId);
            if (!me.isOwner() && !Objects.equals(operatorId, myId)) {
                if (!permService.staffWithin(me, operatorId, positionOf(operatorId))) {
                    throw exception(STAFF_ABOVE_ME);
                }
                if (allowedDeptUsers != null && !allowedDeptUsers.contains(operatorId)) {
                    throw exception(STAFF_ABOVE_ME);
                }
            }
            res = opLogService.pageByOperator(operatorId, actionType, pageNo, pageSize);
        } else if (me.isOwner()) {
            res = opLogService.pageByOperator(null, actionType, pageNo, pageSize);
        } else {
            // Helium P1-4：非店主省略 operatorId 时仅允许检索本人及权限不超过自己且在授权部门范围内的员工日志
            Set<Long> allowedOps = new LinkedHashSet<>();
            if (myId != null) allowedOps.add(myId);
            Map<Long, Long> posIdMap = getPositionIdMap();
            Map<Long, BarPositionDO> posMap = getPositionList().stream()
                    .collect(java.util.stream.Collectors.toMap(BarPositionDO::getId, p -> p, (a, b) -> a));
            for (AdminUserDO u : getUserList()) {
                Long uid = u.getId();
                if (uid == null || Objects.equals(uid, myId) || permService.isOwner(uid)) continue;
                if (allowedDeptUsers != null && !allowedDeptUsers.contains(uid)) continue;
                BarPositionDO up = posMap.get(posIdMap.get(uid));
                if (permService.staffWithin(me, uid, up)) {
                    allowedOps.add(uid);
                }
            }
            res = opLogService.pageByOperators(allowedOps, actionType, pageNo, pageSize);
        }
        // 金额遮罩角色（隐藏订单/充值/赠送金额任一开启）同步脱敏日志摘要中的金额数字（1.5.0 Carbon P1-2）
        if (!me.isOwner() && me.getExtPerms() != null
                && (Boolean.TRUE.equals(me.getExtPerms().getHideOrderAmount())
                || Boolean.TRUE.equals(me.getExtPerms().getHideTopupAmount())
                || Boolean.TRUE.equals(me.getExtPerms().getHideGiftAmount()))
                && res.getList() != null) {
            for (var lg : res.getList()) {
                if (lg.getSummary() != null) {
                    lg.setSummary(lg.getSummary().replaceAll("¥\\s*[0-9]+(?:\\.[0-9]+)?", "¥--"));
                }
            }
        }
        return res;
    }

    private void validateStaffOverridesWithin(Perms me, List<Long> giftOverride, Integer monthlyCap, Boolean customCap,
                                              boolean viewDeptIdsProvided, List<Long> viewDeptIds,
                                              boolean viewCategoryIdsProvided, List<Long> viewCategoryIds,
                                              boolean creditSignProvided, boolean creditSignEnabled, Integer creditSignCap) {
        // Helium P2-12：统一校验个人独立月度赠额上下界（1 分 ~ 100 万元）
        if (Boolean.TRUE.equals(customCap) && monthlyCap != null && (monthlyCap < 1 || monthlyCap > GIFT_CAP_MAX * 10)) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("月度赠送额度须在 0.01 元到 100 万元之间");
        }
        // 1.3.0 Slice 2 (#14b)：校验员工挂账签单开关与额度（开启必设额度 0.01 元 ~ 100 万元）
        if (creditSignProvided) {
            if (creditSignEnabled) {
                if (creditSignCap == null || creditSignCap < 1 || creditSignCap > CREDIT_SIGN_CAP_MAX) {
                    throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("开启挂账签单须设置挂账额度（0.01 元到 100 万元）");
                }
            } else if (creditSignCap != null && (creditSignCap < 1 || creditSignCap > CREDIT_SIGN_CAP_MAX)) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("挂账额度须在 0.01 元到 100 万元之间");
            }
        }
        if (me.isOwner()) return;
        if (Boolean.TRUE.equals(customCap) && me.getMonthlyGiftCap() != null
                && (monthlyCap == null || monthlyCap > me.getMonthlyGiftCap())) {
            throw exception(PERM_GRANT_GIFT_CAP, "月度赠额 ¥" + BarPermService.yuanText(me.getMonthlyGiftCap()));
        }
        if (giftOverride != null && me.getGiftProductIds() != null) {
            Set<Long> myAllowed = new HashSet<>(me.getGiftProductIds());
            for (Long pid : giftOverride) {
                if (pid != null && !myAllowed.contains(pid)) {
                    throw exception(PERM_GRANT_SWITCH, "超出本人权限的可赠商品");
                }
            }
        }
        // Helium P0-2：非店主且自身被限制了 viewDeptIds 时，严禁授出全店视角或超出自己部门子树的范围
        if (viewDeptIdsProvided && me.getViewDeptIds() != null && !me.getViewDeptIds().isEmpty()) {
            List<Long> targetClean = viewDeptIds == null ? List.of() : viewDeptIds.stream().filter(x -> x != null && x > 0).distinct().toList();
            if (targetClean.isEmpty()) {
                throw exception(PERM_GRANT_SWITCH, "全店部门数据范围（超过本人可见部门）");
            }
            Set<Long> myTree = deptService.expandSubtreeIds(me.getViewDeptIds());
            Set<Long> targetTree = deptService.expandSubtreeIds(targetClean);
            if (!myTree.containsAll(targetTree)) {
                throw exception(PERM_GRANT_SWITCH, "超出本人可见范围的部门数据权限");
            }
        }
        // 1.3.0 Slice 2 (#14a)：非店主且自身被限制了 viewCategoryIds 时，严禁授出全部分类或超出自己可见分类的范围
        if (viewCategoryIdsProvided && me.getViewCategoryIds() != null && !me.getViewCategoryIds().isEmpty()) {
            List<Long> targetCats = viewCategoryIds == null ? List.of() : viewCategoryIds.stream().filter(x -> x != null && x > 0).distinct().toList();
            if (targetCats.isEmpty()) {
                throw exception(PERM_GRANT_SWITCH, "全店商品分类数据范围（超过本人可见分类）");
            }
            Set<Long> myCats = new HashSet<>(me.getViewCategoryIds());
            if (!myCats.containsAll(targetCats)) {
                throw exception(PERM_GRANT_SWITCH, "超出本人可见范围的商品分类数据权限");
            }
        }
        // 1.3.0 Slice 2 (#14b)：非店主不得给他人开通自己没有的挂账签单权，或授予超过本人挂账上限的额度
        if (creditSignProvided && creditSignEnabled) {
            if (!me.isCreditSignEnabled()) {
                throw exception(PERM_GRANT_SWITCH, "员工挂账签单");
            }
            if (me.getCreditSignCap() != null && (creditSignCap == null || creditSignCap > me.getCreditSignCap())) {
                throw exception(PERM_GRANT_SWITCH, "超出本人挂账上限（本人上限 ¥" + BarPermService.yuanText(me.getCreditSignCap()) + "）");
            }
        }
    }

    /** 校验商品分类 ID 均属于本店且未删，序列化后不超过 1000 字符（NULL/空代表全部分类；非正数直接报错不静默吞错） */
    private String normalizeAndValidateCategoryIdsJson(List<Long> rawIds) {
        if (rawIds == null || rawIds.isEmpty()) return null;
        List<Long> clean = new ArrayList<>();
        Set<Long> seen = new LinkedHashSet<>();
        for (Long x : rawIds) {
            if (x == null || x <= 0) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("商品分类编号无效");
            }
            if (seen.add(x)) {
                clean.add(x);
            }
        }
        List<cn.iocoder.yudao.module.bar.dal.dataobject.BarCategoryDO> found = categoryMapper.selectList(
                new LambdaQueryWrapperX<cn.iocoder.yudao.module.bar.dal.dataobject.BarCategoryDO>()
                        .select(cn.iocoder.yudao.module.bar.dal.dataobject.BarCategoryDO::getId)
                        .in(cn.iocoder.yudao.module.bar.dal.dataobject.BarCategoryDO::getId, clean));
        if (found.size() != clean.size()) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("所选商品分类不存在");
        }
        String json = cn.iocoder.yudao.framework.common.util.json.JsonUtils.toJsonString(clean);
        if (json.length() > VIEW_CATEGORY_JSON_MAX) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("可查看商品分类数量过多");
        }
        return json;
    }

    private Long resolveDeptId(Long deptId) {
        // Helium P2-13：与 BarDeptService.delete() 共用 shopSetting 排他锁，防止并发删部门导致员工 dept_id 悬空
        shopSettingService.lockShopSettingForUpdate();
        if (deptId == null || deptId <= 0) {
            return deptService.ensureDefaultDept();
        }
        boolean exists = deptService.listAllReadOnly().stream().anyMatch(d -> deptId.equals(d.getId()));
        if (!exists) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("所选部门不存在");
        }
        return deptId;
    }

    private String resolveUniqueStaffNo(String rawNo, Long excludeStaffRowId) {
        String clean = StrUtil.trim(rawNo);
        if (StrUtil.isBlank(clean)) {
            return nextAutoStaffNo();
        }
        if (clean.length() > 16 || !clean.matches("^[A-Za-z0-9_-]{1,16}$")) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("工号仅支持 1~16 位字母、数字、横线或下划线");
        }
        BarStaffDO dup = staffMapper.selectOne(BarStaffDO::getStaffNoActive, clean);
        if (dup != null && !Objects.equals(dup.getId(), excludeStaffRowId)) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("工号「" + clean + "」已存在，请换一个");
        }
        return clean;
    }

    String nextAutoStaffNo() {
        List<BarStaffDO> rows = staffMapper.selectList();
        Set<String> used = new HashSet<>();
        int maxNum = 0;
        for (BarStaffDO r : rows) {
            String sn = StrUtil.trim(r.getStaffNo());
            if (StrUtil.isNotBlank(sn)) {
                used.add(sn);
                if (sn.matches("^\\d{1,6}$")) {
                    maxNum = Math.max(maxNum, Integer.parseInt(sn));
                }
            }
        }
        int next = maxNum + 1;
        String cand = String.format("%02d", next);
        while (used.contains(cand)) {
            next++;
            cand = String.format("%02d", next);
        }
        return cand;
    }

    private void assignDefaultMetaIfEmpty(Long userId, BarPositionDO position, Perms creatorPerms) {
        BarStaffDO row = staffMapper.selectOne(BarStaffDO::getUserId, userId);
        if (row == null) return;
        String sn = StrUtil.isNotBlank(row.getStaffNo()) ? row.getStaffNo() : nextAutoStaffNo();
        Long did = row.getDeptId() != null ? row.getDeptId() : deptService.ensureDefaultDept();
        // 防老接口 /bar/staff/create 绕过数据范围隔离：受限主管建号时自动继承自身部门/分类范围，且默认关闭挂账签单
        String inheritDeptJson = (creatorPerms != null && !creatorPerms.isOwner()
                && creatorPerms.getViewDeptIds() != null && !creatorPerms.getViewDeptIds().isEmpty())
                ? normalizeIdListJson(creatorPerms.getViewDeptIds(), false) : null;
        String inheritCatJson = (creatorPerms != null && !creatorPerms.isOwner()
                && creatorPerms.getViewCategoryIds() != null && !creatorPerms.getViewCategoryIds().isEmpty())
                ? normalizeIdListJson(creatorPerms.getViewCategoryIds(), false) : null;
        LambdaUpdateWrapper<BarStaffDO> uw = new LambdaUpdateWrapper<BarStaffDO>()
                .eq(BarStaffDO::getId, row.getId())
                .set(BarStaffDO::getDeptId, did)
                .set(BarStaffDO::getStaffNo, sn)
                .set(BarStaffDO::getStaffNoActive, sn)
                .set(BarStaffDO::getCustomGiftCap, 0)
                .set(BarStaffDO::getMonthlyGiftCap, position == null ? null : position.getMonthlyGiftCap())
                .set(BarStaffDO::getCreditSignEnabled, false)
                .set(BarStaffDO::getCreditInFlight, 0);
        if (inheritDeptJson != null) {
            uw.set(BarStaffDO::getViewDeptIds, inheritDeptJson);
        }
        if (inheritCatJson != null) {
            uw.set(BarStaffDO::getViewCategoryIds, inheritCatJson);
        }
        staffMapper.update(null, uw);
    }

    static String normalizeIdListJson(List<Long> ids, boolean keepEmptyArray) {
        if (ids == null) return null;
        List<Long> clean = ids.stream().filter(x -> x != null && x > 0).distinct().toList();
        if (clean.isEmpty() && !keepEmptyArray) return null;
        return cn.iocoder.yudao.framework.common.util.json.JsonUtils.toJsonString(clean);
    }

    static String generateTempPassword() {
        StringBuilder sb = new StringBuilder(TEMP_PASSWORD_LENGTH);
        for (int i = 0; i < TEMP_PASSWORD_LENGTH; i++) {
            sb.append(TEMP_PASSWORD_CHARS.charAt(RANDOM.nextInt(TEMP_PASSWORD_CHARS.length())));
        }
        return sb.toString();
    }

    public record CreateStaffV2Cmd(String nickname, String username, String password, String mobile, Long positionId,
                                   Long deptId, String staffNo, List<Long> viewDeptIds, List<Long> viewCategoryIds,
                                   List<Long> giftProductIdsOverride, Integer monthlyGiftCap, Boolean customGiftCap,
                                   Boolean creditSignEnabled, Integer creditSignCap) {}

    public record CreateStaffV2Result(Long userId, String username, String staffNo, String initPassword) {}

    public record UpdateStaffV2Cmd(Long userId, String nickname, String mobile, Long positionId, String password,
                                   Long deptId, String staffNo, boolean viewDeptIdsProvided, List<Long> viewDeptIds,
                                   boolean viewCategoryIdsProvided, List<Long> viewCategoryIds,
                                   boolean giftOverrideProvided, List<Long> giftProductIdsOverride,
                                   boolean monthlyCapProvided, Integer monthlyGiftCap, Boolean customGiftCap,
                                   boolean creditSignProvided, Boolean creditSignEnabled, Integer creditSignCap) {}

    /**
     * 改名字、手机号、岗位；newPassword 不空的时候顺便重设密码（给别人重设的，他下次登录要先改密码），
     * 并让他已经登录的手机马上掉线。店主的岗位不在这里改（店主不属于任何岗位）
     */
    @Transactional(rollbackFor = Exception.class)
    public void updateStaff(Long userId, String nickname, String mobile, Long positionId, String newPassword) {
        shopSettingService.lockShopSettingForUpdate();
        AdminUserDO user = requireStaff(userId);
        Long myId = SecurityFrameworkUtils.getLoginUserId();
        boolean owner = permService.isOwner(userId);
        BarPositionDO newPosition = owner ? null : requirePosition(positionId);
        Perms me = permService.current();
        if (!me.isOwner()) {
            if (owner) {
                throw exception(STAFF_IS_OWNER);
            }
            if (Objects.equals(userId, myId)) {
                throw exception(STAFF_SELF_EDIT);
            }
            if (!permService.staffWithin(me, userId, positionOf(userId))) {
                throw exception(STAFF_ABOVE_ME);
            }
            if (!permService.within(me, newPosition)) {
                throw exception(POSITION_ABOVE_ME);
            }
        }
        String phone = StrUtil.blankToDefault(StrUtil.trim(mobile), "");
        if (!phone.isEmpty()) {
            assertMobileUniqueInShop(phone, userId);
        }
        AdminUserDO update = new AdminUserDO();
        update.setId(user.getId());
        update.setNickname(nickname.trim());
        update.setMobile(phone);
        // 绕开数据范围：不然店长改别人是 0 行、不报错
        DataPermissionUtils.executeIgnore(() -> userMapper.updateById(update));
        if (!owner) {
            setPosition(userId, positionId, false);
        }
        if (StrUtil.isNotBlank(newPassword)) {
            DataPermissionUtils.executeIgnore(() -> userService.updateUserPassword(userId, newPassword));
            if (!Objects.equals(userId, myId)) {
                setMustChangePwd(userId, true);
            }
            tokenService.removeAdminUserTokens(List.of(userId));
        }
    }

    /**
     * 停用、启用。停用之后他已经登录的手机马上掉线。启用时在职账号满了不让启用（BarAccountRules 查）。
     * 店主的账号不能停用，自己不能停用自己；管后台的人不能停用、启用岗位比自己大的
     */
    @Transactional(rollbackFor = Exception.class)
    public void updateStaffStatus(Long userId, Integer status) {
        shopSettingService.lockShopSettingForUpdate();
        requireStaff(userId);
        if (permService.isOwner(userId)) {
            throw exception(STAFF_IS_OWNER);
        }
        if (userId.equals(SecurityFrameworkUtils.getLoginUserId())) {
            throw exception(STAFF_IS_SELF);
        }
        Perms me = permService.current();
        if (!permService.staffWithin(me, userId, positionOf(userId))) {
            throw exception(STAFF_ABOVE_ME);
        }
        // 绕开数据范围：不然店长查不到别人，底座报"用户不存在"
        DataPermissionUtils.executeIgnore(() -> userService.updateUserStatus(userId, status));
        if (!CommonStatusEnum.ENABLE.getStatus().equals(status)) {
            tokenService.removeAdminUserTokens(List.of(userId));
        }
    }

    /** 临时密码用的字：去掉了容易看错的 0 O o 1 l I */
    private static final String TEMP_PASSWORD_CHARS = "abcdefghijkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final int TEMP_PASSWORD_LENGTH = 8;
    private static final SecureRandom RANDOM = new SecureRandom();

    /**
     * 0.6.6 重置一个员工的密码：系统随机生成一个 8 位的临时密码（字母加数字，SecureRandom），回给界面给店主或店长看一次，
     * 不存明文、不写日志。跟"改员工时填新密码"是同一套后果：他下次登录要先改密码（must_change_pwd 置 1）、
     * 已经登录的手机马上掉线（登录凭证和续期凭证都作废）。
     * 谁能重置谁，也跟改员工一样：店主的一律不能重置（店主自己点也不行，走"我的"里的改密码）；
     * 管后台的人不能重置自己的（同样走改密码）、不能重置岗位比自己大的。别家店的人在这里查不到。
     */
    @Transactional(rollbackFor = Exception.class)
    public String resetPassword(Long userId) {
        requireStaff(userId);
        if (permService.isOwner(userId)) {
            throw exception(STAFF_RESET_OWNER);
        }
        if (Objects.equals(userId, SecurityFrameworkUtils.getLoginUserId())) {
            throw exception(STAFF_SELF_EDIT);
        }
        Perms me = permService.current();
        if (!permService.staffWithin(me, userId, positionOf(userId))) {
            throw exception(STAFF_ABOVE_ME);
        }
        StringBuilder sb = new StringBuilder(TEMP_PASSWORD_LENGTH);
        for (int i = 0; i < TEMP_PASSWORD_LENGTH; i++) {
            sb.append(TEMP_PASSWORD_CHARS.charAt(RANDOM.nextInt(TEMP_PASSWORD_CHARS.length())));
        }
        String password = sb.toString();
        // 绕开数据范围：不然店长查不到别人，底座报"用户不存在"
        DataPermissionUtils.executeIgnore(() -> userService.updateUserPassword(userId, password));
        setMustChangePwd(userId, true);
        tokenService.removeAdminUserTokens(List.of(userId));
        return password;
    }

    // ========== 自己的密码、首次登录 ==========

    /**
     * 自己改密码，人人能用（店主也能）。原密码对不对交给底座去核对（底座先核对原密码再改）；
     * 新密码不能跟原来的一样。改好以后不用再"首次登录改密码"了。
     * 改好以后这个账号以前的登录一律作废（连同续期凭证），正在改密码的这台设备换一份新的凭证接着用，回给界面
     * （跟底座登录成功时发的是同一种）：
     * - 被要求先改密码的（店主或管后台的人刚给他建的账号、刚给他重设的密码）：那个临时密码别人也知道，
     *   别人可能赶在他改之前先用它登录过。
     * - 自己想改的（没被要求）：用户 2026-12-01 定的"照推荐"（原规矩第 163 条"不踢自己别的设备"作废）：
     *   改密码多半是怕密码漏了，别的手机、电脑上的登录也一起掉线，跟被要求先改的那种一样。
     */
    @Transactional(rollbackFor = Exception.class)
    public OAuth2AccessTokenDO changeOwnPassword(String oldPassword, String newPassword) {
        if (Objects.equals(oldPassword, newPassword)) {
            throw exception(PASSWORD_SAME);
        }
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        UserProfileUpdatePasswordReqVO reqVO = new UserProfileUpdatePasswordReqVO();
        reqVO.setOldPassword(oldPassword);
        reqVO.setNewPassword(newPassword);
        try {
            userService.updateUserPassword(userId, reqVO);
        } catch (ServiceException e) {
            if (Objects.equals(e.getCode(), USER_PASSWORD_FAILED.getCode())) {
                throw exception(PASSWORD_OLD_WRONG);
            }
            throw e;
        }
        setMustChangePwd(userId, false);
        // 先作废以前的（这次请求用的这一份也在里面），再发新的：新的不会被一起删掉
        tokenService.removeAdminUserTokens(List.of(userId));
        return tokenService.createAccessToken(userId, UserTypeEnum.ADMIN.getValue(), OAuth2ClientConstants.CLIENT_ID_DEFAULT, null);
    }

    /**
     * 1.3.0 Slice 6B L3 加固：针对已通过手机验证码 / 微信手机号真实核验本人身份且处于 mustChangePwd=true 的账号，
     * 允许免填未知随机初始原密码直接完成首次设密，改密后立即清除 mustChangePwd 并全端轮换 Token。
     */
    @Transactional(rollbackFor = Exception.class)
    public OAuth2AccessTokenDO setFirstPasswordVerifiedByPhone(String newPassword) {
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        if (userId == null || !mustChangePassword(userId)) {
            throw exception(PASSWORD_OLD_WRONG);
        }
        AdminUserDO user = DataPermissionUtils.executeIgnore(() -> userMapper.selectById(userId));
        if (user == null) {
            throw exception(STAFF_NOT_EXISTS);
        }
        if (userService.isPasswordMatch(newPassword, user.getPassword())) {
            throw exception(PASSWORD_SAME);
        }
        DataPermissionUtils.executeIgnore(() -> userService.updateUserPassword(userId, newPassword));
        setMustChangePwd(userId, false);
        tokenService.removeAdminUserTokens(List.of(userId));
        return tokenService.createAccessToken(userId, UserTypeEnum.ADMIN.getValue(), OAuth2ClientConstants.CLIENT_ID_DEFAULT, null);
    }

    /** 这个人下次登录要不要先改密码（店主或管后台的人给他建账号、重设密码以后，他自己还没改过） */
    public boolean mustChangePassword(Long userId) {
        BarStaffDO staff = staffMapper.selectOne(BarStaffDO::getUserId, userId);
        return staff != null && Boolean.TRUE.equals(staff.getMustChangePwd());
    }

    /** 这家店在职的账号有几个：停用的不算（不受数据范围限制） */
    public long enabledCount() {
        Long count = DataPermissionUtils.executeIgnore(() ->
                userMapper.selectCount(AdminUserDO::getStatus, CommonStatusEnum.ENABLE.getStatus()));
        return count == null ? 0 : count;
    }

    /** 在职账号满了就不让加（停用的不算），报我们自己的话，不让人看到底座的原话 */
    void requireQuota() {
        TenantDO tenant = tenantService.getTenant(TenantContextHolder.getRequiredTenantId());
        if (tenant != null && tenant.getAccountCount() != null && enabledCount() >= tenant.getAccountCount()) {
            throw exception(STAFF_QUOTA_FULL, tenant.getAccountCount());
        }
    }

    // ========== 小工具 ==========

    private AdminUserDO requireStaff(Long userId) {
        // 底座的查询会自动只看本店，别家店的人在这里查不到
        AdminUserDO[] holder = new AdminUserDO[1];
        DataPermissionUtils.executeIgnore(() -> holder[0] = userId == null ? null : userService.getUser(userId));
        if (holder[0] == null) {
            throw exception(STAFF_NOT_EXISTS);
        }
        return holder[0];
    }

    private BarPositionDO requirePosition(Long positionId) {
        BarPositionDO position = positionId == null ? null : positionMapper.selectById(positionId);
        if (position == null) {
            throw exception(POSITION_NOT_EXISTS);
        }
        return position;
    }

    /** 这个员工现在的岗位。没分岗位是空 */
    private BarPositionDO positionOf(Long userId) {
        BarStaffDO staff = staffMapper.selectOne(BarStaffDO::getUserId, userId);
        return staff == null || staff.getPositionId() == null ? null : positionMapper.selectById(staff.getPositionId());
    }

    /** 分岗位。还没有员工行的插一行（firstLogin：首次登录要先改密码）；换岗位只写岗位那一栏 */
    private void setPosition(Long userId, Long positionId, boolean firstLogin) {
        BarStaffDO staff = staffMapper.selectOne(BarStaffDO::getUserId, userId);
        if (staff == null) {
            staff = new BarStaffDO();
            staff.setUserId(userId);
            staff.setPositionId(positionId);
            staff.setMustChangePwd(firstLogin);
            staffMapper.insert(staff);
        } else if (!positionId.equals(staff.getPositionId())) {
            // 只填了编号和岗位：岗位是"总是写"的，正好写它；别的栏是空，不会动
            BarStaffDO update = new BarStaffDO();
            update.setId(staff.getId());
            update.setPositionId(positionId);
            staffMapper.updateById(update);
        }
    }

    /** 1.3.0 Slice 6B L3 加固：同店手机号唯一（同时拦截与他人 mobile 或 username 撞车防串号） */
    void assertMobileUniqueInShop(String phone, Long excludeUserId) {
        String clean = StrUtil.trim(phone);
        if (StrUtil.isBlank(clean)) {
            return;
        }
        Long cnt = DataPermissionUtils.executeIgnore(() -> userMapper.selectCount(
                new LambdaQueryWrapperX<AdminUserDO>()
                        .neIfPresent(AdminUserDO::getId, excludeUserId)
                        .and(w -> w.eq(AdminUserDO::getMobile, clean).or().eq(AdminUserDO::getUsername, clean))));
        if (cnt != null && cnt > 0) {
            throw exception(STAFF_MOBILE_TAKEN);
        }
    }

    /**
     * 1.3.0 Slice 6B L3 加固：方案 A 全局唯一纯字母数字 username 分配（严格符合底座 ^[a-zA-Z0-9]{4,30}$ 规则，无下划线）：
     * 首店空闲直接用 mobile；跨店兼职用 lower(shopCode) + mobile（17 位，如 abc23413912345678）。
     */
    String resolveGlobalUniqueUsername(String mobile, String shopCode) {
        if (isUsernameFreeGlobally(mobile)) {
            return mobile;
        }
        String prefix = StrUtil.blankToDefault(shopCode, "s" + TenantContextHolder.getRequiredTenantId())
                .trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
        if (prefix.isEmpty()) {
            prefix = "s" + TenantContextHolder.getRequiredTenantId();
        }
        if (prefix.length() > 14) {
            prefix = prefix.substring(0, 14);
        }
        String base = prefix + mobile;
        if (base.length() <= 30 && isUsernameFreeGlobally(base)) {
            return base;
        }
        String shortPre = prefix.length() > 10 ? prefix.substring(0, 10) : prefix;
        for (int i = 1; i <= 99; i++) {
            String cand = shortPre + i + mobile;
            if (cand.length() <= 30 && isUsernameFreeGlobally(cand)) {
                return cand;
            }
        }
        throw exception(STAFF_USERNAME_TAKEN);
    }

    private boolean isUsernameFreeGlobally(String username) {
        Long cnt = cn.iocoder.yudao.framework.tenant.core.util.TenantUtils.executeIgnore(() ->
                DataPermissionUtils.executeIgnore(() -> userMapper.selectCount(
                        new LambdaQueryWrapperX<AdminUserDO>().eq(AdminUserDO::getUsername, username))));
        return cnt == null || cnt == 0;
    }

    /** 跨店同手机号并发创建账号互斥锁（Redis SETNX + Lua 释放 + 本地兜底，防跨店同毫秒并发审批双插同 username） */
    <T> T withGlobalMobileLock(String mobile, java.util.function.Supplier<T> action) {
        String key = "bar:staff:mobile:lock:" + StrUtil.trim(mobile);
        String token = UUID.randomUUID().toString();
        boolean redisLocked = false;
        boolean localLocked = false;
        try {
            if (stringRedisTemplate != null) {
                Boolean ok = stringRedisTemplate.opsForValue().setIfAbsent(key, token, java.time.Duration.ofSeconds(15));
                if (Boolean.TRUE.equals(ok)) {
                    redisLocked = true;
                } else if (Boolean.FALSE.equals(ok)) {
                    throw exception(REQUEST_ID_REUSED);
                }
            }
        } catch (ServiceException se) {
            throw se;
        } catch (Exception ignored) {
        }
        if (!redisLocked) {
            if (!localMobileLocks.add(key)) {
                throw exception(REQUEST_ID_REUSED);
            }
            localLocked = true;
        }
        try {
            return action.get();
        } finally {
            if (redisLocked) {
                try {
                    stringRedisTemplate.execute(MOBILE_UNLOCK_LUA, List.of(key), token);
                } catch (Exception ignored) {
                }
            }
            if (localLocked) {
                localMobileLocks.remove(key);
            }
        }
    }

    /** 1.3.0 Slice 6B：为员工记录绑定 wx_openid（仅在 bar_staff 存在且原为空或相同时安全更新，绝不静默覆写既有绑定） */
    public void bindWxOpenid(Long userId, String wxOpenid) {
        String clean = StrUtil.trim(wxOpenid);
        if (userId == null || StrUtil.isBlank(clean) || clean.length() > 64) {
            return;
        }
        staffMapper.update(null, new LambdaUpdateWrapper<BarStaffDO>()
                .eq(BarStaffDO::getUserId, userId)
                .and(w -> w.isNull(BarStaffDO::getWxOpenid).or().eq(BarStaffDO::getWxOpenid, "").or().eq(BarStaffDO::getWxOpenid, clean))
                .set(BarStaffDO::getWxOpenid, clean));
    }

    /** 只改"下次登录先改密码"这一栏（不能用 updateById：会把岗位清空）。没有员工行的（店主）什么都不改 */
    private void setMustChangePwd(Long userId, boolean on) {
        staffMapper.update(null, new LambdaUpdateWrapper<BarStaffDO>()
                .set(BarStaffDO::getMustChangePwd, on)
                .eq(BarStaffDO::getUserId, userId));
    }

}
