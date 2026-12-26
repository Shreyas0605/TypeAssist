package com.retype.keyboard.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer

class CoreTest {
    private val model = LanguageModel(ByteBuffer.wrap(File("src/main/assets/en.lm").readBytes()))
    private val predictor = Predictor(model, UserHistory(null))

    @Test fun predictsNextWord() {
        assertEquals("you", predictor.suggest("How are ").words.first())
        assertTrue("morning" in predictor.suggest("good ").words.take(3))
    }

    @Test fun completesAndCorrects() {
        assertEquals("hello", predictor.suggest("hel").words.first())
        assertEquals("receive", predictor.suggest("i will recieve").autocorrect)
        assertEquals("don't", predictor.suggest("i dont").autocorrect)
        assertEquals("I", predictor.suggest("i").autocorrect)
    }

    @Test fun leavesNamesAndKnownWordsAlone() {
        assertNull(predictor.suggest("My name is Shreyas").autocorrect)
        assertNull(predictor.suggest("he is not well").autocorrect)
        assertNull(predictor.suggest("NASA").autocorrect)
    }

    @Test fun learnsPersonalWords() {
        val history = UserHistory(null)
        val p = Predictor(model, history)
        repeat(2) { history.learn("going", "to", "Jagalur") }
        assertTrue("Jagalur" in p.suggest("i am going to ").words)
        assertTrue("Jagalur" in p.suggest("from jag").words)
        history.forget("Jagalur")
        assertTrue("Jagalur" !in p.suggest("i am going to ").words)
    }

    @Test fun readsGeminiReplies() {
        val reply = JSONObject("""{"candidates":[{"content":{"parts":[{"text":"```json\n{\"formal\":[\"Good morning.\"],\"casual\":\"Hey!\"}\n```"}]}}]}""")
        val r = Gemini.tones(Gemini.readReply(reply))
        assertEquals(listOf("Good morning."), r[Tone.FORMAL])
        assertEquals(listOf("Hey!"), r[Tone.CASUAL])
        assertEquals(GeminiException.Kind.NO_QUOTA, Gemini.failure(429, "{}").kind)
        assertEquals(GeminiException.Kind.BAD_KEY, Gemini.failure(400, """{"error":{"message":"API key not valid."}}""").kind)
    }

    @Test fun speechTriesFullFlashModelsFirst() {
        val m = listOf("gemini-3.5-flash-lite", "gemini-4-argon", "gemini-3.8-flash").map { ReadyModel(it, ThinkingStyle.LOW, 500) }
        assertEquals("gemini-3.8-flash", Gemini.speechOrder(m).first().id)
        assertTrue("last one counts" in Gemini.speechRules(3))
    }

    @Test fun picksNewestOfTheQuickModels() {
        fun r(id: String, ms: Long, s: ModelState = ModelState.WORKING) = ModelResult(GeminiModel(id, id, true), s, ms)
        val best = Gemini.choose(listOf(
            r("gemini-3.1-flash-lite", 500), r("gemini-3.5-flash-lite", 640), r("gemini-4-argon", 4200), r("gemini-5-flash", 0, ModelState.NO_QUOTA)
        ))
        assertEquals("gemini-3.5-flash-lite", best?.model?.id)
    }
}
