package cn.iocoder.yudao.module.bar.controller.admin.reserve;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.bar.controller.admin.order.BarOrderController;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarReservationDO;
import cn.iocoder.yudao.module.bar.service.BarReservationService;
import cn.iocoder.yudao.module.bar.service.BarStaffNameService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/** 预订锁台（6.2）。规矩见 BarReservationService。店里人人能接预订、处理预订 */
@Tag(name = "酒吧 - 预订锁台")
@RestController
@RequestMapping("/bar/reserve")
@cn.iocoder.yudao.module.bar.framework.BarRetryOnDeadlock
public class BarReserveController {

    @Resource
    private BarReservationService reservationService;
    @Resource
    private BarStaffNameService staffNameService;
    @Resource
    private cn.iocoder.yudao.module.bar.service.BarPermService permService;

    @PostMapping("/create")
    @Operation(summary = "接预订。reserveDate（2026-12-12 这样）不带就是今晚：今晚的要桌子空着、当场锁上；以后的到那一天才锁。定金只收微信（1）、支付宝（2），可以是 0。回预订的编号")
    public CommonResult<Long> create(@Valid @RequestBody CreateVO reqVO) {
        if (reqVO.getDeposit() != null && reqVO.getDeposit() > 0) {
            permService.requireCash("收预订定金");
        }
        return success(reservationService.create(reqVO.getTableId(), reqVO.getName(), reqVO.getGuests(), reqVO.getArriveTime(),
                reqVO.getDeposit(), reqVO.getMethod(), reqVO.getStaffId(), reqVO.getMinSpend(), date(reqVO.getReserveDate()), BarOrderController.requestId(reqVO.getRequestId())));
    }

    @GetMapping("/list")
    @Operation(summary = "还没处理的预订：今晚的（today，桌台上锁着）、以后的、过了期没处理的（overdue）")
    public CommonResult<List<ReserveVO>> list() {
        Map<Long, String> names = new HashMap<>();
        return success(reservationService.locked().stream().map(r -> toVO(r, names)).toList());
    }

    @PostMapping("/arrive")
    @Operation(summary = "客人到店：开台，定金记成这张单的一笔收款（结账时自动抵）。回开的那张单的编号")
    public CommonResult<Long> arrive(@Valid @RequestBody IdVO reqVO) {
        return success(reservationService.arrive(reqVO.getId()));
    }

    @PostMapping("/cancel")
    @Operation(summary = "取消预订、释台。forfeit 假：退定金（不动钱）；真：爽约没收，定金算进今天的实收")
    public CommonResult<Boolean> cancel(@Valid @RequestBody CancelVO reqVO) {
        if (Boolean.TRUE.equals(reqVO.getForfeit())) {
            permService.requireCash("没收预订定金");
        }
        reservationService.cancel(reqVO.getId(), Boolean.TRUE.equals(reqVO.getForfeit()));
        return success(true);
    }

    /** 接口里的日期：2026-12-12 这样的字，空是不带 */
    private static java.time.LocalDate date(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return java.time.LocalDate.parse(text.trim());
        } catch (java.time.format.DateTimeParseException e) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception(cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.RESERVE_DATE_INVALID);
        }
    }

    private ReserveVO toVO(BarReservationDO r, Map<Long, String> names) {
        ReserveVO vo = new ReserveVO();
        java.time.LocalDate today = BarReservationService.today();
        vo.setReserveDate(r.getReserveDate() == null ? null : r.getReserveDate().toString());
        vo.setToday(today.equals(r.getReserveDate()));
        vo.setOverdue(r.getReserveDate() != null && r.getReserveDate().isBefore(today));
        vo.setId(r.getId());
        vo.setTableId(r.getTableId());
        vo.setTableNo(r.getTableNo());
        vo.setName(r.getName());
        vo.setGuests(r.getGuests());
        vo.setArriveTime(r.getArriveTime());
        vo.setDeposit(r.getDeposit());
        vo.setMethod(r.getDepositMethod());
        vo.setStaffId(r.getStaffId());
        vo.setStaffName(r.getStaffId() == null ? null : names.computeIfAbsent(r.getStaffId(), staffNameService::getNickname));
        vo.setMinSpend(r.getMinSpend());
        return vo;
    }

    @Data
    public static class CreateVO {
        @NotNull(message = "请选哪张桌")
        private Long tableId;
        private String name;
        private Integer guests;
        private String arriveTime;
        /** 预订的是哪一天，2026-12-12 这样。不带就是今晚 */
        private String reserveDate;
        /** 定金，单位：分 */
        private Integer deposit;
        /** 定金怎么收的：1 微信 2 支付宝 */
        private Integer method;
        private Long staffId;
        private Integer minSpend;
        @Size(max = 36, message = "操作编号最多 36 位")
        private String requestId;
    }

    @Data
    public static class IdVO {
        @NotNull(message = "编号不能为空")
        private Long id;
    }

    @Data
    public static class CancelVO {
        @NotNull(message = "编号不能为空")
        private Long id;
        private Boolean forfeit;
    }

    @Data
    public static class ReserveVO {
        private Long id;
        private Long tableId;
        private String tableNo;
        private String name;
        private Integer guests;
        private String arriveTime;
        /** 预订的是哪一天，2026-12-12 这样 */
        private String reserveDate;
        /** 是今晚的（桌台上锁着） */
        private Boolean today;
        /** 过了那一天还没处理 */
        private Boolean overdue;
        /** 单位：分 */
        private Integer deposit;
        private Integer method;
        private Long staffId;
        private String staffName;
        /** 单位：分 */
        private Integer minSpend;
    }

}
