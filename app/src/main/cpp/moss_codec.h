#pragma once

// Decodificador de áudio nativo do MOSS (substitui stream.onnx).
// Lê moss_audio_tokenizer_decode_shared.data diretamente, funde projeções lineares
// adjacentes (RVQ -> stage 0, upsamples 2x entre estágios, layer_scale e média mono)
// e executa em NEON FP16 (ARMv8.2+), NEON FP32 (ARMv8.0) ou escalar (x86_64).

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <fstream>
#include <stdexcept>
#include <string>
#include <vector>

#if defined(__aarch64__) && !defined(MOSS_FORCE_SCALAR)
#include <arm_neon.h>
#include <sys/auxv.h>
#define MOSS_CODEC_NEON 1
#ifndef HWCAP_ASIMDHP
#define HWCAP_ASIMDHP (1UL << 9)
#endif
#ifdef __clang__
#define MOSS_FP16_ATTR __attribute__((target("fp16")))
#else
#define MOSS_FP16_ATTR __attribute__((target("+fp16")))
#endif
#else
#define MOSS_CODEC_NEON 0
#endif

namespace moss {

namespace codec_detail {

inline bool hasFp16Hardware() {
#if MOSS_CODEC_NEON
    static const bool supported = (getauxval(AT_HWCAP) & HWCAP_ASIMDHP) != 0;
    return supported;
#else
    return false;
#endif
}

#if MOSS_CODEC_NEON
// exp(x) vetorizada em NEON (~1e-6 de erro relativo)
static inline float32x4_t fastExpq(float32x4_t x) {
    x = vmaxq_f32(vminq_f32(x, vdupq_n_f32(88.37626266f)), vdupq_n_f32(-88.37626266f));
    const float32x4_t log2e = vdupq_n_f32(1.44269504089f);
    float32x4_t fx = vrndnq_f32(vmulq_f32(x, log2e));
    float32x4_t r = vfmsq_f32(x, fx, vdupq_n_f32(0.693359375f));
    r = vfmaq_f32(r, fx, vdupq_n_f32(2.12194440e-4f));
    float32x4_t p = vdupq_n_f32(1.9875691500e-4f);
    p = vfmaq_f32(vdupq_n_f32(1.3981999507e-3f), p, r);
    p = vfmaq_f32(vdupq_n_f32(8.3334519073e-3f), p, r);
    p = vfmaq_f32(vdupq_n_f32(4.1665795894e-2f), p, r);
    p = vfmaq_f32(vdupq_n_f32(1.6666665459e-1f), p, r);
    p = vfmaq_f32(vdupq_n_f32(5.0000001201e-1f), p, r);
    p = vfmaq_f32(r, p, vmulq_f32(r, r));
    p = vaddq_f32(p, vdupq_n_f32(1.0f));
    int32x4_t emm0 = vaddq_s32(vcvtq_s32_f32(fx), vdupq_n_s32(127));
    float32x4_t pow2n = vreinterpretq_f32_s32(vshlq_n_s32(emm0, 23));
    return vmulq_f32(p, pow2n);
}

// GELU exato via erf(x / sqrt(2)) (Abramowitz & Stegun 7.1.26, erro < 1.5e-7)
static inline float32x4_t fastGeluq(float32x4_t x) {
    float32x4_t z = vmulq_f32(x, vdupq_n_f32(0.7071067811865475f));
    float32x4_t az = vabsq_f32(z);
    float32x4_t t = vdivq_f32(vdupq_n_f32(1.0f), vfmaq_f32(vdupq_n_f32(1.0f), az, vdupq_n_f32(0.3275911f)));
    float32x4_t poly = vdupq_n_f32(1.061405429f);
    poly = vfmaq_f32(vdupq_n_f32(-1.453152027f), poly, t);
    poly = vfmaq_f32(vdupq_n_f32(1.421413741f),  poly, t);
    poly = vfmaq_f32(vdupq_n_f32(-0.284496736f), poly, t);
    poly = vfmaq_f32(vdupq_n_f32(0.254829592f),  poly, t);
    float32x4_t em = fastExpq(vnegq_f32(vmulq_f32(az, az)));
    float32x4_t erfAbs = vfmsq_f32(vdupq_n_f32(1.0f), vmulq_f32(poly, t), em);
    uint32x4_t signBit = vandq_u32(vreinterpretq_u32_f32(z), vdupq_n_u32(0x80000000u));
    float32x4_t erfVal = vreinterpretq_f32_u32(vorrq_u32(vreinterpretq_u32_f32(erfAbs), signBit));
    return vmulq_f32(vmulq_f32(x, vdupq_n_f32(0.5f)), vaddq_f32(vdupq_n_f32(1.0f), erfVal));
}

// Empacota matriz [K, N] (N múltiplo de 8) em [N/8, K, 8] FP32
inline void packF32(const float* src, int K, int N, std::vector<float>& dst) {
    dst.resize(static_cast<size_t>(K) * N);
    for (int n = 0; n < N; n += 8) {
        float* dp = dst.data() + static_cast<size_t>(n) * K;
        for (int k = 0; k < K; ++k) {
            std::memcpy(dp + k * 8, src + static_cast<size_t>(k) * N + n, 8 * sizeof(float));
        }
    }
}

// Empacota matriz [K, N] (N múltiplo de 8) em [N/8, K, 8] FP16
MOSS_FP16_ATTR inline void packF16(const float* src, int K, int N, std::vector<uint16_t>& dst) {
    dst.resize(static_cast<size_t>(K) * N);
    float16_t* out = reinterpret_cast<float16_t*>(dst.data());
    for (int n = 0; n < N; n += 8) {
        float16_t* dp = out + static_cast<size_t>(n) * K;
        for (int k = 0; k < K; ++k) {
            const float* sp = src + static_cast<size_t>(k) * N + n;
            float16x4_t lo = vcvt_f16_f32(vld1q_f32(sp));
            float16x4_t hi = vcvt_f16_f32(vld1q_f32(sp + 4));
            vst1q_f16(dp + k * 8, vcombine_f16(lo, hi));
        }
    }
}

// GEMM FP32 NEON com laço externo em N (mantém fatia de W na cache L1)
inline void gemmF32Range(const float* X, const float* Wp, float* Y,
                         int /*M*/, int K, int N, int mStart, int mEnd, bool addToY) {
    for (int n = 0; n < N; n += 8) {
        const float* wp = Wp + static_cast<size_t>(n) * K;
        int m = mStart;
        for (; m + 4 <= mEnd; m += 4) {
            const float* x0 = X + static_cast<size_t>(m) * K;
            const float* x1 = x0 + K;
            const float* x2 = x1 + K;
            const float* x3 = x2 + K;
            float* y0 = Y + static_cast<size_t>(m) * N + n;
            float* y1 = y0 + N;
            float* y2 = y1 + N;
            float* y3 = y2 + N;
            float32x4_t c00 = vdupq_n_f32(0), c01 = vdupq_n_f32(0);
            float32x4_t c10 = vdupq_n_f32(0), c11 = vdupq_n_f32(0);
            float32x4_t c20 = vdupq_n_f32(0), c21 = vdupq_n_f32(0);
            float32x4_t c30 = vdupq_n_f32(0), c31 = vdupq_n_f32(0);
            for (int k = 0; k < K; k += 4) {
                float32x4_t xv0 = vld1q_f32(x0 + k);
                float32x4_t xv1 = vld1q_f32(x1 + k);
                float32x4_t xv2 = vld1q_f32(x2 + k);
                float32x4_t xv3 = vld1q_f32(x3 + k);
                const float* w = wp + k * 8;
                #define STEP_F32(L) do { \
                    float32x4_t w0 = vld1q_f32(w + (L)*8); \
                    float32x4_t w1 = vld1q_f32(w + (L)*8 + 4); \
                    c00 = vfmaq_laneq_f32(c00, w0, xv0, L); c01 = vfmaq_laneq_f32(c01, w1, xv0, L); \
                    c10 = vfmaq_laneq_f32(c10, w0, xv1, L); c11 = vfmaq_laneq_f32(c11, w1, xv1, L); \
                    c20 = vfmaq_laneq_f32(c20, w0, xv2, L); c21 = vfmaq_laneq_f32(c21, w1, xv2, L); \
                    c30 = vfmaq_laneq_f32(c30, w0, xv3, L); c31 = vfmaq_laneq_f32(c31, w1, xv3, L); \
                } while (0)
                STEP_F32(0); STEP_F32(1); STEP_F32(2); STEP_F32(3);
                #undef STEP_F32
            }
            if (addToY) {
                c00 = vaddq_f32(c00, vld1q_f32(y0)); c01 = vaddq_f32(c01, vld1q_f32(y0 + 4));
                c10 = vaddq_f32(c10, vld1q_f32(y1)); c11 = vaddq_f32(c11, vld1q_f32(y1 + 4));
                c20 = vaddq_f32(c20, vld1q_f32(y2)); c21 = vaddq_f32(c21, vld1q_f32(y2 + 4));
                c30 = vaddq_f32(c30, vld1q_f32(y3)); c31 = vaddq_f32(c31, vld1q_f32(y3 + 4));
            }
            vst1q_f32(y0, c00); vst1q_f32(y0 + 4, c01);
            vst1q_f32(y1, c10); vst1q_f32(y1 + 4, c11);
            vst1q_f32(y2, c20); vst1q_f32(y2 + 4, c21);
            vst1q_f32(y3, c30); vst1q_f32(y3 + 4, c31);
        }
        for (; m < mEnd; ++m) {
            const float* x0 = X + static_cast<size_t>(m) * K;
            float* y0 = Y + static_cast<size_t>(m) * N + n;
            float32x4_t c0 = vdupq_n_f32(0), c1 = vdupq_n_f32(0);
            for (int k = 0; k < K; ++k) {
                float32x4_t xv = vdupq_n_f32(x0[k]);
                c0 = vfmaq_f32(c0, vld1q_f32(wp + k * 8), xv);
                c1 = vfmaq_f32(c1, vld1q_f32(wp + k * 8 + 4), xv);
            }
            if (addToY) {
                c0 = vaddq_f32(c0, vld1q_f32(y0));
                c1 = vaddq_f32(c1, vld1q_f32(y0 + 4));
            }
            vst1q_f32(y0, c0);
            vst1q_f32(y0 + 4, c1);
        }
    }
}

MOSS_FP16_ATTR static inline void store16_f16_to_f32(float* dst, float16x8_t a, float16x8_t b, bool addToY) {
    float32x4_t f0 = vcvt_f32_f16(vget_low_f16(a));
    float32x4_t f1 = vcvt_f32_f16(vget_high_f16(a));
    float32x4_t f2 = vcvt_f32_f16(vget_low_f16(b));
    float32x4_t f3 = vcvt_f32_f16(vget_high_f16(b));
    if (addToY) {
        f0 = vaddq_f32(f0, vld1q_f32(dst));
        f1 = vaddq_f32(f1, vld1q_f32(dst + 4));
        f2 = vaddq_f32(f2, vld1q_f32(dst + 8));
        f3 = vaddq_f32(f3, vld1q_f32(dst + 12));
    }
    vst1q_f32(dst, f0); vst1q_f32(dst + 4, f1);
    vst1q_f32(dst + 8, f2); vst1q_f32(dst + 12, f3);
}

MOSS_FP16_ATTR static inline void store8_f16_to_f32(float* dst, float16x8_t a, bool addToY) {
    float32x4_t f0 = vcvt_f32_f16(vget_low_f16(a));
    float32x4_t f1 = vcvt_f32_f16(vget_high_f16(a));
    if (addToY) {
        f0 = vaddq_f32(f0, vld1q_f32(dst));
        f1 = vaddq_f32(f1, vld1q_f32(dst + 4));
    }
    vst1q_f32(dst, f0); vst1q_f32(dst + 4, f1);
}

// Microkernel 4x16 FP16 com laço externo em N (mantém W[16, 256] = 8 KB na cache L1)
// e descarga em FP32 a cada bloco de K=256 (melhor SNR em K=1024 e sem spill de registradores).
MOSS_FP16_ATTR inline void gemmF16Range(const uint16_t* X16, const uint16_t* W16, float* Y,
                                        int /*M*/, int K, int N, int mStart, int mEnd, bool addToY) {
    const float16_t* X = reinterpret_cast<const float16_t*>(X16);
    const float16_t* Wp = reinterpret_cast<const float16_t*>(W16);
    constexpr int KB = 256;
    for (int k0 = 0; k0 < K; k0 += KB) {
        const int k1 = std::min(K, k0 + KB);
        const bool acc = addToY || (k0 > 0);
        int n = 0;
        for (; n + 16 <= N; n += 16) {
            const float16_t* wp0 = Wp + static_cast<size_t>(n) * K;
            const float16_t* wp1 = Wp + static_cast<size_t>(n + 8) * K;
            int m = mStart;
            for (; m + 4 <= mEnd; m += 4) {
                const float16_t* x0 = X + static_cast<size_t>(m + 0) * K;
                const float16_t* x1 = x0 + K;
                const float16_t* x2 = x1 + K;
                const float16_t* x3 = x2 + K;
                float16x8_t c00 = vdupq_n_f16(0), c01 = vdupq_n_f16(0);
                float16x8_t c10 = vdupq_n_f16(0), c11 = vdupq_n_f16(0);
                float16x8_t c20 = vdupq_n_f16(0), c21 = vdupq_n_f16(0);
                float16x8_t c30 = vdupq_n_f16(0), c31 = vdupq_n_f16(0);
                for (int k = k0; k < k1; k += 8) {
                    float16x8_t xv0 = vld1q_f16(x0 + k);
                    float16x8_t xv1 = vld1q_f16(x1 + k);
                    float16x8_t xv2 = vld1q_f16(x2 + k);
                    float16x8_t xv3 = vld1q_f16(x3 + k);
                    const float16_t* w0p = wp0 + k * 8;
                    const float16_t* w1p = wp1 + k * 8;
                    #define STEP4(L) do { \
                        float16x8_t w0 = vld1q_f16(w0p + (L)*8); \
                        float16x8_t w1 = vld1q_f16(w1p + (L)*8); \
                        c00 = vfmaq_laneq_f16(c00, w0, xv0, L); c01 = vfmaq_laneq_f16(c01, w1, xv0, L); \
                        c10 = vfmaq_laneq_f16(c10, w0, xv1, L); c11 = vfmaq_laneq_f16(c11, w1, xv1, L); \
                        c20 = vfmaq_laneq_f16(c20, w0, xv2, L); c21 = vfmaq_laneq_f16(c21, w1, xv2, L); \
                        c30 = vfmaq_laneq_f16(c30, w0, xv3, L); c31 = vfmaq_laneq_f16(c31, w1, xv3, L); \
                    } while (0)
                    STEP4(0); STEP4(1); STEP4(2); STEP4(3);
                    STEP4(4); STEP4(5); STEP4(6); STEP4(7);
                    #undef STEP4
                }
                float* ym = Y + static_cast<size_t>(m) * N + n;
                store16_f16_to_f32(ym + 0 * N, c00, c01, acc);
                store16_f16_to_f32(ym + 1 * N, c10, c11, acc);
                store16_f16_to_f32(ym + 2 * N, c20, c21, acc);
                store16_f16_to_f32(ym + 3 * N, c30, c31, acc);
            }
            for (; m < mEnd; ++m) {
                const float16_t* x0 = X + static_cast<size_t>(m) * K;
                float16x8_t c0 = vdupq_n_f16(0), c1 = vdupq_n_f16(0);
                for (int k = k0; k < k1; ++k) {
                    float16x8_t xv = vdupq_n_f16(x0[k]);
                    c0 = vfmaq_f16(c0, vld1q_f16(wp0 + k * 8), xv);
                    c1 = vfmaq_f16(c1, vld1q_f16(wp1 + k * 8), xv);
                }
                store16_f16_to_f32(Y + static_cast<size_t>(m) * N + n, c0, c1, acc);
            }
        }
        for (; n < N; n += 8) {
            const float16_t* wp0 = Wp + static_cast<size_t>(n) * K;
            int m = mStart;
            for (; m + 4 <= mEnd; m += 4) {
                const float16_t* x0 = X + static_cast<size_t>(m) * K;
                const float16_t* x1 = x0 + K, *x2 = x1 + K, *x3 = x2 + K;
                float16x8_t c0 = vdupq_n_f16(0), c1 = vdupq_n_f16(0);
                float16x8_t c2 = vdupq_n_f16(0), c3 = vdupq_n_f16(0);
                for (int k = k0; k < k1; k += 8) {
                    float16x8_t xv0 = vld1q_f16(x0 + k), xv1 = vld1q_f16(x1 + k);
                    float16x8_t xv2 = vld1q_f16(x2 + k), xv3 = vld1q_f16(x3 + k);
                    const float16_t* w0p = wp0 + k * 8;
                    #define STEP4_8(L) do { \
                        float16x8_t w0 = vld1q_f16(w0p + (L)*8); \
                        c0 = vfmaq_laneq_f16(c0, w0, xv0, L); c1 = vfmaq_laneq_f16(c1, w0, xv1, L); \
                        c2 = vfmaq_laneq_f16(c2, w0, xv2, L); c3 = vfmaq_laneq_f16(c3, w0, xv3, L); \
                    } while (0)
                    STEP4_8(0); STEP4_8(1); STEP4_8(2); STEP4_8(3);
                    STEP4_8(4); STEP4_8(5); STEP4_8(6); STEP4_8(7);
                    #undef STEP4_8
                }
                float* ym = Y + static_cast<size_t>(m) * N + n;
                store8_f16_to_f32(ym + 0 * N, c0, acc);
                store8_f16_to_f32(ym + 1 * N, c1, acc);
                store8_f16_to_f32(ym + 2 * N, c2, acc);
                store8_f16_to_f32(ym + 3 * N, c3, acc);
            }
            for (; m < mEnd; ++m) {
                const float16_t* x0 = X + static_cast<size_t>(m) * K;
                float16x8_t c0 = vdupq_n_f16(0);
                for (int k = k0; k < k1; ++k)
                    c0 = vfmaq_f16(c0, vld1q_f16(wp0 + k * 8), vdupq_n_f16(x0[k]));
                store8_f16_to_f32(Y + static_cast<size_t>(m) * N + n, c0, acc);
            }
        }
    }
}

