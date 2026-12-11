package cn.iocoder.yudao.module.bar.controller.admin.font;

import cn.iocoder.yudao.framework.tenant.core.aop.TenantIgnore;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.security.PermitAll;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.io.InputStream;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * 小程序数字用的字体（0.6.2）：Outfit 的 400、500 两个静态文件（从原来那份可变字重的 Outfit 切出来、只留数字字母和几个符号，各 6 KB 左右）。
 * 小程序启动时用 wx.loadFontFace 从这里取。为什么不放在包里：安卓（三星 S25 实测）对样式表里内嵌的可变字重字体渲染不对。
 * 不用登录、不分店铺；只发名单里的这两个文件，别的名字一律 404。
 * 响应头：Content-Type 是 font/woff2，Access-Control-Allow-Origin 是 *（小程序的页面跟这里不同源，少了这一条字体会静默加载失败）。
 */
@Tag(name = "酒吧 - 字体")
@RestController
@RequestMapping("/bar/font")
public class BarFontController {

    private static final Set<String> FILES = Set.of("Outfit-Regular.woff2", "Outfit-Medium.woff2");

    @GetMapping("/{name}")
    @Operation(summary = "0.6.2 数字字体文件（Outfit-Regular.woff2、Outfit-Medium.woff2）。不用登录")
    @PermitAll
    @TenantIgnore
    public ResponseEntity<byte[]> font(@PathVariable("name") String name) throws IOException {
        if (!FILES.contains(name)) {
            return ResponseEntity.notFound().build();
        }
        byte[] body;
        try (InputStream in = new ClassPathResource("bar-fonts/" + name).getInputStream()) {
            body = in.readAllBytes();
        }
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("font/woff2"))
                .header(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "*")
                .cacheControl(CacheControl.maxAge(30, TimeUnit.DAYS).cachePublic())
                .body(body);
    }

}
