// Acabamento de uma fala: volume parecido com o das outras e pouco silêncio nas bordas.
//
// O modelo segue o volume pedido só por alto (3 a 4 dB de diferença de uma fala para outra) e abre cada fala com 0,2 a 0,6 s
// de silêncio, que se somaria às pausas do app.
#pragma once

#include <optional>
#include <vector>

namespace zonos {

// Volume percebido, em LUFS (ITU-R BS.1770), contando só os trechos em que há som. Vazio se não há nenhum.
std::optional<double> volume(const std::vector<float> & audio, int taxa);

void acabar(std::vector<float> & audio, int taxa);

}  // namespace zonos
