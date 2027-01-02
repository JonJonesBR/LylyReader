"""
audiobook_android.py - Entry point para o Kotlin via Chaquopy.

Uso no Kotlin:
    val py    = Python.getInstance()
    val mod   = py.getModule("audiobook_android")
    mod.callAttr("init", filesDir.absolutePath, cacheDir.absolutePath)
    mod.callAttr("set_gemini_keys", savedGeminiKeys)

    // Processar arquivo (roda em thread separada no Kotlin)
    val result = mod.callAttr("processar_arquivo_sync",
        "/storage/.../livro.epub",   // caminho do arquivo
        "pt-BR-FranciscaNeural",  // voz
        "+0%",   // velocidade
        "+0Hz",  // tom
        "padrao" // estilo
    )
    // result é um PyObject - acesse com result.asMap() ou result["ok"].toBoolean()
"""

import asyncio
import posixpath
import re
import tarfile
import threading
from typing import Optional

# ── Bootstrap ─────────────────────────────────────────────────────────────────



def init(files_dir: str, cache_dir: str):
    """
    DEVE ser chamado uma vez antes de qualquer processamento.
    Kotlin chama isso em Application.onCreate() ou MainActivity.onCreate().
    """
    import config_android
    config_android.init(files_dir, cache_dir)
    config_android.reload_config()
    import audio_cache
    # config_android.init() já reaponta audio_cache.CACHE.DIR


def set_gemini_keys(keys_csv: str):
    """Injeta chaves Gemini vindas do armazenamento local do app."""
    import config_android
    config_android.set_gemini_keys(keys_csv)


def set_motor(motor: str):
    """'edge' ou 'gemini' (motores Python)."""
    import config_android
    config_android.set_motor(motor)
    # Persiste na config
    config_android.CONFIG["motor_tts"] = motor
    config_android.salvar_config(config_android.CONFIG)


def set_pronunciations(json_str: str):
    """Injeta o dicionário de pronúncia do usuário ([{"word","spoken"}])."""
    import pronunciation_dict
    pronunciation_dict.configurar(json_str)


def set_config(chave: str, valor):
    """Atualiza um campo de config e persiste."""
    import config_android
    config_android.CONFIG[chave] = valor
    config_android.salvar_config(config_android.CONFIG)


def cancelar():
    """Cancela o processamento em andamento."""
    from core_processor_android import cancelar as _cancelar
    _cancelar()


def cancelar_e_descartar():
    """Cancela o processamento e apaga o job dir ao parar (cancelamento definitivo)."""
    from core_processor_android import cancelar_e_descartar as _cancelar_e_descartar
    _cancelar_e_descartar()


def definir_pausa_termica(ms: int):
    """Define pausa de resfriamento/economia (ms) entre blocos locais da conversão."""
    from core_processor_android import definir_pausa_termica_ms
    definir_pausa_termica_ms(ms)


def atualizar_tamanho_historico(antigo: str, novo: str) -> bool:
    """Depois de comprimir o WAV para AAC, corrige o tamanho da entrada do histórico desta conversão."""
    import config_android
    return config_android.atualizar_tamanho_historico(antigo, novo)


def gerar_previa() -> str:
    """Junta o que já foi gerado do job em andamento em previa.mp3. Devolve o caminho, ou "" se não há
    bloco pronto."""
    from core_processor_android import gerar_previa as _gerar_previa
    return _gerar_previa()


def tem_previa() -> bool:
    """Há trecho pronto para a prévia da conversão em andamento? Mesma regra de gerar_previa, sem juntar o áudio."""
    from core_processor_android import tem_previa as _tem_previa
    return _tem_previa()


def descartar_job(jh: str) -> bool:
    """Apaga o job dir de uma conversão pausada descartada. Recusa hash em formato inválido."""
    from core_processor_android import descartar_job as _descartar_job
    return _descartar_job(jh)


def limpar_cache() -> int:
    """Limpa todo o cache de áudio. Retorna número de arquivos removidos."""
    from audio_cache import CACHE
    return CACHE.clear_all()


def diagnostico_edge() -> dict:
    """Retorna os contadores de rede do Edge TTS para registro técnico de conversão lenta."""
    try:
        from tts import obter_diagnostico_edge
        return obter_diagnostico_edge()
    except Exception:
        return {}


def _contexto_do_idioma(texto: str):
    """Idioma do livro da amostra ou do relatório, quando o texto dá para detectar. Sem detecção não abre
    contexto nenhum: vale o da leitura guiada, como antes."""
    import contextlib
    from text_normalizer import com_idioma_do_livro
    from utils import idioma_do_texto
    idioma = idioma_do_texto(texto or "")
    return com_idioma_do_livro(idioma) if idioma else contextlib.nullcontext()


def preview_voz_sync(voz: str, velocidade: str = "+0%", texto: str = "", estilo: str = "padrao",
                     aplicar_pronuncias: bool = True) -> dict:
    """
    Sintetiza uma frase curta com a voz selecionada para preview (~5s).
    Chame sempre de uma thread de background.

    Retorna {"ok": True, "caminho": str} ou {"ok": False, "erro": str}.
    O arquivo MP3 gerado é temporário - o Kotlin deve deletá-lo após tocar.
    """
    import asyncio
    import os
    import uuid
    import traceback as _tb
    import config_android as _cfg

    if not texto:
        if voz.startswith("en-"):
            texto = (
                "Hello! This is a sample of the selected voice for your audiobook. "
                "I hope you enjoy it!"
            )
        else:
            texto = (
                "Olá! Esta é uma amostra da voz selecionada para o seu audiobook. "
                "Espero que goste!"
            )

    # Mesmo pré-processamento que a conversão faz quando há estilo de narração escolhido.
    if estilo and estilo != "padrao":
        from text_processor import NarrationStyler
        texto = NarrationStyler.apply(texto, estilo)

    saida = os.path.join(_cfg.TEMP_DIR, f"preview_{uuid.uuid4().hex[:8]}.mp3")

    _cfg.SEMAFORO_TTS = None
    loop = asyncio.new_event_loop()
    asyncio.set_event_loop(loop)
    try:
        from tts import converter_tts_auto, limpar_parciais_edge
        # O idioma do texto da amostra vale só para esta síntese (não o da leitura guiada).
        with _contexto_do_idioma(texto):
            ok = loop.run_until_complete(
                converter_tts_auto(texto, voz, saida, velocidade, aplicar_pronuncias=aplicar_pronuncias)
            )
        if ok and os.path.exists(saida) and os.path.getsize(saida) > 500:
            return {"ok": True, "caminho": saida}
        limpar_parciais_edge(saida)
        return {"ok": False, "erro": "Falha ao gerar áudio de amostra"}
    except BaseException as e:
        try:
            from tts import limpar_parciais_edge
            limpar_parciais_edge(saida)
        except Exception:
            pass
        return {"ok": False, "erro": type(e).__name__ + ": " + str(e)}
    finally:
        try:
            from tts import fechar_sessoes_http_do_loop
            loop.run_until_complete(fechar_sessoes_http_do_loop())
        except Exception:
            pass
        loop.close()


