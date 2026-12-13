package io.github.beesan.lfg

import io.github.beesan.lfg.capture.Look
import io.github.beesan.lfg.capture.Seen
import io.github.beesan.lfg.capture.sameLetters
import io.github.beesan.lfg.capture.splitChoiceRows
import io.github.beesan.lfg.capture.telling
import io.github.beesan.lfg.core.Box
import io.github.beesan.lfg.core.SettleDetector
import io.github.beesan.lfg.core.TextLine
import io.github.beesan.lfg.lookup.Reread
import io.github.beesan.lfg.ui.Headphones
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What is watched for a change while a word is looked up over the game ([telling]). */
class WatchTest {
    private fun look(vararg rows: Seen) = Look(rows.joinToString("\n") { it.text }, rows.map { it.box }, rows.toList())

    /** Pokémon Let's Go's gym on an AYN Thor, as the probe saw it: the two rows of the box, and scraps of the floor. */
    private val story = listOf(
        TextLine(
            "ニビジムは　いつでもおまえを　待って　いる!", Box(398, 885, 996, 1018), emptyList(),
            rows = listOf(Box(398, 885, 917, 932), Box(398, 967, 996, 1018)),
        ),
    )
    private val first = Seen("ニビジムはいつでも", Box(390, 874, 930, 946))
    private val second = Seen("おまえを待っている!", Box(374, 956, 1010, 1034))

    @Test
    fun whatThePictureIsReadAsIsNotTheStoryChanging() {
        val clean = telling(look(Seen("PT、", Box(280, 70, 380, 130)), Seen("町内の", Box(1654, 62, 1800, 132)), first, second), story, 0, 0)
        val later = telling(look(Seen("ーいにい", Box(280, 74, 400, 130)), Seen("町内術", Box(1656, 66, 1800, 130)), Seen("じT", Box(1576, 248, 1640, 306)), first, second), story, 0, 0)
        assertEquals("ニビジムはいつでも\nおまえを待っている!", clean)
        assertEquals(clean, later)
    }

    @Test
    fun theNextLineInTheStorysPlaceIsAChange() {
        val clean = telling(look(Seen("PT、", Box(280, 70, 380, 130)), first, second), story, 0, 0)
        val next = telling(look(Seen("ーい", Box(280, 74, 360, 130)), Seen("また出なおすがいい!", Box(374, 874, 1020, 946))), story, 0, 0)
        assertFalse(SettleDetector.same(next, clean))
        // The line gone, with only the scraps left, is a change too.
        assertEquals("", telling(look(Seen("ーい", Box(280, 74, 360, 130))), story, 0, 0))
        // A row typed under a line that was read with one row.
        val one = listOf(TextLine("ニビジムは　いつでも", Box(398, 885, 917, 932), emptyList()))
        assertEquals("ニビジムはいつでも\nおまえを", telling(look(first, Seen("おまえを", Box(374, 956, 600, 1034))), one, 0, 0))
    }

    @Test
    fun aLineSomewhereElseIsAChangeAndALabelIsNot() {
        val line = Seen("そのとき、遠くで鐘が鳴った。", Box(300, 120, 1500, 190))
        assertTrue(telling(look(line, first, second), story, 0, 0).startsWith(line.text))
        assertEquals("ニビジムはいつでも\nおまえを待っている!", telling(look(Seen("メニュー", Box(1700, 30, 1880, 80)), first, second), story, 0, 0))
    }

    @Test
    fun rowsArePlacedOnTheDisplayAndEverythingCountsWithNothingToGoBy() {
        // A look at the part of the picture a dialogue box is in: its rows are counted from that part's corner.
        val cut = look(Seen("ニビジムはいつでも", Box(40, 24, 580, 96)), Seen("かべ", Box(900, 300, 960, 340)))
        assertEquals("ニビジムはいつでも", telling(cut, story, 350, 850))
        assertEquals(cut.signature, telling(cut, emptyList(), 350, 850))
        assertEquals("ab", telling(Look("ab", null), story, 0, 0))
    }

    @Test
    fun theReadersSlipsAreNotANewLine() {
        val line = "彼は憂鬱な表情で曖昧に答えた。"
        assertTrue(sameLetters(line, line))
        // A cursor at its end, a full stop lost, rows split elsewhere.
        assertTrue(sameLetters("彼は憂鬱な表情で\n曖昧に答えた ▼", line))
        // One character read as another, where the probe allows none; and one more at the end.
        assertTrue(sameLetters("彼は憂鬱な表清で曖昧に答えた。", line))
        assertTrue(sameLetters("彼は憂鬱な表情で曖昧に答えた。マ", line))
        assertTrue(sameLetters("", "……。"))
    }

