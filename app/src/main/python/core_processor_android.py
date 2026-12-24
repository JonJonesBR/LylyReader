"""
core_processor_android.py - Processamento principal para Android.

Diferenças em relação ao core_processor.py original:
  - Sem Telegram: sem query/context/editar_mensagem_safe/InlineKeyboard
  - Progresso entregue via callback Python (chamado pelo Kotlin)
  - user_id fixo = 0 (app single-user)
  - Formato de saída: apenas MP3 (sem vídeo)
  - cancelar() pode ser chamado do Kotlin a qualquer momento
"""

import asyncio
import bisect
import collections
import contextlib
import hashlib
import json
import math
import os
import re
import shutil
import tempfile
import time
from pathlib import Path
from typing import Callable, Optional

from mutagen.mp3 import MP3 as _MutagenMP3

import config_android as _config
from fila_de_trechos import processar_trechos
import pronunciation_dict
from config_android import (
    TEMP_DIR, CHUNK_LIMITE, logger, bot_state, CONFIG, TEXTO_PRONTO
)
from utils import (
    formatar_duracao, dividir_em_sentencas, dividir_em_capitulos,
    garantir_temp_dir, ProgressTracker, aplicar_intervalo, ler_texto_pronto,
    extrair_texto_limpo, contar_estatisticas, sanitizar_trecho_para_tts,
    precisa_sanear, remover_secao_notas_final,
    PCT_FIM_SINTESE, PCT_FIM_JUNCAO, PCT_FIM_TIMBRE, PCT_FIM_METADADOS, PCT_FIM_CAPITULOS,
    fracao_sintese, pct_sintese_global, pct_nao_regride,
    conexao_lenta, linha_de_progresso, PREFIXO_PROGRESSO, linha_de_etapa, PREFIXO_ETAPA,
    LIMITE_BLOCO_LENTO_MS, bloco_veio_do_cache, idioma_do_texto,
)
from text_normalizer import com_idioma_do_livro
from tts import (
    converter_tts_auto, motor_da_voz, concatenar_grupo_com_pausa,
    adicionar_metadados_e_capitulos_mp3,
    agrupar_blocos_por_limite, obter_duracao_ffprobe, validar_voz_tts,
    JuncaoCancelada, _CONCAT_BATCH_SIZE, _concatenar_mp3_puro, _is_wav,
    intercalar_silencios, apagar_silencios, _duracao_wav, duracao_real_silencio_ms,
    zerar_diagnostico_edge, com_orcamento_retry,
)
from cover_art import obter_capa
from erros_tts import ErroDeChave
from metricas_conversao import MetricasConversao, ms_desde
from orcamento_retry import OrcamentoRetry
import velocidade_motores
from velocidade_motores import motor_medido, VOZES_PARADEE
from smart_cleaner import normalize_blacklist
from speaker_segments import build_speaker_chunk_plan

# Tipo do callback de progresso:  callback(pct: int, mensagem: str)
ProgressCallback = Callable[[int, str], None]

# Flag global de cancelamento (setada pelo Kotlin via cancelar())
_cancelar_flag = False
# Quando ligada junto com _cancelar_flag, o job dir é apagado ao parar (cancelamento definitivo, não pausa).
_descartar_ao_cancelar = False
# Formato do hash de job gerado por _job_hash (usado por descartar_job para não aceitar caminho).
_JOB_HASH_RE = re.compile(r"[0-9a-f]{16}")
# Retries imediatos de um bloco que falhou (P1.2), antes de ele ir para as rodadas globais.
_RETRIES_IMEDIATOS = 2
_ESPERAS_RETRY_IMEDIATO = (0.5, 1.5)  # segundos antes da 1ª e da 2ª repetição
# Motores que já repetem internamente (Edge em tts.py; Gemini e OpenRouter nos clientes). Para eles
# não há retry imediato extra, para não multiplicar as tentativas (pior caso 3 x 5 x timeout).
_MOTORES_COM_RETRY_INTERNO = frozenset({"edge", "gemini", "openrouter"})
# Motores que rodam no aparelho, pelo roteamento de tts.motor_da_voz (Piper entra como "kokoro").
_MOTORES_LOCAIS = frozenset({"onnx", "android", "kokoro", "pocket", "phonon"})
# Motores que dependem da internet: só para eles a conexão pode ser lenta (aviso no cartão).
_MOTORES_DE_REDE = frozenset({"edge", "gemini", "openrouter", "elevenlabs"})
# Tempo total somado das rodadas globais de retry (depois da rodada inicial). Esgotado, a conversão
# para de reprocessar e falha com a mensagem de sempre (sem montar o audiobook). Rede boa não chega perto disso.
_ORCAMENTO_RETRY_S = 480


def _registrar_velocidade(pending: list, chunks: list, chunk_voices: list,
                          completed_valid: set, ms_sintese: float) -> None:
    """Grava a velocidade do motor desta execução em velocidade_motores.json. Só mede quando todos
    os blocos pendentes usam o mesmo motor medível. Nunca levanta exceção (não quebra a conversão)."""
    try:
        if not pending or not _config.FILES_DIR:
            return
        motores = {motor_medido(chunk_voices[i], motor_da_voz(chunk_voices[i])) for i in pending}
        if len(motores) != 1 or None in motores:
            return
        motor = motores.pop()
        feitos = [i for i in pending if i in completed_valid]
        chars = sum(len(chunks[i]) for i in feitos)
        falhos = len(pending) - len(feitos)
        velocidade_motores.registrar_execucao(
            _config.FILES_DIR, motor, ms_sintese, chars, len(feitos), falhos,
        )
    except Exception as e:
        logger.warning(f"Medição de velocidade ignorada: {e}")

def cancelar():
    """Chamado pelo Kotlin quando o usuário aperta 'Cancelar'."""
    global _cancelar_flag
    _cancelar_flag = True

def cancelar_e_descartar():
    """Cancela e pede para apagar o job dir ao parar (o próprio Python apaga, depois da síntese)."""
    global _cancelar_flag, _descartar_ao_cancelar
    _cancelar_flag = True
    _descartar_ao_cancelar = True

# Job da conversão em andamento, para a prévia "Ouvir o que já foi gerado". Preenchido em _processar_nucleo.
_job_ativo = {"jh": None, "total": 0}
# Limite de áudio da prévia: 15 min.
_PREVIA_LIMITE_MS = 15 * 60 * 1000


def _apagar_previa() -> None:
    """Remove as prévias (previa*.mp3) e os temporários delas (previa*.tmp) de TEMP_DIR. Nunca levanta exceção.
    Nome único por prévia: o player guarda a posição por arquivo, então reaproveitar o nome faria a prévia nova
    retomar a posição da antiga."""
    try:
        nomes = os.listdir(TEMP_DIR)
    except OSError:
        return
    for nome in nomes:
        if nome.startswith("previa") and nome.endswith((".mp3", ".tmp")):
            with contextlib.suppress(OSError):
                os.remove(os.path.join(TEMP_DIR, nome))


def _zerar_job_ativo() -> None:
    _job_ativo.update(jh=None, total=0)


def _prefixo_contiguo(concluidos, total: int) -> list:
    """Índices 0..k-1 todos concluídos, sem pular nenhum. Para no primeiro bloco que falta."""
    prefixo = []
    for i in range(total):
        if i not in concluidos:
            break
        prefixo.append(i)
    return prefixo


def _limitar_por_duracao(indices: list, duracoes_ms: dict, limite_ms: int) -> list:
    """Corta a sequência antes de passar de `limite_ms`. Bloco sem duração conta 0. O primeiro bloco
    sempre entra, mesmo que sozinho passe do limite."""
    escolhidos = []
    acumulado = 0
    for i in indices:
        duracao = int(duracoes_ms.get(i) or 0)
        if escolhidos and acumulado + duracao > limite_ms:
            break
        escolhidos.append(i)
        acumulado += duracao
    return escolhidos


def _arquivos_da_previa() -> list:
    """Blocos prontos do início do job ativo que formam a prévia, em ordem. Lista vazia se não há job,
    nenhum bloco pronto ou se os blocos não se juntam. Não grava nada: é a regra de gerar_previa e de
    tem_previa, para o botão "Ouvir" só ficar ativo quando a prévia de fato sairia."""
    jh = _job_ativo.get("jh")
    total = int(_job_ativo.get("total") or 0)
    if not jh or total <= 0:
        return []
    pasta = _job_dir(jh)
    caminhos = [os.path.join(pasta, f"part_{i}.mp3") for i in range(total)]
    concluidos = {
        i for i in _carregar_progresso(jh)
        if 0 <= i < total and os.path.exists(caminhos[i]) and os.path.getsize(caminhos[i]) > 500
    }
    indices = _prefixo_contiguo(concluidos, total)
    if not indices:
        return []
    duracoes = _carregar_duracoes(jh)
    for i in indices:
        if not duracoes.get(i):
            lida = _duracao_ms_bloco(caminhos[i])
            if lida:
                duracoes[i] = lida
    escolhidos = _limitar_por_duracao(indices, duracoes, _PREVIA_LIMITE_MS)
    arquivos = [caminhos[i] for i in escolhidos]
    if not _formato_homogeneo(arquivos):
        return []
    return arquivos


def tem_previa() -> bool:
    """True se gerar_previa teria o que juntar agora. Não junta nada. Nunca levanta exceção."""
    try:
        return bool(_arquivos_da_previa())
    except Exception:
        return False


def gerar_previa() -> str:
    """Junta os blocos já prontos do início do job ativo (sem buraco, até ~60 min) em
    TEMP_DIR/previa.mp3, por arquivo temporário + os.replace. Devolve o caminho, ou "" se não há
    bloco pronto ou algo falhar. Nunca levanta exceção."""
    try:
        arquivos = _arquivos_da_previa()
        if not arquivos:
            return ""
        os.makedirs(TEMP_DIR, exist_ok=True)
        _apagar_previa()  # a anterior sai antes: só uma prévia existe por vez
        saida = os.path.join(TEMP_DIR, f"previa_{time.time_ns()}.mp3")
        tmp = saida + ".tmp"
        try:
            if not _concatenar_mp3_puro(arquivos, tmp):
                return ""
            os.replace(tmp, saida)
        finally:
            if os.path.exists(tmp):
                with contextlib.suppress(OSError):
                    os.remove(tmp)
        return saida
    except Exception as e:
        logger.warning(f"Prévia não gerada: {e}")
        return ""

def _reset_cancelar():
    global _cancelar_flag, _descartar_ao_cancelar
    _cancelar_flag = False
    _descartar_ao_cancelar = False

def _dica_erro_elevenlabs() -> str:
    """Dica de erro final com o motivo real propagado pela ponte Kotlin — falha de rede não
    pode ser rotulada como chave inválida. Sem motivo disponível, mantém a dica genérica."""
    try:
        from com.jonjonesbr.audiobookgen.tts import ElevenLabsSynthBridge
        motivo = str(ElevenLabsSynthBridge.ultimoMotivo() or "").strip()
        if motivo:
            return f"ElevenLabs: {motivo}"
    except Exception:
        pass
    return "Verifique a chave ElevenLabs em Configurações."


