package com.snaproom.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class AiServiceClientTest {

    @Test
    @DisplayName("extractFaces returns empty list on null or empty input")
    void testExtractFacesEmptyInput() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://localhost:8001");
        MockRestServiceServer.bindTo(builder).build();
        RestClient restClient = builder.build();
        AiServiceClient client = new AiServiceClient(restClient);

        assertThat(client.extractFaces(null, "selfie.jpg")).isEmpty();
        assertThat(client.extractFaces(new byte[0], "selfie.jpg")).isEmpty();
    }

    @Test
    @DisplayName("extractFaces sends multipart file upload and parses response")
    void testExtractFacesSuccess() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://localhost:8001");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        RestClient restClient = builder.build();

        String mockResponseBody = """
                {
                    "face_count": 1,
                    "faces": [
                        {
                            "confidence": 0.985,
                            "bbox": [10, 20, 100, 120],
                            "embedding": [0.01, -0.02, 0.03]
                        }
                    ]
                }
                """;

        server.expect(requestTo("http://localhost:8001/extract-faces"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Content-Type", startsWith("multipart/form-data")))
                .andExpect(content().string(containsString("name=\"file\"; filename=\"selfie.jpg\"")))
                .andRespond(withSuccess(mockResponseBody, MediaType.APPLICATION_JSON));

        AiServiceClient client = new AiServiceClient(restClient);
        List<AiServiceClient.FaceDetail> faces = client.extractFaces(new byte[]{1, 2, 3, 4}, "selfie.jpg");

        server.verify();

        assertThat(faces).hasSize(1);
        AiServiceClient.FaceDetail face = faces.get(0);
        assertThat(face.confidence()).isEqualTo(0.985f);
        assertThat(face.bbox()).containsExactly(10, 20, 100, 120);
        assertThat(face.embedding()).containsExactly(0.01f, -0.02f, 0.03f);
    }
}
