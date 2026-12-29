# RSC-Leaves 的 Carpet 兼容性

这份记录对应 Minecraft 26.3，供 RSC 服升级和回退时核对。原始工作保存在 `carpet-156`，后续在 `port/carpet-26.3` 集成。可用 `/carpet list implemented` 或[规则索引](Carpet规则索引.md)区分已经影响游戏的规则和仅支持保存、同步的规则。

## 对照基线

本轮使用 [Lophine 26.3 的 211e647](https://github.com/LophineLabs/Lophine/tree/211e64763776447a794098c6ab215ff399785b6b)。上游重排过补丁，以下按这次核对的源码命名。

| 上游路径 | 负责内容 |
| --- | --- |
| `lophine-api/paper-patches/features/0015*`、`lophine-server/paper-patches/features/0025*` | 插件入口和服务端桥接 |
| `lophine-server/minecraft-patches/features/0131*` | Carpet 核心、命令、Scarpet 相关行为 |
| 同目录 `0132*`、`0133*`、`0134*` | AMS、ORG、TIS 附加功能 |
| 同目录 `0158*` | 配方匹配修复 |
| `fun/bm/lophine/carpet/config/modules` | `GeneralCompatConfig`、`FakePlayerCompatConfig`、`WoolHopperCounterConfig` 及历史删除标记 |

Leaves 保留自己的 Gradle 和 paperweight 补丁序列。上游依赖 Folia 区域调度的路径在 Leaves 服务器线程上执行。运行时不读取 Lophine 源码目录，不加载 Lophine 服务端。

## 本服配置和协议

- `leaves.yml` 中的 `settings.protocol.leaves-carpet-support` 控制握手、规则和客户端命令。默认关闭。停用时立即清掉会话，重新启用时要求在线玩家重新握手。服务端 `/carpet` 仍可使用。
- `carpet/general.yml` 保存常规规则。`movableAmethyst`、`creativeNoClip`、`renewableCoral`、`renewableDeepslate`、`renewableSponges`、`hopperCounters` 和 `hopperCountersUnlimitedSpeed` 共用 `leaves.yml`，避免双写。
- `/carpet` 菜单、原有服务端命令和 `carpet:rule` 保存更改。通过 `carpet:hello` 的 `clientCommand` 直接改值默认只影响当前运行期，`setDefault` 或 `carpetAlwaysSetDefault` 可保存。重启项需要明确使用 `setDefault`。`carpetCommandPermissionLevel` 仍限文件修改。
- 按 `Manager`、`Rule` 组合核对客户端协议。完整快照包含 Lophine 的 533 组及兼容旧 Leaves 所需的 370 组。计数包括扩展别名及 3 个 PCA 配置值，同一规则只维护一份服务端状态。`removed` 不上网。`language=auto` 按会话解析为具体语言。
- 普通客户端命令沿用玩家自己的命令源、权限、插件事件、签名要求和频率检查。命令标识最长 1024，命令最长 16384，回执最多 12 行，每行 512 个 Unicode 码点。重新登录后，旧连接不能改写新会话。
- `superSecretSetting` 会暂停规则广播和形状下发，恢复时推送完整快照。Paper 启动时的版本查询在新配置默认关闭，保留旧配置中的显式选择。

## 验证方法

使用 JDK 25，在工作区运行 `./build.sh patches`、`./build.sh` 及 `python3 notes/testplugin/check_languages.py`。从仓库建立工作区的步骤见[工程文件](../README.md)。所有网络测试仅连接本机端口。使用独立平坦世界和测试账号，运行前备份测试配置，严禁把测试插件放进 RSC 正式服。

[回环测试](testplugin/batch2wire.py)里的 `protocol`、`commands` 和 `gate` 分别覆盖握手及规则值、命令和临时配置、在线开关和 PCA。测试按[固定映射](testplugin/wire_rules.json)逐项核对。`gate` 和 `commands` 需要 `CarpetTester` 具备 OP 权限，`commands` 还需启用 `-Dcarpet.testWire=true` 的测试插件。`CarpetGuest` 用于验证普通玩家的拒绝路径。

[脚本样例](testplugin/fixtures/sctest.sc)来自所列 Lophine 基线中的 `assets/carpet/scripts/sctest.sc`。保留上游 [Carpet 许可](../../leaves-server/src/main/resources/assets/carpet/LICENSE)与 [Scarpet 说明](../../leaves-server/src/main/resources/assets/carpet/script-NOTICE.txt)。

## 集成记录

| Git 提交 | 结果 |
| --- | --- |
| `ffc25b5` | 全量应用补丁并生成 Leavesclip，独立副本编译成功 |
| `a57e1d8` | 四阶段回归、假人、日志、计数与协议初测、Scarpet、27 页菜单和六语言双客户端通过。重定向断言随后收紧 |
| `42a338d` | 完整补丁回放及编译通过。实测命令重定向、在线协议开关、PCA、离线背包冲突、日志、时序和 TISCM。和平难度刷怪测试创建僵尸失败，后续改为不加入世界的探测实体 |
| `89682ea` | [267 项集成记录](../logs/carpet-267-checks.log)。修复和平难度探测。四阶段、档案与离线背包、计数、刷怪和 19 组回环检查通过。关闭测试插件后重启，7 项改值保留，随后恢复默认并正常停服 |
| `7576f68` | 完整解释器和受限模式分开起服。`.sc`、`.scl`、应用生命周期、异步计算、命令回执和普通玩家权限验证通过。另测日志、TISCM、假人、菜单和六种语言 |
| `0ef6eb1` | 438 项集成，实测移动、调试和原版 Ctrl+Q 批量合成 |
| `ff4bddf` | 480 项集成，全量补丁应用和构建通过。隔离服四阶段自测、Scarpet 主线程回调、14 组完整模式回环、非管理员权限、日志、tick 与 TISCM 通过。玩家交互和脚本世界事件继续核对 |

## Scarpet 模式

`settings.protocol.leaves-carpet-full-scarpet` 是启动配置。Carpet 协议开启时，默认使用完整解释器。受信任的管理员及本机控制台可以执行代码。`commandScript` 控制命令入口，`commandScriptACE` 可收紧执行权限。即使把后者设为 `0`，普通玩家仍不能通过 `/script` 执行代码。发布应用前还要检查应用自己提供的命令和事件。

完整模式可加载主世界 `scripts/` 中的应用，使用 `.scl` 库、记分板写入和异步任务。启用前请检查本地文件和 `scriptsAutoload`。将 `leaves-carpet-full-scarpet` 设为 `false` 并重启可沿用原有受限解释器。原部署说明中的只读、遍历范围和执行预算适用于该模式。
