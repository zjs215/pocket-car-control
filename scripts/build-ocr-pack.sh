#!/usr/bin/env bash
set -euo pipefail

# Build and optionally sign parking-ocr-arm64-v8a.ocrpack (RapidOCR-NCNN + PP-OCRv3).
#
# Modes:
# 1. Full build (default): fetches SHA-256-pinned official Tencent/ncnn, nihui/opencv-mobile,
#    and RapidAI/RapidOcrAndroidNcnn sources/models, compiles classes.dex + 16KB-aligned
#    arm64-v8a libparking_rapidocr.so, optimizes FP16 models, packages unsigned .ocrpack,
#    and (when --sign-key-file is supplied) produces ECDSA-signed .ocrpack + latest.json.
# 2. Stage packaging (--package-stage <dir>): packages & signs an already-built directory
#    containing classes.dex, lib/<abi>/*.so, and models/* (used by fast local verification).

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"

ENGINE_ID="rapidocr-ncnn-zh"
PACK_VERSION="1.0.0"
MIN_PHONE_CODE="242"
ABI="arm64-v8a"
ENTRY_CLASS="com.otrong.carcontrol.ocr.OcrPackEntry"
FP16_MODELS="true"
DOWNLOAD_BASE_URL="https://car.otrong.com/ocr"
OUT_DIR="${REPO_ROOT}/artifacts/ocr-pack"
SIGN_KEY_FILE=""
PACKAGE_STAGE_DIR=""
EXPLICIT_NDK_HOME=""

# Pinned upstream SHA-256 digests (Apache-2.0 / BSD-3-Clause).
RAPIDOCR_URL="https://github.com/RapidAI/RapidOcrAndroidNcnn/archive/refs/tags/1.1.0.tar.gz"
RAPIDOCR_SHA256="1a839d84f626cbca11ac25610550b81aaaf6292995cc4127ac3902915ba72e8a"

NCNN_ANDROID_URL="https://github.com/Tencent/ncnn/releases/download/20261020/ncnn-20261020-android.zip"
NCNN_ANDROID_SHA256="62a9edb493ceb42a5c9cbf2d3a79b3f44bff06c625134ffb64d183dcc42c25fc"

NCNN_HOST_URL="https://github.com/Tencent/ncnn/releases/download/20261020/ncnn-20261020-ubuntu-2404.zip"
NCNN_HOST_SHA256="d3b2dcc98f454424911c2bfe3589c0431f07591b7b2d193f18911be6b1ffc28c"

OPENCV_ANDROID_URL="https://github.com/nihui/opencv-mobile/releases/download/v38/opencv-mobile-4.14.0-android.zip"
OPENCV_ANDROID_SHA256="2169b7cf49dcd8c314ea99efaa8106ce5de282ab01835cf34df08ed133cbbc9f"

while [[ $# -gt 0 ]]; do
  case "$1" in
    --engine-id) ENGINE_ID="$2"; shift 2 ;;
    --version) PACK_VERSION="$2"; shift 2 ;;
    --min-phone-code) MIN_PHONE_CODE="$2"; shift 2 ;;
    --fp16) FP16_MODELS="$2"; shift 2 ;;
    --download-base-url) DOWNLOAD_BASE_URL="${2%/}"; shift 2 ;;
    --ndk-home) EXPLICIT_NDK_HOME="$2"; shift 2 ;;
    --out-dir) OUT_DIR="$2"; shift 2 ;;
    --sign-key-file) SIGN_KEY_FILE="$2"; shift 2 ;;
    --package-stage) PACKAGE_STAGE_DIR="$2"; shift 2 ;;
    *) echo "Unknown argument: $1" >&2; exit 2 ;;
  esac
done

if [[ ! "${PACK_VERSION}" =~ ^[0-9]{1,6}\.[0-9]{1,6}\.[0-9]{1,6}$ ]]; then
  echo "Invalid --version '${PACK_VERSION}' (expected X.Y.Z)" >&2
  exit 2
fi
if [[ ! "${MIN_PHONE_CODE}" =~ ^[1-9][0-9]{0,8}$ ]]; then
  echo "Invalid --min-phone-code '${MIN_PHONE_CODE}'" >&2
  exit 2
fi

WORK_TMP="$(mktemp -d "${TMPDIR:-/tmp}/pcc-ocrpack-XXXXXX")"
cleanup() {
  rm -rf "${WORK_TMP}"
}
trap cleanup EXIT

