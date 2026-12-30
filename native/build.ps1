# From the project root, after checking out dkaraush/tinyasr at the revision in app/src/main/assets/tinyasr/NOTICE.txt.
param([string]$Source = "build/tinyasr", [string]$Ndk = $env:ANDROID_NDK_HOME)
$ErrorActionPreference = 'Stop'
$targets = @(
    @('arm64-v8a','aarch64-linux-android'),
    @('armeabi-v7a','armv7-linux-androideabi'),
    @('x86_64','x86_64-linux-android'),
    @('x86','i686-linux-android')
)
$originalFlags = $env:RUSTFLAGS
try {
    foreach ($pair in $targets) {
        $abi,$target = $pair
        $env:RUSTFLAGS = if ($abi -eq 'armeabi-v7a') { '-C target-feature=+neon' } else { '' }
        cargo build --manifest-path "$Source/Cargo.toml" --release --features c-api --target $target
        if ($LASTEXITCODE) { throw "Rust build failed for $abi" }
        $out = "app/src/main/jniLibs/$abi"
        New-Item -ItemType Directory -Force $out | Out-Null
        & "$Ndk/toolchains/llvm/prebuilt/windows-x86_64/bin/clang.exe" "--target=${target}24" -O3 -shared -fPIC -I "$Source/include" native/tiny_jni.c "$Source/target/$target/release/libtinyasr.a" "-Wl,--exclude-libs,ALL" "-Wl,-z,max-page-size=16384" "-Wl,--no-undefined" "-Wl,-soname,libclassify_asr.so" -s -llog -lm -ldl -o "$out/libclassify_asr.so"
        if ($LASTEXITCODE) { throw "Link failed for $abi" }
    }
} finally { $env:RUSTFLAGS = $originalFlags }
