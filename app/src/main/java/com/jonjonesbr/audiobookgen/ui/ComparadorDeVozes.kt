package com.jonjonesbr.audiobookgen.ui

import android.content.Context
import android.os.Bundle
import android.text.InputFilter
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.domain.Comparacao
import com.jonjonesbr.audiobookgen.domain.RITMO_COMPARACAO
import com.jonjonesbr.audiobookgen.domain.RITMO_CONVERSAO_MAX
import com.jonjonesbr.audiobookgen.domain.RITMO_CONVERSAO_MIN
import com.jonjonesbr.audiobookgen.domain.SuporteDoRitmo
import com.jonjonesbr.audiobookgen.domain.posicaoDoRitmo
import com.jonjonesbr.audiobookgen.domain.ritmoDaPosicao
import com.jonjonesbr.audiobookgen.domain.suporteDoRitmo
import com.jonjonesbr.audiobookgen.util.VoiceCatalog
import com.jonjonesbr.audiobookgen.util.VoiceOption

private const val LIMITE_TRECHO = 300
private const val LINHAS_TRECHO = 5
private const val PASSO_DO_RITMO = 5
internal const val RITMO_ELEVENLABS_MIN = 70
internal const val RITMO_ELEVENLABS_MAX = 120
internal const val RITMO_FIXO = "ritmo_fixo"
internal const val TRECHO_INICIAL = "trecho_inicial"
internal const val TRECHO_FIXO = "trecho_fixo"
/** Pede para abrir a revisão do trecho assim que a lista aparecer (veio de uma seleção de texto). */
internal const val REVISAR_TRECHO = "revisar_trecho"
private const val JUNTADOR = 0x200D
private const val TOM_DE_PELE_INICIAL = 0x1F3FB
private const val TOM_DE_PELE_FINAL = 0x1F3FF
private const val ETIQUETA_INICIAL = 0xE0020
private const val ETIQUETA_FINAL = 0xE007F
private const val BANDEIRA_INICIAL = 0x1F1E6
private const val BANDEIRA_FINAL = 0x1F1FF

internal fun trechoParaComparar(texto: String?): String? =
    texto?.trim()?.takeIf { it.isNotEmpty() }?.let { cortarNoFimDeFrase(it, LIMITE_TRECHO) }

/** Trecho que o campo da comparação mostra: a seleção explícita, depois o visível e por fim a amostra em cache. */
internal fun trechoInicialDaComparacao(selecao: String?, visivel: () -> String?, cache: String?): String =
    trechoParaComparar(selecao) ?: trechoParaComparar(visivel()) ?: cache.orEmpty()

/** Maior posição até [limite] em que dá para cortar [texto] sem partir emoji nem letra com acento combinado. */
internal fun corteSemPartirCaractere(texto: String, limite: Int): Int {
    var i = limite.coerceIn(0, texto.length)
    while (i > 0 && i < texto.length && parteCaractere(texto, i)) i--
    return i
}

private fun parteCaractere(texto: String, i: Int): Boolean {
    val meioDoPar = texto[i].isLowSurrogate() && texto[i - 1].isHighSurrogate()
    return meioDoPar || estendeCaractere(texto.codePointAt(i)) || texto.codePointBefore(i) == JUNTADOR ||
        meioDeBandeira(texto, i)
}

private fun estendeCaractere(codigo: Int): Boolean {
    val tipo = Character.getType(codigo)
    val marca = tipo == Character.NON_SPACING_MARK.toInt() || tipo == Character.ENCLOSING_MARK.toInt() ||
        tipo == Character.COMBINING_SPACING_MARK.toInt()
    return marca || codigo == JUNTADOR || codigo in TOM_DE_PELE_INICIAL..TOM_DE_PELE_FINAL ||
        codigo in ETIQUETA_INICIAL..ETIQUETA_FINAL
}

/** Bandeira são dois indicadores regionais: não corta entre os dois de um par. */
private fun meioDeBandeira(texto: String, i: Int): Boolean {
    val indicador = BANDEIRA_INICIAL..BANDEIRA_FINAL
    if (texto.codePointAt(i) !in indicador) return false
    var antes = 0
    var j = i
    while (j > 0 && texto.codePointBefore(j) in indicador) {
        j -= Character.charCount(texto.codePointBefore(j))
        antes++
    }
    return antes % 2 == 1
}

// A prévia pode chegar pelo callback direto ou pelo fragment result após rotação.
internal fun AppCompatActivity.comparacaoAtual(): Comparacao? =
    supportFragmentManager.fragments.filterIsInstance<VoiceBottomSheet>()
        .lastOrNull { it.view != null }?.comparador?.comparacao

