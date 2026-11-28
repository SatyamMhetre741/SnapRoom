package com.snaproom.repository;

import java.util.UUID;

public interface PhotoFaceSimilarityProjection {
    UUID getPhotoId();
    Float getSimilarityScore();
}
