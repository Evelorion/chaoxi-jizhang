cmake_minimum_required(VERSION 3.22.1)

project(llama_jni)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Android 15 16KB page size compliance
set(CMAKE_EXE_LINKER_FLAGS "${CMAKE_EXE_LINKER_FLAGS} -Wl,-z,max-page-size=16384")
set(CMAKE_SHARED_LINKER_FLAGS "${CMAKE_SHARED_LINKER_FLAGS} -Wl,-z,max-page-size=16384")

if(ANDROID_ABI STREQUAL "arm64-v8a")
    set(CMAKE_C_FLAGS "${CMAKE_C_FLAGS} -O3")
    set(CMAKE_CXX_FLAGS "${CMAKE_CXX_FLAGS} -O3")
    # Build all ARM64 SIMD variants (armv8.0 baseline -> dotprod -> fp16 -> i8mm -> sve2 -> sme)
    # and select the fastest supported backend at runtime via getauxval/HWCAP without risking SIGILL.
    set(GGML_BACKEND_DL ON CACHE BOOL "Build ggml backends as dynamic libraries" FORCE)
    set(GGML_CPU_ALL_VARIANTS ON CACHE BOOL "Build all ARM64 CPU backend variants" FORCE)
else()
    set(CMAKE_C_FLAGS "${CMAKE_C_FLAGS} -O3")
    set(CMAKE_CXX_FLAGS "${CMAKE_CXX_FLAGS} -O3")
    set(GGML_BACKEND_DL OFF CACHE BOOL "Static ggml backend registration on non-ARM64" FORCE)
    set(GGML_CPU_ALL_VARIANTS OFF CACHE BOOL "Single CPU backend on non-ARM64" FORCE)
endif()

set(GGML_CPU_AARCH64 ON CACHE BOOL "Enable ARM64 support" FORCE)
set(GGML_CPU_REPACK ON CACHE BOOL "Enable runtime Q4_0/Q4_K weight repacking for ARM SIMD" FORCE)
set(GGML_CPU_KLEIDIAI OFF CACHE BOOL "Disable KleidiAI SME dual-slot RAM bloat & single-thread F16 pack on Android" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "Disable OpenMP on Android to avoid coroutine threadpool crashes" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "Disable llamafile experimental kernels on Android" FORCE)
set(GGML_VULKAN OFF CACHE BOOL "Enable Vulkan GPU backend" FORCE)
set(GGML_STATIC OFF CACHE BOOL "Build as shared library" FORCE)
set(BUILD_SHARED_LIBS ON CACHE BOOL "Build shared libraries" FORCE)

set(LLAMA_BUILD_TESTS OFF CACHE BOOL "Disable tests")
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "Disable examples")
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "Disable server")

add_subdirectory(llama.cpp)

if(ANDROID_ABI STREQUAL "arm64-v8a" AND DEFINED CMAKE_LIBRARY_OUTPUT_DIRECTORY)
    # llama.cpp overrides CMAKE_RUNTIME_OUTPUT_DIRECTORY to ${CMAKE_BINARY_DIR}/bin,
    # which redirects GGML_BACKEND_DL libraries away from AGP's jniLibs packaging folder.
    foreach(_ggml_variant IN ITEMS
        ggml-cpu-android_armv8.0_1
        ggml-cpu-android_armv8.2_1
        ggml-cpu-android_armv8.2_2
        ggml-cpu-android_armv8.6_1
    )
        if(TARGET ${_ggml_variant})
            set_target_properties(${_ggml_variant} PROPERTIES
                LIBRARY_OUTPUT_DIRECTORY "${CMAKE_LIBRARY_OUTPUT_DIRECTORY}"
            )
        endif()
    endforeach()
    # Exclude 128-bit SVE/SME variants from APK jniLibs: Android ARMv9 SoCs (Oryon / Cortex-X4/X925) have
    # 128-bit SVE (same width as NEON), where predicated SVE loops are slower than unrolled NEON i8mm (armv8.6_1).
    foreach(_ggml_skip_variant IN ITEMS
        ggml-cpu-android_armv9.0_1
        ggml-cpu-android_armv9.2_1
        ggml-cpu-android_armv9.2_2
    )
        if(TARGET ${_ggml_skip_variant})
            set_target_properties(${_ggml_skip_variant} PROPERTIES
                LIBRARY_OUTPUT_DIRECTORY "${CMAKE_BINARY_DIR}/excluded_variants"
            )
        endif()
    endforeach()
endif()

add_library(llama_jni SHARED
    jni_wrapper.cpp
)

find_library(VULKAN_LIB vulkan)

target_link_libraries(llama_jni
    llama
    android
    log
    ${VULKAN_LIB}
)

target_include_directories(llama_jni PRIVATE
    llama.cpp/include
    llama.cpp/ggml/include
)
