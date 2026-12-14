# mc — Forge 1.20.1 接入层 + 逻辑层

一个源码树、一个 jar。**规则在 `src/main/java/mahjong/{core,ai,game}`**（纯 Java，不依赖 Forge），
接入层在 `src/main/java/mahjong/mc/`。逻辑层怎么单独跑自检，见 [`../逻辑层说明.md`](../逻辑层说明.md)。

## v0.9.3.1 · 村民与女仆的桌边互动 · Forge 1.20.1

**使用 mahjong-0.9.3.1.jar 替换旧包。协议沿用 v0.9.3 的 12。** 沿用直接点击桌面手牌和听牌提示。无须安装女仆模组也能与村民互动。有 Touhou Little Maid 时，先把女仆的工作模式设为「打麻将」。

入座后按 **K** 直接互动，轮到自己出牌时也能点右上角的「互动」。发送、按 Esc 或点「返回牌局」都能继续点桌上的牌，出牌计时照常进行。**O** 打开牌桌，原先的 M 绑定不再沿用。两个键都可以在按键设置里调整。

[自己回合的互动菜单](docs/v0931-turn.png) · [换肤后继续出牌](docs/v0931-resume.png) · [女仆挥手](docs/v093-wave.png) · [村民回应](docs/v093-villager.png) · [双手庆祝](docs/v093-win.png) · [实现及兼容说明](docs/村民与女仆互动方案.md)

## v0.9.1 · 听牌提示 · Forge 1.20.1

将旧版替换为 `mahjong-0.9.1.jar`。客户端和服务端建议使用同一版本，每个 mods 目录只保留一个麻将模组。网络协议仍为 11。沿用[无选牌栏版](docs/v090-table-only.png)的桌面点牌，默认只需第一人称左键点自己面前的牌。碰、杠、胡、过仍有独立按钮。Esc 收起后，本轮按 M 可恢复操作。需要旧版按钮时可设置客户端 JVM 参数 `-Dmahjong.pick=off`。

- **出牌前**　轮到你且能听牌时，移动鼠标即可查看[打出这张牌后能胡哪些牌](docs/v091-preview.png)。只预览，不自动出牌。
- **出牌后**　[已听提示](docs/v091-waiting.png)在等其他人行动时保留，随公开牌变化更新。红色 ×0 表示这种牌已经全部可见。
- **未见数**　每种牌从 4 张里扣除自己手牌、自己的副露及暗杠、全桌牌河和其他人的公开副露。预览中的弃牌按进入牌河计算。未见的牌可能在对手手中，无法据此确定牌墙里的实际数量。能否胡牌由服务端规则判定。

[WaitHints](src/main/java/mahjong/mc/link/WaitHints.java) 使用本家视角的快照与原有判和逻辑计算普通牌型、七对及碰杠后的听口。[WaitDisplay](src/main/java/mahjong/mc/client/WaitDisplay.java) 按牌桌、会话、局号、事件序号、座位和手牌版本缓存。未同步、发牌、旁观及结算时不产生新提示。[LinkTest](src/main/java/mahjong/mc/link/LinkTest.java) 在完整对局每一步验证四个座位的听口及未见数。

## v0.9.0-table-only · 去掉选牌栏的试玩版

[实现记录与截图](docs/第一人称渲染流程.md)保留了从双入口切换到桌面直接点牌的改动，便于和下方早期 v0.9.0 作对比。

## v0.9.0 · 第一人称点牌 · Forge 1.20.1

将原有麻将模组替换为 `mahjong-0.9.0.jar`，联机时建议两端使用同一版本。网络协议仍为 11，沿用旧桌和单桌皮肤设置。

轮到你出牌、选牌栏自动展开后，把鼠标移到桌上自己的立牌。牌会抬起，底栏同步标出对应牌位，并显示将打出的牌名。**左键单击立即打出**。原有底栏牌面始终保留，两种操作随时可换。碰、杠、胡、过仍用原按钮。按 Esc 收起，本轮仍需操作时按 M 重新打开。

桌面点牌限第一人称正对牌桌时使用。第三人称、牌被界面挡住或未完成同步时，请使用底栏或等同步完成。若希望只保留原操作，可添加客户端 JVM 参数 `-Dmahjong.pick=off`。

[点牌实拍](docs/v090-pick.png) · [第一人称渲染和选牌流程](docs/第一人称渲染流程.md)

## v0.8.1 · 中式牌桌 · Forge 1.20.1

**安装与旧存档**　将客户端和服务端一起升级到 `mahjong-0.8.1.jar`，每个 mods 目录只保留一份麻将模组。协议版本为 11。新桌长宽各 4 格，桌布高 0.96 格，外沿最高 1 格，占地比 5×5 少 36%。旧桌保留 5×5、原座位和已有的皮肤选择，同时获得新纹样。需要缩小旧桌时，请在散桌后拆除重放，再为新桌指定皮肤。

**单桌设置**　单机房主或权限等级至少为 2 的 OP 主手拿刷子右键任意桌块，或者瞄准后输入 `/mahjong style`。在[设置界面](docs/v081-release-style-panel.png)分别选择桌面和麻将牌，点「保存本桌外观」。选择「跟随玩家个人偏好」可恢复使用各玩家的 `/mahjongskin` 配色。[相邻两桌实机效果](docs/v081-release-style-pair.png)

| 主题与实机俯视图 | 桌面细节 | 个人桌面命令 |
|---|---|---|
| [松烟青](docs/v081-release-top-jade.png) | 红木框、松绿绒面、如意云头 | `/mahjongskin table rosewood` |
| [雨过天青](docs/v081-release-top-blue.png) | 乌木框、蓝灰绒面、冰裂纹和折枝梅 | `/mahjongskin table ebony` |
| [绛云红](docs/v081-release-top-amber.png) | 胡桃木框、枣红绒面、海水江崖 | `/mahjongskin table walnut` |

三套桌面各有一张 2048×2048 材质。四方风位采用八角嵌片图案，牌河仅保留定位角线。木框顶面绘制回纹，铜条和桌沿用立体断面。[侧面实拍](docs/v081-release-furniture.png) · [第一人称实拍](docs/v081-release-middle.png) · [第一人称坐标换算](docs/第一人称渲染流程.md)

开发时用 [TableSize](src/main/java/mahjong/mc/layout/TableSize.java) 区分新旧桌。主块编号为 25 或 0，对应占地分别为 4×4 和 5×5。材质生成器 [GenTableTextures](tools/GenTableTextures.java) 按[原设计](docs/v081-table-concept.html)的 500 单位构图生成桌面与配套图集，资源包替换桌面时使用 `textures/block/table_surface{,_blue,_amber}.png`。

