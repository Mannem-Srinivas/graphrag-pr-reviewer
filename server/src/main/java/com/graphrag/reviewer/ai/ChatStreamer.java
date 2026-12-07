package com.graphrag.reviewer.ai;

import java.util.List;
import org.springframework.ai.chat.messages.Message;
import reactor.core.publisher.Flux;

/** Streams the text of a chat completion for a system + history + user message list. */
@FunctionalInterface
public interface ChatStreamer {

    Flux<String> stream(List<Message> messages);
}
