package com.pirlruc.medsilo

import com.pirlruc.medsilo.domain.person.PersonRegistry
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The names no one else may take must be exactly the owner's label in every translation the app ships. */
class OwnerLabelsTest {
    private val res = File("src/main/res")

    @Test
    fun theOwnerLabelSetEqualsThePersonMeStringOfEveryTranslation() {
        val folders = res.listFiles { f -> f.isDirectory && f.name.startsWith("values") }.orEmpty()
        val labels = folders.mapNotNull { File(it, "strings.xml").takeIf(File::isFile) }.mapNotNull { file ->
            Regex("""<string name="person_me">([^<]*)</string>""").find(file.readText())?.groupValues?.get(1)
        }.toSet()
        assertTrue("expected at least English and European Portuguese", labels.size >= 2)
        assertEquals(labels, PersonRegistry.OWNER_LABELS)
    }
}
