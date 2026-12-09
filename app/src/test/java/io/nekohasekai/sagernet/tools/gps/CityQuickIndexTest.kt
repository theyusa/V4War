package io.nekohasekai.sagernet.tools.gps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CityQuickIndexTest {

    @Test
    fun shippedCitiesMinJsonParsesCleanlyAndContainsCapitals() {
        val candidates = listOf(
            File("app/src/main/assets/gps/cities_min.json"),
            File("src/main/assets/gps/cities_min.json"),
        )
        val file = candidates.firstOrNull { it.isFile }
        assertNotNull("Expected assets/gps/cities_min.json to exist", file)

        val entries = CityQuickIndex.parseJson(file!!.readText())
        assertTrue("Expected at least 100 cities, got ${entries.size}", entries.size >= 100)
        assertTrue(entries.all { GeoMath.isValidCoordinate(it.latitude, it.longitude) })
        assertTrue(entries.any { it.name == "Tokyo" && it.countryCode == "JP" && it.isCapital })
        assertTrue(entries.any { it.name == "Istanbul" && it.countryCode == "TR" })
    }

    @Test
    fun nominatimAndGeoIpParsersHandleExpectedPayloads() {
        val nomJson = """
            [
              {"name":"Eiffel Tower","display_name":"Eiffel Tower, Paris, France","lat":"48.8583701","lon":"2.2944813"}
            ]
        """.trimIndent()
        val results = NominatimGeocoder.parseSearchResults(nomJson)
        assertEquals(1, results.size)
        assertEquals("Eiffel Tower", results[0].displayName)
        assertEquals(48.8583701, results[0].latitude, 1e-6)
        assertEquals(2.2944813, results[0].longitude, 1e-6)

        val ipWho = NominatimGeocoder.parseIpWhoLocation(
            """{"success":true,"ip":"198.51.100.1","country":"Germany","country_code":"DE","region":"Hesse","city":"Frankfurt","latitude":50.1109,"longitude":8.6821}""",
        )
        assertNotNull(ipWho)
        assertEquals("Frankfurt", ipWho!!.city)
        assertEquals(50.1109, ipWho.latitude, 1e-4)

        val ipInfo = NominatimGeocoder.parseIpInfoLocation(
            """{"ip":"203.0.113.5","city":"Singapore","region":"Singapore","country":"SG","loc":"1.2897,103.8501"}""",
        )
        assertNotNull(ipInfo)
        assertEquals("SG", ipInfo!!.countryCode)
        assertEquals(1.2897, ipInfo.latitude, 1e-4)
        assertEquals(103.8501, ipInfo.longitude, 1e-4)
    }
}
