package com.example

import androidx.test.core.app.ApplicationProvider
import com.example.lecture.Lecture
import com.example.lecture.StreamText
import com.example.lecture.studyPrompt
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LectureTest {
    @Test fun onlyCommittedWordsAreSavedAndPausesStartParagraphs() {
        val output = StringBuilder()
        val stream = StreamText { output.append(it) }
        stream.apply("""[{"type":"partial","open":[{"text":"حدس"}],"tail":[]}]""")
        assertTrue(output.isEmpty())
        stream.apply("""[{"type":"commit","words":[{"text":"دانش","start":0,"end":0.2},{"text":"جو","join":true,"start":0.2,"end":0.4}]}]""")
        stream.apply("""[{"type":"commit","words":[{"text":"امروز","start":0.5,"end":1.0},{"text":"درس","start":4,"end":5}]}]""")
        assertEquals("دانشجو امروز\n\nدرس", output.toString())
    }

    @Test fun promptKeepsTheWholeLectureAndTitle() {
        val content = "فصل یک\n".repeat(50000) + "پایان صحبت"
        val prompt = studyPrompt("مدار", content)
        assertTrue(prompt.contains("مدار"))
        assertTrue(prompt.contains(content))
    }

    @Test fun renamingPreservesAudioAndTranscript() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val item = Lecture(File(Lecture.root(context), "test"), "فیزیک", 123L, "wav").save()
        item.audio.writeBytes(byteArrayOf(1,2,3))
        item.text.writeText("قانون اول")
        item.copy(title = "جلسهٔ اول", state = "done", duration = 180).save()
        val loaded = Lecture.list(context).single { it.folder.name == "test" }
        assertEquals("جلسهٔ اول", loaded.title)
        assertEquals("قانون اول", loaded.text.readText())
        assertArrayEquals(byteArrayOf(1,2,3), loaded.audio.readBytes())
        assertEquals(180L, loaded.duration)
    }
}
