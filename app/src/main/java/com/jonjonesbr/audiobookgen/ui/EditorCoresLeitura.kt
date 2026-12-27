package com.jonjonesbr.audiobookgen.ui

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.LayerDrawable
import android.text.SpannableString
import android.text.Spanned
import android.view.Gravity
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.domain.Camada
import com.jonjonesbr.audiobookgen.domain.CoresLeitura
import com.jonjonesbr.audiobookgen.domain.EstiloGrifo
import com.jonjonesbr.audiobookgen.domain.PaletaFavorita
import com.jonjonesbr.audiobookgen.domain.TemaLeitura
import com.jonjonesbr.audiobookgen.util.dpToPx
import java.util.Locale
import kotlin.math.roundToInt

private const val ICONE_DP = 20
private const val MARGEM_DP = 10
private const val BARRA_DP = 4
private const val CEM_POR_CENTO = 100f
private const val ALFA_OPACO = 255

private val titulos = mapOf(
    Camada.PAPEL to R.string.cores_papel,
    Camada.TEXTO to R.string.cores_texto,
    Camada.PARAGRAFO to R.string.cores_paragrafo,
    Camada.BARRA to R.string.cores_barra,
    Camada.TRECHO to R.string.cores_trecho,
    Camada.PALAVRA to R.string.cores_palavra
)

private val estilos = listOf(R.string.cores_preencher, R.string.cores_sublinhar, R.string.cores_contorno)

internal class EditorCoresLeitura(
    activity: AppCompatActivity,
    private val tema: TemaLeitura,
    private var base: Int,
    private var cores: CoresLeitura,
    private val aoAplicar: (Int, CoresLeitura) -> Unit
) : EditorPaleta(activity, false) {
    private val previa = PreviaGrifo(activity)
    private val estilo = conteudo.acao(R.string.cores_estilo) { escolherEstilo() }
    private val botoes = Camada.entries.associateWith { camada ->
        conteudo.acao(titulos.getValue(camada)) { escolherCor(camada) }
    }

    fun abrir() {
        conteudo.addView(previa.raiz, 0)
        conteudo.addView(TextView(activity).apply { setText(R.string.cores_ajuda) })
        atualizar()
        mostrar(R.string.cores_editor)
    }

    private fun atualizar() {
        val grifo = Grifo(tema, base, cores)
        previa.mostrar(grifo)
        estilo.rotulo(R.string.cores_estilo, activity.getString(estilos[cores.estilo.ordinal]))
        botoes.forEach { (camada, botao) ->
            val cor = grifo.cor(camada)
            val valor = if (camada.aceitaAlfa) {
                listOf(hex(cor), porcentagem(cor).toString() + "%").joinToString(" ")
            } else hex(cor)
            botao.rotulo(titulos.getValue(camada), valor)
            val lado = activity.dpToPx(ICONE_DP)
            botao.icon = ColorDrawable(cor)
            botao.iconTint = null
            botao.iconSize = lado
        }
    }

    private fun escolherEstilo() {
        val opcoes = estilos.map { activity.getString(it) }.toTypedArray()
        AlertDialog.Builder(activity).setTitle(R.string.cores_estilo)
            .setSingleChoiceItems(opcoes, cores.estilo.ordinal) { dialog, indice ->
                cores = cores.copy(estilo = EstiloGrifo.entries[indice])
                atualizar()
                dialog.dismiss()
            }.show()
    }

    private fun escolherCor(camada: Camada) {
        val inicial = Grifo(tema, base, cores).cor(camada)
        SeletorHex(activity, inicial, camada.aceitaAlfa) { cor ->
            Grifo(tema, base, cores.comCor(camada, cor))
        }.abrir(titulos.getValue(camada)) { cor ->
            cores = cores.comCor(camada, cor)
            atualizar()
        }
    }

    override fun atual(nome: String) = PaletaFavorita(nome, leitor = cores, base = base)

    override fun carregar(paleta: PaletaFavorita) {
        cores = paleta.leitor
        base = paleta.base
        atualizar()
    }

    override fun restaurar() = carregar(PaletaFavorita(""))

    override fun aplicar() = aoAplicar(base, cores)
}

private const val RGB = 0x00FFFFFF
internal fun hex(cor: Int): String = String.format(Locale.US, "#%06X", cor and RGB)
internal fun porcentagem(cor: Int) = (Color.alpha(cor) * CEM_POR_CENTO / ALFA_OPACO).roundToInt()

internal class PreviaGrifo(private val activity: AppCompatActivity) {
    val raiz = activity.coluna()
    private val papel = TextView(activity)
    private val exemplo = TextoComGrifo(activity)
    private val alerta = TextView(activity)
    private val frase = activity.getString(R.string.cor_destaque_previa_texto)

    init {
        val pad = activity.dpToPx(MARGEM_DP)
        raiz.setPadding(0, pad, 0, pad)
        papel.setPadding(pad, pad, pad, pad)
        exemplo.setPadding(pad, pad, pad, pad)
        papel.rotulo(R.string.cores_papel, activity.getString(R.string.cores_texto))
        alerta.setText(R.string.cores_contraste)
        raiz.addView(papel)
        raiz.addView(exemplo)
        raiz.addView(alerta)
    }

    fun mostrar(grifo: Grifo) {
        papel.setBackgroundColor(grifo.papel)
        papel.setTextColor(grifo.texto)
        val inicio = frase.lastIndexOf(' ', frase.length / 2) + 1
        val fim = frase.indexOf(' ', inicio).let { if (it < 0) frase.length else it }
        exemplo.text = SpannableString(frase).apply {
            setSpan(SpanDoTrechoLido(grifo.trecho, grifo.estilo), 0, inicio, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            aplicarPalavraAtual(inicio until fim, grifo)
        }
        exemplo.setTextColor(grifo.texto)
        val fundo = ColorDrawable(grifo.fundoNarrado)
        exemplo.background = LayerDrawable(arrayOf(fundo, ColorDrawable(grifo.barra))).apply {
            setLayerGravity(1, Gravity.START or Gravity.FILL_VERTICAL)
            setLayerWidth(1, activity.dpToPx(BARRA_DP))
        }
        alerta.visibility = if (grifo.contraste() < CONTRASTE_MIN) View.VISIBLE else View.GONE
    }

    private companion object {
        const val CONTRASTE_MIN = 4.5
    }
}
