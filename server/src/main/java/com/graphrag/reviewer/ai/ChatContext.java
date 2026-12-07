package com.graphrag.reviewer.ai;

import com.graphrag.reviewer.dto.ChatSource;
import java.util.List;

/** The retrieved-code block for one chat question and the numbered sources it contains. */
public record ChatContext(String text, List<ChatSource> sources) {

    public boolean isEmpty() {
        return sources.isEmpty();
    }
}
