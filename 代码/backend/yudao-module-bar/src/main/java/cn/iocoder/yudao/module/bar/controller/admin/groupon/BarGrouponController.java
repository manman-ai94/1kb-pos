package cn.iocoder.yudao.module.bar.controller.admin.groupon;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarGrouponDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarProductDO;
import cn.iocoder.yudao.module.bar.enums.BarRoles;
import cn.iocoder.yudao.module.bar.service.BarGrouponService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 团购项目的接口（整改 C，免费核心，不属于任何增值模块，所以不查开通）。规矩见 BarGrouponService 开头。
 * 看列表：登录了就能看（点单页要列套餐、结账页"团购券"要列代金券）；停用的也回，界面自己挑启用的。
 * 建、改、停用、删：要"后台管理"（店主，或者岗位开了后台管理的人，跟酒单的增删改同一道）。
 * 平台进店只能看：改的请求在 BarVisitGuard 就被拦下了；看列表在 /admin-api/bar/** 下，照常放行。
 * 金额一律"分"的整数（带小数的在读请求时就被拒了）。
 */
@Tag(name = "酒吧 - 团购项目")
@RestController
@RequestMapping("/bar/groupon")
@Validated
public class BarGrouponController {

    @Resource
    private BarGrouponService grouponService;

    @GetMapping("/list")
    @Operation(summary = "本店全部的团购项目（停用的也在，删掉的不在），按平台、排序、编号。带内容摘要和套餐的原价。登录了就能看")
    public CommonResult<List<GrouponVO>> list() {
        List<BarGrouponDO> list = grouponService.getList();
        Map<Long, BarProductDO> products = grouponService.productsOf(list);
        return success(list.stream().map(g -> toVO(g, products)).toList());
    }

    @PostMapping("/create")
    @Operation(summary = "新建一个团购项目（套餐或代金券）。要后台管理")
    @PreAuthorize("@barPermService.canModule('voucher')")
    public CommonResult<Long> create(@Valid @RequestBody SaveVO reqVO) {
        return success(grouponService.create(toDO(reqVO)));
    }

    @PutMapping("/update")
    @Operation(summary = "改一个团购项目，平台、名称、价钱、内容整条覆盖；类型不能改；启用、排序不传就不变。要后台管理")
    @PreAuthorize("@barPermService.canModule('voucher')")
    public CommonResult<Boolean> update(@Valid @RequestBody SaveVO reqVO) {
        grouponService.update(toDO(reqVO));
        return success(true);
    }

    @PutMapping("/update-enabled")
    @Operation(summary = "启用或停用一个团购项目。要后台管理")
    @PreAuthorize("@barPermService.canModule('voucher')")
    public CommonResult<Boolean> updateEnabled(@Valid @RequestBody EnableVO reqVO) {
        grouponService.setEnabled(reqVO.getId(), reqVO.getEnabled());
        return success(true);
    }

    @DeleteMapping("/delete")
    @Operation(summary = "删一个团购项目（标记删除，旧单上照样显示名字）。要后台管理")
    @PreAuthorize("@barPermService.canModule('voucher')")
    public CommonResult<Boolean> delete(@RequestParam("id") Long id) {
        grouponService.delete(id);
        return success(true);
    }

