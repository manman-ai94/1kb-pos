package cn.iocoder.yudao.module.bar.service;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.controller.admin.catalog.vo.*;
import cn.iocoder.yudao.module.bar.dal.dataobject.*;
import cn.iocoder.yudao.module.bar.dal.mysql.BarCategoryMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarProductMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarProductSkuMapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 酒单：分类、商品与多规格 SKU（1.0.5 Batch 1 升级）。
 * 全类写操作严格遵守「bar_product → bar_product_sku」统一锁序，防并发 AB-BA 死锁。
 */
@Service
public class BarCatalogService {

    private static final int MAX_PRODUCT_PHOTOS = 6;

    @org.springframework.beans.factory.annotation.Value("${bar.media.allowed-hosts:1kb2027.com}")
    private String allowedMediaHosts;

    @Resource
    private BarCategoryMapper categoryMapper;
    @Resource
    private BarProductMapper productMapper;
    @Resource
    private BarProductSkuMapper skuMapper;
    @Resource
    private BarGrouponService grouponService;
    @Resource
    private BarPhotoService photoService;
    @Resource
    private BarSoldoutService soldoutService;
    @Resource
    private BarShopSettingService shopSettingService;
    @Resource
    private BarRecipeService recipeService;
    @Resource
    private BarComboService comboService;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarPerfService perfService;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarPermService permService;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarStaffService staffService;
    @Resource
    private cn.iocoder.yudao.module.bar.dal.mysql.BarStockSupplierMapper supplierMapper;
    @Resource
    private cn.iocoder.yudao.module.bar.dal.mysql.BarOutputDeptMapper outputDeptMapper;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarStaffOpLogService opLogService;

    /** 1.1.0 L3 P1-5 & 1.4.0 #18 (Helium P2-NEW-1)：与 BarStockService.canSeeStockCost() 保持完全一致的成本价可见口径（遵守显式白名单） */
    private boolean canSeeCostPrice() {
        if (cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils.getLoginUserId() == null) {
            return false;
        }
        BarPermService.Perms p = permService.current();
        if (p == null) return false;
        if (p.isOwner() || p.isReadOnly()) return true;
        boolean hasStockWb = BarPermService.hasWbModule(p, "stock", "stock_in", "stock_out", "stock_check");
        boolean appStock = p.getExtPerms() != null && Boolean.TRUE.equals(p.getExtPerms().getApproveStock());
        if (BarPermService.hasExplicitWbModules(p)) {
            return hasStockWb && (appStock || p.isCanAdmin() || p.isCanSeeBooks());
        }
        return p.isCanAdmin() || p.isCanSeeBooks() || appStock;
    }

    /** 1.1.2 Helium P1-1 & 1.4.0 #18 (Helium P2-NEW-1)：成本进价写权限与只读看账严格拆离（排除 canSeeBooks 与平台只读，遵守显式白名单） */
    private boolean canEditCostPrice() {
        if (cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils.getLoginUserId() == null) {
            return false;
        }
        BarPermService.Perms p = permService.current();
        if (p == null || p.isReadOnly()) return false;
        if (p.isOwner()) return true;
        boolean appStock = p.getExtPerms() != null && Boolean.TRUE.equals(p.getExtPerms().getApproveStock());
        if (BarPermService.hasExplicitWbModules(p)) {
            boolean hasAnyStockWb = BarPermService.hasWbModule(p, "stock", "stock_in", "stock_out", "stock_check");
            boolean hasEditStockWb = BarPermService.hasWbModule(p, "stock", "stock_in");
            return (hasAnyStockWb && appStock) || (hasEditStockWb && p.isCanAdmin());
        }
        return p.isCanAdmin() || appStock;
    }

    // ========== 分类 ==========

    @Transactional(rollbackFor = Exception.class)
    public Long createCategory(BarCategorySaveReqVO reqVO) {
        validateCategoryNameUnique(null, reqVO.getName());
        if (reqVO.getIconPhotoId() != null && Boolean.TRUE.equals(reqVO.getClearIcon())) {
            throw invalidParamException("不能同时上传并清空分类图标");
        }
        int displayMode = normalizeDisplayMode(reqVO.getDisplayMode(), BarCategoryDO.DISPLAY_SMALL);
        // 即使传了 iconPhotoId，如同时携带非空 iconUrl 也先跑白名单校验，不静默放过恶意入参
        if (reqVO.getIconPhotoId() != null && StrUtil.isNotBlank(reqVO.getIconUrl())) {
            sanitizeCategoryIconUrl(reqVO.getIconUrl(), null);
        }
        String cleanIconUrl = (reqVO.getIconPhotoId() == null && !Boolean.TRUE.equals(reqVO.getClearIcon()))
                ? sanitizeCategoryIconUrl(reqVO.getIconUrl(), null) : null;

        BarCategoryDO category = BeanUtils.toBean(reqVO, BarCategoryDO.class);
        category.setId(null);
        // 1.1.3 #4：新增分类未指定序号时自动按现有最大序号 +10 递增，保证按添加先后顺序从小到大展示
        if (category.getSort() == null) {
            BarCategoryDO maxRow = categoryMapper.selectOne(new LambdaQueryWrapperX<BarCategoryDO>()
                    .orderByDesc(BarCategoryDO::getSort)
                    .orderByDesc(BarCategoryDO::getId)
                    .last("LIMIT 1"));
            int nextSort = (maxRow != null && maxRow.getSort() != null ? Math.max(0, maxRow.getSort()) : 0) + 10;
            category.setSort(nextSort);
        }
        category.setAllowSale(!Boolean.FALSE.equals(reqVO.getAllowSale()));
        category.setAllowQrOrder(!Boolean.FALSE.equals(reqVO.getAllowQrOrder()));
        category.setManageStockVisible(!Boolean.FALSE.equals(reqVO.getManageStockVisible()));
        category.setIconUrl(cleanIconUrl);
        category.setDisplayMode(displayMode);
        categoryMapper.insert(category);
        if (reqVO.getIconPhotoId() != null) {
            String attachedUrl = photoService.attach(reqVO.getIconPhotoId(), BarPhotoDO.BIZ_PRODUCT, category.getId());
            categoryMapper.update(null, new LambdaUpdateWrapper<BarCategoryDO>()
                    .eq(BarCategoryDO::getId, category.getId())
                    .set(BarCategoryDO::getIconUrl, attachedUrl));
        }
        return category.getId();
    }

    @Transactional(rollbackFor = Exception.class)
    public void updateCategory(BarCategorySaveReqVO reqVO) {
        BarCategoryDO existing = reqVO.getId() == null ? null : categoryMapper.selectOne(
                new LambdaQueryWrapperX<BarCategoryDO>().eq(BarCategoryDO::getId, reqVO.getId()).last("FOR UPDATE"));
        if (existing == null) {
            throw exception(CATEGORY_NOT_EXISTS);
        }
        validateCategoryNameUnique(reqVO.getId(), reqVO.getName());
        if (reqVO.getIconPhotoId() != null && Boolean.TRUE.equals(reqVO.getClearIcon())) {
            throw invalidParamException("不能同时上传并清空分类图标");
        }
        int displayMode = normalizeDisplayMode(reqVO.getDisplayMode(), existing.getDisplayMode());

        boolean clearIconUrl = false;
        String finalIconUrl;
        if (reqVO.getIconPhotoId() != null) {
            if (StrUtil.isNotBlank(reqVO.getIconUrl())) {
                sanitizeCategoryIconUrl(reqVO.getIconUrl(), existing.getIconUrl());
            }
            // 弱网超时重试幂等兜底：若该照片已挂靠在当前分类上且 iconUrl 匹配，直接沿用防误报“照片没传上”
            Long attachedRef = photoService.refOf(reqVO.getIconPhotoId(), BarPhotoDO.BIZ_PRODUCT);
            if (Objects.equals(attachedRef, existing.getId())
                    && StrUtil.isNotBlank(existing.getIconUrl())
                    && existing.getIconUrl().startsWith("/bar/photo/view?id=" + reqVO.getIconPhotoId() + "&")) {
                finalIconUrl = existing.getIconUrl();
            } else {
                finalIconUrl = photoService.attach(reqVO.getIconPhotoId(), BarPhotoDO.BIZ_PRODUCT, existing.getId());
            }
        } else if (Boolean.TRUE.equals(reqVO.getClearIcon()) || (reqVO.getIconUrl() != null && StrUtil.isBlank(reqVO.getIconUrl()))) {
            clearIconUrl = true;
            finalIconUrl = null;
        } else if (reqVO.getIconUrl() != null) {
            finalIconUrl = sanitizeCategoryIconUrl(reqVO.getIconUrl(), existing.getIconUrl());
        } else {
            finalIconUrl = existing.getIconUrl();
        }

        BarCategoryDO update = BeanUtils.toBean(reqVO, BarCategoryDO.class);
        if (reqVO.getSort() == null) {
            update.setSort(existing.getSort() != null ? existing.getSort() : 0);
        }
        if (reqVO.getAllowSale() == null) {
            update.setAllowSale(existing.getAllowSale() == null || Boolean.TRUE.equals(existing.getAllowSale()));
        }
        if (reqVO.getAllowQrOrder() == null) {
            update.setAllowQrOrder(existing.getAllowQrOrder() == null || Boolean.TRUE.equals(existing.getAllowQrOrder()));
        }
        if (reqVO.getManageStockVisible() == null) {
            update.setManageStockVisible(existing.getManageStockVisible() == null || Boolean.TRUE.equals(existing.getManageStockVisible()));
        }
        update.setDisplayMode(displayMode);
        update.setIconUrl(finalIconUrl);
        categoryMapper.updateById(update);
        if (clearIconUrl) {
            categoryMapper.update(null, new LambdaUpdateWrapper<BarCategoryDO>()
                    .eq(BarCategoryDO::getId, existing.getId())
                    .set(BarCategoryDO::getIconUrl, null));
        }
    }

    private static int normalizeDisplayMode(Integer mode, Integer fallback) {
        if (mode == null) {
            return (fallback != null && fallback >= BarCategoryDO.DISPLAY_SMALL && fallback <= BarCategoryDO.DISPLAY_NO_IMG)
                    ? fallback : BarCategoryDO.DISPLAY_SMALL;
        }
        if (mode < BarCategoryDO.DISPLAY_SMALL || mode > BarCategoryDO.DISPLAY_NO_IMG) {
            throw invalidParamException("分类商品展示模式仅支持 1~4");
        }
        return mode;
    }

    private boolean isAllowedOwnHttpsHost(String host) {
        if (StrUtil.isBlank(host)) {
            return false;
        }
        String h = host.toLowerCase(Locale.ROOT);
        if (h.endsWith(".")) {
            h = h.substring(0, h.length() - 1);
        }
        String raw = StrUtil.blankToDefault(allowedMediaHosts, "1kb2027.com");
        for (String part : raw.split(",")) {
            String d = part.trim().toLowerCase(Locale.ROOT);
            if (d.startsWith(".")) {
                d = d.substring(1);
            }
            if (d.isEmpty()) {
                continue;
            }
            if (h.equals(d) || h.endsWith("." + d)) {
                return true;
            }
        }
        return false;
    }