## v0.8.1-beta.1 · 单桌外观设置 · Forge 1.20.1

联机时，客户端和服务端都换成 `mahjong-0.8.1-beta.1.jar`，移除同目录内旧版麻将模组。网络协议升级到 10。此测试版沿用 5×5 牌桌和 v0.8.0 的三套桌面与三套麻将材质。

1. 单机房主或权限等级 2 及以上的 OP 主手拿原版刷子，站在桌边直接右键桌子的任意一格。也可以瞄准牌桌输入 `/mahjong style`。无需入座。
2. 在[外观设置](docs/v081-style-panel.png)里核对桌子主块坐标，分别选牌桌和麻将牌。左侧预览配色，金框标明选项。选择第一项时，另一列会使用当前预览值。取消或 Esc 放弃修改。
3. 点「保存本桌外观」。附近玩家会收到该桌样式，后进来的玩家随区块加载获得同一设置。[两桌实机对照](docs/v081-style-pair.png)里，左桌使用个人偏好，右桌是乌木藏蓝搭配琥珀牌。
4. 选择「跟随玩家个人偏好」并保存，可撤销本桌指定样式。旧桌与新放置的桌子默认沿用玩家自己的 `/mahjongskin` 偏好。设置随桌子主块写入存档，重启保留，拆除后重新放置的桌子恢复默认。

服务器在提交时重新检查管理员权限、距离、牌桌会话和原外观。若另一位管理员已经改过外观，请重新打开面板。原版空手右键和潜行右键的牌桌交互保持不变。

开发验收只在临时测试世界运行。使用 `.shot` 与 `.style-scan` 自动摆放两桌、右键刷子、通过命令重复打开面板并验证保存、取消和恢复偏好。重启同一个测试存档时使用 `.shot` 与 `.style-reload` 检查持久化，搜索日志中的 `style-test`。

## v0.8.0 · Forge 1.20.1 · 2026-12-13

用 `mahjong-0.8.0.jar` 替换 mods 里的旧版麻将模组。沿用协议 9、出牌操作和存档格式。手臂动画的实现和调试方法见 [第一人称渲染流程（v0.7.1 / v0.7.2）](docs/第一人称渲染流程.md)。

### 看效果

- [牌面近景](docs/v080-engraving.png) · 牌身分为浅色面层和彩色背层，四角和前后边缘倒角。34 种牌面按图案开孔，彩色图案下沉 0.0014 格，两层深浅不同的遮罩模拟槽壁。斜看悬停的牌时最容易看到内缘和视差。淡出期间和底部选牌栏使用完整平面图，避免透明层重叠或小字缺笔。
- [红木桌侧面](docs/v080-table.png) · 桌边做了内凹铜条和倒角，下方增加牙板、横撑、桌腿收分和脚套。手牌、牌墙底层、牌河、副露及庄牌下方都有局部接触阴影。
- [乌木藏蓝与青花](docs/v080-blue.png) · 四个风位嵌入桌布。红金色立体「庄」牌放在庄家手牌左侧，按当前牌局的庄家座位定位，不占手牌位置。
- [胡桃酒红与琥珀牌背](docs/v080-amber.png) · 桌面和麻将可以分别切换，三套桌面和三套牌共九种搭配。

### 在聊天栏换皮肤

输入 `/mahjongskin` 查看当前组合。下表两列命令可独立使用，立即生效。选择保存在本机实例的 `config/mahjong-skins.properties`，联机时每位玩家可以自己选。

| 配色 | 牌桌命令 | 麻将命令 |
|---|---|---|
| 红木松绿 / 青玉（默认） | `/mahjongskin table rosewood` | `/mahjongskin tile jade` |
| 乌木藏蓝 / 青花 | `/mahjongskin table ebony` | `/mahjongskin tile blue` |
| 胡桃酒红 / 琥珀 | `/mahjongskin table walnut` | `/mahjongskin tile amber` |

如需对比效果，在客户端 JVM 参数中使用 `-Dmahjong.engraving=off` 关闭牌面凹刻，或 `-Dmahjong.shadows=off` 关闭局部接触阴影。移除参数并重启即可恢复。

开发验收时，在隔离的自动对局目录里增加 `.finish-scan`，配合 `.shot`、`.idle`、`.click`、`.arm-scan` 拍摄桌体、凹刻近景和换肤对照图。贴图生成器 [GenTableTextures](tools/GenTableTextures.java) 输出三份 2048 × 2048 图集，槽位由 [TileAtlas](src/main/java/mahjong/mc/layout/TileAtlas.java) 定义。

### 后续计划

- **v0.9.0 沉浸式玩法** · 直接点选 3D 牌、AI 性格、村民和女仆互动、听牌提示、牌局记录与复盘、规则与视觉效果配置。
- **v1.0.0 正式版** · 整理服务端架构，测试多桌压力、多人长期运行、断线和重启恢复、分辨率适配、光影与常用模组兼容性，提供正式配置界面。

## v0.7.2 · Forge 1.20.1 · 2026-12-13

用 mahjong-0.7.2.jar 替换旧版，保留原有的操作、出牌节奏和协议 9。

- 第一人称手臂从肩到手腕使用连续网格，肘部通过四段弧面连接。转腕角度沿手臂逐渐变化，皮肤和袖层共用同一条弯曲路径。
- 在 v0.7.1 的开发截图流程中启用 .arm-scan，会额外生成 mahjong-elbow.png 和 mahjong-return.png。前者为弯肘侧面放大图，后者为正常视角的收手动作。正常游戏不会切换到检查视角。

## v0.7.1 · Forge 1.20.1 · 2026-12-13

把 `mahjong-0.7.1.jar` 放进 `mods`，同一目录只保留一份麻将模组。沿用 v0.7.0 的协议 9、规则、按键和存档格式。

