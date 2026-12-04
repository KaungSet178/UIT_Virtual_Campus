package com.kaung.uit_virtual_campus.entity;

public enum ClubMembershipStatus {
    /** Asked to join; waiting for the club leader. */
    PENDING,
    ACTIVE,
    LEFT,
    SUSPENDED,
    /** The club leader turned the join request down. The student may ask again. */
    REJECTED
}
