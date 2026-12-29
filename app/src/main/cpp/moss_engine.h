#pragma once
#include <onnxruntime_cxx_api.h>
#include <algorithm>
#include <cmath>
#include <fstream>
#include <iterator>
#include <random>
#include <sstream>
#include <stdexcept>
#include <string>
#include <vector>

namespace moss {
using Codes = std::vector<int32_t>;
using Tensors = std::vector<Ort::Value>;

inline Ort::SessionOptions options() {
    Ort::SessionOptions opts;
    opts.SetIntraOpNumThreads(2);
    opts.SetInterOpNumThreads(1);
    opts.DisableCpuMemArena();
    opts.DisableMemPattern();
    opts.AddConfigEntry("session.intra_op.allow_spinning", "0");
    return opts;
}

// Os grafos são fixados por revisão. A ordem das saídas K/V é a mesma
// das entradas K/V de decode_step, sem copiar o histórico entre passos.
class Graph {
    Ort::Session session;
    std::vector<Ort::AllocatedStringPtr> names;
    std::vector<const char*> inputs, outputs;
public:
    Graph(Ort::Env& env, const std::string& file) : session(env, file.c_str(), options()) {
        Ort::AllocatorWithDefaultOptions allocator;
        for (size_t i = 0; i < session.GetInputCount(); ++i) {
            names.push_back(session.GetInputNameAllocated(i, allocator));
            inputs.push_back(names.back().get());
        }
        for (size_t i = 0; i < session.GetOutputCount(); ++i) {
            names.push_back(session.GetOutputNameAllocated(i, allocator));
            outputs.push_back(names.back().get());
        }
    }

    Tensors run(const Tensors& args) {
        if (args.size() != inputs.size()) throw std::runtime_error("Entradas MOSS incompatíveis");
        return session.Run(Ort::RunOptions{nullptr}, inputs.data(), args.data(), args.size(),
                           outputs.data(), outputs.size());
    }
};

template<typename T>
Ort::Value tensor(T* data, std::initializer_list<int64_t> dims) {
    static const auto cpu = Ort::MemoryInfo::CreateCpu(OrtArenaAllocator, OrtMemTypeDefault);
    size_t n = 1;
    for (auto dim : dims) n *= dim;
    return Ort::Value::CreateTensor<T>(cpu, data, n, dims.begin(), dims.size());
}

class Engine {
    const std::string dir;
    Ort::Env env{ORT_LOGGING_LEVEL_ERROR, "moss"};
    Graph prefill, step, sample, decoder;
    Codes prompts[5], cloned;
    std::string lastClone;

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
        std::vector<float> stereo(length * 2);
        for (int i = 0; i < length; ++i) stereo[i] = stereo[length + i] = pcm[i] / 32768.f;
        Graph encoder(env, dir + "/moss_audio_tokenizer_encode.onnx");
        Tensors in;
        in.push_back(tensor(stereo.data(), {1, 2, length}));
        in.push_back(tensor(&length, {1}));
        auto result = encoder.run(in);
        int frames = result[1].GetTensorData<int32_t>()[0];
        auto p = result[0].GetTensorData<int32_t>();
        if (frames < 1 || frames > 300 || result[0].GetTensorTypeAndShapeInfo().GetElementCount() < frames * 16u)
            throw std::runtime_error("Referência MOSS inválida");
        return Codes(p, p + frames * 16);
    }

    Tensors start(const Codes& text, const Codes& ref, int32_t& length) {
        Codes ids;
        auto add = [&](int id) {
            ids.push_back(id);
            ids.insert(ids.end(), 16, 1024);
        };
        for (int t : prompts[0]) add(t);
        add(6);
        for (size_t i = 0; i < ref.size(); i += 16) {
            ids.push_back(8);
            ids.insert(ids.end(), ref.begin() + i, ref.begin() + i + 16);
        }
        add(7);
        for (int t : prompts[1]) add(t);
        for (int t : text) add(t);
        for (int t : prompts[2]) add(t);
        add(6);
        length = static_cast<int32_t>(ids.size() / 17);
        Codes mask(length, 1);
        Tensors in;
        in.push_back(tensor(ids.data(), {1, length, 17}));
        in.push_back(tensor(mask.data(), {1, length}));
        return prefill.run(in);
    }

