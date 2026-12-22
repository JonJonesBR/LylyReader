# Referência sintética de narração

Os textos em `casos.tsv` são originais e fictícios. Cada linha registra identificador, idioma, texto bruto, intervalos esperados da leitura guiada em unidades UTF-16, normalização permitida e roteiro auditivo. Os intervalos são semiabertos. Espaços entre blocos podem ficar fora dos intervalos, mas nenhum outro caractere pode ser perdido. Os resultados atuais de segmentação não são uma avaliação da qualidade da voz.

Os testes Kotlin usam a tabela como recurso de teste e exercitam `oracoesDoParagrafo` com Supertonic. Os testes Python leem a mesma tabela e verificam os normalizadores e a geração do livro. Para gerar os dois arquivos para uma avaliação posterior, com dependências dos testes Python instaladas, execute na raiz do repositório:

```sh
python app/src/test/python/referencia_narracao.py /tmp/lyly-referencia 10
```

O segundo argumento é opcional e determina o número de rodadas. Com mais de uma rodada, cada parágrafo recebe número de rodada e identificador para variar a entrada do cache. Com uma rodada, preserva o texto bruto, sem prefixo. O EPUB usa o montador de EPUB dos testes existentes e contém quatro capítulos. O teste automatizado verifica os títulos e a associação de parágrafos aos capítulos pelo extrator do leitor. Os arquivos gerados são sintéticos e não constituem escuta ou validação no aparelho.

O roteiro é uma orientação para escuta, não uma saída de áudio garantida. O trecho F3 verifica início, sentinela e fim. F4 coloca emoji e acento combinado nas bordas de uma divisão. F2 não tem ponto final. H1A–H4B formam uma história de quatro capítulos, com dois parágrafos por capítulo. F5 verifica o sinal de continuação da V3. Os números no texto de avaliação de desempenho são intencionais e devem ser considerados ao comparar rodadas.

## Diferenças observadas

Na leitura guiada, `GuidedPlayerManager` usa `oracoesDoParagrafo`, e `OnnxTtsEngine` prepara o texto do Supertonic com `TextoSupertonic`. O Pocket guiado também chama `text_normalizer` via `TtsSynthesizer`. Na conversão, `tts.py` aplica o dicionário de pronúncia e chama `text_normalizer` antes de despachar ao motor. `narration_normalizer` também é usado por `smart_cleaner`, de acordo com o caminho de limpeza escolhido. Os parâmetros e a ordem de tratamento diferem, então um teste isolado de normalizador não comprova equivalência dos pipelines completos.

Na referência atual, com as opções padrão, `narration_normalizer` mantém `2,5 cm` em T1 enquanto `text_normalizer` expande a unidade. Em T3, o primeiro retorna `4,sete quilômetros`, uma expansão parcial a examinar em A07. Em J1, o segundo retorna `inciso i vê` para `inciso IV`. A pronúncia pretendida do inciso deve ser examinada em A07, com contexto e escuta, sem fixar essa saída como alvo. Em F1, os normalizadores inserem espaço antes das aspas finais e o segundo compõe o acento. A adequação de pontuação, pausas e sincronização deve ser investigada em A05 e A06. A ausência de corte audível e a regularidade do volume dependem de A08. N1–N3 exigem comparação com e sem dicionário por livro em A07. Nenhuma dessas observações comprova defeito audível ou substitui a validação física.
