package com.snaproom.service;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.http.client.MultipartBodyBuilder;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.util.Collections;
import java.util.List;
import java.util.Locale;

@Slf4j
@Service
@RequiredArgsConstructor
public class AiServiceClient {

    private final RestClient restClient;

    public record FaceDetail(
            float confidence,
            List<Integer> bbox,
            List<Float> embedding) {
    }

    public record FaceExtractionResponse(
            @JsonProperty("face_count") int faceCount,
            List<FaceDetail> faces) {
    }

    /**
     * Sends image bytes to the internal FastAPI endpoint as a multipart file
     * upload. The FastAPI /extract-faces endpoint expects a form field named
     * "file" containing the image.
     */
    public List<FaceDetail> extractFaces(byte[] imageBytes, String fileName) {
        if (imageBytes == null || imageBytes.length == 0) {
            return Collections.emptyList();
        }

        String safeName = sanitizeFilename(fileName);
        MediaType mediaType = mediaTypeFor(safeName);

        try {
            MultipartBodyBuilder bodyBuilder = new MultipartBodyBuilder();
            bodyBuilder.part("file", new ByteArrayResource(imageBytes) {
                @Override
                public String getFilename() {
                    return safeName;
                }
            }).contentType(mediaType);

            FaceExtractionResponse response = restClient.post()
                    .uri("/extract-faces")
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(bodyBuilder.build())
                    .retrieve()
                    .body(FaceExtractionResponse.class);

            if (response != null && response.faces() != null) {
                return response.faces();
            }
        } catch (Exception e) {
            log.error("Failed to extract faces via AI service: {}", e.getMessage());
            throw new RuntimeException("AI face extraction failed: " + e.getMessage(), e);
        }

        return Collections.emptyList();
    }

    private MediaType mediaTypeFor(String fileName) {
        String lowerName = fileName.toLowerCase(Locale.ROOT);
        if (lowerName.endsWith(".png")) {
            return MediaType.IMAGE_PNG;
        }
        if (lowerName.endsWith(".webp")) {
            return MediaType.parseMediaType("image/webp");
        }
        return MediaType.IMAGE_JPEG;
    }

    private String sanitizeFilename(String fileName) {
        if (fileName == null || fileName.isBlank()) {
            return "image.jpg";
        }
        return fileName.replaceAll("[\\r\\n\\\"]", "_");
    }
}