    @Test
    fun newTextIsAChangeToTheReader() {
        assertFalse(sameLetters("昨日の夜、森の奥で不思議な光を見たんだ。", "彼は憂鬱な表情で曖昧に答えた。"))
        assertFalse(sameLetters("", "彼は憂鬱な表情で曖昧に答えた。"))
        assertFalse(sameLetters("うん", "はい"))
        assertFalse(sameLetters("HPが20回復した！", "HPが10回復した！"))
        // Lines that begin alike.
        assertFalse(sameLetters("彼女は静かに頷いて、窓の外を眺めた。", "彼女は静かに頷いて、窓の外の景色をしばらく眺めていた。"))
        // A short sentence more on a page of many.
        val page = "昨日の夜、森の奥で不思議な光を見たんだ。でも、近づいたら消えてしまった。あれは一体何だったんだろう。明日、もう一度確かめに行こう。"
        assertFalse(sameLetters(page + "うん。", page))
    }

    @Test
    fun aWordKeepsItsPlaceWhenItsLineIsReadAgain() {
        val before = "でも、近づいたら消えてしまった。"
        val at = before.indexOf("消えて")
        fun again(now: String) = Reread.at(now, before, at, at + 3)
        // A mark lost before it, one character before it read as another, one found.
        assertEquals(at - 1, again("でも近づいたら消えてしまった。"))
        assertEquals(at, again("でも、近ついたら消えてしまった。"))
        assertEquals(at + 1, again("「でも、近づいたら消えてしまった。"))
        // The word itself is read differently, or is too far off to be the same one.
        assertEquals(-1, again("でも、近づいたら滑えてしまった。"))
        assertEquals(-1, again("ユイ「でも、ね、近づいたら消えてしまった。"))
        // Of two alike, the nearer; and nothing for a word that is not there.
        assertEquals(2, Reread.at("ああああ", "ああああ", 2, 3))
        assertEquals(-1, Reread.at("ああ", "ああ", 1, 5))
    }

    @Test
    fun theAppsSoundsAreQuieterOnlyInHeadphones() {
        // AudioDeviceInfo's types: wired headset and headphones, Bluetooth, USB, hearing aid, LE Audio headset.
        for (type in listOf(3, 4, 8, 11, 22, 23, 26)) assertTrue("type $type", Headphones.worn(type))
        // Earpiece, speaker, HDMI, the safe speaker, an LE Audio speaker.
        for (type in listOf(1, 2, 9, 24, 27)) assertFalse("type $type", Headphones.worn(type))
        // None until Android has said there are some.
        assertEquals(1f, Headphones.volume)
    }

    @Test
    fun choiceBoxOverlappingBox1DoesNotHideDialogueRows() {
        val box1 = Box(100, 750, 1800, 1040)
        // Choice box covers the middle choices and overlaps the top of Box 1.
        val choiceBox = Box(400, 300, 1500, 860)
        val choiceAbove = TextLine("花を見に行く", Box(600, 420, 1100, 470), emptyList())
        val inOverlap = TextLine("どうしようかな、と俺は考えた。", Box(450, 780, 1300, 830), emptyList())
        val lowerDialogue = TextLine("まだ時間がある。", Box(450, 920, 1000, 970), emptyList())
        val outside = TextLine("AUTO", Box(1700, 40, 1840, 80), emptyList())

        val (storyRows, choiceRows) = splitChoiceRows(
            listOf(choiceAbove, inOverlap, lowerDialogue, outside),
            areas = listOf(box1),
            choiceAreas = listOf(choiceBox),
        )
        assertEquals(listOf("どうしようかな、と俺は考えた。", "まだ時間がある。"), storyRows.map { it.text })
        assertEquals(listOf("花を見に行く", "どうしようかな、と俺は考えた。"), choiceRows.map { it.text })

        // Without Box 1 drawn, whole-screen rows stay intact while choice box rows still reach the guide.
        val (wholeStory, wholeChoices) = splitChoiceRows(
            listOf(choiceAbove, inOverlap, lowerDialogue),
            areas = emptyList(),
            choiceAreas = listOf(choiceBox),
        )
        assertEquals(listOf("花を見に行く", "どうしようかな、と俺は考えた。", "まだ時間がある。"), wholeStory.map { it.text })
        assertEquals(listOf("花を見に行く", "どうしようかな、と俺は考えた。"), wholeChoices.map { it.text })
    }

    @Test
    fun shortChoicesInTheChoiceBoxStillCountAsAChangeWhileWatching() {
        val choiceBox = Box(400, 300, 1500, 700)
        val yes = Seen("はい", Box(600, 380, 720, 430))
        val no = Seen("いいえ", Box(600, 480, 760, 530))
        // Without choiceAreas, short rows outside the dialogue box are ignored as labels.
        assertEquals("ニビジムはいつでも\nおまえを待っている!", telling(look(yes, no, first, second), story, 0, 0))
        // With choiceAreas, short choice rows inside it count so watch() lets onFrame() read the menu.
        assertEquals("はい\nいいえ\nニビジムはいつでも\nおまえを待っている!", telling(look(yes, no, first, second), story, 0, 0, listOf(choiceBox)))
    }
}
