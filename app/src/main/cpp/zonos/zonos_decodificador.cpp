#include "zonos_decodificador.h"

#include "zonos_pesos.h"

#include "ggml-alloc.h"

#define POCKETFFT_NO_MULTITHREADING
#include "pocketfft_hdronly.hpp"

#include <algorithm>
#include <array>
#include <chrono>
#include <cmath>
#include <cstring>
#include <map>
#include <stdexcept>

namespace zonos {
namespace {

constexpr int BLOCO = 64;            // quadros por grafo: o maior bloco que o projeto original usa na CPU
constexpr int COLUNAS_POR_QUADRO = 16;  // colunas do espectro por quadro (240 Hz)
constexpr size_t NOS = 4096;         // folga: o grafo tem perto de 1.200 nós

[[noreturn]] void falhar(const std::string & motivo) { throw std::runtime_error("ZONOS3: decodificador: " + motivo); }

// Exponencial, seno e cosseno em contas sem desvio (polinômios da Cephes), para o compilador vetorizar os laços: a libm
// seria chamada valor a valor.
inline float exponencial(float x) {
    x = std::min(std::max(x, -87.0f), 88.0f);
    const float n = rintf(x * 1.44269504088896341f);
    const float r = (x - n * 0.693359375f) + n * 2.12194440e-4f;
    float p = 1.9875691500e-4f;
    p = p * r + 1.3981999507e-3f;
    p = p * r + 8.3334519073e-3f;
    p = p * r + 4.1665795894e-2f;
    p = p * r + 1.6666665459e-1f;
    p = p * r + 5.0000001201e-1f;
    p = p * r * r + r + 1.0f;
    const int32_t bits = ((int32_t) n + 127) << 23;
    float potencia;
    memcpy(&potencia, &bits, sizeof potencia);
    return p * potencia;
}

inline void seno_cosseno(float v, float & seno, float & cosseno) {
    const float quarto = rintf(v * 0.63661977236758134f);
    const int32_t q = (int32_t) quarto;
    float r = v - quarto * 1.5703125f;
    r -= quarto * 4.837512969970703125e-4f;
    r -= quarto * 7.54978995489188216e-8f;
    const float r2 = r * r;
    const float s = r + r * r2 * ((-1.9515295891e-4f * r2 + 8.3321608736e-3f) * r2 - 1.6666654611e-1f);
    const float c = 1.0f - 0.5f * r2 +
                    r2 * r2 * ((2.443315711809948e-5f * r2 - 1.388731625493765e-3f) * r2 + 4.166664568298827e-2f);
    const float a = q & 1 ? c : s, b = q & 1 ? s : c;
    seno = q & 2 ? -a : a;
    cosseno = (q + 1) & 2 ? -b : b;
}

// GELU exata, x/2 (1 + erf(x/raiz de 2)), com a erf de Abramowitz-Stegun 7.1.26 (erro menor que 1,5e-7).
void gelu_op(ggml_tensor * dst, const ggml_tensor * x, int ith, int nth, void *) {
    const int64_t colunas = x->ne[0], linhas = ggml_nrows(x);
    for (int64_t l = linhas * ith / nth, fim = linhas * (ith + 1) / nth; l < fim; ++l) {
        const float * __restrict de = (const float *) x->data + l * colunas;
        float * __restrict para = (float *) dst->data + l * colunas;
        for (int64_t i = 0; i < colunas; ++i) {
            const float z = de[i] * 0.70710678118654752f, a = fabsf(z), u = 1.0f / (1.0f + 0.3275911f * a);
            const float p = ((((1.061405429f * u - 1.453152027f) * u + 1.421413741f) * u - 0.284496736f) * u + 0.254829592f) * u;
            const float erf = copysignf(1.0f - p * exponencial(-z * z), z);
            para[i] = 0.5f * de[i] * (1.0f + erf);
        }
    }
}

struct Estagio { int entrada, saida, largura, cabecas, camadas, contexto, emenda; };

struct EntradasDoEstagio { ggml_tensor * posicao, * lugar, * mascara; int colunas_por_quadro, colunas, contexto, capacidade; };

struct Grafo {
    int quadros = 0;
    Ggml ctx;
    ggml_cgraph * grafo = nullptr;
    std::vector<ggml_tensor *> codigos, historico_entra, historico_sai;
    std::vector<EntradasDoEstagio> estagios;
    std::array<ggml_tensor *, 2> espectro{};  // [n_fft + 2, 16 * quadros]: log da magnitude e fase
};

// Estado de uma fala, de um bloco para o outro.
struct Fala {
    Ggml ctx;
    Buffer memoria;
    std::vector<ggml_tensor *> chaves, valores;    // por camada de atenção: [dimensão, capacidade, cabeças], em anel
    std::vector<int> capacidade;                   // por estágio
    std::vector<std::vector<float>> historico;     // entradas passadas das convoluções
    std::array<std::vector<float>, 2> soma, peso;  // sobreposição das janelas da iSTFT, por ramo
    ggml_gallocr_t alocador = nullptr;
    ~Fala() {
        if (alocador) ggml_gallocr_free(alocador);
    }
};

}  // namespace

struct Decodificador::Interno {
    PesosMapeados pesos;
    std::unique_ptr<ggml_backend, void (*)(ggml_backend *)> backend{nullptr, ggml_backend_free};
    std::map<std::string, ggml_tensor *> t;
    Ggml ctx_dw;
    Buffer memoria_dw;
    std::vector<Estagio> estagios;
    int profundidade_semantica = 0, profundidade_final = 0, salto = 0, fir = 0, tabela = 0;
    int bloco_entra = 0, bloco_sai = 0, meia_largura = 0;  // reamostragem 736 -> 735
    float eps_norm = 0, eps_convnext = 0, magnitude_maxima = 0, folga_db = 0;
    std::array<int, 2> n_fft{};
    std::array<std::shared_ptr<const pocketfft::detail::pocketfft_r<float>>, 2> irfft;
    std::array<const float *, 2> janela{};
    const float * misturador = nullptr;  // [2][fir]
    const float * filtro = nullptr;      // [bloco_sai][2 * meia_largura + bloco_entra]
    std::vector<std::pair<int, int>> util;  // trecho sem zeros de cada linha do filtro

