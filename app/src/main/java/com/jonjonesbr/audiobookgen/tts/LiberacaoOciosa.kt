package com.jonjonesbr.audiobookgen.tts

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock

/**
 * Libera o motor ocioso sem nunca esperar a trava: roda na main thread do serviço, e esperar uma
 * síntese longa ali arrisca um ANR. Se houver síntese em andamento ou a trava estiver ocupada, não
 * libera nada e devolve false; o fim dessa síntese reagenda a liberação.
 */
internal inline fun ReentrantLock.liberarSeLivre(emUso: AtomicInteger, liberar: () -> Unit): Boolean {
    if (emUso.get() > 0 || !tryLock()) return false
    return try {
        // Uma síntese pode ter começado entre a primeira checagem e o tryLock: aí o motor fica.
        val livre = emUso.get() == 0
        if (livre) liberar()
        livre
    } finally {
        unlock()
    }
}
