package cn.iocoder.yudao.module.bar.controller.admin.photo;

import cn.iocoder.yudao.framework.apilog.core.annotation.ApiAccessLog;
import cn.iocoder.yudao.framework.tenant.core.aop.TenantIgnore;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPhotoDO;
import cn.iocoder.yudao.module.bar.service.BarPhotoService;
import cn.iocoder.yudao.module.infra.framework.file.core.utils.FileTypeUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.annotation.security.PermitAll;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;

/**
 * 看照片（核心）。只有一个接口，只读：GET /admin-api/bar/photo/view?id=..&k=..
 *
 * 不用登录（@PermitAll）、不看是哪家店（@TenantIgnore），照底座下载接口的写法：小程序、App 的图片组件发不了登录凭证。
 * 挡住别人靠地址里的 32 位随机串 k：地址只出现在本店的存酒记录里，id 和 k 对不上、参数不全、写得不对、照片还没挂到记录上，
 * 一律回空的 404，不说为什么。随机串对上之前不读照片本身（见 BarPhotoService.read）。
 * 这个接口不用登录，上线时要在网关上限流（代码/说明.md 的上线清单）。
 * 免登录只放在这一个路径的 GET 上（底座按注解登记的是"这个路径 + GET"）；这里没有任何改东西的接口，
 * 传照片、挂照片都在要登录的存酒接口里（POST，平台进店时 BarVisitGuard 照样拦）。
 * 访问日志里不记 k（底座的访问日志开着时，免得随机串落进日志）。
 * 照片内容不会变，让浏览器缓存一天（private：只存在看的人自己那里）。
 */
@Tag(name = "酒吧 - 照片")
@RestController
@RequestMapping("/bar/photo")
public class BarPhotoController {

    @Resource
    private BarPhotoService photoService;

    @GetMapping("/view")
    @PermitAll
    @TenantIgnore
    @ApiAccessLog(sanitizeKeys = "k")
    @Operation(summary = "看一张照片。不用登录，地址里的随机串对不上一律 404")
    public void view(@RequestParam(value = "id", required = false) String id,
                     @RequestParam(value = "k", required = false) String k,
                     HttpServletResponse response) throws IOException {
        BarPhotoDO photo = photoService.read(parseId(id), k);
        if (photo == null) {
            response.setStatus(HttpStatus.NOT_FOUND.value());
            return;
        }
        response.setHeader(HttpHeaders.CACHE_CONTROL, "private, max-age=86400");
        response.setContentLength(photo.getContent().length);
        // 全局配置让每个回包都带 UTF-8（server.servlet.encoding.force），图片不该带"charset"，在这里撤掉，回的类型就是干净的 image/jpeg
        response.setCharacterEncoding((String) null);
        // 按图片输出：类型按内容再认一遍，带 nosniff，图片按 inline 显示
        FileTypeUtils.writeAttachment(response, BarPhotoService.fileName(photo), photo.getContent());
    }

    /** 编号写得不对（不是数字、太长）当成查不到 */
    private static Long parseId(String id) {
        if (id == null || id.isEmpty() || id.length() > 19) {
            return null;
        }
        try {
            return Long.valueOf(id);
        } catch (NumberFormatException e) {
            return null;
        }
    }

}
