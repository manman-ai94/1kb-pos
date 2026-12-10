package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 店铺开通的增值模块。没有记录或 enabled 是 false，就是没开。
 */
@TableName("bar_shop_module")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarShopModuleDO extends BaseDO {

    @TableId
    private Long id;
    /** 模块，见 BarModules */
    private String module;
    private Boolean enabled;

}
