// Motor do ZONOS3-Mini: texto já normalizado e uma voz -> áudio mono de 44,1 kHz.
//
// O modelo de linguagem gera os códigos do áudio sob a guarda LACI do projeto original (third_party/zonos3): as cabeças de
// atenção que acompanham o texto mostram o que está sendo lido em cada quadro, e um trecho pulado, inventado ou cortado
// volta ao ponto da falha e é refeito com outra semente.
#pragma once

#include "zonos_decodificador.h"

#include <cstdint>
#include <memory>
#include <string>
#include <vector>

namespace zonos {

// O que aconteceu numa fala (para o diagnóstico).
struct Relatorio {
    int tokens = 0, quadros = 0, gerados = 0, refeitos = 0;
    std::string fim;
    double segundos_linguagem = 0, segundos_audio = 0;
};

class Motor {
public:
    static constexpr int TAXA = 44100;
    static constexpr int VOZ = 192;  // valores que descrevem uma voz

    // Arquivos já convertidos (zonos_pesos.h). `linhas`: máximo de linhas de execução. Lança std::runtime_error.
    Motor(const std::string & linguagem, const std::string & decodificador, int linhas);
    ~Motor();

    // `idioma`: "pt", "en" ou "es". A mesma semente repete a mesma fala. Lança std::runtime_error.
    std::vector<float> falar(const std::string & texto, const std::string & idioma, const std::vector<float> & voz,
                             uint32_t semente, Relatorio * relatorio = nullptr);

private:
    struct Interno;
    std::unique_ptr<Interno> m_;
};

}  // namespace zonos
