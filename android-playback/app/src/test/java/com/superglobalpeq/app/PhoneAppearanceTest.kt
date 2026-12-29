package com.superglobalpeq.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneAppearanceTest {
    private fun hex(color: Int) = String.format("%06x", color and 0xffffff)

    @Test fun savedThemeNumbersKeepTheirMeaning() {
        assertEquals(listOf("Blue", "AMOLED Black", "Soft Light", "Green", "YinYangEQ", "System", "Dark", "Light", "Mono",
            "Mono on White"), (0..9).map(PhoneAppearance::name))
        assertEquals(listOf(5, 6, 7, 8, 9), PhoneAppearance.choices.map { it.first })
        for (unknown in listOf(-1, 10, 99)) assertEquals(PhoneAppearance.SYSTEM, PhoneAppearance.known(unknown))
        assertEquals("System", PhoneAppearance.name(99))
        // Soft Light and Blue are what listeners have today.
        assertEquals("f8fafc", hex(PhoneAppearance.at(2).background))
        assertEquals("254fa3", hex(PhoneAppearance.at(2).main))
        assertEquals("101827", hex(PhoneAppearance.at(0).background))
    }

    @Test fun onlyANewInstallStartsOnSystem() {
        assertEquals(PhoneAppearance.SYSTEM, PhoneAppearance.firstChoice(newInstall = true))
        assertEquals(PhoneAppearance.BLUE, PhoneAppearance.firstChoice(newInstall = false))
    }

    @Test fun earsAreRedAndBlueAndGrayInMono() {
        for (index in (0..9) - 5) {
            val look = PhoneAppearance.at(index)
            if (look.mono) {
                assertEquals(look.ink, look.left)
                assertEquals(if (look.light) "6b6b6b" else "8c8c8c", hex(look.right))
            } else {
                assertEquals(if (look.light) "a42f4c" else "f56d78", hex(look.left))
                assertEquals(if (look.light) "145f9d" else "8db4f0", hex(look.right))
            }
        }
    }

    @Test fun wordsAndEarLinesCanBeReadInEveryTheme() {
        fun light(color: Int) = listOf(16 to .2126, 8 to .7152, 0 to .0722).sumOf { (shift, weight) ->
            val c = (color shr shift and 0xff) / 255.0
            weight * if (c <= .04045) c / 12.92 else Math.pow((c + .055) / 1.055, 2.4)
        }
        fun contrast(a: Int, b: Int) = (maxOf(light(a), light(b)) + .05) / (minOf(light(a), light(b)) + .05)
        for (index in (0..9) - 5) {
            val look = PhoneAppearance.at(index)
            assertNotEquals(look.background, look.ink)
            for (surface in listOf(look.background, look.panel, look.raised, look.active)) {
                for (words in listOf(look.ink, look.muted, look.hint))
                    assertTrue("theme $index ${hex(words)} on ${hex(surface)}", contrast(words, surface) >= 4.5)
            }
            for (line in listOf(look.left, look.right, look.warning))
                assertTrue("theme $index ${hex(line)}", contrast(line, look.panel) >= 4.5)
            assertTrue("theme $index main", contrast(look.mainInk, look.main) >= 4.5)
            assertTrue("theme $index field", contrast(look.field, look.panel) >= 3)
        }
    }
}
