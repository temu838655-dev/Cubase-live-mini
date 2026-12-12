# Host-side unit tests for the realtime core (DSP, mixer, recorder, latency probe).
# No Android, no Oboe: they compile the very same sources the app ships.
#
#   cmake -S native-tests -B build-native -DCMAKE_BUILD_TYPE=Release
#   cmake --build build-native -j && ctest --test-dir build-native --output-on-failure
cmake_minimum_required(VERSION 3.16)
project(cubaselive_native_tests LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
if(NOT CMAKE_BUILD_TYPE)
  set(CMAKE_BUILD_TYPE Release)
endif()

include(${CMAKE_CURRENT_LIST_DIR}/../app/src/main/cpp/core_sources.cmake)

find_package(Threads REQUIRED)

add_executable(core_tests test_core.cpp ${CL_CORE_SOURCES})
target_include_directories(core_tests PRIVATE ${CL_CORE_DIR})
target_compile_options(core_tests PRIVATE -O2 -Wall -Wextra -Wno-unused-parameter)
target_link_libraries(core_tests PRIVATE Threads::Threads)

add_executable(dsp_tests test_dsp.cpp ${CL_CORE_SOURCES})
target_include_directories(dsp_tests PRIVATE ${CL_CORE_DIR})
target_compile_options(dsp_tests PRIVATE -O2 -Wall -Wextra -Wno-unused-parameter)
target_link_libraries(dsp_tests PRIVATE Threads::Threads)

enable_testing()
add_test(NAME core_tests COMMAND core_tests)
add_test(NAME dsp_tests COMMAND dsp_tests)
