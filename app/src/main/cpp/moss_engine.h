#pragma once

#include "moss_codec.h"
#include "moss_tts.h"
#include <onnxruntime_cxx_api.h>
#include <algorithm>
#include <array>
#include <cmath>
#include <condition_variable>
#include <exception>
#include <fstream>
#include <functional>
#include <iterator>
#include <memory>
#include <mutex>
#include <random>
#include <sstream>
#include <stdexcept>
#include <string>
#include <thread>
#include <vector>

namespace moss {
using Codes = std::vector<int32_t>;

namespace detail {
inline Ort::SessionOptions encoderOptions() {
    Ort::SessionOptions opts;
    opts.SetIntraOpNumThreads(2);
    opts.SetInterOpNumThreads(1);
    opts.DisableCpuMemArena();
    opts.DisableMemPattern();
    opts.AddConfigEntry("session.intra_op.allow_spinning", "0");
    return opts;
}

template<typename T>
Ort::Value tensor(T* data, std::initializer_list<int64_t> dims) {
    static const auto cpu = Ort::MemoryInfo::CreateCpu(OrtArenaAllocator, OrtMemTypeDefault);
    size_t n = 1;
    for (auto dim : dims) n *= dim;
    return Ort::Value::CreateTensor<T>(cpu, data, n, dims.begin(), dims.size());
}
} // namespace detail

// Uma única thread persistente para decodificar blocos do codec em paralelo ao TTS,
// evitando criar/destruir uma pthread a cada 8 quadros (~15-40 vezes por frase).
class DecodeWorker {
    std::mutex mtx;
    std::condition_variable cv;
    std::thread thread;
    std::function<void()> task;
    std::exception_ptr error;
    bool busy = false;
    bool stop = false;

    void loop() {
        for (;;) {
            std::function<void()> fn;
            {
                std::unique_lock<std::mutex> lock(mtx);
                cv.wait(lock, [&] { return stop || busy; });
                if (stop && !busy) return;
                fn = std::move(task);
            }
            std::exception_ptr err;
            try {
                fn();
            } catch (...) {
                err = std::current_exception();
            }
            {
                std::lock_guard<std::mutex> lock(mtx);
                error = err;
                busy = false;
            }
            cv.notify_all();
        }
    }

public:
    DecodeWorker() = default;
    DecodeWorker(const DecodeWorker&) = delete;
    DecodeWorker& operator=(const DecodeWorker&) = delete;

    ~DecodeWorker() {
        {
            std::unique_lock<std::mutex> lock(mtx);
            cv.wait(lock, [&] { return !busy; });
            stop = true;
        }
        cv.notify_all();
        if (thread.joinable()) thread.join();
    }

    void submit(std::function<void()> fn) {
        {
            std::unique_lock<std::mutex> lock(mtx);
            cv.wait(lock, [&] { return !busy; });
            if (!thread.joinable()) thread = std::thread(&DecodeWorker::loop, this);
            task = std::move(fn);
            error = nullptr;
            busy = true;
        }
        cv.notify_all();
    }

    void wait() {
        std::exception_ptr err;
        {
            std::unique_lock<std::mutex> lock(mtx);
            cv.wait(lock, [&] { return !busy; });
            err = error;
            error = nullptr;
        }
        if (err) std::rethrow_exception(err);
    }

    void waitNoThrow() noexcept {
        std::unique_lock<std::mutex> lock(mtx);
        cv.wait(lock, [&] { return !busy; });
        error = nullptr;
    }
};

// Cada frase tem seu próprio histórico do codec. Enquanto o motor gera o
// próximo bloco, a thread persistente converte o anterior de códigos para áudio.
class AudioDecoder {
    static constexpr int framesPerBlock = 8; // 0,64 s a 12,5 quadros/s.
    static constexpr size_t initialMonoSamples = 48000 * 4;
    const NativeCodec& codec;
    DecodeWorker& worker;
    NativeCodec::State state;
    std::vector<float> mono;
    Codes block;
    Codes inFlight;

