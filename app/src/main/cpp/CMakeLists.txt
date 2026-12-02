cmake_minimum_required(VERSION 3.22.1)

project(llama_jni)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Android 15 16KB page size compliance
set(CMAKE_EXE_LINKER_FLAGS "${CMAKE_EXE_LINKER_FLAGS} -Wl,-z,max-page-size=16384")
set(CMAKE_SHARED_LINKER_FLAGS "${CMAKE_SHARED_LINKER_FLAGS} -Wl,-z,max-page-size=16384")

if(ANDROID_ABI STREQUAL "arm64-v8a")
    set(CMAKE_C_FLAGS "${CMAKE_C_FLAGS} -O3 -march=armv8-a+crc")
    set(CMAKE_CXX_FLAGS "${CMAKE_CXX_FLAGS} -O3 -march=armv8-a+crc")
endif()

set(GGML_CPU_AARCH64 ON CACHE BOOL "Enable ARM64 support" FORCE)
set(GGML_DOTPROD ON CACHE BOOL "Enable ARM NEON dot product" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "Disable OpenMP on Android to avoid coroutine threadpool crashes" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "Disable llamafile experimental kernels on Android" FORCE)
set(GGML_VULKAN OFF CACHE BOOL "Enable Vulkan GPU backend" FORCE)
set(GGML_STATIC OFF CACHE BOOL "Build as shared library" FORCE)
set(BUILD_SHARED_LIBS ON CACHE BOOL "Build shared libraries" FORCE)

set(LLAMA_BUILD_TESTS OFF CACHE BOOL "Disable tests")
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "Disable examples")
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "Disable server")

add_subdirectory(llama.cpp)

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
