<div align="center">

<img src="mc/docs/v080-table.png" alt="麻将桌 · 中式牌桌" width="860">

# 麻将桌 · Mahjong Table

**一张真的能打四人麻将的牌桌。136 张牌、一套真规则引擎，能吃能碰能杠能胡。**

Minecraft **1.20.1** · Forge **47.4.20+** · Java **17** · 当前版本 **0.9.3.1**

[![Release](https://img.shields.io/github/v/release/lxsp203/mahjong-table?label=release)](https://github.com/lxsp203/mahjong-table/releases)
[![License](https://img.shields.io/badge/license-All%20Rights%20Reserved-lightgrey)](LICENSE)
[![Minecraft](https://img.shields.io/badge/minecraft-1.20.1-62b47a)](https://www.minecraft.net/)
[![Forge](https://img.shields.io/badge/forge-47.4.20%2B-orange)](https://files.minecraftforge.net/)

</div>

---

## 下载

| 平台 | 地址 | 说明 |
|---|---|---|
| **GitHub Releases** | [lxsp203/mahjong-table/releases](https://github.com/lxsp203/mahjong-table/releases) | 主发布页，jar + 校验和 |
| **Gitee Releases** | [lxxxxxxxp/mahjong-table/releases](https://gitee.com/lxxxxxxxp/mahjong-table/releases) | 国内加速 |
| **Modrinth** | [modrinth.com/mod/mahjong-table](https://modrinth.com/mod/mahjong-table) | 国际站 |
| **CurseForge** | [curseforge.com/minecraft/mc-mods/mahjong-table](https://www.curseforge.com/minecraft/mc-mods/mahjong-table) | 国际站 |
| **MCMod** | [mcmod.cn](https://www.mcmod.cn/) 搜索「麻将桌」 | 中文百科词条 |

> 只从以上渠道下载。jar 文件名 `mahjong-0.9.3.1.jar`，约 20 MB（含三套 2048² 桌面贴图与 11 个合成音效）。

## 安装

| 需要 | 版本 | 说明 |
|---|---|---|
| Minecraft | **1.20.1** | 仅此版本 |
| Forge | **47.4.20 或更高**（47.x） | 用 1.20.1 对应的 Forge |
| Java | **17** | 1.20.1 要求 |
| 前置模组 | **无** | 可选：[车万女仆 Touhou Little Maid](https://www.curseforge.com/minecraft/mc-mods/touhou-little-maid) 1.5.0+ |

把 `mahjong-0.9.3.1.jar` 放进 `mods/`，**每个 mods 目录只留一份麻将模组**。
**客户端和服务端都要装同一版本**（协议 12，版本不一致会被拒绝连接）。

## 怎么玩

1. **买骰子**：找石匠（Mason）用 **2 个绿宝石**买「骰子」。
2. **做牌桌**：**1 个骰子 + 4 块木板** → 「麻将桌」。
3. **摆桌子**：中式牌桌占地 **4×4**（旧版 5×5 牌桌仍然保留），需要平地。局中拆不掉。
4. **入座**：右键牌桌坐下（潜行 + 右键打开座位面板）。
5. **开局**：4 个座位坐满（或补人机）后自动筹备、掷骰、发牌。

### 按键

| 键 | 作用 |
|---|---|
| `O` | 打开牌桌界面（原来的 `M` 不再使用） |
| `K` | 桌边互动（和女仆 / 村民说话） |
| `N` | 平面图（四家牌河与牌墙剩余） |
| `R` | 理牌（切换手牌顺序） |
| `J` | 座位面板（入座 / 离桌） |

> 键位都可以在「选项 → 控制」里自己改。

### 第一人称点牌

轮到你出牌时，把鼠标移到桌上自己面前的立牌，牌会抬起并显示牌名，**左键直接打出**；
底部的选牌栏依然保留，两种操作随时可换。第三人称或界面挡住时请用底栏。
不想用可以加客户端参数 `-Dmahjong.pick=off`。

### 听牌提示

轮到你且能听牌时，鼠标移到牌上就会显示「打出这张能胡哪些牌」；出牌后提示会保留并随公开牌更新。
红色 `×0` 表示这种牌已经全部可见。只做预览，不会自动出牌。

### 桌边互动

入座后按 `K`，或在自己回合点右上角「互动」，可以和桌边的**村民**或**女仆**说话；
装了车万女仆时，先把女仆的工作模式设为「打麻将」。互动时出牌计时照常走。

### 钱包与筹码

- 「麻将钱包」9 格，**只收钻石**，入座时把钻石全部托管，离桌退回。
- **真钱桌**：4 个真人凑齐才开；和牌兑现、流局作废。
- **只记分桌**：人机 / 计分模式，不动钻石，杠分照算（明杠 +4、补杠 +4、暗杠 +12）。

### 命令

```
/mahjong discard <牌>     出牌（d 简写；Tab 可补全）
/mahjong pass             过
/mahjong pong             碰
/mahjong kong             杠（明杠）
/mahjong dark             暗杠
/mahjong add              补杠
/mahjong win              胡
/mahjong confirm          确认下一局
/mahjong start            开始
/mahjong leave            离桌
/mahjong info             牌局信息
/mahjong style            设置本桌外观（房主 / OP）
/mahjongskin table <配色>  个人桌面：rosewood / ebony / walnut
/mahjongskin tile <牌面>   个人牌面：jade / blue / amber
```

## 牌桌外观

三套桌面 × 三套牌面，可全局偏好，也可按单桌指定（房主或 OP 拿刷子右键桌块 / `/mahjong style`）：

| 主题 | 桌面细节 |
|---|---|
| 松烟青 · 红木框、松绿绒面、如意云头 | `/mahjongskin table rosewood` |
| 雨过天青 · 乌木框、蓝灰绒面、冰裂纹折枝梅 | `/mahjongskin table ebony` |
| 绛云红 · 胡桃木框、枣红绒面、海水江崖 | `/mahjongskin table walnut` |

## 规则

规则不是"简化版"，是照着 72 条规则表逐条实现的：万 / 条 / 饼 / 字共 136 张，
吃、碰、明杠、暗杠、补杠、胡、听牌、番种、流局、杠款、结算全都在。

- 番种：**清一色 / 字一色 / 碰碰胡 / 地胡**（判定口径含副露与杠里的牌）
- 杠款：明杠 / 补杠由放杠者付，暗杠三家付；计分模式下杠成立即计分
- 流局：牌墙摸空即本局作废，托管筹码原路退回
- 抢杠胡：**未启用**

完整的 72 条规则：[`规则总表-v2.md`](规则总表-v2.md)；决策记录：[`规则确认记录.md`](规则确认记录.md)。

## 特色

- **真规则**：72 条规则表 + 吃碰杠胡 + 番种 + 结算，不是小游戏化的简化版。
- **中式牌桌**：4×4 占地、红木框 + 铜条 + 牙板 + 收分桌腿；三套 2048² 桌面贴图。
- **第一人称沉浸**：弯腰手臂（连续肘部网格）、悬停抬牌、点桌出牌、摸牌/打牌/碰/杠/和牌推倒动画。
- **听牌提示**：实时计算听口与未见张数，服务端判定，客户端只做展示。
- **服务端权威**：牌局在 `SavedData`，断线重连回原座位；协议 12，两端必须同版本。
- **人机**：AI 只吃 `AiView`（自己手牌 + 公开信息），结构上偷看不到别人的牌。
- **声音**：7 类事件共 11 个原创合成音效（`-Dmahjong.sound=off` 可关）。
- **桌边互动**：村民 / 女仆会回应你，女仆可设「打麻将」工作模式。

## 截图

| | |
|---|---|
| ![中式牌桌](mc/docs/v080-table.png) | ![第一人称](mc/docs/v081-release-middle.png) |
| 中式牌桌：红木框、铜条、收分桌腿 | 第一人称：立牌、庄牌、手臂 |
| ![点牌](mc/docs/v090-pick.png) | ![听牌](mc/docs/v091-preview.png) |
| 桌面直接点牌出牌 | 听牌提示与未见张数 |
| ![女仆](mc/docs/v093-wave.png) | ![牌面](mc/docs/v080-engraving.png) |
| 桌边女仆互动 | 牌面凹刻近景 |

更多截图在 [`mc/docs/`](mc/docs)。

## 从源码构建

```bash
cd mc
./gradlew build          # Windows: gradlew.bat build
# 产物：mc/build/libs/mahjong-0.9.3.1.jar
```

需要 **JDK 17**。`mc/libs/touhoulittlemaid-1.5.3.jar` 是可选的编译期依赖：
放了才会编译 `src/tlm/java`（女仆工作模式），不放也能构建。

### 离线自检

```bash
cd mc
test-logic.bat       # 规则内核
test-driver.bat      # 驱动层
test-link.bat        # 布局 + 接缝 + 动画
autotest-server.bat  # 专用服务端自动打三局（约 3 分钟）
```

## 目录结构

```
mc/
├── src/main/java/mahjong/
│   ├── core/    规则内核（无状态，纯 Java）
│   ├── ai/      人机决策（只吃 AiView）
│   ├── game/    单局状态机 + 多局层 + 驱动层
│   ├── test/    五套自检
│   └── mc/      Minecraft 接入层（block/item/net/wire/link/layout/client/mob）
├── src/tlm/     车万女仆可选兼容
├── docs/        开发日志、实机截图、验收报告
└── tools/       牌面 / 桌面 / 离线渲染 / 音效生成工具
```

## 已知限制

- **界面目前是中文**。物品名、按键名、女仆任务名有中英双语，但牌桌界面、提示、结算面板的中文是写死的；英文界面在做。
- 只支持 **1.20.1 Forge**；Fabric / NeoForge 不在计划内。
- 新桌（4×4）与旧桌（5×5）存档兼容，但旧桌不会自动缩小，需要散桌后拆掉重放。

## 反馈

- Bug / 建议：走 [Issues](https://github.com/lxsp203/mahjong-table/issues)，请带上 `logs/latest.log`、
  游戏版本、Forge 版本、是否装车万女仆，以及**两端是否同版本**（协议 12）。
- 规则争议：请引用 [`规则总表-v2.md`](规则总表-v2.md) 的条目号。

## 许可

**保留所有权利（All Rights Reserved）**，详见 [`LICENSE`](LICENSE) 与 [`NOTICE`](NOTICE)。

- ✅ 个人游玩、录视频、直播、写图文（注明作者即可）
- ✅ 整合包直接附带**未修改**的官方 jar（注明出处）
- ❌ 二次分发修改版、商业化、上传到未经授权的下载站

## English

**Mahjong Table** is a full-rules four-player mahjong mod for Minecraft **Forge 1.20.1**:
136 tiles, a real rules engine (chow / pong / kong / win / scoring / draw), a Chinese-style 4×4
table with three table themes and three tile sets, first-person tile picking, wait hints,
11 original synthesized sound effects, bots, a diamond wallet, server-authoritative multiplayer
with reconnect, and optional Touhou Little Maid integration.

Drop `mahjong-0.9.3.1.jar` into `mods/` on **both client and server** (protocol 12, same version).
No dependencies. Craft: 1 die (2 emeralds from a mason) + 4 planks. Place on flat ground,
right-click to sit. Keys: `O` table · `K` interact · `N` map · `R` sort hand · `J` seat panel.

**Note:** the in-game screens are currently Chinese-only; item and keybind names are translated.

Licensed All Rights Reserved — see [`LICENSE`](LICENSE).

<div align="center">

**[⬆ 回到顶部](#麻将桌--mahjong-table)**

</div>
