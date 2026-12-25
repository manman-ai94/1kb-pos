package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.List;

/**
 * 岗位和它的权限。岗位由每家店的老板自己定，每个岗位能做什么由老板（或者管后台的人，只能给不超过自己的）开关。
 * 店主不属于任何岗位，什么都能做。各样权限管什么，见 BarPermService 开头的注释。
 */
@TableName(value = "bar_position", autoResultMap = true)
@Data
@EqualsAndHashCode(callSuper = true)
public class BarPositionDO extends BaseDO {

    /** 不能优惠 */
    public static final int FLOOR_NONE = 100;
    /** 不限（系统最低就是 1 折） */
    public static final int FLOOR_ANY = 10;

    @TableId
    private Long id;
    private String name;
    private Integer sort;
    /** 能不能退单 */
    private Boolean canVoid;
    /** 能不能赠送 */
    private Boolean canGift;
    /**
     * 每班最多送多少，单位：分。空着是不限。按原价算，每人各算各的，预设优惠送的不算；岗位开了赠送才有用。
     * 总是写：改成"不限"时要能写回空（改岗位是整条覆盖，见 BarStaffService）
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer giftCap;
    /** 0.9.0 #5 按职位勾选的可赠送商品ID列表（NULL=全店商品可赠，[]表示禁赠，非空列表=仅限所选商品） */
    @TableField(typeHandler = JacksonTypeHandler.class, updateStrategy = FieldStrategy.ALWAYS)
    private List<Long> giftProductIds;
    /** 整单优惠最低能到几折，百分数：100 是不能优惠，90 是最多优惠到 9 折，10 是不限 */
    private Integer discountFloor;
    /** 能不能退款（反结账也看它） */
    private Boolean canRefund;
    /** 能不能交班、看这一班的账（开班和记现金支出人人能做） */
    private Boolean canShift;
    /** 看营业数：老板版工作台、出品、小结、业绩排行、每人卖了多少、以前的交班单 */
    private Boolean canSeeSales;
    /** 看账和提成：记账、房租工资、全员的提成 */
    private Boolean canSeeBooks;
    /** 建优惠：建、改、停用、删预设优惠，不能超过自己的权限 */
    private Boolean canPromo;
    /** 后台管理：酒单、桌台、员工和岗位，只能给别人开不超过自己的权限 */
    private Boolean canAdmin;
    /**
     * 经手现金和挂账（0.6.0-Prep 加的）：手工收现金、签单挂账、交班盲盘。空着和真都是能（老岗位照旧），只有明确关掉的岗位不能。
     * 给 6.3"外场服务员不收银、现金收口到吧台"用
     */
    private Boolean canCash;
    /** 1.0.4 #3 (2A) 存酒免审直入柜：空着和真都是直入柜（老岗位照旧），明确关掉后该岗位员工存酒须进「管理审批 → 存酒」审核 */
    private Boolean canStoreWineDirect;
    /** 1.0.4 #3 (2A) 存酒入库审批：1=可在「管理审批 → 存酒」中通过/驳回他人提交的存酒入库 */
    private Boolean canAuditWine;
    /** 1.0.6 #7d 查看全部存酒订单：1=可浏览全店存酒，0=仅可按手机号/后4位精确查找 */
    private Boolean canViewAllWine;
    /** 1.1.0 Batch 2：职位 6 大区精细权限矩阵 JSON */
    private String extPermsJson;
    /** 1.1.0 Batch 2：职位默认月度赠送额度（分，NULL=不限） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer monthlyGiftCap;

}
