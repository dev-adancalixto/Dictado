cmake_minimum_required(VERSION 3.22.1)
project(dictado_ia LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)

# llama.cpp en su propio módulo: trae su propia copia de ggml, distinta de la de whisper.cpp.
include(FetchContent)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP OFF CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
if (ANDROID_ABI STREQUAL "arm64-v8a")
    set(GGML_CPU_ARM_ARCH "armv8.2-a+fp16+dotprod" CACHE STRING "" FORCE)
endif ()

FetchContent_Declare(
        llama
        GIT_REPOSITORY https://github.com/ggml-org/llama.cpp.git
        GIT_TAG b12800
        GIT_SHALLOW TRUE
)
FetchContent_MakeAvailable(llama)

add_library(dictado_ia SHARED ia_jni.cpp)
target_compile_options(dictado_ia PRIVATE -O3)
target_link_libraries(dictado_ia PRIVATE llama log)
# Oculta los símbolos de ggml para que no choquen con los de la biblioteca de whisper.cpp.
target_link_options(dictado_ia PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL)
