# HAN ATS — React Frontend

A standalone **React (Vite)** frontend that reproduces the legacy vanilla-JS SPA
**pixel-for-pixel** (it reuses the exact same `styles.css`) with the **same flow**.
It was built against the legacy FastAPI backend and is being migrated, area by
area, to the Java microservices in [`../services`](../services). Migrated areas
call the Java services; the rest still expect the Python API. See the
[root README](../README.md#migration-status-python--java) for the current status.

## Architecture

```
src/
  lib/          api client, storage, constants, formatting, downloads, qa parser, event bus
  state/        React context: Auth (RBAC), Theme, Toast, Modal
  hooks/        useAsync (data loading)
  components/
    ui/         Badge, Modal, form fields, StatTile, Meter, primitives
    layout/     Shell, Sidebar (module-driven nav), Topbar, RequireAuth
  pages/        Dashboard, Requirements, Candidates, ProfileAnalysis, Analytics,
                Calendar, Users, Roles, Audit, CandidatePortal, Help, Login
  modals/       Job, AssignRecruiters, JobDetail, CandidateForm, Status,
                CandidateDetail, Salary, MakeOffer, Transfer, AddUser, RoleEdit,
                ChangePassword, Apply, Interview, BulkAssign
```

- **Routing**: `react-router-dom` `HashRouter`, so URLs match the legacy app (`#/dashboard`, `#/candidates`, …).
- **RBAC**: `AuthContext` loads `/users/me` (role, permissions, modules); the sidebar
  and page actions are gated exactly like the backend enforces — configurable via the Roles page.
- **API**: relative `/api/v1` — same-origin behind nginx (prod) and the Vite proxy (dev), so no CORS. Auth is an HttpOnly cookie set at login; unsafe requests also send the CSRF token (`lib/api.js`). A 401 triggers one silent `/auth/refresh` and a replay.

### Talking to the Java services

The services do not share one response envelope: auth-service returns bare
bodies, the others mostly `{ status, message, data }`. Use the helpers in
`src/lib/api.js` instead of reading `r.data` directly:

- `unwrap(r)` returns `r.data` for an enveloped body, otherwise the body itself.
- `toUserOptions(r)` normalizes auth-service's recruiter/hiring-manager picker
  body to `{ options, matched_department }`, mirroring `active` into
  `is_active`.

Role names (`auth.role`, `userType`) are auth-service's canonical uppercase
built-ins: `SYSTEM_ADMIN`, `MANAGEMENT`, `HR_MANAGER`, `RECRUITER`,
`HIRING_MANAGER`, `INTERVIEW_PANELIST`. Compare against those exact strings
(see `MGMT_ROLES` in `state/AuthContext.jsx`). Prefer permission checks
(`auth.has(...)`) where the backend gates on a permission.

Java request and response fields are **camelCase** (`currentCtc`, `userType`,
`roleLabel`, `hiringManagerUserId`, ...). Java ignores unknown request keys,
so a snake_case key is dropped silently rather than rejected. Build request
payloads explicitly with the Java names. The service READMEs list the exact
shapes. Known exceptions: the requirements report rows are snake_case, and
`linkedinUrl` is sent and received as `linkedin`.

Things that belong to applications, not candidates, in Java: pipeline
status, the job, and the activity timeline. Screens that only have a
candidate id (CandidateDetailModal, SalaryModal) do not guess an application;
they leave those parts out or mark them "not migrated yet".

## Run with Docker (recommended)

The frontend is built into the API Gateway image and served by the gateway on
the same origin as `/api` (no nginx). From the repository root:

```powershell
docker compose up -d --build
```

Then open **http://localhost:8080/**. After a frontend change, rebuild only the
gateway: `docker compose up -d --build --no-deps api-gateway`. See
[`../docs/DOCKER.md`](../docs/DOCKER.md).

### Legacy production container (nginx)

`Dockerfile` and `nginx.conf` in this directory are the legacy production web
container, used by the legacy backend's own compose project (`../backend`:
`docker compose -p hanats up -d --build web`, http://localhost:8096/). nginx
there proxies all `/api` traffic to the Python `api` container. It is unchanged
and not part of the root Docker stack.

## Run locally (dev)

```bash
npm install
npm run dev        # http://localhost:5173
```

`vite.config.js` has a single proxy rule: every `/api` request goes to the
**Spring Boot API Gateway** (`services/api-gateway`, default
`http://localhost:8080`, override with `VITE_GATEWAY_TARGET`). The gateway routes
it to the owning Java service, to the legacy backend for the public legacy APIs
(careers page, rate-card response), or answers a JSON 404
`ENDPOINT_NOT_MIGRATED`. The app itself only uses relative `/api/v1` URLs, never
a service port; `src/lib/viteProxy.test.js` checks both.

The gateway must be running (`cd ../services/api-gateway && ./mvnw spring-boot:run`,
or `run-all.bat` at the repository root). The full routing table is in the
repository README and `services/api-gateway/README.md`.

Legacy pages that need a logged-in user (settings, search, audit, AI, staff rate
cards, legacy offers) get `ENDPOINT_NOT_MIGRATED`: the legacy backend does not
accept the Java session, and routing them there would log the user out.

The legacy nginx container above is the current legacy production setup and
still sends **all** `/api` traffic to the Python container; it is intentionally
left unchanged. The target production setup has no nginx in the API path: the API
Gateway serves the built app (`npm run build` → `dist/`) itself via
`GATEWAY_FRONTEND_LOCATION`, on the same origin as the API, as the local Docker
stack already does. No hosted deployment exists yet; see
`services/api-gateway/docs/API_GATEWAY_AUDIT.md` §7.

## Tests

```bash
npm test           # vitest + Testing Library (jsdom)
```

Tests mock `api` and assert the Java request/response contracts (camelCase
payloads, bare vs. enveloped bodies). Many include a check that no legacy
snake_case keys are sent.

## Build

```bash
npm run build      # outputs dist/
```

## Recent changes

| Area | Files | Change |
|---|---|---|
| Job assignment | RequirementForm, AssignRecruitersModal | Pickers read auth-service's bare body; edit page loads the bare `GET /jobs/{id}` without router state |
| Pickers and status | BulkAssignModal, TransferModal, StatusModal | Same helpers; StatusModal resolves the hiring manager from `hiringManagerUserId` |
| Requirements report | Reports | Calls job-service `/analytics/requirements-report` |
| Candidate form | CandidateForm | camelCase create/update payload and edit loading (fixes silently dropped CTC, location, notice and offer fields) |
| Roles, logistics | Roles, RoleEditModal, LogisticsForm, `vite.config.js` | New proxy routes; `admin`/`builtin`; camelCase logistics payload and parsed stored submission |
| Admin | Users, AddUserModal, ChangePasswordModal | Bare paged staff list, `roleLabel`/`active`, `userType`, camelCase password fields |
| Candidate screens | TransferModal, CandidateDetailModal, ProfileAnalysis, SalaryModal | `fromRecruiter`/`toRecruiter`, `resumePresent`, job `status`; no candidate-level status, timeline or job lookup |

Still known: ProfileAnalysis job labels read `role` (Java sends `title`);
ProfileAnalysis "save to pipeline" creates no application; the logistics card
in CandidateDetailModal never renders (logistics belong to applications).

## Login credentials

All default accounts have a common password: **`password123`**.
You can sign in using either the **Username** or the associated **Email**.

| Role | Name | Username | Email | Password |
|---|---|---|---|---|
| **Admin / Management** | Admin | `admin` | `admin@gmail.com` | `password123` |
| **HR Administrator** | HR Administrator | `hradmin` | `hradmin@gmail.com` | `password123` |
| **Hiring Manager** | ManagerIT | `itmanager` *(or `hmanager`)* | `itmanager@gmail.com` | `password123` |
| **Recruiter** | Recruiter 1 | `recruiter1` | `recruiter1@gmail.com` | `password123` |
| **Recruiter** | Rahul Sharma | `rahul` | `rahul@gmail.com` | `password123` |
| **Recruiter** | Sneha Patel | `sneha` | `sneha@gmail.com` | `password123` |
| **Recruiter** | Priya | `priya` | `priya.recruiter@gmail.com` | `password123` |
| **Interviewer** | Ivan Interviewer | `ivan` | `ivan@gmail.com` | `password123` |
| **Candidate** | Priya | `priya@gmail.com` | `priya@gmail.com` | `password123` |
| **Candidate** | Test User | `test@gmail.com` | `test@gmail.com` | `password123` |
| **Candidate** | Divya Shree M | `divyashreem.official@gmail.com` | `divyashreem.official@gmail.com` | `password123` |
