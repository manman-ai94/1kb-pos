package cn.iocoder.yudao.module.bar.controller.admin.pay;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.bar.controller.admin.order.BarOrderController;
import cn.iocoder.yudao.module.bar.framework.BarRetryOnDeadlock;
import cn.iocoder.yudao.module.bar.service.BarCashCallService;
import cn.iocoder.yudao.module.bar.service.BarPermService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 0.9.3 待收现金（交接单 #8 #9、第 ⑥ 项的路径）：没有现金权限的外场推一条"待收现金"挂到桌台页上方，吧台（有现金权限的人）确认收现。
 * 规矩都在 BarCashCallService；老路径 /bar/pay/call-cashier、/bar/pay/cash-calls、/bar/pay/cash-confirm、/bar/pay/cash-call-cancel 照旧能用。
 * - 推单（/call）人人能点，可带 amount（分，组合付扫码到账后剩的现金）、itemIds（按品分账）；同一张单重复推更新同一条；
 *   扫码还没到账时推不了（扫码取消了绝不先生成）。推单不算实收、不进钱箱。
 * - 清单（/list）所有在班的人都能看（前端按 canCash 决定能不能点确认）。
 * - 确认收现（/confirm）要能经手现金，按确认那一刻最新的应收核对（带 expectedAmount 对不上就拒、让刷新），带 requestId 防连点。
 */
@Tag(name = "酒吧 - 待收现金")
@RestController
@RequestMapping("/bar/cash-call")
@BarRetryOnDeadlock
@Validated
public class BarCashCallController {

    @Resource
    private BarCashCallService cashCallService;
    @Resource
    private BarPermService permService;

    @PostMapping("/call")
    @Operation(summary = "0.9.3 推一条待收现金：可带 amount（分）、itemIds。人人能点；同一张单重复推更新同一条。回这一条的编号")
    public CommonResult<Long> call(@Valid @RequestBody CallReqVO reqVO) {
        return success(cashCallService.call(reqVO.getOrderId(), reqVO.getAmount(), reqVO.getItemIds()));
    }

    @GetMapping("/list")
    @Operation(summary = "0.9.3 待收现金清单（早推的在前）：{id, orderId, tableNo, subNo, amount, calledBy, guests, openedAt, calledAt, itemIds}，"
            + "amount 是现在该收的现金（分，后端按最新应收算）。所有在班员工都能看")
    public CommonResult<List<BarCashCallService.Line>> list() {
        return success(cashCallService.open());
    }

    @PostMapping("/confirm")
    @Operation(summary = "0.9.3 确认收现入箱：按这一刻最新的该收现金收，带 expectedAmount 就核对，对不上拒收。要能经手现金。回收了多少分")
    public CommonResult<Integer> confirm(@Valid @RequestBody BarPayController.CashCallVO reqVO) {
        permService.requireCash("确认现金入箱");
        return success(cashCallService.confirm(reqVO.getId(), reqVO.getExpectedAmount(), BarOrderController.requestId(reqVO.getRequestId())));
    }

    @PostMapping("/cancel")
    @Operation(summary = "0.9.3 撤掉一条待收现金：推的人自己或者能经手现金的人")
    public CommonResult<Boolean> cancel(@Valid @RequestBody BarPayController.CashCallVO reqVO) {
        cashCallService.cancel(reqVO.getId(), permService.current().isCanCash());
        return success(true);
    }

    @Data
    public static class CallReqVO {
        @NotNull(message = "请选哪张单")
        private Long orderId;
        /** 只推这么多现金（分）；不传是这张单还差的全部 */
        private Integer amount;
        /** 按品分账勾的明细编号；不传是整单 */
        private List<Long> itemIds;
        /** 防连点（推单本身按单幂等：重复推更新同一条） */
        private String requestId;
    }
}
