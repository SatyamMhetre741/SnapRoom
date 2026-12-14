<h1 align="center">SnapRoom</h1>

<p align="center">
  <strong>Find your face in the crowd — instantly.</strong>
  <br />
  AI-powered facial routing that delivers <em>your</em> photos from any event, party, or gathering.
</p>

<p align="center">
  <a href="#how-it-works">How It Works</a> · <a href="#quick-start">Quick Start</a> · <a href="#api-reference">API</a> · <a href="#contributing">Contributing</a>
</p>

---

## What is SnapRoom?

Ever been to a wedding, party, or team outing and spent hours scrolling through hundreds of photos to find the ones with *you* in them? **SnapRoom solves this.**

A host creates a **Room**, shares an invite link or QR code, and guests request access with a quick webcam selfie. Once admitted by the host, SnapRoom's AI detects faces in uploaded event photos, matches them against enrolled members using 512-dimensional facial embeddings, and delivers a personalized **"My photos"** gallery alongside **"All event photos"** with per-photo matching percentages.

### Key Features

| Feature | Description |
|---|---|
| **Rooms & Invite Codes** | Create event rooms and invite guests via shareable link or QR code |
| **Host Access Approval** | Guests request room access with a selfie and hosts admit or reject requests live |
| **Webcam Face Enrollment** | One-click selfie enrollment — raw images are discarded immediately after vector extraction |
| **Direct-to-Cloud Upload** | Photos upload directly to S3-compatible storage via presigned URLs (zero backend bottleneck) |
| **AI Face Matching** | InsightFace `buffalo_l` extracts 512-D ArcFace embeddings; pgvector cosine similarity matches faces at >= 0.40 threshold |
| **My Photos & All Event Photos** | View matched photos in **My photos** and see per-photo match percentages across **All event photos** |
| **Bulk ZIP Download** | Stream-download selected photos or the full gallery as a `.zip` archive |
| **Privacy-First Design** | Enrollment selfies are never stored — only the numerical embedding vector is kept |

---

## How It Works

```mermaid
sequenceDiagram
    participant Host as Host
    participant Guest as Guest
    participant Frontend as React / Next.js
    participant API as Spring Boot API
    participant AI as FastAPI + InsightFace
    participant DB as PostgreSQL + pgvector
    participant S3 as Cloudflare R2 / S3

    Host->>Frontend: Create Room
    Frontend->>API: POST /api/rooms
    API->>DB: Insert room + invite_code (LEADER)
    API-->>Frontend: Room created

    Guest->>Frontend: Join via invite link
    Frontend->>Frontend: Capture webcam selfie (camera stops after capture)
    Frontend->>API: POST /api/rooms/{code}/enroll (selfie)
    API->>AI: POST /extract-faces (image)
    AI-->>API: 512-D face embedding
    API->>DB: Save room_members (PENDING) with embedding
    Note over API: Selfie bytes discarded immediately

    Host->>Frontend: Admit guest in Guest access requests
    Frontend->>API: POST /api/rooms/{id}/join-requests/{memberId}/approve
    API->>DB: Update approval_status = APPROVED

    Host->>Frontend: Upload event photos
    Frontend->>API: POST /api/rooms/{id}/presign-upload
    API-->>Frontend: Presigned PUT URL
    Frontend->>S3: PUT photo directly
    Frontend->>API: POST /api/rooms/{id}/process-photos

    API->>API: @Async background processing
    loop For each photo
        API->>S3: Fetch photo bytes
        API->>AI: POST /extract-faces
        AI-->>API: Face embeddings[]
        API->>DB: Store faces in photo_faces + pgvector match (>= 0.40)
        API->>DB: Upsert photo_user_matches
    end

    Guest->>Frontend: Open "My photos" or "All event photos"
    Frontend->>API: GET /api/rooms/{id}/photos/me & /photos
    API->>DB: Query matches and per-photo similarity scores
    API->>S3: Generate presigned GET URLs
    API-->>Frontend: Photos with URLs and match percentages
```

### The Flow in Plain English

