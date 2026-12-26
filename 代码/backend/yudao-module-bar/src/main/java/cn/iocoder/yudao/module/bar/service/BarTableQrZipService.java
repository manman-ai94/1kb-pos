package cn.iocoder.yudao.module.bar.service;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarAreaDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarShopSettingDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarTableDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarAreaMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarShopSettingMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarTableMapper;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException;

/**
 * 1.1.2 #2c：批量打包桌台码海报为 ZIP（黑曜石暗场 + 铂金细描边 + 绯烟红点缀 + 纯白底真小程序码/体验二维码）。
 * 严守租户隔离：只查当前门店名下桌台；单次上限 100 桌防 OOM。
 */
@Slf4j
@Service
public class BarTableQrZipService {

    private static final int MAX_TABLES = 100;
    private static final int W = 720;
    private static final int H = 1080;

    @Resource
    private BarTableMapper tableMapper;
    @Resource
    private BarAreaMapper areaMapper;
    @Resource
    private BarShopSettingMapper shopSettingMapper;
    @Resource
    private BarWxCodeService wxCodeService;

    public byte[] buildTablesQrZip(List<Long> rawIds) {
        if (rawIds == null || rawIds.isEmpty()) {
            throw invalidParamException("请先选择要打包下载的桌台");
        }
        LinkedHashSet<Long> uniqueIds = new LinkedHashSet<>();
        for (Long id : rawIds) {
            if (id != null && id > 0) {
                uniqueIds.add(id);
            }
        }
        if (uniqueIds.isEmpty()) {
            throw invalidParamException("请先选择有效的桌台");
        }
        if (uniqueIds.size() > MAX_TABLES) {
            throw invalidParamException("单次 ZIP 打包最多支持 " + MAX_TABLES + " 张桌台");
        }
        List<BarTableDO> found = tableMapper.selectBatchIds(uniqueIds);
        if (found.size() != uniqueIds.size()) {
            throw invalidParamException("所选桌台不存在或不属于当前门店");
        }
        Map<Long, BarTableDO> byId = new HashMap<>(found.size() * 2);
        for (BarTableDO t : found) {
            byId.put(t.getId(), t);
        }
        Map<Long, String> areaNames = new HashMap<>();
        for (BarAreaDO a : areaMapper.selectList()) {
            areaNames.put(a.getId(), a.getName());
        }
        String shopTitle = resolveShopTitle();
        Set<String> usedNames = new HashSet<>();
        ByteArrayOutputStream baos = new ByteArrayOutputStream(64 * 1024);
        try (ZipOutputStream zos = new ZipOutputStream(baos, StandardCharsets.UTF_8)) {
            for (Long id : uniqueIds) {
                BarTableDO tbl = byId.get(id);
                if (tbl == null) continue;
                byte[] png = renderPosterPng(shopTitle, tbl);
                String area = areaNames.getOrDefault(tbl.getAreaId(), "");
                String baseName = sanitizeFileName((StrUtil.isNotBlank(area) ? area + "-" : "") + StrUtil.blankToDefault(tbl.getNo(), String.valueOf(tbl.getId())));
                String entryName = baseName + ".png";
                int dup = 2;
                while (!usedNames.add(entryName)) {
                    entryName = baseName + "_" + (dup++) + ".png";
                }
                zos.putNextEntry(new ZipEntry(entryName));
                zos.write(png);
                zos.closeEntry();
            }
        } catch (Exception e) {
            log.warn("批量打包桌台码 ZIP 失败", e);
            throw invalidParamException("打包桌台码失败，请稍后重试");
        }
        return baos.toByteArray();
    }

    private String resolveShopTitle() {
        try {
            BarShopSettingDO st = shopSettingMapper.selectOne(null);
            if (st != null && StrUtil.isNotBlank(st.getShopName())) {
                return st.getShopName().trim();
            }
        } catch (Exception ignored) {}
        return "1Kb";
    }

    private static String sanitizeFileName(String raw) {
        String s = StrUtil.blankToDefault(raw, "table").trim().replaceAll("[\\\\/:*?\"<>|\\s]+", "_");
        return s.isEmpty() ? "table" : (s.length() > 48 ? s.substring(0, 48) : s);
    }

    private byte[] renderPosterPng(String shopTitle, BarTableDO tbl) throws Exception {
        BufferedImage img = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);

            // 1) 黑曜石暗场底
            g.setPaint(new GradientPaint(0, 0, new Color(0x12, 0x12, 0x1A), 0, H, new Color(0x06, 0x06, 0x09)));
            g.fillRect(0, 0, W, H);

