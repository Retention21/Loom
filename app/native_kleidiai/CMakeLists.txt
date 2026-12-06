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
set(LLAMA_BUILD_MTMD ON CACHE BOOL "" FORCE)
set(MTMD_VIDEO OFF CACHE BOOL "" FORCE)

option(LOOM_ENABLE_VULKAN "Enable ggml-vulkan GPU backend alongside ARM KleidiAI CPU" ON)

if(ANDROID_ABI STREQUAL "arm64-v8a")
    set(GGML_SYSTEM_ARCH "ARM" CACHE STRING "" FORCE)
    set(GGML_CPU_KLEIDIAI ON CACHE BOOL "" FORCE)
elseif(ANDROID_ABI STREQUAL "x86_64")
    set(GGML_SYSTEM_ARCH "x86" CACHE STRING "" FORCE)
    set(GGML_CPU_KLEIDIAI OFF CACHE BOOL "" FORCE)
else()
    message(FATAL_ERROR "Unsupported ANDROID_ABI: ${ANDROID_ABI}")
endif()

set(LOOM_VULKAN_ACTIVE OFF)
if(LOOM_ENABLE_VULKAN AND ANDROID_ABI STREQUAL "arm64-v8a")
    if(NOT DEFINED Vulkan_GLSLC_EXECUTABLE OR NOT EXISTS "${Vulkan_GLSLC_EXECUTABLE}")
        set(_loom_ndk_root "")
        if(DEFINED CMAKE_ANDROID_NDK AND EXISTS "${CMAKE_ANDROID_NDK}")
            set(_loom_ndk_root "${CMAKE_ANDROID_NDK}")
        elseif(DEFINED ANDROID_NDK AND EXISTS "${ANDROID_NDK}")
            set(_loom_ndk_root "${ANDROID_NDK}")
        elseif(DEFINED ENV{ANDROID_NDK_HOME} AND EXISTS "$ENV{ANDROID_NDK_HOME}")
            set(_loom_ndk_root "$ENV{ANDROID_NDK_HOME}")
        elseif(DEFINED ENV{ANDROID_NDK} AND EXISTS "$ENV{ANDROID_NDK}")
            set(_loom_ndk_root "$ENV{ANDROID_NDK}")
        endif()

        find_program(Vulkan_GLSLC_EXECUTABLE
            NAMES glslc glslc.exe
            HINTS
                "${_loom_ndk_root}/shader-tools/linux-x86_64"
                "${_loom_ndk_root}/shader-tools/darwin-arm64"
                "${_loom_ndk_root}/shader-tools/darwin-x86_64"
                "${_loom_ndk_root}/shader-tools/windows-x86_64"
        )
    endif()

    if(Vulkan_GLSLC_EXECUTABLE AND EXISTS "${Vulkan_GLSLC_EXECUTABLE}")
        set(GGML_VULKAN ON CACHE BOOL "" FORCE)
        set(LOOM_VULKAN_ACTIVE ON)
        message(STATUS "Loom native_kleidiai: Vulkan GPU enabled (glslc=${Vulkan_GLSLC_EXECUTABLE}) alongside KleidiAI CPU")
    else()
        set(GGML_VULKAN OFF CACHE BOOL "" FORCE)
        message(WARNING "Loom native_kleidiai: LOOM_ENABLE_VULKAN=ON but glslc not found; building KleidiAI CPU only")
    endif()
else()
    set(GGML_VULKAN OFF CACHE BOOL "" FORCE)
endif()

add_subdirectory(${LLAMA_SRC} build-llama EXCLUDE_FROM_ALL)

add_library(loom_kleidiai_jni SHARED
    loom_kleidiai_jni.cpp
)

target_compile_definitions(loom_kleidiai_jni PRIVATE
    $<$<BOOL:${GGML_CPU_KLEIDIAI}>:GGML_USE_CPU_KLEIDIAI>
    $<$<BOOL:${GGML_CPU_KLEIDIAI}>:LOOM_KLEIDIAI_ENABLED=1>
    $<$<NOT:$<BOOL:${GGML_CPU_KLEIDIAI}>>:LOOM_KLEIDIAI_ENABLED=0>
    $<$<BOOL:${LOOM_VULKAN_ACTIVE}>:LOOM_VULKAN_ENABLED=1>
    $<$<NOT:$<BOOL:${LOOM_VULKAN_ACTIVE}>>:LOOM_VULKAN_ENABLED=0>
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
    ${LLAMA_SRC}/tools/mtmd
)

target_link_options(loom_kleidiai_jni PRIVATE
    -Wl,-Bsymbolic
    -Wl,--exclude-libs,ALL
    -Wl,--gc-sections
    -Wl,--icf=safe
)

foreach(_loom_sz_tgt IN ITEMS llama llama-common mtmd ggml-vulkan)
    if(TARGET ${_loom_sz_tgt})
        target_compile_options(${_loom_sz_tgt} PRIVATE
            -Oz
            -fvisibility=hidden
            -fvisibility-inlines-hidden
        )
    endif()
endforeach()

target_link_libraries(loom_kleidiai_jni PRIVATE
    llama
    llama-common
    mtmd
    android
    log
    $<$<BOOL:${LOOM_VULKAN_ACTIVE}>:z>
    $<$<BOOL:${LOOM_VK_SHADERS_LIB}>:${LOOM_VK_SHADERS_LIB}>
)