- 鼠标停在可出的牌上时，桌上的对应牌在 100 毫秒内抬起 0.031 格、倾斜 5° 并提亮。左右手分区，中间两格优先沿用当前手，首次从中间进入时跟随玩家惯用手。
- 点击后落手，收到出牌确认再提牌、回带、前送和收手。正常约 0.64 秒，网络延迟时在抓取位置等待确认。摸牌时右手在手牌带接牌，碰杠和胡牌推倒使用双手。
- 肘部弯曲和腕部转动跟随动作，左右手分别读取皮肤和袖层开关，支持宽臂和细臂。视角转离牌桌后收手，无镜头震动。
- 客户端 JVM 参数可单独设置 `-Dmahjong.arm=off`（保留原版手）、`-Dmahjong.hover=off`（关闭悬停抬牌）、`-Dmahjong.shadows=off`（关闭新增接触阴影）。默认 `interact`，`-Dmahjong.arm=world` 让面向桌子的第一人称常驻桌边手臂。
- 开发验收时，在已有 `.shot`、`.idle`、`.click` 的运行目录增加 `.arm-scan`，可在自动出牌前依次拍摄左端、右端和中间的悬停效果。

## v0.7.0 · Forge 1.20.1 · 2026-12-13

联机请将客户端和服务端一起换为 `mahjong-0.7.0.jar`，网络协议为 9。每个 mods 目录只保留一份麻将模组。

- **v0.6.1 稳定性**　跨桌排队转正前核对座位，入座时退出其他队列，按桌子归属退款。区块票以主块为所有者。新放的桌子独立洗牌。离座和切换维度会清理个人视图，公开事件隐藏摸牌和暗杠牌种。
- **v0.7.0 表现**　牌按固定尺寸翻转，手牌自动收拢，碰杠依次落桌，胡牌绕底棱逐张推倒。点击同种牌时记住具体位置，确认后手和牌共用运动轨迹。骰子分别滚动、弹跳和停稳。原有操作键位不变。
- **声音**　7 类事件共 11 个原创合成音效，随包提供。可用 JVM 参数 `-Dmahjong.sound=off` 关闭。
- **联机同步**　操作绑定桌子会话、局号和动作序号。手牌、公开桌面、可执行操作对齐后才开放输入。

## 版本记录

