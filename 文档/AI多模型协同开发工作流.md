# 1Kb 酒吧收银系统 · AI 多模型协同开发与红队审计工作流

> **现行版本**：v1.3.0（最后更新：2027-01-02）  
> **定位**：本项目 SOP 飞轮的**唯一详规手册**（[GEMINI.md](../GEMINI.md) 与 `.agents/rules/1kb-ultra-rules.md` 仅留 1–2 行指向本手册；动态版本/SQL/测试条数唯一看 [协作总线.md](协作总线.md) 第 2 节）。本文件每次迭代均在 Google Drive 收藏目录 `1Kb酒吧收银系统` 内**原地覆盖更新**，保留原 File ID 与共享链接，绝不新建副本。

---

## 一、异步核心审与红队飞轮全景（SOP v1.3.0）

酒吧收银系统是**强资金、高并发、暗场快节奏**的生产级业务。既要守住**「绝不算错钱、绝不死锁、绝不越权」**的底线，又要避免发版前把 3–4 个大切片攒成一坨巨型 diff 拖慢收口、同时杜绝 `core-diff.sh` 漏审前端钱/防重或未跟踪文件误判。SOP v1.3.0 正式升级为 **「按切片后台异步 Carbon 审 + 游标追踪 + 发版前增量收口与跨切片不变量检查 + 按问题类型复验」**：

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
   ├─ 【日常切片一审 · 内置只读 Helium】（0 额外 API 费）：L1 微改 Medium / L2 常规 High
   └─ 【切片后台异步 Carbon 审】（不阻塞主程开下一切片！）
        ├─ 触发条件：切片核心 diff ≥ 300 行，或动到 锁 / SQL / 权限 / 幂等(requestId)
        ├─ 裁剪与分块：core-diff.sh --since <上片sha> --chunk 800 --out /tmp/l3-sN（默认 -U15 + 仅加锁方法完整函数，超 800 行真切开；含后端黑名单 + 前端钱/防重 + SQL + 测试断言变更）
        ├─ 后台派发：零上下文 Carbon (High) 异步只读审，主程不干等直接推进下一切片
        ├─ 冲突止血：若 Carbon 报出 P0 且下一切片改同一块代码/状态机 → 先停下来修完再继续
        └─ 游标与留痕：审毕清零后跑 core-diff.sh --mark <已审sha> 推进游标 文档/交接单/.l3-audited-upto（提交进 git），并记入 文档/交接单/<版本>-audit.md
   │
   ▼（整版所有切片完工，准备发版前）
