package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarSensitiveFileDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarSensitiveFileMapper;
import cn.iocoder.yudao.module.infra.framework.file.core.utils.FileTypeUtils;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 1.0.0 Batch 4 加固（7A + Helium P1-4/P1-5/P2-15）：支付进件敏感证照私有加密存储服务。
 * - 密钥用途严格分离（AES-256-GCM 密钥与 HMAC URL 签名密钥独立派生）+ GCM AAD 绑定 tenantId:bizType 防跨租户/跨列搬运；
 * - 仅 local 允许开发兜底密钥，tiyan 与生产统一 fail-closed 强制注入独立 >=32 位 BARPOS_SENSITIVE_AES_KEY；
 * - 单店上传每小时 <= 30 张且未清理留存 <= 50 张，定时清理过期与 24h 未挂进件单的孤儿文件防撑爆 DB。
 */
@Slf4j
@Service
public class BarSensitiveFileService {

    public static final int MAX_BYTES = 5 * 1024 * 1024;
    public static final int MAX_HOURLY_UPLOADS_PER_SHOP = 30;
    public static final int MAX_ACTIVE_FILES_PER_SHOP = 50;
    public static final long SIGNED_TTL_SECONDS = 120L;
    public static final Set<String> ALLOWED_BIZ_TYPES = Set.of(
            "license", "id_front", "id_back", "bank_card", "store_front");
    private static final Set<String> ALLOWED_MIMES = Set.of(
            "image/jpeg", "image/png", "image/webp");
    private static final SecureRandom RNG = new SecureRandom();
    private static final String DEV_FALLBACK_SEED = "1kb-local-dev-only-sensitive-aes-256-gcm-seed-v1";

    private static final String PURGE_LOCK_KEY = "bar:job:sensitive-file-purge";
    private static final DefaultRedisScript<Long> UNLOCK_LUA = new DefaultRedisScript<>(
            "if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('DEL', KEYS[1]) else return 0 end",
            Long.class);

    private static final DefaultRedisScript<Long> INCR_EXPIRE_LUA = new DefaultRedisScript<>(
            "local n = redis.call('INCR', KEYS[1]) "
                    + "if n == 1 or redis.call('TTL', KEYS[1]) < 0 then redis.call('EXPIRE', KEYS[1], tonumber(ARGV[1])) end "
                    + "return n",
            Long.class);

    @Value("${BARPOS_SENSITIVE_AES_KEY:}")
    private String configuredKey;

    @Resource
    private Environment environment;
    @Resource
    private BarSensitiveFileMapper sensitiveFileMapper;
    @Resource
    private StringRedisTemplate stringRedisTemplate;
    @Resource
    private JdbcTemplate jdbcTemplate;

    public record UploadResult(Long fileId, String bizType, String mime, int sizeBytes, String signedViewUrl) {}
    public record DecryptedFile(String mime, byte[] bytes) {}

    public UploadResult upload(Long tenantId, String bizType, byte[] rawBytes) {
        if (tenantId == null || tenantId <= 1L) {
            throw exception(SENSITIVE_FILE_DENIED);
        }
        String bt = bizType == null ? "" : bizType.trim().toLowerCase();
        if (!ALLOWED_BIZ_TYPES.contains(bt)) {
            throw exception(SENSITIVE_FILE_TYPE_INVALID);
        }
        if (rawBytes == null || rawBytes.length == 0) {
            throw exception(SENSITIVE_FILE_TYPE_INVALID);
        }
        if (rawBytes.length > MAX_BYTES) {
            throw exception(SENSITIVE_FILE_TOO_BIG);
        }
        String mime = FileTypeUtils.getMineType(rawBytes);
        if (mime == null || !ALLOWED_MIMES.contains(mime)) {
            throw exception(SENSITIVE_FILE_TYPE_INVALID);
        }
        enforceUploadQuota(tenantId);
        byte[] iv = new byte[12];
        RNG.nextBytes(iv);
        byte[] cipher = aesGcmEncrypt(rawBytes, iv, fileAad(tenantId, bt));

        BarSensitiveFileDO row = new BarSensitiveFileDO();
        row.setTenantId(tenantId);
        row.setBizType(bt);
        row.setMime(mime);
        row.setSizeBytes(rawBytes.length);
        row.setSha256(sha256Hex(rawBytes));
        row.setCipherContent(cipher);
        row.setIvB64(Base64.getEncoder().encodeToString(iv));
        row.setUploadedBy(SecurityFrameworkUtils.getLoginUserId() == null ? 0L : SecurityFrameworkUtils.getLoginUserId());
        row.setRetainUntil(LocalDateTime.now().plusDays(90));
        row.setPurged(0);
        sensitiveFileMapper.insert(row);
        return new UploadResult(row.getId(), bt, mime, rawBytes.length, issueSignedViewUrl(row.getId(), tenantId));
    }

