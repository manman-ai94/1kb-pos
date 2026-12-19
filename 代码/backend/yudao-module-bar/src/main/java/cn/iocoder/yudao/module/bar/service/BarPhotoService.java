package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPhotoDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarPhotoMapper;
import cn.iocoder.yudao.module.infra.framework.file.core.utils.FileTypeUtils;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.Map;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.PHOTO_NOT_EXISTS;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.PHOTO_TOO_BIG;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.PHOTO_TOO_MANY;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.PHOTO_TYPE_INVALID;

/**
 * 照片（核心，不属于哪个模块；现在只有存酒用：存、取、编辑时拍一张留底）。
 *
 * 存哪：本机 MySQL 的 bar_photo，带店铺编号。不走底座的上传（2026-11-30 查过）：本机底座的"主存储"是模板作者的七牛演示桶，
 * 照片会落到第三方手里；底座的下载地址不用登录、不分店，存放路径不带随机串，同一天两家店各传一张同名的会互相顶掉；
 * 底座那三张文件表也不带店铺编号。所以只借底座的 FileTypeUtils（按内容认类型、按图片输出），别的自己做。
 *
 * 规矩：
 * 1. 一张最多 4 MB；只收按文件内容认出来是 JPG、PNG、WEBP 的（不信文件名和前端说的类型），HEIC、SVG、HTML 一律拒。
 * 2. 别家店看不到：传、挂到记录、查地址都在本店的范围里做（框架自动带店铺编号），拿别家店的照片编号去挂，查不到、挂不上。
 *    看图的地址 /bar/photo/view?id=..&k=..（urlOf，相对地址）不用登录：小程序、App 的图片组件发不了登录凭证，只能这样。
 *    k 是 32 位随机串（SecureRandom），地址只会出现在本店的记录里，别家店拿不到、也猜不出；id 和 k 对不上一律 404。
 *    地址不过期：被人转出去的话，拿到地址的人能看这一张（照片是酒瓶和余量，风险可以接受；接正式存储时改成有有效期的地址）。
 * 3. 看图只给已经挂到记录上的：传了没挂上的（ref_id 空）一律 404，不然不用登录、不过期的地址能被拿去当图床。
 *    商家端自己用不着看没挂上的：拍完的缩略图用的是手机上那一张。
 *    看图不用登录、编号是挨着的，所以先只查编号、随机串、挂没挂上这几栏（不带照片本身），对上了才去读照片：
 *    拿乱填的随机串一个个编号去试，数据库一张照片都不用读出来。
 * 4. 一张照片只挂一次（带条件 ref_id IS NULL），挂不上报"照片没传上，请重拍"。
 * 5. 防有人一直传（塞满数据库）：一个人最近一天里传了、还没挂上的最多 30 张，再传报"没存的照片太多了，明天再拍"；
 *    挂上了的不算（存一瓶、取一次、编辑一次才挂得上一张，都留着记录）。每次传之前，先真删掉本店一天以前传的、一直没挂上的
 *    （照片本身占地方，不打"已删除"的标记）。这样没挂上的照片最多就是"一个人一天 30 张"。挂得上的那条路靠上线时网关限流兜底（代码/说明.md）。
 * 6. 读写只碰数据库，可以放在会自动重做的事务里。
 * 7. 备份靠数据库备份：backup-db.sh 按十六进制导出二进制，restore-check.sh 连照片的条数、总字节数、CRC32 合计一起比。
 * 8. 以后接正式图片存储（要花钱，先问用户）只改这一个类：存到对象存储，地址换成对象存储带签名、有有效期的地址；表、接口、界面都不动。
 */
@Service
public class BarPhotoService {

    /** 一张最多 4 MB */
    public static final int MAX_BYTES = 4 * 1024 * 1024;
    /** 只收这三种（按内容认出来的类型 → 看图时给的文件名后缀） */
    private static final Map<String, String> TYPES = Map.of("image/jpeg", ".jpg", "image/png", ".png", "image/webp", ".webp");
    /** 随机串的长度：16 个随机字节，写成 32 位十六进制 */
    private static final int TOKEN_LENGTH = 32;
    /** 一个人最近一天里传了、还没挂上的，最多几张 */
    public static final int PENDING_MAX = 30;
    /** 传了一直没挂上的，过多久真删掉（也是上面"最近一天"的那一天） */
    private static final long PENDING_HOURS = 24;
    private static final SecureRandom RANDOM = new SecureRandom();

    @Resource
    private BarPhotoMapper photoMapper;

    /** 存好的一张：编号，和看图的地址（相对地址，前端接上自己的接口地址） */
    public record Saved(Long id, String url) {
    }

    /** 上传时先看大小，超过 4 MB 直接拒，不往下读（接口里读文件之前调） */
    public static void checkSize(long bytes) {
        if (bytes > MAX_BYTES) {
            throw exception(PHOTO_TOO_BIG);
        }
    }