    explicit Interno(const std::string & caminho) : pesos(caminho) {
        ler_parametros();
        ggml_context * ctx = pesos.tensores();
        for (ggml_tensor * x = ggml_get_first_tensor(ctx); x; x = ggml_get_next_tensor(ctx, x)) t.emplace(ggml_get_name(x), x);
        backend.reset(ggml_backend_dev_init(ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_CPU), nullptr));
        if (!backend) falhar("sem CPU compatível");
        transpor_convolucoes();
        for (int i = 0; i < 2; ++i) {
            janela[i] = floats("head.window." + std::to_string(i), n_fft[i]);
            irfft[i] = std::make_shared<const pocketfft::detail::pocketfft_r<float>>((size_t) n_fft[i]);
        }
        misturador = floats("head.mixer.weight", 2 * (int64_t) fir);
        const int largura = 2 * meia_largura + bloco_entra;
        filtro = floats("resample.kernel", (int64_t) bloco_sai * largura);
        for (int i = 0; i < bloco_sai; ++i) {
            const float * f = filtro + (size_t) i * largura;
            int a = 0, b = largura;
            while (a < b && f[a] == 0.0f) ++a;
            while (b > a && f[b - 1] == 0.0f) --b;
            util.emplace_back(a, b);
        }
    }

    ggml_tensor * tensor(const std::string & nome) const {
        const auto it = t.find(nome);
        if (it == t.end()) falhar("falta " + nome);
        return it->second;
    }

    const float * floats(const std::string & nome, int64_t n) const {
        const ggml_tensor * x = tensor(nome);
        if (x->type != GGML_TYPE_F32 || ggml_nelements(x) != n) falhar("formato de " + nome);
        return (const float *) x->data;
    }

