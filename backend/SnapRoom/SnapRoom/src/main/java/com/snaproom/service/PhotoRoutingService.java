package com.snaproom.service;

import com.snaproom.entity.Photo;
import com.snaproom.repository.MemberMatchProjection;
import com.snaproom.repository.PhotoFaceSimilarityProjection;
import com.snaproom.repository.PhotoRepository;
import com.snaproom.repository.PhotoUserMatchRepository;
import com.snaproom.repository.RoomMemberRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class PhotoRoutingService {

    private final AiServiceClient aiServiceClient;
    private final StorageService storageService;
    private final RoomMemberRepository roomMemberRepository;
    private final PhotoRepository photoRepository;
    private final PhotoUserMatchRepository photoUserMatchRepository;

    public static final double SIMILARITY_THRESHOLD = 0.40;
    private final Set<UUID> inFlightBackfills = ConcurrentHashMap.newKeySet();

    /**
     * Extracts a single 512-D face embedding from selfie bytes for room enrollment.
     * Throws IllegalArgumentException if no face is detected.
     */
    public float[] extractSingleFaceForEnrollment(byte[] selfieBytes, String fileName) {
        List<AiServiceClient.FaceDetail> faces = aiServiceClient.extractFaces(selfieBytes, fileName);

        if (faces.isEmpty()) {
            throw new IllegalArgumentException("No face detected in selfie. Please ensure good lighting and face the camera directly.");
        }
        if (faces.size() != 1) {
            throw new IllegalArgumentException("Selfie must contain exactly one face.");
        }

        AiServiceClient.FaceDetail bestFace = faces.get(0);

        List<Float> embeddingList = bestFace.embedding();
        if (embeddingList == null || embeddingList.size() != 512) {
            throw new IllegalStateException("AI service returned invalid embedding size: " + (embeddingList == null ? 0 : embeddingList.size()));
        }

        float[] vector = new float[512];
        for (int i = 0; i < 512; i++) {
            vector[i] = embeddingList.get(i);
        }
        return vector;
    }

    /**
     * Background task executed on photoTaskExecutor thread pool.
     * Downloads each photo, runs face extraction, queries pgvector for matches,
     * and idempotently upserts matches into photo_user_matches.
     */
    @Async("photoTaskExecutor")
    public void processRoomPhotosAsync(UUID roomId, List<Photo> pendingPhotos) {
        log.info("Starting async face routing for {} photos in room {}", pendingPhotos.size(), roomId);

        for (Photo photo : pendingPhotos) {
            try {
                photo.setStatus("PROCESSING");
                photoRepository.save(photo);

                extractIndexAndMatchPhoto(roomId, photo);

                photo.setFacesIndexed(true);
                photo.setStatus("COMPLETED");
                photoRepository.save(photo);
            } catch (Exception ex) {
                log.error("Failed to process photo {} (id: {}): {}", photo.getFileName(), photo.getId(), ex.getMessage(), ex);
                photo.setStatus("FAILED");
                photoRepository.save(photo);
            }
        }

        log.info("Completed async face routing for room {}", roomId);
    }

    /**
     * Indexes face embeddings into photo_faces for already-completed legacy photos
     * that were processed before per-photo similarity scoring was enabled.
     */
    @Async("photoTaskExecutor")
    public void backfillPhotoFacesAsync(UUID roomId, List<Photo> unindexedPhotos) {
        if (unindexedPhotos == null || unindexedPhotos.isEmpty()) {
            return;
        }
        for (Photo photo : unindexedPhotos) {
            if (!inFlightBackfills.add(photo.getId())) {
                continue;
            }
            try {
                extractIndexAndMatchPhoto(roomId, photo);
                photoRepository.markFacesIndexed(photo.getId());
            } catch (Exception ex) {
                log.warn("Failed to backfill photo_faces for photo {} (id: {}): {}",
                        photo.getFileName(), photo.getId(), ex.getMessage());
            } finally {
                inFlightBackfills.remove(photo.getId());
            }
        }
    }

    /**
     * Matches a newly approved member's face embedding against photos that were
     * already processed in the room before the member joined/was approved.
     */
    @Async("photoTaskExecutor")
    public void matchMemberAgainstCompletedPhotosAsync(UUID roomId, UUID userId, float[] memberEmbedding) {
        if (memberEmbedding == null || memberEmbedding.length == 0) {
            return;
        }
        List<Photo> completedPhotos = photoRepository.findByRoomIdAndStatusOrderByCreatedAtDesc(roomId, "COMPLETED");
        if (completedPhotos.isEmpty()) {
            return;
        }

        log.info("Matching newly approved user {} against {} completed photos in room {}",
                userId, completedPhotos.size(), roomId);

        String probeVector = toVectorLiteral(memberEmbedding);
        List<PhotoFaceSimilarityProjection> indexedScores =
                photoRepository.findBestFaceSimilaritiesInRoom(roomId, probeVector);
        for (PhotoFaceSimilarityProjection row : indexedScores) {
            if (row.getSimilarityScore() != null && row.getSimilarityScore() >= SIMILARITY_THRESHOLD) {
                photoUserMatchRepository.upsertMatch(
                        UUID.randomUUID(),
                        row.getPhotoId(),
                        roomId,
                        userId,
                        row.getSimilarityScore(),
                        Instant.now()
                );
            }
        }

        // Retroactively index and match any legacy completed photos not yet in photo_faces.
        for (Photo photo : completedPhotos) {
            if (photo.isFacesIndexed()) {
                continue;
            }
            try {
                extractIndexAndMatchPhoto(roomId, photo);
                photoRepository.markFacesIndexed(photo.getId());
            } catch (Exception ex) {
                log.warn("Failed retroactive face matching for photo {} (id: {}) and user {}: {}",
                        photo.getFileName(), photo.getId(), userId, ex.getMessage());
            }
        }
    }

    private void extractIndexAndMatchPhoto(UUID roomId, Photo photo) {
        byte[] imageBytes = storageService.getObjectAsBytes(photo.getObjectKey());
        List<AiServiceClient.FaceDetail> faces = aiServiceClient.extractFaces(imageBytes, photo.getFileName());

        log.info("Photo {} (id: {}) has {} faces detected", photo.getFileName(), photo.getId(), faces.size());

        photoRepository.deleteFacesByPhotoId(photo.getId());
        Instant now = Instant.now();

        for (int faceIndex = 0; faceIndex < faces.size(); faceIndex++) {
            AiServiceClient.FaceDetail face = faces.get(faceIndex);
            List<Float> embedding = face.embedding();
            if (embedding == null || embedding.isEmpty()) {
                continue;
            }

            String vectorLiteral = toVectorLiteral(embedding);
            float clampedConfidence = Math.max(0.0f, Math.min(1.0f, face.confidence()));
            String bboxJson = toBboxJson(face.bbox());

            photoRepository.upsertPhotoFace(
                    UUID.randomUUID(),
                    photo.getId(),
                    faceIndex,
                    clampedConfidence,
                    bboxJson,
                    vectorLiteral,
                    now
            );

            List<MemberMatchProjection> matches = roomMemberRepository.findMatchingMembersInRoom(
                    roomId,
                    vectorLiteral,
                    SIMILARITY_THRESHOLD
            );

            for (MemberMatchProjection match : matches) {
                photoUserMatchRepository.upsertMatch(
                        UUID.randomUUID(),
                        photo.getId(),
                        roomId,
                        match.getUserId(),
                        match.getSimilarityScore(),
                        now
                );
            }
        }
    }

    public static String toVectorLiteral(float[] embedding) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < embedding.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(embedding[i]);
        }
        sb.append(']');
        return sb.toString();
    }

    private String toVectorLiteral(List<Float> embedding) {
        return "[" + embedding.stream()
                .map(Object::toString)
                .collect(Collectors.joining(",")) + "]";
    }

    private String toBboxJson(List<Integer> bbox) {
        if (bbox == null || bbox.isEmpty()) {
            return "[]";
        }
        return "[" + bbox.stream()
                .map(Object::toString)
                .collect(Collectors.joining(",")) + "]";
    }
}
