# Estilos personalizados (PT-BR) para o Supertonic 3

O **LylyReader** aceita a importação local de arquivos `.json` de estilo de voz do **Supertonic 3**, sem precisar embutir PyTorch ou GPU no celular.

## Por que gerar fora do app?
As ferramentas da comunidade que extraem `style_ttl` e `style_dp` a partir de áudio de referência exigem PyTorch com GPU/CUDA e vários minutos de otimização:
- [`saurabhv749/supertonic3-voice-clone`](https://github.com/saurabhv749/supertonic3-voice-clone) — ~2,6 GB de VRAM (roda bem em GPU T4 gratuita no Google Colab, ~6–30 min).
- [`kdrkdrkdr/supertonic.embed`](https://github.com/kdrkdrkdr/supertonic.embed) — ~2,5–10 GB de VRAM (~15 min em RTX 3090).

## Formato aceito pelo app
- Tamanho máximo: **2 MB** (arquivos típicos têm ~420 KB).
- Objeto JSON contendo:
  - `style_ttl`: `type: "float32"`, `dims: [1, 50, 256]`, `data` com números finitos nesse formato.
  - `style_dp`: `type: "float32"`, `dims: [1, 8, 16]`, `data` com números finitos nesse formato.

## Como gerar um estilo PT-BR no Google Colab
1. Prepare um áudio de referência em **português do Brasil**, limpo (sem música/ruído de fundo), de preferência mono (WAV 16–44,1 kHz). Use apenas voz própria ou com consentimento explícito.
2. Abra o Google Colab com runtime de GPU (**T4**) e envie o notebook [`scripts/supertonic_estilo_ptbr_colab.ipynb`](../scripts/supertonic_estilo_ptbr_colab.ipynb).
3. Siga as células do notebook para clonar a ferramenta da comunidade, gerar o `.json` e validar se as dimensões batem com o LylyReader.
4. Baixe o `.json` validado para o celular.

## Como importar no LylyReader
1. Abra a aba **Downloads** → seção **Minhas vozes** → **Criar ou importar voz**.
2. Toque em **Importar estilo Supertonic 3 (.json)**.
3. Aceite o aviso de licença (**Open RAIL-M**), escolha o arquivo `.json`, dê um nome e deixe o idioma em **Português (forçar pt)**.
4. A voz fica salva em pasta separada (`supertonic_custom_styles`), então apagar ou baixar o pacote Supertonic 3 novamente não remove seus estilos importados.

## Expectativas realistas
O Supertonic 3 usa uma única tag `pt` (issue #146 do repositório oficial). Um estilo criado com áudio PT-BR melhora timbre, cadência e proximidade do sotaque brasileiro, mas não transforma o motor de ~99M parâmetros em uma voz de estúdio como ElevenLabs ou Gemini.
