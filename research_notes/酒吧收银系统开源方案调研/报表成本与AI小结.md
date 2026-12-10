# 收银系统"看懂生意"模块：报表图表、每杯成本毛利、AI 每日小结（开源工具 + 大陆合规与成本）

> 查看日期：2026-11-28（所有价格、版本、备案信息均为当天查看）。
> 核实方式说明：标"已打开原页"的，是当天直接抓取官方页面或仓库文件读到的；标"搜索摘要"的，只在搜索结果摘要里看到、没有打开原页逐字核对；标"未核实"的就是没查到。
> 提醒：价格表是通过自动读网页工具提取的，数字做预算前请再对一次官方页面。文中出现的模型名（如 deepseek-v4-pro、qwen4-max、doubao-seed-2.1、ERNIE-5.5、GLM-5.3、kimi-k3）都是当天官方页面上的原名。

---

## 问题 1：图表和报表——图表库（网页 + 微信小程序）与开源 BI 能不能用、要不要用

### Takeaway
图表库层面 ECharts（Apache-2.0）最稳妥：网页直接用，小程序用官方手册推荐的 echarts-for-weixin（BSD-3）套壳，许可证都允许闭源收费；但 echarts-for-weixin 和 uCharts 的代码都已一两年以上没更新，要当"能用但没人维护"看待。开源 BI（Metabase / DataEase）嵌入闭源收费 SaaS 都有许可证坑（AGPL/改版 GPL + 必须保留 LOGO + 多租户功能收费），Superset 许可证没问题但太重；对"每店几张固定看板"属于多余。

### Cited Findings

**图表库（许可证 + 活跃度，2026-11-28 查看）**

