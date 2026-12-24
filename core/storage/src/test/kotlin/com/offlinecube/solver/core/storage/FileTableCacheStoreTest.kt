package com.offlinecube.solver.core.storage

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FileTableCacheStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun readMissingFileReturnsNull() = runTest {
        val target = File(tempFolder.root, "missing/min2phase_tables_v1.bin")
        val store = FileTableCacheStore(target)

        assertNull(store.read())
    }

    @Test
    fun readEmptyFileReturnsNull() = runTest {
        val target = File(tempFolder.root, "empty.bin")
        assertTrue(target.createNewFile())
        val store = FileTableCacheStore(target)

        assertNull(store.read())
    }

    @Test
    fun writeCreatesParentDirsAndRoundTripsExactBytes() = runTest {
        val target = File(tempFolder.root, "nested/cache/min2phase_tables_v1.bin")
        val tempSibling = File(target.parentFile, "${target.name}.tmp")
        val store = FileTableCacheStore(target)
        val payload = ByteArray(4096) { idx -> (idx * 31 + 7).toByte() }

        store.write(payload)

        assertTrue(target.isFile)
        assertFalse("Temp sibling file must be moved away after atomic write", tempSibling.exists())
        assertArrayEquals(payload, store.read())
    }

    @Test
    fun overwriteReplacesExistingBytesAtomically() = runTest {
        val target = File(tempFolder.root, "tables.bin")
        val tempSibling = File(target.parentFile, "${target.name}.tmp")
        val store = FileTableCacheStore(target)

        val first = byteArrayOf(0x4D, 0x32, 0x50, 0x31, 0x01, 0x02, 0x03)
        val second = byteArrayOf(0x4D, 0x32, 0x50, 0x31, 0x09, 0x0A)

        store.write(first)
        assertArrayEquals(first, store.read())

        store.write(second)
        assertFalse(tempSibling.exists())
        assertArrayEquals(second, store.read())
    }

    @Test
    fun clearDeletesTargetAndStaleTempFile() = runTest {
        val target = File(tempFolder.root, "tables.bin")
        val tempSibling = File(target.parentFile, "${target.name}.tmp")
        val store = FileTableCacheStore(target)

        store.write(byteArrayOf(1, 2, 3, 4))
        tempSibling.writeBytes(byteArrayOf(9, 9))
        assertTrue(target.exists())
        assertTrue(tempSibling.exists())

        store.clear()

        assertFalse(target.exists())
        assertFalse(tempSibling.exists())
        assertNull(store.read())

        // Clearing again when absent is a safe no-op.
        store.clear()
        assertNull(store.read())
    }
}
