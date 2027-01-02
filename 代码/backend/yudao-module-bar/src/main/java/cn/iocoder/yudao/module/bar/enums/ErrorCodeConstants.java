package cn.iocoder.yudao.module.bar.enums;

import cn.iocoder.yudao.framework.common.exception.ErrorCode;

/**
 * 酒吧业务的错误码，使用 1-100-000-000 段
 */
public interface ErrorCodeConstants {

    // ========== 酒单分类 1-100-000-000 ==========
    ErrorCode CATEGORY_NOT_EXISTS = new ErrorCode(1_100_000_000, "分类不存在");
    ErrorCode CATEGORY_NAME_DUPLICATE = new ErrorCode(1_100_000_001, "已经有同名的分类");
    ErrorCode CATEGORY_HAS_PRODUCT = new ErrorCode(1_100_000_002, "分类下还有商品，不能删除");

    // ========== 商品 1-100-001-000 ==========
    ErrorCode PRODUCT_NOT_EXISTS = new ErrorCode(1_100_001_000, "商品不存在");
    ErrorCode PRODUCT_SKU_INVALID = new ErrorCode(1_100_001_001, "商品规格信息不对：{}");
    ErrorCode PRODUCT_BARCODE_DUPLICATE = new ErrorCode(1_100_001_002, "条码 {} 已被其他商品使用");
    ErrorCode PRODUCT_NOT_FOR_QR = new ErrorCode(1_100_001_003, "{} 仅限店内点单，不支持扫码点单");
    ErrorCode PRODUCT_SOLDOUT_INSUFFICIENT = new ErrorCode(1_100_001_004, "{} 仅剩 {} 份，被隔壁桌先手了");
    ErrorCode PRODUCT_SOLDOUT_WINDOW = new ErrorCode(1_100_001_005, "{} 当前不在可售时段（{}）");
    ErrorCode SOLDOUT_WINDOW_INVALID = new ErrorCode(1_100_001_006, "可售时段格式不对：{}");
    ErrorCode RECIPE_GROUP_NOT_EXISTS = new ErrorCode(1_100_001_007, "做法组不存在");
    ErrorCode RECIPE_GROUP_NAME_DUPLICATE = new ErrorCode(1_100_001_008, "已经有同名的做法组");
    ErrorCode RECIPE_REQUIRED = new ErrorCode(1_100_001_009, "{} 必须选择「{}」");
    ErrorCode RECIPE_INVALID = new ErrorCode(1_100_001_010, "做法选择不对：{}");

    // ========== 区域 1-100-002-000 ==========
    ErrorCode AREA_NOT_EXISTS = new ErrorCode(1_100_002_000, "区域不存在");
    ErrorCode AREA_NAME_DUPLICATE = new ErrorCode(1_100_002_001, "已经有同名的区域");
    ErrorCode AREA_HAS_TABLE = new ErrorCode(1_100_002_002, "区域下还有桌台，不能删除");

    // ========== 桌台 1-100-003-000 ==========
    ErrorCode TABLE_NOT_EXISTS = new ErrorCode(1_100_003_000, "桌台不存在");
    ErrorCode TABLE_NO_DUPLICATE = new ErrorCode(1_100_003_001, "桌号 {} 已经存在");
    ErrorCode TABLE_DISABLED = new ErrorCode(1_100_003_002, "这张桌已停用");

    // ========== 订单 1-100-004-000 ==========
    ErrorCode ORDER_NOT_EXISTS = new ErrorCode(1_100_004_000, "订单不存在");
    ErrorCode TABLE_ALREADY_OPEN = new ErrorCode(1_100_004_001, "{} 已经开台了");
    ErrorCode ORDER_NOT_OPEN = new ErrorCode(1_100_004_002, "这张单已经结束了");
    ErrorCode ORDER_HAS_ITEMS = new ErrorCode(1_100_004_003, "已经点了酒，不能撤台");
    ErrorCode ORDER_ITEMS_EMPTY = new ErrorCode(1_100_004_004, "还没选酒");
    ErrorCode PRODUCT_NOT_ON_SALE = new ErrorCode(1_100_004_005, "{} 已沽清或下架");
    ErrorCode SPEC_INVALID = new ErrorCode(1_100_004_006, "{} 没有这个规格：{}");
    ErrorCode BATCH_NOT_EXISTS = new ErrorCode(1_100_004_007, "这一轮下单不存在");
    ErrorCode ORDER_MERGE_SELF = new ErrorCode(1_100_004_008, "不能并到自己这张单上");
    ErrorCode ORDER_MERGE_DIRTY = new ErrorCode(1_100_004_009, "这张单已经打过折或收过钱，不能并到别的单上");
    ErrorCode ORDER_TABLE_SETTLED = new ErrorCode(1_100_004_010, "{} 已结清，先清台");
    ErrorCode ORDER_NOT_SETTLED = new ErrorCode(1_100_004_011, "这张单还没结清");
    ErrorCode ORDER_IN_REOPEN = new ErrorCode(1_100_004_012, "反结账的单不能{}");
    ErrorCode ORDER_TABLE_CHANGED = new ErrorCode(1_100_004_013, "{} 刚有变动，刷新后再点");
    ErrorCode ORDER_DAY_INVALID = new ErrorCode(1_100_004_014, "只能看最近 7 天的");
    ErrorCode REOPEN_OWNER_ONLY = new ErrorCode(1_100_004_015, "这一班已经交了，只有店主能反结账");
    ErrorCode REOPEN_DENIED = new ErrorCode(1_100_004_016, "你的岗位不能反结账，请店主在员工页里开通退款");
    ErrorCode REOPEN_HAS_REFUND = new ErrorCode(1_100_004_017, "结清后退过款的单不能反结账");
    ErrorCode BACKFILL_NOT_IN_REOPEN = new ErrorCode(1_100_004_018, "只有反结账的单能补单");
    // 整改 D 用每一段尾号 040–049（跟整改 A 的 010–018、整改 C 的 030 段错开）。文字只写短语（06 第 1.7 节）
    /** 两张单都用过预设优惠（挂着打折满减，或者有按优惠送的酒）不能并。比如"A3 和 A5 都用过优惠" */
    ErrorCode ORDER_MERGE_PROMO = new ErrorCode(1_100_004_040, "{} 和 {} 都用过优惠");
    /** 并进打过折的单，要并的人自己就能给这个折扣。比如"A7 有 8 折 · 需相应权限"（第二个 {} 是"8 折""减 ¥20"这样的字） */
    ErrorCode ORDER_MERGE_DISCOUNT = new ErrorCode(1_100_004_041, "{} 有{} · 需相应权限");
    /** 并进用着预设优惠的单，要能动这条优惠的人来并。比如"A7 用着「熟客 9 折」 · 需相应权限" */
    ErrorCode ORDER_MERGE_PROMO_DENIED = new ErrorCode(1_100_004_042, "{} 用着「{}」 · 需相应权限");
    /** 出品时这一轮刚被并到别的单上 */
    ErrorCode BATCH_MOVED = new ErrorCode(1_100_004_043, "刚并了台，刷新后再点");
    /** 0.9.1 #25 单笔转单拦截已付款/已核券/邻桌赠酒轮次 */
    ErrorCode BATCH_TRANSFER_PAID = new ErrorCode(1_100_004_044, "已付款或已核券订单暂不支持单笔转单，请整桌转台或先退款");
    /** 0.9.1 #25 单笔转单后原桌已收款大于剩余应付 */
    ErrorCode BATCH_TRANSFER_OVERPAID = new ErrorCode(1_100_004_045, "原桌已收款大于转单后剩余应付，请先处理退款再转单");
    /** 1.0.2 #6 没收定金离桌单不可复台 */
    ErrorCode REOPEN_FORFEIT_FORBIDDEN = new ErrorCode(1_100_004_046, "预订没收定金单不能复台");
    /** 1.4.0 Slice 1 (#8 Helium P2-1) 单行/整单金额上限守卫，严防大数量乘法 int 溢出 */
    ErrorCode ORDER_AMOUNT_OVERFLOW = new ErrorCode(1_100_004_047, "单行或整单金额超过系统上限（1000 万元），请核对数量与单价");

    // ========== 结账 1-100-005-000 ==========
    ErrorCode PAY_DISCOUNT_LOCKED = new ErrorCode(1_100_005_000, "已经收过钱，优惠不能再改");
    ErrorCode PAY_DISCOUNT_INVALID = new ErrorCode(1_100_005_001, "优惠填得不对：{}");
    ErrorCode PAY_NOTHING_TO_PAY = new ErrorCode(1_100_005_002, "这张单没有要收的钱");
    ErrorCode PAY_AMOUNT_TOO_MUCH = new ErrorCode(1_100_005_003, "收多了，只差 {} 元");
    ErrorCode PAY_METHOD_INVALID = new ErrorCode(1_100_005_004, "没有这种收款方式");
    ErrorCode PAY_HAS_PENDING = new ErrorCode(1_100_005_005, "有一笔扫码在等客人支付，先等它完成或取消");
    ErrorCode PAYMENT_NOT_EXISTS = new ErrorCode(1_100_005_006, "这笔收款不存在");
    ErrorCode PAYMENT_NOT_PENDING = new ErrorCode(1_100_005_007, "这笔收款不是等待支付的状态");
    ErrorCode PAY_FAKE_DISABLED = new ErrorCode(1_100_005_008, "这里不能模拟支付");
    ErrorCode PAY_NOT_SETTLED = new ErrorCode(1_100_005_009, "还差 {} 元没收");
    ErrorCode PAY_OVERPAID = new ErrorCode(1_100_005_010, "多收了 {} 元，先退款");
    // 0.6.7：只有开台例送、没点酒没收钱的单不能结成一张 0 元的正式单
    ErrorCode PAY_SETTLE_ONLY_OPEN_GIFT = new ErrorCode(1_100_005_060, "这张单还没点酒，不用结账：直接撤台");
    /**
     * 手动改折扣要替换单上的预设优惠，先确认（整改 D）。商家端认这个编号，把按钮变成"确认换"，再点带 confirmReplace。
     * 比如"替换「满 300 减 30」 · 应收 ¥290"
     */
    ErrorCode PAY_REPLACES_PROMO = new ErrorCode(1_100_005_040, "替换「{}」 · 应收 ¥{}");
    /** 别人给的折扣，只有他本人、店主、"最多优惠到几折"不高于他的人能改。{} 是给的人，比如"店长给的折扣" */
    ErrorCode PAY_DISCOUNT_NOT_YOURS = new ErrorCode(1_100_005_041, "{}给的折扣");

