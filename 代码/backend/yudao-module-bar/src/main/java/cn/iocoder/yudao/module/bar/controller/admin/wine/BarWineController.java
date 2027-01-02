package cn.iocoder.yudao.module.bar.controller.admin.wine;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPhotoDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarWineDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarWineLogDO;
import cn.iocoder.yudao.module.bar.enums.BarModules;
import cn.iocoder.yudao.module.bar.service.BarBizDayService;
import cn.iocoder.yudao.module.bar.service.BarModuleService;
import cn.iocoder.yudao.module.bar.service.BarPermService;
import cn.iocoder.yudao.module.bar.service.BarPhotoService;
import cn.iocoder.yudao.module.bar.service.BarStaffNameService;
import cn.iocoder.yudao.module.bar.service.BarWineService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.Data;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 存酒取酒的接口（增值模块）。每个接口第一行先看这家店的模块开关，规矩见 BarWineService。
 *
 * 存酒是客人的东西，店里不续费也得让客人取走。所以这个模块关掉以后（以前开通过），只停"新存、拍照、设默认天数"：
 * - 第一行 moduleService.require(WINE)（现在开着才行）：store、photo-upload、order-items、setting、setting-save。
 * - 第一行 moduleService.requireEverOn(WINE)（开通过就行，现在关着也放行）：list、get、take、extend、void、edit、undo-take、history。
 *   这是"模块接口第一行 require"的例外，只在这里。从没开通过的店，哪个接口都调不通。
 * 名单多回一个 readonly（模块现在关着），界面上没有"新增存酒"和拍照；工作台的"存酒即将到期"也只在开着时取（商家端管）。
 *
 * 谁能做什么：存、取、查，店里的人都能做，每次都记着是谁；延期、作废、编辑、撤销上次取酒、按手机号查历史、设默认存放天数只有店主
 * （permService.requireOwner，作废是 wineService.requireCanVoid，放在模块开关那一行后面：先看模块、再看人）。
 * 平台进店只能看：这里的 POST 都被 BarVisitGuard 拦下，GET（含只给店主看的历史）能看。
 *
 * 手机号：完整的只回给店主（customerPhone），别人只拿尾号（phoneTail），历史只给店主。
 * "还剩几天""过期了没有"按今天的营业日算（过了半夜还是同一个营业晚上），不按手机的日历日期；
 * 哪天存的也回营业日（storedDate，到期日就是从它往后数的），界面上"存入""来自 A3 · 11-29"写它。
 * 回包丢了再点一次，都不会做两遍：
 * - 存酒、取酒带操作编号（requestId）：同一个编号同一次的，后端认出做过了原样回成功（见 BarWineService 第一部分第 5 条、第二部分第 4 条）。
 * - 撤销上次取酒带上店主看着的那一条取酒（logId）：那一次已经撤了、最近一条就是撤它的，认出做过了回成功；
 *   最近一次已经不是它（又有人取过）就拒。
 * - 编辑改余量带上打开时看到的余量（remainSeen）：跟现在的对不上就拒，不把别人刚取的那一下盖掉；别的几样改两遍结果一样，
 *   照片也一样（带的这张已经挂在这一瓶自己的记录上，就当没改，见 BarWineService 第四部分第 1 条）。
 * - 延期带上店主看着的到期日（expireSeen）：跟现在的对不上（刚延过）就拒，不会延两回。
 */
@Tag(name = "酒吧 - 存酒")
@RestController
@RequestMapping("/bar/wine")
@Validated
@cn.iocoder.yudao.module.bar.framework.BarRetryOnDeadlock
public class BarWineController {

    @Resource
    private cn.iocoder.yudao.module.bar.service.BarWineWakeService wakeService;
    @Resource
    private BarWineService wineService;
    @Resource
    private BarModuleService moduleService;
    @Resource
    private BarPermService permService;
    @Resource
    private cn.iocoder.yudao.module.bar.service.BarDeptService deptService;
    @Resource
    private BarPhotoService photoService;
    @Resource
    private BarStaffNameService staffNameService;
    @Resource
    private BarBizDayService bizDayService;

    @PostMapping("/use-at")
    @Operation(summary = "6.2 开台顺手取酒：把这瓶存着的酒标成在这张单的桌上饮用中（orderId 空是取消）。存酒模块开着或者开过都行")
    public CommonResult<Boolean> useAt(@Valid @RequestBody UseAtVO reqVO) {
        moduleService.requireEverOn(BarModules.WINE);
        wineService.useAt(reqVO.getId(), reqVO.getOrderId());
        return success(true);
    }

    @lombok.Data
    public static class UseAtVO {
        @jakarta.validation.constraints.NotNull(message = "请选哪一瓶")
        private Long id;
        private Long orderId;
    }

    @GetMapping("/list")
    @Operation(summary = "还存着的酒，快到期的在前。店员按称呼、4 位尾号找（输满 11 位只拿最后 4 位）；店主多一种完整手机号；无「查看全部存酒」权限须输入手机号查")
    public CommonResult<ListVO> list(@RequestParam(value = "keyword", required = false) String keyword) {
        moduleService.requireEverOn(BarModules.WINE);
        boolean owner = permService.current().isOwner();
        boolean canViewAll = wineService.canViewAllWine();
        ListVO vo = new ListVO();
        vo.setReadonly(!moduleService.isOn(BarModules.WINE));
        vo.setCanViewAll(canViewAll);
        if (!canViewAll && !BarWineService.isPhoneSearchKeyword(keyword)) {
            vo.setNeedPhoneSearch(true);
            vo.setList(List.of());
            vo.setStoredCount(0);
            vo.setSoonCount(0);
            vo.setExpiredCount(0);
            return success(vo);
        }
        vo.setNeedPhoneSearch(false);
        LocalDate today = bizDayService.today();
        Map<Long, String> names = new HashMap<>();
        List<BarWineDO> found = wineService.getStoredList(keyword, owner);
        Set<Long> allowedWineUsers = deptService.allowedDeptUserIds(permService.current());
        Map<Long, Long> marketingMap = wineService.marketingStaffByOrderIds(found.stream().map(BarWineDO::getOrderId).toList());
        if (allowedWineUsers != null) {
            found = found.stream().filter(w -> {
                Long mkt = w.getOrderId() == null ? null : marketingMap.get(w.getOrderId());
                return (w.getStoredBy() != null && allowedWineUsers.contains(w.getStoredBy()))
                        || (mkt != null && allowedWineUsers.contains(mkt));
            }).toList();
        }
        // 能不能撤销上次取酒只有店主看得到，店员不用去查
        Map<Long, BarWineLogDO> latest = owner ? wineService.latestLogs(found.stream().map(BarWineDO::getId).toList()) : Map.of();
        Map<Long, LocalDate> storedDates = wineService.storedDates(found);
        vo.setList(found.stream().map(w -> toVO(w, today, owner, names, latest.get(w.getId()), storedDates.get(w.getId()), marketingMap)).toList());
        // 上面那几个数说的是全店，不跟着搜索变（无查看全店权限或限部门范围时仅返回匹配数）
        List<BarWineDO> whole = (!canViewAll || allowedWineUsers != null) ? found : (keyword == null || keyword.isBlank() ? found : wineService.getStoredList(null, owner));
        vo.setStoredCount(whole.size());
        vo.setSoonCount((int) whole.stream().map(w -> daysLeft(today, w)).filter(d -> d >= 0 && d <= BarWineService.SOON_DAYS).count());
        vo.setExpiredCount((int) whole.stream().filter(w -> daysLeft(today, w) < 0).count());
        return success(vo);
    }

