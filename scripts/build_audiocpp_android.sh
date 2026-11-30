#!/usr/bin/env bash
# Reconstruye app/src/main/jniLibs/arm64-v8a/libaudiocpp_cli.so (el motor de audio.cpp que usan Dettato y Stable Audio).
# Es el ejecutable `audiocpp_cli` de https://github.com/0xShug0/audio.cpp (Apache-2.0) compilado para Android arm64 solo con CPU,
# sin OpenMP (sin libomp.so) y con páginas de 16 KB (obligatorio para Google Play con targetSdk 35).
#
# Requisitos: Android NDK 28.x y CMake 3.22+ con Ninja (los del SDK de Android Studio sirven). En Windows, usar Git Bash.
# Uso:  NDK=/ruta/al/ndk/28.2.13676358 CMAKE_BIN=/ruta/al/sdk/cmake/3.22.1/bin ./scripts/build_audiocpp_android.sh
set -euo pipefail

: "${NDK:?define NDK con la ruta del NDK 28}"
: "${CMAKE_BIN:?define CMAKE_BIN con la carpeta que contiene cmake y ninja}"
COMMIT="${AUDIOCPP_COMMIT:-dbbf1c35e602426c2a6809e6c0d21ebfc1975410}"   # el commit con el que se probó
WORK="${WORK:-$(mktemp -d)}"          # ruta CORTA: en Windows las rutas largas rompen la compilación
OUT="$(cd "$(dirname "$0")/.." && pwd)/app/src/main/jniLibs/arm64-v8a"

git clone https://github.com/0xShug0/audio.cpp.git "$WORK/src"
git -C "$WORK/src" checkout "$COMMIT"

PATH="$CMAKE_BIN:$PATH" cmake -S "$WORK/src" -B "$WORK/b" -G Ninja \
  -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-28 -DCMAKE_BUILD_TYPE=Release \
  -DENGINE_ENABLE_OPENMP=OFF -DGGML_OPENMP=OFF -DENGINE_ENABLE_NATIVE_CPU=OFF \
  -DGGML_CPU_ARM_ARCH=armv8.6-a+fp16+dotprod+i8mm \
  -DAUDIOCPP_MODEL_SET=custom -DAUDIOCPP_MODELS=stable_audio,dettato \
  -DCMAKE_EXE_LINKER_FLAGS="-llog -Wl,-z,max-page-size=16384" \
  -DCMAKE_SHARED_LINKER_FLAGS="-llog -Wl,-z,max-page-size=16384"
PATH="$CMAKE_BIN:$PATH" cmake --build "$WORK/b" --target audiocpp_cli -j 8

STRIP="$(ls "$NDK"/toolchains/llvm/prebuilt/*/bin/llvm-strip*)"
mkdir -p "$OUT"
"$STRIP" -o "$OUT/libaudiocpp_cli.so" "$WORK/b/bin/audiocpp_cli"
ls -l "$OUT/libaudiocpp_cli.so"
echo "Hecho. Borra $WORK cuando no lo necesites."
