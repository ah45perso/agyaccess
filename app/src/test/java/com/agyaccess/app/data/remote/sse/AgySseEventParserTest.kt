package com.agyaccess.app.data.remote.sse

import com.agyaccess.app.domain.model.SessionStatus
import com.agyaccess.app.domain.model.StreamEvent
import com.agyaccess.app.domain.model.ToolCallStatus
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgySseEventParserTest {

    private val parser = AgySseEventParser(
        Json {
            ignoreUnknownKeys = true
            isLenient = false
        }
    )

    @Test
    fun `parses token event`() {
        val event = parser.parse("42", "token", """{"text":"Bonjour ","message_id":"m1"}""")
        assertTrue(event is StreamEvent.Token)
        val token = event as StreamEvent.Token
        assertEquals("42", token.eventId)
        assertEquals("Bonjour ", token.text)
        assertEquals("m1", token.messageId)
    }

    @Test
    fun `parses status_update event`() {
        val event = parser.parse("43", "status_update", """{"status":"running","detail":"Réflexion en cours"}""")
        assertTrue(event is StreamEvent.StatusUpdate)
        val status = event as StreamEvent.StatusUpdate
        assertEquals(SessionStatus.RUNNING, status.status)
        assertEquals("Réflexion en cours", status.detail)
    }

    @Test
    fun `parses tool_call event`() {
        val event = parser.parse(
            "44",
            "tool_call",
            """{"call_id":"tc-1","tool_name":"nas_disk_usage","summary":"Lecture espace disque","status":"success","duration_seconds":0.42}"""
        )
        assertTrue(event is StreamEvent.ToolCall)
        val tool = event as StreamEvent.ToolCall
        assertEquals("tc-1", tool.callId)
        assertEquals("nas_disk_usage", tool.toolName)
        assertEquals(ToolCallStatus.SUCCESS, tool.toolStatus)
        assertEquals(0.42, tool.durationSeconds!!, 0.001)
    }

    @Test
    fun `parses done and error events`() {
        val done = parser.parse("45", "done", """{"finish_reason":"stop"}""")
        assertTrue(done is StreamEvent.Done)
        assertEquals("stop", (done as StreamEvent.Done).finishReason)

        val err = parser.parse("46", "error", """{"code":"RATE_LIMIT","message":"Trop de requêtes","recoverable":true}""")
        assertTrue(err is StreamEvent.Error)
        assertEquals("RATE_LIMIT", (err as StreamEvent.Error).code)
    }

    @Test
    fun `parses real agy stream-json init event`() {
        val raw = """{"event":"init","conversation_id":"1c0e6a68-854f-494b-83e4-fa17dd1cbb1d","init":{"model":"Gemini Hydrogen (Low)","cwd":"/home/ah","permission_mode":"always-proceed"}}"""
        val event = parser.parse("0", null, raw)
        assertTrue(event is StreamEvent.Init)
        val init = event as StreamEvent.Init
        assertEquals("Gemini Hydrogen (Low)", init.model)
        assertEquals("/home/ah", init.cwd)
        assertEquals("1c0e6a68-854f-494b-83e4-fa17dd1cbb1d", init.conversationId)
    }

    @Test
    fun `ignores user_input step_update`() {
        val raw = """{"event":"step_update","step_update":{"step_index":0,"state":"DONE","step_type":"user_input"}}"""
        assertNull(parser.parse("1", null, raw))
    }

    @Test
    fun `parses agy bridge stream-json step_update agent_response`() {
        val raw = """{"event":"step_update","step_update":{"state":"ACTIVE","step_type":"agent_response","text_delta":"Bonjour depuis agy","message_id":"turn-1-step-3"}}"""
        val event = parser.parse("1", null, raw)
        assertTrue(event is StreamEvent.Token)
        val token = event as StreamEvent.Token
        assertEquals("Bonjour depuis agy", token.text)
        assertEquals("turn-1-step-3", token.messageId)
    }

    @Test
    fun `parses real agy stream-json step_update tool with parameters and output`() {
        val raw = """{"event":"step_update","step_update":{"step_index":2,"state":"DONE","step_type":"tool","tool_name":"run_command","duration_seconds":0.178,"tool_info":{"name":"run_command","parameters":{"CommandLine":"echo hello"},"output":"hello\n"}}}"""
        val event = parser.parse("2", null, raw)
        assertTrue(event is StreamEvent.ToolCall)
        val tool = event as StreamEvent.ToolCall
        assertEquals("step-2", tool.callId)
        assertEquals("run_command", tool.toolName)
        assertEquals("$ echo hello", tool.summary)
        assertEquals("hello\n", tool.outputPreview)
        assertEquals(ToolCallStatus.SUCCESS, tool.toolStatus)
        assertEquals(0.178, tool.durationSeconds!!, 0.001)
    }

    @Test
    fun `parses agy bridge stream-json done event`() {
        val raw = """{"event":"done","session_id":"5cfce9ab-186e-4112-a8d4-b3b24ea18277","status":"completed","returncode":0,"active_model":"Gemini Neon (High)"}"""
        val event = parser.parse("3", null, raw)
        assertTrue(event is StreamEvent.Done)
        val done = event as StreamEvent.Done
        assertEquals("completed", done.finishReason)
        assertEquals("Gemini Neon (High)", done.activeModel)
    }

    @Test
    fun `parses agy bridge stream-json result event with usage and duration`() {
        val raw = """{"event":"result","result":{"status":"SUCCESS","response":"Réponse finale complète","duration_seconds":6.53,"num_turns":1,"usage":{"input_tokens":18066,"output_tokens":153,"thinking_tokens":69,"cache_read_tokens":13512,"total_tokens":18219}}}"""
        val event = parser.parse("4", null, raw)
        assertTrue(event is StreamEvent.TurnResult)
        val res = event as StreamEvent.TurnResult
        assertEquals("SUCCESS", res.status)
        assertEquals("Réponse finale complète", res.responseText)
        assertEquals(6.53, res.durationSeconds!!, 0.001)
        assertEquals(18219, res.usage?.totalTokens)
        assertEquals(69, res.usage?.thinkingTokens)
    }

    @Test
    fun `parses agy bridge stream-json result ERROR event`() {
        val raw = """{"event":"result","result":{"status":"ERROR","response":"","error":"invalid model selection"}}"""
        val event = parser.parse("5", null, raw)
        assertTrue(event is StreamEvent.TurnResult)
        val res = event as StreamEvent.TurnResult
        assertEquals("ERROR", res.status)
        assertEquals("invalid model selection", res.error)
    }
}
