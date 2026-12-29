#pragma once

// Motor nativo do MOSS TTS (substitui prefill.onnx, decode_step.onnx e
// local_fixed_sampled_frame.onnx). Lê weights.data e layout.txt diretamente
// e executa GEMV/GEMM INT8 empacotado em NEON SDOT (ARMv8.2+), NEON ARMv8.0
// ou escalar (x86_64), com cache de prefixo KV reutilizável por voz.

#include <algorithm>
#include <cmath>
#include <condition_variable>
#include <cstdint>
#include <cstring>
#include <fcntl.h>
#include <fstream>
#include <functional>
#include <mutex>
#include <stdexcept>
#include <string>
#include <sys/mman.h>
#include <sys/stat.h>
#include <thread>
#include <unistd.h>
#include <vector>

#if defined(__aarch64__) && !defined(MOSS_FORCE_SCALAR)
#include <arm_neon.h>
#include <sys/auxv.h>
#define MOSS_TTS_NEON 1
#ifndef HWCAP_ASIMDDP
#define HWCAP_ASIMDDP (1UL << 20)
#endif
#ifdef __clang__
#define MOSS_DOTPROD_ATTR __attribute__((target("dotprod")))
#else
#define MOSS_DOTPROD_ATTR __attribute__((target("+dotprod")))
#endif
#else
#define MOSS_TTS_NEON 0
#endif

namespace moss {

namespace tts_detail {

constexpr int D = 768;
constexpr int HEADS = 12;
constexpr int HDIM = 64;
constexpr int MLP = 3072;
constexpr int NLAYERS = 12;
constexpr int MAX_POS = 1024;

// Pool leve de 1 thread auxiliar (2 threads totais) para carga e prefill,
// quando o decodificador de áudio está ocioso. Sem busy-wait em repouso.
class TwoThreadPool {
    std::mutex mu;
    std::condition_variable cvWork, cvDone;
    std::function<void()> task;
    bool stop = false;
    bool busy = false;
    std::thread worker;
public:
    TwoThreadPool() : worker([this] {
        for (;;) {
            std::function<void()> fn;
            {
                std::unique_lock<std::mutex> lk(mu);
                cvWork.wait(lk, [&] { return stop || busy; });
                if (stop) return;
                fn = std::move(task);
            }
            fn();
            {
                std::lock_guard<std::mutex> lk(mu);
                busy = false;
            }
            cvDone.notify_one();
        }
    }) {}

    ~TwoThreadPool() {
        {
            std::lock_guard<std::mutex> lk(mu);
            stop = true;
        }
        cvWork.notify_one();
        if (worker.joinable()) worker.join();
    }

    TwoThreadPool(const TwoThreadPool&) = delete;
    TwoThreadPool& operator=(const TwoThreadPool&) = delete;

    template<typename F0, typename F1>
    void run2(F0&& f0, F1&& f1) {
        {
            std::lock_guard<std::mutex> lk(mu);
            task = std::forward<F1>(f1);
            busy = true;
        }
        cvWork.notify_one();
        f0();
        std::unique_lock<std::mutex> lk(mu);
        cvDone.wait(lk, [&] { return !busy; });
    }
};

struct MappedFile {
    int fd = -1;
    uint8_t* data = nullptr;
    size_t size = 0;

    MappedFile() = default;
    ~MappedFile() {
        if (data) munmap(data, size);
        if (fd >= 0) close(fd);
    }
    MappedFile(const MappedFile&) = delete;
    MappedFile& operator=(const MappedFile&) = delete;