def sintetizar_paragrafo_sync(
    texto: str,
    voz: str,
    velocidade: str = "+0%",
    tom: str = "+0Hz",
    motor: str = "edge",
    chave_gemini: str = "",
    request_id: str = "",
    previa_pronuncia: bool = False,
) -> dict:
    """
    Sintetiza um parágrafo de texto de forma síncrona.
    No caminho Edge da leitura guiada, roda em event loop persistente (thread daemon) para
    permitir 2 sínteses em paralelo (prefetch) sem recriar loop/primitivas a cada chamada.
    """
    import asyncio
    import os
    import uuid
    import config_android as _cfg
    from edge_loop_persistente import executar_no_loop_edge
    from tts import com_palavras_edge, converter_tts_auto, limpar_parciais_edge, motor_da_voz
    from velocidade_motores import migrar_voz_kokoro_removida

    saida = os.path.join(_cfg.TEMP_DIR, f"paragrafo_{uuid.uuid4().hex[:8]}.mp3")
    opcoes = {"aplicar_pronuncias": False} if previa_pronuncia else {}
    saida_palavras = f"{saida}.words.json"
    voz_efetiva = migrar_voz_kokoro_removida(voz)
    motor_efetivo = motor_da_voz(voz_efetiva)
    eh_edge_guiada = motor == "edge" and motor_efetivo == "edge"
    eh_gemini_persistente = motor == "gemini" or motor_efetivo == "gemini"

    def _limpar_saida_edge():
        limpar_parciais_edge(saida)
        for alvo in (saida, saida_palavras, f"{saida_palavras}.tmp"):
            if os.path.exists(alvo):
                try:
                    os.remove(alvo)
                except OSError:
                    pass

    if eh_edge_guiada or eh_gemini_persistente:
        opcoes_req = (
            {**opcoes, "motor_override": "gemini", "chaves_gemini": chave_gemini}
            if eh_gemini_persistente
            else opcoes
        )
        palavras: list = []

        async def _sintetizar_persistente():
            try:
                if eh_edge_guiada:
                    with com_palavras_edge(palavras):
                        ok_req = await converter_tts_auto(texto, voz, saida, velocidade, tom, **opcoes_req)
                else:
                    ok_req = await converter_tts_auto(texto, voz, saida, velocidade, tom, **opcoes_req)
                if not ok_req:
                    _limpar_saida_edge()
                return ok_req
            except BaseException:
                _limpar_saida_edge()
                raise

        try:
            ok = executar_no_loop_edge(_sintetizar_persistente, request_id=request_id)
            if ok and os.path.exists(saida) and os.path.getsize(saida) > 500:
                if eh_edge_guiada and palavras:
                    try:
                        import json as _json
                        tmp_palavras = f"{saida_palavras}.tmp"
                        with open(tmp_palavras, "w", encoding="utf-8") as _fp:
                            _json.dump(palavras, _fp, ensure_ascii=False)
                        os.replace(tmp_palavras, saida_palavras)
                    except OSError:
                        pass
                    return {"ok": True, "caminho": saida, "palavras": palavras}
                return {"ok": True, "caminho": saida}
            _limpar_saida_edge()
            return {"ok": False, "erro": "Falha ao gerar áudio do parágrafo"}
        except BaseException as e:
            _limpar_saida_edge()
            return {"ok": False, "erro": type(e).__name__ + ": " + str(e)}

    # Demais motores: mantém fluxo sequencial com loop dedicado sem mutar estado global de conversão.
    loop = asyncio.new_event_loop()
    asyncio.set_event_loop(loop)
    try:
        ok = loop.run_until_complete(
            converter_tts_auto(texto, voz, saida, velocidade, tom, **opcoes)
        )
        if ok and os.path.exists(saida) and os.path.getsize(saida) > 500:
            return {"ok": True, "caminho": saida}
        limpar_parciais_edge(saida)
        if os.path.exists(saida):
            try:
                os.remove(saida)
            except OSError:
                pass
        return {"ok": False, "erro": "Falha ao gerar áudio do parágrafo"}
    except BaseException as e:
        limpar_parciais_edge(saida)
        if os.path.exists(saida):
            try:
                os.remove(saida)
            except OSError:
                pass
        return {"ok": False, "erro": type(e).__name__ + ": " + str(e)}
    finally:
        try:
            from tts import fechar_sessoes_http_do_loop
            loop.run_until_complete(fechar_sessoes_http_do_loop())
        except Exception:
            pass
        loop.close()


def cancelar_paragrafo(request_id: str = "") -> int:
    """Cancela a síntese Edge/Gemini em andamento no loop persistente (ou todas se `request_id` vazio)."""
    from edge_loop_persistente import cancelar_no_loop_edge
    return cancelar_no_loop_edge(request_id=request_id)


def encerrar_loop_edge(timeout: float = 5.0) -> None:
    """Encerra de forma limpa a thread/event loop persistente do Edge TTS."""
    from edge_loop_persistente import encerrar_loop_edge as _encerrar
    _encerrar(timeout=timeout)


# ── Processamento síncrono (para rodar via executor no Kotlin) ────────────────

def extrair_texto_estruturado(caminho_arquivo: str) -> dict:
    """
    Extrai texto estruturado (capítulos + parágrafos) de EPUB, PDF, DOC(X), MOBI,
    AZW3, FB2, HTML, TXT ou MD. Chamado pela ReaderActivity antes de exibir o leitor.

    Retorna:
        {"ok": True, "capitulos": [...], "paragrafos": [...], "total_chars": int}
        {"ok": False, "erro": str}
    """
    import os
    import traceback as _tb

    ext = os.path.splitext(caminho_arquivo)[1].lower()

    try:
        if ext == ".epub":
            return _extrair_epub(caminho_arquivo)
        elif ext == ".pdf":
            return _extrair_pdf(caminho_arquivo)
        elif ext == ".docx":
            return _extrair_docx(caminho_arquivo)
        elif ext == ".doc":
            return _extrair_doc(caminho_arquivo)
        elif ext in (".mobi", ".azw3"):
            return _extrair_mobi(caminho_arquivo)
        elif ext == ".fb2":
            import fb2_extract
            return _extrair_por_blocos(fb2_extract.extrair_blocos, caminho_arquivo)
        elif ext in (".html", ".htm", ".xhtml"):
            import html_extract
            return _extrair_por_blocos(html_extract.extrair_blocos, caminho_arquivo)
        elif ext in (".txt", ".md"):
            return _extrair_txt_md(caminho_arquivo)
        else:
            return {"ok": False, "erro": f"Formato não suportado: {ext}"}
    except Exception as e:
        return {"ok": False, "erro": type(e).__name__ + ": " + str(e) + "\n" + _tb.format_exc()}


def extrair_texto_estruturado_json(caminho_arquivo: str, compacto: bool = False) -> str:
    """
    O mesmo de `extrair_texto_estruturado`, serializado em JSON numa string só. O leitor lia o dicionário
    campo a campo pela ponte Java↔Python (umas 6 chamadas por parágrafo, dezenas de milhares num livro);
    uma string atravessa a ponte de uma vez e o Kotlin a decodifica em milissegundos.
    """
    import json
    dados = extrair_texto_estruturado(caminho_arquivo)
    if compacto and dados.get("ok"):
        # Mesmo formato do cache lido por TextoExtraidoJson. Substitui cada dicionário
        # na própria lista para liberar as chaves e os campos antes de serializar.
        capitulos = dados["capitulos"]
        paragrafos = dados["paragrafos"]
        for i, c in enumerate(capitulos):
            capitulos[i] = (c.get("titulo") or "", c.get("inicio", 0), c.get("fim", 0))
        for i, p in enumerate(paragrafos):
            tipo = p.get("tipo") or "p"
            estilos = p.get("estilos") or []
            if estilos:
                paragrafos[i] = (p["texto"], p["char_offset"], p["capitulo_idx"], tipo, estilos)
            elif tipo != "p":
                paragrafos[i] = (p["texto"], p["char_offset"], p["capitulo_idx"], tipo)
            else:
                paragrafos[i] = (p["texto"], p["char_offset"], p["capitulo_idx"])
        dados = {"c": capitulos, "p": paragrafos, "t": dados["total_chars"]}
    return json.dumps(dados, ensure_ascii=False, separators=(",", ":"))


def _montar_resultado(capitulos_raw, paragrafos_raw):
    """Monta o dicionário de retorno calculando charOffset acumulado."""
    offset = 0
    # Os extratores já criaram uma lista própria de parágrafos. Complete-a sem duplicar os dicionários.
    for p in paragrafos_raw:
        p["char_offset"] = offset
        p.setdefault("capitulo_idx", 0)
        offset += len(p["texto"])
    return {
        "ok": True,
        "capitulos": capitulos_raw,
        "paragrafos": paragrafos_raw,
        "total_chars": offset
    }


class ArquivoSuspeitoError(ValueError):
    """Entrada de EPUB/DOCX recusada por parecer maliciosa (zip bomb, DTD/entidades)."""


_RE_ENTITY = re.compile(rb"<!ENTITY", re.IGNORECASE)
_RE_DOCTYPE = re.compile(rb"<!DOCTYPE", re.IGNORECASE)
# DOCTYPE com subconjunto interno (`<!DOCTYPE x [ ... ]>`). O `<!DOCTYPE html>` simples é
# usado por XHTML de EPUB válido, então no EPUB só o subconjunto interno é recusado.
_RE_DOCTYPE_INTERNO = re.compile(rb"<!DOCTYPE[^>]*\[", re.IGNORECASE)


