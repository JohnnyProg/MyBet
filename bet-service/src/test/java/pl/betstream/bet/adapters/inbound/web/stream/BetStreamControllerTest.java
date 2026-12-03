package pl.betstream.bet.adapters.inbound.web.stream;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@WebMvcTest(BetStreamController.class)
class BetStreamControllerTest {

    private static final UUID USER = UUID.fromString("2e4f6a8c-1b3d-4e5f-9a7b-8c6d4e2f0a1b");

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private SseBetStatusBroadcaster broadcaster;

    @Test
    void streamIsTextEventStreamForAllBets() throws Exception {
        SseEmitter emitter = new SseEmitter();
        when(broadcaster.subscribe(any())).thenReturn(emitter);

        MvcResult result = mvc.perform(get("/bets/stream").accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(request().asyncStarted())
                .andReturn();
        verify(broadcaster).subscribe(Optional.empty());

        emitter.send(SseEmitter.event().name("bet-status").id("1").data("{}"));
        emitter.complete();
        mvc.perform(asyncDispatch(result))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_EVENT_STREAM))
                .andExpect(content().string("event:bet-status\nid:1\ndata:{}\n\n"));
    }

    @Test
    void userIdNarrowsTheStream() throws Exception {
        SseEmitter emitter = new SseEmitter();
        when(broadcaster.subscribe(any())).thenReturn(emitter);

        MvcResult result = mvc.perform(get("/bets/stream").param("userId", USER.toString())
                        .accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(request().asyncStarted())
                .andReturn();
        verify(broadcaster).subscribe(Optional.of(USER));

        emitter.complete();
        mvc.perform(asyncDispatch(result))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_EVENT_STREAM));
    }

    @Test
    void malformedUserIdIs400ProblemDetail() throws Exception {
        mvc.perform(get("/bets/stream").param("userId", "alice").accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errors[0].field").value("userId"));
        verifyNoInteractions(broadcaster);
    }
}
