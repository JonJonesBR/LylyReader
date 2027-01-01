#include "zonos_motor.h"

#include "zonos_acabamento.h"
#include "zonos_pesos.h"

#include "zonos3-laci.h"
#include "zonos3-sampler.h"
#include "zonos3-short-text.h"
#include "zonos3-text.h"
#include "zonos3.h"

#include <algorithm>
#include <cctype>
#include <chrono>
#include <cstring>
#include <optional>
#include <stdexcept>
#include <unordered_map>

namespace zonos {
namespace {

[[noreturn]] void falhar(const std::string & motivo) { throw std::runtime_error("ZONOS3: " + motivo); }

double agora() { return std::chrono::duration<double>(std::chrono::steady_clock::now().time_since_epoch()).count(); }

// Cabeças de alinhamento e ritmo de cada idioma: assets/laci_heads/zonos3_mini_heads{,_pt,_es}.json do projeto original.
struct Idioma {
    const char * codigo, * complemento;  // complemento: frase de apoio dos textos curtos (short_text.json)
    double quadros_por_token;
    std::vector<std::pair<zonos3_laci::Head, int>> cabecas;  // cabeça e meia-largura da máscara
};

const Idioma & idioma(const std::string & codigo) {
    static const Idioma lista[] = {
        {"pt", "pt_br", 3.339080459770115, {{{7, 14}, 7}, {{7, 11}, 8}, {{7, 4}, 4}, {{3, 6}, 8}}},
        {"en", "en_us", 3.4875, {{{7, 14}, 6}, {{7, 4}, 4}, {{7, 11}, 8}, {{7, 12}, 8}}},
        {"es", "es", 2.9601284958427816, {{{7, 14}, 7}, {{7, 11}, 8}, {{7, 4}, 4}, {{3, 6}, 7}}},
    };
    for (const Idioma & i : lista)
        if (codigo == i.codigo) return i;
    falhar("idioma sem suporte: " + codigo);
}

zonos3_laci::LaciHeads cabecas(const Idioma & i) {
    zonos3_laci::LaciHeads h;
    for (const auto & [cabeca, raio] : i.cabecas) h.heads.push_back(cabeca);
    h.radius = i.cabecas;
    h.frames_per_token = i.quadros_por_token;
    return h;
}

// Pedidos feitos ao modelo em toda fala: volume (LUFS) e agudos (Hz). Sem eles, o volume muda até 14 dB de uma fala para
// outra e o som perde tudo acima de 8 kHz.
constexpr std::pair<const char *, double> PEDIDOS[] = {{"loudness", -19.8}, {"fmax", 20000}};

bool letra_ou_numero(char32_t c) { return c < 0x80 ? isalnum((int) c) != 0 : c >= 0xC0 && c < 0x2000; }

// O texto sem os caracteres de uso privado, que o modelo reserva para marcações, e com espaços simples. Vazio se não há o
// que falar.
std::string limpar(const std::string & texto) {
    std::u32string s;
    bool fala = false;
    for (char32_t c : utf8_to_u32(texto)) {
        if (c >= 0xE000 && c <= 0xF8FF) continue;
        fala = fala || letra_ou_numero(c);
        if (!is_py_space(c)) s.push_back(c);
        else if (!s.empty() && s.back() != ' ') s.push_back(' ');
    }
    if (!s.empty() && s.back() == ' ') s.pop_back();
    return fala ? utf8_from_u32(s) : std::string();
}

// Libera os grafos e caches de uma fala, também quando ela falha no meio.
struct Contexto {
    zonos3_batch_ctx c;
    ~Contexto() { zonos3_batch_free(c); }
};

}  // namespace

struct Motor::Interno {
    PesosMapeados pesos;
    zonos3_model modelo;
    Decodificador decodificador;
    ggml_threadpool_t grupo = nullptr;
    Linhas linhas_linguagem, linhas_audio;
    std::unordered_map<int32_t, int> bytes_do_token;

    Interno(const std::string & linguagem, const std::string & audio, int maximo)
        : pesos(linguagem), decodificador(audio), linhas_linguagem(maximo, 12), linhas_audio(maximo, 64) {
        zonos3_model_load(modelo, pesos);
        ggml_threadpool_params p = ggml_threadpool_params_default(std::max(1, maximo));
        grupo = ggml_threadpool_new(&p);
        if (!grupo) falhar("memória insuficiente");
        ggml_backend_cpu_set_threadpool(modelo.backend, grupo);
        decodificador.usar(grupo);
        for (const auto & [simbolo, id] : modelo.tok.vocab)
            bytes_do_token[id + modelo.tok.offset] = (int) utf8_length(simbolo);  // um caractere por byte
        for (const auto & [conteudo, id] : modelo.tok.added) bytes_do_token[id + modelo.tok.offset] = (int) conteudo.size();
    }

    ~Interno() {
        decodificador.usar(nullptr);
        zonos3_model_free(modelo);
        if (grupo) ggml_threadpool_free(grupo);
    }