    void openReadOnly(const std::string& path) {
        fd = open(path.c_str(), O_RDONLY);
        if (fd < 0) throw std::runtime_error("Falha ao abrir pesos MOSS");
        struct stat st{};
        if (fstat(fd, &st) != 0 || st.st_size <= 0)
            throw std::runtime_error("Tamanho inválido de pesos MOSS");
        size = static_cast<size_t>(st.st_size);
        void* p = mmap(nullptr, size, PROT_READ, MAP_PRIVATE, fd, 0);
        if (p == MAP_FAILED) throw std::runtime_error("Falha ao mapear pesos MOSS");
        data = static_cast<uint8_t*>(p);
    }
};

// Matriz INT8 empacotada em blocos intercalados de 4 linhas:
// Para r4 = 0 .. rows/4 - 1, k16 = 0 .. cols/16 - 1:
//   64 bytes = row(4*r4+0)[16], row(4*r4+1)[16], row(4*r4+2)[16], row(4*r4+3)[16]
// Linhas residuais (ex.: textHead2 com rows=2) ficam contíguas ao final.
struct QMatrix {
    int rows = 0;
    int cols = 0;
    std::vector<int8_t> w;
    std::vector<float> scale;
    std::vector<int32_t> rowSum;
};

struct LayerWeights {
    const float* ln1_w = nullptr;
    const float* ln1_b = nullptr;
    QMatrix c_attn;
    const float* c_attn_b = nullptr;
    QMatrix c_proj;
    const float* c_proj_b = nullptr;
    const float* ln2_w = nullptr;
    const float* ln2_b = nullptr;
    QMatrix fc_in;
    const float* fc_in_b = nullptr;
    QMatrix fc_out;
    const float* fc_out_b = nullptr;
};

struct DynQuant {
    float scale = 0.f;
    int32_t zpShift = 0;
    alignas(16) int8_t q[MLP];
};

inline bool hasDotProdHardware() {
#if MOSS_TTS_NEON
    static const bool supported = (getauxval(AT_HWCAP) & HWCAP_ASIMDDP) != 0;
    return supported;
#else
    return false;
#endif
}

inline bool quantizeInput(const float* x, int K, DynQuant& out) {
#if MOSS_TTS_NEON
    float32x4_t vmin = vdupq_n_f32(0.f);
    float32x4_t vmax = vdupq_n_f32(0.f);
    for (int k = 0; k < K; k += 16) {
        float32x4_t v0 = vld1q_f32(x + k);
        float32x4_t v1 = vld1q_f32(x + k + 4);
        float32x4_t v2 = vld1q_f32(x + k + 8);
        float32x4_t v3 = vld1q_f32(x + k + 12);
        vmin = vminq_f32(vmin, vminq_f32(vminq_f32(v0, v1), vminq_f32(v2, v3)));
        vmax = vmaxq_f32(vmax, vmaxq_f32(vmaxq_f32(v0, v1), vmaxq_f32(v2, v3)));
    }
    float mn = std::min(0.f, vminvq_f32(vmin));
    float mx = std::max(0.f, vmaxvq_f32(vmax));
    float range = mx - mn;
    if (range <= 0.f) {
        out.scale = 0.f;
        out.zpShift = 0;
        return false;
    }
    out.scale = range / 255.f;
    float invScale = 255.f / range;
    int zp = std::clamp(static_cast<int>(std::nearbyint(-mn * invScale)), 0, 255);
    out.zpShift = zp - 128;

    float32x4_t vinv = vdupq_n_f32(invScale);
    float32x4_t vzp = vdupq_n_f32(static_cast<float>(zp));
    int32x4_t vzero = vdupq_n_s32(0);
    int32x4_t v255 = vdupq_n_s32(255);
    int32x4_t v128 = vdupq_n_s32(128);
    for (int k = 0; k < K; k += 16) {
        auto conv4 = [&](const float* p) {
            int32x4_t i = vcvtnq_s32_f32(vfmaq_f32(vzp, vld1q_f32(p), vinv));
            return vsubq_s32(vmaxq_s32(vzero, vminq_s32(v255, i)), v128);
        };
        int16x8_t lo = vcombine_s16(vqmovn_s32(conv4(x + k)), vqmovn_s32(conv4(x + k + 4)));
        int16x8_t hi = vcombine_s16(vqmovn_s32(conv4(x + k + 8)), vqmovn_s32(conv4(x + k + 12)));
        vst1q_s8(out.q + k, vcombine_s8(vqmovn_s16(lo), vqmovn_s16(hi)));
    }
    return true;
#else
    float mn = 0.f, mx = 0.f;
    for (int k = 0; k < K; ++k) {
        if (x[k] < mn) mn = x[k];
        if (x[k] > mx) mx = x[k];
    }
    float range = mx - mn;
    if (range <= 0.f) {
        out.scale = 0.f;
        out.zpShift = 0;
        return false;
    }
    out.scale = range / 255.f;
    float invScale = 255.f / range;
    int zp = std::clamp(static_cast<int>(std::nearbyint(-mn * invScale)), 0, 255);
    out.zpShift = zp - 128;
    for (int k = 0; k < K; ++k) {
        int q = std::clamp(static_cast<int>(std::nearbyint(x[k] * invScale + zp)), 0, 255);
        out.q[k] = static_cast<int8_t>(q - 128);
    }
    return true;
#endif
}

#if MOSS_TTS_NEON

MOSS_DOTPROD_ATTR
inline void gemvDotProdRange(const QMatrix& m, const DynQuant& xq, const float* bias, float* y, int rStart, int rEnd) {
    const int K = m.cols;
    const int8_t* W = m.w.data();
    const int8_t* X = xq.q;
    const float sx = xq.scale;
    const int32_t zps = xq.zpShift;
    const float* sw = m.scale.data();
    const int32_t* rsum = m.rowSum.data();

    int r = rStart;
    for (; r + 3 < rEnd; r += 4) {
        const int8_t* wp = W + static_cast<size_t>(r) * K;
        int32x4_t a0 = vdupq_n_s32(0), a1 = vdupq_n_s32(0);
        int32x4_t a2 = vdupq_n_s32(0), a3 = vdupq_n_s32(0);
        for (int k = 0; k < K; k += 32) {
            __builtin_prefetch(wp + 256, 0, 0);
            int8x16_t vx0 = vld1q_s8(X + k);
            a0 = vdotq_s32(a0, vld1q_s8(wp),      vx0);
            a1 = vdotq_s32(a1, vld1q_s8(wp + 16), vx0);
            a2 = vdotq_s32(a2, vld1q_s8(wp + 32), vx0);
            a3 = vdotq_s32(a3, vld1q_s8(wp + 48), vx0);
            int8x16_t vx1 = vld1q_s8(X + k + 16);
            a0 = vdotq_s32(a0, vld1q_s8(wp + 64),  vx1);
            a1 = vdotq_s32(a1, vld1q_s8(wp + 80),  vx1);
            a2 = vdotq_s32(a2, vld1q_s8(wp + 96),  vx1);
            a3 = vdotq_s32(a3, vld1q_s8(wp + 112), vx1);
            wp += 128;
        }
        int32x4_t sums = {vaddvq_s32(a0), vaddvq_s32(a1), vaddvq_s32(a2), vaddvq_s32(a3)};
        int32x4_t adj = vsubq_s32(sums, vmulq_n_s32(vld1q_s32(rsum + r), zps));
        float32x4_t out = vmulq_f32(vcvtq_f32_s32(adj), vmulq_n_f32(vld1q_f32(sw + r), sx));
        if (bias) out = vaddq_f32(out, vld1q_f32(bias + r));
        vst1q_f32(y + r, out);
    }
    for (; r < rEnd; ++r) {
        const int8_t* wp = W + static_cast<size_t>(r) * K;
        int32x4_t a0 = vdupq_n_s32(0);
        for (int k = 0; k < K; k += 16)
            a0 = vdotq_s32(a0, vld1q_s8(wp + k), vld1q_s8(X + k));
        int32_t d0 = vaddvq_s32(a0) - zps * rsum[r];
        y[r] = d0 * (sx * sw[r]) + (bias ? bias[r] : 0.f);
    }
}

MOSS_DOTPROD_ATTR
inline void gemm4DotProdRange(const QMatrix& m, const DynQuant* xq, int M, const float* bias, float* Y, int ldy, int rStart, int rEnd) {
    const int K = m.cols;
    const int8_t* W = m.w.data();
    const float* sw = m.scale.data();
    const int32_t* rsum = m.rowSum.data();

    int m0 = 0;
    for (; m0 + 3 < M; m0 += 4) {
        const int8_t* X0 = xq[m0].q;
        const int8_t* X1 = xq[m0 + 1].q;
        const int8_t* X2 = xq[m0 + 2].q;
        const int8_t* X3 = xq[m0 + 3].q;
        const float sx0 = xq[m0].scale, sx1 = xq[m0 + 1].scale, sx2 = xq[m0 + 2].scale, sx3 = xq[m0 + 3].scale;
        const int32_t zp0 = xq[m0].zpShift, zp1 = xq[m0 + 1].zpShift, zp2 = xq[m0 + 2].zpShift, zp3 = xq[m0 + 3].zpShift;
        float* y0 = Y + static_cast<size_t>(m0) * ldy;
        float* y1 = y0 + ldy;
        float* y2 = y1 + ldy;
        float* y3 = y2 + ldy;

        for (int r = rStart; r + 3 < rEnd; r += 4) {
            const int8_t* wp = W + static_cast<size_t>(r) * K;
            int32x4_t c00 = vdupq_n_s32(0), c01 = vdupq_n_s32(0), c02 = vdupq_n_s32(0), c03 = vdupq_n_s32(0);
            int32x4_t c10 = vdupq_n_s32(0), c11 = vdupq_n_s32(0), c12 = vdupq_n_s32(0), c13 = vdupq_n_s32(0);
            int32x4_t c20 = vdupq_n_s32(0), c21 = vdupq_n_s32(0), c22 = vdupq_n_s32(0), c23 = vdupq_n_s32(0);
            int32x4_t c30 = vdupq_n_s32(0), c31 = vdupq_n_s32(0), c32 = vdupq_n_s32(0), c33 = vdupq_n_s32(0);
            for (int k = 0; k < K; k += 16) {
                int8x16_t vw0 = vld1q_s8(wp),      vw1 = vld1q_s8(wp + 16);
                int8x16_t vw2 = vld1q_s8(wp + 32), vw3 = vld1q_s8(wp + 48);
                wp += 64;
                int8x16_t vx0 = vld1q_s8(X0 + k);
                c00 = vdotq_s32(c00, vw0, vx0); c01 = vdotq_s32(c01, vw1, vx0);
                c02 = vdotq_s32(c02, vw2, vx0); c03 = vdotq_s32(c03, vw3, vx0);
                int8x16_t vx1 = vld1q_s8(X1 + k);
                c10 = vdotq_s32(c10, vw0, vx1); c11 = vdotq_s32(c11, vw1, vx1);
                c12 = vdotq_s32(c12, vw2, vx1); c13 = vdotq_s32(c13, vw3, vx1);
                int8x16_t vx2 = vld1q_s8(X2 + k);
                c20 = vdotq_s32(c20, vw0, vx2); c21 = vdotq_s32(c21, vw1, vx2);
                c22 = vdotq_s32(c22, vw2, vx2); c23 = vdotq_s32(c23, vw3, vx2);
                int8x16_t vx3 = vld1q_s8(X3 + k);
                c30 = vdotq_s32(c30, vw0, vx3); c31 = vdotq_s32(c31, vw1, vx3);
                c32 = vdotq_s32(c32, vw2, vx3); c33 = vdotq_s32(c33, vw3, vx3);
            }
            int32x4_t vrs = vld1q_s32(rsum + r);
            float32x4_t vsw = vld1q_f32(sw + r);
            float32x4_t vb = bias ? vld1q_f32(bias + r) : vdupq_n_f32(0.f);
            auto store4 = [&](float* yp, float sx, int32_t zp, int32x4_t a0, int32x4_t a1, int32x4_t a2, int32x4_t a3) {
                int32x4_t s = {vaddvq_s32(a0), vaddvq_s32(a1), vaddvq_s32(a2), vaddvq_s32(a3)};
                float32x4_t o = vmulq_f32(vcvtq_f32_s32(vsubq_s32(s, vmulq_n_s32(vrs, zp))), vmulq_n_f32(vsw, sx));
                if (bias) o = vaddq_f32(o, vb);
                vst1q_f32(yp + r, o);
            };
            store4(y0, sx0, zp0, c00, c01, c02, c03);
            store4(y1, sx1, zp1, c10, c11, c12, c13);
            store4(y2, sx2, zp2, c20, c21, c22, c23);
            store4(y3, sx3, zp3, c30, c31, c32, c33);
        }
    }
    for (; m0 < M; ++m0) gemvDotProdRange(m, xq[m0], bias, Y + static_cast<size_t>(m0) * ldy, rStart, rEnd);
}

inline void gemvNeonFallbackRange(const QMatrix& m, const DynQuant& xq, const float* bias, float* y, int rStart, int rEnd) {
    const int K = m.cols;
    const int8_t* W = m.w.data();
    const int8_t* X = xq.q;
    const float sx = xq.scale;
    const int32_t zps = xq.zpShift;
    const float* sw = m.scale.data();
    const int32_t* rsum = m.rowSum.data();

    int r = rStart;
    for (; r + 3 < rEnd; r += 4) {
        const int8_t* wp = W + static_cast<size_t>(r) * K;
        int32x4_t a0 = vdupq_n_s32(0), a1 = vdupq_n_s32(0);
        int32x4_t a2 = vdupq_n_s32(0), a3 = vdupq_n_s32(0);
        for (int k = 0; k < K; k += 16) {
            int8x16_t vx = vld1q_s8(X + k);
            int8x8_t vxl = vget_low_s8(vx);
            auto mul16 = [&](int32x4_t acc, const int8_t* p) {
                int8x16_t vw = vld1q_s8(p);
                acc = vpadalq_s16(acc, vmull_s8(vget_low_s8(vw), vxl));
                return vpadalq_s16(acc, vmull_high_s8(vw, vx));
            };
            a0 = mul16(a0, wp);
            a1 = mul16(a1, wp + 16);
            a2 = mul16(a2, wp + 32);
            a3 = mul16(a3, wp + 48);
            wp += 64;
        }
        int32x4_t sums = {vaddvq_s32(a0), vaddvq_s32(a1), vaddvq_s32(a2), vaddvq_s32(a3)};
        int32x4_t adj = vsubq_s32(sums, vmulq_n_s32(vld1q_s32(rsum + r), zps));
        float32x4_t out = vmulq_f32(vcvtq_f32_s32(adj), vmulq_n_f32(vld1q_f32(sw + r), sx));
        if (bias) out = vaddq_f32(out, vld1q_f32(bias + r));
        vst1q_f32(y + r, out);
    }
    for (; r < rEnd; ++r) {
        const int8_t* wp = W + static_cast<size_t>(r) * K;
        int32x4_t a0 = vdupq_n_s32(0);
        for (int k = 0; k < K; k += 16) {
            int8x16_t vw = vld1q_s8(wp + k), vx = vld1q_s8(X + k);
            a0 = vpadalq_s16(a0, vmull_s8(vget_low_s8(vw), vget_low_s8(vx)));
            a0 = vpadalq_s16(a0, vmull_high_s8(vw, vx));
        }
        y[r] = (vaddvq_s32(a0) - zps * rsum[r]) * (sx * sw[r]) + (bias ? bias[r] : 0.f);
    }
}

// tanh(x) vetorizada por redução de intervalo de exp(-2|x|), erro máx. < 2e-6.
inline float32x4_t fastTanhq(float32x4_t x) {
    uint32x4_t sign = vandq_u32(vreinterpretq_u32_f32(x), vdupq_n_u32(0x80000000u));
    float32x4_t ax = vminq_f32(vabsq_f32(x), vdupq_n_f32(9.0f));
    float32x4_t z = vmulq_f32(ax, vdupq_n_f32(-2.0f));
    float32x4_t nF = vrndnq_f32(vmulq_f32(z, vdupq_n_f32(1.4426950408889634f)));
    float32x4_t r = vfmsq_f32(z, nF, vdupq_n_f32(0.6931471805599453f));
    float32x4_t p = vfmaq_f32(vdupq_n_f32(0.041666667f), r, vdupq_n_f32(0.008333334f));
    p = vfmaq_f32(vdupq_n_f32(0.16666667f), r, p);
    p = vfmaq_f32(vdupq_n_f32(0.5f), r, p);
    p = vfmaq_f32(vdupq_n_f32(1.0f), r, p);
    p = vfmaq_f32(vdupq_n_f32(1.0f), r, p);
    int32x4_t pow2i = vshlq_n_s32(vaddq_s32(vcvtq_s32_f32(nF), vdupq_n_s32(127)), 23);
    float32x4_t e = vmulq_f32(p, vreinterpretq_f32_s32(pow2i));
    float32x4_t one = vdupq_n_f32(1.0f);
    float32x4_t mag = vdivq_f32(vsubq_f32(one, e), vaddq_f32(one, e));
    return vreinterpretq_f32_u32(vorrq_u32(vreinterpretq_u32_f32(mag), sign));
}

#else // Fallback escalar portável (x86_64)

inline void gemvScalarRange(const QMatrix& m, const DynQuant& xq, const float* bias, float* y, int rStart, int rEnd) {
    const int K = m.cols;
    const int8_t* W = m.w.data();
    const int8_t* X = xq.q;
    const float sx = xq.scale;
    const int32_t zps = xq.zpShift;
    const float* sw = m.scale.data();
    const int32_t* rsum = m.rowSum.data();

    int r = rStart;
    for (; r + 3 < rEnd; r += 4) {
        const int8_t* wp = W + static_cast<size_t>(r) * K;
        int32_t a0 = 0, a1 = 0, a2 = 0, a3 = 0;
        for (int k = 0; k < K; k += 16) {
            const int8_t* xk = X + k;
            for (int ki = 0; ki < 16; ++ki) {
                int32_t xv = xk[ki];
                a0 += wp[ki] * xv;
                a1 += wp[16 + ki] * xv;
                a2 += wp[32 + ki] * xv;
                a3 += wp[48 + ki] * xv;
            }
            wp += 64;
        }
        int32_t sums[4] = {a0, a1, a2, a3};
        for (int ri = 0; ri < 4; ++ri) {
            float v = static_cast<float>(sums[ri] - zps * rsum[r + ri]) * (sx * sw[r + ri]);
            y[r + ri] = bias ? (v + bias[r + ri]) : v;
        }
    }
    for (; r < rEnd; ++r) {
        const int8_t* wp = W + static_cast<size_t>(r) * K;
        int32_t acc = 0;
        for (int k = 0; k < K; ++k) acc += wp[k] * X[k];
        y[r] = static_cast<float>(acc - zps * rsum[r]) * (sx * sw[r]) + (bias ? bias[r] : 0.f);
    }
}

#endif // MOSS_TTS_NEON

inline void layerNorm(const float* x, const float* w, const float* b, float* y) {
#if MOSS_TTS_NEON
    float32x4_t vsum = vdupq_n_f32(0.f);
    for (int i = 0; i < D; i += 4) vsum = vaddq_f32(vsum, vld1q_f32(x + i));
    float mean = vaddvq_f32(vsum) / D;
    float32x4_t vmean = vdupq_n_f32(mean);
    float32x4_t vvar = vdupq_n_f32(0.f);
    for (int i = 0; i < D; i += 4) {
        float32x4_t d = vsubq_f32(vld1q_f32(x + i), vmean);
        vvar = vfmaq_f32(vvar, d, d);
    }
    float32x4_t vinv = vdupq_n_f32(1.f / std::sqrt(vaddvq_f32(vvar) / D + 1e-5f));
    for (int i = 0; i < D; i += 4) {
        float32x4_t d = vmulq_f32(vsubq_f32(vld1q_f32(x + i), vmean), vinv);
        vst1q_f32(y + i, vfmaq_f32(vld1q_f32(b + i), d, vld1q_f32(w + i)));
    }
#else
    float sum = 0.f;
    for (int i = 0; i < D; ++i) sum += x[i];
    float mean = sum / D;
    float var = 0.f;
    for (int i = 0; i < D; ++i) { float d = x[i] - mean; var += d * d; }
    float inv = 1.f / std::sqrt(var / D + 1e-5f);
    for (int i = 0; i < D; ++i) y[i] = (x[i] - mean) * inv * w[i] + b[i];
#endif
}

inline void geluInplace(float* x, int n) {
#if MOSS_TTS_NEON
    float32x4_t k0 = vdupq_n_f32(0.7978845834732056f);
    float32x4_t k1 = vdupq_n_f32(0.044714998453855515f);
    float32x4_t half = vdupq_n_f32(0.5f);
    float32x4_t one = vdupq_n_f32(1.f);
    for (int i = 0; i < n; i += 4) {
        float32x4_t v = vld1q_f32(x + i);
        float32x4_t v3 = vmulq_f32(vmulq_f32(v, v), v);
        float32x4_t arg = vmulq_f32(k0, vfmaq_f32(v, k1, v3));
        float32x4_t y = vmulq_f32(vmulq_f32(half, v), vaddq_f32(one, fastTanhq(arg)));
        vst1q_f32(x + i, y);
    }
#else
    for (int i = 0; i < n; ++i) {
        float v = x[i];
        float arg = 0.7978845834732056f * (v + 0.044714998453855515f * v * v * v);
        x[i] = 0.5f * v * (1.f + std::tanh(arg));
    }
#endif
}

inline float dot64(const float* a, const float* b) {
#if MOSS_TTS_NEON
    float32x4_t s0 = vdupq_n_f32(0.f), s1 = vdupq_n_f32(0.f);
    float32x4_t s2 = vdupq_n_f32(0.f), s3 = vdupq_n_f32(0.f);
    for (int i = 0; i < 64; i += 16) {
        s0 = vfmaq_f32(s0, vld1q_f32(a + i),      vld1q_f32(b + i));
        s1 = vfmaq_f32(s1, vld1q_f32(a + i + 4),  vld1q_f32(b + i + 4));
        s2 = vfmaq_f32(s2, vld1q_f32(a + i + 8),  vld1q_f32(b + i + 8));
        s3 = vfmaq_f32(s3, vld1q_f32(a + i + 12), vld1q_f32(b + i + 12));
    }
    return vaddvq_f32(vaddq_f32(vaddq_f32(s0, s1), vaddq_f32(s2, s3)));
#else
    float s = 0.f;
    for (int i = 0; i < 64; ++i) s += a[i] * b[i];
    return s;
#endif
}

inline void axpy64(float* y, const float* x, float a) {
#if MOSS_TTS_NEON
    float32x4_t va = vdupq_n_f32(a);
    for (int i = 0; i < 64; i += 16) {
        vst1q_f32(y + i,      vfmaq_f32(vld1q_f32(y + i),      vld1q_f32(x + i),      va));
        vst1q_f32(y + i + 4,  vfmaq_f32(vld1q_f32(y + i + 4),  vld1q_f32(x + i + 4),  va));
        vst1q_f32(y + i + 8,  vfmaq_f32(vld1q_f32(y + i + 8),  vld1q_f32(x + i + 8),  va));
        vst1q_f32(y + i + 12, vfmaq_f32(vld1q_f32(y + i + 12), vld1q_f32(x + i + 12), va));
    }
#else
    for (int i = 0; i < 64; ++i) y[i] += a * x[i];
#endif
}

inline void addInplace(float* dst, const float* src, int n) {
#if MOSS_TTS_NEON
    for (int i = 0; i < n; i += 4)
        vst1q_f32(dst + i, vaddq_f32(vld1q_f32(dst + i), vld1q_f32(src + i)));
#else
    for (int i = 0; i < n; ++i) dst[i] += src[i];
#endif
}

} // namespace tts_detail

struct KVCache {
    int cap = 0;
    int len = 0;
    int layers = 0;
    std::vector<float> k, v;

