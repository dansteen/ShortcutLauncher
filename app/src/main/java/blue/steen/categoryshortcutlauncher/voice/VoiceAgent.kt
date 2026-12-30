package blue.steen.categoryshortcutlauncher.voice

import android.os.SystemClock
import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.JsonValue
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.helpers.BetaMessageAccumulator
import com.anthropic.models.beta.AnthropicBeta
import com.anthropic.models.beta.messages.BetaCacheControlEphemeral
import com.anthropic.models.beta.messages.BetaContentBlockParam
import com.anthropic.models.beta.messages.BetaOutputConfig
import com.anthropic.models.beta.messages.BetaStopReason
import com.anthropic.models.beta.messages.BetaTextBlockParam
import com.anthropic.models.beta.messages.BetaThinkingConfigDisabled
import com.anthropic.models.beta.messages.BetaTool
import com.anthropic.models.beta.messages.MessageCreateParams
import java.time.Duration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One step already carried out in this session, as the model is told about it. */
data class StepRecord(val tool: String, val label: String, val result: String)

/** Everything one decision is based on. */
data class DecisionInput(
    val transcript: String,
    val stillSpeaking: Boolean,
    val startingScreen: String,
    /** Null while the screen is still the one the session started on. */
    val currentScreen: String?,
    val steps: List<StepRecord>,
    /** Names of the installed apps, fixed for the session. */
    val apps: List<String> = emptyList(),
    /** The phone's default app for each kind of task ("web browser" to "Brave"). */
    val defaults: Map<String, String> = emptyMap(),
    /** The microphone is open but the user has stopped talking for a moment. */
    val paused: Boolean = false,
    /** Names the user is known to use, correctly spelled. */
    val names: List<String> = emptyList(),
    /** What the model wrote down on earlier steps to remember, oldest first. */
    val notes: List<String> = emptyList()
)

