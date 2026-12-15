package com.jonjonesbr.audiobookgen.tts

/**
 * Tamanho e SHA-256 de cada arquivo do Supertonic, na revisão fixa [REVISAO] do espelho no Hugging Face.
 *
 * O download confere cada arquivo contra esta lista e apaga o que não bater, como já fazem os outros motores
 * (Paradee, TinyVoca, Kitten, Phonon). A URL usa a revisão fixa, e não `main`: trocar os arquivos no Hugging Face
 * não muda o que o app baixa até esta lista ser atualizada junto.
 *
 * Valores calculados em 2026-12-15 a partir da revisão abaixo. Os estilos V2 embutidos no APK
 * (assets/supertonic/v2/voice_styles) têm os mesmos bytes.
 */
internal object SupertonicArquivos {
    const val REVISAO = "4f480ae07a43ae1a672b340ef315d9143122079f"

    data class Spec(val bytes: Long, val sha256: String)

    fun specsDa(versao: String): Map<String, Spec> = when (versao) {
        "v1" -> V1
        "v2" -> V2
        "v3" -> V3
        else -> emptyMap()
    }

    private val V1: Map<String, Spec> = mapOf(
        "onnx/duration_predictor.onnx" to Spec(
            bytes = 1500789L,
            sha256 = "b861580c56a0cba2a2b82aa697ecb3c5a163c3240c60a0ddfac369d21d054092",
        ),
        "onnx/text_encoder.onnx" to Spec(
            bytes = 27348373L,
            sha256 = "ba0c8ea74aeb5df00d21a89b8d47c71317f47120232e3deef95024dba37dbd88",
        ),
        "onnx/vector_estimator.onnx" to Spec(
            bytes = 132471364L,
            sha256 = "b3f82ecd2e9decc4e2236048b03628a1c1d5f14a792ba274a59b7325107aa6a6",
        ),
        "onnx/vocoder.onnx" to Spec(
            bytes = 101405066L,
            sha256 = "19bd51f47a186069c752403518a40f7ea4c647455056d2511f7249691ecddf7c",
        ),
        "onnx/tts.json" to Spec(
            bytes = 8645L,
            sha256 = "4dac5f986698a3ace9a97ea2545d43f6c8ba120d25e005f8c905128281be9b6d",
        ),
        "onnx/unicode_indexer.json" to Spec(
            bytes = 262134L,
            sha256 = "0c3800ba4fb1fc760c9070eb43a0ad5a68279ec165742591a68ea3edca452978",
        ),
        "voice_styles/M1.json" to Spec(
            bytes = 421053L,
            sha256 = "273c9ba6582d2e00383d8fbe2f5d660d86e8fba849c91ff695384d1a6e2e02f1",
        ),
        "voice_styles/M2.json" to Spec(
            bytes = 421027L,
            sha256 = "26898a9ec3de1b5bf8cc3f6cbf41930543ca0403f2201e12aad849691ff315dd",
        ),
        "voice_styles/M3.json" to Spec(
            bytes = 420483L,
            sha256 = "208b4f6d66ce68a1067602aa7e71b20d98d74a981ba14bdaa5df4df2c40e4068",
        ),
        "voice_styles/M4.json" to Spec(
            bytes = 420577L,
            sha256 = "733eec0e79cfd8e506368cdad0e863cf581d172caa31b9d412be613fd8649120",
        ),
        "voice_styles/M5.json" to Spec(
            bytes = 420456L,
            sha256 = "f0c80d2f423f8a916cf3a92ee4356d63622265a9ab34ea79994eb7f751d2d245",
        ),
        "voice_styles/F1.json" to Spec(
            bytes = 420622L,
            sha256 = "1450bcad84a2790eaf73f85e763dd5bae7c399f55d692c4835cf4f7686b5a10f",
        ),
        "voice_styles/F2.json" to Spec(
            bytes = 420905L,
            sha256 = "47c8d44445ef8ac8aae8ef5806feca21903483cbd4f1232e405184a40520a549",
        ),
        "voice_styles/F3.json" to Spec(
            bytes = 420019L,
            sha256 = "93d17bf5e967d11b9119877bab9e3c6a43350f9146a8db265abba102f29cdb36",
        ),
        "voice_styles/F4.json" to Spec(
            bytes = 420646L,
            sha256 = "325d8da46877089a67b7dfe1e59d04133d1f883754670af6b612a64b5ea697f2",
        ),
        "voice_styles/F5.json" to Spec(
            bytes = 420080L,
            sha256 = "72fd8e30dc65d2ad18a4bfdc48c925b5635219c1cb09a93096a81707bd2f695e",
        ),
    )

