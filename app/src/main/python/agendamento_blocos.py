"""Agendamento de blocos de síntese para audiobooks (sequencial em motor único; agrupado em multi-motor)."""

from __future__ import annotations

from typing import Callable


def agrupar_pendentes_por_motor(
    pending: list[int],
    chunk_voices: list[str],
    motor_de: Callable[[str], str],
    motor_narrador: str,
) -> list[tuple[str, list[int]]]:
    """Divide [pending] em grupos por motor TTS.

    - Com apenas 1 motor presente, devolve um único grupo preservando a ordem sequencial `0..N`
      (mantém a prévia "Ouvir o que já foi gerado" funcionando normalmente).
    - Com 2+ motores (ex.: narrador em Phonon e personagem em Supertonic/Pocket), agrupa os
      índices por motor — começando pelo motor do narrador e mantendo ordem crescente dentro de
      cada grupo — para evitar ping-pong de processos isolados em RAM.
    """
    if not pending:
        return []
    grupos: dict[str, list[int]] = {}
    for idx in pending:
        motor = motor_de(chunk_voices[idx])
        grupos.setdefault(motor, []).append(idx)
    if len(grupos) <= 1:
        unico_motor = next(iter(grupos))
        return [(unico_motor, list(pending))]

    ordem = []
    if motor_narrador in grupos:
        ordem.append(motor_narrador)
    for motor in grupos:
        if motor != motor_narrador:
            ordem.append(motor)
    return [(motor, grupos[motor]) for motor in ordem]