MOSS_FP16_ATTR inline void cvtF32ToF16(const float* src, uint16_t* dst, size_t n) {
    float16_t* out = reinterpret_cast<float16_t*>(dst);
    size_t i = 0;
    for (; i + 8 <= n; i += 8) {
        float16x4_t lo = vcvt_f16_f32(vld1q_f32(src + i));
        float16x4_t hi = vcvt_f16_f32(vld1q_f32(src + i + 4));
        vst1q_f16(out + i, vcombine_f16(lo, hi));
    }
    for (; i < n; ++i) out[i] = static_cast<float16_t>(src[i]);
}

MOSS_FP16_ATTR inline void cvtF32ScaledToF16(const float* src, uint16_t* dst, int n, float scale) {
    float16_t* out = reinterpret_cast<float16_t*>(dst);
    float32x4_t vs = vdupq_n_f32(scale);
    int i = 0;
    for (; i + 8 <= n; i += 8) {
        float16x4_t lo = vcvt_f16_f32(vmulq_f32(vld1q_f32(src + i), vs));
        float16x4_t hi = vcvt_f16_f32(vmulq_f32(vld1q_f32(src + i + 4), vs));
        vst1q_f16(out + i, vcombine_f16(lo, hi));
    }
    for (; i < n; ++i) out[i] = static_cast<float16_t>(src[i] * scale);
}

