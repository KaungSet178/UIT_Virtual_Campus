package com.kaung.uit_virtual_campus.dto;

import java.util.UUID;

public record MessageContactResponse(
        UUID userId,
        String fullName,
        String profileImage,
        String studentNumber,
        AcademicGroupResponse academicGroup
) {
}
