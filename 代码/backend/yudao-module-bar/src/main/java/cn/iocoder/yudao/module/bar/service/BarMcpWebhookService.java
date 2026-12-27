package cn.iocoder.yudao.module.bar.service;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarMcpTokenDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarMcpTokenMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import java.io.OutputStream;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.MCP_QUOTA_EXCEEDED;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.MCP_WEBHOOK_URL_INVALID;

/**
 * 1.2.1 MCP 主动汇报 Webhook 投递服务（经 L3 红队加固）：
 * - 防 SSRF + 防 DNS Rebinding TOCTOU：仅允许公网 HTTPS（443/8443），严格拦截私网/回环/元数据/IPv6 过渡段，
 *   并在 TLS 底层直连已校验的 InetAddress（保留完整 SNI 与证书域名校验），禁 30x 重定向；
 * - 零响应体缓冲（绝不读远端 Body 进堆内存防 OOM）；测试推送加租户频控 + 全局非阻塞并发信号量防拖死 Tomcat；
 * - 每次投递前复核绑定账号与租户实时活性（防停用/离职账号继续收到实收与盲盘数据）；
 * - 独立有界守护线程池（DiscardPolicy，严禁 CallerRunsPolicy），HMAC-SHA256 签名。
 */
@Slf4j
@Service
public class BarMcpWebhookService {

    public static final Set<String> ALLOWED_TOPICS = Set.of(
            "daily.close_digest",
            "risk.orphan_payment",
            "risk.channel_ratio_low",
            "shift.blind_pending_accept",
            "kyc.pending_sign",
            "stock.negative_alert"
    );

    private static final Set<Integer> ALLOWED_PORTS = Set.of(-1, 443, 8443);

    private static final ThreadPoolExecutor PUSH_POOL = new ThreadPoolExecutor(
            1, 2, 60L, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(256),
            r -> {
                Thread t = new Thread(r, "bar-mcp-webhook");
                t.setDaemon(true);
                return t;
            },
            new ThreadPoolExecutor.DiscardPolicy()
    );

    /** 限制同步测试推送全局并发上限，避免占满 Tomcat 工作线程 */
    private static final Semaphore TEST_PING_CONCURRENCY = new Semaphore(4);
    private final Map<Long, Deque<Long>> testPingWindow = new ConcurrentHashMap<>();

    @Resource
    private BarMcpTokenMapper tokenMapper;
    @Lazy
    @Resource
    private BarMcpAuthService authService;
    @Resource
    private ObjectMapper objectMapper;

    public String validateAndNormalizeUrl(String rawUrl) {
        String url = StrUtil.trimToNull(rawUrl);
        if (url == null) {
            return null;
        }
        if (url.length() > 500) {
            throw exception(MCP_WEBHOOK_URL_INVALID, "地址长度不能超过 500 字符");
        }
        URI uri;
        try {
            uri = URI.create(url);
        } catch (Exception e) {
            throw exception(MCP_WEBHOOK_URL_INVALID, "URL 格式非法");
        }
        if (!"https".equalsIgnoreCase(uri.getScheme())) {
            throw exception(MCP_WEBHOOK_URL_INVALID, "仅支持 https:// 协议");
        }
        if (StrUtil.isNotBlank(uri.getUserInfo())) {
            throw exception(MCP_WEBHOOK_URL_INVALID, "禁止携带用户名密码片段");
        }
        if (!ALLOWED_PORTS.contains(uri.getPort())) {
            throw exception(MCP_WEBHOOK_URL_INVALID, "仅允许默认 443 或 8443 端口");
        }
        String host = StrUtil.trimToNull(uri.getHost());
        if (host == null) {
            throw exception(MCP_WEBHOOK_URL_INVALID, "缺少合法域名");
        }
        String lowerHost = host.toLowerCase(Locale.ROOT);
        if ("localhost".equals(lowerHost) || lowerHost.endsWith(".local") || lowerHost.endsWith(".internal")) {
            throw exception(MCP_WEBHOOK_URL_INVALID, "禁止指向本机或内网域名");
        }
        resolveAndPinPublicAddress(host);
        return uri.toASCIIString();
    }

