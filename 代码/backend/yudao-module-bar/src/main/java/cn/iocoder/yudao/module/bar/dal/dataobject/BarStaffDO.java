package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 员工在哪个岗位，和几样跟着人走的记录。账号、名字、手机号、密码、是否停用都在底座的用户表里。
 *
 * 改这一行要小心：positionId 是"总是写"的（换岗位时要能写成空）。拿一个只填了编号和别的栏的新对象去 updateById，
 * 会把这个人的岗位清成空。所以改岗位以外的栏（下次登录先改密码、赠送计数），一律用 LambdaUpdateWrapper 只 set 那几栏，
 * 不能用 updateById。
 */
@TableName("bar_staff")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarStaffDO extends BaseDO {

    @TableId
    private Long id;
    /** 底座用户表里的编号 */
    private Long userId;
    /** 岗位。空着表示还没分岗位 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long positionId;
    /** 下次登录先改密码：店主或管后台的人建账号、给别人重设密码以后是 true，员工自己改过密码以后是 false */
    private Boolean mustChangePwd;
    /** 下面这个赠送计数是哪一班的。跟进行中的班对不上，就当这一班还没送过 */
    private Long giftShiftId;
    /**
     * 这一班手动送出去、还没被退掉的，按原价，单位：分。预设优惠送的不算，店主不记。
     * 算每班赠送上限时锁住这一行读、当场判断、当场加（见 BarAdjustService），不拿普通查询去加总赠送记录
     */
    private Integer giftUsed;
    /** 1.1.0 Batch 2：归属部门ID（NULL 兜底总经办） */
    private Long deptId;
    /** 1.1.0 Batch 2：店内工号（01 起自动补零可改） */
    private String staffNo;
    /** 1.1.0 Batch 2：同店未删工号唯一约束投影 */
    private String staffNoActive;
    /** 1.1.0 Batch 2：JSON 数组，可查看数据的部门ID列表 */
    private String viewDeptIds;
    /** 1.1.0 Batch 2：JSON 数组，员工级可赠商品白名单（非 NULL 优先于职位） */
    private String giftProductIdsOverride;
    /** 1.1.0 Batch 2：员工月度赠送额度（分，NULL=不限） */
    private Integer monthlyGiftCap;
    /** 1.1.0 Batch 2：0=跟随职位月赠额变化 1=员工页手动独立设过不被职位覆盖 */
    private Integer customGiftCap;
    /** 1.1.0 Batch 2：当前月度赠额已用所属营业月 YYYY-MM */
    private String monthlyGiftMonth;
    /** 1.1.0 Batch 2：当月已用手动赠送金额（分） */
    private Integer monthlyGiftUsed;
    /** 1.3.0 Slice 2：JSON 数组，可查看数据的商品分类 ID 范围（NULL/空=全部） */
    private String viewCategoryIds;
    /** 1.3.0 Slice 2：是否开启员工挂账签单（false=关 true=开，店主免限） */
    private Boolean creditSignEnabled;
    /** 1.3.0 Slice 2：员工挂账签单在途未回款上限（分） */
    private Integer creditSignCap;
    /** 1.3.0 Slice 2：当前未回款在途挂账原子计数（分） */
    private Integer creditInFlight;
    /** 1.3.0 Slice 6B：微信一键登录绑定的 openid */
    private String wxOpenid;

}
