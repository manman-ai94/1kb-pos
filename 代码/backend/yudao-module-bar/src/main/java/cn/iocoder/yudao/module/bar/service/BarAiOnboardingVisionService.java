package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import jakarta.annotation.Resource;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.ONBOARDING_AI_QUOTA_EXCEEDED;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.ONBOARDING_PARSE_EMPTY;

/**
 * 1.0.0 Batch 4 加固（7A + 8A + Helium P2-10/11/12）：境内多模态大模型酒单/桌台解析引擎。
 * - 先校验非空与体积/MIME 上限再扣单店每日 10 次配额；
 * - Java BigDecimal 精确转分（严禁 int 溢出回绕）+ 优先行尾取价避开 330ml/12年 等规格数字；
 * - 桌台范围前缀失配拒绝、异常低消明确标红提示。
 */
@Slf4j
@Service
public class BarAiOnboardingVisionService {

    public static final int MAX_DAILY_AI_CALLS = 10;
    public static final int MAX_NORMAL_PRICE_FEN = 5_000_000;
    public static final int MAX_TABLE_MIN_SPEND_FEN = 10_000_000;
    private static final int MAX_RAW_TEXT_CHARS = 8000;
    private static final int MAX_IMAGE_B64_CHARS = 5_500_000;

    private static final DefaultRedisScript<Long> INCR_EXPIRE_LUA = new DefaultRedisScript<>(
            "local n = redis.call('INCR', KEYS[1]) "
                    + "if n == 1 or redis.call('TTL', KEYS[1]) < 0 then redis.call('EXPIRE', KEYS[1], tonumber(ARGV[1])) end "
                    + "return n",
            Long.class);

    /** 分级取价（Helium P1-1）：1) 显式 ¥/￥/元 最高优先；2) 独立数字（含千分位 1,280）避开规格/数量词；3) 仅兜底数字+单位并标异常 */
    private static final Pattern EXPLICIT_PRICE_PAT = Pattern.compile("(?:^|[\\s,，:：])([¥￥]\\s*[-]?\\d+(?:,\\d{3})*(?:\\.\\d+)?(?:\\s*元)?|[-]?\\d+(?:,\\d{3})*(?:\\.\\d+)?\\s*元)(?=$|[\\s,，:：/]|整瓶|杯|打|瓶|扎|套)");
    private static final Pattern BARE_PRICE_PAT = Pattern.compile("(?:^|[\\s,，:：])([-]?(?:\\d{1,3}(?:,\\d{3})+(?:\\.\\d+)?|\\d+(?:\\.\\d+)?)|待定|面议|时价)(?=$|[\\s,，:：/])");
    private static final Pattern NEXT_COUNT_UNIT_PAT = Pattern.compile("^\\s+(?:瓶|打|杯|扎|套|支|听|罐|毫升|ml|mL|ML|升|度|年|人)(?:$|[\\s,，:：/])");
    private static final Pattern FALLBACK_UNIT_PRICE_PAT = Pattern.compile("(?:^|[\\s,，:：])([-]?\\d+(?:\\.\\d+)?)(?=整瓶|杯|打|瓶|扎|套)");
    private static final Pattern DATA_IMAGE_HDR_PAT = Pattern.compile("(?i)^data:image/(jpeg|jpg|png|webp);base64$");
    /** 千分位逗号（如 低消1,500）不截断桌台分组，普通分隔逗号照常截断（Helium P1-2） */
    private static final Pattern TABLE_GROUP_PAT = Pattern.compile("([\\u4e00-\\u9fa5A-Za-z0-9]{1,12})\\s+([A-Za-z]{1,4})(\\d{1,3})\\s*(?:到|至|-|~)\\s*([A-Za-z]{0,4})(\\d{1,3})(.*?)(?:[，。；;\\n]|,(?!\\d{3}(?!\\d))|$)");
    private static final Pattern SEATS_PAT = Pattern.compile("(\\d{1,2})\\s*人");
    private static final Pattern MIN_SPEND_PAT = Pattern.compile("低消\\s*[¥￥]?([-]?(?:\\d{1,3}(?:,\\d{3})+(?:\\.\\d+)*|\\d+(?:\\.\\d+)*))");

