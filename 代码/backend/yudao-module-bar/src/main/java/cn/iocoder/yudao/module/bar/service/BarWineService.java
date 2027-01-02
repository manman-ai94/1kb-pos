package cn.iocoder.yudao.module.bar.service;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.common.exception.ErrorCode;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarCategoryDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderBatchDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderItemDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPhotoDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPositionDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarProductDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarProductSkuDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarWineDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarWineLogDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarWineSettingDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarCategoryMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderBatchMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderItemMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarPositionMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarProductMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarProductSkuMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarWineLogMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarWineMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarWineSettingMapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception0;
import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 存酒取酒（增值模块）。核心的点单、结账不依赖这里：关掉这个模块，别的照常用；存着的酒照样能查能取（哪些接口关了还能用，见 BarWineController）。
 *
 * 一瓶一条。没开封的可以一次存好几瓶，就是好几条。
 * 余量按"大概剩几成"记：100 是没开封；开过的只有 10、20……90 九档（"剩余约 7 成"）；0 是取完了。
 * 整改 E 之前记的是几分之几（75、67、50、33、25）：还存着的那几瓶补老数据时换成了最近的几成（sql/bar/053_backfill_e.sql），
 * 记录里的老数照留，说法照认（{@link #remainText}："剩余约 3/4"，跟商家端 utils/format 的 remainText 一个说法）。
 * 每次存、取、延期、作废、编辑、撤销取酒都记一条记录：谁、什么时候、做完还剩多少。记录只增不改，
 * 唯一的例外是取酒被撤销时，在那条取酒上标"谁、几点撤销的"（界面上划线）。
 * 取酒不算新的出品，也不算业绩：这瓶酒卖的时候已经算过了。
 *
 * 一、存
 * 1. 酒从酒单里选（名字、图片照酒单抄），或者手填客人自带的酒（不在酒单上的）。
 * 2. 在单上存（结账页、已结清没清台的桌上点"存酒"，带 orderId）：
 *    - 酒只能是这张单上点过的：单点的和团购套餐里的杯（kind 0、2），套餐那一行（kind 1）没有酒款、不算；名字和图片照单上那一样抄（下单时存的那份）。
 *    - 按"酒款 + 规格"分开（同一款酒可以用规格分"单杯""整瓶"，整改 C）：单上"麦卡伦 12 年 · 单杯"和"整瓶"是两样，
 *      份数各数各的，存的时候带上选的是哪个规格（specText），这一瓶记下规格，界面上酒名后面跟着写（{@link #nameOf}），
 *      店员看得到客人是按杯还是按瓶点的。套餐里的杯和单点的，规格一样的才合在一起数。
 *      按杯卖的规格算不算能存，用户还没定：现在照样能存，只是分开数、写出规格（不让按杯点的份数混进整瓶里）。
 *    - 不能多存：同一张单同一款酒同一个规格，存进去的瓶数（作废的不算，取完的算）不能超过单上的份数
 *      （点的 − 退的 − 结清后退款拿掉的，送的也算客人的，{@link #roomOf}）；开过的算一瓶。
 *      并台并进来的单上存过的也算在里面（并台以后那张单的酒都挪到这张单上了）。
 *      "结清后退款拿掉的"（收尾后补，用户定的"照推荐堵上"）：已结清的单上按杯退满了钱的杯（同一杯分几笔退，几笔加起来退满了才算一杯）、
 *      退了券的那几份套餐下面的杯（份数 × 每份几杯），由核心数（BarPayService.refundTakenCups），这里不自己算：
 *      先按杯退满这瓶的钱、再从单上存，存不进（"可存几瓶"也扣掉它；扣到 0 的那一样照样列着，商家端灰着写"已退款"）。
 *      按杯只退一部分（补偿）的不算（2026-12-02 用户照推荐定的）：补偿过的照样能存，"可存几瓶"不扣、不写"已退款"。
 *      按比例的退款不算（退的是一部分钱，不对应哪一瓶）。
 *      存完以后在单上退这款酒，也要守这一条（收尾时加，{@link #beforeVoid}）：先在存酒里作废，才退得掉。
 *      已结清的单上按杯退满存着那瓶的钱、退套餐券退到存着的那一杯，也一样（收尾后补，{@link #beforeRefund}）：
 *      先在存酒里作废，才退得了款、退得了券；按杯少退一点（补偿）不拦，酒照样存着。
 *      作废只有店主能做（{@link #canVoid}），别人被拦时报错里写"请店主在存酒里作废后再退款"。
 *      取走了的作废不了：退单、按杯退都报"…存的酒已经取走了，退不了这么多"（按杯退少退一点照常能退），退券报"…退不了券"。
 *    - 只堵了从单上存这一个入口：存酒页的"新增存酒"（不带单号，从酒单选、自带酒手填）不管这张单退没退过款都能存，
 *      靠交班单和存酒记录事后查（2026-12-02 用户照推荐定的，不改代码）。
 *    - 客人：订单上没有客人的资料。同一张单上已经存过一瓶、而且那一瓶还存着的，可以沿用那一位（copyCustomerFrom 带那一瓶的编号，
 *      后端照它抄称呼和手机号，店员手里始终拿不到完整号码）；只能沿用同一张单上的（含并进来的单）。第一瓶要现填。
 *      已取完、已作废的那几瓶不拿来沿用，也不回它的客人：那几瓶只给店主看（第三部分第 3 条），不能从这里绕过去拿到客人是谁。
 *    - 撤台、并走的单不能存；进行中、已结账（含反结账中）的能。
 *    - 只认营业日在最近 7 天以内的单（今天往前 7 天，含今天，跟今日订单能往回翻的天数一样；用户 2026-12-01 定的小事 5）：
 *      已结清的看结清那天，进行中的（含反结账中）都算（BarOrderService.isRecent）。超过的存和"这张单上能存什么"都报
 *      "超过 7 天的单，请从存酒页新增"（WINE_ORDER_TOO_OLD）；商家端看单上的 recent，超过的不出"存酒"入口。
 *      存的时候放在查过操作编号之后：上一次存成了、重发时刚好过了 7 天，照样原样回上次那几瓶。
 *    - 先锁这张单（这次在数据库里的第一件事），再查操作编号、数、存，最后按住班次：顺序"先订单、后班次"，跟别处一样。
 *      两个人同时从同一张单存，后一个要等前一个提交了才锁得到这张单，数的时候已经算上前一个存的，不会超。
 *      同一张单上同时存酒和退款（退单、按杯退、退券）也一样：退的那边也是先锁这张单，两边排着队，要么存成了退不了，要么退成了存不了。
 * 3. 存多久不传就用店主设的默认天数（30、60、90、180 选一个，没设过是 90，见 {@link #defaultDays}）。
 * 4. 照片只挂单瓶：一次存好几瓶没开封的不能挂（一张照片只对一瓶）；同一张照片只能挂一次（见 BarPhotoService.attach）。
 * 5. 防重复：带操作编号（requestId），一瓶一行，几瓶写同一个编号和"第几瓶"，库里 (店, 编号, 第几瓶) 唯一。
 *    每瓶还记下这一次请求的签名（requestSig：除了编号以外填的每一样，见 {@link #sigOf}）。
 *    查重是锁单之后的第一次普通读（不是在单上存的，就是事务里的第一次读）：这个编号存过、是同一个人、签名一样（填的一模一样），
 *    原样回那几瓶的编号；有一样不一样报"操作编号重复了"（商家端收到就灰字写"已按改之前填的存入"、主按钮变"关闭"，不再换个编号多存一份）。
 *    只跟存进去那一刻记下的签名比，不跟这几瓶现在的样子比：存进去以后被取过、被店主改过，原样重发照样认得出；
 *    也不去读沿用来的那一瓶的完整手机号比（不然店员拿同一个编号换着手机号重发，看回的是成功还是"重复了"，就能试出号码，
 *    绕开取酒那里的 5 次锁）。签名对不对只取决于这个人自己这两次填的，不取决于他不知道的东西。
 *    两个请求同时带同一个编号：后插的撞唯一索引、整个回滚，到事务外面按编号查出先存的那几瓶，照上面比。
 *
 * 二、取
 * 1. 要报对完整手机号（11 位），后端跟这一瓶的比。不对：店员的错误次数加一（这一步照样提交，出了事务再报
 *    "手机号不对，还能试 N 次"，不然一回滚就白记了）；同一瓶连着错 5 次，店员取不了（"请店主来取"），店主报对了照样能取；
 *    报对一次、店主改了手机号，就清零。店主报错不算次数（店主看得到完整号码，不存在一个个试），只报"手机号不对"。
 *    为什么要锁：店员手里只有尾号，中间几位要客人报；不锁的话，在取酒这里一个个号码去试，就能试出全号。
 * 2. 过期的（到期日早于今天的营业日）谁都取不了，连店主也要先延期（"已过期 N 天，请店主先延期"），到期当天照旧能取。
 *    先查过期、再核手机号：过期的瓶子拿来试号码也试不了，也不加错误次数。
 * 3. 可以只取一部分：取完之后填还剩几成，必须比原来少；剩 0 就是取完了。剩的不是 0 时能挂一张照片。
 *    取酒记录上记下"取之前还剩多少"（remainBefore），撤销时照它回。
 * 4. 防重复：带操作编号（requestId），记在取酒记录上，库里 (店, 编号) 唯一。锁住这一瓶之后的第一次普通读按编号查：
 *    取过、而且是同一个人取同一瓶、取完之后剩的一样，什么都不做、回成功（回包丢了再点一次不会多取）；不一样报"操作编号重复了"。
 *    在"必须是存着的"之前查：上一次取完了，这一瓶已经不在存，重发照样认得出。手机号、照片不比（上一次报对了才取得成）。
 *    上一次取成了、后来又被店主撤销了的，也报"操作编号重复了"：不当成"取过了"回成功（那样店员以为取成了，其实已经撤掉），
 *    也不照原样再取一次（店主刚撤掉的不能被一次重发又做回去），让店员刷新后看清楚再取。
 *
 * 三、查
 * 1. 店员手里只有尾号：名单、详情、在单上存的"沿用客人"都只回尾号，完整号码只回给店主（见 BarWineController）。
 * 2. 搜索（{@link #getStoredList}）：称呼里包含；4 位数字按尾号；11 位数字店主按完整号码（完全一样才算），
 *    店员只拿最后 4 位当尾号找（照客人报的整个号码输也搜得到，但不比前面几位）；别的长度的数字只按称呼找。
 *    店员不能按完整号码找：搜得出就说明号码对，搜索又没有次数限制，等于在搜索框里绕开取酒那里的 5 次锁。
 * 3. 已取完、已作废的只给店主：店员按编号取不到（报"这瓶存酒不存在"）；历史（{@link #history}）只给店主按完整手机号查。
 *
 * 四、店主改错用的（控制器里拦，只有店主）
 * 1. 编辑：只有存着的能改（过期的也算存着）。能改称呼、手机号、酒（换成酒单上的另一款，或改成手填的酒名）、酒柜格子（传空串是清空）、
 *    余量（100 或整十，可以改多，用来改正记错的；不能改成 0：取完要走取酒、留下取酒记录）、照片。
 *    改余量要带上打开编辑时看到的余量（remainSeen）：跟现在的对不上（这期间有人取过、撤销过）就拒，报"余量刚变过，刷新后再改"，
 *    不拿旧画面上的数把别人刚取的那一下盖掉（回包丢了再点也一样）。别的几样不受影响。
 *    换了酒（换成酒单上的另一款、改成手填的酒名），原来的规格跟着清掉。
 *    记一条"编辑"，说明里写改了什么，手机号只写尾号（店员在记录里看不到完整号码）；什么都没改就不记。改了手机号，错误次数清零。
 *    编辑没有操作编号，回包丢了再点保存靠"改两遍结果一样"：照片也一样——带的这张已经挂在这一瓶自己的记录上
 *    （上一次其实存上了），就当照片没改，不再挂（挂第二次一定挂不上，整个回滚、报"照片没传上"）、也不再记"新照片"。
 * 2. 撤销最近一次取酒：这一瓶最新的一条记录是没撤销过的取酒才能撤（"撤销取酒"不能再撤）。
 *    要带上店主看着的是哪一条取酒（logId，详情里最新的那条）：最近一次已经不是它（这期间又有人取过）就拒，
 *    报"这瓶刚有人取过，刷新后再看"，不撤成别人那一次。余量回到取酒记录上的"取之前还剩多少"
 *    （整改 E 之前的老取酒记录没有这一栏，用它前一条记录的"做完还剩多少"），取完的那瓶回到存着；取酒时拍的照片跟着撤掉。
 *    那条取酒标上谁几点撤销的（带条件），再记一条"撤销取酒"（紧跟在那条取酒后面：锁着这一瓶，中间插不进别的记录）。
 *    回包丢了再点（或者两个请求同时撤同一次）：后一个要等前一个做完才锁得到这一瓶，那时 logId 那一次已经撤了、
 *    最近一条就是撤它的那条"撤销取酒"，什么都不做、回成功（已经是店主要的样子，界面上不该显示没撤成），不会撤两次。
 * 3. 延期：一次延 30 天（控制器管天数）。要带上店主看着的到期日（expireSeen，商家端每次都带）：跟现在的对不上
 *    （回包丢了再点、另一台手机上刚延过）就拒，报"到期日刚变过，刷新后再看"，不会延两回。不带就不核对（老的调用方）。
 *    延期记录的说明库里记的是带年份的"延到 2026-12-30"（整改 A 起就这样记），给人看的写"延到 12-30"（{@link #noteText}）。
 *
 * 五、记在哪一班
 * 存、取、延期、作废、编辑、撤销取酒都用 BarShiftLock.holdIfOpen()：有进行中的班就按住它、记下班次和营业日（交班要等它做完），
 * 交班单上列出来（见 BarWineShiftPart）；没开班时不开班（不动钱；店主白天在家改个手机号，不该凭空开出一班），
 * 记录上没有班次，营业日按那一刻往前推 6 小时算。交了的班里的取酒被撤销：那一班的交班单不变，撤销记在当时进行中的那一班。
 *
 * 六、到期跟营业日走，不按日历半夜 12 点换天：到期日 = 存的那一次的营业日 + 存几天；到期日当天还能取，过了那一天算过期；
 * 还剩几天 = 到期日 − 今天的营业日（过了半夜还是同一个营业晚上）。延期从"到期日和今天的营业日里晚的那个"往后加。
 * 界面上"存入""来自 A3 · 11-29"写的也是存的那一次的营业日（{@link #storedDates}），不写日历上的日子：
 * 不然过了半夜存的、头一班还没交时存的，会写成"存入 12-01、到期 01-29"，选的 60 天看着像 59 天。
 *
 * 七、锁：改一瓶酒的，锁住这一瓶是这次在数据库里做的第一件事（两个人同时取同一瓶，只有一个成功）；在单上存的先锁那张单。
 * 读写只碰数据库（照片也在数据库里），可以放进会自动重做的事务里。
 */
@Service
public class BarWineService implements BarVoidCheckHook {

    /** 开过的酒大概还剩几成，只有这几档 */
    private static final Set<Integer> OPENED = Set.of(10, 20, 30, 40, 50, 60, 70, 80, 90);
    /** 整改 E 之前的老数据里的几分之几（50 就是 5 成，不在这里） */
    private static final Map<Integer, String> OLD_REMAIN = Map.of(75, "3/4", 67, "2/3", 33, "1/3", 25, "1/4");
    /** 快到期：几天之内 */
    public static final int SOON_DAYS = 7;
    /** 默认存放天数只能选这几个（跟存酒面板上的四个胶囊一样） */
    public static final Set<Integer> DEFAULT_DAYS_OPTIONS = Set.of(30, 60, 90, 180);
    /** 同一瓶连着报错几次，店员就取不了 */
    public static final int PHONE_MISS_MAX = 5;
    /** 一次最多存几瓶 */
    private static final int COUNT_MAX = 99;
    /** 错误次数记到这个数就不再往上加（库里是 tinyint） */
    private static final int PHONE_MISS_CAP = 99;
    /** 完整手机号：1 开头、11 位 */
    private static final Pattern PHONE = Pattern.compile("^1\\d{10}$");
    private static final Pattern DIGITS = Pattern.compile("^\\d+$");
    /** 记录的说明最多几个字（数据库 varchar(200)） */
    private static final int NOTE_MAX = 200;
    /** 撤销取酒的说明里，被撤的那一次取酒的时间："11-29 20:02" */
    private static final DateTimeFormatter TAKE_AT = DateTimeFormatter.ofPattern("MM-dd HH:mm");
    /** 延期记录的说明在库里记的样子："延到 2026-12-30"（整改 A 起就这样记）。给人看的只留月日，见 {@link #noteText} */
    private static final Pattern EXTEND_NOTE = Pattern.compile("^延到 \\d{4}-(\\d{2}-\\d{2})$");

    @Resource
    private BarWineMapper wineMapper;
    @Resource
    private BarWineLogMapper logMapper;
    @Resource
    private BarWineSettingMapper settingMapper;
    @Resource
    private BarProductMapper productMapper;
    @Resource
    private BarProductSkuMapper productSkuMapper;
    @Resource
    private BarCategoryMapper categoryMapper;
    @Resource
    private BarOrderMapper orderMapper;
    @Resource
    private BarOrderBatchMapper batchMapper;
    @Resource
    private BarOrderItemMapper itemMapper;
    @Resource
    private BarShiftLock shiftLock;
    @Resource
    private BarBizDayService bizDayService;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarStockService stockService;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarSmsDispatchService smsDispatchService;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarStaffOpLogService opLogService;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarPrinterService printerService;
    @Resource
    private BarShopSettingService shopSettingService;
    @Resource
    private BarPhotoService photoService;
    @Resource
    private BarPermService permService;
    @Resource
    private BarStaffNameService staffNameService;
    @Resource
    private TransactionTemplate transactionTemplate;
    /** 结清后的退款从单上拿掉了哪几杯（核心数，见 BarPayService.refundTakenCups）。模块用核心可以，核心不认识这里 */
    @Resource
    private BarPayService payService;
    /** 这张单的营业日在不在最近 7 天以内（核心算，见 BarOrderService.isRecent） */
    @Resource
    private BarOrderService orderService;
    @Resource
    private BarSmsCodeService smsCodeService;
    @Resource
    private BarModuleService moduleService;
    @Resource
    private BarPositionMapper positionMapper;

    private static final java.security.SecureRandom CARD_RNG = new java.security.SecureRandom();

    private static String genCardNo() {
        return "JK" + String.format("%06d", CARD_RNG.nextInt(1_000_000));
    }

    private static String genTakeCode() {
        return String.format("%06d", CARD_RNG.nextInt(1_000_000));
    }

    // ========== 存 ==========

    /**
     * 存酒要的东西。productId（从酒单选、从单上选）或 productName（手填客人自带的酒）给一个；orderId 是从哪张单上存（不是从单上存的空着）；
     * specText 是从单上存时选的是单上哪个规格（order-items 回的原样带回来，没有规格的空着；不是从单上存的不看它）；
     * copyCustomerFrom 是沿用同一张单上哪一瓶的客人（给了就不看 customerName、customerPhone）；days 空着用默认天数；
     * photoId 是传好的照片（只存一瓶时才能带）；requestId 是操作编号（防重复）
     */
    public record StoreCmd(Long productId, String productName, String specText, Long orderId, Long copyCustomerFrom,
                           String customerName, String customerPhone, int remain, int count,
                           String locker, Integer days, Long photoId, String requestId) {
    }

    /** 0.8.0 #11 批量存酒单项（fromOrder=true 时关联本桌订单并防超存） */
    public record StoreBatchItem(Long productId, String productName, int count, String specText, boolean fromOrder, Integer remain) {
        public StoreBatchItem(Long productId, String productName, int count, String specText, boolean fromOrder) {
            this(productId, productName, count, specText, fromOrder, 100);
        }
        public StoreBatchItem(Long productId, String productName, int count) {
            this(productId, productName, count, null, false, 100);
        }
    }

    /** 0.8.0 #11 批量存酒：单事务将多款酒水按整支（remain=100）入柜；支持关联桌台 orderId */
    public List<Long> storeBatch(List<StoreBatchItem> items, Long orderId, String customerName, String customerPhone, String locker, Integer days, String requestId) {
        permService.requireTableExt(BarPermService.ExtPerms::getTableWineStore, "存酒");
        if (items == null || items.isEmpty()) {
            throw exception(WINE_COUNT_INVALID);
        }
        if (orderId == null) {
            permService.requireStoreOtherWine();
        }
        String baseRid = StrUtil.blankToDefault(StrUtil.trim(requestId), null);
        if (baseRid != null && baseRid.length() > 30) {
            baseRid = cn.hutool.crypto.digest.DigestUtil.sha256Hex(baseRid).substring(0, 24);
        }
        final String ridPrefix = baseRid;
        final String phoneTrim = StrUtil.trim(customerPhone);
        final String resolvedName = StrUtil.isNotBlank(customerName) ? StrUtil.trim(customerName)
                : (phoneTrim != null && phoneTrim.length() >= 4 ? "尾号" + phoneTrim.substring(phoneTrim.length() - 4) : "客人");
        List<StoreCmd> cmds = new ArrayList<>();
        int idx = 0;
        int totalBottleCount = 0;
        boolean needOrderLock = false;
        for (StoreBatchItem it : items) {
            if (it == null || it.count() <= 0) {
                continue;
            }
            if (it.productId() == null) {
                throw exception(PRODUCT_NOT_EXISTS);
            }
            totalBottleCount = Math.addExact(totalBottleCount, it.count());
            if (totalBottleCount > COUNT_MAX) {
                throw exception(WINE_COUNT_INVALID);
            }
            String subRid = ridPrefix == null ? null : ridPrefix + ":" + (idx++);
            Long bindOrderId = (orderId != null && it.fromOrder()) ? orderId : null;
            if (bindOrderId == null) {
                permService.requireStoreOtherWine();
            } else {
                needOrderLock = true;
            }
            int initRemain = it.remain() == null ? 100 : it.remain();
            StoreCmd cmd = new StoreCmd(it.productId(), it.productName(), bindOrderId != null ? it.specText() : null,
                    bindOrderId, null, resolvedName, phoneTrim, initRemain, it.count(), locker, days, null, subRid);
            validateStoreCmd(cmd);
            cmds.add(cmd);
        }
        if (cmds.isEmpty()) {
            throw exception(WINE_COUNT_INVALID);
        }
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        final boolean lockFirst = needOrderLock;
        try {
            return transactionTemplate.execute(tx -> {
                // 锁序铁律：凡本批包含单上存酒，必须先锁 bar_order 再按班次锁，严禁先非单上存酒持班次锁后再锁订单引发 AB-BA 死锁
                BarOrderDO lockedOrder = lockFirst ? lockOrder(orderId) : null;
                if (lockFirst && lockedOrder == null) {
                    throw exception(WINE_ORDER_INVALID);
                }
                // 1.0.10 今日-8（6A）：同一次存酒订单所有酒水共用同一个酒卡号与取酒号（保持一瓶一行，不物理合表，老单不变）
                String batchCardNo = genCardNo();
                String batchTakeCode = genTakeCode();
                List<Long> allIds = new ArrayList<>();
                for (StoreCmd cmd : cmds) {
                    String rid = StrUtil.blankToDefault(StrUtil.trim(cmd.requestId()), null);
                    String sig = rid == null ? null : sigOf(cmd);
                    allIds.addAll(doStore(cmd, rid, sig, userId, batchCardNo, batchTakeCode, cmd.orderId() != null ? lockedOrder : null));
                }
                return allIds;
            });
        } catch (DuplicateKeyException e) {
            if (ridPrefix == null) {
                throw e;
            }
            // 事务外重放比对整批幂等结果，避免嵌套事务吞 DuplicateKeyException 导致 UnexpectedRollbackException(500)
            List<Long> replayed = new ArrayList<>();
            for (StoreCmd cmd : cmds) {
                String rid = StrUtil.blankToDefault(StrUtil.trim(cmd.requestId()), null);
                List<BarWineDO> done = byRequest(rid);
                if (done.isEmpty()) {
                    throw e;
                }
                replayed.addAll(sameStore(done, sigOf(cmd), cmd.count(), userId));
            }
            return replayed;
        }
    }

    private void validateStoreCmd(StoreCmd c) {
        if (c.remain() != 100 && !OPENED.contains(c.remain())) {
            throw exception(WINE_REMAIN_INVALID);
        }
        if (c.count() < 1 || c.count() > COUNT_MAX || (c.remain() != 100 && c.count() != 1)) {
            throw exception(WINE_COUNT_INVALID);
        }
        if (c.photoId() != null && c.count() != 1) {
            throw exception(WINE_PHOTO_ONE_BOTTLE);
        }
    }

    /** 存酒。返回新存的每一瓶的编号（同一个操作编号重复来的，回上次那几瓶） */
    public List<Long> store(StoreCmd c) {
        permService.requireTableExt(BarPermService.ExtPerms::getTableWineStore, "存酒");
        if (c.orderId() == null) {
            permService.requireStoreOtherWine();
        }
        validateStoreCmd(c);
        String rid = StrUtil.blankToDefault(StrUtil.trim(c.requestId()), null);
        String sig = rid == null ? null : sigOf(c);
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        try {
            return transactionTemplate.execute(tx -> doStore(c, rid, sig, userId));
        } catch (DuplicateKeyException e) {
            if (rid == null) {
                throw e;
            }
            // 同一个编号同时来了两次，后插的撞了唯一索引、整个回滚了。到事务外面查（读到的是最新提交的），照第一次的比
            List<BarWineDO> done = byRequest(rid);
            if (done.isEmpty()) {
                throw e;
            }
            return sameStore(done, sig, c.count(), userId);
        }
    }

    private List<Long> doStore(StoreCmd c, String rid, String sig, Long userId) {
        return doStore(c, rid, sig, userId, null, null, null);
    }

    private List<Long> doStore(StoreCmd c, String rid, String sig, Long userId, String sharedCardNo, String sharedTakeCode, BarOrderDO preLockedOrder) {
        // ① 在单上存：先锁这张单，是这次在数据库里的第一件事（storeBatch 已锁过则直接复用）
        BarOrderDO order = null;
        if (c.orderId() != null) {
            order = (preLockedOrder != null && Objects.equals(preLockedOrder.getId(), c.orderId()))
                    ? preLockedOrder : lockOrder(c.orderId());
            if (order == null) {
                throw exception(WINE_ORDER_INVALID);
            }
        }
        // ② 查重：锁单之后的第一次普通读（不是在单上存的，就是事务里的第一次读）。要在判断单子状态之前：
        //    上一次可能已经存成了、单子随后又被撤台并走，重试也要原样回上次那几瓶
        if (rid != null) {
            List<BarWineDO> done = byRequest(rid);
            if (!done.isEmpty()) {
                return sameStore(done, sig, c.count(), userId);
            }
        }
        if (order != null && !storable(order)) {
            throw exception(WINE_ORDER_INVALID);
        }
        // 只认营业日在最近 7 天以内的单（类开头第一部分第 2 条），老单从存酒页新增
        if (order != null && !orderService.isRecent(order)) {
            throw exception(WINE_ORDER_TOO_OLD, BarOrderService.DAY_LOG_MAX_DAYS);
        }
        // v1.7.0 #5 (L3 Carbon P0-1)：无「其他存酒」权限严禁借用已清台历史单或吧台直点单补存，仅限当前已开台在桌订单
        if (order != null && (order.getOpenKey() == null || order.isQuickOrder())) {
            permService.requireStoreOtherWine();
        }
        // 1.1.3 #14：校验商品存酒策略（仅整支可存严禁非整支入柜；兼容历史未显式设置策略的老商品）
        BarProductDO prodForPolicy = c.productId() != null ? productMapper.selectById(c.productId()) : null;
        if (prodForPolicy != null && Objects.equals(prodForPolicy.getStoragePolicy(), BarProductDO.STORAGE_WHOLE_ONLY) && c.remain() != 100) {
            throw invalidParamException("「" + prodForPolicy.getName() + "」仅支持整支存酒，不能存余瓶");
        }
        // ③ 酒：从单上存的照单上那一样抄（按酒款 + 规格），不能超过单上这个规格的份数；从酒单选的照酒单抄；都没有就是手填的
        Set<Long> family = order == null ? Set.of() : orderFamily(order.getId());
        String spec = order == null ? null : specOf(c.specText());
        String name;
        String pic = null;
        if (order != null) {
            // v1.7.0 #5：严禁存入套餐父行；若本店已配置可存酒策略，从桌台订单存入时严禁将不可存商品（storagePolicy=0）存入柜中
            if ((prodForPolicy != null && Objects.equals(prodForPolicy.getProductType(), BarProductDO.TYPE_COMBO))
                    || (tenantHasConfiguredStorableProducts() && !isProductStorable(prodForPolicy))) {
                throw exception(WINE_ORDER_PRODUCT_INVALID);
            }
            List<BarOrderItemDO> items = c.productId() == null ? List.of() : drinkItems(order.getId(), c.productId(), spec, prodForPolicy);
            if (items.isEmpty()) {
                throw exception(WINE_ORDER_PRODUCT_INVALID);
            }
            // 单上这个规格还算客人的几份：点的 − 退的 − 结清后退款拿掉的（已全退单可存份数归零，先退掉这瓶的钱再存，存不进）
            long quantity = isOrderFullyRefunded(order) ? 0L : roomOf(items, payService.refundTakenCups(order.getId()));
            LambdaQueryWrapperX<BarWineDO> sameSpec = new LambdaQueryWrapperX<>();
            sameSpec.in(BarWineDO::getOrderId, family);
            sameSpec.eq(BarWineDO::getProductId, c.productId());
            sameSpec.notIn(BarWineDO::getStatus, BarWineDO.STATUS_VOID, BarWineDO.STATUS_REJECTED);
            if (spec == null) {
                sameSpec.isNull(BarWineDO::getSpecText);
            } else {
                sameSpec.eq(BarWineDO::getSpecText, spec);
            }
            long stored = wineMapper.selectCount(sameSpec);
            long left = Math.max(0L, quantity - stored);
            if (c.count() > left) {
                throw exception(WINE_ORDER_EXCEEDED, (int) Math.min(Integer.MAX_VALUE, left));
            }
            BarOrderItemDO first = items.get(0);
            name = first.getProductName();
            pic = items.stream().map(BarOrderItemDO::getPicUrl).filter(StrUtil::isNotBlank).findFirst().orElse(null);
        } else if (c.productId() != null) {
            BarProductDO product = prodForPolicy;
            if (product == null) {
                throw exception(PRODUCT_NOT_EXISTS);
            }
            // v1.7.0 #5 (L3 Carbon P1-4)：其他存酒同样严禁存入套餐父行与显式不可存商品
            if (Objects.equals(product.getProductType(), BarProductDO.TYPE_COMBO)
                    || (tenantHasConfiguredStorableProducts() && !isProductStorable(product))) {
                throw exception(WINE_ORDER_PRODUCT_INVALID);
            }
            name = product.getName();
            pic = product.getPicUrl();
        } else {
            name = StrUtil.trim(c.productName());
            if (StrUtil.isBlank(name)) {
                throw invalidParamException("请选是哪款酒，或者填上酒名");
            }
        }
        // ④ 客人：沿用同一张单上那一瓶的（店员手里拿不到完整号码），或者现填的
        String[] customer = customerOf(c, family);
        // 1.0.5 Batch 1：若未手工指定天数，优先取商品单品覆盖天数（storageDays），为空则跟随门店默认天数（90天），存入瞬间落死 expireAt
        Integer prodDays = null;
        if (c.days() == null && prodForPolicy != null
                && (prodForPolicy.getStoragePolicy() == null || prodForPolicy.getStoragePolicy() > BarProductDO.STORAGE_NONE)
                && prodForPolicy.getStorageDays() != null && prodForPolicy.getStorageDays() > 0) {
            prodDays = prodForPolicy.getStorageDays();
        }
        int days = c.days() != null ? c.days() : (prodDays != null ? prodDays : defaultDays());
        // ⑤ 按住班次（有班记在这一班，没班不开），到期日 = 这一次的营业日 + 存几天
        BarShiftLock.Held held = shiftLock.holdIfOpen();
        LocalDateTime now = LocalDateTime.now();
        LocalDate bizDate = bizDateOf(held, now);
        String locker = StrUtil.trimToNull(c.locker());
        List<Long> ids = new ArrayList<>();
        BarWineLogDO firstLog = null;
        // 1.0.4 #3 (2A) + Carbon P1-2：岗位级「存酒免审直入柜」为唯一真相源（老门店 audit_required=1 已在 SQL 106 迁移至岗位并清零）
        boolean needAudit = !permService.current().isCanStoreWineDirect();
        // 1.0.10 今日-8：单笔存多瓶同样共用同一个酒卡号与取酒号
        String orderCardNo = StrUtil.isNotBlank(sharedCardNo) ? sharedCardNo : genCardNo();
        String orderTakeCode = StrUtil.isNotBlank(sharedTakeCode) ? sharedTakeCode : genTakeCode();
        // 1.6.0 #16（L3 双红队修复）：统一仅以 autoStockDocOnDailyClose 作为唯一开关真相源，消除隐形旧开关 OR 打架
        boolean autoStockInSnap = shopSettingService.autoStockDocOnDailyClose() && c.remain() >= 100;
        for (int i = 0; i < c.count(); i++) {
            BarWineDO wine = new BarWineDO();
            wine.setCustomerName(customer[0]);
            wine.setCustomerPhone(customer[1]);
            wine.setProductId(c.productId());
            wine.setProductName(name);
            wine.setSpecText(spec);
            wine.setPicUrl(pic);
            wine.setRemain(c.remain());
            wine.setLocker(locker);
            wine.setCardNo(orderCardNo);
            wine.setTakeCode(orderTakeCode);
            wine.setStatus(needAudit ? BarWineDO.STATUS_PENDING_AUDIT : BarWineDO.STATUS_STORED);
            wine.setStoredBy(userId);
            wine.setStoredAt(now);
            wine.setExpireAt(bizDate.plusDays(days));
            wine.setOrderId(order == null ? null : order.getId());
            wine.setTableNo(order == null ? null : order.getTableNo());
            wine.setPhoneMiss(0);
            wine.setRequestId(rid);
            wine.setBottleNo(rid == null ? null : i + 1);
            wine.setRequestSig(sig);
            wine.setAutoStockIn(autoStockInSnap);
            // 同一个编号同时来了两次：后插的在第一瓶这里撞唯一索引（DuplicateKeyException），整个回滚，见 store
            wineMapper.insert(wine);
            BarWineLogDO log = log(wine.getId(), BarWineLogDO.TYPE_STORE, c.remain(), null, needAudit ? "待入库审核" : null, held, now, null, wine.getProductId(), null);
            if (firstLog == null) {
                firstLog = log;
            }
            ids.add(wine.getId());
        }
        // ⑥ 照片挂在这一瓶的存入记录上（只有一瓶），地址也记在这一瓶上
        if (c.photoId() != null) {
            String url = attachPhoto(c.photoId(), firstLog);
            BarWineDO update = new BarWineDO();
            update.setId(ids.get(0));
            update.setPhotoUrl(url);
            wineMapper.updateById(update);
        }
        // 1.6.0 #16：存酒不再实时生成 CJ 入库单，统一于当日日结按门店参数汇总生成
        // Helium P2-6：仅免审直入柜（!needAudit）当场发存酒成功短信；需审核的改在 reviewStoreAudit 审核通过后再发
        if (!needAudit && StrUtil.isNotBlank(customer[1])) {
            boolean showDet = Boolean.TRUE.equals(shopSettingService.smsConfig().getWineStoreShowDetail());
            String msg = showDet
                    ? ("您已成功存酒「" + StrUtil.nullToEmpty(name) + "」×" + c.count() + "，有效期 " + days + " 天。")
                    : ("您已成功办理存酒 " + c.count() + " 瓶，有效期 " + days + " 天。");
            smsDispatchService.dispatch(BarSmsDispatchService.TYPE_WINE_STORE, customer[1], msg, ids.isEmpty() ? null : ids.get(0));
        }
        // 1.3.0 Slice 6A：免审直存成功在事务提交后触发存取酒打印机出票
        if (!needAudit && !ids.isEmpty()) {
            printerService.dispatchWineStoreAfterCommit(
                    ids.get(0), "wine:store:" + ids.get(0),
                    order == null ? "" : StrUtil.nullToEmpty(order.getTableNo()),
                    customer[0], customer[1], name, c.count(), days);
        }
        opLogService.record(cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffOpLogDO.ACT_WINE,
                ids.isEmpty() ? null : ids.get(0), "存酒「" + StrUtil.nullToEmpty(name) + "」×" + c.count());
        return ids;
    }

    /** 这个操作编号存过的那几瓶，按第几瓶排 */
    private List<BarWineDO> byRequest(String rid) {
        return wineMapper.selectList(new LambdaQueryWrapperX<BarWineDO>()
                .eq(BarWineDO::getRequestId, rid).orderByAsc(BarWineDO::getBottleNo));
    }

    /**
     * 同一个操作编号又来了：同一个人、同样瓶数、签名一样（填的一模一样），原样回上次那几瓶；不一样报"操作编号重复了"。
     * 只跟存进去那一刻记下的签名比（类开头第一部分第 5 条）：不读这几瓶现在的样子，也不读别的瓶（沿用来的那一瓶）的手机号。
     * 签名是空的（加签名那一栏之前存的）认不出是不是同一次，一律当不一样
     */
    private static List<Long> sameStore(List<BarWineDO> done, String sig, int count, Long userId) {
        boolean same = sig != null && done.size() == count
                && done.stream().allMatch(w -> Objects.equals(w.getStoredBy(), userId) && sig.equals(w.getRequestSig()));
        if (!same) {
            throw exception(REQUEST_ID_REUSED);
        }
        return done.stream().map(BarWineDO::getId).toList();
    }

    /**
     * 这一次存酒请求的签名：除了操作编号以外填的每一样（酒和规格、余量、几瓶、哪张单、客人、酒柜格子、存多久、照片），
     * 照后端认的样子拼起来（去掉首尾空格；有酒单编号就不看手填的酒名；沿用客人只记沿用的是哪一瓶，不看称呼和手机号；
     * 规格只有从单上存、单上那一行有规格时才拼进去，没有规格的签名跟加规格以前一样），
     * 取 SHA-256 写成 64 位十六进制。存的时候记在每一瓶上，同一个编号再来只跟它比
     */
    static String sigOf(StoreCmd c) {
        String product = c.productId() != null ? "p:" + c.productId() : "n:" + StrUtil.trim(c.productName());
        String customer = c.copyCustomerFrom() != null ? "c:" + c.copyCustomerFrom()
                : "t:" + StrUtil.trim(c.customerName()) + "\u0001" + StrUtil.trim(c.customerPhone());
        String spec = c.orderId() == null ? null : specOf(c.specText());
        String text = String.join("\u0002", product, String.valueOf(c.remain()), String.valueOf(c.count()),
                String.valueOf(c.orderId()), customer, String.valueOf(StrUtil.trimToNull(c.locker())),
                String.valueOf(c.days()), String.valueOf(c.photoId()));
        if (spec != null) {
            text += "\u0002s:" + spec;
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * 这一次存的客人：{称呼, 手机号}。沿用的照那一瓶抄：必须是同一张单上的（family 是这张单和并进来的单；不是从单上存的 family 是空），
     * 不然报"只能沿用同一张单上的客人"
     */
    private String[] customerOf(StoreCmd c, Set<Long> family) {
        if (c.copyCustomerFrom() != null) {
            String[] copied = family.isEmpty() ? null : copiedCustomer(c.copyCustomerFrom(), family);
            if (copied == null) {
                throw exception(WINE_CUSTOMER_INVALID);
            }
            return copied;
        }
        // 接口上已经查过（称呼必填、手机号 11 位），这里兜一道
        String name = StrUtil.trim(c.customerName());
        String phone = StrUtil.trim(c.customerPhone());
        if (StrUtil.isBlank(name) || phone == null || !PHONE.matcher(phone).matches()) {
            throw invalidParamException("请填客人的称呼和 11 位手机号");
        }
        return new String[]{name, phone};
    }

    /**
     * 照存过的那一瓶抄客人：{称呼, 手机号}。那一瓶必须是从这几张单（family：这张单和并进来的单）上存的、而且还存着
     * （已取完、已作废的只给店主看，不拿来沿用：类开头第一部分第 2 条）；查不到、对不上回空
     */
    private String[] copiedCustomer(Long wineId, Set<Long> family) {
        BarWineDO src = wineMapper.selectById(wineId);
        if (src == null || src.getOrderId() == null || !family.contains(src.getOrderId())
                || !Objects.equals(src.getStatus(), BarWineDO.STATUS_STORED)) {
            return null;
        }
        return new String[]{src.getCustomerName(), src.getCustomerPhone()};
    }

    // ========== 在单上存之前：这张单上能存什么 ==========

    /**
     * 单上能存的一样：一款酒的一个规格（specText，没有规格是空）、单上这个规格的份数（点的 − 退的 − 结清后退款拿掉的，送的也算，
     * 见 {@link #roomOf}）、已经从这张单存了几瓶这个规格的（作废的不算）、结清后退款拿掉了几份（refunded：按杯退满了钱的杯、
     * 退了券的套餐杯，这几份不能再存；quantity 已经扣掉了。按杯只退一部分的补偿不算）。还能存 quantity − stored 瓶。
     * 退过款、份数扣到 0 的照样列出来（商家端灰着写"已退款"，不让它从列表里消失、店员不知道为什么存不进）；全退单了的不列
     */
    public record OrderProduct(Long productId, String productName, String specText, String picUrl, int quantity, int stored,
                               int refunded, int left, Integer storagePolicy, Long categoryId, String categoryName,
                               String unitName, Integer price) {
    }

    /** v1.7.0 #5：本桌已取酒未归柜（在饮中）酒水，支持原瓶回存（脱敏仅回手机尾号） */
    public record InUseWine(Long wineId, Long productId, String productName, String specText, String picUrl,
                            int remain, String locker, String cardNo, String customerName, String phoneTail,
                            Integer storagePolicy) {
    }

    /** 这张单上最近存过、还存着的那一位客人：那一瓶的编号、称呼、手机尾号（店员只拿得到尾号） */
    public record OrderCustomer(Long wineId, String customerName, String phoneTail) {
    }

    /** 在单上存酒之前看的：这张单的桌号、单上能存的酒（单点的和套餐里的杯按酒款 + 规格合在一起）、本桌取酒未归柜酒水、能沿用的客人与权限状态 */
    public record OrderItems(Long orderId, String tableNo, List<OrderProduct> products, OrderCustomer customer,
                             List<InUseWine> inUseWines, boolean canStoreOther, boolean hasStorable) {
    }

    /** 单上的一样酒怎么分组：酒款 + 规格（没有规格是空） */
    private record DrinkKey(Long productId, String spec) {
    }

    /** v1.7.0 #5：本店是否显式配置过可存酒水（storagePolicy > 0 或 canStore = true） */
    private boolean tenantHasConfiguredStorableProducts() {
        return productMapper.selectCount(new LambdaQueryWrapperX<BarProductDO>()
                .and(w -> w.gt(BarProductDO::getStoragePolicy, BarProductDO.STORAGE_NONE)
                        .or().eq(BarProductDO::getCanStore, true))) > 0;
    }

    private static boolean isProductStorable(BarProductDO p) {
        if (p == null) {
            return false;
        }
        if (Objects.equals(p.getProductType(), BarProductDO.TYPE_COMBO)) {
            return false;
        }
        return (p.getStoragePolicy() != null && p.getStoragePolicy() > BarProductDO.STORAGE_NONE)
                || Boolean.TRUE.equals(p.getCanStore());
    }

    /** v1.7.0 #5：本单有效可存批次集合（含已付款与已出票后结单、赠送单；严格排除未出票先付 prepayPending 与已取消 prepayCanceled） */
    private Set<Long> validStorableBatchIds(Long orderId) {
        if (orderId == null) {
            return Set.of();
        }
        List<BarOrderBatchDO> batches = batchMapper.selectList(new LambdaQueryWrapperX<BarOrderBatchDO>()
                .eq(BarOrderBatchDO::getOrderId, orderId));
        Set<Long> valid = new HashSet<>();
        for (BarOrderBatchDO b : batches) {
            if (b != null && b.getId() != null
                    && !Boolean.TRUE.equals(b.getPrepayPending())
                    && !Boolean.TRUE.equals(b.getPrepayCanceled())) {
                valid.add(b.getId());
            }
        }
        return valid;
    }

    private Map<Long, BarProductSkuDO> loadSkuMap(List<BarOrderItemDO> items) {
        Set<Long> skuIds = new HashSet<>();
        for (BarOrderItemDO it : items) {
            if (it != null && it.getSkuId() != null && it.getSkuId() > 0) {
                skuIds.add(it.getSkuId());
            }
        }
        Map<Long, BarProductSkuDO> map = new HashMap<>();
        if (!skuIds.isEmpty()) {
            for (BarProductSkuDO sk : productSkuMapper.selectBatchIds(skuIds)) {
                if (sk != null && sk.getId() != null) {
                    map.put(sk.getId(), sk);
                }
            }
        }
        return map;
    }

    /** v1.7.0 #5 (L3 Carbon P0-1)：仅整支可存(storagePolicy=1)商品按 SKU.isWholeBottle 判定，散杯(isWholeBottle=false 且 unitRatio<=1)不可兑存整支 */
    private static boolean isItemSkuStorable(BarProductDO prod, BarOrderItemDO item, Map<Long, BarProductSkuDO> skuMap) {
        if (prod == null || !Objects.equals(prod.getStoragePolicy(), BarProductDO.STORAGE_WHOLE_ONLY)) {
            return true;
        }
        if (item == null || item.getSkuId() == null) {
            return true;
        }
        BarProductSkuDO sku = skuMap.get(item.getSkuId());
        if (sku == null) {
            return true;
        }
        return Boolean.TRUE.equals(sku.getIsWholeBottle()) || unitRatioOf(item) > 1;
    }

    public OrderItems orderItems(Long orderId) {
        BarOrderDO order = orderId == null ? null : orderMapper.selectById(orderId);
        if (order == null || !storable(order)) {
            throw exception(WINE_ORDER_INVALID);
        }
        if (!orderService.isRecent(order)) {
            throw exception(WINE_ORDER_TOO_OLD, BarOrderService.DAY_LOG_MAX_DAYS);
        }
        // v1.7.0 #5 (L3 Carbon P0-1)：非在桌开台订单（已清台历史单 / 吧台直点单）需具备「其他存酒」权限
        if (order.getOpenKey() == null || order.isQuickOrder()) {
            permService.requireStoreOtherWine();
        }
        Set<Long> family = orderFamily(order.getId());
        Set<Long> validBatches = validStorableBatchIds(order.getId());
        boolean strictStorable = tenantHasConfiguredStorableProducts();
        // 单上的酒，按酒款 + 规格合并（套餐父行不算，仅算单点与套餐/团购拆出子杯）；严格排除未出票先付单、已取消批次与换品待补差项
        Map<DrinkKey, long[]> quantity = new LinkedHashMap<>();
        Map<DrinkKey, BarOrderItemDO> firstItem = new HashMap<>();
        boolean fullyRefunded = isOrderFullyRefunded(order);
        Map<Long, Integer> taken = fullyRefunded ? Map.of() : payService.refundTakenCups(order.getId());
        List<BarOrderItemDO> items = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                .eq(BarOrderItemDO::getOrderId, order.getId()).orderByAsc(BarOrderItemDO::getId));
        Map<Long, BarProductSkuDO> skuMap = loadSkuMap(items);
        Set<Long> allProdIds = new HashSet<>();
        for (BarOrderItemDO item : items) {
            if (isDrink(item) && item.getProductId() != null && item.getProductId() > 0) {
                allProdIds.add(item.getProductId());
            }
        }
        // 本桌已取酒未归柜（在饮中）酒水，用于原瓶回存
        List<BarWineDO> inUseRows = wineMapper.selectList(new LambdaQueryWrapperX<BarWineDO>()
                .eq(BarWineDO::getStatus, BarWineDO.STATUS_STORED)
                .eq(BarWineDO::getInUseOrderId, order.getId())
                .orderByDesc(BarWineDO::getId));
        for (BarWineDO iw : inUseRows) {
            if (iw.getProductId() != null && iw.getProductId() > 0) {
                allProdIds.add(iw.getProductId());
            }
        }
        Map<Long, BarProductDO> prodMap = new HashMap<>();
        if (!allProdIds.isEmpty()) {
            for (BarProductDO pr : productMapper.selectBatchIds(allProdIds)) {
                if (pr != null && pr.getId() != null) {
                    prodMap.put(pr.getId(), pr);
                }
            }
        }
        Set<Long> catIds = prodMap.values().stream()
                .map(BarProductDO::getCategoryId).filter(id -> id != null && id > 0).collect(Collectors.toSet());
        Map<Long, String> catNameMap = new HashMap<>();
        if (!catIds.isEmpty()) {
            for (BarCategoryDO cat : categoryMapper.selectBatchIds(catIds)) {
                if (cat != null && cat.getId() != null) {
                    catNameMap.put(cat.getId(), cat.getName());
                }
            }
        }
        for (BarOrderItemDO item : items) {
            if (!isDrink(item)) {
                continue;
            }
            if (item.getBatchId() != null && !validBatches.contains(item.getBatchId())) {
                continue;
            }
            if (Boolean.TRUE.equals(item.getSwapDiffPending())) {
                continue;
            }
            BarProductDO prod = prodMap.get(item.getProductId());
            if (strictStorable && !isProductStorable(prod)) {
                continue;
            }
            if (!isItemSkuStorable(prod, item, skuMap)) {
                continue;
            }
            DrinkKey key = new DrinkKey(item.getProductId(), specOf(item.getSpecText()));
            long[] q = quantity.computeIfAbsent(key, k -> new long[2]);
            q[0] += fullyRefunded ? 0L : roomOf(item, taken);
            q[1] += (long) Math.max(0, netQuantity(item)) * unitRatioOf(item);
            BarOrderItemDO seen = firstItem.get(key);
            if (seen == null || (StrUtil.isBlank(seen.getPicUrl()) && StrUtil.isNotBlank(item.getPicUrl()))) {
                firstItem.put(key, item);
            }
        }
        // 从这张单（和并进来的单）存过的：每款每个规格几瓶（作废与驳回的不算），最近存的、还存着的那一瓶是谁
        List<BarWineDO> wines = wineMapper.selectList(new LambdaQueryWrapperX<BarWineDO>()
                .in(BarWineDO::getOrderId, family).orderByDesc(BarWineDO::getId));
        Map<DrinkKey, Long> stored = wines.stream()
                .filter(w -> w.getProductId() != null
                        && !Objects.equals(w.getStatus(), BarWineDO.STATUS_VOID)
                        && !Objects.equals(w.getStatus(), BarWineDO.STATUS_REJECTED))
                .collect(Collectors.groupingBy(w -> new DrinkKey(w.getProductId(), specOf(w.getSpecText())), Collectors.counting()));
        List<OrderProduct> products = new ArrayList<>();
        quantity.forEach((key, q) -> {
            // 全退单了（单上已经没有了）的不列；退过款、份数扣到 0 的照样列（商家端写"已退款"）
            if (q[1] <= 0) {
                return;
            }
            BarOrderItemDO item = firstItem.get(key);
            BarProductDO prod = prodMap.get(key.productId());
            int qtyInt = (int) Math.min(Integer.MAX_VALUE, q[0]);
            int storedInt = stored.getOrDefault(key, 0L).intValue();
            int leftInt = Math.max(0, qtyInt - storedInt);
            Integer sp = prod == null ? BarProductDO.STORAGE_ALL
                    : (prod.getStoragePolicy() != null ? prod.getStoragePolicy()
                    : (Boolean.TRUE.equals(prod.getCanStore()) ? BarProductDO.STORAGE_WHOLE_ONLY : BarProductDO.STORAGE_NONE));
            Long catId = prod == null ? null : prod.getCategoryId();
            String catName = catId == null ? null : catNameMap.get(catId);
            String unitName = prod == null ? null : prod.getUnitName();
            Integer price = prod != null && prod.getPrice() != null ? prod.getPrice() : item.getUnitPrice();
            products.add(new OrderProduct(key.productId(), item.getProductName(), key.spec(),
                    StrUtil.isNotBlank(item.getPicUrl()) ? item.getPicUrl() : (prod == null ? null : prod.getPicUrl()),
                    qtyInt, storedInt,
                    (int) Math.min(Integer.MAX_VALUE, Math.max(0L, q[1] - q[0])),
                    leftInt, sp, catId, catName, unitName, price));
        });
        List<InUseWine> inUseWines = inUseRows.stream().map(w -> {
            BarProductDO prod = w.getProductId() == null ? null : prodMap.get(w.getProductId());
            Integer sp = prod == null ? BarProductDO.STORAGE_ALL
                    : (prod.getStoragePolicy() != null ? prod.getStoragePolicy()
                    : (Boolean.TRUE.equals(prod.getCanStore()) ? BarProductDO.STORAGE_WHOLE_ONLY : BarProductDO.STORAGE_NONE));
            return new InUseWine(
                    w.getId(), w.getProductId(), w.getProductName(), w.getSpecText(),
                    StrUtil.isNotBlank(w.getPicUrl()) ? w.getPicUrl() : (prod == null ? null : prod.getPicUrl()),
                    w.getRemain() == null ? 100 : w.getRemain(),
                    w.getLocker(), w.getCardNo(), w.getCustomerName(), tailOf(w.getCustomerPhone()), sp);
        }).toList();
        // 能沿用的客人只从还存着的那几瓶里挑（已取完、已作废的只给店主看，不从这里回它的客人）
        BarWineDO last = wines.stream().filter(w -> Objects.equals(w.getStatus(), BarWineDO.STATUS_STORED)).findFirst().orElse(null);
        OrderCustomer customer = last == null ? null
                : new OrderCustomer(last.getId(), last.getCustomerName(), tailOf(last.getCustomerPhone()));
        boolean canStoreOther = permService.canStoreOtherWine();
        boolean hasStorable = products.stream().anyMatch(p -> p.left() > 0) || !inUseWines.isEmpty();
        return new OrderItems(order.getId(), order.getTableNo(), products, customer, inUseWines, canStoreOther, hasStorable);
    }

    /** 单子能不能存酒：进行中（含反结账中）、已结账的能；撤台、并走的不能 */
    private static boolean storable(BarOrderDO order) {
        return Objects.equals(order.getStatus(), BarOrderDO.STATUS_OPEN) || Objects.equals(order.getStatus(), BarOrderDO.STATUS_PAID);
    }

    /**
     * 这张单，加上并台并进来的单（一层层往前找）。并台时那张单的酒都挪到了这张单上，从那张单存过的酒也算这张单的：
     * 数"已经存了几瓶"、沿用客人都按这几张单算
     */
    private Set<Long> orderFamily(Long orderId) {
        Set<Long> family = new LinkedHashSet<>();
        family.add(orderId);
        List<Long> frontier = List.of(orderId);
        // 并台并几层就找几层；最多找 20 层（防万一数据成了环）
        for (int depth = 0; depth < 20 && !frontier.isEmpty(); depth++) {
            List<Long> next = orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                            .select(BarOrderDO::getId)
                            .eq(BarOrderDO::getStatus, BarOrderDO.STATUS_MERGED)
                            .in(BarOrderDO::getMergedInto, frontier))
                    .stream().map(BarOrderDO::getId).filter(family::add).toList();
            frontier = next;
        }
        return family;
    }

    private List<BarOrderItemDO> drinkItems(Long orderId, Long productId, String spec) {
        BarProductDO prod = productId == null ? null : productMapper.selectById(productId);
        return drinkItems(orderId, productId, spec, prod);
    }

    /** 这张单上某一款酒某一个规格（spec 空是没有规格的那几行）的明细：单点的和套餐里的杯（排除未出票先付、已取消、换品待补差与仅整支商品的散杯 SKU） */
    private List<BarOrderItemDO> drinkItems(Long orderId, Long productId, String spec, BarProductDO prod) {
        Set<Long> validBatches = validStorableBatchIds(orderId);
        List<BarOrderItemDO> raw = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                        .eq(BarOrderItemDO::getOrderId, orderId).eq(BarOrderItemDO::getProductId, productId)
                        .orderByAsc(BarOrderItemDO::getId))
                .stream().filter(BarWineService::isDrink)
                .filter(item -> item.getBatchId() == null || validBatches.contains(item.getBatchId()))
                .filter(item -> !Boolean.TRUE.equals(item.getSwapDiffPending()))
                .filter(item -> Objects.equals(specOf(item.getSpecText()), spec)).toList();
        if (raw.isEmpty() || prod == null || !Objects.equals(prod.getStoragePolicy(), BarProductDO.STORAGE_WHOLE_ONLY)) {
            return raw;
        }
        Map<Long, BarProductSkuDO> skuMap = loadSkuMap(raw);
        return raw.stream().filter(item -> isItemSkuStorable(prod, item, skuMap)).toList();
    }

    /** 规格怎么比：去掉首尾空格，空的（没有规格）一律当 null。单上那一行抄的、前端带回来的、存在这一瓶上的都照这个比 */
    private static String specOf(String specText) {
        return StrUtil.trimToNull(specText);
    }

    /** 能从单上存的一样：普通单点（不含店内套餐父行）和套餐子杯，且有酒款编号 */
    private static boolean isDrink(BarOrderItemDO item) {
        return BarOrderItemDO.countsForOps(item)
                && item.getProductId() != null && item.getProductId() > 0;
    }

    /** 1.1.4 #1：订单明细与基准存酒单位（支）的换算倍率（如 1 打 = 12 支，默认 1） */
    private static int unitRatioOf(BarOrderItemDO item) {
        return item != null && item.getUnitRatio() != null && item.getUnitRatio() >= 1 ? item.getUnitRatio() : 1;
    }

    /** 单上的份数：点的 − 退的（送的也算客人的） */
    private static int netQuantity(BarOrderItemDO item) {
        return nz(item.getQuantity()) - nz(item.getVoidQuantity());
    }

    /**
     * 单上这一行还算客人的几支（存酒的口径，在单上存、可存几瓶、退单和退款之前的核对都用它）：
     * (点的 − 退的 − 结清后退款拿掉的) × 换算倍率 unitRatio（如点 1 打对应 12 支，每支独立入柜与库存 CJ/QJ 严格对称）。送的也算客人的
     */
    private static long roomOf(BarOrderItemDO item, Map<Long, Integer> taken) {
        int remUnits = Math.max(0, netQuantity(item) - taken.getOrDefault(item.getId(), 0));
        return (long) remUnits * unitRatioOf(item);
    }

    /** 这几行加起来还算客人的几支（同 {@link #roomOf(BarOrderItemDO, Map)}，使用 long 累加防大数量×多倍规格溢出） */
    private static long roomOf(List<BarOrderItemDO> items, Map<Long, Integer> taken) {
        long sum = 0L;
        for (BarOrderItemDO item : items) {
            sum += roomOf(item, taken);
        }
        return sum;
    }

    // ========== 从单上拿掉酒之前（核心的退单、退款问过来，见 BarVoidCheckHook） ==========

    /**
     * 退单之前：这次退完，单上每款酒每个规格剩下的份数，不能比从这张单（和并进来的单）存起来的瓶数少（作废的不算，取完的算），
     * 跟存的时候"不能多存"是同一条（类开头第一部分第 2 条）。按"酒款 + 规格"比；套餐下面的杯跟单点的规格一样的合在一起数。
     * 多出来的那几瓶还存着：报"麦卡伦 12 年 存着酒（王先生 · 尾号 6621），先在存酒里作废再退单"（客人是最近存的那一瓶的；
     * 作废不了存酒的人看到的是"请店主在存酒里作废后再退单"，见 {@link #voidStep}）；
     * 要让出来的瓶里有已经取走的（取完的作废不了）：报"麦卡伦 12 年 存的酒已经取走了，退不了这么多"。
     * 不看这家店现在开没开存酒：关了以后存着的酒照样能取，照样要拦。这张单从来没存过酒就什么都不做。
     * 调用时这张单已经锁住（从单上存也是先锁这张单，两边排着队，不会漏），这里只读
     */
    @Override
    public void beforeVoid(BarOrderDO order, List<BarVoidCheckHook.Cut> cuts) {
        requireRoom(order, cuts, null, WINE_VOID_STORED, WINE_VOID_TAKEN);
    }

    /**
     * 已结清的单上退款之前（收尾后补，类开头第一部分第 2 条）：按杯退勾到的杯、退套餐券那一份下面的杯算从单上拿掉了，
     * 跟退单守同一条：退完单上这款酒这个规格剩的份数（点的 − 退的 − 以前退款拿掉的 − 这一次的），不能比存起来的瓶数少。
     * - 按杯退满了钱的杯，多出来的还存着："麦卡伦 12 年 存着酒（王先生 · 尾号 6621），先在存酒里作废再退款"
     *   （按杯只退一部分的补偿不算拿掉，核心不问到这里）；取走了的："麦卡伦 12 年 存的酒已经取走了，退不了这么多"
     *   （少退一点、或者少勾一杯，照常能退）。
     * - 退套餐券写清是哪个套餐里的哪一杯（setName 是套餐名）："威士忌套餐里的麦卡伦 12 年 存着酒（…），先在存酒里作废再退券"；
     *   取走了的："威士忌套餐里的麦卡伦 12 年 存的酒已经取走了，退不了券"（券只能整张退，没有按比例，也改不了金额）。
     * - 作废不了存酒的人（现在店主以外的人）看到的"先在存酒里作废"换成"请店主在存酒里作废后"（{@link #voidStep}）。
     * 按比例的退款、没结清的单上的退款，核心不问到这里。不看开没开存酒；调用时这张单已经锁住，这里只读
     */
    @Override
    public void beforeRefund(BarOrderDO order, List<BarVoidCheckHook.Cut> cuts, String setName) {
        if (setName == null) {
            requireRoom(order, cuts, null, WINE_REFUND_STORED, WINE_REFUND_TAKEN);
        } else {
            requireRoom(order, cuts, StrUtil.isBlank(setName) ? "团购套餐" : setName.trim(), WINE_COUPON_STORED, WINE_COUPON_TAKEN);
        }
    }

    /**
     * 退单、退款共用的核对：这一次从单上拿掉 cuts 以后，每款酒每个规格还算客人的份数（{@link #roomOf}：点的 − 退的 − 以前退款拿掉的，
     * 再减这一次的），不能比从这张单（和并进来的单）存起来的瓶数少（作废的不算，取完的算）。
     * 多出来的那几瓶还存着报 storedCode（酒名、客人：最近存的那一瓶的，作废那一步看是谁在做，见 {@link #voidStep}）；
     * 要让出来的瓶里有已经取走的报 takenCode（酒名）。
     * setName 不是空时酒名写成"威士忌套餐里的麦卡伦 12 年"（退券）。这张单从来没存过这几款酒就什么都不做
     */
    private void requireRoom(BarOrderDO order, List<BarVoidCheckHook.Cut> cuts, String setName,
                             ErrorCode storedCode, ErrorCode takenCode) {
        Map<DrinkKey, Long> less = new LinkedHashMap<>();
        Map<DrinkKey, String> names = new HashMap<>();
        for (BarVoidCheckHook.Cut cut : cuts) {
            BarOrderItemDO item = cut.item();
            if (cut.quantity() <= 0 || !isDrink(item)) {
                continue;
            }
            DrinkKey key = new DrinkKey(item.getProductId(), specOf(item.getSpecText()));
            less.merge(key, (long) cut.quantity() * unitRatioOf(item), Long::sum);
            String drink = key.spec() == null ? item.getProductName() : item.getProductName() + " · " + key.spec();
            names.putIfAbsent(key, setName == null ? drink : setName + "里的" + drink);
        }
        if (less.isEmpty()) {
            return;
        }
        Set<Long> family = orderFamily(order.getId());
        List<BarWineDO> wines = wineMapper.selectList(new LambdaQueryWrapperX<BarWineDO>()
                .in(BarWineDO::getOrderId, family)
                .in(BarWineDO::getProductId, less.keySet().stream().map(DrinkKey::productId).collect(Collectors.toSet()))
                .notIn(BarWineDO::getStatus, BarWineDO.STATUS_VOID, BarWineDO.STATUS_REJECTED)
                .orderByDesc(BarWineDO::getId));
        if (wines.isEmpty()) {
            return;
        }
        // 以前的退款拿掉的杯（结清后按杯退满了钱的、退了券的套餐杯），核心数的
        Map<Long, Integer> taken = payService.refundTakenCups(order.getId());
        for (Map.Entry<DrinkKey, Long> e : less.entrySet()) {
            DrinkKey key = e.getKey();
            List<BarWineDO> kept = wines.stream()
                    .filter(w -> Objects.equals(w.getProductId(), key.productId()) && Objects.equals(specOf(w.getSpecText()), key.spec()))
                    .toList();
            if (kept.isEmpty()) {
                continue;
            }
            long left = roomOf(drinkItems(order.getId(), key.productId(), key.spec()), taken) - e.getValue();
            long over = kept.size() - left;
            if (over <= 0) {
                continue;
            }
            List<BarWineDO> stored = kept.stream()
                    .filter(w -> Objects.equals(w.getStatus(), BarWineDO.STATUS_STORED)
                            || Objects.equals(w.getStatus(), BarWineDO.STATUS_PENDING_AUDIT))
                    .toList();
            if (stored.size() >= over) {
                BarWineDO firstHit = stored.get(0);
                String step = Objects.equals(firstHit.getStatus(), BarWineDO.STATUS_PENDING_AUDIT)
                        ? "先在管理审批驳回待审存酒后"
                        : voidStep();
                throw exception(storedCode, names.get(key), customerLabel(firstHit), step);
            }
            throw exception(takenCode, names.get(key));
        }
    }

    /**
     * 被存酒拦下时，报错里"作废那一步"怎么写：这个人能作废存酒（{@link #canVoid}）就是"先在存酒里作废"，
     * 不能的（现在是店主以外的人：存酒详情里没有作废，后端也不让）是"请店主在存酒里作废后"，免得照着去找、找不到。
     * 只在要报错时才问（问权限要查库）；调用时锁单、查操作编号都做完了，这一读不碍事
     */
    private String voidStep() {
        return canVoid() ? "先在存酒里作废" : "请店主在存酒里作废后";
    }

    /** 给店员看的客人："王先生 · 尾号 6621"（店员手里只有尾号）；没填称呼的只写尾号 */
    private static String customerLabel(BarWineDO wine) {
        String tail = "尾号 " + tailOf(wine.getCustomerPhone());
        return StrUtil.isBlank(wine.getCustomerName()) ? tail : wine.getCustomerName().trim() + " · " + tail;
    }

    // ========== 谁能作废 ==========

    /**
     * 现在登录的这个人能不能作废存酒：现在只有店主（"要不要让店长也能作废"还在等用户定）。
     * 作废接口拦人（{@link #requireCanVoid}，BarWineController.voidWine）、退单退款被存酒拦下时报错里怎么写（{@link #voidStep}）都照它，
     * 以后放开给别的岗位只改这里，两边一起跟着变（商家端存酒详情"更多"里的作废按 me.owner 显示，到时一起改）
     */
    public boolean canVoid() {
        return permService.current().isOwner();
    }

    /** 作废之前：不能作废的报"只有店主能作废" */
    public void requireCanVoid() {
        if (!canVoid()) {
            throw exception(OWNER_ONLY, "作废");
        }
    }

    // ========== 取 ==========

    /**
     * 取酒。phone 是客人报的完整手机号；remainAfter 是取完之后还剩多少：0 是全取走，其余必须比现在少；
     * photoId 是剩的不是 0 时挂的照片（剩 0 的不挂）；requestId 是操作编号（防重复，类开头第二部分第 4 条），可以不带
     */
    public void take(Long id, String phone, int remainAfter, Long photoId, String requestId) {
        if (remainAfter != 0 && !OPENED.contains(remainAfter)) {
            throw exception(WINE_REMAIN_INVALID);
        }
        String asked = StrUtil.trim(phone);
        String rid = StrUtil.blankToDefault(StrUtil.trim(requestId), null);
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        // 在事务外面问：锁这一瓶得是事务里的第一件事
        boolean owner = permService.current().isOwner();
        Integer missed;
        try {
            missed = transactionTemplate.execute(tx -> doTake(id, asked, remainAfter, photoId, rid, userId, owner));
        } catch (DuplicateKeyException e) {
            if (rid == null) {
                throw e;
            }
            // 同一个编号同时取两瓶（不是同一瓶，锁不到一起）：后插的取酒记录撞了唯一索引、整个回滚了。
            // 到事务外面查先取成的那一条（读到的是最新提交的），照它比：不是这一瓶，就报"操作编号重复了"
            BarWineLogDO done = logByRequest(rid);
            if (done == null) {
                throw e;
            }
            sameTake(done, id, remainAfter, userId);
            return;
        }
        if (missed != null) {
            throw missed >= PHONE_MISS_MAX ? exception(WINE_PHONE_LOCKED) : exception(WINE_PHONE_WRONG, PHONE_MISS_MAX - missed);
        }
    }

    /** 取酒，在事务里。店员报错了手机号回报错以后的次数（这一步照样提交，出了事务再报错）；别的回空 */
    private Integer doTake(Long id, String asked, int remainAfter, Long photoId, String rid, Long userId, boolean owner) {
        // 锁住这一瓶（不限状态：上一次取完的也要能认出来），是这次在数据库里的第一件事
        BarWineDO wine = lockAny(id);
        // 查重：锁住之后的第一次普通读。同一个编号取过了（回包丢了再点）：同一次就什么都不做、回成功
        if (rid != null) {
            BarWineLogDO done = logByRequest(rid);
            if (done != null) {
                sameTake(done, wine.getId(), remainAfter, userId);
                return null;
            }
        }
        if (!Objects.equals(wine.getStatus(), BarWineDO.STATUS_STORED)) {
            throw exception(WINE_NOT_STORED);
        }
        LocalDate today = bizDayService.today();
        if (wine.getExpireAt().isBefore(today)) {
            throw exception(WINE_EXPIRED, ChronoUnit.DAYS.between(wine.getExpireAt(), today));
        }
        int miss = nz(wine.getPhoneMiss());
        if (!owner && miss >= PHONE_MISS_MAX) {
            throw exception(WINE_PHONE_LOCKED);
        }
        if (!Objects.equals(asked, wine.getCustomerPhone())) {
            if (owner) {
                // 店主报错不算次数，也不说"还能试几次"（店主不受这个限制）
                throw exception0(WINE_PHONE_WRONG.getCode(), "手机号不对");
            }
            // 店员报错：次数加一，这一步正常提交，出了事务再报错（一回滚就白记了）
            int now = Math.min(miss + 1, PHONE_MISS_CAP);
            wineMapper.update(null, new LambdaUpdateWrapper<BarWineDO>()
                    .set(BarWineDO::getPhoneMiss, now).eq(BarWineDO::getId, wine.getId()));
            return now;
        }
        if (remainAfter >= wine.getRemain()) {
            throw exception(WINE_TAKE_INVALID);
        }
        // 1.1.3 #14：仅整支可存商品禁止取酒留余瓶
        if (remainAfter > 0 && wine.getProductId() != null) {
            BarProductDO prod = productMapper.selectById(wine.getProductId());
            if (prod != null && Objects.equals(prod.getStoragePolicy(), BarProductDO.STORAGE_WHOLE_ONLY)) {
                throw invalidParamException("「" + prod.getName() + "」仅支持整支存酒，不能留余瓶");
            }
        }
        BarShiftLock.Held held = shiftLock.holdIfOpen();
        String inUseTakeTable = wine.getInUseOrderId() == null ? null : inUseTableNo(wine.getInUseOrderId());
        String takeNote = inUseTakeTable != null ? ("取出到 " + inUseTakeTable + " 饮用") : null;
        // 同一个编号同时取两瓶：后一个在这里撞唯一索引（DuplicateKeyException），整个回滚，见 take
        BarWineLogDO log = log(wine.getId(), BarWineLogDO.TYPE_TAKE, remainAfter, wine.getRemain(), takeNote, held,
                LocalDateTime.now(), rid, wine.getProductId(), null);
        // 1.0.9 P1-4：使用 LambdaUpdateWrapper 显式置空 in_use_order_id，避免 updateById 默认 NOT_NULL 策略忽略 null 留下幽灵在饮桌号
        LambdaUpdateWrapper<BarWineDO> uw = new LambdaUpdateWrapper<BarWineDO>()
                .eq(BarWineDO::getId, wine.getId())
                .set(BarWineDO::getRemain, remainAfter)
                .set(BarWineDO::getPhoneMiss, 0);
        if (remainAfter == 0) {
            uw.set(BarWineDO::getStatus, BarWineDO.STATUS_TAKEN)
              .set(BarWineDO::getInUseOrderId, null);
        } else if (photoId != null) {
            uw.set(BarWineDO::getPhotoUrl, attachPhoto(photoId, log));
        }
        wineMapper.update(null, uw);
        // 1.6.0 #16：取酒不再实时生成 QJ 出库单，统一于当日日结按门店参数汇总生成
        // Helium P2-6：单瓶取酒同步发取酒通知短信
        if (StrUtil.isNotBlank(wine.getCustomerPhone())) {
            boolean showDet = Boolean.TRUE.equals(shopSettingService.smsConfig().getWineTakeShowDetail());
            String msg = showDet
                    ? ("您已成功取出存酒「" + StrUtil.nullToEmpty(wine.getProductName()) + "」，祝您今晚愉快。")
                    : "您已成功办理取酒 1 瓶，祝您今晚愉快。";
            smsDispatchService.dispatch(BarSmsDispatchService.TYPE_WINE_TAKE, wine.getCustomerPhone(), msg, wine.getId());
        }
        // 1.3.0 Slice 6A：单瓶取酒成功触发存取酒单（以 wine_log.id 幂等防重）
        String takeSpec = remainAfter == 0 ? "整瓶取完" : ("取后余 " + remainAfter + "%");
        printerService.dispatchWineTakeAfterCommit(
                wine.getId(), "wine:take:log:" + log.getId(),
                StrUtil.blankToDefault(inUseTakeTable, StrUtil.nullToEmpty(wine.getTableNo())),
                wine.getCustomerName(), wine.getCustomerPhone(),
                List.of(new cn.iocoder.yudao.module.bar.service.printer.BarPrinterDriver.TicketLine(
                        StrUtil.blankToDefault(wine.getProductName(), "存酒"), takeSpec, "x1", "")));
        opLogService.record(cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffOpLogDO.ACT_WINE,
                wine.getId(), "取酒「" + StrUtil.nullToEmpty(wine.getProductName()) + "」");
        return null;
    }

    /** 1.1.0 L3 P2-3：统一对 QJ 出库单 requestId 做超长哈希截断，严防超出 bar_stock_doc.request_id VARCHAR(64) */
    private static String safeQjRid(String rid) {
        if (rid == null || rid.isBlank()) return null;
        String clean = rid.trim();
        return "QJ:" + (clean.length() <= 30 ? clean : cn.hutool.crypto.digest.DigestUtil.sha256Hex(clean).substring(0, 24));
    }

    /** 这个操作编号的那一条取酒记录，没有是空 */
    private BarWineLogDO logByRequest(String rid) {
        return logMapper.selectOne(new LambdaQueryWrapperX<BarWineLogDO>().eq(BarWineLogDO::getRequestId, rid).last("LIMIT 1"));
    }

    /**
     * 同一个操作编号又来取：同一个人取的同一瓶、取完之后剩的一样，就是同一次（什么都不做）；不一样报"操作编号重复了"。
     * 手机号、照片不比：上一次报对了手机号才取得成。
     * 上一次那一下后来被店主撤销了的也报"操作编号重复了"（类开头第二部分第 4 条）：不回成功、也不再取一次，让店员刷新后看清楚
     */
    private static void sameTake(BarWineLogDO done, Long wineId, int remainAfter, Long userId) {
        boolean same = Objects.equals(done.getType(), BarWineLogDO.TYPE_TAKE) && Objects.equals(done.getWineId(), wineId)
                && Objects.equals(done.getOperatedBy(), userId) && Objects.equals(done.getRemainAfter(), remainAfter)
                && done.getUndoneAt() == null;
        if (!same) {
            throw exception(REQUEST_ID_REUSED);
        }
    }

    /**
     * 1.0.9 #13 原子批量整支取酒：支持整单取或勾选多瓶一起核验完整手机号取出（remainAfter = 0）。
     * 严格按 id 升序加锁防 AB-BA 死锁；跨客人误选先拒不计 phoneMiss；支持 requestId 幂等重放。
     */
    public int takeBatch(List<Long> wineIds, String phone, String requestId) {
        List<Long> ids = wineIds == null ? List.of()
                : wineIds.stream().filter(Objects::nonNull).distinct().sorted().toList();
        if (ids.isEmpty() || ids.size() > 100) {
            throw invalidParamException("请至少选择 1 瓶（最多 100 瓶）要取的酒");
        }
        String asked = StrUtil.trim(phone);
        if (asked == null || !PHONE.matcher(asked).matches()) {
            throw invalidParamException("请填客人的 11 位完整手机号");
        }
        String rid = StrUtil.blankToDefault(StrUtil.trim(requestId), null);
        if (rid != null && rid.length() > 30) {
            rid = cn.hutool.crypto.digest.DigestUtil.sha256Hex(rid).substring(0, 24);
        }
        final String normRid = rid;
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        boolean owner = permService.current().isOwner();
        List<Long> phoneFailIds = new ArrayList<>();
        Integer taken;
        try {
            taken = transactionTemplate.execute(tx -> {
                // ① 严格按 id 升序锁住全部目标瓶，杜绝与 smartTake / extendBatch / bumpCardMiss AB-BA 死锁
                List<BarWineDO> locked = new ArrayList<>(ids.size());
                for (Long id : ids) {
                    locked.add(lockAny(id));
                }
                // ② 锁后全批幂等检查（Helium P1-1：逐瓶校验数量、每瓶 wineId 与未撤销态，禁止仅验首瓶 :1）
                if (normRid != null && verifyBatchTakeReplay(normRid, ids, userId)) {
                    return ids.size();
                }
                LocalDate today = bizDayService.today();
                String expectedPhone = null;
                for (BarWineDO w : locked) {
                    if (!Objects.equals(w.getStatus(), BarWineDO.STATUS_STORED)) {
                        throw exception(WINE_NOT_STORED);
                    }
                    if (w.getExpireAt().isBefore(today)) {
                        throw exception(WINE_EXPIRED, ChronoUnit.DAYS.between(w.getExpireAt(), today));
                    }
                    if (!owner && nz(w.getPhoneMiss()) >= PHONE_MISS_MAX) {
                        throw exception(WINE_PHONE_LOCKED);
                    }
                    String cp = StrUtil.trim(w.getCustomerPhone());
                    if (expectedPhone == null) {
                        expectedPhone = cp;
                    } else if (!Objects.equals(expectedPhone, cp)) {
                        throw invalidParamException("所选存酒属于不同客人，请只勾选同一位客人的酒水一起取");
                    }
                }
                if (!Objects.equals(asked, expectedPhone)) {
                    if (owner) {
                        throw exception0(WINE_PHONE_WRONG.getCode(), "手机号不对");
                    }
                    phoneFailIds.addAll(ids);
                    return null;
                }
                BarShiftLock.Held held = shiftLock.holdIfOpen();
                LocalDateTime now = LocalDateTime.now();
                int idx = 0;
                Long firstTakeLogId = null;
                Map<Long, Long> qjQty = new TreeMap<>();
                for (BarWineDO w : locked) {
                    // 1.0.9 P1-1：无论单瓶或多瓶，批量取酒 requestId 一律派生为 normRid + ":" + (++idx)，确保同 rid 并发必在 :1 撞唯一键
                    String bottleRid = normRid == null ? null : (normRid + ":" + (++idx));
                    // Helium P1-3：清空 inUseOrderId 前若存在在饮桌台，将取酒桌台写入日志备注供库存取酒明细精确展示
                    String curTakeTable = w.getInUseOrderId() == null ? null : inUseTableNo(w.getInUseOrderId());
                    String takeNote = curTakeTable != null ? ("取出到 " + curTakeTable + " 饮用") : null;
                    BarWineLogDO tLog = log(w.getId(), BarWineLogDO.TYPE_TAKE, 0, w.getRemain(), takeNote, held, now, bottleRid, w.getProductId(), null);
                    if (firstTakeLogId == null && tLog != null) {
                        firstTakeLogId = tLog.getId();
                    }
                    wineMapper.update(null, new LambdaUpdateWrapper<BarWineDO>()
                            .eq(BarWineDO::getId, w.getId())
                            .set(BarWineDO::getRemain, 0)
                            .set(BarWineDO::getStatus, BarWineDO.STATUS_TAKEN)
                            .set(BarWineDO::getInUseOrderId, null)
                            .set(BarWineDO::getPhoneMiss, 0));
                    if (Boolean.TRUE.equals(w.getAutoStockIn()) && w.getRemain() != null && w.getRemain() >= 100 && w.getProductId() != null) {
                        qjQty.merge(w.getProductId(), 1L, Long::sum);
                    }
                }
                // 1.6.0 #16：批量取酒不再实时生成 QJ 出库单，统一于当日日结按门店参数汇总生成
                if (StrUtil.isNotBlank(expectedPhone) && !locked.isEmpty()) {
                    boolean showDet = Boolean.TRUE.equals(shopSettingService.smsConfig().getWineTakeShowDetail());
                    String detail = locked.stream().limit(3).map(w -> StrUtil.nullToEmpty(w.getProductName())).collect(Collectors.joining("、"));
                    String msg = showDet
                            ? ("您已成功取酒「" + detail + (locked.size() > 3 ? "」等 " + locked.size() + " 瓶。" : "」共 " + locked.size() + " 瓶。"))
                            : ("您已成功取酒 " + locked.size() + " 瓶，祝您愉快。");
                    smsDispatchService.dispatch(BarSmsDispatchService.TYPE_WINE_TAKE, expectedPhone, msg, locked.get(0).getId());
                }
                // 1.3.0 Slice 6A：批量取酒成功触发存取酒单
                if (!locked.isEmpty()) {
                    BarWineDO first = locked.get(0);
                    String bTable = first.getInUseOrderId() != null ? inUseTableNo(first.getInUseOrderId()) : StrUtil.nullToEmpty(first.getTableNo());
                    List<cn.iocoder.yudao.module.bar.service.printer.BarPrinterDriver.TicketLine> lines = locked.stream()
                            .map(w -> new cn.iocoder.yudao.module.bar.service.printer.BarPrinterDriver.TicketLine(
                                    StrUtil.blankToDefault(w.getProductName(), "存酒"), "整瓶取出", "x1", ""))
                            .toList();
                    String bKey = normRid != null ? ("wine:takebatch:" + normRid)
                            : (firstTakeLogId != null ? ("wine:take:log:" + firstTakeLogId)
                            : ("wine:takebatch:" + first.getId() + ":" + System.nanoTime()));
                    printerService.dispatchWineTakeAfterCommit(
                            first.getId(), bKey, StrUtil.nullToEmpty(bTable),
                            first.getCustomerName(), expectedPhone, lines);
                }
                return locked.size();
            });
        } catch (DuplicateKeyException e) {
            if (normRid == null) {
                throw e;
            }
            if (!verifyBatchTakeReplay(normRid, ids, userId)) {
                throw exception(REQUEST_ID_REUSED);
            }
            return ids.size();
        }
        if (taken == null) {
            int maxMiss = bumpPhoneMiss(phoneFailIds);
            throw maxMiss >= PHONE_MISS_MAX ? exception(WINE_PHONE_LOCKED) : exception(WINE_PHONE_WRONG, PHONE_MISS_MAX - maxMiss);
        }
        return taken;
    }

    /** 1.0.9 P1-1：整批取酒幂等重放校验（改用精确 IN 列表核对 :1..:(N+1)，杜绝未转义 likeRight 误匹配） */
    private boolean verifyBatchTakeReplay(String normRid, List<Long> ids, Long userId) {
        List<String> probeKeys = new ArrayList<>(ids.size() + 1);
        for (int i = 1; i <= ids.size() + 1; i++) {
            probeKeys.add(normRid + ":" + i);
        }
        List<BarWineLogDO> matched = logMapper.selectList(new LambdaQueryWrapperX<BarWineLogDO>()
                .in(BarWineLogDO::getRequestId, probeKeys));
        if (matched.isEmpty()) {
            return false;
        }
        if (matched.size() != ids.size()) {
            throw exception(REQUEST_ID_REUSED);
        }
        Map<String, BarWineLogDO> byRid = new HashMap<>(matched.size() * 2);
        for (BarWineLogDO l : matched) {
            byRid.put(l.getRequestId(), l);
        }
        for (int i = 0; i < ids.size(); i++) {
            BarWineLogDO l = byRid.get(normRid + ":" + (i + 1));
            if (l == null) {
                throw exception(REQUEST_ID_REUSED);
            }
            sameTake(l, ids.get(i), 0, userId);
        }
        return true;
    }

    private int bumpPhoneMiss(List<Long> wineIds) {
        if (wineIds == null || wineIds.isEmpty()) {
            return 0;
        }
        Integer max = transactionTemplate.execute(tx -> {
            int highest = 0;
            for (Long id : wineIds) {
                BarWineDO w = wineMapper.selectOne(new LambdaQueryWrapperX<BarWineDO>()
                        .eq(BarWineDO::getId, id).last("FOR UPDATE"));
                if (w == null) {
                    continue;
                }
                int next = Math.min(nz(w.getPhoneMiss()) + 1, PHONE_MISS_CAP);
                wineMapper.update(null, new LambdaUpdateWrapper<BarWineDO>()
                        .eq(BarWineDO::getId, id).set(BarWineDO::getPhoneMiss, next));
                highest = Math.max(highest, next);
            }
            return highest;
        });
        return max == null ? 0 : max;
    }

    /** 1.0.9 #14/#15/#16 批量解析存酒关联订单的营销员工 ID（无 N+1 查询） */
    public Map<Long, Long> marketingStaffByOrderIds(Collection<Long> orderIds) {
        if (orderIds == null || orderIds.isEmpty()) {
            return Map.of();
        }
        Set<Long> uniq = orderIds.stream().filter(Objects::nonNull).collect(Collectors.toSet());
        if (uniq.isEmpty()) {
            return Map.of();
        }
        Map<Long, Long> map = new HashMap<>(uniq.size() * 2);
        for (BarOrderDO o : orderMapper.selectBatchIds(uniq)) {
            if (o != null && o.getId() != null && o.getStaffId() != null) {
                map.put(o.getId(), o.getStaffId());
            }
        }
        return map;
    }

    // ========== 延期、作废（只有店主，控制器里拦） ==========

    /**
     * 延期：从"到期日和今天的营业日里晚的那个"往后加几天。expireSeen 是店主看着的到期日（类开头第四部分第 3 条）：
     * 跟现在的对不上（刚延过）报"到期日刚变过，刷新后再看"，回包丢了再点不会延两回；空的不核对
     */
    @Transactional(rollbackFor = Exception.class)
    public void extend(Long id, int days, LocalDate expireSeen) {
        extend(id, days, expireSeen, null);
    }

    @Transactional(rollbackFor = Exception.class)
    public void extend(Long id, int days, LocalDate expireSeen, String requestId) {
        BarWineDO wine = lockStored(id);
        if (expireSeen != null && !expireSeen.equals(wine.getExpireAt())) {
            throw exception(WINE_EXTEND_STALE);
        }
        BarShiftLock.Held held = shiftLock.holdIfOpen();
        LocalDateTime now = LocalDateTime.now();
        LocalDate today = bizDateOf(held, now);
        LocalDate base = wine.getExpireAt().isBefore(today) ? today : wine.getExpireAt();
        LocalDate expireAt = base.plusDays(days);
        BarWineDO update = new BarWineDO();
        update.setId(id);
        update.setExpireAt(expireAt);
        wineMapper.updateById(update);
        log(id, BarWineLogDO.TYPE_EXTEND, wine.getRemain(), null, "延到 " + expireAt, held, now, StrUtil.trimToNull(requestId));
        // Helium P2-6：单瓶续期同步发延期通知短信
        if (StrUtil.isNotBlank(wine.getCustomerPhone())) {
            smsDispatchService.dispatch(BarSmsDispatchService.TYPE_WINE_EXTEND, wine.getCustomerPhone(),
                    "您的存酒「" + StrUtil.nullToEmpty(wine.getProductName()) + "」已为您延期 " + days + " 天（新到期日 " + expireAt + "）。", wine.getId());
        }
    }

    /**
     * 1.0.9 P1-2：批量续期幂等保护。先按 id 升序锁住全部目标瓶再做精确 IN 列表重放核验，逐瓶写入 normRid + ":" + (++idx) 防弱网双延。
     */
    public int extendBatch(List<Long> sortedIds, int days, String requestId) {
        String rid = StrUtil.blankToDefault(StrUtil.trim(requestId), null);
        if (rid != null && rid.length() > 30) {
            rid = cn.hutool.crypto.digest.DigestUtil.sha256Hex(rid).substring(0, 24);
        }
        final String normRid = rid;
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        try {
            Integer doneCount = transactionTemplate.execute(tx -> {
                List<BarWineDO> locked = new ArrayList<>(sortedIds.size());
                for (Long id : sortedIds) {
                    locked.add(lockAny(id));
                }
                if (normRid != null && verifyBatchExtendReplay(normRid, sortedIds, userId)) {
                    return sortedIds.size();
                }
                for (BarWineDO w : locked) {
                    if (!Objects.equals(w.getStatus(), BarWineDO.STATUS_STORED)) {
                        throw exception(WINE_NOT_STORED);
                    }
                }
                BarShiftLock.Held held = shiftLock.holdIfOpen();
                LocalDateTime now = LocalDateTime.now();
                LocalDate today = bizDateOf(held, now);
                int idx = 0;
                for (BarWineDO w : locked) {
                    LocalDate base = w.getExpireAt().isBefore(today) ? today : w.getExpireAt();
                    LocalDate expireAt = base.plusDays(days);
                    wineMapper.update(null, new LambdaUpdateWrapper<BarWineDO>()
                            .eq(BarWineDO::getId, w.getId())
                            .set(BarWineDO::getExpireAt, expireAt));
                    String bottleRid = normRid == null ? null : (normRid + ":" + (++idx));
                    log(w.getId(), BarWineLogDO.TYPE_EXTEND, w.getRemain(), null, "延到 " + expireAt, held, now, bottleRid);
                }
                if (!locked.isEmpty() && StrUtil.isNotBlank(locked.get(0).getCustomerPhone())) {
                    smsDispatchService.dispatch(BarSmsDispatchService.TYPE_WINE_EXTEND, locked.get(0).getCustomerPhone(),
                            "您寄存的 " + locked.size() + " 瓶酒水已成功延期 " + days + " 天。", locked.get(0).getId());
                }
                return locked.size();
            });
            return doneCount == null ? 0 : doneCount;
        } catch (DuplicateKeyException e) {
            if (normRid == null) {
                throw e;
            }
            if (!verifyBatchExtendReplay(normRid, sortedIds, userId)) {
                throw exception(REQUEST_ID_REUSED);
            }
            return sortedIds.size();
        }
    }

    private boolean verifyBatchExtendReplay(String normRid, List<Long> ids, Long userId) {
        List<String> probeKeys = new ArrayList<>(ids.size() + 1);
        for (int i = 1; i <= ids.size() + 1; i++) {
            probeKeys.add(normRid + ":" + i);
        }
        List<BarWineLogDO> matched = logMapper.selectList(new LambdaQueryWrapperX<BarWineLogDO>()
                .in(BarWineLogDO::getRequestId, probeKeys));
        if (matched.isEmpty()) {
            return false;
        }
        if (matched.size() != ids.size()) {
            throw exception(REQUEST_ID_REUSED);
        }
        Map<String, BarWineLogDO> byRid = new HashMap<>(matched.size() * 2);
        for (BarWineLogDO l : matched) {
            byRid.put(l.getRequestId(), l);
        }
        for (int i = 0; i < ids.size(); i++) {
            BarWineLogDO l = byRid.get(normRid + ":" + (i + 1));
            if (l == null
                    || !Objects.equals(l.getType(), BarWineLogDO.TYPE_EXTEND)
                    || !Objects.equals(l.getWineId(), ids.get(i))
                    || !Objects.equals(l.getOperatedBy(), userId)) {
                throw exception(REQUEST_ID_REUSED);
            }
        }
        return true;
    }

    /** 作废：过期没人来取、客人不要了（1.0.9 P1-4：显式置空 in_use_order_id） */
    @Transactional(rollbackFor = Exception.class)
    public void voidWine(Long id, String reason) {
        BarWineDO wine = lockStored(id);
        BarShiftLock.Held held = shiftLock.holdIfOpen();
        wineMapper.update(null, new LambdaUpdateWrapper<BarWineDO>()
                .eq(BarWineDO::getId, id)
                .set(BarWineDO::getStatus, BarWineDO.STATUS_VOID)
                .set(BarWineDO::getInUseOrderId, null));
        log(id, BarWineLogDO.TYPE_VOID, wine.getRemain(), null, reason.trim(), held, LocalDateTime.now());
    }

    // ========== 编辑、撤销最近一次取酒（只有店主，控制器里拦） ==========

    /**
     * 编辑一瓶存酒要的东西。不改的那一样传空：customerName、customerPhone、productName 空串也当不改；
     * productId 和 productName 都给了按 productId；locker 传空串（或全是空格）是清空、传 null 是不改；remain 只收 100 和 10–90 的整十；
     * remainSeen 是打开编辑时看到的余量，传了 remain 就要带上
     */
    public record EditCmd(Long id, String customerName, String customerPhone, Long productId, String productName,
                          String locker, Integer remain, Integer remainSeen, Long photoId) {
    }

    /** 编辑（类开头第四部分第 1 条）。什么都没改就不记 */
    @Transactional(rollbackFor = Exception.class)
    public void edit(EditCmd c) {
        if (c.remain() != null && c.remain() != 100 && !OPENED.contains(c.remain())) {
            throw exception(WINE_REMAIN_INVALID);
        }
        if (c.remain() != null && c.remainSeen() == null) {
            // 接口上的约定（商家端每次都带），这里兜一道
            throw invalidParamException("改余量要带上打开时看到的余量");
        }
        String name = StrUtil.trimToNull(c.customerName());
        String phone = StrUtil.trimToNull(c.customerPhone());
        if (phone != null && !PHONE.matcher(phone).matches()) {
            // 接口上已经查过，这里兜一道
            throw invalidParamException("手机号填 11 位");
        }
        // 锁住这一瓶，是这次在数据库里的第一件事；只有存着的能改（过期的也算）
        BarWineDO wine = lockStored(c.id());
        LambdaUpdateWrapper<BarWineDO> update = new LambdaUpdateWrapper<BarWineDO>().eq(BarWineDO::getId, wine.getId());
        List<String> changes = new ArrayList<>();
        if (name != null && !name.equals(wine.getCustomerName())) {
            update.set(BarWineDO::getCustomerName, name);
            changes.add("称呼 " + wine.getCustomerName() + "→" + name);
        }
        if (phone != null && !phone.equals(wine.getCustomerPhone())) {
            // 换了号码，以前报错的次数作废
            update.set(BarWineDO::getCustomerPhone, phone).set(BarWineDO::getPhoneMiss, 0);
            changes.add("手机号 尾号" + tailOf(wine.getCustomerPhone()) + "→尾号" + tailOf(phone));
        }
        // 换了酒：原来的规格（从单上存时抄的）跟着清掉
        if (c.productId() != null) {
            if (!c.productId().equals(wine.getProductId())) {
                BarProductDO product = productMapper.selectById(c.productId());
                if (product == null) {
                    throw exception(PRODUCT_NOT_EXISTS);
                }
                update.set(BarWineDO::getProductId, product.getId()).set(BarWineDO::getProductName, product.getName())
                        .set(BarWineDO::getPicUrl, product.getPicUrl()).set(BarWineDO::getSpecText, null);
                changes.add("酒 " + nameOf(wine) + "→" + product.getName());
            }
        } else if (StrUtil.isNotBlank(c.productName())) {
            String productName = c.productName().trim();
            if (wine.getProductId() != null || !productName.equals(wine.getProductName())) {
                // 改成手填的酒名（客人自带的酒）：不再挂酒单上的那一款，图片也不用了
                update.set(BarWineDO::getProductId, null).set(BarWineDO::getProductName, productName)
                        .set(BarWineDO::getPicUrl, null).set(BarWineDO::getSpecText, null);
                changes.add("酒 " + nameOf(wine) + "→" + productName);
            }
        }
        int remain = wine.getRemain();
        if (c.remain() != null && c.remain() != remain) {
            // 打开编辑以后有人取过、撤销过：照旧画面改，会把那一下盖掉（客人白多出几成），不改，让店主刷新后再看
            if (c.remainSeen() != remain) {
                throw exception(WINE_EDIT_STALE);
            }
            update.set(BarWineDO::getRemain, c.remain());
            changes.add("余量 " + remainShort(remain) + "→" + remainShort(c.remain()));
            // 1.6.0 L3 Carbon P0-3：日结尚未生成 CJ 入库前，若店主将误录的 100% 整支纠偏为 <100% 余瓶，同步关闭 autoStockIn 杜绝虚增 CJ(+1)
            if (remain >= 100 && c.remain() < 100 && Boolean.TRUE.equals(wine.getAutoStockIn())) {
                boolean alreadyPostedCj = logMapper.selectCount(new LambdaQueryWrapperX<BarWineLogDO>()
                        .eq(BarWineLogDO::getWineId, wine.getId())
                        .in(BarWineLogDO::getType, BarWineLogDO.TYPE_STORE, BarWineLogDO.TYPE_EDIT)
                        .isNotNull(BarWineLogDO::getStockDocId)
                        .gt(BarWineLogDO::getStockDocId, 0L)) > 0;
                if (!alreadyPostedCj) {
                    update.set(BarWineDO::getAutoStockIn, false);
                }
            }
            remain = c.remain();
        }
        // Helium Red-Team P1-2：防通过编辑余量或换酒款绕过 #14「仅整支可存」规则
        Long finalPid = c.productId() != null ? c.productId() : (StrUtil.isNotBlank(c.productName()) ? null : wine.getProductId());
        if (finalPid != null && remain != 100) {
            BarProductDO finalProd = productMapper.selectById(finalPid);
            if (finalProd != null && Objects.equals(finalProd.getStoragePolicy(), BarProductDO.STORAGE_WHOLE_ONLY)) {
                throw invalidParamException("「" + finalProd.getName() + "」仅支持整支存酒，不能存余瓶");
            }
        }
        if (c.locker() != null) {
            String locker = StrUtil.trimToNull(c.locker());
            if (!Objects.equals(locker, wine.getLocker())) {
                update.set(BarWineDO::getLocker, locker);
                changes.add("酒柜 " + orNone(wine.getLocker()) + "→" + orNone(locker));
            }
        }
        // 照片：这张已经挂在这一瓶自己的记录上（上一次编辑其实存上了，回包丢了再点），当照片没改：不再挂、不记"新照片"
        boolean newPhoto = c.photoId() != null && !photoOfThisWine(c.photoId(), wine.getId());
        if (newPhoto) {
            changes.add("新照片");
        }
        if (changes.isEmpty()) {
            return;
        }
        BarShiftLock.Held held = shiftLock.holdIfOpen();
        BarWineLogDO log = log(wine.getId(), BarWineLogDO.TYPE_EDIT, remain, null, noteOf(changes), held, LocalDateTime.now(), null, finalPid, null);
        if (newPhoto) {
            update.set(BarWineDO::getPhotoUrl, attachPhoto(c.photoId(), log));
        }
        wineMapper.update(null, update);
    }

    /** 这张照片是不是已经挂在这一瓶自己的某一条记录上（本店的；还没挂上、挂在别的瓶上的都不算） */
    private boolean photoOfThisWine(Long photoId, Long wineId) {
        Long ref = photoService.refOf(photoId, BarPhotoDO.BIZ_WINE);
        if (ref == null) {
            return false;
        }
        BarWineLogDO log = logMapper.selectById(ref);
        return log != null && wineId.equals(log.getWineId());
    }

    /**
     * 撤销最近一次取酒（类开头第四部分第 2 条）。logId 是店主看着要撤的那一条取酒（详情里最新的那条），
     * 最近一次已经不是它（这期间又有人取过）就不撤
     */
    @Transactional(rollbackFor = Exception.class)
    public void undoTake(Long id, Long logId) {
        if (logId == null) {
            // 接口上的约定（商家端每次都带），这里兜一道
            throw invalidParamException("请刷新后再撤销");
        }
        // 锁住这一瓶（不限状态：取完的也能撤），是这次在数据库里的第一件事
        BarWineDO wine = lockAny(id);
        List<BarWineLogDO> last = logMapper.selectList(new LambdaQueryWrapperX<BarWineLogDO>()
                .eq(BarWineLogDO::getWineId, wine.getId()).orderByDesc(BarWineLogDO::getId).last("LIMIT 2"));
        BarWineLogDO take = last.isEmpty() ? null : last.get(0);
        if (undoneAlready(last, logId)) {
            // 回包丢了再点（或者两个请求同时撤同一次，这是后一个）：logId 那一次已经撤了，最近一条就是撤它的那条。
            // 已经是店主要的样子，什么都不做、回成功
            return;
        }
        if (!canUndo(take)) {
            throw exception(WINE_UNDO_INVALID);
        }
        if (!take.getId().equals(logId)) {
            throw exception(WINE_UNDO_STALE);
        }
        // 取之前还剩多少：取酒记录上记着；整改 E 之前的老取酒没有这一栏，用它前一条记录的"做完还剩多少"
        Integer before = take.getRemainBefore() != null ? take.getRemainBefore()
                : last.size() > 1 ? last.get(1).getRemainAfter() : null;
        if (before == null || before <= 0) {
            throw exception(WINE_UNDO_INVALID);
        }
        BarShiftLock.Held held = shiftLock.holdIfOpen();
        LocalDateTime now = LocalDateTime.now();
        // 1.6.0 L3 Helium P0-1：先于 bar_wine_log 写锁对齐营业日并加 bar_daily_close FOR SHARE（与 eod-close 严格无死锁防 Write Skew）
        LocalDate undoBizDate = bizDateOf(held, now);
        int marked = logMapper.update(null, new LambdaUpdateWrapper<BarWineLogDO>()
                .set(BarWineLogDO::getUndoneBy, SecurityFrameworkUtils.getLoginUserId())
                .set(BarWineLogDO::getUndoneAt, now)
                .eq(BarWineLogDO::getId, take.getId())
                .isNull(BarWineLogDO::getUndoneAt));
        if (marked == 0) {
            throw exception(WINE_UNDO_INVALID);
        }
        LambdaUpdateWrapper<BarWineDO> update = new LambdaUpdateWrapper<BarWineDO>()
                .eq(BarWineDO::getId, wine.getId())
                .set(BarWineDO::getRemain, before)
                .set(BarWineDO::getStatus, BarWineDO.STATUS_STORED);
        // 取酒时拍的照片跟着撤掉：换回之前最近的一张（没有就空）
        if (take.getPhotoUrl() != null && take.getPhotoUrl().equals(wine.getPhotoUrl())) {
            update.set(BarWineDO::getPhotoUrl, previousPhoto(wine.getId(), take.getId()));
        }
        wineMapper.update(null, update);
        String who = staffNameService.getNickname(take.getOperatedBy());
        Long takePidSnap = take.getProductIdSnap() != null ? take.getProductIdSnap() : wine.getProductId();
        logWithBizDate(wine.getId(), BarWineLogDO.TYPE_UNDO_TAKE, before, null,
                "撤销 " + take.getOperatedAt().format(TAKE_AT) + " " + who + "的取酒",
                held, now, undoBizDate, null, takePidSnap, take.getId());
        // 1.6.0 #16：撤销取酒不再实时生成 TL(UQJ) 单：同日撤取自然抵消 QJ，跨日撤取于当日日结按门店参数统一生成冲回单
    }

    /** 能不能撤销：这一瓶最新的一条记录（latest）是取酒、而且没撤销过。只有店主能撤，由调用的人管 */
    public static boolean canUndo(BarWineLogDO latest) {
        return latest != null && Objects.equals(latest.getType(), BarWineLogDO.TYPE_TAKE) && latest.getUndoneAt() == null;
    }

    /**
     * logId 那一次取酒是不是已经撤了、而且最近一条就是撤它的那条"撤销取酒"。last 是这一瓶最近的两条记录（晚的在前）：
     * 撤销记录紧跟在被撤的那条取酒后面（撤的时候锁着这一瓶，中间插不进别的记录），所以看"最近一条是撤销、前一条就是它、它标着撤销了"
     */
    private static boolean undoneAlready(List<BarWineLogDO> last, Long logId) {
        if (last.size() < 2) {
            return false;
        }
        BarWineLogDO latest = last.get(0);
        BarWineLogDO before = last.get(1);
        return Objects.equals(latest.getType(), BarWineLogDO.TYPE_UNDO_TAKE)
                && Objects.equals(before.getType(), BarWineLogDO.TYPE_TAKE)
                && before.getId().equals(logId) && before.getUndoneAt() != null;
    }

    /** 这一瓶最近一张还算数的照片（没被撤销的记录上的），撤销掉的那一条不算 */
    private String previousPhoto(Long wineId, Long undoneLogId) {
        BarWineLogDO log = logMapper.selectOne(new LambdaQueryWrapperX<BarWineLogDO>()
                .eq(BarWineLogDO::getWineId, wineId)
                .ne(BarWineLogDO::getId, undoneLogId)
                .isNotNull(BarWineLogDO::getPhotoUrl)
                .isNull(BarWineLogDO::getUndoneAt)
                .orderByDesc(BarWineLogDO::getId).last("LIMIT 1"));
        return log == null ? null : log.getPhotoUrl();
    }

    // ========== 查 ==========

    /**
     * 还存着的酒，快到期的排前面。keyword 怎么找见类开头第三部分第 2 条；owner 是看的人是不是店主（只有店主能按完整号码找）
     */
    public List<BarWineDO> getStoredList(String keyword, boolean owner) {
        LambdaQueryWrapperX<BarWineDO> wrapper = new LambdaQueryWrapperX<BarWineDO>().eq(BarWineDO::getStatus, BarWineDO.STATUS_STORED);
        String kw = StrUtil.trim(keyword);
        if (StrUtil.isNotEmpty(kw)) {
            if (DIGITS.matcher(kw).matches() && kw.length() == 4) {
                wrapper.likeLeft(BarWineDO::getCustomerPhone, kw);
            } else if (DIGITS.matcher(kw).matches() && kw.length() == 11) {
                if (owner) {
                    wrapper.eq(BarWineDO::getCustomerPhone, kw);
                } else {
                    // 店员输满 11 位：只拿最后 4 位当尾号找，不比前面几位
                    wrapper.likeLeft(BarWineDO::getCustomerPhone, kw.substring(7));
                }
            } else {
                wrapper.like(BarWineDO::getCustomerName, kw);
            }
        }
        return wineMapper.selectList(wrapper.orderByAsc(BarWineDO::getExpireAt).orderByAsc(BarWineDO::getId));
    }

    /** 一瓶存酒。店主取得到各种状态的；别人只取得到存着的，取完、作废的报"这瓶存酒不存在" */
    public BarWineDO get(Long id, boolean owner) {
        BarWineDO wine = id == null ? null : wineMapper.selectById(id);
        if (wine == null || (!owner && !Objects.equals(wine.getStatus(), BarWineDO.STATUS_STORED))) {
            throw exception(WINE_NOT_EXISTS);
        }
        return wine;
    }

    /** 历史（只有店主，控制器里拦）：按完整手机号查这位客人所有的酒（在存、已取完、已作废），晚存的在前 */
    public List<BarWineDO> history(String phone) {
        String p = StrUtil.trim(phone);
        if (p == null || !PHONE.matcher(p).matches()) {
            throw exception(WINE_HISTORY_PHONE_INVALID);
        }
        return wineMapper.selectList(new LambdaQueryWrapperX<BarWineDO>()
                .eq(BarWineDO::getCustomerPhone, p).orderByDesc(BarWineDO::getId));
    }

    /** 一瓶的存取记录，晚的在前 */
    public List<BarWineLogDO> getLogList(Long wineId) {
        return logMapper.selectList(new LambdaQueryWrapperX<BarWineLogDO>()
                .eq(BarWineLogDO::getWineId, wineId).orderByDesc(BarWineLogDO::getId));
    }

    /**
     * 这几瓶各是哪个营业日存进来的，编号 → 营业日：存入那一条记录上记的营业日（有班是那一班的，没班是那一刻往前推 6 小时的日期）。
     * 到期日就是从这一天往后数的（类开头第六部分），界面上"存入""来自 A3 · 11-29"写这一天。
     * 找不到存入记录的（不该有）按存的那一刻往前推 6 小时算
     */
    public Map<Long, LocalDate> storedDates(Collection<BarWineDO> wines) {
        if (wines.isEmpty()) {
            return Map.of();
        }
        Map<Long, LocalDate> dates = new HashMap<>();
        List<BarWineLogDO> logs = logMapper.selectList(new LambdaQueryWrapperX<BarWineLogDO>()
                .eq(BarWineLogDO::getType, BarWineLogDO.TYPE_STORE)
                .in(BarWineLogDO::getWineId, wines.stream().map(BarWineDO::getId).toList())
                .orderByAsc(BarWineLogDO::getId));
        for (BarWineLogDO log : logs) {
            if (log.getBizDate() != null) {
                dates.putIfAbsent(log.getWineId(), log.getBizDate());
            }
        }
        for (BarWineDO w : wines) {
            if (!dates.containsKey(w.getId()) && w.getStoredAt() != null) {
                dates.put(w.getId(), BarBizDayService.naturalDate(w.getStoredAt()));
            }
        }
        return dates;
    }

    /** 这几瓶各自最近的一条记录（看能不能撤销上次取酒），编号 → 记录 */
    public Map<Long, BarWineLogDO> latestLogs(Collection<Long> wineIds) {
        if (wineIds.isEmpty()) {
            return Map.of();
        }
        List<Long> ids = logMapper.selectObjs(new QueryWrapper<BarWineLogDO>()
                        .select("MAX(id)").in("wine_id", wineIds).groupBy("wine_id"))
                .stream().filter(Objects::nonNull).map(o -> ((Number) o).longValue()).toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        return logMapper.selectList(BarWineLogDO::getId, ids).stream()
                .collect(Collectors.toMap(BarWineLogDO::getWineId, l -> l, (a, b) -> a.getId() > b.getId() ? a : b));
    }

    // ========== 存酒的设置 ==========

    /** 新存的酒默认存几天（店主在店铺后台设，没设过是 90）。只读：平台进店看的时候也不往库里插行 */
    public int defaultDays() {
        BarWineSettingDO setting = findSetting();
        return setting == null || setting.getDefaultDays() == null ? BarWineSettingDO.DEFAULT_DAYS : setting.getDefaultDays();
    }

    /** 1.0.2 #5 存酒入库审核开关（默认关闭，保护存量门店；开启后无 canAdmin 员工存酒进入待审状态） */
    public boolean isAuditRequired() {
        BarWineSettingDO setting = findSetting();
        return setting != null && Boolean.TRUE.equals(setting.getAuditRequired());
    }

    /** 1.0.4 #3 (2A) 谁能审核存酒入库：按「员工与岗位」独立权限 canAuditWine 判定（店主默认有） */
    public boolean canAuditWine() {
        return permService.current().isCanAuditWine();
    }

    /** 1.0.2 #5 兼容旧接口：同步更新全店非审批岗位的「存酒免审直入柜」（前端 UI 已下沉至员工与岗位，由岗位权限做唯一真相源） */
    public void saveAuditRequired(boolean required) {
        permService.requireAdmin();
        permService.requireAuditWine();
        if (!required && !permService.current().isCanStoreWineDirect()) {
            throw exception(PERM_GRANT_SWITCH, "存酒免审直入柜");
        }
        BarWineSettingDO setting = findSetting();
        if (setting == null) {
            BarWineSettingDO created = new BarWineSettingDO();
            created.setDefaultDays(BarWineSettingDO.DEFAULT_DAYS);
            created.setAuditRequired(required);
            try {
                settingMapper.insert(created);
            } catch (DuplicateKeyException e) {
                setting = findSetting();
                if (setting != null) {
                    BarWineSettingDO update = new BarWineSettingDO();
                    update.setId(setting.getId());
                    update.setAuditRequired(required);
                    settingMapper.updateById(update);
                }
            }
        } else {
            BarWineSettingDO update = new BarWineSettingDO();
            update.setId(setting.getId());
            update.setAuditRequired(required);
            settingMapper.updateById(update);
        }
        positionMapper.update(null, new LambdaUpdateWrapper<BarPositionDO>()
                .eq(BarPositionDO::getCanAuditWine, false)
                .set(BarPositionDO::getCanStoreWineDirect, !required));
    }

    /** 1.0.2 #5 待入库审核存酒列表（管理员看全店，普通员工仅看本人提交；模块曾开通过即可查以清零尾单） */
    public List<BarWineDO> pendingAuditWines() {
        if (!moduleService.everOn(cn.iocoder.yudao.module.bar.enums.BarModules.WINE)) {
            return List.of();
        }
        LambdaQueryWrapperX<BarWineDO> q = new LambdaQueryWrapperX<BarWineDO>()
                .eq(BarWineDO::getStatus, BarWineDO.STATUS_PENDING_AUDIT)
                .orderByDesc(BarWineDO::getId);
        if (!canAuditWine()) {
            q.eq(BarWineDO::getStoredBy, SecurityFrameworkUtils.getLoginUserId());
        }
        return wineMapper.selectList(q);
    }

    /** 1.0.2 #5 待入库审核存酒条数（管理审批角标用） */
    public int pendingAuditCount() {
        if (!moduleService.everOn(cn.iocoder.yudao.module.bar.enums.BarModules.WINE)) {
            return 0;
        }
        LambdaQueryWrapperX<BarWineDO> q = new LambdaQueryWrapperX<BarWineDO>()
                .eq(BarWineDO::getStatus, BarWineDO.STATUS_PENDING_AUDIT);
        if (!canAuditWine()) {
            q.eq(BarWineDO::getStoredBy, SecurityFrameworkUtils.getLoginUserId());
        }
        Long cnt = wineMapper.selectCount(q);
        return cnt == null ? 0 : cnt.intValue();
    }

    /** 1.0.2 #5 已处理的存酒入库审核记录（并入管理审批 → 审核记录，最多近 60 条） */
    public List<BarWineDO> historyAuditWines() {
        if (!moduleService.everOn(cn.iocoder.yudao.module.bar.enums.BarModules.WINE)) {
            return List.of();
        }
        LambdaQueryWrapperX<BarWineDO> q = new LambdaQueryWrapperX<>();
        q.isNotNull(BarWineDO::getReviewedAt);
        if (!canAuditWine()) {
            q.eq(BarWineDO::getStoredBy, SecurityFrameworkUtils.getLoginUserId());
        }
        q.orderByDesc(BarWineDO::getReviewedAt).orderByDesc(BarWineDO::getId).last("LIMIT 60");
        return wineMapper.selectList(q);
    }

    /** 1.0.2 #5 + 1.0.3 Carbon P1-#2：审核存酒入库：通过则正式入柜（STATUS_STORED，先按 order→wine→shift 锁序复核原单未退空且余量足够防白喝），驳回则置 STATUS_REJECTED 留底释放订单存酒名额 */
    public void reviewStoreAudit(Long wineId, boolean approve, String note) {
        moduleService.requireEverOn(cn.iocoder.yudao.module.bar.enums.BarModules.WINE);
        permService.requireAuditWine();
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        boolean isOwner = permService.current().isOwner();
        String trimmed = StrUtil.trimToNull(note);
        if (trimmed != null && trimmed.length() > 120) {
            trimmed = trimmed.substring(0, 120);
        }
        final String auditNote = trimmed;
        // 事务外先读取不可变的 orderId，确保事务内严格遵守全仓「bar_order → bar_wine → bar_shift」加锁顺序，绝不逆序死锁
        BarWineDO pre = wineId == null ? null : wineMapper.selectById(wineId);
        final Long preOrderId = pre == null ? null : pre.getOrderId();
        transactionTemplate.executeWithoutResult(tx -> {
            BarOrderDO ord = (approve && preOrderId != null) ? lockOrder(preOrderId) : null;
            BarWineDO wine = lockAny(wineId);
            if (!Objects.equals(wine.getStatus(), BarWineDO.STATUS_PENDING_AUDIT)) {
                throw exception(WINE_AUDIT_NOT_PENDING);
            }
            if (!isOwner && Objects.equals(wine.getStoredBy(), userId)) {
                throw exception(WINE_AUDIT_SELF_FORBIDDEN);
            }
            if (approve && wine.getOrderId() != null) {
                if (ord == null) {
                    ord = lockOrder(wine.getOrderId());
                }
                if (ord == null || !storable(ord)) {
                    throw exception(WINE_AUDIT_ORDER_REFUNDED);
                }
                // 拦截按金额全退或整单冲回后仍点同意入柜白喝
                if (isOrderFullyRefunded(ord)) {
                    throw exception(WINE_AUDIT_ORDER_REFUNDED);
                }
                if (wine.getProductId() != null) {
                    String spec = specOf(wine.getSpecText());
                    List<BarOrderItemDO> items = drinkItems(ord.getId(), wine.getProductId(), spec);
                    long room = items.isEmpty() ? 0L : roomOf(items, payService.refundTakenCups(ord.getId()));
                    Set<Long> family = orderFamily(ord.getId());
                    LambdaQueryWrapperX<BarWineDO> storedQ = new LambdaQueryWrapperX<>();
                    storedQ.in(BarWineDO::getOrderId, family);
                    storedQ.eq(BarWineDO::getProductId, wine.getProductId());
                    storedQ.notIn(BarWineDO::getStatus, BarWineDO.STATUS_VOID, BarWineDO.STATUS_REJECTED, BarWineDO.STATUS_PENDING_AUDIT);
                    if (spec == null) {
                        storedQ.isNull(BarWineDO::getSpecText);
                    } else {
                        storedQ.eq(BarWineDO::getSpecText, spec);
                    }
                    long alreadyInCabinet = wineMapper.selectCount(storedQ);
                    if (alreadyInCabinet + 1 > room) {
                        throw exception(WINE_AUDIT_ORDER_REFUNDED);
                    }
                }
            }
            BarShiftLock.Held held = shiftLock.holdIfOpen();
            LocalDateTime now = LocalDateTime.now();
            int nextStatus = approve ? BarWineDO.STATUS_STORED : BarWineDO.STATUS_REJECTED;
            LambdaUpdateWrapper<BarWineDO> revUw = new LambdaUpdateWrapper<BarWineDO>()
                    .eq(BarWineDO::getId, wine.getId())
                    .set(BarWineDO::getStatus, nextStatus)
                    .set(BarWineDO::getReviewerId, userId)
                    .set(BarWineDO::getReviewedAt, now)
                    .set(BarWineDO::getAuditNote, auditNote);
            if (approve) {
                revUw.set(BarWineDO::getAutoStockIn, shopSettingService.autoStockDocOnDailyClose()
                        && wine.getRemain() != null && wine.getRemain() >= 100);
            }
            wineMapper.update(null, revUw);
            String logNote = (approve ? "入库审核通过" : "入库审核驳回") + (auditNote != null ? "：" + auditNote : "");
            log(wine.getId(), approve ? BarWineLogDO.TYPE_EDIT : BarWineLogDO.TYPE_VOID,
                    approve ? wine.getRemain() : 0, null, logNote, held, now, null, wine.getProductId(), null);
            // 1.6.0 #16：待审存酒审核通过不再实时生成 CJ 单，统一于当日日结按门店参数汇总生成
            // Helium P2-6：待审存酒仅在审核通过后向客人发出「已成功存酒」短信
            if (approve && StrUtil.isNotBlank(wine.getCustomerPhone())) {
                boolean showDet = Boolean.TRUE.equals(shopSettingService.smsConfig().getWineStoreShowDetail());
                String msg = showDet
                        ? ("您寄存的「" + StrUtil.nullToEmpty(wine.getProductName()) + "」已通过入库审核，有效期至 " + wine.getExpireAt() + "。")
                        : ("您的存酒已通过入库审核，有效期至 " + wine.getExpireAt() + "。");
                smsDispatchService.dispatch(BarSmsDispatchService.TYPE_WINE_STORE, wine.getCustomerPhone(), msg, wine.getId());
            }
            // 1.3.0 Slice 6A：待审存酒审核通过后补打存酒凭条
            if (approve) {
                LocalDate todayBiz = bizDayService.today();
                int expDays = (wine.getExpireAt() != null && todayBiz != null)
                        ? Math.max(1, (int) java.time.temporal.ChronoUnit.DAYS.between(todayBiz, wine.getExpireAt()))
                        : 30;
                printerService.dispatchWineStoreAfterCommit(
                        wine.getId(), "wine:store:" + wine.getId(),
                        StrUtil.nullToEmpty(wine.getTableNo()),
                        wine.getCustomerName(), wine.getCustomerPhone(),
                        wine.getProductName(), 1, expDays);
            }
        });
    }

    /** 1.0.2 #6 + 1.0.3 Carbon P2-#2：批量查询订单（含并台并入的源单）是否关联在柜或待审存酒（供今日订单详情与全退弹窗高亮提醒，0 N+1） */
    public Set<Long> orderIdsWithActiveWine(Collection<Long> orderIds) {
        if (orderIds == null || orderIds.isEmpty() || !moduleService.everOn(cn.iocoder.yudao.module.bar.enums.BarModules.WINE)) {
            return Set.of();
        }
        Map<Long, Long> childToTarget = new HashMap<>();
        Set<Long> queryIds = new HashSet<>(orderIds);
        List<BarOrderDO> mergedSources = orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                .select(BarOrderDO::getId, BarOrderDO::getMergedInto)
                .in(BarOrderDO::getMergedInto, orderIds));
        for (BarOrderDO src : mergedSources) {
            if (src.getId() != null && src.getMergedInto() != null) {
                childToTarget.put(src.getId(), src.getMergedInto());
                queryIds.add(src.getId());
            }
        }
        Set<Long> result = new HashSet<>();
        for (BarWineDO w : wineMapper.selectList(new LambdaQueryWrapperX<BarWineDO>()
                .select(BarWineDO::getOrderId)
                .in(BarWineDO::getOrderId, queryIds)
                .in(BarWineDO::getStatus, BarWineDO.STATUS_STORED, BarWineDO.STATUS_PENDING_AUDIT))) {
            Long oid = w.getOrderId();
            if (oid == null) {
                continue;
            }
            if (orderIds.contains(oid)) {
                result.add(oid);
            }
            Long target = childToTarget.get(oid);
            if (target != null) {
                result.add(target);
            }
        }
        return result;
    }

    /** 店主设默认存放天数：30、60、90、180 选一个。这家店还没有设置那一行就插一行（同时插撞了唯一键就改那一行） */
    public void saveDefaultDays(int days) {
        if (!DEFAULT_DAYS_OPTIONS.contains(days)) {
            throw exception(WINE_DAYS_INVALID);
        }
        BarWineSettingDO setting = findSetting();
        if (setting == null) {
            BarWineSettingDO created = new BarWineSettingDO();
            created.setDefaultDays(days);
            try {
                settingMapper.insert(created);
                return;
            } catch (DuplicateKeyException e) {
                setting = findSetting();
            }
        }
        BarWineSettingDO update = new BarWineSettingDO();
        update.setId(setting.getId());
        update.setDefaultDays(days);
        settingMapper.updateById(update);
    }

    private BarWineSettingDO findSetting() {
        // 不用带条件：底座会自动加上"只看本店"，每家店只有一行
        return settingMapper.selectOne(new LambdaQueryWrapperX<BarWineSettingDO>().last("LIMIT 1"));
    }

    // ========== 给人看的字 ==========

    /**
     * 这一瓶给人看的酒名：有规格的跟在后面，"麦卡伦 12 年 · 整瓶"（从单上存的，单上那一行是什么规格就写什么），没有规格的就是酒名。
     * 交班单上存取酒那一块用它；商家端照接口回的 productName、specText 自己拼，一个写法
     */
    public static String nameOf(BarWineDO wine) {
        String spec = specOf(wine.getSpecText());
        return spec == null ? wine.getProductName() : wine.getProductName() + " · " + spec;
    }

    /**
     * 余量怎么说（v1.0.7/1.0.8 统一口径）：整瓶 1 支、余瓶 0.5 支、已取完；整改 E 之前的老记录保留原比例写法。
     * 存酒审批与交班单上存取酒那一块共用它拼字（见 BarWineShiftPart）
     */
    public static String remainText(int remain) {
        if (remain >= 100) {
            return "整瓶 1 支";
        }
        if (remain <= 0) {
            return "已取完";
        }
        if (remain % 10 == 0) {
            return "余瓶 0." + remain / 10 + " 支";
        }
        String old = OLD_REMAIN.get(remain);
        return "余瓶 " + (old != null ? old : remain + "%");
    }

    /**
     * 一条记录的说明给人看的样子。存酒详情的记录、交班单上存取酒那一块都用它，一个说法。
     * 只改延期这一种：库里记的"延到 2026-12-30"写成"延到 12-30"，跟界面上别的日子一样只写月日
     * （06 第 1.7 节"12-12 到期"；撤销取酒的说明"撤销 11-29 20:02 阿杰的取酒"也只写月日）。
     * 带年份的日子长，手机上交班单那一行放不下时，会从日子中间断开（"2026-12-"和"30"分在两行）。
     * 作废的原因、编辑改了什么、撤销的是哪一次，照原样
     */
    public static String noteText(BarWineLogDO log) {
        String note = log.getNote();
        if (note == null || !Objects.equals(log.getType(), BarWineLogDO.TYPE_EXTEND)) {
            return note;
        }
        Matcher m = EXTEND_NOTE.matcher(note);
        return m.matches() ? "延到 " + m.group(1) : note;
    }

    /** 余量的短说法，编辑记录里用："0.5支"、"整瓶 1支"、老数据"约3/4" */
    private static String remainShort(int remain) {
        if (remain >= 100) {
            return "整瓶 1支";
        }
        if (remain <= 0) {
            return "取完";
        }
        if (remain % 10 == 0) {
            return "0." + remain / 10 + "支";
        }
        String old = OLD_REMAIN.get(remain);
        return "约" + (old != null ? old : remain + "%");
    }

    /** 手机尾号：最后 4 位（店员手里只有这个） */
    public static String tailOf(String phone) {
        if (phone == null) {
            return "";
        }
        return phone.length() <= 4 ? phone : phone.substring(phone.length() - 4);
    }

    private static String orNone(String s) {
        return StrUtil.isBlank(s) ? "无" : s;
    }

    /** 编辑记录的说明：改了的几样用"；"连起来，太长截掉 */
    private static String noteOf(List<String> changes) {
        String note = String.join("；", changes);
        return note.length() <= NOTE_MAX ? note : note.substring(0, NOTE_MAX - 1) + "…";
    }

    // ========== 锁、记录、照片 ==========

    /** 锁住一瓶还存着的酒。必须是这次操作在数据库里做的第一件事（两个人同时取同一瓶，只有一个成功） */
    private BarWineDO lockStored(Long id) {
        BarWineDO wine = lockAny(id);
        if (!Objects.equals(wine.getStatus(), BarWineDO.STATUS_STORED)) {
            throw exception(WINE_NOT_STORED);
        }
        return wine;
    }

    /** 锁住一瓶酒，不管什么状态 */
    private BarWineDO lockAny(Long id) {
        BarWineDO wine = id == null ? null : wineMapper.selectOne(new LambdaQueryWrapperX<BarWineDO>()
                .eq(BarWineDO::getId, id).last("FOR UPDATE"));
        if (wine == null) {
            throw exception(WINE_NOT_EXISTS);
        }
        return wine;
    }

    private BarOrderDO lockOrder(Long id) {
        return orderMapper.selectOne(new LambdaQueryWrapperX<BarOrderDO>()
                .eq(BarOrderDO::getId, id).last("FOR UPDATE"));
    }

    /** 这一次算哪个营业日：按住了班就是那一班的；没班则跟随门店当前营业日 */
    @Resource
    private cn.iocoder.yudao.module.bar.dal.mysql.BarDailyCloseMapper dailyCloseMapper;

    private LocalDate bizDateOf(BarShiftLock.Held held, LocalDateTime now) {
        if (held != null && held.bizDate() != null) {
            return held.bizDate();
        }
        // 1.6.0 L3 Helium P0-1 / Carbon P1-1：无开放班次下使用当前读 + bar_daily_close(biz_date) FOR SHARE 锁住 (tenant_id, biz_date) 间隙：
        // 若先于 eod-close 到达则阻塞其 INSERT 至本事务提交，保证 D 日日结完整看到本笔日志；
        // 若晚于 eod-close 插入到达则等待其提交后自动读取到 D+1，彻底消除无班存取酒与日结并发 Write Skew 永久漏单
        for (int i = 0; i < 3; i++) {
            LocalDate d = bizDayService.todayCurrentRead();
            cn.iocoder.yudao.module.bar.dal.dataobject.BarDailyCloseDO closed = dailyCloseMapper.selectOne(
                    new LambdaQueryWrapperX<cn.iocoder.yudao.module.bar.dal.dataobject.BarDailyCloseDO>()
                            .select(cn.iocoder.yudao.module.bar.dal.dataobject.BarDailyCloseDO::getId)
                            .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarDailyCloseDO::getBizDate, d)
                            .last("LIMIT 1 FOR SHARE"));
            if (closed == null) {
                return d;
            }
        }
        return bizDayService.todayCurrentRead();
    }

    /** 记一条记录。remainBefore 只有取酒记（取之前还剩多少，撤销时照它回） */
    private BarWineLogDO log(Long wineId, int type, int remainAfter, Integer remainBefore, String note,
                             BarShiftLock.Held held, LocalDateTime now) {
        return log(wineId, type, remainAfter, remainBefore, note, held, now, null, null, null);
    }

    /** 记一条记录，带上操作编号（只有取酒带：同一家店里一个编号只落下一条） */
    private BarWineLogDO log(Long wineId, int type, int remainAfter, Integer remainBefore, String note,
                             BarShiftLock.Held held, LocalDateTime now, String requestId) {
        return log(wineId, type, remainAfter, remainBefore, note, held, now, requestId, null, null);
    }

    private BarWineLogDO log(Long wineId, int type, int remainAfter, Integer remainBefore, String note,
                             BarShiftLock.Held held, LocalDateTime now, String requestId,
                             Long productIdSnap, Long refTakeLogId) {
        return logWithBizDate(wineId, type, remainAfter, remainBefore, note, held, now, bizDateOf(held, now),
                requestId, productIdSnap, refTakeLogId);
    }

    private BarWineLogDO logWithBizDate(Long wineId, int type, int remainAfter, Integer remainBefore, String note,
                                        BarShiftLock.Held held, LocalDateTime now, LocalDate bizDate, String requestId,
                                        Long productIdSnap, Long refTakeLogId) {
        BarWineLogDO log = new BarWineLogDO();
        log.setRequestId(requestId);
        log.setWineId(wineId);
        log.setType(type);
        log.setRemainAfter(remainAfter);
        log.setRemainBefore(remainBefore);
        log.setNote(note);
        log.setOperatedBy(SecurityFrameworkUtils.getLoginUserId());
        log.setOperatedAt(now);
        log.setShiftId(held == null ? null : held.id());
        log.setBizDate(bizDate);
        log.setProductIdSnap(productIdSnap);
        log.setRefTakeLogId(refTakeLogId);
        logMapper.insert(log);
        return log;
    }

    /** 把传好的照片挂到这一条记录上（挂不上报"照片没传上，请重拍"），地址也记在这一条上，回地址 */
    private String attachPhoto(Long photoId, BarWineLogDO log) {
        String url = photoService.attach(photoId, BarPhotoDO.BIZ_WINE, log.getId());
        BarWineLogDO update = new BarWineLogDO();
        update.setId(log.getId());
        update.setPhotoUrl(url);
        logMapper.updateById(update);
        log.setPhotoUrl(url);
        return url;
    }

    /** 1.0.8 必改 14（P0）：已结清且实收已被全额退光（且无挂账签单）的订单严禁继续从单上存酒 */
    private static boolean isOrderFullyRefunded(BarOrderDO ord) {
        return ord != null
                && Integer.valueOf(BarOrderDO.STATUS_PAID).equals(ord.getStatus())
                && nz(ord.getPayAmount()) > 0
                && nz(ord.getPaidAmount()) - nz(ord.getRefundAmount()) <= 0
                && nz(ord.getCreditAmount()) <= 0;
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }

    // ========== 6.2 开台顺手取酒 ==========

    /** 把这瓶存着的酒标成在某张单的桌上饮用中；orderId 空是取消。那张单得是这家店里占着桌的单（1.0.8 必改 10：事务行锁 + 防抢别桌在饮 + 防过期取用） */
    @Transactional(rollbackFor = Exception.class)
    public void useAt(Long wineId, Long orderId) {
        BarWineDO wine = lockStored(wineId);
        if (orderId != null) {
            if (inUseTableNo(orderId) == null) {
                throw exception(ORDER_NOT_OPEN);
            }
            if (wine.getExpireAt() != null && wine.getExpireAt().isBefore(bizDayService.today())) {
                throw invalidParamException("这瓶存酒已过期，请先延期后再取用");
            }
            if (wine.getInUseOrderId() != null && !orderId.equals(wine.getInUseOrderId())) {
                String busyTable = inUseTableNo(wine.getInUseOrderId());
                if (busyTable != null) {
                    throw invalidParamException("这瓶存酒正在 " + busyTable + " 桌饮用中");
                }
            }
        }
        Long prevInUse = wine.getInUseOrderId();
        String targetTableNo = orderId != null ? inUseTableNo(orderId) : null;
        wineMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<BarWineDO>()
                .eq(BarWineDO::getId, wineId).set(BarWineDO::getInUseOrderId, orderId));
        // 1.3.0 Slice 6A（Carbon P1-2）：开台/搭台顺手取酒（从未在饮变为在饮到桌），事务提交后触发存取酒单
        if (orderId != null && !orderId.equals(prevInUse)) {
            String spec = wine.getRemain() != null && wine.getRemain() < 100
                    ? ("顺手取用 · 余 " + wine.getRemain() + "%") : "开台顺手取酒";
            printerService.dispatchWineTakeAfterCommit(
                    wine.getId(), "wine:useat:" + wine.getId() + ":" + orderId + ":" + System.nanoTime(),
                    StrUtil.nullToEmpty(targetTableNo),
                    wine.getCustomerName(), wine.getCustomerPhone(),
                    List.of(new cn.iocoder.yudao.module.bar.service.printer.BarPrinterDriver.TicketLine(
                            StrUtil.blankToDefault(wine.getProductName(), "存酒"), spec, "x1", "")));
        }
    }

    /**
     * 1.0.1 PM-Bug#1 + Helium P1-#1：取酒在桌饮用后回存原柜。
     * 锁定原 bar_wine 行清空 inUseOrderId，保留原余量（允许按实测调低 10-90 整十、严禁高于原余量虚增为整支），
     * 绝不往 bar_wine 新插重复记录，彻底杜绝「一瓶变两瓶」与无限回存。
     */
    @Transactional(rollbackFor = Exception.class)
    public Long returnToLocker(Long wineId, Integer remain, String locker, String requestId) {
        return returnToLocker(wineId, null, remain, locker, requestId);
    }

    @Transactional(rollbackFor = Exception.class)
    public Long returnToLocker(Long wineId, Long orderId, Integer remain, String locker, String requestId) {
        permService.requireTableExt(BarPermService.ExtPerms::getTableWineStore, "存酒");
        if (wineId == null) {
            throw exception(WINE_NOT_EXISTS);
        }
        String rid = StrUtil.blankToDefault(StrUtil.trim(requestId), null);
        BarWineDO wine = wineMapper.selectOne(new LambdaQueryWrapperX<BarWineDO>()
                .eq(BarWineDO::getId, wineId).last("FOR UPDATE"));
        if (wine == null || !Integer.valueOf(BarWineDO.STATUS_STORED).equals(wine.getStatus())) {
            throw exception(WINE_NOT_EXISTS);
        }
        if (rid != null) {
            BarWineLogDO dup = logMapper.selectOne(new LambdaQueryWrapperX<BarWineLogDO>()
                    .eq(BarWineLogDO::getRequestId, rid).last("LIMIT 1"));
            if (dup != null) {
                if (wineId.equals(dup.getWineId())) {
                    return wineId;
                }
                throw exception(REQUEST_ID_REUSED);
            }
        }
        if (wine.getInUseOrderId() == null) {
            throw invalidParamException("这瓶酒已在存酒柜中，无需重复回存");
        }
        // v1.7.0 #5 (L3 Helium P1-7)：无「其他存酒」权限严禁跨桌回存，必须核验传入当前开台 orderId 与在饮订单一致
        if (!permService.canStoreOtherWine()) {
            if (orderId == null || !Objects.equals(orderId, wine.getInUseOrderId())) {
                throw exception(PERM_DENIED, "跨桌回存存酒");
            }
            BarOrderDO inUseOrd = orderMapper.selectById(orderId);
            if (inUseOrd == null || inUseOrd.getOpenKey() == null || inUseOrd.isQuickOrder()) {
                throw exception(PERM_DENIED, "跨桌回存存酒");
            }
        }
        int curRemain = wine.getRemain() == null ? 100 : wine.getRemain();
        int nextRemain = remain == null ? curRemain : remain;
        if (nextRemain != 100 && (nextRemain < 10 || nextRemain > 90 || nextRemain % 10 != 0)) {
            throw exception(WINE_REMAIN_INVALID);
        }
        if (nextRemain > curRemain) {
            throw invalidParamException("回存余量不能超过取酒时的余量");
        }
        // 1.1.3 #14：仅整支可存商品回存不允许非整支余量
        if (nextRemain != 100 && wine.getProductId() != null) {
            BarProductDO prod = productMapper.selectById(wine.getProductId());
            if (prod != null && Objects.equals(prod.getStoragePolicy(), BarProductDO.STORAGE_WHOLE_ONLY)) {
                throw invalidParamException("「" + prod.getName() + "」仅支持整支存酒，不能存余瓶");
            }
        }
        String nextLocker = StrUtil.trimToNull(locker);
        if ("新存".equals(nextLocker) || "未编号".equals(nextLocker)) {
            nextLocker = null;
        }
        String finalLocker = nextLocker != null ? nextLocker : wine.getLocker();
        BarShiftLock.Held held = shiftLock.holdIfOpen();
        LocalDateTime now = LocalDateTime.now();
        wineMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<BarWineDO>()
                .eq(BarWineDO::getId, wineId)
                .set(BarWineDO::getInUseOrderId, null)
                .set(BarWineDO::getRemain, nextRemain)
                .set(BarWineDO::getLocker, finalLocker));
        String note = "桌台饮用回存原柜" + (finalLocker != null ? "（" + finalLocker + "）" : "");
        log(wineId, BarWineLogDO.TYPE_EDIT, nextRemain, curRemain, note, held, now, rid, wine.getProductId(), null);
        return wineId;
    }

    /** 这张单还占着桌的话，回它的桌号；不占了（清台、撤台、并走）回空 */
    public String inUseTableNo(Long orderId) {
        cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO o = orderId == null ? null : useOrderMapper.selectById(orderId);
        return o == null || o.getOpenKey() == null ? null : o.getTableNo();
    }

    @Resource
    private cn.iocoder.yudao.module.bar.dal.mysql.BarOrderMapper useOrderMapper;
    @Resource
    private cn.iocoder.yudao.module.bar.dal.mysql.BarMemberTxnMapper memberTxnMapper;
    @Resource
    private cn.iocoder.yudao.module.bar.dal.mysql.BarMemberCardMapper memberCardMapper;

    // ========== 0.7.3 / 0.7.4 #9 智能取酒（脱敏手机号源解析 + 短信验证码 / 酒卡号+取酒号 5 次锁） ==========

    public record TablePhoneOption(String source, String label, String masked, String tail) {}

    private static String maskPhone(String p) {
        if (p == null || p.length() != 11) {
            return "";
        }
        return p.substring(0, 3) + "****" + p.substring(7);
    }

    /**
     * P0-4 & P1-1：按订单返回本桌脱敏手机号快捷项（预订号 + 本单开台之后的充值号），绝不向非店主泄露 11 位完整手机号，且杜绝翻台后串上桌充值号。
     */
    public List<TablePhoneOption> tablePhones(Long orderId) {
        BarOrderDO order = orderId == null ? null : orderMapper.selectById(orderId);
        if (order == null) {
            return List.of();
        }
        List<TablePhoneOption> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        String rp = StrUtil.trim(order.getReservePhone());
        if (rp != null && PHONE.matcher(rp).matches() && seen.add(rp)) {
            out.add(new TablePhoneOption("reserve", "预订号", maskPhone(rp), tailOf(rp)));
        }
        if (StrUtil.isNotBlank(order.getTableNo()) && order.getOpenedAt() != null) {
            List<cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberTxnDO> txns = memberTxnMapper.selectList(
                    new LambdaQueryWrapperX<cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberTxnDO>()
                            .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberTxnDO::getType,
                                    cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberTxnDO.TYPE_TOPUP)
                            .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberTxnDO::getUndone, false)
                            .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberTxnDO::getTableNo, order.getTableNo())
                            .ge(cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberTxnDO::getOperatedAt, order.getOpenedAt())
                            .orderByDesc(cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberTxnDO::getId)
                            .last("LIMIT 30"));
            if (!txns.isEmpty()) {
                Set<Long> cardIds = txns.stream().map(cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberTxnDO::getCardId)
                        .filter(Objects::nonNull).collect(Collectors.toSet());
                Map<Long, cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberCardDO> cards = cardIds.isEmpty()
                        ? Map.of()
                        : memberCardMapper.selectBatchIds(cardIds).stream()
                                .collect(Collectors.toMap(cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberCardDO::getId, c -> c, (a, b) -> a));
                for (cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberTxnDO tx : txns) {
                    cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberCardDO c = cards.get(tx.getCardId());
                    String cp = c == null ? null : StrUtil.trim(c.getPhone());
                    if (cp != null && PHONE.matcher(cp).matches() && seen.add(cp)) {
                        out.add(new TablePhoneOption("topup:" + tx.getId(), "充值号", maskPhone(cp), tailOf(cp)));
                    }
                }
            }
        }
        return out;
    }

    /**
     * P0-4：后端代为解析手机号来源（reserve 或 topup:<txnId>），普通店员无需拿到完整手机号即可查存酒、发验证码和核验取酒。
     */
    public String resolvePhone(String phone, Long orderId, String phoneSource) {
        String src = StrUtil.trimToNull(phoneSource);
        // 1.0.13 #3（Helium 闭门会定稿）：支持从存酒管理点「取酒」传 phoneSource="wine:<wineId>" 盲发短信与核验，
        // 严禁向非店主下发 11 位完整手机号，由后端在当前租户下校验存酒归属并解析真实号
        if (src != null && src.startsWith("wine:")) {
            try {
                Long wid = Long.valueOf(src.substring("wine:".length()));
                BarWineDO wine = wineMapper.selectById(wid);
                if (wine != null && Objects.equals(wine.getStatus(), BarWineDO.STATUS_STORED)) {
                    String wp = StrUtil.trim(wine.getCustomerPhone());
                    if (wp != null && PHONE.matcher(wp).matches()) {
                        return wp;
                    }
                }
            } catch (NumberFormatException ignored) {
            }
            throw exception(SMS_PHONE_INVALID);
        }
        if (src != null && orderId != null) {
            BarOrderDO order = orderMapper.selectById(orderId);
            if (order == null) {
                throw exception(ORDER_NOT_EXISTS);
            }
            if ("reserve".equals(src)) {
                String rp = StrUtil.trim(order.getReservePhone());
                if (rp != null && PHONE.matcher(rp).matches()) {
                    return rp;
                }
                throw exception(SMS_PHONE_INVALID);
            }
            if (src.startsWith("topup:")) {
                try {
                    Long txnId = Long.valueOf(src.substring("topup:".length()));
                    cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberTxnDO tx = memberTxnMapper.selectById(txnId);
                    if (tx != null && !Boolean.TRUE.equals(tx.getUndone())
                            && Objects.equals(tx.getTableNo(), order.getTableNo())
                            && (order.getOpenedAt() == null || tx.getOperatedAt() == null || !tx.getOperatedAt().isBefore(order.getOpenedAt()))) {
                        cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberCardDO card = tx.getCardId() == null ? null : memberCardMapper.selectById(tx.getCardId());
                        String cp = card == null ? null : StrUtil.trim(card.getPhone());
                        if (cp != null && PHONE.matcher(cp).matches()) {
                            return cp;
                        }
                    }
                } catch (NumberFormatException ignored) {
                }
                throw exception(SMS_PHONE_INVALID);
            }
        }
        String p = StrUtil.trim(phone);
        if (p == null || !PHONE.matcher(p).matches()) {
            throw exception(SMS_PHONE_INVALID);
        }
        return p;
    }

    /** 按手机号或服务端来源发送取酒短信验证码 */
    public BarSmsCodeService.SendResult sendTakeSms(String phone, Long orderId, String phoneSource) {
        return sendTakeSms(phone, orderId, phoneSource, null);
    }

    /** 1.0.13-rc2 P2-3：透传 clientIp（缺省回退操作员 uid）触发 IP_DAILY_CAP 日配额防遍历 wine:<id> 刷短信 */
    public BarSmsCodeService.SendResult sendTakeSms(String phone, Long orderId, String phoneSource, String clientIp) {
        String resolved = resolvePhone(phone, orderId, phoneSource);
        String rateKey = StrUtil.isNotBlank(clientIp)
                ? clientIp.trim()
                : ("uid:" + String.valueOf(SecurityFrameworkUtils.getLoginUserId()));
        return smsCodeService.send("wine_take", resolved, rateKey);
    }

    /**
     * 按手机号精确查询在存酒（用于预订号/充值号/手动手机号自动查存酒；后续取酒必须经 6 位短信验证码核验）。
     */
    public List<BarWineDO> smartFindByPhone(String phone) {
        String p = StrUtil.trim(phone);
        if (p == null || !PHONE.matcher(p).matches()) {
            throw exception(SMS_PHONE_INVALID);
        }
        // 1.1.3 #1（1B）：过滤掉任何历史遗留在桌饮用中的记录，只返回仍在柜可取的酒
        return wineMapper.selectList(new LambdaQueryWrapperX<BarWineDO>()
                .eq(BarWineDO::getStatus, BarWineDO.STATUS_STORED)
                .isNull(BarWineDO::getInUseOrderId)
                .eq(BarWineDO::getCustomerPhone, p)
                .orderByAsc(BarWineDO::getExpireAt).orderByAsc(BarWineDO::getId));
    }

    /**
     * 按「酒卡号 + 取酒码」精准查询在存酒（1.0.11 #2：支持仅输酒卡号查询存酒订单预览，绝不泄露取酒码与明文号，实际取出时 smartTake 仍强验取酒码与 5 次错码锁）。
     */
    public List<BarWineDO> smartFindByCard(String cardNo, String takeCode) {
        String card = StrUtil.trim(cardNo);
        String code = StrUtil.trim(takeCode);
        if (StrUtil.isBlank(card)) {
            throw exception(WINE_CARD_CODE_INVALID);
        }
        boolean owner = permService.current().isOwner();
        // 先在 SQL 层按 card_no / locker 下推定位在存候选瓶，避免全店在存酒拉进内存；1.1.3 #1 过滤遗留在饮记录
        List<BarWineDO> stored = wineMapper.selectList(new LambdaQueryWrapperX<BarWineDO>()
                .eq(BarWineDO::getStatus, BarWineDO.STATUS_STORED)
                .isNull(BarWineDO::getInUseOrderId)
                .and(w -> w.eq(BarWineDO::getCardNo, card).or().eq(BarWineDO::getLocker, card))
                .orderByAsc(BarWineDO::getExpireAt).orderByAsc(BarWineDO::getId));
        List<BarWineDO> byCard = stored.stream().filter(w ->
                (w.getCardNo() != null && w.getCardNo().equalsIgnoreCase(card))
                        || (w.getLocker() != null && w.getLocker().equalsIgnoreCase(card))
        ).toList();
        if (byCard.isEmpty()) {
            throw exception(WINE_CARD_CODE_INVALID);
        }
        if (StrUtil.isBlank(code)) {
            return byCard;
        }
        if (!owner && byCard.stream().allMatch(w -> nz(w.getCardMiss()) >= PHONE_MISS_MAX)) {
            throw exception(WINE_CARD_LOCKED);
        }
        List<BarWineDO> matched = byCard.stream()
                .filter(w -> (owner || nz(w.getCardMiss()) < PHONE_MISS_MAX)
                        && StrUtil.isNotBlank(w.getTakeCode()) && w.getTakeCode().equals(code))
                .toList();
        if (matched.isEmpty()) {
            if (!owner) {
                // 严格按 id 升序加锁，消除与 smartTake(id ASC) 并发时的 AB-BA 死锁
                int maxMiss = bumpCardMiss(byCard.stream().map(BarWineDO::getId).distinct().sorted().toList());
                if (maxMiss >= PHONE_MISS_MAX) {
                    throw exception(WINE_CARD_LOCKED);
                }
            }
            throw exception(WINE_CARD_CODE_INVALID);
        }
        return matched;
    }

    private int bumpCardMiss(List<Long> wineIds) {
        if (wineIds == null || wineIds.isEmpty()) {
            return 0;
        }
        Integer max = transactionTemplate.execute(tx -> {
            // 1.0.11-rc2 P1-3：同单多瓶共享同一 cardNo/takeCode，错码计数按 cardNo 联动全卡所有在存瓶，堵死 5×N 爆破放大；统一按 id ASC 锁行防死锁
            java.util.TreeSet<Long> targetIds = new java.util.TreeSet<>(wineIds);
            List<BarWineDO> seeds = wineMapper.selectList(new LambdaQueryWrapperX<BarWineDO>()
                    .in(BarWineDO::getId, targetIds));
            java.util.Set<String> cardNos = new java.util.LinkedHashSet<>();
            for (BarWineDO s : seeds) {
                if (StrUtil.isNotBlank(s.getCardNo())) {
                    cardNos.add(s.getCardNo().trim());
                }
            }
            if (!cardNos.isEmpty()) {
                List<BarWineDO> siblings = wineMapper.selectList(new LambdaQueryWrapperX<BarWineDO>()
                        .eq(BarWineDO::getStatus, BarWineDO.STATUS_STORED)
                        .in(BarWineDO::getCardNo, cardNos));
                for (BarWineDO sib : siblings) {
                    if (sib.getId() != null) targetIds.add(sib.getId());
                }
            }
            int highest = 0;
            for (Long id : targetIds) {
                BarWineDO w = wineMapper.selectOne(new LambdaQueryWrapperX<BarWineDO>()
                        .eq(BarWineDO::getId, id).last("FOR UPDATE"));
                if (w == null) {
                    continue;
                }
                int next = Math.min(nz(w.getCardMiss()) + 1, PHONE_MISS_CAP);
                wineMapper.update(null, new LambdaUpdateWrapper<BarWineDO>()
                        .eq(BarWineDO::getId, id).set(BarWineDO::getCardMiss, next));
                highest = Math.max(highest, next);
            }
            return highest;
        });
        return max == null ? 0 : max;
    }

    /**
     * 0.7.3 / 0.7.4 #9 智能核验取酒（支持单瓶或多瓶一次核验）：
     * - 模式 1：phone/phoneSource + smsCode（校验 scene = "wine_take" 的 6 位短信验证码，且每瓶归属该手机号）；
     * - 模式 2：cardNo + takeCode（拒空 take_code，连续错 5 次锁定防穷举）；
     * - P1-14：remainAfter 与 orderId 不可同时为空；取到本桌时校验未在他桌饮用并写审计取酒流水；支持 requestId 幂等重试。
     */
    public int smartTake(List<Long> wineIds, Long orderId, Integer remainAfter,
                         String phone, String phoneSource, String smsCode, String cardNo, String takeCode, String requestId) {
        List<Long> ids = wineIds == null ? List.of()
                : wineIds.stream().filter(Objects::nonNull).distinct().sorted().toList();
        if (ids.isEmpty()) {
            throw invalidParamException("请至少选择一瓶要取的酒");
        }
        // P1-14：不可同时为空，防止未传 orderId 意外把整瓶酒核销取完
        if (remainAfter == null && orderId == null) {
            throw invalidParamException("请选择取到哪张桌饮用，或填写取完后剩余量");
        }
        if (remainAfter != null && remainAfter != 0 && !OPENED.contains(remainAfter)) {
            throw exception(WINE_REMAIN_INVALID);
        }
        String card = StrUtil.trimToNull(cardNo);
        String tc = StrUtil.trimToNull(takeCode);
        String sc = StrUtil.trimToNull(smsCode);
        boolean byCard = card != null && tc != null;
        boolean hasPhoneInput = StrUtil.isNotBlank(phone) || StrUtil.isNotBlank(phoneSource);
        boolean bySms = !byCard && hasPhoneInput && sc != null;
        if (!byCard && !bySms) {
            throw exception(WINE_SMART_TAKE_VERIFY_REQUIRED);
        }
        String rawRid = StrUtil.trimToNull(requestId);
        if (rawRid != null && rawRid.length() > 30) {
            rawRid = cn.hutool.crypto.digest.DigestUtil.sha256Hex(rawRid).substring(0, 24);
        }
        final String rid = rawRid;
        boolean owner = permService.current().isOwner();
        Long userId = SecurityFrameworkUtils.getLoginUserId();

        // 记录错码的瓶子 ID（出事务后记一次 cardMiss 避免被回滚吞掉）
        List<Long> cardFailIds = new ArrayList<>();
        Integer takenCount = transactionTemplate.execute(tx -> {
            // 1.0.9 P1-1：先按 id 升序锁住全部目标瓶再做统一 :1..:(N+1) 精确 IN 列表幂等重放检查，防并发同 rid 错位与 REPEATABLE READ 漏判
            List<BarWineDO> preLocked = new ArrayList<>(ids.size());
            for (Long id : ids) {
                preLocked.add(lockAny(id));
            }
            if (rid != null) {
                List<String> probeKeys = new ArrayList<>(ids.size() + 1);
                for (int i = 1; i <= ids.size() + 1; i++) {
                    probeKeys.add(rid + ":" + i);
                }
                List<BarWineLogDO> matched = logMapper.selectList(new LambdaQueryWrapperX<BarWineLogDO>()
                        .in(BarWineLogDO::getRequestId, probeKeys));
                if (!matched.isEmpty()) {
                    if (matched.size() != ids.size()) {
                        throw exception(REQUEST_ID_REUSED);
                    }
                    Map<String, BarWineLogDO> byRid = new HashMap<>(matched.size() * 2);
                    for (BarWineLogDO l : matched) {
                        byRid.put(l.getRequestId(), l);
                    }
                    String replayTableNo = orderId == null ? null : inUseTableNo(orderId);
                    for (int i = 0; i < ids.size(); i++) {
                        BarWineLogDO l = byRid.get(rid + ":" + (i + 1));
                        if (l == null
                                || !Objects.equals(l.getType(), BarWineLogDO.TYPE_TAKE)
                                || !Objects.equals(l.getWineId(), ids.get(i))
                                || !Objects.equals(l.getOperatedBy(), userId)
                                || l.getUndoneAt() != null) {
                            throw exception(REQUEST_ID_REUSED);
                        }
                        if (remainAfter != null) {
                            if (!Objects.equals(l.getRemainAfter(), remainAfter)) {
                                throw exception(REQUEST_ID_REUSED);
                            }
                            if (orderId == null && l.getNote() != null && l.getNote().contains("饮用")) {
                                throw exception(REQUEST_ID_REUSED);
                            }
                            if (orderId != null && (replayTableNo == null || l.getNote() == null || !l.getNote().contains("取出到 " + replayTableNo + " 饮用"))) {
                                throw exception(REQUEST_ID_REUSED);
                            }
                        } else {
                            // 1.1.3 #1（1B）：取到桌饮用已统一立即核销（remainAfter=0），重放须校验目标桌一致且 remainAfter==0
                            if (!Objects.equals(l.getRemainAfter(), 0)
                                    || replayTableNo == null
                                    || l.getNote() == null
                                    || !l.getNote().contains("取出到 " + replayTableNo + " 饮用")) {
                                throw exception(REQUEST_ID_REUSED);
                            }
                        }
                    }
                    return ids.size();
                }
            }
            // Helium B3：phoneSource="wine:<id>" 解析放在 requestId 幂等重放判定之后，防整瓶取完后弱网重试被 STATUS_STORED 拦死
            final String ph = bySms ? resolvePhone(phone, orderId, phoneSource) : null;
            if (bySms && ph == null) {
                throw exception(WINE_SMART_TAKE_VERIFY_REQUIRED);
            }
            String tableNo = orderId == null ? null : inUseTableNo(orderId);
            if (orderId != null && tableNo == null) {
                throw exception(ORDER_NOT_OPEN);
            }
            if (byCard && !owner) {
                // 1.0.11-rc2 P1-3：同酒卡任一在存瓶错码已达上限（5 次）即统一锁卡，禁止换同卡其余瓶继续穷举
                long lockedSiblings = wineMapper.selectCount(new LambdaQueryWrapperX<BarWineDO>()
                        .eq(BarWineDO::getStatus, BarWineDO.STATUS_STORED)
                        .and(w -> w.eq(BarWineDO::getCardNo, card).or().eq(BarWineDO::getLocker, card))
                        .ge(BarWineDO::getCardMiss, PHONE_MISS_MAX));
                if (lockedSiblings > 0) {
                    throw exception(WINE_CARD_LOCKED);
                }
            }
            LocalDate today = bizDayService.today();
            List<BarWineDO> locked = new ArrayList<>(preLocked.size());
            for (BarWineDO wine : preLocked) {
                if (!Objects.equals(wine.getStatus(), BarWineDO.STATUS_STORED)) {
                    throw exception(WINE_NOT_STORED);
                }
                if (wine.getExpireAt().isBefore(today)) {
                    throw exception(WINE_EXPIRED, ChronoUnit.DAYS.between(wine.getExpireAt(), today));
                }
                if (byCard) {
                    if (!owner && nz(wine.getCardMiss()) >= PHONE_MISS_MAX) {
                        throw exception(WINE_CARD_LOCKED);
                    }
                    boolean cardOk = (wine.getCardNo() != null && wine.getCardNo().equalsIgnoreCase(card))
                            || (wine.getLocker() != null && wine.getLocker().equalsIgnoreCase(card));
                    boolean codeOk = StrUtil.isNotBlank(wine.getTakeCode()) && wine.getTakeCode().equals(tc);
                    if (!cardOk || !codeOk) {
                        if (cardOk && !owner) {
                            cardFailIds.add(wine.getId());
                        }
                        return null;
                    }
                } else {
                    if (!ph.equals(wine.getCustomerPhone())) {
                        throw exception0(WINE_PHONE_WRONG.getCode(), "所选存酒不属于该手机号");
                    }
                }
                if (remainAfter != null && remainAfter >= wine.getRemain()) {
                    throw exception(WINE_TAKE_INVALID);
                }
                // 1.1.3 #14：仅整支可存商品禁止留余瓶
                if (remainAfter != null && remainAfter > 0 && wine.getProductId() != null) {
                    BarProductDO prod = productMapper.selectById(wine.getProductId());
                    if (prod != null && Objects.equals(prod.getStoragePolicy(), BarProductDO.STORAGE_WHOLE_ONLY)) {
                        throw invalidParamException("「" + prod.getName() + "」仅支持整支存酒，不能留余瓶");
                    }
                }
                locked.add(wine);
            }
            if (bySms) {
                smsCodeService.verify("wine_take", ph, sc);
            }
            String modeNote = byCard ? "酒卡号+取酒号核验取酒" : "手机号+验证码核验取酒";
            BarShiftLock.Held held = shiftLock.holdIfOpen();
            LocalDateTime now = LocalDateTime.now();
            // 1.1.3 #1（1B 拍板）：取酒核验通过一律立即核销（remainAfter 缺省即 0 -> STATUS_TAKEN），杜绝再次点取酒重复可见/可操作及清台复活；喝剩重新登记存酒
            int targetRemain = remainAfter == null ? 0 : remainAfter;
            int idx = 0;
            Map<Long, Long> smartQjQty = new TreeMap<>();
            Long firstSmartLogId = null;
            for (BarWineDO wine : locked) {
                // 1.0.9 P1-1：统一派生 rid + ":" + (++idx)
                String bottleRid = rid == null ? null : (rid + ":" + (++idx));
                // Helium Red-Team P1-4：备注严格与入参 tableNo 对齐，避免 orderId==null 对历史在饮瓶重试时触发 REQUEST_ID_REUSED
                String takeNote = tableNo != null ? (modeNote + " · 取出到 " + tableNo + " 饮用") : modeNote;
                BarWineLogDO sLog = log(wine.getId(), BarWineLogDO.TYPE_TAKE, targetRemain, wine.getRemain(), takeNote, held, now, bottleRid, wine.getProductId(), null);
                if (firstSmartLogId == null && sLog != null) {
                    firstSmartLogId = sLog.getId();
                }
                LambdaUpdateWrapper<BarWineDO> uw = new LambdaUpdateWrapper<BarWineDO>()
                        .eq(BarWineDO::getId, wine.getId())
                        .set(BarWineDO::getRemain, targetRemain)
                        .set(BarWineDO::getInUseOrderId, null)
                        .set(BarWineDO::getPhoneMiss, 0)
                        .set(BarWineDO::getCardMiss, 0);
                if (targetRemain == 0) {
                    uw.set(BarWineDO::getStatus, BarWineDO.STATUS_TAKEN);
                    if (Boolean.TRUE.equals(wine.getAutoStockIn()) && wine.getRemain() != null && wine.getRemain() >= 100 && wine.getProductId() != null) {
                        smartQjQty.merge(wine.getProductId(), 1L, Long::sum);
                    }
                }
                wineMapper.update(null, uw);
            }
            // 1.6.0 #16：智能取酒不再实时生成 QJ 出库单，统一于当日日结按门店参数汇总生成
            if (byCard && StrUtil.isNotBlank(card)) {
                wineMapper.update(null, new LambdaUpdateWrapper<BarWineDO>()
                        .eq(BarWineDO::getStatus, BarWineDO.STATUS_STORED)
                        .eq(BarWineDO::getCardNo, card)
                        .gt(BarWineDO::getCardMiss, 0)
                        .set(BarWineDO::getCardMiss, 0));
            }
            // 1.3.0 Slice 6A：智能取酒成功触发存取酒单
            if (!locked.isEmpty()) {
                BarWineDO first = locked.get(0);
                String sTable = StrUtil.blankToDefault(tableNo, StrUtil.nullToEmpty(first.getTableNo()));
                String takeSpec = targetRemain == 0 ? "整瓶取出" : ("取后余 " + targetRemain + "%");
                List<cn.iocoder.yudao.module.bar.service.printer.BarPrinterDriver.TicketLine> lines = locked.stream()
                        .map(w -> new cn.iocoder.yudao.module.bar.service.printer.BarPrinterDriver.TicketLine(
                                StrUtil.blankToDefault(w.getProductName(), "存酒"), takeSpec, "x1", ""))
                        .toList();
                String sKey = rid != null ? ("wine:smarttake:" + rid)
                        : (firstSmartLogId != null ? ("wine:take:log:" + firstSmartLogId)
                        : ("wine:smarttake:" + first.getId() + ":" + System.nanoTime()));
                printerService.dispatchWineTakeAfterCommit(
                        first.getId(), sKey, sTable,
                        first.getCustomerName(), first.getCustomerPhone(), lines);
            }
            return locked.size();
        });
        if (takenCount == null) {
            int maxMiss = bumpCardMiss(cardFailIds);
            throw maxMiss >= PHONE_MISS_MAX ? exception(WINE_CARD_LOCKED) : exception(WINE_CARD_CODE_INVALID);
        }
        return takenCount;
    }

    // ========== 1.0.6 Batch 2（#7/#8）：存取酒全维筛选 + 查看全部存酒权限 + 存酒状况合并总存酒库 ==========

    public boolean canViewAllWine() {
        BarPermService.Perms me = permService.current();
        return me.isOwner() || me.isCanViewAllWine();
    }

    public static boolean isPhoneSearchKeyword(String kw) {
        String s = StrUtil.trim(kw);
        return s != null && DIGITS.matcher(s).matches() && (s.length() == 4 || s.length() == 11);
    }

    public record ManageQuery(
            LocalDate storedFrom,
            LocalDate storedTo,
            LocalDate expireFrom,
            LocalDate expireTo,
            String phone,
            String cardNo,
            String tableNo,
            String customerName,
            String productName,
            String bottleType,
            String status,
            Long staffId
    ) {
        public ManageQuery(LocalDate storedFrom, LocalDate storedTo, LocalDate expireFrom, LocalDate expireTo,
                           String phone, String cardNo, String tableNo, String customerName, String productName,
                           String bottleType, String status) {
            this(storedFrom, storedTo, expireFrom, expireTo, phone, cardNo, tableNo, customerName, productName, bottleType, status, null);
        }
    }

    public List<BarWineDO> manageList(ManageQuery q, boolean owner) {
        return manageList(q, owner, null);
    }

    /** 1.1.0 Batch 2 Helium P1-6：支持把 view_dept_ids 授权员工集合直接下推到 SQL 条件后再 LIMIT，杜绝先截断后漏单 */
    public List<BarWineDO> manageList(ManageQuery q, boolean owner, Set<Long> allowedStaffIds) {
        LambdaQueryWrapperX<BarWineDO> w = new LambdaQueryWrapperX<>();
        String st = StrUtil.blankToDefault(StrUtil.trim(q.status()), "stored");
        if (owner && "taken".equalsIgnoreCase(st)) {
            w.eq(BarWineDO::getStatus, BarWineDO.STATUS_TAKEN);
        } else if (owner && "all".equalsIgnoreCase(st)) {
            w.in(BarWineDO::getStatus, BarWineDO.STATUS_STORED, BarWineDO.STATUS_TAKEN);
        } else {
            w.eq(BarWineDO::getStatus, BarWineDO.STATUS_STORED);
        }
        String ph = StrUtil.trim(q.phone());
        if (StrUtil.isNotEmpty(ph)) {
            if (DIGITS.matcher(ph).matches() && ph.length() == 11) {
                if (owner) {
                    w.eq(BarWineDO::getCustomerPhone, ph);
                } else {
                    // 安全红线：非店主输 11 位仍只匹配后 4 位尾号，杜绝绕过 5 次防暴力锁
                    w.likeLeft(BarWineDO::getCustomerPhone, ph.substring(7));
                }
            } else if (DIGITS.matcher(ph).matches() && ph.length() == 4) {
                w.likeLeft(BarWineDO::getCustomerPhone, ph);
            } else {
                return List.of();
            }
        }
        String cn = StrUtil.trim(q.cardNo());
        if (StrUtil.isNotEmpty(cn)) {
            w.and(sub -> sub.like(BarWineDO::getCardNo, cn).or().like(BarWineDO::getLocker, cn));
        }
        String tn = StrUtil.trim(q.tableNo());
        if (StrUtil.isNotEmpty(tn)) {
            // 1.0.9 #15 下拉选择桌台精确匹配，避免选 A1 误命中 A10
            w.eq(BarWineDO::getTableNo, tn);
        }
        String cust = StrUtil.trim(q.customerName());
        if (StrUtil.isNotEmpty(cust)) {
            w.like(BarWineDO::getCustomerName, cust);
        }
        String prod = StrUtil.trim(q.productName());
        if (StrUtil.isNotEmpty(prod)) {
            w.like(BarWineDO::getProductName, prod);
        }
        if (q.expireFrom() != null) {
            w.ge(BarWineDO::getExpireAt, q.expireFrom());
        }
        if (q.expireTo() != null) {
            w.le(BarWineDO::getExpireAt, q.expireTo());
        }
        String bt = StrUtil.blankToDefault(StrUtil.trim(q.bottleType()), "all");
        if ("whole".equalsIgnoreCase(bt)) {
            w.ge(BarWineDO::getRemain, 100);
        } else if ("partial".equalsIgnoreCase(bt)) {
            w.gt(BarWineDO::getRemain, 0).lt(BarWineDO::getRemain, 100);
        }
        if (q.staffId() != null) {
            w.isNotNull(BarWineDO::getOrderId);
        }
        if (allowedStaffIds != null) {
            if (allowedStaffIds.isEmpty()) {
                return List.of();
            }
            List<Long> allowedOrderIds = orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                            .in(BarOrderDO::getStaffId, allowedStaffIds)
                            .select(BarOrderDO::getId))
                    .stream().map(BarOrderDO::getId).filter(Objects::nonNull).toList();
            if (allowedOrderIds.isEmpty()) {
                w.in(BarWineDO::getStoredBy, allowedStaffIds);
            } else {
                w.and(sub -> sub.in(BarWineDO::getStoredBy, allowedStaffIds)
                        .or().in(BarWineDO::getOrderId, allowedOrderIds));
            }
        }
        boolean hasMemFilter = q.staffId() != null || q.storedFrom() != null || q.storedTo() != null;
        int sqlLimit = hasMemFilter ? 2000 : 500;
        List<BarWineDO> list = wineMapper.selectList(w.orderByDesc(BarWineDO::getStoredAt).orderByDesc(BarWineDO::getId).last("LIMIT " + sqlLimit));
        if (list.isEmpty()) {
            return list;
        }
        if (q.staffId() != null) {
            Map<Long, Long> staffMap = marketingStaffByOrderIds(list.stream().map(BarWineDO::getOrderId).toList());
            list = list.stream().filter(item -> q.staffId().equals(staffMap.get(item.getOrderId()))).toList();
            if (list.isEmpty()) {
                return list;
            }
        }
        if (q.storedFrom() != null || q.storedTo() != null) {
            Map<Long, LocalDate> sDates = storedDates(list);
            list = list.stream().filter(item -> {
                LocalDate sd = sDates.get(item.getId());
                if (sd == null && item.getStoredAt() != null) {
                    sd = item.getStoredAt().minusHours(6).toLocalDate();
                }
                if (sd == null) {
                    return false;
                }
                if (q.storedFrom() != null && sd.isBefore(q.storedFrom())) {
                    return false;
                }
                if (q.storedTo() != null && sd.isAfter(q.storedTo())) {
                    return false;
                }
                return true;
            }).toList();
        }
        return list.size() > 500 ? list.subList(0, 500) : list;
    }

    private void requireStockStatsPerm() {
        BarPermService.Perms me = permService.current();
        if (!me.isOwner() && !me.isCanViewAllWine()) {
            throw exception(PERM_DENIED, "查看存酒库统计");
        }
    }

    @org.springframework.beans.factory.annotation.Value("${bar.report.max-days:${BARPOS_REPORT_MAX_DAYS:366}}")
    private long wineStockMaxDays = 366L;

    private LocalDate[] resolveStockRange(String range, LocalDate startDate, LocalDate endDate) {
        LocalDate today = bizDayService.today();
        String r = StrUtil.blankToDefault(StrUtil.trim(range), "today").toLowerCase(Locale.ROOT);
        return switch (r) {
            case "all" -> new LocalDate[]{null, null};
            case "yesterday" -> new LocalDate[]{today.minusDays(1), today.minusDays(1)};
            case "month" -> new LocalDate[]{today.withDayOfMonth(1), today};
            case "custom" -> {
                LocalDate s = startDate == null ? today : startDate;
                LocalDate e = endDate == null ? s : endDate;
                if (s.isAfter(e)) {
                    throw invalidParamException("开始日期不能晚于结束日期");
                }
                long maxSpan = Math.max(1L, Math.min(366L, wineStockMaxDays));
                if (ChronoUnit.DAYS.between(s, e) > maxSpan) {
                    throw invalidParamException("自定义查询区间最多 " + maxSpan + " 天");
                }
                yield new LocalDate[]{s, e};
            }
            default -> new LocalDate[]{today, today};
        };
    }

    private static boolean matchesBottleType(Integer remain, String bottleType) {
        String bt = StrUtil.blankToDefault(StrUtil.trim(bottleType), "all").toLowerCase(Locale.ROOT);
        int rv = remain == null ? 100 : remain;
        if ("whole".equals(bt)) {
            return rv >= 100;
        }
        if ("partial".equals(bt)) {
            return rv > 0 && rv < 100;
        }
        return true;
    }

    private static boolean isEffectiveTakeLog(BarWineLogDO log) {
        // 1.0.6 #7b/#8c：统一按整支取完（remainAfter == 0 且未撤销）统计取酒数，杜绝部分取酒重复计数导致负数净增
        return log != null
                && Objects.equals(log.getType(), BarWineLogDO.TYPE_TAKE)
                && log.getUndoneAt() == null
                && Integer.valueOf(0).equals(log.getRemainAfter());
    }

    public record TotalStockSummary(int total, int whole, int partial, int expired) {}

    public record RangeStockSummary(int storedCount, int takenCount, int expiredCount, int netDelta) {}

    public record ProductStockRow(
            Long productId,
            String productName,
            Long categoryId,
            String categoryName,
            int inStockCount,
            int wholeInStock,
            int partialInStock,
            int storedCount,
            int takenCount,
            int expiredCount,
            int netDelta
    ) {}

    public record StockStatsResult(
            String range,
            String startDate,
            String endDate,
            String bottleType,
            TotalStockSummary totalStock,
            RangeStockSummary rangeSummary,
            List<ProductStockRow> items
    ) {}

    public record StockDetailRow(
            Long logId,
            Long wineId,
            String productName,
            String specText,
            String customerName,
            String phoneTail,
            String customerPhone,
            String cardNo,
            String locker,
            String tableNo,
            Long marketingStaffId,
            String marketingName,
            Integer remain,
            String operatedByName,
            LocalDateTime operatedAt,
            String bizDate,
            String expireAt,
            Integer status
    ) {}

    public StockStatsResult stockStats(String range, LocalDate startDate, LocalDate endDate, String bottleType) {
        requireStockStatsPerm();
        LocalDate today = bizDayService.today();
        String normRange = StrUtil.blankToDefault(StrUtil.trim(range), "today").toLowerCase(Locale.ROOT);
        String normBt = StrUtil.blankToDefault(StrUtil.trim(bottleType), "all").toLowerCase(Locale.ROOT);
        LocalDate[] span = resolveStockRange(normRange, startDate, endDate);
        LocalDate from = span[0];
        LocalDate to = span[1];

        List<BarWineDO> allWines = wineMapper.selectList(new LambdaQueryWrapperX<BarWineDO>()
                .in(BarWineDO::getStatus, BarWineDO.STATUS_STORED, BarWineDO.STATUS_TAKEN));
        Map<Long, BarWineDO> wineById = new HashMap<>(allWines.size() * 2);
        for (BarWineDO w : allWines) {
            wineById.put(w.getId(), w);
        }

        // 总存酒库概览（全时间当前在库）
        int tTotal = 0, tWhole = 0, tPartial = 0, tExpired = 0;
        Map<String, int[]> acc = new LinkedHashMap<>();
        Map<String, Long> prodIdByName = new HashMap<>();
        // acc[name] = [inStock, wholeInStock, partialInStock, stored, taken, expired]
        for (BarWineDO w : allWines) {
            if (!Objects.equals(w.getStatus(), BarWineDO.STATUS_STORED)) {
                continue;
            }
            int rv = w.getRemain() == null ? 100 : w.getRemain();
            boolean isWhole = rv >= 100;
            boolean isExpired = w.getExpireAt() != null && w.getExpireAt().isBefore(today);
            tTotal++;
            if (isWhole) {
                tWhole++;
            } else if (rv > 0) {
                tPartial++;
            }
            if (isExpired) {
                tExpired++;
            }
            if (!matchesBottleType(rv, normBt)) {
                continue;
            }
            String pname = StrUtil.blankToDefault(StrUtil.trim(w.getProductName()), "未命名酒水");
            prodIdByName.putIfAbsent(pname, w.getProductId());
            int[] row = acc.computeIfAbsent(pname, k -> new int[6]);
            row[0]++;
            if (isWhole) {
                row[1]++;
            } else if (rv > 0) {
                row[2]++;
            }
            if (isExpired) {
                // 到期日当天仍可取，实际过期归属营业日为 expireAt + 1 天
                LocalDate expiredOn = w.getExpireAt().plusDays(1);
                boolean inExpRange = from == null || (!expiredOn.isBefore(from) && !expiredOn.isAfter(to));
                if (inExpRange) {
                    row[5]++;
                }
            }
        }

        LambdaQueryWrapperX<BarWineLogDO> lq = new LambdaQueryWrapperX<>();
        lq.in(BarWineLogDO::getType, BarWineLogDO.TYPE_STORE, BarWineLogDO.TYPE_TAKE);
        if (from != null) {
            lq.ge(BarWineLogDO::getBizDate, from).le(BarWineLogDO::getBizDate, to);
        }
        List<BarWineLogDO> logs = logMapper.selectList(lq);
        for (BarWineLogDO l : logs) {
            BarWineDO w = wineById.get(l.getWineId());
            if (w == null) {
                continue;
            }
            String pname = StrUtil.blankToDefault(StrUtil.trim(w.getProductName()), "未命名酒水");
            if (Objects.equals(l.getType(), BarWineLogDO.TYPE_STORE)) {
                if (!matchesBottleType(l.getRemainAfter(), normBt)) {
                    continue;
                }
                prodIdByName.putIfAbsent(pname, w.getProductId());
                acc.computeIfAbsent(pname, k -> new int[6])[3]++;
            } else if (isEffectiveTakeLog(l)) {
                int takeRemain = l.getRemainBefore() != null ? l.getRemainBefore() : (w.getRemain() != null && w.getRemain() > 0 ? w.getRemain() : 100);
                if (!matchesBottleType(takeRemain, normBt)) {
                    continue;
                }
                prodIdByName.putIfAbsent(pname, w.getProductId());
                acc.computeIfAbsent(pname, k -> new int[6])[4]++;
            }
        }

        // 1.0.10 今日-9：批量解析单品所属分类（0 N+1），供库存左边竖列按分类筛选
        Set<Long> pidSet = prodIdByName.values().stream().filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, Long> prodCatIdMap = new HashMap<>();
        if (!pidSet.isEmpty()) {
            for (BarProductDO prod : productMapper.selectBatchIds(pidSet)) {
                if (prod != null && prod.getId() != null && prod.getCategoryId() != null) {
                    prodCatIdMap.put(prod.getId(), prod.getCategoryId());
                }
            }
        }
        Map<Long, String> catNameMap = new HashMap<>();
        for (BarCategoryDO cat : categoryMapper.selectList(new LambdaQueryWrapperX<BarCategoryDO>().orderByAsc(BarCategoryDO::getSort))) {
            if (cat != null && cat.getId() != null) {
                catNameMap.put(cat.getId(), StrUtil.blankToDefault(cat.getName(), "其他"));
            }
        }

        int sumStored = 0, sumTaken = 0, sumExpired = 0;
        List<ProductStockRow> rows = new ArrayList<>(acc.size());
        for (Map.Entry<String, int[]> e : acc.entrySet()) {
            int[] v = e.getValue();
            int net = v[3] - v[4] - v[5];
            sumStored += v[3];
            sumTaken += v[4];
            sumExpired += v[5];
            Long pid = prodIdByName.get(e.getKey());
            Long cid = pid == null ? null : prodCatIdMap.get(pid);
            String cname = cid == null ? "其他" : catNameMap.getOrDefault(cid, "其他");
            rows.add(new ProductStockRow(pid, e.getKey(), cid, cname, v[0], v[1], v[2], v[3], v[4], v[5], net));
        }
        rows.sort(Comparator.comparingInt(ProductStockRow::inStockCount).reversed()
                .thenComparing(Comparator.comparingInt(ProductStockRow::storedCount).reversed())
                .thenComparing(Comparator.comparingInt(ProductStockRow::takenCount).reversed())
                .thenComparing(ProductStockRow::productName));

        return new StockStatsResult(
                normRange,
                from == null ? null : from.toString(),
                to == null ? null : to.toString(),
                normBt,
                new TotalStockSummary(tTotal, tWhole, tPartial, tExpired),
                new RangeStockSummary(sumStored, sumTaken, sumExpired, sumStored - sumTaken - sumExpired),
                rows
        );
    }

    public List<StockDetailRow> stockDetail(String kind, String productName, String range, LocalDate startDate, LocalDate endDate,
                                            String bottleType, boolean owner) {
        return stockDetail(kind, productName, range, startDate, endDate, bottleType, owner, null, null, null, null);
    }

    private static final Pattern TAKE_TABLE_NOTE = Pattern.compile("取出到\\s+([^\\s]+)\\s+饮用");

    public List<StockDetailRow> stockDetail(String kind, String productName, String range, LocalDate startDate, LocalDate endDate,
                                            String bottleType, boolean owner,
                                            String phone, String customerName, String tableNo, Long staffId) {
        requireStockStatsPerm();
        String targetProd = StrUtil.trim(productName);
        if (StrUtil.isEmpty(targetProd)) {
            throw invalidParamException("请指定酒水名称");
        }
        boolean isTake = "take".equalsIgnoreCase(StrUtil.trim(kind));
        // 安全红线：已取完历史存酒记录仅店主可查看（与 BarWineController 既有口径一致）
        if (isTake && !owner) {
            throw exception(PERM_DENIED, "查看已取完酒水明细（仅店主可见）");
        }
        String normRange = StrUtil.blankToDefault(StrUtil.trim(range), "today").toLowerCase(Locale.ROOT);
        String normBt = StrUtil.blankToDefault(StrUtil.trim(bottleType), "all").toLowerCase(Locale.ROOT);
        LocalDate[] span = resolveStockRange(normRange, startDate, endDate);
        LocalDate from = span[0];
        LocalDate to = span[1];

        String fPhone = StrUtil.trim(phone);
        String fCust = StrUtil.trim(customerName);
        String fTable = StrUtil.trim(tableNo);
        // Helium P2-1 + 1.0.9 P1-6：先按酒名/状态/客人姓名/电话尾号下推查 bar_wine；
        // 存入明细（!isTake）非店主同样查 STATUS_STORED/STATUS_TAKEN 以对齐 stockStats 汇总数（手机号仍保持脱敏仅回尾号）
        LambdaQueryWrapperX<BarWineDO> wq = new LambdaQueryWrapperX<>();
        wq.eq(BarWineDO::getProductName, targetProd);
        wq.in(BarWineDO::getStatus, BarWineDO.STATUS_STORED, BarWineDO.STATUS_TAKEN);
        if (StrUtil.isNotEmpty(fCust)) {
            wq.like(BarWineDO::getCustomerName, fCust);
        }
        if (StrUtil.isNotEmpty(fPhone)) {
            if (owner) {
                wq.like(BarWineDO::getCustomerPhone, fPhone);
            } else {
                String tailQ = fPhone.length() >= 4 ? fPhone.substring(fPhone.length() - 4) : fPhone;
                wq.likeLeft(BarWineDO::getCustomerPhone, tailQ);
            }
        }
        List<BarWineDO> matchedWines = wineMapper.selectList(wq);
        if (matchedWines.isEmpty()) {
            return List.of();
        }
        Map<Long, BarWineDO> wineById = new HashMap<>(matchedWines.size() * 2);
        for (BarWineDO w : matchedWines) {
            wineById.put(w.getId(), w);
        }

        LambdaQueryWrapperX<BarWineLogDO> lq = new LambdaQueryWrapperX<>();
        lq.in(BarWineLogDO::getWineId, wineById.keySet());
        lq.eq(BarWineLogDO::getType, isTake ? BarWineLogDO.TYPE_TAKE : BarWineLogDO.TYPE_STORE);
        if (isTake) {
            lq.eq(BarWineLogDO::getRemainAfter, 0).isNull(BarWineLogDO::getUndoneAt);
        }
        if (from != null) {
            lq.ge(BarWineLogDO::getBizDate, from).le(BarWineLogDO::getBizDate, to);
        }
        List<BarWineLogDO> logs = logMapper.selectList(lq.orderByDesc(BarWineLogDO::getOperatedAt).orderByDesc(BarWineLogDO::getId).last("LIMIT 1000"));
        if (logs.isEmpty()) {
            return List.of();
        }
        // 1.0.9 #16 批量查来源单与饮用中订单，解析营销员工与取酒桌台号（无 N+1）
        Set<Long> relOrderIds = new HashSet<>();
        for (BarWineDO w : wineById.values()) {
            if (w.getOrderId() != null) relOrderIds.add(w.getOrderId());
            if (w.getInUseOrderId() != null) relOrderIds.add(w.getInUseOrderId());
        }
        Map<Long, BarOrderDO> orderMap = relOrderIds.isEmpty() ? Map.of()
                : orderMapper.selectBatchIds(relOrderIds).stream()
                .filter(Objects::nonNull)
                .collect(Collectors.toMap(BarOrderDO::getId, o -> o, (a, b) -> a));
        Map<Long, String> names = new HashMap<>();
        List<StockDetailRow> out = new ArrayList<>();
        for (BarWineLogDO l : logs) {
            BarWineDO w = wineById.get(l.getWineId());
            if (w == null) {
                continue;
            }
            int rv;
            if (isTake) {
                if (!isEffectiveTakeLog(l)) {
                    continue;
                }
                rv = l.getRemainBefore() != null ? l.getRemainBefore() : (w.getRemain() != null && w.getRemain() > 0 ? w.getRemain() : 100);
            } else {
                rv = l.getRemainAfter() == null ? 100 : l.getRemainAfter();
            }
            if (!matchesBottleType(rv, normBt)) {
                continue;
            }
            // 1.0.9 P1-6：解析桌台号——取酒仅认备注中的取酒桌台与在饮桌台，均无时保持 null（吧台直取），禁止回退原存酒桌；存酒明细读存酒来源桌
            String resolvedTable = null;
            if (isTake) {
                if (StrUtil.isNotBlank(l.getNote())) {
                    Matcher m = TAKE_TABLE_NOTE.matcher(l.getNote());
                    if (m.find()) {
                        resolvedTable = m.group(1);
                    }
                }
                if (StrUtil.isBlank(resolvedTable) && w.getInUseOrderId() != null) {
                    BarOrderDO uo = orderMap.get(w.getInUseOrderId());
                    if (uo != null) resolvedTable = uo.getTableNo();
                }
            } else {
                resolvedTable = StrUtil.trimToNull(w.getTableNo());
                if (resolvedTable == null && w.getOrderId() != null) {
                    BarOrderDO so = orderMap.get(w.getOrderId());
                    if (so != null) resolvedTable = so.getTableNo();
                }
            }
            BarOrderDO srcOrder = w.getOrderId() == null ? null : orderMap.get(w.getOrderId());
            Long mStaffId = srcOrder == null ? null : srcOrder.getStaffId();
            String mStaffName = mStaffId == null ? null : names.computeIfAbsent(mStaffId, staffNameService::getNickname);
            // #16 筛选条件（电话、客人姓名、桌台号、营销；非店主查电话只认后 4 位防枚举）
            if (StrUtil.isNotEmpty(fPhone)) {
                String tail = tailOf(w.getCustomerPhone());
                if (owner) {
                    String cp = StrUtil.blankToDefault(w.getCustomerPhone(), "");
                    if (!cp.contains(fPhone)) continue;
                } else {
                    String tailQ = fPhone.length() >= 4 ? fPhone.substring(fPhone.length() - 4) : fPhone;
                    if (tail == null || !tail.contains(tailQ)) continue;
                }
            }
            if (StrUtil.isNotEmpty(fCust)) {
                String cn = StrUtil.blankToDefault(w.getCustomerName(), "");
                if (!cn.toLowerCase(Locale.ROOT).contains(fCust.toLowerCase(Locale.ROOT))) continue;
            }
            if (StrUtil.isNotEmpty(fTable)) {
                if (!fTable.equals(resolvedTable)) continue;
            }
            if (staffId != null) {
                if (!staffId.equals(mStaffId)) continue;
            }
            String opName = l.getOperatedBy() == null ? "" : names.computeIfAbsent(l.getOperatedBy(), staffNameService::getNickname);
            out.add(new StockDetailRow(
                    l.getId(),
                    w.getId(),
                    w.getProductName(),
                    w.getSpecText(),
                    w.getCustomerName(),
                    tailOf(w.getCustomerPhone()),
                    owner ? w.getCustomerPhone() : null,
                    w.getCardNo(),
                    w.getLocker(),
                    resolvedTable,
                    mStaffId,
                    mStaffName,
                    rv,
                    opName,
                    l.getOperatedAt(),
                    l.getBizDate() == null ? null : l.getBizDate().toString(),
                    w.getExpireAt() == null ? null : w.getExpireAt().toString(),
                    w.getStatus()
            ));
        }
        return out;
    }

}
