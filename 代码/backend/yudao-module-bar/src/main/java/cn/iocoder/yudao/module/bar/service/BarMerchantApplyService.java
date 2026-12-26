package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarMerchantApplyDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPayMerchantRouteDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarSensitiveFileDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarMerchantApplyMapper;
import cn.iocoder.yudao.module.bar.service.paychannel.BarPayMerchantApplyMockProvider;
import cn.iocoder.yudao.module.bar.service.paychannel.BarPayMerchantApplyProvider;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 1.0.0 Batch 4 加固（7A + 8A + Helium P0-2 / P1-3 / P1-6 / P2-14）：
 * - 严格乐观锁 + 状态机守卫（precheck/submit/approve 全部带 version + status CAS，严禁绕过预审或状态倒退）；
 * - 严格通道/配置白名单，删除 findProvider 回退 providers.get(0)；
 * - submit 持单店分布式互斥锁防向上游重复进件；
 * - 过审显式清空 signUrl 并自动激活 Batch 1 门店路由；草稿更新不覆写非空 merchantName/bankName。
 */
@Slf4j
@Service
public class BarMerchantApplyService {

    private static final SecureRandom RNG = new SecureRandom();
    private static final Set<String> ALLOWED_APPLY_CHANNELS = Set.of("agg_primary", "agg_backup");
    private static final Set<String> ALLOWED_CONFIG_KEYS = Set.of("default", "primary", "backup");
    private static final DefaultRedisScript<Long> UNLOCK_LUA = new DefaultRedisScript<>(
            "if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('DEL', KEYS[1]) else return 0 end",
            Long.class);
    private final Set<Long> localSubmitLocks = ConcurrentHashMap.newKeySet();

    @Resource
    private BarMerchantApplyMapper applyMapper;
    @Resource
    private BarSensitiveFileService sensitiveFileService;
    @Resource
    private BarPayChannelRouteService routeService;
    @Resource
    private StringRedisTemplate stringRedisTemplate;
    @Autowired
    private List<BarPayMerchantApplyProvider> providers;
    @Autowired(required = false)
    private BarPayMerchantApplyMockProvider mockProvider;
    @Resource
    private PlatformTransactionManager transactionManager;
    @Resource
    private org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;

    private TransactionTemplate txTemplate() {
        return new TransactionTemplate(transactionManager);
    }

    private TransactionTemplate freshTxTemplate() {
        TransactionTemplate tt = new TransactionTemplate(transactionManager);
        tt.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return tt;
    }

    public ApplyDetailVO getLatestForShop(Long tenantId) {
        BarMerchantApplyDO row = applyMapper.selectLatestByTenant(tenantId);
        return row == null ? null : toMaskedVO(row);
    }

    /** 1.2.0：平台跨租户分页查询特约商户进件申请单（严格只返回脱敏字段，绝不解密、绝不明文落日志） */
    public cn.iocoder.yudao.framework.common.pojo.PageResult<PlatformApplySummaryVO> platformList(
            int pageNo, int pageSize, Integer status, String keyword) {
        int safePage = Math.max(1, pageNo);
        int safeSize = Math.max(1, Math.min(100, pageSize));
        String kw = keyword == null ? "" : keyword.trim();

        StringBuilder where = new StringBuilder(" WHERE a.deleted = 0 ");
        List<Object> params = new ArrayList<>();
        if (status != null) {
            where.append(" AND a.status = ? ");
            params.add(status);
        }
        if (!kw.isEmpty()) {
            where.append(" AND (a.apply_no LIKE ? ESCAPE '\\\\' OR a.merchant_name LIKE ? ESCAPE '\\\\' OR t.name LIKE ? ESCAPE '\\\\' OR CAST(a.tenant_id AS CHAR) = ?) ");
            String escaped = kw.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
            String like = "%" + escaped + "%";
            params.add(like);
            params.add(like);
            params.add(like);
            params.add(kw);
        }
        String fromSql = " FROM bar_merchant_apply a LEFT JOIN system_tenant t ON t.id = a.tenant_id AND t.deleted = 0 ";
        Long total = jdbcTemplate.queryForObject("SELECT COUNT(*) " + fromSql + where, Long.class, params.toArray());
        if (total == null || total == 0L) {
            return new cn.iocoder.yudao.framework.common.pojo.PageResult<>(List.of(), 0L);
        }
        List<Object> pageParams = new ArrayList<>(params);
        pageParams.add(safeSize);
        pageParams.add((safePage - 1) * safeSize);

        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT a.id, a.tenant_id, t.name AS shop_name, a.apply_no, a.channel_code, a.config_key, "
                        + " a.merchant_name, a.credit_code_mask, a.legal_name_mask, a.legal_id_mask, a.bank_no_mask, "
                        + " a.bank_name, a.precheck_status, a.channel_apply_no, a.status, a.sign_url, "
                        + " a.reject_reason, a.sub_mch_id, a.update_time "
                        + fromSql + where
                        + " ORDER BY a.id DESC LIMIT ? OFFSET ?",
                pageParams.toArray());

