package com.jonjonesbr.audiobookgen.tts;

interface IKittenSynthService {
    String synthesize(String text, String voiceId, String outPath, float speed, boolean paraReproducao);
    String preAquecer(String voiceId);
}