    Codes generate(const Codes& text, const Codes& ref) {
        int32_t length;
        auto history = start(text, ref, length);
        Codes audio, seen(16 * 1024), row(17, 9);
        std::mt19937 rng(1234);
        std::uniform_real_distribution<float> unit(0.f, 1.f);
        for (int frame = 0; frame < 375; ++frame) {
            auto& hidden = history[0];
            const auto count = hidden.GetTensorTypeAndShapeInfo().GetElementCount();
            float random[17];
            for (auto& u : random) u = unit(rng);
            Tensors local;
            local.push_back(tensor(hidden.GetTensorMutableData<float>() + count - 768, {1, 768}));
            local.push_back(tensor(seen.data(), {1, 16, 1024}));
            local.push_back(tensor(random, {1}));
            local.push_back(tensor(random + 1, {1, 16}));
            auto result = sample.run(local);
            if (!result[0].GetTensorData<int32_t>()[0]) return audio;
            const auto tokens = result[1].GetTensorData<int32_t>();
            for (int i = 0; i < 16; ++i) {
                if (tokens[i] < 0 || tokens[i] >= 1024) throw std::runtime_error("Código de áudio inválido");
                seen[i * 1024 + tokens[i]] = 1;
                audio.push_back(tokens[i]);
                row[i + 1] = tokens[i];
            }
            Tensors in;
            in.push_back(tensor(row.data(), {1, 1, 17}));
            in.push_back(tensor(&length, {1}));
            for (size_t i = 1; i < history.size(); ++i) in.push_back(std::move(history[i]));
            history = step.run(in);
            ++length;
        }
        throw std::runtime_error("Trecho MOSS excedeu o limite de duração");
    }

public:
    explicit Engine(const std::string& root) :
        dir(root), prefill(env, dir + "/prefill.onnx"), step(env, dir + "/decode_step.onnx"),
        sample(env, dir + "/local_fixed_sampled_frame.onnx"),
        decoder(env, dir + "/moss_audio_tokenizer_decode_full.onnx") {
        std::ifstream file(dir + "/prompts.txt");
        for (auto& prompt : prompts) {
            std::string line;
            std::getline(file, line);
            std::istringstream values(line);
            prompt.assign(std::istream_iterator<int>(values), std::istream_iterator<int>());
            if (prompt.empty()) throw std::runtime_error("Dados MOSS ausentes");
        }
        if (prompts[3].size() % 16 || prompts[4].size() % 16)
            throw std::runtime_error("Voz MOSS inválida");
    }

    std::vector<float> speak(const Codes& text, int preset, const std::string& path) {
        if (!preset && path != lastClone) {
            cloned = encode(path);
            lastClone = path;
        }
        if (text.empty() || text.size() > 256 || preset < 0 || preset > 2)
            throw std::runtime_error("Entrada MOSS inválida");
        auto audio = generate(text, preset ? prompts[2 + preset] : cloned);
        int32_t frames = static_cast<int32_t>(audio.size() / 16);
        if (!frames) throw std::runtime_error("MOSS não gerou áudio");
        Tensors in;
        in.push_back(tensor(audio.data(), {1, frames, 16}));
        in.push_back(tensor(&frames, {1}));
        auto result = decoder.run(in);
        const auto samples = result[0].GetTensorData<float>();
        const auto shape = result[0].GetTensorTypeAndShapeInfo().GetShape();
        const int length = result[1].GetTensorData<int32_t>()[0];
        if (shape.size() != 3 || shape[1] != 2 || length <= 0 || length > shape[2])
            throw std::runtime_error("Saída MOSS inválida");
        // Estéreo 48 kHz -> mono 24 kHz. Filtro passa-baixa antes da decimação.
        std::vector<float> pcm(length / 2);
        auto mono = [&](int i) {
            i = std::clamp(i, 0, length - 1);
            return (samples[i] + samples[shape[2] + i]) * .5f;
        };
        for (int i = 0; i < length / 2; ++i) {
            int j = i * 2;
            pcm[i] = .5f * mono(j) + .28125f * (mono(j-1) + mono(j+1))
                     - .03125f * (mono(j-3) + mono(j+3));
        }
        return pcm;
    }
};
} // namespace moss
