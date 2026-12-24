package com.offlinecube.solver.core.storage

import com.offlinecube.solver.core.solver.TableCacheStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/**
 * Atomic file-backed implementation of [TableCacheStore] for persisting solver pruning tables.
 *
 * Writes go to a sibling temporary file, are flushed and fsynced, then moved atomically over
 * [file] so readers never observe a half-written cache after a crash or process kill.
 */
class FileTableCacheStore(
    private val file: File,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : TableCacheStore {

    private val mutex = Mutex()

    override suspend fun read(): ByteArray? = withContext(ioDispatcher) {
        mutex.withLock {
            val target = file.absoluteFile
            if (!target.isFile) return@withLock null
            val bytes = target.readBytes()
            if (bytes.isEmpty()) null else bytes
        }
    }

    override suspend fun write(bytes: ByteArray) = withContext(ioDispatcher) {
        mutex.withLock {
            val target = file.absoluteFile
            val parent = target.parentFile
            if (parent != null && !parent.exists()) {
                parent.mkdirs()
            }
            val tmp = siblingTempFile(target)
            try {
                FileOutputStream(tmp).use { out ->
                    out.write(bytes)
                    out.flush()
                    out.fd.sync()
                }
                moveAtomically(tmp.toPath(), target.toPath())
            } catch (t: Throwable) {
                if (tmp.exists()) {
                    tmp.delete()
                }
                throw t
            }
        }
    }

    override suspend fun clear() = withContext(ioDispatcher) {
        mutex.withLock {
            val target = file.absoluteFile
            val tmp = siblingTempFile(target)
            if (tmp.exists()) {
                tmp.delete()
            }
            if (target.exists()) {
                target.delete()
            }
        }
    }

    private fun siblingTempFile(target: File): File =
        File(target.parentFile, "${target.name}.tmp")

    private fun moveAtomically(source: Path, target: Path) {
        try {
            Files.move(
                source,
                target,
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING)
        }
    }
}