    @Value("${BARPOS_DOMESTIC_VLM_URL:}")
    private String vlmUrl;

    @Value("${BARPOS_DOMESTIC_VLM_KEY:}")
    private String vlmKey;

    @Value("${BARPOS_DOMESTIC_VLM_MODEL:qwen-vl-plus}")
    private String vlmModel;

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    private final Map<String, Integer> localDailyQuota = new ConcurrentHashMap<>();

    public void consumeShopQuota(Long tenantId) {
        String today = LocalDate.now().toString();
        String key = "bar:ai:onboard:quota:" + tenantId + ":" + today;
        long count;
        if (stringRedisTemplate != null) {
            try {
                Long n = stringRedisTemplate.execute(INCR_EXPIRE_LUA, List.of(key), String.valueOf(86400));
                count = n == null ? 1L : n;
            } catch (Exception e) {
                count = incrLocal(key, today);
            }
        } else {
            count = incrLocal(key, today);
        }
        if (count > MAX_DAILY_AI_CALLS) {
            throw exception(ONBOARDING_AI_QUOTA_EXCEEDED);
        }
    }

    private long incrLocal(String key, String todaySuffix) {
        if (localDailyQuota.size() >= 4096) {
            localDailyQuota.keySet().removeIf(k -> !k.endsWith(":" + todaySuffix));
        }
        return localDailyQuota.merge(key, 1, Integer::sum);
    }

    public MenuPreviewResult parseMenu(Long tenantId, String rawText, String imageBase64) {
        boolean hasText = rawText != null && !rawText.isBlank();
        boolean hasImg = imageBase64 != null && !imageBase64.isBlank();
        if (!hasText && !hasImg) {
            throw exception(ONBOARDING_PARSE_EMPTY);
        }
        if (hasText && rawText.length() > MAX_RAW_TEXT_CHARS) {
            throw exception(ONBOARDING_PARSE_EMPTY);
        }
        if (hasImg) {
            if (imageBase64.length() > MAX_IMAGE_B64_CHARS) {
                throw exception(ONBOARDING_PARSE_EMPTY);
            }
            if (imageBase64.startsWith("data:")) {
                int comma = imageBase64.indexOf(',');
                if (comma <= 0 || comma + 1 >= imageBase64.length()
                        || !DATA_IMAGE_HDR_PAT.matcher(imageBase64.substring(0, comma)).matches()) {
                    throw exception(ONBOARDING_PARSE_EMPTY);
                }
            }
        }
        // 校验通过后再扣单店日配额（防空包白耗额度）
        consumeShopQuota(tenantId);

        List<RawMenuItem> rawItems = null;
        String engine = "local_rule";
        if (vlmUrl != null && !vlmUrl.isBlank() && vlmKey != null && !vlmKey.isBlank()) {
            rawItems = callDomesticVlmMenu(rawText, imageBase64);
            if (rawItems != null && !rawItems.isEmpty()) {
                engine = vlmModel;
            }
        }
        if (rawItems == null || rawItems.isEmpty()) {
            rawItems = parseMenuLocally(rawText);
        }
        if (rawItems.isEmpty()) {
            throw exception(ONBOARDING_PARSE_EMPTY);
        }

        List<MenuPreviewItem> items = new ArrayList<>(rawItems.size());
        int anomalyCount = 0;
        for (RawMenuItem raw : rawItems) {
            MenuPreviewItem item = new MenuPreviewItem();
            item.setCategoryName(cleanText(raw.categoryName(), "酒水", 32));
            item.setName(cleanText(raw.name(), "", 64));
            if (item.getName().isEmpty()) continue;
            item.setPriceRaw(raw.priceRaw() == null ? "" : raw.priceRaw().trim());
            item.setSpec(cleanText(raw.spec(), "", 32));
            item.setCanStore(raw.canStore());

            ParsedPrice pp = parsePriceToFen(item.getPriceRaw());
            item.setPriceFen(pp.fen());
            boolean isAnomaly = pp.anomaly() || raw.forceAnomaly();
            String reason = pp.anomaly() ? pp.reason() : raw.forceAnomalyReason();
            item.setAnomaly(isAnomaly);
            item.setAnomalyReason(reason);
            if (isAnomaly) {
                anomalyCount++;
            }
            items.add(item);
        }
        if (items.isEmpty()) {
            throw exception(ONBOARDING_PARSE_EMPTY);
        }
        MenuPreviewResult res = new MenuPreviewResult();
        res.setEngine(engine);
        res.setTotalCount(items.size());
        res.setAnomalyCount(anomalyCount);
        res.setItems(items);
        return res;
    }

