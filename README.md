<div align="center">

<img src="mc/docs/ingame-2026-12-08.png" alt="麻将桌 · 游戏内实机" width="860">

# 麻将桌 · Mahjong Table

**一张真的能打四人麻将的牌桌。136 张牌、一套真规则引擎、能吃能碰能杠能胡。**

Minecraft **1.20.1** · Forge **47.4.20+** · Java **17**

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

> 只从以上渠道下载。jar 文件名 `mahjong-0.6.0.jar`，约 3.5 MB。

## 安装

| 需要 | 版本 | 说明 |
|---|---|---|
| Minecraft | **1.20.1** | 仅此版本 |
| Forge | **47.4.20 或更高**（47.x） | 用 1.20.1 对应的 Forge |
| Java | **17** | 1.20.1 要求 |
| 前置模组 | **无** | 可选：[车万女仆 Touhou Little Maid](https://www.curseforge.com/minecraft/mc-mods/touhou-little-maid) 1.5.0+ |

把 `mahjong-0.6.0.jar` 放进 `.minecraft/mods/` 即可。**客户端和服务端都要装**（协议版本必须一致）。

> 服务端同样放进 `mods/`；纯服务端也能跑，但玩家没有牌桌界面，所以实际上要两边都装。

## 怎么玩

1. **买骰子**：找石匠（Mason）用 **2 个绿宝石**买「骰子」。
2. **做牌桌**：**1 个骰子 + 4 块木板** → 「麻将桌」。
3. **摆桌子**：找一块 **5×5 的平地**放下。局中拆不掉，也推不动。
4. **入座**：右键牌桌坐下（潜行 + 右键打开座位面板）。
5. **开局**：4 个座位坐满（或补人机）后自动筹备、掷骰、发牌。

### 按键

| 键 | 作用 |
|---|---|
| `M` | 打开牌桌界面（选牌 / 出牌 / 吃碰杠胡） |
| `N` | 平面图（看四家牌河与牌墙剩余） |
| `R` | 理牌（切换手牌排序） |
| `J` | 座位面板（入座 / 离桌） |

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
/mahjong start            开始（房主/管理员）
/mahjong leave            离桌
/mahjong info             牌局信息
```

## 规则

规则不是"简化版"，是照着 72 条规则表逐条实现的：万 / 条 / 饼 / 字共 136 张，
吃、碰、明杠、暗杠、补杠、胡、听牌、番种、流局、杠款、结算全都在。

- 番种：**清一色 / 字一色 / 碰碰胡 / 地胡**（判定口径含副露与杠里的牌）
- 杠款：明杠 / 补杠由放杠者付，暗杠三家付；计分模式下杠成立即计分
- 流局：牌墙摸空即本局作废，托管筹码原路退回
- 抢杠胡：**未启用**（规则表 12c 的决定）

完整的 72 条规则、每条对应的实现与自检项：[`规则总表-v2.md`](规则总表-v2.md)、
决策记录：[`规则确认记录.md`](规则确认记录.md)、逻辑层拆分：[`逻辑层说明.md`](逻辑层说明.md)。

## 特色

- **真 3D 牌桌**：5×5 格、168 个带倒角的面，紫檀台面 + 深胡桃底座，逐顶点 AO 与地面软阴影；
  136 张牌全部是实体几何，17 墩牌墙、四面牌河、中央玉璧。
- **动画**：摸牌 / 打牌 / 碰 / 杠 / 和牌推倒，全是服务端事件驱动；第一人称手臂只在选牌和出牌时出现。
- **服务端权威**：牌局住在 `SavedData` 里，断线重连回原座位，牌局还在；协议带版本号，客户端服务端必须同版本。
- **人机**：AI 只吃 `AiView`（自己手牌 + 公开信息），结构上偷看不到别人的牌。
- **女仆与村民**：装了车万女仆时，女仆会走到空座、有「打麻将」工作模式；每打一张牌，
  桌边的女仆 / 村民有概率冒一句头顶气泡。
- **离线自检**：规则、AI、多局、钱包、驱动、布局、接缝、动画共 **4302 项**，不启动游戏就能跑。

## 截图

| | |
|---|---|
| ![实机](mc/docs/ingame-2026-12-08.png) | ![坐姿](mc/docs/table-render-seat.png) |
| 实机：台面、牌墙、手牌 | 离线渲染：坐姿视角 |
| ![手牌](mc/docs/ui-v0523-1080-hud.png) | ![女仆](mc/docs/bubble-maid-2026-12-06.png) |
| HUD 手牌带与操作条 | 女仆头顶气泡 |

更多截图在 [`mc/docs/`](mc/docs)。

## 从源码构建

```bash
cd mc
./gradlew build          # Windows: gradlew.bat build
# 产物：mc/build/libs/mahjong-0.6.0.jar
```

需要 **JDK 17**（Gradle 8.x 不支持 JDK 21/25 跑 ForgeGradle）。
`mc/libs/touhoulittlemaid-1.5.3.jar` 是可选的编译期依赖：放了才会编译 `src/tlm/java`
（女仆工作模式），不放也能构建，只是没有这个模式。

### 离线自检

```bash
cd mc
test-logic.bat       # 规则内核 906 项
test-driver.bat      # 驱动层 191 项
test-link.bat        # 布局 223 + 接缝 3038 + 动画 135 项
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
│   └── mc/      Minecraft 接入层（block/item/net/wire/link/layout/client）
├── src/tlm/     车万女仆可选兼容
├── docs/        开发日志、实机截图、验收报告
└── tools/       牌面 / 界面 / 离线渲染工具
```

## 已知限制

- **界面目前是中文**。物品名、按键名、女仆任务名有中英双语，但牌桌界面、提示、结算面板
  的中文是写死的；英文界面在做。
- 暂时**没有音效**（P3 未做）。
- 只支持 **1.20.1 Forge**；Fabric / NeoForge 不在计划内。

## 反馈

- Bug / 建议：走 [Issues](https://github.com/lxsp203/mahjong-table/issues)，请带上 `logs/latest.log`、
  游戏版本、Forge 版本、是否装车万女仆。
- 规则争议：请引用 [`规则总表-v2.md`](规则总表-v2.md) 的条目号。

## 许可

**保留所有权利（All Rights Reserved）**，详见 [`LICENSE`](LICENSE) 与 [`NOTICE`](NOTICE)。
简单说：

- ✅ 个人游玩、录视频、直播、写图文（注明作者即可）
- ✅ 整合包直接附带**未修改**的官方 jar（注明出处）
- ❌ 二次分发修改版、商业化、上传到未经授权的下载站

需要额外授权请开 Issue 联系。

## English

**Mahjong Table** is a Forge 1.20.1 mod that adds a playable, full-rules four-player mahjong
table to Minecraft: 136 tiles, a real rules engine (chow / pong / kong / win / scoring / draw),
four seats, bots, a diamond-based wallet, server-authoritative multiplayer with reconnect,
and optional Touhou Little Maid integration (maids can sit down and play).

Put `mahjong-0.6.0.jar` into `mods/` (client **and** server). No dependencies.
Craft: 1 die (2 emeralds from a mason) + 4 planks. Place on flat 5×5 ground, right-click to sit.
Keys: `M` table, `N` map, `R` sort hand, `J` seat panel.

**Note:** the in-game screens are currently Chinese-only; item and keybind names are translated.

Licensed All Rights Reserved — see [`LICENSE`](LICENSE).

<div align="center">

**[⬆ 回到顶部](#麻将桌--mahjong-table)**

</div>
