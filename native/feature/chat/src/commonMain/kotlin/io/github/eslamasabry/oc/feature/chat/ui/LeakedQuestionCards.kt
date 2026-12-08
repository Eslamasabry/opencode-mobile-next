package io.github.eslamasabry.oc.feature.chat.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.feature.chat.presentation.LeakedAsk
import io.github.eslamasabry.oc.feature.chat.presentation.LeakedQuestion
import io.github.eslamasabry.oc.ui.design.motion.KitHaptic
import io.github.eslamasabry.oc.ui.design.tokens.Space
import io.github.eslamasabry.oc.ui.design.type.TextTone
import io.github.eslamasabry.oc.ui.design.type.TypeRole
import io.github.eslamasabry.oc.ui.kit.KitText
import io.github.eslamasabry.oc.ui.kit.KitTextKind
import io.github.eslamasabry.oc.ui.kit.choice.KitChoiceRow
import io.github.eslamasabry.oc.ui.kitchat.markdown.KitMarkdown
import io.github.eslamasabry.oc.ui.kitchat.markdown.KitMdSource
import io.github.eslamasabry.oc.ui.kitchat.request.KitQuestionCard

/**
 * B-CHAT-981/982: a reply whose model typed its question call as text, drawn as what it meant: the prose around the
 * call, then one question card per question. In the newest finished turn ([answerable]) a tap on an option sends
 * its label as the person's reply; elsewhere the card lists the options as plain text. No markup is shown.
 */
@Composable
internal fun LeakedQuestionCards(rowKey: String, question: LeakedQuestion, reply: ReplyActions, answerable: Boolean) {
    Column(
        Modifier.replyColumn(continued = false, continues = false),
        verticalArrangement = Arrangement.spacedBy(Space.S2.dp),
    ) {
        if (question.before.isNotEmpty()) LeakedProse("$rowKey#before", question.before, reply)
        question.questions.forEachIndexed { i, ask -> key(i) { LeakedAskCard(ask, reply, answerable) } }
        if (question.after.isNotEmpty()) LeakedProse("$rowKey#after", question.after, reply)
    }
}

@Composable
private fun LeakedProse(blockKey: String, text: String, reply: ReplyActions) {
    val blocks = remember(blockKey, text) { KitMdSource.blocks(blockKey, text, false) }
    KitMarkdown(blocks, reply.markdown)
}

@Composable
private fun LeakedAskCard(ask: LeakedAsk, reply: ReplyActions, answerable: Boolean) {
    KitQuestionCard(
        title = ask.header,
        question = ask.question,
        summary = "",
        choices = emptyList(),
        onChoose = {},
        answerLabel = "",
        onDetails = {},
        inPlace = true,
        other = {
            ask.options.forEach { option ->
                val description = option.description.takeIf { it.isNotBlank() }
                if (answerable) {
                    KitChoiceRow(
                        title = option.label,
                        selected = false,
                        supporting = description,
                        haptic = KitHaptic.Send,
                        onClick = { reply.onContinue(option.label) },
                    )
                } else {
                    KitText(option.label, role = TypeRole.Body, kind = KitTextKind.Reading)
                    if (description != null) {
                        KitText(description, role = TypeRole.Secondary, tone = TextTone.Secondary)
                    }
                }
            }
        },
    )
}
