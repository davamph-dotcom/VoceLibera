package com.davide.vocelibera.perf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PerformanceMonitorTest {

    @Test
    fun cpuPercentNormalizedOnAllCores() {
        // 4000 ms CPU in 1000 ms reali su 8 core = 4 core pieni = 50%.
        assertEquals(50f, cpuPercent(4000, 1000, 8), 0.01f)
        assertEquals(4f, cpuCores(4000, 1000, 8), 0.01f)
        // Saturazione totale e casi degeneri.
        assertEquals(100f, cpuPercent(8000, 1000, 8), 0.01f)
        assertEquals(100f, cpuPercent(99999, 1000, 8), 0.01f)
        assertEquals(0f, cpuPercent(100, 0, 8), 0.01f)
        assertEquals(0f, cpuPercent(100, 1000, 0), 0.01f)
    }

    @Test
    fun ringBufferKeepsOnlyWindow() {
        val buf = PerfRingBuffer<Int>(3)
        for (i in 1..5) buf.add(i)
        assertEquals(listOf(3, 4, 5), buf.snapshot())
        assertEquals(3, buf.size())
        buf.clear()
        assertTrue(buf.snapshot().isEmpty())
    }

    @Test
    fun summaryAveragesPeaksAndLog() {
        val samples = listOf(
            PerfSample(0, 40f, 3.2f, 300f, 200f, thermalStatus = 1),
            PerfSample(500, 80f, 6.4f, 500f, 350f, thermalStatus = 2),
            PerfSample(1000, 60f, 4.8f, 400f, 300f, thermalStatus = 1),
        )
        val s = summarizePerf(
            "separazione locale", "CPU tutti i core", samples, 120, 2500)!!
        assertEquals(60f, s.cpuAvgPercent, 0.01f)
        assertEquals(80f, s.cpuPeakPercent, 0.01f)
        assertEquals(400f, s.ramAvgMb, 0.01f)
        assertEquals(500f, s.ramPeakMb, 0.01f)
        assertEquals(2, s.thermalMax)
        val line = s.logLine()
        assertTrue(line.contains("CPU media 60,0%"))
        assertTrue(line.contains("2500 ms/blocco"))
        assertTrue(line.contains("CPU tutti i core"))
        assertNull(summarizePerf("x", "y", emptyList(), 0, null))
    }

    @Test
    fun thermalLabels() {
        assertEquals("nessuno", thermalLabel(0))
        assertEquals("moderato", thermalLabel(2))
        assertEquals("severo", thermalLabel(3))
    }
}