    void decode(const Codes& codes) {
        const int frames = static_cast<int>(codes.size() / 16);
        codec.decodeBlock(codes.data(), frames, state, mono);
    }

    void wait() {
        worker.wait();
    }

public:
    AudioDecoder(const NativeCodec& c, DecodeWorker& w) : codec(c), worker(w) {
        mono.reserve(initialMonoSamples);
        block.reserve(framesPerBlock * 16);
        inFlight.reserve(framesPerBlock * 16);
    }

    ~AudioDecoder() {
        // Garante fim do trabalho em voo antes de destruir state, mono e inFlight.
        worker.waitNoThrow();
    }

    void append(const int32_t* tokens) {
        block.insert(block.end(), tokens, tokens + 16);
        if (static_cast<int>(block.size()) < framesPerBlock * 16) return;
        wait();
        block.swap(inFlight);
        block.clear();
        worker.submit([this]() { decode(inFlight); });
    }

    void flush() {
        wait();
        if (!block.empty()) {
            decode(block);
            block.clear();
        }
    }

    bool endsInSilence() {
        flush();
        // Só antecipa o fim se os últimos 160 ms inteiros estiverem abaixo de −46 dBFS.
        constexpr size_t tail = 2 * 3840;
        return mono.size() >= tail && std::all_of(mono.end() - tail, mono.end(),
            [](float v) { return std::abs(v) < .005f; });
    }

    std::vector<float> finish() {
        flush();
        if (mono.size() < 2) throw std::runtime_error("MOSS não gerou áudio");
        // Decimação 48 -> 24 kHz com FIR meia-banda Kaiser de 31 taps (beta = 6,5).
        constexpr float c0 = 0.499968666f;
        constexpr float taps[8] = {
            +0.314086307f, -0.094039189f, +0.045270509f, -0.022882568f,
            +0.010841148f, -0.004432291f, +0.001371382f, -0.000199631f,
        };
        const int length = static_cast<int>(mono.size());
        const int outLen = length / 2;
        std::vector<float> pcm(outLen);
        auto at = [&](int i) { return mono[std::clamp(i, 0, length - 1)]; };
        double sum = 0.0;
        for (int i = 0; i < outLen; ++i) {
            const int j = i * 2;
            float v = c0 * mono[j];
            if (j >= 15 && j + 15 < length) {
                for (int t = 0; t < 8; ++t) {
                    const int off = 2 * t + 1;
                    v += taps[t] * (mono[j - off] + mono[j + off]);
                }
            } else {
                for (int t = 0; t < 8; ++t) {
                    const int off = 2 * t + 1;
                    v += taps[t] * (at(j - off) + at(j + off));
                }
            }
            pcm[i] = v;
            sum += v;
        }
        // Remove desvio DC e atenua picos acima de 0,98 sem alterar vozes já equilibradas.
        const float dc = static_cast<float>(sum / outLen);
        float peak = 0.f;
        for (float& s : pcm) {
            s -= dc;
            float a = std::abs(s);
            if (a > peak) peak = a;
        }
        if (peak > 0.98f) {
            const float gain = 0.98f / peak;
            for (float& s : pcm) s *= gain;
        }
        return pcm;
    }
};

class Engine {
    static constexpr int BUILTIN_VOICES = 4;
    static constexpr int PRESET_CONTINUATION = -1;
    static constexpr int PRESET_CLONE = 0;
    static constexpr int SLOT_CONTINUATION = BUILTIN_VOICES + 1;

    const std::string dir;
    NativeTts tts;
    NativeCodec codec;
    DecodeWorker decodeWorker;
    std::unique_ptr<Ort::Env> ortEnv;
    Codes prompts[3 + BUILTIN_VOICES];
    std::string lastClone;
    KVCache prefixKV[BUILTIN_VOICES + 2];
    KVCache workKV;

