package cn.iocoder.yudao.module.bar.service;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.framework.excel.core.handler.ColumnWidthMatchStyleStrategy;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.*;
import cn.iocoder.yudao.module.bar.dal.mysql.*;
import cn.iocoder.yudao.module.bar.enums.BarModules;
import cn.iocoder.yudao.module.bar.service.BarBizDayService.DateRange;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import jakarta.annotation.Resource;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.apache.fesod.sheet.ExcelWriter;
import org.apache.fesod.sheet.FesodSheet;
import org.apache.fesod.sheet.context.AnalysisContext;
import org.apache.fesod.sheet.event.AnalysisEventListener;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 1.2.0 Apache Fesod 流式 Excel 引擎：
 * 1. 迁店导表三步闭环（模板下载 → 流式解析预览[异常/错误置顶] → requestId 幂等原子落库 & 当前数据导出）：
 *    - menu：酒单 SKU（分类自动创建、多规格 1打=12支 unitRatio、售价/进价/会员价、存酒类型与天数）
 *    - member：老店会员储值卡（V0-V9 等级、实充本金分与赠送金分双桶独立入账；
 *      【资金铁律】仅写 TYPE_MIGRATION_INIT(6) + MIGRATION_INIT 标记，严禁计入当日交班/看板营业实收/业绩提成/6万免单通道净实收）
 *    - wine：老店在存酒台账（支持 0.5 支余瓶精度拆瓶写入 + 到期日期）
 * 2. 四大财务对账 .xlsx 一键导出：
 *    - monthly-revenue：月度营业实收与收款渠道/退款对账总表
 *    - shift-blind：交班盲盘与现金收支明细表（未验收盲盘对非店主严控脱敏）
 *    - inventory：进销存 11 类单据、库存台账与盘点盈亏差异表（按 canSeeStockCost 严格控制成本列可见性）
 *    - commission：员工月度有效业绩与提成核算表（全字段公式注入转义）
 */
@Slf4j
@Service
public class BarExcelService {

    public static final String BIZ_MENU = "menu";
    public static final String BIZ_MEMBER = "member";
    public static final String BIZ_WINE = "wine";

    public static final String STATUS_ERROR = "ERROR";
    public static final String STATUS_WARN = "WARN";
    public static final String STATUS_SKIP = "SKIP";
    public static final String STATUS_VALID = "VALID";

    /** 单品价格异常高价预警阈值：50,000 元（5,000,000 分）；硬上限：100,000 元 */
    private static final int MENU_WARN_FEN = 5_000_000;
    private static final int MENU_MAX_FEN = 10_000_000;
    /** 会员单卡异常高额预警阈值：100,000 元；硬上限：1,000,000 元 */
    private static final int MEMBER_WARN_FEN = 10_000_000;
    private static final int MEMBER_MAX_FEN = 100_000_000;
    private static final DateTimeFormatter DT_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ISO_LOCAL_DATE;
    private static final int MAX_EXPORT_SPAN_DAYS = 366;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    @org.springframework.beans.factory.annotation.Value("${bar.report.max-days:${BARPOS_REPORT_MAX_DAYS:366}}")
    private int exportMaxSpanDays = MAX_EXPORT_SPAN_DAYS;

    private int effectiveExportMaxSpanDays() {
        return Math.max(1, Math.min(MAX_EXPORT_SPAN_DAYS, exportMaxSpanDays));
    }

    @Resource
    private BarPermService permService;
    @Resource
    private BarModuleService moduleService;
    @Resource
    private BarBizDayService bizDayService;
    @Resource
    private BarStaffNameService staffNameService;
    @Resource
    private BarStaffOpLogService opLogService;
    @Resource
    private BarStatsService statsService;
    @Resource
    private BarPerfService perfService;
    @Resource
    private BarStockService stockService;
    @Resource
    private BarMemberLevelService memberLevelService;
    @Resource
    private BarCategoryMapper categoryMapper;
    @Resource
    private BarProductMapper productMapper;
    @Resource
    private BarProductSkuMapper skuMapper;
    @Resource
    private BarMemberCardMapper memberCardMapper;
    @Resource
    private BarMemberTxnMapper memberTxnMapper;
    @Resource
    private BarWineMapper wineMapper;
    @Resource
    private BarWineLogMapper wineLogMapper;
    @Resource
    private BarPaymentMapper paymentMapper;
    @Resource
    private BarRefundMapper refundMapper;
    @Resource
    private BarOrderSettleMapper settleMapper;
    @Resource
    private BarShiftMapper shiftMapper;
    @Resource
    private BarCashExpenseMapper cashExpenseMapper;
    @Resource
    private BarStockDocMapper stockDocMapper;
    @Resource
    private BarStockDocItemMapper stockDocItemMapper;
    @Resource
    private BarExcelImportLogMapper importLogMapper;
    @Resource
    private TransactionTemplate transactionTemplate;

    // =========================================================================
    // 1. 模板下载
    // =========================================================================