1. **Create a Room** — The host creates an event room and gets a unique invite code and QR link.
2. **Request Access with a Selfie** — Each guest takes a quick webcam selfie (or uploads one); the AI extracts a 512-dimensional face vector, discards the raw selfie immediately, and creates a pending access request.
3. **Admit Guests** — The host reviews pending requests on the room page and admits or rejects guests.
4. **Upload Photos** — The host uploads event photos directly to cloud storage via presigned URLs.
5. **AI Sorts the Photos** — A background worker sends each photo to the InsightFace service, indexes detected faces in `photo_faces`, and runs a cosine similarity search (`>= 0.40`) against enrolled members using `pgvector`.
6. **View & Download** — Each guest sees their matched pictures in **My photos**, sees their match percentage on every processed photo in **All event photos**, and can stream-download selected photos as a ZIP archive.

---

## Architecture

SnapRoom is a monorepo with four core services:

```text
SendMyPics/
├── frontend/                  -> Next.js / React + TypeScript UI             (Port 3000)
├── backend/SnapRoom/SnapRoom/ -> Java 21 + Spring Boot 4.1 Core API         (Port 8080)
├── ai-services/               -> Python 3.11 + FastAPI + InsightFace        (Port 8001)
├── db/                        -> Reference schema, seed SQL, and DB docs
├── infra/                     -> Storage CORS/R2 setup & infra context
├── docs/                      -> Documentation context
├── scripts/                   -> Local PowerShell startup scripts
├── docker-compose.yaml        -> Docker Compose for Postgres, AI, and Backend
├── start-all.bat              -> Windows launcher script
└── README.md
```

### Tech Stack

| Layer | Technology |
|---|---|
| **Frontend** | Next.js 16 (App Router), React 19, TypeScript, Tailwind CSS, Lucide Icons |
| **Backend API** | Java 21, Spring Boot 4.1, Spring Security (JWT), Spring Data JPA, Hibernate Vector, Flyway |
| **AI Service** | Python 3.11, FastAPI, InsightFace (`buffalo_l`), ONNX Runtime (CPU), OpenCV |
| **Database** | PostgreSQL 16, `pgvector` extension, 512-D vector columns |
| **Object Storage** | Cloudflare R2 / AWS S3 / MinIO (S3-compatible) |
| **Infrastructure** | Docker Compose, Uvicorn, Maven |

### Database Schema (Active Backend Tables)

```text
+----------+       +----------------+       +------------+
|  users   |--1:N--|  room_members  |--N:1--|   rooms    |
+----------+       | embedding(512) |       +------------+
     |             | approval_status|             |
     |             +----------------+             |
     |                                            |
     |             +----------------+             |
     +-------------|     photos     |-------------+
                   +----------------+
                     |            |
           +-------------+    +--------------------+
           | photo_faces |    | photo_user_matches |
           | embedding   |    | similarity_score   |
           +-------------+    +--------------------+
```

Core runtime tables: `users`, `rooms`, `room_members` (with `vector(512)` embedding and `approval_status`), `photos`, `photo_faces`, and `photo_user_matches` (with additional queue/audit tables defined in `V1__initial_schema.sql`).

---

## Quick Start

### Prerequisites

- **Docker & Docker Compose v2** — for PostgreSQL (`pgvector`), AI service, and/or Spring Boot backend
- **Java 21** — for running the Spring Boot backend outside Docker
- **Node.js 20+** — for the Next.js frontend
- **Python 3.11** — for running the AI service outside Docker

### 1. Clone & Configure OS Environment Variables

All runtime configuration and secrets must be provided via OS environment variables (for example via your host shell, systemd `EnvironmentFile`, container orchestrator, or secret manager) — no `.env` files are loaded by the application.

```bash
git clone https://github.com/SatyamMhetre741/SnapRoom.git
cd SendMyPics

# Export required OS environment variables before starting services
export POSTGRES_USER=...
export POSTGRES_PASSWORD=...
export POSTGRES_DB=...
export JWT_SECRET=... # At least 32 bytes (256 bits)
export STORAGE_ENDPOINT=https://<account_id>.r2.cloudflarestorage.com
export STORAGE_BUCKET_NAME=...
export R2_ACCESS_KEY_ID=...
export R2_SECRET_ACCESS_KEY=...
export CORS_ALLOWED_ORIGINS=https://your-frontend-domain.com
export NEXT_PUBLIC_API_BASE_URL=https://api.your-frontend-domain.com/api
```

