package com.kaung.uit_virtual_campus.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record SubjectCreateRequest(
        @NotBlank(message = "Subject code is required")
        @Size(max = 50, message = "Subject code must be at most 50 characters")
        String subjectCode,
        @NotBlank(message = "Subject name is required")
        @Size(max = 255, message = "Subject name must be at most 255 characters")
        String subjectName,
        String description
) {
}