    /**
     * 存一张照片（还没挂到哪条记录上）。biz 是用在哪，见 BarPhotoDO.BIZ_WINE。
     * 查大小、按内容认类型；先真删掉本店一天以前传的、一直没挂上的，再看这个人最近一天还有几张没挂上（最多 30 张，类开头第 5 条）；
     * 生成随机串，存进本店。回编号和看图的地址
     */
    public Saved save(String biz, byte[] content) {
        if (content == null || content.length == 0) {
            throw exception(PHOTO_TYPE_INVALID);
        }
        checkSize(content.length);
        String mime = FileTypeUtils.getMineType(content);
        if (!TYPES.containsKey(mime)) {
            throw exception(PHOTO_TYPE_INVALID);
        }
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        LocalDateTime since = LocalDateTime.now().minusHours(PENDING_HOURS);
        photoMapper.deleteUnattachedBefore(since);
        // 只数、不读照片本身（走"谁传的、挂没挂上、什么时候传的"那个索引）。两个请求同时来可能各多放一张，不要紧
        long pending = photoMapper.selectCount(new LambdaQueryWrapper<BarPhotoDO>()
                .eq(BarPhotoDO::getUploadedBy, userId)
                .isNull(BarPhotoDO::getRefId)
                .ge(BarPhotoDO::getCreateTime, since));
        if (pending >= PENDING_MAX) {
            throw exception(PHOTO_TOO_MANY);
        }
        BarPhotoDO photo = new BarPhotoDO();
        photo.setBiz(biz);
        photo.setMime(mime);
        photo.setSize(content.length);
        photo.setContent(content);
        photo.setToken(newToken());
        photo.setUploadedBy(userId);
        photoMapper.insert(photo);
        return new Saved(photo.getId(), urlOf(photo));
    }

    /**
     * 把传好的照片挂到一条记录上（存酒是 bar_wine_log 的编号），回看图的地址。
     * 只挂本店的、用途对得上的、还没挂过的（带条件更新，两个请求拿同一张照片只成功一个）；挂不上报"照片没传上，请重拍"
     */
    public String attach(Long photoId, String biz, Long refId) {
        Long loginUserId = SecurityFrameworkUtils.getLoginUserId();
        LambdaUpdateWrapper<BarPhotoDO> uw = new LambdaUpdateWrapper<BarPhotoDO>()
                .set(BarPhotoDO::getRefId, refId)
                .eq(BarPhotoDO::getId, photoId)
                .eq(BarPhotoDO::getBiz, biz)
                .isNull(BarPhotoDO::getRefId);
        if (loginUserId != null) {
            uw.eq(BarPhotoDO::getUploadedBy, loginUserId);
        }
        int rows = photoId == null ? 0 : photoMapper.update(null, uw);
        if (rows == 0) {
            throw exception(PHOTO_NOT_EXISTS);
        }
        // 照片本身不用读，只取编号和随机串拼地址
        BarPhotoDO photo = photoMapper.selectOne(new LambdaQueryWrapper<BarPhotoDO>()
                .select(BarPhotoDO::getId, BarPhotoDO::getToken)
                .eq(BarPhotoDO::getId, photoId));
        return urlOf(photo);
    }

    /**
     * 这张照片挂在哪条记录上（本店的、用途对得上的；不读照片本身）。还没挂上、查不到回空。
     * 存酒编辑认"上一次其实存上了"用：回包丢了再点保存，同一张照片已经挂在这一瓶的记录上，就当照片没改（见 BarWineService.edit）
     */
    public Long refOf(Long photoId, String biz) {
        if (photoId == null) {
            return null;
        }
        BarPhotoDO photo = photoMapper.selectOne(new LambdaQueryWrapper<BarPhotoDO>()
                .select(BarPhotoDO::getId, BarPhotoDO::getRefId)
                .eq(BarPhotoDO::getId, photoId)
                .eq(BarPhotoDO::getBiz, biz));
        return photo == null ? null : photo.getRefId();
    }

    /**
     * 看图用：不分店查（看图的人不用登录，不知道是哪家店）。已经挂到记录上、随机串也对得上才回，别的（查不到、对不上、还没挂上）都回空。
     * 先只查编号、随机串、挂没挂上这几栏，对上了才按编号读照片本身（类开头第 3 条）：随机串不对的请求不从数据库读出照片。
     * 随机串用定长比较，比的快慢跟错在第几位无关
     */
    public BarPhotoDO read(Long id, String token) {
        if (id == null || token == null || token.length() != TOKEN_LENGTH) {
            return null;
        }
        BarPhotoDO head = TenantUtils.executeIgnore(() -> photoMapper.selectOne(new LambdaQueryWrapper<BarPhotoDO>()
                .select(BarPhotoDO::getId, BarPhotoDO::getToken, BarPhotoDO::getRefId)
                .eq(BarPhotoDO::getId, id)));
        if (head == null || head.getToken() == null || head.getRefId() == null) {
            return null;
        }
        boolean same = MessageDigest.isEqual(head.getToken().getBytes(StandardCharsets.US_ASCII),
                token.getBytes(StandardCharsets.US_ASCII));
        if (!same) {
            return null;
        }
        BarPhotoDO photo = TenantUtils.executeIgnore(() -> photoMapper.selectById(id));
        return photo == null || photo.getContent() == null ? null : photo;
    }

    /** 看图时给的文件名，比如 photo-12.jpg（后缀跟着认出来的类型） */
    public static String fileName(BarPhotoDO photo) {
        return "photo-" + photo.getId() + TYPES.getOrDefault(photo.getMime(), "");
    }

    /** 看图的地址：/bar/photo/view?id=..&k=..。相对地址，不写死域名（商家端在前面接上接口地址） */
    public static String urlOf(BarPhotoDO photo) {
        return "/bar/photo/view?id=" + photo.getId() + "&k=" + photo.getToken();
    }

    private static String newToken() {
        byte[] bytes = new byte[TOKEN_LENGTH / 2];
        RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

}
