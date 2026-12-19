package cn.iocoder.yudao.module.bar.controller.admin.catalog;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarSkuSoldoutDO.TimeWindow;
import cn.iocoder.yudao.module.bar.enums.BarRoles;
import cn.iocoder.yudao.module.bar.framework.BarRetryOnDeadlock;
import cn.iocoder.yudao.module.bar.service.BarSoldoutService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 商品估清与时段品接口（1.0.5 Batch 2）：
 * - 单规格估清/限量/恢复（暗场快速止损，店里人人可点）；
 * - 批量估清、一键取消估清、配置时段品（仅管理层 ADMIN 可操作）。
 */
@Tag(name = "酒吧 - 商品估清与时段品")
@RestController
@RequestMapping("/bar/soldout")
@BarRetryOnDeadlock
public class BarSoldoutController {

    @Resource
    private BarSoldoutService soldoutService;

    @PostMapping("/set")
    @Operation(summary = "单规格设置估清/数量限量/恢复/时段品（改时段品需管理权限）")
    public CommonResult<BarSoldoutService.EffectiveState> set(@Valid @RequestBody SetSoldoutReqVO reqVO) {
        return success(soldoutService.setSkuSoldout(
                reqVO.getSkuId(), reqVO.getMode(), reqVO.getQty(),
                reqVO.getWindowMode(), reqVO.getWindows()));
    }

    @PostMapping("/batch-set")
    @Operation(summary = "批量估清 / 批量限量 / 批量恢复")
    @PreAuthorize(BarRoles.ADMIN)
    public CommonResult<Integer> batchSet(@Valid @RequestBody BatchSoldoutReqVO reqVO) {
        return success(soldoutService.batchSetSoldout(reqVO.getSkuIds(), reqVO.getMode(), reqVO.getQty()));
    }

    @PostMapping("/clear-all")
    @Operation(summary = "一键取消全店当日估清（保留时段品配置）")
    @PreAuthorize(BarRoles.ADMIN)
    public CommonResult<Integer> clearAll() {
        return success(soldoutService.clearAllSoldout());
    }

    @Data
    public static class SetSoldoutReqVO {
        @NotNull(message = "请选择商品规格")
        private Long skuId;
        /** 0 正常(关闭估清) / 1 手动估清 / 2 数量估清；不传则不动当日估清态 */
        private Integer mode;
        /** 数量估清份数（mode=2 必填，1–99999） */
        private Integer qty;
        /** 时段品模式：0 关闭 / 1 仅所设时段可售；不传则不动时段配置 */
        private Integer windowMode;
        /** 可售时段列表 [{"start":"21:00","end":"02:00"}] */
        private List<TimeWindow> windows;
    }

    @Data
    public static class BatchSoldoutReqVO {
        @NotEmpty(message = "请先选择商品")
        private List<Long> skuIds;
        @NotNull(message = "请选择估清方式")
        private Integer mode;
        private Integer qty;
    }

}
