package cn.iocoder.yudao.module.bar.controller.admin.floor;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.module.bar.controller.admin.catalog.vo.BarStatusReqVO;
import cn.iocoder.yudao.module.bar.controller.admin.floor.vo.BarTableBatchReqVO;
import cn.iocoder.yudao.module.bar.controller.admin.floor.vo.BarTableRespVO;
import cn.iocoder.yudao.module.bar.controller.admin.floor.vo.BarTableSaveReqVO;
import cn.iocoder.yudao.module.bar.enums.BarRoles;
import cn.iocoder.yudao.module.bar.service.BarFloorService;
import cn.iocoder.yudao.module.bar.service.BarTableQrZipService;
import cn.iocoder.yudao.module.bar.service.BarTableRuleService;
import cn.iocoder.yudao.module.bar.service.BarWxCodeService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 桌台的接口。看人人能看；增改删、批量加、启用停用要"后台管理"（店主或者岗位开了后台管理的人，BarRoles.ADMIN）。
 * 0.6.8 加：/qr-image 取一张桌的微信小程序码（BarWxCodeService），也要"后台管理"。
 */
@Tag(name = "酒吧 - 桌台")
@RestController
@RequestMapping("/bar/table")
@Validated
public class BarTableController {

    @Resource
    private BarFloorService floorService;
    @Resource
    private BarWxCodeService wxCodeService;
    @Resource
    private BarTableQrZipService tableQrZipService;
    @Resource
    private BarTableRuleService tableRuleService;

    @PostMapping("/create")
    @Operation(summary = "新增桌台")
    @PreAuthorize("@barPermService.canModule('table_mgr')")
    public CommonResult<Long> create(@Valid @RequestBody BarTableSaveReqVO reqVO) {
        return success(floorService.createTable(reqVO));
    }

    @PostMapping("/batch-create")
    @Operation(summary = "批量新增桌台")
    @PreAuthorize("@barPermService.canModule('table_mgr')")
    public CommonResult<List<Long>> batchCreate(@Valid @RequestBody BarTableBatchReqVO reqVO) {
        return success(floorService.createTableBatch(reqVO));
    }

    @PutMapping("/update")
    @Operation(summary = "修改桌台")
    @PreAuthorize("@barPermService.canModule('table_mgr')")
    public CommonResult<Boolean> update(@Valid @RequestBody BarTableSaveReqVO reqVO) {
        floorService.updateTable(reqVO);
        return success(true);
    }

    @PutMapping("/update-status")
    @Operation(summary = "启用或停用桌台")
    @PreAuthorize("@barPermService.canModule('table_mgr')")
    public CommonResult<Boolean> updateStatus(@Valid @RequestBody BarStatusReqVO reqVO) {
        floorService.updateTableStatus(reqVO.getId(), reqVO.getStatus() == 0 ? 0 : 1);
        return success(true);
    }

    @DeleteMapping("/delete")
    @Operation(summary = "删除桌台")
    @PreAuthorize("@barPermService.canModule('table_mgr')")
    public CommonResult<Boolean> delete(@RequestParam("id") Long id) {
        floorService.deleteTable(id);
        return success(true);
    }

    @GetMapping("/qr-image")
    @Operation(summary = "0.6.8 这张桌的微信小程序码（桌贴用）：回 { mode: wxacode | none, base64, reason }。没配置、微信没给都是 none（接口照样成功，前端退回本地体验码）。要后台管理或扫码点单白名单")
    @PreAuthorize("@barPermService.canModule('qr_order', 'table_mgr')")
    public CommonResult<BarWxCodeService.QrImage> qrImage(@RequestParam("id") Long id) {
        return success(wxCodeService.tableQr(id));
    }

    @GetMapping("/qr-zip")
    @Operation(summary = "1.1.2 #2c 批量打包桌台码海报为 ZIP 文件（最多 100 桌，按当前门店隔离，要后台管理或扫码点单白名单）")
    @PreAuthorize("@barPermService.canModule('qr_order', 'table_mgr')")
    public ResponseEntity<byte[]> qrZip(@RequestParam("ids") List<Long> ids) {
        byte[] zipBytes = tableQrZipService.buildTablesQrZip(ids);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType("application/zip"));
        headers.setContentDisposition(ContentDisposition.attachment().filename("table-qr.zip", StandardCharsets.UTF_8).build());
        headers.setCacheControl("no-store");
        return ResponseEntity.ok().headers(headers).body(zipBytes);
    }

    @GetMapping("/get")
    @Operation(summary = "一张桌台")
    public CommonResult<BarTableRespVO> get(@RequestParam("id") Long id) {
        return success(BeanUtils.toBean(floorService.getTable(id), BarTableRespVO.class));
    }

    @GetMapping("/list")
    @Operation(summary = "桌台列表，可按区域筛")
    public CommonResult<List<BarTableRespVO>> list(@RequestParam(value = "areaId", required = false) Long areaId) {
        return success(BeanUtils.toBean(floorService.getTableList(areaId), BarTableRespVO.class));
    }

    @GetMapping("/rules")
    @Operation(summary = "1.0.12 Part B2（新增#5b）：查询本店全部桌台商品规则（可见限制/开台必点/桌台限点）")
    public CommonResult<List<BarTableRuleService.TableRuleVO>> rules() {
        return success(tableRuleService.listAllRules());
    }

    @PostMapping("/rules/batch-save")
    @Operation(summary = "1.0.12 Part B2（新增#5b）：单桌/批量保存桌台商品规则（支持局部覆写，要后台管理或桌台管理白名单）")
    @PreAuthorize("@barPermService.canModule('table_mgr')")
    public CommonResult<Integer> batchSaveRules(@RequestBody BarTableRuleService.BatchSaveReq req) {
        return success(tableRuleService.batchSaveRules(req));
    }

}
