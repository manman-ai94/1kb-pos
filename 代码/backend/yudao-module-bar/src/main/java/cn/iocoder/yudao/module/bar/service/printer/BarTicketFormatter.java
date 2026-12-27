package cn.iocoder.yudao.module.bar.service.printer;

import cn.hutool.core.util.StrUtil;

import java.util.List;

/**
 * 1.3.0 Slice 6A：58mm / 80mm 热敏小票纯文本排版工具。
 * - 58mm 约 32 半角列宽；80mm 约 48 半角列宽；
 * - 严格剥离 ASCII 控制字符（ESC/POS 注入防护）。
 */
public final class BarTicketFormatter {

    private BarTicketFormatter() {
    }

    public static String render(String title, String shopName, String tableNo, String operatorName,
                                String timeText, int paperWidth,
                                List<BarPrinterDriver.TicketLine> lines,
                                List<String> footerLines) {
        int cols = paperWidth == 58 ? 32 : 48;
        String sep = "-".repeat(cols);
        String dsep = "=".repeat(cols);
        StringBuilder sb = new StringBuilder();
        sb.append(center(clean(shopName, "1Kb 酒吧"), cols)).append('\n');
        sb.append(center("【" + clean(title, "单据") + "】", cols)).append('\n');
        sb.append(dsep).append('\n');
        if (StrUtil.isNotBlank(tableNo)) {
            sb.append("桌号：").append(clean(tableNo, "")).append('\n');
        }
        if (StrUtil.isNotBlank(operatorName)) {
            sb.append("经手：").append(clean(operatorName, "")).append('\n');
        }
        if (StrUtil.isNotBlank(timeText)) {
            sb.append("时间：").append(clean(timeText, "")).append('\n');
        }
        if (lines != null && !lines.isEmpty()) {
            sb.append(sep).append('\n');
            for (BarPrinterDriver.TicketLine ln : lines) {
                if (ln == null) continue;
                String name = clean(ln.name(), "");
                String qty = clean(ln.qtyText(), "");
                String amt = clean(ln.amountText(), "");
                String right = StrUtil.isNotBlank(amt)
                        ? (StrUtil.isNotBlank(qty) ? qty + "  " + amt : amt)
                        : qty;
                sb.append(twoCol(name, right, cols)).append('\n');
                if (StrUtil.isNotBlank(ln.spec())) {
                    sb.append("  ").append(clean(ln.spec(), "")).append('\n');
                }
            }
        }
        if (footerLines != null && !footerLines.isEmpty()) {
            sb.append(sep).append('\n');
            for (String fl : footerLines) {
                if (StrUtil.isNotBlank(fl)) {
                    sb.append(clean(fl, "")).append('\n');
                }
            }
        }
        sb.append(dsep);
        return sb.toString();
    }

    public static String yuan(long fen) {
        boolean neg = fen < 0;
        long abs = Math.abs(fen);
        long y = abs / 100;
        long c = abs % 100;
        String num = c == 0 ? String.valueOf(y) : (c % 10 == 0 ? (y + "." + (c / 10)) : String.format("%d.%02d", y, c));
        return (neg ? "-¥" : "¥") + num;
    }

    public static String clean(String raw, String fallback) {
        if (raw == null) return fallback;
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            if (ch == '\n' || ch == '\r' || ch == '\t') {
                sb.append(' ');
            } else if (ch >= 0x20 && ch != 0x7F) {
                sb.append(ch);
            }
        }
        String s = sb.toString().trim();
        return s.isEmpty() ? fallback : s;
    }

    private static int displayWidth(String s) {
        int w = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            w += (c > 0x7F) ? 2 : 1;
        }
        return w;
    }

    private static String center(String s, int cols) {
        int w = displayWidth(s);
        if (w >= cols) return s;
        int pad = (cols - w) / 2;
        return " ".repeat(pad) + s;
    }

    private static String twoCol(String left, String right, int cols) {
        if (StrUtil.isBlank(right)) return left;
        int lw = displayWidth(left);
        int rw = displayWidth(right);
        if (lw + rw + 1 <= cols) {
            return left + " ".repeat(cols - lw - rw) + right;
        }
        return left + "\n" + " ".repeat(Math.max(0, cols - rw)) + right;
    }
}
