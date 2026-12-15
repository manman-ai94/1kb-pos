package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.controller.admin.catalog.vo.BarCategorySaveReqVO;
import cn.iocoder.yudao.module.bar.controller.admin.catalog.vo.BarProductPageReqVO;
import cn.iocoder.yudao.module.bar.controller.admin.catalog.vo.BarProductSaveReqVO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarCategoryDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarGrouponDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarProductDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarCategoryMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarProductMapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Objects;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 酒单：分类和商品。
 * 所有查询都由底座自动加上"只看本店"的条件，这里不用、也不许自己绕开。
 *
 * 谁能改（门在控制器上）：
 * - 分类、商品的增改删、改价、在售/沽清/下架（update-status），要"后台管理"（店主，或者岗位开了后台管理的人，BarRoles.ADMIN）。
 * - 沽清、恢复在售（{@link #setSoldOut}）店里人人能点：卖完了要马上停掉，不能等老板。只在"在售"和"沽清"之间切，
 *   下架的不动（下架还是要后台管理）；用一句带条件的更新做完，不先查再改。不记是谁点的。
 *
 * 团购套餐（整改 C，见 BarGrouponService）：套餐里用到的酒，删之前要先从套餐里去掉（{@link #deleteProduct}，停用的套餐也算）。
 * 沽清、下架、改名、改价、改规格不拦：沽清、下架的点套餐时报"已沽清或下架"；套餐指定的规格被删了，点套餐时报"规格已经没有了"。
 * 套餐里抄着保存时的酒名，改了名后台照样认得出；改价不影响团购价（团购价只认套餐上写的），只影响后台显示的原价。
 */
@Service
public class BarCatalogService {

    @Resource
    private BarCategoryMapper categoryMapper;
    @Resource
    private BarProductMapper productMapper;
    @Resource
    private BarGrouponService grouponService;

    // ========== 分类 ==========

    public Long createCategory(BarCategorySaveReqVO reqVO) {
        validateCategoryNameUnique(null, reqVO.getName());
        BarCategoryDO category = BeanUtils.toBean(reqVO, BarCategoryDO.class);
        category.setId(null);
        categoryMapper.insert(category);
        return category.getId();
    }

    public void updateCategory(BarCategorySaveReqVO reqVO) {
        validateCategoryExists(reqVO.getId());
        validateCategoryNameUnique(reqVO.getId(), reqVO.getName());
        categoryMapper.updateById(BeanUtils.toBean(reqVO, BarCategoryDO.class));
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

    public Long createProduct(BarProductSaveReqVO reqVO) {
        validateCategoryExists(reqVO.getCategoryId());
        BarProductDO product = BeanUtils.toBean(reqVO, BarProductDO.class);
        product.setId(null);
        // 0.6.7 是否可存酒：新增不传当 false（修改不传是空，updateById 不写空栏，就是不改）
        product.setCanStore(Boolean.TRUE.equals(reqVO.getCanStore()));
        // 0.9.3 是否计提：新增不传当 true（修改不传是空，updateById 不写空栏，就是不改）
        product.setCommissionable(!Boolean.FALSE.equals(reqVO.getCommissionable()));
        normalizeSpecs(product);
        productMapper.insert(product);
        return product.getId();
    }

    public void updateProduct(BarProductSaveReqVO reqVO) {
        validateProductExists(reqVO.getId());
        validateCategoryExists(reqVO.getCategoryId());
        BarProductDO product = BeanUtils.toBean(reqVO, BarProductDO.class);
        normalizeSpecs(product);
        productMapper.updateById(product);
    }

    /** 改状态：在售、沽清、下架都能改（要后台管理） */
    public void updateProductStatus(Long id, Integer status) {
        validateProductExists(id);
        BarProductDO update = new BarProductDO();
        update.setId(id);
        update.setStatus(status);
        productMapper.updateById(update);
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

    /**
     * 沽清（soldOut 为 true）或恢复在售（false）。店里人人能点，只在"在售"和"沽清"之间切。
     * 一句带条件的更新：只改现在是在售或沽清的那一款。不先查再改：店员点沽清的同一刻店长点了下架，
     * 先查再改会把"下架"盖回"沽清"，下架的酒又回到点单页。
     * 改到 0 行再查一次，分清是不存在（别家店的也查不到）还是已经下架了。
     */
    public void setSoldOut(Long id, boolean soldOut) {
        int target = soldOut ? BarProductDO.STATUS_SOLD_OUT : BarProductDO.STATUS_ON_SALE;
        // 最多做两遍：头一遍改到 0 行、再查却是在售或沽清，是这中间正好有人把它重新上架了，再做一遍
        for (int attempt = 0; attempt < 2; attempt++) {
            BarProductDO update = new BarProductDO();
            update.setStatus(target);
            int rows = productMapper.update(update, new LambdaUpdateWrapper<BarProductDO>()
                    .eq(BarProductDO::getId, id)
                    .in(BarProductDO::getStatus, BarProductDO.STATUS_ON_SALE, BarProductDO.STATUS_SOLD_OUT));
            if (rows > 0) {
                return;
            }
            BarProductDO product = id == null ? null : productMapper.selectById(id);
            if (product == null) {
                throw exception(PRODUCT_NOT_EXISTS);
            }
            if (Objects.equals(product.getStatus(), target)) {
                // 本来就是这个样子（数据库连接要是只数真改了的行，会回 0）
                return;
            }
            if (Objects.equals(product.getStatus(), BarProductDO.STATUS_OFF)) {
                throw exception(PRODUCT_OFF_SHELF);
            }
        }
        // 两遍都没改上：这一刻它在上架、下架之间来回变，按下架报，让人刷新再看
        throw exception(PRODUCT_OFF_SHELF);
    }

    /**
     * 删一款酒。它要是在没删的团购套餐里（停用的也算），拦住并说出是哪个套餐（整改 C）：不拦的话老板删了酒，晚上店员点这个套餐才报错。
     * 先从套餐里去掉、或者把套餐删了，再删酒。沽清、下架不拦（点套餐时才报"已沽清或下架"）
     */
    public void deleteProduct(Long id) {
        BarProductDO product = validateProductExists(id);
        List<String> sets = grouponService.setsUsing(product.getId()).stream()
                .map(BarGrouponDO::getName).distinct().toList();
        if (!sets.isEmpty()) {
            // 在几个套餐里就都说出来：「双人特调」「微醺两杯」
            throw exception(GROUPON_PRODUCT_IN_USE, product.getName(), String.join("」「", sets));
        }
        productMapper.deleteById(id);
    }

    public BarProductDO getProduct(Long id) {
        return productMapper.selectById(id);
    }

    public PageResult<BarProductDO> getProductPage(BarProductPageReqVO reqVO) {
        return productMapper.selectPage(reqVO, new LambdaQueryWrapperX<BarProductDO>()
                .eqIfPresent(BarProductDO::getCategoryId, reqVO.getCategoryId())
                .eqIfPresent(BarProductDO::getStatus, reqVO.getStatus())
                .likeIfPresent(BarProductDO::getName, reqVO.getName())
                .orderByAsc(BarProductDO::getSort).orderByAsc(BarProductDO::getId));
    }

    private BarProductDO validateProductExists(Long id) {
        BarProductDO product = id == null ? null : productMapper.selectById(id);
        if (product == null) {
            throw exception(PRODUCT_NOT_EXISTS);
        }
        return product;
    }

    /** 规格里没填加价的，按 0 算；加价不许是负数 */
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
