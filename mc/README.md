# mc — Forge 1.20.1 接入层 + 逻辑层

一个源码树、一个 jar。**规则在 `src/main/java/mahjong/{core,ai,game}`**（纯 Java，不依赖 Forge），
接入层在 `src/main/java/mahjong/mc/`。逻辑层怎么单独跑自检，见 [`../逻辑层说明.md`](../逻辑层说明.md)。

> **v0.5.1（2026-11-30 夜）**：P0-a 五条 —— 动作校验 / options 只发当事人 / 局间入座重新确认 /
> 钱包写直达 / 发牌门收敛到 `beginHand()`；自检 369→643、接缝 508→3038。
> **v0.5.0（2026-11-30）**：P0 资金/桌子安全 + D0/D1（HUD + 透明输入层 + `M` 详情）；
> 开牌阶段（骰子+发牌）服务端禁止动作。V1 四人真钱未通过（16G 内存）。
> **v0.3.0（2026-11-26）**：牌桌 + 136 张牌 + 掷骰开牌 + 发牌动画（视觉层）。
> 进度、踩过的坑、下一步 → **[`docs/开发日志.md`](docs/开发日志.md)**

```
mc/
├── src/main/java/mahjong/
│   ├── core/                   ⭐ 规则内核（纯 Java，零 MC 依赖）
│   ├── ai/                     ⭐ 人机决策（只吃 AiView，偷看不到别人的牌）
│   ├── game/                   ⭐ 单局状态机 + 多局层
│   ├── test/                   ⭐ 四套自检（643 项，test-logic.bat 跑）
│   ├── mc/                     MC 接入层
│   │   ├── MahjongMod.java         Mod 入口（只做注册）
│   │   ├── block/                  方块 + 方块实体（5×5 多块）
│   │   ├── client/
│   │   │   ├── TableRenderer.java  牌桌 + 牌 + 骰子渲染器（按块分摊、按列画）
│   │   │   ├── GradientFont.java   给游戏字体刷纵向渐变
│   │   │   ├── DevAutoShot.java    开发用自动摆桌截图（run/.shot 才生效）
│   │   │   └── ClientSetup.java    客户端注册
│   │   ├── registry/               方块 / 物品 / 菜单 / 创造栏
│   │   ├── item/                   ⭐ W：麻将钱包
│   │   │   ├── WalletItem.java        9 格只收钻石；入座时清零（托管）
│   │   │   └── WalletMenu.java        原版 ChestMenu，一行 9 格
│   │   ├── command/                ⭐ B1.5：/mahjong 命令（出牌/碰/杠/胡/过/信息）
│   │   ├── server/                 ⭐ B1.1：牌局住在哪
│   │   │   ├── TableStore.java       SavedData：Map<主块坐标, Table>，一个维度一份
│   │   │   └── ServerTables.java     每 tick 一步、局中强制加载、演示模式开局/连局
│   │   ├── wire/                   ⭐ 服务端 → 客户端的公开视图（NBT）
│   │   │   └── PublicTable.java      牌墙/牌河/副露/骰子；不含任何手牌面
│   │   ├── net/                    ⭐ B1.3：网络通道（只发"按人"的东西）
│   │   │   ├── ModNetwork.java        SimpleChannel（版本 1）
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
│   │       ├── DealPlan.java        发牌动画：53 张牌的起终点
│   │       └── LayoutTest.java      111 项自检
├── src/main/resources/assets/mahjong/
│   ├── textures/block/          table_atlas.png 2048²（一张图集）+ table_icon.png
│   ├── blockstates/ models/ lang/
├── tools/                      贴图生成器 / 离线预览 / 调试贴图
├── docs/                       开发日志 · 几何预览 · 游戏内实拍
└── *.bat                       各条流水线
```

## 跑

```bat
test-logic.bat          :: 逻辑层自检 643 项，零 MC 依赖（故意不带 Forge classpath）
test-link.bat           :: 接缝自检：布局 111 项 + 一整局每步 8 条不变量 + 每步 × 每座位选项隔离（3038 项）
test-layout.bat         :: 只有布局 111 项（test-link 已包含，单独跑更快）
preview-table.bat       :: 等距预览桌体 -> docs/table-preview.png
preview-tiles.bat       :: 等距预览桌体 + 136 张牌（贴图版）-> docs/table-tiles-*.png
gen-textures.bat        :: 重新生成图集（桌面/木料/金料/34 牌面/牌背/牌侧/骰子）
gradlew.bat build       :: 编译成 jar（mahjong-0.5.1.jar）
gradlew.bat runClient   :: 起开发客户端
```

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
- [ ] 验证输入层点击 / V1 四人真钱 / D4 结算面板 / E1 持久化