> **v0.6.0（2026-12-09）**：**第一人称手臂收口**。默认 `interact`：平时不画世界手臂，
> 用原版第一人称手（相机空间、跟视角，转头不会看到“飘在桌上”的手）；只有输入层打开
> （选牌）或点击出牌的三段动画还在播时，才取消原版手、画世界手臂（桌沿 REST → 悬停牌上方
> → 抓/前送/回位）。`-Dmahjong.arm=world|on` 回退旧的“坐下就一直画”，`off` 完全关闭。
> 实机第 11 局选牌/出牌正常；自检 4302 不变（只改客户端渲染判定）；`mahjong-0.6.0.jar`。
>
> **v0.5.32（2026-12-09）**：**牌墙/牌河朝向 + 桌腿贴图修复**。`TileGeo` 的平放牌局部半宽
> 改用 `min/max(hx,hz)` —— 以前 `faceDir=0/2` 时整张牌转 90°，牌墙四面横躺、17 墩
> 互相压进 0.044 格，东/西牌河也横躺；`faceDir` 修回朝桌心（`(seat+2)&3`，萬朝自己，
> 读正）。牌河列距加
> **6 mm 缝**（`RIVER_COL_STEP`，桌面格位线 / 金框同步重生成）。桌腿底 0.070 → 0.057，
> 脚箍补**顶面盖板**；腿 UV 改成 `u=绕腿周长 / v=高度`，木纹竖直、接缝藏内角。
> 布局自检 159 → **223**，总自检 **4302**；`mahjong-0.5.32.jar`；新增
> `docs/table-render-leg.png` 与更新的 `docs/table-render-seat.png`。
>
> **v0.5.30（2026-12-08）**：**计分模式也计杠分** —— 人机 / 只记分桌的**明杠、补杠 +4**、
> **暗杠 +12**（与真钱杠款同额），杠成立时**立即**计入本局得分；计分模式没有账本，
> 流局 / 中止不退回。**真钱模式不变**（账本 → 和牌兑现 → 流局作废）。规则 42 按 Q24 修订；
> `SelfTest [30]` 8 条断言；逻辑自检 898 → 906。
>
> **v0.5.29（2026-12-07）**：**出牌时桌边的女仆 / 村民会说话**（头顶气泡，不进聊天栏）。
> 服务端 `mc/mob/MobChat`：每 tick 看 `game.actions()` 的增量，只认真人 `DISCARD`；70% 概率，
> 桌子 2.4 s / 同一个生物 5 s 两道冷却；说完让那只生物 head+body 转向出牌者 **3 秒**（60 tick，
> 每 tick 在 `LevelTickEvent.END` 重写，压住 `setNoAi` 定格之后的回抽）。客户端
> `mc/client/ClientBubbles`：`RenderGuiEvent.Post` 里把头顶坐标手工投到屏幕，屏幕空间画气泡
> （淡入 160 ms / 存活 3.6 s / 淡出 360 ms；最远 42 格，同屏最多 5 条，随距离 0.75–1.15 倍）。
> 新 S2C `ClientboundMobBubble`（`entityId`/`style`/`text`），**协议 6 → 7 —— 客户端和服务端
> 必须一起换**。自检 4230 不变；气泡**没有离线断言**（服务端随机 + 客户端渲染），只有实机 ——
> 2026-12-06 的录制里拍到了女仆「别急，慢慢想，我等你。」，`docs/bubble-maid-2026-12-06.png`。
> 顺手修掉 `mods.toml` 的版本号漂移（0.5.27 → 0.5.29）；`gradlew build` →
> `mahjong-0.5.29.jar`（2.63 MB）。开发日志 §58。
>
> **v0.5.28（2026-12-05）**：**桌体在游戏里能看见了 + 离线渲染器 + 上下两色 + 钱包退款修复**。
> `TableRenderer` 的木料 / 金料 UV 起点从写死的 `0.5` 改成 `TileAtlas.WOOD_X / ATLAS`（= 0.25）：
> 图集扩到 2048² 后这个数没跟着改，木料采到 (1024,0) 的透明区，`entityCutoutNoCull` 把整张
> 桌体当镂空扔掉（表现：只剩一张绿纸浮在空中）。新 `tools/RenderTable.java` + `render-table.bat`：
> 透视相机 + 逐像素 z-buffer 的离线渲染，桌体 / 136 张牌 / 骰子全用真图集 → `docs/table-render*.png`。
> 桌体拆成上下两色：台面侧板 / 凸边 = 紫檀，底座 / 桌腿 / 束腰 = 深胡桃
> （`TableParts.Kind.WOOD_BASE`，图集 (576,0) 多一块 64² 底座木料）。
> 钱包：`giveEscrow` 以前只往"第一个钱包"里塞、塞不下就发新的，坐/离一局就多一个空钱包；
> 改成先填满背包里所有钱包、全满了才发新的。自检 4230 全绿；`gradlew build` →
> `mahjong-0.5.28.jar`。
>
> **v0.5.27（2026-12-04）**：**GUI 牌面高清 + TLM「打麻将」工作模式**。
> `ui.png` 256²/32×44 → **1024²/128×176（1:1）**；`UiKit.tileIcon` 读 GUI 图集（无 mipmap），
> 选牌 / HUD / M 全部生效（`ui.png` 912 KB，jar 2.60 MB）。新 `src/tlm/java`：
> `@LittleMaidExtension` + `IMaidTask` 注册 `mahjong:mahjong`；`MobSeats` 只吸该工作模式的
> 女仆（idle 负例不绑、任务切走释放）。轻量实例 47.4.28 + TLM 1.5.3：正例 3/3、负例 2/2、
> 重启 3/3；自检 **4230**；`gradlew build` → `mahjong-0.5.27.jar`。TLM jar 放
> `libs/touhoulittlemaid-1.5.3.jar` 才编译 `src/tlm/java`；不放仍能构建，只是没有此模式。
>
> **v0.5.26（2026-12-04）**：**G —— 女仆/村民在筹备期最后 10 秒寻路入座**。
> 新 `mc/mob/MobSeats`：TLM 女仆按注册名识别（不引 TLM 编译依赖），原版村民 `instanceof Villager`；
> `TableDriver.lobbyRemaining` 提供 10 秒窗口；到座后 `setNoAi` 定格 / 免伤 / 防推；真人顶座、
> 拆桌、关桌释放；实体 `mahjong:seat` 标记 + `EntityJoinLevelEvent` 重启恢复；`TableBlock`
> 声明寻路 `BLOCKED`，修掉"卡桌角"。专用服务端 `.mob-test` / `.mob-test-cross` /
> `.mob-restore-test` 全 PASS；自检 **4230**；`gradlew build` → `mahjong-0.5.26.jar`。
> **同时修 E1**：`TableStore` 按 `Table.version()` 标脏，真实 `mahjong_tables.dat` 现在会写座位/局号/钱包。
> **2026-12-04 晚补验**：正式客户端（Forge 47.4.22 + TLM 1.5.3）女仆「博丽灵梦」3/3 到座 +
> 同世界重启 3/3；E1 正常写盘 4 座位 / hand=1 / phase=RUNNING；见 `docs/verify-2026-12-04.md`。
>
> **v0.5.25（2026-12-04）**：**B/C —— 玉石牌面 + 卡通鱼 + 牌桌细节**。新 `tools/TileArt.java`
> 把 34 面画成青玉（渐变 / 石纹 / 抛光 / 凹刻，每张牌用 kind 做种子）；**条 = 竖着的卡通鱼**
> （圆头、大眼、咧嘴带牙、背鳍/胸鳍、分叉长尾），**排法完全按饼 `PIPS`**（3 斜、5 2-1-2、
> 6 2×3、7 3-2-2、8 2-2-2-2、9 3×3）；7/8/9 饼半径按张数缩；白=空框蓝边 88×128；
> 牌背=玉璧方孔 + 双金框 + 四角镜像云纹（实测对称 1/255）；桌面 2px 格位线 / 牌河金框 /
> 三条金线 / 中央玉璧 / 四角如意云 / 可平铺木料；骰子 0.17 → 0.116 格。
> 验收 `docs/tiles-faces.png` / `docs/tiles-24x33.png` / `docs/ui-v0525-*.png`；
> 自检 **4224**；`gradlew build` → `mahjong-0.5.25.jar`（1.78 MB）。见 [`../进度总结-2026-12-04.md`](../进度总结-2026-12-04.md)。
> **v0.5.18（2026-12-03）**：**手臂按皮肤模型渲染** —— 按 `player.getModelName()` 选
> **slim 3×12×3 / wide 4×12×4**（以前固定 4×12×4，slim 皮肤整块 UV 错一列，袖口/手的位置都不对）；
> 从肩画到指尖（12 px UV 与 0.75 格 1:1）；`ARM_SCALE` 0.52 → **1.0（原版比例）**。
> 出牌超时 **15 → 40 秒**（`-Dmahjong.discardSeconds`）。全源码 `javac` 通过，`gradlew build` 待跑。
> **v0.5.15（2026-12-02）**：**D5 座位视角锁** —— 坐下后位置 + 视线都锁在座位
> （朝桌心、低头 31.6°）；刚坐下/换座 0.5 秒平滑转过去，之后每 tick 拉回；
> `-Dmahjong.seatView=off` 只锁位置、视角自由。`AnimTest` 103 → **108**。
> **v0.5.14（2026-12-02）**：**P2.4b 和牌推倒** —— 纯 Java `PushMotion`（起止尺寸/朝向不同）；
> 赢家整手 40ms 错峰从立到平（14 张 + 220ms ≈ 0.74s），`pending` 补未开始的立牌、`hidden` 扣平牌终点，
> 和牌张最后倒；**结算面板延迟 1.5 秒**再弹（否则整手被面板盖住），输入层在局末先关掉。
> `AnimTest` 91 → **103**。`autotest-client` PASS。
> **v0.5.13（2026-12-02）**：**P2.4a 点击出牌** —— 输入层按钮先 `ArmRenderer.startThrow`
> 再发包；纯 Java `ArmThrow` 三段（抓 120ms / 前送 160ms / 回 400ms，共 0.68s），手落到牌心 →
> 朝桌心 0.18 格 → 回 REST；牌仍走 `DISCARD` 事件的飞行动画。`AnimTest` 82 → **91**。
> **v0.5.12（2026-12-02）**：**P2.2 REST + P2.3 悬停** —— 手改搭**桌沿最右、手牌带外侧**
> （`ARM_REST_ALONG=-0.95`、浅前探 0.33、臂长 0.725，中间手牌完全让开）；**只画靠手的一段**
> （REST 0.38 / 悬停 0.18、横截面 0.52）；输入层 hover → 3D **同名牌** + 0.15 秒指数平滑，
> 手停在牌**上方 0.20 格**（不压牌面）；
> **3D 手牌顺序翻正**（数组第 0 张在左、摸牌位在最右，和 HUD 同向）。`AnimTest` 58 → **82**。
> 见 [`docs/开发日志.md`](docs/开发日志.md) §37；
> 截图 [`ui-p2-arm-rest.png`](docs/ui-p2-arm-rest.png) / [`ui-p2-arm-closeup.png`](docs/ui-p2-arm-closeup.png)
> （hover 0.20 版截图待重拍）。
> **v0.5.11（2026-12-02）**：**P2.2 手臂第一版**（世界坐标 4×12×4 直臂，坐下就画：桌沿 REST /
> 输入层手牌带；横截面 0.65）+ **牌局进行中禁止拆桌**（`RUNNING` / `SETTLING` 挖不动、拆了弹回、
> 不掉落）。见 [`docs/开发日志.md`](docs/开发日志.md) §35 / §36。
> **v0.5.9（2026-12-01）**：**C1 牌动画第一版** —— `Table` 里 8 条事件环 + `animSeq` 随公开视图下发；
> 新纯 Java 包 `mc/anim`（`Animator` 拿前后两份牌位 diff + 事件定语义，背压走 snap）；
> 摸/打/碰/杠不再瞬移；**坐下锁定位置**（不能走/跳，离桌解锁）；`AnimTest` 33 项。
> 方案见 [`../动画方案.md`](../动画方案.md)。手臂（P2）与音效（P3）未做。
> **2026-12-02（v0.5.9 之后）**：**C2 收口** —— 杠补牌的缺口画在**尾端**（`wallTailDrawn`），
> `DRAW_KONG` 从上一帧最后一张墙牌起飞；布局 150、动画 58。见 [`docs/开发日志.md`](docs/开发日志.md) §33。
> **2026-12-02（v0.5.9 之后）**：**P2.1 直臂瞄准** —— 纯 Java `ArmRig`（MC 的一根 4×12×4，没有肘；
> A 方案：肩点沿桌边侧移 ≤0.70），四座位 × 14 格 56/56、指尖误差 0.0000；`AnimTest [A9]` 19 项。
> 见 [`docs/开发日志.md`](docs/开发日志.md) §34。
> **2026-12-02（v0.5.10 之后）**：**P2.2 手臂进游戏（第一版）** —— 世界坐标 `ArmRenderer`
> （`AFTER_ENTITIES` + `RenderHandEvent` cancel + 自己拿 bufferSource 并 flush）；
> **坐下就画**（平时桌沿、输入层手牌带），横截面 `ARM_SCALE=0.65`（指尖仍在牌心）。
> REST 版截图已删待重拍；hover/点击未做。见 [`docs/开发日志.md`](docs/开发日志.md) §35。
> **v0.5.8（2026-12-01）**：**V2 真断线重连** —— `autotest-v2.bat`（专用服务端 + 1 客户端）：
> 坐下 → 第 1 局 RUNNING → `/mahjong vkick` 服务端踢线 → 客户端 4 秒后重连 → 回到东座、牌局还在。
> 开发钩子 `.v2-kick`（踢线命令开关）/ `.v2-table`（服务端自己摆桌）/ `.v2-stop`（停服）。
> **v0.5.7（2026-12-01）**：**V3 / V4 真客户端脚本** —— `autotest-v.bat afk|late`：
> 坐下不动 → 40 秒判离桌 → 退款（PASS）；演示局中坐下 → 排队 → 局末上桌 → 下一局开打（PASS）。
> 报告 `run\vtest-report.txt`；顺带修掉"窗口失焦时单机世界暂停"导致自动验收卡住的问题。
> **v0.5.6（2026-12-01）**：**D3 座位面板** —— `J` 键 / `M` 详情「座位」；没坐下是「入座」，
> 坐下了是「离桌」（**局中两次点击**，第二次才发包）；新增 `INTENT_SIT`，服务端验
> "真的是桌子 + 8 格以内"；排队仍走局中右键 + `/mahjong info`。
> **v0.5.5（2026-12-01）**：**D6 理牌** —— `HandOrder` 纯函数在「按牌种 / 字牌优先 / 按张数」
> 之间切换，摸牌位（最后一张）永远不动；`R` 键 / `M` 面板按钮切换；顺序统一在 `ClientHands`
> 入口应用，HUD / 输入层 / 平面图 / 3D 手牌共用一份。布局自检 111 → **127**。
> **v0.5.4（2026-12-01）**：**E1 持久化** —— `TableNbt` 把座位 / 模式 / 庄家 / 局号 / 骰子 / 钱包
> 写进 `SavedData`，开服 `restoreSeats` 重建 `SEATED` + `PendingStore`；局中保存的那局按
> "本局作废、押注退回"恢复；恢复后未登录者 5 分钟宽限。同轮收口 **N1**（局中潜行右键先确认）、
> **S4**（爆炸/命令拆桌清整桌）、**S5**（`RIM` 反推）、**S7**（AI 不再守死听）；
> 自检 **856**，服务端自动验收 **66 项**（含 NBT 往返 / 局中快照 / 重启重放）。
> **v0.5.3（2026-12-01）**：**D4 结算面板** —— 结算（收/付/应付/番种明细/截断说明）进公开视图
> NBT，`TableSettlementScreen` 局末自动摊开；真钱桌三列「收/付/净」，记分桌显示本局得分。
> **v0.5.2（2026-12-01）**：驱动层搬出 `ServerTables` —— 座位 / 筹备期 / 36b / 33b / 队列 /
> 三种超时 / 退款事件进纯 Java `game/TableDriver`（注入时钟与 `Players`），`ServerTables`
> 1,627 → 1,217 行；座位键改成「维度 + 坐标」；新 `test-driver.bat` 123 项。
> 自动验收：`autotest-server.bat`（66 项，不开窗口）+ `autotest-client.bat`（真窗口，代码替玩家点按钮）。
> **v0.5.1（2026-11-30 夜）**：P0-a 五条 —— 动作校验 / options 只发当事人 / 局间入座重新确认 /
> 钱包写直达 / 发牌门收敛到 `beginHand()`；自检 369→652、接缝 508→3038。
> **v0.5.0（2026-11-30）**：P0 资金/桌子安全 + D0/D1（HUD + 透明输入层 + `M` 详情）；
> 开牌阶段（骰子+发牌）服务端禁止动作。V1 四人真钱未通过（16G 内存）。
> **v0.3.0（2026-11-26）**：牌桌 + 136 张牌 + 掷骰开牌 + 发牌动画（视觉层）。
> 进度、踩过的坑、下一步 → **[`docs/开发日志.md`](docs/开发日志.md)**

