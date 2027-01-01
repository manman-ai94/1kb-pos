package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 存酒的记录：每次存、取、延期、作废、编辑、撤销取酒都记一条，只增不改。
 * 唯一的例外：取酒被撤销时，在那条取酒上标"谁、什么时候撤销的"（undoneBy、undoneAt），界面上划线。
 * 营业中做的记在当时那一班，交班单上列出来；没开班时做的不开班，班次是空。
 */
@TableName("bar_wine_log")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarWineLogDO extends BaseDO {

    public static final int TYPE_STORE = 1;
    public static final int TYPE_TAKE = 2;
    public static final int TYPE_EXTEND = 3;
    public static final int TYPE_VOID = 4;
    /** 编辑：店主改客人资料、酒、酒柜格子、余量（改正记错的），说明里写改了哪几样，手机号只写尾号 */
    public static final int TYPE_EDIT = 5;
    /** 撤销取酒：店主撤销这一瓶最近一次取酒，余量回到取之前 */
    public static final int TYPE_UNDO_TAKE = 6;

    @TableId
    private Long id;
    private Long wineId;
    /** 类型：1 存入 2 取酒 3 延期 4 作废 5 编辑 6 撤销取酒 */
    private Integer type;
    /** 做完之后还剩多少，百分数 */
    private Integer remainAfter;
    /** 补充：延期到哪天、为什么作废、编辑改了哪几样、撤销的是哪一次取酒 */
    private String note;
    private Long operatedBy;
    private LocalDateTime operatedAt;
    /** 做的时候属于哪一班。没开班时是空 */
    private Long shiftId;
    /** 做的时候属于哪个营业日 */
    private LocalDate bizDate;
    /** 这一次拍的照片（BarPhotoService.urlOf，相对地址）。没拍是空 */
    private String photoUrl;
    /** 取酒记录：这次取酒被谁撤销了。没撤销是空 */
    private Long undoneBy;
    /** 取酒记录：什么时候撤销的。没撤销是空 */
    private LocalDateTime undoneAt;
    /** 取酒记录：取之前还剩多少，百分数。撤销时照它回；整改 E 之前的老取酒记录是空（用前一条记录的"做完还剩多少"） */
    private Integer remainBefore;
    /** 取酒记录：前端带的操作编号（防重复，同一家店里一个编号只落下一条）。别的记录、没带编号的取酒是空 */
    private String requestId;
    /** 1.6.0 #16：日结自动生成库存单据 ID（CJ/QJ/UQJ 精确落账追踪；0 表示已核验无需生单） */
    private Long stockDocId;
    /** 1.6.0 #16：撤销取酒关联的原取酒 bar_wine_log.id */
    private Long refTakeLogId;
    /** 1.6.0 #16：日志发生时的商品 ID 快照（防撤取后改酒款导致日结错冲） */
    private Long productIdSnap;

}
