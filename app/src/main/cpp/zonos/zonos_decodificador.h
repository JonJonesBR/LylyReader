// Decodificador de áudio do ZONOS3: códigos do modelo de linguagem -> 44,1 kHz mono.
//
// Adaptado de servers/ggml/src/zac.cpp do ZONOS3-Mini (MIT, (c) 2026 Zyphra, Inc.; ver third_party/zonos3). As contas são
// as mesmas; saíram o codificador, a GPU e a entrega em pedaços, que o app não usa, e entraram os pesos mapeados, GELU e
// espectro vetorizados e a reamostragem que pula os zeros do filtro.
#pragma once

#include "ggml-cpu.h"
#include "zonos_linhas.h"

#include <cstdint>
#include <memory>
#include <string>
#include <vector>

namespace zonos {

class Decodificador {
public:
    static constexpr int CODIGOS = 10;      // códigos por quadro
    static constexpr int AMOSTRAS = 2940;   // amostras de saída por quadro (15 quadros por segundo)

    // Lança std::runtime_error se o arquivo não for o do decodificador já convertido.
    explicit Decodificador(const std::string & caminho);
    ~Decodificador();

    void usar(ggml_threadpool_t grupo);
    // Ganho linear da saída: a folga (em dB) que o modelo pede antes do limitador, para os picos não estourarem.
    float ganho() const;
    // Áudio dos quadros [0, quadros) de `codigos`, matriz defasada [linhas][CODIGOS]: o código c do quadro q está na linha
    // q + c. Lança std::runtime_error.
    std::vector<float> decodificar(const std::vector<int32_t> & codigos, int quadros, Linhas & linhas);

    struct Interno;

private:
    std::unique_ptr<Interno> m_;
};

}  // namespace zonos
