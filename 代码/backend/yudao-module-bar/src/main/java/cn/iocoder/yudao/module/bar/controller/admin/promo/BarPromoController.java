package cn.iocoder.yudao.module.bar.controller.admin.promo;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPositionDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPromoDO;
import cn.iocoder.yudao.module.bar.framework.BarRetryOnDeadlock;
import cn.iocoder.yudao.module.bar.enums.BarModules;
import cn.iocoder.yudao.module.bar.service.BarBizDayService;
import cn.iocoder.yudao.module.bar.service.BarModuleService;
import cn.iocoder.yudao.module.bar.service.BarPermService;
import cn.iocoder.yudao.module.bar.service.BarPromoService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.*;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.PROMO_INVALID;

/**
 * 预设优惠的接口（增值模块）。每个接口进门先看这家店开没开通。
 * 看全部、建、改、停用、删：店主，或者岗位开了"建优惠"的人（第二行查）；建优惠的人建的、改的不能超过自己（服务里查，见 BarPromoService 开头）。
 * "用了几次、让了多少"是全店的营业数（列表上的本月、/usage 的今天本周本月），只给店主和能看营业数的人：列表上别人回空，/usage 别人报错。
 * 用：这条优惠勾了他的岗位才行（店主都能用）。结账页列他能用的，带上单号时再加上这张单正在用的、用过的那条，每条带在这张单上的样子；
 * 取消、换掉别人用的打折满减，要店主、他本人或者岗位能用那一条的人（按单上存的样子查，见 BarPayService.requirePromoHolder）。
 * "本月""本周""今天"都按营业日算（见 BarBizDayService）；时段看每一轮的下单时间，结账时什么时候点"用"都行（见 BarPromoService）。
 * 写接口碰上数据库判死锁会自动从头再做一遍（BarRetryOnDeadlock，送酒那种优惠没班时会自动开班）：每个写接口只调一次服务、一个事务做完，
 * 事务里只写数据库（不调支付通道、不发消息这类回滚不掉的），以后加的也要这样。
 */
@Tag(name = "酒吧 - 预设优惠")
@RestController
@RequestMapping("/bar/promo")
@BarRetryOnDeadlock
@Validated
public class BarPromoController {

    @Resource
    private BarPromoService promoService;
    @Resource
    private BarModuleService moduleService;
    @Resource
    private BarBizDayService bizDayService;
    @Resource
    private BarPermService permService;

    @GetMapping("/list")
    @Operation(summary = "所有的预设优惠，带范围（含酒单上删掉的）、适用岗位、看的人能不能改；本月用了多少次、让了多少钱只给店主和能看营业数的人。店主或建优惠的人能看")
    public CommonResult<List<PromoVO>> list() {
        moduleService.require(BarModules.PROMO);
        permService.requirePromoModule();
        BarPermService.Perms me = permService.current();
        boolean seeUsage = me.isOwner() || me.isCanSeeSales();
        Map<Long, BarPromoService.Usage> usage = seeUsage ? promoService.usage(bizDayService.monthRange()) : Map.of();
        List<BarPositionDO> positions = promoService.getPositions();
        List<BarPromoDO> promos = promoService.getList();
        BarPromoService.Live live = promoService.live(promos);
        return success(promos.stream().map(p -> {
            PromoVO vo = toVO(p, live);
            vo.setPositionText(BarPromoService.positionText(p, positions));
            // 平台进店只能看；建优惠的人动不了超过自己的那条
            vo.setEditable(!me.isReadOnly() && permService.promoWithin(me, p));
            if (seeUsage) {
                BarPromoService.Usage u = usage.getOrDefault(p.getId(), new BarPromoService.Usage());
                vo.setMonthCount(u.getCount());
                vo.setMonthAmount(u.getAmount());
            }
            return vo;
        }).toList());
    }

    @GetMapping("/position-options")
    @Operation(summary = "\"适用岗位\"能选的：本店的岗位（编号和名字），按排序。店主或建优惠的人能取")
    public CommonResult<List<PositionOptionVO>> positionOptions() {
        moduleService.require(BarModules.PROMO);
        permService.requirePromoModule();
        return success(promoService.getPositionOptions().stream().map(p -> {
            PositionOptionVO vo = new PositionOptionVO();
            vo.setId(p.getId());
            vo.setName(p.getName());
            return vo;
        }).toList());
    }

