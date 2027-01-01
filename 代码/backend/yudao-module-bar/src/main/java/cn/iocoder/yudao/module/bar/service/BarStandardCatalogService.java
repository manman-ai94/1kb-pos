package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.controller.admin.catalog.vo.BarCategorySaveReqVO;
import cn.iocoder.yudao.module.bar.controller.admin.catalog.vo.BarProductSaveReqVO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarCategoryDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarProductDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffOpLogDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarCategoryMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarProductMapper;
import jakarta.annotation.Resource;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 1.6.0 Slice 4（#12）：系统预置标准酒吧商品库服务（可一键替换外部 JSON 或覆写 classpath 资源）。
 *
 * 替换口：
 * - 方式 A：直接替换 classpath 下 bar/standard-product-catalog.json；
 * - 方式 B：通过配置 bar.standard-catalog.file（或环境变量 BARPOS_STANDARD_CATALOG_FILE）指向老板自定义 JSON 文件。
 */
@Slf4j
@Service
public class BarStandardCatalogService {

    private static final String DEFAULT_CLASSPATH_CATALOG = "bar/standard-product-catalog.json";
    private static final int MAX_BATCH_ITEMS = 200;
    private static final int MAX_PRICE_FEN = 10_000_000;
    private static final long MAX_EXTERNAL_FILE_BYTES = 2L * 1024 * 1024;

    @Value("${bar.standard-catalog.file:${BARPOS_STANDARD_CATALOG_FILE:}}")
    private String externalCatalogFile;

    @Resource
    private BarPermService permService;
    @Resource
    private BarCatalogService catalogService;
    @Resource
    private BarCategoryMapper categoryMapper;
    @Resource
    private BarProductMapper productMapper;
    @Resource
    @Lazy
    private BarStaffOpLogService opLogService;

    private volatile CatalogFile cachedBuiltin;
    private volatile String cachedExternalPath;
    private volatile long cachedExternalMtime = -1L;
    private volatile CatalogFile cachedExternalFile;

    // ========== 读取标准商品库（按门店当前酒单标出已存在商品） ==========

    public CatalogResp getCatalogForCurrentShop() {
        permService.requireModule("标准商品库", "goods");
        boolean seeCost = catalogService.canSeeCostPrice();
        CatalogFile file = loadCatalogFile();
        Set<String> existingNames = productMapper.selectList(new LambdaQueryWrapperX<BarProductDO>())
                .stream()
                .map(BarProductDO::getName)
                .filter(Objects::nonNull)
                .map(s -> s.trim().toLowerCase(Locale.ROOT))
                .collect(Collectors.toSet());

        CatalogResp resp = new CatalogResp();
        resp.setVersion(file.getVersion() == null ? "1.6.0" : file.getVersion());
        resp.setSource(isExternalActive() ? "custom-file" : "builtin");
        List<CatalogCategoryVO> catVos = new ArrayList<>();
        int total = 0;
        if (file.getCategories() != null) {
            for (CatalogCategoryRaw c : file.getCategories()) {
                if (c == null || c.getName() == null || c.getName().isBlank()) {
                    continue;
                }
                CatalogCategoryVO cv = new CatalogCategoryVO();
                cv.setCode(c.getCode());
                cv.setName(c.getName().trim());
                cv.setSort(c.getSort() == null ? 100 : c.getSort());
                List<CatalogItemVO> itemVos = new ArrayList<>();
                if (c.getItems() != null) {
                    for (CatalogItemRaw it : c.getItems()) {
                        if (it == null || it.getName() == null || it.getName().isBlank()) {
                            continue;
                        }
                        CatalogItemVO iv = new CatalogItemVO();
                        iv.setCode(it.getCode());
                        iv.setCategoryCode(c.getCode());
                        iv.setCategoryName(cv.getName());
                        iv.setName(it.getName().trim());
                        iv.setUnitName(it.getUnitName() == null || it.getUnitName().isBlank() ? "份" : it.getUnitName().trim());
                        iv.setPriceFen(it.getPriceFen() == null ? 0 : it.getPriceFen());
                        iv.setCostPriceFen(seeCost ? it.getCostPriceFen() : null);
                        iv.setStoragePolicy(it.getStoragePolicy() == null ? 0 : it.getStoragePolicy());
                        iv.setStorageDays(it.getStorageDays());
                        iv.setStationId(it.getStationId() == null ? BarProductDO.STATION_BAR : it.getStationId());
                        iv.setTags(it.getTags());
                        iv.setExistsInShop(existingNames.contains(iv.getName().toLowerCase(Locale.ROOT)));
                        itemVos.add(iv);
                        total++;
                    }
                }
                cv.setItems(itemVos);
                catVos.add(cv);
            }
        }
        resp.setCategories(catVos);
        resp.setTotalCount(total);
        return resp;
    }

