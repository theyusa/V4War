package io.nekohasekai.sagernet.ui

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class TurkishUiResourcesTest {
    private val res = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }

    private fun strings(folder: String): Map<String, String> = buildMap {
        val parser = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        res.resolve(folder).listFiles().orEmpty().filter { it.extension == "xml" }.forEach { file ->
            // Parse the original bytes so invalid UTF-8 cannot silently become a replacement character.
            val nodes = parser.parse(file).getElementsByTagName("string")
            for (i in 0 until nodes.length) {
                val item = nodes.item(i)
                if (item.attributes.getNamedItem("translatable")?.nodeValue == "false") continue
                val key = item.attributes.getNamedItem("name").nodeValue
                assertFalse(key, item.textContent.contains('\uFFFD'))
                put(key, item.textContent)
            }
        }
    }

    @Test
    fun turkishStringsKeepFormatArguments() {
        val base = strings("values")
        val localized = strings("values-tr")
        val format = Regex("%(?:[0-9]+[$])?[-+0-9.]*[sdf]")
        fun args(text: String) = format.findAll(text).map { it.value }.sorted().toList()
        for ((key, value) in localized) {
            val original = base[key] ?: continue
            assertEquals(key, args(original), args(value))
        }
    }

    @Test
    fun speedTestOptionsStayLocalized() {
        val base = strings("values")
        val localized = strings("values-tr")
        for (key in base.keys.filter { it.startsWith("speed_test_") }) {
            assertFalse(key, localized[key].isNullOrBlank() || localized[key] == base[key])
        }
    }
}