        List<PlatformApplySummaryVO> list = new ArrayList<>(rows.size());
        for (Map<String, Object> r : rows) {
            PlatformApplySummaryVO vo = new PlatformApplySummaryVO();
            vo.setId(asLong(r.get("id")));
            vo.setTenantId(asLong(r.get("tenant_id")));
            vo.setShopName(asStr(r.get("shop_name")));
            vo.setApplyNo(asStr(r.get("apply_no")));
            vo.setChannelCode(asStr(r.get("channel_code")));
            vo.setConfigKey(asStr(r.get("config_key")));
            vo.setMerchantName(asStr(r.get("merchant_name")));
            vo.setCreditCodeMask(asStr(r.get("credit_code_mask")));
            vo.setLegalNameMask(asStr(r.get("legal_name_mask")));
            vo.setLegalIdMask(asStr(r.get("legal_id_mask")));
            vo.setBankNoMask(asStr(r.get("bank_no_mask")));
            vo.setBankName(asStr(r.get("bank_name")));
            vo.setPrecheckStatus(asInt(r.get("precheck_status")));
            vo.setChannelApplyNo(asStr(r.get("channel_apply_no")));
            vo.setStatus(asInt(r.get("status")));
            vo.setSignUrl(asStr(r.get("sign_url")));
            vo.setRejectReason(asStr(r.get("reject_reason")));
            vo.setSubMchId(asStr(r.get("sub_mch_id")));
            vo.setUpdateTime(asLdt(r.get("update_time")));
            list.add(vo);
        }
        return new cn.iocoder.yudao.framework.common.pojo.PageResult<>(list, total);
    }

    /** 1.2.0：平台跨租户查看特约商户进件详情（返回脱敏资料 + 5 项加密证照 120s 短效鉴权看图链接） */
    public PlatformApplyDetailVO platformDetail(Long applyId) {
        if (applyId == null) {
            throw exception(MERCHANT_APPLY_NOT_EXISTS);
        }
        BarMerchantApplyDO row = applyMapper.selectById(applyId);
        if (row == null) {
            throw exception(MERCHANT_APPLY_NOT_EXISTS);
        }
        String shopName = null;
        try {
            List<String> names = jdbcTemplate.queryForList(
                    "SELECT name FROM system_tenant WHERE id = ? AND deleted = 0 LIMIT 1",
                    String.class, row.getTenantId());
            if (!names.isEmpty()) shopName = names.get(0);
        } catch (Exception ignored) {
        }
        PlatformApplyDetailVO vo = new PlatformApplyDetailVO();
        ApplyDetailVO base = toMaskedVO(row);
        vo.setId(base.getId());
        vo.setTenantId(base.getTenantId());
        vo.setShopName(shopName);
        vo.setApplyNo(base.getApplyNo());
        vo.setChannelCode(base.getChannelCode());
        vo.setConfigKey(base.getConfigKey());
        vo.setLicenseFileId(base.getLicenseFileId());
        vo.setIdFrontFileId(base.getIdFrontFileId());
        vo.setIdBackFileId(base.getIdBackFileId());
        vo.setBankCardFileId(base.getBankCardFileId());
        vo.setStoreFrontFileId(base.getStoreFrontFileId());
        vo.setLicenseViewUrl(safeSignedUrl(row.getLicenseFileId(), row.getTenantId(), "license"));
        vo.setIdFrontViewUrl(safeSignedUrl(row.getIdFrontFileId(), row.getTenantId(), "id_front"));
        vo.setIdBackViewUrl(safeSignedUrl(row.getIdBackFileId(), row.getTenantId(), "id_back"));
        vo.setBankCardViewUrl(safeSignedUrl(row.getBankCardFileId(), row.getTenantId(), "bank_card"));
        vo.setStoreFrontViewUrl(safeSignedUrl(row.getStoreFrontFileId(), row.getTenantId(), "store_front"));
        vo.setMerchantName(base.getMerchantName());
        vo.setCreditCodeMask(base.getCreditCodeMask());
        vo.setLegalNameMask(base.getLegalNameMask());
        vo.setLegalIdMask(base.getLegalIdMask());
        vo.setBankNoMask(base.getBankNoMask());
        vo.setBankName(base.getBankName());
        vo.setPrecheckStatus(base.getPrecheckStatus());
        vo.setPrecheckJson(base.getPrecheckJson());
        vo.setChannelApplyNo(base.getChannelApplyNo());
        vo.setStatus(base.getStatus());
        vo.setSignUrl(base.getSignUrl());
        vo.setRejectReason(base.getRejectReason());
        vo.setSubMchId(base.getSubMchId());
        vo.setChannelAppId(row.getChannelAppId());
        vo.setUpdateTime(base.getUpdateTime());
        return vo;
    }

    private String safeSignedUrl(Long fileId, Long tenantId, String bizType) {
        if (fileId == null || tenantId == null) return null;
        try {
            sensitiveFileService.requireOwnedMeta(fileId, tenantId, bizType);
            return sensitiveFileService.issueSignedViewUrl(fileId, tenantId);
        } catch (Exception e) {
            return null;
        }
    }

    private static Long asLong(Object v) {
        if (v == null) return null;
        if (v instanceof Number n) return n.longValue();
        try { return Long.valueOf(String.valueOf(v)); } catch (Exception e) { return null; }
    }

    private static Integer asInt(Object v) {
        Long l = asLong(v);
        return l == null ? null : l.intValue();
    }

    private static String asStr(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    private static LocalDateTime asLdt(Object v) {
        if (v instanceof LocalDateTime ldt) return ldt;
        if (v instanceof java.sql.Timestamp ts) return ts.toLocalDateTime();
        return null;
    }

    /** 保存/更新门店进件草稿（一店一单 uk_tenant_id + 通道白名单 + 非空保留 + 清旧驳回原因） */
    public ApplyDetailVO saveDraft(Long tenantId, SaveApplyReq req) {
        if (tenantId == null || tenantId <= 1L || req == null) {
            throw exception(SENSITIVE_FILE_DENIED);
        }
        if (req.getLicenseFileId() != null) sensitiveFileService.requireOwnedMeta(req.getLicenseFileId(), tenantId, "license");
        if (req.getIdFrontFileId() != null) sensitiveFileService.requireOwnedMeta(req.getIdFrontFileId(), tenantId, "id_front");
        if (req.getIdBackFileId() != null) sensitiveFileService.requireOwnedMeta(req.getIdBackFileId(), tenantId, "id_back");
        if (req.getBankCardFileId() != null) sensitiveFileService.requireOwnedMeta(req.getBankCardFileId(), tenantId, "bank_card");
        if (req.getStoreFrontFileId() != null) sensitiveFileService.requireOwnedMeta(req.getStoreFrontFileId(), tenantId, "store_front");

        String reqCh = (req.getChannelCode() == null || req.getChannelCode().isBlank()) ? null : req.getChannelCode().trim().toLowerCase();
        String reqCfgKey = (req.getConfigKey() == null || req.getConfigKey().isBlank()) ? null : req.getConfigKey().trim().toLowerCase();
        if (reqCh != null && !ALLOWED_APPLY_CHANNELS.contains(reqCh)) {
            throw exception(PAY_ROUTE_CHANNEL_INVALID, reqCh);
        }
        if (reqCfgKey != null && !ALLOWED_CONFIG_KEYS.contains(reqCfgKey)) {
            throw exception(PAY_ROUTE_CHANNEL_INVALID, reqCfgKey);
        }

        // Helium P2-6：与 submit 共用单店互斥锁，防止提交通道飞行期间并发改草稿制造上游孤儿进件单
        String lockToken = acquireSubmitLock(tenantId);
        if (lockToken == null) {
            throw exception(MERCHANT_APPLY_STATUS_INVALID);
        }
        try {
            BarMerchantApplyDO saved;
            try {
                saved = freshTxTemplate().execute(tx -> upsertDraftInTx(tenantId, reqCh, reqCfgKey, req));
            } catch (DuplicateKeyException dup) {
                // 首次并发双击撞 uk_tenant_id，重新在独立事务锁行更新
                saved = freshTxTemplate().execute(tx -> upsertDraftInTx(tenantId, reqCh, reqCfgKey, req));
            }
            return toMaskedVO(saved);
        } finally {
            releaseSubmitLock(tenantId, lockToken);
        }
    }

    private BarMerchantApplyDO upsertDraftInTx(Long tenantId, String reqCh, String reqCfgKey, SaveApplyReq req) {
        BarMerchantApplyDO existing = applyMapper.selectLatestByTenant(tenantId);
        if (existing != null) {
            BarMerchantApplyDO locked = applyMapper.selectByIdForUpdate(existing.getId());
            if (locked == null || !tenantId.equals(locked.getTenantId())) {
                throw exception(SENSITIVE_FILE_DENIED);
            }
            if (!Integer.valueOf(BarMerchantApplyDO.STATUS_DRAFT).equals(locked.getStatus())
                    && !Integer.valueOf(BarMerchantApplyDO.STATUS_REJECTED).equals(locked.getStatus())) {
                throw exception(MERCHANT_APPLY_STATUS_INVALID);
            }
            String ch = reqCh != null ? reqCh : ((locked.getChannelCode() == null || locked.getChannelCode().isBlank()) ? "agg_primary" : locked.getChannelCode());
            String cfgKey = reqCfgKey != null ? reqCfgKey : ((locked.getConfigKey() == null || locked.getConfigKey().isBlank()) ? "default" : locked.getConfigKey());
            applyFields(tenantId, locked, ch, cfgKey, req);
            int nextVer = (locked.getVersion() == null ? 1 : locked.getVersion()) + 1;
            locked.setPrecheckStatus(BarMerchantApplyDO.PRECHECK_NONE);
            locked.setPrecheckJson(null);
            locked.setRejectReason(null);
            locked.setSignUrl(null);
            locked.setChannelApplyNo(null);
            locked.setStatus(BarMerchantApplyDO.STATUS_DRAFT);
            locked.setVersion(nextVer);
            // Helium P1-3：MyBatis-Plus 默认 NOT_NULL 策略下 updateById 不会把 null 写入库，必须用 LambdaUpdateWrapper 显式置 NULL！
            applyMapper.update(null, new LambdaUpdateWrapper<BarMerchantApplyDO>()
                    .eq(BarMerchantApplyDO::getId, locked.getId())
                    .eq(BarMerchantApplyDO::getTenantId, tenantId)
                    .set(BarMerchantApplyDO::getChannelCode, locked.getChannelCode())
                    .set(BarMerchantApplyDO::getConfigKey, locked.getConfigKey())
                    .set(BarMerchantApplyDO::getLicenseFileId, locked.getLicenseFileId())
                    .set(BarMerchantApplyDO::getIdFrontFileId, locked.getIdFrontFileId())
                    .set(BarMerchantApplyDO::getIdBackFileId, locked.getIdBackFileId())
                    .set(BarMerchantApplyDO::getBankCardFileId, locked.getBankCardFileId())
                    .set(BarMerchantApplyDO::getStoreFrontFileId, locked.getStoreFrontFileId())
                    .set(BarMerchantApplyDO::getMerchantName, locked.getMerchantName())
                    .set(BarMerchantApplyDO::getCreditCodeEnc, locked.getCreditCodeEnc())
                    .set(BarMerchantApplyDO::getCreditCodeMask, locked.getCreditCodeMask())
                    .set(BarMerchantApplyDO::getLegalNameEnc, locked.getLegalNameEnc())
                    .set(BarMerchantApplyDO::getLegalNameMask, locked.getLegalNameMask())
                    .set(BarMerchantApplyDO::getLegalIdNoEnc, locked.getLegalIdNoEnc())
                    .set(BarMerchantApplyDO::getLegalIdMask, locked.getLegalIdMask())
                    .set(BarMerchantApplyDO::getBankNoEnc, locked.getBankNoEnc())
                    .set(BarMerchantApplyDO::getBankNoMask, locked.getBankNoMask())
                    .set(BarMerchantApplyDO::getBankName, locked.getBankName())
                    .set(BarMerchantApplyDO::getPrecheckStatus, BarMerchantApplyDO.PRECHECK_NONE)
                    .set(BarMerchantApplyDO::getPrecheckJson, null)
                    .set(BarMerchantApplyDO::getRejectReason, null)
                    .set(BarMerchantApplyDO::getSignUrl, null)
                    .set(BarMerchantApplyDO::getChannelApplyNo, null)
                    .set(BarMerchantApplyDO::getStatus, BarMerchantApplyDO.STATUS_DRAFT)
                    .set(BarMerchantApplyDO::getVersion, nextVer));
            return locked;
        }
        BarMerchantApplyDO created = new BarMerchantApplyDO();
        created.setTenantId(tenantId);
        created.setApplyNo(newApplyNo());
        created.setPrecheckStatus(BarMerchantApplyDO.PRECHECK_NONE);
        created.setStatus(BarMerchantApplyDO.STATUS_DRAFT);
        created.setVersion(1);
        applyFields(tenantId, created, reqCh != null ? reqCh : "agg_primary", reqCfgKey != null ? reqCfgKey : "default", req);
        applyMapper.insert(created);
        return created;
    }

    /** 境内 OCR+规则预审（仅允许草稿/驳回态，乐观锁 CAS 绑定 version，彻底杜绝并发改资料绕过预审） */
    public PrecheckResult precheck(Long tenantId) {
        BarMerchantApplyDO row = applyMapper.selectLatestByTenant(tenantId);
        if (row == null || !tenantId.equals(row.getTenantId())) {
            throw exception(MERCHANT_APPLY_NOT_EXISTS);
        }
        if (!Integer.valueOf(BarMerchantApplyDO.STATUS_DRAFT).equals(row.getStatus())
                && !Integer.valueOf(BarMerchantApplyDO.STATUS_REJECTED).equals(row.getStatus())) {
            throw exception(MERCHANT_APPLY_STATUS_INVALID);
        }
        final int snapVersion = row.getVersion() == null ? 1 : row.getVersion();

        List<CheckItem> checks = new ArrayList<>();
        checkFile(checks, "营业执照", row.getLicenseFileId(), tenantId, "license");
        checkFile(checks, "法人身份证人像面", row.getIdFrontFileId(), tenantId, "id_front");
        checkFile(checks, "法人身份证国徽面", row.getIdBackFileId(), tenantId, "id_back");
        checkFile(checks, "结算银行卡", row.getBankCardFileId(), tenantId, "bank_card");
        checkFile(checks, "门店门头照", row.getStoreFrontFileId(), tenantId, "store_front");

        if (row.getMerchantName() == null || row.getMerchantName().trim().length() < 2) {
            checks.add(new CheckItem("merchantName", "FAIL", "请填写营业执照上的商户名称"));
        } else {
            checks.add(new CheckItem("merchantName", "PASS", "商户主体名称完整"));
        }

        String credit = sensitiveFileService.decryptText(tenantId, "creditCode", row.getCreditCodeEnc());
        if (credit == null || !credit.matches("^[0-9A-HJ-NPQRTUWXY]{18}$")) {
            checks.add(new CheckItem("creditCode", "FAIL", "统一社会信用代码须为 18 位有效编码"));
        } else {
            checks.add(new CheckItem("creditCode", "PASS", "统一社会信用代码格式通过"));
        }

        String legalName = sensitiveFileService.decryptText(tenantId, "legalName", row.getLegalNameEnc());
        if (legalName == null || legalName.trim().length() < 2) {
            checks.add(new CheckItem("legalName", "FAIL", "请填写法人真实姓名"));
        } else {
            checks.add(new CheckItem("legalName", "PASS", "法人姓名校验通过"));
        }

        String idNo = sensitiveFileService.decryptText(tenantId, "legalIdNo", row.getLegalIdNoEnc());
        if (!isValidCnIdCard(idNo)) {
            checks.add(new CheckItem("legalIdNo", "FAIL", "法人 18 位身份证号格式或校验位不正确"));
        } else {
            checks.add(new CheckItem("legalIdNo", "PASS", "身份证号校验位通过"));
        }

        String bankNo = sensitiveFileService.decryptText(tenantId, "bankNo", row.getBankNoEnc());
        if (bankNo == null || !bankNo.matches("^\\d{15,19}$")) {
            checks.add(new CheckItem("bankNo", "FAIL", "结算银行卡号须为 15–19 位纯数字"));
        } else {
            checks.add(new CheckItem("bankNo", "PASS", "银行卡号位数格式通过"));
        }

        boolean passed = checks.stream().noneMatch(c -> "FAIL".equals(c.status()));
        int preStatus = passed ? BarMerchantApplyDO.PRECHECK_PASS : BarMerchantApplyDO.PRECHECK_FIX;
        String json = JsonUtils.toJsonString(checks);

        int updatedRows = applyMapper.update(null, new LambdaUpdateWrapper<BarMerchantApplyDO>()
                .eq(BarMerchantApplyDO::getId, row.getId())
                .eq(BarMerchantApplyDO::getTenantId, tenantId)
                .eq(BarMerchantApplyDO::getVersion, snapVersion)
                .in(BarMerchantApplyDO::getStatus, List.of(BarMerchantApplyDO.STATUS_DRAFT, BarMerchantApplyDO.STATUS_REJECTED))
                .set(BarMerchantApplyDO::getPrecheckStatus, preStatus)
                .set(BarMerchantApplyDO::getPrecheckJson, json)
                .set(BarMerchantApplyDO::getVersion, snapVersion + 1));
        if (updatedRows != 1) {
            throw exception(MERCHANT_APPLY_STATUS_INVALID);
        }

        PrecheckResult res = new PrecheckResult();
        res.setApplyId(row.getId());
        res.setPassed(passed);
        res.setPrecheckStatus(preStatus);
        res.setChecks(checks);
        return res;
    }

    /** 提交通道进件（单店分布式互斥锁 + 乐观版本号核验，杜绝重复进件与状态倒退） */
    public ApplyDetailVO submit(Long tenantId) {
        String lockToken = acquireSubmitLock(tenantId);
        if (lockToken == null) {
            throw exception(MERCHANT_APPLY_STATUS_INVALID);
        }
        try {
            BarMerchantApplyDO snap = applyMapper.selectLatestByTenant(tenantId);
            if (snap == null || !tenantId.equals(snap.getTenantId())) {
                throw exception(MERCHANT_APPLY_NOT_EXISTS);
            }
            if (Integer.valueOf(BarMerchantApplyDO.STATUS_APPROVED).equals(snap.getStatus())
                    || Integer.valueOf(BarMerchantApplyDO.STATUS_NEED_LEGAL_SIGN).equals(snap.getStatus())
                    || Integer.valueOf(BarMerchantApplyDO.STATUS_SUBMITTED).equals(snap.getStatus())) {
                return toMaskedVO(snap);
            }
            if (!Integer.valueOf(BarMerchantApplyDO.PRECHECK_PASS).equals(snap.getPrecheckStatus())) {
                throw exception(MERCHANT_APPLY_PRECHECK_FAILED);
            }
            final int lockedVersion = snap.getVersion() == null ? 1 : snap.getVersion();
            BarPayMerchantApplyProvider provider = findProviderStrict(snap.getChannelCode());

            BarPayMerchantApplyProvider.SubmitResult sr = provider.submit(new BarPayMerchantApplyProvider.SubmitReq(
                    snap.getApplyNo(),
                    tenantId,
                    snap.getConfigKey(),
                    snap.getMerchantName(),
                    sensitiveFileService.decryptText(tenantId, "creditCode", snap.getCreditCodeEnc()),
                    sensitiveFileService.decryptText(tenantId, "legalName", snap.getLegalNameEnc()),
                    sensitiveFileService.decryptText(tenantId, "legalIdNo", snap.getLegalIdNoEnc()),
                    sensitiveFileService.decryptText(tenantId, "bankNo", snap.getBankNoEnc()),
                    snap.getBankName()));

            // Helium P2-4：submit 通道响应严禁无 subMchId 直跳 APPROVED，只允许 SUBMITTED(1)/NEED_LEGAL_SIGN(2)/REJECTED(4)
            if (sr.status() != BarMerchantApplyDO.STATUS_SUBMITTED
                    && sr.status() != BarMerchantApplyDO.STATUS_NEED_LEGAL_SIGN
                    && sr.status() != BarMerchantApplyDO.STATUS_REJECTED) {
                throw exception(MERCHANT_APPLY_STATUS_INVALID);
            }
            String nextSignUrl = sr.status() == BarMerchantApplyDO.STATUS_NEED_LEGAL_SIGN ? sr.signUrl() : null;

            BarMerchantApplyDO updated = txTemplate().execute(tx -> {
                BarMerchantApplyDO locked = applyMapper.selectByIdForUpdate(snap.getId());
                if (locked == null || !tenantId.equals(locked.getTenantId())) {
                    throw exception(MERCHANT_APPLY_NOT_EXISTS);
                }
                if (Integer.valueOf(BarMerchantApplyDO.STATUS_APPROVED).equals(locked.getStatus())) {
                    return locked;
                }
                int curVer = locked.getVersion() == null ? 1 : locked.getVersion();
                if (curVer != lockedVersion
                        || (!Integer.valueOf(BarMerchantApplyDO.STATUS_DRAFT).equals(locked.getStatus())
                        && !Integer.valueOf(BarMerchantApplyDO.STATUS_REJECTED).equals(locked.getStatus()))
                        || !Integer.valueOf(BarMerchantApplyDO.PRECHECK_PASS).equals(locked.getPrecheckStatus())) {
                    throw exception(MERCHANT_APPLY_STATUS_INVALID);
                }
                locked.setChannelApplyNo(sr.channelApplyNo());
                locked.setStatus(sr.status());
                locked.setSignUrl(nextSignUrl);
                locked.setRejectReason(sr.rejectReason());
                locked.setVersion(curVer + 1);
                // Helium P1-3：显式 LambdaUpdateWrapper 确保 NULL 字段真正落库
                applyMapper.update(null, new LambdaUpdateWrapper<BarMerchantApplyDO>()
                        .eq(BarMerchantApplyDO::getId, locked.getId())
                        .eq(BarMerchantApplyDO::getTenantId, tenantId)
                        .set(BarMerchantApplyDO::getChannelApplyNo, sr.channelApplyNo())
                        .set(BarMerchantApplyDO::getStatus, sr.status())
                        .set(BarMerchantApplyDO::getSignUrl, nextSignUrl)
                        .set(BarMerchantApplyDO::getRejectReason, sr.rejectReason())
                        .set(BarMerchantApplyDO::getVersion, curVer + 1));
                return locked;
            });
            log.info("[支付进件] 门店={} 进件单={} 已提交通道={} 状态={}", tenantId, updated.getApplyNo(), updated.getChannelCode(), updated.getStatus());
            return toMaskedVO(updated);
        } finally {
            releaseSubmitLock(tenantId, lockToken);
        }
    }

    public ApplyDetailVO syncStatus(Long tenantId) {
        BarMerchantApplyDO row = applyMapper.selectLatestByTenant(tenantId);
        if (row == null || !tenantId.equals(row.getTenantId())) {
            throw exception(MERCHANT_APPLY_NOT_EXISTS);
        }
        // Helium P2-5：终态/草稿/驳回态直接早退，不白调上游
        if (row.getChannelApplyNo() == null || row.getChannelApplyNo().isBlank()
                || Integer.valueOf(BarMerchantApplyDO.STATUS_APPROVED).equals(row.getStatus())
                || Integer.valueOf(BarMerchantApplyDO.STATUS_DRAFT).equals(row.getStatus())
                || Integer.valueOf(BarMerchantApplyDO.STATUS_REJECTED).equals(row.getStatus())) {
            return toMaskedVO(row);
        }
        final String expectedChNo = row.getChannelApplyNo();
        BarPayMerchantApplyProvider provider = findProviderStrict(row.getChannelCode());
        BarPayMerchantApplyProvider.QueryResult qr = provider.queryStatus(expectedChNo, row.getConfigKey());
        return applyApprovalOrUpdate(row.getId(), expectedChNo, qr.status(), qr.signUrl(), qr.subMchId(), qr.channelAppId(), qr.rejectReason());
    }

    /** 平台确认通道过审（仅允许已预审且已提交待审/待法人签名的单据，绝不从草稿/驳回强跳激活路由） */
    public ApplyDetailVO platformApprove(Long applyId, String subMchId, String channelAppId) {
        if (applyId == null || subMchId == null || subMchId.isBlank()) {
            throw exception(PAY_ROUTE_SUB_MCH_REQUIRED);
        }
        BarMerchantApplyDO row = applyMapper.selectById(applyId);
        if (row == null) {
            throw exception(MERCHANT_APPLY_NOT_EXISTS);
        }
        boolean inReview = Integer.valueOf(BarMerchantApplyDO.STATUS_SUBMITTED).equals(row.getStatus())
                || Integer.valueOf(BarMerchantApplyDO.STATUS_NEED_LEGAL_SIGN).equals(row.getStatus());
        if (row.getChannelApplyNo() == null || row.getChannelApplyNo().isBlank()
                || !inReview
                || !Integer.valueOf(BarMerchantApplyDO.PRECHECK_PASS).equals(row.getPrecheckStatus())) {
            throw exception(MERCHANT_APPLY_STATUS_INVALID);
        }
        if (mockProvider != null && mockProvider.channelCode().equalsIgnoreCase(row.getChannelCode())) {
            mockProvider.simulateApprove(row.getChannelApplyNo(), subMchId.trim(), channelAppId);
        }
        return applyApprovalOrUpdate(applyId, row.getChannelApplyNo(), BarMerchantApplyDO.STATUS_APPROVED,
                null, subMchId.trim(), channelAppId, null);
    }

    private ApplyDetailVO applyApprovalOrUpdate(Long applyId, String expectedChannelApplyNo, int nextStatus,
                                                String signUrl, String subMchId, String channelAppId, String rejectReason) {
        if (nextStatus != BarMerchantApplyDO.STATUS_SUBMITTED
                && nextStatus != BarMerchantApplyDO.STATUS_NEED_LEGAL_SIGN
                && nextStatus != BarMerchantApplyDO.STATUS_APPROVED
                && nextStatus != BarMerchantApplyDO.STATUS_REJECTED) {
            throw exception(MERCHANT_APPLY_STATUS_INVALID);
        }
        BarMerchantApplyDO saved = txTemplate().execute(tx -> {
            BarMerchantApplyDO locked = applyMapper.selectByIdForUpdate(applyId);
            if (locked == null) {
                throw exception(MERCHANT_APPLY_NOT_EXISTS);
            }
            if (Integer.valueOf(BarMerchantApplyDO.STATUS_APPROVED).equals(locked.getStatus())) {
                return locked;
            }
            // Helium P0-2 状态机硬守卫：仅允许 SUBMITTED(1) 或 NEED_LEGAL_SIGN(2) 且预审通过且 channelApplyNo 匹配才允许流转
            boolean inReview = Integer.valueOf(BarMerchantApplyDO.STATUS_SUBMITTED).equals(locked.getStatus())
                    || Integer.valueOf(BarMerchantApplyDO.STATUS_NEED_LEGAL_SIGN).equals(locked.getStatus());
            if (!inReview
                    || !Integer.valueOf(BarMerchantApplyDO.PRECHECK_PASS).equals(locked.getPrecheckStatus())
                    || !Objects.equals(expectedChannelApplyNo, locked.getChannelApplyNo())) {
                throw exception(MERCHANT_APPLY_STATUS_INVALID);
            }
            int nextVer = (locked.getVersion() == null ? 1 : locked.getVersion()) + 1;
            locked.setStatus(nextStatus);
            locked.setRejectReason(rejectReason);
            locked.setVersion(nextVer);
            if (nextStatus == BarMerchantApplyDO.STATUS_APPROVED) {
                if (subMchId == null || subMchId.isBlank()) {
                    throw exception(PAY_ROUTE_SUB_MCH_REQUIRED);
                }
                // Helium P1-3 / P2-14：过审显式清空 signUrl 防止双卡冲突
                locked.setSignUrl(null);
                locked.setSubMchId(subMchId.trim());
                locked.setChannelAppId(channelAppId == null || channelAppId.isBlank() ? null : channelAppId.trim());
                BarPayChannelRouteService.SaveReq routeReq = new BarPayChannelRouteService.SaveReq();
                routeReq.setTenantId(locked.getTenantId());
                routeReq.setRouteScene(BarPayMerchantRouteDO.SCENE_DEFAULT);
                routeReq.setChannelCode(locked.getChannelCode());
                routeReq.setConfigKey(locked.getConfigKey());
                routeReq.setSubMchId(locked.getSubMchId());
                routeReq.setChannelAppId(locked.getChannelAppId());
                routeReq.setStatus(BarPayMerchantRouteDO.STATUS_ENABLED);
                routeReq.setRemark("进件单 " + locked.getApplyNo() + " 过审自动激活");
                routeService.saveRoute(routeReq);
            } else if (nextStatus == BarMerchantApplyDO.STATUS_NEED_LEGAL_SIGN) {
                if (signUrl != null && !signUrl.isBlank()) {
                    locked.setSignUrl(signUrl);
                }
            } else {
                // 非待法人签约态（如 REJECTED / SUBMITTED）显式清掉旧 signUrl
                locked.setSignUrl(null);
            }
            // Helium P1-3：显式 LambdaUpdateWrapper 确保 sign_url=NULL / reject_reason=NULL / channel_app_id=NULL 真正持久化至 MySQL
            applyMapper.update(null, new LambdaUpdateWrapper<BarMerchantApplyDO>()
                    .eq(BarMerchantApplyDO::getId, locked.getId())
                    .eq(BarMerchantApplyDO::getTenantId, locked.getTenantId())
                    .set(BarMerchantApplyDO::getStatus, locked.getStatus())
                    .set(BarMerchantApplyDO::getRejectReason, locked.getRejectReason())
                    .set(BarMerchantApplyDO::getSignUrl, locked.getSignUrl())
                    .set(BarMerchantApplyDO::getSubMchId, locked.getSubMchId())
                    .set(BarMerchantApplyDO::getChannelAppId, locked.getChannelAppId())
                    .set(BarMerchantApplyDO::getVersion, nextVer));
            return locked;
        });
        log.info("[支付进件] 进件单={} 状态更新为 {} 门店={}", saved.getApplyNo(), saved.getStatus(), saved.getTenantId());
        return toMaskedVO(saved);
    }

    private void checkFile(List<CheckItem> checks, String label, Long fileId, Long tenantId, String bizType) {
        if (fileId == null) {
            checks.add(new CheckItem(bizType, "FAIL", "缺少" + label + "照片"));
            return;
        }
        try {
            BarSensitiveFileDO meta = sensitiveFileService.requireOwnedMeta(fileId, tenantId, bizType);
            if (meta == null || meta.getSizeBytes() == null || meta.getSizeBytes() < 64) {
                checks.add(new CheckItem(bizType, "FAIL", label + "照片模糊或异常，请重拍"));
            } else {
                checks.add(new CheckItem(bizType, "PASS", label + "已加密归档且清晰度通过"));
            }
        } catch (Exception e) {
            checks.add(new CheckItem(bizType, "FAIL", label + "文件无效，请重新上传"));
        }
    }

    private void applyFields(Long tenantId, BarMerchantApplyDO target, String ch, String cfgKey, SaveApplyReq req) {
        target.setChannelCode(ch);
        target.setConfigKey(cfgKey);
        if (req.getLicenseFileId() != null) target.setLicenseFileId(req.getLicenseFileId());
        if (req.getIdFrontFileId() != null) target.setIdFrontFileId(req.getIdFrontFileId());
        if (req.getIdBackFileId() != null) target.setIdBackFileId(req.getIdBackFileId());
        if (req.getBankCardFileId() != null) target.setBankCardFileId(req.getBankCardFileId());
        if (req.getStoreFrontFileId() != null) target.setStoreFrontFileId(req.getStoreFrontFileId());
        // Helium P1-6：非空非空白才覆盖，二次进入仅补图绝不抹空已有商户名与开户行
        if (req.getMerchantName() != null && !req.getMerchantName().isBlank()) {
            target.setMerchantName(cut(req.getMerchantName(), 128));
        }
        if (req.getCreditCode() != null && !req.getCreditCode().isBlank()) {
            String cc = req.getCreditCode().trim().toUpperCase(Locale.ROOT);
            target.setCreditCodeEnc(sensitiveFileService.encryptText(tenantId, "creditCode", cc));
            target.setCreditCodeMask(BarSensitiveFileService.maskCreditCode(cc));
        }
        if (req.getLegalName() != null && !req.getLegalName().isBlank()) {
            String ln = req.getLegalName().trim();
            target.setLegalNameEnc(sensitiveFileService.encryptText(tenantId, "legalName", ln));
            target.setLegalNameMask(BarSensitiveFileService.maskName(ln));
        }
        if (req.getLegalIdNo() != null && !req.getLegalIdNo().isBlank()) {
            String id = req.getLegalIdNo().trim().toUpperCase(Locale.ROOT);
            target.setLegalIdNoEnc(sensitiveFileService.encryptText(tenantId, "legalIdNo", id));
            target.setLegalIdMask(BarSensitiveFileService.maskIdNo(id));
        }
        if (req.getBankNo() != null && !req.getBankNo().isBlank()) {
            String bn = req.getBankNo().replaceAll("\\s+", "");
            target.setBankNoEnc(sensitiveFileService.encryptText(tenantId, "bankNo", bn));
            target.setBankNoMask(BarSensitiveFileService.maskBankNo(bn));
        }
        if (req.getBankName() != null && !req.getBankName().isBlank()) {
            target.setBankName(cut(req.getBankName(), 128));
        }
    }

    /** Helium P1-3：严禁静默回退 providers.get(0)，未精确匹配 channelCode 直接抛 PAY_CHANNEL_UNKNOWN */
    private BarPayMerchantApplyProvider findProviderStrict(String channelCode) {
        if (channelCode != null && providers != null) {
            for (BarPayMerchantApplyProvider p : providers) {
                if (p.channelCode().equalsIgnoreCase(channelCode.trim())) {
                    return p;
                }
            }
        }
        throw exception(PAY_CHANNEL_UNKNOWN);
    }

    private String acquireSubmitLock(Long tenantId) {
        String token = UUID.randomUUID().toString();
        String key = "bar:kyc:submit:" + tenantId;
        if (stringRedisTemplate != null) {
            try {
                Boolean ok = stringRedisTemplate.opsForValue().setIfAbsent(key, token, Duration.ofSeconds(60));
                return Boolean.TRUE.equals(ok) ? token : null;
            } catch (Exception ignored) {
            }
        }
        return localSubmitLocks.add(tenantId) ? ("local:" + token) : null;
    }

    private void releaseSubmitLock(Long tenantId, String token) {
        if (token == null) return;
        if (token.startsWith("local:")) {
            localSubmitLocks.remove(tenantId);
            return;
        }
        try {
            if (stringRedisTemplate != null) {
                stringRedisTemplate.execute(UNLOCK_LUA, List.of("bar:kyc:submit:" + tenantId), token);
            }
        } catch (Exception ignored) {
        }
    }

    public static boolean isValidCnIdCard(String id) {
        if (id == null || !id.matches("^[1-9]\\d{5}(19|20)\\d{2}(0[1-9]|1[0-2])(0[1-9]|[12]\\d|3[01])\\d{3}[0-9Xx]$")) {
            return false;
        }
        int[] weights = {7, 9, 10, 5, 8, 4, 2, 1, 6, 3, 7, 9, 10, 5, 8, 4, 2};
        char[] checkCodes = {'1', '0', 'X', '9', '8', '7', '6', '5', '4', '3', '2'};
        int sum = 0;
        for (int i = 0; i < 17; i++) {
            sum += (id.charAt(i) - '0') * weights[i];
        }
        return Character.toUpperCase(id.charAt(17)) == checkCodes[sum % 11];
    }

    private ApplyDetailVO toMaskedVO(BarMerchantApplyDO r) {
        ApplyDetailVO vo = new ApplyDetailVO();
        vo.setId(r.getId());
        vo.setTenantId(r.getTenantId());
        vo.setApplyNo(r.getApplyNo());
        vo.setChannelCode(r.getChannelCode());
        vo.setConfigKey(r.getConfigKey());
        vo.setLicenseFileId(r.getLicenseFileId());
        vo.setIdFrontFileId(r.getIdFrontFileId());
        vo.setIdBackFileId(r.getIdBackFileId());
        vo.setBankCardFileId(r.getBankCardFileId());
        vo.setStoreFrontFileId(r.getStoreFrontFileId());
        vo.setMerchantName(r.getMerchantName());
        vo.setCreditCodeMask(r.getCreditCodeMask());
        vo.setLegalNameMask(r.getLegalNameMask());
        vo.setLegalIdMask(r.getLegalIdMask());
        vo.setBankNoMask(r.getBankNoMask());
        vo.setBankName(r.getBankName());
        vo.setPrecheckStatus(r.getPrecheckStatus());
        vo.setPrecheckJson(r.getPrecheckJson());
        vo.setChannelApplyNo(r.getChannelApplyNo());
        vo.setStatus(r.getStatus());
        vo.setSignUrl(r.getSignUrl());
        vo.setRejectReason(r.getRejectReason());
        vo.setSubMchId(r.getSubMchId());
        vo.setUpdateTime(r.getUpdateTime());
        return vo;
    }

    private static String newApplyNo() {
        byte[] b = new byte[10];
        RNG.nextBytes(b);
        return "MA" + HexFormat.of().withUpperCase().formatHex(b);
    }

    private static String cut(String s, int max) {
        if (s == null || s.isBlank()) return null;
        String t = s.trim();
        return t.length() > max ? t.substring(0, max) : t;
    }

    public record CheckItem(String field, String status, String message) {}

    @Data
    public static class SaveApplyReq {
        @Size(max = 32)
        private String channelCode;
        @Size(max = 32)
        private String configKey;
        private Long licenseFileId;
        private Long idFrontFileId;
        private Long idBackFileId;
        private Long bankCardFileId;
        private Long storeFrontFileId;
        @Size(max = 128)
        private String merchantName;
        @Size(max = 32)
        private String creditCode;
        @Size(max = 32)
        private String legalName;
        @Size(max = 32)
        private String legalIdNo;
        @Size(max = 32)
        private String bankNo;
        @Size(max = 128)
        private String bankName;
    }

    @Data
    public static class PrecheckResult {
        private Long applyId;
        private boolean passed;
        private int precheckStatus;
        private List<CheckItem> checks;
    }

    @Data
    public static class ApplyDetailVO {
        private Long id;
        private Long tenantId;
        private String applyNo;
        private String channelCode;
        private String configKey;
        private Long licenseFileId;
        private Long idFrontFileId;
        private Long idBackFileId;
        private Long bankCardFileId;
        private Long storeFrontFileId;
        private String merchantName;
        private String creditCodeMask;
        private String legalNameMask;
        private String legalIdMask;
        private String bankNoMask;
        private String bankName;
        private Integer precheckStatus;
        private String precheckJson;
        private String channelApplyNo;
        private Integer status;
        private String signUrl;
        private String rejectReason;
        private String subMchId;
        private LocalDateTime updateTime;
    }

    @Data
    public static class PlatformApplySummaryVO {
        private Long id;
        private Long tenantId;
        private String shopName;
        private String applyNo;
        private String channelCode;
        private String configKey;
        private String merchantName;
        private String creditCodeMask;
        private String legalNameMask;
        private String legalIdMask;
        private String bankNoMask;
        private String bankName;
        private Integer precheckStatus;
        private String channelApplyNo;
        private Integer status;
        private String signUrl;
        private String rejectReason;
        private String subMchId;
        private LocalDateTime updateTime;
    }

    @Data
    @lombok.EqualsAndHashCode(callSuper = true)
    public static class PlatformApplyDetailVO extends ApplyDetailVO {
        private String shopName;
        private String channelAppId;
        private String licenseViewUrl;
        private String idFrontViewUrl;
        private String idBackViewUrl;
        private String bankCardViewUrl;
        private String storeFrontViewUrl;
    }
}