    // ========== 勾选导入所选标准库商品（单事务原子落库，自动跳过同名） ==========

    @Transactional(rollbackFor = Exception.class)
    public ImportResp importSelected(ImportReq req) {
        BarPermService.Perms p = permService.current();
        if (p == null || p.isReadOnly() || !permService.canModule("goods")) {
            throw exception(PERM_DENIED, "商品库导入");
        }
        if (req == null || req.getItems() == null || req.getItems().isEmpty()) {
            throw exception(STANDARD_CATALOG_EMPTY);
        }
        if (req.getItems().size() > MAX_BATCH_ITEMS) {
            throw exception(STANDARD_CATALOG_ITEM_INVALID);
        }

        // 建立 code -> 默认模板索引，允许客户端仅传 code + 修改后的售价
        CatalogFile file = loadCatalogFile();
        Map<String, CatalogItemRaw> tplByCode = new HashMap<>();
        Map<String, String> catNameByCode = new HashMap<>();
        if (file.getCategories() != null) {
            for (CatalogCategoryRaw c : file.getCategories()) {
                if (c == null || c.getItems() == null) continue;
                String cn = c.getName() == null ? "精选酒水" : c.getName().trim();
                for (CatalogItemRaw it : c.getItems()) {
                    if (it != null && it.getCode() != null && !it.getCode().isBlank()) {
                        tplByCode.put(it.getCode().trim(), it);
                        catNameByCode.put(it.getCode().trim(), cn);
                    }
                }
            }
        }

        // 先全量参数校验，再落库
        List<NormalizedItem> normalized = new ArrayList<>(req.getItems().size());
        for (ImportItemReq item : req.getItems()) {
            if (item == null) {
                throw exception(STANDARD_CATALOG_ITEM_INVALID);
            }
            CatalogItemRaw tpl = (item.getCode() != null && !item.getCode().isBlank()) ? tplByCode.get(item.getCode().trim()) : null;
            String rawCat = notBlank(item.getCategoryName()) ? item.getCategoryName().trim()
                    : (tpl != null ? catNameByCode.getOrDefault(tpl.getCode(), "精选酒水") : "精选酒水");
            String rawName = notBlank(item.getName()) ? item.getName().trim()
                    : (tpl != null && notBlank(tpl.getName()) ? tpl.getName().trim() : "");
            if (rawName.isEmpty() || rawName.length() > 40 || rawCat.isEmpty() || rawCat.length() > 20) {
                throw exception(STANDARD_CATALOG_ITEM_INVALID);
            }
            Integer priceFen = item.getPriceFen() != null ? item.getPriceFen() : (tpl != null ? tpl.getPriceFen() : null);
            if (priceFen == null || priceFen <= 0 || priceFen > MAX_PRICE_FEN) {
                throw exception(STANDARD_CATALOG_ITEM_INVALID);
            }
            String unitName = notBlank(item.getUnitName()) ? item.getUnitName().trim()
                    : (tpl != null && notBlank(tpl.getUnitName()) ? tpl.getUnitName().trim() : "份");
            if (unitName.length() > 12) {
                unitName = unitName.substring(0, 12);
            }
            int storagePolicy = item.getStoragePolicy() != null ? item.getStoragePolicy()
                    : (tpl != null && tpl.getStoragePolicy() != null ? tpl.getStoragePolicy() : 0);
            if (storagePolicy < 0 || storagePolicy > 2) {
                storagePolicy = 0;
            }
            Integer storageDays = item.getStorageDays() != null ? item.getStorageDays() : (tpl != null ? tpl.getStorageDays() : null);
            if (storageDays != null && (storageDays < 1 || storageDays > 3650)) {
                throw exception(STANDARD_CATALOG_ITEM_INVALID);
            }
            Integer costFen = item.getCostPriceFen() != null ? item.getCostPriceFen() : (tpl != null ? tpl.getCostPriceFen() : null);
            if (costFen != null && (costFen < 0 || costFen > MAX_PRICE_FEN)) {
                throw exception(STANDARD_CATALOG_ITEM_INVALID);
            }
            int stationId = item.getStationId() != null ? item.getStationId()
                    : (tpl != null && tpl.getStationId() != null ? tpl.getStationId() : BarProductDO.STATION_BAR);
            if (stationId < 1 || stationId > 3) {
                stationId = BarProductDO.STATION_BAR;
            }
            normalized.add(new NormalizedItem(rawCat, rawName, unitName, priceFen, costFen, storagePolicy, storageDays, stationId));
        }

        boolean editCost = catalogService.canEditCostPrice();
        // 锁分类与商品防并发同名重复建品（分类按小写去空格索引，与 MySQL utf8mb4_unicode_ci 一致）
        Map<String, Long> catMap = new HashMap<>();
        for (BarCategoryDO c : categoryMapper.selectList(new LambdaQueryWrapperX<BarCategoryDO>().last("FOR UPDATE"))) {
            if (c != null && c.getName() != null && !c.getName().isBlank()) {
                catMap.putIfAbsent(c.getName().trim().toLowerCase(Locale.ROOT), c.getId());
            }
        }
        Set<String> existingNames = productMapper.selectList(new LambdaQueryWrapperX<BarProductDO>().last("FOR UPDATE"))
                .stream().map(p0 -> p0.getName() == null ? "" : p0.getName().trim().toLowerCase(Locale.ROOT))
                .collect(Collectors.toSet());

        int createdCats = 0;
        int createdProds = 0;
        int skipped = 0;
        int catSort = (catMap.size() + 1) * 10;
        int prodSort = (existingNames.size() + 1) * 10;
        List<String> createdNames = new ArrayList<>();

        for (NormalizedItem ni : normalized) {
            String key = ni.name().toLowerCase(Locale.ROOT);
            if (!existingNames.add(key)) {
                skipped++;
                continue;
            }
            String catKey = ni.categoryName().toLowerCase(Locale.ROOT);
            Long catId = catMap.get(catKey);
            if (catId == null) {
                BarCategorySaveReqVO cReq = new BarCategorySaveReqVO();
                cReq.setName(ni.categoryName());
                cReq.setSort(catSort);
                catSort += 10;
                catId = catalogService.createCategory(cReq);
                catMap.put(catKey, catId);
                createdCats++;
            }
            BarProductSaveReqVO pReq = new BarProductSaveReqVO();
            pReq.setCategoryId(catId);
            pReq.setName(ni.name());
            pReq.setUnitName(ni.unitName());
            pReq.setPrice(ni.priceFen());
            if (editCost && ni.costPriceFen() != null) {
                pReq.setCostPrice(ni.costPriceFen());
            }
            pReq.setStoragePolicy(ni.storagePolicy());
            pReq.setCanStore(ni.storagePolicy() > 0);
            pReq.setStorageDays(ni.storageDays());
            pReq.setStationId(ni.stationId());
            pReq.setCommissionable(true);
            pReq.setStatus(BarProductDO.STATUS_ON_SALE);
            pReq.setSort(prodSort);
            prodSort += 10;
            catalogService.createProduct(pReq);
            createdProds++;
            createdNames.add(ni.name());
        }

        if (createdProds > 0) {
            opLogService.record(BarStaffOpLogDO.ACT_MENU, 0L,
                    "从标准商品库勾选导入 " + createdProds + " 款商品（新建分类 " + createdCats + " 个，跳过同名 " + skipped + " 款）");
        }

        ImportResp resp = new ImportResp();
        resp.setCreatedCategories(createdCats);
        resp.setCreatedProducts(createdProds);
        resp.setSkippedDuplicates(skipped);
        resp.setCreatedNames(createdNames);
        return resp;
    }