/** Avisa quando a voz não consegue falar no ritmo escolhido, em vez de deixar parecer que mudou. */
internal fun Context.avisarRitmoDaComparacao(voz: VoiceOption, comparacao: Comparacao?) {
    if (comparacao == null) return
    val aviso = when (suporteDoRitmo(VoiceCatalog.effectiveEngine(voz.id, voz.engine), comparacao.ritmo)) {
        SuporteDoRitmo.COMPLETO -> return
        SuporteDoRitmo.SEM_AJUSTE -> getString(R.string.comparar_ritmo_sem_ajuste)
        SuporteDoRitmo.LIMITADO ->
            getString(R.string.comparar_ritmo_limitado, RITMO_ELEVENLABS_MIN, RITMO_ELEVENLABS_MAX)
    }
    Toast.makeText(this, aviso, Toast.LENGTH_SHORT).show()
}

internal class ComparadorDeVozes {
    var trecho: String? = null
        private set
    private var ritmo = RITMO_COMPARACAO
    private var dialogo: AlertDialog? = null
    private var revisar = false

    val comparacao: Comparacao? get() = trecho?.let { Comparacao(it, ritmo) }

    fun restaurarArgumentos(args: Bundle?) {
        restaurar(args?.let(::ler))
        revisar = args?.getBoolean(REVISAR_TRECHO) == true
    }

    fun salvar(bundle: Bundle) = gravar(bundle, comparacao)

    fun fechar() {
        dialogo?.dismiss()
        dialogo = null
    }

    fun configurar(view: View, inicial: String?, estado: Bundle?, parar: () -> Unit) {
        if (inicial == null) return
        if (estado != null) restaurar(ler(estado))
        val botao = view.findViewById<Button>(R.id.btnCompararVozes)
        botao.visibility = View.VISIBLE
        atualizar(botao)
        botao.setOnClickListener {
            parar()
            abrirRevisao(botao, inicial)
        }
        // Só na primeira abertura (no giro, o trecho já está salvo). Por post: a revisão fica por cima da lista.
        if (revisar && estado == null) botao.post { botao.performClick() }
    }

    private fun restaurar(comparacao: Comparacao?) {
        trecho = comparacao?.trecho
        ritmo = comparacao?.ritmo ?: RITMO_COMPARACAO
    }

    private fun atualizar(botao: Button) {
        botao.text = if (trecho == null) {
            botao.context.getString(R.string.comparar_vozes)
        } else {
            botao.context.getString(R.string.comparando_vozes, ritmo)
        }
    }

    private fun abrirRevisao(botao: Button, inicial: String) {
        val contexto = botao.context
        val conteudo = LayoutInflater.from(contexto).inflate(R.layout.dialog_comparar_vozes, null)
        val campo = conteudo.findViewById<EditText>(R.id.etTrechoComparacao)
        campo.filters = arrayOf(InputFilter.LengthFilter(LIMITE_TRECHO))
        campo.maxLines = LINHAS_TRECHO
        campo.setText(trecho ?: inicial)
        val barra = conteudo.findViewById<SeekBar>(R.id.sbRitmoComparacao)
        ligarRitmo(barra, conteudo.findViewById(R.id.tvRitmoComparacao))
        dialogo = AlertDialog.Builder(contexto)
            .setTitle(R.string.comparar_vozes)
            .setView(conteudo)
            .setPositiveButton(R.string.comparar_usar, null)
            .setNeutralButton(R.string.comparar_desativar) { _, _ ->
                restaurar(null)
                atualizar(botao)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
            .also { aberto -> confirmarTrecho(aberto, campo, barra, botao) }
    }

    private fun ligarRitmo(barra: SeekBar, rotulo: TextView) {
        fun mostrar(valor: Int) {
            rotulo.text = rotulo.context.getString(R.string.comparar_ritmo, valor)
            ViewCompat.setStateDescription(barra, rotulo.text)
        }
        barra.max = RITMO_CONVERSAO_MAX - RITMO_CONVERSAO_MIN
        barra.keyProgressIncrement = PASSO_DO_RITMO
        barra.progress = posicaoDoRitmo(ritmo)
        mostrar(ritmo)
        barra.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) =
                mostrar(ritmoDaPosicao(progress))

            override fun onStartTrackingTouch(seekBar: SeekBar) = Unit

            override fun onStopTrackingTouch(seekBar: SeekBar) = Unit
        })
    }

    /** "Usar trecho" com o campo vazio não fecha: pede a revisão. */
    private fun confirmarTrecho(aberto: AlertDialog, campo: EditText, barra: SeekBar, botao: Button) {
        aberto.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val texto = trechoParaComparar(campo.text.toString())
            if (texto == null) {
                campo.error = campo.context.getString(R.string.comparar_vazio)
            } else {
                restaurar(Comparacao(texto, ritmoDaPosicao(barra.progress)))
                atualizar(botao)
                aberto.dismiss()
            }
        }
    }

    companion object {
        fun ler(bundle: Bundle): Comparacao? = bundle.getString(TRECHO_FIXO)?.let {
            Comparacao(it, bundle.getInt(RITMO_FIXO, RITMO_COMPARACAO))
        }

        fun gravar(bundle: Bundle, comparacao: Comparacao?) {
            bundle.putString(TRECHO_FIXO, comparacao?.trecho)
            bundle.putInt(RITMO_FIXO, comparacao?.ritmo ?: RITMO_COMPARACAO)
        }
    }
}
