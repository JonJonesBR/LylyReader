package com.jonjonesbr.audiobookgen.ui

import android.content.Intent
import android.os.Looper
import android.view.View
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.AppPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = LeitorTesteApplication::class)
class OnboardingActivityTest {

    @Test
    fun voltarConcluiATourComoPular() {
        val app = RuntimeEnvironment.getApplication()
        AppPrefs(app).onboardingDone = false

        ActivityScenario.launch(OnboardingActivity::class.java).use { scenario ->
            shadowOf(Looper.getMainLooper()).idle()
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        }

        assertTrue(AppPrefs(app).onboardingDone)
    }

    @Test
    fun voltarNoModoRevisaoSoFechaSemMarcarATour() {
        val app = RuntimeEnvironment.getApplication()
        AppPrefs(app).onboardingDone = false
        val intent = Intent(app, OnboardingActivity::class.java)
            .putExtra(OnboardingActivity.EXTRA_REVISAO, true)

        ActivityScenario.launch<OnboardingActivity>(intent).use { scenario ->
            shadowOf(Looper.getMainLooper()).idle()
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        }

        assertFalse(AppPrefs(app).onboardingDone)
    }

    @Test
    fun tituloEhCabecalhoEIconeFicaDecorativo() {
        ActivityScenario.launch(OnboardingActivity::class.java).use { scenario ->
            shadowOf(Looper.getMainLooper()).idle()
            scenario.onActivity { activity ->
                val titulo = activity.findViewById<TextView>(R.id.tvOnboardingTitulo)
                assertTrue(titulo.isAccessibilityHeading)
                val icone = activity.findViewById<View>(R.id.ivOnboardingIcon)
                assertNull(icone.contentDescription)
                assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, icone.importantForAccessibility)
            }
        }
    }
}