    private void enforceUploadQuota(Long tenantId) {
        if (stringRedisTemplate != null) {
            try {
                Long n = stringRedisTemplate.execute(INCR_EXPIRE_LUA,
                        List.of("bar:kyc:up:" + tenantId), String.valueOf(3600));
                if (n != null && n > MAX_HOURLY_UPLOADS_PER_SHOP) {
                    throw exception(PHOTO_TOO_MANY);
                }
            } catch (cn.iocoder.yudao.framework.common.exception.ServiceException se) {
                throw se;
            } catch (Exception e) {
                log.warn("[敏感证照上传] Redis 频控异常降级为库内上限校验 tenantId={}: {}", tenantId, e.getMessage());
            }
        }
        Long active = sensitiveFileMapper.selectCount(new LambdaQueryWrapperX<BarSensitiveFileDO>()
                .eq(BarSensitiveFileDO::getTenantId, tenantId)
                .eq(BarSensitiveFileDO::getPurged, 0));
        if (active != null && active >= MAX_ACTIVE_FILES_PER_SHOP) {
            throw exception(PHOTO_TOO_MANY);
        }
    }

    public BarSensitiveFileDO requireOwnedMeta(Long fileId, Long tenantId, String expectedBizType) {
        if (fileId == null || tenantId == null) {
            return null;
        }
        BarSensitiveFileDO meta = sensitiveFileMapper.selectMetaById(fileId);
        if (meta == null || !tenantId.equals(meta.getTenantId()) || Integer.valueOf(1).equals(meta.getPurged())) {
            throw exception(SENSITIVE_FILE_DENIED);
        }
        if (expectedBizType != null && !expectedBizType.equals(meta.getBizType())) {
            throw exception(SENSITIVE_FILE_TYPE_INVALID);
        }
        return meta;
    }

    public String issueSignedViewUrl(Long fileId, Long tenantId) {
        if (fileId == null || tenantId == null) {
            return null;
        }
        long exp = Instant.now().getEpochSecond() + SIGNED_TTL_SECONDS;
        String sig = hmacSign(fileId + ":" + tenantId + ":" + exp);
        return "/bar/kyc/file-view?id=" + fileId + "&tid=" + tenantId + "&exp=" + exp + "&sig=" + sig;
    }

