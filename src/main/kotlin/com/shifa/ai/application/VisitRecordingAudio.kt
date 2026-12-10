package com.shifa.ai.application

import com.shifa.shared.config.ScribeProperties
import com.shifa.shared.storage.FileStorage
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.UUID
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

/**
 * Where the audio of a visit recording waits until it is written down. It sits in the file storage under a prefix
 * that no route serves ([com.shifa.shared.api.StoredFileController] knows other prefixes only), so it can be read
 * by the server alone, and it is removed as soon as the text exists or the doctor deletes the recording.
 */
@Component
class VisitRecordingAudio(
    private val storage: FileStorage,
    private val scribeProps: ScribeProperties,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** Stores the uploaded [file] and returns its key. Throws when the storage does not take it. */
    fun store(doctorId: Long, file: Path): String {
        val key = "$PREFIX/$doctorId/${UUID.randomUUID()}.${extension(file.fileName.toString())}"
        Files.newInputStream(file).use { storage.put(key, it, Files.size(file), null) }
        return key
    }

    /** A copy on disk for the speech service (the caller deletes it); null when the audio is no longer stored. */
    fun fetch(key: String): Path? {
        val resource = storage.open(key) ?: return null
        val target = Path.of(scribeProps.tempDir).resolve("${UUID.randomUUID()}.${extension(key)}")
        Files.createDirectories(target.parent)
        resource.inputStream.use { Files.copy(it, target, StandardCopyOption.REPLACE_EXISTING) }
        return target
    }

    /** Removes the audio; a failure is logged and never stops what the caller was doing. */
    fun remove(key: String) {
        try {
            storage.delete(key)
        } catch (e: Exception) {
            log.warn("Audio of a visit recording could not be removed: {}", e.message)
        }
    }

    private fun extension(name: String): String =
        name.substringAfterLast('.', "").takeIf { it.length in 1..MAX_EXTENSION_CHARS } ?: "m4a"

    private companion object {
        const val PREFIX = "visit-recordings"
        const val MAX_EXTENSION_CHARS = 5
    }
}
