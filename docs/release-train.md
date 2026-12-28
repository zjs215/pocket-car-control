# 一键发版编排工作流（Release Train）

`.github/workflows/release-train.yml` 用于在 `main` 分支 CI 全绿后，通过一次 `workflow_dispatch` 触发，按安全顺序串联品牌包签发（可选）、`phone`、`wear`、`vivo` 通道发布与 `car.otrong.com` / `otrong.com` 双站同步核验。

> 该工作流仅做编排与复用，**不修改、不破坏**既有独立工作流（`publish-release.yml`、`build-vivo-watch.yml`、`release-cf.yml`、`sign-brand-pack.yml`）。

## 输入参数

| 参数 | 必填 | 默认值 | 说明 |
| :--- | :--- | :--- | :--- |
| `version` | 是 | - | 目标版本号，SemVer 格式（例如 `0.7.3`）。 |
| `channels` | 是 | `phone,wear` | 逗号分隔通道列表，可选 `phone`、`wear`、`vivo`，按 `phone -> wear -> vivo` 顺序执行。 |
| `phone_version_code` | 否 | 留空 | 留空自动 `+1`；填写则须严格大于 `android/app/build.gradle` 当前值。 |
| `wear_version_code` | 否 | 留空 | 留空自动 `+1`；填写则须严格大于穿戴端各清单（`android/watch/build.gradle`、`band/src/manifest.json`、`band/lite-version.json`）当前最大值。 |
| `vivo_version_code` | 否 | 留空 | 留空自动 `+1`；填写则须严格大于 `vivo/watch/src/manifest.json` 当前值。 |
| `brand_packs` | 否 | 留空 | 可选：空格分隔的 `brand-packs/` 规则文件名（如 `aion.json arcfox.json`），透传并复用 PR #215 新增的 `sign-brand-pack.yml`。 |
| `min_phone_version_code` | 否 | 留空 | 可选：透传给 `sign-brand-pack.yml` 的 `min_phone_version_code`。 |
| `dry_run` | 否 | `true` | 安全演练模式。默认 `true`，仅校验输入、检查 `main` CI 与标签冲突并输出计划到 Step Summary，不升号、不签名、不发版、不同步。 |

## 执行阶段与安全机制

1. **`preflight`**：校验 SemVer、通道参数与可选 `brand_packs` 文件存在性；检查最新 `main` 分支 `build.yml` CI 状态；检测目标 GitHub Release 标签（`phone-v*` / `wear-v*` / `vivo-v*`）是否冲突；检测 `BRANDPACK_SIGN_KEY_PEM`（kid `50d365f3cdc03364`）与 `vivo` 签名 Secrets 是否就绪（绝不输出任何密钥值）。
2. **`sign-brand-packs`**（可选，仅 `dry_run: false` 且传入 `brand_packs`）：直接复用既有 `sign-brand-pack.yml` 工作流与 `BRANDPACK_SIGN_KEY_PEM` Secret，不重复实现签名逻辑。
3. **`bump-and-tag`**（仅 `dry_run: false`）：仅更新所选通道的版本文件并提交至 `main`（保留 `android/watch/build.gradle` 中历史 flavor 固定版本号不被误改）。
4. **顺序发布**：
   - `phone`：调用 `publish-release.yml`（`channel=phone`，APK v3.1 双签）并等待完成；
   - `wear`：调用 `publish-release.yml`（`channel=wear`）并等待完成；
   - `vivo`：复用 `scripts/build-vivo-watch.sh` 构建 `.rpk`，严格使用 **`--prerelease --latest=false`** 发布 `vivo-v*`，确保零 `vivo` / `.brandpack` 泄漏进主 `latest.json`。
5. **`sync-and-verify`**：触发 `release-cf.yml` 双站同步并核验：
   - `https://car.otrong.com/latest.json`（零 `vivo` / `.brandpack` 泄漏）
   - `https://car.otrong.com/updates/latest.json`（零 `vivo` / `.brandpack` 泄漏）
   - `https://car.otrong.com/vivo/latest.json`
   - `https://otrong.com/api/releases`
   - `https://otrong.com/brands/catalog.json`

同时配置 `concurrency`（`group: pocket-car-release-train`，`cancel-in-progress: false`），避免多发车并发踩踏。

## 按端更新日志（Release Notes）

`publish-release.yml` 与 `release-train.yml` 通过 `scripts/lib/release-notes.mjs` 按通道提取 `CHANGELOG.md` 中面向用户的更新说明（`phone` / `wear` / `vivo` / `zepp` / `installer` 严格隔离，绝不跨端混入），书写模板与校验命令见 [docs/changelog-template.md](changelog-template.md)。
