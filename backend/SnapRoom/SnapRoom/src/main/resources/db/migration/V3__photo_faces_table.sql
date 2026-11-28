CREATE TABLE IF NOT EXISTS photo_faces (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    photo_id UUID NOT NULL REFERENCES photos(id) ON DELETE CASCADE,
    face_index INTEGER NOT NULL CHECK (face_index >= 0),
    confidence NUMERIC(5,4) NOT NULL CHECK (confidence >= 0.0 AND confidence <= 1.0),
    bbox JSONB NOT NULL,
    embedding vector(512) NOT NULL,
    model_version VARCHAR(64) NOT NULL DEFAULT 'buffalo_l',
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    CONSTRAINT uq_photo_faces_photo_face_index UNIQUE (photo_id, face_index)
);

CREATE INDEX IF NOT EXISTS idx_photo_faces_photo_id ON photo_faces(photo_id);

ALTER TABLE photos
    ADD COLUMN IF NOT EXISTS faces_indexed BOOLEAN NOT NULL DEFAULT FALSE;
