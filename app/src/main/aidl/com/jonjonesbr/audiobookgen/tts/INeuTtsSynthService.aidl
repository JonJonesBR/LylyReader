package com.jonjonesbr.audiobookgen.tts;

/**
 * Síntese e criação de voz NeuTTS Mini 1 executadas no processo isolado :neutts.
 * synthesize devolve "" em sucesso (gravando o WAV em outPath e o sidecar de palavras em
 * outPath + ".words.json") ou a mensagem de erro.
 * createVoice devolve "" ou "WARN:<bitmask>" em sucesso, ou "ERR:<mensagem>" em erro.
 */
interface INeuTtsSynthService {
    String synthesize(String text, String voiceId, String outPath, boolean paraReproducao);
    String createVoice(
        String wav24kPath,
        String transcript,
        String language,
        String outMtvPath,
        boolean paraReproducao
    );
    String preAquecer(String voiceId);
}
