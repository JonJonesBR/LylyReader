"""
text_processor.py - Estilos de narração para o TTS.
Adaptado do Studio AI para o Bot Audiobook.

Classes:
  - NarrationStyler: insere pausas (terror, comédia, ficção científica, sarcástico) antes da síntese
"""

import re


# =============================================================================
# NARRATION STYLER
# =============================================================================

class NarrationStyler:
    """
    Aplica estilos de narração via pré-processamento de texto.
    Mecanismo: insere marcadores de pausa que o TTS interpreta como silêncio.
      \\n\\n\\n    = pausa longa (~800ms entre parágrafos)
      \\n\\n      = pausa média (~500ms entre sentenças)
      ...       = pausa natural (~400ms dentro de sentença)
      \\n        = pausa curta (~200ms em quebras)

    Estes marcadores são convertidos em tags SSML <break> pelo Gemini TTS.
    Para melhor naturalidade, use speakingRate=0.90-0.95.
    """

    # Conectores de suspense (Terror)
    _CONECTORES_SUSPENSE = re.compile(
        r'\b(mas|porém|contudo|entretanto|de repente|de súbito|quando|até que|foi então|'
        r'naquele momento|de repente|subitamente|inesperadamente)\b',
        re.IGNORECASE,
    )

    # Conectores de revelação (Ficção Científica)
    _CONECTORES_REVELACAO = re.compile(
        r'\b(portanto|logo|assim|consequentemente|em conclusão|isto é|ou seja)\b',
        re.IGNORECASE,
    )

    # Palavras-gatilho de punchline (Comédia)
    _PUNCHLINE = re.compile(
        r'\b(resultado|só que|aí|adivinha|sabe o que aconteceu|por isso|'
        r'moral da história|resumindo|enfim|olha|detalhe)\b',
        re.IGNORECASE,
    )

    # Intensificadores sarcásticos (pt-BR)
    _INTENSIFICADORES = re.compile(
        r'\b(muito|absolutamente|completamente|totalmente|obviamente|'
        r'claramente|definitivamente|extremamente|incrivelmente)\s+(\w+)',
        re.IGNORECASE,
    )

    # Linhas de diálogo
    _DIALOGO = re.compile(r'(^|\n)(-\s*.+)', re.MULTILINE)

    # ALL-CAPS (acrônimos, nomes de naves)
    _CAPS = re.compile(r'\b([A-Z]{2,})\b')

    # Número + unidade
    _NUM_UNIDADE = re.compile(r'(\d+)\s*(km|m|kg|g|l|ml|anos?|meses?|dias?|horas?|min(?:utos?)?|s(?:egundos?)?)\b', re.IGNORECASE)

    @classmethod
    def apply(cls, text: str, estilo: str) -> str:
        if not estilo or estilo == "padrao":
            return text
        method = getattr(cls, f'_estilo_{estilo}', None)
        if method is None:
            return text
        return method(text)

    @classmethod
    def _estilo_terror(cls, text: str) -> str:
        # Pausa longa entre sentenças (800ms)
        text = re.sub(r'([.!?])\s+([A-ZÀ-Ú])', r'\1\n\n\n\2', text)
        # Pausa antes de conectores de suspense (400ms)
        text = cls._CONECTORES_SUSPENSE.sub(r'... \g<0>', text)
        # Pausa extra antes de cada quebra de parágrafo (500ms)
        text = re.sub(r'\n\n', ' ...\n\n', text)
        return text

    @classmethod
    def _estilo_acao(cls, text: str) -> str:
        # Comprime pausas redundantes - mantém 500ms entre frases
        text = re.sub(r'\n\n\n+', '\n\n', text)
        # Remove reticências duplas/triplas - mantém apenas uma
        text = re.sub(r'(\.\.\.\s*){2,}', '... ', text)
        return text

    @classmethod
    def _estilo_scifi(cls, text: str) -> str:
        # Pausa após ALL-CAPS (400ms de curiosidade científica)
        text = cls._CAPS.sub(lambda m: m.group(0) + '... ', text)
        # Pausa após número+unidade (400ms para processamento)
        text = cls._NUM_UNIDADE.sub(r'\1 \2... ', text)
        # Pausa antes de conectores de revelação (400ms)
        text = cls._CONECTORES_REVELACAO.sub(r'... \g<0>', text)
        return text

    @classmethod
    def _estilo_drama(cls, text: str) -> str:
        # Pausa extra após linhas de diálogo (500ms)
        text = cls._DIALOGO.sub(r'\1\2\n\n', text)
        # Pausa antes de conectores (400ms)
        text = re.sub(
            r'\b(mas|porém|contudo|porque|pois|então|entretanto)\b',
            r'... \g<0>', text, flags=re.IGNORECASE,
        )
        # Pausa longa após ! e ? (800ms - emoção)
        text = re.sub(r'([!?])\s*\n', r'\1\n\n\n', text)
        return text

    @classmethod
    def _estilo_comedia(cls, text: str) -> str:
        # Comprime pausas longas - comédia é rápida, mas não apressada
        text = re.sub(r'\n\n\n+', '\n\n', text)
        # Beat antes de punchline (400ms)
        text = cls._PUNCHLINE.sub(r'... \g<0>', text)
        return text

    @classmethod
    def _estilo_sarcastico(cls, text: str) -> str:
        # Pausa antes de intensificador + adjetivo (400ms)
        text = cls._INTENSIFICADORES.sub(r'... \1 \2', text)
        # Pausa longa após ! (800ms - ênfase sarcástica)
        text = re.sub(r'!\s+', '!\n\n\n', text)
        # Pausa antes de números e porcentagens (400ms)
        text = re.sub(r'(\s)(\d[\d.,]*\s*%?)', r'\1... \2', text)
        return text


