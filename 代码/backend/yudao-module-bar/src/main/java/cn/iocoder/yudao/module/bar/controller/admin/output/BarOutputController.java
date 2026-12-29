package cn.iocoder.yudao.module.bar.controller.admin.output;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarShiftDO;
import cn.iocoder.yudao.module.bar.enums.BarModules;
import cn.iocoder.yudao.module.bar.service.*;
import cn.iocoder.yudao.module.bar.service.BarBizDayService.DateRange;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import lombok.Data;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Objects;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.OUTPUT_DATE_INVALID;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.OUTPUT_RANGE_INVALID;

/**
 * 出品数量统计的接口（增值模块）。进门先看这家店开没开通；要店主或者岗位有"看营业数"。
 * 按天、按周、按月按每一轮下单的营业日数，按班按每一轮下单的班次数（见 BarOutputService）。
 *
 * 能翻以前（整改 D）：
 * - range：day 日（某一个营业日，date 不填是今天）、week 周（date 所在那一周的周一到周日；这一周只算到今天）、
 *   month 月（month 写成 2026-11，不填是本月；本月只算到今天）、shift 班（shiftId 不填是进行中的那一班，现在没有就是空的，
 *   回的 prevShiftId 是最近交的那一班，可以往前翻）。老的 today 当 day。
 * - 不能翻到以后，往前最多 5 年（跟提成表一样），不然报 OUTPUT_DATE_INVALID。别家店的班号查不到（报"班次不存在"）。
 */
@Tag(name = "酒吧 - 出品数量统计")
@RestController
@RequestMapping("/bar/output")
public class BarOutputController {

    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");
    /** 往前最多翻几年 */
    private static final int MAX_YEARS = 5;

    @Resource
    private BarOutputService outputService;
    @Resource
    private BarModuleService moduleService;
    @Resource
    private BarPermService permService;
    @Resource
    private BarShiftService shiftService;
    @Resource
    private BarBizDayService bizDayService;
    @Resource
    private BarStaffNameService staffNameService;

    @GetMapping("/board")
    @Operation(summary = "每款酒出了多少份、每个人点了多少份：某一天、某一班、某一周、某个月（能翻以前）")
    public CommonResult<BoardVO> board(@RequestParam(value = "range", defaultValue = "day") String range,
                                       @RequestParam(value = "date", required = false) String date,
                                       @RequestParam(value = "shiftId", required = false) Long shiftId,
                                       @RequestParam(value = "month", required = false) String month) {
        moduleService.require(BarModules.OUTPUT);
        permService.requireReportModule("出品汇总", "rpt_goods", "rpt_output", "closing_poster");
        String kind = "today".equals(range) ? "day" : range;
        LocalDate today = bizDayService.today();
        BoardVO vo = new BoardVO();
        vo.setRange(kind);
        BarOutputService.Board board;
        if ("shift".equals(kind)) {
            // 班：不带编号就是进行中的那一班；现在没有就是空的，前一班是最近交的那一班
            BarShiftDO shift = shiftId == null ? shiftService.getOpen() : shiftService.get(shiftId);
            BarOutputService.ShiftNav nav = outputService.shiftNav(shift == null ? null : shift.getId());
            vo.setShiftId(nav.getShiftId());
            vo.setFrom(nav.getOpenedAt());
            vo.setShiftText(shift == null ? null : shiftText(shift));
            vo.setPrevShiftId(nav.getPrevShiftId());
            vo.setNextShiftId(nav.getNextShiftId());
            board = shift == null ? new BarOutputService.Board() : outputService.boardOfShift(shift.getId());
        } else {
            DateRange dates = switch (kind) {
                case "day" -> BarBizDayService.day(dateOf(date, today));
                case "week" -> {
                    // 那一天所在的周一到周日；这一周只算到今天
                    DateRange week = BarBizDayService.weekOf(dateOf(date, today));
                    yield week.to().isAfter(today) ? new DateRange(week.from(), today) : week;
                }
                case "month" -> monthOf(month, today);
                default -> throw exception(OUTPUT_RANGE_INVALID);
            };
            vo.setFrom(dates.from().atTime(BarBizDayService.CUT_HOUR, 0));
            vo.setFromDate(dates.from().toString());
            vo.setToDate(dates.to().toString());
            board = outputService.board(dates);
        }
        vo.setQuantity(board.getQuantity());
        vo.setGiftQuantity(board.getGiftQuantity());
        vo.setPromoGiftQuantity(board.getPromoGiftQuantity());
        vo.setVoidMadeQuantity(board.getVoidMadeQuantity());
        vo.setProducts(board.getProducts().stream().map(r -> toVO(r, r.getName())).toList());
        vo.setStaff(board.getStaff().stream().map(r -> {
            RowVO row = toVO(r, staffNameService.getNickname(r.getId()));
            row.setSelfOrder(Objects.equals(r.getId(), BarOutputService.SELF_ORDER));
            return row;
        }).toList());
        return success(vo);
    }