    public TablePreviewResult parseTables(Long tenantId, String rawText) {
        if (rawText == null || rawText.isBlank() || rawText.length() > MAX_RAW_TEXT_CHARS) {
            throw exception(ONBOARDING_PARSE_EMPTY);
        }
        consumeShopQuota(tenantId);
        List<TablePreviewItem> items = new ArrayList<>();
        Set<String> seenNos = new HashSet<>();
        Matcher m = TABLE_GROUP_PAT.matcher(rawText.trim());
        while (m.find()) {
            String area = cleanText(m.group(1), "大厅", 32);
            String prefixStart = m.group(2).toUpperCase(Locale.ROOT);
            String prefixEnd = m.group(4) == null ? "" : m.group(4).toUpperCase(Locale.ROOT);
            if (!prefixEnd.isEmpty() && !prefixStart.equals(prefixEnd)) {
                throw exception(ONBOARDING_PARSE_EMPTY);
            }
            int start = Integer.parseInt(m.group(3));
            int end = Integer.parseInt(m.group(5));
            String tail = m.group(6) == null ? "" : m.group(6);
            if (end < start) {
                int tmp = start;
                start = end;
                end = tmp;
            }
            int cappedEnd = Math.min(end, start + 99);
            int seats = 4;
            Matcher sm = SEATS_PAT.matcher(tail);
            if (sm.find()) {
                seats = Math.max(1, Math.min(99, Integer.parseInt(sm.group(1))));
            }
            int minSpendFen = 0;
            boolean minSpendWarn = false;
            String minSpendWarnReason = null;
            Matcher mm = MIN_SPEND_PAT.matcher(tail);
            if (mm.find()) {
                ParsedPrice pp = parseMinSpendToFen(mm.group(1));
                if (!pp.anomaly() && pp.fen() != null) {
                    minSpendFen = pp.fen();
                } else {
                    minSpendWarn = true;
                    minSpendWarnReason = pp.reason() != null ? pp.reason() : "低消金额异常已暂置0，请手工核对";
                }
            }
            for (int num = start; num <= cappedEnd; num++) {
                String no = prefixStart + num;
                if (seenNos.add(no)) {
                    TablePreviewItem row = new TablePreviewItem();
                    row.setAreaName(area);
                    row.setTableNo(no);
                    row.setSeats(seats);
                    row.setMinSpendFen(minSpendFen);
                    row.setAnomaly(minSpendWarn);
                    row.setAnomalyReason(minSpendWarn ? minSpendWarnReason : null);
                    items.add(row);
                }
            }
        }
        if (items.isEmpty()) {
            throw exception(ONBOARDING_PARSE_EMPTY);
        }
        TablePreviewResult res = new TablePreviewResult();
        res.setTotalCount(items.size());
        res.setTables(items);
        return res;
    }

