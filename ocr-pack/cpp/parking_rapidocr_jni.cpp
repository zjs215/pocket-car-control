#include <jni.h>
#include <android/bitmap.h>
#include <android/log.h>

#include <algorithm>
#include <cmath>
#include <cstring>
#include <fstream>
#include <memory>
#include <mutex>
#include <numeric>
#include <string>
#include <vector>

#include <net.h>
#include <opencv2/core.hpp>
#include <opencv2/imgproc.hpp>

#include "OcrStruct.h"
#include "OcrUtils.h"

#define OCR_TAG "ParkingRapidOcr"
#define OCR_LOGI(...) __android_log_print(ANDROID_LOG_INFO, OCR_TAG, __VA_ARGS__)
#define OCR_LOGE(...) __android_log_print(ANDROID_LOG_ERROR, OCR_TAG, __VA_ARGS__)

namespace {

constexpr int kPadding = 50;
constexpr int kMaxSideLen = 1280;
constexpr float kBoxScoreThresh = 0.5f;
constexpr float kBoxThresh = 0.3f;
constexpr float kUnClipRatio = 1.6f;

std::vector<TextBox> findTextBoxesFromMap(const cv::Mat &predMat,
                                          const cv::Mat &binaryMat,
                                          const ScaleParam &s,
                                          float boxScoreThresh,
                                          float unClipRatio) {
    constexpr int kLongSideThresh = 3;
    constexpr int kMaxCandidates = 1000;

    std::vector<std::vector<cv::Point>> contours;
    std::vector<cv::Vec4i> hierarchy;
    cv::findContours(binaryMat, contours, hierarchy, cv::RETR_LIST, cv::CHAIN_APPROX_SIMPLE);

    const int numContours = std::min(static_cast<int>(contours.size()), kMaxCandidates);
    std::vector<TextBox> boxes;

    for (int i = 0; i < numContours; i++) {
        if (contours[i].size() <= 2) {
            continue;
        }
        cv::RotatedRect minAreaRect = cv::minAreaRect(contours[i]);
        float longSide = 0.f;
        std::vector<cv::Point2f> minBoxes = getMinBoxes(minAreaRect, longSide);
        if (longSide < kLongSideThresh) {
            continue;
        }
        float boxScore = boxScoreFast(minBoxes, predMat);
        if (boxScore < boxScoreThresh) {
            continue;
        }
        cv::RotatedRect clipRect = unClip(minBoxes, unClipRatio);
        if (clipRect.size.height < 1.001f && clipRect.size.width < 1.001f) {
            continue;
        }
        std::vector<cv::Point2f> clipMinBoxes = getMinBoxes(clipRect, longSide);
        if (longSide < kLongSideThresh + 2) {
            continue;
        }
        std::vector<cv::Point> intPoints;
        intPoints.reserve(clipMinBoxes.size());
        for (size_t p = 0; p < clipMinBoxes.size(); p++) {
            float x = clipMinBoxes[p].x / s.ratioWidth;
            float y = clipMinBoxes[p].y / s.ratioHeight;
            int ptX = std::min(std::max(static_cast<int>(x), 0), s.srcWidth - 1);
            int ptY = std::min(std::max(static_cast<int>(y), 0), s.srcHeight - 1);
            intPoints.push_back(cv::Point{ptX, ptY});
        }
        boxes.push_back(TextBox{intPoints, boxScore});
    }

    // Sort top-to-bottom, then left-to-right so floor/zone lines precede bay numbers.
    std::sort(boxes.begin(), boxes.end(), [](const TextBox &a, const TextBox &b) {
        if (a.boxPoint.empty() || b.boxPoint.empty()) {
            return a.boxPoint.size() > b.boxPoint.size();
        }
        int ay = std::min({a.boxPoint[0].y, a.boxPoint[1].y, a.boxPoint[2].y, a.boxPoint[3].y});
        int by = std::min({b.boxPoint[0].y, b.boxPoint[1].y, b.boxPoint[2].y, b.boxPoint[3].y});
        int ah = std::max(1, std::abs(a.boxPoint[3].y - a.boxPoint[0].y));
        int bh = std::max(1, std::abs(b.boxPoint[3].y - b.boxPoint[0].y));
        int lineTol = std::max(8, std::min(ah, bh) / 2);
        if (std::abs(ay - by) > lineTol) {
            return ay < by;
        }
        int ax = std::min({a.boxPoint[0].x, a.boxPoint[1].x, a.boxPoint[2].x, a.boxPoint[3].x});
        int bx = std::min({b.boxPoint[0].x, b.boxPoint[1].x, b.boxPoint[2].x, b.boxPoint[3].x});
        return ax < bx;
    });
    return boxes;
}

void configureCpuFp16SafeOptions(ncnn::Net &net, int numThreads) {
    net.opt.num_threads = std::max(1, std::min(4, numThreads));
    net.opt.use_vulkan_compute = false;
    net.opt.use_fp16_packed = true;
    net.opt.use_fp16_storage = true;
    net.opt.use_fp16_arithmetic = false;
}

class FileDbNet {
public:
    bool init(const std::string &paramPath, const std::string &binPath, int numThreads) {
        net_.clear();
        configureCpuFp16SafeOptions(net_, numThreads);
        int rp = net_.load_param(paramPath.c_str());
        int rb = net_.load_model(binPath.c_str());
        if (rp != 0 || rb != 0) {
            OCR_LOGE("DbNet load failed: param=%d bin=%d", rp, rb);
            return false;
        }
        return true;
    }

