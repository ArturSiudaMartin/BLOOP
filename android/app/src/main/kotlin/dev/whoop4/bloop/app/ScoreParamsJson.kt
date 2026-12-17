package dev.whoop4.bloop.app

import dev.whoop4.bloop.analytics.ScoreModel
import dev.whoop4.bloop.analytics.WhoopFit
import org.json.JSONArray
import org.json.JSONObject

/** Saves the user's own fitted [ScoreModel.Params] (from a WHOOP export) and the fit report, as JSON in Settings. */
object ScoreParamsJson {
    private fun JSONArray.doubles() = (0 until length()).map { getDouble(it) }
    private fun List<Double>.json() = JSONArray(this)

    fun encode(p: ScoreModel.Params): String = JSONObject().apply {
        put("zoneWeights", p.zoneWeights.json()); put("activityA", p.activityA)
        put("dayA", p.dayA); put("dayK", p.dayK); put("dayPerCal", p.dayPerCal)
        put("debtSlope", p.debtSlope); put("debtIntercept", p.debtIntercept); put("debtCapMin", p.debtCapMin)
        put("needBase", p.needBase); put("needDebt", p.needDebt); put("needPrevStrain", p.needPrevStrain); put("needPrevNapMin", p.needPrevNapMin)
        put("consIntercept", p.consIntercept); put("consSlope", p.consSlope)
        put("spIntercept", p.spIntercept); put("spRatio", p.spRatio); put("spRatioAboveKnot", p.spRatioAboveKnot); put("spKnot", p.spKnot)
        put("spEfficiency", p.spEfficiency); put("spConsistency", p.spConsistency)
        put("recHalfLifeDays", p.recHalfLifeDays); put("recMean", p.recMean.json()); put("recSd", p.recSd.json())
        put("recCoef", p.recCoef.json()); put("recIntercept", p.recIntercept); put("recMinBaseline", p.recMinBaseline)
    }.toString()

    /** Missing or unreadable fields keep the standard value. */
    fun decode(s: String?): ScoreModel.Params {
        val d = ScoreModel.DEFAULT
        val o = s?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return d
        fun n(k: String, def: Double) = o.optDouble(k, def).takeIf { it.isFinite() } ?: def
        fun l(k: String, def: List<Double>) = o.optJSONArray(k)?.doubles()?.takeIf { it.size == def.size && it.all { v -> v.isFinite() } } ?: def
        return ScoreModel.Params(
            zoneWeights = l("zoneWeights", d.zoneWeights), activityA = n("activityA", d.activityA),
            dayA = n("dayA", d.dayA), dayK = n("dayK", d.dayK), dayPerCal = n("dayPerCal", d.dayPerCal),
            debtSlope = n("debtSlope", d.debtSlope), debtIntercept = n("debtIntercept", d.debtIntercept), debtCapMin = n("debtCapMin", d.debtCapMin),
            needBase = n("needBase", d.needBase), needDebt = n("needDebt", d.needDebt), needPrevStrain = n("needPrevStrain", d.needPrevStrain),
            needPrevNapMin = n("needPrevNapMin", d.needPrevNapMin),
            consIntercept = n("consIntercept", d.consIntercept), consSlope = n("consSlope", d.consSlope),
            spIntercept = n("spIntercept", d.spIntercept), spRatio = n("spRatio", d.spRatio), spRatioAboveKnot = n("spRatioAboveKnot", d.spRatioAboveKnot),
            spKnot = n("spKnot", d.spKnot), spEfficiency = n("spEfficiency", d.spEfficiency), spConsistency = n("spConsistency", d.spConsistency),
            recHalfLifeDays = n("recHalfLifeDays", d.recHalfLifeDays), recMean = l("recMean", d.recMean), recSd = l("recSd", d.recSd),
            recCoef = l("recCoef", d.recCoef), recIntercept = n("recIntercept", d.recIntercept),
            recMinBaseline = o.optInt("recMinBaseline", d.recMinBaseline),
        )
    }

    fun encodeReport(r: WhoopFit.Result, atMs: Long): String = JSONObject().apply {
        put("at", atMs); put("cycles", r.cycles)
        put("fits", JSONArray(r.fits.map { f ->
            JSONObject().put("name", f.name).put("rows", f.rows).put("before", f.errorBefore).put("after", f.errorAfter).put("used", f.used).put("unit", f.unit)
        }))
    }.toString()

    data class Report(val atMs: Long, val cycles: Int, val fits: List<WhoopFit.ModelFit>)

    fun decodeReport(s: String?): Report? = s?.let { runCatching {
        val o = JSONObject(it); val a = o.getJSONArray("fits")
        Report(o.getLong("at"), o.getInt("cycles"), (0 until a.length()).map { i -> a.getJSONObject(i).let { f ->
            WhoopFit.ModelFit(f.getString("name"), f.getInt("rows"), f.getDouble("before"), f.getDouble("after"), f.getBoolean("used"), f.getString("unit"))
        } })
    }.getOrNull() }
}
