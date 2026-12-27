# 停车位离线识别引擎包（`.ocrpack`）构建与签发说明

本目录承载口袋车控手机端按需离线车位 OCR 资源包（`parking-ocr-arm64-v8a.ocrpack`）的反射桥接层与原生 JNI 源码，严格对齐 `ParkingOcrEngine` 的加载契约与离线验签规范，**不进入主应用 `:app` 默认构建图**，保持手机端主包 `pocket-car-control.apk` 恒定约 `4.05 MiB`。

## 1. 引擎方案选型与对比

| 对比项 | RapidOCR-NCNN + PP-OCRv3 FP16（当前采用） | ML Kit Text Recognition Chinese 16.0.1 拆包 |
| --- | --- | --- |
| 开源协议与再分发 | **Apache-2.0 / BSD-3-Clause**（RapidOCR Apache-2.0、PaddleOCR PP-OCRv3 Apache-2.0、Tencent ncnn BSD-3-Clause、opencv-mobile Apache-2.0、clipper BSL-1.0），可合规上传夸克网盘与自建 CDN | Google 专有闭源二进制（受 ML Kit 服务条款约束，不支持拆出 `.so` 在第三方网盘独立分发，且包含遥测上报逻辑） |
| 压缩后 `.ocrpack` 体积 | **约 7.5 – 8.2 MiB**（`ncnnoptimize` FP16 权重约 5.1 MiB + `libparking_rapidocr.so` 约 2.5 MiB + `classes.dex` 约 2 KiB） | 约 7.5 – 9.0 MiB（`.so` 约 5.6 MiB + 模型 1.83 MiB + Dagger/Tasks/Transport 运行时 DEX 约 1.6 MiB） |
| 私有目录模型加载 | **原生 POSIX 文件路径直读**（`modelsDir` 直接传给 `ncnn::Net::load_param/load_model`，兼容 Android 9 ~ Android 16，零反射灰名单） | 强耦合宿主 `Context.getAssets()` 下的 `assets/mlkit-google-ocr-models/`，外部目录挂载需灰名单反射或受限于 API 30+ |
| Android 15/16 16KB 页大小 | NDK 编译显式开启 `-Wl,-z,max-page-size=16384` 与 `-static-openmp`，自动审计 ELF `LOAD` 段对齐与系统库白名单 | 依赖上游闭源发版周期 |

## 2. `.ocrpack` 包内标准结构

```text
parking-ocr-arm64-v8a.ocrpack (ZIP Deflate)
├── ocr-manifest.sig                      # ECDSA P-256 (kid=50d365f3cdc03364) 签名信封（type="parking-ocr-pack"）
├── classes.dex                           # com.otrong.carcontrol.ocr.OcrPackEntry#recognize(Context, File, Bitmap)
├── lib/
│   └── arm64-v8a/
│       └── libparking_rapidocr.so        # 16KB 页对齐、静态链接 ncnn + opencv-mobile + libomp
└── models/
    ├── ch_PP-OCRv3_det_infer.param
    ├── ch_PP-OCRv3_det_infer.bin
    ├── ch_PP-OCRv3_rec_infer.param
    ├── ch_PP-OCRv3_rec_infer.bin
    ├── ch_ppocr_mobile_v2.0_cls_infer.param
    ├── ch_ppocr_mobile_v2.0_cls_infer.bin
    └── ppocr_keys_v1.txt
```

## 3. 一键签发工作流（GitHub Actions）

在仓库 **Actions → `build-ocr-pack` → Run workflow** 中点击运行即可：
- 输入参数（均有默认值，直接点绿按钮即可）：
  - `version`：引擎包版本号（默认 `1.0.0`，支持多版本并存如 `1.1.0`）
  - `min_phone_version_code`：最低手机端构建号（默认 `242`）
  - `fp16_models`：是否启用 `ncnnoptimize` FP16 无损半精度权重压缩（默认 `true`，包体约 `7.7 MiB`）
- 产出 Artifact：
  - `parking-ocr-pack-signed`（当仓库已配置统一签名密钥 `kid=50d365f3cdc03364` 时自动产出）：含已签名的 `parking-ocr-arm64-v8a.ocrpack`、`latest.json` 与 `SHA256SUMS.txt`，下载后**可直接丢入夸克网盘分享文件夹供车主本地导入**，或同步上传至 `https://car.otrong.com/ocr/`。
  - `parking-ocr-pack-unsigned`：未签名原始包与 `ocr-manifest.json`（供离线审计或本地用 `scripts/sign-brand-pack.ps1` 手动签发）。

## 4. 客户端多版本并存与无缝迁移目录结构

```text
getNoBackupFilesDir()/parking-ocr/
├── active.json                           # 当前激活指针 {"schema":1,"engineId":"rapidocr-ncnn-zh","version":"1.0.0"}
└── packages/
    └── rapidocr-ncnn-zh/
        ├── 1.0.0/                        # 旧版单槽位 current/ 首次访问时自动校验并原子迁移至此
        │   ├── installed.json
        │   ├── classes.dex               # Android 14+ 只读保护
        │   ├── lib/arm64-v8a/*.so        # Android 14+ 只读保护
        │   └── models/*
        └── 1.1.0/                        # 新版本并存安装，可在停车页「引擎管理」中一键切换或单版删除
```
