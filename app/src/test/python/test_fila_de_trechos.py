import asyncio
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parents[2] / "main" / "python"))
from fila_de_trechos import processar_trechos


class FilaDeTrechosTest(unittest.IsolatedAsyncioTestCase):
    async def test_livro_grande_com_numero_fixo_de_tarefas(self):
        tarefas, vistos = set(), []

        async def converter(i):
            tarefas.add(asyncio.current_task())
            vistos.append(i)
            if i < 4:
                await asyncio.sleep(0)

        await processar_trechos(range(10000), 4, converter, lambda: False)
        self.assertEqual(len(tarefas), 4)
        self.assertEqual(vistos, list(range(10000)))

    async def test_interrupcao_nao_inicia_mais_blocos(self):
        vistos = []

        async def converter(i):
            vistos.append(i)

        await processar_trechos(range(1000), 3, converter, lambda: len(vistos) >= 5)
        self.assertEqual(vistos, list(range(5)))

    async def test_falha_aguarda_cancelamento_dos_demais(self):
        finalizados = []

        async def converter(i):
            try:
                if i == 0:
                    await asyncio.sleep(0)
                    raise ValueError()
                await asyncio.sleep(60)
            finally:
                finalizados.append(i)

        with self.assertRaises(ValueError):
            await processar_trechos(range(100), 2, converter, lambda: False)
        self.assertCountEqual(finalizados, [0, 1])
