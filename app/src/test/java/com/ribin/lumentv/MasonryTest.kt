package com.ribin.lumentv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MasonryTest {
    private fun bottoms(cols: List<List<Pair<Int, androidx.compose.ui.unit.Dp>>>): List<Float> {
        val gap = 16f
        return cols.mapIndexed { c, list ->
            (if (c < 2) 300f + gap else 0f) + list.sumOf { (it.second.value + gap).toDouble() }.toFloat()
        }
    }

    @Test fun everyItemPlacedOnceInOrder() {
        for (n in 1..40) {
            val placed = masonryColumns(n).flatten().map { it.first }.sorted()
            assertEquals((1 until n).toList(), placed)
        }
    }

    @Test fun theColumnBesideTheHeroFillsFirst() {
        val cols = masonryColumns(4)
        assertEquals(listOf(1, 2), cols[2].map { it.first }) // beside the 300 dp hero
        assertEquals(listOf(3), cols[0].map { it.first })
    }

    @Test fun noColumnEndsMoreThanOneCardShort() {
        for (n in 2..60) {
            val b = bottoms(masonryColumns(n))
            val spread = b.max() - b.min()
            assertTrue("n=$n spread=$spread bottoms=$b", spread <= 250f + 16f) // tallest card + gap
        }
    }

    @Test fun eachColumnIsFilledInOrderTopToBottom() {
        for (col in masonryColumns(30)) {
            val idx = col.map { it.first }
            assertEquals(idx.sorted(), idx)
        }
    }
}
