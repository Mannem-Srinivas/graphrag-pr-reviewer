package com.graphrag.reviewer.ai;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.genai.types.Candidate;
import com.google.genai.types.Content;
import com.google.genai.types.GenerateContentResponse;
import com.google.genai.types.Part;
import java.util.List;
import org.junit.jupiter.api.Test;

class GeminiChatStreamerTest {

    @Test
    void streamsAnswerTextAndDropsThoughtsAndModelVersionlessChunks() {
        GenerateContentResponse chunk = GenerateContentResponse.builder()
                .candidates(List.of(Candidate.builder()
                        .content(Content.builder().role("model").parts(List.of(
                                Part.builder().text("let me think").thought(true).build(),
                                Part.fromText("Answer "),
                                Part.fromText("text"))))
                        .build()))
                .build();

        assertThat(chunk.modelVersion()).isEmpty();
        assertThat(GeminiChatStreamer.answerText(chunk)).isEqualTo("Answer text");
        assertThat(GeminiChatStreamer.answerText(GenerateContentResponse.builder().build())).isEmpty();
    }
}