    public DecryptedFile loadBySignedToken(Long fileId, Long tenantId, long exp, String sig) {
        if (fileId == null || tenantId == null || sig == null || sig.isBlank()) {
            throw exception(SENSITIVE_FILE_DENIED);
        }
        if (Instant.now().getEpochSecond() > exp) {
            throw exception(SENSITIVE_FILE_DENIED);
        }
        String expected = hmacSign(fileId + ":" + tenantId + ":" + exp);
        if (!MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), sig.trim().getBytes(StandardCharsets.UTF_8))) {
            throw exception(SENSITIVE_FILE_DENIED);
        }
        BarSensitiveFileDO row = sensitiveFileMapper.selectById(fileId);
        if (row == null || !tenantId.equals(row.getTenantId()) || Integer.valueOf(1).equals(row.getPurged())
                || row.getCipherContent() == null || row.getIvB64() == null) {
            throw exception(SENSITIVE_FILE_NOT_EXISTS);
        }
        byte[] iv = Base64.getDecoder().decode(row.getIvB64());
        byte[] plain = aesGcmDecrypt(row.getCipherContent(), iv, fileAad(row.getTenantId(), row.getBizType()));
        return new DecryptedFile(row.getMime(), plain);
    }

    /** 结构化敏感字段（绑定 tenantId:fieldName AAD，防跨店/跨列密文搬运） */
    public String encryptText(Long tenantId, String fieldName, String plain) {
        if (plain == null || plain.isBlank()) {
            return null;
        }
        byte[] iv = new byte[12];
        RNG.nextBytes(iv);
        byte[] cipher = aesGcmEncrypt(plain.trim().getBytes(StandardCharsets.UTF_8), iv, textAad(tenantId, fieldName));
        return "v2:" + Base64.getEncoder().encodeToString(iv) + ":" + Base64.getEncoder().encodeToString(cipher);
    }

    public String decryptText(Long tenantId, String fieldName, String enc) {
        if (enc == null || enc.isBlank()) {
            return null;
        }
        String[] parts = enc.split(":");
        if (parts.length != 3 || (!"v2".equals(parts[0]) && !"v1".equals(parts[0]))) {
            throw new IllegalStateException("敏感字段密文格式异常");
        }
        byte[] iv = Base64.getDecoder().decode(parts[1]);
        byte[] cipher = Base64.getDecoder().decode(parts[2]);
        byte[] aad = "v2".equals(parts[0]) ? textAad(tenantId, fieldName) : null;
        return new String(aesGcmDecrypt(cipher, iv, aad), StandardCharsets.UTF_8);
    }

    /** 每日 04:30 定时清空到期证照 + 超过 24h 未被任何进件单引用的孤儿证照（v1.3.3 加 Redis UUID+Lua 分布式锁防多实例并发） */
    @Scheduled(cron = "0 30 4 * * ?")
    public void purgeExpiredScheduled() {
        String token = tryPurgeLock();
        if (token == null) {
            return;
        }
        try {
            int n = sensitiveFileMapper.purgeExpired(LocalDateTime.now());
            int orphan = 0;
            try {
                orphan = jdbcTemplate.update(
                        "UPDATE bar_sensitive_file f SET f.cipher_content = NULL, f.purged = 1 "
                                + "WHERE f.purged = 0 AND f.create_time < ? "
                                + "AND NOT EXISTS (SELECT 1 FROM bar_merchant_apply a WHERE a.deleted = 0 AND a.tenant_id = f.tenant_id "
                                + "AND (a.license_file_id = f.id OR a.id_front_file_id = f.id OR a.id_back_file_id = f.id "
                                + "OR a.bank_card_file_id = f.id OR a.store_front_file_id = f.id))",
                        LocalDateTime.now().minusHours(24));
            } catch (Exception e) {
                log.warn("[敏感证照治理] 清理未引用孤儿证照异常: {}", e.getMessage());
            }
            if (n > 0 || orphan > 0) {
                log.info("[敏感证照治理] 已清空到期证照 {} 条、未引用孤儿证照 {} 条", n, orphan);
            }
        } finally {
            unlockPurge(token);
        }
    }

    private String tryPurgeLock() {
        String token = UUID.randomUUID().toString();
        try {
            if (stringRedisTemplate == null) {
                return token;
            }
            Boolean ok = stringRedisTemplate.opsForValue().setIfAbsent(PURGE_LOCK_KEY, token, Duration.ofSeconds(300));
            return Boolean.TRUE.equals(ok) ? token : null;
        } catch (Exception e) {
            log.warn("[敏感证照治理] 获取分布式锁异常（Fail-Closed 跳过）: {}", e.getMessage());
            return null;
        }
    }

    private void unlockPurge(String token) {
        try {
            if (stringRedisTemplate != null && token != null) {
                stringRedisTemplate.execute(UNLOCK_LUA, List.of(PURGE_LOCK_KEY), token);
            }
        } catch (Exception ignored) {
        }
    }

    public static String maskIdNo(String raw) {
        if (raw == null || raw.length() < 8) return "****";
        return raw.substring(0, 4) + "**********" + raw.substring(raw.length() - 4);
    }

    public static String maskBankNo(String raw) {
        if (raw == null || raw.length() < 8) return "****";
        return raw.substring(0, 4) + " **** **** " + raw.substring(raw.length() - 4);
    }

    public static String maskCreditCode(String raw) {
        if (raw == null || raw.length() < 8) return "****";
        return raw.substring(0, 4) + "**********" + raw.substring(raw.length() - 4);
    }

    public static String maskName(String raw) {
        if (raw == null || raw.isBlank()) return "*";
        String s = raw.trim();
        if (s.length() <= 1) return "*";
        return s.charAt(0) + "*".repeat(Math.max(1, s.length() - 1));
    }

    // ========== 密钥派生与用途隔离（Helium P1-5 + P2-15） ==========

    /** 启动期即校验主密钥：非纯 local 环境漏配 BARPOS_SENSITIVE_AES_KEY 直接拒绝启动 */
    @PostConstruct
    public void validateMasterKeyOnBoot() {
        resolveMasterSecret();
    }

    private String resolveMasterSecret() {
        String raw = configuredKey == null ? "" : configuredKey.trim();
        if (raw.length() < 32 || BarProdSecurityGuard.isPlaceholderValue(raw)) {
            // 仅纯 local 环境允许开发兜底；local,tiyan / local,prod / tiyan / prod 一律 fail-closed！
            String[] active = environment.getActiveProfiles();
            boolean isLocalOnly = active.length == 1 && "local".equalsIgnoreCase(active[0]);
            if (!isLocalOnly) {
                throw new IllegalStateException("非本机环境必须配置至少 32 位独立随机 BARPOS_SENSITIVE_AES_KEY（严禁使用模板占位符）");
            }
            return DEV_FALLBACK_SEED;
        }
        return raw;
    }

    private byte[] deriveKey(String purpose) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return md.digest((purpose + ":" + resolveMasterSecret()).getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] fileAad(Long tenantId, String bizType) {
        return ("file:" + tenantId + ":" + bizType).getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] textAad(Long tenantId, String fieldName) {
        return ("pii:" + tenantId + ":" + fieldName).getBytes(StandardCharsets.UTF_8);
    }

    private byte[] aesGcmEncrypt(byte[] plain, byte[] iv, byte[] aad) {
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(deriveKey("aes-256-gcm"), "AES"), new GCMParameterSpec(128, iv));
            if (aad != null) c.updateAAD(aad);
            return c.doFinal(plain);
        } catch (Exception e) {
            throw new IllegalStateException("敏感数据加密失败", e);
        }
    }

    private byte[] aesGcmDecrypt(byte[] cipher, byte[] iv, byte[] aad) {
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(deriveKey("aes-256-gcm"), "AES"), new GCMParameterSpec(128, iv));
            if (aad != null) c.updateAAD(aad);
            return c.doFinal(cipher);
        } catch (Exception e) {
            throw new IllegalStateException("敏感数据解密失败", e);
        }
    }

    private String hmacSign(String payload) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(deriveKey("url-hmac-sha256"), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