# ── Helpers de progresso/job ──────────────────────────────────────────────────

def _atualizar_hash_lista(resumo, itens: list, compacto: bool = False) -> None:
    """Mesmos bytes de json.dumps da lista inteira, limitando as cópias de texto a um lote."""
    separadores = (",", ":") if compacto else (", ", ": ")
    tamanho = 128
    resumo.update(b"[")
    for inicio in range(0, len(itens), tamanho):
        if inicio:
            resumo.update(separadores[0].encode())
        lote = json.dumps(itens[inicio:inicio + tamanho], ensure_ascii=False, separators=separadores)
        resumo.update(lote[1:-1].encode())
    resumo.update(b"]")


def _job_hash(
    chunks: list, voz: str, estilo: str, voice_plan: Optional[list] = None,
    velocidade: str = "", tom: str = "",
) -> str:
    """Identifica o job pelo conteúdo real dos blocos e pelos ajustes que mudam o áudio.
    Mudar bloco, voz, estilo, velocidade, tom, plano de vozes ou dicionário de pronúncia gera outro job.
    Jobs criados antes desta regra deixam de ser retomados (uma vez só)."""
    conteudo = hashlib.sha256()
    _atualizar_hash_lista(conteudo, chunks)
    resumo = hashlib.sha256(f"{conteudo.hexdigest()}:{voz}:{estilo}:{velocidade}:{tom}:".encode())
    if voice_plan:
        _atualizar_hash_lista(resumo, voice_plan, compacto=True)
    resumo.update(f":{pronunciation_dict.assinatura()}".encode())
    # Job com Paradee (vozes kokoro-pf-dora/kokoro-pm-alex) não retoma blocos de outro motor, mesmo com o mesmo id.
    if voz in VOZES_PARADEE or any(voz_do_bloco in VOZES_PARADEE for _, voz_do_bloco in (voice_plan or [])):
        resumo.update(b":paradee-ptbr-1.2")
    # Tiny-Voca: job de outro motor não é retomado (cada pacote tem seu fonemizador e revisão).
    if voz.startswith("tinyvoca-") or any(str(v).startswith("tinyvoca-") for _, v in (voice_plan or [])):
        resumo.update(b":tinyvoca-1")
    # KittenTTS 2: job de outro motor não é retomado.
    if voz.startswith("kitten-") or any(str(v).startswith("kitten-") for _, v in (voice_plan or [])):
        resumo.update(b":kitten-2")
    return resumo.hexdigest()[:16]

# Motores cujos ajustes (passos, folga, expressividade) mudam o áudio sem entrar no _job_hash.
_MOTORES_COM_AJUSTES = ("onnx", "pocket")

def _assinatura_ajustes(vozes) -> Optional[str]:
    """Ajustes de síntese dos motores Supertonic (onnx) e Pocket presentes nas vozes do job. "" se nenhum
    desses motores está em uso; None se a ponte Kotlin não responde (ex.: testes sem Java)."""
    partes = []
    try:
        for motor in sorted({motor_da_voz(v) for v in vozes}):
            if motor not in _MOTORES_COM_AJUSTES:
                continue
            if motor == "onnx":
                from com.jonjonesbr.audiobookgen.tts import OnnxSynthBridge
                parte = str(OnnxSynthBridge.assinaturaAjustes() or "")
            else:
                from com.jonjonesbr.audiobookgen.tts import PocketSynthBridge
                parte = str(PocketSynthBridge.assinaturaAjustes() or "")
            if not parte:
                return None  # ponte sem contexto: ajustes desconhecidos, não bloqueia a retomada
            partes.append(parte)
    except Exception:
        return None
    return "|".join(partes)

def _retomada_compativel(salva: Optional[str], atual: Optional[str]) -> bool:
    """Retomada só se os ajustes batem. Checkpoint antigo (sem assinatura) ou ponte indisponível não bloqueia."""
    if salva is None or atual is None:
        return True
    return salva == atual

def _job_dir(job_hash: str) -> str:
    return os.path.join(TEMP_DIR, f"job_{job_hash}")

def _carregar_progresso(jh: str) -> set:
    pf = os.path.join(_job_dir(jh), "progress.json")
    if os.path.exists(pf):
        try:
            with open(pf) as f:
                indices = json.load(f).get("completed", [])
            # Um índice negativo apontaria para o fim do livro. Preserve os demais blocos válidos.
            if isinstance(indices, list):
                return {i for i in indices if type(i) is int and i >= 0}
        except Exception:
            pass
    return set()

def _carregar_duracoes(jh: str) -> dict:
    """Durações (ms) por índice de bloco, gravadas ao concluir cada bloco (P3.3).
    Checkpoint antigo, sem o campo, devolve {}: quem usa cai na leitura do arquivo."""
    pf = os.path.join(_job_dir(jh), "progress.json")
    if os.path.exists(pf):
        try:
            with open(pf) as f:
                bruto = json.load(f).get("duracoes_ms", {})
            return {int(k): int(v) for k, v in bruto.items()}
        except Exception:
            pass
    return {}

def _carregar_ajustes(jh: str) -> Optional[str]:
    """Assinatura dos ajustes de síntese gravada no checkpoint. Checkpoint antigo, sem o campo, devolve None."""
    pf = os.path.join(_job_dir(jh), "progress.json")
    if os.path.exists(pf):
        try:
            with open(pf) as f:
                valor = json.load(f).get("ajustes")
            return valor if isinstance(valor, str) else None
        except Exception:
            pass
    return None

def _salvar_progresso(jh: str, completed: set, duracoes: Optional[dict] = None, ajustes: Optional[str] = None):
    """Grava o progresso por escrita atômica (arquivo temporário + os.replace): uma queda no meio
    não deixa progress.json cortado. `ajustes` (assinatura dos motores Supertonic/Pocket) só é gravado se houver."""
    pf = os.path.join(_job_dir(jh), "progress.json")
    dados = {"completed": sorted(completed)}
    if duracoes:
        dados["duracoes_ms"] = {str(k): int(v) for k, v in duracoes.items() if k in completed}
    if ajustes is not None:
        dados["ajustes"] = ajustes
    try:
        temporario = pf + ".tmp"
        with open(temporario, "w") as f:
            json.dump(dados, f)
        os.replace(temporario, pf)
    except Exception:
        pass

def _limpar_job(jh: str):
    d = _job_dir(jh)
    if os.path.exists(d):
        shutil.rmtree(d, ignore_errors=True)


# ── Junção incremental (P3.1): lotes derivados de _CONCAT_BATCH_SIZE blocos ───

_PREFIXO_LOTE = "batch_"
_VERSAO_MANIFESTO_LOTE = 2

def _caminho_lote(jh: str, g: int) -> str:
    return os.path.join(_job_dir(jh), f"{_PREFIXO_LOTE}{g}.mp3")

def _caminho_manifesto_lote(jh: str, g: int) -> str:
    return os.path.join(_job_dir(jh), f"{_PREFIXO_LOTE}{g}.json")

def _assinatura_arquivos(arquivos: list) -> list:
    """Tamanho e data de modificação de cada bloco: detecta bloco trocado depois de o lote ser feito."""
    return [[os.path.getsize(a), os.stat(a).st_mtime_ns] for a in arquivos]

def _formato_homogeneo(arquivos: list) -> bool:
    """True se todos os blocos são do mesmo formato (todos WAV ou todos MP3). A junção mista descarta
    arquivos, então lote só vale quando não há mistura."""
    return len({_is_wav(a) for a in arquivos}) <= 1

def _juncao_incremental_ativa() -> bool:
    """Lotes só são usados sem FFmpeg (Android), onde a junção é binária e as pausas entre blocos são
    silêncios gerados em Python (ver tts.intercalar_silencios)."""
    return shutil.which("ffmpeg") is None

def _lote_valido(jh: str, g: int, arquivos: list, pausas: Optional[list] = None) -> bool:
    """O lote g existe e o manifesto bate com os blocos atuais (mesmos nomes, tamanhos e datas) e com as
    pausas entre eles (`pausas[i]` = ms depois do bloco i; None = sem pausas)."""
    saida = _caminho_lote(jh, g)
    manifesto = _caminho_manifesto_lote(jh, g)
    try:
        if not (os.path.exists(saida) and os.path.getsize(saida) > 500 and os.path.exists(manifesto)):
            return False
        with open(manifesto, encoding="utf-8") as f:
            dados = json.load(f)
        return (
            dados.get("versao") == _VERSAO_MANIFESTO_LOTE
            and dados.get("arquivos") == [os.path.basename(a) for a in arquivos]
            and dados.get("assinatura") == _assinatura_arquivos(arquivos)
            and dados.get("pausas") == _pausas_internas(pausas, len(arquivos))
        )
    except Exception:
        return False

def _pausas_internas(pausas: Optional[list], n: int) -> Optional[list]:
    """Pausas entre os blocos de um lote (sem a do último, que fica para a junção final); None sem pausas."""
    if not pausas:
        return None
    internas = [int(p or 0) for p in pausas[:max(0, n - 1)]]
    return internas if any(internas) else None

def _gerar_lote_sync(jh: str, g: int, arquivos: list, pausas: Optional[list] = None) -> bool:
    """Junta os blocos de um grupo cheio num lote derivado (roda em thread), com o silêncio de `pausas`
    entre eles. Reaproveita o lote se ele já bater com os blocos. Ao regravar, apaga o manifesto antes:
    lote sem manifesto correspondente nunca é usado."""
    try:
        if _lote_valido(jh, g, arquivos, pausas):
            return True
        if not _formato_homogeneo(arquivos):
            return False
        saida = _caminho_lote(jh, g)
        manifesto = _caminho_manifesto_lote(jh, g)
        tmp_saida = saida + ".tmp"
        tmp_manifesto = manifesto + ".tmp"
        assinatura = _assinatura_arquivos(arquivos)
        internas = _pausas_internas(pausas, len(arquivos))
        silencios: dict = {}
        try:
            lista = arquivos
            if internas:
                lista = intercalar_silencios(arquivos, internas, _job_dir(jh), silencios)
                if lista is None:
                    return False
            if not _concatenar_mp3_puro(lista, tmp_saida, estrito=True):
                return False
            if os.path.exists(manifesto):
                os.remove(manifesto)
            os.replace(tmp_saida, saida)
            with open(tmp_manifesto, "w", encoding="utf-8") as f:
                json.dump({
                    "versao": _VERSAO_MANIFESTO_LOTE,
                    "arquivos": [os.path.basename(a) for a in arquivos],
                    "assinatura": assinatura,
                    "pausas": internas,
                }, f)
            os.replace(tmp_manifesto, manifesto)
            return True
        finally:
            apagar_silencios(silencios)
            for tmp in (tmp_saida, tmp_manifesto):
                if os.path.exists(tmp):
                    try:
                        os.remove(tmp)
                    except OSError:
                        pass
    except Exception as e:
        logger.warning(f"Lote {g} de junção não foi gerado: {e}")
        return False

