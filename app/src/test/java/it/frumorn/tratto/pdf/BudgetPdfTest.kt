package it.frumorn.tratto.pdf

import org.junit.Assert.*
import org.junit.Test
import java.util.LinkedHashMap

class BudgetPdfTest {
    private fun dim(w: Int, h: Int, n: Int, g: Int = 3000) =
        BudgetPdf.dimensioni(BudgetPdf.Chiave(0, g, n), w, h)

    @Test fun singolaInvariata() {
        assertEquals(3000 to 4245, dim(595,842,1))
        assertEquals(300 to 424, dim(595,842,1,300))
        assertEquals(1800 to 1200, dim(900,600,2,1800))
    }

    @Test fun dueA4AlMassimoZoom() {
        val (w,h) = dim(595,842,2)
        assertTrue(w > 2300)
        assertTrue(2L * w * h * 4 <= BudgetPdf.CACHE_BYTES)
        assertTrue(kotlin.math.abs(h - w * 842.0 / 595) < 1)
    }

    @Test fun dimensioniENumeroPagineVariabili() {
        for (n in listOf(1,2,3,6,12,24,90)) for (g in listOf(300,450,675,1012,1518,2277,3000)) {
            for ((x,y) in listOf(1 to 100000, 595 to 842, 842 to 595, 120 to 787, 100000 to 1)) {
                val (w,h) = dim(x,y,n,g)
                assertTrue(w in 1..g && h in 1..8192)
                assertTrue(4L * n * w * h <= BudgetPdf.CACHE_BYTES)
            }
        }
    }

    @Test fun laCacheDeveStabilizzarsiSenzaNuoviRender() {
        fun render(vecchio: Boolean, n: Int): Int {
            val lru = LinkedHashMap<Int, Int>(4, .75f, true)
            var jobs = 0
            repeat(120) {
                for (i in 0 until n) if (lru[i] == null) {
                    val (w,h) = dim(595,842,if (vecchio) 1 else n)
                    lru[i] = w*h*4
                    jobs++
                    while (lru.values.sum() > BudgetPdf.CACHE_BYTES) lru.remove(lru.keys.first())
                }
            }
            return jobs
        }
        assertEquals(240,render(true,2))
        for (n in 1..8) assertEquals(n,render(false,n))
    }

    @Test fun cambioVisibilitaNonConfondeLeRichieste() {
        val a = BudgetPdf.Chiave(8,3000,1)
        assertNotEquals(a,a.copy(visibili=2))
        assertNotEquals(a,a.copy(pagina=9))
        assertNotEquals(a,a.copy(gradino=2277))
    }
}
