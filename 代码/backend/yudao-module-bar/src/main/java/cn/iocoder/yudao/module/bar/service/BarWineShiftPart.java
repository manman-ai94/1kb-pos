package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarShiftDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarWineDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarWineLogDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarWineLogMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarWineMapper;
import cn.iocoder.yudao.module.bar.enums.BarModules;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 存酒模块往交班单里加的一块（见 BarShiftReportHook）：这一班存了几瓶、取了几次（延期、作废有才列），
 * 逐条记录谁几点给哪位客人存、取、延期、作废、编辑了哪瓶，撤销了哪一次取酒。
 *
 * 填不填看这一班有没有存酒记录，不看店里现在开没开存酒：存酒关了以后照样能取（客人的酒），关着时取走的酒也要记在交班单上；
 * 从没开过存酒的店没有记录，就没有这一块；一次都没存取过的班也没有（不出"存 0 瓶 · 取 0 次"）。
 * 被撤销的取酒照列，字后面写"（已撤销）"，不算进"取几次"（只影响还没交的班：交了的班交班单存死了，不变）；
 * 撤销那一下记在撤销时进行中的那一班，另起一行"撤销取酒"。
 * 余量的字用 BarWineService.remainText 拼（跟商家端一个说法：未开封、剩余约 7 成，老记录"剩余约 3/4"）。
 *
 * 属于存酒模块，核心不认识这里：交班单算到最后才来找有哪些块；填的是通用格式（标题、几个格子、逐条记录），
 * 核心的交班单里没有存酒专用的字段（通用格式没有划线的标记，不为这个改核心）。
 * 记录上的班次是存、取的那一刻记下的（见 BarWineService），这里按班次数，不按时间。
 */
@Service
public class BarWineShiftPart implements BarShiftReportHook {

    @Resource
    private BarWineLogMapper logMapper;
    @Resource
    private BarWineMapper wineMapper;
    @Resource
    private BarStaffNameService staffNameService;

    @Override
    public void fill(BarShiftDO shift, BarShiftDO.Report report) {
        List<BarWineLogDO> logs = logMapper.selectList(new LambdaQueryWrapperX<BarWineLogDO>()
                .eq(BarWineLogDO::getShiftId, shift.getId()).orderByDesc(BarWineLogDO::getId));
        // 这一班一次都没存取过：不加这一块（跟退单、赠送、退款一样，有记录才列）
        if (logs.isEmpty()) {
            return;
        }
        Set<Long> wineIds = logs.stream().map(BarWineLogDO::getWineId).collect(Collectors.toSet());
        Map<Long, BarWineDO> wines = wineIds.isEmpty() ? Map.of()
                : wineMapper.selectList(BarWineDO::getId, wineIds).stream().collect(Collectors.toMap(BarWineDO::getId, Function.identity()));
        Map<Long, String> names = new HashMap<>();

        BarShiftDO.Part part = new BarShiftDO.Part();
        part.setModule(BarModules.WINE);
        part.setTitle("存取酒");
        int stored = 0, taken = 0, extended = 0, voided = 0;
        for (BarWineLogDO log : logs) {
            int type = log.getType() == null ? 0 : log.getType();
            switch (type) {
                case BarWineLogDO.TYPE_STORE -> stored++;
                case BarWineLogDO.TYPE_TAKE -> {
                    // 被撤销的那次不算
                    if (log.getUndoneAt() == null) {
                        taken++;
                    }
                }
                case BarWineLogDO.TYPE_EXTEND -> extended++;
                case BarWineLogDO.TYPE_VOID -> voided++;
                default -> {
                }
            }
            BarShiftDO.Row row = new BarShiftDO.Row();
            row.setAt(log.getOperatedAt());
            row.setText(text(type, log, wines.get(log.getWineId())));
            row.setWho(log.getOperatedBy() == null ? "" : names.computeIfAbsent(log.getOperatedBy(), staffNameService::getNickname));
            part.getRows().add(row);
        }
        part.getCells().add(cell("存", stored + " 瓶"));
        part.getCells().add(cell("取", taken + " 次"));
        if (extended > 0) {
            part.getCells().add(cell("延期", extended + " 次"));
        }
        if (voided > 0) {
            part.getCells().add(cell("作废", voided + " 瓶"));
        }
        report.getParts().add(part);
    }

    /**
     * 一条记录写成一行，比如"存 · 王先生 · 麦卡伦 12 年 · 剩余约 5 成""取 · 王先生 · 麦卡伦 12 年 · 整瓶 · 取完"（有规格的跟在酒名后面）
     * "编辑 · 王先生 · 麦卡伦 12 年 · 手机号 尾号6621→尾号8888""撤销取酒 · 王先生 · 麦卡伦 12 年 · 撤销 11-29 20:02 阿杰的取酒"；
     * 延期写"延期 · 王先生 · 麦卡伦 12 年 · 延到 12-30"（日子只写月日，跟存酒详情的记录一个说法，见 BarWineService.noteText）；
     * 被撤销的取酒后面写"（已撤销）"
     */
    private static String text(int type, BarWineLogDO log, BarWineDO wine) {
        List<String> parts = new ArrayList<>();
        parts.add(switch (type) {
            case BarWineLogDO.TYPE_STORE -> "存";
            case BarWineLogDO.TYPE_TAKE -> "取";
            case BarWineLogDO.TYPE_EXTEND -> "延期";
            case BarWineLogDO.TYPE_VOID -> "作废";
            case BarWineLogDO.TYPE_EDIT -> "编辑";
            case BarWineLogDO.TYPE_UNDO_TAKE -> "撤销取酒";
            default -> "";
        });
        if (wine != null) {
            parts.add(wine.getCustomerName());
            // 从单上存的、有规格的，酒名后面跟着规格："麦卡伦 12 年 · 整瓶"
            parts.add(BarWineService.nameOf(wine));
        }
        int remain = log.getRemainAfter() == null ? 0 : log.getRemainAfter();
        parts.add(switch (type) {
            case BarWineLogDO.TYPE_STORE -> BarWineService.remainText(remain);
            case BarWineLogDO.TYPE_TAKE -> remain == 0 ? "取完" : BarWineService.remainText(remain);
            default -> BarWineService.noteText(log);
        });
        String text = parts.stream().filter(s -> s != null && !s.isBlank()).collect(Collectors.joining(" · "));
        if (type == BarWineLogDO.TYPE_TAKE && log.getUndoneAt() != null) {
            text += "（已撤销）";
        }
        return text;
    }

    private static BarShiftDO.Cell cell(String label, String value) {
        BarShiftDO.Cell cell = new BarShiftDO.Cell();
        cell.setLabel(label);
        cell.setValue(value);
        return cell;
    }

}