【发版前增量收口 & 跨切片检查】（小版本例外：整版核心 diff < 800 行时，可免切片异步，发版前一次性审完）
   ├─ ① 增量补审：core-diff.sh --stat 检查游标后未审增量；仅对 --since <游标sha> 之后未审增量补审（exit 10 表示无增量直接跳过）
   ├─ ② 前端钱/防重专审：派 Helium (High) 专审 core-diff.sh --only fe（v62/live、v62/logic、api/bar、sub-shop/*.ts、utils/rid.ts、utils/request.ts）与测试断言变更段
   ├─ ③ 跨切片不变量检查：附「锁序与不变量清单」（见第四节）做整版跨切片一致性核验
   └─ ④ 留痕与签字：汇总写入 文档/交接单/<版本>-audit.md（必须含提交范围、模型、P0=0 签字）
   │
   ▼（仅 L3+ 大版本封板 / 真支付直连，由老板或 Nova 点名特批）
【L3+ 特批终审 · Opus 5.5】（暂不接 DeepSeek / Grok 等外部 API；严禁私自调用）
   └─ 仅投喂裁剪后的精准核心 diff（-W、分块），1 轮跨厂商终极守门
   │
   ▼
【一站式安全发布与全员透明同步】（1kb-release-tiyan 5 步闭环）
   ├─ ① 同步外网纯静态预览口（sync-preview.sh → pos.1kb2027.com/preview）
   ├─ ② 备份演练 + 体验服后端换包上线 + 3 项线上自查（deploy-tiyan.sh）
   ├─ ③ 微信体验版构建（主包/各分包 ≤ 2 MB、总包 ≤ 20 MB）+ 同源比对 + 上传（upload-mp-tiyan.sh）
   └─ ④ 刷总账/进度记录 → sync-notebooklm-drive.py 原地覆盖云盘 → git push + Tag → VER 机械核对（含 audit 文件与 P0=0）
```

---

## 二、角色分工、缓存铁律与成本策略

| 层级 | 角色 / 工具 | 负责什么 | 明确不做什么 | 成本与缓存策略 |
| --- | --- | --- | --- | --- |
| **规划会话** | `Gemini 4 Neon (High)` | `/grill-me` 榨干需求、写 1 页 `SPEC`、拆小垂直切片（每片尽量 ≤15 文件/1,500 行） | 不把规划会话拉长到写完全套代码 | 独立会话锁定 `High`，不中途降档 |
| **执行会话** | `Gemini 4 Neon (Medium)` / `Orchestrator (Neon)` | 单兵全栈交付、写先红后绿测试、按行号精准读段、机械自查、预览同步 | 不拉多余蜂群读全仓；不拖超大窗；**严禁同会话中途切 `thinking_level`** | 吃满隐式前缀缓存；每片提交即清窗 |
| **0 审门禁** | 本机 0-Token 硬门禁 + `core-diff.sh` | `fast-check.sh --fe [--mp] all`、`make_v63_css.py --check`、`vue-tsc`、分包 2 MB / 禁用语法；`core-diff.sh` 裁剪（默认 `-U15` + 仅加锁方法完整函数、四段含 `utils/rid.ts` & `utils/request.ts`、`--chunk 800` 严格切分、`--since`/`--mark <sha>`、减测/未归类 WARN） | 不依赖模型主观判断；工作区有未提交已跟踪改动直接拒跑（忽略未跟踪文件） | **0 Token**；未命中核心返回退出码 `10` |
| **日常与前端专审** | 内置只读 `Gemini Helium` | 切片常规把关（L1 `Medium` / L2 `High`）；发版前专审前端钱与防重段（`--only fe`）与交互/小程序禁区 | 不直接改代码；不对纯文案烧 `XHigh` | 走 Antigravity 订阅额度，**0 额外 API 费** |
| **异步核心审** | 零上下文只读 `Gemini Carbon (High)` | 切片核心 diff ≥ 300 行或动锁/SQL/权限/幂等时**后台异步**审（`-U15` + 加锁方法完整函数、`--chunk 800`）；发版前仅补审游标后增量 + 跨切片不变量 | 不阻塞主程下一切片（除非报 P0 且下一片改同一块）；不看纯模板/CSS；整版核心 < 800 行免异步 | 走自带订阅额度 **0 额外 API 费**；切片期消化审查延迟，发版收口极快 |
| **L3+ 特批终审** | `Opus 5.5`（**仅老板/Nova 点名特批**） | 仅真支付直连、大版本钱袋子封板前 1 轮跨厂商精准核心 diff 终极守门 | **绝不进日常流水线、严禁私自调用**；DeepSeek / Grok 等外部模型**暂不接** | 严格门控；平时 0 外部 API 支出 |

---

## 三、审查分档、「按类型复验」与留痕协议

| 风险档位 | 适用范围 | 0 审（机械） | 切片期审查 | 发版前收口 | 修复后复验规则（按类型不按标签） |
| --- | --- | --- | --- | --- | --- |
| **L1 微改** | 纯文案 / 颜色 / 间距 / 文档（`core-diff.sh` 返回 `exit 10`） | `fast-check.sh --fe` | `Helium (Medium)` | 无 | 无 |
| **L2 常规** | 普通 UI / 表单 / 弹窗 / 纯展示列（核心 diff < 300 行且不动锁/SQL/权限/幂等） | `fast-check.sh --fe --mp` | `Helium (High)` | 若整版累计核心 < 800 行，发版前一次性审完 | 非资金/锁/权限/幂等类单测闭环 |
| **L3 核心（异步审）** | 切片核心 diff ≥ 300 行，或动到 **锁 / SQL / 权限 / 幂等(`requestId`)** | `fast-check.sh --fe --mp all` + `core-diff.sh --stat` | 切片提交后后台异步派零上下文 `Carbon (High)`（`-U15`+加锁完整函数、`--chunk 800`），主程继续下一片；报 P0 且下片改同块则先停修；清零后 `--mark <已审sha>` 推游标入 git | 只审 `--since <游标>` 未审增量 + `Helium (High)` 专审 `--only fe` + 跨切片「锁序与不变量清单」核验 | **凡算错钱 / 锁 / 死锁 / 越权 / 幂等类问题，无论标 P0 还是 P1，一律由原检出方针对修复增量 diff 复验清零**；其余 P1/P2 补「先红后绿」单测 + 全量回归通过即结案 |
| **L3+ 封板 / 命根子** | 真支付直连、核心鉴权大改或大版本封板 | 全量门禁 + `core-diff.sh` + 迁移对账 | 同上 | 在 L3 收口基础上，**仅老板/Nova 点名特批加开 1 轮 `Opus 5.5`**（暂不接 DeepSeek） | 同上 + 回归全绿 |

### 1. 证伪与不投票纪律
无论 `Helium`、`Carbon` 还是特批 `Opus 5.5` 报出高危问题，主程一律**先写 1 条最小复现测试或 `grep` 源码核实**，确认是真 Bug 再修，绝不靠模型投票淘汰孤点，也不盲改正确代码。

### 2. 审计留痕与游标协议（发版硬门禁）
- **游标文件（提交进 git）**：`文档/交接单/.l3-audited-upto`（一行 `<40位sha> <YYYY-MM-DD> <模型名>`），每次切片或发版 Carbon 审清零后**必须显式指定审到的提交**执行 `bash 代码/scripts/core-diff.sh --mark <已审sha> --model Carbon-High`（严禁默认标 HEAD 防漏审新切片）并提交进 git。
- **审计记录**：每次切片审与发版总审均追加写入 `文档/交接单/<版本>-audit.md`（如 `v1.8.0-audit.md`），必须包含：
  1. 范围与游标（`<base>..<head>`、是否命中 `WARN 未归类` / `WARN 测试条数减少`）；
  2. 参与模型与分段（后端核心 / 前端钱与防重 / SQL / 测试断言变更）；
  3. 发现与处置明细（按类型区分：资金/锁/死锁/越权/幂等原检出方增量复验结果；其余单测闭环测试名）；
  4. 明确签字行：`结论：PASS（P0=0, P1=0）`（`1kb-release-tiyan` 收尾核对会用 `grep` 校验该文件存在且含 `P0=0`）。

---

## 四、发版前跨切片「锁序与不变量清单」

当整版拆为多个切片分别异步审计时，发版收口必过本清单，防单个切片各自正确但跨切片拼装出现死锁或账务漂移：

1. **加锁顺序不变量**：同一事务内锁表/锁单遵循固定序（多单/多桌一律按主键 `id` 升序 `ORDER BY id ASC` 锁；跨聚合优先 `订单/桌台 → 班次(BarShiftLock) → 挂账/会员/存酒`），严禁某切片逆序拿锁；所有要锁单的操作，锁单必须是事务内首次数据库读。
2. **幂等与重试不变量**：防重统一用 **`requestId（ridKeeper 校验）`**，且必须在锁单/锁行之后的首次普通读查重；`@BarRetryOnDeadlock` 仅用于单接口单事务纯写库，`@BarNoDeadlockRetry` 必加在含事务外外部通道调用或多段提交的接口上（细则见 [工程规矩.md](工程规矩.md)）。
3. **钱与统计不变量**：全链路后端整数「分」算；挂账（`credit_pending`）绝不计当日实收/单数/客单价/业绩/提成/优惠，回款绝不写 `bar_payment` 与盲盘现金；团购代金券不计营业实收且不穿透挂账；看板大数字 = 各渠道之和；`bar_order_settle` 只增不改。
4. **权限与租户不变量**：新表必带 `tenant_id` 与双店隔离单测；所有新接口经 `BarPermService` / `BarRoles.ADMIN` / `BarRoles.OWNER` 校验；`core-diff.sh` 输出中无未解释的 `WARN 未归类后端文件` 与 `WARN 测试条数减少`。

---

## 五、历史演进与真实拦截战果

- **`v0.9.9` ～ `v0.9.11`**：Helium `xhigh` 拦下 `uni.showModal` 按钮 > 4 字微信真机静默失效 P0、`REPEATABLE READ` 旧快照复台 P1、撤销验券竞态 P1；Opus 5.5 拦下 `lockOrderWithSit` 跨服务漏锁逃低消 P1、撤销验券绕过退单双权与风控账本 P1。
- **`v1.0.2` → `v1.0.3`**：Opus `429` 额度耗尽后首次启用零上下文 `Gemini Carbon (High)` 自动替补，一轮抓出 3 条深层并发/状态机 P1（`clearTablesBatch` 间隙锁与逆序死锁、`countStored` 漏 `status=3`、`BarPayService.close()` 漏释放换品单）；将 `@ts-nocheck` 符号导入检查固化进 `make_v63_css.py --check`。
- **`v1.1.1` → SOP v1.1.0（2026-12-25）**：修补 `v62_ui_guard.py` 漏盯 `sub-shop/` 与 CI/快检旧 1 MB 门禁漂移；`GEMINI.md` 瘦身至 ≤ 60 行；明确不盲抄冷线索爬虫、不在核心收银盲开 `/swarm` 并发改代码。
- **`v1.3.0 Slice 3` → SOP v1.1.3（2026-12-27）**：一审 `Helium XHigh` 检出 8 P1、零上下文 `Carbon High` 背对背独立检出 2 个真实 P0（`transferBatch` 分拆收款漏拷 4 列、`BarGuestService` 已开台桌关 `scanOrderOn` 漏前检），经 249,005 订单三方逐行对账后清零。
- **`v1.6.0` / `v1.7.0` 复盘 → SOP v1.2.0（2027-01-02）**：引入 `core-diff.sh` 裁剪 60.8% 噪音行，取消日常切片阻塞式 Carbon 审与 P1/P2 重模型二轮返工。
- **架构/金融 QA 复审 → SOP v1.3.0（2027-01-02）**：修复 `core-diff.sh` 把未跟踪文件误判为脏工作区导致跳过总审的 P0 缺陷；升级为**按切片后台异步 Carbon 审 + 游标入库追踪（`--since`/`--mark <sha>` 必传防误标 HEAD）+ 后端黑名单/前端钱与防重（含 `utils/rid.ts` & `utils/request.ts`）默认纳入/测试减测告警/默认 `-U15` 仅对加锁方法精确展开完整函数/`--chunk 800` 严格切块 + 退出码 `10` + 跨切片不变量清单**；复验改为**按类型不按标签**（资金/锁/死锁/越权/幂等无论 P0/P1 一律原检出方复验）；落地 `<版本>-audit.md` 留痕与 `1kb-release-tiyan` 机械核对；全仓规则去重瘦身并明确暂不接 DeepSeek。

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
