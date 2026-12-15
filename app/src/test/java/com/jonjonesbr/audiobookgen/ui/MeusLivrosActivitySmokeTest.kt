package com.jonjonesbr.audiobookgen.ui

import android.content.ComponentName
import android.os.Looper
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.service.AudioPlayerService
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = LeitorTesteApplication::class)
class MeusLivrosActivitySmokeTest {

    @Test
    fun abreSemCrashAposInicializarAtualizacaoController() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).declareComponentUnbindable(ComponentName(app, AudioPlayerService::class.java))
        val prefs = AppPrefs(app)
        prefs.onboardingDone = true
        prefs.ultimaChecagemAtualizacaoMs = System.currentTimeMillis()

        ActivityScenario.launch(MeusLivrosActivity::class.java).use { scenario ->
            shadowOf(Looper.getMainLooper()).idle()
            scenario.onActivity { activity ->
                assertEquals(Lifecycle.State.RESUMED, activity.lifecycle.currentState)
                // Botão de procurar atualizações na barra da tela inicial.
                val botao = activity.findViewById<android.view.View>(com.jonjonesbr.audiobookgen.R.id.btnAtualizarBib)
                assertEquals(android.view.View.VISIBLE, botao.visibility)
                val descricao = activity.getString(com.jonjonesbr.audiobookgen.R.string.atualizacao_procurar)
                assertEquals(descricao, botao.contentDescription)
                assertEquals(true, botao.hasOnClickListeners())
            }
        }
    }
}
