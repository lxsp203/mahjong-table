# mc — Forge 1.20.1 接入层

麻将 Mod 的 Minecraft 接入层。**规则一行都不在这里**，规则在 `../mahjong/`。

```
mc/
├── src/main/java/mahjong/mc/
│   ├── MahjongMod.java          Mod 入口（只做注册）
│   └── layout/                  ⭐ 牌桌几何（纯数学，零 MC 依赖）
│       ├── TableGeom.java       所有尺寸常量
│       ├── PlacedTile.java      一张牌 = 一个轴对齐盒子
│       ├── TableSnapshot.java   布局函数的输入
│       ├── Layout.java          布局函数本体
│       └── LayoutTest.java      37 项自检
├── test-layout.bat              跑布局自检（不需要 Minecraft，1 秒）
└── build.gradle
```

## 跑

```bat
test-layout.bat        :: 布局自检，秒级，不需要 MC
gradlew.bat build      :: 编译成 jar
gradlew.bat runClient  :: 起开发客户端
```

> 本机依赖缓存复用了 `D:\...mod\gradle-home`（里面有 1.20.1 的 client.jar 和 mappings）。
> 如果那目录不在，去掉 `-g` 参数即可，Gradle 会自己下到默认位置：
> `gradlew.bat build -g "D:\...mod\gradle-home"`

## 为什么尺寸是这些数

桌面比例不是拍出来的，是被三条硬约束夹出来的：

| 约束 | 结果 |
|---|---|
| **牌墙方环**：136 张 = 68 墩，四边各 17 墩，一墩宽一张牌 | 方环边长硬性 = `17 × 牌宽` |
| **转角不撞**：相邻两边的转角墩会互相压盖 | 墙内径必须 **> 边长一半**，所以牌墙要外推 |
| **径向预算**：墙 → 河 → 手牌带 → 桌沿，四段加起来 < 半宽 | 桌面被反过来撑大 |
| **视角**：14 格位的手牌要占约 70° 张角 | 决定座位半径 |

最终：

```
桌面        1.96 × 1.96 格，桌高 0.62
牌          宽 0.055 × 高 0.074 × 厚 0.038   （比例 1 : 1.35 : 0.69，真实是 1 : 1.31 : 0.65）
牌墙环      r 0.480 ~ 0.554，四边各 17 墩 × 2 层
牌河        r 0.564 ~ 0.868，6 列 × 4 行 = 24 格位/人
手牌带      r 0.875 ~ 0.913，14 格位 = 0.77 宽
座位        离桌心 1.43，眼高 = 桌面 + 0.50
→ 手牌张角 71.4°，俯角 43.0°
```

**改任何一个数字，先跑 `test-layout.bat`。** 它守三件事：几何自洽（区不压盖、不越桌沿、墙角不撞）、张数守恒、视觉可读（张角 60~85°）。

## 布局函数怎么用

```java
TableSnapshot snap = TableSnapshot.initial(/* dealerSeat */ 0);
List<PlacedTile> tiles = Layout.layout(snap);
// 每张牌就是一个盒子：中心 (cx,cy,cz)、尺寸 (sx,sy,sz)、正面朝向 face
```

因为桌子是正方形、四个座位在正东南西北，**所有牌都是轴对齐的** —— 不需要任何四元数，
渲染器照盒子画就行。这条约束消掉了整类旋转 bug。

反作弊边界在这一层就很干净：`kind = -1` 表示看不见正面（别人的暗牌、牌墙）。
**牌的位置是公开信息，只有 `kind` 需要脱敏。**

## 下一步

- [x] `TableBlock` + `TableBlockEntity`（2×2 多块，1.96 格，碰撞天然正确）
- [x] `TableRenderer`（BER，目前只画桌子本体：木框 + 绒布）
- [ ] 把 `Layout` 的 136 个盒子画出来（牌）
- [ ] 牌面贴图 34 张（256×256）
- [ ] 坐下 / 起身 / 相机回弹

## 在游戏里看

```
gradlew runClient
```

进去后 `/give @s mahjong:table`，或者在**功能方块**创造标签里找「麻将桌」。
它是 **2×2** 的，放在平地上，四格都得是空的才会放下去；拆任何一块整桌消失。
