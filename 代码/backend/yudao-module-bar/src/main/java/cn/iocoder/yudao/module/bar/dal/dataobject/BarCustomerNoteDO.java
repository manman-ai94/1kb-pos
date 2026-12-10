package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 熟客小抄（6.2）：按手机尾号记一位熟客的称呼和口味。规矩见 BarCustomerService */
@TableName("bar_customer_note")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarCustomerNoteDO extends BaseDO {

    @TableId
    private Long id;
    /** 手机尾号 4 位 */
    private String tail;
    private String name;
    /** 口味：快捷标签加手写的一句，用 · 连着 */
    private String pref;
    private Long notedBy;

}
