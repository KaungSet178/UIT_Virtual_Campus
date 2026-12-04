package com.kaung.uit_virtual_campus.dto;

/**
 * How many reservation requests the current user has made today (Myanmar time) against the daily limit.
 * dailyLimit and remainingToday are null for admins, who have no limit.
 */
public record ReservationQuotaResponse(
        Integer dailyLimit,
        long usedToday,
        Integer remainingToday
) {
}
