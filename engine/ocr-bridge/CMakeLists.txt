cmake_minimum_required(VERSION 3.18)
project(leafpress_ocr LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

if(NOT DEFINED DEPS_DIR)
    message(FATAL_ERROR "DEPS_DIR must point to the cross-compiled Leptonica/Tesseract install prefix.")
endif()

find_library(TESSERACT_LIB
    NAMES tesseract tesseract55
    PATHS "${DEPS_DIR}/lib" "${DEPS_DIR}/lib64"
    NO_DEFAULT_PATH
    NO_CMAKE_FIND_ROOT_PATH
    REQUIRED
)
find_library(LEPTONICA_LIB
    NAMES leptonica lept
    PATHS "${DEPS_DIR}/lib" "${DEPS_DIR}/lib64"
    NO_DEFAULT_PATH
    NO_CMAKE_FIND_ROOT_PATH
    REQUIRED
)
find_library(NDK_COMPAT_LIB
    NAMES ndk_compat cpufeatures_ndk_compat
    PATHS "${DEPS_DIR}/lib" "${DEPS_DIR}/lib64"
    NO_DEFAULT_PATH
    NO_CMAKE_FIND_ROOT_PATH
)
find_library(CPU_FEATURES_LIB
    NAMES cpu_features
    PATHS "${DEPS_DIR}/lib" "${DEPS_DIR}/lib64"
    NO_DEFAULT_PATH
    NO_CMAKE_FIND_ROOT_PATH
)

add_library(leafpress_ocr SHARED src/ocr_jni.cpp)

target_include_directories(leafpress_ocr PRIVATE
    "${DEPS_DIR}/include"
    "${DEPS_DIR}/include/leptonica"
    "${DEPS_DIR}/include/tesseract"
)

target_compile_options(leafpress_ocr PRIVATE
    -O2
    -fvisibility=hidden
    -ffunction-sections
    -fdata-sections
    -Wall
    -Wextra
)

target_link_options(leafpress_ocr PRIVATE
    -Wl,-z,max-page-size=16384
    -Wl,--gc-sections
    -Wl,--exclude-libs,ALL
)

target_link_libraries(leafpress_ocr PRIVATE
    "${TESSERACT_LIB}"
    "${LEPTONICA_LIB}"
    $<$<BOOL:${NDK_COMPAT_LIB}>:${NDK_COMPAT_LIB}>
    $<$<BOOL:${CPU_FEATURES_LIB}>:${CPU_FEATURES_LIB}>
    z
    log
    dl
    m
)