def _verificar_xml_sem_dtd(dados: bytes, doctype_qualquer: bool) -> None:
    """Recusa `<!ENTITY` e DOCTYPE (qualquer, ou só com subconjunto interno se
    doctype_qualquer=False). Sem isso, entidades internas podem ser expandidas sem limite."""
    if _RE_ENTITY.search(dados):
        raise ArquivoSuspeitoError("XML com declaração <!ENTITY recusado")
    padrao = _RE_DOCTYPE if doctype_qualquer else _RE_DOCTYPE_INTERNO
    if padrao.search(dados):
        raise ArquivoSuspeitoError("XML com DOCTYPE/DTD recusado")


class _LeitorZipSeguro:
    """Lê entradas de um ZipFile com teto por entrada (50 MB) e no total (200 MB).
    O tamanho declarado no cabeçalho é checado antes; a leitura também é limitada, porque o
    cabeçalho pode mentir. Entradas que estouram o teto levantam ArquivoSuspeitoError."""

    LIMITE_ENTRADA = 50 * 1024 * 1024
    LIMITE_TOTAL = 200 * 1024 * 1024

    def __init__(self, zf, doctype_qualquer: bool = False):
        self._zf = zf
        self._doctype_qualquer = doctype_qualquer
        self._lido = 0

    def ler_binario(self, nome: str, limite: Optional[int] = None) -> bytes:
        teto = self.LIMITE_ENTRADA if limite is None else min(limite, self.LIMITE_ENTRADA)
        info = self._zf.getinfo(nome)
        if info.file_size > teto or self._lido + info.file_size > self.LIMITE_TOTAL:
            raise ArquivoSuspeitoError(f"entrada grande demais: {nome}")
        with self._zf.open(info) as f:
            dados = f.read(teto + 1)
        if len(dados) > teto or self._lido + len(dados) > self.LIMITE_TOTAL:
            raise ArquivoSuspeitoError(f"entrada descomprimida grande demais: {nome}")
        self._lido += len(dados)
        return dados

    def ler(self, nome: str) -> bytes:
        dados = self.ler_binario(nome)
        _verificar_xml_sem_dtd(dados, self._doctype_qualquer)
        return dados


_SUFIXOS_XML_EPUB = (".opf", ".ncx", ".xml", ".xhtml", ".html", ".htm")


def verificar_epub_antes_do_ebooklib(caminho: str) -> None:
    """Passa o EPUB inteiro pelo leitor seguro antes de entregá-lo ao ebooklib, que lê todas as
    entradas para a memória e analisa o XML sem esses limites. Valida o tamanho real descomprimido
    em streaming para todas as entradas (evitando ZIP bomb com cabeçalho file_size mentiroso mesmo
    em imagens/fontes/CSS) e recusa DTD/entidades em XML/HTML."""
    import zipfile

    bloco_tam = 64 * 1024
    limite_entrada = _LeitorZipSeguro.LIMITE_ENTRADA
    limite_total = _LeitorZipSeguro.LIMITE_TOTAL

    with zipfile.ZipFile(caminho) as zf:
        declarado_total = 0
        for info in zf.infolist():
            declarado_total += info.file_size
            if info.file_size > limite_entrada or declarado_total > limite_total:
                raise ArquivoSuspeitoError(f"entrada grande demais: {info.filename}")
        lido_total = 0
        for info in zf.infolist():
            eh_xml = info.filename.lower().endswith(_SUFIXOS_XML_EPUB)
            partes = [] if eh_xml else None
            lido_entrada = 0
            with zf.open(info) as f:
                while True:
                    a_ler = min(
                        bloco_tam,
                        limite_entrada - lido_entrada + 1,
                        limite_total - lido_total + 1,
                    )
                    pedaco = f.read(a_ler)
                    if not pedaco:
                        break
                    lido_entrada += len(pedaco)
                    lido_total += len(pedaco)
                    if lido_entrada > limite_entrada or lido_total > limite_total:
                        raise ArquivoSuspeitoError(f"entrada descomprimida grande demais: {info.filename}")
                    if partes is not None:
                        partes.append(pedaco)
            if partes is not None:
                _verificar_xml_sem_dtd(b"".join(partes), False)


def _caminho_no_zip(diretorio: str, href: str) -> str:
    """Caminho dentro do zip a partir do diretório do arquivo que referencia (OPF, NCX, nav) e
    de um href relativo. Resolve `../` e `./`: EPUB com OPF em subpasta usa isso com frequência."""
    bruto = f"{diretorio}/{href}" if diretorio else href
    return posixpath.normpath(bruto).lstrip("/")


def _extrair_toc_epub3(leitor: "_LeitorZipSeguro", nav_path: str) -> dict:
    """Lê o Navigation Document do EPUB3 (`<nav epub:type="toc">`, obrigatório pela spec) e
    devolve capítulos no MESMO formato do NCX ({arquivo_minusculo: [(âncora, título), ...]}) —
    usado quando o EPUB não tem `toc.ncx` (comum em livros gerados por ferramentas modernas,
    ex.: Pandoc, que só produzem o Navigation Document do EPUB3)."""
    from bs4 import BeautifulSoup
    import urllib.parse

    toc_chapters: dict = {}
    try:
        soup = BeautifulSoup(leitor.ler(nav_path), "html.parser")
        nav_dir = nav_path.rsplit("/", 1)[0] if "/" in nav_path else ""
        toc_nav = soup.find("nav", attrs={"epub:type": "toc"}) or soup.find("nav")
        if not toc_nav:
            return toc_chapters
        for a in toc_nav.find_all("a"):
            href = a.get("href", "")
            titulo = a.get_text().strip()
            if not href or not titulo:
                continue
            href_decoded = urllib.parse.unquote(href).replace("\\", "/")
            full = _caminho_no_zip(nav_dir, href_decoded)
            file_path, anchor = full.split("#", 1) if "#" in full else (full, "")
            toc_chapters.setdefault(file_path.lower(), []).append((anchor, titulo))
    except Exception:
        pass
    return toc_chapters


def _chave_ordem_natural(nome: str):
    """Chave de ordenação natural: "ch2" vem antes de "ch10" (números comparados como número)."""
    return [int(p) if p.isdigit() else p for p in re.split(r"(\d+)", nome.lower())]


class _LinhaDeTexto:
    """Linha de texto que imita só o que o laço de parágrafos do EPUB usa de uma tag do
    BeautifulSoup (`get`, `find_all`, `get_text`). Usada quando o arquivo não tem <p>, <blockquote>
    nem <div> folha (texto solto no <body>, <br>, <span>…). `id_` é o id de um bloco simples
    (<div id=...>) que contém esta linha, para o casamento com âncoras do TOC."""

    def __init__(self, texto: str, id_: str = None):
        self._texto = texto
        self._id = id_

    def get(self, _nome, padrao=None):
        return self._id if (_nome == "id" and self._id) else padrao

    def find_all(self, *_args, **_kwargs):
        return []

    def get_text(self) -> str:
        return self._texto


_TAGS_DE_BLOCO = [
    "div", "section", "article", "aside", "header", "footer", "h1", "h2", "h3", "h4", "h5",
    "h6", "li", "ul", "ol", "table", "tr", "td", "th", "caption", "dt", "dd", "hr",
]
_RE_ID_SIMPLES = re.compile(r"^[A-Za-z0-9_.:-]+$")
_MARCA_ID = "\x01"  # delimita o id de bloco embutido no texto (nunca aparece em livro)
_FIM_MARCA_ID = "\x02"


def _blocos_de_texto_do_body(body) -> list:
    """Quebra em blocos o texto de um <body> que não tem <p> nem <blockquote>.

    Se as <div> folha cobrem todas as palavras do body, cada uma vira um bloco (comportamento
    anterior). Senão há texto solto no body ou entre <div> aninhadas: então o texto é quebrado
    em linhas nas fronteiras de <br> e de blocos, sem perder nada."""
    folhas = [
        d for d in body.find_all("div")
        if not d.find(["div", "p", "blockquote"]) and d.get_text().strip()
    ]
    palavras_total = len(body.get_text().split())
    palavras_folhas = sum(len(d.get_text().split()) for d in folhas)
    if folhas and palavras_folhas >= palavras_total:
        return folhas

    for br in body.find_all("br"):
        br.replace_with("\n")
    for tag in body.find_all(_TAGS_DE_BLOCO):
        id_bloco = tag.get("id")
        if id_bloco and _RE_ID_SIMPLES.match(id_bloco):
            # Marca o id logo antes do bloco; a linha seguinte herda o id (ver abaixo).
            tag.insert_before(f"\n{_MARCA_ID}{id_bloco}{_FIM_MARCA_ID}")
        tag.insert_before("\n")
        tag.insert_after("\n")

    blocos = []
    id_pendente = None
    for linha in body.get_text().splitlines():
        if _MARCA_ID in linha:
            antes, _, resto = linha.partition(_MARCA_ID)
            id_pendente, _, depois = resto.partition(_FIM_MARCA_ID)
            linha = antes + depois
        linha = linha.strip()
        if not linha:
            continue
        blocos.append(_LinhaDeTexto(linha, id_pendente))
        id_pendente = None
    return blocos


