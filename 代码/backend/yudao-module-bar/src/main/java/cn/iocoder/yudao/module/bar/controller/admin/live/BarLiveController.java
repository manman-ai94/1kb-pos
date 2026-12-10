package cn.iocoder.yudao.module.bar.controller.admin.live;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarLiveEventDO;
import cn.iocoder.yudao.module.bar.service.BarLiveService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/** 顶部实时任务（6.2）：店员这边看、认领。人人能看、人人能认领 */
@Tag(name = "酒吧 - 顶部实时任务")
@RestController
@RequestMapping("/bar/live")
public class BarLiveController {

    @Resource
    private BarLiveService liveService;
    @Resource
    private cn.iocoder.yudao.module.bar.service.BarGuestService guestService;

    @GetMapping("/list")
    @Operation(summary = "等人处理的任务，早的在前")
    public CommonResult<List<EventVO>> list() {
        return success(liveService.open().stream().map(BarLiveController::toVO).toList());
    }

    @PostMapping("/handle")
    @Operation(summary = "认领（我来送、我来取）或者看过（查看）。回做没做成：别人先点了是假")
    public CommonResult<Boolean> handle(@Valid @RequestBody IdVO reqVO) {
        BarLiveEventDO e = liveService.get(reqVO.getId());
        boolean mine = liveService.handle(reqVO.getId());
        // 跨桌赠酒点了"我来送"：这杯酒还没人名下的，归送的人
        if (mine && e != null && BarLiveEventDO.KIND_GIFT.equals(e.getKind())) {
            guestService.giftDelivered(e.getRefId(), cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils.getLoginUserId());
        }
        return success(mine);
    }

    @PostMapping("/gift-decline")
    @Operation(summary = "邻桌婉拒赠酒：钱原路退回送酒的人，这一行退掉。回退了多少分。人人能点（只能对赠酒这一行做）")
    public CommonResult<Integer> giftDecline(@Valid @RequestBody IdVO reqVO) {
        return success(guestService.declineGift(reqVO.getId()));
    }

    private static EventVO toVO(BarLiveEventDO e) {
        EventVO vo = new EventVO();
        vo.setId(e.getId());
        vo.setKind(e.getKind());
        vo.setTableNo(e.getTableNo());
        vo.setOrderId(e.getOrderId());
        vo.setRefId(e.getRefId());
        vo.setTitle(e.getTitle());
        vo.setSub(e.getSub());
        vo.setCreatedAt(e.getCreateTime());
        return vo;
    }

    @Data
    public static class IdVO {
        @NotNull(message = "编号不能为空")
        private Long id;
    }

    @Data
    public static class EventVO {
        private Long id;
        /** call 呼叫服务、wine 申请取存酒、qr_known 熟桌扫码加单、qr_empty 空台扫码开的桌、gift 跨桌赠酒要送 */
        private String kind;
        private String tableNo;
        private Long orderId;
        private Long refId;
        private String title;
        private String sub;
        private LocalDateTime createdAt;
    }

}