    /** 1.5.0 #14：分类图标 URL 强协议与自有域名白名单（防 XSS / 非法外链 / 伪造或绝对地址借图 / 路径穿越） */
    private String sanitizeCategoryIconUrl(String rawUrl, String existingIconUrl) {
        String clean = StrUtil.trimToNull(rawUrl);
        if (clean == null) {
            return null;
        }
        if (clean.length() > 512) {
            throw invalidParamException("图标地址长度不能超过 512");
        }
        for (int i = 0; i < clean.length(); i++) {
            char ch = clean.charAt(i);
            if (ch <= 0x20 || ch == 0x7F || Character.isWhitespace(ch) || Character.isISOControl(ch)
                    || ch == '"' || ch == '\'' || ch == '<' || ch == '>' || ch == '\\' || ch == '`') {
                throw invalidParamException("图标地址包含非法字符");
            }
        }
        String low = clean.toLowerCase(Locale.ROOT);
        if (low.startsWith("/bar/photo/")) {
            if (StrUtil.isNotBlank(existingIconUrl) && clean.equals(existingIconUrl.trim())) {
                return clean;
            }
            throw invalidParamException("图片地址无效，请重新上传");
        }
        if (low.startsWith("/static/") || low.startsWith("/demo/")) {
            if (low.contains("..") || low.contains("//") || low.contains("%2e") || low.contains("%252e")
                    || low.contains("%2f") || low.contains("%5c")) {
                throw invalidParamException("图标相对路径不合法");
            }
            return clean;
        }
        if (low.startsWith("https://")) {
            try {
                java.net.URI uri = java.net.URI.create(clean);
                int port = uri.getPort();
                if (!"https".equalsIgnoreCase(uri.getScheme())
                        || uri.getRawUserInfo() != null
                        || (port != -1 && port != 443)
                        || StrUtil.isBlank(uri.getHost())
                        || !isAllowedOwnHttpsHost(uri.getHost())) {
                    throw invalidParamException("图标地址仅支持本站上传、站内相对路径或自有 HTTPS 域名");
                }
                String rawPath = uri.getRawPath();
                if (rawPath != null) {
                    String lp = rawPath.toLowerCase(Locale.ROOT);
                    if (lp.contains("..") || lp.contains("%2e") || lp.contains("%252e")
                            || lp.contains("%2f") || lp.contains("%5c") || lp.contains("/bar/photo/")) {
                        throw invalidParamException("图标地址路径不合法");
                    }
                }
                return clean;
            } catch (IllegalArgumentException e) {
                throw invalidParamException("图标地址格式不正确");
            }
        }
        throw invalidParamException("图标地址仅支持本站上传、站内相对路径或自有 HTTPS 域名");
    }

    public BarCategoryDO getCategory(Long id) {
        return id == null ? null : categoryMapper.selectById(id);
    }

    /** 1.1.2 #8：全店分类拖拽/上下移重排（按 ID 升序加行锁防并发死锁，严控归属当前租户） */
    @Transactional(rollbackFor = Exception.class)
    public void reorderCategories(List<Long> orderedIds) {
        if (orderedIds == null || orderedIds.isEmpty()) {
            return;
        }
        List<Long> dedup = orderedIds.stream().filter(Objects::nonNull).distinct().toList();
        if (dedup.isEmpty()) {
            return;
        }
        List<BarCategoryDO> all = categoryMapper.selectList(new LambdaQueryWrapperX<BarCategoryDO>()
                .orderByAsc(BarCategoryDO::getId)
                .last("FOR UPDATE"));
        Map<Long, BarCategoryDO> byId = all.stream()
                .collect(Collectors.toMap(BarCategoryDO::getId, c -> c, (a, b) -> a));
        for (Long cid : dedup) {
            if (!byId.containsKey(cid)) {
                throw exception(CATEGORY_NOT_EXISTS);
            }
        }
        List<Long> finalOrder = new ArrayList<>(all.size());
        finalOrder.addAll(dedup);
        Set<Long> seen = new HashSet<>(dedup);
        all.stream()
                .filter(c -> !seen.contains(c.getId()))
                .sorted(Comparator.comparing((BarCategoryDO c) -> c.getSort() == null ? 0 : c.getSort())
                        .thenComparing(BarCategoryDO::getId))
                .map(BarCategoryDO::getId)
                .forEach(finalOrder::add);
        for (int i = 0; i < finalOrder.size(); i++) {
            int nextSort = (i + 1) * 10;
            Long cid = finalOrder.get(i);
            BarCategoryDO cur = byId.get(cid);
            if (!Objects.equals(cur.getSort(), nextSort)) {
                BarCategoryDO upd = new BarCategoryDO();
                upd.setId(cid);
                upd.setSort(nextSort);
                categoryMapper.updateById(upd);
            }
        }
    }

    public void deleteCategory(Long id) {
        validateCategoryExists(id);
        if (countProductByCategory(id) > 0) {
            throw exception(CATEGORY_HAS_PRODUCT);
        }
        categoryMapper.deleteById(id);
    }

    public List<BarCategoryDO> getCategoryList() {
        return categoryMapper.selectList(new LambdaQueryWrapperX<BarCategoryDO>()
                .orderByAsc(BarCategoryDO::getSort).orderByAsc(BarCategoryDO::getId));
    }

    public long countProductByCategory(Long categoryId) {
        return productMapper.selectCount(BarProductDO::getCategoryId, categoryId);
    }

    private static boolean isNonStockCategoryName(String name) {
        if (StrUtil.isBlank(name)) return false;
        String n = name.trim();
        return n.matches(".*(小吃|小食|果盘|拼盘|零食|炸物|烧烤|主食|甜品|套餐|团购|其他|其它|杂项|服务|香烟).*");
    }

    private BarCategoryDO validateCategoryExists(Long id) {
        BarCategoryDO category = id == null ? null : categoryMapper.selectById(id);
        if (category == null) {
            throw exception(CATEGORY_NOT_EXISTS);
        }
        return category;
    }

    private void validateCategoryNameUnique(Long id, String name) {
        BarCategoryDO same = categoryMapper.selectOne(BarCategoryDO::getName, name);
        if (same != null && !Objects.equals(same.getId(), id)) {
            throw exception(CATEGORY_NAME_DUPLICATE);
        }
    }

    // ========== 商品 ==========

    @Transactional(rollbackFor = Exception.class)
    public Long createProduct(BarProductSaveReqVO reqVO) {
        BarCategoryDO cat = validateCategoryExists(reqVO.getCategoryId());
        if (reqVO.getOutputDeptId() != null && reqVO.getOutputDeptId() > 0) {
            shopSettingService.lockShopSettingForUpdate();
            if (outputDeptMapper.selectById(reqVO.getOutputDeptId()) == null) {
                throw exception(OUTPUT_DEPT_NOT_EXISTS);
            }
        }
        BarProductDO product = BeanUtils.toBean(reqVO, BarProductDO.class);
        product.setId(null);
        product.setOutputDeptId(reqVO.getOutputDeptId() != null && reqVO.getOutputDeptId() > 0 ? reqVO.getOutputDeptId() : null);
        if (!canSeeCostPrice()) {
            product.setCostPrice(null);
        }
        boolean isCombo = Objects.equals(reqVO.getProductType(), BarProductDO.TYPE_COMBO);
        product.setProductType(isCombo ? BarProductDO.TYPE_COMBO : BarProductDO.TYPE_SINGLE);
        product.setStationId(reqVO.getStationId() != null ? reqVO.getStationId() : BarProductDO.STATION_BAR);
        // 1.1.0 Batch 3：商品管库存智能默认（店内套餐恒为 false；小吃/果盘/团购/其他类默认 false；酒水类默认 true）
        boolean defManageStock = !isCombo && !isNonStockCategoryName(cat.getName());
        boolean manageStock = isCombo ? false : (reqVO.getManageStock() != null ? reqVO.getManageStock() : defManageStock);
        product.setManageStock(manageStock);
        product.setTrackInventory(manageStock);
        product.setStockWarnQty(manageStock ? reqVO.getStockWarnQty() : null);
        product.setRecycleCommFen(manageStock && reqVO.getRecycleCommFen() != null && reqVO.getRecycleCommFen() > 0 ? reqVO.getRecycleCommFen() : 0);
        if (manageStock && reqVO.getSupplierId() != null && reqVO.getSupplierId() > 0) {
            validateSupplierExists(reqVO.getSupplierId());
            product.setSupplierId(reqVO.getSupplierId());
        } else {
            product.setSupplierId(null);
        }
        int storagePolicy = isCombo ? BarProductDO.STORAGE_NONE : resolveStoragePolicyOnCreate(reqVO);
        product.setStoragePolicy(storagePolicy);
        product.setCanStore(storagePolicy > BarProductDO.STORAGE_NONE);
        product.setStorageDays(storagePolicy == BarProductDO.STORAGE_NONE || Boolean.TRUE.equals(reqVO.getClearStorageDays())
                ? null : reqVO.getStorageDays());
        boolean mktPerf = resolveMktPerfOnCreate(reqVO);
        product.setCommissionable(mktPerf);
        product.setCountMktPerf(mktPerf);
        // 1.3.0 Slice 4（Carbon P1-3）：双业绩开关独立；仅当老端未传 countOrderPerf/countMktPerf 且显式传 commissionable=false 时兼容联动
        boolean orderPerf = (reqVO.getCountOrderPerf() == null && reqVO.getCountMktPerf() == null && Boolean.FALSE.equals(reqVO.getCommissionable()))
                ? false : !Boolean.FALSE.equals(reqVO.getCountOrderPerf());
        product.setCountOrderPerf(orderPerf);
        product.setCountMinSpend(!Boolean.FALSE.equals(reqVO.getCountMinSpend()));
        product.setAllowSale(!Boolean.FALSE.equals(reqVO.getAllowSale()));
        product.setAllowQrOrder(!Boolean.FALSE.equals(reqVO.getAllowQrOrder()));
        product.setMemberPayPolicy(reqVO.getMemberPayPolicy() != null ? reqVO.getMemberPayPolicy() : BarProductDO.MEMBER_PAY_ALL);
        product.setIntro(StrUtil.trimToNull(reqVO.getIntro()));
        product.setUnitName(StrUtil.trimToNull(reqVO.getUnitName()));
        product.setMinQty(!isCombo && reqVO.getMinQty() != null && reqVO.getMinQty() > 1 ? reqVO.getMinQty() : null);
        // 1.1.2 #9/#10：促销品属性（促销品标记、可选促销员列表、促销提成模式/额/比例；促销提成仅店主可设）
        boolean isPromo = Boolean.TRUE.equals(reqVO.getIsPromoItem());
        product.setIsPromoItem(isPromo);
        List<Long> cleanPromoStaff = validatePromoStaffIds(reqVO.getPromoStaffIds());
        product.setPromoStaffIds(cleanPromoStaff);
        PromoCommNormalized pc = normalizePromoComm(reqVO.getPromoCommMode(), reqVO.getPromoCommAmount(), reqVO.getPromoCommRateBp());
        if (pc.mode() != 0) {
            requireOwnerForPromoComm();
        }
        product.setPromoCommMode(pc.mode());
        product.setPromoCommAmount(pc.amount());
        product.setPromoCommRateBp(pc.rateBp());

        List<String> keptUrls = sanitizeInputUrls(reqVO.getPicUrls(), reqVO.getPicUrl(), Set.of());
        int remainPhotoSlots = Math.max(0, MAX_PRODUCT_PHOTOS - keptUrls.size());
        List<Long> cleanPhotoIds = dedupPhotoIds(reqVO.getPhotoIds());
        if (cleanPhotoIds.size() > remainPhotoSlots) {
            throw invalidParamException("商品图片最多 6 张");
        }
        applyFinalUrls(product, keptUrls, List.of());
        normalizeSpecs(product);

        List<BarProductSaveReqVO.SkuSaveVO> normalizedSkus = prepareSkusForSave(reqVO, null, Map.of(), false);
        BarProductSaveReqVO.SkuSaveVO defSku = normalizedSkus.stream()
                .filter(s -> Boolean.TRUE.equals(s.getIsDefault())).findFirst().orElse(normalizedSkus.get(0));
        // 1.0.9 #3：主表展示价优先取可售规格最低价（默认单位不售卖时，取其他可售规格价），兜底默认规格价
        Integer repPrice = normalizedSkus.stream()
                .filter(s -> !Objects.equals(s.getStatus(), BarProductSkuDO.STATUS_OFF) && !Boolean.FALSE.equals(s.getSellable()))
                .map(BarProductSaveReqVO.SkuSaveVO::getPrice).filter(Objects::nonNull)
                .min(Integer::compareTo).orElse(defSku.getPrice());
        product.setPrice(repPrice);
        if (StrUtil.isBlank(product.getUnitName())) {
            product.setUnitName(StrUtil.isNotBlank(defSku.getUnitName()) ? defSku.getUnitName() : defSku.getName());
        }

        productMapper.insert(product);
        if (!cleanPhotoIds.isEmpty()) {
            List<String> attached = attachPhotos(cleanPhotoIds, product.getId());
            applyFinalUrls(product, keptUrls, attached);
            BarProductDO picUpd = new BarProductDO();
            picUpd.setId(product.getId());
            picUpd.setPicUrl(product.getPicUrl());
            picUpd.setPicUrls(product.getPicUrls());
            productMapper.updateById(picUpd);
        }
        syncSkus(product, normalizedSkus, List.of());
        if (isCombo) {
            comboService.saveComboGroupsInTx(product.getId(), product.getMemberPayPolicy(), reqVO.getComboGroups());
        } else if (reqVO.getRecipeGroupIds() != null && !reqVO.getRecipeGroupIds().isEmpty()) {
            recipeService.bindProductGroupsInTx(product.getId(), reqVO.getRecipeGroupIds());
        }
        if (reqVO.getCommissionMode() != null && reqVO.getCommissionMode() != 0) {
            perfService.upsertProductCommissions(Map.of(
                    product.getId(),
                    new BarPerfService.ProductCommSpec(reqVO.getCommissionMode(), reqVO.getCommissionAmount(), reqVO.getCommissionRateBp())
            ));
        }
        return product.getId();
    }

