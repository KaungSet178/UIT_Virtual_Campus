package com.kaung.uit_virtual_campus.dto;

/**
 * A fellow student as other students see them: who they are and which class they're in.
 * Leaves out the phone number and account id that the admin list shows.
 */
public record StudentDirectoryResponse(
        String email,
        String fullName,
        String profileImage,
        String studentNumber,
        Short year,
        AcademicGroupResponse academicGroup
) {
}
