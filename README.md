# RSC-Leaves

这是我给自己的 **RSC 生电服务器** 维护的 Minecraft 26.3 服务端。基于 [Leaves](https://github.com/HyacinthHaru/Leaves/tree/dev/26.3) 和 Paper 26.3 #248，保留 Leaves 的插件和假人操作习惯，移植 [Lophine](https://github.com/LophineLabs/Lophine/tree/ver/26.3) 的 Carpet 兼容层。服务端可独立运行，无需另装 Lophine。

**[下载 leaves-26.3.jar](https://github.com/BaiLanYaQWQ/RSC-Leaves/releases/download/carpet-494/leaves-26.3.jar)** · [发布说明与校验文件](https://github.com/BaiLanYaQWQ/RSC-Leaves/releases/tag/carpet-494) · [启动脚本](rsc/server/start.sh)

运行需要 **Java 25**。把 Jar 和 `start.sh` 放进同一个空目录，用 `MEMORY=4G bash start.sh` 启动。首次启动会下载原版服务端。升级旧服前，先停服并备份世界、配置、插件和原核心。

## 当前验收版（2026-12-30）

我在 `main` 上维护这版核心。本次分发包的启动日志含 `port/carpet-audit-26.3@60321df`，记录的是构建时的分支和核心提交。后续只更新测试与文档。版本基线为 [Lophine 26.3 的 `066b3d2`](https://github.com/LophineLabs/Lophine/tree/066b3d2e7b519005a7b04331ad2cfde545412202)。构建步骤和本服常用命令见下文。

| 本服关心的功能 | 已验证的结果 |
| --- | --- |
| Carpet 配置 | 494 项均从回环客户端改值、同步并还原，487 项独立存储，7 项沿用 Leaves 配置。默认隐藏 12 项 Org 规则，`/carpet list implemented` 显示 482 项 |
| 刷线机 | 单独开启 `/carpet setDefault stringDupeReintroduced true` 即可。双含水活板门结构面向北或西，剪左侧线，等钩子复位后放水。[装置和测试条件](rsc/server/部署说明.md#双线刷线机) |
| 假人和脚本 | 测过重登 TAB、旁观与生存切换、连续挖掘、插件取消、影子交还、Scarpet 跨世界和关闭后的重启。`/bot` 与 `/player` 分开管理 |
| 上线前检查 | 两次独立构建均通过。每次 JUnit 通过 10,739 项，跳过 24 项。两个同批 Jar 通过 11 组隔离验收。测试覆盖范围和已知差异见[验证清单](rsc/notes/carpet-验证清单.md) |

玩家直接运行 `/carpet <规则名> <值>` 默认临时生效。确认机器工作正常后，在聊天中点击「永久更改」，也可用 `/carpet setDefault <规则名> <值>`。菜单点选直接保存。

[部署说明](rsc/server/部署说明.md) · [规则索引](rsc/notes/Carpet规则索引.md) · [逐项改值记录](rsc/logs/carpet-494-rules.tsv) · [验收摘要](rsc/logs/carpet-494-checks.log) · [分发包 SHA-256](rsc/logs/carpet-494-sha256.txt) · [交接文档](rsc/交接文档.md)

上一版回退点是 [`carpet-492`](https://github.com/BaiLanYaQWQ/RSC-Leaves/tree/carpet-492)。旧包的[验收记录](rsc/logs/carpet-492-checks.log)和[校验值](rsc/logs/carpet-492-sha256.txt)只适用于当时的构建。

## 构建和安装

用 **JDK 25**，在仓库根目录执行。首次构建需要联网。切换版本后重新应用补丁，改动保存在 Git 跟踪的源码和补丁中。

```bash
./gradlew applyAllPatches
./gradlew :leaves-server:createLeavesclipJar
```

以下示例在全新目录里试跑，避免覆盖正在使用的核心。

```bash
mkdir ../rsc-test && (
  cp leaves-server/build/libs/leaves-leavesclip-26.3-R0.1-SNAPSHOT.jar ../rsc-test/leaves-26.3.jar
  cp rsc/server/start.sh ../rsc-test/
  cd ../rsc-test
  MEMORY=4G bash start.sh
)
```

首次启动会下载原版服务端。阅读并接受 [Minecraft EULA](https://aka.ms/MinecraftEULA) 后，按提示编辑测试目录的 `eula.txt`，在该目录重新执行 `MEMORY=4G bash start.sh`。

## 启用 Carpet

Leaves 默认开启[生电模式](rsc/server/部署说明.md#leaves-生电模式)。TNT 复制、末地门刷沙、无头活塞、破基岩和绊线钩复制沿用 Leaves 现有行为。

停服后，在生成的 `leaves.yml` 里修改已有配置项。默认关闭，其他配置原样保留。

```yaml
settings:
  protocol:
    leaves-carpet-support: true
    leaves-carpet-full-scarpet: true
```

在本服的测试副本里，我按以下顺序验收。

1. 先检查主世界的 `scripts/`，只保留可信脚本。开启完整 Scarpet 后，脚本可以修改世界和执行命令，`scriptsAutoload` 默认开启。`block`、`top` 等查询可能加载区块，写大范围扫描前先用 `loaded` 检查。要沿用旧版受限模式，把 `leaves-carpet-full-scarpet` 设为 `false` 再启动。
2. 重启后用管理员账号运行 `/carpet list implemented`、`/player list` 和 `/script run 6*7`，核对脚本结果为 `42`。用装有 Carpet 的客户端重新登录，核对规则值。
3. 一般规则保存在 `carpet/general.yml`，共用的 7 项以 `leaves.yml` 为准。通过 Carpet 客户端的 `clientCommand` 临时改值时，要跨重启保留就用 `/carpet setDefault <规则名> <值>`。

只有 4 级管理员本人或本机控制台能通过命令修改 `carpetCommandPermissionLevel`。修改正式服权限前，先在副本里用普通玩家和管理员账号各测一次。

## 本服常用设置

| 我需要的功能 | 配置或命令 |
| --- | --- |
| 中文菜单 | `/carpet setDefault language zh_cn`，也可将 `zh_cn` 换成 `auto` 跟随客户端 |
| Carpet 假人 | `/player DemoBot spawn` → `/player DemoBot attack interval 12` → `/player DemoBot stop` → `/player DemoBot kill` |
| 定时重登 | `/carpet fakePlayerSpawnMemoryLeakFix true` 后执行 `/playerManager schedule relogin DemoBot 200`。用 `stop` 代替 `200` 可取消，名称以 `/player list` 为准 |
| 重启自动上线 | `/carpet setDefault fakePlayerResident true`，需要恢复动作时再用 `/carpet setDefault fakePlayerReloadAction true` |
| 隐藏的 Org 功能 | 在 `config/carpetorgaddition/carpet-org-addition.json` 中将 `enableHiddenFunction` 设为 `true`，重启后可见全部 494 项规则。此开关也开放基岩等动作，本服默认关闭 |
| 关闭 Paper 启动检查 | 新配置默认关闭。旧服在 `config/paper-global.yml` 将 `update-checker.enabled` 设为 `false` 后重启。手动 `/version` 仍可能联网 |

`ctrlQCraftingFix` 和 `testRule` 可以保存和同步。26.3 在两种设置下都已支持 Ctrl+Q 批量合成，`testRule` 是上游测试项。规则总数不含 `removed` 占位。

本服保留 Leaves 的两项限制。`fakePlayerReloadAction=false` 时，常驻假人重启后不会重放攻击等动作。`/spawn rates` 每类最多 1000 轮。详细配置、存档路径和旧版脚本限制见[部署说明](rsc/server/部署说明.md)。

## 升级和回滚

1. 停服备份核心、全部世界、配置和插件数据，记录当前 Git 提交号。
2. 在副本中试跑，核对曾经修改过的规则。升级后，原来只保存数值的条目可能开始影响机器和刷怪。
3. 确认正常后再换正式服。需要回退时同时恢复该次备份的核心和数据。要重建上个验收版本，可以用 `git worktree add --detach ../rsc-baseline carpet-492` 在独立目录构建。

仓库只保存源码、补丁、示例和[测试工具](rsc/README.md)。正式服存档、账号数据和私有配置留在服务器上。测试插件会放置方块、生成实体，只在隔离环境运行。

## 上游与许可

感谢 [LeavesMC](https://github.com/LeavesMC/Leaves)、[PaperMC](https://github.com/PaperMC/Paper)、[Lophine](https://github.com/LophineLabs/Lophine) 与 [Fabric Carpet](https://github.com/gnembon/fabric-carpet) 的工作。保留[原有许可说明](LICENSE.md)和各源文件的版权声明。