    void allocate(int nlayers, int capacity) {
        layers = nlayers;
        cap = capacity;
        len = 0;
        size_t n = static_cast<size_t>(nlayers) * tts_detail::HEADS * capacity * tts_detail::HDIM;
        k.resize(n);
        v.resize(n);
    }

    // Expande a capacidade sob demanda mantendo o histórico já calculado.
    void ensureCap(int needed) {
        if (needed <= cap) return;
        int newCap = std::min(tts_detail::MAX_POS, std::max(needed, cap + 128));
        if (newCap < needed) throw std::runtime_error("Histórico MOSS excedeu o limite");
        size_t n = static_cast<size_t>(layers) * tts_detail::HEADS * newCap * tts_detail::HDIM;
        std::vector<float> nk(n), nv(n);
        if (len > 0) {
            const size_t bytes = static_cast<size_t>(len) * tts_detail::HDIM * sizeof(float);
            for (int l = 0; l < layers; ++l) {
                for (int h = 0; h < tts_detail::HEADS; ++h) {
                    size_t dstOff = (static_cast<size_t>(l) * tts_detail::HEADS + h) * newCap * tts_detail::HDIM;
                    size_t srcOff = (static_cast<size_t>(l) * tts_detail::HEADS + h) * cap * tts_detail::HDIM;
                    std::memcpy(nk.data() + dstOff, k.data() + srcOff, bytes);
                    std::memcpy(nv.data() + dstOff, v.data() + srcOff, bytes);
                }
            }
        }
        k.swap(nk);
        v.swap(nv);
        cap = newCap;
    }

