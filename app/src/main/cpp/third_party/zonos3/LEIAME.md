# ZONOS3-Mini: fontes de terceiros

Cópia parcial de `servers/ggml` do [ZONOS3-Mini](https://github.com/Zyphra/ZONOS3-Mini), commit
`9d9dfaae33f8b8303f22966e7b047fb976f261b2` (MIT, ver `LICENSE`): o modelo de linguagem, o tokenizador e a guarda LACI, que
acompanha a leitura e refaz trechos pulados ou inventados. O decodificador de áudio e o motor do app ficam em `../../zonos`.

| Arquivo | Situação |
|---|---|
| `src/zonos3-graph.cpp`, `src/zonos3.h`, `src/zonos3.cpp` | Reduzidos ao que o app usa: geração de uma fala por vez, na CPU, com os pesos mapeados do disco (`zonos_pesos.h`) |
| `src/zonos3-short-text.cpp` | O corte entre o texto curto e a frase de apoio espera dois quadros mudos seguidos |
| demais arquivos de `src/`, `registros/` e `pocketfft_hdronly.hpp` | Sem alterações |

As mudanças estão marcadas com "LylyReader" nos arquivos. `pocketfft_hdronly.hpp` é BSD de 3 cláusulas (licença no próprio
arquivo). O ggml (MIT) e o `json.hpp` (MIT) são baixados pelo CMake, com SHA-256 fixo.

Para atualizar: comparar os quatro arquivos alterados com os do novo commit, copiar os demais e conferir, em
`assets/laci_heads`, as cabeças de alinhamento usadas em `zonos_motor.cpp`.

## Vozes

Cada `app/src/main/assets/zonos/<voz>.f32` guarda os 192 valores float32 que descrevem uma voz. `pt-leonor`, `pt-thiago`, as
`en-*` e as `es-*` são as de `assets/default_voices` do projeto original. As outras foram calculadas pelo `spk-encoder.gguf`
dele, cada uma a partir de 13 s de gravações do [CML-TTS](https://huggingface.co/datasets/ylacombe/cml-tts) (CC BY 4.0,
leituras do LibriVox). O número é o do leitor no conjunto: Cecília 12249, Elisa 12670, Lívia 13069, Teresa 11247, Heitor
10107, Augusto 4367, Joaquim 13063 e Murilo 12707.
