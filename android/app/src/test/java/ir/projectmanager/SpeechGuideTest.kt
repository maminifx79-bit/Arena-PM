package ir.projectmanager

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class SpeechGuideTest {
    @Test fun everyDictationAliasIsListedAndWorks() {
        for ((words,expected) in NoteText.commands) {
            assertTrue(SpeechGuide.notes.any { words in it.second.split("  •  ") }, words)
            assertEquals(expected,NoteText.append("",words,false,true,false),words)
            assertEquals(words,NoteText.append("",words,false,false,false))
        }
        assertTrue(SpeechGuide.tasks.size >= 25)
    }
}