    // ========== 退单、赠送、退款 1-100-006-000 ==========
    ErrorCode ADJUST_ITEM_NOT_EXISTS = new ErrorCode(1_100_006_000, "这样酒不在这张单上");
    ErrorCode ADJUST_QUANTITY_INVALID = new ErrorCode(1_100_006_001, "数量不对，最多 {} 份");
    ErrorCode ADJUST_OVERPAID = new ErrorCode(1_100_006_002, "已经收了 {} 元，改完之后应收只有 {} 元。先把多收的钱退掉");
    ErrorCode REFUND_ORDER_INVALID = new ErrorCode(1_100_006_003, "这张单不能退款");
    ErrorCode REFUND_PAYMENT_NOT_RECEIVED = new ErrorCode(1_100_006_004, "这笔钱没有收到，不用退");
    ErrorCode REFUND_AMOUNT_INVALID = new ErrorCode(1_100_006_005, "这笔最多能退 {} 元");
    ErrorCode REFUND_CHANNEL_NOT_READY = new ErrorCode(1_100_006_006, "扫码收的钱，要等接通支付通道之后才能退");
    // 整改 D：退单选退送的那几份；结清后的退款勾杯
    /** 退单选了"赠送"，份数比送出去的多。{} 是还能退的赠送份数 */
    ErrorCode ADJUST_GIFT_PART_INVALID = new ErrorCode(1_100_006_040, "赠送的只有 {} 份");
    /** 勾的酒不在那次结清里、不是单点的酒、杯数不对、重复了 */
    ErrorCode REFUND_ITEMS_INVALID = new ErrorCode(1_100_006_041, "选的酒不对，刷新后再试");
    /** 退款金额比勾的这几杯一共值的多。比如"这几杯最多退 ¥61.20" */
    ErrorCode REFUND_ITEMS_TOO_MUCH = new ErrorCode(1_100_006_042, "这几杯最多退 ¥{}");
    /** 没结清（含反结账中）的退款是"收错了改回来"，不扣业绩、不分杯 */
    ErrorCode REFUND_ITEMS_NOT_SETTLED = new ErrorCode(1_100_006_043, "结清前退款不分杯");

    // ========== 岗位、权限、员工 1-100-007-000 ==========
    // 只写短语（06 第 1.7 节）。2026-11-30 整改 B 去掉了后半句"要用的话，请店主在员工页里开通"：开了后台管理的店长也能给人开权限了
    ErrorCode PERM_DENIED = new ErrorCode(1_100_007_000, "你的岗位不能{}");
    ErrorCode PERM_DISCOUNT_FLOOR = new ErrorCode(1_100_007_001, "你的岗位最多只能优惠到 {} 折");
    ErrorCode POSITION_NOT_EXISTS = new ErrorCode(1_100_007_002, "岗位不存在");
    ErrorCode POSITION_NAME_DUPLICATE = new ErrorCode(1_100_007_003, "已经有同名的岗位");
    ErrorCode POSITION_HAS_STAFF = new ErrorCode(1_100_007_004, "还有员工在这个岗位上，先把他们换到别的岗位");
    ErrorCode POSITION_FLOOR_INVALID = new ErrorCode(1_100_007_005, "优惠最低到几折，只能填 1 折到不能优惠之间");
    ErrorCode STAFF_NOT_EXISTS = new ErrorCode(1_100_007_006, "这个员工不存在");
    ErrorCode STAFF_USERNAME_TAKEN = new ErrorCode(1_100_007_007, "这个账号名已经有人用了，换一个");
    ErrorCode STAFF_MOBILE_TAKEN = new ErrorCode(1_100_007_008, "这个手机号已经有人用了");
    ErrorCode STAFF_IS_OWNER = new ErrorCode(1_100_007_009, "店主的账号不能在这里改岗位、停用");
    ErrorCode STAFF_IS_SELF = new ErrorCode(1_100_007_010, "不能停用自己");
    // 整改 B 用 1_100_007_011 到 1_100_007_049（跟优惠、商品有关的也放这一段，免得跟别的整改撞号）
    ErrorCode PERM_GRANT_SWITCH = new ErrorCode(1_100_007_011, "你自己没有「{}」，不能给别人开");
    ErrorCode PERM_GRANT_FLOOR = new ErrorCode(1_100_007_012, "你自己最多优惠到 {} 折，给别人的不能更低");
    ErrorCode PERM_GRANT_GIFT_CAP = new ErrorCode(1_100_007_013, "你自己每班最多送 {} 元，给别人的不能更多");
    ErrorCode POSITION_IS_MINE = new ErrorCode(1_100_007_014, "不能改自己所在岗位的权限");
    ErrorCode POSITION_ABOVE_ME = new ErrorCode(1_100_007_015, "这个岗位的权限比你大，只有店主能改");
    ErrorCode STAFF_ABOVE_ME = new ErrorCode(1_100_007_016, "这个员工所在岗位的权限比你大，只有店主能改");
    ErrorCode STAFF_SELF_EDIT = new ErrorCode(1_100_007_017, "自己的资料请店主改，密码在「我的」里改");
    ErrorCode STAFF_QUOTA_FULL = new ErrorCode(1_100_007_018, "在职账号已满 {} 个");
    ErrorCode GIFT_CAP_INVALID = new ErrorCode(1_100_007_019, "每班赠送额度 0.01 到 100000 元");
    ErrorCode GIFT_CAP_EXCEEDED = new ErrorCode(1_100_007_020, "超出本班赠送额度，可赠 {} 元");
    ErrorCode PROMO_BEYOND_FLOOR = new ErrorCode(1_100_007_021, "你最多优惠到 {} 折，建的优惠不能更低");
    ErrorCode PROMO_GIFT_DENIED = new ErrorCode(1_100_007_022, "送酒的优惠，要岗位能赠送而且每班不限额才能建");
    ErrorCode PROMO_ABOVE_ME = new ErrorCode(1_100_007_023, "这条优惠超出了你的权限，只有店主能改");
    ErrorCode PROMO_POSITION_DENIED = new ErrorCode(1_100_007_024, "你的岗位不能用这条优惠");
    ErrorCode PROMO_POSITION_INVALID = new ErrorCode(1_100_007_025, "有的岗位已经不在了，刷新后再试");
    ErrorCode PLATFORM_VIEW_ONLY = new ErrorCode(1_100_007_026, "平台进店只能看，不能改");
    ErrorCode PRODUCT_OFF_SHELF = new ErrorCode(1_100_007_027, "已下架的酒不能沽清");
    ErrorCode PASSWORD_OLD_WRONG = new ErrorCode(1_100_007_028, "原密码不对");
    ErrorCode PASSWORD_SAME = new ErrorCode(1_100_007_029, "新密码不能跟原来的一样");
    ErrorCode ACCOUNT_IMPORT_OFF = new ErrorCode(1_100_007_030, "不支持批量导入账号");
    ErrorCode PLATFORM_VISIT_SHOP_ONLY = new ErrorCode(1_100_007_031, "平台进店只能看店铺后台");
    // 收尾时补的：关掉底座里我们用不到、又不用登录就能调的口子（BarBaseApiGuard），和只该平台用的底座接口（BarPlatformApiGuard）
    /** 底座的自助注册（/system/auth/register）：员工账号由店主、管后台的人在员工页里建 */
    ErrorCode ACCOUNT_REGISTER_OFF = new ErrorCode(1_100_007_032, "不支持自己注册账号");
    /** 底座的短信登录、发短信验证码、短信找回密码 */
    ErrorCode SMS_AUTH_OFF = new ErrorCode(1_100_007_033, "不支持短信登录和短信找回密码");
    /** 店铺、套餐、菜单、系统参数、文件存储这些全平台共用的底座接口，店里的账号一律不能调 */
    ErrorCode PLATFORM_API_ONLY = new ErrorCode(1_100_007_034, "只有平台能用");
    // 0.6.6 重置员工的临时密码
    ErrorCode STAFF_RESET_OWNER = new ErrorCode(1_100_007_035, "店主的密码不能在这里重置，请店主自己在「我的」里改");
    // 1.3.1 安全热修（Opus P1-1）：后端硬拦截未完成首次改密的会话访问业务接口
    ErrorCode PASSWORD_MUST_CHANGE = new ErrorCode(1_100_007_036, "首次登录请先修改密码");

    // ========== 交班 1-100-008-000 ==========
    ErrorCode SHIFT_ALREADY_OPEN = new ErrorCode(1_100_008_000, "已经开班了");
    ErrorCode SHIFT_NOT_OPEN = new ErrorCode(1_100_008_001, "现在没有进行中的班");
    ErrorCode SHIFT_NOT_EXISTS = new ErrorCode(1_100_008_002, "这一班不存在");
    ErrorCode SHIFT_EXPENSE_NOT_EXISTS = new ErrorCode(1_100_008_003, "这笔现金支出不存在");
    ErrorCode SHIFT_EXPENSE_NOT_YOURS = new ErrorCode(1_100_008_004, "只能删自己记的");
    ErrorCode SHIFT_EXPENSE_REMOVED = new ErrorCode(1_100_008_005, "这笔已经删过了");
    ErrorCode SHIFT_FLOAT_OWNER_ONLY = new ErrorCode(1_100_008_006, "开班以后备用金只有店主能改");
    ErrorCode SHIFT_CHANGED = new ErrorCode(1_100_008_007, "这一班已经交了，刷新后再看");
    ErrorCode SHIFT_NOT_CLOSED = new ErrorCode(1_100_008_008, "这一班还没交");
    ErrorCode SHIFT_BUSY = new ErrorCode(1_100_008_009, "正在交班，再点一次");
    // 2026-12-10 起不再用（验收不卡开班了）。码留着占位，别拿去给别的错误用
    ErrorCode SHIFT_WAIT_ACCEPT = new ErrorCode(1_100_008_020, "上一班的交班单等老板验收，验收后才能开下一班");
    ErrorCode SHIFT_NOT_PENDING = new ErrorCode(1_100_008_021, "这一班不用验收，或者已经验收过了");
    // 1.4.0 Slice 6（#22/#23 收银日结与未完成项阻断闭环）
    ErrorCode EOD_BLOCKED = new ErrorCode(1_100_008_030, "还有未完成项，暂不能收银日结：{}");
    ErrorCode EOD_CASH_REQUIRED = new ErrorCode(1_100_008_031, "当前有进行中的班次，请先清点钱箱录入实点现金");
    // 1.5.0 Slice 4（#11/#12 日结推进营业日与一键补日结）
    ErrorCode EOD_ALREADY_ADVANCED = new ErrorCode(1_100_008_032, "当前营业日（{}）已超前于自然营业日（{}），次日 06:00 前请走普通盲盘交班，不可提前再做日结");
    ErrorCode EOD_CATCHUP_DATE_INVALID = new ErrorCode(1_100_008_033, "{}");

    // ========== 模块 1-100-009-000 ==========
    ErrorCode MODULE_OFF = new ErrorCode(1_100_009_000, "这家店还没开通{}");
    ErrorCode MODULE_UNKNOWN = new ErrorCode(1_100_009_001, "没有这个模块");