// Empacota K[kLen, 64] FP16 em Kpack[ceil(kLen/8), 64, 8] para GEMM Q@K^T
MOSS_FP16_ATTR inline void packK64_f16(const uint16_t* K16, int kLen, std::vector<uint16_t>& Kp) {
    int nPad = (kLen + 7) & ~7;
    Kp.resize(static_cast<size_t>(nPad) * 64);
    const float16_t* src = reinterpret_cast<const float16_t*>(K16);
    float16_t* dst = reinterpret_cast<float16_t*>(Kp.data());
    for (int n = 0; n < nPad; n += 8) {
        float16_t* dp = dst + static_cast<size_t>(n) * 64;
        if (n + 8 <= kLen) {
            for (int d = 0; d < 64; ++d) {
                float16_t* row = dp + d * 8;
                row[0] = src[static_cast<size_t>(n + 0) * 64 + d];
                row[1] = src[static_cast<size_t>(n + 1) * 64 + d];
                row[2] = src[static_cast<size_t>(n + 2) * 64 + d];
                row[3] = src[static_cast<size_t>(n + 3) * 64 + d];
                row[4] = src[static_cast<size_t>(n + 4) * 64 + d];
                row[5] = src[static_cast<size_t>(n + 5) * 64 + d];
                row[6] = src[static_cast<size_t>(n + 6) * 64 + d];
                row[7] = src[static_cast<size_t>(n + 7) * 64 + d];
            }
        } else {
            for (int d = 0; d < 64; ++d) {
                float16_t* row = dp + d * 8;
                for (int j = 0; j < 8; ++j) {
                    row[j] = (n + j < kLen) ? src[static_cast<size_t>(n + j) * 64 + d] : static_cast<float16_t>(0);
                }
            }
        }
    }
}

// Q[mCnt, 64] @ Kpack[kPad/8, 64, 8] -> S[mCnt, kPad] (FP32)
// Usa 8x16 FP16 FMAs sem reduções horizontais!
MOSS_FP16_ATTR inline void qkGemm_f16(const uint16_t* Q16, const uint16_t* Kp16, float* S,
                                      int mCnt, int kPad) {
    gemmF16Range(Q16, Kp16, S, mCnt, 64, kPad, 0, mCnt, false);
}

