package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.common.enums.CommonStatusEnum;
import cn.iocoder.yudao.framework.common.enums.UserTypeEnum;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.framework.datapermission.core.util.DataPermissionUtils;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.bar.controller.admin.catalog.vo.BarCategorySaveReqVO;
import cn.iocoder.yudao.module.bar.controller.admin.catalog.vo.BarProductSaveReqVO;
import cn.iocoder.yudao.module.bar.controller.admin.floor.vo.BarAreaSaveReqVO;
import cn.iocoder.yudao.module.bar.controller.admin.floor.vo.BarTableSaveReqVO;
import cn.iocoder.yudao.module.bar.dal.dataobject.*;
import cn.iocoder.yudao.module.bar.dal.mysql.*;
import cn.iocoder.yudao.module.system.controller.admin.tenant.vo.tenant.TenantSaveReqVO;
import cn.iocoder.yudao.module.system.dal.dataobject.oauth2.OAuth2AccessTokenDO;
import cn.iocoder.yudao.module.system.dal.dataobject.tenant.TenantDO;
import cn.iocoder.yudao.module.system.dal.dataobject.tenant.TenantPackageDO;
import cn.iocoder.yudao.module.system.dal.dataobject.user.AdminUserDO;
import cn.iocoder.yudao.module.system.dal.mysql.tenant.TenantMapper;
import cn.iocoder.yudao.module.system.dal.mysql.tenant.TenantPackageMapper;
import cn.iocoder.yudao.module.system.dal.mysql.user.AdminUserMapper;
import cn.iocoder.yudao.module.system.enums.oauth2.OAuth2ClientConstants;
import cn.iocoder.yudao.module.system.service.oauth2.OAuth2TokenService;
import cn.iocoder.yudao.module.system.service.tenant.TenantService;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 1.0.0 Batch 4 加固（8A + Helium P0-1 & P2-13）：30 秒零人工自助开店 + AI 酒单/桌台确认一键建库服务。
 * - 建店全程持手机号分布式互斥锁防并发双建；
 * - 建租户后若后续试用/代理绑定/建岗/发Token 任一步失败，自动执行补偿清理（逻辑删半成品租户与草稿），杜绝永久僵尸租户锁死手机号；
 * - ownerUserId==null 或 token==null 直接回滚抛错，绝不返回空 token；
 * - 始终强制挂零权限系统上下文 id=0L 写入 creator（避免借用他店已登录员工 ID），finally 必还原；
 * - 批量导入单批上限 500 项、拒收非法负数低消/座位数、SQL 原子递增 ai_call_count。
 */
@Slf4j
@Service
public class BarOnboardingService {

    private static final String SHOP_PACKAGE_NAME = "店铺";
    private static final int MAX_BATCH_IMPORT = 500;
    private static final SecureRandom RNG = new SecureRandom();
    private static final DefaultRedisScript<Long> UNLOCK_LUA = new DefaultRedisScript<>(
            "if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('DEL', KEYS[1]) else return 0 end",
            Long.class);
    private final Set<String> localRegLocks = ConcurrentHashMap.newKeySet();

    @Resource
    private BarSmsCodeService smsCodeService;
    @Resource
    private BarOnboardingDraftMapper draftMapper;
    @Resource
    private TenantPackageMapper tenantPackageMapper;
    @Resource
    private TenantMapper tenantMapper;
    @Resource
    private TenantService tenantService;
    @Resource
    private AdminUserMapper adminUserMapper;
    @Resource
    private OAuth2TokenService oauth2TokenService;
    @Resource
    private BarStaffService staffService;
    @Resource
    private BarShopSettingService shopSettingService;
    @Resource
    private BarDeptService deptService;
    @Resource
    private BarSubscriptionService subscriptionService;
    @Resource
    private BarAgentService agentService;
    @Resource
    private BarAiOnboardingVisionService visionService;
    @Resource
    private BarCatalogService catalogService;
    @Resource
    private BarFloorService floorService;
    @Resource
    private BarCategoryMapper categoryMapper;
    @Resource
    private BarProductMapper productMapper;
    @Resource
    private BarAreaMapper areaMapper;
    @Resource
    private BarTableMapper tableMapper;
    @Resource
    private BarShopSubMapper shopSubMapper;
    @Resource
    private BarAgentBindMapper agentBindMapper;
    @Resource
    private StringRedisTemplate stringRedisTemplate;

