package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.*;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO.PromoRule;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPromoDO.ScopeItem;
import cn.iocoder.yudao.module.bar.dal.mysql.*;
import cn.iocoder.yudao.module.bar.service.BarBizDayService.DateRange;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import lombok.Data;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDiscountLogDO.*;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 预设优惠（增值模块）：老板预先建好几条常用的优惠，店员结账时点一下就用上。
 *
 * 一、三种方式
 * - 打折：能用的酒打几折。
 * - 满减：能用的酒满多少减多少。
 * - 送一杯指定的酒：这款酒要先点在单上，用了之后其中一杯不收钱（照常出品，算赠送；赠送记录上写着按哪条优惠送的、当时叫什么）。
 * 打折、满减都能限定范围（scope）：几个分类、几款酒，都不选就是整单。送酒不用范围（送哪款酒就是那一款）。
 * 只看单点的酒（kind 0）：团购套餐那一行、套餐里的杯一律不碰（整改 C：套餐按团购价卖定，不参加任何优惠；订单明细的三种见 BarOrderService 开头）。
 *
 * 二、打折、满减按每一样酒算（整改 D）
 * 1. 先挑"能用的酒"：单点；还在收钱（金额大于 0）；在范围里（酒款在选的酒款里，或者它现在的分类在选的分类里；范围空就是整单。
 *    已经点在单上的酒后来从酒单上删了，照样按编号认它的分类，见 OrderCtx.categoryOf）；
 *    在时段里（这样酒那一轮的营业日是选的星期几，那一轮的下单时间在几点到几点之间：开始那一刻算、结束那一刻不算，可以跨过半夜）。
 * 2. 这些酒一共 E 分。打折让掉 E − round(E × 几折 ÷ 100)；满减的门槛看 E（"精酿满 200 减 20"只看精酿），让多少见 {@link #thresholdOff}。
 * 3. 让掉的按每样酒的金额摊开（BarShareService.allocate，分毫不差），每样记在明细的 promo_off，合计记在单上的 promo_off。
 *    核心算应收只看单上的合计（见 BarPayService）；结清时每样酒的 promo_off 抄进结清记录，业绩、提成按它摊，所以预设优惠只落在打了折的那几杯上。
 * 4. 时段看每一轮的下单时间和营业日：结账时什么时候点"用"都行、过了时段也能用，只给时段里下单的那几轮打折。
 *    并进来的轮次带着自己的下单时间。下了单时间就不变，不用到点去重算。
 * 5. 满减不够门槛了（用户不在时照推荐定的"封顶"，请用户过目）：够门槛减全额；差一点的，应收封顶在"门槛 − 减额"；
 *    差得多（不到"门槛 − 减额"）就不减。所以退了酒应收只会变少、不会反而变多，加回门槛以上自动又减满。点"用"的那一刻仍然要够门槛。
 * 6. 用上以后不自动去掉：单子变了（加单、退单、赠送、并台、反结账里的补单，都会喊 BarTotalChangedHook）就按新的单子重算，
 *    算出来是 0 就是 0，结账页写为什么（"还差 ¥20 才满 300"）；单子再变回够条件，自动又有了。
 * 7. 点"用"的那一刻把这条优惠的样子（方式、几折、范围、门槛、时段、能用的岗位）存在单上（promo_rule），以后重算都按它：
 *    老板之后改了、停了、删了，正在用的单照旧按原样算，单上的名字也是用的时候的。"谁能取消它"也按存下的岗位查（核心里查，见下面）。
 *    没存样子的老单（045、047 补过老数据以后不会再有，留着兜底）按现在这条优惠算，这条已经删了才去掉，记一条"已删除"。
 *
 * 三、一张单一条
 * - 打折、满减之间直接换：点另一条就换成新的，不用先取消。换掉的那条是别人用的，要过 BarPayService.requirePromoHolder：
 *   店主、点"用"的那个人、岗位能用这一条的人（按单上存的样子查，模块关了、优惠删了照样查得对）。取消也过这一关。
 * - 送酒和打折满减互斥：单上任何一样酒有按优惠送的记录（按明细查、不按单号查，所以并台带过来的也算；送了又退照样算用过），
 *   就不能再用打折满减，也不能再送；单上挂着打折满减，就不能用送酒。只有这两种情况叫"已经用了别的"（结账页 blocked）。
 * - 手动折扣和预设优惠二选一：单上有手动折扣（打折、减免）时先由核心查能不能动它（BarPayService.requireManualHolder）：
 *   换掉的是别人给的手动折扣，要店主、给的人本人，或者"最多优惠到几折"不高于给的人现在岗位的
 *   （跟手动改别人的折扣是同一条，PAY_DISCOUNT_NOT_YOURS，动不了的不问要不要换）；
 *   能动才报 PROMO_REPLACES_MANUAL（"替换店长的 8 折 · 应收 ¥122.40"），确认了才换（BarPayService.clearManual）：
 *   清掉手动的那一份，记一条"互相换掉"。
 *   抹零是单独一个位置，跟谁都不冲突。送酒的不占单上的位置，能跟手动折扣同时有。
 * - 单点部分收过钱、或者正在等客人扫码，打折、满减不能用、换、取消；反结账中收过钱也能（正在等扫码照样不能）。
 *   只收了团购套餐券的单照样能动（套餐券跟单点部分的优惠互不影响）。送酒只在等扫码时拦（赠送那边查）。
 *   用、换、取消之后照结账的规矩看一遍（BarPayService.afterTotalChanged）：正好收齐的自动结清，代金券抵多少跟着重算。
 * - 这张单上一样能用的酒都没有，不让用，写原因（"没有 19:00–21:00 点的招牌"）；满减不够门槛写差多少（"还差 ¥26 才满 300"）。
 * - 送一杯：挑这款酒里还在收钱、在时段里的单点那几行，送单价最低的一杯；一样便宜的送最后点的那杯。
 * - 每用、换、取消一次（还有老单的优惠被删掉自动取消）记一条优惠记录（BarDiscountLogService），结账页能翻。
 * - 这里的写操作都只写数据库（预设优惠的控制器带死锁自动重做，见 BarRetryOnDeadlock）。
 *
 * 四、谁能用、谁能建（整改 B）
 * - 每条优惠勾上哪些岗位能用，存的是具体的岗位编号（position_ids）。新建时不传就勾上当时所有的岗位；
 *   以后新加的岗位不会自动加进来（新岗位默认什么都没开），要在优惠里勾上。一个都不勾就是"仅店主"。
 *   勾的岗位后来删了，它的编号不再算；一个都不剩时只有店主能用。
 * - 店主都能用；有岗位、而且这条勾了他的岗位才能用；没分岗位的人一律不能用（见 BarPermService.canUsePromo）。
 *   结账页列他能用的、启用着的，再加上这张单正在用的、用过的那条（不管他能不能用，见 {@link #usableFor}）；"用"的时候锁单之后再查一遍。
 * - 用的时候不看他岗位的"最多优惠到"和"赠送"开关，预设优惠送的酒也不算赠送额度：这就是"老板事先批准"的意思，改由岗位勾选管着。
 * - 谁能建、改、停用、删：店主，或者岗位开了"建优惠"的人（还要开通了预设优惠）。建优惠的人建的、改出来的不能超过他自己
 *   （见 BarPermService.promoWithin：只对某几个分类、某几款酒打折，跟整单打折一样比折扣深浅；满减按刚好满额那一刻算；
 *   送一杯要他的岗位能赠送、而且每班不限额）。改、停用、删一条已有的，这一条本来就得不超过他。
 * - 新建时可以先停用（先建好、先不用）；不填是启用。满减的减额要比门槛少。
 *
 * 五、用了多少
 * 不另外记，在核心里数（BarStatsService.promoUsage，交班单、老板工作台、优惠页用的是同一个数）：
 * 打折、满减从结清记录数（结清加一次、反结账减一次，挂着让了 0 元的不算）；送酒从赠送记录数（送了又退的冲掉钱、次数不减）。
 * 结清后退款不改用量。只给店主和能看营业数的人看（接口上管）。
 *
 * 六、酒单上删掉的分类、酒款
 * 不在删酒的那一刻去改优惠：范围里存着保存时的名字，读的时候标"已删除"，保存时只自动去掉"原来就有、现在酒单上删掉"的那几项
 * （回给页面说一声）；新传进来、本店查不到的编号照旧报错（乱填的、别家店的不会被悄悄去掉）。去掉以后一个都不剩、而原来限定了范围的，
 * 报 PROMO_SCOPE_EMPTY（不会悄悄变成整单打折）。送的那款酒删了：存不进、用不了（PROMO_GIFT_PRODUCT_GONE），换一款再存。
 * 正在用的单按存下的样子算。删掉的酒新点不了，可已经点在单上的照样在：重算时按编号认它的分类（删没删都查，见 OrderCtx.categoryOf），
 * 不然营业中删一款酒，下一次加单、退单时那几杯原来让的钱整笔没了，退了酒应收反而变多（整改 D 核对时查出来的）。
 */
@lombok.extern.slf4j.Slf4j
@Service
public class BarPromoService implements BarTotalChangedHook {

    private static final int LIMIT = 30;
    private static final int NAME_MAX = 12;
    private static final int AMOUNT_MAX = 100_000_000;
    /** 原因里最多写几个范围的名字，多了写"等" */
    private static final int REASON_NAMES = 3;
    private static final String[] DAY_NAMES = {"", "周一", "周二", "周三", "周四", "周五", "周六", "周日"};
    /** 等客人扫码时，结账页上灰着的原因 */
    private static final String PENDING_HINT = "扫码支付中";

    /** 结账页上一条优惠在这张单上的样子（见 {@link #usableFor}）：用着（打折、满减） */
    public static final String STATE_ON = "on";
    /** 已送（这张单用过这条送酒的） */
    public static final String STATE_GIFTED = "gifted";
    /** 能用 */
    public static final String STATE_OK = "ok";
    /** 不能用（hint 写原因） */
    public static final String STATE_NO = "no";
    /** 已经用了别的（只在送酒和打折满减互斥时） */
    public static final String STATE_BLOCKED = "blocked";

    @Resource
    private BarPromoMapper promoMapper;
    @Resource
    private cn.iocoder.yudao.module.bar.dal.mysql.BarMemberLevelMapper memberLevelMapper;
    @Resource
    private BarOrderMapper orderMapper;
    @Resource
    private BarOrderItemMapper itemMapper;
    @Resource
    private BarOrderBatchMapper batchMapper;
    @Resource
    private BarOrderAdjustMapper adjustMapper;
    @Resource
    private BarProductMapper productMapper;
    @Resource
    private BarCategoryMapper categoryMapper;
    @Resource
    private BarPositionMapper positionMapper;
    @Resource
    private BarPayService payService;
    @Resource
    private BarMinSpendService minSpendService;
    @Resource
    private BarMemberPricingService memberPricingService;
    @Resource
    private BarAdjustService adjustService;
    @Resource
    private BarPermService permService;
    @Resource
    private BarModuleService moduleService;
    @Resource
    private BarStaffService staffService;
    @Resource
    private BarStaffNameService staffNameService;
    @Resource
    private BarDiscountLogService discountLogService;
    @Resource
    private BarStatsService statsService;
    @Resource
    private TransactionTemplate transactionTemplate;

    // ========== 建、改、删 ==========

    public List<BarPromoDO> getList() {
        return promoMapper.selectList(new LambdaQueryWrapperX<BarPromoDO>().orderByAsc(BarPromoDO::getId));
    }

    /**
     * 新增一条。建优惠的人（不是店主）建的不能超过自己。positionIds 不传（空）就勾上当时所有的岗位：
     * 跟优惠页"适用岗位"的选项是同一份（新店第一次会先补出三个常见岗位，见 BarStaffService.getPositionList）。
     * enabled 不填是启用，传 false 是先建好、先不用
     */
    public Long create(PromoInput input) {
        if (promoMapper.selectCount() >= LIMIT) {
            throw exception(PROMO_TOO_MANY);
        }
        BarPermService.Perms me = permService.current();
        BarPromoDO row = clean(input, null).row();
        permService.requirePromoWithin(me, row, false);
        if (row.getPositionIds() == null) {
            row.setPositionIds(getPositionOptions().stream().map(BarPositionDO::getId).toList());
        }
        row.setEnabled(!Boolean.FALSE.equals(input.getEnabled()));
        promoMapper.insert(row);
        return row.getId();
    }

    /**
     * 改一条，整条覆盖（换了方式的话，别的方式留下的数要清掉）。positionIds 不传（空）就是勾的岗位不变，传 [] 是仅店主。
     * 建优惠的人（不是店主）：原来那条得不超过他，改出来的也不能超过他。启用、停用不在这里改（见 setEnabled）。
     * 回自动去掉的那几项的名字（范围里原来就有、现在酒单上删掉的），没有是空列表
     */
    /** Carbon P0-2：判断该活动是否正被门店会员等级「方案折扣」引用 */
    private boolean isLinkedByMemberLevel(Long promoId) {
        if (promoId == null) {
            return false;
        }
        Long cnt = memberLevelMapper.selectCount(new LambdaQueryWrapperX<cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberLevelDO>()
                .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberLevelDO::getDiscountMode,
                        cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberLevelDO.DISCOUNT_MODE_PROMO)
                .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberLevelDO::getDiscountPromoId, promoId));
        return cnt != null && cnt > 0;
    }

    public List<String> update(PromoInput input) {
        BarPromoDO old = require(input.getId());
        BarPermService.Perms me = permService.current();
        permService.requirePromoWithin(me, old, true);
        boolean linkedByLevel = isLinkedByMemberLevel(old.getId());
        if (linkedByLevel && !me.isOwner()) {
            throw exception(OWNER_ONLY, "修改会员等级已关联的活动折扣");
        }
        // Helium P0-5：编辑时若前端未传 days/startTime/endTime，保留原值不置空，防止破坏已有周期时段限制
        if (input.getDays() == null && input.getStartTime() == null && input.getEndTime() == null) {
            input.setDays(old.getDays());
            input.setStartTime(old.getStartTime());
            input.setEndTime(old.getEndTime());
        }
        Cleaned cleaned = clean(input, old);
        BarPromoDO row = cleaned.row();
        if (linkedByLevel && !Integer.valueOf(BarPromoDO.TYPE_DISCOUNT).equals(row.getType())) {
            throw exception(PROMO_INVALID, "该活动正被会员等级方案折扣关联，不能改为非打折类型");
        }
        permService.requirePromoWithin(me, row, false);
        LambdaUpdateWrapper<BarPromoDO> update = new LambdaUpdateWrapper<BarPromoDO>().eq(BarPromoDO::getId, old.getId())
                .set(BarPromoDO::getName, row.getName()).set(BarPromoDO::getType, row.getType())
                .set(BarPromoDO::getRate, row.getRate())
                // JSON 栏用 wrapper 写不走 typeHandler：先转成字符串，清空写 null（见 BarPromoDO 开头）
                .set(BarPromoDO::getScope, row.getScope() == null ? null : JsonUtils.toJsonString(row.getScope()))
                .set(BarPromoDO::getThreshold, row.getThreshold()).set(BarPromoDO::getReduce, row.getReduce())
                .set(BarPromoDO::getGiftProductId, row.getGiftProductId()).set(BarPromoDO::getGiftProductName, row.getGiftProductName())
                .set(BarPromoDO::getDays, row.getDays()).set(BarPromoDO::getStartTime, row.getStartTime()).set(BarPromoDO::getEndTime, row.getEndTime())
                .set(BarPromoDO::getValidStartDate, row.getValidStartDate()).set(BarPromoDO::getValidEndDate, row.getValidEndDate())
                .set(BarPromoDO::getAllowScan, row.getAllowScan()).set(BarPromoDO::getAllowCashier, row.getAllowCashier())
                .set(BarPromoDO::getStackWithMember, row.getStackWithMember())
                .set(BarPromoDO::getStackWithPromo, row.getStackWithPromo())
                .set(BarPromoDO::getAutoApplyCashier, row.getAutoApplyCashier()).set(BarPromoDO::getAutoApplyScan, row.getAutoApplyScan());
        if (row.getPositionIds() != null) {
            update.set(BarPromoDO::getPositionIds, toJson(row.getPositionIds()));
        }
        promoMapper.update(null, update);
        // 1.0.13 #1 + Carbon P0-2：Tx1 提交后按 orderId ASC 逐单小事务同步未收款自动参与单及已预绑会员方案折扣单
        reconcileAutoOrdersAfterPromoChange(old.getId());
        if (linkedByLevel) {
            reconcileMemberPriceOrdersAfterPromoChange(old.getId());
        }
        return cleaned.dropped();
    }

    /** 启用或停用。建优惠的人（不是店主）动不了超过自己的那条；会员等级已关联活动仅店主可启停 */
    public void setEnabled(Long id, boolean enabled) {
        BarPromoDO old = require(id);
        BarPermService.Perms me = permService.current();
        permService.requirePromoWithin(me, old, true);
        boolean linkedByLevel = isLinkedByMemberLevel(old.getId());
        if (linkedByLevel && !me.isOwner()) {
            throw exception(OWNER_ONLY, "启停会员等级已关联的活动折扣");
        }
        BarPromoDO update = new BarPromoDO();
        update.setId(old.getId());
        update.setEnabled(enabled);
        promoMapper.updateById(update);
        if (!enabled) {
            reconcileAutoOrdersAfterPromoChange(old.getId());
        }
        if (linkedByLevel) {
            reconcileMemberPriceOrdersAfterPromoChange(old.getId());
        }
    }

    /** 删一条。建优惠的人（不是店主）删不了超过自己的那条；正被会员等级方案引用的活动须先解绑 */
    public void delete(Long id) {
        BarPromoDO old = require(id);
        BarPermService.Perms me = permService.current();
        permService.requirePromoWithin(me, old, true);
        if (isLinkedByMemberLevel(old.getId())) {
            if (!me.isOwner()) {
                throw exception(OWNER_ONLY, "删除会员等级已关联的活动折扣");
            }
            throw exception(PROMO_INVALID, "该活动折扣正被会员等级方案折扣使用，请先在会员等级设置中解绑后再删除");
        }
        promoMapper.deleteById(old.getId());
        reconcileAutoOrdersAfterPromoChange(old.getId());
    }

    // ========== 岗位 ==========

    /** "适用岗位"能选的：本店的岗位，按排序。新店第一次会先补出三个常见岗位；平台进店时只读，不补（见 BarStaffService.getPositionList） */
    public List<BarPositionDO> getPositionOptions() {
        return staffService.getPositionList();
    }

    /** 本店现有的岗位，按排序。只读，不补岗位（列表上写"适用岗位"用） */
    public List<BarPositionDO> getPositions() {
        return positionMapper.selectList(new LambdaQueryWrapperX<BarPositionDO>()
                .orderByAsc(BarPositionDO::getSort).orderByAsc(BarPositionDO::getId));
    }

    /**
     * 适用岗位写成给人看的：勾了本店现有的每一个岗位写"全部岗位"，一个都没有（含勾的岗位都删了）写"仅店主"，
     * 不然按岗位的排序写"店长、调酒师"。positions 是本店现有的岗位
     */
    public static String positionText(BarPromoDO promo, List<BarPositionDO> positions) {
        Set<Long> ticked = promo.getPositionIds() == null ? Set.of() : new HashSet<>(promo.getPositionIds());
        List<String> names = positions.stream().filter(p -> ticked.contains(p.getId())).map(BarPositionDO::getName).toList();
        if (names.isEmpty()) {
            return "仅店主";
        }
        return names.size() == positions.size() ? "全部岗位" : String.join("、", names);
    }

    private BarPromoDO require(Long id) {
        BarPromoDO promo = id == null ? null : promoMapper.selectById(id);
        if (promo == null) {
            throw exception(PROMO_NOT_EXISTS);
        }
        return promo;
    }

    private static String toJson(List<Long> ids) {
        return ids.stream().map(String::valueOf).collect(Collectors.joining(",", "[", "]"));
    }

    /** 把填进来的一条优惠查一遍、理干净：只留下它那种方式用得上的数。old 是改之前的样子（新建是空） */
    private Cleaned clean(PromoInput in, BarPromoDO old) {
        String name = in.getName() == null ? "" : in.getName().trim();
        if (name.isEmpty() || name.length() > NAME_MAX) {
            throw exception(PROMO_INVALID, "名称填 1 到 " + NAME_MAX + " 个字");
        }
        BarPromoDO same = promoMapper.selectOne(BarPromoDO::getName, name);
        if (same != null && (old == null || !same.getId().equals(old.getId()))) {
            throw exception(PROMO_NAME_DUPLICATE);
        }
        if (in.getType() == null) {
            throw exception(PROMO_INVALID, "请选优惠方式");
        }
        BarPromoDO row = new BarPromoDO();
        row.setName(name);
        row.setType(in.getType());
        List<String> dropped = new ArrayList<>();
        switch (in.getType()) {
            case BarPromoDO.TYPE_DISCOUNT -> {
                if (in.getRate() == null || in.getRate() < 10 || in.getRate() > 100) {
                    throw exception(PROMO_INVALID, "折扣率填 10% 到 100% 之间");
                }
                row.setRate(in.getRate());
                row.setScope(cleanScope(in, old, dropped));
            }
            case BarPromoDO.TYPE_FULL_REDUCE -> {
                // 减额要比门槛少：等于门槛就是满多少免多少，满额那一刻应收变成 0
                if (in.getThreshold() == null || in.getThreshold() <= 0 || in.getThreshold() > AMOUNT_MAX
                        || in.getReduce() == null || in.getReduce() <= 0 || in.getReduce() >= in.getThreshold()) {
                    throw exception(PROMO_INVALID, "满多少、减多少都要填，减的要比满的少");
                }
                row.setThreshold(in.getThreshold());
                row.setReduce(in.getReduce());
                row.setScope(cleanScope(in, old, dropped));
            }
            case BarPromoDO.TYPE_GIFT -> {
                BarProductDO product = in.getGiftProductId() == null ? null : productMapper.selectById(in.getGiftProductId());
                if (product == null) {
                    // 原来送的就是这一款、现在酒单上删了：换一款再存。新选的查不到（乱填的、别家店的）照旧报"请选"
                    if (old != null && in.getGiftProductId() != null && in.getGiftProductId().equals(old.getGiftProductId())) {
                        throw exception(PROMO_GIFT_PRODUCT_GONE);
                    }
                    throw exception(PROMO_INVALID, "请选送哪款酒");
                }
                row.setGiftProductId(product.getId());
                row.setGiftProductName(product.getName());
            }
            default -> throw exception(PROMO_INVALID, "没有这种优惠方式");
        }
        // 星期几：1 到 7，理成从小到大。七天全选跟不选一样，都是每天
        if (in.getDays() != null && !in.getDays().isBlank()) {
            TreeSet<Integer> days = new TreeSet<>();
            for (String d : in.getDays().split(",")) {
                try {
                    int day = Integer.parseInt(d.trim());
                    if (day < 1 || day > 7) {
                        throw new NumberFormatException();
                    }
                    days.add(day);
                } catch (NumberFormatException e) {
                    throw exception(PROMO_INVALID, "星期几选得不对");
                }
            }
            if (days.size() < 7) {
                row.setDays(days.stream().map(String::valueOf).collect(Collectors.joining(",")));
            }
        }
        boolean hasStart = in.getStartTime() != null && !in.getStartTime().isBlank();
        boolean hasEnd = in.getEndTime() != null && !in.getEndTime().isBlank();
        if (hasStart != hasEnd) {
            throw exception(PROMO_INVALID, "时段要么开始和结束都填，要么都不填");
        }
        if (hasStart) {
            LocalTime start = parseTime(in.getStartTime());
            LocalTime end = parseTime(in.getEndTime());
            if (start.equals(end)) {
                throw exception(PROMO_INVALID, "开始和结束不能是同一个时间");
            }
            row.setStartTime(String.format("%02d:%02d", start.getHour(), start.getMinute()));
            row.setEndTime(String.format("%02d:%02d", end.getHour(), end.getMinute()));
        }
        if (in.getValidStartDate() != null && in.getValidEndDate() != null && in.getValidStartDate().isAfter(in.getValidEndDate())) {
            throw exception(PROMO_INVALID, "活动开始日期不能晚于结束日期");
        }
        row.setValidStartDate(in.getValidStartDate());
        row.setValidEndDate(in.getValidEndDate());
        row.setAllowScan(in.getAllowScan() == null || in.getAllowScan());
        row.setAllowCashier(in.getAllowCashier() == null || in.getAllowCashier());
        // 1.0.6 #10 (Boss 2A)：默认不与会员优惠叠加防亏本，仅显式传 true 才同享
        row.setStackWithMember(Boolean.TRUE.equals(in.getStackWithMember()));
        // v1.1.2 #3：默认不与其他活动叠加防误折亏本，仅双方均勾选 true 才互叠
        row.setStackWithPromo(Boolean.TRUE.equals(in.getStackWithPromo()));
        row.setAutoApplyCashier(Boolean.TRUE.equals(in.getAutoApplyCashier()));
        row.setAutoApplyScan(Boolean.TRUE.equals(in.getAutoApplyScan()));
        // 勾哪些岗位：没传就留空（新建时由 create 填成当时所有的岗位，改的时候不动）；传了要都是本店现有的，去重
        if (in.getPositionIds() != null) {
            List<Long> ids = in.getPositionIds().stream().filter(Objects::nonNull).distinct().toList();
            // 别家店的、删掉的在这里查不到
            if (!ids.isEmpty() && positionMapper.selectCount(new LambdaQueryWrapperX<BarPositionDO>().in(BarPositionDO::getId, ids)) != ids.size()) {
                throw exception(PROMO_POSITION_INVALID);
            }
            row.setPositionIds(ids);
        }
        return new Cleaned(row, dropped);
    }

    /**
     * 打折、满减的范围：分类和酒款都要是本店酒单上现在有的，存的时候带上现在的名字。都没选是整单（回空）。
     * 酒单上查不到的：原来（改之前的范围）就有的，是酒单上删掉了，自动去掉、名字记进 dropped；不是原来就有的（新传进来的、别家店的）照旧报错。
     * 去掉以后一个不剩（传来的都是删掉的）报 PROMO_SCOPE_EMPTY，不会悄悄变成整单
     */
    private List<ScopeItem> cleanScope(PromoInput in, BarPromoDO old, List<String> dropped) {
        List<Long> categoryIds = distinct(in.getCategoryIds());
        List<Long> productIds = distinct(in.getProductIds());
        if (categoryIds.isEmpty() && productIds.isEmpty()) {
            return null;
        }
        Map<String, String> before = new HashMap<>();
        if (old != null && old.getScope() != null) {
            for (ScopeItem s : old.getScope()) {
                before.put(scopeKey(s.getKind(), s.getId()), s.getName());
            }
        }
        // 别家店的、删掉的在这里查不到（底座自动带上"只看本店""没删的"）
        Map<Long, String> categories = categoryIds.isEmpty() ? Map.of() : categoryMapper.selectList(
                new LambdaQueryWrapperX<BarCategoryDO>().in(BarCategoryDO::getId, categoryIds)).stream()
                .collect(Collectors.toMap(BarCategoryDO::getId, BarCategoryDO::getName, (a, b) -> a));
        Map<Long, String> products = productIds.isEmpty() ? Map.of() : productMapper.selectList(
                new LambdaQueryWrapperX<BarProductDO>().in(BarProductDO::getId, productIds)).stream()
                .collect(Collectors.toMap(BarProductDO::getId, BarProductDO::getName, (a, b) -> a));
        List<ScopeItem> scope = new ArrayList<>();
        for (Long id : categoryIds) {
            keepOrDrop(scope, dropped, before, BarPromoDO.KIND_CATEGORY, id, categories.get(id), "有的分类已经不在酒单上了，刷新后再试");
        }
        for (Long id : productIds) {
            keepOrDrop(scope, dropped, before, BarPromoDO.KIND_PRODUCT, id, products.get(id), "有的酒已经不在酒单上了，刷新后再试");
        }
        if (scope.isEmpty()) {
            throw exception(PROMO_SCOPE_EMPTY);
        }
        return scope;
    }

    private static void keepOrDrop(List<ScopeItem> scope, List<String> dropped, Map<String, String> before,
                                   int kind, Long id, String liveName, String notFound) {
        if (liveName != null) {
            ScopeItem item = new ScopeItem();
            item.setKind(kind);
            item.setId(id);
            item.setName(liveName);
            scope.add(item);
            return;
        }
        String oldName = before.get(scopeKey(kind, id));
        if (oldName == null) {
            throw exception(PROMO_INVALID, notFound);
        }
        dropped.add(oldName);
    }

    private static String scopeKey(Integer kind, Long id) {
        return kind + ":" + id;
    }

    private static List<Long> distinct(List<Long> ids) {
        return ids == null ? List.of() : ids.stream().filter(Objects::nonNull).distinct().toList();
    }

    private static LocalTime parseTime(String text) {
        try {
            return LocalTime.parse(text.trim());
        } catch (DateTimeParseException e) {
            throw exception(PROMO_INVALID, "时间填成 19:00 这样");
        }
    }

    // ========== 给人看的：方式、时段、范围 ==========

    /** 方式写成给人看的一句话，比如"8 折""满 300 减 30""送金汤力 1 杯" */
    public static String ruleText(BarPromoDO promo) {
        return ruleText(promo.getType(), promo.getRate(), promo.getThreshold(), promo.getReduce(), promo.getGiftProductName());
    }

    /** 1.0.14 从订单已落库的 PromoRule 快照生成展示文案（模块关了/活动删了仍准确显示） */
    public static String ruleTextOf(PromoRule rule) {
        if (rule == null) return null;
        return ruleText(rule.getType(), rule.getRate(), rule.getThreshold(), rule.getReduce(), null);
    }

    private static String ruleText(Integer type, Integer rate, Integer threshold, Integer reduce, String giftName) {
        if (Objects.equals(type, BarPromoDO.TYPE_DISCOUNT)) {
            int r = rate == null ? 100 : rate;
            if (r >= 100) return "100%（原价）";
            return (r % 10 == 0 ? String.valueOf(r / 10) : r / 10 + "." + r % 10) + " 折";
        }
        if (Objects.equals(type, BarPromoDO.TYPE_FULL_REDUCE)) {
            return "满 " + yuan(nz(threshold)) + " 减 " + yuan(nz(reduce));
        }
        return "送" + (giftName == null ? "" : giftName) + " 1 杯";
    }

    /** 时段写成给人看的一句话，比如"每天 19:00–21:00""周五、周六""不限" */
    public static String timeText(BarPromoDO promo) {
        return timeText(promo.getDays(), promo.getStartTime(), promo.getEndTime());
    }

    public static String timeText(String daysText, String startTime, String endTime) {
        String days = "";
        if (daysText != null && !daysText.isBlank()) {
            List<Integer> list = Arrays.stream(daysText.split(",")).map(String::trim).map(Integer::parseInt).sorted().toList();
            days = list.stream().map(d -> DAY_NAMES[d]).collect(Collectors.joining("、"));
            // 连着三天以上的写成"周日至周四"这样（一周是转着圈的，周日后面接周一）
            if (list.size() >= 3) {
                for (int start : list) {
                    boolean run = true;
                    for (int i = 0; i < list.size() && run; i++) {
                        run = list.contains((start - 1 + i) % 7 + 1);
                    }
                    if (run && !list.contains((start + 5) % 7 + 1)) {
                        days = DAY_NAMES[start] + "至" + DAY_NAMES[(start - 2 + list.size()) % 7 + 1];
                        break;
                    }
                }
            }
        }
        String time = startTime == null || endTime == null ? "" : startTime + "–" + endTime;
        if (days.isEmpty() && time.isEmpty()) {
            return "不限";
        }
        return ((days.isEmpty() ? "每天" : days) + " " + time).trim();
    }

    /**
     * 酒单上现在还有的分类、酒款（标"已删除"用）。一次把这几条优惠范围里的、要送的酒都查出来，别家店的、删掉的查不到
     */
    public Live live(Collection<BarPromoDO> promos) {
        Set<Long> categoryIds = new HashSet<>();
        Set<Long> productIds = new HashSet<>();
        for (BarPromoDO p : promos) {
            if (p.getScope() != null) {
                for (ScopeItem s : p.getScope()) {
                    if (s.getId() != null) {
                        (isCategory(s) ? categoryIds : productIds).add(s.getId());
                    }
                }
            }
            if (p.getGiftProductId() != null) {
                productIds.add(p.getGiftProductId());
            }
        }
        Set<Long> categories = categoryIds.isEmpty() ? Set.of() : categoryMapper.selectList(new LambdaQueryWrapperX<BarCategoryDO>()
                .in(BarCategoryDO::getId, categoryIds)).stream().map(BarCategoryDO::getId).collect(Collectors.toSet());
        Set<Long> products = productIds.isEmpty() ? Set.of() : productMapper.selectList(new LambdaQueryWrapperX<BarProductDO>()
                .in(BarProductDO::getId, productIds)).stream().map(BarProductDO::getId).collect(Collectors.toSet());
        return new Live(categories, products);
    }

    /**
     * 适用，给人看的："招牌、金汤力"，酒单上删掉的后面写"（已删除）"；不限范围的打折写"整单"，不限范围的满减、送酒是空。
     * live 是 {@link #live} 查出来的（空就不标"已删除"）
     */
    public static String scopeText(BarPromoDO promo, Live live) {
        if (Objects.equals(promo.getType(), BarPromoDO.TYPE_GIFT)) {
            return "";
        }
        List<ScopeItem> scope = promo.getScope();
        if (scope == null || scope.isEmpty()) {
            return Objects.equals(promo.getType(), BarPromoDO.TYPE_DISCOUNT) ? "整单" : "";
        }
        return scope.stream().map(s -> live == null || live.has(s) ? s.getName() : s.getName() + "（已删除）")
                .collect(Collectors.joining("、"));
    }

    /** 酒单上删掉的那几项，给人看的："小食已删除"；送的那款酒删了："金汤力已删除"。没有删掉的是空 */
    public static String removedText(BarPromoDO promo, Live live) {
        if (live == null) {
            return null;
        }
        if (Objects.equals(promo.getType(), BarPromoDO.TYPE_GIFT)) {
            return promo.getGiftProductId() != null && !live.productIds().contains(promo.getGiftProductId())
                    ? promo.getGiftProductName() + "已删除" : null;
        }
        if (promo.getScope() == null) {
            return null;
        }
        String gone = promo.getScope().stream().filter(s -> !live.has(s)).map(ScopeItem::getName).collect(Collectors.joining("、"));
        return gone.isEmpty() ? null : gone + "已删除";
    }

    /** 范围里某一种（分类 1、酒款 2）的编号，含酒单上删掉的。没有是空列表 */
    public static List<Long> scopeIds(BarPromoDO promo, int kind) {
        if (promo.getScope() == null) {
            return List.of();
        }
        return promo.getScope().stream().filter(s -> Objects.equals(s.getKind(), kind) && s.getId() != null)
                .map(ScopeItem::getId).toList();
    }

    private static boolean isCategory(ScopeItem s) {
        return Objects.equals(s.getKind(), BarPromoDO.KIND_CATEGORY);
    }

    // ========== 时段、样子、满减封顶 ==========

    /**
     * 在不在能用的时段里：星期几看营业日 bizDate，几点看钟点 time（开始那一刻算、结束那一刻不算；结束比开始早就是跨过半夜）。
     * 按每一轮传：那一轮的营业日、下单的钟点。周五晚上 22 点到凌晨 2 点的优惠，营业日周五、凌晨 1 点下的那一轮算；营业日周六的不算
     */
    public static boolean inTime(String days, String startTime, String endTime, LocalDate bizDate, LocalTime time) {
        if (days != null && !days.isBlank()) {
            String day = String.valueOf(bizDate.getDayOfWeek().getValue());
            if (Arrays.stream(days.split(",")).map(String::trim).noneMatch(day::equals)) {
                return false;
            }
        }
        if (startTime == null || endTime == null) {
            return true;
        }
        LocalTime start = LocalTime.parse(startTime);
        LocalTime end = LocalTime.parse(endTime);
        return start.isBefore(end) ? !time.isBefore(start) && time.isBefore(end) : !time.isBefore(start) || time.isBefore(end);
    }

    /** 同上，按单上存的样子（含 1.0.6 活动日期区间校验） */
    public static boolean inTime(PromoRule rule, LocalDate bizDate, LocalTime time) {
        if (rule.getValidStartDate() != null && bizDate.isBefore(rule.getValidStartDate())) {
            return false;
        }
        if (rule.getValidEndDate() != null && bizDate.isAfter(rule.getValidEndDate())) {
            return false;
        }
        return inTime(rule.getDays(), rule.getStartTime(), rule.getEndTime(), bizDate, time);
    }

    /** 一条打折、满减用的那一刻的样子（存在单上，以后重算、"谁能取消"都按它） */
    public static PromoRule snapshot(BarPromoDO promo) {
        PromoRule rule = new PromoRule();
        rule.setType(promo.getType());
        rule.setRate(promo.getRate());
        rule.setScope(promo.getScope() == null ? null : new ArrayList<>(promo.getScope()));
        rule.setThreshold(promo.getThreshold());
        rule.setReduce(promo.getReduce());
        rule.setDays(promo.getDays());
        rule.setStartTime(promo.getStartTime());
        rule.setEndTime(promo.getEndTime());
        rule.setValidStartDate(promo.getValidStartDate());
        rule.setValidEndDate(promo.getValidEndDate());
        rule.setAllowScan(promo.getAllowScan() == null || promo.getAllowScan());
        rule.setAllowCashier(promo.getAllowCashier() == null || promo.getAllowCashier());
        rule.setAutoApplyScan(Boolean.TRUE.equals(promo.getAutoApplyScan()));
        rule.setAutoApplyCashier(Boolean.TRUE.equals(promo.getAutoApplyCashier()));
        rule.setStackWithMember(Boolean.TRUE.equals(promo.getStackWithMember()));
        rule.setStackWithPromo(Boolean.TRUE.equals(promo.getStackWithPromo()));
        rule.setPositionIds(promo.getPositionIds() == null ? List.of() : new ArrayList<>(promo.getPositionIds()));
        return rule;
    }

    /**
     * 满减让多少：能用的酒一共 e 分、满 threshold 减 reduce。
     * 够门槛减全额；不够门槛的封顶：应收最多是"门槛 − 减额"（让 e − (门槛 − 减额)），差得多（e 不到"门槛 − 减额"）就不减。
     * e 越少应收越少，所以退了酒应收只会变少、不会反而变多；加回门槛以上自动又减满。
     * 例：满 300 减 30。310 让 30（应收 280）；290 让 20（应收 270）；222 不让（应收 222）；358 让 30（应收 328）
     */
    public static int thresholdOff(int e, int threshold, int reduce) {
        if (e >= threshold) {
            return reduce;
        }
        return Math.max(0, Math.min(reduce, e - (threshold - reduce)));
    }

    // ========== v1.1.2 #3 多活动叠加单一真理源 ==========

    public static List<BarOrderDO.AppliedPromo> effectiveAppliedPromos(BarOrderDO order) {
        if (order == null) {
            return List.of();
        }
        List<BarOrderDO.AppliedPromo> list = order.getAppliedPromos();
        if (list != null && !list.isEmpty()) {
            List<BarOrderDO.AppliedPromo> copy = new ArrayList<>();
            for (BarOrderDO.AppliedPromo ap : list) {
                if (ap != null && ap.getPromoId() != null) {
                    copy.add(ap);
                }
            }
            if (!copy.isEmpty()) {
                copy.sort(Comparator.comparingInt((BarOrderDO.AppliedPromo a) -> a.getSeq() == null ? 0 : a.getSeq())
                        .thenComparingLong(a -> a.getPromoId() == null ? 0L : a.getPromoId()));
                // 兼容老单兜底：若主槽 promo_rule 被置空，对应主活动绝不从副 JSON 放宽岗位权限
                if (order.getPromoId() != null && order.getPromoRule() == null) {
                    List<BarOrderDO.AppliedPromo> sanitized = new ArrayList<>(copy.size());
                    for (BarOrderDO.AppliedPromo ap : copy) {
                        if (order.getPromoId().equals(ap.getPromoId())) {
                            BarOrderDO.AppliedPromo s = new BarOrderDO.AppliedPromo();
                            s.setPromoId(ap.getPromoId());
                            s.setName(ap.getName());
                            s.setRule(null);
                            s.setOff(ap.getOff());
                            s.setBy(ap.getBy());
                            s.setAuto(ap.getAuto());
                            s.setSeq(ap.getSeq());
                            s.setItemIds(ap.getItemIds());
                            sanitized.add(s);
                        } else {
                            sanitized.add(ap);
                        }
                    }
                    return sanitized;
                }
                return copy;
            }
        }
        if (order.getPromoId() != null) {
            BarOrderDO.AppliedPromo single = new BarOrderDO.AppliedPromo();
            single.setPromoId(order.getPromoId());
            single.setName(order.getPromoName());
            single.setRule(order.getPromoRule());
            single.setOff(nz(order.getPromoOff()));
            single.setBy(order.getPromoBy());
            PromoRule r = order.getPromoRule();
            boolean auto = (r != null && r.getAuto() != null) ? Boolean.TRUE.equals(r.getAuto()) : (order.getPromoBy() == null);
            single.setAuto(auto);
            single.setSeq(1);
            return List.of(single);
        }
        return List.of();
    }

    public static boolean allPromosStackWithMember(BarOrderDO order) {
        List<BarOrderDO.AppliedPromo> list = effectiveAppliedPromos(order);
        if (list.isEmpty()) {
            return false;
        }
        return list.stream().allMatch(ap -> ap.getRule() != null && Boolean.TRUE.equals(ap.getRule().getStackWithMember()));
    }

    public static String joinedPromoNames(BarOrderDO order) {
        List<BarOrderDO.AppliedPromo> list = effectiveAppliedPromos(order);
        if (list.isEmpty()) {
            return "";
        }
        String joined = list.stream().map(BarOrderDO.AppliedPromo::getName)
                .filter(n -> n != null && !n.isBlank())
                .collect(Collectors.joining("+"));
        return joined.length() > 36 ? joined.substring(0, 35) + "…" : joined;
    }

    private static boolean canStackWithExisting(List<BarOrderDO.AppliedPromo> existing, BarPromoDO candidate) {
        if (existing == null || existing.isEmpty()) {
            return true;
        }
        if (!Boolean.TRUE.equals(candidate.getStackWithPromo())) {
            return false;
        }
        return existing.stream().allMatch(e -> e.getRule() != null && Boolean.TRUE.equals(e.getRule().getStackWithPromo()));
    }

    private Map<Long, BarPromoDO> lockGiftPromosForShare(List<BarOrderAdjustDO> gifts) {
        List<Long> ids = gifts.stream().map(BarOrderAdjustDO::getPromoId)
                .filter(Objects::nonNull).distinct().sorted().toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        return promoMapper.selectList(new LambdaQueryWrapperX<BarPromoDO>()
                .in(BarPromoDO::getId, ids)
                .orderByAsc(BarPromoDO::getId)
                .last("FOR SHARE")).stream()
                .collect(Collectors.toMap(BarPromoDO::getId, p -> p, (a, b) -> a));
    }

    private boolean allGiftsAllowStack(List<BarOrderAdjustDO> gifts, Map<Long, BarPromoDO> promoById) {
        for (BarOrderAdjustDO g : gifts) {
            BarPromoDO gp = g.getPromoId() == null ? null : promoById.get(g.getPromoId());
            if (gp == null || !Boolean.TRUE.equals(gp.getStackWithPromo())) {
                return false;
            }
        }
        return true;
    }

    private static boolean isRevokedPromo(BarOrderDO order, Long promoId) {
        if (order == null || promoId == null) {
            return false;
        }
        if (Boolean.TRUE.equals(order.getAutoPromoRevoked())) {
            return true;
        }
        return order.getRevokedPromoIds() != null && order.getRevokedPromoIds().contains(promoId);
    }

    private static List<BarOrderDO.AppliedPromo> sortForCompute(List<BarOrderDO.AppliedPromo> list) {
        List<BarOrderDO.AppliedPromo> sorted = new ArrayList<>(list);
        sorted.sort(Comparator.comparingInt(BarPromoService::computeOrderRank)
                .thenComparingInt(a -> a.getSeq() == null ? 0 : a.getSeq())
                .thenComparingLong(a -> a.getPromoId() == null ? 0L : a.getPromoId()));
        return sorted;
    }

    private static int computeOrderRank(BarOrderDO.AppliedPromo ap) {
        PromoRule r = ap.getRule();
        if (r == null) {
            return 3;
        }
        boolean isDiscount = Objects.equals(r.getType(), BarPromoDO.TYPE_DISCOUNT);
        boolean scoped = r.getScope() != null && !r.getScope().isEmpty();
        if (isDiscount) {
            return scoped ? 0 : 1;
        }
        return scoped ? 2 : 3;
    }

    private static String clipLog(String text) {
        if (text == null || text.isBlank()) {
            return BarDiscountLogService.NONE;
        }
        return text.length() > 36 ? text.substring(0, 35) + "…" : text;
    }

    private static String joinedEntryNames(List<BarOrderDO.AppliedPromo> list) {
        if (list == null || list.isEmpty()) {
            return BarDiscountLogService.NONE;
        }
        return clipLog(list.stream().map(BarOrderDO.AppliedPromo::getName)
                .filter(n -> n != null && !n.isBlank()).collect(Collectors.joining("+")));
    }

    // ========== 用、换、取消 ==========

    public void apply(Long orderId, Long promoId, boolean confirmReplace) {
        transactionTemplate.executeWithoutResult(tx -> {
            // 锁单是这次操作在数据库里做的第一件事
            BarOrderDO order = payService.lockOpenOrder(orderId);
            BarPromoDO promo = require(promoId);
            if (!Boolean.TRUE.equals(promo.getEnabled())) {
                throw exception(PROMO_DISABLED);
            }
            if (Boolean.FALSE.equals(promo.getAllowCashier())) {
                throw exception(PROMO_NOT_QUALIFIED, "该活动仅限扫码点单，收银台不可用");
            }
            BarPermService.Perms me = permService.current();
            if (!permService.canUsePromo(me, promo)) {
                throw exception(PROMO_POSITION_DENIED);
            }
            Long myId = SecurityFrameworkUtils.getLoginUserId();
            OrderCtx ctx = load(order);
            List<BarOrderDO.AppliedPromo> existing = effectiveAppliedPromos(order);
            List<BarOrderAdjustDO> gifts = ctx.promoGifts();
            Map<Long, BarPromoDO> promoMap = gifts.isEmpty() ? Map.of() : lockGiftPromosForShare(gifts);

            if (promo.getType() == BarPromoDO.TYPE_GIFT) {
                boolean sameGiftUsed = gifts.stream().anyMatch(g -> promo.getId().equals(g.getPromoId()));
                if (sameGiftUsed) {
                    throw exception(PROMO_ONE_PER_ORDER, promo.getName());
                }
                if (!gifts.isEmpty() && (!Boolean.TRUE.equals(promo.getStackWithPromo()) || !allGiftsAllowStack(gifts, promoMap))) {
                    throw exception(PROMO_ONE_PER_ORDER, giftName(gifts.get(0)));
                }
                if (!existing.isEmpty() && !canStackWithExisting(existing, promo)) {
                    throw exception(PROMO_ONE_PER_ORDER, joinedEntryNames(existing));
                }
                GiftPick pick = pickGift(ctx, promo);
                if (pick.gone()) {
                    throw exception(PROMO_GIFT_PRODUCT_GONE);
                }
                if (pick.item() == null) {
                    throw exception(PROMO_NOT_QUALIFIED, pick.reason());
                }
                adjustService.giftItemByPromo(pick.item().getId(), promo.getId(), promo.getName());
                return;
            }
            // 打折、满减：仅当送酒活动与本活动不都允许叠加时保持原互斥红线（兼容老测试）
            if (!gifts.isEmpty() && (!Boolean.TRUE.equals(promo.getStackWithPromo()) || !allGiftsAllowStack(gifts, promoMap))) {
                throw exception(PROMO_ONE_PER_ORDER, giftName(gifts.get(0)));
            }
            requireDiscountOpen(order);
            if (existing.stream().anyMatch(e -> promo.getId().equals(e.getPromoId()))) {
                return;
            }
            boolean stackMode = !existing.isEmpty() && canStackWithExisting(existing, promo);
            if (!stackMode && !existing.isEmpty()) {
                payService.requirePromoHolder(order);
            }
            PromoRule rule = snapshot(promo);
            rule.setAuto(false);
            BarOrderDO.AppliedPromo newEntry = new BarOrderDO.AppliedPromo();
            newEntry.setPromoId(promo.getId());
            newEntry.setName(promo.getName());
            newEntry.setRule(rule);
            newEntry.setOff(0);
            newEntry.setBy(myId);
            newEntry.setAuto(false);
            int nextSeq = existing.stream().mapToInt(e -> e.getSeq() == null ? 0 : e.getSeq()).max().orElse(0) + 1;
            newEntry.setSeq(nextSeq);

            List<BarOrderDO.AppliedPromo> nextList = new ArrayList<>();
            if (stackMode) {
                nextList.addAll(existing);
            }
            nextList.add(newEntry);

            StackedDeal stacked = computeStacked(ctx, nextList, promo.getId());
            if (stacked.strictError != null) {
                throw exception(PROMO_NOT_QUALIFIED, stacked.strictError);
            }
            boolean manual = hasManual(order);
            if (manual) {
                payService.requireManualHolder(order);
                if (!confirmReplace) {
                    String text = BarDiscountLogService.manualText(order.getDiscountRate(), order.getReduceAmount());
                    throw exception(PROMO_REPLACES_MANUAL, manualGivers(order), spaced(text),
                            yuan(payableAfter(order, stacked.totalPerItem, stacked.totalOff, stacked.memberExclItemIds, stacked.perPromoItemIds)));
                }
                payService.clearManual(order, myId, joinedEntryNames(nextList));
            }
            // 人工重新应用本活动：移出单条撤销黑名单
            List<Long> revoked = order.getRevokedPromoIds() == null ? null : new ArrayList<>(order.getRevokedPromoIds());
            if (revoked != null && revoked.remove(promo.getId())) {
                orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>()
                        .eq(BarOrderDO::getId, order.getId())
                        .set(BarOrderDO::getRevokedPromoIds, revoked.isEmpty() ? null : toJson(revoked)));
                order.setRevokedPromoIds(revoked.isEmpty() ? null : revoked);
            }
            String before = joinedEntryNames(existing);
            writeAppliedList(ctx, nextList, stacked);
            if (!manual) {
                discountLogService.log(order.getId(), ACTION_PROMO_APPLY, before, joinedEntryNames(nextList), myId);
            }
            payService.afterTotalChanged(order);
        });
    }

    /** 兼容旧调用：撤销整单全部活动 */
    public void remove(Long orderId) {
        remove(orderId, null);
    }

    /**
     * v1.1.2 #3 撤销活动折扣：promoId == null 全撤（并置 auto_promo_revoked=1）；
     * promoId != null 仅单条撤销该活动（若为自动活动则写入 revoked_promo_ids 防钩子重挂），其余叠加活动按顺序重新计算。
     */
    public void remove(Long orderId, Long promoId) {
        transactionTemplate.executeWithoutResult(tx -> {
            BarOrderDO order = payService.lockOpenOrder(orderId);
            List<BarOrderDO.AppliedPromo> existing = effectiveAppliedPromos(order);
            if (existing.isEmpty()) {
                return;
            }
            requireDiscountOpen(order);
            Long myId = SecurityFrameworkUtils.getLoginUserId();
            if (promoId == null) {
                LinkedHashSet<Long> revoked = new LinkedHashSet<>(order.getRevokedPromoIds() == null ? List.of() : order.getRevokedPromoIds());
                for (BarOrderDO.AppliedPromo ap : existing) {
                    if (Boolean.TRUE.equals(ap.getAuto())) {
                        revoked.add(ap.getPromoId());
                    }
                }
                List<Long> revList = new ArrayList<>(revoked);
                orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>()
                        .eq(BarOrderDO::getId, order.getId())
                        .set(BarOrderDO::getAutoPromoRevoked, true)
                        .set(BarOrderDO::getRevokedPromoIds, revList.isEmpty() ? null : toJson(revList)));
                order.setAutoPromoRevoked(true);
                order.setRevokedPromoIds(revList.isEmpty() ? null : revList);
                payService.clearPromo(order, myId);
                payService.afterTotalChanged(order);
                return;
            }
            BarOrderDO.AppliedPromo target = existing.stream()
                    .filter(ap -> promoId.equals(ap.getPromoId()))
                    .findFirst().orElse(null);
            if (target == null) {
                return;
            }
            if (!payService.canTouchPromoEntry(target)) {
                throw exception(PROMO_REMOVE_DENIED, staffNameService.getNickname(target.getBy()));
            }
            List<BarOrderDO.AppliedPromo> remain = new ArrayList<>();
            for (BarOrderDO.AppliedPromo ap : existing) {
                if (!promoId.equals(ap.getPromoId())) {
                    remain.add(ap);
                }
            }
            if (Boolean.TRUE.equals(target.getAuto())) {
                LinkedHashSet<Long> revoked = new LinkedHashSet<>(order.getRevokedPromoIds() == null ? List.of() : order.getRevokedPromoIds());
                revoked.add(promoId);
                List<Long> revList = new ArrayList<>(revoked);
                orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>()
                        .eq(BarOrderDO::getId, order.getId())
                        .set(BarOrderDO::getRevokedPromoIds, toJson(revList)));
                order.setRevokedPromoIds(revList);
            }
            String before = joinedEntryNames(existing);
            if (remain.isEmpty()) {
                clearAppliedFieldsOnly(order);
            } else {
                OrderCtx ctx = load(order);
                // 必须先清零内存明细再写，防同额跳过失步
                StackedDeal stacked = computeStacked(ctx, remain, null);
                writeAppliedList(ctx, remain, stacked);
            }
            discountLogService.log(order.getId(), ACTION_PROMO_REMOVE, before, joinedEntryNames(remain), myId);
            payService.afterTotalChanged(order);
        });
    }

    private void clearAppliedFieldsOnly(BarOrderDO order) {
        orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>()
                .eq(BarOrderDO::getId, order.getId())
                .set(BarOrderDO::getPromoId, null)
                .set(BarOrderDO::getPromoName, null)
                .set(BarOrderDO::getPromoRule, null)
                .set(BarOrderDO::getAppliedPromos, null)
                .set(BarOrderDO::getPromoBy, null)
                .set(BarOrderDO::getPromoOff, 0));
        itemMapper.update(null, new LambdaUpdateWrapper<BarOrderItemDO>()
                .eq(BarOrderItemDO::getOrderId, order.getId())
                .ne(BarOrderItemDO::getPromoOff, 0)
                .set(BarOrderItemDO::getPromoOff, 0));
        order.setPromoId(null);
        order.setPromoName(null);
        order.setPromoRule(null);
        order.setAppliedPromos(null);
        order.setPromoBy(null);
        order.setPromoOff(0);
    }

    /**
     * 单上的合计变了（加单、退单、赠送、并台、补单）：逐条按存下的样子重算叠加，只写变了的；
     * 含自动挂载活动且未锁定收款/扫码/反结账时复跑自动活动比优（严格保留手工添加的叠加活动！）。
     */
    @Override
    public void onTotalChanged(BarOrderDO order) {
        List<BarOrderDO.AppliedPromo> existing = effectiveAppliedPromos(order);
        if (existing.isEmpty()) {
            tryAutoApply(order);
            return;
        }
        boolean hasAuto = existing.stream().anyMatch(ap -> Boolean.TRUE.equals(ap.getAuto()));
        boolean allExistingStackable = !Boolean.TRUE.equals(order.getAutoPromoRevoked())
                && existing.stream().allMatch(e -> e.getRule() != null && Boolean.TRUE.equals(e.getRule().getStackWithPromo()));
        if ((hasAuto || allExistingStackable) && !hasManual(order)
                && !BarSettleService.inReopen(order) && normalPaid(order) <= 0 && !hasPending(order.getId())) {
            reconcileBestAutoPromoInTx(order);
            return;
        }
        OrderCtx ctx = load(order);
        List<BarOrderDO.AppliedPromo> resolved = new ArrayList<>();
        Map<Long, PromoRule> fallbackRules = new HashMap<>();
        boolean deletedAny = false;
        for (BarOrderDO.AppliedPromo ap : existing) {
            if (ap.getRule() == null) {
                BarPromoDO promo = promoMapper.selectById(ap.getPromoId());
                if (promo == null || promo.getType() == BarPromoDO.TYPE_GIFT) {
                    deletedAny = true;
                    continue;
                }
                // 严禁把实时活动 positionIds 覆写进老单 promo_rule，仅在本次局部计算临时使用计价规则
                fallbackRules.put(ap.getPromoId(), snapshot(promo));
            }
            resolved.add(ap);
        }
        if (deletedAny && resolved.isEmpty()) {
            payService.clearPromo(order, null);
            return;
        }
        StackedDeal stacked = computeStacked(ctx, resolved, null, fallbackRules);
        writeAppliedList(ctx, resolved, stacked);
        if (deletedAny) {
            discountLogService.log(order.getId(), ACTION_PROMO_GONE, joinedEntryNames(existing), joinedEntryNames(resolved), null);
        }
    }

    public static boolean isAutoApplied(BarOrderDO order) {
        List<BarOrderDO.AppliedPromo> list = effectiveAppliedPromos(order);
        if (list.isEmpty()) {
            return false;
        }
        return list.stream().allMatch(ap -> Boolean.TRUE.equals(ap.getAuto()));
    }

    private boolean matchesAutoChannel(BarPromoDO p, OrderCtx ctx) {
        Set<Long> activeBatchIds = ctx.items.stream()
                .filter(it -> BarOrderItemDO.kindOf(it.getKind()) == BarOrderItemDO.KIND_NORMAL && nz(it.getAmount()) > 0 && it.getBatchId() != null)
                .map(BarOrderItemDO::getBatchId)
                .collect(Collectors.toSet());
        if (activeBatchIds.isEmpty()) {
            return false;
        }
        boolean hasScanBatch = activeBatchIds.stream().map(ctx.batches::get).anyMatch(b -> b != null && Boolean.TRUE.equals(b.getSelfOrder()));
        boolean hasCashierBatch = activeBatchIds.stream().map(ctx.batches::get).anyMatch(b -> b == null || !Boolean.TRUE.equals(b.getSelfOrder()));
        boolean okScan = Boolean.TRUE.equals(p.getAutoApplyScan()) && !Boolean.FALSE.equals(p.getAllowScan()) && hasScanBatch;
        boolean okCashier = Boolean.TRUE.equals(p.getAutoApplyCashier()) && !Boolean.FALSE.equals(p.getAllowCashier()) && hasCashierBatch;
        return okScan || okCashier;
    }

    /**
     * 1.0.13 #1（Helium 闭门会定稿）：活动停用 / 修改 / 删除提交后，按 orderId ASC 逐单独立小事务撤回或重算自动挂载的未结在桌单。
     * 严禁与 bar_promo 放同一大事务（防止单桌锁冲突/扫码中卡死老板紧急停用止损）；跳过已收款/扫码中/反结账/人工点选单。
     */
    private void reconcileAutoOrdersAfterPromoChange(Long promoId) {
        if (promoId == null) {
            return;
        }
        // 查询全部进行中且带优惠的在桌单，在内存中匹配 applied_promos 里的任意自动活动（防止副槽自动活动停用后漏撤）
        List<BarOrderDO> candidates = orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                .eq(BarOrderDO::getStatus, BarOrderDO.STATUS_OPEN)
                .isNotNull(BarOrderDO::getPromoId)
                .orderByAsc(BarOrderDO::getId));
        for (BarOrderDO cand : candidates) {
            if (cand == null || cand.getId() == null) {
                continue;
            }
            boolean hitAuto = effectiveAppliedPromos(cand).stream()
                    .anyMatch(ap -> promoId.equals(ap.getPromoId()) && Boolean.TRUE.equals(ap.getAuto()));
            if (!hitAuto) {
                continue;
            }
            for (int attempt = 1; attempt <= 3; attempt++) {
                try {
                    transactionTemplate.executeWithoutResult(tx -> {
                        BarOrderDO locked = orderMapper.selectOne(new LambdaQueryWrapperX<BarOrderDO>()
                                .eq(BarOrderDO::getId, cand.getId()).last("FOR UPDATE"));
                        if (locked == null || !Integer.valueOf(BarOrderDO.STATUS_OPEN).equals(locked.getStatus())) {
                            return;
                        }
                        boolean stillAuto = effectiveAppliedPromos(locked).stream()
                                .anyMatch(ap -> promoId.equals(ap.getPromoId()) && Boolean.TRUE.equals(ap.getAuto()));
                        if (!stillAuto) {
                            return;
                        }
                        if (BarSettleService.inReopen(locked) || normalPaid(locked) > 0 || hasPending(locked.getId())) {
                            return;
                        }
                        reconcileBestAutoPromoInTx(locked);
                        payService.afterTotalChanged(locked);
                    });
                    break;
                } catch (org.springframework.dao.PessimisticLockingFailureException lockEx) {
                    if (attempt >= 3) {
                        log.warn("[reconcileAutoOrdersAfterPromoChange] 锁冲突重试耗尽 promoId={} orderId={} err={}",
                                promoId, cand.getId(), lockEx.getMessage());
                    }
                } catch (RuntimeException ex) {
                    log.warn("[reconcileAutoOrdersAfterPromoChange] 单桌重算跳过 promoId={} orderId={} err={}",
                            promoId, cand.getId(), ex.getMessage());
                    break;
                }
            }
        }
    }

    /** Carbon P0-2：会员等级关联的活动折扣被改价或停用后，按 orderId ASC 独立小事务重算在桌未收款且已预绑会员卡的订单，防旧方案额残留 */
    private void reconcileMemberPriceOrdersAfterPromoChange(Long promoId) {
        if (promoId == null) {
            return;
        }
        List<BarOrderDO> candidates = orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                .eq(BarOrderDO::getStatus, BarOrderDO.STATUS_OPEN)
                .isNotNull(BarOrderDO::getMemberPriceCardId)
                .orderByAsc(BarOrderDO::getId));
        for (BarOrderDO cand : candidates) {
            if (cand == null || cand.getId() == null) {
                continue;
            }
            for (int attempt = 1; attempt <= 3; attempt++) {
                try {
                    transactionTemplate.executeWithoutResult(tx -> {
                        BarOrderDO locked = orderMapper.selectOne(new LambdaQueryWrapperX<BarOrderDO>()
                                .eq(BarOrderDO::getId, cand.getId()).last("FOR UPDATE"));
                        if (locked == null || !Integer.valueOf(BarOrderDO.STATUS_OPEN).equals(locked.getStatus())
                                || locked.getMemberPriceCardId() == null) {
                            return;
                        }
                        if (BarSettleService.inReopen(locked) || normalPaid(locked) > 0 || hasPending(locked.getId())) {
                            return;
                        }
                        payService.afterTotalChanged(locked);
                    });
                    break;
                } catch (org.springframework.dao.PessimisticLockingFailureException lockEx) {
                    if (attempt >= 3) {
                        log.warn("[reconcileMemberPriceOrdersAfterPromoChange] 锁冲突重试耗尽 promoId={} orderId={}",
                                promoId, cand.getId());
                    }
                } catch (RuntimeException ex) {
                    log.warn("[reconcileMemberPriceOrdersAfterPromoChange] 单桌重算跳过 promoId={} orderId={} err={}",
                            promoId, cand.getId(), ex.getMessage());
                    break;
                }
            }
        }
    }

    /** 1.0.13-rc2 P2-1 + v1.1.2 #3：复跑全部生效自动活动比优（保留手工叠加活动，尊重单条 revokedPromoIds 黑名单） */
    private void reconcileBestAutoPromoInTx(BarOrderDO order) {
        if (order == null || !Integer.valueOf(BarOrderDO.STATUS_OPEN).equals(order.getStatus())) {
            return;
        }
        if (hasManual(order) || normalPaid(order) > 0 || BarSettleService.inReopen(order) || hasPending(order.getId())) {
            return;
        }
        List<BarOrderDO.AppliedPromo> manualEntries = effectiveAppliedPromos(order).stream()
                .filter(ap -> !Boolean.TRUE.equals(ap.getAuto()))
                .toList();
        if (Boolean.TRUE.equals(order.getAutoPromoRevoked()) || !moduleService.isOn(cn.iocoder.yudao.module.bar.enums.BarModules.PROMO)) {
            if (manualEntries.isEmpty()) {
                if (!effectiveAppliedPromos(order).isEmpty()) {
                    payService.clearPromo(order, null);
                }
            } else {
                OrderCtx ctx = load(order);
                writeAppliedList(ctx, manualEntries, computeStacked(ctx, manualEntries, null));
            }
            return;
        }
        List<BarPromoDO> autos = promoMapper.selectList(new LambdaQueryWrapperX<BarPromoDO>()
                .eq(BarPromoDO::getEnabled, true)
                .eq(BarPromoDO::getType, BarPromoDO.TYPE_DISCOUNT)
                .and(w -> w.eq(BarPromoDO::getAutoApplyCashier, true).or().eq(BarPromoDO::getAutoApplyScan, true))
                .orderByAsc(BarPromoDO::getId)
                .last("FOR SHARE"));
        OrderCtx ctx = load(order);
        Map<Long, BarPromoDO> promoMap = ctx.promoGifts().isEmpty() ? Map.of() : lockGiftPromosForShare(ctx.promoGifts());
        boolean giftsOk = ctx.promoGifts().isEmpty() || allGiftsAllowStack(ctx.promoGifts(), promoMap);
        if (!giftsOk || autos.isEmpty()) {
            if (manualEntries.isEmpty()) {
                if (!effectiveAppliedPromos(order).isEmpty()) {
                    payService.clearPromo(order, null);
                }
            } else {
                writeAppliedList(ctx, manualEntries, computeStacked(ctx, manualEntries, null));
            }
            return;
        }
        Set<Long> manualIds = manualEntries.stream().map(BarOrderDO.AppliedPromo::getPromoId).collect(Collectors.toSet());
        int baseOff = manualEntries.isEmpty() ? 0 : computeStacked(ctx, manualEntries, null).totalOff;
        BarPromoDO bestPromo = null;
        PromoRule bestRule = null;
        StackedDeal bestStacked = null;
        int bestGain = 0;
        for (BarPromoDO p : autos) {
            if (manualIds.contains(p.getId()) || isRevokedPromo(order, p.getId())) {
                continue;
            }
            if (!ctx.promoGifts().isEmpty() && !Boolean.TRUE.equals(p.getStackWithPromo())) {
                continue;
            }
            if (!manualEntries.isEmpty() && !canStackWithExisting(manualEntries, p)) {
                continue;
            }
            if (!matchesAutoChannel(p, ctx)) {
                continue;
            }
            PromoRule r = snapshot(p);
            r.setAuto(true);
            BarOrderDO.AppliedPromo cand = new BarOrderDO.AppliedPromo();
            cand.setPromoId(p.getId());
            cand.setName(p.getName());
            cand.setRule(r);
            cand.setAuto(true);
            cand.setSeq(manualEntries.stream().mapToInt(e -> e.getSeq() == null ? 0 : e.getSeq()).max().orElse(0) + 1);
            List<BarOrderDO.AppliedPromo> tryList = new ArrayList<>(manualEntries);
            tryList.add(cand);
            StackedDeal st = computeStacked(ctx, tryList, null);
            int gain = st.totalOff - baseOff;
            if (st.perPromoReason.get(p.getId()) == null && gain > 0 && gain > bestGain) {
                bestPromo = p;
                bestRule = r;
                bestStacked = st;
                bestGain = gain;
            }
        }
        List<BarOrderDO.AppliedPromo> finalList = new ArrayList<>(manualEntries);
        if (bestPromo != null && bestRule != null && bestStacked != null) {
            BarOrderDO.AppliedPromo chosen = new BarOrderDO.AppliedPromo();
            chosen.setPromoId(bestPromo.getId());
            chosen.setName(bestPromo.getName());
            chosen.setRule(bestRule);
            chosen.setBy(null);
            chosen.setAuto(true);
            chosen.setSeq(manualEntries.stream().mapToInt(e -> e.getSeq() == null ? 0 : e.getSeq()).max().orElse(0) + 1);
            finalList.add(chosen);
        }
        if (finalList.isEmpty()) {
            if (!effectiveAppliedPromos(order).isEmpty()) {
                payService.clearPromo(order, null);
            }
            return;
        }
        StackedDeal finalDeal = bestStacked != null ? bestStacked : computeStacked(ctx, finalList, null);
        // 同步清空内存明细 promo_off 防同额跳过
        ctx.items.forEach(it -> it.setPromoOff(0));
        itemMapper.update(null, new LambdaUpdateWrapper<BarOrderItemDO>()
                .eq(BarOrderItemDO::getOrderId, order.getId())
                .ne(BarOrderItemDO::getPromoOff, 0)
                .set(BarOrderItemDO::getPromoOff, 0));
        writeAppliedList(ctx, finalList, finalDeal);
    }

    /** Carbon P1-3 + 1.0.13 #1 + v1.1.2 #3：自动挂载最优「自动参与」折扣（尊重 revokedPromoIds 黑名单） */
    private void tryAutoApply(BarOrderDO order) {
        if (order == null || !Integer.valueOf(BarOrderDO.STATUS_OPEN).equals(order.getStatus())) {
            return;
        }
        if (Boolean.TRUE.equals(order.getAutoPromoRevoked())
                || hasManual(order) || normalPaid(order) > 0 || BarSettleService.inReopen(order) || hasPending(order.getId())
                || !moduleService.isOn(cn.iocoder.yudao.module.bar.enums.BarModules.PROMO)) {
            return;
        }
        List<BarPromoDO> autos = promoMapper.selectList(new LambdaQueryWrapperX<BarPromoDO>()
                .eq(BarPromoDO::getEnabled, true)
                .eq(BarPromoDO::getType, BarPromoDO.TYPE_DISCOUNT)
                .and(w -> w.eq(BarPromoDO::getAutoApplyCashier, true).or().eq(BarPromoDO::getAutoApplyScan, true))
                .orderByAsc(BarPromoDO::getId));
        if (autos.isEmpty()) {
            return;
        }
        OrderCtx ctx = load(order);
        if (!ctx.promoGifts().isEmpty()) {
            Map<Long, BarPromoDO> promoMap = lockGiftPromosForShare(ctx.promoGifts());
            if (!allGiftsAllowStack(ctx.promoGifts(), promoMap)) {
                return;
            }
        }
        Set<Long> activeBatchIds = ctx.items.stream()
                .filter(it -> BarOrderItemDO.kindOf(it.getKind()) == BarOrderItemDO.KIND_NORMAL && nz(it.getAmount()) > 0 && it.getBatchId() != null)
                .map(BarOrderItemDO::getBatchId)
                .collect(Collectors.toSet());
        if (activeBatchIds.isEmpty()) {
            return;
        }
        boolean hasScanBatch = activeBatchIds.stream().map(ctx.batches::get).anyMatch(b -> b != null && Boolean.TRUE.equals(b.getSelfOrder()));
        boolean hasCashierBatch = activeBatchIds.stream().map(ctx.batches::get).anyMatch(b -> b == null || !Boolean.TRUE.equals(b.getSelfOrder()));
        BarPromoDO bestPromo = null;
        PromoRule bestRule = null;
        Deal bestDeal = null;
        for (BarPromoDO p : autos) {
            if (isRevokedPromo(order, p.getId())) {
                continue;
            }
            if (!ctx.promoGifts().isEmpty() && !Boolean.TRUE.equals(p.getStackWithPromo())) {
                continue;
            }
            boolean okScan = Boolean.TRUE.equals(p.getAutoApplyScan()) && !Boolean.FALSE.equals(p.getAllowScan()) && hasScanBatch;
            boolean okCashier = Boolean.TRUE.equals(p.getAutoApplyCashier()) && !Boolean.FALSE.equals(p.getAllowCashier()) && hasCashierBatch;
            if (!okScan && !okCashier) {
                continue;
            }
            PromoRule r = snapshot(p);
            r.setAuto(true);
            Deal d = compute(ctx, r, true);
            if (d.reason == null && d.off > 0 && (bestDeal == null || d.off > bestDeal.off)) {
                bestPromo = p;
                bestRule = r;
                bestDeal = d;
            }
        }
        if (bestPromo != null && bestRule != null && bestDeal != null) {
            BarPromoDO fresh = promoMapper.selectOne(new LambdaQueryWrapperX<BarPromoDO>()
                    .eq(BarPromoDO::getId, bestPromo.getId()).last("FOR SHARE"));
            if (fresh == null || !Boolean.TRUE.equals(fresh.getEnabled())
                    || !Objects.equals(fresh.getType(), BarPromoDO.TYPE_DISCOUNT)
                    || !matchesAutoChannel(fresh, ctx)) {
                return;
            }
            PromoRule freshRule = snapshot(fresh);
            freshRule.setAuto(true);
            BarOrderDO.AppliedPromo entry = new BarOrderDO.AppliedPromo();
            entry.setPromoId(fresh.getId());
            entry.setName(fresh.getName());
            entry.setRule(freshRule);
            entry.setBy(null);
            entry.setAuto(true);
            entry.setSeq(1);
            List<BarOrderDO.AppliedPromo> list = List.of(entry);
            StackedDeal st = computeStacked(ctx, list, null);
            if (st.perPromoReason.get(fresh.getId()) == null && st.totalOff > 0) {
                writeAppliedList(ctx, list, st);
            }
        }
    }

    /**
     * 打折、满减还能不能动：正在等客人扫码的不能；单点部分收过钱的不能（跟手动打折一样），反结账中的单例外。
     * 只收了团购套餐券的单照样能动：已收净额减掉套餐券收的，才是单点部分收的（整改 C）。调用前这张单已经锁住
     */
    private void requireDiscountOpen(BarOrderDO order) {
        payService.requireNoPending(order.getId());
        if (!BarSettleService.inReopen(order)
                && (normalPaid(order) > 0 || nz(order.getCreditAmount()) > 0 || payService.hasActiveCredit(order.getId()))) {
            throw exception(PAY_DISCOUNT_LOCKED);
        }
    }

    /** 单点部分收了多少（净）：已收 − 退回去的 − 套餐券收的 */
    private static int normalPaid(BarOrderDO order) {
        return nz(order.getPaidAmount()) - nz(order.getRefundAmount()) - nz(order.getGrouponPaid());
    }

    private static boolean hasManual(BarOrderDO order) {
        return (order.getDiscountRate() != null && order.getDiscountRate() < 100) || nz(order.getReduceAmount()) > 0;
    }

    /** 手动折扣是谁给的，给人看的："店长"，两样是两个人给的写"店长、小周"；老数据没记的写"手动" */
    private String manualGivers(BarOrderDO order) {
        LinkedHashSet<Long> givers = new LinkedHashSet<>();
        if (order.getDiscountRate() != null && order.getDiscountRate() < 100 && order.getRateBy() != null) {
            givers.add(order.getRateBy());
        }
        if (nz(order.getReduceAmount()) > 0 && order.getReduceBy() != null) {
            givers.add(order.getReduceBy());
        }
        String names = givers.stream().map(staffNameService::getNickname).filter(n -> n != null && !n.isEmpty())
                .collect(Collectors.joining("、"));
        return names.isEmpty() ? "手动" : names;
    }

    /** 换完以后的应收：手动折扣清掉、预设优惠让 totalOff，并按行级 memberExclItemIds + candidatePromoItemIds 精准投影 memberPriceOff */
    private int payableAfter(BarOrderDO order, Map<Long, Integer> perItem, int totalOff,
                             Set<Long> memberExclItemIds, Map<Long, List<Long>> candidatePromoItemIds) {
        int projMemberOff = memberPricingService.previewMemberPriceOffWithPromo(
                order.getId(), order.getMemberPriceCardId() != null,
                perItem == null ? Map.of() : perItem, memberExclItemIds, candidatePromoItemIds);
        int base = BarPayService.payable(nz(order.getTotalAmount()), nz(order.getGrouponAmount()), 100, 0,
                totalOff, projMemberOff,
                Boolean.TRUE.equals(order.getWipeZero()), nz(order.getGrouponOff()));
        int setPart = nz(order.getGrouponAmount());
        int voucherOff = Math.min(Math.max(0, base - setPart), Math.max(0, nz(order.getVoucherDiscountAmount())));
        return Math.max(setPart, base - voucherOff) + minSpendService.of(order);
    }

    /** 把叠加活动列表写回订单（主槽 promoId/promoName/promoRule/promoBy/promoOff 同步取最大让利项与合计），并精确更新每样酒 promo_off */
    private void writeAppliedList(OrderCtx ctx, List<BarOrderDO.AppliedPromo> list, StackedDeal stacked) {
        BarOrderDO order = ctx.order;
        List<BarOrderDO.AppliedPromo> persisted = new ArrayList<>();
        for (BarOrderDO.AppliedPromo ap : list) {
            ap.setOff(stacked.perPromoOff.getOrDefault(ap.getPromoId(), 0));
            ap.setItemIds(stacked.perPromoItemIds.getOrDefault(ap.getPromoId(), List.of()));
            persisted.add(ap);
        }
        // 主槽兼容字段：挑让利最大的一条（平手按 seq 最小），promoOff 始终等于所有叠加活动让利合计
        BarOrderDO.AppliedPromo primary = persisted.stream()
                .max(Comparator.comparingInt((BarOrderDO.AppliedPromo a) -> nz(a.getOff()))
                        .thenComparingInt(a -> -(a.getSeq() == null ? 0 : a.getSeq())))
                .orElse(null);
        Long pId = primary == null ? null : primary.getPromoId();
        String pName = primary == null ? null : primary.getName();
        PromoRule pRule = primary == null ? null : primary.getRule();
        Long pBy = primary == null ? null : primary.getBy();
        int totalOff = stacked.totalOff;
        orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>().eq(BarOrderDO::getId, order.getId())
                .set(BarOrderDO::getPromoId, pId)
                .set(BarOrderDO::getPromoName, pName)
                .set(BarOrderDO::getPromoRule, pRule == null ? null : JsonUtils.toJsonString(pRule))
                .set(BarOrderDO::getAppliedPromos, persisted.isEmpty() ? null : JsonUtils.toJsonString(persisted))
                .set(BarOrderDO::getPromoBy, pBy)
                .set(BarOrderDO::getPromoOff, totalOff));
        order.setPromoId(pId);
        order.setPromoName(pName);
        order.setPromoRule(pRule);
        order.setAppliedPromos(persisted.isEmpty() ? null : persisted);
        order.setPromoBy(pBy);
        order.setPromoOff(totalOff);
        writeItems(ctx, stacked.totalPerItem);
    }

    /** 每样酒让多少写到明细上：不在 perItem 里的是 0。只更新变了的那几行 */
    private void writeItems(OrderCtx ctx, Map<Long, Integer> perItem) {
        for (BarOrderItemDO item : ctx.items) {
            int want = perItem.getOrDefault(item.getId(), 0);
            if (nz(item.getPromoOff()) == want) {
                continue;
            }
            itemMapper.update(null, new LambdaUpdateWrapper<BarOrderItemDO>().eq(BarOrderItemDO::getId, item.getId())
                    .set(BarOrderItemDO::getPromoOff, want));
            item.setPromoOff(want);
        }
    }

    // ========== 算 ==========

    /**
     * 一条打折、满减用在这张单上，每样酒让多少（类开头第二部分）。strict：点"用"的那一刻，满减要够门槛才算数（不够写差多少）；
     * 重算时不 strict，满减照封顶算。reason：用不了的原因，重算时是"让 0 元、满减不够门槛"的说明
     */
    /**
     * v1.1.2 #3 多活动顺序递减折上折引擎（严格整数分、团购 kind!=0 永不参与折扣、防负应收）：
     * 计算序：指定分类/酒款打折 → 整单打折 → 指定分类/酒款满减 → 整单满减；同档按 seq ASC, promoId ASC。
     * 数学恒等式：totalOff == Σ perPromoOff == Σ totalPerItem，且 ∀ 单点明细 totalPerItem[i] <= item.amount。
     */
    /** 只读模拟：剔除 excludeItemIds 后（如未呼先付批次），按多活动叠加顺序重算总活动让利（不改库） */
    public int computePromoOffOnItems(BarOrderDO order, Collection<Long> excludeItemIds) {
        if (order == null) {
            return 0;
        }
        List<BarOrderDO.AppliedPromo> existing = effectiveAppliedPromos(order);
        if (existing.isEmpty()) {
            return 0;
        }
        OrderCtx full = load(order);
        Set<Long> excluded = excludeItemIds == null ? Set.of() : new HashSet<>(excludeItemIds);
        List<BarOrderItemDO> keptItems = full.items.stream()
                .filter(it -> !excluded.contains(it.getId()))
                .toList();
        OrderCtx simCtx = new OrderCtx(order, keptItems, full.batches);
        Map<Long, PromoRule> fallback = new HashMap<>();
        for (BarOrderDO.AppliedPromo ap : existing) {
            if (ap.getRule() == null && ap.getPromoId() != null) {
                BarPromoDO p = promoMapper.selectById(ap.getPromoId());
                if (p != null && p.getType() != BarPromoDO.TYPE_GIFT) {
                    fallback.put(ap.getPromoId(), snapshot(p));
                }
            }
        }
        return computeStacked(simCtx, existing, null, fallback).totalOff;
    }

    private StackedDeal computeStacked(OrderCtx ctx, List<BarOrderDO.AppliedPromo> entries, Long strictPromoId) {
        return computeStacked(ctx, entries, strictPromoId, Map.of());
    }

    private StackedDeal computeStacked(OrderCtx ctx, List<BarOrderDO.AppliedPromo> entries, Long strictPromoId, Map<Long, PromoRule> fallbackRules) {
        StackedDeal res = new StackedDeal();
        Map<Long, Integer> remaining = new LinkedHashMap<>();
        for (BarOrderItemDO item : ctx.items) {
            if (BarOrderItemDO.kindOf(item.getKind()) == BarOrderItemDO.KIND_NORMAL && nz(item.getAmount()) > 0) {
                remaining.put(item.getId(), nz(item.getAmount()));
            }
        }
        for (BarOrderDO.AppliedPromo ap : sortForCompute(entries)) {
            PromoRule rule = ap.getRule() != null ? ap.getRule() : fallbackRules.get(ap.getPromoId());
            if (rule == null) {
                res.perPromoOff.put(ap.getPromoId(), 0);
                continue;
            }
            Deal d = computeOnRemaining(ctx, rule, remaining, Objects.equals(ap.getPromoId(), strictPromoId));
            res.perPromoOff.put(ap.getPromoId(), d.off);
            if (d.reason != null) {
                res.perPromoReason.put(ap.getPromoId(), d.reason);
                if (Objects.equals(ap.getPromoId(), strictPromoId)) {
                    res.strictError = d.reason;
                }
            }
            res.totalOff += d.off;
            List<Long> hitItemIds = new ArrayList<>();
            boolean stackMember = Boolean.TRUE.equals(rule.getStackWithMember());
            d.perItem.forEach((itemId, share) -> {
                if (share != null && share > 0) {
                    hitItemIds.add(itemId);
                    if (!stackMember) {
                        res.memberExclItemIds.add(itemId);
                    }
                }
                res.totalPerItem.merge(itemId, share, Integer::sum);
                remaining.computeIfPresent(itemId, (k, v) -> Math.max(0, v - share));
            });
            res.perPromoItemIds.put(ap.getPromoId(), hitItemIds);
        }
        return res;
    }

    private Deal computeOnRemaining(OrderCtx ctx, PromoRule rule, Map<Long, Integer> remaining, boolean strict) {
        Deal deal = new Deal();
        Set<Long> categories = new HashSet<>();
        Set<Long> products = new HashSet<>();
        if (rule.getScope() != null) {
            for (ScopeItem s : rule.getScope()) {
                if (s.getId() != null) {
                    (isCategory(s) ? categories : products).add(s.getId());
                }
            }
        }
        boolean scoped = !categories.isEmpty() || !products.isEmpty();
        Map<Long, Integer> weights = new LinkedHashMap<>();
        long e = 0;
        for (BarOrderItemDO item : ctx.items) {
            if (BarOrderItemDO.kindOf(item.getKind()) != BarOrderItemDO.KIND_NORMAL) {
                continue;
            }
            int avail = remaining.getOrDefault(item.getId(), 0);
            if (avail <= 0) {
                continue;
            }
            if (scoped && !products.contains(item.getProductId())
                    && (categories.isEmpty() || !categories.contains(ctx.categoryOf(item.getProductId())))) {
                continue;
            }
            BarOrderBatchDO batch = ctx.batches.get(item.getBatchId());
            boolean isScanBatch = batch != null && Boolean.TRUE.equals(batch.getSelfOrder());
            if (isScanBatch && Boolean.FALSE.equals(rule.getAllowScan())) {
                continue;
            }
            if (!isScanBatch && Boolean.FALSE.equals(rule.getAllowCashier())) {
                continue;
            }
            if (Boolean.TRUE.equals(rule.getAuto())) {
                if (isScanBatch && Boolean.FALSE.equals(rule.getAutoApplyScan())) {
                    continue;
                }
                if (!isScanBatch && Boolean.FALSE.equals(rule.getAutoApplyCashier())) {
                    continue;
                }
            }
            if (!inTime(rule, bizDateOf(batch), timeOf(batch))) {
                continue;
            }
            weights.put(item.getId(), avail);
            e += avail;
        }
        deal.eligible = Math.toIntExact(e);
        if (e == 0) {
            deal.reason = noneText(ctx, rule);
            return deal;
        }
        if (Objects.equals(rule.getType(), BarPromoDO.TYPE_DISCOUNT)) {
            deal.off = deal.eligible - BarGrouponMath.afterRate(deal.eligible, rule.getRate() == null ? 100 : rule.getRate());
        } else {
            int threshold = nz(rule.getThreshold());
            if (deal.eligible < threshold) {
                boolean setOnly = ctx.order.getGrouponAmount() != null && ctx.order.getGrouponAmount() > 0 && !scoped;
                deal.reason = (setOnly ? "单点还差 ¥" : "还差 ¥") + yuan(threshold - deal.eligible) + " 才满 " + yuan(threshold);
                if (strict) {
                    return deal;
                }
            }
            deal.off = thresholdOff(deal.eligible, threshold, nz(rule.getReduce()));
        }
        if (deal.off > 0) {
            deal.perItem.putAll(BarShareService.allocate(deal.off, weights));
        }
        return deal;
    }

    private Deal compute(OrderCtx ctx, PromoRule rule, boolean strict) {
        Map<Long, Integer> remaining = new LinkedHashMap<>();
        for (BarOrderItemDO item : ctx.items) {
            if (BarOrderItemDO.kindOf(item.getKind()) == BarOrderItemDO.KIND_NORMAL && nz(item.getAmount()) > 0) {
                remaining.put(item.getId(), nz(item.getAmount()));
            }
        }
        return computeOnRemaining(ctx, rule, remaining, strict);
    }

    /** 一样能用的酒都没有时的原因："没有 19:00–21:00 点的招牌""没有招牌""团购套餐不参加优惠" */
    private static String noneText(OrderCtx ctx, PromoRule rule) {
        String time = timePhrase(rule.getDays(), rule.getStartTime(), rule.getEndTime());
        String what = namesText(rule.getScope());
        if (time.isEmpty() && what.isEmpty()) {
            return nz(ctx.order.getGrouponAmount()) > 0 ? "团购套餐不参加优惠" : "没有要收钱的酒";
        }
        return withSpace("没有", time + (what.isEmpty() ? "酒" : what));
    }

    /** 时段写成"……点的"："19:00–21:00 点的""周五 22:00–02:00 点的""周五、周六点的"；不限是空 */
    private static String timePhrase(String days, String startTime, String endTime) {
        String text = timeText(days, startTime, endTime);
        if ("不限".equals(text)) {
            return "";
        }
        if (text.startsWith("每天 ")) {
            text = text.substring(3);
        }
        return text + (startTime == null ? "" : " ") + "点的";
    }

    /** 范围的名字：最多写三个，多了写"等" */
    private static String namesText(List<ScopeItem> scope) {
        if (scope == null || scope.isEmpty()) {
            return "";
        }
        String names = scope.stream().limit(REASON_NAMES).map(ScopeItem::getName).collect(Collectors.joining("、"));
        return scope.size() > REASON_NAMES ? names + "等" : names;
    }

    /** 送一杯：挑这款酒里还在收钱、在时段里的单点那几行，送单价最低的一杯；一样便宜的送最后点的那杯（编号大的） */
    private GiftPick pickGift(OrderCtx ctx, BarPromoDO promo) {
        BarProductDO product = promo.getGiftProductId() == null ? null : productMapper.selectById(promo.getGiftProductId());
        if (product == null) {
            return new GiftPick(null, PROMO_GIFT_PRODUCT_GONE.getMsg(), true);
        }
        String name = promo.getGiftProductName() != null ? promo.getGiftProductName() : product.getName();
        List<BarOrderItemDO> same = ctx.items.stream()
                .filter(i -> BarOrderItemDO.kindOf(i.getKind()) == BarOrderItemDO.KIND_NORMAL && product.getId().equals(i.getProductId()))
                .toList();
        if (same.isEmpty()) {
            return new GiftPick(null, "单上没有" + name, false);
        }
        BarOrderItemDO best = null;
        for (BarOrderItemDO item : same) {
            if (item.getQuantity() - nz(item.getVoidQuantity()) - nz(item.getGiftQuantity()) <= 0) {
                continue;
            }
            BarOrderBatchDO batch = ctx.batches.get(item.getBatchId());
            if (!inTime(snapshot(promo), bizDateOf(batch), timeOf(batch))) {
                continue;
            }
            if (best == null || nz(item.getUnitPrice()) < nz(best.getUnitPrice())
                    || (nz(item.getUnitPrice()) == nz(best.getUnitPrice()) && item.getId() > best.getId())) {
                best = item;
            }
        }
        if (best == null) {
            String time = timePhrase(promo.getDays(), promo.getStartTime(), promo.getEndTime());
            return new GiftPick(null, time.isEmpty() ? "没有要收钱的" + name : withSpace("没有", time + name), false);
        }
        return new GiftPick(best, null, false);
    }

    /** 那一轮的营业日；老数据没记的按下单时间往前推 6 小时 */
    private static LocalDate bizDateOf(BarOrderBatchDO batch) {
        if (batch != null && batch.getBizDate() != null) {
            return batch.getBizDate();
        }
        return BarBizDayService.naturalDate(batch != null && batch.getOrderedAt() != null ? batch.getOrderedAt() : LocalDateTime.now());
    }

    /** 那一轮下单的钟点 */
    private static LocalTime timeOf(BarOrderBatchDO batch) {
        return batch != null && batch.getOrderedAt() != null ? batch.getOrderedAt().toLocalTime() : LocalTime.now();
    }

    /** 读一张单算优惠要用的：明细（含三种）、每一轮；酒款现在的分类、按优惠送的记录用到时才查 */
    private OrderCtx load(BarOrderDO order) {
        List<BarOrderItemDO> items = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                .eq(BarOrderItemDO::getOrderId, order.getId()).orderByAsc(BarOrderItemDO::getId));
        Set<Long> batchIds = items.stream().map(BarOrderItemDO::getBatchId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, BarOrderBatchDO> batches = batchIds.isEmpty() ? Map.of() : batchMapper.selectList(
                new LambdaQueryWrapperX<BarOrderBatchDO>().in(BarOrderBatchDO::getId, batchIds)).stream()
                .collect(Collectors.toMap(BarOrderBatchDO::getId, b -> b, (a, b) -> a));
        return new OrderCtx(order, items, batches);
    }

    /** 按优惠送的那条赠送记录当时叫什么（老记录没记的，查现在的优惠；删了写"送酒"） */
    private String giftName(BarOrderAdjustDO gift) {
        if (gift.getPromoName() != null && !gift.getPromoName().isBlank()) {
            return gift.getPromoName();
        }
        BarPromoDO promo = gift.getPromoId() == null ? null : promoMapper.selectById(gift.getPromoId());
        return promo != null ? promo.getName() : "送酒";
    }

    // ========== 结账页能选的 ==========

    /**
     * 结账页能选的优惠，按编号排。orderId 是空：这个人的岗位能用的、启用着的（店主都能用），没有状态。
     * 带 orderId：再加上这张单正在用的打折满减、用过的送酒（不管他能不能用、这条停没停、删没删），每条带上在这张单上的样子：
     * - on 用着：名字、方式、范围、时段都按单上存的样子写；off 是现在让的，让 0 元、满减不够门槛时 hint 写为什么；canTouch 是他能不能取消、换掉
     * - gifted 已送：off 是送出去的（扣掉送了又退的）
     * - ok 能用：off 是用上会让多少（送酒是那一杯的价钱）
     * - no 不能用：hint 写原因（差多少、时段里没酒、收过钱了、在等扫码……）
     * - blocked 已经用了别的：只在送酒和打折满减互斥时，hint 写"已用「熟客 9 折」"
     * 只读，不锁单；真用的时候以锁单之后的判断为准
     */
    public List<Offer> usableFor(BarPermService.Perms me, Long orderId) {
        List<BarPromoDO> all = getList();
        if (orderId == null) {
            return all.stream().filter(p -> Boolean.TRUE.equals(p.getEnabled()) && permService.canUsePromo(me, p))
                    .map(Offer::new).toList();
        }
        BarOrderDO order = orderMapper.selectById(orderId);
        if (order == null) {
            throw exception(ORDER_NOT_EXISTS);
        }
        OrderCtx ctx = load(order);
        Map<Long, BarPromoDO> byId = all.stream().collect(Collectors.toMap(BarPromoDO::getId, p -> p, (a, b) -> a));
        Map<Long, List<BarOrderAdjustDO>> giftsByPromo = ctx.promoGifts().stream()
                .collect(Collectors.groupingBy(BarOrderAdjustDO::getPromoId, LinkedHashMap::new, Collectors.toList()));
        BarOrderAdjustDO firstGift = ctx.promoGifts().isEmpty() ? null : ctx.promoGifts().get(0);
        List<BarOrderDO.AppliedPromo> existing = effectiveAppliedPromos(order);
        Map<Long, BarOrderDO.AppliedPromo> existingById = existing.stream()
                .collect(Collectors.toMap(BarOrderDO.AppliedPromo::getPromoId, a -> a, (a, b) -> a, LinkedHashMap::new));
        TreeMap<Long, Offer> shown = new TreeMap<>();
        for (BarPromoDO p : all) {
            if (Boolean.TRUE.equals(p.getEnabled()) && permService.canUsePromo(me, p)) {
                shown.put(p.getId(), new Offer(p));
            }
        }
        for (BarOrderDO.AppliedPromo ap : existing) {
            BarPromoDO view = appliedEntryView(ap, byId.get(ap.getPromoId()));
            if (view != null) {
                shown.put(ap.getPromoId(), new Offer(view));
            }
        }
        for (Map.Entry<Long, List<BarOrderAdjustDO>> e : giftsByPromo.entrySet()) {
            if (!shown.containsKey(e.getKey())) {
                BarPromoDO p = byId.get(e.getKey());
                shown.put(e.getKey(), new Offer(p != null ? p : giftView(ctx, e.getValue().get(0))));
            }
        }

        StackedDeal curStacked = existing.isEmpty() ? new StackedDeal() : computeStacked(ctx, existing, null);
        boolean hasMemberCard = order.getMemberPriceCardId() != null;
        int curMemberOff = hasMemberCard
                ? memberPricingService.previewMemberPriceOffWithPromo(orderId, true, curStacked.totalPerItem, curStacked.memberExclItemIds)
                : 0;
        boolean open = Integer.valueOf(BarOrderDO.STATUS_OPEN).equals(order.getStatus());
        String giftLock = !open ? ORDER_NOT_OPEN.getMsg() : hasPending(orderId) ? PENDING_HINT : null;
        String discountLock = giftLock != null ? giftLock
                : !BarSettleService.inReopen(order) && normalPaid(order) > 0 ? PAY_DISCOUNT_LOCKED.getMsg() : null;
        boolean giftsAllowStack = ctx.promoGifts().isEmpty() || allGiftsAllowStack(ctx.promoGifts(), byId);
        for (Offer o : shown.values()) {
            BarPromoDO p = o.getPromo();
            BarOrderDO.AppliedPromo active = existingById.get(p.getId());
            if (active != null) {
                o.setState(STATE_ON);
                o.setOff(active.getRule() == null ? nz(active.getOff()) : curStacked.perPromoOff.getOrDefault(p.getId(), nz(active.getOff())));
                o.setHint(curStacked.perPromoReason.get(p.getId()));
                o.setCanTouch(payService.canTouchPromoEntry(active));
                o.setAuto(Boolean.TRUE.equals(active.getAuto()));
            } else if (giftsByPromo.containsKey(p.getId())) {
                o.setState(STATE_GIFTED);
                o.setOff(netGift(giftsByPromo.get(p.getId())));
            } else if (p.getType() == BarPromoDO.TYPE_GIFT) {
                boolean canStackGiftWithExisting = existing.isEmpty() || canStackWithExisting(existing, p);
                boolean canStackGiftWithGifts = firstGift == null || (Boolean.TRUE.equals(p.getStackWithPromo()) && giftsAllowStack);
                if (!canStackGiftWithExisting) {
                    o.block(joinedEntryNames(existing));
                } else if (!canStackGiftWithGifts) {
                    o.block(giftName(firstGift));
                } else if (giftLock != null) {
                    o.no(giftLock);
                } else {
                    GiftPick pick = pickGift(ctx, p);
                    if (pick.item() == null) {
                        o.no(pick.reason());
                    } else {
                        o.setState(STATE_OK);
                        o.setOff(nz(pick.item().getUnitPrice()));
                        o.setStackAction(existing.isEmpty() && firstGift == null ? "apply" : "stack");
                    }
                }
            } else if (firstGift != null && (!Boolean.TRUE.equals(p.getStackWithPromo()) || !giftsAllowStack)) {
                o.block(giftName(firstGift));
            } else if (discountLock != null) {
                o.no(discountLock);
            } else if (Boolean.FALSE.equals(p.getAllowCashier())) {
                o.no("仅限扫码点单使用");
            } else if (!existing.isEmpty() && canStackWithExisting(existing, p)) {
                PromoRule candRule = snapshot(p);
                candRule.setAuto(false);
                BarOrderDO.AppliedPromo cand = new BarOrderDO.AppliedPromo();
                cand.setPromoId(p.getId());
                cand.setName(p.getName());
                cand.setRule(candRule);
                cand.setAuto(false);
                cand.setSeq(existing.stream().mapToInt(e -> e.getSeq() == null ? 0 : e.getSeq()).max().orElse(0) + 1);
                List<BarOrderDO.AppliedPromo> tryList = new ArrayList<>(existing);
                tryList.add(cand);
                StackedDeal tryStacked = computeStacked(ctx, tryList, p.getId());
                if (tryStacked.strictError != null) {
                    o.no(tryStacked.strictError);
                } else {
                    int tryMemberOff = hasMemberCard
                            ? memberPricingService.previewMemberPriceOffWithPromo(
                                    orderId, true, tryStacked.totalPerItem, tryStacked.memberExclItemIds, tryStacked.perPromoItemIds)
                            : 0;
                    int netGain = (tryStacked.totalOff + tryMemberOff) - (curStacked.totalOff + curMemberOff);
                    if (hasMemberCard && netGain < 0) {
                        o.no("与已用会员价互斥，叠加需多付 ¥" + yuan(-netGain));
                    } else {
                        o.setState(STATE_OK);
                        o.setOff(Math.max(0, netGain));
                        o.setStackAction("stack");
                    }
                }
            } else {
                Deal deal = compute(ctx, snapshot(p), true);
                if (deal.reason != null) {
                    o.no(deal.reason);
                } else {
                    o.setState(STATE_OK);
                    o.setOff(deal.off);
                    o.setStackAction(existing.isEmpty() ? "apply" : "replace");
                }
            }
        }
        return new ArrayList<>(shown.values());
    }

    private static BarPromoDO appliedEntryView(BarOrderDO.AppliedPromo ap, BarPromoDO current) {
        PromoRule rule = ap.getRule();
        if (rule == null) {
            return current;
        }
        BarPromoDO view = new BarPromoDO();
        view.setId(ap.getPromoId());
        view.setName(ap.getName());
        view.setType(rule.getType());
        view.setRate(rule.getRate());
        view.setScope(rule.getScope());
        view.setThreshold(rule.getThreshold());
        view.setReduce(rule.getReduce());
        view.setDays(rule.getDays());
        view.setStartTime(rule.getStartTime());
        view.setEndTime(rule.getEndTime());
        view.setValidStartDate(rule.getValidStartDate());
        view.setValidEndDate(rule.getValidEndDate());
        view.setStackWithMember(rule.getStackWithMember());
        view.setStackWithPromo(rule.getStackWithPromo());
        view.setPositionIds(rule.getPositionIds());
        view.setEnabled(current != null && Boolean.TRUE.equals(current.getEnabled()));
        return view;
    }

    /** 这张单用过、但已经删掉的送酒优惠：按赠送记录写（当时的名字、送的那款酒） */
    private BarPromoDO giftView(OrderCtx ctx, BarOrderAdjustDO gift) {
        BarPromoDO view = new BarPromoDO();
        view.setId(gift.getPromoId());
        view.setName(giftName(gift));
        view.setType(BarPromoDO.TYPE_GIFT);
        BarOrderItemDO item = ctx.items.stream().filter(i -> i.getId().equals(gift.getItemId())).findFirst().orElse(null);
        view.setGiftProductId(item == null ? null : item.getProductId());
        view.setGiftProductName(item != null ? item.getProductName() : gift.getProductName());
        view.setEnabled(false);
        return view;
    }

    /** 有没有一笔扫码在等客人付（跟真用的时候查的是同一处：BarPayService.requireNoPending） */
    private boolean hasPending(Long orderId) {
        try {
            payService.requireNoPending(orderId);
            return false;
        } catch (ServiceException e) {
            return true;
        }
    }

    /** 按这条优惠送出去的，扣掉送了又退的（退单记录 ref_id 指向这几条赠送的） */
    private int netGift(List<BarOrderAdjustDO> gifts) {
        int sum = gifts.stream().mapToInt(g -> nz(g.getAmount())).sum();
        List<Long> ids = gifts.stream().map(BarOrderAdjustDO::getId).toList();
        int back = adjustMapper.selectList(new LambdaQueryWrapperX<BarOrderAdjustDO>()
                        .in(BarOrderAdjustDO::getRefId, ids).eq(BarOrderAdjustDO::getType, BarOrderAdjustDO.TYPE_VOID))
                .stream().mapToInt(a -> nz(a.getAmount())).sum();
        return sum - back;
    }

    // ========== 用了多少 ==========

    /**
     * 一段营业日里（两头都含）每条优惠用了多少次、让了多少钱，键是优惠的编号。在核心里数（BarStatsService.promoUsage，
     * 交班单、老板工作台用的是同一个数）：打折满减按结清记录（反结账的减掉，让了 0 元的不算），送酒按赠送记录（送了又退的冲掉钱、次数不减）
     */
    public Map<Long, Usage> usage(DateRange range) {
        Map<Long, Usage> map = new LinkedHashMap<>();
        statsService.promoUsage(range).forEach((id, u) -> {
            Usage x = new Usage();
            x.setName(u.getName());
            x.setCount(Math.toIntExact(u.getCount()));
            x.setAmount(Math.toIntExact(u.getAmount()));
            map.put(id, x);
        });
        return map;
    }

    /** 一段营业日里预设优惠一共用了几次、让了多少，每一条一行（让得多的在前；名字是用的时候的，方式写现在的样子，删掉的是空） */
    public UsageSummary usageSummary(DateRange range) {
        Map<Long, BarPromoDO> promos = getList().stream().collect(Collectors.toMap(BarPromoDO::getId, p -> p, (a, b) -> a));
        UsageSummary summary = new UsageSummary();
        usage(range).forEach((id, u) -> {
            if (u.getCount() == 0 && u.getAmount() == 0) {
                return;
            }
            BarPromoDO promo = promos.get(id);
            UsageLine line = new UsageLine();
            line.setPromoId(id);
            line.setName(u.getName() != null ? u.getName() : promo != null ? promo.getName() : "");
            line.setRuleText(promo == null ? "" : ruleText(promo));
            line.setCount(u.getCount());
            line.setAmount(u.getAmount());
            summary.getList().add(line);
            summary.setCount(summary.getCount() + u.getCount());
            summary.setAmount(summary.getAmount() + u.getAmount());
        });
        summary.getList().sort(Comparator.comparingInt(UsageLine::getAmount).reversed()
                .thenComparing(Comparator.comparingInt(UsageLine::getCount).reversed())
                .thenComparing(UsageLine::getPromoId));
        return summary;
    }

    // ========== 小工具 ==========

    /** 后半截是数字开头时，前面空一格（"没有 19:00–21:00 点的招牌""没有周五点的酒"） */
    private static String withSpace(String head, String tail) {
        return head + (!tail.isEmpty() && Character.isDigit(tail.charAt(0)) ? " " : "") + tail;
    }

    /** 数字开头的前面空一格（"替换店长的 8 折"） */
    private static String spaced(String text) {
        return !text.isEmpty() && Character.isDigit(text.charAt(0)) ? " " + text : text;
    }

    private static String yuan(int fen) {
        String sign = fen < 0 ? "-" : "";
        int abs = Math.abs(fen);
        return sign + (abs % 100 == 0 ? String.valueOf(abs / 100) : String.format("%d.%02d", abs / 100, abs % 100));
    }

    private static int nz(Integer value) {
        return value == null ? 0 : value;
    }

    /** 读一张单算优惠要用的东西。酒款现在的分类、按优惠送的记录用到时才查，查一次 */
    private final class OrderCtx {
        final BarOrderDO order;
        final List<BarOrderItemDO> items;
        final Map<Long, BarOrderBatchDO> batches;
        private Map<Long, Long> categories;
        private List<BarOrderAdjustDO> gifts;

        OrderCtx(BarOrderDO order, List<BarOrderItemDO> items, Map<Long, BarOrderBatchDO> batches) {
            this.order = order;
            this.items = items;
            this.batches = batches;
        }

        /**
         * 单点的酒款现在属于哪个分类。酒单上删掉的也查（BarProductMapper.selectCategoriesWithDeleted）：
         * 已经点在单上的酒后来从酒单上删了，照样认得它的分类，那几杯让的钱不会在下一次重算时没掉
         */
        Long categoryOf(Long productId) {
            if (categories == null) {
                categories = new HashMap<>();
                Set<Long> ids = items.stream().filter(i -> BarOrderItemDO.kindOf(i.getKind()) == BarOrderItemDO.KIND_NORMAL)
                        .map(BarOrderItemDO::getProductId).filter(Objects::nonNull).collect(Collectors.toSet());
                if (!ids.isEmpty()) {
                    productMapper.selectCategoriesWithDeleted(ids).forEach(p -> categories.put(p.getId(), p.getCategoryId()));
                }
            }
            return categories.get(productId);
        }

        /** 这张单上（按明细，并台带过来的也算）按预设优惠送的记录，先送的在前 */
        List<BarOrderAdjustDO> promoGifts() {
            if (gifts == null) {
                List<Long> ids = items.stream().map(BarOrderItemDO::getId).toList();
                gifts = ids.isEmpty() ? List.of() : adjustMapper.selectList(new LambdaQueryWrapperX<BarOrderAdjustDO>()
                        .in(BarOrderAdjustDO::getItemId, ids).eq(BarOrderAdjustDO::getType, BarOrderAdjustDO.TYPE_GIFT)
                        .isNotNull(BarOrderAdjustDO::getPromoId).orderByAsc(BarOrderAdjustDO::getId));
            }
            return gifts;
        }
    }

    /** 一条打折、满减用在一张单上算出来的 */
    private static final class Deal {
        /** 每样酒让多少（只有能用的那几样里让了钱的），键是明细编号 */
        final Map<Long, Integer> perItem = new HashMap<>();
        /** 一共让多少 */
        int off;
        /** 能用的酒一共多少 */
        int eligible;
        /** 用不了的原因；重算时是"让 0 元、满减不够门槛"的说明。能用是空 */
        String reason;
    }

    private static final class StackedDeal {
        final Map<Long, Integer> totalPerItem = new HashMap<>();
        final Map<Long, Integer> perPromoOff = new HashMap<>();
        final Map<Long, List<Long>> perPromoItemIds = new HashMap<>();
        final Set<Long> memberExclItemIds = new HashSet<>();
        final Map<Long, String> perPromoReason = new HashMap<>();
        int totalOff;
        String strictError;
    }

    /** 送一杯挑中的那一样；挑不到写原因，gone 是要送的那款酒在酒单上删了 */
    private record GiftPick(BarOrderItemDO item, String reason, boolean gone) {
    }

    /** 一次保存理出来的：要存的那一条，和自动去掉的那几项（酒单上删掉了）的名字 */
    private record Cleaned(BarPromoDO row, List<String> dropped) {
    }

    /** 酒单上现在还有的分类、酒款的编号（见 {@link #live}） */
    public record Live(Set<Long> categoryIds, Set<Long> productIds) {

        public boolean has(ScopeItem s) {
            return isCategory(s) ? categoryIds.contains(s.getId()) : productIds.contains(s.getId());
        }

    }

    /** 建、改一条优惠时填进来的。金额单位：分 */
    @Data
    public static class PromoInput {
        /** 改的时候要带 */
        private Long id;
        private String name;
        /** 1 打折 2 满减 3 送一杯指定的酒 */
        private Integer type;
        /** 打几折，百分数：80 是 8 折 */
        private Integer rate;
        /** 打折、满减只对哪几个分类的酒算。跟 productIds 都空就是整单 */
        private List<Long> categoryIds;
        /** 打折、满减只对哪几款酒算 */
        private List<Long> productIds;
        private Integer threshold;
        private Integer reduce;
        private Long giftProductId;
        /** 星期几能用，比如 "1,2,3"（1 是周一）。空就是每天 */
        private String days;
        private String startTime;
        private String endTime;
        private java.time.LocalDate validStartDate;
        private java.time.LocalDate validEndDate;
        private Boolean allowScan;
        private Boolean allowCashier;
        private Boolean stackWithMember;
        private Boolean stackWithPromo;
        private Boolean autoApplyCashier;
        private Boolean autoApplyScan;
        /** 哪些岗位能用。新建时空是当时所有的岗位；改的时候空是不变；[] 是仅店主 */
        private List<Long> positionIds;
        /** 新建时启用不启用：空是启用。改的时候不看 */
        private Boolean enabled;
    }

    /** 结账页上的一条优惠和它在这张单上的样子（见 {@link #usableFor}） */
    @Data
    public static class Offer {
        /** 这条优惠。单上正在用的那条是按存下的样子拼出来的；删掉的送酒是按赠送记录拼出来的 */
        private final BarPromoDO promo;
        /** on、gifted、ok、no、blocked（见 STATE_ 开头的几个）。不带单号取的是空 */
        private String state;
        /** 不能用、已经用了别的的原因；用着但让 0 元、满减不够门槛时的说明 */
        private String hint;
        /** on 是现在让的，gifted 是送出去的，ok 是用上会让多少，单位：分 */
        private Integer off;
        /** on 的那条：我能不能取消、换掉 */
        private Boolean canTouch;
        /** 1.0.14 on 的那条：是否为系统自动参与挂载 */
        private Boolean auto;
        /** v1.1.2 #3 ok 态动作提示：stack=叠加、replace=替换、apply=首次应用 */
        private String stackAction;

        void no(String reason) {
            this.state = STATE_NO;
            this.hint = reason;
        }

        void block(String usedName) {
            this.state = STATE_BLOCKED;
            this.hint = "已用「" + usedName + "」";
        }
    }

    @Data
    public static class Usage {
        /** 优惠的名字（用的那一刻存下的） */
        private String name;
        /** 用了几次 */
        private int count;
        /** 一共让了多少，单位：分 */
        private int amount;
    }

    /** 一段时间里预设优惠的用量。金额单位：分 */
    @Data
    public static class UsageSummary {
        /** 一共用了几次 */
        private int count;
        /** 一共让了多少 */
        private int amount;
        /** 每一条一行，让得多的在前 */
        private List<UsageLine> list = new ArrayList<>();
    }

    @Data
    public static class UsageLine {
        private Long promoId;
        /** 名字（用的那一刻存下的） */
        private String name;
        /** 方式，给人看的：9 折、满 300 减 30、送金汤力 1 杯。优惠删了是空 */
        private String ruleText;
        private int count;
        private int amount;
    }

}