    // ========== 存酒 1-100-011-000 ==========
    ErrorCode WINE_NOT_EXISTS = new ErrorCode(1_100_011_000, "这瓶存酒不存在");
    ErrorCode WINE_NOT_STORED = new ErrorCode(1_100_011_001, "这瓶酒已经取完或作废了");
    ErrorCode WINE_REMAIN_INVALID = new ErrorCode(1_100_011_002, "剩多少填得不对");
    ErrorCode WINE_TAKE_INVALID = new ErrorCode(1_100_011_003, "取完之后剩的要比现在少");
    ErrorCode WINE_COUNT_INVALID = new ErrorCode(1_100_011_004, "开过的酒一次存一瓶；没开封的一次最多存 99 瓶");
    // 整改 E：在存酒原有的号段里往后排（005 起）。编辑碰上取完、作废的沿用 WINE_NOT_STORED，余量填错沿用 WINE_REMAIN_INVALID
    /** 过期的谁都取不了（包括店主），要店主先延期。{} 是过期几天 */
    ErrorCode WINE_EXPIRED = new ErrorCode(1_100_011_005, "已过期 {} 天，请店主先延期");
    /** 取酒报的手机号跟这一瓶的对不上。{} 是还能试几次 */
    ErrorCode WINE_PHONE_WRONG = new ErrorCode(1_100_011_006, "手机号不对，还能试 {} 次");
    /** 同一瓶连着报错 5 次，店员取不了（店主报对了照样能取） */
    ErrorCode WINE_PHONE_LOCKED = new ErrorCode(1_100_011_007, "手机号连着错了 5 次，请店主来取");
    /** 在单上存酒：单子撤台、并走了，或者不是这家店的 */
    ErrorCode WINE_ORDER_INVALID = new ErrorCode(1_100_011_008, "这张单不能存酒");
    ErrorCode WINE_ORDER_PRODUCT_INVALID = new ErrorCode(1_100_011_009, "这张单上没有这款酒");
    /** 同一张单同一款酒，存进去的瓶数（作废的不算）不能超过单上的份数。{} 是还能存几瓶 */
    ErrorCode WINE_ORDER_EXCEEDED = new ErrorCode(1_100_011_010, "这款酒最多还能存 {} 瓶");
    ErrorCode WINE_CUSTOMER_INVALID = new ErrorCode(1_100_011_011, "只能沿用同一张单上的客人");
    ErrorCode WINE_UNDO_INVALID = new ErrorCode(1_100_011_012, "只能撤销最近一次取酒");
    ErrorCode WINE_HISTORY_PHONE_INVALID = new ErrorCode(1_100_011_013, "查历史要填完整的 11 位手机号");
    ErrorCode WINE_DAYS_INVALID = new ErrorCode(1_100_011_014, "默认存放天数只能选 30、60、90 或 180 天");
    /** 一张照片只对一瓶 */
    ErrorCode WINE_PHOTO_ONE_BOTTLE = new ErrorCode(1_100_011_015, "一次存好几瓶时不能挂照片");
    // 照片（BarPhotoService，核心）：现在只有存酒用，先放在存酒的号段里；以后别的模块也用照片，再挪到自己的号段
    /** 按文件内容认出来不是 JPG、PNG、WEBP（HEIC、SVG、HTML 一律拒） */
    ErrorCode PHOTO_TYPE_INVALID = new ErrorCode(1_100_011_016, "照片只能是 JPG、PNG 或 WEBP");
    ErrorCode PHOTO_TOO_BIG = new ErrorCode(1_100_011_017, "照片太大了，最多 4 MB");
    /** 挂照片时查不到（编号不对、别家店的、已经挂在别的记录上） */
    ErrorCode PHOTO_NOT_EXISTS = new ErrorCode(1_100_011_018, "照片没传上，请重拍");
    // 整改 E 核对以后补的（019 起）
    /** 撤销上次取酒：店主看着的那一次取酒（带着它的编号）已经不是最近一次了，这期间又有人取过 */
    ErrorCode WINE_UNDO_STALE = new ErrorCode(1_100_011_019, "这瓶刚有人取过，刷新后再看");
    /** 编辑改余量：打开编辑时看到的余量跟现在的对不上（这期间有人取过、撤销过），照旧画面改会把那一下盖掉 */
    ErrorCode WINE_EDIT_STALE = new ErrorCode(1_100_011_020, "余量刚变过，刷新后再改");
    /** 一个人最近一天里传了、没挂到记录上的照片太多了（防有人拿来当图床、把数据库塞满） */
    ErrorCode PHOTO_TOO_MANY = new ErrorCode(1_100_011_021, "没存的照片太多了，明天再拍");
    /** 延期：店主看着的到期日跟现在的对不上（刚延过：回包丢了再点、或者另一台手机上延过），不再延一次 */
    ErrorCode WINE_EXTEND_STALE = new ErrorCode(1_100_011_022, "到期日刚变过，刷新后再看");
    // 收尾时补的（023 起）：在单上存了酒以后，同一张单上再退这款酒（退单问存酒，见 BarVoidCheckHook）
    /**
     * 退完单上的份数比存起来的瓶数少，多出来的还存着。{} 是酒名（带规格）、客人（"王先生 · 尾号 6621"）、
     * 作废那一步：能作废存酒的人（现在只有店主）是"先在存酒里作废"，别的人是"请店主在存酒里作废后"（BarWineService.voidStep）
     */
    ErrorCode WINE_VOID_STORED = new ErrorCode(1_100_011_023, "{} 存着酒（{}），{}再退单");
    /** 同上，但要让出来的瓶里有已经取走的（取完的作废不了）。{} 是酒名（带规格）。只给退单用；退款、退券取走了的见 027、028 */
    ErrorCode WINE_VOID_TAKEN = new ErrorCode(1_100_011_024, "{} 存的酒已经取走了，退不了这么多");
    // 收尾后补的（025 起）：存了酒以后，已结清的单上按杯退满存着那瓶的钱、退套餐券退到存着的那一杯（退款问存酒，见 BarVoidCheckHook.beforeRefund）
    /**
     * 按杯退完，单上的份数比存起来的瓶数少，多出来的还存着。{} 是酒名（带规格）、客人（"王先生 · 尾号 6621"）、作废那一步（同 023）。
     * 只有把一杯的钱按杯退满才算拿掉（2026-12-02 用户照推荐定的）：少退一点（补偿）不拦，
     * 所以原来后半句"只退一部分选按比例"去掉了（按杯少退一点就能退，再叫人改选按比例是误导）
     */
    ErrorCode WINE_REFUND_STORED = new ErrorCode(1_100_011_025, "{} 存着酒（{}），{}再退款");
    /** 同上，退的是套餐券（券只能整张退，没有按比例）。{} 是套餐里的哪一杯（"威士忌套餐里的麦卡伦 12 年"）、客人、作废那一步 */
    ErrorCode WINE_COUPON_STORED = new ErrorCode(1_100_011_026, "{} 存着酒（{}），{}再退券");
    // 核对后补的（027 起）：退款、退券退到已经取走的那瓶（取完的作废不了），各用一个码，不跟退单共用 024
    /**
     * 按杯退满已经取走的那瓶的钱。{} 是酒名（带规格）。
     * 2026-12-02 起只有把一杯的钱按杯退满才算拿掉：少退一点（补偿）、少勾一杯都照常能退，所以跟退单（024）说同一句"退不了这么多"
     * （原来按杯退过一分钱就算拿掉，改金额没用，才写成"取走的那瓶不能按杯退；只退一部分选按比例"）。码照旧分开
     */
    ErrorCode WINE_REFUND_TAKEN = new ErrorCode(1_100_011_027, "{} 存的酒已经取走了，退不了这么多");
    /** 退套餐券退到已经取走的那一杯（一张券就是一份，金额也定死了）。{} 是"威士忌套餐里的麦卡伦 12 年" */
    ErrorCode WINE_COUPON_TAKEN = new ErrorCode(1_100_011_028, "{} 存的酒已经取走了，退不了券");
    // 整改简报以后（2026-12-01，用户定的小事 5）
    /** 在单上存酒只认营业日在最近 7 天以内的单（跟今日订单能往回翻的天数一样）。{} 是天数（BarOrderService.DAY_LOG_MAX_DAYS） */
    ErrorCode WINE_ORDER_TOO_OLD = new ErrorCode(1_100_011_029, "超过 {} 天的单，请从存酒页新增");
    ErrorCode WINE_AUDIT_NOT_PENDING = new ErrorCode(1_100_011_030, "这条存酒入库审核已处理过了，请刷新后再看");
    ErrorCode WINE_AUDIT_SELF_FORBIDDEN = new ErrorCode(1_100_011_031, "本人提交的存酒入库不能自审，请找店主或其他管理员审核");
    ErrorCode WINE_AUDIT_ORDER_REFUNDED = new ErrorCode(1_100_011_032, "关联订单已退款或已撤台，无法同意入柜，请点击驳回");

    // ========== 业绩和提成 1-100-012-000 ==========
    ErrorCode COMMISSION_RATE_INVALID = new ErrorCode(1_100_012_000, "提成比例填 0 到 50%，一次半个点");
    ErrorCode COMMISSION_PRODUCT_NOT_EXISTS = new ErrorCode(1_100_012_001, "有的酒款已经不在酒单上了，刷新后再试");
    ErrorCode COMMISSION_PRODUCT_DUPLICATE = new ErrorCode(1_100_012_002, "同一款酒只能设一次");
    ErrorCode COMMISSION_AMOUNT_INVALID = new ErrorCode(1_100_012_003, "每份提成填 0 到 10000 元之间");
    ErrorCode COMMISSION_TOO_MANY = new ErrorCode(1_100_012_004, "指定酒款最多 1000 款");
    ErrorCode PERF_RANGE_INVALID = new ErrorCode(1_100_012_005, "时间范围不对");
    /** 存过规则以后，再选"本月已结的单也算"（整改 D） */
    ErrorCode COMMISSION_BACKDATE_DENIED = new ErrorCode(1_100_012_040, "已设过规则，不能从 1 号算起");
    ErrorCode COMMISSION_RULE_NOT_INIT = new ErrorCode(1_100_012_041, "请先在提成规则里初始化全店规则");
    ErrorCode COMMISSION_OWNER_ONLY = new ErrorCode(1_100_012_042, "只有店主才能修改商品提成");
    ErrorCode COMMISSION_TIER_INVALID = new ErrorCode(1_100_012_043, "服务员阶梯提成规则不对：{}");

    // ========== 出品数量统计 1-100-013-000 ==========
    ErrorCode OUTPUT_RANGE_INVALID = new ErrorCode(1_100_013_000, "时间范围不对");
    /** 出品页翻到以后、翻到 5 年以前，或者日期、月份写得不对（整改 D） */
    ErrorCode OUTPUT_DATE_INVALID = new ErrorCode(1_100_013_040, "日期不对");

    // ========== 记账 1-100-014-000 ==========
    ErrorCode LEDGER_MONTH_INVALID = new ErrorCode(1_100_014_000, "月份不对");
    ErrorCode LEDGER_AMOUNT_INVALID = new ErrorCode(1_100_014_001, "金额填得不对");
    ErrorCode LEDGER_CATEGORY_INVALID = new ErrorCode(1_100_014_002, "类别不对");
    ErrorCode LEDGER_DATE_INVALID = new ErrorCode(1_100_014_003, "日期只能填今天或之前两个月以内的");
    ErrorCode LEDGER_EXPENSE_NOT_EXISTS = new ErrorCode(1_100_014_004, "这笔开销不存在");
    ErrorCode LEDGER_EXPENSE_NOT_YOURS = new ErrorCode(1_100_014_005, "只能删自己今天记的；别的请店主来删");
    ErrorCode LEDGER_FEE_INVALID = new ErrorCode(1_100_014_006, "费率填 0 到 10% 之间");
    // 整改 E：在记账原有的号段里往后排（007 起）
    /** 开始用（第一笔收款那天的营业日所在的月）之前的月份，固定开销不摊、也不让填。{} 是开始那天，比如"11月15日" */
    ErrorCode LEDGER_MONTH_BEFORE_START = new ErrorCode(1_100_014_007, "{}之前还没开始用，不用填");
    /** 删掉的零散开销不真删、划线留痕；删过的再删 */
    ErrorCode LEDGER_EXPENSE_REMOVED = new ErrorCode(1_100_014_008, "这笔已经删过了");

