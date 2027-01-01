<div align="center">

# ⚓ 海权风云 · Mare Universalis

**Minecraft Java 1.21.1 / NeoForge 大航海列国海战 × 物理舰船建造 × 十海外交经略 × 神秘学非凡沙盒模组**

[![Minecraft 1.21.1](https://img.shields.io/badge/Minecraft-1.21.1-52A535?style=for-the-badge&logo=minecraft&logoColor=white)](#-一键安装与运行)
[![NeoForge 21.1.268](https://img.shields.io/badge/NeoForge-21.1.268-E07A38?style=for-the-badge)](#-一键安装与运行)
[![License: MITNC-1.0](https://img.shields.io/badge/License-MITNC--1.0_(No_Claude)-C9372C?style=for-the-badge)](#-开源协议mitnc-10)
[![OST 17 Tracks](https://img.shields.io/badge/Original_OST-17_Dynamic_Tracks-3A7BD5?style=for-the-badge)](#-17-首动态原声交响配乐)
[![爱发电支持作者](https://img.shields.io/badge/%E7%88%B1%E5%8F%91%E7%94%B5-%E6%94%AF%E6%8C%81%E4%BD%9C%E8%80%85-946CE6?style=for-the-badge)](https://afdian.com/a/zjuiyxy)

*扬帆四海，从一艘单桅舢板起家，直至统领列国主力战列舰队、纵横港市商战与非凡途径。*

</div>

---

## ❤ 支持作者 / Sponsor

本模组由独立开发者持续维护与深度打磨。如果你喜欢《海权风云（Mare Universalis）》，欢迎前往爱发电赞助支持后续内容更新与性能优化，也欢迎在 **B 站** 三连、转发与留言反馈建议！

- **爱发电主页**：[爱发电 · 连接创作者与粉丝的会员制平台](https://afdian.com/a/zjuiyxy)（`https://afdian.com/a/zjuiyxy`）
- **B站主页**：https://space.bilibili.com/319282254
- 游玩过程中任何问题与bug请私信B站或爱发电留言，我会定期统一进行修复与调整。部分画面对于主机性能要求可能较高，如有卡顿也请反馈。反馈请附上相关情况说明（最好有实机图片方便定位问题）

---

## 🌟 核心玩法一览

| 模块 | 玩法亮点 |
| :--- | :--- |
| **⛵ 物理帆船与海战** | 基于 Sable 物理引擎打造真实可航行、可齐射、可燃可沉的方块舰船；支持风向帆挡气动极曲线、五种舰队阵型（纵列/横列/楔形/护航环/双纵列）、战列线炮战、穿插缠斗、抛锚接舷白刃战与非交战期海上抢修。 |
| **🌍 双层世界模拟** | 全群岛 **十方势力**（大宁、莱万特、诺斯、莱茵、萨法尔、南洋、泽兰、自由港、黑湾海盗、天驱隐修会）在数值世界自主推演舰队巡航、30 条跨国商路、外交宣战与停战、领袖继位、迁都流亡与复国；玩家接近时按吨位算力预算无缝投影至物理世界。 |
| **✨ 十二条非凡途径与法宝体系** | 十二条差异化非凡途径、四维素养（统御/航海/体魄/经略）玩家与 NPC 同公式成长、按存档种子生成的地域秘材生态、专属秘仪炼制台 / 天驱星锻炉与近二十件奇异法宝。 |
| **🏴‍☠️ 黑湾海盗路线与暗杀悬赏** | 无秩序黑湾寨开放独立黑旗海盗路线，可挑战五大海盗将军与海盗王、围观或介入夜间帮派与游历非凡者街头混战；专属「黑湾暗杀悬赏榜」提供针对列国领袖、重臣与游历非凡者的高额刺杀单，自动配发实时追踪罗盘。 |
| **💰 港市证券、置业与领地建城** | 联合银行与证券交易所（20 家列国商号股票 + 8 大商品期货 + 战局电报联动）、购房与商铺产业经营、无人岛自立建城与领地攻城、城邦比武大会（六人乱战 / 正式赛与赌斗）、多主题地下城与海洋试炼秘境。 |
| **🎼 17 首动态交响原声配乐** | 内置主菜单序曲、九大文化港口专属乐章、公海晴朗/暴雨、舰队海战、陆战/接舷战、比武大会、地下城与深渊潮主 Boss 战共 17 首流式配乐，随局势丝滑淡入淡出自动切换。 |

---

## 🧭 双层世界运行架构

```mermaid
flowchart LR
    A["宏观数值世界<br/>十方政局 · 30条商路 · 舰队巡航 · 股市电报"] -->|玩家靠近观测 / 吨位预算投影| B["微观物理世界<br/>Sable 方块物理舰船 · 战列线炮战 · 接舷白刃"]
    B -->|战损 · 俘获 · 攻城 · 暗杀 · 贸易成交| A
    B -->|实时场景与战局状态| C["17首动态原声配乐引擎<br/>港口文化 · 晴海/暴雨 · 海战/Boss 丝滑淡入淡出"]
```

---

## 🚀 一键安装与运行

### 方式一：一键整合包（推荐 · 拖入启动器自动配齐）

前往本仓库的 **Releases** 页面下载最新整合包文件 **`MareUniversalis-2.15.36.mrpack`**，直接**拖入**以下任意主流启动器窗口即可：

- **PCL2（Plain Craft Launcher 2）**
- **HMCL（Hello Minecraft! Launcher）**
- **Prism Launcher**
- **Modrinth App**

> 启动器将依据合法合规的 Modrinth 整合包清单，**自动从官方正版源下载 Minecraft 1.21.1 本体、NeoForge 21.1.268、全部前置与推荐视觉模组（Sable / Sodium / Iris / Wakes / Particle Rain / Sophisticated Backpacks）以及 Complementary Unbound 光影**，并自动应用调优好的光影与低延迟帧率配置！

### 方式二：仅安装模组本体

1. 安装 **Minecraft Java 1.21.1** + **NeoForge 21.1.268+**（需要 **Java 21**）。
2. 必装前置模组：**[Sable](https://modrinth.com/mod/sable)**（`2.0.6`，`< 2.1.0`）。
3. 推荐搭配模组：Sodium、Iris、Complementary Unbound 光影、Wakes、Particle Rain、Sophisticated Backpacks（精妙背包）。
4. 从 Releases 下载 `archipelago-2.15.36.jar` 放入 `.minecraft/mods/` 目录。

> 💡 **开局提示**：创建新世界时，世界类型默认提供 **`海岛（archipelago:islands）`** 预设；进入世界选好出身后自动获赠《海权风云航海手册》详尽教程，亦可在任务页随时免费补领。

---

## 🎼 17 首动态原声交响配乐

所有配乐均已做 `EBU R128 (-16 LUFS)` 响度均衡并以 `Ogg Vorbis` 流式加载，完全受 Minecraft 原生「音乐」音量滑块控制，且在主界面与海权世界中自动屏蔽原版背景音防止叠音：

| 优先级 | 触发场景 | 曲目代号 |
| :---: | :--- | :--- |
| 1 | 主界面 / 选档 / 新建世界 / 选项菜单 | `music.title_theme` |
| 2 | 深渊潮主 Boss 战（128 格内） | `music.boss_abyssal` |
| 3 | 城邦比武大会竞技场（40 格内） | `music.arena_tourney` |
| 4 | 接舷白刃战 / 陆战 / 切磋交火 | `music.battle_skirmish` |
| 5 | 舰队海战 / 港口攻城战（165 格内） | `music.battle_naval` |
| 6 | 地下城 / 试炼遗迹 / 秘境 | `music.dungeon_ruins` |
| 7 | 九大文化港口（大宁 / 自由港 / 黑湾 / 莱茵 / 莱万特&泽兰 / 萨法尔 / 诺斯 / 南洋 / 天驱） | `music.port_*`（9 首） |
| 8 | 公海航行（暴雨雷暴 / 晴朗风和） | `music.sea_storm` / `music.sea_calm` |

---

## ⌨️ 默认快捷键

| 按键 | 功能 | 按键 | 功能 |
| :---: | :--- | :---: | :--- |
| `U` | 战团与任务总览 | `H` | 非凡途径与四维素养 |
| `J` | 城镇、治安与地产 | `X` / `Shift+X` | 施放非凡主能力 / 第二能力 |
| `V` | 舰队指挥与海上船坞 | `Z` | 陆军战术指令 |
| `G` | 海权实时航海图与航点 | `O` | 近岛地产与公海总览 |
| `M` | 证券交易所与港口现货 | `Y`（掌舵时） | 靠帮发起接舷战 |

> 所有按键均可在 Minecraft「选项 → 控制 → 按键绑定 → 海权风云」中自由修改。

---

## 🛠️ 从源码构建

确保本地已安装 **JDK 21**，在仓库根目录执行：

```bash
# 构建模组本体 jar（输出位于 build/libs/）
./gradlew build

# 打包一键整合包 .mrpack（输出位于 build/distributions/）
./gradlew archipelagoPack

# 启动开发环境客户端
./gradlew runClient
```

Windows PowerShell 下请使用 `.\gradlew.bat build`、`.\gradlew.bat archipelagoPack` 或 `.\gradlew.bat runClient`。构建脚本会自动从 Modrinth Maven 与 RyanHCode Maven 拉取编译期 Sable API，无需手动放置第三方 JAR。

---

## 📜 开源协议（MITNC-1.0）

本项目模组源码、资源与文档采用 **[MIT + No Claude License (`LicenseRef-MITNC-1.0`)](LICENSE)**（即 `#DeClaude` / MIT-No-Claude 协议）：

- 对个人开发者、社区玩家、开源贡献者、整合包作者与非受限企业，享有等同于 **MIT 协议** 的完全使用、修改、分发与商用自由（需保留版权声明与协议正文）。
- **明确禁止 Anthropic, PBC 及其关联产品（包括但不限于 Claude、Claude Code、ClaudeBot 及相关模型训练/微调/评测管线）使用、抓取、训练或处理本项目内容**（同时包含欧盟 DSM 指令第 4(3) 条下的文本与数据挖掘权利保留，并附带 `.claudeignore`）。
- 仓库内 NeoForge MDK 原始模板文件沿用其自带 [TEMPLATE_LICENSE.txt](TEMPLATE_LICENSE.txt)（MIT）。

---

## 🙏 第三方依赖与合规致谢

整合包清单（`.mrpack`）仅包含官方 Modrinth CDN 下载索引，不包含任何第三方模组、光影或 Minecraft 游戏本体二进制文件；所有组件均由玩家启动器从官方授权渠道自动下载：

- **[NeoForge](https://neoforged.net/)** — 模组加载器框架
- **[Sable](https://modrinth.com/mod/sable)**（by ryanhcode，PolyForm Shield 1.0.0）— 方块级物理子世界引擎
- **[Sodium](https://modrinth.com/mod/sodium)** & **[Iris Shaders](https://modrinth.com/mod/iris)** — 现代渲染与光影管线
- **[Complementary Shaders - Unbound](https://modrinth.com/shader/complementary-unbound)**（by EminGT / Complementary Development）— 整合包默认光影包；整合包内由本作者调优的预设配置所引发的任何问题由本整合包作者独立负责
- **[Wakes](https://modrinth.com/mod/wakes)** & **[Particle Rain](https://modrinth.com/mod/particlerain)** — 舰船尾浪与海洋天气粒子增强
- **[Sophisticated Backpacks](https://modrinth.com/mod/sophisticated-backpacks)** & **[Sophisticated Core](https://modrinth.com/mod/sophisticated-core)**（by P3pp3rF1y，ARR）— 冒险与跑商背包扩展