    private static GrouponVO toVO(BarGrouponDO g, Map<Long, BarProductDO> products) {
        GrouponVO vo = new GrouponVO();
        vo.setId(g.getId());
        vo.setPlatform(g.getPlatform());
        vo.setType(g.getType());
        vo.setName(g.getName());
        vo.setPrice(g.getPrice());
        vo.setFace(g.getFace());
        vo.setEnabled(Boolean.TRUE.equals(g.getEnabled()));
        vo.setSort(g.getSort());
        // 代金券没有内容，回空列表；没指定规格的组回空列表，界面不用再判空
        // 1.0.9 P1-6：用已查出的 products Map 按 productId 实时覆盖最新商品名（仅商品已删时回退历史 names），并基于最新名生成 vo.text
        List<BarGrouponDO.Line> contents = new ArrayList<>();
        if (g.getContents() != null) {
            for (BarGrouponDO.Line line : g.getContents()) {
                if (line == null) {
                    continue;
                }
                BarGrouponDO.Line out = new BarGrouponDO.Line();
                out.setQty(line.getQty());
                List<Long> pids = line.getProductIds() == null ? List.of() : line.getProductIds();
                List<String> oldNames = line.getNames() == null ? List.of() : line.getNames();
                List<String> freshNames = new ArrayList<>(Math.max(pids.size(), oldNames.size()));
                for (int i = 0; i < pids.size(); i++) {
                    Long pid = pids.get(i);
                    BarProductDO latestProd = (products != null && pid != null) ? products.get(pid) : null;
                    String fallback = i < oldNames.size() ? oldNames.get(i) : "";
                    freshNames.add(latestProd != null && latestProd.getName() != null && !latestProd.getName().isBlank()
                            ? latestProd.getName() : fallback);
                }
                for (int i = pids.size(); i < oldNames.size(); i++) {
                    freshNames.add(oldNames.get(i));
                }
                out.setProductIds(pids);
                out.setNames(freshNames);
                out.setSpecs(line.getSpecs() == null ? List.of() : line.getSpecs());
                contents.add(out);
            }
        }
        vo.setContents(contents);
        BarGrouponDO liveCopy = new BarGrouponDO();
        liveCopy.setType(g.getType());
        liveCopy.setPrice(g.getPrice());
        liveCopy.setFace(g.getFace());
        liveCopy.setContents(contents);
        vo.setText(BarGrouponService.contentText(liveCopy));
        long[] list = BarGrouponService.listPrice(g, products);
        if (list != null) {
            vo.setListMin(list[0]);
            vo.setListMax(list[1]);
        }
        return vo;
    }

    private static BarGrouponDO toDO(SaveVO vo) {
        BarGrouponDO g = new BarGrouponDO();
        g.setId(vo.getId());
        g.setPlatform(vo.getPlatform());
        g.setType(vo.getType());
        g.setName(vo.getName());
        g.setPrice(vo.getPrice());
        g.setFace(vo.getFace());
        g.setContents(vo.getContents());
        g.setEnabled(vo.getEnabled());
        g.setSort(vo.getSort());
        return g;
    }

    /** 一个团购项目。金额单位都是分 */
    @Data
    public static class GrouponVO {
        private Long id;
        /** 平台：1 美团（含大众点评） 2 抖音 */
        private Integer platform;
        /** 类型：1 套餐 2 代金券 */
        private Integer type;
        private String name;
        /** 套餐：团购价；代金券：售价（客人买券花的钱） */
        private Integer price;
        /** 代金券的券面（一张能抵多少）。套餐是空 */
        private Integer face;
        private Boolean enabled;
        /** 排序，小的在前 */
        private Integer sort;
        /**
         * 套餐里有什么，一行一组：qty 几杯、productIds 哪几款（一款是固定的，几款是任选）、names 保存时的酒名（跟 productIds 一一对应）、
         * specs 固定的那一组指定的规格（[{group, option}]，空的是默认规格）。代金券是空列表
         */
        private List<BarGrouponDO.Line> contents;
        /** 内容摘要："金汤力 · 莫吉托 · 盐烤坚果""麦卡伦 12 年 整瓶 · 任选 2 杯"；代金券是"58 代 100" */
        private String text;
        /** 套餐的原价：按现在的酒单价算，固定的加起来，任选的取最低到最高。代金券、里面有酒已经不在酒单上了的套餐是空 */
        private Long listMin;
        private Long listMax;
    }

    /** 建、改一个团购项目 */
    @Data
    public static class SaveVO {
        /** 改的时候要带 */
        private Long id;
        /** 平台：1 美团 2 抖音 */
        private Integer platform;
        /** 类型：1 套餐 2 代金券。改的时候不能变，不传就是原来的 */
        private Integer type;
        private String name;
        /** 套餐：团购价；代金券：售价。单位：分 */
        private Integer price;
        /** 代金券的券面，单位：分。套餐不用传（传了也不存） */
        private Integer face;
        /** 套餐：[{qty, productIds, specs?: [{group, option}]}]，酒名由后端照酒单填。代金券不用传（传了也不存） */
        private List<BarGrouponDO.Line> contents;
        /** 新建时不传是启用；改的时候不传是不变 */
        private Boolean enabled;
        /** 新建时不传是 0；改的时候不传是不变 */
        private Integer sort;
    }

    @Data
    public static class EnableVO {
        @NotNull(message = "请选是哪个团购项目")
        private Long id;
        @NotNull(message = "请选启用还是停用")
        private Boolean enabled;
    }

}
