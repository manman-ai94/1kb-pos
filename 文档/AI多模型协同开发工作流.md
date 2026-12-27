# 1Kb 酒吧收银系统 · AI 多模型协同开发与红队审计工作流

> **现行版本**：v1.1.3（最后更新：2026-12-27）  
> **定位**：本项目 SOP 飞轮的唯一详规手册（[GEMINI.md](../GEMINI.md) 只保留 ≤ 60 行精简总纲，动态版本/SQL/测试条数一律只看 [协作总线.md](协作总线.md) 第 2 节）。本文件每次迭代均在 Google Drive 收藏目录 `1Kb酒吧收银系统` 内**原地覆盖更新**，保留原 File ID 与共享链接，绝不新建副本。

---

## 一、四档审查与协同飞轮全景（v1.1.3 升级版）

酒吧收银系统是**强资金、高并发、暗场快节奏**的生产级业务。单靠一个模型从头写到尾，必有两类致命盲区：**同家族思维盲区**与**上下文疲劳漏改**。因此采用 **「瘦规则 + 缓存友好会话 + 0-Token 硬门禁 + 四档背对背审查阵容（含 DeepSeek 灰度）+ 谁检出谁复验」** 闭环：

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
【一审 · 内置只读 research 子代理 · Gemini Helium】（走 Antigravity 自带订阅额度，0 额外 API 费；helium-audit.py 作命令行备选）
   ├─ L1 微改 → Helium (Medium) ｜ L2 常规 → Helium (High) ｜ L3 核心 → Helium (XHigh)
   └─ 深度猎杀：算账误差、旧快照、漏改入口、小程序禁区、sub-shop 边界、防连点
   │
   ▼（L3 核心大改动触发）
【L3 背对背双异构 · Carbon (High) 终审 + DeepSeek 灰度异构副审】（均不看一审报告，防“客气附和”）
   ├─ 内置零上下文 Gemini Carbon (High)：专攻跨服务漏锁、死锁序、越权绕过、跑冒滴漏、风控账本缺失
   ├─ DeepSeek（灰度入列）：跨厂商低成本异构副审，专攻数学算账恒等式、SQL 锁序、状态机边界穷举（仅传脱敏 diff，严禁送机密/真实客资）
   └─ 证伪 + 谁检出谁复验：单模型独报高危先写测/grep 证伪；修复 P0/P1 后由原检出方复验修复增量
   │
   ▼（仅 L3+ 大版本封板 / 钱袋子命根子，由老板或 Nova 点名特批）
【L3+ 终极守门 · Opus 5.5】（不进日常流水线，严禁私自调用）
   └─ 仅投喂精准生产 git diff（背对背不看前置报告），1 轮跨厂商终极守门；遇 429 由 Carbon High + DeepSeek 兜底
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
| **0 审门禁** | 本机 0-Token 硬门禁 | 全量 `node --test tests/`、`make_v63_css.py --check`（含 `v62/`+`sub-shop/` 与 `@ts-nocheck` 符号检查）、`vue-tsc`、分包 2 MB / `??` / `?.` / DOM 检查、`v62_ui_guard.py`、`safety_guard.py` | 不依赖模型主观判断 | **0 Token**；数秒到 1 分钟消灭低级错误 |
| **一审红队** | 内置只读 `Gemini Helium`（备选 `helium-audit.py`） | 全档一审（L1 `Medium` / L2 `High` / L3 `XHigh`）；复杂 L3 前置闭门会 | 不直接改代码；不对纯文案小改无脑跑 `XHigh` | 走 Antigravity 自带订阅额度，**0 额外 API 费** |
| **L3 终审** | 内置零上下文 `Gemini Carbon (High)` | L3 核心大改动背对背只读精准 diff 终审，主攻跨服务漏锁/死锁序/越权/跑冒滴漏 | 不看 Helium 报告、不扫全仓、不写 CRUD、不投票吞孤点 | 走 Antigravity 自带订阅额度，**0 额外 API 费** |
| **L3 灰度副审** | **`DeepSeek`（灰度入列）** | L3 核心改动跨厂商背对背异构副审（数学公式/SQL 锁序/状态机穷举）及自身检出项的增量补复验 | 不做 UI 像素/小程序生态主审；**严禁传 5 个机密文件或真实客资** | 极低成本打破 Gemini 同家族盲区，先灰度观察信号比 |
| **L3+ 特批终审** | `Opus 5.5`（**仅老板/Nova 点名特批**） | 仅 L3+ 大版本封板、真支付直连、鉴权安全命根子发版前 1 轮背对背精准生产 diff 终极守门 | **绝不进日常流水线、严禁私自调用**；不看前置报告、不写日常 CRUD | 高扣费严格门控；遇 `429` 无损切 `Carbon High + DeepSeek` |

