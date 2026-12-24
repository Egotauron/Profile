package app.waypoint.providers

import app.waypoint.trip.LatLng
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.floor
import kotlin.math.sinh
import kotlin.math.asinh
import kotlin.math.tan

/** One of the places drawn on the map ("fuel", "cafe"…, OpenStreetMap's own words). */
data class Poi(val kind: String, val name: String?, val at: LatLng)

/** A map tile (the usual web-map grid). */
data class Tile(val z: Int, val x: Int, val y: Int) {
    companion object {
        fun of(p: LatLng, z: Int): Tile {
            val n = 1 shl z
            val x = floor((p.lng + 180) / 360 * n).toInt()
            val y = floor((1 - asinh(tan(Math.toRadians(p.lat))) / PI) / 2 * n).toInt()
            return Tile(z, x.coerceIn(0, n - 1), y.coerceIn(0, n - 1))
        }
    }
}

/**
 * Reads the places out of a vector map tile (Mapbox Vector Tile format: protobuf), and nothing
 * else: the "poi" layer's points of the [kinds] asked for.
 */
object PoiTile {
    fun read(bytes: ByteArray, tile: Tile, kinds: Set<String>): List<Poi> {
        val out = mutableListOf<Poi>()
        Reader(bytes).fields { field, value -> if (field == 3 && value is Slice) layer(value, tile, kinds, out) }
        return out
    }

    private fun layer(s: Slice, tile: Tile, kinds: Set<String>, out: MutableList<Poi>) {
        var name = ""
        var extent = 4096
        val keys = mutableListOf<String>()
        val values = mutableListOf<String?>()
        val features = mutableListOf<Slice>()
        s.reader().fields { field, v ->
            when {
                field == 1 && v is Slice -> name = v.text()
                field == 2 && v is Slice -> features += v
                field == 3 && v is Slice -> keys += v.text()
                field == 4 && v is Slice -> values += string(v)
                field == 5 && v is Long -> extent = v.toInt()
            }
        }
        if (name != "poi") return
        val kindKey = keys.indexOf("subclass")
        val nameKey = keys.indexOf("name")
        for (f in features) {
            var tags: Slice? = null
            var geometry: Slice? = null
            f.reader().fields { field, v ->
                if (field == 2 && v is Slice) tags = v
                if (field == 4 && v is Slice) geometry = v
            }
            var kind: String? = null
            var title: String? = null
            val t = tags?.reader() ?: continue
            while (!t.done()) {
                val k = t.varint().toInt()
                val v = t.varint().toInt()
                if (k == kindKey) kind = values.getOrNull(v)
                if (k == nameKey) title = values.getOrNull(v)
            }
            if (kind == null || kind !in kinds) continue
            val g = geometry?.reader() ?: continue
            if (g.varint() and 7L != 1L) continue // a point starts with "move to"
            val x = zigzag(g.varint())
            val y = zigzag(g.varint())
            // Tiles overlap a little; each place counts in the tile it's really in.
            if (x !in 0 until extent || y !in 0 until extent) continue
            out += Poi(kind, title?.trim()?.ifEmpty { null }, position(tile, x.toDouble() / extent, y.toDouble() / extent))
        }
    }

    private fun position(t: Tile, fx: Double, fy: Double): LatLng {
        val n = (1 shl t.z).toDouble()
        return LatLng(Math.toDegrees(atan(sinh(PI * (1 - 2 * (t.y + fy) / n)))), (t.x + fx) / n * 360 - 180)
    }

    private fun string(v: Slice): String? {
        var out: String? = null
        v.reader().fields { field, x -> if (field == 1 && x is Slice) out = x.text() }
        return out
    }

    private fun zigzag(n: Long): Int = ((n ushr 1) xor -(n and 1)).toInt()

    private class Slice(val bytes: ByteArray, val from: Int, val to: Int) {
        fun reader() = Reader(bytes, from, to)
        fun text() = String(bytes, from, to - from, Charsets.UTF_8)
    }

    /** Just enough protobuf: numbered fields that are numbers or blocks of bytes. */
    private class Reader(val b: ByteArray, var at: Int = 0, val end: Int = b.size) {
        fun done() = at >= end

        fun varint(): Long {
            var result = 0L
            var shift = 0
            while (true) {
                require(at < end && shift < 64) { "cut short" }
                val x = b[at++].toLong()
                result = result or ((x and 0x7f) shl shift)
                if (x >= 0) return result
                shift += 7
            }
        }

        inline fun fields(each: (Int, Any?) -> Unit) {
            while (!done()) {
                val key = varint()
                val value: Any? = when ((key and 7).toInt()) {
                    0 -> varint()
                    1 -> null.also { at += 8 }
                    2 -> {
                        val length = varint()
                        require(length in 0..(end - at).toLong()) { "cut short" }
                        Slice(b, at, at + length.toInt()).also { at += length.toInt() }
                    }
                    5 -> null.also { at += 4 }
                    else -> throw IllegalArgumentException("not a map tile")
                }
                each((key ushr 3).toInt(), value)
            }
        }
    }
}
