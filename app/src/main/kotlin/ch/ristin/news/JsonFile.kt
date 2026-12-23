package ch.ristin.news

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** One value saved as JSON. */
class JsonFile<T>(private val file: File, private val serializer: KSerializer<T>) {
    private val json = Json { ignoreUnknownKeys = true }

    /** Returns null if the file is missing or damaged; the content is then simply fetched again. */
    fun load(): T? = try {
        json.decodeFromString(serializer, file.readText())
    } catch (_: IOException) {
        null
    } catch (_: SerializationException) {
        null
    }

    /** Saves what [value] returns once it is this call's turn. Errors (disk full) are ignored. */
    @Synchronized
    fun save(value: () -> T) {
        try {
            val temporary = File(file.path + ".tmp")
            temporary.writeText(json.encodeToString(serializer, value()))
            Files.move(
                temporary.toPath(), file.toPath(),
                StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: IOException) {
        }
    }
}