_RE_ROMANO_SOLTO = re.compile(r"[IVXLCDM]{1,7}[.)]?")


def _eh_texto_narravel(texto: str) -> bool:
    """Parágrafo que vale narrar. Antes era só `len > 3`, que descartava falas curtas reais ("Oi.", "Ah!", "Não",
    "É."). Agora basta ter letra; continuam fora os separadores sem letra ("***", "—") e o numeral romano solto
    ("II", "IV."), que é marca de seção e não fala."""
    if len(texto) > 3:
        return True
    if not any(c.isalpha() for c in texto):
        return False
    return not _RE_ROMANO_SOLTO.fullmatch(texto)


def _abrir_capitulo_epub(capitulos_raw: list, paragrafos_raw: list, titulo: str) -> int:
    """Abre um capítulo no parágrafo atual e devolve o índice dele. Se o capítulo anterior ainda não tem nenhum
    parágrafo (ex.: "Parte 1" seguido de "Capítulo 1", ou duas âncoras antes do mesmo parágrafo), junta os dois
    títulos em vez de deixar um capítulo vazio na navegação."""
    inicio = len(paragrafos_raw)
    if capitulos_raw:
        ultimo = capitulos_raw[-1]
        ultimo_idx = len(capitulos_raw) - 1
        sem_paragrafo = ultimo["inicio"] == inicio and (
            not paragrafos_raw or paragrafos_raw[-1].get("capitulo_idx") != ultimo_idx
        )
        if sem_paragrafo:
            if titulo and titulo != ultimo["titulo"]:
                ultimo["titulo"] = f"{ultimo['titulo']}: {titulo}"
            return ultimo_idx
    capitulos_raw.append({"titulo": titulo, "inicio": inicio, "fim": inicio})
    return len(capitulos_raw) - 1


def _posicoes_no_documento(soup) -> dict:
    """Posição de cada tag na ordem do documento (id do objeto -> índice)."""
    from bs4 import Tag
    posicoes = {}
    for i, el in enumerate(soup.descendants):
        if isinstance(el, Tag):
            posicoes[id(el)] = i
    return posicoes


def _fim_no_documento(bloco, posicoes: dict):
    """Posição da última tag dentro de [bloco] (ou dele mesmo), ou None se o bloco não é uma tag da árvore."""
    from bs4 import Tag
    if not isinstance(bloco, Tag) or id(bloco) not in posicoes:
        return None
    ultimo = bloco
    for el in bloco.descendants:
        if isinstance(el, Tag):
            ultimo = el
    return posicoes.get(id(ultimo), posicoes[id(bloco)])


def _headings_em_ordem(headings, posicoes: dict) -> list:
    """[(posição, chave, título)] dos headings com texto, no mesmo formato de _ancoras_em_ordem."""
    marcas = []
    for h in headings:
        titulo = " ".join(h.get_text().split())
        if titulo and id(h) in posicoes:
            marcas.append((posicoes[id(h)], f"heading:{id(h)}", titulo))
    return marcas


def _ancoras_em_ordem(soup, anchors_to_titles: dict) -> list:
    """[(posição, chave, título)] das âncoras do TOC achadas no arquivo (por `id` em qualquer tag, ou `name` em <a>), na
    ordem do documento. Cada âncora conta uma vez."""
    from bs4 import Tag
    achadas = []
    vistas = set()
    for i, el in enumerate(soup.descendants):
        if not isinstance(el, Tag):
            continue
        for chave in (el.get("id"), el.get("name") if el.name == "a" else None):
            if chave and chave in anchors_to_titles and chave not in vistas:
                vistas.add(chave)
                achadas.append((i, chave, anchors_to_titles[chave]))
    return achadas


