#include <jni.h>
#include <tesseract/baseapi.h>
#include <tesseract/resultiterator.h>
#include <leptonica/allheaders.h>

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <fstream>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

namespace {

constexpr int kBorderPx = 16;

struct CachedEngine {
    std::mutex mu;
    std::unique_ptr<tesseract::TessBaseAPI> api;
    std::string data_dir;
    std::string lang;
};

CachedEngine& engine_cache() {
    static CachedEngine instance;
    return instance;
}

std::string jstr_to_utf8(JNIEnv* env, jstring s) {
    if (!s) return {};
    const char* chars = env->GetStringUTFChars(s, nullptr);
    if (!chars) return {};
    std::string out(chars);
    env->ReleaseStringUTFChars(s, chars);
    return out;
}

std::string json_escape(const char* src) {
    if (!src) return {};
    std::string out;
    out.reserve(std::strlen(src) + 16);
    for (const unsigned char* p = reinterpret_cast<const unsigned char*>(src); *p; ++p) {
        unsigned char c = *p;
        switch (c) {
            case '"':  out += "\\\""; break;
            case '\\': out += "\\\\"; break;
            case '\b': out += "\\b";  break;
            case '\f': out += "\\f";  break;
            case '\n': out += "\\n";  break;
            case '\r': out += "\\r";  break;
            case '\t': out += "\\t";  break;
            default:
                if (c < 0x20) {
                    char buf[8];
                    std::snprintf(buf, sizeof(buf), "\\u%04x", static_cast<unsigned>(c));
                    out += buf;
                } else {
                    out.push_back(static_cast<char>(c));
                }
                break;
        }
    }
    return out;
}

std::string make_error_json(const std::string& msg) {
    return std::string("{\"ok\":false,\"error\":\"") + json_escape(msg.c_str()) + "\"}";
}

double safe_num(double v) {
    return std::isfinite(v) ? v : 0.0;
}

struct GrayImage {
    Pix* pix = nullptr;
    int orig_w = 0;
    int orig_h = 0;
    bool inverted = false;
    float deskew_angle = 0.0f;
};

bool load_rgba_file_as_gray(const std::string& path, bool enhance_photo, GrayImage& out, std::string& err) {
    std::ifstream ifs(path, std::ios::binary | std::ios::ate);
    if (!ifs) {
        err = "Failed to open RGBA buffer file.";
        return false;
    }
    const std::streamsize file_size = ifs.tellg();
    if (file_size < 8) {
        err = "Invalid RGBA header.";
        return false;
    }
    ifs.seekg(0, std::ios::beg);

    uint8_t header[8];
    if (!ifs.read(reinterpret_cast<char*>(header), 8)) {
        err = "Failed to read RGBA dimensions.";
        return false;
    }
    const uint32_t w = static_cast<uint32_t>(header[0])
                     | (static_cast<uint32_t>(header[1]) << 8)
                     | (static_cast<uint32_t>(header[2]) << 16)
                     | (static_cast<uint32_t>(header[3]) << 24);
    const uint32_t h = static_cast<uint32_t>(header[4])
                     | (static_cast<uint32_t>(header[5]) << 8)
                     | (static_cast<uint32_t>(header[6]) << 16)
                     | (static_cast<uint32_t>(header[7]) << 24);

    if (w == 0 || h == 0 || w > 12000 || h > 12000) {
        err = "Image dimensions out of bounds for OCR.";
        return false;
    }
    const uint64_t expected_bytes = 8ULL + static_cast<uint64_t>(w) * static_cast<uint64_t>(h) * 4ULL;
    if (static_cast<uint64_t>(file_size) < expected_bytes) {
        err = "Truncated RGBA image buffer.";
        return false;
    }

    Pix* gray = pixCreate(static_cast<l_int32>(w), static_cast<l_int32>(h), 8);
    if (!gray) {
        err = "Failed to allocate Leptonica grayscale image.";
        return false;
    }

    std::vector<uint8_t> row_rgba(static_cast<size_t>(w) * 4);
    l_uint32* data = pixGetData(gray);
    const l_int32 wpl = pixGetWpl(gray);
    uint64_t lum_sum = 0;

    for (uint32_t y = 0; y < h; ++y) {
        if (!ifs.read(reinterpret_cast<char*>(row_rgba.data()), static_cast<std::streamsize>(row_rgba.size()))) {
            pixDestroy(&gray);
            err = "Unexpected EOF reading RGBA scanline.";
            return false;
        }
        l_uint32* line = data + static_cast<size_t>(y) * static_cast<size_t>(wpl);
        for (uint32_t x = 0; x < w; ++x) {
            const size_t off = static_cast<size_t>(x) * 4;
            const uint32_t r = row_rgba[off];
            const uint32_t g = row_rgba[off + 1];
            const uint32_t b = row_rgba[off + 2];
            const uint32_t a = row_rgba[off + 3];
            // Composite alpha over pure white before grayscale conversion.
            const uint32_t cr = (r * a + 255U * (255U - a)) / 255U;
            const uint32_t cg = (g * a + 255U * (255U - a)) / 255U;
            const uint32_t cb = (b * a + 255U * (255U - a)) / 255U;
            const uint8_t y_val = static_cast<uint8_t>((77U * cr + 150U * cg + 29U * cb) >> 8);
            SET_DATA_BYTE(line, x, y_val);
            lum_sum += y_val;
        }
    }

    // Auto-invert dark-mode screenshots so ink is dark on a light background.
    const double mean_lum = static_cast<double>(lum_sum) / (static_cast<double>(w) * static_cast<double>(h));
    bool inverted = false;
    if (mean_lum < 110.0) {
        pixInvert(gray, gray);
        inverted = true;
    }

    float deskew_angle = 0.0f;
    if (enhance_photo) {
        // 1. Flatten uneven lighting, shadows, and yellowed paper backgrounds.
        if (Pix* norm = pixBackgroundNormSimple(gray, nullptr, nullptr)) {
            pixDestroy(&gray);
            gray = norm;
        }
        // 2. Straighten mild camera tilt (+/- 15 deg) without distorting Bangla matra lines.
        Pix* bin = nullptr;
        if (pixOtsuAdaptiveThreshold(gray, static_cast<l_int32>(w), static_cast<l_int32>(h),
                                     0, 0, 0.0f, nullptr, &bin) == 0 && bin != nullptr) {
            l_float32 angle = 0.0f;
            l_float32 conf = 0.0f;
            if (pixFindSkew(bin, &angle, &conf) == 0 && conf >= 2.0f
                && std::fabs(angle) >= 0.4f && std::fabs(angle) <= 15.0f) {
                const l_float32 rad = angle * 3.14159265f / 180.0f;
                if (Pix* rot = pixRotateAMGray(gray, rad, 255)) {
                    pixDestroy(&gray);
                    gray = rot;
                    deskew_angle = angle;
                }
            }
            pixDestroy(&bin);
        }
    }

    // Add a clean white margin so edge lines are never clipped by Tesseract.
    if (Pix* padded = pixAddBorder(gray, kBorderPx, 255)) {
        pixDestroy(&gray);
        gray = padded;
    }

    out.pix = gray;
    out.orig_w = static_cast<int>(w);
    out.orig_h = static_cast<int>(h);
    out.inverted = inverted;
    out.deskew_angle = deskew_angle;
    return true;
}

std::string recognize_rgba_file(
    const std::string& tessdata_dir,
    const std::string& rgba_path,
    const std::string& lang,
    bool enhance_photo,
    int dpi
) {
    if (tessdata_dir.empty() || rgba_path.empty()) {
        return make_error_json("Missing tessdata directory or image path.");
    }
    const std::string clean_lang = lang.empty() ? "eng+ben" : lang;
    const int safe_dpi = std::clamp(dpi, 72, 600);

    GrayImage img;
    std::string load_err;
    if (!load_rgba_file_as_gray(rgba_path, enhance_photo, img, load_err)) {
        return make_error_json(load_err);
    }

    auto& cache = engine_cache();
    std::lock_guard<std::mutex> lock(cache.mu);

    if (!cache.api || cache.data_dir != tessdata_dir || cache.lang != clean_lang) {
        auto fresh = std::make_unique<tesseract::TessBaseAPI>();
        if (fresh->Init(tessdata_dir.c_str(), clean_lang.c_str(), tesseract::OEM_LSTM_ONLY) != 0) {
            pixDestroy(&img.pix);
            return make_error_json("Failed to initialize Tesseract OCR for language: " + clean_lang);
        }
        cache.api = std::move(fresh);
        cache.data_dir = tessdata_dir;
        cache.lang = clean_lang;
    }

    tesseract::TessBaseAPI* api = cache.api.get();
    api->SetPageSegMode(tesseract::PSM_AUTO);
    // Tesseract 5 built-in Leptonica thresholding: 2 = Sauvola (photos), 1 = Adaptive Otsu (scans).
    api->SetVariable("thresholding_method", enhance_photo ? "2" : "1");
    api->SetVariable("preserve_interword_spaces", "1");

    api->SetImage(img.pix);
    api->SetSourceResolution(safe_dpi);

    if (api->Recognize(nullptr) != 0) {
        api->Clear();
        pixDestroy(&img.pix);
        return make_error_json("Tesseract recognition failed.");
    }

    char* raw_text = api->GetUTF8Text();
    std::string full_text = raw_text ? raw_text : "";
    delete[] raw_text;

    while (!full_text.empty() && (full_text.back() == '\n' || full_text.back() == '\r' || full_text.back() == ' ')) {
        full_text.pop_back();
    }

    std::string words_json;
    words_json.reserve(4096);
    words_json.push_back('[');

    int word_count = 0;
    double conf_sum = 0.0;
    const double inv_w = 1.0 / static_cast<double>(std::max(1, img.orig_w));
    const double inv_h = 1.0 / static_cast<double>(std::max(1, img.orig_h));

    if (tesseract::ResultIterator* ri = api->GetIterator()) {
        const auto level = tesseract::RIL_WORD;
        bool first = true;
        do {
            char* word_ptr = ri->GetUTF8Text(level);
            if (!word_ptr) continue;
            std::string wtext(word_ptr);
            delete[] word_ptr;

            // Trim whitespace-only tokens.
            size_t start = wtext.find_first_not_of(" \t\r\n");
            if (start == std::string::npos) continue;
            size_t end = wtext.find_last_not_of(" \t\r\n");
            wtext = wtext.substr(start, end - start + 1);
            if (wtext.empty()) continue;

            int x1 = 0, y1 = 0, x2 = 0, y2 = 0;
            if (!ri->BoundingBox(level, &x1, &y1, &x2, &y2)) continue;

            const double cx1 = std::clamp(static_cast<double>(x1 - kBorderPx), 0.0, static_cast<double>(img.orig_w));
            const double cy1 = std::clamp(static_cast<double>(y1 - kBorderPx), 0.0, static_cast<double>(img.orig_h));
            const double cx2 = std::clamp(static_cast<double>(x2 - kBorderPx), cx1, static_cast<double>(img.orig_w));
            const double cy2 = std::clamp(static_cast<double>(y2 - kBorderPx), cy1, static_cast<double>(img.orig_h));

            const double nx = safe_num(cx1 * inv_w);
            const double ny = safe_num(cy1 * inv_h);
            const double nw = safe_num((cx2 - cx1) * inv_w);
            const double nh = safe_num((cy2 - cy1) * inv_h);
            const double conf = safe_num(static_cast<double>(ri->Confidence(level)));
            const bool new_line = ri->IsAtBeginningOf(tesseract::RIL_TEXTLINE);

            if (!first) words_json.push_back(',');
            first = false;

            char num_buf[160];
            std::snprintf(
                num_buf,
                sizeof(num_buf),
                ",\"x\":%.5f,\"y\":%.5f,\"w\":%.5f,\"h\":%.5f,\"c\":%.1f,\"nl\":%s}",
                nx, ny, nw, nh, conf, new_line ? "true" : "false"
            );

            words_json += "{\"t\":\"";
            words_json += json_escape(wtext.c_str());
            words_json += "\"";
            words_json += num_buf;

            conf_sum += conf;
            ++word_count;
        } while (ri->Next(level));
        delete ri;
    }

    words_json.push_back(']');

    const double mean_conf = word_count > 0 ? safe_num(conf_sum / static_cast<double>(word_count)) : 0.0;

    api->Clear();
    pixDestroy(&img.pix);

    char meta_buf[192];
    std::snprintf(
        meta_buf,
        sizeof(meta_buf),
        "\"meanConfidence\":%.1f,\"wordCount\":%d,\"deskewAngle\":%.2f,\"inverted\":%s,",
        mean_conf,
        word_count,
        safe_num(static_cast<double>(img.deskew_angle)),
        img.inverted ? "true" : "false"
    );

    std::string out;
    out.reserve(full_text.size() + words_json.size() + 256);
    out += "{\"ok\":true,";
    out += meta_buf;
    out += "\"text\":\"";
    out += json_escape(full_text.c_str());
    out += "\",\"words\":";
    out += words_json;
    out += "}";
    return out;
}

}  // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_com_leafpress_app_engine_OcrNativeBridge_nativeRecognizeRgbaFile(
    JNIEnv* env,
    jclass /* clazz */,
    jstring tessdata_dir,
    jstring rgba_path,
    jstring lang,
    jboolean enhance_photo,
    jint dpi
) {
    std::string dir = jstr_to_utf8(env, tessdata_dir);
    std::string path = jstr_to_utf8(env, rgba_path);
    std::string lang_str = jstr_to_utf8(env, lang);
    std::string json = recognize_rgba_file(dir, path, lang_str, enhance_photo == JNI_TRUE, static_cast<int>(dpi));
    return env->NewStringUTF(json.c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_com_leafpress_app_engine_OcrNativeBridge_nativeReleaseEngine(
    JNIEnv* /* env */,
    jclass /* clazz */
) {
    auto& cache = engine_cache();
    std::lock_guard<std::mutex> lock(cache.mu);
    if (cache.api) {
        cache.api->End();
        cache.api.reset();
    }
    cache.data_dir.clear();
    cache.lang.clear();
}