    std::vector<TextBox> detectBoxes(const cv::Mat &src,
                                     const ScaleParam &s,
                                     float boxScoreThresh,
                                     float boxThresh,
                                     float unClipRatio) const {
        cv::Mat resized;
        cv::resize(src, resized, cv::Size(s.dstWidth, s.dstHeight));
        ncnn::Mat input = ncnn::Mat::from_pixels(
                resized.data, ncnn::Mat::PIXEL_RGB, resized.cols, resized.rows);
        input.substract_mean_normalize(meanValues_, normValues_);

        ncnn::Extractor ex = net_.create_extractor();
        ex.input("input", input);
        ncnn::Mat out;
        if (ex.extract("output", out) != 0 || out.data == nullptr) {
            return {};
        }

        cv::Mat probMap(resized.rows, resized.cols, CV_32FC1);
        std::memcpy(probMap.data,
                    static_cast<const float *>(out.data),
                    static_cast<size_t>(resized.rows) * static_cast<size_t>(resized.cols) * sizeof(float));
        cv::Mat binaryMap = probMap > boxThresh;
        return findTextBoxesFromMap(probMap, binaryMap, s, boxScoreThresh, unClipRatio);
    }

private:
    ncnn::Net net_;
    const float meanValues_[3] = {0.485f * 255.f, 0.456f * 255.f, 0.406f * 255.f};
    const float normValues_[3] = {1.0f / 0.229f / 255.0f, 1.0f / 0.224f / 255.0f, 1.0f / 0.225f / 255.0f};
};

class FileAngleNet {
public:
    bool init(const std::string &paramPath, const std::string &binPath, int numThreads) {
        net_.clear();
        configureCpuFp16SafeOptions(net_, numThreads);
        int rp = net_.load_param(paramPath.c_str());
        int rb = net_.load_model(binPath.c_str());
        if (rp != 0 || rb != 0) {
            OCR_LOGE("AngleNet load failed: param=%d bin=%d", rp, rb);
            return false;
        }
        return true;
    }

    void normalizeAngles(std::vector<cv::Mat> &crops) const {
        if (crops.empty()) return;
        std::vector<int> indices(crops.size(), 0);
        for (size_t i = 0; i < crops.size(); i++) {
            if (crops[i].empty() || crops[i].rows <= 0 || crops[i].cols <= 0) continue;
            cv::Mat resized;
            cv::resize(crops[i], resized, cv::Size(kDstWidth, kDstHeight));
            ncnn::Mat input = ncnn::Mat::from_pixels(
                    resized.data, ncnn::Mat::PIXEL_RGB, resized.cols, resized.rows);
            input.substract_mean_normalize(meanValues_, normValues_);

            ncnn::Extractor ex = net_.create_extractor();
            ex.input("input", input);
            ncnn::Mat out;
            if (ex.extract("output", out) == 0 && out.w >= 2 && out.data != nullptr) {
                const float *scores = static_cast<const float *>(out.data);
                indices[i] = (scores[1] > scores[0]) ? 1 : 0;
            }
        }
        double sum = std::accumulate(indices.begin(), indices.end(), 0.0);
        int majority = (sum >= (static_cast<double>(indices.size()) / 2.0)) ? 1 : 0;
        if (majority == 1) {
            for (size_t i = 0; i < crops.size(); i++) {
                if (!crops[i].empty()) {
                    crops[i] = matRotateClockWise180(crops[i]);
                }
            }
        }
    }

private:
    static constexpr int kDstWidth = 192;
    static constexpr int kDstHeight = 48;
    ncnn::Net net_;
    const float meanValues_[3] = {127.5f, 127.5f, 127.5f};
    const float normValues_[3] = {1.0f / 127.5f, 1.0f / 127.5f, 1.0f / 127.5f};
};

class FileCrnnNet {
public:
    bool init(const std::string &paramPath,
              const std::string &binPath,
              const std::string &keysPath,
              int numThreads) {
        net_.clear();
        keys_.clear();
        configureCpuFp16SafeOptions(net_, numThreads);
        int rp = net_.load_param(paramPath.c_str());
        int rb = net_.load_model(binPath.c_str());
        if (rp != 0 || rb != 0) {
            OCR_LOGE("CrnnNet load failed: param=%d bin=%d", rp, rb);
            return false;
        }
        std::ifstream in(keysPath, std::ios::in | std::ios::binary);
        if (!in.is_open()) {
            OCR_LOGE("CrnnNet keys open failed: %s", keysPath.c_str());
            return false;
        }
        keys_.push_back("#");
        std::string line;
        while (std::getline(in, line)) {
            if (!line.empty() && line.back() == '\r') {
                line.pop_back();
            }
            keys_.push_back(line);
        }
        keys_.push_back(" ");
        return keys_.size() > 10;
    }

