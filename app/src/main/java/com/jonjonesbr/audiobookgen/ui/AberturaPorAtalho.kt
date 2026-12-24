package com.jonjonesbr.audiobookgen.ui

import android.app.Activity
import android.content.Intent
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.data.BibliotecaStore
import com.jonjonesbr.audiobookgen.domain.AtalhoDoIcone
import com.jonjonesbr.audiobookgen.domain.LivroBiblioteca
import com.jonjonesbr.audiobookgen.domain.RotaDoAtalho
import com.jonjonesbr.audiobookgen.domain.continuar
import com.jonjonesbr.audiobookgen.domain.rotaDoAtalho
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Leva o toque num atalho do ícone até a tela dele, sempre com a biblioteca embaixo (Voltar cai nela). */
class AberturaPorAtalho(private val activity: AppCompatActivity) {

    /** Devolve true: a activity espera a leitura do disco e se fecha no fim. */
    fun abrir(atalho: AtalhoDoIcone): Boolean {
        activity.lifecycleScope.launch {
            val livro = if (atalho == AtalhoDoIcone.CONTINUAR) livroRecente() else null
            abrirTela(MeusLivrosActivity::class.java)
            when (rotaDoAtalho(atalho, livro != null, AppPrefs(activity).onboardingDone)) {
                RotaDoAtalho.LEITOR_DO_RECENTE -> livro?.let {
                    AcoesDoLivro.abrirNoLeitor(activity, it, continuar = true)
                }
                RotaDoAtalho.BIBLIOTECA_AUDIOBOOKS -> abrirTela(LibraryActivity::class.java)
                RotaDoAtalho.BUSCAR_LIVROS -> abrirTela(BuscarLivrosActivity::class.java)
                RotaDoAtalho.BIBLIOTECA -> Unit // já aberta
            }
            activity.finish()
        }
        return true
    }

    private fun abrirTela(tela: Class<out Activity>) = activity.startActivity(Intent(activity, tela))

    /** Mesmo livro do cartão "Continuar" da tela inicial; livro apagado não está na lista, então não conta. */
    private suspend fun livroRecente(): LivroBiblioteca? = withContext(Dispatchers.IO) {
        val contexto = activity.applicationContext
        continuar(BibliotecaStore.listar(contexto)) { BibliotecaStore.progressoDe(contexto, it) }
    }
}
