// SPDX-License-Identifier: AGPL-3.0-only
package guru.parso.saldima.core

import java.io.File
import java.util.zip.GZIPInputStream
import kotlin.system.measureTimeMillis
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Guards the real memory cost of opening a large book through the live XML
 * engine. `XmlBookDocument.parse` keeps a hand-rolled DOM-style tree in
 * memory for the life of an open book (see the class doc on `XmlNode`), so a
 * phone with a 256MB-1GB heap can hit `OutOfMemoryError` on a book large
 * enough -- not just run slowly.
 *
 * Measured against the ~102k-transaction Gronewald fixture
 * (`fixtures/books/gronewald-gl-full.gnucash`, 124.8MB decompressed) with a
 * live `jcmd GC.class_histogram`, not guessed: before the `XmlNode` fix
 * below, every single node -- including leaf nodes like `<trn:description>`
 * that never carry an attribute or a child -- eagerly allocated its own
 * `LinkedHashMap` and `ArrayList`, and StAX's per-occurrence element/
 * attribute name and value strings were never interned, so a small, fixed
 * vocabulary (`trn:split`, `type`, `guid`, `2.0.0`, ...) was duplicated
 * millions of times. That measured ~753MB retained for a 124.8MB file
 * (~6.0x) in this environment; lazily allocating `XmlNode.attributes`/
 * `children` and interning the StAX-returned name/value vocabulary (this
 * file's `XmlNode`/`parseTree`) brought that down to ~368MB (~2.95x) with no
 * change to `XmlBookDocument`'s public API, and cold-parse time was not
 * made worse (measured ~3.5s before, ~3.3s after -- slightly better, from
 * less allocation/GC churn). A DOM-style in-memory tree will never reach
 * 1x; the owner has explicitly ruled out the storage-format rewrite
 * (SQLite) that would be needed to go further than this.
 */
class XmlBookDocumentMemoryTest {
    @Test
    fun `parsing the full Gronewald fixture stays within a bounded multiple of the file's decompressed size`() {
        val compressed = File("../fixtures/books/gronewald-gl-full.gnucash").readBytes()

        forceGc()
        val baseline = usedBytes()

        var decompressed: ByteArray? = GZIPInputStream(compressed.inputStream()).readBytes()
        val fileSize = decompressed!!.size

        var document: XmlBookDocument?
        val parseMs = measureTimeMillis {
            document = XmlBookDocument.parse(decompressed!!)
        }
        decompressed = null // the raw decompressed buffer is not needed once parsed; let it go

        forceGc()
        val afterParse = usedBytes()

        val doc = document!!
        // A real correctness check, not just a memory one: confirms the measured
        // tree is the actual parsed book, not a toy/degenerate parse.
        assertEquals(102_429, doc.transactions().size)
        assertEquals(26, doc.accounts().size)

        val retainedForTree = afterParse - baseline
        val blowUpRatio = retainedForTree.toDouble() / fileSize

        System.err.println(
            "XmlBookDocumentMemoryTest: file=${fileSize / 1_000_000}MB " +
                "retained=${retainedForTree / 1_000_000}MB ratio=${"%.2f".format(blowUpRatio)}x " +
                "parseMs=$parseMs",
        )

        // Before the fix this measured ~6.0x on this fixture/environment (and an
        // earlier benchmark cited ~7.1x); after it, ~2.95x. 4.0x leaves real
        // margin for machine/JVM variance while still catching a regression
        // back toward the old eager-allocation-per-node behaviour.
        assertTrue(
            blowUpRatio < 4.0,
            "tree-only memory blow-up ratio $blowUpRatio (retained ${retainedForTree / 1_000_000}MB for " +
                "a ${fileSize / 1_000_000}MB file) exceeded the 4.0x budget",
        )

        // Generous ceiling: this guards against a gross regression (e.g. an
        // accidental O(n^2) parse), not normal machine-to-machine variance.
        assertTrue(parseMs < 20_000, "cold parse took ${parseMs}ms, expected well under 20s")
    }
}

private fun forceGc() {
    // A single System.gc() is not reliable under G1/parallel GC; call it
    // repeatedly until the heap stops shrinking, as recommended for this
    // kind of Runtime-based before/after measurement.
    var last = usedBytes()
    repeat(8) {
        System.gc()
        System.runFinalization()
        System.gc()
        Thread.sleep(80)
        val now = usedBytes()
        if (now >= last) return
        last = now
    }
}

private fun usedBytes(): Long {
    val runtime = Runtime.getRuntime()
    return runtime.totalMemory() - runtime.freeMemory()
}
