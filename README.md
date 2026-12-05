# CodeCollab – Real-Time Collaborative Online Code Editor

CodeCollab is a web-based collaborative IDE that enables developers to write, execute, and share code in real time. It combines a multi-language code editor, Docker-based code execution, live collaboration, room chat, and peer-to-peer video/audio communication in one platform.

## Overview

CodeCollab provides an interactive coding environment where developers, students, and interviewers can collaborate on projects, write code, execute programs, and communicate in real time.

### Key Features

- **Secure Authentication:** Login and registration with Spring Security, BCrypt password hashing, and stateless JWT authentication.
- **Multi-Language Editor:** Monaco Editor with syntax highlighting for 20+ programming and markup languages.
- **Project & File Management:** Create empty projects, manage files and nested folders, rename, move, and delete files.
- **Sandboxed Code Execution:** Run Java 21, Python, and C++ code inside isolated Docker containers with resource restrictions.
- **Real-Time Collaboration:** Synchronize code changes, cursor positions, user presence, and room chat using STOMP WebSockets.
- **Video & Audio Calls:** Peer-to-peer communication using WebRTC with camera and microphone controls.
- **Screen Sharing:** Share screens during collaborative coding sessions.
- **Collaborative Rooms:** Create and join coding sessions using unique room codes.
- **Interactive Code Console:** View program output, errors, execution status, and provide standard input.

---

## Repository Structure

```text
CodeCollab/
├── BackEnd/                      # Spring Boot backend
│   ├── src/
│   ├── pom.xml
│   └── Dockerfile
├── FrontEnd/                      # React frontend
│   ├── src/
│   ├── package.json
│   ├── Dockerfile
│   └── nginx.conf
├── docker/                         # Code execution sandbox images
│   ├── java/
│   ├── python/
│   └── cpp/
├── docs/
│   ├── api/                        # Postman API collection
│   ├── database/                    # Database schema and seed data
│   ├── project/                     # Architecture and implementation docs
│   └── screenshots/                  # Application screenshots
├── docker-compose.yml
├── .env.example
├── .gitignore
└── README.md
```

---

## System Architecture

```text
                    ┌────────────────────────────┐
                    │      Browser Client      │
                    │ React + Monaco Editor    │
                    │ WebRTC + STOMP Client   │
                    └─────────────┬───────────┘
                                  │
                   REST APIs / JWT │ WebSocket
                                  │
                    ┌─────────────▼────────────┐
                    │    Spring Boot Backend   │
                    │                         │
                    │  REST Controllers      │
                    │  Security & JWT        │
                    │  Project/File Services │
                    │  Collaboration Service │
                    │  WebSocket Messaging   │
                    │  Code Execution       │
                    └──────┬──────────┬───────┘
                           │          │
                    ┌──────▼─────┐  ┌─▼──────────────────┐
                    │  MySQL 8  │  │ Docker Sandboxes   │
                    │           │  │ Java / Python / C++ │
                    └───────────┘  └────────────────────┘

             WebRTC Media: Peer-to-Peer between participants
```

### Application Flow

1. Users register and log in through the authentication system.
2. Authenticated users create projects and manage files.
3. Code is written and edited using Monaco Editor.
4. Code execution requests are processed by the backend and executed inside Docker sandbox containers.
5. Users create or join collaborative rooms using room codes.
6. Code changes, cursor positions, chat messages, and presence updates are synchronized through WebSockets.
7. Participants communicate through WebRTC audio, video, and screen sharing.

---
## Technology Stack

### Frontend

| Technology | Purpose |
|---|---|
| React 18 | UI development |
| Vite 6 | Development server and build tool |
| Bootstrap 5 | Responsive styling |
| Custom CSS | Dark purple theme and UI styling |
| Monaco Editor | Code editing and syntax highlighting |
| Axios | REST API communication |
| React Router | Client-side navigation |
| React Toastify | Notifications |
| Lucide React | Icons |
| STOMP.js | WebSocket messaging |
| SockJS | WebSocket fallback |
| WebRTC | Peer-to-peer audio, video, and screen sharing |

### Backend

| Technology | Purpose |
|---|---|
| Java 21 | Backend programming language |
| Spring Boot 3 | Backend application framework |
| Spring Security | Authentication and authorization |
| JWT (JJWT) | Stateless authentication |
| BCrypt | Password hashing |
| Spring Data JPA | Database persistence |
| Hibernate | ORM |
| MySQL 8 | Relational database |
| Spring WebSocket | Real-time communication |
| STOMP | Messaging protocol |
| Springdoc OpenAPI | API documentation |
| Maven | Dependency management and build |

### Infrastructure & Tools

- Docker
- Docker Compose
- Nginx
- Git
- GitHub
- Postman


---

## Screenshots

### Dashboard

![CodeCollab Dashboard](docs/screenshots/dashboard.png)

### Multi-Language Code Editor

![CodeCollab Code Editor](docs/screenshots/code-editor.png)

### Real-Time Collaboration

![CodeCollab Collaboration Room](docs/screenshots/collaboration.png)

---



## Code Execution & Security

CodeCollab executes supported programming languages inside Docker containers to isolate execution from the main application.

### Supported Execution Languages

| Language | Runtime |
|---|---|
| Java | Java 21 |
| Python | Python 3.11 |
| C++ | GCC/G++ |

### Sandbox Restrictions