    void ler_parametros() {
        const gguf_context * g = pesos.gguf();
        auto chave = [&](const char * nome, gguf_type tipo) {
            const int64_t id = gguf_find_key(g, (std::string("mossdual_istft.") + nome).c_str());
            if (id < 0 || gguf_get_kv_type(g, id) != tipo) falhar(std::string("falta ") + nome);
            return id;
        };
        auto inteiro = [&](const char * nome) { return (int) gguf_get_val_u32(g, chave(nome, GGUF_TYPE_UINT32)); };
        auto real = [&](const char * nome) { return gguf_get_val_f32(g, chave(nome, GGUF_TYPE_FLOAT32)); };
        auto lista = [&](const char * nome, size_t n) {
            const int64_t id = chave(nome, GGUF_TYPE_ARRAY);
            if (gguf_get_arr_type(g, id) != GGUF_TYPE_INT32 || gguf_get_arr_n(g, id) != n) falhar(std::string("formato de ") + nome);
            const auto * p = (const int32_t *) gguf_get_arr_data(g, id);
            return std::vector<int>(p, p + n);
        };
        profundidade_semantica = inteiro("sem_head.depth");
        profundidade_final = inteiro("head.depth");
        salto = inteiro("head.hop");
        fir = inteiro("head.fir_kernel");
        tabela = inteiro("codebook_size");
        bloco_entra = inteiro("resample.orig");
        bloco_sai = inteiro("resample.new");
        meia_largura = inteiro("resample.width");
        eps_norm = real("ln_eps");
        eps_convnext = real("convnext_eps");
        magnitude_maxima = real("head.max_log_magnitude");
        folga_db = real("headroom_db");
        const auto fft = lista("head.n_fft", 2);
        n_fft = {fft[0], fft[1]};
        const auto entrada = lista("stage.in_dim", 5), saida = lista("stage.out_dim", 5), largura = lista("stage.d_model", 5),
                   cabecas = lista("stage.n_head", 5), camadas = lista("stage.n_layer", 5),
                   contexto = lista("stage.context", 5), emenda = lista("stage.patch", 5);
        int colunas = 1;
        for (int s = 0; s < 5; ++s) {
            estagios.push_back({entrada[s], saida[s], largura[s], cabecas[s], camadas[s], contexto[s], emenda[s]});
            colunas *= emenda[s];
        }
        if (inteiro("n_codebooks") != CODIGOS || inteiro("hop") != AMOSTRAS || colunas != COLUNAS_POR_QUADRO ||
            (int64_t) COLUNAS_POR_QUADRO * salto * bloco_sai != (int64_t) AMOSTRAS * bloco_entra || n_fft[0] % salto ||
            n_fft[1] % salto || fir % 2 == 0)
            falhar("dimensões inesperadas");
    }

    // As convoluções por canal chegam como [K, C]; o grafo as lê por passo de tempo, [C, K].
    void transpor_convolucoes() {
        std::vector<std::pair<std::string, ggml_tensor *>> dw;
        for (const auto & [nome, x] : t)
            if (nome.size() > 10 && nome.compare(nome.size() - 10, 10, ".dw.weight") == 0) dw.emplace_back(nome, x);
        ctx_dw.reset(ggml_init({(dw.size() + 1) * ggml_tensor_overhead(), nullptr, true}));
        std::vector<ggml_tensor *> novos;
        for (const auto & [nome, x] : dw) novos.push_back(ggml_new_tensor_2d(ctx_dw.get(), GGML_TYPE_F32, x->ne[1], x->ne[0]));
        memoria_dw.reset(ggml_backend_alloc_ctx_tensors(ctx_dw.get(), backend.get()));
        if (!memoria_dw) falhar("memória insuficiente");
        for (size_t i = 0; i < dw.size(); ++i) {
            const int64_t K = dw[i].second->ne[0], C = dw[i].second->ne[1];
            const float * de = floats(dw[i].first, K * C);
            float * para = (float *) novos[i]->data;
            for (int64_t c = 0; c < C; ++c)
                for (int64_t k = 0; k < K; ++k) para[c + C * k] = de[k + K * c];
            t[dw[i].first] = novos[i];
        }
    }

    std::unique_ptr<Fala> comecar(int quadros) const;
    std::unique_ptr<Grafo> montar(Fala & fala, int quadros) const;
    void alimentar(const Fala & fala, Grafo & g, const std::vector<int32_t> & codigos, int primeiro) const;
    void somar_espectro(Fala & fala, const Grafo & g, int primeiro) const;
    std::vector<float> concluir(Fala & fala, int quadros) const;
};

namespace {

// Construção do grafo de um bloco; as ativações são [canais, tempo].
struct Montagem {
    const Decodificador::Interno & m;
    Grafo & g;
    ggml_context * ctx;
    int colunas_por_quadro = 1;

    ggml_tensor * peso(const std::string & nome) const { return m.tensor(nome); }

    ggml_tensor * normalizar(ggml_tensor * x, const std::string & p, float eps) const {
        return ggml_add(ctx, ggml_mul(ctx, ggml_norm(ctx, x, eps), peso(p + ".weight")), peso(p + ".bias"));
    }