```
mc/
├── src/main/java/mahjong/
│   ├── core/                   ⭐ 规则内核（纯 Java，零 MC 依赖）
│   ├── ai/                     ⭐ 人机决策（只吃 AiView，偷看不到别人的牌）
│   ├── game/                   ⭐ 单局状态机 + 多局层 + 驱动层
│   │   ├── TableDriver.java       ⭐ 座位 / 计时 / 队列 / 退款事件（纯 Java，注入时钟）
│   │   └── DealGate.java          开牌门（开局后压住人类动作）
│   ├── test/                   ⭐ 五套自检（906 项，test-logic.bat 跑）
│   │   └── TableDriverTest.java   驱动层 191 项（test-driver.bat 单独跑）
│   ├── mc/                     MC 接入层
│   │   ├── MahjongMod.java         Mod 入口（只做注册）
│   │   ├── block/                  方块 + 方块实体（5×5 多块）
│   │   ├── client/
│   │   │   ├── TableRenderer.java  牌桌 + 牌 + 骰子渲染器（按块分摊、按列画）
│   │   │   ├── GradientFont.java   给游戏字体刷纵向渐变
│   │   │   ├── TableSettlementScreen.java  D4：局末结算面板（番种明细 / 收付 / 余额）
│   │   │   ├── TableSeatScreen.java  D3：座位面板（入座 / 离桌，局中两次确认）
│   │   │   ├── DevAutoShot.java    开发用自动摆桌截图（run/.shot 才生效）
│   │   │   └── ClientSetup.java    客户端注册
│   │   ├── registry/               方块 / 物品 / 菜单 / 创造栏
│   │   ├── item/                   ⭐ W：麻将钱包
│   │   │   ├── WalletItem.java        9 格只收钻石；入座时清零（托管）
│   │   │   └── WalletMenu.java        原版 ChestMenu，一行 9 格
│   │   ├── command/                ⭐ B1.5：/mahjong 命令（出牌/碰/杠/胡/过/信息）
│   │   ├── server/                 ⭐ B1.1：牌局住在哪
│   │   │   ├── TableStore.java       SavedData：Map<主块坐标, Table>，一个维度一份
│   │   │   ├── TableNbt.java       ⭐ E1：牌桌的 NBT 存档格式（Table.Snapshot ↔ NBT）
│   │   │   └── ServerTables.java     驱动层的 MC 适配器：事件→聊天/钱包/包/区块（座位键=维度+坐标）
│   │   ├── wire/                   ⭐ 服务端 → 客户端的公开视图（NBT）
│   │   │   └── PublicTable.java      牌墙/牌河/副露/骰子；不含任何手牌面
│   │   ├── net/                    ⭐ B1.3：网络通道（只发"按人"的东西）
│   │   │   ├── ModNetwork.java        SimpleChannel（协议版本 3）
│   │   │   ├── ClientboundHand.java   S2C：只发"你这个座位"的牌面
│   │   │   └── ClientHands.java       客户端缓存，每个主块坐标一份
│   │   ├── link/                   ⭐ 逻辑层 → 快照的翻译器 + 接缝自检（LinkTest）
│   │   │   ├── SnapshotLink.java    GameState → TableSnapshot（按 viewer 生成、暗杠脱敏）
│   │   │   └── LinkTest.java        8 条不变量；一整局每一步都验
│   │   └── layout/                 ⭐ 纯数学，零 MC 依赖
│   │       ├── TableGeom.java       所有尺寸常量
│   │       ├── TableParts.java      牌桌本体几何（渲染器和离线预览共用这一份）
│   │       ├── PlacedTile.java      一张牌 = 一个轴对齐盒子
│   │       ├── TileAtlas.java       牌面/牌背/牌侧/骰子在图集里哪一格
│   │       ├── TableSnapshot.java   布局函数的输入
│   │       ├── Layout.java          布局函数本体（开牌墩、按座位转贴图）
│   │       ├── HandOrder.java       D6：理牌（三种显示顺序，摸牌位不动）
│   │       ├── DealPlan.java        发牌动画：53 张牌的起终点
│   │       └── LayoutTest.java      223 项自检
├── src/tlm/java/mahjong/mc/mob/tlm/  ⭐ 可选 TLM 集成（libs 里有 TLM jar 才编译）
├── libs/                               ⭐ 可选编译依赖（touhoulittlemaid-1.5.3.jar，gitignore）
├── src/main/resources/assets/mahjong/
│   ├── textures/block/          table_atlas.png 2048²（3D 牌/桌/骰子）
│   ├── textures/gui/            ui.png 1024²（面板/按钮/图标/128×176 小牌面）
│   ├── blockstates/ models/ lang/
├── tools/                      贴图生成器 / 离线预览 / 调试贴图
├── docs/                       开发日志 · 几何预览 · 游戏内实拍
└── *.bat                       各条流水线
```