    private val V2: Map<String, Spec> = mapOf(
        "onnx/duration_predictor.onnx" to Spec(
            bytes = 1521526L,
            sha256 = "6d556b3691165c364be91dc0bd894656b5949f5acd2750d8ec2f954010845011",
        ),
        "onnx/text_encoder.onnx" to Spec(
            bytes = 27431318L,
            sha256 = "dd5f535ed629f7df86071043e15f541ce1b2ab7f1bdbce4c7892b307bca79fa3",
        ),
        "onnx/vector_estimator.onnx" to Spec(
            bytes = 132471364L,
            sha256 = "105e9d66fd8756876b210a6b4aa03fc393b1eaca3a8dadcc8d9a3bc785c86a35",
        ),
        "onnx/vocoder.onnx" to Spec(
            bytes = 101405066L,
            sha256 = "19bd51f47a186069c752403518a40f7ea4c647455056d2511f7249691ecddf7c",
        ),
        "onnx/tts.json" to Spec(
            bytes = 8699L,
            sha256 = "ee531d9af9b80438a2ed703e22155ee6c83b12595ab22fd3bb6de94c7502fe96",
        ),
        "onnx/unicode_indexer.json" to Spec(
            bytes = 262196L,
            sha256 = "b7662a73a0703f43b97c0f2e089f8e8325e26f5d841aca393b5a54c509c92df1",
        ),
        "voice_styles/M1.json" to Spec(
            bytes = 420510L,
            sha256 = "a04c823cbda6dd1c7de131ec68fea83bbb70d7f29d61623304eb871e3b83b5a1",
        ),
        "voice_styles/M2.json" to Spec(
            bytes = 420285L,
            sha256 = "7ddd07bf873a3fd67d09ef4e8293b486beb658158b47e371166198e4c6926072",
        ),
        "voice_styles/M3.json" to Spec(
            bytes = 420005L,
            sha256 = "e8e77a56459e4dc8cdfeb88e6f778dc9a0adf22e1184414f4b0e82a5d1edbe72",
        ),
        "voice_styles/M4.json" to Spec(
            bytes = 419957L,
            sha256 = "95322725e4d25d9ed4e7dcccbf0f3726b0e9a2471d876b7942373218dbd30174",
        ),
        "voice_styles/M5.json" to Spec(
            bytes = 419619L,
            sha256 = "be52f82327da63ff18481ce2dd8060c7df432e0168d748745ef3e21b92d706a5",
        ),
        "voice_styles/F1.json" to Spec(
            bytes = 420050L,
            sha256 = "6106950ebeb8a5da29ea22075f605db659cd07dbc288a68292543d9129aa250f",
        ),
        "voice_styles/F2.json" to Spec(
            bytes = 420293L,
            sha256 = "8b97feb16d79ac0447136796708feac5f83dbabe92a5be1168212653c38729ae",
        ),
        "voice_styles/F3.json" to Spec(
            bytes = 419887L,
            sha256 = "7eda5bccb4e6eb7f228fa182462d5fcf982d77628234603599027f0734d70c29",
        ),
        "voice_styles/F4.json" to Spec(
            bytes = 419642L,
            sha256 = "e056fc2bee393edc8bff761eb28f33fb461e8dad828c3b05348a010ac1b7bb79",
        ),
        "voice_styles/F5.json" to Spec(
            bytes = 419709L,
            sha256 = "ce7645ad7e3c13cca04e0d62bf890ef9ac401988005ba8f5e9c9b59257bc6931",
        ),
    )