    public String sanitizeEvents(Collection<String> topics) {
        if (topics == null || topics.isEmpty()) {
            return "";
        }
        List<String> valid = new ArrayList<>();
        for (String t : topics) {
            String clean = StrUtil.trimToNull(t);
            if (clean != null && ALLOWED_TOPICS.contains(clean) && !valid.contains(clean)) {
                valid.add(clean);
            }
        }
        return String.join(",", valid);
    }

    /** 事务提交后异步派发主动汇报事件（强要求 tenantId 与 scope 非空，杜绝无条件广播） */
    public void dispatchEventAfterCommit(Long tenantId, String scope, String topic, Map<String, Object> data) {
        if (tenantId == null || tenantId <= 0 || StrUtil.isBlank(scope) || StrUtil.isBlank(topic)) {
            return;
        }
        Runnable task = () -> PUSH_POOL.execute(() -> dispatchNow(tenantId, scope, topic, data));
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    task.run();
                }
            });
        } else {
            task.run();
        }
    }

    /** 同步测试推送（带单密钥 60 秒 5 次频控 + 全局并发闸门，绝不拖死主线程） */
    public Map<String, Object> sendTestPing(BarMcpTokenDO token) {
        String url = validateAndNormalizeUrl(token.getWebhookUrl());
        if (url == null) {
            throw exception(MCP_WEBHOOK_URL_INVALID, "尚未配置 Webhook 地址");
        }
        enforceTestPingRateLimit(token.getId());
        if (!TEST_PING_CONCURRENCY.tryAcquire()) {
            throw exception(MCP_QUOTA_EXCEEDED);
        }
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("event", "mcp.ping");
            payload.put("tenantId", token.getTenantId());
            payload.put("scope", token.getScope());
            payload.put("tokenName", token.getName());
            payload.put("message", "1Kb MCP 主动汇报测试推送连接成功");
            payload.put("sentAt", Instant.now().toString());
            return deliverPinned(url, token.getWebhookSecret(), "mcp.ping", payload);
        } finally {
            TEST_PING_CONCURRENCY.release();
        }
    }

    private void dispatchNow(Long tenantId, String scope, String topic, Map<String, Object> data) {
        try {
            if (tenantId == null || tenantId <= 0 || StrUtil.isBlank(scope)) {
                return;
            }
            List<BarMcpTokenDO> targets = tokenMapper.selectActiveWithWebhook(tenantId, scope);
            if (targets == null || targets.isEmpty()) {
                return;
            }
            for (BarMcpTokenDO token : targets) {
                if (!subscribes(token.getWebhookEvents(), topic)) {
                    continue;
                }
                // P1-1：投递前实时复核账号未停用、角色未降级且租户有效
                if (authService != null && !authService.isTokenLiveAndAuthorized(token)) {
                    continue;
                }
                try {
                    String safeUrl = validateAndNormalizeUrl(token.getWebhookUrl());
                    if (safeUrl == null) {
                        continue;
                    }
                    Map<String, Object> envelope = new LinkedHashMap<>();
                    envelope.put("event", topic);
                    envelope.put("tenantId", tenantId);
                    envelope.put("sentAt", Instant.now().toString());
                    envelope.put("data", data == null ? Map.of() : data);
                    deliverPinned(safeUrl, token.getWebhookSecret(), topic, envelope);
                } catch (Exception e) {
                    log.warn("[bar-mcp-webhook] 投递跳过 tokenId={} topic={}", token.getId(), topic);
                }
            }
        } catch (Exception e) {
            log.warn("[bar-mcp-webhook] 事件分发异常 topic={}", topic);
        }
    }

    /**
     * 通过已固定（Pin）的公网 InetAddress 建立 HTTPS 连接：
     * 1. 彻底消除 DNS Rebinding TOCTOU 二次解析窗口；
     * 2. 完整保留 TLS SNI 域名与默认证书主机名校验；
     * 3. 禁用 30x 重定向且绝不读取远端响应体（零堆内存 OOM 风险）。
     */
    private Map<String, Object> deliverPinned(String url, String secret, String topic, Map<String, Object> payload) {
        HttpsURLConnection conn = null;
        try {
            URI uri = URI.create(url);
            String host = uri.getHost();
            int port = uri.getPort() == -1 ? 443 : uri.getPort();
            InetAddress pinnedAddr = resolveAndPinPublicAddress(host);

            byte[] bodyBytes = objectMapper.writeValueAsString(payload).getBytes(StandardCharsets.UTF_8);
            String ts = String.valueOf(Instant.now().getEpochSecond());
            String eventId = "evt_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
            String sig = StrUtil.isBlank(secret) ? ""
                    : "sha256=" + hmacSha256Hex(secret, ts + "." + new String(bodyBytes, StandardCharsets.UTF_8));

            conn = (HttpsURLConnection) uri.toURL().openConnection(Proxy.NO_PROXY);
            conn.setSSLSocketFactory(pinnedSslSocketFactory(pinnedAddr, host, port));
            conn.setHostnameVerifier(HttpsURLConnection.getDefaultHostnameVerifier());
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(2000);
            conn.setReadTimeout(5000);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setRequestProperty("User-Agent", "1Kb-POS-MCP-Webhook/1.2");
            conn.setRequestProperty("X-1Kb-Event-Id", eventId);
            conn.setRequestProperty("X-1Kb-Event-Topic", topic);
            conn.setRequestProperty("X-1Kb-Timestamp", ts);
            if (StrUtil.isNotBlank(sig)) {
                conn.setRequestProperty("X-1Kb-Signature", sig);
            }
            conn.setFixedLengthStreamingMode(bodyBytes.length);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(bodyBytes);
            }

            // 仅取状态码，彻底丢弃响应体，杜绝恶意大响应体 OOM
            int status = conn.getResponseCode();
            boolean ok = status >= 200 && status < 300;
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("ok", ok);
            result.put("httpStatus", status);
            result.put("eventId", eventId);
            return result;
        } catch (cn.iocoder.yudao.framework.common.exception.ServiceException se) {
            throw se;
        } catch (Exception e) {
            log.warn("[bar-mcp-webhook] 投递失败 topic={} errType={}", topic, e.getClass().getSimpleName());
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("ok", false);
            result.put("httpStatus", 0);
            result.put("error", "连接远端回调地址失败或超时，请核对公网 HTTPS 连通性");
            return result;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static SSLSocketFactory pinnedSslSocketFactory(InetAddress pinnedAddr, String sniHost, int expectedPort) {
        SSLSocketFactory delegate = (SSLSocketFactory) SSLSocketFactory.getDefault();
        return new SSLSocketFactory() {
            private Socket connectPinned(int port) throws java.io.IOException {
                int targetPort = port > 0 ? port : expectedPort;
                Socket raw = new Socket(Proxy.NO_PROXY);
                raw.connect(new InetSocketAddress(pinnedAddr, targetPort), 2000);
                SSLSocket ssl = (SSLSocket) delegate.createSocket(raw, sniHost, targetPort, true);
                return ssl;
            }
            @Override public String[] getDefaultCipherSuites() { return delegate.getDefaultCipherSuites(); }
            @Override public String[] getSupportedCipherSuites() { return delegate.getSupportedCipherSuites(); }
            @Override public Socket createSocket(Socket s, String host, int port, boolean autoClose) throws java.io.IOException {
                return delegate.createSocket(s, sniHost, port, autoClose);
            }
            @Override public Socket createSocket(String host, int port) throws java.io.IOException { return connectPinned(port); }
            @Override public Socket createSocket(String host, int port, InetAddress localHost, int localPort) throws java.io.IOException { return connectPinned(port); }
            @Override public Socket createSocket(InetAddress host, int port) throws java.io.IOException { return connectPinned(port); }
            @Override public Socket createSocket(InetAddress address, int port, InetAddress localAddress, int localPort) throws java.io.IOException { return connectPinned(port); }
        };
    }

    private void enforceTestPingRateLimit(Long tokenId) {
        long now = System.currentTimeMillis();
        if (testPingWindow.size() > 1024) {
            testPingWindow.clear();
        }
        Deque<Long> q = testPingWindow.computeIfAbsent(tokenId, k -> new ArrayDeque<>());
        synchronized (q) {
            while (!q.isEmpty() && now - q.peekFirst() > 60_000L) {
                q.pollFirst();
            }
            if (q.size() >= 5) {
                throw exception(MCP_QUOTA_EXCEEDED);
            }
            q.addLast(now);
        }
    }

    private InetAddress resolveAndPinPublicAddress(String host) {
        InetAddress[] addrs;
        try {
            addrs = InetAddress.getAllByName(host);
        } catch (Exception e) {
            throw exception(MCP_WEBHOOK_URL_INVALID, "域名无法解析");
        }
        if (addrs == null || addrs.length == 0) {
            throw exception(MCP_WEBHOOK_URL_INVALID, "域名未解析到有效地址");
        }
        for (InetAddress addr : addrs) {
            if (isDisallowedAddress(addr)) {
                throw exception(MCP_WEBHOOK_URL_INVALID, "目标地址解析为内网或保留 IP，已拦截");
            }
        }
        return addrs[0];
    }

    public static boolean isDisallowedAddress(InetAddress addr) {
        if (addr == null
                || addr.isAnyLocalAddress()
                || addr.isLoopbackAddress()
                || addr.isLinkLocalAddress()
                || addr.isSiteLocalAddress()
                || addr.isMulticastAddress()) {
            return true;
        }
        byte[] raw = addr.getAddress();
        if (addr instanceof Inet4Address && raw.length == 4) {
            int b0 = raw[0] & 0xFF;
            int b1 = raw[1] & 0xFF;
            // 0/8, 10/8, 100.64/10 (CGNAT), 127/8, 169.254/16, 172.16/12, 192.168/16, 198.18/15, >=224
            if (b0 == 0 || b0 == 10 || b0 == 127) return true;
            if (b0 == 100 && (b1 >= 64 && b1 <= 127)) return true;
            if (b0 == 169 && b1 == 254) return true;
            if (b0 == 172 && (b1 >= 16 && b1 <= 31)) return true;
            if (b0 == 192 && b1 == 168) return true;
            if (b0 == 198 && (b1 == 18 || b1 == 19)) return true;
            if (b0 >= 224) return true;
            return false;
        }
        if (addr instanceof Inet6Address && raw.length == 16) {
            int b0 = raw[0] & 0xFF;
            int b1 = raw[1] & 0xFF;
            int b2 = raw[2] & 0xFF;
            int b3 = raw[3] & 0xFF;
            // IPv6 仅白名单放行全局单播 2000::/3（同时显式排除 2002::/16 6to4、2001:db8::/32 文档段、2001::/32 Teredo）
            if ((b0 & 0xE0) != 0x20) {
                return true;
            }
            if (b0 == 0x20 && b1 == 0x02) return true; // 6to4
            if (b0 == 0x20 && b1 == 0x01 && b2 == 0x00 && b3 == 0x00) return true; // Teredo
            if (b0 == 0x20 && b1 == 0x01 && b2 == 0x0d && b3 == 0xb8) return true; // Documentation
            return false;
        }
        return true;
    }

    private static boolean subscribes(String eventsCsv, String topic) {
        if (StrUtil.isBlank(eventsCsv)) {
            return false;
        }
        for (String part : eventsCsv.split(",")) {
            if (topic.equals(part.trim())) {
                return true;
            }
        }
        return false;
    }

    public static String hmacSha256Hex(String secret, String message) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] bytes = mac.doFinal(message.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder(64);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }
}
