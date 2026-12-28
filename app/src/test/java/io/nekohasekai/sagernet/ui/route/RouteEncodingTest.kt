package io.nekohasekai.sagernet.ui.route

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteEncodingTest {
    @Test fun routeLabelsAreUtf8() {
        val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
        val ui = main.resolve("java/io/nekohasekai/sagernet/ui")
        val panels = main.resolve("res/values-tr/strings_route_panels.xml")
        val files = listOf(ui.resolve("RouteFragment.kt"), panels) +
            ui.resolve("route").listFiles().orEmpty().filter { it.extension == "kt" } +
            main.resolve("res/values-tr").listFiles().orEmpty().filter { it.name.startsWith("strings_route") }
        // UTF-8 interpreted as Windows-1252 leaves these sequences in Turkish UI labels.
        val broken = Regex("[\u00C2-\u00C5][\u0080-\u00BF\u0152\u0153\u0160\u0161\u0178\u0192\u2010-\u203A]|\uFFFD")
        for (file in files) {
            val text = file.readBytes().decodeToString(throwOnInvalidSequence = true)
            assertTrue("Invalid encoding in ${file.name}", !broken.containsMatchIn(text))
        }
        assertTrue(panels.readText().contains("Profil ad\u0131 veya t\u00FCr\u00FC"))
    }
}
