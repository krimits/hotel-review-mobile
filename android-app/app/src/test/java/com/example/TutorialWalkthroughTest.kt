package com.example

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Walks through `android-app/TUTORIAL.md` in the real app (Demo Mode) and saves a picture of
 * each step to `app/build/tutorial/`. If a step of the tutorial stops working, this test fails.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w393dp-h852dp-xhdpi")
class TutorialWalkthroughTest {

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private val outDir = File("build/tutorial").apply { mkdirs() }

    /** Lets background work (recommendations, reports) finish and animations settle. */
    private fun settle() = repeat(12) {
        rule.waitForIdle()
        Thread.sleep(40)
    }

    /** The message at the bottom covers buttons until it times out. */
    private fun waitForMessageToLeave() {
        settle()
        rule.mainClock.advanceTimeBy(12_000)
        settle()
    }

    private fun shot(name: String) {
        settle()
        val views = rule.onAllNodes(isRoot()).fetchSemanticsNodes()
            .map { (it.root as ViewRootForTest).view.rootView }
            .distinct()
        val out = Bitmap.createBitmap(views.first().width, views.first().height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        rule.runOnUiThread {
            views.forEachIndexed { i, view ->
                if (i > 0) canvas.drawColor(0x52000000) // the dimmed screen behind a sheet or dialog
                val at = IntArray(2).also(view::getLocationOnScreen)
                canvas.save()
                canvas.translate(at[0].toFloat(), at[1].toFloat())
                view.draw(canvas)
                canvas.restore()
            }
        }
        File(outDir, "$name.png").outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun tagStarts(prefix: String) = SemanticsMatcher("tag starts with $prefix") {
        it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true
    }

    private fun exists(m: SemanticsMatcher) = rule.onAllNodes(m).fetchSemanticsNodes().isNotEmpty()

    /** The first match, scrolled into view. */
    private fun show(m: SemanticsMatcher): SemanticsNodeInteraction {
        settle()
        if (!exists(m)) {
            val lists = rule.onAllNodes(hasScrollToNodeAction())
            for (i in lists.fetchSemanticsNodes().indices) {
                if (runCatching { lists[i].performScrollToNode(m) }.isSuccess) break
            }
        }
        val node = rule.onAllNodes(m)[0].assertExists()
        runCatching { node.performScrollTo() }
        settle()
        return node
    }

    private fun tap(m: SemanticsMatcher) {
        show(m).performClick()
        settle()
    }

    private fun button(text: String) = hasText(text, substring = true) and hasClickAction()

    @Test
    fun `every step of the tutorial works`() {
        rule.waitUntil(20_000) { exists(hasTestTag("nav_actions")) }

        // 1. Welcome guide
        show(button("Επόμενο"))
        shot("01-guide")
        tap(button("Παράλειψη"))
        shot("02-today")

        // 2. New review
        tap(hasTestTag("nav_reviews"))
        shot("03-reviews")
        tap(hasTestTag("add_review_fab"))
        show(hasTestTag("input_guest_name")).performTextReplacement("Μαρία Κ.")
        show(hasTestTag("input_review_text")).performTextReplacement(REVIEW)
        tap(hasTestTag("input_guest_present"))
        shot("04-new-review")
        tap(hasTestTag("submit_review_ai_button"))

        // 3. Find the review, see the analysis and confirm it
        show(hasTestTag("reviews_search_input")).performTextReplacement("διαρροή")
        waitForMessageToLeave()
        shot("05-search")
        val reviewId = tagOf("review_card_").removePrefix("review_card_")
        tap(hasTestTag("review_card_$reviewId"))
        shot("06-review")
        tap(hasTestTag("detail_confirm_analysis_button"))
        shot("07-confirmed")
        closeSheet()

        // 4. The five suggestions
        tap(hasTestTag("nav_actions"))
        shot("08-actions")
        show(hasTestTag("manager_goal_fast"))
        shot("09-preferences")
        val card = "action_card_$reviewId:MAINTENANCE"
        fun inCard(m: SemanticsMatcher) = m and hasAnyAncestor(hasTestTag(card))
        show(hasTestTag(card))
        val first = titleIn(card)
        tap(inCard(button("Εναλλακτικές")))
        show(inCard(button("Επιλογή")))
        shot("10-alternatives")
        tap(inCard(button("Εναλλακτικές")))
        tap(inCard(button("Πώς υπολογίστηκε")))
        shot("11-explanation")
        tap(inCard(button("Πώς υπολογίστηκε")))

        // 5. Reject, undo, approve
        tap(hasTestTag("reject_action_$reviewId:MAINTENANCE"))
        waitForMessageToLeave()
        show(hasTestTag(card))
        assertNotEquals("«Δεν ταιριάζει» must bring another action", first, titleIn(card))
        shot("12-rejected")
        tap(hasTestTag("restore_rejected_$reviewId:MAINTENANCE"))
        waitForMessageToLeave()
        show(hasTestTag(card))
        assertEquals("Undo must bring the first action back", first, titleIn(card))
        shot("12b-approve")
        tap(hasTestTag("approve_action_$reviewId:MAINTENANCE"))
        waitForMessageToLeave()

        // 6. Follow the task
        tap(hasTestTag("actions_tab_assigned"))
        shot("13-tasks")
        val taskId = tagOf("task_card_").removePrefix("task_card_")
        tap(hasTestTag("toggle_note_composer_$taskId"))
        show(hasTestTag("note_input_$taskId")).performTextReplacement("Έγινε έλεγχος, αναμένεται ανταλλακτικό.")
        shot("14-note")
        tap(hasTestTag("submit_note_$taskId"))
        tap(hasTestTag("start_task_$taskId"))
        waitForMessageToLeave()
        shot("15-in-progress")

        // 7. Alerts, patterns and reports
        tap(hasTestTag("nav_dashboard"))
        tap(hasTestTag("dashboard_alerts_banner"))
        shot("16-alerts")
        closeSheet()
        tap(hasTestTag("nav_patterns"))
        shot("17-patterns")
        tap(hasTestTag("nav_reports"))
        shot("18-reports")
        // Creating the PDF itself needs a real device: Robolectric has no PdfDocument.
        show(hasTestTag("generate_report_preview_button")).assertIsEnabled()
        shot("19-create-report")
    }

    private fun closeSheet() {
        waitForMessageToLeave() // it can be dismissed too, and it is not what we want to close
        val sheet = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss))
        sheet[0].performSemanticsAction(SemanticsActions.Dismiss)
        rule.waitUntil(5_000) { sheet.fetchSemanticsNodes().isEmpty() }
        settle()
    }

    private fun tagOf(prefix: String): String {
        show(tagStarts(prefix))
        return rule.onAllNodes(tagStarts(prefix)).fetchSemanticsNodes().first()
            .config[SemanticsProperties.TestTag]
    }

    /** The action's title is the first long text of its card that is not the quote. */
    private fun titleIn(card: String): String =
        rule.onAllNodes(hasAnyAncestor(hasTestTag(card)), useUnmergedTree = true).fetchSemanticsNodes()
            .mapNotNull { it.config.getOrNull(SemanticsProperties.Text)?.joinToString("") }
            .first { it.length > 24 && '•' !in it && '«' !in it }

    private companion object {
        const val REVIEW = "Υπήρχε διαρροή νερού στο μπάνιο."
    }
}
