# RSC-Leaves 的 Carpet 兼容性

这份记录对应 Minecraft 26.3，供 RSC 服升级和回退时核对。原始工作保存在 `carpet-156`，后续在 `port/carpet-26.3` 集成。可用 `/carpet list implemented` 或[规则索引](Carpet规则索引.md)核对游戏功能、原版内置行为及测试项。

## 2026-12-30 移植检查点

分支 `port/carpet-audit-26.3` 从 `008f7f6` 继续。服务端到 `274e193`，验收脚本到 `705e9b7`。`029600d` 汇总这批进度，详见[交接文档](../交接文档.md)和[分项验证摘要](../logs/carpet-audit-029600d-checks.log)。保留上一版分发包与标签，尚未部署到正式服。

- 修复双线刷线机。原实现只回写被剪的那根线，放水后另一根被冲走。补丁 `0623` 参照 [Lophine AMS `0132`](https://github.com/LophineLabs/Lophine/blob/e767de7059586d2a7d0c082efbbab6d4ee29a74b/lophine-server/minecraft-patches/features/0132-Carpet-AMS-features.patch#L2089-L2097) 对整段缓存恢复绊线。保留 Paper 更新设置，遇到插件替换的实体方块不会强行覆盖。两个配置开关保持独立。
- `/carpet setDefault stringDupeReintroduced true` 已通过本服玩家实测。双含水活板门、两根线，面向活板门剪左侧，待挂钩重新连接后拉杆。`--mode string` 在自然游戏刻下依次测试全关、只开 Leaves、只开 AMS。后两组在放水 55 刻后，北、南、西、东的掉落都为 22、4、22、4。该布局朝北和朝西能连续刷线。
- 本轮分批验证了六种语言的「永久更改」按钮、旧版 Org 假人档案迁移、统计和传送、定时重登与影子玩家、Scarpet 跨维度事件、箱子和末影箱存档、双配置文件立即停服再启动。另有旧键迁移、连续使用物品、`/possess` 别名和菜单关闭保护。
- `applyAllPatches`、`build :leaves-server:createLeavesclipJar --continue` 均通过。构建时用本机缓存补充 Javadoc 离线索引。JUnit 报告共 10,763 项，跳过 24 项，失败及错误均为 0。分项结果来自本轮不同提交。
- 继续时先对同一次构建的两个 Jar 执行[整包隔离验收](../交接文档.md#续跑整包验收)，确认 `--mode all` 的八组结果，再更新分发包、校验值和验收标签。候选 Bundler 对照 `e767de7` 的静态检查已通过。两台人工测试服都已正常停服。

## 上一版整包验收

`carpet-492` 的服务端提交为 `6dba9a9`。对照上游 `7225891`，复核 495 条声明和插件 API。JDK 25 下重新应用补丁、完整构建、JUnit、[七组隔离测试](../logs/carpet-492-checks.log)和本服启动脚本均已验证。另有[包校验值](../logs/carpet-492-sha256.txt)和[按路径核对的清单](carpet-验证清单.md)。规则索引描述接入范围，实际测试覆盖见记录。

## 定时重登与 TAB

`fad43f7` 保留 `/playerManager schedule relogin` 的 TAB 项及 `fancyFakePlayerName` 计分板队伍。一次周期会移除旧实体，下一刻以相同 UUID 创建新实体并再次发送玩家信息，重登自身不播报默认进退服消息。普通 `/bot` 和手动 `/player` 仍执行通常的上下线流程。

`6dba9a9` 的[回环测试](testplugin/compat_fake_relogin.py)由管理员发命令，普通玩家独立收包。旧包在两次实体间出现 `PLAYER_INFO_REMOVE` 和进退服消息，新包在同一 UUID 上更新 `listed=true`，旧实体消失后新实体出现。正常 `kill` 会清除记录。测试插件分别否决重建和移除，前者只收到一次 TAB 删除，后者保留原实体和 TAB。另测了重登间隙修改周期、停止、取消、权限撤销、同名接管、背包恢复。验证依据是游戏协议包和服务端状态，未使用图形客户端录屏。

`5543907` 的补充测试启用 `fancyFakePlayerName=bot`，使用 `TabRepeat_bot` 实际名称安排每 6 刻重登。常驻旁观者与稍后加入的旁观者看到相同的最终实体，两端均未收到 TAB 删除、取消显示或队伍移除。手动移除时，两端各收到一次 TAB 删除和队伍成员移除。测试随 `rsc/verify.py --mode bots` 自动运行。

## 阶段 39 及之前的改动

[阶段 39 记录](../logs/carpet-stage39-checks.log)对应 `0dc3a3a` 及更早的分批构建，测试工具至 `2dc6a73`。

- 修复上次的 API 和服务端测试失败，补齐命令权限、Org 别名及旧权限读取。加入 `/carpet:carpet` 临时改值路径，保留 Leaves 菜单、`/carpet` 和 `carpet:rule` 的写盘行为。
- 新增 Scarpet 同名加载失败清理、事件顺序、停服和跨维度会话检查。脚本能区分真人、假人和影子玩家。8 个内置应用已在隔离服验证装卸。
- 已处理假人补货和交易、定时重登间隙取消、离线菜单投掷恢复、背包放不下时的退还和 `.dat_old` 自动回退隔离。若日志提示 `leaves:carpet_org_menu_drops_quarantine`，先核对玩家与掉落实体，避免重复发放物品。手工覆盖为可读旧存档时无法自动识别。
- Minecraft 补丁已到 `0619`。最近核对了 TIS 红石粉与活板门、猪灵和铁傀儡掉落、凋灵骷髅额外头颅和 `lagFreeSpawning` 的区块生成碰撞检查。生成快路遇到特殊形状、边界或包装区块会走普通扫描。

## 对照基线

本轮使用 [Lophine 26.3 的 e767de7](https://github.com/LophineLabs/Lophine/tree/e767de7059586d2a7d0c082efbbab6d4ee29a74b)。上游重排过补丁，以下按这次核对的源码命名。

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
- 玩家直接输入 `/carpet <规则名> <值>` 或 `/carpet:carpet <规则名> <值>` 默认只在本次运行生效，点击「永久更改」执行 `setDefault`。菜单点选、控制台 `carpet` 和 `carpet:rule` 直接保存。通过 `carpet:hello` 的 `clientCommand` 直接改值默认只影响当前运行期，`setDefault` 或 `carpetAlwaysSetDefault` 可保存。重启项需要明确使用 `setDefault`。`carpetCommandPermissionLevel` 允许本机控制台及 4 级本人修改。`commandScriptACE` 同时验证调用者当前权限、新等级，持久化时再验证原默认等级。
- 按 `Manager`、`Rule` 组合核对客户端协议。默认发出 521 组 Lophine 标识及 358 组 Leaves 兼容标识。显式开启 Org 隐藏功能时发出全部 533 + 370 组。计数包括扩展别名及 3 个 PCA 配置值，同一规则只维护一份服务端状态。`removed` 不上网。`language=auto` 按会话解析为具体语言。
- 普通客户端命令沿用玩家自己的命令源、权限、插件事件、签名要求和频率检查。命令标识最长 1024，命令最长 16384，回执最多 12 行，每行 512 个 Unicode 码点。重新登录后，旧连接不能改写新会话。
- `superSecretSetting` 会暂停规则广播和形状下发，恢复时推送完整快照。Paper 启动时的版本查询在新配置默认关闭，保留旧配置中的显式选择。

## 功能边界

- 494 个有效规则中有 490 项游戏、命令和协议功能（包含 7 项 Leaves 共享设置）、3 项原版内置行为和 1 项测试规则。`cauldronBlockItemInteractFix` 和 `minecartFullDropBackport` 的目标行为由 26.3 提供。`ctrlQCraftingFix` 保留存储和同步，两种值下 26.3 已能用 Ctrl+Q 批量合成。`testRule` 是上游测试项。`removed` 为只读占位。
- 隐藏的 12 项 Org 规则默认保存在配置和 API 快照里，不能直接在游戏内改写。开关 `config/carpetorgaddition/carpet-org-addition.json` → `enableHiddenFunction` 需重启。默认 `/carpet list` 显示 483 项含占位，`list implemented` 显示 482 项。开启后分别为 495 和 494。
- Leaves 保留用户名约束。假人前后缀使用字母、数字、下划线或 `#none`，不采用非法值的二次确认。`/bot` 独立管理。影子玩家使用临时身份，恢复时检查真人存档变化，不能借用服主权限。
- 两处有意保留的 Leaves 行为与 `e767de7` 的执行路径有差异。`fakePlayerReloadAction=false` 时，常驻假人重启后不会重放攻击等动作。`/spawn rates` 每类上限为 1000 轮，避免主线程对每个区块无上限循环。[部署说明](../server/部署说明.md)记录了开关与操作方式。
- 保留 Paper 的事件取消语义。放置确认和死亡通知在对应插件事件通过后发出。脚本判断与原生操作分离，返回时重新检查操作人、目标和手中物品。伤害事件的 `cancel` 按上游跳过实际扣血，保留外层受击冷却等逻辑。

## 验证方法

从 Git 仓库构建时，按[构建和验收说明](../交接文档.md#从源码构建)运行 `rsc/verify.py --mode all`。原始工作区可以按[续跑说明](../交接文档.md#续跑整包验收)直接验证已备份的两个候选包。

使用 JDK 25。要保留当前分发包，先在 `source/` 运行 `./gradlew applyAllPatches` 和 `./gradlew build :leaves-server:createLeavesclipJar --continue`。工作区的 `./build.sh` 会直接更新 `server/` 下两个 Jar。从仓库建立工作区的步骤见仓库根目录的 `rsc/README.md`。协议测试客户端仅连接本机端口。服务端自身仍可能向 Minecraft Services 发起请求。使用独立平坦世界和测试账号，运行前备份测试配置，严禁把测试插件放进 RSC 正式服。

[回环测试](testplugin/batch2wire.py)里的 `protocol`、`commands` 和 `gate` 分别覆盖握手及规则值、命令和临时配置、在线开关和 PCA。测试按[固定映射](testplugin/wire_rules.json)逐项核对。`gate` 和 `commands` 需要 `CarpetTester` 具备 OP 权限，`commands` 还需启用 `-Dcarpet.testWire=true` 的测试插件。`CarpetGuest` 用于验证普通玩家的拒绝路径。开启 Org 隐藏功能的测试服需给 Python 客户端设置 `CARPET_TEST_HIDDEN=1`，测试按显式选择的预期值核对封包。

[事件联测](testplugin/compat_scarpet.py)使用创造和生存模式切换、物品槽、原生数据包、临时应用和真实重生。`events`、`decisions`、`interactions`、`damage`、`explosions`、`vetoes` 六组均需一次性世界。`damage` 和 `vetoes` 使用普通难度，`vetoes` 还需要带 `-Dcarpet.testWire=true` 的测试插件。另有[后台任务与世界访问](testplugin/compat_scarpet_actors.py)、[命名锁](testplugin/compat_scarpet_lock.py)、[所有者与观察器](testplugin/compat_counter_owner.py)和[影子交还](testplugin/compat_fake_shadow.py)。

[脚本样例](testplugin/fixtures/sctest.sc)来自所列 Lophine 基线中的 `assets/carpet/scripts/sctest.sc`。保留上游 [Carpet 许可](https://github.com/BaiLanYaQWQ/RSC-Leaves/blob/029600d5cf1002609a3e4e25fde292a6cfc93b98/leaves-server/src/main/resources/assets/carpet/LICENSE)与 [Scarpet 说明](https://github.com/BaiLanYaQWQ/RSC-Leaves/blob/029600d5cf1002609a3e4e25fde292a6cfc93b98/leaves-server/src/main/resources/assets/carpet/script-NOTICE.txt)。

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
| `eeedfff` | 492 项接入。实测寻路、守卫者转换、潜影贝导弹、共享飞行与 AMS 写入。计数表示已有行为实现，单项复验范围另记 |
| `85c8a3c` | 脚本热关闭、应用命令撤销、重载、命名锁与正常停服回写。相同世界重启后重新读到 `{rsc:42}` |
| `2de60f7` | 真实生存放置取消和放行、换手失效、挤奶取消和放行、物品 NBT 快照、24 个并发任务和命名锁复验通过 |
| `8d59e59` | 伤害取消与放行、实体死亡和移除、玩家死亡与客户端重生通过 |
| `5afc342` | 真实 TNT 与独立任务爆炸回调通过。完整插件套件另发现观察器测试绕过公开 API，已在 `c72f555` 修正 |

## Scarpet 模式

`settings.protocol.leaves-carpet-full-scarpet` 是启动配置。Carpet 协议开启时，默认使用完整解释器。受信任的管理员及本机控制台可以执行代码。`commandScript` 控制命令入口，`commandScriptACE` 可收紧执行权限。即使把后者设为 `0`，普通玩家仍不能通过 `/script` 执行代码。发布应用前还要检查应用自己提供的命令和事件。

完整模式可加载主世界 `scripts/` 中的应用，使用 `.scl` 库、记分板写入和异步任务。启用前请检查本地文件和 `scriptsAutoload`。将 `leaves-carpet-full-scarpet` 设为 `false` 并重启可沿用原有受限解释器。原部署说明中的只读、遍历范围和执行预算适用于该模式。

完整解释器按上游允许读取位置时请求区块。`block`、`top`、方块库存等读取可能加载区块，遍历大范围前可先用 `loaded` 判断。`/script run` 和定时回调执行期间抑制嵌套事件，独立任务允许事件。受限模式仍拒绝读取未加载区块。
