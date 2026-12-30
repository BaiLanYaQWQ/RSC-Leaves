# RSC-Leaves 自用服工作区

我用这套核心维护自己的 RSC 生电服。当前基于 Leaves 26.3（`61984ac`）和 Paper 26.3 #248，使用 JDK 25。源码和配置示例保存在仓库 [BaiLanYaQWQ/RSC-Leaves](https://github.com/BaiLanYaQWQ/RSC-Leaves)。仓库根目录对应本机的 `source/`。

## 当前验收版

[下载 Leavesclip](https://github.com/BaiLanYaQWQ/RSC-Leaves/releases/download/carpet-494/leaves-26.3.jar) · [发布说明和校验文件](https://github.com/BaiLanYaQWQ/RSC-Leaves/releases/tag/carpet-494) · [生电模式默认行为](server/部署说明.md#leaves-生电模式)

主分支 [`main`](https://github.com/BaiLanYaQWQ/RSC-Leaves/tree/main) 的本服核心为 `26.3-DEV-port/carpet-audit-26.3@60321df`，整包验证工具为 `1b6ded7`。对照 [Lophine `066b3d2`](https://github.com/LophineLabs/Lophine/tree/066b3d2e7b519005a7b04331ad2cfde545412202)，494 项有效配置均已从客户端改值、同步并还原。默认可见 482 项，见[规则索引](notes/Carpet规则索引.md)。

`server/` 已成对更新 Leavesclip 和 Bundler。运行 `sha256sum -c logs/carpet-494-sha256.txt` 核对本机分发包。[整包验收记录](logs/carpet-494-checks.log)涵盖 11 组隔离测试和启动脚本。正式服未换包，两个手动刷线测试服仍处于关闭状态，世界保留。复测和回退步骤见[交接文档](交接文档.md)。

## 备份位置

`backups/carpet-494-60321df/` 保存本次 Git 备份及换包前后的文件。`prior/server/` 为上一版 `carpet-492`，对应 `6dba9a9`。进入 `prior/` 后运行 `sha256sum -c carpet-492-sha256.txt` 验证。`verified/server/` 为本次验收包。`RSC-Leaves-carpet-494.bundle` 保存发布分支和历史标签，`acceptance-logs.tar.gz` 只在本机保留，含完整验收输出、JUnit 报告及额外的生电模式测试。历史归档 `backups/carpet-492/` 仍保留。独立重编译会写入新的时间戳，校验值会改变。

| 位置 | 用途 |
| --- | --- |
| `source/README.md` | 面向本服的安装步骤和常用命令 |
| `server/` | 构建好的核心、示例、启动脚本和 `部署说明.md` |
| `source/` | Git 工作树，`main` 保存本轮验收版，`archive/main-20261230` 保留原主分支 |
| `source/rsc/` | 随提交保存的说明、脚本和测试。本文件的仓库副本为 `rsc/WORKSPACE.md` |
| `gradle-home/` | 本机依赖和 wrapper 缓存 |
| `notes/testplugin/` | 仅用于隔离副本的插件和协议客户端，测试会操作方块、实体与存档 |
| `backups/` | 本机备份，包括移植前的源码包、原核心及校验值 |

## 构建和试跑

以下命令从本工作区执行。切换 Git 版本或修改补丁后，先检查生成目录的未保存改动，再重新应用补丁。用 Gradle 在构建目录生成候选包，保留 `server/` 中的已验收版本。

```bash
git -C source status --short --branch
export JAVA_HOME=/usr/lib/jvm/java-25-openjdk
export PATH="$JAVA_HOME/bin:$PATH"
export GRADLE_USER_HOME="$PWD/gradle-home"
(cd source && ./gradlew applyAllPatches && ./gradlew build :leaves-server:createBundlerJar :leaves-server:createLeavesclipJar --continue)
```

`./build.sh` 会重新构建并直接覆盖 `server/` 中的两个 Jar。验收时保留同批产物，校验值与实际发布的文件一一对应。首次试跑把 `server/leaves-26.3.jar`、`server/start.sh` 复制到全新目录再执行 `MEMORY=4G bash start.sh`。先阅读 Minecraft EULA，仅在接受后编辑测试目录里的 `eula.txt`。正式服升级前一并备份核心、插件、配置和全部世界。

## 本服设置

- 停服后在 `leaves.yml` 的 `settings.protocol` 下启用 `leaves-carpet-support`。完整 Scarpet 默认随协议开启，先检查主世界的 `scripts/`。保留受限模式时将 `leaves-carpet-full-scarpet` 设为 `false` 并重启。
- 玩家直接修改一般规则时默认临时生效，点击「永久更改」或使用 `/carpet setDefault <规则名> <值>` 保存。`carpet/general.yml` 保存一般规则。7 项共享配置以 `leaves.yml` 为准。`/bot` 和 `/player` 保留独立存档。
- 新配置默认关闭 Paper 启动版本检查。已有配置在 `config/paper-global.yml` 里设 `update-checker.enabled: false`，然后重启。
- 中文注释保存在 `LeavesConfigComments.java`。`notes/注释表-最终版.json` 用于维护叶子配置项，修改时同步两边。保存后自动去除重复注释并保留文件头。

## 版本管理

在 `source/` 中提交代码和补丁。生成的 Minecraft 源码会在重新应用补丁时重建，行为改动要保留在 `leaves-server/minecraft-patches/` 等受控目录内。工作区的说明、配置示例和测试更新后同步到 `source/rsc/`。私有配置、存档和密钥留在仓库之外。

用 `git -C source log -1 --oneline` 确认当前提交，`git -C source tag --list 'carpet-*'` 查看检查点。要重建早期版本，在空目录执行 `git -C source worktree add --detach ../baseline-492 carpet-492`，按该版本的说明构建。回滚正式服时同时恢复相应时间点的世界和配置。