    @GetMapping("/usable")
    @Operation(summary = "结账时能选的优惠：启用着的、这个人的岗位能用的。带 orderId 时再加上这张单正在用的、用过的那条（不管能不能用），"
            + "每条带 state（on 用着 / gifted 已送 / ok 能用 / no 不能用 / blocked 已经用了别的）、hint、off、canTouch")
    public CommonResult<List<PromoVO>> usable(@RequestParam(value = "orderId", required = false) Long orderId) {
        moduleService.require(BarModules.PROMO);
        cn.iocoder.yudao.module.bar.service.BarPermService.Perms curP = permService.current();
        boolean maskAmount = orderId != null && !curP.isOwner()
                && curP.getExtPerms() != null && Boolean.TRUE.equals(curP.getExtPerms().getHideOrderAmount());
        List<BarPromoService.Offer> offers = promoService.usableFor(curP, orderId);
        BarPromoService.Live live = promoService.live(offers.stream().map(BarPromoService.Offer::getPromo).toList());
        return success(offers.stream().map(o -> {
            PromoVO vo = toVO(o.getPromo(), live);
            vo.setState(o.getState());
            String hint = o.getHint();
            if (maskAmount && hint != null) {
                hint = hint.replaceAll("¥\\s*[\\d,]+(?:\\.\\d+)?", "¥--");
            }
            vo.setHint(hint);
            vo.setOff(maskAmount ? Integer.valueOf(0) : o.getOff());
            vo.setCanTouch(o.getCanTouch());
            vo.setAuto(o.getAuto());
            vo.setStackAction(o.getStackAction());
            return vo;
        }).toList());
    }

    @GetMapping("/usage")
    @Operation(summary = "预设优惠用了几次、让了多少：range 是 today（默认）、week、month，按营业日。每一条一行，让得多的在前。要能看营业数")
    public CommonResult<UsageVO> usage(@RequestParam(value = "range", required = false) String range) {
        moduleService.require(BarModules.PROMO);
        permService.requireReportModule("优惠使用统计", "discount", "rpt_biz");
        BarBizDayService.DateRange r = switch (range == null || range.isBlank() ? "today" : range) {
            case "today" -> bizDayService.todayRange();
            case "week" -> bizDayService.weekRange();
            case "month" -> bizDayService.monthRange();
            default -> throw exception(PROMO_INVALID, "范围只能是今天、本周、本月");
        };
        BarPromoService.UsageSummary summary = promoService.usageSummary(r);
        UsageVO vo = new UsageVO();
        vo.setCount(summary.getCount());
        vo.setAmount(summary.getAmount());
        vo.setList(summary.getList().stream().map(l -> {
            UsageLineVO line = new UsageLineVO();
            line.setPromoId(l.getPromoId());
            line.setName(l.getName());
            line.setRuleText(l.getRuleText());
            line.setCount(l.getCount());
            line.setAmount(l.getAmount());
            return line;
        }).toList());
        return success(vo);
    }

    @PostMapping("/create")
    @Operation(summary = "新增一条优惠。店主或建优惠的人，建的不能超过自己。不传 positionIds 就勾上当时所有的岗位，[] 是仅店主；enabled 不传是启用")
    public CommonResult<Long> create(@Valid @RequestBody SaveVO reqVO) {
        moduleService.require(BarModules.PROMO);
        permService.requirePromoModule();
        BarPromoService.PromoInput input = toInput(reqVO);
        input.setEnabled(reqVO.getEnabled());
        return success(promoService.create(input));
    }

    @PostMapping("/update")
    @Operation(summary = "改一条优惠，整条覆盖。店主或建优惠的人，原来那条和改出来的都不能超过自己。不传 positionIds 就是勾的岗位不变。"
            + "回 dropped：范围里原来就有、酒单上已经删掉、这次自动去掉的那几项的名字")
    public CommonResult<SavedVO> update(@Valid @RequestBody SaveVO reqVO) {
        moduleService.require(BarModules.PROMO);
        permService.requirePromoModule();
        SavedVO vo = new SavedVO();
        vo.setDropped(promoService.update(toInput(reqVO)));
        return success(vo);
    }

