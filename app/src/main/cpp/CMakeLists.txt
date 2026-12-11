cmake_minimum_required(VERSION 3.22.1)
project(cubaselive LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

# Oboe comes from the AAR through Gradle "prefab" (buildFeatures.prefab = true).
find_package(oboe REQUIRED CONFIG)

include(${CMAKE_CURRENT_LIST_DIR}/core_sources.cmake)

add_library(cubaselive SHARED
    ${CL_CORE_SOURCES}
    ${CMAKE_CURRENT_LIST_DIR}/engine/AudioEngine.cpp
    ${CMAKE_CURRENT_LIST_DIR}/jni/jni_bridge.cpp
)

target_include_directories(cubaselive PRIVATE ${CMAKE_CURRENT_LIST_DIR})

# Audio code must be optimised even in Gradle "debug" builds, otherwise the DSP misses its deadline.
target_compile_options(cubaselive PRIVATE -O2 -Wall -Wextra -Wno-unused-parameter -fvisibility=hidden)

target_link_libraries(cubaselive PRIVATE oboe::oboe log android)

# 16 KB page-size compatible ELF segments (Android 15+).
target_link_options(cubaselive PRIVATE -Wl,-z,max-page-size=16384)