def _extrair_epub(caminho: str) -> dict:
    from bs4 import BeautifulSoup
    from narration_normalizer import eh_apenas_numeros, remover_digitos_isolados
    import zipfile, re, urllib.parse

    capitulos_raw = []
    paragrafos_raw = []
    cap_idx = 0

    try:
        zf_ctx = zipfile.ZipFile(caminho)
    except zipfile.BadZipFile as e:
        return {"ok": False, "erro": f"invalido: arquivo EPUB corrompido ou não é um ZIP ({e})"}

    with zf_ctx as zf:
        leitor = _LeitorZipSeguro(zf)
        nomes_zip = set(zf.namelist())
        namelist_lower = {n.lower(): n for n in zf.namelist()}

        # 1. Parse NCX (EPUB2) first to get reliable TOC chapters mapped to files and anchors
        ncx_path = next((n for n in zf.namelist() if n.lower().endswith(".ncx")), None)
        toc_chapters = {}
        if ncx_path:
            try:
                ncx_soup = BeautifulSoup(leitor.ler(ncx_path), "html.parser")
                ncx_dir = ncx_path.rsplit("/", 1)[0] if "/" in ncx_path else ""
                for np in ncx_soup.find_all("navpoint"):
                    # recursive=False: um navPoint pai sem <content> próprio não pode pegar
                    # o título/conteúdo do filho aninhado.
                    nav_label = np.find("navlabel", recursive=False)
                    content_tag = np.find("content", recursive=False)
                    if nav_label and content_tag:
                        title = nav_label.get_text().strip()
                        src = content_tag.get("src", "")
                        if title and src:
                            src_decoded = urllib.parse.unquote(src).replace("\\", "/")
                            src_full = _caminho_no_zip(ncx_dir, src_decoded)
                            if "#" in src_full:
                                file_path, anchor = src_full.split("#", 1)
                            else:
                                file_path, anchor = src_full, ""
                            file_path = file_path.lower()
                            toc_chapters.setdefault(file_path, []).append((anchor, title))
            except Exception:
                pass

        # 2. Descobre a ordem de leitura via OPF (spine) + localiza o item de navegação
        # EPUB3 (properties="nav") pra usar como fallback do passo 3 abaixo.
        opf_path = None
        for name in zf.namelist():
            if name.lower().endswith(".opf"):
                opf_path = name
                break

        items_in_order = []
        nav_full_path = None
        if opf_path:
            try:
                soup = BeautifulSoup(leitor.ler(opf_path), "html.parser")
                item_map = {}
                basedir = opf_path.rsplit("/", 1)[0] if "/" in opf_path else ""
                for item in soup.find_all("item"):
                    href = item.get("href", "")
                    href = urllib.parse.unquote(href).replace("\\", "/")
                    item_id = item.get("id", "")
                    item_map[item_id] = href
                    if "nav" in (item.get("properties", "") or "").split():
                        nav_full_path = _caminho_no_zip(basedir, href)

                for ref in soup.find_all("itemref"):
                    idref = ref.get("idref", "")
                    href = item_map.get(idref, "")
                    if not href:
                        continue
                    full = _caminho_no_zip(basedir, href)

                    if full in nomes_zip:
                        items_in_order.append(full)
                    elif full.lower() in namelist_lower:
                        items_in_order.append(namelist_lower[full.lower()])
            except Exception:
                pass
            # Spine repetido ou com a mesma entrada duas vezes não pode duplicar o capítulo.
            items_in_order = list(dict.fromkeys(items_in_order))

        if not items_in_order:
            # Sem OPF/spine utilizável: todo HTML do zip, na ordem do nome (não a do arquivo).
            items_in_order = sorted(
                {n for n in zf.namelist() if n.lower().endswith((".xhtml", ".html", ".htm"))},
                key=_chave_ordem_natural,
            )

        # 3. EPUB3 sem toc.ncx (comum em livros sem o legado EPUB2): usa o Navigation Document
        # como fonte do TOC em vez de cair direto na heurística de headings h1/h2/h3 abaixo.
        if not toc_chapters and nav_full_path:
            nav_path = namelist_lower.get(nav_full_path.lower())
            if nav_path:
                toc_chapters = _extrair_toc_epub3(leitor, nav_path)

        for item_path in items_in_order:
            try:
                content = leitor.ler(item_path)
                soup = BeautifulSoup(content, "html.parser")
            except Exception:
                continue

            item_path_lower = item_path.lower()
            file_chapters = toc_chapters.get(item_path_lower, [])
            # Âncora vazia OU igual ao id da própria <body> = "início do arquivo" (calibre e
            # outras ferramentas costumam gerar `<content src="arquivo.html#ID-DO-BODY">`
            # apontando pro id da tag <body> em vez de deixar a âncora vazia — sem esse
            # casamento, o capítulo nunca encontra onde começar e é descartado silenciosamente).
            body_tag = soup.find("body")
            body_id = body_tag.get("id") if body_tag else None
            anchors_to_titles = {
                anchor: title for anchor, title in file_chapters
                if anchor and anchor != body_id
            }
            start_title = next(
                (title for anchor, title in file_chapters if not anchor or anchor == body_id),
                None
            )

            if start_title:
                cap_idx = _abrir_capitulo_epub(capitulos_raw, paragrafos_raw, start_title)

            # Só sintetiza capítulo a partir de heading (h1/h2/h3) quando o livro INTEIRO não
            # tem TOC curado (NCX/nav.xhtml) — nunca pra preencher arquivos fora do TOC de um
            # livro que TEM um curado. Livros reais costumam ter páginas fora do TOC que não são
            # capítulos (ex.: anúncio de "outros títulos" da editora, com <h2> pro nome de CADA
            # livro anunciado) — tratar heading nelas como capítulo novo quebra a navegação com
            # entradas falsas. Sem TOC nenhum, headings continuam sendo a única fonte disponível.
            # Os headings entram como marcas na ordem do documento (abaixo, junto com as âncoras): cada um abre o capítulo
            # no parágrafo que vem depois dele, e não todos no início do arquivo.
            headings = soup.find_all(["h1", "h2", "h3"]) if not toc_chapters else []

            # Parse blockquotes too, since calibre sometimes uses blockquote for standard paragraphs
            paras = soup.find_all(["p", "blockquote"])
            tem_p_normal = any(getattr(el, "name", None) == "p" for el in paras)
            if not paras:
                body = soup.find("body")
                if body:
                    paras = _blocos_de_texto_do_body(body)

            # Âncoras do TOC em qualquer elemento (h1/h2/div/section/span, não só <p> ou <a> dentro dele), na ordem do
            # documento: cada uma abre o capítulo no primeiro parágrafo que termina depois dela.
            ancoras = _ancoras_em_ordem(soup, anchors_to_titles) if anchors_to_titles else []
            posicoes = _posicoes_no_documento(soup) if (ancoras or headings) else {}
            if headings:
                ancoras = sorted(ancoras + _headings_em_ordem(headings, posicoes))
            proxima_ancora = 0
            usadas = set()

            for p in paras:
                if ancoras:
                    fim_do_p = _fim_no_documento(p, posicoes)
                    if fim_do_p is not None:
                        while proxima_ancora < len(ancoras) and ancoras[proxima_ancora][0] <= fim_do_p:
                            _, chave, titulo = ancoras[proxima_ancora]
                            proxima_ancora += 1
                            if chave in usadas:
                                continue
                            usadas.add(chave)
                            cap_idx = _abrir_capitulo_epub(capitulos_raw, paragrafos_raw, titulo)
                    else:
                        # Linha de texto solto (body sem <p>): não está na árvore. Headings entram no início do arquivo
                        # (como antes) e as âncoras casam pelo id herdado do bloco.
                        for _, chave, titulo in ancoras:
                            if chave.startswith("heading:") and chave not in usadas:
                                usadas.add(chave)
                                cap_idx = _abrir_capitulo_epub(capitulos_raw, paragrafos_raw, titulo)
                        p_id = p.get("id")
                        if p_id in anchors_to_titles and p_id not in usadas:
                            usadas.add(p_id)
                            cap_idx = _abrir_capitulo_epub(capitulos_raw, paragrafos_raw, anchors_to_titles[p_id])

                from formatacao_texto import extrair_texto_e_estilos_html, inferir_tipo_bloco
                texto_bruto, estilos_inline = extrair_texto_e_estilos_html(p)
                # Ruído numérico (número de página solto ou separador decorativo remanescente
                # de conversão PDF→EPUB, ex.: "6 9 6" repetido centenas de vezes em vez de um
                # glifo decorativo) nunca é narração. Acontece tanto como parágrafo INTEIRO
                # (eh_apenas_numeros, descartado abaixo) quanto GRUDADO em prosa real do mesmo
                # <p> (remover_digitos_isolados, ex.: "...exclamou, 6 9 6 elevando a voz...") —
                # remove o segundo caso ANTES de decidir se o que sobrou ainda é narração.
                texto = " ".join(remover_digitos_isolados(texto_bruto).split())
                if texto != texto_bruto:
                    estilos_inline = []
                if _eh_texto_narravel(texto) and not eh_apenas_numeros(texto):
                    tag_nome = getattr(p, "name", "") or ""
                    # Calibre às vezes usa <blockquote> para o livro inteiro; só marca citação se há <p>.
                    if tag_nome == "blockquote" and not tem_p_normal:
                        tag_nome = "p"
                    classes_tag = (p.get("class") or []) if hasattr(p, "get") else []
                    tipo_bloco = inferir_tipo_bloco(texto, tag_nome=tag_nome, classes=classes_tag)
                    entrada = {"texto": texto, "capitulo_idx": cap_idx}
                    if tipo_bloco != "p":
                        entrada["tipo"] = tipo_bloco
                    if estilos_inline:
                        entrada["estilos"] = estilos_inline
                    paragrafos_raw.append(entrada)
                    if capitulos_raw:
                        capitulos_raw[-1]["fim"] = len(paragrafos_raw) - 1

    # EPUB com TOC "curado" mas DEGENERADO (ex.: NCX com um único navpoint genérico
    # "Start" apontando pro primeiro arquivo — calibre gera isso quando o original não
    # tinha marcação de capítulo real, comum em conversões de PDF) — sem isso, o livro
    # inteiro vira 1 "capítulo" só e a navegação/leitura guiada não tem por onde se guiar.
    # Só entra quando a extração por TOC/heading não achou nada além de 1 capítulo (nunca
    # sobrepõe um TOC curado de verdade — mesmo cuidado do bloco de headings acima) e
    # reaproveita a heurística textual já usada por PDF/DOCX/TXT (_titulo_capitulo_textual),
    # e não descarta parágrafo curto — reclassifica os parágrafos já extraídos no lugar, sem
    # perder nenhuma narração.
    if len(capitulos_raw) <= 1 and paragrafos_raw:
        capitulos_textuais = _recapitular_por_titulo_textual(paragrafos_raw)
        if len(capitulos_textuais) > 1:
            capitulos_raw = capitulos_textuais

    if not capitulos_raw and paragrafos_raw:
        capitulos_raw = [{"titulo": "Texto completo", "inicio": 0, "fim": len(paragrafos_raw) - 1}]

    if not paragrafos_raw:
        return {"ok": False, "erro": "vazio"}

    return _montar_resultado(capitulos_raw, paragrafos_raw)


def _extrair_pdf(caminho: str) -> dict:
    from utils import MENSAGEM_PDF_ESCANEADO, erro_pdf_legivel

    pypdf_result = _extrair_pdf_fallback(caminho)
    if pypdf_result.get("ok"):
        return pypdf_result

    try:
        from pdfminer.high_level import extract_pages
        from pdfminer.layout import LTTextBox
    except ImportError:
        # Sem pdfminer: fica com o resultado do pypdf (vazio → mensagem de escaneado)
        return pypdf_result

    try:
        from formatacao_texto import limpar_cabecalhos_rodapes_pdf
        paginas_brutas = []
        for page_layout in extract_pages(caminho):
            linhas_pagina = []
            for element in page_layout:
                if isinstance(element, LTTextBox):
                    texto = " ".join(element.get_text().split())
                    if texto:
                        linhas_pagina.append(texto)
            paginas_brutas.append(linhas_pagina)
        paginas_limpas = limpar_cabecalhos_rodapes_pdf(paginas_brutas)
        paragrafos = []
        for numero_pagina, linhas in enumerate(paginas_limpas):
            for texto in linhas:
                if texto and re.search(r"[^\W\d_]", texto):
                    paragrafos.append({"texto": texto, "pagina": numero_pagina})
    except Exception as e:
        return {"ok": False, "erro": erro_pdf_legivel(e)}

    if not paragrafos:
        return {"ok": False, "erro": MENSAGEM_PDF_ESCANEADO}

    # Mesma ordem de capítulos do caminho pypdf (ver _capitulos_pdf); pdfminer não traz sumário aqui.
    return _capitulos_pdf(paragrafos, [])


