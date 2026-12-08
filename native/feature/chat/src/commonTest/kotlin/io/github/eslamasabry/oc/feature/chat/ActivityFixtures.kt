package io.github.eslamasabry.oc.feature.chat

import io.github.eslamasabry.oc.core.model.transcript.MessageInfo
import io.github.eslamasabry.oc.core.model.transcript.MessageWithParts
import io.github.eslamasabry.oc.core.model.transcript.MsgTime
import io.github.eslamasabry.oc.core.model.transcript.Part
import io.github.eslamasabry.oc.core.model.transcript.PartType
import io.github.eslamasabry.oc.core.model.transcript.Role
import io.github.eslamasabry.oc.core.model.transcript.ToolState
import io.github.eslamasabry.oc.core.model.transcript.ToolStatus
import io.github.eslamasabry.oc.engine.transcript.ledger.LedgerTurn
import io.github.eslamasabry.oc.engine.transcript.ledger.TurnLedger
import kotlinx.collections.immutable.toImmutableList
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** One conversation for the Activity timeline: its turns, the helpers' own messages, the helpers known finished. */
internal data class ActivityFixture(
    val title: String,
    val turns: List<LedgerTurn>,
    val childMessages: Map<String, List<MessageWithParts>> = emptyMap(),
    val finishedChildren: Set<String> = emptySet(),
)

/** Builders for transcript messages and the two Activity fixtures (B-CHAT-ACT-001..008). */
internal object ActivityFixtures {
    const val RECORDED_SESSION = "ses_f771cf9f4ffe6RudGO7JgbqT3Q"
    const val RECORDED_CHILD = "ses_f7717c0ccffek2nFQFqayii0w4"
    const val RECORDED_PROMPT = "msg_088e828c3001kOuOYpz8JLRZrP"
    const val RECORDED_LAUNCH = "msg_088e828fc001wkJWWcbF4qgiMS"
    const val RECORDED_READ = "msg_088e8a646001cWar1dCEBa6y4b"

    // ---- builders ----

    fun json(vararg pairs: Pair<String, Any?>): JsonObject =
        JsonObject(pairs.mapNotNull { (k, v) -> toJson(v)?.let { k to it } }.toMap())

    private fun toJson(value: Any?): JsonElement? =
        when (value) {
            null -> null
            is JsonElement -> value
            is String -> JsonPrimitive(value)
            is Number -> JsonPrimitive(value)
            is Boolean -> JsonPrimitive(value)
            else -> error("unsupported $value")
        }

    fun user(id: String, text: String, createdMs: Long, session: String = SAMPLE_SESSION): MessageWithParts =
        message(id, Role.User, createdMs, session, listOf(textPart(id, "$id-t", text, session)))

    fun agent(id: String, createdMs: Long, parts: List<Part>, session: String = SAMPLE_SESSION): MessageWithParts =
        message(id, Role.Assistant, createdMs, session, parts)

    fun message(id: String, role: Role, createdMs: Long, session: String, parts: List<Part>): MessageWithParts =
        MessageWithParts(
            MessageInfo(id = id, sessionId = session, role = role, time = MsgTime(createdMs, null)),
            parts.map { it.copy(messageId = id, sessionId = session) }.toImmutableList(),
        )

    fun textPart(messageId: String, id: String, text: String, session: String = SAMPLE_SESSION): Part =
        Part(id = id, messageId = messageId, sessionId = session, type = PartType.Text, rawType = "text", text = text)

    @Suppress("LongParameterList") // a test builder: every field of a tool call arrives named
    fun tool(
        id: String,
        name: String,
        status: ToolStatus = ToolStatus.Completed,
        input: JsonObject = json(),
        metadata: JsonObject? = null,
        output: String? = null,
        startedAtMs: Long? = null,
        completedAtMs: Long? = null,
        callId: String? = "call-$id",
    ): Part =
        Part(
            id = id,
            messageId = "",
            sessionId = "",
            type = PartType.Tool,
            rawType = "tool",
            callId = callId,
            toolName = name,
            tool =
                ToolState(
                    status = status,
                    input = input,
                    metadata = metadata,
                    output = output,
                    startedAtMs = startedAtMs,
                    completedAtMs = completedAtMs,
                ),
        )

    fun turns(vararg messages: MessageWithParts): List<LedgerTurn> = TurnLedger.group(messages.toList())

    // ---- 'recorded' ----

    /**
     * Recorded on a real OpenCode 2 server (docs/qa/background-agent-proof: parent-messages.json, newest first there,
     * oldest first here; times from events.json). The prompt's words and the step's inputs come from that folder's
     * README; part ids are stand-ins (the recording keeps none). The child conversation was not recorded, so it has no
     * steps here: the helper is known finished only.
     */
    val recorded: ActivityFixture by lazy {
        val s = RECORDED_SESSION
        val launch =
            tool(
                "prt_launch",
                "subagent",
                input =
                    json(
                        "description" to "Add multiply function to calc.py",
                        "agent" to "general",
                        "background" to true,
                    ),
                metadata = json("sessionID" to RECORDED_CHILD),
                startedAtMs = 1_789_003_317_023,
                completedAtMs = 1_789_003_317_093,
            )
        val read =
            tool(
                "prt_read",
                "read",
                input = json("filePath" to "calc.py"),
                startedAtMs = 1_789_003_350_209,
                completedAtMs = 1_789_003_350_225,
            )
        ActivityFixture(
            title = "Background multiply helper",
            turns =
                turns(
                    user(RECORDED_PROMPT, "Use a background subagent to add a function multiply", 1_789_003_311_300, s),
                    agent(RECORDED_LAUNCH, 1_789_003_314_256, listOf(launch), s),
                    agent(
                        "msg_088e83ff8001aOKALW24ySR5I1",
                        1_789_003_319_331,
                        listOf(textPart("", "prt_delegated", "Delegated. A background subagent is now adding it.", s)),
                        s,
                    ),
                    message("msg_088e83f5f001BCcEiBKxKshQf4", Role.User, 1_789_003_343_403, s, emptyList()),
                    agent(RECORDED_READ, 1_789_003_350_145, listOf(read), s),
                    agent(
                        "msg_088e8c0f80019NQr8GZVd7UTCU",
                        1_789_003_355_413,
                        listOf(textPart("", "prt_done", "The background subagent finished.", s)),
                        s,
                    ),
                ),
            finishedChildren = setOf(RECORDED_CHILD),
        )
    }

