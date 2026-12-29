# RSC-Leaves

这是我给自己的 **RSC 生电服务器** 维护的 Minecraft 26.3 服务端。基于 [Leaves](https://github.com/HyacinthHaru/Leaves/tree/dev/26.3) 和 Paper 26.3 #248，保留 Leaves 的插件和假人操作习惯，移植 [Lophine](https://github.com/LophineLabs/Lophine/tree/ver/26.3) 的 Carpet 兼容层。服务端可独立运行，无需另装 Lophine。

## 当前进度

| 范围 | 状态 |
| --- | --- |
| 可回退版本 | [`carpet-267`](https://github.com/BaiLanYaQWQ/RSC-Leaves/tree/carpet-267) 和原始 [`carpet-156`](https://github.com/BaiLanYaQWQ/RSC-Leaves/tree/carpet-156) 已通过构建、隔离服回归和重启检查 |
| Carpet 规则 | 开发分支已接入 492/494 项行为，含 7 项 Leaves 共享设置。游戏内用 `/carpet list implemented` 查看，详情见[规则索引](rsc/notes/Carpet规则索引.md) |
| 假人 | 保留 Leaves 的 `/bot` 和背包动作按钮。Carpet 使用 `/player`，两套常驻数据分开保存。测试分支已验证玩家离线时的影子接管和重连交还 |
| Scarpet | 完整模式支持应用、异步任务、重载和停服写回。也可切换到原有的受限模式 |
| 仍在验证 | `port/carpet-26.3` 正在补齐实体交互、伤害和爆炸回调。规则接入数量与实测范围分别记录 |

[上次整体验收](rsc/logs/carpet-267-checks.log) · [移植记录](rsc/notes/RSC-Carpet.md) · [验证清单](rsc/notes/carpet-验证清单.md)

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

停服后，在生成的 `leaves.yml` 里修改已有配置项。默认关闭，其他配置原样保留。

```yaml
settings:
  protocol:
    leaves-carpet-support: true
    leaves-carpet-full-scarpet: true
```

在本服副本里，我按这几步验收后再换核心。

1. 先检查主世界的 `scripts/`，只保留可信脚本。开启完整 Scarpet 后，脚本可以修改世界和执行命令，`scriptsAutoload` 默认开启。`block`、`top` 等查询可能加载区块，写大范围扫描前先用 `loaded` 检查。要沿用旧版受限模式，把 `leaves-carpet-full-scarpet` 设为 `false` 再启动。
2. 重启后用管理员账号运行 `/carpet list implemented`、`/player list` 和 `/script run 6*7`，核对脚本结果为 `42`。用装有 Carpet 的客户端重新登录，核对规则值。
3. 一般规则保存在 `carpet/general.yml`，共用的 7 项以 `leaves.yml` 为准。通过 Carpet 客户端的 `clientCommand` 临时改值时，要跨重启保留就用 `/carpet setDefault <规则名> <值>`。

只有 4 级管理员本人或本机控制台能通过命令修改 `carpetCommandPermissionLevel`。修改正式服权限前，先在副本里用普通玩家和管理员账号各测一次。

Paper 的启动版本查询在新配置中默认关闭。已有配置保留原来的选择，开关位置见[部署说明](rsc/server/部署说明.md)。

## 升级和回滚

1. 停服备份核心、全部世界、配置和插件数据，记录当前 Git 提交号。
2. 在副本中试跑，核对曾经修改过的规则。升级后，原来只保存数值的条目可能开始影响机器和刷怪。
3. 确认正常后再换正式服。需要回退时同时恢复该次备份的核心和数据。要重建基线，可以用 `git worktree add --detach ../rsc-baseline carpet-156` 在独立目录构建。

仓库只保存源码、补丁、示例和[测试工具](rsc/README.md)。正式服存档、账号数据和私有配置留在服务器上。测试插件会放置方块、生成实体，只在隔离环境运行。

## 上游与许可

感谢 [LeavesMC](https://github.com/LeavesMC/Leaves)、[PaperMC](https://github.com/PaperMC/Paper)、[Lophine](https://github.com/LophineLabs/Lophine) 与 [Fabric Carpet](https://github.com/gnembon/fabric-carpet) 的工作。保留[原有许可说明](LICENSE.md)和各源文件的版权声明。