// P[4, kLen] (escalado por 1024 em FP16) @ V[kLen, 64] (FP16) -> O[4, 64] (FP32)
// Processa 4 queries x 32 colunas em 2 passagens com blocos de K=256 acumulados em FP32.
MOSS_FP16_ATTR static inline void acc4x32_f16_to_f32(float* dst, float16x8_t a, float16x8_t b,
                                                     float16x8_t c, float16x8_t d,
                                                     float32x4_t vinv, bool add) {
    float32x4_t f0 = vmulq_f32(vcvt_f32_f16(vget_low_f16(a)), vinv);
    float32x4_t f1 = vmulq_f32(vcvt_f32_f16(vget_high_f16(a)), vinv);
    float32x4_t f2 = vmulq_f32(vcvt_f32_f16(vget_low_f16(b)), vinv);
    float32x4_t f3 = vmulq_f32(vcvt_f32_f16(vget_high_f16(b)), vinv);
    float32x4_t f4 = vmulq_f32(vcvt_f32_f16(vget_low_f16(c)), vinv);
    float32x4_t f5 = vmulq_f32(vcvt_f32_f16(vget_high_f16(c)), vinv);
    float32x4_t f6 = vmulq_f32(vcvt_f32_f16(vget_low_f16(d)), vinv);
    float32x4_t f7 = vmulq_f32(vcvt_f32_f16(vget_high_f16(d)), vinv);
    if (add) {
        f0 = vaddq_f32(f0, vld1q_f32(dst + 0));  f1 = vaddq_f32(f1, vld1q_f32(dst + 4));
        f2 = vaddq_f32(f2, vld1q_f32(dst + 8));  f3 = vaddq_f32(f3, vld1q_f32(dst + 12));
        f4 = vaddq_f32(f4, vld1q_f32(dst + 16)); f5 = vaddq_f32(f5, vld1q_f32(dst + 20));
        f6 = vaddq_f32(f6, vld1q_f32(dst + 24)); f7 = vaddq_f32(f7, vld1q_f32(dst + 28));
    }
    vst1q_f32(dst + 0, f0);  vst1q_f32(dst + 4, f1);
    vst1q_f32(dst + 8, f2);  vst1q_f32(dst + 12, f3);
    vst1q_f32(dst + 16, f4); vst1q_f32(dst + 20, f5);
    vst1q_f32(dst + 24, f6); vst1q_f32(dst + 28, f7);
}

MOSS_FP16_ATTR inline void pv4x64_f16(const uint16_t* P16, int pStride, const uint16_t* V16, int kLen,
                                      float* o0, float* o1, float* o2, float* o3, float invScale) {
    const float16_t* p0 = reinterpret_cast<const float16_t*>(P16);
    const float16_t* p1 = p0 + pStride;
    const float16_t* p2 = p1 + pStride;
    const float16_t* p3 = p2 + pStride;
    const float16_t* V = reinterpret_cast<const float16_t*>(V16);
    float32x4_t vinv = vdupq_n_f32(invScale);
    constexpr int KB = 256;
    for (int col = 0; col < 64; col += 32) {
        for (int k0 = 0; k0 < kLen; k0 += KB) {
            const int k1 = std::min(kLen, k0 + KB);
            const bool add = (k0 > 0);
            float16x8_t a0 = vdupq_n_f16(0), a1 = vdupq_n_f16(0), a2 = vdupq_n_f16(0), a3 = vdupq_n_f16(0);
            float16x8_t b0 = vdupq_n_f16(0), b1 = vdupq_n_f16(0), b2 = vdupq_n_f16(0), b3 = vdupq_n_f16(0);
            float16x8_t c0 = vdupq_n_f16(0), c1 = vdupq_n_f16(0), c2 = vdupq_n_f16(0), c3 = vdupq_n_f16(0);
            float16x8_t d0 = vdupq_n_f16(0), d1 = vdupq_n_f16(0), d2 = vdupq_n_f16(0), d3 = vdupq_n_f16(0);
            int k = k0;
            for (; k + 8 <= k1; k += 8) {
                float16x8_t w0 = vld1q_f16(p0 + k);
                float16x8_t w1 = vld1q_f16(p1 + k);
                float16x8_t w2 = vld1q_f16(p2 + k);
                float16x8_t w3 = vld1q_f16(p3 + k);
                const float16_t* vp = V + static_cast<size_t>(k) * 64 + col;
                #define PVSTEP(L) do { \
                    const float16_t* r = vp + (L) * 64; \
                    float16x8_t v0 = vld1q_f16(r + 0); \
                    float16x8_t v1 = vld1q_f16(r + 8); \
                    float16x8_t v2 = vld1q_f16(r + 16); \
                    float16x8_t v3 = vld1q_f16(r + 24); \
                    a0 = vfmaq_laneq_f16(a0, v0, w0, L); a1 = vfmaq_laneq_f16(a1, v1, w0, L); \
                    a2 = vfmaq_laneq_f16(a2, v2, w0, L); a3 = vfmaq_laneq_f16(a3, v3, w0, L); \
                    b0 = vfmaq_laneq_f16(b0, v0, w1, L); b1 = vfmaq_laneq_f16(b1, v1, w1, L); \
                    b2 = vfmaq_laneq_f16(b2, v2, w1, L); b3 = vfmaq_laneq_f16(b3, v3, w1, L); \
                    c0 = vfmaq_laneq_f16(c0, v0, w2, L); c1 = vfmaq_laneq_f16(c1, v1, w2, L); \
                    c2 = vfmaq_laneq_f16(c2, v2, w2, L); c3 = vfmaq_laneq_f16(c3, v3, w2, L); \
                    d0 = vfmaq_laneq_f16(d0, v0, w3, L); d1 = vfmaq_laneq_f16(d1, v1, w3, L); \
                    d2 = vfmaq_laneq_f16(d2, v2, w3, L); d3 = vfmaq_laneq_f16(d3, v3, w3, L); \
                } while (0)
                PVSTEP(0); PVSTEP(1); PVSTEP(2); PVSTEP(3);
                PVSTEP(4); PVSTEP(5); PVSTEP(6); PVSTEP(7);
                #undef PVSTEP
            }
            for (; k < k1; ++k) {
                const float16_t* r = V + static_cast<size_t>(k) * 64 + col;
                float16x8_t v0 = vld1q_f16(r + 0), v1 = vld1q_f16(r + 8);
                float16x8_t v2 = vld1q_f16(r + 16), v3 = vld1q_f16(r + 24);
                float16x8_t w0 = vdupq_n_f16(p0[k]), w1 = vdupq_n_f16(p1[k]);
                float16x8_t w2 = vdupq_n_f16(p2[k]), w3 = vdupq_n_f16(p3[k]);
                a0 = vfmaq_f16(a0, v0, w0); a1 = vfmaq_f16(a1, v1, w0);
                a2 = vfmaq_f16(a2, v2, w0); a3 = vfmaq_f16(a3, v3, w0);
                b0 = vfmaq_f16(b0, v0, w1); b1 = vfmaq_f16(b1, v1, w1);
                b2 = vfmaq_f16(b2, v2, w1); b3 = vfmaq_f16(b3, v3, w1);
                c0 = vfmaq_f16(c0, v0, w2); c1 = vfmaq_f16(c1, v1, w2);
                c2 = vfmaq_f16(c2, v2, w2); c3 = vfmaq_f16(c3, v3, w2);
                d0 = vfmaq_f16(d0, v0, w3); d1 = vfmaq_f16(d1, v1, w3);
                d2 = vfmaq_f16(d2, v2, w3); d3 = vfmaq_f16(d3, v3, w3);
            }
            acc4x32_f16_to_f32(o0 + col, a0, a1, a2, a3, vinv, add);
            acc4x32_f16_to_f32(o1 + col, b0, b1, b2, b3, vinv, add);
            acc4x32_f16_to_f32(o2 + col, c0, c1, c2, c3, vinv, add);
            acc4x32_f16_to_f32(o3 + col, d0, d1, d2, d3, vinv, add);
        }
    }
}

MOSS_FP16_ATTR inline void pvTail_f16(const float* weights, const uint16_t* V16, int kLen, float* out) {
    const float16_t* V = reinterpret_cast<const float16_t*>(V16);
    std::memset(out, 0, 64 * sizeof(float));
    for (int j = 0; j < kLen; ++j) {
        float32x4_t vw = vdupq_n_f32(weights[j]);
        const float16_t* vp = V + static_cast<size_t>(j) * 64;
        for (int d = 0; d < 64; d += 8) {
            float16x8_t v16 = vld1q_f16(vp + d);
            vst1q_f32(out + d,     vfmaq_f32(vld1q_f32(out + d),     vw, vcvt_f32_f16(vget_low_f16(v16))));
            vst1q_f32(out + d + 4, vfmaq_f32(vld1q_f32(out + d + 4), vw, vcvt_f32_f16(vget_high_f16(v16))));
        }
    }
}
#endif // MOSS_CODEC_NEON

} // namespace codec_detail

