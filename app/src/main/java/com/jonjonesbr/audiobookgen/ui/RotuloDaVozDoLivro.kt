package com.jonjonesbr.audiobookgen.ui

import com.jonjonesbr.audiobookgen.domain.ehVozSupertonicV3
import com.jonjonesbr.audiobookgen.tts.KittenVozes
import com.jonjonesbr.audiobookgen.tts.ParadeeVozes
import com.jonjonesbr.audiobookgen.tts.PhononVozes
import com.jonjonesbr.audiobookgen.tts.PokkaVozes
import com.jonjonesbr.audiobookgen.tts.TinyVocaVozes

/** A ficha do livro e o painel de geração exibem o modelo específico da voz. */
internal fun rotuloDaVozDoLivro(vozId: String, motor: String, android: String): String? = when {
    ParadeeVozes.ehParadee(vozId) -> "Paradee"
    TinyVocaVozes.ehTinyVoca(vozId) -> "Tiny-Voca"
    KittenVozes.ehKitten(vozId) -> "KittenTTS 2"
    PokkaVozes.eh421M(vozId) -> "Pokka 421M"
    PokkaVozes.ehPokka(vozId) -> "Pokka Mini"
    PhononVozes.ehPacotePt(vozId) -> "Phonon PT"
    ehVozSupertonicV3(vozId) -> "Supertonic 3"
    else -> rotuloDoMotor(motor, android)
}

@Suppress("CyclomaticComplexMethod") // um `when` plano por motor
private fun rotuloDoMotor(motor: String, android: String): String? = when (motor) {
    "pocket" -> "Pocket TTS"
    "phonon" -> "Phonon"
    "moss" -> "MOSS Nano"
    "neutts" -> "NeuTTS Mini 1"
    "zonos" -> "ZONOS3-Mini"
    "pokka" -> "Pokka"
    "onnx" -> "Supertonic 2"
    "kokoro" -> "Paradee / Piper"
    "edge" -> "Edge"
    "gemini" -> "Gemini"
    "android" -> android
    "elevenlabs" -> "ElevenLabs"
    "openai" -> "OpenAI"
    "azure" -> "Azure Speech"
    else -> motor.takeIf { it.isNotBlank() }
}