    @Transactional(rollbackFor = Exception.class)
    public void updateProduct(BarProductSaveReqVO reqVO) {
        // 1.3.0 Slice 2 & Helium P1-1：凡涉及出品部门写或商品提成写（upsertProductCommissions 内锁 bar_shop_setting），
        // 统一先锁 bar_shop_setting 再锁 bar_product，严守 bar_shop_setting -> bar_product -> bar_product_sku 全局锁序防 AB-BA 死锁
        boolean needShopLock = (reqVO.getOutputDeptId() != null && reqVO.getOutputDeptId() > 0)
                || Boolean.TRUE.equals(reqVO.getClearOutputDeptId())
                || reqVO.getCommissionMode() != null;
        if (needShopLock) {
            shopSettingService.lockShopSettingForUpdate();
            if (reqVO.getOutputDeptId() != null && reqVO.getOutputDeptId() > 0
                    && outputDeptMapper.selectById(reqVO.getOutputDeptId()) == null) {
                throw exception(OUTPUT_DEPT_NOT_EXISTS);
            }
        }
        // 先锁主表行，严格遵守 bar_product → bar_product_sku 全局锁序
        BarProductDO existing = reqVO.getId() == null ? null : productMapper.selectOne(
                new LambdaQueryWrapperX<BarProductDO>().eq(BarProductDO::getId, reqVO.getId()).last("FOR UPDATE"));
        if (existing == null) {
            throw exception(PRODUCT_NOT_EXISTS);
        }
        validateCategoryExists(reqVO.getCategoryId());
        BarProductDO product = BeanUtils.toBean(reqVO, BarProductDO.class);
        // 1.1.0 L3 P1-5：无成本价权限时强制保留库中原 costPrice，杜绝被编辑接口置空或篡改
        if (!canSeeCostPrice()) {
            product.setCostPrice(existing.getCostPrice());
        }
        int existingType = existing.getProductType() != null ? existing.getProductType() : BarProductDO.TYPE_SINGLE;
        if (reqVO.getProductType() != null && !Objects.equals(reqVO.getProductType(), existingType)) {
            throw exception(COMBO_PRODUCT_TYPE_IMMUTABLE);
        }
        boolean isCombo = existingType == BarProductDO.TYPE_COMBO;
        product.setProductType(existingType);
        // 存酒策略双向兼容（店内套餐强制不可存，防父行误进存酒列表；单品兼容老端回传）
        int oldSp = existing.getStoragePolicy() != null ? existing.getStoragePolicy()
                : (Boolean.TRUE.equals(existing.getCanStore()) ? BarProductDO.STORAGE_WHOLE_ONLY : BarProductDO.STORAGE_NONE);
        boolean oldCanStore = oldSp > BarProductDO.STORAGE_NONE;
        boolean spChanged = reqVO.getStoragePolicy() != null && !Objects.equals(reqVO.getStoragePolicy(), oldSp);
        boolean csChanged = reqVO.getCanStore() != null && !Objects.equals(reqVO.getCanStore(), oldCanStore);
        int finalSp = isCombo ? BarProductDO.STORAGE_NONE : oldSp;
        if (!isCombo) {
            if (spChanged) {
                finalSp = reqVO.getStoragePolicy();
            } else if (csChanged) {
                finalSp = reqVO.getCanStore() ? (oldSp > 0 ? oldSp : BarProductDO.STORAGE_WHOLE_ONLY) : BarProductDO.STORAGE_NONE;
            } else if (reqVO.getStoragePolicy() != null) {
                finalSp = reqVO.getStoragePolicy();
            } else if (reqVO.getCanStore() != null) {
                finalSp = reqVO.getCanStore() ? (oldSp > 0 ? oldSp : BarProductDO.STORAGE_WHOLE_ONLY) : BarProductDO.STORAGE_NONE;
            }
        }
        if (isCombo || reqVO.getStoragePolicy() != null || reqVO.getCanStore() != null) {
            product.setStoragePolicy(finalSp);
            product.setCanStore(finalSp > BarProductDO.STORAGE_NONE);
        }

        // 双业绩开关双向兼容（兼容老端 `{...get(), commissionable: x}` 回传旧 countMktPerf 时以真实变更项为准；新端显式改 countMktPerf/countOrderPerf 时彻底独立）
        boolean oldMkt = existing.getCountMktPerf() != null ? existing.getCountMktPerf() : !Boolean.FALSE.equals(existing.getCommissionable());
        boolean oldOrderPerf = !Boolean.FALSE.equals(existing.getCountOrderPerf());
        boolean mktChanged = reqVO.getCountMktPerf() != null && !Objects.equals(reqVO.getCountMktPerf(), oldMkt);
        boolean commChanged = reqVO.getCommissionable() != null && !Objects.equals(reqVO.getCommissionable(), oldMkt);
        if (mktChanged) {
            product.setCountMktPerf(reqVO.getCountMktPerf());
            product.setCommissionable(reqVO.getCountMktPerf());
        } else if (commChanged) {
            product.setCommissionable(reqVO.getCommissionable());
            product.setCountMktPerf(reqVO.getCommissionable());
            // 兼容老接口仅改 commissionable 字段：若请求未显式改变 countOrderPerf 且原先两者一致，同步联动 countOrderPerf
            boolean orderNotExplicitlyChanged = reqVO.getCountOrderPerf() == null
                    || (oldOrderPerf == oldMkt && Objects.equals(reqVO.getCountOrderPerf(), oldOrderPerf));
            if (orderNotExplicitlyChanged) {
                product.setCountOrderPerf(reqVO.getCommissionable());
            }
        } else if (reqVO.getCountMktPerf() != null) {
            product.setCountMktPerf(reqVO.getCountMktPerf());
            product.setCommissionable(reqVO.getCountMktPerf());
        } else if (reqVO.getCommissionable() != null) {
            product.setCommissionable(reqVO.getCommissionable());
            product.setCountMktPerf(reqVO.getCommissionable());
        }

        boolean clearIntro = reqVO.getIntro() != null && StrUtil.isBlank(reqVO.getIntro());
        if (reqVO.getIntro() != null) {
            product.setIntro(StrUtil.trimToNull(reqVO.getIntro()));
        }
        if (reqVO.getUnitName() != null) {
            product.setUnitName(StrUtil.trimToNull(reqVO.getUnitName()));
        }
        boolean clearMinQty = isCombo || Boolean.TRUE.equals(reqVO.getClearMinQty())
                || (reqVO.getMinQty() != null && reqVO.getMinQty() <= 1);
        if (clearMinQty) {
            product.setMinQty(null);
        } else if (reqVO.getMinQty() != null) {
            product.setMinQty(reqVO.getMinQty());
        }
        // 1.1.0 Batch 3：库存开关、预警阈值与单瓶回收提成（店内套餐强制不管理库存）
        if (isCombo) {
            product.setManageStock(false);
            product.setTrackInventory(false);
            product.setStockWarnQty(null);
            product.setRecycleCommFen(0);
            product.setSupplierId(null);
        } else {
            if (reqVO.getManageStock() != null) {
                product.setManageStock(reqVO.getManageStock());
                product.setTrackInventory(reqVO.getManageStock());
            }
            if (reqVO.getRecycleCommFen() != null) {
                product.setRecycleCommFen(Math.max(0, reqVO.getRecycleCommFen()));
            }
            boolean effManageStock = reqVO.getManageStock() != null
                    ? Boolean.TRUE.equals(reqVO.getManageStock())
                    : Boolean.TRUE.equals(existing.getManageStock());
            if (Boolean.TRUE.equals(reqVO.getClearSupplierId()) || !effManageStock) {
                product.setSupplierId(null);
            } else if (reqVO.getSupplierId() != null) {
                if (reqVO.getSupplierId() <= 0) {
                    product.setSupplierId(null);
                } else {
                    validateSupplierExists(reqVO.getSupplierId());
                    product.setSupplierId(reqVO.getSupplierId());
                }
            } else {
                product.setSupplierId(existing.getSupplierId());
            }
        }
        // 1.1.2 #9/#10：促销品属性更新（仅当入参显式携带时覆盖，保护老端不误清促销设置）
        if (reqVO.getIsPromoItem() != null) {
            product.setIsPromoItem(Boolean.TRUE.equals(reqVO.getIsPromoItem()));
        } else {
            product.setIsPromoItem(Boolean.TRUE.equals(existing.getIsPromoItem()));
        }
        if (reqVO.getPromoStaffIds() != null) {
            product.setPromoStaffIds(validatePromoStaffIds(reqVO.getPromoStaffIds()));
        } else {
            product.setPromoStaffIds(existing.getPromoStaffIds());
        }
        if (reqVO.getPromoCommMode() != null || reqVO.getPromoCommAmount() != null || reqVO.getPromoCommRateBp() != null) {
            Integer effMode = reqVO.getPromoCommMode() != null ? reqVO.getPromoCommMode() : existing.getPromoCommMode();
            int modeVal = effMode == null ? 0 : effMode;
            if (reqVO.getPromoCommAmount() != null && reqVO.getPromoCommAmount() > 0 && modeVal != 1 && modeVal != 3) {
                throw invalidParamException("请同时指定匹配的促销提成方式");
            }
            if (reqVO.getPromoCommRateBp() != null && reqVO.getPromoCommRateBp() > 0 && modeVal != 2 && modeVal != 3) {
                throw invalidParamException("请同时指定匹配的促销提成方式");
            }
            Integer effAmt = reqVO.getPromoCommAmount() != null ? reqVO.getPromoCommAmount() : existing.getPromoCommAmount();
            Integer effRate = reqVO.getPromoCommRateBp() != null ? reqVO.getPromoCommRateBp() : existing.getPromoCommRateBp();
            PromoCommNormalized pc = normalizePromoComm(effMode, effAmt, effRate);
            int oldMode = existing.getPromoCommMode() == null ? 0 : existing.getPromoCommMode();
            int oldAmt = existing.getPromoCommAmount() == null ? 0 : existing.getPromoCommAmount();
            int oldRate = existing.getPromoCommRateBp() == null ? 0 : existing.getPromoCommRateBp();
            if (pc.mode() != oldMode || pc.amount() != oldAmt || pc.rateBp() != oldRate) {
                requireOwnerForPromoComm();
            }
            product.setPromoCommMode(pc.mode());
            product.setPromoCommAmount(pc.amount());
            product.setPromoCommRateBp(pc.rateBp());
        } else {
            product.setPromoCommMode(existing.getPromoCommMode());
            product.setPromoCommAmount(existing.getPromoCommAmount());
            product.setPromoCommRateBp(existing.getPromoCommRateBp());
        }

        // 图片安全校验 + 先校槽位再 attach，防任意外链注入、伪造 /bar/photo/ 与超限孤儿图
        Set<String> allowedExistingPhotos = collectExistingUrls(existing);
        List<Long> cleanPhotoIds = dedupPhotoIds(reqVO.getPhotoIds());
        boolean photoTouched = reqVO.getPicUrls() != null || !cleanPhotoIds.isEmpty() || reqVO.getPicUrl() != null;
        List<String> keptUrls = null;
        if (photoTouched) {
            if (reqVO.getPicUrls() != null) {
                keptUrls = sanitizeInputUrls(reqVO.getPicUrls(), null, allowedExistingPhotos);
            } else if (reqVO.getPicUrl() != null) {
                keptUrls = sanitizeInputUrls(null, reqVO.getPicUrl(), allowedExistingPhotos);
            } else {
                keptUrls = new ArrayList<>(allowedExistingPhotos);
            }
            if (keptUrls.size() + cleanPhotoIds.size() > MAX_PRODUCT_PHOTOS) {
                throw invalidParamException("商品图片最多 6 张");
            }
            List<String> attached = cleanPhotoIds.isEmpty() ? List.of() : attachPhotos(cleanPhotoIds, existing.getId());
            applyFinalUrls(product, keptUrls, attached);
        }
        normalizeSpecs(product);

        // 加载并锁住该商品全部已有 SKU
        List<BarProductSkuDO> existingSkus = skuMapper.selectList(new LambdaQueryWrapperX<BarProductSkuDO>()
                .eq(BarProductSkuDO::getProductId, existing.getId())
                .orderByAsc(BarProductSkuDO::getId)
                .last("FOR UPDATE"));
        Map<Long, BarProductSkuDO> existingSkuById = existingSkus.stream()
                .collect(Collectors.toMap(BarProductSkuDO::getId, x -> x, (a, b) -> a));

        boolean restoreOffSkus = Objects.equals(existing.getStatus(), BarProductDO.STATUS_OFF)
                && Objects.equals(reqVO.getStatus(), BarProductDO.STATUS_ON_SALE);
        boolean offAllSkus = !Objects.equals(existing.getStatus(), BarProductDO.STATUS_OFF)
                && Objects.equals(reqVO.getStatus(), BarProductDO.STATUS_OFF);

        List<BarProductSaveReqVO.SkuSaveVO> normalizedSkus = (reqVO.getSkus() != null && !reqVO.getSkus().isEmpty())
                ? prepareSkusForSave(reqVO, existing.getId(), existingSkuById, restoreOffSkus) : null;
        if (normalizedSkus != null) {
            if (offAllSkus) {
                normalizedSkus.forEach(s -> s.setStatus(BarProductSkuDO.STATUS_OFF));
            }
            BarProductSaveReqVO.SkuSaveVO defSku = normalizedSkus.stream()
                    .filter(s -> Boolean.TRUE.equals(s.getIsDefault())).findFirst().orElse(normalizedSkus.get(0));
            // 兼容老端 `{...get(), price: newPrice}` 只改顶层 price、原样回传单条旧 SKU 的场景
            if (normalizedSkus.size() == 1 && reqVO.getPrice() != null
                    && !Objects.equals(reqVO.getPrice(), existing.getPrice())
                    && Objects.equals(defSku.getPrice(), existing.getPrice())) {
                defSku.setPrice(reqVO.getPrice());
                if (defSku.getMemberPrice() != null && defSku.getMemberPrice() > reqVO.getPrice()) {
                    defSku.setMemberPrice(reqVO.getPrice());
                }
            }
            Integer repPrice = normalizedSkus.stream()
                    .filter(s -> !Objects.equals(s.getStatus(), BarProductSkuDO.STATUS_OFF) && !Boolean.FALSE.equals(s.getSellable()))
                    .map(BarProductSaveReqVO.SkuSaveVO::getPrice).filter(Objects::nonNull)
                    .min(Integer::compareTo).orElse(defSku.getPrice());
            product.setPrice(repPrice);
            if (StrUtil.isBlank(product.getUnitName())) {
                product.setUnitName(StrUtil.isNotBlank(defSku.getUnitName()) ? defSku.getUnitName() : defSku.getName());
            }
        }

        // Carbon P1-2 + Helium P1-4：主表与 SKU 表仅持久化 0(在售)/2(下架)，严禁把前端回传的动态估清态 1 写死进库
        if (Objects.equals(product.getStatus(), BarProductDO.STATUS_SOLD_OUT)) {
            product.setStatus(BarProductDO.STATUS_ON_SALE);
        }
        productMapper.updateById(product);
        if (Boolean.TRUE.equals(reqVO.getClearStorageDays()) || finalSp == BarProductDO.STORAGE_NONE) {
            productMapper.update(null, new LambdaUpdateWrapper<BarProductDO>()
                    .eq(BarProductDO::getId, existing.getId())
                    .set(BarProductDO::getStorageDays, null));
        }
        if (clearIntro) {
            productMapper.update(null, new LambdaUpdateWrapper<BarProductDO>()
                    .eq(BarProductDO::getId, existing.getId())
                    .set(BarProductDO::getIntro, null));
        }
        if (clearMinQty) {
            productMapper.update(null, new LambdaUpdateWrapper<BarProductDO>()
                    .eq(BarProductDO::getId, existing.getId())
                    .set(BarProductDO::getMinQty, null));
        }
        if (isCombo || Boolean.TRUE.equals(reqVO.getClearStockWarnQty()) || Boolean.FALSE.equals(reqVO.getManageStock())) {
            productMapper.update(null, new LambdaUpdateWrapper<BarProductDO>()
                    .eq(BarProductDO::getId, existing.getId())
                    .set(BarProductDO::getStockWarnQty, null));
        }
        boolean effManageOnUpdate = !isCombo && (reqVO.getManageStock() != null
                ? Boolean.TRUE.equals(reqVO.getManageStock())
                : Boolean.TRUE.equals(existing.getManageStock()));
        if (isCombo || !effManageOnUpdate || Boolean.TRUE.equals(reqVO.getClearSupplierId())
                || (reqVO.getSupplierId() != null && reqVO.getSupplierId() <= 0)) {
            productMapper.update(null, new LambdaUpdateWrapper<BarProductDO>()
                    .eq(BarProductDO::getId, existing.getId())
                    .set(BarProductDO::getSupplierId, null));
        }
        if (Boolean.TRUE.equals(reqVO.getClearOutputDeptId())
                || (reqVO.getOutputDeptId() != null && reqVO.getOutputDeptId() <= 0)) {
            productMapper.update(null, new LambdaUpdateWrapper<BarProductDO>()
                    .eq(BarProductDO::getId, existing.getId())
                    .set(BarProductDO::getOutputDeptId, null));
        }
        if (photoTouched && (product.getPicUrls() == null || product.getPicUrls().isEmpty())) {
            productMapper.update(null, new LambdaUpdateWrapper<BarProductDO>()
                    .eq(BarProductDO::getId, existing.getId())
                    .set(BarProductDO::getPicUrl, null)
                    .set(BarProductDO::getPicUrls, null));
        }

        if (normalizedSkus != null) {
            syncSkus(product, normalizedSkus, existingSkus);
        } else {
            syncLegacyDefaultSku(existing.getId(), existingSkus, product.getPrice(), product.getStatus(),
                    (reqVO.getStoragePolicy() != null || reqVO.getCanStore() != null) ? finalSp : null,
                    restoreOffSkus, offAllSkus, reqVO.getUnitName(), isCombo);
        }
        if (isCombo && reqVO.getComboGroups() != null) {
            int effPol = product.getMemberPayPolicy() != null ? product.getMemberPayPolicy()
                    : (existing.getMemberPayPolicy() != null ? existing.getMemberPayPolicy() : BarProductDO.MEMBER_PAY_ALL);
            comboService.saveComboGroupsInTx(existing.getId(), effPol, reqVO.getComboGroups());
        } else if (!isCombo && reqVO.getRecipeGroupIds() != null) {
            recipeService.bindProductGroupsInTx(existing.getId(), reqVO.getRecipeGroupIds());
        }
        if (reqVO.getCommissionMode() != null) {
            BarCommissionRuleDO.Fixed curComm = perfService.currentProductCommissions().get(existing.getId());
            int curMode = curComm == null ? 0 : (curComm.isRateMode() ? BarCommissionRuleDO.Fixed.MODE_RATE : BarCommissionRuleDO.Fixed.MODE_FIXED);
            boolean commDirty = !Objects.equals(reqVO.getCommissionMode(), curMode)
                    || (reqVO.getCommissionMode() == BarCommissionRuleDO.Fixed.MODE_FIXED && (curComm == null || !Objects.equals(reqVO.getCommissionAmount(), curComm.getAmount())))
                    || (reqVO.getCommissionMode() == BarCommissionRuleDO.Fixed.MODE_RATE && (curComm == null || !Objects.equals(reqVO.getCommissionRateBp(), curComm.getRateBp())));
            if (commDirty) {
                perfService.upsertProductCommissions(Map.of(
                        existing.getId(),
                        new BarPerfService.ProductCommSpec(reqVO.getCommissionMode(), reqVO.getCommissionAmount(), reqVO.getCommissionRateBp())
                ));
            }
        }
    }

