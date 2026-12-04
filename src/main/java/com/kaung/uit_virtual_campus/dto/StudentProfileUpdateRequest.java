package com.kaung.uit_virtual_campus.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** A student's own edit of their profile. The university email is not part of it: it never changes. */
public record StudentProfileUpdateRequest(
        @NotBlank @Size(max = 255) String fullName,
        @NotBlank @Size(max = 50) String studentNumber,
        @NotNull Long academicGroupId,
        @Size(max = 50) String phone,
        @Size(max = 1000) @Pattern(regexp = "^https://\\S+$", message = "must be an https link") String profileImage
) {
}
