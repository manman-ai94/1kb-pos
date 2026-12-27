package cn.iocoder.yudao.module.bar.service.printer;

import cn.hutool.core.util.StrUtil;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * 1.3.0 Slice 6A：云打印机安全 HTTP 工具。
 * 强安全护栏：仅允许 HTTPS、禁重定向、连接 3s / 读取 5s 严格超时、响应体硬截断 <= 16KB 防 OOM。
 */
final class BarPrinterHttpClient {

    private static final int CONNECT_TIMEOUT_MS = 3000;
    private static final int READ_TIMEOUT_MS = 5000;
    private static final int MAX_RESPONSE_BYTES = 16 * 1024;

    private BarPrinterHttpClient() {
    }

    static HttpResp postJson(String httpsUrl, String jsonBody, Map<String, String> headers) throws Exception {
        byte[] bytes = StrUtil.nullToEmpty(jsonBody).getBytes(StandardCharsets.UTF_8);
        return executePost(httpsUrl, "application/json; charset=UTF-8", bytes, headers);
    }

    static HttpResp postForm(String httpsUrl, Map<String, String> form, Map<String, String> headers) throws Exception {
        StringBuilder sb = new StringBuilder();
        boolean first = true;
        for (Map.Entry<String, String> e : form.entrySet()) {
            if (!first) sb.append('&');
            first = false;
            sb.append(URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8))
              .append('=')
              .append(URLEncoder.encode(StrUtil.nullToEmpty(e.getValue()), StandardCharsets.UTF_8));
        }
        return executePost(httpsUrl, "application/x-www-form-urlencoded; charset=UTF-8",
                sb.toString().getBytes(StandardCharsets.UTF_8), headers);
    }

    private static HttpResp executePost(String httpsUrl, String contentType, byte[] body,
                                        Map<String, String> headers) throws Exception {
        URI uri = URI.create(httpsUrl);
        if (!"https".equalsIgnoreCase(uri.getScheme())) {
            throw new IllegalArgumentException("仅允许 HTTPS 官方云打印端点");
        }
        HttpURLConnection conn = (HttpURLConnection) uri.toURL().openConnection(Proxy.NO_PROXY);
        try {
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", contentType);
            conn.setRequestProperty("User-Agent", "1Kb-POS-CloudPrinter/1.3");
            if (headers != null) {
                for (Map.Entry<String, String> h : headers.entrySet()) {
                    conn.setRequestProperty(h.getKey(), h.getValue());
                }
            }
            conn.setFixedLengthStreamingMode(body.length);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(body);
            }
            int code = conn.getResponseCode();
            InputStream is = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            String respBody = readCapped(is);
            return new HttpResp(code, respBody);
        } finally {
            conn.disconnect();
        }
    }

    private static String readCapped(InputStream is) throws Exception {
        if (is == null) return "";
        try (InputStream in = is; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[2048];
            int total = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                int take = Math.min(n, MAX_RESPONSE_BYTES - total);
                if (take > 0) {
                    out.write(buf, 0, take);
                    total += take;
                }
                if (total >= MAX_RESPONSE_BYTES) {
                    break;
                }
            }
            return out.toString(StandardCharsets.UTF_8);
        }
    }

    record HttpResp(int status, String body) {
    }
}