    /** 1.0.5 Batch 1：精简批量调整（单事务锁行，仅覆盖显式传入的非空字段，绝不跨店或误清未选字段） */
    @Transactional(rollbackFor = Exception.class)
    public int batchUpdateProducts(BarProductBatchReqVO reqVO) {
        List<Long> ids = reqVO.getProductIds().stream().filter(Objects::nonNull).distinct().sorted().toList();
        if (ids.isEmpty()) {
            throw invalidParamException("请先选择要调整的商品");
        }
        if (reqVO.getCategoryId() != null) {
            validateCategoryExists(reqVO.getCategoryId());
        }
        if (reqVO.getStatus() != null && reqVO.getStatus() != BarProductDO.STATUS_ON_SALE && reqVO.getStatus() != BarProductDO.STATUS_OFF) {
            throw invalidParamException("批量状态仅支持改为在售或下架");
        }
        // Helium P1-1：批量改商品提成时先锁 bar_shop_setting 再锁 bar_product，严守全局锁序防 AB-BA 死锁
        if (reqVO.getCommissionMode() != null) {
            shopSettingService.lockShopSettingForUpdate();
        }
        List<BarProductDO> locked = productMapper.selectList(new LambdaQueryWrapperX<BarProductDO>()
                .in(BarProductDO::getId, ids)
                .orderByAsc(BarProductDO::getId)
                .last("FOR UPDATE"));
        if (locked.isEmpty()) {
            return 0;
        }
        List<Long> foundIds = locked.stream().map(BarProductDO::getId).toList();
        List<Long> singleIds = locked.stream()
                .filter(p -> !Objects.equals(p.getProductType(), BarProductDO.TYPE_COMBO))
                .map(BarProductDO::getId).toList();
        LambdaUpdateWrapper<BarProductDO> uw = new LambdaUpdateWrapper<BarProductDO>().in(BarProductDO::getId, foundIds);
        boolean changed = false;
        boolean storageChanged = false;
        if (reqVO.getCategoryId() != null) {
            uw.set(BarProductDO::getCategoryId, reqVO.getCategoryId());
            changed = true;
        }
        if (reqVO.getStatus() != null) {
            uw.set(BarProductDO::getStatus, reqVO.getStatus());
            changed = true;
        }
        if (reqVO.getStationId() != null) {
            uw.set(BarProductDO::getStationId, reqVO.getStationId());
            changed = true;
        }
        if (reqVO.getStoragePolicy() != null || Boolean.TRUE.equals(reqVO.getClearStorageDays()) || reqVO.getStorageDays() != null) {
            storageChanged = true;
        }
        if (reqVO.getAllowSale() != null) {
            uw.set(BarProductDO::getAllowSale, reqVO.getAllowSale());
            changed = true;
        }
        if (reqVO.getAllowQrOrder() != null) {
            uw.set(BarProductDO::getAllowQrOrder, reqVO.getAllowQrOrder());
            changed = true;
        }
        if (reqVO.getCountOrderPerf() != null) {
            uw.set(BarProductDO::getCountOrderPerf, reqVO.getCountOrderPerf());
            changed = true;
        }
        if (reqVO.getCountMktPerf() != null) {
            uw.set(BarProductDO::getCountMktPerf, reqVO.getCountMktPerf());
            uw.set(BarProductDO::getCommissionable, reqVO.getCountMktPerf());
            changed = true;
        }
        if (reqVO.getCountMinSpend() != null) {
            uw.set(BarProductDO::getCountMinSpend, reqVO.getCountMinSpend());
            changed = true;
        }
        if (reqVO.getMemberPayPolicy() != null) {
            uw.set(BarProductDO::getMemberPayPolicy, reqVO.getMemberPayPolicy());
            changed = true;
        }
        boolean hasCommBatch = reqVO.getCommissionMode() != null;
        if (!changed && !storageChanged && !hasCommBatch) {
            throw invalidParamException("请至少选择一项要调整的设置");
        }
        if (changed) {
            productMapper.update(null, uw);
        }
        // 1.0.5 Batch 4B：存酒设置仅作用于单品，绝不破坏店内套餐 canStore=false 不变量
        if (storageChanged && !singleIds.isEmpty()) {
            LambdaUpdateWrapper<BarProductDO> suw = new LambdaUpdateWrapper<BarProductDO>().in(BarProductDO::getId, singleIds);
            if (reqVO.getStoragePolicy() != null) {
                suw.set(BarProductDO::getStoragePolicy, reqVO.getStoragePolicy());
                suw.set(BarProductDO::getCanStore, reqVO.getStoragePolicy() > BarProductDO.STORAGE_NONE);
                if (reqVO.getStoragePolicy() == BarProductDO.STORAGE_NONE) {
                    suw.set(BarProductDO::getStorageDays, null);
                }
            }
            if (Boolean.TRUE.equals(reqVO.getClearStorageDays())) {
                suw.set(BarProductDO::getStorageDays, null);
            } else if (reqVO.getStorageDays() != null && !Integer.valueOf(BarProductDO.STORAGE_NONE).equals(reqVO.getStoragePolicy())) {
                suw.set(BarProductDO::getStorageDays, reqVO.getStorageDays());
            }
            productMapper.update(null, suw);
        }
        if (reqVO.getStatus() != null) {
            // 1.0.10-rc2 P0-3：上下架仅改 bar_product.status，严禁无条件复活曾被单独停用的子规格 SKU；
            // 仅当恢复上架且该商品已无任何在售 SKU 时，才兜底恢复默认 SKU
            if (Objects.equals(reqVO.getStatus(), BarProductDO.STATUS_ON_SALE)) {
                for (Long fid : foundIds) {
                    ensureAtLeastOneActiveSku(fid);
                }
            }
        }
        if (hasCommBatch) {
            Map<Long, BarPerfService.ProductCommSpec> commMap = new LinkedHashMap<>();
            BarPerfService.ProductCommSpec spec = new BarPerfService.ProductCommSpec(
                    reqVO.getCommissionMode(), reqVO.getCommissionAmount(), reqVO.getCommissionRateBp());
            for (Long fid : foundIds) {
                commMap.put(fid, spec);
            }
            perfService.upsertProductCommissions(commMap);
        }
        return foundIds.size();
    }