    // ========== 预设优惠 1-100-015-000 ==========
    ErrorCode PROMO_NOT_EXISTS = new ErrorCode(1_100_015_000, "这条优惠不存在");
    ErrorCode PROMO_INVALID = new ErrorCode(1_100_015_001, "{}");
    ErrorCode PROMO_NAME_DUPLICATE = new ErrorCode(1_100_015_002, "已经有同名的优惠");
    ErrorCode PROMO_TOO_MANY = new ErrorCode(1_100_015_003, "优惠最多建 30 条");
    ErrorCode PROMO_DISABLED = new ErrorCode(1_100_015_004, "这条优惠已经停用了");
    /** 整改 D 起不再用（时段看每一轮的下单时间，结账时随时能点），留着不删 */
    ErrorCode PROMO_OUT_OF_TIME = new ErrorCode(1_100_015_005, "这条优惠现在不在能用的时段：{}");
    /** 不够条件的具体一句，比如"还差 ¥26 才满 300""没有 19:00–21:00 点的招牌" */
    ErrorCode PROMO_NOT_QUALIFIED = new ErrorCode(1_100_015_006, "{}");
    /** 送酒和打折满减互斥时（整改 D 压成短语，跟结账页优惠按钮下面的提示一样）。比如"已用「熟客 9 折」" */
    ErrorCode PROMO_ONE_PER_ORDER = new ErrorCode(1_100_015_007, "已用「{}」");
    // 整改 D
    /**
     * 用预设优惠要替换单上的手动折扣，先确认。商家端认这个编号，把按钮变成"确认换"，再点带 confirmReplace。
     * 比如"替换店长的 8 折 · 应收 ¥122.40"（第一个 {} 是给的人，第二个是"8 折""减 ¥20"这样的字）
     */
    ErrorCode PROMO_REPLACES_MANUAL = new ErrorCode(1_100_015_040, "替换{}的{} · 应收 ¥{}");
    /** 别人用的预设优惠，只有店主、点"用"的人、岗位能用这一条的人能取消、换掉。{} 是用的人，比如"小周用的优惠 · 需相应权限" */
    ErrorCode PROMO_REMOVE_DENIED = new ErrorCode(1_100_015_041, "{}用的优惠 · 需相应权限");
    /** 改优惠时选的分类和酒款在酒单上都删了，去掉以后一个不剩（不会悄悄变成整单打折） */
    ErrorCode PROMO_SCOPE_EMPTY = new ErrorCode(1_100_015_042, "选的分类和酒款都已删除");
    /** 送酒的优惠，要送的那款酒在酒单上删了 */
    ErrorCode PROMO_GIFT_PRODUCT_GONE = new ErrorCode(1_100_015_043, "要送的酒已删除");

    // ========== 每日经营小结 1-100-016-000 ==========
    ErrorCode DIGEST_DATE_INVALID = new ErrorCode(1_100_016_000, "只能看今天和之前 60 天以内的小结");

    // ========== 登录 1-100-010-000 ==========
    ErrorCode ACCOUNT_IN_MULTIPLE_SHOPS = new ErrorCode(1_100_010_000, "这个账号在不止一家店里有，请再填上店铺名");

    // ========== 通用、门店设置 1-100-017-000 ==========
    ErrorCode OWNER_ONLY = new ErrorCode(1_100_017_000, "只有店主能{}");
    ErrorCode REQUEST_ID_REUSED = new ErrorCode(1_100_017_001, "操作编号重复了，刷新后再试");
    ErrorCode SHOP_FLOAT_INVALID = new ErrorCode(1_100_017_002, "固定备用金填 0 到 10 万元");

    // ========== 团购项目、团购券 1-100-030-000（整改 C，号段跟建表脚本 030–039 对应） ==========
    // 团购项目
    ErrorCode GROUPON_NOT_EXISTS = new ErrorCode(1_100_030_000, "这个团购项目不存在");
    /** 填写检查的具体一句，比如"团购价要大于 0""券面不能比售价低""麦卡伦 12 年 没有这个规格：整瓶" */
    ErrorCode GROUPON_INVALID = new ErrorCode(1_100_030_001, "{}");
    /** {} 是平台，比如"美团上已经有同名的团购项目" */
    ErrorCode GROUPON_NAME_DUPLICATE = new ErrorCode(1_100_030_002, "{}上已经有同名的团购项目");
    ErrorCode GROUPON_TOO_MANY = new ErrorCode(1_100_030_003, "团购项目最多建 100 个");
    ErrorCode GROUPON_DISABLED = new ErrorCode(1_100_030_004, "{} 已经停用了");
    ErrorCode GROUPON_PRODUCT_GONE = new ErrorCode(1_100_030_005, "套餐里的 {} 已经不在酒单上了，先在后台改套餐");
    /** 任选挑得不对的具体一句，比如"任选还差 1 杯""古典不在这一组里" */
    ErrorCode GROUPON_PICK_INVALID = new ErrorCode(1_100_030_006, "{}");
    ErrorCode GROUPON_PRODUCT_IN_USE = new ErrorCode(1_100_030_007, "{} 在团购套餐「{}」里，先从套餐里去掉再删");
    ErrorCode GROUPON_SPEC_GONE = new ErrorCode(1_100_030_008, "套餐里 {} 的规格「{}」已经没有了，先在后台改套餐");
    // 单上的套餐
    ErrorCode GROUPON_ITEM_LOCKED = new ErrorCode(1_100_030_010, "套餐里的酒跟着套餐退，点套餐那一行");
    ErrorCode GROUPON_NO_GIFT = new ErrorCode(1_100_030_011, "团购套餐不能赠送");
    ErrorCode GROUPON_VOID_RECORDED = new ErrorCode(1_100_030_012, "这份套餐已经收了团购券，先退券再退单");
    ErrorCode GROUPON_NO_DISCOUNT = new ErrorCode(1_100_030_013, "团购套餐不参加打折和减免");
    // 收券、退券
    /** 收款接口不收团购券。结账页那个按钮 2026-12-01 起叫"团购券"（原来叫"团购核销"：系统只记下券、不去平台核销，怕新店员以为验过了） */
    ErrorCode GROUPON_USE_PANEL = new ErrorCode(1_100_030_020, "请点「团购券」来记");
    ErrorCode GROUPON_SET_FULL = new ErrorCode(1_100_030_021, "这份套餐最多还能收 {} 张券");
    ErrorCode GROUPON_SET_OVER = new ErrorCode(1_100_030_022, "还差 {} 元，记不下 {} 张套餐券；先把单点多收的钱退掉");
    ErrorCode GROUPON_SET_PENDING = new ErrorCode(1_100_030_023, "{} 还没收券");
    ErrorCode GROUPON_PAY_OVER_NORMAL = new ErrorCode(1_100_030_024, "最多收 {} 元，{} 还没收券");
    /**
     * 代金券一张都放不下：假设单上已有的代金券都缩回售价，单点部分还能收的也比一张的售价少（见 BarPayService.planVoucher）。
     * 第一个 {} 单上有套餐时是"单点"，没有是空："还差 50 元，不够用 1 张（售价 58 元）；要记就用手填"
     */
    ErrorCode GROUPON_VOUCHER_SHORT = new ErrorCode(1_100_030_025, "{}还差 {} 元，不够用 {} 张（售价 {} 元）；要记就用手填");
    ErrorCode GROUPON_VOUCHER_UNCOVERED = new ErrorCode(1_100_030_026, "代金券收了 {} 元，改完单点只有 {} 元，先退券");
    ErrorCode GROUPON_NORMAL_OVERPAID = new ErrorCode(1_100_030_027, "单点已经收了 {} 元，改完只有 {} 元。先把多收的钱退掉");
    /** 比如"这张券 …789012 在 11-29 A3 收过" */
    ErrorCode GROUPON_CODE_USED = new ErrorCode(1_100_030_028, "这张券 {} 在 {} 收过");
    ErrorCode GROUPON_CODE_DUP = new ErrorCode(1_100_030_029, "同一张券码填了两次：{}");
    ErrorCode GROUPON_REFUND_WHOLE = new ErrorCode(1_100_030_030, "团购券只能整张退：{} 元");
    /** 代金券放得下几张、放不下这么多张（结账页的张数已经封了顶，一般碰不到）。比如"58 代 100 最多还能收 1 张" */
    ErrorCode GROUPON_VOUCHER_FEW = new ErrorCode(1_100_030_031, "{} 最多还能收 {} 张");
    // 提成规则里的团购套餐。具体一句，比如"同一个套餐只能设一次""每份提成填 0 到 10000 元""团购套餐最多 100 个"
    ErrorCode COMMISSION_GROUPON_INVALID = new ErrorCode(1_100_030_040, "{}");

    // ========== 6.2 订单里原位处理 1_100_031_xxx ==========
    ErrorCode INPLACE_NOT_SETTLED = new ErrorCode(1_100_031_001, "这张单还没结清，在结账页处理");
    ErrorCode INPLACE_METHOD_INVALID = new ErrorCode(1_100_031_002, "只能在现金、微信、支付宝之间改");
    ErrorCode INPLACE_METHOD_SAME = new ErrorCode(1_100_031_003, "已经是这种收款方式了");
    ErrorCode INPLACE_METHOD_REFUNDED = new ErrorCode(1_100_031_004, "这一笔退过款，不能改收款方式");
    ErrorCode INPLACE_METHOD_CHANNEL = new ErrorCode(1_100_031_005, "扫码收的钱走的是支付通道，不能改收款方式");
    ErrorCode INPLACE_METHOD_SHIFT = new ErrorCode(1_100_031_006, "这一笔所在的班已经交班，不能改收款方式");
    ErrorCode INPLACE_NOTHING_TO_REFUND = new ErrorCode(1_100_031_007, "这张单已经全部退掉了");

    // ========== 6.2 桌上的事 1_100_032_xxx ==========
    ErrorCode ORDER_STAFF_INVALID = new ErrorCode(1_100_032_001, "负责员工不在这家店里");
    ErrorCode ORDER_TAIL_INVALID = new ErrorCode(1_100_032_002, "手机尾号是 4 位数字");
    ErrorCode ITEM_NOT_HELD = new ErrorCode(1_100_032_003, "这一样没有挂起");
    ErrorCode ITEM_GONE = new ErrorCode(1_100_032_004, "这一样已经退掉了");
    ErrorCode ORDER_ALREADY_CLAIMED = new ErrorCode(1_100_032_005, "这张桌已归属同事，换负责人请找店主或店长");