    @PostMapping("/enable")
    @Operation(summary = "启用或停用一条优惠。店主或建优惠的人，超过自己的那条动不了")
    public CommonResult<Boolean> enable(@Valid @RequestBody EnableVO reqVO) {
        moduleService.require(BarModules.PROMO);
        permService.requirePromoModule();
        promoService.setEnabled(reqVO.getId(), reqVO.getEnabled());
        return success(true);
    }

    @PostMapping("/delete")
    @Operation(summary = "删一条优惠。店主或建优惠的人，超过自己的那条删不了。正在用它的单照旧按用的时候的样子算")
    public CommonResult<Boolean> delete(@Valid @RequestBody IdVO reqVO) {
        moduleService.require(BarModules.PROMO);
        permService.requirePromoModule();
        promoService.delete(reqVO.getId());
        return success(true);
    }

    @PostMapping("/apply")
    @Operation(summary = "在一张单上用一条优惠。这条优惠勾了他的岗位才能用（店主都能用）。打折满减之间直接换；"
            + "单上有手动折扣时不带 confirmReplace 先报\"替换店长的 8 折 · 应收 ¥122.40\"，带 true 才换")
    public CommonResult<Boolean> apply(@Valid @RequestBody ApplyVO reqVO) {
        moduleService.require(BarModules.PROMO);
        promoService.apply(reqVO.getOrderId(), reqVO.getPromoId(), Boolean.TRUE.equals(reqVO.getConfirmReplace()));
        return success(true);
    }

    @PostMapping("/remove")
    @Operation(summary = "把一张单上用的打折、满减取消掉（v1.1.2 支持传 promoId 单条撤销；不传全撤）。别人用的，要店主、他本人或者岗位能用这一条的人")
    public CommonResult<Boolean> remove(@Valid @RequestBody OrderVO reqVO) {
        moduleService.require(BarModules.PROMO);
        promoService.remove(reqVO.getOrderId(), reqVO.getPromoId());
        return success(true);
    }

    /** 一条优惠写成给页面的样子。live 是酒单上现在还有的分类、酒款（标"已删除"用） */
    private static PromoVO toVO(BarPromoDO p, BarPromoService.Live live) {
        PromoVO vo = new PromoVO();
        vo.setId(p.getId());
        vo.setName(p.getName());
        vo.setType(p.getType());
        vo.setRate(p.getRate());
        vo.setCategoryIds(BarPromoService.scopeIds(p, BarPromoDO.KIND_CATEGORY));
        vo.setProductIds(BarPromoService.scopeIds(p, BarPromoDO.KIND_PRODUCT));
        vo.setScope(p.getScope() == null ? List.of() : p.getScope());
        vo.setThreshold(p.getThreshold());
        vo.setReduce(p.getReduce());
        vo.setGiftProductId(p.getGiftProductId());
        vo.setGiftProductName(p.getGiftProductName());
        vo.setDays(p.getDays() == null || p.getDays().isBlank() ? List.of()
                : Arrays.stream(p.getDays().split(",")).map(String::trim).map(Integer::parseInt).toList());
        vo.setStartTime(p.getStartTime());
        vo.setEndTime(p.getEndTime());
        vo.setValidStartDate(p.getValidStartDate());
        vo.setValidEndDate(p.getValidEndDate());
        vo.setAllowScan(p.getAllowScan() == null || p.getAllowScan());
        vo.setAllowCashier(p.getAllowCashier() == null || p.getAllowCashier());
        vo.setStackWithMember(Boolean.TRUE.equals(p.getStackWithMember()));
        vo.setStackWithPromo(Boolean.TRUE.equals(p.getStackWithPromo()));
        vo.setAutoApplyCashier(Boolean.TRUE.equals(p.getAutoApplyCashier()));
        vo.setAutoApplyScan(Boolean.TRUE.equals(p.getAutoApplyScan()));
        vo.setEnabled(Boolean.TRUE.equals(p.getEnabled()));
        vo.setPositionIds(p.getPositionIds() == null ? List.of() : p.getPositionIds());
        vo.setRuleText(BarPromoService.ruleText(p));
        vo.setTimeText(BarPromoService.timeText(p));
        vo.setScopeText(BarPromoService.scopeText(p, live));
        vo.setRemovedText(BarPromoService.removedText(p, live));
        return vo;
    }

