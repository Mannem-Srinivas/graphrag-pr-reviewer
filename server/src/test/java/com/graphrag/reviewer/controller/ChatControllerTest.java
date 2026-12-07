package com.graphrag.reviewer.controller;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.graphrag.reviewer.dto.ChatEvents;
import com.graphrag.reviewer.exception.ResourceNotFoundException;
import com.graphrag.reviewer.service.ChatService;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import reactor.core.publisher.Flux;

@WebMvcTest(ChatController.class)
class ChatControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ChatService chatService;

    @Test
    void streamsServerSentEvents() throws Exception {
        UUID id = UUID.randomUUID();
        given(chatService.chat(any())).willReturn(Flux.just(
                ServerSentEvent.<Object>builder(new ChatEvents.Meta(id, List.of())).event("meta").build(),
                ServerSentEvent.<Object>builder(new ChatEvents.Token("line1\nline2")).event("token").build(),
                ServerSentEvent.<Object>builder(new ChatEvents.Done(id, "m", 5, List.of())).event("done").build()));

        MvcResult started = mockMvc.perform(post("/api/chat").contentType(MediaType.APPLICATION_JSON)
                        .accept(MediaType.TEXT_EVENT_STREAM)
                        .content("{\"repoId\":\"acme~shop\",\"message\":\"hi\"}"))
                .andExpect(request().asyncStarted())
                .andReturn();

        mockMvc.perform(asyncDispatch(started))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_EVENT_STREAM))
                .andExpect(content().string(containsString("event:meta")))
                .andExpect(content().string(containsString("data:{\"text\":\"line1\\nline2\"}")))
                .andExpect(content().string(containsString("event:done")));
    }

    @Test
    void validationAndLookupErrorsAreProblemDetails() throws Exception {
        mockMvc.perform(post("/api/chat").contentType(MediaType.APPLICATION_JSON)
                        .accept(MediaType.TEXT_EVENT_STREAM, MediaType.APPLICATION_PROBLEM_JSON)
                        .content("{\"repoId\":\"acme~shop\",\"message\":\"\"}"))
                .andExpect(status().isBadRequest());

        given(chatService.chat(any())).willThrow(new ResourceNotFoundException("Repository x is not registered"));
        mockMvc.perform(post("/api/chat").contentType(MediaType.APPLICATION_JSON)
                        .accept(MediaType.TEXT_EVENT_STREAM, MediaType.APPLICATION_PROBLEM_JSON)
                        .content("{\"repoId\":\"x\",\"message\":\"hi\"}"))
                .andExpect(status().isNotFound())
                .andExpect(content().string(containsString("not registered")));
    }
}
