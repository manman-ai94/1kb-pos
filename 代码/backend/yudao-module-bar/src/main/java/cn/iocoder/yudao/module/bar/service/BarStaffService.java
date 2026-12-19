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
 * 店主或管后台的人建账号、给别人重设密码之后是 1；员工自己改过密码（{@link #changeOwnPassword}）之后是 0。
 * 店主在员工页改自己的密码不算重设，不置 1。只在我们自己的两个界面上管（登录、"我是谁"都回 mustChangePassword），
 * 后端别的接口不拦。已经有的账号不逼着改。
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

    @Resource
    private BarPositionMapper positionMapper;
    @Resource
    private BarStaffMapper staffMapper;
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
        return position.getId();
    }

    /**
     * 改一个岗位的名字和权限。整条覆盖：每一栏都要带（接口上保证），没带的不是"不变"。
     * 管后台的人：不能改自己所在的岗位、不能改比自己大的岗位，改完也不能超过自己
     */
    public void updatePosition(BarPositionDO position, boolean giftLimited) {
        BarPositionDO old = position.getId() == null ? null : positionMapper.selectById(position.getId());
        if (old == null) {
            throw exception(POSITION_NOT_EXISTS);
        }
        Perms me = permService.current();
        requireManageable(me, old);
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
        // 每班赠送是"总是写"的：改成不限时写回空
        positionMapper.updateById(position);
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
        BarPositionDO upd = new BarPositionDO();
        upd.setId(old.getId());
        upd.setGiftCap(old.getGiftCap());
        upd.setGiftProductIds(clean);
        positionMapper.updateById(upd);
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
     * 添加员工：建一个能登录的账号，并分好岗位。首次登录要先改密码。
     * 账号名在所有店里不能重复（BarAccountRules 查）；在职账号满了不能加（停用的不算）
     */
    @Transactional(rollbackFor = Exception.class)
    public Long createStaff(String username, String password, String nickname, String mobile, Long positionId) {
        BarPositionDO position = requirePosition(positionId);
        Perms me = permService.current();
        if (!me.isOwner() && !permService.within(me, position)) {
            throw exception(POSITION_ABOVE_ME);
        }
        requireQuota();
        UserSaveReqVO reqVO = new UserSaveReqVO();
        reqVO.setUsername(username.trim());
        reqVO.setPassword(password);
        reqVO.setNickname(nickname.trim());
        reqVO.setMobile(StrUtil.blankToDefault(StrUtil.trim(mobile), null));
        reqVO.setPostIds(Collections.emptySet());
        // 绕开数据范围：不然店长建账号时，底座查手机号重复、数名额都只看得到他自己
        Long userId = DataPermissionUtils.executeIgnore(() -> userService.createUser(reqVO));
        setPosition(userId, positionId, true);
        return userId;
    }

    /**
     * 改名字、手机号、岗位；newPassword 不空的时候顺便重设密码（给别人重设的，他下次登录要先改密码），
     * 并让他已经登录的手机马上掉线。店主的岗位不在这里改（店主不属于任何岗位）
     */
    @Transactional(rollbackFor = Exception.class)
    public void updateStaff(Long userId, String nickname, String mobile, Long positionId, String newPassword) {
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
            AdminUserDO same = DataPermissionUtils.executeIgnore(() -> userMapper.selectByMobile(phone));
            if (same != null && !same.getId().equals(userId)) {
                throw exception(STAFF_MOBILE_TAKEN);
            }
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
    private void requireQuota() {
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

    /** 只改"下次登录先改密码"这一栏（不能用 updateById：会把岗位清空）。没有员工行的（店主）什么都不改 */
    private void setMustChangePwd(Long userId, boolean on) {
        staffMapper.update(null, new LambdaUpdateWrapper<BarStaffDO>()
                .set(BarStaffDO::getMustChangePwd, on)
                .eq(BarStaffDO::getUserId, userId));
    }

}
