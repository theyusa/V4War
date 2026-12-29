package io.nekohasekai.sagernet.ui

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class UiResourcesTest {
    private val res = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }
    private val locales = res.listFiles().orEmpty().filter {
        it.name.startsWith("values-") && it.resolve("strings.xml").isFile
    }

    private fun resources(folder: File): Map<String, List<String>> = buildMap {
        val parser = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        for (file in folder.listFiles().orEmpty().filter { it.extension == "xml" }) {
            val nodes = parser.parse(file).documentElement.childNodes
            for (i in 0 until nodes.length) {
                val item = nodes.item(i) as? Element ?: continue
                val key = item.getAttribute("name")
                if (item.getAttribute("translatable") == "false" && !key.startsWith("language_")) continue
                val values = when (item.tagName) {
                    "string" -> listOf(item.textContent)
                    "string-array", "plurals" -> {
                        val children = item.getElementsByTagName("item")
                        List(children.length) { children.item(it).textContent }
                    }
                    else -> continue
                }
                assertFalse("$file / $key", values.any { '\uFFFD' in it })
                put(item.tagName + "/" + key, values)
            }
        }
    }

    @Test
    fun languagePickerCoversInstalledTranslations() {
        val base = resources(res.resolve("values"))
        val tags = base.getValue("string-array/language_values")
        assertEquals(tags.size, base.getValue("string-array/language_entries").size)
        assertEquals("", tags.first())
        val expected = locales.map {
            it.name.removePrefix("values-").replace(Regex("-r(?=[A-Z])"), "-").let { tag ->
                if (tag == "in") "id" else tag
            }
        }
        assertEquals((expected + "en").sorted(), tags.drop(1).sorted())
    }

    @Test
    fun translationsCoverUiAndKeepFormatArguments() {
        val base = resources(res.resolve("values"))
        val format = Regex("%%|%(?:[0-9]+[$])?[-+0-9.]*[sdf]")
        fun args(text: String) = format.findAll(text).map { it.value }.sorted().toList()
        for (folder in locales) {
            val localized = resources(folder)
            for ((key, original) in base) {
                val label = "${folder.name} / $key"
                if (key.startsWith("string-array/language_")) {
                    assertFalse(label, key in localized)
                    continue
                }
                // Android resolves these array items in the active language at runtime.
                if (key.startsWith("string-array/") && original.all { it.startsWith("@string/") }) {
                    localized[key]?.let { assertEquals(label, original, it) }
                    continue
                }
                val values = checkNotNull(localized[key]) { label }
                if (key.startsWith("plurals/")) {
                    val allowed = original.map { args(it) }
                    assertTrue(label, values.isNotEmpty() && values.all { args(it) in allowed })
                } else {
                    assertEquals(label, original.map { args(it) }, values.map { args(it) })
                }
            }
        }
    }
}