fetch_verified() {
  local url="$1"
  local expected_sha="$2"
  local dest="$3"
  curl -fsSL --retry 3 --max-time 180 -o "${dest}" "${url}"
  local actual_sha
  actual_sha="$(sha256sum "${dest}" | awk '{print $1}')"
  if [[ "${actual_sha}" != "${expected_sha}" ]]; then
    echo "SHA-256 mismatch for ${url}: expected ${expected_sha}, got ${actual_sha}" >&2
    exit 1
  fi
}

STAGE_DIR="${WORK_TMP}/stage"
mkdir -p "${STAGE_DIR}/lib/${ABI}" "${STAGE_DIR}/models" "${OUT_DIR}"

if [[ -n "${PACKAGE_STAGE_DIR}" ]]; then
  cp -f "${PACKAGE_STAGE_DIR}/classes.dex" "${STAGE_DIR}/classes.dex"
  cp -f "${PACKAGE_STAGE_DIR}/lib/${ABI}/"*.so "${STAGE_DIR}/lib/${ABI}/"
  cp -rf "${PACKAGE_STAGE_DIR}/models/." "${STAGE_DIR}/models/"
else
  : "${ANDROID_HOME:?ANDROID_HOME must be set}"
  ANDROID_JAR="${ANDROID_HOME}/platforms/android-36/android.jar"
  D8_BIN="${ANDROID_HOME}/build-tools/36.0.0/d8"
  if [[ ! -f "${ANDROID_JAR}" ]]; then
    ANDROID_JAR="$(find "${ANDROID_HOME}/platforms" -name "android.jar" | sort -V | tail -n 1)"
  fi
  if [[ ! -x "${D8_BIN}" ]]; then
    D8_BIN="$(find "${ANDROID_HOME}/build-tools" -name "d8" | sort -V | tail -n 1)"
  fi
  if [[ -n "${EXPLICIT_NDK_HOME}" ]]; then
    RESOLVED_NDK_HOME="${EXPLICIT_NDK_HOME}"
  elif [[ -d "${ANDROID_HOME}/ndk" ]]; then
    RESOLVED_NDK_HOME="$(find "${ANDROID_HOME}/ndk" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -n 1)"
  elif [[ -n "${ANDROID_NDK_LATEST_HOME:-}" && -d "${ANDROID_NDK_LATEST_HOME}" ]]; then
    RESOLVED_NDK_HOME="${ANDROID_NDK_LATEST_HOME}"
  else
    RESOLVED_NDK_HOME="${ANDROID_NDK_HOME:-}"
  fi
  test -f "${ANDROID_JAR}"
  test -x "${D8_BIN}"
  test -d "${RESOLVED_NDK_HOME}"
  echo "Using Android NDK: ${RESOLVED_NDK_HOME}"

  echo "=== [1/4] Compiling Java bridge OcrPackEntry -> classes.dex ==="
  mkdir -p "${WORK_TMP}/javac-classes" "${WORK_TMP}/dex-out"
  javac --release 8 -encoding UTF-8 \
    -cp "${ANDROID_JAR}" \
    -d "${WORK_TMP}/javac-classes" \
    "${REPO_ROOT}/ocr-pack/java/com/otrong/carcontrol/ocr/OcrPackEntry.java"
  (
    cd "${WORK_TMP}/javac-classes"
    jar --create --file "${WORK_TMP}/bridge.jar" .
  )
  "${D8_BIN}" --release --min-api 28 --lib "${ANDROID_JAR}" \
    --output "${WORK_TMP}/dex-out" "${WORK_TMP}/bridge.jar"
  cp -f "${WORK_TMP}/dex-out/classes.dex" "${STAGE_DIR}/classes.dex"

  echo "=== [2/4] Fetching SHA-256-pinned ncnn, opencv-mobile, and RapidOCR sources ==="
  DEPS_DIR="${WORK_TMP}/deps"
  mkdir -p "${DEPS_DIR}"
  fetch_verified "${RAPIDOCR_URL}" "${RAPIDOCR_SHA256}" "${DEPS_DIR}/rapidocr.tar.gz"
  fetch_verified "${NCNN_ANDROID_URL}" "${NCNN_ANDROID_SHA256}" "${DEPS_DIR}/ncnn-android.zip"
  fetch_verified "${OPENCV_ANDROID_URL}" "${OPENCV_ANDROID_SHA256}" "${DEPS_DIR}/opencv-android.zip"

  tar -xzf "${DEPS_DIR}/rapidocr.tar.gz" -C "${DEPS_DIR}"
  unzip -q "${DEPS_DIR}/ncnn-android.zip" -d "${DEPS_DIR}"
  unzip -q "${DEPS_DIR}/opencv-android.zip" -d "${DEPS_DIR}"

  RAPIDOCR_ROOT="${DEPS_DIR}/RapidOcrAndroidNcnn-1.1.0/OcrLibrary/src/main"
  NCNN_CMAKE_DIR="${DEPS_DIR}/ncnn-20261020-android/${ABI}/lib/cmake/ncnn"
  OPENCV_CMAKE_DIR="${DEPS_DIR}/opencv-mobile-4.14.0-android/sdk/native/jni"

  # Allow OpenCV assertions to compile cleanly alongside ncnn headers.
  sed -i 's/INTERFACE_COMPILE_OPTIONS "-fno-rtti;-fno-exceptions"/# INTERFACE_COMPILE_OPTIONS removed/' \
    "${NCNN_CMAKE_DIR}/ncnn.cmake" || true

  echo "=== [3/4] Building 16KB-page-aligned arm64-v8a libparking_rapidocr.so ==="
  CMAKE_BUILD_DIR="${WORK_TMP}/cmake-build"
  cmake -S "${REPO_ROOT}/ocr-pack/cpp" -B "${CMAKE_BUILD_DIR}" -G Ninja \
    -DCMAKE_TOOLCHAIN_FILE="${RESOLVED_NDK_HOME}/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI="${ABI}" \
    -DANDROID_PLATFORM=android-28 \
    -DANDROID_STL=c++_static \
    -DCMAKE_BUILD_TYPE=Release \
    -DNCNN_CMAKE_DIR="${NCNN_CMAKE_DIR}" \
    -DOPENCV_CMAKE_DIR="${OPENCV_CMAKE_DIR}" \
    -DRAPIDOCR_CPP_DIR="${RAPIDOCR_ROOT}/cpp"
  cmake --build "${CMAKE_BUILD_DIR}" --parallel

  SO_OUT="${CMAKE_BUILD_DIR}/libparking_rapidocr.so"
  test -f "${SO_OUT}"

  # Verify ELF NEEDED shared libraries stay strictly within public Android NDK system libs,
  # and verify ELF LOAD segment alignment >= 16384 (0x4000) for Android 15/16+ devices.
  python3 - "${SO_OUT}" << 'PY_ELF_AUDIT'
