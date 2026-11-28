import requests
import numpy as np

AI_URL = "http://localhost:8001/extract-faces"

def get_face_embedding(photo_path):
    with open(photo_path, "rb") as f:
        resp = requests.post(AI_URL, files={"file": f})
    data = resp.json()
    if data["face_count"] == 0:
        raise ValueError(f"No face detected in {photo_path}")
    # Return the first detected face's 512-D embedding
    return np.array(data["faces"][0]["embedding"], dtype=np.float32)

# Test with 2 photos of yourself (or of the same person)
emb1 = get_face_embedding("person_photo_1.jpg")
emb2 = get_face_embedding("person_photo_2.jpeg")

# InsightFace embeddings are L2-normalized (||v|| = 1.0), so cosine similarity is the dot product:
similarity = float(np.dot(emb1, emb2))
print(f"Cosine Similarity: {similarity:.4f}")

if similarity >= 0.50:
    print("MATCH: Backend threshold (0.50) met! Both photos are of the same person.")
else:
    print("NO MATCH: Photos belong to different people or similarity is below 0.50.")