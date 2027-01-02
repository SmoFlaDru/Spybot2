package com.spybot.core.model

/** Online hours (AFK channels excluded) of sessions that started in one calendar month. */
data class MonthHours(
    val year: Int,
    val month: Int,
    val hours: Double,
    val activeUsers: Int,
)

/** Average monthly hours of one meteorological season; winter 2024 is Dec 2024 + Jan/Feb 2025. */
data class SeasonYear(
    val year: Int,
    val winterAvg: Double?,
    val summerAvg: Double?,
)

data class SeasonalView(
    /** All complete months since 2016, oldest first; the running month is left out. */
    val months: List<MonthHours>,
    val years: List<Int>,
    val seasons: List<SeasonYear>,
    /** The running year's months against the average of the earlier years with data for that month. */
    val currentYear: Int,
    val currentYearVsPast: List<MonthComparison>,
)

data class MonthComparison(
    val month: Int,
    val current: Double?,
    val pastAverage: Double?,
    val pastYears: Int,
)
