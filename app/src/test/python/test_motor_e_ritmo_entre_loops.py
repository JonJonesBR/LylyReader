"""Prévia e conversão rodam em loops e threads diferentes: o motor e o ritmo de cada uma não se misturam."""
import asyncio
import sys
import threading
import time
import unittest
from pathlib import Path
from unittest import mock

PYTHON_SRC = Path(__file__).parents[2] / "main" / "python"
sys.path.insert(0, str(PYTHON_SRC))

import config_android as cfg  # noqa: E402


class MotorExplicitoTest(unittest.TestCase):
    def test_workers_e_chunk_seguem_o_motor_passado_e_nao_a_configuracao(self):
        with mock.patch.dict(cfg.CONFIG, {"motor_tts": "edge"}):
            self.assertEqual(cfg.get_tts_workers("gemini"), cfg.GEMINI_TTS_WORKERS)
            self.assertEqual(cfg.get_chunk_limite("gemini"), cfg.GEMINI_CHUNK_LIMITE)
            self.assertEqual(cfg._workers_do_semaforo("gemini"), cfg.GEMINI_TTS_WORKERS)

    def test_sem_motor_continua_usando_a_configuracao(self):
        with mock.patch.dict(cfg.CONFIG, {"motor_tts": "gemini"}):
            self.assertEqual(cfg.get_tts_workers(), cfg.GEMINI_TTS_WORKERS)
            self.assertEqual(cfg.get_chunk_limite(), cfg.GEMINI_CHUNK_LIMITE)


class RitmoEntreLoopsTest(unittest.TestCase):
    def setUp(self):
        self._anterior = dict(cfg._LAST_TTS_CALL)
        cfg._LAST_TTS_CALL["edge"] = 0.0

    def tearDown(self):
        cfg._LAST_TTS_CALL.clear()
        cfg._LAST_TTS_CALL.update(self._anterior)

    def test_chamadas_de_threads_diferentes_respeitam_o_intervalo(self):
        liberados = []
        largada = threading.Barrier(2)

        def chamar():
            largada.wait()
            asyncio.run(cfg.wait_for_tts_slot("edge"))
            liberados.append(time.monotonic())

        # Uma chamada acabou de sair: as duas próximas precisam esperar, e uma depois da outra.
        cfg._LAST_TTS_CALL["edge"] = time.monotonic()
        threads = [threading.Thread(target=chamar) for _ in range(2)]
        for t in threads:
            t.start()
        for t in threads:
            t.join(timeout=5)
        self.assertEqual(len(liberados), 2)
        # Intervalo mínimo do Edge: 0,18 s (com pequena folga para o relógio).
        self.assertGreaterEqual(abs(liberados[1] - liberados[0]), 0.16)


if __name__ == "__main__":
    unittest.main()