## 跑

```bat
test-logic.bat          :: 逻辑层自检 906 项，零 MC 依赖（故意不带 Forge classpath）
test-driver.bat         :: 只跑驱动层 191 项（座位/计时/队列/退款事件/恢复宽限），比 test-logic 更快
test-link.bat           :: 接缝自检：布局 223 项 + 一整局每步 8 条不变量 + 每步 × 每座位选项隔离（3038 项）+ 动画 135 项
test-layout.bat         :: 只有布局 223 项（test-link 已包含，单独跑更快）
preview-table.bat       :: 等距预览桌体 -> docs/table-preview.png
preview-tiles.bat       :: 等距预览桌体 + 136 张牌（贴图版）-> docs/table-tiles-*.png
render-table.bat        :: 牌桌离线渲染（真贴图 + 透视 + 阴影）-> docs/table-render*.png
gen-textures.bat        :: 重新生成图集（桌面/木料/金料/34 牌面/牌背/牌侧/骰子）
autotest-server.bat     :: 服务端自动验收：自己放桌 + 4 个假座位打三局（含 33b），~3 分钟，不开窗口
autotest-client.bat     :: 客户端自动验收：自动入座 + 代码替玩家点输入层打完一局，~1.5 分钟
autotest-v.bat afk      :: V4：坐下不动 -> 40 秒判离桌 -> 退款（报告 run\vtest-report.txt）
autotest-v.bat late     :: V3：演示局打到一半坐下 -> 排队 -> 局末上桌 -> 下一局开打
autotest-v2.bat         :: V2：专用服务端 + 真客户端，被踢后 4 秒重连回原座位（牌局还在）
gradlew.bat build       :: 编译成 jar（mahjong-0.5.29.jar）
gradlew.bat runClient   :: 起开发客户端
```

## 自动验收（不用人点）

两条脚本，都是"启动 → 自己打 → 自己退出 → 留报告"：

