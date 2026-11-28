package com.snaproom.repository;

import com.snaproom.entity.Room;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface RoomRepository extends JpaRepository<Room, UUID> {
    Optional<Room> findByInviteCode(String inviteCode);

    @Query("SELECT r FROM Room r JOIN FETCH r.leader WHERE r.id = :id")
    Optional<Room> findByIdWithLeader(@Param("id") UUID id);

    @Query("SELECT r FROM Room r JOIN FETCH r.leader WHERE LOWER(r.inviteCode) = LOWER(:inviteCode)")
    Optional<Room> findByInviteCodeWithLeader(@Param("inviteCode") String inviteCode);

    List<Room> findByLeaderId(UUID leaderId);

    List<Room> findByExpiresAtBefore(Instant now);

    @Query("""
                SELECT r FROM Room r
                JOIN FETCH r.leader
                WHERE (r.leader.id = :userId OR EXISTS (
                    SELECT 1 FROM RoomMember rm WHERE rm.room = r AND rm.user.id = :userId
                ))
                  AND r.expiresAt > :now
                ORDER BY r.createdAt DESC
            """)
    List<Room> findActiveRoomsForUser(@Param("userId") UUID userId, @Param("now") Instant now);
}