| 项目 | 许可证 | 能否用于闭源收费 | 活跃度 | 来源 |
|---|---|---|---|---|
| Apache ECharts | Apache-2.0 | 可以（保留版权声明/NOTICE） | 约 6.78 万 star；最新发布 6.1.0（2026-05-28）；最近推送 2026-11-25 | [仓库](https://github.com/apache/echarts)、[releases](https://github.com/apache/echarts/releases) |
| echarts-for-weixin（ECharts 的微信小程序组件） | BSD-3-Clause | 可以（保留版权声明） | 约 7500 star；最新 release v2.0.0 是 2021-04-29；最近提交 2024-03-12（GitHub API 显示最近推送 2024-06-09）——基本停更 | [仓库](https://github.com/ecomfe/echarts-for-weixin)、[LICENSE](https://github.com/ecomfe/echarts-for-weixin/blob/master/LICENSE) |
| uCharts（跨端小程序图表库） | Apache-2.0 | 可以 | Gitee 约 3796 star；Gitee API 显示代码最近推送 2023-11-04（仓库元信息 2026-11-18 有更新）——代码两年没动 | [Gitee 仓库](https://gitee.com/uCharts/uCharts)、[LICENSE](https://gitee.com/uCharts/uCharts/blob/master/LICENSE) |
| AntV F2（移动端图表） | MIT | 可以 | 约 8000 star；最新 release v5.14.0（2025-11-10）；最近推送 2026-05-19 | [仓库](https://github.com/antvis/F2) |
| AntV G2（网页图表） | MIT | 可以 | 约 1.27 万 star；最近推送 2026-11-25 | [仓库](https://github.com/antvis/G2) |
| Chart.js | MIT | 可以 | 最新 release v4.6.2（2026-11-23）；最近提交 2026-11-29（UTC） | [仓库](https://github.com/chartjs/Chart.js)、[LICENSE](https://github.com/chartjs/Chart.js/blob/master/LICENSE.md) |

- ECharts 官方手册明确推荐小程序用 echarts-for-weixin：下载该项目，必要时把 `ec-canvas` 目录下的 `echarts.js` 换成最新版；想减小包体积可用官网"自定义构建"只打包用到的图表类型。（已打开原页）— [ECharts 手册·微信小程序](https://echarts.apache.org/handbook/zh/how-to/cross-platform/wechat-app/)
- 同一页面说明：微信基础库 >= 2.9.0 时默认走新版 Canvas 2d，官方"强烈建议开启"，能提升渲染性能并解决非同层渲染问题。（已打开原页）— [ECharts 手册·微信小程序](https://echarts.apache.org/handbook/zh/how-to/cross-platform/wechat-app/)
- uCharts 自述支持 H5、APP、微信/支付宝/钉钉/百度/头条/QQ/快手等小程序以及 Vue、Taro 等框架。— [Gitee 仓库描述](https://gitee.com/uCharts/uCharts)

**开源 BI（许可证，2026-11-28 查看）**

- **Metabase**：仓库 LICENSE 写明，顶层 `enterprise` 目录以外的代码是 AGPL，`enterprise` 目录内是 Metabase 商业许可证。最新 release v0.65.7.4（2026-11-27）。（已打开原文件）— [LICENSE.txt](https://github.com/metabase/metabase/blob/master/LICENSE.txt)
- Metabase 官方许可页给出嵌入到别的应用里的三条路：(1) 遵守 AGPL；(2) 按 Embedding License，条件是在嵌入内容上保留 "Powered by Metabase" 标志；(3) 购买商业许可证。并写明没有商业许可证就"不能使用任何 Enterprise 功能"。（已打开原页）— [metabase.com/license](https://www.metabase.com/license)
- 交互式嵌入、数据沙箱（按租户/行隔离数据）、审计、SSO 属于 Enterprise 功能，需商业许可。（搜索摘要，未逐字核对）— [metabase.com/license](https://www.metabase.com/license)、[Metabase 论坛](https://discourse.metabase.com/t/license-for-saas-premise/9887)
- 第三方文章对"免费嵌入到底能做到哪一步"说法不一（有的说保留标志即可免 AGPL 义务，有的说嵌入必须买商业许可）；Embedding License 页面最后更新于 2017 年，商业条款在 2024、2025 年改过。结论：要用必须直接向 Metabase 确认。（搜索摘要）— [Embedding License](https://www.metabase.com/license/embedding)、[Commercial License](https://www.metabase.com/license/commercial)
- **Apache Superset**：Apache-2.0，无闭源/收费限制；最新 release 7.0.0rc3（2026-11-19），最近提交 2026-11-28；官方仓库内带嵌入用的 `@superset-ui/embedded-sdk`。（已打开原文件）— [仓库](https://github.com/apache/superset)、[LICENSE.txt](https://github.com/apache/superset/blob/master/LICENSE.txt)、[embedded-sdk](https://github.com/apache/superset/tree/master/superset-embedded-sdk)
- **DataEase**：LICENSE 原文是"改版 GPLv3"，附加条件第 1 条：使用 DataEase 前端时不得移除或修改控制台或应用里的 LOGO 和版权信息；其余按 GPLv3。最新 release v2.10.29（2026-11-26）。（已打开原文件）— [LICENSE](https://github.com/dataease/dataease/blob/master/LICENSE)
- DataEase 官方宣传册称"嵌入式集成""组织角色权限管理"等属于 X-Pack 增强包（企业版）。（搜索摘要，未打开 PDF）— [DataEase 介绍 2026](https://fit2cloud.com/dataease/download/introduce-dataease_2026.pdf)

### Inferences
- 网页端后台和老板看板：直接用 ECharts（或 Chart.js）即可，许可证最宽松、最活跃。
- 微信小程序：三个候选（echarts-for-weixin、uCharts、F2）里前两个代码已停更（2024-03 / 2023-11）。echarts-for-weixin 只是一层薄壳，内核 `echarts.js` 可以自己换成最新版，所以"壳停更"的风险相对可控；uCharts 是独立实现，停更意味着整库没人修。若小程序用 Taro / uni-app 开发，还要看框架侧的适配（本次未核实）。
- "每家店几张固定看板"本质是几条固定的汇总查询 + 图表库渲染，不需要 BI。上 BI 反而要多部署一套服务、解决多租户数据隔离（Metabase 的隔离功能要付费、DataEase 的嵌入在企业版）、保留对方 LOGO、处理 AGPL/GPL 合规，对一个人 + AI 的团队是净负担。
- 如果以后要做"老板自己拖拽建报表"，许可证上只有 Superset（Apache-2.0）能无顾虑地嵌进闭源收费产品。

### Gaps
- AntV F2 在微信小程序里的官方适配包现状（包名、是否还维护）未核实：读取其中文 README 未取到小程序相关内容。
- Chart.js 是否有可靠的小程序适配未核实。
- uCharts 官网是否有付费会员/付费组件、最近是否在别的仓库继续开发，未核实。
- Metabase Embedding License 在 2026 年是否仍然有效、免费静态嵌入的具体边界，未向官方确认。
- 小程序 web-view 内嵌 BI 页面的可行性（主体资质、业务域名限制）未核实。

---

## 问题 2：成本毛利——开源配方成本/酒水库存项目、数据模型、pour cost 算法与参考值

### Takeaway
没有找到可以直接拿来当"酒吧成本毛利模块"的开源成品；最接近的是 Bar Assistant（MIT，活跃，可放心借鉴甚至复用代码）和 Cocktail-Manager（AGPL + Commons Clause，明确禁止拿去卖，只能看思路）。两者的数据模型高度一致：原料（带进价和规格）→ 配方行（原料 + 用量 + 单位）→ 单位换算 → 每杯成本 = 各原料"单价 × 用量"之和；它们都不管销售和损耗，损耗和"理论 vs 实际"差异需要自己设计。行业标准算法有两套：单杯算法（每杯成本 ÷ 售价）和期间算法（期初 + 进货 − 期末）÷ 酒水销售额；美国来源的常见目标值是整体 18–24%。

### Cited Findings

**开源项目**

- **Bar Assistant**：MIT 许可（LICENSE 原文为 MIT，版权 Karlo Mikuš 2022）；最新 release v6.13.1（2026-11-26），最近提交 2026-11-25；PHP（Laravel）后端，Docker 部署，Redis + Meilisearch。可用于闭源收费产品（保留版权声明）。（已打开原文件）— [仓库](https://github.com/karlomikus/bar-assistant)、[LICENSE](https://github.com/karlomikus/bar-assistant/blob/master/LICENSE)、[README](https://raw.githubusercontent.com/karlomikus/bar-assistant/develop/README.md)
- Bar Assistant README 列出的相关功能：每个原料可记多个价格；按原料自动估算每杯成本；可建多个酒吧、各有成员；货架（有没有这个原料）、缺料购物清单。README 原话："The Bar Assistant API is open-sourced software licensed under the MIT license."— [README](https://raw.githubusercontent.com/karlomikus/bar-assistant/develop/README.md)
- Bar Assistant 数据模型（读源码所得）：
  - `Ingredient`（原料）：属于某个 `Bar`；有父子层级（`parentIngredient` / `children`）；有 `prices`（多条进价）；有 `ingredientParts`（"复合原料"，即自制糖浆这类由其它原料组成的原料）；字段含 `strength`（酒精度）等。— [Ingredient.php](https://github.com/karlomikus/bar-assistant/blob/master/app/Models/Ingredient.php)
  - `IngredientPrice`（进价）：`price`（最小货币单位的整数）+ `amount` + `units`（即"多少钱买了多大规格"），挂在 `PriceCategory`（带 `currency`）下；`getPricePerUnit()` = 价格 ÷ 规格数量，可换算单位。— [IngredientPrice.php](https://github.com/karlomikus/bar-assistant/blob/master/app/Models/IngredientPrice.php)、[PriceCategory.php](https://github.com/karlomikus/bar-assistant/blob/master/app/Models/PriceCategory.php)
  - `CocktailIngredient`（配方行）：`amount`、`amount_max`（用量区间）、`units`；可挂替代原料 `substitutes`；`getConvertedPricePerUse()` = 把配方用量换算成进价的单位后 × 每单位价格，取该价格分类里最便宜的一条进价；算出来 ≤0 时补 0.01。— [CocktailIngredient.php](https://github.com/karlomikus/bar-assistant/blob/master/app/Models/CocktailIngredient.php)
  - `Cocktail::calculatePrice(PriceCategory)`：把每条配方行的"每次用量成本"加总；另有 `getABV()`、`getVolume()`、`getAlcoholUnits()`。— [Cocktail.php](https://github.com/karlomikus/bar-assistant/blob/master/app/Models/Cocktail.php)
  - `ComplexIngredient`：复合原料的组成（主原料 + 子原料 + `amount`/`amount_max`）。— [ComplexIngredient.php](https://github.com/karlomikus/bar-assistant/blob/master/app/Models/ComplexIngredient.php)
- Bar Assistant 使用文档里：货架只记录"有没有"，不记录库存数量；文档未涉及销售、损耗跟踪；成员角色分 Bar Owner / Admin / Moderator / General / Guest。（已打开原页）— [Bar Assistant 文档](https://docs.barassistant.app/)
- **Cocktail-Manager（jo-gross）**：许可证是 AGPLv3 外加 "Commons Clause"，原文写明不授予"Sell the Software"的权利，"Sell"包括向第三方收费提供价值主要来自该软件功能的产品或服务（含托管、咨询）。**不能用于闭源收费产品，只能参考思路。** 最新 release v1.22.1（2026-11-19），最近提交 2026-11-25。（已打开原文件）— [LICENSE.md](https://github.com/jo-gross/Cocktail-Manager/blob/main/LICENSE.md)
- Cocktail-Manager README 自述：面向有多名员工的酒吧，多酒吧数据隔离、用户角色、详细配方管理、给调酒师的精简视图、活动/派对用料与成本测算、鸡尾酒"总制作成本"。— [README](https://github.com/jo-gross/Cocktail-Manager/blob/main/README.md)
- Cocktail-Manager 数据模型（Prisma schema）：`Workspace`（一店一空间，所有表都带 `workspaceId`）、`Ingredient`（含 `price`）、`IngredientVolume`（原料的规格/容量）、`Unit` + `UnitConversion`（单位与换算）、`CocktailRecipe`（含售价 `price`）→ `CocktailRecipeStep`（步骤）→ `CocktailRecipeIngredient`（`amount` + `unit` + 原料）、`Garnish`（装饰物，含 `price`）、`Glass`（杯型，含 `volume`）、`CocktailCalculation`（活动测算）、`CalculationIngredientShoppingUnit`（采购单位）。— [schema.prisma](https://github.com/jo-gross/Cocktail-Manager/blob/main/prisma/schema.prisma)
- **grocy**（家用库存/食谱管理）：MIT，最新 release 4.7.1（2026-09-04），最近提交 2026-11-13。本次只核实了许可证和活跃度。— [仓库](https://github.com/grocy/grocy)、[LICENSE](https://github.com/grocy/grocy/blob/master/LICENSE.md)

**pour cost（酒水成本率）标准算法**

- 期间算法：COGS（销货成本）= 期初库存 + 本期进货 − 期末库存；酒水成本率 = COGS ÷ 酒水销售额。例：10,000 ÷ 50,000 = 20%。（已打开原页）— [Backbar 酒水成本指南](https://getbackbar.com/liquor-cost-bars-restaurants)
- 单杯算法：每盎司成本 = 整瓶进价 ÷ 整瓶盎司数；750ml = 25.4 盎司；例：20 美元一瓶 → 约 0.79 美元/盎司，2 盎司一份约 1.58 美元。定价 = 每份成本 ÷ 目标成本率（20% 成本率 = 5 倍加价）。（已打开原页）— [Backbar](https://getbackbar.com/liquor-cost-bars-restaurants)
- 自制原料按出成率算：例 8 个菠萝每个 1 美元榨出 64 盎司 → 0.125 美元/盎司；鲜果出成率有波动，用平均值。装饰物、吸管、杯子等耗材属于直接成本，应计入 COGS。（已打开原页）— [Backbar](https://getbackbar.com/liquor-cost-bars-restaurants)
- 单品公式：酒水成本率 = 酒水成本 ÷ 酒水售价；例：成本 3 美元、卖 12 美元 = 25%。考虑损耗后的定价：售价 = 成本 ×（1 + 损耗率）÷ 目标成本率；例：20% 损耗下实际成本率约 31%，要保持 25% 应卖 14.40 美元。（已打开原页）— [Provi](https://www.provi.com/blog/operations/understanding-bar-and-beverage-costs)
- 另一种表述：Pour Cost = 库存消耗金额 ÷ 销售额，例 15,000 ÷ 40,000 = 37.5%。（搜索摘要；当天打开该页时页面内容已变成产品介绍，没看到这条公式，未能核对）— [Binwise](https://home.binwise.com/blog/calculate-pour-cost)
- Binwise 现页面的做法：用 POS 销售数据推"理论消耗"，与实际盘点的消耗对比出"差异报告"，差异来源列为损耗（shrinkage）、倒多（over-pouring）、发票错误。（已打开原页）— [Binwise](https://home.binwise.com/blog/calculate-pour-cost)

**常见参考值（全部是美国来源，各家口径不一）**

| 品类 | Backbar | Provi | 其它（搜索摘要） |
|---|---|---|---|
| 整体酒水 | 18–24% | 未给统一值，建议分品类算 | — |
| 烈酒 | 18–20% | 14–20% | Toast：高端烈酒 15%；SmallBizTrends：18–24% |
| 鸡尾酒 | 约 20%，高端/复杂的约 30% | — | — |
| 生啤 | 毛利约 80%（即约 20%） | 15–18% | SmallBizTrends：20% 多 |
| 瓶/罐啤 | 毛利约 75%（即约 25%） | 24–28% | Toast：啤酒 24% |
| 葡萄酒 | 整瓶加价 2.5–3 倍，部分 4 倍 | 22–45% | Toast：28%；DoorDash：30–40% |
| 吧台耗材 | — | 4–5% | — |

来源：[Backbar](https://getbackbar.com/liquor-cost-bars-restaurants)、[Provi](https://www.provi.com/blog/operations/understanding-bar-and-beverage-costs)、[Toast](https://pos.toasttab.com/blog/on-the-line/bar-profit-margin)、[SmallBizTrends](https://smallbiztrends.com/2023/06/how-to-price-liquor.html)、[DoorDash](https://merchants.doordash.com/en-us/blog/liquor-cost-percentage)

- Provi 引用一项行业调查称平均差异（variance，含偷盗、破损、洒漏等）约 20%，并建议把差异算进定价。（已打开原页，原调查未追溯）— [Provi](https://www.provi.com/blog/operations/understanding-bar-and-beverage-costs)
- Backbar 定性列出的浪费来源：生啤打酒洒漏、倒多、瓶到杯的损失、赠饮、员工自饮；未给百分比。（已打开原页）— [Backbar](https://getbackbar.com/liquor-cost-bars-restaurants)

### Inferences
- 我们要的数据模型可以直接对照两个项目拼出来：原料（名称、分类、酒精度）→ 进价记录（价格 + 规格数量 + 单位，可多条，按时间/供应商）→ 单位换算表（ml / 瓶 / 盎司 / 个）→ 配方行（原料 + 用量 + 单位）→ 自制原料（复合原料 + 出成率）→ 装饰物/耗材（按个计价）→ 售价。每杯成本 = Σ（每单位进价 × 用量）；每杯毛利 = 售价 − 每杯成本；成本率 = 每杯成本 ÷ 售价。"每瓶"成本毛利就是整瓶售卖时配方只有一行、用量 = 1 瓶的特例。
- 两个开源项目都只算"理论成本"，没有损耗和实际消耗。要做"哪里不对劲"，需要自己加：(a) 配方级的损耗系数（Provi 的"成本 ×（1 + 损耗率）"写法）；(b) 期间算法（期初 + 进货 − 期末）与"销量 × 配方用量"的理论消耗做对比。后者需要盘点功能，属于范围扩大，第一版可以只做理论成本 + 可选损耗系数。
- Bar Assistant 是 MIT，可以直接参考甚至移植它的单位换算和价格计算逻辑；Cocktail-Manager 因 Commons Clause 只能看结构，不要复制代码。
- 参考值全是美国酒吧口径，国内清吧/小酒馆的酒水进价结构、定价习惯不同，不宜直接当"及格线"写进产品文案；更稳妥的做法是展示"本店各品类成本率 + 行业常见区间（标注来源为海外）"。

### Gaps
- 没有找到中国大陆清吧/小酒馆的 pour cost 权威参考值（行业协会或专业媒体）。
- 没有找到专门做"酒吧 pour cost + 库存盘点 + POS 销售对账"的活跃开源项目；商业产品（Binwise、Backbar 等）是闭源的。本次未做 GitHub 全站关键词检索（API 被限流）。
- Bar Assistant 的"价格分类""单位换算"在官方文档里没有专门说明，以上是读源码得到的，未在运行环境验证。
- grocy 的库存/食谱成本功能细节未核实。
- Provi 引用的"平均差异约 20%"的原始调查未找到。

---

## 问题 3：合规——面向商户的 SaaS 调用大模型生成经营分析文字，适用哪些规定，"调 API 的应用方"自己要做什么

### Takeaway
法规原文明确的有三点：(1) 《生成式人工智能服务管理暂行办法》管的是"向境内公众提供"生成服务，通过 API 提供服务的也算提供者；(2) 国家网信办公告明确"通过 API 直接调用已备案模型能力的应用或功能"由地方网信办登记，且上线后要在显著位置公示所用模型名称和备案号/上线编号；(3) 《人工智能生成合成内容标识办法》2025-09-01 起施行，AI 生成的文本要加显式提示。**没有查到官方文件明确回答"只给签约商户看经营小结的 B 端 SaaS 算不算向公众提供、要不要登记/算法备案"**；律所解读倾向于"B 端不当然豁免，纯调 API 也要做登记 + 算法备案"。稳妥做法是上线前直接问属地网信办。

### Cited Findings

**A. 法规/监管部门原文明确写的**

- 《生成式人工智能服务管理暂行办法》（国家网信办等七部门，2023-08-15 施行）第二条：适用于利用生成式人工智能技术向境内公众提供生成文本、图片、音频、视频等内容的服务；未向境内公众提供服务的（仅内部研发、应用）不适用。（已打开网信办原页；工具返回的是条文概述，非逐字原文）— [网信办·暂行办法](https://www.cac.gov.cn/2023-07/13/c_1690898327029107.htm)
- 第二十二条：提供者指利用生成式人工智能技术提供服务的组织、个人，包括通过提供可编程接口等方式提供服务的。（同上）— [网信办·暂行办法](https://www.cac.gov.cn/2023-07/13/c_1690898327029107.htm)
- 提供者的主要义务（同上，条文概述）：第九条——承担网络信息内容生产者责任、涉及个人信息的承担个人信息处理者责任、与使用者签服务协议；第十一条——保护使用者的输入信息和使用记录，不得过度收集、非法留存或向他人提供；第十二条——按《互联网信息服务深度合成管理规定》对图片、视频等生成内容进行标识；第十四条——发现违法内容要停止生成、消除、整改并向主管部门报告；第十五条——建立投诉举报机制。— [网信办·暂行办法](https://www.cac.gov.cn/2023-07/13/c_1690898327029107.htm)
- 第十七条：提供"具有舆论属性或者社会动员能力"的生成式人工智能服务的，应按国家规定开展安全评估，并按《互联网信息服务算法推荐管理规定》履行算法备案和变更、注销手续。（同上）— [网信办·暂行办法](https://www.cac.gov.cn/2023-07/13/c_1690898327029107.htm)
- 国家网信办 2024-04-02 公告原话："已上线的生成式人工智能应用或功能,应在显著位置或产品详情页面公示所使用已备案生成式人工智能服务情况,注明模型名称及备案号。"（已打开原页，逐字）— [网信办公告 2024-04-02](https://www.cac.gov.cn/2024-04/02/c_1713729983803145.htm)
- 国家网信办后续公告（澎湃 2026-01-12 转载，数据截至 2025-12-31）的表述：对通过 API 接口或其他方式直接调用已备案模型能力的生成式人工智能应用或功能，"由地方网信办开展登记"；"已上线的生成式人工智能应用或功能，应在显著位置或产品详情页面公示所使用已备案或登记生成式人工智能服务情况，注明模型名称、备案号或上线编号。"；"提供具有舆论属性或者社会动员能力的生成式人工智能服务的，可通过属地网信部门履行备案或登记程序"。（已打开转载页，引文为转载页所载；未打开网信办原页）— [澎湃新闻 2026-01-12](https://www.thepaper.cn/newsdetail_forward_32368980)
- 规模：截至 2025-12-31 累计 748 款服务完成备案、435 款应用或功能完成登记；截至 2026-06-30 为 988 / 598；截至 2026-08-31 为 1112 / 731。— [澎湃 2026-01-12](https://www.thepaper.cn/newsdetail_forward_32368980)、[光明网 2026-07-10](https://m.gmw.cn/2026-07/10/content_1304528476.htm)（搜索摘要）、[界面新闻（东方财富转载）2026-09-14](https://finance.eastmoney.com/a/202609143873538392.html)
- 《人工智能生成合成内容标识办法》（网信办、工信部、公安部、广电总局，国信办通字〔2025〕2号，2025-03-07 成文，2025-09-01 施行；已打开 gov.cn 原页，工具返回为逐条概述）：
  - 第二条：适用于符合《算法推荐管理规定》《深度合成管理规定》《生成式人工智能服务管理暂行办法》规定情形的网络信息服务提供者。
  - 第四条：文本的显式标识——在文本起始、末尾或中间适当位置添加"文字提示或者通用符号提示"，或在交互场景界面、文字周边添加显著提示；提供下载、复制、导出功能的，要确保文件中含有满足要求的显式标识。
  - 第五条：在生成合成内容的文件元数据中添加隐式标识（生成属性、服务提供者名称或编码、内容编号等）。
  - 第八条：在用户服务协议中写明标识的方法、样式等规范。
  - 第九条：用户申请提供没有显式标识的内容的，可在协议明确用户标识义务和责任后提供，并留存相关日志不少于六个月。
  - 第十二条：办理算法备案、安全评估时要按本办法提供标识相关材料。
  - 第十四条："本办法自2025年9月1日起施行"。
  — [中国政府网·标识办法](https://www.gov.cn/zhengce/zhengceku/202503/content_7014286.htm)、[网信办发布稿](https://www.cac.gov.cn/2025-03/14/c_1743654685899683.htm)
- 配套强制性国家标准《网络安全技术 人工智能生成合成内容标识方法》与办法同日（2025-09-01）施行。— [网信办发布稿](https://www.cac.gov.cn/2025-03/14/c_1743654685899683.htm)

**B. 律所/媒体解读（不是官方口径）**

- 锦天城律师事务所《算法备案、大模型备案与登记：一文厘清 AI 合规核心要点》（张丹、孙建玲，2026-03-09）：算法备案是"普适性基础合规"，大模型备案"管造模型"，大模型登记"管用模型"。仅通过 API 调用第三方已备案大模型的应用方不需要大模型备案，但应完成"算法备案 + 大模型登记"；登记由省级网信办审核，周期约 1–3 个月。文章对"登记"没有注明具体法条依据。（已打开原页）— [锦天城](https://www.allbrightlaw.com/SH/CN/10475/9d795e4543aa51ea.aspx)
- 同一文章对 B 端的说法：向企业（非自然人）用户提供服务"并非当然无需履行大模型登记义务"，要结合服务穿透后的终端用户是否涉及不特定多数个人综合判断；算法备案中服务面向"公众（含机构）"即可能构成公开服务；仅企业内部使用的无需备案或登记。（已打开原页）— [锦天城](https://www.allbrightlaw.com/SH/CN/10475/9d795e4543aa51ea.aspx)
- 广州市一份政府文件把登记范围表述为：面向境内公众、提供具有舆论属性或社会动员能力的服务，且通过 API 接口或其他方式直接调用已备案大模型能力。（搜索摘要，docx 未打开核对）— [广州市工信局附件](https://gxj.gz.gov.cn/attachment/7/7759/7759505/10110285.docx)
- 技术社区文章普遍把"纯调用大模型 API，无需任何合规手续"列为常见误区。（搜索摘要，非权威来源）— [锦天城](https://www.allbrightlaw.com/SH/CN/10475/9d795e4543aa51ea.aspx)

**C. 应用方"自己还要做什么"清单（按来源强弱排序）**

1. 只用已备案的模型，并在产品显著位置或详情页公示模型名称 + 备案号（或上线编号）——网信办公告原文。— [网信办公告 2024-04-02](https://www.cac.gov.cn/2024-04/02/c_1713729983803145.htm)
2. AI 生成的小结加显式提示（如"本内容由 AI 生成"），支持复制/导出时文件里也要带；用户协议写明标识规范——标识办法第四、八条。— [标识办法](https://www.gov.cn/zhengce/zhengceku/202503/content_7014286.htm)
3. 向属地（省级）网信办办理"登记"；是否还要算法备案取决于是否被认定"具有舆论属性或者社会动员能力"——公告明确登记由地方网信办办理，但对 B 端工具是否必须办，官方原文没有直接回答（见 Gaps）。— [澎湃 2026-01-12](https://www.thepaper.cn/newsdetail_forward_32368980)
4. 服务协议、投诉举报入口、输入数据和使用记录保护、违法内容处置——暂行办法第九、十一、十四、十五条。— [网信办·暂行办法](https://www.cac.gov.cn/2023-07/13/c_1690898327029107.htm)

### Inferences
- "每日经营小结"是把商户自己的销售数字改写成大白话，推送对象是签约商户的老板，不面向不特定公众、不涉及新闻资讯或公共讨论，按字面看"舆论属性或社会动员能力"较弱；但律所意见是"B 端不当然豁免"，且登记本身由地方掌握尺度。属于"大概率要做登记或至少要问清楚"的灰区，不是"肯定不用管"。
- 成本最低的合规路径：只调用境内已备案模型的官方 API（不自己微调、不自部署），页面公示模型名 + 备案号，小结加"AI 生成"标识，然后带着产品说明去问属地网信办是否需要登记/算法备案。自己微调或自部署开源模型会把自己从"用模型"变成"造模型"一侧，合规负担更重（依据锦天城的"备案管造模型、登记管用模型"区分，属推断）。
- 标识办法的"隐式标识（文件元数据）"是针对生成内容文件的；小结如果只在页面/小程序里展示而不生成文件，如何落实隐式标识，官方原文没有针对性说明，属待确认事项。
- 商户经营数据发给模型厂商属于向第三方提供数据，应在用户协议/隐私政策里写明，并选不拿 API 数据训练的厂商条款（各厂商数据使用条款本次未核实）。

### Gaps
- **未核实**：国家网信办或任何地方网信办是否公开过"生成式人工智能应用登记"的办事指南、材料清单、适用范围细则。搜索未找到官方指南原文。
- **未核实**：面向商户的 B 端经营分析工具是否属于"向境内公众提供"及是否具有"舆论属性或者社会动员能力"——没有找到监管部门针对这类场景的明确答复或案例。
- 暂行办法和标识办法的条文是通过工具读取官方页面后的概述，除标明引号的短句外不是逐字原文；写进正式文档前建议对照原文。
- 2026 年 9 月之后是否有新的备案/登记公告、是否有新出台的相关法规（例如人工智能立法进展），未核实。
- 未履行登记/备案的实际处罚案例未检索。
- 广州市文件的原文表述未打开核对。

---

## 问题 4：模型可用性和价格——国内主流模型 API 官方价（2026-11）与备案状态；境外模型能否在大陆直接调用

### Takeaway
国内模型当天能从官方页面读到完整价格的有 DeepSeek、通义千问（阿里云百炼）、豆包（火山方舟）、文心（百度千帆）；智谱只读到国际站（Z.ai，美元）价格，Kimi 的价格表没加载出来，腾讯混元旧价格页已声明迁移，三者的大陆现行价**未核实**。Claude、GPT、Gemini 三家官方支持地区页面都不含中国大陆（也不含香港、澳门），大陆企业不能合规直连。

### Cited Findings

**A. 国内模型官方价格（元 / 百万 tokens，2026-11-28 查看）**

- **DeepSeek**（已打开官方定价页）：分"空闲 / 高峰"两档，空闲价是高峰价的一半。高峰 = 北京时间周一至周五（不含法定节假日）9:00–12:00、14:00–18:00，其余（含周末、节假日全天）为空闲。上下文 1M。— [DeepSeek 定价页](https://api-docs.deepseek.com/zh-cn/quick_start/pricing)

  | 模型 | 输入·缓存命中（空闲/高峰） | 输入·缓存未命中（空闲/高峰） | 输出（空闲/高峰） |
  |---|---|---|---|
  | deepseek-flash | 0.02 / 0.04 | 1 / 2 | 4 / 8 |
  | deepseek-v4-pro | 0.15 / 0.30 | 4.5 / 9.0 | 13.5 / 27.0 |

- **通义千问**（阿里云百炼，华北2·北京地域原价；已打开官方页，页面未显示更新时间）：支持 Batch 的模型按实时价 50% 计费；Batch 与缓存折扣不叠加；页面显示原价，活动价以控制台为准。— [百炼模型价格](https://help.aliyun.com/zh/model-studio/model-pricing)

  | 模型 | 输入区间 | 输入 | 输出 | Batch 半价 |
  |---|---|---|---|---|
  | qwen4-max | 0–1M | 10 | 30 | 是 |
  | qwen3.8-max | 0–1M | 12 | 36 | 是 |
  | qwen-max | — | 2.4 | 9.6 | 否 |
  | qwen3.7-plus | 0–256K | 2（限时 8 折） | 8（限时 8 折） | 是 |
  | qwen-plus | 0–128K | 0.8 | 2（非思考）/ 8（思考） | 是 |
  | qwen3.8-flash | 0–1M | 0.8 | 2.7 | 否 |
  | qwen3.7-flash | 0–32K | 0.2 | 0.8 | 是 |
  | qwen-flash | 0–128K | 0.15 | 1.5 | 是 |

- **豆包**（火山方舟，在线推理常规价；已打开官方文档页；旧版价格页导航显示"最近更新时间：2026.11.26"）：批量推理的输入、输出价为在线价的一半。— [火山方舟模型价格](https://docs.volcengine.com/docs/ark/model-pricing)、[旧版页](https://docs.volcengine.com/docs/82379/1544106)

  | 模型 | 输入长度 | 输入 | 缓存命中 | 输出 | 批量（输入/输出） |
  |---|---|---|---|---|---|
  | doubao-seed-2.1-pro | 0–1024K | 6.00 | 1.20 | 30.00 | 3.00 / 15.00 |
  | doubao-seed-2.1-turbo | 0–256K | 3.00 | 0.60 | 15.00 | 1.50 / 7.50 |
  | doubao-seed-2.1-lite | 0–1024K | 0.80 | 0.16 | 2.70 | 0.40 / 1.35 |
  | doubao-seed-2.0-pro | 0–32K | 3.2 | 0.64 | 16.0 | 1.6 / 8.0 |
  | doubao-seed-2.0-lite | 0–32K | 0.6 | 0.12 | 3.6 | 0.3 / 1.8 |
  | doubao-seed-2.0-mini | 0–32K | 0.2 | 0.04 | 2.0 | 0.1 / 1.0 |

- **文心**（百度千帆"模型服务计费"，页面更新时间 2026-11-11；原页单位是元/千 tokens，下表已 ×1000 换成元/百万）：— [千帆计费页](https://cloud.baidu.com/doc/qianfan/s/wmh4sv6ya)

  | 模型 | 条件 | 输入 | 输出 |
  |---|---|---|---|
  | ERNIE-5.5-Flash-Preview | 高峰 8:00–22:00 | 活动价 1（原价 2） | 活动价 4（原价 8） |
  | ERNIE-5.5-Flash-Preview | 空闲 22:00–次日 8:00 | 活动价 0.5（原价 1） | 活动价 2（原价 4） |
  | ERNIE-5.1 | 输入 ≤32k | 4 | 18 |
  | ERNIE-5.1 | 32k–128k | 6 | 22 |

- **智谱**：大陆平台定价页（open.bigmodel.cn/pricing）是动态页面，没读到价格——**大陆人民币价未核实**。国际站 Z.ai 官方文档（美元/百万 tokens，已打开）：GLM-5.3 输入 1.4 / 输出 4.4；GLM-5.3-Flash 0.15 / 0.50；GLM-5 1 / 3.2；GLM-4.7 0.6 / 2.2；GLM-4.5-Air 0.2 / 1.1；GLM-4.7-Flash 和 GLM-4.5-Flash 标为 Free。— [Z.ai 定价](https://docs.z.ai/guides/overview/pricing)、[智谱大陆定价页](https://open.bigmodel.cn/pricing)
- 阿里云百炼上架的智谱 GLM-5，北京地域原价输入 6 元、输出 22 元/百万 tokens。（搜索摘要，未打开原页）— [百炼·GLM-5](https://help.aliyun.com/en/model-studio/glm-5-by-zhipu)
- **Kimi（月之暗面）**：官方定价页打开了，但价格表内容没加载出来——**K3 系列现行价未核实**。页面确认的信息：K3 系列（kimi-k3.1-pro、kimi-k3）上下文 1,048,576 tokens，Batch 按标准价 60% 计费；K2 系列 2026-10-31 起不再向新注册用户开放，计划 2026 年 12 月底下线。— [Kimi 定价页](https://platform.kimi.com/docs/pricing/chat)、[国际站](https://platform.kimi.ai/docs/pricing/chat)
- Kimi K2.6 价格（美元，kimi.com 资源页）：输入缓存命中 0.16、未命中 0.95、输出 4.00 /百万 tokens。（搜索摘要；该系列即将下线）— [Kimi K2.6 定价](https://www.kimi.com/zh-cn/resources/kimi-k2-6-pricing)
- **腾讯混元**：旧计费页（更新时间 2026-06-26）列有 Hunyuan-a13b 输入 0.5 / 输出 2 元/百万 tokens 等，但页面同时声明混元能力正迁往 TokenHub，本平台"将不再新增模型能力"并"停止支持新购模型服务"——**现行可购买模型及价格未核实**。（已打开原页）— [腾讯云混元计费](https://cloud.tencent.com/document/product/1729/97731)

**B. 备案状态（本次都只到搜索摘要级别，未打开网信办公告附件核对）**

- 查询办法：国家网信办定期发布《生成式人工智能服务已备案信息》公告并附清单；已上线应用要公示模型名称和备案号，所以各厂商都有公示页。— [网信办公告 2024-04-02](https://www.cac.gov.cn/2024-04/02/c_1713729983803145.htm)
- 文心一言：备案号 Beijing-WenXinYiYan-20230821；智谱清言（ChatGLM）：Beijing-ChatGLM-20230821；字节"云雀大模型"也在 2024-04 公告的首批清单里。（搜索摘要）— [网信办公告 2024-04-02](https://www.cac.gov.cn/2024-04/02/c_1713729983803145.htm)
- Kimi：Moonshot（Kimi 大模型）生成式人工智能服务备案编号 Beijing-MoonShot-20231016。（搜索摘要，来源为 Kimi 官方公示页）— [Kimi 算法及模型备案公示](https://www.kimi.com/user/agreement/zh/algorithm-and-model)
- 阿里云百炼有专门页面公示平台上各模型的算法备案号与大模型备案号；其中 DeepSeek 大语言模型算法备案号"网信算备110108970550101240011号"，千问算法备案号"网信算备330110507206401230035号"。注意这两个是**算法备案号**，不是生成式服务（大模型）备案号。（搜索摘要）— [百炼·模型备案信息公示](https://help.aliyun.com/zh/model-studio/model-filing-information-publicity)
- DeepSeek、通义千问、豆包（现用名）、混元的**生成式人工智能服务备案号：未核实**。

**C. 境外模型官方支持地区（2026-11-28 已打开各家官方页面）**

- **Anthropic（Claude API）**：支持地区列表里没有中国大陆、香港、澳门；有台湾、日本、韩国、新加坡等。— [Anthropic Supported regions](https://platform.claude.com/docs/en/api/supported-regions)
- **OpenAI API**：支持国家/地区列表里没有中国大陆、香港、澳门；有台湾。页面原话："Accessing or offering access to our services outside of the countries and territories listed below may result in your account being blocked or suspended." — [OpenAI Supported countries](https://developers.openai.com/api/docs/supported-countries)
- **Google Gemini API**：可用地区列表里没有中国大陆、香港、澳门；页面建议不在列表内的用户看 Google Cloud 上的企业平台。— [Gemini API Available regions](https://aistudio.google.com/docs/available-regions)

### Inferences
- 对"服务器在大陆、服务大陆商户"的产品，Claude / GPT / Gemini 直连有两层问题：(1) 厂商自己不支持该地区，账号有被封风险（OpenAI 页面原话）；(2) 它们不在网信办已备案清单里，满足不了"公示所用已备案模型名称及备案号"的要求（后一点是根据公告要求做的推断）。结论：只能选国内已备案模型。
- 选型上优先"官方直连 + 价格页清晰 + 有夜间/批量折扣"的：DeepSeek（非工作时段半价，关店后的凌晨正好是空闲档）、通义千问（Batch 半价）、豆包（批量推理半价）、文心 ERNIE-5.5-Flash（22:00–8:00 空闲价）。
- 上线前要到所选厂商的公示页抄下准确的"模型名称 + 备案号"放进产品页面。

### Gaps
- 智谱大陆平台（bigmodel.cn）人民币价、Kimi K3 系列价格、腾讯混元（TokenHub）现行价格：未核实。
- DeepSeek、通义千问、豆包、混元的生成式人工智能服务备案号：未核实（需打开网信办最新公告附件或厂商公示页）。
- 各家新模型版本（如 deepseek-v4-pro、qwen4-max、doubao-seed-2.1）是否每个版本都在备案范围内，未核实。
- 境外模型通过在华合作方的合规通道（如由国内运营方运营的云服务）是否可用、是否备案：未核实。
- 各厂商 API 数据是否用于训练、数据留存期限等条款：未核实。
- 百炼价格页没有显示更新时间；DeepSeek 页也未取到更新时间。

---

## 问题 5：成本估算——1000 家店每天 1 份小结，一个月多少钱

### Takeaway
按保守口径（每次输入 4,500 tokens、输出 1,200 tokens，每月 3 万次调用），1000 家店一个月的模型费用：便宜档约 50–300 元，中档约 200–1,200 元，最贵的旗舰档约 1,900–2,900 元——摊到每店每月 0.05–3 元，相对订阅收入可以忽略。模型成本不是这个功能的约束，质量和稳定性才是。

### Cited Findings
以下单价全部取自问题 4 的官方页面（2026-11-28 查看），计算是本笔记自己做的。

**假设（本笔记的假设，非官方数据）**
- 调用次数：1000 店 × 30 天 = 30,000 次/月。
- 字数 → tokens：输入"约 3000 字结构化数据 + 提示词"按 4,500 tokens 计；输出"约 800 字"按 1,200 tokens 计。（各家分词器的汉字/token 比例本次未核实，这里按约 1.3–1.5 tokens/字 的保守口径取整；结构化数据里的数字、符号、字段名会比纯中文更费 tokens。）
- 月用量：输入 30,000 × 4,500 = 1.35 亿 tokens = 135 百万；输出 30,000 × 1,200 = 3,600 万 tokens = 36 百万。
- 公式：月费 = 135 × 输入单价 + 36 × 输出单价（单价单位：元/百万 tokens）。不计缓存命中折扣、免费额度；不开思考模式。

**计算结果**

| 模型 | 所用单价（输入/输出） | 计算 | 月费（1000 店） | 每店每月 |
|---|---|---|---|---|
| DeepSeek deepseek-flash（空闲时段） | 1 / 4 | 135×1 + 36×4 | **279 元** | 0.28 元 |
| DeepSeek deepseek-flash（高峰时段） | 2 / 8 | 135×2 + 36×8 | 558 元 | 0.56 元 |
| DeepSeek deepseek-v4-pro（空闲） | 4.5 / 13.5 | 135×4.5 + 36×13.5 | 1,093.5 元 | 1.09 元 |
| DeepSeek deepseek-v4-pro（高峰） | 9 / 27 | 135×9 + 36×27 | 2,187 元 | 2.19 元 |
| 通义 qwen3.7-flash（0–32K） | 0.2 / 0.8 | 135×0.2 + 36×0.8 | **55.8 元**（Batch 半价 27.9） | 0.06 元 |
| 通义 qwen-flash | 0.15 / 1.5 | 135×0.15 + 36×1.5 | 74.25 元（Batch 37.1） | 0.07 元 |
| 通义 qwen-plus（非思考） | 0.8 / 2 | 135×0.8 + 36×2 | 180 元（Batch 90） | 0.18 元 |
| 通义 qwen3.8-flash | 0.8 / 2.7 | 135×0.8 + 36×2.7 | 205.2 元 | 0.21 元 |
| 通义 qwen3.7-plus（原价） | 2 / 8 | 135×2 + 36×8 | 558 元（Batch 279） | 0.56 元 |
| 通义 qwen4-max | 10 / 30 | 135×10 + 36×30 | 2,430 元（Batch 1,215） | 2.43 元 |
| 通义 qwen3.8-max | 12 / 36 | 135×12 + 36×36 | 2,916 元（Batch 1,458） | 2.92 元 |
| 豆包 doubao-seed-2.0-mini | 0.2 / 2.0 | 135×0.2 + 36×2 | 99 元（批量 49.5） | 0.10 元 |
| 豆包 doubao-seed-2.1-lite | 0.8 / 2.7 | 135×0.8 + 36×2.7 | 205.2 元（批量 102.6） | 0.21 元 |
| 豆包 doubao-seed-2.0-lite | 0.6 / 3.6 | 135×0.6 + 36×3.6 | 210.6 元（批量 105.3） | 0.21 元 |
| 豆包 doubao-seed-2.1-turbo | 3 / 15 | 135×3 + 36×15 | 945 元（批量 472.5） | 0.95 元 |
| 豆包 doubao-seed-2.1-pro | 6 / 30 | 135×6 + 36×30 | 1,890 元（批量 945） | 1.89 元 |
| 文心 ERNIE-5.5-Flash-Preview（空闲 22:00–8:00，活动价） | 0.5 / 2 | 135×0.5 + 36×2 | 139.5 元（原价 279） | 0.14 元 |
| 文心 ERNIE-5.5-Flash-Preview（高峰，活动价） | 1 / 4 | 135×1 + 36×4 | 279 元（原价 558） | 0.28 元 |
| 文心 ERNIE-5.1（≤32k） | 4 / 18 | 135×4 + 36×18 | 1,188 元 | 1.19 元 |
| 智谱 GLM-5.3-Flash（国际站，美元） | $0.15 / $0.50 | 135×0.15 + 36×0.5 | 38.25 美元（大陆价未核实） | — |
| 智谱 GLM-5.3（国际站，美元） | $1.4 / $4.4 | 135×1.4 + 36×4.4 | 347.4 美元（大陆价未核实） | — |
| 智谱 GLM-5（阿里云百炼渠道，搜索摘要价） | 6 / 22 | 135×6 + 36×22 | 1,602 元 | 1.60 元 |
| 腾讯 Hunyuan-a13b（旧价格页，已声明迁移） | 0.5 / 2 | 135×0.5 + 36×2 | 139.5 元（现行价未核实） | 0.14 元 |
| Kimi K3 系列 | 未核实 | — | 未核实 | — |

单价来源：[DeepSeek](https://api-docs.deepseek.com/zh-cn/quick_start/pricing)、[百炼](https://help.aliyun.com/zh/model-studio/model-pricing)、[火山方舟](https://docs.volcengine.com/docs/ark/model-pricing)、[千帆](https://cloud.baidu.com/doc/qianfan/s/wmh4sv6ya)、[Z.ai](https://docs.z.ai/guides/overview/pricing)、[百炼·GLM-5](https://help.aliyun.com/en/model-studio/glm-5-by-zhipu)、[腾讯混元](https://cloud.tencent.com/document/product/1729/97731)

- 夜间/批量折扣的官方依据：DeepSeek 空闲时段半价 — [DeepSeek](https://api-docs.deepseek.com/zh-cn/quick_start/pricing)；百炼 Batch 按实时价 50% — [百炼](https://help.aliyun.com/zh/model-studio/model-pricing)；豆包批量推理价 — [火山方舟](https://docs.volcengine.com/docs/ark/model-pricing)；文心 ERNIE-5.5-Flash 空闲时段价 — [千帆](https://cloud.baidu.com/doc/qianfan/s/wmh4sv6ya)；Kimi K3 Batch 60% — [Kimi](https://platform.kimi.ai/docs/pricing/chat)

### Inferences
- 即使 tokens 估算偏差 2–3 倍、或者开启思考模式让输出翻几倍，最贵档也就每店每月个位数到十几元，不构成商业模式约束。可以放心按"质量优先"选中高档模型，而不是为省钱选最便宜的。
- "关店后生成"天然落在凌晨，正好吃到 DeepSeek 空闲价和文心空闲价；小结不要求秒回，也适合 Batch/批量接口（半价），但批量接口是异步的，开发稍复杂，按这个量级省下的钱很少，第一版用普通实时接口即可。
- 真正会放大费用的是：思考/推理模式（推理过程按输出计费，qwen-plus 思考模式输出价是非思考的 4 倍）、失败重试、以及以后加"老板追问"对话功能。建议第一版关闭思考模式或设上限。

### Gaps
- 各模型"一个汉字约等于多少 tokens"的官方说明本次未核实，4,500 / 1,200 是保守假设；实际接入后用一周真实数据的用量统计重算即可。
- 思考模式下推理 tokens 的计费细则（各家是否单独计价）未逐家核实。
- 活动价、限时折扣、新用户免费额度的有效期未核实，表中除注明外均按原价。
- 智谱大陆价、Kimi K3 价、混元现行价未核实，对应行不能直接用于预算。

---

## 问题 6：自部署开源模型（Qwen、DeepSeek 开源权重）对这个体量是否划算

### Takeaway
不划算。这个功能一个月的 API 费用只有几十到几百元，而一台常开的 GPU 云主机按公开示例价就是每月几百美元起，还要自己运维；找到的两篇成本分析也都认为和低价开放模型 API 比，单卡自部署几乎不可能靠成本取胜。另外自部署会把自己从"用模型"变成"提供模型服务"的一侧，合规负担更重。

### Cited Findings
- 一篇 2026 年的盈亏平衡分析以 0.50 美元/小时的中端 GPU VPS 为例：一个月 730 小时 = 365 美元；对比前沿闭源模型 API，要每月生成约 2,430 万输出 tokens 才打平；而与同规模的托管开放权重模型 API 相比，单卡"几乎不可能"打平。（搜索摘要；该文价格是示例，作者为主机商）— [SSD Nodes](https://www.ssdnodes.com/learn/lang/zh-hans/gpu-vps-vs-api-tokens-break-even)
- 另一篇分析认为：对个人开发者，自托管现在在成本上不划算；与预算型开放权重 API（约 0.14–0.50 美元/百万 tokens）相比几乎从不单靠成本取胜；关键变量是利用率；自托管的价值在隐私、延迟、微调控制等非成本因素。（搜索摘要；作者为主机商）— [Cloudzy](https://cloudzy.com/cn/blog/self-hosting-open-weight-llm-gpu-vps-cost/)
- 一篇实测称在 2 张消费级显卡上跑 Qwen3.6-27B，vLLM 在高并发下吞吐是 llama.cpp 的 3–4 倍。（搜索摘要；单篇个人实测）— [dev.to 实测](https://dev.to/defilan/we-ran-qwen36-27b-on-800-of-consumer-gpus-day-one-llamacpp-vs-vllm-mg1)
- 本场景的月用量（问题 5 的假设）：输出 3,600 万 tokens/月，API 便宜档月费 55.8–279 元。— 单价来源 [百炼](https://help.aliyun.com/zh/model-studio/model-pricing)、[DeepSeek](https://api-docs.deepseek.com/zh-cn/quick_start/pricing)
- 律所解读：自研、训练或二次开发大模型并向境内公众提供服务的走"大模型备案"（管"造模型"）；直接调用第三方已备案模型的走"登记"（管"用模型"）。— [锦天城](https://www.allbrightlaw.com/SH/CN/10475/9d795e4543aa51ea.aspx)

### Inferences
- 量级对比：常开一台 GPU 按示例价约 365 美元/月（按 1 美元≈7 元粗算约 2,500 元，汇率未核实），是 API 便宜档（约 56–279 元/月）的 9–45 倍；而且这台机器每天只在关店后忙几十分钟，其余时间空转。
- 即便只在夜里按小时租 GPU，也要自己处理模型下载、推理服务、排队、失败重试、版本升级；对"不会写代码的创始人 + AI 助手"是持续的运维负担，省不下钱还增加故障点。
- 合规上，自部署开源权重对外提供服务，更可能被归到需要自己做备案的一侧，而不是简单的"调用已备案模型 + 登记"（基于锦天城的分类所做的推断，官方未就"自部署开源模型"给出明确说法）。
- 结论：1000 店、每天一次这种体量，只有在"数据绝对不能出自己服务器"成为硬要求时才考虑自部署，否则用官方 API。

### Gaps
- 国内 GPU 云主机（阿里云、腾讯云、AutoDL 等）当前租用单价未查到，无法给出人民币的精确对比。
- 当前 Qwen / DeepSeek 开源权重的具体版本、许可证、所需显存，以及在指定显卡上的实测吞吐，未核实。
- 自部署开源模型对外提供服务到底走备案还是登记，未找到官方明确口径；观韬律所有一篇相关文章（[观韬视点](https://www.guantao.com/page4032)）出现在搜索结果中但未打开阅读。
- 两篇成本分析的作者都是卖主机的，存在立场，但结论反而是"不划算"，可信度尚可；未找到中立机构的测算。

---

## 问题 7："结构化经营数据 → 大白话小结"怎么实现：要不要框架；框架许可证；同类产品做法

### Takeaway
这个场景是"每晚一次、把算好的数字塞进提示词、拿回一段文字"，直接调用模型 API 就够，不需要 LangChain、LlamaIndex、Dify 这类框架或平台。许可证上 LangChain / LlamaIndex（MIT）和 Vercel AI SDK（Apache-2.0）都能用于闭源收费；**Dify 的许可证明文禁止未经书面授权用其源码运营多租户环境，不适合直接嵌进多租户 SaaS**。美团"智能掌柜"公开了功能和规模，但没公开实现细节。

### Cited Findings

**框架/平台许可证与活跃度（2026-11-28 查看，已打开各 LICENSE 文件）**

| 项目 | 许可证 | 能否用于闭源收费多租户 SaaS | 活跃度 | 来源 |
|---|---|---|---|---|
| LangChain | MIT | 可以 | 最新发布 langchain-core 1.8.5（2026-11-25）；最近提交 2026-11-28 | [LICENSE](https://github.com/langchain-ai/langchain/blob/master/LICENSE) |
| LlamaIndex | MIT | 可以 | 最新 release v0.14.26（2026-11-13）；最近提交 2026-11-26 | [LICENSE](https://github.com/run-llama/llama_index/blob/main/LICENSE) |
| Vercel AI SDK | Apache-2.0 | 可以 | 最近发布与提交均在 2026-11-27/28 | [LICENSE](https://github.com/vercel/ai/blob/main/LICENSE) |
| Dify | 改版 Apache 2.0 + 附加条件 | **受限**（见下） | 最新 release v1.20.0（2026-11-18）；最近提交 2026-11-29（UTC） | [LICENSE](https://github.com/langgenius/dify/blob/main/LICENSE) |

- Dify LICENSE 附加条件原文要点：允许商业使用，包括作为其它应用的后端服务；但 "Unless explicitly authorized by Dify in writing, you may not use the Dify source code to operate a multi-tenant environment."，并定义"一个租户对应一个 workspace"；使用 Dify 前端时不得移除或修改控制台或应用中的 LOGO 和版权信息（不涉及前端的用法不受此限）；其余按 Apache 2.0。（已打开原文件）— [Dify LICENSE](https://github.com/langgenius/dify/blob/main/LICENSE)

**同类产品公开信息**

- 美团"智能掌柜"：2026-03-26 面向连锁餐饮发布"智能掌柜·品牌顾问"；其中报表功能的描述是"总部定好数据指标，就可一键生成所有门店经营报表"，已有 30 多家连锁品牌使用，累计生成超 16 万份报表，省掉约 65% 的人工工作量。单店版于 2025 年 10 月推出，报道时约 70.8 万商家使用，累计解决 660 万个经营困惑。文章未说明底层用哪个模型、是否对话式、是否主动推送。（已打开原页）— [新华网 2026-03-27](https://www.news.cn/tech/20260327/ff315e3e1e4d4e97a20f87db6f04e342/c.html)
- 后续报道称智能掌柜已覆盖约 130 万餐饮商家、累计解决约 860 万个问题，依托美团自研 LongCat 大模型和 CatPaw AI 经营工作台；外卖侧"袋鼠管家"包含"经营诊断"等方向。（搜索摘要，未打开原页）— [新华网 2026-09-09](https://www.news.cn/tech/20260909/79161147f2414bc79664a28d32802f8e/c.html)

### Inferences
- 推荐实现方式（无需框架）：定时任务在每店关店后跑 → 用普通数据库查询把当天数字算好（营业额、毛利、销量排行、与上周同日/近 7 天均值的对比、异常项）→ 组装成一段结构化数据 + 固定提示词 → 调一次模型 API → 存结果 → 推送给老板。所有数字和"哪里不对劲"的判断由程序算，模型只负责把结论写成大白话，这样能把"模型编数字"的风险压到最低（这是通行的工程做法，属本笔记的判断，未引用具体来源）。
- LangChain / LlamaIndex 解决的是多步链路、检索、Agent 编排，这里一步调用用不上；引入只会增加依赖和升级成本。若后端是 TypeScript，Vercel AI SDK 可以作为"换模型厂商时少改代码"的薄封装，属可选项。
- Dify 的多租户禁令 + 保留 LOGO 条款，使它不适合作为多租户 SaaS 的内嵌组件；若只是创始人自己在内部用它调试提示词（单一 workspace、不对外提供），风险较低，但仍应以 LICENSE 原文为准。
- 美团的公开信息说明"AI 出报表/经营诊断"已是大平台标配，但它依托的是平台侧数据（评价、搜索趋势、客流）；独立收银 SaaS 的差异点在于有进价和配方，可以讲"每杯赚多少、哪款酒毛利低"，这是平台工具没有的数据。

### Gaps
- 未找到美团、收钱吧、二维火等收银产品"AI 经营日报/小结"的技术实现细节（提示词结构、是否先由规则算异常再交给模型、是否每日主动推送）。收钱吧、二维火是否有同类功能本次未检索到。
- 国内各模型 API 是否都兼容 OpenAI 接口格式、是否支持 JSON 结构化输出，本次未逐家核实。
- "先算后写"的做法没有找到可引用的权威来源，属工程经验判断。
- 生成结果的质量评估方法（如何自动检查小结里的数字与输入一致）未调研。
