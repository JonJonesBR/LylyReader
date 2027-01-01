#include "zonos_pesos.h"

#include "ggml-backend-impl.h"
#include "ggml-cpu.h"

#include <fcntl.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>

#include <algorithm>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <set>
#include <stdexcept>
#include <vector>

namespace zonos {
namespace {

constexpr char LAYOUT[] = "lyly.layout";
constexpr char REEMPACOTADOS[] = "lyly.reempacotados";

[[noreturn]] void falhar(const std::string & motivo) { throw std::runtime_error("ZONOS3: " + motivo); }

bool termina(const std::string & s, const std::string & fim) {
    return s.size() >= fim.size() && s.compare(s.size() - fim.size(), fim.size(), fim) == 0;
}

bool comeca(const std::string & s, const char * inicio) { return s.rfind(inicio, 0) == 0; }

std::string texto(const gguf_context * g, const char * chave) {
    const int64_t id = gguf_find_key(g, chave);
    return id >= 0 && gguf_get_kv_type(g, id) == GGUF_TYPE_STRING ? gguf_get_val_str(g, id) : "";
}

ggml_backend_dev_t cpu() { return ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_CPU); }

// O buffer do ggml que guarda as matrizes na ordem das rotinas NEON; nulo se este processador não tiver nenhuma.
ggml_backend_buffer_type_t tipo_reempacotado() {
    auto extras = (ggml_backend_dev_get_extra_bufts_t) ggml_backend_reg_get_proc_address(
        ggml_backend_dev_backend_reg(cpu()), "ggml_backend_dev_get_extra_bufts");
    if (extras)
        for (ggml_backend_buffer_type_t * b = extras(cpu()); b && *b; ++b)
            if (!strcmp(ggml_backend_buft_name(*b), "CPU_REPACK")) return *b;
    return nullptr;
}

// Só as matrizes quantizadas usadas em multiplicação mudam de ordem; tabelas lidas por linha ficam como estão.
bool deve_reempacotar(const ggml_tensor * t) {
    const std::string nome = ggml_get_name(t);
    const ggml_backend_buffer_type_t tipo = tipo_reempacotado();
    if (!tipo || !ggml_is_quantized(t->type) || comeca(nome, "audio_embd.") || comeca(nome, "cond_embd.") ||
        nome == "text_embd.weight")
        return false;
    Ggml ctx(ggml_init({4 * ggml_tensor_overhead(), nullptr, true}));
    Buffer vazio(ggml_backend_buft_alloc_buffer(tipo, 0));
    if (!ctx || !vazio) return false;
    ggml_tensor * pesos = ggml_dup_tensor(ctx.get(), t);
    pesos->buffer = vazio.get();
    ggml_tensor * op = termina(nome, "_exps.weight")
        ? ggml_mul_mat_id(ctx.get(), pesos, ggml_new_tensor_3d(ctx.get(), GGML_TYPE_F32, t->ne[0], 2, 512),
                          ggml_new_tensor_2d(ctx.get(), GGML_TYPE_I32, 2, 512))
        : ggml_mul_mat(ctx.get(), pesos, ggml_new_tensor_2d(ctx.get(), GGML_TYPE_F32, t->ne[0], 512));
    return ggml_backend_dev_supports_op(cpu(), op);
}

// `dados` de `t` na ordem do buffer reempacotado (o tamanho não muda).
std::vector<char> reempacotar(const ggml_tensor * t, const char * dados) {
    const ggml_backend_buffer_type_t tipo = tipo_reempacotado();
    Ggml ctx(ggml_init({2 * ggml_tensor_overhead(), nullptr, true}));
    ggml_tensor * r = ctx ? ggml_dup_tensor(ctx.get(), t) : nullptr;
    Buffer buffer(r ? ggml_backend_buft_alloc_buffer(tipo, ggml_backend_buft_get_alloc_size(tipo, r)) : nullptr);
    if (!buffer || ggml_backend_tensor_alloc(buffer.get(), r, ggml_backend_buffer_get_base(buffer.get())) != GGML_STATUS_SUCCESS)
        falhar("memória insuficiente para preparar os pesos");
    ggml_backend_tensor_set(r, dados, 0, ggml_nbytes(t));
    return std::vector<char>((const char *) r->data, (const char *) r->data + ggml_nbytes(t));
}

// Resumo da ordem que esta versão do ggml usa neste processador: muda se um arquivo antigo deixar de servir.
std::string layout_atual() {
    uint64_t resumo = 1469598103934665603ull;  // FNV-1a
    for (ggml_type tipo : {GGML_TYPE_Q4_0, GGML_TYPE_Q8_0}) {
        Ggml ctx(ggml_init({2 * ggml_tensor_overhead(), nullptr, true}));
        ggml_tensor * t = ggml_new_tensor_2d(ctx.get(), tipo, 64, 16);
        std::vector<char> bytes(ggml_nbytes(t));
        for (size_t i = 0; i < bytes.size(); ++i) bytes[i] = (char) (i * 131 + i / 97);
        if (deve_reempacotar(t)) bytes = reempacotar(t, bytes.data());
        for (char b : bytes) resumo = (resumo ^ (uint8_t) b) * 1099511628211ull;
    }
    char hex[17];
    snprintf(hex, sizeof hex, "%016llx", (unsigned long long) resumo);
    return hex;
}

// Tipo de cada tensor no arquivo pronto. São as escolhas do projeto original: a saída do modelo de linguagem e as
// matrizes do decodificador (que chegam em F16) viram Q8_0; as tabelas de códigos do decodificador, F16.
ggml_type tipo_final(bool decodificador, const ggml_tensor * t) {
    const std::string nome = ggml_get_name(t);
    if (!decodificador) return nome == "output.weight" && t->type == GGML_TYPE_F16 ? GGML_TYPE_Q8_0 : t->type;
    if (ggml_n_dims(t) == 1) return GGML_TYPE_F32;
    if (termina(nome, ".table")) return GGML_TYPE_F16;
    const bool matriz = (comeca(nome, "stage.") || comeca(nome, "sem_head.") || comeca(nome, "head.")) &&
                        termina(nome, ".weight") && nome.find(".dw.") == std::string::npos &&
                        nome.find("norm") == std::string::npos && nome != "head.mixer.weight";
    if (!matriz) return GGML_TYPE_F32;
    return t->ne[0] % ggml_blck_size(GGML_TYPE_Q8_0) == 0 ? GGML_TYPE_Q8_0 : GGML_TYPE_F16;
}

// Muda o tipo de `t` em fatias, para não abrir a matriz inteira em F32 na memória.
std::vector<char> mudar_tipo(const ggml_tensor * t, const char * dados, ggml_type destino) {
    const int64_t colunas = t->ne[0], linhas = ggml_nrows(t), fatia = std::max<int64_t>(1, (1 << 20) / colunas);
    const size_t linha_antes = ggml_row_size(t->type, colunas), linha_depois = ggml_row_size(destino, colunas);
    if (t->type != GGML_TYPE_F32 && t->type != GGML_TYPE_F16) falhar(std::string("tipo inesperado em ") + ggml_get_name(t));
    std::vector<char> saida(linha_depois * linhas);
    std::vector<float> f32(fatia * colunas);
    for (int64_t l = 0; l < linhas; l += fatia) {
        const int64_t n = std::min(fatia, linhas - l);
        const char * de = dados + l * linha_antes;
        char * para = saida.data() + l * linha_depois;
        if (t->type == GGML_TYPE_F16) ggml_fp16_to_fp32_row((const ggml_fp16_t *) de, f32.data(), n * colunas);
        else memcpy(f32.data(), de, n * linha_antes);
        if (destino == GGML_TYPE_F32) memcpy(para, f32.data(), n * linha_depois);
        else if (destino == GGML_TYPE_F16) ggml_fp32_to_fp16_row(f32.data(), (ggml_fp16_t *) para, n * colunas);
        else ggml_quantize_chunk(destino, f32.data(), para, 0, n, colunas, nullptr);
    }
    return saida;
}

struct Aberto {
    Gguf gguf;
    Ggml tensores;
    explicit Aberto(const std::string & caminho) {
        ggml_context * ctx = nullptr;
        gguf.reset(gguf_init_from_file(caminho.c_str(), {/*no_alloc=*/true, &ctx}));
        tensores.reset(ctx);
        if (!gguf || !tensores) falhar("arquivo ilegível");
    }
};

// Dados do tensor `i` dentro do arquivo mapeado; recusa arquivo cortado.
char * dados_do_tensor(const Mapa & mapa, const gguf_context * g, int64_t i, const ggml_tensor * t) {
    const size_t posicao = gguf_get_data_offset(g) + gguf_get_tensor_offset(g, i), n = ggml_nbytes(t);
    if (posicao > mapa.tamanho() || n > mapa.tamanho() - posicao) falhar("arquivo incompleto");
    return mapa.inicio() + posicao;
}

class Gravador {
public:
    explicit Gravador(const std::string & caminho) : f_(fopen(caminho.c_str(), "ab")) {
        if (!f_) falhar("não consegui gravar os pesos");
    }
    ~Gravador() {
        if (f_) fclose(f_);
    }
    void escrever(const char * dados, size_t n) {
        if (fwrite(dados, 1, n, f_) != n) falhar("não consegui gravar os pesos (falta espaço?)");
        posicao_ += n;
    }
    void preencher_ate(size_t posicao) {
        static const char zeros[256] = {};
        while (posicao_ < posicao) escrever(zeros, std::min(sizeof zeros, posicao - posicao_));
    }
    size_t posicao() const { return posicao_; }
    void concluir() {
        const bool ok = fflush(f_) == 0 && fsync(fileno(f_)) == 0;
        const bool fechou = fclose(f_) == 0;
        f_ = nullptr;
        if (!ok || !fechou) falhar("não consegui gravar os pesos (falta espaço?)");
    }

private:
    FILE * f_;
    size_t posicao_ = 0;
};

}  // namespace

