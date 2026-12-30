package com.spybot.core.service

import com.spybot.core.config.SpybotProperties
import com.spybot.core.model.OpenSessionView
import com.spybot.core.model.QueuedClientMessageView
import com.spybot.core.model.TeamSpeakChannelSnapshot
import com.spybot.core.model.TeamSpeakClientSnapshot
import com.spybot.core.model.TeamSpeakIdentity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.argThat
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class RecorderDomainServiceTest {
    @Test
    fun `syncChannels resolves the real TeamSpeak display order before upserting`() {
        // Raw channel_order values are previous-sibling pointers (0 = first), not a flat rank -
        // channel 2's raw order (1) happens to sort before channel 20's raw order (0) even
        // though channel 20 is the actual first child. syncChannels must translate that into the
        // real walked order (20 before 2) before it ever reaches the query layer.
        val recorderQueries: RecorderQueries = mock()
        val queuedMessageQueries: QueuedMessageQueries = mock()
        val mergedUserQueries: MergedUserQueries = mock()
        val root = TeamSpeakChannelSnapshot(id = 2, name = "Root", order = 1, parentId = 0)
        val child = TeamSpeakChannelSnapshot(id = 20, name = "Child", order = 0, parentId = 0)

        val service =
            RecorderDomainService(
                mergedUserQueries,
                queuedMessageQueries,
                recorderQueries,
                SpybotProperties(publicBaseUrl = "https://spybot.local"),
            )
        service.syncChannels(listOf(root, child))

        verify(recorderQueries).upsertChannels(
            argThat { channels -> channels.map { it.id } == listOf(20, 2) && channels.map { it.order } == listOf(0, 1) },
        )
    }

    @Test
    fun `handleInitialClients creates login link and flushes queued messages`() {
        val recorderQueries: RecorderQueries = mock()
        val queuedMessageQueries: QueuedMessageQueries = mock()
        val mergedUserQueries: MergedUserQueries = mock()
        val gateway: RecorderMessageGateway = mock()
        val identity = TeamSpeakIdentity(5, 7, "Alice", "Alice")
        whenever(recorderQueries.openSessions()).thenReturn(emptyList())
        whenever(recorderQueries.findIdentityByUniqueIdentifier("uid-1")).thenReturn(identity)
        whenever(recorderQueries.renameIdentity(identity, "Alice")).thenReturn(identity)
        whenever(queuedMessageQueries.queuedMessagesForMergedUser(7)).thenReturn(
            listOf(QueuedClientMessageView(11, 7, "Queued text", "AWARD_USER_OF_WEEK")),
        )

        val service =
            RecorderDomainService(
                mergedUserQueries,
                queuedMessageQueries,
                recorderQueries,
                SpybotProperties(publicBaseUrl = "https://spybot.local"),
            )

        service.handleInitialClients(
            listOf(TeamSpeakClientSnapshot(42, 3, 1, "Alice", "0", "uid-1")),
            gateway,
        )

        verify(recorderQueries).markClientSessionStarted(5, 3, 42, true)
        verify(mergedUserQueries).createLoginLink(eq(7L), any())
        verify(gateway).sendTextMessage(42, "Queued text")
        verify(queuedMessageQueries).deleteQueuedMessage(11)
    }

    @Test
    fun `handleInitialClients ignores bot users`() {
        val recorderQueries: RecorderQueries = mock()
        val queuedMessageQueries: QueuedMessageQueries = mock()
        val mergedUserQueries: MergedUserQueries = mock()
        val gateway: RecorderMessageGateway = mock()
        whenever(recorderQueries.openSessions()).thenReturn(emptyList())

        val service =
            RecorderDomainService(
                mergedUserQueries,
                queuedMessageQueries,
                recorderQueries,
                SpybotProperties(publicBaseUrl = "https://spybot.local"),
            )
        service.handleInitialClients(
            listOf(TeamSpeakClientSnapshot(42, 3, 1, "TS Bot", "1", "uid-bot")),
            gateway,
        )

        verify(recorderQueries, never()).createTeamSpeakIdentity(any(), any(), any())
    }

    @Test
    fun `handleInitialClients closes only the stale row, not a sibling row for the same user`() {
        // Regression test: a user can briefly have two open tsuseractivity rows for the same
        // tsUserId (e.g. a reconnect's ClientEnter is processed before the old connection's
        // ClientLeave). Closing "the stale session" must not also close a sibling row that still
        // matches a currently connected client, or that live session is silently dropped from the
        // live view with nothing left to recreate it.
        val recorderQueries: RecorderQueries = mock()
        val queuedMessageQueries: QueuedMessageQueries = mock()
        val mergedUserQueries: MergedUserQueries = mock()
        val gateway: RecorderMessageGateway = mock()
        val staleSession = OpenSessionView(id = 100, tsUserId = 5, clientId = 42, channelId = 3, tsUserName = "Alice")
        val liveSession = OpenSessionView(id = 101, tsUserId = 5, clientId = 43, channelId = 3, tsUserName = "Alice")
        whenever(recorderQueries.openSessions()).thenReturn(listOf(staleSession, liveSession))

        val service =
            RecorderDomainService(
                mergedUserQueries,
                queuedMessageQueries,
                recorderQueries,
                SpybotProperties(publicBaseUrl = "https://spybot.local"),
            )

        service.handleInitialClients(
            listOf(TeamSpeakClientSnapshot(43, 3, 1, "Alice", "0", "uid-1")),
            gateway,
        )

        verify(recorderQueries).closeOpenSession(100, 5, -2)
        verify(recorderQueries, never()).closeOpenSession(eq(101), any(), any())
        verify(recorderQueries, never()).closeOpenSessionsForUser(any(), any())
    }

    @Test
    fun `one client that cannot be processed does not stop the others`() {
        val recorderQueries: RecorderQueries = mock()
        whenever(recorderQueries.openSessions()).thenReturn(emptyList())
        whenever(recorderQueries.findIdentityByUniqueIdentifier("bad")).thenThrow(IllegalStateException("boom"))
        whenever(recorderQueries.createTeamSpeakIdentity("Bob", 43, "good")).thenReturn(TeamSpeakIdentity(6, 8, "Bob", "Bob"))
        val service = RecorderDomainService(mock(), mock(), recorderQueries, SpybotProperties())
        val errors = mutableListOf<Exception>()

        service.handleInitialClients(
            listOf(
                TeamSpeakClientSnapshot(42, 3, 1, "Alice", "0", "bad"),
                TeamSpeakClientSnapshot(43, 3, 2, "Bob", "0", "good"),
            ),
            mock(),
            errors::add,
        )

        assertEquals("boom", errors.single().message)
        verify(recorderQueries).markClientSessionStarted(6, 3, 43, true)
    }
}
