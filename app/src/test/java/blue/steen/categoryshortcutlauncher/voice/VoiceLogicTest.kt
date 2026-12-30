package blue.steen.categoryshortcutlauncher.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VoiceLogicTest {

    private fun result(text: String, final: Boolean) =
        """{"type":"Results","is_final":$final,"speech_final":false,"channel":{"alternatives":[{"transcript":"$text","confidence":0.9}]}}"""

    @Test
    fun transcriptKeepsSettledWordsAndReplacesUnsettledOnes() {
        val buffer = TranscriptBuffer()
        assertTrue(buffer.accept(result("grab the", false)))
        assertEquals("grab the", buffer.text)
        assertTrue(buffer.accept(result("grab the table", false)))
        assertEquals("grab the table", buffer.text)
        buffer.accept(result("Grab the table on this page.", true))
        assertEquals("Grab the table on this page.", buffer.text)
        buffer.accept(result("no the other", false))
        assertEquals("Grab the table on this page. no the other", buffer.text)
        buffer.accept(result("No, the other table.", true))
        assertEquals("Grab the table on this page. No, the other table.", buffer.text)
    }

    @Test
    fun transcriptIgnoresOtherMessagesAndEmptyResults() {
        val buffer = TranscriptBuffer("Reply to Abdullah. [the user paused, then went on:]")
        assertFalse(buffer.accept("""{"type":"Metadata","request_id":"x"}"""))
        assertFalse(buffer.accept("not json"))
        assertFalse(buffer.accept(result("", true)))
        buffer.accept(result("Sounds good.", true))
        assertEquals("Reply to Abdullah. [the user paused, then went on:] Sounds good.", buffer.text)
    }

    @Test
    fun sendControlsAreRecognised() {
        assertTrue(VoiceGuard.isSendControl("Send"))
        assertTrue(VoiceGuard.isSendControl("", "Send message"))
        assertTrue(VoiceGuard.isSendControl("POST"))
        assertTrue(VoiceGuard.isSendControl(" Submit "))
        assertFalse(VoiceGuard.isSendControl("Reply"))
        assertFalse(VoiceGuard.isSendControl("Resend settings", "Sender"))
        assertFalse(VoiceGuard.isSendControl("Postpone"))
        assertFalse(VoiceGuard.isSendControl("Search", "Compose"))
    }

    @Test
    fun enterIsAllowedInSearchFieldsButNotInMessageFields() {
        assertFalse(VoiceGuard.enterMaySend("Search in mail", "", "open_search_view_edit_text"))
        assertFalse(VoiceGuard.enterMaySend("Search or type URL", "", "url_bar"))
        assertTrue(VoiceGuard.enterMaySend("Message Eliora", "", "message_input"))
        assertTrue(VoiceGuard.enterMaySend("", "Reply", "compose_body"))
        assertFalse(VoiceGuard.enterMaySend("", "", "edit_text"))
    }

    @Test
    fun appIsMatchedByNameWithExactMatchFirst() {
        val apps = listOf("Gmail", "Google", "Slack", "Slack Admin", "ClickUp")
        assertEquals("Gmail", VoiceGuard.bestApp("gmail", apps) { it })
        assertEquals("Slack", VoiceGuard.bestApp("Slack", apps) { it })
        assertEquals("ClickUp", VoiceGuard.bestApp("click", apps) { it })
        assertEquals("Gmail", VoiceGuard.bestApp("the Gmail app", apps) { it })
        assertNull(VoiceGuard.bestApp("Basedash", apps) { it })
        assertNull(VoiceGuard.bestApp("  ", apps) { it })
    }

    @Test
    fun screenLinesShowStructureStateAndTablePosition() {
        val lines = listOf(
            NodeLine(1, 0, "GridView", rows = 42, columns = 3, scrollForward = true),
            NodeLine(2, 1, "TextView", text = "dana@example.com", row = 0, column = 1),
            NodeLine(3, 1, "TextView", text = "Row far below", row = 40, column = 0, offscreen = true),
            NodeLine(4, 0, "EditText", hint = "Search in mail", editable = true, focused = true),
            NodeLine(5, 0, "ImageButton", description = "Compose", clickable = true),
            NodeLine(6, 0, "CheckBox", text = "Starred", checked = false, clickable = true)
        )
        val text = ScreenFormat.format("Gmail", lines, truncated = true)
        val expected = """
            App: Gmail
            [1] GridView size:42x3 scrollable(more forward)
              [2] TextView "dana@example.com" r1 c2
              [3] TextView "Row far below" r41 c1 offscreen
            [4] EditText hint:"Search in mail" editable focused
            [5] ImageButton (Compose) clickable
            [6] CheckBox "Starred" clickable unchecked
            (more content was readable than is shown here)
        """.trimIndent() + "\n"
        assertEquals(expected, text)
    }

    @Test
    fun longAndMultilineTextIsFlattenedAndCut() {
        val line = ScreenFormat.line(NodeLine(7, 0, "TextView", text = "a \"quoted\"\nline " + "x".repeat(400)))
        assertTrue(line.startsWith("[7] TextView \"a 'quoted' line xxx"))
        assertTrue(line.endsWith("…\""))
        assertFalse(line.contains('\n'))
    }

    @Test
    fun decisionInputTellsTheModelWhatChangedAndWhatWasDone() {
        val input = DecisionInput(
            transcript = "Grab the table. No, the other table",
            stillSpeaking = true,
            startingScreen = "App: Chrome\n[1] GridView size:2x2\n",
            currentScreen = null,
            steps = listOf(StepRecord("highlight", "Signups table", "ok"))
        )
        val start = VoiceAgent.startingScreenBlock(input)
        val situation = VoiceAgent.situationBlock(input)
        assertTrue(start.endsWith("App: Chrome\n[1] GridView size:2x2\n"))
        assertTrue(situation.contains("the user is still speaking"))
        assertTrue(situation.contains("Grab the table. No, the other table"))
        assertTrue(situation.contains("1. highlight — Signups table → ok"))
        assertTrue(situation.contains("(unchanged: the starting screen above)"))
        val later = VoiceAgent.situationBlock(input.copy(stillSpeaking = false, currentScreen = "App: Gmail\n", steps = emptyList()))
        assertTrue(later.contains("the user has stopped speaking"))
        assertTrue(later.contains("(none)"))
        assertTrue(later.contains("App: Gmail"))
    }

    @Test
    fun everyToolIsDeclaredOnceWithAStepLabel() {
        val names = VoiceAgent.TOOLS.map { it.name() }
        assertEquals(names.distinct(), names)
        assertEquals(
            setOf("highlight", "tap", "type", "press_enter", "scroll", "back", "home", "open_app", "copy", "wait", "done"),
            names.toSet()
        )
        VoiceAgent.TOOLS.forEach { tool ->
            assertTrue(tool.name(), tool.inputSchema().required().orElse(emptyList()).contains("step"))
        }
    }
}