    // ========== 6.2 签单挂账 1_100_033_xxx ==========
    ErrorCode CREDIT_SIGNER_EMPTY = new ErrorCode(1_100_033_001, "请选谁签的单");
    ErrorCode CREDIT_NOTHING = new ErrorCode(1_100_033_002, "这张单没有要签的钱");
    ErrorCode CREDIT_SET_FIRST = new ErrorCode(1_100_033_003, "团购套餐不能签单，先核销团购券");
    ErrorCode CREDIT_NOT_EXISTS = new ErrorCode(1_100_033_004, "这笔签单不存在");
    ErrorCode CREDIT_NOT_UNPAID = new ErrorCode(1_100_033_005, "这笔签单已经回款或者作废了");
    ErrorCode CREDIT_BLOCKS_REOPEN = new ErrorCode(1_100_033_006, "这张单有签单还没回款，不能反结账");
    ErrorCode CREDIT_SIGN_DISABLED = new ErrorCode(1_100_033_007, "你尚未开通挂账签单权限，请联系店主在员工设置中开启");
    ErrorCode CREDIT_SIGN_CAP_EXCEEDED = new ErrorCode(1_100_033_008, "超出个人挂账签单额度，当前可用剩余 {} 元");

    // ========== 6.2 按品分账 1_100_034_xxx ==========
    ErrorCode SPLIT_ITEMS_EMPTY = new ErrorCode(1_100_034_001, "请先勾选要分账结算的酒水");
    ErrorCode SPLIT_ITEMS_INVALID = new ErrorCode(1_100_034_002, "选的酒不对（退掉了、送掉了、付过了，或者是团购套餐），刷新后再试");
    ErrorCode SPLIT_NOTHING_DUE = new ErrorCode(1_100_034_003, "这几样酒已经不用再付钱了");
    ErrorCode SPLIT_ITEM_NOT_PAID = new ErrorCode(1_100_034_004, "这一行不是已经付掉的酒（或者已经退了），走普通退品");
    ErrorCode SPLIT_ITEM_USE_REFUND = new ErrorCode(1_100_034_005, "这一行已经付过钱了，请用「原路退款」来退");

    // ========== 6.2 联台 1_100_035_xxx ==========
    ErrorCode LINK_SELF = new ErrorCode(1_100_035_001, "不能跟自己联台");
    ErrorCode LINK_NOT_ON_TABLE = new ErrorCode(1_100_035_002, "两张桌都要在座才能联台");

    // ========== 6.2 低消 1_100_036_xxx ==========
    ErrorCode MIN_SPEND_INVALID = new ErrorCode(1_100_036_001, "低消填 0 到 100000 元");

    // ========== 6.2 搭台 1_100_037_xxx ==========
    ErrorCode SUB_BLOCKS = new ErrorCode(1_100_037_001, "这桌有搭台子单，先合并或结清子单再{}");
    ErrorCode SUB_TOO_MANY = new ErrorCode(1_100_037_002, "一张桌最多 6 张搭台子单");

    // ========== 6.2 客人端 1_100_038_xxx ==========
    ErrorCode GUEST_TABLE_INVALID = new ErrorCode(1_100_038_001, "桌码不对，请重新扫桌上的码");
    ErrorCode GUEST_CALL_TOO_MANY = new ErrorCode(1_100_038_002, "已经通知店员了，请稍等一下");
    ErrorCode GUEST_CALL_EMPTY = new ErrorCode(1_100_038_003, "请选要什么服务");
    ErrorCode GUEST_WINE_INVALID = new ErrorCode(1_100_038_004, "这瓶酒不在这一桌名下，请找店员");
    ErrorCode GUEST_PAY_NOT_READY = new ErrorCode(1_100_038_005, "扫码付款还没开通，请找店员点单");

    ErrorCode GUEST_GIFT_TARGET = new ErrorCode(1_100_038_006, "那一桌现在不在座，换一桌试试");
    ErrorCode GUEST_GIFT_ITEM = new ErrorCode(1_100_038_007, "这一行不是邻桌赠酒，或者已经处理过了");

    // ========== 6.2 预订锁台 1_100_039_xxx ==========
    ErrorCode RESERVE_NAME_EMPTY = new ErrorCode(1_100_039_001, "请填客人怎么称呼");
    ErrorCode RESERVE_TIME_INVALID = new ErrorCode(1_100_039_002, "到店时间填成 23:30 这样");
    ErrorCode RESERVE_DEPOSIT_INVALID = new ErrorCode(1_100_039_003, "定金填 0 到 100000 元");
    ErrorCode RESERVE_METHOD_INVALID = new ErrorCode(1_100_039_004, "定金只收微信或支付宝");
    ErrorCode RESERVE_TABLE_BUSY = new ErrorCode(1_100_039_005, "{} 现在有人或者已经锁了，不能再锁");
    ErrorCode RESERVE_NOT_LOCKED = new ErrorCode(1_100_039_006, "这个预订已经处理过了，刷新后再看");
    ErrorCode RESERVE_LOCKED = new ErrorCode(1_100_039_007, "{} 锁着（有预订），点这张桌处理预订");
    ErrorCode RESERVE_DATE_INVALID = new ErrorCode(1_100_039_008, "预订日期从今晚起，最远订到 90 天以后");
    ErrorCode RESERVE_DAY_TAKEN = new ErrorCode(1_100_039_009, "{} 这一天已经有一个预订了");
    /** 0.9.5 #5 预订手机号：11 位、4 位尾号、不填，三样都行 */
    ErrorCode RESERVE_PHONE_INVALID = new ErrorCode(1_100_039_010, "手机号请填 11 位或 4 位尾号，也可不填");
    ErrorCode RESERVE_FORFEIT_ZERO = new ErrorCode(1_100_039_011, "这个预订没有收定金，直接取消即可");

    // ========== 6.2 熟客小抄 1_100_040_xxx ==========
    ErrorCode CUSTOMER_TAIL_INVALID = new ErrorCode(1_100_040_001, "手机尾号填 4 位数字");
    ErrorCode CUSTOMER_NOTE_TOO_LONG = new ErrorCode(1_100_040_002, "称呼最多 32 个字，口味最多 60 个字");

    // ========== 0.6.0 会员储值 1_100_041_xxx ==========
    ErrorCode MEMBER_PHONE_INVALID = new ErrorCode(1_100_041_001, "手机号填 11 位");
    ErrorCode MEMBER_AMOUNT_INVALID = new ErrorCode(1_100_041_002, "充值金额不对：本金 1 元到 10 万元，赠送不超过 10 万元");
    ErrorCode MEMBER_METHOD_INVALID = new ErrorCode(1_100_041_003, "充值只收微信、支付宝或现金");
    ErrorCode MEMBER_CARD_NOT_EXISTS = new ErrorCode(1_100_041_004, "没有这张会员卡");
    ErrorCode MEMBER_CARD_OFF = new ErrorCode(1_100_041_005, "这张会员卡已停用");
    ErrorCode MEMBER_BALANCE_LOW = new ErrorCode(1_100_041_006, "卡里余额不够，还有 {} 元");
    ErrorCode MEMBER_TOPUP_NOT_EXISTS = new ErrorCode(1_100_041_007, "没有这笔充值");
    ErrorCode MEMBER_TOPUP_UNDONE = new ErrorCode(1_100_041_008, "这笔充值已经撤回过了");
    ErrorCode MEMBER_TOPUP_SPENT = new ErrorCode(1_100_041_009, "这笔充值的钱已经花掉一部分了，撤不回（卡里本金还有 {} 元、赠送 {} 元）");
    ErrorCode MEMBER_NAME_TOO_LONG = new ErrorCode(1_100_041_010, "称呼最多 32 个字");
    ErrorCode MEMBER_TABLE_INVALID = new ErrorCode(1_100_041_011, "桌号不对");
    // 0.6.6 充卡快捷档位
    ErrorCode MEMBER_PRESET_COUNT_INVALID = new ErrorCode(1_100_041_012, "充卡档位要 1 到 6 档");
    ErrorCode MEMBER_PRESET_AMOUNT_INVALID = new ErrorCode(1_100_041_013, "档位金额不对：本金 1 元到 10 万元，赠送不超过 10 万元");
    ErrorCode MEMBER_PRESET_DUPLICATE = new ErrorCode(1_100_041_014, "有两档本金一样，改掉一档");
    ErrorCode MEMBER_PRESET_TAG_TOO_LONG = new ErrorCode(1_100_041_015, "短标最多 6 个字");
    ErrorCode MEMBER_GIFT_EXCEED_CAP = new ErrorCode(1_100_041_016, "自定义赠送不能超过本金的 30%，更高赠送请店主操作或先设充卡档位");
    ErrorCode MEMBER_POLICY_EXCEEDED = new ErrorCode(1_100_041_017, "{}");
    ErrorCode MEMBER_PRICE_LOCKED = new ErrorCode(1_100_041_018, "{}");

    // ========== 0.6.0 存酒到期唤醒 1_100_042_xxx ==========
    ErrorCode WAKE_CHANNEL_INVALID = new ErrorCode(1_100_042_001, "联系方式不对");
    ErrorCode WAKE_GUEST_NOT_EXISTS = new ErrorCode(1_100_042_002, "这位客人现在没有快到期的存酒，刷新后再看");
    ErrorCode WAKE_SMS_OFF = new ErrorCode(1_100_042_003, "短信还没开通，先打电话或者复制话术发微信");
    ErrorCode WAKE_COOLDOWN = new ErrorCode(1_100_042_004, "{} 天之内给这位客人发过短信了，先别再发");
    ErrorCode WAKE_DAYS_INVALID = new ErrorCode(1_100_042_005, "续期只能选 7、15、30、60 天");
    ErrorCode WAKE_IDS_INVALID = new ErrorCode(1_100_042_006, "请选要续期的酒，一次最多 100 瓶");

    // ========== 0.6.0 呼吧台收现金 1_100_043_xxx ==========
    ErrorCode CASH_CALL_ORDER_INVALID = new ErrorCode(1_100_043_001, "这张单不在桌上或者已经结清了，刷新后再看");
    ErrorCode CASH_CALL_NOTHING = new ErrorCode(1_100_043_002, "这张单现在没有要收的钱");
    ErrorCode CASH_CALL_NOT_EXISTS = new ErrorCode(1_100_043_003, "没有这一条待收现金");
    ErrorCode CASH_CALL_DONE = new ErrorCode(1_100_043_004, "这一条已经处理过了，刷新后再看");
    ErrorCode CASH_CALL_AMOUNT_CHANGED = new ErrorCode(1_100_043_005, "这桌刚加了酒或改了价，现在应收 {} 元，请刷新重核");

    // ========== 0.6.7 常用签单人白名单 1_100_044_xxx ==========
    ErrorCode CREDIT_SIGNER_NAME_INVALID = new ErrorCode(1_100_044_001, "签单人的名字填 1 到 16 个字");
    ErrorCode CREDIT_SIGNER_DUPLICATE = new ErrorCode(1_100_044_002, "名单里已经有「{}」了");
    ErrorCode CREDIT_SIGNER_TOO_MANY = new ErrorCode(1_100_044_003, "常用签单人最多 50 个，先删掉不用的");
    ErrorCode CREDIT_SIGNER_NOT_EXISTS = new ErrorCode(1_100_044_004, "名单里没有这个人，刷新后再看");

