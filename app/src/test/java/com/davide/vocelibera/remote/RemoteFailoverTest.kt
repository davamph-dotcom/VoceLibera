package com.davide.vocelibera.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Failover principale (notebook) + riserva (Sony) v2.3.0. */
class RemoteFailoverTest {

    private val primary = RemoteServerConfig(
        RemoteServerRole.PRIMARY, "http://100.100.1.2:8765", "tok-pc")
    private val backup = RemoteServerConfig(
        RemoteServerRole.BACKUP, "http://100.99.0.7:8765", "tok-sony")

    private fun cap(providers: List<String>, rapido: Boolean = true) =
        RemoteCapabilities(
            version = "1.0.0", providers = providers, ffmpeg = true,
            modelsDownloaded = mapOf("rapido" to rapido, "hq" to false),
            queued = 0, running = 0, maxUploadMb = 500)

    @Test
    fun primaryOkBackupNotProbed() {
        val probed = mutableListOf<RemoteServerRole>()
        val sel = selectRemoteServer(listOf(primary, backup)) { config ->
            probed += config.role
            cap(listOf("DmlExecutionProvider", "CPUExecutionProvider"))
        }
        assertEquals(listOf(RemoteServerRole.PRIMARY), probed)
        assertEquals(RemoteServerRole.PRIMARY, sel.selected?.config?.role)
        assertFalse(sel.usedBackup)
        assertNull(sel.primaryError)
        val notice = remoteSelectionNotice(sel, previousRole = null)
        assertTrue(notice.contains("Principale (notebook)"))
        assertTrue(notice.contains("100.100.1.2"))
        assertTrue(notice.contains("motore DirectML"))
    }

    @Test
    fun primaryDownFallsBackToBackup() {
        val probed = mutableListOf<RemoteServerRole>()
        val sel = selectRemoteServer(listOf(primary, backup)) { config ->
            probed += config.role
            if (config.role == RemoteServerRole.PRIMARY) {
                throw IllegalStateException("timeout")
            }
            cap(listOf("Android · CPU tutti i core"))
        }
        assertEquals(
            listOf(RemoteServerRole.PRIMARY, RemoteServerRole.BACKUP), probed)
        assertTrue(sel.usedBackup)
        assertEquals("timeout", sel.primaryError)
        val notice = remoteSelectionNotice(
            sel, previousRole = RemoteServerRole.PRIMARY, modelId = "rapido")
        assertTrue(notice.startsWith("⚠️ Server principale non raggiungibile"))
        assertTrue(notice.contains("Passo alla riserva"))
        assertTrue(notice.contains("Riserva (Sony al TV)"))
        assertTrue(notice.contains("motore Android"))
    }

    @Test
    fun returnToPrimaryIsAnnounced() {
        val sel = selectRemoteServer(listOf(primary, backup)) {
            cap(listOf("CPUExecutionProvider"))
        }
        val notice = remoteSelectionNotice(
            sel, previousRole = RemoteServerRole.BACKUP)
        assertTrue(notice.contains("di nuovo raggiungibile"))
        assertTrue(notice.contains("torno al principale"))
        assertTrue(notice.contains("motore CPU"))
    }

    @Test
    fun bothDownReportsBothErrors() {
        val sel = selectRemoteServer(listOf(primary, backup)) { config ->
            throw IllegalStateException(
                if (config.role == RemoteServerRole.PRIMARY) "pc spento"
                else "sony spento")
        }
        assertNull(sel.selected)
        assertEquals(2, sel.attempts.size)
        val notice = remoteSelectionNotice(sel, previousRole = null)
        assertTrue(notice.contains("Nessun server raggiungibile"))
        assertTrue(notice.contains("pc spento"))
        assertTrue(notice.contains("sony spento"))
    }

    @Test
    fun onlyBackupConfiguredSkipsPrimaryProbe() {
        val emptyPrimary = RemoteServerConfig(
            RemoteServerRole.PRIMARY, "", "")
        val probed = mutableListOf<RemoteServerRole>()
        val sel = selectRemoteServer(listOf(emptyPrimary, backup)) { config ->
            probed += config.role
            cap(listOf("Android · NNAPI"))
        }
        assertEquals(listOf(RemoteServerRole.BACKUP), probed)
        assertTrue(sel.usedBackup)
        assertNull(sel.primaryError)
        val notice = remoteSelectionNotice(sel, previousRole = null)
        assertTrue(notice.contains("principale non configurato"))
    }

    @Test
    fun nothingConfiguredNoProbe() {
        val sel = selectRemoteServer(
            listOf(
                RemoteServerConfig(RemoteServerRole.PRIMARY, "", ""),
                RemoteServerConfig(RemoteServerRole.BACKUP, "http://x", ""),
            )) { error("non deve sondare") }
        assertNull(sel.selected)
        assertTrue(sel.attempts.isEmpty())
        assertTrue(remoteSelectionNotice(sel, null)
            .contains("Nessun server remoto configurato"))
    }

    @Test
    fun backupModelMissingWarns() {
        val sel = selectRemoteServer(listOf(primary, backup)) { config ->
            if (config.role == RemoteServerRole.PRIMARY) {
                throw IllegalStateException("timeout")
            }
            cap(listOf("Android · CPU tutti i core"), rapido = false)
        }
        val notice = remoteSelectionNotice(
            sel, previousRole = null, modelId = "rapido")
        assertTrue(notice.contains("non risulta scaricato"))
        assertTrue(notice.contains("scaricalo sul Sony"))
    }

    @Test
    fun engineLabels() {
        assertEquals("DirectML", remoteEngineLabel("DmlExecutionProvider"))
        assertEquals("DirectML", remoteEngineLabel("DirectML"))
        assertEquals("CPU", remoteEngineLabel("CPUExecutionProvider"))
        assertEquals("CPU", remoteEngineLabel(null))
        assertEquals("CPU", remoteEngineLabel(""))
        assertEquals("CUDA", remoteEngineLabel("CUDAExecutionProvider"))
        assertEquals("Android · NNAPI",
            remoteEngineLabel("Android · NNAPI"))
        assertEquals("Android · NNAPI", remoteEngineLabel("NNAPI"))
        assertEquals("DirectML",
            cap(listOf("DmlExecutionProvider")).engineLabel)
        assertTrue(cap(listOf("DmlExecutionProvider")).summary()
            .contains("motore DirectML"))
    }

    @Test
    fun configuredNeedsUrlAndToken() {
        assertTrue(primary.configured)
        assertFalse(RemoteServerConfig(
            RemoteServerRole.BACKUP, "http://100.99.0.7:8765", "").configured)
        assertFalse(RemoteServerConfig(
            RemoteServerRole.BACKUP, "", "tok").configured)
        assertEquals("100.100.1.2", primary.host)
    }
}
