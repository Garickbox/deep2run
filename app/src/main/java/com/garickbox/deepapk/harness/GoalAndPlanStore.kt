package com.garickbox.deepapk.harness

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class SessionGoal(
    val title: String,
    val status: String = "ACTIVE", // ACTIVE | PAUSED | COMPLETED
    val summary: String = "",
    val roundCount: Int = 0,
    val maxRounds: Int = 24
)

data class SessionPlan(
    val title: String,
    val body: String,
    val approved: Boolean = false
)

data class DeliverableItem(
    val path: String,
    val desc: String = "",
    val addedAt: Long = System.currentTimeMillis()
)

object GoalAndPlanStore {
    private val lock = Any()

    private fun file(ctx: Context) = File(ctx.filesDir, "harness_state.json")

    private fun readRoot(ctx: Context): JSONObject {
        val f = file(ctx)
        if (!f.exists()) return JSONObject()
        return runCatching { JSONObject(f.readText(Charsets.UTF_8)) }.getOrDefault(JSONObject())
    }

    private fun writeRoot(ctx: Context, root: JSONObject) {
        runCatching { file(ctx).writeText(root.toString(2), Charsets.UTF_8) }
    }

    fun getGoal(ctx: Context, sessionId: String): SessionGoal? = synchronized(lock) {
        val g = readRoot(ctx).optJSONObject("goals")?.optJSONObject(sessionId) ?: return@synchronized null
        SessionGoal(
            title = g.optString("title", ""),
            status = g.optString("status", "ACTIVE"),
            summary = g.optString("summary", ""),
            roundCount = g.optInt("roundCount", 0),
            maxRounds = g.optInt("maxRounds", 24)
        )
    }

    fun setGoal(ctx: Context, sessionId: String, goal: SessionGoal?) = synchronized(lock) {
        val root = readRoot(ctx)
        val goals = root.optJSONObject("goals") ?: JSONObject()
        if (goal == null) goals.remove(sessionId)
        else goals.put(
            sessionId,
            JSONObject()
                .put("title", goal.title)
                .put("status", goal.status)
                .put("summary", goal.summary)
                .put("roundCount", goal.roundCount)
                .put("maxRounds", goal.maxRounds)
        )
        root.put("goals", goals)
        writeRoot(ctx, root)
    }

    fun incrementGoalRound(ctx: Context, sessionId: String): SessionGoal? {
        val cur = getGoal(ctx, sessionId) ?: return null
        if (cur.status != "ACTIVE") return cur
        val next = cur.copy(roundCount = cur.roundCount + 1)
        setGoal(ctx, sessionId, next)
        return next
    }

    fun getPlan(ctx: Context, sessionId: String): SessionPlan? = synchronized(lock) {
        val p = readRoot(ctx).optJSONObject("plans")?.optJSONObject(sessionId) ?: return@synchronized null
        SessionPlan(
            title = p.optString("title", "План"),
            body = p.optString("body", ""),
            approved = p.optBoolean("approved", false)
        )
    }

    fun setPlan(ctx: Context, sessionId: String, plan: SessionPlan?) = synchronized(lock) {
        val root = readRoot(ctx)
        val plans = root.optJSONObject("plans") ?: JSONObject()
        if (plan == null) plans.remove(sessionId)
        else plans.put(
            sessionId,
            JSONObject().put("title", plan.title).put("body", plan.body).put("approved", plan.approved)
        )
        root.put("plans", plans)
        writeRoot(ctx, root)
    }

    fun getDeliverables(ctx: Context, sessionId: String): List<DeliverableItem> = synchronized(lock) {
        val arr = readRoot(ctx).optJSONObject("deliverables")?.optJSONArray(sessionId) ?: return@synchronized emptyList()
        (0 until arr.length()).mapNotNull { idx ->
            val o = arr.optJSONObject(idx) ?: return@mapNotNull null
            DeliverableItem(o.optString("path"), o.optString("desc"), o.optLong("addedAt"))
        }
    }

    fun addDeliverable(ctx: Context, sessionId: String, item: DeliverableItem) = synchronized(lock) {
        val root = readRoot(ctx)
        val delivs = root.optJSONObject("deliverables") ?: JSONObject()
        val arr = delivs.optJSONArray(sessionId) ?: JSONArray()
        val filtered = JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("path") != item.path) filtered.put(o)
        }
        filtered.put(JSONObject().put("path", item.path).put("desc", item.desc).put("addedAt", item.addedAt))
        delivs.put(sessionId, filtered)
        root.put("deliverables", delivs)
        writeRoot(ctx, root)
    }
}
