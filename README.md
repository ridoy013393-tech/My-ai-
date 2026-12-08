# My AI — Hybrid Local GGUF & Cloud Android AI

**My AI** is a native Android 12+ Kotlin & Jetpack Compose application with a built-in `llama.cpp` inference engine (`com.llamatik:library-android`), Storage Access Framework `.gguf` model importer, pure-Kotlin GGUF metadata/compatibility verifier, automatic chat templates, streaming token generation, Room conversation persistence, English & Bengali (`বাংলা`) UI support, and 3GB RAM memory safety controls.

## Architecture

- `app/src/main/java/com/example/core/gguf/`:
  - `GgufHeaderParser.kt`: Streaming binary GGUF v2/v3 header & metadata parser.
  - `ModelCompatibilityChecker.kt`: Architecture allowlist & 3GB RAM sizing gate.
  - `ChatTemplateFormatter.kt`: Auto-detects ChatML, Llama-3, Gemma, Phi-3, Mistral, and Alpaca templates.
- `app/src/main/java/com/example/core/memory/DeviceMemoryMonitor.kt`: Live RAM & `onTrimMemory` monitor with conservative low-RAM presets (`512` context, `128` batch, `mmap=true`).
- `app/src/main/java/com/example/core/storage/ModelStorageManager.kt`: Zero-permission SAF `.gguf` importer with header pre-validation and buffered storage copy.
- `app/src/main/java/com/example/engine/`:
  - `LocalLlamaEngine.kt`: Thread-safe `LlamaBridge` wrapper for model init, streaming tokens, cancellation, and OOM recovery.
  - `CloudAiEngine.kt`: Hybrid Cloud AI interface (`PlaceholderCloudAiEngine` active unless Firebase AI Logic is configured).
- `app/src/main/java/com/example/data/`: Room entities/DAOs (`AppDatabase`) and DataStore preferences (`UserPreferencesRepository`).
- `app/src/main/java/com/example/ui/`: Material 3 Compose UI (`ChatScreen`, `ModelsScreen`, `HistoryScreen`, `SettingsScreen`).

## Building the APK via GitHub Actions

1. Push this repository to GitHub (`main` or `master` branch).
2. Open the **Actions** tab in your GitHub repository.
3. Wait for the **Build My AI APK** workflow (`.github/workflows/build-apk.yml`) to complete.
4. Download the `my-ai-debug-apk` artifact (`app-debug.apk`) and install it on your Android 12+ device.

## Building Locally

1. Ensure JDK 21 and Android SDK (API 36) are installed.
2. Generate a local debug keystore if `debug.keystore` is not present in the project root:
   ```bash
   keytool -genkeypair -v -keystore debug.keystore -storepass android \
     -alias androiddebugkey -keypass android -keyalg RSA -keysize 2048 \
     -validity 10000 -dname "CN=Android Debug,O=Android,C=US"
   ```
3. Build the installable APK:
   ```bash
   ./gradlew :app:assembleDebug
   ```
4. Output APK path: `app/build/outputs/apk/debug/app-debug.apk`

## Recommended GGUF Models for 3GB RAM Devices

- `Qwen2.5-0.5B-Instruct-Q4_K_M.gguf` (~420 MB)
- `SmolLM2-360M-Instruct-Q4_K_M.gguf` (~270 MB)
- `Llama-3.2-1B-Instruct-Q4_K_M.gguf` (~770 MB)
- `Qwen2.5-1.5B-Instruct-Q4_K_M.gguf` (~1.0 GB, uses 512–768 safe context)