    std::vector<int32_t> tokens(const std::string & texto) const {
        std::vector<int32_t> ids;
        std::string erro;
        if (!zonos3_text_ids(modelo.tok, texto, ids, erro)) falhar(erro);
        return ids;
    }

    // Sozinho, um texto curto costuma sair com sobras de som no fim. Ele é dito com uma frase de apoio em seguida, e a sessão
    // corta o áudio no silêncio entre os dois. Devolve o índice do primeiro token da frase de apoio, ou nada se o texto é
    // mais longo que ela.
    std::optional<int> completar_texto_curto(std::string & texto, const Idioma & id) const {
        const std::string & apoio = zonos3_short::registry().fillers.at(id.complemento);
        if (tokens(texto).size() > tokens(apoio).size()) return std::nullopt;
        const bool letra = letra_ou_numero(utf8_to_u32(texto).back());
        const size_t fim = texto.size() + letra;  // sem pontuação, as duas frases sairiam emendadas
        const std::string junto = texto + (letra ? "." : "") + apoio;
        const auto ids = tokens(junto);
        size_t posicao = 0;
        for (size_t i = 1; i + 1 < ids.size(); ++i) {
            if (posicao >= fim) {
                texto = junto;
                return (int) i;
            }
            const auto b = bytes_do_token.find(ids[i]);
            posicao += b == bytes_do_token.end() ? 0 : (size_t) b->second;
        }
        return std::nullopt;
    }