### 2. Start the Infrastructure

```bash
# Start PostgreSQL (pgvector), AI service, and Spring Boot backend
docker compose up -d --build
```

This starts:

| Service | Port / Scope | Description |
|---|---|---|
| PostgreSQL | `127.0.0.1:5433` (host-local) | Database with `pgvector` extension |
| AI Service | Internal Compose network (`8001`) | InsightFace face extraction API |
| Spring Boot | `0.0.0.0:8080` (`SERVER_PORT`) | Core REST API |

*(For standalone backend execution without Docker Compose, also set `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD`, and `AI_SERVICE_URL` in the OS environment.)*

### 3. Build & Start the Frontend

```bash
cd frontend
npm install
npm run build
npm run start
```

`NEXT_PUBLIC_API_BASE_URL` must be present in the OS environment at `npm run build` time so Next.js embeds the production API URL into the client bundle.

### 4. Configure Object Storage

SnapRoom uses S3-compatible object storage for photos. Set up one of:

- **Cloudflare R2** (recommended for production — zero egress fees)
- **AWS S3**
- **MinIO** (self-hosted S3-compatible storage)

Apply the CORS policy from [infra/storage/cors-policy.json](infra/storage/cors-policy.json) to your bucket to allow presigned `PUT` and `GET` requests from the browser. See [infra/storage/r2-setup.md](infra/storage/r2-setup.md) for step-by-step R2 setup.

### Required & Optional OS Environment Variables

| Variable | Scope | Description |
|---|---|---|
| `POSTGRES_USER` / `POSTGRES_PASSWORD` / `POSTGRES_DB` | Postgres / Compose | PostgreSQL database credentials (required in Compose) |
| `SPRING_DATASOURCE_URL` / `USERNAME` / `PASSWORD` | Backend | PostgreSQL JDBC connection (auto-wired from `POSTGRES_*` in Compose) |
| `JWT_SECRET` | Backend | Secret key (>= 32 bytes / 256 bits) for signing JWT tokens (required) |
| `JWT_EXPIRATION_MS` | Backend | JWT lifetime in milliseconds (default: `604800000`) |
| `AI_SERVICE_URL` | Backend | Internal URL to FastAPI AI service (auto-wired to `http://ai-service:8001` in Compose) |
| `STORAGE_ENDPOINT` / `R2_ENDPOINT` / `R2_ACCOUNT_ID` | Backend | S3/R2 endpoint URL or Cloudflare Account ID |
| `STORAGE_REGION` / `R2_REGION` | Backend | Storage region (default: `auto` for R2) |
| `STORAGE_BUCKET_NAME` / `R2_BUCKET_NAME` | Backend | Object storage bucket name (required) |
| `R2_ACCESS_KEY_ID` / `R2_SECRET_ACCESS_KEY` | Backend | S3/R2 API credentials (`AWS_ACCESS_KEY_ID` / `AWS_SECRET_ACCESS_KEY` also supported; required) |
| `CORS_ALLOWED_ORIGINS` | Backend | Comma-separated allowed frontend origins/patterns for CORS (e.g. `https://app.example.com`) |
| `INSIGHTFACE_MODEL` / `EXECUTION_PROVIDER` / `DET_THRESH` | AI Service | InsightFace model pack (`buffalo_l`), ONNX provider (`CPUExecutionProvider`), detection threshold (`0.5`) |
| `NEXT_PUBLIC_API_BASE_URL` | Frontend | Backend API base URL baked into Next.js at build time (required) |

---

## API Reference

### Authentication & Health

| Method | Endpoint | Description |
|---|---|---|
| `POST` | `/api/auth/register` | Register a new user |
| `POST` | `/api/auth/login` | Login and receive JWT token |
| `GET` | `/api/auth/me` | Get authenticated user details |
| `GET` | `/api/health` | Backend health, pgvector, and R2 status check |

### Rooms & Access Requests

