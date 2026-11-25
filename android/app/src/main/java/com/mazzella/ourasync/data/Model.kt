package com.mazzella.ourasync.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

// The Mac mini's `/api/summary` (open_health `build_summary`). Only the fields the app
// shows; everything is optional so a missing block never breaks decoding. Field meanings
// mirror apps/ios/OuraApp/Models.swift in open_health.

@Serializable
data class Summary(
    val digest: String? = null,
    val device: Device? = null,
    val nights: List<Night> = emptyList(),
    val vitals: Vitals = Vitals(),
    /** date → 96 × 15-min mean MET above rest */
    @SerialName("activity_profile") val activityProfile: Map<String, List<Double>> = emptyMap(),
    @SerialName("activity_daily") val activityDaily: Map<String, DailyStat> = emptyMap(),
    val fitness: Fitness? = null,
    @SerialName("sleep_debt") val sleepDebt: SleepDebt? = null,
    val symptoms: Symptoms? = null,
    val activity: List<Session> = emptyList(),
    val readiness: List<Readiness> = emptyList(),
    val error: String? = null,
)

@Serializable
data class Readiness(
    val date: String,
    val score: Double,
    val provisional: Boolean = true,
    @SerialName("nights_of_history") val nightsOfHistory: Int = 0,
    val contributors: List<ScoreComponent> = emptyList(),
)

@Serializable
data class Trend(
    val series: List<Double> = emptyList(),
    val latest: Double? = null,
    val baseline: Double? = null,
    @SerialName("delta_pct") val deltaPct: Double? = null,
)

@Serializable
data class LatestVital(val latest: Double? = null, val date: String? = null, val hm: String? = null)

@Serializable
data class Vitals(val hrv: Trend = Trend(), val rhr: Trend = Trend(), val hr: LatestVital? = null)

@Serializable
data class NightSeries(
    val hr: List<Double> = emptyList(),
    val hrv: List<Double> = emptyList(),
    val spo2: List<Double> = emptyList(),
    val temp: List<Double> = emptyList(),
    val motion: List<Double> = emptyList(),
)

@Serializable
data class Night(
    val date: String? = null,
    @SerialName("wake_ymd") val wakeYmd: String? = null,
    val start: String? = null,
    val end: String? = null,
    @SerialName("start_unix") val startUnix: Long? = null,
    @SerialName("end_unix") val endUnix: Long? = null,
    @SerialName("in_bed_h") val inBedH: Double? = null,
    @SerialName("hrv_ms") val hrvMs: Double? = null,
    val rhr: Double? = null,
    @SerialName("skin_temp") val skinTemp: Double? = null,
    @SerialName("spo2_mean") val spo2Mean: Double? = null,
    @SerialName("deep_pct") val deepPct: Double? = null,
    @SerialName("light_pct") val lightPct: Double? = null,
    @SerialName("rem_pct") val remPct: Double? = null,
    @SerialName("wake_pct") val wakePct: Double? = null,
    val efficiency: Double? = null,
    /** 30 s stage codes: 1 deep, 2 light, 3 REM, 4 awake */
    @SerialName("stages_full") val stagesFull: List<Int>? = null,
    val stages: List<Int>? = null,
    @SerialName("staging_source") val stagingSource: String? = null,
    @SerialName("breath_rate") val breathRate: Double? = null,
    @SerialName("sleep_score") val sleepScore: SleepScore? = null,
    val series: NightSeries? = null,
    val metrics: Map<String, JsonElement>? = null,
) {
    val hypnogram: List<Int> get() = stagesFull ?: stages ?: emptyList()
    val durationH: Double get() = if (startUnix != null && endUnix != null) (endUnix - startUnix) / 3600.0 else inBedH ?: 0.0
    /** The morning this night belongs to (a night that crosses midnight counts for the next day). */
    val day: String? get() = wakeYmd ?: date
}

@Serializable
data class SleepScore(val score: Double, val components: List<ScoreComponent> = emptyList())

@Serializable
data class ScoreComponent(val key: String, val score: Double, val weight: Double)

@Serializable
data class DailyStat(
    @SerialName("active_kcal") val activeKcal: Double? = null,
    @SerialName("total_kcal") val totalKcal: Double? = null,
    val steps: Double? = null,
    @SerialName("distance_m") val distanceM: Double? = null,
)

@Serializable
data class Fitness(val vo2max: Double? = null)

@Serializable
data class SleepDebtDay(
    val date: String,
    @SerialName("total_sleep_min") val totalSleepMin: Double? = null,
    @SerialName("sleep_need_min") val sleepNeedMin: Double = 480.0,
)

@Serializable
data class SleepDebt(
    @SerialName("debt_min") val debtMin: Double = 0.0,
    val valid: Boolean = false,
    @SerialName("need_h") val needH: Double = 8.0,
    val state: String = "none",
    val days: List<SleepDebtDay> = emptyList(),
)

@Serializable
data class Symptoms(
    val available: Boolean = false,
    val trafficLight: String = "",
    val status: String = "",
    val biomarkers: List<Biomarker> = emptyList(),
)

@Serializable
data class Biomarker(val type: String, val value: Double, val indicatesSymptoms: Boolean = false, val reason: String? = null)

@Serializable
data class Session(val start: String? = null, val end: String? = null, val label: String? = null)

@Serializable
data class Device(
    val serial: String? = null,
    val firmware: String? = null,
    @SerialName("battery_pct") val batteryPct: Int? = null,
    val synced: String? = null,
)

// `/api/hourly-hr`
@Serializable
data class HrBins(val bins: List<HrBin> = emptyList(), val latest: HrLatest? = null)

@Serializable
data class HrBin(
    val unix: Long,
    val ymd: String,
    val hour: Int,
    val minute: Int = 0,
    val low: Double,
    val high: Double,
    val median: Double,
    val count: Int = 0,
)

@Serializable
data class HrLatest(val bpm: Double, val unix: Long)
