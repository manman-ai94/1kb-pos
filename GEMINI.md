# GEMINI.md · 1Kb 酒吧收银系统（精简总纲）

> 只留**路由、目录、门禁、硬红线**；动态版本/SQL/测试条数一律看 [协作总线.md](文档/协作总线.md) 第 2 节，完整 SOP 见 [AI多模型协同开发工作流.md](文档/AI多模型协同开发工作流.md)，工程细则见 [工程规矩.md](文档/工程规矩.md)。

## 1. 角色、模型路由与防破缓存（`GEMINI_NEON_OWNER`）
| 环节 | 模型 / 工具 | 规则 |
|---|---|---|
| 需求对齐 / 大架构 | `Gemini 4 Neon (High)` | **独立规划会话**；大项先 `/grill-me` → 1 页 `SPEC` → 单窗垂直切片票据 |
| 日常全栈编码 | `Gemini 4 Neon (Medium)` 或 `Orchestrator (Neon)` | **独立执行会话**；**严禁同会话中途切 `thinking_level`**（会 100% 击穿前缀缓存） |
| 常规 / 深度红队审计 | Antigravity 内置 `research` 只读子代理（`Gemini Helium`） | **首选方案（0 额外 API 费）**：按改动风险选 `Medium`（L1）/ `High`（L2）/ `XHigh`（L3），零上下文只读审 `git diff` + 源码；`helium-audit.py` 仅作 AI Studio 命令行备选 |
| L3 终极异构红队 | Antigravity 内置 `research` 只读子代理（`Gemini Carbon (High)`） | 仅 L3 发版前 1 轮只读 `git diff`；**背对背不看 Helium 报告**；单模型独报高危项先写测/`grep` 证伪（禁私自调高扣费第三方模型） |
| 自我递进与同步 | 活规程 + Google Drive 原地覆盖 | 每次复盘固化进脚本/门禁；发版或改规程必跑 `sync-notebooklm-drive.py`（固定 File ID 不建副本） |

## 2. 目录与真相源地图
- **唯一前端 UI 基线**：`代码/app/src/v62/` + `代码/app/src/sub-shop/`（外网预览 `pos.1kb2027.com/preview`；历史稿 `界面稿/6.2-终极重画/`、`6.3-全端升级方案/` 只作参考）
- **前端入口与接口**：`代码/app/src/pages/{live62,guest,login,password,pay}`、`sub-manage/`、`sub-extra/`、`api/bar/`、`styles/{tw62,k63}.css`（由 `make_v63_css.py` 生成，禁手改）
- **后端 / SQL / 测试**：`代码/backend/yudao-module-bar/.../service/`、`代码/backend/sql/bar/`、`代码/tests/`
- **协作与留痕**：`文档/协作总线.md`、`文档/交接单/<版本号>.md`、`文档/整改/进度记录.md`

## 3. 必跑门禁与常用命令
- **开发快检（0-Token 静音）**：`bash .agents/skills/1kb-feature-delivery/scripts/fast-check.sh --fe [--mp] <测试简称|all>`
- **独立红队审计（0 额外 API 费）**：先将 `git diff` 写入 scratch，派发 Antigravity 内置 `research` 只读子代理（`Model: "Gemini Helium (High/XHigh)"`；L3 背对背终审用 `"Gemini Carbon (High)"`）；若 AI Studio 另有余额亦可选跑 `python3 代码/scripts/helium-audit.py`
- **改库前置**：`bash 代码/scripts/backup-db.sh && bash 代码/scripts/restore-check.sh`
- **预览与发版（点头发版即默认授权完整 5 步闭环）**：`sync-preview.sh` → `deploy-tiyan.sh` → `upload-mp-tiyan.sh <版本> "<备注>"` → 刷总账 + `sync-notebooklm-drive.py --version <v版本>` → `git push` + 打 tag（少一步不算发完，必跑 `1kb-release-tiyan` 末尾核对命令）
- **提交前 4 道机械锁**：① 核对 `edit_file` 替换次数；② 改写接口/弹窗/权限全仓 `grep` 同类入口；③ 改资金/统计核对全链路消费端；④ 全量测试 + `--fe` + 小程序包 0 错（单包 ≤ 2 MB）。

## 4. 商业北极星与视觉红线
- **客群与模式**：3–15 人暗场清吧/酒馆；免费收银 + 5 天试用 + ¥99/月 AI 增值（净实收达标免次月）+ 渠道分润；排需求必过「有传播度吗？是换软件理由吗？」，**八成稳、两成疯**。
- **三个命根子**：客人主动扫码付（锁系统通道）｜业绩提成 100% 归桌台员工｜新手老板 60 秒看穿实收与跑冒滴漏。
- **90 / 8 / 2 视觉（6.3 终定，零黄色）**：90% 黑曜石 `#060609`/`#0F0F14`、8% 铂金银 `#CFD6E6/#E5E8F0`、2% 绯烟红 `#C4253D`；`Outfit` + `tabular-nums`；避让右上角胶囊；暗场收款码必为**纯白底**；底栏店员 3 格 / 老板 4 格。
- **跨端与过审**：三端同源（平板最后）；禁内嵌 SVG、`<Transition>`、`uni.showModal`（按钮 >4 字静默失效）；组件带 `virtualHost: true`；真数据包 `v-if="live.on"`；客人桌码**永久保留同源 H5 码 + 聚合 JSAPI 支付双轨**，禁客人自行换桌。

## 5. 财务、业务与安全绝对红线
1. **分单位与幂等**：钱全用后端整数「分」算，先锁单/锁行再查 `ridKeeper`，禁前端加总覆盖应收/实收，禁编造无来源数据；新表必带 `tenant_id` 与双店隔离测试。
2. **签单隔离**：`credit_pending` 不计入当天实收/单数/客单价/业绩/提成/优惠；仅回款当日补记；团购未核券与联台合并禁签单。
3. **盲盘交班**：`应有现金 = 备用金 + 现金收 − 现金退 − 本班现金支出`；提交前隐藏应有数；提交即开下一班，老板验收绝不阻断营业。
4. **预订隔离**：主图只锁今晚（06:00 切营业日，最远 90 天）；定金不算实收，到店抵扣、爽约没收才算实收（无酒不算业绩）。
5. **搭台与低消**：单桌最多 6 子单，单结仅该子单离桌；`BarMinSpendService` 按整桌含已结子单算低消；转/并/撤台同步清双向联台指针。
6. **赠酒与高频底线**：跨桌赠酒先付后出（受赠 ¥0 不计低消，婉拒原路退并扣提成记风控）；顶部任务三分流；下单即出品；已付退品需「退款+退单」双权；团购不享折扣/签单；已清台单仅原位改渠道/全退；店员禁看固定日摊与净结余；看板大数字 = 各渠道之和。
7. **安全禁令**：严禁读/印/提交 5 个机密文件（`.env.local`、`.env.tiyan`、`*账号.md`、`给何吉的留言.txt`）；严禁对 `pos.1kb2027.com` 跑自动测试/压测；部署、上传、`git push` 前须获老板确认。

## 6. 沟通与验收输出
- 中文大白话、**结论先行**；严禁编造未读源码或未见截图。
- 待拍板选择题给**双独立代码块**：`【给 AI 深度讨论版】` + `【给产品经理 / 老板大白话版】`。
- 验收固定三段：**1. 界面差异 → 2. 逻辑与源码漏洞 → 3. 优先级 P0/P1/P2**（每项标通过/不通过）。
