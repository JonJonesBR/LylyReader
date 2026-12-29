package com.jonjonesbr.audiobookgen.ui

import android.text.method.LinkMovementMethod
import android.text.util.Linkify
import android.view.LayoutInflater
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.jonjonesbr.audiobookgen.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Texto completo da GPL-3.0, embutido nos assets (cópia byte a byte do LICENSE da raiz; ver LicencaEmbutidaTest). */
private const val ARQUIVO_GPL3 = "licencas/GPL-3.0.txt"

/** Permissão adicional GPL-3.0 §7 para ligação com libneutts.so (cópia de COPYING.EXCEPTION). */
private const val ARQUIVO_EXCECAO_NEUTTS = "licencas/NEUTTS-EXCECAO-GPL.txt"

/** Licença do runtime e dos pesos do NeuTTS Mini 1 (Neuphonic). */
private const val ARQUIVO_LICENCA_NEUTTS = "licencas/NEUTTS-LICENSE.txt"

/** Avisos de terceiros do runtime nativo do NeuTTS (llama.cpp, ggml, etc.). */
private const val ARQUIVO_TERCEIROS_NEUTTS = "licencas/NEUTTS-THIRD-PARTY-NOTICES.md"

/** Página oficial da licença, indicada quando o texto embutido não pode ser lido. */
private const val URL_GPL3 = "https://www.gnu.org/licenses/gpl-3.0.html"

/** Página da licença do NeuTTS, indicada quando o texto embutido não pode ser lido. */
private const val URL_NEUTTS_LICENCA = "https://github.com/neuphonic/neutts/blob/main/runtime/LICENSE"

private const val LARGURA_SEPARADOR = 48

/**
 * Aviso legal da GPL-3.0 (§0 e §5(d)) e da exceção §7 para o NeuTTS Open License 1.1: copyright,
 * ausência de garantia, direito de redistribuir e acesso aos textos completos embutidos no APK.
 */
internal fun mostrarAvisoDeLicenca(activity: AppCompatActivity, dialogos: DialogosAbertos) {
    val dialogo = AlertDialog.Builder(activity)
        .setTitle(R.string.licenca_titulo)
        .setMessage(R.string.licenca_aviso_mensagem)
        .setPositiveButton(R.string.licenca_ver_texto) { _, _ ->
            mostrarTextoDaLicenca(activity, dialogos, R.string.licenca_texto_titulo, listOf(ARQUIVO_GPL3), URL_GPL3)
        }
        .setNeutralButton(R.string.licenca_ver_neutts) { _, _ ->
            mostrarTextoDaLicenca(
                activity,
                dialogos,
                R.string.licenca_neutts_titulo,
                listOf(ARQUIVO_EXCECAO_NEUTTS, ARQUIVO_LICENCA_NEUTTS, ARQUIVO_TERCEIROS_NEUTTS),
                URL_NEUTTS_LICENCA,
            )
        }
        .setNegativeButton(R.string.licenca_fechar, null)
        .create()
    dialogos.mostrar(dialogo)
    // Depois de exibido, o TextView da mensagem já existe: só então dá para torná-lo clicável.
    dialogo.findViewById<TextView>(android.R.id.message)?.apply {
        Linkify.addLinks(this, Linkify.WEB_URLS)
        movementMethod = LinkMovementMethod.getInstance()
    }
}

/** Lê os textos embutidos fora da thread principal e os mostra num diálogo com rolagem, em fonte monoespaçada. */
private fun mostrarTextoDaLicenca(
    activity: AppCompatActivity,
    dialogos: DialogosAbertos,
    tituloRes: Int,
    arquivos: List<String>,
    urlFallback: String,
) {
    activity.lifecycleScope.launch {
        val texto = withContext(Dispatchers.IO) {
            runCatching {
                arquivos.joinToString(separator = "\n\n" + "─".repeat(LARGURA_SEPARADOR) + "\n\n") { caminho ->
                    activity.assets.open(caminho).bufferedReader().use { it.readText().trim() }
                }
            }.getOrNull()
        }
        if (texto == null) {
            Toast.makeText(activity, activity.getString(R.string.licenca_erro_leitura, urlFallback), Toast.LENGTH_LONG)
                .show()
            return@launch
        }
        val vista = LayoutInflater.from(activity).inflate(R.layout.dialog_texto_licenca, null)
        vista.findViewById<TextView>(R.id.tvTextoLicenca).text = texto
        val dialogo = AlertDialog.Builder(activity)
            .setTitle(tituloRes)
            .setView(vista)
            .setPositiveButton(R.string.licenca_fechar, null)
            .create()
        dialogos.mostrar(dialogo)
    }
}
