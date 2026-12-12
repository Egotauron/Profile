package app.waypoint

import app.waypoint.data.defaultUnits
import app.waypoint.data.voiceLanguage
import app.waypoint.trip.DistanceUnits
import app.waypoint.ui.Licences
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals

class LicencesTest {
    @Test
    fun `reads the libraries and their licence texts`() {
        val json = """
            {"metadata":{},"libraries":[
              {"uniqueId":"com.squareup.okhttp3:okhttp","artifactVersion":"5.3.2","name":"OkHttp","licenses":["Apache-2.0"]},
              {"uniqueId":"org.example:noname","artifactVersion":"1.0","name":"","licenses":[]}
            ],
            "licenses":{"Apache-2.0":{"name":"Apache License 2.0","content":"Licensed under the Apache License","url":"https://www.apache.org/licenses/LICENSE-2.0"}}}
        """.trimIndent()
        val libs = Licences.parse(json)
        assertEquals(listOf("OkHttp", "org.example:noname"), libs.map { it.name })
        assertEquals(listOf("Apache License 2.0" to "Licensed under the Apache License"), libs[0].licences)
        assertEquals(emptyList<Pair<String, String>>(), libs[1].licences)
    }

    @Test
    fun `distances follow the phone's region`() {
        assertEquals(DistanceUnits.MILES, defaultUnits("GB"))
        assertEquals(DistanceUnits.MILES, defaultUnits("us"))
        assertEquals(DistanceUnits.KILOMETERS, defaultUnits("IT"))
        assertEquals(DistanceUnits.KILOMETERS, defaultUnits(""))
    }

    @Test
    fun `directions follow the phone's language`() {
        assertEquals("it-IT", voiceLanguage(Locale.ITALY))
        assertEquals("en-GB", voiceLanguage(Locale.UK))
        assertEquals("en-GB", voiceLanguage(Locale.ROOT))
    }
}