import re, subprocess, sys
so_path = sys.argv[1]
allowed = {
    "libc.so", "libm.so", "libdl.so", "liblog.so",
    "libandroid.so", "libjnigraphics.so"
}
dyn = subprocess.check_output(["readelf", "-d", so_path], text=True)
needed = re.findall(r"\(NEEDED\)\s+Shared library:\s+\[([^\]]+)\]", dyn)
disallowed = [lib for lib in needed if lib not in allowed]
if disallowed:
    raise SystemExit(f"Disallowed non-system NEEDED libraries in {so_path}: {disallowed}")

ph = subprocess.check_output(["readelf", "-l", "-W", so_path], text=True)
aligns = []
for line in ph.splitlines():
    parts = line.strip().split()
    if parts and parts[0] == "LOAD":
        aligns.append(int(parts[-1], 16))
if not aligns or min(aligns) < 0x4000:
    raise SystemExit(f"ELF LOAD alignment < 16KB (0x4000): {[hex(a) for a in aligns]}")
print(f"ELF audit OK: NEEDED={needed}, LOAD_ALIGN={[hex(a) for a in aligns]}")
PY_ELF_AUDIT

  cp -f "${SO_OUT}" "${STAGE_DIR}/lib/${ABI}/libparking_rapidocr.so"

  echo "=== [4/4] Preparing PP-OCRv3 models (fp16=${FP16_MODELS}) ==="
  SRC_ASSETS="${RAPIDOCR_ROOT}/assets"
  cp -f "${SRC_ASSETS}/ppocr_keys_v1.txt" "${STAGE_DIR}/models/ppocr_keys_v1.txt"
  if [[ "${FP16_MODELS}" == "true" ]]; then
    fetch_verified "${NCNN_HOST_URL}" "${NCNN_HOST_SHA256}" "${DEPS_DIR}/ncnn-host.zip"
    unzip -q "${DEPS_DIR}/ncnn-host.zip" -d "${DEPS_DIR}"
    NCNN_OPT="$(find "${DEPS_DIR}" -path "*/bin/ncnnoptimize" -type f | head -n 1)"
    chmod +x "${NCNN_OPT}"
    for stem in ch_PP-OCRv3_det_infer ch_PP-OCRv3_rec_infer ch_ppocr_mobile_v2.0_cls_infer; do
      "${NCNN_OPT}" \
        "${SRC_ASSETS}/${stem}.param" \
        "${SRC_ASSETS}/${stem}.bin" \
        "${STAGE_DIR}/models/${stem}.param" \
        "${STAGE_DIR}/models/${stem}.bin" \
        65536
    done
  else
    for stem in ch_PP-OCRv3_det_infer ch_PP-OCRv3_rec_infer ch_ppocr_mobile_v2.0_cls_infer; do
      cp -f "${SRC_ASSETS}/${stem}.param" "${STAGE_DIR}/models/${stem}.param"
      cp -f "${SRC_ASSETS}/${stem}.bin" "${STAGE_DIR}/models/${stem}.bin"
    done
  fi
