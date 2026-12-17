"""Exige resultados reais em cada emulador, inclusive depois de uma nova tentativa."""
import os
from pathlib import Path
from xml.etree import ElementTree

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
resumo = f"Parte {parte} de {total} — {len(casos)} testes de interface aprovados."
print(resumo)
with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as saida:
    print(resumo, file=saida)