    ggml_tensor * gelu(ggml_tensor * x) const { return ggml_map_custom1(ctx, x, gelu_op, GGML_N_TASKS_MAX, nullptr); }

    ggml_tensor * linear(ggml_tensor * x, const std::string & p) const {
        return ggml_add(ctx, ggml_mul_mat(ctx, peso(p + ".weight"), x), peso(p + ".bias"));
    }

    // Põe na frente as `R` colunas que sobraram do bloco anterior e separa as deste para o próximo.
    ggml_tensor * com_historico(ggml_tensor * x, int64_t R) {
        ggml_tensor * antes = ggml_new_tensor_2d(ctx, GGML_TYPE_F32, x->ne[0], R);
        ggml_set_input(antes);
        ggml_tensor * tudo = ggml_concat(ctx, antes, x, 1);
        ggml_tensor * depois = ggml_cont(ctx, ggml_view_2d(ctx, tudo, x->ne[0], R, tudo->nb[1], (size_t) x->ne[1] * tudo->nb[1]));
        ggml_set_output(depois);
        g.historico_entra.push_back(antes);
        g.historico_sai.push_back(depois);
        return tudo;
    }

    ggml_tensor * convnext(ggml_tensor * x, const std::string & p) {
        ggml_tensor * dw = peso(p + ".dw.weight");
        const int64_t C = x->ne[0], T = x->ne[1], K = dw->ne[1];
        ggml_tensor * tudo = com_historico(x, K - 1);
        ggml_tensor * h = nullptr;
        for (int64_t k = 0; k < K; ++k) {
            ggml_tensor * parte = ggml_mul(ctx, ggml_view_2d(ctx, tudo, C, T, tudo->nb[1], (size_t) k * tudo->nb[1]),
                                           ggml_view_1d(ctx, dw, C, (size_t) k * C * sizeof(float)));
            h = h ? ggml_add(ctx, h, parte) : parte;
        }
        h = normalizar(ggml_add(ctx, h, peso(p + ".dw.bias")), p + ".norm", m.eps_convnext);
        return ggml_add(ctx, x, linear(gelu(linear(h, p + ".pw1")), p + ".pw2"));
    }

    // Atenção causal de janela fixa sobre chaves e valores guardados em anel, seguida da camada densa.
    ggml_tensor * transformer(ggml_tensor * x, const std::string & p, const Estagio & e, const EntradasDoEstagio & entradas,
                              ggml_tensor * chaves, ggml_tensor * valores) {
        const int d = e.largura, cabecas = e.cabecas, por_cabeca = d / cabecas;
        const int64_t T = x->ne[1];
        ggml_tensor * qkv = ggml_mul_mat(ctx, peso(p + ".qkv.weight"), normalizar(x, p + ".norm1", m.eps_norm));
        auto parte = [&](int s) {
            return ggml_cont(ctx, ggml_view_3d(ctx, qkv, por_cabeca, cabecas, T, (size_t) por_cabeca * sizeof(float), qkv->nb[1],
                                               (size_t) s * d * sizeof(float)));
        };
        auto girar = [&](ggml_tensor * z) {
            return ggml_rope_ext(ctx, z, entradas.posicao, nullptr, por_cabeca, GGML_ROPE_TYPE_NORMAL, 0, 10000.0f, 1.0f, 0.0f,
                                 1.0f, 0.0f, 0.0f);
        };
        auto por_tempo = [&](ggml_tensor * z) { return ggml_cont(ctx, ggml_permute(ctx, z, 0, 2, 1, 3)); };
        ggml_tensor * q = girar(parte(0));
        // As vistas devolvidas por set_rows representam o anel já escrito: a atenção depende da escrita.
        ggml_tensor * k = ggml_set_rows(ctx, chaves, por_tempo(girar(parte(1))), entradas.lugar);
        ggml_tensor * v = ggml_set_rows(ctx, valores, por_tempo(parte(2)), entradas.lugar);
        ggml_tensor * o = ggml_flash_attn_ext(ctx, por_tempo(q), k, v, entradas.mascara, 1.0f / sqrtf((float) por_cabeca), 0.0f, 0.0f);
        o = ggml_mul_mat(ctx, peso(p + ".wo.weight"), ggml_reshape_2d(ctx, o, d, T));
        x = ggml_add(ctx, x, ggml_mul(ctx, o, peso(p + ".attn_scale")));
        ggml_tensor * h = ggml_mul_mat(ctx, peso(p + ".ffn1.weight"), normalizar(x, p + ".norm2", m.eps_norm));
        h = ggml_mul_mat(ctx, peso(p + ".ffn2.weight"), gelu(h));
        return ggml_add(ctx, x, ggml_mul(ctx, h, peso(p + ".ffn_scale")));
    }

