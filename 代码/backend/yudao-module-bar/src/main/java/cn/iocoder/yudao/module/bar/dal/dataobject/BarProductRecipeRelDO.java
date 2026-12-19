package cn.iocoder.yudao.module.bar.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 商品-做法组多对多关联表（1.0.5 Batch 3）：
 * 物理删写（无 @TableLogic 软删列），彻底杜绝重绑时的唯一索引冲突；多租户隔离由底座 TenantDatabaseInterceptor 自动注入。
 * 不继承 BaseDO，故不挂 @TableField(fill=...)，创建/更新时间由 MySQL DEFAULT CURRENT_TIMESTAMP 自动填充。
 */
@TableName("bar_product_recipe_rel")
@Data
public class BarProductRecipeRelDO {

    @TableId
    private Long id;
    private Long productId;
    private Long groupId;
    private Integer sort;

    private String creator;
    private LocalDateTime createTime;
    private String updater;
    private LocalDateTime updateTime;

}
