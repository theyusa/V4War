package io.nekohasekai.sagernet.tools.gps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GpxKmlCodecTest {

    @Test
    fun gpxEncodeDecodeRoundTripPreservesPointsAndEscapesXml() {
        val points = listOf(
            GpsPoint(41.0082, 28.9784, 35.5, "Start & Gate"),
            GpsPoint(41.0151, 28.9850, 42.0, "Midpoint <1>"),
            GpsPoint(41.0220, 28.9912, 18.0, "Finish"),
        )
        val xml = GpxKmlCodec.encodeGpx("Bosphorus & Route", points)
        assertTrue(xml.contains("Bosphorus &amp; Route"))

        val decoded = GpxKmlCodec.decodeAuto(xml, "bosphorus.gpx")
        assertEquals(3, decoded.size)
        assertEquals(41.0082, decoded[0].latitude, 1e-6)
        assertEquals(28.9784, decoded[0].longitude, 1e-6)
        assertEquals(35.5, decoded[0].altitudeMeters, 0.01)
        assertEquals("Start & Gate", decoded[0].name)
        assertEquals("Midpoint <1>", decoded[1].name)
    }

    @Test
    fun gpxFallsBackToRouteAndWaypoints() {
        val rteGpx = """
            <gpx version="1.1">
              <rte>
                <rtept lat="51.5072" lon="-0.1276"><ele>12.0</ele><name>London</name></rtept>
                <rtept lat="48.8566" lon="2.3522"><ele>35.0</ele><name>Paris</name></rtept>
              </rte>
            </gpx>
        """.trimIndent()
        val decoded = GpxKmlCodec.decodeGpx(rteGpx)
        assertEquals(2, decoded.size)
        assertEquals("London", decoded[0].name)
        assertEquals(-0.1276, decoded[0].longitude, 1e-6)
        assertEquals(48.8566, decoded[1].latitude, 1e-6)
    }

    @Test
    fun kmlEncodeDecodeRoundTripHandlesLonLatOrder() {
        val points = listOf(
            GpsPoint(35.6762, 139.6503, 40.0, "Tokyo"),
            GpsPoint(35.6895, 139.6917, 45.0, "Shinjuku"),
        )
        val kml = GpxKmlCodec.encodeKml("Tokyo Walk", points)
        assertTrue(kml.contains("139.6503000,35.6762000,40.00"))

        val decoded = GpxKmlCodec.decodeAuto(kml, "tokyo.kml")
        assertEquals(2, decoded.size)
        assertEquals(35.6762, decoded[0].latitude, 1e-6)
        assertEquals(139.6503, decoded[0].longitude, 1e-6)
        assertEquals(40.0, decoded[0].altitudeMeters, 0.01)
        assertEquals(35.6895, decoded[1].latitude, 1e-6)
        assertEquals(139.6917, decoded[1].longitude, 1e-6)
    }

    @Test
    fun malformedInputReturnsEmptyList() {
        assertTrue(GpxKmlCodec.decodeAuto("").isEmpty())
        assertTrue(GpxKmlCodec.decodeGpx("<gpx><trkpt lat=\"bad\" lon=\"0\"/></gpx>").isEmpty())
        assertTrue(GpxKmlCodec.decodeKml("<kml><coordinates>999,999,0</coordinates></kml>").isEmpty())
    }
}
