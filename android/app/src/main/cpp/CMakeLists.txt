cmake_minimum_required(VERSION 3.22.1)
project(dictado LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)

# whisper.cpp se descarga en la compilación, fijado a una versión concreta.
include(FetchContent)
set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
# Teléfonos ARM de 2018 en adelante (Cortex-A55/A75 o más nuevos): FP16 y producto punto aceleran mucho.
if (ANDROID_ABI STREQUAL "arm64-v8a")
    set(GGML_CPU_ARM_ARCH "armv8.2-a+fp16+dotprod" CACHE STRING "" FORCE)
endif ()

FetchContent_Declare(
        whisper
        GIT_REPOSITORY https://github.com/ggml-org/whisper.cpp.git
        GIT_TAG v1.9.6
        GIT_SHALLOW TRUE
)
FetchContent_MakeAvailable(whisper)

add_library(dictado SHARED dictado_jni.cpp)
target_compile_options(dictado PRIVATE -O3)
target_link_libraries(dictado PRIVATE whisper log)
# Oculta los símbolos de ggml para que no choquen con los de la biblioteca de IA (llama.cpp).
target_link_options(dictado PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL)
