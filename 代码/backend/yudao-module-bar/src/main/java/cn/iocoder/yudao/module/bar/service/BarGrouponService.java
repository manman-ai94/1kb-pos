package cn.iocoder.yudao.module.bar.service;

import cn.hutool.core.collection.CollUtil;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarGrouponDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarGrouponDO.Line;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarGrouponDO.SpecPick;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarProductDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarGrouponMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarProductMapper;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 团购项目（整改 C）：老板在店铺后台酒单页的"团购"里建好，点单页点套餐、结账页"团购券"记券时选。
 *
 * 是什么：
 * - 两种。套餐：平台上卖的"双人特调 99 元"，到店换几杯酒，price 是团购价。代金券："58 代 100"，客人花 58（售价，price）买、
 *   到店抵 100（券面，face）。类型建好以后不能改，要改就删了重建。
 * - 一条只属于一个平台：美团（含大众点评）或抖音。同一个套餐两边都卖的建两条：两边价钱常常不一样，以后接平台自动核销也是一个平台一个编号。
 *
 * 套餐里有什么（contents），一行一组：这一组几杯（qty）、哪几款酒（productIds）。
 * - 一款就是固定的；几款就是"任选"，点的时候店员挑够这一组的杯数（可以重复挑同一款）。同一款酒可以出现在几组里。
 * - 固定的那一组可以指定规格（specs，比如酒单上用规格分"单杯""整瓶"的酒，套餐里写"整瓶"）：保存时核对这款酒现在有这个规格。
 *   任选的组不能指定，点的时候按默认规格。没指定的就是默认规格：每组取第一个不加价的选项，没有不加价的就取第一个；加价一律不收（见 BarOrderService）。
 * - names 是保存时的酒名，跟 productIds 一一对应，由这里照酒单填，不认前端传的：酒单上后来改了名，后台还认得出原来是哪款。
 * - 卖多少钱只认 price；"原价"（{@link #listPrice}）是按现在的酒单价算出来给人看的，不存。
 *
 * 限制：名称 1 到 16 个字，同一个平台里不重名（不同平台可以同名）；团购价、售价、券面都大于 0、最多 10 万元，券面不能比售价低；
 * 套餐 1 到 10 组，每组 1 到 20 杯，任选一组最多 20 款、不重复；内容里的酒必须是本店酒单上的（沽清、下架的也能放，点套餐时才报）；
 * 一家店最多 100 条（停用的也算，删掉的不算）。
 *
 * 停用和删除：
 * - 停用：点单页、结账面板里都选不到；已经点在单上的套餐照常收券、结清。停用以后客人手里还没用的券只能记"手填"，
 *   所以平台上下架了、但客人手里还有没过期的券时，先别停用。
 * - 删除：标记删除。旧单、旧收款上抄着名字和平台，照样显示。
 * - 酒单上删一款酒时，它要是在没删的套餐里（停用的也算），拦住并说出是哪个套餐（{@link #setsUsing}，BarCatalogService.deleteProduct 调）：
 *   不拦的话，老板删了酒，晚上店员点这个套餐才报错。沽清、下架不拦，点这个套餐时才报"已沽清或下架"。
 *
 * 谁能管（门在控制器上）：看列表登录了就能看（点单页、结账页要用）；建、改、停用、删要"后台管理"（BarRoles.ADMIN，跟酒单的增删改同一道）。
 * 平台进店只能看：改的请求在 BarVisitGuard 就被拦下了。
 *
 * 这是免费核心，不属于任何增值模块，没有 moduleService.require：它是堵"把现金记成团购券"的口子的，收费的话没开通的店口子还开着。
 * 点单（BarOrderService）、收券（BarPayService）直接读 BarGrouponMapper，不调这里；这里的静态方法哪里都能直接用。
 */
@Service
public class BarGrouponService {

    /** 一家店最多几条（停用的也算，删掉的不算） */
    private static final int LIMIT = 100;
    /** 名称最多几个字 */
    private static final int NAME_MAX = 16;
    /** 团购价、售价、券面最多 10 万元，单位：分 */
    private static final int MONEY_MAX = 10_000_000;
    /** 套餐最多几组 */
    private static final int LINES_MAX = 10;
    /** 每组最多几杯 */
    private static final int QTY_MAX = 20;
    /** 任选一组最多几款 */
    private static final int PICKS_MAX = 20;

    @Resource
    private BarGrouponMapper grouponMapper;
    @Resource
    private BarProductMapper productMapper;

    // ========== 查 ==========

    /** 本店全部的团购项目（停用的也在，删掉的不在），按平台、排序、编号 */
    public List<BarGrouponDO> getList() {
        return grouponMapper.selectList(new LambdaQueryWrapperX<BarGrouponDO>()
                .orderByAsc(BarGrouponDO::getPlatform).orderByAsc(BarGrouponDO::getSort).orderByAsc(BarGrouponDO::getId));
    }

    /**
     * 哪些没删的套餐用到了这款酒（停用的也算）。一家店最多 100 条，全取出来在这里筛，不在数据库里拼 JSON 的查法。
     * 酒单上删酒之前查（BarCatalogService.deleteProduct）
     */
    public List<BarGrouponDO> setsUsing(Long productId) {
        if (productId == null) {
            return List.of();
        }
        return grouponMapper.selectList(BarGrouponDO::getType, BarGrouponDO.TYPE_SET).stream()
                .filter(g -> g.getContents() != null && g.getContents().stream()
                        .anyMatch(line -> line != null && line.getProductIds() != null && line.getProductIds().contains(productId)))
                .sorted(Comparator.comparing(BarGrouponDO::getPlatform).thenComparing(BarGrouponDO::getSort).thenComparing(BarGrouponDO::getId))
                .toList();
    }

    /** 这几条套餐里用到的酒，现在的样子（算原价用）。酒单上删掉的、别家店的查不到 */
    public Map<Long, BarProductDO> productsOf(Collection<BarGrouponDO> groupons) {
        Set<Long> ids = new HashSet<>();
        for (BarGrouponDO g : groupons) {
            if (g.getContents() == null) {
                continue;
            }
            for (Line line : g.getContents()) {
                if (line != null && line.getProductIds() != null) {
                    line.getProductIds().stream().filter(Objects::nonNull).forEach(ids::add);
                }
            }
        }
        return loadProducts(ids);
    }

    // ========== 建、改、停用、删 ==========

    /** 新建一条。不传启用就是启用着的，不传排序是 0 */
    public Long create(BarGrouponDO input) {
        if (grouponMapper.selectCount() >= LIMIT) {
            throw exception(GROUPON_TOO_MANY);
        }
        BarGrouponDO row = clean(input, null);
        row.setEnabled(input.getEnabled() == null || input.getEnabled());
        row.setSort(input.getSort() == null ? 0 : input.getSort());
        grouponMapper.insert(row);
        return row.getId();
    }

    /**
     * 改一条：平台、名称、价钱、券面、内容整条覆盖；启用、排序不传就不变。类型不能改（不传就是原来的），
     * 改了报"建好以后不能改类型，删了重建"。已经点在单上的、已经记了的券都是下单、记券那一刻抄下来的，改了不影响
     */
    public void update(BarGrouponDO input) {
        BarGrouponDO old = require(input.getId());
        if (input.getType() != null && !input.getType().equals(old.getType())) {
            throw invalid("建好以后不能改类型，删了重建");
        }
        input.setType(old.getType());
        BarGrouponDO row = clean(input, old.getId());
        row.setId(old.getId());
        if (input.getEnabled() != null) {
            row.setEnabled(input.getEnabled());
        }
        if (input.getSort() != null) {
            row.setSort(input.getSort());
        }
        // 类型不变，所以套餐的券面、代金券的内容一直是空的，按编号改（空的字段不动）不会留下别的类型的数
        grouponMapper.updateById(row);
    }

    /** 启用或停用。停用了点单页、结账面板里都选不到；已经点在单上的照常收券、结清 */
    public void setEnabled(Long id, boolean enabled) {
        BarGrouponDO old = require(id);
        BarGrouponDO update = new BarGrouponDO();
        update.setId(old.getId());
        update.setEnabled(enabled);
        grouponMapper.updateById(update);
    }

    /** 删一条（标记删除）。旧单、旧收款上抄着名字，照样显示 */
    public void delete(Long id) {
        BarGrouponDO old = require(id);
        grouponMapper.deleteById(old.getId());
    }

    private BarGrouponDO require(Long id) {
        BarGrouponDO groupon = id == null ? null : grouponMapper.selectById(id);
        if (groupon == null) {
            throw exception(GROUPON_NOT_EXISTS);
        }
        return groupon;
    }

    /** 把填进来的一条查一遍、理干净：只留下它那种类型用得上的数，酒名照酒单填 */
    private BarGrouponDO clean(BarGrouponDO in, Long selfId) {
        Integer platform = in.getPlatform();
        if (platform == null || (platform != BarGrouponDO.PLATFORM_MEITUAN && platform != BarGrouponDO.PLATFORM_DOUYIN)) {
            throw invalid("请选美团还是抖音");
        }
        Integer type = in.getType();
        if (type == null || (type != BarGrouponDO.TYPE_SET && type != BarGrouponDO.TYPE_VOUCHER)) {
            throw invalid("请选套餐还是代金券");
        }
        // 前后的空白（含全角空格）去掉；按字数算（跟数据库 varchar(16) 一样，一个表情也算一个字）
        String name = in.getName() == null ? "" : in.getName().strip();
        if (name.isEmpty() || name.codePointCount(0, name.length()) > NAME_MAX) {
            throw invalid("名称填 1 到 " + NAME_MAX + " 个字");
        }
        // 同一个平台里不重名（比的是数据库的排序规则，大小写不同也算同名）；删掉的不算
        boolean taken = grouponMapper.selectList(BarGrouponDO::getPlatform, platform, BarGrouponDO::getName, name).stream()
                .anyMatch(g -> !g.getId().equals(selfId));
        if (taken) {
            throw exception(GROUPON_NAME_DUPLICATE, platformName(platform));
        }
        boolean isSet = type == BarGrouponDO.TYPE_SET;
        String priceName = isSet ? "团购价" : "售价";
        checkMoney(in.getPrice(), priceName);

        BarGrouponDO row = new BarGrouponDO();
        row.setPlatform(platform);
        row.setType(type);
        row.setName(name);
        row.setPrice(in.getPrice());
        if (isSet) {
            row.setContents(cleanContents(in.getContents()));
        } else {
            checkMoney(in.getFace(), "券面");
            if (in.getFace() < in.getPrice()) {
                throw invalid("券面不能比售价低");
            }
            row.setFace(in.getFace());
        }
        return row;
    }

    /** 金额：要填、大于 0、最多 10 万元（单位：分；带小数的在读请求时就被拒了） */
    private static void checkMoney(Integer cents, String what) {
        if (cents == null) {
            throw invalid("请填" + what);
        }
        if (cents <= 0) {
            throw invalid(what + "要大于 0");
        }
        if (cents > MONEY_MAX) {
            throw invalid(what + "最多 10 万元");
        }
    }

    /** 套餐的内容：查一遍，酒名照酒单填上，规格只留固定的那一组指定的 */
    private List<Line> cleanContents(List<Line> lines) {
        if (lines == null || lines.isEmpty()) {
            throw invalid("套餐里至少要有一组酒");
        }
        if (lines.size() > LINES_MAX) {
            throw invalid("套餐最多 " + LINES_MAX + " 组");
        }
        Set<Long> ids = new HashSet<>();
        for (Line line : lines) {
            if (line == null || line.getQty() == null || line.getQty() < 1 || line.getQty() > QTY_MAX) {
                throw invalid("每组 1 到 " + QTY_MAX + " 杯");
            }
            if (CollUtil.isEmpty(line.getProductIds()) || line.getProductIds().contains(null)) {
                throw invalid("每组至少选一款酒");
            }
            if (line.getProductIds().size() > PICKS_MAX) {
                throw invalid("任选一组最多 " + PICKS_MAX + " 款");
            }
            ids.addAll(line.getProductIds());
        }
        // 酒必须是本店酒单上的：酒单上删掉的、别家店的编号在这里查不到；严禁团购套餐嵌套店内商品套餐
        Map<Long, BarProductDO> products = loadProducts(ids);
        if (products.size() != ids.size()) {
            throw invalid("有的酒已经不在酒单上了，刷新后再试");
        }
        for (BarProductDO p : products.values()) {
            if (Objects.equals(p.getProductType(), BarProductDO.TYPE_COMBO)) {
                throw exception(COMBO_NESTING_FORBIDDEN);
            }
        }
        List<Line> cleaned = new ArrayList<>();
        for (Line line : lines) {
            Set<Long> seen = new HashSet<>();
            for (Long id : line.getProductIds()) {
                if (!seen.add(id)) {
                    throw invalid("同一组里 " + products.get(id).getName() + " 选了两次");
                }
            }
            boolean fixed = line.getProductIds().size() == 1;
            List<SpecPick> specs = CollUtil.isEmpty(line.getSpecs()) ? null : line.getSpecs();
            if (specs != null && !fixed) {
                throw invalid("任选的组不能指定规格");
            }
            Line out = new Line();
            out.setQty(line.getQty());
            out.setProductIds(new ArrayList<>(line.getProductIds()));
            out.setNames(line.getProductIds().stream().map(id -> products.get(id).getName()).collect(Collectors.toList()));
            out.setSpecs(specs == null ? null : cleanSpecs(products.get(line.getProductIds().get(0)), specs));
            cleaned.add(out);
        }
        return cleaned;
    }

    /**
     * 固定的那一组指定的规格：这款酒现在得有这一组、这个选项；同一组规格只能选一个。
     * 跟酒单上的规格名原样比、原样存（不去空格）：点套餐时也是原样拿它去对酒单（见 BarOrderService）
     */
    private static List<SpecPick> cleanSpecs(BarProductDO product, List<SpecPick> picks) {
        List<SpecPick> out = new ArrayList<>();
        Set<String> groups = new HashSet<>();
        for (SpecPick pick : picks) {
            String group = pick == null ? null : pick.getGroup();
            String option = pick == null ? null : pick.getOption();
            if (group == null || group.isBlank() || option == null || option.isBlank()) {
                throw invalid("请选 " + product.getName() + " 的规格");
            }
            if (!groups.add(group)) {
                throw invalid(product.getName() + " 的「" + group + "」只能选一个");
            }
            boolean has = product.getSpecs() != null && product.getSpecs().stream()
                    .filter(g -> g != null && group.equals(g.getName()) && g.getOptions() != null)
                    .anyMatch(g -> g.getOptions().stream().anyMatch(o -> o != null && option.equals(o.getName())));
            if (!has) {
                throw invalid(product.getName() + " 没有这个规格：" + option);
            }
            SpecPick clean = new SpecPick();
            clean.setGroup(group);
            clean.setOption(option);
            out.add(clean);
        }
        return out;
    }

    private Map<Long, BarProductDO> loadProducts(Collection<Long> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        return productMapper.selectList(BarProductDO::getId, ids).stream()
                .collect(Collectors.toMap(BarProductDO::getId, Function.identity(), (a, b) -> a));
    }

    private static ServiceException invalid(String message) {
        return exception(GROUPON_INVALID, message);
    }

    // ========== 给人看的（静态，哪里都能直接用） ==========

    /** 平台的名字：1 美团 2 抖音；别的（以前记的团购券没有平台）是空字符串 */
    public static String platformName(Integer platform) {
        if (platform == null) {
            return "";
        }
        return switch (platform) {
            case BarGrouponDO.PLATFORM_MEITUAN -> "美团";
            case BarGrouponDO.PLATFORM_DOUYIN -> "抖音";
            default -> "";
        };
    }

    /**
     * 内容摘要。代金券写"58 代 100"；套餐一组一段、用" · "隔开：固定的写酒名（指定了规格的后面跟规格，一组不止一杯的跟"× 2"），
     * 任选的写"任选 2 杯"。比如"金汤力 · 莫吉托 · 盐烤坚果""麦卡伦 12 年 整瓶 · 任选 2 杯"。酒名用保存时抄下的
     */
    public static String contentText(BarGrouponDO g) {
        if (g == null) {
            return "";
        }
        if (Objects.equals(g.getType(), BarGrouponDO.TYPE_VOUCHER)) {
            return BarPermService.yuanText(g.getPrice() == null ? 0 : g.getPrice())
                    + " 代 " + BarPermService.yuanText(g.getFace() == null ? 0 : g.getFace());
        }
        if (g.getContents() == null) {
            return "";
        }
        List<String> parts = new ArrayList<>();
        for (Line line : g.getContents()) {
            if (line == null) {
                continue;
            }
            int qty = line.getQty() == null ? 1 : line.getQty();
            int kinds = line.getProductIds() == null ? 0 : line.getProductIds().size();
            if (kinds > 1) {
                parts.add("任选 " + qty + " 杯");
                continue;
            }
            StringBuilder sb = new StringBuilder(CollUtil.isEmpty(line.getNames()) || line.getNames().get(0) == null ? "" : line.getNames().get(0));
            if (line.getSpecs() != null) {
                for (SpecPick pick : line.getSpecs()) {
                    if (pick != null && pick.getOption() != null) {
                        sb.append(' ').append(pick.getOption());
                    }
                }
            }
            if (qty > 1) {
                sb.append(" × ").append(qty);
            }
            parts.add(sb.toString());
        }
        return String.join(" · ", parts);
    }

    /**
     * 套餐的原价：按现在的酒单价算（不存），固定的加起来，任选的取最低到最高，回 {最低, 最高}，单位：分。
     * 每一杯 = 酒单价 + 规格加价：固定的那一组指定了规格的照它，别的按默认规格（每组第一个不加价的选项，没有不加价的就取第一个，
     * 跟点套餐时给杯子定的规格一样）。不是套餐、或者里面有酒已经不在酒单上了，回空（算不出来就不显示，免得显示一个不对的数）。
     * products 是 {@link #productsOf} 取出来的
     */
    public static long[] listPrice(BarGrouponDO g, Map<Long, BarProductDO> products) {
        if (g == null || !Objects.equals(g.getType(), BarGrouponDO.TYPE_SET) || CollUtil.isEmpty(g.getContents())) {
            return null;
        }
        long min = 0;
        long max = 0;
        for (Line line : g.getContents()) {
            if (line == null || CollUtil.isEmpty(line.getProductIds())) {
                return null;
            }
            long qty = line.getQty() == null ? 0 : line.getQty();
            List<SpecPick> picks = line.getProductIds().size() == 1 ? line.getSpecs() : null;
            long low = Long.MAX_VALUE;
            long high = 0;
            for (Long id : line.getProductIds()) {
                BarProductDO product = products.get(id);
                if (product == null) {
                    return null;
                }
                long unit = unitPrice(product, picks);
                low = Math.min(low, unit);
                high = Math.max(high, unit);
            }
            min += low * qty;
            max += high * qty;
        }
        return new long[]{min, max};
    }

    /** 一杯多少钱：酒单价加上每组规格的加价。picks 是指定的规格（固定的那一组才有），没指定的组、指定的选项已经没有了的组按默认规格 */
    private static long unitPrice(BarProductDO product, List<SpecPick> picks) {
        long unit = product.getPrice() == null ? 0 : product.getPrice();
        if (product.getSpecs() == null) {
            return unit;
        }
        for (BarProductDO.SpecGroup group : product.getSpecs()) {
            if (group == null || CollUtil.isEmpty(group.getOptions())) {
                continue;
            }
            BarProductDO.SpecOption option = null;
            if (picks != null) {
                for (SpecPick pick : picks) {
                    if (pick != null && Objects.equals(pick.getGroup(), group.getName())) {
                        option = group.getOptions().stream()
                                .filter(o -> o != null && Objects.equals(o.getName(), pick.getOption())).findFirst().orElse(null);
                    }
                }
            }
            if (option == null) {
                option = defaultOption(group);
            }
            if (option != null && option.getPriceDelta() != null) {
                unit += option.getPriceDelta();
            }
        }
        return unit;
    }

    /** 一组规格的默认选项：第一个不加价的，没有不加价的就取第一个 */
    private static BarProductDO.SpecOption defaultOption(BarProductDO.SpecGroup group) {
        for (BarProductDO.SpecOption option : group.getOptions()) {
            if (option != null && (option.getPriceDelta() == null || option.getPriceDelta() == 0)) {
                return option;
            }
        }
        return group.getOptions().get(0);
    }

}
