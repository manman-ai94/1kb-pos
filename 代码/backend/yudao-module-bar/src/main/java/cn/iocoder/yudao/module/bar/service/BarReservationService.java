package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPaymentDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarReservationDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarTableDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarReservationMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarTableMapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 预订锁台和定金（6.2，用户 2026-12-09 定"新建预订的入口放空台面板"）。
 *
 * 接预订：哪张桌、哪一天、称呼、几位、几点到、定金。一张桌同一天只有一个还没处理的预订，不同的日子可以各有一个。
 * 按日期隔离（2026-12-10 照 Gemini 验收第 5 项改的；以前不记哪一天，给明天的客人锁了、今天这张桌就用不了）：
 * - 只有"今晚"的预订锁桌：锁着的桌不能直接开台、不能换桌换过去（BarOrderService.lockFreeTable 会拦）。
 * - 订了明后天的不锁今晚的桌，到那一天才锁。那一天到了、桌上正好有人：锁不上，这条预订留在"订台管理"里等人处理（客人到了换一张桌，或者退定金）。
 * - 过了那一天还没处理的（爽约了没人点）：不再锁桌，留在"订台管理"里标"已过期"，等人点退定金或者没收。
 * "今晚"是营业日：现在往前推 6 小时的日期（过了零点、早上 6 点以前还算前一天）。不跟着班走——班可能好几天没交，客人订的是日历上的哪一天。
 * 定金只收微信、支付宝：现金进了钱箱要算进这一班的应有现金，这一版先不做（Claude 定的，等用户核对）。
 * 现在没有真的支付通道，定金是店员收到以后在这里记一笔；接上通道以后要改成出收款码、到账了才锁。
 *
 * 钱的规矩：收定金的时候不记收款（钱还不是店里的，是替客人拿着）。之后三条出路：
 * - 到店开台（arrive）：在这张桌开单，带上预订时定的人数、负责员工、低消；定金这时才记成这张单的一笔收款（实收算在到店那天、那一班），
 *   结账时自然就抵掉了。定金比这桌的消费还多：结清时把多的那一截退回去（BarPayService.settleWithDeposit）。
 * - 退定金释台（cancel，不没收）：只把预订记成"退了"。定金从头到尾没进过实收，这里不动钱；钱由店员原路退给客人。
 * - 爽约没收（cancel，没收）：定金记成一张只有钱、没有酒的单：在这张桌开一张单，低消定成定金那么多（所以应收正好是定金），
 *   记一笔收款，当场结清清台。实收算在没收那天，今日订单里看得到这一行（reserve_kind = 2）。没有酒，所以不算任何人的业绩。
 * 每一步都先锁住这张桌的那一行、再锁这条预订（两个人同时点只有一个成；开台、换桌过来也先锁桌，见 BarOrderService.lockFreeTable）；
 * 到店、没收先把预订的锁放掉（open_key 清空），再去开单。
 */
@Service
public class BarReservationService {

    @Resource
    private BarReservationMapper reservationMapper;
    @Resource
    private BarTableMapper tableMapper;
    @Resource
    private BarOrderMapper orderMapper;
    @Resource
    private BarOrderService orderService;
    @Resource
    private BarPayService payService;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarSmsDispatchService smsDispatchService;
    @Resource
    private cn.iocoder.yudao.module.system.api.user.AdminUserApi adminUserApi;
    @Resource
    private BarPermService permService;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarDeptService deptService;
    @Resource
    private TransactionTemplate transactionTemplate;

    /** 一张桌同一天只有一个还没处理的预订：桌台编号 × 一亿 + 年月日 */
    public static long keyOf(Long tableId, LocalDate day) {
        return tableId * 100_000_000L + day.getYear() * 10000L + day.getMonthValue() * 100L + day.getDayOfMonth();
    }

    /** 今晚是哪个营业日（现在往前推 6 小时的日期） */
    public static LocalDate today() {
        return BarBizDayService.naturalDate(LocalDateTime.now());
    }