| 脚本 | 需要什么 | 验什么 |
|---|---|---|
| `autotest-server.bat` | 只要 Java（专用服务端，**不开窗口**） | 程序放桌 → 4 个假座位各 100 钻 → 三局真钱 + 33b 踢人退款 + E1 往返/重启，报告在 `run-autotest\autotest-report.txt` |
| `autotest-client.bat` | 显卡 + `run\saves\shotworld` | 自动入座 → 输入层自动弹 → **代码替玩家点按钮**（`AbstractWidget.onClick`，不是发包绕界面）打完一局 |
| `autotest-v.bat afk` | 同上（真窗口） | **V4**：坐下不动 → 40 秒判离桌 → 钱包退回 → 桌子关闭，报告 `run\vtest-report.txt` |
| `autotest-v.bat late` | 同上（真窗口） | **V3**：演示局打到一半坐下 → 排队 → 局末上桌 → 下一局真的开打 |
| `autotest-v2.bat` | 真窗口 + 端口 25565 | **V2**：专用服务端自己摆桌 → 客户端坐下打到第 1 局 → 服务端踢线 → 4 秒后重连 → 回到原座位、牌局还在 |

开发开关（工作目录放文件才生效，正式服不会触发）：

| 文件 | 作用 |
|---|---|
| `.autotest-dev` | 服务端自动验收剧本（`mc/dev/ServerAutoTest`） |
| `.click` | 输入层弹出时由代码点第一个可点按钮（`ClientEvents` + `TableInputScreen.devClickFirstActive`） |
| `.shot` / `.sit` / `.idle` / `.map` | 客户端自动摆桌 / 入座 / 挂机检查 / 平面图截图（`DevAutoShot`） |
| `.arm-hover` | P2.3：文件里写一个数字 = 强制悬停第几张手牌；配合 `.shot` 拍 `mahjong-hover.png` |
| `.anim-log` | 每秒一行动画 / 手臂状态（`TableBlockEntity` + `ArmRenderer`） |
| `.vtest-afk` / `.vtest-late` / `.vtest-reconnect` | V4 / V3 / V2 场景（配合 `.shot`；`autotest-v*.bat` 自动放） |
| `.v2-kick` / `.v2-table` / `.v2-stop` | V2 专用：允许 `/mahjong vkick` / 开服自己摆桌 / 看到就停服 |
| `.demo` / `.autoplay-dev` / `.mock-dev` / `.mock-auto` | 演示局 / 自动托管 / 假座位 / 自动补假座位 |

> 依赖缓存复用了 `D:\...mod\gradle-home`（有 1.20.1 的 client.jar 和 mappings）。
> 如果那目录不在，去掉 `-g` 参数即可，Gradle 会自己下到默认位置。

## 为什么尺寸是这些数

桌面比例不是拍出来的，是被几条硬约束夹出来的：

| 约束 | 结果 |
|---|---|
| **牌墙方环**：136 张 = 68 墩，四边各 17 墩，一墩宽一张牌 | 方环边长硬性 = `17 × 牌宽` |
| **转角不撞**：相邻两边的转角墩会互相压盖 | 墙内径必须 **> 边长一半**，牌墙要外推 |
| **径向预算**：墙环 → 牌河 → 副露带 → 手牌带 → 桌沿 | 桌面被反过来撑到 5.0 格 |
| **视角**：14 格位的手牌要占约 70° 张角 | 决定座位半径 |

最终：

```
桌面        5.0 × 5.0 格（25 块多块结构），台面高 0.85
牌          宽 0.125 × 高 0.169 × 厚 0.086
牌墙环      r 1.0935 ~ 1.2625（17 墩 × 4 边 × 2 层）
牌河        r 1.2875 ~ 1.9795（6 列 × 4 行 = 24 格位/人）
副露带      r 1.9985 ~ 2.1675（碰/杠平放）
手牌带      r 2.180 ~ 2.266（立牌，14 格位）
座位        离桌心 3.473，站着打
→ 手牌张角 70.0°，俯角 31.6°
```

**改任何一个数字，先跑 `test-layout.bat` 和 `preview-table.bat`。**

## 三条关键设计约束

1. **几何只有一份**：`TableParts.all()` 是牌桌本体的唯一数据源，游戏渲染器和离线预览都读它。改尺寸只改一处。
2. **所有盒子轴对齐**：桌子是正方形、四座在正东南西北，所以牌和桌体都不需要四元数 —— 消掉整类旋转 bug。
3. **几何按块分摊**：MC 按区块段做视锥剔除，BER 只在所在段可见时被调用。所以 25 块各自只画自己那一列，被切开的面不画。

## 布局函数怎么用

```java
TableSnapshot snap = TableSnapshot.initial(/* dealerSeat */ 0);
List<PlacedTile> tiles = Layout.layout(snap);
// 每张牌就是一个盒子：中心 (cx,cy,cz)、尺寸 (sx,sy,sz)、正面朝向 face
```

反作弊边界在这一层就很干净：`kind = -1` 表示看不见正面（别人的暗牌、牌墙）。
**牌的位置是公开信息，只有 `kind` 需要脱敏。**

## 在游戏里看

```
gradlew.bat runClient -g "D:\...mod\gradle-home"
```

进去后 `/give @s mahjong:table`，或在创造栏的**「麻将」**独立页签里找。
它是 **5×5** 的，放在平地上；25 格都得是空的才会放下去，拆任何一块整桌消失。

**按 F2 截图**会存到 `run/screenshots/`，开发侧可以直接读图定位问题。

想在无人值守的情况下看效果：`echo . > run/.shot` 再 `gradlew runClient --args="--quickPlaySingleplayer shotworld"`，
会自动搭台、摆桌、三个机位截图（座位 / 俯视 / 骰子特写）然后退出。

> 开发开关：`run/.demo` 让**新放下的桌子**自己打一局；`run-server/.autoplay-dev`
> 让登录玩家自动入座 + AI 代打。两个文件都不在时，演示局和自动托管都不生效。

## 下一步

