#pragma once
#include <onnxruntime_cxx_api.h>
#include <algorithm>
#include <cmath>
#include <fstream>
#include <future>
#include <iterator>
#include <random>
#include <sstream>
#include <stdexcept>
#include <string>
#include <vector>

namespace moss {
using Codes = std::vector<int32_t>;
using Tensors = std::vector<Ort::Value>;

inline Ort::SessionOptions options(bool repeated) {
    Ort::SessionOptions opts;
    // Na geração há dois grafos em paralelo (códigos e codec). Cada um
    // reaproveita os buffers dos blocos, sem criar mais uma equipe de threads.
    opts.SetIntraOpNumThreads(repeated ? 1 : 2);
    opts.SetInterOpNumThreads(1);
    if (!repeated) {
        opts.DisableCpuMemArena();
        opts.DisableMemPattern();
    }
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
    Graph(Ort::Env& env, const std::string& file, bool repeated = false)
        : session(env, file.c_str(), options(repeated)) {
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

// Cada frase tem seu próprio histórico do codec. Enquanto o modelo calcula o
// próximo bloco, uma única tarefa converte o anterior de códigos para áudio.
class AudioDecoder {
    static constexpr int framesPerBlock = 16; // 1,28 s a 12,5 quadros/s.
    Graph& decoder;
    int32_t first = 0;
    float empty = 0;
    Tensors past;
    std::vector<float> mono;
    Codes block;
    // Destruído primeiro: também espera pelo trabalho em caso de exceção em generate.
    std::future<void> pending;

    void decode(Codes& codes) {
        int32_t frames = static_cast<int32_t>(codes.size() / 16);
        Tensors in;
        in.push_back(tensor(codes.data(), {1, frames, 16}));
        in.push_back(tensor(&frames, {1}));
        for (auto& value : past) in.push_back(std::move(value));
        auto result = decoder.run(in);
        if (result.size() != past.size() + 2)
            throw std::runtime_error("Histórico do codec MOSS incompatível");
        const auto shape = result[0].GetTensorTypeAndShapeInfo().GetShape();
        const int length = result[1].GetTensorData<int32_t>()[0];
        if (shape.size() != 3 || shape[0] != 1 || shape[1] != 2 ||
            length != frames * 3840 || length > shape[2])
            throw std::runtime_error("Saída MOSS inválida");
        const auto samples = result[0].GetTensorData<float>();
        for (int i = 0; i < length; ++i)
            mono.push_back((samples[i] + samples[shape[2] + i]) * .5f);
        for (size_t i = 0; i < past.size(); ++i) past[i] = std::move(result[i + 2]);
    }

    void wait() {
        if (pending.valid()) pending.get();
    }

public:
    explicit AudioDecoder(Graph& graph) : decoder(graph) {
        // Quatro posições dos transformers e doze camadas de atenção do codec.
        for (int i = 0; i < 4; ++i) past.push_back(tensor(&first, {1}));
        for (int i = 0; i < 12; ++i) {
            past.push_back(tensor(&first, {1}));
            past.push_back(tensor(&empty, {1, 4, 0, 64}));
            past.push_back(tensor(&empty, {1, 4, 0, 64}));
            past.push_back(tensor(&first, {1, 0}));
        }
    }

    void append(const int32_t* tokens) {
        block.insert(block.end(), tokens, tokens + 16);
        if (block.size() < framesPerBlock * 16) return;
        wait();
        Codes next;
        next.swap(block);
        pending = std::async([this, codes = std::move(next)]() mutable { decode(codes); });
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
        if (mono.empty()) throw std::runtime_error("MOSS não gerou áudio");
        // Filtra uma única vez a 48 kHz, sem criar bordas nas emendas dos blocos.
        const int length = static_cast<int>(mono.size());
        std::vector<float> pcm(length / 2);
        auto at = [&](int i) { return mono[std::clamp(i, 0, length - 1)]; };
        for (int i = 0; i < length / 2; ++i) {
            int j = i * 2;
            pcm[i] = .5f * at(j) + .28125f * (at(j-1) + at(j+1))
                     - .03125f * (at(j-3) + at(j+3));
        }
        return pcm;
    }
};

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

    std::vector<float> generate(const Codes& text, const Codes& ref) {
        int32_t length;
        auto history = start(text, ref, length);
        AudioDecoder audio(decoder);
        Codes seen(16 * 1024), row(17, 9);
        std::mt19937 rng(1234);
        std::uniform_real_distribution<float> unit(0.f, 1.f);
        int checkEnd = -1;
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
            if (!result[0].GetTensorData<int32_t>()[0]) return audio.finish();
            // Às vezes o sorteio ignora o fim da frase e o modelo começa a repetir.
            // Espera mais três quadros (240 ms) e confirma silêncio no PCM. Se a
            // voz ainda estiver ativa, conserva o histórico e continua a síntese.
            if (frame == checkEnd && audio.endsInSilence()) return audio.finish();
            const float endProbability = result.at(2).GetTensorData<float>()[1];
            if (frame >= checkEnd && endProbability > .25f) checkEnd = frame + 3;
            const auto tokens = result[1].GetTensorData<int32_t>();
            for (int i = 0; i < 16; ++i) {
                if (tokens[i] < 0 || tokens[i] >= 1024) throw std::runtime_error("Código de áudio inválido");
                seen[i * 1024 + tokens[i]] = 1;
                row[i + 1] = tokens[i];
            }
            audio.append(tokens);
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
        dir(root), prefill(env, dir + "/prefill.onnx"), step(env, dir + "/decode_step.onnx", true),
        sample(env, dir + "/local_fixed_sampled_frame.onnx", true),
        decoder(env, dir + "/stream.onnx", true) {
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
        return generate(text, preset ? prompts[2 + preset] : cloned);
    }
};
} // namespace moss
