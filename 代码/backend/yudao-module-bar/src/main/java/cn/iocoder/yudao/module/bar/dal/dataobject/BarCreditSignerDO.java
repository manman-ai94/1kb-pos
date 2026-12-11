package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 常用签单人白名单（0.6.7）：签单挂账时快捷点选的名字。规矩见 BarCreditSignerService */
@TableName("bar_credit_signer")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarCreditSignerDO extends BaseDO {

    @TableId
    private Long id;
    /** 签单人的名字 */
    private String name;
    /** 在用的是 0；删掉的是这一行自己的编号（让出名字，同一个名字还能再加） */
    private Long activeKey;

}
