package dev.mainstein.audwyn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** Every language has the same texts, with the same places for what is filled in. */
class LocalesTest {
    private val places = Regex("%(?:\\d+\\$)?[a-zA-Z%]")

    private fun texts(dir: String): Map<String, List<String>> {
        val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File("src/main/res/$dir/strings.xml")).getElementsByTagName("string")
        val all = (0 until nodes.length).map { nodes.item(it) }
        assertEquals("doubled in $dir", all.size, all.map { it.attributes.getNamedItem("name").nodeValue }.toSet().size)
        return all.associate { n ->
            val name = n.attributes.getNamedItem("name").nodeValue
            assertTrue("$name is empty in $dir", n.textContent.isNotBlank())
            name to places.findAll(n.textContent).map { it.value }.sorted().toList()
        }
    }

    @Test fun allLanguagesMatch() {
        val english = texts("values")
        listOf("values-tr", "values-de", "values-fr").forEach { assertEquals(it, english, texts(it)) }
    }
}
