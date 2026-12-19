# Vitamin

Minecraft **1.21.11**（Fabric）的 **Meteor Client** 插件合集，集成自动鞘翅飞行、路径追踪、扫图与藏匿点查找等工具。

- 作者：**W_ss_**
- 仓库：https://github.com/Wss-awa/Vitamin
- 当前版本：**1.7.0**
- 许可：**GPL-3.0-only**（见 [LICENSE](LICENSE)）
- 模组 id：`comet-xaero-scanner`（沿用旧 id，避免已有配置失效）

> 内置 Rust Elytra Client（beta1.8，GPLv3）与 Tanghulu 的蘑菇岛搜索组件；第三方来源与许可见 [NOTICE](NOTICE)。

## 模块一览

| 模块 | 说明 |
|---|---|
| **自动路径追踪** | 读取 XaeroPlus 的熔岩柱 / 新区块 / 反相新区块缓存，拟合分界直线并交给 Baritone 鞘翅自动飞行；可开启「联动无人驾驶」，在物资/耐久不足时自动降落补给并修复鞘翅。 |
| **无人驾驶** | 全自动鞘翅飞行：起飞 → 巡航 → 补给 → 鞘翅修复 → 降落；由内置 Rust Elytra Client 执行。HUD 可显示状态、剩余距离、已飞距离、平均速度、剩余时间等。 |
| **跳跳虎** | 贴地起跳 + 展开鞘翅连续滑翔；支持路线锁定、轴向自动吸附、2b2t 无限耐久（默认关闭）。 |
| **Pitch40工具** | 接管 ElytraFly 的 Pitch40 模式，自动调整上下边界、按速度补烟花、自动更换低耐久鞘翅。 |
| **区域搜索** | 矩形 / 螺旋两种扫图模式（主世界螺旋扫图），模拟「前进 + 转头」走路加载区块，进度可存档续跑。 |
| **更好的藏匿点查找** | 按区块统计存储方块；支持潜影盒 / 合成器单点命中、新旧区块过滤、忽略试炼密室、聊天 / Toast / Discord Webhook / OneBot(NapCat) QQ 通知、列表与 Baritone Goto。 |
| **智能Log** | 满足条件（低血量、低 Y、陌生人、指定实体、图腾/物品数量等）时自动断开连接，并报告视野内玩家与坐标。 |
| **蘑菇岛定位** | 输入完整世界种子，按所选游戏版本校验蘑菇岛位置，并写入 Xaero 航点。 |
| **地狱高速维护** | 按 S 型路线自动挖掘脚下及头顶 N 格内的黑曜石，并修复脚下地板；行走模式支持 Baritone 或按键。 |
| **设置** | 调整模块显示顺序、控制「杂项」模块（如地狱高速维护）是否显示。 |

## 运行依赖

| 项目 | 说明 |
|---|---|
| Minecraft | 1.21.11 |
| Fabric Loader | ≥ 0.18.2 |
| Fabric API | 需要 |
| Meteor Client | 1.21.11（本机验证 build 86） |
| Rust Elytra Client | **已内置**在 Vitamin jar 中（无需单独安装） |
| Baritone | 自动路径追踪、无人驾驶、地狱高速维护等需要；需支持鞘翅任务（`IElytraProcess`） |
| Xaero's World Map / Minimap | 自动路径追踪需要（不随 Vitamin 分发） |
| XaeroPlus | 提供 `Lava Columns` / `Liquid New Chunks` 缓存（不随 Vitamin 分发） |

> 自动路径追踪需要安装 XaeroPlus 并让它积累缓存：只有你实际飞过并加载过的区块才有数据。

## 安装

1. 安装 Minecraft 1.21.11 + Fabric Loader ≥ 0.18.2 + Fabric API。
2. 安装 Meteor Client（以及 Baritone、Xaero 系列、XaeroPlus 等按需）。
3. 把 `Vitamin-1.5.0.jar` 放入 `mods/` 目录。
4. 启动游戏，在 Meteor 的模块列表中应出现 **Vitamin** 分类。

> 内置的 Rust Elytra Client 不需要也不建议再单独安装一份。

## 使用要点

### 无人驾驶

- 设置 `目的地X` / `目的地Z`、`飞行模式`（`XP模式` / `鞘翅模式` / `无尽鞘翅模式`），按需开启安全项（`自动登出`、`检查盔甲`、`补给食物` 等）。
- 在 Meteor ClickGUI 中点击模块即可开启。准备物资建议：末影箱 ×3、烟花、附魔之瓶或备用鞘翅、食物、图腾等（具体由 RST 检查）。
- 任务状态会显示在聊天栏：`状态: FLYING` / `SUPPLY` / `LANDING` / `REPAIR_ELYTRA` 等。
- 支持 HUD 显示、Baritone 烟花速率覆盖等设置。

### 自动路径追踪

- 开启模块时会自动打开 XaeroPlus 的 `Lava Columns` 与 `Liquid New Chunks`（原本已开启的不会改动）；关闭模块时会还原它打开的项。
- 可选设置：`扫描半径`、`重规划距离`、`扫描模式`、`反算新区块`、`新区块比例`、`渲染指示线`、`指示线颜色`、`联动无人驾驶`、`补给模式`。
- **联动无人驾驶**：物资不足 / 鞘翅耐久不足时暂停追踪 → Baritone 安全降落 → 调用无人驾驶补给或修复 → 恢复原追踪目标；触发条件与补给内容与 RST 一致。