    public BarSmsCodeService.SendResult sendRegisterSms(String phone, String clientIp) {
        String ph = normalizePhone(phone);
        return smsCodeService.send(BarSmsCodeService.SCENE_SHOP_REGISTER, ph, clientIp);
    }

    /** 30 秒自助开店：分布式锁防并发 + 中途失败自动补偿清半成品防僵尸租户 + 强保证返回有效 OAuth2 Token */
    public RegisterResp registerShop30s(RegisterReq req, String clientIp) {
        if (req == null) {
            throw exception(ONBOARDING_SHOP_NAME_INVALID);
        }
        String phone = normalizePhone(req.getPhone());
        String shopName = req.getShopName() == null ? "" : req.getShopName().trim();
        if (shopName.length() < 2 || shopName.length() > 30) {
            throw exception(ONBOARDING_SHOP_NAME_INVALID);
        }
        String password = req.getPassword() == null ? "" : req.getPassword();
        if (password.length() < 6 || password.length() > 16) {
            throw exception(ONBOARDING_PASSWORD_INVALID);
        }
        String bossName = (req.getBossName() == null || req.getBossName().isBlank()) ? "店主" : cut(req.getBossName(), 24);
        String inviteCode = (req.getInviteCode() == null || req.getInviteCode().isBlank())
                ? null : req.getInviteCode().trim().toUpperCase(Locale.ROOT);
        String rid = normalizeRid(req.getRequestId());

        String lockToken = acquireRegLock(phone);
        if (lockToken == null) {
            throw exception(REQUEST_ID_REUSED);
        }
        Long createdTenantId = null;
        Long draftId = null;
        try {
            if (rid != null) {
                BarOnboardingDraftDO old = draftMapper.selectByRequestId(rid);
                if (old != null) {
                    if (phone.equals(old.getPhone()) && shopName.equals(old.getShopName()) && old.getCreatedTenantId() != null) {
                        throw exception(ONBOARDING_PHONE_TAKEN);
                    }
                    throw exception(REQUEST_ID_REUSED);
                }
            }

            BarAgentDO agent = inviteCode != null ? agentService.resolveActiveAgentByInviteCode(inviteCode) : null;
            TenantPackageDO pkg = TenantUtils.executeIgnore(() -> tenantPackageMapper.selectByName(SHOP_PACKAGE_NAME));
            if (pkg == null || !CommonStatusEnum.ENABLE.getStatus().equals(pkg.getStatus())) {
                throw exception(ONBOARDING_PACKAGE_MISSING);
            }
            // Helium P2-6：先验短信验证码再查店名/手机号占用，彻底杜绝未验短信批量枚举已注册店名或手机号
            smsCodeService.verify(BarSmsCodeService.SCENE_SHOP_REGISTER, phone, req.getSmsCode());

            Boolean nameTaken = TenantUtils.executeIgnore(() -> tenantMapper.selectByName(shopName) != null);
            if (Boolean.TRUE.equals(nameTaken)) {
                throw exception(ONBOARDING_SHOP_NAME_TAKEN);
            }
            Long userCnt = TenantUtils.executeIgnore(() -> DataPermissionUtils.executeIgnore(() ->
                    adminUserMapper.selectCount(AdminUserDO::getUsername, phone)));
            if (userCnt != null && userCnt > 0) {
                throw exception(ONBOARDING_PHONE_TAKEN);
            }

            // 落草稿（强制使用系统零权限上下文写入 creator="0"）
            BarOnboardingDraftDO draft = new BarOnboardingDraftDO();
            draft.setDraftNo(newDraftNo());
            draft.setPhone(phone);
            draft.setShopName(shopName);
            draft.setInviteCode(agent == null ? null : agent.getInviteCode());
            draft.setAgentId(agent == null ? null : agent.getId());
            draft.setAiCallCount(0);
            draft.setStatus(BarOnboardingDraftDO.STATUS_DRAFT);
            draft.setExpireAt(LocalDateTime.now().plusDays(7));
            draft.setRequestId(rid);
            try {
                runWithZeroSystemCreator(() -> {
                    draftMapper.insert(draft);
                    return null;
                });
            } catch (DuplicateKeyException e) {
                throw exception(REQUEST_ID_REUSED);
            }
            draftId = draft.getId();

            // 创建租户（严格绑「店铺」空菜单套餐）
            TenantSaveReqVO tReq = new TenantSaveReqVO();
            tReq.setName(shopName);
            tReq.setContactName(bossName);
            tReq.setContactMobile(phone);
            tReq.setStatus(CommonStatusEnum.ENABLE.getStatus());
            tReq.setPackageId(pkg.getId());
            tReq.setExpireTime(LocalDateTime.now().plusYears(10));
            tReq.setAccountCount(30);
            tReq.setUsername(phone);
            tReq.setPassword(password);

            Long tid = runWithZeroSystemCreator(() -> TenantUtils.executeIgnore(() -> tenantService.createTenant(tReq)));
            createdTenantId = tid;
            TenantDO createdTenant = TenantUtils.executeIgnore(() -> tenantMapper.selectById(tid));
            Long ownerUserId = createdTenant == null ? null : createdTenant.getContactUserId();
            if (ownerUserId == null) {
                throw new IllegalStateException("新建门店未生成店主账号");
            }

            BarShopSubDO sub = runWithZeroSystemCreator(() -> subscriptionService.initNewShopTrial(
                    tid, LocalDateTime.now(), 0, BarShopSubDO.PLAN_TRIAL_MONTHLY_WAIVE));
            boolean agentBound = false;
            if (agent != null) {
                runWithZeroSystemCreator(() -> agentService.bindShop(tid, agent.getInviteCode(), null, "30秒自助开店自动绑定"));
                agentBound = true;
            }
            OAuth2AccessTokenDO token = runWithZeroSystemCreator(() -> TenantUtils.execute(tid, () -> DataPermissionUtils.executeIgnore(() -> {
                shopSettingService.ensureShopCode();
                deptService.ensureDefaultDept();
                staffService.getPositionList();
                return oauth2TokenService.createAccessToken(
                        ownerUserId, UserTypeEnum.ADMIN.getValue(), OAuth2ClientConstants.CLIENT_ID_DEFAULT, null);
            })));
            if (token == null || token.getAccessToken() == null || token.getAccessToken().isBlank()) {
                throw new IllegalStateException("新建门店签发登录凭证失败");
            }

            runWithZeroSystemCreator(() -> {
                draftMapper.update(null, new LambdaUpdateWrapper<BarOnboardingDraftDO>()
                        .eq(BarOnboardingDraftDO::getId, draft.getId())
                        .set(BarOnboardingDraftDO::getCreatedTenantId, tid)
                        .set(BarOnboardingDraftDO::getStatus, BarOnboardingDraftDO.STATUS_CREATED));
                return null;
            });

            RegisterResp resp = new RegisterResp();
            resp.setDraftNo(draft.getDraftNo());
            resp.setTenantId(tid);
            resp.setShopName(shopName);
            resp.setUserId(ownerUserId);
            resp.setUsername(phone);
            resp.setAccessToken(token.getAccessToken());
            resp.setRefreshToken(token.getRefreshToken());
            resp.setExpiresTime(token.getExpiresTime());
            resp.setTrialEndAt(sub == null ? null : sub.getTrialEndAt());
            resp.setAgentBound(agentBound);
            return resp;
        } catch (RuntimeException ex) {
            // Helium P0-1 补偿清理：若建店中途失败，立刻逻辑清理半成品租户/用户与草稿，防止永久僵尸租户锁死店名与手机号
            compensateFailedRegister(createdTenantId, draftId);
            throw ex;
        } finally {
            releaseRegLock(phone, lockToken);
        }
    }

