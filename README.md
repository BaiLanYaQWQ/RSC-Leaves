# RSC-Leaves 已迁移至 [RedVein（红脉）](https://github.com/BaiLanYaQWQ/RedVein)

我的 RSC 生电服核心现已更名为 **RedVein**。后续开发、下载和问题反馈都在新仓库进行。本仓库保留原名、历史提交和旧版发布，方便查阅与回退。

**[前往新仓库](https://github.com/BaiLanYaQWQ/RedVein) · [下载最新服务端](https://github.com/BaiLanYaQWQ/RedVein/releases/latest) · [安装与升级](https://github.com/BaiLanYaQWQ/RedVein/blob/main/rsc/server/部署说明.md) · [反馈问题](https://github.com/BaiLanYaQWQ/RedVein/issues)**

## 从 RSC-Leaves 26.3 升级

停服并完整备份世界、配置、插件和核心，先在副本中试跑。RedVein 26.3 使用 Java 25，请更新启动脚本中的 Jar 名称并保留 `carpet/general.yml`。

- 单份 `leaves.yml` 或 `Leaves.yml` 在首次启动时会自动改名为 `redvein.yml`。不要提前把示例复制为新配置。
- 已有 `redvein.yml` 时优先使用它，保留旧文件。若只有两份不同的旧配置，服务端会停止启动。可用 `--redvein-settings Leaves.yml` 指定迁移来源。
- 需要回退时，请一起恢复旧核心、存档和配套配置。

[旧版 README](https://github.com/BaiLanYaQWQ/RSC-Leaves/blob/carpet-494/README.md) · [旧版 carpet-494 下载](https://github.com/BaiLanYaQWQ/RSC-Leaves/releases/tag/carpet-494)
