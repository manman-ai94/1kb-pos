package cn.iocoder.yudao.module.bar.controller.admin.staff;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarDeptDO;
import cn.iocoder.yudao.module.bar.enums.BarRoles;
import cn.iocoder.yudao.module.bar.service.BarDeptService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 1.1.0 Batch 2：多级部门管理控制器（最大 3 级、防环、订台开关、提成开关）。
 */
@Tag(name = "酒吧 - 多级部门管理")
@RestController
@RequestMapping("/bar/dept")
@Validated
public class BarDeptController {

    @Resource
    private BarDeptService deptService;

    @GetMapping("/tree")
    @PreAuthorize("@barPermService.canModule('dept_mgr', 'staff_mgr', 'role_mgr')")
    @Operation(summary = "获取部门树（含人数统计；小店无部门时自动兜底「总经办」）")
    public CommonResult<List<BarDeptService.DeptTreeNode>> tree() {
        return success(deptService.listTree());
    }

    @GetMapping("/list")
    @Operation(summary = "获取部门平铺列表（用于筛选下拉）")
    public CommonResult<List<BarDeptDO>> list() {
        return success(deptService.listAll());
    }

    @PostMapping("/create")
    @PreAuthorize("@barPermService.canModule('dept_mgr')")
    @Operation(summary = "新增部门（最多 3 级）")
    public CommonResult<Long> create(@Valid @RequestBody DeptSaveVO req) {
        return success(deptService.create(req.getName(), req.getParentId(), req.getSort(), req.getCanBook(), req.getCommissionEnabled()));
    }

    @PostMapping("/update")
    @PreAuthorize("@barPermService.canModule('dept_mgr')")
    @Operation(summary = "修改部门（严查环引用与层级上限）")
    public CommonResult<Boolean> update(@Valid @RequestBody DeptSaveVO req) {
        deptService.update(req.getId(), req.getName(), req.getParentId(), req.getSort(), req.getCanBook(), req.getCommissionEnabled());
        return success(true);
    }

    @PostMapping("/delete")
    @PreAuthorize("@barPermService.canModule('dept_mgr')")
    @Operation(summary = "删除部门（有子部门或员工时拦截）")
    public CommonResult<Boolean> delete(@Valid @RequestBody IdVO req) {
        deptService.delete(req.getId());
        return success(true);
    }

    @Data
    public static class DeptSaveVO {
        private Long id;
        @NotBlank(message = "请填部门名称")
        @Size(max = 24, message = "部门名称最多 24 个字")
        private String name;
        private Long parentId;
        private Integer sort;
        private Boolean canBook;
        private Boolean commissionEnabled;
    }

    @Data
    public static class IdVO {
        @NotNull(message = "请选择部门")
        private Long id;
    }
}
