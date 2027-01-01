"""Agendamento de blocos de síntese para audiobooks (sequencial em motor único; agrupado em multi-motor)."""

from __future__ import annotations

from typing import Callable


def agrupar_pendentes_por_motor(
    pending: list[int],
    chunk_voices: list[str],
    motor_de: Callable[[str], str],
    voz_narrador: str,
    modelo_de: Callable[[str], str] | None = None,
) -> list[tuple[str, list[int]]]:
    """Divide [pending] em grupos por motor TTS e, com [modelo_de], também pelo modelo que a voz carrega.

    - Com apenas 1 grupo presente, devolve-o preservando a ordem sequencial `0..N`
      (mantém a prévia "Ouvir o que já foi gerado" funcionando normalmente).
    - Com 2+ grupos (ex.: narrador em Phonon e personagem em Supertonic/Pocket, ou vozes dos dois
      pacotes do Pokka), começa pelo do narrador e mantém a ordem crescente dentro de cada grupo,
      para evitar ping-pong de processos isolados e de modelos em RAM.

    O 1º item de cada par é sempre o motor; dois modelos do mesmo motor dão dois pares.
    """
    if not pending:
        return []

    def chave(voz: str) -> tuple[str, str]:
        return motor_de(voz), modelo_de(voz) if modelo_de else ""

    grupos: dict[tuple[str, str], list[int]] = {}
    for idx in pending:
        grupos.setdefault(chave(chunk_voices[idx]), []).append(idx)
    if len(grupos) <= 1:
        return [(motor, list(pending)) for motor, _ in grupos]

    do_narrador = chave(voz_narrador)
    # sorted é estável: 1º o modelo do narrador, depois o resto do motor dele, depois a ordem de chegada.
    ordem = sorted(grupos, key=lambda g: (g != do_narrador, g[0] != do_narrador[0]))
    return [(g[0], grupos[g]) for g in ordem]
