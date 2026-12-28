package app.bitcall

import app.bitcall.data.NumberFinder.find
import org.junit.Assert.assertEquals
import org.junit.Test

class NumberFinderTest {
    private fun one(text: String, number: String) = assertEquals(text, listOf(number), find(text))
    private fun none(text: String) = assertEquals(text, emptyList<String>(), find(text))

    @Test fun plainNumbersInEveryStyle() {
        one("4035550123", "4035550123")
        one("403-555-0123", "4035550123")
        one(" (403) 555-0123\n", "4035550123")
        one("403.555.0123", "4035550123")
        one("+1 403 555 0123", "+14035550123")
        one("1-403-555-0123", "14035550123")
        one("555-0123", "5550123")
        one("+44 (0)20 7946 0958", "+442079460958")
        one("tel:+14035550123", "+14035550123")
    }

    @Test fun insideAWholeMessage() {
        one("Hey its Dave, new phone! call me at (403) 555-0123 after 5pm :)", "4035550123")
        one("Your order 48213 ships 2026-12-28 for $1,204.50. Questions? 1-800-555-0199.", "18005550199")
        one("Mom's hotel is +44 20 7946 0958, room 12", "+442079460958")
        one("Dave:4035550123", "4035550123")
    }

    @Test fun hiddenCharactersFromCopying() {
        one("\u202A+1\u00A0403\u2011555\u20110123\u202C", "+14035550123")
        one("\u0664\u0660\u0663\u0665\u0665\u0665\u0660\u0661\u0662\u0663", "4035550123")
    }

    @Test fun extensionsAreDialledAfterAPause() {
        one("403-555-0123 ext. 42", "4035550123,42")
        one("403-555-0123, extension 7", "4035550123,7")
        one("Office (403) 555-0123 x305 thanks", "4035550123,305")
    }

    @Test fun severalNumbersAreAllOffered() {
        assertEquals(listOf("4035550123", "7805550199"), find("Cell 403-555-0123, work 780-555-0199"))
        assertEquals(listOf("4035550123", "7805550199"), find("403-555-0123/780-555-0199"))
        assertEquals(listOf("4035550123", "7805550199"), find("403 555 0123\n780 555 0199"))
        assertEquals(listOf("5551230002", "7805550199"), find("Cell 555-123-0002, work 780-555-0199"))
        // The same number written twice is one number.
        one("403-555-0123 (thats +1 403 555 0123)", "4035550123")
    }

    @Test fun shortNumbersAndCodesOnlyWhenTheyAreAllYouCopied() {
        one("611", "611")
        one("*86", "*86")
        one("403-555-0123,,42#", "4035550123,,42#")
        none("Your code is 482913")
    }

    @Test fun textWithoutANumber() {
        none(""); none("   "); none("see you at 5:30"); none("192.168.100.200"); none("2026-12-28"); none("12/28/2026"); none("card 4111 1111 1111 1111"); none("12345678901234567890")
    }

    @Test(timeout = 3000) fun hugeTextIsQuick() { find("1 ".repeat(50_000)); find("+1 (0) ".repeat(9_000)); find("4".repeat(90_000)) }
}
