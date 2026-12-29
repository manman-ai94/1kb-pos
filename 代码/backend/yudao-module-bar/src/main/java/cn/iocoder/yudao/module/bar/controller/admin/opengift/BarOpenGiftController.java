package cn.iocoder.yudao.module.bar.controller.admin.opengift;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.bar.enums.BarRoles;
import cn.iocoder.yudao.module.bar.framework.BarRetryOnDeadlock;
import cn.iocoder.yudao.module.bar.service.BarOpenGiftService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import lombok.Data;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 开台例送的规则（0.6.7）。规矩见 BarOpenGiftService。读、改都要"后台管理"（能进门店管理的人）。
 * 带死锁重做：写接口只调一次服务、一个事务做完。
 */
@Tag(name = "酒吧 - 开台例送")
@RestController
@RequestMapping("/bar/open-gift")
@BarRetryOnDeadlock
public class BarOpenGiftController {

    @Resource
    private BarOpenGiftService openGiftService;

    @GetMapping("/get")
    @Operation(summary = "开台例送的规则。从没存过：关着、没选酒、1 份、全店。要后台管理")
    @PreAuthorize("@barPermService.canModule('table_mgr', 'open_gift')")
    public CommonResult<RuleVO> get() {
        BarOpenGiftService.View v = openGiftService.get();
        RuleVO vo = new RuleVO();
        vo.setEnabled(v.enabled());
        vo.setProductId(v.productId());
        vo.setProductName(v.productName());
        vo.setProductStatus(v.productStatus());
        vo.setQuantity(v.quantity());
        vo.setAreaIds(v.areaIds());
        return success(vo);
    }

    @PostMapping("/save")
    @Operation(summary = "存开台例送的规则：开着就必须选一款本店在售的酒；数量 1 到 20；区域都是本店的（空数组 = 全店）。要后台管理")
    @PreAuthorize("@barPermService.canModule('table_mgr', 'open_gift')")
    public CommonResult<Boolean> save(@Valid @RequestBody RuleVO reqVO) {
        openGiftService.save(reqVO.getEnabled(), reqVO.getProductId(), reqVO.getQuantity(), reqVO.getAreaIds());
        return success(true);
    }

    @Data
    public static class RuleVO {
        private Boolean enabled;
        private Long productId;
        /** 只读：这款酒现在的名字；酒删了、没选是空 */
        private String productName;
        /** 只读：这款酒现在 0 在售 1 沽清 2 下架；酒删了、没选是空（沽清、下架时开台不送） */
        private Integer productStatus;
        private Integer quantity;
        /** 只在这些区域的桌送；空数组 = 全店 */
        private List<Long> areaIds;
    }

}