    // ========== 0.6.7 开台例送 1_100_045_xxx ==========
    ErrorCode OPEN_GIFT_PRODUCT_EMPTY = new ErrorCode(1_100_045_001, "请选开台送哪款酒");
    ErrorCode OPEN_GIFT_PRODUCT_INVALID = new ErrorCode(1_100_045_002, "这款酒不在售（沽清、下架或者删了），换一款");
    ErrorCode OPEN_GIFT_QUANTITY_INVALID = new ErrorCode(1_100_045_003, "例送数量填 1 到 20");
    ErrorCode OPEN_GIFT_AREA_INVALID = new ErrorCode(1_100_045_004, "有的区域不存在了，刷新后重新选");

    // ========== 0.6.7 AI 经营副驾 1_100_046_xxx ==========
    ErrorCode AI_QUESTION_EMPTY = new ErrorCode(1_100_046_001, "请输入要问的问题（最多 100 个字）");

    // ========== 0.6.8 支付通道 1_100_047_xxx ==========
    ErrorCode PAY_CHANNEL_NOT_CONFIGURED = new ErrorCode(1_100_047_001, "真支付通道还没配置好：缺 {}");
    ErrorCode PAY_CHANNEL_NOT_READY = new ErrorCode(1_100_047_002, "真支付通道还没接上：等合作方接口文档");
    ErrorCode PAY_CHANNEL_UNKNOWN = new ErrorCode(1_100_047_003, "支付通道配置不对：BARPOS_PAY_CHANNEL 只能是 mock 或 real");
    ErrorCode PAY_CHANNEL_NOTIFY_OFF = new ErrorCode(1_100_047_004, "这个通道的到账通知入口没开");
    ErrorCode PAY_CHANNEL_SIGN_INVALID = new ErrorCode(1_100_047_005, "到账通知验签不过");
    ErrorCode PAY_CHANNEL_NOTIFY_INVALID = new ErrorCode(1_100_047_006, "到账通知的内容不对");
    ErrorCode PAY_CHANNEL_TXN_NOT_EXISTS = new ErrorCode(1_100_047_007, "这笔收款没有走支付通道");
    ErrorCode PAY_CHANNEL_AMOUNT_MISMATCH = new ErrorCode(1_100_047_008, "支付通道说的金额跟这笔收款对不上，没有入账");
    ErrorCode PAY_CHANNEL_CHANGED = new ErrorCode(1_100_047_009, "这笔是换通道之前出的码，取消后重新出码");
    ErrorCode PAY_CHANNEL_NOT_SCAN = new ErrorCode(1_100_047_010, "只有扫码收款走支付通道");
    ErrorCode PAY_CHANNEL_REFUND_OPEN = new ErrorCode(1_100_047_011, "这笔收款有一笔 {} 元的退款还没了结，先按这个金额再退一次");
    ErrorCode PAY_CHANNEL_REFUND_FAILED = new ErrorCode(1_100_047_012, "支付通道没退成：{}");
    ErrorCode PAY_CHANNEL_REFUND_UNKNOWN = new ErrorCode(1_100_047_013, "支付通道没回话，按同样的金额再退一次（不会多退）");
    ErrorCode PAY_CHANNEL_REFUND_RETRY = new ErrorCode(1_100_047_014, "这笔退款支付通道那边没办成，刷新后再退一次");
    // 0.6.9 先校后退、原位全退逐笔退、取消前先关单
    ErrorCode PAY_CHANNEL_IN_TX = new ErrorCode(1_100_047_015, "支付通道收的钱不能夹在别的操作中间退，请单独退这一笔");
    ErrorCode PAY_CHANNEL_REFUND_BUSY = new ErrorCode(1_100_047_016, "这笔退款正在办，过一会儿刷新看结果");
    ErrorCode PAY_CHANNEL_REFUND_REASON = new ErrorCode(1_100_047_017, "请写退款原因（最多 50 个字）");
    ErrorCode PAY_CHANNEL_REFUND_ALL_PARTIAL = new ErrorCode(1_100_047_018, "已退 {} 笔共 {} 元；{} 元那一笔没退成：{}。再点一次接着退，退过的不会重复退");
    ErrorCode PAY_CHANNEL_CANCEL_PAID = new ErrorCode(1_100_047_019, "客人已经付了，这一笔已入账，不能取消");
    ErrorCode PAY_CHANNEL_CLOSE_UNKNOWN = new ErrorCode(1_100_047_020, "支付通道没回话，这一笔先不取消，稍后再试");
    ErrorCode PAY_CHANNEL_CANCEL_PAID_STUCK = new ErrorCode(1_100_047_021, "客人已经付了，但这一笔入不了账，已记成待人工处理");

    // ========== 0.7.1 短信验证码（会员扣卡/取酒通用，体验期返回测试码，预留短信通道） 1_100_048_xxx ==========
    ErrorCode SMS_PHONE_INVALID = new ErrorCode(1_100_048_001, "请输入正确的 11 位手机号");
    ErrorCode SMS_CODE_INVALID = new ErrorCode(1_100_048_002, "验证码不正确或已过期，请重新获取");
    ErrorCode SMS_RATE_LIMITED = new ErrorCode(1_100_048_003, "验证码发送太频繁，请稍后再试");

    // ========== 0.7.2 退品审批 / 扫码核销 / 复台 1_100_049_xxx ==========
    ErrorCode VOID_APPROVAL_BLOCKS_PAY = new ErrorCode(1_100_049_001, "本桌有待审批退品（审），请先审核通过或驳回后再结账");
    ErrorCode VOID_REQ_NOT_EXISTS = new ErrorCode(1_100_049_002, "该退品审批单不存在或已处理");
    ErrorCode VOID_REQ_ALREADY_PENDING = new ErrorCode(1_100_049_003, "该商品已在待审批退品中，请等待审核");
    ErrorCode VOID_REQ_REASON_EMPTY = new ErrorCode(1_100_049_004, "请填写或选择退品原因");
    ErrorCode GROUPON_SCAN_NO_SET = new ErrorCode(1_100_049_005, "门店暂未配置可用的团购套餐，请先在后台添加");
    ErrorCode GROUPON_SCAN_CODE_INVALID = new ErrorCode(1_100_049_006, "请输入有效的团购核销码（4 到 32 位）");
    // ========== 0.7.3 #9 智能取酒（酒卡号 + 取酒号 / 短信验证码） ==========
    ErrorCode WINE_CARD_CODE_INVALID = new ErrorCode(1_100_049_007, "酒卡号或取酒号不正确，请核对后重试");
    ErrorCode WINE_SMART_TAKE_VERIFY_REQUIRED = new ErrorCode(1_100_049_008, "请用手机号+验证码，或酒卡号+取酒号核验取酒");
    ErrorCode WINE_CARD_LOCKED = new ErrorCode(1_100_049_009, "酒卡核验连续错误过多，请改用手机号+验证码或联系店主");
    ErrorCode GROUPON_SCAN_PICK_REQUIRED = new ErrorCode(1_100_049_010, "门店有多个团购套餐，请先选择要核销的套餐");
    // ========== 0.9.0 #4/#9 统一管理审批 & 已付款商品换品补差 ==========
    ErrorCode SWAP_ONLY_PAID_ITEM = new ErrorCode(1_100_049_011, "未付款商品请直接退品重新点单，换品审批仅针对已付款商品");
    ErrorCode SWAP_PRICE_TOO_LOW = new ErrorCode(1_100_049_012, "换购商品金额低于原商品，金额不足无法换品");
    ErrorCode SWAP_PRODUCT_INVALID = new ErrorCode(1_100_049_013, "换购目标商品不可用或已下架，请刷新重试");
    ErrorCode SWAP_ITEM_INVALID = new ErrorCode(1_100_049_014, "该商品暂不支持换品（团购套餐、赠品或已退品不可换）");
    ErrorCode SWAP_CANCEL_INVALID = new ErrorCode(1_100_049_015, "该商品不在待补差状态，无法取消换品");
    ErrorCode OVER_GIFT_EMPTY = new ErrorCode(1_100_049_016, "请选择要申请超额赠送的商品");
    ErrorCode SWAP_REFUND_USE_MANUAL = new ErrorCode(1_100_049_017, "换品商品请先走退品审批，再通过「去退款」按原支付渠道分笔退回");
    ErrorCode SWAP_CANCEL_HAS_PAY = new ErrorCode(1_100_049_018, "该换品已发生部分补差收款，请先退回已收补差后再取消换品");
    ErrorCode APPROVAL_SELF_DENIED = new ErrorCode(1_100_049_019, "超额赠送审批不可由申请人自审，请由店长或店主审核");
    ErrorCode SWAP_DIFF_PENDING_LOCKED = new ErrorCode(1_100_049_020, "该商品处于换品待补差状态，请先完成补差或点击「取消换品」");
    // ========== 0.9.2 #3/#4 会员充值赠送「系统商品券」 ==========
    ErrorCode MEMBER_COUPON_NOT_EXISTS = new ErrorCode(1_100_049_030, "商品券不存在或核销码无效");
    ErrorCode MEMBER_COUPON_USED = new ErrorCode(1_100_049_031, "该商品券已核销，不能重复使用");
    ErrorCode MEMBER_COUPON_EXPIRED = new ErrorCode(1_100_049_032, "该商品券已过期");
    ErrorCode MEMBER_COUPON_VOIDED = new ErrorCode(1_100_049_033, "该商品券已作废");
    ErrorCode MEMBER_TOPUP_COUPON_USED = new ErrorCode(1_100_049_034, "该笔充值赠送的商品券已有 {} 张已核销，请先对对应商品退品后再撤销充值");
    // ========== 0.9.3 计提引擎、待收现金带金额 / 按品 ==========
    ErrorCode PAY_COMMISSION_INVALID = new ErrorCode(1_100_050_001, "支付方式计提开关不对，六项都要是开或关");
    ErrorCode CASH_CALL_SCAN_PENDING = new ErrorCode(1_100_050_002, "这张单还有扫码没到账，扫码付完后再推剩下的现金");
    ErrorCode CASH_CALL_AMOUNT_INVALID = new ErrorCode(1_100_050_003, "待收现金金额不对，最多 {} 元");
    // ========== 0.9.6 #4 先付后出票未结订单 / #7 多品换品 / #16 结账团购抵扣 ==========
    ErrorCode SHOP_UNPAID_CANCEL_INVALID = new ErrorCode(1_100_050_010, "未结订单自动取消时间请填 0 到 120 分钟（0 为关闭）");
    ErrorCode PREPAY_CANCEL_INVALID = new ErrorCode(1_100_050_011, "只有未出票的未结订单可以取消");
    ErrorCode PREPAY_CANCEL_HAS_PAY = new ErrorCode(1_100_050_012, "该未结订单已有收款或已核销团购券，请先退款后再处理");
    ErrorCode GROUPON_OFFSET_INVALID = new ErrorCode(1_100_050_013, "该团购商品已核销完毕或不可抵扣");
    ErrorCode PREPAY_BATCH_LOCKED = new ErrorCode(1_100_050_014, "未结未出票订单请付清出票或直接点击取消订单");

