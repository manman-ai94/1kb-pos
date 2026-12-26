# 1Kb 酒吧收银系统 · AI 多模型协同开发与红队审计工作流

> **现行版本**：v1.1.0（最后更新：2026-12-25）  
> **定位**：本项目 SOP 飞轮的唯一详规手册（[GEMINI.md](../GEMINI.md) 只保留 ≤ 60 行精简总纲，动态版本/SQL/测试条数一律只看 [协作总线.md](协作总线.md) 第 2 节）。本文件每次迭代均在 Google Drive 收藏目录 `1Kb酒吧收银系统` 内**原地覆盖更新**，保留原 File ID 与共享链接，绝不新建副本。

---

## 一、三层协同飞轮全景（v1.1.0 升级版）

酒吧收银系统是**强资金、高并发、暗场快节奏**的生产级业务。单靠一个模型从头写到尾，必有两类致命盲区：**同家族思维盲区**与**上下文疲劳漏改**。因此采用 **「瘦规则 + 缓存友好会话 + Decision-2 自动分流闸 + 0-Token 硬门禁 + 背对背异构终审」** 闭环：

```text
需求输入（老板 / 产品经理）
   │
   ▼
【规划独立会话 · Gemini 4 Neon (High)】（大项先 /grill-me 榨干边界 → 1 页 SPEC → 垂直切片票据）
   └─ 仅大改动加开 Neon × Helium (xhigh) 闭门架构会；收敛选择题交老板 1 分钟拍板
   │
   ▼
【执行独立会话 · Gemini 4 Neon (Medium) 或 Orchestrator (Neon)】（严禁同会话中途切 thinking_level 防破缓存）
   ├─ 垂直切片一票一窗：SQL/后端/API/UI/测试一条龙闭环做完即提交清窗
   ├─ 执行「防粗心 4 道机械锁」+ 实时 PostToolUse 守卫（覆盖 v62/ 与 sub-shop/）
   └─ 跑通「本机 0-Token 硬门禁」（fast-check.sh --fe --mp all：测试条数看协作总线）
   │
   ▼
【前置 0 输出分流闸 · gemini-decision-2】（`helium-audit.py` 内置，0 Output Token，~0.5–1s）
   ├─ 8 项固定红线概率 Rubric + 确定性高危路径白名单 → 自动定 L1 / L2 / L3
   └─ 映射 Helium 思考档位：L1 → medium ｜ L2 → high ｜ L3 → xhigh（告别无脑烧 xhigh）
   │
   ▼
【第二层 · 常规全盘深审 · Gemini Helium】（刷 Google AI Studio 每月免费 $40 赠金，0 耗 Opus 额度）
   ├─ 自动打包精准 git diff + 改动文件完整带行号源码（零盲区）
   └─ 深度猎杀：算账误差、旧快照、漏改入口、小程序禁区、sub-shop 边界、防连点
   │
   ▼（仅 L3 核心大改动触发）
【第三层 · 钱袋子背对背异构终审 · 首选 Opus 5.5（429 自动切零上下文 Carbon High）】
   ├─ 严禁投喂 Helium 报告（背对背防“客气附和”）
   ├─ 专攻：跨服务漏锁、死锁序、越权绕过、跑冒滴漏、风控账本缺失
   └─ 单模型独报的高危条目优先保留；先写最小复现测试或 grep 证伪再修，不投票淘汰
   │
   ▼
【一站式安全发布与全员透明同步】
   ├─ ① 备份演练 + 体验服后端换包上线 + 3 项自查（deploy-tiyan.sh）
   ├─ ② 外网纯静态预览口同步（sync-preview.sh → pos.1kb2027.com/preview）
   ├─ ③ 微信体验版构建（主包/各分包 ≤ 2 MB、总包 ≤ 20 MB）+ 同源比对 + 上传（upload-mp-tiyan.sh）
   └─ ④ 更新协作总线/进度记录 → 推送 GitHub + Tag → sync-notebooklm-drive.py 原地覆盖云盘
```

---

## 二、角色分工、缓存铁律与成本策略

