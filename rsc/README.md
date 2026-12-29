# RSC-Leaves 工程文件

仓库根目录对应开发机工作区的 `source/`，保留 Leaves 的 Git 历史和 Gradle 目录结构。`rsc/` 保存配套说明、测试源码、示例配置、启动脚本和验收摘要。每次记录新版本时，同步源码和配套文件。

## 从源码构建

使用 JDK 25，在仓库根目录运行以下命令。

```sh
./gradlew applyAllPatches
./gradlew :leaves-server:createLeavesclipJar
```

产物在 `leaves-server/build/libs/`。切换补丁版本后，先重新应用补丁，再编译。请勿在生成目录中保留唯一一份修改。

## 复原开发机的目录结构

如果需要使用 [交接文档](交接文档.md) 中的脚本，请在空工作目录内克隆本仓库并命名为 `source`，然后在该工作目录执行以下命令。

```sh
export WORKSPACE="$PWD"
cp -R source/rsc/notes source/rsc/server source/rsc/logs .
cp source/rsc/build.sh source/rsc/交接文档.md .
./build.sh patches
./build.sh
python3 notes/testplugin/check_languages.py
```

[测试插件](notes/testplugin/src) 会在独立测试世界中操作实体和方块，仅供本地隔离回归。正式服请参阅[部署说明](server/部署说明.md)。仓库不含私人世界、实际服配置、账号数据或构建缓存。历史日志链接仅在保留原始记录的工作区内可用。

基线 `carpet-156` 对应 Leaves `61984ac` 加本地已有定制和 156 项已接入行为。[基线摘要](logs/carpet-156-checks.log) 与 [Jar 校验值](logs/carpet-156-sha256.txt) 供比对。不同 Git 提交、构建时间和工具链会影响构建产物的哈希。
