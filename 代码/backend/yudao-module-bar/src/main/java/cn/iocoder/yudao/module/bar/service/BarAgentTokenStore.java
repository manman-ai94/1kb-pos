package cn.iocoder.yudao.module.bar.service;

import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 1.0.0 Batch 3 加固（Helium P1-3 + P2-7）：代理商独立会话存储。
 * - Token 值绑定 agentId:tokenVersion，改密/停用递增 DB token_version 即可瞬时失效（不受 Redis KEY_SET 遗漏或闪断影响）；
 * - 本地降级容器严格有界（4096）防内存泄漏；trim() 先于前缀判断。
 */
@Slf4j
@Component
public class BarAgentTokenStore {

    private static final String KEY_TOKEN = "bar:agent:token:";
    private static final String KEY_SET = "bar:agent:tokens:";
    public static final long TTL_SECONDS = 7L * 24 * 3600;
    private static final int LOCAL_MAX = 4096;
    private static final SecureRandom RNG = new SecureRandom();

    @Resource
    private StringRedisTemplate redis;

    public record TokenPayload(Long agentId, int tokenVersion) {}

    private record LocalEntry(Long agentId, int tokenVersion, long expireAtMs) {}

    private final Map<String, LocalEntry> localTokens = new ConcurrentHashMap<>();

    public String issue(Long agentId, int tokenVersion) {
        byte[] bytes = new byte[32];
        RNG.nextBytes(bytes);
        String token = "AG_" + HexFormat.of().formatHex(bytes);
        String val = agentId + ":" + tokenVersion;
        if (redis != null) {
            try {
                redis.opsForValue().set(KEY_TOKEN + token, val, Duration.ofSeconds(TTL_SECONDS));
                try {
                    redis.opsForSet().add(KEY_SET + agentId, token);
                    redis.expire(KEY_SET + agentId, Duration.ofSeconds(TTL_SECONDS + 3600));
                } catch (Exception ignored) {
                    // 有 tokenVersion DB 强校验兜底，KEY_SET 写入失败也不会产生永生孤儿 Token
                }
                return token;
            } catch (Exception e) {
                log.warn("[代理Token] Redis 写入异常降级本机: {}", e.getMessage());
            }
        }
        putLocal(token, agentId, tokenVersion);
        return token;
    }

    public TokenPayload resolve(String token) {
        if (token == null) {
            return null;
        }
        String t = token.trim();
        if (t.isEmpty() || !t.startsWith("AG_")) {
            return null;
        }
        if (redis != null) {
            try {
                String v = redis.opsForValue().get(KEY_TOKEN + t);
                if (v != null && !v.isBlank()) {
                    return parse(v);
                }
                return null;
            } catch (Exception e) {
                log.warn("[代理Token] Redis 读取异常降级本机: {}", e.getMessage());
            }
        }
        LocalEntry entry = localTokens.get(t);
        if (entry == null || entry.expireAtMs() < System.currentTimeMillis()) {
            if (entry != null) localTokens.remove(t, entry);
            return null;
        }
        return new TokenPayload(entry.agentId(), entry.tokenVersion());
    }

    public void revokeOne(String token) {
        if (token == null || token.isBlank()) return;
        String t = token.trim();
        localTokens.remove(t);
        if (redis != null) {
            try {
                String val = redis.opsForValue().get(KEY_TOKEN + t);
                redis.delete(KEY_TOKEN + t);
                TokenPayload p = parse(val);
                if (p != null) {
                    redis.opsForSet().remove(KEY_SET + p.agentId(), t);
                }
            } catch (Exception ignored) {
            }
        }
    }

    public void revokeAll(Long agentId) {
        if (agentId == null) return;
        localTokens.entrySet().removeIf(e -> agentId.equals(e.getValue().agentId()));
        if (redis != null) {
            try {
                String setKey = KEY_SET + agentId;
                Set<String> members = redis.opsForSet().members(setKey);
                if (members != null && !members.isEmpty()) {
                    for (String tk : members) {
                        redis.delete(KEY_TOKEN + tk);
                    }
                }
                redis.delete(setKey);
            } catch (Exception e) {
                log.warn("[代理Token] Redis 吊销全部 Token 异常 agentId={}: {}", agentId, e.getMessage());
            }
        }
    }

    private void putLocal(String token, Long agentId, int tokenVersion) {
        long now = System.currentTimeMillis();
        if (localTokens.size() >= LOCAL_MAX) {
            localTokens.entrySet().removeIf(e -> e.getValue().expireAtMs() < now);
            if (localTokens.size() >= LOCAL_MAX) {
                localTokens.clear();
            }
        }
        localTokens.put(token, new LocalEntry(agentId, tokenVersion, now + TTL_SECONDS * 1000L));
    }

    private static TokenPayload parse(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            String[] parts = raw.trim().split(":");
            long id = Long.parseLong(parts[0]);
            int ver = parts.length >= 2 ? Integer.parseInt(parts[1]) : 1;
            return new TokenPayload(id, ver);
        } catch (Exception e) {
            return null;
        }
    }
}
