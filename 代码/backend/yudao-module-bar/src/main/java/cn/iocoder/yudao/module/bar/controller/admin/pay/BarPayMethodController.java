package cn.iocoder.yudao.module.bar.controller.admin.pay;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPayMethodDO;
import cn.iocoder.yudao.module.bar.enums.BarRoles;
import cn.iocoder.yudao.module.bar.framework.BarRetryOnDeadlock;
import cn.iocoder.yudao.module.bar.service.BarPayMethodService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 1.3.0 Slice 3：门店独立支付方式管理接口（#2、#3 a~e）。
 * - 列表（/list）：登录即可查（收银台、会员充值、团购核销、管理页共用）；
 * - 写操作（/create、/update、/toggle、/delete）：仅店主可操作（涉及营业实收与业绩占比口径）。
 */
@Tag(name = "酒吧 - 支付方式管理")
@RestController
@RequestMapping("/bar/pay-method")
@Validated
@BarRetryOnDeadlock
public class BarPayMethodController {

    @Resource
    private BarPayMethodService payMethodService;

    @GetMapping("/list")
    @Operation(summary = "查询门店支付方式列表（可选 scene: pos_order / pos_topup / scan_order / scan_topup）")
    public CommonResult<List<PayMethodRespVO>> list(@RequestParam(value = "scene", required = false) String scene) {
        return success(payMethodService.list(scene).stream().map(PayMethodRespVO::of).toList());
    }

    @PostMapping("/create")
    @PreAuthorize(BarRoles.OWNER)
    @Operation(summary = "新增自定义线下支付方式（禁止客人扫码端开启）")
    public CommonResult<Long> create(@Valid @RequestBody SaveReqVO req) {
        return success(payMethodService.create(toCmd(req)));
    }

    @PostMapping("/update")
    @PreAuthorize(BarRoles.OWNER)
    @Operation(summary = "编辑支付方式配置（内置 6 项或自定义项）")
    public CommonResult<PayMethodRespVO> update(@Valid @RequestBody SaveReqVO req) {
        if (req.getId() == null) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("请选择支付方式");
        }
        return success(PayMethodRespVO.of(payMethodService.update(req.getId(), toCmd(req))));
    }

    @PostMapping("/toggle")
    @PreAuthorize(BarRoles.OWNER)
    @Operation(summary = "启用或停用支付方式")
    public CommonResult<Boolean> toggle(@Valid @RequestBody ToggleReqVO req) {
        payMethodService.toggleEnabled(req.getId(), Boolean.TRUE.equals(req.getEnabled()));
        return success(true);
    }

    @PostMapping("/delete")
    @PreAuthorize(BarRoles.OWNER)
    @Operation(summary = "软删除自定义支付方式（系统内置 6 项不可删除，绝不破坏历史账）")
    public CommonResult<Boolean> delete(@Valid @RequestBody IdReqVO req) {
        payMethodService.delete(req.getId());
        return success(true);
    }

    private static BarPayMethodService.SaveCmd toCmd(SaveReqVO req) {
        return new BarPayMethodService.SaveCmd(
                req.getName(),
                req.getPerfRatio(),
                req.getMemberGiftPerfRatio(),
                req.getAllowRefund(),
                req.getCountInRev(),
                req.getPosOrderOn(),
                req.getPosTopupOn(),
                req.getScanOrderOn(),
                req.getScanTopupOn(),
                req.getEnabled(),
                req.getSort()
        );
    }

    @Data
    public static class SaveReqVO {
        private Long id;
        @Size(max = 20, message = "支付方式名称最多 20 个字")
        private String name;
        @Min(value = 0, message = "业绩占比为 0 到 100")
        @Max(value = 100, message = "业绩占比为 0 到 100")
        private Integer perfRatio;
        @Min(value = 0, message = "赠金业绩占比为 0 到 100")
        @Max(value = 100, message = "赠金业绩占比为 0 到 100")
        private Integer memberGiftPerfRatio;
        private Boolean allowRefund;
        private Boolean countInRev;
        private Boolean posOrderOn;
        private Boolean posTopupOn;
        private Boolean scanOrderOn;
        private Boolean scanTopupOn;
        private Boolean enabled;
        private Integer sort;
    }

    @Data
    public static class ToggleReqVO {
        @NotNull(message = "请选择支付方式")
        private Long id;
        @NotNull(message = "请传启停状态")
        private Boolean enabled;
    }

    @Data
    public static class IdReqVO {
        @NotNull(message = "请选择支付方式")
        private Long id;
    }

    @Data
    public static class PayMethodRespVO {
        private Long id;
        private String code;
        private String name;
        private Boolean builtin;
        private Integer legacyMethod;
        private Integer grouponPlatform;
        private Integer perfRatio;
        private Integer memberGiftPerfRatio;
        private Boolean allowRefund;
        private Boolean countInRev;
        private Boolean posOrderOn;
        private Boolean posTopupOn;
        private Boolean scanOrderOn;
        private Boolean scanTopupOn;
        private Boolean enabled;
        private Integer sort;
        private Boolean canScanOrder;
        private Boolean canScanTopup;

        public static PayMethodRespVO of(BarPayMethodDO m) {
            PayMethodRespVO vo = new PayMethodRespVO();
            vo.setId(m.getId());
            vo.setCode(m.getCode());
            vo.setName(m.getName());
            vo.setBuiltin(Boolean.TRUE.equals(m.getBuiltin()));
            vo.setLegacyMethod(m.getLegacyMethod());
            vo.setGrouponPlatform(m.getGrouponPlatform());
            vo.setPerfRatio(m.getPerfRatio() == null ? 100 : m.getPerfRatio());
            vo.setMemberGiftPerfRatio(m.getMemberGiftPerfRatio() == null ? 0 : m.getMemberGiftPerfRatio());
            vo.setAllowRefund(!Boolean.FALSE.equals(m.getAllowRefund()));
            vo.setCountInRev(!Boolean.FALSE.equals(m.getCountInRev()));
            vo.setPosOrderOn(!Boolean.FALSE.equals(m.getPosOrderOn()));
            vo.setPosTopupOn(Boolean.TRUE.equals(m.getPosTopupOn()));
            vo.setScanOrderOn(Boolean.TRUE.equals(m.getScanOrderOn()));
            vo.setScanTopupOn(Boolean.TRUE.equals(m.getScanTopupOn()));
            vo.setEnabled(!Boolean.FALSE.equals(m.getEnabled()));
            vo.setSort(m.getSort() == null ? 0 : m.getSort());
            vo.setCanScanOrder(BarPayMethodService.canScanOrder(m.getLegacyMethod()));
            vo.setCanScanTopup(BarPayMethodService.canScanTopup(m.getLegacyMethod()));
            return vo;
        }
    }

}
