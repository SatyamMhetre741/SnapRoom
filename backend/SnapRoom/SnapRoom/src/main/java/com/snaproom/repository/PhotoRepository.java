package com.snaproom.repository;

import com.snaproom.entity.Photo;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface PhotoRepository extends JpaRepository<Photo, UUID> {

    List<Photo> findByRoomIdOrderByCreatedAtDesc(UUID roomId);

    List<Photo> findByRoomIdAndStatusOrderByCreatedAtDesc(UUID roomId, String status);

    List<Photo> findByRoomId(UUID roomId);

    List<Photo> findByRoomIdAndObjectKeyIn(UUID roomId, List<String> objectKeys);

    Optional<Photo> findByRoomIdAndObjectKey(UUID roomId, String objectKey);

    long countByRoomId(UUID roomId);

    long countByRoomIdAndStatus(UUID roomId, String status);

    @Modifying
    @Transactional
    @Query(value = "DELETE FROM photo_faces WHERE photo_id = :photoId", nativeQuery = true)
    void deleteFacesByPhotoId(@Param("photoId") UUID photoId);

    @Modifying
    @Transactional
    @Query(value = """
        INSERT INTO photo_faces (id, photo_id, face_index, confidence, bbox, embedding, created_at)
        VALUES (:id, :photoId, :faceIndex, :confidence, CAST(:bboxJson AS jsonb), CAST(:embeddingVector AS vector), :createdAt)
        ON CONFLICT (photo_id, face_index)
        DO UPDATE SET confidence = EXCLUDED.confidence,
                      bbox = EXCLUDED.bbox,
                      embedding = EXCLUDED.embedding
        """, nativeQuery = true)
    void upsertPhotoFace(
        @Param("id") UUID id,
        @Param("photoId") UUID photoId,
        @Param("faceIndex") int faceIndex,
        @Param("confidence") float confidence,
        @Param("bboxJson") String bboxJson,
        @Param("embeddingVector") String embeddingVector,
        @Param("createdAt") Instant createdAt
    );

    @Query(value = """
        SELECT pf.photo_id AS photoId,
               MAX(CAST(GREATEST(CAST(0.0 AS double precision),
                    LEAST(CAST(1.0 AS double precision),
                          (1.0 - (pf.embedding <=> CAST(:probeVector AS vector))))) AS REAL)) AS similarityScore
        FROM photo_faces pf
        JOIN photos p ON p.id = pf.photo_id
        WHERE p.room_id = :roomId
        GROUP BY pf.photo_id
        """, nativeQuery = true)
    List<PhotoFaceSimilarityProjection> findBestFaceSimilaritiesInRoom(
        @Param("roomId") UUID roomId,
        @Param("probeVector") String probeVector
    );

    @Modifying
    @Transactional
    @Query("UPDATE Photo p SET p.facesIndexed = true WHERE p.id = :photoId")
    void markFacesIndexed(@Param("photoId") UUID photoId);

    @Modifying
    @Transactional
    @Query("DELETE FROM Photo p WHERE p.room.id = :roomId")
    void deleteByRoomId(@Param("roomId") UUID roomId);
}

