package cn.iocoder.yudao.module.bar.service;

import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipFile;
import org.apache.commons.compress.utils.SeekableInMemoryByteChannel;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Enumeration;
import java.util.Locale;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.EXCEL_FILE_INVALID;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.EXCEL_FILE_TOO_BIG;

/**
 * 1.2.0 Apache Fesod Excel 安全与精度守卫：
 * 1. 严格校验 .xlsx 扩展名 + ZIP 魔数 + 5 MB 文件体积 + ZIP 炸弹解压上限（≤ 30 MB / ≤ 200 条目）。
 * 2. 防 Excel 公式注入（CSV/XLSX DDE/Formula Injection）：所有以 = + - @ \t \r 开头的文本单元格强制单引号安全转义。
 * 3. BigDecimal 精确转整数「分」：严禁浮点精度丢失，拒绝负值、科学计数法、超过 2 位小数及超上限金额。
 */
public final class BarExcelSecurity {

    public static final int MAX_FILE_BYTES = 5 * 1024 * 1024;
    public static final int MAX_IMPORT_ROWS = 2000;
    private static final int MAX_ZIP_ENTRIES = 200;
    private static final long MAX_UNCOMPRESSED_BYTES = 30L * 1024 * 1024;

    private BarExcelSecurity() {}

