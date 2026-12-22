import io
import json
import subprocess
import sys
from pathlib import Path

import pytest

SCRIPTS_DIR = Path(__file__).parents[4] / "scripts"
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

import resumo_narracao  # noqa: E402


def linha(evento, campos, ms=0, pid=42):
    return f"09:30:00.{ms:03} p{pid} {evento} {campos} | bat=29.0C cpuProc=110ms\n".encode()


def transicao(ms=0, intervalo=820, tipo="paragrafo", origem="pronto", pid=42, extra=""):
    return linha(
        "guiada.transicao",
        f"tipo={tipo} intervalo_ms={intervalo} pausa_ms=300 origem={origem} "
        f"excesso_ms={max(0, intervalo - 300)}{extra}",
        ms,
        pid,
    )


def resumir(*linhas):
    return resumo_narracao.resumir(io.BytesIO(b"".join(linhas)), "S2", 1)


def grupo(resultado, tipo, origem):
    return next(g for g in resultado["grupos"] if (g["tipo"], g["origem"]) == (tipo, origem))


def test_vazio_e_legado_sem_evento_de_arranque():
    vazio = resumir()
    assert vazio == {
        "cenario": "S2", "rodada": 1, "valida": True, "n_validas": 0,
        "inicio_visto": False, "grupos": [], "descartes": {},
    }
    legado = resumir(
        linha("guiada.inicio", "paragrafo=0 desde_play_ms=320 desde_fim_ms=-"),
        linha("guiada.inicio", "paragrafo=1 desde_play_ms=15 desde_fim_ms=20", 1),
    )
    assert legado["valida"]
    assert legado["n_validas"] == 0
    assert legado["descartes"] == {"legado_sem_transicao": 2}


@pytest.mark.parametrize("n", range(1, 21))
def test_estatisticas_de_um_a_vinte_em_ordem_inversa(n):
    resultado = resumir(*(transicao(i, i) for i in range(n, 0, -1)))
    assert resultado["valida"]
    assert resultado["n_validas"] == n
    assert grupo(resultado, "paragrafo", "pronto")["intervalo_ms"] == {
        "n": n, "min": 1, "mediana": (1 + n) / 2,
        "p95": 19 if n == 20 else None, "max": n,
    }


def test_separa_arranque_salto_capitulo_paragrafo_e_oracao():
    resultado = resumir(
        linha("guiada.transicao", "tipo=primeira intervalo_ms=720 pausa_ms=- origem=direta"),
        linha("guiada.inicio", "paragrafo=0 desde_play_ms=730 desde_fim_ms=-", 1),
        transicao(2),
        linha("guiada.inicio", "paragrafo=1 desde_play_ms=33 desde_fim_ms=521", 3),
        transicao(4, 200, "capitulo", "esperou-prefetch"),
        transicao(5, 820, "paragrafo", "direta"),
        linha("guiada.transicao", "tipo=salto_capitulo intervalo_ms=120 pausa_ms=- origem=pronto", 6),
        linha("guiada.intervalo_v3",
              "paragrafo=2 oracao=2 intervalo_ms=18 pausa_prevista_ms=15 excesso_ms=3", 7),
        linha("supertonic.sintese", "tempo_ms=400", 8, pid=43),
        linha("guiada.transicao", "tipo=desconhecida intervalo_ms=15 pausa_ms=- origem=pronto", 9),
    )
    assert resultado["valida"]
    assert resultado["inicio_visto"]
    assert resultado["descartes"] == {}
    assert resultado["n_validas"] == 7
    primeira = grupo(resultado, "primeira", "direta")
    assert primeira["intervalo_ms"]["max"] == 720
    assert primeira["excesso_ms"] == dict(n=0, min=None, mediana=None, p95=None, max=None)
    assert grupo(resultado, "paragrafo", "pronto")["excesso_ms"]["max"] == 520
    assert grupo(resultado, "capitulo", "esperou-prefetch")["excesso_ms"]["max"] == 0
    assert grupo(resultado, "salto_capitulo", "pronto")["intervalo_ms"]["max"] == 120
    assert grupo(resultado, "oracao", None)["pausa_ms"]["max"] == 15
    assert grupo(resultado, "desconhecida", "pronto")["pausa_ms"]["max"] is None