    // Cada coluna vira `n`: saída[c, t * n + j] = entrada[c * n + j, t].
    ggml_tensor * abrir_no_tempo(ggml_tensor * x, int n) {
        const int64_t C = x->ne[0], T = x->ne[1];
        colunas_por_quadro *= n;
        ggml_tensor * y = ggml_cont(ctx, ggml_permute(ctx, ggml_reshape_3d(ctx, x, n, C / n, T), 1, 0, 2, 3));
        return ggml_reshape_2d(ctx, y, C / n, n * T);
    }
};

}  // namespace

std::unique_ptr<Fala> Decodificador::Interno::comecar(int quadros) const {
    auto fala = std::make_unique<Fala>();
    size_t camadas = 0;
    for (const Estagio & e : estagios) camadas += e.camadas;
    fala->ctx.reset(ggml_init({(2 * camadas + 1) * ggml_tensor_overhead(), nullptr, true}));
    int colunas = std::min(BLOCO, quadros);
    for (const Estagio & e : estagios) {
        const int capacidade = e.contexto - 1 + colunas;
        fala->capacidade.push_back(capacidade);
        for (int l = 0; l < e.camadas; ++l)
            for (auto * lista : {&fala->chaves, &fala->valores})
                lista->push_back(ggml_new_tensor_3d(fala->ctx.get(), GGML_TYPE_F32, e.largura / e.cabecas, capacidade, e.cabecas));
        colunas *= e.emenda;
    }
    fala->memoria.reset(ggml_backend_alloc_ctx_tensors(fala->ctx.get(), backend.get()));
    fala->alocador = ggml_gallocr_new(ggml_backend_get_default_buffer_type(backend.get()));
    if (!fala->memoria || !fala->alocador) falhar("memória insuficiente");
    ggml_backend_buffer_clear(fala->memoria.get(), 0);  // lugares ainda vazios também são lidos, e depois mascarados
    for (int i = 0; i < 2; ++i) {
        const size_t n = (size_t) quadros * COLUNAS_POR_QUADRO * salto + n_fft[i];
        fala->soma[i].assign(n, 0.0f);
        fala->peso[i].assign(n, 0.0f);
    }
    return fala;
}

std::unique_ptr<Grafo> Decodificador::Interno::montar(Fala & fala, int quadros) const {
    auto g = std::make_unique<Grafo>();
    g->quadros = quadros;
    g->ctx.reset(ggml_init({NOS * ggml_tensor_overhead() + ggml_graph_overhead_custom(NOS, false), nullptr, true}));
    ggml_context * ctx = g->ctx.get();
    if (!ctx) falhar("memória insuficiente");
    g->grafo = ggml_new_graph_custom(ctx, NOS, false);
    Montagem b{*this, *g, ctx};
    auto entrada = [&](ggml_tensor * x) {
        ggml_set_input(x);
        return x;
    };
    for (int c = 0; c < CODIGOS; ++c) g->codigos.push_back(entrada(ggml_new_tensor_1d(ctx, GGML_TYPE_I32, quadros)));

    ggml_tensor * x = ggml_add(ctx, ggml_get_rows(ctx, tensor("sem.table"), g->codigos[0]), tensor("sem.bias"));
    for (int i = 0; i < profundidade_semantica; ++i) x = b.convnext(x, "sem_head." + std::to_string(i));
    x = b.linear(x, "sem_head.out");
    for (int c = 1; c < CODIGOS; ++c)
        x = ggml_add(ctx, x, ggml_get_rows(ctx, tensor("res." + std::to_string(c - 1) + ".table"), g->codigos[c]));
    x = ggml_add(ctx, x, tensor("res.bias"));

    size_t camada = 0;
    for (size_t s = 0; s < estagios.size(); ++s) {
        const Estagio & e = estagios[s];
        const std::string p = "stage." + std::to_string(s);
        x = ggml_mul_mat(ctx, tensor(p + ".in.weight"), x);
        const int T = (int) x->ne[1], capacidade = fala.capacidade[s];
        g->estagios.push_back({entrada(ggml_new_tensor_1d(ctx, GGML_TYPE_I32, T)), entrada(ggml_new_tensor_1d(ctx, GGML_TYPE_I32, T)),
                               entrada(ggml_new_tensor_2d(ctx, GGML_TYPE_F16, capacidade, T)), b.colunas_por_quadro, T, e.contexto,
                               capacidade});
        for (int l = 0; l < e.camadas; ++l, ++camada)
            x = b.transformer(x, p + ".l" + std::to_string(l), e, g->estagios.back(), fala.chaves[camada], fala.valores[camada]);
        if (e.saida > 0) x = ggml_mul_mat(ctx, tensor(p + ".out.weight"), x);
        if (e.emenda > 1) x = b.abrir_no_tempo(x, e.emenda);
    }
    for (int i = 0; i < profundidade_final; ++i) x = b.convnext(x, "head." + std::to_string(i));
    x = b.normalizar(x, "head.norm", eps_convnext);
    for (int i = 0; i < 2; ++i) {
        g->espectro[i] = b.linear(x, "head.out." + std::to_string(i));
        ggml_set_output(g->espectro[i]);
        ggml_build_forward_expand(g->grafo, g->espectro[i]);
    }
    for (ggml_tensor * h : g->historico_sai) ggml_build_forward_expand(g->grafo, h);
    if (!ggml_gallocr_alloc_graph(fala.alocador, g->grafo)) falhar("memória insuficiente");
    return g;
}

