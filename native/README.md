# Offline Persian transcription

Normal Gradle builds use the four checked-in Android libraries and two gzip-compressed model assets. No model download, Rust installation or API key is needed for an APK build.

To reproduce the JNI libraries on Windows, install Rust with the four Android targets listed in `build.ps1` and Android NDK 28.2.13676358. Run the following from the project root using PowerShell 7 and an empty source directory.

```powershell
git clone --filter=blob:none --no-checkout https://github.com/dkaraush/tinyasr.git build/tinyasr
git -C build/tinyasr checkout c2e03f26442ab2e4b9e14c3919a85eede2f86d84 -- Cargo.toml LICENSE include src models/fa.tzf.gz models/silero_vad.onnx.gz
./native/build.ps1 -Source build/tinyasr -Ndk $env:ANDROID_NDK_HOME
```

The following upstream files are copied unchanged under `app/src/main/assets/tinyasr`.

| Upstream | Asset | SHA-256 |
| --- | --- | --- |
| models/fa.tzf.gz | fa.bin | aaec798b1752cac92070a21f76ade1eb5773d118990345006f92891978a81514 |
| models/silero_vad.onnx.gz | vad.bin | 4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13 |

See [NOTICE](../app/src/main/assets/tinyasr/NOTICE.txt) and the Apache and MIT licenses alongside the assets. The versioned extraction path in TinyAsr.kt should change whenever either model changes. Native code uses the upstream low-CPU streaming session with a single Persian language and two inference threads. Captured audio is mono PCM16 at 16 kHz.