    private void compensateFailedRegister(Long tenantId, Long draftId) {
        try {
            runWithZeroSystemCreator(() -> {
                if (tenantId != null) {
                    TenantUtils.execute(tenantId, () -> DataPermissionUtils.executeIgnore(() -> {
                        adminUserMapper.delete(new LambdaQueryWrapperX<AdminUserDO>()
                                .eq(AdminUserDO::getTenantId, tenantId));
                        return null;
                    }));
                    TenantUtils.executeIgnore(() -> {
                        shopSubMapper.delete(new LambdaQueryWrapperX<BarShopSubDO>()
                                .eq(BarShopSubDO::getTenantId, tenantId));
                        agentBindMapper.delete(new LambdaQueryWrapperX<BarAgentBindDO>()
                                .eq(BarAgentBindDO::getTenantId, tenantId));
                        tenantMapper.deleteById(tenantId);
                        return null;
                    });
                }
                if (draftId != null) {
                    draftMapper.deleteById(draftId);
                }
                return null;
            });
        } catch (Exception ce) {
            log.error("[30秒开店补偿] 清理半成品失败 tenantId={} draftId={}: {}", tenantId, draftId, ce.getMessage());
        }
    }

    // ========== AI 拍酒单预览与确认一键导入 ==========

    public BarAiOnboardingVisionService.MenuPreviewResult previewMenu(Long tenantId, String rawText, String imageBase64) {
        BarAiOnboardingVisionService.MenuPreviewResult res = visionService.parseMenu(tenantId, rawText, imageBase64);
        BarOnboardingDraftDO draft = draftMapper.selectLatestByTenantId(tenantId);
        if (draft != null) {
            String json = JsonUtils.toJsonString(res.getItems());
            LambdaUpdateWrapper<BarOnboardingDraftDO> uw = new LambdaUpdateWrapper<BarOnboardingDraftDO>()
                    .eq(BarOnboardingDraftDO::getId, draft.getId())
                    .setSql("ai_call_count = ai_call_count + 1");
            if (json != null && json.length() <= 60000) {
                uw.set(BarOnboardingDraftDO::getMenuPreviewJson, json);
            }
            draftMapper.update(null, uw);
        }
        return res;
    }