    /** 1.1.2 #10a-c：促销品批量设置（批量标记促销品、批量绑定促销员、批量设促销提成额与比例；逐行 updateById 保 JacksonTypeHandler 正确写 JSON） */
    @Transactional(rollbackFor = Exception.class)
    public int batchUpdatePromoProducts(BarProductPromoBatchReqVO reqVO) {
        List<Long> ids = reqVO.getProductIds().stream().filter(Objects::nonNull).distinct().sorted().toList();
        if (ids.isEmpty()) {
            throw invalidParamException("请至少选择 1 款商品");
        }
        boolean hasPromoFlag = reqVO.getIsPromoItem() != null;
        boolean hasStaff = reqVO.getPromoStaffIds() != null;
        boolean hasComm = reqVO.getPromoCommMode() != null || reqVO.getPromoCommAmount() != null || reqVO.getPromoCommRateBp() != null;
        if (!hasPromoFlag && !hasStaff && !hasComm) {
            throw invalidParamException("请至少选择一项要批量设置的促销配置");
        }
        if (hasComm) {
            requireOwnerForPromoComm();
        }
        List<Long> cleanStaff = hasStaff ? validatePromoStaffIds(reqVO.getPromoStaffIds()) : null;
        List<BarProductDO> locked = productMapper.selectList(new LambdaQueryWrapperX<BarProductDO>()
                .in(BarProductDO::getId, ids)
                .orderByAsc(BarProductDO::getId)
                .last("FOR UPDATE"));
        if (locked.isEmpty()) {
            return 0;
        }
        for (BarProductDO existing : locked) {
            BarProductDO upd = new BarProductDO();
            upd.setId(existing.getId());
            if (hasPromoFlag) {
                upd.setIsPromoItem(Boolean.TRUE.equals(reqVO.getIsPromoItem()));
            }
            if (hasStaff) {
                upd.setPromoStaffIds(cleanStaff);
            }
            if (hasComm) {
                Integer effMode = reqVO.getPromoCommMode() != null ? reqVO.getPromoCommMode() : existing.getPromoCommMode();
                int modeVal = effMode == null ? 0 : effMode;
                if (reqVO.getPromoCommAmount() != null && reqVO.getPromoCommAmount() > 0 && modeVal != 1 && modeVal != 3) {
                    throw invalidParamException("请同时指定匹配的促销提成方式");
                }
                if (reqVO.getPromoCommRateBp() != null && reqVO.getPromoCommRateBp() > 0 && modeVal != 2 && modeVal != 3) {
                    throw invalidParamException("请同时指定匹配的促销提成方式");
                }
                Integer effAmt = reqVO.getPromoCommAmount() != null ? reqVO.getPromoCommAmount() : existing.getPromoCommAmount();
                Integer effRate = reqVO.getPromoCommRateBp() != null ? reqVO.getPromoCommRateBp() : existing.getPromoCommRateBp();
                PromoCommNormalized pc = normalizePromoComm(effMode, effAmt, effRate);
                upd.setPromoCommMode(pc.mode());
                upd.setPromoCommAmount(pc.amount());
                upd.setPromoCommRateBp(pc.rateBp());
            }
            productMapper.updateById(upd);
        }
        return locked.size();
    }

    private record PromoCommNormalized(int mode, int amount, int rateBp) {}

    /** 1.1.2 Helium P1-1：促销提成额/比例属于薪资提成规则，严控仅店主可改（对齐 BarPerfService.upsertProductCommissions） */
    private void requireOwnerForPromoComm() {
        BarPermService.Perms me = permService.current();
        if (me == null || !me.isOwner() || me.isReadOnly()) {
            throw exception(COMMISSION_OWNER_ONLY);
        }
    }

    private void validateSupplierExists(Long supplierId) {
        if (supplierId == null || supplierId <= 0 || supplierMapper.selectById(supplierId) == null) {
            throw invalidParamException("所选供应商不存在");
        }
    }

    /** 1.1.2 #12d/#13c + Helium P1-1：批量设置商品进价（严格校验写权限 canEditCostPrice、按 id ASC FOR UPDATE 锁行并写操作审计日志） */
    @Transactional(rollbackFor = Exception.class)
    public int batchUpdateProductCosts(BarProductCostBatchReqVO reqVO) {
        if (!canEditCostPrice()) {
            throw exception(PERM_DENIED, "批量设置商品进价");
        }
        if (reqVO == null || reqVO.getItems() == null || reqVO.getItems().isEmpty()) {
            throw invalidParamException("请至少选择 1 款商品");
        }
        Map<Long, Integer> costByPid = new LinkedHashMap<>();
        for (BarProductCostBatchReqVO.CostItemVO it : reqVO.getItems()) {
            if (it == null || it.getProductId() == null || it.getCostPriceFen() == null) {
                throw invalidParamException("商品进价参数不完整");
            }
            if (it.getCostPriceFen() < 0 || it.getCostPriceFen() > 100_000_000) {
                throw invalidParamException("商品进价须在 0~1000000 元之间");
            }
            costByPid.put(it.getProductId(), it.getCostPriceFen());
        }
        List<Long> sortedIds = costByPid.keySet().stream().sorted().toList();
        List<BarProductDO> locked = productMapper.selectList(new LambdaQueryWrapperX<BarProductDO>()
                .in(BarProductDO::getId, sortedIds)
                .orderByAsc(BarProductDO::getId)
                .last("FOR UPDATE"));
        if (locked.isEmpty()) {
            return 0;
        }
        int changedCount = 0;
        for (BarProductDO p : locked) {
            Integer nextCost = costByPid.get(p.getId());
            if (nextCost != null && !Objects.equals(p.getCostPrice(), nextCost)) {
                BarProductDO upd = new BarProductDO();
                upd.setId(p.getId());
                upd.setCostPrice(nextCost);
                productMapper.updateById(upd);
                changedCount++;
            }
        }
        if (changedCount > 0) {
            opLogService.record(cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffOpLogDO.ACT_STOCK,
                    null, "批量设置商品进价 " + changedCount + " 款");
        }
        return locked.size();
    }

    private PromoCommNormalized normalizePromoComm(Integer rawMode, Integer rawAmt, Integer rawRateBp) {
        int mode = rawMode == null ? 0 : rawMode;
        if (mode < 0 || mode > 3) {
            throw invalidParamException("促销提成方式无效");
        }
        int amt = rawAmt == null ? 0 : rawAmt;
        int rate = rawRateBp == null ? 0 : rawRateBp;
        if (amt < 0 || amt > 1_000_000) {
            throw invalidParamException("促销固定提成须在 0~10000 元之间");
        }
        if (rate < 0 || rate > 5000) {
            throw invalidParamException("促销提成比例须在 0%~50% 之间");
        }
        if (mode == 0) {
            return new PromoCommNormalized(0, 0, 0);
        }
        if (mode == 1) {
            return new PromoCommNormalized(1, amt, 0);
        }
        if (mode == 2) {
            return new PromoCommNormalized(2, 0, rate);
        }
        return new PromoCommNormalized(3, amt, rate);
    }