def _lista_para_juncao(
    total: int, indices_validos: list, temp_files: list, jh: str, pausas: Optional[list] = None,
) -> tuple:
    """Lista da junção final e a pausa depois de cada item: cada grupo cheio de blocos válidos entra como
    o lote pronto (se o manifesto bater), com as pausas internas já dentro dele; os demais entram bloco a
    bloco. `pausas[i]` é a pausa depois do bloco i. Juntar a lista com essas pausas dá os mesmos bytes
    que juntar todos os blocos em ordem com as pausas de cada um."""
    validos = set(indices_validos)
    lista = []
    pausas_lista = []

    def pausa(i: int) -> int:
        return int(pausas[i] or 0) if pausas and i < len(pausas) else 0

    for g in range(math.ceil(total / _CONCAT_BATCH_SIZE)):
        idxs = list(range(g * _CONCAT_BATCH_SIZE, min(total, (g + 1) * _CONCAT_BATCH_SIZE)))
        if len(idxs) == _CONCAT_BATCH_SIZE and all(i in validos for i in idxs):
            if _lote_valido(jh, g, [temp_files[i] for i in idxs], [pausa(i) for i in idxs] if pausas else None):
                lista.append(_caminho_lote(jh, g))
                pausas_lista.append(pausa(idxs[-1]))
                continue
        for i in idxs:
            if i in validos:
                lista.append(temp_files[i])
                pausas_lista.append(pausa(i))
    return lista, pausas_lista

def _limpar_lotes(jh: str) -> None:
    """Apaga os lotes derivados do job (batch_*). Blocos (part_*) e checkpoint ficam para a retomada."""
    pasta = _job_dir(jh)
    try:
        for nome in os.listdir(pasta):
            if nome.startswith(_PREFIXO_LOTE):
                try:
                    os.remove(os.path.join(pasta, nome))
                except OSError:
                    pass
    except OSError:
        pass

def _duracao_ms_bloco(caminho: str) -> Optional[int]:
    """Duração (ms) de um bloco recém-sintetizado, lida na própria síntese (P3.3). A conta é a mesma
    da leitura final antiga: WAV pelo byte rate do cabeçalho, MP3 pelo mutagen. None se não der para ler."""
    try:
        with open(caminho, 'rb') as fh:
            magic = fh.read(4)
        if magic == b'RIFF':
            return int(_duracao_wav(caminho) * 1000)  # só o chunk 'data' (0 se o cabeçalho não for válido)
        return int(_MutagenMP3(caminho).info.length * 1000)
    except Exception:
        return None


def descartar_job(jh: str) -> bool:
    """Apaga o job dir de um hash (conversão pausada descartada). Só aceita hash no formato de _job_hash;
    qualquer outra coisa (caminho, vazio, texto livre) é recusada sem tocar em nada."""
    if not isinstance(jh, str) or not _JOB_HASH_RE.fullmatch(jh):
        return False
    _limpar_job(jh)
    return True


def _data_mais_recente_do_job(pasta: str) -> float:
    """Maior data de modificação entre o diretório do job e o progress.json (se existir)."""
    recente = os.path.getmtime(pasta)
    pf = os.path.join(pasta, "progress.json")
    if os.path.exists(pf):
        recente = max(recente, os.path.getmtime(pf))
    return recente


def limpar_jobs_antigos(max_dias: int = 30, agora: Optional[float] = None, manter: Optional[str] = None) -> int:
    """Apaga job dirs (job_<hash16>) em TEMP_DIR sem uso há mais de max_dias. Nunca levanta exceção.
    Ignora nomes fora do formato de _job_hash, links simbólicos e o job `manter` (hash atual).
    Devolve quantos diretórios foram apagados."""
    apagados = 0
    try:
        if not os.path.isdir(TEMP_DIR):
            return 0
        limite = (time.time() if agora is None else agora) - max_dias * 86400
        with os.scandir(TEMP_DIR) as it:
            entradas = list(it)
    except Exception as e:
        logger.warning(f"Limpeza de jobs antigos ignorada: {e}")
        return 0

    for entrada in entradas:
        try:
            nome = entrada.name
            if not nome.startswith("job_") or not _JOB_HASH_RE.fullmatch(nome[len("job_"):]):
                continue
            if manter and nome == f"job_{manter}":
                continue
            if entrada.is_symlink() or not entrada.is_dir(follow_symlinks=False):
                continue
            if _data_mais_recente_do_job(entrada.path) >= limite:
                continue
            shutil.rmtree(entrada.path, ignore_errors=True)
            if not os.path.exists(entrada.path):
                apagados += 1
        except Exception as e:
            logger.warning(f"Não foi possível limpar job antigo {entrada.name}: {e}")

    if apagados:
        logger.info(f"Jobs antigos apagados: {apagados}.")
    return apagados


def _retorno_cancelado(jh: str) -> dict:
    """Retorno de cancelamento. Se o cancelamento pediu descarte, apaga o job aqui. Senão apaga só os
    lotes derivados e preserva os blocos e o checkpoint para retomar (P4.2)."""
    if _descartar_ao_cancelar:
        _limpar_job(jh)
    else:
        _limpar_lotes(jh)
    return {"ok": False, "erro": "Cancelado pelo usuário.", "job": jh}


def _chunks_falhos(total: int, completed_valid: set, temp_files: list) -> list:
    """Retorna índices de chunks que ainda precisam ser convertidos."""
    falhos = []
    for i in range(total):
        if i not in completed_valid:
            falhos.append(i)
            continue
        try:
            if not os.path.exists(temp_files[i]) or os.path.getsize(temp_files[i]) <= 500:
                falhos.append(i)
        except OSError:
            falhos.append(i)
    return falhos


def _kokoro_oficial(voz: str) -> bool:
    """Kokoro oficial (pacote da lista do app): id "kokoro-*" sem "::". Piper, MMS e BYOM ficam fora."""
    return voz.startswith("kokoro-") and "::" not in voz

def workers_para(vozes, padrao: int, cpu_count: Optional[int] = None) -> int:
    """Workers de síntese para as vozes de um job. Com 4+ CPUs: 2 se só Piper, ou só Kokoro oficial.
    Outros motores locais (Pocket, Supertonic, Android, MMS/BYOM) e conjuntos mistos: 1. Qualquer voz
    de nuvem ou sem vozes: `padrao` (o valor de config de sempre)."""
    if cpu_count is None:
        cpu_count = os.cpu_count() or 1
    lista = list(vozes)
    if not lista:
        return padrao
    if not all(motor_da_voz(v) in _MOTORES_LOCAIS for v in lista):
        return padrao
    if cpu_count >= 4 and (
        all(velocidade_motores.motor_medido(v, motor_da_voz(v)) == "piper" for v in lista)
        or all(_kokoro_oficial(v) for v in lista)
    ):
        return 2
    return 1


def orcamento_retry_aplicavel(vozes) -> bool:
    """O orçamento de retry vale quando alguma voz do job é de nuvem ou edge. Job só de motores locais
    (Kokoro, Pocket, Supertonic, Android, Piper, MMS/BYOM) não tem orçamento."""
    return any(motor_da_voz(v) not in _MOTORES_LOCAIS for v in vozes)


def _voz_local(voz: str) -> bool:
    """Vozes que rodam no aparelho (sem internet). O motor carrega o modelo antes do 1º bloco."""
    return voz.startswith(("android::", "supertonic-", "kokoro-", "pocket-", "phonon-")) or "::" in voz


def _iniciar_batimento(_cb, pct, mensagem, intervalo: float = 5.0) -> asyncio.Task:
    """Sinal de vida: tarefa que reenvia _cb(pct(), mensagem()) a cada `intervalo` segundos.
    Quem chama deve cancelá-la ao terminar (ver _parar_batimento)."""
    async def _loop():
        while True:
            await asyncio.sleep(intervalo)
            _cb(pct(), mensagem())
    return asyncio.create_task(_loop())


async def _parar_batimento(tarefa: asyncio.Task) -> None:
    tarefa.cancel()
    with contextlib.suppress(asyncio.CancelledError, Exception):
        await tarefa


async def _com_batimento(awaitable, _cb, pct, mensagem, intervalo: float = 5.0):
    """Aguarda `awaitable` mostrando que segue vivo: a cada `intervalo` s envia
    _cb(pct, "<mensagem> (<tempo decorrido>)"). `pct` e `mensagem` aceitam valor fixo ou
    função sem argumentos. Devolve o resultado do awaitable; o batimento para ao terminar."""
    inicio = time.time()

    def _pct_atual():
        return pct() if callable(pct) else pct

    def _msg_atual():
        texto = mensagem() if callable(mensagem) else mensagem
        # Linha estruturada do Kotlin (progresso ou etapa): sem o "(tempo)" no fim, que ela não leria.
        if texto.startswith((PREFIXO_PROGRESSO, PREFIXO_ETAPA)):
            return texto
        return f"{texto} ({formatar_duracao(time.time() - inicio)})"

    tarefa = _iniciar_batimento(_cb, _pct_atual, _msg_atual, intervalo)
    try:
        return await awaitable
    finally:
        await _parar_batimento(tarefa)


def _titulo_de_capitulo(texto: str, idx: int) -> str:
    """Extrai o título de um capítulo da primeira linha não-vazia do texto."""
    for linha in texto.strip().splitlines():
        linha = linha.strip()
        if linha:
            return linha[:80] if len(linha) <= 80 else linha[:77] + "…"
    return f"Capítulo {idx + 1}"


def _montar_capitulos_info(texto: str, chunk_limite: int):
    """Divide o texto em capítulos e mapeia cada um ao intervalo de chunks que vai gerar.

    Retorna (capitulos_info, limites_chunks, total_chunks_estimado, total_caps) quando há
    mais de um capítulo detectável, ou None caso contrário. Usado para (a) progresso por
    capítulo no callback e (b) chapter marks no MP3 (via adicionar_chapter_marks).
    """
    capitulos = dividir_em_capitulos(texto)
    total_caps = len(capitulos)
    if total_caps <= 1:
        return None

    acumulado = 0
    limites_chunks: list = []
    capitulos_info_final: list = []
    for i, cap_texto in enumerate(capitulos):
        n = max(len(dividir_em_sentencas(cap_texto, limite=chunk_limite)), 1)
        limites_chunks.append((acumulado, acumulado + n))
        capitulos_info_final.append({
            "titulo": _titulo_de_capitulo(cap_texto, i),
            "inicio_chunk": acumulado,
            "fim_chunk": acumulado + n,
        })
        acumulado += n
    return capitulos_info_final, limites_chunks, max(acumulado, 1), total_caps