    public byte[] buildTemplate(String rawType) {
        String biz = normalizeBizType(rawType);
        requireImportReadPerm(biz);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ExcelWriter writer = FesodSheet.write(out).registerWriteHandler(new ColumnWidthMatchStyleStrategy()).build()) {
            switch (biz) {
                case BIZ_MENU -> {
                    List<List<String>> head = heads(
                            "分类名*", "商品名*", "规格名", "换算比例(如1打=12)",
                            "售价(元)*", "进价(元)", "会员价(元)",
                            "存酒类型(不可存/仅整支/全部)", "存酒天数", "状态(在售/沽清/下架)");
                    List<List<Object>> sample = List.of(
                            Arrays.asList("精酿啤酒", "百威冰啤", "支", 1, new BigDecimal("35.00"), new BigDecimal("12.00"), new BigDecimal("30.00"), "仅整支", 90, "在售"),
                            Arrays.asList("精酿啤酒", "百威冰啤", "打", 12, new BigDecimal("380.00"), new BigDecimal("12.00"), new BigDecimal("340.00"), "仅整支", 90, "在售"),
                            Arrays.asList("威士忌", "麦卡伦12年双桶", "瓶", 1, new BigDecimal("1280.00"), new BigDecimal("620.00"), new BigDecimal("1180.00"), "全部", 180, "在售")
                    );
                    List<List<Object>> guide = List.of(
                            List.of("1. 带 * 为必填列；金额最多保留 2 位小数，严禁填负数或公式。"),
                            List.of("2. 同一商品名可写多行不同规格（如 支=1、打=12），系统自动合并为一个多规格商品。"),
                            List.of("3. 若酒单中已存在同名商品，导入时默认跳过，绝不覆盖在售老商品。"),
                            List.of("4. 存酒类型仅填：不可存 / 仅整支 / 全部；状态仅填：在售 / 沽清 / 下架。")
                    );
                    writer.write(sample, FesodSheet.writerSheet(0, "酒单SKU模板").head(head).build());
                    writer.write(guide, FesodSheet.writerSheet(1, "填写说明").head(heads("填写规范")).build());
                }
                case BIZ_MEMBER -> {
                    List<List<String>> head = heads(
                            "手机号(11位)*", "会员姓名*", "会员等级(V0-V9)",
                            "实充本金余额(元)*", "赠送金余额(元)", "积分", "自定义卡号", "备注");
                    List<List<Object>> sample = List.of(
                            Arrays.asList("13800138001", "陈先生", "V3", new BigDecimal("5000.00"), new BigDecimal("1000.00"), 500, "VIP8801", "老系统余额迁入"),
                            Arrays.asList("13900139002", "林女士", "V1", new BigDecimal("1200.50"), new BigDecimal("0.00"), 0, "", "老店迁入")
                    );
                    List<List<Object>> guide = List.of(
                            List.of("1. 手机号须为 11 位大陆手机号；若店内已存在同手机号会员卡，默认跳过不覆盖。"),
                            List.of("2. 实充本金与赠送金分桶独立落账；期初迁移标记为 MIGRATION_INIT，绝不污染当日交班、营业实收、员工提成与 6 万免单口径。"),
                            List.of("3. 会员等级填 V0 至 V9（留空默认 V0）；金额最多保留 2 位小数且不可为负。")
                    );
                    writer.write(sample, FesodSheet.writerSheet(0, "老店会员储值模板").head(head).build());
                    writer.write(guide, FesodSheet.writerSheet(1, "填写说明").head(heads("填写规范")).build());
                }
                case BIZ_WINE -> {
                    List<List<String>> head = heads(
                            "客人姓名*", "手机号(11位)*", "酒水名称*",
                            "在存数量(支持0.5支)*", "规格/说明", "酒柜格号", "到期日期(YYYY-MM-DD)*");
                    List<List<Object>> sample = List.of(
                            Arrays.asList("王先生", "13700137001", "麦卡伦12年双桶", new BigDecimal("1.5"), "700ml", "A-12", LocalDate.now().plusDays(90).toString()),
                            Arrays.asList("赵女士", "13600136002", "轩尼诗VSOP", new BigDecimal("2"), "700ml", "B-03", LocalDate.now().plusDays(60).toString())
                    );
                    List<List<Object>> guide = List.of(
                            List.of("1. 在存数量支持 0.5 支余瓶精度（如 0.5、1、1.5、2.5），系统自动拆为对应整瓶(100%)与半瓶(50%)存酒记录。"),
                            List.of("2. 酒水名称若与本店酒单完全一致，将自动关联酒单商品；到期日期格式 YYYY-MM-DD。"),
                            List.of("3. 迁入存酒默认不触发库存自动入库（autoStockIn=false），自动生成酒卡号与 6 位取酒码。")
                    );
                    writer.write(sample, FesodSheet.writerSheet(0, "老店在存酒模板").head(head).build());
                    writer.write(guide, FesodSheet.writerSheet(1, "填写说明").head(heads("填写规范")).build());
                }
            }
        }
        return out.toByteArray();
    }

    // =========================================================================
    // 2. 流式解析与预览（错误行、异常行强制置顶）
    // =========================================================================

    public PreviewResp preview(String rawType, MultipartFile file) {
        String biz = normalizeBizType(rawType);
        requireImportWritePerm(biz);
        byte[] bytes = BarExcelSecurity.validateAndReadXlsx(file);
        List<RawRow> rawRows = readStreamingRows(bytes);
        return evaluateRows(biz, rawRows);
    }

    /** Apache Fesod 真正流式逐行读取（超出上限立即抛错，防内存打爆） */
    private List<RawRow> readStreamingRows(byte[] bytes) {
        List<RawRow> rows = new ArrayList<>();
        try {
            FesodSheet.read(new ByteArrayInputStream(bytes), new AnalysisEventListener<Map<Integer, String>>() {
                @Override
                public void invoke(Map<Integer, String> data, AnalysisContext context) {
                    if (data == null || data.values().stream().allMatch(v -> v == null || v.trim().isEmpty())) {
                        return;
                    }
                    if (rows.size() >= BarExcelSecurity.MAX_IMPORT_ROWS) {
                        throw exception(EXCEL_ROWS_TOO_MANY, BarExcelSecurity.MAX_IMPORT_ROWS);
                    }
                    int excelRowNo = context.readRowHolder().getRowIndex() + 1;
                    List<String> cells = new ArrayList<>(12);
                    for (int c = 0; c < 12; c++) {
                        cells.add(data.getOrDefault(c, ""));
                    }
                    rows.add(new RawRow(excelRowNo, cells));
                }

                @Override
                public void doAfterAllAnalysed(AnalysisContext context) {
                    // no-op
                }
            }).sheet(0).headRowNumber(1).doRead();
        } catch (cn.iocoder.yudao.framework.common.exception.ServiceException se) {
            throw se;
        } catch (Exception e) {
            throw exception(EXCEL_FILE_INVALID, "解析失败：" + StrUtil.blankToDefault(e.getMessage(), "表格内容无法读取"));
        }
        return rows;
    }

    private PreviewResp evaluateRows(String biz, List<RawRow> rawRows) {
        List<PreviewRow> evaluated = switch (biz) {
            case BIZ_MENU -> evaluateMenuRows(rawRows);
            case BIZ_MEMBER -> evaluateMemberRows(rawRows);
            case BIZ_WINE -> evaluateWineRows(rawRows);
            default -> throw invalidParamException("不支持的导表类型");
        };
        // 严格置顶排序：ERROR(0) -> WARN(1) -> SKIP(2) -> VALID(3)，同级按原行号升序
        evaluated.sort(Comparator.comparingInt((PreviewRow r) -> statusOrder(r.getStatus()))
                .thenComparingInt(PreviewRow::getRowNo));

        PreviewResp resp = new PreviewResp();
        resp.setBizType(biz);
        resp.setTotalRows(evaluated.size());
        int valid = 0, warn = 0, skip = 0, err = 0;
        for (PreviewRow r : evaluated) {
            switch (r.getStatus()) {
                case STATUS_ERROR -> err++;
                case STATUS_WARN -> warn++;
                case STATUS_SKIP -> skip++;
                default -> valid++;
            }
        }
        resp.setValidCount(valid);
        resp.setWarnCount(warn);
        resp.setSkipCount(skip);
        resp.setErrorCount(err);
        resp.setRows(evaluated);
        return resp;
    }

    private List<PreviewRow> evaluateMenuRows(List<RawRow> rawRows) {
        Set<String> existingProductNames = productMapper.selectList(new LambdaQueryWrapperX<BarProductDO>())
                .stream().map(BarProductDO::getName).filter(Objects::nonNull)
                .map(String::trim).collect(Collectors.toSet());
        Map<String, Set<String>> fileSkuByProduct = new HashMap<>();
        List<PreviewRow> out = new ArrayList<>(rawRows.size());
        for (RawRow rr : rawRows) {
            PreviewRow pr = new PreviewRow();
            pr.setRowNo(rr.rowNo());
            List<String> errs = new ArrayList<>();
            List<String> warns = new ArrayList<>();
            boolean skip = false;

            String cat = BarExcelSecurity.sanitizeImportText(rr.cell(0));
            String name = BarExcelSecurity.sanitizeImportText(rr.cell(1));
            String skuName = BarExcelSecurity.sanitizeImportText(rr.cell(2));
            if (skuName.isEmpty()) skuName = "份";
            String ratioRaw = StrUtil.trim(rr.cell(3));
            String priceRaw = StrUtil.trim(rr.cell(4));
            String costRaw = StrUtil.trim(rr.cell(5));
            String memberPriceRaw = StrUtil.trim(rr.cell(6));
            String storageRaw = StrUtil.trim(rr.cell(7));
            String storageDaysRaw = StrUtil.trim(rr.cell(8));
            String statusRaw = StrUtil.trim(rr.cell(9));

            if (cat.isEmpty()) errs.add("分类名必填");
            else if (cat.length() > 20) errs.add("分类名最多 20 字");
            if (name.isEmpty()) errs.add("商品名必填");
            else if (name.length() > 40) errs.add("商品名最多 40 字");
            if (skuName.length() > 16) errs.add("规格名最多 16 字");

            int unitRatio = 1;
            if (!ratioRaw.isEmpty()) {
                try {
                    BigDecimal rbd = new BigDecimal(ratioRaw);
                    unitRatio = rbd.intValueExact();
                    if (unitRatio < 1 || unitRatio > 999) {
                        errs.add("换算比例须为 1–999 整数");
                    }
                } catch (Exception e) {
                    errs.add("换算比例须为正整数：" + ratioRaw);
                }
            }

            BarExcelSecurity.ParseFenResult priceRes = BarExcelSecurity.parseYuanToFen(priceRaw, true, MENU_MAX_FEN);
            if (!priceRes.valid()) errs.add("售价：" + priceRes.error());
            else if (priceRes.fen() > MENU_WARN_FEN) warns.add("超高售价预警（超过 ¥50,000），请二次核对");

            BarExcelSecurity.ParseFenResult costRes = BarExcelSecurity.parseYuanToFen(costRaw, false, MENU_MAX_FEN);
            if (!costRes.valid()) errs.add("进价：" + costRes.error());

            BarExcelSecurity.ParseFenResult mpRes = BarExcelSecurity.parseYuanToFen(memberPriceRaw, false, MENU_MAX_FEN);
            if (!mpRes.valid()) errs.add("会员价：" + mpRes.error());

            Integer storagePolicy = parseStoragePolicy(storageRaw);
            if (storagePolicy == null) errs.add("存酒类型仅支持：不可存 / 仅整支 / 全部");

            Integer storageDays = null;
            if (!storageDaysRaw.isEmpty()) {
                try {
                    int d = new BigDecimal(storageDaysRaw).intValueExact();
                    if (d < 1 || d > 3650) errs.add("存酒天数须在 1–3650 之间");
                    else storageDays = d;
                } catch (Exception e) {
                    errs.add("存酒天数须为整数：" + storageDaysRaw);
                }
            }

            Integer status = parseProductStatus(statusRaw);
            if (status == null) errs.add("状态仅支持：在售 / 沽清 / 下架");

            if (errs.isEmpty() && existingProductNames.contains(name)) {
                skip = true;
                warns.add("酒单已存在同名商品，默认跳过防误覆盖");
            } else if (!name.isEmpty()) {
                Set<String> seenSkus = fileSkuByProduct.computeIfAbsent(name, k -> new HashSet<>());
                if (!seenSkus.add(skuName)) {
                    errs.add("同商品「" + name + "」在表格中存在重复规格名「" + skuName + "」");
                }
            }

            Map<String, Object> data = new LinkedHashMap<>();
            data.put("_rowNo", rr.rowNo());
            data.put("categoryName", cat);
            data.put("productName", name);
            data.put("skuName", skuName);
            data.put("unitRatio", unitRatio);
            data.put("priceFen", priceRes.fen());
            data.put("costPriceFen", costRes.fen());
            data.put("memberPriceFen", mpRes.fen());
            data.put("storagePolicy", storagePolicy == null ? 0 : storagePolicy);
            data.put("storageDays", storageDays);
            data.put("productStatus", status == null ? 0 : status);
            // 保留原始文本，防止 preview -> commit 往返把非法值静默覆写成默认值绕过服务端二次校验（Carbon P1-1）
            data.put("unitRatioRaw", ratioRaw);
            data.put("storagePolicyRaw", storageRaw);
            data.put("storageDaysRaw", storageDaysRaw);
            data.put("productStatusRaw", statusRaw);
            data.put("priceYuan", priceRaw);
            data.put("costPriceYuan", costRaw);
            data.put("memberPriceYuan", memberPriceRaw);
            pr.setData(data);
            finalizeRowStatus(pr, errs, warns, skip);
            out.add(pr);
        }
        return out;
    }

    private List<PreviewRow> evaluateMemberRows(List<RawRow> rawRows) {
        List<BarMemberCardDO> existing = memberCardMapper.selectList(new LambdaQueryWrapperX<BarMemberCardDO>());
        Set<String> existingPhones = existing.stream().map(BarMemberCardDO::getPhone)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        Set<String> existingCardNos = existing.stream().map(BarMemberCardDO::getCardNo)
                .filter(StrUtil::isNotBlank).collect(Collectors.toSet());
        Set<String> filePhones = new HashSet<>();
        Set<String> fileCardNos = new HashSet<>();

        List<PreviewRow> out = new ArrayList<>(rawRows.size());
        for (RawRow rr : rawRows) {
            PreviewRow pr = new PreviewRow();
            pr.setRowNo(rr.rowNo());
            List<String> errs = new ArrayList<>();
            List<String> warns = new ArrayList<>();
            boolean skip = false;

            String phone = StrUtil.trim(rr.cell(0));
            String name = BarExcelSecurity.sanitizeImportText(rr.cell(1));
            String levelRaw = StrUtil.trim(rr.cell(2)).toUpperCase(Locale.ROOT);
            if (levelRaw.isEmpty()) levelRaw = "V0";
            String principalRaw = StrUtil.trim(rr.cell(3));
            String giftRaw = StrUtil.trim(rr.cell(4));
            String pointsRaw = StrUtil.trim(rr.cell(5));
            String cardNo = BarExcelSecurity.sanitizeImportText(rr.cell(6));
            String remark = BarExcelSecurity.sanitizeImportText(rr.cell(7));

            if (!phone.matches("^1\\d{10}$")) errs.add("手机号须为 11 位数字");
            if (name.isEmpty()) errs.add("会员姓名必填");
            else if (name.length() > 32) errs.add("会员姓名最多 32 字");
            if (!levelRaw.matches("^V[0-9]$")) errs.add("会员等级仅支持 V0–V9");

            BarExcelSecurity.ParseFenResult prinRes = BarExcelSecurity.parseYuanToFen(principalRaw, true, MEMBER_MAX_FEN);
            if (!prinRes.valid()) errs.add("实充本金：" + prinRes.error());
            else if (prinRes.fen() > MEMBER_WARN_FEN) warns.add("超高本金预警（超过 ¥100,000），请二次核对");

            BarExcelSecurity.ParseFenResult giftRes = BarExcelSecurity.parseYuanToFen(giftRaw, false, MEMBER_MAX_FEN);
            int giftFen = 0;
            if (!giftRes.valid()) errs.add("赠送金：" + giftRes.error());
            else if (giftRes.fen() != null) {
                giftFen = giftRes.fen();
                if (giftFen > MEMBER_WARN_FEN) warns.add("超高赠送金预警（超过 ¥100,000），请二次核对");
            }

            int points = 0;
            if (!pointsRaw.isEmpty()) {
                try {
                    points = new BigDecimal(pointsRaw).intValueExact();
                    if (points < 0 || points > 10_000_000) errs.add("积分须在 0–10,000,000 之间");
                } catch (Exception e) {
                    errs.add("积分须为非负整数：" + pointsRaw);
                }
            }
            if (cardNo.length() > 32) errs.add("自定义卡号最多 32 位");
            if (remark.length() > 40) errs.add("备注最多 40 字");

            if (errs.isEmpty()) {
                if (existingPhones.contains(phone)) {
                    skip = true;
                    warns.add("店内已存在该手机号会员卡，默认跳过防误覆盖");
                } else if (!filePhones.add(phone)) {
                    skip = true;
                    warns.add("表格内手机号重复，仅导入首次出现行");
                }
                if (!skip && !cardNo.isEmpty()) {
                    if (existingCardNos.contains(cardNo)) {
                        errs.add("自定义卡号「" + cardNo + "」已被占用");
                    } else if (!fileCardNos.add(cardNo)) {
                        errs.add("表格内自定义卡号「" + cardNo + "」重复");
                    }
                }
            }

            Map<String, Object> data = new LinkedHashMap<>();
            data.put("_rowNo", rr.rowNo());
            data.put("phone", phone);
            data.put("name", name);
            data.put("levelCode", levelRaw);
            data.put("principalFen", prinRes.fen());
            data.put("giftFen", giftFen);
            data.put("points", points);
            data.put("pointsRaw", pointsRaw);
            data.put("cardNo", cardNo);
            data.put("remark", remark);
            data.put("principalYuan", principalRaw);
            data.put("giftYuan", giftRaw.isEmpty() ? "0" : giftRaw);
            pr.setData(data);
            finalizeRowStatus(pr, errs, warns, skip);
            out.add(pr);
        }
        return out;
    }

    private List<PreviewRow> evaluateWineRows(List<RawRow> rawRows) {
        LocalDate today = bizDayService.today();
        List<PreviewRow> out = new ArrayList<>(rawRows.size());
        for (RawRow rr : rawRows) {
            PreviewRow pr = new PreviewRow();
            pr.setRowNo(rr.rowNo());
            List<String> errs = new ArrayList<>();
            List<String> warns = new ArrayList<>();

            String customerName = BarExcelSecurity.sanitizeImportText(rr.cell(0));
            String phone = StrUtil.trim(rr.cell(1));
            String productName = BarExcelSecurity.sanitizeImportText(rr.cell(2));
            String qtyRaw = StrUtil.trim(rr.cell(3));
            String specText = BarExcelSecurity.sanitizeImportText(rr.cell(4));
            String locker = BarExcelSecurity.sanitizeImportText(rr.cell(5));
            String expireRaw = StrUtil.trim(rr.cell(6));

            if (customerName.isEmpty()) errs.add("客人姓名必填");
            else if (customerName.length() > 20) errs.add("客人姓名最多 20 字");
            if (!phone.matches("^1\\d{10}$")) errs.add("手机号须为 11 位数字");
            if (productName.isEmpty()) errs.add("酒水名称必填");
            else if (productName.length() > 60) errs.add("酒水名称最多 60 字");
            if (specText.length() > 40) errs.add("规格说明最多 40 字");
            if (locker.length() > 20) errs.add("酒柜格号最多 20 字");

            Integer halfUnits = null;
            if (qtyRaw.isEmpty()) {
                errs.add("在存数量必填");
            } else {
                try {
                    BigDecimal q = new BigDecimal(qtyRaw);
                    if (q.signum() <= 0) {
                        errs.add("在存数量须大于 0");
                    } else if (q.compareTo(BigDecimal.valueOf(100)) > 0) {
                        errs.add("单行在存数量不可超过 100 支");
                    } else {
                        BigDecimal doubled = q.multiply(BigDecimal.valueOf(2));
                        if (doubled.stripTrailingZeros().scale() > 0) {
                            errs.add("在存数量仅支持 0.5 支步长（如 0.5、1、1.5）");
                        } else {
                            halfUnits = doubled.intValueExact();
                            if (halfUnits > 40) {
                                warns.add("单行数量较大（" + qtyRaw + " 支），请核对是否误填");
                            }
                        }
                    }
                } catch (Exception e) {
                    errs.add("在存数量格式不正确：" + qtyRaw);
                }
            }

            LocalDate expireAt = null;
            if (expireRaw.isEmpty()) {
                errs.add("到期日期必填（YYYY-MM-DD）");
            } else {
                try {
                    String norm = expireRaw.replace('/', '-');
                    if (norm.length() > 10) norm = norm.substring(0, 10);
                    expireAt = parseFlexDate(norm);
                    if (expireAt.isBefore(today)) {
                        warns.add("该存酒已过期（到期日 " + expireAt + "），导入后需延期才可取");
                    } else if (expireAt.isAfter(today.plusYears(10))) {
                        warns.add("到期日期超过 10 年，请确认无误");
                    }
                } catch (DateTimeParseException e) {
                    errs.add("到期日期格式错误，应为 YYYY-MM-DD：" + expireRaw);
                }
            }

            Map<String, Object> data = new LinkedHashMap<>();
            data.put("_rowNo", rr.rowNo());
            data.put("customerName", customerName);
            data.put("customerPhone", phone);
            data.put("productName", productName);
            data.put("qtyStr", qtyRaw);
            data.put("halfUnits", halfUnits);
            data.put("specText", specText);
            data.put("locker", locker);
            data.put("expireAt", expireAt == null ? expireRaw : expireAt.toString());
            pr.setData(data);
            finalizeRowStatus(pr, errs, warns, false);
            out.add(pr);
        }
        return out;
    }

    // =========================================================================
    // 3. 凭 requestId 幂等单事务原子落库
    // =========================================================================

    public CommitResp commit(String rawType, CommitReq req) {
        String biz = normalizeBizType(rawType);
        requireImportWritePerm(biz);
        String rid = StrUtil.trim(req.getRequestId());
        if (rid.isEmpty() || rid.length() > 64) {
            throw invalidParamException("缺少合法的幂等编号 requestId（1–64 字符）");
        }
        List<Map<String, Object>> inputRows = req.getRows();
        if (inputRows == null || inputRows.isEmpty()) {
            throw exception(EXCEL_COMMIT_EMPTY);
        }
        if (inputRows.size() > BarExcelSecurity.MAX_IMPORT_ROWS) {
            throw exception(EXCEL_ROWS_TOO_MANY, BarExcelSecurity.MAX_IMPORT_ROWS);
        }

        // 将前端提交的行还原为 RawRow 后按原表格行号恢复顺序，再在服务端 100% 重新校验（防止预览置顶排序颠倒同名/同号首行优先顺序）
        List<RawRow> rawRows = new ArrayList<>(inputRows.size());
        for (int i = 0; i < inputRows.size(); i++) {
            Map<String, Object> row = inputRows.get(i);
            Integer origNo = asIntOrNull(row.get("_rowNo"));
            if (origNo == null) origNo = asIntOrNull(row.get("rowNo"));
            int rowNo = (origNo != null && origNo > 0) ? origNo : (i + 2);
            rawRows.add(toRawRow(biz, rowNo, row));
        }
        rawRows.sort(Comparator.comparingInt(RawRow::rowNo));
        String requestHash = BarExcelSecurity.sha256Hex(biz + "|" + JsonUtils.toJsonString(rawRows));

        // 事务外先查幂等日志（重放直接返回上次结果；同 rid 不同载荷拒绝）
        BarExcelImportLogDO existingLog = importLogMapper.selectOne(BarExcelImportLogDO::getRequestId, rid);
        if (existingLog != null) {
            return handleReplay(existingLog, biz, requestHash);
        }

        try {
            return transactionTemplate.execute(status -> doCommitInTx(biz, rid, requestHash, rawRows, Boolean.TRUE.equals(req.getAllowWarnings())));
        } catch (DuplicateKeyException dke) {
            BarExcelImportLogDO raceLog = importLogMapper.selectOne(BarExcelImportLogDO::getRequestId, rid);
            if (raceLog != null) {
                return handleReplay(raceLog, biz, requestHash);
            }
            throw invalidParamException("存在与历史数据冲突的唯一字段（手机号/自定义卡号/商品名），请刷新重试或排查重复项");
        }
    }

    private CommitResp handleReplay(BarExcelImportLogDO logRow, String biz, String requestHash) {
        if (!Objects.equals(logRow.getBizType(), biz) || !Objects.equals(logRow.getRequestHash(), requestHash)) {
            throw exception(REQUEST_ID_REUSED);
        }
        CommitResp resp = new CommitResp();
        resp.setLogId(logRow.getId());
        resp.setBizType(logRow.getBizType());
        resp.setRequestId(logRow.getRequestId());
        resp.setImportedCount(logRow.getImportedCount());
        resp.setSkippedCount(logRow.getSkippedCount());
        resp.setIdempotentReplay(true);
        resp.setDetail(logRow.getSummaryJson());
        return resp;
    }

    private CommitResp doCommitInTx(String biz, String rid, String requestHash, List<RawRow> rawRows, boolean allowWarnings) {
        PreviewResp check = evaluateRows(biz, rawRows);
        if (check.getErrorCount() > 0) {
            throw exception(EXCEL_COMMIT_HAS_ERRORS, check.getErrorCount());
        }
        if (check.getWarnCount() > 0 && !allowWarnings) {
            throw invalidParamException("存在 " + check.getWarnCount() + " 条异常高价/高额/超期预警行，请先核对并勾选确认后再提交导入");
        }
        List<PreviewRow> runnable = check.getRows().stream()
                .filter(r -> STATUS_VALID.equals(r.getStatus()) || STATUS_WARN.equals(r.getStatus()))
                .toList();
        int skipped = check.getSkipCount();
        if (runnable.isEmpty() && skipped == 0) {
            throw exception(EXCEL_COMMIT_EMPTY);
        }

        // 先写幂等占位日志（利用 uk_tenant_rid 防并发双提交）
        BarExcelImportLogDO logDO = new BarExcelImportLogDO();
        logDO.setBizType(biz);
        logDO.setRequestId(rid);
        logDO.setRequestHash(requestHash);
        logDO.setImportedCount(0);
        logDO.setSkippedCount(skipped);
        logDO.setOperatorId(SecurityFrameworkUtils.getLoginUserId());
        importLogMapper.insert(logDO);

        int imported;
        Map<String, Object> detailMap = new LinkedHashMap<>();
        switch (biz) {
            case BIZ_MENU -> imported = commitMenuRows(runnable, detailMap);
            case BIZ_MEMBER -> imported = commitMemberRows(runnable, rid, detailMap);
            case BIZ_WINE -> imported = commitWineRows(runnable, rid, detailMap);
            default -> throw invalidParamException("不支持的导表类型");
        }

        detailMap.put("importedCount", imported);
        detailMap.put("skippedCount", skipped);
        String summaryJson = JsonUtils.toJsonString(detailMap);
        BarExcelImportLogDO upd = new BarExcelImportLogDO();
        upd.setId(logDO.getId());
        upd.setImportedCount(imported);
        upd.setSkippedCount(skipped);
        upd.setSummaryJson(summaryJson);
        importLogMapper.updateById(upd);

        opLogService.record("EXCEL_IMPORT_" + biz.toUpperCase(Locale.ROOT), logDO.getId(),
                "Excel 迁店导入[" + bizLabel(biz) + "]：成功 " + imported + " 条，跳过 " + skipped + " 条");

        CommitResp resp = new CommitResp();
        resp.setLogId(logDO.getId());
        resp.setBizType(biz);
        resp.setRequestId(rid);
        resp.setImportedCount(imported);
        resp.setSkippedCount(skipped);
        resp.setIdempotentReplay(false);
        resp.setDetail(summaryJson);
        return resp;
    }

    private int commitMenuRows(List<PreviewRow> rows, Map<String, Object> detail) {
        Map<String, BarCategoryDO> catByName = categoryMapper.selectList(new LambdaQueryWrapperX<BarCategoryDO>())
                .stream().collect(Collectors.toMap(c -> c.getName().trim(), c -> c, (a, b) -> a));
        int nextCatSort = catByName.values().stream().mapToInt(c -> c.getSort() == null ? 0 : c.getSort()).max().orElse(0) + 10;

        // 按商品名聚合多规格 SKU 行，保留首次出现顺序
        Map<String, List<PreviewRow>> byProduct = new LinkedHashMap<>();
        for (PreviewRow r : rows) {
            String pname = String.valueOf(r.getData().get("productName"));
            byProduct.computeIfAbsent(pname, k -> new ArrayList<>()).add(r);
        }

        int productCount = 0;
        int skuCount = 0;
        int createdCats = 0;
        int prodSort = 100;

        for (Map.Entry<String, List<PreviewRow>> entry : byProduct.entrySet()) {
            List<PreviewRow> group = entry.getValue();
            Map<String, Object> first = group.get(0).getData();
            String catName = String.valueOf(first.get("categoryName"));
            BarCategoryDO cat = catByName.get(catName);
            if (cat == null) {
                cat = new BarCategoryDO();
                cat.setName(catName);
                cat.setSort(nextCatSort);
                nextCatSort += 10;
                cat.setAllowSale(true);
                cat.setAllowQrOrder(true);
                cat.setManageStockVisible(true);
                categoryMapper.insert(cat);
                catByName.put(catName, cat);
                createdCats++;
            }

            // 找出基准规格（unitRatio == 1）；若全部 > 1，则补一条非售基准规格保持 1打=12支 系统不变量
            PreviewRow defaultRow = group.stream()
                    .filter(r -> Integer.valueOf(1).equals(r.getData().get("unitRatio")))
                    .findFirst().orElse(null);
            Map<String, Object> baseData = defaultRow != null ? defaultRow.getData() : first;
            int storagePolicy = ((Number) baseData.get("storagePolicy")).intValue();
            int basePrice = ((Number) baseData.get("priceFen")).intValue();
            Integer baseCost = (Integer) baseData.get("costPriceFen");
            Integer storageDays = (Integer) baseData.get("storageDays");
            int productStatus = ((Number) baseData.get("productStatus")).intValue();
            String defaultUnit = defaultRow != null ? String.valueOf(baseData.get("skuName")) : "支";

            BarProductDO prod = new BarProductDO();
            prod.setCategoryId(cat.getId());
            prod.setProductType(BarProductDO.TYPE_SINGLE);
            prod.setName(entry.getKey());
            prod.setUnitName(defaultUnit);
            prod.setPrice(basePrice);
            prod.setCostPrice(baseCost);
            prod.setStoragePolicy(storagePolicy);
            prod.setCanStore(storagePolicy > 0);
            prod.setStorageDays(storageDays);
            prod.setCommissionable(true);
            prod.setCountOrderPerf(true);
            prod.setCountMktPerf(true);
            prod.setCountMinSpend(true);
            prod.setTrackInventory(true);
            prod.setManageStock(true);
            prod.setMemberPayPolicy(BarProductDO.MEMBER_PAY_ALL);
            prod.setStatus(productStatus);
            prod.setAllowSale(true);
            prod.setAllowQrOrder(true);
            prod.setIsNew(false);
            prod.setFeatured(false);
            prod.setStationId(BarProductDO.STATION_BAR);
            prod.setSort(prodSort);
            prodSort += 10;
            productMapper.insert(prod);
            productCount++;

            int skuSort = 10;
            if (defaultRow == null) {
                int ratio = Math.max(1, ((Number) first.get("unitRatio")).intValue());
                BarProductSkuDO autoBase = new BarProductSkuDO();
                autoBase.setProductId(prod.getId());
                autoBase.setName("支");
                autoBase.setUnitName("支");
                autoBase.setPrice(Math.max(0, basePrice / ratio));
                autoBase.setIsWholeBottle(storagePolicy > 0);
                autoBase.setIsDefault(true);
                autoBase.setSellable(false);
                autoBase.setUnitRatio(1);
                autoBase.setStatus(productStatus);
                autoBase.setSort(0);
                skuMapper.insert(autoBase);
                skuCount++;
            }

            boolean assignedDefault = (defaultRow == null);
            for (PreviewRow r : group) {
                Map<String, Object> d = r.getData();
                int ratio = ((Number) d.get("unitRatio")).intValue();
                boolean isDef = !assignedDefault && ratio == 1;
                if (isDef) assignedDefault = true;

                BarProductSkuDO sku = new BarProductSkuDO();
                sku.setProductId(prod.getId());
                String sname = String.valueOf(d.get("skuName"));
                sku.setName(sname);
                sku.setUnitName(sname);
                sku.setPrice(((Number) d.get("priceFen")).intValue());
                sku.setMemberPrice((Integer) d.get("memberPriceFen"));
                sku.setIsWholeBottle(storagePolicy > 0);
                sku.setIsDefault(isDef);
                sku.setSellable(true);
                sku.setUnitRatio(ratio);
                sku.setStatus(((Number) d.get("productStatus")).intValue());
                sku.setSort(skuSort);
                skuSort += 10;
                skuMapper.insert(sku);
                skuCount++;
            }
        }
        detail.put("createdCategories", createdCats);
        detail.put("createdProducts", productCount);
        detail.put("createdSkus", skuCount);
        return productCount;
    }

    /**
     * 【资金铁律】老店会员储值迁入：
     * - 实充本金与赠送金双桶独立落卡；totalTopup=0、totalSpend=0
     * - 仅写入 TYPE_MIGRATION_INIT(6) 独立流水（payMethod=null、shiftId=null、staffId=null、channelTxnNo=null、note="MIGRATION_INIT..."）
     * - 严禁写入 bar_payment、bar_pay_channel_txn 或 TYPE_TOPUP，绝不污染交班/看板营业实收/员工提成/每月6万免单口径！
     */
    private int commitMemberRows(List<PreviewRow> rows, String rid, Map<String, Object> detail) {
        Map<String, BarMemberLevelService.LevelItem> levelMap = memberLevelService.list().stream()
                .collect(Collectors.toMap(l -> l.levelCode().toUpperCase(Locale.ROOT), l -> l, (a, b) -> a));
        Long opId = SecurityFrameworkUtils.getLoginUserId();
        LocalDate bizToday = bizDayService.today();
        LocalDateTime now = LocalDateTime.now();
        String ridShort = BarExcelSecurity.sha256Hex(rid).substring(0, 20);

        int count = 0;
        int seq = 0;
        long totalPrincipalFen = 0L;
        long totalGiftFen = 0L;
        for (PreviewRow r : rows) {
            seq++;
            Map<String, Object> d = r.getData();
            String phone = String.valueOf(d.get("phone"));
            String name = String.valueOf(d.get("name"));
            String levelCode = String.valueOf(d.get("levelCode"));
            int principalFen = ((Number) d.get("principalFen")).intValue();
            int giftFen = ((Number) d.get("giftFen")).intValue();
            int points = ((Number) d.get("points")).intValue();
            String cardNo = StrUtil.trimToNull(String.valueOf(d.getOrDefault("cardNo", "")));
            String remark = StrUtil.trimToEmpty(String.valueOf(d.getOrDefault("remark", "")));

            BarMemberLevelService.LevelItem lv = levelMap.get(levelCode);
            BarMemberCardDO card = new BarMemberCardDO();
            card.setPhone(phone);
            card.setPhoneTail(phone.substring(phone.length() - 4));
            card.setCardNo(cardNo);
            card.setName(name);
            card.setPrincipalBalance(principalFen);
            card.setGiftBalance(giftFen);
            card.setTotalTopup(0);
            card.setTotalSpend(0);
            card.setPoints(points);
            card.setLevelCode(levelCode);
            card.setPriceType(lv == null ? 0 : lv.priceType());
            card.setDiscountRate(lv == null ? 100 : lv.discountRate());
            card.setStatus(BarMemberCardDO.STATUS_ON);
            memberCardMapper.insert(card);

            BarMemberTxnDO txn = new BarMemberTxnDO();
            txn.setCardId(card.getId());
            txn.setType(BarMemberTxnDO.TYPE_MIGRATION_INIT);
            txn.setPrincipalDelta(principalFen);
            txn.setGiftDelta(giftFen);
            txn.setPointsDelta(points);
            txn.setAfterPrincipal(principalFen);
            txn.setAfterGift(giftFen);
            txn.setAfterPoints(points);
            txn.setPayMethod(null);
            txn.setShiftId(null);
            txn.setStaffId(null);
            txn.setChannelTxnNo(null);
            txn.setUndone(false);
            txn.setUndoStatus(0);
            txn.setBizDate(bizToday);
            txn.setOperatorId(opId);
            txn.setOperatedAt(now);
            String rawNote = remark.isEmpty() ? "MIGRATION_INIT · 老店期初储值迁入" : "MIGRATION_INIT · " + remark;
            txn.setNote(rawNote.length() > 64 ? rawNote.substring(0, 64) : rawNote);
            txn.setRequestId("EXM:" + ridShort + ":" + seq);
            memberTxnMapper.insert(txn);

            count++;
            totalPrincipalFen += principalFen;
            totalGiftFen += giftFen;
        }
        detail.put("totalPrincipalFen", totalPrincipalFen);
        detail.put("totalGiftFen", totalGiftFen);
        return count;
    }

    /** 老店在存酒台账迁入：支持 0.5 支余瓶精度（如 2.5 → 2×remain=100 + 1×remain=50） */
    private int commitWineRows(List<PreviewRow> rows, String rid, Map<String, Object> detail) {
        Map<String, BarProductDO> prodByName = productMapper.selectList(new LambdaQueryWrapperX<BarProductDO>())
                .stream().collect(Collectors.toMap(p -> p.getName().trim(), p -> p, (a, b) -> a));
        Long opId = SecurityFrameworkUtils.getLoginUserId();
        LocalDate bizToday = bizDayService.today();
        LocalDateTime now = LocalDateTime.now();
        String batchRid = "EXW:" + BarExcelSecurity.sha256Hex(rid).substring(0, 24);
        String sig = BarExcelSecurity.sha256Hex(rid);

        int rowCount = 0;
        int bottleSeq = 0;
        int wholeBottles = 0;
        int halfBottles = 0;

        for (PreviewRow r : rows) {
            Map<String, Object> d = r.getData();
            String custName = String.valueOf(d.get("customerName"));
            String custPhone = String.valueOf(d.get("customerPhone"));
            String prodName = String.valueOf(d.get("productName"));
            int halfUnits = ((Number) d.get("halfUnits")).intValue();
            String specText = StrUtil.trimToNull(String.valueOf(d.getOrDefault("specText", "")));
            String locker = StrUtil.trimToNull(String.valueOf(d.getOrDefault("locker", "")));
            LocalDate expireAt = LocalDate.parse(String.valueOf(d.get("expireAt")), DATE_FMT);

            BarProductDO matched = prodByName.get(prodName);
            int whole = halfUnits / 2;
            boolean hasHalf = (halfUnits % 2) == 1;
            if (bottleSeq + whole + (hasHalf ? 1 : 0) > 5000) {
                throw invalidParamException("单次导入折合总瓶数不能超过 5000 瓶，请分批导入");
            }

            List<Integer> remains = new ArrayList<>(whole + (hasHalf ? 1 : 0));
            for (int i = 0; i < whole; i++) {
                remains.add(100);
                wholeBottles++;
            }
            if (hasHalf) {
                remains.add(50);
                halfBottles++;
            }

            for (int remain : remains) {
                bottleSeq++;
                BarWineDO wine = new BarWineDO();
                wine.setCustomerName(custName);
                wine.setCustomerPhone(custPhone);
                wine.setProductId(matched == null ? null : matched.getId());
                wine.setProductName(prodName);
                wine.setSpecText(specText);
                wine.setPicUrl(matched == null ? null : matched.getPicUrl());
                wine.setRemain(remain);
                wine.setLocker(locker);
                wine.setCardNo(generateUniqueWineCardNo());
                wine.setTakeCode(String.format("%06d", SECURE_RANDOM.nextInt(1_000_000)));
                wine.setStatus(BarWineDO.STATUS_STORED);
                wine.setStoredBy(opId);
                wine.setStoredAt(now);
                wine.setExpireAt(expireAt);
                wine.setPhoneMiss(0);
                wine.setCardMiss(0);
                wine.setRequestId(batchRid);
                wine.setBottleNo(bottleSeq);
                wine.setRequestSig(sig);
                wine.setAutoStockIn(false);
                wineMapper.insert(wine);

                BarWineLogDO wlog = new BarWineLogDO();
                wlog.setWineId(wine.getId());
                wlog.setType(BarWineLogDO.TYPE_STORE);
                wlog.setRemainAfter(remain);
                wlog.setNote("MIGRATION_INIT · 老店在存酒迁入");
                wlog.setOperatedBy(opId);
                wlog.setOperatedAt(now);
                wlog.setShiftId(null);
                wlog.setBizDate(bizToday);
                wineLogMapper.insert(wlog);
            }
            rowCount++;
        }
        detail.put("importedRows", rowCount);
        detail.put("createdBottles", bottleSeq);
        detail.put("wholeBottles", wholeBottles);
        detail.put("halfBottles", halfBottles);
        return bottleSeq;
    }

    private String generateUniqueWineCardNo() {
        for (int i = 0; i < 20; i++) {
            String no = "JK" + String.format("%06d", 100_000 + SECURE_RANDOM.nextInt(900_000));
            if (wineMapper.selectCount(new LambdaQueryWrapperX<BarWineDO>().eq(BarWineDO::getCardNo, no)) == 0) {
                return no;
            }
        }
        for (int i = 0; i < 10; i++) {
            String no = "JK" + String.format("%08d", 10_000_000 + SECURE_RANDOM.nextInt(90_000_000));
            if (wineMapper.selectCount(new LambdaQueryWrapperX<BarWineDO>().eq(BarWineDO::getCardNo, no)) == 0) {
                return no;
            }
        }
        throw invalidParamException("生成唯一酒卡号繁忙，请稍后重试");
    }

    // =========================================================================
    // 4. 三大迁店台账当前数据导出（全字段防公式注入 + 敏感权限脱敏）
    // =========================================================================

    public byte[] exportBizData(String rawType) {
        String biz = normalizeBizType(rawType);
        requireImportReadPerm(biz);
        boolean isOwner = permService.current().isOwner();
        boolean canSeeCost = stockService.canSeeStockCost();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ExcelWriter writer = FesodSheet.write(out).registerWriteHandler(new ColumnWidthMatchStyleStrategy()).build()) {
            switch (biz) {
                case BIZ_MENU -> {
                    Map<Long, String> catNames = categoryMapper.selectList(new LambdaQueryWrapperX<BarCategoryDO>())
                            .stream().collect(Collectors.toMap(BarCategoryDO::getId, BarCategoryDO::getName, (a, b) -> a));
                    List<BarProductDO> prods = productMapper.selectList(new LambdaQueryWrapperX<BarProductDO>()
                            .orderByAsc(BarProductDO::getSort).orderByAsc(BarProductDO::getId));
                    Map<Long, List<BarProductSkuDO>> skusByProd = skuMapper.selectList(new LambdaQueryWrapperX<BarProductSkuDO>()
                                    .orderByAsc(BarProductSkuDO::getSort).orderByAsc(BarProductSkuDO::getId))
                            .stream().collect(Collectors.groupingBy(BarProductSkuDO::getProductId));

                    List<List<String>> head = heads("分类名*", "商品名*", "规格名", "换算比例(如1打=12)",
                            "售价(元)*", "进价(元)", "会员价(元)", "存酒类型(不可存/仅整支/全部)", "存酒天数", "状态(在售/沽清/下架)");
                    List<List<Object>> rows = new ArrayList<>();
                    for (BarProductDO p : prods) {
                        String catName = BarExcelSecurity.escapeFormula(catNames.getOrDefault(p.getCategoryId(), "未分类"));
                        String pName = BarExcelSecurity.escapeFormula(p.getName());
                        Object costCell = (canSeeCost && p.getCostPrice() != null) ? BarExcelSecurity.fenToYuan(p.getCostPrice()) : "";
                        String storageLabel = storagePolicyLabel(p.getStoragePolicy());
                        Object daysCell = p.getStorageDays() == null ? "" : p.getStorageDays();
                        List<BarProductSkuDO> skus = skusByProd.getOrDefault(p.getId(), List.of());
                        if (skus.isEmpty()) {
                            rows.add(Arrays.asList(catName, pName, BarExcelSecurity.escapeFormula(StrUtil.blankToDefault(p.getUnitName(), "份")),
                                    1, BarExcelSecurity.fenToYuan(p.getPrice()), costCell, "", storageLabel, daysCell, productStatusLabel(p.getStatus())));
                        } else {
                            for (BarProductSkuDO s : skus) {
                                rows.add(Arrays.asList(catName, pName, BarExcelSecurity.escapeFormula(s.getName()),
                                        s.getUnitRatio() == null ? 1 : s.getUnitRatio(),
                                        BarExcelSecurity.fenToYuan(s.getPrice()),
                                        costCell,
                                        s.getMemberPrice() == null ? "" : BarExcelSecurity.fenToYuan(s.getMemberPrice()),
                                        storageLabel, daysCell, productStatusLabel(s.getStatus())));
                            }
                        }
                    }
                    writer.write(rows, FesodSheet.writerSheet(0, "酒单SKU导出").head(head).build());
                }
                case BIZ_MEMBER -> {
                    List<BarMemberCardDO> cards = memberCardMapper.selectList(new LambdaQueryWrapperX<BarMemberCardDO>()
                            .orderByDesc(BarMemberCardDO::getId));
                    List<List<String>> head = heads("手机号", "会员姓名", "会员等级", "实充本金余额(元)", "赠送金余额(元)",
                            "余额合计(元)", "积分", "自定义卡号", "状态");
                    List<List<Object>> rows = new ArrayList<>();
                    for (BarMemberCardDO c : cards) {
                        int prin = nz(c.getPrincipalBalance());
                        int gift = nz(c.getGiftBalance());
                        rows.add(Arrays.asList(
                                isOwner ? BarExcelSecurity.escapeFormula(c.getPhone()) : BarExcelSecurity.maskPhone(c.getPhone()),
                                BarExcelSecurity.escapeFormula(c.getName()),
                                BarExcelSecurity.escapeFormula(StrUtil.blankToDefault(c.getLevelCode(), "V0")),
                                BarExcelSecurity.fenToYuan(prin),
                                BarExcelSecurity.fenToYuan(gift),
                                BarExcelSecurity.fenToYuan((long) prin + gift),
                                nz(c.getPoints()),
                                BarExcelSecurity.escapeFormula(StrUtil.nullToEmpty(c.getCardNo())),
                                Integer.valueOf(BarMemberCardDO.STATUS_ON).equals(c.getStatus()) ? "正常" : "停用"
                        ));
                    }
                    writer.write(rows, FesodSheet.writerSheet(0, "会员储值导出").head(head).build());
                }
                case BIZ_WINE -> {
                    List<BarWineDO> wines = wineMapper.selectList(new LambdaQueryWrapperX<BarWineDO>()
                            .eq(BarWineDO::getStatus, BarWineDO.STATUS_STORED)
                            .orderByAsc(BarWineDO::getExpireAt).orderByDesc(BarWineDO::getId));
                    List<List<String>> head = heads("酒卡号", "客人姓名", "手机号", "酒水名称", "规格/说明",
                            "余量(%)", "折合支数", "酒柜格号", "到期日期");
                    List<List<Object>> rows = new ArrayList<>();
                    for (BarWineDO w : wines) {
                        int remain = w.getRemain() == null ? 100 : w.getRemain();
                        rows.add(Arrays.asList(
                                BarExcelSecurity.escapeFormula(StrUtil.nullToEmpty(w.getCardNo())),
                                BarExcelSecurity.escapeFormula(w.getCustomerName()),
                                isOwner ? BarExcelSecurity.escapeFormula(w.getCustomerPhone()) : BarExcelSecurity.maskPhone(w.getCustomerPhone()),
                                BarExcelSecurity.escapeFormula(w.getProductName()),
                                BarExcelSecurity.escapeFormula(StrUtil.nullToEmpty(w.getSpecText())),
                                remain,
                                BigDecimal.valueOf(remain, 2),
                                BarExcelSecurity.escapeFormula(StrUtil.nullToEmpty(w.getLocker())),
                                w.getExpireAt() == null ? "" : w.getExpireAt().toString()
                        ));
                    }
                    writer.write(rows, FesodSheet.writerSheet(0, "在存酒台账导出").head(head).build());
                }
            }
        }
        return out.toByteArray();
    }

    // =========================================================================
    // 5. 四大财务对账 .xlsx 一键导出
    // =========================================================================

    /** ① 月度营业实收与收款渠道/退款对账总表（3 页：月度日汇总 / 收款明细 / 退款明细） */
    public byte[] exportMonthlyRevenue(String monthStr) {
        permService.requireSeeSales();
        YearMonth ym = parseYearMonth(monthStr);
        LocalDate from = ym.atDay(1);
        LocalDate to = ym.atEndOfMonth();

        List<BarPaymentDO> payments = paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED)
                .ge(BarPaymentDO::getBizDate, from).le(BarPaymentDO::getBizDate, to)
                .orderByAsc(BarPaymentDO::getBizDate).orderByAsc(BarPaymentDO::getId));
        List<BarRefundDO> refunds = refundMapper.selectList(new LambdaQueryWrapperX<BarRefundDO>()
                .ge(BarRefundDO::getBizDate, from).le(BarRefundDO::getBizDate, to)
                .orderByAsc(BarRefundDO::getBizDate).orderByAsc(BarRefundDO::getId));
        List<BarOrderSettleDO> settles = settleMapper.selectList(new LambdaQueryWrapperX<BarOrderSettleDO>()
                .ge(BarOrderSettleDO::getBizDate, from).le(BarOrderSettleDO::getBizDate, to));
        // 仅统计真实 TYPE_TOPUP / TYPE_UNDO 的实充本金，严禁计入 TYPE_MIGRATION_INIT
        List<BarMemberTxnDO> topups = memberTxnMapper.selectList(new LambdaQueryWrapperX<BarMemberTxnDO>()
                .in(BarMemberTxnDO::getType, List.of(BarMemberTxnDO.TYPE_TOPUP, BarMemberTxnDO.TYPE_UNDO))
                .ge(BarMemberTxnDO::getBizDate, from).le(BarMemberTxnDO::getBizDate, to));

        Map<LocalDate, DailyRev> daily = new TreeMap<>();
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
            daily.put(d, new DailyRev());
        }
        for (BarOrderSettleDO s : settles) {
            DailyRev dr = daily.get(s.getBizDate());
            if (dr != null) dr.orders += BarSettleService.sign(s);
        }
        for (BarPaymentDO p : payments) {
            DailyRev dr = daily.get(p.getBizDate());
            if (dr == null) continue;
            int amt = nz(p.getAmount());
            int m = nz(p.getMethod());
            if (m == BarPaymentDO.METHOD_MEMBER) {
                dr.memberSpend += amt;
            } else if (!p.countsInRevenue()) {
                dr.nonRev += amt;
            } else {
                switch (m) {
                    case BarPaymentDO.METHOD_WECHAT -> dr.wechat += amt;
                    case BarPaymentDO.METHOD_ALIPAY -> dr.alipay += amt;
                    case BarPaymentDO.METHOD_CASH -> dr.cash += amt;
                    case BarPaymentDO.METHOD_GROUPON -> dr.groupon += amt;
                    default -> dr.otherRev += amt;
                }
            }
        }
        for (BarRefundDO r : refunds) {
            DailyRev dr = daily.get(r.getBizDate());
            if (dr == null) continue;
            int amt = nz(r.getAmount());
            dr.refundCount++;
            dr.refundTotal += amt;
            int m = nz(r.getMethod());
            if (m == BarPaymentDO.METHOD_MEMBER) {
                dr.memberSpend -= amt;
            } else if (!r.countsInRevenue()) {
                dr.nonRev -= amt;
            } else {
                switch (m) {
                    case BarPaymentDO.METHOD_WECHAT -> dr.wechat -= amt;
                    case BarPaymentDO.METHOD_ALIPAY -> dr.alipay -= amt;
                    case BarPaymentDO.METHOD_CASH -> dr.cash -= amt;
                    case BarPaymentDO.METHOD_GROUPON -> dr.groupon -= amt;
                    default -> dr.otherRev -= amt;
                }
            }
        }
        for (BarMemberTxnDO t : topups) {
            DailyRev dr = daily.get(t.getBizDate());
            if (dr != null) dr.memberTopup += nz(t.getPrincipalDelta());
        }

        List<List<String>> h1 = heads("营业日", "结清订单数", "营业实收(元·不含扣卡)", "微信净收(元)", "支付宝净收(元)",
                "现金净收(元)", "团购券净收(元)", "其他实收(元)", "非实收/优惠(元·单列)", "会员卡扣款(元·单列)", "退款笔数", "退款总额(元)", "会员实充本金(元·不含迁入)");
        List<List<Object>> r1 = new ArrayList<>();
        DailyRev sum = new DailyRev();
        for (Map.Entry<LocalDate, DailyRev> e : daily.entrySet()) {
            DailyRev dr = e.getValue();
            long cashNet = dr.netCashRev();
            r1.add(Arrays.asList(e.getKey().toString(), dr.orders, BarExcelSecurity.fenToYuan(cashNet),
                    BarExcelSecurity.fenToYuan(dr.wechat), BarExcelSecurity.fenToYuan(dr.alipay),
                    BarExcelSecurity.fenToYuan(dr.cash), BarExcelSecurity.fenToYuan(dr.groupon),
                    BarExcelSecurity.fenToYuan(dr.otherRev), BarExcelSecurity.fenToYuan(dr.nonRev),
                    BarExcelSecurity.fenToYuan(dr.memberSpend), dr.refundCount,
                    BarExcelSecurity.fenToYuan(dr.refundTotal), BarExcelSecurity.fenToYuan(dr.memberTopup)));
            sum.add(dr);
        }
        r1.add(Arrays.asList("月度合计", sum.orders, BarExcelSecurity.fenToYuan(sum.netCashRev()),
                BarExcelSecurity.fenToYuan(sum.wechat), BarExcelSecurity.fenToYuan(sum.alipay),
                BarExcelSecurity.fenToYuan(sum.cash), BarExcelSecurity.fenToYuan(sum.groupon),
                BarExcelSecurity.fenToYuan(sum.otherRev), BarExcelSecurity.fenToYuan(sum.nonRev),
                BarExcelSecurity.fenToYuan(sum.memberSpend), sum.refundCount,
                BarExcelSecurity.fenToYuan(sum.refundTotal), BarExcelSecurity.fenToYuan(sum.memberTopup)));

        Map<Long, String> names = new HashMap<>();
        List<List<String>> h2 = heads("营业日", "到账时间", "订单号", "收款方式", "金额(元)", "已退金额(元)", "团购/券码", "收款人", "备注");
        List<List<Object>> r2 = new ArrayList<>();
        for (BarPaymentDO p : payments) {
            r2.add(Arrays.asList(
                    p.getBizDate() == null ? "" : p.getBizDate().toString(),
                    p.getPaidAt() == null ? "" : p.getPaidAt().format(DT_FMT),
                    p.getOrderId() == null ? "" : p.getOrderId(),
                    BarExcelSecurity.escapeFormula(BarPayMethodService.displayName(p.getPayMethodName(), p.getMethod(), p.getGrouponPlatform())),
                    BarExcelSecurity.fenToYuan(p.getAmount()),
                    BarExcelSecurity.fenToYuan(p.getRefundedAmount()),
                    BarExcelSecurity.escapeFormula(StrUtil.nullToEmpty(p.getGrouponName())
                            + (StrUtil.isNotBlank(p.getCouponCode()) ? " [" + p.getCouponCode() + "]" : "")),
                    BarExcelSecurity.escapeFormula(staffName(names, p.getReceivedBy())),
                    BarExcelSecurity.escapeFormula(StrUtil.nullToEmpty(p.getRemark()))
            ));
        }

        List<List<String>> h3 = heads("营业日", "退款时间", "订单号", "原路方式", "退款金额(元)", "是否结清后", "退款原因", "操作人");
        List<List<Object>> r3 = new ArrayList<>();
        for (BarRefundDO r : refunds) {
            r3.add(Arrays.asList(
                    r.getBizDate() == null ? "" : r.getBizDate().toString(),
                    r.getRefundedAt() == null ? "" : r.getRefundedAt().format(DT_FMT),
                    r.getOrderId() == null ? "" : r.getOrderId(),
                    BarExcelSecurity.escapeFormula(BarPayMethodService.displayName(r.getPayMethodName(), r.getMethod(), null)),
                    BarExcelSecurity.fenToYuan(r.getAmount()),
                    Boolean.TRUE.equals(r.getAfterSettle()) ? "结清后" : "结清前",
                    BarExcelSecurity.escapeFormula(StrUtil.nullToEmpty(r.getReason())),
                    BarExcelSecurity.escapeFormula(staffName(names, r.getRefundedBy()))
            ));
        }

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ExcelWriter writer = FesodSheet.write(out).registerWriteHandler(new ColumnWidthMatchStyleStrategy()).build()) {
            writer.write(r1, FesodSheet.writerSheet(0, "月度营业汇总").head(h1).build());
            writer.write(r2, FesodSheet.writerSheet(1, "收款通道明细").head(h2).build());
            writer.write(r3, FesodSheet.writerSheet(2, "退款明细").head(h3).build());
        }
        return out.toByteArray();
    }

    /** ② 交班盲盘与现金收支明细表（2 页：交班盲盘总表 / 现金支出明细） */
    public byte[] exportShiftBlind(String monthStr, LocalDate fromDate, LocalDate toDate) {
        BarPermService.Perms perms = permService.current();
        if (!perms.isCanSeeSales() && !perms.isCanShift()) {
            throw exception(PERM_DENIED, "查看交班记录与盲盘导出");
        }
        LocalDate from;
        LocalDate to;
        if (fromDate != null && toDate != null) {
            if (fromDate.isAfter(toDate)) throw invalidParamException("开始日期不能晚于结束日期");
            int maxSpan = effectiveExportMaxSpanDays();
            if (ChronoUnit.DAYS.between(fromDate, toDate) > maxSpan) {
                throw invalidParamException("单次导出时间跨度不能超过 " + maxSpan + " 天");
            }
            from = fromDate;
            to = toDate;
        } else {
            YearMonth ym = parseYearMonth(monthStr);
            from = ym.atDay(1);
            to = ym.atEndOfMonth();
        }
        boolean isOwner = perms.isOwner();
        List<BarShiftDO> shifts = shiftMapper.selectList(new LambdaQueryWrapperX<BarShiftDO>()
                .ge(BarShiftDO::getBizDate, from).le(BarShiftDO::getBizDate, to)
                .orderByDesc(BarShiftDO::getId));
        List<BarCashExpenseDO> expenses = cashExpenseMapper.selectList(new LambdaQueryWrapperX<BarCashExpenseDO>()
                .ge(BarCashExpenseDO::getBizDate, from).le(BarCashExpenseDO::getBizDate, to)
                .orderByDesc(BarCashExpenseDO::getId));

        Map<Long, String> names = new HashMap<>();
        List<List<String>> h1 = heads("班次ID", "营业日", "状态", "盲盘状态", "开班时间", "交班时间", "交班人",
                "备用金(元)", "现金实收(元)", "现金充卡(元)", "现金退款(元)", "现金支出(元)", "应有现金(元)", "实点现金(元)", "现金差额(元)", "本班净实收(元)");
        List<List<Object>> r1 = new ArrayList<>();
        for (BarShiftDO s : shifts) {
            BarShiftDO.Report rep = s.getReport();
            boolean hideBlind = Boolean.TRUE.equals(s.getAcceptPending()) && !isOwner;
            Object cashInCell = hideBlind ? "盲盘待验收"
                    : (rep == null ? "" : BarExcelSecurity.fenToYuan(rep.getCashIn()));
            Object cashTopupCell = hideBlind ? "盲盘待验收"
                    : (rep == null ? "" : BarExcelSecurity.fenToYuan(rep.getCashTopup()));
            Object cashRefundCell = hideBlind ? "盲盘待验收"
                    : (rep == null ? "" : BarExcelSecurity.fenToYuan(rep.getCashRefund()));
            Object cashExpenseCell = hideBlind ? "盲盘待验收"
                    : (rep == null ? "" : BarExcelSecurity.fenToYuan(rep.getCashExpense()));
            Object cashExpectedCell = hideBlind ? "盲盘待验收"
                    : (rep == null ? "" : BarExcelSecurity.fenToYuan(rep.getCashExpected()));
            Object cashDiffCell = hideBlind ? "盲盘待验收"
                    : (s.getCashDiff() == null ? "" : BarExcelSecurity.fenToYuan(s.getCashDiff()));
            Object receivedCell = hideBlind ? "盲盘待验收"
                    : (s.getReceivedAmount() == null ? "" : BarExcelSecurity.fenToYuan(s.getReceivedAmount()));
            String blindLabel = Boolean.TRUE.equals(s.getBlind())
                    ? (Boolean.TRUE.equals(s.getAcceptPending()) ? "盲盘·待老板验收" : "盲盘·已验收") : "明盘";
            r1.add(Arrays.asList(
                    s.getId(),
                    s.getBizDate() == null ? "" : s.getBizDate().toString(),
                    Integer.valueOf(BarShiftDO.STATUS_OPEN).equals(s.getStatus()) ? "进行中" : "已交班",
                    blindLabel,
                    s.getOpenedAt() == null ? "" : s.getOpenedAt().format(DT_FMT),
                    s.getClosedAt() == null ? "" : s.getClosedAt().format(DT_FMT),
                    BarExcelSecurity.escapeFormula(staffName(names, s.getClosedBy() != null ? s.getClosedBy() : s.getOpenedBy())),
                    BarExcelSecurity.fenToYuan(s.getFloatAmount()),
                    cashInCell,
                    cashTopupCell,
                    cashRefundCell,
                    cashExpenseCell,
                    cashExpectedCell,
                    s.getCashCounted() == null ? "" : BarExcelSecurity.fenToYuan(s.getCashCounted()),
                    cashDiffCell,
                    receivedCell
            ));
        }

        List<List<String>> h2 = heads("记录ID", "班次ID", "营业日", "记账时间", "支出类别", "支出金额(元)", "说明", "经手人", "是否已删");
        List<List<Object>> r2 = new ArrayList<>();
        for (BarCashExpenseDO ex : expenses) {
            r2.add(Arrays.asList(
                    ex.getId(),
                    ex.getShiftId() == null ? "" : ex.getShiftId(),
                    ex.getBizDate() == null ? "" : ex.getBizDate().toString(),
                    ex.getSpentAt() == null ? "" : ex.getSpentAt().format(DT_FMT),
                    cashCategoryLabel(ex.getCategory()),
                    BarExcelSecurity.fenToYuan(ex.getAmount()),
                    BarExcelSecurity.escapeFormula(StrUtil.nullToEmpty(ex.getNote())),
                    BarExcelSecurity.escapeFormula(staffName(names, ex.getSpentBy())),
                    ex.getRemovedAt() != null ? "已删除(" + ex.getRemovedAt().format(DT_FMT) + ")" : "有效"
            ));
        }

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ExcelWriter writer = FesodSheet.write(out).registerWriteHandler(new ColumnWidthMatchStyleStrategy()).build()) {
            writer.write(r1, FesodSheet.writerSheet(0, "交班盲盘总表").head(h1).build());
            writer.write(r2, FesodSheet.writerSheet(1, "现金支出明细").head(h2).build());
        }
        return out.toByteArray();
    }

    /** ③ 进销存 11 类单据、库存台账与盘点盈亏差异表（3 页） */
    public byte[] exportInventory(LocalDate fromDate, LocalDate toDate) {
        stockService.requireStockAccess();
        boolean seeCost = stockService.canSeeStockCost();
        LocalDate today = bizDayService.today();
        LocalDate from = fromDate != null ? fromDate : today.withDayOfMonth(1);
        LocalDate to = toDate != null ? toDate : today;
        if (from.isAfter(to)) throw invalidParamException("开始日期不能晚于结束日期");
        int maxSpan = effectiveExportMaxSpanDays();
        if (ChronoUnit.DAYS.between(from, to) > maxSpan) {
            throw invalidParamException("单次导出时间跨度不能超过 " + maxSpan + " 天");
        }

        BarStockService.StockOverviewVO overview = stockService.overview(null, null, null, false, false);
        List<BarStockDocDO> docs = stockDocMapper.selectList(new LambdaQueryWrapperX<BarStockDocDO>()
                .ge(BarStockDocDO::getBizDate, from).le(BarStockDocDO::getBizDate, to)
                .orderByDesc(BarStockDocDO::getId));
        Map<Long, List<BarStockDocItemDO>> itemsByDoc = docs.isEmpty() ? Map.of()
                : stockDocItemMapper.selectList(new LambdaQueryWrapperX<BarStockDocItemDO>()
                        .in(BarStockDocItemDO::getDocId, docs.stream().map(BarStockDocDO::getId).toList()))
                .stream().collect(Collectors.groupingBy(BarStockDocItemDO::getDocId));
        BarStockService.CheckVarianceReportVO variance = stockService.checkVarianceAnalysis(null, from, to, "all", null);

        List<List<String>> h1 = heads("商品名", "分类", "基准单位", "当前库存", "预警阈值", "负库存", "加权均价(元)", "库存估值(元)", "供应商");
        List<List<Object>> r1 = new ArrayList<>();
        for (BarStockService.StockItemRow it : overview.getItems()) {
            long qty = it.getQty() == null ? 0L : it.getQty();
            Object avgCost = seeCost && it.getAvgCostFen() != null ? BarExcelSecurity.fenToYuan(it.getAvgCostFen()) : "";
            Object val = seeCost && it.getAvgCostFen() != null ? BarExcelSecurity.fenToYuan(qty * it.getAvgCostFen()) : "";
            r1.add(Arrays.asList(
                    BarExcelSecurity.escapeFormula(it.getProductName()),
                    BarExcelSecurity.escapeFormula(StrUtil.nullToEmpty(it.getCategoryName())),
                    BarExcelSecurity.escapeFormula(StrUtil.nullToEmpty(it.getUnitName())),
                    qty,
                    it.getStockWarnQty() == null ? "" : it.getStockWarnQty(),
                    Boolean.TRUE.equals(it.getNegative()) ? "是" : "否",
                    avgCost,
                    val,
                    BarExcelSecurity.escapeFormula(StrUtil.nullToEmpty(it.getSupplierName()))
            ));
        }

        Map<Long, String> names = new HashMap<>();
        List<List<String>> h2 = heads("单据编号", "单据类型", "业务日期", "审核状态", "商品名称", "单位", "单据数量", "折合基准量",
                "单价(元)", "行小计(元)", "供应商", "制单人", "审核人", "备注");
        List<List<Object>> r2 = new ArrayList<>();
        for (BarStockDocDO d : docs) {
            String stLabel = d.getStatus() == null ? "" : switch (d.getStatus()) {
                case BarStockDocDO.STATUS_PENDING -> "待审核";
                case BarStockDocDO.STATUS_APPROVED -> "已审核";
                case BarStockDocDO.STATUS_CANCELED -> "已作废";
                default -> String.valueOf(d.getStatus());
            };
            String typeLabel = d.getDocType() + " · " + BarStockService.docTypeLabel(d.getDocType());
            String creator = staffName(names, d.getCreatedBy());
            String auditor = d.getAuditedBy() == null ? "" : staffName(names, d.getAuditedBy());
            List<BarStockDocItemDO> ditems = itemsByDoc.getOrDefault(d.getId(), List.of());
            if (ditems.isEmpty()) {
                r2.add(Arrays.asList(BarExcelSecurity.escapeFormula(d.getDocNo()), typeLabel,
                        d.getBizDate() == null ? "" : d.getBizDate().toString(), stLabel,
                        "", "", 0, 0, "", seeCost ? BarExcelSecurity.fenToYuan(d.getTotalAmountFen()) : "",
                        BarExcelSecurity.escapeFormula(StrUtil.nullToEmpty(d.getSupplierName())),
                        BarExcelSecurity.escapeFormula(creator), BarExcelSecurity.escapeFormula(auditor),
                        BarExcelSecurity.escapeFormula(StrUtil.nullToEmpty(d.getRemark()))));
            } else {
                for (BarStockDocItemDO it : ditems) {
                    r2.add(Arrays.asList(
                            BarExcelSecurity.escapeFormula(d.getDocNo()),
                            typeLabel,
                            d.getBizDate() == null ? "" : d.getBizDate().toString(),
                            stLabel,
                            BarExcelSecurity.escapeFormula(it.getProductName()),
                            BarExcelSecurity.escapeFormula(StrUtil.nullToEmpty(it.getUnitName())),
                            it.getQty() == null ? 0L : it.getQty(),
                            it.getBaseQty() == null ? 0L : it.getBaseQty(),
                            seeCost && it.getUnitPriceFen() != null ? BarExcelSecurity.fenToYuan(it.getUnitPriceFen()) : "",
                            seeCost && it.getTotalPriceFen() != null ? BarExcelSecurity.fenToYuan(it.getTotalPriceFen()) : "",
                            BarExcelSecurity.escapeFormula(StrUtil.nullToEmpty(d.getSupplierName())),
                            BarExcelSecurity.escapeFormula(creator),
                            BarExcelSecurity.escapeFormula(auditor),
                            BarExcelSecurity.escapeFormula(StrUtil.nullToEmpty(d.getRemark()))
                    ));
                }
            }
        }

        List<List<String>> h3 = heads("盘点单号", "营业日", "分类", "商品名", "单位", "账面库存", "实盘库存", "盈亏差异", "单位成本(元)", "成本差异(元)");
        List<List<Object>> r3 = new ArrayList<>();
        for (BarStockService.CheckVarianceRow vr : variance.getRows()) {
            r3.add(Arrays.asList(
                    BarExcelSecurity.escapeFormula(vr.getDocNo()),
                    StrUtil.nullToEmpty(vr.getBizDate()),
                    BarExcelSecurity.escapeFormula(StrUtil.nullToEmpty(vr.getCategoryName())),
                    BarExcelSecurity.escapeFormula(vr.getProductName()),
                    BarExcelSecurity.escapeFormula(StrUtil.nullToEmpty(vr.getUnitName())),
                    vr.getBookQty(),
                    vr.getActualQty(),
                    vr.getDiffQty(),
                    seeCost && vr.getUnitCostFen() != null ? BarExcelSecurity.fenToYuan(vr.getUnitCostFen()) : "",
                    seeCost && vr.getCostDiffFen() != null ? BarExcelSecurity.fenToYuan(vr.getCostDiffFen()) : ""
            ));
        }

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ExcelWriter writer = FesodSheet.write(out).registerWriteHandler(new ColumnWidthMatchStyleStrategy()).build()) {
            writer.write(r1, FesodSheet.writerSheet(0, "当前库存台账").head(h1).build());
            writer.write(r2, FesodSheet.writerSheet(1, "进销存11类单据明细").head(h2).build());
            writer.write(r3, FesodSheet.writerSheet(2, "盘点盈亏差异表").head(h3).build());
        }
        return out.toByteArray();
    }

    /** ④ 员工月度有效业绩与提成核算表（2 页：业绩与提成表 / 退款扣回与反结账明细，全字段公式转义） */
    public byte[] exportMonthlyCommission(String monthStr) {
        moduleService.require(BarModules.PERF);
        permService.requireSeeBooks();
        YearMonth ym = parseYearMonth(monthStr);
        LocalDate today = bizDayService.today();
        YearMonth current = YearMonth.from(today);
        DateRange range = ym.equals(current) ? new DateRange(ym.atDay(1), today) : BarBizDayService.monthRange(ym);
        BarPerfService.Sheet sheet = perfService.sheet(range);
        List<Long> roster = perfService.rosterOf(ym);

        Map<Long, String> names = new HashMap<>();
        BarPerfService.Line total = new BarPerfService.Line();
        List<Map.Entry<Long, BarPerfService.Line>> entries = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        sheet.getLines().forEach((uid, line) -> {
            seen.add(uid);
            entries.add(Map.entry(uid, line));
            total.setOrderCount(total.getOrderCount() + line.getOrderCount());
            total.setGrossAmount(total.getGrossAmount() + line.getGrossAmount());
            total.setRefundAmount(total.getRefundAmount() + line.getRefundAmount());
            total.setReopenAmount(total.getReopenAmount() + line.getReopenAmount());
            total.setTopupAmount(total.getTopupAmount() + line.getTopupAmount());
            total.setRateCommission(total.getRateCommission() + line.getRateCommission());
            total.setFixedQuantity(total.getFixedQuantity() + line.getFixedQuantity());
            total.setFixedCommission(total.getFixedCommission() + line.getFixedCommission());
            total.setSetQuantity(total.getSetQuantity() + line.getSetQuantity());
            total.setSetCommission(total.getSetCommission() + line.getSetCommission());
            total.setPromoQuantity(total.getPromoQuantity() + line.getPromoQuantity());
            total.setPromoCommission(total.getPromoCommission() + line.getPromoCommission());
            total.setClawback(total.getClawback() + line.getClawback());
            total.setReopenCommission(total.getReopenCommission() + line.getReopenCommission());
            total.setTopupCommission(total.getTopupCommission() + line.getTopupCommission());
        });
        for (Long uid : roster) {
            if (seen.add(uid)) {
                entries.add(Map.entry(uid, new BarPerfService.Line()));
            }
        }
        entries.sort(Comparator.comparing((Map.Entry<Long, BarPerfService.Line> e) -> Objects.equals(e.getKey(), BarPerfService.SELF_ORDER) ? 1 : 0)
                .thenComparing(Comparator.comparingInt((Map.Entry<Long, BarPerfService.Line> e) -> e.getValue().getAmount()).reversed())
                .thenComparing(Map.Entry::getKey));

        List<List<String>> h1 = heads("员工", "有效单数", "结清业绩(元)", "退款扣回业绩(元)", "反结账冲回(元)", "充值业绩(元)", "净有效业绩(元)",
                "比例提成(元)", "指定酒款份数", "指定酒款提成(元)", "套餐份数", "套餐提成(元)", "促销份数", "促销提成(元)",
                "退款扣回提成(元)", "反结账冲回提成(元)", "充值提成(元)", "应付提成合计(元)", "备注");
        List<List<Object>> r1 = new ArrayList<>();
        for (Map.Entry<Long, BarPerfService.Line> e : entries) {
            BarPerfService.Line l = e.getValue();
            String nm = Objects.equals(e.getKey(), BarPerfService.SELF_ORDER) ? "客人自助" : staffName(names, e.getKey());
            r1.add(Arrays.asList(
                    BarExcelSecurity.escapeFormula(nm),
                    l.getOrderCount(),
                    BarExcelSecurity.fenToYuan(l.getGrossAmount()),
                    BarExcelSecurity.fenToYuan(l.getRefundAmount()),
                    BarExcelSecurity.fenToYuan(l.getReopenAmount()),
                    BarExcelSecurity.fenToYuan(l.getTopupAmount()),
                    BarExcelSecurity.fenToYuan(l.getAmount()),
                    BarExcelSecurity.fenToYuan(l.getRateCommission()),
                    l.getFixedQuantity(),
                    BarExcelSecurity.fenToYuan(l.getFixedCommission()),
                    l.getSetQuantity(),
                    BarExcelSecurity.fenToYuan(l.getSetCommission()),
                    l.getPromoQuantity(),
                    BarExcelSecurity.fenToYuan(l.getPromoCommission()),
                    BarExcelSecurity.fenToYuan(l.getClawback()),
                    BarExcelSecurity.fenToYuan(l.getReopenCommission()),
                    BarExcelSecurity.fenToYuan(l.getTopupCommission()),
                    BarExcelSecurity.fenToYuan(l.getCommission()),
                    l.isOwner() ? "店主不计提成" : ""
            ));
        }
        r1.add(Arrays.asList(
                "合计", total.getOrderCount(),
                BarExcelSecurity.fenToYuan(total.getGrossAmount()),
                BarExcelSecurity.fenToYuan(total.getRefundAmount()),
                BarExcelSecurity.fenToYuan(total.getReopenAmount()),
                BarExcelSecurity.fenToYuan(total.getTopupAmount()),
                BarExcelSecurity.fenToYuan(total.getAmount()),
                BarExcelSecurity.fenToYuan(total.getRateCommission()),
                total.getFixedQuantity(),
                BarExcelSecurity.fenToYuan(total.getFixedCommission()),
                total.getSetQuantity(),
                BarExcelSecurity.fenToYuan(total.getSetCommission()),
                total.getPromoQuantity(),
                BarExcelSecurity.fenToYuan(total.getPromoCommission()),
                BarExcelSecurity.fenToYuan(total.getClawback()),
                BarExcelSecurity.fenToYuan(total.getReopenCommission()),
                BarExcelSecurity.fenToYuan(total.getTopupCommission()),
                BarExcelSecurity.fenToYuan(total.getCommission()), ""
        ));

        List<List<String>> h2 = heads("时间", "桌号", "结清时间", "员工", "扣回业绩(元)", "扣回提成(元)", "原因");
        List<List<Object>> r2 = new ArrayList<>();
        for (BarPerfService.Deduction d : sheet.getDeductions()) {
            r2.add(Arrays.asList(
                    d.getRefundedAt() == null ? "" : d.getRefundedAt().format(DT_FMT),
                    BarExcelSecurity.escapeFormula(StrUtil.nullToEmpty(d.getTableNo())),
                    d.getClosedAt() == null ? "" : d.getClosedAt().format(DT_FMT),
                    BarExcelSecurity.escapeFormula(staffName(names, d.getUserId())),
                    BarExcelSecurity.fenToYuan(d.getAmount()),
                    BarExcelSecurity.fenToYuan(d.getCommission()),
                    BarExcelSecurity.escapeFormula(StrUtil.nullToEmpty(d.getReason()))
            ));
        }

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ExcelWriter writer = FesodSheet.write(out).registerWriteHandler(new ColumnWidthMatchStyleStrategy()).build()) {
            writer.write(r1, FesodSheet.writerSheet(0, "月度业绩与提成").head(h1).build());
            writer.write(r2, FesodSheet.writerSheet(1, "退款扣回与反结账明细").head(h2).build());
        }
        return out.toByteArray();
    }

    // =========================================================================
    // 内部工具与权限校验
    // =========================================================================

    private void requireImportReadPerm(String biz) {
        if (BIZ_MEMBER.equals(biz)) {
            moduleService.requireMemberReadOrSpend();
        } else if (BIZ_WINE.equals(biz)) {
            moduleService.require(BarModules.WINE);
        }
        BarPermService.Perms p = permService.current();
        if (p == null) {
            throw exception(PERM_DENIED, "导表与数据导出(" + bizLabel(biz) + ")");
        }
        if (p.isOwner() || p.isCanSeeBooks()
                || (BIZ_MENU.equals(biz) ? permService.canModule("goods") : p.isCanAdmin())) {
            return;
        }
        throw exception(PERM_DENIED, "导表与数据导出(" + bizLabel(biz) + ")");
    }

    private void requireImportWritePerm(String biz) {
        if (BIZ_MEMBER.equals(biz)) {
            moduleService.require(BarModules.MEMBER);
            // 期初储值余额迁入直接赋予会员本金与赠金，仅限门店店主
            permService.requireOwner("老店会员储值迁入");
            return;
        }
        if (BIZ_WINE.equals(biz)) {
            moduleService.require(BarModules.WINE);
        }
        BarPermService.Perms p = permService.current();
        boolean allowed = BIZ_MENU.equals(biz)
                ? (p != null && !p.isReadOnly() && permService.canModule("goods"))
                : permService.canAdmin();
        if (!allowed) {
            throw exception(PERM_DENIED, "批量迁店导入(" + bizLabel(biz) + ")");
        }
    }

    private static String normalizeBizType(String raw) {
        String s = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        if (BIZ_MENU.equals(s) || BIZ_MEMBER.equals(s) || BIZ_WINE.equals(s)) {
            return s;
        }
        throw invalidParamException("导表类型仅支持 menu / member / wine");
    }

    private static String bizLabel(String biz) {
        return switch (biz) {
            case BIZ_MENU -> "酒单SKU";
            case BIZ_MEMBER -> "老店会员储值";
            case BIZ_WINE -> "老店在存酒";
            default -> biz;
        };
    }

    private static LocalDate parseFlexDate(String s) {
        try {
            return LocalDate.parse(s, DATE_FMT);
        } catch (DateTimeParseException ignored) {
            return LocalDate.parse(s, DateTimeFormatter.ofPattern("yyyy-M-d"));
        }
    }

    private YearMonth parseYearMonth(String monthStr) {
        LocalDate today = bizDayService.today();
        YearMonth current = YearMonth.from(today);
        if (monthStr == null || monthStr.isBlank()) {
            return current;
        }
        try {
            YearMonth ym = YearMonth.parse(monthStr.trim());
            if (ym.isAfter(current.plusMonths(1)) || ym.isBefore(current.minusYears(5))) {
                throw invalidParamException("查询月份超出允许范围（最近 5 年内）");
            }
            return ym;
        } catch (DateTimeParseException e) {
            throw invalidParamException("月份格式须为 YYYY-MM：" + monthStr);
        }
    }

    private static RawRow toRawRow(String biz, int rowNo, Map<String, Object> m) {
        List<String> cells = new ArrayList<>(12);
        switch (biz) {
            case BIZ_MENU -> {
                cells.add(str(m.get("categoryName")));
                cells.add(str(m.get("productName")));
                cells.add(str(m.get("skuName")));
                cells.add(preferRaw(m, "unitRatioRaw", "unitRatio"));
                cells.add(m.get("priceYuan") != null && !str(m.get("priceYuan")).isEmpty()
                        ? str(m.get("priceYuan")) : fenOrEmpty(m.get("priceFen")));
                cells.add(m.get("costPriceYuan") != null && !str(m.get("costPriceYuan")).isEmpty()
                        ? str(m.get("costPriceYuan")) : fenOrEmpty(m.get("costPriceFen")));
                cells.add(m.get("memberPriceYuan") != null && !str(m.get("memberPriceYuan")).isEmpty()
                        ? str(m.get("memberPriceYuan")) : fenOrEmpty(m.get("memberPriceFen")));
                cells.add(preferRaw(m, "storagePolicyRaw", "storagePolicy"));
                cells.add(preferRaw(m, "storageDaysRaw", "storageDays"));
                cells.add(preferRaw(m, "productStatusRaw", "productStatus"));
            }
            case BIZ_MEMBER -> {
                cells.add(str(m.get("phone")));
                cells.add(str(m.get("name")));
                cells.add(str(m.get("levelCode")));
                cells.add(m.get("principalYuan") != null && !str(m.get("principalYuan")).isEmpty()
                        ? str(m.get("principalYuan")) : fenOrEmpty(m.get("principalFen")));
                cells.add(m.get("giftYuan") != null && !str(m.get("giftYuan")).isEmpty()
                        ? str(m.get("giftYuan")) : fenOrEmpty(m.get("giftFen")));
                cells.add(preferRaw(m, "pointsRaw", "points"));
                cells.add(str(m.get("cardNo")));
                cells.add(str(m.get("remark")));
            }
            case BIZ_WINE -> {
                cells.add(str(m.get("customerName")));
                cells.add(str(m.get("customerPhone")));
                cells.add(str(m.get("productName")));
                cells.add(str(m.get("qtyStr")));
                cells.add(str(m.get("specText")));
                cells.add(str(m.get("locker")));
                cells.add(str(m.get("expireAt")));
            }
        }
        return new RawRow(rowNo, cells);
    }

    private static void finalizeRowStatus(PreviewRow pr, List<String> errs, List<String> warns, boolean skip) {
        if (!errs.isEmpty()) {
            pr.setStatus(STATUS_ERROR);
            pr.setMessages(errs);
        } else if (skip) {
            pr.setStatus(STATUS_SKIP);
            pr.setMessages(warns);
        } else if (!warns.isEmpty()) {
            pr.setStatus(STATUS_WARN);
            pr.setMessages(warns);
        } else {
            pr.setStatus(STATUS_VALID);
            pr.setMessages(List.of());
        }
    }

    private static int statusOrder(String status) {
        return switch (status) {
            case STATUS_ERROR -> 0;
            case STATUS_WARN -> 1;
            case STATUS_SKIP -> 2;
            default -> 3;
        };
    }

    private static Integer parseStoragePolicy(String raw) {
        if (raw == null || raw.isEmpty() || "不可存".equals(raw) || "0".equals(raw)) return BarProductDO.STORAGE_NONE;
        if ("仅整支".equals(raw) || "1".equals(raw)) return BarProductDO.STORAGE_WHOLE_ONLY;
        if ("全部".equals(raw) || "可存".equals(raw) || "2".equals(raw)) return BarProductDO.STORAGE_ALL;
        return null;
    }

    private static String storagePolicyLabel(Integer v) {
        if (v == null || v == 0) return "不可存";
        if (v == 1) return "仅整支";
        return "全部";
    }

    private static Integer parseProductStatus(String raw) {
        if (raw == null || raw.isEmpty() || "在售".equals(raw) || "0".equals(raw)) return BarProductDO.STATUS_ON_SALE;
        if ("沽清".equals(raw) || "1".equals(raw)) return BarProductDO.STATUS_SOLD_OUT;
        if ("下架".equals(raw) || "2".equals(raw)) return BarProductDO.STATUS_OFF;
        return null;
    }

    private static String productStatusLabel(Integer v) {
        if (v == null || v == 0) return "在售";
        if (v == 1) return "沽清";
        return "下架";
    }

    private static String payMethodLabel(Integer m) {
        if (m == null) return "";
        return switch (m) {
            case BarPaymentDO.METHOD_WECHAT -> "微信";
            case BarPaymentDO.METHOD_ALIPAY -> "支付宝";
            case BarPaymentDO.METHOD_CASH -> "现金";
            case BarPaymentDO.METHOD_GROUPON -> "团购券";
            case BarPaymentDO.METHOD_MEMBER -> "会员卡扣款";
            default -> "方式#" + m;
        };
    }

    private static String cashCategoryLabel(Integer c) {
        if (c == null) return "其他";
        return switch (c) {
            case BarCashExpenseDO.CATEGORY_STOCK -> "进货";
            case BarCashExpenseDO.CATEGORY_FRESH -> "冰块水果";
            case BarCashExpenseDO.CATEGORY_REPAIR -> "维修";
            default -> "其他";
        };
    }

    private String staffName(Map<Long, String> cache, Long uid) {
        if (uid == null) return "系统";
        return cache.computeIfAbsent(uid, id -> StrUtil.blankToDefault(staffNameService.getNickname(id), "员工#" + id));
    }

    private static List<List<String>> heads(String... cols) {
        List<List<String>> list = new ArrayList<>(cols.length);
        for (String c : cols) list.add(List.of(c));
        return list;
    }

    private static String preferRaw(Map<String, Object> m, String rawKey, String fallbackKey) {
        if (m.containsKey(rawKey)) {
            return str(m.get(rawKey));
        }
        return str(m.get(fallbackKey));
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o).trim();
    }

    private static String fenOrEmpty(Object o) {
        if (o == null) return "";
        if (o instanceof Number n) return BarExcelSecurity.fenToYuan(n.intValue()).toPlainString();
        return str(o);
    }

    private static Integer asIntOrNull(Object o) {
        if (o == null) return null;
        if (o instanceof Number n) return n.intValue();
        try {
            return Integer.parseInt(String.valueOf(o).trim());
        } catch (Exception e) {
            return null;
        }
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }

    // ========== 内部结构与 DTO ==========

    private record RawRow(int rowNo, List<String> cells) {
        String cell(int idx) {
            return idx >= 0 && idx < cells.size() && cells.get(idx) != null ? cells.get(idx) : "";
        }
    }

    private static class DailyRev {
        int orders;
        long wechat;
        long alipay;
        long cash;
        long groupon;
        long otherRev;
        long nonRev;
        long memberSpend;
        int refundCount;
        long refundTotal;
        long memberTopup;

        long netCashRev() {
            return wechat + alipay + cash + groupon + otherRev;
        }

        void add(DailyRev o) {
            orders += o.orders;
            wechat += o.wechat;
            alipay += o.alipay;
            cash += o.cash;
            groupon += o.groupon;
            otherRev += o.otherRev;
            nonRev += o.nonRev;
            memberSpend += o.memberSpend;
            refundCount += o.refundCount;
            refundTotal += o.refundTotal;
            memberTopup += o.memberTopup;
        }
    }

    @Data
    public static class PreviewRow {
        private int rowNo;
        /** ERROR / WARN / SKIP / VALID */
        private String status;
        private List<String> messages = List.of();
        private Map<String, Object> data = new LinkedHashMap<>();
    }

    @Data
    public static class PreviewResp {
        private String bizType;
        private int totalRows;
        private int validCount;
        private int warnCount;
        private int skipCount;
        private int errorCount;
        private List<PreviewRow> rows = List.of();
    }

    @Data
    public static class CommitReq {
        private String requestId;
        private Boolean allowWarnings;
        private List<Map<String, Object>> rows;
    }

    @Data
    public static class CommitResp {
        private Long logId;
        private String bizType;
        private String requestId;
        private int importedCount;
        private int skippedCount;
        private boolean idempotentReplay;
        private String detail;
    }
}