    // ========== 1.0.0 Batch 1 支付自主可控 / 孤儿单 / 安全加固 1_100_051_xxx ==========
    ErrorCode PAY_ROUTE_CHANNEL_INVALID = new ErrorCode(1_100_051_001, "不支持的支付通道：{}");
    ErrorCode PAY_ROUTE_SUB_MCH_REQUIRED = new ErrorCode(1_100_051_002, "真实支付通道必须绑定门店特约商户号（sub_mch_id），严禁公用商户号");
    ErrorCode PAY_ROUTE_SUB_MCH_TAKEN = new ErrorCode(1_100_051_003, "该特约商户号已绑定到其他门店，禁止跨店共用");
    ErrorCode PAY_ROUTE_SCENE_INVALID = new ErrorCode(1_100_051_004, "路由场景不对（仅支持 0 默认 / 1 店员出码 / 2 客人小程序）");
    ErrorCode PAY_SUB_MCH_MISMATCH = new ErrorCode(1_100_051_005, "回调商户号与本笔流水的特约商户号不一致，已拒绝入账");
    ErrorCode PAY_ORPHAN_NOT_ORPHAN = new ErrorCode(1_100_051_006, "该流水不是待处理的孤儿单，无法走孤儿原路退回");
    ErrorCode PAY_ORPHAN_ALREADY_REFUNDED = new ErrorCode(1_100_051_007, "该孤儿单已完成原路退回，请勿重复操作");
    ErrorCode PAY_ORPHAN_LOCAL_PAID = new ErrorCode(1_100_051_008, "该笔收款已在本地入账，请走正常订单退款流程");
    ErrorCode PAY_PAYLOAD_MISMATCH = new ErrorCode(1_100_051_009, "支付参数已过期或付款人已变更，请重新发起支付");
    ErrorCode AUTH_LOGIN_LOCKED = new ErrorCode(1_100_051_010, "密码连续输错过多，请 {} 分钟后再试或由店主短信验证解锁");
    ErrorCode SMS_SCENE_INVALID = new ErrorCode(1_100_051_011, "不支持的短信验证码场景");
    ErrorCode GUEST_WX_CODE_INVALID = new ErrorCode(1_100_051_012, "微信登录凭证无效，请重新扫码重试");
    ErrorCode SMS_SEND_FAILED = new ErrorCode(1_100_051_013, "短信验证码发送失败，请稍后重试");
    ErrorCode SMS_CHANNEL_NOT_READY = new ErrorCode(1_100_051_014, "短信通道暂未开通，请使用账号密码登录或联系管理员");

    // ========== 1.0.0 Batch 2 商业订阅 / 5天试用 / 流水达标免单 / 扫码储值 1_100_052_xxx ==========
    ErrorCode SUB_PLAN_INVALID = new ErrorCode(1_100_052_001, "订阅方案类型不对，仅支持 TRIAL_MONTHLY_WAIVE 或 ANNUAL_BUYOUT");
    ErrorCode SUB_BASE_FEE_TOO_LOW = new ErrorCode(1_100_052_002, "年费开户包/买断模式年费不可低于 ¥2,000/年");
    ErrorCode SUB_THRESHOLD_INVALID = new ErrorCode(1_100_052_003, "月流水免单门槛设置不对，须为正整数分");
    ErrorCode SUB_NOT_EXISTS = new ErrorCode(1_100_052_004, "当前门店尚未初始化订阅记录");
    ErrorCode SUB_BILL_NOT_EXISTS = new ErrorCode(1_100_052_005, "订阅账单不存在");
    ErrorCode SUB_MONTH_INVALID = new ErrorCode(1_100_052_006, "考核月份格式不对，请使用 YYYY-MM");
    ErrorCode AI_DAILY_LIMIT_EXCEEDED = new ErrorCode(1_100_052_007, "本店今日 AI 经营管家调用次数已达上限，请明日 06:00 后再试");
    ErrorCode SUB_CHECKOUT_NOT_ALLOWED = new ErrorCode(1_100_052_008, "当前方案或缴费类型不支持自助在线续期，请联系顾问办理");
    ErrorCode SUB_AMOUNT_INVALID = new ErrorCode(1_100_052_009, "缴费金额不对，请核对整数分金额");
    ErrorCode MEMBER_CHANNEL_TOPUP_NOT_READY = new ErrorCode(1_100_052_010, "门店尚未配置就绪的支付通道，暂无法发起扫码储值");

    // ========== 1.0.0 Batch 3 代理商单级直推裂变与只读分润看板 1_100_053_xxx ==========
    ErrorCode AGENT_AUTH_INVALID = new ErrorCode(1_100_053_001, "代理账号或密码不正确");
    ErrorCode AGENT_DISABLED = new ErrorCode(1_100_053_002, "该代理账号已停用，请联系平台管理员");
    ErrorCode AGENT_PHONE_EXISTS = new ErrorCode(1_100_053_003, "该手机号已注册为代理商");
    ErrorCode AGENT_NOT_EXISTS = new ErrorCode(1_100_053_004, "代理商不存在");
    ErrorCode AGENT_INVITE_INVALID = new ErrorCode(1_100_053_005, "代理邀请码无效或代理已停用");
    ErrorCode AGENT_ALREADY_BOUND = new ErrorCode(1_100_053_006, "该门店已永久绑定归属代理，不可重复绑定或改绑");
    ErrorCode AGENT_RATE_INVALID = new ErrorCode(1_100_053_007, "代理分润比例不对，须在 1 到 500 万分比（0.01%–5%）之间");
    ErrorCode AGENT_SETTLE_DATE_INVALID = new ErrorCode(1_100_053_008, "仅允许结算已结束的历史营业日，不可提前结算当日或未来日");
    ErrorCode AGENT_PAYOUT_NOT_EXISTS = new ErrorCode(1_100_053_009, "代理打款单不存在");
    ErrorCode AGENT_PAYOUT_ALREADY_PAID = new ErrorCode(1_100_053_010, "该代理打款单已标记打款，请勿重复操作");
    ErrorCode AGENT_PAYOUT_NOTHING_TO_SETTLE = new ErrorCode(1_100_053_011, "截至当前冻结日期暂无新的可结算日分润账单");

    // ========== 1.0.0 Batch 4 AI 零人工开店 / 加密证照 / 支付进件 1_100_054_xxx ==========
    ErrorCode ONBOARDING_SHOP_NAME_TAKEN = new ErrorCode(1_100_054_001, "该酒吧名称已被注册，请换一个店名");
    ErrorCode ONBOARDING_PHONE_TAKEN = new ErrorCode(1_100_054_002, "该手机号已绑定现有门店账号，请直接登录或更换手机号");
    ErrorCode ONBOARDING_PACKAGE_MISSING = new ErrorCode(1_100_054_003, "系统未配置「店铺」标准套餐，请联系平台运维");
    ErrorCode ONBOARDING_PASSWORD_INVALID = new ErrorCode(1_100_054_004, "密码长度须为 6 到 16 位");
    ErrorCode ONBOARDING_SHOP_NAME_INVALID = new ErrorCode(1_100_054_005, "门店名称长度须为 2 到 30 个字");
    ErrorCode ONBOARDING_AI_QUOTA_EXCEEDED = new ErrorCode(1_100_054_006, "本店今日 AI 解析次数已达上限，请手工微调或明日再试");
    ErrorCode ONBOARDING_PARSE_EMPTY = new ErrorCode(1_100_054_007, "未识别出有效酒单或桌台内容，请补充清晰的酒名与价格后再试");
    ErrorCode ONBOARDING_ANOMALY_PRICE = new ErrorCode(1_100_054_008, "存在异常价格（须大于 0 且不超过 50,000 元），请先核对修正后再一键导入");
    ErrorCode SENSITIVE_FILE_TYPE_INVALID = new ErrorCode(1_100_054_009, "证照仅支持真实 JPG、PNG 或 WEBP 图片文件");
    ErrorCode SENSITIVE_FILE_TOO_BIG = new ErrorCode(1_100_054_010, "单张证照文件不可超过 5 MB");
    ErrorCode SENSITIVE_FILE_NOT_EXISTS = new ErrorCode(1_100_054_011, "证照文件不存在或已过期清理");
    ErrorCode SENSITIVE_FILE_DENIED = new ErrorCode(1_100_054_012, "无权访问该敏感证照文件（仅限本店店主或平台管理员）");
    ErrorCode MERCHANT_APPLY_NOT_EXISTS = new ErrorCode(1_100_054_013, "支付进件申请单不存在");
    ErrorCode MERCHANT_APPLY_PRECHECK_FAILED = new ErrorCode(1_100_054_014, "进件资料尚未通过 AI+规则预审，请先按提示补正后再提交");
    ErrorCode MERCHANT_APPLY_STATUS_INVALID = new ErrorCode(1_100_054_015, "当前进件单状态不允许执行此操作");

    // ========== 1.0.5 Batch 4B 店内商品套餐与换品组 1_100_055_xxx ==========
    ErrorCode COMBO_NESTING_FORBIDDEN = new ErrorCode(1_100_055_001, "套餐组件只能选择普通单品，禁止套餐套娃");
    ErrorCode COMBO_GROUPS_EMPTY = new ErrorCode(1_100_055_002, "商品套餐至少要添加一个固定商品或换品组");
    ErrorCode COMBO_PICK_INVALID = new ErrorCode(1_100_055_003, "套餐换品组所选数量不正确：{}");
    ErrorCode COMBO_SWAP_NOT_ALLOWED = new ErrorCode(1_100_055_004, "店内商品套餐及套餐内杯品暂不支持售后换品，请整份退单后重下");
    ErrorCode COMBO_PRODUCT_TYPE_IMMUTABLE = new ErrorCode(1_100_055_005, "商品类型（单品/套餐）建好后不可互转");
    ErrorCode COMBO_COMPONENT_UNAVAILABLE = new ErrorCode(1_100_055_006, "套餐内商品「{}」已下架、停售或估清，请重新确认");
    ErrorCode COMBO_CROSS_GIFT_NOT_ALLOWED = new ErrorCode(1_100_055_007, "店内套餐暂不支持跨桌赠酒，请选择单品");

    // ========== 1.0.12 Part B2 桌台级商品规则（可见限制/开台必点/桌台限点） 1_100_056_xxx ==========
    ErrorCode TABLE_RULE_INVALID = new ErrorCode(1_100_056_001, "{}");
    ErrorCode TABLE_PRODUCT_HIDDEN = new ErrorCode(1_100_056_002, "「{}」暂不在本桌可点范围内");
    ErrorCode TABLE_PRODUCT_LIMIT_EXCEEDED = new ErrorCode(1_100_056_003, "「{}」本桌限点 {} 份，已点 {} 份，最多还可点 {} 份");