    @GetMapping("/manage")
    @Operation(summary = "1.0.6 #7 / 1.0.9 #15 存取酒全维管理查询（存酒时间/手机号/酒卡号/桌号/营销/姓名/酒名/到期时间/整瓶余瓶，从最近到过去）")
    public CommonResult<ManageRespVO> manage(
            @RequestParam(value = "storedFrom", required = false) LocalDate storedFrom,
            @RequestParam(value = "storedTo", required = false) LocalDate storedTo,
            @RequestParam(value = "expireFrom", required = false) LocalDate expireFrom,
            @RequestParam(value = "expireTo", required = false) LocalDate expireTo,
            @RequestParam(value = "phone", required = false) String phone,
            @RequestParam(value = "cardNo", required = false) String cardNo,
            @RequestParam(value = "tableNo", required = false) String tableNo,
            @RequestParam(value = "customerName", required = false) String customerName,
            @RequestParam(value = "productName", required = false) String productName,
            @RequestParam(value = "bottleType", required = false) String bottleType,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "staffId", required = false) Long staffId) {
        moduleService.requireEverOn(BarModules.WINE);
        boolean owner = permService.current().isOwner();
        boolean canViewAll = wineService.canViewAllWine();
        ManageRespVO vo = new ManageRespVO();
        vo.setReadonly(!moduleService.isOn(BarModules.WINE));
        vo.setCanViewAll(canViewAll);
        if (!canViewAll && !BarWineService.isPhoneSearchKeyword(phone)) {
            vo.setNeedPhoneSearch(true);
            vo.setList(List.of());
            return success(vo);
        }
        vo.setNeedPhoneSearch(false);
        LocalDate today = bizDayService.today();
        Map<Long, String> names = new HashMap<>();
        // 1.1.0 Batch 2 Helium P1-6：将 view_dept_ids 授权员工范围直接下推至 SQL 条件，避免先 LIMIT 500 再过滤漏数据
        Set<Long> allowed = deptService.allowedDeptUserIds(permService.current());
        List<BarWineDO> found = wineService.manageList(new BarWineService.ManageQuery(
                storedFrom, storedTo, expireFrom, expireTo, phone, cardNo, tableNo, customerName, productName, bottleType, status, staffId), owner, allowed);
        Map<Long, LocalDate> storedDates = wineService.storedDates(found);
        Map<Long, Long> marketingMap = wineService.marketingStaffByOrderIds(found.stream().map(BarWineDO::getOrderId).toList());
        Map<Long, BarWineLogDO> latest = owner ? wineService.latestLogs(found.stream().map(BarWineDO::getId).toList()) : Map.of();
        vo.setList(found.stream().map(w -> toVO(w, today, owner, names, latest.get(w.getId()), storedDates.get(w.getId()), marketingMap)).toList());
        return success(vo);
    }

    @GetMapping("/stock-stats")
    @Operation(summary = "1.0.6 #8 存酒状况合并总存酒库统计（今日/昨日/本月/自定义营业日/总存酒库 + 整瓶/余瓶 + 单品存/取/过期/净增）")
    public CommonResult<BarWineService.StockStatsResult> stockStats(
            @RequestParam(value = "range", required = false) String range,
            @RequestParam(value = "startDate", required = false) LocalDate startDate,
            @RequestParam(value = "endDate", required = false) LocalDate endDate,
            @RequestParam(value = "bottleType", required = false) String bottleType) {
        moduleService.requireEverOn(BarModules.WINE);
        return success(wineService.stockStats(range, startDate, endDate, bottleType));
    }

    @GetMapping("/stock-detail")
    @Operation(summary = "1.0.6 #8e / 1.0.9 #16 单品存酒/取酒订单明细下钻（支持电话/客人姓名/桌台号/营销筛选）")
    public CommonResult<List<BarWineService.StockDetailRow>> stockDetail(
            @RequestParam("kind") String kind,
            @RequestParam("productName") String productName,
            @RequestParam(value = "range", required = false) String range,
            @RequestParam(value = "startDate", required = false) LocalDate startDate,
            @RequestParam(value = "endDate", required = false) LocalDate endDate,
            @RequestParam(value = "bottleType", required = false) String bottleType,
            @RequestParam(value = "phone", required = false) String phone,
            @RequestParam(value = "customerName", required = false) String customerName,
            @RequestParam(value = "tableNo", required = false) String tableNo,
            @RequestParam(value = "staffId", required = false) Long staffId) {
        moduleService.requireEverOn(BarModules.WINE);
        boolean owner = permService.current().isOwner();
        return success(wineService.stockDetail(kind, productName, range, startDate, endDate, bottleType, owner,
                phone, customerName, tableNo, staffId));
    }

    @GetMapping("/get")
    @Operation(summary = "一瓶存酒，和它的存取记录。店员只取得到存着的")
    public CommonResult<WineVO> get(@RequestParam("id") Long id) {
        moduleService.requireEverOn(BarModules.WINE);
        boolean owner = permService.current().isOwner();
        BarWineDO wine = wineService.get(id, owner);
        Map<Long, Long> marketingMap = wine.getOrderId() == null ? Map.of() : wineService.marketingStaffByOrderIds(List.of(wine.getOrderId()));
        Set<Long> allowedGetUsers = deptService.allowedDeptUserIds(permService.current());
        if (allowedGetUsers != null) {
            Long mkt = wine.getOrderId() == null ? null : marketingMap.get(wine.getOrderId());
            boolean inScope = (wine.getStoredBy() != null && allowedGetUsers.contains(wine.getStoredBy()))
                    || (mkt != null && allowedGetUsers.contains(mkt));
            if (!inScope) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception(
                        cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.PERM_DENIED, "查看该部门存酒");
            }
        }
        List<BarWineLogDO> logs = wineService.getLogList(wine.getId());
        Map<Long, String> names = new HashMap<>();
        WineVO vo = toVO(wine, bizDayService.today(), owner, names, logs.isEmpty() ? null : logs.get(0),
                wineService.storedDates(List.of(wine)).get(wine.getId()), marketingMap);
        vo.setLogs(logs.stream().map(l -> toLogVO(l, names)).toList());
        return success(vo);
    }

    @GetMapping("/history")
    @Operation(summary = "按完整手机号查这位客人所有的酒（在存、已取完、已作废），晚存的在前。只有店主")
    public CommonResult<List<WineVO>> history(@RequestParam(value = "phone", required = false) String phone) {
        moduleService.requireEverOn(BarModules.WINE);
        permService.requireOwner("查存酒历史");
        LocalDate today = bizDayService.today();
        Map<Long, String> names = new HashMap<>();
        List<BarWineDO> wines = wineService.history(phone);
        Map<Long, BarWineLogDO> latest = wineService.latestLogs(wines.stream().map(BarWineDO::getId).toList());
        Map<Long, LocalDate> storedDates = wineService.storedDates(wines);
        Map<Long, Long> marketingMap = wineService.marketingStaffByOrderIds(wines.stream().map(BarWineDO::getOrderId).toList());
        return success(wines.stream().map(w -> toVO(w, today, true, names, latest.get(w.getId()), storedDates.get(w.getId()), marketingMap)).toList());
    }

    @PostMapping("/store")
    @Operation(summary = "存酒：从酒单选、手填自带的酒，或者从单上存（带 orderId）。回存进去的那几瓶的编号")
    public CommonResult<List<Long>> store(@Valid @RequestBody StoreVO r) {
        moduleService.require(BarModules.WINE);
        return success(wineService.store(new BarWineService.StoreCmd(r.getProductId(), r.getProductName(), r.getSpecText(),
                r.getOrderId(), r.getCopyCustomerFrom(), r.getCustomerName(), r.getCustomerPhone(), r.getRemain(), r.getCount(),
                r.getLocker(), r.getDays(), r.getPhotoId(), r.getRequestId())));
    }

    @PostMapping("/store-batch")
    @Operation(summary = "0.8.0 #11 批量存酒：单事务从酒水单多选商品入柜（默认整支）")
    public CommonResult<List<Long>> storeBatch(@Valid @RequestBody StoreBatchVO r) {
        moduleService.require(BarModules.WINE);
        List<BarWineService.StoreBatchItem> list = r.getItems().stream()
                .map(x -> new BarWineService.StoreBatchItem(x.getProductId(), x.getProductName(), x.getCount(), x.getSpecText(), Boolean.TRUE.equals(x.getFromOrder()), x.getRemain()))
                .toList();
        return success(wineService.storeBatch(list, r.getOrderId(), r.getCustomerName(), r.getCustomerPhone(), r.getLocker(), r.getDays(), r.getRequestId()));
    }

    @PostMapping("/return-locker")
    @Operation(summary = "1.0.1 PM-Bug#1 取酒回存原柜：锁定原存酒记录清空在桌饮用状态，保留原余量（允许按实测调低或换格口），杜绝新增重复存酒与虚增整支")
    public CommonResult<Long> returnLocker(@Valid @RequestBody ReturnLockerVO r) {
        moduleService.require(BarModules.WINE);
        return success(wineService.returnToLocker(r.getId(), r.getOrderId(), r.getRemain(), r.getLocker(), r.getRequestId()));
    }

    @GetMapping("/order-items")
    @Operation(summary = "在单上存酒之前：这张单上能存的酒（按酒款 + 规格分开）、每样还能存几瓶、能沿用的客人（还存着的那几瓶里最近的，只有尾号）")
    public CommonResult<OrderItemsVO> orderItems(@RequestParam("orderId") Long orderId) {
        moduleService.require(BarModules.WINE);
        BarWineService.OrderItems items = wineService.orderItems(orderId);
        OrderItemsVO vo = new OrderItemsVO();
        vo.setOrderId(items.orderId());
        vo.setTableNo(items.tableNo());
        vo.setProducts(items.products().stream().map(p -> {
            OrderProductVO pv = new OrderProductVO();
            pv.setProductId(p.productId());
            pv.setProductName(p.productName());
            pv.setSpecText(p.specText());
            pv.setPicUrl(p.picUrl());
            pv.setQuantity(p.quantity());
            pv.setStored(p.stored());
            pv.setRefunded(p.refunded());
            pv.setLeft(p.left());
            pv.setStoragePolicy(p.storagePolicy());
            pv.setCategoryId(p.categoryId());
            pv.setCategoryName(p.categoryName());
            pv.setUnitName(p.unitName());
            pv.setPrice(p.price());
            return pv;
        }).toList());
        vo.setInUseWines(items.inUseWines().stream().map(w -> {
            InUseWineVO iw = new InUseWineVO();
            iw.setWineId(w.wineId());
            iw.setProductId(w.productId());
            iw.setProductName(w.productName());
            iw.setSpecText(w.specText());
            iw.setPicUrl(w.picUrl());
            iw.setRemain(w.remain());
            iw.setLocker(w.locker());
            iw.setCardNo(w.cardNo());
            iw.setCustomerName(w.customerName());
            iw.setPhoneTail(w.phoneTail());
            iw.setStoragePolicy(w.storagePolicy());
            return iw;
        }).toList());
        vo.setCanStoreOther(items.canStoreOther());
        vo.setHasStorable(items.hasStorable());
        if (items.customer() != null) {
            OrderCustomerVO cv = new OrderCustomerVO();
            cv.setWineId(items.customer().wineId());
            cv.setCustomerName(items.customer().customerName());
            cv.setPhoneTail(items.customer().phoneTail());
            vo.setCustomer(cv);
        }
        return success(vo);
    }

    @PostMapping("/photo-upload")
    @Operation(summary = "传一张存酒照片（multipart 的 file），回 {id, url}。最多 4 MB，只收 JPG、PNG、WEBP")
    public CommonResult<PhotoVO> photoUpload(@RequestParam("file") MultipartFile file) throws IOException {
        moduleService.require(BarModules.WINE);
        // 超过 4 MB 先拒，不往下读
        BarPhotoService.checkSize(file.getSize());
        BarPhotoService.Saved saved = photoService.save(BarPhotoDO.BIZ_WINE, file.getBytes());
        PhotoVO vo = new PhotoVO();
        vo.setId(saved.id());
        vo.setUrl(saved.url());
        return success(vo);
    }

    @PostMapping("/take")
    @Operation(summary = "取酒：要报对完整手机号。可以只取一部分：填取完之后还剩多少，0 是全取走。带操作编号防重复")
    public CommonResult<Boolean> take(@Valid @RequestBody TakeVO r) {
        moduleService.requireEverOn(BarModules.WINE);
        wineService.take(r.getId(), r.getCustomerPhone(), r.getRemainAfter(), r.getPhotoId(), r.getRequestId());
        return success(true);
    }

    @PostMapping("/take-batch")
    @Operation(summary = "1.0.9 #13 原子批量整支取酒：支持整单取或勾选多瓶核验完整手机号一次取走")
    public CommonResult<Integer> takeBatch(@Valid @RequestBody TakeBatchVO r) {
        moduleService.requireEverOn(BarModules.WINE);
        return success(wineService.takeBatch(r.getIds(), r.getCustomerPhone(), r.getRequestId()));
    }

    @GetMapping("/table-phones")
    @Operation(summary = "0.7.4 P0-4/P1-1 获取某张在座订单的脱敏手机号选项（预订号 + 本单开台后的充值号，绝不下发完整号）")
    public CommonResult<List<BarWineService.TablePhoneOption>> tablePhones(@RequestParam("orderId") Long orderId) {
        moduleService.requireEverOn(BarModules.WINE);
        return success(wineService.tablePhones(orderId));
    }

    @PostMapping("/sms-send")
    @Operation(summary = "0.7.4 P0-4 发送取酒 6 位短信验证码（支持直接传 phone，或传 orderId + phoneSource 由后端安全解析，透传客户端 IP 与操作员防刷）")
    public CommonResult<WineSmsRespVO> smsSend(@RequestBody WineSmsReqVO r, jakarta.servlet.http.HttpServletRequest request) {
        moduleService.requireEverOn(BarModules.WINE);
        String clientIp = cn.iocoder.yudao.module.bar.controller.admin.auth.BarAuthController.clientIp(request);
        cn.iocoder.yudao.module.bar.service.BarSmsCodeService.SendResult res = wineService.sendTakeSms(r.getPhone(), r.getOrderId(), r.getPhoneSource(), clientIp);
        WineSmsRespVO vo = new WineSmsRespVO();
        vo.setExpiresIn(res.expiresIn());
        vo.setMockCode(res.mockCode());
        return success(vo);
    }

    @GetMapping("/smart-find")
    @Operation(summary = "0.7.3/0.7.4 #9 智能取酒查询：支持按 11 位手机号、orderId+phoneSource 或「酒卡号 + 取酒号」查在存酒")
    public CommonResult<List<WineVO>> smartFind(
            @RequestParam(value = "phone", required = false) String phone,
            @RequestParam(value = "orderId", required = false) Long orderId,
            @RequestParam(value = "phoneSource", required = false) String phoneSource,
            @RequestParam(value = "cardNo", required = false) String cardNo,
            @RequestParam(value = "takeCode", required = false) String takeCode) {
        moduleService.requireEverOn(BarModules.WINE);
        boolean byCard = (cardNo != null && !cardNo.isBlank()) || (takeCode != null && !takeCode.isBlank());
        List<BarWineDO> wines = byCard
                ? wineService.smartFindByCard(cardNo, takeCode)
                : wineService.smartFindByPhone(wineService.resolvePhone(phone, orderId, phoneSource));
        LocalDate today = bizDayService.today();
        boolean owner = permService.current().isOwner();
        Map<Long, String> names = new HashMap<>();
        Map<Long, LocalDate> storedDates = wineService.storedDates(wines);
        // 安全红线：仅当已校验取酒码（takeCode 非空）或店主时才返回 takeCode，仅凭酒卡号查预览绝不泄码
        boolean verifiedCardCode = byCard && takeCode != null && !takeCode.isBlank();
        boolean exposeTakeCode = owner || verifiedCardCode;
        return success(wines.stream().map(w -> {
            WineVO vo = toVO(w, today, owner, names, null, storedDates.get(w.getId()));
            if (!exposeTakeCode) {
                vo.setTakeCode(null);
            }
            return vo;
        }).toList());
    }

    @PostMapping("/smart-take")
    @Operation(summary = "0.7.3/0.7.4 #9 智能核验取酒：支持「手机号/phoneSource + 6 位短信验证码」或「酒卡号 + 取酒号」")
    public CommonResult<Integer> smartTake(@Valid @RequestBody SmartTakeVO r) {
        moduleService.requireEverOn(BarModules.WINE);
        List<Long> ids = r.getWineIds();
        if ((ids == null || ids.isEmpty()) && r.getWineId() != null) {
            ids = List.of(r.getWineId());
        }
        return success(wineService.smartTake(ids, r.getOrderId(), r.getRemainAfter(),
                r.getPhone(), r.getPhoneSource(), r.getSmsCode(), r.getCardNo(), r.getTakeCode(), r.getRequestId()));
    }

    @PostMapping("/extend")
    @Operation(summary = "延期。只有店主能做。带上看着的到期日，刚延过的不再延一次")
    public CommonResult<Boolean> extend(@Valid @RequestBody ExtendVO r) {
        moduleService.requireEverOn(BarModules.WINE);
        permService.requireOwner("延期");
        wineService.extend(r.getId(), r.getDays(), r.getExpireSeen());
        return success(true);
    }

    // ========== 0.6.0 存酒到期唤醒（BarWineWakeService） ==========

    @GetMapping("/wake-list")
    @Operation(summary = "0.6.0 存酒到期唤醒的名单：7 天之内到期和已经过期的，按手机号一位客人一行，带手机号。要看营业数且有查看全部存酒权")
    public CommonResult<List<cn.iocoder.yudao.module.bar.service.BarWineWakeService.Guest>> wakeList() {
        moduleService.requireEverOn(BarModules.WINE);
        permService.requireSeeSales();
        // Carbon P1-2：关闭 canViewAllWine 权限的岗位禁止拉取全店存酒客户名单
        if (!wineService.canViewAllWine()) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception(
                    cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.PERM_DENIED, "查看全部存酒订单");
        }
        return success(wakeService.wakeList());
    }

    @PostMapping("/wake-mark")
    @Operation(summary = "0.6.0 记一次联系（channel 1 打电话 2 发短信 3 复制话术），3 天之内这位客人归到已唤醒。回发没发出短信。要看营业数且有查看全部存酒权")
    public CommonResult<Boolean> wakeMark(@Valid @RequestBody WakeMarkVO r) {
        moduleService.requireEverOn(BarModules.WINE);
        permService.requireSeeSales();
        if (!wineService.canViewAllWine()) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception(
                    cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.PERM_DENIED, "查看全部存酒订单");
        }
        return success(wakeService.mark(r.getPhone(), r.getChannel(), null));
    }

    @PostMapping("/extend-batch")
    @Operation(summary = "0.6.0 / 1.0.9 P1-2 批量续期：几瓶一起延 7、15、30、60 天（支持 requestId 幂等），有一瓶不成全都不成。只有店主")
    public CommonResult<Integer> extendBatch(@Valid @RequestBody ExtendBatchVO r) {
        moduleService.requireEverOn(BarModules.WINE);
        permService.requireOwner("延期");
        return success(wakeService.extendBatch(r.getIds(), r.getDays(), r.getRequestId()));
    }

    @Data
    public static class WakeMarkVO {
        private String phone;
        private Integer channel;
    }

    @Data
    public static class ExtendBatchVO {
        private List<Long> ids;
        private Integer days;
        @Size(max = 64, message = "操作编号最多 64 位")
        private String requestId;
    }

    @PostMapping("/void")
    @Operation(summary = "作废。只有店主能做")
    public CommonResult<Boolean> voidWine(@Valid @RequestBody VoidVO r) {
        moduleService.requireEverOn(BarModules.WINE);
        // 谁能作废只在 BarWineService.canVoid 一处定（退单、退款被存酒拦下时报错里怎么写也照它）
        wineService.requireCanVoid();
        wineService.voidWine(r.getId(), r.getReason());
        return success(true);
    }

    @PostMapping("/edit")
    @Operation(summary = "编辑一瓶存酒（称呼、手机号、酒、酒柜格子、余量、照片）。只有店主，只有存着的能改")
    public CommonResult<Boolean> edit(@Valid @RequestBody EditVO r) {
        moduleService.requireEverOn(BarModules.WINE);
        permService.requireOwner("编辑存酒");
        wineService.edit(new BarWineService.EditCmd(r.getId(), r.getCustomerName(), r.getCustomerPhone(), r.getProductId(),
                r.getProductName(), r.getLocker(), r.getRemain(), r.getRemainSeen(), r.getPhotoId()));
        return success(true);
    }

    @PostMapping("/undo-take")
    @Operation(summary = "撤销这一瓶最近一次取酒（带上看着的那一条取酒的编号）。只有店主")
    public CommonResult<Boolean> undoTake(@Valid @RequestBody UndoVO r) {
        moduleService.requireEverOn(BarModules.WINE);
        permService.requireOwner("撤销取酒");
        wineService.undoTake(r.getId(), r.getLogId());
        return success(true);
    }

    @GetMapping("/setting")
    @Operation(summary = "存酒的设置：新存的酒默认存几天、是否开启存酒入库审核")
    public CommonResult<SettingVO> setting() {
        moduleService.require(BarModules.WINE);
        SettingVO vo = new SettingVO();
        vo.setDefaultDays(wineService.defaultDays());
        vo.setAuditRequired(wineService.isAuditRequired());
        return success(vo);
    }

    @PostMapping("/setting-save")
    @Operation(summary = "改默认存放天数：30、60、90、180 选一个（可选同步保存入库审核开关）。只有店主")
    public CommonResult<Boolean> settingSave(@Valid @RequestBody SettingVO r) {
        moduleService.require(BarModules.WINE);
        permService.requireOwner("改默认存放天数");
        wineService.saveDefaultDays(r.getDefaultDays());
        if (r.getAuditRequired() != null) {
            wineService.saveAuditRequired(Boolean.TRUE.equals(r.getAuditRequired()));
        }
        return success(true);
    }

    @PostMapping("/audit-setting")
    @Operation(summary = "1.0.2 #5 切换存酒入库审核开关（店主或有后台管理权可改）")
    public CommonResult<Boolean> saveAuditSetting(@Valid @RequestBody AuditSettingVO r) {
        moduleService.require(BarModules.WINE);
        wineService.saveAuditRequired(Boolean.TRUE.equals(r.getAuditRequired()));
        return success(true);
    }

    // ========== 转成回给界面的样子 ==========

    private static int daysLeft(LocalDate today, BarWineDO w) {
        return (int) ChronoUnit.DAYS.between(today, w.getExpireAt());
    }

    /**
     * owner：看的人是不是店主（完整手机号、能不能撤销只给店主）；latest：这一瓶最近的一条记录（算能不能撤销），不知道是空；
     * storedDate：哪个营业日存进来的（BarWineService.storedDates）
     */
    private WineVO toVO(BarWineDO w, LocalDate today, boolean owner, Map<Long, String> names, BarWineLogDO latest,
                        LocalDate storedDate) {
        return toVO(w, today, owner, names, latest, storedDate, Map.of());
    }

    private WineVO toVO(BarWineDO w, LocalDate today, boolean owner, Map<Long, String> names, BarWineLogDO latest,
                        LocalDate storedDate, Map<Long, Long> marketingByOrderId) {
        WineVO vo = new WineVO();
        vo.setId(w.getId());
        String usingAt = w.getInUseOrderId() == null ? null : wineService.inUseTableNo(w.getInUseOrderId());
        vo.setInUseTableNo(usingAt);
        vo.setInUseOrderId(usingAt == null ? null : w.getInUseOrderId());
        vo.setCustomerName(w.getCustomerName());
        vo.setCustomerPhone(owner ? w.getCustomerPhone() : null);
        vo.setPhoneTail(BarWineService.tailOf(w.getCustomerPhone()));
        vo.setProductId(w.getProductId());
        vo.setProductName(w.getProductName());
        vo.setSpecText(w.getSpecText());
        vo.setPicUrl(w.getPicUrl());
        vo.setPhotoUrl(w.getPhotoUrl());
        vo.setTableNo(w.getTableNo());
        Long mStaffId = (w.getOrderId() != null && marketingByOrderId != null) ? marketingByOrderId.get(w.getOrderId()) : null;
        vo.setMarketingStaffId(mStaffId);
        vo.setMarketingName(mStaffId == null ? null : names.computeIfAbsent(mStaffId, staffNameService::getNickname));
        vo.setReviewerName(w.getReviewerId() == null ? null : names.computeIfAbsent(w.getReviewerId(), staffNameService::getNickname));
        vo.setRemain(w.getRemain());
        vo.setLocker(w.getLocker());
        vo.setCardNo(w.getCardNo());
        String rawRid = w.getRequestId();
        String normOrderKey = rawRid != null && !rawRid.isBlank() ? rawRid.replaceFirst(":\\d+$", "") : ("W" + w.getId());
        vo.setOrderKey(normOrderKey);
        vo.setOrderId(w.getOrderId());
        Long loginUid = cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils.getLoginUserId();
        // P1-14：取酒号仅店主可见，或存酒人存入后 10 分钟内用于发卡给客人，过期即隐藏防员工长期复用
        boolean recentStoredByMe = loginUid != null && loginUid.equals(w.getStoredBy())
                && w.getStoredAt() != null && w.getStoredAt().isAfter(java.time.LocalDateTime.now().minusMinutes(10));
        vo.setTakeCode((owner || recentStoredByMe) ? w.getTakeCode() : null);
        vo.setStatus(w.getStatus());
        vo.setStoredAt(w.getStoredAt());
        vo.setStoredDate(storedDate == null ? null : storedDate.toString());
        vo.setStoredByName(names.computeIfAbsent(w.getStoredBy(), staffNameService::getNickname));
        vo.setExpireAt(w.getExpireAt().toString());
        int daysLeft = daysLeft(today, w);
        vo.setDaysLeft(daysLeft);
        boolean stored = Objects.equals(w.getStatus(), BarWineDO.STATUS_STORED);
        boolean locked = w.getPhoneMiss() != null && w.getPhoneMiss() >= BarWineService.PHONE_MISS_MAX;
        vo.setExpired(stored && daysLeft < 0);
        vo.setPhoneLocked(stored && locked);
        vo.setCanTake(stored && daysLeft >= 0 && (owner || !locked));
        vo.setCanUndo(owner && BarWineService.canUndo(latest));
        return vo;
    }

    private LogVO toLogVO(BarWineLogDO l, Map<Long, String> names) {
        LogVO lv = new LogVO();
        lv.setId(l.getId());
        lv.setType(l.getType());
        lv.setRemainAfter(l.getRemainAfter());
        // 给人看的样子：延期写"延到 12-30"（库里记的带年份），跟交班单上一个说法
        lv.setNote(BarWineService.noteText(l));
        lv.setPhotoUrl(l.getPhotoUrl());
        lv.setUndone(l.getUndoneAt() != null);
        lv.setUndoneByName(l.getUndoneBy() == null ? null : names.computeIfAbsent(l.getUndoneBy(), staffNameService::getNickname));
        lv.setUndoneAt(l.getUndoneAt());
        lv.setOperatedAt(l.getOperatedAt());
        lv.setOperatedByName(names.computeIfAbsent(l.getOperatedBy(), staffNameService::getNickname));
        return lv;
    }

    // ========== 出参 ==========

    @Data
    public static class ListVO {
        /** 一共存着几瓶 */
        private Integer storedCount;
        /** 7 天之内到期的有几瓶 */
        private Integer soonCount;
        /** 已经过期的有几瓶 */
        private Integer expiredCount;
        /** 存酒模块现在关着（以前开过）：没有"新增存酒"和拍照；查、取、延期、作废、编辑、撤销照常 */
        private Boolean readonly;
        /** 1.0.6 #7d 是否有权查看全部存酒订单 */
        private Boolean canViewAll;
        /** 1.0.6 #7d 无查看全店权限且未输入手机号/尾号时为 true */
        private Boolean needPhoneSearch;
        private List<WineVO> list;
    }

    @Data
    public static class ManageRespVO {
        private Boolean readonly;
        private Boolean canViewAll;
        private Boolean needPhoneSearch;
        private List<WineVO> list;
    }

    @Data
    public static class WineVO {
        private Long id;
        /** 6.2 在哪张桌上饮用中（开台顺手取酒，那张单还占着桌）。不在是空 */
        private String inUseTableNo;
        private Long inUseOrderId;
        private String customerName;
        /** 完整手机号：只给店主，别人是空（界面上一律用 phoneTail） */
        private String customerPhone;
        /** 手机尾号，4 位 */
        private String phoneTail;
        /** 1.0.1 P2-#7：对应酒单商品 ID（手填自带酒为 null） */
        private Long productId;
        private String productName;
        /** 从单上存的：单上那一行的规格（比如"整瓶""单杯"），界面上写在酒名后面"麦卡伦 12 年 · 整瓶"。没有规格是空 */
        private String specText;
        private String picUrl;
        /** 最近一张照片（相对地址 /bar/photo/view?id=..&k=..）。没拍过是空 */
        private String photoUrl;
        /** 从哪张单上存的：那张单当时的桌号。从存酒页直接存的是空 */
        private String tableNo;
        /** 1.0.9 #14/#15 关联订单的营销员工 ID 与姓名 */
        private Long marketingStaffId;
        private String marketingName;
        /** 1.0.9 #14 入库审核人姓名（免审直入为空） */
        private String reviewerName;
        /** 还剩多少，百分数：100 没开封，10–90 是大概剩几成，0 是取完了；整改 E 之前的老记录可能是 75、67、33、25 */
        private Integer remain;
        private String locker;
        /** 0.7.3 #9 酒卡号 */
        private String cardNo;
        /** 1.0.6 #7b 存酒单分组键（同一次存酒批量生成的酒共用） */
        private String orderKey;
        /** 关联点单 ID（若从订单存酒） */
        private Long orderId;
        /** 0.7.3 #9 取酒号（店主或本人刚存入可见，未验码的按手机号查不暴露） */
        private String takeCode;
        /** 0 存着 1 已取完 2 已作废 */
        private Integer status;
        /** 存进来的那一刻（日历上的时间） */
        private LocalDateTime storedAt;
        /**
         * 哪个营业日存进来的，形如 2026-11-30：到期日就是从这一天往后数的（过了半夜存的、头一班没交时存的，跟日历上的日子不一样）。
         * 界面上"存入""来自 A3 · 11-29"写这个日子
         */
        private String storedDate;
        private String storedByName;
        /** 到期日，形如 2026-12-12 */
        private String expireAt;
        /** 离到期还有几天（按今天的营业日）。0 是今天到期，负数是已经过期 */
        private Integer daysLeft;
        /** 过期了（存着、到期日早于今天的营业日）：谁都取不了，店主先延期 */
        private Boolean expired;
        /** 手机号连着错了 5 次：店员取不了，要店主来 */
        private Boolean phoneLocked;
        /** 看的人现在能不能取这一瓶：存着、没过期，店员还要没被锁住 */
        private Boolean canTake;
        /** 能不能撤销上次取酒：只有店主，而且最近一条记录是没撤销过的取酒 */
        private Boolean canUndo;
        /** 存取记录，晚的在前。只有 get 带 */
        private List<LogVO> logs;
    }

    @Data
    public static class LogVO {
        private Long id;
        /** 1 存入 2 取酒 3 延期 4 作废 5 编辑 6 撤销取酒 */
        private Integer type;
        private Integer remainAfter;
        /** 延期到哪天（"延到 12-30"，只写月日）、为什么作废、编辑改了什么（手机号只写尾号）、撤销的是哪一次取酒 */
        private String note;
        /** 这一次拍的照片。没拍是空 */
        private String photoUrl;
        /** 这次取酒后来被店主撤销了 */
        private Boolean undone;
        private String undoneByName;
        private LocalDateTime undoneAt;
        private String operatedByName;
        private LocalDateTime operatedAt;
    }

    @Data
    public static class OrderItemsVO {
        private Long orderId;
        private String tableNo;
        /** 单上能存的酒：一款酒的一个规格一行（"麦卡伦 12 年 · 单杯"和"整瓶"是两行） */
        private List<OrderProductVO> products;
        /** v1.7.0 #5：本桌已取酒未归柜（在饮中）酒水，支持原瓶回存 */
        private List<InUseWineVO> inUseWines;
        /** v1.7.0 #5：当前操作员是否拥有「其他存酒」权限 */
        private Boolean canStoreOther;
        /** v1.7.0 #5：本桌是否存在任意剩余可存酒水或可回存的在饮取酒 */
        private Boolean hasStorable;
        /** 从这张单存过、还存着的那几瓶里最近的那一瓶的客人；没有（没存过、存过的都取完或作废了）是空 */
        private OrderCustomerVO customer;
    }

    @Data
    public static class InUseWineVO {
        private Long wineId;
        private Long productId;
        private String productName;
        private String specText;
        private String picUrl;
        private Integer remain;
        private String locker;
        private String cardNo;
        private String customerName;
        private String phoneTail;
        private Integer storagePolicy;
    }

    @Data
    public static class OrderProductVO {
        private Long productId;
        private String productName;
        /** 单上的规格（比如"单杯""整瓶"），没有规格是空。存的时候原样带回 specText */
        private String specText;
        private String picUrl;
        /**
         * 单上这个规格的份数 = 点的 − 退的 − 结清后退款拿掉的（按杯退满了钱的杯、退了券的套餐杯，见 BarPayService.refundTakenCups；
         * 按杯只退一部分的补偿不扣），送的也算客人的
         */
        private Integer quantity;
        /** 已经从这张单存了几瓶这个规格的（作废的不算） */
        private Integer stored;
        /**
         * 结清后退款拿掉了几份（quantity 已经扣掉了）。退过款、份数扣到 0 的这一样照样列出来，
         * 商家端还能存 0 瓶、又是退款拿掉的，灰着写"已退款"（不是"已存满"）
         */
        private Integer refunded;
        /** v1.7.0 #5：本桌该款剩余可存数量 = max(0, quantity - stored) */
        private Integer left;
        /** v1.7.0 #5：商品存酒策略（1 仅整支 2 全部可存） */
        private Integer storagePolicy;
        private Long categoryId;
        private String categoryName;
        private String unitName;
        private Integer price;
    }

    @Data
    public static class OrderCustomerVO {
        /** 那一瓶的编号：沿用这位客人时，存酒带 copyCustomerFrom */
        private Long wineId;
        private String customerName;
        private String phoneTail;
    }

    @Data
    public static class PhotoVO {
        private Long id;
        /** 看图的地址（相对地址），不用登录 */
        private String url;
    }

    // ========== 入参 ==========

    @Data
    public static class StoreVO {
        /** 客人称呼。沿用同一张单上的客人（copyCustomerFrom）时不用填 */
        @Size(max = 20, message = "称呼最多 20 个字")
        private String customerName;
        /** 客人手机号，11 位。沿用同一张单上的客人时不用填 */
        @Pattern(regexp = "^1\\d{10}$", message = "手机号填 11 位")
        private String customerPhone;
        /** 酒单上的哪款（从单上存的，就是单上的哪款）。不在酒单上的酒不填这个，填下面的酒名 */
        private Long productId;
        @Size(max = 64, message = "酒名最多 64 个字")
        private String productName;
        /** 从单上存：单上哪个规格（order-items 回的 specText 原样带回，没有规格不填）。不是从单上存的不看它 */
        @Size(max = 200, message = "规格最多 200 个字")
        private String specText;
        /** 从哪张单上存（结账页、已结清没清台的桌上点的"存酒"）。从存酒页存的不填 */
        private Long orderId;
        /** 沿用同一张单上已经存过的那一瓶的客人（那一瓶的编号） */
        private Long copyCustomerFrom;
        /** 还剩多少，百分数：100 没开封，10、20……90 是大概剩几成 */
        @NotNull(message = "请选还剩多少")
        private Integer remain;
        /** 几瓶。开过的只能是 1 */
        @NotNull(message = "请填几瓶")
        private Integer count;
        @Size(max = 20, message = "酒柜格子最多 20 个字")
        private String locker;
        /** 存几天。不填用店主设的默认天数 */
        @Min(value = 1, message = "至少存 1 天") @Max(value = 730, message = "最多存两年")
        private Integer days;
        /** 照片（photo-upload 回的编号）。只存一瓶时才能带 */
        private Long photoId;
        /** 操作编号（防重复）：同一次存酒用同一个 */
        @Size(max = 36, message = "操作编号最多 36 位")
        private String requestId;

        @AssertTrue(message = "请选是哪款酒，或者填上酒名")
        public boolean isProductGiven() {
            return productId != null || (productName != null && !productName.isBlank());
        }

        @AssertTrue(message = "请填客人的称呼")
        public boolean isNameGiven() {
            return copyCustomerFrom != null || (customerName != null && !customerName.isBlank());
        }

        @AssertTrue(message = "请填客人的手机号")
        public boolean isPhoneGiven() {
            return copyCustomerFrom != null || (customerPhone != null && !customerPhone.isBlank());
        }
    }

    @Data
    public static class StoreBatchVO {
        /** 可选：从桌台勾选存酒时传入本桌订单 ID，防超存并记录来源桌 */
        private Long orderId;
        @Size(max = 20, message = "称呼最多 20 个字")
        private String customerName;
        @NotBlank(message = "请填 11 位手机号")
        @Pattern(regexp = "^1\\d{10}$", message = "手机号填 11 位")
        private String customerPhone;
        @NotEmpty(message = "请先选择要存的酒水")
        @Size(max = 20, message = "一次最多存 20 种酒")
        @Valid
        private List<StoreBatchItemVO> items;
        @Size(max = 20, message = "酒柜格子最多 20 个字")
        private String locker;
        @Min(value = 1, message = "至少存 1 天") @Max(value = 730, message = "最多存两年")
        private Integer days;
        @Size(max = 36, message = "操作编号最多 36 位")
        private String requestId;
    }

    @Data
    public static class StoreBatchItemVO {
        @NotNull(message = "请从酒水单选择要存的酒")
        private Long productId;
        @Size(max = 64, message = "酒名最多 64 个字")
        private String productName;
        @Size(max = 64, message = "规格最多 64 个字")
        private String specText;
        private Boolean fromOrder;
        @NotNull(message = "请填数量")
        @Min(value = 1, message = "至少 1 瓶")
        @Max(value = 99, message = "单款最多 99 瓶")
        private Integer count;
        /** 1.0.7 入柜余量（10-100 整十，如 50=余瓶0.5支；不传默认 100 整瓶1支） */
        @Min(value = 10, message = "余量至少 0.1 支")
        @Max(value = 100, message = "余量最多 1 支")
        private Integer remain;
    }

    @Data
    public static class ReturnLockerVO {
        @NotNull(message = "请选要回存的那一瓶酒")
        private Long id;
        /** v1.7.0 #5 (L3 Helium P1-7)：当前操作桌台订单 ID，无「其他存酒」权限时须与在饮订单一致防跨桌越权 */
        private Long orderId;
        /** 回存余量（10-100 整十，不能高于原余量；不传则保持原余量不变） */
        private Integer remain;
        /** 回存格口（不传或留空则保持原格口） */
        @Size(max = 20, message = "酒柜格子最多 20 个字")
        private String locker;
        @Size(max = 36, message = "操作编号最多 36 位")
        private String requestId;
    }

    @Data
    public static class TakeVO {
        @NotNull(message = "请选是哪一瓶")
        private Long id;
        @NotNull(message = "请选取完之后还剩多少")
        private Integer remainAfter;
        /** 客人报的完整手机号，跟这一瓶的比对 */
        @NotBlank(message = "请填客人的手机号")
        @Pattern(regexp = "^1\\d{10}$", message = "手机号填 11 位")
        private String customerPhone;
        /** 剩的不是 0 时挂一张照片（photo-upload 回的编号） */
        private Long photoId;
        /** 操作编号（防重复）：同一次取酒用同一个，回包丢了再点后端认出取过了，不会多取 */
        @Size(max = 36, message = "操作编号最多 36 位")
        private String requestId;
    }

    @Data
    public static class TakeBatchVO {
        @NotEmpty(message = "请至少选择一瓶要取的酒")
        @Size(max = 100, message = "一次最多取 100 瓶")
        private List<Long> ids;
        @NotBlank(message = "请填客人的手机号")
        @Pattern(regexp = "^1\\d{10}$", message = "手机号填 11 位")
        private String customerPhone;
        @Size(max = 36, message = "操作编号最多 36 位")
        private String requestId;
    }

    @Data
    public static class SmartTakeVO {
        /** 单瓶取酒编号（与 wineIds 二选一） */
        private Long wineId;
        /** 批量取酒编号列表 */
        private List<Long> wineIds;
        /** 取到哪张开台订单（可选；传了且 remainAfter 为空时标为本桌饮用中） */
        private Long orderId;
        /** 取完后剩余（0 整瓶取走；10-90 剩余几成；null 且带 orderId 为取到本桌饮用） */
        private Integer remainAfter;
        /** 模式一：手机号（或服务端 phoneSource：reserve / topup:<id>）+ 6 位短信验证码 */
        private String phone;
        private String phoneSource;
        private String smsCode;
        /** 模式二：酒卡号 + 6 位取酒号 */
        private String cardNo;
        private String takeCode;
        @Size(max = 36, message = "操作编号最多 36 位")
        private String requestId;
    }

    @Data
    public static class WineSmsReqVO {
        private String phone;
        private Long orderId;
        private String phoneSource;
    }

    @Data
    public static class WineSmsRespVO {
        private Integer expiresIn;
        private String mockCode;
    }

    @Data
    public static class ExtendVO {
        @NotNull(message = "请选是哪一瓶")
        private Long id;
        @NotNull(message = "请选延多久")
        @Min(value = 1, message = "至少延 1 天") @Max(value = 730, message = "最多延两年")
        private Integer days;
        /** 店主看着的到期日，形如 2026-12-12（商家端每次都带）。跟现在的对不上（刚延过）报"到期日刚变过，刷新后再看"；不带不核对 */
        private LocalDate expireSeen;
    }

    @Data
    public static class VoidVO {
        @NotNull(message = "请选是哪一瓶")
        private Long id;
        @NotBlank(message = "请写为什么作废")
        @Size(max = 50, message = "原因最多 50 个字")
        private String reason;
    }

    /** 编辑：不改的那一样不传 */
    @Data
    public static class EditVO {
        @NotNull(message = "请选是哪一瓶")
        private Long id;
        @Size(max = 20, message = "称呼最多 20 个字")
        private String customerName;
        @Pattern(regexp = "^1\\d{10}$", message = "手机号填 11 位")
        private String customerPhone;
        /** 换成酒单上的另一款 */
        private Long productId;
        /** 改成手填的酒名（客人自带的酒） */
        @Size(max = 64, message = "酒名最多 64 个字")
        private String productName;
        /** 酒柜格子：不传是不改，传空串是清空 */
        @Size(max = 20, message = "酒柜格子最多 20 个字")
        private String locker;
        /** 还剩多少：100 或 10–90 的整十，可以改多；不能改成 0（取完要走取酒） */
        private Integer remain;
        /** 打开编辑时看到的余量：传了 remain 就要带上。跟现在的对不上（这期间有人取过）报"余量刚变过，刷新后再改" */
        private Integer remainSeen;
        /** 新拍的照片（photo-upload 回的编号） */
        private Long photoId;
    }

    @Data
    public static class UndoVO {
        @NotNull(message = "请选是哪一瓶")
        private Long id;
        /** 要撤销的那一条取酒（详情里最新的那条记录的编号）。最近一次已经不是它报"这瓶刚有人取过，刷新后再看" */
        private Long logId;
    }

    @Data
    public static class SettingVO {
        /** 新存的酒默认存几天：30、60、90、180 */
        @NotNull(message = "请选默认存放天数")
        private Integer defaultDays;
        /** 1.0.2 #5 是否开启存酒入库审核 */
        private Boolean auditRequired;
    }

    @Data
    public static class AuditSettingVO {
        @NotNull(message = "请指定开启或关闭")
        private Boolean auditRequired;
    }

}
