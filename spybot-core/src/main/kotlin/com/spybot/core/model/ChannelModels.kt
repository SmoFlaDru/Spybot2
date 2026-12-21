package com.spybot.core.model

import java.time.OffsetDateTime

/** One channel in the ranking of all channels over the last year. */
data class ChannelRankEntry(
    val id: Int,
    val name: String,
    val rank: Int,
    val hours: Double,
    /** Share of all hours spent in channels over the last year, 0-100. */
    val sharePercent: Double,
    val inactive: Boolean,
)

data class ChannelTopUser(
    val userId: Long,
    val userName: String,
    val hours: Double,
    val visitDays: Int,
)

data class ChannelOccupant(
    val name: String,
    val mergedUserId: Long?,
)

/** Hours in one calendar month; [month] is the first day of the month as "yyyy-MM". */
data class ChannelMonthPoint(
    val month: String,
    val hours: Double,
)

/** Hours spent in the channel in one (weekday, hour of day) cell. [weekday] is 1 = Monday .. 7 = Sunday. */
data class ChannelHeatCell(
    val weekday: Int,
    val hour: Int,
    val hours: Double,
)

data class RelatedChannel(
    val id: Int,
    val name: String,
    val sharedUsers: Int,
)

data class ChannelPeak(
    val clients: Int,
    val at: OffsetDateTime,
)

data class ChannelDetailView(
    val id: Int,
    val name: String,
    val inactive: Boolean,
    /** Position among all channels by hours over the last year; null when nobody was in it. */
    val rank: Int?,
    val channelCount: Int,
    val hoursLastYear: Double,
    val hoursAllTime: Double,
    val sharePercent: Double,
    val uniqueUsersLastYear: Int,
    val firstActivity: OffsetDateTime?,
    val peak: ChannelPeak?,
    val occupants: List<ChannelOccupant>,
    val topUsers: List<ChannelTopUser>,
    val months: List<ChannelMonthPoint>,
    val heat: List<ChannelHeatCell>,
    val related: List<RelatedChannel>,
)