    /** 某一天（营业日，形如 2026-11-29）。不填是今天；写错、在今天以后、5 年以前的报"日期不对" */
    private static LocalDate dateOf(String date, LocalDate today) {
        if (date == null || date.isBlank()) {
            return today;
        }
        LocalDate d;
        try {
            d = LocalDate.parse(date.trim());
        } catch (DateTimeParseException e) {
            throw exception(OUTPUT_DATE_INVALID);
        }
        if (d.isAfter(today) || d.isBefore(today.minusYears(MAX_YEARS))) {
            throw exception(OUTPUT_DATE_INVALID);
        }
        return d;
    }

    /** 某个月（形如 2026-11）。不填是本月；本月只算到今天，过完的月份是整月。写错、以后的、5 年以前的报"日期不对" */
    private static DateRange monthOf(String month, LocalDate today) {
        YearMonth current = YearMonth.from(today);
        YearMonth ym = current;
        if (month != null && !month.isBlank()) {
            try {
                ym = YearMonth.parse(month.trim());
            } catch (DateTimeParseException e) {
                throw exception(OUTPUT_DATE_INVALID);
            }
        }
        if (ym.isAfter(current) || ym.isBefore(current.minusYears(MAX_YEARS))) {
            throw exception(OUTPUT_DATE_INVALID);
        }
        return ym.equals(current) ? new DateRange(ym.atDay(1), today) : BarBizDayService.monthRange(ym);
    }

    /**
     * 一班的日子和起止，给人看的："11月28日 18:00–02:10"（交班超过第二天的，交班那头也写日子）；还开着的写"11月28日 18:00 开班"
     */
    private static String shiftText(BarShiftDO shift) {
        LocalDateTime open = shift.getOpenedAt();
        if (open == null) {
            return null;
        }
        String text = open.getMonthValue() + "月" + open.getDayOfMonth() + "日 " + open.format(HH_MM);
        LocalDateTime close = shift.getClosedAt();
        if (close == null) {
            return text + " 开班";
        }
        boolean nextDayAtMost = !close.toLocalDate().isAfter(open.toLocalDate().plusDays(1));
        return text + "–" + (nextDayAtMost ? "" : close.getMonthValue() + "月" + close.getDayOfMonth() + "日 ") + close.format(HH_MM);
    }

    private static RowVO toVO(BarOutputService.Row r, String name) {
        RowVO vo = new RowVO();
        vo.setId(r.getId());
        vo.setName(name);
        vo.setPicUrl(r.getPicUrl());
        vo.setQuantity(r.getQuantity());
        vo.setGiftQuantity(r.getGiftQuantity());
        vo.setVoidMadeQuantity(r.getVoidMadeQuantity());
        return vo;
    }

    @Data
    public static class BoardVO {
        /** day、shift、week、month（老的 today 回成 day） */
        private String range;
        /** 从什么时候算起。班是这一班开班的时刻（没有这一班时是空）；日、周、月是头一个营业日的早上 6 点 */
        private LocalDateTime from;
        /** 日、周、月：从哪个营业日到哪个营业日（两头都含），形如 2026-11-29。班是空 */
        private String fromDate;
        private String toDate;
        /** 班：看的是哪一班。不带编号就是进行中的那一班；现在没有进行中的班是空 */
        private Long shiftId;
        /** 班：这一班的日子和起止，给人看的："11月28日 18:00–02:10"，还开着的"11月28日 18:00 开班"。没有这一班是空 */
        private String shiftText;
        /** 班：前一班、后一班的编号，往前往后翻用。翻到头是空 */
        private Long prevShiftId;
        private Long nextShiftId;
        /** 一共出了几份（含送的、含出品后退的） */
        private Integer quantity;
        /** 其中送了几份（手动送的加按优惠送的） */
        private Integer giftQuantity;
        /** 送的里面按预设优惠送的几份（"含优惠 1 份"） */
        private Integer promoGiftQuantity;
        /** 出品后退了几份（已经算在 quantity 里，单列出来） */
        private Integer voidMadeQuantity;
        /** 每款酒，从多到少 */
        private List<RowVO> products;
        /** 每个人点了多少，从多到少；送的、出品后退的挂在动手的人那一行 */
        private List<RowVO> staff;
    }

    @Data
    public static class RowVO {
        /** 酒款编号，或者员工编号（客人自助是 0） */
        private Long id;
        /** 酒名，或者人名（客人自己扫码点的叫"客人自助"） */
        private String name;
        private String picUrl;
        /** 出了几份（点的 − 退的 + 出品后退的）。人：他点的 */
        private Integer quantity;
        /** 其中送了几份。人：他送的（送了又退的冲掉） */
        private Integer giftQuantity;
        /** 出品后退了几份。人：他退的（套餐按每份几杯折成杯） */
        private Integer voidMadeQuantity;
        /** 员工那一栏里，是不是"客人自助"那一行（客人自己扫码点的） */
        private Boolean selfOrder;
    }

}