| 层级 | 角色 / 工具 | 负责什么 | 明确不做什么 | 成本与缓存策略 |
| --- | --- | --- | --- | --- |
| **规划会话** | `Gemini 4 Neon (High)` | `/grill-me` 榨干需求、写 1 页 `SPEC`、拆垂直切片票据、大架构闭门会 | 不直接把规划会话拉长到写完全套代码 | 独立会话锁定 `High`，不中途降档 |
| **执行会话** | `Gemini 4 Neon (Medium)` / `Orchestrator (Neon)` | 单兵全栈交付、写先红后绿测试、机械自查、预览同步、发版总账 | 不拉多余蜂群读全仓；**严禁同会话中途切 `thinking_level`** | 吃满隐式前缀缓存（实测切换档位会 100% 破缓存） |
| **第 1.5 层** | 本机 0-Token 硬门禁 | 全量 `node --test tests/`、`make_v63_css.py --check`（含 `v62/`+`sub-shop/` 与 `@ts-nocheck` 符号检查）、`vue-tsc`、分包 2 MB / `??` / `?.` / DOM 检查、`v62_ui_guard.py`、`safety_guard.py` | 不依赖模型主观判断 | **0 Token**；数秒到 1 分钟消灭低级错误 |
| **分流闸** | `gemini-decision-2`（Decisions API） | 预判 `git diff` 风险等级（L1/L2/L3），自动指派 Helium 档位；后续扩展「发版截图棘轮」与「AI 获客老客排序」 | 不写长文本、不替代红队深度推演 | **0 Output Token（输出费 $0）**，~0.6s 出校准概率 |
| **第二层** | `Gemini Helium` | 常规全量上下文深审（L1 `medium` / L2 `high` / L3 `xhigh`）；复杂 L3 前置 `--meeting` | 不直接改代码；不对纯文案小改无脑跑 `xhigh` | 刷每月 $40 赠金，0 消耗 Opus 额度 |
| **第三层** | `Opus 5.5`（兜底：零上下文 `Carbon High`） | 仅 L3 发版前 1 轮背对背只读精准生产 `diff` 终审 | 不看 Helium 报告、不扫全仓、不写 CRUD、不投票吞孤点 | 仅在真碰钱/锁/权限/状态机/SQL 时启用 |

---

## 三、L1 / L2 / L3 自动分级与反附和审查协议

通过 `python3 代码/scripts/helium-audit.py`（或 `--decide-only` 单独预判）执行：

- **L1 微改动**（纯文案/颜色/间距/文档，≤ 2 文件且 8 项红线全低概率）→ Helium **`medium`** 快审错别字、安全区与禁区 → 推预览。
- **L2 常规改动**（状态/事件/表单/弹窗/普通接口/小程序禁区风险，或 ≥ 3 文件，未命中 L3）→ Helium **`high`** 带完整带行号源码深审 → 清零后推预览。
- **L3 核心大改动**（命中高危路径白名单如 `sql/bar/`、`BarPay`、`BarOrder`、`BarPerm`、`BarShift`、`BarSettle`、`BarMinSpend`、`BarMember`、`BarVoid`、`BarWine`、`paychannel`，或 `decision-2` 判定碰钱/锁/权限/改表/大重构 ≥ 0.55）→ 动手前闭门会 + 分批提交 + Helium **`xhigh`** + **1 轮第三层背对背只读 diff 终审**（Opus 5.5，遇 `429` 自动切零上下文 `Carbon High`）。
- **证伪纪律**：无论第二层还是第三层报出 P0/P1，主程一律**先写 1 条最小复现测试或 `grep` 源码核实**，确认是真 Bug 再修，防止模型臆测或互相附和把对的代码改坏。

---

## 四、2026-12-25 飞轮升级（来自前沿实战复盘与本仓实查）

在学习前沿 Antigravity 实战教程并与 ETH Zurich（`Evaluating AGENTS.md`）、Matt Pocock（`skills`）、Gemini 4 缓存机制及 2026 异构审查研究交叉印证后，完成以下升级并明确“不盲抄”边界：

### 本次已落地的优化
1. **修补 2 个失明/过期的 0-Token 门禁漏洞**：
   - `.agents/scripts/v62_ui_guard.py` 补覆盖 **`sub-shop/`** 分包与 `.ts` 文件（`v1.1.1` 迁移 8 页 9 弹层后原本漏检）；
   - `.github/workflows/1kb-ci.yml` 与 `.agents/skills/1kb-feature-delivery/scripts/fast-check.sh --mp` 从旧的「整包 `< 1 MB`」统一对齐官方分包规则（**主包 ≤ 2 MB、各分包 ≤ 2 MB、总包 ≤ 20 MB** + 安全正则 `??`/`?.(?!\d)` + 浏览器 DOM 检查），CI 同时补 `v1.*` 分支与脚本自测。
