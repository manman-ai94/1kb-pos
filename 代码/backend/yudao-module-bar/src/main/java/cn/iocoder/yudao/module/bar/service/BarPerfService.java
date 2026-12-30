package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.common.enums.CommonStatusEnum;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.*;
import cn.iocoder.yudao.module.bar.dal.mysql.*;
import cn.iocoder.yudao.module.bar.service.BarBizDayService.DateRange;
import cn.iocoder.yudao.module.system.dal.dataobject.user.AdminUserDO;
import jakarta.annotation.Resource;
import lombok.Data;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.*;
import java.util.function.Predicate;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 业绩和提成（增值模块）。只算数，不发钱；除了保存提成规则，别的都只读。
 *
 * 一律从结清记录算（见 BarSettleService），每一条只看它自己存下的样子：当时每样酒是谁点的、收钱的几份、多少钱、被预设优惠让掉多少，当时的应收。
 * 业绩怎么摊只在 BarShareService 里（工作台 BarStatsService 也只调它），所以提成表上每个人的业绩跟工作台、员工页、交班单上是同一个数
 * （测试里核对）。结清、反结账、结清之后的退款，各按自己的营业日（今天、本周、本月、某个月）或班次（本班）落在哪一段。
 *
 * 提成怎么算：
 * 1. 一次结清：先摊到每个人、每一行（BarShareService.split：套餐那一行整份给点它的人，单点按折后底数摊，预设优惠只落在打了折的那几杯上），
 *    每个人分到的就是业绩。
 * 2. 没设固定金额的酒（和没单设的团购套餐）：这个人这几行分到的钱加起来 × 全店统一比例，整个人算一次再四舍五入到分；
 *    再按每一行分到的钱摊回每一行上（退款按行扣回要用）。
 * 3. 设了固定金额的酒：收了钱的份数 × 每份金额，不再按比例算。送的、退的不算份数。
 *    打了折也给整份，只有分到 0 元（整单免成 0 元）才不给。每份填 0 的是"不算提成"：既不按比例，也不算进指定酒款的份数。
 * 4. 结清之后退款，按行扣回（整改 D）：每一行"累计被扣掉的 ÷ 它分到的"是几成，就扣回这一行提成的几成，四舍五入，扣完为止不多扣，
 *    记在退款那天那班。每笔退款从哪几行扣多少见 BarShareService.replay（按杯退的只扣勾的那几杯，所以只扣点这几杯的人；
 *    退套餐券只扣它付的那一行套餐；别的只从单点里按还没被扣掉的摊）。一次结清分几次退的，从它的第一笔退款一路累计过来；全退正好全扣回。
 * 5. 反结账：把那次结清给每个人的原样冲掉，记在反结账那天那班。单数、指定酒款份数、套餐份数、每款酒（每个套餐）卖了几份和提成直接减；
 *    冲掉的业绩和提成单独记一栏"反结账冲回"，跟"结清的""退款扣回的"分开列，扣回明细里也有一行（原因写"反结账"）。
 *    改完重新结清再记一条正的。结清后退过款的单不能反结账，所以冲掉的就是那次结清给的全部。
 * 6. 用哪一版规则：看这张单第一次结清的那一刻（结清记录里的 rule_at）。改规则只影响保存之后才第一次结清的单，之前算好的不变；
 *    反结账后重新结清，照旧用第一次结清那一刻的规则，免得借反结账换规则多拿或少拿；退款扣回、反结账冲回也按当初那一版，给过多少才扣多少。
 * 7. 店主只算业绩不算提成（整改 D）：店主点的酒业绩照算，指定酒款、套餐的份数照算（是卖出去的份数），提成一律 0，退款也不扣回。
 *    规则页"本月售出"含店主，"本月提成"、全店提成合计不含。客人自助（点单人是空，记在 0 号）没有提成。
 *
 * 团购套餐（整改 C）：
 * 8. 规则里单设了的套餐（rule.groupons）按份给：每份金额 × 没退的份数，跟指定酒款一样，这一行分到钱才给、客人自助和店主不给；
 *    每份填 0 的是"不算提成"，既不按比例，也不算进套餐份数。没单设的套餐，它分到的业绩跟别的酒一起按全店比例算。
 *    套餐里的杯金额是 0、不进结清记录，不算任何提成，哪怕那款酒是指定酒款（"每份 30"也不另给）。
 *    套餐那一行不算进每款酒卖了几份（它没有酒款），另记进每个套餐卖了几份、提了多少（Sheet.groupons）。
 *
 * 0.6.4（2026-12-11 老板定的新口径）：
 * 13. 会员卡扣卡的那一截不算业绩、不算提成（充卡时已经算过了）：业绩、按比例的提成都按每一行"算数的那一份"算
 *     （BarShareService 开头第四部分）；按份给的（指定酒款、单设的套餐）按"算数的 ÷ 分到的"打折，四舍五入，整张单都是扣卡付的就是 0；
 *     份数照算（是卖出去的份数）。退回会员卡里的退款不扣业绩、不扣提成；别的退款按行扣回时，几成按"算数的那一份"算。
 * 14. 会员充值算业绩归属员工的业绩和提成：业绩是本金（赠送的不算），一笔充值算一单；提成 = 本金 × 充值提成比例
 *     （规则里的 topupRateBp，万分之几，默认 500 = 5%，保存规则时不传就照上一版），四舍五入到分，按充值那一刻生效的那一版规则算；
 *     从没设过规则的店没有提成；店主不计提成。撤回充值：业绩、单数、提成原样冲掉（按当初那一版规则，给过多少冲多少），记在撤回那天那班。
 *     充值从哪来：BarStatsService.topupsOf（问 BarMemberHook），跟工作台是同一批。
 *
 * 规则（整改 D 加的几条）：
 * 9. 比例只收 0 到 50%，一次半个点（万分之 0 到 5000，50 的倍数，跟提成页一样）。
 * 10. 酒单上删掉的酒：读的时候标"已删除"；保存时只去掉"上一版规则里就有、现在酒单上删掉了"的那几款，名字回给页面说一声（dropped）；
 *     新传进来、本店查不到的（乱填的、别家店的）照旧报错。没保存之前，正在用的那一版照旧按它算。
 *     规则里的套餐：最多 100 个，同一个只能设一次，每份 0 到 1 万元；删掉的、别家店的、不存在的保存时直接去掉、不报错（整改 C），
 *     其中上一版里就有、后来删掉的，名字也回在 dropped 里。存的时候抄下名字和平台（删了规则页还认得出，标"已删除"）。
 * 11. 第一次设规则可以选"本月已结的单也算"：只在这家店从没存过规则时能选（canBackdate 还要求本月已经有结清的单，只对店主是真）。
 *     选了，这一版从本月营业日 1 号起最早开的那一班的开班时间算起（记 backdated），本月前面结的单一下子都有了提成，上个月的不受影响；
 *     本月还没开过班的，照常往后推一两秒。存过规则以后再带这个选项报 COMMISSION_BACKDATE_DENIED。
 * 12. 月度提成表列谁（{@link #rosterOf}）：这个月有数的人（含停用了的、店主、客人自助）；加上现在在职、不是店主、
 *     账号是那个月月底以前建的员工（没卖的一行全是 0）。翻到以前的月份，那个月以后才建的账号不列。
 */
@Service
public class BarPerfService {

    /** 比例是万分之几：最大 50%（5000），一次半个点（50），跟提成页一样 */
    private static final int RATE_MAX = 5000;
    private static final int RATE_STEP = 50;
    /** 0.6.4 会员充值的提成比例默认 5%（万分之 500）：规则里没写时用它，跟数据库那一栏的默认值是同一个数 */
    public static final int TOPUP_RATE_DEFAULT = 500;
    /** 每份最多提 10000 元，防手滑多打几个零 */
    private static final int FIXED_MAX = 1_000_000;
    private static final int FIXED_LIMIT = 1000;
    /** 1.3.0 Slice 4：服务员阶梯提成最多档位数与单档金额上限（10 亿元 = 10^11 分，乘法永不溢出 long） */
    private static final int TIER_LIMIT = 20;
    private static final long TIER_AMOUNT_MAX = 100_000_000_000L;
    /** 规则里单设的团购套餐最多几个（一家店最多也就建 100 个团购项目） */
    private static final int SET_LIMIT = 100;
    /** 客人自己扫码点的酒，不算任何人的业绩，统一记在这个编号下（跟结清记录、BarShareService 是同一个） */
    public static final long SELF_ORDER = BarShareService.SELF_ORDER;
    /** 扣回明细的两种：退款扣回、反结账冲回 */
    public static final String KIND_REFUND = "refund";
    public static final String KIND_REOPEN = "reopen";
    /** 反结账冲回那一行的原因 */
    private static final String REOPEN_REASON = "反结账";

    @Resource
    private BarCommissionRuleMapper ruleMapper;
    @Resource
    private BarProductMapper productMapper;
    @Resource
    private BarGrouponMapper grouponMapper;
    @Resource
    private BarOrderSettleMapper settleMapper;
    @Resource
    private BarShiftMapper shiftMapper;
    @Resource
    private BarSettleService settleService;
    @Resource
    private BarStatsService statsService;
    @Resource
    private BarPermService permService;
    @Resource
    private BarStaffService staffService;
    @Resource
    private BarBizDayService bizDayService;
    @Resource
    private BarShopSettingService shopSettingService;
    @Resource
    private BarModuleService moduleService;

    // ========== 提成规则 ==========

    /** 现在生效的规则。从没设过就是空 */
    public BarCommissionRuleDO currentRule() {
        return ruleMapper.selectOne(new LambdaQueryWrapperX<BarCommissionRuleDO>()
                .orderByDesc(BarCommissionRuleDO::getId).last("LIMIT 1"));
    }

    /**
     * Carbon P0-5 + Helium P1-6：InnoDB 当前读最新规则版本（绕过 REPEATABLE READ 旧 ReadView 与 MyBatis 一级缓存）。
     * 必须在 lockShopSettingForUpdate() 之后调用。
     */
    private BarCommissionRuleDO currentRuleForUpdate() {
        return ruleMapper.selectOne(new LambdaQueryWrapperX<BarCommissionRuleDO>()
                .orderByDesc(BarCommissionRuleDO::getId).last("LIMIT 1 FOR UPDATE"));
    }

    /** 这一版规则里会员充值的提成比例（万分之几）：从没设过规则、老规则没写的，是默认的 5% */
    public static int topupRateOf(BarCommissionRuleDO rule) {
        return rule == null || rule.getTopupRateBp() == null ? TOPUP_RATE_DEFAULT : rule.getTopupRateBp();
    }

    /** 1.3.0 Slice 4：读取规则中的服务员阶梯提成列表（空或未配置返回空列表 = 0%） */
    public static List<BarCommissionRuleDO.WaiterTier> waiterTiersOf(BarCommissionRuleDO rule) {
        if (rule == null || rule.getWaiterTiersJson() == null || rule.getWaiterTiersJson().isBlank()) {
            return List.of();
        }
        return BarCommissionRuleDO.WaiterTier.parseList(rule.getWaiterTiersJson());
    }

    /**
     * 1.3.0 Slice 4（K3）：严格校验并规范化服务员业绩阶梯档位。
     * 硬规则：最多 20 档；minAmount >= 0；maxAmount == null || maxAmount > minAmount；
     * 各档按 minAmount 严格升序且区间不重叠（允许左闭右开无缝衔接 min[i] == max[i-1]）；
     * 仅末档可 maxAmount == null；rateBp ∈ [0, 5000]。
     */
    public static List<BarCommissionRuleDO.WaiterTier> normalizeAndValidateTiers(List<BarCommissionRuleDO.WaiterTier> tiers) {
        if (tiers == null || tiers.isEmpty()) {
            return List.of();
        }
        if (tiers.size() > TIER_LIMIT) {
            throw exception(COMMISSION_TIER_INVALID, "最多设置 " + TIER_LIMIT + " 档阶梯");
        }
        List<BarCommissionRuleDO.WaiterTier> out = new ArrayList<>(tiers.size());
        for (int i = 0; i < tiers.size(); i++) {
            BarCommissionRuleDO.WaiterTier t = tiers.get(i);
            if (t == null) {
                throw exception(COMMISSION_TIER_INVALID, "第 " + (i + 1) + " 档不能为空");
            }
            Long min = t.getMinAmount();
            Long max = t.getMaxAmount();
            Integer bp = t.getRateBp();
            if (min == null || min < 0 || min > TIER_AMOUNT_MAX) {
                throw exception(COMMISSION_TIER_INVALID, "第 " + (i + 1) + " 档起算金额须在 0 到 10 亿元之间");
            }
            if (max != null && (max <= min || max > TIER_AMOUNT_MAX)) {
                throw exception(COMMISSION_TIER_INVALID, "第 " + (i + 1) + " 档截止金额须大于起算金额");
            }
            if (bp == null || bp < 0 || bp > RATE_MAX) {
                throw exception(COMMISSION_TIER_INVALID, "第 " + (i + 1) + " 档提成比例须在 0% 到 50% 之间");
            }
            if (i > 0) {
                BarCommissionRuleDO.WaiterTier prev = out.get(i - 1);
                if (prev.getMaxAmount() == null) {
                    throw exception(COMMISSION_TIER_INVALID, "仅最后一档可不设上限");
                }
                if (min <= prev.getMinAmount()) {
                    throw exception(COMMISSION_TIER_INVALID, "各档起算金额须严格递增");
                }
                if (min < prev.getMaxAmount()) {
                    throw exception(COMMISSION_TIER_INVALID, "第 " + i + " 档与第 " + (i + 1) + " 档区间重叠");
                }
            }
            out.add(new BarCommissionRuleDO.WaiterTier(min, max, bp));
        }
        return out;
    }

    /**
     * 1.3.0 Slice 4（K3）：纯函数 — 根据服务员周期计提业绩（分）实时匹配阶梯档位比例（万分之几）。
     * - 业绩 <= 0 或未配阶梯或未命中任何区间：返回 0；
     * - 区间采用左闭右开 [minAmount, maxAmount)，末档 maxAmount == null 含上界。
     */
    public static int matchTierRateBp(long commissionableAmountFen, List<BarCommissionRuleDO.WaiterTier> tiers) {
        if (commissionableAmountFen <= 0L || tiers == null || tiers.isEmpty()) {
            return 0;
        }
        for (BarCommissionRuleDO.WaiterTier t : tiers) {
            if (t == null || t.getMinAmount() == null) {
                continue;
            }
            long min = t.getMinAmount();
            Long max = t.getMaxAmount();
            if (commissionableAmountFen >= min && (max == null || commissionableAmountFen < max)) {
                return t.getRateBp() == null ? 0 : Math.min(RATE_MAX, Math.max(0, t.getRateBp()));
            }
        }
        return 0;
    }

    /** 1.3.0 Slice 4（K3）：全额累进业绩提成（分）= roundDiv(计提业绩 * 命中档率, 10000) */
    public static long calcTierCommission(long commissionableAmountFen, int matchedRateBp) {
        if (commissionableAmountFen <= 0L || matchedRateBp <= 0) {
            return 0L;
        }
        return roundDiv(Math.multiplyExact(commissionableAmountFen, (long) matchedRateBp), 10000L);
    }

    /**
     * 现在登录的这个人能不能选"本月已结的单也算"（见类开头第 11 条）：是店主（平台进店只能看，不算），这家店从没存过规则，
     * 而且本月（营业日的本月）已经有结清的单
     */
    public boolean canBackdate() {
        BarPermService.Perms me = permService.current();
        if (!me.isOwner() || me.isReadOnly()) {
            return false;
        }
        if (ruleMapper.selectCount(new LambdaQueryWrapperX<BarCommissionRuleDO>()) > 0) {
            return false;
        }
        DateRange month = bizDayService.monthRange();
        return settleMapper.selectCount(new LambdaQueryWrapperX<BarOrderSettleDO>()
                .eq(BarOrderSettleDO::getType, BarOrderSettleDO.TYPE_SETTLE)
                .ge(BarOrderSettleDO::getBizDate, month.from()).le(BarOrderSettleDO::getBizDate, month.to())) > 0;
    }

    /**
     * 保存规则：新增一版，旧的留着。groupons 是单设了提成的团购套餐（整改 C），不传就是没有。
     * fromMonthStart：第一次设规则时选了"本月已结的单也算"（见类开头第 11 条）。
     * 回酒单上已经删掉、这次自动去掉的酒款和套餐的名字（见类开头第 10 条），没有就是空列表
     */
    public List<String> saveRule(Integer rateBp, List<BarCommissionRuleDO.Fixed> products, List<BarCommissionRuleDO.FixedSet> groupons,
                                 boolean fromMonthStart) {
        return saveRule(rateBp, null, products, groupons, fromMonthStart);
    }

    /** 1.0.5 Batch 4A（5A）：商品侧单品提成配置入参（mode: 0=跟随全店无单设, 1=固定金额分/份, 2=按商品实收比例万分之几） */
    public record ProductCommSpec(int mode, Integer amount, Integer rateBp) {}

    /** 1.3.0 Slice 4：批量设置/清除商品服务员单品固定提成入参（amount 为 null 或 0 表示清除；>0 写入 mode=1 固定金额） */
    public record WaiterFixedChange(Long productId, Integer amount) {}

    /**
     * 1.3.0 Slice 4（#4c / Helium P0-4）：批量设置/清除商品服务员单品固定提成。
     * - 仅店主可改；规则未初始化时拦 COMMISSION_RULE_NOT_INIT；
     * - 统一写入 mode=1 固定金额（amount 为 null 或 0 时清除该商品单设）；
     * - 100% 透传保留 rateBp / topupRateBp / waiterTiersJson / groupons 及未提交商品原有配置（兼容老规则 mode=2 历史只读不崩溃）；
     * - 全程持有 bar_shop_setting 悲观锁串行化 R-M-W，防并发丢失更新。
     */
    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public int batchSaveWaiterFixed(List<WaiterFixedChange> items) {
        if (!moduleService.isOn(cn.iocoder.yudao.module.bar.enums.BarModules.PERF)) {
            throw exception(COMMISSION_RULE_NOT_INIT);
        }
        BarPermService.Perms me = permService.current();
        if (!me.isOwner() || me.isReadOnly()) {
            throw exception(COMMISSION_OWNER_ONLY);
        }
        if (items == null || items.isEmpty()) {
            return 0;
        }
        if (items.size() > FIXED_LIMIT) {
            throw exception(COMMISSION_TOO_MANY);
        }
        Map<Long, ProductCommSpec> changes = new LinkedHashMap<>();
        Set<Long> allIds = new LinkedHashSet<>();
        for (WaiterFixedChange it : items) {
            if (it == null || it.productId() == null) {
                throw exception(COMMISSION_AMOUNT_INVALID);
            }
            if (!allIds.add(it.productId())) {
                throw exception(COMMISSION_PRODUCT_DUPLICATE);
            }
            Integer amt = it.amount();
            if (amt == null || amt == 0) {
                changes.put(it.productId(), new ProductCommSpec(0, null, null));
            } else if (amt < 0 || amt > FIXED_MAX) {
                throw exception(COMMISSION_AMOUNT_INVALID);
            } else {
                changes.put(it.productId(), new ProductCommSpec(BarCommissionRuleDO.Fixed.MODE_FIXED, amt, null));
            }
        }
        shopSettingService.lockShopSettingForUpdate();
        BarCommissionRuleDO last = currentRuleForUpdate();
        if (last == null) {
            throw exception(COMMISSION_RULE_NOT_INIT);
        }
        // 校验全部提交的 productId 归属本店（清除项允许清除上一版里已存在但酒单已删的旧记录，禁止探测他店 ID）
        Set<Long> existingInLast = new HashSet<>();
        if (last.getProducts() != null) {
            for (BarCommissionRuleDO.Fixed f : last.getProducts()) {
                if (f != null && f.getProductId() != null) {
                    existingInLast.add(f.getProductId());
                }
            }
        }
        Set<Long> tenantProductIds = new HashSet<>();
        productMapper.selectList(new LambdaQueryWrapperX<BarProductDO>().in(BarProductDO::getId, allIds))
                .forEach(p -> tenantProductIds.add(p.getId()));
        for (Map.Entry<Long, ProductCommSpec> e : changes.entrySet()) {
            boolean inTenant = tenantProductIds.contains(e.getKey());
            if (e.getValue().mode() != 0 && !inTenant) {
                throw exception(COMMISSION_PRODUCT_NOT_EXISTS);
            }
            if (e.getValue().mode() == 0 && !inTenant && !existingInLast.contains(e.getKey())) {
                throw exception(COMMISSION_PRODUCT_NOT_EXISTS);
            }
        }
        upsertProductCommissions(changes);
        return changes.size();
    }

    /** 读取当前生效规则下的全部单品提成配置（供商品列表/编辑页一次性回显，0 N+1） */
    public Map<Long, BarCommissionRuleDO.Fixed> currentProductCommissions() {
        if (!moduleService.isOn(cn.iocoder.yudao.module.bar.enums.BarModules.PERF)) {
            return Map.of();
        }
        BarCommissionRuleDO rule = currentRule();
        if (rule == null || rule.getProducts() == null || rule.getProducts().isEmpty()) {
            return Map.of();
        }
        Map<Long, BarCommissionRuleDO.Fixed> map = new HashMap<>();
        for (BarCommissionRuleDO.Fixed f : rule.getProducts()) {
            if (f != null && f.getProductId() != null) {
                map.put(f.getProductId(), f);
            }
        }
        return map;
    }

    /**
     * 1.0.5 Batch 4A（5A）：从商品编辑/批量调整页将单品服务员提成以新版本写入 BarCommissionRuleDO：
     * - 仅店主可改（非店主一律拦截 COMMISSION_OWNER_ONLY）；
     * - 表空时拒绝隐式初始化全店规则（保护整改 D 首版 backdated 选择权）；
     * - 锁 bar_shop_setting 串行化 R-M-W，彻底消除并发丢失更新；
     * - 若目标商品提成无实质变化，不生成冗余版本。
     */
    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public boolean upsertProductCommissions(Map<Long, ProductCommSpec> changes) {
        if (changes == null || changes.isEmpty()) {
            return false;
        }
        if (!moduleService.isOn(cn.iocoder.yudao.module.bar.enums.BarModules.PERF)) {
            throw exception(COMMISSION_RULE_NOT_INIT);
        }
        BarPermService.Perms me = permService.current();
        if (!me.isOwner() || me.isReadOnly()) {
            throw exception(COMMISSION_OWNER_ONLY);
        }
        for (Map.Entry<Long, ProductCommSpec> e : changes.entrySet()) {
            if (e.getKey() == null || e.getValue() == null) {
                throw exception(COMMISSION_AMOUNT_INVALID);
            }
            ProductCommSpec sp = e.getValue();
            if (sp.mode() == 0) {
                continue;
            }
            if (sp.mode() == BarCommissionRuleDO.Fixed.MODE_FIXED) {
                if (sp.amount() == null || sp.amount() < 0 || sp.amount() > FIXED_MAX) {
                    throw exception(COMMISSION_AMOUNT_INVALID);
                }
            } else if (sp.mode() == BarCommissionRuleDO.Fixed.MODE_RATE) {
                if (sp.rateBp() == null || sp.rateBp() < 0 || sp.rateBp() > RATE_MAX || sp.rateBp() % RATE_STEP != 0) {
                    throw exception(COMMISSION_RATE_INVALID);
                }
            } else {
                throw exception(COMMISSION_AMOUNT_INVALID);
            }
        }

        shopSettingService.lockShopSettingForUpdate();
        BarCommissionRuleDO last = currentRuleForUpdate();
        if (last == null) {
            throw exception(COMMISSION_RULE_NOT_INIT);
        }

        Map<Long, BarCommissionRuleDO.Fixed> existingByPid = new LinkedHashMap<>();
        if (last.getProducts() != null) {
            for (BarCommissionRuleDO.Fixed f : last.getProducts()) {
                if (f != null && f.getProductId() != null) {
                    existingByPid.put(f.getProductId(), f);
                }
            }
        }

        boolean dirty = false;
        for (Map.Entry<Long, ProductCommSpec> e : changes.entrySet()) {
            BarCommissionRuleDO.Fixed cur = existingByPid.get(e.getKey());
            if (!sameProductComm(cur, e.getValue())) {
                dirty = true;
                break;
            }
        }
        if (!dirty) {
            return false;
        }

        // 校验所有新增/保留的 target product 属于本店
        Set<Long> needNames = new LinkedHashSet<>();
        for (Map.Entry<Long, ProductCommSpec> e : changes.entrySet()) {
            if (e.getValue().mode() != 0) {
                needNames.add(e.getKey());
            }
        }
        Map<Long, String> prodNames = new HashMap<>();
        if (!needNames.isEmpty()) {
            productMapper.selectList(new LambdaQueryWrapperX<BarProductDO>().in(BarProductDO::getId, needNames))
                    .forEach(p -> prodNames.put(p.getId(), p.getName()));
            if (!prodNames.keySet().containsAll(needNames)) {
                throw exception(COMMISSION_PRODUCT_NOT_EXISTS);
            }
        }

        Map<Long, BarCommissionRuleDO.Fixed> merged = new LinkedHashMap<>();
        for (Map.Entry<Long, BarCommissionRuleDO.Fixed> e : existingByPid.entrySet()) {
            BarCommissionRuleDO.Fixed clone = new BarCommissionRuleDO.Fixed();
            clone.setProductId(e.getValue().getProductId());
            clone.setName(e.getValue().getName());
            clone.setMode(e.getValue().isRateMode() ? BarCommissionRuleDO.Fixed.MODE_RATE : BarCommissionRuleDO.Fixed.MODE_FIXED);
            clone.setAmount(e.getValue().isRateMode() ? null : e.getValue().getAmount());
            clone.setRateBp(e.getValue().isRateMode() ? e.getValue().getRateBp() : null);
            merged.put(e.getKey(), clone);
        }
        for (Map.Entry<Long, ProductCommSpec> e : changes.entrySet()) {
            Long pid = e.getKey();
            ProductCommSpec sp = e.getValue();
            if (sp.mode() == 0) {
                merged.remove(pid);
            } else {
                BarCommissionRuleDO.Fixed row = new BarCommissionRuleDO.Fixed();
                row.setProductId(pid);
                row.setName(prodNames.get(pid));
                row.setMode(sp.mode());
                if (sp.mode() == BarCommissionRuleDO.Fixed.MODE_RATE) {
                    row.setAmount(null);
                    row.setRateBp(sp.rateBp());
                } else {
                    row.setAmount(sp.amount());
                    row.setRateBp(null);
                }
                merged.put(pid, row);
            }
        }
        if (merged.size() > FIXED_LIMIT) {
            throw exception(COMMISSION_TOO_MANY);
        }

        BarCommissionRuleDO rule = new BarCommissionRuleDO();
        rule.setRateBp(last.getRateBp() == null ? 0 : last.getRateBp());
        rule.setTopupRateBp(topupRateOf(last));
        // 1.3.0 Slice 4（Helium P0-4）：批量/单品改提成严禁清空服务员阶梯规则
        rule.setWaiterTiersJson(last.getWaiterTiersJson());
        rule.setProducts(new ArrayList<>(merged.values()));
        rule.setGroupons(last.getGroupons() == null ? List.of() : new ArrayList<>(last.getGroupons()));
        rule.setEffectiveFrom(effectiveFrom(LocalDateTime.now()));
        rule.setBackdated(false);
        rule.setSavedBy(SecurityFrameworkUtils.getLoginUserId());
        ruleMapper.insert(rule);
        return true;
    }

    private static boolean sameProductComm(BarCommissionRuleDO.Fixed cur, ProductCommSpec spec) {
        if (spec.mode() == 0) {
            return cur == null;
        }
        if (cur == null) {
            return false;
        }
        if (spec.mode() == BarCommissionRuleDO.Fixed.MODE_RATE) {
            return cur.isRateMode() && Objects.equals(cur.getRateBp(), spec.rateBp());
        }
        return !cur.isRateMode() && Objects.equals(cur.getAmount(), spec.amount());
    }

    /**
     * 同上，多一项 topupRateBp：会员充值的提成比例（0.6.4，万分之几，范围和步子跟全店比例一样）。
     * 不传就照上一版的；从没存过规则就是默认的 5%（{@link #TOPUP_RATE_DEFAULT}）
     */
    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public List<String> saveRule(Integer rateBp, Integer topupRateBp, List<BarCommissionRuleDO.Fixed> products,
                                 List<BarCommissionRuleDO.FixedSet> groupons, boolean fromMonthStart) {
        return saveRule(rateBp, topupRateBp, null, products, groupons, fromMonthStart);
    }

    /**
     * 1.3.0 Slice 4（Helium P0-4）：完整版保存规则，支持 waiterTiers 服务员阶梯提成。
     * waiterTiers 为 null 时严格透传上一版的 waiterTiersJson，绝不静默清空；传空列表 [] 表示明确清空阶梯（0%）。
     */
    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public List<String> saveRule(Integer rateBp, Integer topupRateBp, List<BarCommissionRuleDO.WaiterTier> waiterTiers,
                                 List<BarCommissionRuleDO.Fixed> products, List<BarCommissionRuleDO.FixedSet> groupons,
                                 boolean fromMonthStart) {
        if (rateBp == null || rateBp < 0 || rateBp > RATE_MAX || rateBp % RATE_STEP != 0) {
            throw exception(COMMISSION_RATE_INVALID);
        }
        if (topupRateBp != null && (topupRateBp < 0 || topupRateBp > RATE_MAX || topupRateBp % RATE_STEP != 0)) {
            throw exception(COMMISSION_RATE_INVALID);
        }
        List<BarCommissionRuleDO.WaiterTier> validTiers = waiterTiers != null ? normalizeAndValidateTiers(waiterTiers) : null;
        if (products != null) {
            if (products.size() > FIXED_LIMIT) {
                throw exception(COMMISSION_TOO_MANY);
            }
            Set<Long> checkIds = new LinkedHashSet<>();
            for (BarCommissionRuleDO.Fixed f : products) {
                if (f == null) {
                    throw exception(COMMISSION_AMOUNT_INVALID);
                }
                if (f.getProductId() == null || !checkIds.add(f.getProductId())) {
                    throw exception(COMMISSION_PRODUCT_DUPLICATE);
                }
                if (f.getMode() != null
                        && f.getMode() != BarCommissionRuleDO.Fixed.MODE_FIXED
                        && f.getMode() != BarCommissionRuleDO.Fixed.MODE_RATE) {
                    throw exception(COMMISSION_AMOUNT_INVALID);
                }
                if (f.isRateMode()) {
                    if (f.getRateBp() == null || f.getRateBp() < 0 || f.getRateBp() > RATE_MAX || f.getRateBp() % RATE_STEP != 0) {
                        throw exception(COMMISSION_RATE_INVALID);
                    }
                } else {
                    if (f.getAmount() == null || f.getAmount() < 0 || f.getAmount() > FIXED_MAX) {
                        throw exception(COMMISSION_AMOUNT_INVALID);
                    }
                }
            }
        }
        shopSettingService.lockShopSettingForUpdate();
        BarCommissionRuleDO last = currentRuleForUpdate();
        if (fromMonthStart && last != null) {
            throw exception(COMMISSION_BACKDATE_DENIED);
        }
        // 1.3.0 Slice 4（Carbon P1-5）：products == null 时在悲观锁内原子沿用上一版单品配置，杜绝多端陈旧缓存覆写；显式传 [] 仍按清空处理
        List<BarCommissionRuleDO.Fixed> list = products != null
                ? products
                : (last == null || last.getProducts() == null ? List.of() : last.getProducts());
        Set<Long> ids = new LinkedHashSet<>();
        for (BarCommissionRuleDO.Fixed f : list) {
            if (f != null && f.getProductId() != null) {
                ids.add(f.getProductId());
            }
        }
        // 酒款必须是本店酒单上的：别家店的编号、酒单上删掉的，在这里都查不到
        Map<Long, String> names = new HashMap<>();
        if (!ids.isEmpty()) {
            productMapper.selectList(new LambdaQueryWrapperX<BarProductDO>().in(BarProductDO::getId, ids))
                    .forEach(p -> names.put(p.getId(), p.getName()));
        }
        // 上一版里就有、现在酒单上删掉了的：自动去掉，说一声；新传进来、本店查不到的照旧报错
        Map<Long, String> previous = new HashMap<>();
        if (last != null && last.getProducts() != null) {
            last.getProducts().forEach(f -> previous.put(f.getProductId(), f.getName()));
        }
        List<String> dropped = new ArrayList<>();
        List<BarCommissionRuleDO.Fixed> saved = new ArrayList<>();
        for (BarCommissionRuleDO.Fixed f : list) {
            if (!names.containsKey(f.getProductId())) {
                if (!previous.containsKey(f.getProductId())) {
                    throw exception(COMMISSION_PRODUCT_NOT_EXISTS);
                }
                if (previous.get(f.getProductId()) != null) {
                    dropped.add(previous.get(f.getProductId()));
                }
                continue;
            }
            BarCommissionRuleDO.Fixed row = new BarCommissionRuleDO.Fixed();
            row.setProductId(f.getProductId());
            row.setName(names.get(f.getProductId()));
            if (f.isRateMode()) {
                row.setMode(BarCommissionRuleDO.Fixed.MODE_RATE);
                row.setAmount(null);
                row.setRateBp(f.getRateBp());
            } else {
                row.setMode(BarCommissionRuleDO.Fixed.MODE_FIXED);
                row.setAmount(f.getAmount());
                row.setRateBp(null);
            }
            saved.add(row);
        }
        List<BarCommissionRuleDO.FixedSet> sets = savedSets(groupons, last, dropped);
        BarCommissionRuleDO rule = new BarCommissionRuleDO();
        rule.setRateBp(rateBp);
        rule.setTopupRateBp(topupRateBp != null ? topupRateBp : topupRateOf(last));
        rule.setWaiterTiersJson(validTiers != null
                ? BarCommissionRuleDO.WaiterTier.toJson(validTiers)
                : (last == null ? null : last.getWaiterTiersJson()));
        rule.setProducts(saved);
        rule.setGroupons(sets);
        LocalDateTime start = fromMonthStart ? monthStart() : null;
        rule.setEffectiveFrom(start != null ? start : effectiveFrom(LocalDateTime.now()));
        rule.setBackdated(start != null);
        rule.setSavedBy(SecurityFrameworkUtils.getLoginUserId());
        ruleMapper.insert(rule);
        return dropped;
    }

    /**
     * 规则里单设的团购套餐，查对了再存：最多 100 个，同一个套餐只能设一次，每份 0 到 1 万元，填错的报错。
     * 只留本店没删的套餐：删掉的、别家店的、不存在的、代金券直接去掉、不报错（套餐删了规则页标"已删除"，再保存一次就去掉了）；
     * 其中上一版里就有的（后来删掉的），名字加进 dropped 说一声。
     * 别家店的编号在这里查不到（底座自动只看本店），删掉的也查不到。存的时候抄下套餐现在的名字和平台
     */
    private List<BarCommissionRuleDO.FixedSet> savedSets(List<BarCommissionRuleDO.FixedSet> groupons, BarCommissionRuleDO last,
                                                         List<String> dropped) {
        // 1.3.0 Slice 4（Carbon P1-5）：groupons == null 时在锁内原子沿用上一版套餐配置；显式传 [] 仍按清空处理
        List<BarCommissionRuleDO.FixedSet> list = groupons != null
                ? groupons
                : (last == null || last.getGroupons() == null ? List.of() : last.getGroupons());
        if (list.size() > SET_LIMIT) {
            throw exception(COMMISSION_GROUPON_INVALID, "团购套餐最多 " + SET_LIMIT + " 个");
        }
        Set<Long> ids = new LinkedHashSet<>();
        for (BarCommissionRuleDO.FixedSet f : list) {
            if (f == null || f.getGrouponId() == null) {
                throw exception(COMMISSION_GROUPON_INVALID, "请选套餐");
            }
            if (!ids.add(f.getGrouponId())) {
                throw exception(COMMISSION_GROUPON_INVALID, "同一个套餐只能设一次");
            }
            if (f.getAmount() == null || f.getAmount() < 0 || f.getAmount() > FIXED_MAX) {
                throw exception(COMMISSION_GROUPON_INVALID, "每份提成填 0 到 10000 元");
            }
        }
        Map<Long, BarGrouponDO> found = new HashMap<>();
        if (!ids.isEmpty()) {
            grouponMapper.selectList(new LambdaQueryWrapperX<BarGrouponDO>()
                            .in(BarGrouponDO::getId, ids).eq(BarGrouponDO::getType, BarGrouponDO.TYPE_SET))
                    .forEach(g -> found.put(g.getId(), g));
        }
        Map<Long, String> previous = new HashMap<>();
        if (last != null && last.getGroupons() != null) {
            last.getGroupons().forEach(f -> previous.put(f.getGrouponId(), f.getName()));
        }
        List<BarCommissionRuleDO.FixedSet> saved = new ArrayList<>();
        for (BarCommissionRuleDO.FixedSet f : list) {
            BarGrouponDO g = found.get(f.getGrouponId());
            if (g == null) {
                if (previous.get(f.getGrouponId()) != null) {
                    dropped.add(previous.get(f.getGrouponId()));
                }
                continue;
            }
            BarCommissionRuleDO.FixedSet row = new BarCommissionRuleDO.FixedSet();
            row.setGrouponId(g.getId());
            row.setName(g.getName());
            row.setPlatform(g.getPlatform());
            row.setAmount(f.getAmount());
            saved.add(row);
        }
        return saved;
    }

    /** 本月（营业日的本月）营业日 1 号起最早开的那一班的开班时间。本月还没开过班是空 */
    private LocalDateTime monthStart() {
        DateRange month = bizDayService.monthRange();
        BarShiftDO first = shiftMapper.selectOne(new LambdaQueryWrapperX<BarShiftDO>()
                .ge(BarShiftDO::getBizDate, month.from()).le(BarShiftDO::getBizDate, month.to())
                .orderByAsc(BarShiftDO::getOpenedAt).last("LIMIT 1"));
        return first == null ? null : first.getOpenedAt();
    }

    /**
     * 新规则从什么时候起生效：保存这一刻往后推到下一个整秒，再加一秒。
     * 为什么不直接用"此刻"：数据库里结清时间只存到秒、会四舍五入，一张刚刚结清的单，记下来的时间可能比此刻还晚半秒。
     * 往后推这一两秒，保证保存之前结清的单一定还按旧规则算。
     */
    static LocalDateTime effectiveFrom(LocalDateTime now) {
        LocalDateTime whole = now.withNano(0);
        return (whole.equals(now) ? whole : whole.plusSeconds(1)).plusSeconds(1);
    }

    /**
     * 这一版规则从哪个营业日起（店员手机上"11月30日起"、提成页"从 11 月 1 日起"用）：生效那一刻正开着的那一班的营业日；
     * 那一刻没有班，就是那一刻往前推 6 小时的日期（跟 BarBizDayService 一个算法）。不按日历日：班没交、过了半夜甚至过了早上 6 点
     * 才改的规则，算开班那天，之后结的单也都记在那个营业日上。从没设过规则是空
     */
    public LocalDate effectiveDate(BarCommissionRuleDO rule) {
        if (rule == null || rule.getEffectiveFrom() == null) {
            return null;
        }
        LocalDateTime at = rule.getEffectiveFrom();
        BarShiftDO shift = shiftMapper.selectOne(new LambdaQueryWrapperX<BarShiftDO>()
                .le(BarShiftDO::getOpenedAt, at)
                .and(w -> w.isNull(BarShiftDO::getClosedAt).or().gt(BarShiftDO::getClosedAt, at))
                .orderByDesc(BarShiftDO::getOpenedAt).last("LIMIT 1"));
        return shift != null ? BarBizDayService.bizDateOf(shift) : BarBizDayService.naturalDate(at);
    }

    // ========== 提成表列谁 ==========

    /**
     * 那个月的提成表要补上的在职员工（见类开头第 12 条）：现在在职（账号没停用）、不是店主、账号是那个月月底以前建的
     * （建账号那一刻往前推 6 小时的日期不晚于那个月的最后一天，跟营业日一个算法）。按账号编号从小到大。
     * 这个月有数的人不管在不在职都从 sheet 里来，这里只管"没卖的也列一行"
     */
    public List<Long> rosterOf(YearMonth month) {
        List<Long> ids = new ArrayList<>();
        for (AdminUserDO u : staffService.getUserList()) {
            if (!CommonStatusEnum.ENABLE.getStatus().equals(u.getStatus()) || u.getCreateTime() == null
                    || BarBizDayService.naturalDate(u.getCreateTime()).isAfter(month.atEndOfMonth())
                    || permService.isOwner(u.getId())) {
                continue;
            }
            ids.add(u.getId());
        }
        return ids;
    }

    // ========== 算业绩和提成 ==========

    /** 一段营业日里（两头都含）每个人的业绩和提成，连同扣回的明细 */
    public Sheet sheet(DateRange range) {
        return sheet(settleService.listByDates(range), statsService.afterSettleRefunds(range), statsService.topupsOf(range));
    }

    /** 某一班里每个人的业绩和提成（店员工作台的"本班"） */
    public Sheet sheetOfShift(Long shiftId) {
        if (shiftId == null) {
            return new Sheet();
        }
        return sheet(settleService.listByShift(shiftId), statsService.afterSettleRefundsOfShift(shiftId),
                statsService.topupsOfShift(shiftId));
    }

    // ========== 6.2 一行一行的提成明细 ==========

    /** 某个人这一班的提成明细（"更多 → 实时单品提成明细"），新的在前 */
    public List<MyLine> myLinesOfShift(Long shiftId, Long userId) {
        if (shiftId == null) {
            return new ArrayList<>();
        }
        return myLines(userId, settleService.listByShift(shiftId), statsService.afterSettleRefundsOfShift(shiftId),
                statsService.topupsOfShift(shiftId));
    }

    /** 某个人一段营业日里的提成明细，新的在前 */
    public List<MyLine> myLines(Long userId, DateRange range) {
        return myLines(userId, settleService.listByDates(range), statsService.afterSettleRefunds(range), statsService.topupsOf(range));
    }

    /**
     * 一行一行：每次结清里记在这个人名下的每一样酒分到多少业绩、挣了多少提成（跟提成表同一套算法：calc）；
     * 反结账冲回、结清后退款扣回的各是一行负数（从提成表的扣回明细里来）。加起来等于提成表上这个人的提成。
     * 0.6.4：会员卡扣的那一截不算（一行的业绩、提成是剔掉以后的）；归到这个人头上的会员充值一笔一行（kind topup），撤回的是一行负数（topup_undo）
     */
    private List<MyLine> myLines(Long userId, List<BarOrderSettleDO> records, List<BarRefundDO> refunds,
                                 List<BarMemberHook.TopupPerf> topups) {
        List<MyLine> out = new ArrayList<>();
        if (userId == null) {
            return out;
        }
        List<BarCommissionRuleDO> rules = ruleMapper.selectList(new LambdaQueryWrapperX<BarCommissionRuleDO>()
                .orderByAsc(BarCommissionRuleDO::getId));
        Map<Long, Boolean> owners = new HashMap<>();
        Predicate<Long> owner = id -> id != null && id != SELF_ORDER && owners.computeIfAbsent(id, permService::isOwner);
        for (BarOrderSettleDO s : records) {
            if (!BarSettleService.isSettle(s)) {
                continue;
            }
            BarCommissionRuleDO rule = ruleAt(rules, ruleTime(s));
            OrderCalc c = calc(s, rule, owner);
            Map<Long, BarCommissionRuleDO.Fixed> fixedMap = new HashMap<>();
            if (rule != null && rule.getProducts() != null) {
                rule.getProducts().forEach(f -> fixedMap.put(f.getProductId(), f));
            }
            int defRate = rule == null || rule.getRateBp() == null ? 0 : rule.getRateBp();
            for (BarShareService.ItemShare x : c.split.linesOf(userId)) {
                if (x.chargeQty() <= 0 && x.share() <= 0) {
                    continue;
                }
                MyLine l = new MyLine();
                l.setKind("sale");
                l.setName(x.productName());
                l.setQuantity(x.chargeQty());
                l.setTableNo(s.getTableNo());
                l.setAt(s.getOperatedAt());
                l.setAmount(c.split.perfOf(x.key()));
                l.setCommission(c.rowCommission.getOrDefault(x.key(), 0));
                BarCommissionRuleDO.Fixed fp = !x.isSet() && x.productId() != null ? fixedMap.get(x.productId()) : null;
                l.setFixed(fp != null && !fp.isRateMode());
                l.setRateBp(fp != null && fp.isRateMode() ? (fp.getRateBp() == null ? 0 : fp.getRateBp()) : defRate);
                out.add(l);
            }
            // 1.1.2 #10：双轨促销员提成明细行（不挤占服务员原有 sale 行）
            for (PromoRow pr : c.promoRows) {
                if (!userId.equals(pr.promoterId())) {
                    continue;
                }
                MyLine pl = new MyLine();
                pl.setKind("promo_sale");
                pl.setName(pr.productName());
                pl.setQuantity(pr.chargeQty());
                pl.setTableNo(s.getTableNo());
                pl.setAt(s.getOperatedAt());
                pl.setAmount(pr.rowPerf());
                pl.setCommission(pr.commission());
                pl.setFixed(pr.mode() == 1);
                pl.setRateBp(pr.rateBp());
                pl.setPromoMode(pr.mode());
                out.add(pl);
            }
        }
        for (BarMemberHook.TopupPerf t : topups) {
            if (!userId.equals(t.staffId())) {
                continue;
            }
            BarCommissionRuleDO rule = ruleAt(rules, t.ruleAt());
            MyLine l = new MyLine();
            l.setKind(t.undo() ? "topup_undo" : "topup");
            l.setName(topupName(t));
            l.setQuantity(1);
            l.setTableNo(t.tableNo());
            l.setAt(t.at());
            l.setAmount(t.principal());
            l.setCommission(topupCommission(t, rule, owner.test(userId)));
            l.setRateBp(rule == null ? 0 : topupRateOf(rule));
            out.add(l);
        }
        for (Deduction d : sheet(records, refunds, List.of()).getDeductions()) {
            if (!userId.equals(d.getUserId())) {
                continue;
            }
            MyLine l = new MyLine();
            l.setKind(d.getKind());
            l.setName(d.getReason());
            l.setTableNo(d.getTableNo());
            l.setAt(d.getRefundedAt());
            l.setAmount(-d.getAmount());
            l.setCommission(-d.getCommission());
            out.add(l);
        }
        out.sort(Comparator.comparing(MyLine::getAt, Comparator.nullsLast(Comparator.reverseOrder())));
        return out;
    }

    @Data
    public static class MyLine {
        /** sale 卖出去的一样酒；refund 退款扣回；reopen 反结账冲回；0.6.4 topup 会员充值（业绩是本金）；topup_undo 撤回充值（负数） */
        private String kind;
        /** 酒名；扣回的是原因 */
        private String name;
        private int quantity;
        private String tableNo;
        private LocalDateTime at;
        /** 分到的业绩（扣回的是负数），单位：分 */
        private int amount;
        /** 提成（扣回的是负数），单位：分 */
        private int commission;
        /** 这款酒是按份固定提成的 */
        private boolean fixed;
        /** 按比例的那个比例，万分之几 */
        private int rateBp;
        /** 1.1.2 #10：促销提成模式（1固定 / 2比例 / 3固定+比例；仅 kind=promo_sale 有值） */
        private Integer promoMode;
    }

    /** 一笔充值（或者撤回）在明细里叫什么：会员充卡（陈总 8842）、撤回充卡（陈总 8842）。称呼没填就只写尾号 */
    public static String topupName(BarMemberHook.TopupPerf t) {
        String name = t.cardName() == null ? "" : t.cardName().trim();
        String tail = t.phoneTail() == null ? "" : t.phoneTail().trim();
        String who = name.isEmpty() ? tail : tail.isEmpty() ? name : name + " " + tail;
        return (t.undo() ? "撤回充卡" : "会员充卡") + (who.isEmpty() ? "" : "（" + who + "）");
    }

    /**
     * 一笔充值的提成（撤回的是负数）：本金 × 这一版规则的充值提成比例，四舍五入到分（见类开头第 14 条）。
     * rule 是按 t.ruleAt() 找的那一版（撤回的是原来那一笔充值那一刻的）；从没设过规则（rule 是空）、店主，都是 0
     */
    static int topupCommission(BarMemberHook.TopupPerf t, BarCommissionRuleDO rule, boolean owner) {
        if (rule == null || owner) {
            return 0;
        }
        return t.sign() * (int) roundDiv((long) Math.abs(t.principal()) * topupRateOf(rule), 10000);
    }

    /**
     * 0.6.4 这几笔充值、撤回各提多少（撤回的是负数），键是流水的编号。销售业绩排行（BarTeamRankService）用，
     * 跟提成表上是同一个算法（{@link #topupCommission}）
     */
    public Map<Long, Integer> topupCommissions(Collection<BarMemberHook.TopupPerf> topups) {
        Map<Long, Integer> out = new HashMap<>();
        if (topups == null || topups.isEmpty()) {
            return out;
        }
        List<BarCommissionRuleDO> rules = ruleMapper.selectList(new LambdaQueryWrapperX<BarCommissionRuleDO>()
                .orderByAsc(BarCommissionRuleDO::getId));
        Map<Long, Boolean> owners = new HashMap<>();
        for (BarMemberHook.TopupPerf t : topups) {
            boolean owner = t.staffId() != null && owners.computeIfAbsent(t.staffId(), permService::isOwner);
            out.put(t.txnId(), topupCommission(t, ruleAt(rules, t.ruleAt()), owner));
        }
        return out;
    }

    /**
     * 0.6.4 这几条结清记录里每一行的提成（销售业绩排行的明细用，跟提成表是同一套算法：calc）。键是结清记录的编号
     */
    public Map<Long, RowPay> rowPays(Collection<BarOrderSettleDO> settles) {
        Map<Long, RowPay> out = new HashMap<>();
        if (settles == null || settles.isEmpty()) {
            return out;
        }
        List<BarCommissionRuleDO> rules = ruleMapper.selectList(new LambdaQueryWrapperX<BarCommissionRuleDO>()
                .orderByAsc(BarCommissionRuleDO::getId));
        Map<Long, Boolean> owners = new HashMap<>();
        Predicate<Long> owner = id -> id != null && id != SELF_ORDER && owners.computeIfAbsent(id, permService::isOwner);
        for (BarOrderSettleDO s : settles) {
            OrderCalc c = calc(s, ruleAt(rules, ruleTime(s)), owner);
            out.put(s.getId(), new RowPay(c));
        }
        return out;
    }

    /** 一条结清记录里每一行的提成，和退款以后该扣回多少（包着 calc 的结果，只给读） */
    public static final class RowPay {
        private final OrderCalc calc;

        private RowPay(OrderCalc calc) {
            this.calc = calc;
        }

        /** 这一行结清时给的提成 */
        public int commission(long key) {
            return calc.rowCommission.getOrDefault(key, 0);
        }

        /** 这一行累计被算数的退款扣了 deducted，一共该扣回多少提成 */
        public int claw(long key, int deducted) {
            return calc.claw(key, deducted);
        }
    }

    /**
     * records 是这一段里的结清和反结账记录（按先后），refunds 是这一段里"结清之后才退"的钱，
     * topups 是这一段里的会员充值和撤回（0.6.4，见类开头第 14 条）
     */
    private Sheet sheet(List<BarOrderSettleDO> records, List<BarRefundDO> refunds, List<BarMemberHook.TopupPerf> topups) {
        Sheet sheet = new Sheet();
        if (records.isEmpty() && refunds.isEmpty() && topups.isEmpty()) {
            return sheet;
        }
        List<BarCommissionRuleDO> rules = ruleMapper.selectList(new LambdaQueryWrapperX<BarCommissionRuleDO>()
                .orderByAsc(BarCommissionRuleDO::getId));
        // 谁是店主：店主不算提成（客人自助是 0 号，不是任何人）
        Map<Long, Boolean> owners = new HashMap<>();
        Predicate<Long> owner = userId -> userId != null && userId != SELF_ORDER
                && owners.computeIfAbsent(userId, permService::isOwner);
        // 每一条结清记录算一遍：给每个人、每一行多少业绩、多少提成。键是结清记录的编号
        Map<Long, OrderCalc> calcs = new HashMap<>();

        // 一、这一段里的结清（加）和反结账（减）
        Map<Long, BarOrderSettleDO> reversed = reversedSettles(records);
        for (BarOrderSettleDO s : records) {
            OrderCalc c = calcOf(calcs, s, rules, owner);
            boolean reopen = BarSettleService.isReopen(s);
            int sign = reopen ? -1 : 1;
            c.weights.keySet().forEach(userId -> {
                // 0.6.4：他的酒全是会员卡扣的那一张不算他的单数（跟工作台一样，BarShareService.Split.counts）
                if (c.split.counts(userId)) {
                    Line line = sheet.line(userId);
                    line.orderCount += sign;
                    if (reopen) {
                        line.reopenCount++;
                    }
                }
            });
            BarOrderSettleDO original = reopen ? reversed.get(s.getRefId()) : null;
            c.staff.forEach((userId, st) -> {
                Line line = sheet.line(userId);
                if (!reopen) {
                    line.grossAmount += st.share;
                    line.rateCommission += st.rateCommission;
                    line.fixedCommission += st.fixedCommission;
                    line.fixedQuantity += st.fixedQuantity;
                    line.setCommission += st.setCommission;
                    line.setQuantity += st.setQuantity;
                    line.promoCommission += st.promoCommission;
                    line.promoQuantity += st.promoQuantity;
                    return;
                }
                // 反结账：份数直接减，钱记进"反结账冲回"（套餐提成与促销提成也在 commission() 里）
                line.fixedQuantity -= st.fixedQuantity;
                line.setQuantity -= st.setQuantity;
                line.promoQuantity -= st.promoQuantity;
                line.reopenAmount += st.share;
                line.reopenCommission += st.commission();
                if (st.share != 0 || st.commission() != 0) {
                    Deduction d = new Deduction();
                    d.setKind(KIND_REOPEN);
                    d.setSettleId(s.getId());
                    d.setOrderId(s.getOrderId());
                    d.setTableNo(s.getTableNo());
                    d.setClosedAt(original == null ? null : original.getOperatedAt());
                    d.setRefundedAt(s.getOperatedAt());
                    d.setReason(REOPEN_REASON);
                    d.setUserId(userId);
                    d.setAmount(st.share);
                    d.setCommission(st.commission());
                    sheet.deductions.add(d);
                }
            });
            c.products.forEach((productId, stat) -> {
                ProductStat total = sheet.products.computeIfAbsent(productId, k -> new ProductStat());
                total.quantity += sign * stat.quantity;
                total.commission += sign * stat.commission;
            });
            c.groupons.forEach((grouponId, stat) -> {
                ProductStat total = sheet.groupons.computeIfAbsent(grouponId, k -> new ProductStat());
                total.quantity += sign * stat.quantity;
                total.commission += sign * stat.commission;
            });
        }

        // 二、这一段里"结清之后才退"的钱：每一笔从哪几行扣了多少（跟工作台同一个扣法，BarStatsService.refundCuts），提成按行扣回
        for (BarStatsService.RefundCut cut : statsService.refundCuts(refunds).values()) {
            BarOrderSettleDO s = cut.settle();
            BarRefundDO refund = cut.refund();
            OrderCalc c = calcOf(calcs, s, rules, owner);
            // 0.6.4：只算"算数的退款"的累计（退回会员卡里的不扣业绩、不扣提成；cut.take() 对那种退款是空的）
            Map<Long, Integer> before = cut.replay().perfCumulativeBefore(refund.getId());
            Map<Long, Integer> after = cut.replay().perfCumulativeAfter(refund.getId());
            Map<Long, Integer> baseBefore = cut.replay().basePerfCumulativeBefore(refund.getId());
            Map<Long, Integer> baseAfter = cut.replay().basePerfCumulativeAfter(refund.getId());
            // 键是点单的人：[扣回的业绩, 扣回的提成]
            Map<Long, int[]> perUser = new LinkedHashMap<>();
            cut.take().forEach((key, back) -> {
                long userId = cut.replay().owners().getOrDefault(key, SELF_ORDER);
                int clawback = c.claw(key, after.getOrDefault(key, 0)) - c.claw(key, before.getOrDefault(key, 0));
                int[] x = perUser.computeIfAbsent(userId, k -> new int[2]);
                x[0] += back;
                x[1] += clawback;
            });
            // 1.1.2 #10 & 1.5.0 #13（P1-10）：双轨促销员提成独立按门槛前 basePerf 精准扣回，不因未满桌台门槛漏扣或被门槛放大误杀
            if (!c.rowPromoOwner.isEmpty()) {
                for (Map.Entry<Long, Long> pe : c.rowPromoOwner.entrySet()) {
                    long key = pe.getKey();
                    Long promoOwner = pe.getValue();
                    int promoClaw = c.clawPromo(key, baseAfter.getOrDefault(key, 0))
                            - c.clawPromo(key, baseBefore.getOrDefault(key, 0));
                    if (promoClaw > 0) {
                        int[] px = perUser.computeIfAbsent(promoOwner, k -> new int[2]);
                        px[1] += promoClaw;
                    }
                }
            }
            perUser.forEach((userId, x) -> {
                if (x[0] == 0 && x[1] == 0) {
                    return;
                }
                Line line = sheet.line(userId);
                line.refundAmount += x[0];
                line.clawback += x[1];
                Deduction d = new Deduction();
                d.setKind(KIND_REFUND);
                d.setRefundId(refund.getId());
                d.setSettleId(s.getId());
                d.setOrderId(refund.getOrderId());
                d.setTableNo(s.getTableNo());
                d.setClosedAt(s.getOperatedAt());
                d.setRefundedAt(refund.getRefundedAt());
                d.setReason(refund.getReason());
                d.setUserId(userId);
                d.setAmount(x[0]);
                d.setCommission(x[1]);
                sheet.deductions.add(d);
            });
        }
        // 三、0.6.4 这一段里的会员充值（加）和撤回（减）：本金算业绩归属员工的业绩，一笔算一单；提成按充值那一刻的规则
        for (BarMemberHook.TopupPerf t : topups) {
            if (t.staffId() == null) {
                continue;
            }
            Line line = sheet.line(t.staffId());
            line.orderCount += t.sign();
            line.topupCount += t.sign();
            line.topupAmount += t.principal();
            line.topupCommission += topupCommission(t, ruleAt(rules, t.ruleAt()), owner.test(t.staffId()));
        }
        // 按先后排；同一秒里退款在前、反结账在后，再按编号；同一笔里扣得多的人在前
        sheet.deductions.sort(Comparator.comparing(Deduction::getRefundedAt, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(d -> KIND_REOPEN.equals(d.getKind()) ? 1 : 0)
                .thenComparing(d -> d.getRefundId() != null ? d.getRefundId() : d.getSettleId(), Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(Comparator.comparingInt(Deduction::getAmount).reversed())
                .thenComparing(Deduction::getUserId, Comparator.nullsLast(Comparator.naturalOrder())));
        sheet.lines.forEach((userId, line) -> line.owner = owner.test(userId));
        return sheet;
    }

    /** 这几条反结账记录冲掉的是哪几条结清记录（明细里要写那次结清是几点结的）。键是结清记录的编号 */
    private Map<Long, BarOrderSettleDO> reversedSettles(List<BarOrderSettleDO> records) {
        Set<Long> refIds = new HashSet<>();
        records.stream().filter(BarSettleService::isReopen).map(BarOrderSettleDO::getRefId)
                .filter(Objects::nonNull).forEach(refIds::add);
        Map<Long, BarOrderSettleDO> map = new HashMap<>();
        if (!refIds.isEmpty()) {
            settleMapper.selectList(new LambdaQueryWrapperX<BarOrderSettleDO>().in(BarOrderSettleDO::getId, refIds))
                    .forEach(s -> map.put(s.getId(), s));
        }
        return map;
    }

    private static OrderCalc calcOf(Map<Long, OrderCalc> calcs, BarOrderSettleDO s, List<BarCommissionRuleDO> rules,
                                    Predicate<Long> owner) {
        return calcs.computeIfAbsent(s.getId(), k -> calc(s, ruleAt(rules, ruleTime(s)), owner));
    }

    /**
     * 一条结清记录（或者反结账记录：它是那次结清的原样抄件，算出来一模一样）：每个人、每一行摊到多少业绩、挣了多少提成。
     * 只看这条记录存下的样子。摊法只在 BarShareService.split 里；这里只在它分好的每一行上按规则算提成（见类开头第 2、3、7、8 条）
     */
    private static OrderCalc calc(BarOrderSettleDO s, BarCommissionRuleDO rule, Predicate<Long> owner) {
        OrderCalc c = new OrderCalc();
        BarShareService.Split split = BarShareService.split(s);
        c.split = split;
        c.weights.putAll(split.weights());
        int rateBp = rule == null || rule.getRateBp() == null ? 0 : rule.getRateBp();
        Map<Long, BarCommissionRuleDO.Fixed> fixed = new HashMap<>();
        if (rule != null && rule.getProducts() != null) {
            rule.getProducts().forEach(f -> fixed.put(f.getProductId(), f));
        }
        Map<Long, Integer> fixedSets = new HashMap<>();
        if (rule != null && rule.getGroupons() != null) {
            rule.getGroupons().forEach(f -> fixedSets.put(f.getGrouponId(), f.getAmount()));
        }
        split.byUser().keySet().forEach(userId -> {
            StaffCalc st = new StaffCalc();
            // 0.6.4：业绩是剔掉会员卡扣的那一截以后的（见类开头第 13 条）；没扣过卡的单跟分到的一样
            st.share = split.perfByUser().getOrDefault(userId, 0);
            c.staff.put(userId, st);
            // 客人自助、店主不算提成（份数照算；先于分桶剔除防止店主行抢走员工舍入 1 分）
            boolean self = userId == SELF_ORDER;
            boolean paid = !self && !owner.test(userId);
            // 1.0.5 Batch 4A（5A）：按 (staffId, appliedRateBp) 分桶汇总后 allocate 摊回每行，
            // 保证全店默认比例与单品比例提成 100% 统一恒等，且 rateBp=0 明确为 0% 不回退全店比例
            Map<Integer, Map<Long, Integer>> rateBuckets = new LinkedHashMap<>();
            Map<Long, Long> prodRateRowOwnerProd = new HashMap<>();
            for (BarShareService.ItemShare x : split.linesOf(userId)) {
                int charged = x.chargeQty();
                // rowShare 是这一行分到的真金白银（给不给整份看它）；rowPerf 是其中算数的那一份（按比例的提成、按份给的打几成看它）
                int rowShare = x.share();
                int rowPerf = split.perfOf(x.key());
                if (x.isSet()) {
                    // 团购套餐那一行：单设了的按份给，没单设的跟别的酒一起按全店比例
                    ProductStat stat = x.grouponId() == null ? new ProductStat()
                            : c.groupons.computeIfAbsent(x.grouponId(), k -> new ProductStat());
                    stat.quantity += Math.max(charged, 0);
                    Integer perSet = x.grouponId() == null ? null : fixedSets.get(x.grouponId());
                    if (perSet == null) {
                        if (rateBp > 0) {
                            rateBuckets.computeIfAbsent(rateBp, k -> new LinkedHashMap<>()).put(x.key(), rowPerf);
                        }
                    } else if (perSet > 0 && rowShare > 0 && charged > 0 && !self) {
                        // 每份填 0 的套餐是"不算提成"，既不按比例，也不算进套餐份数
                        st.setQuantity += charged;
                        if (paid) {
                            int v = perfPart((long) perSet * charged, rowPerf, rowShare);
                            st.setCommission += v;
                            stat.commission += v;
                            c.rowCommission.merge(x.key(), v, Integer::sum);
                        }
                    }
                    continue;
                }
                ProductStat stat = c.products.computeIfAbsent(x.productId(), k -> new ProductStat());
                stat.quantity += Math.max(charged, 0);
                BarCommissionRuleDO.Fixed fp = fixed.get(x.productId());
                if (fp == null) {
                    if (rateBp > 0) {
                        rateBuckets.computeIfAbsent(rateBp, k -> new LinkedHashMap<>()).put(x.key(), rowPerf);
                    }
                } else if (fp.isRateMode()) {
                    int pRate = fp.getRateBp() == null ? 0 : fp.getRateBp();
                    if (pRate > 0) {
                        rateBuckets.computeIfAbsent(pRate, k -> new LinkedHashMap<>()).put(x.key(), rowPerf);
                        prodRateRowOwnerProd.put(x.key(), x.productId());
                    }
                } else {
                    Integer perUnit = fp.getAmount();
                    if (perUnit != null && perUnit > 0 && rowShare > 0 && charged > 0 && !self) {
                        // 每份填 0 的酒款是"不算提成"，既不按比例，也不算进指定酒款的份数；打了折也给整份
                        st.fixedQuantity += charged;
                        if (paid) {
                            int v = perfPart((long) perUnit * charged, rowPerf, rowShare);
                            st.fixedCommission += v;
                            stat.commission += v;
                            c.rowCommission.merge(x.key(), v, Integer::sum);
                        }
                    }
                }
            }
            if (paid) {
                for (Map.Entry<Integer, Map<Long, Integer>> bucket : rateBuckets.entrySet()) {
                    int appliedBp = bucket.getKey();
                    Map<Long, Integer> rows = bucket.getValue();
                    long bucketBase = rows.values().stream().mapToLong(Integer::longValue).sum();
                    if (bucketBase <= 0 || appliedBp <= 0) {
                        continue;
                    }
                    int bucketComm = (int) Math.min(Integer.MAX_VALUE, roundDiv(bucketBase * (long) appliedBp, 10000L));
                    st.rateCommission += bucketComm;
                    BarShareService.allocate(bucketComm, rows).forEach((key, v) -> {
                        c.rowCommission.merge(key, v, Integer::sum);
                        Long pid = prodRateRowOwnerProd.get(key);
                        if (pid != null) {
                            c.products.computeIfAbsent(pid, k -> new ProductStat()).commission += v;
                        }
                    });
                }
            }
        });
        // 1.1.2 #10：双轨促销员提成（完全独立于服务员原有提成，服务员照拿，促销员另算固定额和/或比例）
        List<BarOrderSettleDO.Item> sItems = s.getItems();
        if (sItems != null) {
            for (int i = 0; i < sItems.size(); i++) {
                BarOrderSettleDO.Item item = sItems.get(i);
                if (item == null || item.getPromoterId() == null) {
                    continue;
                }
                if (BarOrderItemDO.kindOf(item.getKind()) != BarOrderItemDO.KIND_NORMAL) {
                    continue;
                }
                long key = BarShareService.key(item, i);
                BarShareService.ItemShare x = split.byKey().get(key);
                if (x == null) {
                    continue;
                }
                int charged = x.chargeQty();
                int rowShare = x.share();
                // 1.5.0 #13（P1-10）：双轨促销员提成取门槛前 K1 有效业绩 basePerf，绝不被桌台满额起算门槛误伤
                int rowPerf = split.basePerfOf(key);
                int pMode = item.getPromoCommMode() == null ? 0 : item.getPromoCommMode();
                int pAmt = item.getPromoCommAmount() == null ? 0 : Math.max(0, item.getPromoCommAmount());
                int pRate = item.getPromoCommRateBp() == null ? 0 : Math.max(0, item.getPromoCommRateBp());
                if (charged <= 0 || rowShare <= 0 || pMode <= 0) {
                    continue;
                }
                long promoterId = item.getPromoterId();
                boolean paidPromoter = promoterId != SELF_ORDER && !owner.test(promoterId);
                int pComm = 0;
                if (paidPromoter) {
                    int fixedPart = ((pMode == 1 || pMode == 3) && pAmt > 0)
                            ? perfPart((long) pAmt * charged, rowPerf, rowShare) : 0;
                    int ratePart = ((pMode == 2 || pMode == 3) && pRate > 0 && rowPerf > 0)
                            ? (int) Math.min(Integer.MAX_VALUE, roundDiv((long) rowPerf * pRate, 10000L)) : 0;
                    pComm = (int) Math.min(Integer.MAX_VALUE, (long) fixedPart + ratePart);
                }
                StaffCalc pst = c.staff.computeIfAbsent(promoterId, k -> new StaffCalc());
                pst.promoQuantity += charged;
                pst.promoCommission += pComm;
                if (pComm > 0) {
                    c.rowPromoOwner.put(key, promoterId);
                    c.rowPromoCommission.put(key, pComm);
                }
                c.promoRows.add(new PromoRow(key, promoterId, item.getProductName(), charged, rowPerf, pComm, pMode, pAmt, pRate));
            }
        }
        return c;
    }

    /**
     * 按份给的提成 v，只给算数的那几成（0.6.4，见类开头第 13 条）：v × 算数的 ÷ 分到的，四舍五入。
     * 没扣过卡的单（算数的 = 分到的）原样给整份
     */
    private static int perfPart(long v, int rowPerf, int rowShare) {
        if (v <= 0) {
            return 0;
        }
        if (rowPerf >= rowShare || rowShare <= 0) {
            return (int) Math.min(Integer.MAX_VALUE, v);
        }
        long p = Math.max(rowPerf, 0);
        if (p == 0) {
            return 0;
        }
        long res;
        if (v <= Long.MAX_VALUE / p) {
            res = roundDiv(v * p, rowShare);
        } else {
            java.math.BigInteger num = java.math.BigInteger.valueOf(v)
                    .multiply(java.math.BigInteger.valueOf(p))
                    .add(java.math.BigInteger.valueOf(rowShare / 2L));
            res = num.divide(java.math.BigInteger.valueOf(rowShare))
                    .min(java.math.BigInteger.valueOf(Integer.MAX_VALUE))
                    .longValue();
        }
        return (int) Math.min(Integer.MAX_VALUE, res);
    }

    /** 这条记录按哪个时刻生效的规则算：这张单第一次结清的那一刻 */
    static LocalDateTime ruleTime(BarOrderSettleDO s) {
        return s.getRuleAt() != null ? s.getRuleAt() : s.getOperatedAt();
    }

    /** 某个时刻用哪一版规则：这个时刻之前（含）生效的最后一版 */
    static BarCommissionRuleDO ruleAt(List<BarCommissionRuleDO> rules, LocalDateTime at) {
        BarCommissionRuleDO hit = null;
        if (at != null) {
            for (BarCommissionRuleDO rule : rules) {
                if (!rule.getEffectiveFrom().isAfter(at)) {
                    hit = rule;
                }
            }
        }
        return hit;
    }

    /** 四舍五入的整数除法（a >= 0, b > 0，商余拆算杜绝 2*a 溢出 long） */
    public static long roundDiv(long a, long b) {
        if (a <= 0L || b <= 0L) {
            return 0L;
        }
        long q = a / b;
        long r = a % b;
        return q + (r >= b - r ? 1L : 0L);
    }

    private static final class OrderCalc {
        /** 这条记录怎么摊（BarShareService.split） */
        BarShareService.Split split;
        /** 每个人收钱的酒（含团购套餐那一行）一共多少钱。单数只算大于 0 的 */
        final Map<Long, Integer> weights = new HashMap<>();
        final Map<Long, StaffCalc> staff = new HashMap<>();
        final Map<Long, ProductStat> products = new HashMap<>();
        /** 每个团购套餐卖了几份、按份提了多少。键是团购项目的编号 */
        final Map<Long, ProductStat> groupons = new HashMap<>();
        /** 每一行的提成：按比例摊回来的 + 指定酒款、套餐按份给的。键是行（BarShareService.ItemShare.key）。退款按行扣回用 */
        final Map<Long, Integer> rowCommission = new HashMap<>();
        /** 1.1.2 #10：每一行的双轨促销员归属与促销提成（退款按行扣回用） */
        final Map<Long, Long> rowPromoOwner = new HashMap<>();
        final Map<Long, Integer> rowPromoCommission = new HashMap<>();
        final List<PromoRow> promoRows = new ArrayList<>();

        /**
         * 这一行累计被（算数的退款）扣了 deducted，一共该扣回多少提成：这一行的提成 × min(累计被扣的, 它算数的那一份) ÷ 它算数的那一份，
         * 四舍五入。扣完为止不多扣；这一行没有算数的钱、没有提成的是 0。没扣过卡的单，算数的那一份就是分到的，跟原来一样
         */
        int claw(long key, int deducted) {
            int commission = rowCommission.getOrDefault(key, 0);
            int share = split.perfOf(key);
            if (commission <= 0 || share <= 0 || deducted <= 0) {
                return 0;
            }
            return (int) roundDiv((long) commission * Math.min(deducted, share), share);
        }

        int clawPromo(long key, int deducted) {
            int commission = rowPromoCommission.getOrDefault(key, 0);
            int share = split.basePerfOf(key);
            if (commission <= 0 || share <= 0 || deducted <= 0) {
                return 0;
            }
            return (int) roundDiv((long) commission * Math.min(deducted, share), share);
        }
    }

    private record PromoRow(long key, long promoterId, String productName, int chargeQty, int rowPerf,
                            int commission, int mode, int amount, int rateBp) {}

    private static class StaffCalc {
        /** 这次结清摊到这个人头上的业绩 */
        int share;
        int rateCommission;
        int fixedCommission;
        int fixedQuantity;
        /** 单设了的团购套餐的提成、份数 */
        int setCommission;
        int setQuantity;
        /** 1.1.2 #10：双轨促销员提成与份数 */
        int promoCommission;
        int promoQuantity;

        /** 这次结清给这个人的提成：按比例的 + 指定酒款的 + 套餐的 + 促销品的。反结账冲回按它算 */
        int commission() {
            return rateCommission + fixedCommission + setCommission + promoCommission;
        }
    }

    /** 一段时间（或一班）的业绩和提成 */
    @Data
    public static class Sheet {
        /** 键是员工编号；0 是客人自己扫码点的（客人自助） */
        private final Map<Long, Line> lines = new HashMap<>();
        /** 扣回的明细（退款扣回、反结账冲回），按先后 */
        private final List<Deduction> deductions = new ArrayList<>();
        /** 每款酒这段时间卖了几份（含店主卖的）、按固定金额提了多少（不含店主）（反结账冲掉的减掉）。键是酒款编号。团购套餐不在这里，套餐里的杯也不算 */
        private final Map<Long, ProductStat> products = new HashMap<>();
        /** 每个团购套餐这段时间卖了几份、按份提了多少（反结账冲掉的减掉，退款不减）。键是团购项目的编号 */
        private final Map<Long, ProductStat> groupons = new HashMap<>();

        Line line(Long userId) {
            return lines.computeIfAbsent(userId, k -> new Line());
        }

        public Line of(Long userId) {
            return lines.getOrDefault(userId, new Line());
        }
    }

    /**
     * 一个人的一行。金额单位都是分。
     * 单数、指定酒款份数、套餐份数是净数（结清的减掉反结账冲掉的）；钱分开记：结清的、退款扣回的、反结账冲回的，最后一栏是净数
     */
    @Data
    public static class Line {
        /** 是不是店主：业绩、份数照算，提成几栏都是 0（不计提成） */
        private boolean owner;
        /** 单数：结清记录里有这个人收钱的酒的条数，反结账冲掉的减掉 */
        private int orderCount;
        /** 结清的单摊到这个人头上的应收 */
        private int grossAmount;
        /** 结清之后退款，从业绩里扣回的 */
        private int refundAmount;
        /** 按比例算的提成（结清的） */
        private int rateCommission;
        /** 指定酒款的提成（结清的） */
        private int fixedCommission;
        /** 指定酒款卖了几份：结清的减掉反结账冲掉的 */
        private int fixedQuantity;
        /** 团购套餐的提成（结清的）：规则里单设了每份金额的套餐，每份 × 份数 */
        private int setCommission;
        /** 单设了每份金额的团购套餐卖了几份：结清的减掉反结账冲掉的（每份填 0 的不算） */
        private int setQuantity;
        /** 退款扣回的提成 */
        private int clawback;
        /** 反结账冲掉了几次 */
        private int reopenCount;
        /** 反结账冲回的业绩（正数，从业绩里减掉） */
        private int reopenAmount;
        /** 反结账冲回的提成（正数，从提成里减掉） */
        private int reopenCommission;
        /** 0.6.4 会员充值的本金（撤回的减掉）：算进业绩 */
        private int topupAmount;
        /** 0.6.4 会员充值的笔数（撤回的减掉）：已经含在单数里 */
        private int topupCount;
        /** 0.6.4 会员充值的提成（撤回的减掉）：算进提成 */
        private int topupCommission;
        /** 1.1.2 #10：促销员促销品提成（结清的）与净份数（结清减反结账） */
        private int promoCommission;
        private int promoQuantity;

        /** 业绩 = 结清的 − 退款扣回的 − 反结账冲回的 + 会员充值的本金。跟工作台上的业绩是同一个数 */
        public int getAmount() {
            return grossAmount - refundAmount - reopenAmount + topupAmount;
        }

        /** 提成 = 按比例的 + 指定酒款的 + 套餐的 + 促销品的 − 退款扣回的 − 反结账冲回的 + 会员充值的 */
        public int getCommission() {
            return rateCommission + fixedCommission + setCommission + promoCommission - clawback - reopenCommission + topupCommission;
        }
    }

    /** 一笔退款、或者一次反结账，在一个人头上扣了多少 */
    @Data
    public static class Deduction {
        /** refund 退款扣回；reopen 反结账冲回 */
        private String kind;
        /** 哪一笔退款。反结账冲回的是空 */
        private Long refundId;
        /** 退款扣回的：从哪一条结清记录里扣；反结账冲回的：那一条反结账记录 */
        private Long settleId;
        private Long orderId;
        private String tableNo;
        /** 被扣的那次结清是什么时候结的 */
        private LocalDateTime closedAt;
        /** 退款或者反结账的时间 */
        private LocalDateTime refundedAt;
        /** 退款的原因；反结账冲回的写"反结账" */
        private String reason;
        private Long userId;
        /** 扣回的业绩 */
        private int amount;
        /** 扣回的提成 */
        private int commission;
    }

    @Data
    public static class ProductStat {
        /** 卖了几份（收了钱的，含店主卖的；反结账冲掉的减掉） */
        private int quantity;
        /** 按固定金额提了多少（不含店主；反结账冲掉的减掉） */
        private int commission;
    }

}
