package com.kaung.uit_virtual_campus.service;

import com.kaung.uit_virtual_campus.dto.StudentOnboardingRequest;
import com.kaung.uit_virtual_campus.entity.AcademicGroup;
import com.kaung.uit_virtual_campus.entity.AcademicGroupType;
import com.kaung.uit_virtual_campus.entity.Role;
import com.kaung.uit_virtual_campus.entity.StudentProfile;
import com.kaung.uit_virtual_campus.entity.User;
import com.kaung.uit_virtual_campus.repository.AcademicGroupRepository;
import com.kaung.uit_virtual_campus.repository.RoleRepository;
import com.kaung.uit_virtual_campus.repository.StudentProfileRepository;
import com.kaung.uit_virtual_campus.repository.UserRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.LocalDateTime;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/** Saves through real JPA: the mocked service test can't catch mapping or save errors. */
@DataJpaTest
@Import(StudentOnboardingService.class)
class StudentOnboardingPersistenceTest {

    @Autowired
    private TestEntityManager entityManager;
    @Autowired
    private StudentOnboardingService service;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private StudentProfileRepository studentProfileRepository;
    @Autowired
    private RoleRepository roleRepository;
    @Autowired
    private AcademicGroupRepository academicGroupRepository;

    @MockitoBean
    private CurrentUserService currentUserService;
    @MockitoBean
    private CurrentUserProfileService currentUserProfileService;
    @MockitoBean
    private StudentElectiveService studentElectiveService;

    @Test
    @DisplayName("Onboarding saves a profile for a user row created by the sign-up trigger")
    void savesProfileForExistingUser() {
        UUID userId = UUID.randomUUID();
        roleRepository.save(new Role((short) 1, "STUDENT"));
        userRepository.save(new User(userId, "new@uit.example", "New Student", null,
                LocalDateTime.now(), LocalDateTime.now(), Set.of()));
        AcademicGroup group = academicGroupRepository.save(
                new AcademicGroup(null, (short) 2, AcademicGroupType.SECTION, "A", null, null));
        entityManager.flush();
        entityManager.clear();
        when(currentUserService.getCurrentUserId()).thenReturn(userId);

        service.completeStudentOnboarding(
                new StudentOnboardingRequest("New Student", "TNT-2026", group.getGroupId(), null));
        entityManager.flush();
        entityManager.clear();

        StudentProfile saved = studentProfileRepository.findWithUserByStudentId(userId).orElseThrow();
        assertThat(saved.getStudentNumber()).isEqualTo("TNT-2026");
        assertThat(saved.getAcademicGroup().getGroupId()).isEqualTo(group.getGroupId());
        assertThat(userRepository.findWithRolesByUserId(userId).orElseThrow().getRoles())
                .extracting(Role::getRoleName).containsExactly("STUDENT");
    }
}
