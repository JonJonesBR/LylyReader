// Quantas linhas de execução usar.
//
// Num celular com dois núcleos rápidos e seis lentos, quatro linhas podem render menos que duas; noutro, com quatro
// rápidos, rendem bem mais. Em vez de adivinhar pelo modelo do aparelho, esta classe mede as duas opções durante a
// própria síntese, alternadas (A B B A, para o aquecimento pesar igual nas duas), e repete a medida de tempos em tempos.
#pragma once

#include <algorithm>

namespace zonos {

class Linhas {
public:
    // `amostra`: trabalho de cada medida, na unidade de registrar(). `maximo`: linhas que o app aceita usar.
    Linhas(int maximo, double amostra) : opcoes_{std::min(2, std::max(1, maximo)), std::max(1, maximo)}, amostra_(amostra) {}

    int atual() const { return opcoes_[escolha_]; }

    void registrar(double trabalho, double segundos) {
        if (opcoes_[0] == opcoes_[1]) return;
        feito_ += trabalho;
        if (etapa_ >= 0 && etapa_ < MEDIDAS) {
            trabalho_[escolha_] += trabalho;
            segundos_[escolha_] += segundos;
        }
        if (feito_ < (etapa_ == MEDIDAS ? VALIDADE * amostra_ : amostra_)) return;
        feito_ = 0;
        if (++etapa_ == MEDIDAS) {
            escolha_ = segundos_[1] * trabalho_[0] < segundos_[0] * trabalho_[1] ? 1 : 0;
        } else {
            if (etapa_ > MEDIDAS) etapa_ = 0;
            if (etapa_ == 0) trabalho_[0] = trabalho_[1] = segundos_[0] = segundos_[1] = 0;
            escolha_ = etapa_ == 1 || etapa_ == 2 ? 1 : 0;
        }
    }

private:
    static constexpr int MEDIDAS = 4;      // A B B A
    static constexpr double VALIDADE = 60; // amostras até medir de novo
    int opcoes_[2];
    double amostra_, feito_ = 0, trabalho_[2] = {0, 0}, segundos_[2] = {0, 0};
    int etapa_ = -1;                       // -1: aquecimento, fora da conta
    int escolha_ = 0;
};

}  // namespace zonos