### 区域搜索

- `螺旋`：从当前位置按间隔向外螺旋扫图（主世界螺旋扫图）。
- `矩形`：从起点走到终点后按间隔折返。
- 进度保存在 `<游戏目录>/meteor-client/search-area/<保存名称>/<模式>.properties`，下次自动续跑。
- 模块设置里有「清除当前进度 / 清除全部进度」按钮。

### 其他

- **跳跳虎**：`路线锁定`、`路线锁定快捷键`、`当前目的地`、`俯仰角`、`潜行`、`离地距离上限`、`轴向自动吸附`、`2b2t无限耐久`。
- **Pitch40工具**：自动调整边界、自动补烟花、自动更换鞘翅；开启时会临时接管 ElytraFly 的「鞘翅替换」设置。
- **更好的藏匿点查找**：数据存 `<游戏目录>/meteor-client/better-stash-finder/<存档名>/stashes.csv`。`QQ通知` 分组可通过 OneBot v11 HTTP（NapCat / LLOneBot 等）在发现藏匿点时发送 QQ 消息：填 OneBot API 地址（如 `http://127.0.0.1:3000`）、Access Token（可留空）、发送到（群聊/私聊）、群号/QQ号；群聊可再填 `@QQ号`，开启「高级记录」后还会附带各容器数量。
- **蘑菇岛定位**：首次使用会下载所选游戏版本的服务端 jar 用于校验；26.x 需要 Java 25。
- **智能Log**：支持低血量、陌生人、指定实体、图腾/物品数量与「低Y退出」等断线条件；「低Y退出」在 Y 坐标低于设定高度（默认 0，主世界最低 -64）时自动断开，并可设置使用后关闭模块。

## 从源码构建

环境：**JDK 21**、Gradle（本机使用 Gradle 9.2.0 + Fabric Loom 1.14-SNAPSHOT + Yarn 1.21.11+build.6）。

`libs/` 下的编译期依赖**不随本仓库提交**（见 [.gitignore](.gitignore)），构建前需要自备并放入 `libs/`：

| 文件 | 来源 |
|---|---|
| `libs/meteor-client.jar` | Meteor Client 1.21.11 |
| `libs/orbit.jar` | Meteor 的事件库 |
| `libs/xaerominimap.jar` | Xaero's Minimap |
| `libs/xaeroworldmap.jar` | Xaero's World Map |
| `libs/baritone.jar` | Baritone / baritone-meteor |

然后执行：

```bash
gradle build
```

产物：`build/libs/Vitamin-1.5.0.jar`（版本号由 [gradle.properties](gradle.properties) 的 `mod_version` 决定）。

- Meteor Client 也可以改为从 Maven 获取：把 [build.gradle](build.gradle) 里的 `modImplementation files("libs/meteor-client.jar")` 换成 `modImplementation "meteordevelopment:meteor-client:${project.meteor_version}"`（仓库 `maven.meteordev.org` 已配置好）。
- Xaero / Baritone 为编译期请求，需要玩家自备。

## 项目结构

```
comet-xaero-scanner/
├─ build.gradle / settings.gradle / gradle.properties
├─ LICENSE / NOTICE / README.md
├─ src/main/java/dev/comet/xaeroscanner/
│  ├─ XaeroScannerAddon.java       ← MeteorAddon 入口
│  ├─ modules/                     ← 各模块（自动路径追踪、无人驾驶、跳跳虎…）
│  │  └─ searcharea/               ← 区域搜索模式
│  ├─ mixin/SupplyTaskMixin.java   ← 修正 RST 的容器界面等待
│  ├─ nav/ scan/ mushroom/ utils/
│  └─ utils/RstBridge.java         ← 反射驱动 Rust Elytra Client
└─ src/main/resources/
   ├─ fabric.mod.json
   ├─ vitamin.mixins.json
   ├─ META-INF/jars/RustElytraClient.jar   ← 内置 RST（GPLv3）
   └─ tanghulu/mushroom/             ← Tanghulu 蘑菇岛搜索资源（GPLv3）
```

## 来源与许可

- 本仓库以 **GPL-3.0-only** 发布，完整文本见 [LICENSE](LICENSE)。
- 移植 / 引用来源：
  - **SlimefunHelper**（matl114，CC0-1.0）：自动路径追踪、跳跳虎
  - **Tanghulu**（Tanghulu2019，GPLv3）：智能Log、蘑菇岛定位与蘑菇岛搜索组件
  - **jefff-mod**（jefff，[miles352/meteor-stashhunting-addon](https://github.com/miles352/meteor-stashhunting-addon)）：Pitch40工具、区域搜索、更好的藏匿点查找
  - **Rust Elytra Client**（RSTminecraft，GPLv3，内置 beta1.8）：无人驾驶任务执行
  - **Meteor Client**（GPL-3.0）：客户端框架与 API
- 详细的第三方许可与来源说明见 [NOTICE](NOTICE)。
- Xaero 系列 / XaeroPlus / Baritone 不随本仓库或发布包分发。

## 免责声明

本模组仅供学习与测试使用。使用前请阅读并遵守所在服务器的规则；因使用本模组产生的一切后果由使用者自行承担。
