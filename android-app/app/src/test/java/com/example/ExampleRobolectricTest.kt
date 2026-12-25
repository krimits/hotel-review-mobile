package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.OperationalSnapshot
import com.example.data.OperationalStateStore
import com.example.domain.HostPulseEngine
import com.example.domain.KnnRecommender
import com.example.export.ExcelReportGenerator
import com.example.export.PdfReportGenerator
import com.example.export.ReportMetadata
import com.example.model.ActionCategory
import com.example.model.ActionTaskStatus
import com.example.model.AlertRulesConfig
import com.example.model.CriticalAlertKind
import com.example.model.HotelAnalyticsSnapshot
import com.example.model.HotelDepartment
import com.example.model.HotelProperty
import com.example.model.HotelReview
import com.example.model.ManagerGoal
import com.example.model.PlanLimits
import com.example.model.PriorityWeights
import com.example.model.ReportFilterConfig
import com.example.model.ReportPeriod
import com.example.model.ReviewSource
import com.example.model.ReviewTriageCategory
import com.example.model.SeedReviewsProvider
import com.example.model.SentimentType
import com.example.viewmodel.HotelPulseViewModel
import com.example.viewmodel.ReviewListFilterState
import com.example.viewmodel.ReviewsUiState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `app name matches Hotel Pulse`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("Hotel Pulse", appName)
    }

    @Test
    fun `four category triage distinguishes pending resolved hypothetical and positive with hidden issue`() {
        // 1. Real pending issue -> generates pending issue
        val pending = HostPulseEngine.analyzeReviewText(
            "Το κλιματιστικό δεν λειτουργεί όλο το βράδυ και υπήρχε μούχλα στο μπάνιο."
        )
        assertEquals(ReviewTriageCategory.REAL_PENDING, pending.triageCategory)
        assertTrue("Expected pending issues for broken AC + mold", pending.pendingIssues.size >= 2)

        // 2. Already resolved incident -> ZERO pending issues
        val resolved = HostPulseEngine.analyzeReviewText(
            "Ο κλιματισμός ήταν χαλασμένος, αλλά διορθώθηκε την ίδια μέρα από το προσωπικό."
        )
        assertEquals(ReviewTriageCategory.REAL_RESOLVED, resolved.triageCategory)
        assertTrue("Resolved incident must not produce pending actions", resolved.pendingIssues.isEmpty())

        // 3. Hypothetical wish -> ZERO pending issues
        val hypothetical = HostPulseEngine.analyzeReviewText(
            "Πεντακάθαρο δωμάτιο και ευγενικό προσωπικό. Θα προτιμούσα μεγαλύτερο ψυγείο στο δωμάτιο."
        )
        assertEquals(ReviewTriageCategory.HYPOTHETICAL, hypothetical.triageCategory)
        assertTrue("Hypothetical wish must not produce pending actions", hypothetical.pendingIssues.isEmpty())

        // 4. Overall positive review containing a real pending Wi-Fi problem -> still generates pending action!
        val positiveWithHiddenIssue = HostPulseEngine.analyzeReviewText(
            "Amazing sunset views, spotless room and super friendly staff, however the Wi-Fi was not working in our room."
        )
        assertEquals(ReviewTriageCategory.REAL_PENDING, positiveWithHiddenIssue.triageCategory)
        assertEquals(1, positiveWithHiddenIssue.pendingIssues.size)

        // 5. Greek prefix false-positive guard («ακριβώς» != «ακριβό», «πάλι» != «παλιό», «κρυμμένος» != «κρύο», «αργότερα» != «αργό»)
        val greekFalsePositiveGuard = HostPulseEngine.analyzeReviewText(
            "Όπως ακριβώς στις φωτογραφίες! Υπέροχο δωμάτιο, κρυμμένος παράδεισος, θα έρθουμε πάλι αργότερα!"
        )
        assertEquals(ReviewTriageCategory.POSITIVE_COMMENT, greekFalsePositiveGuard.triageCategory)
        assertTrue(
            "Greek praise words («ακριβώς», «πάλι», «κρυμμένος», «αργότερα») must not trigger pending issues",
            greekFalsePositiveGuard.pendingIssues.isEmpty()
        )
    }

    @Test
    fun `action recommender greedy daily plan human confirmation gate and workflow transitions`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = OperationalStateStore(context, "test_actions_${System.nanoTime()}")
        store.clear()

        val vm = HotelPulseViewModel(
            repository = null,
            aiService = null,
            operationalStore = store,
            currentUserId = "demo",
            isDemoMode = true
        )

        // Verify seeded Demo tasks match their actual review properties & quotes
        val seededTasks = vm.operationalState.value.assignedTasks
        val taskDemo3 = seededTasks.first { it.reviewId == "demo_3" }
        val taskDemo6 = seededTasks.first { it.reviewId == "demo_6" }
        assertEquals("p1", taskDemo3.propertyId)
        assertEquals(HotelProperty.displayName("p1"), taskDemo3.propertyName)
        assertEquals("p2", taskDemo6.propertyId)
        assertEquals(HotelProperty.displayName("p2"), taskDemo6.propertyName)

        // Verify OperationalStateStore persistence round-trip
        val reloaded = store.load()
        assertEquals(vm.operationalState.value.assignedTasks.size, reloaded.assignedTasks.size)
        assertEquals("p1", reloaded.reviewPropertyMap["demo_3"])
        assertEquals("p2", reloaded.reviewPropertyMap["demo_6"])
        assertTrue("Expected seeded inter-department note on demo_3 task", taskDemo3.notes.isNotEmpty())

        // Verify adding an inter-department note persists across store reload
        val beforeNotes = taskDemo3.notes.size
        assertTrue(
            vm.addTaskNote(
                taskId = taskDemo3.id,
                fromDepartment = "Συντήρηση",
                toDepartment = "Υποδοχή",
                text = "Ολοκληρώθηκε η τοποθέτηση ανταλλακτικού, αναμένεται τελικός έλεγχος."
            )
        )
        val reloadedAfterNote = store.load()
        val updatedTaskDemo3 = reloadedAfterNote.assignedTasks.first { it.id == taskDemo3.id }
        assertEquals(beforeNotes + 1, updatedTaskDemo3.notes.size)
        assertEquals("Συντήρηση", updatedTaskDemo3.notes.last().fromDepartment)
        assertEquals("Υποδοχή", updatedTaskDemo3.notes.last().toDepartment)

        // Verify critical alerts (overdue tasks + low ratings + threshold adjustment + dismiss/restore)
        val alertNow = System.currentTimeMillis()
        val alerts48 = HostPulseEngine.buildOperationalAlerts(
            reviews = vm.operationalState.value.demoReviews.orEmpty(),
            assignedTasks = vm.operationalState.value.assignedTasks,
            reviewPropertyMap = vm.operationalState.value.reviewPropertyMap,
            selectedPropertyId = HotelProperty.ALL_ID,
            rules = AlertRulesConfig(lowRatingThreshold = 4.5, overdueHours = 48),
            dismissedAlertIds = emptySet(),
            nowMillis = alertNow
        )
        assertTrue(alerts48.any { it.kind == CriticalAlertKind.OVERDUE_TASK })
        assertTrue(alerts48.any { it.kind == CriticalAlertKind.LOW_RATING })

        val firstAlertId = alerts48.first().id
        vm.dismissAlert(firstAlertId)
        assertTrue(firstAlertId in store.load().dismissedAlertIds)
        vm.restoreDismissedAlerts()
        assertTrue(store.load().dismissedAlertIds.isEmpty())

        val nowMillis = System.currentTimeMillis()
        val bundles = SeedReviewsProvider.buildMultiPropertySeedBundles("demo", nowMillis)
        val reviews = bundles.map { it.review }
        val propMap = bundles.associate { it.review.id to it.propertyId }

        assertEquals(10, HotelProperty.CATALOG.size)
        assertTrue("Expected at least 20 multi-property demo reviews", reviews.size >= 20)

        val recs = HostPulseEngine.buildRecommendations(
            reviews = reviews,
            reviewPropertyMap = propMap,
            selectedPropertyId = HotelProperty.ALL_ID,
            assignedTasks = emptyList(),
            checkedReviewIds = emptySet(),
            weights = PriorityWeights(severityWeight = 4, recurrenceWeight = 3),
            limits = PlanLimits(maxMinutes = 90, maxBudgetEuros = 80),
            nowMillis = nowMillis
        )
        assertTrue("Expected prioritized recommendations from pending issues", recs.isNotEmpty())

        // Greedy daily plan fits <= 3 items within time & budget
        val plan = HostPulseEngine.buildDailyPlan(
            candidates = recs,
            limits = PlanLimits(maxMinutes = 90, maxBudgetEuros = 80),
            maxItems = 3
        )
        assertTrue(plan.selected.size in 1..3)
        assertTrue(plan.totalMinutes <= 90)
        assertTrue(plan.totalBudgetEuros <= 80)

        // Human confirmation gate strictly blocks unconfirmed approval
        val target = recs.first { it.reviewId !in vm.operationalState.value.checkedReviewIds }
        assertFalse(
            "Unconfirmed review action must NOT be approved before confirmation",
            vm.approveAndAssignAction(target)
        )

        // Confirm analysis -> Approve & Assign -> Start -> Complete
        vm.confirmReviewAnalysis(target.reviewId)
        assertTrue(vm.approveAndAssignAction(target))

        val assigned = vm.operationalState.value.assignedTasks.first { it.key == target.key }
        assertEquals(ActionTaskStatus.OPEN, assigned.status)

        vm.startTask(assigned.id)
        assertEquals(
            ActionTaskStatus.IN_PROGRESS,
            vm.operationalState.value.assignedTasks.first { it.id == assigned.id }.status
        )

        vm.completeTask(assigned.id)
        assertEquals(
            ActionTaskStatus.DONE,
            vm.operationalState.value.assignedTasks.first { it.id == assigned.id }.status
        )
    }

    @Test
    fun `repeating patterns and enriched pdf plus multi-sheet xlsx report verify Greek content`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val nowMillis = 1795000000000L
        val bundles = SeedReviewsProvider.buildMultiPropertySeedBundles(
            userId = "test_mgr_1",
            nowMillis = nowMillis
        )
        val sampleReviews = bundles.map { it.review }
        val propMap = bundles.associate { it.review.id to it.propertyId }
        val snapshot = HotelAnalyticsSnapshot.fromReviews(sampleReviews)

        val patterns = HostPulseEngine.buildTopicPatterns(
            reviews = sampleReviews,
            reviewPropertyMap = propMap,
            selectedPropertyId = HotelProperty.ALL_ID,
            windowDays = 30,
            sourceFilter = null,
            nowMillis = nowMillis
        )
        assertTrue("Expected repeating negative patterns over 30d window", patterns.isNotEmpty())

        val bookingPatterns = HostPulseEngine.buildTopicPatterns(
            reviews = sampleReviews,
            reviewPropertyMap = propMap,
            selectedPropertyId = HotelProperty.ALL_ID,
            windowDays = 30,
            sourceFilter = ReviewSource.BOOKING,
            nowMillis = nowMillis
        )
        assertTrue("Expected Booking.com filtered patterns", bookingPatterns.isNotEmpty())

        val recs = HostPulseEngine.buildRecommendations(
            reviews = sampleReviews,
            reviewPropertyMap = propMap,
            selectedPropertyId = HotelProperty.ALL_ID,
            assignedTasks = emptyList(),
            checkedReviewIds = setOf("demo_3"),
            weights = PriorityWeights(),
            limits = PlanLimits(),
            nowMillis = nowMillis
        )
        assertTrue(recs.isNotEmpty())

        val metadata = ReportMetadata(
            hotelName = "HostPulse Portfolio",
            hotelLocation = "Ελλάδα · 10 Καταλύματα",
            periodLabel = "Τελευταίες 30 ημέρες",
            executiveSummary = "Επαναλαμβανόμενα ζητήματα Wi-Fi και κλιματισμού σε πολλαπλά καταλύματα."
        )

        // Verify multi-page PDF Canvas rendering (Page 1 KPIs + Charts, Page 2 Patterns & Actions, Page 3+ Reviews)
        val pageBitmaps = PdfReportGenerator.renderPreviewBitmapsOnly(
            context = context,
            metadata = metadata,
            snapshot = snapshot,
            reviews = sampleReviews,
            patterns = patterns,
            recommendations = recs,
            reviewPropertyMap = propMap,
            scale = 1
        )
        assertTrue("Expected at least 3 rendered report pages (KPIs + Patterns/Actions + Reviews)", pageBitmaps.size >= 3)
        assertEquals(PdfReportGenerator.PAGE_WIDTH, pageBitmaps.first().width)
        assertEquals(PdfReportGenerator.PAGE_HEIGHT, pageBitmaps.first().height)

        // Verify 3-sheet OOXML .xlsx generation with «Μοτίβα & Ενέργειες» sheet
        val tempDir = File(context.cacheDir, "test_reports").apply { mkdirs() }
        val xlsxFile = File(tempDir, "test_report_v2.xlsx")
        val excelPreview = ExcelReportGenerator.generateExcelWorkbook(
            outputFile = xlsxFile,
            metadata = metadata,
            snapshot = snapshot,
            reviews = sampleReviews,
            patterns = patterns,
            recommendations = recs,
            reviewPropertyMap = propMap,
            checkedReviewIds = setOf("demo_3")
        )
        assertTrue("XLSX workbook should exist and be non-empty", xlsxFile.exists() && xlsxFile.length() > 1500)
        assertEquals(3, excelPreview.sheets.size)

        ZipFile(xlsxFile).use { zip ->
            val workbookEntry = zip.getEntry("xl/workbook.xml")
            assertTrue(workbookEntry != null)
            val workbookXml = zip.getInputStream(workbookEntry!!).bufferedReader(Charsets.UTF_8).readText()
            assertTrue(workbookXml.contains("Συνοπτικά KPIs"))
            assertTrue(workbookXml.contains("Μοτίβα &amp; Ενέργειες"))
            assertTrue(workbookXml.contains("Αναλυτικές Κριτικές"))
        }

        // Verify report filtering by date range, sentiment, and department
        val filteredNegCleanliness = HotelPulseViewModel.filterReviewsForReport(
            reviews = sampleReviews,
            config = ReportFilterConfig(
                period = ReportPeriod.LAST_7_DAYS,
                selectedSentiments = setOf(SentimentType.NEGATIVE),
                selectedDepartments = setOf(HotelDepartment.CLEANLINESS)
            ),
            nowMillis = nowMillis
        )
        assertTrue("Expected negative cleanliness reviews within 7 days", filteredNegCleanliness.isNotEmpty())
        assertTrue(filteredNegCleanliness.all { it.sentimentEnum == SentimentType.NEGATIVE })
        assertTrue(filteredNegCleanliness.all { HotelDepartment.CLEANLINESS in it.departmentEnums })
    }

    @Test
    fun `location search Mykonos accent insensitive and source department search work in filteredReviewsForList`() {
        val bundles = SeedReviewsProvider.buildMultiPropertySeedBundles("demo", 1795000000000L)
        val reviews = bundles.map { it.review }
        val propMap = bundles.associate { it.review.id to it.propertyId }
        val ops = OperationalSnapshot(reviewPropertyMap = propMap)
        val expectedP1Ids = reviews.filter { propMap[it.id] == "p1" }.map { it.id }
        assertTrue("Seed must contain Mykonos (p1) reviews", expectedP1Ids.isNotEmpty())

        fun search(query: String) = HotelPulseViewModel.filterReviewsForList(
            scoped = reviews,
            filter = ReviewListFilterState(searchQuery = query),
            ops = ops
        )

        // Accented «Μύκονος» matches every p1 review (Aegean Blue Suites · Μύκονος)
        val mykonosAccented = search("Μύκονος")
        assertTrue(mykonosAccented.map { it.id }.containsAll(expectedP1Ids))
        // Display name stays name-only; location lives in searchKeywords
        assertEquals("Aegean Blue Suites", HotelProperty.displayName("p1"))
        assertTrue(HotelProperty.searchKeywords("p1").contains("Μύκονος"))

        // Unaccented lowercase «μυκονος» returns exactly the same results
        val mykonosUnaccented = search("μυκονος")
        assertEquals(mykonosAccented.map { it.id }, mykonosUnaccented.map { it.id })

        // Source label search «TripAdvisor»
        val tripAdvisorMatches = search("TripAdvisor")
        assertTrue(tripAdvisorMatches.isNotEmpty())
        assertTrue(
            tripAdvisorMatches.any { it.sourceEnum == ReviewSource.TRIPADVISOR }
        )

        // Nonsense query yields nothing
        assertTrue(search("zzqqxx-δεν-υπάρχει").isEmpty())
    }

    @Test
    fun `same category issue upgrades to severity 3 when later clause has urgent mold signal`() {
        val review6Analysis = HostPulseEngine.analyzeReviewText(
            "Απαράδεκτη καθαριότητα. Βρώμικες πετσέτες και μούχλα στο μπάνιο. Το προσωπικό δεν απαντούσε στα τηλεφωνήματα."
        )
        val cleanIssue = review6Analysis.pendingIssues.first { it.category == ActionCategory.CLEAN }
        assertEquals(
            "Later urgent mold clause must upgrade CLEAN pending issue to severity 3",
            3,
            cleanIssue.severity
        )
        assertTrue(HostPulseEngine.accentInsensitiveContains(cleanIssue.quote, "μούχλα"))
    }

    @Test
    fun `dismissing low rating alert allows urgent unassigned alert to surface and category toggles work`() {
        val nowMillis = 1795000000000L
        val bundles = SeedReviewsProvider.buildMultiPropertySeedBundles("demo", nowMillis)
        val reviews = bundles.map { it.review }
        val propMap = bundles.associate { it.review.id to it.propertyId }

        // Initially demo_3 (rating 4.2, unassigned broken AC) produces LOW_RATING and suppresses duplicate URGENT_UNASSIGNED
        val initialAlerts = HostPulseEngine.buildOperationalAlerts(
            reviews = reviews,
            assignedTasks = emptyList(),
            reviewPropertyMap = propMap,
            selectedPropertyId = HotelProperty.ALL_ID,
            rules = AlertRulesConfig(lowRatingThreshold = 4.5, overdueHours = 48),
            dismissedAlertIds = emptySet(),
            nowMillis = nowMillis
        )
        assertTrue(initialAlerts.any { it.id == "low_rating:demo_3" })
        assertFalse(initialAlerts.any { it.id == "urgent:demo_3" })

        // Dismissing low_rating:demo_3 must NOT suppress urgent:demo_3 when AC task is still unassigned!
        val afterDismissLow = HostPulseEngine.buildOperationalAlerts(
            reviews = reviews,
            assignedTasks = emptyList(),
            reviewPropertyMap = propMap,
            selectedPropertyId = HotelProperty.ALL_ID,
            rules = AlertRulesConfig(lowRatingThreshold = 4.5, overdueHours = 48),
            dismissedAlertIds = setOf("low_rating:demo_3"),
            nowMillis = nowMillis
        )
        assertFalse(afterDismissLow.any { it.id == "low_rating:demo_3" })
        assertTrue(afterDismissLow.any { it.id == "urgent:demo_3" && it.kind == CriticalAlertKind.URGENT_UNASSIGNED })

        // Disabling LOW_RATING & OVERDUE categories leaves ONLY URGENT_UNASSIGNED alerts
        val urgentOnlyAlerts = HostPulseEngine.buildOperationalAlerts(
            reviews = reviews,
            assignedTasks = emptyList(),
            reviewPropertyMap = propMap,
            selectedPropertyId = HotelProperty.ALL_ID,
            rules = AlertRulesConfig(
                enableOverdue = false,
                enableLowRating = false,
                enableUrgent = true
            ),
            dismissedAlertIds = emptySet(),
            nowMillis = nowMillis
        )
        assertTrue(urgentOnlyAlerts.isNotEmpty())
        assertTrue(urgentOnlyAlerts.all { it.kind == CriticalAlertKind.URGENT_UNASSIGNED })

        // Disabling all 3 categories produces zero alerts
        val noAlerts = HostPulseEngine.buildOperationalAlerts(
            reviews = reviews,
            assignedTasks = emptyList(),
            reviewPropertyMap = propMap,
            selectedPropertyId = HotelProperty.ALL_ID,
            rules = AlertRulesConfig(
                enableOverdue = false,
                enableLowRating = false,
                enableUrgent = false
            ),
            dismissedAlertIds = emptySet(),
            nowMillis = nowMillis
        )
        assertTrue(noAlerts.isEmpty())
    }

    @Test
    fun `demo saveHotelSettings persists across OperationalStateStore reload and ViewModel restart`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val scopeKey = "test_demo_profile_${System.nanoTime()}"
        val store1 = OperationalStateStore(context, scopeKey)
        store1.clear()

        val vm1 = HotelPulseViewModel(
            repository = null,
            aiService = null,
            operationalStore = store1,
            currentUserId = "demo",
            isDemoMode = true
        )
        vm1.saveHotelSettings("Aegean Hospitality Group", "Κυκλάδες · Μύκονος & Σαντορίνη")

        val reloadedSnapshot = store1.load()
        assertEquals("Aegean Hospitality Group", reloadedSnapshot.demoHotelName)
        assertEquals("Κυκλάδες · Μύκονος & Σαντορίνη", reloadedSnapshot.demoHotelLocation)

        val store2 = OperationalStateStore(context, scopeKey)
        val vm2 = HotelPulseViewModel(
            repository = null,
            aiService = null,
            operationalStore = store2,
            currentUserId = "demo",
            isDemoMode = true
        )
        val restoredState = vm2.uiState.value as ReviewsUiState.Success
        assertEquals("Aegean Hospitality Group", restoredState.profile.hotelName)
        assertEquals("Κυκλάδες · Μύκονος & Σαντορίνη", restoredState.profile.hotelLocation)
    }

    @Test
    fun `excel export sanitizes broken UTF-16 surrogates and formula injection while analytics percentages sum to 100`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        // Verify 21 positive + 19 negative = 40 reviews rounds to 100% (never 101%)
        val trickyReviews = (1..21).map { i ->
            HotelReview(id = "p_$i", sentiment = SentimentType.POSITIVE.name, rating = 9.0)
        } + (1..19).map { i ->
            HotelReview(id = "n_$i", sentiment = SentimentType.NEGATIVE.name, rating = 3.0)
        }
        val trickySnapshot = HotelAnalyticsSnapshot.fromReviews(trickyReviews)
        assertEquals(
            100,
            trickySnapshot.positivePercent + trickySnapshot.neutralPercent + trickySnapshot.negativePercent
        )

        // Broken lone high surrogate (\uD83D), valid emoji (\uD83D\uDE00), invalid control char (\u0007), and leading =CMD|...
        val adversarialReview = HotelReview(
            id = "adv_1",
            userId = "demo",
            guestName = "+GuestWithFormula",
            source = ReviewSource.BOOKING.name,
            rating = 3.5,
            stayDateMillis = 1795000000000L,
            reviewText = "=CMD|' /C calc'!A0 broken surrogate \uD83D valid emoji 😀 bell \u0007 end",
            sentiment = SentimentType.NEGATIVE.name,
            summaryLine = "-SummaryFormula",
            suggestedReply = "@ReplyFormula",
            resolved = false
        )
        val snapshot = HotelAnalyticsSnapshot.fromReviews(listOf(adversarialReview))
        val outFile = File(context.cacheDir, "adversarial_test_${System.nanoTime()}.xlsx")
        ExcelReportGenerator.generateExcelWorkbook(
            outputFile = outFile,
            metadata = ReportMetadata(
                hotelName = "Test Hotel",
                hotelLocation = "=LocFormula",
                periodLabel = "Όλες οι περίοδοι",
                executiveSummary = "+ExecFormula"
            ),
            snapshot = snapshot,
            reviews = listOf(adversarialReview),
            reviewPropertyMap = mapOf("adv_1" to "p1")
        )

        val dbFactory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
        }
        ZipFile(outFile).use { zip ->
            val entries = zip.entries().toList().filter { it.name.endsWith(".xml") || it.name.endsWith(".rels") }
            assertTrue(entries.isNotEmpty())
            entries.forEach { entry ->
                zip.getInputStream(entry).use { stream ->
                    // Strict W3C XML 1.0 parse must succeed with zero exceptions on all sheets
                    dbFactory.newDocumentBuilder().parse(stream)
                }
            }
            val sheet3Xml = zip.getInputStream(zip.getEntry("xl/worksheets/sheet3.xml")!!)
                .bufferedReader(Charsets.UTF_8)
                .readText()
            assertTrue("Lone surrogate should be replaced with U+FFFD", sheet3Xml.contains("\uFFFD"))
            assertTrue("Valid supplementary emoji must be preserved", sheet3Xml.contains("😀"))
            assertTrue("Formula injection must be prefixed with apostrophe", sheet3Xml.contains("&apos;=CMD|"))
            assertTrue("Guest formula must be prefixed with apostrophe", sheet3Xml.contains("&apos;+GuestWithFormula"))
        }
    }

    @Test
    fun `welcome onboarding guide flag starts false, persists once seen, and survives resetDemoData`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val scopeKey = "test_welcome_${System.nanoTime()}"
        val store1 = OperationalStateStore(context, scopeKey)
        store1.clear()

        val vm1 = HotelPulseViewModel(
            repository = null,
            aiService = null,
            operationalStore = store1,
            currentUserId = "demo",
            isDemoMode = true
        )
        assertFalse("Fresh user should see the welcome tutorial", vm1.hasSeenWelcomeGuide.value)

        vm1.markWelcomeGuideSeen()
        assertTrue(vm1.hasSeenWelcomeGuide.value)
        assertTrue(store1.hasSeenWelcomeGuide())

        val store2 = OperationalStateStore(context, scopeKey)
        val vm2 = HotelPulseViewModel(
            repository = null,
            aiService = null,
            operationalStore = store2,
            currentUserId = "demo",
            isDemoMode = true
        )
        assertTrue("Returning user must not see welcome tutorial again", vm2.hasSeenWelcomeGuide.value)

        vm2.resetDemoData()
        assertTrue("Resetting demo data must preserve welcome guide seen status", vm2.hasSeenWelcomeGuide.value)
        assertTrue(store2.hasSeenWelcomeGuide())
    }

    private fun resolveRepoFile(relativePath: String): File {
        val candidates = listOf(
            File(relativePath),
            File("../../$relativePath"),
            File("../$relativePath")
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Could not locate $relativePath from cwd=${File(".").absolutePath}")
    }

    @Test
    fun `knn model matches Python and Web on all 50 golden cases`() {
        val modelText = resolveRepoFile("android-app/app/src/main/assets/knn_model.json").readText(Charsets.UTF_8)
        val trainedText = resolveRepoFile("ml/model/knn_model.json").readText(Charsets.UTF_8)
        assertEquals("Android asset must match trained ml/model/knn_model.json", trainedText.trim(), modelText.trim())

        val model = KnnRecommender.fromJson(modelText)
        val golden = JSONArray(resolveRepoFile("ml/model/golden_cases.json").readText(Charsets.UTF_8))
        assertEquals(50, golden.length())

        for (i in 0 until golden.length()) {
            val g = golden.getJSONObject(i)
            val category = g.getString("category")
            val profArr = g.getJSONArray("profile")
            val profile = IntArray(profArr.length()) { j -> profArr.getInt(j) }
            val result = model.recommend(category, profile)

            val expectedNeighbours = g.getJSONArray("neighbours")
            assertEquals("Neighbour count mismatch on case $i", expectedNeighbours.length(), result.neighbours.size)
            for (j in 0 until expectedNeighbours.length()) {
                val exp = expectedNeighbours.getJSONArray(j)
                assertEquals("Neighbour index mismatch at case $i/$j", exp.getInt(0), result.neighbours[j].index)
                assertEquals("Neighbour weight mismatch at case $i/$j", exp.getInt(1), result.neighbours[j].weight)
            }

            val expectedTop5 = g.getJSONArray("top5")
            val actualTop5 = result.actions.take(5)
            assertEquals(5, actualTop5.size)
            for (j in 0 until expectedTop5.length()) {
                val exp = expectedTop5.getJSONArray(j)
                assertEquals("Top5 action mismatch at case $i/$j", exp.getString(0), actualTop5[j].id)
                assertTrue(
                    "Top5 probability mismatch at case $i/$j",
                    abs(exp.getDouble(1) - actualTop5[j].probability) < 1e-9
                )
                assertEquals("Top5 votes mismatch at case $i/$j", exp.getInt(2), actualTop5[j].votes)
            }
        }
    }

    @Test
    fun `web and Android share all analysis cases`() {
        val cases = JSONArray(resolveRepoFile("tests/analysis_cases.json").readText(Charsets.UTF_8))
        assertTrue("Shared cases must not be empty", cases.length() > 0)
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val text = c.getString("text")
            val analysis = HostPulseEngine.analyzeReviewText(text)
            val expPending = c.getJSONArray("pending")
            assertEquals("Pending count mismatch for: $text", expPending.length(), analysis.pendingIssues.size)
            for (j in 0 until expPending.length()) {
                val item = expPending.getJSONArray(j)
                assertEquals("Category mismatch for: $text", item.getString(0), analysis.pendingIssues[j].category.name.lowercase())
                assertEquals("Severity mismatch for: $text", item.getInt(1), analysis.pendingIssues[j].severity)
            }
            if (c.has("triage")) {
                assertEquals("Triage mismatch for: $text", c.getString("triage"), analysis.triageCategory.name.lowercase())
            }
        }
    }

    @Test
    fun `knn recommender responds to guestPresent managerGoal reject restore and persists`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val scopeKey = "test_knn_vm_${System.nanoTime()}"
        val store = OperationalStateStore(context, scopeKey)
        store.clear()
        val modelText = resolveRepoFile("android-app/app/src/main/assets/knn_model.json").readText(Charsets.UTF_8)
        val model = KnnRecommender.fromJson(modelText)

        val vm = HotelPulseViewModel(
            repository = null,
            aiService = null,
            operationalStore = store,
            currentUserId = "demo",
            isDemoMode = true,
            knnModel = model
        )
        val nowMillis = System.currentTimeMillis()
        val reviews = vm.operationalState.value.demoReviews.orEmpty()
        val propMap = vm.operationalState.value.reviewPropertyMap
        val targetReview = reviews.first { HostPulseEngine.analyzeReviewText(it.reviewText).pendingIssues.isNotEmpty() }

        fun recsForTarget() = HostPulseEngine.buildRecommendations(
            reviews = reviews,
            reviewPropertyMap = propMap,
            selectedPropertyId = HotelProperty.ALL_ID,
            assignedTasks = emptyList(),
            checkedReviewIds = emptySet(),
            weights = PriorityWeights(),
            limits = PlanLimits(),
            nowMillis = nowMillis,
            knnModel = model,
            guestPresentMap = vm.operationalState.value.guestPresentMap,
            managerGoal = vm.operationalState.value.managerGoal,
            decisions = vm.operationalState.value.decisions
        ).first { it.reviewId == targetReview.id }

        val initial = recsForTarget()
        assertEquals(5, initial.options.size)
        val initialTopId = initial.actionId

        assertTrue(vm.rejectAction(initial, initialTopId))
        val afterReject = recsForTarget()
        assertEquals(initial.options[1].actionId, afterReject.actionId)
        assertTrue(initialTopId in afterReject.rejectedActionIds)

        // The explanation reads each neighbour's vote through ActionOption.order.
        initial.options.forEach { opt ->
            val votes = initial.neighbours.map { it.votes[opt.order] }
            assertEquals(opt.votes, votes.count { it >= 0 })
            assertEquals(opt.approvals, votes.count { it == 1 })
        }

        assertTrue(vm.restoreRejected(initial.key))
        assertEquals(initialTopId, recsForTarget().actionId)

        vm.setGuestPresent(targetReview.id, true)
        vm.setManagerGoal(ManagerGoal.FAST)
        assertTrue(vm.operationalState.value.guestPresentMap[targetReview.id] == true)
        assertEquals(ManagerGoal.FAST, vm.operationalState.value.managerGoal)
        val reloaded = store.load()
        assertEquals(ManagerGoal.FAST, reloaded.managerGoal)
        assertTrue(reloaded.guestPresentMap[targetReview.id] == true)
    }

    @Test
    fun `step 4 regression checks cover leaks contractions unresolved clean noun formal reply and report toggle`() {
        val leakEl = HostPulseEngine.analyzeReviewText("Υπήρχε διαρροή νερού στο μπάνιο.")
        assertEquals(ReviewTriageCategory.REAL_PENDING, leakEl.triageCategory)
        val leakEn = HostPulseEngine.analyzeReviewText("Water leak in the bathroom.")
        assertEquals(ReviewTriageCategory.REAL_PENDING, leakEn.triageCategory)

        val notRepaired = HostPulseEngine.analyzeReviewText("Ο κλιματισμός ήταν χαλασμένος, αλλά δεν αποκαταστάθηκε.")
        assertEquals(ReviewTriageCategory.REAL_PENDING, notRepaired.triageCategory)
        val unresolvedEn = HostPulseEngine.analyzeReviewText("The WiFi issue is unresolved.")
        assertEquals(ReviewTriageCategory.REAL_PENDING, unresolvedEn.triageCategory)

        val realMold = HostPulseEngine.analyzeReviewText("Θα ήθελα να επισημάνω ότι το μπάνιο είχε μούχλα.")
        assertEquals(ReviewTriageCategory.REAL_PENDING, realMold.triageCategory)
        assertEquals(3, realMold.pendingIssues.first().severity)

        val cleanNoun = HostPulseEngine.analyzeReviewText("Απαράδεκτη καθαριότητα.")
        assertEquals(
            com.example.model.AspectSentimentKind.NEGATIVE,
            cleanNoun.aspects.first { it.category == ActionCategory.CLEAN }.sentiment
        )

        val context = ApplicationProvider.getApplicationContext<Context>()
        val scopeKey = "test_step4_${System.nanoTime()}"
        val store = OperationalStateStore(context, scopeKey)
        store.clear()
        val vm = HotelPulseViewModel(
            repository = null,
            aiService = null,
            operationalStore = store,
            currentUserId = "demo",
            isDemoMode = true
        )
        val sampleReview = vm.operationalState.value.demoReviews!!.first()
        vm.regenerateReplyForReview(sampleReview, formalTone = true)
        val formalReply = vm.operationalState.value.demoReviews!!.first { it.id == sampleReview.id }.suggestedReply
        assertFalse("Formal reply must not duplicate greeting: $formalReply", formalReply.contains("Αγαπητέ/ή"))

        // Report toggle includePatternsAndActions = false must suppress Page 2 / Sheet 2 even with assigned tasks
        val nowMillis = 1795000000000L
        val bundles = SeedReviewsProvider.buildMultiPropertySeedBundles("demo", nowMillis)
        val reviews = bundles.map { it.review }
        val propMap = bundles.associate { it.review.id to it.propertyId }
        val snap = HotelAnalyticsSnapshot.fromReviews(reviews)
        val meta = ReportMetadata("Test Hotel", "Αθήνα", "Όλες", nowMillis, "Summary")
        val tasks = vm.operationalState.value.assignedTasks
        val tempDir = File(context.cacheDir, "test_step4_reports").apply { mkdirs() }
        val xlsxNoPat = File(tempDir, "no_patterns.xlsx")
        val preview = ExcelReportGenerator.generateExcelWorkbook(
            outputFile = xlsxNoPat,
            metadata = meta,
            snapshot = snap,
            reviews = reviews,
            assignedTasks = tasks,
            includePatternsAndActions = false
        )
        assertEquals("Sheet 2 must be omitted when includePatternsAndActions=false", 2, preview.sheets.size)
        ZipFile(xlsxNoPat).use { zip ->
            val stylesXml = zip.getInputStream(zip.getEntry("xl/styles.xml")!!).bufferedReader(Charsets.UTF_8).readText()
            assertTrue("Percentage numFmtId 164 must be present", stylesXml.contains("numFmtId=\"164\""))
        }

        // Corrupt JSON warning flag
        val prefs = context.getSharedPreferences("hotel_pulse_ops_corrupt_test", Context.MODE_PRIVATE)
        prefs.edit().putString("ops_snapshot_v2", "{not-valid-json").commit()
        val corruptStore = OperationalStateStore(context, "corrupt_test")
        corruptStore.load()
        assertTrue("Corrupted snapshot must trigger warning flag", corruptStore.consumeCorruptDataWarning())
        assertFalse("Warning flag must clear after consumption", corruptStore.consumeCorruptDataWarning())
    }
}