2. **规则文件瘦身与真相源统一**（ETH Zurich 研究：臃肿常驻规则降低 ~3% 成功率并多耗 20%+ Token）：
   - `GEMINI.md` 压至 **≤ 60 行**，仅留路由/目录/命令/硬红线；
   - 统一清理 `CLAUDE.md`、`1kb-ultra-rules.md`、`1kb-release-tiyan`、`1kb-handoff-opus`、`1kb-qa-redteam` 里过期的 `751+`/`757+`/`798+`/`<1MB`/旧双主程冲突，动态数字唯一只认 `协作总线.md`。
3. **接入 `gemini-decision-2` 自动分级闸**：`helium-audit.py` 默认先跑 0 输出 Token 预判，按 L1/L2/L3 自动选 `medium`/`high`/`xhigh`，并附 `--decide-only` 与 `--selftest`。
4. **固化 `thinking_level` 防破缓存 + 背对背异构审查 + 最后 30% 垂直切片票据化**：大收尾项（真支付、企业迁移、AI 管家前端收口、真店隔离）统一 `/grill-me` → 1 页 `SPEC` → 单窗可闭环垂直切片。

### 明确「不盲抄」的 3 件事
1. **不做扫街抓陌生商户冷线索**（如 Apify/Google Maps 爬虫）：本项目 `AI 获客方案` 已明确聚焦「老客回头 + 老客带新客」，下一阶段优先考虑接 `gemini-decision-2` 做老客召回打分排序。
2. **不在收银核心盲开 `/swarm` 多路并发改代码**：强资金/强锁序系统极易冲突与烧额度，继续坚持主程单兵直推；`/swarm` 仅留给完全解耦的调研/物料任务。
3. **不为赶时髦乱装浏览器/桌面壳**：小程序真机仍以 `mpv62.mjs` + 外网静态预览口为核心；仅在需要手机远程批 diff 或并行 `git worktree` 时按需尝试 `T3 Code`。

---

## 五、历史真实拦截战果（为什么这套体系值回票价？）

- **`v0.9.9` ～ `v0.9.11`**：Helium `xhigh` 拦下 `uni.showModal` 按钮 > 4 字微信真机静默失效 P0、`REPEATABLE READ` 旧快照复台 P1、撤销验券竞态 P1；Opus 5.5 拦下 `lockOrderWithSit` 跨服务漏锁逃低消 P1、撤销验券绕过退单双权与风控账本 P1。
- **`v1.0.2` → `v1.0.3`**：Opus `429` 额度耗尽后首次启用零上下文 `Gemini Carbon (High)` 自动替补，一轮抓出主程与两轮 Helium 均漏掉的 3 条深层并发/状态机 P1（`clearTablesBatch` 间隙锁与逆序死锁、`countStored` 漏 `status=3`、`BarPayService.close()` 漏释放换品单）；同时将 `@ts-nocheck` 符号导入检查固化进 `make_v63_css.py --check`。
- **`v1.1.1` → SOP v1.1.0**：主动自查规则与脚本漂移，抓出 `v62_ui_guard.py` 漏盯 `sub-shop/`、`1kb-ci.yml` 与 `fast-check.sh --mp` 卡死旧 1 MB 门禁，以及 4 份文档测试数与角色冲突，全部一次修复收口。

---

## 六、Google Drive / NotebookLM 永久原地覆盖清单

收藏目录 `1Kb酒吧收银系统`（固定目录 ID：`1gv--3hQpXs5RQ4mh9JF97d7MhB5QWa1P`）内全部核心文档绑定永久固定 File ID（登记在 [notebooklm-drive-manifest.json](notebooklm-drive-manifest.json)）：
- `00`：现有 UI 全界面实拍图册（PDF）
- `01`：项目总纲、架构定稿、核心 Skills 与数据库 SQL
- `02 (1of2)` & `02 (2of2)`：后端 Java 核心服务源码
- `03`：后端 Java 接口控制器与数据模型
- `04`：前端小程序页面与新工作台源码（含 `sub-shop/`）
- `05`：前端业务逻辑、API 清单、CI/守卫与设计规范脚本
- `06`：**AI 多模型协同开发与红队审计工作流**（本文件）

每次发版、代码推送或规程升级后统一运行：
`python3 代码/scripts/sync-notebooklm-drive.py --version <版本号> --desc "<摘要>"`
（按固定 File ID 原地 `update` + `rename`，绝不新建重复副本。）
