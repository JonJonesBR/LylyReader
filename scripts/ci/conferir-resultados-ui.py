"""Exige resultados reais em cada emulador, inclusive depois de uma nova tentativa."""
import os
from collections import Counter
from pathlib import Path
from xml.etree import ElementTree

from partes_ui import distribuir

pasta = Path("app/build/outputs/androidTest-results/connected")
casos = []
for arquivo in pasta.rglob("TEST-*.xml"):
    casos.extend(ElementTree.parse(arquivo).iter("testcase"))

if not casos:
    raise SystemExit("::error::O emulador não produziu resultados de testes.")

for caso in casos:
    if any(caso.find(tag) is not None for tag in ("skipped", "failure", "error")):
        raise SystemExit(f"::error::Teste ignorado ou com falha: {caso.get('classname')}.{caso.get('name')}")

parte = os.environ["UI_PARTE_NUMERO"]
total = os.environ["UI_PARTES"]
partes = distribuir(int(total))
esperados = partes[int(parte) - 1]
executados = Counter((c.get("classname"), c.get("name")) for c in casos)
for classe, metodos in esperados.items():
    for metodo in metodos:
        if (classe, metodo) not in executados:
            raise SystemExit(f"::error::Teste ausente: {classe}.{metodo}")
outras = {classe for grupo in partes if grupo is not esperados for classe in grupo}
for (classe, metodo), quantidade in executados.items():
    if quantidade != 1 or classe in outras or (parte != total and classe not in esperados):
        raise SystemExit(f"::error::Teste repetido ou na parte errada: {classe}.{metodo}")

resumo = f"Parte {parte} de {total} — {len(casos)} testes de interface aprovados."
print(resumo)
with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as saida:
    print(resumo, file=saida)