    float* kPtr(int layer, int head, int pos) {
        return k.data() + ((static_cast<size_t>(layer) * tts_detail::HEADS + head) * cap + pos) * tts_detail::HDIM;
    }
    float* vPtr(int layer, int head, int pos) {
        return v.data() + ((static_cast<size_t>(layer) * tts_detail::HEADS + head) * cap + pos) * tts_detail::HDIM;
    }

    void copyPrefixFrom(const KVCache& prefix) {
        if (layers != prefix.layers) allocate(prefix.layers, std::max(prefix.len + 192, 320));
        else ensureCap(prefix.len);
        len = prefix.len;
        const size_t bytes = static_cast<size_t>(prefix.len) * tts_detail::HDIM * sizeof(float);
        for (int l = 0; l < layers; ++l) {
            for (int h = 0; h < tts_detail::HEADS; ++h) {
                size_t srcOff = (static_cast<size_t>(l) * tts_detail::HEADS + h) * prefix.cap * tts_detail::HDIM;
                std::memcpy(kPtr(l, h, 0), prefix.k.data() + srcOff, bytes);
                std::memcpy(vPtr(l, h, 0), prefix.v.data() + srcOff, bytes);
            }
        }
    }
};

class NativeTts {
    tts_detail::MappedFile file;

    const float* wte = nullptr;
    int wteRows = 0;
    const float* audioEmb[16] = {};
    tts_detail::LayerWeights globalLayers[tts_detail::NLAYERS];
    const float* globalLnFW = nullptr;
    const float* globalLnFB = nullptr;