def _extrair_pdf_fallback(caminho: str) -> dict:
    """Extrator do pypdf (modo layout, ver pdf_extract): parágrafos com a página em que começam e capítulos
    pelo sumário do PDF, pelos títulos no texto ou por página."""
    from utils import MENSAGEM_PDF_ESCANEADO, erro_pdf_legivel
    import pdf_extract

    try:
        from pypdf import PdfReader

        reader = PdfReader(caminho)
        paragrafos = pdf_extract.paragrafos_do_pdf(pdf_extract.texto_das_paginas(reader.pages))
        if not paragrafos:
            return {"ok": False, "erro": MENSAGEM_PDF_ESCANEADO}
        return _capitulos_pdf(paragrafos, _sumario_pdf(reader, len(reader.pages)))
    except Exception as e:
        return {"ok": False, "erro": erro_pdf_legivel(e)}


def _sumario_pdf(reader, total_paginas: int) -> list:
    """Entradas do sumário do PDF como (título, página 0-based); lista vazia se não houver sumário."""
    entradas = []

    def percorrer(itens):
        for item in itens:
            if isinstance(item, list):
                percorrer(item)
                continue
            titulo = " ".join(str(getattr(item, "title", "") or "").split())
            try:
                pagina = reader.get_destination_page_number(item)
            except Exception:
                pagina = -1
            if titulo and 0 <= pagina < total_paginas:
                entradas.append((titulo, pagina))

    try:
        percorrer(reader.outline)
    except Exception:
        return []
    return entradas


def _capitulos_pdf(paragrafos: list, sumario: list) -> dict:
    """Capítulos do PDF, nesta ordem: sumário (duas entradas válidas ou mais), títulos de capítulo no
    texto e, só então, "Página N" (o parágrafo pertence à página em que começa). Paragrafos: dicts com
    "texto" e "pagina" (0-based)."""
    if len(sumario) >= 2:
        inicios = _inicios_pelo_sumario(paragrafos, sumario)
        # Entradas todas na mesma página não separam capítulo: cai nos títulos do texto.
        if len(inicios) >= 2:
            return _montar_por_inicios(paragrafos, inicios)
    estruturado = _capitulos_por_titulos(paragrafos)
    if estruturado is not None:
        return estruturado
    return _capitulos_por_pagina(paragrafos)


def _inicios_pelo_sumario(paragrafos: list, sumario: list) -> list:
    """(índice do primeiro parágrafo, título) de cada entrada do sumário, na ordem do livro."""
    inicios = []
    inicio = 0
    for titulo, pagina in sorted(sumario, key=lambda entrada: entrada[1]):
        while inicio < len(paragrafos) and paragrafos[inicio]["pagina"] < pagina:
            inicio += 1
        if inicio == len(paragrafos):
            break
        if not inicios or inicios[-1][0] != inicio:
            inicios.append((inicio, titulo))
    return inicios


def _montar_por_inicios(paragrafos: list, inicios: list) -> dict:
    """Capítulos a partir de onde cada um começa; o que vem antes do primeiro vira "Introducao"."""
    if inicios[0][0] > 0:
        inicios = [(0, "Introducao")] + inicios
    capitulos = [{"titulo": titulo, "inicio": inicio, "fim": inicio} for inicio, titulo in inicios]
    saida = []
    cap_idx = 0
    for i, paragrafo in enumerate(paragrafos):
        while cap_idx + 1 < len(inicios) and inicios[cap_idx + 1][0] <= i:
            cap_idx += 1
        saida.append({"texto": paragrafo["texto"], "capitulo_idx": cap_idx})
        capitulos[cap_idx]["fim"] = i
    return _montar_resultado(capitulos, saida)


def _capitulos_por_titulos(paragrafos: list):
    """Capítulos pelos títulos textuais (_titulo_capitulo_textual); None quando o texto não tem nenhum.
    Diferente dos TXT, parágrafo curto (diálogo) não é descartado."""
    capitulos = []
    saida = []
    cap_idx = 0
    encontrou_titulo = False
    for paragrafo in paragrafos:
        texto = paragrafo["texto"]
        titulo = _titulo_capitulo_textual(texto)
        if titulo:
            encontrou_titulo = True
            capitulos.append({"titulo": titulo, "inicio": len(saida), "fim": len(saida)})
            cap_idx = len(capitulos) - 1
            saida.append({"texto": titulo, "capitulo_idx": cap_idx})
        else:
            if not capitulos:
                capitulos.append({"titulo": "Introducao", "inicio": 0, "fim": 0})
            saida.append({"texto": texto, "capitulo_idx": cap_idx})
        capitulos[-1]["fim"] = len(saida) - 1

    if not encontrou_titulo:
        return None
    return _montar_resultado(capitulos, saida)


def _capitulos_por_pagina(paragrafos: list) -> dict:
    """Um capítulo "Página N" por página que tem parágrafos."""
    capitulos = []
    saida = []
    pagina_atual = None
    for paragrafo in paragrafos:
        if paragrafo["pagina"] != pagina_atual:
            pagina_atual = paragrafo["pagina"]
            capitulos.append({"titulo": f"Página {pagina_atual + 1}", "inicio": len(saida), "fim": len(saida)})
        saida.append({"texto": paragrafo["texto"], "capitulo_idx": len(capitulos) - 1})
        capitulos[-1]["fim"] = len(saida) - 1
    return _montar_resultado(capitulos, saida)


_RE_NOME_ESTILO_TITULO = re.compile(
    r"^(heading|t[ií]tulo|[üu]berschrift|titre|encabezado|titolo)\s*\d", re.IGNORECASE
)
_RE_ID_ESTILO_TITULO = re.compile(
    r"^(heading|t[ií]tulo|ttulo|titulo|berschrift|titre)\d*$", re.IGNORECASE
)


def _paragrafos_docx(caminho: str) -> list:
    """Lê todos os parágrafos de um DOCX, inclusive os de tabelas, listas, hyperlinks e caixas de
    texto (uma vez só, mesmo quando a caixa vem em mc:AlternateContent). Quebras de linha viram
    espaço. Devolve lista de (texto, eh_titulo); títulos são detectados pelo nome do estilo no
    styles.xml (funciona em qualquer idioma do Word), pelo id do estilo e pelo nível de contorno.
    Lança ValueError('invalido: ...') se o arquivo não for um DOCX legível."""
    import zipfile
    import xml.etree.ElementTree as ET

    W = "{http://schemas.openxmlformats.org/wordprocessingml/2006/main}"
    MC = "{http://schemas.openxmlformats.org/markup-compatibility/2006}"

    try:
        zf_ctx = zipfile.ZipFile(caminho)
    except zipfile.BadZipFile as e:
        raise ValueError(f"invalido: arquivo DOCX corrompido ou não é um ZIP ({e})") from e

    with zf_ctx as zf:
        if "word/document.xml" not in zf.namelist():
            raise ValueError("invalido: DOCX sem word/document.xml")
        # DOCX legítimo nunca tem DOCTYPE: recusa qualquer um (zip bomb/entidades) e o teto.
        leitor = _LeitorZipSeguro(zf, doctype_qualquer=True)
        tree = ET.fromstring(leitor.ler("word/document.xml"))
        estilos_titulo = set()
        if "word/styles.xml" in zf.namelist():
            estilos_xml = ET.fromstring(leitor.ler("word/styles.xml"))
            for st in estilos_xml.iter(f"{W}style"):
                sid = st.get(f"{W}styleId", "")
                nome_el = st.find(f"{W}name")
                nome = nome_el.get(f"{W}val", "") if nome_el is not None else ""
                nivel = st.find(f"{W}pPr/{W}outlineLvl")
                if (
                    _RE_NOME_ESTILO_TITULO.match(nome)
                    or _RE_ID_ESTILO_TITULO.match(sid)
                    or (nivel is not None and nivel.get(f"{W}val", "9") != "9")
                ):
                    estilos_titulo.add(sid)

    # Parágrafos dentro do ramo mc:Fallback repetem os de mc:Choice (caixa de texto em dobro).
    ignorados = set()
    for fallback in tree.iter(f"{MC}Fallback"):
        for p in fallback.iter(f"{W}p"):
            ignorados.add(id(p))

    def texto_do_paragrafo(p) -> str:
        partes = []

        def caminhar(el):
            for filho in el:
                if filho.tag in (f"{W}p", f"{W}txbxContent"):
                    continue  # caixa de texto tem parágrafos próprios, lidos à parte
                if filho.tag == f"{W}t":
                    partes.append(filho.text or "")
                elif filho.tag in (f"{W}br", f"{W}cr", f"{W}tab"):
                    partes.append(" ")
                else:
                    caminhar(filho)

        caminhar(p)
        return " ".join("".join(partes).split())

    resultado = []
    for p in tree.iter(f"{W}p"):
        if id(p) in ignorados:
            continue
        texto = texto_do_paragrafo(p)
        if not texto:
            continue
        style_tag = p.find(f"{W}pPr/{W}pStyle")
        style_val = style_tag.get(f"{W}val", "") if style_tag is not None else ""
        nivel = p.find(f"{W}pPr/{W}outlineLvl")
        eh_titulo = (
            style_val in estilos_titulo
            or _RE_ID_ESTILO_TITULO.match(style_val) is not None
            or "heading" in style_val.lower()
            or style_val in ("1", "2")
            or (nivel is not None and nivel.get(f"{W}val", "9") != "9")
        )
        resultado.append((texto, eh_titulo))
    return resultado


