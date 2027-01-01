package blue.steen.categoryshortcutlauncher.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
            setOf("highlight", "tap", "long_press", "type", "press_enter", "scroll", "read_list", "scroll_to", "back", "home", "open_app", "copy", "look_again", "wait", "done"),
            names.toSet()
        )
        VoiceAgent.TOOLS.forEach { tool ->
            assertTrue(tool.name(), tool.inputSchema().required().orElse(emptyList()).contains("step"))
        }
    }

    @Test
    fun transcriptMessagesReportHowFarIntoTheAudioTheyReach() {
        val buffer = TranscriptBuffer()
        buffer.accept(
            """{"type":"Results","is_final":false,"start":1.5,"duration":0.75,"channel":{"alternatives":[{"transcript":"grab the"}]}}"""
        )
        assertEquals(2250L, buffer.audioEndMs)
        assertEquals("grab the", buffer.lastWords)
        assertFalse(buffer.lastFinal)
    }

    @Test
    fun overlaysAreNeverReadButAppWindowsIncludingTheHomeScreenAre() {
        val app = android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION
        val overlay = android.view.accessibility.AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY
        val system = android.view.accessibility.AccessibilityWindowInfo.TYPE_SYSTEM
        assertTrue(ScreenReader.isAppContent(app, "com.google.android.gm"))
        // The launcher's own home screen is an ordinary app window.
        assertTrue(ScreenReader.isAppContent(app, "our.pkg"))
        // The speech window, talk button and outline are overlays.
        assertFalse(ScreenReader.isAppContent(overlay, "our.pkg"))
        assertFalse(ScreenReader.isAppContent(system, "com.android.systemui"))
        assertFalse(ScreenReader.isAppContent(app, null))
    }

    @Test
    fun appNamesMatchOnWholeWordsOnly() {
        val apps = listOf("Visual Voicemail", "Gmail", "Samsung Email", "Google Maps")
        assertEquals("Samsung Email", VoiceGuard.bestApp("Email", apps) { it })
        assertNull(VoiceGuard.bestApp("Email", listOf("Visual Voicemail", "Gmail")) { it })
        assertEquals("Google Maps", VoiceGuard.bestApp("maps", apps) { it })
        assertNull(VoiceGuard.bestApp("Mirage ID", apps) { it })
    }

    @Test
    fun waitingForTheAppEndsWhenTheScreenStopsChanging() {
        // Changed, then two matching reads: done as soon as they match.
        val changed = ScreenSettle(before = "A")
        assertFalse(changed.observe("B loading", 120))
        assertFalse(changed.observe("B", 320))
        assertTrue(changed.observe("B", 520))
        // Never changes: given up on after the shorter limit.
        val same = ScreenSettle(before = "A")
        assertFalse(same.observe("A", 120))
        assertFalse(same.observe("A", 320))
        assertTrue(same.observe("A", 620))
        // Keeps changing: capped.
        val busy = ScreenSettle(before = "A")
        assertFalse(busy.observe("B", 400))
        assertFalse(busy.observe("C", 1000))
        assertTrue(busy.observe("D", 1500))
    }

    @Test
    fun installedAppsAreListedAheadOfTheStartingScreen() {
        val input = DecisionInput("open mail", false, "App: Home\n", null, emptyList(), apps = listOf("Gmail", "Slack"))
        val block = VoiceAgent.startingScreenBlock(input)
        assertTrue(block.startsWith("INSTALLED APPS"))
        assertTrue(block.contains("Gmail, Slack"))
        assertTrue(block.indexOf("Gmail, Slack") < block.indexOf("STARTING SCREEN"))
        assertFalse(VoiceAgent.startingScreenBlock(input.copy(apps = emptyList())).contains("INSTALLED APPS"))
    }

    @Test
    fun touchesAreAimedAwayFromTheTalkButton() {
        val target = android.graphics.Rect(0, 1000, 1000, 1200)
        assertEquals(500f to 1100f, VoiceGuard.tapPoint(target, null))
        assertEquals(500f to 1100f, VoiceGuard.tapPoint(target, android.graphics.Rect(900, 1050, 1000, 1150)))
        // Button over the center: touch the left part of the target instead.
        assertEquals(200f to 1100f, VoiceGuard.tapPoint(target, android.graphics.Rect(450, 1050, 550, 1150)))
        // Button covers the whole target.
        assertNull(VoiceGuard.tapPoint(android.graphics.Rect(10, 10, 50, 50), android.graphics.Rect(0, 0, 100, 100)))
    }

    @Test
    fun recordingKeepsATimelineStepsAndEachScreenOnce() {
        var time = 1000L
        val log = SessionLog(clock = { time }, startedAt = 1_700_000_000_000L)
        log.model = "claude-opus-5-6"
        log.event("button_down", mapOf("startingScreen" to log.screen("screen A")))
        time += 400
        log.event("words", mapOf("text" to "open gmail", "final" to false, "lagMs" to 300L))
        time += 100
        log.event("words", mapOf("text" to "Open Gmail.", "final" to true, "lagMs" to 500L))
        assertEquals(0, log.screen("screen A"))
        log.step(
            mapOf(
                "tool" to "open_app", "args" to mapOf("name" to "Gmail", "step" to "Open Gmail"),
                "settleSpeechMs" to 350L, "captureMs" to 40L, "claudeMs" to 1800L,
                "actionMs" to 20L, "settleScreenMs" to 700L, "screen" to 0, "result" to "ok"
            )
        )
        assertEquals(1, log.screen("screen B"))
        log.step(mapOf("tool" to "done", "captureMs" to 60L, "claudeMs" to 1200L, "screen" to 1))
        time += 4500
        log.setTranscript("Open Gmail.")
        log.end("stopped by tap")
        log.end("again")
        time += 999

        val json = log.toJson()
        assertEquals("stopped by tap", json.getString("ending"))
        assertEquals(5000L, json.getLong("totalMs"))
        assertEquals(2, json.getJSONArray("screens").length())
        assertEquals(2, json.getJSONArray("steps").length())
        assertEquals("Gmail", json.getJSONArray("steps").getJSONObject(0).getJSONObject("args").getString("name"))
        assertEquals(400L, json.getJSONArray("events").getJSONObject(1).getLong("t"))
        val summary = json.getJSONObject("summary")
        assertEquals(3000L, summary.getLong("claudeMs"))
        assertEquals(100L, summary.getLong("captureMs"))
        assertEquals(500L, summary.getLong("speechLagMs"))

        val shown = VoiceLogSummary.of(java.io.File("voice-x.json"), org.json.JSONObject(json.toString()))
        assertEquals("Open Gmail.", shown.said)
        assertEquals(2, shown.steps)
        assertEquals("Claude" to 3000L, shown.parts.first())
        assertEquals(500L, shown.speechLagMs)
    }

    @Test
    fun recordingsAreSavedNewestFirstAndOldOnesDropped() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val store = VoiceLogStore(context)
        repeat(VoiceLogStore.KEEP + 3) { i ->
            val log = SessionLog(clock = { 0L }, startedAt = 1_700_000_000_000L + i * 1000L)
            log.setTranscript("session $i")
            log.end("done")
            store.save(log)
        }
        val list = store.list()
        assertEquals(VoiceLogStore.KEEP, list.size)
        assertEquals("session ${VoiceLogStore.KEEP + 2}", list.first().said)
        store.markUploaded(list.first().file)
        assertTrue(store.isUploaded(list.first().file))
        store.deleteAll()
        assertTrue(store.list().isEmpty())
    }

    @Test
    fun draggedButtonPositionBecomesAPercentage() {
        assertEquals(0, VoiceControllerMath.percent(0, 900))
        assertEquals(50, VoiceControllerMath.percent(450, 900))
        assertEquals(100, VoiceControllerMath.percent(2000, 900))
        assertEquals(0, VoiceControllerMath.percent(10, 0))
    }

    @Test
    fun aTapTogglesListeningAndALongPressDismisses() {
        assertEquals(Press.START_LISTENING, VoiceControllerMath.press(120, listening = false))
        assertEquals(Press.STOP_LISTENING, VoiceControllerMath.press(120, listening = true))
        assertEquals(Press.DISMISS, VoiceControllerMath.press(VoiceControllerMath.HOLD_MS, listening = true))
        assertEquals(Press.DISMISS, VoiceControllerMath.press(2000, listening = false))
    }

    @Test
    fun aPauseIsToldApartFromSpeakingAndFromStopping() {
        val input = DecisionInput("In Brave, find the tab for base dash.", true, "App: Home\n", null, emptyList())
        assertTrue(VoiceAgent.situationBlock(input).contains("the user is still speaking"))
        val paused = VoiceAgent.situationBlock(input.copy(paused = true))
        assertTrue(paused.contains("the user has paused"))
        assertFalse(paused.contains("still speaking"))
        // Once the microphone is off, a pause no longer matters.
        assertTrue(VoiceAgent.situationBlock(input.copy(stillSpeaking = false, paused = true)).contains("has stopped speaking"))
    }

    @Test
    fun theRecogniserReportsWhenTheSpeakerStops() {
        val buffer = TranscriptBuffer()
        buffer.accept("""{"type":"Results","is_final":false,"channel":{"alternatives":[{"transcript":"open gmail"}]}}""")
        assertFalse(buffer.lastSpeechFinal)
        buffer.accept("""{"type":"Results","is_final":true,"speech_final":true,"channel":{"alternatives":[{"transcript":"open gmail"}]}}""")
        assertTrue(buffer.lastSpeechFinal)
        buffer.accept("""{"type":"Results","is_final":false,"channel":{"alternatives":[{"transcript":"and"}]}}""")
        assertFalse(buffer.lastSpeechFinal)
    }

    @Test
    fun defaultAppsAreListedForKindsOfApp() {
        val input = DecisionInput(
            "open the browser", true, "App: Home\n", null, emptyList(),
            apps = listOf("Brave", "Chrome"), defaults = linkedMapOf("web browser" to "Brave", "email" to "Gmail")
        )
        val block = VoiceAgent.startingScreenBlock(input)
        assertTrue(block.contains("web browser: Brave; email: Gmail"))
        assertTrue(block.indexOf("DEFAULT APPS") < block.indexOf("STARTING SCREEN"))
        assertFalse(VoiceAgent.startingScreenBlock(input.copy(defaults = emptyMap())).contains("DEFAULT APPS"))
    }

    @Test
    fun lookingAgainAtAnUnchangedScreenSaysToStopLooking() {
        assertTrue(VoiceControllerMath.lookResult(true, 0).contains("changed"))
        assertEquals("the screen is the same as before", VoiceControllerMath.lookResult(false, 1))
        assertTrue(VoiceControllerMath.lookResult(false, 2).contains("Do not look again"))
    }

    @Test
    fun touchesAreAimedAwayFromTheKeyboardToo() {
        val body = android.graphics.Rect(0, 800, 1000, 1600)
        val keyboard = android.graphics.Rect(0, 1100, 1000, 2000)
        val button = android.graphics.Rect(450, 900, 550, 1000)
        // Center (500,1200) is under the keyboard; the spot near the top (500,960) is under the button.
        assertEquals(null, VoiceGuard.tapPoint(android.graphics.Rect(0, 1200, 1000, 1600), listOf(keyboard)))
        val point = VoiceGuard.tapPoint(body, listOf(button, keyboard))
        assertNotNull(point)
        assertFalse(keyboard.contains(point!!.first.toInt(), point.second.toInt()))
        assertFalse(button.contains(point.first.toInt(), point.second.toInt()))
    }

    @Test
    fun typedTextCanReplaceOrGoBeforeOrAfterWhatIsThere() {
        val signature = "Dan\nFounder"
        assertEquals("Any news?", VoiceGuard.compose(signature, "Any news?", "replace"))
        assertEquals("Any news?\n\nDan\nFounder", VoiceGuard.compose(signature, "Any news?", "start"))
        assertEquals("Dan\nFounder Any news?", VoiceGuard.compose(signature, "Any news?", "end"))
        assertEquals("Julian Haffner", VoiceGuard.compose("Haffner", "Julian", "start"))
        assertEquals("Julian", VoiceGuard.compose("", "Julian", "start"))
    }

    @Test
    fun expectedWordsPutUsedAppsFirstAndStayWithinTheBudget() {
        val apps = listOf("Brave", "Calendar", "Gmail", "A Very Long App Name Indeed") + (1..60).map { "App$it" }
        val terms = VoiceGuard.keyterms(emptyList(), listOf("Gmail", "Uninstalled"), listOf("Brave"), apps)
        assertEquals(listOf("Gmail", "Brave", "Calendar"), terms.take(3))
        assertEquals(40, terms.size)
        assertFalse(terms.contains("Uninstalled"))
        assertFalse(terms.contains("A Very Long App Name Indeed"))
        val url = Transcriber.listenUrl(listOf("Brave", "Google Maps"))
        assertTrue(url.contains("&endpointing=600"))
        assertTrue(url.endsWith("&keyterm=Brave&keyterm=Google%20Maps"))
        assertFalse(Transcriber.listenUrl(emptyList()).contains("keyterm"))
    }

    @Test
    fun aPartlyShownListSaysWhichRowsAreInView() {
        val lines = listOf(
            NodeLine(1, 0, "RecyclerView", rows = 215, columns = 1, scrollForward = true, scrollBackward = true),
            NodeLine(2, 1, "FrameLayout", text = "Stripe", row = 6),
            NodeLine(3, 2, "ImageView", description = "Add star"),
            NodeLine(4, 1, "FrameLayout", text = "Julian", row = 9),
            NodeLine(5, 1, "FrameLayout", text = "Dave", row = 14),
            NodeLine(6, 1, "FrameLayout", text = "Below the fold", row = 15, offscreen = true),
            NodeLine(7, 0, "Button", text = "Compose")
        )
        val marked = ScreenFormat.withShownRows(lines)
        assertEquals(6, marked[0].shownFrom)
        assertEquals(14, marked[0].shownTo)
        assertTrue(ScreenFormat.line(marked[0]).contains("size:215x1 showing only rows 7-15 (more above and below)"))
        // A list shown from its first row to its last says nothing extra.
        val whole = ScreenFormat.withShownRows(
            listOf(NodeLine(1, 0, "ListView", rows = 2, columns = 1), NodeLine(2, 1, "View", text = "a", row = 0), NodeLine(3, 1, "View", text = "b", row = 1))
        )
        assertFalse(ScreenFormat.line(whole[0]).contains("showing"))
        // At the top of a long list: only "more below".
        val top = ScreenFormat.withShownRows(
            listOf(NodeLine(1, 0, "ListView", rows = 50, columns = 1, scrollForward = true), NodeLine(2, 1, "View", text = "a", row = 0), NodeLine(3, 1, "View", text = "b", row = 7))
        )
        assertTrue(ScreenFormat.line(top[0]).contains("showing only rows 1-8 (more below)"))
    }

    @Test
    fun rowsOfAListInsideAnotherAreNotCountedForTheOuterOne() {
        val lines = listOf(
            NodeLine(1, 0, "RecyclerView", rows = 30, columns = 1),
            NodeLine(2, 1, "View", text = "first", row = 0),
            NodeLine(3, 1, "GridView", rows = 40, columns = 2),
            NodeLine(4, 2, "View", text = "cell", row = 25),
            NodeLine(5, 1, "View", text = "second", row = 1)
        )
        val marked = ScreenFormat.withShownRows(lines)
        assertEquals(0, marked[0].shownFrom)
        assertEquals(1, marked[0].shownTo)
        assertEquals(25, marked[2].shownFrom)
    }

    @Test
    fun namesAreTidiedListedAndLeadTheExpectedWords() {
        val apps = listOf("Brave", "Gmail", "WhatsApp")
        assertEquals(
            listOf("Wife Lady", "Basedash"),
            VoiceGuard.cleanNames(listOf("Wife Lady", "gmail", " Basedash ", "wife lady", 7, "x", "a name that goes on for far too many words"), apps)
        )
        assertEquals(emptyList<String>(), VoiceGuard.cleanNames(null, apps))
        assertEquals(listOf("Basedash", "Mirage ID", "Wife Lady"), VoiceGuard.parseNames("Basedash, Mirage ID\nWife Lady\n\nbasedash"))
        val terms = VoiceGuard.keyterms(listOf("Basedash", "Wife Lady"), listOf("Gmail"), listOf("Brave"), apps)
        assertEquals(listOf("Basedash", "Wife Lady", "Gmail", "Brave", "WhatsApp"), terms)
        val input = DecisionInput("open base dash", true, "App: Home\n", null, emptyList(), apps = apps, names = listOf("Basedash", "Wife Lady"))
        val block = VoiceAgent.startingScreenBlock(input)
        assertTrue(block.contains("NAMES THE USER USES"))
        assertTrue(block.contains("Basedash, Wife Lady"))
        assertFalse(VoiceAgent.startingScreenBlock(input.copy(names = emptyList())).contains("NAMES THE USER USES"))
    }

    @Test
    fun notesFromEarlierScreensAreShownBackAndScrollsSayWhereTheyLanded() {
        val input = DecisionInput("count them", false, "App: Home\n", "App: Settings\n", emptyList())
        assertFalse(VoiceAgent.situationBlock(input).contains("YOUR NOTES"))
        val noted = VoiceAgent.situationBlock(input.copy(notes = listOf("rows 1-10: 3 mention Google", "rows 11-19: 1 more")))
        assertTrue(noted.contains("YOUR NOTES FROM EARLIER SCREENS"))
        assertTrue(noted.contains("- rows 1-10: 3 mention Google\n- rows 11-19: 1 more\n"))
        assertTrue(noted.indexOf("YOUR NOTES") < noted.indexOf("CURRENT SCREEN"))
        assertEquals("rows 1-10: none", Decision("scroll", mapOf("note" to " rows 1-10: none "), 0).note)
        assertNull(Decision("scroll", mapOf("note" to "  "), 0).note)

        val list = NodeLine(6, 0, "RecyclerView", rows = 84, columns = 1, shownFrom = 9, shownTo = 18)
        assertEquals("ok: now showing rows 10-19 of 84", VoiceControllerMath.scrollOutcome(true, list))
        assertTrue(VoiceControllerMath.scrollOutcome(false, list).contains("nothing new came into view"))
        assertEquals("ok: different content is in view now", VoiceControllerMath.scrollOutcome(true, null))
    }

    @Test
    fun screenfulsOfAListAreJoinedWithoutRepeatingTheOverlap() {
        val all = mutableListOf("r1", "r2", "r3", "r4")
        assertEquals(2, VoiceGuard.mergeRows(all, listOf("r3", "r4", "r5", "r6")))
        assertEquals(listOf("r1", "r2", "r3", "r4", "r5", "r6"), all)
        // No overlap (the scroll jumped): everything is new.
        assertEquals(2, VoiceGuard.mergeRows(all, listOf("r9", "r10")))
        // The same screenful again adds nothing.
        assertEquals(0, VoiceGuard.mergeRows(all, listOf("r9", "r10")))
        // Rows that repeat inside the data are kept when they are not the overlap.
        val same = mutableListOf("a", "b")
        assertEquals(2, VoiceGuard.mergeRows(same, listOf("b", "b", "c")))
        assertEquals(listOf("a", "b", "b", "c"), same)
    }

    @Test
    fun waitingStraightAfterItsOwnStepIsQuestionedOnceAndNumbersAreNotReformatted() {
        val input = DecisionInput("find customer 228", false, "App: Files\n", "App: FX\n", emptyList())
        assertFalse(VoiceAgent.situationBlock(input).contains("You just called wait"))
        val nudged = VoiceAgent.situationBlock(input.copy(nudge = true))
        assertTrue(nudged.contains("You just called wait straight after a step of your own"))
        assertTrue(nudged.endsWith("Choose the single next step."))
        val url = Transcriber.listenUrl(emptyList())
        assertFalse(url.contains("smart_format"))
        assertTrue(url.contains("punctuate=true") && url.contains("numerals=true"))
    }

    @Test
    fun appNotesAreTidiedMergedAndShownToTheModel() {
        val apps = listOf("Amazon Shopping", "Tesla")
        val cleaned = VoiceGuard.cleanAppNotes(
            listOf(
                mapOf("app" to "tesla", "note" to "The climate switch takes a few seconds to show its new state."),
                mapOf("app" to "My Files", "note" to "Tapping a file opens Open with;\nlong press to select and share."),
                mapOf("app" to "Tesla", "note" to "short"),
                "not a note"
            ),
            apps
        )
        assertEquals(listOf("Tesla", "My Files"), cleaned.map { it.first })
        assertFalse(cleaned[1].second.contains('\n'))
        val old = (1..8).map { "Tesla" to "older note number $it" }
        val merged = VoiceGuard.mergeAppNotes(old, cleaned + cleaned, perApp = 3)
        assertEquals(3, merged.count { it.first == "Tesla" })
        assertEquals(cleaned[0], merged[0])
        assertEquals(1, merged.count { it.first == "My Files" })
        val block = VoiceAgent.startingScreenBlock(
            DecisionInput("x", false, "App: Files\n", null, emptyList(), appNotes = cleaned)
        )
        assertTrue(block.contains("WHAT YOU NOTED ABOUT APPS IN EARLIER SESSIONS"))
        assertTrue(block.contains("Tesla: The climate switch takes"))
        assertFalse(
            VoiceAgent.startingScreenBlock(DecisionInput("x", false, "App: Files\n", null, emptyList()))
                .contains("WHAT YOU NOTED")
        )
    }

    @Test
    fun ignoredPressesAreReportedAndIdleChatterWaitsForPauses() {
        assertEquals("ok", VoiceControllerMath.pressOutcome("ok", same = false))
        assertTrue(VoiceControllerMath.pressOutcome("ok", same = true).contains("nothing on screen changed"))
        assertTrue(VoiceControllerMath.pressOutcome("ok", same = true).contains("touch the screen there instead"))
        val touched = VoiceControllerMath.pressOutcome("ok (touched the screen there)", same = true)
        assertTrue(touched.startsWith("ok (touched the screen there), but nothing"))
        assertFalse(VoiceControllerMath.holdForPause(VoiceControllerMath.IDLE_ANSWERS - 1, paused = false, speaking = true))
        assertTrue(VoiceControllerMath.holdForPause(VoiceControllerMath.IDLE_ANSWERS, paused = false, speaking = true))
        assertFalse(VoiceControllerMath.holdForPause(VoiceControllerMath.IDLE_ANSWERS, paused = true, speaking = true))
        assertFalse(VoiceControllerMath.holdForPause(VoiceControllerMath.IDLE_ANSWERS, paused = false, speaking = false))
    }
}