    tts_detail::LayerWeights localLayer;
    const float* localLnFW = nullptr;
    const float* localLnFB = nullptr;
    tts_detail::QMatrix textHead2;

    float ropeCos[tts_detail::MAX_POS][32];
    float ropeSin[tts_detail::MAX_POS][32];

    tts_detail::TwoThreadPool pool;
    std::vector<float> normBuf, qkvBuf, attnBuf, projBuf, mlpBuf, hBuf, scoresBuf;
    std::vector<tts_detail::DynQuant> xqBuf;
    KVCache localKV;
    bool useDotProd = tts_detail::hasDotProdHardware();

    static void packRange(const int8_t* src, int rows, int cols, int rStart, int rEnd,
                          int8_t* dstBase, int32_t* rowSum) {
        // Transposição em blocos 64x16 para manter leitura e escrita no cache L1.
        for (int r0 = rStart; r0 < rEnd; r0 += 64) {
            int rLim = std::min(r0 + 64, rEnd);
            for (int k = 0; k < cols; k += 16) {
                for (int r = r0; r < rLim; r += 4) {
                    int8_t* dst = dstBase + static_cast<size_t>(r) * cols + static_cast<size_t>(k) * 4;
                    for (int ri = 0; ri < 4; ++ri) {
                        int32_t s = 0;
                        for (int ki = 0; ki < 16; ++ki) {
                            int8_t v = src[static_cast<size_t>(k + ki) * rows + (r + ri)];
                            *dst++ = v;
                            s += v;
                        }
                        rowSum[r + ri] += s;
                    }
                }
            }
        }
    }

    tts_detail::QMatrix loadPacked(const uint8_t* base, size_t off, int rows, int cols) {
        tts_detail::QMatrix m;
        m.rows = rows;
        m.cols = cols;
        m.w.resize(static_cast<size_t>(rows) * cols);
        m.scale.resize(rows);
        m.rowSum.assign(rows, 0);
        const int8_t* src = reinterpret_cast<const int8_t*>(base + off);
        const int r4End = (rows / 4) * 4;
        if (r4End >= 256) {
            int mid = ((r4End / 2) / 4) * 4;
            pool.run2([&] { packRange(src, rows, cols, 0, mid, m.w.data(), m.rowSum.data()); },
                      [&] { packRange(src, rows, cols, mid, r4End, m.w.data(), m.rowSum.data()); });
        } else {
            packRange(src, rows, cols, 0, r4End, m.w.data(), m.rowSum.data());
        }
        for (int r = r4End; r < rows; ++r) {
            int8_t* dst = m.w.data() + static_cast<size_t>(r) * cols;
            int32_t s = 0;
            for (int c = 0; c < cols; ++c) {
                int8_t v = src[static_cast<size_t>(c) * rows + r];
                dst[c] = v;
                s += v;
            }
            m.rowSum[r] = s;
        }
        std::memcpy(m.scale.data(), base + off + static_cast<size_t>(rows) * cols, rows * sizeof(float));
        return m;
    }

    static tts_detail::QMatrix loadSelectedRows(const uint8_t* base, size_t off, int origRows, int cols,
                                                const int* indices, int count) {
        tts_detail::QMatrix m;
        m.rows = count;
        m.cols = cols;
        m.w.resize(static_cast<size_t>(count) * cols);
        m.scale.resize(count);
        m.rowSum.assign(count, 0);
        const int8_t* src = reinterpret_cast<const int8_t*>(base + off);
        const float* sc = reinterpret_cast<const float*>(base + off + static_cast<size_t>(origRows) * cols);
        for (int i = 0; i < count; ++i) {
            int r = indices[i];
            if (r < 0 || r >= origRows) throw std::runtime_error("Índice de controle MOSS inválido");
            m.scale[i] = sc[r];
            for (int c = 0; c < cols; ++c) {
                int8_t v = src[static_cast<size_t>(c) * origRows + r];
                m.w[static_cast<size_t>(i) * cols + c] = v;
                m.rowSum[i] += v;
            }
        }
        return m;
    }