# Capítulos de PDF, DOCX, DOC e MOBI são os que o Leitor mostra (extrair_texto_estruturado). Só viram marcas:
# o texto narrado continua o de extrair_texto_limpo.
_RE_CAPITULO_SO_PAGINA = re.compile(r"Página \d+")
_TOKENS_DA_CHAVE_DO_CAPITULO = 8  # começo do capítulo, usado para achá-lo no texto
_TOKENS_MINIMOS_DA_CHAVE = 3  # chave menor casaria com trecho que não é o começo do capítulo
_PARAGRAFOS_PARA_ACHAR_O_CAPITULO = 4
_LETRAS_ATE_O_TITULO = 120  # quanto o título pode estar antes do parágrafo achado


def _texto_muda_na_narracao(blacklist, estilo) -> bool:
    """Blacklist ou estilo fora do padrão reescrevem o texto antes do TTS: as posições dos capítulos deixam de
    bater com os blocos narrados, então não se marca."""
    return bool(normalize_blacklist(blacklist)) or bool(estilo and estilo != "padrao")


def _capitulos_de_estrutura(estrutura: dict) -> list:
    """[(título, textos dos parágrafos)] de cada capítulo de um resultado de extrair_texto_estruturado."""
    capitulos = estrutura.get("capitulos", [])
    textos = [[] for _ in capitulos]
    for paragrafo in estrutura.get("paragrafos", []):
        textos[paragrafo["capitulo_idx"]].append(paragrafo["texto"])
    return [(cap["titulo"], trechos) for cap, trechos in zip(capitulos, textos)]


def _capitulos_do_leitor(caminho: str) -> list:
    """Capítulos do arquivo como os usa o Leitor; lista vazia se o arquivo não se lê."""
    import audiobook_android

    estrutura = audiobook_android.extrair_texto_estruturado(caminho)
    return _capitulos_de_estrutura(estrutura) if estrutura.get("ok") else []


def _sem_espacos(texto: str) -> str:
    return "".join(texto.split())


def _chave_do_capitulo(trechos: list) -> str:
    """Primeiras palavras do capítulo, sem espaços; vazia se forem poucas para achá-lo com segurança."""
    tokens = []
    for trecho in trechos:
        tokens.extend(trecho.split())
        if len(tokens) >= _TOKENS_DA_CHAVE_DO_CAPITULO:
            break
    return "".join(tokens[:_TOKENS_DA_CHAVE_DO_CAPITULO]) if len(tokens) >= _TOKENS_MINIMOS_DA_CHAVE else ""


def _posicao_do_capitulo(letras: str, titulo: str, trechos: list, inicio: int) -> int:
    """Onde o capítulo começa em `letras` (o texto sem espaços) a partir de `inicio`; -1 se não se acha."""
    chave = _chave_do_capitulo(trechos)
    pos = letras.find(chave, inicio) if chave else -1
    if pos >= 0:
        return pos
    # O Leitor pode ter descartado uma linha entre o título e o corpo (subtítulo curto em DOC e MOBI): vale o
    # primeiro parágrafo que se achar, recuando até o título.
    for trecho in trechos[:_PARAGRAFOS_PARA_ACHAR_O_CAPITULO]:
        chave = _chave_do_capitulo([trecho])
        pos = letras.find(chave, inicio) if chave else -1
        if pos >= 0:
            pos_titulo = letras.rfind(_sem_espacos(titulo), max(inicio, pos - _LETRAS_ATE_O_TITULO), pos)
            return pos_titulo if titulo.strip() and pos_titulo >= 0 else pos
    return -1


def _marcas_pelos_capitulos(texto: str, capitulos: list, chunk_limite: int):
    """Marca cada capítulo (na ordem do livro) no bloco narrado em que ele começa. Mesmo formato de
    _montar_capitulos_info. Capítulo que não se acha no texto fica junto do anterior. None se sobrar
    menos de 2 marcas. As posições contam só as letras: um bloco pode ser cortado no meio de uma palavra."""
    letras = _sem_espacos(texto)
    inicios = []  # (posição em letras, título)
    cursor = 0
    for titulo, trechos in capitulos:
        pos = _posicao_do_capitulo(letras, titulo, trechos, cursor)
        if pos >= 0:
            inicios.append((pos, titulo))
            cursor = pos + 1
    if not inicios:
        return None
    # O começo do texto é do primeiro capítulo (o que vem antes dele também é lido).
    inicios[0] = (0, inicios[0][1])

    blocos = dividir_em_sentencas(texto, limite=chunk_limite)
    primeira_letra = []  # letras antes de cada bloco
    acumulado = 0
    for bloco in blocos:
        primeira_letra.append(acumulado)
        acumulado += len(_sem_espacos(bloco))

    marcas = []  # (bloco em que o capítulo começa, título)
    for pos, titulo in inicios:
        bloco = bisect.bisect_right(primeira_letra, pos) - 1
        # A marca só cai no começo de um bloco: escolhe o bloco mais perto do começo do capítulo.
        if bloco + 1 < len(blocos) and pos - primeira_letra[bloco] > primeira_letra[bloco + 1] - pos:
            bloco += 1
        if marcas and bloco <= marcas[-1][0]:
            continue
        marcas.append((bloco, titulo))
    if len(marcas) < 2:
        return None

    capitulos_info = []
    limites_chunks = []
    for i, (inicio, titulo) in enumerate(marcas):
        fim = marcas[i + 1][0] if i + 1 < len(marcas) else len(blocos)
        capitulos_info.append({"titulo": _titulo_de_capitulo(titulo, i), "inicio_chunk": inicio, "fim_chunk": fim})
        limites_chunks.append((inicio, fim))
    return capitulos_info, limites_chunks, max(len(blocos), 1), len(marcas)


def _marcas_do_arquivo(capitulos: list, texto: str, chunk_limite: int):
    """Marcas de PDF/DOCX/DOC/MOBI a partir dos capítulos do Leitor. Capítulo só por página não marca."""
    if len(capitulos) < 2 or all(_RE_CAPITULO_SO_PAGINA.fullmatch(titulo) for titulo, _ in capitulos):
        return None
    return _marcas_pelos_capitulos(texto, capitulos, chunk_limite)


def _montar_capitulos_do_arquivo(caminho: str, texto: str):
    """Marcas de capítulo do arquivo (mesmo retorno de _montar_capitulos_info). Falha só tira as marcas."""
    try:
        return _marcas_do_arquivo(_capitulos_do_leitor(caminho), texto, _config.get_chunk_limite())
    except Exception as e:
        logger.warning(f"Capítulos do arquivo indisponíveis; o áudio sai sem marcas ({e}).")
        return None


# Caracteres do começo de cada trecho guardados para a sincronia texto-áudio (o bastante para achar o parágrafo).
_SINCRONIA_TEXTO_MAX = 80


