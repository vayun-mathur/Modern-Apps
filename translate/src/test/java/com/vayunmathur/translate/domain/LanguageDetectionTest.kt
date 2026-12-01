package com.vayunmathur.translate.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LanguageDetectionTest {

    @Test
    fun `french sample is detected as french not english`() {
        assertEquals(
            "fr",
            detectLanguageCode("Bonjour le monde, je suis heureux et je voudrais un café avec vous."),
        )
    }

    @Test
    fun `spanish sample is detected as spanish`() {
        assertEquals(
            "es",
            detectLanguageCode("Hola mundo, ¿cómo estás? Yo estoy bien y gracias por todo."),
        )
    }

    @Test
    fun `german sample is detected as german`() {
        assertEquals(
            "de",
            detectLanguageCode("Guten Morgen, wie geht es dir? Ich bin hier und das ist gut."),
        )
    }

    @Test
    fun `italian and portuguese samples are detected`() {
        assertEquals("it", detectLanguageCode("Buongiorno, io sono qui e questo è il mondo."))
        assertEquals("pt", detectLanguageCode("Olá, eu estou aqui e isto é o mundo para você."))
    }

    @Test
    fun `english sample is detected as english`() {
        assertEquals(
            "en",
            detectLanguageCode("Hello, I am here and this is the world for you."),
        )
    }

    @Test
    fun `unambiguous scripts are detected`() {
        assertEquals("ja", detectLanguageCode("こんにちは、世界。今日は良い天気です。"))
        assertEquals("ko", detectLanguageCode("안녕하세요, 오늘은 좋은 날씨입니다."))
        assertEquals("el", detectLanguageCode("Γειά σου κόσμε, πώς είσαι σήμερα;"))
        assertEquals("he", detectLanguageCode("שלום עולם, מה שלומך היום?"))
        assertEquals("th", detectLanguageCode("สวัสดีโลก วันนี้อากาศดีมาก"))
        assertEquals("hi", detectLanguageCode("नमस्ते दुनिया, आज मौसम अच्छा है।"))
    }

    @Test
    fun `japanese with more kanji than kana is not read as chinese`() {
        // Kana never occurs in Chinese, so its presence settles Japanese
        // even when kanji (counted as Han) outnumber or merely tie kana:
        // both samples were returned as zh-Hant / zh-Hans before the fix,
        // so Auto source used the Chinese token for Japanese text.
        assertEquals("ja", detectLanguageCode("日本語を勉強します"))
        assertEquals("ja", detectLanguageCode("私は学生です"))
    }

    @Test
    fun `chinese script variants are distinguished`() {
        assertEquals("zh-Hans", detectLanguageCode("我们在这里学习中文。"))
        assertEquals("zh-Hant", detectLanguageCode("我們在這裡學習中文。"))
    }

    @Test
    fun `cyrillic variants are distinguished where the letters allow it`() {
        assertEquals("ru", detectLanguageCode("Привет мир, как дела сегодня?"))
        assertEquals("uk", detectLanguageCode("Привіт світе, як справи сьогодні?"))
    }

    @Test
    fun `arabic script defaults to arabic with persian letters as persian`() {
        assertEquals("ar", detectLanguageCode("مرحبا بالعالم، كيف حالك اليوم؟"))
        assertEquals("fa", detectLanguageCode("سلام جهان، امروز چطور هستی؟"))
    }

    @Test
    fun `ambiguous or blank text is not guessed`() {
        assertNull(detectLanguageCode(""))
        assertNull(detectLanguageCode("   "))
        assertNull(detectLanguageCode("xyzzy plugh"))
    }
}