    @Transactional(rollbackFor = Exception.class)
    public MenuImportResult confirmMenuImport(Long tenantId, List<MenuConfirmItem> items) {
        if (items == null || items.isEmpty() || items.size() > MAX_BATCH_IMPORT) {
            throw exception(ONBOARDING_PARSE_EMPTY);
        }
        for (MenuConfirmItem item : items) {
            if (item == null || item.getName() == null || item.getName().isBlank()) {
                throw exception(ONBOARDING_PARSE_EMPTY);
            }
            if (item.getPriceFen() == null || item.getPriceFen() <= 0 || item.getPriceFen() > BarAiOnboardingVisionService.MAX_NORMAL_PRICE_FEN) {
                throw exception(ONBOARDING_ANOMALY_PRICE);
            }
        }
        Map<String, Long> catMap = categoryMapper.selectList(new LambdaQueryWrapperX<BarCategoryDO>().last("FOR UPDATE"))
                .stream().collect(Collectors.toMap(c -> c.getName().trim(), BarCategoryDO::getId, (a, b) -> a));
        Set<String> existingProductNames = productMapper.selectList(new LambdaQueryWrapperX<BarProductDO>().last("FOR UPDATE"))
                .stream().map(p -> p.getName().trim().toLowerCase(Locale.ROOT)).collect(Collectors.toSet());

        int createdCats = 0;
        int createdProducts = 0;
        int skippedDuplicates = 0;
        int sortCat = catMap.size() + 1;
        int sortProd = existingProductNames.size() + 1;

        for (MenuConfirmItem item : items) {
            String catName = cut(item.getCategoryName() == null || item.getCategoryName().isBlank() ? "精选酒水" : item.getCategoryName(), 32);
            String prodName = cut(item.getName(), 64);
            String key = prodName.toLowerCase(Locale.ROOT);
            if (!existingProductNames.add(key)) {
                skippedDuplicates++;
                continue;
            }
            Long catId = catMap.get(catName);
            if (catId == null) {
                BarCategorySaveReqVO cReq = new BarCategorySaveReqVO();
                cReq.setName(catName);
                cReq.setSort(sortCat++);
                catId = catalogService.createCategory(cReq);
                catMap.put(catName, catId);
                createdCats++;
            }
            BarProductSaveReqVO pReq = new BarProductSaveReqVO();
            pReq.setCategoryId(catId);
            pReq.setName(prodName);
            pReq.setPrice(item.getPriceFen());
            pReq.setCanStore(Boolean.TRUE.equals(item.getCanStore()));
            pReq.setCommissionable(true);
            pReq.setStatus(BarProductDO.STATUS_ON_SALE);
            pReq.setSort(sortProd++);
            catalogService.createProduct(pReq);
            createdProducts++;
        }

        markDraftImported(tenantId);
        MenuImportResult out = new MenuImportResult();
        out.setCreatedCategories(createdCats);
        out.setCreatedProducts(createdProducts);
        out.setSkippedDuplicates(skippedDuplicates);
        return out;
    }