    // ========== 加载与缓存 ==========

    private boolean isExternalActive() {
        if (externalCatalogFile == null || externalCatalogFile.isBlank()) {
            return false;
        }
        try {
            return Files.isRegularFile(Path.of(externalCatalogFile.trim()));
        } catch (Exception ignored) {
            return false;
        }
    }

    private CatalogFile loadCatalogFile() {
        if (isExternalActive()) {
            try {
                String pathStr = externalCatalogFile.trim();
                Path path = Path.of(pathStr);
                long size = Files.size(path);
                if (size > MAX_EXTERNAL_FILE_BYTES) {
                    log.warn("[标准商品库] 外部商品库文件体积超限（{} bytes > {}），降级内置库", size, MAX_EXTERNAL_FILE_BYTES);
                } else {
                    long mtime = Files.getLastModifiedTime(path).toMillis();
                    CatalogFile extCached = this.cachedExternalFile;
                    if (extCached != null && pathStr.equals(this.cachedExternalPath) && mtime == this.cachedExternalMtime) {
                        return extCached;
                    }
                    String json = Files.readString(path, StandardCharsets.UTF_8);
                    CatalogFile parsed = JsonUtils.parseObject(json, CatalogFile.class);
                    if (parsed != null && parsed.getCategories() != null) {
                        this.cachedExternalPath = pathStr;
                        this.cachedExternalMtime = mtime;
                        this.cachedExternalFile = parsed;
                        return parsed;
                    }
                }
            } catch (Exception e) {
                log.warn("[标准商品库] 读取外部商品库文件失败（{}），降级内置库：{}", externalCatalogFile, e.getMessage());
            }
        }
        CatalogFile cached = this.cachedBuiltin;
        if (cached != null) {
            return cached;
        }
        try (InputStream in = new ClassPathResource(DEFAULT_CLASSPATH_CATALOG).getInputStream()) {
            String json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            CatalogFile parsed = JsonUtils.parseObject(json, CatalogFile.class);
            if (parsed != null) {
                this.cachedBuiltin = parsed;
                return parsed;
            }
        } catch (Exception e) {
            log.error("[标准商品库] 加载内置标准商品库失败：{}", e.getMessage());
        }
        CatalogFile empty = new CatalogFile();
        empty.setVersion("empty");
        empty.setCategories(List.of());
        return empty;
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    private record NormalizedItem(String categoryName, String name, String unitName, int priceFen,
                                  Integer costPriceFen, int storagePolicy, Integer storageDays, int stationId) {
    }

    // ========== JSON Schema & API VO ==========

    @Data
    public static class CatalogFile {
        private String version;
        private String note;
        private List<CatalogCategoryRaw> categories;
    }

    @Data
    public static class CatalogCategoryRaw {
        private String code;
        private String name;
        private Integer sort;
        private List<CatalogItemRaw> items;
    }

    @Data
    public static class CatalogItemRaw {
        private String code;
        private String name;
        private String unitName;
        private Integer priceFen;
        private Integer costPriceFen;
        private Integer storagePolicy;
        private Integer storageDays;
        private Integer stationId;
        private String tags;
    }

    @Data
    public static class CatalogResp {
        private String version;
        private String source;
        private Integer totalCount;
        private List<CatalogCategoryVO> categories;
    }

    @Data
    public static class CatalogCategoryVO {
        private String code;
        private String name;
        private Integer sort;
        private List<CatalogItemVO> items;
    }

    @Data
    public static class CatalogItemVO {
        private String code;
        private String categoryCode;
        private String categoryName;
        private String name;
        private String unitName;
        private Integer priceFen;
        private Integer costPriceFen;
        private Integer storagePolicy;
        private Integer storageDays;
        private Integer stationId;
        private String tags;
        private Boolean existsInShop;
    }

    @Data
    public static class ImportReq {
        private List<ImportItemReq> items;
    }

    @Data
    public static class ImportItemReq {
        private String code;
        private String categoryName;
        private String name;
        private String unitName;
        private Integer priceFen;
        private Integer costPriceFen;
        private Integer storagePolicy;
        private Integer storageDays;
        private Integer stationId;
    }

    @Data
    public static class ImportResp {
        private Integer createdCategories;
        private Integer createdProducts;
        private Integer skippedDuplicates;
        private List<String> createdNames;
    }
}