    // ========== 1.2.0 平台总控软冻结 & Apache Fesod Excel 迁店导表 1_100_057_xxx ==========
    ErrorCode SHOP_FROZEN = new ErrorCode(1_100_057_001, "门店已被平台冻结（{}），当前仅支持只读查账与数据导出");
    ErrorCode PLATFORM_FREEZE_SELF_FORBIDDEN = new ErrorCode(1_100_057_002, "不可冻结平台管理租户");
    ErrorCode EXCEL_FILE_INVALID = new ErrorCode(1_100_057_010, "请上传有效的 .xlsx 表格文件：{}");
    ErrorCode EXCEL_FILE_TOO_BIG = new ErrorCode(1_100_057_011, "表格文件不能超过 5 MB");
    ErrorCode EXCEL_ROWS_TOO_MANY = new ErrorCode(1_100_057_012, "单次导入最多支持 {} 行，请拆分后分批导入");
    ErrorCode EXCEL_COMMIT_HAS_ERRORS = new ErrorCode(1_100_057_013, "存在 {} 条校验未通过记录，请先修正后再提交导入");
    ErrorCode EXCEL_COMMIT_EMPTY = new ErrorCode(1_100_057_014, "没有可导入的有效数据行");

    // ========== 1.2.1 MCP / 个人 Agent 双向接入网关 1_100_058_xxx ==========
    ErrorCode MCP_TOKEN_INVALID = new ErrorCode(1_100_058_001, "MCP 接入密钥无效、已吊销或已过期");
    ErrorCode MCP_TOKEN_FORBIDDEN = new ErrorCode(1_100_058_002, "当前 MCP 密钥权限不足：{}");
    ErrorCode MCP_QUOTA_EXCEEDED = new ErrorCode(1_100_058_003, "今日 MCP 调用配额已用完，请明日再试或调高配额");
    ErrorCode MCP_CONFIRM_INVALID = new ErrorCode(1_100_058_004, "高危操作确认码无效、已过期或参数不匹配，请重新发起预演确认");
    ErrorCode MCP_WEBHOOK_URL_INVALID = new ErrorCode(1_100_058_005, "Webhook 地址不合规（仅允许公网 HTTPS 地址，禁止内网/本机地址）：{}");
    ErrorCode MCP_TOKEN_NOT_EXISTS = new ErrorCode(1_100_058_006, "MCP 接入密钥不存在");

    // ========== 1.3.0 Slice 2 出品部门 1_100_059_xxx ==========
    ErrorCode OUTPUT_DEPT_NOT_EXISTS = new ErrorCode(1_100_059_001, "出品部门不存在");
    ErrorCode OUTPUT_DEPT_NAME_DUPLICATE = new ErrorCode(1_100_059_002, "已经有同名的出品部门");

    // ========== 1.3.0 Slice 3 独立支付方式 1_100_059_020+ ==========
    ErrorCode PAY_METHOD_NOT_EXISTS = new ErrorCode(1_100_059_020, "支付方式不存在");
    ErrorCode PAY_METHOD_DISABLED = new ErrorCode(1_100_059_021, "支付方式「{}」未启用或当前场景不可用");
    ErrorCode PAY_METHOD_BUILTIN_LOCKED = new ErrorCode(1_100_059_022, "系统内置支付方式不可删除");
    ErrorCode PAY_METHOD_NAME_DUPLICATE = new ErrorCode(1_100_059_023, "已经有同名的支付方式");
    ErrorCode PAY_METHOD_SCAN_FORBIDDEN = new ErrorCode(1_100_059_024, "自定义线下支付方式禁止在客人扫码端开启");
    ErrorCode PAY_METHOD_REFUND_FORBIDDEN = new ErrorCode(1_100_059_025, "支付方式「{}」已关闭退款功能，无法退款");
    ErrorCode PAY_METHOD_RATIO_INVALID = new ErrorCode(1_100_059_026, "业绩占比须为 0 到 100 之间的整数");
    ErrorCode PAY_METHOD_TOO_MANY = new ErrorCode(1_100_059_027, "自定义支付方式最多创建 30 个");

    // ========== 1.3.0 Slice 6A 云打印机中心 1_100_059_040+ ==========
    ErrorCode PRINTER_NOT_EXISTS = new ErrorCode(1_100_059_040, "云打印机不存在");
    ErrorCode PRINTER_NAME_DUPLICATE = new ErrorCode(1_100_059_041, "已经有同名的云打印机");
    ErrorCode PRINTER_SN_DUPLICATE = new ErrorCode(1_100_059_042, "该厂商下已绑定相同编号（SN）的打印机");
    ErrorCode PRINTER_VENDOR_INVALID = new ErrorCode(1_100_059_043, "不支持的云打印机厂商（仅支持芯烨云、汉印、佳博云）");
    ErrorCode PRINTER_TOO_MANY = new ErrorCode(1_100_059_044, "门店最多绑定 30 台云打印机");
    ErrorCode PRINTER_DISABLED = new ErrorCode(1_100_059_045, "打印机「{}」已停用，请先启用后再操作");
    ErrorCode PRINTER_JOB_NOT_EXISTS = new ErrorCode(1_100_059_046, "打印任务不存在");
    ErrorCode PRINTER_JOB_NOT_RETRYABLE = new ErrorCode(1_100_059_047, "仅失败且未达重试上限的打印任务允许重试");
    ErrorCode PRINTER_RATE_LIMITED = new ErrorCode(1_100_059_048, "操作太频繁，请稍后再试");
    ErrorCode PRINTER_VENDOR_NOT_READY = new ErrorCode(1_100_059_049, "云打印厂商「{}」尚未在平台配置真实密钥，生产环境暂不可启用");

    // ========== 1.3.0 Slice 6B 登录改版 / 员工自主注册 / 员工审批 1_100_059_060+ ==========
    ErrorCode SHOP_CODE_INVALID = new ErrorCode(1_100_059_060, "企业号不正确或门店暂不可注册，请向老板核对");
    ErrorCode AUTH_SHOP_LOOKUP_LOCKED = new ErrorCode(1_100_059_061, "查询企业号过于频繁，请 {} 分钟后再试");
    ErrorCode AUTH_MOBILE_NOT_FOUND = new ErrorCode(1_100_059_062, "该手机号尚未绑定任何门店账号，请先完成员工注册或核对手机号");
    ErrorCode WX_PHONE_LOGIN_NOT_CONFIGURED = new ErrorCode(1_100_059_063, "暂未开通企业微信快捷登录，请使用手机验证码或账号密码登录");
    ErrorCode WX_PHONE_CODE_INVALID = new ErrorCode(1_100_059_064, "微信手机号授权凭证无效或已过期，请重试");
    ErrorCode AUTH_PICK_TOKEN_INVALID = new ErrorCode(1_100_059_065, "门店选择已过期，请重新验证登录");
    ErrorCode STAFF_APPLY_NOT_EXISTS = new ErrorCode(1_100_059_066, "入职申请不存在");
    ErrorCode STAFF_APPLY_STATUS_INVALID = new ErrorCode(1_100_059_067, "该入职申请当前状态不允许此操作");
    ErrorCode STAFF_APPLY_MOBILE_EXISTS = new ErrorCode(1_100_059_068, "该手机号在本门店已有账号，请直接登录或联系老板");
    ErrorCode STAFF_APPLY_ALREADY_PENDING = new ErrorCode(1_100_059_069, "该手机号已有待审批的入职申请，请耐心等待老板审核");
    ErrorCode STAFF_APPLY_POSITION_REQUIRED = new ErrorCode(1_100_059_070, "请先为该员工选择职位后再通过审批");
    ErrorCode STAFF_APPLY_DEPT_INVALID = new ErrorCode(1_100_059_071, "所选部门不属于该门店或已删除");
    ErrorCode STAFF_APPLY_POSITION_INVALID = new ErrorCode(1_100_059_072, "所选职位不属于该门店或已删除");

    // ========== 1.4.0 Slice 2 员工注册免短信防刷 / 职位白名单高危拦截 1_100_059_073+ ==========
    ErrorCode STAFF_APPLY_POOL_FULL = new ErrorCode(1_100_059_073, "当前免短信待审批申请已达上限（50 条），请完成短信验证提交或联系老板处理");
    ErrorCode STAFF_APPLY_RATE_LIMITED = new ErrorCode(1_100_059_074, "提交过于频繁，请稍后再试");
    ErrorCode STAFF_APPLY_UNVERIFIED_SUBMIT_FAILED = new ErrorCode(1_100_059_075, "当前无法提交申请，请核对信息或使用短信验证后重试");
    ErrorCode WB_MODULE_OWNER_ONLY = new ErrorCode(1_100_059_076, "模块「{}」仅限店主使用，不可授予其他职位");
    ErrorCode STAFF_QR_INVALID = new ErrorCode(1_100_059_077, "职位注册码无效、已过期或已被篡改，请联系店长重新获取");

    // ========== 1.6.0 Slice 3 历史营业日订单锁账 1_100_059_078+ ==========
    ErrorCode ORDER_HISTORY_REOPEN_FORBIDDEN = new ErrorCode(1_100_059_078, "历史营业日订单不可反结账，仅当前营业日订单支持反结账");
    ErrorCode ORDER_HISTORY_REFUND_FORBIDDEN = new ErrorCode(1_100_059_079, "历史营业日订单不可整单退款，仅当前营业日订单支持整单退款");

    // ========== 1.6.0 Slice 4 挂账状况全状态机 & 商品标准库导入 1_100_059_080+ ==========
    ErrorCode CREDIT_NOT_REPAID = new ErrorCode(1_100_059_080, "该笔挂账尚未回款，无法执行此操作");
    ErrorCode CREDIT_ALREADY_AUDITED = new ErrorCode(1_100_059_081, "该笔回款已审核，不可重复审核");
    ErrorCode CREDIT_NOT_AUDITED = new ErrorCode(1_100_059_082, "该笔回款尚未审核，无需反审");
    ErrorCode CREDIT_REVOKE_REQUIRES_UNAUDIT = new ErrorCode(1_100_059_083, "该笔回款已审核，请先点击「反审」后再撤销原路退回");
    ErrorCode CREDIT_REPAY_LEGACY_LOCKED = new ErrorCode(1_100_059_084, "历史旧版已并入实收的挂账回款不支持新流程反审或撤销");
    ErrorCode CREDIT_REPAY_REVOKE_BUSY = new ErrorCode(1_100_059_085, "该笔回款正在执行通道原路退回，请勿重复点击");
    ErrorCode CREDIT_REPAID_ORDER_LOCKED = new ErrorCode(1_100_059_086, "该订单挂账已回款，请先在「挂账状况」反审并撤销回款后再执行反结账或退款");
    ErrorCode STANDARD_CATALOG_EMPTY = new ErrorCode(1_100_059_087, "请至少勾选一款标准商品库商品进行导入");
    ErrorCode STANDARD_CATALOG_ITEM_INVALID = new ErrorCode(1_100_059_088, "商品库导入项无效或售价超出允许范围（¥0.01 – ¥100,000）");
    ErrorCode CREDIT_TAB_REPAID_REVOKE_BLOCKED = new ErrorCode(1_100_059_089, "该笔挂账已回款，请先在挂账状况撤销回款");

}
