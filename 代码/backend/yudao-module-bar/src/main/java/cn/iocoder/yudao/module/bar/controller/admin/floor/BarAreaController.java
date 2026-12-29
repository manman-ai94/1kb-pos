package cn.iocoder.yudao.module.bar.controller.admin.floor;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.module.bar.controller.admin.floor.vo.BarAreaRespVO;
import cn.iocoder.yudao.module.bar.controller.admin.floor.vo.BarAreaSaveReqVO;
import cn.iocoder.yudao.module.bar.enums.BarRoles;
import cn.iocoder.yudao.module.bar.service.BarFloorService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 区域的接口。看人人能看；增改删要"后台管理"（店主或者岗位开了后台管理的人，BarRoles.ADMIN）。
 */
@Tag(name = "酒吧 - 区域")
@RestController
@RequestMapping("/bar/area")
@Validated
public class BarAreaController {

    @Resource
    private BarFloorService floorService;

    @PostMapping("/create")
    @Operation(summary = "新增区域")
    @PreAuthorize("@barPermService.canModule('table_mgr')")
    public CommonResult<Long> create(@Valid @RequestBody BarAreaSaveReqVO reqVO) {
        return success(floorService.createArea(reqVO));
    }

    @PutMapping("/update")
    @Operation(summary = "修改区域")
    @PreAuthorize("@barPermService.canModule('table_mgr')")
    public CommonResult<Boolean> update(@Valid @RequestBody BarAreaSaveReqVO reqVO) {
        floorService.updateArea(reqVO);
        return success(true);
    }

    @DeleteMapping("/delete")
    @Operation(summary = "删除区域")
    @PreAuthorize("@barPermService.canModule('table_mgr')")
    public CommonResult<Boolean> delete(@RequestParam("id") Long id) {
        floorService.deleteArea(id);
        return success(true);
    }

    @GetMapping("/list")
    @Operation(summary = "区域列表，带每个区域的桌台数")
    public CommonResult<List<BarAreaRespVO>> list() {
        List<BarAreaRespVO> list = BeanUtils.toBean(floorService.getAreaList(), BarAreaRespVO.class);
        list.forEach(a -> a.setTableCount(floorService.countTableByArea(a.getId())));
        return success(list);
    }

}