    Codes encode(const std::string& path) {
        std::ifstream src(path, std::ios::binary | std::ios::ate);
        auto bytes = src.tellg();
        if (bytes < 3 * 96000 || bytes > 8 * 96000 || bytes % 2)
            throw std::runtime_error("Referência MOSS ausente ou inválida");
        int32_t length = static_cast<int32_t>(bytes) / 2;
        std::vector<int16_t> pcm(length);
        src.seekg(0);
        if (!src.read(reinterpret_cast<char*>(pcm.data()), length * 2))
            throw std::runtime_error("Erro de leitura da referência MOSS");
        std::vector<float> stereo(static_cast<size_t>(length) * 2);
        for (int i = 0; i < length; ++i) stereo[i] = stereo[length + i] = pcm[i] / 32768.f;

        if (!ortEnv) ortEnv = std::make_unique<Ort::Env>(ORT_LOGGING_LEVEL_ERROR, "moss");
        const std::string file = dir + "/moss_audio_tokenizer_encode.onnx";
        Ort::Session session(*ortEnv, file.c_str(), detail::encoderOptions());
        Ort::AllocatorWithDefaultOptions allocator;
        std::vector<Ort::AllocatedStringPtr> names;
        std::vector<const char*> inputs, outputs;
        for (size_t i = 0; i < session.GetInputCount(); ++i) {
            names.push_back(session.GetInputNameAllocated(i, allocator));
            inputs.push_back(names.back().get());
        }
        for (size_t i = 0; i < session.GetOutputCount(); ++i) {
            names.push_back(session.GetOutputNameAllocated(i, allocator));
            outputs.push_back(names.back().get());
        }
        if (inputs.size() != 2 || outputs.size() < 2)
            throw std::runtime_error("Codificador MOSS incompatível");
        std::vector<Ort::Value> in;
        in.push_back(detail::tensor(stereo.data(), {1, 2, length}));
        in.push_back(detail::tensor(&length, {1}));
        auto result = session.Run(Ort::RunOptions{nullptr}, inputs.data(), in.data(), in.size(),
                                  outputs.data(), outputs.size());
        int frames = result[1].GetTensorData<int32_t>()[0];
        auto p = result[0].GetTensorData<int32_t>();
        if (frames < 1 || frames > 300 || result[0].GetTensorTypeAndShapeInfo().GetElementCount() < frames * 16u)
            throw std::runtime_error("Referência MOSS inválida");
        return Codes(p, p + frames * 16);
    }

    KVCache buildPrefix(const Codes& ref) {
        Codes ids;
        auto add = [&](int id) {
            ids.push_back(id);
            ids.insert(ids.end(), 16, 1024);
        };
        for (int t : prompts[0]) add(t);
        if (ref.empty()) {
            add(505);
            add(587);
        } else {
            add(6);
            for (size_t i = 0; i < ref.size(); i += 16) {
                ids.push_back(8);
                ids.insert(ids.end(), ref.begin() + i, ref.begin() + i + 16);
            }
            add(7);
        }
        for (int t : prompts[1]) add(t);
        const int len = static_cast<int>(ids.size() / 17);
        KVCache kv;
        kv.allocate(tts_detail::NLAYERS, len);
        tts.runGlobal(ids.data(), len, kv, nullptr, true);
        return kv;
    }

