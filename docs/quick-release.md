# 快速发版与应急回退覆盖包流水线（Quick Release Pipeline）

`.github/workflows/quick-release.yml` 面向线上闪退止血与单通道紧急修复场景，通过 `workflow_dispatch` 提供两条隔离通道，**不修改 `main` 分支、不改动 `CHANGELOG.md`、不破坏既有 `publish-release.yml` / `release-train.yml` / `release-cf.yml`**。

## 支持模式

1. **`rollback`（应急回退覆盖包）**
   - 仅允许输入**已存在的稳定版 Git tag**（如 `phone-v0.10.4`、`wear-v0.9.5`、`installer-v0.9.1`、`vivo-v0.9.0`，或 `phone`/`wear` 对应的 `vX.Y.Z`）。
   - 检出该稳定版 tag（detached HEAD），**仅递增目标通道的版本号与 `versionCode`**，确保 Android / 穿戴端允许高版本覆盖安装，并保证 `release-cf.yml` 按 SemVer 降序选为最新指针。
   - 复用正式签名 Secrets 构建并校验签名证书、`SHA256SUMS.txt`，发布 GitHub Release 并按需触发 `release-cf.yml` 同步下载镜像与官网 `/api/releases`。
2. **`hotfix`（热修复快速发版）**
   - 允许从指定分支、tag 或 commit SHA 快速执行单通道构建、签名与发版，避免顺带夹带无关未合入改动。

## 输入参数

| 参数 | 必填 | 默认值 | 说明 |
| :--- | :--- | :--- | :--- |
| `mode` | 是 | `rollback` | `rollback` 或 `hotfix`。 |
| `channel` | 是 | `phone` | 白名单通道：`phone` / `wear` / `installer` / `vivo`。 |
| `source_ref` | 是 | - | `rollback` 须为稳定版 tag；`hotfix` 支持分支、tag 或提交 SHA。 |
| `new_version` | 是 | - | 目标 SemVer（如 `0.10.6`），必须严格高于 `source_ref` 与当前 `main`/线上最新版本。 |
| `new_version_code` | 否 | 留空 | 留空自动取 `max(source, main) + 1`；填写则须为正整数且严格大于基线最大值。 |
| `notes` | 否 | 留空 | 自定义 Release 说明；留空自动生成含来源引用与新版本号的说明。 |
| `sync_website` | 否 | `true` | 发版后触发 `release-cf.yml` 同步 `car.otrong.com` 镜像与 `otrong.com/api/releases`。 |
| `dry_run` | 否 | `true` | 安全演练模式；默认 `true`，仅校验参数、标签、单调递增与签名 Secrets，不构建、不发版、不同步。 |
| `confirm_release` | 否 | 留空 | 正式执行（`dry_run=false`）时必填，须等于目标标签（如 `phone-v0.10.6`）或 `CONFIRM`。 |

## 安全护栏

- **通道与模式白名单**：`scripts/lib/quick-release.mjs` 仅放行 `rollback`/`hotfix` 与 `phone`/`wear`/`installer`/`vivo`。
- **版本单调递增校验**：同时校验目标 SemVer 与 `versionCode` 严格高于 `source_ref`、`main` 当前版本及线上已发布最新版本，防止覆盖安装降级或官网指针回退。
- **标签防冲突**：目标 tag 或 GitHub Release 已存在时立即失败，拒绝覆盖线上发布。
- **默认演练 + 二次确认**：`dry_run` 默认为 `true`；正式发版必须显式填写 `confirm_release`。
- **签名与校验和**：复用既有正式 Secrets（`COMPANION_*`、`COMPANION_V3_*`、`COMPANION_SIGNING_LINEAGE_BASE64`、`INSTALLER_*`、`VIVO_SIGN_*`），校验 APK 证书指纹与 `SHA256SUMS.txt`；`vivo` 严格以 `--prerelease --latest=false` 发布，单通道均以 `--latest=false` 发布。
- **并发锁**：`concurrency.group = pocket-car-quick-release`（`cancel-in-progress: false`），避免多发版踩踏。

## 发版后核验

- 确认目标 GitHub Release 已创建且含完整安装包与 `SHA256SUMS.txt`。
- 若启用官网同步，确认 `release-cf.yml` 完成并核验 `https://otrong.com/api/releases` 与 `https://car.otrong.com/latest.json`（及 `vivo/latest.json`）。
- 本地校验脚本与单测：`node --test scripts/test-quick-release.mjs`。

## 纯版本号 PR 的 CI 加速（保持必过检查 `build` 为绿）

`Protect main` 规则集将 `build` 设为必过状态检查（required status check）。为避免纯升号 / `CHANGELOG.md` PR（如 `release/*`）重复耗时约 7–8 分钟重跑完整 Android/穿戴构建，`.github/workflows/build.yml` 在 `pull_request` 事件下调用 `quick-release.mjs check-version-only` 进行严格判定：

- **仅当**全部改动文件严格限定在 `CHANGELOG.md` 与各通道版本文件白名单内，且非 `CHANGELOG.md` 文件的每一行 diff **仅修改** `versionCode` / `versionName` / `"version"` 时，跳过重型 Android SDK 安装与 `build.ps1` 构建，仅运行秒级 Node 校验单测并正常报告 `build` = `success`。
- 涉及任何代码、依赖、权限、构建配置或 `push` 到 `main` 时，仍完整执行全量 `Build and test`，不削弱任何检查。
