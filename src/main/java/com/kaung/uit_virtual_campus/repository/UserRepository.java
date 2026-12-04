package com.kaung.uit_virtual_campus.repository;

import com.kaung.uit_virtual_campus.entity.User;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface UserRepository extends JpaRepository<User, UUID> {

    Optional<User> findByEmail(String email);

    /** Locks the user's row so two reservation requests sent at once can't both slip under the daily limit. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT u FROM User u WHERE u.userId = :userId")
    Optional<User> findByIdForUpdate(@Param("userId") UUID userId);

    @EntityGraph(attributePaths = "roles")
    Optional<User> findWithRolesByUserId(UUID userId);

    @Query("""
            SELECT DISTINCT u.userId FROM User u
            JOIN u.roles r
            WHERE UPPER(r.roleName) = UPPER(:roleName)
            """)
    List<UUID> findUserIdsByRoleName(@Param("roleName") String roleName);

    /** Pass blank text, not null, to skip query or department: Postgres rejects LOWER() on an untyped null. */
    @Query("""
            SELECT DISTINCT u FROM User u
            JOIN FETCH u.roles roles
            LEFT JOIN FETCH u.studentProfile sp
            LEFT JOIN FETCH sp.academicGroup ag
            WHERE UPPER(roles.roleName) = 'STUDENT'
            AND (
                :query = ''
                OR LOWER(u.fullName) LIKE LOWER(CONCAT('%', :query, '%'))
                OR LOWER(u.email) LIKE LOWER(CONCAT('%', :query, '%'))
                OR LOWER(sp.studentNumber) LIKE LOWER(CONCAT('%', :query, '%'))
            )
            AND (:year IS NULL OR sp.year = :year)
            AND (:academicGroupId IS NULL OR ag.groupId = :academicGroupId)
            AND (:department = '' OR LOWER(sp.department) = LOWER(:department))
            ORDER BY u.fullName ASC, u.userId ASC
            """)
    List<User> findStudentsForList(
            @Param("query") String query,
            @Param("year") Short year,
            @Param("academicGroupId") Long academicGroupId,
            @Param("department") String department
    );

    /** Pass blank text, not null, to skip query: Postgres rejects LOWER() on an untyped null. */
    @Query("""
            SELECT u FROM User u
            JOIN FETCH u.studentProfile sp
            LEFT JOIN FETCH sp.academicGroup ag
            WHERE u.userId <> :currentUserId
              AND EXISTS (
                  SELECT 1 FROM u.roles r
                  WHERE UPPER(r.roleName) IN ('STUDENT', 'CLUB_LEADER')
              )
              AND NOT EXISTS (
                  SELECT 1 FROM u.roles adminRole
                  WHERE UPPER(adminRole.roleName) = 'ADMIN'
              )
              AND (
                  :query = ''
                  OR LOWER(COALESCE(u.fullName, '')) LIKE LOWER(CONCAT('%', :query, '%'))
                  OR LOWER(COALESCE(sp.studentNumber, '')) LIKE LOWER(CONCAT('%', :query, '%'))
              )
            ORDER BY COALESCE(u.fullName, sp.studentNumber) ASC, u.userId ASC
            """)
    List<User> findMessageContacts(
            @Param("currentUserId") UUID currentUserId,
            @Param("query") String query,
            Pageable pageable
    );
}
