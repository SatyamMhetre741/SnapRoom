package com.snaproom.service;

import com.snaproom.dto.*;
import com.snaproom.entity.Photo;
import com.snaproom.entity.PhotoUserMatch;
import com.snaproom.entity.Room;
import com.snaproom.entity.RoomMember;
import com.snaproom.entity.User;
import com.snaproom.repository.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;

import java.io.IOException;
import java.io.OutputStream;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class RoomService {

    private final RoomRepository roomRepository;
    private final RoomMemberRepository roomMemberRepository;
    private final PhotoRepository photoRepository;
    private final PhotoUserMatchRepository photoUserMatchRepository;
    private final UserRepository userRepository;
    private final PhotoRoutingService photoRoutingService;
    private final StorageService storageService;
    private final RoomCleanupService roomCleanupService;

    @Value("${room.ttl-days:2}")
    private long defaultTtlDays = 2;

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String INVITE_CHARS = "abcdefghjkmnpqrstuvwxyz23456789";

    @Transactional
    public RoomResponse createRoom(CreateRoomRequest request, UUID leaderId) {
        User leader = userRepository.findById(leaderId)
                .orElseThrow(() -> new NoSuchElementException("User not found: " + leaderId));

        String inviteCode = generateUniqueInviteCode();

        long ttlDays = (request.getTtlDays() != null && request.getTtlDays() > 0)
                ? request.getTtlDays()
                : defaultTtlDays;

        Instant now = Instant.now();
        Instant expiresAt = now.plus(Duration.ofDays(ttlDays));

        Room room = Room.builder()
                .name(request.getName().trim())
                .inviteCode(inviteCode)
                .leader(leader)
                .createdAt(now)
                .expiresAt(expiresAt)
                .build();

        Room savedRoom = roomRepository.save(room);

        roomMemberRepository.save(RoomMember.builder()
                .room(savedRoom)
                .user(leader)
                .role("LEADER")
                .approvalStatus("APPROVED")
                .build());

        return mapToRoomResponse(savedRoom, leaderId);
    }

    @Transactional(readOnly = true)
    public RoomResponse getRoom(UUID roomId, UUID currentUserId) {
        Room room = roomRepository.findByIdWithLeader(roomId)
                .orElseThrow(() -> new NoSuchElementException("Room not found: " + roomId));

        validateRoomNotExpired(room);
        requireMember(room, currentUserId);
        return mapToRoomResponse(room, currentUserId);
    }

    @Transactional(readOnly = true)
    public RoomResponse getRoomByInviteCode(String inviteCodeOrId, UUID currentUserId) {
        String clean = inviteCodeOrId != null ? inviteCodeOrId.trim() : "";
        Room room;
        if (clean.matches("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")) {
            room = roomRepository.findByIdWithLeader(UUID.fromString(clean))
                    .or(() -> roomRepository.findByInviteCodeWithLeader(clean.toLowerCase()))
                    .orElseThrow(() -> new NoSuchElementException("Room not found: " + clean));
        } else {
            room = roomRepository.findByInviteCodeWithLeader(clean.toLowerCase())
                    .orElseThrow(() -> new NoSuchElementException("Room not found with invite code: " + clean));
        }

        validateRoomNotExpired(room);
        return mapToRoomResponse(room, currentUserId);
    }

    @Transactional(readOnly = true)
    public List<RoomResponse> getUserRooms(UUID userId) {
        Instant now = Instant.now();
        List<Room> rooms = roomRepository.findActiveRoomsForUser(userId, now);
        return rooms.stream()
                .map(room -> mapToRoomResponse(room, userId))
                .collect(Collectors.toList());
    }

    @Transactional
    public EnrollmentResponse enrollMember(String inviteCodeOrId, MultipartFile selfie, UUID userId) throws IOException {
        String clean = inviteCodeOrId != null ? inviteCodeOrId.trim() : "";
        Room room;
        if (clean.matches("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")) {
            room = roomRepository.findByIdWithLeader(UUID.fromString(clean))
                    .or(() -> roomRepository.findByInviteCodeWithLeader(clean.toLowerCase()))
                    .orElseThrow(() -> new NoSuchElementException("Room not found: " + clean));
        } else {
            room = roomRepository.findByInviteCodeWithLeader(clean.toLowerCase())
                    .orElseThrow(() -> new NoSuchElementException("Room not found with invite code: " + clean));
        }

        validateRoomNotExpired(room);

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new NoSuchElementException("User not found: " + userId));

        // 1. Extract 512-D facial embedding via Python FastAPI service
        byte[] selfieBytes = selfie.getBytes();
        float[] embedding = photoRoutingService.extractSingleFaceForEnrollment(selfieBytes,
                selfie.getOriginalFilename());

        // 2. Determine member role
        boolean isLeader = room.getLeader().getId().equals(user.getId());
        String role = isLeader ? "LEADER" : "MEMBER";

        // 3. Upsert RoomMember record (image bytes discarded immediately)
        Optional<RoomMember> existingMember = roomMemberRepository.findByRoomIdAndUserId(room.getId(), user.getId());
        RoomMember member;
        if (existingMember.isPresent()) {
            member = existingMember.get();
            member.setEmbedding(embedding);
            member.setRole(role);
            member.setApprovalStatus(isLeader ? "APPROVED" : "PENDING");
        } else {
            member = RoomMember.builder()
                    .room(room)
                    .user(user)
                    .role(role)
                    .embedding(embedding)
                    .approvalStatus(isLeader ? "APPROVED" : "PENDING")
                    .build();
        }

        RoomMember savedMember = roomMemberRepository.save(member);

        if (isLeader && savedMember.getEmbedding() != null && TransactionSynchronizationManager.isSynchronizationActive()) {
            UUID roomId = room.getId();
            UUID leaderUserId = user.getId();
            float[] embeddingCopy = Arrays.copyOf(savedMember.getEmbedding(), savedMember.getEmbedding().length);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    photoRoutingService.matchMemberAgainstCompletedPhotosAsync(roomId, leaderUserId, embeddingCopy);
                }
            });
        }

        return new EnrollmentResponse(
                savedMember.getId(),
                room.getId(),
                savedMember.getRole(),
                savedMember.getEnrolledAt(),
                isLeader ? "Face enrolled successfully!" : "Face enrolled. Your request is waiting for host approval.");
    }

    @Transactional(readOnly = true)
    public List<MemberRequestResponse> getJoinRequests(UUID roomId, UUID requestingUserId) {
        Room room = roomRepository.findByIdWithLeader(roomId)
                .orElseThrow(() -> new NoSuchElementException("Room not found: " + roomId));
        requireLeader(room, requestingUserId);
        return roomMemberRepository.findByRoomIdAndApprovalStatusWithUser(roomId, "PENDING").stream()
                .map(member -> new MemberRequestResponse(
                        member.getId(),
                        member.getUser().getId(),
                        member.getUser().getDisplayName(),
                        member.getUser().getEmail(),
                        member.getApprovalStatus(),
                        member.getEnrolledAt()))
                .toList();
    }

    @Transactional
    public void updateJoinRequest(UUID roomId, UUID memberId, UUID requestingUserId, boolean approve) {
        Room room = roomRepository.findByIdWithLeader(roomId)
                .orElseThrow(() -> new NoSuchElementException("Room not found: " + roomId));
        requireLeader(room, requestingUserId);
        RoomMember member = roomMemberRepository.findById(memberId)
                .orElseThrow(() -> new NoSuchElementException("Join request not found: " + memberId));
        if (!member.getRoom().getId().equals(roomId)) {
            throw new IllegalArgumentException("Join request does not belong to this room.");
        }
        member.setApprovalStatus(approve ? "APPROVED" : "REJECTED");
        roomMemberRepository.save(member);

        if (approve && member.getEmbedding() != null && TransactionSynchronizationManager.isSynchronizationActive()) {
            UUID approvedUserId = member.getUser().getId();
            float[] embedding = Arrays.copyOf(member.getEmbedding(), member.getEmbedding().length);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    photoRoutingService.matchMemberAgainstCompletedPhotosAsync(roomId, approvedUserId, embedding);
                }
            });
        }
    }

    public PresignUploadResponse createPresignedUploadUrl(UUID roomId, PresignUploadRequest request,
            UUID requestingUserId) {
        Room room = roomRepository.findById(roomId)
                .orElseThrow(() -> new NoSuchElementException("Room not found: " + roomId));
        validateRoomNotExpired(room);
        requireLeader(room, requestingUserId);

        String rawFileName = request.getFileName() != null ? request.getFileName() : "photo.jpg";
        String sanitized = rawFileName.replaceAll("[^a-zA-Z0-9._-]", "_");
        String objectKey = "rooms/" + roomId + "/" + UUID.randomUUID() + "-" + sanitized;

        String contentType = request.getContentType() != null && !request.getContentType().isBlank()
                ? request.getContentType()
                : "image/jpeg";

        // 5-minute presigned PUT URL
        String uploadUrl = storageService.generatePresignedPutUrl(objectKey, contentType, Duration.ofMinutes(5));

        return new PresignUploadResponse(objectKey, uploadUrl, rawFileName);
    }

    @Transactional
    public List<Photo> registerAndTriggerProcessing(UUID roomId, List<String> objectKeys, UUID uploaderId) {
        Room room = roomRepository.findById(roomId)
                .orElseThrow(() -> new NoSuchElementException("Room not found: " + roomId));
        validateRoomNotExpired(room);

        requireLeader(room, uploaderId);

        User uploader = uploaderId != null ? userRepository.findById(uploaderId).orElse(null) : null;

        List<Photo> createdPhotos = new ArrayList<>();
        for (String objectKey : objectKeys) {
            if (objectKey == null || objectKey.isBlank())
                continue;
            if (!objectKey.startsWith("rooms/" + roomId + "/")) {
                throw new IllegalArgumentException("Every photo object must belong to the requested room.");
            }

            Optional<Photo> existing = photoRepository.findByRoomIdAndObjectKey(roomId, objectKey);
            if (existing.isPresent()) {
                Photo p = existing.get();
                p.setStatus("PENDING");
                createdPhotos.add(photoRepository.save(p));
            } else {
                String fileName = objectKey.substring(objectKey.lastIndexOf('/') + 1);
                // Strip UUID prefix if present
                if (fileName.contains("-")) {
                    fileName = fileName.substring(fileName.indexOf('-') + 1);
                }

                Photo photo = Photo.builder()
                        .room(room)
                        .uploader(uploader)
                        .objectKey(objectKey)
                        .fileName(fileName)
                        .status("PENDING")
                        .build();

                createdPhotos.add(photoRepository.save(photo));
            }
        }

        // Do not let the worker race the transaction that registers the photos.
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                photoRoutingService.processRoomPhotosAsync(roomId, List.copyOf(createdPhotos));
            }
        });

        return createdPhotos;
    }

    @Transactional(readOnly = true)
    public RoomStatusResponse getRoomStatus(UUID roomId) {
        Room room = roomRepository.findById(roomId)
                .orElseThrow(() -> new NoSuchElementException("Room not found: " + roomId));
        validateRoomNotExpired(room);

        long total = photoRepository.countByRoomId(roomId);
        long pending = photoRepository.countByRoomIdAndStatus(roomId, "PENDING");
        long processing = photoRepository.countByRoomIdAndStatus(roomId, "PROCESSING");
        long completed = photoRepository.countByRoomIdAndStatus(roomId, "COMPLETED");
        long failed = photoRepository.countByRoomIdAndStatus(roomId, "FAILED");

        boolean isProcessing = (pending + processing) > 0;

        return new RoomStatusResponse(total, pending, processing, completed, failed, isProcessing);
    }

    @Transactional(readOnly = true)
    public List<PhotoItemResponse> getMyPhotos(UUID roomId, UUID userId) {
        Room room = roomRepository.findByIdWithLeader(roomId)
                .orElseThrow(() -> new NoSuchElementException("Room not found: " + roomId));
        validateRoomNotExpired(room);
        requireMember(room, userId);

        Map<UUID, Float> matchedScores = new HashMap<>();
        List<PhotoUserMatch> matches = photoUserMatchRepository.findByRoomIdAndUserIdOrderByCreatedAtDesc(roomId,
                userId);
        for (PhotoUserMatch match : matches) {
            if (match.getSimilarityScore() >= PhotoRoutingService.SIMILARITY_THRESHOLD) {
                matchedScores.merge(match.getPhoto().getId(), match.getSimilarityScore(), Math::max);
            }
        }

        float[] userEmbedding = userId != null
                ? roomMemberRepository.findByRoomIdAndUserId(roomId, userId)
                        .map(RoomMember::getEmbedding)
                        .orElse(null)
                : null;
        if (userEmbedding != null && userEmbedding.length > 0) {
            String probeVector = PhotoRoutingService.toVectorLiteral(userEmbedding);
            List<PhotoFaceSimilarityProjection> faceScores =
                    photoRepository.findBestFaceSimilaritiesInRoom(roomId, probeVector);
            if (faceScores != null) {
                for (PhotoFaceSimilarityProjection row : faceScores) {
                    if (row.getSimilarityScore() != null
                            && row.getSimilarityScore() >= PhotoRoutingService.SIMILARITY_THRESHOLD) {
                        matchedScores.merge(row.getPhotoId(), row.getSimilarityScore(), Math::max);
                    }
                }
            }
        }

        if (matchedScores.isEmpty()) {
            return List.of();
        }

        List<Photo> photos = photoRepository.findByRoomIdOrderByCreatedAtDesc(roomId);
        return photos.stream()
                .filter(photo -> matchedScores.containsKey(photo.getId()))
                .map(photo -> {
                    String presignedUrl = storageService.generatePresignedGetUrl(
                            photo.getObjectKey(), Duration.ofHours(1));

                    return new PhotoItemResponse(
                            photo.getId(),
                            photo.getRoom().getId(),
                            photo.getUploader() != null ? photo.getUploader().getId() : null,
                            photo.getObjectKey(),
                            photo.getFileName(),
                            photo.getStatus(),
                            presignedUrl,
                            matchedScores.get(photo.getId()),
                            photo.getCreatedAt());
                })
                .toList();
    }

    @Transactional(readOnly = true)
    public List<PhotoItemResponse> getAllPhotos(UUID roomId, UUID userId) {
        Room room = roomRepository.findByIdWithLeader(roomId)
                .orElseThrow(() -> new NoSuchElementException("Room not found: " + roomId));
        validateRoomNotExpired(room);
        requireMember(room, userId);

        List<Photo> photos = photoRepository.findByRoomIdOrderByCreatedAtDesc(roomId);
        float[] userEmbedding = userId != null
                ? roomMemberRepository.findByRoomIdAndUserId(roomId, userId)
                        .map(RoomMember::getEmbedding)
                        .orElse(null)
                : null;

        Map<UUID, Float> matchScoresByPhoto = new HashMap<>();
        if (userId != null) {
            for (PhotoUserMatch match : photoUserMatchRepository.findByRoomIdAndUserIdOrderByCreatedAtDesc(roomId, userId)) {
                matchScoresByPhoto.put(match.getPhoto().getId(), match.getSimilarityScore());
            }
        }

        Map<UUID, Float> faceScoresByPhoto = new HashMap<>();
        if (userEmbedding != null && userEmbedding.length > 0) {
            String probeVector = PhotoRoutingService.toVectorLiteral(userEmbedding);
            List<PhotoFaceSimilarityProjection> faceScores =
                    photoRepository.findBestFaceSimilaritiesInRoom(roomId, probeVector);
            if (faceScores != null) {
                for (PhotoFaceSimilarityProjection row : faceScores) {
                    faceScoresByPhoto.put(row.getPhotoId(), row.getSimilarityScore());
                }
            }

            List<Photo> unindexedCompleted = photos.stream()
                    .filter(p -> "COMPLETED".equals(p.getStatus()) && !p.isFacesIndexed())
                    .toList();
            if (!unindexedCompleted.isEmpty()) {
                photoRoutingService.backfillPhotoFacesAsync(roomId, unindexedCompleted);
            }
        }

        return photos.stream().map(photo -> {
            String presignedUrl = storageService.generatePresignedGetUrl(photo.getObjectKey(), Duration.ofHours(1));
            Float similarityScore = resolveUserPhotoSimilarity(
                    photo,
                    userEmbedding,
                    faceScoresByPhoto,
                    matchScoresByPhoto
            );

            return new PhotoItemResponse(
                    photo.getId(),
                    photo.getRoom().getId(),
                    photo.getUploader() != null ? photo.getUploader().getId() : null,
                    photo.getObjectKey(),
                    photo.getFileName(),
                    photo.getStatus(),
                    presignedUrl,
                    similarityScore,
                    photo.getCreatedAt());
        }).toList();
    }

    private Float resolveUserPhotoSimilarity(
            Photo photo,
            float[] userEmbedding,
            Map<UUID, Float> faceScoresByPhoto,
            Map<UUID, Float> matchScoresByPhoto
    ) {
        if (faceScoresByPhoto.containsKey(photo.getId())) {
            return faceScoresByPhoto.get(photo.getId());
        }
        if (matchScoresByPhoto.containsKey(photo.getId())) {
            return matchScoresByPhoto.get(photo.getId());
        }
        if (userEmbedding != null && userEmbedding.length > 0
                && "COMPLETED".equals(photo.getStatus())
                && photo.isFacesIndexed()) {
            return 0.0f;
        }
        return null;
    }

    /**
     * Validates room access and resolves authorized photo items before streaming begins
     * so authorization or missing-room errors return a normal JSON response with CORS headers.
     */
    @Transactional(readOnly = true)
    public List<DownloadItemDto> prepareZipDownload(UUID roomId, List<DownloadItemDto> items, UUID requestingUserId) {
        Room room = roomRepository.findByIdWithLeader(roomId)
                .orElseThrow(() -> new NoSuchElementException("Room not found: " + roomId));
        validateRoomNotExpired(room);
        requireMember(room, requestingUserId);

        if (items == null || items.isEmpty()) {
            throw new IllegalArgumentException("Select at least one photo to download.");
        }

        Set<String> roomObjectKeys = photoRepository.findByRoomId(roomId).stream()
                .map(Photo::getObjectKey)
                .collect(Collectors.toSet());

        List<DownloadItemDto> validItems = items.stream()
                .filter(item -> item != null && item.objectKey() != null && !item.objectKey().isBlank())
                .filter(item -> {
                    boolean belongs = roomObjectKeys.contains(item.objectKey());
                    if (!belongs) {
                        log.warn("Ignoring download request for object outside room {}: {}", roomId, item.objectKey());
                    }
                    return belongs;
                })
                .toList();

        if (validItems.isEmpty()) {
            throw new IllegalArgumentException("None of the selected photos belong to this room.");
        }

        return validItems;
    }

    /**
     * Streams pre-validated S3 objects directly through a ZipOutputStream with
     * Deflater.BEST_SPEED and 8KB buffer without loading archives in memory.
     */
    public void writeZipArchive(List<DownloadItemDto> items, OutputStream outputStream) throws IOException {
        ZipOutputStream zipOut = new ZipOutputStream(outputStream);
        zipOut.setLevel(Deflater.BEST_SPEED);
        byte[] buffer = new byte[8192];
        Set<String> usedFileNames = new HashSet<>();

        for (DownloadItemDto item : items) {
            String baseName = item.fileName() != null && !item.fileName().isBlank()
                    ? item.fileName()
                    : item.objectKey().substring(item.objectKey().lastIndexOf('/') + 1);

            String entryName = uniqueZipEntryName(baseName, usedFileNames);
            boolean entryOpened = false;

            try (ResponseInputStream<GetObjectResponse> s3Stream =
                         storageService.getObjectInputStream(item.objectKey())) {
                zipOut.putNextEntry(new ZipEntry(entryName));
                entryOpened = true;

                int bytesRead;
                while ((bytesRead = s3Stream.read(buffer)) != -1) {
                    zipOut.write(buffer, 0, bytesRead);
                }
                zipOut.closeEntry();
                entryOpened = false;
                zipOut.flush();
            } catch (Exception ex) {
                log.warn("Could not include object {} in zip: {}", item.objectKey(), ex.getMessage());
                if (entryOpened) {
                    try {
                        zipOut.closeEntry();
                    } catch (IOException ignored) {
                    }
                }
            }
        }

        zipOut.finish();
        zipOut.flush();
    }

    public void streamZipArchive(UUID roomId, List<DownloadItemDto> items, UUID requestingUserId,
            OutputStream outputStream) throws IOException {
        List<DownloadItemDto> validItems = prepareZipDownload(roomId, items, requestingUserId);
        writeZipArchive(validItems, outputStream);
    }

    private String uniqueZipEntryName(String baseName, Set<String> usedFileNames) {
        String entryName = baseName;
        int counter = 1;
        while (usedFileNames.contains(entryName)) {
            int dot = baseName.lastIndexOf('.');
            if (dot > 0) {
                entryName = baseName.substring(0, dot) + "_" + counter + baseName.substring(dot);
            } else {
                entryName = baseName + "_" + counter;
            }
            counter++;
        }
        usedFileNames.add(entryName);
        return entryName;
    }

    /**
     * Explicit deletion of a room by its LEADER. Purges all photos from storage and
     * records from database.
     */
    @Transactional
    public void deleteRoom(UUID roomId, UUID requestingUserId) {
        Room room = roomRepository.findById(roomId)
                .orElseThrow(() -> new NoSuchElementException("Room not found: " + roomId));

        if (!room.getLeader().getId().equals(requestingUserId)) {
            throw new IllegalArgumentException("Only the room leader can delete this room.");
        }

        roomCleanupService.purgeRoom(room);
    }

    private void validateRoomNotExpired(Room room) {
        if (room.getExpiresAt() != null && room.getExpiresAt().isBefore(Instant.now())) {
            throw new IllegalStateException("Room '" + room.getName() + "' has expired and is scheduled for deletion.");
        }
    }

    private void requireLeader(Room room, UUID userId) {
        if (userId == null || !room.getLeader().getId().equals(userId)) {
            throw new org.springframework.security.access.AccessDeniedException(
                    "Only the room leader can perform this action.");
        }
    }

    private void requireMember(Room room, UUID userId) {
        boolean isLeader = userId != null && room.getLeader().getId().equals(userId);
        boolean isApprovedMember = userId != null && roomMemberRepository.findByRoomIdAndUserId(room.getId(), userId)
                .map(member -> "APPROVED".equals(member.getApprovalStatus()))
                .orElse(false);
        if (!isLeader && !isApprovedMember) {
            throw new org.springframework.security.access.AccessDeniedException("You are not a member of this room.");
        }
    }

    private RoomResponse mapToRoomResponse(Room room, UUID currentUserId) {
        long memberCount = roomMemberRepository.countByRoomId(room.getId());
        long photoCount = photoRepository.countByRoomId(room.getId());

        String userRole = "MEMBER";
        String membershipStatus = "NONE";
        boolean hasEnrolledFace = false;
        if (currentUserId != null) {
            Optional<RoomMember> member = roomMemberRepository.findByRoomIdAndUserId(room.getId(), currentUserId);
            if (member.isPresent()) {
                float[] emb = member.get().getEmbedding();
                hasEnrolledFace = emb != null && emb.length > 0;
            }
            if (room.getLeader().getId().equals(currentUserId)) {
                userRole = "LEADER";
                membershipStatus = "APPROVED";
            } else if (member.isPresent()) {
                userRole = member.get().getRole();
                membershipStatus = member.get().getApprovalStatus();
            }
        }

        return new RoomResponse(
                room.getId(),
                room.getInviteCode(),
                room.getName(),
                room.getLeader().getId(),
                room.getCreatedAt(),
                room.getExpiresAt(),
                memberCount,
                photoCount,
                userRole,
                membershipStatus,
                hasEnrolledFace);
    }

    private String generateUniqueInviteCode() {
        for (int i = 0; i < 10; i++) {
            StringBuilder sb = new StringBuilder(8);
            for (int j = 0; j < 8; j++) {
                sb.append(INVITE_CHARS.charAt(RANDOM.nextInt(INVITE_CHARS.length())));
            }
            String code = sb.toString();
            if (roomRepository.findByInviteCode(code).isEmpty()) {
                return code;
            }
        }
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
