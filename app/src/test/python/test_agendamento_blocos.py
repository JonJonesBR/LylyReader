import importlib.util
import pathlib
import unittest

ROOT = pathlib.Path(__file__).parents[2] / "main" / "python" / "agendamento_blocos.py"
SPEC = importlib.util.spec_from_file_location("agendamento_blocos", ROOT)
MODULE = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(MODULE)


def _motor_falso(voz: str) -> str:
    if voz.startswith("phonon-"):
        return "phonon"
    if voz.startswith("supertonic-"):
        return "onnx"
    return "edge"


def _modelo_falso(voz: str) -> str:
    return "pt" if voz.startswith("phonon-pt-") else ""


class AgendamentoBlocosTest(unittest.TestCase):
    def test_motor_unico_preserva_ordem_sequencial_mesmo_com_varias_vozes(self):
        vozes = ["phonon-f1", "phonon-m1", "phonon-f2", "phonon-f1"]
        grupos = MODULE.agrupar_pendentes_por_motor([0, 1, 2, 3], vozes, _motor_falso, "phonon-f1")
        self.assertEqual([("phonon", [0, 1, 2, 3])], grupos)

    def test_multi_motor_agrupa_com_narrador_primeiro_e_ordem_crescente(self):
        vozes = ["phonon-f1", "supertonic-m1", "phonon-f1", "edge-f1", "supertonic-m1", "phonon-f2"]
        grupos = MODULE.agrupar_pendentes_por_motor([0, 1, 2, 3, 4, 5], vozes, _motor_falso, "phonon-f1")
        self.assertEqual(
            [
                ("phonon", [0, 2, 5]),
                ("onnx", [1, 4]),
                ("edge", [3]),
            ],
            grupos,
        )

    def test_pendentes_vazios_retorna_vazio(self):
        self.assertEqual([], MODULE.agrupar_pendentes_por_motor([], [], _motor_falso, "phonon-f1"))

    def test_dois_modelos_do_mesmo_motor_viram_dois_grupos_com_o_do_narrador_primeiro(self):
        vozes = ["phonon-ptbr-davi", "supertonic-m1", "phonon-pt-isadora", "phonon-ptbr-davi", "phonon-pt-isadora"]
        grupos = MODULE.agrupar_pendentes_por_motor(
            [0, 1, 2, 3, 4], vozes, _motor_falso, "phonon-pt-isadora", _modelo_falso
        )
        self.assertEqual([("phonon", [2, 4]), ("phonon", [0, 3]), ("onnx", [1])], grupos)

    def test_um_modelo_so_preserva_a_ordem_sequencial(self):
        vozes = ["phonon-pt-davi", "phonon-pt-isadora", "phonon-pt-davi"]
        grupos = MODULE.agrupar_pendentes_por_motor(
            [0, 1, 2], vozes, _motor_falso, "phonon-pt-isadora", _modelo_falso
        )
        self.assertEqual([("phonon", [0, 1, 2])], grupos)


if __name__ == "__main__":
    unittest.main()
