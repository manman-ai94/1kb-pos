# 不换工具，先立规范再出第二轮界面稿

界面稿继续用现在的办法做就对：让 AI 助手直接写网页形式的稿子，你在真手机、真平板上看，提意见再改；不需要改用 Figma 这类设计工具，也用不上 v0、Lovable 这类"一句话生成应用"的工具。公开的失败案例里，抱怨最多的不是"工具不对"，而是"AI 不按规范来"，所以第二轮动笔前要先补三样：一份 AI 每次开工都读的规范文件，一道防止"一眼看出是 AI 做的"的检查，一个在手机上顺手的看稿办法。组件库（别人写好的按钮、弹层、键盘这类界面零件）方面，客人端小程序用 Wot UI 第 2 版，店员端和老板端网页用 Vant 4，后台跟着芋道模板走，三者的许可证都允许做闭源收费产品；**之前那份开源方案报告并列推荐过的 uview-plus 要撤掉**，它的作者已在更新日志里宣布改为付费授权。苹果的东西有一条清楚的线：San Francisco 字体、SF Symbols 图标、苹果官方的 Figma 和 Sketch 设计套件，许可的前提都是软件只在苹果系统上运行，小程序和网页不在范围内；能学的是它的原则和公开的数字，比如正文 17、可点区域 44×44、文字与背景的对比度 4.5:1、内外圆角同心。"简约、高级感、眼睛舒服"在本报告里拆成了 36 条能照着执行的规则，其中有研究支持的只有四件事（字要够大、浅色底读得更准、留白显档次、好看的东西让人觉得更好用），"不用纯黑纯白""深色更护眼"是行业惯例，不是研究结论。小程序是最硬的约束：网页上的动效库一个都搬不进去，页面切换只能从右往左，酒水图跨页"飞"进详情、大面积的毛玻璃（半透明、透出后面模糊内容的效果）要么做不了要么代价很大，所以客人端的稿子只能用小程序做得出来的效果。以上组合全部来自官方文档和许可证条文，**没有一项做过真机验证**，开工前要先做四个小试验。

*数据口径：文中的版本号、发版日期、价格、star 数（GitHub 上的收藏数）都是 2026-11-29 查看的快照；组件库的 star 数这次是从 GitHub 的镜像接口读的，和之前报告里的数字可能差十几个。标了"推断"的是调研时的判断，标了"未核实"的是没查到一手来源，标了"仅搜索摘要"的是只看到搜索结果里的转述、没有核对原文。对许可证的说法是对条文的通行理解，不是法律意见。*

## 界面稿继续让 AI 写网页，要补的是规范、检查和看稿办法

先回答"现在做 UI 的工具哪个好"。2026 年的工具分四类，放到我们的情况里是这样：

| 这类工具 | 代表 | 它擅长什么 | 放到我们这里 |
| --- | --- | --- | --- |
| 画布式设计工具 | Figma、Sketch、Penpot，国内的即时设计、MasterGo、Pixso | 设计师在画布上一笔一笔画稿 | 不当主线。你不画图，它的长处用不上；以后请了设计师，或何吉团队想要标注稿时再接 |
| 一句话生成整个应用 | v0、Lovable、Bolt | 直接生成能跑的网站 | 不合适。出的代码和我们已定的技术对不上，也都不出小程序 |
| 生成界面稿和规范 | Claude Design、Google Stitch、Figma Make | 一次出几个视觉方向，顺带出一份规范 | 可以当辅助，用来快速比方向 |
| AI 编程助手直接写网页稿 | Claude Code、Cursor | 写出真的网页，手机上能直接打开 | 主线，也就是现在的做法 |

