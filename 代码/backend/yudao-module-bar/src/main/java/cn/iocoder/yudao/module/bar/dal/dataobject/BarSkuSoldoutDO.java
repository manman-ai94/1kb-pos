package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONUtil;
import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;
import java.util.List;

/**
 * 商品 SKU 估清与时段品配置（1.0.5 Batch 2）：
 * 热锁分离表——下单只按 sku_id ASC 锁本表，绝不锁 bar_product 大表。
 * 7A 老板拍板：当日手动估清与数量估清仅在 bizDay == 当前营业日(06:00切日) 生效，跨日自动恢复在售。
 */
@TableName("bar_sku_soldout")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarSkuSoldoutDO extends BaseDO {

    /** 正常在售（不限量） */
    public static final int MODE_NORMAL = 0;
    /** 手动估清（当日营业日有效，次日 06:00 自动恢复） */
    public static final int MODE_MANUAL = 1;
    /** 数量估清（当日营业日有效，扣完即售罄，次日 06:00 自动恢复） */
    public static final int MODE_QTY = 2;

    /** 时段品模式：关闭 */
    public static final int WINDOW_OFF = 0;
    /** 时段品模式：仅所设时段可售（其余时间自动估清） */
    public static final int WINDOW_ALLOW_ONLY = 1;

    @TableId(type = IdType.INPUT)
    private Long skuId;
    /** 所属商品 ID */
    private Long productId;
    /** 当日估清模式：0 正常 1 手动估清 2 数量估清 */
    private Integer mode;
    /** 数量估清剩余可售份数 */
    private Integer remainQty;
    /** 本次设定的初始限量份数 */
    private Integer initQty;
    /** mode=1/2 生效的营业日（06:00 切日后自动失效） */
    private LocalDate bizDay;
    /** 人工修改估清/限量时的递增版本号，防止老退单回补污染新库存 */
    private Integer epoch;
    /** 时段品模式：0 关闭 1 仅所设时段可售 */
    private Integer windowMode;
    /** 可售时段 JSON 字符串，如 [{"start":"21:00","end":"02:00"}] */
    private String windows;

    public List<TimeWindow> parseWindows() {
        if (StrUtil.isBlank(windows)) {
            return List.of();
        }
        try {
            List<TimeWindow> list = JSONUtil.toList(windows, TimeWindow.class);
            return list == null ? List.of() : list;
        } catch (Exception ignored) {
            return List.of();
        }
    }

    @Data
    public static class TimeWindow {
        /** 开始时间 HH:mm（含） */
        private String start;
        /** 结束时间 HH:mm（不含，start > end 表示跨午夜） */
        private String end;
    }

}
