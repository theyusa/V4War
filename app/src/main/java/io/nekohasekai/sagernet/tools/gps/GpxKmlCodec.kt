package io.nekohasekai.sagernet.tools.gps

import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.StringReader
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Pure GPX 1.1 and KML 2.2 encoder/decoder for route waypoints and tracks.
 */
object GpxKmlCodec {

    fun decodeAuto(content: String, fileNameHint: String = ""): List<GpsPoint> {
        val trimmed = content.trim()
        if (trimmed.isEmpty()) return emptyList()
        val hint = fileNameHint.lowercase(Locale.US)
        return when {
            hint.endsWith(".kml") -> decodeKml(trimmed)
            hint.endsWith(".gpx") -> decodeGpx(trimmed)
            trimmed.contains("<kml", ignoreCase = true) -> decodeKml(trimmed)
            else -> decodeGpx(trimmed)
        }
    }

    fun decodeGpx(xml: String): List<GpsPoint> {
        val doc = parseXml(xml) ?: return emptyList()
        val trkpts = parseGpxElements(doc.getElementsByTagName("trkpt"))
        if (trkpts.isNotEmpty()) return trkpts
        val rtepts = parseGpxElements(doc.getElementsByTagName("rtept"))
        if (rtepts.isNotEmpty()) return rtepts
        return parseGpxElements(doc.getElementsByTagName("wpt"))
    }

    private fun parseGpxElements(nodes: org.w3c.dom.NodeList): List<GpsPoint> {
        val points = ArrayList<GpsPoint>(nodes.length)
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as? Element ?: continue
            val lat = el.getAttribute("lat").trim().toDoubleOrNull() ?: continue
            val lon = el.getAttribute("lon").trim().toDoubleOrNull() ?: continue
            if (!GeoMath.isValidCoordinate(lat, lon)) continue
            val ele = childText(el, "ele")?.toDoubleOrNull()?.takeIf { it.isFinite() } ?: 18.0
            val name = childText(el, "name").orEmpty()
            points.add(
                GpsPoint(
                    latitude = GeoMath.clampLatitude(lat),
                    longitude = GeoMath.normalizeLongitude(lon),
                    altitudeMeters = ele,
                    name = name,
                ),
            )
        }
        return points
    }

    fun encodeGpx(routeName: String, points: List<GpsPoint>): String {
        val safeName = escapeXml(routeName.ifBlank { "V4War Route" })
        return buildString {
            appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
            appendLine("""<gpx version="1.1" creator="V4War Lite GPS Locator" xmlns="http://www.topografix.com/GPX/1/1">""")
            appendLine("  <metadata><name>$safeName</name></metadata>")
            appendLine("  <trk>")
            appendLine("    <name>$safeName</name>")
            appendLine("    <trkseg>")
            for (pt in points) {
                if (!GeoMath.isValidCoordinate(pt.latitude, pt.longitude)) continue
                val latStr = String.format(Locale.US, "%.7f", GeoMath.clampLatitude(pt.latitude))
                val lonStr = String.format(Locale.US, "%.7f", GeoMath.normalizeLongitude(pt.longitude))
                val eleStr = String.format(Locale.US, "%.2f", pt.altitudeMeters)
                appendLine("""      <trkpt lat="$latStr" lon="$lonStr">""")
                appendLine("        <ele>$eleStr</ele>")
                if (pt.name.isNotBlank()) {
                    appendLine("        <name>${escapeXml(pt.name)}</name>")
                }
                appendLine("      </trkpt>")
            }
            appendLine("    </trkseg>")
            appendLine("  </trk>")
            append("</gpx>")
        }
    }

    fun decodeKml(xml: String): List<GpsPoint> {
        val doc = parseXml(xml) ?: return emptyList()
        val coordsNodes = doc.getElementsByTagName("coordinates")
        val points = ArrayList<GpsPoint>()
        for (i in 0 until coordsNodes.length) {
            val el = coordsNodes.item(i) as? Element ?: continue
            val placemarkName = findAncestorChildText(el, "Placemark", "name").orEmpty()
            val rawCoords = el.textContent.orEmpty().trim()
            if (rawCoords.isEmpty()) continue
            val tuples = rawCoords.split(Regex("""\s+""")).filter { it.isNotBlank() }
            for ((idx, tuple) in tuples.withIndex()) {
                val parts = tuple.split(',')
                if (parts.size < 2) continue
                // KML coordinates are ordered lon,lat[,altitude]
                val lon = parts[0].trim().toDoubleOrNull() ?: continue
                val lat = parts[1].trim().toDoubleOrNull() ?: continue
                if (!GeoMath.isValidCoordinate(lat, lon)) continue
                val alt = parts.getOrNull(2)?.trim()?.toDoubleOrNull()?.takeIf { it.isFinite() } ?: 18.0
                points.add(
                    GpsPoint(
                        latitude = GeoMath.clampLatitude(lat),
                        longitude = GeoMath.normalizeLongitude(lon),
                        altitudeMeters = alt,
                        name = if (tuples.size == 1 || idx == 0) placemarkName else "",
                    ),
                )
            }
        }
        return points
    }

    fun encodeKml(routeName: String, points: List<GpsPoint>): String {
        val safeName = escapeXml(routeName.ifBlank { "V4War Route" })
        val valid = points.filter { GeoMath.isValidCoordinate(it.latitude, it.longitude) }
        return buildString {
            appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
            appendLine("""<kml xmlns="http://www.opengis.net/kml/2.2">""")
            appendLine("  <Document>")
            appendLine("    <name>$safeName</name>")
            if (valid.size == 1) {
                val p = valid[0]
                appendLine("    <Placemark>")
                appendLine("      <name>${escapeXml(p.name.ifBlank { safeName })}</name>")
                appendLine("      <Point><coordinates>${formatKmlTuple(p)}</coordinates></Point>")
                appendLine("    </Placemark>")
            } else if (valid.size >= 2) {
                appendLine("    <Placemark>")
                appendLine("      <name>$safeName</name>")
                appendLine("      <LineString>")
                appendLine("        <tessellate>1</tessellate>")
                append("        <coordinates>")
                append(valid.joinToString(" ") { formatKmlTuple(it) })
                appendLine("</coordinates>")
                appendLine("      </LineString>")
                appendLine("    </Placemark>")
            }
            appendLine("  </Document>")
            append("</kml>")
        }
    }

    private fun formatKmlTuple(point: GpsPoint): String {
        return String.format(
            Locale.US,
            "%.7f,%.7f,%.2f",
            GeoMath.normalizeLongitude(point.longitude),
            GeoMath.clampLatitude(point.latitude),
            point.altitudeMeters,
        )
    }

    private fun parseXml(xml: String) = runCatching {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            isExpandEntityReferences = false
        }
        factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
    }.getOrNull()

    private fun childText(parent: Element, tagName: String): String? {
        val children = parent.getElementsByTagName(tagName)
        if (children.length == 0) return null
        return children.item(0)?.textContent?.trim()
    }

    private fun findAncestorChildText(node: Element, ancestorTag: String, childTag: String): String? {
        var cur = node.parentNode
        while (cur != null) {
            if (cur is Element && cur.tagName.equals(ancestorTag, ignoreCase = true)) {
                return childText(cur, childTag)
            }
            cur = cur.parentNode
        }
        return null
    }

    private fun escapeXml(value: String): String = buildString(value.length) {
        for (ch in value) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(ch)
            }
        }
    }
}
