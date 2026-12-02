cmake_minimum_required(VERSION 3.22.1)

project(loom_kleidiai_jni LANGUAGES C CXX ASM)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

if(NOT DEFINED LLAMA_SRC)
    message(FATAL_ERROR "LLAMA_SRC must point to the llama.cpp source tree")
endif()

set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON ON CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL OFF CACHE BOOL "" FORCE)
set(GGML_CPU_ALL_VARIANTS OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)

if(ANDROID_ABI STREQUAL "arm64-v8a")
    set(GGML_SYSTEM_ARCH "ARM" CACHE STRING "" FORCE)
    set(GGML_CPU_KLEIDIAI ON CACHE BOOL "" FORCE)
elseif(ANDROID_ABI STREQUAL "x86_64")
    set(GGML_SYSTEM_ARCH "x86" CACHE STRING "" FORCE)
    set(GGML_CPU_KLEIDIAI OFF CACHE BOOL "" FORCE)
else()
    message(FATAL_ERROR "Unsupported ANDROID_ABI: ${ANDROID_ABI}")
endif()

add_subdirectory(${LLAMA_SRC} build-llama EXCLUDE_FROM_ALL)

add_library(loom_kleidiai_jni SHARED
    loom_kleidiai_jni.cpp
)

target_compile_definitions(loom_kleidiai_jni PRIVATE
    $<$<BOOL:${GGML_CPU_KLEIDIAI}>:GGML_USE_CPU_KLEIDIAI>
    $<$<BOOL:${GGML_CPU_KLEIDIAI}>:LOOM_KLEIDIAI_ENABLED=1>
    $<$<NOT:$<BOOL:${GGML_CPU_KLEIDIAI}>>:LOOM_KLEIDIAI_ENABLED=0>
)

target_compile_options(loom_kleidiai_jni PRIVATE
    -O3
    -fvisibility=hidden
    -fvisibility-inlines-hidden
)

target_include_directories(loom_kleidiai_jni PRIVATE
    ${LLAMA_SRC}
    ${LLAMA_SRC}/common
    ${LLAMA_SRC}/include
    ${LLAMA_SRC}/ggml/include
    ${LLAMA_SRC}/ggml/src
)

target_link_options(loom_kleidiai_jni PRIVATE
    -Wl,-Bsymbolic
    -Wl,--exclude-libs,ALL
    -Wl,--gc-sections
)

target_link_libraries(loom_kleidiai_jni PRIVATE
    llama
    llama-common
    android
    log
)
