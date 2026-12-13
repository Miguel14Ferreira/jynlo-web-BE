package com.example.desporto24.model.dto.social;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateSocialCommentRequest(
        @NotBlank
        @Size(max = 500)
        String content,
        /** Optional: the comment being answered. */
        Long parentId
) {
    public CreateSocialCommentRequest(String content) { this(content, null); }
}
