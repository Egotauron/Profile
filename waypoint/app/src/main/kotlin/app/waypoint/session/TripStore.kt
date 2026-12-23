package app.waypoint.session

import android.util.AtomicFile
import app.waypoint.trip.TripSnapshot
import java.io.File
import kotlinx.serialization.json.Json

/**
 * The running trip on disk, so it can carry on if Android closes the app (low memory, an update, a
 * crash). One small file, replaced whole each time, never backed up: it holds where you're going.
 */
class TripStore(dir: File) {
    private val file = AtomicFile(File(dir, "running-trip.json"))
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Synchronized
    fun save(s: TripSnapshot) {
        val out = file.startWrite()
        try {
            out.write(json.encodeToString(TripSnapshot.serializer(), s).encodeToByteArray())
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
        }
    }

    /** Null when there's none, or it can't be read (an older version's): not worth an error. */
    @Synchronized
    fun load(): TripSnapshot? = runCatching {
        json.decodeFromString(TripSnapshot.serializer(), file.readFully().decodeToString())
    }.getOrNull()

    @Synchronized
    fun clear() = file.delete()
}