    private val V3: Map<String, Spec> = mapOf(
        "onnx/duration_predictor.onnx" to Spec(
            bytes = 3700147L,
            sha256 = "c3eb91414d5ff8a7a239b7fe9e34e7e2bf8a8140d8375ffb14718b1c639325db",
        ),
        "onnx/text_encoder.onnx" to Spec(
            bytes = 36416150L,
            sha256 = "c7befd5ea8c3119769e8a6c1486c4edc6a3bc8365c67621c881bbb774b9902ff",
        ),
        "onnx/vector_estimator.onnx" to Spec(
            bytes = 256534781L,
            sha256 = "883ac868ea0275ef0e991524dc64f16b3c0376efd7c320af6b53f5b780d7c61c",
        ),
        "onnx/vocoder.onnx" to Spec(
            bytes = 101424195L,
            sha256 = "085de76dd8e8d5836d6ca66826601f615939218f90e519f70ee8a36ed2a4c4ba",
        ),
        "onnx/tts.json" to Spec(
            bytes = 8253L,
            sha256 = "42078d3aef1cd43ab43021f3c54f47d2d75ceb4e75f627f118890128b06a0d09",
        ),
        "onnx/unicode_indexer.json" to Spec(
            bytes = 277676L,
            sha256 = "9bf7346e43883a81f8645c81224f786d43c5b57f3641f6e7671a7d6c493cb24f",
        ),
        "voice_styles/M1.json" to Spec(
            bytes = 291748L,
            sha256 = "e35604687f5d23694b8e91593a93eec0e4eca6c0b02bb8ed69139ab2ea6b0a5b",
        ),
        "voice_styles/M2.json" to Spec(
            bytes = 292055L,
            sha256 = "b76cbf62bac707c710cf0ae5aba5e31eea1a6339a9734bfae33ab98499534a50",
        ),
        "voice_styles/M3.json" to Spec(
            bytes = 290198L,
            sha256 = "ea1ac35ccb91b0d7ecad533a2fbd0eec10c91513d8951e3b25fbba99954e159b",
        ),
        "voice_styles/M4.json" to Spec(
            bytes = 291522L,
            sha256 = "ca8eefad4fcd989c9379032ff3e50738adc547eeb5e221b82593a6d7b3bac303",
        ),
        "voice_styles/M5.json" to Spec(
            bytes = 291469L,
            sha256 = "dd22b92740314321f8ae11c5e87f8dd60d060f15dd3a632b5adf77f471f77af2",
        ),
        "voice_styles/F1.json" to Spec(
            bytes = 292046L,
            sha256 = "bbdec6ee00231c2c742ad05483df5334cab3b52fda3ba38e6a07059c4563dbc2",
        ),
        "voice_styles/F2.json" to Spec(
            bytes = 292423L,
            sha256 = "7c722c6a72707b1a77f035d67f0d1351ba187738e06f7683e8c72b1df3477fc6",
        ),
        "voice_styles/F3.json" to Spec(
            bytes = 290794L,
            sha256 = "12f6ef2573baa2defa1128069cb59f203e3ab67c92af77b42df8a0e3a2f7c6ab",
        ),
        "voice_styles/F4.json" to Spec(
            bytes = 291808L,
            sha256 = "c2fa764c1225a76dfc3e2c73e8aa4f70d9ee48793860eb34c295fff01c2e032b",
        ),
        "voice_styles/F5.json" to Spec(
            bytes = 291479L,
            sha256 = "45966e73316415626cf41a7d1c6f3b4c70dbc1ba2bee5c1978ef0ce33244fc8d",
        ),
    )
}
