import asyncio
import sys
import types
from unittest.mock import MagicMock

import pytest

import config_android
import core_processor_android
import tts


def test_motor_da_voz_e_limites_azure():
    assert tts.motor_da_voz("azure-pt-BR-FranciscaNeural") == "azure"
    assert config_android.get_tts_workers("azure") == config_android.AZURE_TTS_WORKERS
    assert config_android.get_chunk_limite("azure") == config_android.AZURE_CHUNK_LIMITE
    assert "azure" in core_processor_android._MOTORES_DE_REDE


def test_motivo_config_azure():
    assert tts._motivo_eh_config_azure("azure http 401: unauthorized")
    assert tts._motivo_eh_config_azure("azure http 403: forbidden")
    assert tts._motivo_eh_config_azure("azure chave ausente")
    assert tts._motivo_eh_config_azure("azure regiao ausente")
    assert tts._motivo_eh_config_azure("azure regiao invalida")
    assert not tts._motivo_eh_config_azure("azure http 401: quota exceeded")
    assert not tts._motivo_eh_config_azure("azure http 503: service unavailable")


def _instalar_bridge_falsa(monkeypatch, bridge):
    pkg_com = types.ModuleType("com")
    pkg_jj = types.ModuleType("com.jonjonesbr")
    pkg_ab = types.ModuleType("com.jonjonesbr.audiobookgen")
    pkg_tts = types.ModuleType("com.jonjonesbr.audiobookgen.tts")
    pkg_tts.AzureSpeechSynthBridge = bridge
    monkeypatch.setitem(sys.modules, "com", pkg_com)
    monkeypatch.setitem(sys.modules, "com.jonjonesbr", pkg_jj)
    monkeypatch.setitem(sys.modules, "com.jonjonesbr.audiobookgen", pkg_ab)
    monkeypatch.setitem(sys.modules, "com.jonjonesbr.audiobookgen.tts", pkg_tts)


def test_converter_tts_auto_despacha_para_ponte_azure(monkeypatch, tmp_path):
    bridge = MagicMock()
    bridge.synthesize.return_value = True
    bridge.ultimoMotivo.return_value = None
    _instalar_bridge_falsa(monkeypatch, bridge)

    saida = str(tmp_path / "bloco.mp3")
    ok = asyncio.run(tts.converter_tts_auto("Olá mundo", "azure-pt-BR-FranciscaNeural", saida))

    assert ok is True
    bridge.synthesize.assert_called_once_with("Olá mundo", "azure-pt-BR-FranciscaNeural", saida)


def test_converter_tts_auto_azure_levanta_erro_de_chave_em_401(monkeypatch, tmp_path):
    bridge = MagicMock()
    bridge.synthesize.return_value = False
    bridge.ultimoMotivo.return_value = "azure http 401: invalid subscription key"
    _instalar_bridge_falsa(monkeypatch, bridge)

    with pytest.raises(tts.ErroDeChave):
        asyncio.run(
            tts.converter_tts_auto("Olá", "azure-pt-BR-AntonioNeural", str(tmp_path / "x.mp3"))
        )


def test_converter_tts_auto_azure_retorna_false_em_erro_transitorio(monkeypatch, tmp_path):
    bridge = MagicMock()
    bridge.synthesize.return_value = False
    bridge.ultimoMotivo.return_value = "azure http 503: temporarily unavailable"
    _instalar_bridge_falsa(monkeypatch, bridge)

    ok = asyncio.run(
        tts.converter_tts_auto("Olá", "azure-pt-BR-AntonioNeural", str(tmp_path / "y.mp3"))
    )
    assert ok is False
