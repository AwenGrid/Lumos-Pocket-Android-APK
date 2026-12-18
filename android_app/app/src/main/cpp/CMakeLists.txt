cmake_minimum_required(VERSION 3.22.1)
project(lumos_llama LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Minimal mobile build flags for llama.cpp on Android arm64-v8a
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)

# Unlock ARMv8.2-A hardware dotprod + FP16 NEON instructions on arm64-v8a mobile SoCs (1.8x-3x faster GEMV)
if(ANDROID_ABI STREQUAL "arm64-v8a")
    add_compile_options(-march=armv8.2-a+dotprod+fp16)
endif()

set(LLAMA_CPP_DIR "/opt/llama.cpp" CACHE PATH "Path to local llama.cpp checkout")
set(SQLITE3_DIR "/opt/sqlite3" CACHE PATH "Path to local SQLite 3 amalgamation")

include(FetchContent)

if(EXISTS "${LLAMA_CPP_DIR}/CMakeLists.txt")
    message(STATUS "Lumos Pocket: Using local llama.cpp at ${LLAMA_CPP_DIR}")
    add_subdirectory("${LLAMA_CPP_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/llama_build" EXCLUDE_FROM_ALL)
else()
    message(STATUS "Lumos Pocket: Fetching llama.cpp via FetchContent")
    FetchContent_Declare(
        llama_cpp
        GIT_REPOSITORY https://github.com/ggml-org/llama.cpp.git
        GIT_TAG master
        GIT_SHALLOW TRUE
    )
    FetchContent_MakeAvailable(llama_cpp)
endif()

# Bundled public-domain SQLite 3 amalgamation compiled with FTS5 + BM25 enabled
# (Android's stock OS SQLite omits FTS5 on many devices; bundling guarantees 100% FTS5 parity.)
if(EXISTS "${SQLITE3_DIR}/sqlite3.c")
    message(STATUS "Lumos Pocket: Using local SQLite3 amalgamation at ${SQLITE3_DIR}")
    set(SQLITE3_SRC_DIR "${SQLITE3_DIR}")
else()
    message(STATUS "Lumos Pocket: Fetching SQLite 3.47.2 amalgamation via FetchContent")
    FetchContent_Declare(
        sqlite3_amalgamation
        URL https://www.sqlite.org/2024/sqlite-amalgamation-3470200.zip
    )
    FetchContent_MakeAvailable(sqlite3_amalgamation)
    set(SQLITE3_SRC_DIR "${sqlite3_amalgamation_SOURCE_DIR}")
endif()

add_library(sqlite3_fts5 STATIC "${SQLITE3_SRC_DIR}/sqlite3.c")
target_include_directories(sqlite3_fts5 PUBLIC "${SQLITE3_SRC_DIR}")
target_compile_definitions(
    sqlite3_fts5
    PRIVATE
    SQLITE_ENABLE_FTS5=1
    SQLITE_ENABLE_FTS4=1
    SQLITE_ENABLE_JSON1=1
    SQLITE_THREADSAFE=1
    SQLITE_OMIT_LOAD_EXTENSION=1
)
target_compile_options(sqlite3_fts5 PRIVATE -O2 -Wno-unused-value)

add_library(lumos_llama SHARED llama_jni.cpp fts5_jni.cpp)
target_compile_options(lumos_llama PRIVATE -Wno-deprecated-declarations)

find_library(log-lib log)

target_link_libraries(
    lumos_llama
    PRIVATE
    llama
    sqlite3_fts5
    ${log-lib}
)
