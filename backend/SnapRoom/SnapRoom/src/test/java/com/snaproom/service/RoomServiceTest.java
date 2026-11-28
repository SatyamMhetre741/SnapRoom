package com.snaproom.service;

import com.snaproom.dto.MemberRequestResponse;
import com.snaproom.dto.PhotoItemResponse;
import com.snaproom.entity.Photo;
import com.snaproom.entity.PhotoUserMatch;
import com.snaproom.entity.Room;
import com.snaproom.entity.RoomMember;
import com.snaproom.entity.User;
import com.snaproom.repository.*;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RoomServiceTest {

    @Mock
    private RoomRepository roomRepository;

    @Mock
    private RoomMemberRepository roomMemberRepository;

    @Mock
    private PhotoRepository photoRepository;

    @Mock
    private PhotoUserMatchRepository photoUserMatchRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private PhotoRoutingService photoRoutingService;

    @Mock
    private StorageService storageService;

    @Mock
    private RoomCleanupService roomCleanupService;

    @InjectMocks
    private RoomService roomService;

    @Test
    @DisplayName("getJoinRequests returns pending guests for room leader")
    void testGetJoinRequests() {
        UUID roomId = UUID.randomUUID();
        UUID leaderId = UUID.randomUUID();
        UUID guestId = UUID.randomUUID();
        UUID memberId = UUID.randomUUID();

        User leader = User.builder().id(leaderId).email("host@snaproom.local").displayName("Host").build();
        User guest = User.builder().id(guestId).email("guest@snaproom.local").displayName("Guest").build();
        Room room = Room.builder()
                .id(roomId)
                .name("Party")
                .inviteCode("abc12345")
                .leader(leader)
                .expiresAt(Instant.now().plus(1, ChronoUnit.DAYS))
                .build();
        RoomMember pending = RoomMember.builder()
                .id(memberId)
                .room(room)
                .user(guest)
                .role("MEMBER")
                .approvalStatus("PENDING")
                .build();

        when(roomRepository.findByIdWithLeader(roomId)).thenReturn(Optional.of(room));
        when(roomMemberRepository.findByRoomIdAndApprovalStatusWithUser(roomId, "PENDING"))
                .thenReturn(List.of(pending));

        List<MemberRequestResponse> result = roomService.getJoinRequests(roomId, leaderId);

        assertThat(result).hasSize(1);
        assertThat(result.get(0).memberId()).isEqualTo(memberId);
        assertThat(result.get(0).displayName()).isEqualTo("Guest");
        assertThat(result.get(0).approvalStatus()).isEqualTo("PENDING");
    }

    @Test
    @DisplayName("updateJoinRequest sets approvalStatus to APPROVED when admitted")
    void testUpdateJoinRequestApprove() {
        UUID roomId = UUID.randomUUID();
        UUID leaderId = UUID.randomUUID();
        UUID guestId = UUID.randomUUID();
        UUID memberId = UUID.randomUUID();

        User leader = User.builder().id(leaderId).email("host@snaproom.local").displayName("Host").build();
        User guest = User.builder().id(guestId).email("guest@snaproom.local").displayName("Guest").build();
        Room room = Room.builder()
                .id(roomId)
                .name("Party")
                .inviteCode("abc12345")
                .leader(leader)
                .expiresAt(Instant.now().plus(1, ChronoUnit.DAYS))
                .build();
        RoomMember pending = RoomMember.builder()
                .id(memberId)
                .room(room)
                .user(guest)
                .role("MEMBER")
                .approvalStatus("PENDING")
                .build();

        when(roomRepository.findByIdWithLeader(roomId)).thenReturn(Optional.of(room));
        when(roomMemberRepository.findById(memberId)).thenReturn(Optional.of(pending));

        roomService.updateJoinRequest(roomId, memberId, leaderId, true);

        assertThat(pending.getApprovalStatus()).isEqualTo("APPROVED");
        verify(roomMemberRepository).save(pending);
    }

    @Test
    @DisplayName("getAllPhotos returns user similarity score for matched, below-threshold, and zero-face photos")
    void testGetAllPhotosIncludesSimilarityScores() {
        UUID roomId = UUID.randomUUID();
        UUID leaderId = UUID.randomUUID();
        UUID guestId = UUID.randomUUID();
        UUID photoMatchedId = UUID.randomUUID();
        UUID photoLowMatchId = UUID.randomUUID();
        UUID photoNoFaceId = UUID.randomUUID();

        User leader = User.builder().id(leaderId).email("host@snaproom.local").displayName("Host").build();
        User guest = User.builder().id(guestId).email("guest@snaproom.local").displayName("Guest").build();
        Room room = Room.builder()
                .id(roomId)
                .name("Party")
                .inviteCode("abc12345")
                .leader(leader)
                .expiresAt(Instant.now().plus(1, ChronoUnit.DAYS))
                .build();
        RoomMember member = RoomMember.builder()
                .id(UUID.randomUUID())
                .room(room)
                .user(guest)
                .role("MEMBER")
                .approvalStatus("APPROVED")
                .embedding(new float[]{0.1f, 0.2f})
                .build();

        Photo photoMatched = Photo.builder()
                .id(photoMatchedId).room(room).objectKey("k1").fileName("matched.jpg").status("COMPLETED").facesIndexed(true).build();
        Photo photoLowMatch = Photo.builder()
                .id(photoLowMatchId).room(room).objectKey("k2").fileName("low.jpg").status("COMPLETED").facesIndexed(true).build();
        Photo photoNoFace = Photo.builder()
                .id(photoNoFaceId).room(room).objectKey("k3").fileName("landscape.jpg").status("COMPLETED").facesIndexed(true).build();

        PhotoUserMatch matchRow = PhotoUserMatch.builder()
                .id(UUID.randomUUID()).photo(photoMatched).room(room).user(guest).similarityScore(0.84f).build();

        PhotoFaceSimilarityProjection lowFaceScore = new PhotoFaceSimilarityProjection() {
            @Override
            public UUID getPhotoId() { return photoLowMatchId; }
            @Override
            public Float getSimilarityScore() { return 0.27f; }
        };

        when(roomRepository.findByIdWithLeader(roomId)).thenReturn(Optional.of(room));
        when(roomMemberRepository.findByRoomIdAndUserId(roomId, guestId)).thenReturn(Optional.of(member));
        when(photoRepository.findByRoomIdOrderByCreatedAtDesc(roomId))
                .thenReturn(List.of(photoMatched, photoLowMatch, photoNoFace));
        when(photoUserMatchRepository.findByRoomIdAndUserIdOrderByCreatedAtDesc(roomId, guestId))
                .thenReturn(List.of(matchRow));
        when(photoRepository.findBestFaceSimilaritiesInRoom(eq(roomId), eq("[0.1,0.2]")))
                .thenReturn(List.of(lowFaceScore));
        when(storageService.generatePresignedGetUrl(any(), eq(Duration.ofHours(1))))
                .thenReturn("https://example.com/signed");

        List<PhotoItemResponse> results = roomService.getAllPhotos(roomId, guestId);

        assertThat(results).hasSize(3);
        assertThat(results.get(0).similarityScore()).isEqualTo(0.84f);
        assertThat(results.get(1).similarityScore()).isEqualTo(0.27f);
        assertThat(results.get(2).similarityScore()).isEqualTo(0.0f);
    }

    @Test
    @DisplayName("getMyPhotos applies 40% matching threshold across face similarities and stored matches")
    void testGetMyPhotosFortyPercentThreshold() {
        UUID roomId = UUID.randomUUID();
        UUID leaderId = UUID.randomUUID();
        UUID guestId = UUID.randomUUID();
        UUID photo43Id = UUID.randomUUID();
        UUID photo39Id = UUID.randomUUID();

        User leader = User.builder().id(leaderId).email("host@snaproom.local").displayName("Host").build();
        User guest = User.builder().id(guestId).email("guest@snaproom.local").displayName("Guest").build();
        Room room = Room.builder()
                .id(roomId)
                .name("Party")
                .inviteCode("abc12345")
                .leader(leader)
                .expiresAt(Instant.now().plus(1, ChronoUnit.DAYS))
                .build();
        RoomMember member = RoomMember.builder()
                .id(UUID.randomUUID())
                .room(room)
                .user(guest)
                .role("MEMBER")
                .approvalStatus("APPROVED")
                .embedding(new float[]{0.1f, 0.2f})
                .build();

        Photo photo43 = Photo.builder()
                .id(photo43Id).room(room).objectKey("k1").fileName("match43.jpg").status("COMPLETED").facesIndexed(true).build();
        Photo photo39 = Photo.builder()
                .id(photo39Id).room(room).objectKey("k2").fileName("below39.jpg").status("COMPLETED").facesIndexed(true).build();

        PhotoFaceSimilarityProjection score43 = new PhotoFaceSimilarityProjection() {
            @Override
            public UUID getPhotoId() { return photo43Id; }
            @Override
            public Float getSimilarityScore() { return 0.43f; }
        };
        PhotoFaceSimilarityProjection score39 = new PhotoFaceSimilarityProjection() {
            @Override
            public UUID getPhotoId() { return photo39Id; }
            @Override
            public Float getSimilarityScore() { return 0.39f; }
        };

        when(roomRepository.findByIdWithLeader(roomId)).thenReturn(Optional.of(room));
        when(roomMemberRepository.findByRoomIdAndUserId(roomId, guestId)).thenReturn(Optional.of(member));
        when(photoUserMatchRepository.findByRoomIdAndUserIdOrderByCreatedAtDesc(roomId, guestId))
                .thenReturn(List.of());
        when(photoRepository.findBestFaceSimilaritiesInRoom(eq(roomId), eq("[0.1,0.2]")))
                .thenReturn(List.of(score43, score39));
        when(photoRepository.findByRoomIdOrderByCreatedAtDesc(roomId))
                .thenReturn(List.of(photo43, photo39));
        when(storageService.generatePresignedGetUrl(any(), eq(Duration.ofHours(1))))
                .thenReturn("https://example.com/signed");

        List<PhotoItemResponse> results = roomService.getMyPhotos(roomId, guestId);

        assertThat(results).hasSize(1);
        assertThat(results.get(0).id()).isEqualTo(photo43Id);
        assertThat(results.get(0).similarityScore()).isEqualTo(0.43f);
    }
}