| Method | Endpoint | Description |
|---|---|---|
| `POST` | `/api/rooms` | Create a new room (caller becomes `LEADER`) |
| `GET` | `/api/rooms` | List active rooms for the authenticated user |
| `GET` | `/api/rooms/{roomId}` | Get room details (approved members and leader) |
| `GET` | `/api/rooms/invite/{inviteCode}` | Resolve room info by invite code |
| `POST` | `/api/rooms/{inviteCode}/enroll` | Submit selfie to enroll (`PENDING` for guests, `APPROVED` for leader) |
| `GET` | `/api/rooms/{roomId}/join-requests` | List pending access requests (host only) |
| `POST` | `/api/rooms/{roomId}/join-requests/{memberId}/approve` | Admit a pending guest (host only) |
| `POST` | `/api/rooms/{roomId}/join-requests/{memberId}/reject` | Reject a pending guest (host only) |
| `DELETE` | `/api/rooms/{roomId}` | Delete a room and purge stored photos (host only) |

### Photos

| Method | Endpoint | Description |
|---|---|---|
| `POST` | `/api/rooms/{roomId}/presign-upload` | Get a presigned `PUT` URL for direct photo upload |
| `POST` | `/api/rooms/{roomId}/process-photos` | Trigger async face matching (returns `202 Accepted`) |
| `GET` | `/api/rooms/{roomId}/status` | Poll photo processing counts |
| `GET` | `/api/rooms/{roomId}/photos/me` | Get photos matched to the authenticated user |
| `GET` | `/api/rooms/{roomId}/photos` | Get all photos in the room with user match scores |
| `POST` | `/api/rooms/{roomId}/download-zip` | Stream-download selected photos as a ZIP archive |

### AI Service (Internal)

| Method | Endpoint | Description |
|---|---|---|
| `GET` | `/health` | Health check |
| `POST` | `/extract-faces` | Extract face embeddings from a multipart image upload (`file`) |
| `POST` | `/extract-faces/raw` | Extract face embeddings from raw image bytes |

> **Note:** The AI service is internal-only and should never be exposed publicly in production.

---

## Privacy & Security

- **Enrollment selfies are never stored.** Only the 512-dimensional numerical embedding vector is persisted — the raw image bytes are discarded immediately after extraction.
- **JWT-based authentication** secures all `/api/**` endpoints (except `/api/auth/**`, `/api/rooms/invite/**`, and `/api/health`).
- **Host approval gate** requires guests to be admitted by the room leader before viewing or downloading room photos.
- **Presigned URLs** ensure photos upload directly to cloud storage without passing through the application server.
- **The AI service has no authentication layer** and must only be reachable by the backend over the internal network.
- **Room-scoped data isolation** — face matching is performed strictly within a single room.

---

## Development

### Running Tests & Checks

```bash
# Backend (JUnit 5 + MockMvc)
cd backend/SnapRoom/SnapRoom
./mvnw test            # On Windows PowerShell: .\mvnw.cmd test

# Frontend lint & typecheck
cd frontend
npm run lint
npx tsc --noEmit

# AI Service (pytest)
cd ai-services
pip install -r requirements.txt
pytest -v
```

### Deployment Notes

- For small-scale deployment, run **PostgreSQL (`pgvector`), AI service, Spring Boot backend, and Next.js frontend** on a single **4–8 GB RAM Linux VPS / EC2 (`t3.medium` or `t3.large`)** behind an HTTPS reverse proxy (Caddy or Nginx).
- **HTTPS is required** in production because browsers block webcam `getUserMedia` access on non-localhost HTTP origins.
- Do not expose ports `5432`/`5433` (PostgreSQL) or `8001` (AI service) publicly, and remove `--reload` from the AI service command in production.

---

## Contributing

Contributions are welcome. Here's how to get started:

1. **Fork** the repository
2. **Create a feature branch** (`git checkout -b feature/amazing-feature`)
3. **Commit your changes** (`git commit -m 'Add amazing feature'`)
4. **Push to the branch** (`git push origin feature/amazing-feature`)
5. **Open a Pull Request**

Please make sure to update the relevant documentation if you modify database tables, REST endpoints, or environment variables.

---

## License

This project is licensed under the **Apache License 2.0** — see the [LICENSE](LICENSE) file for details.

---

<p align="center">
  Built with Spring Boot, FastAPI, InsightFace, pgvector, and Next.js
</p>
