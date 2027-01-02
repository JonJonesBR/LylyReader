#include "zonos_acabamento.h"

#include <algorithm>
#include <cmath>

namespace zonos {
namespace {

constexpr double ALVO_LUFS = -20, GANHO_MAXIMO_DB = 10;
// O que se corrige da diferença até o alvo. O resto fica, porque parte dela é expressão.
constexpr double CORRECAO = 0.8;
constexpr double SILENCIO_DB = -38;  // em relação à parte mais forte da fala
constexpr double MARGEM_INICIO = 0.08, MARGEM_FIM = 0.15, RAMPA = 0.01;  // segundos

struct Filtro {
    double b0, b1, b2, a1, a2, z1 = 0, z2 = 0;
    double passar(double x) {
        const double y = b0 * x + z1;
        z1 = b1 * x - a1 * y + z2;
        z2 = b2 * x - a2 * y;
        return y;
    }
};

// Os dois filtros da norma, para qualquer taxa: realce dos agudos (a cabeça) e corte dos graves.
Filtro realce(int taxa) {
    const double k = std::tan(M_PI * 1681.974450955533 / taxa), q = 0.7071752369554196;
    const double vh = std::pow(10, 3.999843853973347 / 20), vb = std::pow(vh, 0.4996667741545416), a0 = 1 + k / q + k * k;
    return {(vh + vb * k / q + k * k) / a0, 2 * (k * k - vh) / a0, (vh - vb * k / q + k * k) / a0, 2 * (k * k - 1) / a0,
            (1 - k / q + k * k) / a0};
}

Filtro corte(int taxa) {
    const double k = std::tan(M_PI * 38.13547087602444 / taxa), q = 0.5003270373238773, a0 = 1 + k / q + k * k;
    return {1, -2, 1, 2 * (k * k - 1) / a0, (1 - k / q + k * k) / a0};
}

double lufs(double energia) { return -0.691 + 10 * std::log10(energia); }

// Média dos valores acima de `piso` (em LUFS); 0 se não há nenhum.
double media_acima(const std::vector<double> & energias, double piso) {
    double soma = 0;
    size_t n = 0;
    for (double e : energias)
        if (e > 0 && lufs(e) > piso) {
            soma += e;
            ++n;
        }
    return n ? soma / n : 0;
}

}  // namespace

std::optional<double> volume(const std::vector<float> & audio, int taxa) {
    Filtro primeiro = realce(taxa), segundo = corte(taxa);
    // Blocos de 0,4 s a cada 0,1 s. Uma fala mais curta que isso é um bloco só.
    const size_t passo = taxa / 10, passos = audio.size() / passo;
    std::vector<double> parcelas(passos);
    double total = 0;
    for (size_t i = 0; i < audio.size(); ++i) {
        const double y = segundo.passar(primeiro.passar(audio[i]));
        total += y * y;
        if (i / passo < passos) parcelas[i / passo] += y * y;
    }
    std::vector<double> blocos;
    for (size_t i = 0; i + 4 <= passos; ++i)
        blocos.push_back((parcelas[i] + parcelas[i + 1] + parcelas[i + 2] + parcelas[i + 3]) / (4 * passo));
    if (blocos.empty() && !audio.empty()) blocos.push_back(total / audio.size());
    const double media = media_acima(blocos, -70);
    if (media <= 0) return std::nullopt;
    return lufs(media_acima(blocos, lufs(media) - 10));
}

void acabar(std::vector<float> & audio, int taxa) {
    const auto atual = volume(audio, taxa);
    if (!atual) return;

    const size_t janela = taxa / 100;
    std::vector<double> energias;
    for (size_t i = 0; i + janela <= audio.size(); i += janela) {
        double soma = 0;
        for (size_t j = i; j < i + janela; ++j) soma += (double) audio[j] * audio[j];
        energias.push_back(soma);
    }
    if (energias.empty()) return;
    const double maximo = *std::max_element(energias.begin(), energias.end());
    if (!std::isfinite(maximo) || maximo <= 0) return;
    const double limiar = maximo * std::pow(10, SILENCIO_DB / 10);
    const auto som = [&](double e) { return std::isfinite(e) && e > limiar; };
    const size_t primeira = std::find_if(energias.begin(), energias.end(), som) - energias.begin();
    const size_t depois = energias.rend() - std::find_if(energias.rbegin(), energias.rend(), som);  // janela seguinte à última
    if (primeira >= depois) return;
    const size_t antes = (size_t) (MARGEM_INICIO * taxa), sobra = (size_t) (MARGEM_FIM * taxa);
    const size_t inicio = primeira * janela > antes ? primeira * janela - antes : 0, fim = depois * janela + sobra;
    if (inicio >= fim) return;
    audio.resize(std::min(audio.size(), fim));
    audio.erase(audio.begin(), audio.begin() + inicio);

    const double db = std::clamp((ALVO_LUFS - *atual) * CORRECAO, -GANHO_MAXIMO_DB, GANHO_MAXIMO_DB);
    const float ganho = (float) std::pow(10, db / 20);
    for (float & a : audio) a *= ganho;
    const size_t rampa = std::min((size_t) (RAMPA * taxa), audio.size() / 2);
    for (size_t i = 0; i < rampa; ++i) {
        const float g = (float) i / rampa;
        audio[i] *= g;
        audio[audio.size() - 1 - i] *= g;
    }
    audio.resize(fim - inicio);  // completa com silêncio se o som foi até o fim
}

}  // namespace zonos