    private static BarPromoService.PromoInput toInput(SaveVO vo) {
        BarPromoService.PromoInput in = new BarPromoService.PromoInput();
        in.setId(vo.getId());
        in.setName(vo.getName());
        in.setType(vo.getType());
        in.setRate(vo.getRate());
        in.setCategoryIds(vo.getCategoryIds());
        in.setProductIds(vo.getProductIds());
        in.setThreshold(vo.getThreshold());
        in.setReduce(vo.getReduce());
        in.setGiftProductId(vo.getGiftProductId());
        in.setDays(vo.getDays() == null ? null : vo.getDays().stream().map(String::valueOf).collect(Collectors.joining(",")));
        in.setStartTime(vo.getStartTime());
        in.setEndTime(vo.getEndTime());
        in.setValidStartDate(vo.getValidStartDate());
        in.setValidEndDate(vo.getValidEndDate());
        in.setAllowScan(vo.getAllowScan());
        in.setAllowCashier(vo.getAllowCashier());
        in.setStackWithMember(vo.getStackWithMember());
        in.setStackWithPromo(vo.getStackWithPromo());
        in.setAutoApplyCashier(vo.getAutoApplyCashier());
        in.setAutoApplyScan(vo.getAutoApplyScan());
        in.setPositionIds(vo.getPositionIds());
        return in;
    }

    /** 金额单位都是分 */
    @Data
    public static class PromoVO {
        private Long id;
        private String name;
        /** 1 打折 2 满减 3 送一杯指定的酒 */
        private Integer type;
        /** 打几折，百分数：80 是 8 折 */
        private Integer rate;
        /** 打折、满减只对哪几个分类算（含酒单上删掉的）。跟 productIds 都空就是整单 */
        private List<Long> categoryIds;
        /** 打折、满减只对哪几款酒算（含酒单上删掉的） */
        private List<Long> productIds;
        /** 范围的每一项和保存时的名字（酒单上删掉了也认得出）。单上正在用的那条是用的时候存下的 */
        private List<BarPromoDO.ScopeItem> scope;
        private Integer threshold;
        private Integer reduce;
        private Long giftProductId;
        /** 送的酒，保存时的名字 */
        private String giftProductName;
        /** 星期几能用：1 是周一，7 是周日。空的就是每天 */
        private List<Integer> days;
        private String startTime;
        private String endTime;
        @com.fasterxml.jackson.annotation.JsonFormat(pattern = "yyyy-MM-dd")
        private java.time.LocalDate validStartDate;
        @com.fasterxml.jackson.annotation.JsonFormat(pattern = "yyyy-MM-dd")
        private java.time.LocalDate validEndDate;
        private Boolean allowScan;
        private Boolean allowCashier;
        private Boolean stackWithMember;
        private Boolean stackWithPromo;
        private Boolean autoApplyCashier;
        private Boolean autoApplyScan;
        private Boolean enabled;
        /** 哪些岗位能用（岗位编号）。空的是仅店主 */
        private List<Long> positionIds;
        /** 方式，给人看的：8 折、满 300 减 30、送金汤力 1 杯 */
        private String ruleText;
        /** 时段，给人看的：每天 19:00–21:00、不限 */
        private String timeText;
        /** 适用，给人看的："招牌、金汤力"，酒单上删掉的后面写"（已删除）"。不限范围的打折写"整单"，不限范围的满减、送酒是空 */
        private String scopeText;
        /** 酒单上删掉的，给人看的："小食已删除"；送的那款酒删了："金汤力已删除"。没有删掉的是空 */
        private String removedText;
        /** 适用岗位，给人看的：全部岗位、仅店主、店长、调酒师。只有 list 接口有 */
        private String positionText;
        /** 看的人能不能改、停用、删这一条：建优惠的人动不了超过自己的那条；平台进店时是假。只有 list 接口有 */
        private Boolean editable;
        /** 本月（营业日）用了几次。只有 list 接口有，而且只给店主和能看营业数的人，别人是空 */
        private Integer monthCount;
        /** 本月让了多少。同上 */
        private Integer monthAmount;
        /** 在这张单上的样子：on 用着、gifted 已送、ok 能用、no 不能用、blocked 已经用了别的。只有带 orderId 的 usable 有 */
        private String state;
        /** 原因（no、blocked）；用着但让 0 元、满减不够门槛时（on）也写为什么。没有是空 */
        private String hint;
        /** 让多少：on 是现在让的，gifted 是送出去的，ok 是用上会让多少。别的是空 */
        private Integer off;
        /** on 的那条：我能不能取消、换掉。别的是空 */
        private Boolean canTouch;
        /** 1.0.14 on 的那条：是否为系统自动参与挂载 */
        private Boolean auto;
        /** v1.1.2 #3 ok 态动作提示：stack=直接叠加、replace=替换当前互斥活动、apply=首次应用 */
        private String stackAction;
    }