class NativeCodec {
    static constexpr int DIM = 256;
    static constexpr int HEADS = 4;
    static constexpr int HDIM = 64;
    static constexpr int FFN = 1024;
    static constexpr int NLAYERS = 12;
    static constexpr int STAGE_LAYERS[4] = {4, 2, 2, 4};
    static constexpr int STAGE_WIN[4] = {500, 800, 1200, 1600};
    static constexpr size_t EXPECTED_BYTES = 44198912;

    bool useFp16 = false;

    std::vector<float> cb[16];      // [1024, 8]
    std::vector<float> cbProj[16];  // [8, 1024]
    float cbBias[1024];             // bias fundido [4, 256]

    struct Mat {
        int K = 0, N = 0;
        bool fp16 = false;
        std::vector<float> f32;
        std::vector<uint16_t> f16;
    };

    struct Layer {
        float norm1W[DIM], norm1B[DIM];
        float norm2W[DIM], norm2B[DIM];
        Mat inProj;   // [256, 768]
        Mat outProj;  // [256, 256] (layer_scale_1 pré-multiplicado)
        Mat ffn0;     // [256, 1024]
        Mat ffn2;     // [1024, 256] (layer_scale_2 pré-multiplicado)
    };

    Layer layers[NLAYERS];
    Mat upsample[3];  // [256, 512] fundidos
    Mat finalMono;    // [256, 120] mantido em FP32 para silêncio limpo

    float ropeFreq[32];

    void storeMat(Mat& m, const float* rowMajor, int K, int N, bool allowHalf = true) {
        m.K = K;
        m.N = N;
        m.fp16 = allowHalf && useFp16;
#if MOSS_CODEC_NEON
        if (m.fp16) {
            codec_detail::packF16(rowMajor, K, N, m.f16);
        } else {
            codec_detail::packF32(rowMajor, K, N, m.f32);
        }
#else
        m.fp16 = false;
        m.f32.assign(rowMajor, rowMajor + static_cast<size_t>(K) * N);
#endif
    }

    void matmul(const float* X, const Mat& W, float* Y, int M, bool addToY,
                std::vector<uint16_t>& x16Buf) const {
#if MOSS_CODEC_NEON
        if (W.fp16) {
            x16Buf.resize(static_cast<size_t>(M) * W.K);
            codec_detail::cvtF32ToF16(X, x16Buf.data(), static_cast<size_t>(M) * W.K);
            codec_detail::gemmF16Range(x16Buf.data(), W.f16.data(), Y, M, W.K, W.N, 0, M, addToY);
            return;
        }
        codec_detail::gemmF32Range(X, W.f32.data(), Y, M, W.K, W.N, 0, M, addToY);
#else
        (void)x16Buf;
        for (int m = 0; m < M; ++m) {
            const float* x = X + static_cast<size_t>(m) * W.K;
            float* y = Y + static_cast<size_t>(m) * W.N;
            if (!addToY) std::memset(y, 0, W.N * sizeof(float));
            for (int k = 0; k < W.K; ++k) {
                float xv = x[k];
                const float* w = W.f32.data() + static_cast<size_t>(k) * W.N;
                for (int n = 0; n < W.N; ++n) y[n] += xv * w[n];
            }
        }
#endif
    }

    static void layerNorm(const float* x, const float* w, const float* b, float* y, int M) {
        for (int m = 0; m < M; ++m) {
            const float* xp = x + static_cast<size_t>(m) * DIM;
            float* yp = y + static_cast<size_t>(m) * DIM;
#if MOSS_CODEC_NEON
            float32x4_t s0 = vdupq_n_f32(0), s1 = vdupq_n_f32(0);
            for (int i = 0; i < DIM; i += 8) {
                s0 = vaddq_f32(s0, vld1q_f32(xp + i));
                s1 = vaddq_f32(s1, vld1q_f32(xp + i + 4));
            }
            float mean = vaddvq_f32(vaddq_f32(s0, s1)) * (1.f / DIM);
            float32x4_t vmean = vdupq_n_f32(mean);
            float32x4_t v0 = vdupq_n_f32(0), v1 = vdupq_n_f32(0);
            for (int i = 0; i < DIM; i += 8) {
                float32x4_t d0 = vsubq_f32(vld1q_f32(xp + i), vmean);
                float32x4_t d1 = vsubq_f32(vld1q_f32(xp + i + 4), vmean);
                v0 = vfmaq_f32(v0, d0, d0);
                v1 = vfmaq_f32(v1, d1, d1);
            }
            float invStd = 1.f / std::sqrt(vaddvq_f32(vaddq_f32(v0, v1)) * (1.f / DIM) + 1e-5f);
            float32x4_t vinv = vdupq_n_f32(invStd);
            for (int i = 0; i < DIM; i += 8) {
                float32x4_t d0 = vmulq_f32(vsubq_f32(vld1q_f32(xp + i), vmean), vinv);
                float32x4_t d1 = vmulq_f32(vsubq_f32(vld1q_f32(xp + i + 4), vmean), vinv);
                vst1q_f32(yp + i,     vfmaq_f32(vld1q_f32(b + i),     d0, vld1q_f32(w + i)));
                vst1q_f32(yp + i + 4, vfmaq_f32(vld1q_f32(b + i + 4), d1, vld1q_f32(w + i + 4)));
            }
#else
            float sum = 0;
            for (int i = 0; i < DIM; ++i) sum += xp[i];
            float mean = sum / DIM;
            float var = 0;
            for (int i = 0; i < DIM; ++i) { float d = xp[i] - mean; var += d * d; }
            float invStd = 1.f / std::sqrt(var / DIM + 1e-5f);
            for (int i = 0; i < DIM; ++i) yp[i] = (xp[i] - mean) * invStd * w[i] + b[i];
#endif
        }
    }

    static void geluInPlace(float* x, size_t n) {
#if MOSS_CODEC_NEON
        size_t vec = n & ~static_cast<size_t>(3);
        for (size_t i = 0; i < vec; i += 4) {
            vst1q_f32(x + i, codec_detail::fastGeluq(vld1q_f32(x + i)));
        }
        for (size_t i = vec; i < n; ++i) {
            x[i] = 0.5f * x[i] * (1.f + std::erff(x[i] * 0.7071067811865475f));
        }
#else
        for (size_t i = 0; i < n; ++i) {
            x[i] = 0.5f * x[i] * (1.f + std::erff(x[i] * 0.7071067811865475f));
        }
#endif
    }

    static void softmaxRow(float* s, int len) {
        float mx = -1e30f;
        int i = 0;
#if MOSS_CODEC_NEON
        float32x4_t vmax = vdupq_n_f32(-1e30f);
        for (; i + 4 <= len; i += 4) vmax = vmaxq_f32(vmax, vld1q_f32(s + i));
        mx = vmaxvq_f32(vmax);
#endif
        for (; i < len; ++i) if (s[i] > mx) mx = s[i];
        float sum = 0.f;
        i = 0;
#if MOSS_CODEC_NEON
        float32x4_t vmx = vdupq_n_f32(mx);
        float32x4_t vsum = vdupq_n_f32(0);
        for (; i + 4 <= len; i += 4) {
            float32x4_t e = codec_detail::fastExpq(vsubq_f32(vld1q_f32(s + i), vmx));
            vst1q_f32(s + i, e);
            vsum = vaddq_f32(vsum, e);
        }
        sum = vaddvq_f32(vsum);
#endif
        for (; i < len; ++i) {
            float e = std::exp(s[i] - mx);
            s[i] = e;
            sum += e;
        }
        float inv = 1.f / sum;
        i = 0;
#if MOSS_CODEC_NEON
        float32x4_t vinv = vdupq_n_f32(inv);
        for (; i + 4 <= len; i += 4) vst1q_f32(s + i, vmulq_f32(vld1q_f32(s + i), vinv));
#endif
        for (; i < len; ++i) s[i] *= inv;
    }

public:
    struct State {
        int pos[NLAYERS] = {};
        int cached[NLAYERS] = {};
        std::vector<float> kF32[NLAYERS][HEADS];
        std::vector<float> vF32[NLAYERS][HEADS];
        std::vector<uint16_t> kF16[NLAYERS][HEADS];
        std::vector<uint16_t> vF16[NLAYERS][HEADS];
        std::vector<float> bufA, bufB, normBuf, qkvBuf, attnOut, ffnBuf;
        std::vector<float> qHead, scores, cosT, sinT;
        std::vector<uint16_t> x16Buf, q16Head, kPack16, p16Buf;