- Network access disabled for execution containers (`--network none`).
- Memory limit of 256 MB.
- CPU limit of 0.5 cores.
- Non-root execution using UID/GID 1000.
- Execution timeout of 10 seconds.
- Standard input support for interactive programs.
- Output and error stream capture.

These restrictions provide a layer of isolation and resource control for executing user-submitted code.

---

## Real-Time Collaboration

CodeCollab uses Spring WebSocket and STOMP messaging to provide real-time collaborative functionality.

| Feature | Description |
|---|---|
| Code Synchronization | Share code changes with room participants |
| Cursor Tracking | View collaborators' cursor positions |
| User Presence | Track users joining and leaving rooms |
| Room Chat | Communicate through live messaging |
| Room Management | Join collaborative sessions using room codes |

SockJS fallback is configured to support environments where native WebSocket connectivity may be unavailable.

---

## WebRTC Communication

The application integrates WebRTC for peer-to-peer communication during collaborative coding sessions.

### Features

- Audio calls
- Video calls
- Microphone mute/unmute
- Camera on/off
- Screen sharing
- Multi-participant video grid
- Incoming call notifications
- Floating Picture-in-Picture call window
- Docked call panel while coding

WebSocket messaging is used for signaling, while WebRTC handles peer-to-peer media connections.

---

## Local Setup & Installation

### Prerequisites

- Java 21 JDK
- Node.js 20 or later
- npm
- MySQL 8
- Docker Desktop (required for sandboxed code execution)

### 1. Clone the Repository

```bash
git clone https://github.com/Gauravchaple/Collaborative-Code-Editor.git
cd Collaborative-Code-Editor
```

> Replace the repository URL above with the final CodeCollab repository URL if you choose a different name when publishing.

### 2. Configure Environment Variables

Create local environment files from the templates.

**Windows PowerShell:**

```powershell
Copy-Item .env.example .env
Copy-Item FrontEnd/.env.example FrontEnd/.env
```

Configure your local database credentials, a valid Base64 `JWT_SECRET` (decoding to at least 32 bytes, e.g., `openssl rand -base64 32` — required with no fallback default), and other required variables.

> Never commit actual credentials or `.env` files.

### 3. Set Up the Database

Ensure MySQL 8 is running, then create the database using the provided SQL scripts.

```bash
mysql -u root -p < docs/database/schema.sql
mysql -u root -p < docs/database/sample-data.sql
```

Enter your MySQL password when prompted.

### 4. Start the Backend

Open PowerShell:

```powershell
cd BackEnd

$env:DB_USERNAME="root"
$env:DB_PASSWORD="your_mysql_password"
$env:JWT_SECRET="<standard-base64-secret-at-least-32-decoded-bytes>"
$env:CORS_ALLOWED_ORIGINS="http://localhost:5173"
# Optional for local API docs only (keep disabled in production):
# $env:SPRING_PROFILES_ACTIVE="dev"

.\mvnw.cmd spring-boot:run
```

Backend API:

```text
http://localhost:8080
```

Swagger UI (available only when the `dev` Spring profile is active):

```text
http://localhost:8080/swagger-ui/index.html
```

### 5. Start the Frontend

Open a new terminal:

```powershell
cd FrontEnd
npm ci
npm run dev
```

Frontend development server:

```text
http://localhost:5173
```

### 6. Run with Docker Compose

From the repository root:

```bash
docker compose up --build
```

To build sandbox images separately, if they are configured under the `sandbox` profile:

```bash
docker compose --profile sandbox build
```

Docker Compose configuration and container builds should be validated in an environment with Docker installed before running the complete application.

---

## Automated Testing & Verification

### Backend Tests

Run the backend test suite:

```powershell
cd BackEnd
.\mvnw.cmd test
```

The project test suite covers authentication, JWT handling, services, projects, file management, collaboration rooms, and code execution.

**Latest recorded verification:**

- Backend (`.\mvnw.cmd test`): 166 tests total — 164 passed, 2 skipped (MySQL integration tests; 0 failures, 0 errors)

### Frontend Tests & Production Build

```powershell
cd FrontEnd
npm ci
npm test
npm run build
```

The frontend suite covers unit tests and Playwright headless Chromium integration checks, and the Vite production build verifies compilation for deployment.

**Latest recorded verification:**

- Frontend (`npm test`): 54 tests passed (0 failed, 0 skipped)
- Production build (`npm run build`): completed successfully

---

## API Documentation

The project includes a Postman collection covering the backend REST API endpoints.

Import the following collection into Postman:

```text
docs/api/codecollab_api_collection.json
```

You can also explore the API through Swagger UI after starting the backend:

```text
http://localhost:8080/swagger-ui/index.html
```

---

## Documentation

Additional project documentation is available in the `docs/` directory.

- **Architecture:** `docs/project/architecture.md`
- **Implementation Status:** `docs/project/implementation-status.md`
- **Database Schema:** `docs/database/schema.sql`
- **Sample Data:** `docs/database/sample-data.sql`
- **API Collection:** `docs/api/codecollab_api_collection.json`

---

## Future Enhancements

Potential future improvements include:

- Cloud deployment and scalable infrastructure
- Persistent collaborative editing improvements
- Advanced execution monitoring
- More programming language runtimes
- Enhanced session and project management
- CI/CD pipeline integration

---

## Author

**Gaurav Chaple**

GitHub: [Gauravchaple](https://github.com/Gauravchaple)

---

