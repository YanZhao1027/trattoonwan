package it.frumorn.tratto.pdf

import kotlin.math.sqrt

/** Un singolo fotogramma deve poter restare interamente nella cache, anche a cavallo di due fogli. */
internal object BudgetPdf {
    const val CACHE_BYTES = 64 * 1024 * 1024
    private const val UTILI = 60 * 1024 * 1024 // margine per l'allineamento delle righe
    private const val LATO_MAX = 8192

    data class Chiave(val pagina: Int, val gradino: Int, val visibili: Int)

    fun dimensioni(chiave: Chiave, larghezza: Int, altezza: Int): Pair<Int, Int> {
        require(larghezza > 0 && altezza > 0 && chiave.visibili >= 1)
        val pixel = (UTILI / 4 / chiave.visibili).coerceAtLeast(1)
        val rapporto = altezza.toDouble() / larghezza
        val lato = minOf(chiave.gradino, sqrt(pixel / rapporto).toInt(),
            (LATO_MAX / rapporto).toInt(), pixel).coerceAtLeast(1)
        val h = (lato * rapporto).toInt().coerceIn(1, minOf(LATO_MAX, pixel / lato))
        return lato to h
    }
}