void Decodificador::Interno::alimentar(const Fala & fala, Grafo & g, const std::vector<int32_t> & codigos, int primeiro) const {
    for (int c = 0; c < CODIGOS; ++c) {
        auto * para = (int32_t *) g.codigos[c]->data;
        for (int q = 0; q < g.quadros; ++q)
            para[q] = std::clamp(codigos[(size_t) (primeiro + q + c) * CODIGOS + c], 0, tabela - 1);
    }
    const ggml_fp16_t livre = ggml_fp32_to_fp16(0.0f), oculto = ggml_fp32_to_fp16(-INFINITY);
    for (const EntradasDoEstagio & e : g.estagios) {
        const int64_t p0 = (int64_t) primeiro * e.colunas_por_quadro, ultimo = p0 + e.colunas - 1, cap = e.capacidade;
        for (int i = 0; i < e.colunas; ++i) {
            ((int32_t *) e.posicao->data)[i] = (int32_t) (p0 + i);
            ((int32_t *) e.lugar->data)[i] = (int32_t) ((p0 + i) % cap);
        }
        // O lugar j do anel guarda a posição mais recente escrita nele; cada consulta vê as `contexto` últimas.
        auto * mascara = (ggml_fp16_t *) e.mascara->data;
        for (int64_t j = 0; j < cap; ++j) {
            const int64_t k = ultimo - (((ultimo - j) % cap) + cap) % cap;
            for (int i = 0; i < e.colunas; ++i) {
                const int64_t distancia = p0 + i - k;
                mascara[(size_t) i * cap + j] = k >= 0 && distancia >= 0 && distancia < e.contexto ? livre : oculto;
            }
        }
    }
    for (size_t i = 0; i < g.historico_entra.size(); ++i) {
        ggml_tensor * h = g.historico_entra[i];
        if (fala.historico.empty()) memset(h->data, 0, ggml_nbytes(h));
        else memcpy(h->data, fala.historico[i].data(), ggml_nbytes(h));
    }
}

// iSTFT de cada coluna do espectro, somada com a janela nos dois ramos (736 e 2208 pontos).
void Decodificador::Interno::somar_espectro(Fala & fala, const Grafo & g, int primeiro) const {
    std::vector<float> mag, sen, cos, sinal;
    for (int i = 0; i < 2; ++i) {
        const int n = n_fft[i], meio = n / 2, faixas = meio + 1;
        mag.resize(faixas), sen.resize(faixas), cos.resize(faixas), sinal.resize(n);
        for (int c = 0; c < g.quadros * COLUNAS_POR_QUADRO; ++c) {
            const float * logmag = (const float *) g.espectro[i]->data + (size_t) c * (n + 2), * fase = logmag + faixas;
            for (int k = 0; k < faixas; ++k) mag[k] = exponencial(std::min(logmag[k], magnitude_maxima));
            for (int k = 0; k < faixas; ++k) seno_cosseno(fase[k], sen[k], cos[k]);
            sinal[0] = mag[0] * cos[0];
            for (int k = 1; k < meio; ++k) {
                sinal[2 * k - 1] = mag[k] * cos[k];
                sinal[2 * k] = mag[k] * sen[k];
            }
            sinal[n - 1] = mag[meio] * cos[meio];
            irfft[i]->exec(sinal.data(), 1.0f / (float) n, false);
            const size_t inicio = ((size_t) primeiro * COLUNAS_POR_QUADRO + c) * salto;
            float * soma = fala.soma[i].data() + inicio, * peso = fala.peso[i].data() + inicio;
            for (int j = 0; j < n; ++j) {
                soma[j] += janela[i][j] * sinal[j];
                peso[j] += janela[i][j] * janela[i][j];
            }
        }
    }
}