    void linear1(const tts_detail::QMatrix& m, const float* x, const float* bias, float* y, bool parallel) {
        tts_detail::DynQuant xq;
        if (!tts_detail::quantizeInput(x, m.cols, xq)) {
            if (bias) std::memcpy(y, bias, m.rows * sizeof(float));
            else std::memset(y, 0, m.rows * sizeof(float));
            return;
        }
        auto runRange = [&](int r0, int r1) {
#if MOSS_TTS_NEON
            if (useDotProd) tts_detail::gemvDotProdRange(m, xq, bias, y, r0, r1);
            else tts_detail::gemvNeonFallbackRange(m, xq, bias, y, r0, r1);
#else
            tts_detail::gemvScalarRange(m, xq, bias, y, r0, r1);
#endif
        };
        if (parallel && m.rows >= 256) {
            int mid = ((m.rows / 2) / 4) * 4;
            pool.run2([&] { runRange(0, mid); }, [&] { runRange(mid, m.rows); });
        } else {
            runRange(0, m.rows);
        }
    }

    void linearBatch(const tts_detail::QMatrix& m, const float* X, int M, const float* bias, float* Y, bool parallel) {
        if (M == 1) {
            linear1(m, X, bias, Y, parallel);
            return;
        }
        if (static_cast<int>(xqBuf.size()) < M) xqBuf.resize(M);
        for (int i = 0; i < M; ++i) {
            if (!tts_detail::quantizeInput(X + static_cast<size_t>(i) * m.cols, m.cols, xqBuf[i]))
                std::memset(xqBuf[i].q, 0, m.cols);
        }
        int mid = ((m.rows / 2) / 4) * 4;
#if MOSS_TTS_NEON
        if (useDotProd) {
            if (parallel && m.rows >= 256) {
                pool.run2([&] { tts_detail::gemm4DotProdRange(m, xqBuf.data(), M, bias, Y, m.rows, 0, mid); },
                          [&] { tts_detail::gemm4DotProdRange(m, xqBuf.data(), M, bias, Y, m.rows, mid, m.rows); });
            } else {
                tts_detail::gemm4DotProdRange(m, xqBuf.data(), M, bias, Y, m.rows, 0, m.rows);
            }
            return;
        }
#endif
        auto runBatchRange = [&](int r0, int r1) {
            for (int i = 0; i < M; ++i) {
#if MOSS_TTS_NEON
                tts_detail::gemvNeonFallbackRange(m, xqBuf[i], bias, Y + static_cast<size_t>(i) * m.rows, r0, r1);
#else
                tts_detail::gemvScalarRange(m, xqBuf[i], bias, Y + static_cast<size_t>(i) * m.rows, r0, r1);
#endif
            }
        };
        if (parallel && m.rows >= 256) {
            pool.run2([&] { runBatchRange(0, mid); }, [&] { runBatchRange(mid, m.rows); });
        } else {
            runBatchRange(0, m.rows);
        }
    }

    void applyRope(float* vec, int pos) const {
        const float* cs = ropeCos[pos];
        const float* sn = ropeSin[pos];
        for (int i = 0; i < 32; ++i) {
            float x0 = vec[2 * i], x1 = vec[2 * i + 1];
            vec[2 * i]     = x0 * cs[i] - x1 * sn[i];
            vec[2 * i + 1] = x1 * cs[i] + x0 * sn[i];
        }
    }

    void ensureScratch(int seqLen) {
        using namespace tts_detail;
        if (static_cast<int>(normBuf.size()) < seqLen * D) {
            normBuf.resize(static_cast<size_t>(seqLen) * D);
            qkvBuf.resize(static_cast<size_t>(seqLen) * 3 * D);
            attnBuf.resize(static_cast<size_t>(seqLen) * D);
            projBuf.resize(static_cast<size_t>(seqLen) * D);
            mlpBuf.resize(static_cast<size_t>(seqLen) * MLP);
        }
    }

