package com.jonjonesbr.audiobookgen.ui

import android.content.Intent
import android.os.Looper
import androidx.test.core.app.ActivityScenario
import androidx.viewpager2.widget.ViewPager2
import com.jonjonesbr.audiobookgen.R
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = LeitorTesteApplication::class)
class HelpActivityTest {

    @Test
    fun cadaTopicoTemSuaPaginaNaAjuda() {
        val app = RuntimeEnvironment.getApplication()
        val intent = Intent(app, HelpActivity::class.java)

        ActivityScenario.launch<HelpActivity>(intent).use { scenario ->
            shadowOf(Looper.getMainLooper()).idle()
            scenario.onActivity { activity ->
                val pager = activity.findViewById<ViewPager2>(R.id.viewPagerOnboarding)
                assertEquals(HelpTopico.entries.size, pager.adapter?.itemCount)
            }
        }
    }

    @Test
    fun abreNoTopicoPedido() {
        val app = RuntimeEnvironment.getApplication()
        val topico = HelpTopico.ESTATISTICAS_ATALHOS
        val intent = Intent(app, HelpActivity::class.java)
            .putExtra("extra_topico", topico.ordinal)

        ActivityScenario.launch<HelpActivity>(intent).use { scenario ->
            shadowOf(Looper.getMainLooper()).idle()
            scenario.onActivity { activity ->
                val pager = activity.findViewById<ViewPager2>(R.id.viewPagerOnboarding)
                assertEquals(topico.ordinal, pager.currentItem)
            }
        }
    }
}