    std::vector<float> falar(std::string texto, const Idioma & id, const std::vector<float> & voz, uint32_t semente, Relatorio & rel);
};

std::vector<float> Motor::Interno::falar(std::string texto, const Idioma & id, const std::vector<float> & voz, uint32_t semente,
                                         Relatorio & rel) {
    const auto & hp = modelo.hp;
    if (voz.size() != hp.speaker_dim) falhar("voz inválida");
    const double inicio = agora();
    texto = limpar(texto);
    if (texto.empty()) return std::vector<float>(TAXA / 5);
    const std::optional<int> curto = completar_texto_curto(texto, id);

    zonos3_prompt_options opcoes;
    opcoes.speaker_embedding = voz.data();
    opcoes.condition_buckets.assign(hp.cond_bucket_counts.begin(), hp.cond_bucket_counts.end());  // livres
    for (const auto & [nome, valor] : PEDIDOS) {
        const int i = zonos3_condition_index(modelo, nome);
        if (i >= 0) opcoes.condition_buckets[i] = zonos3_condition_bucket(modelo, i, valor);
    }
    zonos3_prompt prompt;
    std::string erro;
    if (!zonos3_build_prompt(modelo, texto, opcoes, prompt, &erro)) falhar(erro);
    const int codigos = (int) hp.n_codebooks, largura = codigos + 1, silencio = prompt.prefill_frames;
    zonos3_align_probe sonda;
    if (!zonos3_locate_text_span(modelo, prompt.ids.data(), prompt.n_rows, sonda.text_start, sonda.text_len))
        falhar("texto sem conteúdo");
    for (const auto & [cabeca, raio] : id.cabecas) sonda.heads.push_back({cabeca.layer, cabeca.head});
    // O dobro do esperado: a guarda encerra bem antes uma fala que se perde.
    const int maximo = std::max(90, (int) (2 * id.quadros_por_token * sonda.text_len) + 75);

    Contexto contexto;
    zonos3_batch_features extras;
    extras.probe_max_text = sonda.text_len;
    if (!zonos3_batch_init(contexto.c, modelo, 1, prompt.n_rows + maximo, {}, extras)) falhar("memória insuficiente");

    zonos3_laci::SessionParams p;
    p.heads = cabecas(id);
    for (int l = prompt.n_rows - silencio; l < prompt.n_rows; ++l)
        p.prefill_rows.emplace_back(prompt.ids.begin() + (size_t) l * largura, prompt.ids.begin() + (size_t) (l + 1) * largura);
    p.seed = (int64_t) semente;
    p.max_tokens = maximo;
    p.n_codebooks = codigos;
    p.hold = true;
    p.condition_values = std::vector<int>(prompt.cond.buckets.begin(), prompt.cond.buckets.end());
    p.short_text = curto;
    zonos3_laci::LaciSession sessao(std::move(p));
    zonos3_laci::ProbeControl controle;
    controle.text_len = sonda.text_len;

    zonos3_sampling sorteio;
    std::optional<zonos3_sampler> sorteador;
    zonos3_slot fala;
    int limite = maximo;
    std::vector<float> logits((size_t) hp.audio_vocab * codigos);
    const auto janelas = [&](const std::optional<zonos3_laci::Windows> & mascara) {
        fala.probe.windows.clear();
        if (mascara)
            for (const auto & j : *mascara) fala.probe.windows.push_back({j.head.layer, j.head.head, j.lo, j.hi});
    };
    // (Re)começa do prompt mais as linhas já aceitas: `linhas` inclui o silêncio inicial, que abre o áudio.
    const auto comecar = [&](int linhas, uint32_t nova_semente, const zonos3_conditioning & condicao) {
        const int base = prompt.n_rows - silencio;
        const auto & aceitas = sessao.stream();
        std::vector<float> entrada((size_t) (base + linhas) * largura);
        std::copy_n(prompt.ids.begin(), (size_t) base * largura, entrada.begin());
        for (int l = 0; l < linhas; ++l) std::copy_n(aceitas[l].begin(), largura, entrada.begin() + (size_t) (base + l) * largura);
        fala = zonos3_slot();
        fala.index = 0;
        fala.active = true;
        fala.n_past = base + linhas;
        fala.prefill = linhas;
        fala.probe = sonda;
        janelas(sessao.probe_mask());
        controle.mask.reset();
        controle.stop = false;
        sorteio.seed = nova_semente;
        sorteador.emplace(sorteio, hp);
        for (int l = silencio; l < linhas; ++l) sorteador->accept(std::vector<int>(aceitas[l].begin(), aceitas[l].begin() + codigos));
        sorteador->generated = 0;
        ggml_backend_cpu_set_n_threads(modelo.backend, linhas_linguagem.atual());
        if (!zonos3_batch_slot_prefill(contexto.c, 0, entrada.data(), fala.n_past, condicao, logits.data())) falhar("falha ao ler o texto");
    };

    comecar(silencio, semente, prompt.cond);
    for (bool lido = false;;) {
        if (lido) {
            sessao.on_step(controle, fala.step, fala.readout.argmax, fala.readout.centroid);
            janelas(controle.mask);
        }
        std::vector<int32_t> sorteados;
        sorteador->stop_bias = (float) sessao.stop_boost();
        zonos3_slot_sample(modelo, fala, *sorteador, logits.data(), sorteados, limite, {});
        std::optional<int> fim;
        if (fala.eos_frame >= 0) fim = std::max(0, fala.eos_frame - sessao.attempt_start());
        sessao.append(fala.next_ids, fim);
        if (!controle.stop && !fala.done) {
            ggml_backend_cpu_set_n_threads(modelo.backend, linhas_linguagem.atual());
            const double antes = agora();
            if (!zonos3_batch_step(contexto.c, {&fala})) falhar("falha ao gerar o áudio");
            linhas_linguagem.registrar(1, agora() - antes);
            memcpy(logits.data(), zonos3_batch_slot_logits(contexto.c, 0), logits.size() * sizeof(float));
            lido = true;
            continue;
        }
        const auto volta = sessao.finish_attempt();
        if (!volta) break;
        zonos3_conditioning condicao = prompt.cond;
        if (volta->condition_values) condicao.buckets.assign(volta->condition_values->begin(), volta->condition_values->end());
        limite = volta->max_tokens;
        comecar(volta->n_rows, (uint32_t) volta->seed.value_or(semente), condicao);
        lido = false;
    }

    const auto & linhas = sessao.stream();
    const auto registro = sessao.record();
    int quadros = (int) linhas.size() - (codigos - 1);
    if (registro.final_eos_row) quadros = std::min(quadros, *registro.final_eos_row);
    rel.tokens = sonda.text_len;
    rel.gerados = registro.generated_total;
    rel.refeitos = registro.attempts;
    rel.fim = registro.end;
    rel.quadros = quadros - silencio;
    rel.segundos_linguagem = agora() - inicio;
    if (rel.quadros <= 0) falhar("nenhum áudio foi gerado");

    std::vector<int32_t> codigos_do_audio;
    codigos_do_audio.reserve(linhas.size() * codigos);
    for (const auto & l : linhas) codigos_do_audio.insert(codigos_do_audio.end(), l.begin(), l.begin() + codigos);
    const double meio = agora();
    std::vector<float> audio = decodificador.decodificar(codigos_do_audio, quadros, linhas_audio);
    audio.erase(audio.begin(), audio.begin() + (size_t) silencio * Decodificador::AMOSTRAS);
    const float ganho = decodificador.ganho();
    for (float & a : audio) a *= ganho;
    acabar(audio, TAXA);
    zonos3_soft_limit(audio.data(), audio.size());
    rel.segundos_audio = agora() - meio;
    return audio;
}

Motor::Motor(const std::string & linguagem, const std::string & decodificador, int linhas)
    : m_(std::make_unique<Interno>(linguagem, decodificador, linhas)) {}
Motor::~Motor() = default;

std::vector<float> Motor::falar(const std::string & texto, const std::string & codigo, const std::vector<float> & voz,
                                uint32_t semente, Relatorio * relatorio) {
    Relatorio r;
    auto audio = m_->falar(texto, idioma(codigo), voz, semente, r);
    if (relatorio) *relatorio = r;
    return audio;
}

}  // namespace zonos
