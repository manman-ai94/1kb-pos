# 1Kb 酒吧收银系统 · AI 多模型协同开发与红队审计工作流

> **现行版本**：v1.2.0（最后更新：2027-01-02）  
> **定位**：本项目 SOP 飞轮的唯一详规手册（[GEMINI.md](../GEMINI.md) 只保留 ≤ 60 行精简总纲，动态版本/SQL/测试条数一律只看 [协作总线.md](协作总线.md) 第 2 节）。本文件每次迭代均在 Google Drive 收藏目录 `1Kb酒吧收银系统` 内**原地覆盖更新**，保留原 File ID 与共享链接，绝不新建副本。

---

## 一、高速省流协同与红队审查飞轮全景（v1.2.0 方案 B 升级版）

酒吧收银系统是**强资金、高并发、暗场快节奏**的生产级业务。既要守住**「绝不算错钱、绝不死锁、绝不越权」**的底线，又要避免每切一小块就反复等重模型、拖长窗狂烧 Token。因此采用 **「瘦规则 + 小切片防雪球 + 0-Token 硬门禁 + 日常单路 Helium + 发版前核心 diff 并行双审 + 仅 P0 增量复验」** 闭环：

```text
需求输入（老板 / 产品经理）
   │
   ▼
【规划独立会话 · Gemini 4 Neon (High)】（大项先 /grill-me 榨干边界 → 1 页 SPEC → 拆小垂直切片，每片尽量 ≤15 文件 / 1,500 行）
   │
   ▼
【执行独立会话 · Gemini 4 Neon (Medium) 或 Orchestrator (Neon)】（严禁同会话中途切 thinking_level 防破缓存）
   ├─ 垂直切片一票一窗：SQL/后端/API/UI/测试闭环，做完即提交并清窗（/compact 或新窗）防上下文雪球
   ├─ 执行「防粗心 4 道机械锁」+ 按行号精准读段（不整文件乱吞）
   ├─ 跑通「本机 0-Token 硬门禁」（fast-check.sh --fe [--mp] all）
   └─ 【日常切片一审 · 内置只读 Helium】（0 额外 API 费；日常切片不喊 Carbon！）
        ├─ L1 微改（文案/样式/文档）→ Helium (Medium)
        └─ L2 常规（普通 UI/报表列/普通入口显示权限/单切片功能）→ Helium (High)
   │
   ▼（整版所有切片完工，准备发版前）
【发版前 L3 精准核心并发总审】（仅当 core-diff.sh 命中资金/锁/权限/状态机/SQL 后端核心变更时触发）
   ├─ ① 自动裁剪：运行 bash 代码/scripts/core-diff.sh --stat [基准tag]（剔除前端纯 UI/CSS/测试/文档，体量立减 60%+）
   ├─ ② 并行单轮：同时派发内置 Helium (High) + 零上下文 Carbon (High) 背对背总审（互不看报告，耗时不叠加）
   └─ ③ 证伪与收口：单模型独报高危先写测/grep 证伪；
        ├─ P0 致命漏洞 → 修复后由原检出方针对修复增量 diff 复验清零
        └─ P1 / P2 问题 → 补「先红后绿」自动化测试 + 本机全量回归通过即结案（不再喊 Carbon 二轮返工）
   │
   ▼（仅 L3+ 大版本封板 / 真支付直连，由老板或 Nova 点名特批）
【L3+ 终极守门 · Opus 5.5 / 可选 DeepSeek】（不进日常流水线，严禁私自调用）
   └─ 仅投喂裁剪后的精准核心 diff，1 轮跨厂商终极守门；平时不接外挂 API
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
| **规划会话** | `Gemini 4 Neon (High)` | `/grill-me` 榨干需求、写 1 页 `SPEC`、拆小垂直切片（每片尽量 ≤15 文件/1,500 行） | 不把规划会话拉长到写完全套代码 | 独立会话锁定 `High`，不中途降档 |
| **执行会话** | `Gemini 4 Neon (Medium)` / `Orchestrator (Neon)` | 单兵全栈交付、写先红后绿测试、按行号精准读段、机械自查、预览同步 | 不拉多余蜂群读全仓；不拖超大窗；**严禁同会话中途切 `thinking_level`** | 吃满隐式前缀缓存；每完成 1 个切片立即提交并清窗 |
| **0 审门禁** | 本机 0-Token 硬门禁 + `core-diff.sh` | 全量 `node --test tests/`、`make_v63_css.py --check`、`vue-tsc`、分包 2 MB / 禁用语法、`core-diff.sh` 裁剪核心 diff | 不依赖模型主观判断 | **0 Token**；几秒到 1 分钟消灭低级错误并给重审减负 60%+ |
| **日常切片一审** | 内置只读 `Gemini Helium`（备选 `helium-audit.py`） | 日常切片单路把关（L1 `Medium` / L2 `High`），覆盖前端交互、小程序禁区、漏改入口与普通业务 | 不直接改代码；不对纯文案小改烧 `XHigh`；**日常切片不拉 Carbon** | 走 Antigravity 自带订阅额度，**0 额外 API 费** |
| **发版前 L3 总审** | `Helium (High)` + 零上下文 `Carbon (High)` **并行单轮** | 整版发版前对 `core-diff.sh` 裁剪出的**后端资金/锁/权限/SQL/状态机**精准 diff 并发背对背总审 | 不在每个小切片中途出场；不看前端纯排版/CSS/测试；**P1/P2 不做二轮 Carbon 返工** | 走自带订阅额度 **0 额外 API 费**；并发执行 + 裁剪 60%+ 体量，耗时降 60%~70% |
| **L3+ 特批终审** | `Opus 5.5`（**仅老板/Nova 点名特批**）/ 可选 `DeepSeek` | 仅真支付直连、大版本钱袋子封板前 1 轮跨厂商精准 diff 终极守门 | **绝不进日常流水线、严禁私自调用**；日常不外接第三方 API | 严格门控；平时 0 额外外部 API 支出 |

---

## 三、四档审查阵容与「仅 P0 增量复验」协议

| 风险档位 | 适用范围 | 0 审（机械） | 日常切片审查 | 发版前并发背对背总审（互不看报告） | 修复后复验规则 |
| --- | --- | --- | --- | --- | --- |
| **L1 微改** | 纯文案 / 颜色 / 间距 / 文档（≤ 2 文件且无红线） | `fast-check.sh --fe` | `Helium (Medium)` | 无 | 无 |
| **L2 常规** | 普通 UI / 表单 / 弹窗 / 报表展示列 / 普通入口显示权限（不动资金计算/锁序/核心权限校验） | `fast-check.sh --fe --mp` | `Helium (High)` | 无 | 单测闭环 |
| **L3 核心（发版总审）** | 整版中命中资金计算 / 并发锁 / 权限防绕过 / 状态机 / SQL 迁移（`core-diff.sh --stat` 命中后端核心变更） | `fast-check.sh --fe --mp all` + `core-diff.sh --stat` | 开发期各切片仅走 `Helium (High)`，**不喊 Carbon** | 发版前一次性 **并行启动** `Helium (High)` + 零上下文 `Carbon (High)` 审裁剪后的核心 diff | **仅 P0 致命漏洞**由原检出方复验修复增量 diff；**P1/P2 补先红后绿自动测试 + 全量回归通过即结案** |
| **L3+ 封板 / 命根子** | 真支付直连、核心鉴权大改或大版本封板 | 全量门禁 + `core-diff.sh` + 迁移对账 | 同上 | 在 L3 基础上，**仅由老板 / Nova 点名特批加开 1 轮 `Opus 5.5`（或按需 `DeepSeek` 脱敏抽查）** | P0 增量复验清零 + 回归全绿 |

- **证伪与不投票纪律**：无论 `Helium`、`Carbon` 还是特批模型报出 P0/P1，主程一律**先写 1 条最小复现测试或 `grep` 源码核实**，确认是真 Bug 再修，绝不靠模型投票淘汰孤点，也不盲改正确代码。
- **P0 vs P1/P2 分级复验纪律（v1.2.0 提速核心）**：
  - **P0 致命漏洞**（算错钱、并发死锁/穿仓、越权绕过、数据污染）：修完后必须把修复的几十行增量 diff 发给原检出方复验通过；
  - **P1/P2 常规问题**：修完后补上能精准复现的「先红后绿」自动化测试并跑通全量回归即直接结案，**不再反复唤醒重模型 Carbon 干等二审**；同时将高频机械问题沉淀进 `fast-check.sh` 实现 0-Token 永久拦截。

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
- **`v1.3.0 Slice 3` → SOP v1.1.3（2026-12-27）**：一审 `Helium XHigh` 检出 8 P1、零上下文 `Carbon High` 背对背独立检出 2 个真实 P0（`transferBatch` 分拆收款漏拷 4 列、`BarGuestService` 已开台桌关 `scanOrderOn` 漏前检），经独立 4 路径复测与 249,005 订单三方逐行对账后清零。
- **`v1.6.0` / `v1.7.0` 复盘 → SOP v1.2.0（2027-01-02）**：实测 `v1.6.0`（3/4 切片）与 `v1.7.0`（2/3 切片）高频触发 L3 全包双盲审与二轮复验，单切片达 40~43 文件、+4,500~6,800 行，大量前端纯 UI 与测试噪音导致 Carbon 等待过长、Token 消耗过大。正式落地**方案 B（SOP v1.2.0）**：新增 `代码/scripts/core-diff.sh`（对 `v1.6.0..v1.7.0` 实测裁剪 **60.8%** 噪音行：89 文件 10,474 行 → 26 核心文件 4,103 行）；日常切片取消 Carbon 改单路 `Helium`；整版发版前 `Helium (High) + Carbon (High)` **并行单轮**审精简核心 diff；取消 P1/P2 重模型二轮复验（改先红后绿单测闭环，仅 P0 增量复验）；切片严控 ≤15 文件/1,500 行防主程雪球；暂不接入额外外部 API（Grok 5 不接，DeepSeek 仅留真支付前按需可选）。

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