---

## 三、四档审查阵容与反附和/谁检出谁复验协议

| 风险档位 | 适用范围 | 0 审（机械） | 一审 | 背对背异构终审 / 副审（不看一审报告） | 修复后补复验 |
| --- | --- | --- | --- | --- | --- |
| **L1 微改** | 纯文案 / 颜色 / 间距 / 文档（≤ 2 文件且无红线） | `fast-check.sh --fe` | `Helium (Medium)` | 无 | 无 |
| **L2 常规** | 普通 UI / 表单 / 弹窗 / 非资金接口（未命中 L3） | `fast-check.sh --fe --mp` | `Helium (High)` | 无 | 单测闭环 |
| **L3 核心** | 命中资金 / 锁 / 权限 / 状态机 / SQL / 报表（如 `sql/bar/`、`BarPay`、`BarOrder`、`BarPerm`、`BarShift`、`BarSettle`、`BarMinSpend`、`BarMember`、`BarVoid`、`BarWine`、`paychannel`） | `fast-check.sh --fe --mp all` | `Helium (XHigh)` | **零上下文 `Carbon (High)` 终审 + `DeepSeek` 灰度异构副审** | **谁检出谁复验**：修复 P0/P1 后由原检出方复验修复增量 + 独立复测 |
| **L3+ 封板 / 命根子** | 大版本封板发版前总审、真支付直连、鉴权安全大改 | 全量门禁 + 迁移逐行三方对账 | `Helium (XHigh)` | 在 L3 基础上，**仅由老板 / Nova 点名特批加开 1 轮 `Opus 5.5` 精准生产 diff 终极守门** | 证伪清零 + 谁检出谁复验 + 回归全绿 |

- **证伪与不投票纪律**：无论一审、终审、DeepSeek 灰度副审还是特批 Opus 5.5 报出 P0/P1，主程一律**先写 1 条最小复现测试或 `grep` 源码核实**，确认是真 Bug 再修，绝不靠模型投票淘汰孤点，也不盲改正确代码。
- **谁检出谁复验纪律**：一审/终审/副审检出的 P0/P1 修复后，**必须由原检出方针对修复增量 diff 做对应补复验**（防止「修 A 引出 B」或漏修分支），严禁主程 Neon 自审结案。
- **DeepSeek 灰度退出/转正观察指标**：灰度期记录真漏洞检出数、误报率、单次耗时与成本；仅投喂脱敏精准 `git diff` 与必要源码，绝不外泄机密文件或门店生产数据。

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
- **`v1.3.0 Slice 3` → SOP v1.1.3（2026-12-27）**：一审 `Helium XHigh` 检出 8 P1、零上下文 `Carbon High` 背对背独立检出 2 个真实 P0（`transferBatch` 分拆收款漏拷 4 列、`BarGuestService` 已开台桌关 `scanOrderOn` 漏前检），经独立 4 路径复测与 249,005 订单三方逐行对账后清零；会议正式定稿**四档审查阵容**，将 **`DeepSeek` 纳入 L3 灰度异构副审**、固化**「谁检出谁复验」**并明确 **`Opus 5.5` 仅 L3+ 老板/Nova 点名特批**，消除四份规程文档漂移。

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