@pytest.mark.parametrize("campo", [
    "tipo=livro", "origem=/private/livro.epub", "intervalo_ms=-1", "pausa_ms=-",
    "excesso_ms=999", "excesso_ms=520 excesso_ms=520", "intervalo_ms=NaN",
])
def test_descarta_campos_invalidos_sem_perder_amostra_valida(campo):
    campos = dict(tipo="paragrafo", origem="direta", intervalo_ms="820", pausa_ms="300", excesso_ms="520")
    chave, valor = campo.split("=", 1)
    campos[chave] = valor
    invalida = linha("guiada.transicao", " ".join(f"{k}={v}" for k, v in campos.items()), 1)
    resultado = resumir(transicao(), invalida)
    assert resultado["valida"]
    assert resultado["n_validas"] == 1
    assert resultado["descartes"] == {"campos_invalidos": 1}


@pytest.mark.parametrize(("linhas", "motivo"), [
    ([transicao(), transicao()], "linha_duplicada"),
    ([transicao(), transicao().replace(b"\n", b"\r\n")], "linha_duplicada"),
    ([transicao(), transicao(1, pid=43)], "sessoes_misturadas"),
    ([transicao(), transicao(1)[:-1]], "arquivo_truncado"),
    ([transicao(), b"x" * 400_001], "limite_de_bytes"),
    ([linha("guiada.config", "ritmo=100"), transicao(),
      linha("guiada.config", "ritmo=120", 2)], "sessoes_misturadas"),
    ([linha("guiada.transicao", "tipo=primeira intervalo_ms=420 pausa_ms=- origem=direta"),
      linha("guiada.transicao", "tipo=primeira intervalo_ms=120 pausa_ms=- origem=pronto", 1)],
     "sessoes_misturadas"),
])
def test_descarta_rodada_inteira_quando_nao_pode_delimitar(linhas, motivo):
    resultado = resumir(*linhas)
    assert not resultado["valida"]
    assert resultado["n_validas"] == 0
    assert resultado["grupos"] == []
    assert resultado["descartes"][motivo] == 1


def executar_cli(caminho):
    return subprocess.run(
        [sys.executable, str(SCRIPTS_DIR / "resumo_narracao.py"),
         "--cenario", "S2", "--rodada", "2", str(caminho)],
        capture_output=True, text=True, check=False,
    )


def test_cli_publica_so_dados_agregados_e_omitem_caminhos_e_titulos(tmp_path):
    dados = tmp_path / "arquivo_privado.epub"
    dados.write_bytes(transicao(extra=' titulo="Meu Livro Privado" caminho=/private/volume.epub'))
    comando = executar_cli(dados)
    assert comando.returncode == 0
    resultado = json.loads(comando.stdout)
    assert resultado["n_validas"] == 1
    assert resultado["rodada"] == 2

    dados.unlink()
    erro = executar_cli(dados)
    assert erro.returncode == 1
    assert json.loads(erro.stdout)["descartes"] == {"leitura_falhou": 1}
    saidas = comando.stdout + comando.stderr + erro.stdout + erro.stderr
    for trecho in ("Meu Livro Privado", "/private/volume.epub", dados.name, str(tmp_path)):
        assert trecho not in saidas


def test_chaves_em_valor_entre_aspas_nao_viram_metricas():
    resultado = resumir(linha(
        "guiada.transicao",
        'tipo=primeira titulo="texto intervalo_ms=999 texto" pausa_ms=- origem=direta',
    ))
    assert resultado["n_validas"] == 0
    assert resultado["descartes"] == {"campos_invalidos": 1}


def test_ignora_evento_desconhecido_e_conta_linha_invalida():
    resultado = resumir(
        b"linha invalida\n",
        b"\xff\n",
        transicao(),
        linha("guiada.evento_futuro", "texto=descartar", 1, pid=43),
    )
    assert resultado["valida"]
    assert resultado["n_validas"] == 1
    assert resultado["descartes"] == {"linha_invalida": 2}


def test_cli_sanitiza_argumentos_invalidos():
    comando = subprocess.run(
        [sys.executable, str(SCRIPTS_DIR / "resumo_narracao.py"),
         "--cenario", "Meu Livro Privado", "--rodada", "1", "/private/volume.epub"],
        capture_output=True, text=True, check=False,
    )
    assert comando.returncode == 2
    assert "Meu Livro Privado" not in comando.stdout + comando.stderr
    assert "/private/volume.epub" not in comando.stdout + comando.stderr