    /** 接预订（向后兼容老签名） */
    public Long create(Long tableId, String name, Integer guests, String arriveTime, Integer deposit, Integer method,
                       Long staffId, Integer minSpend, LocalDate reserveDate, String requestId) {
        return create(tableId, name, guests, arriveTime, deposit, method, staffId, minSpend, reserveDate, requestId, null, null);
    }

    /** 接预订（向后兼容 0.7.0 签名） */
    public Long create(Long tableId, String name, Integer guests, String arriveTime, Integer deposit, Integer method,
                       Long staffId, Integer minSpend, LocalDate reserveDate, String requestId, String remark) {
        return create(tableId, name, guests, arriveTime, deposit, method, staffId, minSpend, reserveDate, requestId, remark, null);
    }

    /** 接预订。reserveDate 不带就是今晚；今晚的要这张桌现在空着（当场锁上），以后的不看桌上有没有人。返回预订的编号 */
    public Long create(Long tableId, String name, Integer guests, String arriveTime, Integer deposit, Integer method,
                       Long staffId, Integer minSpend, LocalDate reserveDate, String requestId, String remark, String phone) {
        // 1.1.0 Batch 2：校验 6 区桌台预订权及所属部门是否开启订台权限（店主与未设部门默认放行）
        permService.requireTableExt(BarPermService.ExtPerms::getTableReserve, "订台预订");
        if (!deptService.canUserBook(SecurityFrameworkUtils.getLoginUserId())) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("您所属部门未开启订台功能");
        }
        // 0.9.5 #5 称呼、手机号都可以不填：称呼不填存空串（库里这一列不许空）；手机号填 11 位或 4 位尾号，不填存空
        String who = name == null ? "" : name.trim();
        String ph = phone == null || phone.isBlank() ? null : phone.trim();
        if (ph != null && !ph.matches("1\\d{10}") && !ph.matches("\\d{4}")) {
            throw exception(RESERVE_PHONE_INVALID);
        }
        String time = arriveTime == null ? "" : arriveTime.trim();
        if (!time.matches("([01]\\d|2[0-3]):[0-5]\\d")) {
            throw exception(RESERVE_TIME_INVALID);
        }
        int money = deposit == null ? 0 : deposit;
        if (money < 0 || money > 10_000_000) {
            throw exception(RESERVE_DEPOSIT_INVALID);
        }
        if (money > 0 && (method == null || (method != BarPaymentDO.METHOD_WECHAT && method != BarPaymentDO.METHOD_ALIPAY))) {
            throw exception(RESERVE_METHOD_INVALID);
        }
        if (minSpend != null && (minSpend < 0 || minSpend > 10_000_000)) {
            throw exception(MIN_SPEND_INVALID);
        }
        if (staffId != null && !orderService.staffOptions().containsKey(staffId)) {
            throw exception(ORDER_STAFF_INVALID);
        }
        LocalDate now = today();
        LocalDate day = reserveDate == null ? now : reserveDate;
        if (day.isBefore(now) || day.isAfter(now.plusDays(90))) {
            throw exception(RESERVE_DATE_INVALID);
        }
        return transactionTemplate.execute(tx -> {
            // 先锁住这张桌的那一行（开台、换桌过来也先锁它），"锁台"和"开台"同时来只有一个成
            if (tableId != null) {
                tableMapper.selectOne(new LambdaQueryWrapperX<BarTableDO>().eq(BarTableDO::getId, tableId).last("FOR UPDATE"));
            }
            if (requestId != null) {
                BarReservationDO done = reservationMapper.selectOne(BarReservationDO::getRequestId, requestId);
                if (done != null) {
                    if (done.getTableId().equals(tableId)) {
                        return done.getId();
                    }
                    throw exception(REQUEST_ID_REUSED);
                }
            }
            BarTableDO table = tableId == null ? null : tableMapper.selectById(tableId);
            if (table == null || !Integer.valueOf(BarTableDO.STATUS_ENABLED).equals(table.getStatus())) {
                throw exception(TABLE_NOT_EXISTS);
            }
            int tableMin = table.getMinSpend() == null ? 0 : table.getMinSpend();
            int targetMin = minSpend == null ? tableMin : minSpend;
            if (tableMin > 0 && targetMin < tableMin) {
                permService.requireRefund();
            }
            // 订今晚的：这张桌上有单（进行中的、结清了没清台的、搭台的子单）就不能锁。订以后的不看
            if (day.equals(now) && orderMapper.selectCount(new LambdaQueryWrapperX<BarOrderDO>()
                    .eq(BarOrderDO::getTableId, tableId).isNotNull(BarOrderDO::getOpenKey)) > 0) {
                throw exception(RESERVE_TABLE_BUSY, table.getNo());
            }
            BarReservationDO r = new BarReservationDO();
            r.setTableId(tableId);
            r.setTableNo(table.getNo());
            r.setOpenKey(keyOf(tableId, day));
            r.setReserveDate(day);
            r.setName(who.substring(0, Math.min(32, who.length())));
            r.setPhone(ph);
            r.setGuests(guests == null || guests < 1 ? 2 : Math.min(99, guests));
            r.setArriveTime(time);
            r.setDeposit(money);
            r.setDepositMethod(money > 0 ? method : null);
            r.setStaffId(staffId);
            r.setMinSpend(targetMin);
            String rmk = remark == null || remark.isBlank() ? null : remark.trim();
            r.setRemark(rmk == null ? null : rmk.substring(0, Math.min(200, rmk.length())));
            r.setStatus(BarReservationDO.STATUS_LOCKED);
            r.setCreatedBy(SecurityFrameworkUtils.getLoginUserId());
            r.setRequestId(requestId);
            try {
                reservationMapper.insert(r);
            } catch (DuplicateKeyException e) {
                throw exception(day.equals(now) ? RESERVE_TABLE_BUSY : RESERVE_DAY_TAKEN, table.getNo());
            }
            if (ph != null && ph.matches("1\\d{10}")) {
                smsDispatchService.dispatch(BarSmsDispatchService.TYPE_RESERVE_OK_GUEST, ph,
                        "您已成功预订 " + day + " " + table.getNo() + " 桌（预计到店 " + (time.isEmpty() ? "待定" : time) + "），恭候光临。", r.getId());
            }
            dispatchReserveStaffSms(BarSmsDispatchService.TYPE_RESERVE_OK_STAFF, staffId,
                    "新预订通知：" + day + " " + table.getNo() + " 桌（" + who + "，预计 " + (time.isEmpty() ? "待定" : time) + "）已落单。", r.getId());
            return r.getId();
        });
    }

    /** 还没处理的预订（今晚的、以后的、过了期没人处理的都在），按日期、几点到、桌号排 */
    public List<BarReservationDO> locked() {
        return reservationMapper.selectList(new LambdaQueryWrapperX<BarReservationDO>()
                .eq(BarReservationDO::getStatus, BarReservationDO.STATUS_LOCKED)
                .orderByAsc(BarReservationDO::getReserveDate).orderByAsc(BarReservationDO::getArriveTime).orderByAsc(BarReservationDO::getTableNo));
    }

    /** 这张桌今晚是不是锁着 */
    public boolean isLocked(Long tableId) {
        return tableId != null && reservationMapper.selectCount(BarReservationDO::getOpenKey, keyOf(tableId, today())) > 0;
    }

    /** 客人到店：开台，定金记成这张单的一笔收款。返回开的那张单的编号 */
    public Long arrive(Long id) {
        Long tableId = tableOf(id);
        return transactionTemplate.execute(tx -> {
            BarReservationDO r = lock(id, tableId);
            release(r, BarReservationDO.STATUS_ARRIVED);
            // 0.9.5 #5 预订只留了 4 位尾号：记成这张单的熟客尾号，不当手机号（不编一个假的 11 位号）
            String ph = r.getPhone() == null ? "" : r.getPhone().trim();
            boolean tailOnly = ph.matches("\\d{4}");
            Long orderId = orderService.openOrder(r.getTableId(), r.getGuests(), r.getStaffId(), tailOnly ? ph : null, r.getName(), r.getMinSpend(), r.getRemark(), tailOnly ? null : r.getPhone());
            Long paymentId = r.getDeposit() > 0 ? payService.recordDeposit(orderId, r.getDepositMethod(), r.getDeposit(), 1) : null;
            link(id, orderId, paymentId);
            if (!tailOnly && ph.matches("1\\d{10}")) {
                smsDispatchService.dispatch(BarSmsDispatchService.TYPE_RESERVE_ARRIVE_GUEST, ph,
                        "您预订的 " + r.getTableNo() + " 桌已为您开台，祝您今晚愉快。", orderId);
            }
            dispatchReserveStaffSms(BarSmsDispatchService.TYPE_RESERVE_ARRIVE_STAFF, r.getStaffId(),
                    "预订开台通知：" + r.getTableNo() + " 桌（" + r.getName() + "）已到店开台。", orderId);
            return orderId;
        });
    }

    /** 0.7.0 预订修改营销归属或备注（向后兼容老签名） */
    public void update(Long id, Long staffId, boolean staffSet, String remark, boolean remarkSet) {
        update(id, null, false, null, false, null, null, staffId, staffSet, remark, remarkSet, null);
    }

    /**
     * 1.0.2 #4 预订编辑：允许改称呼、手机号（仅 updatePhone=true 才改，守 P0-4 防非店主用空值/尾号覆盖 11 位真号）、
     * 人数、到店时间、营销归属、备注、换桌（严禁改已付定金与收款方式）。
     */
    public void update(Long id, String name, boolean nameSet, String phone, boolean updatePhone,
                       Integer guests, String arriveTime, Long staffId, boolean staffSet,
                       String remark, boolean remarkSet, Long targetTableId) {
        if (staffSet && staffId != null && !orderService.staffOptions().containsKey(staffId)) {
            throw exception(ORDER_STAFF_INVALID);
        }
        String ph = null;
        if (updatePhone) {
            ph = phone == null || phone.isBlank() ? null : phone.trim();
            if (ph != null && !ph.matches("1\\d{10}") && !ph.matches("\\d{4}")) {
                throw exception(RESERVE_PHONE_INVALID);
            }
        }
        String time = null;
        if (arriveTime != null && !arriveTime.isBlank()) {
            time = arriveTime.trim();
            if (!time.matches("([01]\\d|2[0-3]):[0-5]\\d")) {
                throw exception(RESERVE_TIME_INVALID);
            }
        }
        final String finalPhone = ph;
        final String finalTime = time;
        Long srcTableId = tableOf(id);
        boolean needMove = targetTableId != null && !targetTableId.equals(srcTableId);
        // 1.0.2 P1-#4：换桌与字段修改合并进单个原子事务，按 tableId 升序锁双桌防死锁，并在锁内复核当前 tableId 防竞态撕裂
        transactionTemplate.executeWithoutResult(tx -> {
            if (needMove) {
                Long first = Math.min(srcTableId, targetTableId);
                Long second = Math.max(srcTableId, targetTableId);
                tableMapper.selectOne(new LambdaQueryWrapperX<BarTableDO>().eq(BarTableDO::getId, first).last("FOR UPDATE"));
                tableMapper.selectOne(new LambdaQueryWrapperX<BarTableDO>().eq(BarTableDO::getId, second).last("FOR UPDATE"));
            } else {
                tableMapper.selectOne(new LambdaQueryWrapperX<BarTableDO>().eq(BarTableDO::getId, srcTableId).last("FOR UPDATE"));
            }
            BarReservationDO r = reservationMapper.selectOne(new LambdaQueryWrapperX<BarReservationDO>()
                    .eq(BarReservationDO::getId, id).last("FOR UPDATE"));
            if (r == null || r.getStatus() != BarReservationDO.STATUS_LOCKED) {
                throw exception(RESERVE_NOT_LOCKED);
            }
            if (!srcTableId.equals(r.getTableId())) {
                // 并发窗口期内已被他人换桌，拒掉让前端刷新重试，绝不破坏「先锁当前桌再锁预订」锁序
                throw exception(RESERVE_NOT_LOCKED);
            }
            LambdaUpdateWrapper<BarReservationDO> w = new LambdaUpdateWrapper<BarReservationDO>()
                    .eq(BarReservationDO::getId, r.getId());
            boolean dirty = false;
            if (needMove) {
                BarTableDO target = tableMapper.selectById(targetTableId);
                if (target == null || !Integer.valueOf(BarTableDO.STATUS_ENABLED).equals(target.getStatus())) {
                    throw exception(TABLE_NOT_EXISTS);
                }
                LocalDate now = today();
                LocalDate day = r.getReserveDate() == null ? now : r.getReserveDate();
                if (day.equals(now) && orderMapper.selectCount(new LambdaQueryWrapperX<BarOrderDO>()
                        .eq(BarOrderDO::getTableId, targetTableId).isNotNull(BarOrderDO::getOpenKey)) > 0) {
                    throw exception(RESERVE_TABLE_BUSY, target.getNo());
                }
                int targetMin = target.getMinSpend() == null ? 0 : target.getMinSpend();
                int curMin = r.getMinSpend() == null ? 0 : r.getMinSpend();
                int finalMin = Math.max(curMin, targetMin);
                w.set(BarReservationDO::getTableId, targetTableId)
                        .set(BarReservationDO::getTableNo, target.getNo())
                        .set(BarReservationDO::getOpenKey, keyOf(targetTableId, day))
                        .set(BarReservationDO::getMinSpend, finalMin);
                dirty = true;
            }
            if (nameSet) {
                String who = name == null ? "" : name.trim();
                w.set(BarReservationDO::getName, who.substring(0, Math.min(32, who.length())));
                dirty = true;
            }
            if (updatePhone) {
                // 1.0.3 Carbon P2-#3：库中已有 11 位真手机号且店员手输相同后 4 位尾号时保留原 11 位号，防降级覆盖
                String existingPhone = r.getPhone();
                boolean sameTail = existingPhone != null && existingPhone.length() == 11
                        && finalPhone != null && finalPhone.length() == 4
                        && existingPhone.endsWith(finalPhone);
                if (!sameTail) {
                    w.set(BarReservationDO::getPhone, finalPhone);
                    dirty = true;
                }
            }
            if (guests != null) {
                w.set(BarReservationDO::getGuests, guests < 1 ? 1 : Math.min(99, guests));
                dirty = true;
            }
            if (finalTime != null) {
                w.set(BarReservationDO::getArriveTime, finalTime);
                dirty = true;
            }
            if (staffSet) {
                w.set(BarReservationDO::getStaffId, staffId);
                dirty = true;
            }
            if (remarkSet) {
                String rmk = remark == null || remark.isBlank() ? null : remark.trim();
                w.set(BarReservationDO::getRemark, rmk == null ? null : rmk.substring(0, Math.min(200, rmk.length())));
                dirty = true;
            }
            if (dirty) {
                try {
                    reservationMapper.update(null, w);
                } catch (DuplicateKeyException e) {
                    LocalDate now = today();
                    LocalDate day = r.getReserveDate() == null ? now : r.getReserveDate();
                    BarTableDO target = targetTableId == null ? null : tableMapper.selectById(targetTableId);
                    throw exception(day.equals(now) ? RESERVE_TABLE_BUSY : RESERVE_DAY_TAKEN,
                            target != null ? target.getNo() : r.getTableNo());
                }
            }
        });
    }

    /** 0.7.0 转预订（把锁桌中的预订换到另一张桌；按 tableId 升序锁两张桌防死锁） */
    public void move(Long id, Long targetTableId) {
        if (targetTableId == null) {
            throw exception(TABLE_NOT_EXISTS);
        }
        Long srcTableId = tableOf(id);
        if (srcTableId.equals(targetTableId)) {
            return;
        }
        transactionTemplate.executeWithoutResult(tx -> {
            Long first = Math.min(srcTableId, targetTableId);
            Long second = Math.max(srcTableId, targetTableId);
            tableMapper.selectOne(new LambdaQueryWrapperX<BarTableDO>().eq(BarTableDO::getId, first).last("FOR UPDATE"));
            tableMapper.selectOne(new LambdaQueryWrapperX<BarTableDO>().eq(BarTableDO::getId, second).last("FOR UPDATE"));
            BarReservationDO r = reservationMapper.selectOne(new LambdaQueryWrapperX<BarReservationDO>()
                    .eq(BarReservationDO::getId, id).last("FOR UPDATE"));
            if (r == null || r.getStatus() != BarReservationDO.STATUS_LOCKED) {
                throw exception(RESERVE_NOT_LOCKED);
            }
            if (r.getTableId().equals(targetTableId)) {
                return;
            }
            BarTableDO target = tableMapper.selectById(targetTableId);
            if (target == null || !Integer.valueOf(BarTableDO.STATUS_ENABLED).equals(target.getStatus())) {
                throw exception(TABLE_NOT_EXISTS);
            }
            LocalDate now = today();
            LocalDate day = r.getReserveDate() == null ? now : r.getReserveDate();
            if (day.equals(now) && orderMapper.selectCount(new LambdaQueryWrapperX<BarOrderDO>()
                    .eq(BarOrderDO::getTableId, targetTableId).isNotNull(BarOrderDO::getOpenKey)) > 0) {
                throw exception(RESERVE_TABLE_BUSY, target.getNo());
            }
            int targetMin = target.getMinSpend() == null ? 0 : target.getMinSpend();
            int curMin = r.getMinSpend() == null ? 0 : r.getMinSpend();
            int finalMin = Math.max(curMin, targetMin);
            try {
                reservationMapper.update(null, new LambdaUpdateWrapper<BarReservationDO>()
                        .eq(BarReservationDO::getId, r.getId())
                        .set(BarReservationDO::getTableId, targetTableId)
                        .set(BarReservationDO::getTableNo, target.getNo())
                        .set(BarReservationDO::getOpenKey, keyOf(targetTableId, day))
                        .set(BarReservationDO::getMinSpend, finalMin));
            } catch (DuplicateKeyException e) {
                throw exception(day.equals(now) ? RESERVE_TABLE_BUSY : RESERVE_DAY_TAKEN, target.getNo());
            }
        });
    }

    /** 取消预订。forfeit 假：退定金释台（不动钱）；真：爽约没收，定金记成一张只有钱的单、算进今天的实收 */
    public void cancel(Long id, boolean forfeit) {
        Long tableId = tableOf(id);
        transactionTemplate.executeWithoutResult(tx -> {
            BarReservationDO r = lock(id, tableId);
            int dep = r.getDeposit() == null ? 0 : r.getDeposit();
            if (forfeit && dep <= 0) {
                throw exception(RESERVE_FORFEIT_ZERO);
            }
            release(r, forfeit ? BarReservationDO.STATUS_FORFEITED : BarReservationDO.STATUS_REFUNDED);
            if (forfeit && dep > 0) {
                // 不占桌：那张桌今晚正坐着人也照样能没收（过期的、以后日子的预订常常是这样）
                Long orderId = orderService.openOffTable(r.getTableId(), r.getGuests(), r.getStaffId(), r.getName(), dep);
                Long paymentId = payService.recordDeposit(orderId, r.getDepositMethod(), dep, 2);
                payService.settle(orderId, true);
                link(id, orderId, paymentId);
            }
        });
    }

    /**
     * 0.6.4 一段日子里（两头都含）订的台：按预订的是哪一天算，退了定金释台的不算（还锁着的、到店开台的、爽约没收的都算）。
     * 销售业绩排行上"订了几桌"用，按预订上的负责员工数
     */
    public List<BarReservationDO> bookedOf(LocalDate from, LocalDate to) {
        return reservationMapper.selectList(new LambdaQueryWrapperX<BarReservationDO>()
                .ge(BarReservationDO::getReserveDate, from).le(BarReservationDO::getReserveDate, to)
                .ne(BarReservationDO::getStatus, BarReservationDO.STATUS_REFUNDED));
    }

    /** 1.4.0 #6a（Helium P1-1 / Carbon P1-5）：按订单编号批量查出爽约没收定金单（含跨营业日提前取消没收） */
    public java.util.Set<Long> forfeitOrderIds(java.util.Collection<Long> orderIds) {
        if (orderIds == null || orderIds.isEmpty()) {
            return java.util.Set.of();
        }
        return reservationMapper.selectList(new LambdaQueryWrapperX<BarReservationDO>()
                        .in(BarReservationDO::getOrderId, orderIds)
                        .eq(BarReservationDO::getStatus, BarReservationDO.STATUS_FORFEITED))
                .stream()
                .map(BarReservationDO::getOrderId)
                .filter(java.util.Objects::nonNull)
                .collect(java.util.stream.Collectors.toSet());
    }

    /** 某个营业日里处理掉的预订（退定金的、没收的），风控日志用。按处理的时间落在这一天的 6 点到第二天 6 点算 */
    public List<BarReservationDO> canceledOn(LocalDate day) {
        LocalDateTime from = day.atTime(BarBizDayService.CUT_HOUR, 0);
        return reservationMapper.selectList(new LambdaQueryWrapperX<BarReservationDO>()
                .in(BarReservationDO::getStatus, BarReservationDO.STATUS_REFUNDED, BarReservationDO.STATUS_FORFEITED)
                .ge(BarReservationDO::getHandledAt, from).lt(BarReservationDO::getHandledAt, from.plusDays(1))
                .orderByDesc(BarReservationDO::getId));
    }

    /** 这个预订锁的是哪张桌（在事务外面先查出来，事务里好先锁桌） */
    private Long tableOf(Long id) {
        BarReservationDO r = id == null ? null : reservationMapper.selectById(id);
        if (r == null) {
            throw exception(RESERVE_NOT_LOCKED);
        }
        return r.getTableId();
    }

    /** 先锁桌、再锁这条预订：跟新建预订、开台同一个顺序 */
    private BarReservationDO lock(Long id, Long tableId) {
        tableMapper.selectOne(new LambdaQueryWrapperX<BarTableDO>().eq(BarTableDO::getId, tableId).last("FOR UPDATE"));
        BarReservationDO r = id == null ? null : reservationMapper.selectOne(new LambdaQueryWrapperX<BarReservationDO>()
                .eq(BarReservationDO::getId, id).last("FOR UPDATE"));
        if (r == null || r.getStatus() != BarReservationDO.STATUS_LOCKED) {
            throw exception(RESERVE_NOT_LOCKED);
        }
        return r;
    }

    /** 把锁放掉，记下怎么处理的、谁、几点 */
    private void release(BarReservationDO r, int status) {
        reservationMapper.update(null, new LambdaUpdateWrapper<BarReservationDO>()
                .eq(BarReservationDO::getId, r.getId())
                .set(BarReservationDO::getOpenKey, null)
                .set(BarReservationDO::getStatus, status)
                .set(BarReservationDO::getHandledBy, SecurityFrameworkUtils.getLoginUserId())
                .set(BarReservationDO::getHandledAt, LocalDateTime.now()));
    }

    private void link(Long id, Long orderId, Long paymentId) {
        reservationMapper.update(null, new LambdaUpdateWrapper<BarReservationDO>()
                .eq(BarReservationDO::getId, id)
                .set(BarReservationDO::getOrderId, orderId)
                .set(BarReservationDO::getPaymentId, paymentId));
    }

    private void dispatchReserveStaffSms(String bizType, Long staffId, String content, Long bizId) {
        if (staffId == null) return;
        try {
            cn.iocoder.yudao.module.system.api.user.dto.AdminUserRespDTO u = adminUserApi.getUser(staffId);
            if (u != null && u.getMobile() != null && u.getMobile().trim().matches("1\\d{10}")) {
                smsDispatchService.dispatch(bizType, u.getMobile().trim(), content, bizId);
            }
        } catch (Exception ignored) {
            // 查员工手机号失败绝不阻塞预订主流程
        }
    }

}
