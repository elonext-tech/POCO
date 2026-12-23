package com.elonext.poco.memory.android

import android.app.Application
import android.util.AtomicFile
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elonext.poco.memory.contracts.MemoryLevel
import com.elonext.poco.memory.recovery.ProcessRecovery
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

@RunWith(AndroidJUnit4::class)
@Config(sdk = [27, 29, 30, 34, 36])
class FileStateStoreTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val file = File(context.noBackupFilesDir, FileStateStore.NAME)
    private val store = FileStateStore(context)

    @Test fun savesOutsideBackupAndClears() {
        assertNull(store.load())
        store.save(byteArrayOf(1, 2))
        assertTrue(file.exists())
        assertArrayEquals(byteArrayOf(1, 2), FileStateStore(context).load())
        store.clear()
        assertNull(store.load())
    }

    @Test fun interruptedWriteKeepsThePreviousState() {
        store.save(byteArrayOf(1, 2))
        AtomicFile(file).startWrite().use { it.write(9) } // sem finishWrite, como em um encerramento
        assertArrayEquals(byteArrayOf(1, 2), FileStateStore(context).load())
    }

    @Test fun sizeIsBoundedBothWays() {
        store.save(ByteArray(FileStateStore.MAX_BYTES))
        assertEquals(FileStateStore.MAX_BYTES, store.load()!!.size)
        assertThrows(IllegalArgumentException::class.java) { store.save(ByteArray(FileStateStore.MAX_BYTES + 1)) }
        file.writeBytes(ByteArray(FileStateStore.MAX_BYTES + 1))
        assertThrows(IOException::class.java) { store.load() }
    }

    @Test fun recoverySurvivesANewProcessAndACorruptedFile() {
        ProcessRecovery(store, MemoryClock).save(MemoryLevel.CRITICAL, listOf("chat-q4"), cleanStop = false)
        val next = ProcessRecovery(FileStateStore(context), MemoryClock)
        assertEquals(listOf("chat-q4"), next.restore(emptyList()).suggestedModels)
        file.writeText("{")
        assertEquals("Estado corrompido", next.restore(emptyList()).discarded)
        assertNull(store.load())
    }
}
