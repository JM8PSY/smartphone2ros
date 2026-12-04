package phoneros2.sensors

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.util.Locale

class SpeechLocaleTest {
    @Test
    fun `Japanese is read in Japanese even on an English phone`() {
        assertEquals(Locale.JAPANESE, speechLocale("バッテリーが少ない", Locale.US))
        assertEquals(Locale.JAPANESE, speechLocale("battery です", Locale.US))
    }

    @Test
    fun `everything else follows the phone`() {
        assertEquals(Locale.US, speechLocale("battery low", Locale.US))
        assertEquals(Locale.JAPAN, speechLocale("battery low", Locale.JAPAN))
        assertEquals(Locale.CHINA, speechLocale("电池", Locale.CHINA)) // 漢字だけでは、日本語と決められない
    }
}
