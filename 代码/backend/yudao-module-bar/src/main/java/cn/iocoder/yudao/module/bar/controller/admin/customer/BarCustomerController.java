package cn.iocoder.yudao.module.bar.controller.admin.customer;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.bar.service.BarCustomerService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import lombok.Data;
import org.springframework.web.bind.annotation.*;

import java.util.List;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/** 熟客小抄（6.2）。规矩见 BarCustomerService。店里人人能看、能记 */
@Tag(name = "酒吧 - 熟客小抄")
@RestController
@RequestMapping("/bar/customer")
public class BarCustomerController {

    @Resource
    private BarCustomerService customerService;

    @GetMapping("/notes")
    @Operation(summary = "全部熟客小抄：尾号、称呼、口味")
    public CommonResult<List<NoteVO>> notes() {
        return success(customerService.list().stream().map(n -> {
            NoteVO vo = new NoteVO();
            vo.setTail(n.getTail());
            vo.setName(n.getName());
            vo.setPref(n.getPref());
            return vo;
        }).toList());
    }

    @PostMapping("/note-save")
    @Operation(summary = "记一条熟客小抄（同一个尾号有了就改）。带 orderId：这张单还没填熟客的，顺手把尾号和称呼填到单上")
    public CommonResult<Boolean> save(@Valid @RequestBody NoteVO reqVO) {
        customerService.save(reqVO.getTail(), reqVO.getName(), reqVO.getPref(), reqVO.getOrderId());
        return success(true);
    }

    @Data
    public static class NoteVO {
        /** 手机尾号 4 位 */
        private String tail;
        private String name;
        /** 口味：快捷标签加手写的一句，用 · 连着，最多 60 个字 */
        private String pref;
        /** 只在保存时带：从哪张单上记的 */
        private Long orderId;
    }

}