Mapa::Mapa(const std::string & caminho) {
    const int fd = open(caminho.c_str(), O_RDONLY | O_CLOEXEC);
    struct stat info {};
    if (fd < 0 || fstat(fd, &info) != 0 || info.st_size <= 0) {
        if (fd >= 0) close(fd);
        falhar("arquivo ausente ou vazio");
    }
    tamanho_ = (size_t) info.st_size;
    void * p = mmap(nullptr, tamanho_, PROT_READ, MAP_PRIVATE, fd, 0);
    close(fd);
    if (p == MAP_FAILED) falhar("não consegui mapear os pesos");
    inicio_ = (char *) p;
}

Mapa::~Mapa() { munmap(inicio_, tamanho_); }

void Mapa::soltar(const char * dados, size_t n) const {
    const size_t pagina = (size_t) sysconf(_SC_PAGESIZE);
    const size_t de = ((size_t) (dados - inicio_) + pagina - 1) / pagina * pagina, ate = (size_t) (dados - inicio_ + n) / pagina * pagina;
    if (ate > de) madvise(inicio_ + de, ate - de, MADV_DONTNEED);
}

void converter(const std::string & origem, const std::string & destino) {
    const Mapa mapa(origem);
    const Aberto entrada(origem);
    const std::string arquitetura = texto(entrada.gguf.get(), "general.architecture");
    const bool decodificador = arquitetura == "mossdual_istft";
    if (!decodificador && arquitetura != "zonos3") falhar("modelo desconhecido");

    const int64_t n = gguf_get_n_tensors(entrada.gguf.get());
    Ggml novos(ggml_init({(size_t) (n + 1) * ggml_tensor_overhead(), nullptr, true}));
    Gguf saida(gguf_init_empty());
    gguf_set_kv(saida.get(), entrada.gguf.get());
    std::vector<ggml_tensor *> antes, depois;
    std::vector<const char *> mudam_de_ordem;
    for (int64_t i = 0; i < n; ++i) {
        ggml_tensor * t = ggml_get_tensor(entrada.tensores.get(), gguf_get_tensor_name(entrada.gguf.get(), i));
        ggml_tensor * d = ggml_new_tensor(novos.get(), tipo_final(decodificador, t), GGML_MAX_DIMS, t->ne);
        ggml_set_name(d, ggml_get_name(t));
        gguf_add_tensor(saida.get(), d);
        if (deve_reempacotar(d)) mudam_de_ordem.push_back(ggml_get_name(d));
        antes.push_back(t);
        depois.push_back(d);
    }
    gguf_set_arr_str(saida.get(), REEMPACOTADOS, mudam_de_ordem.data(), mudam_de_ordem.size());
    gguf_set_val_str(saida.get(), LAYOUT, layout_atual().c_str());

    const std::string parcial = destino + ".parcial";
    unlink(parcial.c_str());
    try {
        if (!gguf_write_to_file(saida.get(), parcial.c_str(), /*only_meta=*/true)) falhar("não consegui gravar os pesos");
        Gravador arquivo(parcial);
        const std::set<std::string> reempacota(mudam_de_ordem.begin(), mudam_de_ordem.end());
        for (int64_t i = 0; i < n; ++i) {
            const char * originais = dados_do_tensor(mapa, entrada.gguf.get(), i, antes[i]), * dados = originais;
            std::vector<char> convertido;
            if (antes[i]->type != depois[i]->type) {
                convertido = mudar_tipo(antes[i], dados, depois[i]->type);
                dados = convertido.data();
            }
            if (reempacota.count(ggml_get_name(depois[i]))) {
                convertido = reempacotar(depois[i], dados);
                dados = convertido.data();
            }
            arquivo.preencher_ate(gguf_get_tensor_offset(saida.get(), i));
            arquivo.escrever(dados, ggml_nbytes(depois[i]));
            mapa.soltar(originais, ggml_nbytes(antes[i]));
        }
        arquivo.preencher_ate(GGML_PAD(arquivo.posicao(), gguf_get_alignment(saida.get())));
        arquivo.concluir();
        PesosMapeados conferencia(parcial);
        if (rename(parcial.c_str(), destino.c_str()) != 0) falhar("não consegui concluir os pesos");
    } catch (...) {
        unlink(parcial.c_str());
        throw;
    }
}