fi

# Compute exact ParkingOcrEngine tree hashes, generate ocr-manifest.json, package unsigned
# .ocrpack, and (when signing key is provided) sign ocr-manifest.sig & package signed .ocrpack.
UNSIGNED_NAME="parking-ocr-${ABI}-unsigned.ocrpack"
SIGNED_NAME="parking-ocr-${ABI}.ocrpack"

python3 - "${STAGE_DIR}" "${OUT_DIR}" "${ENGINE_ID}" "${PACK_VERSION}" "${MIN_PHONE_CODE}" \
  "${ABI}" "${ENTRY_CLASS}" "${UNSIGNED_NAME}" << 'PY_MANIFEST'
import hashlib, json, os, sys, zipfile

stage_dir, out_dir, engine_id, version, min_code, abi, entry_class, unsigned_name = sys.argv[1:]

def sha256_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()

def tree_manifest_sha256(root):
    rels = []
    if os.path.isdir(root):
        for dirpath, _, filenames in os.walk(root):
            for fn in filenames:
                full = os.path.join(dirpath, fn)
                if os.path.isfile(full):
                    rel = os.path.relpath(full, root).replace(os.sep, "/")
                    rels.append(rel)
        rels.sort()
    lines = "".join(f"{r}:{sha256_file(os.path.join(root, r))}\n" for r in rels)
    return hashlib.sha256(lines.encode("utf-8")).hexdigest()

dex_path = os.path.join(stage_dir, "classes.dex")
if not os.path.isfile(dex_path):
    raise SystemExit("Missing classes.dex in stage dir")

manifest = {
    "schema": 1,
    "type": "parking-ocr-pack",
    "engineId": engine_id,
    "version": version,
    "minPhoneVersionCode": int(min_code),
    "abi": abi,
    "entryClass": entry_class,
    "dexSha256": sha256_file(dex_path),
    "nativeSha256": tree_manifest_sha256(os.path.join(stage_dir, "lib", abi)),
    "modelsSha256": tree_manifest_sha256(os.path.join(stage_dir, "models")),
}

manifest_path = os.path.join(out_dir, "ocr-manifest.json")
with open(manifest_path, "w", encoding="utf-8") as f:
    json.dump(manifest, f, ensure_ascii=False, separators=(",", ":"))

def write_deterministic_zip(src_root, zip_dest, extra_files=None):
    entries = []
    for dirpath, _, filenames in os.walk(src_root):
        for fn in filenames:
            full = os.path.join(dirpath, fn)
            rel = os.path.relpath(full, src_root).replace(os.sep, "/")
            entries.append((rel, full))
    if extra_files:
        entries.extend(extra_files)
    entries.sort(key=lambda x: x[0])
    with zipfile.ZipFile(zip_dest, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=9) as zf:
        for arcname, full_path in entries:
            info = zipfile.ZipInfo(arcname, date_time=(2026, 1, 1, 0, 0, 0))
            info.compress_type = zipfile.ZIP_DEFLATED
            info.external_attr = 0o644 << 16
            with open(full_path, "rb") as rf:
                zf.writestr(info, rf.read(), compress_type=zipfile.ZIP_DEFLATED, compresslevel=9)

unsigned_path = os.path.join(out_dir, unsigned_name)
write_deterministic_zip(stage_dir, unsigned_path)
sz = os.path.getsize(unsigned_path)
if sz >= 24 * 1024 * 1024:
    raise SystemExit(f"Unsigned .ocrpack exceeds 24 MiB limit: {sz} bytes")
