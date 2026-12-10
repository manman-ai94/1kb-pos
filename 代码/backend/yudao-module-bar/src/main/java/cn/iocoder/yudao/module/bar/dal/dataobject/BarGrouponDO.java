package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.List;

/**
 * 团购项目（整改 C，免费核心，不属于任何增值模块）。金额一律按"分"存整数。
 * 两种：套餐（平台上卖的"双人特调 99 元"，到店换几杯酒）和代金券（"58 代 100"：客人花 58 买、到店抵 100）。
 * 每一条只属于一个平台；类型建好以后不能改。停用了点单页、结账面板里都选不到，已经点在单上的照常收券、结清。
 * 删除是标记删除：旧单、旧收款上抄着名字，照样显示。怎么建、怎么校验见 BarGrouponService。
 */
@TableName(value = "bar_groupon", autoResultMap = true)
@Data
@EqualsAndHashCode(callSuper = true)
public class BarGrouponDO extends BaseDO {

    /** 美团（含大众点评） */
    public static final int PLATFORM_MEITUAN = 1;
    /** 抖音 */
    public static final int PLATFORM_DOUYIN = 2;

    /** 套餐：团购价买一份，到店换几杯 */
    public static final int TYPE_SET = 1;
    /** 代金券：售价买一张，到店抵券面 */
    public static final int TYPE_VOUCHER = 2;

    @TableId
    private Long id;
    /** 平台：1 美团 2 抖音 */
    private Integer platform;
    /** 类型：1 套餐 2 代金券。建好以后不能改 */
    private Integer type;
    /** 名称，比如"双人特调"。同一个平台里不重名 */
    private String name;
    /** 套餐：团购价；代金券：售价（客人买券花的钱）。单位：分 */
    private Integer price;
    /** 代金券的券面（一张能抵多少），单位：分。套餐是空 */
    private Integer face;
    /** 套餐里有什么，一行一组。代金券是空 */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<Line> contents;
    /** 启用着没有 */
    private Boolean enabled;
    /** 排序，小的在前 */
    private Integer sort;

    /**
     * 套餐里的一组：几杯、哪几款酒。productIds 只有一款就是固定的；几款就是"任选"，点的时候店员挑够 qty 杯（可以重复挑同一款）。
     * names 跟 productIds 一一对应，是保存时的酒名（酒单上改了名、删了，后台还认得出原来是哪款）。
     * specs 只有固定的那一组能填（比如"整瓶"），空就是默认规格：每组取第一个不加价的选项，没有不加价的就取第一个。
     */
    @Data
    public static class Line {
        /** 这一组几杯 */
        private Integer qty;
        /** 哪几款酒（酒单上的商品编号） */
        private List<Long> productIds;
        /** 保存时的酒名，跟 productIds 一一对应 */
        private List<String> names;
        /** 固定的那一组指定的规格。空就是默认规格 */
        private List<SpecPick> specs;
    }

    /** 指定的一个规格：哪一组（比如"规格"）、选哪个（比如"整瓶"） */
    @Data
    public static class SpecPick {
        private String group;
        private String option;
    }

}
