package com.example.domain

import android.content.Context
import com.example.model.KnnNeighbourSummary
import com.example.model.ManagerDecision
import com.example.model.ManagerGoal
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt

data class KnnActionVariant(
    val pattern: String,
    val regex: Regex,
    val title: String
)

data class KnnActionSpec(
    val id: String,
    val title: String,
    val department: String,
    val minutes: Int,
    val cost: Int,
    val categories: List<String>,
    val variants: List<KnnActionVariant> = emptyList()
)

data class KnnPropertySpec(
    val id: String,
    val name: String,
    val priceTier: Int,
    val areaType: String
)

data class KnnActionScore(
    val id: String,
    val order: Int,
    val probability: Double,
    val votes: Int,
    val approvals: Int
)

data class KnnCategoryMemory(
    val actions: List<String>,
    val base: DoubleArray,
    val cases: Array<IntArray>
)

data class KnnResult(
    val neighbours: List<KnnNeighbourSummary>,
    val actions: List<KnnActionScore>
)

/**
 * Pure-Kotlin port of `ml/knn.py` and the embedded Web k-NN recommender.
 *
 * All distances are computed in integer sixtieths (`unit = 60`, `fullDistance = 480`)
 * so Python, JavaScript and Kotlin agree on exact neighbours, weights and tie-breaks
 * across the 50 golden cases (`ml/model/golden_cases.json`).
 */