    // ---- 'sample' ----

    const val SAMPLE_SESSION = "ses_sample"
    const val CHECKOUT_CHILD = "ses_sample_checkout"
    const val COPY_CHILD = "ses_sample_copy"
    const val LONG_FILE = "PricingPageHeroBannerCopyForTheAnnualAndMonthlyPlansWithRegionalPrices.md"
    const val LONG_COMMAND =
        "./gradlew :feature:pricing:assembleDebug :feature:pricing:desktopTest --console=plain --no-daemon --stacktrace"
    const val NOTE =
        "Set up the Pro and Team plans in the catalog with monthly and annual prices. The annual price saves two " +
            "months. The checkout test still fails on the currency rounding for yen; that needs a decision on " +
            "whether to round up or to the nearest whole yen before release."

    /**
     * MADE UP, not recorded: the recording has no helper steps and no failures. Two messages from the person; two
     * helpers open at once; edits of +184 and +62 -8; a long command; a failed command (exit 1) and a failed helper
     * step; a note of more than two lines; a plan update; a very long file name.
     */
    val sample: ActivityFixture by lazy {
        val t0 = 1_789_003_311_000L
        val plan = tool("p-plan", "todowrite", input = json(), startedAtMs = t0 + 2_000)
        val readPage =
            tool("p-read", "read", input = json("filePath" to "app/pricing/PricingPage.kt"), startedAtMs = t0 + 4_000)
        val checkout =
            tool(
                "p-checkout",
                "task",
                input = json("description" to "Set up the plans", "subagent_type" to "checkout"),
                metadata = json("sessionId" to CHECKOUT_CHILD),
                output = NOTE,
                startedAtMs = t0 + 6_000,
                completedAtMs = t0 + 90_000,
            )
        val copy =
            tool(
                "p-copy",
                "task",
                input = json("description" to "Draft the plan copy", "subagent_type" to "copy"),
                metadata = json("sessionId" to COPY_CHILD),
                startedAtMs = t0 + 6_500,
                completedAtMs = t0 + 70_000,
            )
        val build =
            tool(
                "p-build",
                "bash",
                input = json("command" to LONG_COMMAND),
                metadata = json("exit" to 0),
                startedAtMs = t0 + 95_000,
            )
        val tests =
            tool(
                "p-tests",
                "bash",
                input = json("command" to "npm test -- pricing"),
                metadata = json("exit" to 1),
                output = "FAIL pricing.spec.ts",
                startedAtMs = t0 + 300_000,
            )
        val readSpec = tool("p-spec", "read", input = json("filePath" to "pricing.spec.ts"), startedAtMs = t0 + 310_000)
        ActivityFixture(
            title = "Ship the pricing page",
            turns =
                turns(
                    user("s-u1", "Ship the pricing page for the new plans\nKeep the old prices for now.", t0),
                    agent("s-a1", t0 + 1_000, listOf(plan, readPage, checkout, copy)),
                    agent("s-a2", t0 + 94_000, listOf(build)),
                    user("s-u2", "Why did the tests fail?", t0 + 290_000),
                    agent("s-a3", t0 + 295_000, listOf(tests, readSpec)),
                ),
            childMessages =
                mapOf(
                    CHECKOUT_CHILD to
                        listOf(
                            agent(
                                "c-a1",
                                t0 + 8_000,
                                listOf(
                                    tool(
                                        "c-edit",
                                        "edit",
                                        input = json("filePath" to "app/pricing/PlanCatalog.kt"),
                                        metadata = json("filediff" to json("additions" to 184, "deletions" to 0)),
                                        startedAtMs = t0 + 20_000,
                                    ),
                                    tool(
                                        "c-test",
                                        "bash",
                                        status = ToolStatus.Error,
                                        input = json("command" to "./gradlew :feature:checkout:test"),
                                        output = "Error: process exited with an internal failure at /tmp/x",
                                        startedAtMs = t0 + 60_000,
                                    ),
                                ),
                                CHECKOUT_CHILD,
                            ),
                        ),
                    COPY_CHILD to
                        listOf(
                            agent(
                                "y-a1",
                                t0 + 9_000,
                                listOf(
                                    tool(
                                        "y-edit",
                                        "edit",
                                        input = json("filePath" to "app/pricing/PricingCopy.kt"),
                                        metadata = json("filediff" to json("additions" to 62, "deletions" to 8)),
                                        startedAtMs = t0 + 30_000,
                                    ),
                                    tool(
                                        "y-write",
                                        "write",
                                        input = json("filePath" to "docs/$LONG_FILE"),
                                        startedAtMs = t0 + 50_000,
                                    ),
                                ),
                                COPY_CHILD,
                            ),
                        ),
                ),
        )
    }
}