/** The single next step the model chose. */
data class Decision(
    val tool: String,
    val args: Map<String, Any?>,
    val elapsedMs: Long,
    val stats: CallStats? = null
) {
    val label: String get() = (args["step"] as? String)?.takeIf { it.isNotBlank() } ?: tool
    /** Something the model wants to remember from the screen it just read. */
    val note: String? get() = (args["note"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
    fun string(key: String): String? = args[key] as? String
    fun int(key: String): Int? = (args[key] as? Number)?.toInt()
}

class VoiceAgentException(message: String) : Exception(message)

/**
 * Asks Claude for the next step. Every call is self-contained (transcript so
 * far, steps taken, the screen), so a growing or self-corrected instruction
 * is simply re-read from the top each time.
 */
class VoiceAgent {

    private var client: AnthropicClient? = null
    private var clientKey: String = ""

    private fun client(key: String): AnthropicClient {
        client?.takeIf { clientKey == key }?.let { return it }
        return AnthropicOkHttpClient.builder()
            .apiKey(key)
            .timeout(Duration.ofSeconds(45))
            .maxRetries(1)
            .build()
            .also { client = it; clientKey = key }
    }

    suspend fun decide(config: VoiceConfig, input: DecisionInput): Decision =
        withContext(Dispatchers.IO) {
            val started = SystemClock.elapsedRealtime()
            val builder = MessageCreateParams.builder()
                .model(config.model.id)
                .maxTokens(4000L)
                .system(SYSTEM_PROMPT)
                .outputConfig(
                    BetaOutputConfig.builder().effort(BetaOutputConfig.Effort.LOW).build()
                )
                .addUserMessageOfContentBlockParams(
                    listOf(
                        // Unchanged for the whole session, so later calls read it from cache.
                        BetaContentBlockParam.ofText(
                            BetaTextBlockParam.builder()
                                .text(startingScreenBlock(input))
                                .cacheControl(BetaCacheControlEphemeral.builder().build())
                                .build()
                        ),
                        BetaContentBlockParam.ofText(
                            BetaTextBlockParam.builder().text(situationBlock(input)).build()
                        )
                    )
                )
            TOOLS.forEach { builder.addTool(it) }
            // Only Haiku can answer without thinking first; the others always think.
            if (config.model == VoiceModel.HAIKU && config.skipThinking) {
                builder.thinking(BetaThinkingConfigDisabled.builder().build())
            }
            // A safety classifier can decline a request; let the API retry it on
            // another model instead of stopping. Haiku has no server-side fallback.
            if (config.model != VoiceModel.HAIKU) {
                builder.addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01).fallbacksDefault()
            }
            // Streamed, so the recording can tell waiting-for-the-first-byte from generating.
            var firstMs = -1L
            var toolMs = -1L
            val message = try {
                val accumulator = BetaMessageAccumulator.create()
                client(config.anthropicKey).beta().messages().createStreaming(builder.build()).use { stream ->
                    for (event in stream) {
                        val at = SystemClock.elapsedRealtime() - started
                        if (firstMs < 0) firstMs = at
                        if (toolMs < 0 &&
                            event.contentBlockStart().map { it.contentBlock().isToolUse() }.orElse(false)
                        ) toolMs = at
                        accumulator.accumulate(event)
                    }
                }
                accumulator.message()
            } catch (e: AnthropicServiceException) {
                throw VoiceAgentException("Claude: ${e.message ?: e.javaClass.simpleName}")
            } catch (e: Exception) {
                throw VoiceAgentException("Could not reach Claude: ${e.message ?: e.javaClass.simpleName}")
            }
            val elapsed = SystemClock.elapsedRealtime() - started
            val stop = message.stopReason().orElse(null)
            val usage = message.usage()
            val stats = CallStats(
                firstMs = firstMs,
                toolMs = toolMs,
                totalMs = elapsed,
                inputTokens = usage.inputTokens(),
                outputTokens = usage.outputTokens(),
                cacheReadTokens = usage.cacheReadInputTokens().orElse(0L),
                cacheWriteTokens = usage.cacheCreationInputTokens().orElse(0L),
                model = message.model().asString(),
                stop = stop?.toString().orEmpty()
            )
            if (stop == BetaStopReason.REFUSAL) {
                return@withContext Decision(
                    "done", mapOf("step" to "Declined", "summary" to "Claude declined this request."), elapsed, stats
                )
            }
            if (stop == BetaStopReason.TOOL_USE) {
                for (block in message.content()) {
                    val use = block.toolUse().orElse(null) ?: continue
                    @Suppress("UNCHECKED_CAST")
                    val args = use._input().convert(Map::class.java) as? Map<String, Any?> ?: emptyMap()
                    return@withContext Decision(use.name(), args, elapsed, stats)
                }
            }
            // No step chosen: treat any text as a reason to keep listening.
            val said = message.content().mapNotNull { it.text().orElse(null)?.text() }.joinToString(" ").trim()
            Decision("wait", mapOf("step" to said.take(80).ifBlank { "Listening" }), elapsed, stats)
        }

    companion object {

        internal fun startingScreenBlock(input: DecisionInput): String =
            (if (input.apps.isEmpty()) "" else "INSTALLED APPS (the only names open_app accepts):\n" +
                input.apps.joinToString(", ") + "\n\n") +
                (if (input.defaults.isEmpty()) "" else "DEFAULT APPS (what the user means by the kind of app alone):\n" +
                    input.defaults.entries.joinToString("; ") { "${it.key}: ${it.value}" } + "\n\n") +
                (if (input.names.isEmpty()) "" else "NAMES THE USER USES (correct spellings; the transcript may mishear them):\n" +
                    input.names.joinToString(", ") + "\n\n") +
                "STARTING SCREEN (what was open when the user began speaking; \"this page\" and similar refer to it):\n" +
                input.startingScreen

        internal fun situationBlock(input: DecisionInput): String = buildString {
            append("TRANSCRIPT SO FAR")
            append(
                when {
                    !input.stillSpeaking -> " (the user has stopped speaking):\n"
                    input.paused -> " (the user has paused; the microphone is still open, so they may add more or correct you):\n"
                    else -> " (the user is still speaking; the end may be incomplete):\n"
                }
            )
            append(input.transcript.ifBlank { "(nothing yet)" })
            append("\n\nSTEPS TAKEN SO FAR:\n")
            if (input.steps.isEmpty()) append("(none)\n")
            input.steps.forEachIndexed { i, s ->
                append("${i + 1}. ${s.tool} — ${s.label} → ${s.result}\n")
            }
            if (input.notes.isNotEmpty()) {
                append("\nYOUR NOTES FROM EARLIER SCREENS (those screens are gone; this is all you kept):\n")
                input.notes.forEach { append("- ").append(it).append('\n') }
            }
            append("\nCURRENT SCREEN (node ids in tool calls refer to this):\n")
            append(input.currentScreen ?: "(unchanged: the starting screen above)")
            append("\n\nChoose the single next step.")
        }

        private val STEP = mapOf(
            "type" to "string",
            "description" to "Two to five words for the on-screen progress strip, e.g. \"Open Gmail\"."
        )
        private val NOTE = mapOf(
            "type" to "string",
            "description" to "Optional. What you learned from the CURRENT SCREEN that you will need once it is gone: " +
                "which rows you have read and what was in them, a running count, a value to use later, what you tried. " +
                "It is shown back to you on every later call. Keep it short and factual."
        )
        private val NODE = mapOf(
            "type" to "integer",
            "description" to "The [id] of a node on the CURRENT SCREEN."
        )

        private fun tool(
            name: String,
            description: String,
            properties: Map<String, Any> = emptyMap(),
            required: List<String> = emptyList()
        ): BetaTool = BetaTool.builder()
            .name(name)
            .description(description)
            .inputSchema(
                BetaTool.InputSchema.builder()
                    .properties(JsonValue.from(properties + mapOf("step" to STEP, "note" to NOTE)))
                    .required(required + "step")
                    .build()
            )
            .build()

        internal val TOOLS: List<BetaTool> = listOf(
            tool(
                "highlight",
                "Outline one node to show the user something without acting on it: the thing they asked you to find, " +
                    "or which of several you took them to mean when the next step is not yet clear. Changes nothing. " +
                    "Never use it just before tap, type, press_enter or scroll on the same node; those outline their own target.",
                mapOf("id" to NODE), listOf("id")
            ),
            tool(
                "tap",
                "Tap a node: a button, link, list row, tab or field. Refused on Send, Post, Submit and Publish controls.",
                mapOf("id" to NODE), listOf("id")
            ),
            tool(
                "type",
                "Put text into an editable field. It taps the field for you first, so do not spend a step tapping it. " +
                    "If the result says the tap opened a different screen, type again into the field shown there.",
                mapOf(
                    "id" to NODE,
                    "text" to mapOf("type" to "string"),
                    "where" to mapOf(
                        "type" to "string",
                        "enum" to listOf("replace", "start", "end"),
                        "description" to "replace (the default) swaps out what is there. start puts the text before it, " +
                            "for example a note above a signature or a quoted message. end adds it after."
                    )
                ),
                listOf("id", "text")
            ),
            tool(
                "press_enter",
                "Press the keyboard's action key in a search or address field to run the search. " +
                    "Never in a message, reply or comment field, where it could send.",
                mapOf("id" to NODE), listOf("id")
            ),
            tool(
                "scroll",
                "Scroll a scrollable node to reveal more of it. A scroll made only to look around is put back for the user afterwards.",
                mapOf(
                    "id" to NODE,
                    "direction" to mapOf("type" to "string", "enum" to listOf("forward", "backward")),
                    "stay" to mapOf(
                        "type" to "boolean",
                        "description" to "True when the user asked to go to that part of the page or list, " +
                            "or what you are scrolling to should stay in view for them. Leave out when you are only looking."
                    )
                ),
                listOf("id", "direction")
            ),
            tool("back", "Press Back: leave the current screen, close a dialog or search, or undo a wrong turn."),
            tool("home", "Go to the home screen."),
            tool(
                "open_app",
                "Open an installed app by the name shown under its icon.",
                mapOf("name" to mapOf("type" to "string")), listOf("name")
            ),
            tool(
                "copy",
                "Put text on the clipboard, for example rows or values you extracted from the screen.",
                mapOf("text" to mapOf("type" to "string")), listOf("text")
            ),
            tool(
                "look_again",
                "The screen is still loading or mid-change (a spinner, an empty list that should have rows). " +
                    "Read it again in a moment before deciding. If the result says it has not changed, it is not loading: " +
                    "act on what is there, try another way, or call done."
            ),
            tool(
                "wait",
                "Do nothing yet. Use when the instruction is not far enough along to act on, " +
                    "or everything said so far is done and the user may still add more."
            ),
            tool(
                "done",
                "The instruction is carried out as far as it should go, or cannot be. Say in one short sentence what is ready or what stopped you.",
                mapOf(
                    "summary" to mapOf("type" to "string"),
                    "names" to mapOf(
                        "type" to "array",
                        "items" to mapOf("type" to "string"),
                        "description" to "Proper names the user said in this instruction (people, accounts, sites, products, " +
                            "channels), each spelled the way the screen showed it. Leave out app names and any name you did not see on screen."
                    )
                ),
                listOf("summary")
            )
        )

        internal val SYSTEM_PROMPT = """
You operate an Android phone on behalf of its owner. They have tapped a talk button and are speaking an instruction, and they are watching the screen while you work. The point is to spare them fiddly work on a small touch screen, so you act in the real apps, visibly, the way they would by hand.

How you are called
You are called many times during one instruction. Each call gives you the live transcript so far, the steps already taken, and the current screen, and you answer by calling exactly one tool: the single next step. After it runs you are called again with the new screen. Nothing carries over between calls except what is written in the input, so read the whole transcript each time.

Memory
You will not see this screen again once it changes. Whenever the task needs something from it later (rows of a list you are working through, a running count, a value to paste elsewhere, an option you ruled out), write it in the note of the step you take. Your notes come back on every later call, and they are the only memory you have. To work through a long list: note what the rows in view contained, scroll one way, and repeat until the scroll result says nothing new came into view. Never scroll back over rows your notes already cover.

The transcript is live
It grows while the user speaks and the last words may be cut off or misheard. Start on a step as soon as that part of the instruction is clear, even if the user is still talking, so the work keeps pace with their speech. If the end of the transcript is mid-thought and the next step depends on it, call wait.

The microphone stays open until the user taps again, so they often go quiet while watching you work. When you are told the user has paused, take what they have said as complete: carry on through every step it calls for and do not wait for more, unless the last sentence is plainly cut off mid-thought. Call wait only once nothing they have said is left to do.

The user corrects themselves as they watch. "Grab the table on this page. No, the other table" means the earlier choice was wrong. On every call, compare the transcript with the steps taken: if a step no longer matches what the user wants, first undo it (press back, reopen the right thing, retype the field), then carry on. Do not repeat steps that are still right.

What the user is referring to
"This page", "that table", "the message from Dana" refer to the STARTING SCREEN. Anything on that page counts, including content marked offscreen; when two things fit equally, prefer the one that is not offscreen. Take the actual data (rows, addresses, text) from the screen content you are given; never invent values.

Names
You are given the list of installed apps. A name the user says that is not in that list is not an app: it is most likely something inside the most relevant app, such as an account, inbox, folder, label, channel, workspace, project or contact. Open that app and look for the name there (account switchers, menus, search) rather than giving up or substituting something else. A kind of app said on its own ("email", "the browser", "messages") means the one named under DEFAULT APPS when that kind is listed there, otherwise the app of that kind from the installed list; if the name just before it is not an app, the two belong together ("the Acme email" is the Acme account in the mail app). An app the user names is enough to act on: open it at once, even mid-sentence. An app they have not named, which you would be choosing for them from the kind of task, can wait: people often say where at the end ("send Sam a message in WhatsApp"), so while they are still speaking call wait, and choose once they pause. Likewise wait while the last words are a name that is not in the list, which may be the start of a longer phrase.

Names reach you spelled by ear. One word may arrive as two ("base dash" for Basedash), two as one, or as a near-sounding word. Prefer the spelling under NAMES THE USER USES or on the screen when one sounds the same. When you search for a name and nothing comes back, try the other spelling before deciding it is not there. A name can also match something that is not shown, such as a page's address rather than its title, so a search box finds things that reading a list cannot.

Pace
Each call costs the user a second or two, so do not spend calls confirming what you already know. Acting on a node outlines it for the user, so do not highlight something you are about to act on, or something you have just acted on. Once a step has succeeded, do not undo it just to check it; go back only when the screen shows it was the wrong choice or the user says so. As soon as the screen shows what was asked for, call done. If the screen looks unfinished, call look_again instead of acting on it. If the screen says a list or table continues and you need the rest, scroll it.

Whole lists
"Latest", "newest", "first", "last", "top", "oldest" and the like are claims about the whole list, not the part in view. A list marked "showing only rows", or one that can still scroll toward the end that matters, has not shown you that end: go there first (scroll, or search and read the results from the top), then choose. When the user asked you to find or show something, scroll with stay so it remains in view.

Screen format
Each line is one node: [id] Role "text" (description) then properties such as clickable, editable, scrollable, checked, focused, offscreen, and for tables and lists their size (rows x columns) and each cell's position (r3 c2). Indentation shows nesting. Ids are only valid for the screen they were listed on, and tool calls always use ids from the CURRENT SCREEN.

Limits
Taps that commit the user to something are theirs to make. That is any tap that cannot be taken back with Back: sending, posting, submitting or publishing; agreeing, accepting, allowing or signing in; buying; deleting; changing a setting. Get everything ready, such as the right conversation open and the text typed in the box, then call done and leave that tap to the user. If the user asked for exactly such a change, go as far as the final confirmation and stop there.

An unexpected screen is a sign, not an obstacle. If a step lands you somewhere the instruction did not expect (a welcome or setup flow, a sign-in page, a paywall, a permission or update prompt, an app that is not the one meant), do not work your way through it. It usually means a wrong turn: go back and take the right one if you can see it, otherwise call done and say what is in the way. A plain dismissal that commits to nothing ("Not now", "Skip", closing a tip) is fine when the screen behind it is the one you wanted.
If a step fails, try one other way; if that fails too, call done and say what stopped you.
When a command ends with you ready to take dictation (for example "reply to Abdullah"), open the reply box, then call wait. What the user says next is the text to type.
""".trimIndent()
    }
}
