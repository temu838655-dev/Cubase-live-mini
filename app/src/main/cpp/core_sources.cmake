# Sources with no Android / Oboe dependency. Shared by the app build (CMakeLists.txt) and the
# host-side unit tests (native-tests/CMakeLists.txt), so what the tests run is what ships.
set(CL_CORE_DIR ${CMAKE_CURRENT_LIST_DIR})

set(CL_CORE_SOURCES
    ${CL_CORE_DIR}/dsp/ChromaAnalyzer.cpp
    ${CL_CORE_DIR}/dsp/Compressor.cpp
    ${CL_CORE_DIR}/dsp/DspChain.cpp
    ${CL_CORE_DIR}/dsp/Eq.cpp
    ${CL_CORE_DIR}/dsp/Harmony.cpp
    ${CL_CORE_DIR}/dsp/KeyEstimator.cpp
    ${CL_CORE_DIR}/dsp/NoiseGate.cpp
    ${CL_CORE_DIR}/dsp/PitchDetector.cpp
    ${CL_CORE_DIR}/dsp/Reverb.cpp
    ${CL_CORE_DIR}/dsp/SfxBank.cpp
    ${CL_CORE_DIR}/dsp/SfxLive.cpp
    ${CL_CORE_DIR}/dsp/Tuner.cpp
    ${CL_CORE_DIR}/engine/EngineCore.cpp
    ${CL_CORE_DIR}/engine/EngineLogger.cpp
    ${CL_CORE_DIR}/engine/LatencyProbe.cpp
    ${CL_CORE_DIR}/io/Recorder.cpp
    ${CL_CORE_DIR}/io/WavFormat.cpp
)