    @Data
    public static class SaveVO {
        /** 改的时候要带 */
        private Long id;
        private String name;
        private Integer type;
        private Integer rate;
        /** 打折、满减只对哪几个分类算。跟 productIds 都不传就是整单 */
        @Size(max = 500, message = "分类最多选 500 个")
        private List<Long> categoryIds;
        /** 打折、满减只对哪几款酒算 */
        @Size(max = 500, message = "酒款最多选 500 款")
        private List<Long> productIds;
        private Integer threshold;
        private Integer reduce;
        private Long giftProductId;
        private List<Integer> days;
        private String startTime;
        private String endTime;
        @com.fasterxml.jackson.annotation.JsonFormat(pattern = "yyyy-MM-dd")
        private java.time.LocalDate validStartDate;
        @com.fasterxml.jackson.annotation.JsonFormat(pattern = "yyyy-MM-dd")
        private java.time.LocalDate validEndDate;
        private Boolean allowScan;
        private Boolean allowCashier;
        private Boolean stackWithMember;
        private Boolean stackWithPromo;
        private Boolean autoApplyCashier;
        private Boolean autoApplyScan;
        /** 哪些岗位能用（岗位编号）。新建时不传是当时所有的岗位；改的时候不传是不变；[] 是仅店主。最多 100 个（一家店用不到这么多岗位） */
        @Size(max = 100, message = "适用岗位最多 100 个")
        private List<Long> positionIds;
        /** 新建时：启用不启用，不传是启用（传 false 是先建好、先不用）。改的时候不看，用 /enable */
        private Boolean enabled;
    }

    /** 改完回的 */
    @Data
    public static class SavedVO {
        /** 范围里原来就有、酒单上已经删掉、这次自动去掉的那几项的名字。没有是空列表 */
        private List<String> dropped;
    }

    /** 一段时间里预设优惠的用量。金额单位：分 */
    @Data
    public static class UsageVO {
        private Integer count;
        private Integer amount;
        /** 每一条一行，让得多的在前 */
        private List<UsageLineVO> list;
    }

    @Data
    public static class UsageLineVO {
        private Long promoId;
        /** 名字（用的那一刻存下的） */
        private String name;
        /** 方式，给人看的：9 折、满 300 减 30、送金汤力 1 杯。优惠删了是空 */
        private String ruleText;
        private Integer count;
        private Integer amount;
    }

    /** "适用岗位"的一个选项 */
    @Data
    public static class PositionOptionVO {
        private Long id;
        private String name;
    }

    @Data
    public static class EnableVO {
        @NotNull(message = "请选是哪条优惠")
        private Long id;
        @NotNull(message = "请选启用还是停用")
        private Boolean enabled;
    }

    @Data
    public static class IdVO {
        @NotNull(message = "请选是哪条优惠")
        private Long id;
    }

    @Data
    public static class ApplyVO {
        @NotNull(message = "请选是哪张单")
        private Long orderId;
        @NotNull(message = "请选用哪条优惠")
        private Long promoId;
        /** 单上有手动折扣时，确认用这条优惠换掉它（不带先报"替换店长的 8 折 · 应收 ¥122.40"） */
        private Boolean confirmReplace;
    }

    @Data
    public static class OrderVO {
        @NotNull(message = "请选是哪张单")
        private Long orderId;
        /** v1.1.2 #3 可选：传则仅撤销该条叠加活动；不传全撤 */
        private Long promoId;
    }

}