    void runBlock(const tts_detail::LayerWeights& L, float* H, int seqLen, int startPos,
                  KVCache& kv, int layerIdx, bool parallel) {
        using namespace tts_detail;
        ensureScratch(seqLen);
        for (int t = 0; t < seqLen; ++t)
            layerNorm(H + static_cast<size_t>(t) * D, L.ln1_w, L.ln1_b, normBuf.data() + static_cast<size_t>(t) * D);

        linearBatch(L.c_attn, normBuf.data(), seqLen, L.c_attn_b, qkvBuf.data(), parallel);

        for (int t = 0; t < seqLen; ++t) {
            int pos = startPos + t;
            float* row = qkvBuf.data() + static_cast<size_t>(t) * 3 * D;
            float* Q = row;
            float* K = row + D;
            float* V = row + 2 * D;
            for (int h = 0; h < HEADS; ++h) {
                applyRope(Q + h * HDIM, pos);
                float* kd = kv.kPtr(layerIdx, h, pos);
                std::memcpy(kd, K + h * HDIM, HDIM * sizeof(float));
                applyRope(kd, pos);
                std::memcpy(kv.vPtr(layerIdx, h, pos), V + h * HDIM, HDIM * sizeof(float));
            }
        }

        std::memset(attnBuf.data(), 0, static_cast<size_t>(seqLen) * D * sizeof(float));
        for (int t = 0; t < seqLen; ++t) {
            int total = startPos + t + 1;
            const float* Q = qkvBuf.data() + static_cast<size_t>(t) * 3 * D;
            float* outRow = attnBuf.data() + static_cast<size_t>(t) * D;
            for (int h = 0; h < HEADS; ++h) {
                const float* qh = Q + h * HDIM;
                const float* kh = kv.kPtr(layerIdx, h, 0);
                float mx = -1e30f;
                for (int s = 0; s < total; ++s) {
                    float sc = dot64(qh, kh + static_cast<size_t>(s) * HDIM) * 0.125f;
                    scoresBuf[s] = sc;
                    if (sc > mx) mx = sc;
                }
                float sum = 0.f;
                for (int s = 0; s < total; ++s) {
                    float e = std::exp(scoresBuf[s] - mx);
                    scoresBuf[s] = e;
                    sum += e;
                }
                float inv = 1.f / sum;
                float* oh = outRow + h * HDIM;
                const float* vh = kv.vPtr(layerIdx, h, 0);
                for (int s = 0; s < total; ++s) axpy64(oh, vh + static_cast<size_t>(s) * HDIM, scoresBuf[s] * inv);
            }
        }

        linearBatch(L.c_proj, attnBuf.data(), seqLen, L.c_proj_b, projBuf.data(), parallel);
        addInplace(H, projBuf.data(), seqLen * D);

        for (int t = 0; t < seqLen; ++t)
            layerNorm(H + static_cast<size_t>(t) * D, L.ln2_w, L.ln2_b, normBuf.data() + static_cast<size_t>(t) * D);
        linearBatch(L.fc_in, normBuf.data(), seqLen, L.fc_in_b, mlpBuf.data(), parallel);
        geluInplace(mlpBuf.data(), seqLen * MLP);
        linearBatch(L.fc_out, mlpBuf.data(), seqLen, L.fc_out_b, projBuf.data(), parallel);
        addInplace(H, projBuf.data(), seqLen * D);
    }

public:
    explicit NativeTts(const std::string& dir) {
        using namespace tts_detail;
        file.openReadOnly(dir + "/weights.data");

        struct Entry { size_t off; int rows, cols, q; };
        std::vector<Entry> entries;
        std::ifstream lf(dir + "/layout.txt");
        int srcOff, rows, cols, q;
        size_t pos = 0;
        while (lf >> srcOff >> rows >> cols >> q) {
            if (rows <= 0 || cols <= 0 || (q != 0 && q != 1))
                throw std::runtime_error("Layout MOSS inválido");
            entries.push_back({pos, rows, cols, q});
            pos += static_cast<size_t>(rows) * cols * (q ? 1 : 4) + (q ? static_cast<size_t>(rows) * 4 : 0);
        }
        if (entries.size() != 194 || pos != file.size)
            throw std::runtime_error("Layout MOSS incompatível com weights.data");

        auto fptr = [&](int idx) -> const float* {
            return reinterpret_cast<const float*>(file.data + entries[idx].off);
        };
        auto qmat = [&](int idx) -> QMatrix {
            return loadPacked(file.data, entries[idx].off, entries[idx].rows, entries[idx].cols);
        };

        wte = fptr(0);
        wteRows = entries[0].rows;
        for (int i = 0; i < 16; ++i) {
            if (entries[75 + i].rows < 1024 || entries[75 + i].cols != D || entries[75 + i].q != 0)
                throw std::runtime_error("Embeddings de áudio MOSS inválidos");
            audioEmb[i] = fptr(75 + i);
        }

        globalLayers[0].ln1_w = fptr(1);
        globalLayers[0].ln1_b = fptr(2);
        globalLayers[0].c_attn_b = fptr(3);
        globalLayers[0].c_proj_b = fptr(4);
        globalLayers[0].ln2_b = fptr(5);
        globalLayers[0].fc_in_b = fptr(6);
        globalLayers[0].fc_out_b = fptr(7);
        for (int l = 1; l < NLAYERS; ++l) {
            int base = 8 + 6 * (l - 1);
            globalLayers[l].ln1_b = fptr(base);
            globalLayers[l].c_attn_b = fptr(base + 1);
            globalLayers[l].c_proj_b = fptr(base + 2);
            globalLayers[l].ln2_b = fptr(base + 3);
            globalLayers[l].fc_in_b = fptr(base + 4);
            globalLayers[l].fc_out_b = fptr(base + 5);
        }
        globalLnFB = fptr(74);
        globalLnFW = fptr(139);

        for (int l = 0; l < NLAYERS; ++l) {
            int base = 91 + 4 * l;
            globalLayers[l].c_attn = qmat(base);
            globalLayers[l].c_proj = qmat(base + 1);
            globalLayers[l].fc_in  = qmat(base + 2);
            globalLayers[l].fc_out = qmat(base + 3);
        }
        for (int l = 0; l < NLAYERS; ++l) {
            int base = 140 + 2 * (11 - l);
            globalLayers[l].ln2_w = fptr(base);
            if (l > 0) globalLayers[l].ln1_w = fptr(base + 1);
        }

        localLayer.ln1_w = fptr(163);
        localLayer.ln1_b = fptr(164);
        localLayer.c_attn_b = fptr(165);
        localLayer.c_proj_b = fptr(166);
        localLayer.ln2_b = fptr(167);
        localLayer.fc_in_b = fptr(168);
        localLayer.fc_out_b = fptr(169);
        localLnFB = fptr(170);
        localLayer.c_attn = qmat(171);
        localLayer.c_proj = qmat(172);
        localLayer.fc_in  = qmat(173);
        localLayer.fc_out = qmat(174);
        int ctrlIdx[2] = {9, 7};
        textHead2 = loadSelectedRows(file.data, entries[175].off, entries[175].rows, entries[175].cols, ctrlIdx, 2);
        // As cabeças de áudio compartilham pesos com audioEmb[0..15] em FP32; entries[176..191] ficam sem carga.
        localLnFW = fptr(192);
        localLayer.ln2_w = fptr(193);

        // Libera páginas originais dos pesos INT8 já empacotados para reduzir a RAM residente.
        const size_t pg = static_cast<size_t>(sysconf(_SC_PAGESIZE));
        auto releaseRange = [&](size_t startOff, size_t endOff) {
            size_t a = (startOff + pg - 1) & ~(pg - 1);
            size_t b = endOff & ~(pg - 1);
            if (b > a) madvise(file.data + a, b - a, MADV_DONTNEED);
        };
        releaseRange(entries[91].off, entries[139].off);
        releaseRange(entries[171].off, entries[192].off);

        float invFreq[32];
        for (int i = 0; i < 32; ++i) invFreq[i] = std::pow(10000.f, -float(2 * i) / 64.f);
        for (int p = 0; p < MAX_POS; ++p) {
            for (int i = 0; i < 32; ++i) {
                float ang = p * invFreq[i];
                ropeCos[p][i] = std::cos(ang);
                ropeSin[p][i] = std::sin(ang);
            }
        }
        scoresBuf.resize(MAX_POS);
        localKV.allocate(1, 17);
        ensureScratch(16);
    }

    NativeTts(const NativeTts&) = delete;
    NativeTts& operator=(const NativeTts&) = delete;

    bool isDotProd() const { return useDotProd; }
    void setDotProd(bool enabled) { useDotProd = enabled && tts_detail::hasDotProdHardware(); }

    void runGlobal(const int32_t* ids, int seqLen, KVCache& kv, float* lastHidden, bool parallel = false) {
        using namespace tts_detail;
        int startPos = kv.len;
        if (seqLen <= 0 || startPos + seqLen > MAX_POS)
            throw std::runtime_error("Sequência MOSS excedeu o limite");
        kv.ensureCap(startPos + seqLen);
        if (static_cast<int>(hBuf.size()) < seqLen * D) hBuf.resize(static_cast<size_t>(seqLen) * D);
        for (int t = 0; t < seqLen; ++t) {
            const int32_t* row = ids + static_cast<size_t>(t) * 17;
            int textTok = row[0];
            if (textTok < 0 || textTok >= wteRows)
                throw std::runtime_error("Token de texto MOSS inválido");
            float* dst = hBuf.data() + static_cast<size_t>(t) * D;
            std::memcpy(dst, wte + static_cast<size_t>(textTok) * D, D * sizeof(float));
            for (int j = 0; j < 16; ++j) {
                int tok = row[j + 1];
                if (tok != 1024) {
                    if (tok < 0 || tok > 1024) throw std::runtime_error("Código de áudio inválido");
                    addInplace(dst, audioEmb[j] + static_cast<size_t>(tok) * D, D);
                }
            }
        }
        for (int l = 0; l < NLAYERS; ++l)
            runBlock(globalLayers[l], hBuf.data(), seqLen, startPos, kv, l, parallel);
        kv.len = startPos + seqLen;
        if (lastHidden)
            layerNorm(hBuf.data() + static_cast<size_t>(seqLen - 1) * D, globalLnFW, globalLnFB, lastHidden);
    }