        void reset() {
            for (int l = 0; l < NLAYERS; ++l) {
                pos[l] = 0;
                cached[l] = 0;
                for (int h = 0; h < HEADS; ++h) {
                    kF32[l][h].clear();
                    vF32[l][h].clear();
                    kF16[l][h].clear();
                    vF16[l][h].clear();
                }
            }
        }
    };

    explicit NativeCodec(const std::string& dataPath, bool allowFp16 = true) {
        useFp16 = allowFp16 && codec_detail::hasFp16Hardware();
        for (int i = 0; i < 32; ++i) {
            ropeFreq[i] = std::exp(static_cast<float>(i) * (-18.42068099975586f / 64.f));
        }

        std::ifstream f(dataPath, std::ios::binary | std::ios::ate);
        if (!f) throw std::runtime_error("Arquivo de pesos do codec MOSS ausente");
        if (static_cast<size_t>(f.tellg()) != EXPECTED_BYTES)
            throw std::runtime_error("Tamanho dos pesos do codec MOSS inválido");
        std::vector<float> raw(EXPECTED_BYTES / 4);
        f.seekg(0);
        if (!f.read(reinterpret_cast<char*>(raw.data()), EXPECTED_BYTES))
            throw std::runtime_error("Falha ao ler pesos do codec MOSS");

        auto ptr = [&](size_t byteOff) -> const float* {
            return raw.data() + byteOff / 4;
        };

        // 1. Fundir quantizador -> entrada do estágio 0
        const float* outProjBias = ptr(0);
        const float* outProjW = ptr(896000);
        const float* inProj0W = ptr(2468864);

        std::vector<float> Wq0(512 * 1024, 0.f);
        for (int s = 0; s < 4; ++s) {
            for (int p = 0; p < 512; ++p) {
                float* dst = Wq0.data() + static_cast<size_t>(p) * 1024 + s * 256;
                for (int c = 0; c < 192; ++c) {
                    float a = outProjW[static_cast<size_t>(c * 4 + s) * 512 + p];
                    const float* b = inProj0W + static_cast<size_t>(c) * 256;
                    for (int j = 0; j < 256; ++j) dst[j] += a * b[j];
                }
            }
        }
        std::memset(cbBias, 0, sizeof(cbBias));
        for (int s = 0; s < 4; ++s) {
            float* dst = cbBias + s * 256;
            for (int c = 0; c < 192; ++c) {
                float a = outProjBias[c * 4 + s];
                const float* b = inProj0W + static_cast<size_t>(c) * 256;
                for (int j = 0; j < 256; ++j) dst[j] += a * b[j];
            }
        }
        float biasSum512[512] = {};
        for (int q = 0; q < 16; ++q) {
            const float* qb = ptr(3072 + static_cast<size_t>(q) * 34816);
            for (int p = 0; p < 512; ++p) biasSum512[p] += qb[p];
        }
        for (int p = 0; p < 512; ++p) {
            float bv = biasSum512[p];
            const float* wp = Wq0.data() + static_cast<size_t>(p) * 1024;
            for (int j = 0; j < 1024; ++j) cbBias[j] += bv * wp[j];
        }
        for (int q = 0; q < 16; ++q) {
            const float* cbSrc = ptr(3072 + static_cast<size_t>(q) * 34816 + 2048);
            cb[q].assign(cbSrc, cbSrc + 1024 * 8);
            const float* opq = ptr(633856 + static_cast<size_t>(q) * 16384);
            cbProj[q].assign(8 * 1024, 0.f);
            for (int p = 0; p < 512; ++p) {
                const float* wp = Wq0.data() + static_cast<size_t>(p) * 1024;
                for (int d = 0; d < 8; ++d) {
                    float a = opq[p * 8 + d];
                    float* dst = cbProj[q].data() + d * 1024;
                    for (int j = 0; j < 1024; ++j) dst[j] += a * wp[j];
                }
            }
        }

        // 2. Carregar 12 camadas + 3 upsamples 2x fundidos
        size_t off = 2665472;
        int lIdx = 0;
        std::vector<float> tmp;
        for (int s = 0; s < 4; ++s) {
            for (int k = 0; k < STAGE_LAYERS[s]; ++k, ++lIdx) {
                Layer& L = layers[lIdx];
                size_t nb = 560128 + static_cast<size_t>(lIdx) * 6144;
                std::memcpy(L.norm1W, ptr(nb + 0),    DIM * 4);
                std::memcpy(L.norm1B, ptr(nb + 1024), DIM * 4);
                std::memcpy(L.norm2W, ptr(nb + 2048), DIM * 4);
                std::memcpy(L.norm2B, ptr(nb + 3072), DIM * 4);
                const float* ls1 = ptr(nb + 4096);
                const float* ls2 = ptr(nb + 5120);

                storeMat(L.inProj, ptr(off), 256, 768);
                off += 256 * 768 * 4;

                tmp.assign(ptr(off), ptr(off) + 256 * 256);
                for (int r = 0; r < 256; ++r)
                    for (int c = 0; c < 256; ++c) tmp[r * 256 + c] *= ls1[c];
                storeMat(L.outProj, tmp.data(), 256, 256);
                off += 256 * 256 * 4;

                storeMat(L.ffn0, ptr(off), 256, 1024);
                off += 256 * 1024 * 4;

                tmp.assign(ptr(off), ptr(off) + 1024 * 256);
                for (int r = 0; r < 1024; ++r)
                    for (int c = 0; c < 256; ++c) tmp[r * 256 + c] *= ls2[c];
                storeMat(L.ffn2, tmp.data(), 1024, 256);
                off += 1024 * 256 * 4;
            }
            if (s < 3) {
                const float* wOut = ptr(off); off += 256 * 768 * 4;
                const float* wIn = ptr(off);  off += 384 * 256 * 4;
                tmp.assign(256 * 512, 0.f);
                for (int r = 0; r < 256; ++r) {
                    const float* wo = wOut + static_cast<size_t>(r) * 768;
                    float* dst0 = tmp.data() + static_cast<size_t>(r) * 512;
                    float* dst1 = dst0 + 256;
                    for (int c = 0; c < 384; ++c) {
                        float a0 = wo[c * 2];
                        float a1 = wo[c * 2 + 1];
                        const float* wi = wIn + static_cast<size_t>(c) * 256;
                        for (int j = 0; j < 256; ++j) {
                            dst0[j] += a0 * wi[j];
                            dst1[j] += a1 * wi[j];
                        }
                    }
                }
                storeMat(upsample[s], tmp.data(), 256, 512);
            }
        }

        // 3. Projeção mono final mantida em FP32 (< 1% do custo)
        const float* wFin = ptr(off);
        tmp.resize(256 * 120);
        for (int r = 0; r < 256; ++r) {
            const float* src = wFin + r * 240;
            float* dst = tmp.data() + r * 120;
            for (int j = 0; j < 120; ++j) dst[j] = 0.5f * (src[2 * j] + src[2 * j + 1]);
        }
        storeMat(finalMono, tmp.data(), 256, 120, false);
    }