- [x] 把 `Layout` 的 136 个盒子画出来（牌）
- [x] 牌面贴图 34 种 + 牌背（3 号参考图）+ 牌侧，走同一张图集
- [x] 掷骰定开牌墩 + 2 墩 × 3 圈 + 跳牌的发牌动画（视觉层）
- [x] 牌墙缺口方位修正：剩的墩排在开牌墩**之后**，缺口紧贴开牌墩（原来反了）
- [x] 逻辑层发牌顺序改成同一套真实打法（`GameState.start()`），两套顺序已合并
- [x] **A0**：`GameState → TableSnapshot` 翻译器 + 接缝自检（8 条不变量，一整局每步都验）
- [x] **B0**：客户端跑真局（4 个人机，0.4 秒一步，按站位决定看到谁的手牌）
- [x] `Action` 记录 + 事件流（`GameEvent` / `GameListener` / `Action`，回放 60 局全过）
- [x] 骰子点数进逻辑层（`Table.dieA/dieB`，服务端掷、视图里下发）
- [x] **B1.1**：服务端权威 —— `TableStore`（SavedData，键 = 主块坐标）+ `ServerTables`（tick/开局/强制加载）；方块实体只做渲染句柄
- [x] **B1.2**：局中强制加载所在区块（最多 2×2），局间释放
- [x] **B1.3**：per-player 手牌包（`ClientboundHand` + `ClientHands`）—— 自己 13 张可见、别家仍是牌背，摸到的那张单独隔在右边
- [x] **B1.4**：入座 / 离座 / 锁桌 / 散桌
- [x] **W**：`mahjong:wallet` 物品 + 右键 UI，**只收游戏内真实钻石**；入座托管 / 离桌退回
- [x] **B1.5–B1.8**：命令动作 / 超时 / 局末确认 / 断线重连
- [x] **P0**：托管落盘退款（`PendingStore`）/ 36b·33b 退款 / 30 秒确认超时 /
  离线不开局 / `/mahjong info` 托管+队列+倒计时 / `kong dark|add` / 15 秒 / 演示局与自动托管隔离 / `start`·`reset` 需 OP
- [x] **D0/D1**：`ServerboundAction` + `ClientboundSeatState`；手牌/动作常驻 HUD；
  轮到你时自动弹透明输入层（露出鼠标）；`M` 详情；发牌动画放完前禁止人类动作
- [x] **P0-a（v0.5.1）**：动作校验（`allowsSelfAction`）/ options 只发当事人（`SeatView`）/
  局间入座重新确认 / 钱包写直达 + `economy.Wallet` 模型 / 发牌门收敛到 `beginHand()`（`DealGate`）
- [x] **D2（2026-12-01）**：`N` 键平面图 —— 四家张数/牌河/副露/牌墙/骰子/轮次，
  自己那侧永远在下方；牌面直接 blit 图集，不新增网络包（[截图](docs/ui-d2-map.png)）
- [x] **入口（2026-12-01）**：骰子物品 + 石匠交易（2 绿宝石）+ 桌子配方（1 骰子 + 4 木板）+ 钱包配方（4 皮革）
- [x] **P0-b（v0.5.2）**：`game/TableDriver` —— 座位/筹备期/36b/33b/队列/三种超时/退款事件
  搬出 `ServerTables`（1,627 → 1,217 行），注入时钟与 `Players` 接口；新 `test-driver.bat` 123 项；
  座位键改成「维度 + 坐标」（跨维度 `leave`、两维度同坐标串桌）
- [x] **D4（v0.5.3）**：局末结算面板 —— 番种明细 / 四家收付净 / 自己的余额 / 截断说明；`TableSettlementScreen`，数据走公开视图 NBT（[截图](docs/ui-d4-settlement.png)）
- [x] **E1（v0.5.4）**：持久化 —— `TableNbt` + `Table.Snapshot` + 开服 `restoreSeats` + 恢复宽限；
  局中保存按"本局作废、押注退回"恢复；自动验收含 NBT 往返 / 局中快照 / 重启重放
- [x] **N1 / S4 / S5 / S7（v0.5.4）**：局中潜行右键先确认；任意一块被拆都清整桌；`RIM` 反推；AI 不守死听
- [x] **D6（v0.5.5）**：理牌 —— `HandOrder`（按牌种 / 字牌优先 / 按张数）+ `R` 键 + `M` 面板按钮；
  顺序在 `ClientHands` 入口统一应用，摸牌位永远在最后
- [x] **D3（v0.5.6）**：座位面板 —— `J` / `M` 入口；入座（`INTENT_SIT`，服务端验桌子 + 8 格）、
  离桌（局中两次点击）；排队仍走局中右键 + `/mahjong info`
- [x] **V3 / V4（v0.5.7）**：`autotest-v.bat afk|late` 真客户端脚本 —— 超时踢人退款 / 局中排队上桌
- [x] **V2（v0.5.8）**：`autotest-v2.bat` —— 专用服务端 + 真客户端，服务端踢线后 4 秒重连回原座位
- [x] **P2.2 / P2.3（v0.5.12）**：REST 手搭桌沿最右/手牌带外侧（臂长 0.725，中间牌完全让开）；
  整条手臂从肩到指尖（slim/wide 各用各的模型，原版粗细）；输入层 hover → 3D 同名牌上方 0.20 格 + 0.15s 平滑；
  3D 手牌顺序翻正（摸牌位最右，和 HUD 同向）
- [x] **P2.4a（v0.5.13）**：点击出牌 —— 手落到牌心 → 朝桌心送 0.18 格 → 回 REST（`ArmThrow` 三段 0.68s）；
  牌仍走 `DISCARD` 事件的飞行动画
- [x] **P2.4b（v0.5.14）**：和牌推倒 —— `PushMotion` 起止尺寸/朝向不同；赢家整手 40ms 错峰立→平，
  未开始的牌 `pending` 补立牌、平牌终点 `hidden` 扣掉；和牌张最后倒
- [x] **D5（v0.5.15）**：座位视角锁 —— 位置 + 视线都锁在座位（朝桌心、低头 31.6°），
  `-Dmahjong.seatView=off` 只锁位置
- [x] **P2.4b 补丁 + C4 + C1（v0.5.16）**：点炮的和牌张从牌河起飞、最后倒（旁观者按位置配对仍未做）；
  原版音效（摸/打/碰/杠/和/流局/骰子，`-Dmahjong.sound=off`）；流局 300ms 保持 + 1000ms 淡出
- [x] **手感（v0.5.17）**：视角默认只在坐下/换座时转一次（`-Dmahjong.seatView=lock` 回旧行为、`off` 不转）；
  潜行右键（和 `J`）直接打开座位面板 GUI，不再往聊天栏发按钮：面板里有「开始游戏」（OP）
  和「离开游戏」（局中两次确认）；局间 20 → 10 秒（`-Dmahjong.betweenSeconds`）
- [ ] **V1** 四人真钱 / **P2.4b** 双手扫过 / **slim 皮肤 + 手持物** / **C4** 自定义音源
