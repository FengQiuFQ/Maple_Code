package io.github.mangi.eta.ui.components.chat

import androidx.compose.foundation.text.input.TextFieldState
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ConversationReferenceOutputTransformationTest {
    @Test fun transformsMultiplePastedIdsWithoutShiftingLaterRanges() {
        val input = TextFieldState("参考conv-first，再看archive-second。")
        val output = ConversationReferenceOutputTransformation(
            mapOf("conv-first" to "第一个对话", "archive-second" to "第二个对话"), "新对话",
        )
        input.edit { with(output) { transformOutput() } }
        assertEquals("参考「第一个对话」，再看「第二个对话」。", input.text.toString())
    }

    @Test fun linkRangesPointAtTitlesInTheStyledDisplayText() {
        val titles = mapOf("conv-first" to "第一个对话", "archive-second" to "第二")
        val text = "参考conv-first，再看[旧名](maplecode://conversation/archive-second)。"
        val refs = io.github.mangi.eta.agent.model.ConversationReferenceCodec.references(text, titles, "新对话")
        val display = buildString {
            var offset = 0
            refs.forEach { ref ->
                append(text, offset, ref.start)
                append(ref.title)
                offset = ref.end
            }
            append(text, offset, text.length)
        }
        val ranges = conversationLinkRanges(refs)
        assertEquals("参考第一个对话，再看第二。", display)
        assertEquals(listOf("第一个对话", "第二"), ranges.map { display.substring(it.start, it.end) })
        assertEquals(listOf("conv-first", "archive-second"), ranges.map { it.id })
    }

    @Test fun insertedReferenceIsSeparatedFromNeighbouringText() {
        val input = TextFieldState("看看这个")
        input.edit { selection = androidx.compose.ui.text.TextRange(2) }
        input.insertConversationReference("conv-abc")
        assertEquals("看看 conv-abc 这个", input.text.toString())
        assertEquals(androidx.compose.ui.text.TextRange(12), input.selection)

        val empty = TextFieldState("")
        empty.insertConversationReference("conv-abc")
        assertEquals("conv-abc ", empty.text.toString())
    }

    @Test fun recalledMessageWithSavedLinksShowsOnlyNames() {
        val input = TextFieldState("继续[已删除的对话](maplecode://conversation/conv-deleted)\n然后继续")
        val output = ConversationReferenceOutputTransformation(emptyMap(), "新对话")
        input.edit { with(output) { transformOutput() } }
        assertEquals("继续「已删除的对话」\n然后继续", input.text.toString())
    }
}
