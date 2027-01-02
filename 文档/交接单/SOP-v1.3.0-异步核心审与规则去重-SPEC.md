# SOP v1.3.0 · 异步核心审 + core-diff 修洞 + 规则去重（SPEC，老板 2027-01-02 已点头）

> 来源：2027-01-02 对 SOP v1.2.0 的独立架构 / 金融 QA 审查。**本文件就是新窗口的开工票据**，新窗口直接照此执行，不需要老板再复述。
> 执行会话：`Gemini 4 Neon (Medium)` 或 `Orchestrator (Neon)`，单窗闭环；只动脚本与规则文档，**不动业务代码**。

## 一、老板已拍板的结论
- 采用 **「按切片后台异步 Carbon 审 + 发版前只补审游标之后增量」**，替代 v1.2.0 的「发版前攒一起集中审 1 次」。
- 小版本例外：整版核心 diff **< 800 行**时，仍可发版前一次性审完，不走异步。
- 暂不接 DeepSeek / Grok 等外部模型；Opus 5.5 仍仅老板/Nova 点名特批。

## 二、切片 A：修 `代码/scripts/core-diff.sh`（P0，先做）
1. **修误判**：现 L61-62 把未跟踪文件（`??`）也当"工作区有改动"，导致基准变 `HEAD`、丢掉 tag 以来全部已提交改动并输出"无需 Carbon"。改为：默认永远 `<最近 v* tag>..HEAD`；工作区有**已跟踪**改动时直接报错退出（提示先提交），未跟踪文件忽略。
2. **新增 `--since <sha>`**：只审某提交之后的增量；新增 `--mark` 把本次审到的 HEAD 写入游标文件 `文档/交接单/.l3-audited-upto`（一行 sha + 日期 + 审计模型）；不带 `--since` 且游标存在时，`--stat` 提示"游标之后未审增量 N 行"。
3. **前端钱/防重默认纳入**：`代码/app/src/v62/live/*.ts`、`v62/logic/*.ts`、`api/bar/*.ts`、`sub-shop/**/*.ts`（排除 `.vue/.css`）；输出时按「后端核心 / 前端钱与防重 / SQL」三段分块标题，便于分别派审。
4. **后端改黑名单制**：`yudao-module-bar/src/main/java/**` 全纳入（仅排除 `*Test*.java`、纯 VO 可选），并纳入 `yudao-server/**/application*.y*ml`、`yudao-framework/**/tenant|security/**`；出现未归类后端文件打印 `WARN 未归类`。
5. **默认带完整函数上下文**：diff 用 `-W`（`--function-context`），保留 `--u3` 开关回退。
6. **测试断言篡改单独输出**：`代码/tests/` 中被修改/删除（`--diff-filter=MD`）的测试文件单独成一段「测试断言变更」，一并送审；测试条数减少时报 `WARN`。
7. **分块**：新增 `--chunk 800`，按业务域（order/pay/credit/member/shift/perm/其他）切成 ≤800 行的多个文件输出到 `--out` 目录。
8. 未命中核心时退出码改为 `10`（区别于成功 0），便于脚本判断。
- **验收**：脚本自测用临时 git 仓（`mktemp -d`）覆盖：有未跟踪文件仍取 tag 基准；`--since` 正确；前端 `v62/live` 改动被纳入；测试断言改动被单列；`bash -n` 与 `shellcheck`（如有）通过。

## 三、切片 B：规则与文档同步（同窗或下一窗）
1. **异步审规则**写入唯一详规 `文档/AI多模型协同开发工作流.md`：切片核心 diff ≥300 行或动锁/SQL/权限/幂等 → 后台派零上下文 `Carbon (High)`（`-W`、分块），主程不阻塞继续下一片；Carbon 报 P0 且下一片改同一块 → 先停修；发版前只审游标后增量 + `Helium (High)` 专审前端钱/防重段 + 一份「锁序与不变量清单」做跨切片检查。
2. **复验按类型不按标签**：凡算错钱 / 锁 / 死锁 / 越权 / 幂等类问题，无论标 P0 还是 P1，一律原检出方增量复验；其余 P1/P2 先红后绿单测闭环。
3. **审计留痕**：每次切片审与发版总审写入 `文档/交接单/<版本>-audit.md`（提交范围、模型、结论）；`1kb-release-tiyan` 收尾核对命令改为 `VER` 传参（删掉写死的 `v1.1.3`），并 grep 该 audit 文件存在且含 `P0=0`。
4. **去重瘦身**：`GEMINI.md` 与 `1kb-ultra-rules.md` 的 L3 条款各压成 1–2 行 + 指向工作流；`1kb-feature-delivery` 的 description 删 `helium-audit.py auto-tiering`；`1kb-handoff-opus` 改写头部过期日期并说明默认是 Carbon 打包；DeepSeek 条款统一改为"暂不接"。
5. **协作总线**：第 3.2 / 5.2 / 6 节中"转 Claude / Claude 主责"改为 `Neon 主程 + Carbon 只读审`（Claude 仅特批）；第 2 节快照每格压到 ≤3 行，长流水挪 `文档/整改/进度记录.md`；文件标题去掉"双 AI"。
6. 统一术语：幂等统一称 `requestId（ridKeeper 校验）`；在 `文档/工程规矩.md` 写清 `@BarRetryOnDeadlock`（纯写库单事务）与 `@BarNoDeadlockRetry`（涉外部通道）的适用边界。

## 四、收口
- 本次只动脚本与文档：跑 `bash -n 代码/scripts/core-diff.sh` + 脚本自测 + `fast-check.sh --fe`（确认未误伤）。
- 规程升级需按惯例跑 `sync-notebooklm-drive.py` 原地覆盖 `06`；**`git push` 前先问老板**。
- 做完提醒老板开新窗。