def _inicios_dos_chunks(
    temp_files: list, arquivos_validos: list, saida_mp3: str,
    duracoes_ms: Optional[dict] = None, pausas_apos: Optional[dict] = None,
):
    """
    Posição de cada chunk no áudio final: devolve (inicio_por_arquivo, duracao_por_arquivo, total_ms), ou None
    sem nenhum chunk válido.

    Usa a duração de cada chunk guardada na síntese (`duracoes_ms`, índice -> ms); sem ela, lê via
    mutagen/cabeçalho. Com `pausas_apos` (arquivo -> ms de silêncio depois dele, já como gravado: ver
    `_pausas_reais`), usa as pausas exatas; sem ele, deriva a pausa efetiva (total_final − Σchunks) / (n−1).
    As posições saem em ms com fração (o silêncio pode não caber em ms inteiros); quem grava converte.
    """
    # Duração de cada chunk válido
    chunk_dur_map: dict = {}
    for i, f in enumerate(temp_files):
        if os.path.exists(f) and os.path.getsize(f) > 500:
            if duracoes_ms and i in duracoes_ms:
                chunk_dur_map[f] = duracoes_ms[i]
                continue
            try:
                # Detecta WAV pelo magic bytes (Gemini sem FFmpeg salva WAV como .mp3)
                with open(f, 'rb') as _fh:
                    magic = _fh.read(4)
                if magic == b'RIFF':
                    # Só o chunk 'data' conta; o cabeçalho não é áudio (0 se o cabeçalho não for válido)
                    chunk_dur_map[f] = int(_duracao_wav(f) * 1000)
                else:
                    chunk_dur_map[f] = int(_MutagenMP3(f).info.length * 1000)
            except Exception:
                chunk_dur_map[f] = 0

    # Ordem real de concatenação
    concat_order = [(f, chunk_dur_map.get(f, 0)) for f in arquivos_validos]
    if not concat_order:
        return None

    # Duração total do arquivo final (para derivar pausas reais)
    try:
        total_ms = int(_MutagenMP3(saida_mp3).info.length * 1000)
    except Exception:
        total_ms = sum(d for _, d in concat_order)

    sum_dur = sum(d for _, d in concat_order)
    n_gaps = max(len(concat_order) - 1, 1)
    pausa_real_ms = max(0, (total_ms - sum_dur) // n_gaps)

    # Timestamp de início de cada chunk no arquivo final (float: somar ms inteiros acumula desvio)
    chunk_start_times: dict = {}
    t = 0.0
    for pos, (f, dur) in enumerate(concat_order):
        chunk_start_times[f] = t
        t += dur
        if pos < len(concat_order) - 1:
            t += float(pausas_apos.get(f, 0)) if pausas_apos is not None else pausa_real_ms
    return chunk_start_times, chunk_dur_map, total_ms


def _pausas_reais(temp_files: list, indices_validos: list, pausas_blocos: list) -> dict:
    """Pausa depois de cada bloco válido (arquivo -> ms) como o silêncio é gravado na junção, não como foi pedida:
    MP3 em quadros inteiros e WAV em amostras inteiras (ver tts.duracao_real_silencio_ms). O modelo é o primeiro
    bloco válido, o mesmo que a junção usa para gerar os silêncios (ver tts.intercalar_silencios)."""
    if not indices_validos:
        return {}
    modelo = temp_files[indices_validos[0]]
    # O formato é o mesmo para todos os blocos. Leia o cabeçalho só uma vez por duração pedida.
    duracoes = {}
    pausas = {}
    for i in indices_validos:
        ms = pausas_blocos[i]
        if ms not in duracoes:
            duracoes[ms] = duracao_real_silencio_ms(modelo, ms)
        pausas[temp_files[i]] = duracoes[ms]
    return pausas


def _trechos_para_sincronia(chunks: list, temp_files: list, chunk_start_times: dict) -> list:
    """
    Início (ms) de cada trecho no MP3 final, com o começo do texto dele: o leitor localiza o parágrafo pelo texto e
    destaca o trecho exato que está tocando (sem isso, só dava para estimar pela proporção do tempo).
    """
    trechos = []
    for i, f in enumerate(temp_files):
        if i < len(chunks) and f in chunk_start_times:
            trechos.append({"inicio_ms": int(chunk_start_times[f]), "texto": str(chunks[i])[:_SINCRONIA_TEXTO_MAX]})
    return trechos


def _calcular_timestamps_capitulos(
    capitulos_info: list, temp_files: list, arquivos_validos: list, saida_mp3: str,
    duracoes_ms: Optional[dict] = None, pausas_apos: Optional[dict] = None,
) -> list:
    """
    Calcula os timestamps reais de cada capítulo (posição dos chunks: ver `_inicios_dos_chunks`).
    Retorna lista de {"titulo", "inicio_ms", "fim_ms"} pronta para
    adicionar_chapter_marks().
    """
    inicios = _inicios_dos_chunks(temp_files, arquivos_validos, saida_mp3, duracoes_ms, pausas_apos)
    if inicios is None:
        return []
    chunk_start_times, chunk_dur_map, total_ms = inicios

    caps_com_ts = []
    for cap in capitulos_info:
        cap_chunks = [
            temp_files[i]
            for i in range(cap["inicio_chunk"], cap["fim_chunk"])
            if i < len(temp_files) and temp_files[i] in chunk_start_times
        ]
        if not cap_chunks:
            continue
        inicio_ms = int(chunk_start_times[cap_chunks[0]])
        ultimo = cap_chunks[-1]
        fim_ms = int(chunk_start_times[ultimo] + chunk_dur_map.get(ultimo, 0))
        caps_com_ts.append({
            "titulo": cap["titulo"],
            "inicio_ms": inicio_ms,
            "fim_ms": fim_ms,
        })

    if caps_com_ts:
        caps_com_ts[-1]["fim_ms"] = total_ms

    return caps_com_ts


# ── Função principal ──────────────────────────────────────────────────────────

# Marcador que o app grava no compositor (TCOM) dos MP3 com título e autor do livro. Igual a
# `NomeDoAudiobook.MARCADOR_DO_APP` no Kotlin: com ele, o app confia no TIT2 e no TPE1 do arquivo.
MARCADOR_DO_APP = "LylyReader"


def etiquetas_do_mp3(titulo_interno: str, etiquetas: Optional[dict]) -> dict:
    """Etiquetas do MP3 final. Sem título nas `etiquetas` (conversa sem livro na Biblioteca, ou chamada
    antiga), grava como antes: TIT2 é o nome interno, artista "LylyReader" e sem marcador. Com título,
    grava o título do livro, o autor (ou "LylyReader" se faltar), o álbum (ou o próprio título) e o marcador."""
    etq = etiquetas or {}
    titulo = (etq.get("titulo") or "").strip()
    if not titulo:
        return {"titulo": titulo_interno, "artista": "LylyReader", "album": titulo_interno, "marcador": ""}
    autor = (etq.get("autor") or "").strip()
    album = (etq.get("album") or "").strip()
    return {
        "titulo": titulo,
        "artista": autor or "LylyReader",
        "album": album or titulo,
        "marcador": MARCADOR_DO_APP,
    }


async def _processar_nucleo(
    texto: str,
    voz: str,
    velocidade: str = "+0%",
    tom: str = "+0Hz",
    estilo: str = "padrao",
    titulo: str = "Audiobook",
    saida_mp3: str = "",          # caminho completo do MP3 final; gerado automaticamente se vazio
    progress_cb: Optional[ProgressCallback] = None,
    capitulos_info: Optional[list] = None,  # [{"titulo", "inicio_chunk", "fim_chunk"}]
    blacklist=None,
    speaker_map_path: Optional[str] = None,
    metricas: Optional[MetricasConversao] = None,
    tarefas_lote: Optional[list] = None,
    etiquetas: Optional[dict] = None,
    zerar_cancelamento: bool = True,
    caminho_epub_capa: Optional[str] = None,  # EPUB de onde tirar a capa do MP3 (None = capa gerada)
) -> dict:
    """Corpo da conversão (ver `processar`). Registra tempos em `metricas`. Os lotes da junção
    incremental entram em `tarefas_lote` (quem chama espera as que sobrarem). Com
    `zerar_cancelamento=False`, um cancelamento pedido antes (na extração do texto) vale aqui."""
    if metricas is None:
        metricas = MetricasConversao()
    zerar_diagnostico_edge()
    if zerar_cancelamento:
        _reset_cancelar()
    garantir_temp_dir()

    blacklist_list = normalize_blacklist(blacklist)

    # Maior percentual já reportado: o progresso nunca volta atrás (ver pct_nao_regride).
    ultimo_pct = [-1]

    def _cb(pct: int, msg: str):
        pct = pct_nao_regride(pct, ultimo_pct[0])
        ultimo_pct[0] = pct
        if progress_cb:
            try:
                progress_cb(pct, msg)
            except Exception:
                pass

    # Validar voz Edge antes de começar. Gemini e Android evitam quota e latência extra.
    motor_ativo = _config.CONFIG.get("motor_tts", _config.MOTOR_TTS_PADRAO)
    if motor_ativo == "edge":
        _cb(0, linha_de_etapa("testando_voz"))
        if not await validar_voz_tts(voz, velocidade, tom):
            return {"ok": False, "erro": f"Voz '{voz}' indisponível. Verifique a conexão."}

    def _transformar_segmento(segmento: str) -> str:
        if blacklist_list:
            import re
            for term in blacklist_list:
                segmento = re.sub(re.escape(term), "", segmento, flags=re.IGNORECASE)
            segmento = re.sub(r"[ \t]{2,}", " ", segmento).strip()
        if estilo and estilo != "padrao":
            try:
                from text_processor import NarrationStyler
                segmento = NarrationStyler.apply(segmento, estilo)
            except Exception as e:
                logger.warning(f"NarrationStyler falhou ({e}), usando texto original.")
        return segmento

    attribution = None
    if speaker_map_path and os.path.isfile(speaker_map_path):
        try:
            with open(speaker_map_path, "r", encoding="utf-8") as speaker_map_file:
                attribution = json.load(speaker_map_file)
        except Exception as e:
            logger.warning(f"Mapa de personagens indisponível; usando a voz do narrador ({e}).")

    speaker_plan = None
    if attribution:
        try:
            speaker_plan = build_speaker_chunk_plan(
                texto,
                attribution,
                voz,
                _config.get_chunk_limite(motor_ativo),
                transform_text=_transformar_segmento
            )
        except Exception as e:
            logger.warning(f"Não foi possível aplicar o mapa de personagens: {e}")

    if attribution and not speaker_plan:
        logger.warning("Mapa de personagens não confere com o texto; o audiobook usará só a voz do narrador.")
        _cb(0, linha_de_etapa("personagens_indisponiveis"))

    if speaker_plan:
        chunks = speaker_plan["chunks"]
        chunk_voices = speaker_plan["voices"]
        chunk_pauses = speaker_plan.get("pauses")
        if speaker_plan["chapters"]:
            capitulos_info = speaker_plan["chapters"]
        if progress_cb and len(speaker_plan["chapters"]) > 1:
            callback_original = progress_cb
            limites = speaker_plan["chapter_limits"]
            total_caps = len(limites)
            total_estimado = max(len(chunks), 1)

            def cb_com_falantes(pct: int, msg: str) -> None:
                # O capítulo só é informado durante a síntese; depois dela, a mensagem é da etapa.
                if pct < PCT_FIM_SINTESE:
                    chunk_estimado = int(fracao_sintese(pct) * total_estimado)
                    cap_num = total_caps
                    for i, (ini, fim) in enumerate(limites):
                        if chunk_estimado < fim:
                            cap_num = i + 1
                            break
                    msg = f"{linha_de_etapa('capitulo', n=cap_num, total=total_caps)}\n{msg}"
                try:
                    callback_original(pct, msg)
                except Exception:
                    pass

            progress_cb = cb_com_falantes
    else:
        texto_processado = texto
        if blacklist_list:
            texto_processado = _transformar_segmento(texto_processado)
        elif estilo and estilo != "padrao":
            texto_processado = _transformar_segmento(texto_processado)
        chunks = dividir_em_sentencas(texto_processado, limite=_config.get_chunk_limite(motor_ativo))
        chunk_voices = [voz] * len(chunks)
        chunk_pauses = None

    total  = len(chunks)

    if total == 0:
        return {"ok": False, "erro": "Texto vazio após processamento."}
    # Rótulo pelo motor real de cada voz (um livro multi-voz junta os nomes); não o motor de configuração.
    rotulo_motores = "+".join(sorted({
        velocidade_motores.rotulo_motor(v, motor_da_voz(v)) for v in set(chunk_voices)
    })) or motor_ativo
    metricas.definir_contexto(rotulo_motores, voz, total,
                              workers_para(set(chunk_voices), padrao=_config.get_tts_workers(motor_ativo)))

    # Retomada de progresso
    plan_for_hash = list(zip(chunks, chunk_voices)) if speaker_plan else None
    jh        = _job_hash(chunks, voz, estilo, plan_for_hash, velocidade, tom)
    del plan_for_hash
    _job_ativo.update(jh=jh, total=total)
    limpar_jobs_antigos(manter=jh)
    job_directory = _job_dir(jh)
    os.makedirs(job_directory, exist_ok=True)

    # Ajustes de Supertonic/Pocket ficam fora do hash: retomada com ajustes diferentes descarta o job antes de ler.
    ajustes_atual = _assinatura_ajustes(set(chunk_voices))
    ajustes_salvos = _carregar_ajustes(jh)
    if not _retomada_compativel(ajustes_salvos, ajustes_atual):
        logger.warning(f"Job {jh}: ajustes de voz mudaram desde o checkpoint; a conversão recomeça do zero.")
        _limpar_job(jh)
        os.makedirs(job_directory, exist_ok=True)
        ajustes_salvos = None

    completed_set   = _carregar_progresso(jh)
    temp_files      = [os.path.join(job_directory, f"part_{i}.mp3") for i in range(total)]
    completed_valid = {
        idx for idx in completed_set
        if idx < total  # guard against stale progress from different run
        and os.path.exists(temp_files[idx]) and os.path.getsize(temp_files[idx]) > 500
    }
    pending = [i for i in range(total) if i not in completed_valid]
    # Durações por bloco (P3.3): as já salvas valem só para blocos concluídos e válidos.
    duracoes_ms = {i: d for i, d in _carregar_duracoes(jh).items() if i in completed_valid}

    # Junção incremental (P3.1): grupos cheios de _CONCAT_BATCH_SIZE blocos viram lotes assim que
    # ficam prontos, durante a síntese. Só ativa sem FFmpeg (ver _juncao_incremental_ativa).
    juncao_incremental = _juncao_incremental_ativa()
    if tarefas_lote is None:
        tarefas_lote = []
    lotes_disparados: set = set()
    # Um lote por vez: na retomada, todos os grupos prontos viram lote juntos, e cada lote carrega
    # ~50 WAV na memória. Serializar limita o pico de memória.
    sem_lotes = asyncio.Semaphore(1)

    # Pausa depois de cada bloco: a do mapa de personagens (troca de voz) ou a escolhida em Ajustes.
    pausa_ms = int(CONFIG.get("edge_pausa_entre_blocos_ms", 600))
    pausas_blocos = [
        int(chunk_pauses[i]) if chunk_pauses and i < len(chunk_pauses) and chunk_pauses[i] is not None
        else pausa_ms
        for i in range(total)
    ]

    async def _gerar_lote_serial(g: int, arquivos: list, pausas: list):
        async with sem_lotes:
            return await asyncio.to_thread(_gerar_lote_sync, jh, g, arquivos, pausas)

    # Progresso (P6): grava no máximo ~1 vez por segundo ou a cada 10 blocos. Gravação forçada no fim
    # da síntese, em cada rodada de retry e no cancelamento/pausa, para a retomada não perder blocos.
    ultimo_salvamento = {"t": 0.0, "n": 0}

    def _persistir_progresso(forcado: bool = False) -> None:
        ultimo_salvamento["n"] += 1
        agora = time.monotonic()
        if not forcado and ultimo_salvamento["n"] < 10 and agora - ultimo_salvamento["t"] < 1.0:
            return
        ultimo_salvamento["t"] = agora
        ultimo_salvamento["n"] = 0
        # Nunca apaga a assinatura gravada: se a ponte não respondeu agora (None), mantém a salva.
        _salvar_progresso(jh, completed_valid, duracoes_ms,
                          ajustes=ajustes_atual if ajustes_atual is not None else ajustes_salvos)

    def _disparar_lote_se_pronto(g: int) -> None:
        if not juncao_incremental or g in lotes_disparados:
            return
        idxs = list(range(g * _CONCAT_BATCH_SIZE, (g + 1) * _CONCAT_BATCH_SIZE))
        if idxs[-1] >= total or not all(i in completed_valid for i in idxs):
            return  # grupo incompleto (ou último, parcial): fica para a junção final, bloco a bloco
        lotes_disparados.add(g)
        arquivos_grupo = [temp_files[i] for i in idxs]
        pausas_grupo = [pausas_blocos[i] for i in idxs]
        tarefas_lote.append(asyncio.create_task(_gerar_lote_serial(g, arquivos_grupo, pausas_grupo)))

    async def _aguardar_lotes() -> None:
        if tarefas_lote:
            await asyncio.gather(*tarefas_lote, return_exceptions=True)

    async def _cancelado() -> dict:
        # Espera os lotes em andamento antes de limpá-los, para nenhum ser gravado depois do cancelamento.
        await _aguardar_lotes()
        _persistir_progresso(forcado=True)  # pausa: a retomada precisa de todos os blocos prontos
        return _retorno_cancelado(jh)

    ja_prontos = len(completed_valid)
    if ja_prontos > 0:
        _cb(ja_prontos * PCT_FIM_SINTESE // total, linha_de_etapa("retomando", prontos=ja_prontos, total=total))

    inicio   = time.time()
    tracker  = ProgressTracker(total, inicio, ja_prontos)
    # Edge: limite adaptativo (P1.4), começa em get_tts_workers() e sobe até TTS_WORKERS_TETO.
    # Motores locais e nuvem: semáforo fixo, como antes.
    workers_inicial = workers_para(set(chunk_voices), padrao=_config.get_tts_workers(motor_ativo))
    adaptativo = motor_ativo == "edge"
    limitador = _config.LimiteAdaptativo(
        inicial=workers_inicial, minimo=2,
        teto=_config.TTS_WORKERS_TETO if adaptativo else workers_inicial,
        adaptativo=adaptativo,
    )
    # Fase do pipeline: "sintese" (blocos pendentes) ou "retry" (rodadas de reprocessamento).
    fase = ["sintese"]
    # Duração (ms) dos últimos blocos ok de motor de rede, para o aviso de conexão lenta.
    duracoes_rede_ms = collections.deque(maxlen=5)
    job_de_rede = any(motor_da_voz(v) in _MOTORES_DE_REDE for v in set(chunk_voices))

    def _lenta_agora() -> bool:
        return conexao_lenta(duracoes_rede_ms, job_de_rede)

    def _pct_sintese() -> int:
        return pct_sintese_global(tracker.pct())

    def _pct_concluidos() -> int:
        return len(completed_valid) * PCT_FIM_SINTESE // total

    # Mensagem da chave recusada (ErroDeChave). Preenchida pelo 1º bloco que a recebe; para a conversão.
    chave_recusada = [None]
    # Número de tentativas de síntese por bloco (todas as rodadas), para as métricas.
    tentativas_por_bloco: dict = {}

    async def _converter_um(
        idx: int, chunk: str, semaforo, texto_alt: Optional[str] = None,
        controle: Optional[_config.LimiteAdaptativo] = None,
    ):
        if _cancelar_flag or chave_recusada[0]:
            return
        async with semaforo:
            if _cancelar_flag or chave_recusada[0]:
                return
            texto_envio = chunk
            if texto_alt and texto_alt != chunk:
                logger.warning(f"Bloco {idx + 1}: última tentativa com texto sanitizado (fallback).")
                texto_envio = texto_alt
            elif precisa_sanear(chunk):
                # Bloco com URL, número de processo, símbolos etc.: envia já sanitizado (P1.3).
                texto_envio = sanitizar_trecho_para_tts(chunk)
            ok = False
            duracao_bloco_ms = 0.0
            retries_extra = 0 if motor_da_voz(chunk_voices[idx]) in _MOTORES_COM_RETRY_INTERNO else _RETRIES_IMEDIATOS
            # Retries imediatos do próprio bloco, com espera curta (P1.2), só nos motores sem retry
            # interno. Chave recusada e cancelamento interrompem sem nova tentativa.
            for tentativa_imediata in range(retries_extra + 1):
                if _cancelar_flag or chave_recusada[0]:
                    break
                if tentativa_imediata:
                    await asyncio.sleep(_ESPERAS_RETRY_IMEDIATO[tentativa_imediata - 1])
                    if _cancelar_flag or chave_recusada[0]:
                        break
                tentativas_por_bloco[idx] = tentativas_por_bloco.get(idx, 0) + 1
                inicio_bloco = time.perf_counter()
                try:
                    ok = await converter_tts_auto(texto_envio, chunk_voices[idx], temp_files[idx], velocidade, tom)
                except ErroDeChave as e:
                    # Repetir o bloco não resolve chave recusada: aborta sem as rodadas de retry.
                    chave_recusada[0] = str(e)
                    logger.error(f"Conversão interrompida: {e}")
                    metricas.registrar_bloco(idx, ms_desde(inicio_bloco), False, tentativas_por_bloco[idx])
                    return
                except Exception:
                    # Erro inesperado de um motor: conta como falha e segue o retry normal (não derruba o gather).
                    logger.exception(f"Bloco {idx + 1}: erro inesperado na síntese; tratado como falha.")
                    ok = False
                duracao_bloco_ms = ms_desde(inicio_bloco)
                metricas.registrar_bloco(idx, duracao_bloco_ms, bool(ok), tentativas_por_bloco[idx])
                if ok:
                    break
                if tentativa_imediata < retries_extra:
                    logger.warning(
                        f"Bloco {idx + 1}: falha, nova tentativa imediata "
                        f"({tentativa_imediata + 1}/{retries_extra})."
                    )
            if not ok and (_cancelar_flag or chave_recusada[0]):
                return  # interrompido: não conta como falha para o ajuste de workers
            if controle is not None:
                controle.registrar(bool(ok), lento=adaptativo and duracao_bloco_ms >= LIMITE_BLOCO_LENTO_MS)
            if ok:
                # BUG FIX: só marca como concluído se de fato gerou áudio válido
                completed_valid.add(idx)
                # Bloco do cache não entra na mediana de conexão lenta: puxaria a mediana para baixo.
                if motor_da_voz(chunk_voices[idx]) in _MOTORES_DE_REDE and not bloco_veio_do_cache(duracao_bloco_ms):
                    duracoes_rede_ms.append(duracao_bloco_ms)
                duracao = await asyncio.to_thread(_duracao_ms_bloco, temp_files[idx])
                if duracao is not None:
                    duracoes_ms[idx] = duracao
                _persistir_progresso()
                _disparar_lote_se_pronto(idx // _CONCAT_BATCH_SIZE)
            # A regra "menos de 1 s = cache" só vale para motor de rede (o cache de áudio é deles): um bloco
            # curto de motor local pode terminar em menos de 1 s e ainda assim é trabalho real.
            de_rede = motor_da_voz(chunk_voices[idx]) in _MOTORES_DE_REDE
            tracker.registrar(idx, ok, duracao_ms=duracao_bloco_ms if de_rede else None)
            if fase[0] == "sintese" and tracker.deve_atualizar():
                _cb(_pct_sintese(), tracker.mensagem_simples(_pct_sintese(), lenta=_lenta_agora()))

    # ── Rodada inicial ────────────────────────────────────────────────────────
    # Sinal de vida: reenvia o andamento a cada 5 s, para o Tempo/ETA andar mesmo sem bloco novo.
    # Motor local: a 1ª síntese demora (carrega o modelo). Avisa já no início; o batimento segue depois.
    if pending and any(_voz_local(v) for v in set(chunk_voices)):
        _cb(_pct_sintese(), linha_de_etapa("preparando_voz"))
    # Grupos que já estavam completos (retomada) viram lote logo no início, sem esperar bloco novo.
    for g in range(math.ceil(total / _CONCAT_BATCH_SIZE)):
        _disparar_lote_se_pronto(g)
    batimento = _iniciar_batimento(
        _cb, _pct_sintese, lambda: tracker.mensagem_simples(_pct_sintese(), lenta=_lenta_agora()),
    )
    inicio_sintese = time.perf_counter()
    tempo_sintese_ms = 0.0  # parede da síntese desta execução (rodada inicial + retries globais)
    try:
        await processar_trechos(
            pending, _config.TTS_WORKERS_TETO if adaptativo else workers_inicial,
            lambda i: _converter_um(i, chunks[i], limitador, controle=limitador),
            lambda: _cancelar_flag or chave_recusada[0],
        )
    finally:
        await _parar_batimento(batimento)
        _persistir_progresso(forcado=True)
        tempo_sintese_ms += ms_desde(inicio_sintese)
        metricas.registrar_etapa("sintese", ms_desde(inicio_sintese))

    if _cancelar_flag:
        return await _cancelado()
    if chave_recusada[0]:
        return {"ok": False, "erro": chave_recusada[0], "job": jh}

    # ── Rodadas de retry: garante que todos os chunks sejam convertidos ───────
    fase[0] = "retry"
    _MAX_RODADAS_RETRY = 3
    # Tempo total das rodadas de retry (somado): ao esgotar, para e segue para a verificação final.
    # Só motores de nuvem/edge têm orçamento; motores locais seguem sem limite (comportamento anterior).
    orcamento_retry = OrcamentoRetry(_ORCAMENTO_RETRY_S) if orcamento_retry_aplicavel(set(chunk_voices)) else None
    if orcamento_retry is not None:
        orcamento_retry.iniciar()
    for rodada in range(1, _MAX_RODADAS_RETRY + 1):
        falhos = _chunks_falhos(total, completed_valid, temp_files)
        if not falhos:
            break
        if orcamento_retry is not None and orcamento_retry.esgotado():
            logger.warning(f"Orçamento de retry esgotado antes da rodada {rodada}: {len(falhos)} bloco(s) sem converter.")
            break

        espera = 2 ** rodada  # 2, 4, 8 segundos entre rodadas
        logger.warning(f"Retry {rodada}/{_MAX_RODADAS_RETRY}: {len(falhos)} blocos pendentes. Aguardando {espera}s.")
        # Linha estruturada (o Kotlin monta "Refazendo N trechos (tentativa r de R)…"); o batimento repete a mesma.
        def msg_retry(n=len(falhos), r=rodada):
            return linha_de_progresso(
                _pct_concluidos(), refazendo=n, rodada=r, rodadas=_MAX_RODADAS_RETRY, lenta=_lenta_agora(),
            )
        _cb(_pct_concluidos(), msg_retry())

        # Usa metade dos workers para dar mais folga à API
        workers_retry = workers_para(set(chunk_voices), padrao=max(1, _config.get_tts_workers(motor_ativo) // 2))
        sem_retry = asyncio.Semaphore(workers_retry)
        ultima_rodada = rodada == _MAX_RODADAS_RETRY

        async def _reprocessar(falhos=falhos, sem_retry=sem_retry, ultima_rodada=ultima_rodada):
            await asyncio.sleep(espera)
            with com_orcamento_retry(orcamento_retry):
                await processar_trechos(
                    falhos, workers_retry,
                    lambda i: _converter_um(
                        i, chunks[i], sem_retry,
                        sanitizar_trecho_para_tts(chunks[i]) if ultima_rodada else None,
                    ),
                    lambda: _cancelar_flag or chave_recusada[0],
                )

        inicio_retry = time.perf_counter()
        orcamento_esgotou = False
        try:
            await asyncio.wait_for(
                _com_batimento(_reprocessar(), _cb, _pct_concluidos, msg_retry),
                timeout=orcamento_retry.restante() if orcamento_retry is not None else None,
            )
        except asyncio.TimeoutError:
            # Blocos que não terminaram ficam como falhos; a verificação final aborta a conversão se sobrar algum.
            orcamento_esgotou = True
            logger.warning(f"Orçamento de retry de {_ORCAMENTO_RETRY_S} s esgotado na rodada {rodada}.")
        _persistir_progresso(forcado=True)
        tempo_sintese_ms += ms_desde(inicio_retry)
        metricas.registrar_etapa("sintese", ms_desde(inicio_retry))

        if _cancelar_flag:
            return await _cancelado()
        if chave_recusada[0]:
            return {"ok": False, "erro": chave_recusada[0], "job": jh}
        if orcamento_esgotou:
            break

    # ── Verificação final: nenhum bloco falho entra no audiobook ──────────────
    # Sem tolerância: qualquer bloco que sobrou falho aborta a conversão, e não se monta o MP3 com partes
    # faltando. O progresso é gravado antes do retorno, para o "Tentar de novo" retomar só os blocos faltantes.
    falhos_final = _chunks_falhos(total, completed_valid, temp_files)
    if falhos_final:
        logger.error(f"Conversão incompleta: {len(falhos_final)}/{total} blocos falharam após {_MAX_RODADAS_RETRY} retries.")
        # Lotes em andamento terminam antes do retorno: um "Tentar de novo" imediato não pode juntar o
        # mesmo grupo enquanto uma thread ainda grava o batch dele.
        await _aguardar_lotes()
        _persistir_progresso(forcado=True)
        if motor_ativo == "elevenlabs":
            dica = _dica_erro_elevenlabs()
        elif motor_ativo == "gemini":
            dica = "Verifique a chave Gemini em Configurações."
        else:
            dica = "Verifique a conexão com a internet."
        return {
            "ok": False,
            "erro": (
                f"{len(falhos_final)} de {total} blocos não puderam ser convertidos "
                f"após {_MAX_RODADAS_RETRY} tentativas. {dica}"
            ),
            "job": jh,
        }

    # Lotes em andamento precisam terminar antes de ler os blocos; cancelamento é checado antes da junção.
    await _aguardar_lotes()
    if _cancelar_flag:
        return _retorno_cancelado(jh)

    _registrar_velocidade(pending, chunks, chunk_voices, completed_valid, tempo_sintese_ms)

    # Concatenar todos os chunks em ordem (junção: faixa PCT_FIM_SINTESE..PCT_FIM_JUNCAO)
    estado_juncao = {"fracao": 0.0}

    def _pct_juncao() -> int:
        return PCT_FIM_SINTESE + int(estado_juncao["fracao"] * (PCT_FIM_JUNCAO - PCT_FIM_SINTESE))

    def _msg_juncao() -> str:
        # O percentual da junção já aparece na barra; a etapa só diz o nome.
        return linha_de_etapa("juntando")

    def _progresso_juncao(fracao: float) -> None:
        estado_juncao["fracao"] = fracao
        _cb(_pct_juncao(), _msg_juncao())

    _cb(PCT_FIM_SINTESE, _msg_juncao())
    falhos_pre_juncao = _chunks_falhos(total, completed_valid, temp_files)
    if falhos_pre_juncao:
        logger.error(
            f"Conversão incompleta antes da junção: {len(falhos_pre_juncao)}/{total} blocos ausentes ou inválidos."
        )
        _persistir_progresso(forcado=True)
        return {
            "ok": False,
            "erro": (
                f"{len(falhos_pre_juncao)} de {total} blocos estão ausentes ou inválidos "
                "antes da montagem do áudio. Tente retomar a conversão."
            ),
            "job": jh,
        }

    indices_validos = list(range(total))
    arquivos_validos = [temp_files[i] for i in indices_validos]

    if not arquivos_validos:
        return {"ok": False, "erro": "Nenhum chunk de áudio foi gerado.", "job": jh}

    formato_homogeneo = _formato_homogeneo(arquivos_validos)
    if not formato_homogeneo and shutil.which("ffmpeg") is None:
        logger.error("Mistura de formatos (WAV e MP3) detectada sem FFmpeg disponível para normalizar.")
        _persistir_progresso(forcado=True)
        return {
            "ok": False,
            "erro": (
                "Os trechos gerados estão em formatos incompatíveis (WAV e MP3) "
                "e não há normalizador disponível neste dispositivo."
            ),
            "job": jh,
        }

    if not saida_mp3:
        saida_mp3 = os.path.join(_config.FILES_DIR, f"{titulo}.mp3")

    # Todo o pós-processamento (junção, capítulos, sincronia, ID3 e duração) acontece num arquivo
    # temporário oculto no mesmo diretório; o destino final só é trocado com os.replace quando tudo
    # estiver pronto, preservando o áudio anterior em caso de cancelamento ou erro.
    pasta_saida = os.path.dirname(os.path.abspath(saida_mp3)) or "."
    sufixo_saida = os.path.splitext(saida_mp3)[1] or ".mp3"
    fd_tmp, saida_tmp = tempfile.mkstemp(prefix=".lyly-", suffix=sufixo_saida, dir=pasta_saida)
    os.close(fd_tmp)
    publicado = False

    def _remover_temporario() -> None:
        try:
            if os.path.exists(saida_tmp):
                os.remove(saida_tmp)
        except OSError as e:
            logger.warning(f"Não foi possível apagar o temporário da conversão: {e}")

    # Com lotes, a lista da junção são os lotes prontos + blocos avulsos (mesmos bytes; ver _lista_para_juncao).
    # Sem lotes, a junção segue a lista de blocos com as pausas, como antes.
    usa_lotes = juncao_incremental and formato_homogeneo
    if usa_lotes:
        arquivos_juncao, pausas_juncao = _lista_para_juncao(total, indices_validos, temp_files, jh, pausas_blocos)
    else:
        arquivos_juncao, pausas_juncao = arquivos_validos, [pausas_blocos[i] for i in indices_validos]

    caps_com_ts: list = []
    trechos: list = []
    duracao_seg = 0.0
    tamanho_bytes = 0
    try:
        inicio_etapa = time.perf_counter()
        try:
            ok_concat = await _com_batimento(
                concatenar_grupo_com_pausa(
                    arquivos_juncao, saida_tmp, pausa_ms, pausas_juncao, on_progress=_progresso_juncao,
                    cancelado=lambda: _cancelar_flag, estrito=True,
                ),
                _cb, _pct_juncao, _msg_juncao,
            )
        except JuncaoCancelada:
            metricas.registrar_etapa("juncao", ms_desde(inicio_etapa))
            return _retorno_cancelado(jh)
        metricas.registrar_etapa("juncao", ms_desde(inicio_etapa))
        if not ok_concat or not os.path.exists(saida_tmp) or os.path.getsize(saida_tmp) == 0:
            return {"ok": False, "erro": "Falha na concatenação do áudio.", "job": jh}

        # Tom e agudos não são gravados no arquivo (sem FFmpeg no aparelho): o app guarda o timbre da conversão e o
        # player o aplica ao tocar (TimbreAudiobookStore).
        if _cancelar_flag:
            return _retorno_cancelado(jh)

        capa_bytes = None
        try:
            capa_bytes = obter_capa(caminho_epub_capa, titulo)
        except Exception:
            pass

        tem_capitulos = bool(capitulos_info and len(capitulos_info) > 1)
        msg_metadados = linha_de_etapa("metadados")
        _cb(PCT_FIM_TIMBRE, msg_metadados)
        if tem_capitulos:
            inicio_etapa = time.perf_counter()
            try:
                caps_com_ts = await _com_batimento(
                    asyncio.to_thread(
                        _calcular_timestamps_capitulos,
                        capitulos_info, temp_files, arquivos_validos, saida_tmp, duracoes_ms,
                        _pausas_reais(temp_files, indices_validos, pausas_blocos),
                    ),
                    _cb, PCT_FIM_TIMBRE, msg_metadados,
                )
            except Exception as e:
                logger.warning(f"Chapter marks falhou (não-crítico): {e}")
                caps_com_ts = []
            metricas.registrar_etapa("capitulos", ms_desde(inicio_etapa))
            if _cancelar_flag:
                return _retorno_cancelado(jh)

        # Início de cada trecho no MP3, para o leitor destacar o trecho exato que está tocando (não-crítico).
        # Antes de _limpar_job: sem os blocos no disco, as durações lidas deles somem.
        try:
            inicios = await _com_batimento(
                asyncio.to_thread(
                    _inicios_dos_chunks,
                    temp_files, arquivos_validos, saida_tmp, duracoes_ms,
                    _pausas_reais(temp_files, indices_validos, pausas_blocos),
                ),
                _cb, PCT_FIM_TIMBRE, msg_metadados,
            )
            if inicios is not None:
                trechos = _trechos_para_sincronia(chunks, temp_files, inicios[0])
        except Exception as e:
            logger.warning(f"Sincronia texto-áudio falhou (não-crítico): {e}")
        if _cancelar_flag:
            return _retorno_cancelado(jh)

        # Título e autor do livro, quando o app os tem (ver etiquetas_do_mp3); sem eles, as etiquetas de sempre.
        etq = etiquetas_do_mp3(titulo, etiquetas)
        inicio_etapa = time.perf_counter()
        await _com_batimento(
            asyncio.to_thread(
                adicionar_metadados_e_capitulos_mp3,
                saida_tmp,
                titulo=etq["titulo"],
                artista=etq["artista"],
                album=etq["album"],
                genero="Audiobook",
                capa_bytes=capa_bytes,
                capitulos=caps_com_ts,
                marcador=etq["marcador"],
            ),
            _cb, PCT_FIM_TIMBRE, msg_metadados,
        )
        metricas.registrar_etapa("id3", ms_desde(inicio_etapa))
        if _cancelar_flag:
            return _retorno_cancelado(jh)
        if caps_com_ts:
            logger.info(f"Chapter marks adicionados: {len(caps_com_ts)} capítulos.")

        # Faixa PCT_FIM_METADADOS..PCT_FIM_CAPITULOS
        _cb(PCT_FIM_METADADOS, linha_de_etapa("finalizando"))

        # Duração final (faixa PCT_FIM_CAPITULOS)
        msg_duracao = linha_de_etapa("finalizando")
        _cb(PCT_FIM_CAPITULOS, msg_duracao)
        inicio_etapa = time.perf_counter()
        duracao_seg = await _com_batimento(
            obter_duracao_ffprobe(saida_tmp), _cb, PCT_FIM_CAPITULOS, msg_duracao,
        )
        metricas.registrar_etapa("ffprobe", ms_desde(inicio_etapa))
        if _cancelar_flag:
            return _retorno_cancelado(jh)
        if not os.path.exists(saida_tmp):
            return {"ok": False, "erro": "Falha ao finalizar o arquivo de áudio.", "job": jh}
        tamanho_bytes = os.path.getsize(saida_tmp)
        if tamanho_bytes == 0:
            return {"ok": False, "erro": "Falha ao finalizar o arquivo de áudio.", "job": jh}

        if _cancelar_flag:
            return _retorno_cancelado(jh)
        try:
            os.replace(saida_tmp, saida_mp3)
        except OSError as e:
            logger.error(f"Falha ao publicar o arquivo de áudio final: {e}")
            return {"ok": False, "erro": f"Falha ao publicar o arquivo de áudio: {e}", "job": jh}
        publicado = True
    finally:
        if not publicado:
            _remover_temporario()

    duracao_str = formatar_duracao(duracao_seg)
    tam_mb      = round(tamanho_bytes / (1024 * 1024), 1)
    metricas.definir_tamanho(tamanho_bytes)

    try:
        _config.adicionar_historico(titulo, "MP3", voz, duracao_str, tam_mb)
    except Exception as e:
        logger.warning(f"Não foi possível registrar o histórico da conversão: {e}")
    _limpar_job(jh)

    # Duração em segundos: o texto "1min 5s" tem espaço e não cabe numa linha de etapa.
    _cb(100, linha_de_etapa("pronto", duracao_s=int(duracao_seg), tamanho_mb=tam_mb))
    return {
        "ok": True, "caminho": saida_mp3, "duracao": duracao_str, "tamanho_mb": tam_mb,
        "capitulos": caps_com_ts,
        # JSON numa string só: milhares de trechos atravessam a ponte Python→Kotlin de uma vez.
        "trechos_json": json.dumps(trechos, ensure_ascii=False),
    }


async def processar(
    texto: str,
    voz: str,
    velocidade: str = "+0%",
    tom: str = "+0Hz",
    estilo: str = "padrao",
    titulo: str = "Audiobook",
    saida_mp3: str = "",          # caminho completo do MP3 final; gerado automaticamente se vazio
    progress_cb: Optional[ProgressCallback] = None,
    capitulos_info: Optional[list] = None,  # [{"titulo", "inicio_chunk", "fim_chunk"}]
    blacklist=None,
    speaker_map_path: Optional[str] = None,
    etiquetas: Optional[dict] = None,
    zerar_cancelamento: bool = True,
    caminho_epub_capa: Optional[str] = None,
) -> dict:
    """
    Converte texto em audiobook MP3.

    Retorna:
        {"ok": True,  "caminho": "/path/to/file.mp3", "duracao": "1h 23min"}
        {"ok": False, "erro": "mensagem de erro"}

    Em ambos os casos o dict traz "metricas" (resumo de tempos, ver MetricasConversao) e o
    resumo é logado em INFO como "[METRICAS] ...", mesmo quando a conversão falha.
    """
    metricas = MetricasConversao()
    lotes: list = []
    # Prévia e job ativo são da conversão que começa agora: nada sobra de uma anterior.
    _apagar_previa()
    _zerar_job_ativo()
    # Vocabulário do livro: diz ao normalizador que "CASA" num título é palavra e "OAB" é sigla.
    try:
        from text_normalizer import registrar_vocabulario
        registrar_vocabulario("conversao", texto)
    except Exception as e:
        logger.warning(f"Vocabulário do livro não registrado: {e}")
    try:
        # Idioma do livro desta conversão (não o da leitura guiada): vozes multilíngues leem números no idioma dele.
        with com_idioma_do_livro(idioma_do_texto(texto)):
            resultado = await _processar_nucleo(
                texto, voz, velocidade, tom, estilo, titulo, saida_mp3, progress_cb,
                capitulos_info, blacklist, speaker_map_path, metricas=metricas, tarefas_lote=lotes,
                etiquetas=etiquetas, zerar_cancelamento=zerar_cancelamento, caminho_epub_capa=caminho_epub_capa,
            )
    finally:
        # Lotes da junção incremental ainda em voo não podem gravar depois que a conversão terminou
        # (erro ou retorno antecipado): espera o que sobrou antes de sair.
        if lotes:
            await asyncio.gather(*lotes, return_exceptions=True)
        # Fim da conversão (sucesso, erro ou pausa): a prévia só vale durante a geração.
        _zerar_job_ativo()
        _apagar_previa()
        try:
            logger.info(f"[METRICAS] {metricas.como_texto()}")
        except Exception:
            pass
    if isinstance(resultado, dict):
        resultado["metricas"] = metricas.resumo()
    return resultado


# A mesma lista de domain/FormatoDeLivro.kt (um teste do Kotlin compara as duas).
FORMATOS_SUPORTADOS = {
    ".epub", ".pdf", ".txt", ".md", ".docx", ".doc", ".mobi", ".azw3", ".fb2", ".html", ".htm", ".xhtml",
}


async def processar_arquivo(
    caminho_arquivo: str,
    voz: str,
    velocidade: str = "+0%",
    tom: str = "+0Hz",
    estilo: str = "padrao",
    saida_mp3: str = "",
    progress_cb: Optional[ProgressCallback] = None,
    blacklist: Optional[str] = "[]",
    etiquetas: Optional[dict] = None,
) -> dict:
    """
    Wrapper de alto nível: extrai texto do arquivo e chama processar().
    Suporta os formatos de FORMATOS_SUPORTADOS.

    Para EPUB/TXT/MD, o progress_cb recebe mensagens com "Capítulo X de N" quando
    o arquivo contém múltiplos capítulos detectáveis (capítulos viram chapter marks
    no MP3, navegáveis no player). PDF/DOCX/DOC/MOBI usam os capítulos do Leitor, sem mudar o texto narrado.
    """
    ext = Path(caminho_arquivo).suffix.lower()
    if ext not in FORMATOS_SUPORTADOS:
        return {"ok": False, "erro": f"Formato '{ext}' não suportado. Use: {', '.join(sorted(FORMATOS_SUPORTADOS))}"}

    # Zera antes da extração (e não só no começo da síntese): um Cancelar ou Pausar apertado enquanto o
    # texto é extraído não pode ser apagado depois e deixar a conversão seguir.
    _reset_cancelar()
    try:
        if progress_cb:
            progress_cb(0, linha_de_etapa("extraindo"))
        texto = extrair_texto_limpo(caminho_arquivo, ext)
    except Exception as e:
        return {"ok": False, "erro": f"Erro ao ler arquivo: {e}"}
    if _cancelar_flag:
        return {"ok": False, "erro": "Cancelado pelo usuário."}

    if not texto.strip():
        return {"ok": False, "erro": "O arquivo não contém texto extraível."}

    tamanho_antes_notas = len(texto)
    texto = remover_secao_notas_final(texto)
    if len(texto) < tamanho_antes_notas:
        logger.info(f"Seção de notas finais removida: {tamanho_antes_notas - len(texto)} caracteres.")

    titulo = Path(caminho_arquivo).stem
    stats  = contar_estatisticas(texto)

    # ── Progresso por capítulo e marcas no MP3 ────────────────────────────────
    cb_final = progress_cb

    capitulos_info_final: Optional[list] = None

    montado = None
    if ext in (".epub", ".txt", ".md"):
        montado = _montar_capitulos_info(texto, _config.get_chunk_limite())
    elif ext in (".pdf", ".docx", ".doc", ".mobi") and not _texto_muda_na_narracao(blacklist, estilo):
        montado = _montar_capitulos_do_arquivo(caminho_arquivo, texto)

    if montado is not None:
        capitulos_info_final, limites_chunks, total_chunks_estimado, total_caps = montado

        if progress_cb:
            def cb_com_capitulo(pct: int, msg: str) -> None:
                # O capítulo só é informado durante a síntese; depois dela, a mensagem é da etapa.
                if pct < PCT_FIM_SINTESE:
                    chunk_estimado = int(fracao_sintese(pct) * total_chunks_estimado)
                    cap_num = total_caps
                    for i, (ini, fim) in enumerate(limites_chunks):
                        if chunk_estimado < fim:
                            cap_num = i + 1
                            break
                    msg = f"{linha_de_etapa('capitulo', n=cap_num, total=total_caps)}\n{msg}"
                try:
                    progress_cb(pct, msg)
                except Exception:
                    pass

            cb_final = cb_com_capitulo

            progress_cb(1, linha_de_etapa(
                "resumo", formato=ext[1:].upper(), capitulos=total_caps, palavras=stats['palavras'],
            ))
    elif progress_cb:
        # Sem capítulos: o resumo não traz a contagem de capítulos (a tela mostra só formato e palavras).
        progress_cb(1, linha_de_etapa("resumo", formato=ext[1:].upper(), palavras=stats['palavras']))

    return await processar(
        texto=texto,
        voz=voz,
        velocidade=velocidade,
        tom=tom,
        estilo=estilo,
        titulo=titulo,
        saida_mp3=saida_mp3,
        progress_cb=cb_final,
        capitulos_info=capitulos_info_final,
        blacklist=blacklist,
        etiquetas=etiquetas,
        zerar_cancelamento=False,
        # A capa do MP3 sai do próprio EPUB quando ele tem uma (antes era sempre a capa gerada).
        caminho_epub_capa=caminho_arquivo if ext == ".epub" else None,
    )