    // ========== AI 报桌号预览与确认一键导入 ==========

    public BarAiOnboardingVisionService.TablePreviewResult previewTables(Long tenantId, String rawText) {
        BarAiOnboardingVisionService.TablePreviewResult res = visionService.parseTables(tenantId, rawText);
        BarOnboardingDraftDO draft = draftMapper.selectLatestByTenantId(tenantId);
        if (draft != null) {
            String json = JsonUtils.toJsonString(res.getTables());
            LambdaUpdateWrapper<BarOnboardingDraftDO> uw = new LambdaUpdateWrapper<BarOnboardingDraftDO>()
                    .eq(BarOnboardingDraftDO::getId, draft.getId())
                    .setSql("ai_call_count = ai_call_count + 1");
            if (json != null && json.length() <= 30000) {
                uw.set(BarOnboardingDraftDO::getTablePreviewJson, json);
            }
            draftMapper.update(null, uw);
        }
        return res;
    }

    @Transactional(rollbackFor = Exception.class)
    public TableImportResult confirmTablesImport(Long tenantId, List<TableConfirmItem> tables) {
        if (tables == null || tables.isEmpty() || tables.size() > MAX_BATCH_IMPORT) {
            throw exception(ONBOARDING_PARSE_EMPTY);
        }
        for (TableConfirmItem item : tables) {
            if (item == null || item.getTableNo() == null || item.getTableNo().isBlank()) {
                throw exception(ONBOARDING_PARSE_EMPTY);
            }
            if (item.getSeats() != null && (item.getSeats() < 1 || item.getSeats() > 99)) {
                throw exception(ONBOARDING_PARSE_EMPTY);
            }
            if (item.getMinSpendFen() != null && (item.getMinSpendFen() < 0 || item.getMinSpendFen() > 10_000_000)) {
                throw exception(ONBOARDING_ANOMALY_PRICE);
            }
        }
        Map<String, Long> areaMap = areaMapper.selectList(new LambdaQueryWrapperX<BarAreaDO>().last("FOR UPDATE"))
                .stream().collect(Collectors.toMap(a -> a.getName().trim(), BarAreaDO::getId, (a, b) -> a));
        Set<String> existingTableNos = tableMapper.selectList(new LambdaQueryWrapperX<BarTableDO>().last("FOR UPDATE"))
                .stream().map(t -> t.getNo().trim().toUpperCase(Locale.ROOT)).collect(Collectors.toSet());

        int createdAreas = 0;
        int createdTables = 0;
        int skippedDuplicates = 0;
        int sortArea = areaMap.size() + 1;

        for (TableConfirmItem item : tables) {
            String no = cut(item.getTableNo(), 16);
            String key = no.toUpperCase(Locale.ROOT);
            if (!existingTableNos.add(key)) {
                skippedDuplicates++;
                continue;
            }
            String areaName = cut(item.getAreaName() == null || item.getAreaName().isBlank() ? "大厅" : item.getAreaName(), 32);
            Long areaId = areaMap.get(areaName);
            if (areaId == null) {
                BarAreaSaveReqVO aReq = new BarAreaSaveReqVO();
                aReq.setName(areaName);
                aReq.setSort(sortArea++);
                areaId = floorService.createArea(aReq);
                areaMap.put(areaName, areaId);
                createdAreas++;
            }
            BarTableSaveReqVO tReq = new BarTableSaveReqVO();
            tReq.setAreaId(areaId);
            tReq.setNo(no);
            tReq.setSeats(item.getSeats() == null ? 4 : item.getSeats());
            tReq.setMinSpend(item.getMinSpendFen() == null ? 0 : item.getMinSpendFen());
            tReq.setStatus(BarTableDO.STATUS_ENABLED);
            floorService.createTable(tReq);
            createdTables++;
        }

        markDraftImported(tenantId);
        TableImportResult out = new TableImportResult();
        out.setCreatedAreas(createdAreas);
        out.setCreatedTables(createdTables);
        out.setSkippedDuplicates(skippedDuplicates);
        return out;
    }