print(f"Unsigned pack ready: {unsigned_path} ({sz:,} bytes / {sz/(1024*1024):.2f} MiB)")
PY_MANIFEST

if [[ -n "${SIGN_KEY_FILE}" && -s "${SIGN_KEY_FILE}" ]]; then
  PUB_DER="${WORK_TMP}/pub.der"
  PUB_PEM="${WORK_TMP}/pub.pem"
  SIG_BIN="${WORK_TMP}/manifest.sig.bin"
  SIG_JSON="${WORK_TMP}/ocr-manifest.sig"
  MANIFEST_JSON="${OUT_DIR}/ocr-manifest.json"

  openssl pkey -in "${SIGN_KEY_FILE}" -pubout -outform DER -out "${PUB_DER}"
  openssl pkey -in "${SIGN_KEY_FILE}" -pubout -outform PEM -out "${PUB_PEM}"
  KID="$(sha256sum "${PUB_DER}" | cut -c1-16)"
  openssl dgst -sha256 -sign "${SIGN_KEY_FILE}" -out "${SIG_BIN}" "${MANIFEST_JSON}"
  openssl dgst -sha256 -verify "${PUB_PEM}" -signature "${SIG_BIN}" "${MANIFEST_JSON}" >/dev/null

  python3 - "${STAGE_DIR}" "${OUT_DIR}" "${SIG_BIN}" "${MANIFEST_JSON}" "${SIG_JSON}" \
    "${KID}" "${SIGNED_NAME}" "${UNSIGNED_NAME}" "${DOWNLOAD_BASE_URL}" << 'PY_SIGN'
import base64, hashlib, json, os, sys, zipfile

stage_dir, out_dir, sig_bin, manifest_json, sig_json, kid, signed_name, unsigned_name, base_url = sys.argv[1:]

with open(manifest_json, "rb") as f:
    payload_bytes = f.read()
manifest = json.loads(payload_bytes.decode("utf-8"))
with open(sig_bin, "rb") as f:
    sig_bytes = f.read()

envelope = {
    "kid": kid,
    "payload": base64.b64encode(payload_bytes).decode("ascii"),
    "signature": base64.b64encode(sig_bytes).decode("ascii"),
}
with open(sig_json, "w", encoding="ascii") as f:
    json.dump(envelope, f, separators=(",", ":"))

entries = [("ocr-manifest.sig", sig_json)]
for dirpath, _, filenames in os.walk(stage_dir):
    for fn in filenames:
        full = os.path.join(dirpath, fn)
        rel = os.path.relpath(full, stage_dir).replace(os.sep, "/")
        entries.append((rel, full))
entries.sort(key=lambda x: x[0])

signed_path = os.path.join(out_dir, signed_name)
with zipfile.ZipFile(signed_path, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=9) as zf:
    for arcname, full_path in entries:
        info = zipfile.ZipInfo(arcname, date_time=(2026, 1, 1, 0, 0, 0))
        info.compress_type = zipfile.ZIP_DEFLATED
        info.external_attr = 0o644 << 16
        with open(full_path, "rb") as rf:
            zf.writestr(info, rf.read(), compress_type=zipfile.ZIP_DEFLATED, compresslevel=9)

signed_size = os.path.getsize(signed_path)
if signed_size >= 24 * 1024 * 1024:
    raise SystemExit(f"Signed .ocrpack exceeds 24 MiB limit: {signed_size} bytes")

h = hashlib.sha256()
with open(signed_path, "rb") as f:
    for chunk in iter(lambda: f.read(65536), b""):
        h.update(chunk)
signed_sha = h.hexdigest()

version = manifest["version"]
latest = {
    "schema": 1,
    "engineId": manifest["engineId"],
    "version": version,
    "minPhoneVersionCode": manifest["minPhoneVersionCode"],
    "abi": manifest["abi"],
    "size": signed_size,
    "sha256": signed_sha,
    "downloadUrl": f"{base_url}/v{version}/{signed_name}",
    "entryClass": manifest["entryClass"],
}
with open(os.path.join(out_dir, "latest.json"), "w", encoding="utf-8") as f:
    json.dump(latest, f, ensure_ascii=False, indent=2)
    f.write("\n")

with open(os.path.join(out_dir, "SHA256SUMS.txt"), "w", encoding="ascii") as f:
    f.write(f"{signed_sha}  {signed_name}\n")

print(f"Signed pack ready (kid={kid}): {signed_path} ({signed_size:,} bytes / {signed_size/(1024*1024):.2f} MiB, sha256={signed_sha})")
PY_SIGN
fi
