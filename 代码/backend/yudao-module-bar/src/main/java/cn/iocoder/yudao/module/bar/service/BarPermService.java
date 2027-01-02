package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.security.core.LoginUser;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPositionDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPromoDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarPositionMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarStaffMapper;
import cn.iocoder.yudao.module.system.service.permission.PermissionService;
import jakarta.annotation.Resource;
import lombok.Data;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.Objects;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 一个人能做什么。"谁能做什么"只在这一处算。
 *
 * 一、基本的三条
 * 1. 店主什么都能做，不受任何上限。
 * 2. 员工能做什么，看他的岗位；岗位能做什么，由店主（或者管后台的人，只能给不超过自己的）在员工页里开关。
 * 3. 还没分岗位的员工，这里管着的事一样都不能做。
 * 开台、点单、收款、出品、换桌、并台、开班、记现金支出、沽清这些每天的基本活不在这里管，登录了就能做。
 *
 * 二、岗位上能设的十样
 * - 退单、赠送、退款、交班：同字面。反结账跟着退款走：那张单结清时的那一班还开着，店主和能退款的能反结账；那一班交了，只有店主能。
 *   交班管的是看这一班的账、交班、按编号取进行中的班。
 * - 每班赠送（giftCap）：每人每班手动送出去、还没被退掉的（按原价）不能超过它；空着是不限；预设优惠送的不算。数记在员工自己那一行上（见 BarAdjustService）。
 * - 最多优惠到（discountFloor）：整单打折加减免以后不能低于"合计 × 它"；100 是不能优惠，10 是不限。
 *   折扣本身也不能比它深（空单上先打折、再点酒绕不过去，见 {@link #requireDiscount}）。
 * - 看营业数（canSeeSales）：老板版工作台的实收、走势、收款方式、单数；出品；小结；业绩排行；每人卖了多少；以前的交班单和交班记录；今日订单里的退送和退款。
 * - 看账和提成（canSeeBooks）：记账（支出、结余、每一笔开销）、月度提成表和导出、业绩排行里的提成数、小结里花了多少的那两句。
 * - 建优惠（canPromo）：建、改、停用、删预设优惠（还要开通了预设优惠），建出来的不能超过自己（见 {@link #promoWithin}）。
 * - 后台管理（canAdmin）：酒单、桌台、员工和岗位（{@link cn.iocoder.yudao.module.bar.enums.BarRoles#ADMIN}）。
 *   门店设置、改备用金、提成规则、房租工资只有店主（BarRoles.OWNER、{@link #requireOwner}）。
 * 原来的"看全店的数"拆成了"看营业数"和"看账和提成"两样。
 *
 * 三、给别人开的不能超过自己（{@link #within}）：管后台的人加岗位、改岗位、加人、换人的岗位，都要过这一道。
 * 1. 我是店主：一律不超过。
 * 2. 八个开关（退单、赠送、退款、交班、看营业数、看账和提成、建优惠、后台管理）：岗位开着的，我也得开着。
 * 3. 最多优惠到：岗位的数不能比我的小（数小就是优惠深）。我是"不限"就不管。
 * 4. 每班赠送：岗位开了赠送时，我不限额就不管；我限额的话，岗位也必须限额，而且额度不比我的大。
 * 改别人的账号（名字、手机号、岗位、重设密码、停用启用）多一条（{@link #staffWithin}）：对方挂着任何底座角色的，只有店主能动。
 *
 * 四、预设优惠
 * - 谁能用（{@link #canUsePromo}）：店主都能用；有岗位、而且这条优惠勾了他的岗位才能用；没勾任何岗位的只有店主能用；没分岗位的人一律不能用。
 *   用的时候不看他的"最多优惠到"和"赠送"开关（这就是预设优惠的意思），改由岗位勾选管。
 *   单上正在用的那一条，谁能取消、换掉、并进来（整改 D）：照同一个规矩，按单上存下的岗位名单查（{@link #canUsePromoPositions}），
 *   不去读预设优惠的表，所以模块关了、优惠删了照样查得对。
 * - 建优惠的人建的、改出来的不能超过自己（{@link #promoWithin}）：打折不能比他的"最多优惠到"深；满减按刚好满额那一刻算；
 *   送酒要他的岗位能赠送而且每班不限额（预设送酒不算在赠送上限里，有上限的人建了就等于给自己开了一条不限额的赠送）。
 *   改、停用、删一条已有的优惠，这条优惠本来就得不超过他。
 *
 * 五、问"现在登录的这个人"一律走 {@link #current()}
 * 平台账号带 visit-tenant-id 进店时（{@link #visiting()}），current() 第一件事就认出来，直接给"平台只读"（{@link Perms#platformView()}）：
 * 只给店主看的平台也看得到；改的请求在 BarVisitGuard 就被拦下了。这时不能拿登录人的编号去调 isOwner、of：
 * 那两样按那家店去查平台账号，答案是错的。所以 isOwner、of 只用来问"店里的某个员工"。
 *
 * 平板上默认店员版、"这台是我自己的"只决定界面上显示哪一版；后端不认设备，照样按人给数。
 * 界面会按权限把按钮藏起来，但真正拦人的是这里：前端不藏，后端也照样拦。
 */
@lombok.extern.slf4j.Slf4j
@Service
public class BarPermService {

    /** 损坏 JSON fail-closed 哨兵 ID（绝不命中任何真实业务主键，避免异常降级为全量放行） */
    private static final Long FAIL_CLOSED_SENTINEL_ID = -1L;

    /** 1.4.0 #18/#19 (Helium P0-5)：高危 OWNER-only 模块，绝不可通过工作台白名单向非店主授出或放行 */
    public static final java.util.Set<String> OWNER_ONLY_WB_MODULES = java.util.Set.of("pay_way", "comm_rule", "param_set");

    @Resource
    private PermissionService permissionService;
    @Resource
    private BarStaffMapper staffMapper;
    @Resource
    private BarPositionMapper positionMapper;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarDeptService deptService;

    /**
     * 店里的某个账号是不是店主。只用来问"店里的某个员工"（比如员工名单上这一行是不是店主）；
     * 问"现在登录的这个人"用 {@link #current()}，平台进店时这里查的是那家店，答案不对
     */
    public boolean isOwner(Long userId) {
        return permissionService.hasAnyRoles(userId, "tenant_admin", "super_admin");
    }

    /** 店里某个人的权限。问"现在登录的这个人"用 {@link #current()} */
    public Perms of(Long userId) {
        if (isOwner(userId)) {
            return Perms.all();
        }
        BarStaffDO staff = staffMapper.selectOne(BarStaffDO::getUserId, userId);
        BarPositionDO position = staff == null || staff.getPositionId() == null ? null : positionMapper.selectById(staff.getPositionId());
        if (position == null) {
            return Perms.none();
        }
        Perms p = Perms.of(position);
        // 1.1.0 Batch 2 & 1.3.0 Slice 2：合并员工级覆盖配置（部门、可看部门/分类范围、个人赠品白名单、个人独立月度赠额、挂账签单额度）
        if (staff != null) {
            p.setDeptId(staff.getDeptId());
            p.setViewDeptIds(parseLongListFailClosed(staff.getViewDeptIds()));
            p.setViewCategoryIds(parseLongListFailClosed(staff.getViewCategoryIds()));
            p.setCreditSignEnabled(Boolean.TRUE.equals(staff.getCreditSignEnabled()));
            p.setCreditSignCap(staff.getCreditSignCap());
            p.setCreditInFlight(staff.getCreditInFlight() == null ? 0 : Math.max(0, staff.getCreditInFlight()));
            if (staff.getGiftProductIdsOverride() != null) {
                p.setGiftProductIds(parseLongList(staff.getGiftProductIdsOverride()));
            }
            if (Integer.valueOf(1).equals(staff.getCustomGiftCap())) {
                p.setMonthlyGiftCap(staff.getMonthlyGiftCap());
            } else {
                p.setMonthlyGiftCap(position.getMonthlyGiftCap());
            }
        }
        return p;
    }

    /**
     * 店里某个人现在岗位的"最多优惠到几折"，百分数（整改 D）：店主是 10（不限），没分岗位的（含已经删掉的员工）是 100（不能优惠）。
     * 用来比"权限不低于给折扣的那个人"：我的 ≤ 他的，就能改、撤、替换他给的折扣（见 BarPayService）。
     * userId 是空（老数据没记给的人）也回 100：谁都能改，跟原来一样。问"现在登录的这个人"用 current().getDiscountFloor()
     */
    public int floorOf(Long userId) {
        if (userId == null) {
            return BarPositionDO.FLOOR_NONE;
        }
        return of(userId).getDiscountFloor();
    }

    /**
     * 现在是不是平台账号带着 visit-tenant-id 进了别家店。底座的进店拦截器在进到控制器之前就把 visitTenantId 设好了；
     * 登录、个人资料那几个底座接口（yudao.tenant.ignore-visit-urls）不切店，这里也是 false
     */
    public boolean visiting() {
        LoginUser user = SecurityFrameworkUtils.getLoginUser();
        return user != null && user.getVisitTenantId() != null && !Objects.equals(user.getVisitTenantId(), user.getTenantId());
    }

    /**
     * 1.3.0 Slice 2 (#14a)：统一商品分类数据范围解析（供报表与统计切片消费）。
     * 店主、平台只读、或员工未配置 view_category_ids 时返回 null（代表全部分类不限）；
     * 否则返回非空有序分类 ID 集合。
     */
    public static java.util.Set<Long> allowedCategoryIds(Perms p) {
        if (p == null || p.isOwner() || p.isReadOnly()) {
            return null;
        }
        java.util.List<Long> ids = p.getViewCategoryIds();
        if (ids == null || ids.isEmpty()) {
            return null;
        }
        java.util.Set<Long> out = new java.util.LinkedHashSet<>();
        for (Long id : ids) {
            if (id != null && id > 0) {
                out.add(id);
            }
        }
        // 非空但无任何合法正数 ID（例如 fail-closed 哨兵 -1L）时保持严格拒绝，绝不降级成 null（全放行）
        return out.isEmpty() ? java.util.Set.of(FAIL_CLOSED_SENTINEL_ID) : out;
    }

    public java.util.Set<Long> allowedCategoryIds() {
        return allowedCategoryIds(current());
    }

    /** 现在登录的这个人的权限。平台进店时是"平台只读" */
    public Perms current() {
        if (visiting()) {
            return Perms.platformView();
        }
        return of(SecurityFrameworkUtils.getLoginUserId());
    }

    /** 店主，或者岗位开了"后台管理"的人。给 BarRoles.ADMIN（@PreAuthorize）用 */
    public boolean canAdmin() {
        return current().isCanAdmin();
    }

    /** 1.4.0 #18：当前岗位是否显式配置了工作台模块白名单（非 null 即严格按名单判定） */
    public static boolean hasExplicitWbModules(Perms p) {
        return p != null && p.getExtPerms() != null && p.getExtPerms().getWorkbenchModules() != null;
    }

    /**
     * 1.4.0 #18/#19 (Helium P0-5)：仅当岗位显式配置了工作台白名单且命中目标模块（且非 OWNER-only 高危模块）时返回 true。
     * 向下兼容历史 rpt_sales / rpt_output 映射到 rpt_goods。
     */
    public static boolean hasWbModule(Perms p, String... moduleIds) {
        if (!hasExplicitWbModules(p) || moduleIds == null || moduleIds.length == 0) {
            return false;
        }
        java.util.List<String> mods = p.getExtPerms().getWorkbenchModules();
        for (String id : moduleIds) {
            if (id == null || id.isBlank() || OWNER_ONLY_WB_MODULES.contains(id)) {
                continue;
            }
            if (mods.contains(id)) {
                return true;
            }
            if ("rpt_goods".equals(id) && (mods.contains("rpt_sales") || mods.contains("rpt_output"))) {
                return true;
            }
        }
        return false;
    }

    /**
     * 1.4.0 #18/#19：统一普通后台模块访问判定（给 @PreAuthorize 与 Service 复用）。
     * - 店主 / 平台只读放行；
     * - 若岗位显式配置了 workbenchModules 白名单：严格按名单命中目标模块放行（无需强卡 canAdmin，缺项则即使 canAdmin=true 也拒绝）；
     * - 若未配置白名单（null）：回退到既有 canAdmin 开关。
     */
    public boolean canModule(String... moduleIds) {
        Perms p = current();
        if (p == null) {
            return false;
        }
        if (p.isOwner() || p.isReadOnly()) {
            return true;
        }
        if (hasExplicitWbModules(p)) {
            return hasWbModule(p, moduleIds);
        }
        return p.isCanAdmin();
    }

    /**
     * Controller 前置粗门：允许 canAdmin 或白名单命中者进入 Service，再由 Service 的 requireModule 抛出业务码 PERM_DENIED(1100007000)
     *（兼容打印机/入职审批既有测试对缺白名单返回 PERM_DENIED 的契约，同时直接挡住无权普通员工）。
     */
    public boolean canAdminOrWb(String... moduleIds) {
        Perms p = current();
        if (p == null) {
            return false;
        }
        if (p.isOwner() || p.isReadOnly()) {
            return true;
        }
        if (hasExplicitWbModules(p)) {
            return p.isCanAdmin() || hasWbModule(p, moduleIds);
        }
        return p.isCanAdmin();
    }

    public void requireModule(String label, String... moduleIds) {
        if (!canModule(moduleIds)) {
            throw exception(PERM_DENIED, label);
        }
    }

    /**
     * 1.4.0 #18：统一报表模块访问判定（Helium P0-5）。
     * - 店主 / 平台只读放行；
     * - 显式配置了 workbenchModules 白名单时严格按命中目标报表模块放行（不强卡 canSeeSales；缺项必拦）；
     * - 未配置白名单（null）时严格走既有 requireBoardData（canSeeSales + boardVisible + boardShowBizData）。
     */
    public boolean canReportModule(String... moduleIds) {
        Perms p = current();
        if (p == null) {
            return false;
        }
        if (p.isOwner() || p.isReadOnly()) {
            return true;
        }
        if (hasExplicitWbModules(p)) {
            return hasWbModule(p, moduleIds);
        }
        if (!p.isCanSeeSales()) {
            return false;
        }
        if (p.getExtPerms() != null) {
            if (Boolean.FALSE.equals(p.getExtPerms().getBoardVisible())
                    || Boolean.FALSE.equals(p.getExtPerms().getBoardShowBizData())) {
                return false;
            }
        }
        return true;
    }

    public void requireReportModule(String label, String... moduleIds) {
        if (!canReportModule(moduleIds)) {
            throw exception(PERM_DENIED, label);
        }
    }

    /**
     * v1.7.0 #8：经营体检只读简报（/bar/ai/brief）权限判定：
     * - 店主 / 平台只读放行；
     * - 显式配置了 workbenchModules 白名单时严格按命中 "wb_leak_check" 放行（老职位缺项即使 canSeeSales=true 亦严拦）；
     * - 未配置白名单（null）时回退 canSeeSales（兼容既有店长与 v67-ai-copilot 回归测试）。
     */
    public boolean canLeakBrief() {
        Perms p = current();
        if (p == null) {
            return false;
        }
        if (p.isOwner() || p.isReadOnly()) {
            return true;
        }
        if (hasExplicitWbModules(p)) {
            return hasWbModule(p, "wb_leak_check");
        }
        if (!p.isCanSeeSales()) {
            return false;
        }
        if (p.getExtPerms() != null) {
            if (Boolean.FALSE.equals(p.getExtPerms().getBoardVisible())
                    || Boolean.FALSE.equals(p.getExtPerms().getBoardShowBizData())) {
                return false;
            }
        }
        return true;
    }

    /** v1.7.0 #8 (Helium P1-3)：经营体检简报是否允许附带全店今日实收同比结论（仅店主/平台只读、具备看营业数+看板数据权限、或白名单含营业/日汇总报表） */
    public boolean canSeeBriefRevenue() {
        Perms p = current();
        if (p == null) {
            return false;
        }
        if (p.isOwner() || p.isReadOnly()) {
            return true;
        }
        if (hasExplicitWbModules(p)) {
            return hasWbModule(p, "rpt_biz", "rpt_daily");
        }
        if (!p.isCanSeeSales()) {
            return false;
        }
        return p.getExtPerms() == null
                || (!Boolean.FALSE.equals(p.getExtPerms().getBoardVisible())
                && !Boolean.FALSE.equals(p.getExtPerms().getBoardShowBizData()));
    }

    public void requireLeakBrief() {
        if (!canLeakBrief()) {
            throw exception(PERM_DENIED, "经营体检");
        }
    }

    /** 签单未回/风控日志/当日退送日志等“交班或看营业数”类接口的白名单联合校验 */
    public void requireShiftOrReportModule(String label, String... moduleIds) {
        Perms p = current();
        if (p == null) {
            throw exception(PERM_DENIED, label);
        }
        if (p.isOwner() || p.isReadOnly()) {
            return;
        }
        if (hasExplicitWbModules(p)) {
            if (moduleIds != null) {
                for (String id : moduleIds) {
                    if ("shift_close".equals(id)) {
                        // Helium P2-5：仅凭 shift_close 白名单放行时，必须同时具备岗位 canShift=true
                        if (p.isCanShift() && hasWbModule(p, "shift_close")) {
                            return;
                        }
                    } else if (hasWbModule(p, id)) {
                        return;
                    }
                }
            }
            throw exception(PERM_DENIED, label);
        }
        if (!p.isCanShift() && !p.isCanSeeSales()) {
            throw exception(PERM_DENIED, label);
        }
    }

    /** 活动折扣（discount）白名单联合校验：未设白名单走 canPromo，设白名单则严格看含 discount（具体折扣深度仍由 promoWithin 守卫） */
    public void requirePromoModule() {
        Perms p = current();
        if (p == null) {
            throw exception(PERM_DENIED, "建优惠");
        }
        if (p.isOwner() || p.isReadOnly()) {
            return;
        }
        if (hasExplicitWbModules(p)) {
            if (hasWbModule(p, "discount")) {
                return;
            }
            throw exception(PERM_DENIED, "建优惠");
        }
        requirePromo();
    }

    /** 目标账号是否挂有底座角色（挂有底座角色者仅店主可碰） */
    public boolean hasBaseRoles(Long userId) {
        return userId != null && !permissionService.getUserRoleIdListByUserId(userId).isEmpty();
    }

    public void requireVoid() {
        if (!current().isCanVoid()) {
            throw exception(PERM_DENIED, "退单");
        }
    }

    public void requireGift() {
        if (!current().isCanGift()) {
            throw exception(PERM_DENIED, "赠送");
        }
    }

    /** 0.9.0 #5 校验当前人员岗位是否允许赠送指定商品（店主或未配置限制时放行全店商品） */
    public void requireGiftProductAllowed(Long productId) {
        requireGiftProductAllowed(current(), productId);
    }

    /** v1.7.0 #1 校验指定员工权限是否允许赠送指定商品（店主或未配置白名单时放行全店商品） */
    public boolean isGiftProductAllowed(Perms targetPerms, Long productId) {
        if (targetPerms == null) {
            return false;
        }
        if (targetPerms.isOwner() || targetPerms.getGiftProductIds() == null) {
            return true;
        }
        return productId != null && targetPerms.getGiftProductIds().contains(productId);
    }

    public void requireGiftProductAllowed(Perms targetPerms, Long productId) {
        if (!isGiftProductAllowed(targetPerms, productId)) {
            throw exception(PERM_DENIED, "赠送此商品（该员工职位未勾选可赠）");
        }
    }

    /** v1.7.0 #1 结账页代选员工赠送入口权限：当前操作员需具备结账（tableCheckout）或赠酒权限；L3 Carbon P1-3 非店主开启 hideOrderAmount 严禁走结账页跨人代赠 */
    public boolean canCheckoutOrGift() {
        Perms me = current();
        if (me == null || me.isReadOnly()) {
            return false;
        }
        if (me.isOwner()) {
            return true;
        }
        if (me.getExtPerms() != null && Boolean.TRUE.equals(me.getExtPerms().getHideOrderAmount())) {
            return false;
        }
        if (me.isCanGift()) {
            return true;
        }
        return me.getExtPerms() != null && Boolean.TRUE.equals(me.getExtPerms().getTableCheckout());
    }

    public void requireCheckoutOrGift() {
        if (!canCheckoutOrGift()) {
            throw exception(PERM_DENIED, "结账或赠送");
        }
    }

    public void requireRefund() {
        if (!current().isCanRefund()) {
            throw exception(PERM_DENIED, "退款");
        }
    }

    /** 经手现金和挂账（收现金、签单、交班盲盘）：岗位上关掉了这一项的人不能做 */
    public void requireCash(String what) {
        if (!current().isCanCash()) {
            throw exception(PERM_DENIED, what + "（现金和挂账请交给吧台）");
        }
    }

    public void requireShift() {
        if (!current().isCanShift()) {
            throw exception(PERM_DENIED, "交班");
        }
    }

    /** 看营业数 */
    public void requireSeeSales() {
        if (!current().isCanSeeSales()) {
            throw exception(PERM_DENIED, "看营业数");
        }
    }

    /** 看账和提成 */
    public void requireSeeBooks() {
        if (!current().isCanSeeBooks()) {
            throw exception(PERM_DENIED, "看账和提成");
        }
    }

    /** 后台管理 */
    public void requireAdmin() {
        if (!current().isCanAdmin()) {
            throw exception(PERM_DENIED, "后台管理");
        }
    }

    /** 1.0.4 #3 (2A) 存酒入库审批 */
    public void requireAuditWine() {
        if (!current().isCanAuditWine()) {
            throw exception(PERM_DENIED, "存酒入库审批");
        }
    }

    /** 建优惠（建、改、停用、删预设优惠）。建出来的不能超过自己，另外用 {@link #requirePromoWithin} 查 */
    public void requirePromo() {
        if (!current().isCanPromo()) {
            throw exception(PERM_DENIED, "建优惠");
        }
    }

    /** 看以前的交班单、交班记录、今日订单里的退送和退款：有交班权限或者能看营业数。回这个人的权限，接着用 */
    public Perms requireShiftOrSales() {
        Perms perms = current();
        if (!perms.isCanShift() && !perms.isCanSeeSales()) {
            throw exception(PERM_DENIED, "看交班记录");
        }
        return perms;
    }

    /** 只有店主能做的事。what 是给人看的这件事，比如"改备用金"。读的是 current()：平台进店时能看店主才能看的 */
    public void requireOwner(String what) {
        if (!current().isOwner()) {
            throw exception(OWNER_ONLY, what);
        }
    }

    /** 1.1.0 Batch 2 Helium P1-9：看板经营数据权限（协同 canSeeSales 与 6 区 boardVisible / boardShowBizData） */
    public void requireBoardData() {
        requireSeeSales();
        Perms p = current();
        if (!p.isOwner() && p.getExtPerms() != null) {
            if (Boolean.FALSE.equals(p.getExtPerms().getBoardVisible())
                    || Boolean.FALSE.equals(p.getExtPerms().getBoardShowBizData())) {
                throw exception(PERM_DENIED, "查看看板经营数据");
            }
        }
    }

    /** 1.1.0 Batch 2 Helium P1-9：6 区桌台细权校验（默认未配置或 true 均放行，向下兼容既有测试） */
    public void requireTableExt(java.util.function.Function<ExtPerms, Boolean> getter, String label) {
        Perms p = current();
        if (!p.isOwner() && p.getExtPerms() != null && Boolean.FALSE.equals(getter.apply(p.getExtPerms()))) {
            throw exception(PERM_DENIED, label);
        }
    }

    /** v1.7.0 #5：是否拥有「其他存酒」权限（店主恒为 true；既有与新建非店主职位默认 false，需店主手动开启） */
    public boolean canStoreOtherWine() {
        Perms p = current();
        return p != null && (p.isOwner() || (p.getExtPerms() != null && Boolean.TRUE.equals(p.getExtPerms().getTableWineStoreOther())));
    }

    /** v1.7.0 #5：强校验「其他存酒」权限（无权严禁无桌直存或存入非本桌可存范围酒水） */
    public void requireStoreOtherWine() {
        if (!canStoreOtherWine()) {
            throw exception(PERM_DENIED, "其他存酒");
        }
    }

    /**
     * 能不能反结账一张单。shiftStillOpen：这张单最近那次结清所在的那一班还开着，而且被这次操作按住了
     * （所以必须在按住班次之后判断：先查后按的话，查完到按住之间那一班可能被交掉）。
     * 店主放行；那一班还开着，岗位开了退款的也放行；那一班还开着但没有退款权限的，报"不能反结账"；那一班交了的，只有店主能。
     * 以后要给反结账单独加一个开关，只改这里和 {@link #canReopen}。
     */
    public void requireReopen(boolean shiftStillOpen) {
        Perms perms = current();
        if (canReopen(perms, shiftStillOpen)) {
            return;
        }
        throw exception(shiftStillOpen ? REOPEN_DENIED : REOPEN_OWNER_ONLY);
    }

    /** 同 {@link #requireReopen}，只回答能不能，不报错。给界面藏按钮用（真做的时候以事务里的判断为准） */
    public static boolean canReopen(Perms perms, boolean shiftStillOpen) {
        return perms.isOwner() || (shiftStillOpen && perms.isCanRefund());
    }

    /**
     * 这个人能不能把一张单优惠成这样。
     * 只看打折和减免：合计 total 分（单点部分），打完折再减免之后剩 after 分，不能低于"合计 × 他的最低折扣"。抹零不管（抹掉的不到一块钱）。
     * 另外两条（整改 D 核对时补的）：折扣存在单上是个比例、减免是个死数，之后点的酒照样按它们算，所以不能只看现在的合计——
     * 空单（还没点酒、全退了、全送了、只有套餐）的合计是 0，上面那个不等式两边都是 0，什么都拦不住：先在空单上打个 1 折再点酒，就绕过去了。
     * 所以折扣本身比他的"最多优惠到几折"深的，一律算超了（不管合计是多少）；合计是 0 还要减免的，也算超了。
     * 结账页改折扣、并台并进打过折的单（BarOrderService）都走这里。
     * 不打折也不减免（把优惠去掉）谁都可以。
     */
    public void requireDiscount(int total, int rate, int reduce, long after) {
        if (rate == 100 && reduce == 0) {
            return;
        }
        requireTableExt(ExtPerms::getTableDiscount, "结账折扣与减免");
        int floor = current().getDiscountFloor();
        // "不限"就是真的不限：整单全免也可以
        if (floor <= BarPositionDO.FLOOR_ANY) {
            return;
        }
        if (floor >= BarPositionDO.FLOOR_NONE) {
            throw exception(PERM_DENIED, "打折和减免");
        }
        if (rate < floor || (total <= 0 && reduce > 0) || after * 100 < (long) total * floor) {
            throw exception(PERM_DISCOUNT_FLOOR, floorText(floor));
        }
    }

    // ========== 给别人开的不能超过自己 ==========

    /**
     * 这个岗位的权限不超过 me（见类开头第三部分的四条）。position 是空（没分岗位）的当成什么都没开，一律不超过。
     * 用在：管后台的人新加岗位（新的样子）、改岗位（改之前和改之后都要不超过）、删岗位、加人和换人的岗位（分到的岗位、对方现在的岗位）
     */
    public boolean within(Perms me, BarPositionDO position) {
        return beyond(me, position) == null;
    }

    /**
     * 管后台的人能不能动店里的这个账号（改名字、手机号、岗位、重设密码、停用启用）。店主都能。
     * 不是店主的：对方挂着任何底座角色的，一律算比自己大（只有店主能动）；不然看他现在的岗位不超过自己（{@link #within}，没分岗位的当什么都没开）。
     * 为什么看底座角色：底座的账号还能挂底座的角色（店主用底座的接口自建的角色，比如带"分配用户角色"），那些权限不在我们的岗位上。
     * 要是只比岗位，店长能给这样的人重设密码、用临时密码登进去，再拿他的底座权限把自己升成店主。
     * 2026-12-01 简报小事 8 起店用"店铺"套餐，里面没有底座的建角色、分角色权限，店里造不出这种账号了；这一条照样留着兜底
     * （哪天有店建在了带这些权限的套餐上），tests/fix-b-manager ⑬ 用"普通套餐"的店守着。
     * position 是这个账号现在的岗位，没分岗位是空
     */
    public boolean staffWithin(Perms me, Long userId, BarPositionDO position) {
        if (me.isOwner()) {
            return true;
        }
        if (hasBaseRoles(userId)) {
            return false;
        }
        if (!within(me, position)) {
            return false;
        }
        // 1.4.0 #19 (K5 + Helium P1-5)：同职位平级非店主员工不可互相修改手机号/密码/职位/停用，自动降级走纯基础档案白名单
        if (position != null && Objects.equals(me.getPositionId(), position.getId())) {
            return false;
        }
        // 1.3.0 Slice 2 & 1.4.0 防越权：受限主管不得完整管理/重设密码/编辑拥有更宽部门/分类范围、更高月赠额/赠品白名单或更高挂账额度的员工
        BarStaffDO target = staffMapper.selectOne(BarStaffDO::getUserId, userId);
        if (me.getViewDeptIds() != null && !me.getViewDeptIds().isEmpty()) {
            java.util.Set<Long> myDeptTree = deptService.expandSubtreeIds(me.getViewDeptIds());
            java.util.List<Long> targetDepts = target == null ? null : parseLongListFailClosed(target.getViewDeptIds());
            if (targetDepts == null || targetDepts.isEmpty()) {
                return false;
            }
            java.util.Set<Long> targetDeptTree = deptService.expandSubtreeIds(targetDepts);
            if (!myDeptTree.containsAll(targetDeptTree)) {
                return false;
            }
            Long targetOwnDept = target != null && target.getDeptId() != null ? target.getDeptId() : resolveDefaultDeptIdReadOnly();
            if (targetOwnDept == null || !myDeptTree.contains(targetOwnDept)) {
                return false;
            }
        }
        if (me.getViewCategoryIds() != null && !me.getViewCategoryIds().isEmpty()) {
            java.util.List<Long> targetCats = target == null ? null : parseLongListFailClosed(target.getViewCategoryIds());
            if (targetCats == null || targetCats.isEmpty()) {
                return false;
            }
            java.util.Set<Long> myCats = new java.util.HashSet<>(me.getViewCategoryIds());
            if (!myCats.containsAll(targetCats)) {
                return false;
            }
        }
        if (position != null && on(position.getCanGift())) {
            Integer targetMonthlyCap = (target != null && Integer.valueOf(1).equals(target.getCustomGiftCap()))
                    ? target.getMonthlyGiftCap() : position.getMonthlyGiftCap();
            if (me.getMonthlyGiftCap() != null && (targetMonthlyCap == null || targetMonthlyCap > me.getMonthlyGiftCap())) {
                return false;
            }
            java.util.List<Long> targetGiftProducts = (target != null && target.getGiftProductIdsOverride() != null)
                    ? parseLongList(target.getGiftProductIdsOverride()) : position.getGiftProductIds();
            if (me.getGiftProductIds() != null) {
                if (targetGiftProducts == null) {
                    return false;
                }
                java.util.Set<Long> myAllowed = new java.util.HashSet<>(me.getGiftProductIds());
                for (Long pid : targetGiftProducts) {
                    if (pid != null && !myAllowed.contains(pid)) {
                        return false;
                    }
                }
            }
        }
        if (target != null && Boolean.TRUE.equals(target.getCreditSignEnabled())) {
            if (!me.isCreditSignEnabled()) {
                return false;
            }
            if (me.getCreditSignCap() != null
                    && (target.getCreditSignCap() == null || target.getCreditSignCap() > me.getCreditSignCap())) {
                return false;
            }
        }
        return true;
    }

    private Long resolveDefaultDeptIdReadOnly() {
        java.util.List<cn.iocoder.yudao.module.bar.dal.dataobject.BarDeptDO> all = deptService.listAllReadOnly();
        if (all == null || all.isEmpty()) {
            return null;
        }
        return all.stream().filter(d -> Boolean.TRUE.equals(d.getIsDefault()))
                .map(cn.iocoder.yudao.module.bar.dal.dataobject.BarDeptDO::getId)
                .findFirst().orElse(all.get(0).getId());
    }

    /**
     * 同 {@link #within}，超了就报错，按哪一条不满足报：PERM_GRANT_SWITCH（开关，"打折和减免"也算开关：我自己不能优惠，就不能给别人开任何折扣）、
     * PERM_GRANT_FLOOR（最多优惠到）、PERM_GRANT_GIFT_CAP（每班赠送）
     */
    public void requireWithin(Perms me, BarPositionDO position) {
        ServiceException e = beyond(me, position);
        if (e != null) {
            throw e;
        }
    }

    private static ServiceException beyond(Perms me, BarPositionDO p) {
        if (me.isOwner() || p == null) {
            return null;
        }
        String sw = switchBeyond(me, p);
        if (sw != null) {
            return exception(PERM_GRANT_SWITCH, sw);
        }
        int myFloor = me.getDiscountFloor();
        int floor = p.getDiscountFloor() == null ? BarPositionDO.FLOOR_NONE : p.getDiscountFloor();
        if (myFloor > BarPositionDO.FLOOR_ANY && floor < myFloor) {
            return myFloor >= BarPositionDO.FLOOR_NONE ? exception(PERM_GRANT_SWITCH, "打折和减免")
                    : exception(PERM_GRANT_FLOOR, floorText(myFloor));
        }
        if (on(p.getCanGift()) && me.getGiftCap() != null && (p.getGiftCap() == null || p.getGiftCap() > me.getGiftCap())) {
            return exception(PERM_GRANT_GIFT_CAP, yuanText(me.getGiftCap()));
        }
        // P1-5：自身受限于职位可赠商品白名单的管理人员，不得把其他岗位扩权成全店可赠或包含自己无权赠送的商品
        if (on(p.getCanGift()) && me.getGiftProductIds() != null) {
            if (p.getGiftProductIds() == null) {
                return exception(PERM_GRANT_SWITCH, "全店可赠商品范围");
            }
            java.util.Set<Long> myAllowed = new java.util.HashSet<>(me.getGiftProductIds());
            for (Long pid : p.getGiftProductIds()) {
                if (pid != null && !myAllowed.contains(pid)) {
                    return exception(PERM_GRANT_SWITCH, "超出本人权限的可赠商品");
                }
            }
        }
        // 1.1.0 Batch 2：严守 within 铁律 —— 月度赠额、4项金额隐私遮罩、6大区精细开关与工作台模块均不得超己授权
        if (on(p.getCanGift()) && me.getMonthlyGiftCap() != null
                && (p.getMonthlyGiftCap() == null || p.getMonthlyGiftCap() > me.getMonthlyGiftCap())) {
            return exception(PERM_GRANT_GIFT_CAP, "月度赠额 ¥" + yuanText(me.getMonthlyGiftCap()));
        }
        ExtPerms myExt = me.getExtPerms() != null ? me.getExtPerms() : ExtPerms.defaultsFor(me);
        ExtPerms targetExt = parseExtPerms(p.getExtPermsJson(), p);
        // v1.7.0 #8 防提权：自身未配工作台白名单且无 canSeeSales 时，严禁通过子岗位白名单授出 wb_leak_check
        if (myExt.getWorkbenchModules() == null && targetExt.getWorkbenchModules() != null
                && !me.isCanSeeSales()
                && targetExt.getWorkbenchModules().stream().anyMatch(m -> m != null && "wb_leak_check".equalsIgnoreCase(m.trim()))) {
            return exception(PERM_GRANT_SWITCH, "经营体检");
        }
        boolean pAuditWine = p.getCanAuditWine() != null ? on(p.getCanAuditWine()) : on(p.getCanAdmin());
        boolean targetHasPrivilegedWb = on(p.getCanAdmin()) || on(p.getCanSeeSales()) || on(p.getCanSeeBooks())
                || on(p.getCanPromo()) || on(p.getCanShift()) || pAuditWine
                || on(targetExt.getBoardVisible()) || on(targetExt.getBoardShowBizData())
                || on(targetExt.getApproveVoid()) || on(targetExt.getApproveSwap())
                || on(targetExt.getApproveOverGift()) || on(targetExt.getApproveWine())
                || on(targetExt.getApproveStock()) || on(targetExt.getApproveRecycle());
        String extErr = extBeyond(myExt, targetExt, targetHasPrivilegedWb);
        if (extErr != null) {
            return exception(PERM_GRANT_SWITCH, extErr);
        }
        return null;
    }

    private static String extBeyond(ExtPerms me, ExtPerms t, boolean targetHasPrivilegedWb) {
        if (me == null || t == null) return null;
        // 金额遮罩：自己被遮罩隐藏的项目，绝不可给别人取消隐藏（提权偷窥金额）
        if (Boolean.TRUE.equals(me.getHideTableCardAmount()) && !Boolean.TRUE.equals(t.getHideTableCardAmount())) return "查看桌台卡片金额";
        if (Boolean.TRUE.equals(me.getHideOrderAmount()) && !Boolean.TRUE.equals(t.getHideOrderAmount())) return "查看消费订单金额";
        if (Boolean.TRUE.equals(me.getHideTopupAmount()) && !Boolean.TRUE.equals(t.getHideTopupAmount())) return "查看充值金额";
        if (Boolean.TRUE.equals(me.getHideGiftAmount()) && !Boolean.TRUE.equals(t.getHideGiftAmount())) return "查看赠送金额";
        // 功能开关：自己为 false 的不可开成 true
        if (on(t.getBoardVisible()) && !on(me.getBoardVisible())) return "看板可见";
        if (on(t.getBoardShowBizData()) && !on(me.getBoardShowBizData())) return "看板经营数据";
        if (on(t.getTableReserve()) && !on(me.getTableReserve())) return "桌台预订";
        if (on(t.getTableOpen()) && !on(me.getTableOpen())) return "桌台开台";
        if (on(t.getTableEdit()) && !on(me.getTableEdit())) return "编辑桌台";
        if (on(t.getTableOrder()) && !on(me.getTableOrder())) return "桌台点单";
        if (on(t.getTablePostpay()) && !on(me.getTablePostpay())) return "桌台后结账";
        if (on(t.getTableVerifyCoupon()) && !on(me.getTableVerifyCoupon())) return "验券";
        if (on(t.getTableTopup()) && !on(me.getTableTopup())) return "会员充值";
        if (on(t.getTableWineStore()) && !on(me.getTableWineStore())) return "存酒";
        if (on(t.getTableWineStoreOther()) && !on(me.getTableWineStoreOther())) return "其他存酒";
        if (on(t.getTableWineTake()) && !on(me.getTableWineTake())) return "取酒";
        if (on(t.getTableCheckout()) && !on(me.getTableCheckout())) return "进入结账";
        if (on(t.getTableOps()) && !on(me.getTableOps())) return "台操作";
        if (on(t.getTableChangeWaiter()) && !on(me.getTableChangeWaiter())) return "更改服务员";
        if (on(t.getTableTransferOrder()) && !on(me.getTableTransferOrder())) return "转单";
        if (on(t.getTableViewTurnover()) && !on(me.getTableViewTurnover())) return "查看翻台订单";
        if (on(t.getTableCreditSign()) && !on(me.getTableCreditSign())) return "签单挂账";
        if (on(t.getTableWipe()) && !on(me.getTableWipe())) return "结账抹零";
        if (on(t.getTableDiscount()) && !on(me.getTableDiscount())) return "结账折扣";
        if (on(t.getApproveVoid()) && !on(me.getApproveVoid())) return "退品审批";
        if (on(t.getApproveSwap()) && !on(me.getApproveSwap())) return "换品审批";
        if (on(t.getApproveOverGift()) && !on(me.getApproveOverGift())) return "超额赠送审批";
        if (on(t.getApproveWine()) && !on(me.getApproveWine())) return "存酒入库审批";
        if (on(t.getApproveViewLogs()) && !on(me.getApproveViewLogs())) return "查看审核记录";
        if (on(t.getApproveStock()) && !on(me.getApproveStock())) return "出入库审核";
        if (on(t.getApproveRecycle()) && !on(me.getApproveRecycle())) return "回收酒水审核";
        // 工作台模块白名单：自己受限于列表时，不可授出含任何管理/报表/审核开关的全量模块岗位或超出自己列表的模块；
        // 纯基层一线岗位（无任何后台/报表/优惠/交班/审核开关）未配白名单仅展示日常登录可用功能，不构成工作台越权，允许审批员/人事正常分派「服务员」等预设岗
        if (me.getWorkbenchModules() != null) {
            if (t.getWorkbenchModules() == null) {
                if (targetHasPrivilegedWb) {
                    return "全量工作台模块";
                }
            } else {
                java.util.Set<String> mySet = new java.util.HashSet<>(me.getWorkbenchModules());
                for (String m : t.getWorkbenchModules()) {
                    if (m != null && !mySet.contains(m)) return "超出本人权限的工作台模块(" + m + ")";
                }
            }
        }
        return null;
    }

    public static java.util.List<Long> parseLongList(String json) {
        if (json == null || json.isBlank()) return null;
        try {
            java.util.List<Long> arr = cn.iocoder.yudao.framework.common.util.json.JsonUtils.parseArray(json, Long.class);
            return arr == null ? null : arr.stream().filter(Objects::nonNull).distinct().toList();
        } catch (Exception e) {
            log.error("[parseLongList] JSON 解析失败: {}", json, e);
            return null;
        }
    }

    /** Helium P2-5：数据范围 JSON 专用 fail-closed 解析——非空字符串若被损坏无法解析，返回 [-1L] 严禁降级为全量放行 */
    public static java.util.List<Long> parseLongListFailClosed(String json) {
        if (json == null || json.isBlank()) return null;
        try {
            java.util.List<Long> arr = cn.iocoder.yudao.framework.common.util.json.JsonUtils.parseArray(json, Long.class);
            if (arr == null) return java.util.List.of(FAIL_CLOSED_SENTINEL_ID);
            java.util.List<Long> clean = arr.stream().filter(Objects::nonNull).distinct().toList();
            return clean.isEmpty() ? null : clean;
        } catch (Exception e) {
            log.error("[parseLongListFailClosed] 数据范围 JSON 损坏，已触发 fail-closed 拦截: {}", json, e);
            return java.util.List.of(FAIL_CLOSED_SENTINEL_ID);
        }
    }

    public static ExtPerms parseExtPerms(String json, BarPositionDO pos) {
        ExtPerms def = ExtPerms.defaultsForPosition(pos);
        if (json == null || json.isBlank()) return def;
        try {
            ExtPerms parsed = cn.iocoder.yudao.framework.common.util.json.JsonUtils.parseObject(json, ExtPerms.class);
            if (parsed == null) {
                log.error("[parseExtPerms] extPermsJson 解析为空，触发工作台白名单 fail-closed: {}", json);
                def.setWorkbenchModules(java.util.List.of());
                return def;
            }
            return ExtPerms.merge(def, parsed);
        } catch (Exception e) {
            log.error("[parseExtPerms] extPermsJson 损坏，触发工作台白名单 fail-closed: {}", json, e);
            def.setWorkbenchModules(java.util.List.of());
            return def;
        }
    }

    /** 岗位开着、我没开的第一个开关，给人看的名字；都没超是空 */
    private static String switchBeyond(Perms me, BarPositionDO p) {
        if (on(p.getCanVoid()) && !me.isCanVoid()) {
            return "退单";
        }
        if (on(p.getCanGift()) && !me.isCanGift()) {
            return "赠送";
        }
        if (on(p.getCanRefund()) && !me.isCanRefund()) {
            return "退款";
        }
        if (on(p.getCanShift()) && !me.isCanShift()) {
            return "交班";
        }
        // 经手现金和挂账：空着也是能，所以自己没有这一项的人，给别人的岗位必须明确关掉
        if ((p.getCanCash() == null || p.getCanCash()) && !me.isCanCash()) {
            return "经手现金和挂账";
        }
        if ((p.getCanStoreWineDirect() == null || p.getCanStoreWineDirect()) && !me.isCanStoreWineDirect()) {
            return "存酒免审直入柜";
        }
        boolean pAuditWine = p.getCanAuditWine() != null ? on(p.getCanAuditWine()) : on(p.getCanAdmin());
        if (pAuditWine && !me.isCanAuditWine()) {
            return "存酒入库审批";
        }
        if ((p.getCanViewAllWine() == null || p.getCanViewAllWine()) && !me.isCanViewAllWine()) {
            return "查看全部存酒订单";
        }
        if (on(p.getCanSeeSales()) && !me.isCanSeeSales()) {
            return "看营业数";
        }
        if (on(p.getCanSeeBooks()) && !me.isCanSeeBooks()) {
            return "看账和提成";
        }
        if (on(p.getCanPromo()) && !me.isCanPromo()) {
            return "建优惠";
        }
        if (on(p.getCanAdmin()) && !me.isCanAdmin()) {
            return "后台管理";
        }
        return null;
    }

    // ========== 预设优惠 ==========

    /** 这个人能不能用这条预设优惠（见类开头第四部分） */
    public boolean canUsePromo(Perms me, BarPromoDO promo) {
        return canUsePromoPositions(me, promo.getPositionIds());
    }

    /**
     * 按一份岗位名单判断能不能用（单上存下来的那份也用这个）：店主能；没分岗位的不能；
     * 名单是空或者空列表就只有店主能；名单里有我的岗位才能
     */
    public static boolean canUsePromoPositions(Perms me, Collection<Long> positionIds) {
        if (me.isOwner()) {
            return true;
        }
        if (me.getPositionId() == null || positionIds == null || positionIds.isEmpty()) {
            return false;
        }
        return positionIds.contains(me.getPositionId());
    }

    /** 这条优惠（新建的、改出来的、已有的都行）不超过 me（见类开头第四部分）。店主不管 */
    public boolean promoWithin(Perms me, BarPromoDO promo) {
        return promoBeyond(me, promo) == null;
    }

    /**
     * 同 {@link #promoWithin}，超了就报错。existing 是"查的是一条已有的优惠（改、停用、删之前原来的样子）"：
     * 是的话一律报 PROMO_ABOVE_ME（这条优惠超出了你的权限，只有店主能改）；
     * 不是（新建的、改出来的样子）按哪一条超了报：PROMO_BEYOND_FLOOR、PROMO_GIFT_DENIED；他自己不能优惠还要建打折、满减的报 PERM_DENIED（打折和减免）
     */
    public void requirePromoWithin(Perms me, BarPromoDO promo, boolean existing) {
        ServiceException e = promoBeyond(me, promo);
        if (e != null) {
            throw existing ? exception(PROMO_ABOVE_ME) : e;
        }
    }

    private static ServiceException promoBeyond(Perms me, BarPromoDO promo) {
        if (me.isOwner()) {
            return null;
        }
        // v1.1.2 #3 红线：可叠加活动可组合击穿单条 discountFloor，仅店主可创建/修改/启用/删除
        if (Boolean.TRUE.equals(promo.getStackWithPromo())) {
            return exception(PROMO_ABOVE_ME);
        }
        Integer type = promo.getType();
        if (Objects.equals(type, BarPromoDO.TYPE_GIFT)) {
            return me.isCanGift() && me.getGiftCap() == null ? null : exception(PROMO_GIFT_DENIED);
        }
        boolean discount = Objects.equals(type, BarPromoDO.TYPE_DISCOUNT);
        if (!discount && !Objects.equals(type, BarPromoDO.TYPE_FULL_REDUCE)) {
            // 不认识的方式：只有店主能建、能改
            return exception(PROMO_ABOVE_ME);
        }
        int floor = me.getDiscountFloor();
        if (floor <= BarPositionDO.FLOOR_ANY) {
            return null;
        }
        if (floor >= BarPositionDO.FLOOR_NONE) {
            return exception(PERM_DENIED, "打折和减免");
        }
        boolean ok;
        if (discount) {
            // 打折（整单或者只对几个分类）：不能比他的"最多优惠到"深
            ok = promo.getRate() != null && promo.getRate() >= floor;
        } else {
            // 满减：按刚好满额那一刻算，(满 − 减) × 100 ≥ 满 × 最多优惠到
            Integer threshold = promo.getThreshold();
            Integer reduce = promo.getReduce();
            ok = threshold != null && reduce != null && (long) (threshold - reduce) * 100 >= (long) threshold * floor;
        }
        return ok ? null : exception(PROMO_BEYOND_FLOOR, floorText(floor));
    }

    // ========== 给人看的数 ==========

    /** 几折，给人看的：70 是"7"，75 是"7.5" */
    public static String floorText(int floor) {
        return floor % 10 == 0 ? String.valueOf(floor / 10) : String.valueOf(floor / 10.0);
    }

    /** 分换成元，给人看的：20000 是"200"，3250 是"32.5"，5 是"0.05" */
    public static String yuanText(long cents) {
        return BigDecimal.valueOf(cents, 2).stripTrailingZeros().toPlainString();
    }

    private static boolean on(Boolean b) {
        return Boolean.TRUE.equals(b);
    }

    /** 一个人能做什么。/bar/shop/me 原样回给界面（界面按这个藏按钮） */
    @Data
    public static class Perms {
        /** 是不是店主。平台进店时也是 true：只给店主看的平台也看得到（改的请求在 BarVisitGuard 就被拦下了） */
        private boolean owner;
        /** 岗位编号。店主、平台、没分岗位的是空 */
        private Long positionId;
        /** 岗位名。店主是"店主"，平台进店是"平台"，没分岗位的是空字符串 */
        private String positionName;
        private boolean canVoid;
        private boolean canGift;
        /** 每班最多送多少，单位：分。空着是不限（店主、平台也是空） */
        private Integer giftCap;
        /** 0.9.0 #5 岗位可赠送商品ID列表（null=全店可赠；非空/空数组=严格按名单放行） */
        private java.util.List<Long> giftProductIds;
        /** 整单优惠最低能到几折，百分数：100 是不能优惠，10 是不限 */
        private int discountFloor;
        private boolean canRefund;
        private boolean canShift;
        /** 经手现金和挂账：手工收现金、签单、交班盲盘。只有岗位上明确关掉的人是假 */
        private boolean canCash = true;
        /** 1.0.4 #3 (2A) 存酒免审直入柜：只有岗位上明确关掉的人是假（须进管理审批） */
        private boolean canStoreWineDirect = true;
        /** 1.0.4 #3 (2A) 存酒入库审批：可在管理审批通过/驳回他人存酒 */
        private boolean canAuditWine;
        /** 1.0.6 #7d 查看全部存酒订单：只有岗位明确关掉的人是假（须按手机号查） */
        private boolean canViewAllWine = true;
        /** 看营业数 */
        private boolean canSeeSales;
        /** 看账和提成 */
        private boolean canSeeBooks;
        /** 建优惠 */
        private boolean canPromo;
        /** 后台管理 */
        private boolean canAdmin;
        /** 只能看：平台带 visit-tenant-id 进店时是 true */
        private boolean readOnly;
        /** 1.1.0 Batch 2：月度赠送上限（分，null=不限） */
        private Integer monthlyGiftCap;
        /** 1.1.0 Batch 2：归属部门ID */
        private Long deptId;
        /** 1.1.0 Batch 2：可查看数据的部门ID范围（null/空=按原有角色口径） */
        private java.util.List<Long> viewDeptIds;
        /** 1.3.0 Slice 2 (#14a)：可查看数据的商品分类ID范围（null/空=全部分类） */
        private java.util.List<Long> viewCategoryIds;
        /** 1.3.0 Slice 2 (#14b)：员工级挂账签单开关（店主恒为 true） */
        private boolean creditSignEnabled;
        /** 1.3.0 Slice 2 (#14b)：员工级挂账签单在途上限（分，店主为 null 免限） */
        private Integer creditSignCap;
        /** 1.3.0 Slice 2 (#14b)：员工当前未回款在途挂账金额（分） */
        private int creditInFlight;
        /** 1.1.0 Batch 2：6 大区精细权限矩阵（含 4 项金额隐私遮罩） */
        private ExtPerms extPerms;

        /** 店主：什么都能做，不限 */
        public static Perms all() {
            Perms p = new Perms();
            p.owner = true;
            p.positionName = "店主";
            p.canVoid = p.canGift = p.canRefund = p.canShift = true;
            p.canSeeSales = p.canSeeBooks = p.canPromo = p.canAdmin = true;
            p.canStoreWineDirect = p.canAuditWine = p.canViewAllWine = true;
            p.creditSignEnabled = true;
            p.discountFloor = BarPositionDO.FLOOR_ANY;
            p.extPerms = ExtPerms.ownerAll();
            return p;
        }

        /** 没分岗位的：什么都不能做 */
        public static Perms none() {
            Perms p = new Perms();
            p.positionName = "";
            p.discountFloor = BarPositionDO.FLOOR_NONE;
            p.canCash = false;
            p.canStoreWineDirect = false;
            p.canAuditWine = false;
            p.canViewAllWine = false;
            p.extPerms = ExtPerms.noneAll();
            return p;
        }

        public static Perms of(BarPositionDO position) {
            Perms p = new Perms();
            p.positionId = position.getId();
            p.positionName = position.getName();
            p.canVoid = on(position.getCanVoid());
            p.canGift = on(position.getCanGift());
            p.giftCap = position.getGiftCap();
            p.monthlyGiftCap = position.getMonthlyGiftCap();
            p.giftProductIds = position.getGiftProductIds();
            p.discountFloor = position.getDiscountFloor() == null ? BarPositionDO.FLOOR_NONE : position.getDiscountFloor();
            p.canRefund = on(position.getCanRefund());
            p.canShift = on(position.getCanShift());
            p.canCash = position.getCanCash() == null || position.getCanCash();
            p.canStoreWineDirect = position.getCanStoreWineDirect() == null || position.getCanStoreWineDirect();
            p.canAuditWine = position.getCanAuditWine() != null ? on(position.getCanAuditWine()) : on(position.getCanAdmin());
            p.canViewAllWine = position.getCanViewAllWine() == null || position.getCanViewAllWine();
            p.canSeeSales = on(position.getCanSeeSales());
            p.canSeeBooks = on(position.getCanSeeBooks());
            p.canPromo = on(position.getCanPromo());
            p.canAdmin = on(position.getCanAdmin());
            p.extPerms = parseExtPerms(position.getExtPermsJson(), position);
            return p;
        }

        /** 平台带 visit-tenant-id 进店：跟店主一样什么都看得到，但只能看 */
        public static Perms platformView() {
            Perms p = all();
            p.positionName = "平台";
            p.readOnly = true;
            return p;
        }
    }

    /** 1.1.0 Batch 2：职位 6 大区精细权限矩阵（全部默认值严格向下兼容存量测试与既有岗位） */
    @Data
    public static class ExtPerms {
        // 区1：看板
        private Boolean boardVisible;
        private Boolean boardShowBizData;
        // 区2：桌台操作
        private Boolean tableReserve;
        private Boolean tableOpen;
        private Boolean tableEdit;
        private Boolean tableOrder;
        private Boolean tablePostpay;
        private Boolean tableVerifyCoupon;
        private Boolean tableTopup;
        private Boolean tableWineStore;
        /** v1.7.0 #5：其他存酒权限（允许无桌直存或桌台存全店任意可存酒水；店主恒开，非店主默认 false） */
        private Boolean tableWineStoreOther;
        private Boolean tableWineTake;
        private Boolean tableCheckout;
        private Boolean tableOps;
        private Boolean tableChangeWaiter;
        private Boolean tableTransferOrder;
        private Boolean tableViewTurnover;
        private Boolean tableCreditSign;
        private Boolean tableWipe;
        private Boolean tableDiscount;
        // 区2：4 项金额隐私遮罩开关（true=不显示金额，默认 false，店主永远 false）
        private Boolean hideTableCardAmount;
        private Boolean hideOrderAmount;
        private Boolean hideTopupAmount;
        private Boolean hideGiftAmount;
        // 区3：工作台模块白名单（null=按默认角色逻辑；非 null=严格按勾选 moduleId 控制）
        private java.util.List<String> workbenchModules;
        // 区4：管理审批（含 Batch 3 库存审核/回收审核预埋位）
        private Boolean approveVoid;
        private Boolean approveSwap;
        private Boolean approveOverGift;
        private Boolean approveWine;
        private Boolean approveViewLogs;
        private Boolean approveStock;
        private Boolean approveRecycle;

        public static ExtPerms ownerAll() {
            ExtPerms e = new ExtPerms();
            e.boardVisible = e.boardShowBizData = true;
            e.tableReserve = e.tableOpen = e.tableEdit = e.tableOrder = e.tablePostpay = true;
            e.tableVerifyCoupon = e.tableTopup = e.tableWineStore = e.tableWineStoreOther = e.tableWineTake = true;
            e.tableCheckout = e.tableOps = e.tableChangeWaiter = e.tableTransferOrder = true;
            e.tableViewTurnover = e.tableCreditSign = e.tableWipe = e.tableDiscount = true;
            e.hideTableCardAmount = e.hideOrderAmount = e.hideTopupAmount = e.hideGiftAmount = false;
            e.workbenchModules = null;
            e.approveVoid = e.approveSwap = e.approveOverGift = e.approveWine = true;
            e.approveViewLogs = e.approveStock = e.approveRecycle = true;
            return e;
        }

        public static ExtPerms noneAll() {
            ExtPerms e = new ExtPerms();
            e.boardVisible = e.boardShowBizData = false;
            e.tableReserve = e.tableOpen = e.tableEdit = e.tableOrder = e.tablePostpay = false;
            e.tableVerifyCoupon = e.tableTopup = e.tableWineStore = e.tableWineStoreOther = e.tableWineTake = false;
            e.tableCheckout = e.tableOps = e.tableChangeWaiter = e.tableTransferOrder = false;
            e.tableViewTurnover = e.tableCreditSign = e.tableWipe = e.tableDiscount = false;
            e.hideTableCardAmount = e.hideOrderAmount = e.hideTopupAmount = e.hideGiftAmount = false;
            e.workbenchModules = java.util.List.of();
            e.approveVoid = e.approveSwap = e.approveOverGift = e.approveWine = false;
            e.approveViewLogs = e.approveStock = e.approveRecycle = false;
            return e;
        }

        public static ExtPerms defaultsForPosition(BarPositionDO pos) {
            ExtPerms e = ownerAll();
            if (pos == null) return noneAll();
            boolean sales = on(pos.getCanSeeSales());
            boolean admin = on(pos.getCanAdmin());
            boolean canVoid = on(pos.getCanVoid());
            boolean auditWine = pos.getCanAuditWine() != null ? on(pos.getCanAuditWine()) : admin;
            e.boardVisible = sales;
            e.boardShowBizData = sales;
            e.approveVoid = canVoid;
            e.approveSwap = canVoid;
            e.approveOverGift = admin;
            e.approveWine = auditWine;
            e.approveViewLogs = true;
            e.approveStock = admin;
            e.approveRecycle = admin;
            e.tableWineStoreOther = false;
            return e;
        }

        public static ExtPerms defaultsFor(Perms me) {
            if (me == null) return noneAll();
            if (me.isOwner()) return ownerAll();
            ExtPerms e = ownerAll();
            e.boardVisible = me.isCanSeeSales();
            e.boardShowBizData = me.isCanSeeSales();
            e.tableWineStoreOther = false;
            e.approveVoid = me.isCanVoid();
            e.approveSwap = me.isCanVoid();
            e.approveOverGift = me.isCanAdmin();
            e.approveWine = me.isCanAuditWine();
            e.approveViewLogs = true;
            e.approveStock = me.isCanAdmin();
            e.approveRecycle = me.isCanAdmin();
            return e;
        }

        public static ExtPerms merge(ExtPerms base, ExtPerms in) {
            ExtPerms e = new ExtPerms();
            e.boardVisible = in.boardVisible != null ? in.boardVisible : base.boardVisible;
            e.boardShowBizData = in.boardShowBizData != null ? in.boardShowBizData : base.boardShowBizData;
            e.tableReserve = in.tableReserve != null ? in.tableReserve : base.tableReserve;
            e.tableOpen = in.tableOpen != null ? in.tableOpen : base.tableOpen;
            e.tableEdit = in.tableEdit != null ? in.tableEdit : base.tableEdit;
            e.tableOrder = in.tableOrder != null ? in.tableOrder : base.tableOrder;
            e.tablePostpay = in.tablePostpay != null ? in.tablePostpay : base.tablePostpay;
            e.tableVerifyCoupon = in.tableVerifyCoupon != null ? in.tableVerifyCoupon : base.tableVerifyCoupon;
            e.tableTopup = in.tableTopup != null ? in.tableTopup : base.tableTopup;
            e.tableWineStore = in.tableWineStore != null ? in.tableWineStore : base.tableWineStore;
            e.tableWineStoreOther = in.tableWineStoreOther != null ? in.tableWineStoreOther : base.tableWineStoreOther;
            e.tableWineTake = in.tableWineTake != null ? in.tableWineTake : base.tableWineTake;
            e.tableCheckout = in.tableCheckout != null ? in.tableCheckout : base.tableCheckout;
            e.tableOps = in.tableOps != null ? in.tableOps : base.tableOps;
            e.tableChangeWaiter = in.tableChangeWaiter != null ? in.tableChangeWaiter : base.tableChangeWaiter;
            e.tableTransferOrder = in.tableTransferOrder != null ? in.tableTransferOrder : base.tableTransferOrder;
            e.tableViewTurnover = in.tableViewTurnover != null ? in.tableViewTurnover : base.tableViewTurnover;
            e.tableCreditSign = in.tableCreditSign != null ? in.tableCreditSign : base.tableCreditSign;
            e.tableWipe = in.tableWipe != null ? in.tableWipe : base.tableWipe;
            e.tableDiscount = in.tableDiscount != null ? in.tableDiscount : base.tableDiscount;
            e.hideTableCardAmount = in.hideTableCardAmount != null ? in.hideTableCardAmount : base.hideTableCardAmount;
            e.hideOrderAmount = in.hideOrderAmount != null ? in.hideOrderAmount : base.hideOrderAmount;
            e.hideTopupAmount = in.hideTopupAmount != null ? in.hideTopupAmount : base.hideTopupAmount;
            e.hideGiftAmount = in.hideGiftAmount != null ? in.hideGiftAmount : base.hideGiftAmount;
            e.workbenchModules = in.workbenchModules != null
                    ? in.workbenchModules.stream().filter(Objects::nonNull).map(String::trim).filter(s -> !s.isEmpty()).distinct().toList()
                    : base.workbenchModules;
            e.approveVoid = in.approveVoid != null ? in.approveVoid : base.approveVoid;
            e.approveSwap = in.approveSwap != null ? in.approveSwap : base.approveSwap;
            e.approveOverGift = in.approveOverGift != null ? in.approveOverGift : base.approveOverGift;
            e.approveWine = in.approveWine != null ? in.approveWine : base.approveWine;
            e.approveViewLogs = in.approveViewLogs != null ? in.approveViewLogs : base.approveViewLogs;
            e.approveStock = in.approveStock != null ? in.approveStock : base.approveStock;
            e.approveRecycle = in.approveRecycle != null ? in.approveRecycle : base.approveRecycle;
            return e;
        }
    }

}