def _extrair_docx(caminho: str) -> dict:
    try:
        paragrafos_lidos = _paragrafos_docx(caminho)
    except ValueError as e:
        return {"ok": False, "erro": str(e)}

    return _estrutura_docx(paragrafos_lidos)


def _estrutura_docx(paragrafos_lidos: list) -> dict:
    capitulos_raw = []
    paragrafos_raw = []
    cap_idx = 0
    for texto, eh_titulo in paragrafos_lidos:
        if eh_titulo:
            capitulos_raw.append({
                "titulo": texto,
                "inicio": len(paragrafos_raw),
                "fim": len(paragrafos_raw)
            })
            cap_idx = len(capitulos_raw) - 1
        elif len(texto) > 20:
            paragrafos_raw.append({"texto": texto, "capitulo_idx": cap_idx})
            if capitulos_raw:
                capitulos_raw[-1]["fim"] = len(paragrafos_raw) - 1

    if not capitulos_raw and paragrafos_raw:
        capitulos_raw = [{"titulo": "Documento", "inicio": 0, "fim": len(paragrafos_raw) - 1}]

    if not paragrafos_raw:
        return {"ok": False, "erro": "vazio"}

    return _montar_resultado(capitulos_raw, paragrafos_raw)


def _extrair_por_blocos(extrair_blocos, caminho: str) -> dict:
    """FB2 e HTML: cada bloco é um parágrafo (título incluído), o mesmo texto que a conversão narra."""
    try:
        blocos = extrair_blocos(caminho)
    except ValueError as e:
        return {"ok": False, "erro": str(e)}

    return _estrutura_dos_blocos(blocos)


def _estrutura_dos_blocos(blocos: list) -> dict:
    from formatacao_texto import inferir_tipo_bloco
    capitulos_raw = []
    paragrafos_raw = []
    for texto, eh_titulo in blocos:
        if eh_titulo:
            # O que vem antes do primeiro título entra no primeiro capítulo.
            inicio = len(paragrafos_raw) if capitulos_raw else 0
            capitulos_raw.append({"titulo": texto, "inicio": inicio, "fim": inicio})
        tipo_bloco = inferir_tipo_bloco(texto, eh_titulo=eh_titulo)
        entrada = {"texto": texto, "capitulo_idx": max(len(capitulos_raw) - 1, 0)}
        if tipo_bloco != "p":
            entrada["tipo"] = tipo_bloco
        paragrafos_raw.append(entrada)
        if capitulos_raw:
            capitulos_raw[-1]["fim"] = len(paragrafos_raw) - 1

    if not capitulos_raw:
        capitulos_raw = [{"titulo": "Documento", "inicio": 0, "fim": len(paragrafos_raw) - 1}]
    return _montar_resultado(capitulos_raw, paragrafos_raw)


def _titulo_capitulo_textual(linha: str):
    """Return a chapter title when a plain-text line is structurally unambiguous."""
    import re
    titulo = linha.strip()
    if not titulo or len(titulo) > 100:
        return None
    padroes = (
        r"^(cap[i\u00ed]tulo|chapter|parte|part|livro|book)\s+([0-9]+|[ivxlcdm]+|one|two|three|first|second|primeiro|segundo)(?:\b.*)?$",
        r"^([ivxlcdm]+|\d+)[.)]\s*(?:[A-Z\u00c0-\u00dc].*)?$",
    )
    return titulo if any(re.match(p, titulo, re.IGNORECASE) for p in padroes) else None


def _recapitular_por_titulo_textual(paragrafos_raw):
    """Reclassifica capitulo_idx dos parágrafos JÁ EXTRAÍDOS de um EPUB usando marcadores
    de capítulo em texto puro (`_titulo_capitulo_textual`) — usado quando o TOC/heading do
    livro não rendeu capítulos de verdade (ver chamada em `_extrair_epub`). Não filtra por
    tamanho de parágrafo (como `_capitulos_por_titulos` do PDF): esta função só reatribui
    capitulo_idx nos dicts existentes (mutação in-place), preservando toda a narração já
    extraída (diálogos curtos incluídos)."""
    capitulos = []
    cap_idx = 0
    for i, paragrafo in enumerate(paragrafos_raw):
        titulo = _titulo_capitulo_textual(paragrafo["texto"])
        if titulo:
            capitulos.append({"titulo": titulo, "inicio": i, "fim": i})
            cap_idx = len(capitulos) - 1
        paragrafo["capitulo_idx"] = cap_idx
        if capitulos:
            capitulos[-1]["fim"] = i
    return capitulos


def _estruturar_texto_plano(conteudo: str) -> dict:
    """Divide um texto plano (sem marcação de capítulos além de headings
    Markdown/heurística textual) em capítulos/parágrafos. Usada por TXT/MD,
    DOC (após extração binária) e MOBI antigo (após extração de HTML)."""
    import re

    linhas = conteudo.splitlines()
    capitulos_raw = []
    paragrafos_raw = []
    cap_idx = 0
    buffer = []

    def flush_buffer():
        nonlocal buffer
        texto = " ".join(buffer).strip()
        if len(texto) > 20:
            paragrafos_raw.append({"texto": texto, "capitulo_idx": cap_idx})
            if capitulos_raw:
                capitulos_raw[-1]["fim"] = len(paragrafos_raw) - 1
        buffer = []

    for linha in linhas:
        stripped = linha.strip()
        # Detecta heading Markdown
        heading_match = re.match(r"^(#{1,3})\s+(.+)", stripped)
        divisor = stripped in ("---", "===", "***")

        titulo_textual = _titulo_capitulo_textual(stripped)
        if heading_match or titulo_textual:
            flush_buffer()
            titulo = heading_match.group(2).strip() if heading_match else titulo_textual
            capitulos_raw.append({
                "titulo": titulo,
                "inicio": len(paragrafos_raw),
                "fim": len(paragrafos_raw)
            })
            cap_idx = len(capitulos_raw) - 1
            tipo_titulo = "h2" if heading_match and len(heading_match.group(1)) >= 3 else "h1"
            paragrafos_raw.append({"texto": titulo, "capitulo_idx": cap_idx, "tipo": tipo_titulo})
        elif divisor:
            flush_buffer()
        elif stripped == "":
            flush_buffer()
        else:
            buffer.append(stripped)

    flush_buffer()

    if not capitulos_raw and paragrafos_raw:
        capitulos_raw = [{"titulo": "Texto completo", "inicio": 0, "fim": len(paragrafos_raw) - 1}]

    if not paragrafos_raw:
        return {"ok": False, "erro": "vazio"}

    return _montar_resultado(capitulos_raw, paragrafos_raw)


def _extrair_txt_md(caminho: str) -> dict:
    from utils import decodificar_texto_bruto

    try:
        with open(caminho, "rb") as f:
            conteudo = decodificar_texto_bruto(f.read())
    except Exception as e:
        return {"ok": False, "erro": f"encoding: não foi possível ler o texto ({e})"}

    return _estruturar_texto_plano(conteudo)