// Mistura os dois ramos com o filtro aprendido (44.160 Hz) e reamostra para 44.100 Hz.
std::vector<float> Decodificador::Interno::concluir(Fala & fala, int quadros) const {
    const int64_t n = (int64_t) quadros * COLUNAS_POR_QUADRO * salto;
    const int metade = (fir - 1) / 2;
    std::vector<float> ramo(n + 2 * metade), interno(n, 0.0f);
    for (int i = 0; i < 2; ++i) {
        const float * soma = fala.soma[i].data() + n_fft[i] / 2, * peso = fala.peso[i].data() + n_fft[i] / 2;
        std::fill(ramo.begin(), ramo.end(), 0.0f);
        for (int64_t j = 0; j < n; ++j) ramo[metade + j] = soma[j] / peso[j];
        for (int k = 0; k < fir; ++k) {
            const float w = misturador[(size_t) i * fir + k];
            const float * de = ramo.data() + k;
            for (int64_t j = 0; j < n; ++j) interno[j] += w * de[j];
        }
    }
    std::vector<float> saida((size_t) quadros * AMOSTRAS);
    const int largura = 2 * meia_largura + bloco_entra;
    for (size_t s = 0; s < saida.size(); ++s) {
        const int64_t bloco = (int64_t) (s / bloco_sai), inicio = bloco * bloco_entra - meia_largura;
        const int linha = (int) (s % bloco_sai);
        const float * f = filtro + (size_t) linha * largura;
        const int64_t a = std::max<int64_t>(util[linha].first, -inicio), b = std::min<int64_t>(util[linha].second, n - inicio);
        float acumulado = 0.0f;
        for (int64_t k = a; k < b; ++k) acumulado += f[k] * interno[inicio + k];
        saida[s] = acumulado;
    }
    return saida;
}

Decodificador::Decodificador(const std::string & caminho) : m_(std::make_unique<Interno>(caminho)) {}
Decodificador::~Decodificador() = default;

void Decodificador::usar(ggml_threadpool_t grupo) { ggml_backend_cpu_set_threadpool(m_->backend.get(), grupo); }

float Decodificador::ganho() const { return powf(10.0f, -m_->folga_db / 20.0f); }

std::vector<float> Decodificador::decodificar(const std::vector<int32_t> & codigos, int quadros, Linhas & linhas) {
    if (quadros <= 0 || codigos.size() < (size_t) (quadros + CODIGOS - 1) * CODIGOS) falhar("nenhum áudio foi gerado");
    const auto fala = m_->comecar(quadros);
    std::unique_ptr<Grafo> g;
    for (int primeiro = 0; primeiro < quadros;) {
        const int n = std::min(BLOCO, quadros - primeiro);
        if (!g || g->quadros != n) g = m_->montar(*fala, n);
        m_->alimentar(*fala, *g, codigos, primeiro);
        ggml_backend_cpu_set_n_threads(m_->backend.get(), linhas.atual());
        const auto antes = std::chrono::steady_clock::now();
        if (ggml_backend_graph_compute(m_->backend.get(), g->grafo) != GGML_STATUS_SUCCESS) falhar("falha na conta");
        if (n == BLOCO) linhas.registrar(n, std::chrono::duration<double>(std::chrono::steady_clock::now() - antes).count());
        fala->historico.resize(g->historico_sai.size());
        for (size_t i = 0; i < g->historico_sai.size(); ++i) {
            const auto * h = g->historico_sai[i];
            fala->historico[i].assign((const float *) h->data, (const float *) h->data + ggml_nelements(h));
        }
        m_->somar_espectro(*fala, *g, primeiro);
        primeiro += n;
    }
    return m_->concluir(*fala, quadros);
}

}  // namespace zonos
