# RSC-Leaves 自用服工作区

我用这套核心维护自己的 RSC 生电服。当前基于 Leaves 26.3（`61984ac`）和 Paper 26.3 #248，使用 JDK 25。源码和配置示例保存在仓库 [BaiLanYaQWQ/RSC-Leaves](https://github.com/BaiLanYaQWQ/RSC-Leaves)。仓库根目录对应本机的 `source/`。

## 当前进度

开发分支 [`port/carpet-audit-26.3`](https://github.com/BaiLanYaQWQ/RSC-Leaves/tree/port/carpet-audit-26.3) 于 2026-12-30 保存进度 `029600d`。核心 `274e193` 已构建，双线刷线机已实测通过。两个手动测试服已停机并保留世界。

**继续时先看[交接文档](交接文档.md#续跑整包验收)。** 用 `backups/carpet-audit-20261230-029600d/` 的两个候选包运行 `--mode all`。目前只完成[分项验证](logs/carpet-audit-029600d-checks.log)，`server/` 仍保留上一版。对照 [Lophine `e767de7`](https://github.com/LophineLabs/Lophine/tree/e767de7059586d2a7d0c082efbbab6d4ee29a74b) 的[规则索引](notes/Carpet规则索引.md)列出 494 项有效配置，默认可见 482 项。

## 上一版分发包

本机 `server/` 中的 Leavesclip 和 Bundler 来自 `6dba9a9`，对应验收标签 `carpet-492`。在本工作区运行 `sha256sum -c logs/carpet-492-sha256.txt` 可核对这两个文件。验收记录在 `logs/carpet-492-checks.log`。`backups/carpet-492/` 保存原包副本、Git 备份和仅供本机复查的测试日志。重新构建会写入新的编译时间，校验值也会改变。只更新分发目录，实际服使用的核心和世界仍须按部署流程备份、试跑和换包。

上一版对照 Lophine `ver/26.3` 的 `7225891`。494 项配置中有 492 项接入行为，默认隐藏其中 12 项。`ctrlQCraftingFix` 和 `testRule` 保留存储和同步。具体功能与限制见 `notes/RSC-Carpet.md` 和 `notes/Carpet规则索引.md`。每次验收以对应版本的 `logs/` 摘要为准。

| 位置 | 用途 |
| --- | --- |
| `source/README.md` | 面向本服的安装步骤和常用命令 |
| `server/` | 构建好的核心、示例、启动脚本和 `部署说明.md` |
| `source/` | Git 工作树，`port/carpet-audit-26.3` 保存本轮开发进度，`main` 保留上一版 |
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
(cd source && ./gradlew applyAllPatches && ./gradlew build :leaves-server:createLeavesclipJar --continue)
```

`./build.sh` 会重新构建并直接覆盖 `server/` 中的两个 Jar。验收时保留同批产物，校验值与实际发布的文件一一对应。首次试跑把 `server/leaves-26.3.jar`、`server/start.sh` 复制到全新目录再执行 `MEMORY=4G bash start.sh`。先阅读 Minecraft EULA，仅在接受后编辑测试目录里的 `eula.txt`。正式服升级前一并备份核心、插件、配置和全部世界。

## 本服设置

- 停服后在 `leaves.yml` 的 `settings.protocol` 下启用 `leaves-carpet-support`。完整 Scarpet 默认随协议开启，先检查主世界的 `scripts/`。保留受限模式时将 `leaves-carpet-full-scarpet` 设为 `false` 并重启。
- 开发版玩家命令默认临时生效，点击「永久更改」或使用 `/carpet setDefault <规则名> <值>` 保存。`carpet/general.yml` 保存一般规则。7 项共享配置以 `leaves.yml` 为准。`/bot` 和 `/player` 保留独立存档。
- 新配置默认关闭 Paper 启动版本检查。已有配置在 `config/paper-global.yml` 里设 `update-checker.enabled: false`，然后重启。
- 中文注释保存在 `LeavesConfigComments.java`。`notes/注释表-最终版.json` 用于维护叶子配置项，修改时同步两边。保存后自动去除重复注释并保留文件头。

## 版本管理

在 `source/` 中提交代码和补丁。生成的 Minecraft 源码会在重新应用补丁时重建，行为改动要保留在 `leaves-server/minecraft-patches/` 等受控目录内。工作区的说明、配置示例和测试更新后同步到 `source/rsc/`。私有配置、存档和密钥留在仓库之外。

用 `git -C source log -1 --oneline` 确认当前提交，`git -C source tag --list 'carpet-*'` 查看检查点。要重建早期版本，在空目录执行 `git -C source worktree add --detach ../baseline-492 carpet-492`，按该版本的说明构建。回滚正式服时同时恢复相应时间点的世界和配置。
