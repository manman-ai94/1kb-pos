package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONUtil;
import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarSkuSoldoutDO.TimeWindow;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.List;

/**
 * 1.0.12 Part A（新增#3）：独立「时段品」可售时间段规则表。
 * 支持绑定分类（以后新增到该分类的商品自动按此时段可售）与批量绑定具体商品。
 */
@TableName("bar_time_window_rule")
@KeySequence("bar_time_window_rule_seq")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarTimeWindowRuleDO extends BaseDO {

    @TableId
    private Long id;
    /** 时段名称 */
    private String name;
    /** 可售时段 JSON 数组 [{"start":"20:00","end":"02:00"}] */
    private String windows;
    /** 关联分类 ID 列表 JSON */
    private String categoryIds;
    /** 关联具体商品 ID 列表 JSON */
    private String productIds;
    /** 是否启用 */
    private Boolean enabled;
    /** 排序（越小越靠前） */
    private Integer sort;

    public List<TimeWindow> parseWindows() {
        if (StrUtil.isBlank(windows)) return List.of();
        try {
            List<TimeWindow> list = JSONUtil.toList(windows, TimeWindow.class);
            return list == null ? List.of() : list;
        } catch (Exception ignored) {
            return List.of();
        }
    }

    public List<Long> parseCategoryIds() {
        if (StrUtil.isBlank(categoryIds)) return List.of();
        try {
            List<Long> list = JSONUtil.toList(categoryIds, Long.class);
            return list == null ? List.of() : list;
        } catch (Exception ignored) {
            return List.of();
        }
    }

    public List<Long> parseProductIds() {
        if (StrUtil.isBlank(productIds)) return List.of();
        try {
            List<Long> list = JSONUtil.toList(productIds, Long.class);
            return list == null ? List.of() : list;
        } catch (Exception ignored) {
            return List.of();
        }
    }

}