    /** Java BigDecimal 精确转分，杜绝 32 位整型溢出回绕 */
    public static ParsedPrice parsePriceToFen(String priceRaw) {
        if (priceRaw == null || priceRaw.isBlank()) {
            return new ParsedPrice(null, true, "缺少价格，请补填");
        }
        String cleaned = priceRaw.trim()
                .replace("¥", "")
                .replace("￥", "")
                .replace("元", "")
                .replace(",", "")
                .replace("，", "")
                .replaceAll("\\s+", "");
        if (cleaned.isEmpty()) {
            return new ParsedPrice(null, true, "价格无法识别，请手工核对");
        }
        try {
            BigDecimal bd = new BigDecimal(cleaned);
            BigDecimal fenBd = bd.multiply(BigDecimal.valueOf(100));
            if (fenBd.stripTrailingZeros().scale() > 0) {
                BigDecimal rounded = fenBd.setScale(0, RoundingMode.HALF_UP);
                if (rounded.compareTo(BigDecimal.ZERO) <= 0 || rounded.compareTo(BigDecimal.valueOf(MAX_NORMAL_PRICE_FEN)) > 0) {
                    return new ParsedPrice(null, true, "价格超出正常范围且小数超过分位，请手工修正");
                }
                return new ParsedPrice(rounded.intValueExact(), true, "小数超过分位，请核对");
            }
            if (fenBd.compareTo(BigDecimal.ZERO) <= 0) {
                return new ParsedPrice(0, true, "价格须大于 ¥0");
            }
            if (fenBd.compareTo(BigDecimal.valueOf(MAX_NORMAL_PRICE_FEN)) > 0) {
                return new ParsedPrice(null, true, "价格超过 ¥50,000 疑似识别多写零，请核对");
            }
            return new ParsedPrice(fenBd.intValueExact(), false, null);
        } catch (Exception e) {
            return new ParsedPrice(null, true, "价格非数字（" + priceRaw.trim() + "），请手工修正");
        }
    }

    /** 桌台低消转分（与 confirmTablesImport 统一上限 ¥100,000，低消 0 合法无告警） */
    public static ParsedPrice parseMinSpendToFen(String raw) {
        if (raw == null || raw.isBlank()) {
            return new ParsedPrice(0, false, null);
        }
        String cleaned = raw.trim().replace("¥", "").replace("￥", "").replace("元", "")
                .replace(",", "").replace("，", "").replaceAll("\\s+", "");
        try {
            BigDecimal bd = new BigDecimal(cleaned);
            BigDecimal fenBd = bd.multiply(BigDecimal.valueOf(100));
            if (fenBd.stripTrailingZeros().scale() > 0) {
                return new ParsedPrice(0, true, "低消小数超过分位（" + raw.trim() + "），已暂置0请手工修正");
            }
            if (fenBd.compareTo(BigDecimal.ZERO) < 0) {
                return new ParsedPrice(0, true, "低消不可为负数，已暂置0请手工修正");
            }
            if (fenBd.compareTo(BigDecimal.valueOf(MAX_TABLE_MIN_SPEND_FEN)) > 0) {
                return new ParsedPrice(0, true, "低消超过 ¥100,000，已暂置0请手工核对");
            }
            return new ParsedPrice(fenBd.intValueExact(), false, null);
        } catch (Exception e) {
            return new ParsedPrice(0, true, "低消金额异常（" + raw.trim() + "），已暂置0请手工核对");
        }
    }

    private record RawMenuItem(String categoryName, String name, String priceRaw, String spec, boolean canStore,
                               boolean forceAnomaly, String forceAnomalyReason) {
        RawMenuItem(String categoryName, String name, String priceRaw, String spec, boolean canStore) {
            this(categoryName, name, priceRaw, spec, canStore, false, null);
        }
    }
    public record ParsedPrice(Integer fen, boolean anomaly, String reason) {}