    std::string recognizeLine(const cv::Mat &crop) const {
        if (crop.empty() || crop.rows <= 0 || crop.cols <= 0) {
            return "";
        }
        float scale = static_cast<float>(kDstHeight) / static_cast<float>(crop.rows);
        int dstWidth = std::max(8, static_cast<int>(static_cast<float>(crop.cols) * scale));
        cv::Mat resized;
        cv::resize(crop, resized, cv::Size(dstWidth, kDstHeight));

        ncnn::Mat input = ncnn::Mat::from_pixels(
                resized.data, ncnn::Mat::PIXEL_RGB, resized.cols, resized.rows);
        input.substract_mean_normalize(meanValues_, normValues_);

        ncnn::Extractor ex = net_.create_extractor();
        ex.input("input", input);
        ncnn::Mat out;
        if (ex.extract("output", out) != 0 || out.data == nullptr || out.h <= 0 || out.w <= 0) {
            return "";
        }

        const float *data = static_cast<const float *>(out.data);
        const int total = out.h * out.w;
        const int keyCount = static_cast<int>(keys_.size());
        std::string text;
        int prevIndex = 0;

        for (int t = 0; t < out.h; t++) {
            int start = t * out.w;
            int stop = std::min((t + 1) * out.w, total);
            if (start >= stop) break;
            const float *bestPtr = std::max_element(data + start, data + stop);
            int maxIdx = static_cast<int>(bestPtr - (data + start));
            if (maxIdx > 0 && maxIdx < keyCount && !(t > 0 && maxIdx == prevIndex)) {
                text.append(keys_[static_cast<size_t>(maxIdx)]);
            }
            prevIndex = maxIdx;
        }
        return text;
    }

private:
    static constexpr int kDstHeight = 48;
    ncnn::Net net_;
    std::vector<std::string> keys_;
    const float meanValues_[3] = {127.5f, 127.5f, 127.5f};
    const float normValues_[3] = {1.0f / 127.5f, 1.0f / 127.5f, 1.0f / 127.5f};
};

class ParkingRapidOcrPipeline {
public:
    bool init(const std::string &dir, int numThreads) {
        const std::string detBase = dir + "/ch_PP-OCRv3_det_infer";
        const std::string clsBase = dir + "/ch_ppocr_mobile_v2.0_cls_infer";
        const std::string recBase = dir + "/ch_PP-OCRv3_rec_infer";
        const std::string keysPath = dir + "/ppocr_keys_v1.txt";
        return dbNet_.init(detBase + ".param", detBase + ".bin", numThreads)
                && angleNet_.init(clsBase + ".param", clsBase + ".bin", numThreads)
                && crnnNet_.init(recBase + ".param", recBase + ".bin", keysPath, numThreads);
    }

