package cn.iocoder.yudao.module.bar.framework;

import cn.iocoder.yudao.module.bar.controller.admin.auth.BarAuthController;
import cn.iocoder.yudao.module.bar.service.BarPayChannelService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 支付通道到账通知入口（POST /admin-api/bar/pay/notify/*）门口的两道防护（0.6.9）。这个入口不用登录，谁都打得到，所以在最前面拦：
 * 排在底座"把请求体读进内存"的过滤器前面、登录那一套前面，被拦下的请求不验签、不查库、不解析。只挂在这一个地址上（BarWebConfig）。
 *
 * 1. 按来源 IP 限流：同一个 IP 一分钟最多 BARPOS_PAY_NOTIFY_RATE_PER_MIN 次（默认 120，填 0 是不限），超了回 429（带 Retry-After）。
 *    - 来源 IP 统一复用 BarAuthController.clientIp：仅当直连 remoteAddr 属于受信任内网/本机反代时，从 X-Forwarded-For 右侧取首个非反代真实客户端 IP
 *      （缺失时才回退 X-Real-IP），杜绝外网直连伪造 XFF 或经 Caddy 伪造 X-Real-IP 绕过限流。
 *    - 数记在 Redis 里（项目本来就有）：一分钟一个格子，键是"IP + 第几分钟"，过两分钟自己消失。选 Redis 不选内存：
 *      以后后端起两台也是合着算；重启不清零；不用自己管"IP 太多把内存撑大"。
 *    - 限流器自己出毛病（Redis 连不上）：放行，记一条警告（一分钟最多记一条），不能因为它把正常的到账通知拦死。
 *    - 默认 120 是照"一家通道的服务器一分钟不会给我们发这么多"定的保守数；店多了、通道的通知密了就调大。
 *      被 429 的通知通道一般会过一会儿重发，重发了照样只入一次账。
 * 2. 请求体大小：超过 64 KB（BarPayChannelService.NOTIFY_MAX_BYTES）直接回 413。先看 Content-Length，没带的边读边数，
 *    读到超了就停、回 413。没超的把读到的内容原样交给后面（验签要用原文）。
 */
@Slf4j
public class BarPayNotifyGuard extends OncePerRequestFilter {

    /** 同一个来源 IP 一分钟最多几次（默认） */
    public static final int DEFAULT_PER_MIN = 120;
    private static final String KEY_PREFIX = "bar:pay-notify:rate:";

    private final StringRedisTemplate redis;
    private final int perMin;
    private final AtomicLong lastWarn = new AtomicLong();

    public BarPayNotifyGuard(StringRedisTemplate redis, int perMin) {
        this.redis = redis;
        this.perMin = perMin;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        // 1. 限流：超了到此为止
        long now = System.currentTimeMillis();
        if (perMin > 0 && overLimit(clientIp(request), now)) {
            response.setHeader("Retry-After", String.valueOf(60 - (now / 1000) % 60));
            reject(response, 429, "TOO_MANY_REQUESTS");
            return;
        }
        // 2. 请求体大小：超了直接拒
        int max = BarPayChannelService.NOTIFY_MAX_BYTES;
        if (request.getContentLengthLong() > max) {
            reject(response, 413, "PAYLOAD_TOO_LARGE");
            return;
        }
        byte[] body = request.getInputStream().readNBytes(max + 1);
        if (body.length > max) {
            reject(response, 413, "PAYLOAD_TOO_LARGE");
            return;
        }
        chain.doFilter(new CachedBody(request, body), response);
    }

    /** 这个 IP 这一分钟是不是超了。限流器自己出错：放行 */
    private boolean overLimit(String ip, long now) {
        try {
            String key = KEY_PREFIX + ip + ":" + (now / 60_000);
            Long count = redis.opsForValue().increment(key);
            if (count != null && count == 1L) {
                redis.expire(key, Duration.ofSeconds(120));
            }
            return count != null && count > perMin;
        } catch (RuntimeException e) {
            long last = lastWarn.get();
            if (now - last > 60_000 && lastWarn.compareAndSet(last, now)) {
                log.warn("[支付通道] 到账通知入口的限流器出错了，先放行（一分钟最多提醒一次）：{}", e.getClass().getSimpleName());
            }
            return false;
        }
    }

    /** 来源 IP（v1.3.3 加固）：复用 BarAuthController.clientIp，仅在受信任反代链路解析转发头并防 X-Forwarded-For 伪造绕过限流 */
    static String clientIp(HttpServletRequest request) {
        String ip = BarAuthController.clientIp(request);
        if (ip == null || ip.isBlank()) {
            return "unknown";
        }
        ip = ip.trim();
        if (ip.length() > 45) {
            ip = ip.substring(0, 45);
        }
        return ip.replaceAll("[^0-9A-Fa-f:.]", "_");
    }

    private static void reject(HttpServletResponse response, int status, String text) throws IOException {
        response.setStatus(status);
        response.setContentType("text/plain;charset=UTF-8");
        response.getWriter().write(text);
    }

    /** 请求体已经读出来了：后面的人再读，读到的是同一份 */
    private static class CachedBody extends HttpServletRequestWrapper {

        private final byte[] body;

        CachedBody(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = body;
        }

        @Override
        public ServletInputStream getInputStream() {
            ByteArrayInputStream in = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override
                public int read() {
                    return in.read();
                }

                @Override
                public int read(byte[] b, int off, int len) {
                    return in.read(b, off, len);
                }

                @Override
                public boolean isFinished() {
                    return in.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener listener) {
                    // 不支持异步读，用不到
                }
            };
        }

        @Override
        public BufferedReader getReader() {
            return new BufferedReader(new InputStreamReader(getInputStream(), StandardCharsets.UTF_8));
        }

        @Override
        public int getContentLength() {
            return body.length;
        }

        @Override
        public long getContentLengthLong() {
            return body.length;
        }
    }

}
