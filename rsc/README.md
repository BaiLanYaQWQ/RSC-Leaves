# RSC-Leaves 工程文件

仓库根目录对应开发机工作区的 `source/`，保留 Leaves 的 Git 历史和 Gradle 目录结构。`rsc/` 保存配套说明、测试源码、示例配置、启动脚本和验收摘要。每次记录新版本时，同步源码和配套文件。

## 移植分支

`port/carpet-audit-26.3` 的代码和测试保存于 `029600d`。请从[交接文档](交接文档.md)开始，查阅[分项验证摘要](logs/carpet-audit-029600d-checks.log)和[剩余验收清单](notes/carpet-验证清单.md)。原机可直接用备份候选包复跑 `--mode all`，无需覆盖 `server/`。

## 上一版验收记录

`carpet-492` 对应服务端 `6dba9a9` 的[隔离验收记录](logs/carpet-492-checks.log)和[分发包 SHA-256](logs/carpet-492-sha256.txt)。在同时包含 `server/` 和 `logs/` 的工作区根目录执行 `sha256sum -c logs/carpet-492-sha256.txt` 可校验本次分发的两个文件。仓库不包含二进制包。构建时会写入时间和 Git 信息，自己重新构建时请用下方测试复验。

## 从源码构建

使用 JDK 25，在仓库根目录运行以下命令。

```sh
./gradlew applyAllPatches
./gradlew :leaves-server:createLeavesclipJar
```

产物在 `leaves-server/build/libs/`。切换补丁版本后，先重新应用补丁，再编译。请勿在生成目录中保留唯一一份修改。

## 在副本中验收

使用 JDK 25 和 Python 3.10 或更高版本。在仓库根目录执行，`JAVA_HOME` 指向 JDK 25。先按[安装说明](../README.md)试跑，在阅读并接受 Minecraft EULA 后，把下方路径替换成自己测试服的 `eula.txt`。

```bash
./gradlew applyAllPatches
./gradlew build :leaves-server:createLeavesclipJar --continue
python3 -B rsc/verify.py --mode all --eula-file ../rsc-test/eula.txt --keep
```

本轮有八种独立模式。`all` 按表中顺序执行，核对每种模式的 `PASS` 及最终退出码。脚本会在临时目录生成隔离世界，只监听 `127.0.0.1` 的临时端口。客户端以离线模式加入，使用白名单，不开放 RCON。它从 Bundler 提取编译依赖，将测试插件装进临时世界。`--keep` 保留日志和测试世界，失败时无论是否传参都会保留。日志目录见第一行 `Sandbox`。切勿对正式服运行测试插件或手动连接这些探针。

| `--mode` | 检查范围 |
| --- | --- |
| `full` | 空目录初启、487 项独立配置、共享设置、插件 API、权限、协议、菜单、完整 Scarpet 和冷重启 |
| `legacy` | 保留的受限解释器与只读脚本 |
| `hidden` | Org 隐藏功能、903 组规则标识与客户端权限 |
| `owner` | 服主和代理身份、设置越权保护与观察器 |
| `bots` | 命令别名、选择器、定时重登时新旧旁观者的 TAB 与队伍数据包、插件取消、附身与真人影子交还 |
| `string` | 四个朝向的双线刷线机，实测剪线、含水活板门放水、钩子复位及连续产线，对照 Leaves 自带开关 |
| `storage` | `/bot`、邮件、离线背包、物品影子、投掷恢复和玩家备份回退，共 17 次启动 |
| `clip` | 核对两个包的清单和还原后的核心校验值，再实测命令、假人、Scarpet 和普通玩家握手 |
| `all` | 顺序运行以上所有模式 |

`--jar` 和 `--clip` 可分别指定同一次构建的 Bundler 和 Leavesclip。`clip` 模式从 paperweight 缓存读取原版 26.3 服务端，并按 Leavesclip 清单校验 SHA-256。也可通过 `--mojang-server` 指定现有的原版 Jar。测试跳过外部语言目录下载，直接校验包内资源。Minecraft Services 发现接口或公钥请求的读取超时会单独记录，不影响离线回环协议判定。

### 对照 Lophine

`--mode all` 已包含包内接口与资源检查，以下独立命令还会读取上游源码。要复现本次对照，需有一个检出到 `ver/26.3` 的 `e767de7` 的 Lophine 副本。将示例路径替换为该目录。比较内容包括配置模块、类型、默认值、重启标记、协议映射、规则元数据、插件 API、内置脚本、AMS 和 TIS 语言文件及 Org 动作文本。构建和运行 Leaves 均无需上游目录。

```bash
reference=../Lophine
test "$(git -C "$reference" rev-parse HEAD)" = e767de7059586d2a7d0c082efbbab6d4ee29a74b &&
python3 -B rsc/check_reference.py "$reference" \
  --jar leaves-server/build/libs/leaves-bundler-26.3-R0.1-SNAPSHOT.jar
```

## 复原开发机的目录结构

需要恢复工作区布局时，在空目录内将 `port/carpet-audit-26.3` 分支克隆为 `source`，然后从该空目录执行以下命令。下列步骤只还原跟踪文件并应用补丁，候选 Jar 和本机备份单独保留。

```sh
export WORKSPACE="$PWD"
cp -R source/rsc/notes source/rsc/server source/rsc/logs .
cp source/rsc/build.sh source/rsc/交接文档.md .
cp source/rsc/WORKSPACE.md README.md
./build.sh patches
python3 -B notes/testplugin/check_languages.py
```

[测试插件](notes/testplugin/src) 会在独立测试世界中操作实体和方块，仅供本地隔离回归。正式服请参阅[部署说明](server/部署说明.md)。仓库不含私人世界、实际服配置、账号数据或构建缓存。历史日志链接仅在保留原始记录的工作区内可用。

基线 `carpet-156` 对应 Leaves `61984ac` 加本地已有定制和 156 项已接入行为。[基线摘要](logs/carpet-156-checks.log) 与 [Jar 校验值](logs/carpet-156-sha256.txt) 供比对。不同 Git 提交、构建时间和工具链会影响构建产物的哈希。