    bool isFp16() const { return useFp16; }

    void decodeBlock(const int32_t* codes, int frames, State& st, std::vector<float>& monoOut) const {
        if (frames <= 0) return;

        int T = frames * 4;
        st.bufA.resize(static_cast<size_t>(T) * DIM);
        for (int f = 0; f < frames; ++f) {
            float* out = st.bufA.data() + static_cast<size_t>(f) * 1024;
            std::memcpy(out, cbBias, sizeof(cbBias));
            const int32_t* cf = codes + f * 16;
            for (int q = 0; q < 16; ++q) {
                int code = cf[q];
                if (code < 0 || code >= 1024)
                    throw std::runtime_error("Código de áudio MOSS fora do intervalo");
                const float* e = cb[q].data() + code * 8;
                const float* proj = cbProj[q].data();
                for (int d = 0; d < 8; ++d) {
                    float ev = e[d];
                    const float* p = proj + d * 1024;
                    int j = 0;
#if MOSS_CODEC_NEON
                    float32x4_t ve = vdupq_n_f32(ev);
                    for (; j + 8 <= 1024; j += 8) {
                        vst1q_f32(out + j,     vfmaq_f32(vld1q_f32(out + j),     ve, vld1q_f32(p + j)));
                        vst1q_f32(out + j + 4, vfmaq_f32(vld1q_f32(out + j + 4), ve, vld1q_f32(p + j + 4)));
                    }
#endif
                    for (; j < 1024; ++j) out[j] += ev * p[j];
                }
            }
        }

        int lIdx = 0;
        for (int s = 0; s < 4; ++s) {
            const int W = STAGE_WIN[s];
            for (int k = 0; k < STAGE_LAYERS[s]; ++k, ++lIdx) {
                runLayer(lIdx, W, T, st);
            }
            if (s < 3) {
                st.bufB.resize(static_cast<size_t>(T) * 512);
                matmul(st.bufA.data(), upsample[s], st.bufB.data(), T, false, st.x16Buf);
                st.bufA.swap(st.bufB);
                T *= 2;
            }
        }

        const size_t prevSize = monoOut.size();
        monoOut.resize(prevSize + static_cast<size_t>(T) * 120);
        matmul(st.bufA.data(), finalMono, monoOut.data() + prevSize, T, false, st.x16Buf);
    }

private:
    void runLayer(int lIdx, int W, int T, State& st) const {
        const Layer& L = layers[lIdx];
        st.normBuf.resize(static_cast<size_t>(T) * DIM);
        st.qkvBuf.resize(static_cast<size_t>(T) * 768);
        st.attnOut.resize(static_cast<size_t>(T) * DIM);
        st.ffnBuf.resize(static_cast<size_t>(T) * FFN);

        layerNorm(st.bufA.data(), L.norm1W, L.norm1B, st.normBuf.data(), T);
        matmul(st.normBuf.data(), L.inProj, st.qkvBuf.data(), T, false, st.x16Buf);

        const int basePos = st.pos[lIdx];
        const int oldCached = st.cached[lIdx];
        const int totalLen = oldCached + T;
        st.cosT.resize(static_cast<size_t>(T) * 32);
        st.sinT.resize(static_cast<size_t>(T) * 32);
        for (int t = 0; t < T; ++t) {
            float p = static_cast<float>(basePos + t);
            float* cp = st.cosT.data() + static_cast<size_t>(t) * 32;
            float* sp = st.sinT.data() + static_cast<size_t>(t) * 32;
            for (int i = 0; i < 32; ++i) {
                float ang = p * ropeFreq[i];
                cp[i] = std::cos(ang);
                sp[i] = std::sin(ang);
            }
        }

        const int cacheStartPos = basePos - oldCached;
        constexpr float invSqrtD = 0.125f;

        for (int h = 0; h < HEADS; ++h) {
            st.qHead.resize(static_cast<size_t>(T) * HDIM);
            if (useFp16) {
#if MOSS_CODEC_NEON
                st.kF16[lIdx][h].resize(static_cast<size_t>(totalLen) * HDIM);
                st.vF16[lIdx][h].resize(static_cast<size_t>(totalLen) * HDIM);
                st.q16Head.resize(static_cast<size_t>(T) * HDIM);
                float kTmp[HDIM];
                for (int t = 0; t < T; ++t) {
                    const float* qkv = st.qkvBuf.data() + static_cast<size_t>(t) * 768;
                    const float* qIn = qkv + h * HDIM;
                    const float* kIn = qkv + 256 + h * HDIM;
                    const float* vIn = qkv + 512 + h * HDIM;
                    const float* cp = st.cosT.data() + static_cast<size_t>(t) * 32;
                    const float* sp = st.sinT.data() + static_cast<size_t>(t) * 32;
                    float* qOut = st.qHead.data() + static_cast<size_t>(t) * HDIM;
                    for (int i = 0; i < 32; ++i) {
                        float c = cp[i], s = sp[i];
                        float q0 = qIn[2 * i], q1 = qIn[2 * i + 1];
                        qOut[2 * i]     = (q0 * c - q1 * s) * invSqrtD;
                        qOut[2 * i + 1] = (q0 * s + q1 * c) * invSqrtD;
                        float k0 = kIn[2 * i], k1 = kIn[2 * i + 1];
                        kTmp[2 * i]     = k0 * c - k1 * s;
                        kTmp[2 * i + 1] = k0 * s + k1 * c;
                    }
                    codec_detail::cvtF32ToF16(qOut, st.q16Head.data() + static_cast<size_t>(t) * HDIM, HDIM);
                    codec_detail::cvtF32ToF16(kTmp, st.kF16[lIdx][h].data() + static_cast<size_t>(oldCached + t) * HDIM, HDIM);
                    codec_detail::cvtF32ToF16(vIn,  st.vF16[lIdx][h].data() + static_cast<size_t>(oldCached + t) * HDIM, HDIM);
                }

                // Empacota K inteiro uma única vez por cabeça (alinhado a 8 posições).
                constexpr int QBLK = 32;
                constexpr float PSCALE = 1024.f;
                constexpr float INV_PSCALE = 1.f / 1024.f;
                const uint16_t* Kbase = st.kF16[lIdx][h].data();
                const uint16_t* Vbase = st.vF16[lIdx][h].data();
                codec_detail::packK64_f16(Kbase, totalLen, st.kPack16);

                for (int t0 = 0; t0 < T; t0 += QBLK) {
                    const int mCnt = std::min(QBLK, T - t0);
                    const int pFirst = basePos + t0;
                    const int pLast = pFirst + mCnt - 1;
                    const int kLo = std::max(0, (pFirst - W + 1) - cacheStartPos);
                    const int kLo8 = kLo & ~7;
                    const int kHi = (pLast - cacheStartPos) + 1;
                    const int kLen = kHi - kLo8;
                    const int kPad = (kLen + 7) & ~7;

                    const uint16_t* kPackSlice = st.kPack16.data() + static_cast<size_t>(kLo8 / 8) * (HDIM * 8);
                    st.scores.resize(static_cast<size_t>(mCnt) * kPad);
                    codec_detail::qkGemm_f16(st.q16Head.data() + static_cast<size_t>(t0) * HDIM,
                                             kPackSlice, st.scores.data(), mCnt, kPad);

                    st.p16Buf.resize(static_cast<size_t>(mCnt) * kPad);
                    for (int u = 0; u < mCnt; ++u) {
                        int pu = pFirst + u;
                        int uLo = std::max(0, (pu - W + 1) - cacheStartPos) - kLo8;
                        int uHi = (pu - cacheStartPos) + 1 - kLo8;
                        float* row = st.scores.data() + static_cast<size_t>(u) * kPad;
                        for (int j = 0; j < uLo; ++j) row[j] = 0.f;
                        softmaxRow(row + uLo, uHi - uLo);
                        for (int j = uHi; j < kPad; ++j) row[j] = 0.f;
                        codec_detail::cvtF32ScaledToF16(row, st.p16Buf.data() + static_cast<size_t>(u) * kPad, kLen, PSCALE);
                    }

                    const uint16_t* Vblk = Vbase + static_cast<size_t>(kLo8) * HDIM;
                    int u = 0;
                    for (; u + 4 <= mCnt; u += 4) {
                        codec_detail::pv4x64_f16(
                            st.p16Buf.data() + static_cast<size_t>(u) * kPad, kPad, Vblk, kLen,
                            st.attnOut.data() + static_cast<size_t>(t0 + u + 0) * DIM + h * HDIM,
                            st.attnOut.data() + static_cast<size_t>(t0 + u + 1) * DIM + h * HDIM,
                            st.attnOut.data() + static_cast<size_t>(t0 + u + 2) * DIM + h * HDIM,
                            st.attnOut.data() + static_cast<size_t>(t0 + u + 3) * DIM + h * HDIM,
                            INV_PSCALE);
                    }
                    for (; u < mCnt; ++u) {
                        codec_detail::pvTail_f16(
                            st.scores.data() + static_cast<size_t>(u) * kPad, Vblk, kLen,
                            st.attnOut.data() + static_cast<size_t>(t0 + u) * DIM + h * HDIM);
                    }
                }
#endif
            } else {
                st.kF32[lIdx][h].resize(static_cast<size_t>(totalLen) * HDIM);
                st.vF32[lIdx][h].resize(static_cast<size_t>(totalLen) * HDIM);
                for (int t = 0; t < T; ++t) {
                    const float* qkv = st.qkvBuf.data() + static_cast<size_t>(t) * 768;
                    const float* qIn = qkv + h * HDIM;
                    const float* kIn = qkv + 256 + h * HDIM;
                    const float* vIn = qkv + 512 + h * HDIM;
                    const float* cp = st.cosT.data() + static_cast<size_t>(t) * 32;
                    const float* sp = st.sinT.data() + static_cast<size_t>(t) * 32;
                    float* qOut = st.qHead.data() + static_cast<size_t>(t) * HDIM;
                    float* kOut = st.kF32[lIdx][h].data() + static_cast<size_t>(oldCached + t) * HDIM;
                    float* vOut = st.vF32[lIdx][h].data() + static_cast<size_t>(oldCached + t) * HDIM;
                    for (int i = 0; i < 32; ++i) {
                        float c = cp[i], s = sp[i];
                        float q0 = qIn[2 * i], q1 = qIn[2 * i + 1];
                        qOut[2 * i]     = (q0 * c - q1 * s) * invSqrtD;
                        qOut[2 * i + 1] = (q0 * s + q1 * c) * invSqrtD;
                        float k0 = kIn[2 * i], k1 = kIn[2 * i + 1];
                        kOut[2 * i]     = k0 * c - k1 * s;
                        kOut[2 * i + 1] = k0 * s + k1 * c;
                    }
                    std::memcpy(vOut, vIn, HDIM * sizeof(float));
                }
                st.scores.resize(totalLen);
                const float* Kbase = st.kF32[lIdx][h].data();
                const float* Vbase = st.vF32[lIdx][h].data();
                for (int t = 0; t < T; ++t) {
                    int pt = basePos + t;
                    int kLo = std::max(0, (pt - W + 1) - cacheStartPos);
                    int kHi = (pt - cacheStartPos) + 1;
                    int kLen = kHi - kLo;
                    const float* qt = st.qHead.data() + static_cast<size_t>(t) * HDIM;
                    float* sc = st.scores.data();
                    for (int j = 0; j < kLen; ++j) {
                        const float* kp = Kbase + static_cast<size_t>(kLo + j) * HDIM;
#if MOSS_CODEC_NEON
                        float32x4_t a0 = vdupq_n_f32(0), a1 = vdupq_n_f32(0);
                        for (int d = 0; d < HDIM; d += 8) {
                            a0 = vfmaq_f32(a0, vld1q_f32(qt + d),     vld1q_f32(kp + d));
                            a1 = vfmaq_f32(a1, vld1q_f32(qt + d + 4), vld1q_f32(kp + d + 4));
                        }
                        sc[j] = vaddvq_f32(vaddq_f32(a0, a1));
#else
                        float acc = 0;
                        for (int d = 0; d < HDIM; ++d) acc += qt[d] * kp[d];
                        sc[j] = acc;
#endif
                    }
                    softmaxRow(sc, kLen);
                    float* out = st.attnOut.data() + static_cast<size_t>(t) * DIM + h * HDIM;
                    std::memset(out, 0, HDIM * sizeof(float));
                    for (int j = 0; j < kLen; ++j) {
                        float wv = sc[j];
                        const float* vp = Vbase + static_cast<size_t>(kLo + j) * HDIM;
#if MOSS_CODEC_NEON
                        float32x4_t vw = vdupq_n_f32(wv);
                        for (int d = 0; d < HDIM; d += 8) {
                            vst1q_f32(out + d,     vfmaq_f32(vld1q_f32(out + d),     vw, vld1q_f32(vp + d)));
                            vst1q_f32(out + d + 4, vfmaq_f32(vld1q_f32(out + d + 4), vw, vld1q_f32(vp + d + 4)));
                        }
#else
                        for (int d = 0; d < HDIM; ++d) out[d] += wv * vp[d];
#endif
                    }
                }
            }

            int keep = std::min(totalLen, W - 1);
            int drop = totalLen - keep;
            if (drop > 0) {
                if (useFp16) {
                    auto& kf = st.kF16[lIdx][h];
                    auto& vf = st.vF16[lIdx][h];
                    std::memmove(kf.data(), kf.data() + static_cast<size_t>(drop) * HDIM, static_cast<size_t>(keep) * HDIM * 2);
                    std::memmove(vf.data(), vf.data() + static_cast<size_t>(drop) * HDIM, static_cast<size_t>(keep) * HDIM * 2);
                    kf.resize(static_cast<size_t>(keep) * HDIM);
                    vf.resize(static_cast<size_t>(keep) * HDIM);
                } else {
                    auto& kf = st.kF32[lIdx][h];
                    auto& vf = st.vF32[lIdx][h];
                    std::memmove(kf.data(), kf.data() + static_cast<size_t>(drop) * HDIM, static_cast<size_t>(keep) * HDIM * 4);
                    std::memmove(vf.data(), vf.data() + static_cast<size_t>(drop) * HDIM, static_cast<size_t>(keep) * HDIM * 4);
                    kf.resize(static_cast<size_t>(keep) * HDIM);
                    vf.resize(static_cast<size_t>(keep) * HDIM);
                }
            }
        }
        st.pos[lIdx] += T;
        st.cached[lIdx] = std::min(totalLen, W - 1);

        matmul(st.attnOut.data(), L.outProj, st.bufA.data(), T, true, st.x16Buf);

        layerNorm(st.bufA.data(), L.norm2W, L.norm2B, st.normBuf.data(), T);
        matmul(st.normBuf.data(), L.ffn0, st.ffnBuf.data(), T, false, st.x16Buf);
        geluInPlace(st.ffnBuf.data(), static_cast<size_t>(T) * FFN);
        matmul(st.ffnBuf.data(), L.ffn2, st.bufA.data(), T, true, st.x16Buf);
    }
};

} // namespace moss
