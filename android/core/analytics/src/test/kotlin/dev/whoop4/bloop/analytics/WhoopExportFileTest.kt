package dev.whoop4.bloop.analytics

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Opt-in: fits a real WHOOP export folder named by the WHOOP_EXPORT_DIR environment variable and writes the report to
 * build/whoop-fit-report.txt. Skipped when the variable isn't set, so no personal data is needed for the normal tests.
 */
class WhoopExportFileTest {
    @Test fun fitsARealExport() {
        val dir = System.getenv("WHOOP_EXPORT_DIR")?.let(::File)
        assumeTrue(dir != null && dir.isDirectory)
        val files = dir!!.listFiles { f -> f.name.endsWith(".csv") }!!.associate { it.name to it.readText() }
        val r = WhoopFit.fit(WhoopExport.from(files)!!)
        val out = StringBuilder("cycles ${r.cycles}\n")
        r.fits.forEach { out.append("%-18s rows %4d  error %.2f -> %.2f %s  %s\n".format(it.name, it.rows, it.errorBefore, it.errorAfter, it.unit, if (it.used) "USED" else "kept")) }
        out.append(r.params.toString())
        File("build/whoop-fit-report.txt").writeText(out.toString())
    }
}
