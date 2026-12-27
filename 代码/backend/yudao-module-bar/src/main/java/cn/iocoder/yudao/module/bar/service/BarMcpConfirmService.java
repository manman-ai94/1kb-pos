package cn.iocoder.yudao.module.bar.service;

import cn.hutool.core.util.StrUtil;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.Resource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.MCP_CONFIRM_INVALID;

/**
 * 1.2.1 MCP 高危写操作二步确认服务（防误触、防重放、防参数篡改、防跨令牌劫持）：
 * - 第 1 步（Dry-Run 预演）：对 (toolName, 规范化排序参数) 计算 SHA-256 argsHash，签发一次性短效 confirmToken（默认 5 分钟，资金退款 2 分钟）。
 * - 第 2 步（确认执行）：Redis Lua 原子 GETDEL 读取并销毁，强制校验 tokenId / userId / tenantId / toolName 与 argsHash 常量时间一致。
 */
@Service
public class BarMcpConfirmService {

    private static final String REDIS_PREFIX = "bar:mcp:confirm:";
    private static final int LOCAL_MAX = 1024;
    private static final SecureRandom RNG = new SecureRandom();

    private static final DefaultRedisScript<String> GET_AND_DEL_LUA = new DefaultRedisScript<>(
            "local v = redis.call('GET', KEYS[1]) "
                    + "if v then redis.call('DEL', KEYS[1]) end "
                    + "return v",
            String.class);

    @Resource
    private StringRedisTemplate stringRedisTemplate;
    @Resource
    private ObjectMapper objectMapper;

    private final Map<String, LocalEntry> localFallback = new ConcurrentHashMap<>();

    public record ConfirmTicket(String confirmToken, int expiresInSeconds, String argsHash) {}

    private record StoredPayload(long tokenId, long userId, long tenantId, String toolName, String argsHash) {}

    private record LocalEntry(String json, long expireAtMillis) {}

    public ConfirmTicket issue(long tokenId, long userId, long tenantId, String toolName,
                               Map<String, Object> rawArgs, int ttlSeconds) {
        int safeTtl = Math.max(30, Math.min(600, ttlSeconds));
        String argsHash = computeArgsHash(toolName, rawArgs);
        byte[] rnd = new byte[18];
        RNG.nextBytes(rnd);
        String confirmToken = "cfm_" + Base64.getUrlEncoder().withoutPadding().encodeToString(rnd);

        StoredPayload payload = new StoredPayload(tokenId, userId, tenantId, toolName, argsHash);
        String json = toJson(payload);

        boolean storedInRedis = false;
        if (stringRedisTemplate != null) {
            try {
                stringRedisTemplate.opsForValue().set(REDIS_PREFIX + confirmToken, json, Duration.ofSeconds(safeTtl));
                storedInRedis = true;
            } catch (Exception ignored) {
            }
        }
        if (!storedInRedis) {
            cleanupLocal();
            if (localFallback.size() >= LOCAL_MAX) {
                localFallback.clear();
            }
            localFallback.put(confirmToken, new LocalEntry(json, System.currentTimeMillis() + safeTtl * 1000L));
        }
        return new ConfirmTicket(confirmToken, safeTtl, argsHash);
    }

    public void consume(String confirmToken, long tokenId, long userId, long tenantId,
                        String toolName, Map<String, Object> rawArgs) {
        String ct = StrUtil.trimToNull(confirmToken);
        if (ct == null || !ct.startsWith("cfm_")) {
            throw exception(MCP_CONFIRM_INVALID);
        }
        String json = null;
        if (stringRedisTemplate != null) {
            try {
                json = stringRedisTemplate.execute(GET_AND_DEL_LUA, List.of(REDIS_PREFIX + ct));
            } catch (Exception ignored) {
            }
        }
        if (json == null) {
            LocalEntry entry = localFallback.remove(ct);
            if (entry != null && entry.expireAtMillis() >= System.currentTimeMillis()) {
                json = entry.json();
            }
        }
        if (StrUtil.isBlank(json)) {
            throw exception(MCP_CONFIRM_INVALID);
        }

        StoredPayload stored;
        try {
            stored = objectMapper.readValue(json, StoredPayload.class);
        } catch (Exception e) {
            throw exception(MCP_CONFIRM_INVALID);
        }

        String actualHash = computeArgsHash(toolName, rawArgs);
        boolean ok = stored.tokenId() == tokenId
                && stored.userId() == userId
                && stored.tenantId() == tenantId
                && Objects.equals(stored.toolName(), toolName)
                && MessageDigest.isEqual(
                        stored.argsHash().getBytes(StandardCharsets.UTF_8),
                        actualHash.getBytes(StandardCharsets.UTF_8));
        if (!ok) {
            throw exception(MCP_CONFIRM_INVALID);
        }
    }

    public String computeArgsHash(String toolName, Map<String, Object> rawArgs) {
        Map<String, Object> filtered = new TreeMap<>();
        if (rawArgs != null) {
            for (Map.Entry<String, Object> e : rawArgs.entrySet()) {
                String k = e.getKey();
                if (k == null || "confirmToken".equals(k) || "requestId".equals(k)) {
                    continue;
                }
                if (e.getValue() != null) {
                    filtered.put(k, normalizeValue(e.getValue()));
                }
            }
        }
        String canonical = toolName + "|" + toJson(filtered);
        return sha256Hex(canonical);
    }

    private Object normalizeValue(Object v) {
        if (v instanceof Map<?, ?> m) {
            Map<String, Object> sorted = new TreeMap<>();
            m.forEach((k, val) -> {
                if (k != null && val != null) {
                    sorted.put(String.valueOf(k), normalizeValue(val));
                }
            });
            return sorted;
        }
        if (v instanceof Collection<?> col) {
            List<Object> list = new ArrayList<>(col.size());
            for (Object item : col) {
                list.add(normalizeValue(item));
            }
            return list;
        }
        if (v instanceof Number n) {
            return n.doubleValue() == Math.rint(n.doubleValue()) ? n.longValue() : n.toString();
        }
        if (v instanceof String s) {
            return s.trim();
        }
        return v;
    }

    private String toJson(Object obj) {
        try {
            return objectMapper != null ? objectMapper.writeValueAsString(obj) : String.valueOf(obj);
        } catch (Exception e) {
            throw new IllegalStateException("MCP confirm payload serialization error", e);
        }
    }

    private void cleanupLocal() {
        long now = System.currentTimeMillis();
        localFallback.entrySet().removeIf(e -> e.getValue().expireAtMillis() < now);
    }

    public static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] dig = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(64);
            for (byte b : dig) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
