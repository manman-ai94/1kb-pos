package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 存酒模块的设置，每家店最多一行。只在店主保存时插一行（同时插撞了唯一键就改那一行）；
 * 读的时候不插（平台进店只能看，读一下不该往库里写东西）：没有这一行就按 90 天算，取数一律走 BarWineService.defaultDays()，
 * 不要直接 selectOne 后取 getDefaultDays()（没设过的店是空）。
 * 不放进核心的门店设置（bar_shop_setting）：这是模块的设置，核心不依赖模块。
 */
@TableName("bar_wine_setting")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarWineSettingDO extends BaseDO {

    /** 新存的酒默认存几天，没设过是 90 */
    public static final int DEFAULT_DAYS = 90;

    @TableId
    private Long id;
    /** 新存的酒默认存几天：30、60、90、180 选一个。存酒时不传天数就用它；店主在店铺后台"门店设置"里设 */
    private Integer defaultDays;
    /** 1.0.2 #5 存酒入库审核开关：开启后非管理员工（无 canAdmin）存酒需在「管理审批 → 存酒」审核通过后才正式入柜 */
    private Boolean auditRequired;

}
