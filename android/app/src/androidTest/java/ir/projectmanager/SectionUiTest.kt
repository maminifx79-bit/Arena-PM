package ir.projectmanager

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test

class SectionUiTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Test fun createSectionThenCaptureInsideIt() {
        val dao = rule.activity.store.records()
        val project = Project(name = "آبتین")
        runBlocking { dao.saveProject(project,emptyList()) }
        rule.onNodeWithText("Projects").performClick()
        rule.waitUntil(6000) { rule.onAllNodesWithText(project.name).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText(project.name).performClick()
        rule.onNodeWithTag("addSection").performClick()
        rule.onNodeWithTag("sectionName").performTextInput("تحویل")
        rule.onNodeWithTag("saveSection").performClick()
        rule.waitUntil(6000) { rule.onAllNodesWithContentDescription("Add to تحویل").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithContentDescription("Add to تحویل").performClick()
        rule.onNodeWithTag("quickInput").performTextInput("فردا گزارش بفرستم")
        rule.awaitCapturePreview()
        rule.onNodeWithText("/ تحویل",substring = true,useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("confirmQuick").performClick()
        val id = runBlocking { dao.sectionsOf(project.id).single().id }
        rule.waitUntil(6000) { runBlocking { dao.members(id).singleOrNull()?.title } == "ارسال گزارش" }
    }
}