    private void markDraftImported(Long tenantId) {
        BarOnboardingDraftDO draft = draftMapper.selectLatestByTenantId(tenantId);
        if (draft != null && !Integer.valueOf(BarOnboardingDraftDO.STATUS_IMPORTED).equals(draft.getStatus())) {
            draftMapper.update(null, new LambdaUpdateWrapper<BarOnboardingDraftDO>()
                    .eq(BarOnboardingDraftDO::getId, draft.getId())
                    .set(BarOnboardingDraftDO::getStatus, BarOnboardingDraftDO.STATUS_IMPORTED));
        }
    }

    private String acquireRegLock(String phone) {
        String token = UUID.randomUUID().toString();
        String key = "bar:onboard:reg:" + phone;
        if (stringRedisTemplate != null) {
            try {
                Boolean ok = stringRedisTemplate.opsForValue().setIfAbsent(key, token, Duration.ofSeconds(30));
                return Boolean.TRUE.equals(ok) ? token : null;
            } catch (Exception ignored) {
            }
        }
        return localRegLocks.add(phone) ? ("local:" + token) : null;
    }

    private void releaseRegLock(String phone, String token) {
        if (token == null) return;
        if (token.startsWith("local:")) {
            localRegLocks.remove(phone);
            return;
        }
        try {
            if (stringRedisTemplate != null) {
                stringRedisTemplate.execute(UNLOCK_LUA, List.of("bar:onboard:reg:" + phone), token);
            }
        } catch (Exception ignored) {
        }
    }

    /** 始终强制切为零权限系统上下文 id=0L 写入 creator（杜绝混用已登录他店员工 ID），finally 必精确恢复 */
    private static <T> T runWithZeroSystemCreator(java.util.function.Supplier<T> supplier) {
        Authentication prev = SecurityContextHolder.getContext().getAuthentication();
        try {
            cn.iocoder.yudao.framework.security.core.LoginUser sys = new cn.iocoder.yudao.framework.security.core.LoginUser();
            sys.setId(0L);
            sys.setUserType(UserTypeEnum.ADMIN.getValue());
            SecurityContextHolder.getContext().setAuthentication(
                    new UsernamePasswordAuthenticationToken(sys, null, Collections.emptyList()));
            return supplier.get();
        } finally {
            if (prev == null) {
                SecurityContextHolder.clearContext();
            } else {
                SecurityContextHolder.getContext().setAuthentication(prev);
            }
        }
    }

    private static String normalizePhone(String phone) {
        String ph = phone == null ? "" : phone.replaceAll("\\s+", "");
        if (!ph.matches("^1\\d{10}$")) {
            throw exception(SMS_PHONE_INVALID);
        }
        return ph;
    }

    private static String normalizeRid(String rid) {
        if (rid == null || rid.isBlank()) return null;
        String t = rid.trim();
        if (t.length() > 64) throw exception(REQUEST_ID_REUSED);
        return t;
    }

    private static String newDraftNo() {
        byte[] b = new byte[10];
        RNG.nextBytes(b);
        return "OB" + HexFormat.of().withUpperCase().formatHex(b);
    }

    private static String cut(String s, int max) {
        if (s == null || s.isBlank()) return "";
        String t = s.trim();
        return t.length() > max ? t.substring(0, max) : t;
    }

    @Data
    public static class RegisterReq {
        private String phone;
        private String smsCode;
        private String shopName;
        private String bossName;
        private String password;
        private String inviteCode;
        private String requestId;
    }

    @Data
    public static class RegisterResp {
        private String draftNo;
        private Long tenantId;
        private String shopName;
        private Long userId;
        private String username;
        private String accessToken;
        private String refreshToken;
        private LocalDateTime expiresTime;
        private LocalDateTime trialEndAt;
        private boolean agentBound;
    }

    @Data
    public static class MenuConfirmItem {
        private String categoryName;
        private String name;
        private Integer priceFen;
        private Boolean canStore;
    }

    @Data
    public static class MenuImportResult {
        private int createdCategories;
        private int createdProducts;
        private int skippedDuplicates;
    }

    @Data
    public static class TableConfirmItem {
        private String areaName;
        private String tableNo;
        private Integer seats;
        private Integer minSpendFen;
    }

    @Data
    public static class TableImportResult {
        private int createdAreas;
        private int createdTables;
        private int skippedDuplicates;
    }
}