    private List<Long> validatePromoStaffIds(List<Long> rawIds) {
        if (rawIds == null || rawIds.isEmpty()) {
            return List.of();
        }
        List<Long> clean = rawIds.stream().filter(Objects::nonNull).distinct().toList();
        if (clean.isEmpty()) {
            return List.of();
        }
        Set<Long> tenantUserIds = staffService.getUserList().stream()
                .map(cn.iocoder.yudao.module.system.dal.dataobject.user.AdminUserDO::getId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        for (Long uid : clean) {
            if (!tenantUserIds.contains(uid)) {
                throw exception(ORDER_STAFF_INVALID);
            }
        }
        return clean;
    }

    /** 改状态：在售、沽清、下架都能改（Carbon P1-2 / Helium P1-4：估清态统一走 bar_sku_soldout 保证次日 06:00 自动复原） */
    @Transactional(rollbackFor = Exception.class)
    public void updateProductStatus(Long id, Integer status) {
        if (Objects.equals(status, BarProductDO.STATUS_SOLD_OUT)) {
            soldoutService.setProductManualSoldout(id, true);
            return;
        }
        BarProductDO existing = id == null ? null : productMapper.selectOne(
                new LambdaQueryWrapperX<BarProductDO>().eq(BarProductDO::getId, id).last("FOR UPDATE"));
        if (existing == null) {
            throw exception(PRODUCT_NOT_EXISTS);
        }
        int dbStatus = Objects.equals(status, BarProductDO.STATUS_OFF) ? BarProductDO.STATUS_OFF : BarProductDO.STATUS_ON_SALE;
        BarProductDO update = new BarProductDO();
        update.setId(id);
        update.setStatus(dbStatus);
        productMapper.updateById(update);
        if (dbStatus == BarProductDO.STATUS_ON_SALE) {
            // 1.0.10-rc2 P0-3：仅当该商品无任何在售 SKU 时兜底启用默认 SKU，绝不复活历史停用低价规格
            ensureAtLeastOneActiveSku(id);
            soldoutService.setProductManualSoldout(id, false);
        }
    }

    private void ensureAtLeastOneActiveSku(Long productId) {
        if (productId == null) return;
        List<BarProductSkuDO> skus = skuMapper.selectList(new LambdaQueryWrapperX<BarProductSkuDO>()
                .eq(BarProductSkuDO::getProductId, productId)
                .orderByDesc(BarProductSkuDO::getIsDefault)
                .orderByAsc(BarProductSkuDO::getSort)
                .orderByAsc(BarProductSkuDO::getId));
        if (skus.isEmpty()) return;
        boolean hasActive = skus.stream().anyMatch(s -> !Objects.equals(s.getStatus(), BarProductSkuDO.STATUS_OFF));
        if (!hasActive) {
            skuMapper.update(null, new LambdaUpdateWrapper<BarProductSkuDO>()
                    .eq(BarProductSkuDO::getId, skus.get(0).getId())
                    .set(BarProductSkuDO::getStatus, BarProductSkuDO.STATUS_ON_SALE));
        }
    }

    /** 6.2 置顶到客人酒单、取消置顶（老板看板"一键置顶"）。下架的不行 */
    public void setFeatured(Long id, boolean featured) {
        BarProductDO product = id == null ? null : productMapper.selectById(id);
        if (product == null) {
            throw exception(PRODUCT_NOT_EXISTS);
        }
        if (Objects.equals(product.getStatus(), BarProductDO.STATUS_OFF)) {
            throw exception(PRODUCT_OFF_SHELF);
        }
        BarProductDO update = new BarProductDO();
        update.setId(id);
        update.setFeatured(featured);
        productMapper.updateById(update);
    }

    /** 1.0.5 Batch 2：统一委托 BarSoldoutService 写当日手动估清（跨 06:00 自动复原），保底锁序 bar_product -> bar_sku_soldout */
    public void setSoldOut(Long id, boolean soldOut) {
        soldoutService.setProductManualSoldout(id, soldOut);
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteProduct(Long id) {
        if (!shopSettingService.allowDeleteProduct()) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("门店参数已关闭「允许删除商品档案」");
        }
        // Helium P2-8：先锁 bar_product 再操作 bar_product_sku / bar_sku_soldout，严守全局锁序防 AB-BA 死锁
        BarProductDO product = id == null ? null : productMapper.selectOne(
                new LambdaQueryWrapperX<BarProductDO>().eq(BarProductDO::getId, id).last("FOR UPDATE"));
        if (product == null) {
            throw exception(PRODUCT_NOT_EXISTS);
        }
        List<String> sets = grouponService.setsUsing(product.getId()).stream()
                .map(BarGrouponDO::getName).distinct().toList();
        if (!sets.isEmpty()) {
            throw exception(GROUPON_PRODUCT_IN_USE, product.getName(), String.join("」「", sets));
        }
        List<String> usingCombos = comboService.combosUsing(product.getId()).stream()
                .map(BarProductDO::getName).distinct().toList();
        if (!usingCombos.isEmpty()) {
            throw exception(GROUPON_PRODUCT_IN_USE, product.getName(), String.join("」「", usingCombos));
        }
        if (Objects.equals(product.getProductType(), BarProductDO.TYPE_COMBO)) {
            comboService.deleteByComboProductId(id);
        }
        soldoutService.deleteByProductId(id);
        recipeService.deleteRelByProductId(id);
        skuMapper.update(null, new LambdaUpdateWrapper<BarProductSkuDO>()
                .eq(BarProductSkuDO::getProductId, id)
                .set(BarProductSkuDO::getBarcode, null));
        skuMapper.delete(new LambdaQueryWrapperX<BarProductSkuDO>().eq(BarProductSkuDO::getProductId, id));
        productMapper.deleteById(id);
    }

    public BarProductDO getProduct(Long id) {
        return productMapper.selectById(id);
    }

    public BarProductRespVO getProductResp(Long id) {
        BarProductDO p = productMapper.selectById(id);
        if (p == null) {
            return null;
        }
        return toRespList(List.of(p)).get(0);
    }

    public PageResult<BarProductDO> getProductPage(BarProductPageReqVO reqVO) {
        return productMapper.selectPage(reqVO, new LambdaQueryWrapperX<BarProductDO>()
                .eqIfPresent(BarProductDO::getCategoryId, reqVO.getCategoryId())
                .eqIfPresent(BarProductDO::getProductType, reqVO.getProductType())
                .eqIfPresent(BarProductDO::getStatus, reqVO.getStatus())
                .likeIfPresent(BarProductDO::getName, reqVO.getName())
                .orderByAsc(BarProductDO::getSort).orderByAsc(BarProductDO::getId));
    }

    public PageResult<BarProductRespVO> getProductPageResp(BarProductPageReqVO reqVO) {
        if (reqVO.getStatus() == null) {
            PageResult<BarProductDO> page = getProductPage(reqVO);
            return new PageResult<>(toRespList(page.getList()), page.getTotal());
        }
        // 按状态筛选时须结合 bar_sku_soldout 当日实时估清与时段品动态状态过滤（保 06:00 自动复原与老接口 ?status=1 100% 准确）
        List<BarProductDO> all = productMapper.selectList(new LambdaQueryWrapperX<BarProductDO>()
                .eqIfPresent(BarProductDO::getCategoryId, reqVO.getCategoryId())
                .eqIfPresent(BarProductDO::getProductType, reqVO.getProductType())
                .likeIfPresent(BarProductDO::getName, reqVO.getName())
                .orderByAsc(BarProductDO::getSort).orderByAsc(BarProductDO::getId));
        List<BarProductRespVO> enriched = toRespList(all).stream()
                .filter(v -> Objects.equals(v.getStatus(), reqVO.getStatus()))
                .toList();
        int pageNo = reqVO.getPageNo() == null || reqVO.getPageNo() < 1 ? 1 : reqVO.getPageNo();
        Integer rawSize = reqVO.getPageSize();
        if (Integer.valueOf(cn.iocoder.yudao.framework.common.pojo.PageParam.PAGE_SIZE_NONE).equals(rawSize)) {
            return new PageResult<>(enriched, (long) enriched.size());
        }
        int pageSize = rawSize == null || rawSize < 1 ? 10 : rawSize;
        long fromL = Math.min((long) (pageNo - 1) * pageSize, enriched.size());
        long toL = Math.min(fromL + pageSize, enriched.size());
        return new PageResult<>(enriched.subList((int) fromL, (int) toL), (long) enriched.size());
    }

    /** 批量按商品 ID 查全部 SKU（单次 IN 查询，0 N+1） */
    public Map<Long, List<BarProductSkuDO>> listSkusByProductIds(Collection<Long> productIds) {
        if (productIds == null || productIds.isEmpty()) {
            return Map.of();
        }
        List<BarProductSkuDO> all = skuMapper.selectList(new LambdaQueryWrapperX<BarProductSkuDO>()
                .in(BarProductSkuDO::getProductId, productIds)
                .orderByDesc(BarProductSkuDO::getIsDefault)
                .orderByAsc(BarProductSkuDO::getSort)
                .orderByAsc(BarProductSkuDO::getId));
        return all.stream().collect(Collectors.groupingBy(BarProductSkuDO::getProductId, LinkedHashMap::new, Collectors.toList()));
    }

    private List<BarProductRespVO> toRespList(List<BarProductDO> list) {
        if (list == null || list.isEmpty()) {
            return List.of();
        }
        Map<Long, BarProductDO> prodMap = list.stream().collect(Collectors.toMap(BarProductDO::getId, p -> p, (a, b) -> a));
        Map<Long, List<BarProductSkuDO>> skuMap = listSkusByProductIds(prodMap.keySet());
        List<BarProductSkuDO> allSkus = skuMap.values().stream().flatMap(List::stream).toList();
        Map<Long, BarSoldoutService.EffectiveState> soldMap = soldoutService.effectiveMap(allSkus, prodMap);
        Map<Long, List<BarRecipeService.RecipeGroupVO>> recipeMap = recipeService.mapGroupsByProductIds(prodMap.keySet());
        Map<Long, BarComboService.ComboMeta> comboMap = comboService.hydrateCombos(list);
        Map<Long, BarCommissionRuleDO.Fixed> commMap = perfService.currentProductCommissions();
        Set<Long> supIds = list.stream().map(BarProductDO::getSupplierId).filter(id -> id != null && id > 0).collect(Collectors.toSet());
        Map<Long, String> supNames = supIds.isEmpty() ? Map.of()
                : supplierMapper.selectBatchIds(supIds).stream()
                .collect(Collectors.toMap(BarStockSupplierDO::getId, BarStockSupplierDO::getName, (a, b) -> a));
        Set<Long> outDeptIds = list.stream().map(BarProductDO::getOutputDeptId).filter(id -> id != null && id > 0).collect(Collectors.toSet());
        Map<Long, String> outDeptNames = outDeptIds.isEmpty() ? Map.of()
                : outputDeptMapper.selectBatchIds(outDeptIds).stream()
                .collect(Collectors.toMap(BarOutputDeptDO::getId, BarOutputDeptDO::getName, (a, b) -> a));
        boolean seeCost = canSeeCostPrice();
        List<BarProductRespVO> out = new ArrayList<>(list.size());
        for (BarProductDO p : list) {
            BarProductRespVO vo = BeanUtils.toBean(p, BarProductRespVO.class);
            if (!seeCost) {
                vo.setCostPrice(null);
            }
            vo.setSupplierId(p.getSupplierId());
            vo.setSupplierName(p.getSupplierId() == null ? null : supNames.get(p.getSupplierId()));
            vo.setOutputDeptId(p.getOutputDeptId());
            vo.setOutputDeptName(p.getOutputDeptId() == null ? null : outDeptNames.get(p.getOutputDeptId()));
            if (vo.getProductType() == null) vo.setProductType(BarProductDO.TYPE_SINGLE);
            if (vo.getStationId() == null) vo.setStationId(BarProductDO.STATION_BAR);
            if (vo.getStoragePolicy() == null) vo.setStoragePolicy(Boolean.TRUE.equals(p.getCanStore()) ? BarProductDO.STORAGE_WHOLE_ONLY : BarProductDO.STORAGE_NONE);
            if (vo.getCountOrderPerf() == null) vo.setCountOrderPerf(true);
            if (vo.getCountMktPerf() == null) vo.setCountMktPerf(!Boolean.FALSE.equals(p.getCommissionable()));
            if (vo.getCountMinSpend() == null) vo.setCountMinSpend(true);
            if (vo.getTrackInventory() == null) vo.setTrackInventory(true);
            if (vo.getAllowSale() == null) vo.setAllowSale(true);
            vo.setAllowQrOrder(vo.getAllowQrOrder() != null ? vo.getAllowQrOrder() : true);
            vo.setIsPromoItem(Boolean.TRUE.equals(p.getIsPromoItem()));
            vo.setPromoStaffIds(p.getPromoStaffIds() != null ? p.getPromoStaffIds() : List.of());
            vo.setPromoCommMode(p.getPromoCommMode() != null ? p.getPromoCommMode() : 0);
            vo.setPromoCommAmount(p.getPromoCommAmount() != null ? p.getPromoCommAmount() : 0);
            vo.setPromoCommRateBp(p.getPromoCommRateBp() != null ? p.getPromoCommRateBp() : 0);
            List<BarRecipeService.RecipeGroupVO> rGroups = recipeMap.getOrDefault(p.getId(), List.of());
            vo.setRecipeGroups(rGroups);
            vo.setRecipeGroupIds(rGroups.stream().map(BarRecipeService.RecipeGroupVO::getId).toList());
            if (Objects.equals(vo.getProductType(), BarProductDO.TYPE_COMBO)) {
                BarComboService.ComboMeta cm = comboMap.get(p.getId());
                if (cm != null) {
                    vo.setComboGroups(cm.getGroups());
                    vo.setComboWarnings(cm.getWarnings());
                    vo.setComboAvailable(cm.isAvailable());
                    vo.setComboDefaultSoldOut(cm.isDefaultSoldOut());
                    vo.setComboUnavailableReason(cm.getUnavailableReason());
                } else {
                    vo.setComboGroups(List.of());
                    vo.setComboWarnings(List.of());
                    vo.setComboAvailable(false);
                    vo.setComboDefaultSoldOut(false);
                    vo.setComboUnavailableReason("套餐尚未配置商品明细");
                }
            }
            if (vo.getMemberPayPolicy() == null) vo.setMemberPayPolicy(BarProductDO.MEMBER_PAY_ALL);
            BarCommissionRuleDO.Fixed prodComm = commMap.get(p.getId());
            if (prodComm == null) {
                vo.setCommissionMode(0);
                vo.setCommissionAmount(null);
                vo.setCommissionRateBp(null);
            } else if (prodComm.isRateMode()) {
                vo.setCommissionMode(BarCommissionRuleDO.Fixed.MODE_RATE);
                vo.setCommissionAmount(null);
                vo.setCommissionRateBp(prodComm.getRateBp());
            } else {
                vo.setCommissionMode(BarCommissionRuleDO.Fixed.MODE_FIXED);
                vo.setCommissionAmount(prodComm.getAmount());
                vo.setCommissionRateBp(null);
            }
            List<BarProductSkuDO> rows = skuMap.getOrDefault(p.getId(), List.of());
            if (rows.isEmpty()) {
                BarProductRespVO.SkuRespVO fallback = new BarProductRespVO.SkuRespVO();
                fallback.setProductId(p.getId());
                fallback.setName(StrUtil.isNotBlank(p.getUnitName()) ? p.getUnitName() : "份");
                fallback.setUnitName(fallback.getName());
                fallback.setPrice(p.getPrice() == null ? 0 : p.getPrice());
                fallback.setIsWholeBottle(vo.getStoragePolicy() == BarProductDO.STORAGE_WHOLE_ONLY);
                fallback.setIsDefault(true);
                fallback.setSellable(true);
                fallback.setUnitRatio(1);
                fallback.setStatus(p.getStatus() == null ? 0 : p.getStatus());
                fallback.setSort(0);
                boolean legSold = Objects.equals(p.getStatus(), BarProductDO.STATUS_SOLD_OUT);
                fallback.setSoldOutMode(legSold ? BarSkuSoldoutDO.MODE_MANUAL : BarSkuSoldoutDO.MODE_NORMAL);
                fallback.setWindowMode(BarSkuSoldoutDO.WINDOW_OFF);
                fallback.setWindows(List.of());
                fallback.setEffectiveSoldOut(legSold);
                fallback.setSoldOutReason(legSold ? BarSoldoutService.REASON_MANUAL : null);
                vo.setSkus(List.of(fallback));
                vo.setSoldOutMode(fallback.getSoldOutMode());
                vo.setSoldOutReason(fallback.getSoldOutReason());
            } else {
                List<BarProductRespVO.SkuRespVO> skuVos = new ArrayList<>(rows.size());
                for (BarProductSkuDO r : rows) {
                    BarProductRespVO.SkuRespVO sv = BeanUtils.toBean(r, BarProductRespVO.SkuRespVO.class);
                    BarSoldoutService.EffectiveState st = soldMap.getOrDefault(r.getId(), BarSoldoutService.EffectiveState.NORMAL);
                    sv.setSoldOutMode(st.getMode());
                    sv.setRemainQty(st.getRemainQty());
                    sv.setInitQty(st.getInitQty());
                    sv.setWindowMode(st.getWindowMode());
                    sv.setWindows(st.getWindows());
                    sv.setWindowText(st.getWindowText());
                    sv.setEffectiveSoldOut(st.isSoldOut());
                    sv.setSoldOutReason(st.getReason());
                    if (!Objects.equals(sv.getStatus(), BarProductSkuDO.STATUS_OFF)) {
                        sv.setStatus(st.isSoldOut() ? BarProductSkuDO.STATUS_SOLD_OUT : BarProductSkuDO.STATUS_ON_SALE);
                    }
                    skuVos.add(sv);
                }
                vo.setSkus(skuVos);
                if (!Objects.equals(p.getStatus(), BarProductDO.STATUS_OFF)) {
                    List<BarProductRespVO.SkuRespVO> activeSkus = skuVos.stream()
                            .filter(s -> !Objects.equals(s.getStatus(), BarProductSkuDO.STATUS_OFF)).toList();
                    if (!activeSkus.isEmpty()) {
                        // 1.0.9 P1-5：整品估清态与代表角标优先基于可售规格（sellable!=false），对齐 BarGuestService.menu；仅当全无 sellable 规格时回退 activeSkus
                        List<BarProductRespVO.SkuRespVO> sellableSkus = activeSkus.stream()
                                .filter(s -> !Boolean.FALSE.equals(s.getSellable())).toList();
                        List<BarProductRespVO.SkuRespVO> evalSkus = sellableSkus.isEmpty() ? activeSkus : sellableSkus;
                        boolean allSold = evalSkus.stream().allMatch(s -> Boolean.TRUE.equals(s.getEffectiveSoldOut()));
                        vo.setStatus(allSold ? BarProductDO.STATUS_SOLD_OUT : BarProductDO.STATUS_ON_SALE);
                        // Carbon P0-1 / Helium P1-3：未全部估清时优先从当前可售 SKU 取代表，杜绝可售商品顶栏打出「剩0」
                        BarProductRespVO.SkuRespVO rep = allSold
                                ? evalSkus.stream().filter(s -> Boolean.TRUE.equals(s.getIsDefault())).findFirst().orElse(evalSkus.get(0))
                                : evalSkus.stream().filter(s -> !Boolean.TRUE.equals(s.getEffectiveSoldOut())).findFirst().orElse(evalSkus.get(0));
                        vo.setSoldOutMode(rep.getSoldOutMode());
                        vo.setRemainQty(rep.getRemainQty());
                        vo.setSoldOutReason(allSold ? rep.getSoldOutReason() : null);
                        vo.setWindowText(rep.getWindowText());
                    }
                }
            }
            out.add(vo);
        }
        return out;
    }

    // ========== 内部校验与同步工具 ==========

    private static int resolveStoragePolicyOnCreate(BarProductSaveReqVO reqVO) {
        if (reqVO.getStoragePolicy() != null) {
            return reqVO.getStoragePolicy();
        }
        return Boolean.TRUE.equals(reqVO.getCanStore()) ? BarProductDO.STORAGE_WHOLE_ONLY : BarProductDO.STORAGE_NONE;
    }

    private static boolean resolveMktPerfOnCreate(BarProductSaveReqVO reqVO) {
        if (reqVO.getCountMktPerf() != null) {
            return reqVO.getCountMktPerf();
        }
        return !Boolean.FALSE.equals(reqVO.getCommissionable());
    }

    private static List<Long> dedupPhotoIds(List<Long> photoIds) {
        if (photoIds == null || photoIds.isEmpty()) {
            return List.of();
        }
        return photoIds.stream().filter(Objects::nonNull).distinct().toList();
    }

    private static Set<String> collectExistingUrls(BarProductDO existing) {
        Set<String> out = new LinkedHashSet<>();
        if (existing.getPicUrls() != null) {
            for (String u : existing.getPicUrls()) {
                if (StrUtil.isNotBlank(u)) out.add(u.trim());
            }
        }
        if (StrUtil.isNotBlank(existing.getPicUrl())) {
            out.add(existing.getPicUrl().trim());
        }
        return out;
    }

    /** Carbon P1-4：严禁 javascript:/data:/http:// 注入，严禁手工塞入非本商品挂靠的 /bar/photo/ 地址 */
    private static List<String> sanitizeInputUrls(List<String> inputUrls, String fallbackUrl, Set<String> allowedExistingPhotos) {
        List<String> raw = new ArrayList<>();
        if (inputUrls != null) {
            raw.addAll(inputUrls);
        } else if (StrUtil.isNotBlank(fallbackUrl)) {
            raw.add(fallbackUrl);
        }
        List<String> out = new ArrayList<>();
        for (String u : raw) {
            String clean = StrUtil.trimToNull(u);
            if (clean == null) continue;
            String low = clean.toLowerCase(Locale.ROOT);
            if (low.startsWith("/bar/photo/")) {
                if (!allowedExistingPhotos.contains(clean)) {
                    throw invalidParamException("图片地址无效，请重新上传");
                }
            } else if (!(low.startsWith("https://") || ((low.startsWith("/static/") || low.startsWith("/demo/")) && !low.contains("..")))) {
                throw invalidParamException("图片地址仅支持本站上传或 HTTPS 链接");
            }
            if (!out.contains(clean)) {
                out.add(clean);
            }
        }
        return out;
    }

    private List<String> attachPhotos(List<Long> photoIds, Long productId) {
        List<String> urls = new ArrayList<>();
        for (Long pid : photoIds) {
            urls.add(photoService.attach(pid, BarPhotoDO.BIZ_PRODUCT, productId));
        }
        return urls;
    }

    private static void applyFinalUrls(BarProductDO product, List<String> keptUrls, List<String> newlyAttached) {
        List<String> merged = new ArrayList<>();
        if (keptUrls != null) {
            for (String u : keptUrls) {
                if (StrUtil.isNotBlank(u) && !merged.contains(u)) merged.add(u);
            }
        }
        if (newlyAttached != null) {
            for (String u : newlyAttached) {
                if (StrUtil.isNotBlank(u) && !merged.contains(u)) merged.add(u);
            }
        }
        if (merged.size() > MAX_PRODUCT_PHOTOS) {
            merged = new ArrayList<>(merged.subList(0, MAX_PRODUCT_PHOTOS));
        }
        product.setPicUrls(merged.isEmpty() ? null : merged);
        product.setPicUrl(merged.isEmpty() ? null : merged.get(0));
    }

    private List<BarProductSaveReqVO.SkuSaveVO> prepareSkusForSave(
            BarProductSaveReqVO reqVO, Long productId, Map<Long, BarProductSkuDO> existingById, boolean restoreOffSkus) {
        List<BarProductSaveReqVO.SkuSaveVO> raw = reqVO.getSkus();
        if (raw == null || raw.isEmpty()) {
            BarProductSaveReqVO.SkuSaveVO def = new BarProductSaveReqVO.SkuSaveVO();
            String fallbackUnit = Integer.valueOf(BarProductDO.TYPE_COMBO).equals(reqVO.getProductType()) ? "套" : "份";
            String uName = StrUtil.isNotBlank(reqVO.getUnitName()) ? reqVO.getUnitName().trim() : fallbackUnit;
            def.setName(uName);
            def.setUnitName(uName);
            def.setPrice(reqVO.getPrice() == null ? 0 : reqVO.getPrice());
            def.setIsWholeBottle(resolveStoragePolicyOnCreate(reqVO) == BarProductDO.STORAGE_WHOLE_ONLY);
            def.setIsDefault(true);
            def.setSellable(true);
            def.setUnitRatio(1);
            def.setStatus(reqVO.getStatus() == null ? 0 : reqVO.getStatus());
            def.setSort(0);
            return List.of(def);
        }
        List<BarProductSaveReqVO.SkuSaveVO> out = new ArrayList<>(raw.size());
        Set<String> names = new HashSet<>();
        Set<String> barcodes = new HashSet<>();
        Set<Long> seenIds = new HashSet<>();
        int defIdx = -1;
        for (int i = 0; i < raw.size(); i++) {
            BarProductSaveReqVO.SkuSaveVO s = raw.get(i);
            String nm = StrUtil.trim(s.getName());
            if (StrUtil.isBlank(nm)) {
                throw exception(PRODUCT_SKU_INVALID, "规格名称不能为空");
            }
            if (!names.add(nm)) {
                throw exception(PRODUCT_SKU_INVALID, "规格「" + nm + "」重复");
            }
            if (s.getId() != null) {
                if (!seenIds.add(s.getId())) {
                    throw exception(PRODUCT_SKU_INVALID, "重复的规格编号");
                }
                if (productId == null || !existingById.containsKey(s.getId())) {
                    throw exception(PRODUCT_SKU_INVALID, "规格编号不属于当前商品");
                }
            }
            int price = s.getPrice() == null ? 0 : s.getPrice();
            if (price < 0 || price > 10_000_000) {
                throw exception(PRODUCT_SKU_INVALID, "售价须在 0~100000 元之间");
            }
            Integer mp = s.getMemberPrice();
            if (mp != null && (mp < 0 || mp > price)) {
                throw exception(PRODUCT_SKU_INVALID, "规格「" + nm + "」会员价不能高于售价");
            }
            String bc = StrUtil.trimToNull(s.getBarcode());
            if (bc != null) {
                if (!barcodes.add(bc)) {
                    throw exception(PRODUCT_BARCODE_DUPLICATE, bc);
                }
                List<BarProductSkuDO> dup = skuMapper.selectList(new LambdaQueryWrapperX<BarProductSkuDO>()
                        .eq(BarProductSkuDO::getBarcode, bc));
                for (BarProductSkuDO d : dup) {
                    if (productId == null || !Objects.equals(d.getProductId(), productId)) {
                        throw exception(PRODUCT_BARCODE_DUPLICATE, bc);
                    }
                }
            }
            if (Boolean.TRUE.equals(s.getIsDefault()) && defIdx < 0) {
                defIdx = i;
            }
            BarProductSkuDO oldSku = s.getId() != null ? existingById.get(s.getId()) : null;
            int resolvedStatus;
            if (restoreOffSkus) {
                int baseSt = s.getStatus() != null ? s.getStatus() : (oldSku != null && oldSku.getStatus() != null ? oldSku.getStatus() : 0);
                resolvedStatus = baseSt == BarProductSkuDO.STATUS_OFF ? BarProductSkuDO.STATUS_ON_SALE : baseSt;
            } else if (s.getStatus() != null) {
                resolvedStatus = s.getStatus();
            } else if (oldSku != null && oldSku.getStatus() != null) {
                resolvedStatus = oldSku.getStatus();
            } else {
                resolvedStatus = reqVO.getStatus() != null ? reqVO.getStatus() : 0;
            }
            // Carbon P1-2 / Helium P1-4：SKU 表持久化状态只保留 0(在售) 或 2(下架)，估清态统一由 bar_sku_soldout 承载
            if (resolvedStatus == BarProductSkuDO.STATUS_SOLD_OUT) {
                resolvedStatus = BarProductSkuDO.STATUS_ON_SALE;
            }
            Integer ratio = s.getUnitRatio();
            if (ratio == null) {
                ratio = (oldSku != null && oldSku.getUnitRatio() != null && oldSku.getUnitRatio() >= 1) ? oldSku.getUnitRatio() : 1;
            } else if (ratio < 1 || ratio > 9999) {
                throw exception(PRODUCT_SKU_INVALID, "规格「" + nm + "」换算数量须为 1~9999 的正整数");
            }
            Boolean sellableVal = s.getSellable() != null
                    ? Boolean.TRUE.equals(s.getSellable())
                    : (oldSku == null || oldSku.getSellable() == null || Boolean.TRUE.equals(oldSku.getSellable()));
            BarProductSaveReqVO.SkuSaveVO copy = new BarProductSaveReqVO.SkuSaveVO();
            copy.setId(s.getId());
            copy.setName(nm);
            copy.setUnitName(StrUtil.isNotBlank(s.getUnitName()) ? s.getUnitName().trim() : nm);
            copy.setPrice(price);
            copy.setMemberPrice(mp);
            copy.setBarcode(bc);
            copy.setIsWholeBottle(Boolean.TRUE.equals(s.getIsWholeBottle()));
            copy.setIsDefault(false);
            copy.setSellable(sellableVal);
            copy.setUnitRatio(ratio);
            copy.setStatus(resolvedStatus);
            copy.setSort(s.getSort() != null ? s.getSort() : i);
            out.add(copy);
        }
        if (defIdx < 0) {
            defIdx = 0;
        }
        // 1.0.9 #3（1A）：默认单位自身换算比恒为 1；其他非默认新增规格保持可售
        out.get(defIdx).setIsDefault(true);
        out.get(defIdx).setUnitRatio(1);
        for (int i = 0; i < out.size(); i++) {
            if (i != defIdx) {
                out.get(i).setSellable(true);
            }
        }
        return out;
    }

    private void syncSkus(BarProductDO product, List<BarProductSaveReqVO.SkuSaveVO> skus, List<BarProductSkuDO> existing) {
        // 1.0.9 #5 + P2-1：多规格或单规格商品保存时，对未带 id 的规格逐项按无冲突同名匹配继承原 SKU ID，避免误删被套餐引用的规格
        Set<Long> claimedIds = skus.stream().map(BarProductSaveReqVO.SkuSaveVO::getId)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        Map<String, List<BarProductSkuDO>> existingByName = new HashMap<>();
        for (BarProductSkuDO ex : existing) {
            if (!claimedIds.contains(ex.getId()) && StrUtil.isNotBlank(ex.getName())) {
                existingByName.computeIfAbsent(ex.getName(), k -> new ArrayList<>()).add(ex);
            }
        }
        Map<String, Long> newNullNameCount = new HashMap<>();
        for (BarProductSaveReqVO.SkuSaveVO s : skus) {
            if (s.getId() == null && StrUtil.isNotBlank(s.getName())) {
                newNullNameCount.merge(s.getName(), 1L, Long::sum);
            }
        }
        for (BarProductSaveReqVO.SkuSaveVO s : skus) {
            if (s.getId() == null && StrUtil.isNotBlank(s.getName())
                    && Long.valueOf(1L).equals(newNullNameCount.get(s.getName()))) {
                List<BarProductSkuDO> cands = existingByName.get(s.getName());
                if (cands != null && cands.size() == 1) {
                    s.setId(cands.get(0).getId());
                }
            }
        }
        Map<Long, BarProductSkuDO> byId = existing.stream()
                .collect(Collectors.toMap(BarProductSkuDO::getId, x -> x, (a, b) -> a));
        Set<Long> keepIds = skus.stream().map(BarProductSaveReqVO.SkuSaveVO::getId)
                .filter(Objects::nonNull).filter(byId::containsKey).collect(Collectors.toSet());
        // Helium P2-7：先清理待删 SKU 的 barcode 再执行新增/更新，防止同商品删旧建新复用同一条码撞唯一键
        List<Long> dropIds = existing.stream().map(BarProductSkuDO::getId)
                .filter(id -> !keepIds.contains(id)).toList();
        if (!dropIds.isEmpty()) {
            List<String> usingCombos = comboService.combosUsingSkus(dropIds).stream()
                    .map(BarProductDO::getName).distinct().toList();
            if (!usingCombos.isEmpty()) {
                throw exception(GROUPON_PRODUCT_IN_USE, product.getName(), String.join("」「", usingCombos));
            }
            soldoutService.deleteBySkuIds(dropIds);
            skuMapper.update(null, new LambdaUpdateWrapper<BarProductSkuDO>()
                    .in(BarProductSkuDO::getId, dropIds)
                    .set(BarProductSkuDO::getBarcode, null));
            skuMapper.deleteBatchIds(dropIds);
        }
        // 同商品内互换条码时先清冲突旧码再写新码，杜绝唯一索引瞬间碰撞
        List<Long> keepList = new ArrayList<>(keepIds);
        if (keepList.size() > 1 && skus.stream().anyMatch(s -> StrUtil.isNotBlank(s.getBarcode()))) {
            skuMapper.update(null, new LambdaUpdateWrapper<BarProductSkuDO>()
                    .in(BarProductSkuDO::getId, keepList)
                    .set(BarProductSkuDO::getBarcode, null));
        }
        try {
            for (BarProductSaveReqVO.SkuSaveVO s : skus) {
                BarProductSkuDO old = (s.getId() != null) ? byId.get(s.getId()) : null;
                if (old != null) {
                    skuMapper.update(null, new LambdaUpdateWrapper<BarProductSkuDO>()
                            .eq(BarProductSkuDO::getId, old.getId())
                            .set(BarProductSkuDO::getName, s.getName())
                            .set(BarProductSkuDO::getUnitName, s.getUnitName())
                            .set(BarProductSkuDO::getPrice, s.getPrice())
                            .set(BarProductSkuDO::getMemberPrice, s.getMemberPrice())
                            .set(BarProductSkuDO::getBarcode, s.getBarcode())
                            .set(BarProductSkuDO::getIsWholeBottle, Boolean.TRUE.equals(s.getIsWholeBottle()))
                            .set(BarProductSkuDO::getIsDefault, Boolean.TRUE.equals(s.getIsDefault()))
                            .set(BarProductSkuDO::getSellable, s.getSellable() == null || Boolean.TRUE.equals(s.getSellable()))
                            .set(BarProductSkuDO::getUnitRatio, s.getUnitRatio() != null && s.getUnitRatio() >= 1 ? s.getUnitRatio() : 1)
                            .set(BarProductSkuDO::getStatus, s.getStatus())
                            .set(BarProductSkuDO::getSort, s.getSort()));
                } else {
                    BarProductSkuDO row = new BarProductSkuDO();
                    row.setProductId(product.getId());
                    row.setName(s.getName());
                    row.setUnitName(s.getUnitName());
                    row.setPrice(s.getPrice());
                    row.setMemberPrice(s.getMemberPrice());
                    row.setBarcode(s.getBarcode());
                    row.setIsWholeBottle(Boolean.TRUE.equals(s.getIsWholeBottle()));
                    row.setIsDefault(Boolean.TRUE.equals(s.getIsDefault()));
                    row.setSellable(s.getSellable() == null || Boolean.TRUE.equals(s.getSellable()));
                    row.setUnitRatio(s.getUnitRatio() != null && s.getUnitRatio() >= 1 ? s.getUnitRatio() : 1);
                    row.setStatus(s.getStatus());
                    row.setSort(s.getSort());
                    skuMapper.insert(row);
                }
            }
        } catch (DuplicateKeyException e) {
            String firstBc = skus.stream().map(BarProductSaveReqVO.SkuSaveVO::getBarcode)
                    .filter(StrUtil::isNotBlank).findFirst().orElse("");
            throw exception(PRODUCT_BARCODE_DUPLICATE, firstBc);
        }
    }

    private void syncLegacyDefaultSku(Long productId, List<BarProductSkuDO> existingSkus, Integer price, Integer status,
                                      Integer storagePolicy, boolean restoreOffSkus, boolean offAllSkus,
                                      String unitName, boolean isCombo) {
        String normUnit = StrUtil.isNotBlank(unitName) ? unitName.trim() : null;
        if (existingSkus == null || existingSkus.isEmpty()) {
            BarProductSkuDO row = new BarProductSkuDO();
            String uName = normUnit != null ? normUnit : (isCombo ? "套" : "份");
            row.setProductId(productId);
            row.setName(uName);
            row.setUnitName(uName);
            row.setPrice(price == null ? 0 : price);
            row.setIsWholeBottle(Integer.valueOf(BarProductDO.STORAGE_WHOLE_ONLY).equals(storagePolicy));
            row.setIsDefault(true);
            row.setSellable(true);
            row.setUnitRatio(1);
            row.setStatus(status == null ? 0 : status);
            row.setSort(0);
            skuMapper.insert(row);
            return;
        }
        if (restoreOffSkus) {
            skuMapper.update(null, new LambdaUpdateWrapper<BarProductSkuDO>()
                    .eq(BarProductSkuDO::getProductId, productId)
                    .eq(BarProductSkuDO::getStatus, BarProductSkuDO.STATUS_OFF)
                    .set(BarProductSkuDO::getStatus, BarProductSkuDO.STATUS_ON_SALE));
        } else if (offAllSkus) {
            skuMapper.update(null, new LambdaUpdateWrapper<BarProductSkuDO>()
                    .eq(BarProductSkuDO::getProductId, productId)
                    .set(BarProductSkuDO::getStatus, BarProductSkuDO.STATUS_OFF));
        }
        BarProductSkuDO def = existingSkus.stream().filter(s -> Boolean.TRUE.equals(s.getIsDefault()))
                .findFirst().orElse(existingSkus.get(0));
        LambdaUpdateWrapper<BarProductSkuDO> uw = new LambdaUpdateWrapper<BarProductSkuDO>().eq(BarProductSkuDO::getId, def.getId());
        boolean dirty = false;
        if (price != null) {
            uw.set(BarProductSkuDO::getPrice, price);
            if (def.getMemberPrice() != null && def.getMemberPrice() > price) {
                uw.set(BarProductSkuDO::getMemberPrice, price);
            }
            dirty = true;
        }
        if (status != null && !restoreOffSkus && !offAllSkus) {
            uw.set(BarProductSkuDO::getStatus, status);
            dirty = true;
        }
        if (existingSkus.size() == 1 && storagePolicy != null) {
            uw.set(BarProductSkuDO::getIsWholeBottle, storagePolicy == BarProductDO.STORAGE_WHOLE_ONLY);
            dirty = true;
        }
        if (existingSkus.size() == 1 && normUnit != null) {
            uw.set(BarProductSkuDO::getName, normUnit);
            uw.set(BarProductSkuDO::getUnitName, normUnit);
            dirty = true;
        }
        if (dirty) {
            skuMapper.update(null, uw);
        }
    }

    private void normalizeSpecs(BarProductDO product) {
        if (product.getSpecs() == null) {
            return;
        }
        for (BarProductDO.SpecGroup group : product.getSpecs()) {
            if (group.getOptions() == null) {
                continue;
            }
            for (BarProductDO.SpecOption option : group.getOptions()) {
                if (option.getPriceDelta() == null || option.getPriceDelta() < 0) {
                    option.setPriceDelta(0);
                }
            }
        }
    }

}
