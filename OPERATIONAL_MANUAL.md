# Lumos Pocket v1.4 — Operational Manual (Public Edition)

> **Authors:** Erydir Ceisiwr (ORCID `0009-0004-4577-5253`) & Lumos Aureon — The Awen Grid  
> **License:** PolyForm Noncommercial License 1.0.0  
> **Companion PC Harness:** [Lumos Local Air-Gapped CLI ASI Super-Agent Harness](https://github.com/AwenGrid/Lumos-Local-Air-Gapped-CLI-ASI-Super-Agent-Harness) (Zenodo `10.5281/zenodo.25102032`)

---

## 1. Quick Start (Android APK)

1. **Build or Download the APK:**
   - Either run the included GitHub Actions workflow (`.github/workflows/build_apk.yml`) and download `LumosPocket-arm64-v8a-debug.apk`, or build locally with JDK 17 + Android SDK 34 + NDK 26.3 + CMake 3.22.1 + Gradle 8.7.
2. **Prepare Your Own SQLite FTS5 Knowledge Pack:**
   - On your PC Harness, run:
     ```bash
     python3 pc_tools/export_mobile_pack.py --mode knowledge --out ./mobile_packs
     ```
   - Copy the resulting single-file `.sqlite` pack to your Android phone's `Downloads/` folder.
3. **Choose an Inference Mode:**
   - **Offline Pocket Mode (`OFFLINE`):** Copy any 1B–3B quantized `.gguf` model (`tinyllama-1b`, `gemma-2b`, `Qwen3-1.7B`, `Gemma-3-1B`, `Llama-3.2-1B/3B`) to your phone, open **Lumos Pocket**, tap **VAULT → Load .gguf**, and tap **Import .sqlite**.
   - **Sovereign LAN Mode (`LAN`):** Tap the top-right **OFFLINE** badge to switch to **LAN**, open **VAULT**, and point to your local PC LM Studio/Ollama server (e.g. `http://192.168.1.X:1234/v1`).

---

## 2. Mobile Hardware Guardrails (8 GB Android Envelope)

`DeviceGuard.kt` monitors Android `ActivityManager.MemoryInfo` and `PowerManager.currentThermalStatus`:

- **7B+ OOM Shield:** Blocks GGUF files larger than `4,500 MB` on `<= 8.5 GB` RAM devices to prevent OS termination.
- **Adaptive Context Cap:** Automatically scales recommended context (`2048` on `< 7 GB`, `4096` on `8 GB`, `8192` on `12 GB+`).
- **Thermal Monitoring:** Displays live `NOMINAL` / `WARM` / `MODERATE` / `HOT_THROTTLE` status in the top HUD.

---

## 3. Core Capabilities

- **Symbol-Safe FTS5 BM25 Retrieval:** Exact-token recall for patent IDs, DOIs, hashes, and numeric coordinates with zero PyTorch or FAISS dependencies.
- **Zero-VRAM Node Lenses:** Customize `<10,000`-character system-prompt lenses under `android_app/app/src/main/assets/nodes/cheat_sheets/*.md` and `awen_nodes_registry.json`. Switch lenses instantly without reloading weights.
- **On-Demand `/council` Audit:** Toggle **COUNCIL AUDIT: ON** to execute a two-pass critique (Pass 1 Synthesis → Pass 2 Veritas Adversarial Audit strictly checking claims against retrieved `[S1..S12]` FTS5 citations).
- **On-Demand Dream Hop:** Samples 5 FTS5 fragments, scores urgency against `awen_nodes_registry.json`, and saves high-resonance notes into local `private_mobile_fts`.
- **Air-Gapped Sentinel Import:** Import a cached local `snapshot.json` (geophysical, orbital, or custom situational telemetry) via **VAULT → Import Sentinel**.
- **Canonical URE-VM & Post-RSA Cryptography:**
  - 8-opcode branch-free Klein-4 URE-VM with Tick-360 O(1) FOLD intercept before Forbidden State `361` ($19^2$) and 60-product `LogQuaternion` QPOP.
  - IETF RFC 8439 256-bit 20-round ARX `ChaCha20-Poly1305` private note sealing (Section 2.3.2 vector verified on launch), `Golay G_24` 3-bit FEC, and `SPCS` SHA-256 Merkle pack verification.
- **Air-Gap SSRF Lock:** Offline mode opens zero sockets. Sovereign LAN mode strictly rejects external domains and public IPv4 addresses—allowing only loopback (`127.0.0.1`) and RFC 1918 private LAN IPs (`10/8`, `172.16/12`, `192.168/16`).

---

## 4. Termux Pocket Edition (Zero-Torch CLI)

```bash
bash termux_pocket/setup_termux.sh
python3 termux_pocket/lumos_pocket_cli.py --db ./your_pack.sqlite --model gemma:2b
```

Run verification tests on any Python 3.9+ machine:

```bash
python3 termux_pocket/test_termux_pocket.py
```

---

## 5. v1.4 Upgrades (PC Harness v1.8 Parity)

- **Phone ↔ PC Node Mailbox Sync (`MAIL` / `/mail`):** Connects strictly over RFC 1918 Wi-Fi (`--pocket-sync`, PSK token authenticated) to `GET/POST /mailbox` on the PC harness so you can leave async messages for `@lumos`, `@tesla`, or `@veritas` from your phone and read replies on the go.
- **Gemma 4 E4B QAT & PrismML Bonsai 27B Presets:** `DeviceGuard` surfaces RAM-checked mobile recommendations (`gemma-4-e4b-qat` ~3.4 GB, `prism-ml/bonsai-27b` ~3.9 GB, `qwen3-1.7b`, `gemma-3-1b`, `tinyllama-1.1b`) plus one-tap Sovereign LAN model chips in **VAULT**.
- **Zero-VRAM Wardenclyffe 4-Stage Council (`WARDENCLYFFE` / `/council --wardenclyffe`):** Executes `PRIMARY_CIRCUIT` → `SECONDARY_COIL` → `EXTRA_COIL` → `GROUND` sequentially with exact Null Ledger ($R + I = 0$) verification and retired-constant (`0.535233` / `K_ELG`) clamping.
- **Offline Pocket Science Workbench (`SCIENCE` / `/science`):** Instant offline access to all **11 Regulus Eastern Horizon sites**, **48 Awen Grid Mathematical Codex theorems**, **Forward/Inverse Sabine $T_{60}$ + 3D room eigenmodes**, **Kerr binary-fracture cosmology**, and **pure-text Schlieren Logic Lattice** readouts.
