"""Distribuição de trechos sem alocar uma tarefa por parágrafo do livro."""
import asyncio


async def processar_trechos(indices, limite, converter, parar):
    pendentes = iter(indices)

    async def consumir():
        # No mesmo event loop, next() não cede o controle a outro consumidor.
        while not parar():
            indice = next(pendentes, None)
            if indice is None:
                return
            await converter(indice)

    tarefas = [asyncio.create_task(consumir()) for _ in range(min(len(indices), max(1, limite)))]
    try:
        await asyncio.gather(*tarefas)
    finally:
        for tarefa in tarefas:
            tarefa.cancel()
        await asyncio.gather(*tarefas, return_exceptions=True)