    static void linearFp32Heads(const float* W, const float* x, float* logits) {
        using namespace tts_detail;
        for (int v = 0; v < 1024; v += 4) {
            const float* w0 = W + static_cast<size_t>(v) * D;
            const float* w1 = w0 + D;
            const float* w2 = w1 + D;
            const float* w3 = w2 + D;
#if MOSS_TTS_NEON
            float32x4_t s0 = vdupq_n_f32(0.f), s1 = vdupq_n_f32(0.f);
            float32x4_t s2 = vdupq_n_f32(0.f), s3 = vdupq_n_f32(0.f);
            for (int k = 0; k < D; k += 4) {
                float32x4_t xv = vld1q_f32(x + k);
                s0 = vfmaq_f32(s0, vld1q_f32(w0 + k), xv);
                s1 = vfmaq_f32(s1, vld1q_f32(w1 + k), xv);
                s2 = vfmaq_f32(s2, vld1q_f32(w2 + k), xv);
                s3 = vfmaq_f32(s3, vld1q_f32(w3 + k), xv);
            }
            logits[v]     = vaddvq_f32(s0);
            logits[v + 1] = vaddvq_f32(s1);
            logits[v + 2] = vaddvq_f32(s2);
            logits[v + 3] = vaddvq_f32(s3);
#else
            float s0 = 0.f, s1 = 0.f, s2 = 0.f, s3 = 0.f;
            for (int k = 0; k < D; ++k) {
                float xv = x[k];
                s0 += w0[k] * xv;
                s1 += w1[k] * xv;
                s2 += w2[k] * xv;
                s3 += w3[k] * xv;
            }
            logits[v]     = s0;
            logits[v + 1] = s1;
            logits[v + 2] = s2;
            logits[v + 3] = s3;
#endif
        }
    }

    bool sampleFrame(const float* globalHidden, const int32_t* seenCb0,
                     const float* random17, float& endProb, int32_t* outTokens, bool parallel = false) {
        using namespace tts_detail;
        localKV.len = 0;
        float h[D], ln[D], logits[1024];

        std::memcpy(h, globalHidden, D * sizeof(float));
        runBlock(localLayer, h, 1, 0, localKV, 0, parallel);
        layerNorm(h, localLnFW, localLnFB, ln);
        float ctrl[2];
        linear1(textHead2, ln, nullptr, ctrl, false);
        // Probabilidade bruta (T=1) alimenta a confirmação de fim por silêncio em Engine::generate.
        float mxRaw = std::max(ctrl[0], ctrl[1]);
        float e0Raw = std::exp(ctrl[0] - mxRaw), e1Raw = std::exp(ctrl[1] - mxRaw);
        endProb = e1Raw / (e0Raw + e1Raw);
        // Temperatura 0,5 no controle de parada reduz cortes prematuros e alucinações pós-frase.
        constexpr float invTextTemp = 1.f / 0.5f;
        float c0 = ctrl[0] * invTextTemp, c1 = ctrl[1] * invTextTemp;
        float mx = std::max(c0, c1);
        float e0 = std::exp(c0 - mx), e1 = std::exp(c1 - mx);
        float pCont = e0 / (e0 + e1);
        float u0 = std::clamp(random17[0], 0.f, 0.9999999403953552f);
        if (u0 > pCont) return false;

        constexpr int PREFIX_CHANNELS = 3;
        constexpr float REP_PENALTY = 1.25f;
        constexpr float INV_PREFIX_TEMP = 1.f / 1.2f;
        constexpr float PREFIX_TOP_P = 0.80f;

        for (int j = 0; j < 16; ++j) {
            const float* emb = (j == 0) ? (wte + static_cast<size_t>(9) * D)
                                        : (audioEmb[j - 1] + static_cast<size_t>(outTokens[j - 1]) * D);
            std::memcpy(h, emb, D * sizeof(float));
            runBlock(localLayer, h, 1, j + 1, localKV, 0, parallel);
            layerNorm(h, localLnFW, localLnFB, ln);
            linearFp32Heads(audioEmb[j], ln, logits);

            if (j >= PREFIX_CHANNELS) {
                // Canais residuais (cb3..15) em argmax eliminam chiado e timbre metálico.
                int bestIdx = 0;
                float bestVal = logits[0];
                for (int v = 1; v < 1024; ++v) {
                    if (logits[v] > bestVal) { bestVal = logits[v]; bestIdx = v; }
                }
                outTokens[j] = bestIdx;
                continue;
            }

            // Canais semântico/prosódicos (cb0..2): amostragem nucleus; repetição só em cb0.
            const bool penalize = (j == 0 && seenCb0 != nullptr);
            // Top-25 por inserção direta (ordem decrescente, desempate pelo menor índice).
            float topV[25];
            int topI[25];
            int count = 0;
            float minTop = -1e30f;
            for (int v = 0; v < 1024; ++v) {
                float lg = logits[v];
                if (penalize && seenCb0[v] > 0)
                    lg = (lg < 0.f) ? (lg * REP_PENALTY) : (lg / REP_PENALTY);
                lg *= INV_PREFIX_TEMP;
                if (count < 25) {
                    int p = count++;
                    while (p > 0 && lg > topV[p - 1]) {
                        topV[p] = topV[p - 1]; topI[p] = topI[p - 1]; --p;
                    }
                    topV[p] = lg; topI[p] = v;
                    minTop = topV[count - 1];
                } else if (lg > minTop) {
                    int p = 24;
                    while (p > 0 && lg > topV[p - 1]) {
                        topV[p] = topV[p - 1]; topI[p] = topI[p - 1]; --p;
                    }
                    topV[p] = lg; topI[p] = v;
                    minTop = topV[24];
                }
            }

            float prob[25];
            float tmx = topV[0], s = 0.f;
            for (int k = 0; k < 25; ++k) { prob[k] = std::exp(topV[k] - tmx); s += prob[k]; }
            float cum = 0.f, s2 = 0.f;
            int kept = 0;
            for (int k = 0; k < 25; ++k) {
                float p = prob[k] / s;
                if (cum < PREFIX_TOP_P) { s2 += prob[k]; kept = k + 1; }
                else { prob[k] = 0.f; }
                cum += p;
            }
            float u = std::clamp(random17[j + 1], 0.f, 0.9999999403953552f);
            float c2 = 0.f;
            int pick = kept - 1;
            for (int k = 0; k < kept; ++k) {
                c2 += prob[k] / s2;
                if (c2 >= u) { pick = k; break; }
            }
            outTokens[j] = topI[pick];
        }
        return true;
    }
};

} // namespace moss