PesosMapeados::PesosMapeados(const std::string & caminho) : mapa_(caminho) {
    Aberto aberto(caminho);
    gguf_ = std::move(aberto.gguf);
    tensores_ = std::move(aberto.tensores);
    const int64_t lista = gguf_find_key(gguf_.get(), REEMPACOTADOS);
    if (texto(gguf_.get(), LAYOUT) != layout_atual() || lista < 0) falhar("pesos preparados para outra versão do app");

    // Dois buffers sobre o mesmo mapa. O segundo se apresenta como CPU_REPACK, para o ggml escolher as rotinas NEON sem
    // copiar nada; a inicialização dos tensores vem de um buffer de verdade, criado só para isso.
    comum_.reset(ggml_backend_cpu_buffer_from_ptr(mapa_.inicio(), mapa_.tamanho()));
    if (!comum_) falhar("memória insuficiente");
    std::set<std::string> reempacota;
    for (size_t i = 0; i < gguf_get_arr_n(gguf_.get(), lista); ++i) reempacota.insert(gguf_get_arr_str(gguf_.get(), lista, i));
    if (!reempacota.empty()) {
        const ggml_backend_buffer_type_t tipo = tipo_reempacotado();
        Buffer molde(tipo ? ggml_backend_buft_alloc_buffer(tipo, 64) : nullptr);
        reempacotado_.reset(ggml_backend_cpu_buffer_from_ptr(mapa_.inicio(), mapa_.tamanho()));
        if (!molde || !reempacotado_) falhar("memória insuficiente");
        reempacotado_->buft = tipo;
        reempacotado_->iface.init_tensor = molde->iface.init_tensor;
    }
    for (int64_t i = 0; i < gguf_get_n_tensors(gguf_.get()); ++i) {
        const char * nome = gguf_get_tensor_name(gguf_.get(), i);
        ggml_tensor * t = ggml_get_tensor(tensores_.get(), nome);
        ggml_backend_buffer_t buffer = reempacota.count(nome) ? reempacotado_.get() : comum_.get();
        if (ggml_backend_tensor_alloc(buffer, t, dados_do_tensor(mapa_, gguf_.get(), i, t)) != GGML_STATUS_SUCCESS)
            falhar("pesos inválidos");
    }
}

}  // namespace zonos