**画布式设计工具都在往"和 AI 助手打通"走，但它们仍然是给会画图的人用的。** Figma、Sketch、Penpot、MasterGo、Framer 现在都有 MCP 服务，也就是让 AI 助手能读、甚至能改设计稿的接口。Figma 功能最全：免费版草稿不限，团队里能协作编辑的文件最多 3 个；专业版完整席位每月 16 美元 ([Figma 定价](https://www.figma.com/pricing/); [Figma 免费版说明](https://help.figma.com/hc/en-us/articles/13838684089751-Starter-plan-overview))。它有一个对我们有用的官方功能叫 Code to canvas，能把 AI 写好的网页抓进 Figma，变成可以编辑的图层，免费版也在适用范围内 ([Figma 开发者文档](https://developers.figma.com/docs/figma-mcp-server/code-to-canvas/))。这说明"先有网页稿，需要时再导进设计工具"这条路是通的。抓进去的是平铺的图层，不和组件库关联，所以适合看和标注，不适合当长期维护的源文件（后半句是推断）。Figma 在中国大陆能不能稳定打开，没有找到官方说明，只有 2021 年官方论坛里中国用户反映卡顿的旧帖，现状未核实 ([Figma 论坛](https://forum.figma.com/archive-21/slow-connection-in-china-and-operation-delays-13364))。国内三家（即时设计、MasterGo、Pixso）访问没有问题，但它们的官方价格这次没抓到数字，能不能直接导入网页稿也没查到，都算未核实。其余几个可以略过：Penpot 是其中唯一开源的，但同样是画布 ([Penpot](https://github.com/penpot/penpot))；Sketch 只能在 Mac 上编辑、没有免费版 ([Sketch 定价](https://www.sketch.com/pricing/))；Framer 的定价页通篇讲的是做网站 ([Framer 定价](https://www.framer.com/pricing))；Motiff 妙多与 Figma 和解后已经停掉了界面编辑器 ([Figma 投资者关系](https://investor.figma.com/news-events/news/news-details/2025/Figma-and-Motiff-Reach-Global-Settlement-in-Intellectual-Property-Protection-Lawsuits/default.aspx); [Motiff 博客](https://api.motiff.com/blog/a-shift))。

**"一句话生成整个应用"的工具不贵，问题是出的东西和我们的技术对不上。** v0 的 Plus 档每月 30 美元，Lovable 和 Bolt 的 Pro 档每月 25 美元 ([v0 定价](https://v0.app/pricing); [Lovable 定价](https://lovable.dev/pricing); [Bolt 定价](https://bolt.new/pricing))。它们支持哪些写法，三家的官方定价页都没写，下面的说法来自第三方对比文章，而且只看了搜索摘要：v0 和 Lovable 出的是 React（写网页的一种主流写法），Bolt 是三者里唯一明确支持 Vue 的（Vue 是另一种主流写法，也是我们已定的那种）([DEV Community 对比](https://dev.to/bean_bean/v0dev-vs-boltnew-vs-lovable-the-complete-generative-ui-comparison-2026-klg))。没有查到任何一款海外工具能直接生成合格的微信小程序界面代码。国内几款"对话生成小程序"的产品（百度秒哒、阿里云万小智等）只在盘点文章里见到，质量未核实 ([tixiaolu.com](https://www.tixiaolu.com/posts/ai-wechat-miniapp-development-2026/))。

**生成稿子和规范的三款里，Claude Design 离你的工作方式最近，适合当辅助。** 它是 Anthropic 在 2026-04-17 发布的研究预览版，Claude 的付费订阅可用；开工前先读代码和设计文件建一套规范，之后自动沿用，能导出成独立的网页文件，也能打包交给 Claude Code ([Anthropic](https://www.anthropic.com/news/claude-design-anthropic-labs))。公开的抱怨有两条：PCWorld 的作者说试用半小时就用完了一周的额度 ([PCWorld](https://www.pcworld.com/article/3117811/i-tried-claude-design-for-half-an-hour-im-already-locked-out-for-a-week.html))；一篇评测说多位设计师遇到"规范漂移"，字体、按钮颜色、间距前后不一致 ([eesel.ai](https://www.eesel.ai/blog/claude-design-review-2026))。媒体报道过它后来的一次大更新，但两篇原文都打不开，内容和日期只有搜索摘要，未核实 ([Fast Company](https://www.fastcompany.com/91561193/anthropics-updated-claude-design-gives-vibe-coders-more-control))。它的分享限于组织内部，而 Anthropic 的支持地区里没有中国大陆 ([Anthropic 支持地区](https://www.anthropic.com/supported-countries))，所以你能用，何吉团队打不开它的链接。Google Stitch 在 2026 年 3 月大改版，4 月把它用的规范文件格式开源了 ([Google 博客](https://blog.google/innovation-and-ai/models-and-research/google-labs/stitch-design-md/))；改版后官方论坛有用户反映设计的稳定性下降 ([Google AI 论坛](https://discuss.ai.google.dev/t/regarding-the-issue-of-degraded-design-quality-after-the-stitch-version-update/137777))，免费额度没有官方数字。Figma Make 在 Figma 自家论坛上被反映结果不稳定，常常忽略提示里写的比例和结构 ([Figma 论坛](https://forum.figma.com/share-your-feedback-26/figma-make-feedback-observations-42757))。

**所以结论是不换工具。** 理由有三条（推断）：你不画图，画布工具的长处用不上；网页稿离最终的 Vue 页面最近；公开的失败案例几乎都指向"没有规范"，不是"工具不对"。业内已经有团队这么做：Knak 的工程总监说，设计师直接用 Claude Code 在正式代码里做原型，取代了原来从 Figma 交接的流程，前提是开发先花了约六周整理代码 ([Knak](https://knak.com/blog/claude-code-streamlining-at-knak/))；Plotly 说它的产品设计师用 Cursor 和 Claude Code，几小时就能出可用原型 ([Plotly](https://plotly.com/blog/plotly-designers-build-beyond-figma-mockups-ai/))。反方意见也有：有实践者说只靠提示词会把设计拉向平庸，有的颜色对比度还不达标 ([UX Collective](https://newsletter.uxdesign.cc/p/why-i-skipped-figma-and-prototyped))；尼尔森诺曼集团（NN/g，做可用性研究的老牌机构）2025 年 5 月的评估是，当时没有任何生成式 AI 工具能有效支持设计规范 ([NN/g](https://www.nngroup.com/articles/ai-design-tools-update-2/))。需要交代的是，没有找到"不会写代码、也不是设计师的创始人加 AI 助手"这一组合的独立调查，上面的证据都是个案和厂商文章。

**"一眼看出是 AI 做的"有官方解释，也有现成的解法。** Anthropic 的说法是，模型会滑向训练数据里最常见、最安全的设计选择；它点名的套路有：什么都用 Inter 或系统默认字体、白底配紫色渐变、可预测的布局 ([Claude 博客](https://claude.com/blog/improving-frontend-design-through-skills))。社区把这类检查做成了工具：Impeccable 是给编程助手用的技能包（技能包就是一份教 AI 怎么干某类活的说明），自带 62 条规则的"套路检测器"，许可证是 Apache-2.0，只在开发时用，不会打包进产品 ([Impeccable](https://github.com/pbakaus/impeccable))。**这里有一处笔记之间的矛盾要你知道**：Anthropic 给的通用解药是"避开系统字体、要大胆"，而苹果的风格恰恰靠系统字体和克制。没有来源直接讨论过这个矛盾，本报告的处理是（推断）：听苹果的，但把"克制"写成明确的规定，比如只许一种点缀色、点缀只能出现在哪几个位置、圆角和阴影只有固定几档，让 AI 没有自由发挥的余地。

**规范文件是这次最该补的一样东西。** 它是一份写清楚颜色、字号、间距、圆角、动效时长，以及"该做什么、不该做什么"的文件，AI 每次开工都先读它。现成的格式有 Google 开源的 DESIGN.md：上半部分是机器能读的数值，下半部分是给人和 AI 看的说明，还自带检查工具，能自动查出对比度（文字和背景的明暗差距）不到 4.5:1 的颜色搭配和没被用到的数值；许可证 Apache-2.0，目前标着 alpha（早期版本），官方说格式还会变 ([DESIGN.md](https://github.com/google-labs-code/design.md))。稳妥的用法是把它当成"我们自己的规范文件"来维护，不依赖它的工具也能用（推断）。小团队做到四样就够（推断，没有找到"该做多细"的量化研究）：一套数值，含浅色、深色两套颜色；十来个核心零件的规定，比如按钮、输入框、列表行、卡片、底部栏、弹层、数字键盘；一份"该做、不该做"清单，把你说过的喜好和否决过的东西都记进去；每次改稿后跑一遍检查。

**看稿要在真手机、真平板上看，而且你和何吉团队得走两条不同的渠道。** 对你最省事的办法是 AI 把稿子发布成一个链接，你在 iPhone、iPad 上打开，看到问题就截图、用系统自带的标记功能圈出来发回给 AI；不用装任何东西，缺点是意见散在聊天里，要 AI 自己整理成清单（推断）。现在用的在线画布，从这次的工作环境看，AI 能把网页发布成 claude.ai 上的私有链接，也有读取页面评论的工具；这是从工具环境里观察到的，不是公开来源，你在手机上能不能顺手地留评论还没试过，值得直接试一次。专门的批注工具大多是给电脑浏览器做的：Vercel（一家海外网页托管平台）自带的评论功能要求每个评论的人都有 Vercel 账号，手机上能否留评论官方文档没有说 ([Vercel 文档](https://vercel.com/docs/comments))；给 AI 助手用的批注工具 Agentation 只支持电脑浏览器 ([Agentation](https://github.com/benjitaylor/agentation))。两地的问题更硬：Vercel 官方承认它的默认域名在中国大陆可能被拦截或限速 ([Vercel 说明](https://vercel.com/kb/guide/accessing-vercel-hosted-sites-from-mainland-china))，claude.ai 所属的 Anthropic 也不支持中国大陆。所以给何吉团队看稿，稳妥做法是直接发打包好的网页文件（不联网也能打开），或放到国内能访问的地址；稿子里不要引用海外的字体和统计脚本，页面打不开常常是因为这些第三方资源被拦，而不是托管平台本身 ([chinaready](https://chinaready.pages.dev/insights/netlify-and-china-what-works))。

**定稿后交给何吉团队的，是网页稿本身加规范文件。** 把定稿的网页稿、规范文件、每个页面的状态清单（空的时候、加载中、出错时各长什么样）一起打包，由他们按已定的技术重新实现；开发可以直接在浏览器里量尺寸、看颜色、点交互，不依赖任何需要翻墙的工具。要讲清楚一句话：这是样子，不是代码，网页稿的代码不能直接搬进小程序（推断）。如果他们习惯在设计工具里看标注稿，可以再把稿子抓进 Figma，前提是他们能稳定访问；国产设计工具能否直接导入网页稿，未核实。

## 组件库：小程序用 Wot UI 第 2 版，网页用 Vant 4，uview-plus 撤掉

组件库管的是"界面零件"，许可证管的是"别人能怎么用这份代码"。下文反复出现的 MIT 和 Apache-2.0 两种许可证，都允许拿来做闭源收费产品，条件是保留原作者的版权声明。

**先说和之前那份开源方案报告不一致的地方。** 那份报告的说法是：uni-app 下选 Wot UI 或 uview-plus，并称界面组件库全是 MIT（uni-app 是我们已定的、一套代码能出微信小程序的开发框架）。这次核对发现 uview-plus 的情况变了：仓库里的许可证文件仍是 MIT，但作者在更新日志里写明，从 3.8.139 版起改为付费授权，插件市场的标价是普通授权 99 元、源码授权 199 元 ([uview-plus 更新日志](https://github.com/ijry/uview-plus/blob/HEAD/src/uni_modules/uview-plus/changelog.md); [uview-plus 许可证文件](https://github.com/ijry/uview-plus/blob/HEAD/LICENSE))。npm（前端代码的公共下载站）上的最新版还停在宣布付费之前的 3.8.138 ([npm](https://registry.npmjs.org/uview-plus))。许可证文件和作者声明互相矛盾，完整的授权协议原文没有找到，"3.8.138 及以前的版本仍可按 MIT 用"只是推断，不是定论。钱不多，问题在于说法不清、以后还可能再变，所以把它从推荐里撤掉。那份报告对 Wot UI 的一个推断则得到了官方材料的支持：当时猜的是第 1 版进入维护期、新项目应看第 2 版，这次在 Wot UI 官方介绍页看到了单独的第 1 版文档站和迁移指南，uni-app 圈子常用的起步模板 unibest 也把第 2 版标为推荐 ([Wot UI 介绍页](https://wot-ui.cn/guide/introduction.html); [unibest 文档](https://unibest.tech/base/7-ui))。

| 小程序端的组件库 | 许可证 | 维护情况 | 结论 |
| --- | --- | --- | --- |
| Wot UI 第 2 版（包名 @wot-ui/ui） | MIT | 2.4.0，2026 年 10 月发版；仓库 2026 年 1 月才建 | 首选 |
| TDesign 的 uni-app 版（腾讯） | MIT | 1.0.0，2026-10-15 发布 | 备选：没有数字键盘，深色模式默认跟随手机系统 |
| uView Pro、sard-uniapp | MIT | 2026 年 9 到 11 月仍在发版，用的人少 | 能用，不优先 |
| uview-plus | 许可证文件是 MIT，作者另行宣布付费授权 | 活跃 | 撤掉 |
| Wot UI 第 1 版（包名 wot-design-uni） | MIT | 2026 年 1 月后没有新版 | 只当退路 |
| NutUI 的 uni-app 版、Vant Weapp | MIT | 分别在 2026 年 3 月、2024 年 10 月之后没有新版 | 不选 |
| uni-ui（uni-app 官方出品） | Apache-2.0 | 活跃 | 不选：组件少，包里没有深色样式 |
| 图鸟 UI、ThorUI、FirstUI、uv-ui | Apache-2.0 或 MIT | 2024 年年中之后没有提交 | 避开；ThorUI、FirstUI 还有开通会员才能拿到的内容 |

**小程序端选 Wot UI 第 2 版，理由是它同时满足我们的四个要求。** 它是 MIT 许可证；颜色、圆角这些外观靠 CSS 变量定制（CSS 是写网页样式的语言，CSS 变量就是把颜色、圆角这些值起个名字集中放，改一处全局跟着变）；可以不管手机系统设置、由我们自己把界面切成深色，这正是酒吧暗光场景需要的；包里有键盘和小程序专用的导航栏零件 ([Wot UI 介绍页](https://wot-ui.cn/guide/introduction.html); [Wot UI 主题配置文档](https://wot-ui.cn/component/config-provider.html); [包内文件清单](https://data.jsdelivr.com/v1/packages/npm/@wot-ui/ui@2.4.0?structure=flat))。unibest 在 2026-01-01 公布的用户统计里，选 Wot UI 的占 62.2%，排第一 ([unibest 文档](https://unibest.tech/base/7-ui))。风险也要说：第 2 版的仓库 2026 年 1 月才建，属于作者重写的新主版本，稳定性缺少长期观察；验证时问题多的话，可以退回第 1 版，或换腾讯的 TDesign uni-app 版。TDesign 的短板是刚到 1.0、没有数字键盘，官方的深色做法是跟着手机系统走，要"白天也强制深色"得自己改，做法需要验证 ([TDesign 深色模式文档](https://github.com/Tencent/tdesign-miniprogram/blob/develop/packages/tdesign-miniprogram/site/docs/dark-mode.md))。还有一条对所有库都成立的提醒：没有任何一个 uni-app 组件库默认就是 iOS 风格，Wot UI 只是圆角偏大、留白较多，离苹果式比别家近（这是调研时的观感判断，不是来源原话）。

| 网页端的组件库 | 许可证 | 特点 | 结论 |
| --- | --- | --- | --- |
| Vant 4（有赞） | MIT | 给手机网页用；700 多个主题变量、深色模式、数字键盘、提交订单栏都现成 | 店员端、老板端首选 |
| Element Plus | MIT | 给电脑后台用；支持深色 | 后台跟着模板用 |
| Konsta UI 第 5 版 | MIT | 直接照 iOS 26 的样子做，有玻璃效果零件；缺数字键盘、选择器、滑动删除 | 当样式参照，或作网页端备选 |
| Framework7 第 9 版 | MIT | 全套 iOS 26 样式；是接管整个应用结构的整套框架 | 只当参照 |
| Reka UI、shadcn-vue | MIT | 不带样式，长相完全自己定；只能用在网页 | 备选，适合老板端看板这类偏桌面的页面 |
| PrimeVue 第 5 版 | 商业许可 | 要授权密钥；免费档对收入、人数、融资有上限，还要每年续 | 避开 |
| Ant Design Vue 4、Headless UI 的 Vue 版 | MIT | npm 上约两年没发新版 | 避开 |
| NutUI 的 Vue 版（京东） | MIT | 最新标签指向测试版，2026 年 3 月后没有提交 | 不选 |
| Arco Design Mobile（字节） | MIT | 只有 React 版 | 用不了 |

**网页端选 Vant 4，因为收银要用的零件它最全，换皮肤的办法又和 Wot UI 几乎一样。** Vant 是 MIT 许可证，官方说明写着内置 700 多个主题变量、支持深色模式；包里有数字键盘、步进器、提交订单栏、侧边栏、滑动操作这些收银用得上的零件，最近一个月下载约 54.5 万次 ([Vant 说明](https://github.com/youzan/vant/blob/HEAD/README.zh-CN.md); [包内文件清单](https://data.jsdelivr.com/v1/packages/npm/vant@4.10.2?structure=flat); [npm 下载量](https://api.npmjs.org/downloads/point/last-month/vant))。它和 Wot UI 都提醒了同一件事：打开深色只影响组件自己，页面的背景和文字颜色要我们自己处理 ([Vant 主题配置文档](https://github.com/youzan/vant/blob/main/packages/vant/src/config-provider/README.zh-CN.md))。它默认的长相是国内电商风（观感判断），改变量能改到干净克制，但毛玻璃导航、大标题收缩、弹层的弹性动效这些苹果特征，不是改变量能得到的，要自己写零件叠上去（推断）。

**"开箱就像 iOS"的库有，但不建议直接装。** 已经跟到 iOS 26 外观、2026 年 11 月还在发版的只有 Konsta UI 第 5 版和 Framework7 第 9 版，两者的版权人是同一个人，属于个人主导的项目，长期维护的风险高于大厂的库 ([Konsta UI](https://konstaui.com); [Framework7 升级说明](https://cdn.framework7.io/docs/migration-from-v8-to-v9.html); [Konsta 许可证](https://github.com/konstaui/konsta/blob/HEAD/LICENSE))。Konsta 只管长相，缺数字键盘、选择器、表单校验 ([包内文件清单](https://data.jsdelivr.com/v1/packages/npm/konsta@5.6.0?structure=flat))；Framework7 是整套框架，用它等于把整个应用结构交给它。另一个下载量很大的同类库 Ionic，自带的 iOS 外观据一位第三方主题作者说只到 iOS 18，要再叠一个个人维护的主题才像 iOS 26，链条更长 ([主题作者的说明](https://zenn.dev/rdlabo/articles/1cac6284b08db2))。它们在国内有没有人用，没有找到可靠的中文评价，未核实。更好的用法是把它们当参照物：MIT 允许阅读和借用其中的样式数值，让 AI 照着"iOS 的零件长什么样、圆角多少、深色怎么配"去写我们自己的小程序零件和网页零件，这样两端能长得一致，而直接装 Konsta 只能管到网页这一端（推断）。小程序这边，没有找到任何成熟的苹果风开源模板或设计系统。

**不带样式的路线最容易做出独特的高级感，但只能用在网页端。** Reka UI 这类库只负责零件的"行为"（弹层怎么定位、键盘怎么操作），长相全部自己定；shadcn-vue 更进一步，把零件的源码直接放进我们的项目里随便改，官方称这样也方便 AI 读懂和生成新零件 ([shadcn-vue 介绍](https://www.shadcn-vue.com/docs/introduction.html))。公开案例里，做项目管理软件的 Linear，自家的整套界面规范就是在这类无样式零件上套自己的外观 ([Radix 案例：Linear](https://www.radix-ui.com/primitives/case-studies/linear))。限制有三条（推断）：它们依赖浏览器，小程序里用不了，uni-app 官方文档明说小程序端不能用依赖浏览器对象的框架 ([uni-app 使用注意](https://uniapp.dcloud.net.cn/matter.html))；它们以电脑上的交互为主，手机上的数字键盘、下拉刷新、滑动删除要自己补；shadcn-vue 要搭配一种叫 Tailwind 的样式工具，其新版对旧手机浏览器有门槛（见本节末；shadcn-vue 默认用哪个版本未核实）。

**真正的做法是混着来：现成库管"难写对的"，自己写"决定长相的"。** 公开信息指向同一个模式：对界面要求高的团队通常有自己的一套设计数值和少量招牌零件，底层复杂的交互交给成熟的库；unibest 的统计里，90.5% 的用户选了某个现成库，完全自己写的是少数 ([unibest 文档](https://unibest.tech/base/7-ui))。落到我们这里分四层（推断）：第一层是一份自己的设计数值，颜色含深色、圆角、间距、字号、阴影、动效时长，小程序和网页共用；第二层把这份数值映射到 Wot UI 和 Vant 的主题变量上，让库里的零件自动换上我们的皮肤；第三层是决定观感的十来个招牌零件自己写，比如导航栏、底部栏、酒单卡片、购物车栏、订单行、价格数字、空状态；第四层是弹层、选择器、键盘、日历、滑动操作这些看不见但很难写对的零件，用库里现成的。两条纯路线的代价都很明确：全用现成库，只能改到"干净"，改不出苹果特征，还受制于人，许可证会变、作者会停更，这次就见到了好几例；全部自己写，交互零件在不同手机上各有坑，要真机反复测，而小程序端没有可以借力的无样式底座。这些利弊没有可引用的量化数据，是基于各库文档做的推断。

**后台不追求苹果风。** 之前那轮调研记录的是，芋道配套的后台模板 yudao-ui-admin-vue3 建在 Element Plus 上，MIT 许可证 ([yudao-ui-admin-vue3](https://github.com/yudaocode/yudao-ui-admin-vue3))；这一轮没有再核对它的具体依赖。Element Plus 从 2.2.0 起支持深色 ([Element Plus 文档](https://github.com/element-plus/element-plus/blob/dev/docs/en-US/guide/dark-mode.md))，后台只换品牌色、开深色就够（推断）。

**样式写法的工具留给何吉团队定，但有两个坑要提前告诉他们。** Tailwind 和 UnoCSS 是两种"用现成的小类名拼样式"的工具，网页里都成熟；在小程序里都不能直接用，要各加一层翻译工具，这些翻译工具 2026 年 11 月都还在发版，都是 MIT。第一个坑：Tailwind 第 4 版要求浏览器不低于 Safari 16.4、Chrome 111 ([Tailwind 兼容性说明](https://tailwindcss.com/docs/compatibility))，吧台平板是自有设备可以控制，店员自己的旧手机控制不了，可能样式错乱（推断，未做设备测试）。第二个坑：把 Tailwind 翻译进小程序的工具对开发环境的版本要求很新 ([weapp-tailwindcss 文档](https://tw.weapp.dev/docs/intro))，AI 搭环境时容易踩，要在工程说明里写死版本（推断）。另有一个更大的备选方向：店员端、老板端也用 uni-app 编译成网页，和小程序共用同一批零件，省维护；代价是平板大屏布局和接入图表、打印这些网页生态不如原方案灵活。这会改动"店员端是 Vue 3 网页"的已定草案，要你点头才算数。

## 动效、图标、字体、图表、图片：各有一个干净的选择，也各有一个坑

| 类别 | 网页端用什么 | 小程序端用什么 | 许可证 | 要避开或小心的 |
| --- | --- | --- | --- | --- |
| 动效 | Vue 自带的过渡，加 AutoAnimate（管列表增删），加 Motion for Vue（管手势和弹层） | 只用 CSS 过渡和关键帧 | MIT | GSAP 能免费商用，但不是开源许可证；VueUse Motion 约 20 个月没更新 |
| 数字滚动 | NumberFlow | 纯 CSS 手写"数位滚轮" | MIT | Motion 官方的数字滚动零件要付费 |
| 成品小动画 | Lottie（设计师做好、程序直接播放的动画格式） | lottie-miniprogram（微信官方的适配库） | MIT | 同类的 Rive 和 dotLottie 没有查到官方的小程序支持 |
| 图标 | Tabler 或 Lucide，选一套用到底 | 把用到的十几二十个图标导出成图片文件 | MIT、ISC | 苹果的 SF Symbols 不能用；Remix Icon 在 2026 年 1 月换成了自定义许可 |
| 字体 | 手机系统自带的字体 | 同左 | 不分发任何字体文件 | 苹果的字体文件不能内嵌；鸿蒙字体、阿里巴巴普惠体的协议正文没读到 |
| 图表 | 简单的直接用 CSS 画；要图表库就用 ECharts | 客人端不需要图表 | Apache-2.0 | ApexCharts；小程序里的图表封装普遍停更 |
| 图片格式和存放 | WebP 格式，放云端存储并走 CDN 加速，按显示尺寸的 2 倍输出 | 同左，再加懒加载（滚到跟前才加载） | 不涉及 | 小程序是否支持 AVIF，微信官方文档没提 |
| 去背景 | rembg 指定 BiRefNet 模型，离线批量处理 | 不涉及 | 代码和该模型都是 MIT | rembg 的默认模型只许非商用；另一个浏览器端工具是 AGPL |
| 空状态插画 | 一个放大的线性图标加一句话，或 unDraw | 同左 | unDraw 可商用、免署名 | unDraw 不许打包再分发，也不许拿去训练 AI |

**动效库：三个 MIT 的小库就能覆盖收银界面，GSAP 可以不引。** AutoAnimate 一行指令就能让订单列表、购物车条目在增删时自动带动画，体积约 4 KB，还会自动尊重系统的"减少动态效果"设置 ([AutoAnimate](https://auto-animate.formkit.com/); [体积数据](https://bundlephobia.com/package/@formkit/auto-animate@0.11.0))；Motion for Vue 管手势跟随、弹层进出和布局变化 ([Motion for Vue 文档](https://motion.dev/docs/vue))。GSAP 自 2025-04-30 起整套免费，官方明确允许商用，禁区只有一个：拿它做和 Webflow 竞争的"不写代码搭动画"的工具，和我们无关 ([GSAP 许可证](https://gsap.com/community/standard-license/))。但它不是开源许可证，条款归 Webflow 所有、可以单方修改，违约可被终止；老文章和 AI 还可能引用旧规则（向用户收费就要买会员），那已经不是现行条款。想让依赖的东西全部是不可撤销的开源许可，就不引它（推断）。Motion 的开源部分免费，但数字滚动等几个高级零件属于付费的 Motion+ ([Motion 定价](https://motion.dev/pricing))，金额跳动改用 MIT 的 NumberFlow，它自带货币格式 ([NumberFlow](https://number-flow.barvian.me/vue))。

**图标：选一套用到底，三套候选里都有酒水图标。** Lucide 是 ISC 许可证（和 MIT 同样宽松），Tabler 和 Phosphor 是 MIT，都允许商用和修改 ([Lucide 许可证](https://github.com/lucide-icons/lucide/blob/main/LICENSE); [Tabler 许可证](https://github.com/tabler/tabler-icons/blob/main/LICENSE); [Phosphor 许可证](https://github.com/phosphor-icons/core/blob/main/LICENSE))。调研时逐个确认过图标文件存在：Lucide 有啤酒、葡萄酒、马天尼、酒瓶；Tabler 有酒瓶、啤酒、鸡尾酒杯、香槟杯、金酒杯；Phosphor 有啤酒瓶、扎啤杯、白兰地、香槟。威士忌杯、调酒器这类更细的品类有没有，没有逐个核对；缺的可以在同一套风格上改一个，许可证允许。三套比下来，Lucide 更新最勤，Tabler 的酒水图标分得最细（这两句是调研时的判断），Phosphor 的 Vue 包 2024 年 4 月后没更新。混用几套会让线条粗细、圆角不一致，立刻显得不讲究（推断）。Remix Icon 在 2026 年 1 月把许可证换成了自定义的版本，仍允许商用，但 Fedora 的缺陷单认为它不算自由许可、状态不清 ([Remix Icon 许可证](https://github.com/Remix-Design/RemixIcon/blob/master/License); [Red Hat Bugzilla](https://bugzilla.redhat.com/show_bug.cgi?id=2390280))，没必要选它。

**字体：最稳的做法是一个字体文件都不带。** 只在样式里声明"用系统自带字体"，苹果设备上自然显示成苹方和 SF，安卓上显示成各厂商的系统字体，不涉及内嵌或再分发；苹果官网自己的字体声明也是按字体名依次回退到苹方（2026-11-29 实测其样式表）([apple.com](https://www.apple.com/iphone/))。苹果对这种用法没有找到明文说明，这是按条款字面做的推断。只有想让"所有手机上看起来完全一样"时才需要自带字体：中文首选思源黑体，它用的 SIL OFL 1.1 协议允许随软件打包、内嵌，条款最清楚 ([思源黑体许可证](https://github.com/adobe-fonts/source-han-sans/blob/master/LICENSE.txt))；小米 MiSans 的官方问答称全球免费商用、可以内嵌但要在软件里注明，完整协议正文没读到 ([MiSans 问答](https://hyperos.mi.com/font/zh/faq))；鸿蒙字体和阿里巴巴普惠体都是厂商自有协议，正文没核实，二手说法还互相矛盾，不建议当首选。Inter 的协议同样清楚 ([Inter 许可证](https://github.com/rsms/inter/blob/master/LICENSE.txt))，但它是拉丁字体，不含中文，只能管数字和英文（常识，未单独核实），而且正是 Anthropic 点名的套路字体之一，我们用系统字体就用不着它。

**图表：ApexCharts 不要用，简单的图甚至不需要图表库。** ApexCharts 已经改成按营收分级的双许可证：免费档只给年收入 200 万美元以下的小组织，而且把它装进卖给多个客户的产品里，按条款需要另买 OEM 授权（把别人的东西装进自己产品再卖时要买的那种授权），价格不公开 ([ApexCharts 许可证](https://unpkg.com/apexcharts@8.9.2/LICENSE.md); [ApexCharts 许可说明页](https://apexcharts.com/license/))。我们是同一套系统卖给很多家酒吧，落在这条描述附近；官网另写了一条例外，只展示预设图表的托管应用不需要这种授权，条款之间有模糊地带，既然有干净的替代品，就没必要担这个风险（推断）。ECharts 是 Apache-2.0，可以只打包用到的那几种图 ([ECharts 手册](https://echarts.apache.org/handbook/zh/basics/import/))；Chart.js 是 MIT ([Chart.js](https://github.com/chartjs/Chart.js))。老板端的三张图里，横向条形的"出品排行"和简单柱状的"每小时收款"可以直接用网页的色块加 CSS 画，体积为零，风格最容易和整体统一（推断）。小程序里的图表封装状况不好：ECharts 官方手册推荐的 echarts-for-weixin 仓库 2024 年 6 月后没有提交，uCharts 停在 2023 年 11 月 ([echarts-for-weixin](https://github.com/ecomfe/echarts-for-weixin); [uCharts](https://gitee.com/uCharts/uCharts))；之前那份报告说前者"最新发版停在 2021 年"，两个说法量的东西不同，结论一致，都是停更。好在图表只出现在老板端网页，客人端小程序本来就不需要。

**图片：格式用 WebP，去背景千万别用默认设置。** 微信官方的图片组件文档列明支持 WebP（一种体积小的图片格式），没有提更新、更省流量的 AVIF 格式 ([微信文档·image](https://developers.weixin.qq.com/miniprogram/dev/component/image.html))；第一版只用 WebP 就够（推断）。微信官方明确警告：大图会让低端机掉帧、卡顿甚至白屏，图片不要放进小程序的代码包，要放到 CDN 上（CDN 就是把图片放到离用户近的服务器上，加快打开）([微信文档·资源加载优化](https://developers.weixin.qq.com/miniprogram/dev/framework/performance/tips/runtime_resource.html))。腾讯云数据万象和七牛的基础图片处理（缩放、裁剪）每月 10TB 以内免费 ([腾讯云计费](https://cloud.tencent.com/document/product/436/58963); [七牛价格](https://www.qiniu.com/prices/dora))，对一个酒瓶图库来说处理费约等于零，真正花钱的存储和流量单价这次没有调研。你那边找来的有版权的酒瓶图，要统一观感，流程是：去背景，统一画布比例和留白，合成到同一种背景并加同一种柔和投影，统一调色（推断，属于常规图像处理思路）。**去背景这一步有个容易踩的坑**：常用的开源工具 rembg 代码是 MIT，但它装上直接跑时用的默认模型是 BRIA RMBG-2.0，这个模型只许非商用，商用要另买授权；必须手动指定成 BiRefNet（MIT）这类可商用的模型 ([rembg](https://github.com/danielgatis/rembg); [BRIA RMBG-2.0](https://huggingface.co/briaai/RMBG-2.0); [BiRefNet](https://github.com/ZhengPeng7/BiRefNet))。另一个在浏览器里去背景的工具用的是 AGPL-3.0，这种许可证要求对外提供联网服务时公开自己改过的代码，和闭源产品冲突，不要用 ([background-removal-js](https://github.com/imgly/background-removal-js))。两点没核实：这些模型的训练数据条款；玻璃瓶这种透明反光的东西各模型抠得怎么样，没有可靠的公开评测，要人工抽查。

## 苹果的字体、图标和设计套件，小程序和网页都不能用

结论很明确：小程序和网页会同时跑在安卓、Windows 这些非苹果系统上，而苹果这几样东西的许可，前提都是软件只在苹果系统上运行。

| 苹果的东西 | 许可怎么说 | 对我们意味着什么 |
| --- | --- | --- |
| San Francisco 字体文件 | 只许用来给运行在苹果系统上的软件画界面样稿，不得内嵌进任何软件或产品 | 不能打包进小程序，不能当网页字体加载 |
| SF Symbols 图标 | 系统提供的图形只许用于在苹果品牌产品上运行的应用；不得把它或容易混淆的相似图形用于图标、标志、商标 | 不能导出来用在小程序和网页里 |
| 苹果官方的 Figma、Sketch 设计套件 | 只许给仅在苹果系统上运行的软件画样稿；不得为非苹果系统的软件使用；里面的图形不得提取、重新打包 | 连拿来画我们小程序的稿子都不在许可范围内（推断） |
| 苹果的标志、产品图、表情符号 | 第三方不得模仿其有辨识度的包装、网站设计、标志、字体；未经许可不得用其标志和图标 | 不用；界面不要做得让人误以为是苹果出品 |
| 系统色的具体数值 | 苹果自己说数值会随系统版本变，不要写死 | 只当色相和明暗的参考，不当我们的固定色板 |
| 设计原则和公开的数字 | 没有条款禁止学习 | 可以学，下一节就是这么做的 |

字体这一条，苹果字体下载页内嵌的许可文本里有一句最关键的原话："You may not embed the Apple Font in any software programs or other products." ([Apple Fonts](https://developer.apple.com/fonts/))。苹果的《人机界面指南》（下文链接里简称 HIG）自己也写了，不要把系统字体打包进 App ([HIG·排版](https://developer.apple.com/design/human-interface-guidelines/typography))。SF Symbols 的依据是《Xcode 和苹果 SDK 协议》第 2.10 条（版本 EA2002，2026-06-08）([协议原文](https://www.apple.com/legal/sla/docs/xcode.pdf))；设计套件的依据是《苹果设计资源许可协议》第 2 条（版本 LYL142，2023-06-21）([协议原文](https://developer.apple.com/support/downloads/terms/apple-design-resources/Apple-Design-Resources-License-20230621-English.pdf))；商标的依据是苹果给第三方的商标和版权使用指南 ([苹果商标指南](https://www.apple.com/legal/intellectual-property/guidelinesfor3rdparties.html))。两份笔记在 SF Symbols 上深浅不一：一份只拿到了指南里的提示和论坛转述，另一份直接读了协议的条款，这里以后者为准。

"像苹果"的边界在哪，可以这样理解（推断）：学它的留白、层级、克制，没有条款禁止；不能做的是用它的字体文件、图标、套件素材、标志、产品图，以及把界面做得让人误以为是苹果自家的产品或官网。小程序不经过苹果应用商店的审核，但商标指南对所有第三方都适用。网上有人把各知名品牌的风格整理成了现成的规范文件合集，可以当学习材料，不要原样照搬某个品牌的规范去做产品（推断）。选一套风格相近的开源线性图标用在界面内部，不属于协议禁止的"用于图标、标志、商标"的情形（推断）。

没核实的有三处：设计资源许可找到的是 2023 年的版本，新套件下载时附带的协议是否更新过，未核实；SF Pro、New York 等各字体安装包里的许可没有逐一打开；中国法律下"界面外观"受不受保护、边界在哪，完全没有查。真要贴着苹果的样子做到很像，应该请专业人士看一眼。

## "简约、高级感、眼睛舒服"拆成 36 条规则，有研究撑腰的只有四件事

苹果的规则分两种：一种带数字，可以直接搬；另一种是原则，要翻译成"不许做什么"的禁令，AI 才好执行（推断）。下表把这次查到的官方规范、研究和设计圈经验合在一起。尺寸数字的单位是苹果的 pt，网页稿里按 px 用（通行做法，笔记没有单独核实换算）。苹果官方没有公布通用的间距刻度和阴影参数，这两项只能自己定一套并保持一致。

| 编号 | 规则 | 依据 |
| --- | --- | --- |
| | **字** | |
| 1 | 字号只用苹果层级表里的档位：34、28、22、20、17、16、15、13、12、11，对应行距 41、34、28、25、22、21、20、18、16、13 | 苹果官方 |
| 2 | 正文 17，任何字不小于 11；酒吧暗光下，品名、价格、金额、桌号不小于 17，次要信息不小于 13 | 苹果官方；后半句是推断 |
| 3 | 字的粗细只用常规、中等、半粗、粗四档，不用比常规更细的 | 苹果官方 |
| 4 | 整个产品只用一个字体家族 | 苹果官方 |
| 5 | 28 及以上的大标题，英文和数字的字距收紧一点（约 −0.01 到 −0.02em），小字不收紧 | 实测苹果官网；对中文是否适用未核实 |
| 6 | 界面短文字的行高约为字号的 1.2 到 1.3 倍；三行以上的说明文字不用紧行距；文字放大后布局不能坏 | 苹果官方 |
| | **间距和布局** | |
| 7 | 可点的东西至少 44×44，再小也不低于 28×28 | 苹果、微信官方 |
| 8 | 相邻的可点元素之间：有底板的四周留约 12，纯图标或纯文字的留约 24 | 苹果官方 |
| 9 | 间距只用一套固定刻度：4、8、12、16、24、32、48 | 推断；苹果未公布 |
| 10 | 拿不准留多少白，先加倍再看 | 设计师经验；留白显档次有消费者研究支持 |
| 11 | 最重要的信息放左上；同组的靠近、不同组的拉开；先用留白分组，再考虑用线 | 苹果官方 |
| 12 | 底部标签不超过 5 个，建议不超过 4 个；"去结算"这类只属于当前页的操作不进标签栏，跟购物车放一起 | 微信、苹果官方 |
| | **颜色** | |
| 13 | 先用黑白灰把整个界面做完，再加颜色；只定一个强调色 | 设计师经验；苹果官方"省着用色" |
| 14 | 文字不用纯黑，背景不用纯白或纯黑：浅色主题用近黑的字配浅灰的分区底，深色主题用深灰的底配三档深浅的白字 | 谷歌官方规范、苹果官网实测；是行业惯例，不是研究结论 |
| 15 | 对比度（文字和背景的明暗差距）硬线：正文不低于 4.5:1，大字或粗体不低于 3:1，图标和控件边界不低于 3:1；关键的小字争取 7:1；浅色深色都要查 | W3C（制定网页标准的组织）、苹果官方 |
| 16 | 一种颜色只表示一个意思；任何状态都不能只靠颜色区分，要配文字或图形 | 苹果官方 |
| 17 | 强调色用在主按钮的底色上，一屏只有一个上色的主按钮；结账按钮上直接写总金额 | 苹果官方；后半句是 Shopify 收银的做法 |
| 18 | 深色底上的强调色和状态色，用更亮、饱和度更低的一档 | 谷歌官方规范 |
| | **圆角** | |
| 19 | 只用三种形状：固定圆角、胶囊（半径等于高度的一半）、同心（内圆角等于外圆角减去两者之间的边距）。按钮、标签、加减器用胶囊；卡片全局统一一个大圆角，在 16 到 28 之间选定一个 | 苹果官方；数值范围是实测加推断 |
| 20 | 卡片里嵌的图片、按钮，圆角一律按同心公式算，不凭感觉 | 苹果官方 |
| | **层次和材质** | |
| 21 | 层次先靠底色深浅表达；深色主题里越靠上的层越亮 | 苹果、谷歌官方 |
| 22 | 阴影只给真正浮起来的东西（弹出层、底部结算栏），朝下、很淡 | 设计师经验 |
| 23 | 半透明和模糊只用在顶栏、底栏这类导航和控件层；酒单卡片、订单明细、金额一律用实色 | 苹果官方 |
| 24 | 文字和价格不直接压在照片上；非压不可就垫一层深色遮罩，苹果给的参考是 35% 不透明度 | 苹果官方 |
| 25 | 半透明的层要有退路：不支持或卡顿时退成实色 | 苹果官方加推断 |
| | **动效** | |
| 26 | 默认动画 200 到 300 毫秒，先快后慢，或用不回弹的弹簧式动画（像弹簧一样自然减速停下）；按下的反馈约 100 毫秒；任何动画不超过 500 毫秒 | 苹果官方；时长来自 NN/g 和设计工程师的经验 |
| 27 | 回弹只留给加购成功、支付成功这类低频的高兴时刻，幅度很小 | 苹果官方 |
| 28 | 店员端点菜、加减数量、切换桌台这些高频操作，不加装饰性动画 | 苹果官方 |
| 29 | 动画不挡操作：播到一半可以继续点 | 苹果官方 |
| 30 | 只动位置、缩放、透明度，不做"模糊进出"；小程序里不用"连续刷新数据"的方式做动画 | 设计工程师经验；苹果、微信、谷歌官方 |
| 31 | 系统开了"减少动态效果"时，位移和缩放换成淡入淡出 | 苹果、W3C 官方；小程序里能否读到这个设置未核实 |
| 32 | 一个页面最多一个加载动画；轻提示约 1.5 秒自动消失，报错不用轻提示 | 微信官方 |
| | **深色模式** | |
| 33 | 深色不是把浅色反过来：单独定一套深色色板，按钮和状态色也单独调 | 苹果官方；Toast 的用户反馈（仅搜索摘要） |
| 34 | 暗场景默认用深色时要补偿：字号大一档，对比度做足 | 推断，依据 NN/g 综述的研究 |
| 35 | 深色界面里的白底图片要压暗，或换深色版本 | 苹果官方 |
| 36 | 即使某一端只出一种外观，每个颜色也成对准备浅深两个值 | 苹果官方 |

带数字的那些规则，来源是苹果的《人机界面指南》、WWDC（苹果开发者大会）的官方讲解、W3C 的无障碍标准、谷歌的深色主题规范和微信的小程序设计指南 ([HIG·排版](https://developer.apple.com/design/human-interface-guidelines/typography); [HIG·无障碍](https://developer.apple.com/design/human-interface-guidelines/accessibility); [HIG·颜色](https://developer.apple.com/design/human-interface-guidelines/color); [HIG·材质](https://developer.apple.com/design/human-interface-guidelines/materials); [HIG·深色模式](https://developer.apple.com/design/human-interface-guidelines/dark-mode); [HIG·动效](https://developer.apple.com/design/human-interface-guidelines/motion); [WWDC25 新设计体系](https://developer.apple.com/videos/play/wwdc2025/356/); [WWDC23 弹簧动画](https://developer.apple.com/videos/play/wwdc2023/10158/); [W3C 对比度](https://www.w3.org/WAI/WCAG22/Understanding/contrast-minimum.html); [谷歌深色主题](https://codelabs.developers.google.com/codelabs/design-material-darktheme); [微信小程序设计指南](https://developers.weixin.qq.com/miniprogram/design/))。动画时长来自 NN/g 和设计工程师 Emil Kowalski 的建议，属于专家经验，不是实验结论 ([NN/g 动画时长](https://www.nngroup.com/articles/animation-duration/); [Kowalski](https://emilkowal.ski/ui/great-animations))；两份笔记给的默认区间略有出入，一份是 200 到 300 毫秒，一份是 150 到 350 毫秒，本表取前者。"先黑白灰再加颜色""留白加倍""阴影朝下且克制"来自设计师 Erik Kennedy ([Learn UI Design](https://www.learnui.design/blog/7-rules-for-creating-gorgeous-ui-part-1.html))。

苹果官网可以当"克制"落到数字上的样本。2026-11-29 抓取 apple.com 的 iPhone 页面，数它 6 个样式表里的写法：出现最多的颜色是一个强调蓝、一个接近黑但不是纯黑的文字色（#1d1d1f）、一个浅灰的分区底（#f5f5f7）和两档灰；字号出现最多的是 17；大字的字距是负值；按钮是胶囊形，大卡片圆角 28；导航栏用了毛玻璃；"减少动态效果"的适配出现了 58 处 ([apple.com](https://www.apple.com/iphone/))。这是一个营销页面、数的是字符串出现的次数，不等于 iOS 系统界面的取值。它还提醒了一件和你最早的参考有关的事：官网那种随滚动展开的大动画，是给"卖产品的展示页"用的，不适合一晚上要点几百次的点单和收银界面；能搬过来的是排版比例、配色的克制和动画的快慢曲线。对 Gemini 和 Meta 官网同样成立（推断）。

**有研究支持的只有四件事，其余都是官方规范或设计圈的经验。** 第一，好看的东西让人觉得更好用：1995 年日立设计中心用 26 种取款机界面、252 人做的实验发现，人们"觉得好不好用"和"好不好看"的关联，比和"实际好不好用"的关联更强；NN/g 同时指出边界，好看只能让人原谅小毛病，原谅不了大的 ([NN/g](https://www.nngroup.com/articles/aesthetic-usability-effect/))。你"界面好不好看决定好不好卖"的判断有这项研究撑腰；但收银系统里算错钱、点错单属于大问题，好看救不了（推断）。第二，留白让人觉得更高档：2006 年发表在《消费者研究杂志》上的研究被后续文献概括为，产品图周围留空会提高人们对档次的感知；它研究的是平面广告，不是手机界面，这里依据的是二手描述 ([论文条目](https://ideas.repec.org/a/oup/jconrs/v33y2006i1p82-90.html))。第三，字要够大：2016 年的一项研究测了 10 到 26 号字，到 18 号为止字越大越好读；对象是网页长文，依据的是二手摘要 ([论文条目](https://researchr.org/publication/RelloPM16))。第四，视力正常的人在浅色底上读得更准，下一段细说。对比度 4.5:1 是 W3C 的官方标准。"不用纯黑纯白"是谷歌规范这么要求、苹果官网这么做、无障碍从业者这么建议，没有找到对照实验 ([Level Access](https://www.levelaccess.com/blog/accessibility-for-people-with-astigmatism/))；写进规范时应当标成"行业惯例"，并且保留对比度的硬线，防止柔和过头变成看不清（推断）。

**深色模式是这次证据冲突最大的地方，三方说法不一样。** 研究这边：NN/g 综述的实验显示，视力正常的人在浅色模式下读得更准；模拟夜间环境时仍是浅色表现更好，深色模式下小字明显更难读；NN/g 的结论是深色不该当面向大众的默认，但强烈建议允许切换 ([NN/g](https://www.nngroup.com/articles/dark-mode/))。原始论文没有直接打开，依据的是 NN/g 的综述。苹果这边：不建议在 App 里单独做外观开关，应当跟随系统，只做深色属于少数例外 ([HIG·深色模式](https://developer.apple.com/design/human-interface-guidelines/dark-mode))。同行和场景这边：美国餐饮收银厂商 Toast 给新版收银配了深色主题，并且按设备单独设置，吧台那台可以是深色，别的设备保持浅色（仅搜索摘要）([Toast 支持文档](https://support.toasttab.com/en/article/Setting-Up-the-New-POS-Experience))；另一家厂商 SpotOn 列举的好处是不抢烛光的氛围、不让客人被屏幕分心，同时承认强光下深色看不清，这是营销文章 ([SpotOn](https://www.spoton.com/blog/darkmode-handheld-pos-benefits))；负责组件库的那份笔记也判断酒吧需要"不管系统设置都用深色"。没有找到任何针对酒吧或暗光餐厅里手机界面的可读性研究。本报告的折中是（推断）：吧台平板默认深色，学 Toast 做成按设备可设；老板看账不一定在暗处，老板端跟随手机系统；客人端浅色深色各画一版，在真实的暗光里比过再定默认。不管哪一端用深色，都用"字大一档、对比度做足"去补研究说的"深色下小字难读"。

**玻璃效果要省着用，这一点苹果的规范、专家的批评和小程序的限制指向同一个方向。** 苹果现在的设计语言叫 Liquid Glass（液态玻璃），官方明确规定它只给控件和导航层用，内容层不要用 ([HIG·材质](https://developer.apple.com/design/human-interface-guidelines/materials))。NN/g 评 iOS 26 时批评半透明控件压在繁杂内容上难读难找，并说苹果把观赏性放在了可用性前面 ([NN/g](https://www.nngroup.com/articles/liquid-glass/))；据媒体对 2026 年苹果开发者大会的报道，iOS 27 加强了玻璃对背后内容的模糊，还加了透明度滑杆，正式版的实际表现没有官方文档层面的核实 ([MacRumors](https://www.macrumors.com/2026/06/10/how-liquid-glass-is-changing-in-ios-27/))。对我们很直接：酒单卡片、订单明细、金额不做成半透明，最多顶栏和底部结算栏用。

**结构上不用发明，点单和收银的界面都有成型的惯例。** 客人端点单页，国内的惯例是"工"字型：顶部是店名和桌号，左边分类、右边商品、两栏联动，底部是购物车，美团点评的点餐团队在 2017 年的复盘里就这么描述 ([知晓程序](https://www.ifanr.com/minapp/806866))。支付宝的餐饮设计指南补了几条：菜单层级最多三层，规格复杂的商品给一个"重置"，加入购物车处的价格随规格和数量实时变 ([支付宝餐饮设计指南](https://miniprogram-pre.alipay.com/docs/miniprogram/design/catering-industry))。两个平台有一处口径不同：支付宝建议避免底部标签栏，微信允许 2 到 5 个。收银端，Shopify 第 10 版的做法是把屏幕让给可配置的商品格子和常驻的购物车，结账按钮醒目并直接带上总金额 ([Shopify 博客](https://www.shopify.com/blog/shopify-pos-design-update))。Square 的教训值得记住：它 2024 年改版后，商家的负面反馈几乎都是嫌原来点一下的事现在要多点几下（仅搜索摘要）([Square 社区](https://community.squareup.com/t5/Product-Updates/-Restaurant-POS-redesign-coming-March-5/ba-p/714341))。对店员端，任何视觉改进都不能以多一步操作为代价（推断）。缺口也要说：瑞幸、喜茶、星巴克点单小程序的界面拆解，多次检索都没找到可靠来源；也没有现成的"酒吧深色点单界面"范例可抄，这一块只能自己按上面的规则做，在真实的暗光里试。

## 小程序里做不了的高级效果：网页动效库、自定义转场、跨页飞图

先解释两个词。小程序画页面有两种引擎：默认的那种相当于在手机浏览器里显示网页，下面叫"默认渲染"；另一种叫 Skyline，是微信新出的、更快的引擎。很多接近原生 App 的高级效果只有 Skyline 才有，但对我们这条技术路线，现实选择是留在默认渲染（推断），原因在表后面说。

| 想要的效果 | 默认渲染下能不能做 | 依据 | 替代做法 |
| --- | --- | --- | --- |
| 直接用 Motion、GSAP、AutoAnimate、NumberFlow 这些网页动效库 | 不能 | 微信官方：开发者的代码碰不到页面元素 | 用 CSS 过渡重写 |
| 自定义页面切换（底部弹起、放大进入、iOS 式卡片） | 不能，只能从右往左 | 微信、uni-app 官方 | 把"高级感"放在页面内：半屏弹层、卡片展开、图片渐显 |
| 酒水图从列表"飞"进详情页 | 跨页面不能 | 微信官方：要 Skyline | 放弃；详情改用弹层展开 |
| 列表增删时其他项自动平滑让位 | 没有现成机制 | 推断 | 只做新项淡入、滑入 |
| 手指拖着走、松手弹回去 | 能做，但复杂手势代价大 | 微信官方有对应机制，限制不少 | 用组件库现成的滑动操作和浮动面板 |
| 大面积、会动的毛玻璃 | 风险高 | 微信官方没有默认渲染下的支持说明，未核实；没有找到低端安卓机上的性能数据 | 只用在顶栏、底部购物车栏，并准备实色的退路 |
| 自带一套专用字体 | 能，但限制多 | 微信官方：字体文件必须放在加密网址上，服务器还要专门放行小程序来取 | 用系统字体；真要点缀，只给数字加载一小套 |
| 直接用图标库的现成写法并随意换色 | 不能 | 推断 | 把用到的图标导出成图片文件 |
| 不管手机系统设置、强制深色 | 官方只提供跟随系统的机制 | 微信官方深色模式指南 | 自己做成主题；导航栏也自己画 |
| 改掉或隐藏右上角的胶囊按钮（小程序右上角固定的菜单按钮） | 不能 | 微信官方设计指南：固定控件，只有深浅两种配色 | 设计时给它留位置 |
| 成品小动画（Lottie） | 能，有限制 | 官方适配库说明 | 当成偶尔出现一次的点缀，不放进列表 |
| 图表 | 封装停更，单个代码包不超过 2M | 微信官方、各仓库 | 图表只放老板端网页 |

这些限制都有官方出处。微信的文档写明，小程序的代码分两层，开发者写的代码只在逻辑层运行，碰不到页面元素 ([微信文档·WXS 响应事件](https://developers.weixin.qq.com/miniprogram/dev/framework/view/interactive-animation.html))，所以依赖浏览器的动效库都搬不进来。页面切换，微信自己说只能从右到左 ([微信文档·自定义路由](https://developers.weixin.qq.com/miniprogram/dev/framework/runtime/skyline/custom-route.html))，uni-app 的文档也说小程序自身不支持自定义转场动画 ([uni-app 文档·路由](https://uniapp.dcloud.net.cn/api/router.html))。跨页面的"共享元素"飞跃效果要连续的 Skyline 页面才有 ([微信文档·共享元素动画](https://developers.weixin.qq.com/miniprogram/dev/framework/runtime/skyline/share-element.html))。成品动画的官方适配库 lottie-miniprogram 在 npm 上的最新版发布于 2021 年，不支持表达式功能，动画文件只能从网络地址加载，离开页面要销毁 ([lottie-miniprogram](https://github.com/wechat-miniprogram/lottie-miniprogram))。微信对动画的写法还有一条硬建议：优先用 CSS 做，避免用连续刷新数据的方式做，后者极易卡顿甚至卡死 ([微信文档·渲染性能优化](https://developers.weixin.qq.com/miniprogram/dev/framework/performance/tips/runtime_render.html))。AI 写代码时很容易写出后一种，要在规范里写明（推断）。

**为什么不开 Skyline 去换那些高级效果。** 第一，它自己的限制更多：微信官方列出的清单里，毛玻璃和透明度一起用会出问题、模糊效果在部分情况下不稳定，阴影不能多层叠加，自定义字体只认一种格式 ([微信文档·Skyline 样式支持](https://developers.weixin.qq.com/miniprogram/dev/framework/runtime/skyline/wxss.html))。也就是说开了它，苹果风常用的柔和多层阴影和毛玻璃反而受限。第二，它不支持电脑版微信和企业微信，开了也得保证默认渲染下表现正确，等于守两套约束 ([微信文档·Skyline 兼容](https://developers.weixin.qq.com/miniprogram/dev/framework/runtime/skyline/migration/compatibility.html))。第三，uni-app 的官方文档里没有找到对 Skyline 的正式支持说明，社区里有开发者反馈开启后接口调不通、样式异常，这些帖子年份较早，现状可能已变，未逐帖核实 ([DCloud 社区](https://ask.dcloud.net.cn/question/178062))。顺带一处官方文档自己的不一致：Skyline 要求的微信最低版本，"环境准备"页写 8.0.40，"兼容"页写安卓 8.0.33、iOS 8.0.34，两页并存。

**毛玻璃和强制深色，是两件"文档上没写死、要真机试"的事。** 默认渲染下毛玻璃能不能用，微信官方没有说明；只能从官方的运行环境说明推断它原理上可用：苹果手机上用的是系统自带的浏览器内核，安卓上用的是微信自己基于 Chrome 同源内核做的浏览器内核 ([微信文档·运行环境](https://developers.weixin.qq.com/miniprogram/dev/framework/runtime/env.html))。微信官方同时提醒，样式在不同内核上会有差异，开发者工具只供调试，最终以手机上的实际表现为准。安卓中低端机上大面积实时模糊流不流畅，是主要风险（推断）。更省事的替代是用"半透明白、细边框、柔和阴影"模拟层次，观感接近，没有性能风险（推断）。深色这边，微信官方的机制是跟着手机系统自动切换，文档通篇没有提到让小程序自己指定深浅的开关 ([微信文档·深色模式适配](https://developers.weixin.qq.com/miniprogram/dev/framework/ability/darkmode.html))。要"强制深色"，就得把深色做成我们自己的主题，导航栏也改成自己画，否则原生导航栏会露出浅色；页面背景、下拉回弹区域这些原生部分能不能跟着改色，这次没读到对应的官方接口，未核实。

## 推荐的一套做法：先写规范，三端一起画，四个试验后再开工

| 环节 | 推荐 | 备选 | 不建议 |
| --- | --- | --- | --- |
| 界面稿怎么做 | AI 助手直接写网页稿，放在线画布 | 探索方向时用 Claude Design 一次出几版 | 改用 Figma 自己画；v0、Lovable 生成整个应用 |
| 规范 | 一份规范文件（DESIGN.md 格式），含浅深两套颜色和"该做、不该做"清单 | 一份 CSS 变量文件加一份说明文档 | 不写规范，每轮靠口头描述 |
| 检查 | Impeccable 的套路检测，加规范文件自带的对比度检查 | 人眼把关 | 不检查 |
| 你看稿 | iPhone、iPad 上开链接，截图圈出来发回 | 画布上的评论功能（先试手机上好不好用） | 只在电脑上看 |
| 给何吉团队 | 打包的网页稿、规范文件、状态清单 | 抓进 Figma 或国产设计工具补标注 | 发 claude.ai 或 vercel.app 的链接 |
| 客人端小程序 | uni-app 加 Wot UI 第 2 版，加自己写的招牌零件；默认渲染；导航栏自己画 | TDesign 的 uni-app 版 | uview-plus；停更的几个库；开 Skyline |
| 店员端、老板端网页 | Vue 3 加 Vant 4，加自己写的招牌零件 | Konsta UI；Reka UI 加 shadcn-vue | PrimeVue 第 5 版；Framework7 |
| 后台 | 跟芋道模板的 Element Plus，只换品牌色、开深色 | 无 | 在后台上追求苹果风 |
| 动效 | 网页用 Vue 自带过渡、AutoAnimate、Motion for Vue；小程序只用 CSS | GSAP | 把网页动效库往小程序里搬 |
| 图标 | Tabler 或 Lucide，一套用到底 | Phosphor | SF Symbols；几套混用 |
| 字体 | 系统自带字体，不带字体文件 | 自带思源黑体 | 苹果的字体文件 |
| 图表 | 老板端网页：简单的用 CSS 画，其余用 ECharts | Chart.js | ApexCharts；在小程序里放图表 |
| 图片 | WebP 加 CDN，固定比例的占位加渐显；去背景指定可商用模型 | 云厂商的付费抠图接口（价格未取到） | rembg 默认模型；把大图直接发给手机 |

**第二轮界面稿，建议分三步做。** 这是本报告根据上面各节归纳的做法，不是某个来源的原话。

第一步，动笔前先把规范文件写出来给你过目。内容就是上一节的 36 条规则，加上浅色、深色两套具体的颜色，再加一份"该做、不该做"清单，把你说过的话都记进去：要苹果式的简约、要一点高级感的点缀、要眼睛舒服、老板端要一目了然。你逐条看，不同意的当场划掉。这一步的意义在于，之后每一轮改稿 AI 都读同一份文件，风格不会飘。

第二步，把"点缀"限定成几样具体的东西，各做一个小样给你挑，而不是整套界面出好几版。从这次查到的规则里，够格当点缀、又不违反克制的有五样（归纳）：一个强调色，只出现在主按钮的底色上；顶栏和底部结算栏的小面积毛玻璃；金额数字，用大字号、收紧的字距，变化时逐位滚动；加购成功、支付成功时一个带一点回弹的小动效；统一处理过的酒瓶图，同样的背景、同样的柔和投影。精品咖啡品牌 Blue Bottle 的 App 就是靠克制的配色加丰富的摄影撑起气质的 ([Built In](https://builtin.com/articles/inside-reimagined-blue-bottle-coffee-mobile-app))。

第三步，三端一起画，客人端这次补上。客人端小程序画四张：酒单页（"工"字型）、选规格的弹层、购物车和付款、付款成功和订单状态；浅色深色各一版。店员端画吧台平板的桌台页和点单页，深色为主。老板端画手机首页。**客人端的稿子有一条特殊纪律：只用上一节表里"能做"的效果。** 界面稿是网页，网页能做的比小程序多，稿子上很容易画出小程序做不出来的东西，你点了头、开发却实现不了，是最伤的返工（推断）。凡是要真机验证才知道行不行的效果，比如毛玻璃，稿子上要标出来，并同时给出退成实色的样子。看稿时找一个暗一点的环境，把手机亮度调到平时在店里的样子再看；"看着舒服"这类感受，在真机上比在电脑上可靠（经验判断，没有引用来源）。

**开工前请何吉团队用真机做四个小试验**，因为整套推荐都没有实测过。一是在一台中低端安卓手机和一台 iPhone 上，用 uni-app 加 Wot UI 第 2 版做一个带毛玻璃导航、大圆角卡片、深色主题的点单页，看滚动流不流畅、毛玻璃正不正常。二是验证小程序"强制深色"时，页面背景、下拉区域、胶囊按钮周围有没有露出浅色。三是确认店员自带手机的最低系统版本，它决定网页端能用哪种样式工具。四是用同一组设计数值，分别给 Vant 4 和 Wot UI 第 2 版换一轮皮肤，看两端能一致到什么程度。另外一件和界面有关的小事：桌上的二维码要印成深色码配浅色底，并在店里暗处实测能不能扫；这来自海外厂商博客的建议，仅搜索摘要 ([GoTab](https://gotab.com/latest/qr-menu-recommendations-to-make-your-menus-pop-and-satisfy-your-guests))，它和界面用深色并不矛盾。

## 结论

这轮调研改变了三个认识。第一，"高级感"和"做得出来"在这个项目里不冲突，反而是同一个答案。苹果的规范说玻璃只给导航层用，研究说深色下小字难读、要用大字和高对比去补，微信说动画只动位置和透明度、大面积模糊有风险，三条从不同方向来的约束，落点都是"少而准"。克制既是苹果式的审美，也是小程序里唯一稳妥的工程路线。

第二，风险最大的地方不在选哪个库，而在"稿子的能力比成品强"。界面稿是网页，客人端是小程序；规范文件里那份"小程序做不了"的清单，和颜色、字号同样重要。第三，许可证是会变的。这一轮就碰到了五例中途变卦或暗藏条件的：uview-plus 改付费、PrimeVue 改商业许可、Remix Icon 换自定义许可、ApexCharts 改成按营收分级、转售要另买授权的双许可证，rembg 的默认模型只许非商用。对策不是不用开源件，而是把自己的设计数值握在手里：皮肤是我们的，哪天要换库，换的只是底下的零件；开工那天再把选定的每个库的许可证对一遍。

## 请你核对的决定

每条只需要回"行"或"不行"。"不这么选会怎样"一栏写的是另一个选择的代价。

| 编号 | 要定的事 | 建议 | 不这么选会怎样 |
| --- | --- | --- | --- |
| | **做稿的办法** | | |
| 1 | 界面稿用什么做 | 继续让 AI 直接写网页稿，不改用 Figma 这类设计工具 | 得有人会用画布工具；v0、Lovable 这类出的代码和已定技术对不上，也不出小程序 |
| 2 | 第二轮动笔前要不要先写规范文件 | 要。先写一份含数值和"该做、不该做"的规范文件，你过目后再画 | AI 每一轮的风格会飘，公开抱怨最多的就是这个；代价是多等一步 |
| 3 | 规范文件用什么格式 | 用 Google 开源的 DESIGN.md 格式，当成我们自己的文件维护 | 换成普通的样式变量文件加说明也行，少了自动查对比度；DESIGN.md 还是早期版本，格式变了要跟着改 |
| 4 | 要不要加"反套路"自动检查 | 要，装 Impeccable，每次改稿后跑一遍 | 只能靠你肉眼把关"像不像 AI 做的" |
| 5 | 要不要用 Claude Design 辅助比方向 | 可以用，不当主线 | 不用也不影响；用的话要接受额度消耗快，且何吉团队打不开它的链接 |
| 6 | 你怎么看稿、提意见 | 在 iPhone、iPad 上开链接，截图圈出来发回；先试一次画布的评论功能在手机上好不好用 | 换别的批注工具：多数只支持电脑，或要另外注册账号 |
| 7 | 稿子怎么给何吉团队 | 发打包好的网页稿、规范文件、状态清单；稿子里不引用海外字体和脚本 | 发 claude.ai 或 Vercel 默认域名的链接，国内很可能打不开或很卡 |
| | **风格和规则** | | |
| 8 | 36 条规则当不当规范的初稿 | 当。你过一遍，不同意的划掉 | 没有统一标准，"高级感"每一轮都要重新争 |
| 9 | "点缀"的范围 | 限定为五样：一个强调色、顶栏和底部结算栏的小面积毛玻璃、金额数字、加购和支付成功的小动效、统一处理的酒瓶图 | 到处加效果：苹果的规范和专家评测都把这当成显乱、看不清的原因；小程序里也容易卡 |
| 10 | 深色浅色怎么分 | 吧台平板默认深色，可按设备切换；老板端跟随手机系统；客人端浅深各画一版，暗处真机比过再定 | 全部深色：研究显示深色下小字更难读。全部浅色：暗店里一块大白屏刺眼、破坏氛围（厂商和常识的说法，没有实验） |
| 11 | "像苹果"做到什么程度 | 学原则和数字，不做成像苹果官方出品；不用苹果的字体文件、SF Symbols、官方设计套件 | 超出苹果的许可范围；苹果的商标指南不许第三方模仿其有辨识度的网站设计和字体 |
| 12 | 字体 | 不带任何字体文件，用手机自带的字体 | 想让所有手机上看着完全一样，就得自带思源黑体这类开源字体，小程序里加载有额外限制 |
| 13 | 客人端小程序接受哪些限制 | 接受三条：页面切换只有从右往左；不做酒水图跨页飞入；毛玻璃只在小面积的固定位置 | 不接受就得开 Skyline：uni-app 没有官方支持说明，社区反馈问题多，毛玻璃和阴影反而更受限 |
| | **组件库和资源** | | |
| 14 | 小程序组件库 | Wot UI 第 2 版；备选腾讯的 TDesign uni-app 版；撤掉 uview-plus | 换 TDesign：没有数字键盘，强制深色要自己验证。继续用 uview-plus：授权说法前后矛盾，以后可能再变 |
| 15 | 店员端、老板端网页的组件库 | Vant 4，加自己写的招牌零件 | 换 Konsta UI：现成就像 iOS，但缺数字键盘和选择器，是个人主导的项目，对旧手机浏览器有门槛 |
| 16 | 零件是用现成的还是自己写 | 混着来：弹层、键盘、选择器用现成库；决定长相的十来个零件自己写 | 全用现成库：只能改到"干净"，改不出苹果的特征。全部自己写：交互零件难写对，小程序端没有可借力的底座 |
| 17 | 店员端、老板端要不要改成和小程序共用一套代码 | 不改，保持已定的 Vue 3 网页 | 改了只用维护一套零件，但平板大屏布局和图表、打印的接入不如原方案灵活；这是改方向 |
| 18 | 图标 | 选一套用到底。建议 Tabler（酒水图标分得最细），备选 Lucide（更新最勤）；这是本报告的判断，可以在样稿里各放一版再定 | 几套混用：线条粗细不一，立刻显得不讲究 |
| 19 | 网页动效库 | Vue 自带过渡、AutoAnimate、Motion for Vue；不引 GSAP | 用 GSAP 也合规，但它不是开源许可证，条款可以被单方修改 |
| 20 | 图表 | 老板端简单的图直接用 CSS 画，其余用 ECharts；不用 ApexCharts | 用 ApexCharts：按条款，卖给多家店的产品很可能要另买授权，价格不公开 |
| 21 | 酒瓶图怎么处理 | 统一成 WebP 放 CDN；去背景时必须指定可商用的模型；抠完人工抽查 | 用工具的默认设置：默认模型只许非商用，会给商业图库留下授权问题 |
| | **要你或何吉团队给信息、动手的事** | | |
| 22 | 店员用自己的旧手机也要能用吗 | 请定一个最低系统版本，例如 iPhone 的 iOS 16.4 及以上；吧台平板的型号也请告知 | 不定：网页端的样式工具选不了，旧手机上可能样式错乱 |
| 23 | 开工前要不要做四个真机小试验 | 要，请何吉团队做，中低端安卓和 iPhone 各一台 | 毛玻璃卡不卡、强制深色露不露白边，要到开发中途才知道 |
| 24 | "要避开"的清单要不要转给何吉团队 | 要：uview-plus、PrimeVue 第 5 版、ApexCharts、rembg 默认模型、苹果的字体和图标、Skyline | 他们按习惯选库，可能把有授权问题的东西带进来 |
