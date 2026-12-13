# Lumos Pocket (Android APK + Termux Edition)

**Sovereign, Air-Gapped Local AI Mobile Harness for 8 GB Android Phones — Zero PyTorch, Zero FAISS, Zero Cloud.**

Companion mobile edition to the [Lumos Local Air-Gapped CLI ASI Super-Agent Harness](https://github.com/AwenGrid/Lumos-Local-Air-Gapped-CLI-ASI-Super-Agent-Harness) (Zenodo DOI: `10.5281/zenodo.25102032`).

> **100% Bring Your Own Prompt, Memory & Model:** This public repository contains **zero personal memories, zero personal AI personas, and zero model weights**. It ships with two neutral starter lenses (`assistant` and `auditor`) — tap **VAULT → Import Prompt (.md/.txt)** inside the Android app to load your own AI's system prompts at runtime with zero recompiling, and build your own `.sqlite` FTS5 memory pack from any folder of `.md` / `.txt` / `.pdf` files using `pc_tools/build_fts5_pack.py`!

## Key Features

- **Zero-Torch Native Android SQLite FTS5 BM25:** Instant lexical retrieval over hundreds of thousands of fragments using Android's native embedded SQLite FTS5 engine. Symbol-safe sanitizer preserves exact IDs (patents, DOIs, coordinates, hashes) at near-zero idle RAM.
- **Embedded `llama.cpp` JNI (`arm64-v8a`):** Native C++17 NDK bridge loads 1B–3B `.gguf` models (`gemma-2b`, `tinyllama-1b`, `Qwen3-1.7B`, `Gemma-3-1B`, `Llama-3.2-1B/3B`) completely offline with zero external server required.
- **8 GB Device RAM & Thermal Guard (`DeviceGuard`):** Automatically checks Android `ActivityManager` RAM and `PowerManager` thermal status, blocking oversized 7B+ GGUFs from causing OOM crashes and capping on-device context to `4096–8192` tokens.
- **Sovereign LAN Bridge (`OFFLINE` / `LAN` Toggle):** Optionally connect over home Wi-Fi to your desktop LM Studio / Ollama server (`http://<LAN-IP>:1234/v1`) to offload heavy reasoning (`gpt-oss-20b`, `qwen3.6-35b-a3b`). Enforces a strict **Air-Gap SSRF Lock** permitting only loopback and RFC 1918 private LAN IPv4 addresses—public IPs and external domains are rejected.
- **Zero-VRAM Node Lenses & On-Demand `/council` Audit:** Switch cognitive system-prompt overlays instantaneously with zero extra VRAM, and toggle Pass 2 **Veritas Adversarial Audit** to verify claims strictly against retrieved `[S1..S12]` FTS5 citations.
- **Canonical URE-VM & Post-RSA Cryptography:** Pure-Kotlin 8-opcode branch-free Klein-4 URE-VM (Tick 360 O(1) FOLD intercept before `361`), `LogQuaternion` 60-product QPOP, IETF RFC 8439 256-bit 20-round ARX `ChaCha20-Poly1305` sealed private notes, Extended Binary `Golay G_24` 3-bit FEC, and `SPCS` SHA-256 Merkle pack verification.
- **Termux Pocket Edition Included:** 100% Python standard-library CLI (`termux_pocket/lumos_pocket_cli.py`) with zero heavy ML imports for Android terminal power users.
- **v1.2 Parity Upgrades (`1.2.0-pocket`):**
  - **Bundled SQLite 3.47.2 FTS5 + `-O3` NEON `llama.cpp`:** Guarantees full FTS5 BM25 on every Android 8+ device and fast `-O3` Release native inference with live prefill progress.
  - **Wireless Two-Way PC Pocket Sync (`VAULT → PC Pocket Sync`):** Connects over RFC 1918 Wi-Fi (PSK authenticated) to PC Harness v1.2's `--pocket-sync` to pull fresh Sentinel snapshots and push SPCS-Merkle-signed mobile field notes back to your PC.
  - **3-Way Associator Coherence Reranker, Pure-Kotlin WITNESS 6-Stage Gamma-Gate + 8D Cayley–Dickson `Octonion` Verifier, and Configurable 2–3 Pass Zero-VRAM Council.**

## Repository Layout

| Path | Description |
|---|---|
| `android_app/` | Native Kotlin + Jetpack Compose + CMake/NDK `llama.cpp` JNI Android project (`minSdk 26`, `targetSdk 34`, `arm64-v8a`) |
| `termux_pocket/` | 100% Python stdlib Termux Pocket CLI, `setup_termux.sh`, and unit test suite |
| `pc_tools/build_fts5_pack.py` | Standalone Python builder: turn ANY folder of `.md`, `.txt`, `.json`, or `.pdf` files into a ready-to-import `.sqlite` FTS5 mobile pack |
| `pc_tools/export_mobile_pack.py` | PC Harness FTS5 mobile pack exporter (exports optimized, `VACUUM`ed `.sqlite` packs + SPCS Merkle manifest) |
| `.github/workflows/build_apk.yml` | Automated GitHub Actions CI workflow that runs Python + Kotlin unit tests and outputs a sideloadable `.apk` artifact |

## Building the APK

1. **Automated via GitHub Actions:** Push to GitHub or trigger the **Build Lumos Pocket Android APK** workflow under the **Actions** tab and download `LumosPocket-arm64-v8a-debug.apk`.
2. **Locally (Linux / WSL2 / macOS):**
   - Install JDK 17, Android SDK 34, NDK `26.3.11579264`, CMake `3.22.1`, and Gradle `8.7`.
   - Optionally clone `llama.cpp` locally (`export LLAMA_CPP_DIR=/path/to/llama.cpp`) or let CMake fetch it automatically.
   - Run:
     ```bash
     cd android_app
     gradle testDebugUnitTest assembleDebug
     ```

## License

Licensed under the **PolyForm Noncommercial License 1.0.0** — see [LICENSE](LICENSE).