    private List<RawMenuItem> parseMenuLocally(String rawText) {
        if (rawText == null || rawText.isBlank()) {
            return List.of();
        }
        List<RawMenuItem> out = new ArrayList<>();
        String currentCat = "精选酒水";
        String[] lines = rawText.replace("\r\n", "\n").split("\n");
        for (String lineRaw : lines) {
            String line = lineRaw.trim();
            if (line.isEmpty()) continue;
            if ((line.startsWith("【") && line.endsWith("】"))
                    || (line.startsWith("[") && line.endsWith("]"))
                    || line.startsWith("#")) {
                currentCat = line.replaceAll("^[【\\[#\\s]+|[】\\]\\s]+$", "").trim();
                if (currentCat.isEmpty()) currentCat = "精选酒水";
                continue;
            }
            if (line.startsWith("分类:") || line.startsWith("分类：")) {
                currentCat = line.substring(3).trim();
                continue;
            }
            // Helium P1-1 分级取价：
            // 1) 优先取显式 ¥/￥/元 价格（百威 18元 12瓶 → 18元）；
            // 2) 否则取独立价格数字（百威套餐 298 6瓶 → 298，青岛纯生 330ml 18 → 18，麦卡伦12年 1280 整瓶 → 1280）；
            // 3) 仅兜底紧贴单位的数字（百威 18瓶）并强制标 anomaly=true 提醒核价
            int priceStart = -1, priceEnd = -1;
            String priceRaw = "";
            boolean forceAnomaly = false;
            String forceReason = null;

            Matcher em = EXPLICIT_PRICE_PAT.matcher(line);
            while (em.find()) {
                priceStart = em.start(1);
                priceEnd = em.end(1);
                priceRaw = em.group(1).trim();
            }
            if (priceStart < 0) {
                List<int[]> bareHits = new ArrayList<>();
                List<String> bareVals = new ArrayList<>();
                Matcher bm = BARE_PRICE_PAT.matcher(line);
                while (bm.find()) {
                    int s = bm.start(1), e = bm.end(1);
                    // Helium P2-7：行首数字后紧跟酒名（如 1664 白啤 / 1903 听装）属于品牌编号而非价格，跳过
                    if (s == 0 && !line.substring(e).trim().isEmpty()) {
                        continue;
                    }
                    bareHits.add(new int[]{s, e});
                    bareVals.add(bm.group(1).trim());
                }
                if (!bareHits.isEmpty()) {
                    int chosen = -1;
                    for (int i = bareHits.size() - 1; i >= 0; i--) {
                        String after = line.substring(bareHits.get(i)[1]);
                        if (bareHits.size() > 1 && NEXT_COUNT_UNIT_PAT.matcher(after).find()) {
                            continue;
                        }
                        chosen = i;
                        break;
                    }
                    if (chosen < 0) chosen = bareHits.size() - 1;
                    priceStart = bareHits.get(chosen)[0];
                    priceEnd = bareHits.get(chosen)[1];
                    priceRaw = bareVals.get(chosen);
                }
            }
            if (priceStart < 0) {
                Matcher fm = FALLBACK_UNIT_PRICE_PAT.matcher(line);
                while (fm.find()) {
                    int s = fm.start(1), e = fm.end(1);
                    if (s == 0 && !line.substring(e).trim().isEmpty()) {
                        continue;
                    }
                    priceStart = s;
                    priceEnd = e;
                    priceRaw = fm.group(1).trim();
                }
                if (priceStart >= 0) {
                    forceAnomaly = true;
                    forceReason = "疑似数量与价格混写，请核对价格";
                }
            }
            String name;
            String tail = "";
            if (priceStart > 0) {
                name = line.substring(0, priceStart).replaceAll("[\\s,，:：]+$", "").trim();
                tail = line.substring(priceEnd).trim();
            } else {
                name = line;
            }
            if (name.isEmpty()) continue;
            boolean canStore = tail.contains("瓶") || name.contains("瓶") || currentCat.contains("威士忌") || currentCat.contains("洋酒");
            out.add(new RawMenuItem(currentCat, name, priceRaw, tail, canStore, forceAnomaly, forceReason));
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private List<RawMenuItem> callDomesticVlmMenu(String rawText, String imageBase64) {
        try {
            SimpleClientHttpRequestFactory rf = new SimpleClientHttpRequestFactory();
            rf.setConnectTimeout(5000);
            rf.setReadTimeout(20000);
            RestTemplate rt = new RestTemplate(rf);
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.setBearerAuth(vlmKey.trim());
            List<Map<String, Object>> content = new ArrayList<>();
            content.add(Map.of("type", "text", "text",
                    "请把酒吧纸质酒单识别为严格 JSON 数组，每项包含 categoryName, name, priceRaw(原始价格字符串，严禁做元转分计算), spec, canStore(boolean)。"
                            + (rawText != null ? ("补充文本：" + rawText) : "")));
            if (imageBase64 != null && !imageBase64.isBlank()) {
                String dataUri = imageBase64.startsWith("data:") ? imageBase64 : ("data:image/jpeg;base64," + imageBase64);
                content.add(Map.of("type", "image_url", "image_url", Map.of("url", dataUri)));
            }
            Map<String, Object> reqBody = Map.of(
                    "model", vlmModel,
                    "temperature", 0.1,
                    "messages", List.of(Map.of("role", "user", "content", content)));
            String respStr = rt.postForObject(vlmUrl.trim(), new HttpEntity<>(reqBody, headers), String.class);
            if (respStr == null || respStr.isBlank()) return List.of();
            Map<String, Object> resp = JsonUtils.parseObject(respStr, Map.class);
            if (resp == null) return List.of();
            List<Map<String, Object>> choices = (List<Map<String, Object>>) resp.get("choices");
            if (choices == null || choices.isEmpty()) return List.of();
            Map<String, Object> msg = (Map<String, Object>) choices.get(0).get("message");
            String text = msg == null ? null : String.valueOf(msg.get("content"));
            if (text == null) return List.of();
            int s = text.indexOf('[');
            int e = text.lastIndexOf(']');
            if (s < 0 || e <= s) return List.of();
            List<Map<String, Object>> arr = JsonUtils.parseObject(text.substring(s, e + 1), List.class);
            if (arr == null) return List.of();
            List<RawMenuItem> out = new ArrayList<>();
            for (Map<String, Object> row : arr) {
                out.add(new RawMenuItem(
                        str(row.get("categoryName")),
                        str(row.get("name")),
                        str(row.get("priceRaw")),
                        str(row.get("spec")),
                        Boolean.TRUE.equals(row.get("canStore"))));
            }
            return out;
        } catch (Exception ex) {
            log.warn("[AI酒单解析] 境内视觉模型调用降级本地规则: {}", ex.getMessage());
            return List.of();
        }
    }

    private static String str(Object v) {
        return v == null ? "" : String.valueOf(v).trim();
    }

    private static String cleanText(String s, String def, int max) {
        if (s == null || s.isBlank()) return def;
        String t = s.trim();
        return t.length() > max ? t.substring(0, max) : t;
    }

    @Data
    public static class MenuPreviewItem {
        private String categoryName;
        private String name;
        private String priceRaw;
        private Integer priceFen;
        private String spec;
        private boolean canStore;
        private boolean anomaly;
        private String anomalyReason;
    }

    @Data
    public static class MenuPreviewResult {
        private String engine;
        private int totalCount;
        private int anomalyCount;
        private List<MenuPreviewItem> items;
    }

    @Data
    public static class TablePreviewItem {
        private String areaName;
        private String tableNo;
        private int seats;
        private int minSpendFen;
        private boolean anomaly;
        private String anomalyReason;
    }

    @Data
    public static class TablePreviewResult {
        private int totalCount;
        private List<TablePreviewItem> tables;
    }
}