            // 2) 铂金细描边
            g.setColor(new Color(0xCF, 0xD6, 0xE6, 150));
            g.setStroke(new BasicStroke(2.2f));
            g.draw(new RoundRectangle2D.Double(24, 24, W - 48, H - 48, 36, 36));
            g.setColor(new Color(255, 255, 255, 22));
            g.setStroke(new BasicStroke(1.2f));
            g.draw(new RoundRectangle2D.Double(36, 36, W - 72, H - 72, 28, 28));

            // 3) 店名、副标、大桌号、绯烟红点缀线
            drawCenteredFit(g, shopTitle, (int) (H * 0.115), 32, 18, Font.BOLD, new Color(0xCF, 0xD6, 0xE6), (int) (W * 0.82));
            drawCenteredFit(g, "TABLE", (int) (H * 0.165), 18, 14, Font.PLAIN, new Color(0x8E, 0x95, 0xA8), (int) (W * 0.80));
            drawCenteredFit(g, StrUtil.blankToDefault(tbl.getNo(), ""), (int) (H * 0.335), 160, 40, Font.BOLD, Color.WHITE, (int) (W * 0.82));

            g.setColor(new Color(0xC4, 0x25, 0x3D));
            g.fill(new RoundRectangle2D.Double(W / 2.0 - 42, H * 0.37, 84, 5, 4, 4));

            // 4) 纯白底扫码区（严格暗场防拒扫红线）
            int bs = 432;
            int bx = (W - bs) / 2;
            int by = (int) (H * 0.42);
            g.setColor(Color.WHITE);
            g.fill(new RoundRectangle2D.Double(bx, by, bs, bs, 32, 32));

            boolean drewReal = false;
            try {
                BarWxCodeService.QrImage wx = wxCodeService.tableQr(tbl.getId());
                if (wx != null && BarWxCodeService.MODE_WX.equals(wx.getMode()) && StrUtil.isNotBlank(wx.getBase64())) {
                    byte[] rawQr = Base64.getDecoder().decode(wx.getBase64().replaceAll("\\s+", ""));
                    BufferedImage qrImg = ImageIO.read(new ByteArrayInputStream(rawQr));
                    if (qrImg != null) {
                        int pad = 34;
                        g.drawImage(qrImg, bx + pad, by + pad, bs - pad * 2, bs - pad * 2, null);
                        drewReal = true;
                    }
                }
            } catch (Exception ignored) {}

            if (!drewReal && StrUtil.isNotBlank(tbl.getQrToken())) {
                String payload = "pages/guest/index?scene=" + URLEncoder.encode(tbl.getQrToken(), StandardCharsets.UTF_8);
                boolean[][] mat = SimpleQrEncoder.encode(payload);
                int n = mat.length;
                int cell = Math.max(2, bs / (n + 8));
                int qrPx = cell * n;
                int ox = bx + (bs - qrPx) / 2;
                int oy = by + (bs - qrPx) / 2;
                g.setColor(Color.BLACK);
                for (int r = 0; r < n; r++) {
                    for (int c = 0; c < n; c++) {
                        if (mat[r][c]) {
                            g.fillRect(ox + c * cell, oy + r * cell, cell, cell);
                        }
                    }
                }
            }

            // 5) 底部文案
            drawCenteredFit(g, "SCAN TO ORDER", (int) (H * 0.875), 26, 16, Font.BOLD, new Color(0xF4, 0xF6, 0xFA), (int) (W * 0.84));
            drawCenteredFit(g, drewReal ? "1Kb" : "1Kb · TRIAL QR", (int) (H * 0.925), 20, 14, Font.PLAIN, new Color(0x8E, 0x95, 0xA8), (int) (W * 0.84));
        } finally {
            g.dispose();
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(32 * 1024);
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    private static void drawCenteredFit(Graphics2D g, String text, int baselineY, int initSize, int minSize, int style, Color color, int maxW) {
        if (StrUtil.isBlank(text)) return;
        int sz = initSize;
        Font font = new Font(Font.SANS_SERIF, style, sz);
        g.setFont(font);
        FontMetrics fm = g.getFontMetrics();
        while (sz > minSize && fm.stringWidth(text) > maxW) {
            sz = Math.max(minSize, sz - Math.max(2, (int) (sz * 0.08)));
            font = new Font(Font.SANS_SERIF, style, sz);
            g.setFont(font);
            fm = g.getFontMetrics();
        }
        g.setColor(color);
        int x = (W - fm.stringWidth(text)) / 2;
        g.drawString(text, x, baselineY);
    }
}
