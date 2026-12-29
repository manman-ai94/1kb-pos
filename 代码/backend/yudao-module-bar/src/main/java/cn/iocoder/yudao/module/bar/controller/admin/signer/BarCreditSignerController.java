package cn.iocoder.yudao.module.bar.controller.admin.signer;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.bar.enums.BarRoles;
import cn.iocoder.yudao.module.bar.framework.BarRetryOnDeadlock;
import cn.iocoder.yudao.module.bar.service.BarCreditSignerService;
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
 * 常用签单人白名单（0.6.7）。规矩见 BarCreditSignerService。
 * 读：店里人人能读（跟 /bar/pay/credit-signers 一样，签单面板上点选用）；加、删要"后台管理"。
 * 带死锁重做：每个写接口只调一次服务、一个事务做完。
 */
@Tag(name = "酒吧 - 常用签单人")
@RestController
@RequestMapping("/bar/credit-signer")
@BarRetryOnDeadlock
public class BarCreditSignerController {

    @Resource
    private BarCreditSignerService signerService;

    @GetMapping("/list")
    @Operation(summary = "常用签单人名单，按添加的先后。店里人人能读")
    public CommonResult<List<SignerVO>> list() {
        return success(signerService.list().stream().map(s -> {
            SignerVO vo = new SignerVO();
            vo.setId(s.getId());
            vo.setName(s.getName());
            return vo;
        }).toList());
    }

    @PostMapping("/create")
    @Operation(summary = "加一个常用签单人：名字 1 到 16 个字，同店不重名，一家店最多 50 个。回编号。要后台管理")
    @PreAuthorize("@barPermService.canModule('signer_mgr')")
    public CommonResult<Long> create(@Valid @RequestBody CreateVO reqVO) {
        return success(signerService.create(reqVO.getName()));
    }

    @PostMapping("/delete")
    @Operation(summary = "从名单里删一个人（不影响已有的签单记录）。要后台管理")
    @PreAuthorize("@barPermService.canModule('signer_mgr')")
    public CommonResult<Boolean> delete(@Valid @RequestBody IdVO reqVO) {
        signerService.delete(reqVO.getId());
        return success(true);
    }

    @Data
    public static class SignerVO {
        private Long id;
        private String name;
    }

    @Data
    public static class CreateVO {
        private String name;
    }

    @Data
    public static class IdVO {
        private Long id;
    }

}
