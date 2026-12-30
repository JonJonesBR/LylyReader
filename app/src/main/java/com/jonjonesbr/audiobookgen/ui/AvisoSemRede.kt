package com.jonjonesbr.audiobookgen.ui

/**
 * A leitura guiada deve abrir o aviso "sem internet" em vez do Toast? Só quando há erro, o motor do livro precisa
 * de rede e ou a conexão caiu ou o erro é o de falta de conexão. [erro] é a mensagem já traduzida que a guiada
 * guarda no estado.
 */
internal fun deveAbrirAvisoSemRede(
    erro: String?,
    motorExigeRede: Boolean,
    online: Boolean,
    textoSemConexao: String,
): Boolean {
    val semRede = !online || erro == textoSemConexao
    return erro != null && motorExigeRede && semRede
}
