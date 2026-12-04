package com.kaung.uit_virtual_campus.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapsId;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "student_profiles", schema = "public")
public class StudentProfile {

    @Id
    @Column(name = "student_id", nullable = false)
    private UUID studentId;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @MapsId
    @JoinColumn(name = "student_id", nullable = false)
    private User user;

    @Column(name = "student_number", nullable = false, unique = true)
    private String studentNumber;

    @Column(name = "department")
    private String department;

    @Column(name = "programme")
    private String programme;

    @Column(name = "\"year\"")
    private Short year;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "academic_group_id")
    private AcademicGroup academicGroup;

    @OneToMany(mappedBy = "student", fetch = FetchType.LAZY)
    @OrderBy("joinedAt DESC")
    private List<ClubMembership> memberships = new ArrayList<>();

    @OneToMany(mappedBy = "studentProfile", fetch = FetchType.LAZY)
    @OrderBy("createdAt DESC")
    private List<StudentElectiveEnrollment> electiveEnrollments = new ArrayList<>();

    protected StudentProfile() {
    }

    public StudentProfile(User user, String studentNumber, String department, Short year) {
        this(user, studentNumber, department, null, year, null);
    }

    public StudentProfile(User user, String studentNumber, String department,
                          String programme, Short year, AcademicGroup academicGroup) {
        this.user = user;
        // Leave studentId empty: @MapsId fills it on save. Setting it makes JPA treat a
        // new profile as an existing row, and the save fails.
        this.studentNumber = studentNumber;
        this.department = department;
        this.programme = programme;
        this.year = year;
        this.academicGroup = academicGroup;
    }

    public UUID getStudentId() {
        return studentId != null || user == null ? studentId : user.getUserId();
    }

    public User getUser() {
        return user;
    }

    public String getStudentNumber() {
        return studentNumber;
    }

    public String getDepartment() {
        return department;
    }

    public String getProgramme() {
        return programme;
    }

    public Short getYear() {
        return year;
    }

    public AcademicGroup getAcademicGroup() {
        return academicGroup;
    }

    public void updateDetails(String studentNumber, String department, String programme,
                              Short year, AcademicGroup academicGroup) {
        this.studentNumber = studentNumber;
        this.department = department;
        this.programme = programme;
        this.year = year;
        this.academicGroup = academicGroup;
    }

    public List<ClubMembership> getMemberships() {
        return Collections.unmodifiableList(memberships);
    }

    public List<StudentElectiveEnrollment> getElectiveEnrollments() {
        return Collections.unmodifiableList(electiveEnrollments);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof StudentProfile that)) {
            return false;
        }
        return getStudentId() != null && Objects.equals(getStudentId(), that.getStudentId());
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