    std::vector<float> generate(const Codes& text, const KVCache& prefix) {
        workKV.copyPrefixFrom(prefix);
        Codes suffix;
        auto add = [&](int id) {
            suffix.push_back(id);
            suffix.insert(suffix.end(), 16, 1024);
        };
        for (int t : text) add(t);
        for (int t : prompts[2]) add(t);
        add(6);
        float hidden[tts_detail::D];
        // Prefill roda com 2 threads enquanto o codec ainda está ocioso.
        tts.runGlobal(suffix.data(), static_cast<int>(suffix.size() / 17), workKV, hidden, true);

        AudioDecoder audio(codec, decodeWorker);
        constexpr int REP_WINDOW = 32; // 2,56 s a 12,5 quadros/s.
        std::array<int32_t, 1024> seenCb0{};
        std::array<int32_t, REP_WINDOW> histCb0{};
        int histLen = 0, histPos = 0;
        Codes row(17, 9);
        std::mt19937 rng(1234);
        std::uniform_real_distribution<float> unit(0.f, 1.f);
        int checkEnd = -1;
        for (int frame = 0; frame < 375; ++frame) {
            float random[17];
            for (auto& u : random) u = unit(rng);
            float endProbability = 0.f;
            int32_t tokens[16];
            // Geração usa 1 thread no TTS e 1 thread no codec em paralelo (2 threads ativas).
            if (!tts.sampleFrame(hidden, seenCb0.data(), random, endProbability, tokens, false))
                return audio.finish();
            // Às vezes o sorteio ignora o fim da frase e o modelo começa a repetir.
            // Espera mais três quadros (240 ms) e confirma silêncio no PCM. Se a
            // voz ainda estiver ativa, conserva o histórico e continua a síntese.
            if (frame == checkEnd && audio.endsInSilence()) return audio.finish();
            if (frame >= checkEnd && endProbability > .25f) checkEnd = frame + 3;
            for (int i = 0; i < 16; ++i) {
                if (tokens[i] < 0 || tokens[i] >= 1024) throw std::runtime_error("Código de áudio inválido");
                row[i + 1] = tokens[i];
            }
            if (histLen == REP_WINDOW) {
                --seenCb0[histCb0[histPos]];
            } else {
                ++histLen;
            }
            histCb0[histPos] = tokens[0];
            ++seenCb0[tokens[0]];
            histPos = (histPos + 1) % REP_WINDOW;
            audio.append(tokens);
            tts.runGlobal(row.data(), 1, workKV, hidden, false);
        }
        throw std::runtime_error("Trecho MOSS excedeu o limite de duração");
    }

public:
    explicit Engine(const std::string& root, bool useFp16 = true)
        : dir(root), tts(root), codec(root + "/moss_audio_tokenizer_decode_shared.data", useFp16) {
        std::ifstream file(dir + "/prompts.txt");
        for (auto& prompt : prompts) {
            std::string line;
            std::getline(file, line);
            std::istringstream values(line);
            prompt.assign(std::istream_iterator<int>(values), std::istream_iterator<int>());
            if (prompt.empty()) throw std::runtime_error("Dados MOSS ausentes");
        }
        for (int i = 0; i < BUILTIN_VOICES; ++i) {
            if (prompts[3 + i].size() % 16) throw std::runtime_error("Voz MOSS inválida");
        }
    }

    bool isDotProd() const { return tts.isDotProd(); }
    bool isFp16() const { return codec.isFp16(); }
    void setDotProd(bool enabled) { tts.setDotProd(enabled); }

    std::vector<float> speak(const Codes& text, int preset, const std::string& path) {
        if (text.empty() || text.size() > 256 || preset < PRESET_CONTINUATION || preset > BUILTIN_VOICES)
            throw std::runtime_error("Entrada MOSS inválida");
        const int slot = preset == PRESET_CONTINUATION ? SLOT_CONTINUATION : preset;
        if (preset == PRESET_CLONE) {
            if (path != lastClone) {
                Codes ref = encode(path);
                prefixKV[0] = buildPrefix(ref);
                lastClone = path;
            }
        } else if (prefixKV[slot].len == 0) {
            prefixKV[slot] = buildPrefix(preset == PRESET_CONTINUATION ? Codes{} : prompts[2 + preset]);
        }
        return generate(text, prefixKV[slot]);
    }
};
} // namespace moss
