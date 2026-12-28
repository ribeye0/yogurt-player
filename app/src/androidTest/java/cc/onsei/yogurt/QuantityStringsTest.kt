package cc.onsei.yogurt

import android.content.res.Configuration
import java.util.Locale
import org.junit.Assert.*
import org.junit.Test

class QuantityStringsTest {
    @Test fun englishUsesTotalForProgressAndSelectionSizeForActions() {
        val resources = YogurtApplication.instance.createConfigurationContext(
            Configuration().apply { setLocale(Locale.ENGLISH) }).resources
        for (n in listOf(0, 1, 2)) {
            val suffix = if (n == 1) "" else "s"
            with(resources) {
                assertEquals("Show $n more tag$suffix", getQuantityString(R.plurals.library_more_tags, n, n))
                assertEquals("Completed 0 of $n passage$suffix", getQuantityString(R.plurals.translation_progress, n, 0, n))
                assertTrue(getQuantityString(R.plurals.batch_progress, n, "JA", 0, n, "A").contains("track$suffix processed"))
                assertTrue(getQuantityString(R.plurals.collection_remove_hint, n, n, "A").contains("selected work$suffix from"))
                assertTrue(getQuantityString(R.plurals.library_rescan_result, n, n, 0).contains("$n folder$suffix."))
                assertTrue(getQuantityString(R.plurals.favorite_backup_result, n, n, 1).contains("$n work$suffix."))
            }
        }
    }
}
