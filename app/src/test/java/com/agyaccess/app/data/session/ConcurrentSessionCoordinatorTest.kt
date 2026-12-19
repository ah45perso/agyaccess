package com.agyaccess.app.data.session

import com.agyaccess.app.data.remote.sse.AgySseClient
import com.agyaccess.app.domain.model.ChatMessage
import com.agyaccess.app.domain.model.ConnectionState
import com.agyaccess.app.domain.model.Session
import com.agyaccess.app.domain.model.SessionRuntimeState
import com.agyaccess.app.domain.model.SessionStatus
import com.agyaccess.app.domain.model.StreamEvent
import com.agyaccess.app.domain.model.TokenUsage
import com.agyaccess.app.domain.model.ToolCallStatus
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConcurrentSessionCoordinatorTest {

    private val sessionId = "5cfce9ab-186e-4112-a8d4-b3b24ea18277"

    @Test
    fun `streams init, tool call, repeated tokens, turn result and keeps persistent CONNECTED_IDLE on done`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val appScope = TestScope(dispatcher)
        val sseFlow = MutableSharedFlow<AgySseClient.SseSignal>(extraBufferCapacity = 32)
        val sseClient = mockk<AgySseClient>()

        every { sseClient.createReadinessSignal() } returns CompletableDeferred(Unit)
        every {
            sseClient.streamSession(
                sessionId = sessionId,
                initialLastEventId = any(),
                onStreamOpened = any()
            )
        } returns sseFlow

        val coordinator = ConcurrentSessionCoordinator(sseClient, appScope)
        val session = Session(
            sessionId = sessionId,
            title = "Nouvelle session",
            status = SessionStatus.IDLE,
            createdAtEpochMs = 1_000L,
            updatedAtEpochMs = 1_000L
        )
        coordinator.registerNewSession(session)
        coordinator.appendOptimisticPrompt(sessionId, "Exécute echo hi", "auto", null)
        coordinator.ensureStreamStarted(sessionId, waitForOpenMs = 0L)
        advanceUntilIdle()

        sseFlow.emit(AgySseClient.SseSignal.Connected(isReconnect = false))
        sseFlow.emit(
            AgySseClient.SseSignal.Event(
                StreamEvent.Init(
                    eventId = "1",
                    model = "Gemini Hydrogen (Low)",
                    cwd = "/home/ah",
                    conversationId = "conv-123"
                )
            )
        )
        sseFlow.emit(
            AgySseClient.SseSignal.Event(
                StreamEvent.ToolCall(
                    eventId = "2",
                    callId = "turn-1-step-2",
                    toolName = "run_command",
                    summary = "$ echo hi",
                    argumentsPreview = """{"CommandLine":"echo hi"}""",
                    toolStatus = ToolCallStatus.RUNNING
                )
            )
        )
        sseFlow.emit(
            AgySseClient.SseSignal.Event(
                StreamEvent.ToolCall(
                    eventId = "3",
                    callId = "turn-1-step-2",
                    toolName = "run_command",
                    summary = "$ echo hi",
                    outputPreview = "hi\n",
                    durationSeconds = 0.25,
                    toolStatus = ToolCallStatus.SUCCESS
                )
            )
        )
        // Teste l'absence de perte sur tokens identiques consécutifs ("a" puis "a")
        sseFlow.emit(AgySseClient.SseSignal.Event(StreamEvent.Token("4", "a", "turn-1-step-3")))
        sseFlow.emit(AgySseClient.SseSignal.Event(StreamEvent.Token("5", "a", "turn-1-step-3")))
        sseFlow.emit(AgySseClient.SseSignal.Event(StreamEvent.Token("6", "h!", "turn-1-step-3")))
        sseFlow.emit(
            AgySseClient.SseSignal.Event(
                StreamEvent.TurnResult(
                    eventId = "7",
                    status = "SUCCESS",
                    responseText = "aah!",
                    durationSeconds = 2.4,
                    usage = TokenUsage(inputTokens = 100, outputTokens = 20, totalTokens = 120),
                    numTurns = 1
                )
            )
        )
        sseFlow.emit(
            AgySseClient.SseSignal.Event(
                StreamEvent.Done(
                    eventId = "8",
                    finishReason = "completed",
                    status = "completed",
                    activeModel = "Gemini Hydrogen (Low)"
                )
            )
        )
        advanceUntilIdle()

        val finalState = coordinator.sessionsRuntime.value[sessionId]!!
        assertEquals(SessionStatus.COMPLETED, finalState.session.status)
        assertEquals(ConnectionState.CONNECTED_IDLE, finalState.connectionState)
        assertFalse(finalState.isRunning)
        assertEquals("Gemini Hydrogen (Low)", finalState.session.activeModel)
        assertEquals("/home/ah", finalState.session.cwd)
        assertEquals(3, finalState.messages.size) // User, ToolCall, Assistant

        val toolMsg = finalState.messages[1] as ChatMessage.ToolCall
        assertEquals(ToolCallStatus.SUCCESS, toolMsg.status)
        assertEquals("hi\n", toolMsg.outputPreview)
        assertEquals(0.25, toolMsg.durationSeconds!!, 0.001)

        val assistantMsg = finalState.messages[2] as ChatMessage.Assistant
        assertEquals("aah!", assistantMsg.content)
        assertFalse(assistantMsg.isStreaming)
        assertEquals(2.4, assistantMsg.durationSeconds!!, 0.001)
        assertEquals(120, assistantMsg.usage?.totalTokens)

        coordinator.stopLocalStream(sessionId, markCancelled = false)
    }

    @Test
    fun `hydrateSessionDetail restores persisted messages cleanly`() {
        val sseClient = mockk<AgySseClient>(relaxed = true)
        val appScope = TestScope()
        val coordinator = ConcurrentSessionCoordinator(sseClient, appScope)

        val remote = SessionRuntimeState(
            session = Session(
                sessionId = sessionId,
                title = "Audit serveur",
                status = SessionStatus.COMPLETED,
                createdAtEpochMs = 1_000L,
                updatedAtEpochMs = 2_000L,
                activeModel = "Gemini Neon (High)",
                lastEventId = 14
            ),
            messages = listOf(
                ChatMessage.User(id = "u1", content = "Check status"),
                ChatMessage.Assistant(id = "a1", content = "Tout est OK")
            ),
            isHydrated = true
        )

        coordinator.hydrateSessionDetail(remote)

        val stored = coordinator.sessionsRuntime.value[sessionId]!!
        assertTrue(stored.isHydrated)
        assertEquals(2, stored.messages.size)
        assertEquals("Tout est OK", (stored.messages[1] as ChatMessage.Assistant).content)
    }
}