class KnnRecommender private constructor(
    val version: Int,
    val k: Int,
    val unit: Int,
    val features: List<String>,
    val scales: IntArray,
    val areas: List<String>,
    val goals: List<String>,
    val defaults: Map<String, String>,
    val properties: Map<String, KnnPropertySpec>,
    val actionsById: Map<String, KnnActionSpec>,
    val memory: Map<String, KnnCategoryMemory>,
    val trainedOn: Int
) {
    val numericFeatures: Int = scales.size
    val fullDistance: Int = unit * features.size

    fun actionById(id: String): KnnActionSpec? = actionsById[id]

    fun hasCategory(category: String): Boolean = category in memory

    fun actionTitle(action: KnnActionSpec, quote: String): String {
        val normalized = HostPulseEngine.norm(quote)
        return action.variants.firstOrNull { it.regex.containsMatchIn(normalized) }?.title
            ?: action.title
    }

    /**
     * Converts an Android review (1.0..10.0 rating scale) into the 8 integer features
     * expected by `knn_model.json`:
     * [severity, stars, recurrence_30d, days_since, price_tier, area_type, guest_present, manager_goal]
     */
    fun caseProfile(
        propertyId: String,
        severity: Int,
        ratingOutOf10: Double,
        recurrence30d: Int,
        daysSince: Int,
        guestPresent: Boolean,
        managerGoal: ManagerGoal
    ): IntArray {
        val prop = properties[propertyId] ?: properties.values.firstOrNull()
        val priceTier = prop?.priceTier ?: 2
        val areaIdx = prop?.let { areas.indexOf(it.areaType) }?.takeIf { it >= 0 } ?: 0
        val goalIdx = goals.indexOf(managerGoal.raw).takeIf { it >= 0 } ?: goals.indexOf("lasting").coerceAtLeast(0)
        val stars = ((if (ratingOutOf10.isFinite()) ratingOutOf10 else 6.0) / 2.0)
            .roundToInt()
            .coerceIn(1, 5)
        return intArrayOf(
            severity.coerceIn(2, 3),
            stars,
            recurrence30d.coerceIn(1, 5),
            daysSince.coerceIn(0, 60),
            priceTier.coerceIn(1, 3),
            areaIdx,
            if (guestPresent) 1 else 0,
            goalIdx
        )
    }

    fun profileDistance(a: IntArray, b: IntArray): Int {
        var total = 0
        val len = minOf(a.size, b.size, features.size)
        for (i in 0 until len) {
            total += if (i < numericFeatures) {
                abs(a[i] - b[i]) * scales[i]
            } else {
                if (a[i] == b[i]) 0 else unit
            }
        }
        return total
    }

    fun recommend(
        category: String,
        profile: IntArray,
        decisions: List<ManagerDecision> = emptyList()
    ): KnnResult {
        val catMemory = memory[category]
            ?: return KnnResult(emptyList(), emptyList())
        val size = features.size
        val actionCount = catMemory.actions.size

        class CandidateCase(
            val index: Int,
            val own: Boolean,
            val profile: IntArray,
            val votes: IntArray,
            val weight: Int
        )

        val candidates = ArrayList<CandidateCase>(decisions.size + catMemory.cases.size)
        var idx = 0

        // Manager's own decisions join first so they win ties on equal distance.
        for (d in decisions) {
            if (d.category != category) continue
            val pArr = IntArray(size) { i -> d.profile.getOrElse(i) { 0 } }
            val vArr = IntArray(actionCount) { j -> d.votes[catMemory.actions[j]] ?: -1 }
            val w = fullDistance - profileDistance(pArr, profile)
            candidates.add(CandidateCase(idx++, own = true, profile = pArr, votes = vArr, weight = w))
        }

        for (row in catMemory.cases) {
            val pArr = IntArray(size) { i -> row.getOrElse(i) { 0 } }
            val vArr = IntArray(actionCount) { j -> row.getOrElse(size + j) { -1 } }
            val w = fullDistance - profileDistance(pArr, profile)
            candidates.add(CandidateCase(idx++, own = false, profile = pArr, votes = vArr, weight = w))
        }

        candidates.sortWith(compareByDescending<CandidateCase> { it.weight }.thenBy { it.index })
        val topK = candidates.take(k)

        val scores = ArrayList<KnnActionScore>(actionCount)
        for (order in 0 until actionCount) {
            var totalWeight = 0
            var yesWeight = 0
            var votes = 0
            var approvals = 0
            for (n in topK) {
                val vote = n.votes[order]
                if (vote < 0) continue
                totalWeight += n.weight
                votes++
                if (vote == 1) {
                    yesWeight += n.weight
                    approvals++
                }
            }
            val probability = if (totalWeight > 0) {
                yesWeight.toDouble() / totalWeight.toDouble()
            } else {
                catMemory.base.getOrElse(order) { 0.0 }
            }
            scores.add(
                KnnActionScore(
                    id = catMemory.actions[order],
                    order = order,
                    probability = probability,
                    votes = if (totalWeight > 0) votes else 0,
                    approvals = if (totalWeight > 0) approvals else 0
                )
            )
        }

        scores.sortWith(
            compareBy<KnnActionScore> { if (it.votes == 0) 1 else 0 }
                .thenByDescending { it.probability }
                .thenByDescending { it.votes }
                .thenBy { it.order }
        )

        val neighbourSummaries = topK.map { n ->
            KnnNeighbourSummary(
                index = n.index,
                weight = n.weight,
                own = n.own,
                profile = n.profile.toList(),
                votes = n.votes.toList()
            )
        }
        return KnnResult(neighbours = neighbourSummaries, actions = scores)
    }

    fun actionOrderInCategory(category: String, actionId: String): Int =
        memory[category]?.actions?.indexOf(actionId) ?: -1

    companion object {
        const val DEFAULT_ASSET_NAME = "knn_model.json"
        const val MAX_DECISIONS = 500

        @Volatile
        private var cachedInstance: KnnRecommender? = null

        fun fromAssets(
            context: Context,
            assetName: String = DEFAULT_ASSET_NAME
        ): KnnRecommender? {
            cachedInstance?.let { return it }
            return synchronized(this) {
                cachedInstance ?: runCatching {
                    context.applicationContext.assets.open(assetName)
                        .bufferedReader(Charsets.UTF_8)
                        .use { it.readText() }
                        .let { fromJson(it) }
                }.getOrNull()?.also { cachedInstance = it }
            }
        }

        fun fromJson(jsonText: String): KnnRecommender {
            val root = JSONObject(jsonText)
            val version = root.optInt("version", 1)
            val k = root.getInt("k")
            val unit = root.getInt("unit")

            val features = root.getJSONArray("features").toStringList()
            val scalesArr = root.getJSONArray("scales")
            val scales = IntArray(scalesArr.length()) { i -> scalesArr.getInt(i) }
            val areas = root.getJSONArray("areas").toStringList()
            val goals = root.getJSONArray("goals").toStringList()

            val defaultsObj = root.getJSONObject("defaults")
            val defaults = buildMap {
                val keys = defaultsObj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    put(key, defaultsObj.getString(key))
                }
            }

            val propsObj = root.getJSONObject("properties")
            val properties = buildMap {
                val keys = propsObj.keys()
                while (keys.hasNext()) {
                    val id = keys.next()
                    val obj = propsObj.getJSONObject(id)
                    put(
                        id,
                        KnnPropertySpec(
                            id = id,
                            name = obj.optString("name", id),
                            priceTier = obj.optInt("price_tier", 2),
                            areaType = obj.optString("area_type", areas.firstOrNull() ?: "city")
                        )
                    )
                }
            }

            val actionsArr = root.getJSONArray("actions")
            val actionsById = buildMap {
                for (i in 0 until actionsArr.length()) {
                    val obj = actionsArr.getJSONObject(i)
                    val variantsArr = obj.optJSONArray("variants")
                    val variants = buildList {
                        if (variantsArr != null) {
                            for (j in 0 until variantsArr.length()) {
                                val v = variantsArr.getJSONObject(j)
                                val pattern = v.getString("pattern")
                                add(
                                    KnnActionVariant(
                                        pattern = pattern,
                                        regex = Regex(pattern),
                                        title = v.getString("title")
                                    )
                                )
                            }
                        }
                    }
                    val spec = KnnActionSpec(
                        id = obj.getString("id"),
                        title = obj.getString("title"),
                        department = obj.getString("department"),
                        minutes = obj.getInt("minutes"),
                        cost = obj.getInt("cost"),
                        categories = obj.getJSONArray("categories").toStringList(),
                        variants = variants
                    )
                    put(spec.id, spec)
                }
            }

            val memObj = root.getJSONObject("memory")
            val memory = buildMap {
                val keys = memObj.keys()
                while (keys.hasNext()) {
                    val cat = keys.next()
                    val cObj = memObj.getJSONObject(cat)
                    val actList = cObj.getJSONArray("actions").toStringList()
                    val baseArr = cObj.getJSONArray("base")
                    val base = DoubleArray(baseArr.length()) { i -> baseArr.getDouble(i) }
                    val casesArr = cObj.getJSONArray("cases")
                    val cases = Array(casesArr.length()) { i ->
                        val row = casesArr.getJSONArray(i)
                        IntArray(row.length()) { j -> row.getInt(j) }
                    }
                    put(cat, KnnCategoryMemory(actions = actList, base = base, cases = cases))
                }
            }

            return KnnRecommender(
                version = version,
                k = k,
                unit = unit,
                features = features,
                scales = scales,
                areas = areas,
                goals = goals,
                defaults = defaults,
                properties = properties,
                actionsById = actionsById,
                memory = memory,
                trainedOn = root.optInt("trainedOn", 0)
            )
        }

        private fun JSONArray.toStringList(): List<String> =
            List(length()) { i -> getString(i) }
    }
}
