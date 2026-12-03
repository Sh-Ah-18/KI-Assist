package de.jarvis.offline.speech

import org.junit.Assert.assertEquals
import org.junit.Test

class SpokenTextTest {
    @Test fun headingsListsAndLinksBecomeProse() {
        val formatted = """
            ## **Beispiel**
            - E-Mail ist üblich.
            - Siehe [die Erklärung](https://example.test/term).
            ---
            ```json
            { "action": "reminder" }
            ```
            Englisch – Deutsch.
        """.trimIndent()
        assertEquals("Beispiel.\nE-Mail ist üblich.\nSiehe die Erklärung.\nEnglisch, Deutsch.",spokenText(formatted))
    }
}