def _extrair_doc(caminho: str) -> dict:
    import doc_extract

    try:
        conteudo = doc_extract.extrair_texto_doc(caminho)
    except doc_extract.DocParseError as e:
        return {"ok": False, "erro": str(e)}

    return _estruturar_texto_plano(conteudo)


def _extrair_mobi(caminho: str) -> dict:
    import shutil

    import mobi_extract

    try:
        kind, path, tempdir = mobi_extract.desempacotar(caminho)
    except mobi_extract.MobiParseError as e:
        return {"ok": False, "erro": str(e)}

    try:
        if kind == "epub":
            return _extrair_epub(path)
        if kind == "pdf":
            return _extrair_pdf(path)
        # kind == "html": Mobipocket antigo (KF7 puro), sem equivalente EPUB
        from bs4 import BeautifulSoup
        with open(path, "r", encoding="utf-8", errors="ignore") as f:
            soup = BeautifulSoup(f.read(), "html.parser")
        for tag in soup(["script", "style"]):
            tag.decompose()
        return _estruturar_texto_plano(soup.get_text(separator="\n"))
    finally:
        shutil.rmtree(tempdir, ignore_errors=True)


def processar_arquivo_sync(
    caminho_arquivo: str,
    voz: str                   = "pt-BR-FranciscaNeural",
    velocidade: str            = "+0%",
    tom: str                   = "+0Hz",
    estilo: str                = "padrao",
    saida_mp3: str             = "",
    progress_callback          = None,
    blacklist                  = None,
    titulo_etiqueta: str       = "",
    autor_etiqueta: str        = "",
    album_etiqueta: str        = "",
    reiniciar_job: str         = "",
) -> dict:
    """
    Versão SÍNCRONA de processar_arquivo() - bloqueia a thread atual.
    Chame sempre de uma thread de background (não da UI thread!).

    O Kotlin passa um lambda/interface como progress_callback:
        mod.callAttr("processar_arquivo_sync", ..., kotlinCallback)
    O callback recebe (pct: Int, msg: String).

    As etiquetas (título, autor e álbum do livro) vêm como texto, vazias quando não há: o MP3 sai como antes.

    Retorna dict Python: {"ok": True/False, "caminho": str, "duracao": str, ...}
    """
    import traceback as _tb
    import logging as _logging
    _log = _logging.getLogger("audiobook")

    def _cb(pct: int, msg: str):
        if progress_callback is not None:
            try:
                progress_callback(pct, msg)
            except Exception:
                pass

    import config_android as _cfg
    # Primitivas asyncio (semáforo e rate lock) são vinculadas ao event loop em que foram
    # criadas. Como abrimos um loop novo a cada conversão, ambas PRECISAM ser zeradas — senão
    # a 2ª conversão (ou um livro grande retomado do cache, cujos blocos novos chamam
    # wait_for_tts_slot) falha com "Lock is bound to a different event loop".
    _cfg.SEMAFORO_TTS = None

    etiquetas = {"titulo": titulo_etiqueta or "", "autor": autor_etiqueta or "", "album": album_etiqueta or ""}

    loop = asyncio.new_event_loop()
    asyncio.set_event_loop(loop)  # Necessário em threads não-principais (Python 3.10+)
    try:
        from core_processor_android import processar_arquivo
        result = loop.run_until_complete(
            processar_arquivo(
                caminho_arquivo=caminho_arquivo,
                voz=voz,
                velocidade=velocidade,
                tom=tom,
                estilo=estilo,
                saida_mp3=saida_mp3,
                progress_cb=_cb,
                blacklist=blacklist,
                etiquetas=etiquetas, reiniciar_job=reiniciar_job,
            )
        )
        if result is None:
            _log.error("processar_arquivo retornou None inesperadamente")
            return {"ok": False, "erro": "Processamento retornou resultado vazio. Verifique o logcat."}
        return result
    except BaseException as e:
        tb_str = _tb.format_exc()
        _log.error("TRACEBACK COMPLETO:\n" + tb_str)
        return {"ok": False, "erro": type(e).__name__ + ": " + str(e) + "\n\n" + tb_str}
    finally:
        try:
            from tts import fechar_sessoes_http_do_loop
            loop.run_until_complete(fechar_sessoes_http_do_loop())
        except Exception:
            pass
        loop.close()


def processar_texto_sync(
    texto: str,
    voz: str                   = "pt-BR-FranciscaNeural",
    velocidade: str            = "+0%",
    tom: str                   = "+0Hz",
    estilo: str                = "padrao",
    titulo: str                = "Audiobook",
    saida_mp3: str             = "",
    progress_callback          = None,
    blacklist                  = None,
    speaker_map_path: str      = "",
    titulo_etiqueta: str       = "",
    autor_etiqueta: str        = "",
    album_etiqueta: str        = "",
    reiniciar_job: str         = "",
) -> dict:
    """
    Igual a processar_arquivo_sync mas recebe texto diretamente.
    Útil para converter textos colados na UI. As etiquetas seguem o mesmo critério (vazias = como antes).
    """
    import traceback as _tb
    import logging as _logging
    _log = _logging.getLogger("audiobook")

    def _cb(pct: int, msg: str):
        if progress_callback is not None:
            try:
                progress_callback(pct, msg)
            except Exception:
                pass

    import config_android as _cfg
    _cfg.SEMAFORO_TTS = None

    etiquetas = {"titulo": titulo_etiqueta or "", "autor": autor_etiqueta or "", "album": album_etiqueta or ""}

    loop = asyncio.new_event_loop()
    asyncio.set_event_loop(loop)
    try:
        from core_processor_android import processar
        result = loop.run_until_complete(
            processar(
                texto=texto,
                voz=voz,
                velocidade=velocidade,
                tom=tom,
                estilo=estilo,
                titulo=titulo,
                saida_mp3=saida_mp3,
                progress_cb=_cb,
                blacklist=blacklist,
                speaker_map_path=speaker_map_path or None,
                etiquetas=etiquetas, reiniciar_job=reiniciar_job,
            )
        )
        if result is None:
            _log.error("processar retornou None inesperadamente")
            return {"ok": False, "erro": "Processamento retornou resultado vazio. Verifique o logcat."}
        return result
    except BaseException as e:
        tb_str = _tb.format_exc()
        _log.error("TRACEBACK COMPLETO:\n" + tb_str)
        return {"ok": False, "erro": type(e).__name__ + ": " + str(e) + "\n\n" + tb_str}
    finally:
        try:
            from tts import fechar_sessoes_http_do_loop
            loop.run_until_complete(fechar_sessoes_http_do_loop())
        except Exception:
            pass
        loop.close()


def relatorio_normalizacao_json(texto: str, voz: str, falas_json=None) -> str:
    """Relatório de conferência (antes → depois) da normalização que a síntese faria com esta voz.

    Usa o mesmo idioma e as mesmas flags de tts.converter_tts_auto e aplica antes o dicionário de
    pronúncia. Não sintetiza nada. Devolve JSON: {"ok": bool, "trocas": [{"antes","depois"}], "erro"?}.
    """
    import json
    import pronunciation_dict
    from text_normalizer import comparar_textos, normalizar
    from tts import idioma_da_fala, numeros_soltos_para_voz, voz_sem_travessoes
    try:
        with _contexto_do_idioma(texto):
            idioma = idioma_da_fala(voz)
        trocas = []
        falas = json.loads(falas_json) if falas_json is not None else None
        for indice, linha in enumerate((texto or "").split("\n")):
            if not linha.strip():
                continue
            # A revisão recebe as falas com o dicionário do livro já aplicado pelo Kotlin.
            # Compara direto com o original para nunca oferecer uma grafia intermediária para edição.
            falado = falas[indice] if falas is not None else pronunciation_dict.aplicar(linha)
            final = normalizar(
                falado,
                idioma=idioma,
                # Mesmas flags de tts.converter_tts_auto: Pocket e Supertonic leem números soltos por extenso e
                # Pocket/Piper não podem receber travessão no início do trecho (ver voz_sem_travessoes).
                numeros_soltos=numeros_soltos_para_voz(voz),
                sem_travessoes=voz_sem_travessoes(voz),
            )
            trocas.extend(comparar_textos(linha, final, linha=indice if falas is not None else None))
        return json.dumps({"ok": True, "trocas": trocas}, ensure_ascii=False)
    except Exception as e:
        return json.dumps({"ok": False, "erro": str(e), "trocas": []}, ensure_ascii=False)
