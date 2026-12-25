package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONUtil;
import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.List;

/**
 * 1.0.12 Part B2（新增#5b）：桌台级商品规则表。
 * 一张桌台对应一条规则记录，独立存储：
 * 1) 桌台限制商品可见（visibleMode: 0不限 1白名单仅可见 2黑名单隐藏）
 * 2) 开台必点（可按桌台固定份数、按开台人数倍乘，或同时生效）
 * 3) 桌台限点（单品本桌单次在座最大点单份数）
 */
@TableName("bar_table_rule")
@KeySequence("bar_table_rule_seq")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarTableRuleDO extends BaseDO {

    /** 0 不限（全部商品可见） */
    public static final int VISIBLE_ALL = 0;
    /** 1 仅允许所选商品可见（白名单） */
    public static final int VISIBLE_ONLY = 1;
    /** 2 隐藏所选商品（黑名单） */
    public static final int VISIBLE_HIDE = 2;

    @TableId
    private Long id;
    /** 桌台编号（bar_table.id） */
    private Long tableId;
    /** 可见模式：0不限 1白名单 2黑名单 */
    private Integer visibleMode;
    /** 可见/隐藏商品 ID JSON 数组 */
    private String visibleProductIds;
    /** 开台必点 JSON 数组 */
    private String mandatoryItems;
    /** 桌台限点 JSON 数组 */
    private String qtyLimits;

    @Data
    public static class MandatoryItem {
        private Long productId;
        /** 按桌台固定份数 */
        private Boolean byTable;
        private Integer tableQty;
        /** 按人数倍乘（每客份数） */
        private Boolean byGuest;
        private Integer guestQty;
    }

    @Data
    public static class QtyLimitItem {
        private Long productId;
        /** 本桌最多可点份数（1..999） */
        private Integer maxQty;
    }

    public List<Long> parseVisibleProductIds() {
        if (StrUtil.isBlank(visibleProductIds)) return List.of();
        try {
            List<Long> list = JSONUtil.toList(visibleProductIds, Long.class);
            return list == null ? List.of() : list;
        } catch (Exception ignored) {
            return List.of();
        }
    }

    public List<MandatoryItem> parseMandatoryItems() {
        if (StrUtil.isBlank(mandatoryItems)) return List.of();
        try {
            List<MandatoryItem> list = JSONUtil.toList(mandatoryItems, MandatoryItem.class);
            return list == null ? List.of() : list;
        } catch (Exception ignored) {
            return List.of();
        }
    }

    public List<QtyLimitItem> parseQtyLimits() {
        if (StrUtil.isBlank(qtyLimits)) return List.of();
        try {
            List<QtyLimitItem> list = JSONUtil.toList(qtyLimits, QtyLimitItem.class);
            return list == null ? List.of() : list;
        } catch (Exception ignored) {
            return List.of();
        }
    }

}