    /** 读取并校验上传的 .xlsx 文件字节（魔数 + 大小 + ZIP 炸弹防护） */
    public static byte[] validateAndReadXlsx(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw exception(EXCEL_FILE_INVALID, "文件为空");
        }
        if (file.getSize() > MAX_FILE_BYTES) {
            throw exception(EXCEL_FILE_TOO_BIG);
        }
        String name = file.getOriginalFilename();
        if (name == null || !name.toLowerCase(Locale.ROOT).endsWith(".xlsx")) {
            throw exception(EXCEL_FILE_INVALID, "仅支持 .xlsx 格式");
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw exception(EXCEL_FILE_INVALID, "读取文件失败");
        }
        if (bytes.length == 0) {
            throw exception(EXCEL_FILE_INVALID, "文件为空");
        }
        if (bytes.length > MAX_FILE_BYTES) {
            throw exception(EXCEL_FILE_TOO_BIG);
        }
        // ZIP 魔数 PK\x03\x04
        if (bytes.length < 4 || bytes[0] != 0x50 || bytes[1] != 0x4B || bytes[2] != 0x03 || bytes[3] != 0x04) {
            throw exception(EXCEL_FILE_INVALID, "文件内容不是合法的 .xlsx 压缩包");
        }
        // ZIP 炸弹与路径穿越检查（使用 Commons Compress ZipFile 读中央目录，兼容 Apache Fesod/POI/Excel/WPS/Numbers 带 data-descriptor 的标准 .xlsx）
        int entries = 0;
        long totalUncompressed = 0L;
        boolean hasWorkbookXml = false;
        byte[] buf = new byte[8192];
        try (ZipFile zf = ZipFile.builder().setSeekableByteChannel(new SeekableInMemoryByteChannel(bytes)).get()) {
            Enumeration<ZipArchiveEntry> en = zf.getEntries();
            while (en.hasMoreElements()) {
                ZipArchiveEntry entry = en.nextElement();
                entries++;
                if (entries > MAX_ZIP_ENTRIES) {
                    throw exception(EXCEL_FILE_INVALID, "压缩包条目过多，疑似异常文件");
                }
                String ename = entry.getName();
                if (ename != null && (ename.contains("..") || ename.startsWith("/") || ename.contains("\\"))) {
                    throw exception(EXCEL_FILE_INVALID, "压缩包路径非法");
                }
                if (entry.isDirectory()) {
                    continue;
                }
                String lowerName = ename == null ? "" : ename.toLowerCase(Locale.ROOT);
                boolean isXml = lowerName.endsWith(".xml") || lowerName.endsWith(".rels");
                if (lowerName.endsWith("workbook.xml")) {
                    hasWorkbookXml = true;
                }
                java.io.ByteArrayOutputStream xmlBuf = isXml ? new java.io.ByteArrayOutputStream() : null;
                try (InputStream eis = zf.getInputStream(entry)) {
                    int n;
                    while ((n = eis.read(buf)) != -1) {
                        if (n == 0) {
                            continue;
                        }
                        totalUncompressed += n;
                        if (totalUncompressed > MAX_UNCOMPRESSED_BYTES) {
                            throw exception(EXCEL_FILE_INVALID, "表格解压体积过大（上限 30 MB）");
                        }
                        if (xmlBuf != null) {
                            xmlBuf.write(buf, 0, n);
                        }
                    }
                }
                if (xmlBuf != null && containsForbiddenXmlDecl(xmlBuf.toByteArray())) {
                    throw exception(EXCEL_FILE_INVALID, "表格包含禁用 XML 实体声明");
                }
            }
        } catch (cn.iocoder.yudao.framework.common.exception.ServiceException se) {
            throw se;
        } catch (Exception e) {
            throw exception(EXCEL_FILE_INVALID, "表格文件结构损坏");
        }
        if (!hasWorkbookXml) {
            throw exception(EXCEL_FILE_INVALID, "缺少标准 Excel 工作簿结构");
        }
        return bytes;
    }

    /** 1.6.0 L3 P1-5：兼容 UTF-8 / UTF-16LE / UTF-16BE / UTF-32 的禁用 DOCTYPE / ENTITY 声明检测 */
    private static boolean containsForbiddenXmlDecl(byte[] raw) {
        if (raw == null || raw.length == 0) {
            return false;
        }
        String utf8Upper = new String(raw, StandardCharsets.UTF_8).toUpperCase(Locale.ROOT);
        if (utf8Upper.contains("<!DOCTYPE") || utf8Upper.contains("<!ENTITY")) {
            return true;
        }
        // 剔除所有 0x00 字节（UTF-16LE/BE 与 UTF-32LE/BE 中的 ASCII 字符间补零）再按 ISO-8859-1 检测
        byte[] stripped = new byte[raw.length];
        int len = 0;
        for (byte b : raw) {
            if (b != 0) {
                stripped[len++] = b;
            }
        }
        String asciiUpper = new String(stripped, 0, len, StandardCharsets.ISO_8859_1).toUpperCase(Locale.ROOT);
        return asciiUpper.contains("<!DOCTYPE") || asciiUpper.contains("<!ENTITY");
    }

    /** 清洗控制字符，并对公式注入危险前缀（= + - @ \t \r）做单引号安全转义 */
    public static String escapeFormula(String raw) {
        if (raw == null) {
            return "";
        }
        String cleaned = stripControlChars(raw);
        if (cleaned.isEmpty()) {
            return "";
        }
        if (isFormulaTrigger(cleaned)) {
            return "'" + cleaned;
        }
        return cleaned;
    }

    /** 导入文本清洗：去首尾空白 + 清控制字符 + 公式注入前缀强制转义 */
    public static String sanitizeImportText(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = stripControlChars(raw).trim();
        if (trimmed.isEmpty()) {
            return "";
        }
        if (isFormulaTrigger(trimmed)) {
            return "'" + trimmed;
        }
        return trimmed;
    }

    /** 检查是否以公式注入危险字符开头（包括前导空白后的危险字符） */
    public static boolean isFormulaTrigger(String s) {
        if (s == null || s.isEmpty()) {
            return false;
        }
        char first = s.charAt(0);
        if (isDangerousChar(first)) {
            return true;
        }
        String stripped = s.stripLeading();
        return !stripped.isEmpty() && isDangerousChar(stripped.charAt(0));
    }

    private static boolean isDangerousChar(char c) {
        return c == '=' || c == '+' || c == '-' || c == '@' || c == '\t' || c == '\r' || c == '\n';
    }

    private static String stripControlChars(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 0x20 || c == '\t' || c == '\n' || c == '\r') {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /**
     * 严格 BigDecimal 元转整数分：
     * - 允许逗号千分位及可选前导 ¥/￥ 符号
     * - 拒绝科学计数法、负值、超过 2 位小数、超过 maxFen
     */
    public static ParseFenResult parseYuanToFen(String raw, boolean required, int maxFen) {
        String s = raw == null ? "" : raw.trim();
        if (s.isEmpty()) {
            return required ? ParseFenResult.error("金额不能为空") : ParseFenResult.ok(null);
        }
        if (s.startsWith("¥") || s.startsWith("￥")) {
            s = s.substring(1).trim();
        }
        s = s.replace(",", "");
        if (s.isEmpty()) {
            return required ? ParseFenResult.error("金额不能为空") : ParseFenResult.ok(null);
        }
        if (s.contains("e") || s.contains("E")) {
            return ParseFenResult.error("金额不支持科学计数法：" + raw);
        }
        if (!s.matches("^[+-]?\\d+(\\.\\d+)?$")) {
            return ParseFenResult.error("金额格式不正确：" + raw);
        }
        BigDecimal bd;
        try {
            bd = new BigDecimal(s);
        } catch (NumberFormatException e) {
            return ParseFenResult.error("金额格式不正确：" + raw);
        }
        if (bd.signum() < 0) {
            return ParseFenResult.error("金额不能为负数：" + raw);
        }
        BigDecimal normalized = bd.stripTrailingZeros();
        if (normalized.scale() > 2) {
            return ParseFenResult.error("金额最多保留 2 位小数：" + raw);
        }
        BigDecimal fenBd = bd.movePointRight(2);
        long fenLong;
        try {
            fenLong = fenBd.longValueExact();
        } catch (ArithmeticException e) {
            return ParseFenResult.error("金额小数位数不合法：" + raw);
        }
        if (fenLong > maxFen) {
            return ParseFenResult.error("金额超过系统上限（最大 " + BigDecimal.valueOf(maxFen, 2).toPlainString() + " 元）");
        }
        return ParseFenResult.ok((int) fenLong);
    }

    /** 分转元 BigDecimal，供 Excel 数值单元格写入（不走浮点） */
    public static BigDecimal fenToYuan(Integer fen) {
        return BigDecimal.valueOf(fen == null ? 0 : fen, 2);
    }

    public static BigDecimal fenToYuan(Long fen) {
        return BigDecimal.valueOf(fen == null ? 0L : fen, 2);
    }

    /** 11 位手机号脱敏：138****5678 */
    public static String maskPhone(String phone) {
        if (phone == null || phone.isBlank()) {
            return "";
        }
        String p = phone.trim();
        if (p.length() >= 7) {
            return p.substring(0, 3) + "****" + p.substring(p.length() - 4);
        }
        return "****";
    }

    /** SHA-256 十六进制摘要（用于 requestId 幂等载荷比对） */
    public static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] dig = md.digest((input == null ? "" : input).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(dig.length * 2);
            for (byte b : dig) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    public record ParseFenResult(Integer fen, String error) {
        public static ParseFenResult ok(Integer fen) {
            return new ParseFenResult(fen, null);
        }

        public static ParseFenResult error(String msg) {
            return new ParseFenResult(null, msg);
        }

        public boolean valid() {
            return error == null;
        }
    }
}
