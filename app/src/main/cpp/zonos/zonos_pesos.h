// Pesos do ZONOS3 prontos para o processador do aparelho.
//
// O modelo chega como GGUF comum. Uma única vez, depois do download, converter() grava outro GGUF com as matrizes já no
// tipo e na ordem que as rotinas NEON do ggml leem (o buffer CPU_REPACK). Daí em diante o arquivo só é mapeado do
// disco: abrir é imediato e os pesos ocupam cache de disco, que o Android recolhe sem encerrar o processo.
#pragma once

#include "ggml-backend.h"
#include "ggml.h"
#include "gguf.h"

#include <cstddef>
#include <memory>
#include <string>

namespace zonos {

struct Libera {
    void operator()(gguf_context * p) const { gguf_free(p); }
    void operator()(ggml_context * p) const { ggml_free(p); }
    void operator()(ggml_backend_buffer * p) const { ggml_backend_buffer_free(p); }
};
using Gguf = std::unique_ptr<gguf_context, Libera>;
using Ggml = std::unique_ptr<ggml_context, Libera>;
using Buffer = std::unique_ptr<ggml_backend_buffer, Libera>;

// Arquivo inteiro mapeado só para leitura.
class Mapa {
public:
    explicit Mapa(const std::string & caminho);
    ~Mapa();
    Mapa(const Mapa &) = delete;
    Mapa & operator=(const Mapa &) = delete;
    char * inicio() const { return inicio_; }
    size_t tamanho() const { return tamanho_; }
    // Tira da memória um trecho que não será mais lido.
    void soltar(const char * dados, size_t n) const;

private:
    char * inicio_ = nullptr;
    size_t tamanho_ = 0;
};

// Grava em `destino` a versão de `origem` (modelo de linguagem ou decodificador) pronta para este processador.
// `destino` só aparece completo. Lança std::runtime_error.
void converter(const std::string & origem, const std::string & destino);

// GGUF já convertido, com cada tensor apontando para o arquivo mapeado. Lança std::runtime_error se o arquivo estiver
// incompleto ou tiver sido preparado para outra ordem de matrizes.
class PesosMapeados {
public:
    explicit PesosMapeados(const std::string & caminho);
    const gguf_context * gguf() const { return gguf_.get(); }
    ggml_context * tensores() const { return tensores_.get(); }

private:
    Mapa mapa_;
    Gguf gguf_;
    Ggml tensores_;
    Buffer comum_, reempacotado_;
};

}  // namespace zonos