    std::string recognize(const cv::Mat &bgr) const {
        if (bgr.empty() || bgr.cols <= 0 || bgr.rows <= 0) {
            return "";
        }
        cv::Mat padded;
        cv::copyMakeBorder(
                bgr, padded, kPadding, kPadding, kPadding, kPadding,
                cv::BORDER_ISOLATED, cv::Scalar(255, 255, 255));
        int originMaxSide = std::max(bgr.cols, bgr.rows);
        int targetResize = (kMaxSideLen <= 0 || kMaxSideLen > originMaxSide)
                ? originMaxSide
                : kMaxSideLen;
        targetResize += 2 * kPadding;

        ScaleParam scale = getScaleParam(padded, targetResize);
        std::vector<TextBox> boxes = dbNet_.detectBoxes(
                padded, scale, kBoxScoreThresh, kBoxThresh, kUnClipRatio);
        if (boxes.empty()) {
            return "";
        }

        std::vector<cv::Mat> crops;
        crops.reserve(boxes.size());
        for (size_t i = 0; i < boxes.size(); i++) {
            crops.push_back(getRotateCropImage(padded, boxes[i].boxPoint));
        }
        angleNet_.normalizeAngles(crops);

        std::string result;
        for (size_t i = 0; i < crops.size(); i++) {
            std::string line = crnnNet_.recognizeLine(crops[i]);
            if (!line.empty()) {
                if (!result.empty()) {
                    result.push_back('\n');
                }
                result.append(line);
            }
        }
        return result;
    }

private:
    FileDbNet dbNet_;
    FileAngleNet angleNet_;
    FileCrnnNet crnnNet_;
};

std::mutex g_mutex;
std::string g_loadedDir;
int g_loadedThreads = 0;
std::unique_ptr<ParkingRapidOcrPipeline> g_pipeline;

bool extractBgrFromBitmap(JNIEnv *env, jobject jBitmap, cv::Mat &outBgr) {
    AndroidBitmapInfo info;
    if (AndroidBitmap_getInfo(env, jBitmap, &info) < 0 || info.width == 0 || info.height == 0) {
        return false;
    }
    if (info.format != ANDROID_BITMAP_FORMAT_RGBA_8888
            && info.format != ANDROID_BITMAP_FORMAT_RGB_565) {
        return false;
    }
    void *pixels = nullptr;
    if (AndroidBitmap_lockPixels(env, jBitmap, &pixels) < 0 || pixels == nullptr) {
        return false;
    }
    if (info.format == ANDROID_BITMAP_FORMAT_RGBA_8888) {
        cv::Mat rgba(static_cast<int>(info.height),
                     static_cast<int>(info.width),
                     CV_8UC4,
                     pixels,
                     info.stride);
        cv::cvtColor(rgba, outBgr, cv::COLOR_RGBA2BGR);
    } else {
        cv::Mat rgb565(static_cast<int>(info.height),
                       static_cast<int>(info.width),
                       CV_8UC2,
                       pixels,
                       info.stride);
        cv::cvtColor(rgb565, outBgr, cv::COLOR_BGR5652BGR);
    }
    AndroidBitmap_unlockPixels(env, jBitmap);
    return !outBgr.empty();
}

}  // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_com_otrong_carcontrol_ocr_OcrPackEntry_nativeRecognize(
        JNIEnv *env,
        jclass /*clazz*/,
        jstring jModelsDir,
        jobject jBitmap,
        jint numThreads) {
    if (jModelsDir == nullptr || jBitmap == nullptr) {
        return env->NewStringUTF("");
    }
    const char *dirChars = env->GetStringUTFChars(jModelsDir, nullptr);
    if (dirChars == nullptr) {
        return env->NewStringUTF("");
    }
    std::string modelsDir(dirChars);
    env->ReleaseStringUTFChars(jModelsDir, dirChars);

    cv::Mat bgr;
    if (!extractBgrFromBitmap(env, jBitmap, bgr)) {
        OCR_LOGE("Failed to decode Android Bitmap pixels");
        return env->NewStringUTF("");
    }

    const int threads = std::max(1, std::min(4, static_cast<int>(numThreads)));
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_pipeline || g_loadedDir != modelsDir || g_loadedThreads != threads) {
        std::unique_ptr<ParkingRapidOcrPipeline> fresh(new ParkingRapidOcrPipeline());
        if (!fresh->init(modelsDir, threads)) {
            OCR_LOGE("Failed to initialize RapidOCR models from %s", modelsDir.c_str());
            return env->NewStringUTF("");
        }
        g_pipeline = std::move(fresh);
        g_loadedDir = modelsDir;
        g_loadedThreads = threads;
        OCR_LOGI("Initialized RapidOCR-NCNN pipeline from %s (threads=%d)", modelsDir.c_str(), threads);
    }

    std::string recognized = g_pipeline->recognize(bgr);
    return env->NewStringUTF(recognized.c_str());
}
