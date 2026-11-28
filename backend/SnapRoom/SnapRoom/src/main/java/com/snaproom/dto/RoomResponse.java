package com.snaproom.dto;

import java.time.Instant;
import java.util.UUID;

public record RoomResponse(
    UUID id,
    String inviteCode,
    String name,
    UUID leaderId,
    Instant createdAt,
    Instant expiresAt,
    long memberCount,
    long photoCount,
    String userRole,
    String membershipStatus,
    boolean hasEnrolledFace
) {
    public RoomResponse(UUID id, String inviteCode, String name, UUID leaderId, Instant createdAt,
                        Instant expiresAt, long memberCount, long photoCount, String userRole) {
        this(id, inviteCode, name, leaderId, createdAt, expiresAt, memberCount, photoCount, userRole,
                "LEADER".equals(userRole) ? "APPROVED" : "NONE", false);
    }

    public RoomResponse(UUID id, String inviteCode, String name, UUID leaderId, Instant createdAt,
                        Instant expiresAt, long memberCount, long photoCount, String userRole,
                        String membershipStatus) {
        this(id, inviteCode, name, leaderId, createdAt, expiresAt, memberCount, photoCount, userRole,
                membershipStatus, false);
    }
}
