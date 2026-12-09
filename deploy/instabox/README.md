# PulseOps Portfolio Demo on InstaBox (`instabox.sh`)

Run a live, showcase-ready PulseOps environment (Brain Service + Dashboard + PostgreSQL + MCP Server + 2 instrumented Spring Boot demo microservices) on an InstaBox Linux VM with **4 vCPU / 8 GiB RAM / Docker**.

> **Note:** Portfolio demo mode (`./scripts/quick-start.sh --demo`) is strictly opt-in for showcases. It enables `PULSEOPS_DEMO_MODE=true` (one-click `OPERATOR` demo session with `DRY_RUN` remediation) and enables chaos injection **only** on the two demo containers (`demo-orders-service` and `demo-payments-service`). Production defaults remain fail-closed (`PULSEOPS_DEMO_MODE=false`, `pulseops.chaos.enabled=false`).

## 1. First-Time Setup inside your InstaBox Terminal

```sh
git clone https://github.com/yHoney-72/PulseOps.git
cd PulseOps
./scripts/quick-start.sh --demo
```

First build compiles the dashboard + backend + starter Docker images (~2–4 minutes on InstaBox). Once healthy, you will see:
- **Dashboard & Brain API**: `http://127.0.0.1:8084/`
- **demo-orders-service**: `http://127.0.0.1:8089/api/orders/demo-101`
- **demo-payments-service**: `http://127.0.0.1:8090/api/orders/demo-202`

## 2. Open the Dashboard for a Live Demo

- **In your own / recruiter's browser (HTTPS link)**:
  1. Click the **Ports** tab at the top of your InstaBox workspace.
  2. Expose port **`8084`**.
  3. Open the generated `https://...` URL and click **Launch Portfolio Demo**.
- **Inside InstaBox's built-in Chrome**:
  - Open `http://localhost:8084` and click **Launch Portfolio Demo**.

## 3. Freeze & Resume Anytime (`Save snapshot`)

InstaBox VMs pause after idle timeouts. Right after `./scripts/quick-start.sh --demo` finishes cleanly:

1. Click **Save snapshot** in the top-right corner of InstaBox.
2. Whenever you want to demo PulseOps in an interview or portfolio review, resume from that snapshot (or run `./scripts/quick-start.sh --demo --no-build` in 5 seconds if containers stopped) — no Maven/npm rebuild required!

## 4. What to Showcase in 2 Minutes

1. **Services Tab**: Show `demo-orders-service` & `demo-payments-service` auto-registered via `pulseops-spring-boot-starter`, live heap/CPU/thread metrics, and live `/pulseops/logs`.
2. **Operations Tab**: Pick `demo-orders-service` → inject **Latency (4000ms)** or **Error (30%)**, generate traffic (`curl http://127.0.0.1:8089/api/orders/demo-1`), then apply **Flush Cache** / **Throttle** / **Reset**.
3. **Incidents & Action History**: Trigger health failure (`PULSEOPS_CASCADE_DEPENDENCIES=demo-orders-service->demo-payments-service` configured automatically in `--demo`) and show Acknowledge / Resolve / Audit Trail.
